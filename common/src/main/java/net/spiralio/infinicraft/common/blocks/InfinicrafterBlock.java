package net.spiralio.infinicraft.common.blocks;

import dev.architectury.registry.menu.MenuRegistry;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.spiralio.infinicraft.common.blocks.entity.InfinicrafterBlockEntity;
import net.spiralio.infinicraft.common.registries.ModRegistries;

public class InfinicrafterBlock extends BaseEntityBlock {

    public InfinicrafterBlock(BlockBehaviour.Properties properties) {
        super(properties);
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new InfinicrafterBlockEntity(pos, state);
    }

    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        return createTickerHelper(type, ModRegistries.INFINICRAFTER_BE.get(), InfinicrafterBlockEntity::tick);
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hitResult) {
        if (!level.isClientSide() && player instanceof ServerPlayer serverPlayer
                && level.getBlockEntity(pos) instanceof InfinicrafterBlockEntity be) {
            MenuRegistry.openExtendedMenu(serverPlayer, be);
        }
        return InteractionResult.SUCCESS;
    }

    @Override
    public BlockState playerWillDestroy(Level level, BlockPos pos, BlockState state, Player player) {
        dropContents(level, pos);
        return super.playerWillDestroy(level, pos, state, player);
    }

    @Override
    protected void affectNeighborsAfterRemoval(BlockState state, ServerLevel level, BlockPos pos, boolean moved) {
        dropContents(level, pos);
        super.affectNeighborsAfterRemoval(state, level, pos, moved);
    }

    private void dropContents(Level level, BlockPos pos) {
        if (level.getBlockEntity(pos) instanceof InfinicrafterBlockEntity be) {
            for (int i = 0; i < be.getContainerSize(); i++) {
                ItemStack stack = be.getItem(i);
                if (!stack.isEmpty()) {
                    be.setItem(i, ItemStack.EMPTY);
                    ItemEntity entity = new ItemEntity(level, pos.getX() + 0.5, pos.getY() + 1.0, pos.getZ() + 0.5, stack);
                    entity.setDefaultPickUpDelay();
                    level.addFreshEntity(entity);
                }
            }
            be.setChanged();
        }
    }
}
