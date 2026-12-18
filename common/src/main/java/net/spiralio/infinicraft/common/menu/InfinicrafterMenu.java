package net.spiralio.infinicraft.common.menu;

import net.minecraft.core.BlockPos;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.SimpleContainerData;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.spiralio.infinicraft.common.blocks.entity.InfinicrafterBlockEntity;
import net.spiralio.infinicraft.common.registries.ModRegistries;

public class InfinicrafterMenu extends AbstractContainerMenu {
    private final InfinicrafterBlockEntity blockEntity;
    private final Container container;
    private final SimpleContainerData data;
    private final BlockPos blockPos;

    public InfinicrafterMenu(int syncId, Inventory playerInventory, InfinicrafterBlockEntity blockEntity) {
        super(ModRegistries.INFINICRAFTER_MENU.get(), syncId);
        this.blockEntity = blockEntity;
        this.container = blockEntity;
        this.data = blockEntity.getData();
        this.blockPos = blockEntity.getBlockPos();
        initSlots(playerInventory);
    }

    public InfinicrafterMenu(int syncId, Inventory playerInventory, BlockPos pos) {
        super(ModRegistries.INFINICRAFTER_MENU.get(), syncId);
        BlockEntity found = playerInventory.player.level().getBlockEntity(pos);
        if (found instanceof InfinicrafterBlockEntity be) {
            this.blockEntity = be;
            this.container = be;
            this.data = be.getData();
        } else {
            this.blockEntity = null;
            this.container = new SimpleContainer(3);
            this.data = new SimpleContainerData(1);
        }
        this.blockPos = pos;
        initSlots(playerInventory);
    }

    private void initSlots(Inventory playerInventory) {
        addSlot(new Slot(container, InfinicrafterBlockEntity.INPUT_ONE, 27, 35));
        addSlot(new Slot(container, InfinicrafterBlockEntity.INPUT_TWO, 68, 35));
        addSlot(new Slot(container, InfinicrafterBlockEntity.OUTPUT, 129, 35) {
            @Override
            public boolean mayPlace(ItemStack stack) {
                return false;
            }
        });
        addStandardInventorySlots(playerInventory, 8, 84);
        addDataSlots(data);
    }

    public boolean isCrafting() {
        return data.get(0) == 1;
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        ItemStack newStack = ItemStack.EMPTY;
        Slot slot = slots.get(index);
        if (slot != null && slot.hasItem()) {
            ItemStack original = slot.getItem();
            newStack = original.copy();
            int machineSlots = 3;
            if (index < machineSlots) {
                if (!moveItemStackTo(original, machineSlots, slots.size(), true)) {
                    return ItemStack.EMPTY;
                }
            } else if (!moveItemStackTo(original, 0, machineSlots, false)) {
                return ItemStack.EMPTY;
            }
            if (original.isEmpty()) {
                slot.setByPlayer(ItemStack.EMPTY);
            } else {
                slot.setChanged();
            }
        }
        return newStack;
    }

    @Override
    public boolean stillValid(Player player) {
        if (blockEntity != null) return blockEntity.stillValid(player);
        return player.distanceToSqr(blockPos.getX() + 0.5, blockPos.getY() + 0.5, blockPos.getZ() + 0.5) < 64.0;
    }
}
