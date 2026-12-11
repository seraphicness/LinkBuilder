package dev.seraphicness.linkbuilder.mod.render;

import dev.seraphicness.linkbuilder.common.protocol.PaletteEntry;
import dev.seraphicness.linkbuilder.common.voxel.ThumbLayout;
import dev.seraphicness.linkbuilder.mod.state.ClientState;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.core.Direction;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 16×16 top-down blueprint preview painted from this client's block textures (small builds show
 * the texture itself, large ones its average), with furniture drawn as its item image.
 */
public final class BlueprintThumb {

    private record Furniture(ItemStack icon, float x, float z, float size) {
    }

    private record Image(Object generation, int[] argb, List<Furniture> furniture) {
    }

    private static final Map<String, Image> CACHE = new HashMap<>();

    private BlueprintThumb() {
    }

    public static boolean has(Map<String, String> row) {
        return row.getOrDefault("thumb_cells", "").length() == 512 && row.containsKey("thumb_palette");
    }

    public static void draw(GuiGraphicsExtractor g, Map<String, String> row, int x, int y) {
        String key = row.get("thumb_cells") + row.get("thumb_palette") + row.get("size") + row.get("thumb_furniture");
        Image img = CACHE.get(key);
        if (img == null || img.generation != TextureColors.generation()) {
            if (CACHE.size() > 512) {
                CACHE.clear();
            }
            img = build(row);
            CACHE.put(key, img);
        }
        for (int t = 0; t < 256; t++) {
            if (img.argb[t] != 0) {
                g.fill(x + t % 16, y + t / 16, x + t % 16 + 1, y + t / 16 + 1, img.argb[t]);
            }
        }
        for (Furniture f : img.furniture) {
            Icons.draw(g, f.icon, x + f.x, y + f.z, f.size);
        }
    }

    private static Image build(Map<String, String> row) {
        ClientState s = ClientState.get();
        String[] dims = row.getOrDefault("size", "1x1x1").split("x");
        int sx = Integer.parseInt(dims[0]), sz = Integer.parseInt(dims[2]);
        double step = ThumbLayout.step(sx, sz);
        String[] palette = row.get("thumb_palette").split("\n");
        BlockState[] states = new BlockState[palette.length];
        for (int i = 0; i < palette.length; i++) {
            states[i] = TextureColors.state(palette[i], s);
        }
        int[] out = new int[256];
        String cells = row.get("thumb_cells");
        for (int t = 0; t < 256; t++) {
            int id = Integer.parseInt(cells.substring(t * 2, t * 2 + 2), 16) - 1;
            int[] cell = ThumbLayout.cell(sx, sz, t % 16, t / 16);
            if (id < 0 || id >= states.length || states[id] == null || cell == null) {
                continue;
            }
            // The part of the block this texel covers; a texel as big as a block shows all of it.
            double u = 0, v = 0, w = 1;
            if (step < 1) {
                u = ThumbLayout.block(sx, step, t % 16) - cell[0];
                v = ThumbLayout.block(sz, step, t / 16) - cell[1];
                w = step;
            }
            int c = TextureColors.face(states[id], Direction.UP, u, v, u + w, v + w, null, null);
            out[t] = c < 0 ? 0 : 0xFF000000 | c;
        }
        List<Furniture> furniture = new ArrayList<>();
        for (String line : row.getOrDefault("thumb_furniture", "").split("\n")) {
            String[] p = line.split(" ");
            if (p.length != 3) {
                continue;
            }
            for (PaletteEntry e : s.palette) {
                if (e.isFurniture() && e.id().equals(p[0])) {
                    furniture.add(new Furniture(Icons.of(e), (float) ThumbLayout.texel(sx, step, Double.parseDouble(p[1])),
                            (float) ThumbLayout.texel(sz, step, Double.parseDouble(p[2])), (float) Math.clamp(1 / step, 4, 16)));
                    break;
                }
            }
        }
        return new Image(TextureColors.generation(), out, furniture);
    }
}
