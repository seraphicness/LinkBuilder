package dev.seraphicness.linkbuilder.mod.input;

import dev.seraphicness.linkbuilder.common.action.ActionArgs;
import dev.seraphicness.linkbuilder.mod.gui.PanelScreen;
import dev.seraphicness.linkbuilder.mod.state.ClientState;
import dev.seraphicness.linkbuilder.mod.state.Prefs;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.Map;

/**
 * Nodes on display entities and markers while playing in creative mode. Left click takes a node and its handles, right
 * click opens its menu or brings it to the block looked at, the wheel nudges it, the middle button gives it as an item.
 */
public final class Handles {

    private static final double RANGE = 48;
    private static final long POLL = 5000;

    private static long polled;
    /** The button went down on a node: the game must not see it until it is let go. */
    private static boolean attack, use;

    private Handles() {
    }

    public static boolean enabled() {
        Minecraft mc = Minecraft.getInstance();
        ClientState s = ClientState.get();
        return s.accepted && !s.builderMode && mc.player != null && mc.player.isCreative() && Prefs.get().theme.entityNodes && !BuilderTools.active()
                && (s.showDisplays && s.can("display_edit") || s.showMarkers && s.can("marker_edit"));
    }

    static void tick(Minecraft mc) {
        ClientState s = ClientState.get();
        if (mc.player == null || s.builderMode) {
            attack = use = false;
            return;
        }
        boolean held = mc.options.keyAttack.isDown();
        if (Gizmo.dragging()) {
            Gizmo.tick(s, held && mc.gui.screen() == null);
        }
        attack &= held;
        use &= mc.options.keyUse.isDown();
        long now = System.currentTimeMillis();
        if (enabled() && (now - polled > POLL || s.listsStale && now - polled > 200)) {
            polled = now;
            s.listsStale = false;
            if (s.showDisplays && s.can("display_list")) {
                s.action("display_list", ActionArgs.create());
            }
            if (s.showMarkers && s.can("marker_list")) {
                s.action("marker_list", ActionArgs.create());
            }
        }
    }

    public static Vec3 at(Map<String, String> row) {
        try {
            String[] p = row.get("pos").split(",");
            return new Vec3(Double.parseDouble(p[0]), Double.parseDouble(p[1]), Double.parseDouble(p[2]));
        } catch (RuntimeException malformed) {
            return new Vec3(0, -1e6, 0);
        }
    }

    private record Found(Map<String, String> row, boolean display) {
        boolean chosen(ClientState s) {
            return row.get("uuid").equals(display ? s.selectedDisplay : s.selectedMarker);
        }
    }

    /** The node the crosshair is on, if no block hides it. */
    private static Found node(ClientState s) {
        Vec3 eye = Targeting.eye(1f), dir = Targeting.dir(1f);
        Minecraft mc = Minecraft.getInstance();
        double free = mc.hitResult != null && mc.hitResult.getType() != HitResult.Type.MISS ? mc.hitResult.getLocation().distanceTo(eye) + 1 : RANGE;
        Found best = null;
        double least = RANGE;
        for (int k = 0; k < 2; k++) {
            if (k == 0 ? !s.showDisplays : !s.showMarkers) {
                continue;
            }
            for (Map<String, String> row : s.listing(k == 0 ? "displays" : "markers")) {
                Vec3 v = at(row).add(0, k == 0 ? 0 : 0.25, 0);
                double along = v.subtract(eye).dot(dir);
                Found f = new Found(row, k == 0);
                if (along > 0 && along < least && (along < free || f.chosen(s)) && eye.add(dir.scale(along)).distanceTo(v) < Math.max(0.15, Gizmo.nodeSize(eye, v) * 1.5)) {
                    least = along;
                    best = f;
                }
            }
        }
        return best;
    }

    /** Whether the crosshair is on this entity's node. */
    public static boolean over(String uuid) {
        Found f = enabled() ? node(ClientState.get()) : null;
        return f != null && f.row.get("uuid").equals(uuid);
    }

    private static Found chosen(ClientState s) {
        for (int k = 0; k < 2; k++) {
            for (Map<String, String> row : s.listing(k == 0 ? "displays" : "markers")) {
                Found f = new Found(row, k == 0);
                if (f.chosen(s)) {
                    return f;
                }
            }
        }
        return null;
    }

    private static void choose(ClientState s, Found f) {
        s.selectedDisplay = f != null && f.display ? f.row.get("uuid") : "";
        s.selectedMarker = f != null && !f.display ? f.row.get("uuid") : "";
    }

    private static ActionArgs id(Found f) {
        return ActionArgs.create().put("uuid", f.row.get("uuid"));
    }

    private static String edit(Found f) {
        return f.display ? "display_edit" : "marker_edit";
    }

    // ---------------------------------------------------------------------- input

    /** @param first a new click, not one held down @return whether the game must not handle it */
    public static boolean attack(boolean first) {
        if (!first || !enabled()) {
            return attack;
        }
        ClientState s = ClientState.get();
        Found was = chosen(s);
        if (was != null && Gizmo.begin(s)) {
            attack = true;
            return true;
        }
        Found f = node(s);
        choose(s, f);
        attack = f != null || was != null; // a click beside it only lets go of it
        return attack;
    }

    public static boolean use() {
        if (use || !enabled()) {
            return use;
        }
        ClientState s = ClientState.get();
        Found f = node(s), was = chosen(s);
        if (f != null) {
            choose(s, f);
            Minecraft.getInstance().gui.setScreen(new PanelScreen(f.display ? PanelScreen.Kind.DISPLAY : PanelScreen.Kind.MARKER));
            use = true;
        } else if (was != null) {
            Targeting.Target t = Targeting.current(1f);
            if (t != null && !t.angel()) {
                Vec3 v = onto(t);
                s.action(edit(was), id(was).put("x", v.x).put("y", v.y).put("z", v.z));
            }
            use = true;
        }
        return use;
    }

    /** The point looked at on the pixel grid; with Ctrl the middle of the cell. */
    private static Vec3 onto(Targeting.Target t) {
        if (Minecraft.getInstance().hasControlDown()) {
            return new Vec3(t.placeAt().x() + 0.5, t.placeAt().y() + 0.5, t.placeAt().z() + 0.5);
        }
        return new Vec3(Math.round(t.hitVec().x * 16) / 16.0, Math.round(t.hitVec().y * 16) / 16.0, Math.round(t.hitVec().z * 16) / 16.0);
    }

    public static boolean pick() {
        ClientState s = ClientState.get();
        Found f = enabled() ? node(s) : null;
        if (f != null) {
            s.action("entity_item", id(f));
        }
        return f != null;
    }

    static boolean scroll(double wheel) {
        ClientState s = ClientState.get();
        return enabled() && chosen(s) != null && Gizmo.wheel(s, (int) Math.signum(wheel));
    }

    /** @return whether the command was meant for a node */
    static boolean command(ClientState s, String command) {
        if (!enabled()) {
            return false;
        }
        Found f = chosen(s) != null ? chosen(s) : node(s);
        switch (command) {
            case "copy" -> {
                if (f == null) {
                    s.entityCopied = false; // what is copied now is a block
                    return false;
                }
                s.entityCopied = true;
                s.action("entity_copy", id(f));
            }
            case "paste" -> {
                Targeting.Target t = Targeting.current(1f);
                if (!s.entityCopied || t == null) {
                    return false;
                }
                Vec3 v = onto(t);
                s.action("entity_paste", ActionArgs.create().put("x", v.x).put("y", v.y).put("z", v.z));
            }
            case "delete", "delete_2" -> {
                if (f == null) {
                    return false;
                }
                s.action(f.display ? "display_remove" : "marker_remove", id(f));
                choose(s, null);
            }
            default -> {
                return false;
            }
        }
        return true;
    }
}
