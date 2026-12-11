package dev.seraphicness.linkbuilder.mod.mixin;

import com.mojang.blaze3d.platform.InputConstants;
import dev.seraphicness.linkbuilder.mod.input.BuilderInput;
import net.minecraft.client.KeyboardHandler;
import net.minecraft.client.Minecraft;
import net.minecraft.client.input.KeyEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Ctrl+Z, Ctrl+C, 0… while playing: combinations the game's own key settings cannot express. */
@Mixin(KeyboardHandler.class)
public abstract class KeyboardMixin {

    @Inject(method = "keyPress", at = @At("HEAD"), cancellable = true)
    private void linkbuilder$key(long window, int action, KeyEvent e, CallbackInfo ci) {
        Minecraft mc = Minecraft.getInstance();
        if (action == InputConstants.PRESS && mc.player != null && mc.gui.screen() == null && mc.gui.overlay() == null && BuilderInput.gameKey(e)) {
            ci.cancel();
        }
    }
}
