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
    private final float u0;
    private final float u1;
    private final float v0;
    private final float v1;

    DefinitionParticle(ClientLevel level, double x, double y, double z,
                       double vx, double vy, double vz, Identifier texture,
                       TextureAtlasSprite sprite, RandomSource random) {
        super(level, x, y, z, vx, vy, vz, sprite);
        this.texture = texture;
        int chunk = 4;
        int ox = random.nextInt(16 / chunk) * chunk;
        int oy = random.nextInt(16 / chunk) * chunk;
        this.u0 = ox / 16.0f;
        this.u1 = (ox + chunk) / 16.0f;
        this.v0 = oy / 16.0f;
        this.v1 = (oy + chunk) / 16.0f;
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
        return u0;
    }

    @Override
    protected float getU1() {
        return u1;
    }

    @Override
    protected float getV0() {
        return v0;
    }

    @Override
    protected float getV1() {
        return v1;
    }
}
