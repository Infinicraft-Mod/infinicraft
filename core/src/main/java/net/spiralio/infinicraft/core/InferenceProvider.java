package net.spiralio.infinicraft.core;

/** Text inference backend (managed llama.cpp, remote API, or fake for dev/tests). */
public interface InferenceProvider {
    String id();

    CompletionResult complete(CompletionRequest request);
}
