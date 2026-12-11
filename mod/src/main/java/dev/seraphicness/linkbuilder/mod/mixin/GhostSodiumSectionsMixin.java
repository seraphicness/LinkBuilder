package dev.seraphicness.linkbuilder.mod.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.seraphicness.linkbuilder.mod.render.Ghosts;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

/** Sections that hold only preview blocks are not empty. */
@Pseudo
@Mixin(targets = "net.caffeinemc.mods.sodium.client.render.chunk.RenderSectionManager", remap = false)
public abstract class GhostSodiumSectionsMixin {

    @ModifyExpressionValue(method = "onSectionAdded", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/chunk/LevelChunkSection;hasOnlyAir()Z"), require = 0)
    private boolean linkbuilder$notEmpty(boolean empty, int x, int y, int z) {
        return empty && !Ghosts.covers(x, y, z);
    }
}
