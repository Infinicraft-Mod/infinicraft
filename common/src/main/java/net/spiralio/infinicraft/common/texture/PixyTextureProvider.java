package net.spiralio.infinicraft.common.texture;

import net.spiralio.infinicraft.Infinicraft;
import net.spiralio.infinicraft.common.ai.ManagedLlamaProvider;
import net.spiralio.infinicraft.core.TextureProvider;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Optional pixy texture provider (MIT): palette-constrained masked diffusion
 * (~198 MB of weights, opt-in). Default palette endesga32 (Spike B: 8/12
 * eyeball hits vs 4/12 for the 16-color Minecraft palette).
 */
public final class PixyTextureProvider implements TextureProvider {
    private record FileSpec(String relativePath, String sha256) {
    }

    private static final String BASE = "https://huggingface.co/harryfrz/pixy/resolve/main/";
    private static final FileSpec[] FILES = {
            new FileSpec("sprite_fp16.onnx", "8fe1940d927ff6ffa3547f08ed83193e6facadacc79284e49394869a0e4345ff"),
            new FileSpec("text_fp16.onnx", "fc90146acb512381f60b36f90fb7b46775e0a9c18fa45c11e501f515fff69742"),
            new FileSpec("tokenizer.json", "b59c416f1d51fe85b6624c2ca470c5ee3248be96bd541e0e37213cb482187296"),
    };

    static final int[][] ENDESGA32 = parseHexPalette(
            "be4a2f d77643 ead4aa e4a672 b86f50 733e39 3e2731 a22633 e43b44 f77622 feae34 fee761 63c74d 3e8948 265c42 193c3e " +
            "124e89 0099db 2ce8f5 ffffff c0cbdc 8b9bb4 5a6988 3a4466 262b44 181425 ff0044 68386c b55088 f6757a e8b796 c28569");
    static final int[][] MC16 = parseHexPalette(
            "000000 ffffff 8b8b8b 5a5a5a 7a4a21 a97142 3f76e4 6b8e23 1f8a4c c0392b e67e22 f1c40f 7d3c98 4ecdc4 f5b7b1 2e4053");

    private final Path pixyRoot;
    private final int[][] palette;
    private final boolean pinned;
    private final Object lock = new Object();
    private final AtomicBoolean loggedFailure = new AtomicBoolean(false);
    private volatile Pixy engine;

    public PixyTextureProvider(Path pixyRoot, String paletteName) {
        this(pixyRoot, paletteName, true);
    }

    /**
     * @param pinned when false, expected model files are used as-is (no SHA check
     *               or download); for locally merged/dev models only.
     */
    public PixyTextureProvider(Path pixyRoot, String paletteName, boolean pinned) {
        this.pixyRoot = pixyRoot;
        this.palette = "minecraft".equals(paletteName) ? MC16 : ENDESGA32;
        this.pinned = pinned;
    }

    private static int[][] parseHexPalette(String hexes) {
        String[] parts = hexes.trim().split("\\s+");
        int[][] pal = new int[parts.length][3];
        for (int i = 0; i < parts.length; i++) {
            pal[i][0] = Integer.parseInt(parts[i].substring(0, 2), 16);
            pal[i][1] = Integer.parseInt(parts[i].substring(2, 4), 16);
            pal[i][2] = Integer.parseInt(parts[i].substring(4, 6), 16);
        }
        return pal;
    }

    public boolean isLoaded() {
        return engine != null;
    }

    private boolean ensureLoaded() {
        if (engine != null) return true;
        synchronized (lock) {
            if (engine != null) return true;
            try {
                if (pinned) {
                    for (FileSpec file : FILES) {
                        Path dest = pixyRoot.resolve(file.relativePath());
                        if (Files.exists(dest) && ManagedLlamaProvider.sha256File(dest).equalsIgnoreCase(file.sha256())) {
                            continue;
                        }
                        if (Files.exists(dest)) Files.delete(dest);
                        ManagedLlamaProvider.downloadFile(BASE + file.relativePath(), dest, file.sha256(), null, () -> false);
                    }
                }
                engine = new Pixy(pixyRoot);
                Infinicraft.LOGGER.info("pixy texture model ready");
                return true;
            } catch (Exception e) {
                if (loggedFailure.compareAndSet(false, true)) {
                    Infinicraft.LOGGER.error("pixy model unavailable (using procedural): {}", e.toString());
                }
                return false;
            }
        }
    }

    @Override
    public byte[] generateRgba(String caption, String colorWord, long seed) {
        if (!ensureLoaded()) return null;
        String shortCaption = BuiltinTextureProvider.shortCaption(caption);
        synchronized (lock) {
            try {
                return engine.sample(shortCaption, palette, seed).rgba;
            } catch (Exception e) {
                if (loggedFailure.compareAndSet(false, true)) {
                    Infinicraft.LOGGER.error("pixy inference failed (using procedural): {}", e.toString());
                }
                return null;
            }
        }
    }
}
