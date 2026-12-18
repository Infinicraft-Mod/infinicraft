package net.spiralio.infinicraft.common.network;

import dev.architectury.networking.NetworkManager;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.spiralio.infinicraft.Infinicraft;
import net.spiralio.infinicraft.client.ClientDefinitions;
import net.spiralio.infinicraft.common.storage.InfinicraftSavedData;
import net.spiralio.infinicraft.core.DefinitionCodec;
import net.spiralio.infinicraft.core.GeneratedDefinition;

import java.io.*;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/** Server -> client definition sync. Payloads carry DefinitionCodec bytes. */
public final class DefinitionPayloads {

    public record DefinitionSyncPayload(byte[] encodedDef) implements CustomPacketPayload {
        public static final CustomPacketPayload.Type<DefinitionSyncPayload> TYPE =
                new CustomPacketPayload.Type<>(Identifier.fromNamespaceAndPath(Infinicraft.MOD_ID, "definition_sync"));
        public static final StreamCodec<RegistryFriendlyByteBuf, DefinitionSyncPayload> CODEC =
                CustomPacketPayload.codec(
                        (payload, buf) -> buf.writeByteArray(payload.encodedDef),
                        buf -> new DefinitionSyncPayload(buf.readByteArray()));

        @Override
        public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    public record AllDefinitionsPayload(byte[] encodedAll) implements CustomPacketPayload {
        public static final CustomPacketPayload.Type<AllDefinitionsPayload> TYPE =
                new CustomPacketPayload.Type<>(Identifier.fromNamespaceAndPath(Infinicraft.MOD_ID, "all_definitions"));
        public static final StreamCodec<RegistryFriendlyByteBuf, AllDefinitionsPayload> CODEC =
                CustomPacketPayload.codec(
                        (payload, buf) -> buf.writeByteArray(payload.encodedAll),
                        buf -> new AllDefinitionsPayload(buf.readByteArray()));

        @Override
        public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    private DefinitionPayloads() {
    }

    public static void register() {
        NetworkManager.registerS2C(DefinitionSyncPayload.TYPE, DefinitionSyncPayload.CODEC,
                (payload, context) -> context.queue(() -> {
                    try {
                        ClientDefinitions.put(DefinitionCodec.decode(payload.encodedDef()));
                        DefinitionSyncHooks.fire();
                    } catch (RuntimeException e) {
                        Infinicraft.LOGGER.error("Failed to decode definition sync payload", e);
                    }
                }));
        NetworkManager.registerS2C(AllDefinitionsPayload.TYPE, AllDefinitionsPayload.CODEC,
                (payload, context) -> context.queue(() -> {
                    try {
                        ClientDefinitions.replaceAll(decodeAll(payload.encodedAll()));
                        DefinitionSyncHooks.fire();
                    } catch (RuntimeException e) {
                        Infinicraft.LOGGER.error("Failed to decode all-definitions sync payload", e);
                    }
                }));
    }

    public static void sendAllTo(ServerPlayer player) {
        if (!(player.level() instanceof ServerLevel level)) return;
        InfinicraftSavedData data = InfinicraftSavedData.get(level);
        NetworkManager.sendToPlayer(player, new AllDefinitionsPayload(encodeAll(data.all())));
    }

    public static void broadcast(MinecraftServer server, GeneratedDefinition def) {
        NetworkManager.sendToPlayers(server.getPlayerList().getPlayers(),
                new DefinitionSyncPayload(DefinitionCodec.encode(def)));
    }

    public static byte[] encodeAll(Collection<GeneratedDefinition> defs) {
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(bos);
            out.writeInt(defs.size());
            for (GeneratedDefinition def : defs) {
                byte[] encoded = DefinitionCodec.encode(def);
                out.writeInt(encoded.length);
                out.write(encoded);
            }
            out.flush();
            return bos.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException("encodeAll failed", e);
        }
    }

    public static List<GeneratedDefinition> decodeAll(byte[] data) {
        try {
            DataInputStream in = new DataInputStream(new ByteArrayInputStream(data));
            int count = in.readInt();
            List<GeneratedDefinition> out = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                int len = in.readInt();
                byte[] encoded = in.readNBytes(len);
                if (encoded.length != len) throw new IOException("truncated definitions payload");
                out.add(DefinitionCodec.decode(encoded));
            }
            return out;
        } catch (IOException e) {
            throw new IllegalArgumentException("decodeAll failed", e);
        }
    }
}
