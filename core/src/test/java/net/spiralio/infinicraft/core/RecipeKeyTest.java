package net.spiralio.infinicraft.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RecipeKeyTest {
    @Test
    void orderingIsCanonical() {
        assertEquals(RecipeKey.of("Stick", "Stone"), RecipeKey.of("Stone", "Stick"));
        assertEquals("stick+stone", RecipeKey.of("Stone", "Stick").key());
    }

    @Test
    void caseAndWhitespaceAreNormalized() {
        assertEquals(RecipeKey.of("stick", "stone"), RecipeKey.of("  STICK ", "Stone\t"));
    }

    @Test
    void distinctPairsDiffer() {
        org.junit.jupiter.api.Assertions.assertNotEquals(
                RecipeKey.of("stick", "stone"), RecipeKey.of("stick", "stick"));
    }
}
