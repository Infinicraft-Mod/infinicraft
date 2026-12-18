# Candidate survey (block-texture spike)

Surveyed 2026-12-16. A candidate must be redistributable, 16x16-native and
usable from ONNX Runtime Java on CPU. Model files are not committed.

| Candidate | Source | Runtime | Size | License | Verdict |
|---|---|---|---|---|---|
| Hypersniper/pixel-sprite-diffusion | https://huggingface.co/Hypersniper/pixel-sprite-diffusion | ONNX U-Net + ONNX CLIP text encoder | small 27.1 MB U-Net, 64.3 MB CLIP, 0.5 MB merges (measured) | MIT | **evaluated**: ONNX, CPU, but item-sprite model with RGB output (no alpha) |
| ArshPathan/TexelDiff-16-62M | https://huggingface.co/ArshPathan/TexelDiff-16-62M | PyTorch/safetensors, needs CLIP ViT-B/32 | 62M UNet + CLIP | other (unresolved; card TODO) | **blocked at license gate**; not downloaded/exported |
| OVAWARE/plixel-minecraft | https://huggingface.co/OVAWARE/plixel-minecraft | Diffusers/SD | 1 GB+ | see model card | rejected: too large for the managed CPU path |
| Civitai "Minecraft 1.21 Texture Generator - Blocks" LoRA | https://civitai.com/models/607046 | SD 1.5 + LoRA | 1 GB+ | see model card | rejected: too large, not ONNX |
| MiniPixelArt m-p1 | existing production asset | ONNX | small | MIT | baseline |
| Pixy | existing production asset | ONNX | ~198 MB | MIT | baseline |

## Notes

- TexelDiff is the only candidate explicitly trained for Minecraft block
  textures, but its card states `license: other` with a TODO to decide the
  final license, and it was trained on third-party mod textures. Per the
  spike's hard gates, evaluation stopped there. Revisit only if the license
  is clarified.
- Hypersniper's card documents exact ONNX inputs/outputs and ships a Python
  reference sampler (`pixelart_onnx.py`), which was ported to Java for this
  spike. Its output is RGB (flat background, no alpha), so it is inherently
  weaker for item sprites and only conditionally useful for blocks.
- No other ONNX block-texture model was found in the initial search; further
  survey can be appended here if one appears.

## Second survey (2026-12-16)

| Candidate | Runtime | Size | License | Notes | Verdict |
|---|---|---|---|---|---|
| ThalisAI/solstice-62m-pixel-art + solstice-tileset-lora | ONNX base, safetensors LoRA | 253 MB fp32 / 74 MB int8 base; 9.7 MB LoRA; text encoder 117 MB fp16 | Apache-2.0 (image model + LoRA); Gemma Terms (Prism text encoder) | 32x32 RGBA; the Tileset LoRA draws seamless Wang terrain tiles from two material names, and generalises to unseen materials | **best lead, integration-gated** |
| Bhoidy/nyx-image-26m | ONNX (opset 17) | 102.5 MB, 26.3M params | Apache-2.0 | 16x16 discrete masked diffusion sprite model, CLIP ViT-B/32 text tokens, transparent token | sprite-only, same class as Hypersniper |
| CharlZKP/LiliPixel-V1-190M-ONNX | ONNX | 190M + voyage-4-nano text encoder | OpenMDW-1.1 | 16/32/64 pixel-art diffusion transformer | larger, sprite-only |
| thejagstudio/tessera-small | ONNX | 47.6M | CC BY-NC 4.0 | 16x16 masked diffusion sprite | reject: non-commercial |
| ubanova/UbaNova-16 | PyTorch | 42.4M, 85 MB | Apache-2.0 | 16x16 autoregressive sprite | needs export; sprite-only |
| OpenBlock-Team/Nyvex-PixelMaker-1.1 | PyTorch `model.pt` only | 387 MB | CC BY 4.0 | Minecraft texture specialist, but the repo has no architecture or inference code | unusable as published |
| Cyronius/sprite-diffusion | ONNX | 24.2M | Apache-2.0 | 32x32 category-conditioned (has a terrain category), no text prompt | not prompt-driven |
| yuuki14202028/minecraft-item-16px, OVAWARE/plixel-minecraft, MOSS item LoRAs | SD1.5/MOSS | 1 GB+ | varies | item textures | reject: size |

Summary: Solstice + Tileset LoRA is the only candidate aimed at seamless
block materials. Everything else found is an item/sprite model.
