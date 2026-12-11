package dev.seraphicness.linkbuilder.paper.ops;

import dev.seraphicness.linkbuilder.common.math.BlockPos;
import dev.seraphicness.linkbuilder.common.math.Box;
import dev.seraphicness.linkbuilder.common.voxel.GhostBlocks;
import dev.seraphicness.linkbuilder.paper.ce.FurnitureSnapshot;
import dev.seraphicness.linkbuilder.paper.clipboard.Clipboard;
import dev.seraphicness.linkbuilder.paper.edit.ApplyJob;
import dev.seraphicness.linkbuilder.paper.edit.FurnitureOp;
import dev.seraphicness.linkbuilder.paper.edit.Plan;
import dev.seraphicness.linkbuilder.paper.edit.Target;
import dev.seraphicness.linkbuilder.paper.world.BlockCodec;
import org.bukkit.block.data.BlockData;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Dry runs: an action with the argument {@code ghost=<key>} is computed like any other, but its
 * blocks are sent to the player who asked instead of being written to the world.
 */
public final class Ghosts {

    /** More blocks than this are not sent; the mod then shows the outline only. */
    public static final int MAX_BLOCKS = 2_000_000;

    /** Actions that do nothing but hand a plan to {@link Editor#apply}. */
    private static final Set<String> ACTIONS = Set.of("set", "replace", "walls", "outline", "fill_air", "fill_bottom", "fill_gaps",
            "fill_hole", "fill_nearest", "fill_top", "fill_unreachable", "hollow", "clear", "overlay", "naturalize", "center",
            "type_replace", "convert", "set_state", "waterlog", "drain", "drain_near", "fix_fluid", "gravity", "snow", "snow_smooth", "thaw", "green",
            "shape", "path", "point_shape", "text", "pyramid", "cylinder", "cone", "generate", "deform",
            "paste", "paste_tiled", "paste_stamp", "scatter", "stack", "move", "selection_transform", "smear", "extrude", "modify",
            "sculpt_add", "sculpt_remove", "smooth", "melt", "grow", "weld", "roughen", "distort", "displace", "shatter", "blend", "rock", "morph",
            "height_raise", "height_lower", "height_flatten", "height_smooth", "height_slope", "height_cone", "height_plane", "heightmap_image",
            "paint", "noise_paint", "gradient", "autoshade", "forest", "flora", "fluid_ball", "fluid_fill", "feature_place", "structure_place",
            "terrain_caves", "terrain_erode", "terrain_generate", "terrain_layers", "terrain_river", "terrain_road", "terrain_terrace",
            "regen", "snapshot_restore", "place_block", "break_block", "color_field", "floodfill", "modify_revolve", "modify_rotate", "modify_translate", "modify_twist", "use_block", "tool", "placement_commit", "extrude_face", "builder_smear", "builder_stack",
            "erase_connected", "script_run", "stamp_place",
            "modifiers", "boolean", "bevel", "inset", "bisect", "lattice", "soft_move", "sculpt_field", "clone", "project_image", "sweep", "nodes");

    private Ghosts() {
    }

    public static boolean wanted(Ctx c) {
        return c.args().has("ghost");
    }

    static boolean supports(String action) {
        return ACTIONS.contains(action);
    }

    static void send(Ctx c, Editor ed, Plan plan, List<FurnitureOp> ops) {
        ed.background(c, () -> {
            byte[][] out = new byte[1][];
            ApplyJob.preview(c.world(), plan, (pos, target) -> out[0] = pos.length > MAX_BLOCKS ? null : encode(ed, pos, target, ops));
            return java.util.Optional.ofNullable(out[0]);
        }, data -> {
            ed.sync().ghost(c.player(), c.args().require("ghost"), data.orElse(null));
            c.reply().result(true, "", 0);
        });
    }

    private static final class Palette {
        private final BlockCodec codec;
        private final Map<BlockData, Integer> ids = new HashMap<>();
        private final List<String> names = new ArrayList<>();
        private BlockData last;
        private int lastId;

        Palette(BlockCodec codec) {
            this.codec = codec;
        }

        int id(BlockData d) {
            if (d != last) {
                last = d;
                lastId = ids.computeIfAbsent(d, k -> {
                    names.add(codec.encode(k));
                    return names.size() - 1;
                });
            }
            return lastId;
        }
    }

    private static byte[] encode(Editor ed, long[] pos, Target[] target, List<FurnitureOp> ops) {
        int x0 = Integer.MAX_VALUE, y0 = x0, z0 = x0, x1 = Integer.MIN_VALUE, y1 = x1, z1 = x1;
        for (long l : pos) {
            BlockPos p = BlockPos.unpack(l);
            x0 = Math.min(x0, p.x());
            y0 = Math.min(y0, p.y());
            z0 = Math.min(z0, p.z());
            x1 = Math.max(x1, p.x());
            y1 = Math.max(y1, p.y());
            z1 = Math.max(z1, p.z());
        }
        if (pos.length == 0) {
            x0 = y0 = z0 = 0;
            x1 = y1 = z1 = -1;
        }
        int sx = x1 - x0 + 1, sy = y1 - y0 + 1, sz = z1 - z0 + 1;
        Palette palette = new Palette(ed.codec());
        long[] cells = new long[pos.length];
        for (int i = 0; i < pos.length; i++) {
            BlockPos p = BlockPos.unpack(pos[i]);
            cells[i] = GhostBlocks.cell(sx, sz, p.x() - x0, p.y() - y0, p.z() - z0, palette.id(target[i].data()));
        }
        List<GhostBlocks.Furniture> furniture = new ArrayList<>();
        for (FurnitureOp op : ops) {
            FurnitureSnapshot s = op.snapshot();
            furniture.add(new GhostBlocks.Furniture(ed.ce().look(s), op.kind() == FurnitureOp.Kind.ADD, s.x(), s.y(), s.z(), s.yaw(),
                    op.uuid() == null ? "" : op.uuid().toString()));
        }
        return GhostBlocks.of(new BlockPos(x0, y0, z0), sx, sy, sz, cells, palette.names, furniture).toBytes();
    }

    /**
     * A clipboard as it would be placed with its anchor at 0,0,0. Air is included, cells outside a
     * free-form copy are not.
     *
     * @return {@code null} when it has too many blocks
     */
    public static byte[] clipboard(Clipboard c, Editor ed) {
        if (c.nonAirCount() > MAX_BLOCKS || c.volume() > 16 * (long) MAX_BLOCKS) {
            return null;
        }
        Box box = c.placedBox(BlockPos.ZERO);
        BlockPos min = box.min();
        boolean air = c.volume() <= 2 * MAX_BLOCKS;
        BlockCodec.TransformCache turn = ed.codec().new TransformCache(c.transform());
        Palette palette = new Palette(ed.codec());
        Map<BlockData, BlockData> turned = new HashMap<>();
        long[] cells = new long[c.volume()];
        int n = 0;
        for (int i = 0; i < cells.length; i++) {
            BlockData d = c.block(i);
            if (d == null || !air && d.getMaterial().isAir()) {
                continue;
            }
            BlockPos p = c.transform().apply(c.relative(i)).subtract(min);
            cells[n++] = GhostBlocks.cell(box.sizeX(), box.sizeZ(), p.x(), p.y(), p.z(), palette.id(turned.computeIfAbsent(d, turn::apply)));
        }
        List<GhostBlocks.Furniture> furniture = new ArrayList<>();
        for (FurnitureSnapshot s : c.furniture()) {
            double[] q = c.transform().apply(s.x() - 0.5, s.z() - 0.5);
            furniture.add(new GhostBlocks.Furniture(ed.ce().look(s), true, q[0] + 0.5, s.y(), q[1] + 0.5, c.transform().applyYaw(s.yaw()), ""));
        }
        return GhostBlocks.of(min, box.sizeX(), box.sizeY(), box.sizeZ(), java.util.Arrays.copyOf(cells, n), palette.names, furniture).toBytes();
    }
}
