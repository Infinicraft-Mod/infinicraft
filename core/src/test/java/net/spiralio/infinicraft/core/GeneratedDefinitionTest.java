package net.spiralio.infinicraft.core;

import org.junit.jupiter.api.Test;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class GeneratedDefinitionTest {
    @Test
    void idIsDeterministic() {
        RecipeKey key = RecipeKey.of("Stick", "Stone");
        assertEquals(GeneratedDefinition.idFor("Stone Stick", key),
                GeneratedDefinition.idFor("Stone Stick", key));
    }

    @Test
    void idDiffersByNameAndKey() {
        RecipeKey key = RecipeKey.of("Stick", "Stone");
        assertNotEquals(GeneratedDefinition.idFor("Stone Stick", key),
                GeneratedDefinition.idFor("Stick Stone", key));
        assertNotEquals(GeneratedDefinition.idFor("Stone Stick", key),
                GeneratedDefinition.idFor("Stone Stick", RecipeKey.of("Stick", "Stick")));
    }

    @Test
    void slugRules() {
        assertEquals("stone-stick", GeneratedDefinition.slugify("Stone Stick"));
        assertEquals("hello-world", GeneratedDefinition.slugify("  Hello,   World! "));
        assertEquals("infinite", GeneratedDefinition.slugify("!!!"));
        assertTrue(GeneratedDefinition.slugify("x".repeat(80)).length() <= 40);
        assertFalse(GeneratedDefinition.slugify("hello ").endsWith("-"));
    }

    @Test
    void equalityIncludesTextureBytes() {
        GeneratedDefinition a = fixture("id-1", RgbaImage.solid(255, 0, 0, 255));
        GeneratedDefinition b = fixture("id-1", RgbaImage.solid(255, 0, 0, 255));
        GeneratedDefinition c = fixture("id-1", RgbaImage.solid(0, 255, 0, 255));
        assertEquals(a, b);
        assertEquals(a.hashCode(), b.hashCode());
        assertNotEquals(a, c);
    }

    static GeneratedDefinition fixture(String id, byte[] texture) {
        return new GeneratedDefinition(id, Kind.ITEM, "Stone Stick", "A stone stick tool.",
                List.of("stick", "stone"), texture, "grey", new Traits(true, 0.0, 0.5, 0),
                null, null, new Provenance("test", "test-1", "v1", 42L), 1);
    }
}
