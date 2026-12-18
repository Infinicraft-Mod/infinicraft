package net.spiralio.infinicraft.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderType;

/** Unit cube (0..1 on every axis) shared by the block BER and the block item model. */
public final class CubeGeometry {
    // outward-wound quads: top, bottom, south, north, west, east
    private static final float[][][] FACE_CORNERS = {
            {{0, 1, 1}, {1, 1, 1}, {1, 1, 0}, {0, 1, 0}},
            {{0, 0, 0}, {1, 0, 0}, {1, 0, 1}, {0, 0, 1}},
            {{1, 0, 1}, {1, 1, 1}, {0, 1, 1}, {0, 0, 1}},
            {{0, 0, 0}, {0, 1, 0}, {1, 1, 0}, {1, 0, 0}},
            {{0, 0, 1}, {0, 1, 1}, {0, 1, 0}, {0, 0, 0}},
            {{1, 0, 0}, {1, 1, 0}, {1, 1, 1}, {1, 0, 1}},
    };
    private static final float[][] FACE_NORMALS = {
            {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}, {-1, 0, 0}, {1, 0, 0},
    };
    // top brightest, bottom darkest, sides in between
    private static final int[] FACE_TINTS = {255, 240, 240, 240, 235, 235};
    private static final float[][] FACE_UVS = {{0, 1}, {1, 1}, {1, 0}, {0, 0}};

    private CubeGeometry() {
    }

    public static void submit(SubmitNodeCollector collector, PoseStack poseStack, RenderType renderType,
                              int light, int overlay) {
        collector.submitCustomGeometry(poseStack, renderType, (pose, consumer) -> draw(pose, consumer, light, overlay));
    }

    public static void draw(PoseStack.Pose pose, VertexConsumer consumer, int light, int overlay) {
        for (int face = 0; face < 6; face++) {
            int tint = FACE_TINTS[face];
            float[] normal = FACE_NORMALS[face];
            for (int v = 0; v < 4; v++) {
                float[] corner = FACE_CORNERS[face][v];
                float[] uv = FACE_UVS[v];
                consumer.addVertex(pose, corner[0], corner[1], corner[2])
                        .setColor(tint, tint, tint, 255)
                        .setUv(uv[0], uv[1])
                        .setOverlay(overlay)
                        .setNormal(pose, normal[0], normal[1], normal[2])
                        .setLight(light)
                        .setUv3(0.0f, 0.0f)
                        .setLineWidth(1.0f);
            }
        }
    }
}
