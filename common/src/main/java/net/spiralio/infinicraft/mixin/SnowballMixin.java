package net.spiralio.infinicraft.mixin;

import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.world.entity.projectile.throwableitemprojectile.Snowball;
import net.minecraft.world.item.ItemStack;
import net.spiralio.infinicraft.common.component.ModComponents;
import net.spiralio.infinicraft.common.particle.DefinitionParticleOptions;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Thrown generated items become Snowballs. Their hit poof uses the item's baked
 * atlas sprite, which a special-rendered item does not have (white fallback);
 * use the definition's dynamic-texture particle instead.
 */
@Mixin(Snowball.class)
public abstract class SnowballMixin {
    @Inject(method = "getParticle", at = @At("HEAD"), cancellable = true)
    private void infinicraft$definitionParticle(CallbackInfoReturnable<ParticleOptions> cir) {
        Snowball self = (Snowball) (Object) this;
        ItemStack stack = self.getItem();
        String id = ModComponents.getId(stack).orElse(null);
        if (id != null) {
            cir.setReturnValue(new DefinitionParticleOptions(id));
        }
    }
}
