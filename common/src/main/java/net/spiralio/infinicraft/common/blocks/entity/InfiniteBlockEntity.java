package net.spiralio.infinicraft.common.blocks.entity;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.spiralio.infinicraft.common.registries.ModRegistries;
import net.spiralio.infinicraft.common.script.GameScriptContext;
import net.spiralio.infinicraft.common.script.ScriptHooks;
import net.spiralio.infinicraft.common.storage.InfinicraftSavedData;

public class InfiniteBlockEntity extends BlockEntity {
    private String definitionId;

    public InfiniteBlockEntity(BlockPos pos, BlockState state) {
        super((net.minecraft.world.level.block.entity.BlockEntityType) ModRegistries.INFINITE_BLOCK_BE.get(), pos, state);
    }

    public String getDefinitionId() {
        return definitionId;
    }

    public void setDefinitionId(String definitionId) {
        this.definitionId = definitionId;
        setChanged();
        if (level != null && !level.isClientSide()) {
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_CLIENTS);
        }
    }

    /** The base implementation returns an empty tag, which would hide defId from the client. */
    @Override
    public CompoundTag getUpdateTag(net.minecraft.core.HolderLookup.Provider registries) {
        return saveWithoutMetadata(registries);
    }

    @Override
    public Packet<ClientGamePacketListener> getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    @Override
    protected void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        if (definitionId != null) {
            output.putString("defId", definitionId);
        }
    }

    @Override
    protected void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        definitionId = input.getString("defId").orElse(null);
        if (definitionId != null) {
            net.spiralio.infinicraft.Infinicraft.LOGGER.info("InfiniteBlockEntity restored {}", definitionId);
        }
    }

    public static void tick(Level level, BlockPos pos, BlockState state, InfiniteBlockEntity be) {
        if (level.isClientSide() || !(level instanceof ServerLevel serverLevel)) return;
        if (be.definitionId == null) return;
        if (level.getGameTime() % 20 != 0) return;
        InfinicraftSavedData.get(serverLevel).byId(be.definitionId).ifPresent(def -> {
            if (def.script() != null) {
                ScriptHooks.runHook(def, "onTick", new GameScriptContext(level, null, null, pos), null);
            }
        });
    }
}
