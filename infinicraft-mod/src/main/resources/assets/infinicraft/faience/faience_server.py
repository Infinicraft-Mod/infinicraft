"""Infinicraft embedded texture server.

Thin HTTP wrapper around Faience (generate.py). Loads the checkpoint once,
then serves the same API the mod already speaks (the contract of the old
BitRoss/Flask backend):

  GET /health                                -> 200 "ok"
  GET /img?itemColor=..&itemDescription=..   -> {"success": true, "image": [256 ints]}

"image" is a row-major 16x16 grid, 0xRRGGBB per pixel, -1 = transparent.
Single-threaded on purpose: generations are serialized.
"""

import argparse
import json
import os
import sys
from http.server import BaseHTTPRequestHandler, HTTPServer
from urllib.parse import parse_qs, urlparse

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

import generate as faience


def load_model(checkpoint, device):
    import torch
    from diffusers import DDIMScheduler, UNet2DConditionModel
    from transformers import CLIPTextModel, CLIPTokenizer

    ckpt = torch.load(checkpoint, map_location=device, weights_only=False)

    unet = UNet2DConditionModel.from_config(ckpt["unet_config"])
    unet.load_state_dict(ckpt["unet_state_dict"])
    unet.to(device).eval()

    clip_name = ckpt.get("clip_model", "openai/clip-vit-base-patch32")
    tokenizer = CLIPTokenizer.from_pretrained(clip_name)
    text_model = CLIPTextModel.from_pretrained(clip_name, use_safetensors=True).to(device).eval()

    scheduler = DDIMScheduler(
        num_train_timesteps=ckpt.get("num_train_timesteps", 1000),
        beta_schedule=ckpt.get("beta_schedule", "squaredcos_cap_v2"),
        prediction_type=ckpt.get("prediction_type", "v_prediction"),
        rescale_betas_zero_snr=ckpt.get("rescale_betas_zero_snr", True),
        timestep_spacing="trailing",
    )
    return ckpt, unet, tokenizer, text_model, scheduler


def image_to_ints(img):
    """16x16 RGBA PIL image -> row-major list of ints (-1 = transparent)."""
    pixels = []
    for y in range(img.height):
        for x in range(img.width):
            r, g, b, a = img.getpixel((x, y))
            pixels.append(-1 if a < 128 else (r << 16) | (g << 8) | b)
    return pixels


def build_prompt(description, structure):
    # The mod sends "Name - wrapped description", but Faience works best with
    # a short training-style caption: the item name plus the structure keyword
    # the LLM picked ("sprite" = object on transparent background, "tile" =
    # full-square block texture). The description and color are deliberately
    # left out: they dilute the CLIP embedding and give equal or worse textures.
    description = " ".join(description.split())
    name = description.partition(" - ")[0].strip() or "mysterious item"
    keyword = "full tile" if structure == "tile" else "sprite"
    return f"{name}, {keyword}"


class Handler(BaseHTTPRequestHandler):
    def _send(self, code, body, content_type="application/json"):
        self.send_response(code)
        self.send_header("Content-Type", content_type)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def log_message(self, fmt, *args):
        pass  # the /img handler prints something more useful

    def do_GET(self):
        url = urlparse(self.path)
        if url.path == "/health":
            self._send(200, b"ok", "text/plain")
            return
        if url.path != "/img":
            self._send(404, b'{"success": false, "error": "not found"}')
            return

        query = parse_qs(url.query)
        description = query.get("itemDescription", [""])[0]
        structure = query.get("itemStructure", ["sprite"])[0]
        prompt = build_prompt(description, structure)
        print(f"generating: {prompt}", flush=True)

        try:
            tensors = faience.generate(
                [prompt], UNET, TOKENIZER, TEXT_MODEL, SCHEDULER, DEVICE, IMAGE_SIZE,
                steps=ARGS.steps,
            )
            image = faience.to_png(tensors[0])
            body = json.dumps({"success": True, "image": image_to_ints(image)})
            self._send(200, body.encode())
        except Exception as e:  # report the failure to the mod instead of dying
            print(f"generation failed: {e}", flush=True)
            self._send(500, json.dumps({"success": False, "error": str(e)}).encode())


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description="Infinicraft embedded Faience texture server")
    parser.add_argument("--checkpoint", required=True, help="Path to faience.pth")
    parser.add_argument("--port", type=int, default=17707)
    parser.add_argument("--steps", type=int, default=50, help="Denoising steps per texture")
    ARGS = parser.parse_args()

    DEVICE = faience.get_device()
    print(f"loading faience checkpoint on {DEVICE}...", flush=True)
    ckpt, UNET, TOKENIZER, TEXT_MODEL, SCHEDULER = load_model(ARGS.checkpoint, DEVICE)
    IMAGE_SIZE = ckpt["image_size"]

    server = HTTPServer(("127.0.0.1", ARGS.port), Handler)
    print(f"ready on port {ARGS.port}", flush=True)
    server.serve_forever()
