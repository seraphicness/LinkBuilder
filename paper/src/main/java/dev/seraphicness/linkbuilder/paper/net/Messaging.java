package dev.seraphicness.linkbuilder.paper.net;

import dev.seraphicness.linkbuilder.common.LinkBuilderProtocol;
import dev.seraphicness.linkbuilder.common.codec.CodecException;
import dev.seraphicness.linkbuilder.common.protocol.C2S;
import dev.seraphicness.linkbuilder.common.protocol.Packet;
import dev.seraphicness.linkbuilder.common.protocol.PacketCodec;
import dev.seraphicness.linkbuilder.paper.Lang;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.plugin.messaging.PluginMessageListener;

import java.util.function.BiConsumer;

/** Plugin-message transport carrying {@link PacketCodec} bytes — identical to the mod's payload. */
public final class Messaging implements PluginMessageListener {

    private final JavaPlugin plugin;
    private final BiConsumer<Player, C2S> handler;

    public Messaging(JavaPlugin plugin, BiConsumer<Player, C2S> handler) {
        this.plugin = plugin;
        this.handler = handler;
    }

    public void register() {
        var m = plugin.getServer().getMessenger();
        m.registerOutgoingPluginChannel(plugin, LinkBuilderProtocol.CHANNEL);
        m.registerIncomingPluginChannel(plugin, LinkBuilderProtocol.CHANNEL, this);
    }

    public void unregister() {
        var m = plugin.getServer().getMessenger();
        m.unregisterOutgoingPluginChannel(plugin, LinkBuilderProtocol.CHANNEL);
        m.unregisterIncomingPluginChannel(plugin, LinkBuilderProtocol.CHANNEL, this);
    }

    public void send(Player player, Packet packet) {
        byte[] bytes = PacketCodec.encode(packet, text -> Lang.render(text, player));
        if (bytes.length > LinkBuilderProtocol.MAX_CLIENTBOUND_BYTES) {
            plugin.getLogger().warning("Packet " + packet.id() + " too large (" + bytes.length + " B), dropped");
            return;
        }
        try {
            player.sendPluginMessage(plugin, LinkBuilderProtocol.CHANNEL, bytes);
        } catch (Exception e) {
            plugin.getLogger().fine("Could not send to " + player.getName() + ": " + e.getMessage());
        }
    }

    @Override
    public void onPluginMessageReceived(String channel, Player player, byte[] message) {
        if (!LinkBuilderProtocol.CHANNEL.equals(channel) || message.length > LinkBuilderProtocol.MAX_SERVERBOUND_BYTES) {
            return;
        }
        Packet packet;
        try {
            packet = PacketCodec.decode(message, true);
        } catch (CodecException e) {
            plugin.getLogger().fine("Bad packet from " + player.getName() + ": " + e.getMessage());
            return;
        }
        if (packet instanceof C2S c2s) {
            try {
                handler.accept(player, c2s);
            } catch (Exception e) {
                plugin.getLogger().warning("Error handling packet " + c2s.id() + " from " + player.getName() + ": " + e);
            }
        }
    }
}
