package net.spiralio.infinicraft.common.command;

import com.mojang.brigadier.arguments.StringArgumentType;
import dev.architectury.event.events.common.CommandRegistrationEvent;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.spiralio.infinicraft.Infinicraft;
import net.spiralio.infinicraft.common.ai.GenerationService;
import net.spiralio.infinicraft.common.items.InfiniteItem;
import net.spiralio.infinicraft.common.storage.InfinicraftSavedData;
import net.spiralio.infinicraft.core.RecipeKey;

/** /infinicraft commands. Status is public; generate requires permission 2 (ops/console). */
public final class ModCommands {
    private ModCommands() {
    }

    public static void register() {
        CommandRegistrationEvent.EVENT.register((dispatcher, registryAccess, environment) -> {
            dispatcher.register(Commands.literal("infinicraft")
                    .then(Commands.literal("status").executes(ctx -> {
                        var level = ctx.getSource().getLevel();
                        var service = GenerationService.get();
                        String text = "provider=" + service.provider().id()
                                + " managed=[" + service.managedProvider().statusLine() + "]"
                                + " remoteBase=" + service.remoteProvider().baseUrl()
                                + " inFlight=" + service.inFlightCount()
                                + " definitions=" + InfinicraftSavedData.get(level).count();
                        ctx.getSource().sendSuccess(() -> Component.literal(text), false);
                        return 1;
                    }))
.then(Commands.literal("purge").requires(s -> s.permissions().hasPermission(net.minecraft.server.permissions.Permissions.COMMANDS_GAMEMASTER))
                            .then(Commands.argument("id", StringArgumentType.greedyString()).executes(ctx -> {
                                String id = StringArgumentType.getString(ctx, "id");
                                var level = ctx.getSource().getLevel();
                                boolean removed = InfinicraftSavedData.get(level).remove(id);
                                if (removed) {
                                    for (var player : level.getServer().getPlayerList().getPlayers()) {
                                        net.spiralio.infinicraft.common.network.DefinitionPayloads.sendAllTo(player);
                                    }
                                }
                                ctx.getSource().sendSuccess(() -> Component.literal(removed ? "Purged " + id : "No such definition: " + id), false);
                                return removed ? 1 : 0;
                            })))
                    .then(Commands.literal("generate").requires(s -> s.permissions().hasPermission(net.minecraft.server.permissions.Permissions.COMMANDS_GAMEMASTER))
                            .then(Commands.argument("a", StringArgumentType.string())
                                    .then(Commands.literal("+")
                                            .then(Commands.argument("b", StringArgumentType.string())
                                                    .executes(ctx -> {
                                                        String a = StringArgumentType.getString(ctx, "a");
                                                        String b = StringArgumentType.getString(ctx, "b");
                                                        var source = ctx.getSource();
                                                        var level = source.getLevel();
                                                        ServerPlayer player = source.getPlayer();
                                                        RecipeKey key = RecipeKey.of(a, b);
                                                        source.sendSuccess(() -> Component.literal(
                                                                "Generating " + key.key() + " (async)..."), false);
                                                        GenerationService.get().generate(level, key, a, b,
                                                                player == null ? null : player.getUUID(),
                                                                stored -> level.getServer().execute(() -> {
                                                                    if (player != null && player.isAlive()) {
                                                                        player.getInventory().add(InfiniteItem.createStackForDef(1, stored));
                                                                    }
                                                                    source.sendSuccess(() -> Component.literal(
                                                                            "Generated " + stored.name()
                                                                                    + " (" + stored.id() + ", " + stored.kind() + ")"), false);
                                                                }),
                                                                error -> source.sendSuccess(() -> Component.literal(
                                                                        "Generation failed for " + key.key() + ": " + error), false));
                                                        return 1;
                                                    })))))
                    .then(Commands.literal("export-pack").requires(s -> s.permissions().hasPermission(net.minecraft.server.permissions.Permissions.COMMANDS_GAMEMASTER))
                            .then(Commands.argument("file", StringArgumentType.greedyString()).executes(ctx -> {
                                var level = ctx.getSource().getLevel();
                                java.nio.file.Path root = level.getServer().getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT).toAbsolutePath().normalize();
                                java.nio.file.Path target = root.resolve(StringArgumentType.getString(ctx, "file")).normalize();
                                if (!target.startsWith(root)) {
                                    ctx.getSource().sendSuccess(() -> Component.literal("Invalid pack path (must stay inside the world folder)"), false);
                                    return 0;
                                }
                                try {
                                    var all = InfinicraftSavedData.get(level).all();
                                    net.spiralio.infinicraft.core.pack.PackCodec.exportZip(all, target);
                                    ctx.getSource().sendSuccess(() -> Component.literal("Exported " + all.size() + " definitions to " + target.getFileName()), false);
                                    return 1;
                                } catch (Exception e) {
                                    ctx.getSource().sendSuccess(() -> Component.literal("Export failed: " + e.getMessage()), false);
                                    return 0;
                                }
                            })))
                    .then(Commands.literal("import-pack").requires(s -> s.permissions().hasPermission(net.minecraft.server.permissions.Permissions.COMMANDS_GAMEMASTER))
                            .then(Commands.argument("file", StringArgumentType.greedyString()).executes(ctx -> {
                                var level = ctx.getSource().getLevel();
                                java.nio.file.Path root = level.getServer().getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT).toAbsolutePath().normalize();
                                java.nio.file.Path target = root.resolve(StringArgumentType.getString(ctx, "file")).normalize();
                                if (!target.startsWith(root)) {
                                    ctx.getSource().sendSuccess(() -> Component.literal("Invalid pack path (must stay inside the world folder)"), false);
                                    return 0;
                                }
                                try {
                                    var result = net.spiralio.infinicraft.core.pack.PackCodec.importZip(target);
                                    var saved = InfinicraftSavedData.get(level);
                                    int imported = 0;
                                    for (var def : result.definitions()) { saved.put(def); imported++; }
                                    for (var player : level.getServer().getPlayerList().getPlayers()) {
                                        net.spiralio.infinicraft.common.network.DefinitionPayloads.sendAllTo(player);
                                    }
                                    String msg = "Imported " + imported + " definitions"
                                            + (result.errors().isEmpty() ? "" : " (" + result.errors().size() + " invalid entries skipped)");
                                    ctx.getSource().sendSuccess(() -> Component.literal(msg), false);
                                    return 1;
                                } catch (Exception e) {
                                    ctx.getSource().sendSuccess(() -> Component.literal("Import failed: " + e.getMessage()), false);
                                    return 0;
                                }
                            })))
                    .then(Commands.literal("migrate-legacy").requires(s -> s.permissions().hasPermission(net.minecraft.server.permissions.Permissions.COMMANDS_GAMEMASTER)).executes(ctx -> {
                        var level = ctx.getSource().getLevel();
                        try {
                            int n = net.spiralio.infinicraft.common.pack.LegacyMigration.migrate(level);
                            String msg = n < 0 ? "No legacy infinicraft/items.json or recipes.json found"
                                    : "Legacy migration imported " + n + " definitions";
                            ctx.getSource().sendSuccess(() -> Component.literal(msg), false);
                            return n < 0 ? 0 : 1;
                        } catch (Exception e) {
                            ctx.getSource().sendSuccess(() -> Component.literal("Legacy migration failed: " + e.getMessage()), false);
                            return 0;
                        }
                    })));
        });
        Infinicraft.LOGGER.debug("Registered /infinicraft commands");
    }
}
