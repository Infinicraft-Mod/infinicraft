package net.spiralio.infinicraft.core;

public record Provenance(String providerId, String modelId, String promptVersion, long createdEpochMs) {
}
