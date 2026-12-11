package dev.seraphicness.linkbuilder.common.action;

import java.util.List;

/**
 * Names of the editing actions carried by {@code C2S.Action}, and their argument keys.
 *
 * <p>Each action is gated server-side by the permission {@code linkbuilder.action.<name>}.
 * Unless stated, an action works on the player's current selection.
 */
public final class Actions {

    // ---- Region fills (Operations) ----
    /** args: pattern, mask? */
    public static final String SET = "set";
    /** args: from (mask), to (pattern) */
    public static final String REPLACE = "replace";
    /** args: pattern — the four vertical sides. */
    public static final String WALLS = "walls";
    /** args: pattern — every face of the box. */
    public static final String OUTLINE = "outline";
    /** args: pattern — the top layer. */
    public static final String FILL_TOP = "fill_top";
    /** args: pattern — the bottom layer. */
    public static final String FILL_BOTTOM = "fill_bottom";
    /** args: pattern — only air cells. */
    public static final String FILL_AIR = "fill_air";
    /** args: thickness?, pattern? (default air) — keep a shell, clear the inside. */
    public static final String HOLLOW = "hollow";
    /** Remove water/lava (and waterlogging). */
    public static final String DRAIN = "drain";
    /** Set air and remove furniture. args: furniture? (default true) */
    public static final String CLEAR = "clear";
    /** args: biome */
    public static final String SET_BIOME = "set_biome";
    /** Count blocks/furniture by type. */
    public static final String ANALYZE = "analyze";

    // ---- Builder ----
    /** args: dir (direction id), count, air?, furniture? */
    public static final String STACK = "stack";
    /** args: dx, dy, dz, air?, furniture? */
    public static final String MOVE = "move";

    // ---- Clipboard ----
    /** args: x,y,z (anchor; default selection min), air?, furniture? */
    public static final String COPY = "copy";
    /** Same as copy, then clears the source. */
    public static final String CUT = "cut";
    /** args: x,y,z (where the anchor lands), air?, furniture?, select? */
    public static final String PASTE = "paste";
    /** args: turns (clockwise quarter turns) */
    public static final String CLIPBOARD_ROTATE = "clipboard_rotate";
    /** args: axis (x|z) */
    public static final String CLIPBOARD_FLIP = "clipboard_flip";
    public static final String CLIPBOARD_CLEAR = "clipboard_clear";

    // ---- Generators ----
    /** args: type, x,y,z, rx,ry,rz, param?, thickness?, yaw?, pitch?, roll?, pattern, mask? */
    public static final String SHAPE = "shape";
    /** args: type, points ("x,y,z;x,y,z;…" block centres), radius?, loop?, sag?, ground?, pattern, mask? */
    public static final String PATH = "path";

    // ---- CraftEngine furniture ----
    /** args: id, variant?, x,y,z (double), yaw? */
    public static final String FURNITURE_PLACE = "furniture_place";
    /** Remove every furniture inside the selection. */
    public static final String FURNITURE_REMOVE = "furniture_remove";

    // ---- History ----
    public static final String UNDO = "undo";
    public static final String REDO = "redo";

    // ---- Player capabilities ----
    /** args: block (state text) at x,y,z — single-block place at any range (angel/infinite reach). */
    public static final String PLACE_BLOCK = "place_block";
    /** args: x,y,z */
    public static final String BREAK_BLOCK = "break_block";

    public static final List<String> ALL = List.of(
            SET, REPLACE, WALLS, OUTLINE, FILL_TOP, FILL_BOTTOM, FILL_AIR, HOLLOW, DRAIN, CLEAR, SET_BIOME, ANALYZE,
            STACK, MOVE,
            COPY, CUT, PASTE, CLIPBOARD_ROTATE, CLIPBOARD_FLIP, CLIPBOARD_CLEAR,
            SHAPE, PATH,
            FURNITURE_PLACE, FURNITURE_REMOVE,
            UNDO, REDO,
            PLACE_BLOCK, BREAK_BLOCK);

    private Actions() {
    }
}
