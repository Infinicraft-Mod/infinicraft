package net.spiralio.infinicraft.core;

/** Provider outcome. error is non-null on failure; text is then null. Never throws. */
public record CompletionResult(String text, String modelId, long wallMs, String error) {
    public static CompletionResult ok(String text, String modelId, long wallMs) {
        return new CompletionResult(text, modelId, wallMs, null);
    }

    public static CompletionResult failure(String error, String modelId, long wallMs) {
        return new CompletionResult(null, modelId, wallMs, error);
    }
}
