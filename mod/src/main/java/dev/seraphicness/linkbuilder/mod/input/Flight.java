package dev.seraphicness.linkbuilder.mod.input;

import dev.seraphicness.linkbuilder.mod.state.ClientState;
import dev.seraphicness.linkbuilder.mod.state.Prefs;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.phys.Vec3;

/** Creative flight in the direction of the camera, with as much momentum as wanted. */
public final class Flight {

    private Flight() {
    }

    /** @return whether the player has been moved */
    public static boolean travel(LocalPlayer p) {
        Prefs.Theme t = Prefs.get().theme;
        if (!t.cameraFlight || !ClientState.get().accepted || !p.getAbilities().flying || p.isPassenger() || p.isSpectator()) {
            return false;
        }
        var k = p.input.keyPresses;
        Vec3 look = p.getLookAngle(), side = Vec3.directionFromRotation(0, p.getYRot() - 90);
        Vec3 want = look.scale((k.forward() ? 1 : 0) - (k.backward() ? 1 : 0)).add(side.scale((k.left() ? 1 : 0) - (k.right() ? 1 : 0)))
                .add(0, (k.jump() ? 1 : 0) - (k.shift() ? 1 : 0), 0);
        if (want.lengthSqr() > 1) {
            want = want.normalize();
        }
        // The speed the game itself settles at: acceleration against 9 % drag.
        double speed = p.getAbilities().getFlyingSpeed() * (p.isSprinting() ? 2 : 1) / 0.09;
        double keep = Math.clamp(t.flightMomentum / 100.0, 0, 0.98);
        Vec3 v = p.getDeltaMovement().scale(keep).add(want.scale(speed * (1 - keep)));
        p.setDeltaMovement(v.lengthSqr() < 1e-5 ? Vec3.ZERO : v);
        p.move(MoverType.SELF, p.getDeltaMovement());
        return true;
    }
}
