package dev.seraphicness.linkbuilder.mod.gui;

import dev.seraphicness.linkbuilder.common.action.ActionArgs;
import dev.seraphicness.linkbuilder.common.math.BlockPos;
import dev.seraphicness.linkbuilder.common.math.Box;
import dev.seraphicness.linkbuilder.common.shape.ShapeType;
import dev.seraphicness.linkbuilder.mod.Lang;
import dev.seraphicness.linkbuilder.mod.gui.ui.Ui.Item;
import dev.seraphicness.linkbuilder.mod.input.BuilderInput;
import dev.seraphicness.linkbuilder.mod.input.CameraControl;
import dev.seraphicness.linkbuilder.mod.input.Keys;
import dev.seraphicness.linkbuilder.mod.input.Modal;
import dev.seraphicness.linkbuilder.mod.input.Targeting;
import dev.seraphicness.linkbuilder.mod.render.Ortho;
import dev.seraphicness.linkbuilder.mod.render.Visibility;
import dev.seraphicness.linkbuilder.mod.state.ClientState;
import dev.seraphicness.linkbuilder.mod.state.Objects;
import dev.seraphicness.linkbuilder.mod.state.Options;
import dev.seraphicness.linkbuilder.mod.state.Prefs;
import dev.seraphicness.linkbuilder.mod.state.Studio;
import dev.seraphicness.linkbuilder.mod.state.Tool;
import dev.seraphicness.linkbuilder.mod.state.Toolbox;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** What the keys of the modelling layout do: transform, cursor, pivot, snapping, objects, views, pies and search. */
final class StudioCommands {

    private final EditorScreen screen;
    private final EditorPanels panels;
    private final ClientState s = ClientState.get();
    private final Minecraft mc = Minecraft.getInstance();

    StudioCommands(EditorScreen screen, EditorPanels panels) {
        this.screen = screen;
        this.panels = panels;
    }

    private void say(String key, Object... args) {
        s.notify(Lang.t(key, args));
    }

    /** @return false if the key means nothing here */
    boolean run(String id) {
        if (id.startsWith("mode_")) {
            panels.mode(EditorPanels.Mode.valueOf(id.substring(5).toUpperCase(Locale.ROOT)));
            Prefs.get().theme.rightShown = true;
            return true;
        }
        if (id.startsWith("op_")) {
            String op = id.substring(3);
            if (s.selection() == null && !op.equals("drain")) {
                say("model.select_first");
            } else {
                s.action(op, Options.add(op, ActionArgs.create()));
            }
            return true;
        }
        switch (id) {
            case "grab", "rotate", "scale" -> {
                if (!Modal.start(s, Modal.Kind.valueOf(id.equals("grab") ? "GRAB" : id.toUpperCase(Locale.ROOT)))) {
                    say("modal.nothing");
                }
            }
            case "cursor_place" -> {
                Targeting.Target t = Targeting.current(1f);
                if (t != null) {
                    BlockPos p = t.angel() ? t.hit() : t.placeAt();
                    Studio.cursor = new Vec3(p.x() + 0.5, p.y() + 0.5, p.z() + 0.5);
                }
            }
            case "cursor_to_selection" -> cursorToSelection();
            case "snap_pie" -> Pie.open("snap", List.of(
                    Pie.item(Lang.t("pie.cursor_to_selection"), this::cursorToSelection),
                    Pie.item(Lang.t("pie.selection_to_cursor"), this::selectionToCursor),
                    Pie.item(Lang.t("pie.cursor_to_me"), () -> Studio.cursor = mc.player.position().add(0, 0.5, 0)),
                    Pie.item(Lang.t("pie.cursor_clear"), () -> Studio.cursor = null),
                    Pie.item(Lang.option("increment"), () -> snapTo("increment")),
                    Pie.item(Lang.option("surface"), () -> snapTo("surface")),
                    Pie.item(Lang.option("cursor"), () -> snapTo("cursor")),
                    Pie.item(Studio.snap ? Lang.t("pie.snap_off") : Lang.t("pie.snap_on"), () -> run("snap_toggle"))));
            case "pivot_pie" -> Pie.open("pivot", Studio.PIVOTS.stream().map(p -> Pie.item(Lang.t("pivot." + p), () -> {
                Studio.pivot = p;
                say("pivot.now", Lang.t("pivot." + p));
            })).toList());
            case "snap_toggle" -> {
                Studio.snap = !Studio.snap;
                say(Studio.snap ? "studio.snap_on" : "studio.snap_off", Lang.option(Studio.snapTo));
            }
            case "proportional_toggle" -> {
                Studio.proportional = !Studio.proportional;
                say(Studio.proportional ? "studio.prop_on" : "studio.prop_off");
            }
            case "search" -> search();
            case "adjust_last" -> {
                if (Studio.lastAction == null) {
                    say("studio.no_last");
                } else {
                    panels.adjustOpen = !panels.adjustOpen;
                    Prefs.get().theme.rightShown = true;
                }
            }
            case "repeat_last" -> {
                if (Studio.lastAction == null) {
                    say("studio.no_last");
                } else {
                    ActionArgs a = ActionArgs.create();
                    Studio.lastArgs.asMap().forEach(a::put);
                    s.action(Studio.lastAction, a);
                }
            }
            case "tools_pie" -> Pie.open("tools", List.of("box_select", "magic_select", "painter", "sculpt_draw", "shape", "path", "extrude", "build").stream()
                    .map(t -> Pie.item(Toolbox.byId(t).label(), () -> panels.toggle(Toolbox.byId(t)))).toList());
            case "view_pie" -> Pie.open("view", List.of(
                    Pie.item(Lang.t("key.view_front"), () -> run("view_front")), Pie.item(Lang.t("key.view_right"), () -> run("view_right")),
                    Pie.item(Lang.t("key.view_top"), () -> run("view_top")), Pie.item(Lang.t("key.view_back"), () -> run("view_back")),
                    Pie.item(Lang.t("key.view_left"), () -> run("view_left")), Pie.item(Lang.t("key.view_bottom"), () -> run("view_bottom")),
                    Pie.item(Lang.t("key.ortho"), () -> run("ortho")), Pie.item(Lang.t("key.view_selected"), () -> run("view_selected"))));
            case "add_menu" -> addMenu();
            case "maximize" -> {
                Prefs.Theme t = Prefs.get().theme;
                t.leftShown = t.rightShown = !(t.leftShown || t.rightShown);
            }
            case "object_make" -> panels.model().make();
            case "object_hide" -> {
                Objects.Obj o = target();
                if (o != null) {
                    Objects.hide(o, true);
                }
            }
            case "object_unhide" -> Objects.unhideAll();
            case "object_isolate" -> {
                Objects.Obj o = target();
                if (o != null) {
                    Objects.isolate(o);
                }
            }
            case "local_view", "local_view_2" -> {
                if (Visibility.isolated() != null) {
                    Visibility.isolate(null);
                } else {
                    Objects.Obj o = Objects.active();
                    Box b = o != null ? o.box() : s.selection();
                    if (b == null) {
                        say("model.select_first");
                    } else {
                        Visibility.isolate(b);
                        panels.orbit();
                    }
                }
            }
            case "linked_duplicate" -> {
                Objects.Obj o = target();
                if (o == null && s.selection() != null) {
                    o = Objects.make("", s.selection(), "");
                }
                if (o != null) {
                    ModelPanel.linkedDuplicate(o);
                }
            }
            case "sync_links" -> {
                Objects.Obj o = target();
                if (o != null) {
                    ModelPanel.syncLinks(o);
                }
            }
            case "outliner" -> panels.mode(EditorPanels.Mode.MODEL);
            case "bool_union" -> panels.model().runBool("union");
            case "bool_difference" -> panels.model().runBool("difference");
            case "bool_intersect" -> panels.model().runBool("intersect");
            case "bevel" -> {
                if (s.selection() == null) {
                    say("model.select_first");
                } else {
                    s.action("bevel", panels.model().bevelArgs());
                }
            }
            case "inset" -> panels.model().insetHere();
            case "bisect" -> panels.model().runBisect();
            case "lattice" -> panels.model().toggleLattice();
            case "modifiers" -> panels.mode(EditorPanels.Mode.MODEL);
            case "apply_modifiers" -> panels.model().applyModifiers();
            case "nodes" -> mc.gui.setScreen(new NodeScreen(panels.model()));
            case "project_image", "sweep" -> panels.mode(EditorPanels.Mode.MODEL);
            case "clip_region" -> {
                if (Visibility.clip() != null) {
                    Visibility.clip(null);
                } else if (s.selection() != null) {
                    Visibility.clip(s.selection());
                } else {
                    say("model.select_first");
                }
            }
            case "xray" -> {
                Studio.xray = !Studio.xray;
                say(Studio.xray ? "studio.xray_on" : "studio.xray_off");
            }
            case "wireframe" -> {
                Studio.wireframe = !Studio.wireframe;
                Visibility.wire(Studio.wireframe ? s.selection() : null);
                if (Studio.wireframe && s.selection() == null) {
                    Studio.wireframe = false;
                    say("model.select_first");
                }
            }
            case "ortho" -> {
                Studio.ortho = !Studio.ortho;
                if (Studio.ortho && CameraControl.active()) {
                    Studio.orthoSize = Math.max(8, CameraControl.distance() * 0.9);
                }
            }
            case "view_front" -> screen.look(180, 0);
            case "view_back" -> screen.look(0, 0);
            case "view_right" -> screen.look(90, 0);
            case "view_left" -> screen.look(-90, 0);
            case "view_top" -> screen.look(180, 90);
            case "view_bottom" -> screen.look(180, -90);
            case "view_reset" -> {
                CameraControl.reset();
                Studio.ortho = false;
            }
            case "orbit_left" -> screen.look(mc.player.getYRot() - 15, mc.player.getXRot());
            case "orbit_right" -> screen.look(mc.player.getYRot() + 15, mc.player.getXRot());
            case "orbit_up" -> screen.look(mc.player.getYRot(), Math.clamp(mc.player.getXRot() + 15, -90, 90));
            case "orbit_down" -> screen.look(mc.player.getYRot(), Math.clamp(mc.player.getXRot() - 15, -90, 90));
            case "view_opposite" -> screen.look(mc.player.getYRot() + 180, -mc.player.getXRot());
            case "view_selected" -> panels.orbit();
            case "view_cursor" -> {
                if (Studio.cursor != null) {
                    CameraControl.orbit(Studio.cursor, Math.max(8, Studio.cursor.distanceTo(mc.player.getEyePosition())));
                }
            }
            case "zoom_in", "zoom_out" -> {
                double by = id.equals("zoom_in") ? 1 : -1;
                if (Ortho.on()) {
                    Ortho.zoom(by);
                } else if (CameraControl.active()) {
                    CameraControl.zoom(by);
                } else {
                    return false;
                }
            }
            default -> {
                return false;
            }
        }
        return true;
    }

    private void snapTo(String to) {
        Studio.snapTo = to;
        Studio.snap = true;
        say("studio.snap_on", Lang.option(to));
    }

    private Objects.Obj target() {
        Objects.Obj o = Objects.active();
        if (o == null) {
            o = Objects.at(s.selection());
        }
        if (o == null) {
            say("model.no_active");
        }
        return o;
    }

    private void cursorToSelection() {
        Box b = s.selection();
        if (b != null) {
            Studio.cursor = new Vec3((b.min().x() + b.max().x() + 1) / 2.0, (b.min().y() + b.max().y() + 1) / 2.0, (b.min().z() + b.max().z() + 1) / 2.0);
        }
    }

    private void selectionToCursor() {
        Box b = s.selection();
        if (b == null || Studio.cursor == null) {
            say(b == null ? "model.select_first" : "studio.no_cursor");
            return;
        }
        Vec3 c = new Vec3((b.min().x() + b.max().x() + 1) / 2.0, b.min().y(), (b.min().z() + b.max().z() + 1) / 2.0);
        long dx = Math.round(Studio.cursor.x - c.x), dy = Math.round(Math.floor(Studio.cursor.y) - c.y), dz = Math.round(Studio.cursor.z - c.z);
        s.action("move", ActionArgs.create().put("dx", dx).put("dy", dy).put("dz", dz).put("furniture", s.pasteFurniture).put("entities", s.pasteEntities));
        Objects.moved(b, (int) dx, (int) dy, (int) dz);
    }

    /** Shift+A: primitives at the 3D cursor (or where the mouse points), and the other things that add blocks. */
    private void addMenu() {
        List<Item> items = new ArrayList<>();
        for (ShapeType t : List.of(ShapeType.SPHERE, ShapeType.CUBE, ShapeType.CYLINDER, ShapeType.CONE, ShapeType.TORUS, ShapeType.PYRAMID)) {
            items.add(Item.of(Lang.t("shape." + t.name().toLowerCase(Locale.ROOT)), () -> {
                s.shapeType = t;
                panels.tool(Tool.SHAPE);
                BlockPos at = Studio.cursorBlock();
                if (at == null) {
                    Targeting.Target tt = Targeting.current(1f);
                    at = tt == null ? panels.aim() : tt.placeAt();
                }
                BuilderInput.shapeAt(s, at);
            }));
        }
        items.add(Item.LINE);
        items.add(Item.of(Toolbox.byId("path").label(), () -> panels.tool(Tool.PATH)));
        items.add(Item.of(Toolbox.byId("text").label(), () -> panels.tool(Tool.TEXT)));
        items.add(Item.of(Lang.t("model.nodes"), () -> mc.gui.setScreen(new NodeScreen(panels.model()))));
        items.add(Item.of(Lang.t("asset.title"), () -> panels.mode(EditorPanels.Mode.LIBRARY)));
        screen.menuAtMouse("add_menu", items);
    }

    /** F3: every command, tool, mode and operation by name. */
    private void search() {
        List<Item> items = new ArrayList<>();
        for (Keys.Binding b : Keys.all()) {
            String key = Keys.show(b.id());
            items.add(new Item(b.label(), key, false, () -> screen.runCommand(b.id())));
        }
        for (String a : s.allowedActions.stream().sorted().toList()) {
            if (Keys.OPERATIONS.contains(a)) {
                continue;
            }
            items.add(new Item(Lang.option(a) + "  ·  " + a, "", false, () -> {
                Studio.lastAction = a;
                Studio.lastArgs = Options.add(a, ActionArgs.create());
                panels.adjustOpen = true;
                panels.adjustFresh = true;
                Prefs.get().theme.rightShown = true;
            }));
        }
        screen.searchMenu(items);
    }
}
