package dev.seraphicness.linkbuilder.mod.input;

import dev.seraphicness.linkbuilder.common.action.ActionArgs;
import dev.seraphicness.linkbuilder.common.math.BlockPos;
import dev.seraphicness.linkbuilder.common.math.Box;
import dev.seraphicness.linkbuilder.mod.state.ClientState;
import dev.seraphicness.linkbuilder.mod.state.Options;
import dev.seraphicness.linkbuilder.mod.state.Tool;
import net.minecraft.client.Minecraft;
import net.minecraft.gizmos.GizmoStyle;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.gizmos.TextGizmo;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 3D handles as in Axiom: axis arrows, plane nodes between them, a centre node that keeps its distance to the
 * camera, scale nodes and rotation rings. They belong to the floating placement, a corner of the selection, a node
 * of the path, model or ruler, the selected blocks or a display entity.
 *
 * <p>Every frame the ray through the cursor (or the crosshair) is intersected with the handle's line or plane.
 * Ctrl coarsens the steps, Shift removes them.
 */
public final class Gizmo {

    public enum Kind { MOVE, PLANE, CENTRE, SCALE, ROTATE }

    public record Handle(Kind kind, int axis) {
    }

    /** Something the handles can move, scale and turn. */
    public interface Target {
        /** Direction of one of the three axes. */
        default Vec3 axis(int a) {
            return axisVec(a);
        }

        Vec3 centre();

        Vec3 half();

        /** Move step in blocks. */
        double moveSnap(boolean ctrl, boolean shift);

        /** Rotation step in degrees. */
        double angleSnap(boolean ctrl, boolean shift);

        default boolean has(Kind k) {
            return true;
        }

        /** Follows the cursor while dragging. @param offset from where the drag began */
        default void drag(Vec3 offset) {
        }

        void commitMove(double dx, double dy, double dz, boolean shift);

        default void commitScale(double sx, double sy, double sz) {
        }

        default void commitRotate(int axis, double degrees) {
        }

        /** Ghost outline of the result while dragging. */
        default void ghost(Kind kind, int axis, double value) {
            Vec3 c = centre(), h = half();
            switch (kind) {
                case SCALE -> {
                    Vec3 f = new Vec3(axis == 0 ? value : 1, axis == 1 ? value : 1, axis == 2 ? value : 1);
                    box(c, new Vec3(h.x * f.x, h.y * f.y, h.z * f.z), 0xFFFFEB3B);
                }
                case ROTATE -> {
                    double r = Math.toRadians(value);
                    double cos = Math.cos(r), sin = Math.sin(r);
                    Vec3[] corners = new Vec3[8];
                    for (int i = 0; i < 8; i++) {
                        Vec3 p = new Vec3((i & 1) == 0 ? -h.x : h.x, (i & 2) == 0 ? -h.y : h.y, (i & 4) == 0 ? -h.z : h.z);
                        double u = p.dot(U[axis]), v = p.dot(V[axis]);
                        Vec3 along = axis(axis).scale(p.dot(axisVec(axis)));
                        corners[i] = c.add(along).add(u(this, axis).scale(u * cos - v * sin)).add(v(this, axis).scale(u * sin + v * cos));
                    }
                    for (int i = 0; i < 8; i++) {
                        for (int bit = 1; bit < 8; bit <<= 1) {
                            if ((i & bit) == 0) {
                                Gizmos.line(corners[i], corners[i | bit], 0xFFFFEB3B, 2f);
                            }
                        }
                    }
                }
                default -> box(c.add(offset), h, 0xFFFFEB3B);
            }
        }
    }

    /**
     * The plane of each axis' ring; turning goes from U to V. The same sense as the server's yaw, rx
     * and rz (and WorldEdit's //rotate).
     */
    private static final Vec3[] U = { new Vec3(0, 0, 1), new Vec3(1, 0, 0), new Vec3(0, 1, 0) };
    private static final Vec3[] V = { new Vec3(0, 1, 0), new Vec3(0, 0, 1), new Vec3(1, 0, 0) };

    private static Vec3 u(Target t, int axis) {
        return t.axis((axis + 2) % 3);
    }

    private static Vec3 v(Target t, int axis) {
        return t.axis((axis + 1) % 3);
    }

    static final int[] AXIS_COLOR = { 0xFFFF5252, 0xFF69F0AE, 0xFF448AFF };
    static final int HOVER = 0xFFFFEB3B;

    private static Handle hover;
    private static Handle dragHandle;
    private static Target dragTarget;
    private static double start;
    private static double value;
    /** For the handles that move. */
    private static Vec3 grabbed = Vec3.ZERO, offset = Vec3.ZERO;
    private static double grabDistance;

    /** A point that can be clicked to get its handles. */
    public record Node(Vec3 at, int index) {
    }

    private Gizmo() {
    }

    // ------------------------------------------------------------ targets

    private static boolean plainSelection(ClientState s) {
        return s.tool == Tool.SELECT && s.selection() != null && s.selectionCells == null && s.selType.equals("cuboid");
    }

    /** The points the current tool lets you take. */
    public static List<Node> nodes(ClientState s) {
        List<Node> out = new ArrayList<>();
        if (!s.builderMode || Placement.get() != null) {
            return out;
        }
        if (plainSelection(s) && !Lattice.on()) {
            out.add(new Node(new SelectionTarget(s, s.selection()).centre(), 0));
            out.add(new Node(middle(s.pos1), 1));
            out.add(new Node(middle(s.pos2), 2));
        }
        List<double[]> pts = points(s);
        for (int i = 0; pts != null && i < pts.size(); i++) {
            out.add(new Node(new Vec3(pts.get(i)[0], pts.get(i)[1], pts.get(i)[2]), i));
        }
        return out;
    }

    private static Vec3 middle(BlockPos p) {
        return new Vec3(p.x() + 0.5, p.y() + 0.5, p.z() + 0.5);
    }

    /** The current tool's own points, or {@code null}. */
    public static List<double[]> points(ClientState s) {
        if (Lattice.on() && s.builderMode) {
            return Lattice.points();
        }
        return switch (s.tool) {
            case PATH -> s.pathPoints;
            case POINTS -> s.controlPoints;
            case RULER -> s.ruler;
            case PASTE -> Stamps.placed();
            case MODIFY -> s.lineA == null || s.modifyMode.equals("translate") || s.modifyMode.equals("twist") ? null : List.of(s.lineA);
            default -> null;
        };
    }

    /** Takes the node under the cursor. */
    public static boolean pickNode(ClientState s) {
        Vec3 eye = Targeting.eye(1f), dir = Targeting.dir(1f);
        Node best = null;
        double bestT = Double.MAX_VALUE;
        for (Node n : nodes(s)) {
            double at = raySphere(eye, dir, n.at, nodeSize(eye, n.at) * 1.8);
            if (at >= 0 && at < bestT) {
                bestT = at;
                best = n;
            }
        }
        if (best != null) {
            s.node = best.index;
        }
        return best != null;
    }

    static double nodeSize(Vec3 eye, Vec3 at) {
        return 0.12 + eye.distanceTo(at) * 0.009;
    }

    /** The handles' current target, or null when the active tool has none. */
    public static Target current(ClientState s) {
        if (dragTarget != null) {
            return dragTarget;
        }
        Placement p = Placement.get();
        if (p != null) {
            // With a builder tool the wheel moves it.
            return p.ready() && s.builderMode ? new PlacementTarget(s, p, p.centre()) : null;
        }
        if (!s.builderMode) {
            return Handles.enabled() ? entity(s) : null;
        }
        if (s.tool == Tool.GIZMO && s.selection() != null) {
            return new SelectionTarget(s, s.selection());
        }
        if (plainSelection(s) && !Lattice.on() && s.node >= 0 && s.node <= 2) {
            return new CornerTarget(s, s.node, s.pos1, s.pos2);
        }
        List<double[]> pts = points(s);
        if (pts != null && s.node >= 0 && s.node < pts.size()) {
            double[] at = pts.get(s.node);
            return new PointTarget(at, new Vec3(at[0], at[1], at[2]));
        }
        return s.tool == Tool.DISPLAY || s.tool == Tool.MARKER ? entity(s) : null;
    }

    static Target placementTarget(ClientState s, Placement p) {
        return new PlacementTarget(s, p, p.centre());
    }

    static Target selectionTarget(ClientState s) {
        return new SelectionTarget(s, s.selection());
    }

    /** A corner or a point is chosen: G, R and S work on it rather than on the selection. */
    static boolean pointChosen(ClientState s) {
        List<double[]> pts = points(s);
        return s.node >= 0 && (pts != null && s.node < pts.size() || plainSelection(s) && s.node <= 2 && s.tool != Tool.GIZMO && s.tool != Tool.SELECT);
    }

    /** The chosen display or marker. */
    private static Target entity(ClientState s) {
        boolean markers = s.builderMode ? s.tool == Tool.MARKER : s.selectedDisplay.isEmpty();
        String uuid = markers ? s.selectedMarker : s.selectedDisplay;
        for (Map<String, String> row : uuid.isEmpty() ? List.<Map<String, String>>of() : s.listing(markers ? "markers" : "displays")) {
            if (row.get("uuid").equals(uuid)) {
                return markers ? new MarkerTarget(s, row) : new DisplayTarget(s, row);
            }
        }
        return null;
    }

    /** The wheel on a chosen entity: the handle under the crosshair, or along the view. */
    static boolean wheel(ClientState s, int by) {
        Target t = current(s);
        if (t == null || by == 0 || dragHandle != null) {
            return false;
        }
        Minecraft mc = Minecraft.getInstance();
        boolean ctrl = mc.hasControlDown(), shift = mc.hasShiftDown();
        Vec3 dir = Targeting.dir(1f);
        Handle h = pick(t, Targeting.eye(1f), dir);
        if (h != null && h.kind() == Kind.ROTATE) {
            t.commitRotate(h.axis(), by * (shift ? 1 : t.angleSnap(ctrl, false)));
        } else if (h != null && h.kind() == Kind.SCALE) {
            double size = 2 * t.half().dot(axisVec(h.axis())), f = Math.max(0.01, size + by * (shift ? 1 / 64.0 : 1 / 16.0)) / Math.max(0.01, size);
            t.commitScale(h.axis() == 0 || ctrl ? f : 1, h.axis() == 1 || ctrl ? f : 1, h.axis() == 2 || ctrl ? f : 1);
        } else {
            int axis = h != null && h.kind() == Kind.MOVE ? h.axis() : 0;
            for (int a = 0; a < 3 && (h == null || h.kind() != Kind.MOVE); a++) {
                axis = Math.abs(dir.dot(t.axis(a))) > Math.abs(dir.dot(t.axis(axis))) ? a : axis;
            }
            double far = by * (shift ? 1 / 64.0 : ctrl ? 1 : 1 / 16.0) * (dir.dot(t.axis(axis)) < 0 ? -1 : 1);
            Vec3 d = t.axis(axis).scale(far);
            t.commitMove(d.x, d.y, d.z, shift);
        }
        return true;
    }

    /** Moves whatever has the handles by whole blocks. @return whether there is something */
    public static boolean nudge(ClientState s, int dx, int dy, int dz) {
        Target t = current(s);
        if (t == null) {
            return false;
        }
        t.drag(new Vec3(dx, dy, dz));
        t.commitMove(dx, dy, dz, false);
        return true;
    }

    static Vec3 axisVec(int axis) {
        return axis == 0 ? new Vec3(1, 0, 0) : axis == 1 ? new Vec3(0, 1, 0) : new Vec3(0, 0, 1);
    }

    private static double length(Target t) {
        Vec3 h = t.half();
        // Large things would hide their handles far outside the view.
        double far = Targeting.eye(1f).distanceTo(t.centre());
        return Math.min(Math.max(h.x, Math.max(h.y, h.z)) + 1.5, Math.max(2.5, far * 0.35));
    }

    private static double ringRadius(Target t, int axis) {
        Vec3 h = t.half();
        return Math.min(Math.max(Math.abs(h.dot(U[axis])), Math.abs(h.dot(V[axis]))) + 1.0, Math.max(2, Targeting.eye(1f).distanceTo(t.centre()) * 0.3));
    }

    /** Turns the selected blocks without the mouse. */
    static void turn(ClientState s, int axis, double degrees) {
        Target t = current(s);
        if (t != null) {
            t.commitRotate(axis, degrees);
        }
    }

    // ------------------------------------------------------------ picking

    public static Handle pick(Target t, Vec3 eye, Vec3 dir) {
        Vec3 c = t.centre();
        double len = length(t);
        Handle best = null;
        double bestT = Double.MAX_VALUE;
        double tol = 0.12 + eye.distanceTo(c) * 0.012;
        if (t.has(Kind.CENTRE) && raySphere(eye, dir, c, nodeSize(eye, c) * 1.6) >= 0) {
            return new Handle(Kind.CENTRE, 0);
        }
        for (int a = 0; a < 3 && t.has(Kind.PLANE); a++) {
            double at = raySphere(eye, dir, planeNode(t, a), nodeSize(eye, c) * 1.6);
            if (at >= 0 && at < bestT) {
                bestT = at;
                best = new Handle(Kind.PLANE, a);
            }
        }
        if (best != null) {
            return best;
        }
        for (int a = 0; a < 3; a++) {
            Vec3 e = t.axis(a);
            // Scale knob: sphere at the arrow tip.
            Vec3 knob = c.add(e.scale(len + 0.8));
            double tk = t.has(Kind.SCALE) ? raySphere(eye, dir, knob, 0.35 + tol) : -1;
            if (tk >= 0 && tk < bestT) {
                bestT = tk;
                best = new Handle(Kind.SCALE, a);
            }
            // Move arrow: segment centre→tip.
            double[] st = closest(c, e, eye, dir);
            if (t.has(Kind.MOVE) && st[0] > 0.3 && st[0] < len && st[1] > 0) {
                Vec3 onAxis = c.add(e.scale(st[0]));
                Vec3 onRay = eye.add(dir.scale(st[1]));
                if (onAxis.distanceTo(onRay) < tol && st[1] < bestT) {
                    bestT = st[1];
                    best = new Handle(Kind.MOVE, a);
                }
            }
        }
        for (int a = 0; a < 3 && t.has(Kind.ROTATE); a++) {
            Vec3 p = onPlane(t, a, eye, dir);
            if (p == null) {
                continue;
            }
            double away = p.distanceTo(eye);
            if (away < bestT && Math.abs(p.distanceTo(c) - ringRadius(t, a)) < tol + 0.15) {
                bestT = away;
                best = new Handle(Kind.ROTATE, a);
            }
        }
        return best;
    }

    /** The node that moves along the two other axes. */
    private static Vec3 planeNode(Target t, int axis) {
        double d = length(t) * 0.35;
        return t.centre().add(t.axis((axis + 1) % 3).scale(d)).add(t.axis((axis + 2) % 3).scale(d));
    }

    /** Where the ray meets the plane of a ring, or {@code null} when it runs along it. */
    private static Vec3 onPlane(Target t, int axis, Vec3 eye, Vec3 dir) {
        double d = dir.dot(t.axis(axis));
        if (Math.abs(d) < 1e-2) {
            return null;
        }
        double at = t.centre().subtract(eye).dot(t.axis(axis)) / d;
        return at > 0 ? eye.add(dir.scale(at)) : null;
    }

    private static double raySphere(Vec3 o, Vec3 d, Vec3 c, double r) {
        Vec3 oc = o.subtract(c);
        double b = oc.dot(d), cc = oc.dot(oc) - r * r;
        double disc = b * b - cc;
        if (disc < 0) {
            return -1;
        }
        double t = -b - Math.sqrt(disc);
        return t >= 0 ? t : -1;
    }

    /** Parameters {s, u} of the closest points between lines c+s·e and o+u·d. */
    private static double[] closest(Vec3 c, Vec3 e, Vec3 o, Vec3 d) {
        Vec3 w = c.subtract(o);
        double b = e.dot(d), dd = d.dot(d), ee = e.dot(e), we = e.dot(w), wd = d.dot(w);
        double denom = ee * dd - b * b;
        if (Math.abs(denom) < 1e-9) {
            return new double[] { 0, wd / dd };
        }
        double s = (b * wd - dd * we) / denom;
        double u = (ee * wd - b * we) / denom;
        return new double[] { s, u };
    }

    private static double measure(Handle h, Target t, Vec3 eye, Vec3 dir) {
        Vec3 c = t.centre();
        if (h.kind() == Kind.ROTATE) {
            Vec3 p = onPlane(t, h.axis(), eye, dir);
            if (p == null) {
                return Double.NaN;
            }
            Vec3 d = p.subtract(c);
            return Math.toDegrees(Math.atan2(d.dot(v(t, h.axis())), d.dot(u(t, h.axis()))));
        }
        return closest(c, t.axis(h.axis()), eye, dir)[0];
    }

    /** The point of a moving handle that is under the cursor. */
    private static Vec3 hold(Handle h, Target t, Vec3 eye, Vec3 dir) {
        Vec3 c = t.centre();
        return switch (h.kind()) {
            case MOVE -> c.add(t.axis(h.axis()).scale(closest(c, t.axis(h.axis()), eye, dir)[0]));
            case PLANE -> onPlane(t, h.axis(), eye, dir);
            default -> eye.add(dir.scale(grabDistance));
        };
    }

    private static boolean moves(Handle h) {
        return h.kind() == Kind.MOVE || h.kind() == Kind.PLANE || h.kind() == Kind.CENTRE;
    }

    // ------------------------------------------------------------ dragging

    public static boolean dragging() {
        return dragHandle != null;
    }

    /** Starts a drag when the ray is on a handle of the current target. */
    public static boolean begin(ClientState s) {
        Target t = current(s);
        if (t == null) {
            return false;
        }
        Vec3 eye = Targeting.eye(1f), dir = Targeting.dir(1f);
        Handle h = pick(t, eye, dir);
        if (h == null) {
            return false;
        }
        double m = 0;
        offset = Vec3.ZERO;
        if (moves(h)) {
            grabDistance = eye.distanceTo(t.centre());
            grabbed = hold(h, t, eye, dir);
            if (grabbed == null) {
                return false;
            }
        } else {
            m = measure(h, t, eye, dir);
            if (Double.isNaN(m)) {
                return false;
            }
        }
        dragHandle = h;
        dragTarget = t;
        start = h.kind() == Kind.SCALE ? length(t) + 0.8 : m;
        value = h.kind() == Kind.SCALE ? 1 : 0;
        return true;
    }

    private static double snap(double v, double step) {
        return step <= 0 ? v : Math.round(v / step) * step;
    }

    /** Every frame while a handle is held. */
    private static void follow() {
        Minecraft mc = Minecraft.getInstance();
        boolean ctrl = mc.hasControlDown(), shift = mc.hasShiftDown();
        Vec3 eye = Targeting.eye(1f), dir = Targeting.dir(1f);
        if (moves(dragHandle)) {
            Vec3 p = hold(dragHandle, dragTarget, eye, dir);
            if (p != null) {
                double step = dragTarget.moveSnap(ctrl, shift);
                Vec3 d = p.subtract(grabbed);
                offset = Vec3.ZERO;
                for (int a = 0; a < 3; a++) {
                    offset = offset.add(dragTarget.axis(a).scale(snap(d.dot(dragTarget.axis(a)), step)));
                }
                dragTarget.drag(offset);
            }
            return;
        }
        double m = measure(dragHandle, dragTarget, eye, dir);
        if (Double.isNaN(m)) {
            return;
        }
        if (dragHandle.kind() == Kind.SCALE) {
            value = Math.max(0.05, shift ? m / start : Math.round(m / start * 8) / 8.0);
        } else {
            value = snap((m - start + 900) % 360 - 180, dragTarget.angleSnap(ctrl, shift));
        }
    }

    /** Per tick while the button is held; on release commits. */
    public static void tick(ClientState s, boolean held) {
        if (dragHandle == null) {
            return;
        }
        follow();
        if (held) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        boolean ctrl = mc.hasControlDown();
        Handle h = dragHandle;
        Target t = dragTarget;
        dragHandle = null;
        dragTarget = null;
        switch (h.kind()) {
            case SCALE -> {
                if (value != 1) {
                    t.commitScale(h.axis() == 0 || ctrl ? value : 1, h.axis() == 1 || ctrl ? value : 1, h.axis() == 2 || ctrl ? value : 1);
                }
            }
            case ROTATE -> {
                if (value != 0) {
                    t.commitRotate(h.axis(), value);
                }
            }
            default -> {
                if (!offset.equals(Vec3.ZERO)) {
                    t.commitMove(offset.x, offset.y, offset.z, mc.hasShiftDown());
                }
            }
        }
    }

    // ------------------------------------------------------------ drawing

    public static void render(ClientState s) {
        if (Modal.active()) {
            Modal.render(s);
            return;
        }
        if (dragHandle != null) {
            follow();
        }
        Vec3 eye = Targeting.eye(1f);
        for (Node n : nodes(s)) {
            boolean on = n.index == s.node;
            double r = nodeSize(eye, n.at);
            Gizmos.cuboid(new AABB(n.at, n.at).inflate(r), GizmoStyle.strokeAndFill(on ? HOVER : 0xFFFFFFFF, 2f, on ? 0x90FFEB3B : 0x70FFFFFF)).setAlwaysOnTop();
        }
        Target t = current(s);
        if (t == null) {
            hover = null;
            return;
        }
        Vec3 c = dragHandle != null && moves(dragHandle) ? t.centre().add(offset) : t.centre();
        double len = length(t);
        if (dragHandle == null) {
            hover = Pointer.ready() ? pick(t, Targeting.eye(1f), Targeting.dir(1f)) : null;
        }
        Handle hl = dragHandle != null ? dragHandle : hover;
        double size = nodeSize(eye, c);
        if (t.has(Kind.CENTRE)) {
            boolean hc = hl != null && hl.kind() == Kind.CENTRE;
            Gizmos.cuboid(new AABB(c, c).inflate(size), GizmoStyle.strokeAndFill(hc ? HOVER : 0xFFFFFFFF, 2f, hc ? 0xA0FFEB3B : 0x80FFFFFF)).setAlwaysOnTop();
        }
        for (int a = 0; a < 3 && t.has(Kind.PLANE); a++) {
            boolean hp = hl != null && hl.kind() == Kind.PLANE && hl.axis() == a;
            Vec3 p = planeNode(t, a).add(c.subtract(t.centre()));
            int col = hp ? HOVER : AXIS_COLOR[a];
            Gizmos.cuboid(new AABB(p, p).inflate(a == 0 ? size * 0.3 : size, a == 1 ? size * 0.3 : size, a == 2 ? size * 0.3 : size),
                    GizmoStyle.strokeAndFill(col, 2f, (col & 0x00FFFFFF) | 0x80000000)).setAlwaysOnTop();
        }
        for (int a = 0; a < 3; a++) {
            Vec3 e = t.axis(a);
            int col = AXIS_COLOR[a];
            boolean hm = hl != null && hl.axis() == a && hl.kind() == Kind.MOVE;
            boolean hs = hl != null && hl.axis() == a && hl.kind() == Kind.SCALE;
            Gizmos.arrow(c, c.add(e.scale(len)), hm ? HOVER : col, hm ? 4f : 2.5f).setAlwaysOnTop();
            Vec3 k = c.add(e.scale(len + 0.8));
            if (!t.has(Kind.SCALE)) {
                continue;
            }
            Gizmos.cuboid(new AABB(k, k).inflate(size), GizmoStyle.strokeAndFill(hs ? HOVER : col, 2f,
                    ((hs ? HOVER : col) & 0x00FFFFFF) | 0x80000000)).setAlwaysOnTop();
        }
        for (int a = 0; a < 3 && t.has(Kind.ROTATE); a++) {
            boolean hr = hl != null && hl.axis() == a && hl.kind() == Kind.ROTATE;
            double r = ringRadius(t, a);
            Vec3 prev = null;
            for (int i = 0; i <= 48; i++) {
                double ang = i * Math.PI * 2 / 48;
                Vec3 p = c.add(u(t, a).scale(Math.cos(ang) * r)).add(v(t, a).scale(Math.sin(ang) * r));
                if (prev != null) {
                    Gizmos.line(prev, p, hr ? HOVER : AXIS_COLOR[a], hr ? 3.5f : 2f).setAlwaysOnTop();
                }
                prev = p;
            }
        }
        if (dragHandle != null) {
            dragTarget.ghost(dragHandle.kind(), dragHandle.axis(), value);
            String label = switch (dragHandle.kind()) {
                case MOVE, PLANE, CENTRE -> String.format(Locale.ROOT, "%+.2f  %+.2f  %+.2f", offset.x, offset.y, offset.z);
                case SCALE -> String.format(Locale.ROOT, "×%.3f", value);
                case ROTATE -> String.format(Locale.ROOT, "%+.0f°", value);
            };
            Gizmos.billboardText(label, c.add(0, t.half().y + 1.2, 0), TextGizmo.Style.forColorAndCentered(HOVER)).setAlwaysOnTop();
        }
    }

    static void box(Vec3 c, Vec3 h, int color) {
        Gizmos.cuboid(new AABB(c.x - h.x, c.y - h.y, c.z - h.z, c.x + h.x, c.y + h.y, c.z + h.z), GizmoStyle.stroke(color, 2f));
    }

    // ------------------------------------------------------------ implementations

    /** The selection: move = shift selection (Shift: move blocks), scale/rotate = transform blocks. */
    private record SelectionTarget(ClientState s, Box sel) implements Target {
        public Vec3 centre() {
            return new Vec3((sel.min().x() + sel.max().x() + 1) / 2.0, (sel.min().y() + sel.max().y() + 1) / 2.0,
                    (sel.min().z() + sel.max().z() + 1) / 2.0);
        }

        public Vec3 half() {
            return new Vec3(sel.sizeX() / 2.0, sel.sizeY() / 2.0, sel.sizeZ() / 2.0);
        }

        public double moveSnap(boolean ctrl, boolean shift) {
            return ctrl ? 5 : 1;
        }

        public double angleSnap(boolean ctrl, boolean shift) {
            return ctrl ? 15 : 90;
        }

        public void commitMove(double dx, double dy, double dz, boolean shift) {
            ActionArgs a = ActionArgs.create().put("dx", (int) Math.round(dx)).put("dy", (int) Math.round(dy)).put("dz", (int) Math.round(dz));
            boolean blocks = shift || Boolean.parseBoolean(Options.raw("gizmo.blocks", "false"));
            s.action(blocks ? "move" : "select_shift", blocks ? a.put("furniture", s.pasteFurniture).put("entities", s.pasteEntities) : a);
        }

        /** The box the selection becomes: its underside keeps its middle. */
        private Box scaled(double sx, double sy, double sz) {
            int w = Math.max(1, (int) Math.round(sel.sizeX() * sx)), h = Math.max(1, (int) Math.round(sel.sizeY() * sy)), d = Math.max(1, (int) Math.round(sel.sizeZ() * sz));
            BlockPos min = new BlockPos((int) Math.round(centre().x - w / 2.0), sel.min().y(), (int) Math.round(centre().z - d / 2.0));
            return new Box(min, min.offset(w - 1, h - 1, d - 1));
        }

        public void commitScale(double sx, double sy, double sz) {
            if (!Boolean.parseBoolean(Options.raw("gizmo.blocks", "false"))) {
                Box b = scaled(sx, sy, sz);
                s.action("select_scale", ActionArgs.create().put("x1", b.min().x()).put("y1", b.min().y()).put("z1", b.min().z()).put("x2", b.max().x()).put("y2", b.max().y())
                        .put("z2", b.max().z()));
                return;
            }
            s.action("selection_transform", ActionArgs.create().put("sx", sx).put("sy", sy).put("sz", sz).put("algorithm", "nearest")
                    .put("furniture", s.pasteFurniture).put("entities", s.pasteEntities));
        }

        public void commitRotate(int axis, double degrees) {
            s.action("selection_transform", ActionArgs.create().put(axis == 0 ? "rx" : axis == 1 ? "yaw" : "rz", degrees).put("algorithm", "rotsprite")
                    .put("furniture", s.pasteFurniture).put("entities", s.pasteEntities));
        }

        @Override
        public void ghost(Kind kind, int axis, double value) {
            if (kind == Kind.SCALE) {
                boolean all = Minecraft.getInstance().hasControlDown();
                Box b = scaled(axis == 0 || all ? value : 1, axis == 1 || all ? value : 1, axis == 2 || all ? value : 1);
                SelectionTarget to = new SelectionTarget(s, b);
                box(to.centre(), to.half(), HOVER);
                return;
            }
            Target.super.ghost(kind, axis, value);
        }
    }

    /** The floating blocks. */
    private record PlacementTarget(ClientState s, Placement p, Vec3 centre) implements Target {
        public Vec3 half() {
            Box b = p.box();
            return new Vec3(b.sizeX() / 2.0, b.sizeY() / 2.0, b.sizeZ() / 2.0);
        }

        public boolean has(Kind k) {
            return k != Kind.SCALE && (k != Kind.ROTATE || p.turns());
        }

        public double moveSnap(boolean ctrl, boolean shift) {
            return 1;
        }

        public double angleSnap(boolean ctrl, boolean shift) {
            return p.held() && !s.freeRotation ? 90 : shift ? 1 : 15;
        }

        public void drag(Vec3 offset) {
            p.centre(centre.add(offset));
        }

        public void commitMove(double dx, double dy, double dz, boolean shift) {
            p.centre(centre.add(dx, dy, dz));
        }

        public void commitRotate(int axis, double degrees) {
            p.rotate(s, axis, degrees);
        }

        public void ghost(Kind kind, int axis, double value) {
            if (kind == Kind.ROTATE) {
                Target.super.ghost(kind, axis, value);
            }
        }
    }

    /** The whole box (0) or one of its corners (1, 2). */
    private record CornerTarget(ClientState s, int which, BlockPos a, BlockPos b) implements Target {
        public Vec3 centre() {
            return which == 1 ? middle(a) : which == 2 ? middle(b) : middle(a).add(middle(b)).scale(0.5);
        }

        public Vec3 half() {
            return new Vec3(0.5, 0.5, 0.5);
        }

        public boolean has(Kind k) {
            return k != Kind.SCALE && k != Kind.ROTATE;
        }

        public double moveSnap(boolean ctrl, boolean shift) {
            return 1;
        }

        public double angleSnap(boolean ctrl, boolean shift) {
            return 90;
        }

        public void drag(Vec3 d) {
            int x = (int) Math.round(d.x), y = (int) Math.round(d.y), z = (int) Math.round(d.z);
            s.pos1 = which == 2 ? a : a.offset(x, y, z);
            s.pos2 = which == 1 ? b : b.offset(x, y, z);
        }

        public void commitMove(double dx, double dy, double dz, boolean shift) {
            s.setPos(1, s.pos1);
        }

        public void ghost(Kind kind, int axis, double value) {
            // the selection itself follows
        }
    }

    private record PointTarget(double[] point, Vec3 centre) implements Target {
        public Vec3 half() {
            return new Vec3(0.5, 0.5, 0.5);
        }

        public boolean has(Kind k) {
            return k != Kind.SCALE && k != Kind.ROTATE;
        }

        public double moveSnap(boolean ctrl, boolean shift) {
            return shift ? 0.25 : 1;
        }

        public double angleSnap(boolean ctrl, boolean shift) {
            return 90;
        }

        public void drag(Vec3 d) {
            point[0] = centre.x + d.x;
            point[1] = centre.y + d.y;
            point[2] = centre.z + d.z;
        }

        public void commitMove(double dx, double dy, double dz, boolean shift) {
            // already there
        }

        public void ghost(Kind kind, int axis, double value) {
            // the point itself follows
        }
    }

    /** A display entity from the "displays" listing. */
    private record DisplayTarget(ClientState s, Map<String, String> row) implements Target {
        private double[] vec(String key, double def) {
            try {
                String[] p = row.get(key).split(",");
                return new double[] { Double.parseDouble(p[0]), Double.parseDouble(p[1]), Double.parseDouble(p[2]) };
            } catch (RuntimeException e) {
                return new double[] { def, def, def };
            }
        }

        private double angle(String key) {
            try {
                return Math.toRadians(Double.parseDouble(row.getOrDefault(key, "0")));
            } catch (NumberFormatException e) {
                return 0;
            }
        }

        private static boolean local() {
            return Boolean.parseBoolean(Options.raw("gizmo.local", "false"));
        }

        public Vec3 axis(int a) {
            if (!local()) {
                return axisVec(a);
            }
            double[] r = vec("rotation", 0);
            Vector3f v = new Quaternionf().rotateY((float) -angle("yaw")).rotateX((float) angle("pitch")).rotateY((float) -Math.toRadians(r[0]))
                    .rotateX((float) Math.toRadians(r[1])).rotateZ((float) Math.toRadians(r[2])).transform(new Vector3f(a == 0 ? 1 : 0, a == 1 ? 1 : 0, a == 2 ? 1 : 0));
            return new Vec3(v.x, v.y, v.z);
        }

        public Vec3 centre() {
            double[] p = vec("pos", 0);
            return new Vec3(p[0], p[1], p[2]);
        }

        public Vec3 half() {
            double[] sc = vec("scale", 1);
            return new Vec3(Math.abs(sc[0]) / 2, Math.abs(sc[1]) / 2, Math.abs(sc[2]) / 2);
        }

        public double moveSnap(boolean ctrl, boolean shift) {
            return shift ? 0 : ctrl ? 1 : 1 / 16.0;
        }

        public double angleSnap(boolean ctrl, boolean shift) {
            return shift ? 0 : ctrl ? 15 : 5;
        }

        public void commitMove(double dx, double dy, double dz, boolean shift) {
            Vec3 c = centre();
            s.action("display_edit", ActionArgs.create().put("uuid", row.get("uuid"))
                    .put("x", c.x + dx).put("y", c.y + dy).put("z", c.z + dz));
        }

        public void commitScale(double sx, double sy, double sz) {
            double[] sc = vec("scale", 1);
            s.action("display_edit", ActionArgs.create().put("uuid", row.get("uuid"))
                    .put("scale", String.format(Locale.ROOT, "%.4f,%.4f,%.4f", sc[0] * sx, sc[1] * sy, sc[2] * sz)));
        }

        public void commitRotate(int axis, double degrees) {
            if (local()) {
                Vec3 a = axis(axis);
                s.action("display_edit", ActionArgs.create().put("uuid", row.get("uuid")).put("turn", a.x + "," + a.y + "," + a.z + "," + -degrees));
                return;
            }
            if (axis != 1) {
                s.action("display_edit", ActionArgs.create().put("uuid", row.get("uuid")).put(axis == 0 ? "turn_x" : "turn_z", degrees));
                return;
            }
            Vec3 c = centre();
            double yaw;
            try {
                yaw = Double.parseDouble(row.getOrDefault("yaw", "0"));
            } catch (NumberFormatException e) {
                yaw = 0;
            }
            s.action("display_edit", ActionArgs.create().put("uuid", row.get("uuid"))
                    .put("x", c.x).put("y", c.y).put("z", c.z).put("yaw", yaw + degrees));
        }
    }

    /** A marker from the "markers" listing. */
    private record MarkerTarget(ClientState s, Map<String, String> row) implements Target {
        public Vec3 centre() {
            return Handles.at(row);
        }

        public Vec3 half() {
            return new Vec3(0.25, 0.25, 0.25);
        }

        public boolean has(Kind k) {
            return k != Kind.SCALE && k != Kind.ROTATE;
        }

        public double moveSnap(boolean ctrl, boolean shift) {
            return shift ? 0 : ctrl ? 1 : 1 / 16.0;
        }

        public double angleSnap(boolean ctrl, boolean shift) {
            return 90;
        }

        public void commitMove(double dx, double dy, double dz, boolean shift) {
            Vec3 c = centre();
            s.action("marker_edit", ActionArgs.create().put("uuid", row.get("uuid")).put("x", c.x + dx).put("y", c.y + dy).put("z", c.z + dz));
        }
    }
}
