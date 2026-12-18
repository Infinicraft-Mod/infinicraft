package net.spiralio.infinicraft.common.script;

import net.spiralio.infinicraft.Infinicraft;
import net.spiralio.infinicraft.core.CompiledScript;
import net.spiralio.infinicraft.core.GeneratedDefinition;
import net.spiralio.infinicraft.core.ScriptCompileException;
import net.spiralio.infinicraft.core.ScriptContext;
import net.spiralio.infinicraft.core.ScriptEngine;
import net.spiralio.infinicraft.core.ScriptItemView;
import net.spiralio.infinicraft.core.ScriptResult;
import net.spiralio.infinicraft.core.ScriptTargetView;
import net.spiralio.infinicraft.core.script.CobaltScriptEngine;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Shared Cobalt engine + compiled-script cache + hook runner for gameplay. */
public final class ScriptHooks {
    public static final long INSTRUCTION_BUDGET = 100_000L;
    public static final long WALL_MILLIS = 250L;

    private static final CobaltScriptEngine ENGINE = new CobaltScriptEngine();
    private static final Map<String, CompiledScript> CACHE = new ConcurrentHashMap<>();

    private ScriptHooks() {
    }

    public static ScriptEngine engine() {
        return ENGINE;
    }

    public static ScriptItemView itemView(GeneratedDefinition def) {
        return new ScriptItemView(
                def.name(),
                def.kind() == net.spiralio.infinicraft.core.Kind.BLOCK ? "block" : "item",
                def.traits() == null ? 0.0 : def.traits().attack(),
                def.traits() == null ? 0.0 : def.traits().nutritionalValue(),
                def.traits() != null && def.traits().throwable());
    }

    /** Returns null when the definition has no (valid) script; never throws. */
    public static ScriptResult runHook(GeneratedDefinition def, String hook, ScriptContext ctx, ScriptTargetView target) {
        if (def.script() == null || def.script().isBlank()) return null;
        String expectedHash = GeneratedDefinition.sha256Hex(def.script().getBytes(StandardCharsets.UTF_8));
        if (!expectedHash.equals(def.scriptHash())) {
            Infinicraft.LOGGER.warn("Script hash mismatch for {}; skipping script", def.id());
            return null;
        }
        CompiledScript compiled;
        try {
            compiled = CACHE.computeIfAbsent(def.id() + "|" + def.scriptHash(), key -> {
                try {
                    return ENGINE.compile(def.script());
                } catch (ScriptCompileException e) {
                    throw new IllegalStateException(e.getMessage(), e);
                }
            });
        } catch (RuntimeException e) {
            Infinicraft.LOGGER.warn("Script compile failed for {}: {}", def.id(), e.toString());
            return null;
        }
        ScriptResult result = ENGINE.run(compiled, hook, ctx, itemView(def), target, INSTRUCTION_BUDGET, WALL_MILLIS);
        if (!result.ok()) {
            Infinicraft.LOGGER.debug("Script {} for {} failed: {}", hook, def.id(), result.error());
        }
        return result;
    }
}
