package net.spiralio.infinicraft.client.particle;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleProvider;
import net.minecraft.client.particle.SpriteSet;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.util.RandomSource;
import net.spiralio.infinicraft.client.texture.DefTextureManager;
import net.spiralio.infinicraft.common.particle.DefinitionParticleOptions;

public final class DefinitionParticleProvider implements ParticleProvider<DefinitionParticleOptions> {
    private final SpriteSet sprites;

    public DefinitionParticleProvider(SpriteSet sprites) {
        this.sprites = sprites;
    }

    @Override
    public Particle createParticle(DefinitionParticleOptions options, ClientLevel level,
                                   double x, double y, double z, double vx, double vy, double vz,
                                   RandomSource random) {
        TextureAtlasSprite sprite = sprites.first();
        return new DefinitionParticle(level, x, y, z, vx, vy, vz,
                DefTextureManager.textureIdFor(options.definitionId()), sprite, random);
    }
}
