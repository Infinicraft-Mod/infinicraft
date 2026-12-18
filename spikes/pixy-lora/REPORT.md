# Pixy block-texture LoRA spike (personal use only)

Status: completed, pipeline proven, quality not yet good enough.
Weights and data are Minecraft-derived and stay local (gitignored); nothing here
is distributable.

## Goal

Prove that a LoRA can be trained on Pixy and merged back into the shipped ONNX,
and measure whether it makes block textures read as blocks instead of item sprites.

## Setup

- Base: Pixy `pytorch/model.safetensors` (MIT), `model.py` + `sample.py`,
  CLIP ViT-B/32 text encoder (`openai/clip-vit-base-patch32`, MIT).
- Data: `James-A/Minecraft-16x-Dataset` train split, 1366 rows, 1348 at 16x16,
  filtered to 845 `Block - *` textures. Captions from `overall_texture_description`.
- Palette: ENDESGA32 (production default). Transparent pixels -> token 0.
- LoRA: rank 16, alpha 16, targets `qkv/proj/w12/w3` in all 12 blocks,
  **1,597,440 trainable parameters**.
- Training: 1500 steps, batch 32, AdamW lr 1e-3 cosine, bf16 autocast,
  masked-diffusion cross-entropy on masked pixels only, 10% text dropout.
- GPU: RTX 4070 SUPER 12 GB. Loss 0.88 (start) -> 0.69 (end).

## Evaluation

8 block prompts + 4 item prompts, 4 samples each, seed 0, 12 sampling steps,
CFG 3.0. Block images are opaque-flattened exactly like production before metrics.

| Group | Model | Opaque coverage | Edge seam | Colors |
|---|---|---|---|---|
| block | base | 0.727 | 1.45 | 8.0 |
| block | LoRA | **1.000** | **29.93** | **3.5** |
| item | base | 0.635 | 5.06 | 9.0 |
| item | LoRA | 0.604 | 28.93 | 10.0 |

Interpretation: the LoRA reliably learns to fill the block frame (opaque 1.0),
but collapses color diversity (8 -> 3.5) and does not learn edge/tile continuity.
Item sprites also lose seam quality. The change is visible in the sheets
(`out/run1/eval-base.png`, `out/run1/eval-lora.png`), but it is not a quality win.

## ONNX deployment

`merge_onnx.py` maps the 48 LoRA modules onto the shipped `sprite_fp16.onnx`
initializers by block order and shape (verified numerically: PyTorch weight is
the transpose of the ONNX initializer). Merge of 48 modules succeeded with
max fp16 rounding error **2.33e-4**. The merged ONNX runs in the Java Pixy
harness (18 images, ~1.2 s each).

Merged-ONNX metrics (same prompt set as the block spike, seed 1):

| Group | Base ONNX | LoRA ONNX |
|---|---|---|
| block seam / colors | 1.09 / 6.0 | 8.18 / 3.0 |
| item opaque / seam | 0.656 / 6.75 | 0.529 / 30.20 |

The ONNX path reproduces the PyTorch trend, so deployment is proven even though
quality is not.

## Why quality regressed (hypotheses)

- Only 845 training images, one run, no held-out texture split.
- The masked-diffusion loss has no tiling/seam term, so edge continuity is never
  taught; Pixy itself was trained on sprites, not tiles.
- Color collapse to ~3 colors suggests overfitting or mode collapse at this LR/step count.
- The LoRA is applied to item prompts too; a block-only provider would avoid item drift.

## Feasible next steps

1. Add circular-shift augmentation and a seam-aware loss (predict edge pixels with
   wrapped context) so tileability is learned, not just frame filling.
2. Split by texture name: train on a subset, evaluate on held-out materials.
3. Sweep LR/rank/steps (and early-stop) to counter the color collapse.
4. If it works, apply the LoRA only to BLOCK definitions at inference.
5. Optional: mix in item data to prevent item regression.

None of this changes the legal constraint: personal use only unless the training
data is replaced with permissive material.

## Round 2: seam-aware loss + held-out split

Split by texture name (crc32 % 100 < 15) over the 837 16x16 block textures:
**700 train / 137 val / 136 held-out names**. The seam term is
`CE + w * seam`, where seam is the expected-palette-color mismatch across
opposite edges plus an edge-transparency penalty, with circular-roll augmentation.
Three runs, identical steps/batch/LR: run1 `w=0` (no split), run2 `w=0.2`,
run3 `w=0.05`.

Held-out validation (128 val images, fixed 50% mask):

| Model | Val CE | Val seam |
|---|---|---|
| base | 0.6746 | 0.0699 |
| run1 (w=0) | **0.5469** | 0.0625 |
| run2 (w=0.2) | 0.6211 | **0.0317** |
| run3 (w=0.05) | 0.6180 | 0.0402 |

Generation metrics (opaque-flattened sheets, seed 0, 4 samples):

| Prompt set | Model | Edge seam | Colors |
|---|---|---|---|
| held-out | base | 2.24 | 9.0 |
| held-out | run1 | 15.49 | 7.0 |
| held-out | run2 | 10.80 | 5.0 |
| held-out | run3 | **7.99** | 5.0 |
| fixed | base | 2.15 | 8.5 |
| fixed | run1 | 25.82 | 4.0 |
| fixed | run2 | 4.56 | 3.0 |
| fixed | run3 | **3.02** | 3.0 |

Conclusions:

- The seam-aware loss does what it says: run3 cuts fixed-prompt seam from
  25.8 to 3.0 and held-out seam from 15.5 to 8.0 versus run1, and roughly halves
  validation seam. Weight 0.05 is the best seam/CE compromise.
- It does not recover color diversity: every LoRA run collapses from 8.5-9
  colors (base) to 3-5, and held-out CE is worse than run1 (0.618-0.621 vs 0.547).
- No run beats the base model on detail; the LoRA reliably learns full-frame
  block output but not rich, varied textures.

Likely causes / next probes: overfitting on 837 images, no color-diversity
regularizer, CFG 3.0 sharpening a LoRA-shifted distribution (try a lower-CFG
eval), and a single fixed validation mask. None of this changes the
personal-use-only constraint.

## Round 3: lower-CFG and color-diversity probes

- **Lower CFG** (run3 LoRA, cfg 1.5): base 8.0 colors / seam 1.85, run3 **2.0
  colors / seam 0.10**. Lower CFG makes the collapse worse, so it is not CFG
  sharpening.
- **Color-diversity regularizer** (run4): added `0.1 * KL(target palette
  histogram || predicted marginal histogram)` on top of seam weight 0.05.
  Val CE 0.6177, val seam 0.0403 (essentially run3). Generated at cfg 3.0:
  seam 4.71 / 3.0 colors; at cfg 1.5: seam 0.00 / 2.0 colors.

The color term did not recover detail and slightly worsened the cfg-3 seam.
Together the probes rule out CFG sharpening and marginal color imbalance as the
cause of the collapse. The remaining explanations are data volume/quality and
LoRA capacity/overfitting, which a loss tweak will not fix.

## Checkpoint sweep (all saved adapters, run1-run4)

Held-out val CE/seam plus a fixed 8-prompt generation probe (2 samples each,
cfg 3.0, 12 steps):

- Val CE range 0.6157-0.6296; val seam 0.030-0.043.
- Generated color count is **2-3 for every checkpoint**, versus 8-9 for the
  base model. The earliest checkpoints (250/500) are no better; the best val-CE
  checkpoint (run3 step 750, 0.6157) still generates 2 colors.
- Conclusion: the detail collapse is not late overfitting, so early stopping
  does not recover it. More/better data or a different objective is required.

## Correction: low color count is not collapse

Measured on the real data (ENDESGA32-quantized, opaque pixels): block textures
have **median 4 colors, mean 4.2, p75 5, p90 7** (both the 1M mod set and the
James-A set). The base Pixy model generates 8.5 colors, i.e. it is
*over-colored* and item-like. Every LoRA checkpoint generating 2-3 colors is
therefore close to the true block distribution, not collapsed. The earlier
"detail collapse" framing was a metric bias; color count should be compared to
the target distribution, not maximized.

Re-reading the results under that correction:

- run5 (481k block textures, mod-held-out validation, seam weight 0.05):
  val CE 0.586, val seam 0.0274.
- Generated: block seam 1.66 / 3.0 colors (base 1.45 / 8.0);
  item seam 2.02 / 5.5 colors (base 6.62 / 9.0).
- Color count is stable at 3 across 6/12/20/30 sampling steps and cfg 1.5/3.0,
  consistent with a learned block-like distribution rather than a sampling artifact.

Conclusion: more data did not "recover detail" because real block textures are
flat. The 481k LoRA is a credible block-specialized adapter: it matches block
color statistics and keeps seams low, at the cost of simplifying item sprites.
The remaining question is visual preference (flat block faces vs the base's
richer but item-shaped output), which needs an in-game eyeball pass.

## In-game check and caption probe (run5)

Applied block-only in the dev client via
`-Dinfinicraft.blockTextureRoot=.../run5/lora-models/pixy` (items keep the base
model). `/infinicraft generate Block + Stick` produced a BLOCK and the block
texture model loaded. Player verdict: the placed/generated block looks like
nonsense/garbage.

Reproduced offline (`caption_probe.py`, base vs LoRA, same 12-step cfg-3
sampler): with the exact in-game 8-word caption
("block texture A red Block Stick made") the LoRA emits a flat single-color
blob with a tiny accent; the base model emits a structured sprite. The same
holds for "stone bricks" and "oak planks": LoRA outputs are flat for every
caption, not just the odd in-game one.

Conclusion: the LoRA fits palette statistics and keeps seams low, but destroys
spatial structure. The color-count correction (target blocks have ~4 colors)
explains the metric, not the quality. This approach is not usable as-is, and
the personal-use LoRA line should stop unless a block-native objective/architecture
is tried.

## Round 4: Pixy LoRA on Solstice-generated seamless tiles

Data: 24 material prompts through Solstice 62M + Tileset LoRA (32x32 seamless
Wang tiles), 16 tiles each = 384 images, downscaled to 16x16 with nearest
neighbour, captions "<material> block texture, pixel art". Materials were split
by name (15% held out).

Training: Pixy LoRA rank 16, alpha 16, seam weight 0.1, 1500 steps, batch 32,
lr 5e-4. Val CE 1.564, val seam 0.0369.

Generation (`out/tiles-lora/sheet-1500.png`) shows full-frame patterned block
faces, including held-out materials, visibly more block-like than the earlier
LoRAs.

Automatic comparison on the same 8 block prompts:

| Model | CLIP align | KID (n) | top-1/top-3 |
|---|---|---|---|
| pixy-base | 0.244 | 0.1372 (256) | 0.00 / 0.00 |
| pixy-run5-lora | 0.247 | 0.0617 (256) | 0.02 / 0.04 |
| pixy-tiles-lora | **0.279** | 0.1027 (64) | 0.02 / 0.02 |

ONNX: merged 48 LoRA modules into `sprite_fp16.onnx`; the merged model ran in
the Java Pixy harness (64 images, ~1.7 s each), so deployment works.

Verdict: best CLIP alignment of the Pixy variants and the most block-like
samples, but KID (small n) and retrieval do not confirm it. Needs an in-game or
pairwise human check before adoption.
