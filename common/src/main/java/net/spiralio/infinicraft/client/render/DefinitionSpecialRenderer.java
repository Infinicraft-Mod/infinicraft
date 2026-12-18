package net.spiralio.infinicraft.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.serialization.MapCodec;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.special.SpecialModelRenderer;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.spiralio.infinicraft.client.ClientDefinitions;
import net.spiralio.infinicraft.client.texture.DefTextureManager;
import net.spiralio.infinicraft.common.component.ModComponents;
import net.spiralio.infinicraft.core.GeneratedDefinition;
import org.joml.Vector3f;
import org.joml.Vector3fc;

import java.util.function.Consumer;

/**
 * Dynamic item sprite. Draws the definition's standalone TextureManager
 * texture as a flat item quad (same geometry as vanilla item/generated:
 * 0..1 x 0..1, z 7.5/16..8.5/16) plus 1px side faces around the opaque
 * silhouette, mirroring ItemModelGenerator's extruded sprite.
 */
public final class DefinitionSpecialRenderer implements SpecialModelRenderer<DefinitionSpecialRenderer.Argument> {
    public static final Identifier TYPE_ID = Identifier.fromNamespaceAndPath("infinicraft", "definition");
    private static final float Z_BACK = 7.5f / 16.0f;
    private static final float Z_FRONT = 8.5f / 16.0f;
    private static final int ALPHA_CUTOFF = 128;

    public record Argument(Identifier texture, byte[] rgba) {
    }

    @Override
    public Argument extractArgument(ItemStack stack) {
        java.util.Optional<String> id = ModComponents.getId(stack);
        if (id.isEmpty()) {
            return new Argument(DefTextureManager.WHITE_ID, null);
        }
        byte[] rgba = ClientDefinitions.get(id.get())
                .map(GeneratedDefinition::textureRgba)
                .orElse(null);
        return new Argument(DefTextureManager.textureIdFor(id.get()), rgba);
    }

    @Override
    public void getExtents(Consumer<Vector3fc> consumer) {
        for (int x = 0; x <= 1; x++) {
            for (int y = 0; y <= 1; y++) {
                consumer.accept(new Vector3f(x, y, Z_BACK));
                consumer.accept(new Vector3f(x, y, Z_FRONT));
            }
        }
    }

    @Override
    public void submit(Argument argument, PoseStack poseStack, SubmitNodeCollector collector,
                       int lightCoords, int overlayCoords, boolean hasFoil, int outlineColor) {
        collector.submitCustomGeometry(poseStack, RenderTypes.itemCutout(argument.texture()), (pose, consumer) -> {
            quad(pose, consumer, Z_FRONT, 1.0f, lightCoords, overlayCoords, false);
            quad(pose, consumer, Z_BACK, -1.0f, lightCoords, overlayCoords, true);
            if (argument.rgba() != null && argument.rgba().length >= 16 * 16 * 4) {
                silhouetteSides(pose, consumer, argument.rgba(), lightCoords, overlayCoords);
            }
        });
    }

    private static void quad(PoseStack.Pose pose, VertexConsumer consumer, float z, float normalZ,
                             int light, int overlay, boolean back) {
        if (!back) {
            vertex(pose, consumer, 0, 0, z, 0, 1, normalZ, light, overlay);
            vertex(pose, consumer, 1, 0, z, 1, 1, normalZ, light, overlay);
            vertex(pose, consumer, 1, 1, z, 1, 0, normalZ, light, overlay);
            vertex(pose, consumer, 0, 1, z, 0, 0, normalZ, light, overlay);
        } else {
            vertex(pose, consumer, 0, 0, z, 1, 1, normalZ, light, overlay);
            vertex(pose, consumer, 0, 1, z, 1, 0, normalZ, light, overlay);
            vertex(pose, consumer, 1, 1, z, 0, 0, normalZ, light, overlay);
            vertex(pose, consumer, 1, 0, z, 0, 1, normalZ, light, overlay);
        }
    }

    private static void vertex(PoseStack.Pose pose, VertexConsumer consumer, float x, float y, float z,
                               float u, float v, float normalZ, int light, int overlay) {
        vertex(pose, consumer, x, y, z, u, v, 0.0f, 0.0f, normalZ, light, overlay);
    }

    private static void vertex(PoseStack.Pose pose, VertexConsumer consumer, float x, float y, float z,
                               float u, float v, float nx, float ny, float nz, int light, int overlay) {
        consumer.addVertex(pose, x, y, z)
                .setColor(255, 255, 255, 255)
                .setUv(u, v)
                .setOverlay(overlay)
                .setNormal(pose, nx, ny, nz)
                .setLight(light)
                .setUv3(0.0f, 0.0f)
                .setLineWidth(1.0f);
    }

    /** 1px side faces around every opaque/transparent boundary of the sprite. */
    private static void silhouetteSides(PoseStack.Pose pose, VertexConsumer consumer, byte[] rgba,
                                        int light, int overlay) {
        for (int py = 0; py < 16; py++) {
            for (int px = 0; px < 16; px++) {
                if (alpha(rgba, px, py) < ALPHA_CUTOFF) continue;
                float u = (px + 0.5f) / 16.0f;
                float v = (py + 0.5f) / 16.0f;
                float x0 = px / 16.0f;
                float x1 = (px + 1) / 16.0f;
                float y0 = 1.0f - (py + 1) / 16.0f;
                float y1 = 1.0f - py / 16.0f;
                if (transparent(rgba, px, py - 1)) {
                    sideQuad(pose, consumer, x0, y1, Z_BACK, x0, y1, Z_FRONT,
                            x1, y1, Z_FRONT, x1, y1, Z_BACK, u, v, 0, 1, 0, light, overlay);
                }
                if (transparent(rgba, px, py + 1)) {
                    sideQuad(pose, consumer, x0, y0, Z_FRONT, x0, y0, Z_BACK,
                            x1, y0, Z_BACK, x1, y0, Z_FRONT, u, v, 0, -1, 0, light, overlay);
                }
                if (transparent(rgba, px - 1, py)) {
                    sideQuad(pose, consumer, x0, y0, Z_BACK, x0, y0, Z_FRONT,
                            x0, y1, Z_FRONT, x0, y1, Z_BACK, u, v, -1, 0, 0, light, overlay);
                }
                if (transparent(rgba, px + 1, py)) {
                    sideQuad(pose, consumer, x1, y0, Z_FRONT, x1, y0, Z_BACK,
                            x1, y1, Z_BACK, x1, y1, Z_FRONT, u, v, 1, 0, 0, light, overlay);
                }
            }
        }
    }

    private static int alpha(byte[] rgba, int px, int py) {
        return rgba[(py * 16 + px) * 4 + 3] & 0xFF;
    }

    private static boolean transparent(byte[] rgba, int px, int py) {
        if (px < 0 || py < 0 || px >= 16 || py >= 16) return true;
        return alpha(rgba, px, py) < ALPHA_CUTOFF;
    }

    private static void sideQuad(PoseStack.Pose pose, VertexConsumer consumer,
                                 float x0, float y0, float z0, float x1, float y1, float z1,
                                 float x2, float y2, float z2, float x3, float y3, float z3,
                                 float u, float v, float nx, float ny, float nz, int light, int overlay) {
        vertex(pose, consumer, x0, y0, z0, u, v, nx, ny, nz, light, overlay);
        vertex(pose, consumer, x1, y1, z1, u, v, nx, ny, nz, light, overlay);
        vertex(pose, consumer, x2, y2, z2, u, v, nx, ny, nz, light, overlay);
        vertex(pose, consumer, x3, y3, z3, u, v, nx, ny, nz, light, overlay);
    }

    /** JSON: {"type": "infinicraft:definition"} (no fields). */
    public record Unbaked() implements SpecialModelRenderer.Unbaked<Argument> {
        public static final MapCodec<Unbaked> MAP_CODEC = MapCodec.unit(new Unbaked());

        @Override
        public MapCodec<? extends Unbaked> type() {
            return MAP_CODEC;
        }

        @Override
        public SpecialModelRenderer<Argument> bake(BakingContext context) {
            return new DefinitionSpecialRenderer();
        }
    }
}
