"""Sample a trained checkpoint at several CFG values/steps."""
import argparse
from pathlib import Path

import torch
from transformers import AutoTokenizer, CLIPTextModel

from model import TextureDiT
from unet import TextureUNet
from train import CLIP_NAME, sample

ap = argparse.ArgumentParser()
ap.add_argument("--checkpoint", default="out/block/checkpoint.pt")
ap.add_argument("--out", default="out/block")
ap.add_argument("--steps", default="25")
ap.add_argument("--cfg", default="1.5,3.0,5.0")
ap.add_argument("--arch", default="dit", choices=["dit", "unet"])
a = ap.parse_args()
device = torch.device("cuda")
state = torch.load(a.checkpoint, map_location=device)
model = (TextureDiT() if a.arch == "dit" else TextureUNet()).to(device)
model.load_state_dict(state["ema"])
model.eval()
tok = AutoTokenizer.from_pretrained(CLIP_NAME)
clip = CLIPTextModel.from_pretrained(CLIP_NAME).to(device).eval()
prompts = ["stone bricks", "oak planks", "glowing crystal block", "mossy stone",
           "red mushroom block", "sandstone", "obsidian", "lava block"]
out = Path(a.out)
for cfg in [float(x) for x in a.cfg.split(",")]:
    for steps in [int(x) for x in a.steps.split(",")]:
        sample(model, clip, tok, prompts, device, out / f"cfg-{cfg}-steps-{steps}.png",
               n=4, steps=steps, cfg=cfg)
        print("wrote", out / f"cfg-{cfg}-steps-{steps}.png")
