package dev.seraphicness.linkbuilder.mod.mixin;

import dev.seraphicness.linkbuilder.mod.state.ClientState;
import dev.seraphicness.linkbuilder.mod.state.Prefs;
import net.minecraft.client.Options;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** The player's own render distance replaces the game's option (which ends at 32) as far as the server sends chunks. */
@Mixin(Options.class)
public abstract class RenderDistanceMixin {

    @Shadow
    private int serverRenderDistance;

    @Inject(method = "getEffectiveRenderDistance", at = @At("HEAD"), cancellable = true)
    private void linkbuilder$own(CallbackInfoReturnable<Integer> cir) {
        // Also called while the game starts, before there is any state to ask.
        if (serverRenderDistance > 0 && ClientState.get().viewMax > 0) {
            int own = Prefs.get().theme.viewDistance;
            if (own > 0) {
                cir.setReturnValue(Math.max(2, Math.min(own, serverRenderDistance)));
            }
        }
    }
}
