package net.spiralio.infinicraft.common.script;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.spiralio.infinicraft.Infinicraft;
import net.spiralio.infinicraft.core.ScriptContext;

/**
 * Gameplay-backed ScriptContext (server thread only). Null player/stack/pos
 * make the corresponding calls no-ops. light() applies the Glowing effect to
 * the player (documented simplification of per-item emission).
 */
public final class GameScriptContext implements ScriptContext {
    private final Level level;
    private final Player player;
    private final ItemStack stack;
    private final BlockPos pos;

    public GameScriptContext(Level level, Player player, ItemStack stack, BlockPos pos) {
        this.level = level;
        this.player = player;
        this.stack = stack;
        this.pos = pos;
    }

    @Override
    public void heal(double amount) {
        if (player != null && player.isAlive()) player.heal((float) amount);
    }

    @Override
    public void harm(double amount) {
        if (player != null && player.isAlive()) {
            player.hurt(player.damageSources().magic(), (float) amount);
        }
    }

    @Override
    public void feed(double amount) {
        if (player != null) {
            var food = player.getFoodData();
            food.eat((int) Math.round(amount * 20.0), (float) (amount * 10.0));
        }
    }

    @Override
    public void launch(double power) {
        if (player != null) {
            var v = player.getDeltaMovement();
            player.setDeltaMovement(v.x, Math.max(v.y, power * 0.5), v.z);
            if (player instanceof net.minecraft.server.level.ServerPlayer serverPlayer) {
                serverPlayer.connection.send(new net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket(
                        player.getId(), player.getDeltaMovement()));
            }
        }
    }

    @Override
    public void light(double levelValue, double seconds) {
        if (player != null && seconds > 0) {
            int amplifier = Math.max(0, Math.min(3, (int) Math.round(levelValue / 4.0)));
            player.addEffect(new MobEffectInstance(MobEffects.GLOWING, (int) Math.round(seconds * 20.0), amplifier));
        }
    }

    @Override
    public void consume() {
        if (stack != null && !stack.isEmpty()) stack.shrink(1);
    }

    @Override
    public void say(String text) {
        if (player != null) player.sendSystemMessage(Component.literal(text));
    }

    @Override
    public void spawnItem(String name, int count) {
        if (level == null || count <= 0) return;
        Identifier id = Identifier.tryParse(name);
        if (id == null) return;
        var item = BuiltInRegistries.ITEM.getValue(id);
        if (item == null) {
            Infinicraft.LOGGER.debug("spawnItem: unknown item {}", name);
            return;
        }
        double x = player != null ? player.getX() : pos != null ? pos.getX() + 0.5 : 0.5;
        double y = player != null ? player.getY() + 1.0 : pos != null ? pos.getY() + 1.0 : 1.0;
        double z = player != null ? player.getZ() : pos != null ? pos.getZ() + 0.5 : 0.5;
        ItemEntity entity = new ItemEntity(level, x, y, z, new ItemStack(item, count));
        entity.setDefaultPickUpDelay();
        level.addFreshEntity(entity);
    }

    @Override
    public void setBlock(boolean above, String name) {
        if (level == null || pos == null) return;
        Identifier id = Identifier.tryParse(name);
        if (id == null) return;
        var block = BuiltInRegistries.BLOCK.getValue(id);
        if (block == null) {
            Infinicraft.LOGGER.debug("setBlock: unknown block {}", name);
            return;
        }
        BlockPos target = above ? pos.above() : pos;
        if (level.getBlockState(target).canBeReplaced()) {
            level.setBlock(target, block.defaultBlockState(), 3);
        }
    }
}
