package dev.seraphicness.linkbuilder.mod.mixin;

import com.mojang.blaze3d.platform.InputConstants;
import dev.seraphicness.linkbuilder.mod.state.ClientState;
import dev.seraphicness.linkbuilder.mod.state.Hotbars;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Enter in the creative search puts the first result into the chosen hotbar slot. */
@Mixin(CreativeModeInventoryScreen.class)
public abstract class CreativeSearchMixin {

    @Shadow
    private static CreativeModeTab selectedTab;
    @Shadow
    private EditBox searchBox;

    @Inject(method = "keyPressed", at = @At("HEAD"), cancellable = true)
    private void linkbuilder$enter(KeyEvent e, CallbackInfoReturnable<Boolean> cir) {
        Minecraft mc = Minecraft.getInstance();
        if ((e.key() == InputConstants.KEY_RETURN || e.key() == InputConstants.KEY_NUMPADENTER) && ClientState.get().accepted && mc.player != null
                && selectedTab.getType() == CreativeModeTab.Type.SEARCH && !searchBox.getValue().isBlank()) {
            var items = ((CreativeModeInventoryScreen) (Object) this).getMenu().items;
            if (!items.isEmpty()) {
                ItemStack first = items.getFirst().copy();
                Hotbars.give(mc.player.getInventory().getSelectedSlot(), first);
                ((CreativeModeInventoryScreen) (Object) this).onClose();
            }
            cir.setReturnValue(true);
        }
    }
}
