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
            return group.equals("tools") ? Toolbox.byId(id.substring(5)).label() : Lang.t("key." + id);
        }
    }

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
        for (Toolbox.Entry t : Toolbox.ALL) {
            add("tools", "tool_" + t.id(), t.key());
        }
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
