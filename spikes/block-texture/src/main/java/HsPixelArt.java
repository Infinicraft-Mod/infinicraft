import ai.onnxruntime.OnnxJavaType;
import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.LongBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.Map;
import java.util.Random;

/**
 * Java port of Hypersniper/pixel-sprite-diffusion's ONNX DDIM sampler
 * (pixelart_onnx.py): CLIP text encoder + small UNet, CFG, palette snap.
 * Output is 16x16 RGBA, always opaque (the model is RGB).
 */
public final class HsPixelArt implements AutoCloseable {
    private final OrtEnvironment env = OrtEnvironment.getEnvironment();
    private final JsonObject cfg;
    private final HsTokenizer tokenizer;
    private final int[][] palette;
    private final double[] abar;
    private final int timesteps;
    private final int maxLen;
    private final int steps;
    private final double cfgScale;
    private final OrtSession clip;
    private final OrtSession unet;

    public HsPixelArt(Path root, String model) throws Exception {
        this.cfg = JsonParser.parseString(Files.readString(root.resolve("config.json"), StandardCharsets.UTF_8)).getAsJsonObject();
        this.timesteps = cfg.get("timesteps").getAsInt();
        this.maxLen = cfg.get("max_len").getAsInt();
        this.steps = cfg.get("steps").getAsInt();
        this.cfgScale = cfg.get("cfg").getAsDouble();
        this.tokenizer = new HsTokenizer(root.resolve(cfg.get("merges").getAsString()));
        byte[] pal = Base64.getDecoder().decode(cfg.get("palette_b64").getAsString());
        this.palette = new int[pal.length / 3][3];
        for (int i = 0; i < palette.length; i++) {
            palette[i][0] = pal[i * 3] & 0xFF;
            palette[i][1] = pal[i * 3 + 1] & 0xFF;
            palette[i][2] = pal[i * 3 + 2] & 0xFF;
        }
        this.abar = alphasCumprod(timesteps, cfg.get("logsnr_shift").getAsDouble());
        OrtSession.SessionOptions options = new OrtSession.SessionOptions();
        options.setIntraOpNumThreads(Math.max(1, Runtime.getRuntime().availableProcessors() / 2));
        this.clip = env.createSession(root.resolve(cfg.get("clip").getAsString()).toString(), options);
        this.unet = env.createSession(root.resolve(cfg.getAsJsonObject("models").getAsJsonObject(model).get("file").getAsString()).toString(), options);
    }

    static double[] alphasCumprod(int timesteps, double logsnrShift) {
        double[] ab = new double[timesteps + 1];
        for (int i = 0; i <= timesteps; i++) {
            double t = i / (double) timesteps;
            double c = Math.cos((t + 0.008) / 1.008 * Math.PI / 2.0);
            ab[i] = c * c;
        }
        double first = ab[0];
        for (int i = 0; i <= timesteps; i++) ab[i] /= first;
        double[] out = new double[timesteps];
        double prod = 1.0;
        for (int i = 0; i < timesteps; i++) {
            double beta = Math.min(0.999, Math.max(1e-5, 1.0 - ab[i + 1] / ab[i]));
            prod *= 1.0 - beta;
            out[i] = prod;
        }
        if (logsnrShift != 0.0) {
            for (int i = 0; i < out.length; i++) {
                double v = Math.min(1 - 1e-6, Math.max(1e-6, out[i]));
                double logsnr = Math.log(v / (1 - v));
                out[i] = 1.0 / (1.0 + Math.exp(-(logsnr + logsnrShift)));
            }
        }
        return out;
    }

    static int[] ddimSteps(int steps, int timesteps) {
        int count = Math.min(steps, timesteps);
        int[] ts = new int[count];
        if (count == 1) {
            ts[0] = timesteps - 1;
            return ts;
        }
        for (int k = 0; k < count; k++) {
            double value = (timesteps - 1) + k * ((0.0 - (timesteps - 1)) / (count - 1));
            ts[k] = (int) Math.rint(value);
        }
        return ts;
    }

    private record Encoded(float[] pooled, float[] hidden, long[] mask) {
    }

    private Encoded encode(String prompt) throws OrtException {
        long[][] encoded = tokenizer.encode(prompt, maxLen);
        try (OnnxTensor ids = OnnxTensor.createTensor(env, LongBuffer.wrap(encoded[0]), new long[]{1, maxLen});
             OnnxTensor mask = OnnxTensor.createTensor(env, LongBuffer.wrap(encoded[1]), new long[]{1, maxLen});
             OrtSession.Result result = clip.run(Map.of("input_ids", ids, "attention_mask", mask))) {
            float[] pooled = OrtUtil.flattenFloat(result.get("pooled").orElseThrow().getValue());
            float[] hidden = OrtUtil.flattenFloat(result.get("hidden").orElseThrow().getValue());
            return new Encoded(pooled, hidden, encoded[1]);
        }
    }

    private float[] eps(float[] x, int timestep, float[] y, float[] ctx, boolean[][] mask) throws OrtException {
        try (OnnxTensor xT = OnnxTensor.createTensor(env, FloatBuffer.wrap(x), new long[]{2, 3, 16, 16});
             OnnxTensor tT = OnnxTensor.createTensor(env, LongBuffer.wrap(new long[]{timestep, timestep}), new long[]{2});
             OnnxTensor yT = OnnxTensor.createTensor(env, FloatBuffer.wrap(y), new long[]{2, 512});
             OnnxTensor ctxT = OnnxTensor.createTensor(env, FloatBuffer.wrap(ctx), new long[]{2, 20, 512});
             OnnxTensor maskT = OnnxTensor.createTensor(env, boolBuffer(mask), new long[]{2, 20}, OnnxJavaType.BOOL);
             OrtSession.Result result = unet.run(Map.of("x", xT, "t", tT, "y", yT, "ctx", ctxT, "mask", maskT))) {
            return OrtUtil.flattenFloat(result.get("eps").orElseThrow().getValue());
        }
    }

    private static ByteBuffer boolBuffer(boolean[][] values) {
        ByteBuffer buffer = ByteBuffer.allocate(values.length * values[0].length);
        for (boolean[] row : values) {
            for (boolean value : row) buffer.put((byte) (value ? 1 : 0));
        }
        return buffer.flip();
    }

    public byte[] sample(String prompt, long seed) throws Exception {
        Encoded encoded = encode(prompt);
        float[] x = new float[3 * 16 * 16];
        Random random = new Random(seed);
        for (int i = 0; i < x.length; i++) x[i] = (float) random.nextGaussian();

        float[] y = new float[2 * 512];
        System.arraycopy(encoded.pooled, 0, y, 0, 512);
        float[] ctx = new float[2 * 20 * 512];
        System.arraycopy(encoded.hidden, 0, ctx, 0, 20 * 512);
        boolean[][] mask = new boolean[2][20];
        for (int i = 0; i < 20; i++) mask[0][i] = encoded.mask[i] != 0;
        mask[1][0] = true;

        int[] ts = ddimSteps(steps, timesteps);
        for (int j = 0; j < ts.length; j++) {
            int t = ts[j];
            float[] x2 = new float[2 * x.length];
            System.arraycopy(x, 0, x2, 0, x.length);
            System.arraycopy(x, 0, x2, x.length, x.length);
            float[] e = eps(x2, t, y, ctx, mask);
            double aNow = abar[t];
            double aNext = j + 1 < ts.length ? abar[ts[j + 1]] : 1.0;
            double sqrtNow = Math.sqrt(aNow);
            double sqrtOneMinusNow = Math.sqrt(1 - aNow);
            for (int i = 0; i < x.length; i++) {
                double cond = e[i];
                double uncond = e[x.length + i];
                double combined = uncond + cfgScale * (cond - uncond);
                double x0 = Math.max(-1, Math.min(1, (x[i] - sqrtOneMinusNow * combined) / sqrtNow));
                x[i] = (float) (Math.sqrt(aNext) * x0 + Math.sqrt(1 - aNext) * combined);
            }
        }

        byte[] rgba = new byte[16 * 16 * 4];
        for (int i = 0; i < 256; i++) {
            double r = Math.max(0, Math.min(255, (Math.max(-1, Math.min(1, x[i])) + 1) * 127.5));
            double g = Math.max(0, Math.min(255, (Math.max(-1, Math.min(1, x[256 + i])) + 1) * 127.5));
            double b = Math.max(0, Math.min(255, (Math.max(-1, Math.min(1, x[512 + i])) + 1) * 127.5));
            int[] snapped = nearest(r, g, b);
            rgba[i * 4] = (byte) snapped[0];
            rgba[i * 4 + 1] = (byte) snapped[1];
            rgba[i * 4 + 2] = (byte) snapped[2];
            rgba[i * 4 + 3] = (byte) 255;
        }
        return rgba;
    }

    private int[] nearest(double r, double g, double b) {
        int best = 0;
        double bestDist = Double.MAX_VALUE;
        for (int i = 0; i < palette.length; i++) {
            double dr = r - palette[i][0];
            double dg = g - palette[i][1];
            double db = b - palette[i][2];
            double dist = dr * dr + dg * dg + db * db;
            if (dist < bestDist) {
                bestDist = dist;
                best = i;
            }
        }
        return palette[best];
    }

    @Override
    public void close() throws OrtException {
        clip.close();
        unet.close();
    }
}
