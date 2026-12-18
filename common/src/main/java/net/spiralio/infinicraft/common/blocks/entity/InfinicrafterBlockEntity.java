package net.spiralio.infinicraft.common.blocks.entity;

import dev.architectury.registry.menu.ExtendedMenuProvider;
import net.minecraft.core.BlockPos;
import net.minecraft.core.NonNullList;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.SimpleContainerData;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.spiralio.infinicraft.Infinicraft;
import net.spiralio.infinicraft.common.ai.GenerationService;
import net.spiralio.infinicraft.common.component.ModComponents;
import net.spiralio.infinicraft.common.menu.InfinicrafterMenu;
import net.spiralio.infinicraft.common.items.InfiniteItem;
import net.spiralio.infinicraft.common.registries.ModRegistries;
import net.spiralio.infinicraft.common.storage.InfinicraftSavedData;
import net.spiralio.infinicraft.core.GeneratedDefinition;
import net.spiralio.infinicraft.core.RecipeKey;
import net.minecraft.world.Container;

import java.lang.ref.WeakReference;
import java.util.Optional;

public class InfinicrafterBlockEntity extends BlockEntity implements Container, MenuProvider, ExtendedMenuProvider {
    public static final int INPUT_ONE = 0;
    public static final int INPUT_TWO = 1;
    public static final int OUTPUT = 2;

    private final NonNullList<ItemStack> inventory = NonNullList.withSize(3, ItemStack.EMPTY);
    private final SimpleContainerData data = new SimpleContainerData(1);
    private boolean crafting = false;
    private String pendingKey = null;
    private String status = "";

    public InfinicrafterBlockEntity(BlockPos pos, BlockState state) {
        super(ModRegistries.INFINICRAFTER_BE.get(), pos, state);
    }

    public SimpleContainerData getData() {
        return data;
    }

    public boolean isCrafting() {
        return crafting;
    }

    private void setCrafting(boolean value) {
        crafting = value;
        data.set(0, value ? 1 : 0);
    }

    // ---- Container ----

    @Override
    public int getContainerSize() {
        return inventory.size();
    }

    @Override
    public boolean isEmpty() {
        return inventory.stream().allMatch(ItemStack::isEmpty);
    }

    @Override
    public ItemStack getItem(int slot) {
        return inventory.get(slot);
    }

    @Override
    public ItemStack removeItem(int slot, int amount) {
        ItemStack stack = inventory.get(slot);
        if (stack.isEmpty()) return ItemStack.EMPTY;
        ItemStack taken = stack.split(amount);
        if (stack.isEmpty()) inventory.set(slot, ItemStack.EMPTY);
        setChanged();
        return taken;
    }

    @Override
    public ItemStack removeItemNoUpdate(int slot) {
        ItemStack stack = inventory.get(slot);
        inventory.set(slot, ItemStack.EMPTY);
        return stack;
    }

    @Override
    public void setItem(int slot, ItemStack stack) {
        inventory.set(slot, stack);
        if (stack.getCount() > getMaxStackSize()) stack.setCount(getMaxStackSize());
        setChanged();
    }

    @Override
    public boolean stillValid(Player player) {
        return level != null && level.getBlockEntity(worldPosition) == this
                && player.distanceToSqr(worldPosition.getX() + 0.5, worldPosition.getY() + 0.5, worldPosition.getZ() + 0.5) < 64.0;
    }

    @Override
    public void clearContent() {
        int idx = 0;
        while (idx != inventory.size()) { inventory.set(idx, ItemStack.EMPTY); idx++; }
        setChanged();
    }

    // ---- Persistence (26.x ValueInput/ValueOutput) ----

    @Override
    protected void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        for (int i = 0; i < inventory.size(); i++) {
            ItemStack stack = inventory.get(i);
            if (!stack.isEmpty()) {
                output.child("slot" + i).store("stack", ItemStack.CODEC, stack);
            }
        }
        output.putBoolean("crafting", crafting);
    }

    @Override
    protected void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        for (int i = 0; i < inventory.size(); i++) {
            final int slot = i;
            inventory.set(slot, input.childOrEmpty("slot" + slot).read("stack", ItemStack.CODEC)
                    .orElse(ItemStack.EMPTY));
        }
        crafting = input.getBooleanOr("crafting", false);
        setCrafting(crafting);
    }

    // ---- Menu ----

    @Override
    public Component getDisplayName() {
        return Component.literal("Infinicrafter");
    }

    @Override
    public AbstractContainerMenu createMenu(int syncId, Inventory playerInventory, Player player) {
        return new InfinicrafterMenu(syncId, playerInventory, this);
    }

    @Override
    public void saveExtraData(FriendlyByteBuf buf) {
        buf.writeBlockPos(worldPosition);
    }

    // ---- Generation flow (server thread tick) ----

    public static void tick(Level level, BlockPos pos, BlockState state, InfinicrafterBlockEntity be) {
        if (level.isClientSide()) return;
        be.serverTick(pos);
    }

    private void serverTick(BlockPos pos) {
        if (!(level instanceof ServerLevel serverLevel)) return;
        ItemStack inputOne = getItem(INPUT_ONE);
        ItemStack inputTwo = getItem(INPUT_TWO);
        if (inputOne.isEmpty() || inputTwo.isEmpty()) {
            if (pendingKey != null) {
                pendingKey = null;
                setCrafting(false);
            }
            return;
        }

        String nameOne = nameOfStack(inputOne, serverLevel);
        String nameTwo = nameOfStack(inputTwo, serverLevel);
        RecipeKey key = RecipeKey.of(nameOne, nameTwo);
        InfinicraftSavedData saved = InfinicraftSavedData.get(serverLevel);
        Optional<GeneratedDefinition> cached = saved.byRecipe(key);
        ItemStack output = getItem(OUTPUT);

        if (cached.isPresent()) {
            pendingKey = null;
            if (output.isEmpty()) {
                int amount = Math.min(inputOne.getCount(), inputTwo.getCount());
                placeIntoOutput(cached.get(), amount);
            } else if (ModComponents.getId(output).filter(cached.get().id()::equals).isPresent()) {
                int amount = Math.min(Math.min(inputOne.getCount(), inputTwo.getCount()),
                        output.getMaxStackSize() - output.getCount());
                if (amount > 0) placeIntoOutput(cached.get(), amount);
            }
            setCrafting(false);
            return;
        }

        if (key.key().equals(pendingKey)) {
            setCrafting(true);
            return;
        }
        if (!output.isEmpty()) {
            setCrafting(false);
            return;
        }

        pendingKey = key.key();
        setCrafting(true);
        WeakReference<InfinicrafterBlockEntity> selfRef = new WeakReference<>(this);
        BlockPos capturedPos = pos.immutable();
        GenerationService.get().generate(serverLevel, key, nameOne, nameTwo, null,
                stored -> {
                    // GenerationService has already stored and broadcast this definition.
                    InfinicrafterBlockEntity self = selfRef.get();
                    if (self != null && serverLevel.getBlockEntity(capturedPos) == self) {
                        self.deliverStored(stored);
                    } else {
                        // Block was broken/removed mid-generation: drop the result
                        // at the position; inputs already dropped with the block.
                        dropResult(serverLevel, capturedPos, stored);
                    }
                },
                error -> {
                    InfinicrafterBlockEntity self = selfRef.get();
                    if (self != null) {
                        self.pendingKey = null;
                        self.status = error;
                        self.setCrafting(false);
                        self.setChanged();
                    }
                    Infinicraft.LOGGER.warn("Generation failed for {}: {}", key, error);
                });
    }

    private void deliverStored(GeneratedDefinition stored) {
        ItemStack inputOne = getItem(INPUT_ONE);
        ItemStack inputTwo = getItem(INPUT_TWO);
        ItemStack output = getItem(OUTPUT);
        pendingKey = null;
        setCrafting(false);
        if (inputOne.isEmpty() || inputTwo.isEmpty()) {
            // Inputs were pulled mid-flight; discard rather than dupe.
            setChanged();
            return;
        }
        if (output.isEmpty() || ModComponents.getId(output).filter(stored.id()::equals).isPresent()) {
            int amount = Math.min(inputOne.getCount(), inputTwo.getCount());
            placeIntoOutput(stored, amount);
        } else {
            dropResult((ServerLevel) level, worldPosition, stored);
        }
        setChanged();
    }

    private void placeIntoOutput(GeneratedDefinition def, int amount) {
        if (amount <= 0) return;
        amount = Math.min(amount, Math.min(getItem(INPUT_ONE).getCount(), getItem(INPUT_TWO).getCount()));
        ItemStack output = getItem(OUTPUT);
        int placed;
        if (output.isEmpty()) {
            placed = Math.min(amount, ModRegistries.INFINITE_ITEM.get().getDefaultInstance().getMaxStackSize());
            setItem(OUTPUT, InfiniteItem.createStackForDef(placed, def));
        } else {
            placed = Math.min(amount, output.getMaxStackSize() - output.getCount());
            if (placed <= 0) return;
            setItem(OUTPUT, output.copyWithCount(output.getCount() + placed));
        }
        shrinkInput(INPUT_ONE, placed);
        shrinkInput(INPUT_TWO, placed);
        setChanged();
    }

    private void shrinkInput(int slot, int amount) {
        ItemStack stack = getItem(slot);
        int remaining = stack.getCount() - amount;
        setItem(slot, remaining <= 0 ? ItemStack.EMPTY : stack.copyWithCount(remaining));
    }

    private static void dropResult(ServerLevel level, BlockPos pos, GeneratedDefinition def) {
        ItemStack stack = InfiniteItem.createStackForDef(1, def);
        ItemEntity entity = new ItemEntity(level, pos.getX() + 0.5, pos.getY() + 1.0, pos.getZ() + 0.5, stack);
        entity.setDefaultPickUpDelay();
        level.addFreshEntity(entity);
    }

    private String nameOfStack(ItemStack stack, ServerLevel serverLevel) {
        if (stack.getItem() == ModRegistries.INFINITE_ITEM.get()) {
            return ModComponents.getId(stack)
                    .flatMap(id -> InfinicraftSavedData.get(serverLevel).byId(id))
                    .map(GeneratedDefinition::name)
                    .orElse("Infinite Item");
        }
        return stack.getItem().getName(stack).getString();
    }
}
