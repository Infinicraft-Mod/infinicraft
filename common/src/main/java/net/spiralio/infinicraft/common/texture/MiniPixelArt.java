// Ported from AnticPan/mini-pixel-art reference implementation (MIT). See spikes/onnx-java-smoke.
package net.spiralio.infinicraft.common.texture;

import ai.onnxruntime.*;
import java.io.*;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.regex.*;

/**
 * Port of mini_pixel_art_onnx.py (AnticPan/mini-pixel-art): flow-matching DiT, pixel-space.
 * ONNX inputs: z [B,4,16,16] float32, t [B] float32 (1=noise, 0=clean), cap_ids [B,12] int64.
 * Output: predicted clean image x [B,4,16,16] in [-1,1].
 */
public final class MiniPixelArt implements AutoCloseable {
    static final int PAD = 0, UNK = 1, NULL = 2, TEXT_LEN = 12, N = 4 * 16 * 16;

    public static final class Result {
        public final byte[] rgba;
        public final List<String> oov;
        Result(byte[] rgba, List<String> oov) { this.rgba = rgba; this.oov = oov; }
    }

    private final OrtSession session;
    private final Map<String, Integer> vocab = new HashMap<>();
    private final int[][] paletteBytes; // [4097][3], index 0 = transparent entry
    private final float[] palNorm;      // palette[1:] as (b/127.5-1), flattened [4096*3]
    private final float[] palNormSq;    // per-entry sum of squares
    private final int steps;
    private final float cfg, cfgAlpha, tStop;

    public MiniPixelArt(Path miniRoot, String variant) throws Exception {
        String vocabJson = Files.readString(miniRoot.resolve("vocab.json"), StandardCharsets.UTF_8);
        Matcher m = Pattern.compile("\"([^\"]+)\"\\s*:\\s*(\\d+)").matcher(vocabJson);
        while (m.find()) vocab.put(m.group(1), Integer.parseInt(m.group(2)));

        byte[] pal = Files.readAllBytes(miniRoot.resolve("palette.bin"));
        int count = pal.length / 3;
        paletteBytes = new int[count][3];
        for (int i = 0; i < count; i++)
            for (int c = 0; c < 3; c++) paletteBytes[i][c] = pal[i * 3 + c] & 0xFF;
        int palEntries = count - 1;
        palNorm = new float[palEntries * 3];
        palNormSq = new float[palEntries];
        for (int i = 0; i < palEntries; i++) {
            float s = 0;
            for (int c = 0; c < 3; c++) {
                float v = paletteBytes[i + 1][c] / 127.5f - 1.0f;
                palNorm[i * 3 + c] = v;
                s += v * v;
            }
            palNormSq[i] = s;
        }

        String cfgJson = Files.readString(miniRoot.resolve(variant).resolve("config.json"), StandardCharsets.UTF_8);
        steps = (int) num(cfgJson, "steps");
        cfg = (float) num(cfgJson, "cfg");
        cfgAlpha = (float) num(cfgJson, "cfg_alpha");
        tStop = (float) num(cfgJson, "t_stop");

        OrtEnvironment env = OrtEnvironment.getEnvironment();
        OrtSession.SessionOptions opts = new OrtSession.SessionOptions();
        session = env.createSession(miniRoot.resolve(variant).resolve("model.onnx").toString(), opts);
    }

    private static double num(String json, String key) {
        Matcher m = Pattern.compile("\"" + key + "\"\\s*:\\s*([0-9.eE+-]+)").matcher(json);
        if (!m.find()) throw new IllegalStateException("missing " + key + " in config");
        return Double.parseDouble(m.group(1));
    }

    @Override public void close() throws Exception { session.close(); }

    public List<String> oovWords(String caption) {
        List<String> out = new ArrayList<>();
        Matcher m = Pattern.compile("[a-z0-9]+(?:[-'][a-z0-9]+)*").matcher(caption.toLowerCase(Locale.ROOT));
        while (m.find()) if (!vocab.containsKey(m.group())) out.add(m.group());
        return out;
    }

    /** Generate one 16x16 RGBA image (packed bytes, row-major). */
    public Result sample(String caption, long seed) throws Exception {
        long[] ids = new long[TEXT_LEN];
        Arrays.fill(ids, PAD);
        Matcher m = Pattern.compile("[a-z0-9]+(?:[-'][a-z0-9]+)*").matcher(caption.toLowerCase(Locale.ROOT));
        int pos = 0;
        while (m.find() && pos < TEXT_LEN) ids[pos++] = vocab.getOrDefault(m.group(), UNK);
        long[] nullIds = new long[TEXT_LEN];
        nullIds[0] = NULL;

        Random rnd = new Random(seed);
        float[] z = new float[N];
        for (int i = 0; i < N; i++) z[i] = (float) rnd.nextGaussian();

        float[] ts = new float[steps + 1];
        for (int i = 0; i < steps; i++) ts[i] = steps > 1 ? (float) (1.0 + (tStop - 1.0) * i / (steps - 1)) : 1.0f;
        ts[steps] = 0.0f;

        for (int k = 0; k < steps; k++) {
            float t = ts[k], tNext = ts[k + 1];
            float[] xc = predict(z, t, ids, nullIds, true);
            float[] xu = predict(z, t, ids, nullIds, false);
            float r = t == 0 ? 0 : tNext / t;
            for (int i = 0; i < N; i++) {
                int ch = i / 256;
                float scale = ch == 3 ? cfgAlpha : cfg;
                float x0 = xu[i] + scale * (xc[i] - xu[i]);
                z[i] = r * z[i] + (1 - r) * x0;
            }
        }
        return new Result(snap(z), oovWords(caption));
    }

    private float[] predict(float[] z, float t, long[] ids, long[] nullIds, boolean cond) throws Exception {
        OrtEnvironment env = OrtEnvironment.getEnvironment();
        try (OnnxTensor zT = OnnxTensor.createTensor(env, FloatBuffer.wrap(z), new long[]{1, 4, 16, 16});
             OnnxTensor tT = OnnxTensor.createTensor(env, FloatBuffer.wrap(new float[]{t}), new long[]{1});
             OnnxTensor idsT = OnnxTensor.createTensor(env, LongBuffer.wrap(cond ? ids : nullIds), new long[]{1, TEXT_LEN})) {
            Map<String, OnnxTensor> in = new HashMap<>();
            in.put("z", zT); in.put("t", tT); in.put("cap_ids", idsT);
            try (OrtSession.Result res = session.run(in)) {
                return OrtUtil.flattenFloat(res.get(0).getValue());
            }
        }
    }

    private byte[] snap(float[] x) {
        byte[] rgba = new byte[16 * 16 * 4];
        int palEntries = palNormSq.length;
        for (int p = 0; p < 256; p++) {
            float r = x[p], g = x[256 + p], b = x[512 + p], a = x[768 + p];
            int token = 0;
            if (a >= 0) {
                float cc = r * r + g * g + b * b;
                int best = 0;
                float bestD = Float.POSITIVE_INFINITY;
                for (int i = 0; i < palEntries; i++) {
                    float pr = palNorm[i * 3], pg = palNorm[i * 3 + 1], pb = palNorm[i * 3 + 2];
                    float d = cc - 2.0f * (r * pr + g * pg + b * pb) + palNormSq[i];
                    if (d < bestD) { bestD = d; best = i; }
                }
                token = best + 1;
            }
            int o = p * 4;
            rgba[o] = (byte) paletteBytes[token][0];
            rgba[o + 1] = (byte) paletteBytes[token][1];
            rgba[o + 2] = (byte) paletteBytes[token][2];
            rgba[o + 3] = (byte) (token == 0 ? 0 : 255);
        }
        return rgba;
    }
}
