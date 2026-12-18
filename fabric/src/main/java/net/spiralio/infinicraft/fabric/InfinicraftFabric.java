package net.spiralio.infinicraft.fabric;

import net.fabricmc.api.ModInitializer;

import net.spiralio.infinicraft.Infinicraft;

public final class InfinicraftFabric implements ModInitializer {
    @Override
    public void onInitialize() {
        // This code runs as soon as Minecraft is in a mod-load-ready state.
        // However, some things (like resources) may still be uninitialized.
        // Proceed with mild caution.

        // Run our common setup.
        Infinicraft.init();
    }
}
