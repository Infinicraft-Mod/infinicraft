package net.spiralio.infinicraft.common.ai;

import java.util.List;
import java.util.Optional;

/** Bundled GGUF presets with pinned SHA256 digests (verified by ManagedLlamaProvider). */
public final class PresetRegistry {
    public record Preset(String id, String tier, String repo, String fileName, long sizeBytes, String sha256) {
        public String downloadUrl() {
            return "https://huggingface.co/" + repo + "/resolve/main/" + fileName;
        }
    }

    public record LlamaAsset(String key, String fileName, long sizeBytes, String sha256, boolean tarGz) {
        public String downloadUrl() {
            return "https://github.com/ggml-org/llama.cpp/releases/download/b13335/" + fileName;
        }
    }

    public static final String DEFAULT_PRESET_ID = "qwen3.5-2b";
    public static final String LLAMA_BUILD = "b13335";

    public static final LlamaAsset ASSET_WIN_CPU_X64 = new LlamaAsset("win-cpu-x64",
            "llama-b13335-bin-win-cpu-x64.zip", 27314733L,
            "aca0b3e0b4869932c8ff912c44b581c607361711c81a82dac134d93301b63c49", false);
    public static final LlamaAsset ASSET_UBUNTU_X64 = new LlamaAsset("ubuntu-x64",
            "llama-b13335-bin-ubuntu-x64.tar.gz", 24350304L,
            "68014731fa55d175a907b4ece891da0523ac4cc6e323e90bd3d442076c5d2a1c", true);
    public static final LlamaAsset ASSET_MACOS_ARM64 = new LlamaAsset("macos-arm64",
            "llama-b13335-bin-macos-arm64.tar.gz", 17596964L,
            "b2b4a5f84587254a49bdfe3a42ccd4678a15c87484d864e44a6f43f44defe2e6", true);

    public static final List<Preset> PRESETS = List.of(
            new Preset("qwen3.5-0.8b", "lite", "unsloth/Qwen3.5-0.8B-GGUF", "Qwen3.5-0.8B-Q4_K_M.gguf",
                    532517120L, "bd258782e35f7f458f8aced1adc053e6e92e89bc735ba3be89d38a06121dc517"),
            new Preset("qwen3.5-2b", "balanced", "unsloth/Qwen3.5-2B-GGUF", "Qwen3.5-2B-Q4_K_M.gguf",
                    1280835840L, "aaf42c8b7c3cab2bf3d69c355048d4a0ee9973d48f16c731c0520ee914699223"),
            new Preset("bonsai-2-4b", "balanced-alt", "prism-ml/Ternary-Bonsai-2-4B-gguf", "Ternary-Bonsai-2-4B-Q2_0.gguf",
                    1212103520L, "64a5183b44921bdb5ac4a6f5f92007821d6ebe5c66997d3c147fd214ab9433d4"),
            new Preset("bonsai-2-9b", "quality", "prism-ml/Ternary-Bonsai-2-9B-gguf", "Ternary-Bonsai-2-9B-Q2_0.gguf",
                    2556640128L, "1f884aa56aacd2bbbb2e4b7abaead2b1102b74a9c75a23fc33dab916813a384d"),
            new Preset("qwen3.5-4b", "quality", "unsloth/Qwen3.5-4B-GGUF", "Qwen3.5-4B-Q4_K_M.gguf",
                    2740937888L, "00fe7986ff5f6b463e62455821146049db6f9313603938a70800d1fb69ef11a4"));

    private PresetRegistry() {
    }

    public static Optional<Preset> byId(String id) {
        return PRESETS.stream().filter(p -> p.id().equals(id)).findFirst();
    }

    public static Preset defaultPreset() {
        return byId(DEFAULT_PRESET_ID).orElseThrow();
    }

    /** Resolve the llama.cpp asset for this OS/arch, or null when unsupported. */
    public static LlamaAsset assetForPlatform() {
        String os = System.getProperty("os.name", "").toLowerCase();
        String arch = System.getProperty("os.arch", "").toLowerCase();
        boolean x64 = arch.contains("amd64") || arch.contains("x86_64");
        boolean arm64 = arch.contains("aarch64") || arch.contains("arm64");
        if (os.contains("win") && x64) return ASSET_WIN_CPU_X64;
        if (os.contains("linux") && x64) return ASSET_UBUNTU_X64;
        if (os.contains("mac") && arm64) return ASSET_MACOS_ARM64;
        return null;
    }
}
