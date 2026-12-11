package dev.seraphicness.linkbuilder.mod.mixin;

import dev.seraphicness.linkbuilder.mod.input.Capabilities;
import dev.seraphicness.linkbuilder.mod.input.Flight;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Flying through blocks, and flying where the camera looks. */
@Mixin(Player.class)
public abstract class FlightMixin {

    @Inject(method = "tick", at = @At(value = "FIELD", target = "Lnet/minecraft/world/entity/player/Player;noPhysics:Z", opcode = Opcodes.PUTFIELD,
            shift = At.Shift.AFTER))
    private void linkbuilder$noClip(CallbackInfo ci) {
        if ((Object) this instanceof LocalPlayer p && Capabilities.noClip()) {
            p.noPhysics = true;
            p.setOnGround(false);
        }
    }

    @Inject(method = "travel", at = @At("HEAD"), cancellable = true)
    private void linkbuilder$travel(Vec3 input, CallbackInfo ci) {
        if ((Object) this instanceof LocalPlayer p && Flight.travel(p)) {
            ci.cancel();
        }
    }
}
