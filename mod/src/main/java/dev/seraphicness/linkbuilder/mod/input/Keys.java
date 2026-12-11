package dev.seraphicness.linkbuilder.mod.input;

import com.mojang.blaze3d.platform.InputConstants;
import dev.seraphicness.linkbuilder.mod.Lang;
import dev.seraphicness.linkbuilder.mod.state.Prefs;
import dev.seraphicness.linkbuilder.mod.state.Toolbox;
import net.minecraft.client.input.KeyEvent;

import java.util.ArrayList;
import java.util.List;

/**
 * Key combinations of the editor and of the builder tools. The defaults are Axiom's; each can be changed in the
 * settings panel. A combination is written {@code ctrl+shift+alt+key.keyboard.z}, empty = no key.
 */
public final class Keys {

    public record Binding(String id, String group, String def) {
        public String label() {
            if (group.equals("tools")) {
                return Toolbox.byId(id.substring(5)).label();
            }
            if (group.equals("operations") && id.startsWith("op_")) {
                return Lang.option(id.substring(3));
            }
            if (group.equals("modes")) {
                return Lang.t("ui.mode_" + id.substring(5));
            }
            return Lang.t("key." + id);
        }
    }

    /** Operations on the selection that a key can run directly. */
    public static final List<String> OPERATIONS = List.of("hollow", "walls", "outline", "fill_air", "fill_gaps", "smooth", "naturalize", "overlay",
            "stack", "drain", "fix_fluid", "snow", "thaw", "green", "autoshade", "flora", "forest", "melt", "roughen", "clear", "regen", "center");
    private static final java.util.Map<String, String> OP_KEYS = java.util.Map.of("hollow", "ctrl+alt+o", "walls", "ctrl+alt+w", "outline", "ctrl+alt+u",
            "stack", "ctrl+alt+s", "smooth", "ctrl+alt+m", "naturalize", "ctrl+alt+n", "fill_gaps", "ctrl+alt+g", "clear", "ctrl+alt+delete",
            "center", "ctrl+alt+c");

    private static final List<Binding> ALL = new ArrayList<>();

    static {
        add("edit", "confirm", "enter");
        add("edit", "undo", "ctrl+z");
        add("edit", "redo", "ctrl+y");
        add("edit", "copy", "ctrl+c");
        add("edit", "copy_air", "");
        add("edit", "paste", "ctrl+v");
        add("edit", "delete", "delete");
        add("edit", "delete_2", "backspace");
        add("edit", "cut", "ctrl+x");
        add("edit", "duplicate", "ctrl+j");
        add("edit", "extrude_point", "e");
        add("edit", "save_blueprint", "ctrl+p");
        add("edit", "select_none", "ctrl+d");
        add("edit", "select_invert", "ctrl+i");
        add("edit", "library", "ctrl+o");
        add("operations", "quick_fill", "ctrl+f");
        add("operations", "quick_replace", "ctrl+r");
        add("placement", "rotate_placement", "ctrl+r");
        add("placement", "flip_placement", "ctrl+f");
        add("placement", "paste_select", "");
        add("placement", "paste_copy", "");
        add("placement", "snap_ground", "");
        add("gizmo", "nudge_forward", "up");
        add("gizmo", "nudge_back", "down");
        add("gizmo", "nudge_left", "left");
        add("gizmo", "nudge_right", "right");
        add("gizmo", "nudge_up", "page.up");
        add("gizmo", "nudge_down", "page.down");
        add("view", "show_selection", "");
        add("view", "show_biomes", "ctrl+b");
        add("view", "show_annotations", "");
        add("view", "show_displays", "");
        add("view", "show_markers", "");
        add("view", "show_collision", "");
        add("view", "show_light", "");
        add("view", "show_structure_void", "");
        add("view", "show_ruler", "");
        add("view", "panels", "tab");
        add("view", "focus", "home");
        add("view", "radius_up", "right.bracket");
        add("view", "radius_down", "left.bracket");
        add("view", "jump", "");
        add("view", "camera", "");
        add("view", "last_tool", "");
        // Blender's ways: transform, cursor, pivot, snapping, search, pies
        add("studio", "grab", "alt+g");
        add("studio", "rotate", "alt+r");
        add("studio", "scale", "alt+s");
        add("studio", "cursor_place", "c");
        add("studio", "cursor_to_selection", "shift+c");
        add("studio", "snap_pie", "shift+s");
        add("studio", "pivot_pie", "period");
        add("studio", "snap_toggle", "shift+tab");
        add("studio", "proportional_toggle", "alt+o");
        add("studio", "search", "f3");
        add("studio", "adjust_last", "f9");
        add("studio", "repeat_last", "shift+r");
        add("studio", "tools_pie", "q");
        add("studio", "view_pie", "grave.accent");
        add("studio", "add_menu", "shift+a");
        add("studio", "maximize", "ctrl+space");
        // objects
        add("object", "object_make", "ctrl+g");
        add("object", "object_hide", "ctrl+h");
        add("object", "object_unhide", "ctrl+alt+h");
        add("object", "object_isolate", "ctrl+shift+h");
        add("object", "local_view", "slash");
        add("object", "local_view_2", "keypad.divide");
        add("object", "linked_duplicate", "alt+d");
        add("object", "sync_links", "ctrl+alt+d");
        add("object", "outliner", "ctrl+shift+o");
        // modelling
        add("model", "bool_union", "ctrl+keypad.add");
        add("model", "bool_difference", "ctrl+keypad.subtract");
        add("model", "bool_intersect", "ctrl+keypad.multiply");
        add("model", "bevel", "ctrl+shift+b");
        add("model", "inset", "i");
        add("model", "bisect", "alt+k");
        add("model", "lattice", "alt+l");
        add("model", "modifiers", "ctrl+m");
        add("model", "apply_modifiers", "ctrl+shift+m");
        add("model", "nodes", "ctrl+shift+n");
        add("model", "project_image", "");
        add("model", "sweep", "");
        // view
        add("view", "clip_region", "alt+b");
        add("view", "xray", "alt+z");
        add("view", "wireframe", "shift+z");
        add("view", "ortho", "ctrl+keypad.5");
        add("view", "view_front", "keypad.1");
        add("view", "view_right", "keypad.3");
        add("view", "view_top", "keypad.7");
        add("view", "view_back", "ctrl+keypad.1");
        add("view", "view_left", "ctrl+keypad.3");
        add("view", "view_bottom", "ctrl+keypad.7");
        add("view", "view_reset", "keypad.5");
        add("view", "orbit_left", "keypad.4");
        add("view", "orbit_right", "keypad.6");
        add("view", "orbit_up", "keypad.8");
        add("view", "orbit_down", "keypad.2");
        add("view", "view_opposite", "keypad.9");
        add("view", "view_selected", "keypad.decimal");
        add("view", "view_cursor", "alt+home");
        add("view", "zoom_in", "keypad.add");
        add("view", "zoom_out", "keypad.subtract");
        // modes and the most used operations
        String[] modes = { "edit", "brush", "terrain", "create", "model", "library", "world", "settings" };
        for (int i = 0; i < modes.length; i++) {
            add("modes", "mode_" + modes[i], "alt+" + (i + 1));
        }
        for (String op : OPERATIONS) {
            add("operations", "op_" + op, OP_KEYS.getOrDefault(op, ""));
        }
        for (Toolbox.Entry t : Toolbox.ALL) {
            add("tools", "tool_" + t.id(), t.key());
        }
    }

    /** Key layouts to start from: Axiom's (the defaults) and Blender's. */
    public static final List<String> PRESETS = List.of("axiom", "blender");

    private static final java.util.Map<String, String> BLENDER = blender();

    private static java.util.Map<String, String> blender() {
        java.util.Map<String, String> m = new java.util.HashMap<>();
        m.put("grab", "g");
        m.put("rotate", "r");
        m.put("scale", "s");
        m.put("proportional_toggle", "o");
        m.put("object_hide", "h");
        m.put("object_unhide", "alt+h");
        m.put("object_isolate", "shift+h");
        m.put("bevel", "ctrl+b");
        m.put("show_biomes", "ctrl+shift+b");
        m.put("bisect", "k");
        m.put("duplicate", "shift+d");
        m.put("delete_2", "x");
        m.put("select_none", "alt+a");
        m.put("panels", "n");
        m.put("maximize", "ctrl+space");
        m.put("quick_fill", "");
        m.put("ortho", "keypad.5");
        m.put("view_reset", "ctrl+keypad.5");
        // Tools on letters Blender uses for something else lose them.
        for (String t : List.of("freehand_draw", "noise_painter", "rock", "melt", "freehand_select", "smooth")) {
            m.put("tool_" + t, "");
        }
        return m.entrySet().stream().collect(java.util.stream.Collectors.toMap(e -> e.getKey(),
                e -> e.getValue().isEmpty() ? "" : e.getValue().substring(0, e.getValue().lastIndexOf('+') + 1) + "key.keyboard." + e.getValue().substring(e.getValue().lastIndexOf('+') + 1)));
    }

    /** Replaces every key with a layout's. */
    public static void preset(String name) {
        Prefs.get().keys.clear();
        if (name.equals("blender")) {
            Prefs.get().keys.putAll(BLENDER);
        }
        Prefs.get().save();
    }

    /** Keys used by more than one binding of the same layout (which then all run). */
    public static java.util.Set<String> clashes() {
        java.util.Map<String, Integer> n = new java.util.HashMap<>();
        for (Binding b : ALL) {
            String c = combo(b);
            if (!c.isEmpty() && !b.group.equals("placement") && !b.group.equals("gizmo")) {
                n.merge(c, 1, Integer::sum);
            }
        }
        return n.entrySet().stream().filter(e -> e.getValue() > 1).map(java.util.Map.Entry::getKey).collect(java.util.stream.Collectors.toSet());
    }

    private Keys() {
    }

    private static void add(String group, String id, String def) {
        int at = def.lastIndexOf('+') + 1;
        ALL.add(new Binding(id, group, def.isEmpty() ? "" : def.substring(0, at) + "key.keyboard." + def.substring(at)));
    }

    public static List<Binding> all() {
        return ALL;
    }

    public static String combo(Binding b) {
        return Prefs.get().keys.getOrDefault(b.id, b.def);
    }

    public static String of(KeyEvent e) {
        return (e.hasControlDownWithQuirk() ? "ctrl+" : "") + (e.hasShiftDown() ? "shift+" : "") + (e.hasAltDown() ? "alt+" : "") + InputConstants.getKey(e).getName();
    }

    /** Whether the key pressed is only Ctrl, Shift or Alt. */
    public static boolean modifier(KeyEvent e) {
        String n = InputConstants.getKey(e).getName();
        return n.endsWith("control") || n.endsWith("shift") || n.endsWith("alt") || n.endsWith("win");
    }

    /** Everything the combination stands for; which of it applies depends on what is going on. */
    public static List<String> pressed(KeyEvent e) {
        String c = of(e).replace("key.keyboard.keypad.enter", "key.keyboard.enter");
        return ALL.stream().filter(b -> combo(b).equals(c)).map(Binding::id).toList();
    }

    public static String show(String id) {
        return ALL.stream().filter(b -> b.id.equals(id)).findFirst().map(b -> text(combo(b))).orElse("");
    }

    public static String text(String combo) {
        if (combo.isEmpty()) {
            return "";
        }
        int at = combo.lastIndexOf('+') + 1;
        return combo.substring(0, at).replace("ctrl+", "Ctrl+").replace("shift+", "Shift+").replace("alt+", "Alt+")
                + InputConstants.getKey(combo.substring(at)).getDisplayName().getString();
    }
}
