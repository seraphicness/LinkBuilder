package dev.seraphicness.linkbuilder.mod.mixin;

import dev.seraphicness.linkbuilder.mod.input.BuilderInput;
import net.minecraft.client.MouseHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Scroll wheel: orbit zoom, and Ctrl+wheel brush radius while building. */
@Mixin(MouseHandler.class)
public abstract class MouseScrollMixin {

    @Inject(method = "onScroll", at = @At("HEAD"), cancellable = true)
    private void linkbuilder$scroll(long window, double xOffset, double yOffset, CallbackInfo ci) {
        if (BuilderInput.onScroll(yOffset)) {
            ci.cancel();
        }
    }
}
