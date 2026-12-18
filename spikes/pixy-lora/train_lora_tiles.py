"""Pixy LoRA trained on Solstice-generated seamless tiles, downscaled to 16x16.

Personal-use spike. Reuses the Pixy LoRA machinery from train_lora.py.
"""
import argparse
import json
import math
import zlib
from pathlib import Path

import numpy as np
import torch
import torch.nn.functional as F
from PIL import Image
from safetensors.torch import load_file, save_file

import train_lora as tl
from model import MASK, N_PIX, ModelConfig, PaletteSpriteModel

ROOT = Path(__file__).resolve().parent
CORPUS = ROOT.parent / "solstice/out/corpus"


def load_rows(val_fraction):
    materials, captions, tokens, groups = [], [], [], []
    for matdir in sorted(p for p in CORPUS.iterdir() if p.is_dir()):
        material = matdir.name.replace("-", " ")
        for tile in sorted(matdir.glob("tile*.png")):
            img = Image.open(tile).convert("RGBA").resize((16, 16), Image.NEAREST)
            arr = np.array(img)
            alpha = arr[..., 3] >= 128
            lab = tl.srgb_to_oklab(torch.from_numpy(arr[..., :3]).float() / 255.0).reshape(-1, 3)
            idx = torch.cdist(lab, tl.srgb_to_oklab(torch.from_numpy(tl.ENDESGA32).float() / 255.0)).argmin(1)
            tokens.append(torch.where(torch.from_numpy(alpha.reshape(-1)), idx + 1, torch.zeros_like(idx)))
            captions.append(f"{material} block texture, pixel art")
            groups.append(material)
    return captions, torch.stack(tokens), groups


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--steps", type=int, default=1500)
    ap.add_argument("--batch", type=int, default=32)
    ap.add_argument("--lr", type=float, default=5e-4)
    ap.add_argument("--rank", type=int, default=16)
    ap.add_argument("--alpha", type=int, default=16)
    ap.add_argument("--seam-weight", type=float, default=0.1)
    ap.add_argument("--val-fraction", type=float, default=0.15)
    ap.add_argument("--val-every", type=int, default=100)
    ap.add_argument("--save-every", type=int, default=500)
    ap.add_argument("--sample-every", type=int, default=250)
    ap.add_argument("--out", default="out/tiles-lora")
    a = ap.parse_args()

    torch.manual_seed(0)
    np.random.seed(0)
    device = torch.device("cuda")
    out = ROOT / a.out
    out.mkdir(parents=True, exist_ok=True)

    cfg = json.loads((ROOT / "models/pixy-config.json").read_text())
    model = PaletteSpriteModel(ModelConfig(**cfg["model_cfg"]))
    model.load_state_dict(load_file(str(ROOT / "models/pixy/model.safetensors")))
    for p in model.parameters():
        p.requires_grad_(False)
    tl.add_lora(model, a.rank, a.alpha)
    model.to(device)

    from transformers import AutoTokenizer, CLIPTextModel
    tok = AutoTokenizer.from_pretrained(cfg["text_encoder"]["name"])
    clip = CLIPTextModel.from_pretrained(cfg["text_encoder"]["name"]).to(device).eval()
    for p in clip.parameters():
        p.requires_grad_(False)

    pal_lab = tl.srgb_to_oklab(torch.from_numpy(tl.ENDESGA32).float() / 255.0)
    pal_rgb = torch.from_numpy(tl.ENDESGA32).float().to(device) / 255.0
    captions, tokens, groups = load_rows(a.val_fraction)
    names = sorted(set(groups))
    val_names = {n for n in names if zlib.crc32(n.encode()) % 100 < int(a.val_fraction * 100)}
    if not val_names:
        val_names = {names[0]}
    train_idx = [i for i, g in enumerate(groups) if g not in val_names]
    val_idx = [i for i, g in enumerate(groups) if g in val_names][:64]
    (out / "heldout-materials.txt").write_text("\n".join(sorted(val_names)))
    print(f"tiles={len(captions)} materials={len(names)} train={len(train_idx)} val={len(val_idx)}")

    text_all, mask_all = tl.encode_text(clip, tok, captions, device)
    pal_all = pal_lab[None].expand(len(captions), -1, -1).contiguous()
    valid_all = torch.ones(len(captions), pal_lab.shape[0], dtype=torch.bool)

    v_text, v_mask = text_all[val_idx].to(device), mask_all[val_idx].to(device)
    v_pal, v_valid = pal_all[val_idx].to(device), valid_all[val_idx].to(device)
    v_target = tokens[val_idx].to(device)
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
    print("trainable", sum(p.numel() for p in params))
    opt = torch.optim.AdamW(params, lr=a.lr, weight_decay=0.0)
    warmup = 100

    def lr_at(step):
        if step < warmup:
            return a.lr * (step + 1) / warmup
        progress = (step - warmup) / max(1, a.steps - warmup)
        return a.lr * 0.5 * (1 + math.cos(math.pi * progress))

    eval_prompts = ["stone bricks", "oak planks", "mossy stone", "sandstone",
                    "glowing crystal block", "obsidian"] + sorted(val_names)[:2]
    best = float("inf")
    train_idx_t = torch.tensor(train_idx)
    losses = []
    for step in range(a.steps):
        idx = train_idx_t[torch.randint(0, len(train_idx), (a.batch,))]
        text = text_all[idx].to(device)
        mask = mask_all[idx].to(device)
        pal = pal_all[idx].to(device)
        valid = valid_all[idx].to(device)
        target = tokens[idx].to(device)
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
        seam = ((colors[:, :, 0] - colors[:, :, -1]).abs().mean()
                + (colors[:, 0] - colors[:, -1]).abs().mean()) / 2
        loss = ce + a.seam_weight * seam
        opt.zero_grad(set_to_none=True)
        loss.backward()
        torch.nn.utils.clip_grad_norm_(params, 1.0)
        opt.step()

        losses.append(loss.item())
        if step % 20 == 0:
            print(f"step {step:5d} loss {np.mean(losses[-20:]):.4f} ce {ce.item():.4f} seam {seam.item():.4f}", flush=True)
        if (step + 1) % a.val_every == 0:
            vce, vseam = validate()
            print(f"step {step + 1:5d} val_ce {vce:.4f} val_seam {vseam:.4f}", flush=True)
            if vce < best:
                best = vce
                save_file(tl.lora_state(model), str(out / "lora-best.safetensors"))
        if (step + 1) % a.save_every == 0:
            save_file(tl.lora_state(model), str(out / f"lora-{step + 1}.safetensors"))
        if (step + 1) % a.sample_every == 0:
            tl.make_sheet(model, clip, tok, tl.ENDESGA32, pal_lab, eval_prompts, device, out / f"sheet-{step + 1}.png")
            print("saved sheet", step + 1, flush=True)

    save_file(tl.lora_state(model), str(out / "lora-final.safetensors"))
    print("done best", best)


if __name__ == "__main__":
    main()
