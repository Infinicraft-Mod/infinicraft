package net.spiralio.infinicraft.client;

import net.spiralio.infinicraft.core.GeneratedDefinition;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Client-side mirror of the server definition store, filled by sync payloads.
 * Pure data holder (no client-only Minecraft classes) so common networking can
 * reference it safely on dedicated servers.
 */
public final class ClientDefinitions {
    private static final ConcurrentHashMap<String, GeneratedDefinition> CACHE = new ConcurrentHashMap<>();

    private ClientDefinitions() {
    }

    public static void put(GeneratedDefinition def) {
        CACHE.put(def.id(), def);
    }

    public static void replaceAll(Collection<GeneratedDefinition> defs) {
        CACHE.clear();
        for (GeneratedDefinition def : defs) CACHE.put(def.id(), def);
    }

    public static Optional<GeneratedDefinition> get(String id) {
        return Optional.ofNullable(CACHE.get(id));
    }

    public static List<GeneratedDefinition> all() {
        return List.copyOf(CACHE.values());
    }
}
