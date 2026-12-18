package net.spiralio.infinicraft.common.registries;

import dev.architectury.registry.registries.DeferredRegister;
import dev.architectury.registry.registries.RegistrySupplier;
import net.minecraft.core.particles.ParticleType;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.spiralio.infinicraft.Infinicraft;
import net.spiralio.infinicraft.common.blocks.InfinicrafterBlock;
import net.spiralio.infinicraft.common.blocks.InfiniteBlock;
import net.spiralio.infinicraft.common.blocks.InfiniteBlockItem;
import net.spiralio.infinicraft.common.blocks.entity.InfiniteBlockEntity;
import net.spiralio.infinicraft.common.blocks.entity.InfinicrafterBlockEntity;
import net.spiralio.infinicraft.common.items.InfiniteItem;
import net.spiralio.infinicraft.common.menu.InfinicrafterMenu;
import net.spiralio.infinicraft.common.particle.DefinitionParticleType;
import dev.architectury.registry.menu.MenuRegistry;

import java.util.Set;

public final class ModRegistries {
    public static final DeferredRegister<Block> BLOCKS =
            DeferredRegister.create(Infinicraft.MOD_ID, Registries.BLOCK);
    public static final DeferredRegister<Item> ITEMS =
            DeferredRegister.create(Infinicraft.MOD_ID, Registries.ITEM);
    public static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITY_TYPES =
            DeferredRegister.create(Infinicraft.MOD_ID, Registries.BLOCK_ENTITY_TYPE);
    public static final DeferredRegister<MenuType<?>> MENUS =
            DeferredRegister.create(Infinicraft.MOD_ID, Registries.MENU);
    public static final DeferredRegister<ParticleType<?>> PARTICLE_TYPES =
            DeferredRegister.create(Infinicraft.MOD_ID, Registries.PARTICLE_TYPE);

    public static final RegistrySupplier<DefinitionParticleType> DEFINITION_PARTICLE =
            PARTICLE_TYPES.register("definition", DefinitionParticleType::new);

    public static final RegistrySupplier<Block> INFINICRAFTER_BLOCK = BLOCKS.register("infinicrafter",
            () -> new InfinicrafterBlock(BlockBehaviour.Properties.of().strength(2.0F, 6.0F).sound(net.minecraft.world.level.block.SoundType.STONE)
                    .setId(ResourceKey.create(Registries.BLOCK,
                            Identifier.fromNamespaceAndPath(Infinicraft.MOD_ID, "infinicrafter")))));

    public static final RegistrySupplier<BlockEntityType<InfinicrafterBlockEntity>> INFINICRAFTER_BE =
            BLOCK_ENTITY_TYPES.register("infinicrafter",
                    () -> new BlockEntityType<InfinicrafterBlockEntity>(InfinicrafterBlockEntity::new,
                            Set.of(INFINICRAFTER_BLOCK.get())));

    public static final RegistrySupplier<Item> INFINICRAFTER_ITEM = ITEMS.register("infinicrafter",
            () -> new BlockItem(INFINICRAFTER_BLOCK.get(), new Item.Properties()
                    .setId(ResourceKey.create(Registries.ITEM,
                            Identifier.fromNamespaceAndPath(Infinicraft.MOD_ID, "infinicrafter")))));

    public static final RegistrySupplier<InfiniteItem> INFINITE_ITEM = ITEMS.register("infinite_item",
            () -> new InfiniteItem(new Item.Properties()
                    .setId(ResourceKey.create(Registries.ITEM,
                            Identifier.fromNamespaceAndPath(Infinicraft.MOD_ID, "infinite_item")))));

    public static final RegistrySupplier<MenuType<InfinicrafterMenu>> INFINICRAFTER_MENU = MENUS.register("infinicrafter",
            () -> MenuRegistry.ofExtended((syncId, inventory, buf) -> new InfinicrafterMenu(syncId, inventory, buf.readBlockPos())));

    public static final RegistrySupplier<net.minecraft.world.level.block.Block> INFINITE_BLOCK = BLOCKS.register("infinite_block",
            () -> new InfiniteBlock(BlockBehaviour.Properties.of().strength(2.0F, 6.0F).sound(net.minecraft.world.level.block.SoundType.STONE)
                    .setId(ResourceKey.create(Registries.BLOCK,
                            Identifier.fromNamespaceAndPath(Infinicraft.MOD_ID, "infinite_block")))));

    public static final RegistrySupplier<net.minecraft.world.level.block.entity.BlockEntityType<net.spiralio.infinicraft.common.blocks.entity.InfiniteBlockEntity>> INFINITE_BLOCK_BE = BLOCK_ENTITY_TYPES.register("infinite_block",
            () -> new BlockEntityType(InfiniteBlockEntity::new, Set.of(INFINITE_BLOCK.get())));

    public static final RegistrySupplier<net.minecraft.world.item.Item> INFINITE_BLOCK_ITEM = ITEMS.register("infinite_block",
            () -> new InfiniteBlockItem(INFINITE_BLOCK.get(), new Item.Properties()
                    .setId(ResourceKey.create(Registries.ITEM,
                            Identifier.fromNamespaceAndPath(Infinicraft.MOD_ID, "infinite_block")))));
    private ModRegistries() {
    }

    public static void register() {
        BLOCKS.register();
        ITEMS.register();
        BLOCK_ENTITY_TYPES.register();
        MENUS.register();
        PARTICLE_TYPES.register();
    }
}
