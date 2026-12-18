package net.spiralio.infinicraft.common.component;

import com.mojang.serialization.Codec;
import dev.architectury.registry.registries.DeferredRegister;
import dev.architectury.registry.registries.RegistrySupplier;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.world.item.ItemStack;
import net.spiralio.infinicraft.Infinicraft;

import java.util.Optional;

/** Data components. Item stacks carry only the definition id, never the definition itself. */
public final class ModComponents {
    public static final DeferredRegister<DataComponentType<?>> COMPONENTS =
            DeferredRegister.create(Infinicraft.MOD_ID, Registries.DATA_COMPONENT_TYPE);

    public static final RegistrySupplier<DataComponentType<String>> DEFINITION_ID =
            COMPONENTS.register("definition_id", () -> DataComponentType.<String>builder()
                    .persistent(Codec.STRING)
                    .networkSynchronized(ByteBufCodecs.STRING_UTF8)
                    .build());

    private ModComponents() {
    }

    public static void register() {
        COMPONENTS.register();
    }

    public static DataComponentType<String> definitionId() {
        return DEFINITION_ID.get();
    }

    public static Optional<String> getId(ItemStack stack) {
        return Optional.ofNullable(stack.get(definitionId()));
    }

    public static void setId(ItemStack stack, String id) {
        stack.set(definitionId(), id);
    }
}
