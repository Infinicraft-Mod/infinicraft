"""Text-conditioning diagnostic: between-prompt separation vs within-prompt seed spread."""
import argparse

import numpy as np
import torch

from model import TextureDiT
from unet import TextureUNet
from train import CLIP_NAME, encode_text

PROMPTS = ["stone bricks", "oak planks", "glowing crystal block", "mossy stone",
           "red mushroom block", "sandstone", "obsidian", "lava block"]


@torch.no_grad()
def sample_grid(model, clip, tok, prompts, seeds, device, cfg, steps=25):
    ctx, mask = encode_text(clip, tok, prompts, device)
    p = len(prompts)
    uncond_ctx = torch.zeros_like(ctx)
    uncond_mask = torch.zeros_like(mask)
    uncond_mask[:, 0] = True
    outs = []
    for seed in seeds:
        gen = torch.Generator(device=device).manual_seed(seed)
        noise = torch.randn(1, 4, 16, 16, generator=gen, device=device)
        x = noise.expand(p, -1, -1, -1).clone()
        for i in range(steps):
            t = 1.0 - i / steps
            tt = torch.full((p * 2,), t, device=device)
            with torch.autocast("cuda", dtype=torch.bfloat16):
                v = model(torch.cat([x, x]), tt, torch.cat([ctx, uncond_ctx]), torch.cat([mask, uncond_mask]))
            v = v.float()
            vc, vu = v[:p], v[p:]
            v = vu + cfg * (vc - vu)
            x = x - v / steps
        outs.append(x.clamp(-1, 1))
    return torch.stack(outs, 0)  # [S,P,4,16,16]


def pair_mean(a):
    n = a.shape[0]
    d = torch.cdist(a, a)
    return d[~torch.eye(n, dtype=torch.bool, device=a.device)].mean().item()


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--arch", default="unet", choices=["dit", "unet"])
    ap.add_argument("--checkpoint", default="out/block-unet/checkpoint.pt")
    ap.add_argument("--cfg", default="1.0,3.0,5.0")
    ap.add_argument("--seeds", default="1,2,3,4")
    ap.add_argument("--prompts-file", default="")
    a = ap.parse_args()
    device = torch.device("cuda")
    state = torch.load(a.checkpoint, map_location=device)
    model = (TextureDiT() if a.arch == "dit" else TextureUNet()).to(device)
    model.load_state_dict(state["ema"])
    model.eval()
    from transformers import AutoTokenizer, CLIPTextModel
    tok = AutoTokenizer.from_pretrained(CLIP_NAME)
    clip = CLIPTextModel.from_pretrained(CLIP_NAME).to(device).eval()
    seeds = [int(x) for x in a.seeds.split(",")]
    prompts = PROMPTS
    if a.prompts_file:
        prompts = [l.strip() for l in __import__("pathlib").Path(a.prompts_file).read_text().splitlines() if l.strip()]
    print(f"{'cfg':>5s} {'within':>8s} {'between':>8s} {'ratio':>6s}")
    for cfg in [float(x) for x in a.cfg.split(",")]:
        grid = sample_grid(model, clip, tok, prompts, seeds, device, cfg)
        z = grid.permute(1, 0, 2, 3, 4).reshape(len(prompts), len(seeds), -1)
        within = float(np.mean([pair_mean(z[p]) for p in range(len(prompts))]))
        between = pair_mean(z.mean(1))
        print(f"{cfg:5.1f} {within:8.3f} {between:8.3f} {between / max(within, 1e-9):6.2f}")


if __name__ == "__main__":
    main()
