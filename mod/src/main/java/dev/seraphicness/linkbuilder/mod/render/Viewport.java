package dev.seraphicness.linkbuilder.mod.render;

import dev.seraphicness.linkbuilder.mod.Lang;
import dev.seraphicness.linkbuilder.common.math.Box;
import dev.seraphicness.linkbuilder.mod.input.CameraControl;
import dev.seraphicness.linkbuilder.mod.state.ClientState;
import dev.seraphicness.linkbuilder.mod.state.Prefs;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.Display;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.List;

/**
 * Secondary orthographic viewport (HUD panel): a top-down map or a front/side elevation of
 * the blocks around the player (or the orbit pivot), with the selection, the player and the
 * symmetry axis drawn on top. Read from the client world twice a second on a worker thread.
 */
public final class Viewport {

    /** What one refresh found: the visible block of every cell. Colours are looked up on the render thread. */
    private record Scan(String mode, int cells, int cx, int cy, int cz, BlockState[] state, long[] pos, float[] light) {
    }

    private static final Async<Scan> SCAN = new Async<>();
    private static Scan shown;
    private static int[] colors = new int[0];
    private static int cells;
    private static int cx, cy, cz;
    private static String builtMode = "";

    private Viewport() {
    }

    public static int sizePx() {
        Prefs.Theme t = Prefs.get().theme;
        return (Math.clamp(t.viewportRange, 8, 96) * 2 + 1) * Math.clamp(t.viewportPixels, 1, 4);
    }

    private static Vec3 centre(Minecraft mc) {
        return CameraControl.mode() == CameraControl.Mode.ORBIT ? CameraControl.pivot() : mc.player.position();
    }

    /** Reads the world around the centre on a worker thread. */
    private static Scan scan(ClientLevel level, String mode, int r, int cx, int cy, int cz) {
        int n = r * 2 + 1;
        Scan out = new Scan(mode, n, cx, cy, cz, new BlockState[n * n], new long[n * n], new float[n * n]);
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        for (int v = 0; v < n; v++) {
            for (int u = 0; u < n; u++) {
                switch (mode) {
                    case "north", "south", "east", "west" -> elevation(level, out, p, v * n + u, u - r, r - v, r);
                    default -> top(level, out, p, v * n + u, cx + u - r, cz + v - r);
                }
            }
        }
        return out;
    }

    private static boolean visible(BlockState st) {
        return !st.isAir() && (st.getRenderShape() != RenderShape.INVISIBLE || !st.getFluidState().isEmpty());
    }

    private static void top(ClientLevel level, Scan out, BlockPos.MutableBlockPos p, int i, int x, int z) {
        int yTop = Math.min(level.getMaxY(), out.cy + 48), yBot = Math.max(level.getMinY(), out.cy - 64);
        for (int y = yTop; y >= yBot; y--) {
            BlockState st = level.getBlockState(p.set(x, y, z));
            if (visible(st)) {
                out.state[i] = st;
                out.pos[i] = p.asLong();
                // Map-style relief: brighter when higher than the block to the north.
                out.light[i] = !level.getBlockState(p.set(x, y + 1, z - 1)).isAir() ? 0.72f
                        : level.getBlockState(p.set(x, y, z - 1)).isAir() ? 1 : 0.87f;
                return;
            }
        }
    }

    /** Front/side view: (u, v) are horizontal and vertical offsets; scan depth into the view. */
    private static void elevation(ClientLevel level, Scan out, BlockPos.MutableBlockPos p, int i, int u, int v, int depth) {
        int y = out.cy + v;
        if (y < level.getMinY() || y > level.getMaxY()) {
            return;
        }
        for (int d = -depth; d <= depth; d++) {
            switch (out.mode) {
                // Looking north (−z): right = +x, nearest = +z.
                case "north" -> p.set(out.cx + u, y, out.cz - d);
                case "south" -> p.set(out.cx - u, y, out.cz + d);
                case "east" -> p.set(out.cx + d, y, out.cz + u);
                default -> p.set(out.cx - d, y, out.cz - u);
            }
            BlockState st = level.getBlockState(p);
            if (visible(st)) {
                out.state[i] = st;
                out.pos[i] = p.asLong();
                // Darker with distance for depth cues.
                out.light[i] = d < -depth / 3 ? 1 : d < depth / 3 ? 0.87f : 0.72f;
                return;
            }
        }
    }

    private static void show(ClientLevel level, Scan s) {
        boolean top = s.mode.equals("top");
        // The face turned towards the viewer.
        Direction side = top ? Direction.UP : Direction.byName(s.mode).getOpposite();
        int[] out = new int[s.state.length];
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        for (int i = 0; i < out.length; i++) {
            int rgb = s.state[i] == null ? -1 : TextureColors.face(s.state[i], side, 0, 0, 1, 1, level, p.set(s.pos[i]));
            out[i] = rgb < 0 ? top ? 0xFF101010 : 0xFF1A2330 : shade(rgb, s.light[i]);
        }
        shown = s;
        colors = out;
        cells = s.cells;
        cx = s.cx;
        cy = s.cy;
        cz = s.cz;
        builtMode = s.mode;
    }

    private static int shade(int rgb, double b) {
        return 0xFF000000 | (int) (((rgb >> 16) & 0xFF) * b) << 16 | (int) (((rgb >> 8) & 0xFF) * b) << 8 | (int) ((rgb & 0xFF) * b);
    }

    /** Furniture and other item displays, drawn as their resource-pack item image. */
    private static void furniture(GuiGraphicsExtractor g, Minecraft mc, int x0, int y0, int size, int px) {
        int r = (cells - 1) / 2, shown = 0;
        float icon = Math.max(6, px * 1.5f);
        AABB area = new AABB(cx - r, cy - (builtMode.equals("top") ? 64 : r), cz - r, cx + r + 1, cy + (builtMode.equals("top") ? 48 : r), cz + r + 1);
        for (Display.ItemDisplay d : mc.level.getEntitiesOfClass(Display.ItemDisplay.class, area)) {
            int[] at = project(d.getX(), d.getY() + 0.5, d.getZ(), px);
            if (d.getItemStack().isEmpty() || at[0] < icon / 2 || at[1] < icon / 2 || at[0] > size - icon / 2 || at[1] > size - icon / 2) {
                continue;
            }
            Icons.draw(g, d.getItemStack(), x0 + at[0], y0 + at[1], icon);
            if (++shown >= 128) {
                return;
            }
        }
    }

    /** World (x, y, z) → panel pixel offset, or null when off-panel. */
    private static int[] project(double x, double y, double z, int px) {
        int r = (cells - 1) / 2;
        double u, v;
        switch (builtMode) {
            case "north" -> {
                u = x - cx + r;
                v = r - (y - cy);
            }
            case "south" -> {
                u = cx - x + r;
                v = r - (y - cy);
            }
            case "east" -> {
                u = z - cz + r;
                v = r - (y - cy);
            }
            case "west" -> {
                u = cz - z + r;
                v = r - (y - cy);
            }
            default -> {
                u = x - cx + r;
                v = z - cz + r;
            }
        }
        return new int[] { (int) Math.round(u * px), (int) Math.round(v * px) };
    }

    public static void draw(GuiGraphicsExtractor g, int x0, int y0) {
        Minecraft mc = Minecraft.getInstance();
        Prefs.Theme t = Prefs.get().theme;
        int size = sizePx();
        g.fill(x0 - 2, y0 - 12, x0 + size + 2, y0 + size + 2, t.panel);
        g.fill(x0 - 2, y0 - 12, x0 + size + 2, y0 - 11, t.accent);
        String title = switch (t.viewportMode) {
            case "north" -> Lang.t("viewport.viewport_north");
            case "south" -> Lang.t("viewport.viewport_south");
            case "east" -> Lang.t("viewport.viewport_east");
            case "west" -> Lang.t("viewport.viewport_west");
            default -> Lang.t("viewport.viewport_top");
        };
        g.text(mc.font, title, x0, y0 - 10, t.text, false);
        if (mc.level == null || mc.player == null) {
            return;
        }
        int r = Math.clamp(t.viewportRange, 8, 96);
        ClientLevel level = mc.level;
        Vec3 c = centre(mc);
        int x = (int) Math.floor(c.x), y = (int) Math.floor(c.y), z = (int) Math.floor(c.z);
        String mode = List.of("north", "south", "east", "west").contains(t.viewportMode) ? t.viewportMode : "top";
        Scan latest = SCAN.get(mode + r + ":" + level.dimension() + System.currentTimeMillis() / 500, () -> scan(level, mode, r, x, y, z));
        if (latest != null && latest != shown) {
            show(level, latest);
        }
        if (shown == null) {
            return;
        }
        int px = Math.clamp(t.viewportPixels, 1, 4);
        // Run-length rows keep the number of fills low.
        for (int v = 0; v < cells; v++) {
            int u = 0;
            while (u < cells) {
                int col = colors[v * cells + u];
                int end = u + 1;
                while (end < cells && colors[v * cells + end] == col) {
                    end++;
                }
                g.fill(x0 + u * px, y0 + v * px, x0 + end * px, y0 + (v + 1) * px, col);
                u = end;
            }
        }
        furniture(g, mc, x0, y0, size, px);
        ClientState s = ClientState.get();
        Box sel = s.selection();
        if (sel != null) {
            int[] a = project(sel.min().x(), sel.max().y() + 1, sel.min().z(), px);
            int[] b = project(sel.max().x() + 1, sel.min().y(), sel.max().z() + 1, px);
            outline(g, x0, y0, size, Math.min(a[0], b[0]), Math.min(a[1], b[1]), Math.max(a[0], b[0]), Math.max(a[1], b[1]), s.selectionColor());
        }
        if (!s.symmetry.equals("none")) {
            int[] a = project(s.symX, cy, s.symZ, px);
            int col = 0xFFE040FB;
            if (builtMode.equals("top")) {
                if (!s.symmetry.equals("z")) {
                    clipFill(g, x0, y0, size, a[0], 0, a[0] + 1, size, col);
                }
                if (s.symmetry.equals("z") || s.symmetry.equals("xz")) {
                    clipFill(g, x0, y0, size, 0, a[1], size, a[1] + 1, col);
                }
            } else {
                clipFill(g, x0, y0, size, a[0], 0, a[0] + 1, size, col);
            }
        }
        Vec3 pp = mc.player.position();
        int[] p = project(pp.x, pp.y + 1, pp.z, px);
        clipFill(g, x0, y0, size, p[0] - 2, p[1] - 2, p[0] + 2, p[1] + 2, 0xFFFFFFFF);
        if (builtMode.equals("top")) {
            double yaw = Math.toRadians(mc.player.getYRot());
            int fx = p[0] + (int) Math.round(-Math.sin(yaw) * 6), fz = p[1] + (int) Math.round(Math.cos(yaw) * 6);
            clipFill(g, x0, y0, size, Math.min(p[0], fx), Math.min(p[1], fz), Math.max(p[0], fx) + 1, Math.max(p[1], fz) + 1, 0xAAFFFFFF);
        }
    }

    private static void outline(GuiGraphicsExtractor g, int x0, int y0, int size, int x1, int y1, int x2, int y2, int col) {
        clipFill(g, x0, y0, size, x1, y1, x2, y1 + 1, col);
        clipFill(g, x0, y0, size, x1, y2 - 1, x2, y2, col);
        clipFill(g, x0, y0, size, x1, y1, x1 + 1, y2, col);
        clipFill(g, x0, y0, size, x2 - 1, y1, x2, y2, col);
    }

    private static void clipFill(GuiGraphicsExtractor g, int x0, int y0, int size, int a, int b, int c, int d, int col) {
        a = Math.clamp(a, 0, size);
        c = Math.clamp(c, 0, size);
        b = Math.clamp(b, 0, size);
        d = Math.clamp(d, 0, size);
        if (c > a && d > b) {
            g.fill(x0 + a, y0 + b, x0 + c, y0 + d, col);
        }
    }
}
