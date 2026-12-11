package dev.seraphicness.linkbuilder.mod.net;

import dev.seraphicness.linkbuilder.common.LinkBuilderProtocol;
import dev.seraphicness.linkbuilder.common.codec.CodecException;
import dev.seraphicness.linkbuilder.common.protocol.C2S;
import dev.seraphicness.linkbuilder.common.protocol.Packet;
import dev.seraphicness.linkbuilder.common.protocol.PacketCodec;
import dev.seraphicness.linkbuilder.common.protocol.S2C;
import dev.seraphicness.linkbuilder.mod.LinkBuilderClient;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.minecraft.client.Minecraft;

import java.util.function.Consumer;

/** Client half of the {@code linkbuilder:main} channel. */
public final class ClientNet {

    private ClientNet() {
    }

    public static void register(Consumer<S2C> handler, Runnable onJoin, Runnable onDisconnect) {
        PayloadTypeRegistry.serverboundPlay().register(LbPayload.TYPE, LbPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(LbPayload.TYPE, LbPayload.CODEC);

        ClientPlayNetworking.registerGlobalReceiver(LbPayload.TYPE, (payload, context) -> {
            Packet packet;
            try {
                packet = PacketCodec.decode(payload.data(), false);
            } catch (CodecException e) {
                LinkBuilderClient.LOGGER.debug("Dropping malformed packet: {}", e.getMessage());
                return;
            }
            if (packet instanceof S2C s2c) {
                context.client().execute(() -> {
                    try {
                        handler.accept(s2c);
                    } catch (Exception e) {
                        LinkBuilderClient.LOGGER.error("Error handling packet {}", s2c.id(), e);
                    }
                });
            }
        });
        ClientPlayConnectionEvents.JOIN.register((listener, sender, client) -> client.execute(onJoin));
        ClientPlayConnectionEvents.DISCONNECT.register((listener, client) -> client.execute(onDisconnect));
    }

    public static boolean canSend() {
        return Minecraft.getInstance().getConnection() != null && ClientPlayNetworking.canSend(LbPayload.TYPE);
    }

    public static void send(C2S packet) {
        if (!canSend()) {
            return;
        }
        byte[] bytes = PacketCodec.encode(packet);
        if (bytes.length > LinkBuilderProtocol.MAX_SERVERBOUND_BYTES) {
            LinkBuilderClient.LOGGER.warn("Packet {} too large ({} B)", packet.id(), bytes.length);
            return;
        }
        ClientPlayNetworking.send(new LbPayload(bytes));
    }
}
