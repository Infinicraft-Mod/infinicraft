package net.spiralio.infinicraft.fabric.client;

import net.fabricmc.api.ClientModInitializer;
import net.spiralio.infinicraft.client.screen.ModScreens;

public final class InfinicraftFabricClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        FabricSpecialModelRendererRegistrar.register();
        net.fabricmc.fabric.api.client.particle.v1.ParticleProviderRegistry.getInstance().register(
                net.spiralio.infinicraft.common.registries.ModRegistries.DEFINITION_PARTICLE.get(),
                sprites -> new net.spiralio.infinicraft.client.particle.DefinitionParticleProvider(sprites));
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK
                .register(net.spiralio.infinicraft.client.SelfTest::onTick);
        ModScreens.register();
    }
}
