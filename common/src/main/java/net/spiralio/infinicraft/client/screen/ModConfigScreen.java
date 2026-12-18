package net.spiralio.infinicraft.client.screen;

import me.shedaniel.clothconfig2.api.ConfigBuilder;
import me.shedaniel.clothconfig2.api.ConfigCategory;
import me.shedaniel.clothconfig2.api.ConfigEntryBuilder;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.spiralio.infinicraft.Infinicraft;
import net.spiralio.infinicraft.client.ClientPolicy;
import net.spiralio.infinicraft.common.ai.GenerationService;
import net.spiralio.infinicraft.common.ai.ManagedLlamaProvider;
import net.spiralio.infinicraft.common.ai.PresetRegistry;
import net.spiralio.infinicraft.common.config.InfinicraftConfig;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Infinicraft config screen (Cloth). Provider/texture/world fields are
 * server-owned: on a multiplayer server the whole screen is read-only and
 * shows the synced policy. Downloads run async on save when enabled.
 */
public final class ModConfigScreen {
    private static final AtomicBoolean DOWNLOAD_CANCEL = new AtomicBoolean(false);
    private static final AtomicLong LAST_PROGRESS_MARK = new AtomicLong(-1);

    private ModConfigScreen() {
    }

    private static Component tip(String text) {
        return Component.literal(text);
    }

    public static Screen create(Screen parent) {
        InfinicraftConfig cfg = InfinicraftConfig.INSTANCE;
        boolean[] testConnection = {false};

        ConfigBuilder builder = ConfigBuilder.create()
                .setParentScreen(parent)
                .setTitle(Component.translatable("text.config.infinicraft.title"))
                .setEditable(!ClientPolicy.synchronizedFromServer());
        ConfigEntryBuilder entryBuilder = builder.entryBuilder();

        // ---------------- Provider ----------------
        ConfigCategory provider = builder.getOrCreateCategory(
                Component.translatable("text.config.infinicraft.category.provider"));

        provider.addEntry(entryBuilder.startSelector(
                        Component.translatable("text.config.infinicraft.option.providerMode"),
                        new String[]{"managed", "remote", "fake", "off"}, cfg.providerMode)
                .setSaveConsumer(v -> cfg.providerMode = v)
                .setDefaultValue("managed")
                .setTooltip(tip("Where generated items come from."),
                        tip("managed: the mod downloads and runs a local llama.cpp server with the selected model (no extra software needed)."),
                        tip("remote: use an existing OpenAI-compatible server such as LM Studio, Ollama or llama.cpp."),
                        tip("fake: deterministic offline generator for testing, no AI."),
                        tip("off: disable generation entirely."))
                .build());

        String[] presetIds = PresetRegistry.PRESETS.stream()
                .map(PresetRegistry.Preset::id).toArray(String[]::new);
        provider.addEntry(entryBuilder.startSelector(
                        Component.translatable("text.config.infinicraft.option.managedPreset"),
                        presetIds, cfg.managedPresetId)
                .setSaveConsumer(v -> cfg.managedPresetId = v)
                .setDefaultValue(PresetRegistry.DEFAULT_PRESET_ID)
                .setTooltip(tip("Which GGUF model the managed server downloads and runs."),
                        tip("Larger models are smarter but need more RAM and a bigger one-time download: Lite ~0.5 GB, Balanced ~1.3 GB, Quality ~2.6 GB."),
                        tip("The new preset is used the next time the managed server starts."))
                .build());

        provider.addEntry(entryBuilder.startBooleanToggle(
                        Component.translatable("text.config.infinicraft.option.disableThinking"),
                        cfg.disableThinkingKwargs)
                .setSaveConsumer(v -> cfg.disableThinkingKwargs = v)
                .setDefaultValue(true)
                .setTooltip(tip("Sends enable_thinking=false to Qwen-family models so they answer directly instead of emitting long internal reasoning."),
                        tip("Recommended on. Only turn off if you use a model that requires thinking output."))
                .build());

        provider.addEntry(entryBuilder.startTextDescription(Component.literal(
                "Managed status: " + GenerationService.get().managedProvider().statusLine())).build());

        // ---------------- Remote ----------------
        ConfigCategory remote = builder.getOrCreateCategory(
                Component.translatable("text.config.infinicraft.category.remote"));

        remote.addEntry(entryBuilder.startStrField(
                        Component.translatable("text.config.infinicraft.option.remoteBaseUrl"),
                        cfg.remoteBaseUrl)
                .setSaveConsumer(v -> cfg.remoteBaseUrl = v)
                .setDefaultValue("http://127.0.0.1:11434")
                .setTooltip(tip("Base URL of an OpenAI-compatible endpoint, e.g. http://127.0.0.1:11434 for Ollama or http://127.0.0.1:8080 for llama.cpp."),
                        tip("Only used when provider mode is set to remote."))
                .build());

        remote.addEntry(entryBuilder.startStrField(
                        Component.translatable("text.config.infinicraft.option.remoteApiKey"),
                        cfg.remoteApiKey)
                .setSaveConsumer(v -> cfg.remoteApiKey = v)
                .setDefaultValue("")
                .setTooltip(tip("Bearer token for the remote endpoint. Leave blank for local servers that do not require authentication."))
                .build());

        remote.addEntry(entryBuilder.startStrField(
                        Component.translatable("text.config.infinicraft.option.remoteModel"),
                        cfg.remoteModel)
                .setSaveConsumer(v -> cfg.remoteModel = v)
                .setDefaultValue("")
                .setTooltip(tip("Model name/id to request from the remote endpoint, e.g. qwen2.5:7b. Leave blank to use the endpoint's default model."))
                .build());

        remote.addEntry(entryBuilder.startBooleanToggle(
                        Component.translatable("text.config.infinicraft.option.testConnection"), false)
                .setSaveConsumer(v -> testConnection[0] = v)
                .setDefaultValue(false)
                .setTooltip(tip("When the config is saved, send one tiny test request to the remote endpoint above."),
                        tip("The measured latency or the connection error is reported in chat and the log. This does not permanently change generation settings."))
                .build());

        // ---------------- Textures ----------------
        ConfigCategory textures = builder.getOrCreateCategory(
                Component.translatable("text.config.infinicraft.category.textures"));

        textures.addEntry(entryBuilder.startSelector(
                        Component.translatable("text.config.infinicraft.option.textureMode"),
                        new String[]{"pixy", "builtin", "procedural", "off"}, cfg.textureMode)
                .setSaveConsumer(v -> cfg.textureMode = v)
                .setDefaultValue("pixy")
                .setTooltip(tip("How item and block textures are produced."),
                        tip("pixy (default): detailed 16x16 sprites from the Pixy ONNX models, ~198 MB one-time download."),
                        tip("builtin: smaller mini-pixel-art model, ~17 MB download."),
                        tip("procedural / off: simple generated shading with no download; used automatically if a texture model fails."))
                .build());

        textures.addEntry(entryBuilder.startTextDescription(Component.translatable(
                "text.config.infinicraft.option.textureMode.pixyWarning")).build());

        // ---------------- World policy ----------------
        ConfigCategory world = builder.getOrCreateCategory(
                Component.translatable("text.config.infinicraft.category.world"));

        world.addEntry(entryBuilder.startBooleanToggle(
                        Component.translatable("text.config.infinicraft.option.allowBlocks"), cfg.allowBlocks)
                .setSaveConsumer(v -> cfg.allowBlocks = v)
                .setDefaultValue(true)
                .setTooltip(tip("Allow the AI to produce generated block items."),
                        tip("When off, block results are downgraded to regular items that keep the same name, texture and traits."),
                        tip("Server-authoritative: on a dedicated server the synced server value is used and this screen is read-only."))
                .build());

        world.addEntry(entryBuilder.startBooleanToggle(
                        Component.translatable("text.config.infinicraft.option.allowScripts"), cfg.allowScripts)
                .setSaveConsumer(v -> cfg.allowScripts = v)
                .setDefaultValue(true)
                .setTooltip(tip("Allow generated Lua behavior scripts such as onUse or onTick hooks."),
                        tip("Scripts run fully sandboxed: no file, network or Java access, with strict instruction and time budgets."),
                        tip("When off, only item traits (edible/food, throwable, attack damage) apply. Server-authoritative."))
                .build());

        world.addEntry(entryBuilder.startIntField(
                        Component.translatable("text.config.infinicraft.option.cooldown"),
                        cfg.perPlayerCooldownSeconds)
                .setSaveConsumer(v -> cfg.perPlayerCooldownSeconds = v)
                .setDefaultValue(10)
                .setTooltip(tip("Minimum seconds between manual /infinicraft generate commands for each player."),
                        tip("Automation through the Infinicrafter block is not throttled. Server-authoritative."))
                .build());

        world.addEntry(entryBuilder.startIntField(
                        Component.translatable("text.config.infinicraft.option.generationTimeout"),
                        cfg.generationTimeoutSeconds)
                .setSaveConsumer(v -> cfg.generationTimeoutSeconds = v)
                .setDefaultValue(120)
                .setTooltip(tip("Seconds to wait for a model response or for the managed server to become healthy before reporting an error."),
                        tip("Raise this for slow CPUs or large quality presets."))
                .build());

        if (ClientPolicy.synchronizedFromServer()) {
            world.addEntry(entryBuilder.startTextDescription(Component.translatable(
                    "text.config.infinicraft.option.serverPolicyNote",
                    String.valueOf(ClientPolicy.allowScripts()),
                    String.valueOf(ClientPolicy.allowBlocks()),
                    ClientPolicy.perPlayerCooldownSeconds())).build());
        }

        // ---------------- Downloads ----------------
        ConfigCategory downloads = builder.getOrCreateCategory(
                Component.translatable("text.config.infinicraft.category.downloads"));

        downloads.addEntry(entryBuilder.startBooleanToggle(
                        Component.translatable("text.config.infinicraft.option.downloadPresetNow"),
                        cfg.downloadPresetOnSave)
                .setSaveConsumer(v -> cfg.downloadPresetOnSave = v)
                .setDefaultValue(true)
                .setTooltip(tip("When the config is saved, download llama.cpp and the currently selected preset in the background."),
                        tip("Progress is logged to chat and the game log. Already-downloaded files are verified and skipped, so leaving this on is safe."),
                        tip("Default: on. Turn off to pre-fetch models manually or on a metered connection."))
                .build());

        downloads.addEntry(entryBuilder.startTextDescription(Component.translatable(
                "text.config.infinicraft.option.downloadPresetNow.hint")).build());

        builder.setSavingRunnable(() -> {
            cfg.save();
            if (isSingleplayer()) {
                cfg.applyToGenerationService();
            }
            if (testConnection[0]) {
                testRemoteConnection(cfg);
            }
            if (cfg.downloadPresetOnSave) {
                startPresetDownload(cfg);
            }
        });

        return builder.build();
    }

    private static boolean isSingleplayer() {
        Minecraft mc = Minecraft.getInstance();
        return mc != null && mc.getSingleplayerServer() != null;
    }

    private static void testRemoteConnection(InfinicraftConfig cfg) {
        CompletableFuture.runAsync(() -> {
            var remote = GenerationService.get().remoteProvider();
            var request = new net.spiralio.infinicraft.core.CompletionRequest("Reply OK", "OK", null, 0.0, 1, 0L);
            var savedBase = remote.baseUrl();
            var savedKey = remote.apiKey();
            var savedModel = remote.model();
            remote.setBaseUrl(cfg.remoteBaseUrl);
            remote.setApiKey(cfg.remoteApiKey);
            remote.setModel(cfg.remoteModel);
            remote.setDisableThinking(cfg.disableThinkingKwargs);
            remote.setReadTimeoutSeconds(15);
            long start = System.nanoTime();
            var result = remote.complete(request);
            remote.setBaseUrl(savedBase);
            remote.setApiKey(savedKey);
            remote.setModel(savedModel);
            long ms = (System.nanoTime() - start) / 1_000_000L;
            String message = result.error() == null
                    ? "Infinicraft remote test OK (" + ms + " ms)"
                    : "Infinicraft remote test FAILED: " + result.error();
            Infinicraft.LOGGER.info(message);
            Minecraft mc = Minecraft.getInstance();
            if (mc != null) {
                mc.execute(() -> mc.gui.chatListener().handleSystemMessage(Component.literal(message), false));
            }
        });
    }

    private static void startPresetDownload(InfinicraftConfig cfg) {
        DOWNLOAD_CANCEL.set(false);
        LAST_PROGRESS_MARK.set(-1);
        CompletableFuture.runAsync(() -> {
            ManagedLlamaProvider managed = GenerationService.get().managedProvider();
            managed.setPreset(cfg.managedPresetId);
            ManagedLlamaProvider.ProgressListener progress = (downloaded, total) -> {
                if (total > 0) {
                    long pct = downloaded * 100 / total;
                    long mark = pct / 25;
                    if (mark > LAST_PROGRESS_MARK.get()) {
                        LAST_PROGRESS_MARK.set(mark);
                        Infinicraft.LOGGER.info("Download progress: {}%", pct);
                    }
                }
            };
            boolean ok = managed.ensureInstalled(progress, DOWNLOAD_CANCEL::get)
                    && managed.ensureModel(managed.preset(), progress, DOWNLOAD_CANCEL::get);
            String message = ok
                    ? "Infinicraft preset " + cfg.managedPresetId + " ready"
                    : "Infinicraft preset download FAILED (see log)";
            Infinicraft.LOGGER.info(message);
            Minecraft mc = Minecraft.getInstance();
            if (mc != null) {
                mc.execute(() -> mc.gui.chatListener().handleSystemMessage(Component.literal(message), false));
            }
            if (isSingleplayer()) {
                cfg.applyToGenerationService();
            }
        });
    }
}
