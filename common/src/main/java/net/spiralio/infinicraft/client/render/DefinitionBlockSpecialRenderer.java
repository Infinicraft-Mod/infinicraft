package net.spiralio.infinicraft.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.serialization.MapCodec;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.special.SpecialModelRenderer;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.spiralio.infinicraft.client.texture.DefTextureManager;
import net.spiralio.infinicraft.common.component.ModComponents;
import org.joml.Vector3f;
import org.joml.Vector3fc;

import java.util.function.Consumer;

/**
 * 3D block-item form of a generated block: draws the definition texture as a
 * unit cube using the block display transforms of its base model. Registered as
 * infinicraft:definition_block and used by items/infinite_block.json.
 *
 * The argument is the definition id, not a texture id: resolving the texture in
 * submit keeps item entities correct after a definition sync or reload.
 */
public final class DefinitionBlockSpecialRenderer implements SpecialModelRenderer<String> {
    public static final Identifier TYPE_ID = Identifier.fromNamespaceAndPath("infinicraft", "definition_block");

    @Override
    public String extractArgument(ItemStack stack) {
        return ModComponents.getId(stack).orElse("");
    }

    @Override
    public void getExtents(Consumer<Vector3fc> consumer) {
        for (int x = 0; x <= 1; x++) {
            for (int y = 0; y <= 1; y++) {
                for (int z = 0; z <= 1; z++) {
                    consumer.accept(new Vector3f(x, y, z));
                }
            }
        }
    }

    @Override
    public void submit(String definitionId, PoseStack poseStack, SubmitNodeCollector collector,
                       int lightCoords, int overlayCoords, boolean hasFoil, int outlineColor) {
        Identifier texture = definitionId.isEmpty()
                ? DefTextureManager.WHITE_ID
                : DefTextureManager.textureIdFor(definitionId);
        CubeGeometry.submit(collector, poseStack, RenderTypes.itemCutout(texture), lightCoords, overlayCoords);
    }

    /** JSON: {"type": "infinicraft:definition_block"} (no fields). */
    public record Unbaked() implements SpecialModelRenderer.Unbaked<String> {
        public static final MapCodec<Unbaked> MAP_CODEC = MapCodec.unit(new Unbaked());

        @Override
        public MapCodec<? extends Unbaked> type() {
            return MAP_CODEC;
        }

        @Override
        public SpecialModelRenderer<String> bake(BakingContext context) {
            return new DefinitionBlockSpecialRenderer();
        }
    }
}
