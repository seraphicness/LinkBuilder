package dev.seraphicness.linkbuilder.mod.mixin;

import dev.seraphicness.linkbuilder.mod.render.Ghosts;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.renderer.chunk.RenderSectionRegion;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Chunks are meshed with the preview's blocks in place of the world's. */
@Mixin(RenderSectionRegion.class)
public abstract class GhostRegionMixin implements BlockAndTintGetter {

    @Inject(method = "getBlockState", at = @At("HEAD"), cancellable = true)
    private void linkbuilder$block(BlockPos p, CallbackInfoReturnable<BlockState> cir) {
        BlockState g = Ghosts.at(p.getX(), p.getY(), p.getZ());
        if (g != null) {
            cir.setReturnValue(g);
        }
    }

    @Inject(method = "getFluidState", at = @At("HEAD"), cancellable = true)
    private void linkbuilder$fluid(BlockPos p, CallbackInfoReturnable<FluidState> cir) {
        BlockState g = Ghosts.at(p.getX(), p.getY(), p.getZ());
        if (g != null) {
            cir.setReturnValue(g.getFluidState());
        }
    }

    @Inject(method = "getBlockEntity", at = @At("HEAD"), cancellable = true)
    private void linkbuilder$blockEntity(BlockPos p, CallbackInfoReturnable<BlockEntity> cir) {
        BlockState g = Ghosts.at(p.getX(), p.getY(), p.getZ());
        if (g != null) {
            cir.setReturnValue(Ghosts.blockEntity(g, p));
        }
    }

    /** Where a preview opens solid ground the world has no light yet: daylight instead of black. */
    @Override
    public int getBrightness(LightLayer layer, BlockPos p) {
        int light = BlockAndTintGetter.super.getBrightness(layer, p);
        if (light == 0 && layer == LightLayer.SKY) {
            BlockState g = Ghosts.at(p.getX(), p.getY(), p.getZ());
            if (g != null && !g.isSolidRender()) {
                return 15;
            }
        }
        return light;
    }
}
