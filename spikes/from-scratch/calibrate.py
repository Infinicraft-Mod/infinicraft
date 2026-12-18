"""Correlate automatic per-image texture metrics with the blind human ratings."""
import json
from pathlib import Path

import numpy as np
import torch
from PIL import Image
from transformers import AutoTokenizer, CLIPImageProcessor, CLIPModel

from auto_eval import to_rgb, vanilla_textures

ROOT = Path(__file__).resolve().parent
SCALE, CELL, GAP, LABEL = 10, 160, 8, 22
SCORES = [
    [3, 5, 0, 7],
    [3, 4, 5, 0],
    [4, 3, 5, 0],
    [4, 4, 0, 3],
    [9, 4, 2, 0],
    [3, 4, 0, 4],
]
device = torch.device("cuda")
key = json.loads((ROOT / "out/blind/key.json").read_text())
prompts = list(key)
sheet = np.array(Image.open(ROOT / "out/blind/blind-sheet.png").convert("RGB"))

clip = CLIPModel.from_pretrained("openai/clip-vit-base-patch32").to(device).eval()
processor = CLIPImageProcessor.from_pretrained("openai/clip-vit-base-patch32")
tok = AutoTokenizer.from_pretrained("openai/clip-vit-base-patch32")
vanilla = vanilla_textures()
with torch.no_grad():
    vfeat = clip.visual_projection(clip.vision_model(
        pixel_values=processor(images=[im for _, im in vanilla], return_tensors="pt")["pixel_values"].to(device)).pooler_output)
    vfeat = vfeat / vfeat.norm(dim=-1, keepdim=True)
    tenc = tok(prompts, padding=True, return_tensors="pt").to(device)
    tfeat = clip.text_projection(clip.text_model(**tenc).pooler_output)
    tfeat = tfeat / tfeat.norm(dim=-1, keepdim=True)

imgs, texts, humans, models = [], [], [], []
for r, prompt in enumerate(prompts):
    y = GAP + r * (LABEL + CELL + GAP) + LABEL
    for c, letter in enumerate("ABCD"):
        x = GAP + c * (CELL + GAP)
        cell = sheet[y:y + CELL, x:x + CELL]
        small = cell[::SCALE, ::SCALE]
        imgs.append(small)
        texts.append(r)
        humans.append(SCORES[r][c])
        models.append(key[prompt][letter])

with torch.no_grad():
    inputs = processor(images=[Image.fromarray(i) for i in imgs], return_tensors="pt").to(device)
    feat = clip.visual_projection(clip.vision_model(**inputs).pooler_output)
    feat = feat / feat.norm(dim=-1, keepdim=True)
align = (feat * tfeat[texts]).sum(-1).cpu().numpy()
vanilla_nn = (feat @ vfeat.T).max(-1).values.cpu().numpy()
seam, colors = [], []
for i in imgs:
    a = i.astype(np.float32)
    seam.append((np.abs(a[:, 0] - a[:, -1]).mean() + np.abs(a[0] - a[-1]).mean()) / 2)
    colors.append(len({tuple(x) for x in i.reshape(-1, 3)}))
me = {"align": np.array(align), "vanilla_nn": vanilla_nn,
      "seam": np.array(seam), "colors": np.array(colors)}


def rankdata(a):
    order = np.argsort(a, kind="mergesort")
    ranks = np.empty(len(a), float)
    ranks[order] = np.arange(1, len(a) + 1)
    for v in np.unique(a):
        idx = np.where(a == v)[0]
        ranks[idx] = ranks[idx].mean()
    return ranks


def spearman(a, b):
    return float(np.corrcoef(rankdata(np.asarray(a)), rankdata(np.asarray(b)))[0, 1])


h = np.array(humans, float)
print("human mean per model:")
for m in sorted(set(models)):
    sel = np.array([x for x, mm in zip(h, models) if mm == m])
    print(f"  {m:17s} {sel.mean():5.2f}  n={len(sel)}")
print("\nSpearman(metric, human), all 24:")
for name, val in me.items():
    print(f"  {name:10s} rho={spearman(val, h):+.3f}")
print("\nwithin-model Spearman (both centered by model mean):")
for name, val in me.items():
    v, hh = val.astype(float).copy(), h.copy()
    for m in set(models):
        sel = np.array([x == m for x in models])
        v[sel] -= v[sel].mean(); hh[sel] -= hh[sel].mean()
    print(f"  {name:10s} rho={spearman(v, hh):+.3f}")
print("\nmodel-level Spearman (n=4):")
for name, val in me.items():
    ms = sorted(set(models))
    mv = [val[[x == m for x in models]].mean() for m in ms]
    mh = [h[[x == m for x in models]].mean() for m in ms]
    print(f"  {name:10s} rho={spearman(mv, mh):+.3f}")
