"""Held-out validation CE for base / run1 / run2 on the identical split and mask."""
import json
import zlib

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
print("val rows", len(val_rows), "names", len(val_names))

from transformers import AutoTokenizer, CLIPTextModel
tok = AutoTokenizer.from_pretrained(cfg["text_encoder"]["name"])
clip = CLIPTextModel.from_pretrained(cfg["text_encoder"]["name"]).to(device).eval()
for p in clip.parameters():
    p.requires_grad_(False)
pal_lab = tl.srgb_to_oklab(torch.from_numpy(tl.ENDESGA32).float() / 255.0)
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
pal_rgb = torch.from_numpy(tl.ENDESGA32).float().to(device) / 255.0


def score(model):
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


def fresh(with_lora=False):
    model = PaletteSpriteModel(ModelConfig(**cfg["model_cfg"]))
    model.load_state_dict(load_file(str(tl.ROOT / "models/pixy/model.safetensors")))
    for p in model.parameters():
        p.requires_grad_(False)
    if with_lora:
        tl.add_lora(model, 16, 16)
    return model.to(device)


base = fresh()
print("base      ce %.4f seam %.4f" % score(base))
for name in ("run1", "run2", "run3", "run4"):
    model = fresh(with_lora=True)
    model.load_state_dict(load_file(f"out/{name}/" + ("lora-best.safetensors" if name in ("run2", "run3", "run4") else "lora-final.safetensors")), strict=False)
    print(f"{name}      ce %.4f seam %.4f" % score(model))
