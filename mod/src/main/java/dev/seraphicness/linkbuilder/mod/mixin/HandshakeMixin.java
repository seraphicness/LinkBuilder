package dev.seraphicness.linkbuilder.mod.mixin;

import dev.seraphicness.linkbuilder.mod.local.LocalServer;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.handshake.ClientIntent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/** Joining the local singleplayer server: the handshake carries the player's UUID (BungeeCord forwarding). */
@Mixin(Connection.class)
public abstract class HandshakeMixin {

    @ModifyArg(method = "lambda$initiateServerboundConnection$0", index = 1,
            at = @At(value = "INVOKE", target = "Lnet/minecraft/network/protocol/handshake/ClientIntentionPacket;<init>(ILjava/lang/String;ILnet/minecraft/network/protocol/handshake/ClientIntent;)V"))
    private String linkbuilder$forward(int protocol, String host, int port, ClientIntent intent) {
        return intent == ClientIntent.LOGIN ? LocalServer.handshakeHost(host, port) : host;
    }
}
