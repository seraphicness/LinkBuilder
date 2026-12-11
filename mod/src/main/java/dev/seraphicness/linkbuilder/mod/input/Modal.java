package dev.seraphicness.linkbuilder.mod.input;

import com.mojang.blaze3d.platform.InputConstants;
import dev.seraphicness.linkbuilder.common.action.ActionArgs;
import dev.seraphicness.linkbuilder.common.math.BlockPos;
import dev.seraphicness.linkbuilder.common.math.Box;
import dev.seraphicness.linkbuilder.mod.Lang;
import dev.seraphicness.linkbuilder.mod.render.Ghosts;
import dev.seraphicness.linkbuilder.mod.render.Ortho;
import dev.seraphicness.linkbuilder.mod.state.ClientState;
import dev.seraphicness.linkbuilder.mod.state.Studio;
import net.minecraft.client.Minecraft;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.gizmos.GizmoStyle;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.Locale;

/**
 * Blender's way to move, turn and scale: press the key (G, R, S), move the mouse, click to keep or right-click to
 * go back. X, Y and Z hold to an axis (Shift+axis: the other two), numbers type the amount, Ctrl turns snapping
 * the other way. Works on the floating blocks, the selection (its blocks are lifted while they move) and every
 * point the handles can hold.
 */
public final class Modal {

    public enum Kind { GRAB, ROTATE, SCALE }

    private static Kind kind;
    private static Gizmo.Target target;
    /** The selection was lifted into floating blocks by this move: confirming puts them down. */
    private static boolean lifted;
    /** Waiting for lifted blocks to arrive before following the mouse. */
    private static boolean waiting;
    /** Proportional move of the selection: the server shows the result. */
    private static boolean soft;
    private static Box liftedFrom;
    private static int axis = -1;
    private static boolean plane;
    private static String typed = "";
    private static double[] startNdc;
    private static Vec3 startHit, centre;
    private static Vec3 offset = Vec3.ZERO;
    private static double value;

    private Modal() {
    }

    public static boolean active() {
        return kind != null;
    }

    // ------------------------------------------------------------------- start

    /** @return whether there was something to move */
    public static boolean start(ClientState s, Kind k) {
        if (kind != null) {
            return false;
        }
        Placement p = Placement.get();
        Gizmo.Target t = null;
        lifted = waiting = soft = false;
        if (p != null) {
            if (!p.ready()) {
                return false;
            }
            t = Gizmo.placementTarget(s, p);
        } else if (s.selection() != null && !Gizmo.pointChosen(s)) {
            if (k == Kind.GRAB && Studio.proportional && s.selectionCells == null) {
                soft = true;
                t = Gizmo.selectionTarget(s);
            } else if (k == Kind.GRAB) {
                liftedFrom = s.selection();
                Placement.begin(s, "cut", null);
                if (Placement.get() == null) {
                    return false;
                }
                lifted = waiting = true;
            } else {
                t = Gizmo.selectionTarget(s);
            }
        } else {
            t = Gizmo.current(s);
        }
        if (t == null && !waiting) {
            return false;
        }
        kind = k;
        target = t;
        axis = k == Kind.ROTATE ? 1 : -1;
        plane = false;
        typed = "";
        offset = Vec3.ZERO;
        value = k == Kind.SCALE ? 1 : 0;
        startNdc = Pointer.screen();
        if (t != null) {
            begin();
        }
        return true;
    }

    private static void begin() {
        centre = target.centre();
        startHit = planeHit(centre);
    }

    // ------------------------------------------------------------------- input

    /** Keys while moving. @return whether it was used */
    public static boolean key(ClientState s, KeyEvent e) {
        if (kind == null) {
            return false;
        }
        int k = e.key();
        boolean shift = e.hasShiftDown();
        switch (k) {
            case InputConstants.KEY_ESCAPE, InputConstants.KEY_BACKSPACE -> {
                if (k == InputConstants.KEY_BACKSPACE && !typed.isEmpty()) {
                    typed = typed.substring(0, typed.length() - 1);
                } else {
                    cancel(s);
                }
            }
            case InputConstants.KEY_RETURN, InputConstants.KEY_NUMPADENTER, InputConstants.KEY_SPACE -> confirm(s);
            case InputConstants.KEY_X, InputConstants.KEY_Y, InputConstants.KEY_Z -> {
                int a = k == InputConstants.KEY_X ? 0 : k == InputConstants.KEY_Y ? 1 : 2;
                // Pressing the same axis again frees it, as in Blender.
                if (axis == a && plane == shift) {
                    axis = kind == Kind.ROTATE ? 1 : -1;
                    plane = false;
                } else {
                    axis = a;
                    plane = shift && kind != Kind.ROTATE;
                }
                if (target != null) {
                    startHit = planeHit(centre);
                }
            }
            case InputConstants.KEY_MINUS, 86 -> typed = typed.startsWith("-") ? typed.substring(1) : "-" + typed;
            case InputConstants.KEY_PERIOD, 99 -> {
                if (!typed.contains(".")) {
                    typed += ".";
                }
            }
            case InputConstants.KEY_G -> restart(s, Kind.GRAB);
            case InputConstants.KEY_R -> restart(s, Kind.ROTATE);
            case InputConstants.KEY_S -> restart(s, Kind.SCALE);
            default -> {
                int d = digit(k);
                if (d < 0) {
                    return k != InputConstants.KEY_LCONTROL && k != InputConstants.KEY_RCONTROL && k != InputConstants.KEY_LSHIFT && k != InputConstants.KEY_RSHIFT;
                }
                typed += d;
            }
        }
        return true;
    }

    private static int digit(int k) {
        // SDL scancodes: 1..9 then 0, on the number row and the keypad alike.
        if (k == InputConstants.KEY_0 || k == InputConstants.KEY_NUMPAD0) {
            return 0;
        }
        if (k >= InputConstants.KEY_1 && k <= InputConstants.KEY_9) {
            return k - InputConstants.KEY_1 + 1;
        }
        if (k >= InputConstants.KEY_NUMPAD1 && k <= InputConstants.KEY_NUMPAD9) {
            return k - InputConstants.KEY_NUMPAD1 + 1;
        }
        return -1;
    }

    /** Switching from one kind to another, as Blender allows: what was done so far stays undone. */
    private static void restart(ClientState s, Kind k) {
        if (k == kind || lifted || soft) {
            return;
        }
        kind = k;
        axis = k == Kind.ROTATE ? 1 : -1;
        plane = false;
        typed = "";
        value = k == Kind.SCALE ? 1 : 0;
        offset = Vec3.ZERO;
        if (target != null) {
            target.drag(Vec3.ZERO);
            begin();
        }
        startNdc = Pointer.screen();
    }

    /** A mouse button in the world while moving: 1 = left (keep), 3 = right (go back). */
    public static boolean click(ClientState s, int button) {
        if (kind == null) {
            return false;
        }
        if (button == 1) {
            confirm(s);
        } else if (button == 3) {
            cancel(s);
        }
        return true;
    }

    // ------------------------------------------------------------------- every frame

    private static double number() {
        try {
            return typed.isEmpty() || typed.equals("-") || typed.equals(".") ? Double.NaN : Double.parseDouble(typed);
        } catch (NumberFormatException e) {
            return Double.NaN;
        }
    }

    private static boolean snapping() {
        return Studio.snap != Minecraft.getInstance().hasControlDown();
    }

    private static Vec3 axisVec(int a) {
        return Gizmo.axisVec(a);
    }

    /** Where the cursor ray meets the plane the move happens in. */
    private static Vec3 planeHit(Vec3 through) {
        Vec3 eye = Targeting.eye(1f), dir = Targeting.dir(1f);
        Vec3 n;
        if (axis >= 0 && plane) {
            n = axisVec(axis);
        } else if (axis >= 0) {
            // The plane holding the axis that faces the camera most.
            Vec3 a = axisVec(axis), f = Pointer.view()[0];
            n = f.subtract(a.scale(f.dot(a)));
            if (n.lengthSqr() < 1e-6) {
                n = axisVec((axis + 1) % 3);
            }
            n = n.normalize();
        } else {
            n = Pointer.view()[0];
        }
        double den = dir.dot(n);
        if (Math.abs(den) < 1e-6) {
            return through;
        }
        double t = through.subtract(eye).dot(n) / den;
        return eye.add(dir.scale(t));
    }

    /** The cursor in the window, -1..1, relative to where a point is drawn. */
    private static double[] screenOf(Vec3 p) {
        Minecraft mc = Minecraft.getInstance();
        Vec3[] v = Pointer.view();
        Vec3 d = p.subtract(mc.gameRenderer.mainCamera().position());
        if (Ortho.on()) {
            double[] h = Ortho.half();
            return new double[] { d.dot(v[1].normalize()) / h[0], d.dot(v[2].normalize()) / h[1] };
        }
        double z = Math.max(0.05, d.dot(v[0]));
        return new double[] { d.dot(v[1]) / v[1].lengthSqr() / z, d.dot(v[2]) / v[2].lengthSqr() / z };
    }

    private static void follow(ClientState s) {
        if (waiting) {
            Placement p = Placement.get();
            if (p == null) {
                kind = null;
                return;
            }
            if (!p.ready()) {
                return;
            }
            waiting = false;
            target = Gizmo.placementTarget(s, p);
            begin();
        }
        double n = number();
        switch (kind) {
            case GRAB -> {
                Vec3 d;
                if (!Double.isNaN(n)) {
                    d = axisVec(Math.max(0, axis)).scale(n);
                } else if (snapping() && Studio.snapTo.equals("cursor") && Studio.cursor != null) {
                    d = Studio.cursor.subtract(centre);
                } else if (snapping() && Studio.snapTo.equals("surface")) {
                    Targeting.Target t = Targeting.current(1f);
                    if (t == null) {
                        d = offset;
                    } else {
                        // The middle of the underside on the block pointed at.
                        Vec3 under = centre.subtract(0, target.half().y, 0);
                        BlockPos at = t.placeAt();
                        d = new Vec3(at.x() + 0.5, at.y(), at.z() + 0.5).subtract(under);
                    }
                } else {
                    d = planeHit(centre).subtract(startHit);
                }
                if (axis >= 0 && !plane) {
                    Vec3 a = axisVec(axis);
                    d = a.scale(d.dot(a));
                } else if (axis >= 0) {
                    Vec3 a = axisVec(axis);
                    d = d.subtract(a.scale(d.dot(a)));
                }
                double step = snapping() && Studio.snapTo.equals("increment") ? Math.max(1, Studio.snapStep) : 1;
                offset = new Vec3(Math.round(d.x / step) * step, Math.round(d.y / step) * step, Math.round(d.z / step) * step);
                target.drag(offset);
                if (soft) {
                    Ghosts.show("soft_move", softArgs());
                }
            }
            case ROTATE -> {
                if (!Double.isNaN(n)) {
                    value = n;
                    return;
                }
                double[] c = screenOf(centre), now = Pointer.screen();
                double a0 = Math.atan2(startNdc[1] - c[1], startNdc[0] - c[0]), a1 = Math.atan2(now[1] - c[1], now[0] - c[0]);
                double deg = -Math.toDegrees(a1 - a0);
                // Seen from below (or from the far side) the turn goes the other way.
                if (Pointer.view()[0].dot(axisVec(axis)) > 0) {
                    deg = -deg;
                }
                deg = (deg + 540) % 360 - 180;
                double step = target.angleSnap(snapping(), Minecraft.getInstance().hasShiftDown());
                value = step <= 0 ? deg : Math.round(deg / step) * step;
            }
            case SCALE -> {
                if (!Double.isNaN(n)) {
                    value = n;
                    return;
                }
                double[] c = screenOf(centre), now = Pointer.screen();
                double d0 = Math.hypot(startNdc[0] - c[0], startNdc[1] - c[1]), d1 = Math.hypot(now[0] - c[0], now[1] - c[1]);
                double f = d0 < 1e-4 ? 1 : d1 / d0;
                value = Math.max(0.05, snapping() ? Math.round(f * 8) / 8.0 : Math.round(f * 100) / 100.0);
            }
        }
    }

    private static ActionArgs softArgs() {
        return ActionArgs.create().put("dx", (int) Math.round(offset.x)).put("dy", (int) Math.round(offset.y)).put("dz", (int) Math.round(offset.z))
                .put("radius", Studio.propRadius).put("falloff", Studio.falloff);
    }

    public static void render(ClientState s) {
        if (kind == null) {
            return;
        }
        follow(s);
        if (target == null || kind == null) {
            return;
        }
        Vec3 c = centre.add(offset);
        if (axis >= 0) {
            for (int a = 0; a < 3; a++) {
                if (plane ? a != axis : a == axis) {
                    Vec3 e = axisVec(a).scale(200);
                    Gizmos.line(c.subtract(e), c.add(e), Gizmo.AXIS_COLOR[a], 2f).setAlwaysOnTop();
                }
            }
        }
        switch (kind) {
            case GRAB -> {
                if (!lifted && Placement.get() == null || soft) {
                    Gizmo.box(c, target.half(), Gizmo.HOVER);
                }
                if (soft) {
                    Vec3 h = target.half().add(Studio.propRadius, Studio.propRadius, Studio.propRadius);
                    Gizmos.cuboid(new AABB(c.subtract(h), c.add(h)), GizmoStyle.stroke(0x80FFFFFF, 1f));
                }
            }
            case ROTATE -> target.ghost(Gizmo.Kind.ROTATE, axis, value);
            case SCALE -> target.ghost(Gizmo.Kind.SCALE, Math.max(0, axis), value);
        }
        Vec3 pivot = pivot();
        if (kind != Kind.GRAB && pivot != null) {
            Gizmos.cuboid(new AABB(pivot, pivot).inflate(0.15), GizmoStyle.strokeAndFill(0xFFFFFFFF, 2f, 0xC0FF9800)).setAlwaysOnTop();
        }
    }

    /** What the bar at the top of the world shows while moving. */
    public static String status() {
        if (kind == null) {
            return "";
        }
        if (waiting) {
            return Lang.t("modal.lifting");
        }
        String ax = axis < 0 ? "" : "  " + (plane ? Lang.t("modal.plane") : Lang.t("modal.axis")) + " " + "XYZ".charAt(axis);
        String amount = switch (kind) {
            case GRAB -> String.format(Locale.ROOT, "%+.0f  %+.0f  %+.0f", offset.x, offset.y, offset.z);
            case ROTATE -> String.format(Locale.ROOT, "%+.1f°", value);
            case SCALE -> String.format(Locale.ROOT, "×%.2f", value);
        };
        String t = typed.isEmpty() ? "" : "  [" + typed + "]";
        String snap = snapping() ? "  " + Lang.t("modal.snap") + " " + Lang.option(Studio.snapTo) : "";
        return Lang.t("modal." + kind.name().toLowerCase(Locale.ROOT)) + "  " + amount + ax + t + snap + (soft ? "  " + Lang.t("modal.proportional") : "")
                + "   ·   " + Lang.t("modal.help");
    }

    /** The point turning and scaling go around, if not the target's own middle. */
    private static Vec3 pivot() {
        if (Studio.pivot.equals("cursor") && Studio.cursor != null) {
            return Studio.cursor;
        }
        if (Studio.pivot.equals("bottom")) {
            return centre.subtract(0, target.half().y, 0);
        }
        return null;
    }

    // ------------------------------------------------------------------- ending

    private static void confirm(ClientState s) {
        if (kind == null) {
            return;
        }
        if (waiting || target == null) {
            cancel(s);
            return;
        }
        follow(s);
        Kind k = kind;
        kind = null;
        Gizmo.Target t = target;
        target = null;
        switch (k) {
            case GRAB -> {
                if (soft) {
                    if (!offset.equals(Vec3.ZERO)) {
                        s.action("soft_move", softArgs());
                        dev.seraphicness.linkbuilder.mod.state.Objects.moved(s.selection(), (int) Math.round(offset.x), (int) Math.round(offset.y), (int) Math.round(offset.z));
                    }
                    t.drag(Vec3.ZERO);
                    return;
                }
                if (!offset.equals(Vec3.ZERO)) {
                    t.commitMove(offset.x, offset.y, offset.z, false);
                }
                if (lifted && Placement.get() != null) {
                    Placement.get().confirm(s, false, true);
                    if (liftedFrom != null) {
                        dev.seraphicness.linkbuilder.mod.state.Objects.moved(liftedFrom, (int) Math.round(offset.x), (int) Math.round(offset.y), (int) Math.round(offset.z));
                    }
                }
            }
            case ROTATE -> {
                if (value != 0) {
                    t.commitRotate(axis, value);
                    shiftAround(t, s, value);
                }
            }
            case SCALE -> {
                if (value != 1) {
                    double sx = axis < 0 || axis == 0 ? value : 1, sy = axis < 0 || axis == 1 ? value : 1, sz = axis < 0 || axis == 2 ? value : 1;
                    if (plane) {
                        sx = axis == 0 ? 1 : value;
                        sy = axis == 1 ? 1 : value;
                        sz = axis == 2 ? 1 : value;
                    }
                    t.commitScale(sx, sy, sz);
                    Vec3 p = pivot();
                    if (p != null) {
                        Vec3 c = t.centre(), to = p.add(new Vec3((c.x - p.x) * sx, (c.y - p.y) * sy, (c.z - p.z) * sz));
                        moveAfter(t, s, to.subtract(c));
                    }
                }
            }
        }
    }

    /** Turning around a pivot that is not the middle also moves the middle. */
    private static void shiftAround(Gizmo.Target t, ClientState s, double degrees) {
        Vec3 p = pivot();
        if (p == null) {
            return;
        }
        Vec3 c = t.centre().subtract(p);
        double r = Math.toRadians(degrees), cos = Math.cos(r), sin = Math.sin(r);
        Vec3 to = switch (axis) {
            case 0 -> new Vec3(c.x, c.y * cos - c.z * sin, c.y * sin + c.z * cos);
            case 2 -> new Vec3(c.x * cos - c.y * sin, c.x * sin + c.y * cos, c.z);
            default -> new Vec3(c.x * cos - c.z * sin, c.y, c.x * sin + c.z * cos);
        };
        moveAfter(t, s, to.subtract(c));
    }

    private static void moveAfter(Gizmo.Target t, ClientState s, Vec3 d) {
        long dx = Math.round(d.x), dy = Math.round(d.y), dz = Math.round(d.z);
        if (dx == 0 && dy == 0 && dz == 0) {
            return;
        }
        if (Placement.get() != null) {
            Placement.get().move(dx, dy, dz);
        } else if (s.selection() != null) {
            s.action("move", ActionArgs.create().put("dx", dx).put("dy", dy).put("dz", dz).put("furniture", s.pasteFurniture).put("entities", s.pasteEntities));
        }
    }

    public static void cancel(ClientState s) {
        if (target != null) {
            target.drag(Vec3.ZERO);
        }
        if (lifted && Placement.get() != null) {
            Placement.get().cancel(s);
        }
        kind = null;
        target = null;
        waiting = lifted = soft = false;
    }

    /** The selection box, for the outline while it is turned or scaled. */
    static Box box(ClientState s) {
        return s.selection();
    }
}
