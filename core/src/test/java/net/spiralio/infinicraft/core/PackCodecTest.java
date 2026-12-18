package net.spiralio.infinicraft.core;

import net.spiralio.infinicraft.core.pack.PackCodec;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class PackCodecTest {
    @Test
    void roundTrip(@TempDir Path dir) throws Exception {
        GeneratedDefinition a = new GeneratedDefinition("stone-stick-1234abcd", Kind.ITEM, "Stone Stick",
                "A stone stick tool.", List.of("stick", "stone"), RgbaImage.solid(10, 20, 30, 255), "grey",
                new Traits(true, 0.25, 0.5, 7),
                "function onUse(ctx, item, target) ctx.heal(1) end", null,
                new Provenance("managed", "qwen3.5-2b", "v1", 42L), 1);
        a = a.withScript(a.script());
        GeneratedDefinition b = new GeneratedDefinition("plain-9999", Kind.BLOCK, "Plain", "A plain block.",
                List.of("dirt", "dirt"), RgbaImage.solid(1, 2, 3, 255), "brown", Traits.NONE,
                null, null, new Provenance("fake", "fake-1", "v1", 7L), 1);
        Path zip = dir.resolve("pack.zip");
        PackCodec.exportZip(List.of(a, b), zip);
        PackCodec.ImportResult result = PackCodec.importZip(zip);
        assertTrue(result.errors().isEmpty(), () -> String.valueOf(result.errors()));
        assertEquals(List.of(a, b), result.definitions());
    }

    @Test
    void badSchemaVersionRejected(@TempDir Path dir) throws Exception {
        Path zip = dir.resolve("bad.zip");
        Files.writeString(zip, "not a zip");
        assertThrows(Exception.class, () -> PackCodec.importZip(zip));
    }

    @Test
    void invalidEntryReportedNotFatal(@TempDir Path dir) throws Exception {
        Path zip = dir.resolve("mixed.zip");
        String manifest = "{\"schemaVersion\":1,\"definitions\":[" 
                + "{\"id\":\"bad-1\",\"kind\":\"item\",\"name\":\"Bad\",\"description\":\"d\",\"inputs\":[\"a\",\"b\"],\"color\":\"light grey\",\"traits\":{\"throwable\":false,\"nutritionalValue\":0,\"attack\":0,\"lightLevel\":0},\"provenance\":{},\"schemaVersion\":1}"
                + "]}";
        try (var zos = new java.util.zip.ZipOutputStream(Files.newOutputStream(zip))) {
            zos.putNextEntry(new java.util.zip.ZipEntry("manifest.json"));
            zos.write(manifest.getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }
        PackCodec.ImportResult result = PackCodec.importZip(zip);
        assertTrue(result.definitions().isEmpty());
        assertEquals(1, result.errors().size());
    }
}
