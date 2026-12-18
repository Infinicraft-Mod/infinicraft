// Ported from harryfrz/pixy reference implementation (MIT). See spikes/onnx-java-smoke.
package net.spiralio.infinicraft.common.texture;

import ai.onnxruntime.*;
import java.nio.*;
import java.nio.file.*;
import java.util.*;

/**
 * Port of pixy pytorch/sample.py (masked discrete diffusion, palette-pointer head) onto ONNX graphs.
 * Verified IO (via --only dump): text graph INT64 in [B,32] -> FLOAT out [B,33,512];
 * sprite graph all FLOAT except pix INT32 [B,256] -> logits FLOAT [B,256,33]. fp16 is internal only.
 */
public final class Pixy implements AutoCloseable {
    public static final class Result {
        public final byte[] rgba;
        public final long tokenizeMs;
        Result(byte[] rgba, long tokenizeMs) { this.rgba = rgba; this.tokenizeMs = tokenizeMs; }
    }

    private static final int MASK = -1;
    private static final int N_PIX = 256;
    private static final int STEPS = 12;
    private static final float CFG = 3.0f;
    private static final double CHOICE_NOISE = 2.0;

    private final OrtSession textSession;
    private final OrtSession spriteSession;
    private final ClipTokenizer tokenizer;
    private final OrtEnvironment env = OrtEnvironment.getEnvironment();

    public Pixy(Path pixyRoot) throws Exception {
        OrtSession.SessionOptions opts = new OrtSession.SessionOptions();
        textSession = env.createSession(pixyRoot.resolve("text_fp16.onnx").toString(), opts);
        spriteSession = env.createSession(pixyRoot.resolve("sprite_fp16.onnx").toString(), opts);
        tokenizer = new ClipTokenizer(pixyRoot.resolve("tokenizer.json"));
    }

    @Override public void close() throws Exception { textSession.close(); spriteSession.close(); }

    public String debugTokenize(String prompt) {
        ClipTokenizer.Encoded e = tokenizer.encode(prompt);
        return "ids=" + Arrays.toString(e.inputIds) + " decoded=[" + tokenizer.decode(e.inputIds) + "]";
    }

    public String ioDump() throws OrtException {
        StringBuilder sb = new StringBuilder();
        dump(sb, "text_fp16", textSession);
        dump(sb, "sprite_fp16", spriteSession);
        return sb.toString();
    }

    private static void dump(StringBuilder sb, String label, OrtSession s) throws OrtException {
        sb.append(label).append(" INPUTS:\n");
        for (Map.Entry<String, NodeInfo> e : s.getInputInfo().entrySet()) {
            if (e.getValue().getInfo() instanceof TensorInfo ti)
                sb.append("  ").append(e.getKey()).append(" type=").append(ti.type).append(" shape=").append(Arrays.toString(ti.getShape())).append("\n");
            else sb.append("  ").append(e.getKey()).append(" non-tensor ").append(e.getValue().getInfo().getClass()).append("\n");
        }
        sb.append(label).append(" OUTPUTS:\n");
        for (Map.Entry<String, NodeInfo> e : s.getOutputInfo().entrySet()) {
            if (e.getValue().getInfo() instanceof TensorInfo ti)
                sb.append("  ").append(e.getKey()).append(" type=").append(ti.type).append(" shape=").append(Arrays.toString(ti.getShape())).append("\n");
            else sb.append("  ").append(e.getKey()).append(" non-tensor ").append(e.getValue().getInfo().getClass()).append("\n");
        }
    }

    public Result sample(String prompt, int[][] paletteRgb, long seed) throws Exception {
        if (paletteRgb.length < 1 || paletteRgb.length > 32)
            throw new IllegalArgumentException("palette needs 1..32 colours, got " + paletteRgb.length);
        long tokStart = System.nanoTime();
        ClipTokenizer.Encoded enc = tokenizer.encode(prompt);
        long tokenizeMs = (System.nanoTime() - tokStart) / 1_000_000;

        float[] features;
        try (OnnxTensor idsT = OnnxTensor.createTensor(env, LongBuffer.wrap(enc.inputIds), new long[]{1, 32});
             OnnxTensor maskT = OnnxTensor.createTensor(env, LongBuffer.wrap(enc.attentionMask), new long[]{1, 32})) {
            Map<String, OnnxTensor> in = new HashMap<>();
            in.put("input_ids", idsT); in.put("attention_mask", maskT);
            try (OrtSession.Result res = textSession.run(in)) {
                features = OrtUtil.flattenFloat(res.get(0).getValue());
            }
        }
        // text_mask = concat([1], attention_mask) -> [33]
        float[] textMask = new float[33];
        textMask[0] = 1.0f;
        for (int i = 0; i < 32; i++) textMask[i + 1] = enc.attentionMask[i];

        float[] palLab = new float[32 * 3];
        float[] palValid = new float[32];
        for (int i = 0; i < paletteRgb.length; i++) {
            float[] lab = srgbToOklab(paletteRgb[i][0] / 255.0, paletteRgb[i][1] / 255.0, paletteRgb[i][2] / 255.0);
            System.arraycopy(lab, 0, palLab, i * 3, 3);
            palValid[i] = 1.0f;
        }

        int[] pix = new int[N_PIX];
        Arrays.fill(pix, MASK);
        Random rnd = new Random(seed);
        for (int s = 0; s < STEPS; s++) {
            boolean[] masked = new boolean[N_PIX];
            int maskedCount = 0;
            for (int i = 0; i < N_PIX; i++) { masked[i] = pix[i] == MASK; if (masked[i]) maskedCount++; }
            if (maskedCount == 0) break;
            float[] logits = runSprite(features, textMask, palLab, palValid, pix);
            int nKeep = (int) Math.floor(maskedCount * Math.cos(0.5 * Math.PI * (s + 1) / STEPS));
            if (s == STEPS - 1) nKeep = 0;
            double anneal = CHOICE_NOISE * (1.0 - (s + 1) / (double) STEPS);
            int[] chosen = new int[N_PIX];
            double[] conf = new double[N_PIX];
            float[] combined = new float[33];
            for (int p = 0; p < N_PIX; p++) {
                double max = Double.NEGATIVE_INFINITY;
                for (int j = 0; j < 33; j++) {
                    float c = logits[p * 33 + j];
                    float u = logits[(N_PIX + p) * 33 + j];
                    combined[j] = u + CFG * (c - u);
                    if (combined[j] > max) max = combined[j];
                }
                double sum = 0;
                for (int j = 0; j < 33; j++) sum += Math.exp(combined[j] - max);
                double logSum = max + Math.log(sum);
                int best = 0;
                double bestScore = Double.NEGATIVE_INFINITY;
                double[] logp = new double[33];
                for (int j = 0; j < 33; j++) {
                    logp[j] = combined[j] - logSum;
                    double score = logp[j] + gumbel(rnd);
                    if (score > bestScore) { bestScore = score; best = j; }
                }
                chosen[p] = best;
                double cf = logp[best];
                if (anneal > 0) cf += anneal * gumbel(rnd);
                conf[p] = masked[p] ? cf : Double.POSITIVE_INFINITY;
            }
            // rank = argsort(argsort(conf)) ascending; ties broken by index (documented divergence).
            Integer[] order = new Integer[N_PIX];
            for (int i = 0; i < N_PIX; i++) order[i] = i;
            final double[] confFinal = conf;
            Arrays.sort(order, (a, b) -> {
                int cmp = Double.compare(confFinal[a], confFinal[b]);
                return cmp != 0 ? cmp : Integer.compare(a, b);
            });
            int[] rank = new int[N_PIX];
            for (int i = 0; i < N_PIX; i++) rank[order[i]] = i;
            for (int p = 0; p < N_PIX; p++) {
                if (masked[p]) pix[p] = rank[p] < nKeep ? MASK : chosen[p];
            }
        }

        byte[] rgba = new byte[N_PIX * 4];
        for (int p = 0; p < N_PIX; p++) {
            int o = p * 4;
            int tok = pix[p];
            if (tok <= 0) { rgba[o + 3] = 0; }
            else {
                rgba[o] = (byte) paletteRgb[tok - 1][0];
                rgba[o + 1] = (byte) paletteRgb[tok - 1][1];
                rgba[o + 2] = (byte) paletteRgb[tok - 1][2];
                rgba[o + 3] = (byte) 255;
            }
        }
        return new Result(rgba, tokenizeMs);
    }

    private float[] runSprite(float[] features, float[] textMask, float[] palLab, float[] palValid, int[] pix) throws Exception {
        int B2 = 2;
        float[] textIn = new float[B2 * features.length];
        System.arraycopy(features, 0, textIn, 0, features.length);
        System.arraycopy(features, 0, textIn, features.length, features.length);
        float[] textMaskIn = new float[B2 * 33];
        System.arraycopy(textMask, 0, textMaskIn, 0, 33);
        System.arraycopy(textMask, 0, textMaskIn, 33, 33);
        float[] palLabIn = new float[B2 * 32 * 3];
        System.arraycopy(palLab, 0, palLabIn, 0, palLab.length);
        System.arraycopy(palLab, 0, palLabIn, palLab.length, palLab.length);
        float[] palValidIn = new float[B2 * 32];
        System.arraycopy(palValid, 0, palValidIn, 0, 32);
        System.arraycopy(palValid, 0, palValidIn, 32, 32);
        int[] pixIn = new int[B2 * N_PIX];
        System.arraycopy(pix, 0, pixIn, 0, N_PIX);
        System.arraycopy(pix, 0, pixIn, N_PIX, N_PIX);

        try (OnnxTensor textT = OnnxTensor.createTensor(env, FloatBuffer.wrap(textIn), new long[]{2, 33, 512});
             OnnxTensor textMaskT = OnnxTensor.createTensor(env, FloatBuffer.wrap(textMaskIn), new long[]{2, 33});
             OnnxTensor dropT = OnnxTensor.createTensor(env, FloatBuffer.wrap(new float[]{0f, 1f}), new long[]{2});
             OnnxTensor palLabT = OnnxTensor.createTensor(env, FloatBuffer.wrap(palLabIn), new long[]{2, 32, 3});
             OnnxTensor palValidT = OnnxTensor.createTensor(env, FloatBuffer.wrap(palValidIn), new long[]{2, 32});
             OnnxTensor pixT = OnnxTensor.createTensor(env, IntBuffer.wrap(pixIn), new long[]{2, N_PIX});
             OnnxTensor guideT = OnnxTensor.createTensor(env, FloatBuffer.wrap(new float[B2 * N_PIX * 4]), new long[]{2, N_PIX, 4});
             OnnxTensor hasGuideT = OnnxTensor.createTensor(env, FloatBuffer.wrap(new float[]{0f, 0f}), new long[]{2})) {
            Map<String, OnnxTensor> in = new HashMap<>();
            in.put("text", textT); in.put("text_mask", textMaskT); in.put("drop_text", dropT);
            in.put("pal_lab", palLabT); in.put("pal_valid", palValidT); in.put("pix", pixT);
            in.put("guide", guideT); in.put("has_guide", hasGuideT);
            try (OrtSession.Result res = spriteSession.run(in)) {
                return OrtUtil.flattenFloat(res.get(0).getValue());
            }
        }
    }

    private static double gumbel(Random rnd) {
        double u = rnd.nextDouble();
        u = Math.max(1e-9, Math.min(1 - 1e-9, u));
        return -Math.log(-Math.log(u));
    }

    // Port of sample.py srgb_to_oklab constants.
    private static final double[][] M1 = {
        {0.4122214708, 0.5363325363, 0.0514459929},
        {0.2119034982, 0.6806995451, 0.1073969566},
        {0.0883024619, 0.2817188376, 0.6299787005}};
    private static final double[][] M2 = {
        {0.2104542553, 0.7936177850, -0.0040720468},
        {1.9779984951, -2.4285922050, 0.4505937099},
        {0.0259040371, 0.7827717662, -0.8086757660}};

    private static float[] srgbToOklab(double r, double g, double b) {
        double[] rgb = {r, g, b};
        double[] lin = new double[3];
        for (int i = 0; i < 3; i++)
            lin[i] = rgb[i] <= 0.04045 ? rgb[i] / 12.92 : Math.pow((rgb[i] + 0.055) / 1.055, 2.4);
        double[] lms = new double[3];
        for (int i = 0; i < 3; i++)
            for (int j = 0; j < 3; j++) lms[i] += lin[j] * M1[i][j];
        for (int i = 0; i < 3; i++) lms[i] = Math.cbrt(lms[i]) * Math.signum(lms[i]) >= 0 && lms[i] < 0
            ? -Math.pow(-lms[i], 1.0 / 3.0) : Math.cbrt(lms[i]);
        double[] lab = new double[3];
        for (int i = 0; i < 3; i++)
            for (int j = 0; j < 3; j++) lab[i] += lms[j] * M2[i][j];
        return new float[]{(float) lab[0], (float) lab[1], (float) lab[2]};
    }
}
