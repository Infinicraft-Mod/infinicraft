package net.spiralio.infinicraft.common.ai;

import net.spiralio.infinicraft.core.CompletionRequest;
import net.spiralio.infinicraft.core.CompletionResult;
import net.spiralio.infinicraft.core.InferenceProvider;

/** Provider used when providerMode=off. Error prefix is checked by GenerationService retry logic. */
public final class DisabledProvider implements InferenceProvider {
    @Override
    public String id() {
        return "off";
    }

    @Override
    public CompletionResult complete(CompletionRequest request) {
        return CompletionResult.failure("provider disabled by config", "off", 0L);
    }
}
