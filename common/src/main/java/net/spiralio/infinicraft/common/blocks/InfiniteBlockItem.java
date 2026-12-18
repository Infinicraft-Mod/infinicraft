package net.spiralio.infinicraft.common.blocks;

import net.minecraft.network.chat.Component;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.TooltipDisplay;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.block.state.BlockState;
import net.spiralio.infinicraft.common.blocks.entity.InfiniteBlockEntity;
import net.spiralio.infinicraft.common.component.ModComponents;
import net.spiralio.infinicraft.common.items.InfiniteItemSupport;

import java.util.function.Consumer;

/** BlockItem for generated blocks; transfers the definition id to the placed BlockEntity. */
public class InfiniteBlockItem extends BlockItem {

    public InfiniteBlockItem(Block block, Properties properties) {
        super(block, properties);
    }

    @Override
    protected boolean placeBlock(BlockPlaceContext context, BlockState state) {
        boolean placed = super.placeBlock(context, state);
        if (placed) {
            Level level = context.getLevel();
            if (level.getBlockEntity(context.getClickedPos()) instanceof InfiniteBlockEntity be) {
                be.setDefinitionId(ModComponents.getId(context.getItemInHand()).orElse(null));
            }
        }
        return placed;
    }

    @Override
    public Component getName(ItemStack stack) {
        Component display = InfiniteItemSupport.displayName(stack);
        return display != null ? display : super.getName(stack);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, TooltipDisplay display,
                                Consumer<Component> tooltip, TooltipFlag flag) {
        super.appendHoverText(stack, context, display, tooltip, flag);
        InfiniteItemSupport.appendDefinitionTooltip(stack, tooltip);
    }
}
