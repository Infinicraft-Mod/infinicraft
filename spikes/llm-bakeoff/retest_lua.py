#!/usr/bin/env python3
"""Lua retest driver (round 2): literal-signature prompt + one repair attempt.

Attempt 1: system-lua2 prompt + user message ending with the exact signature line.
Validation: placeholder/signature text check, then sandbox smoke (score.smoke_one).
Attempt 2 (only if attempt 1 fails): same prompt plus concrete feedback naming the
failure, temperature bumped 0.4 -> 0.6. Records every attempt to
results-retest/<model>-lua2.jsonl and prints pass@1 / pass@repair / final rates.
Reuses bakeoff.Server/chat and score.smoke_one/extract_lua.
"""
import argparse, json, re, sys, time
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
import bakeoff as B
import score as S


def base_user(case):
    tr = case["traits"]
    return ("Item: %s\nDescription: %s\nKind: %s\nTraits: attack=%s, nutrition=%s, throwable=%s\n"
            "Write the %s handler in Lua.\n"
            "The function signature MUST be exactly: function %s(ctx, item, target)"
            % (case["item"], case["description"], case["kind"], tr["attack"], tr["nutrition"], tr["throwable"],
               case["hook"], case["hook"]))


def cheap_failure(chunk, hook):
    if "function HOOK" in chunk:
        return "placeholder-hook", "the code defines a function literally named HOOK instead of " + hook
    if not re.search(r"function\s+" + re.escape(hook) + r"\s*\(", chunk):
        return "missing-signature", "no global function named " + hook + " is defined"
    return None, None


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--models", required=True, help="comma-separated bakeoff model names")
    ap.add_argument("--out", default=str(HERE / "results-retest"))
    ap.add_argument("--host", default="127.0.0.1")
    ap.add_argument("--port", type=int, default=17708)
    args = ap.parse_args()

    out_dir = Path(args.out)
    out_dir.mkdir(parents=True, exist_ok=True)
    smoke_dir = out_dir / "_smoke_cases"
    smoke_dir.mkdir(parents=True, exist_ok=True)
    base_url = "http://%s:%d" % (args.host, args.port)
    system_lua = (HERE / "prompts" / "system-lua2.txt").read_text(encoding="utf-8")
    lua_cases = S.load_jsonl(HERE / "prompts" / "lua.jsonl")
    model_map = {name: (fn, repo) for name, fn, repo in B.MODELS}

    for model_name in [m.strip() for m in args.models.split(",") if m.strip()]:
        filename, _repo = model_map[model_name]
        model_path = HERE / "models" / filename
        print("=== retest %s ===" % model_name, flush=True)
        out_path = out_dir / (model_name + "-lua2.jsonl")
        server = B.Server(model_path, args.host, args.port, out_dir / (model_name + "-lua2-server.log"))
        if not server.start():
            print("  LOAD FAILED\n" + server.log_tail(), flush=True)
            with open(out_path, "a", encoding="utf-8") as fh:
                fh.write(json.dumps({"task": "load", "model": model_name, "error": "load-failed",
                                     "server_log_tail": server.log_tail(4000)}) + "\n")
            server.stop()
            continue
        extra = {}
        if model_name in B.THINKING_MODELS:
            extra["chat_template_kwargs"] = {"enable_thinking": False}

        outcomes = {}
        with open(out_path, "a", encoding="utf-8") as fh:
            for case in lua_cases:
                hook = case["hook"]
                user = base_user(case)
                result_status, result_attempt = "fail", 0
                for attempt in (1, 2):
                    params = {"temperature": 0.4 if attempt == 1 else 0.6, "seed": 42, "max_tokens": 400}
                    content, usage, wall_ms, error, http_status = B.chat(
                        base_url, model_name, system_lua, user, params, extra)
                    chunk = S.extract_lua(content or "")
                    cheap_status, cheap_detail = cheap_failure(chunk, hook)
                    if cheap_status:
                        status, detail = cheap_status, cheap_detail
                    elif error:
                        status, detail = "http-error", str(error)
                    else:
                        status, detail = S.smoke_one(smoke_dir, model_name + "-lua2", case, chunk)
                    fh.write(json.dumps({
                        "task": "t2a%d" % attempt, "id": case["id"], "model": model_name,
                        "attempt": attempt, "raw_response": content, "chunk": chunk,
                        "status": status, "detail": detail, "wall_ms": wall_ms,
                        "error": error, "http_status": http_status, "request_params": params,
                    }, ensure_ascii=False) + "\n")
                    fh.flush()
                    if status == "pass":
                        result_status, result_attempt = "pass", attempt
                        break
                    user = base_user(case) + (
                        "\nYour previous attempt failed validation: %s. "
                        "Rewrite the complete Lua chunk from scratch, defining exactly: "
                        "function %s(ctx, item, target). Output ONLY the Lua chunk."
                        % (detail, hook))
                outcomes[case["id"]] = {"status": result_status, "attempt": result_attempt}
        server.stop()
        time.sleep(1)
        port_free = B.verify_port_free_wsl(args.port)
        passed1 = sum(1 for v in outcomes.values() if v["attempt"] == 1)
        passed_any = sum(1 for v in outcomes.values() if v["status"] == "pass")
        summary = {"model": model_name, "cases": len(outcomes), "pass_at_1": passed1,
                   "pass_after_repair": passed_any - passed1, "pass_final": passed_any,
                   "port_free_after_stop": port_free, "outcomes": outcomes}
        (out_dir / (model_name + "-lua2-summary.json")).write_text(json.dumps(summary, indent=2), encoding="utf-8")
        print("  pass@1=%d/20 pass_after_repair=%d final=%d/20 port_free=%s"
              % (passed1, passed_any - passed1, passed_any, port_free), flush=True)
    print("RETEST DONE")


if __name__ == "__main__":
    main()
