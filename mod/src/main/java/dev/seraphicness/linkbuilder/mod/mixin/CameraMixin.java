package dev.seraphicness.linkbuilder.mod.mixin;

import dev.seraphicness.linkbuilder.mod.input.CameraControl;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Applies the orbit / pinned editor camera right after vanilla aligns the camera with the player. */
@Mixin(Camera.class)
public abstract class CameraMixin {

    @Shadow
    private boolean detached;

    @Shadow
    private Entity entity;

    @Shadow
    protected abstract void setPosition(Vec3 pos);

    @Shadow
    protected abstract void setRotation(float yRot, float xRot);

    @Shadow
    public abstract float getCameraEntityPartialTicks(DeltaTracker tracker);

    @Inject(method = "update", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Camera;alignWithEntity(F)V", shift = At.Shift.AFTER))
    private void linkbuilder$editorCamera(DeltaTracker tracker, CallbackInfo ci) {
        if (!CameraControl.active() || entity == null) {
            return;
        }
        float pt = getCameraEntityPartialTicks(tracker);
        setPosition(CameraControl.eye(pt));
        setRotation(entity.getViewYRot(pt), entity.getViewXRot(pt));
        // Render the player body: the camera is no longer inside it.
        detached = true;
    }
}
