"""Train the from-scratch 16x16 texture diffusion model (personal-use data).

Flow matching on RGBA 16x16 with CLIP text cross-attention. Holds out whole mods
for validation and writes sample sheets/checkpoints.
"""
import argparse
import copy
import io
import math
import zlib

import numpy as np
import pandas as pd
import torch
import torch.nn.functional as F
from PIL import Image
from transformers import AutoTokenizer, CLIPTextModel

from model import TextureDiT
from unet import TextureUNet

SHARDS = ["../pixy-lora/data/full/data/train-00000-of-00002.parquet",
          "../pixy-lora/data/full/data/train-00001-of-00002.parquet"]
CLIP_NAME = "openai/clip-vit-base-patch32"
SCALE = 8


def load_rows(kind, limit=0):
    df = pd.concat([pd.read_parquet(p) for p in SHARDS], ignore_index=True)
    if kind != "all":
        df = df[df["type"] == kind].reset_index(drop=True)
    captions = df["text"].tolist()
    images = [v["bytes"] for v in df["image"]]
    groups = df["mod_slug"].tolist()
    if limit:
        captions, images, groups = captions[:limit], images[:limit], groups[:limit]
    return captions, images, groups


def image_tensor(raw):
    img = Image.open(io.BytesIO(raw)).convert("RGBA")
    if img.size != (16, 16):
        img = img.resize((16, 16), Image.NEAREST)
    arr = np.asarray(img, dtype=np.float32) / 127.5 - 1.0
    return torch.from_numpy(arr).permute(2, 0, 1).contiguous()


@torch.no_grad()
def encode_text(clip, tok, captions, device):
    enc = tok(captions, padding="max_length", max_length=32, truncation=True, return_tensors="pt")
    out = clip(input_ids=enc["input_ids"].to(device), attention_mask=enc["attention_mask"].to(device))
    return out.last_hidden_state, enc["attention_mask"].bool().to(device)


def drop_text(ctx, mask, prob):
    drop = torch.rand(ctx.shape[0], device=ctx.device) < prob
    if drop.any():
        ctx[drop] = 0
        mask[drop] = False
        mask[drop, 0] = True
    return ctx, mask


@torch.no_grad()
def sample(model, clip, tok, prompts, device, path, n=4, steps=25, cfg=3.0):
    model.eval()
    ctx, mask = encode_text(clip, tok, prompts, device)
    ctx = ctx.repeat_interleave(n, 0)
    mask = mask.repeat_interleave(n, 0)
    uncond_ctx = torch.zeros_like(ctx)
    uncond_mask = torch.zeros_like(mask)
    uncond_mask[:, 0] = True
    x = torch.randn(ctx.shape[0], 4, 16, 16, device=device)
    for i in range(steps):
        t = 1.0 - i / steps
        tt = torch.full((x.shape[0] * 2,), t, device=device)
        with torch.autocast("cuda", dtype=torch.bfloat16):
            v = model(torch.cat([x, x]), tt, torch.cat([ctx, uncond_ctx]), torch.cat([mask, uncond_mask]))
        v = v.float()
        vc, vu = v[:x.shape[0]], v[x.shape[0]:]
        v = vu + cfg * (vc - vu)
        x = x - v / steps
    rgba = ((x.clamp(-1, 1) + 1) * 127.5).byte().permute(0, 2, 3, 1).cpu().numpy()
    cells = []
    for img in rgba:
        a = img[..., 3:4].astype(np.float32) / 255
        rgb = img[..., :3].astype(np.float32) * a + 90 * (1 - a)
        cells.append(np.concatenate([rgb.astype(np.uint8), np.full((16, 16, 1), 255, np.uint8)], -1))
    rows = [np.concatenate(cells[i * n:(i + 1) * n], 1) for i in range(len(prompts))]
    sheet = np.concatenate(rows, 0)
    Image.fromarray(sheet).resize((sheet.shape[1] * SCALE, sheet.shape[0] * SCALE), Image.NEAREST).save(path)
    model.train()


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--type", default="block", choices=["block", "item", "all"])
    ap.add_argument("--arch", default="dit", choices=["dit", "unet"])
    ap.add_argument("--steps", type=int, default=10000)
    ap.add_argument("--batch", type=int, default=128)
    ap.add_argument("--lr", type=float, default=2e-4)
    ap.add_argument("--seam-weight", type=float, default=0.05)
    ap.add_argument("--val-fraction", type=float, default=0.15)
    ap.add_argument("--val-every", type=int, default=500)
    ap.add_argument("--save-every", type=int, default=1000)
    ap.add_argument("--sample-every", type=int, default=1000)
    ap.add_argument("--limit", type=int, default=0)
    ap.add_argument("--out", default="out/block")
    ap.add_argument("--resume", action="store_true")
    a = ap.parse_args()

    torch.manual_seed(0)
    np.random.seed(0)
    device = torch.device("cuda")
    out = __import__("pathlib").Path(a.out)
    out.mkdir(parents=True, exist_ok=True)

    captions, images, groups = load_rows(a.type, a.limit)
    mods = sorted(set(groups))
    val_mods = {m for m in mods if zlib.crc32(m.encode()) % 100 < int(a.val_fraction * 100)}
    if not val_mods:
        val_mods = {mods[0]}
    train_idx = np.array([i for i, g in enumerate(groups) if g not in val_mods])
    val_idx = np.array([i for i, g in enumerate(groups) if g in val_mods][:256])
    print(f"rows={len(captions)} train={len(train_idx)} val={len(val_idx)} val_mods={len(val_mods)}", flush=True)

    tok = AutoTokenizer.from_pretrained(CLIP_NAME)
    clip = CLIPTextModel.from_pretrained(CLIP_NAME).to(device).eval()
    for p in clip.parameters():
        p.requires_grad_(False)

    model = (TextureDiT() if a.arch == "dit" else TextureUNet()).to(device)
    ema = copy.deepcopy(model).eval()
    for p in ema.parameters():
        p.requires_grad_(False)
    print("params", sum(p.numel() for p in model.parameters()), flush=True)

    opt = torch.optim.AdamW(model.parameters(), lr=a.lr, betas=(0.9, 0.95), weight_decay=0.01)
    start = 0
    ckpt = out / "checkpoint.pt"
    if a.resume and ckpt.exists():
        state = torch.load(ckpt, map_location=device)
        model.load_state_dict(state["model"])
        ema.load_state_dict(state["ema"])
        opt.load_state_dict(state["opt"])
        start = state["step"] + 1
        print("resumed at", start, flush=True)

    val_x0 = torch.stack([image_tensor(images[int(i)]) for i in val_idx]).to(device)
    v_ctx, v_mask = encode_text(clip, tok, [captions[int(i)] for i in val_idx], device)
    v_noise = torch.randn_like(val_x0)
    v_t = torch.full((len(val_idx),), 0.5, device=device)
    v_xt = (1 - v_t[:, None, None, None]) * val_x0 + v_t[:, None, None, None] * v_noise
    v_target = v_noise - val_x0

    def val_score(net):
        net.eval()
        with torch.no_grad(), torch.autocast("cuda", dtype=torch.bfloat16):
            pred = net(v_xt, v_t, v_ctx, v_mask).float()
        mse = F.mse_loss(pred, v_target).item()
        x0 = (v_xt - v_t[:, None, None, None] * pred).clamp(-1, 1)
        seam = (((x0[:, :, :, 0] - x0[:, :, :, -1]).abs().mean()
                 + (x0[:, :, 0, :] - x0[:, :, -1, :]).abs().mean()) / 2).item()
        net.train()
        return mse, seam

    prompts = ["stone bricks", "oak planks", "glowing crystal block", "mossy stone",
               "red mushroom block", "sandstone", "obsidian", "lava block"]
    warmup = min(500, a.steps // 10)

    def lr_at(step):
        if step < warmup:
            return a.lr * (step + 1) / warmup
        progress = (step - warmup) / max(1, a.steps - warmup)
        return a.lr * 0.5 * (1 + math.cos(math.pi * progress))

    losses = []
    model.train()
    for step in range(start, a.steps):
        idx = np.random.randint(0, len(train_idx), a.batch)
        rows = train_idx[idx]
        x0 = torch.stack([image_tensor(images[int(i)]) for i in rows]).to(device)
        ctx, mask = encode_text(clip, tok, [captions[int(i)] for i in rows], device)
        ctx, mask = drop_text(ctx, mask, 0.1)

        if torch.rand(()).item() < 0.5:
            x0 = torch.flip(x0, dims=[3])
        if a.type != "item":
            dx, dy = np.random.randint(0, 16, 2)
            x0 = torch.roll(x0, shifts=(int(dy), int(dx)), dims=(2, 3))

        t = torch.rand(a.batch, device=device)
        noise = torch.randn_like(x0)
        xt = (1 - t[:, None, None, None]) * x0 + t[:, None, None, None] * noise
        target_v = noise - x0

        for g in opt.param_groups:
            g["lr"] = lr_at(step)
        with torch.autocast("cuda", dtype=torch.bfloat16):
            pred = model(xt, t, ctx, mask)
        pred = pred.float()
        mse = F.mse_loss(pred, target_v)
        x0_pred = (xt - t[:, None, None, None] * pred).clamp(-1, 1)
        seam = (((x0_pred[:, :, :, 0] - x0_pred[:, :, :, -1]).abs().mean()
                 + (x0_pred[:, :, 0, :] - x0_pred[:, :, -1, :]).abs().mean()) / 2)
        loss = mse + (a.seam_weight * seam if a.type != "item" else 0)
        opt.zero_grad(set_to_none=True)
        loss.backward()
        torch.nn.utils.clip_grad_norm_(model.parameters(), 1.0)
        opt.step()

        with torch.no_grad():
            for e, p in zip(ema.parameters(), model.parameters()):
                e.mul_(0.999).add_(p, alpha=0.001)
            for eb, b in zip(ema.buffers(), model.buffers()):
                eb.copy_(b)

        losses.append(loss.item())
        if step % 20 == 0:
            print(f"step {step:5d} loss {np.mean(losses[-20:]):.4f} mse {mse.item():.4f} "
                  f"seam {seam.item():.4f} lr {lr_at(step):.2e}", flush=True)
        if (step + 1) % a.val_every == 0:
            vm, vs = val_score(ema)
            print(f"step {step + 1:5d} val_mse {vm:.4f} val_seam {vs:.4f}", flush=True)
        if (step + 1) % a.save_every == 0:
            torch.save({"model": model.state_dict(), "ema": ema.state_dict(),
                        "opt": opt.state_dict(), "step": step}, ckpt)
        if (step + 1) % a.sample_every == 0:
            sample(ema, clip, tok, prompts, device, out / f"sheet-{step + 1}.png")
            print("saved sheet", step + 1, flush=True)

    torch.save({"model": model.state_dict(), "ema": ema.state_dict(),
                "opt": opt.state_dict(), "step": a.steps - 1}, ckpt)
    sample(ema, clip, tok, prompts, device, out / "sheet-final.png")
    print("done", flush=True)


if __name__ == "__main__":
    main()
