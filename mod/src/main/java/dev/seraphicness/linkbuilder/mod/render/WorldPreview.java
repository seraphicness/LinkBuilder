package dev.seraphicness.linkbuilder.mod.render;

import dev.seraphicness.linkbuilder.mod.Lang;
import dev.seraphicness.linkbuilder.common.math.BlockPos;
import dev.seraphicness.linkbuilder.common.math.Box;
import dev.seraphicness.linkbuilder.common.path.PathRasterizer;
import dev.seraphicness.linkbuilder.common.path.PathSpec;
import dev.seraphicness.linkbuilder.common.shape.PointShapes;
import dev.seraphicness.linkbuilder.common.shape.ShapeGenerator;
import dev.seraphicness.linkbuilder.common.shape.ShapeSpec;
import dev.seraphicness.linkbuilder.common.shape.ShapeType;
import dev.seraphicness.linkbuilder.common.terrain.TerrainSpec;
import dev.seraphicness.linkbuilder.common.voxel.VoxelSet;
import dev.seraphicness.linkbuilder.mod.input.Placement;
import dev.seraphicness.linkbuilder.mod.input.Capabilities;
import dev.seraphicness.linkbuilder.mod.input.BuilderTools;
import dev.seraphicness.linkbuilder.mod.input.BuilderInput;
import dev.seraphicness.linkbuilder.mod.input.Stamps;
import dev.seraphicness.linkbuilder.mod.input.Annotations;
import dev.seraphicness.linkbuilder.mod.input.Pointer;
import dev.seraphicness.linkbuilder.mod.input.CameraControl;
import dev.seraphicness.linkbuilder.mod.input.Gizmo;
import dev.seraphicness.linkbuilder.mod.input.Handles;
import dev.seraphicness.linkbuilder.mod.input.Targeting;
import dev.seraphicness.linkbuilder.mod.state.Symmetry;
import dev.seraphicness.linkbuilder.mod.state.Tool;
import dev.seraphicness.linkbuilder.mod.state.ClientState;
import dev.seraphicness.linkbuilder.mod.state.Prefs;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.gizmos.GizmoStyle;
import net.minecraft.tags.BlockTags;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.gizmos.TextGizmo;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Draws the selection, tool previews, ruler, annotations, visualisers and the reference
 * image through vanilla's gizmo pipeline.
 *
 * <p>Edits are shown with their real blocks by {@link Ghosts}: the server works them out without applying them.
 * Until its answer is there, the outline of the same generators from {@code common} is drawn.
 */
public final class WorldPreview {

    /** Above this many voxels only the bounding box is drawn. */
    private static final int MAX_VOXELS = 2500;

    private static final GizmoStyle POS1 = GizmoStyle.strokeAndFill(0xFFFF5252, 2f, 0x40FF5252);
    private static final GizmoStyle POS2 = GizmoStyle.strokeAndFill(0xFF448AFF, 2f, 0x40448AFF);
    private static final GizmoStyle FLOATING = GizmoStyle.stroke(0xFFB388FF, 2f);
    private static final GizmoStyle POINT = GizmoStyle.strokeAndFill(0xFFFFFFFF, 2f, 0x60FFFFFF);
    private static final GizmoStyle LASSO = GizmoStyle.strokeAndFill(0xFFFF80AB, 2f, 0x60FF80AB);
    private static final GizmoStyle TARGET = GizmoStyle.stroke(0xFFFFFFFF, 2f);
    private static final GizmoStyle BRUSH = GizmoStyle.strokeAndFill(0xFF40C4FF, 1.5f, 0x1840C4FF);

    private static final int BRUSH_MAX = 800;

    private final Visualizers visualizers = new Visualizers();

    /** Voxels and the ones visible from outside; {@code surface} is null when there are too many to draw. */
    private record Mesh(VoxelSet set, List<int[]> surface) {
        static Mesh of(VoxelSet set, int max) {
            List<int[]> surface = new ArrayList<>();
            set.forEach((x, y, z) -> {
                if (surface.size() <= max && set.isSurface(x, y, z)) {
                    surface.add(new int[] { x, y, z });
                }
            });
            return new Mesh(set, surface.size() > max ? null : surface);
        }
    }

    private final Async<Mesh> shape = new Async<>(), brush = new Async<>(), path = new Async<>(), points = new Async<>(),
            selection = new Async<>(), history = new Async<>();

    /** Columns; above this only the result shows the landscape. */
    private static final long MAX_LAND = 1L << 20;

    public void register() {
        LevelRenderEvents.BEFORE_GIZMOS.register(context -> draw());
    }

    private static GizmoStyle selectionStyle() {
        int c = Prefs.get().theme.selection;
        return GizmoStyle.strokeAndFill(c, 2.5f, (c & 0x00FFFFFF) | 0x18000000);
    }

    private static GizmoStyle previewStyle() {
        int c = Prefs.get().theme.preview;
        return GizmoStyle.strokeAndFill(c, 1.5f, (c & 0x00FFFFFF) | 0x22000000);
    }

    private void draw() {
        ClientState s = ClientState.get();
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) {
            return;
        }
        if (s.showAnnotations) {
            annotations(s, mc);
        }
        ReferenceImage.draw(s);
        visualizers.draw(s, mc);
        Box sel = s.selection();
        if (sel != null && s.showSelection && (s.builderMode || BuilderTools.active())) {
            if (s.selectionCells != null) {
                drawSelectionCells(s.selectionCells);
            } else {
                Gizmos.cuboid(aabb(sel), selectionStyle());
            }
        }
        if (s.showRuler) {
            ruler(s);
        }
        historyPreview(s);
        if (CameraControl.mode() == CameraControl.Mode.ORBIT) {
            Vec3 p = CameraControl.pivot();
            Gizmos.cuboid(new AABB(p.x - 0.15, p.y - 0.15, p.z - 0.15, p.x + 0.15, p.y + 0.15, p.z + 0.15),
                    GizmoStyle.strokeAndFill(0xFFFFFFFF, 1.5f, 0x80FFFFFF));
        }
        symmetryPlanes(s, mc);
        if (s.showMarkers) {
            markers(s, mc);
        }
        Placement floating = Placement.get();
        if (floating != null) {
            floating.show(s);
            if (floating.ready()) {
                Gizmos.cuboid(aabb(floating.box()).inflate(0.02), FLOATING);
            }
        }
        if (!s.builderMode) {
            if (Handles.enabled()) {
                if (s.showDisplays) {
                    displays(s);
                }
                Gizmo.render(s);
            }
            playing(s);
            return;
        }
        terrain(s, mc);
        if (s.showDisplays) {
            displays(s);
        }
        StudioRender.render(s);
        Gizmo.render(s);
        if (floating != null) {
            return;
        }
        prepared(s);
        if (s.pos1 != null && s.selectionCells == null) {
            Gizmos.cuboid(aabb(new Box(s.pos1, s.pos1)).inflate(0.02), POS1);
        }
        if (s.pos2 != null && s.selectionCells == null) {
            Gizmos.cuboid(aabb(new Box(s.pos2, s.pos2)).inflate(0.02), POS2);
        }
        Targeting.Target t = Targeting.current(1f);
        if (t == null || !Pointer.ready()) {
            return;
        }
        switch (s.tool) {
            case SELECT -> {
                Gizmos.cuboid(aabb(new Box(t.hit(), t.hit())).inflate(0.01), TARGET);
                if (!s.plainBox()) {
                    shapePoints(s, t.hit());
                }
            }
            case QUICK -> quick(s, t);
            case EXTRUDE -> {
                if (!t.angel()) {
                    Gizmos.cuboid(aabb(new Box(t.hit(), t.hit())).inflate(0.01), TARGET);
                    Ghosts.show("extrude_face", BuilderInput.extrudeArgs(s, t, mc.hasShiftDown()));
                }
            }
            case SLOPE, GRADIENT -> line(s, t);
            case MAGIC_SELECT, INSPECT, ANNOTATE, RULER, MODIFY -> Gizmos.cuboid(aabb(new Box(t.hit(), t.hit())).inflate(0.01), TARGET);
            case PLACE -> {
                BlockPos at = s.replaceMode && !t.angel() ? t.hit() : t.placeAt();
                for (Symmetry.Copy c : Symmetry.copies(s, at)) {
                    Gizmos.cuboid(aabb(new Box(c.pos(), c.pos())).inflate(0.01), TARGET);
                }
                var one = BuilderInput.placeArgs(s, at);
                if (one != null) {
                    Ghosts.show("place_block", one);
                }
            }
            case TEXT -> {
                if (!s.text.isBlank()) {
                    Ghosts.show("text", s.seeded(BuilderInput.textArgs(s, t.placeAt())));
                }
                Gizmos.cuboid(aabb(new Box(t.placeAt(), t.placeAt())).inflate(0.01), TARGET);
            }
            case FURNITURE, FLUID, MARKER -> Gizmos.cuboid(aabb(new Box(t.placeAt(), t.placeAt())).inflate(0.01), previewStyle());
            case DISPLAY -> {
                if (s.selectedDisplay.isEmpty()) {
                    Gizmos.cuboid(aabb(new Box(t.placeAt(), t.placeAt())).inflate(0.01), previewStyle());
                }
            }
            case SHAPE -> {
                List<Symmetry.Copy> copies = Symmetry.copies(s, t.placeAt());
                Mesh mesh = shape(s);
                if (mesh == null) {
                    return;
                }
                Ghosts.show("shape", s.seeded(BuilderInput.shapeArgs(s, t.placeAt())));
                outline(mesh, BuilderInput.shapeCentre(s, t.placeAt()));
                for (int i = 1; i < copies.size(); i++) {
                    BlockPos c = copies.get(i).pos();
                    var tf = copies.get(i).transform();
                    Box b = mesh.set.bounds();
                    Gizmos.cuboid(aabb(Box.of(tf.apply(b.min()), tf.apply(b.max())).offset(c.x(), c.y(), c.z())),
                            GizmoStyle.stroke(Prefs.get().theme.preview, 1.5f));
                }
            }
            case BRUSH -> {
                if (!t.angel()) {
                    Mesh b = brush(s);
                    var a = BuilderInput.brushPreview(s, t.hit());
                    if (a != null) {
                        Ghosts.show(s.brushAction, a);
                    }
                    for (Symmetry.Copy c : Symmetry.copies(s, t.hit())) {
                        brushAt(s, b, c.pos(), a != null && c.isIdentity());
                    }
                }
            }
            case PASTE -> {
                if (!Stamps.kinds().isEmpty()) {
                    return;
                }
                if (s.clipboard != null && !t.angel()) {
                    Ghosts.show("paste_stamp", s.seeded(BuilderInput.stampArgs(s, t.placeAt())));
                }
                Gizmos.cuboid(aabb(new Box(t.placeAt(), t.placeAt())).inflate(0.01), TARGET);
            }
            case PATH, POINTS -> {
                BlockPos at = t.placeAt();
                Gizmos.cuboid(aabb(new Box(at, at)).inflate(0.01), TARGET);
                List<double[]> pts = Gizmo.points(s);
                if (!pts.isEmpty() && !Gizmo.dragging()) {
                    double[] from = pts.get(s.node >= 0 && s.node < pts.size() ? s.node : pts.size() - 1);
                    Gizmos.line(new Vec3(from[0], from[1], from[2]), new Vec3(at.x() + 0.5, at.y() + 0.5, at.z() + 0.5), 0x80FFFFFF, 1.5f);
                }
            }
            default -> {
                // GIZMO: handles drawn by Gizmo.render
            }
        }
    }

    /** While playing: what the builder tool or the next click would do. */
    private static void playing(ClientState s) {
        if (BuilderTools.active()) {
            BuilderTools.show(s);
            Box b = Placement.get() != null && Placement.get().ready() ? Placement.get().box() : s.selection();
            if (b != null && BuilderTools.kind() != BuilderTools.Kind.SYMMETRY && BuilderTools.kind() != BuilderTools.Kind.EXTRUDE) {
                var d = BuilderTools.direction();
                Vec3 c = new Vec3((b.min().x() + b.max().x() + 1) / 2.0, (b.min().y() + b.max().y() + 1) / 2.0, (b.min().z() + b.max().z() + 1) / 2.0);
                Vec3 side = c.add(d.dx * b.sizeX() / 2.0, d.dy * b.sizeY() / 2.0, d.dz * b.sizeZ() / 2.0);
                Gizmos.arrow(side, side.add(d.dx * 1.5, d.dy * 1.5, d.dz * 1.5), 0xFFFFEB3B, 3f);
            }
        }
        Targeting.Target t = BuilderTools.active() ? Targeting.current(1f) : Capabilities.target();
        if (t != null && (BuilderTools.active() ? !t.angel() : !Capabilities.near(t))) {
            // Beyond the game's own reach there is no outline from the game.
            Gizmos.cuboid(aabb(new Box(t.hit(), t.hit())).inflate(0.005), GizmoStyle.stroke(0x90000000, 2f));
        }
        if (s.symNode) {
            Vec3 n = new Vec3(s.symX, s.symY, s.symZ);
            Gizmos.cuboid(new AABB(n, n).inflate(0.12), POINT).setAlwaysOnTop();
        }
    }

    /** What Enter would finish: it stays visible while the mouse is on the panels. */
    private void prepared(ClientState s) {
        if (s.tool == Tool.PASTE && Stamps.args(s) != null) {
            Ghosts.show("stamp_place", s.seeded(Stamps.args(s)));
        }
        switch (s.tool) {
            case PATH -> {
                if (s.pathPoints.size() >= 2) {
                    Ghosts.show("path", s.seeded(BuilderInput.pathArgs(s)));
                    if (!Ghosts.ready()) {
                        drawVoxels(path(s, s.pathPoints), BlockPos.ZERO);
                    }
                }
            }
            case POINTS -> {
                if (!s.controlPoints.isEmpty()) {
                    Ghosts.show("point_shape", s.seeded(BuilderInput.pointArgs(s)));
                    if (!Ghosts.ready()) {
                        drawVoxels(pointShape(s), BlockPos.ZERO);
                    }
                }
            }
            case MODIFY -> {
                var a = BuilderInput.modifyArgs(s);
                if (a != null) {
                    Ghosts.show("modify_" + s.modifyMode, a);
                }
            }
            default -> {
            }
        }
    }

    /** Both ends of a slope or gradient with height, angle and length. */
    private void line(ClientState s, Targeting.Target t) {
        if (t.angel()) {
            return;
        }
        var args = s.lineA == null ? null : BuilderInput.brushPreview(s, t.hit());
        if (args != null) {
            Ghosts.show(s.tool == Tool.SLOPE ? "height_slope" : "gradient", args);
        }
        brushAt(s, brush(s), t.hit(), args != null);
        if (s.lineA == null) {
            return;
        }
        Vec3 a = new Vec3(s.lineA[0], s.lineA[1] + 0.5, s.lineA[2]);
        Vec3 b = s.lineB == null ? new Vec3(t.hit().x() + 0.5, t.hit().y() + 0.5, t.hit().z() + 0.5) : new Vec3(s.lineB[0], s.lineB[1] + 0.5, s.lineB[2]);
        Gizmos.line(a, b, 0xFFFFEB3B, 3f).setAlwaysOnTop();
        Vec3 foot = new Vec3(b.x, a.y, b.z);
        if (s.tool == dev.seraphicness.linkbuilder.mod.state.Tool.SLOPE) {
            Gizmos.line(a, foot, 0xFFFFFFFF, 1.5f).setAlwaysOnTop();
            Gizmos.line(foot, b, 0xFFFFFFFF, 1.5f).setAlwaysOnTop();
        }
        double flat = Math.hypot(b.x - a.x, b.z - a.z);
        Gizmos.billboardText(String.format("%.1f   ↕ %.0f   ∠ %.1f°", a.distanceTo(b), b.y - a.y, Math.toDegrees(Math.atan2(b.y - a.y, flat))),
                a.add(b).scale(0.5).add(0, 0.8, 0), TextGizmo.Style.forColorAndCentered(0xFFFFEB3B));
    }

    /** The cells the brush reaches, or only a ring around them when the blocks it makes are shown. */
    private static void brushAt(ClientState s, Mesh mesh, BlockPos at, boolean blocks) {
        if (!blocks || !Ghosts.ready() && !Ghosts.holding() && Ghosts.layer().count() == 0) {
            drawVoxels(mesh, at, BRUSH);
            return;
        }
        double r = s.brushRadius + 0.5;
        Vec3 c = new Vec3(at.x() + 0.5, at.y() + 0.5, at.z() + 0.5);
        for (int axis = 0; axis < 3; axis++) {
            Vec3 last = null;
            for (int k = 0; k <= 48; k++) {
                double u = Math.cos(k * Math.PI / 24) * r, v = Math.sin(k * Math.PI / 24) * r;
                Vec3 p = c.add(axis == 0 ? 0 : u, axis == 1 ? 0 : axis == 0 ? u : v, axis == 2 ? 0 : v);
                if (last != null) {
                    Gizmos.line(last, p, 0xFF40C4FF, 1.5f);
                }
                last = p;
            }
        }
    }

    /** Only the box around it once the real blocks are shown. */
    private static void outline(Mesh mesh, BlockPos at) {
        if (!Ghosts.ready()) {
            drawVoxels(mesh, at);
        } else if (!mesh.set.isEmpty()) {
            Gizmos.cuboid(aabb(mesh.set.bounds().offset(at.x(), at.y(), at.z())).inflate(0.02), GizmoStyle.stroke(Prefs.get().theme.preview, 1.5f));
        }
    }

    /** Points of the selection shape so far, and a line to the one a click would add. */
    private static void shapePoints(ClientState s, BlockPos cursor) {
        List<double[]> pts = new ArrayList<>();
        for (Map<String, String> row : s.listing("shape_points")) {
            String[] p = row.getOrDefault("id", "").split(",");
            if (p.length == 3) {
                pts.add(new double[] { Integer.parseInt(p[0]) + 0.5, Integer.parseInt(p[1]) + 0.5, Integer.parseInt(p[2]) + 0.5 });
            }
        }
        points(pts, LASSO);
        if (pts.isEmpty()) {
            return;
        }
        Vec3 at = new Vec3(cursor.x() + 0.5, cursor.y() + 0.5, cursor.z() + 0.5);
        boolean many = s.selType.equals("poly") || s.selType.equals("convex");
        double[] from = many ? pts.getLast() : pts.getFirst();
        Gizmos.line(new Vec3(from[0], from[1], from[2]), at, 0xFFFF80AB, 2f).setAlwaysOnTop();
    }

    /** What the quick tool would touch. */
    private static void quick(ClientState s, Targeting.Target t) {
        if (t.angel()) {
            return;
        }
        BlockPos p = t.hit();
        Gizmos.cuboid(aabb(new Box(p, p)).inflate(0.01), TARGET);
        var d = BuilderInput.side(t);
        Box b = switch (s.quickKind) {
            case "stacker" -> s.quickRange < 1 ? null : new Box(t.placeAt(), p.offset(d.dx * s.quickRange, d.dy * s.quickRange, d.dz * s.quickRange));
            case "pick" -> s.quickPick.equals("area") ? new Box(p, p).expand(s.quickRange, s.quickRange, s.quickRange) : null;
            case "build", "tree", "feature", "structure" -> new Box(t.placeAt(), t.placeAt());
            default -> null;
        };
        if (b != null) {
            Gizmos.cuboid(aabb(b).inflate(0.01), GizmoStyle.stroke(Prefs.get().theme.preview, 1.5f));
        }
        switch (s.quickKind) {
            case "floodfill" -> Ghosts.show("floodfill", s.seeded(BuilderInput.floodArgs(s, t.placeAt())));
            case "repl", "stacker", "build", "tree", "deltree" -> Ghosts.show("tool", s.seeded(BuilderInput.quickArgs(s, t, false)));
            case "feature", "structure" -> {
                String id = s.quickKind.equals("feature") ? s.featureId : s.structureId;
                if (!id.isEmpty()) {
                    Ghosts.show(s.quickKind + "_place", s.seeded(dev.seraphicness.linkbuilder.common.action.ActionArgs.create()).pos(p).put("id", id));
                }
            }
            default -> {
                // the others do not change blocks, or change what the next click does
            }
        }
    }

    /** Vertical planes / axis of the active symmetry around the player. */
    private static void symmetryPlanes(ClientState s, Minecraft mc) {
        if (s.symmetry.equals("none")) {
            return;
        }
        double y0 = mc.player.getY() - 8, y1 = mc.player.getY() + 12, r = 24;
        int col = 0xFFE040FB;
        boolean turned = s.symmetry.contains("rot4");
        if (s.symmetry.contains("y")) {
            Gizmos.rect(new Vec3(s.symX - r, s.symY, s.symZ - r), new Vec3(s.symX + r, s.symY, s.symZ - r), new Vec3(s.symX + r, s.symY, s.symZ + r),
                    new Vec3(s.symX - r, s.symY, s.symZ + r), GizmoStyle.strokeAndFill(col, 1.5f, (col & 0x00FFFFFF) | 0x18000000));
        }
        if (s.symmetry.contains("x") || turned && s.symmetry.contains("z")) {
            plane(new Vec3(s.symX, y0, s.symZ - r), new Vec3(s.symX, y1, s.symZ + r), col);
        }
        if (s.symmetry.contains("z") || turned && s.symmetry.contains("x")) {
            plane(new Vec3(s.symX - r, y0, s.symZ), new Vec3(s.symX + r, y1, s.symZ), col);
        }
        // Symmetry axis (all modes).
        Gizmos.line(new Vec3(s.symX, y0, s.symZ), new Vec3(s.symX, y1, s.symZ), col, 3f);
    }

    private static void plane(Vec3 a, Vec3 b, int col) {
        Vec3 a2 = new Vec3(a.x, b.y, a.z), b2 = new Vec3(b.x, a.y, b.z);
        Gizmos.rect(a, b2, b, a2, GizmoStyle.strokeAndFill(col, 1.5f, (col & 0x00FFFFFF) | 0x18000000));
    }

    private static void markers(ClientState s, Minecraft mc) {
        Vec3 eye = mc.player.getEyePosition();
        for (Map<String, String> row : s.listing("markers")) {
            try {
                String[] p = row.get("pos").split(",");
                Vec3 v = new Vec3(Double.parseDouble(p[0]), Double.parseDouble(p[1]), Double.parseDouble(p[2]));
                if (eye.distanceToSqr(v) > 128 * 128) {
                    continue;
                }
                Gizmos.cuboid(new AABB(v.x - 0.25, v.y, v.z - 0.25, v.x + 0.25, v.y + 0.5, v.z + 0.25),
                        row.get("uuid").equals(s.selectedMarker) || Handles.over(row.get("uuid")) ? GizmoStyle.strokeAndFill(0xFFFFEB3B, 3f, 0x80FFEB3B)
                                : GizmoStyle.strokeAndFill(0xFFFFAB40, 2f, 0x60FFAB40));
                String data = row.getOrDefault("data", "");
                Gizmos.billboardText(row.get("name") + (data.isEmpty() ? "" : " §7" + (data.length() > 24 ? data.substring(0, 24) + "…" : data)),
                        v.add(0, 0.9, 0), TextGizmo.Style.forColorAndCentered(0xFFFFAB40));
            } catch (RuntimeException ignored) {
                // malformed row
            }
        }
    }

    private static void displays(ClientState s) {
        if (s.builderMode && s.tool != Tool.DISPLAY) {
            return;
        }
        for (Map<String, String> row : s.listing("displays")) {
            try {
                String[] p = row.get("pos").split(",");
                Vec3 v = new Vec3(Double.parseDouble(p[0]), Double.parseDouble(p[1]), Double.parseDouble(p[2]));
                boolean sel = row.get("uuid").equals(s.selectedDisplay);
                double r = sel || Handles.over(row.get("uuid")) ? 0.2 : 0.12;
                Gizmos.cuboid(new AABB(v.x - r, v.y - r, v.z - r, v.x + r, v.y + r, v.z + r),
                        GizmoStyle.strokeAndFill(sel ? 0xFFFFEB3B : 0xFFB0BEC5, 1.5f, sel ? 0x80FFEB3B : 0x40B0BEC5));
            } catch (RuntimeException ignored) {
                // malformed row
            }
        }
    }

    /** Red outline of what the chosen undo would change. */
    private void historyPreview(ClientState s) {
        if (s.historyPreviewBox == null) {
            return;
        }
        GizmoStyle st = GizmoStyle.strokeAndFill(0xFFFF5252, 1.5f, 0x30FF5252);
        VoxelSet v = s.historyPreview;
        Mesh mesh = v == null ? null : history.get(v, () -> Mesh.of(v, MAX_VOXELS));
        if (mesh == null || mesh.set != v || mesh.surface == null) {
            Gizmos.cuboid(aabb(s.historyPreviewBox), st);
        } else {
            for (int[] c : mesh.surface) {
                Gizmos.cuboid(new AABB(c[0], c[1], c[2], c[0] + 1, c[1] + 1, c[2] + 1), st);
            }
        }
        Box b = s.historyPreviewBox;
        Gizmos.billboardText(Lang.t("hud.undo_would_change", s.historyPreviewText),
                new Vec3((b.min().x() + b.max().x() + 1) / 2.0, b.max().y() + 1.6, (b.min().z() + b.max().z() + 1) / 2.0),
                TextGizmo.Style.forColorAndCentered(0xFFFF5252));
    }

    private static void points(List<double[]> pts, GizmoStyle style) {
        for (double[] p : pts) {
            Gizmos.cuboid(new AABB(p[0] - 0.3, p[1] - 0.3, p[2] - 0.3, p[0] + 0.3, p[1] + 0.3, p[2] + 0.3), style);
        }
    }

    private void drawSelectionCells(VoxelSet cells) {
        Mesh mesh = selection.get(cells, () -> Mesh.of(cells, MAX_VOXELS * 2));
        if (mesh == null || mesh.surface == null) {
            Gizmos.cuboid(aabb(cells.bounds()), GizmoStyle.stroke(Prefs.get().theme.selection, 2f));
            return;
        }
        GizmoStyle st = selectionStyle();
        for (int[] v : mesh.surface) {
            Gizmos.cuboid(new AABB(v[0], v[1], v[2], v[0] + 1, v[1] + 1, v[2] + 1), st);
        }
    }

    private static void ruler(ClientState s) {
        List<double[]> pts = s.ruler;
        if (pts.size() == 1 && s.tool != dev.seraphicness.linkbuilder.mod.state.Tool.RULER) {
            points(pts, POINT);
        }
        double total = 0;
        for (int i = 1; i < pts.size(); i++) {
            Vec3 a = new Vec3(pts.get(i - 1)[0], pts.get(i - 1)[1], pts.get(i - 1)[2]), b = new Vec3(pts.get(i)[0], pts.get(i)[1], pts.get(i)[2]);
            total += a.distanceTo(b);
            Gizmos.line(a, b, 0xFFFFFF00, 3f).setAlwaysOnTop();
            Gizmos.billboardText(String.format("%.2f  (%.0f, %.0f, %.0f)", a.distanceTo(b), Math.abs(b.x - a.x) + 1, Math.abs(b.y - a.y) + 1, Math.abs(b.z - a.z) + 1),
                    a.add(b).scale(0.5).add(0, 0.6, 0), TextGizmo.Style.forColorAndCentered(0xFFFFFF00));
            if (s.rulerCircle) {
                double rad = Math.hypot(b.x - a.x, b.z - a.z);
                Vec3 last = null;
                for (int k = 0; k <= 64; k++) {
                    Vec3 p = new Vec3(a.x + Math.cos(k * Math.PI / 32) * rad, a.y, a.z + Math.sin(k * Math.PI / 32) * rad);
                    if (last != null) {
                        Gizmos.line(last, p, 0xFFFFFF00, 2f);
                    }
                    last = p;
                }
            }
        }
        if (pts.size() > 2) {
            double[] e = pts.getLast();
            Gizmos.billboardText(String.format("Σ %.2f", total), new Vec3(e[0], e[1] + 1.2, e[2]), TextGizmo.Style.forColorAndCentered(0xFFFFFFFF));
        }
    }

    private static void annotations(ClientState s, Minecraft mc) {
        Vec3 eye = Targeting.eye(1f);
        for (Map<String, String> row : s.listing("annotations")) {
            try {
                Vec3 at = Annotations.at(row);
                if (eye.distanceToSqr(at) > 192 * 192) {
                    continue;
                }
                int color = Annotations.color(row);
                double width = Double.parseDouble(row.getOrDefault("width", "1"));
                switch (row.getOrDefault("kind", "text")) {
                    case "line", "outline" -> {
                        List<double[]> pts = parsed(row.get("points"));
                        if (pts.isEmpty()) {
                            continue;
                        }
                        // The position is the block of the first point until somebody moves it.
                        double[] f = pts.getFirst();
                        double dx = at.x - Math.floor(f[0]), dy = at.y - Math.floor(f[1]), dz = at.z - Math.floor(f[2]);
                        if (row.get("kind").equals("line")) {
                            for (int i = 1; i < pts.size(); i++) {
                                double[] a = pts.get(i - 1), b = pts.get(i);
                                Gizmos.line(new Vec3(a[0] + dx, a[1] + dy, a[2] + dz), new Vec3(b[0] + dx, b[1] + dy, b[2] + dz), color, (float) width);
                            }
                        } else {
                            GizmoStyle style = GizmoStyle.strokeAndFill(color, 1.5f, (color & 0xFFFFFF) | 0x40000000);
                            for (double[] p : pts) {
                                double x = Math.floor(p[0] + dx), y = Math.floor(p[1] + dy), z = Math.floor(p[2] + dz);
                                Gizmos.cuboid(new AABB(x, y, z, x + 1, y + 1, z + 1).inflate(0.005), style);
                            }
                        }
                    }
                    case "image" -> {
                        boolean own = mc.player.getGameProfile().name().equals(row.get("author"));
                        double yaw = Double.parseDouble(row.getOrDefault("yaw", "0"));
                        Vec3 half = new Vec3(-Math.cos(Math.toRadians(yaw)), 0, -Math.sin(Math.toRadians(yaw))).scale(width / 2);
                        ReferenceImage.draw(WebImages.get(row.get("text"), own || Prefs.get().theme.webImages), at.subtract(half), width, yaw, true, 1);
                    }
                    default -> {
                        String turn = row.getOrDefault("billboard", "center");
                        boolean shadow = Boolean.parseBoolean(row.get("shadow"));
                        if (turn.equals("center") && !shadow) {
                            Gizmos.billboardText(row.get("text"), at, TextGizmo.Style.forColorAndCentered(color).withScale(TextGizmo.Style.DEFAULT_SCALE * (float) width));
                            continue;
                        }
                        var cam = mc.gameRenderer.mainCamera();
                        boolean fixedYaw = turn.equals("fixed") || turn.equals("horizontal"), fixedPitch = turn.equals("fixed") || turn.equals("vertical");
                        WorldText.draw(row.get("text"), at, fixedYaw ? Float.parseFloat(row.getOrDefault("yaw", "0")) : cam.yRot(),
                                fixedPitch ? Float.parseFloat(row.getOrDefault("pitch", "0")) : cam.xRot(), 0.4 * width, color, shadow);
                    }
                }
            } catch (RuntimeException ignored) {
                // malformed row
            }
        }
        if (s.tool == Tool.ANNOTATE && s.builderMode) {
            int color = Annotations.color(Map.of("color", dev.seraphicness.linkbuilder.mod.state.Options.raw("annotation.color", "#FFFF55")));
            List<double[]> l = Annotations.line();
            for (int i = 1; i < l.size(); i++) {
                Gizmos.line(new Vec3(l.get(i - 1)[0], l.get(i - 1)[1], l.get(i - 1)[2]), new Vec3(l.get(i)[0], l.get(i)[1], l.get(i)[2]), color, 3f);
            }
            for (BlockPos p : Annotations.blocks()) {
                Gizmos.cuboid(aabb(new Box(p, p)).inflate(0.005), GizmoStyle.strokeAndFill(color, 1.5f, (color & 0xFFFFFF) | 0x40000000));
            }
            for (BlockPos p : Annotations.corners()) {
                Gizmos.cuboid(aabb(new Box(p, p)).inflate(0.02), GizmoStyle.stroke(0xFFFFFFFF, 2f));
            }
        }
    }

    /** Points of annotations by their text: they are drawn every frame. */
    private static final Map<String, List<double[]>> PARSED = new java.util.HashMap<>();

    private static List<double[]> parsed(String text) {
        if (PARSED.size() > 2000) {
            PARSED.clear();
        }
        return text == null ? List.of() : PARSED.computeIfAbsent(text, k -> {
            List<double[]> out = new ArrayList<>();
            for (String p : k.split(";")) {
                String[] v = p.split(",");
                out.add(new double[] { Double.parseDouble(v[0]), Double.parseDouble(v[1]), Double.parseDouble(v[2]) });
            }
            return out;
        });
    }

    private Mesh shape(ClientState s) {
        ShapeSpec spec = new ShapeSpec(s.shapeType, s.rx, s.ry, s.rz, s.param, s.thickness, s.yaw, s.pitch, s.roll);
        int melt = (int) Double.parseDouble(dev.seraphicness.linkbuilder.mod.state.Options.raw("shape.melt", "0"));
        return shape.get(List.of(spec, melt), () -> Mesh.of(ShapeGenerator.generate(spec, melt), MAX_VOXELS));
    }

    private Mesh brush(ClientState s) {
        ShapeType type;
        try {
            type = ShapeType.byId(s.brushShape);
        } catch (IllegalArgumentException e) {
            type = ShapeType.SPHERE;
        }
        ShapeSpec spec = new ShapeSpec(type, s.brushRadius, s.brushRadius, s.brushRadius, 0, 0, 0, 0, 0);
        return brush.get(spec, () -> Mesh.of(ShapeGenerator.generate(spec), BRUSH_MAX));
    }

    /** New ground heights as a grid, every {@code step} blocks. */
    private record Land(int x, int z, int step, int cols, int rows, double[] heights) {
    }

    private final Async<double[]> ground = new Async<>();
    private final Async<double[]> landShape = new Async<>();
    private Object terrainKey;
    private Land terrainLand;
    /** The last landscape drawn, full size, for the mouse: area, new heights, heights over the base (with strokes). */
    private static volatile Terrain shown;

    private record Terrain(Box box, double[] next, double[] shape) {
        double at(double[] a, int x, int z) {
            return a[x - box.min().x() + (z - box.min().z()) * box.sizeX()];
        }
    }

    /** The landscape the terrain panel would build on the selection. */
    private void terrain(ClientState s, Minecraft mc) {
        Box b = s.selection();
        if (!s.terrainPreview || s.terrainSpec == null || b == null || !Pointer.inEditor() || (long) b.sizeX() * b.sizeZ() > MAX_LAND || b.sizeX() < 4 || b.sizeZ() < 4) {
            shown = null;
            return;
        }
        TerrainSpec spec = s.terrainSpec;
        String mode = s.terrainMode;
        var level = mc.level;
        int w = b.sizeX(), d = b.sizeZ();
        // The ground is read again now and then, so the preview follows edits.
        double[] g = ground.get(List.of(b, System.currentTimeMillis() / 3000), () -> ground(level, b));
        double[] raw = landShape.get(List.of(spec, w, d), () -> spec.shape(w, d));
        if (g == null || raw == null || g.length != w * d || raw.length != w * d) {
            return;
        }
        // Strokes come many times a second: only the cheap part is done again.
        List<Object> key = List.of(System.identityHashCode(g), System.identityHashCode(raw), s.terrainEdits, mode, b);
        if (!key.equals(terrainKey)) {
            terrainKey = key;
            double[] edited = raw.clone();
            s.terrainEdits.apply(edited, w, d);
            double[] next = spec.blend(g, edited, w, d, mode);
            shown = new Terrain(b, next, edited);
            terrainLand = land(b, next);
        }
        Land l = terrainLand;
        int line = Prefs.get().theme.preview | 0xFF000000;
        for (int k = 0; k < l.rows; k++) {
            for (int i = 0; i < l.cols; i++) {
                Vec3 p = at(l, i, k);
                if (i + 1 < l.cols) {
                    Gizmos.line(p, at(l, i + 1, k), line, 1.5f);
                }
                if (k + 1 < l.rows) {
                    Gizmos.line(p, at(l, i, k + 1), line, 1.5f);
                }
            }
        }
        double[] hit = s.terrainSculpt ? terrainHit(Targeting.eye(1f), Targeting.dir(1f)) : null;
        if (hit != null) {
            Terrain t = shown;
            double r = s.terrainSculptRadius;
            Vec3 prev = null;
            for (int k = 0; k <= 48; k++) {
                double a = k * Math.PI * 2 / 48, x = hit[0] + Math.cos(a) * r, z = hit[1] + Math.sin(a) * r;
                int bx = Math.clamp((int) Math.floor(x), b.min().x(), b.max().x()), bz = Math.clamp((int) Math.floor(z), b.min().z(), b.max().z());
                Vec3 p = new Vec3(x, Math.round(t.at(t.next, bx, bz)) + 1.1, z);
                if (prev != null) {
                    Gizmos.line(prev, p, Prefs.get().theme.accent | 0xFF000000, 2.5f);
                }
                prev = p;
            }
        }
    }

    /**
     * Where a ray from the eye meets the previewed landscape.
     *
     * @return world x, world z and the height over the base there, or {@code null}
     */
    public static double[] terrainHit(Vec3 eye, Vec3 dir) {
        Terrain t = shown;
        if (t == null || eye == null || dir == null) {
            return null;
        }
        Box b = t.box;
        for (double k = 0; k < 512; k += 0.25) {
            double x = eye.x + dir.x * k, y = eye.y + dir.y * k, z = eye.z + dir.z * k;
            int bx = (int) Math.floor(x), bz = (int) Math.floor(z);
            if (bx < b.min().x() || bz < b.min().z() || bx > b.max().x() || bz > b.max().z()) {
                continue;
            }
            if (y <= Math.round(t.at(t.next, bx, bz)) + 1) {
                return new double[] { x, z, t.at(t.shape, bx, bz) };
            }
        }
        return null;
    }

    private static Vec3 at(Land l, int i, int k) {
        return new Vec3(l.x + i * l.step + 0.5, l.heights[i + k * l.cols] + 1.05, l.z + k * l.step + 0.5);
    }

    /** Same ground as the server's. */
    private static double[] ground(net.minecraft.world.level.Level level, Box b) {
        int w = b.sizeX(), d = b.sizeZ(), top = Math.min(level.getMaxY(), b.max().y() + 48), bottom = Math.max(level.getMinY(), b.min().y() - 48);
        double[] ground = new double[w * d];
        java.util.stream.IntStream.range(0, d).parallel().forEach(k -> {
            var p = new net.minecraft.core.BlockPos.MutableBlockPos();
            for (int i = 0; i < w; i++) {
                int y = top;
                for (; y >= bottom; y--) {
                    var st = level.getBlockState(p.set(b.min().x() + i, y, b.min().z() + k));
                    if (st.isSolid() && !st.is(BlockTags.LOGS) && !st.is(BlockTags.LEAVES)) {
                        break;
                    }
                }
                ground[i + k * w] = y >= bottom ? y : b.min().y() - 1;
            }
        });
        return ground;
    }

    private static Land land(Box b, double[] next) {
        int w = b.sizeX(), d = b.sizeZ();
        int step = Math.max(1, (Math.max(w, d) + 63) / 64), cols = (w - 1) / step + 1, rows = (d - 1) / step + 1;
        double[] out = new double[cols * rows];
        for (int k = 0; k < rows; k++) {
            for (int i = 0; i < cols; i++) {
                out[i + k * cols] = Math.round(next[i * step + k * step * w]);
            }
        }
        return new Land(b.min().x(), b.min().z(), step, cols, rows, out);
    }

    private static String key(List<double[]> pts, Object... settings) {
        StringBuilder key = new StringBuilder(java.util.Arrays.toString(settings));
        for (double[] p : pts) {
            key.append(';').append(p[0]).append(',').append(p[1]).append(',').append(p[2]);
        }
        return key.toString();
    }

    private static List<double[]> copy(List<double[]> pts) {
        return pts.stream().map(double[]::clone).toList();
    }

    private Mesh path(ClientState s, List<double[]> pts) {
        PathSpec.Easing easing;
        try {
            easing = PathSpec.Easing.byId(s.pathEasing);
        } catch (IllegalArgumentException e) {
            easing = PathSpec.Easing.LINEAR;
        }
        String key = key(pts, s.pathType, s.pathRadius, s.pathRadiusEnd, easing, s.pathLoop, s.pathSag, s.pathInvert);
        PathSpec spec = new PathSpec(s.pathType, copy(pts), s.pathRadius, s.pathLoop, s.pathSag, false, s.pathRadiusEnd, easing, s.pathInvert);
        return path.get(key, () -> Mesh.of(PathRasterizer.rasterize(spec), MAX_VOXELS));
    }

    private Mesh pointShape(ClientState s) {
        if (s.controlPoints.isEmpty()) {
            return null;
        }
        List<double[]> pts = copy(s.controlPoints);
        var kind = s.pointKind;
        var param = s.pointParam;
        int[] rows = s.controlPoints.stream().mapToInt(p -> s.pointRows.getOrDefault(p, 0)).toArray();
        return points.get(key(pts, kind, param, java.util.Arrays.toString(rows)), () -> Mesh.of(java.util.Arrays.stream(rows).anyMatch(r -> r > 0)
                ? dev.seraphicness.linkbuilder.common.shape.Loft.generate(kind, pts, rows, param) : PointShapes.generate(kind, pts, param, 0), MAX_VOXELS));
    }

    private static void drawVoxels(Mesh mesh, BlockPos offset) {
        drawVoxels(mesh, offset, previewStyle());
    }

    /** Surface voxels as small boxes, or the bounding box when there are too many. */
    private static void drawVoxels(Mesh mesh, BlockPos offset, GizmoStyle style) {
        if (mesh == null || mesh.set.isEmpty()) {
            return;
        }
        if (mesh.surface == null) {
            Gizmos.cuboid(aabb(mesh.set.bounds().offset(offset.x(), offset.y(), offset.z())), GizmoStyle.stroke(0xFF69F0AE, 2f));
            return;
        }
        for (int[] v : mesh.surface) {
            int x = v[0] + offset.x(), y = v[1] + offset.y(), z = v[2] + offset.z();
            Gizmos.cuboid(new AABB(x, y, z, x + 1, y + 1, z + 1), style);
        }
    }

    static AABB aabb(Box b) {
        return new AABB(new Vec3(b.min().x(), b.min().y(), b.min().z()),
                new Vec3(b.max().x() + 1, b.max().y() + 1, b.max().z() + 1));
    }
}
