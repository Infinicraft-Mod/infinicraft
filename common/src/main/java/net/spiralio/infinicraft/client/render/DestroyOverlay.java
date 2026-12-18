package net.spiralio.infinicraft.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.Identifier;

/**
 * Block-breaking crack overlay for the BER cube. The block model is invisible,
 * so vanilla's destroy pass has nothing to draw on; this reproduces it from
 * BlockEntityRenderState.breakProgress using the block-atlas destroy sprites.
 */
public final class DestroyOverlay {
    private static final float SCALE = 1.002f;
    private static final float[][][] CORNERS = {
            {{0, 1, 1}, {1, 1, 1}, {1, 1, 0}, {0, 1, 0}},
            {{0, 0, 0}, {1, 0, 0}, {1, 0, 1}, {0, 0, 1}},
            {{1, 0, 1}, {1, 1, 1}, {0, 1, 1}, {0, 0, 1}},
            {{0, 0, 0}, {0, 1, 0}, {1, 1, 0}, {1, 0, 0}},
            {{0, 0, 1}, {0, 1, 1}, {0, 1, 0}, {0, 0, 0}},
            {{1, 0, 0}, {1, 1, 0}, {1, 1, 1}, {1, 0, 1}},
    };
    private static final float[][] NORMALS = {
            {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}, {-1, 0, 0}, {1, 0, 0},
    };
    private static final float[][] UVS = {{0, 1}, {1, 1}, {1, 0}, {0, 0}};

    private DestroyOverlay() {
    }

    public static void submit(SubmitNodeCollector collector, PoseStack poseStack, int stage, int light) {
        if (stage < 0) {
            return;
        }
        TextureAtlas atlas = (TextureAtlas) Minecraft.getInstance().getTextureManager()
                .getTexture(TextureAtlas.LOCATION_BLOCKS);
        TextureAtlasSprite sprite = atlas.getSprite(
                Identifier.withDefaultNamespace("block/destroy_stage_" + Math.min(stage, 9)));
        collector.submitCustomGeometry(poseStack, RenderTypes.crumbling(TextureAtlas.LOCATION_BLOCKS),
                (pose, consumer) -> draw(pose, consumer, sprite, light));
    }

    private static void draw(PoseStack.Pose pose, VertexConsumer consumer, TextureAtlasSprite sprite, int light) {
        float u0 = sprite.getU0();
        float u1 = sprite.getU1();
        float v0 = sprite.getV0();
        float v1 = sprite.getV1();
        for (int face = 0; face < 6; face++) {
            float[] normal = NORMALS[face];
            for (int v = 0; v < 4; v++) {
                float[] corner = CORNERS[face][v];
                float x = 0.5f + (corner[0] - 0.5f) * SCALE;
                float y = 0.5f + (corner[1] - 0.5f) * SCALE;
                float z = 0.5f + (corner[2] - 0.5f) * SCALE;
                consumer.addVertex(pose, x, y, z)
                        .setColor(255, 255, 255, 255)
                        .setUv(u0 + (u1 - u0) * UVS[v][0], v0 + (v1 - v0) * UVS[v][1])
                        .setOverlay(OverlayTexture.NO_OVERLAY)
                        .setNormal(pose, normal[0], normal[1], normal[2])
                        .setLight(light);
            }
        }
    }
}
