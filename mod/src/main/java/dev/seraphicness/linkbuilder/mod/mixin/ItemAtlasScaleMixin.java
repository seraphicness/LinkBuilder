package dev.seraphicness.linkbuilder.mod.mixin;

import dev.seraphicness.linkbuilder.mod.gui.ui.Ui;
import net.minecraft.client.gui.render.GuiRenderer;
import net.minecraft.client.renderer.state.WindowRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * While an editor screen is open, item images are drawn into the item atlas at the editor's own scale, so the
 * 32-unit icons come out sharp. Only the atlas resolution changes: the game's GUI scale, and so the size of the
 * hotbar, chat and messages, stays what the player chose.
 */
@Mixin(GuiRenderer.class)
public abstract class ItemAtlasScaleMixin {

    @Redirect(method = "getGuiScaleInvalidatingItemAtlasIfChanged",
            at = @At(value = "FIELD", target = "Lnet/minecraft/client/renderer/state/WindowRenderState;guiScale:I"))
    private int linkbuilder$atlasScale(WindowRenderState state) {
        return Ui.sharpItems() ? Math.max(state.guiScale, Ui.guiScale()) : state.guiScale;
    }
}
