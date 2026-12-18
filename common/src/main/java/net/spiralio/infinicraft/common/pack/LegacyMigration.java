package net.spiralio.infinicraft.common.pack;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.architectury.platform.Platform;
import net.minecraft.server.level.ServerLevel;
import net.spiralio.infinicraft.Infinicraft;
import net.spiralio.infinicraft.common.storage.InfinicraftSavedData;
import net.spiralio.infinicraft.common.texture.ProceduralTextures;
import net.spiralio.infinicraft.core.*;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/**
 * One-time import of legacy infinicraft/items.json + recipes.json
 * (JSON arrays; items keyed by name, recipes map input pair -> result name).
 * Legacy texture ints: 256 entries, -1 transparent, else 0xRRGGBB.
 */
public final class LegacyMigration {
    private LegacyMigration() {
    }

    /** Returns number imported, or -1 when no legacy files exist. */
    public static int migrate(ServerLevel level) throws IOException {
        Path dir = Platform.getConfigFolder().resolve("infinicraft");
        Path itemsFile = dir.resolve("items.json");
        Path recipesFile = dir.resolve("recipes.json");
        if (Files.notExists(itemsFile) && Files.notExists(recipesFile)) {
            return -1;
        }

        Map<String, List<String>> recipeByResult = new HashMap<>();
        if (Files.exists(recipesFile)) {
            JsonArray recipes = JsonParser.parseString(Files.readString(recipesFile, StandardCharsets.UTF_8)).getAsJsonArray();
            for (JsonElement el : recipes) {
                JsonObject obj = el.getAsJsonObject();
                if (!obj.has("output") || !obj.has("input")) continue;
                String result = obj.get("output").getAsString();
                List<String> inputs = new ArrayList<>();
                for (JsonElement in : obj.getAsJsonArray("input")) inputs.add(in.getAsString());
                if (inputs.size() == 2) {
                    recipeByResult.putIfAbsent(result.toLowerCase(Locale.ROOT), inputs);
                }
            }
        }

        int imported = 0;
        if (Files.exists(itemsFile)) {
            JsonArray items = JsonParser.parseString(Files.readString(itemsFile, StandardCharsets.UTF_8)).getAsJsonArray();
            InfinicraftSavedData saved = InfinicraftSavedData.get(level);
            for (JsonElement el : items) {
                JsonObject obj = el.getAsJsonObject();
                String name = optStr(obj, "item");
                if (name == null || name.isBlank()) continue;
                String description = optStr(obj, "description");
                if (description == null || description.isBlank()) description = name;
                String colorRaw = optStr(obj, "color");
                String color = sanitizeColor(colorRaw);
                byte[] texture = null;
                if (obj.has("texture") && obj.get("texture").isJsonArray()) {
                    JsonArray arr = obj.getAsJsonArray("texture");
                    int[] packed = new int[arr.size()];
                    for (int i = 0; i < arr.size(); i++) packed[i] = arr.get(i).getAsInt();
                    texture = RgbaImage.fromLegacyPackedInts(packed);
                }
                if (!RgbaImage.isValid(texture)) {
                    texture = ProceduralTextures.generate(color, (long) name.hashCode());
                }
                List<String> inputs = recipeByResult.getOrDefault(name.toLowerCase(Locale.ROOT), List.of(name, name));
                Traits traits = new Traits(
                        optBool(obj, "throwable"),
                        optNum(obj, "nutritionalValue"),
                        optNum(obj, "attack"),
                        0);
                GeneratedDefinition def = new GeneratedDefinition(
                        GeneratedDefinition.idFor(name, RecipeKey.of(inputs.get(0), inputs.get(1))),
                        Kind.ITEM, name, description, inputs, texture, color, traits,
                        null, null,
                        new Provenance("legacy-import", "migrated", "v1", System.currentTimeMillis()),
                        1);
                List<String> errors = DefinitionValidator.validate(def, false);
                if (!errors.isEmpty()) {
                    Infinicraft.LOGGER.warn("Skipping legacy item {}: {}", name, errors);
                    continue;
                }
                saved.put(def);
                imported++;
            }
        }
        Infinicraft.LOGGER.info("Legacy migration imported {} definitions", imported);
        return imported;
    }

    private static String sanitizeColor(String raw) {
        if (raw == null) return "grey";
        String first = raw.trim().split("\\s+")[0].toLowerCase(Locale.ROOT);
        return first.matches("^[a-z]+$") ? first : "grey";
    }

    private static String optStr(JsonObject obj, String field) {
        JsonElement el = obj.get(field);
        return el != null && el.isJsonPrimitive() && el.getAsJsonPrimitive().isString() ? el.getAsString() : null;
    }

    private static boolean optBool(JsonObject obj, String field) {
        JsonElement el = obj.get(field);
        return el != null && el.isJsonPrimitive() && el.getAsJsonPrimitive().isBoolean() && el.getAsBoolean();
    }

    private static double optNum(JsonObject obj, String field) {
        JsonElement el = obj.get(field);
        return el != null && el.isJsonPrimitive() && el.getAsJsonPrimitive().isNumber() ? el.getAsDouble() : 0.0;
    }
}
