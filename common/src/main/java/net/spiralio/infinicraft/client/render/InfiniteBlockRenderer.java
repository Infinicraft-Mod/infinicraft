package net.spiralio.infinicraft.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.world.phys.Vec3;
import net.spiralio.infinicraft.client.texture.DefTextureManager;
import net.spiralio.infinicraft.common.blocks.entity.InfiniteBlockEntity;

/**
 * Renders the generated-block cube with the definition texture (standalone
 * TextureManager texture registered by DefTextureManager, alpha preserved).
 */
public class InfiniteBlockRenderer implements BlockEntityRenderer<InfiniteBlockEntity, InfiniteBlockRenderer.State> {

    public static class State extends BlockEntityRenderState {
        public Identifier texture;
    }



    @Override
    public State createRenderState() {
        return new State();
    }

    @Override
    public void extractRenderState(InfiniteBlockEntity blockEntity, State state, float partialTick,
                                   Vec3 cameraPosition, ModelFeatureRenderer.CrumblingOverlay crumblingOverlay) {
        BlockEntityRenderState.extractBase(blockEntity, state, crumblingOverlay);
        int light = state.lightCoords;
        if (light == 0 && blockEntity.getLevel() != null) {
            for (Direction direction : Direction.values()) {
                light = Math.max(light, LightCoordsUtil.getLightCoords(
                        blockEntity.getLevel(), state.blockPos.relative(direction)));
            }
        }
        if (light == 0) {
            light = LightCoordsUtil.pack(15, 15);
        }
        state.lightCoords = light;
        state.texture = DefTextureManager.textureIdFor(blockEntity.getDefinitionId());
    }

    @Override
    public void submit(State state, PoseStack poseStack, SubmitNodeCollector collector, CameraRenderState cameraState) {
        if (state.texture == null) return;
        CubeGeometry.submit(collector, poseStack, RenderTypes.entityCutout(state.texture),
                state.lightCoords, OverlayTexture.NO_OVERLAY);
        if (state.breakProgress != null) {
            DestroyOverlay.submit(collector, poseStack, state.breakProgress.progress(), state.lightCoords);
        }
    }
}
