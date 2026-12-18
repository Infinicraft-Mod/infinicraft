package net.spiralio.infinicraft.common.ai;

import dev.architectury.platform.Platform;
import net.spiralio.infinicraft.Infinicraft;
import net.spiralio.infinicraft.core.CompletionRequest;
import net.spiralio.infinicraft.core.CompletionResult;
import net.spiralio.infinicraft.core.InferenceProvider;

import java.io.*;
import java.net.HttpURLConnection;
import java.net.ServerSocket;
import java.net.URI;
import java.net.URL;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.*;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import java.util.function.BooleanSupplier;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Managed llama.cpp (b13335) subprocess provider. Downloads the pinned runtime
 * and preset GGUF on first use, verifies SHA256 before executing anything,
 * serves via a local llama-server child process, and delegates completions to
 * RemoteProvider over loopback HTTP. One automatic restart after a crash.
 */
public final class ManagedLlamaProvider implements InferenceProvider {

    @FunctionalInterface
    public interface ProgressListener {
        void onProgress(long downloadedBytes, long totalBytes);
    }

    private volatile PresetRegistry.Preset preset = PresetRegistry.defaultPreset();
    private volatile int readTimeoutSeconds = 120;
    private Process process;
    private int port = -1;
    private boolean crashedOnce = false;
    private String lastError = null;

    @Override
    public String id() {
        return "managed";
    }

    public PresetRegistry.Preset preset() {
        return preset;
    }

    public synchronized void setPreset(String presetId) {
        stopProcessLocked();
        crashedOnce = false;
        lastError = null;
        preset = PresetRegistry.byId(presetId).orElseGet(PresetRegistry::defaultPreset);
    }

    public void setReadTimeoutSeconds(int seconds) {
        this.readTimeoutSeconds = Math.max(5, seconds);
    }

    public int port() {
        return port;
    }

    public boolean isHealthy() {
        Process p = process;
        return p != null && p.isAlive() && port > 0 && healthOk(port, 2);
    }

    public String statusLine() {
        return "managed preset=" + preset.id() + " running=" + isHealthy() + " port=" + port
                + " crashedOnce=" + crashedOnce + (lastError == null ? "" : " error=" + lastError);
    }

    public Path configRoot() {
        return Platform.getConfigFolder().resolve("infinicraft");
    }

    public Path modelsDir() {
        return configRoot().resolve("models");
    }

    public Path installDir() {
        return configRoot().resolve("llama-cpp").resolve(PresetRegistry.LLAMA_BUILD);
    }

    @Override
    public CompletionResult complete(CompletionRequest request) {
        long start = System.nanoTime();
        String modelId = preset.id();
        try {
            if (!ensureInstalled(null, () -> false)) {
                return CompletionResult.failure("llama.cpp install failed: " + lastError, modelId, elapsedMs(start));
            }
            if (!ensureModel(preset, null, () -> false)) {
                return CompletionResult.failure("model download failed: " + lastError, modelId, elapsedMs(start));
            }
            if (!ensureRunning()) {
                return CompletionResult.failure("llama-server not healthy: " + lastError, modelId, elapsedMs(start));
            }
            CompletionResult result = delegate().complete(request);
            Process p = process;
            if (result.error() != null && (p == null || !p.isAlive())) {
                // Crashed mid-request: one restart, one retry.
                crashedOnce = true;
                if (ensureRunning()) {
                    result = delegate().complete(request);
                }
            }
            return result;
        } catch (Exception e) {
            return CompletionResult.failure(e.toString(), modelId, elapsedMs(start));
        }
    }

    private RemoteProvider delegate() {
        RemoteProvider remote = new RemoteProvider("http://127.0.0.1:" + port, "", preset.id());
        remote.setReadTimeoutSeconds(readTimeoutSeconds);
        return remote;
    }

    public synchronized boolean ensureInstalled(ProgressListener progress, BooleanSupplier cancelled) {
        try {
            Path binary = findBinary();
            if (binary != null) return true;
            PresetRegistry.LlamaAsset asset = PresetRegistry.assetForPlatform();
            if (asset == null) {
                lastError = "unsupported OS/arch for managed llama.cpp";
                return false;
            }
            Path install = installDir();
            Files.createDirectories(install);
            Path archive = install.resolve(".." ).resolve(asset.fileName() + ".download");
            if (!downloadFile(asset.downloadUrl(), archive, asset.sha256(), progress, cancelled)) {
                lastError = "asset download failed";
                return false;
            }
            try {
                if (asset.tarGz()) {
                    TarGzExtractor.extract(archive, install);
                } else {
                    extractZip(archive, install);
                }
            } finally {
                Files.deleteIfExists(archive);
            }
            binary = findBinary();
            if (binary == null) {
                lastError = "llama-server binary not found after extract";
                return false;
            }
            tryMakeExecutable(binary);
            Infinicraft.LOGGER.info("Installed llama.cpp {} from {}", PresetRegistry.LLAMA_BUILD, asset.fileName());
            return true;
        } catch (Exception e) {
            lastError = e.toString();
            Infinicraft.LOGGER.error("llama.cpp install failed", e);
            return false;
        }
    }

    public synchronized boolean ensureModel(PresetRegistry.Preset preset, ProgressListener progress, BooleanSupplier cancelled) {
        try {
            Path dir = modelsDir();
            Files.createDirectories(dir);
            Path dest = dir.resolve(preset.fileName());
            if (Files.exists(dest) && sha256File(dest).equalsIgnoreCase(preset.sha256())) {
                return true;
            }
            if (Files.exists(dest)) {
                Infinicraft.LOGGER.warn("Deleting {} (SHA256 mismatch)", dest);
                Files.delete(dest);
            }
            boolean ok = downloadFile(preset.downloadUrl(), dest, preset.sha256(), progress, cancelled);
            if (!ok) lastError = "model download failed";
            return ok;
        } catch (Exception e) {
            lastError = e.toString();
            return false;
        }
    }

    private synchronized boolean ensureRunning() {
        if (process != null && process.isAlive() && port > 0 && healthOk(port, 2)) {
            return true;
        }
        if (process != null && !process.isAlive() && crashedOnce) {
            lastError = "llama-server crashed repeatedly; giving up until preset change or restart";
            return false;
        }
        if (process != null && !process.isAlive()) {
            crashedOnce = true;
        }
        stopProcessLocked();
        try {
            Path binary = findBinary();
            if (binary == null) {
                lastError = "llama-server binary missing";
                return false;
            }
            Path modelPath = modelsDir().resolve(preset.fileName());
            port = freePort();
            Path logDir = configRoot().resolve("logs");
            Files.createDirectories(logDir);
            Path logFile = logDir.resolve("llama-server.log");
            int threads = Math.max(1, Runtime.getRuntime().availableProcessors() / 2);
            ProcessBuilder builder = new ProcessBuilder(
                    binary.toString(),
                    "-m", modelPath.toString(),
                    "--host", "127.0.0.1",
                    "--port", String.valueOf(port),
                    "-c", "4096",
                    "--cache-ram", "0",
                    "-t", String.valueOf(threads),
                    "--reasoning", "off");
            builder.redirectOutput(ProcessBuilder.Redirect.appendTo(logFile.toFile()));
            builder.redirectErrorStream(true);
            process = builder.start();
            long deadline = System.currentTimeMillis() + 120_000L;
            while (System.currentTimeMillis() < deadline) {
                if (!process.isAlive()) {
                    lastError = "llama-server exited during startup (see logs/llama-server.log)";
                    return false;
                }
                if (healthOk(port, 2)) {
                    lastError = null;
                    Infinicraft.LOGGER.info("llama-server ready on port {} (preset {})", port, preset.id());
                    return true;
                }
                Thread.sleep(500);
            }
            lastError = "llama-server health timeout";
            stopProcessLocked();
            return false;
        } catch (Exception e) {
            lastError = e.toString();
            return false;
        }
    }

    public synchronized void shutdown() {
        stopProcessLocked();
    }

    private void stopProcessLocked() {
        if (process != null) {
            try {
                process.destroy();
                if (!process.waitFor(5, java.util.concurrent.TimeUnit.SECONDS)) {
                    process.destroyForcibly();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                process.destroyForcibly();
            }
            process = null;
        }
    }

    private Path findBinary() throws IOException {
        Path install = installDir();
        if (!Files.isDirectory(install)) return null;
        try (var stream = Files.walk(install, 3)) {
            return stream
                    .filter(Files::isRegularFile)
                    .filter(p -> {
                        String n = p.getFileName().toString();
                        return n.equals("llama-server") || n.equals("llama-server.exe");
                    })
                    .findFirst()
                    .orElse(null);
        }
    }

    private static void tryMakeExecutable(Path file) {
        try {
            var perms = new java.util.HashSet<java.nio.file.attribute.PosixFilePermission>(
                    Files.getPosixFilePermissions(file));
            perms.add(java.nio.file.attribute.PosixFilePermission.OWNER_EXECUTE);
            perms.add(java.nio.file.attribute.PosixFilePermission.GROUP_EXECUTE);
            perms.add(java.nio.file.attribute.PosixFilePermission.OTHERS_EXECUTE);
            Files.setPosixFilePermissions(file, perms);
        } catch (Exception ignored) {
            // Windows filesystems are not POSIX; nothing to do.
        }
    }

    private static int freePort() {
        for (int p = 17708; p <= 17807; p++) {
            try (ServerSocket socket = new ServerSocket(p)) {
                return p;
            } catch (IOException ignored) {
            }
        }
        return 17708;
    }

    private static boolean healthOk(int port, int timeoutSeconds) {
        try {
            HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(timeoutSeconds)).build();
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create("http://127.0.0.1:" + port + "/health"))
                    .timeout(Duration.ofSeconds(timeoutSeconds))
                    .GET()
                    .build();
            return client.send(request, HttpResponse.BodyHandlers.ofString()).statusCode() == 200;
        } catch (Exception e) {
            return false;
        }
    }

    private static long elapsedMs(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000L;
    }

    // ---- Downloads (shared with config UI and later steps) ----

    /**
     * Download url to dest atomically (via dest.tmp), verifying SHA256 when
     * expectedSha256 is non-empty. Returns false on cancel/mismatch (dest untouched).
     */
    public static boolean downloadFile(String url, Path dest, String expectedSha256,
                                       ProgressListener progress, BooleanSupplier cancelled) throws IOException {
        Path parent = dest.toAbsolutePath().getParent();
        if (parent != null) Files.createDirectories(parent);
        Path tmp = dest.resolveSibling(dest.getFileName().toString() + ".tmp");
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(30_000);
        conn.setReadTimeout(120_000);
        conn.setInstanceFollowRedirects(true);
        long total = conn.getContentLengthLong();
        long downloaded = 0;
        try (InputStream in = conn.getInputStream();
             OutputStream out = new BufferedOutputStream(Files.newOutputStream(tmp))) {
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) >= 0) {
                if (cancelled != null && cancelled.getAsBoolean()) {
                    Files.deleteIfExists(tmp);
                    throw new IOException("download cancelled");
                }
                out.write(buf, 0, n);
                downloaded += n;
                if (progress != null) progress.onProgress(downloaded, total);
            }
        } finally {
            conn.disconnect();
        }
        if (expectedSha256 != null && !expectedSha256.isBlank()) {
            String actual = sha256File(tmp);
            if (!actual.equalsIgnoreCase(expectedSha256)) {
                Files.deleteIfExists(tmp);
                throw new IOException("SHA256 mismatch for " + url + ": expected " + expectedSha256 + " got " + actual);
            }
        }
        try {
            Files.move(tmp, dest, StandardCopyOption.ATOMIC_MOVE);
        } catch (java.nio.file.AtomicMoveNotSupportedException e) {
            Files.move(tmp, dest, StandardCopyOption.REPLACE_EXISTING);
        }
        return true;
    }

    public static String sha256File(Path file) throws IOException {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
        try (InputStream in = Files.newInputStream(file)) {
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) >= 0) digest.update(buf, 0, n);
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    private static void extractZip(Path zip, Path destDir) throws IOException {
        Path canonicalDest = destDir.toAbsolutePath().normalize();
        try (InputStream in = Files.newInputStream(zip);
             ZipInputStream zis = new ZipInputStream(new BufferedInputStream(in))) {
            ZipEntry entry;
            byte[] buf = new byte[8192];
            while ((entry = zis.getNextEntry()) != null) {
                Path target = canonicalDest.resolve(entry.getName()).normalize();
                if (!target.startsWith(canonicalDest)) {
                    throw new IOException("zip entry escapes destination: " + entry.getName());
                }
                if (entry.isDirectory()) {
                    Files.createDirectories(target);
                } else {
                    if (target.getParent() != null) Files.createDirectories(target.getParent());
                    try (OutputStream out = new BufferedOutputStream(Files.newOutputStream(target))) {
                        int n;
                        while ((n = zis.read(buf)) >= 0) out.write(buf, 0, n);
                    }
                    tryMakeExecutable(target);
                }
                zis.closeEntry();
            }
        }
    }
}
