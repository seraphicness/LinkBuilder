package dev.seraphicness.linkbuilder.mod.mixin;

import dev.seraphicness.linkbuilder.mod.render.Ortho;
import net.minecraft.client.renderer.Projection;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Only the camera's projection turns orthographic; the interface's keeps its own. */
@Mixin(Projection.class)
public abstract class ProjectionMixin {

    @Inject(method = "getMatrix", at = @At("HEAD"), cancellable = true)
    private void linkbuilder$ortho(Matrix4f dest, CallbackInfoReturnable<Matrix4f> cir) {
        if (Ortho.on() && Ortho.isLevel((Projection) (Object) this)) {
            cir.setReturnValue(Ortho.matrix(dest));
        }
    }

    /** Cached products of the matrix are made again whenever the view changes between the two kinds or zooms. */
    @Inject(method = "getMatrixVersion", at = @At("RETURN"), cancellable = true)
    private void linkbuilder$version(CallbackInfoReturnable<Long> cir) {
        if (Ortho.isLevel((Projection) (Object) this)) {
            cir.setReturnValue(cir.getReturnValue() + Ortho.version() * 1_000_003L);
        }
    }
}
