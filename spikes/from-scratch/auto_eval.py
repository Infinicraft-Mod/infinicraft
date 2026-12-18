"""Automatic texture evaluation against held-out vanilla block textures.

No model is trained on vanilla, so it is an out-of-distribution reference.
Metrics: KID (polynomial-kernel MMD) in frozen CLIP feature space, and prompt
retrieval: nearest vanilla texture to each generated sample, checked against
the prompt's material keywords.
"""
import io
import zipfile
from pathlib import Path

import numpy as np
import torch
from PIL import Image
from transformers import CLIPImageProcessor, CLIPModel

ROOT = Path(__file__).resolve().parent
JAR = Path.home() / ".gradle/caches/fabric-loom/26.3/minecraft-client.jar"
device = torch.device("cuda")

PROMPTS = ["stone bricks", "oak planks", "glowing crystal block", "mossy stone",
           "red mushroom block", "sandstone", "obsidian", "lava block"]
KEYWORDS = [["stone"], ["plank"], ["glowstone", "amethyst", "crystal"], ["moss"],
            ["mushroom"], ["sandstone"], ["obsidian"], ["lava", "magma"]]

MODELS = {
    "pixy-base": ("../pixy-lora/out/run5/eval-base.png", 96, 6, 8),
    "pixy-run5-lora": ("../pixy-lora/out/run5/eval-lora.png", 96, 6, 8),
    "fromscratch-unet": ("out/block-unet/sheet-final.png", 128, 8, 8),
    "fromscratch-dit": ("out/block/sheet-final.png", 128, 8, 8),
}


def cells(path, cell, scale, rows, cols=4):
    img = np.array(Image.open(path).convert("RGBA"))
    out = []
    for r in range(rows):
        for c in range(cols):
            out.append(img[r * cell:(r + 1) * cell, c * cell:(c + 1) * cell][::scale, ::scale, :16])
    return out


def to_rgb(rgba):
    a = rgba[..., 3:4].astype(np.float32) / 255
    rgb = rgba[..., :3].astype(np.float32)
    return Image.fromarray((rgb * a + 128 * (1 - a)).astype(np.uint8), "RGB")


def vanilla_textures():
    out = []
    with zipfile.ZipFile(JAR) as z:
        for name in z.namelist():
            if not (name.startswith("assets/minecraft/textures/block/") and name.endswith(".png")):
                continue
            try:
                img = Image.open(io.BytesIO(z.read(name))).convert("RGBA")
            except Exception:
                continue
            if img.size != (16, 16):
                continue
            arr = np.array(img)
            if (arr[..., 3] > 0).mean() < 0.5:
                continue
            out.append((Path(name).stem, to_rgb(arr)))
    return out


def embed(images, clip, processor, batch=64):
    feats = []
    with torch.no_grad():
        for i in range(0, len(images), batch):
            inputs = processor(images=images[i:i + batch], return_tensors="pt").to(device)
            vision = clip.vision_model(pixel_values=inputs["pixel_values"]).pooler_output
            feats.append(clip.visual_projection(vision).float().cpu())
    return torch.cat(feats)


def kid(x, y, trials=50, subset=24, degree=3):
    d = x.shape[1]
    vals = []
    for t in range(trials):
        g = torch.Generator().manual_seed(t)
        xi = x[torch.randperm(len(x), generator=g)[:subset]]
        yi = y[torch.randperm(len(y), generator=g)[:subset]]
        k = lambda a, b: ((a @ b.T) / d + 1) ** degree
        vals.append(k(xi, xi).mean() + k(yi, yi).mean() - 2 * k(xi, yi).mean())
    return float(torch.stack(vals).mean())


def main():
    clip = CLIPModel.from_pretrained("openai/clip-vit-base-patch32").to(device).eval()
    processor = CLIPImageProcessor.from_pretrained("openai/clip-vit-base-patch32")
    vanilla = vanilla_textures()
    print("vanilla block textures:", len(vanilla))
    vfeat = embed([im for _, im in vanilla], clip, processor)
    vnorm = vfeat / vfeat.norm(dim=-1, keepdim=True)

    print(f"{'model':17s} {'KID':>8s} {'top1':>5s} {'top3':>5s}")
    for name, (path, cell, scale, rows) in MODELS.items():
        imgs = [to_rgb(x) for x in cells(path, cell, scale, rows)]
        feat = embed(imgs, clip, processor)
        norm = feat / feat.norm(dim=-1, keepdim=True)
        sims = norm @ vnorm.T
        top1 = top3 = 0
        per = []
        for p in range(len(PROMPTS)):
            for s in range(4):
                sim = sims[p * 4 + s]
                order = sim.argsort(descending=True)
                hit1 = any(k in vanilla[order[0]][0] for k in KEYWORDS[p])
                hit3 = any(any(k in vanilla[o][0] for k in KEYWORDS[p]) for o in order[:3])
                top1 += hit1
                top3 += hit3
                per.append((PROMPTS[p], vanilla[order[0]][0]))
        n = len(PROMPTS) * 4
        print(f"{name:17s} {kid(feat, vfeat):8.4f} {top1 / n:5.2f} {top3 / n:5.2f}")
        if name == "fromscratch-dit":
            for prompt, best in per[:8]:
                print("   ", prompt, "->", best)


if __name__ == "__main__":
    main()
