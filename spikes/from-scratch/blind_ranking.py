"""Build a blind A-D ranking sheet across 4 texture models."""
import glob
import json
import random
from pathlib import Path

import numpy as np
import torch
from PIL import Image, ImageDraw, ImageFont
from transformers import AutoTokenizer, CLIPTextModel

from model import TextureDiT
from text_diag import sample_grid
from train import CLIP_NAME
from unet import TextureUNet

ROOT = Path(__file__).resolve().parent
OUT = ROOT / "out/blind"
PROMPTS = [l.strip() for l in (ROOT / "diag-prompts.txt").read_text().splitlines() if l.strip()][:6]
SEED = 1
MODELS = ["pixy-base", "pixy-run5-lora", "fromscratch-unet", "fromscratch-dit"]
SCALE = 10
device = torch.device("cuda")


def slug(t):
    return "-".join(x for x in "".join(c if c.isalnum() else "-" for c in t.lower()).split("-") if x)


def opaque(rgba):
    out = rgba.copy()
    a = out[..., 3:4].astype(np.float32) / 255
    rgb = out[..., :3].astype(np.float32)
    vis = rgba[..., 3] > 0
    bg = rgb[vis].mean(0) * 0.75 if vis.any() else np.zeros(3)
    out[..., :3] = np.clip(rgb * a + bg * (1 - a), 0, 255).astype(np.uint8)
    out[..., 3] = 255
    return out


def pixy_images(model_dir):
    imgs = []
    for i, prompt in enumerate(PROMPTS):
        files = glob.glob(f"../block-texture/{model_dir}/pixy/block_{i:02d}_{slug(prompt)}_s{SEED}.png")
        assert files, (model_dir, prompt)
        imgs.append(opaque(np.array(Image.open(files[0]).convert("RGBA"))))
    return imgs


def model_images(arch, ckpt):
    state = torch.load(ckpt, map_location=device)
    model = (TextureDiT() if arch == "dit" else TextureUNet()).to(device)
    model.load_state_dict(state["ema"])
    model.eval()
    tok = AutoTokenizer.from_pretrained(CLIP_NAME)
    clip = CLIPTextModel.from_pretrained(CLIP_NAME).to(device).eval()
    grid = sample_grid(model, clip, tok, PROMPTS, [SEED], device, cfg=3.0)  # [S,P,4,16,16]
    imgs = []
    for p in range(len(PROMPTS)):
        rgba = ((grid[0, p].clamp(-1, 1) + 1) * 127.5).byte().permute(1, 2, 0).cpu().numpy()
        imgs.append(opaque(rgba))
    return imgs


pool = {
    "pixy-base": pixy_images("out"),
    "pixy-run5-lora": pixy_images("out/lora"),
    "fromscratch-unet": model_images("unet", "out/block-unet/checkpoint.pt"),
    "fromscratch-dit": model_images("dit", "out/block/checkpoint.pt"),
}

try:
    font = ImageFont.truetype("C:/Windows/Fonts/arial.ttf", 16)
    label_font = ImageFont.truetype("C:/Windows/Fonts/arialbd.ttf", 18)
except OSError:
    font = label_font = ImageFont.load_default()

cell = 16 * SCALE
gap = 8
row_label_h = 22
width = gap + 4 * (cell + gap)
height = gap + len(PROMPTS) * (row_label_h + cell + gap)
sheet = Image.new("RGB", (width, height), (28, 28, 28))
draw = ImageDraw.Draw(sheet)
key = {}
rng = random.Random(1234)
for r, prompt in enumerate(PROMPTS):
    y = gap + r * (row_label_h + cell + gap)
    draw.text((gap, y), f"{r + 1}. {prompt}", fill=(235, 235, 235), font=font)
    order = MODELS[:]
    rng.shuffle(order)
    key[prompt] = {chr(65 + i): name for i, name in enumerate(order)}
    for c, name in enumerate(order):
        x = gap + c * (cell + gap)
        letter = chr(65 + c)
        draw.text((x + cell // 2 - 6, y + 2), letter, fill=(255, 210, 90), font=label_font)
        img = Image.fromarray(pool[name][r], "RGBA").convert("RGB").resize((cell, cell), Image.NEAREST)
        sheet.paste(img, (x, y + row_label_h))
sheet.save(OUT / "blind-sheet.png")
(OUT / "key.json").write_text(json.dumps(key, indent=2))
print("wrote", OUT / "blind-sheet.png")
print("models:", MODELS)
