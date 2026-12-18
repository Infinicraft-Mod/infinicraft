"""Generate 256 samples per from-scratch model (8 prompts x 32 seeds)."""
from pathlib import Path

import numpy as np
import torch
from transformers import AutoTokenizer, CLIPTextModel

from model import TextureDiT
from text_diag import sample_grid
from train import CLIP_NAME
from unet import TextureUNet

PROMPTS = ["stone bricks", "oak planks", "glowing crystal block", "mossy stone",
           "red mushroom block", "sandstone", "obsidian", "lava block"]
SEEDS = list(range(1, 33))
device = torch.device("cuda")
tok = AutoTokenizer.from_pretrained(CLIP_NAME)
clip = CLIPTextModel.from_pretrained(CLIP_NAME).to(device).eval()


def slug(t):
    return "-".join(x for x in "".join(c if c.isalnum() else "-" for c in t.lower()).split("-") if x)


for arch, ckpt in (("unet", "out/block-unet/checkpoint.pt"), ("dit", "out/block/checkpoint.pt")):
    state = torch.load(ckpt, map_location=device)
    model = (TextureDiT() if arch == "dit" else TextureUNet()).to(device)
    model.load_state_dict(state["ema"])
    model.eval()
    grid = sample_grid(model, clip, tok, PROMPTS, SEEDS, device, cfg=3.0)  # [S,P,4,16,16]
    out = Path(f"out/sweep256/{arch}")
    out.mkdir(parents=True, exist_ok=True)
    for s, seed in enumerate(SEEDS):
        for p, prompt in enumerate(PROMPTS):
            rgba = ((grid[s, p].clamp(-1, 1) + 1) * 127.5).byte().permute(1, 2, 0).cpu().numpy()
            from PIL import Image
            Image.fromarray(rgba, "RGBA").save(out / f"{p:02d}_{slug(prompt)}_s{seed}.png")
    print(arch, "wrote", len(SEEDS) * len(PROMPTS))
