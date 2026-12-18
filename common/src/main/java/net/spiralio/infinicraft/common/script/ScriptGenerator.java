package net.spiralio.infinicraft.common.script;

import net.spiralio.infinicraft.Infinicraft;
import net.spiralio.infinicraft.core.CompletionRequest;
import net.spiralio.infinicraft.core.CompletionResult;
import net.spiralio.infinicraft.core.GeneratedDefinition;
import net.spiralio.infinicraft.core.InferenceProvider;
import net.spiralio.infinicraft.core.LuaApiSpec;
import net.spiralio.infinicraft.core.ScriptContext;
import net.spiralio.infinicraft.core.ScriptTargetView;

import java.util.ArrayList;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * LLM script generation under the Round-2 production protocol: literal
 * signature in the user prompt, deterministic validation, sandbox smoke,
 * one repair attempt with the named failure. Returns null on failure
 * (traits alone ship the definition).
 */
public final class ScriptGenerator {
    private static final String[] FORBIDDEN = {
            "os.", "io.", "require", "loadstring", "loadfile", "dofile", "debug.", "coroutine"
    };

    private ScriptGenerator() {
    }

    public static String generate(InferenceProvider provider, GeneratedDefinition def) {
        String hook = def.kind() == net.spiralio.infinicraft.core.Kind.BLOCK ? "onPlace" : "onUse";
        String baseUser = buildScriptUser(def, hook);
        String user = baseUser;
        for (int attempt = 1; attempt <= 2; attempt++) {
            CompletionRequest req = new CompletionRequest(LuaApiSpec.TEXT, user, null,
                    attempt == 1 ? 0.4 : 0.6, 400, 42L);
            CompletionResult result = provider.complete(req);
            if (result.error() != null) {
                Infinicraft.LOGGER.warn("Script provider error for {}: {}", def.id(), result.error());
                return null;
            }
            String chunk = extractLua(result.text());
            String validation = validateScriptChunk(chunk, hook, def);
            if (validation == null) {
                return chunk;
            }
            Infinicraft.LOGGER.debug("Script attempt {} invalid for {}: {}", attempt, def.id(), validation);
            user = baseUser + "\nPrevious attempt failed validation: " + validation
                    + ". Rewrite the complete Lua chunk from scratch, defining exactly: function "
                    + hook + "(ctx, item, target). Output ONLY the Lua chunk.";
        }
        return null;
    }

    static String buildScriptUser(GeneratedDefinition def, String hook) {
        var t = def.traits();
        return "Item: " + def.name() + "\nDescription: " + def.description()
                + "\nKind: " + def.kind().name().toLowerCase(Locale.ROOT)
                + "\nTraits: attack=" + (t == null ? 0 : t.attack())
                + ", nutrition=" + (t == null ? 0 : t.nutritionalValue())
                + ", throwable=" + (t != null && t.throwable())
                + "\nWrite the " + hook + " handler in Lua."
                + "\nThe function signature MUST be exactly: function " + hook + "(ctx, item, target)";
    }

    static String validateScriptChunk(String chunk, String hook, GeneratedDefinition def) {
        if (chunk == null || chunk.isBlank()) return "empty script";
        if (chunk.contains("function HOOK")) return "defines placeholder function HOOK instead of " + hook;
        if (!Pattern.compile("function\\s+" + Pattern.quote(hook) + "\\s*\\(").matcher(chunk).find()) {
            return "missing function " + hook + "(ctx, item, target)";
        }
        for (String bad : FORBIDDEN) {
            if (chunk.contains(bad)) return "forbidden token: " + bad;
        }
        try {
            var compiled = ScriptHooks.engine().compile(chunk);
            var result = ScriptHooks.engine().run(compiled, hook,
                    ScriptContext.noop(new ArrayList<String>()),
                    ScriptHooks.itemView(def), null,
                    ScriptHooks.INSTRUCTION_BUDGET, ScriptHooks.WALL_MILLIS);
            if (!result.ok()) return "smoke failed: " + result.error();
            var result2 = ScriptHooks.engine().run(compiled, hook,
                    ScriptContext.noop(new ArrayList<String>()),
                    ScriptHooks.itemView(def), new ScriptTargetView("training dummy"),
                    ScriptHooks.INSTRUCTION_BUDGET, ScriptHooks.WALL_MILLIS);
            if (!result2.ok()) return "smoke (target) failed: " + result2.error();
            return null;
        } catch (Exception e) {
            return "compile failed: " + e.getMessage();
        }
    }

    static String extractLua(String text) {
        if (text == null) return "";
        var m = Pattern.compile("```(?:lua)?\\s*(.*?)```",
                Pattern.DOTALL | Pattern.CASE_INSENSITIVE).matcher(text);
        return (m.find() ? m.group(1) : text).trim();
    }
}
