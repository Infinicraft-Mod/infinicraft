package net.spiralio.infinicraft.common.storage;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import net.spiralio.infinicraft.Infinicraft;
import net.spiralio.infinicraft.core.DefinitionCodec;
import net.spiralio.infinicraft.core.GeneratedDefinition;
import net.spiralio.infinicraft.core.RecipeKey;

import java.util.*;

/**
 * Server-authoritative per-world definition store, attached to the overworld.
 * All access should happen on the server thread; methods are synchronized as a
 * safety net for the generation worker thread handing finished definitions over.
 * Persisted form (via CODEC): Base64 DefinitionCodec bytes per definition plus
 * the recipe-key -> definition-id map.
 */
public final class InfinicraftSavedData extends SavedData {
    public static final Codec<InfinicraftSavedData> CODEC = RecordCodecBuilder.create(inst -> inst.group(
            Codec.STRING.listOf().fieldOf("defs").forGetter(d -> d.byId.values().stream()
                    .map(DefinitionCodec::encode)
                    .map(b -> Base64.getEncoder().encodeToString(b))
                    .toList()),
            Codec.unboundedMap(Codec.STRING, Codec.STRING).fieldOf("recipes")
                    .forGetter(d -> new HashMap<>(d.recipeToId))
    ).apply(inst, InfinicraftSavedData::new));

    // DataFixTypes cannot be extended by mods; the command-storage schema is
    // used as a placeholder (DFU is a no-op within one Minecraft version, and
    // DefinitionCodec carries its own version byte).
    public static final SavedDataType<InfinicraftSavedData> TYPE = new SavedDataType<>(
            Identifier.fromNamespaceAndPath(Infinicraft.MOD_ID, "definitions"),
            InfinicraftSavedData::new,
            CODEC,
            DataFixTypes.SAVED_DATA_COMMAND_STORAGE);

    private final Map<String, GeneratedDefinition> byId = new LinkedHashMap<>();
    private final Map<String, String> recipeToId = new HashMap<>();

    public InfinicraftSavedData() {
    }

    public InfinicraftSavedData(List<String> encodedDefs, Map<String, String> recipes) {
        for (String b64 : encodedDefs) {
            try {
                GeneratedDefinition def = DefinitionCodec.decode(Base64.getDecoder().decode(b64));
                byId.put(def.id(), def);
            } catch (RuntimeException e) {
                Infinicraft.LOGGER.error("Skipping corrupt stored definition: {}", e.toString());
            }
        }
        recipeToId.putAll(recipes);
    }

    public static InfinicraftSavedData get(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(TYPE);
    }

    public synchronized Optional<GeneratedDefinition> byId(String id) {
        return Optional.ofNullable(byId.get(id));
    }

    public synchronized Optional<GeneratedDefinition> byRecipe(RecipeKey key) {
        String id = recipeToId.get(key.key());
        return id == null ? Optional.empty() : Optional.ofNullable(byId.get(id));
    }

    /**
     * Store a definition, resolving id collisions deterministically:
     * identical content under an existing id returns the existing entry;
     * different content gets the first free numeric suffix.
     */
    public synchronized GeneratedDefinition put(GeneratedDefinition def) {
        String desiredId = def.id();
        GeneratedDefinition existing = byId.get(desiredId);
        GeneratedDefinition stored = def;
        if (existing != null) {
            if (DefinitionCodec.canonicalHash(existing).equals(DefinitionCodec.canonicalHash(def))) {
                stored = existing;
            } else {
                int suffix = 2;
                while (byId.containsKey(desiredId + "-" + suffix)) suffix++;
                stored = def.withId(desiredId + "-" + suffix);
            }
        }
        byId.put(stored.id(), stored);
        if (stored.inputs().size() == 2) {
            recipeToId.put(RecipeKey.of(stored.inputs().get(0), stored.inputs().get(1)).key(), stored.id());
        }
        setDirty();
        return stored;
    }

    public synchronized boolean remove(String id) {
        if (byId.remove(id) == null) return false;
        recipeToId.values().removeIf(id::equals);
        setDirty();
        return true;
    }

    public synchronized List<GeneratedDefinition> all() {
        return List.copyOf(byId.values());
    }

    public synchronized int count() {
        return byId.size();
    }
}
