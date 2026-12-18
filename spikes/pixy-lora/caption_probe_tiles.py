"""Sample base vs LoRA on the exact in-game caption and a few variants."""
from pathlib import Path

import torch
from transformers import AutoTokenizer, CLIPTextModel

import eval_lora as ev
import train_lora as tl

RAW = [
    "block texture A red Block Stick made from Block and Stick.",
    "block texture Block Stick red pixel art",
    "Minecraft mod texture, 16x16 pixel art, red Block Stick",
    "stone bricks",
    "oak planks",
]
CAPTIONS = [" ".join(c.split()[:8]) for c in RAW]  # emulate PixyTextureProvider.shortCaption
print(CAPTIONS)

device = torch.device("cuda")
base, cfg = ev.load_base(device)
tok = AutoTokenizer.from_pretrained(cfg["text_encoder"]["name"])
clip = CLIPTextModel.from_pretrained(cfg["text_encoder"]["name"]).to(device).eval()
pal_lab = tl.srgb_to_oklab(torch.from_numpy(tl.ENDESGA32).float() / 255.0)

ev.generate_sheet(base, clip, tok, tl.ENDESGA32, pal_lab, CAPTIONS, device, Path("out/caption-tiles-base.png"))
del base
lora, _ = ev.load_base(device)
ev.merge_lora(lora, "out/tiles-lora/lora-best.safetensors", 16, 16)
ev.generate_sheet(lora, clip, tok, tl.ENDESGA32, pal_lab, CAPTIONS, device, Path("out/caption-tiles-lora.png"))
print("wrote out/caption-tiles-base.png out/caption-tiles-lora.png")
