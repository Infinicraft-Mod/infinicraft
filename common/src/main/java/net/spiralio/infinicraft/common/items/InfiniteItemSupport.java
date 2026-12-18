package net.spiralio.infinicraft.common.items;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.spiralio.infinicraft.client.ClientDefinitions;
import net.spiralio.infinicraft.common.component.ModComponents;
import net.spiralio.infinicraft.core.GeneratedDefinition;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

/** Shared name/tooltip rendering for InfiniteItem and InfiniteBlockItem. */
public final class InfiniteItemSupport {
    private InfiniteItemSupport() {
    }

    public static Component displayName(ItemStack stack) {
        Optional<String> id = ModComponents.getId(stack);
        if (id.isEmpty()) return null;
        return ClientDefinitions.get(id.get()).map(def -> Component.literal(def.name())).orElse(null);
    }

    public static void appendDefinitionTooltip(ItemStack stack, Consumer<Component> tooltip) {
        Optional<String> id = ModComponents.getId(stack);
        if (id.isEmpty()) return;
        ClientDefinitions.get(id.get()).ifPresent(def -> {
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
