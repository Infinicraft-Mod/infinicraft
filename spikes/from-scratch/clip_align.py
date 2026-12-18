"""CLIP-based text alignment diagnostic for generated block textures."""
import glob

import numpy as np
import torch
from PIL import Image
from transformers import AutoTokenizer, CLIPImageProcessor, CLIPModel, CLIPTextModel

from model import TextureDiT
from text_diag import sample_grid
from train import CLIP_NAME
from unet import TextureUNet

PROMPTS = [l.strip() for l in open("diag-prompts.txt") if l.strip()]
SEEDS = [1, 2, 3, 4]
device = torch.device("cuda")


def slug(t):
    return "-".join(x for x in "".join(c if c.isalnum() else "-" for c in t.lower()).split("-") if x)


def to_pil(t):
    rgba = ((t.clamp(-1, 1) + 1) * 127.5).byte().permute(1, 2, 0).cpu().numpy()
    a = rgba[..., 3:4].astype(np.float32) / 255
    rgb = rgba[..., :3].astype(np.float32) * a + 90 * (1 - a)
    return Image.fromarray(rgb.astype(np.uint8), "RGB")


def report(name, images):
    inputs = processor(images=images, return_tensors="pt").to(device)
    with torch.no_grad():
        emb = clip.visual_projection(clip.vision_model(pixel_values=inputs["pixel_values"]).pooler_output)
    emb = emb / emb.norm(dim=-1, keepdim=True)
    sims = (emb @ temb.T).view(len(PROMPTS), len(SEEDS), len(PROMPTS))
    own_idx = torch.arange(len(PROMPTS), device=device)[:, None].expand(len(PROMPTS), len(SEEDS))
    own = sims.gather(2, own_idx[..., None]).squeeze(-1)
    rank = (sims.argmax(-1) == own_idx).float().mean().item()
    other = sims.scatter(2, own_idx[..., None], -2.0).max(-1).values
    print(f"{name:8s} align={own.mean().item():.3f} rank={rank:.2f} margin={(own - other).mean().item():.3f}")


clip = CLIPModel.from_pretrained(CLIP_NAME).to(device).eval()
tok = AutoTokenizer.from_pretrained(CLIP_NAME)
processor = CLIPImageProcessor.from_pretrained(CLIP_NAME)
clip_text = CLIPTextModel.from_pretrained(CLIP_NAME).to(device).eval()
enc = tok(PROMPTS, padding=True, return_tensors="pt").to(device)
with torch.no_grad():
    temb = clip.text_projection(clip.text_model(**enc).pooler_output)
temb = temb / temb.norm(dim=-1, keepdim=True)

print(f"{'model':8s} {'align':>8s} {'rank':>5s} {'margin':>7s}")
pixy = []
for i, p in enumerate(PROMPTS):
    row = []
    for s in SEEDS:
        f = glob.glob(f"../block-texture/out/diag/pixy/block_{i:02d}_{slug(p)}_s{s}.png")[0]
        row.append(Image.open(f).convert("RGB"))
    pixy.append(row)
report("pixy", [im for row in pixy for im in row])

for arch, ckpt in (("unet", "out/block-unet/checkpoint.pt"), ("dit", "out/block/checkpoint.pt")):
    state = torch.load(ckpt, map_location=device)
    model = (TextureDiT() if arch == "dit" else TextureUNet()).to(device)
    model.load_state_dict(state["ema"])
    model.eval()
    grid = sample_grid(model, clip_text, tok, PROMPTS, SEEDS, device, cfg=3.0)
    report(arch, [to_pil(grid[s, p]) for p in range(len(PROMPTS)) for s in range(len(SEEDS))])
