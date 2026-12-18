package net.spiralio.infinicraft.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RgbaImageTest {

    @Test
    void opaqueForBlockFillsTransparentBackground() {
        byte[] sprite = RgbaImage.solid(200, 40, 10, 255);
        // carve four transparent pixels (corner) keeping their RGB
        for (int i = 0; i < 4; i++) {
            sprite[i * 4 + 3] = 0;
        }
        byte[] out = RgbaImage.opaqueForBlock(sprite);
        assertEquals(RgbaImage.BYTES, out.length);
        for (int i = 3; i < out.length; i += 4) {
            assertEquals(255, out[i] & 0xFF, "pixel must be opaque at byte " + i);
        }
        // opaque pixel untouched
        int o = 10 * 4;
        assertEquals(200, out[o] & 0xFF);
        assertEquals(40, out[o + 1] & 0xFF);
        assertEquals(10, out[o + 2] & 0xFF);
        // transparent pixel got the darkened average background
        assertEquals(150, out[0] & 0xFF);
        assertEquals(30, out[1] & 0xFF);
        assertEquals(7, out[2] & 0xFF);
    }

    @Test
    void opaqueForBlockKeepsFullyTransparentAndInvalidUnchanged() {
        byte[] empty = RgbaImage.solid(0, 0, 0, 0);
        assertSame(empty, RgbaImage.opaqueForBlock(empty));
        assertNull(RgbaImage.opaqueForBlock(null));
        byte[] wrongSize = new byte[3];
        assertSame(wrongSize, RgbaImage.opaqueForBlock(wrongSize));
    }

    @Test
    void opaqueForBlockLeavesOpaqueImageEquivalent() {
        byte[] solid = RgbaImage.solid(12, 34, 56, 255);
        assertArrayEquals(solid, RgbaImage.opaqueForBlock(solid));
    }
}
