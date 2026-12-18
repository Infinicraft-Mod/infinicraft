package net.spiralio.infinicraft.common.texture;

import net.spiralio.infinicraft.core.RgbaImage;

import java.util.Locale;
import java.util.Map;

/**
 * Deterministic placeholder textures derived from the color word. Always
 * succeeds; used as the universal fallback when a real provider is absent
 * or fails. Pattern: base fill, darker 2px frame, light top band, dark bottom row.
 */
public final class ProceduralTextures {
    private static final Map<String, int[]> COLORS = Map.ofEntries(
            Map.entry("red", new int[]{200, 40, 40}),
            Map.entry("blue", new int[]{40, 80, 200}),
            Map.entry("green", new int[]{40, 160, 60}),
            Map.entry("grey", new int[]{140, 140, 140}),
            Map.entry("gray", new int[]{140, 140, 140}),
            Map.entry("brown", new int[]{120, 80, 40}),
            Map.entry("cyan", new int[]{60, 190, 190}),
            Map.entry("gold", new int[]{220, 180, 40}),
            Map.entry("yellow", new int[]{220, 180, 40}),
            Map.entry("white", new int[]{235, 235, 235}),
            Map.entry("black", new int[]{30, 30, 30}),
            Map.entry("purple", new int[]{130, 60, 180}),
            Map.entry("orange", new int[]{230, 130, 40}),
            Map.entry("pink", new int[]{240, 150, 180}),
            Map.entry("lime", new int[]{150, 220, 80}),
            Map.entry("magenta", new int[]{200, 60, 170}),
            Map.entry("silver", new int[]{180, 180, 190}),
            Map.entry("tan", new int[]{200, 170, 120}));

    private ProceduralTextures() {
    }

    public static byte[] generate(String colorWord, long seed) {
        int[] rgb = COLORS.getOrDefault(colorWord == null ? "" : colorWord.toLowerCase(Locale.ROOT),
                new int[]{140, 140, 140});
        byte[] out = RgbaImage.solid(rgb[0], rgb[1], rgb[2], 255);
        for (int y = 0; y < 16; y++) {
            for (int x = 0; x < 16; x++) {
                double factor = 1.0;
                if (x < 2 || x >= 14 || y < 2 || y >= 14) factor = 0.7;
                else if (y == 2) factor = 1.15;
                else if (y == 13) factor = 0.8;
                int o = (y * 16 + x) * 4;
                out[o] = (byte) clamp(rgb[0] * factor);
                out[o + 1] = (byte) clamp(rgb[1] * factor);
                out[o + 2] = (byte) clamp(rgb[2] * factor);
            }
        }
        return out;
    }

    private static int clamp(double v) {
        return Math.max(0, Math.min(255, (int) Math.round(v)));
    }
}
