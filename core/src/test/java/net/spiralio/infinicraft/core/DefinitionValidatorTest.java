package net.spiralio.infinicraft.core;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class DefinitionValidatorTest {
    @Test
    void validFixturePasses() {
        assertTrue(DefinitionValidator.validate(withTexture(), false).isEmpty(),
                () -> String.valueOf(DefinitionValidator.validate(withTexture(), false)));
    }

    @Test
    void missingTextureAllowedOnlyPreTexture() {
        GeneratedDefinition noTex = withTexture().withTexture(null);
        assertTrue(DefinitionValidator.validate(noTex, true).isEmpty());
        assertFalse(DefinitionValidator.validate(noTex, false).isEmpty());
    }

    @Test
    void rejectsMultiWordColor() {
        GeneratedDefinition d = withColor("light grey");
        assertTrue(hasError(d, "color"));
    }

    @Test
    void rejectsOutOfRangeTraits() {
        GeneratedDefinition d = withTraits(new Traits(false, 1.5, 0.0, 0));
        assertTrue(hasError(d, "nutritionalValue"));
        d = withTraits(new Traits(false, 0.0, -0.1, 0));
        assertTrue(hasError(d, "attack"));
        d = withTraits(new Traits(false, 0.0, 0.0, 99));
        assertTrue(hasError(d, "lightLevel"));
    }

    @Test
    void rejectsBadTextureLength() {
        GeneratedDefinition d = withTexture().withTexture(new byte[10]);
        assertTrue(hasError(d, "textureRgba"));
    }

    @Test
    void rejectsScriptHashMismatch() {
        String script = "function onUse(ctx, item, target) ctx.heal(1) end";
        GeneratedDefinition good = withTexture().withScript(script);
        assertTrue(DefinitionValidator.validate(good, false).isEmpty());
        GeneratedDefinition bad = new GeneratedDefinition(good.id(), good.kind(), good.name(), good.description(),
                good.inputs(), good.textureRgba(), good.color(), good.traits(), script, "00",
                good.provenance(), good.schemaVersion());
        assertTrue(hasError(bad, "scriptHash"));
    }

    @Test
    void rejectsBlankName() {
        GeneratedDefinition d = new GeneratedDefinition("x", Kind.ITEM, " ", "desc",
                List.of("a", "b"), RgbaImage.solid(0, 0, 0, 255), "grey", Traits.NONE,
                null, null, new Provenance("t", "m", "v", 0L), 1);
        assertTrue(hasError(d, "name"));
    }

    private boolean hasError(GeneratedDefinition d, String fragment) {
        return DefinitionValidator.validate(d, true).stream().anyMatch(e -> e.contains(fragment));
    }

    private GeneratedDefinition base() {
        return new GeneratedDefinition("stone-stick-1234abcd", Kind.ITEM, "Stone Stick", "A stone stick tool.",
                List.of("stick", "stone"), null, "grey", new Traits(true, 0.0, 0.5, 0),
                null, null, new Provenance("test", "test-1", "v1", 42L), 1);
    }

    private GeneratedDefinition withTexture() {
        return base().withTexture(RgbaImage.solid(10, 20, 30, 255));
    }

    private GeneratedDefinition withColor(String color) {
        GeneratedDefinition b = base();
        return new GeneratedDefinition(b.id(), b.kind(), b.name(), b.description(), b.inputs(),
                b.textureRgba(), color, b.traits(), null, null, b.provenance(), 1);
    }

    private GeneratedDefinition withTraits(Traits traits) {
        GeneratedDefinition b = base();
        return new GeneratedDefinition(b.id(), b.kind(), b.name(), b.description(), b.inputs(),
                b.textureRgba(), b.color(), traits, null, null, b.provenance(), 1);
    }
}
