package dev.seraphicness.linkbuilder.mod.state;

import dev.seraphicness.linkbuilder.mod.Lang;

import java.util.List;

/** The editor's tools as the tool bar and the keys name them: a {@link Tool} and, for most, what its brush does. */
public final class Toolbox {

    /**
     * @param sub  brush action or quick tool the entry stands for, or empty
     * @param key  default key
     * @param icon glyph of the icon font
     */
    public record Entry(String id, String group, Tool tool, String sub, String key, String icon) {
        public String label() {
            return Lang.t("axtool." + id);
        }

        public String hint() {
            return Lang.t("ui.hint_" + tool.name().toLowerCase(java.util.Locale.ROOT));
        }

        public boolean active(ClientState s) {
            return s.tool == tool && switch (tool) {
                case BRUSH -> s.brushAction.equals(sub);
                case QUICK -> sub.isEmpty() ? !s.quickKind.equals("floodfill") : s.quickKind.equals(sub);
                default -> true;
            };
        }
    }

    public static final List<Entry> ALL = List.of(
            new Entry("magic_select", "select", Tool.MAGIC_SELECT, "", "m", "\ue663"),
            new Entry("box_select", "select", Tool.SELECT, "", "b", "\ue162"),
            new Entry("freehand_select", "select", Tool.BRUSH, "brush_select", "n", "\ue746"),
            new Entry("lasso_select", "select", Tool.LASSO, "", "l", "\ue155"),
            new Entry("move_selection", "select", Tool.GIZMO, "", "", "\ue89f"),
            new Entry("ruler", "utility", Tool.RULER, "", "", "\ue41c"),
            new Entry("annotation", "utility", Tool.ANNOTATE, "", "", "\ue0b9"),
            new Entry("inspect", "utility", Tool.INSPECT, "", "", "\ue8b6"),
            new Entry("painter", "paint", Tool.BRUSH, "paint", "p", "\ue3ae"),
            new Entry("noise_painter", "paint", Tool.BRUSH, "noise_paint", "o", "\ue3a5"),
            new Entry("biome_painter", "paint", Tool.BRUSH, "set_biome", "", "\uea63"),
            new Entry("script_brush", "paint", Tool.BRUSH, "script_run", "", "\ue86f"),
            new Entry("gradient_painter", "paint", Tool.GRADIENT, "", "", "\ue3e9"),
            new Entry("freehand_draw", "draw", Tool.BRUSH, "set", "g", "\ue3c9"),
            new Entry("sculpt_draw", "draw", Tool.BRUSH, "sculpt_add", "", "\uf8e6"),
            new Entry("rock", "draw", Tool.BRUSH, "rock", "h", "\ue3f7"),
            new Entry("weld", "draw", Tool.BRUSH, "weld", "j", "\ue3a6"),
            new Entry("melt", "draw", Tool.BRUSH, "melt", "k", "\ue80e"),
            new Entry("stamp", "draw", Tool.PASTE, "", "", "\ue982"),
            new Entry("text", "draw", Tool.TEXT, "", "", "\ue262"),
            new Entry("shape", "draw", Tool.SHAPE, "", "", "\ue574"),
            new Entry("path", "draw", Tool.PATH, "", "", "\ue922"),
            new Entry("modelling", "draw", Tool.POINTS, "", "", "\ue9f4"),
            new Entry("floodfill", "fluid", Tool.QUICK, "floodfill", "", "\ue23a"),
            new Entry("fluid_ball", "fluid", Tool.BRUSH, "fluid_ball", "", "\ue798"),
            new Entry("lake", "fluid", Tool.FLUID, "", "", "\ueb48"),
            new Entry("elevation", "height", Tool.BRUSH, "height_raise", "e", "\ue564"),
            new Entry("slope", "height", Tool.SLOPE, "", "", "\ue8e3"),
            new Entry("smooth", "shape", Tool.BRUSH, "smooth", "u", "\uebcc"),
            new Entry("distort", "shape", Tool.BRUSH, "distort", "", "\ue176"),
            new Entry("roughen", "shape", Tool.BRUSH, "roughen", "", "\ue3ea"),
            new Entry("shatter", "shape", Tool.BRUSH, "shatter", "", "\ue3ad"),
            new Entry("sculpt_grab", "sculpt", Tool.BRUSH, "sculpt_field:grab", "", "\ue925"),
            new Entry("sculpt_inflate", "sculpt", Tool.BRUSH, "sculpt_field:inflate", "", "\ue3c5"),
            new Entry("sculpt_pinch", "sculpt", Tool.BRUSH, "sculpt_field:pinch", "", "\ue3f2"),
            new Entry("sculpt_crease", "sculpt", Tool.BRUSH, "sculpt_field:crease", "", "\ue3c9"),
            new Entry("sculpt_blob", "sculpt", Tool.BRUSH, "sculpt_field:blob", "", "\ue3fa"),
            new Entry("extrude", "shape", Tool.EXTRUDE, "", "z", "\ue89e"),
            new Entry("modify", "shape", Tool.MODIFY, "", "", "\ue41a"),
            new Entry("build", "more", Tool.PLACE, "", "", "\ue146"),
            new Entry("furniture", "more", Tool.FURNITURE, "", "", "\uefed"),
            new Entry("display", "more", Tool.DISPLAY, "", "", "\ue9fe"),
            new Entry("marker", "more", Tool.MARKER, "", "", "\ue55f"),
            new Entry("quick", "more", Tool.QUICK, "", "", "\uea0b"));

    private static Entry last;

    private Toolbox() {
    }

    public static Entry byId(String id) {
        return ALL.stream().filter(e -> e.id.equals(id)).findFirst().orElseThrow();
    }

    public static Entry active(ClientState s) {
        return ALL.stream().filter(e -> e.active(s)).findFirst().orElse(null);
    }

    /** Takes a tool; taking the same one again puts it away. */
    public static void toggle(ClientState s, Entry e) {
        if (e.active(s)) {
            s.tool = Tool.NONE;
        } else {
            take(s, e);
        }
    }

    public static void take(ClientState s, Entry e) {
        Entry before = active(s);
        if (before != null && before != e) {
            last = before;
        }
        s.tool = e.tool;
        s.node = -1;
        s.lineA = s.lineB = null;
        if (e.tool == Tool.BRUSH) {
            s.brushAction = e.sub;
            s.brushExtra = "";
        } else if (e.tool == Tool.QUICK && (!e.sub.isEmpty() || s.quickKind.equals("floodfill"))) {
            s.quickKind = e.sub.isEmpty() ? "tree" : e.sub;
        }
    }

    public static Entry last() {
        return last;
    }
}
