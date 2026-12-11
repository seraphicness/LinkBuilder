package dev.seraphicness.linkbuilder.mod.mixin;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.renderer.texture.SpriteContents;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** The sprite's CPU-side pixels (kept by vanilla for {@code isTransparent}), for texture colour sampling. */
@Mixin(SpriteContents.class)
public interface SpriteContentsAccessor {

    @Accessor("originalImage")
    NativeImage linkbuilder$originalImage();
}
