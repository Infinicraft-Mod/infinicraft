# Spike: block-appropriate 16x16 texture generation

Status: planned (no code yet)
Evidence dir: `spikes/block-texture/` (models, samples and sheets are gitignored / not committed)

## Question

Can we produce 16x16 textures that read as **block faces** (opaque, edge-continuous,
full-frame) better than the current "Pixy sprite + block caption + opaque flatten"
path, without adding a heavy or non-redistributable dependency?

This spike only evaluates inference. No training or fine-tuning.

## What exists today

Production path: `PixyTextureProvider` (`sprite_fp16.onnx` + `text_fp16.onnx`,
MIT, ~198 MB) or `MiniPixelArt` (`mini-m-p1`, MIT), caption from the generated
description, then for `BLOCK` definitions `RgbaImage.opaqueForBlock` flattens
transparent pixels over a darkened average color. Block item cube and BER share
the resulting texture. Known weakness: these are item-sprite models, so block
outputs look like a decal on a flat background rather than a tiling face.

## Candidates (surveyed 2026-12-16)

| Candidate | What | Onnx | Size | License | Verdict |
|---|---|---|---|---|---|
| Hypersniper/pixel-sprite-diffusion | 16x16 sprite diffusion, 3 sizes, ONNX U-Net + CLIP text encoder | yes | 88-447 MB | MIT | evaluate: ONNX, but item sprites, RGB flat background (no alpha) |
| ArshPathan/TexelDiff-16-62M | pixel-space diffusion explicitly for "Minecraft-style block and item textures", 62M UNet + CLIP ViT-B/32 | no | ~62M + CLIP | other (unresolved TODO; trained on permissively-licensed mod textures) | license gate first; if cleared, export to ONNX and evaluate |
| OVAWARE/plixel-minecraft, Civitai SD1.5 block LoRA | Stable Diffusion based | no | 1 GB+ | varies | reject: too large for the managed CPU path |
| MiniPixelArt m-p1 | current item model | yes | small | MIT | baseline |
| Pixy | current sprite model | yes | ~198 MB | MIT | baseline |

Search for more ONNX candidates before starting (HuggingFace tags: onnx,
pixel-art, texture, minecraft). Add a candidate only if it is redistributable and
runs on CPU through ONNX Runtime Java.

## Hard gates (checked before any sampling work)

1. License is redistributable (MIT/Apache/BSD/CC0/CC-BY with attribution) and
   compatible with shipping the model download in an MIT mod. Unresolved =
   blocked, record and stop for that candidate.
2. Weights are downloadable and 16x16-native (no resize).
3. ONNX export or existing ONNX runs through ONNX Runtime Java 1.32.0 on JDK 25,
   CPU, no PyTorch at runtime.

## Harness

- Standalone spike project under `spikes/block-texture/` (copy the
  `spikes/onnx-java-smoke` pattern: plain Java + Gradle, ONNX Runtime only, no
  Minecraft classes).
- Prompt set, fixed and versioned in `prompts.jsonl`:
  - 12 block prompts in the models' preferred style, e.g.
    `minecraft block texture: stone`, `oak planks`, `redstone ore`,
    `deepslate bricks`, plus 4 novel names ("Emberstone", "Frostwood",
    "Mossy Rune Brick", "Cinder Glass").
  - 6 item control prompts (`iron sword`, `blue potion`, ...) to check the model
    did not just get worse at sprites.
- 3 seeds per prompt. Same seeds across candidates where the model accepts seeds.
- Every candidate image is post-processed exactly like production:
  block output -> opaque flatten (and tileable variant, see below), PNG saved
  nearest-neighbour at 8x for review, plus the raw 16x16.
- Contact sheet per candidate: rows = prompts, columns = seeds.

## Metrics (computed per image, aggregated per candidate)

| Metric | How | Direction |
|---|---|---|
| Opaque coverage | fraction of pixels with alpha 255 after block post-processing | higher (want ~1.0) |
| Edge seam error | mean abs channel diff between opposite border pixels (x=0 vs x=15, y=0 vs y=15) | lower |
| Tile seam error | same after a 2px cross-fade tileable post-process | lower |
| Color count | distinct RGB | report (palette cleanliness) |
| Block-likeness eyeball | 0-3 per image, reviewed by the vision model from the contact sheets | higher |
| Latency | ms/image CPU, warm, median of 10 | lower |
| Peak RSS / model bytes | measured | lower |

Eyeball scale: 0 = looks like a floating item, 1 = item on a background,
2 = plausible block face, 3 = clearly a tileable block texture.

## Gates for adoption

A candidate replaces the current path only if ALL hold:
- License gate passed.
- ONNX Runtime Java, CPU, < 1 s per 16x16 image after warm-up.
- Total download < 500 MB (current pixy + mini is ~200 MB).
- Opaque coverage 1.0 after post-processing.
- Median eyeball >= 2 on block prompts and >= the baseline's median.
- Edge seam error <= baseline (Pixy + flatten).
- No regression on the item control prompts.

If none pass, the recommendation is: keep Pixy, keep block caption + opaque
flatten, and add the tileable post-process if it measurably lowers seam error.
Record that in the report; do not add a provider for a losing model.

## Protocol

1. Survey ONNX candidates; record links, licenses, file sizes in
   `candidates.md`. Stop at any license red flag.
2. Build the spike harness and prompt set; wire the existing Pixy/MiniPixelArt
   snapshot classes (MIT, copied from `common/texture`) as baselines.
3. Generate baselines; compute metrics; save contact sheets.
4. For ONNX candidates: download, verify inputs/outputs against the card,
   implement the sampler (DDIM/whatever the card specifies) in Java.
5. For TexelDiff only if the license gate passes: Python export UNet + CLIP text
   encoder to ONNX, verify PyTorch/ONNX parity on 8 fixed seeds (pixel match or
   mean abs diff < 2/255), then run the Java harness.
6. Implement the tileable post-process (2px cross-fade of opposite borders) as
   a candidate post-step; measure seam error with and without.
7. Score everything, fill `REPORT.md` with the table, gate checks, sample
   sheets, and a one-line recommendation.
8. Cleanup: keep PLAN/REPORT/prompts/scripts; delete multi-GB model files.

## Deliverables

- `spikes/block-texture/PLAN.md` (this file)
- `candidates.md` with links, licenses and sizes
- Java harness + prompt set + metrics script
- `REPORT.md`: metrics table, eyeball sheets, gate results, recommendation
- If a winner exists: a note on what production integration would need
  (provider class, SHA-256 pins, config preset, UI preset)

## Risks

- TexelDiff license is unresolved ("other", model card TODO) and its training
  data is third-party mod textures; even a good result may be unusable.
- CLIP text encoders are large; total download may exceed the 500 MB gate even
  if the UNet is small.
- ONNX export of custom `model.py` may need ops unsupported by the Java runtime.
- Pixel-space diffusion may be slow on CPU in Java; measure before committing.
- 16x16 model outputs can memorize training textures (card limitation); check
  for near-duplicates only informally for this spike.

## Out of scope

Training or fine-tuning, Stable Diffusion/LoRA pipelines, GPU execution,
GUI integration, and changing production code before the report is accepted.
