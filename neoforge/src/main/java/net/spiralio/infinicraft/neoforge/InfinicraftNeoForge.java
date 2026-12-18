package net.spiralio.infinicraft.neoforge;

import net.minecraft.client.gui.screens.Screen;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.ModLoadingContext;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;
import net.spiralio.infinicraft.Infinicraft;
import net.spiralio.infinicraft.client.screen.ModConfigScreen;

@Mod(Infinicraft.MOD_ID)
public final class InfinicraftNeoForge {
    public InfinicraftNeoForge() {
        // Run our common setup.
        Infinicraft.init();
        ModLoadingContext.get().registerExtensionPoint(IConfigScreenFactory.class,
                () -> new IConfigScreenFactory() {
                    @Override
                    public Screen createScreen(ModContainer container, Screen parent) {
                        return ModConfigScreen.create(parent);
                    }
                });
    }
}
