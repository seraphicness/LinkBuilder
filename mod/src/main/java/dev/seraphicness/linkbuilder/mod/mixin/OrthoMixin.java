package dev.seraphicness.linkbuilder.mod.mixin;

import dev.seraphicness.linkbuilder.mod.render.Ortho;
import net.minecraft.client.Camera;
import net.minecraft.client.renderer.Projection;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** The orthographic view: the camera's projection, and what chunks are culled with, become a box. */
@Mixin(Camera.class)
public abstract class OrthoMixin {

    @Shadow
    @Final
    private Projection projection;

    @Inject(method = "createProjectionMatrixForCulling", at = @At("HEAD"), cancellable = true)
    private void linkbuilder$cullOrtho(CallbackInfoReturnable<Matrix4f> cir) {
        if (Ortho.on()) {
            cir.setReturnValue(Ortho.matrix(new Matrix4f()));
        }
    }

    @Inject(method = "update", at = @At("HEAD"))
    private void linkbuilder$own(net.minecraft.client.DeltaTracker tracker, org.spongepowered.asm.mixin.injection.callback.CallbackInfo ci) {
        Ortho.levelProjection(projection);
    }
}
