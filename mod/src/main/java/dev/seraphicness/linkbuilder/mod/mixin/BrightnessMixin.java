package dev.seraphicness.linkbuilder.mod.mixin;

import dev.seraphicness.linkbuilder.mod.state.Prefs;
import net.minecraft.client.renderer.LightmapRenderStateExtractor;
import net.minecraft.client.renderer.state.LightmapRenderState;
import org.joml.Vector3f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The toolbox's minimum brightness. */
@Mixin(LightmapRenderStateExtractor.class)
public abstract class BrightnessMixin {

    @Inject(method = "extract", at = @At("RETURN"))
    private void linkbuilder$brightness(LightmapRenderState state, float partialTick, CallbackInfo ci) {
        float min = Prefs.get().theme.minBrightness / 100f;
        if (min > 0 && state.ambientColor != null) {
            state.ambientColor = new Vector3f(state.ambientColor).max(new Vector3f(min));
        }
    }
}
