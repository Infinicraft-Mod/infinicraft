"""Base Pixy vs Pixy+LoRA comparison using the spike metrics."""
import argparse
import json
import sys
from pathlib import Path

import numpy as np
import torch
from safetensors.torch import load_file

sys.path.insert(0, str(Path(__file__).resolve().parent))
sys.path.insert(0, str(Path(__file__).resolve().parent / "models"))
import train_lora as tl  # noqa: E402
from model import ModelConfig, PaletteSpriteModel  # noqa: E402

PROMPTS_BLOCK = ["stone bricks", "oak planks", "glowing crystal block", "mossy stone",
                 "red mushroom block", "sandstone", "obsidian", "lava block"]
PROMPTS_ITEM = ["iron sword", "red potion", "treasure chest", "green slime"]


def load_base(device):
    cfg = json.loads((tl.ROOT / "models/pixy-config.json").read_text())
    model = PaletteSpriteModel(ModelConfig(**cfg["model_cfg"]))
    model.load_state_dict(load_file(str(tl.ROOT / "models/pixy/model.safetensors")))
    return model.to(device).eval(), cfg


def merge_lora(model, lora_path, rank, alpha):
    tl.add_lora(model, rank, alpha)
    model.to(next(model.parameters()).device)
    state = load_file(lora_path)
    model.load_state_dict(state, strict=False)
    for block in model.blocks:
        for name in ("qkv", "proj", "w12", "w3"):
            wrapper = getattr(block, name)
            wrapper.base.weight.data += (wrapper.B @ wrapper.A) * wrapper.scale
            setattr(block, name, wrapper.base)
    return model


@torch.no_grad()
def generate_sheet(model, clip, tok, pal_rgb, pal_lab, prompts, device, path, n=4, steps=12, cfg=3.0):
    valid = torch.ones(n, pal_lab.shape[0], dtype=torch.bool, device=device)
    cells = []
    for prompt in prompts:
        feat, m = tl.encode_text(clip, tok, [prompt], device)
        text, mask = feat.repeat(n, 1, 1).to(device), m.repeat(n, 1).to(device)
        pix = tl.pixy_sample(model, text, mask, pal_lab[None].expand(n, -1, -1).contiguous().to(device),
                            valid, steps=steps, cfg=cfg, seed=0).view(n, 16, 16).cpu().numpy()
        for k in range(n):
            rgba = np.zeros((16, 16, 4), np.uint8)
            rgba[..., :3] = np.concatenate([np.zeros((1, 3), np.uint8), pal_rgb])[pix[k]]
            rgba[..., 3] = (pix[k] > 0) * 255
            cells.append(rgba)
    rows = np.concatenate([np.concatenate(cells[i * n:(i + 1) * n], 1) for i in range(len(prompts))], 0)
    from PIL import Image
    Image.fromarray(rows).resize((16 * n * 6, 16 * len(prompts) * 6), Image.NEAREST).save(path)


def metrics(rgba):
    rgb = rgba[..., :3].reshape(-1, 3)
    colors = len({tuple(c) for c in rgb})
    edge = (np.abs(rgb.reshape(16, 16, 3)[:, 0] - rgb.reshape(16, 16, 3)[:, -1]).mean()
            + np.abs(rgb.reshape(16, 16, 3)[0] - rgb.reshape(16, 16, 3)[-1]).mean()) / 2
    return float((rgba[..., 3] == 255).mean()), float(edge), colors


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--lora", default="out/run1/lora-final.safetensors")
    ap.add_argument("--rank", type=int, default=16)
    ap.add_argument("--alpha", type=int, default=16)
    ap.add_argument("--out", default="out/run1")
    ap.add_argument("--prompts-file", default="")
    ap.add_argument("--cfg", type=float, default=3.0)
    ap.add_argument("--steps", type=int, default=12)
    a = ap.parse_args()
    device = torch.device("cuda")
    out = Path(a.out)
    from transformers import AutoTokenizer, CLIPTextModel
    cfg = json.loads((tl.ROOT / "models/pixy-config.json").read_text())
    tok = AutoTokenizer.from_pretrained(cfg["text_encoder"]["name"])
    clip = CLIPTextModel.from_pretrained(cfg["text_encoder"]["name"]).to(device).eval()
    pal_lab = tl.srgb_to_oklab(torch.from_numpy(tl.ENDESGA32).float() / 255.0)
    prompts = PROMPTS_BLOCK + PROMPTS_ITEM
    if a.prompts_file:
        prompts = [l.strip().replace("_", " ") for l in Path(a.prompts_file).read_text().splitlines() if l.strip()][:16]

    base, _ = load_base(device)
    generate_sheet(base, clip, tok, tl.ENDESGA32, pal_lab, prompts, device, out / "eval-base.png", steps=a.steps, cfg=a.cfg)
    del base

    lora, _ = load_base(device)
    merge_lora(lora, str(Path(a.lora)), a.rank, a.alpha)
    generate_sheet(lora, clip, tok, tl.ENDESGA32, pal_lab, prompts, device, out / "eval-lora.png", steps=a.steps, cfg=a.cfg)
    print("wrote", out / "eval-base.png", out / "eval-lora.png")


if __name__ == "__main__":
    main()
