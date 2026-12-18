package net.spiralio.infinicraft.client.screen;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Inventory;
import net.spiralio.infinicraft.Infinicraft;
import net.spiralio.infinicraft.common.menu.InfinicrafterMenu;

public class InfinicrafterScreen extends AbstractContainerScreen<InfinicrafterMenu> {
    private static final Identifier TEXTURE =
            Identifier.fromNamespaceAndPath(Infinicraft.MOD_ID, "textures/gui/infinicrafter.png");

    private int shine = 0;
    private static final int MAX_SHINE = 22;

    public InfinicrafterScreen(InfinicrafterMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
    }

    @Override
    protected void init() {
        super.init();
        titleLabelY = 1000;
        inventoryLabelY = 1000;
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        super.extractBackground(graphics, mouseX, mouseY, partialTick);
        graphics.blit(RenderPipelines.GUI_TEXTURED, TEXTURE, leftPos, topPos, 0f, 0f,
                imageWidth, imageHeight, 256, 256);

        if (menu.isCrafting()) {
            int slownessModifier = 3;
            int shineSize = 5;
            int realShine = shine / slownessModifier;
            graphics.blit(RenderPipelines.GUI_TEXTURED, TEXTURE, leftPos + 93, topPos + 35, 176f, 0f, 22, 16, 256, 256);
            int w = Math.min(realShine, shineSize);
            if (w > 0) {
                int offset = Math.max(0, realShine - shineSize);
                graphics.blit(RenderPipelines.GUI_TEXTURED, TEXTURE, leftPos + 93 + offset, topPos + 35,
                        176f + offset, 16f, w, 16, 256, 256);
            }
            shine++;
            if (shine > (MAX_SHINE + shineSize) * slownessModifier) shine = 0;
        }
    }
}
