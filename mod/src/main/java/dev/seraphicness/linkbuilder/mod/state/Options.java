package dev.seraphicness.linkbuilder.mod.state;

import dev.seraphicness.linkbuilder.common.action.ActionArgs;
import dev.seraphicness.linkbuilder.common.action.ScriptTemplate;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The settings of each brush: one table for the panel that shows them, the arguments they become and the file that keeps them.
 */
public final class Options {

    public enum Kind { NUMBER, WHOLE, FLAG, CHOICE, TEXT }

    /** @param when {@code other=value|value}: only offered and sent while another option has one of these values; empty = always */
    public record Option(String arg, Kind kind, String def, double min, double max, double step, List<String> choices, String when) {

        Option when(String condition) {
            return new Option(arg, kind, def, min, max, step, choices, condition);
        }
    }

    private static final Map<String, List<Option>> TABLE = new HashMap<>();

    private Options() {
    }

    private static Option number(String arg, double def, double min, double max, double step) {
        return new Option(arg, Kind.NUMBER, Double.toString(def), min, max, step, List.of(), "");
    }

    private static Option whole(String arg, int def, int min, int max) {
        return new Option(arg, Kind.WHOLE, Integer.toString(def), min, max, 1, List.of(), "");
    }

    private static Option flag(String arg, boolean def) {
        return new Option(arg, Kind.FLAG, Boolean.toString(def), 0, 0, 0, List.of(), "");
    }

    private static Option choice(String arg, String... choices) {
        return new Option(arg, Kind.CHOICE, choices[0], 0, 0, 0, List.of(choices), "");
    }

    private static Option text(String arg) {
        return new Option(arg, Kind.TEXT, "", 0, 0, 0, List.of(), "");
    }

    private static void put(String action, Object... parts) {
        List<Option> all = new ArrayList<>();
        for (Object p : parts) {
            if (p instanceof Option o) {
                all.add(o);
            } else {
                ((List<?>) p).forEach(o -> all.add((Option) o));
            }
        }
        TABLE.put(action, List.copyOf(all));
    }

    private static List<Option> noise(double scale) {
        return List.of(choice("noise", "simplex", "perlin", "white", "splatter", "voronoi", "voronoi_edges", "worley", "metaball"),
                number("scale", scale, 0.5, 256, 0.5), flag("anisotropic", false),
                number("scale_x", scale, 0.5, 256, 0.5).when("anisotropic=true"), number("scale_y", scale, 0.5, 256, 0.5).when("anisotropic=true"),
                number("scale_z", scale, 0.5, 256, 0.5).when("anisotropic=true"),
                flag("volume", true), whole("octaves", 1, 1, 8), number("lacunarity", 2, 0.1, 8, 0.1).when("noise=simplex|perlin"),
                number("gain", 0.5, 0, 2, 0.05).when("noise=simplex|perlin"), number("jitter", 1, 0, 1, 0.05).when("noise=voronoi|voronoi_edges|worley"),
                number("range", 1, 0.1, 4, 0.1).when("noise=metaball"));
    }

    static {
        List<Option> restyle = List.of(flag("copy_props", false), flag("type_replace", false));
        List<Option> height = List.of(choice("curve", "smooth", "linear", "sphere", "sharp", "flat"), number("smoothing", 0, 0, 8, 0.25), whole("y_limit", 0, 0, 384));
        put("paint", choice("source", "active", "tiled", "stamped", "gradient"), flag("surface", true), whole("depth", 1, 1, 16).when("surface=true"),
                flag("merge", false).when("source=stamped|gradient"), flag("air", false).when("source=tiled|stamped"), restyle);
        put("noise_paint", noise(8), choice("spread", "share", "limit"), text("limits").when("spread=limit"), number("threshold", 0, 0, 1, 0.05), flag("surface", true), restyle);
        put("gradient", choice("axis", "y", "x", "z", "radial"), choice("interpolation", "linear", "nearest", "bezier"), choice("dither", "bayer", "random", "none"),
                flag("surface", false), flag("merge", false), restyle);
        // The gradient tool: its two points give the direction.
        put("gradient_line", choice("dither", "bayer", "random", "none"), flag("surface", false), flag("merge", false), restyle);
        put("set_biome", flag("vertical", false));
        List<Option> sculpt = List.of(number("power", 1.5, 0, 16, 0.25), flag("invert", false), flag("mask_y", false), flag("denoise", true));
        put("sculpt_add", sculpt);
        put("sculpt_remove", sculpt);
        put("rock", number("noise_radius", 2, 1, 32, 0.5), number("roughness", 0.35, 0, 1, 0.05), number("flatten", 1, 0.1, 2, 0.05), number("deviation", 1, 0, 8, 0.25),
                number("meld", 1, 0, 3, 0.25), flag("replace_solid", false));
        put("weld", number("deviation", 2, 0.3, 8, 0.1), number("threshold", 0.5, 0, 1, 0.05), flag("replace_solid", false), flag("existing", false));
        put("melt", number("deviation", 2, 0.3, 8, 0.1), number("threshold", 0.5, 0, 1, 0.05));
        put("grow", whole("neighbours", 1, 1, 6));
        put("smooth", number("deviation", 2, 0.3, 8, 0.1), choice("mode", "stable", "melt", "grow"), number("ratio", 1, 0, 2, 0.05).when("mode=melt|grow"), flag("fix_edges", true));
        put("roughen", number("amount", 0.35, 0, 1, 0.05), whole("faces", 1, 1, 4));
        put("distort", noise(8), flag("each_axis", false), number("amount", 3, 0, 16, 0.5).when("each_axis=false"), number("amount_x", 3, 0, 16, 0.5).when("each_axis=true"),
                number("amount_y", 3, 0, 16, 0.5).when("each_axis=true"), number("amount_z", 3, 0, 16, 0.5).when("each_axis=true"), flag("smooth_edges", true));
        put("displace", noise(8), number("amount", 4, 0, 32, 0.5));
        put("shatter", number("scale", 6, 1, 64, 0.5), number("width", 1, 0.1, 16, 0.1), choice("dims", "3d", "x", "y", "z"), number("jitter", 1, 0, 1, 0.05), flag("active", false));
        put("blend", number("amount", 0.5, 0, 1, 0.05));
        put("smear", flag("air", false));
        put("height_raise", number("amount", 1, 0.1, 32, 0.1), height);
        put("height_lower", number("amount", 1, 0.1, 32, 0.1), height);
        put("height_flatten", choice("direction", "both", "up", "down"), height);
        put("height_smooth", whole("kernel", 2, 1, 8), whole("passes", 1, 1, 10), height);
        put("height_slope", choice("type", "plane", "cone"), height);
        put("fluid_ball", choice("fluid", "water", "lava", "snow"), whole("length", 0, 0, 64), whole("quality", 4, 1, 16), flag("fill_edges", true), flag("infinite", true),
                flag("support", false), flag("remove_loose", false), flag("waterlog", true).when("fluid=water"));
        put("fluid_fill", choice("fluid", "water", "lava"), whole("radius", 48, 1, 128), flag("waterlog", true).when("fluid=water"));
        put("stamp", choice("onto", "ground", "walls", "ceiling", "any"), number("chance", 1, 0, 1, 0.05), number("spacing", 1, 0, 10, 0.1), choice("place", "immediate", "deferred"), flag("random_yaw", false), flag("random_flip", false),
                flag("keep", false), flag("foundation", false), flag("gravity", false));
        put("animated_rebuild", number("start", 1, 0, 60, 0.5), number("max", 1, 0, 60, 0.1), number("same", 0.05, 0, 10, 0.05), number("different", 0.1, 0, 10, 0.05),
                number("air_delay", 0.1, 0, 10, 0.05), number("random_delay", 0.05, 0, 10, 0.05), number("horizontal", 1, 0, 10, 0.1), number("vertical_delay", 1, 0, 10, 0.1));
        put("autoshade", flag("automatic", false), number("ao", 0.35, 0, 1, 0.05), number("sun", 0.4, 0, 1, 0.05), number("gi", 0.25, 0, 1, 0.05));
        put("path", choice("profile", "sphere", "flat", "clipboard"), flag("smooth", false).when("profile=sphere|flat"), flag("keep", false));
        put("text", flag("full_blocks", true), flag("keep", false));
        put("shape", choice("pivot", "centre", "base"), whole("melt", 0, 0, 8), flag("keep", false));
        put("points", flag("keep", false));
    }

    public static List<Option> of(String action) {
        return TABLE.getOrDefault(action, List.of());
    }

    private static Map<String, String> values() {
        return Prefs.get().options;
    }

    public static String get(String action, Option o) {
        return values().getOrDefault(action + "." + o.arg, o.def);
    }

    public static String raw(String key, String def) {
        return values().getOrDefault(key, def);
    }

    public static void set(String key, String value) {
        values().put(key, value);
    }

    public static boolean shown(String action, Option o) {
        if (o.when.isEmpty()) {
            return true;
        }
        String[] c = o.when.split("=", 2);
        return of(action).stream().filter(p -> p.arg.equals(c[0])).anyMatch(p -> shown(action, p) && List.of(c[1].split("\\|")).contains(get(action, p)));
    }

    /** Adds the settings of an action to its arguments. */
    public static ActionArgs add(String action, ActionArgs a) {
        for (Option o : of(action)) {
            if (shown(action, o) && !(o.kind == Kind.TEXT && get(action, o).isBlank())) {
                a.put(o.arg, get(action, o));
            }
        }
        return a;
    }

    // ------------------------------------------------------------- script brush

    /** The source written in the editor; empty = the brush uses a script saved on the server. */
    public static String script() {
        return raw("script.source", "");
    }

    private static String parsed;
    private static ScriptTemplate template;

    public static ScriptTemplate template() {
        if (!script().equals(parsed)) {
            parsed = script();
            template = ScriptTemplate.parse(parsed);
        }
        return template;
    }

    public static String variable(ScriptTemplate.Variable v) {
        return raw("script.v." + v.kind() + "." + v.title(), v.value());
    }

    public static void variable(ScriptTemplate.Variable v, String value) {
        set("script.v." + v.kind() + "." + v.title(), value);
    }

    public static void script(ActionArgs a) {
        if (script().isBlank()) {
            return;
        }
        a.put("source", script());
        List<ScriptTemplate.Variable> all = template().variables();
        for (int i = 0; i < all.size(); i++) {
            a.put("v" + i, variable(all.get(i)));
        }
    }

    // ------------------------------------------------------------------ presets

    /** The settings of one action, for a preset. */
    public static Map<String, String> capture(String action) {
        Map<String, String> m = new java.util.TreeMap<>();
        of(action).forEach(o -> m.put("o." + action + "." + o.arg, get(action, o)));
        return m;
    }

    public static void apply(Map<String, String> preset) {
        preset.forEach((k, v) -> {
            if (k.startsWith("o.")) {
                values().put(k.substring(2), v);
            }
        });
    }

    /** The table's name for what the player holds; empty if the tool has no settings here. */
    public static String current(ClientState s) {
        return switch (s.tool) {
            case BRUSH -> s.brushAction;
            case SLOPE -> "height_slope";
            case GRADIENT -> "gradient_line";
            case FLUID -> "fluid_fill";
            case PATH -> "path";
            case TEXT -> "text";
            case SHAPE -> "shape";
            case POINTS -> "points";
            default -> "";
        };
    }
}
