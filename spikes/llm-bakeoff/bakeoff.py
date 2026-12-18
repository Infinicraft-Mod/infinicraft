#!/usr/bin/env python3
"""LLM bake-off harness (stdlib only).

Starts llama-server inside WSL2 Ubuntu (Linux build b13335), drives it over HTTP
from Windows, runs T1 (grammar-mode item combine, 60), T1b (unconstrained, 20),
T2 (Lua script gen, 20) per model, appends one JSON line per request to
results/<model>.jsonl. Server log per model in results/<model>-server.log.
"""
import argparse, hashlib, json, os, subprocess, sys, threading, time, urllib.request, urllib.error
from pathlib import Path

HERE = Path(__file__).resolve().parent
SERVER_BUILD = "b13335"
SERVER_BIN_WIN = HERE / "llama-cpp-linux" / ("llama-" + SERVER_BUILD) / "llama-server"
THREADS = 8

MODELS = [
    ("qwen3.5-0.8b", "Qwen3.5-0.8B-Q4_K_M.gguf", "unsloth/Qwen3.5-0.8B-GGUF"),
    ("qwen3.5-2b", "Qwen3.5-2B-Q4_K_M.gguf", "unsloth/Qwen3.5-2B-GGUF"),
    ("qwen3.5-4b", "Qwen3.5-4B-Q4_K_M.gguf", "unsloth/Qwen3.5-4B-GGUF"),
    ("gemma-4-e2b", "gemma-4-E2B-it-Q4_K_M.gguf", "unsloth/gemma-4-E2B-it-GGUF"),
    ("smollm3-3b", "SmolLM3-3B-Q4_K_M.gguf", "unsloth/SmolLM3-3B-GGUF"),
    ("bonsai-2-4b", "Ternary-Bonsai-2-4B-Q2_0.gguf", "prism-ml/Ternary-Bonsai-2-4B-gguf"),
    ("bonsai-2-9b", "Ternary-Bonsai-2-9B-Q2_0.gguf", "prism-ml/Ternary-Bonsai-2-9B-gguf"),
    ("qwen3.8-27b-iq1s", "Qwen3.8-27B-UD-IQ1_S.gguf", "unsloth/Qwen3.8-27B-GGUF"),
]
THINKING_MODELS = {"qwen3.5-0.8b", "qwen3.5-2b", "qwen3.5-4b", "smollm3-3b", "bonsai-2-4b", "bonsai-2-9b", "qwen3.8-27b-iq1s"}


def to_wsl_path(win_abs):
    p = str(win_abs).replace("\\", "/")
    if len(p) >= 2 and p[1] == ":":
        return "/mnt/" + p[0].lower() + p[2:]
    return p


def sha256_file(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(8 * 1024 * 1024), b""):
            h.update(chunk)
    return h.hexdigest()


class RamSampler(threading.Thread):
    def __init__(self):
        super().__init__(daemon=True)
        self.stop_event = threading.Event()
        self.peak_mb = 0.0

    def run(self):
        while not self.stop_event.is_set():
            try:
                out = subprocess.run(
                    ["wsl", "-d", "Ubuntu", "--", "bash", "-lc", "ps -o rss= -C llama-server"],
                    capture_output=True, text=True, timeout=20)
                total_kb = 0
                for line in out.stdout.splitlines():
                    line = line.strip()
                    if line.isdigit():
                        total_kb += int(line)
                if total_kb:
                    self.peak_mb = max(self.peak_mb, total_kb / 1024.0)
            except Exception:
                pass
            self.stop_event.wait(1.0)


def http_get(url, timeout=10):
    with urllib.request.urlopen(url, timeout=timeout) as r:
        return r.status, r.read().decode("utf-8", "replace")


def http_post_json(url, body, timeout=300):
    data = json.dumps(body).encode("utf-8")
    req = urllib.request.Request(url, data=data, headers={"Content-Type": "application/json"}, method="POST")
    try:
        with urllib.request.urlopen(req, timeout=timeout) as r:
            return r.status, json.loads(r.read().decode("utf-8", "replace")), None
    except urllib.error.HTTPError as e:
        return e.code, None, "HTTP %s: %s" % (e.code, e.read().decode("utf-8", "replace")[:500])
    except Exception as e:
        return None, None, repr(e)


class Server:
    def __init__(self, model_win_path, host, port, log_path):
        self.model_win_path = model_win_path
        self.host = host
        self.port = port
        self.log_path = log_path
        self.proc = None
        self.launch_args = None
        self.used_reasoning_off = None

    def _cmd(self, reasoning_off):
        parts = [
            "exec", to_wsl_path(SERVER_BIN_WIN),
            "-m", to_wsl_path(self.model_win_path),
            "--host", "0.0.0.0", "--port", str(self.port),
            "-c", "4096", "--cache-ram", "0", "-t", str(THREADS),
        ]
        if reasoning_off:
            parts += ["--reasoning", "off"]
        return " ".join("'" + p + "'" for p in parts)

    def _spawn(self, reasoning_off):
        self.launch_args = self._cmd(reasoning_off)
        logf = open(self.log_path, "ab")
        self.proc = subprocess.Popen(
            ["wsl", "-d", "Ubuntu", "--", "bash", "-lc", self.launch_args],
            stdout=logf, stderr=subprocess.STDOUT)
        self._logf = logf

    def _wait_health(self, timeout_s=240):
        deadline = time.time() + timeout_s
        url = "http://%s:%d/health" % (self.host, self.port)
        while time.time() < deadline:
            if self.proc.poll() is not None:
                return False
            try:
                status, _ = http_get(url, timeout=5)
                if status == 200:
                    return True
            except Exception:
                pass
            time.sleep(0.5)
        return False

    def start(self):
        for reasoning_off in (True, False):
            self._logf = None
            self._spawn(reasoning_off)
            if self._wait_health():
                self.used_reasoning_off = reasoning_off
                return True
            self.stop()
            time.sleep(1)
        return False

    def stop(self):
        if self.proc is not None:
            try:
                self.proc.terminate()
                self.proc.wait(timeout=10)
            except Exception:
                try:
                    self.proc.kill()
                except Exception:
                    pass
            self.proc = None
        try:
            if getattr(self, "_logf", None):
                self._logf.close()
        except Exception:
            pass

    def log_tail(self, n=2000):
        try:
            with open(self.log_path, "rb") as f:
                data = f.read()
            return data[-n:].decode("utf-8", "replace")
        except Exception:
            return ""


def verify_port_free_wsl(port):
    try:
        out = subprocess.run(["wsl", "-d", "Ubuntu", "--", "bash", "-lc",
                              "ss -ltnp 2>/dev/null | grep :%d || true" % port],
                             capture_output=True, text=True, timeout=30)
        return out.stdout.strip() == ""
    except Exception:
        return None


def chat(base_url, model_name, system, user, params, extra=None):
    body = {
        "model": model_name,
        "messages": [
            {"role": "system", "content": system},
            {"role": "user", "content": user},
        ],
        "stream": False,
    }
    body.update(params)
    if extra:
        body.update(extra)
    start = time.time()
    status, payload, error = http_post_json(base_url + "/v1/chat/completions", body)
    wall_ms = int((time.time() - start) * 1000)
    content, usage = None, None
    if payload is not None:
        try:
            content = payload["choices"][0]["message"]["content"]
            usage = payload.get("usage")
        except Exception as e:
            error = "unparsable response: %r" % (e,)
    return content, usage, wall_ms, error, status


def load_jsonl(path):
    rows = []
    with open(path, encoding="utf-8") as f:
        for line in f:
            line = line.strip()
            if line:
                rows.append(json.loads(line))
    return rows


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--models-dir", default=str(HERE / "models"))
    ap.add_argument("--out", default=str(HERE / "results"))
    ap.add_argument("--host", default="127.0.0.1")
    ap.add_argument("--port", type=int, default=17708)
    ap.add_argument("--only", default=None)
    ap.add_argument("--wsl", action="store_true", default=True, help="run server inside WSL2 Ubuntu (default mode)")
    ap.add_argument("--no-wsl", dest="wsl", action="store_false")
    ap.add_argument("--t2-only", action="store_true", help="skip T1/T1b, run warmup + T2 only (Lua retest mode)")
    ap.add_argument("--lua-prompt", default=str(HERE / "prompts" / "system-lua.txt"))
    ap.add_argument("--lua-literal-signature", action="store_true", help="append exact function signature line to each T2 user message")
    args = ap.parse_args()

    models_dir = Path(args.models_dir)
    out_dir = Path(args.out)
    out_dir.mkdir(parents=True, exist_ok=True)
    base_url = "http://%s:%d" % (args.host, args.port)

    items = load_jsonl(HERE / "prompts" / "items.jsonl")
    if args.t2_only:
        items = []
    lua_cases = load_jsonl(HERE / "prompts" / "lua.jsonl")
    system_item = (HERE / "prompts" / "system-item.txt").read_text(encoding="utf-8")
    system_lua = Path(args.lua_prompt).read_text(encoding="utf-8")
    schema = json.loads((HERE / "prompts" / "schema-item.json").read_text(encoding="utf-8"))

    t1b_ids = set()
    per_cat = {}
    for it in items:
        c = it["category"]
        per_cat[c] = per_cat.get(c, 0) + 1
        if per_cat[c] in (1, 2, 3, 4, 5):
            t1b_ids.add(it["id"])

    prov_path = out_dir / "provenance.json"
    provenance = {}
    if prov_path.exists():
        try:
            provenance = json.loads(prov_path.read_text(encoding="utf-8"))
        except Exception:
            provenance = {}

    for model_name, filename, repo in MODELS:
        if args.only and args.only not in model_name:
            continue
        model_path = models_dir / filename
        print("=== %s (%s) ===" % (model_name, filename), flush=True)
        info = {"file": filename, "repo": repo, "bytes": model_path.stat().st_size if model_path.exists() else None}
        if model_path.exists():
            print("  hashing...", flush=True)
            info["sha256"] = sha256_file(model_path)
        provenance[model_name] = info
        prov_path.write_text(json.dumps(provenance, indent=2), encoding="utf-8")

        out_path = out_dir / (model_name + ".jsonl")
        log_path = out_dir / (model_name + "-server.log")
        server = Server(model_path, args.host, args.port, log_path)
        sampler = RamSampler()
        sampler.start()
        ok = server.start()
        info["launch_args"] = server.launch_args
        info["used_reasoning_off"] = server.used_reasoning_off
        info["server_build"] = SERVER_BUILD
        info["t2_only"] = args.t2_only
        info["lua_prompt"] = str(Path(args.lua_prompt).name)
        info["lua_literal_signature"] = args.lua_literal_signature
        if not ok:
            print("  LOAD FAILED; log tail:\n" + server.log_tail(), flush=True)
            with open(out_path, "a", encoding="utf-8") as f:
                f.write(json.dumps({"task": "load", "model": model_name, "error": "load-failed",
                                    "server_log_tail": server.log_tail(4000)}) + "\n")
            server.stop()
            sampler.stop_event.set()
            provenance[model_name] = info
            prov_path.write_text(json.dumps(provenance, indent=2), encoding="utf-8")
            continue

        extra = {}
        if model_name == "qwen3.8-27b-iq1s":
            extra["chat_template_kwargs"] = {"enable_thinking": False, "reasoning_effort": "off"}
        elif model_name in THINKING_MODELS:
            extra["chat_template_kwargs"] = {"enable_thinking": False}
        grammar_extra = dict(extra)
        grammar_extra["response_format"] = {
            "type": "json_schema",
            "json_schema": {"name": "infinicraft_item", "strict": True, "schema": schema},
        }

        def record(fh, task, case_id, content, usage, wall_ms, error, status, req_params):
            fh.write(json.dumps({
                "task": task, "id": case_id, "model": model_name,
                "raw_response": content, "usage": usage, "wall_ms": wall_ms,
                "error": error, "http_status": status, "request_params": req_params,
            }, ensure_ascii=False) + "\n")
            fh.flush()

        with open(out_path, "a", encoding="utf-8") as fh:
            # Warmup (identical system prompt; recorded but excluded from scoring).
            w_user = "Ingredient 1: Stick\nIngredient 2: Stone"
            content, usage, wall_ms, error, status = chat(
                base_url, model_name, system_item, w_user,
                {"temperature": 0.8, "top_p": 0.95, "seed": 42, "max_tokens": 220}, grammar_extra)
            record(fh, "warmup", "warmup", content, usage, wall_ms, error, status, {"warmup": True})
            print("  warmup wall_ms=%s err=%s" % (wall_ms, error), flush=True)

            t1_params = {"temperature": 0.8, "top_p": 0.95, "seed": 42, "max_tokens": 220}
            for it in items:
                a, b = sorted([it["a"], it["b"]], key=lambda s: s.casefold())
                user = "Ingredient 1: %s\nIngredient 2: %s" % (a, b)
                content, usage, wall_ms, error, status = chat(base_url, model_name, system_item, user, t1_params, grammar_extra)
                record(fh, "t1", it["id"], content, usage, wall_ms, error, status, t1_params)
            print("  t1 done", flush=True)

            for it in items:
                if it["id"] not in t1b_ids:
                    continue
                a, b = sorted([it["a"], it["b"]], key=lambda s: s.casefold())
                user = "Ingredient 1: %s\nIngredient 2: %s" % (a, b)
                content, usage, wall_ms, error, status = chat(base_url, model_name, system_item, user, t1_params, extra)
                record(fh, "t1b", it["id"], content, usage, wall_ms, error, status, t1_params)
            print("  t1b done", flush=True)

            t2_params = {"temperature": 0.4, "seed": 42, "max_tokens": 400}
            for case in lua_cases:
                tr = case["traits"]
                user = ("Item: %s\nDescription: %s\nKind: %s\nTraits: attack=%s, nutrition=%s, throwable=%s\n"
                        "Write the %s handler in Lua."
                        % (case["item"], case["description"], case["kind"], tr["attack"], tr["nutrition"], tr["throwable"], case["hook"]))
                if args.lua_literal_signature:
                    user += "\nThe function signature MUST be exactly: function %s(ctx, item, target)" % case["hook"]
                content, usage, wall_ms, error, status = chat(base_url, model_name, system_lua, user, t2_params, extra)
                record(fh, "t2", case["id"], content, usage, wall_ms, error, status, t2_params)
            print("  t2 done", flush=True)

        sampler.stop_event.set()
        sampler.join(timeout=5)
        info["peak_ram_mb_sampled"] = round(sampler.peak_mb, 1)
        server.stop()
        time.sleep(1)
        info["port_free_after_stop"] = verify_port_free_wsl(args.port)
        provenance[model_name] = info
        prov_path.write_text(json.dumps(provenance, indent=2), encoding="utf-8")
        print("  peak_ram_mb=%.1f port_free=%s" % (sampler.peak_mb, info["port_free_after_stop"]), flush=True)

    print("ALL DONE")


if __name__ == "__main__":
    main()
