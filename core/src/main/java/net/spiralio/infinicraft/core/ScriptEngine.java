package net.spiralio.infinicraft.core;

/**
 * Sandboxed Lua execution. Implementations must enforce the instruction/wall
 * budgets and expose no IO, OS, or Java-interop surface to scripts.
 */
public interface ScriptEngine {
    String id();

    CompiledScript compile(String source) throws ScriptCompileException;

    ScriptResult run(CompiledScript script, String hook, ScriptContext ctx,
                     ScriptItemView item, ScriptTargetView target,
                     long instructionBudget, long wallMillis);
}
