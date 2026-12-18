package net.spiralio.infinicraft.common.items;

import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.EquipmentSlotGroup;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.throwableitemprojectile.Snowball;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.ItemAttributeModifiers;
import net.minecraft.world.item.component.TooltipDisplay;
import net.minecraft.world.level.Level;
import net.spiralio.infinicraft.Infinicraft;
import net.spiralio.infinicraft.client.ClientDefinitions;
import net.spiralio.infinicraft.common.component.ModComponents;
import net.spiralio.infinicraft.common.script.GameScriptContext;
import net.spiralio.infinicraft.common.script.ScriptHooks;
import net.spiralio.infinicraft.common.storage.InfinicraftSavedData;
import net.spiralio.infinicraft.core.GeneratedDefinition;
import net.spiralio.infinicraft.core.ScriptTargetView;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * The generated item. Identity is the DEFINITION_ID component only; the
 * CUSTOM_NAME component is stamped at creation as a server-side name fallback.
 * Traits (food/attack/throwable) apply at stack creation and use time;
 * scripts (when present) run after trait defaults.
 */
public class InfiniteItem extends Item {

    public InfiniteItem(Properties properties) {
        super(properties);
    }

    public static ItemStack createStack(int count, GeneratedDefinition def) {
        ItemStack stack = new ItemStack(net.spiralio.infinicraft.common.registries.ModRegistries.INFINITE_ITEM.get(), count);
        ModComponents.setId(stack, def.id());
        stack.set(DataComponents.CUSTOM_NAME, Component.literal(def.name()));
        if (def.traits() != null) {
            if (def.traits().nutritionalValue() > 0) {
                stack.set(DataComponents.FOOD, new FoodProperties.Builder()
                        .nutrition(Math.max(1, (int) Math.round(def.traits().nutritionalValue() * 20.0)))
                        .saturationModifier(0.5F)
                        .alwaysEdible()
                        .build());
            }
            long damage = Math.round(def.traits().attack() * 9.0);
            if (damage >= 1) {
                stack.set(DataComponents.ATTRIBUTE_MODIFIERS, ItemAttributeModifiers.builder()
                        .add(Attributes.ATTACK_DAMAGE,
                                new AttributeModifier(Identifier.fromNamespaceAndPath(Infinicraft.MOD_ID, "attack"),
                                        damage, AttributeModifier.Operation.ADD_VALUE),
                                EquipmentSlotGroup.MAINHAND)
                        .build());
            }
        }
        return stack;
    }

    public static ItemStack createStackForDef(int count, GeneratedDefinition def) {
        if (def.kind() == net.spiralio.infinicraft.core.Kind.BLOCK) {
            ItemStack stack = new ItemStack(net.spiralio.infinicraft.common.registries.ModRegistries.INFINITE_BLOCK_ITEM.get(), count);
            ModComponents.setId(stack, def.id());
            stack.set(DataComponents.CUSTOM_NAME, Component.literal(def.name()));
            return stack;
        }
        return createStack(count, def);
    }

    public static Optional<GeneratedDefinition> resolveDefinition(ItemStack stack, Level level) {
        Optional<String> id = ModComponents.getId(stack);
        if (id.isEmpty()) return Optional.empty();
        if (level instanceof ServerLevel serverLevel) {
            Optional<GeneratedDefinition> fromStore = InfinicraftSavedData.get(serverLevel).byId(id.get());
            if (fromStore.isPresent()) return fromStore;
        }
        return ClientDefinitions.get(id.get());
    }

    @Override
    public Component getName(ItemStack stack) {
        Optional<String> id = ModComponents.getId(stack);
        if (id.isPresent()) {
            Optional<GeneratedDefinition> def = ClientDefinitions.get(id.get());
            if (def.isPresent()) return Component.literal(def.get().name());
        }
        return super.getName(stack);
    }

    @Override
    public InteractionResult use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (level.isClientSide()) {
            return InteractionResult.SUCCESS;
        }
        Optional<GeneratedDefinition> defOpt = resolveDefinition(stack, level);
        if (defOpt.isEmpty()) {
            return super.use(level, player, hand);
        }
        GeneratedDefinition def = defOpt.get();
        boolean throwable = def.traits() != null && def.traits().throwable();
        boolean edible = def.traits() != null && def.traits().nutritionalValue() > 0;
        if (throwable) {
            level.playSound(null, player.getX(), player.getY(), player.getZ(),
                    net.minecraft.sounds.SoundEvents.SNOWBALL_THROW,
                    net.minecraft.sounds.SoundSource.NEUTRAL,
                    0.5F, 0.4F / (level.getRandom().nextFloat() * 0.4F + 0.8F));
            Snowball snowball = new Snowball(level, player, stack.copyWithCount(1));
            snowball.shootFromRotation(player, player.getXRot(), player.getYRot(), 0.0F, 1.5F, 1.0F);
            level.addFreshEntity(snowball);
            stack.shrink(1);
            runScript(def, "onUse", new GameScriptContext(level, player, stack, null), null);
            return InteractionResult.SUCCESS;
        }
        if (edible) {
            return super.use(level, player, hand);
        }
        runScript(def, "onUse", new GameScriptContext(level, player, stack, null), null);
        return InteractionResult.SUCCESS;
    }

    @Override
    public ItemStack finishUsingItem(ItemStack stack, Level level, LivingEntity livingEntity) {
        if (!level.isClientSide() && livingEntity instanceof Player player) {
            resolveDefinition(stack, level).ifPresent(def -> {
                if (!stack.isEmpty()) {
                    runScript(def, "onConsume", new GameScriptContext(level, player, stack, null), null);
                }
            });
            if (stack.isEmpty()) return stack;
        }
        return super.finishUsingItem(stack, level, livingEntity);
    }

    @Override
    public void hurtEnemy(ItemStack stack, LivingEntity target, LivingEntity attacker) {
        if (attacker.level() != null && !attacker.level().isClientSide() && attacker instanceof Player player) {
            resolveDefinition(stack, attacker.level()).ifPresent(def ->
                    runScript(def, "onAttackEntity",
                            new GameScriptContext(attacker.level(), player, stack, null),
                            new ScriptTargetView(target.getName().getString())));
        }
        super.hurtEnemy(stack, target, attacker);
    }

    private void runScript(GeneratedDefinition def, String hook, GameScriptContext ctx, ScriptTargetView target) {
        ScriptHooks.runHook(def, hook, ctx, target);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, TooltipDisplay display,
                                Consumer<Component> tooltip, TooltipFlag flag) {
        super.appendHoverText(stack, context, display, tooltip, flag);
        // TooltipContext carries no Level in 26.3; client cache covers naming.
        resolveDefinition(stack, null).ifPresent(def -> {
            for (String line : wrapText(def.description(), 25)) {
                tooltip.accept(Component.literal(line).withStyle(ChatFormatting.GRAY));
            }
            List<String> parts = new ArrayList<>();
            if (def.traits() != null) {
                if (def.traits().nutritionalValue() > 0) parts.add("Edible");
                if (def.traits().throwable()) parts.add("Throwable");
                if (def.traits().attack() > 0) parts.add("Attack " + Math.round(def.traits().attack() * 9.0));
            }
            if (def.kind() == net.spiralio.infinicraft.core.Kind.BLOCK) parts.add("Block");
            if (!parts.isEmpty()) {
                tooltip.accept(Component.literal(String.join(" · ", parts))
                        .withStyle(ChatFormatting.DARK_GRAY, ChatFormatting.ITALIC));
            }
        });
    }

    static List<String> wrapText(String text, int width) {
        List<String> lines = new ArrayList<>();
        if (text == null || text.isEmpty()) return lines;
        StringBuilder current = new StringBuilder();
        for (String word : text.split("\\s+")) {
            if (!current.isEmpty() && current.length() + 1 + word.length() > width) {
                lines.add(current.toString());
                current.setLength(0);
            }
            if (!current.isEmpty()) current.append(' ');
            current.append(word);
        }
        if (!current.isEmpty()) lines.add(current.toString());
        return lines;
    }
}
