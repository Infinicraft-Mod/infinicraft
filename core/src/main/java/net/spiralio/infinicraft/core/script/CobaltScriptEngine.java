package net.spiralio.infinicraft.core.script;

import net.spiralio.infinicraft.core.CompiledScript;
import net.spiralio.infinicraft.core.ScriptCompileException;
import net.spiralio.infinicraft.core.ScriptContext;
import net.spiralio.infinicraft.core.ScriptEngine;
import net.spiralio.infinicraft.core.ScriptItemView;
import net.spiralio.infinicraft.core.ScriptResult;
import net.spiralio.infinicraft.core.ScriptTargetView;
import org.squiddev.cobalt.Constants;
import org.squiddev.cobalt.LuaError;
import org.squiddev.cobalt.LuaState;
import org.squiddev.cobalt.LuaTable;
import org.squiddev.cobalt.LuaThread;
import org.squiddev.cobalt.UnwindThrowable;
import org.squiddev.cobalt.ValueFactory;
import org.squiddev.cobalt.compiler.LoadState;
import org.squiddev.cobalt.function.LibFunction;
import org.squiddev.cobalt.function.LuaClosure;
import org.squiddev.cobalt.function.LuaFunction;
import org.squiddev.cobalt.interrupt.InterruptAction;
import org.squiddev.cobalt.lib.BaseLib;
import org.squiddev.cobalt.lib.Bit32Lib;
import org.squiddev.cobalt.lib.MathLib;
import org.squiddev.cobalt.lib.StringLib;
import org.squiddev.cobalt.lib.TableLib;
import org.squiddev.cobalt.lib.Utf8Lib;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * ScriptEngine backed by vendored Cobalt (MIT, see thirdparty/cobalt/LICENSE).
 * Sandbox: bare LuaState plus safe libs (base/math/string/table/bit32/utf8);
 * dangerous globals nilled after registration; no Java interop exists in
 * Cobalt. Budgets: a watchdog thread interrupts the VM every 2 ms; the
 * interrupt handler throws on wall-timeout, and approximates the instruction
 * budget at 1000 instructions per handler invocation (documented approximation).
 * Runs are serialized on this engine instance.
 */
public final class CobaltScriptEngine implements ScriptEngine {
    private static final String[] FORBIDDEN_GLOBALS = {
            "os", "io", "package", "require", "loadstring", "loadfile", "dofile",
            "debug", "coroutine", "print", "load", "setfenv", "getfenv", "luajava"
    };

    private static final class Holder {
        final LuaState state;
        final LuaClosure closure;
        final AtomicLong invocations = new AtomicLong();
        final AtomicBoolean done = new AtomicBoolean(false);
        volatile long deadlineNanos = Long.MAX_VALUE;
        volatile long instructionBudget = Long.MAX_VALUE;

        Holder(LuaState state, LuaClosure closure) {
            this.state = state;
            this.closure = closure;
        }
    }

    @Override
    public String id() {
        return "cobalt";
    }

    @Override
    public CompiledScript compile(String source) throws ScriptCompileException {
        Holder[] holderRef = new Holder[1];
        LuaState state;
        try {
            state = LuaState.builder().interruptHandler(() -> {
                Holder h = holderRef[0];
                if (h == null) return InterruptAction.CONTINUE;
                if (System.nanoTime() > h.deadlineNanos) {
                    throw new LuaError("timeout");
                }
                if (h.invocations.incrementAndGet() * 1000L > h.instructionBudget) {
                    throw new LuaError("instruction budget exceeded");
                }
                return InterruptAction.CONTINUE;
            }).build();
            registerSafeLibs(state);
            nilForbidden(state.globals());
            LuaClosure closure = LoadState.load(state,
                    new ByteArrayInputStream(source.getBytes(StandardCharsets.UTF_8)),
                    "@definition", state.globals());
            holderRef[0] = new Holder(state, closure);
            return new CompiledScript(source, holderRef[0]);
        } catch (Exception e) {
            throw new ScriptCompileException(String.valueOf(e.getMessage()));
        }
    }

    @Override
    public synchronized ScriptResult run(CompiledScript script, String hook, ScriptContext ctx,
                                         ScriptItemView item, ScriptTargetView target,
                                         long instructionBudget, long wallMillis) {
        Holder h = (Holder) script.nativeHandle();
        List<String> calls = new ArrayList<>();
        ScriptContext recording = ScriptContext.recording(ctx, calls);
        h.invocations.set(0);
        h.instructionBudget = instructionBudget;
        h.deadlineNanos = System.nanoTime() + wallMillis * 1_000_000L;
        h.done.set(false);
        Thread watchdog = new Thread(() -> {
            while (!h.done.get()) {
                try {
                    h.state.interrupt();
                    Thread.sleep(2);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                } catch (RuntimeException ignored) {
                    // No interrupt handler races during teardown; keep watching until done.
                }
            }
        }, "infinicraft-lua-watchdog");
        watchdog.setDaemon(true);
        watchdog.start();
        try {
            LuaThread.runMain(h.state, h.closure);
            LuaFunction fn;
            try {
                fn = h.state.globals().rawget(hook).checkFunction();
            } catch (LuaError e) {
                return ScriptResult.failure("missing-hook:" + hook, calls);
            }
            LuaTable ctxTable = toCtxTable(recording);
            LuaTable itemTable = toItemTable(item);
            org.squiddev.cobalt.LuaValue targetValue = target == null
                    ? Constants.NIL
                    : targetTable(target);
            LuaThread.runMain(h.state, fn,
                    ValueFactory.varargsOf(ctxTable, itemTable, targetValue));
            return ScriptResult.ok(calls);
        } catch (LuaError e) {
            return ScriptResult.failure(String.valueOf(e.getMessage()), calls);
        } catch (Throwable e) {
            return ScriptResult.failure(e.toString(), calls);
        } finally {
            h.done.set(true);
            watchdog.interrupt();
        }
    }

    private static void registerSafeLibs(LuaState state) {
        BaseLib.add(state);
        try {
            MathLib.add(state);
            StringLib.add(state);
            TableLib.add(state);
            Bit32Lib.add(state);
            Utf8Lib.add(state);
        } catch (LuaError e) {
            throw new IllegalStateException("failed to register safe libs", e);
        }
    }

    private static void nilForbidden(LuaTable globals) {
        for (String name : FORBIDDEN_GLOBALS) {
            globals.rawset(name, Constants.NIL);
        }
    }

    private static LuaTable toCtxTable(ScriptContext ctx) {
        LuaTable table = new LuaTable();
        table.rawset("heal", LibFunction.createV((s, args) -> { ctx.heal(args.arg(1).optDouble(0)); return Constants.NONE; }));
        table.rawset("harm", LibFunction.createV((s, args) -> { ctx.harm(args.arg(1).optDouble(0)); return Constants.NONE; }));
        table.rawset("feed", LibFunction.createV((s, args) -> { ctx.feed(args.arg(1).optDouble(0)); return Constants.NONE; }));
        table.rawset("launch", LibFunction.createV((s, args) -> { ctx.launch(args.arg(1).optDouble(0)); return Constants.NONE; }));
        table.rawset("light", LibFunction.createV((s, args) -> { ctx.light(args.arg(1).optDouble(0), args.arg(2).optDouble(0)); return Constants.NONE; }));
        table.rawset("consume", LibFunction.createV((s, args) -> { ctx.consume(); return Constants.NONE; }));
        table.rawset("say", LibFunction.createV((s, args) -> { ctx.say(args.arg(1).toString()); return Constants.NONE; }));
        table.rawset("spawnItem", LibFunction.createV((s, args) -> { ctx.spawnItem(args.arg(1).toString(), (int) args.arg(2).optDouble(1)); return Constants.NONE; }));
        table.rawset("setBlock", LibFunction.createV((s, args) -> { ctx.setBlock(args.arg(1).toBoolean(), args.arg(2).toString()); return Constants.NONE; }));
        return table;
    }

    private static LuaTable toItemTable(ScriptItemView item) {
        LuaTable table = new LuaTable();
        table.rawset("name", ValueFactory.valueOf(item.name()));
        table.rawset("kind", ValueFactory.valueOf(item.kind()));
        table.rawset("attack", ValueFactory.valueOf(item.attack()));
        table.rawset("nutrition", ValueFactory.valueOf(item.nutrition()));
        table.rawset("throwable", ValueFactory.valueOf(item.throwable()));
        return table;
    }

    private static LuaTable targetTable(ScriptTargetView target) {
        LuaTable table = new LuaTable();
        table.rawset("name", ValueFactory.valueOf(target.name()));
        return table;
    }
}
