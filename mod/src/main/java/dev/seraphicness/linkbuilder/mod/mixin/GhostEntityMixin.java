package dev.seraphicness.linkbuilder.mod.mixin;

import dev.seraphicness.linkbuilder.mod.render.GhostFurniture;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Furniture a preview takes away is not drawn. */
@Mixin(EntityRenderDispatcher.class)
public abstract class GhostEntityMixin {

    @Inject(method = "shouldRender", at = @At("HEAD"), cancellable = true)
    private void linkbuilder$hide(Entity e, Frustum f, double x, double y, double z, float partial, CallbackInfoReturnable<Boolean> cir) {
        if (GhostFurniture.hidden(e)) {
            cir.setReturnValue(false);
        }
    }
}
