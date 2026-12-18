package net.spiralio.infinicraft.core.pack;

import com.google.gson.*;
import net.spiralio.infinicraft.core.DefinitionValidator;
import net.spiralio.infinicraft.core.GeneratedDefinition;
import net.spiralio.infinicraft.core.Kind;
import net.spiralio.infinicraft.core.Provenance;
import net.spiralio.infinicraft.core.Traits;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * Definition pack format: a zip containing manifest.json with every
 * definition (textureRgba as Base64). Import validates each entry and
 * reports per-entry errors instead of failing the whole pack.
 */
public final class PackCodec {
    public static final int SCHEMA_VERSION = 1;

    public record ImportResult(List<GeneratedDefinition> definitions, List<String> errors) {
    }

    private PackCodec() {
    }

    public static void exportZip(List<GeneratedDefinition> defs, Path zipFile) throws IOException {
        JsonObject manifest = new JsonObject();
        manifest.addProperty("schemaVersion", SCHEMA_VERSION);
        manifest.addProperty("exportedAtEpochMs", System.currentTimeMillis());
        JsonArray array = new JsonArray();
        for (GeneratedDefinition def : defs) {
            array.add(toJson(def));
        }
        manifest.add("definitions", array);
        if (zipFile.getParent() != null) Files.createDirectories(zipFile.getParent());
        try (ZipOutputStream zos = new ZipOutputStream(new BufferedOutputStream(Files.newOutputStream(zipFile)))) {
            zos.putNextEntry(new ZipEntry("manifest.json"));
            zos.write(new GsonBuilder().setPrettyPrinting().create().toJson(manifest).getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }
    }

    public static ImportResult importZip(Path zipFile) throws IOException {
        String manifestText = null;
        try (ZipInputStream zis = new ZipInputStream(new BufferedInputStream(Files.newInputStream(zipFile)))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                if (entry.getName().equals("manifest.json")) {
                    manifestText = new String(zis.readAllBytes(), StandardCharsets.UTF_8);
                    break;
                }
            }
        }
        if (manifestText == null) {
            throw new IOException("no manifest.json in pack " + zipFile);
        }
        JsonObject manifest = JsonParser.parseString(manifestText).getAsJsonObject();
        int version = manifest.has("schemaVersion") ? manifest.get("schemaVersion").getAsInt() : 0;
        if (version != SCHEMA_VERSION) {
            throw new IOException("unsupported pack schemaVersion " + version);
        }
        List<GeneratedDefinition> defs = new ArrayList<>();
        List<String> errors = new ArrayList<>();
        JsonArray array = manifest.has("definitions") && manifest.get("definitions").isJsonArray()
                ? manifest.getAsJsonArray("definitions") : new JsonArray();
        for (JsonElement el : array) {
            try {
                GeneratedDefinition def = fromJson(el.getAsJsonObject());
                List<String> validation = DefinitionValidator.validate(def, false);
                if (!validation.isEmpty()) {
                    errors.add(def.id() + ": " + String.join("; ", validation));
                    continue;
                }
                defs.add(def);
            } catch (RuntimeException e) {
                errors.add("entry: " + e.getMessage());
            }
        }
        return new ImportResult(defs, errors);
    }

    private static JsonObject toJson(GeneratedDefinition def) {
        JsonObject obj = new JsonObject();
        obj.addProperty("id", def.id());
        obj.addProperty("kind", def.kind().name().toLowerCase(Locale.ROOT));
        obj.addProperty("name", def.name());
        obj.addProperty("description", def.description());
        JsonArray inputs = new JsonArray();
        for (String input : def.inputs()) inputs.add(input);
        obj.add("inputs", inputs);
        obj.addProperty("textureRgba", def.textureRgba() == null ? null
                : Base64.getEncoder().encodeToString(def.textureRgba()));
        obj.addProperty("color", def.color());
        JsonObject traits = new JsonObject();
        Traits t = def.traits() == null ? Traits.NONE : def.traits();
        traits.addProperty("throwable", t.throwable());
        traits.addProperty("nutritionalValue", t.nutritionalValue());
        traits.addProperty("attack", t.attack());
        traits.addProperty("lightLevel", t.lightLevel());
        obj.add("traits", traits);
        obj.addProperty("script", def.script());
        obj.addProperty("scriptHash", def.scriptHash());
        JsonObject prov = new JsonObject();
        Provenance p = def.provenance();
        prov.addProperty("providerId", p == null ? "" : p.providerId());
        prov.addProperty("modelId", p == null ? "" : p.modelId());
        prov.addProperty("promptVersion", p == null ? "" : p.promptVersion());
        prov.addProperty("createdEpochMs", p == null ? 0L : p.createdEpochMs());
        obj.add("provenance", prov);
        obj.addProperty("schemaVersion", def.schemaVersion());
        return obj;
    }

    private static GeneratedDefinition fromJson(JsonObject obj) {
        String id = str(obj, "id");
        Kind kind = Kind.valueOf(str(obj, "kind").toUpperCase(Locale.ROOT));
        String name = str(obj, "name");
        String description = str(obj, "description");
        List<String> inputs = new ArrayList<>();
        if (obj.has("inputs") && obj.get("inputs").isJsonArray()) {
            for (JsonElement el : obj.getAsJsonArray("inputs")) inputs.add(el.getAsString());
        }
        byte[] texture = null;
        if (obj.has("textureRgba") && !obj.get("textureRgba").isJsonNull()) {
            texture = Base64.getDecoder().decode(obj.get("textureRgba").getAsString());
        }
        String color = str(obj, "color");
        JsonObject traitsObj = obj.has("traits") && obj.get("traits").isJsonObject()
                ? obj.getAsJsonObject("traits") : new JsonObject();
        Traits traits = new Traits(
                bool(traitsObj, "throwable"),
                num(traitsObj, "nutritionalValue"),
                num(traitsObj, "attack"),
                (int) num(traitsObj, "lightLevel"));
        String script = obj.has("script") && !obj.get("script").isJsonNull() ? str(obj, "script") : null;
        String scriptHash = obj.has("scriptHash") && !obj.get("scriptHash").isJsonNull() ? str(obj, "scriptHash") : null;
        JsonObject provObj = obj.has("provenance") && obj.get("provenance").isJsonObject()
                ? obj.getAsJsonObject("provenance") : new JsonObject();
        Provenance provenance = new Provenance(
                str(provObj, "providerId"), str(provObj, "modelId"), str(provObj, "promptVersion"),
                provObj.has("createdEpochMs") ? provObj.get("createdEpochMs").getAsLong() : 0L);
        int schemaVersion = obj.has("schemaVersion") ? obj.get("schemaVersion").getAsInt() : 1;
        return new GeneratedDefinition(id, kind, name, description, inputs, texture, color,
                traits, script, scriptHash, provenance, schemaVersion);
    }

    private static String str(JsonObject obj, String field) {
        JsonElement el = obj.get(field);
        if (el == null || !el.isJsonPrimitive() || !el.getAsJsonPrimitive().isString()) {
            throw new IllegalArgumentException("missing/invalid string field: " + field);
        }
        return el.getAsString();
    }

    private static boolean bool(JsonObject obj, String field) {
        JsonElement el = obj.get(field);
        return el != null && el.isJsonPrimitive() && el.getAsJsonPrimitive().isBoolean() && el.getAsBoolean();
    }

    private static double num(JsonObject obj, String field) {
        JsonElement el = obj.get(field);
        return el != null && el.isJsonPrimitive() && el.getAsJsonPrimitive().isNumber() ? el.getAsDouble() : 0.0;
    }
}
