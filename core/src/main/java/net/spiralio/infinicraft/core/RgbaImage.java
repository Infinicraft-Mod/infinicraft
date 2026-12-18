package net.spiralio.infinicraft.core;

import java.util.Arrays;

/** Packed RGBA raster helpers. Canonical stored form: row-major RGBA bytes, 16x16. */
public final class RgbaImage {
    public static final int SIZE = 16;
    public static final int PIXELS = SIZE * SIZE;
    public static final int BYTES = PIXELS * 4;

    private RgbaImage() {
    }

    public static boolean isValid(byte[] rgba) {
        return rgba != null && rgba.length == BYTES;
    }

    public static byte[] solid(int r, int g, int b, int a) {
        byte[] out = new byte[BYTES];
        for (int i = 0; i < PIXELS; i++) {
            int o = i * 4;
            out[o] = (byte) r;
            out[o + 1] = (byte) g;
            out[o + 2] = (byte) b;
            out[o + 3] = (byte) a;
        }
        return out;
    }

    /**
     * Legacy texture conversion: 256 ints, -1 = transparent, otherwise 0xRRGGBB
     * (see legacy infinicraftServer encode_image and GeneratedItem.texture).
     * Index order is taken as stored row-major.
     */
    public static byte[] fromLegacyPackedInts(int[] packed) {
        if (packed == null || packed.length != PIXELS) {
            return null;
        }
        byte[] out = new byte[BYTES];
        for (int i = 0; i < PIXELS; i++) {
            int v = packed[i];
            int o = i * 4;
            if (v == -1) {
                out[o + 3] = 0;
            } else {
                out[o] = (byte) ((v >> 16) & 0xFF);
                out[o + 1] = (byte) ((v >> 8) & 0xFF);
                out[o + 2] = (byte) (v & 0xFF);
                out[o + 3] = (byte) 255;
            }
        }
        return out;
    }

    public static byte[] copy(byte[] rgba) {
        return rgba == null ? null : Arrays.copyOf(rgba, rgba.length);
    }

    /**
     * Flattens a cutout sprite into an opaque tile for block faces: transparent
     * pixels are composited over a background derived from the average opaque
     * color (darkened 25%). Already-opaque pixels are untouched; a fully
     * transparent image is returned unchanged.
     */
    public static byte[] opaqueForBlock(byte[] rgba) {
        if (!isValid(rgba)) {
            return rgba;
        }
        long sumR = 0;
        long sumG = 0;
        long sumB = 0;
        int opaque = 0;
        for (int i = 0; i < BYTES; i += 4) {
            int a = rgba[i + 3] & 0xFF;
            if (a > 0) {
                sumR += rgba[i] & 0xFF;
                sumG += rgba[i + 1] & 0xFF;
                sumB += rgba[i + 2] & 0xFF;
                opaque++;
            }
        }
        if (opaque == 0) {
            return rgba;
        }
        int bgR = (int) (sumR / opaque) * 3 / 4;
        int bgG = (int) (sumG / opaque) * 3 / 4;
        int bgB = (int) (sumB / opaque) * 3 / 4;
        byte[] out = Arrays.copyOf(rgba, BYTES);
        for (int i = 0; i < BYTES; i += 4) {
            int a = out[i + 3] & 0xFF;
            if (a == 255) {
                continue;
            }
            int r = out[i] & 0xFF;
            int g = out[i + 1] & 0xFF;
            int b = out[i + 2] & 0xFF;
            out[i] = (byte) ((r * a + bgR * (255 - a)) / 255);
            out[i + 1] = (byte) ((g * a + bgG * (255 - a)) / 255);
            out[i + 2] = (byte) ((b * a + bgB * (255 - a)) / 255);
            out[i + 3] = (byte) 255;
        }
        return out;
    }
}
