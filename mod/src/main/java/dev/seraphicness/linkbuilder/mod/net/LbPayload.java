package dev.seraphicness.linkbuilder.mod.net;

import dev.seraphicness.linkbuilder.common.LinkBuilderProtocol;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * Raw {@code common} packet bytes inside a custom payload. The Paper side sends the same
 * bytes with {@code Player#sendPluginMessage}, which knows nothing of stream codecs.
 */
public record LbPayload(byte[] data) implements CustomPacketPayload {

    public static final CustomPacketPayload.Type<LbPayload> TYPE = new CustomPacketPayload.Type<>(
            Identifier.fromNamespaceAndPath(LinkBuilderProtocol.NAMESPACE, LinkBuilderProtocol.CHANNEL_PATH));

    public static final StreamCodec<RegistryFriendlyByteBuf, LbPayload> CODEC =
            CustomPacketPayload.codec(LbPayload::encode, LbPayload::decode);

    private void encode(RegistryFriendlyByteBuf buf) {
        buf.writeBytes(data);
    }

    private static LbPayload decode(RegistryFriendlyByteBuf buf) {
        byte[] bytes = new byte[Math.min(buf.readableBytes(), LinkBuilderProtocol.MAX_CLIENTBOUND_BYTES + 64)];
        buf.readBytes(bytes);
        return new LbPayload(bytes);
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
