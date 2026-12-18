package net.spiralio.infinicraft.core;

import java.util.List;

/** Outcome of one hook invocation. error is non-null when ok is false. */
public record ScriptResult(boolean ok, String error, List<String> calls) {
    public ScriptResult {
        calls = calls == null ? List.of() : List.copyOf(calls);
    }

    public static ScriptResult ok(List<String> calls) {
        return new ScriptResult(true, null, calls);
    }

    public static ScriptResult failure(String error, List<String> calls) {
        return new ScriptResult(false, error, calls);
    }
}
