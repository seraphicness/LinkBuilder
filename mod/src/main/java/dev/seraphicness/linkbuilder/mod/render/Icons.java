package dev.seraphicness.linkbuilder.mod.render;

import dev.seraphicness.linkbuilder.common.protocol.PaletteEntry;
import dev.seraphicness.linkbuilder.mod.state.ClientState;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomModelData;
import net.minecraft.world.level.block.state.BlockState;

import java.util.List;

/** Resource-pack item images of CraftEngine blocks and furniture. */
public final class Icons {

    private Icons() {
    }

    /** {@code null} for a block without an item: {@link #drawBlock} shows its texture. */
    public static ItemStack of(PaletteEntry e) {
        if (e.iconBase() == null && e.isBlock()) {
            return null;
        }
        Item base = Items.PAPER;
        if (e.iconBase() != null) {
            Identifier id = Identifier.tryParse(e.iconBase());
            if (id != null && BuiltInRegistries.ITEM.containsKey(id)) {
                base = BuiltInRegistries.ITEM.getValue(id);
            }
        }
        ItemStack stack = new ItemStack(base);
        if (e.iconModel() != null) {
            Identifier model = Identifier.tryParse(e.iconModel());
            if (model != null) {
                stack.set(DataComponents.ITEM_MODEL, model);
            }
        }
        if (e.iconData() != 0) {
            stack.set(DataComponents.CUSTOM_MODEL_DATA, new CustomModelData(List.of(e.iconData()), List.of(), List.of(), List.of()));
        }
        return stack;
    }

    /** The side texture of a block, centred at (x, y); {@code false} if this client has none for it. */
    public static boolean drawBlock(GuiGraphicsExtractor g, String stateText, float x, float y, int size) {
        BlockState state = TextureColors.state(stateText, ClientState.get());
        TextureAtlasSprite sprite = state == null ? null : TextureColors.sprite(state);
        if (sprite == null) {
            return false;
        }
        g.blitSprite(RenderPipelines.GUI_TEXTURED, sprite, Math.round(x - size / 2f), Math.round(y - size / 2f), size, size);
        return true;
    }

    /** Draws an item centred at (x, y), {@code size} GUI pixels wide. */
    public static void draw(GuiGraphicsExtractor g, ItemStack stack, float x, float y, float size) {
        g.pose().pushMatrix();
        g.pose().translate(x - size / 2, y - size / 2);
        g.pose().scale(size / 16f, size / 16f);
        g.fakeItem(stack, 0, 0);
        g.pose().popMatrix();
    }
}
