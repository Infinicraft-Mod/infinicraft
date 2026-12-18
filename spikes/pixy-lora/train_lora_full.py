"""Pixy block LoRA on the full 481k block-texture set (personal use only).

Same LoRA/objective as train_lora.py (seam loss), but samples from the full
16xModdedMinecraft dataset and holds out whole mods for validation.
"""
import argparse
import io
import json
import math
import zlib

import numpy as np
import pandas as pd
import torch
import torch.nn.functional as F
from PIL import Image
from safetensors.torch import load_file, save_file

import train_lora as tl
from model import MASK, N_PIX, ModelConfig, PaletteSpriteModel

SHARDS = ["data/full/data/train-00000-of-00002.parquet",
          "data/full/data/train-00001-of-00002.parquet"]


def load_blocks():
    df = pd.concat([pd.read_parquet(p) for p in SHARDS], ignore_index=True)
    df = df[df["type"] == "block"].reset_index(drop=True)
    return (df["text"].tolist(), [v["bytes"] for v in df["image"]], df["mod_slug"].tolist())


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--steps", type=int, default=3000)
    ap.add_argument("--batch", type=int, default=32)
    ap.add_argument("--lr", type=float, default=1e-3)
    ap.add_argument("--rank", type=int, default=16)
    ap.add_argument("--alpha", type=int, default=16)
    ap.add_argument("--seam-weight", type=float, default=0.05)
    ap.add_argument("--val-fraction", type=float, default=0.15)
    ap.add_argument("--val-every", type=int, default=250)
    ap.add_argument("--save-every", type=int, default=500)
    ap.add_argument("--sample-every", type=int, default=500)
    ap.add_argument("--limit", type=int, default=0)
    ap.add_argument("--out", default="out/run5")
    a = ap.parse_args()

    torch.manual_seed(0)
    np.random.seed(0)
    device = torch.device("cuda")
    out = tl.ROOT / a.out
    out.mkdir(parents=True, exist_ok=True)

    cfg = json.loads((tl.ROOT / "models/pixy-config.json").read_text())
    model = PaletteSpriteModel(ModelConfig(**cfg["model_cfg"]))
    model.load_state_dict(load_file(str(tl.ROOT / "models/pixy/model.safetensors")))
    for p in model.parameters():
        p.requires_grad_(False)
    tl.add_lora(model, a.rank, a.alpha)
    model.to(device)

    from transformers import AutoTokenizer, CLIPTextModel
    name = cfg["text_encoder"]["name"]
    tok = AutoTokenizer.from_pretrained(name)
    clip = CLIPTextModel.from_pretrained(name).to(device).eval()
    for p in clip.parameters():
        p.requires_grad_(False)

    pal_lab = tl.srgb_to_oklab(torch.from_numpy(tl.ENDESGA32).float() / 255.0)
    pal_rgb = torch.from_numpy(tl.ENDESGA32).float().to(device) / 255.0
    captions, images, groups = load_blocks()
    if a.limit:
        captions, images, groups = captions[:a.limit], images[:a.limit], groups[:a.limit]
    print(f"block rows={len(captions)} mods={len(set(groups))}")

    mods = sorted(set(groups))
    val_mods = {m for m in mods if zlib.crc32(m.encode()) % 100 < int(a.val_fraction * 100)}
    if not val_mods:
        val_mods = {mods[0]}
    train_idx = [i for i, g in enumerate(groups) if g not in val_mods]
    val_idx = [i for i, g in enumerate(groups) if g in val_mods][:128]
    (out / "heldout-mods.txt").write_text("\n".join(sorted(val_mods)))
    print(f"train={len(train_idx)} val={len(val_idx)} val_mods={len(val_mods)}")

    def tokens(raw):
        img = Image.open(io.BytesIO(raw)).convert("RGBA")
        if img.size != (16, 16):
            img = img.resize((16, 16), Image.NEAREST)
        arr = np.array(img)
        alpha = arr[..., 3] >= 128
        lab = tl.srgb_to_oklab(torch.from_numpy(arr[..., :3]).float() / 255.0).reshape(-1, 3)
        idx = torch.cdist(lab, pal_lab).argmin(1)
        return torch.where(torch.from_numpy(alpha.reshape(-1)), idx + 1, torch.zeros_like(idx))

    def encode_captions(batch):
        enc = tok(batch, padding="max_length", max_length=32, truncation=True, return_tensors="pt")
        with torch.no_grad():
            o = clip(input_ids=enc["input_ids"].to(device), attention_mask=enc["attention_mask"].to(device))
        text = torch.cat([o.pooler_output[:, None], o.last_hidden_state], 1).float()
        m = enc["attention_mask"]
        mask = torch.cat([torch.ones_like(m[:, :1]), m], 1).bool().to(device)
        return text, mask

    v_text, v_mask = encode_captions([captions[i] for i in val_idx])
    v_target = torch.stack([tokens(images[i]) for i in val_idx]).to(device)
    v_pal = pal_lab[None].expand(len(val_idx), -1, -1).contiguous().to(device)
    v_valid = torch.ones(len(val_idx), pal_lab.shape[0], dtype=torch.bool, device=device)
    vg = torch.Generator().manual_seed(123)
    v_noise = torch.rand(len(val_idx), N_PIX, generator=vg)
    v_masked = (v_noise.argsort(1).argsort(1) < (N_PIX // 2)).to(device)
    v_pix = torch.where(v_masked, torch.full_like(v_target, MASK), v_target)
    v_drop = torch.zeros(len(val_idx), dtype=torch.bool, device=device)

    @torch.no_grad()
    def validate():
        model.eval()
        with torch.autocast("cuda", dtype=torch.bfloat16):
            logits = model(v_text, v_mask, v_drop, v_pal, v_valid, v_pix, None, None).float()
        ce = F.cross_entropy(logits[v_masked], v_target[v_masked]).item()
        probs = logits.softmax(-1)
        pp = probs[..., 1:]
        colors = ((pp / pp.sum(-1, keepdim=True).clamp_min(1e-6)) @ pal_rgb).view(-1, 16, 16, 3)
        seam = ((colors[:, :, 0] - colors[:, :, -1]).abs().mean()
                + (colors[:, 0] - colors[:, -1]).abs().mean()).item() / 2
        model.train()
        return ce, seam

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
    train_idx_t = torch.tensor(train_idx)
    best = float("inf")
    losses = []
    for step in range(a.steps):
        idx = train_idx_t[torch.randint(0, len(train_idx), (a.batch,))].tolist()
        text, mask = encode_captions([captions[i] for i in idx])
        target = torch.stack([tokens(images[i]) for i in idx]).to(device)
        pal = pal_lab[None].expand(a.batch, -1, -1).contiguous().to(device)
        valid = torch.ones(a.batch, pal_lab.shape[0], dtype=torch.bool, device=device)
        drop = torch.rand(a.batch, device=device) < 0.1

        dx = torch.randint(0, 16, ()).item()
        dy = torch.randint(0, 16, ()).item()
        target = torch.roll(target.view(a.batch, 16, 16), shifts=(dy, dx), dims=(1, 2)).reshape(a.batch, N_PIX)

        u = torch.rand(a.batch, device=device)
        ratio = torch.cos(0.5 * math.pi * u)
        n_mask = (ratio * N_PIX).round().long().clamp(1, N_PIX)
        noise = torch.rand(a.batch, N_PIX, device=device)
        masked = noise.argsort(1).argsort(1) < n_mask[:, None]
        pix = torch.where(masked, torch.full_like(target, MASK), target)

        for g in opt.param_groups:
            g["lr"] = lr_at(step)
        with torch.autocast("cuda", dtype=torch.bfloat16):
            logits = model(text, mask, drop, pal, valid, pix, None, None)
        logits = logits.float()
        ce = F.cross_entropy(logits[masked], target[masked])
        probs = logits.softmax(-1)
        pp = probs[..., 1:]
        colors = ((pp / pp.sum(-1, keepdim=True).clamp_min(1e-6)) @ pal_rgb).view(-1, 16, 16, 3)
        seam = (((colors[:, :, 0] - colors[:, :, -1]).abs().mean()
                 + (colors[:, 0] - colors[:, -1]).abs().mean()) / 2
                + probs[..., 0].view(-1, 16, 16).mean())
        loss = ce + a.seam_weight * seam
        opt.zero_grad(set_to_none=True)
        loss.backward()
        torch.nn.utils.clip_grad_norm_(params, 1.0)
        opt.step()

        losses.append(loss.item())
        if step % 20 == 0:
            print(f"step {step:5d} loss {np.mean(losses[-20:]):.4f} ce {ce.item():.4f} "
                  f"seam {seam.item():.4f} lr {lr_at(step):.2e}", flush=True)
        if (step + 1) % a.val_every == 0:
            ce_v, seam_v = validate()
            print(f"step {step + 1:5d} val_ce {ce_v:.4f} val_seam {seam_v:.4f}", flush=True)
            if ce_v < best:
                best = ce_v
                save_file(tl.lora_state(model), str(out / "lora-best.safetensors"))
        if (step + 1) % a.save_every == 0:
            save_file(tl.lora_state(model), str(out / f"lora-{step + 1}.safetensors"))
        if (step + 1) % a.sample_every == 0:
            tl.make_sheet(model, clip, tok, tl.ENDESGA32, pal_lab, eval_prompts, device, out / f"sheet-{step + 1}.png")
            print("saved sheet", step + 1, flush=True)

    save_file(tl.lora_state(model), str(out / "lora-final.safetensors"))
    print("done best val_ce", best)


if __name__ == "__main__":
    main()
