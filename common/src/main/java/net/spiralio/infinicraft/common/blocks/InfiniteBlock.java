package net.spiralio.infinicraft.common.blocks;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.spiralio.infinicraft.common.blocks.entity.InfiniteBlockEntity;
import net.spiralio.infinicraft.common.items.InfiniteItem;
import net.spiralio.infinicraft.common.particle.DefinitionParticleOptions;
import net.spiralio.infinicraft.common.registries.ModRegistries;
import net.spiralio.infinicraft.common.script.GameScriptContext;
import net.spiralio.infinicraft.common.script.ScriptHooks;
import net.spiralio.infinicraft.common.storage.InfinicraftSavedData;
import net.spiralio.infinicraft.core.GeneratedDefinition;

/**
 * The single generated-block type. Per-definition appearance/behavior comes
 * from its BlockEntity's definition (texture via client BER, see Step 7/9).
 * Drops are handled manually (no loot table; BE contents are just the def id).
 */
public class InfiniteBlock extends BaseEntityBlock {

    public InfiniteBlock(BlockBehaviour.Properties properties) {
        super(properties);
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new InfiniteBlockEntity(pos, state);
    }

    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        return createTickerHelper(type, ModRegistries.INFINITE_BLOCK_BE.get(), InfiniteBlockEntity::tick);
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hitResult) {
        if (!level.isClientSide() && level.getBlockEntity(pos) instanceof InfiniteBlockEntity be) {
            GeneratedDefinition def = resolve(be, (ServerLevel) level).orElse(null);
            if (def != null && def.script() != null && def.script().contains("onInteract")) {
                ScriptHooks.runHook(def, "onInteract", new GameScriptContext(level, player, null, pos), null);
                return InteractionResult.SUCCESS;
            }
        }
        return InteractionResult.PASS;
    }

    @Override
    protected void onPlace(BlockState state, Level level, BlockPos pos, BlockState placedBlock, boolean movedByPiston) {
        super.onPlace(state, level, pos, placedBlock, movedByPiston);
        if (!level.isClientSide() && level.getBlockEntity(pos) instanceof InfiniteBlockEntity be) {
            resolve(be, (ServerLevel) level).ifPresent(def ->
                    ScriptHooks.runHook(def, "onPlace", new GameScriptContext(level, null, null, pos), null));
        }
    }

    @Override
    protected ItemStack getCloneItemStack(LevelReader level, BlockPos pos, BlockState state, boolean includeData) {
        if (level instanceof ServerLevel server && level.getBlockEntity(pos) instanceof InfiniteBlockEntity be
                && be.getDefinitionId() != null) {
            return stackForDefinition(server, be.getDefinitionId());
        }
        return super.getCloneItemStack(level, pos, state, includeData);
    }

    @Override
    public BlockState playerWillDestroy(Level level, BlockPos pos, BlockState state, Player player) {
        dropBlockItem(level, pos);
        return super.playerWillDestroy(level, pos, state, player);
    }

    @Override
    public void spawnDestroyByEntityParticles(Level level, Entity entity, BlockPos pos, BlockState state) {
        // Sends the vanilla break level event (break sound) and invisible-model particles.
        super.spawnDestroyByEntityParticles(level, entity, pos, state);
    }

    @Override
    protected void affectNeighborsAfterRemoval(BlockState state, ServerLevel level, BlockPos pos, boolean moved) {
        dropBlockItem(level, pos);
        super.affectNeighborsAfterRemoval(state, level, pos, moved);
    }

    private static void spawnDefinitionParticles(ServerLevel server, BlockPos pos, String defId) {
        server.sendParticles(new DefinitionParticleOptions(defId),
                pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, 24, 0.3, 0.3, 0.3, 0.02);
    }

    private static ItemStack stackForDefinition(ServerLevel level, String defId) {
        return InfinicraftSavedData.get(level).byId(defId)
                .map(d -> InfiniteItem.createStackForDef(1, d))
                .orElseGet(() -> new ItemStack(ModRegistries.INFINITE_BLOCK_ITEM.get(), 1));
    }

    private void dropBlockItem(Level level, BlockPos pos) {
        if (level.isClientSide()) {
            return;
        }
        if (level.getBlockEntity(pos) instanceof InfiniteBlockEntity be && be.getDefinitionId() != null) {
            String defId = be.getDefinitionId();
            be.setDefinitionId(null);
            ItemStack drop;
            if (level instanceof ServerLevel serverLevel) {
                spawnDefinitionParticles(serverLevel, pos, defId);
                drop = stackForDefinition(serverLevel, defId);
            } else {
                drop = new ItemStack(ModRegistries.INFINITE_BLOCK_ITEM.get(), 1);
            }
            ItemEntity entity = new ItemEntity(level, pos.getX() + 0.5, pos.getY() + 1.0, pos.getZ() + 0.5, drop);
            entity.setDefaultPickUpDelay();
            level.addFreshEntity(entity);
        }
    }

    public static java.util.Optional<GeneratedDefinition> resolve(InfiniteBlockEntity be, ServerLevel level) {
        String id = be.getDefinitionId();
        if (id == null) return java.util.Optional.empty();
        return InfinicraftSavedData.get(level).byId(id);
    }
}
