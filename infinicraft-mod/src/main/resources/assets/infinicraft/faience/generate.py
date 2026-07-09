"""
Faience — text-to-texture diffusion for Minecraft (16x16 RGBA).

Loads the model checkpoint (faience.pth), samples a 16x16 RGBA texture from
a text prompt and writes a resource-pack-ready PNG.

Examples:
  python generate.py --prompt "diamond sword" --upscale 16
  python generate.py --prompt "ruby ore" --tile            # block: stone base + clusters
  python generate.py --prompt "emerald hammer" --sprite    # item on transparent background
  python generate.py --prompt "sapphire block" --num 6 --seed 42

Dependencies: torch, diffusers, transformers, numpy, Pillow (see requirements.txt)
"""

import argparse
import os
import re

import numpy as np
import torch
from PIL import Image

from diffusers import DDIMScheduler, UNet2DConditionModel
from transformers import CLIPTextModel, CLIPTokenizer


def get_device():
    if torch.cuda.is_available():
        return torch.device("cuda")
    if getattr(torch.backends, "mps", None) and torch.backends.mps.is_available():
        return torch.device("mps")
    return torch.device("cpu")


def slugify(text):
    return re.sub(r"[^a-z0-9]+", "_", text.lower()).strip("_")[:60] or "texture"


@torch.no_grad()
def generate(prompts, unet, tokenizer, text_model, scheduler, device, image_size,
             steps=50, guidance=2.0, rescale=0.5, eta=1.0, cfg_tmax=500):
    """prompts -> tensor [N, 4, H, W] in [0,1].

    cfg_tmax: classifier-free guidance is applied only for t < cfg_tmax. At the
    highest noise levels the unconditional estimate is unreliable and CFG
    amplifies it into artifacts; skipping that segment allows strong, clean
    guidance. eta=1.0: ancestral (stochastic) sampling, which preserves the
    grain of noisy textures (ores, wool) instead of smoothing it away."""
    scheduler.set_timesteps(steps)
    n = len(prompts)

    def embed(texts):
        tok = tokenizer(texts, padding="max_length", truncation=True,
                        max_length=tokenizer.model_max_length, return_tensors="pt")
        return text_model(input_ids=tok.input_ids.to(device),
                          attention_mask=tok.attention_mask.to(device)).last_hidden_state

    emb = torch.cat([embed([""] * n), embed(prompts)], dim=0)  # uncond + cond
    latents = torch.randn(n, unet.config.in_channels, image_size, image_size, device=device)
    for t in scheduler.timesteps:
        pred = unet(torch.cat([latents, latents]), t, encoder_hidden_states=emb).sample
        pred_uncond, pred_cond = pred.chunk(2)
        g = guidance if t < cfg_tmax else 1.0
        guided = pred_uncond + g * (pred_cond - pred_uncond)
        if rescale > 0:  # guidance rescale (Lin et al. 2023): prevents oversaturation
            std_c = pred_cond.std(dim=(1, 2, 3), keepdim=True)
            std_g = guided.std(dim=(1, 2, 3), keepdim=True)
            guided = rescale * guided * (std_c / std_g) + (1 - rescale) * guided
        latents = scheduler.step(guided, t, latents, eta=eta).prev_sample

    return (latents * 0.5 + 0.5).clamp(0, 1).cpu()


def mcify(img, colors=0, alpha_threshold=128):
    """Minecraft style rules: binary alpha (a pixel is either fully opaque or
    fully transparent — no soft halos) plus optional palette quantization."""
    arr = np.array(img.convert("RGBA"))
    if alpha_threshold:
        arr[:, :, 3] = np.where(arr[:, :, 3] >= alpha_threshold, 255, 0).astype(np.uint8)
    if colors and colors > 0:
        alpha = arr[:, :, 3]
        rgb = arr[:, :, :3].copy()
        opaque = alpha == 255
        if opaque.any() and (~opaque).any():
            # neutralize hidden RGB under transparent pixels so it doesn't waste palette slots
            rgb[~opaque] = rgb[opaque].mean(axis=0).astype(np.uint8)
        q = Image.fromarray(rgb, "RGB").quantize(colors=colors, method=Image.MEDIANCUT, dither=Image.NONE)
        arr = np.dstack([np.array(q.convert("RGB")), alpha])
    return Image.fromarray(arr, "RGBA")


def to_png(tensor, upscale=1, colors=0, alpha_threshold=128):
    """[4,H,W] float [0,1] -> PIL RGBA (mcify + nearest-neighbor upscaling)."""
    arr = (tensor.permute(1, 2, 0).numpy() * 255).astype(np.uint8)
    img = mcify(Image.fromarray(arr, "RGBA"), colors=colors, alpha_threshold=alpha_threshold)
    if upscale > 1:
        img = img.resize((img.width * upscale, img.height * upscale), Image.NEAREST)
    return img


def load_prompts(args):
    if args.prompt_file:
        with open(args.prompt_file, encoding="utf-8") as f:
            base = [ln.strip() for ln in f if ln.strip()]
    elif args.prompt:
        base = [args.prompt]
    else:
        raise SystemExit("Provide --prompt or --prompt_file.")
    suffix = ", full tile" if args.tile else (", sprite" if args.sprite else "")
    return [p + suffix for p in base for _ in range(args.num)]


def main():
    ap = argparse.ArgumentParser(description="Faience — text to 16x16 Minecraft texture")
    ap.add_argument("--prompt", help="Text prompt (English, e.g. 'ruby sword')")
    ap.add_argument("--prompt_file", help="File with one prompt per line")
    ap.add_argument("--checkpoint", default="faience.pth", help="Model weights (.pth)")
    ap.add_argument("--output", default="generated", help="Output directory")
    ap.add_argument("--num", type=int, default=1, help="Images per prompt")
    ap.add_argument("--steps", type=int, default=50, help="Denoising steps")
    ap.add_argument("--guidance", type=float, default=2.0, help="Text guidance strength (1.0 = unguided)")
    ap.add_argument("--cfg_tmax", type=int, default=500,
                    help="Apply guidance only for t < cfg_tmax (1000 = everywhere)")
    ap.add_argument("--rescale", type=float, default=0.5, help="Guidance rescale (0 = off)")
    ap.add_argument("--eta", type=float, default=1.0, help="Sampling stochasticity (0 = deterministic)")
    ap.add_argument("--tile", action="store_true",
                    help='Append ", full tile" to the prompt: full-coverage block texture')
    ap.add_argument("--sprite", action="store_true",
                    help='Append ", sprite" to the prompt: item on transparent background')
    ap.add_argument("--upscale", type=int, default=1, help="Nearest-neighbor upscaling factor")
    ap.add_argument("--colors", type=int, default=0, help="Quantize palette to N colors (0 = off)")
    ap.add_argument("--alpha_threshold", type=int, default=128, help="Binary alpha threshold (0 = off)")
    ap.add_argument("--seed", type=int, default=None)
    args = ap.parse_args()

    if args.seed is not None:
        torch.manual_seed(args.seed)
    device = get_device()

    if not os.path.isfile(args.checkpoint):
        raise SystemExit(f"Checkpoint not found: {args.checkpoint} "
                         "(download faience.pth from the GitHub release).")
    ckpt = torch.load(args.checkpoint, map_location=device, weights_only=False)

    unet = UNet2DConditionModel.from_config(ckpt["unet_config"])
    unet.load_state_dict(ckpt["unet_state_dict"])
    unet.to(device).eval()

    clip_name = ckpt.get("clip_model", "openai/clip-vit-base-patch32")
    tokenizer = CLIPTokenizer.from_pretrained(clip_name)
    text_model = CLIPTextModel.from_pretrained(clip_name, use_safetensors=True).to(device).eval()

    scheduler = DDIMScheduler(num_train_timesteps=ckpt.get("num_train_timesteps", 1000),
                              beta_schedule=ckpt.get("beta_schedule", "squaredcos_cap_v2"),
                              prediction_type=ckpt.get("prediction_type", "v_prediction"),
                              rescale_betas_zero_snr=ckpt.get("rescale_betas_zero_snr", True),
                              timestep_spacing="trailing")

    prompts = load_prompts(args)
    imgs = generate(prompts, unet, tokenizer, text_model, scheduler, device,
                    ckpt["image_size"], steps=args.steps, guidance=args.guidance,
                    rescale=args.rescale, eta=args.eta, cfg_tmax=args.cfg_tmax)

    os.makedirs(args.output, exist_ok=True)
    counts = {}
    for prompt, tensor in zip(prompts, imgs):
        img = to_png(tensor, upscale=args.upscale, colors=args.colors,
                     alpha_threshold=args.alpha_threshold)
        slug = slugify(prompt)
        i = counts.get(slug, 0)
        counts[slug] = i + 1
        name = f"{slug}.png" if args.num == 1 else f"{slug}_{i}.png"
        path = os.path.join(args.output, name)
        img.save(path)
        print(f"  {path}")
    print(f"{len(imgs)} image(s) -> {args.output}/")


if __name__ == "__main__":
    main()
