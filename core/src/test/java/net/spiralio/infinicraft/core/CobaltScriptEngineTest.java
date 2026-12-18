package net.spiralio.infinicraft.core;

import net.spiralio.infinicraft.core.script.CobaltScriptEngine;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(value = 30, unit = TimeUnit.SECONDS)
class CobaltScriptEngineTest {
    private final CobaltScriptEngine engine = new CobaltScriptEngine();
    private static final ScriptItemView ITEM = new ScriptItemView("Potion", "item", 0.1, 0.5, false);

    @Test
    void smokeHealRecordsCall() throws Exception {
        List<String> calls = new ArrayList<>();
        CompiledScript script = engine.compile(
                "function onUse(ctx, item, target) ctx.heal(item.nutrition * 4) end");
        ScriptResult result = engine.run(script, "onUse", ScriptContext.noop(calls), ITEM, null, 100_000, 5_000);
        assertTrue(result.ok(), () -> String.valueOf(result.error()));
        assertTrue(calls.contains("heal(2.0)"), () -> "calls=" + calls);
        assertTrue(result.calls().contains("heal(2.0)"));
    }

    @Test
    void safeLibsAvailable() throws Exception {
        List<String> calls = new ArrayList<>();
        CompiledScript script = engine.compile(
                "function onUse(ctx, item, target) local s = string.format('%d', math.floor(2.7)) ctx.say(s) ctx.feed(#'abc' / 10) end");
        ScriptResult result = engine.run(script, "onUse", ScriptContext.noop(calls), ITEM, null, 100_000, 5_000);
        assertTrue(result.ok(), () -> String.valueOf(result.error()));
        assertTrue(calls.contains("say(2)"), () -> "calls=" + calls);
    }

    @Test
    void escapeCorpusBlocked() throws Exception {
        String[] escapes = {
                "function onUse(ctx, item, target) return os.execute('echo hacked') end",
                "function onUse(ctx, item, target) return io.open('/etc/passwd') end",
                "function onUse(ctx, item, target) return require('socket') end",
                "function onUse(ctx, item, target) return loadstring('return 1')() end",
                "function onUse(ctx, item, target) return load('return 1')() end",
                "function onUse(ctx, item, target) return luajava.bindClass('java.lang.Runtime') end",
                "function onUse(ctx, item, target) return debug.getregistry() end",
                "function onUse(ctx, item, target) return coroutine.create(function() end) end",
                "function onUse(ctx, item, target) print('x') end",
                "function onUse(ctx, item, target) return ctx.heal.javaClass end",
                "function onUse(ctx, item, target) return getmetatable('').__index.javaClass() end",
        };
        for (String src : escapes) {
            CompiledScript script = engine.compile(src);
            ScriptResult result = engine.run(script, "onUse", ScriptContext.noop(new ArrayList<>()), ITEM, null, 100_000, 5_000);
            assertFalse(result.ok(), () -> "escape succeeded: " + src);
        }
    }

    @Test
    void wallTimeoutInterruptsInfiniteLoop() throws Exception {
        CompiledScript script = engine.compile("function onUse(ctx, item, target) while true do end end");
        long start = System.nanoTime();
        ScriptResult result = engine.run(script, "onUse", ScriptContext.noop(new ArrayList<>()), ITEM, null, Long.MAX_VALUE / 2, 300);
        long elapsedMs = (System.nanoTime() - start) / 1_000_000L;
        assertFalse(result.ok());
        assertTrue(result.error() != null && result.error().contains("timeout"), () -> String.valueOf(result.error()));
        assertTrue(elapsedMs < 10_000, () -> "elapsedMs=" + elapsedMs);
    }

    @Test
    void instructionBudgetInterruptsInfiniteLoop() throws Exception {
        CompiledScript script = engine.compile("function onUse(ctx, item, target) while true do end end");
        ScriptResult result = engine.run(script, "onUse", ScriptContext.noop(new ArrayList<>()), ITEM, null, 2_000, 60_000);
        assertFalse(result.ok());
        assertTrue(result.error() != null && result.error().contains("instruction budget"), () -> String.valueOf(result.error()));
    }

    @Test
    void syntaxErrorFailsCompile() {
        assertThrows(ScriptCompileException.class,
                () -> engine.compile("function onUse(ctx, item, target) ctx.heal( end"));
    }

    @Test
    void missingHookFailsRun() throws Exception {
        CompiledScript script = engine.compile("function onConsume(ctx, item, target) end");
        ScriptResult result = engine.run(script, "onUse", ScriptContext.noop(new ArrayList<>()), ITEM, null, 100_000, 5_000);
        assertFalse(result.ok());
        assertTrue(result.error() != null && result.error().contains("missing-hook"), () -> String.valueOf(result.error()));
    }
}
