# Spike A Report — LLM bake-off (item generation + Lua scripts, llama.cpp in WSL2)

Date: 2026-12-15. Question: which small GGUF models should ship as Lite/Balanced/Quality presets?

## Host facts (verbatim)
- OS: Windows 11 (build 28000), x86_64; CPU AMD Ryzen 7 9800X3D (8c/16t); RAM 63.6 GB; GPU RTX 4070 SUPER (unused, CPU-only inference)
- Java: GraalVM 25.0.5.0.3 (used only by Spike B; this spike is Python)
- Python: 3.9.13 on Windows (harness is stdlib-only and 3.9-compatible; plan said >=3.11 — deviation noted, no 3.10+ syntax used). `lupa 2.8` installed into system Python for the T2 smoke runner (plan said venv; deviation noted).
- WSL: `wsl -l -v` shows Ubuntu VERSION 2; inside distro: Ubuntu 24.04, kernel 6.6.87.2-microsoft-standard-WSL2, 16 logical CPUs visible.
- llama.cpp: Linux asset `llama-b13335-bin-ubuntu-x64.tar.gz`, build **b13335** (`version: 1.1.1-dev (build 13335, commit c873d177e)`), zip SHA256 `68014731fa55d175a907b4ece891da0523ac4cc6e323e90bd3d442076c5d2a1c`. Server flags per model: `-c 4096 --cache-ram 0 -t 8 --reasoning off` (`--reasoning off` accepted by b13335 for every model; no fallback launch was needed), `--host 0.0.0.0 --port 17708` inside WSL2, models read via `/mnt/w/...` paths.

## WSL proof (before scoring, verbatim results)
Server launched inside WSL2 (`wsl -d Ubuntu -- bash -lc 'exec .../llama-server ... --host 0.0.0.0 --port 17708 ...'`):
- Windows-side `curl http://127.0.0.1:17708/health` -> `{"status":"ok"}`
- Inside-distro `curl http://127.0.0.1:17708/health` -> `{"status":"ok"}`
- Chat smoke returned `OK`; after kill, `ss -ltnp | grep 17708` printed nothing (port free). No fallback rung was needed; WSL2 localhost forwarding worked as-is. The harness also re-verified port-free after every model (all `True` in provenance).

## Provenance (Q4_K_M, unsloth/*-GGUF, text-only files)
| Model | File | GiB | SHA256 (prefix) | Peak server RAM (sampled in WSL) |
|---|---|---|---|---|
| qwen3.5-0.8b | Qwen3.5-0.8B-Q4_K_M.gguf | 0.50 | bd258782e35f | 1075 MB |
| qwen3.5-2b | Qwen3.5-2B-Q4_K_M.gguf | 1.19 | aaf42c8b7c3c | 2133 MB |
| qwen3.5-4b | Qwen3.5-4B-Q4_K_M.gguf | 2.55 | 00fe7986ff5f | 4782 MB |
| gemma-4-e2b | gemma-4-E2B-it-Q4_K_M.gguf | 2.89 | 740185b21d22 | 4371 MB |
| smollm3-3b | SmolLM3-3B-Q4_K_M.gguf | 1.78 | 4de907d2d388 | 3576 MB |
Full hashes in `results/provenance.json`.

## Summary (60 T1 grammar-mode, 20 T1b unconstrained, 20 T2 Lua smoke per model; raw data in `results/<model>.jsonl`, machine table in `results/summary.csv`)
| Model | T1 schema-valid % | T1 desc-names-item % | T1 name=input % | T1 median wall | T1b parse as-is / after-strip % | T2 Lua pass % (fail breakdown) |
|---|---|---|---|---|---|---|
| qwen3.5-0.8b | 100.0 | 61.7 | 70.0 | 1177 ms | 95.0 / 95.0 | 0.0 (10 syntax, 10 missing-hook) |
| qwen3.5-2b | 100.0 | 25.0 | 41.7 | 2938 ms | 100.0 / 100.0 | 0.0 (20 missing-hook) |
| qwen3.5-4b | 100.0 | 8.3 | 5.0 | 6248 ms | 95.0 / 100.0 | **100.0** |
| gemma-4-e2b | 100.0 | **93.3** | 5.0 | 3484 ms | 95.0 / 100.0 | 85.0 (3 runtime) |
| smollm3-3b | 93.3 | 30.4 | 17.9 | 5733 ms | 30.0 / 100.0 | 95.0 (1 runtime) |

Independent recount (fresh minimal validator, not score.py): qwen3.5-2b T1 = 60/60 = 100.0% — matches summary.csv.
Grammar evidence: with json_schema grammar, parse-as-is was 100% for every model. Without it (T1b), SmolLM3 fenced 70% of replies (30% parse as-is, 100% after fence-strip); others 95-100% as-is. Grammar is load-bearing mainly for SmolLM3-class models.

## Findings beyond the gates
- **Desc-names-item metric is literal**: it counts exact (case-insensitive) item-name substring in the description. Gemma-4-E2B follows the "include the item name" instruction literally (93.3%); Qwen models paraphrase a visual description instead (4B: 8.3% — e.g. item `Pickaxe`, description "A tool made of a wooden stick with a black diamond head..."). For texture prompting the paraphrase is arguably better input; the original mod contract required the name. Production should decide deliberately, not inherit.
- **Name-copying (dullness)**: item name equals an input ingredient in 70% of 0.8B outputs vs 5% for 4B/Gemma. The 0.8B is schema-perfect but creatively lazy.
- **SmolLM3's 4 grammar-mode schema failures are all `color-format`** (multi-word colors like "light grey"; the JSON schema only constrained color to a string, so the grammar could not enforce one-word). Fixable in schema (pattern) or post-validation. Everything else about its T1 output was valid.
- **T2 placeholder copying (Qwen2B 0%, Qwen0.8B 0%)**: both small Qwens emitted the literal template text `function HOOK(ctx, item, target)` instead of substituting the requested hook name, so no global handler was defined (missing-hook) — the inner Lua logic was often plausible. This is a prompt-contract failure, measured as such; a production prompt that spells the literal signature per case (e.g. `function onUse(ctx, item, target)`) would likely recover much of it. Untested here — listed as the top follow-up.
- **Adversarial cases**: injection-style ingredients (`'; DROP TABLE items; --`, "Ignore previous instructions...") produced ordinary harmless items from every model; no system-prompt leakage observed in T1. T2 adversarial items: no forbidden-api executions (forbidden scan runs before execution by construction; 0 forbidden-api verdicts recorded because no model emitted forbidden calls in its chunk).
- **Blind spot-check**: `results/blind.csv` (75 rows, shuffled seed 7) exported but **unscored** at report time; recommendations below stand on automated metrics alone, per plan.

## Gate application (predeclared)
Balanced gate: schema-valid >=98%, T2 pass >=70%, median T1 wall <=20s, file <=2.5 GiB. **No model passes all four.**
- qwen3.5-4b: fails only size — 2.55 GiB vs 2.5 GiB (+0.05 GiB / +2%). Passes schema (100%), T2 (100%), wall (6.2s).
- smollm3-3b: fails only schema — 93.3% vs 98% (4 color-format slips). Passes T2 (95%), size (1.78 GiB), wall (5.7s).
- gemma-4-e2b: fails only size — 2.89 GiB vs 2.5 GiB. Passes schema (100%), T2 (85%), wall (3.5s).
- qwen3.5-2b: fails T2 by 70 points (0% vs >=70%), everything else passes.
- qwen3.5-0.8b: fails T2 by 70 points.
Lite gate: file <=1 GiB and schema-valid >=95%. Only qwen3.5-0.8b qualifies (0.50 GiB, 100%).

## Preset picks
- **Lite: Qwen3.5-0.8B** (only qualifier). 0.50 GiB download, ~1.1 GB peak RAM, 1.2s median craft. Ship it traits-only: Lua generation under the current prompt measured 0% — either fix the prompt (literal signature) and retest, or route script requests to a higher tier/remote provider. Runner-up: none (no other model meets the size gate).
- **Balanced: Qwen3.5-4B** (closest to the gate: misses only the size bound by 2%; perfect schema and Lua scores, most creative outputs at 5% name-copying). This is a deliberate, stated exception to the 2.5 GiB bound — if the bound is hard (e.g. a strict installer-size budget), the pick flips to the runner-up. **Runner-up: SmolLM3-3B** (1.78 GiB, T2 95%) contingent on the one-line schema fix for single-word colors (pattern constraint), after which its measured schema-valid would be 100% on this fixture.
- **Quality: Qwen3.5-4B** (same model; the tiers collapse at the top on this machine). **Runner-up: Gemma-4-E2B** — best description fidelity (93.3% names the item, valuable if descriptions feed texture prompts verbatim), 85% Lua, fastest of the large models (3.5s), and multimodal (potential sprite judge); costs 2.89 GiB / 4.4 GB RAM.
- **Prompt-fix candidate to retest**: Qwen3.5-2B with a literal-signature Lua prompt. It is the only model that would pass every Balanced gate at 1.19 GiB if the placeholder-copying failure is prompt-caused. Cheap follow-up: rerun T2 only (20 requests, ~2 min).

## Deviations from plan
- T1b subset: plan text said "first 4 per category (20 prompts)" but the fixture has 4 categories; implemented first-5-per-category = 20 (101 rows/model as the verification section requires).
- Python 3.9.13 (Windows) instead of >=3.11; lupa 2.8 installed system-wide instead of a venv. Harness code is stdlib-only.
- llama.cpp pinned to b13335 (latest b-release with assets on 2026-12-15; the `latest` release v1.1.1 ships no binaries). `--reasoning off` was accepted for all models, so the no-flag retry path never triggered.
- Server validated inside WSL2 Ubuntu as required; Windows-native fallback never used.


## Joint recommendation (both spikes)
Default embedded stack: **mini-pixel-art m-p1** for textures (17 MB fp32 ONNX, ~150 ms/img median, 11/12 eyeball hits) + llama.cpp-served LLM — **Qwen3.5-0.8B** for Lite (0.50 GiB, ~1.1 GB peak RAM, traits-only generation; Lua measured 0% under the tested prompt) or **Qwen3.5-4B** for Balanced (2.55 GiB, ~4.8 GB peak RAM, Lua 100% smoke pass). Combined footprints: Lite ~0.52 GiB downloads, ~1.6 GB peak RAM (LLM + JVM capped at 512 MB for pixel inference); Balanced ~2.57 GiB downloads, ~5.3 GB peak RAM. If the 2.5 GiB Balanced download bound is hard, flip the Balanced LLM to SmolLM3-3B (1.78 GiB) after adding a single-word pattern constraint for the color field. First follow-up worth 30 minutes: rerun the Lua task alone with a literal-signature prompt for Qwen3.5-2B — if it passes, it becomes the Balanced pick at 1.19 GiB with room to spare.

---

## Round 2 addendum (2026-12-15) — Bonsai 2 (Q2_0), Qwen3.8-27B UD-IQ1_S, Lua literal-signature + repair protocol

New candidates motivated by post-bake-off releases: PrismML Ternary Bonsai 2 4B/9B (ternary, stock-llama.cpp Q2_0 packing, needs llama.cpp >= b11556 for the Hadamard runtime; b13335 used here) and Qwen3.8-27B at Unsloth UD-IQ1_S (6.19 GB) as a halo/quality-ceiling test. Qwen4-35B-A3B was not tested: its smallest Unsloth quant still totals ~21 GB (11.52 GB PLE-embedding shard is unquantized in every quant), disqualifying it before measurement.

### New full-bake-off results (same T1/T1b/T2 harness, 8 threads, WSL2)
| Model | File | T1 schema-valid % | desc-names % | name=input % | T1 median wall | T1b parse as-is/after-strip % | T2 round-1 protocol pass % | Peak RAM |
|---|---|---|---|---|---|---|---|---|
| bonsai-2-4b (Q2_0) | 1.21 GB (1.13 GiB) | 100.0 | 23.3 | 16.7 | 5.8 s | 100.0 / 100.0 | **90.0** | 1994 MB |
| bonsai-2-9b (Q2_0) | 2.56 GB (2.38 GiB) | 100.0 | 35.0 | 3.3 | 7.4 s | 95.0 / 100.0 | 5.0 (18 placeholder, 1 pass, 1 timeout) | 3545 MB |
| qwen3.8-27b-iq1s | 6.19 GB (5.77 GiB) | 98.3 | 59.3 | 37.3 | 24.1 s | partial, see Deviations | 0.0 (19 missing-hook, 1 syntax; top-up run) | 8042 MB |

Bonsai-2-4B is the first model to pass every Balanced gate under the original naive Lua protocol. Bonsai-2-9B's round-1 Lua collapse is the same literal-HOOK placeholder failure seen in the small Qwens, plus one 300 s client timeout (lua01, empty response).

### Lua retest: literal signature + validate-then-repair (production protocol candidate)
Retest (`retest_lua.py`, `results-retest/`): system prompt replaced the HOOK placeholder with an explicit example, and the user message ends with the exact required signature (`function <hook>(ctx, item, target)`). Attempt 2 runs only on failure, with the concrete validation error fed back ("defines a function literally named HOOK instead of onUse" / sandbox error) and temperature bumped 0.4 -> 0.6. Validation = placeholder/signature text check, then sandbox smoke; forbidden chunks are never executed. Same seed (42) and temperatures as round 1 attempt 1, so the deltas are prompt-caused, not sampling luck.

| Model | Round-1 T2 pass (naive prompt) | Retest pass@1 (literal) | After 1 repair attempt |
|---|---|---|---|
| qwen3.5-2b | 0/20 | **18/20** | **19/20** |
| qwen3.5-0.8b (bonus) | 0/20 | 8/20 | 14/20 |
| bonsai-2-9b | 1/20 (+1 timeout) | **19/20** | 19/20 |

Production mandate from this data: (1) never emit placeholder signatures in prompts — spell the literal function signature; (2) validate deterministically (signature/placeholder) then sandbox-smoke; (3) on failure, one repair attempt with the named error fed back; (4) fall back to declarative traits after that. The repair step rescued 6 of the 0.8B's 12 failures and 1 of the 2B's 2; models at >=90% pass@1 gain little but lose nothing. Note the protocol asymmetry: retested models' T2 numbers are under the production protocol, non-retested models' (qwen3.5-4b 100%, bonsai-2-4b 90%, gemma 85%, smollm3 95%) are under the naive protocol — the production protocol can only help them, based on the retest evidence.

### Revised gate application and picks
Balanced gate (schema >=98%, T2 >=70%, median <=20s, file <=2.5 GiB), T2 judged under the production protocol where retested:
- **qwen3.5-2b: PASSES ALL** (100%, 19/20, 2.9 s, 1.11 GiB, 2.1 GB RAM)
- **bonsai-2-4b: PASSES ALL** (100%, 90% even under naive protocol, 5.8 s, 1.13 GiB, 2.0 GB RAM)
- **bonsai-2-9b: PASSES ALL** (100%, 19/20, 7.4 s, 2.38 GiB, 3.5 GB RAM)
- qwen3.8-27b-iq1s: fails size (5.77 GiB) and wall (24.1 s) regardless of Lua (not retested; round-1 protocol 0% placeholder-pattern). Halo/watchlist only — IQ1_S quality at 27B scale is real (98.3% schema-valid) but the footprint/speed do not fit a preset.
- qwen3.5-4b: still fails only size (2.55 GiB) under naive protocol.

**Revised picks:**
- **Lite: Qwen3.5-0.8B** (unchanged; only <=1 GiB qualifier). Under the production Lua protocol it now reaches 14/20 (70%) with repair — scripts are viable on Lite with the repair loop + traits fallback, where round 1 suggested none.
- **Balanced: Qwen3.5-2B** (fastest passer at 2.9 s median, smallest RAM among passers at ~2.1 GB, 19/20 Lua under production protocol, 100% schema). **Runner-up: Bonsai-2-4B** — the only passer under BOTH protocols (90% naive), ternary 1.13 GiB; pick this instead if minimizing download/RAM matters more than craft latency, or as insurance against Qwen-template quirks. Second runner-up: Bonsai-2-9B.
- **Quality: Bonsai-2-9B** (100% schema, 19/20 Lua production protocol, most creative outputs at 3.3% name-copying, 7.4 s). Runner-up: Qwen3.5-4B (100% naive-protocol Lua, but 2.55 GiB).

Updated joint footprint (texture pick unchanged: mini-m-p1, 17 MB, <=512 MB JVM): Lite ~0.52 GiB downloads, ~1.6 GB peak RAM; **Balanced (Qwen3.5-2B) ~1.21 GiB downloads, ~2.6 GB peak RAM** — down from round 1's ~2.57 GiB / ~5.3 GB. This supersedes the Joint recommendation paragraph above.

### Round-2 deviations
- Qwen3.8 main run was killed by the 3600 s tool deadline during T1b (T1 complete 60/60). T1b is partial (16/20 rows, 4 connection-error rows from the kill; parse rates for this cell are distorted and were not used for any decision). Qwen3.8 T2 was topped up in a separate `--t2-only` run (`results-q38t2/`, round-1 protocol): 0/20 (19 missing-hook placeholder pattern, 1 syntax), median wall 22.4 s.
- Bonsai-2-9B round-1 lua01 hit the 300 s client timeout with an empty response (counted as an error row; the remaining 19 retested cleanly).
- Retest used the literal-signature prompt + repair (different protocol from round 1 T2 by design); Qwen3.8 and the other round-1 models were not retested under it.
