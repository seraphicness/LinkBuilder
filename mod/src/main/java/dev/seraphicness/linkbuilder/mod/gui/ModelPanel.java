package dev.seraphicness.linkbuilder.mod.gui;

import dev.seraphicness.linkbuilder.common.action.ActionArgs;
import dev.seraphicness.linkbuilder.common.math.BlockPos;
import dev.seraphicness.linkbuilder.common.math.Box;
import dev.seraphicness.linkbuilder.mod.Lang;
import dev.seraphicness.linkbuilder.mod.gui.ui.Icon;
import dev.seraphicness.linkbuilder.mod.gui.ui.Ui;
import dev.seraphicness.linkbuilder.mod.gui.ui.Ui.Button;
import dev.seraphicness.linkbuilder.mod.gui.ui.Ui.Check;
import dev.seraphicness.linkbuilder.mod.gui.ui.Ui.Item;
import dev.seraphicness.linkbuilder.mod.input.Lattice;
import dev.seraphicness.linkbuilder.mod.input.Picker;
import dev.seraphicness.linkbuilder.mod.input.Targeting;
import dev.seraphicness.linkbuilder.mod.net.LocalFiles;
import dev.seraphicness.linkbuilder.mod.render.Ghosts;
import dev.seraphicness.linkbuilder.mod.state.ClientState;
import dev.seraphicness.linkbuilder.mod.state.Objects;
import dev.seraphicness.linkbuilder.mod.state.Objects.Obj;
import dev.seraphicness.linkbuilder.mod.state.Studio;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The modelling mode, Blender's way: objects and collections (the outliner), a modifier stack that changes nothing
 * until applied, boolean, bevel, inset, bisect, lattice, sweep, image projection and geometry nodes.
 */
final class ModelPanel {

    private final Ui ui;
    private final EditorPanels panels;

    String collection = "", newName = "", rename = "";
    boolean preview = true;
    // modifier stack of the selection when no object is active
    String looseStack = "";
    String boolOp = "difference", boolWith = "object";
    int bevelRadius = 1;
    String bevelMode = "stairs", bevelEdges = "all";
    int insetMargin = 1, insetDepth = 1;
    String insetPattern = "", insetFrame = "";
    String bisectNormal = "view", bisectMode = "remove_front", bisectFill = "";
    double bisectGap = 4, bisectYaw = 0, bisectPitch = 0;
    int latticeRes = 2;
    String sweepProfile = "circle", sweepPattern = "";
    double sweepRadius = 2, sweepTwist = 0;
    boolean sweepHollow, sweepClosed;
    String imageFile = "", imageName = "", imageDir = "auto", imageMode = "surface", imagePalette = "all";
    int imageDepth = 1;
    boolean imageDither = true;
    String graph = NodeGraph.EXAMPLE;
    /** What the panel previews this frame; the first one asked wins. */
    private String previewing;

    ModelPanel(Ui ui, EditorPanels panels) {
        this.ui = ui;
        this.panels = panels;
    }

    private static ClientState s() {
        return ClientState.get();
    }

    private static Button b(String label, Runnable r) {
        return Button.of(label, r);
    }

    private static void act(String action, ActionArgs a) {
        s().action(action, a);
    }

    void draw() {
        previewing = null;
        if (ui.section("m_studio", Lang.t("studio.title"))) {
            panels.studioSection();
        }
        if (ui.section("outliner", Lang.t("model.outliner"))) {
            outliner();
        }
        if (ui.section("obj_active", Lang.t("model.object"))) {
            object();
        }
        if (ui.section("modifiers", Lang.t("model.modifiers"))) {
            modifiers();
        }
        if (ui.section("m_bool", Lang.t("model.boolean"))) {
            bool();
        }
        if (ui.section("m_bevel", Lang.t("model.bevel"))) {
            bevel();
        }
        if (ui.section("m_inset", Lang.t("model.inset"))) {
            inset();
        }
        if (ui.section("m_bisect", Lang.t("model.bisect"))) {
            bisect();
        }
        if (ui.section("m_lattice", Lang.t("model.lattice"))) {
            lattice();
        }
        if (ui.section("m_sweep", Lang.t("model.sweep"))) {
            sweep();
        }
        if (ui.section("m_image", Lang.t("model.image"))) {
            image();
        }
        if (ui.section("m_nodes", Lang.t("model.nodes"))) {
            nodes();
        }
        if (ui.section("m_materials", Lang.t("model.materials"))) {
            materials();
        }
    }

    /** Shows what an action would do while its section asks for it. */
    private void show(String action, ActionArgs a) {
        if (preview && previewing == null && s().selection() != null) {
            previewing = action;
            Ghosts.show(action, a);
        }
    }

    // ------------------------------------------------------------------ objects

    static void select(Obj o) {
        ClientState s = s();
        Box b = o.box();
        s.setPos(1, b.min());
        s.setPos(2, b.max());
        Objects.active = o.id;
    }

    private void outliner() {
        List<Obj> all = Objects.all();
        List<String> cols = Objects.collections();
        List<Button> tabs = new ArrayList<>();
        tabs.add(new Button(null, Lang.t("asset.all") + " " + all.size(), () -> collection = "", collection.isEmpty()));
        for (String c : cols) {
            if (!c.isEmpty()) {
                tabs.add(new Button(null, c, () -> collection = c, collection.equals(c)));
            }
        }
        ui.buttons(tabs.toArray(Button[]::new));
        List<Obj> rows = all.stream().filter(o -> collection.isEmpty() || o.collection.equals(collection)).toList();
        ui.list("objects", rows, Ui.ROW, 260, Lang.t("model.no_objects"), o -> o.name + (o.link.isEmpty() ? "" : "  ⛓") + (o.collection.isEmpty() ? "" : "  · " + o.collection),
                o -> o.id.equals(Objects.active), (o, x, y) -> {
                    // eye and lock at the left of the row
                    boolean h = ui.hover(x - 4, y, 18, Ui.ROW), l = ui.hover(x + 16, y, 18, Ui.ROW);
                    ui.icon(o.hidden ? Icon.HIDDEN : Icon.SHOWN, x + 5, y + Ui.ROW / 2, h ? Ui.TEXT : Ui.MUTED);
                    ui.icon(o.locked ? Icon.LOCK : Icon.UNLOCK, x + 25, y + Ui.ROW / 2, l ? Ui.TEXT : Ui.MUTED);
                    if (ui.click(x - 4, y, 18, Ui.ROW)) {
                        Objects.hide(o, !o.hidden);
                    } else if (ui.click(x + 16, y, 18, Ui.ROW)) {
                        o.locked = !o.locked;
                        Objects.save();
                    }
                    return 40;
                }, (o, n) -> {
                    select(o);
                    rename = o.name;
                    if (n == 2) {
                        panels.orbit();
                    }
                }, o -> List.of(Item.of(Lang.t("model.select"), () -> select(o)),
                        Item.of(Lang.t("model.focus"), () -> {
                            select(o);
                            panels.orbit();
                        }),
                        Item.of(o.hidden ? Lang.t("model.show") : Lang.t("model.hide"), () -> Objects.hide(o, !o.hidden)),
                        Item.of(Lang.t("model.isolate"), () -> Objects.isolate(o)),
                        Item.of(Lang.t("model.linked_duplicate"), () -> linkedDuplicate(o)),
                        Item.LINE,
                        Item.of(Lang.t("model.forget"), () -> Objects.remove(o)),
                        Item.of(Lang.t("model.delete_blocks"), () -> {
                            select(o);
                            act("set", ActionArgs.create().put("pattern", "minecraft:air"));
                            Objects.remove(o);
                        })));
        ui.text("obj_new", Lang.t("asset.name"), newName, Lang.t("model.name_hint"), v -> newName = v);
        ui.buttons(new Button(Icon.ADD, Lang.t("model.make"), () -> make(), false),
                b(Lang.t("model.show_all"), Objects::unhideAll));
        ui.note(Lang.t("model.outliner_note"));
    }

    void make() {
        Box b = s().selection();
        if (b == null) {
            s().notify(Lang.t("model.select_first"));
            return;
        }
        Obj o = Objects.make(newName, b, collection);
        newName = "";
        rename = o.name;
        s().notify(Lang.t("model.made", o.name));
    }

    private void object() {
        Obj o = Objects.active();
        if (o == null) {
            ui.note(Lang.t("model.no_active"));
            return;
        }
        Box b = o.box();
        ui.note(o.name + "  ·  " + b.sizeX() + "×" + b.sizeY() + "×" + b.sizeZ() + (o.link.isEmpty() ? "" : "  ·  " + Lang.t("model.linked_count", Objects.linked(o).size())));
        ui.text("obj_rename", Lang.t("asset.name"), rename.isEmpty() ? o.name : rename, "", v -> rename = v);
        ui.text("obj_col", Lang.t("model.collection"), o.collection, Lang.t("model.collection_hint"), v -> {
            o.collection = v.trim();
            Objects.save();
        });
        ui.buttons(b(Lang.t("asset.rename"), () -> {
            if (!rename.isBlank()) {
                o.name = rename.trim();
                Objects.save();
            }
        }), b(Lang.t("model.select"), () -> select(o)), b(Lang.t("model.fit"), () -> {
            Box sel = s().selection();
            if (sel != null) {
                o.box(sel);
                Objects.save();
            }
        }));
        ui.buttons(b(Lang.t("model.linked_duplicate"), () -> linkedDuplicate(o)), b(Lang.t("model.sync_links"), () -> syncLinks(o)),
                b(Lang.t("model.unlink"), () -> {
                    o.link = "";
                    Objects.save();
                }));
        ui.checks(new Check(Lang.t("model.hidden"), o.hidden, v -> Objects.hide(o, v)), new Check(Lang.t("model.locked"), o.locked, v -> {
            o.locked = v;
            Objects.save();
        }));
    }

    /** A copy next to the object that keeps following it (Alt+D). */
    static void linkedDuplicate(Obj o) {
        Box b = o.box();
        if (o.link.isEmpty()) {
            o.link = java.util.UUID.randomUUID().toString();
        }
        BlockPos to = b.min().offset(b.sizeX() + 2, 0, 0);
        act("clone", ActionArgs.create().put("x1", b.min().x()).put("y1", b.min().y()).put("z1", b.min().z()).put("x2", b.max().x()).put("y2", b.max().y())
                .put("z2", b.max().z()).put("targets", to.x() + "," + to.y() + "," + to.z() + ",0"));
        Obj copy = Objects.make(o.name + ".link", new Box(to, to.offset(b.sizeX() - 1, b.sizeY() - 1, b.sizeZ() - 1)), o.collection);
        copy.link = o.link;
        copy.turns = o.turns;
        copy.stack = o.stack;
        Objects.save();
        select(copy);
    }

    /** Copies the object's blocks onto every linked copy. */
    static void syncLinks(Obj o) {
        List<Obj> others = Objects.linked(o).stream().filter(x -> x != o).toList();
        if (others.isEmpty()) {
            s().notify(Lang.t("model.no_links"));
            return;
        }
        Box b = o.box();
        StringBuilder t = new StringBuilder();
        for (Obj x : others) {
            Box xb = x.box();
            int turns = Math.floorMod(x.turns - o.turns, 4);
            t.append(t.isEmpty() ? "" : ";").append(xb.min().x()).append(',').append(xb.min().y()).append(',').append(xb.min().z()).append(',').append(turns);
        }
        act("clone", ActionArgs.create().put("x1", b.min().x()).put("y1", b.min().y()).put("z1", b.min().z()).put("x2", b.max().x()).put("y2", b.max().y())
                .put("z2", b.max().z()).put("targets", t.toString()));
    }

    // ---------------------------------------------------------------- modifiers

    private String stack() {
        Obj o = Objects.active();
        return o != null ? o.stack : looseStack;
    }

    private void stack(String v) {
        Obj o = Objects.active();
        if (o != null) {
            o.stack = v;
            Objects.save();
        } else {
            looseStack = v;
        }
    }

    /** One modifier and the numbers it takes, with their defaults. */
    record Mod(String name, String[][] params) {
    }

    static final List<Mod> MODS = List.of(
            new Mod("mirror", new String[][] { { "axis", "x", "xyz" } }),
            new Mod("array", new String[][] { { "count", "3" }, { "dx", "0" }, { "dy", "0" }, { "dz", "0" } }),
            new Mod("radial", new String[][] { { "count", "6" }, { "axis", "y", "xyz" } }),
            new Mod("curve", new String[][] { { "points", "" }, { "spacing", "8" } }),
            new Mod("solidify", new String[][] { { "t", "1" } }),
            new Mod("smooth", new String[][] { { "iterations", "1" }, { "threshold", "0.5" } }),
            new Mod("displace", new String[][] { { "amp", "2" }, { "scale", "8" }, { "seed", "1" }, { "axis", "normal", "normal,x,y,z" } }),
            new Mod("bend", new String[][] { { "axis", "z", "xyz" }, { "angle", "90" }, { "along", "x", "xyz" } }),
            new Mod("twist", new String[][] { { "axis", "y", "xyz" }, { "angle", "90" } }),
            new Mod("taper", new String[][] { { "axis", "y", "xyz" }, { "factor", "0.5" } }),
            new Mod("scale", new String[][] { { "sx", "1" }, { "sy", "1" }, { "sz", "1" } }),
            new Mod("boolean", new String[][] { { "op", "difference", "union,difference,intersect" }, { "shape", "sphere", "sphere,box,cylinder,cone,torus" },
                    { "rx", "4" }, { "ry", "4" }, { "rz", "4" }, { "ox", "0" }, { "oy", "0" }, { "oz", "0" }, { "pattern", "" } }));

    static Mod mod(String name) {
        return MODS.stream().filter(m -> m.name.equals(name)).findFirst().orElse(null);
    }

    /** The stack as entries: {@code [enabled, name, k=v...]}. */
    static List<String[]> entries(String stack) {
        List<String[]> out = new ArrayList<>();
        for (String e : stack.split(";")) {
            if (e.isBlank()) {
                continue;
            }
            boolean on = !e.startsWith("!");
            String body = on ? e : e.substring(1);
            int c = body.indexOf(':');
            String name = c < 0 ? body : body.substring(0, c), rest = c < 0 ? "" : body.substring(c + 1);
            out.add(new String[] { on ? "1" : "0", name, rest });
        }
        return out;
    }

    static String text(List<String[]> entries) {
        StringBuilder sb = new StringBuilder();
        for (String[] e : entries) {
            sb.append(sb.isEmpty() ? "" : ";").append(e[0].equals("1") ? "" : "!").append(e[1]).append(e[2].isEmpty() ? "" : ":" + e[2]);
        }
        return sb.toString();
    }

    static String param(String rest, String key, String def) {
        for (String kv : rest.split(",")) {
            int i = kv.indexOf('=');
            if (i > 0 && kv.substring(0, i).equals(key)) {
                return kv.substring(i + 1);
            }
        }
        return def;
    }

    static String withParam(String rest, String key, String value) {
        List<String> parts = new ArrayList<>();
        boolean done = false;
        for (String kv : rest.split(",")) {
            if (kv.isEmpty()) {
                continue;
            }
            int i = kv.indexOf('=');
            if (i > 0 && kv.substring(0, i).equals(key)) {
                parts.add(key + "=" + value);
                done = true;
            } else {
                parts.add(kv);
            }
        }
        if (!done) {
            parts.add(key + "=" + value);
        }
        return String.join(",", parts);
    }

    ActionArgs modifierArgs() {
        ActionArgs a = ActionArgs.create().put("stack", stack());
        Box b = s().selection();
        if (b != null) {
            Vec3 p = Studio.pivotOf(b);
            a.put("px", p.x).put("py", p.y).put("pz", p.z);
        }
        return a;
    }

    private void modifiers() {
        Obj o = Objects.active();
        ui.note(o != null ? Lang.t("model.stack_of", o.name) : Lang.t("model.stack_loose"));
        List<String[]> es = entries(stack());
        Runnable[] later = { null };
        for (int i = 0; i < es.size(); i++) {
            String[] e = es.get(i);
            int k = i;
            Mod m = mod(e[1]);
            ui.checks(new Check((k + 1) + ". " + Lang.t("mod." + e[1]), e[0].equals("1"), v -> {
                e[0] = v ? "1" : "0";
                stack(text(es));
            }));
            ui.indent(12);
            if (m != null) {
                for (String[] p : m.params) {
                    String id = "mod" + k + p[0], label = Lang.t("modp." + p[0]), now = param(e[2], p[0], p[1]);
                    if (p.length > 2) {
                        List<String> choices = p[2].contains(",") ? List.of(p[2].split(",")) : p[2].chars().mapToObj(c -> String.valueOf((char) c)).toList();
                        ui.select(id, label, now, choices, v -> v.length() == 1 ? v.toUpperCase(Locale.ROOT) : Lang.option(v), v -> {
                            e[2] = withParam(e[2], p[0], v);
                            stack(text(es));
                        });
                    } else if (p[0].equals("points") || p[0].equals("pattern")) {
                        ui.text(id, label, now, p[0].equals("points") ? Lang.t("model.points_hint") : Lang.t("editor.pattern"), v -> {
                            e[2] = withParam(e[2], p[0], v);
                            stack(text(es));
                        });
                    } else {
                        ui.number(id, label, Ui.parse(now, 0), p[0].equals("count") || p[0].equals("iterations") || p[0].equals("seed") ? 1 : 0.5, -1000, 1000, v -> {
                            e[2] = withParam(e[2], p[0], Ui.format(v));
                            stack(text(es));
                        });
                    }
                }
                if (e[1].equals("curve")) {
                    ui.buttons(b(Lang.t("model.points_from_path"), () -> {
                        StringBuilder sb = new StringBuilder();
                        for (double[] pt : s().pathPoints) {
                            sb.append(sb.isEmpty() ? "" : "|").append(Ui.format(pt[0])).append('/').append(Ui.format(pt[1])).append('/').append(Ui.format(pt[2]));
                        }
                        e[2] = withParam(e[2], "points", sb.toString());
                        stack(text(es));
                    }));
                }
            }
            ui.buttons(b("▲", () -> later[0] = () -> {
                if (k > 0) {
                    es.add(k - 1, es.remove(k));
                    stack(text(es));
                }
            }), b("▼", () -> later[0] = () -> {
                if (k < es.size() - 1) {
                    es.add(k + 1, es.remove(k));
                    stack(text(es));
                }
            }), b(Lang.t("model.duplicate"), () -> later[0] = () -> {
                es.add(k + 1, es.get(k).clone());
                stack(text(es));
            }), b("✕", () -> later[0] = () -> {
                es.remove(k);
                stack(text(es));
            }));
            ui.indent(-12);
        }
        if (later[0] != null) {
            later[0].run();
        }
        ui.select("mod_add", Lang.t("model.add_modifier"), "", MODS.stream().map(Mod::name).toList(), v -> Lang.t("mod." + v), v -> {
            List<String[]> now = entries(stack());
            Mod m = mod(v);
            StringBuilder p = new StringBuilder();
            for (String[] d : m.params) {
                if (!d[1].isEmpty()) {
                    p.append(p.isEmpty() ? "" : ",").append(d[0]).append('=').append(d[1]);
                }
            }
            now.add(new String[] { "1", v, p.toString() });
            stack(text(now));
        });
        ui.checks(new Check(Lang.t("model.preview"), preview, v -> preview = v));
        if (!es.isEmpty()) {
            show("modifiers", modifierArgs());
        }
        ui.buttons(new Button(Icon.CHECK, Lang.t("model.apply"), this::applyModifiers, false), b(Lang.t("editor.clear"), () -> stack("")));
        ui.text("mod_text", Lang.t("model.stack_text"), stack(), "mirror:axis=x;array:count=3,dx=6", this::stack);
    }

    void applyModifiers() {
        if (stack().isBlank()) {
            s().notify(Lang.t("model.no_modifiers"));
            return;
        }
        Obj o = Objects.active();
        if (o != null) {
            select(o);
        }
        if (s().selection() == null) {
            s().notify(Lang.t("model.select_first"));
            return;
        }
        act("modifiers", modifierArgs());
    }

    // ------------------------------------------------------------- operations

    ActionArgs boolArgs() {
        ActionArgs a = ActionArgs.create().put("op", boolOp);
        var p = dev.seraphicness.linkbuilder.mod.input.Placement.get();
        if (boolWith.equals("clipboard") || p != null && p.held()) {
            a.put("with", "clipboard");
            BlockPos at = p != null && p.held() ? p.anchor() : panels.aim();
            a.put("x", at.x()).put("y", at.y()).put("z", at.z());
        } else {
            Obj o = Objects.active();
            Box b = o == null ? null : o.box();
            if (b == null || b.equals(s().selection())) {
                return null;
            }
            a.put("with", "box").put("bx1", b.min().x()).put("by1", b.min().y()).put("bz1", b.min().z()).put("bx2", b.max().x()).put("by2", b.max().y()).put("bz2", b.max().z());
        }
        if (boolOp.equals("difference")) {
            a.put("pattern", "minecraft:air");
        }
        return a;
    }

    void runBool(String op) {
        boolOp = op;
        ActionArgs a = boolArgs();
        if (a == null || s().selection() == null) {
            s().notify(Lang.t("model.bool_how"));
            return;
        }
        act("boolean", a);
        var p = dev.seraphicness.linkbuilder.mod.input.Placement.get();
        if (p != null && p.held()) {
            p.cancel(s());
        }
    }

    private void bool() {
        ui.note(Lang.t("model.bool_note"));
        ui.select("bool_with", Lang.t("model.bool_with"), boolWith, List.of("object", "clipboard"), v -> Lang.t("model.with_" + v), v -> boolWith = v);
        ui.buttons(new Button(null, Lang.t("model.union"), () -> runBool("union"), false), new Button(null, Lang.t("model.difference"), () -> runBool("difference"), false),
                new Button(null, Lang.t("model.intersect"), () -> runBool("intersect"), false));
        ActionArgs a = boolArgs();
        if (a != null) {
            show("boolean", a);
        }
    }

    ActionArgs bevelArgs() {
        return ActionArgs.create().put("radius", bevelRadius).put("mode", bevelMode).put("edges", bevelEdges);
    }

    private void bevel() {
        ui.number("bevel_r", Lang.t("model.radius"), bevelRadius, 1, 1, 8, v -> bevelRadius = (int) v);
        ui.select("bevel_mode", Lang.t("model.bevel_mode"), bevelMode, List.of("stairs", "slabs", "cut"), v -> Lang.t("model.bevel_" + v), v -> bevelMode = v);
        ui.select("bevel_edges", Lang.t("model.edges"), bevelEdges, List.of("all", "vertical", "horizontal"), v -> Lang.t("model.edges_" + v), v -> bevelEdges = v);
        show("bevel", bevelArgs());
        ui.buttons(new Button(Icon.CHECK, Lang.t("model.bevel"), () -> act("bevel", bevelArgs()), false));
    }

    ActionArgs insetArgs(Targeting.Target t) {
        BlockPos h = t.hit(), p = t.placeAt();
        String face = p.y() > h.y() ? "up" : p.y() < h.y() ? "down" : p.x() > h.x() ? "east" : p.x() < h.x() ? "west" : p.z() > h.z() ? "south" : "north";
        ActionArgs a = ActionArgs.create().pos(h).put("face", face).put("margin", insetMargin).put("depth", insetDepth);
        if (!insetPattern.isBlank()) {
            a.put("pattern", insetPattern);
        }
        if (!insetFrame.isBlank()) {
            a.put("frame", insetFrame);
        }
        return a;
    }

    void insetHere() {
        Targeting.Target t = Targeting.current(1f);
        if (t == null || t.angel()) {
            Picker.want("inset", tt -> act("inset", insetArgs(tt)));
            s().notify(Lang.t("model.click_face"));
            return;
        }
        act("inset", insetArgs(t));
    }

    private void inset() {
        ui.number("inset_m", Lang.t("model.margin"), insetMargin, 1, 0, 32, v -> insetMargin = (int) v);
        ui.number("inset_d", Lang.t("model.depth"), insetDepth, 1, -32, 32, v -> insetDepth = (int) v);
        ui.text("inset_p", Lang.t("model.inset_back"), insetPattern, Lang.t("model.keep"), v -> insetPattern = v);
        ui.text("inset_f", Lang.t("model.inset_frame"), insetFrame, Lang.t("model.keep"), v -> insetFrame = v);
        ui.buttons(new Button(Icon.TARGET, Lang.t("model.pick_face"), () -> {
            Picker.want("inset", t -> act("inset", insetArgs(t)));
            s().notify(Lang.t("model.click_face"));
        }, Picker.wants("inset")));
        ui.note(Lang.t("model.inset_note"));
    }

    ActionArgs bisectArgs() {
        Box b = s().selection();
        if (b == null) {
            return null;
        }
        Vec3 p = Studio.cursor != null ? Studio.cursor : Studio.pivotOf(b), n;
        switch (bisectNormal) {
            case "x" -> n = new Vec3(1, 0, 0);
            case "y" -> n = new Vec3(0, 1, 0);
            case "z" -> n = new Vec3(0, 0, 1);
            case "angle" -> {
                double y = Math.toRadians(bisectYaw), pi = Math.toRadians(bisectPitch);
                n = new Vec3(-Math.sin(y) * Math.cos(pi), -Math.sin(pi), Math.cos(y) * Math.cos(pi));
            }
            default -> {
                // Facing the camera: the near part goes.
                Vec3 f = Minecraft.getInstance().gameRenderer.mainCamera().forwardVector() == null ? new Vec3(0, 0, 1)
                        : new Vec3(Minecraft.getInstance().gameRenderer.mainCamera().forwardVector());
                n = f.scale(-1);
            }
        }
        ActionArgs a = ActionArgs.create().put("px", p.x).put("py", p.y).put("pz", p.z).put("nx", n.x).put("ny", n.y).put("nz", n.z).put("mode", bisectMode)
                .put("gap", bisectGap);
        if (!bisectFill.isBlank()) {
            a.put("fill", bisectFill);
        }
        return a;
    }

    void runBisect() {
        ActionArgs a = bisectArgs();
        if (a == null) {
            s().notify(Lang.t("model.select_first"));
            return;
        }
        act("bisect", a);
    }

    private void bisect() {
        ui.select("bis_n", Lang.t("model.plane"), bisectNormal, List.of("view", "x", "y", "z", "angle"), v -> Lang.t("model.plane_" + v), v -> bisectNormal = v);
        if (bisectNormal.equals("angle")) {
            ui.number("bis_yaw", Lang.t("modp.yaw"), bisectYaw, 5, -180, 180, v -> bisectYaw = v);
            ui.number("bis_pitch", Lang.t("modp.pitch"), bisectPitch, 5, -90, 90, v -> bisectPitch = v);
        }
        ui.select("bis_mode", Lang.t("model.bisect_mode"), bisectMode, List.of("remove_front", "remove_back", "split"), v -> Lang.t("model.bisect_" + v), v -> bisectMode = v);
        if (bisectMode.equals("split")) {
            ui.number("bis_gap", Lang.t("model.gap"), bisectGap, 1, 1, 64, v -> bisectGap = v);
        }
        ui.text("bis_fill", Lang.t("model.cut_fill"), bisectFill, Lang.t("model.keep"), v -> bisectFill = v);
        ui.note(Lang.t("model.bisect_note"));
        ActionArgs a = bisectArgs();
        if (a != null) {
            show("bisect", a);
        }
        ui.buttons(new Button(Icon.CHECK, Lang.t("model.bisect"), this::runBisect, false));
    }

    void toggleLattice() {
        if (Lattice.on()) {
            Lattice.stop();
        } else if (s().selection() != null) {
            Lattice.start(s().selection(), latticeRes);
            s().node = -1;
        } else {
            s().notify(Lang.t("model.select_first"));
        }
    }

    private void lattice() {
        ui.number("lat_res", Lang.t("model.lattice_res"), latticeRes, 1, 2, 4, v -> latticeRes = (int) v);
        ui.buttons(new Button(null, Lattice.on() ? Lang.t("model.lattice_stop") : Lang.t("model.lattice_start"), this::toggleLattice, Lattice.on()),
                b(Lang.t("model.reset"), Lattice::reset));
        ui.note(Lang.t("model.lattice_note"));
        if (Lattice.on() && Lattice.moved()) {
            show("lattice", Lattice.args());
            ui.buttons(new Button(Icon.CHECK, Lang.t("model.apply"), () -> {
                act("lattice", Lattice.args());
                Lattice.stop();
            }, false));
        }
    }

    ActionArgs sweepArgs() {
        if (s().pathPoints.size() < 2) {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        for (double[] pt : s().pathPoints) {
            sb.append(sb.isEmpty() ? "" : "|").append(Ui.format(pt[0])).append('/').append(Ui.format(pt[1])).append('/').append(Ui.format(pt[2]));
        }
        return ActionArgs.create().put("points", sb.toString()).put("profile", sweepProfile).put("radius", sweepRadius)
                .put("pattern", sweepPattern.isBlank() ? s().pattern : sweepPattern).put("twist", sweepTwist).put("hollow", sweepHollow).put("closed", sweepClosed);
    }

    private void sweep() {
        ui.note(Lang.t("model.sweep_note", s().pathPoints.size()));
        ui.select("sw_prof", Lang.t("model.profile"), sweepProfile, List.of("circle", "square", "clipboard"), v -> Lang.t("model.profile_" + v), v -> sweepProfile = v);
        if (!sweepProfile.equals("clipboard")) {
            ui.number("sw_r", Lang.t("model.radius"), sweepRadius, 0.5, 0.5, 64, v -> sweepRadius = v);
            ui.text("sw_pat", Lang.t("editor.pattern"), sweepPattern, s().pattern, v -> sweepPattern = v);
        }
        ui.number("sw_tw", Lang.t("modp.twist"), sweepTwist, 15, -3600, 3600, v -> sweepTwist = v);
        ui.checks(new Check(Lang.t("model.hollow"), sweepHollow, v -> sweepHollow = v), new Check(Lang.t("model.closed"), sweepClosed, v -> sweepClosed = v));
        ActionArgs a = sweepArgs();
        if (a != null) {
            if (preview && previewing == null) {
                previewing = "sweep";
                Ghosts.show("sweep", a);
            }
            ui.buttons(new Button(Icon.CHECK, Lang.t("model.sweep"), () -> act("sweep", a), false), b(Lang.t("model.use_path_tool"), () -> panels.tool(dev.seraphicness.linkbuilder.mod.state.Tool.PATH)));
        } else {
            ui.buttons(b(Lang.t("model.use_path_tool"), () -> panels.tool(dev.seraphicness.linkbuilder.mod.state.Tool.PATH)));
        }
    }

    ActionArgs imageArgs() {
        if (imageName.isBlank()) {
            return null;
        }
        String dir = imageDir;
        if (dir.equals("auto")) {
            var f = Minecraft.getInstance().gameRenderer.mainCamera().forwardVector();
            double ax = Math.abs(f.x()), ay = Math.abs(f.y()), az = Math.abs(f.z());
            dir = ay >= ax && ay >= az ? (f.y() < 0 ? "down" : "up") : ax >= az ? (f.x() > 0 ? "east" : "west") : (f.z() > 0 ? "south" : "north");
        }
        return ActionArgs.create().put("file", imageName).put("dir", dir).put("mode", imageMode).put("depth", imageDepth).put("palette", imagePalette)
                .put("dither", imageDither);
    }

    private void image() {
        ui.buttons(new Button(Icon.UPLOAD, Lang.t("model.image_upload"), () -> LocalFiles.chooseImage(p -> {
            imageFile = p.toString();
            imageName = p.getFileName().toString();
            LocalFiles.uploadImage(p);
        }), false), b(Lang.t("model.image_list"), () -> act("image_list", ActionArgs.create())));
        if (!imageName.isEmpty()) {
            ui.note(Lang.t("model.image_chosen", imageName));
        }
        List<Map<String, String>> list = s().listing("images");
        if (!list.isEmpty()) {
            ui.select("img_pick", Lang.t("model.image_server"), imageName, list.stream().map(r -> r.getOrDefault("name", "")).toList(), v -> v, v -> imageName = v);
        }
        ui.select("img_dir", Lang.t("model.image_dir"), imageDir, List.of("auto", "down", "up", "north", "south", "east", "west"), v -> Lang.t("model.dir_" + v), v -> imageDir = v);
        ui.select("img_mode", Lang.t("model.image_mode"), imageMode, List.of("surface", "fill"), v -> Lang.t("model.image_" + v), v -> imageMode = v);
        if (imageMode.equals("surface")) {
            ui.number("img_depth", Lang.t("model.depth"), imageDepth, 1, 1, 16, v -> imageDepth = (int) v);
        }
        ui.select("img_pal", Lang.t("model.palette"), imagePalette, List.of("all", "wool", "concrete", "terracotta", "glass"), v -> Lang.t("model.palette_" + v), v -> imagePalette = v);
        ui.checks(new Check(Lang.t("model.dither"), imageDither, v -> imageDither = v));
        ActionArgs a = imageArgs();
        if (a != null) {
            show("project_image", a);
            ui.buttons(new Button(Icon.CHECK, Lang.t("model.project"), () -> act("project_image", a), false));
        }
        ui.note(Lang.t("model.image_note"));
    }

    private void nodes() {
        ui.note(Lang.t("model.nodes_note"));
        ui.buttons(new Button(Icon.EDIT, Lang.t("model.nodes_open"), () -> Minecraft.getInstance().gui.setScreen(new NodeScreen(this)), false));
        int n = (int) graph.lines().filter(l -> !l.isBlank()).count();
        ui.note(Lang.t("model.nodes_count", n));
        ActionArgs a = nodeArgs();
        if (a != null) {
            show("nodes", a);
            ui.buttons(new Button(Icon.CHECK, Lang.t("model.nodes_run"), () -> act("nodes", a), false));
        }
    }

    ActionArgs nodeArgs() {
        Vec3 p = Studio.cursor;
        if (p == null) {
            Box b = s().selection();
            p = b == null ? null : Studio.pivotOf(b);
        }
        if (p == null) {
            BlockPos a = panels.aim();
            p = new Vec3(a.x() + 0.5, a.y(), a.z() + 0.5);
        }
        return ActionArgs.create().put("graph", NodeGraph.forServer(graph)).put("px", p.x).put("py", p.y).put("pz", p.z);
    }

    void runNodes() {
        act("nodes", nodeArgs());
    }

    private void materials() {
        Obj o = Objects.active();
        ui.note(Lang.t("model.materials_note"));
        if (o != null) {
            ui.buttons(b(Lang.t("model.select") + " " + o.name, () -> select(o)));
        }
        panels.convertSection();
    }
}
