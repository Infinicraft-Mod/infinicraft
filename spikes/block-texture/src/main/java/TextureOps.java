/** Texture post-processing shared with production semantics. */
public final class TextureOps {
    private TextureOps() {
    }

    /** Copy of core RgbaImage.opaqueForBlock: fills transparency over a darkened average. */
    public static byte[] opaqueForBlock(byte[] rgba) {
        if (rgba == null || rgba.length != 16 * 16 * 4) return rgba;
        long sumR = 0, sumG = 0, sumB = 0;
        int opaque = 0;
        for (int i = 0; i < rgba.length; i += 4) {
            int a = rgba[i + 3] & 0xFF;
            if (a > 0) {
                sumR += rgba[i] & 0xFF;
                sumG += rgba[i + 1] & 0xFF;
                sumB += rgba[i + 2] & 0xFF;
                opaque++;
            }
        }
        if (opaque == 0) return rgba;
        int bgR = (int) (sumR / opaque) * 3 / 4;
        int bgG = (int) (sumG / opaque) * 3 / 4;
        int bgB = (int) (sumB / opaque) * 3 / 4;
        byte[] out = rgba.clone();
        for (int i = 0; i < out.length; i += 4) {
            int a = out[i + 3] & 0xFF;
            if (a == 255) continue;
            int r = out[i] & 0xFF, g = out[i + 1] & 0xFF, b = out[i + 2] & 0xFF;
            out[i] = (byte) ((r * a + bgR * (255 - a)) / 255);
            out[i + 1] = (byte) ((g * a + bgG * (255 - a)) / 255);
            out[i + 2] = (byte) ((b * a + bgB * (255 - a)) / 255);
            out[i + 3] = (byte) 255;
        }
        return out;
    }
}
