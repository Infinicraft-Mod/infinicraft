package net.spiralio.infinicraft.neoforge;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.client.event.RegisterSpecialModelRendererEvent;
import net.spiralio.infinicraft.client.render.DefinitionBlockSpecialRenderer;
import net.spiralio.infinicraft.client.render.DefinitionSpecialRenderer;
import net.spiralio.infinicraft.client.screen.ModScreens;

@EventBusSubscriber(value = Dist.CLIENT)
public final class InfinicraftNeoForgeClient {
    private InfinicraftNeoForgeClient() {
    }

    @SubscribeEvent
    public static void onClientSetup(FMLClientSetupEvent event) {
        ModScreens.register();
    }

    @SubscribeEvent
    public static void onRegisterMenuScreens(net.neoforged.neoforge.client.event.RegisterMenuScreensEvent event) {
        event.register(net.spiralio.infinicraft.common.registries.ModRegistries.INFINICRAFTER_MENU.get(),
                net.spiralio.infinicraft.client.screen.InfinicrafterScreen::new);
    }

    @SubscribeEvent
    public static void onRegisterParticleProviders(
            net.neoforged.neoforge.client.event.RegisterParticleProvidersEvent event) {
        event.registerSpriteSet(net.spiralio.infinicraft.common.registries.ModRegistries.DEFINITION_PARTICLE.get(),
                net.spiralio.infinicraft.client.particle.DefinitionParticleProvider::new);
    }

    @SubscribeEvent
    public static void onRegisterSpecialModelRenderers(RegisterSpecialModelRendererEvent event) {
        event.register(DefinitionSpecialRenderer.TYPE_ID, DefinitionSpecialRenderer.Unbaked.MAP_CODEC);
        event.register(DefinitionBlockSpecialRenderer.TYPE_ID, DefinitionBlockSpecialRenderer.Unbaked.MAP_CODEC);
    }
}
