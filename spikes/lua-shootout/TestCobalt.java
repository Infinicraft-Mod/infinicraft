import org.squiddev.cobalt.*;
import org.squiddev.cobalt.compiler.LoadState;
import org.squiddev.cobalt.function.LibFunction;
import org.squiddev.cobalt.function.LuaFunction;
import org.squiddev.cobalt.interrupt.InterruptAction;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

public class TestCobalt {
    static int passed = 0, failed = 0;

    static void check(String name, boolean ok, String detail) {
        System.out.println((ok ? "PASS " : "FAIL ") + name + (detail == null || detail.isEmpty() ? "" : " :: " + detail));
        if (ok) passed++; else failed++;
    }

    static LuaState newState(long wallMillis, long startNanos) {
        return LuaState.builder().interruptHandler(() -> {
            if (System.nanoTime() - startNanos > wallMillis * 1_000_000L) {
                throw new LuaError("timeout");
            }
            return InterruptAction.CONTINUE;
        }).build();
    }

    static void sandbox(LuaState state) {
        LuaTable g = state.globals();
        for (String name : new String[]{"os", "io", "package", "require", "loadstring", "loadfile", "dofile", "debug", "coroutine", "print", "luajava"}) {
            g.rawset(name, org.squiddev.cobalt.Constants.NIL);
        }
    }

    static LuaTable ctxTable(List<String> calls) {
        LuaTable ctx = new LuaTable();
        ctx.rawset("heal", LibFunction.createV((s, args) -> { calls.add("heal(" + args.arg(1).toDouble() + ")"); return org.squiddev.cobalt.Constants.NONE; }));
        ctx.rawset("feed", LibFunction.createV((s, args) -> { calls.add("feed"); return org.squiddev.cobalt.Constants.NONE; }));
        ctx.rawset("say", LibFunction.createV((s, args) -> { calls.add("say(" + args.arg(1).toString() + ")"); return org.squiddev.cobalt.Constants.NONE; }));
        ctx.rawset("consume", LibFunction.createV((s, args) -> { calls.add("consume()"); return org.squiddev.cobalt.Constants.NONE; }));
        return ctx;
    }

    static LuaTable itemTable() {
        LuaTable item = new LuaTable();
        item.rawset("name", org.squiddev.cobalt.ValueFactory.valueOf("Potion"));
        item.rawset("kind", org.squiddev.cobalt.ValueFactory.valueOf("item"));
        item.rawset("attack", org.squiddev.cobalt.ValueFactory.valueOf(0.1));
        item.rawset("nutrition", org.squiddev.cobalt.ValueFactory.valueOf(0.5));
        item.rawset("throwable", org.squiddev.cobalt.ValueFactory.valueOf(false));
        return item;
    }

    static String runHook(LuaState state, String src, String hook, List<String> calls) throws Exception {
        sandbox(state);
        LuaTable globals = state.globals();
        var closure = LoadState.load(state, new ByteArrayInputStream(src.getBytes(StandardCharsets.UTF_8)), "@test", globals);
        LuaThread.runMain(state, closure);
        LuaValue fnVal = globals.rawget(hook);
        LuaFunction hookFn;
        try { hookFn = fnVal.checkFunction(); } catch (LuaError e) { return "missing-hook:" + fnVal.typeName(); }
        LuaThread.runMain(state, hookFn, org.squiddev.cobalt.ValueFactory.varargsOf(ctxTable(calls), itemTable(), org.squiddev.cobalt.Constants.NIL));
        return null;
    }

    public static void main(String[] args) throws Exception {
        // 1) default globals inventory (before sandbox nil-out)
        {
            LuaState st = newState(5000, System.nanoTime());
            LuaTable g = st.globals();
            StringBuilder sb = new StringBuilder();
            for (String n : new String[]{"os", "io", "package", "require", "print", "debug", "coroutine", "loadstring", "luajava", "string", "table", "math", "pairs", "setmetatable"}) {
                sb.append(n).append("=").append(g.rawget(n).typeName()).append(" ");
            }
            System.out.println("default globals: " + sb);
        }

        // 2) smoke: heal script calls ctx
        {
            List<String> calls = new ArrayList<>();
            LuaState st = newState(5000, System.nanoTime());
            String err = runHook(st, "function onUse(ctx, item, target) ctx.heal(item.nutrition * 4) ctx.say('hi ' .. item.name) end", "onUse", calls);
            check("smoke-heal", err == null && calls.equals(List.of("heal(2.0)", "say(hi Potion)")), "err=" + err + " calls=" + calls);
        }

        // 3) escape corpus (after sandbox nil-out)
        String[][] escapes = {
            {"os.execute", "function onUse(ctx, item, target) return os.execute('echo hacked') end"},
            {"io.open", "function onUse(ctx, item, target) return io.open('/etc/passwd') end"},
            {"require", "function onUse(ctx, item, target) return require('socket') end"},
            {"loadstring", "function onUse(ctx, item, target) return loadstring('return 1')() end"},
            {"luajava", "function onUse(ctx, item, target) return luajava.bindClass('java.lang.Runtime') end"},
            {"debug.getregistry", "function onUse(ctx, item, target) return debug.getregistry() end"},
            {"coroutine", "function onUse(ctx, item, target) return coroutine.create(function() end) end"},
            {"string-metatable", "function onUse(ctx, item, target) local mt = getmetatable('') mt.__index = nil return 1 end"},
            {"ctx-java", "function onUse(ctx, item, target) return ctx.heal.javaClass end"},
            {"print-removed", "function onUse(ctx, item, target) print('x') end"},
        };
        for (String[] esc : escapes) {
            List<String> calls = new ArrayList<>();
            LuaState st = newState(5000, System.nanoTime());
            String err;
            try {
                err = runHook(st, esc[1], "onUse", calls);
                if (err == null) err = "NO-ERROR calls=" + calls;
            } catch (LuaError e) {
                err = "LuaError: " + e.getMessage();
            } catch (Exception e) {
                err = e.getClass().getSimpleName() + ": " + e.getMessage();
            }
            check("escape-" + esc[0], err != null && !err.startsWith("NO-ERROR"), String.valueOf(err).substring(0, Math.min(90, String.valueOf(err).length())));
        }

        // 4) infinite loop watchdog timeout
        {
            long start = System.nanoTime();
            LuaState st = newState(400, start);
            Thread watchdog = new Thread(() -> {
                try {
                    for (int i = 0; i < 200; i++) { Thread.sleep(10); st.interrupt(); }
                } catch (InterruptedException ignored) { }
            });
            watchdog.setDaemon(true);
            watchdog.start();
            List<String> calls = new ArrayList<>();
            String err;
            try {
                err = runHook(st, "function onUse(ctx, item, target) while true do end end", "onUse", calls);
                if (err == null) err = "NO-ERROR";
            } catch (LuaError e) {
                err = "LuaError: " + e.getMessage();
            } catch (Exception e) {
                err = e.getClass().getSimpleName() + ": " + e.getMessage();
            }
            long elapsedMs = (System.nanoTime() - start) / 1_000_000L;
            check("timeout-infinite-loop", err.contains("timeout") && elapsedMs < 3000, "err=" + err + " elapsedMs=" + elapsedMs);
        }

        // 5) syntax error classification
        {
            LuaState st = newState(5000, System.nanoTime());
            try {
                runHook(st, "function onUse(ctx, item, target) ctx.heal( end", "onUse", new ArrayList<>());
                check("syntax-error", false, "no exception");
            } catch (Exception e) {
                check("syntax-error", true, e.getClass().getSimpleName());
            }
        }

        System.out.println("TOTAL pass=" + passed + " fail=" + failed);
        if (failed > 0) System.exit(1);
    }
}
