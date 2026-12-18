package net.spiralio.infinicraft.client.particle;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.resources.Identifier;
import net.minecraft.util.RandomSource;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Small textured quad that samples a definition's standalone dynamic texture. */
public final class DefinitionParticle extends SingleQuadParticle {
    private static final Map<Identifier, Layer> LAYERS = new ConcurrentHashMap<>();
    private final Identifier texture;

    DefinitionParticle(ClientLevel level, double x, double y, double z,
                       double vx, double vy, double vz, Identifier texture,
                       TextureAtlasSprite sprite, RandomSource random) {
        super(level, x, y, z, vx, vy, vz, sprite);
        this.texture = texture;
        this.quadSize = 0.08f + random.nextFloat() * 0.08f;
        this.lifetime = 20 + random.nextInt(20);
        this.gravity = 1.0f;
        this.hasPhysics = true;
    }

    @Override
    protected Layer getLayer() {
        return LAYERS.computeIfAbsent(texture, tex -> {
            Layer template = Layer.TRANSLUCENT_TERRAIN;
            return new Layer(template.translucent(), tex, template.pipeline(), template.oitPipelineSet());
        });
    }

    @Override
    protected float getU0() {
        return 0.0f;
    }

    @Override
    protected float getU1() {
        return 1.0f;
    }

    @Override
    protected float getV0() {
        return 0.0f;
    }

    @Override
    protected float getV1() {
        return 1.0f;
    }
}
