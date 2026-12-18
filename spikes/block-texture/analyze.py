"""Metrics and contact sheets for the block-texture spike (numpy + PIL only)."""
import json
import math
import sys
from pathlib import Path

import numpy as np
from PIL import Image

ROOT = Path(__file__).resolve().parent
OUT = ROOT / "out"
SHEETS = ROOT / "sheets"
SCALE = 8
BAND = 2


def load(path):
    return np.array(Image.open(path).convert("RGBA"))


def seam_error(img):
    rgb = img[:, :, :3].astype(np.float32)
    horiz = np.abs(rgb[:, 0] - rgb[:, -1]).mean()
    vert = np.abs(rgb[0, :] - rgb[-1, :]).mean()
    return float((horiz + vert) / 2)


def tileable(img, band=BAND):
    a = img.astype(np.float32).copy()
    h, w = a.shape[:2]
    for x in range(band):
        for y in range(h):
            avg = (a[y, x] + a[y, w - 1 - x]) / 2
            a[y, x] = avg
            a[y, w - 1 - x] = avg
    for y in range(band):
        for x in range(w):
            avg = (a[y, x] + a[h - 1 - y, x]) / 2
            a[y, x] = avg
            a[h - 1 - y, x] = avg
    return np.clip(np.rint(a), 0, 255).astype(np.uint8)


def metrics(img):
    rgb = img[:, :, :3].reshape(-1, 3)
    colors = len({tuple(c) for c in rgb})
    return {
        "opaque": float((img[:, :, 3] == 255).mean()),
        "seam": seam_error(img),
        "seam_tiled": seam_error(tileable(img)),
        "colors": colors,
    }


def main():
    meta = {}
    for line in (OUT / "meta.csv").read_text().splitlines()[1:]:
        if not line:
            continue
        cand, prompt, kind, seed, rel, ms = line.rsplit(",", 5)
        meta[rel] = {"candidate": cand, "prompt": prompt.strip('"'), "kind": kind, "seed": int(seed), "ms": int(ms)}

    rows = []
    for rel, m in meta.items():
        path = OUT / rel
        if not path.exists():
            continue
        img = load(path)
        row = {**m, **metrics(img), "rel": rel}
        rows.append(row)

    with open(OUT / "metrics.csv", "w", encoding="utf-8") as fh:
        fh.write("candidate,prompt,kind,seed,ms,opaque,seam,seam_tiled,colors,rel\n")
        for r in rows:
            fh.write(f"{r['candidate']},\"{r['prompt']}\",{r['kind']},{r['seed']},{r['ms']},"
                     f"{r['opaque']:.4f},{r['seam']:.2f},{r['seam_tiled']:.2f},{r['colors']},{r['rel']}\n")

    summary = []
    for cand in sorted({r["candidate"] for r in rows}):
        for kind in ("block", "item"):
            sel = [r for r in rows if r["candidate"] == cand and r["kind"] == kind]
            if not sel:
                continue
            def med(key):
                return float(np.median([r[key] for r in sel]))
            summary.append(
                f"{cand:<11} {kind:<5} n={len(sel):<3} opaque={med('opaque'):.3f} "
                f"seam={med('seam'):5.2f} seam_tiled={med('seam_tiled'):5.2f} "
                f"colors={med('colors'):5.1f} ms={med('ms'):6.0f}")
    text = "\n".join(summary)
    (OUT / "summary.txt").write_text(text + "\n", encoding="utf-8")
    print(text)

    SHEETS.mkdir(exist_ok=True)
    prompts = [json.loads(line) for line in (ROOT / "prompts.jsonl").read_text().splitlines()]
    seeds = sorted({r["seed"] for r in rows})
    for cand in sorted({r["candidate"] for r in rows}):
        cell = 16 * SCALE
        gap = 4
        width = len(seeds) * cell + (len(seeds) + 1) * gap
        height = len(prompts) * cell + (len(prompts) + 1) * gap
        sheet = Image.new("RGB", (width, height), (40, 40, 40))
        for row, p in enumerate(prompts):
            for col, seed in enumerate(seeds):
                rel = next((r["rel"] for r in rows if r["candidate"] == cand
                            and r["prompt"] == p["text"] and r["seed"] == seed), None)
                if not rel:
                    continue
                img = Image.open(OUT / rel).convert("RGBA")
                bg = Image.new("RGBA", img.size, (90, 90, 90, 255))
                img = Image.alpha_composite(bg, img).convert("RGB").resize((cell, cell), Image.NEAREST)
                sheet.paste(img, (gap + col * (cell + gap), gap + row * (cell + gap)))
        sheet.save(SHEETS / f"{cand}.png")
        print(f"sheet -> sheets/{cand}.png")


if __name__ == "__main__":
    main()
