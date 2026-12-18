// ONNX Runtime Java helpers, from spikes/onnx-java-smoke.
package net.spiralio.infinicraft.common.texture;

import java.lang.reflect.Array;

/** Helpers for ONNX Runtime Java values. */
public final class OrtUtil {
    private OrtUtil() {}

    /** Flatten any nested float/double array tensor value to a flat float[] in row-major order. */
    public static float[] flattenFloat(Object v) {
        float[] out = new float[countLeaves(v)];
        fill(v, out, new int[]{0});
        return out;
    }

    public static int countLeaves(Object v) {
        if (v instanceof float[] f) return f.length;
        if (v instanceof double[] d) return d.length;
        int len = Array.getLength(v);
        int total = 0;
        for (int i = 0; i < len; i++) total += countLeaves(Array.get(v, i));
        return total;
    }

    private static void fill(Object v, float[] out, int[] pos) {
        if (v instanceof float[] f) { System.arraycopy(f, 0, out, pos[0], f.length); pos[0] += f.length; return; }
        if (v instanceof double[] d) { for (double x : d) out[pos[0]++] = (float) x; return; }
        int len = Array.getLength(v);
        for (int i = 0; i < len; i++) fill(Array.get(v, i), out, pos);
    }
}
