package net.spiralio.infinicraft.client.screen;

import dev.architectury.registry.client.gui.MenuScreenRegistry;
import net.spiralio.infinicraft.common.registries.ModRegistries;

import net.spiralio.infinicraft.common.network.DefinitionSyncHooks;

/** Client-only screen registration; called from loader client entrypoints only. */
public final class ModScreens {
    private ModScreens() {
    }

    public static void register() {
        MenuScreenRegistry.registerScreenFactory(ModRegistries.INFINICRAFTER_MENU.get(), InfinicrafterScreen::new);
        DefinitionSyncHooks.set(net.spiralio.infinicraft.client.texture.DefTextureManager::refreshAll);
        dev.architectury.registry.ReloadListenerRegistry.register(
                net.minecraft.server.packs.PackType.CLIENT_RESOURCES,
                (sharedState, executor, preparationBarrier, reloadExecutor) ->
                        preparationBarrier.wait(sharedState).thenRunAsync(() -> {
                            net.spiralio.infinicraft.client.texture.DefTextureManager.markReloaded();
                            net.spiralio.infinicraft.client.texture.DefTextureManager.refreshAll();
                        }, reloadExecutor),
                net.minecraft.resources.Identifier.fromNamespaceAndPath(
                        net.spiralio.infinicraft.Infinicraft.MOD_ID, "def_textures"));
        dev.architectury.registry.client.rendering.BlockEntityRendererRegistry.register(net.spiralio.infinicraft.common.registries.ModRegistries.INFINITE_BLOCK_BE.get(), ctx -> new net.spiralio.infinicraft.client.render.InfiniteBlockRenderer());
    }
}
