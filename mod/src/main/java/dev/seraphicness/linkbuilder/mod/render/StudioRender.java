package dev.seraphicness.linkbuilder.mod.render;

import dev.seraphicness.linkbuilder.common.math.BlockPos;
import dev.seraphicness.linkbuilder.common.math.Box;
import dev.seraphicness.linkbuilder.mod.input.BuilderInput;
import dev.seraphicness.linkbuilder.mod.input.Lattice;
import dev.seraphicness.linkbuilder.mod.state.ClientState;
import dev.seraphicness.linkbuilder.mod.state.Objects;
import dev.seraphicness.linkbuilder.mod.state.Studio;
import net.minecraft.client.Minecraft;
import net.minecraft.gizmos.GizmoStyle;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.gizmos.TextGizmo;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** What the modelling tools draw in the world: the 3D cursor, objects, the lattice cage and X-ray or wireframe edges. */
public final class StudioRender {

    private static final int MAX_EDGES = 12_000;
    private static Box edgesFor;
    private static long edgesAt;
    private static List<double[]> edges = List.of();

    private StudioRender() {
    }

    public static void render(ClientState s) {
        cursor();
        objects(s);
        lattice();
        strokeLine();
        Box b = Studio.wireframe ? Visibility.wire() : Studio.xray ? s.selection() : null;
        if (b != null) {
            edges(b, Studio.wireframe ? 0xFFFFFFFF : 0xC080D8FF);
        }
    }

    private static void cursor() {
        Vec3 c = Studio.cursor;
        if (c == null) {
            return;
        }
        double r = 0.6;
        Vec3 prev = null;
        for (int i = 0; i <= 32; i++) {
            double a = i * Math.PI * 2 / 32;
            Vec3 p = c.add(Math.cos(a) * r, 0, Math.sin(a) * r);
            if (prev != null) {
                Gizmos.line(prev, p, i % 4 < 2 ? 0xFFFF3B30 : 0xFFFFFFFF, 2.5f).setAlwaysOnTop();
            }
            prev = p;
        }
        Gizmos.line(c.add(-r * 1.6, 0, 0), c.add(r * 1.6, 0, 0), 0xFF000000, 1.5f).setAlwaysOnTop();
        Gizmos.line(c.add(0, -r * 1.6, 0), c.add(0, r * 1.6, 0), 0xFF000000, 1.5f).setAlwaysOnTop();
        Gizmos.line(c.add(0, 0, -r * 1.6), c.add(0, 0, r * 1.6), 0xFF000000, 1.5f).setAlwaysOnTop();
    }

    private static AABB aabb(Box b) {
        return new AABB(b.min().x(), b.min().y(), b.min().z(), b.max().x() + 1, b.max().y() + 1, b.max().z() + 1);
    }

    private static void objects(ClientState s) {
        Vec3 eye = Minecraft.getInstance().gameRenderer.mainCamera().position();
        for (Objects.Obj o : Objects.all()) {
            if (o.hidden) {
                continue;
            }
            boolean active = o.id.equals(Objects.active);
            Box b = o.box();
            Gizmos.cuboid(aabb(b).inflate(0.03), GizmoStyle.stroke(active ? 0xFFFF9800 : o.link.isEmpty() ? 0x60FFFFFF : 0x9080DEEA, active ? 2.5f : 1.2f));
            Vec3 top = new Vec3((b.min().x() + b.max().x() + 1) / 2.0, b.max().y() + 1.4, (b.min().z() + b.max().z() + 1) / 2.0);
            if (top.distanceTo(eye) < 96) {
                Gizmos.billboardText(o.name, top, TextGizmo.Style.forColorAndCentered(active ? 0xFFFFB74D : 0xFFDDDDDD));
            }
        }
    }

    private static void lattice() {
        if (!Lattice.on()) {
            return;
        }
        int n = Lattice.res();
        List<double[]> p = Lattice.points();
        for (int k = 0; k < n; k++) {
            for (int j = 0; j < n; j++) {
                for (int i = 0; i < n; i++) {
                    double[] a = p.get(i + n * (j + n * k));
                    if (i + 1 < n) {
                        line(a, p.get(i + 1 + n * (j + n * k)));
                    }
                    if (j + 1 < n) {
                        line(a, p.get(i + n * (j + 1 + n * k)));
                    }
                    if (k + 1 < n) {
                        line(a, p.get(i + n * (j + n * (k + 1))));
                    }
                }
            }
        }
    }

    private static void line(double[] a, double[] b) {
        Gizmos.line(new Vec3(a[0], a[1], a[2]), new Vec3(b[0], b[1], b[2]), 0xFFB388FF, 2f).setAlwaysOnTop();
    }

    private static void strokeLine() {
        BlockPos[] l = BuilderInput.strokeLine();
        if (l != null) {
            Gizmos.line(new Vec3(l[0].x() + 0.5, l[0].y() + 0.5, l[0].z() + 0.5), new Vec3(l[1].x() + 0.5, l[1].y() + 0.5, l[1].z() + 0.5), 0xFFFFEB3B, 3f)
                    .setAlwaysOnTop();
        }
    }

    /** Edges of the outside faces of every block in a box, seen through everything. */
    private static void edges(Box b, int color) {
        Level level = Minecraft.getInstance().level;
        long now = level.getGameTime();
        if (!b.equals(edgesFor) || now - edgesAt > 20) {
            edgesFor = b;
            edgesAt = now;
            edges = collect(level, b);
        }
        for (double[] e : edges) {
            Gizmos.line(new Vec3(e[0], e[1], e[2]), new Vec3(e[3], e[4], e[5]), color, 1.2f).setAlwaysOnTop();
        }
    }

    private static boolean solid(Level level, net.minecraft.core.BlockPos.MutableBlockPos m, int x, int y, int z) {
        return !level.getBlockState(m.set(x, y, z)).isAir();
    }

    private static List<double[]> collect(Level level, Box b) {
        List<double[]> out = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        var m = new net.minecraft.core.BlockPos.MutableBlockPos();
        int[][] dirs = { { 1, 0, 0 }, { -1, 0, 0 }, { 0, 1, 0 }, { 0, -1, 0 }, { 0, 0, 1 }, { 0, 0, -1 } };
        if (b.volume() > 64L * 64 * 64) {
            return out;
        }
        for (BlockPos p : b) {
            if (!solid(level, m, p.x(), p.y(), p.z())) {
                continue;
            }
            for (int[] d : dirs) {
                if (solid(level, m, p.x() + d[0], p.y() + d[1], p.z() + d[2])) {
                    continue;
                }
                // The face's four edges, each once.
                double fx = p.x() + (d[0] > 0 ? 1 : 0), fy = p.y() + (d[1] > 0 ? 1 : 0), fz = p.z() + (d[2] > 0 ? 1 : 0);
                double[][] c;
                if (d[0] != 0) {
                    c = new double[][] { { fx, p.y(), p.z() }, { fx, p.y() + 1, p.z() }, { fx, p.y() + 1, p.z() + 1 }, { fx, p.y(), p.z() + 1 } };
                } else if (d[1] != 0) {
                    c = new double[][] { { p.x(), fy, p.z() }, { p.x() + 1, fy, p.z() }, { p.x() + 1, fy, p.z() + 1 }, { p.x(), fy, p.z() + 1 } };
                } else {
                    c = new double[][] { { p.x(), p.y(), fz }, { p.x() + 1, p.y(), fz }, { p.x() + 1, p.y() + 1, fz }, { p.x(), p.y() + 1, fz } };
                }
                for (int i = 0; i < 4; i++) {
                    double[] a = c[i], e = c[(i + 1) % 4];
                    long key = key(a) * 31 + key(e) + key(e) * 31 + key(a);
                    if (seen.add(key)) {
                        out.add(new double[] { a[0], a[1], a[2], e[0], e[1], e[2] });
                        if (out.size() >= MAX_EDGES) {
                            return out;
                        }
                    }
                }
            }
        }
        return out;
    }

    private static long key(double[] p) {
        return ((long) (p[0] * 2) * 73856093L) ^ ((long) (p[1] * 2) * 19349663L) ^ ((long) (p[2] * 2) * 83492791L);
    }
}
