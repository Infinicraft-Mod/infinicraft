# From-scratch block texture model (personal use only)

Status: trained and evaluated; quality insufficient to justify the item model.
Trained on Minecraft-derived textures, so the weights are personal use only and
are gitignored (`out/`).

## Setup

- Model: `TextureDiT`, 14.5M params. 2x2 patch tokens (64 tokens at 16x16),
  dim 256, 8 transformer blocks with self-attention, CLIP cross-attention and
  adaLN time conditioning. CLIP ViT-B/32 text encoder (frozen).
- Objective: flow matching (`x_t = (1-t) x0 + t noise`, predict velocity),
  10% text dropout, random horizontal flip + circular roll, seam loss on
  predicted x0 edges (weight 0.05).
- Data: 481,700 block textures from `NathMen12/16xModdedMinecraft-TextToImage`
  (13,072 mods), whole mods held out for validation.
- Training: batch 128, AdamW lr 2e-4 cosine, EMA 0.999, 10,000 steps on an
  RTX 4070 SUPER (12 GB).

## Numbers

- Val MSE 0.1823, val seam 0.1391 (x0 in [-1,1]) at the end; loss ~0.21.
- No collapse or NaNs; checkpoints and EMA are stable.

## Qualitative result

Sample sheets: `out/block/sheet-final.png`, `cfg-1.5/3.0/5.0-steps-25.png`,
`style-prompts.png`.

The outputs are abstract, texture-like color patterns, not recognizable block
faces. Sweeping CFG (1.5, 3.0, 5.0) and using the dataset's caption style
("Minecraft mod texture, 16x16 pixel art, ..., detailed textured surface,
opaque background") does not produce clearly recognizable materials such as
stone bricks or planks. They are plausible abstract tiles, not good blocks.

Because the condition was "if the quality's good, train one for items", the
item model was **not** trained.

## Likely limits / next steps

- Capacity and steps are modest (14.5M params, 10k steps); a longer or wider
  run may sharpen structure.
- Captions are formulaic; better per-image captions or class labels could help.
- A convolutional pixel-space UNet (TexelDiff-style) has stronger local inductive
  bias for 16x16 textures than a 64-token patch transformer.
- Evaluate with a perceptual/FID-like metric plus the existing seam/opacity
  metrics instead of eyeballing alone.

None of this changes the legal constraint: personal-use weights only.

## Follow-up: conv UNet

`TextureUNet` (10.25M params): 3 levels (64/128/256), two residual blocks per
level, CLIP cross-attention throughout, self-attention at 8x8 and 4x4, skip
connections. Same data, flow-matching objective, seam loss, 10k steps.

| Model | Params | Val MSE | Val seam |
|---|---|---|---|
| TextureDiT | 14.5M | 0.1823 | 0.1391 |
| TextureUNet | 10.25M | **0.1473** | **0.1253** |

The UNet is numerically better, but the qualitative result is unchanged: at
CFG 1.5, 3.0 and 5.0 the samples are still abstract color patterns rather than
recognizable block faces (`out/block-unet/cfg-*.png`, `sheet-final.png`). The
conv inductive bias helps the loss but does not produce usable textures at this
scale.

The conditional item model was therefore not trained. A next attempt would
need more capacity/steps or better caption/data alignment, not just a different
backbone.

## Text-conditioning diagnostics

Two probes on the same 8 block prompts and seeds 1-4 (`text_diag.py`,
`clip_align.py`, `diag-prompts.txt`):

1. Between-prompt / within-prompt L2 ratio (higher = text separates outputs
   more than seed noise). At cfg 1.0 / 3.0 / 5.0:
   - TextureUNet: 0.78 / 1.80 / 1.61
   - TextureDiT: 0.97 / 2.95 / 3.75
   - Pixy (production reference): **0.52**
2. CLIP image/text alignment at cfg 3.0 (align = cosine to own prompt,
   rank = own prompt is nearest of 8, chance 0.125, margin = own minus best other):
   - Pixy: align 0.241, rank 0.22, margin -0.011
   - TextureUNet: align 0.277, rank 0.12, margin -0.012
   - TextureDiT: align 0.272, rank 0.28, margin -0.004

Interpretation: the working production model scores the *lowest* L2 ratio, so
that metric does not track quality. CLIP alignment is weak for every model,
including Pixy, and the UNet is at chance rank despite its lower MSE. The
diagnostics do not identify text conditioning as the bottleneck, and they do
not support further scaling of this approach.

## Blind human ranking

6 block prompts x 4 models, A-D shuffled per row, rated 0-10 by the user from
the contact sheet (`out/blind/blind-sheet.png`, key `out/blind/key.json`).

| Model | Mean | Scores |
|---|---|---|
| fromscratch-dit | **5.50** | 7, 4, 5, 4, 9, 4 |
| fromscratch-unet | 4.33 | 5, 5, 4, 4, 4, 4 |
| pixy-run5-lora | 2.83 | 3, 3, 3, 3, 2, 3 |
| pixy-base | 0.00 | 0, 0, 0, 0, 0, 0 |

The rater's qualitative note: all outputs are poor and ignore the prompt
("all generated images just look like rock"); the Pixy-family output was the
most recognizable/stomachable. Note the tension: the model rated lowest is the
base Pixy, while the Pixy-fine-tune rated 2.83, so the "recognizable" one was
likely the fine-tune.

Caveats: one rater, one sample per prompt, six prompts, ordinal scale. The
DiT-vs-UNet gap (5.5 vs 4.3) is weak evidence, but the ranking agrees with the
CLIP-alignment probe that no model is prompt-faithful.

## 256-sample automatic round and calibration

Setup: 8 block prompts x 32 seeds = 256 samples per model; 888 vanilla block
textures extracted from the client jar as a held-out reference (never trained
on); frozen CLIP ViT-B/32 features; KID with a polynomial kernel (50 subsets of
64); retrieval = nearest vanilla texture matches the prompt's material keyword.

| Model | KID | top-1 | top-3 |
|---|---|---|---|
| pixy-base | 0.1372 | 0.00 | 0.00 |
| pixy-run5-lora | 0.0617 | 0.02 | 0.04 |
| fromscratch-unet | **0.0511** | 0.04 | 0.08 |
| fromscratch-dit | 0.0798 | 0.05 | 0.15 |

Retrieval is at the floor for every model: none reliably draws the prompted
material.

Calibration against the 24 blind human ratings (Spearman):

| Metric | All 24 | Within-model | Model-level (n=4) |
|---|---|---|---|
| CLIP text alignment | +0.753 | -0.107 | **+1.000** |
| vanilla nearest-neighbour | +0.480 | -0.106 | +0.800 |
| seam error | +0.588 | +0.075 | +0.400 |
| color count | +0.692 | +0.088 | +0.600 |

Interpretation: the automatic metrics rank **models**, not images. CLIP text
alignment reproduces the human model order exactly (on four models), while
within a model none of the metrics predicts which sample a human prefers. KID
disagrees with the human order (UNet best KID, DiT best human), so KID is not a
good calibration target at this scale.

Practical recipe: use CLIP alignment (plus retrieval as a sanity floor) to
shortlist models automatically, then spend human effort only on pairwise
comparisons between the shortlisted models.

## Pairwise shortlist (DiT vs UNet)

CLIP alignment shortlisted the DiT (0.2845) and UNet (0.2810); 8 blind L/R
pairs (one per block prompt, sample 0, randomized order).

Result: **DiT 4, UNet 4** (exact binomial two-sided p = 1.0). Per prompt:
stone bricks DiT, oak planks DiT, glowing crystal DiT, mossy stone UNet,
red mushroom UNet, sandstone UNet, obsidian DiT, lava UNet.

So the 5.5-vs-4.3 blind-ranking gap does not survive a head-to-head. Combined
with KID preferring the UNet, the honest summary is that the two are
indistinguishable at this sample size. Breaking the tie would need many more
pairs, not another model.
