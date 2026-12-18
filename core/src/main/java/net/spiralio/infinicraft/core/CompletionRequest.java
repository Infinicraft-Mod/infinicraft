package net.spiralio.infinicraft.core;

/** One provider completion. jsonSchema may be null (unconstrained text). */
public record CompletionRequest(String systemPrompt, String userPrompt, String jsonSchema,
                                double temperature, int maxTokens, long seed) {
}
