package dev.seraphicness.linkbuilder.mod.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.sugar.Local;
import dev.seraphicness.linkbuilder.mod.render.Ghosts;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

/** The same as {@link GhostRegionMixin} for Sodium, which reads the world its own way. */
@Pseudo
@Mixin(targets = "net.caffeinemc.mods.sodium.client.world.LevelSlice", remap = false)
public abstract class GhostSodiumSliceMixin {

    @ModifyReturnValue(method = "getBlockState(III)Lnet/minecraft/world/level/block/state/BlockState;", at = @At("RETURN"), require = 0)
    private BlockState linkbuilder$block(BlockState world, int x, int y, int z) {
        BlockState g = Ghosts.at(x, y, z);
        return g == null ? world : g;
    }

    @ModifyReturnValue(method = "getBlockEntity(III)Lnet/minecraft/world/level/block/entity/BlockEntity;", at = @At("RETURN"), require = 0)
    private BlockEntity linkbuilder$blockEntity(BlockEntity world, int x, int y, int z) {
        BlockState g = Ghosts.at(x, y, z);
        return g == null ? world : Ghosts.blockEntity(g, new BlockPos(x, y, z));
    }

    @ModifyReturnValue(method = "getBrightness(Lnet/minecraft/world/level/LightLayer;Lnet/minecraft/core/BlockPos;)I", at = @At("RETURN"), require = 0)
    private int linkbuilder$light(int light, LightLayer layer, BlockPos p) {
        if (light == 0 && layer == LightLayer.SKY) {
            BlockState g = Ghosts.at(p.getX(), p.getY(), p.getZ());
            if (g != null && !g.isSolidRender()) {
                return 15;
            }
        }
        return light;
    }

    @ModifyExpressionValue(method = "prepare", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/chunk/LevelChunkSection;hasOnlyAir()Z", ordinal = 0), require = 0)
    private static boolean linkbuilder$notEmpty(boolean empty, @Local(argsOnly = true) SectionPos p) {
        return empty && !Ghosts.covers(p.getX(), p.getY(), p.getZ());
    }
}
