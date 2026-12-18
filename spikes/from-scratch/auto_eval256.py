"""KID + retrieval with 256 samples per model against held-out vanilla textures."""
import re
from pathlib import Path

import numpy as np
import torch
from PIL import Image
from transformers import CLIPImageProcessor, CLIPModel

from auto_eval import KEYWORDS, PROMPTS, embed, kid, to_rgb, vanilla_textures

DIRS = {
    "pixy-base": Path("../block-texture/out/sweep256/base/pixy"),
    "pixy-run5-lora": Path("../block-texture/out/sweep256/lora/pixy"),
    "fromscratch-unet": Path("out/sweep256/unet"),
    "fromscratch-dit": Path("out/sweep256/dit"),
    "pixy-tiles-lora": Path("../block-texture/out/tiles-lora/pixy"),
}
device = torch.device("cuda")

clip = CLIPModel.from_pretrained("openai/clip-vit-base-patch32").to(device).eval()
processor = CLIPImageProcessor.from_pretrained("openai/clip-vit-base-patch32")
vanilla = vanilla_textures()
vfeat = embed([im for _, im in vanilla], clip, processor)
vnorm = vfeat / vfeat.norm(dim=-1, keepdim=True)
print("vanilla", len(vanilla))

print(f"{'model':17s} {'n':>4s} {'KID':>8s} {'top1':>5s} {'top3':>5s}")
for name, d in DIRS.items():
    files = sorted(d.glob("*.png"))
    if len(files) < 64:
        print(f"{name:17s} {len(files):4d}  (not ready)")
        continue
    items = []
    for f in files:
        m = re.match(r"(?:block_)?(\d{2})_", f.name)
        if m and int(m.group(1)) < len(PROMPTS):
            items.append((int(m.group(1)), Image.open(f).convert("RGBA")))
    imgs = [to_rgb(np.array(im)) for _, im in items]
    feat = embed(imgs, clip, processor)
    norm = feat / feat.norm(dim=-1, keepdim=True)
    sims = norm @ vnorm.T
    top1 = top3 = 0
    for k, (p, _) in enumerate(items):
        order = sims[k].argsort(descending=True)
        top1 += any(x in vanilla[order[0]][0] for x in KEYWORDS[p])
        top3 += any(any(x in vanilla[o][0] for x in KEYWORDS[p]) for o in order[:3])
    n = len(items)
    print(f"{name:17s} {n:4d} {kid(feat, vfeat):8.4f} {top1 / n:5.2f} {top3 / n:5.2f}")
