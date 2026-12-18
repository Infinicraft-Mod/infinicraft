"""Merge the trained Pixy LoRA into the shipped sprite ONNX.

Mapping (verified numerically): block MatMul initializers appear in block order;
within a block: qkv (512,1536), proj (512,512), w12 (512,2816), w3 (1408,512).
ONNX stores [in,out]; PyTorch delta is [out,in], so delta_onnx = (B @ A).T * scale.
"""
import argparse
from pathlib import Path

import numpy as np
import onnx
from onnx import numpy_helper
from safetensors.torch import load_file

BASE_ONNX = Path("../../fabric/run/config/infinicraft/models/pixy/sprite_fp16.onnx")
TEXT_ONNX = Path("../../fabric/run/config/infinicraft/models/pixy/text_fp16.onnx")
TOKENIZER = Path("../../fabric/run/config/infinicraft/models/pixy/tokenizer.json")
PALETTE = Path("../../fabric/run/config/infinicraft/models/pixy/palette_index.bin")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--lora", required=True)
    ap.add_argument("--rank", type=int, default=16)
    ap.add_argument("--alpha", type=int, default=16)
    ap.add_argument("--out", default="out/run1")
    a = ap.parse_args()
    out = Path(a.out)
    out.mkdir(parents=True, exist_ok=True)
    lora = load_file(a.lora)
    scale = a.alpha / a.rank

    model = onnx.load(str(BASE_ONNX))
    inits = list(model.graph.initializer)
    dims = lambda i: tuple(inits[i].dims)
    qkv = [i for i in range(len(inits)) if dims(i) == (512, 1536)]
    assert len(qkv) == 12, len(qkv)

    mapping = {}
    for block, qi in enumerate(qkv):
        end = qkv[block + 1] if block + 1 < len(qkv) else len(inits)
        region = range(qi + 1, end)
        proj = [i for i in region if dims(i) == (512, 512) and inits[i].name.startswith("onnx::MatMul")][:1]
        w12 = [i for i in region if dims(i) == (512, 2816)][:1]
        w3 = [i for i in region if dims(i) == (1408, 512)][:1]
        assert len(proj) == 1 and len(w12) == 1 and len(w3) == 1, (block, proj, w12, w3)
        mapping[f"blocks.{block}.qkv"] = qi
        mapping[f"blocks.{block}.proj"] = proj[0]
        mapping[f"blocks.{block}.w12"] = w12[0]
        mapping[f"blocks.{block}.w3"] = w3[0]

    max_err = 0.0
    for module, idx in mapping.items():
        A = lora[f"{module}.A"].float().numpy()
        B = lora[f"{module}.B"].float().numpy()
        delta = (B @ A).T * scale
        old = numpy_helper.to_array(inits[idx]).astype(np.float32)
        assert old.shape == delta.shape, (module, old.shape, delta.shape)
        new = old + delta
        model.graph.initializer[idx].CopyFrom(numpy_helper.from_array(new.astype(np.float16), inits[idx].name))
        merged = numpy_helper.to_array(model.graph.initializer[idx]).astype(np.float32)
        max_err = max(max_err, float(np.abs((merged - old) - delta).max()))

    merged_path = out / "sprite_block_lora.onnx"
    onnx.save(model, str(merged_path))
    # deployment dir for the Java harness
    dep = out / "lora-models" / "pixy"
    dep.mkdir(parents=True, exist_ok=True)
    (dep / "sprite_fp16.onnx").write_bytes(merged_path.read_bytes())
    for src, name in ((TEXT_ONNX, "text_fp16.onnx"), (TOKENIZER, "tokenizer.json")):
        (dep / name).write_bytes(Path(src).read_bytes())
    report = f"merged {len(mapping)} modules, max |fp16 rounding error| = {max_err:.6f}\nmodel -> {merged_path}\ndeploy dir -> {dep}\n"
    (out / "merge_report.txt").write_text(report)
    print(report)


if __name__ == "__main__":
    main()
