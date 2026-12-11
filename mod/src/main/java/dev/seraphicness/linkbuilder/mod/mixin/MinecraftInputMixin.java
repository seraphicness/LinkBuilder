package dev.seraphicness.linkbuilder.mod.mixin;

import dev.seraphicness.linkbuilder.mod.input.BuilderTools;
import dev.seraphicness.linkbuilder.mod.input.Capabilities;
import dev.seraphicness.linkbuilder.mod.input.Handles;
import dev.seraphicness.linkbuilder.mod.state.Hotbars;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * The mouse buttons while playing: with a builder tool in the hand they never reach the game, and with capabilities
 * on, {@link Capabilities} takes the clicks that need them.
 */
@Mixin(Minecraft.class)
public abstract class MinecraftInputMixin {

    @Inject(method = "startAttack", at = @At("HEAD"), cancellable = true)
    private void linkbuilder$startAttack(CallbackInfoReturnable<Boolean> cir) {
        if (BuilderTools.active() || Handles.attack(true) || Capabilities.attack(true)) {
            cir.setReturnValue(false);
        }
    }

    @Inject(method = "continueAttack", at = @At("HEAD"), cancellable = true)
    private void linkbuilder$continueAttack(boolean down, CallbackInfo ci) {
        if (BuilderTools.active() || down && (Handles.attack(false) || Capabilities.attack(false))) {
            ci.cancel();
        }
    }

    @Inject(method = "startUseItem", at = @At("HEAD"), cancellable = true)
    private void linkbuilder$startUseItem(CallbackInfo ci) {
        if (BuilderTools.active() || Handles.use() || Capabilities.use()) {
            ci.cancel();
        }
    }

    @Inject(method = "pickBlockOrEntity", at = @At("HEAD"), cancellable = true)
    private void linkbuilder$pick(CallbackInfo ci) {
        if (BuilderTools.active() || Handles.pick() || Hotbars.pick()) {
            ci.cancel();
        }
    }
}
