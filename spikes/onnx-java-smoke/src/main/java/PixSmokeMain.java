import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

public final class PixSmokeMain {
    static final String[] PROMPTS = {
        "red potion bottle", "golden key", "iron sword", "blue fish",
        "green slime", "wooden treasure chest", "diamond pickaxe", "cooked steak",
        "spooky mushroom", "cute cat", "glass hammer", "oak planks"
    };
    static final long[] SEEDS = {0, 1, 2, 3};
    static final int[][] MC_PALETTE = parseHexPalette(
        "000000 ffffff 8b8b8b 5a5a5a 7a4a21 a97142 3f76e4 6b8e23 1f8a4c c0392b e67e22 f1c40f 7d3c98 4ecdc4 f5b7b1 2e4053");
    static final int[][] ENDESGA32 = parseHexPalette(
        "be4a2f d77643 ead4aa e4a672 b86f50 733e39 3e2731 a22633 e43b44 f77622 feae34 fee761 63c74d 3e8948 265c42 193c3e " +
        "124e89 0099db 2ce8f5 ffffff c0cbdc 8b9bb4 5a6988 3a4466 262b44 181425 ff0044 68386c b55088 f6757a e8b796 c28569");

    static int[][] parseHexPalette(String hexes) {
        String[] parts = hexes.trim().split("\\s+");
        int[][] pal = new int[parts.length][3];
        for (int i = 0; i < parts.length; i++) {
            pal[i][0] = Integer.parseInt(parts[i].substring(0, 2), 16);
            pal[i][1] = Integer.parseInt(parts[i].substring(2, 4), 16);
            pal[i][2] = Integer.parseInt(parts[i].substring(4, 6), 16);
        }
        return pal;
    }

    static final class ModelMetrics {
        String name;
        long loadMs;
        final List<Long> latenciesMs = new ArrayList<>();
        final List<Integer> distinctColors = new ArrayList<>();
        final List<Double> transparentPct = new ArrayList<>();
        final List<String> failures = new ArrayList<>();
        final Map<String, List<String>> oov = new LinkedHashMap<>();
        byte[][][] images; // [prompt][seed] rgba
        double medianLatencyMs = -1, p95LatencyMs = -1;
        int medianColors = -1;
        double medianTransparentPct = -1;
    }

    public static void main(String[] args) throws Exception {
        String modelsDir = "models", outDir = "output", only = "all";
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--models-dir" -> modelsDir = args[++i];
                case "--out-dir" -> outDir = args[++i];
                case "--only" -> only = args[++i];
                default -> throw new IllegalArgumentException("unknown arg " + args[i]);
            }
        }
        Path models = Path.of(modelsDir);
        Path out = Path.of(outDir);
        Files.createDirectories(out);

        if (only.equals("dump")) {
            try (Pixy pixy = new Pixy(models.resolve("pixy"))) {
                System.out.println(pixy.ioDump());
            }
            return;
        }

        List<ModelMetrics> all = new ArrayList<>();
        if (only.equals("all") || only.equals("mini")) {
            for (String variant : new String[]{"m-p1", "l-p1"}) {
                long t0 = System.nanoTime();
                ModelMetrics mm;
                try (MiniPixelArt mini = new MiniPixelArt(models.resolve("mini"), variant)) {
                    mm = new ModelMetrics();
                    mm.name = "mini-" + variant;
                    mm.loadMs = (System.nanoTime() - t0) / 1_000_000;
                    mm.images = new byte[PROMPTS.length][SEEDS.length][];
                    mini.sample("red potion bottle", 999L); // warmup, untimed
                    for (int pi = 0; pi < PROMPTS.length; pi++) {
                        List<String> oov = mini.oovWords(PROMPTS[pi]);
                        if (!oov.isEmpty()) mm.oov.put(PROMPTS[pi], oov);
                        for (int si = 0; si < SEEDS.length; si++) {
                            try {
                                long s = System.nanoTime();
                                MiniPixelArt.Result r = mini.sample(PROMPTS[pi], SEEDS[si]);
                                mm.latenciesMs.add((System.nanoTime() - s) / 1_000_000);
                                mm.images[pi][si] = r.rgba;
                                recordStats(mm, r.rgba);
                            } catch (Exception e) {
                                mm.failures.add(PROMPTS[pi] + " seed " + SEEDS[si] + ": " + e);
                            }
                        }
                    }
                }
                finish(mm);
                all.add(mm);
                writeSheet(out.resolve("mini-" + variant + "-sheet.png"), mm.images);
                System.out.printf("%s load=%dms median=%dms p95=%dms failures=%d%n",
                    mm.name, mm.loadMs, (long) mm.medianLatencyMs, (long) mm.p95LatencyMs, mm.failures.size());
            }
        }

        if (only.equals("all") || only.equals("pixy")) {
            String[][] palettes = {{"endesga32", null}, {"minecraft", null}};
            int[][][] pals = {ENDESGA32, MC_PALETTE};
            try (Pixy pixy = new Pixy(models.resolve("pixy"))) {
                System.out.println(pixy.ioDump());
                for (int p = 0; p < pals.length; p++) {
                    ModelMetrics mm = new ModelMetrics();
                    mm.name = "pixy-" + palettes[p][0];
                    mm.images = new byte[PROMPTS.length][SEEDS.length][];
                    pixy.sample(PROMPTS[0], pals[p], 999L); // warmup, untimed
                    for (int pi = 0; pi < PROMPTS.length; pi++) {
                        for (int si = 0; si < SEEDS.length; si++) {
                            try {
                                long s = System.nanoTime();
                                Pixy.Result r = pixy.sample(PROMPTS[pi], pals[p], SEEDS[si]);
                                mm.latenciesMs.add((System.nanoTime() - s) / 1_000_000);
                                mm.images[pi][si] = r.rgba;
                                recordStats(mm, r.rgba);
                            } catch (Exception e) {
                                mm.failures.add(PROMPTS[pi] + " seed " + SEEDS[si] + ": " + e);
                            }
                        }
                    }
                    finish(mm);
                    all.add(mm);
                    writeSheet(out.resolve("pixy-" + palettes[p][0] + "-sheet.png"), mm.images);
                    System.out.printf("%s median=%dms p95=%dms failures=%d%n",
                        mm.name, (long) mm.medianLatencyMs, (long) mm.p95LatencyMs, mm.failures.size());
                }
            }
        }

        writeMetrics(out.resolve("metrics.json"), all);
        System.out.println("wrote " + out.resolve("metrics.json"));
    }

    static void recordStats(ModelMetrics mm, byte[] rgba) {
        Set<Integer> colors = new HashSet<>();
        int transparent = 0;
        for (int i = 0; i < 256; i++) {
            int o = i * 4;
            int a = rgba[o + 3] & 0xFF;
            if (a == 0) transparent++;
            else colors.add(((rgba[o] & 0xFF) << 16) | ((rgba[o + 1] & 0xFF) << 8) | (rgba[o + 2] & 0xFF));
        }
        mm.distinctColors.add(colors.size());
        mm.transparentPct.add(transparent * 100.0 / 256.0);
    }

    static void finish(ModelMetrics mm) {
        List<Long> lat = new ArrayList<>(mm.latenciesMs);
        Collections.sort(lat);
        if (!lat.isEmpty()) {
            mm.medianLatencyMs = medianLong(lat);
            int idx = (int) Math.ceil(0.95 * lat.size()) - 1;
            mm.p95LatencyMs = lat.get(Math.max(0, idx));
        }
        if (!mm.distinctColors.isEmpty()) {
            List<Integer> c = new ArrayList<>(mm.distinctColors);
            Collections.sort(c);
            mm.medianColors = c.get(c.size() / 2);
        }
        if (!mm.transparentPct.isEmpty()) {
            List<Double> t = new ArrayList<>(mm.transparentPct);
            Collections.sort(t);
            mm.medianTransparentPct = t.get(t.size() / 2);
        }
    }

    static double medianLong(List<Long> sorted) {
        int n = sorted.size();
        return n % 2 == 1 ? sorted.get(n / 2) : (sorted.get(n / 2 - 1) + sorted.get(n / 2)) / 2.0;
    }

    static void writeSheet(Path path, byte[][][] images) throws IOException {
        int scale = 8;
        int w = SEEDS.length * 16 * scale, h = PROMPTS.length * 16 * scale;
        byte[] sheet = new byte[w * h * 4];
        for (int pi = 0; pi < PROMPTS.length; pi++) {
            for (int si = 0; si < SEEDS.length; si++) {
                byte[] img = images[pi][si];
                if (img == null) continue;
                for (int y = 0; y < 16; y++) for (int x = 0; x < 16; x++) {
                    int so = (y * 16 + x) * 4;
                    for (int dy = 0; dy < scale; dy++) for (int dx = 0; dx < scale; dx++) {
                        int px = si * 16 * scale + x * scale + dx;
                        int py = pi * 16 * scale + y * scale + dy;
                        int d = (py * w + px) * 4;
                        System.arraycopy(img, so, sheet, d, 4);
                    }
                }
            }
        }
        PngWriter.write(path, sheet, w, h);
    }

    static void writeMetrics(Path path, List<ModelMetrics> all) throws IOException {
        StringBuilder sb = new StringBuilder();
        sb.append("{\n");
        for (int i = 0; i < all.size(); i++) {
            ModelMetrics mm = all.get(i);
            if (i > 0) sb.append(",\n");
            sb.append("  \"").append(mm.name).append("\": {\n");
            sb.append("    \"load_ms\": ").append(mm.loadMs).append(",\n");
            sb.append("    \"n_images_timed\": ").append(mm.latenciesMs.size()).append(",\n");
            sb.append("    \"median_latency_ms\": ").append(mm.medianLatencyMs).append(",\n");
            sb.append("    \"p95_latency_ms\": ").append(mm.p95LatencyMs).append(",\n");
            sb.append("    \"median_distinct_colors\": ").append(mm.medianColors).append(",\n");
            sb.append("    \"median_transparent_pct\": ").append(mm.medianTransparentPct).append(",\n");
            sb.append("    \"failures\": [");
            for (int f = 0; f < mm.failures.size(); f++) {
                if (f > 0) sb.append(", ");
                sb.append('"').append(jsonEscape(mm.failures.get(f))).append('"');
            }
            sb.append("],\n");
            sb.append("    \"oov\": {");
            boolean first = true;
            for (Map.Entry<String, List<String>> e : mm.oov.entrySet()) {
                if (!first) sb.append(", ");
                first = false;
                sb.append('"').append(jsonEscape(e.getKey())).append("\": \"").append(jsonEscape(String.join(" ", e.getValue()))).append('"');
            }
            sb.append("}\n  }");
        }
        sb.append("\n}\n");
        Files.writeString(path, sb.toString(), StandardCharsets.UTF_8);
    }

    static String jsonEscape(String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n");
    }
}
