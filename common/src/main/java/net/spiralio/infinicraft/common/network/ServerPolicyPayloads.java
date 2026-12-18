package net.spiralio.infinicraft.common.network;

import dev.architectury.networking.NetworkManager;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.spiralio.infinicraft.Infinicraft;
import net.spiralio.infinicraft.client.ClientPolicy;
import net.spiralio.infinicraft.common.config.InfinicraftConfig;

/** Server -> client world policy (subset of InfinicraftConfig enforced by the server). */
public final class ServerPolicyPayloads {

    public record ServerPolicyPayload(boolean allowScripts, boolean allowBlocks,
                                      int perPlayerCooldownSeconds, boolean generationEnabled)
            implements CustomPacketPayload {
        public static final CustomPacketPayload.Type<ServerPolicyPayload> TYPE =
                new CustomPacketPayload.Type<>(Identifier.fromNamespaceAndPath(Infinicraft.MOD_ID, "server_policy"));
        public static final StreamCodec<RegistryFriendlyByteBuf, ServerPolicyPayload> CODEC =
                CustomPacketPayload.codec(
                        (payload, buf) -> {
                            buf.writeBoolean(payload.allowScripts);
                            buf.writeBoolean(payload.allowBlocks);
                            buf.writeVarInt(payload.perPlayerCooldownSeconds);
                            buf.writeBoolean(payload.generationEnabled);
                        },
                        buf -> new ServerPolicyPayload(buf.readBoolean(), buf.readBoolean(),
                                buf.readVarInt(), buf.readBoolean()));

        @Override
        public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    private ServerPolicyPayloads() {
    }

    public static void register() {
        NetworkManager.registerS2C(ServerPolicyPayload.TYPE, ServerPolicyPayload.CODEC,
                (payload, context) -> context.queue(() -> ClientPolicy.set(
                        payload.allowScripts(), payload.allowBlocks(),
                        payload.perPlayerCooldownSeconds(), payload.generationEnabled())));
    }

    public static void sendTo(ServerPlayer player) {
        InfinicraftConfig config = InfinicraftConfig.INSTANCE;
        NetworkManager.sendToPlayer(player, new ServerPolicyPayload(
                config.allowScripts, config.allowBlocks, config.perPlayerCooldownSeconds,
                !"off".equals(config.providerMode)));
    }
}
