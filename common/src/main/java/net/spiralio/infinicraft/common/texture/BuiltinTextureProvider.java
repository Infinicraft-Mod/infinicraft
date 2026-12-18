package net.spiralio.infinicraft.common.texture;

import net.spiralio.infinicraft.Infinicraft;
import net.spiralio.infinicraft.common.ai.ManagedLlamaProvider;
import net.spiralio.infinicraft.core.TextureProvider;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Default texture provider: AnticPan mini-pixel-art m-p1 (MIT) via ONNX Runtime.
 * Downloads pinned files on first use to the configured models directory;
 * any failure logs once and returns null (caller falls back to procedural).
 */
public final class BuiltinTextureProvider implements TextureProvider {
    private record FileSpec(String relativePath, String sha256) {
    }

    private static final String BASE = "https://huggingface.co/AnticPan/mini-pixel-art/resolve/main/";
    private static final FileSpec[] FILES = {
            new FileSpec("vocab.json", "a4568a00cc140e9b321f26a31bbed91dd15e9a664fa3f65b90e269d228456178"),
            new FileSpec("palette.bin", "c847f2c7a43df1354a77813c5dc68a2cefbcac211b0ac4159d7d91480a990650"),
            new FileSpec("m-p1/model.onnx", "9463bbafc304d173488a736bfc1dac7c407883d8b792a5968fdb40637428e747"),
            new FileSpec("m-p1/config.json", "5e3c1b5a70290b18b2578d4e88fbb6117edc7060dbbcf01c177343d813b5d2c3"),
    };

    private final Path miniRoot;
    private final Object lock = new Object();
    private final AtomicBoolean loggedFailure = new AtomicBoolean(false);
    private volatile MiniPixelArt engine;

    public BuiltinTextureProvider(Path miniRoot) {
        this.miniRoot = miniRoot;
    }

    public boolean isLoaded() {
        return engine != null;
    }

    private boolean ensureLoaded() {
        if (engine != null) return true;
        synchronized (lock) {
            if (engine != null) return true;
            try {
                for (FileSpec file : FILES) {
                    Path dest = miniRoot.resolve(file.relativePath());
                    if (Files.exists(dest) && ManagedLlamaProvider.sha256File(dest).equalsIgnoreCase(file.sha256())) {
                        continue;
                    }
                    if (Files.exists(dest)) Files.delete(dest);
                    ManagedLlamaProvider.downloadFile(BASE + file.relativePath(), dest, file.sha256(), null, () -> false);
                }
                engine = new MiniPixelArt(miniRoot, "m-p1");
                Infinicraft.LOGGER.info("mini-pixel-art m-p1 texture model ready");
                return true;
            } catch (Exception e) {
                if (loggedFailure.compareAndSet(false, true)) {
                    Infinicraft.LOGGER.error("Builtin texture model unavailable (using procedural): {}", e.toString());
                }
                return false;
            }
        }
    }

    @Override
    public byte[] generateRgba(String caption, String colorWord, long seed) {
        if (!ensureLoaded()) return null;
        String shortCaption = shortCaption(caption);
        synchronized (lock) {
            try {
                return engine.sample(shortCaption, seed).rgba;
            } catch (Exception e) {
                if (loggedFailure.compareAndSet(false, true)) {
                    Infinicraft.LOGGER.error("mini-pixel-art inference failed (using procedural): {}", e.toString());
                }
                return null;
            }
        }
    }

    static String shortCaption(String description) {
        if (description == null || description.isBlank()) return "object";
        String[] words = description.trim().split("\\s+");
        int n = Math.min(words.length, 8);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n; i++) {
            if (i > 0) sb.append(' ');
            sb.append(words[i]);
        }
        return sb.toString();
    }
}
