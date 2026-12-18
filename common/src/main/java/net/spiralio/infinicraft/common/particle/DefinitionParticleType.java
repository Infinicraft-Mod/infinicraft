package net.spiralio.infinicraft.common.particle;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.particles.ParticleType;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;

public class DefinitionParticleType extends ParticleType<DefinitionParticleOptions> {
    public DefinitionParticleType() {
        super(false);
    }

    @Override
    public MapCodec<DefinitionParticleOptions> codec() {
        return DefinitionParticleOptions.CODEC;
    }

    @Override
    public StreamCodec<? super RegistryFriendlyByteBuf, DefinitionParticleOptions> streamCodec() {
        return DefinitionParticleOptions.STREAM_CODEC;
    }
}
