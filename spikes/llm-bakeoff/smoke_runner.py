#!/usr/bin/env python3
"""Lua smoke runner: one case per invocation. Prints one JSON verdict line.

Reads a case JSON file: {chunk, hook, item{name,kind,attack,nutrition,throwable}}
Executes the chunk in a lupa runtime with a recording fake ctx, a 100k-instruction
budget via debug.sethook, calls the hook with target=nil and with a dummy target.
Verdict classes: pass, syntax, missing-hook, runtime, runner-error.
"""
import json, sys


def main():
    case = json.loads(open(sys.argv[1], encoding="utf-8").read())
    try:
        from lupa import LuaRuntime
    except Exception as e:
        print(json.dumps({"status": "runner-error", "error": "lupa import failed: %r" % (e,)}))
        return
    lua = LuaRuntime()
    setup = r"""
CALLS = {}
ctx = {}
for _, name in ipairs({"heal","harm","feed","launch","light","consume","say","spawnItem","setBlock"}) do
  ctx[name] = function(...) table.insert(CALLS, {method=name, nargs=select('#', ...), args={...}}) end
end
item = {name = %s, kind = %s, attack = %s, nutrition = %s, throwable = %s}
"""
    setup = setup % (
        json.dumps(case["item"]["name"]), json.dumps(case["item"]["kind"]),
        repr(case["item"]["attack"]), repr(case["item"]["nutrition"]),
        "true" if case["item"]["throwable"] else "false")
    guard = r"""
local count = 0
debug.sethook(function()
  count = count + 1000
  if count > 100000 then error("instruction-budget-exceeded") end
end, "", 1000)
"""
    call_wrap = r"""
local ok, err = pcall(HOOKFN, ctx, item, TARGET)
debug.sethook()
return ok, err
"""
    try:
        lua.execute(setup)
        load_fn = lua.eval("load")
        if load_fn is None:
            load_fn = lua.globals()["loadstring"]
        fn = load_fn(case["chunk"])
        if isinstance(fn, tuple):
            print(json.dumps({"status": "syntax", "error": str(fn[1]) if len(fn) > 1 else "load returned nil"}))
            return
        if fn is None:
            print(json.dumps({"status": "syntax", "error": "load returned nil"}))
            return
        # execute chunk in protected call
        res = lua.eval("function(f) local ok, e = pcall(f); return ok, e end")(fn)
        if not res[0]:
            print(json.dumps({"status": "runtime", "error": "chunk top-level: %s" % (res[1],)}))
            return
        hookfn = lua.globals()[case["hook"]]
        if hookfn is None or not hasattr(hookfn, "__call__"):
            print(json.dumps({"status": "missing-hook", "error": "global %s is %s" % (case["hook"], type(hookfn).__name__)}))
            return
        calls_total = 0
        for target_expr in ("nil", "{name='training dummy'}"):
            lua.execute(guard)
            code = call_wrap.replace("HOOKFN", "_G[" + json.dumps(case["hook"]) + "]").replace("TARGET", target_expr)
            fn2 = load_fn(code)
            res = fn2()
            # lupa returns tuple for multiple returns via eval-style call
            if isinstance(res, tuple):
                okc, errc = res[0], (res[1] if len(res) > 1 else None)
            else:
                okc, errc = res, None
            if not okc:
                print(json.dumps({"status": "runtime", "error": "call target=%s: %s" % (target_expr, errc)}))
                return
        calls = lua.globals()["CALLS"]
        n = len(calls)
        print(json.dumps({"status": "pass", "calls": n}))
    except Exception as e:
        print(json.dumps({"status": "runner-error", "error": repr(e)}))


if __name__ == "__main__":
    main()
