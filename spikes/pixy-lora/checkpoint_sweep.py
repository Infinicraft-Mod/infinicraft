"""Sweep saved LoRA checkpoints: held-out val CE/seam + fixed generation detail."""
import glob
import json
import zlib

import numpy as np
import torch
import torch.nn.functional as F
from safetensors.torch import load_file

import train_lora as tl
from model import MASK, N_PIX, ModelConfig, PaletteSpriteModel

torch.manual_seed(0)
device = torch.device("cuda")
cfg = json.loads((tl.ROOT / "models/pixy-config.json").read_text())
rows = tl.load_rows(True)
names = sorted({r["name"] for r in rows})
val_names = {n for n in names if zlib.crc32(n.encode()) % 100 < 15}
val_rows = [r for r in rows if r["name"] in val_names][:128]

from transformers import AutoTokenizer, CLIPTextModel
tok = AutoTokenizer.from_pretrained(cfg["text_encoder"]["name"])
clip = CLIPTextModel.from_pretrained(cfg["text_encoder"]["name"]).to(device).eval()
for p in clip.parameters():
    p.requires_grad_(False)
pal_lab = tl.srgb_to_oklab(torch.from_numpy(tl.ENDESGA32).float() / 255.0)
pal_rgb = torch.from_numpy(tl.ENDESGA32).float().to(device) / 255.0
text, mask = tl.encode_text(clip, tok, [r["caption"] for r in val_rows], device)
text, mask = text.to(device), mask.to(device)
target = torch.stack([tl.image_tokens(r["bytes"], pal_lab) for r in val_rows]).to(device)
pal = pal_lab[None].expand(len(val_rows), -1, -1).contiguous().to(device)
valid = torch.ones(len(val_rows), pal_lab.shape[0], dtype=torch.bool, device=device)
gen = torch.Generator().manual_seed(123)
noise = torch.rand(len(val_rows), N_PIX, generator=gen)
masked = (noise.argsort(1).argsort(1) < (N_PIX // 2)).to(device)
pix = torch.where(masked, torch.full_like(target, MASK), target)
drop = torch.zeros(len(val_rows), dtype=torch.bool, device=device)

PROMPTS = ["stone bricks", "oak planks", "mossy stone", "sandstone",
           "red mushroom block", "obsidian", "lava block", "glowing crystal block"]


def fresh():
    model = PaletteSpriteModel(ModelConfig(**cfg["model_cfg"]))
    model.load_state_dict(load_file(str(tl.ROOT / "models/pixy/model.safetensors")))
    for p in model.parameters():
        p.requires_grad_(False)
    tl.add_lora(model, 16, 16)
    return model.to(device)


def val_score(model):
    model.eval()
    with torch.no_grad(), torch.autocast("cuda", dtype=torch.bfloat16):
        logits = model(text, mask, drop, pal, valid, pix, None, None).float()
    ce = F.cross_entropy(logits[masked], target[masked]).item()
    probs = logits.softmax(-1)
    pp = probs[..., 1:]
    colors = ((pp / pp.sum(-1, keepdim=True).clamp_min(1e-6)) @ pal_rgb).view(-1, 16, 16, 3)
    seam = ((colors[:, :, 0] - colors[:, :, -1]).abs().mean()
            + (colors[:, 0] - colors[:, -1]).abs().mean()).item() / 2
    return ce, seam


def opaque(rgba):
    out = rgba.copy()
    a = out[..., 3:4].astype(np.float32) / 255
    rgb = out[..., :3].astype(np.float32)
    vis = rgba[..., 3] > 0
    bg = rgb[vis].mean(0) * 0.75 if vis.any() else np.zeros(3)
    out[..., :3] = np.clip(rgb * a + bg * (1 - a), 0, 255).astype(np.uint8)
    out[..., 3] = 255
    return out


def img_metrics(rgba):
    rgb = rgba[..., :3].reshape(16, 16, 3).astype(np.float32)
    colors = len({tuple(x) for x in rgb.reshape(-1, 3).astype(int)})
    seam = (np.abs(rgb[:, 0] - rgb[:, -1]).mean() + np.abs(rgb[0] - rgb[-1]).mean()) / 2
    return seam, colors


@torch.no_grad()
def gen_score(model):
    model.eval()
    n = 2
    v = torch.ones(n, pal_lab.shape[0], dtype=torch.bool, device=device)
    p = pal_lab[None].expand(n, -1, -1).contiguous().to(device)
    vals = []
    for prompt in PROMPTS:
        feat, m = tl.encode_text(clip, tok, [prompt], device)
        toks = tl.pixy_sample(model, feat.repeat(n, 1, 1).to(device), m.repeat(n, 1).to(device), p, v,
                             steps=12, cfg=3.0, seed=0).view(n, 16, 16).cpu().numpy()
        for k in range(n):
            rgba = np.zeros((16, 16, 4), np.uint8)
            rgba[..., :3] = np.concatenate([np.zeros((1, 3), np.uint8), tl.ENDESGA32])[toks[k]]
            rgba[..., 3] = (toks[k] > 0) * 255
            vals.append(img_metrics(opaque(rgba)))
    med = np.median(np.array(vals), 0)
    return med[0], med[1]


print(f"{'checkpoint':34s} {'val_ce':>7s} {'val_seam':>8s} {'gen_seam':>8s} {'gen_colors':>10s}")
for path in sorted(glob.glob("out/run*/lora-*.safetensors")):
    model = fresh()
    model.load_state_dict(load_file(path), strict=False)
    ce, vseam = val_score(model)
    gseam, gcolors = gen_score(model)
    print(f"{path:34s} {ce:7.4f} {vseam:8.4f} {gseam:8.2f} {gcolors:10.1f}")
