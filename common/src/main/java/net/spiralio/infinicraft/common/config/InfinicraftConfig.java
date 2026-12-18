package net.spiralio.infinicraft.common.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import dev.architectury.platform.Platform;
import net.spiralio.infinicraft.Infinicraft;
import net.spiralio.infinicraft.common.ai.GenerationService;
import net.spiralio.infinicraft.common.ai.PresetRegistry;
import net.spiralio.infinicraft.core.FakeProvider;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Server-side configuration (infinicraft-common.json in the platform config
 * folder). On dedicated servers this file is authoritative; clients receive
 * only the policy subset via ServerPolicyPayloads.
 */
public final class InfinicraftConfig {
    public String providerMode = "managed";
    public String managedPresetId = PresetRegistry.DEFAULT_PRESET_ID;
    public String remoteBaseUrl = "http://127.0.0.1:11434";
    public String remoteApiKey = "";
    public String remoteModel = "";
    public boolean disableThinkingKwargs = true;
    public String textureMode = "pixy";
    public String pixyPalette = "endesga32";
    public boolean allowBlocks = true;
    public boolean allowScripts = true;
    public int perPlayerCooldownSeconds = 10;
    public int generationTimeoutSeconds = 120;
    public boolean downloadPresetOnSave = true;

    public static volatile InfinicraftConfig INSTANCE = new InfinicraftConfig();

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    public static Path filePath() {
        return Platform.getConfigFolder().resolve("infinicraft-common.json");
    }

    public static InfinicraftConfig load() {
        Path file = filePath();
        try {
            if (Files.notExists(file)) {
                InfinicraftConfig fresh = new InfinicraftConfig();
                fresh.save();
                return fresh;
            }
            String text = Files.readString(file, StandardCharsets.UTF_8);
            InfinicraftConfig loaded = GSON.fromJson(text, InfinicraftConfig.class);
            if (loaded == null) throw new IllegalStateException("empty config file");
            return loaded;
        } catch (Exception e) {
            Infinicraft.LOGGER.error("Failed to load {} (using defaults): {}", file, e.toString());
            return new InfinicraftConfig();
        }
    }

    public void save() {
        Path file = filePath();
        try {
            if (file.getParent() != null) Files.createDirectories(file.getParent());
            Files.writeString(file, GSON.toJson(this), StandardCharsets.UTF_8);
        } catch (IOException e) {
            Infinicraft.LOGGER.error("Failed to save {}: {}", file, e.toString());
        }
    }

    /** Load config, store as INSTANCE, and apply to GenerationService. Returns the instance. */
    public static InfinicraftConfig loadAndApply() {
        INSTANCE = load();
        INSTANCE.applyToGenerationService();
        return INSTANCE;
    }

    public void applyToGenerationService() {
        GenerationService service = GenerationService.get();
        service.setPerPlayerCooldownSeconds(perPlayerCooldownSeconds);
        switch (providerMode == null ? "" : providerMode) {
            case "managed" -> {
                service.managedProvider().setPreset(managedPresetId);
                service.managedProvider().setReadTimeoutSeconds(generationTimeoutSeconds);
                service.setProvider(service.managedProvider());
            }
            case "remote" -> {
                var remote = service.remoteProvider();
                remote.setBaseUrl(remoteBaseUrl);
                remote.setApiKey(remoteApiKey);
                remote.setModel(remoteModel);
                remote.setDisableThinking(disableThinkingKwargs);
                remote.setReadTimeoutSeconds(generationTimeoutSeconds);
                service.setProvider(remote);
            }
            case "fake" -> service.setProvider(new FakeProvider());
            case "off" -> service.setProvider(new net.spiralio.infinicraft.common.ai.DisabledProvider());
            default -> {
                Infinicraft.LOGGER.warn("Unknown providerMode '{}', using fake", providerMode);
                service.setProvider(new FakeProvider());
            }
        }
        service.setAllowScripts(allowScripts);
        service.setAllowBlocks(allowBlocks);
        switch (textureMode == null ? "" : textureMode) {
            case "pixy" -> service.setTextureProvider(new net.spiralio.infinicraft.common.texture.PixyTextureProvider(
                    service.managedProvider().configRoot().resolve("models").resolve("pixy"), pixyPalette));
            case "procedural", "off" -> service.setTextureProvider(
                    (caption, colorWord, seed) -> net.spiralio.infinicraft.common.texture.ProceduralTextures.generate(colorWord, seed));
            default -> service.setTextureProvider(new net.spiralio.infinicraft.common.texture.BuiltinTextureProvider(
                    service.managedProvider().configRoot().resolve("models").resolve("mini-m-p1")));
        }
    }
}
