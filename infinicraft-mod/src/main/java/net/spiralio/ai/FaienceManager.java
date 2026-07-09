package net.spiralio.ai;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream;

import net.fabricmc.loader.api.FabricLoader;
import net.spiralio.Infinicraft;

/**
 * Embedded texture generation (Faience diffusion model), mirroring what
 * {@link ModelManager} does for text. On first launch this downloads the
 * model checkpoint and a portable CPython, installs the Python dependencies,
 * then runs faience_server.py which answers the mod's usual GET /img requests
 * on localhost.
 */
public class FaienceManager {

	private static final Path BASE_DIR = FabricLoader.getInstance().getGameDir();

	private static final Path MODEL_DIR = BASE_DIR.resolve("infinicraft-models");
	private static final Path MODEL_PATH = MODEL_DIR.resolve("faience.pth");
	private static final Path HF_CACHE_DIR = MODEL_DIR.resolve("hf-cache");
	private static final Path GENERATE_SCRIPT = MODEL_DIR.resolve("generate.py");
	private static final Path SERVER_SCRIPT = MODEL_DIR.resolve("faience_server.py");

	private static final Path PYTHON_DIR = BASE_DIR.resolve("infinicraft-python");
	private static final Path DEPS_MARKER = PYTHON_DIR.resolve(".deps-installed");

	// Always resolves to the newest faience-ai release
	private static final String MODEL_URL = "https://github.com/LeChatOTapas/faience-ai/releases/latest/download/faience.pth";
	// Used to read the sha256 digest of the latest release, so an already
	// downloaded model can be updated when a new release is published
	private static final String MODEL_API_URL = "https://api.github.com/repos/LeChatOTapas/faience-ai/releases/latest";

	// Portable CPython from python-build-standalone
	private static final String PYTHON_VERSION = "3.11.15";
	private static final String PYTHON_BUILD_TAG = "20260623";

	public static final int DEFAULT_PORT = 17707;

	private static Boolean available = null;
	private static Process serverProcess = null;

	public static synchronized void init(int port) {
		try {
			Files.createDirectories(MODEL_DIR);
			Files.createDirectories(PYTHON_DIR);

			ensureModelExists();
			ensurePythonExists();
			ensureDepsInstalled();
			extractScripts();

			startServerIfNeeded(port);
			waitUntilHealthy(port);

			available = true;
		} catch (Exception e) {
			available = false;
			Infinicraft.LOGGER.error("Failed to initialize the embedded Faience texture generator", e);
		}
	}

	public static synchronized boolean isAvailable() {
		return available != null && available;
	}

	// =============================
	// MODEL + PYTHON INSTALL
	// =============================

	private static void ensureModelExists() throws IOException {
		String expectedSha256 = fetchLatestModelSha256();

		if (Files.exists(MODEL_PATH)) {
			if (expectedSha256 == null)
				return; // offline or API unavailable: keep the local model

			if (sha256Of(MODEL_PATH).equalsIgnoreCase(expectedSha256))
				return;

			Infinicraft.LOGGER.info("A new Faience model was released, updating faience.pth...");
		} else {
			Infinicraft.LOGGER.info("Downloading Faience model (~277 MB), this only happens once...");
		}

		downloadWithProgress(MODEL_URL, MODEL_PATH, "faience.pth");

		if (expectedSha256 != null) {
			String downloadedSha256 = sha256Of(MODEL_PATH);
			if (!downloadedSha256.equalsIgnoreCase(expectedSha256)) {
				Files.deleteIfExists(MODEL_PATH);
				throw new IOException("faience.pth failed sha256 verification (got " + downloadedSha256
						+ ", expected " + expectedSha256 + "); it will be re-downloaded next launch");
			}
		}
	}

	/**
	 * Reads the sha256 digest of the faience.pth asset from the latest GitHub
	 * release. Returns null when it cannot be determined (offline, rate limit,
	 * missing digest) so the caller can fall back to the local model.
	 */
	private static String fetchLatestModelSha256() {
		try {
			HttpURLConnection conn = (HttpURLConnection) URI.create(MODEL_API_URL).toURL().openConnection();
			conn.setConnectTimeout(5_000);
			conn.setReadTimeout(10_000);
			conn.setRequestProperty("Accept", "application/vnd.github+json");
			conn.setRequestProperty("User-Agent", "infinicraft-mod");

			if (conn.getResponseCode() != 200) {
				Infinicraft.LOGGER.info("Could not check for Faience model updates (HTTP {})", conn.getResponseCode());
				return null;
			}

			JsonObject release;
			try (var reader = new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8)) {
				release = JsonParser.parseReader(reader).getAsJsonObject();
			}

			for (JsonElement assetElement : release.getAsJsonArray("assets")) {
				JsonObject asset = assetElement.getAsJsonObject();
				if (!"faience.pth".equals(asset.get("name").getAsString()))
					continue;

				JsonElement digest = asset.get("digest");
				if (digest == null || digest.isJsonNull() || !digest.getAsString().startsWith("sha256:"))
					return null;

				return digest.getAsString().substring("sha256:".length());
			}
		} catch (Exception e) {
			Infinicraft.LOGGER.info("Could not check for Faience model updates: {}", e.toString());
		}
		return null;
	}

	private static String sha256Of(Path file) throws IOException {
		try {
			MessageDigest digest = MessageDigest.getInstance("SHA-256");
			try (InputStream in = Files.newInputStream(file)) {
				byte[] buffer = new byte[1 << 16];
				int read;
				while ((read = in.read(buffer)) != -1) {
					digest.update(buffer, 0, read);
				}
			}

			StringBuilder hex = new StringBuilder();
			for (byte b : digest.digest()) {
				hex.append(Character.forDigit((b >> 4) & 0xF, 16)).append(Character.forDigit(b & 0xF, 16));
			}
			return hex.toString();
		} catch (NoSuchAlgorithmException e) {
			throw new IOException(e);
		}
	}

	private static Path getPythonBinary() {
		String os = System.getProperty("os.name").toLowerCase(Locale.ROOT);
		if (os.contains("win"))
			return PYTHON_DIR.resolve("python").resolve("python.exe");
		return PYTHON_DIR.resolve("python").resolve("bin").resolve("python3");
	}

	private static String getPythonArchiveUrl() {
		String os = System.getProperty("os.name").toLowerCase(Locale.ROOT);
		String arch = System.getProperty("os.arch").toLowerCase(Locale.ROOT);
		boolean arm = arch.contains("aarch64") || arch.contains("arm");

		String platform;
		if (os.contains("win")) {
			platform = (arm ? "aarch64" : "x86_64") + "-pc-windows-msvc";
		} else if (os.contains("mac")) {
			platform = (arm ? "aarch64" : "x86_64") + "-apple-darwin";
		} else {
			platform = (arm ? "aarch64" : "x86_64") + "-unknown-linux-gnu";
		}

		return "https://github.com/astral-sh/python-build-standalone/releases/download/" + PYTHON_BUILD_TAG
				+ "/cpython-" + PYTHON_VERSION + "+" + PYTHON_BUILD_TAG + "-" + platform + "-install_only.tar.gz";
	}

	private static void ensurePythonExists() throws IOException, InterruptedException {
		if (Files.exists(getPythonBinary()))
			return;

		Path archive = PYTHON_DIR.resolve("python.tar.gz");
		Infinicraft.LOGGER.info("Downloading portable Python {}...", PYTHON_VERSION);
		downloadWithProgress(getPythonArchiveUrl(), archive, "portable Python");

		extractTarGz(archive, PYTHON_DIR);
		Files.deleteIfExists(archive);

		if (!Files.exists(getPythonBinary())) {
			throw new IOException("Portable Python archive did not contain " + getPythonBinary());
		}
	}

	// Pure-Java extraction (commons-compress ships with Minecraft): an external
	// tar is not available everywhere the game runs, e.g. Flatpak sandboxes.
	private static void extractTarGz(Path archive, Path targetDir) throws IOException {
		try (TarArchiveInputStream tar = new TarArchiveInputStream(
				new GzipCompressorInputStream(new BufferedInputStream(Files.newInputStream(archive))))) {
			TarArchiveEntry entry;
			while ((entry = tar.getNextTarEntry()) != null) {
				Path outPath = targetDir.resolve(entry.getName()).normalize();
				if (!outPath.startsWith(targetDir))
					continue;

				if (entry.isDirectory()) {
					Files.createDirectories(outPath);
				} else if (entry.isSymbolicLink()) {
					Files.createDirectories(outPath.getParent());
					Files.deleteIfExists(outPath);
					Files.createSymbolicLink(outPath, Path.of(entry.getLinkName()));
				} else if (entry.isLink()) {
					Files.createDirectories(outPath.getParent());
					Files.deleteIfExists(outPath);
					Files.createLink(outPath, targetDir.resolve(entry.getLinkName()).normalize());
				} else {
					Files.createDirectories(outPath.getParent());
					try (OutputStream out = Files.newOutputStream(outPath)) {
						tar.transferTo(out);
					}
					if ((entry.getMode() & 0100) != 0) { // owner-executable bit
						outPath.toFile().setExecutable(true);
					}
				}
			}
		}
	}

	// Which torch flavor the config asks for; recorded in the marker file so
	// flipping USE_GPU triggers a torch swap on the next launch
	private static String depsVariant() {
		String os = System.getProperty("os.name").toLowerCase(Locale.ROOT);
		if (os.contains("mac"))
			return "mac-" + PYTHON_VERSION;
		return (Infinicraft.CONFIG.USE_GPU() ? "cuda-" : "cpu-") + PYTHON_VERSION;
	}

	private static void ensureDepsInstalled() throws IOException, InterruptedException {
		String wantedVariant = depsVariant();
		boolean hadInstall = Files.exists(DEPS_MARKER);
		if (hadInstall && wantedVariant.equals(Files.readString(DEPS_MARKER).trim()))
			return;

		Infinicraft.LOGGER.info("Installing Faience dependencies ({}), this only happens once...", wantedVariant);

		if (hadInstall) {
			// An installed torch satisfies "pip install torch" no matter its
			// cpu/cuda flavor, so a variant switch needs an uninstall first
			runPip("uninstall", "-y", "torch");
		}

		String os = System.getProperty("os.name").toLowerCase(Locale.ROOT);
		if (os.contains("mac")) {
			// macOS wheels only live on PyPI; they include GPU (Metal/MPS) support
			runPip("install", "torch");
		} else if (Infinicraft.CONFIG.USE_GPU()) {
			// NVIDIA CUDA build (~2.5 GB); torch falls back to CPU at runtime
			// when no compatible driver is found. cu126 rather than cu130: any
			// CUDA 12.x runtime works on every driver since r525 (early 2023),
			// while CUDA 13 requires r580+.
			runPip("install", "torch", "--index-url", "https://download.pytorch.org/whl/cu126");
		} else {
			// CPU-only wheels: work everywhere and are a fraction of the CUDA download
			runPip("install", "torch", "--index-url", "https://download.pytorch.org/whl/cpu");
		}
		runPip("install", "numpy<2", "diffusers>=0.27", "transformers>=4.44,<5", "Pillow");

		Files.writeString(DEPS_MARKER, wantedVariant);
	}

	private static void runPip(String... args) throws IOException, InterruptedException {
		List<String> command = new ArrayList<>();
		command.add(getPythonBinary().toAbsolutePath().toString());
		command.add("-m");
		command.add("pip");
		command.addAll(List.of(args));
		if (args.length > 0 && "install".equals(args[0])) {
			// only "pip install" knows this option; "pip uninstall" rejects it
			command.add("--no-warn-script-location");
		}

		ProcessBuilder pb = new ProcessBuilder(command);
		pb.directory(PYTHON_DIR.toFile());
		pb.environment().put("PIP_DISABLE_PIP_VERSION_CHECK", "1");
		pb.redirectErrorStream(true);

		Process process = pb.start();
		pipeToLog(process, "PIP");
		int exitCode = process.waitFor();
		if (exitCode != 0) {
			throw new IOException("pip " + String.join(" ", args) + " failed with exit code " + exitCode);
		}
	}

	private static void extractScripts() throws IOException {
		extractResource("assets/infinicraft/faience/generate.py", GENERATE_SCRIPT);
		extractResource("assets/infinicraft/faience/faience_server.py", SERVER_SCRIPT);
	}

	private static void extractResource(String resource, Path target) throws IOException {
		try (InputStream in = FaienceManager.class.getClassLoader().getResourceAsStream(resource)) {
			if (in == null) {
				throw new FileNotFoundException("Resource not found: " + resource);
			}
			Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
		}
	}

	private static void downloadWithProgress(String url, Path target, String label) throws IOException {
		Path partFile = target.resolveSibling(target.getFileName() + ".part");

		HttpURLConnection conn = (HttpURLConnection) URI.create(url).toURL().openConnection();
		conn.setConnectTimeout(15_000);
		conn.setReadTimeout(60_000);

		long totalBytes = conn.getContentLengthLong();
		long downloaded = 0;
		long loggedMark = 0;

		try (InputStream in = conn.getInputStream(); OutputStream out = Files.newOutputStream(partFile)) {
			byte[] buffer = new byte[1 << 16];
			int read;
			while ((read = in.read(buffer)) != -1) {
				out.write(buffer, 0, read);
				downloaded += read;
				if (downloaded - loggedMark >= 50L * 1024 * 1024) {
					loggedMark = downloaded;
					Infinicraft.LOGGER.info("{}: {} / {} MB", label, downloaded >> 20,
							totalBytes > 0 ? totalBytes >> 20 : "?");
				}
			}
		}

		// Only give the file its final name once fully downloaded, so a killed
		// game can't leave a truncated file that passes the exists() check.
		Files.move(partFile, target, StandardCopyOption.REPLACE_EXISTING);
		Infinicraft.LOGGER.info("{} downloaded ({} MB)", label, downloaded >> 20);
	}

	// =============================
	// SERVER CONTROL
	// =============================

	private static void startServerIfNeeded(int port) throws IOException {
		if (serverProcess != null && serverProcess.isAlive())
			return;

		ProcessBuilder pb = new ProcessBuilder(
				getPythonBinary().toAbsolutePath().toString(),
				SERVER_SCRIPT.toAbsolutePath().toString(),
				"--checkpoint", MODEL_PATH.toAbsolutePath().toString(),
				"--port", String.valueOf(port));

		pb.directory(MODEL_DIR.toFile());
		pb.redirectErrorStream(true);
		// Keep the CLIP text encoder download inside the instance folder
		pb.environment().put("HF_HOME", HF_CACHE_DIR.toAbsolutePath().toString());
		pb.environment().put("PYTHONUNBUFFERED", "1");

		serverProcess = pb.start();
		pipeToLog(serverProcess, "FAIENCE");
	}

	private static void waitUntilHealthy(int port) throws IOException, InterruptedException {
		// The first launch downloads the CLIP text encoder (~250 MB), so be patient
		long deadline = System.currentTimeMillis() + 15 * 60 * 1000;

		while (System.currentTimeMillis() < deadline) {
			if (serverProcess == null || !serverProcess.isAlive()) {
				throw new IOException("Faience server exited with code " + serverProcess.exitValue());
			}

			try {
				HttpURLConnection conn = (HttpURLConnection) URI
						.create("http://127.0.0.1:" + port + "/health").toURL().openConnection();
				conn.setConnectTimeout(2_000);
				conn.setReadTimeout(2_000);
				if (conn.getResponseCode() == 200) {
					Infinicraft.LOGGER.info("Faience texture server is ready on port {}", port);
					return;
				}
			} catch (IOException ignored) {
				// not up yet
			}

			Thread.sleep(2_000);
		}

		throw new IOException("Faience server did not become healthy in time");
	}

	public static synchronized void stopServer() {
		if (serverProcess != null && serverProcess.isAlive()) {
			Infinicraft.LOGGER.info("Stopping Faience texture server...");

			serverProcess.destroy(); // graceful

			try {
				if (!serverProcess.waitFor(5, java.util.concurrent.TimeUnit.SECONDS)) {
					Infinicraft.LOGGER.info("Forcing Faience server shutdown...");
					serverProcess.destroyForcibly();
				}
			} catch (InterruptedException e) {
				serverProcess.destroyForcibly();
			}

			Infinicraft.LOGGER.info("Faience texture server stopped.");
		}
	}

	private static void pipeToLog(Process process, String prefix) {
		Thread thread = new Thread(() -> {
			try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
				String line;
				while ((line = reader.readLine()) != null) {
					Infinicraft.LOGGER.info("[{}] {}", prefix, line);
				}
			} catch (IOException ignored) {
			}
		}, "Infinicraft " + prefix + " output");
		thread.setDaemon(true);
		thread.start();
	}
}
