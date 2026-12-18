package net.spiralio.infinicraft.core;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class DefinitionCodecTest {
    @Test
    void roundTripFull() {
        GeneratedDefinition def = fixture().withScript("function onUse(ctx, item, target) ctx.heal(2) end");
        GeneratedDefinition back = DefinitionCodec.decode(DefinitionCodec.encode(def));
        assertEquals(def, back);
    }

    @Test
    void roundTripNulls() {
        GeneratedDefinition def = fixture().withTexture(null);
        GeneratedDefinition back = DefinitionCodec.decode(DefinitionCodec.encode(def));
        assertEquals(def, back);
        assertNull(back.textureRgba());
        assertNull(back.script());
        assertNull(back.scriptHash());
    }

    @Test
    void canonicalHashStableAndSensitive() {
        GeneratedDefinition a = fixture();
        GeneratedDefinition sameContentOtherId = a.withId("other-id-9999");
        assertEquals(DefinitionCodec.canonicalHash(a), DefinitionCodec.canonicalHash(sameContentOtherId));
        GeneratedDefinition renamed = new GeneratedDefinition(a.id(), a.kind(), "Other Name", a.description(),
                a.inputs(), a.textureRgba(), a.color(), a.traits(), null, null, a.provenance(), 1);
        assertNotEquals(DefinitionCodec.canonicalHash(a), DefinitionCodec.canonicalHash(renamed));
    }

    @Test
    void legacyPackedConversion() {
        int[] packed = new int[RgbaImage.PIXELS];
        java.util.Arrays.fill(packed, -1);
        packed[0] = 0xFF0000;       // red, opaque
        packed[1] = 0x00FF80;       // green-ish
        byte[] rgba = RgbaImage.fromLegacyPackedInts(packed);
        assertNotNull(rgba);
        assertEquals(1024, rgba.length);
        assertEquals((byte) 255, rgba[0]);
        assertEquals((byte) 0, rgba[1]);
        assertEquals((byte) 255, rgba[3]);
        assertEquals((byte) 0, rgba[4]);
        assertEquals((byte) 255, rgba[5]);
        assertEquals((byte) 0x80, rgba[6]);
        assertEquals((byte) 255, rgba[7]);
        assertEquals((byte) 0, rgba[11]); // second pixel transparent alpha at index? pixel1 alpha is rgba[7]; pixel2 alpha rgba[11]
        assertNull(RgbaImage.fromLegacyPackedInts(new int[10]));
        assertNull(RgbaImage.fromLegacyPackedInts(null));
    }

    @Test
    void decodeRejectsBadMagic() {
        assertThrows(IllegalArgumentException.class, () -> DefinitionCodec.decode(new byte[]{1, 2, 3}));
    }

    static GeneratedDefinition fixture() {
        return new GeneratedDefinition("stone-stick-1234abcd", Kind.BLOCK, "Stone Stick", "A stone stick block.",
                List.of("stick", "stone"), RgbaImage.solid(10, 20, 30, 255), "grey",
                new Traits(true, 0.25, 0.5, 7), null, null,
                new Provenance("managed", "qwen3.5-2b", "v1", 123456789L), 1);
    }
}
