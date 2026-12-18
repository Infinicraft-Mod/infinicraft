"""Pixy block-texture LoRA (personal-use spike).

Trains low-rank adapters on the frozen Pixy masked-diffusion model using the
James-A/Minecraft-16x-Dataset captions. Palette is ENDESGA32 (production).
Personal use only: the dataset is Minecraft-derived and the weights must not
be distributed.
"""
from __future__ import annotations

import argparse
import io
import json
import math
import sys
from pathlib import Path

import numpy as np
import pandas as pd
import torch
import torch.nn.functional as F
from PIL import Image
from safetensors.torch import load_file, save_file

ROOT = Path(__file__).resolve().parent
sys.path.insert(0, str(ROOT / "models"))
from model import MASK, N_PIX, ModelConfig, PaletteSpriteModel  # noqa: E402
from sample import PRESETS, sample as pixy_sample, srgb_to_oklab  # noqa: E402

ENDESGA32 = np.array(
    [[int(h[i:i + 2], 16) for i in (0, 2, 4)] for h in PRESETS["endesga32"].split()], dtype=np.uint8
)


class LoRALinear(torch.nn.Module):
    def __init__(self, base: torch.nn.Linear, rank: int, alpha: int):
        super().__init__()
        self.base = base
        for p in base.parameters():
            p.requires_grad_(False)
        self.rank = rank
        self.scale = alpha / rank
        self.A = torch.nn.Parameter(torch.zeros(rank, base.in_features))
        self.B = torch.nn.Parameter(torch.zeros(base.out_features, rank))
        torch.nn.init.kaiming_uniform_(self.A, a=math.sqrt(5))
        torch.nn.init.zeros_(self.B)

    def forward(self, x):
        return self.base(x) + (x @ self.A.T @ self.B.T) * self.scale


def add_lora(model, rank, alpha):
    for block in model.blocks:
        for name in ("qkv", "proj", "w12", "w3"):
            setattr(block, name, LoRALinear(getattr(block, name), rank, alpha))


def lora_state(model):
    return {k: v.detach().cpu() for k, v in model.state_dict().items() if k.endswith((".A", ".B"))}


def image_tokens(path_bytes, pal_lab):
    img = Image.open(io.BytesIO(path_bytes)).convert("RGBA")
    arr = np.array(img)
    alpha = arr[..., 3] >= 128
    rgb = torch.from_numpy(arr[..., :3]).float() / 255.0
    lab = srgb_to_oklab(rgb).reshape(-1, 3)
    idx = torch.cdist(lab, pal_lab).argmin(1)
    return torch.where(torch.from_numpy(alpha.reshape(-1)), idx + 1, torch.zeros_like(idx))


def caption(row):
    text = row.get("overall_texture_description")
    if not isinstance(text, str) or not text.strip():
        text = f"A 16x16 pixel art block texture of {row.get('texture_name', 'a block')}"
    return text.strip()


def load_rows(blocks_only):
    df = pd.read_parquet(ROOT / "data/train.parquet")
    rows = []
    for _, row in df.iterrows():
        img = Image.open(io.BytesIO(row["image"]["bytes"]))
        if img.size != (16, 16):
            continue
        if blocks_only and not str(row["type"]).startswith("Block"):
            continue
        rows.append({"caption": caption(row), "bytes": row["image"]["bytes"], "name": str(row.get("texture_name", "unknown"))})
    return rows


def encode_text(clip, tok, prompts, device, max_len=32, batch=64):
    feats, masks = [], []
    with torch.no_grad():
        for i in range(0, len(prompts), batch):
            chunk = prompts[i:i + batch]
            enc = tok(chunk, padding="max_length", max_length=max_len, truncation=True, return_tensors="pt")
            out = clip(input_ids=enc["input_ids"].to(device), attention_mask=enc["attention_mask"].to(device))
            feats.append(torch.cat([out.pooler_output[:, None], out.last_hidden_state], 1).float().cpu())
            m = enc["attention_mask"]
            masks.append(torch.cat([torch.ones_like(m[:, :1]), m], 1).bool())
    return torch.cat(feats), torch.cat(masks)


@torch.no_grad()
def make_sheet(model, clip, tok, pal_rgb, pal_lab, prompts, device, path, n=4, steps=12, cfg=3.0):
    was_training = model.training
    model.eval()
    p_max = pal_lab.shape[0]
    valid = torch.ones(n, p_max, dtype=torch.bool, device=device)
    cells = []
    for prompt in prompts:
        feat, m = encode_text(clip, tok, [prompt], device)
        text = feat.repeat(n, 1, 1).to(device)
        mask = m.repeat(n, 1).to(device)
        pix = pixy_sample(model, text, mask, pal_lab[None].expand(n, -1, -1).contiguous().to(device), valid,
                          steps=steps, cfg=cfg, seed=0).view(n, 16, 16).cpu().numpy()
        for k in range(n):
            rgba = np.zeros((16, 16, 4), np.uint8)
            rgba[..., :3] = np.concatenate([np.zeros((1, 3), np.uint8), pal_rgb])[pix[k]]
            rgba[..., 3] = (pix[k] > 0) * 255
            cells.append(rgba)
    rows = np.concatenate([np.concatenate(cells[i * n:(i + 1) * n], 1) for i in range(len(prompts))], 0)
    Image.fromarray(rows).resize((16 * n * 6, 16 * len(prompts) * 6), Image.NEAREST).save(path)
    model.train(was_training)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--steps", type=int, default=2000)
    ap.add_argument("--batch", type=int, default=32)
    ap.add_argument("--lr", type=float, default=1e-3)
    ap.add_argument("--rank", type=int, default=16)
    ap.add_argument("--alpha", type=int, default=16)
    ap.add_argument("--blocks-only", action="store_true", default=True)
    ap.add_argument("--all-textures", action="store_true")
    ap.add_argument("--save-every", type=int, default=500)
    ap.add_argument("--sample-every", type=int, default=500)
    ap.add_argument("--out", default="out")
    ap.add_argument("--limit", type=int, default=0)
    ap.add_argument("--seam-weight", type=float, default=0.2)
    ap.add_argument("--val-fraction", type=float, default=0.15)
    ap.add_argument("--val-every", type=int, default=100)
    ap.add_argument("--no-roll", action="store_true")
    ap.add_argument("--color-weight", type=float, default=0.0)
    a = ap.parse_args()

    torch.manual_seed(0)
    np.random.seed(0)
    device = torch.device("cuda")
    out = ROOT / a.out
    out.mkdir(exist_ok=True)

    cfg = json.loads((ROOT / "models/pixy-config.json").read_text())
    model = PaletteSpriteModel(ModelConfig(**cfg["model_cfg"]))
    model.load_state_dict(load_file(str(ROOT / "models/pixy/model.safetensors")))
    for p in model.parameters():
        p.requires_grad_(False)
    add_lora(model, a.rank, a.alpha)
    model.to(device)

    from transformers import AutoTokenizer, CLIPTextModel
    name = cfg["text_encoder"]["name"]
    tok = AutoTokenizer.from_pretrained(name)
    clip = CLIPTextModel.from_pretrained(name).to(device).eval()
    for p in clip.parameters():
        p.requires_grad_(False)

    pal_lab = srgb_to_oklab(torch.from_numpy(ENDESGA32).float() / 255.0)
    pal_rgb = torch.from_numpy(ENDESGA32).float().to(device) / 255.0
    rows = load_rows(not a.all_textures)
    if a.limit:
        rows = rows[:a.limit]

    # held-out split by texture name so a material family never appears in both
    import zlib
    names = sorted({r["name"] for r in rows})
    cutoff = int(a.val_fraction * 100)
    val_names = {n for n in names if zlib.crc32(n.encode()) % 100 < cutoff}
    if not val_names and len(names) > 1:
        val_names = {names[0]}
    train_rows = [r for r in rows if r["name"] not in val_names]
    val_rows = [r for r in rows if r["name"] in val_names]
    (out / "heldout-prompts.txt").write_text("\n".join(sorted(val_names)))
    print(f"rows={len(rows)} train={len(train_rows)} val={len(val_rows)} val_names={len(val_names)}")

    captions = [r["caption"] for r in rows]
    text_all, mask_all = encode_text(clip, tok, captions, device)
    pal_all = pal_lab[None].expand(len(rows), -1, -1).contiguous()
    valid_all = torch.ones(len(rows), pal_lab.shape[0], dtype=torch.bool)
    imgs = torch.stack([image_tokens(r["bytes"], pal_lab) for r in rows])
    print("tokens", imgs.shape)

    train_idx = [i for i, r in enumerate(rows) if r["name"] not in val_names]
    val_idx = [i for i, r in enumerate(rows) if r["name"] in val_names][:128]
    val_text = text_all[val_idx].to(device)
    val_mask = mask_all[val_idx].to(device)
    val_pal = pal_all[val_idx].to(device)
    val_valid = valid_all[val_idx].to(device)
    val_target = imgs[val_idx].to(device)
    vg = torch.Generator().manual_seed(123)
    v_noise = torch.rand(len(val_idx), N_PIX, generator=vg)
    v_masked = (v_noise.argsort(1).argsort(1) < (N_PIX // 2)).to(device)
    val_pix = torch.where(v_masked, torch.full_like(val_target, MASK), val_target)
    val_drop = torch.zeros(len(val_idx), dtype=torch.bool, device=device)

    @torch.no_grad()
    def validate():
        model.eval()
        with torch.autocast("cuda", dtype=torch.bfloat16):
            vlogits = model(val_text, val_mask, val_drop, val_pal, val_valid, val_pix, None, None)
        ce = F.cross_entropy(vlogits.float()[v_masked], val_target[v_masked]).item()
        model.train()
        return ce

    params = [p for p in model.parameters() if p.requires_grad]
    print("trainable params:", sum(p.numel() for p in params))
    opt = torch.optim.AdamW(params, lr=a.lr, weight_decay=0.0)
    warmup = min(100, a.steps // 10)

    def lr_at(step):
        if step < warmup:
            return a.lr * (step + 1) / warmup
        progress = (step - warmup) / max(1, a.steps - warmup)
        return a.lr * 0.5 * (1 + math.cos(math.pi * progress))

    eval_prompts = ["stone bricks", "oak planks", "glowing crystal block", "mossy stone",
                    "red mushroom block", "sandstone", "obsidian", "lava block",
                    "iron sword", "red potion", "treasure chest", "green slime"]
    losses = []
    best_val = float("inf")
    train_idx_t = torch.tensor(train_idx)
    for step in range(a.steps):
        idx = train_idx_t[torch.randint(0, len(train_idx), (a.batch,))]
        text = text_all[idx].to(device)
        mask = mask_all[idx].to(device)
        pal = pal_all[idx].to(device)
        valid = valid_all[idx].to(device)
        target = imgs[idx].to(device)
        if not a.no_roll:
            dx = torch.randint(0, 16, ()).item()
            dy = torch.randint(0, 16, ()).item()
            target = torch.roll(target.view(a.batch, 16, 16), shifts=(dy, dx), dims=(1, 2)).reshape(a.batch, N_PIX)
        drop = torch.rand(a.batch, device=device) < 0.1

        u = torch.rand(a.batch, device=device)
        ratio = torch.cos(0.5 * math.pi * u)
        n_mask = (ratio * N_PIX).round().long().clamp(1, N_PIX)
        noise = torch.rand(a.batch, N_PIX, device=device)
        rank = noise.argsort(1).argsort(1)
        masked = rank < n_mask[:, None]
        pix = torch.where(masked, torch.full_like(target, MASK), target)

        for g in opt.param_groups:
            g["lr"] = lr_at(step)
        with torch.autocast("cuda", dtype=torch.bfloat16):
            logits = model(text, mask, drop, pal, valid, pix, None, None)
        logits = logits.float()
        ce = F.cross_entropy(logits[masked], target[masked])
        # seam-aware term: expected palette color must agree across opposite edges
        probs = logits.softmax(-1)
        pal_probs = probs[..., 1:]
        norm = pal_probs.sum(-1, keepdim=True).clamp_min(1e-6)
        colors = ((pal_probs / norm) @ pal_rgb).view(-1, 16, 16, 3)
        h_seam = (colors[:, :, 0] - colors[:, :, -1]).abs().mean()
        v_seam = (colors[:, 0] - colors[:, -1]).abs().mean()
        trans = probs[..., 0].view(-1, 16, 16)
        edge_trans = (trans[:, :, 0].mean() + trans[:, :, -1].mean()
                      + trans[:, 0].mean() + trans[:, -1].mean()) / 4
        seam = (h_seam + v_seam) / 2 + edge_trans
        # color-diversity term: predicted marginal palette histogram should match the target's
        soft_hist = probs.mean(1)
        target_hist = F.one_hot(target, num_classes=probs.shape[-1]).float().mean(1)
        color = F.kl_div(soft_hist.clamp_min(1e-8).log(), target_hist, reduction="batchmean")
        loss = ce + a.seam_weight * seam + a.color_weight * color
        opt.zero_grad(set_to_none=True)
        loss.backward()
        torch.nn.utils.clip_grad_norm_(params, 1.0)
        opt.step()

        losses.append(loss.item())
        if step % 20 == 0:
            print(f"step {step:5d} loss {np.mean(losses[-20:]):.4f} ce {ce.item():.4f} "
                  f"seam {seam.item():.4f} color {color.item():.4f} lr {lr_at(step):.2e}")
        if (step + 1) % a.val_every == 0:
            val = validate()
            print(f"step {step + 1:5d} val_ce {val:.4f}")
            if val < best_val:
                best_val = val
                save_file(lora_state(model), str(out / "lora-best.safetensors"))
        if (step + 1) % a.sample_every == 0 or step + 1 == a.steps:
            save_file(lora_state(model), str(out / f"lora-{step + 1}.safetensors"))
            make_sheet(model, clip, tok, ENDESGA32, pal_lab, eval_prompts, device,
                       out / f"sheet-{step + 1}.png")
            print("saved checkpoint", step + 1)

    save_file(lora_state(model), str(out / "lora-final.safetensors"))
    print("best val_ce", best_val)
    print("done")


if __name__ == "__main__":
    main()
