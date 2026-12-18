package net.spiralio.infinicraft;

import dev.architectury.event.events.common.LifecycleEvent;
import dev.architectury.event.events.common.PlayerEvent;
import net.spiralio.infinicraft.common.ai.GenerationService;
import net.spiralio.infinicraft.common.command.ModCommands;
import net.spiralio.infinicraft.common.component.ModComponents;
import net.spiralio.infinicraft.common.network.DefinitionPayloads;
import net.spiralio.infinicraft.common.config.InfinicraftConfig;
import net.spiralio.infinicraft.common.network.ServerPolicyPayloads;
import net.spiralio.infinicraft.common.registries.ModRegistries;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class Infinicraft {
    public static final String MOD_ID = "infinicraft";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    private Infinicraft() {
    }

    public static void init() {
        ModComponents.register();
        ModRegistries.register();
        DefinitionPayloads.register();
        ServerPolicyPayloads.register();
        InfinicraftConfig.loadAndApply();
        ModCommands.register();
        PlayerEvent.PLAYER_JOIN.register(player -> {
            DefinitionPayloads.sendAllTo(player);
            ServerPolicyPayloads.sendTo(player);
        });
        LifecycleEvent.SERVER_STOPPING.register(server -> GenerationService.get().shutdown());
        applyDevProviderOverride();
        LOGGER.info("Infinicraft loaded");
    }

    /**
     * Dev-only provider selection via system properties (Step 6 config file
     * takes over normal operation): infinicraft.provider=fake|managed|remote,
     * infinicraft.preset=<preset-id>, infinicraft.remote.url=..., infinicraft.remote.model=...
     */
    private static void applyDevProviderOverride() {
        GenerationService service = GenerationService.get();
        String mode = System.getProperty("infinicraft.provider");
        if (mode != null && !mode.isBlank()) {
            switch (mode) {
                case "fake" -> service.setProvider(new net.spiralio.infinicraft.core.FakeProvider());
                case "managed" -> {
                    String preset = System.getProperty("infinicraft.preset");
                    if (preset != null && !preset.isBlank()) service.managedProvider().setPreset(preset);
                    service.setProvider(service.managedProvider());
                }
                case "remote" -> {
                    service.remoteProvider().setBaseUrl(
                            System.getProperty("infinicraft.remote.url", "http://127.0.0.1:11434"));
                    service.remoteProvider().setModel(
                            System.getProperty("infinicraft.remote.model", ""));
                    service.setProvider(service.remoteProvider());
                }
                default -> LOGGER.warn("Unknown infinicraft.provider '{}', keeping fake provider", mode);
            }
            LOGGER.info("Dev provider override: mode={} active={}", mode, service.provider().id());
        }
        String blockRoot = System.getProperty("infinicraft.blockTextureRoot");
        if (blockRoot != null && !blockRoot.isBlank()) {
            String palette = System.getProperty("infinicraft.blockTexturePalette", "endesga32");
            service.setBlockTextureProvider(new net.spiralio.infinicraft.common.texture.PixyTextureProvider(
                    java.nio.file.Path.of(blockRoot), palette, false));
            LOGGER.info("Dev block texture override: {}", blockRoot);
        }
    }
}
