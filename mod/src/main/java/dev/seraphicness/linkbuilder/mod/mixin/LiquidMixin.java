package dev.seraphicness.linkbuilder.mod.mixin;

import dev.seraphicness.linkbuilder.mod.state.Prefs;
import net.minecraft.client.renderer.block.FluidRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** The toolbox's liquid opacity. */
@Mixin(FluidRenderer.class)
public abstract class LiquidMixin {

    @ModifyVariable(method = "vertex", at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private int linkbuilder$opacity(int color) {
        int percent = Prefs.get().theme.liquidOpacity;
        return percent >= 100 ? color : (color >>> 24) * percent / 100 << 24 | color & 0xFFFFFF;
    }
}
