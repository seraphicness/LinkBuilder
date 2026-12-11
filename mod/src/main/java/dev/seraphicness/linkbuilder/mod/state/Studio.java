package dev.seraphicness.linkbuilder.mod.state;

import dev.seraphicness.linkbuilder.common.action.ActionArgs;
import dev.seraphicness.linkbuilder.common.math.BlockPos;
import dev.seraphicness.linkbuilder.common.math.Box;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.Set;

/**
 * What the modelling tools share, as in Blender: the 3D cursor, the pivot, snapping, proportional editing, the
 * last operation (to adjust or repeat it) and how the view draws.
 */
public final class Studio {

    /** Where new things go and what can be turned around; {@code null} until placed. */
    public static Vec3 cursor;

    /** What turning and scaling go around: bounds (the middle), cursor, bottom (middle of the underside). */
    public static final List<String> PIVOTS = List.of("bounds", "cursor", "bottom");
    public static String pivot = "bounds";

    /** Snapping while moving: increment (steps of {@link #snapStep}), surface (stand on blocks), cursor. Ctrl inverts. */
    public static final List<String> SNAPS = List.of("increment", "surface", "cursor");
    public static boolean snap;
    public static String snapTo = "increment";
    public static double snapStep = 1;

    /** Moving the selection drags its surroundings along, less with distance. */
    public static boolean proportional;
    public static double propRadius = 6;
    /** The falloff curve: weights from the middle to the edge, as the server reads them; empty = smooth. */
    public static String falloff = "";

    /** How brushes are laid: dots (every tick), space (every so far), line (from press to release). */
    public static final List<String> STROKES = List.of("dots", "space", "line");
    public static String stroke = "dots";
    public static double strokeSpacing = 0.5;

    // ------------------------------------------------------------------ view

    public static boolean xray, wireframe, ortho;
    /** Height of the orthographic view in blocks. */
    public static double orthoSize = 48;

    // ---------------------------------------------------------- last operation

    /** Actions that change no blocks, or are steps of a bigger one: not offered to adjust or repeat. */
    private static final Set<String> NOT_OPERATIONS = Set.of("undo", "redo", "target_info", "analyze", "count", "calculate", "read_blocks",
            "placement_begin", "placement_cancel", "placement_commit", "history_preview", "history_list", "copy", "clip_download", "clip_upload",
            "teleport", "navigate", "fly_speed", "noclip", "gamemode", "invulnerable", "search_item", "chunk_info", "biome_info", "diagnostics",
            "use_block", "use_break", "use_tinker", "break_block", "place_block", "palette_sort", "global_mask", "tool", "clipboard_clear");

    public static String lastAction;
    public static ActionArgs lastArgs;
    public static int lastRequest = -1;

    private Studio() {
    }

    /** Called with every action sent; remembers the ones worth adjusting. */
    public static void sent(String action, ActionArgs args, int request) {
        if (request < 0 || args.asMap().containsKey("ghost") || NOT_OPERATIONS.contains(action) || action.endsWith("_list")
                || action.startsWith("select") || action.startsWith("display_") || action.startsWith("marker_") || action.startsWith("annotation_")
                || action.startsWith("world_") || action.startsWith("snapshot_") || action.startsWith("blueprint_") || action.startsWith("schematic_")
                || action.startsWith("script_") && !action.equals("script_run") || action.endsWith("_delete")) {
            return;
        }
        lastAction = action;
        lastArgs = ActionArgs.create();
        args.asMap().forEach(lastArgs::put);
        lastRequest = request;
    }

    /** The point turning and scaling go around, for a box. */
    public static Vec3 pivotOf(Box b) {
        if (pivot.equals("cursor") && cursor != null) {
            return cursor;
        }
        double cx = (b.min().x() + b.max().x() + 1) / 2.0, cz = (b.min().z() + b.max().z() + 1) / 2.0;
        return pivot.equals("bottom") ? new Vec3(cx, b.min().y(), cz) : new Vec3(cx, (b.min().y() + b.max().y() + 1) / 2.0, cz);
    }

    public static BlockPos cursorBlock() {
        return cursor == null ? null : new BlockPos((int) Math.floor(cursor.x), (int) Math.floor(cursor.y), (int) Math.floor(cursor.z));
    }
}
