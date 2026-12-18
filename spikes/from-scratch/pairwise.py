"""Blind pairwise sheets for the two shortlisted models (DiT vs UNet)."""
import json
import random
from pathlib import Path

import numpy as np
from PIL import Image, ImageDraw, ImageFont

ROOT = Path(__file__).resolve().parent
OUT = ROOT / "out/pairwise"
PROMPTS = ["stone bricks", "oak planks", "glowing crystal block", "mossy stone",
           "red mushroom block", "sandstone", "obsidian", "lava block"]
MODELS = {"dit": "out/block/sheet-final.png", "unet": "out/block-unet/sheet-final.png"}
SCALE = 10
CELL = 16 * SCALE
GAP = 8
LABEL_H = 22

try:
    font = ImageFont.truetype("C:/Windows/Fonts/arial.ttf", 16)
    bold = ImageFont.truetype("C:/Windows/Fonts/arialbd.ttf", 18)
except OSError:
    font = bold = ImageFont.load_default()


def cells(path):
    img = np.array(Image.open(ROOT / path).convert("RGB"))
    return [img[r * 128:(r + 1) * 128, c * 128:(c + 1) * 128][::8, ::8] for r in range(8) for c in range(4)]


pool = {name: cells(path) for name, path in MODELS.items()}
rng = random.Random(4321)
key = {}
for half in range(2):
    chunk = list(range(half * 4, half * 4 + 4))
    sheet = Image.new("RGB", (GAP + 2 * (CELL + GAP), GAP + len(chunk) * (LABEL_H + CELL + GAP)), (28, 28, 28))
    draw = ImageDraw.Draw(sheet)
    for row, p in enumerate(chunk):
        y = GAP + row * (LABEL_H + CELL + GAP)
        draw.text((GAP, y), f"{p + 1}. {PROMPTS[p]}", fill=(235, 235, 235), font=font)
        order = ["dit", "unet"]
        rng.shuffle(order)
        key[PROMPTS[p]] = {"L": order[0], "R": order[1]}
        for c, side in enumerate("LR"):
            x = GAP + c * (CELL + GAP)
            draw.text((x + CELL // 2 - 5, y + 2), side, fill=(255, 210, 90), font=bold)
            img = Image.fromarray(pool[order[c]][p * 4]).resize((CELL, CELL), Image.NEAREST)
            sheet.paste(img, (x, y + LABEL_H))
    sheet.save(OUT / f"pairwise-{half + 1}.png")
    print("saved", OUT / f"pairwise-{half + 1}.png")
(OUT / "key.json").write_text(json.dumps(key, indent=2))
