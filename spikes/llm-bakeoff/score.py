#!/usr/bin/env python3
"""Score bake-off results: T1/T1b metrics, T2 Lua smoke (via smoke_runner.py subprocess),
summary.csv, blind.csv. Stdlib only (lupa used only inside the runner subprocess)."""
import argparse, csv, json, re, statistics, subprocess, sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
FORBIDDEN = ["os.", "io.", "require", "loadstring", "loadfile", "dofile", "debug.", "coroutine"]
REQUIRED = ["item", "description", "kind", "color", "throwable", "nutritionalValue", "attack"]


def load_jsonl(path):
    rows = []
    with open(path, encoding="utf-8") as f:
        for line in f:
            line = line.strip()
            if line:
                rows.append(json.loads(line))
    return rows


def strip_fences(text):
    if text is None:
        return None
    m = re.search(r"```(?:json)?\s*(.*?)```", text, re.DOTALL | re.IGNORECASE)
    return m.group(1).strip() if m else text.strip()


def try_parse(text):
    if text is None:
        return None, "no-content"
    try:
        return json.loads(text), None
    except Exception as e:
        return None, str(e)


def validate_item(obj):
    reasons = []
    if not isinstance(obj, dict):
        return False, ["not-an-object"]
    for k in REQUIRED:
        if k not in obj:
            reasons.append("missing:" + k)
    for k in obj:
        if k not in REQUIRED:
            reasons.append("extra:" + k)
    if reasons:
        return False, reasons
    if not isinstance(obj["item"], str) or not obj["item"].strip():
        reasons.append("item-empty")
    if not isinstance(obj["description"], str) or not obj["description"].strip():
        reasons.append("description-empty")
    if obj["kind"] not in ("item", "block"):
        reasons.append("kind-enum")
    if not isinstance(obj["color"], str) or not obj["color"].strip() or " " in obj["color"].strip():
        reasons.append("color-format")
    if not isinstance(obj["throwable"], bool):
        reasons.append("throwable-type")
    for k in ("nutritionalValue", "attack"):
        v = obj[k]
        if isinstance(v, bool) or not isinstance(v, (int, float)) or not (0 <= v <= 1):
            reasons.append(k + "-range")
    return (len(reasons) == 0), reasons


def pct(num, den):
    return round(100.0 * num / den, 1) if den else 0.0


def extract_lua(text):
    if text is None:
        return ""
    m = re.search(r"```(?:lua)?\s*(.*?)```", text, re.DOTALL | re.IGNORECASE)
    return (m.group(1) if m else text).strip()


def smoke_one(case_dir, model_name, case, chunk):
    """Returns (status, detail). Forbidden scan first; never executes forbidden chunks."""
    hits = [f for f in FORBIDDEN if f in chunk]
    if hits:
        return "forbidden-api", "contains: " + ",".join(hits)
    payload = {
        "chunk": chunk, "hook": case["hook"],
        "item": {"name": case["item"], "kind": case["kind"],
                 "attack": case["traits"]["attack"], "nutrition": case["traits"]["nutrition"],
                 "throwable": case["traits"]["throwable"]},
    }
    case_file = case_dir / ("case_%s_%s.json" % (model_name, case["id"]))
    case_file.write_text(json.dumps(payload), encoding="utf-8")
    try:
        r = subprocess.run([sys.executable, str(HERE / "smoke_runner.py"), str(case_file)],
                           capture_output=True, text=True, timeout=20)
    except subprocess.TimeoutExpired:
        return "timeout", "runner exceeded 20s"
    last = ""
    for line in r.stdout.splitlines():
        if line.strip().startswith("{"):
            last = line.strip()
    if not last:
        return "runner-error", (r.stderr.strip()[-300:] or "no verdict line")
    try:
        verdict = json.loads(last)
    except Exception as e:
        return "runner-error", "bad verdict: %r" % (e,)
    return verdict.get("status", "runner-error"), verdict.get("error", "")


def score_model(model_name, rows, items_by_id, lua_by_id, results_dir):
    out = {"model": model_name}
    t1 = [r for r in rows if r.get("task") == "t1"]
    t1b = [r for r in rows if r.get("task") == "t1b"]
    t2 = [r for r in rows if r.get("task") == "t2"]
    out["t1_requests"] = len(t1); out["t1b_requests"] = len(t1b); out["t2_requests"] = len(t2)
    out["http_errors"] = sum(1 for r in rows if r.get("error"))

    valid = parse_ok = desc_contains = name_equals = 0
    walls = []
    blind_pool = []
    for r in t1:
        if r.get("wall_ms") is not None and r.get("raw_response") is not None:
            walls.append(r["wall_ms"])
        obj, err = try_parse(r.get("raw_response"))
        if obj is not None:
            parse_ok += 1
            ok, _reasons = validate_item(obj)
            it = items_by_id.get(r["id"], {})
            if ok:
                valid += 1
                blind_pool.append(obj)
                if obj["item"].strip().lower() in obj["description"].lower():
                    desc_contains += 1
                if obj["item"].strip().lower() in (str(it.get("a", "")).lower(), str(it.get("b", "")).lower()):
                    name_equals += 1
    out["t1_schema_valid_pct"] = pct(valid, len(t1))
    out["t1_parse_as_is_pct"] = pct(parse_ok, len(t1))
    out["t1_desc_contains_name_pct"] = pct(desc_contains, valid)
    out["t1_name_equals_input_pct"] = pct(name_equals, valid)
    out["t1_median_wall_ms"] = int(statistics.median(walls)) if walls else None
    out["t1_mean_wall_ms"] = int(statistics.mean(walls)) if walls else None

    p_ok = p_strip_ok = valid_strip = 0
    for r in t1b:
        obj, _ = try_parse(r.get("raw_response"))
        if obj is not None:
            p_ok += 1
        obj2, _ = try_parse(strip_fences(r.get("raw_response")))
        if obj2 is not None:
            p_strip_ok += 1
            ok, _ = validate_item(obj2)
            if ok:
                valid_strip += 1
    out["t1b_parse_as_is_pct"] = pct(p_ok, len(t1b))
    out["t1b_parse_after_strip_pct"] = pct(p_strip_ok, len(t1b))
    out["t1b_schema_valid_after_strip_pct"] = pct(valid_strip, len(t1b))

    # T2 smoke
    smoke_dir = results_dir / "_smoke_cases"
    smoke_dir.mkdir(parents=True, exist_ok=True)
    counts = {}
    smoke_rows = []
    for r in t2:
        case = lua_by_id.get(r["id"])
        if case is None:
            continue
        chunk = extract_lua(r.get("raw_response") or "")
        status, detail = smoke_one(smoke_dir, model_name, case, chunk)
        counts[status] = counts.get(status, 0) + 1
        smoke_rows.append({"model": model_name, "id": r["id"], "status": status, "detail": detail, "chunk": chunk})
    out["t2_pass_pct"] = pct(counts.get("pass", 0), len(t2))
    for k in ("syntax", "runtime", "forbidden-api", "timeout", "missing-hook", "runner-error"):
        out["t2_" + k.replace("-", "_")] = counts.get(k, 0)
    with open(results_dir / ("t2smoke_" + model_name + ".jsonl"), "w", encoding="utf-8") as f:
        for sr in smoke_rows:
            f.write(json.dumps(sr, ensure_ascii=False) + "\n")
    out["_blind_pool"] = blind_pool
    return out


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--results", default=str(HERE / "results"))
    ap.add_argument("--verbose", action="store_true")
    args = ap.parse_args()
    results_dir = Path(args.results)

    items = load_jsonl(HERE / "prompts" / "items.jsonl")
    lua_cases = load_jsonl(HERE / "prompts" / "lua.jsonl")
    items_by_id = {x["id"]: x for x in items}
    lua_by_id = {x["id"]: x for x in lua_cases}
    provenance = {}
    prov_path = results_dir / "provenance.json"
    if prov_path.exists():
        provenance = json.loads(prov_path.read_text(encoding="utf-8"))

    model_names = []
    for name in provenance:
        if (results_dir / (name + ".jsonl")).exists():
            model_names.append(name)
    if not model_names:
        for p in sorted(results_dir.glob("*.jsonl")):
            if not p.name.startswith("t2smoke"):
                model_names.append(p.stem)

    summaries = []
    blind_all = []
    import random
    rng = random.Random(7)
    for name in model_names:
        rows = load_jsonl(results_dir / (name + ".jsonl"))
        if rows and rows[0].get("task") == "load":
            summaries.append({"model": name, "load_failed": True})
            continue
        s = score_model(name, rows, items_by_id, lua_by_id, results_dir)
        pool = s.pop("_blind_pool", [])
        rng.shuffle(pool)
        blind_all.extend(pool[:15])
        prov = provenance.get(name, {})
        s["file_gib"] = round(prov.get("bytes", 0) / (1024 ** 3), 2) if prov.get("bytes") else None
        s["peak_ram_mb"] = prov.get("peak_ram_mb_sampled")
        summaries.append(s)
        print("%-14s T1valid=%s%% T1bParse=%s/%s%% T2pass=%s%% medWall=%sms" % (
            name, s.get("t1_schema_valid_pct"), s.get("t1b_parse_as_is_pct"),
            s.get("t1b_parse_after_strip_pct"), s.get("t2_pass_pct"), s.get("t1_median_wall_ms")), flush=True)
        if args.verbose:
            print(" ", json.dumps({k: v for k, v in s.items()}, default=str))

    rng.shuffle(blind_all)
    fields = ["item", "description", "kind", "color", "throwable", "nutritionalValue", "attack"]
    with open(results_dir / "blind.csv", "w", encoding="utf-8", newline="") as f:
        w = csv.DictWriter(f, fieldnames=fields)
        w.writeheader()
        for obj in blind_all:
            w.writerow({k: obj.get(k) for k in fields})

    csv_fields = ["model", "file_gib", "peak_ram_mb", "t1_requests", "t1_schema_valid_pct", "t1_parse_as_is_pct",
                  "t1_desc_contains_name_pct", "t1_name_equals_input_pct", "t1_median_wall_ms", "t1_mean_wall_ms",
                  "t1b_requests", "t1b_parse_as_is_pct", "t1b_parse_after_strip_pct", "t1b_schema_valid_after_strip_pct",
                  "t2_requests", "t2_pass_pct", "t2_syntax", "t2_runtime", "t2_forbidden_api", "t2_timeout",
                  "t2_missing_hook", "t2_runner_error", "http_errors", "load_failed"]
    with open(results_dir / "summary.csv", "w", encoding="utf-8", newline="") as f:
        w = csv.DictWriter(f, fieldnames=csv_fields)
        w.writeheader()
        for s in summaries:
            w.writerow({k: s.get(k) for k in csv_fields})
    print("wrote summary.csv (%d models) and blind.csv (%d rows)" % (len(summaries), len(blind_all)))


if __name__ == "__main__":
    main()
