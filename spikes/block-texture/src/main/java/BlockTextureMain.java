import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Spike runner: generates the fixed prompt set for every requested candidate
 * and writes 16x16 PNGs plus a latency CSV. Metrics and contact sheets are
 * produced by analyze.py from the PNGs.
 *
 * Usage: --models <dir> --out <dir> [--candidates pixy,mini,hypersniper]
 *        [--seeds 1,2,3]
 */
public final class BlockTextureMain {
    static final int[][] ENDESGA32 = parseHexPalette(
            "be4a2f d77643 ead4aa e4a672 b86f50 733e39 3e2731 a22633 e43b44 f77622 feae34 fee761 63c74d 3e8948 265c42 193c3e "
                    + "124e89 0099db 2ce8f5 ffffff c0cbdc 8b9bb4 5a6988 3a4466 262b44 181425 ff0044 68386c b55088 f6757a e8b796 c28569");

    private BlockTextureMain() {
    }

    private static int[][] parseHexPalette(String hexes) {
        String[] parts = hexes.trim().split("\\s+");
        int[][] palette = new int[parts.length][3];
        for (int i = 0; i < parts.length; i++) {
            palette[i][0] = Integer.parseInt(parts[i].substring(0, 2), 16);
            palette[i][1] = Integer.parseInt(parts[i].substring(2, 4), 16);
            palette[i][2] = Integer.parseInt(parts[i].substring(4, 6), 16);
        }
        return palette;
    }

    private static String slug(String text) {
        String s = text.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-");
        return s.replaceAll("^-|-$", "");
    }

    public static void main(String[] args) throws Exception {
        Path models = Path.of("models");
        Path out = Path.of("out");
        List<String> candidates = List.of("pixy", "mini", "hypersniper");
        long[] seeds = {1, 2, 3};
        int promptLimit = 0;
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--models" -> models = Path.of(args[++i]);
                case "--out" -> out = Path.of(args[++i]);
                case "--candidates" -> candidates = List.of(args[++i].split(","));
                case "--seeds" -> {
                    String[] parts = args[++i].split(",");
                    seeds = new long[parts.length];
                    for (int k = 0; k < parts.length; k++) seeds[k] = Long.parseLong(parts[k]);
                }
                case "--prompt-limit" -> promptLimit = Integer.parseInt(args[++i]);
                default -> throw new IllegalArgumentException("unknown arg " + args[i]);
            }
        }
        Files.createDirectories(out);

        Pixy pixy = null;
        MiniPixelArt mini = null;
        HsPixelArt hs = null;
        if (candidates.contains("pixy")) pixy = new Pixy(models.resolve("pixy"));
        if (candidates.contains("mini")) mini = new MiniPixelArt(models.resolve("mini-m-p1"), "m-p1");
        if (candidates.contains("hypersniper")) hs = new HsPixelArt(models.resolve("hypersniper"), "small");

        java.nio.file.Path metaPath = out.resolve("meta.csv");
        StringBuilder meta = new StringBuilder();
        if (java.nio.file.Files.notExists(metaPath)) {
            meta.append("candidate,prompt,kind,seed,file,latencyMs\n");
        }
        try {
            for (String candidate : candidates) {
                Files.createDirectories(out.resolve(candidate));
                int promptCount = promptLimit > 0 ? Math.min(promptLimit, Prompts.ALL.size()) : Prompts.ALL.size();
                for (int index = 0; index < promptCount; index++) {
                    Prompts.Entry entry = Prompts.ALL.get(index);
                    for (long seed : seeds) {
                        long start = System.nanoTime();
                        byte[] rgba = switch (candidate) {
                            case "pixy" -> pixy.sample(entry.text(), ENDESGA32, seed).rgba;
                            case "mini" -> mini.sample(entry.text(), seed).rgba;
                            case "hypersniper" -> hs.sample(entry.text(), seed);
                            default -> throw new IllegalArgumentException("unknown candidate " + candidate);
                        };
                        long ms = (System.nanoTime() - start) / 1_000_000;
                        if (entry.block()) rgba = TextureOps.opaqueForBlock(rgba);
                        String name = String.format("%s_%02d_%s_s%d.png", entry.block() ? "block" : "item", index, slug(entry.text()), seed);
                        Path file = out.resolve(candidate).resolve(name);
                        PngWriter.write(file, rgba, 16, 16);
                        meta.append(candidate).append(',')
                                .append('"').append(entry.text().replace("\"", "\"\"")).append('"').append(',')
                                .append(entry.block() ? "block" : "item").append(',')
                                .append(seed).append(',')
                                .append(candidate).append('/').append(name).append(',')
                                .append(ms).append('\n');
                        System.out.printf("%-11s %-45s seed=%d %5d ms%n", candidate, entry.text(), seed, ms);
                    }
                }
            }
        } finally {
            if (pixy != null) pixy.close();
            if (mini != null) mini.close();
            if (hs != null) hs.close();
        }
        Files.writeString(metaPath, meta.toString(), StandardCharsets.UTF_8, java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
        System.out.println("done -> " + out.toAbsolutePath());
    }
}
