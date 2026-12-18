package net.spiralio.infinicraft.common.particle;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleType;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.spiralio.infinicraft.common.registries.ModRegistries;

/** Carries the definition id so the client can bind that definition's dynamic texture. */
public record DefinitionParticleOptions(String definitionId) implements ParticleOptions {
    public static final MapCodec<DefinitionParticleOptions> CODEC = RecordCodecBuilder.mapCodec(inst ->
            inst.group(Codec.STRING.fieldOf("definition").forGetter(DefinitionParticleOptions::definitionId))
                    .apply(inst, DefinitionParticleOptions::new));

    public static final StreamCodec<RegistryFriendlyByteBuf, DefinitionParticleOptions> STREAM_CODEC =
            StreamCodec.composite(ByteBufCodecs.STRING_UTF8, DefinitionParticleOptions::definitionId,
                    DefinitionParticleOptions::new);

    @Override
    public ParticleType<?> getType() {
        return ModRegistries.DEFINITION_PARTICLE.get();
    }
}
