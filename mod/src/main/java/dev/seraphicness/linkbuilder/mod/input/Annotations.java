package dev.seraphicness.linkbuilder.mod.input;

import dev.seraphicness.linkbuilder.common.action.ActionArgs;
import dev.seraphicness.linkbuilder.common.math.BlockPos;
import dev.seraphicness.linkbuilder.common.math.Box;
import dev.seraphicness.linkbuilder.mod.Lang;
import dev.seraphicness.linkbuilder.mod.state.ClientState;
import dev.seraphicness.linkbuilder.mod.state.Options;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** The annotation tool: lines on blocks, outlined blocks, texts and pictures that all users of the mod see. */
public final class Annotations {

    public static final List<String> MODES = List.of("draw", "outline", "text", "image", "move", "erase");
    /** Points per annotation, so that one fits into a packet. Longer ones become several. */
    private static final int MAX_LINE = 600, MAX_BLOCKS = 1000, MAX_BOX = 8000;

    /** What is being drawn: places for lines, blocks for outlines. */
    private static final List<double[]> LINE = new ArrayList<>();
    private static final Set<BlockPos> BLOCKS = new LinkedHashSet<>();
    /** Corners clicked for the modes lines and box. */
    private static final List<BlockPos> CORNERS = new ArrayList<>();
    private static boolean down;
    /** Start of the erasing rectangle on the screen. */
    private static double[] from;
    private static Map<String, String> held;

    private Annotations() {
    }

    public static String mode() {
        return Options.raw("annotation.mode", "text");
    }

    public static String outline() {
        return Options.raw("annotation.outline", "freehand");
    }

    public static List<double[]> line() {
        return LINE;
    }

    public static Set<BlockPos> blocks() {
        return BLOCKS;
    }

    public static List<BlockPos> corners() {
        return CORNERS;
    }

    /** The rectangle drawn to erase (x0, y0, x1, y1 from -1 to 1), or {@code null}. */
    public static double[] rectangle() {
        double[] to = Pointer.screen();
        return from == null ? null : new double[] { Math.min(from[0], to[0]), Math.min(from[1], to[1]), Math.max(from[0], to[0]), Math.max(from[1], to[1]) };
    }

    public static void drop() {
        LINE.clear();
        BLOCKS.clear();
        CORNERS.clear();
        down = false;
        from = null;
        held = null;
    }

    private static ActionArgs style(String kind) {
        return ActionArgs.create().put("kind", kind).put("color", Options.raw("annotation.color", "#FFFF55"));
    }

    static void tick(ClientState s, Minecraft mc) {
        boolean fluids = s.solidFluids;
        s.solidFluids |= Boolean.parseBoolean(Options.raw("annotation.fluids", "false"));
        Targeting.Target t = Targeting.current(1f);
        s.solidFluids = fluids;
        boolean click = false;
        while (Pointer.nextUse(mc)) {
            click = true;
        }
        while (Pointer.nextAttack(mc)) {
            if (t != null && !t.angel()) {
                s.action("annotation_remove", ActionArgs.create().pos(t.hit()));
            }
        }
        boolean hit = t != null && !t.angel();
        down |= click;
        switch (mode()) {
            case "draw" -> {
                if (down && hit) {
                    // A little off the surface, so that the line is not inside the block's face.
                    Vec3 v = t.hitVec().add(new Vec3(t.placeAt().x() - t.hit().x(), t.placeAt().y() - t.hit().y(), t.placeAt().z() - t.hit().z()).scale(0.03));
                    double[] l = LINE.isEmpty() ? null : LINE.getLast();
                    if (l == null || v.distanceToSqr(l[0], l[1], l[2]) > 0.02) {
                        LINE.add(new double[] { round(v.x), round(v.y), round(v.z) });
                    }
                }
                boolean full = LINE.size() >= MAX_LINE;
                if ((full || down && !Pointer.useDown(mc)) && !LINE.isEmpty()) {
                    s.action("annotation_add", style("line").put("width", Options.raw("annotation.line", "3")).put("points", ActionArgs.formatPoints(LINE)));
                    double[] end = LINE.getLast();
                    LINE.clear();
                    if (full) {
                        LINE.add(end);
                    }
                }
            }
            case "outline" -> outline(s, mc, t, hit, click);
            case "text", "image" -> {
                if (click && hit) {
                    add(s, mc, t);
                }
            }
            case "move" -> {
                if (click) {
                    held = nearest(s);
                }
                if (held != null && hit) {
                    held.put("x", Double.toString(round(t.hitVec().x)));
                    held.put("y", Double.toString(round(t.hitVec().y)));
                    held.put("z", Double.toString(round(t.hitVec().z)));
                }
                if (held != null && !Pointer.useDown(mc)) {
                    s.action("annotation_edit", ActionArgs.create().put("id", held.get("id")).put("x", held.get("x")).put("y", held.get("y")).put("z", held.get("z")));
                    held = null;
                }
            }
            default -> {
                if (click) {
                    from = Pointer.screen();
                }
                if (from != null && !Pointer.useDown(mc)) {
                    erase(s);
                    from = null;
                }
            }
        }
        if (!Pointer.useDown(mc)) {
            down = false;
        }
    }

    private static void outline(ClientState s, Minecraft mc, Targeting.Target t, boolean hit, boolean click) {
        switch (outline()) {
            case "freehand" -> {
                if (down && hit) {
                    BLOCKS.add(t.hit());
                }
                if (down && !Pointer.useDown(mc)) {
                    finish(s);
                }
            }
            case "lines" -> {
                if (click && hit) {
                    if (CORNERS.isEmpty()) {
                        BLOCKS.add(t.hit());
                    } else {
                        line(CORNERS.getLast(), t.hit());
                    }
                    CORNERS.add(t.hit());
                }
            }
            default -> {
                if (click && hit) {
                    CORNERS.add(t.hit());
                    if (CORNERS.size() == 2) {
                        box(s, mc, new Box(CORNERS.get(0), CORNERS.get(1)));
                    }
                }
            }
        }
    }

    private static void line(BlockPos a, BlockPos b) {
        int n = Math.max(Math.abs(b.x() - a.x()), Math.max(Math.abs(b.y() - a.y()), Math.abs(b.z() - a.z())));
        for (int i = 1; i <= n; i++) {
            double f = (double) i / n;
            BLOCKS.add(new BlockPos((int) Math.round(a.x() + (b.x() - a.x()) * f), (int) Math.round(a.y() + (b.y() - a.y()) * f), (int) Math.round(a.z() + (b.z() - a.z()) * f)));
        }
    }

    /** The blocks of a box that can be seen from somewhere. */
    private static void box(ClientState s, Minecraft mc, Box b) {
        if (b.volume() <= 2_000_000) {
            for (BlockPos p : b) {
                net.minecraft.core.BlockPos q = new net.minecraft.core.BlockPos(p.x(), p.y(), p.z());
                if (!mc.level.getBlockState(q).isAir()) {
                    for (net.minecraft.core.Direction d : net.minecraft.core.Direction.values()) {
                        if (!mc.level.getBlockState(q.relative(d)).isSolidRender()) {
                            BLOCKS.add(p);
                            break;
                        }
                    }
                }
            }
        }
        if (b.volume() > 2_000_000 || BLOCKS.size() > MAX_BOX) {
            BLOCKS.clear();
            s.notify(Lang.t("annotation.too_many"));
        }
        finish(s);
    }

    /** Sends the outlined blocks. @return whether there were any */
    public static boolean finish(ClientState s) {
        List<BlockPos> all = List.copyOf(BLOCKS);
        for (int i = 0; i < all.size(); i += MAX_BLOCKS) {
            s.action("annotation_add", style("outline").put("points", String.join(";", all.subList(i, Math.min(all.size(), i + MAX_BLOCKS)).stream()
                    .map(p -> p.x() + "," + p.y() + "," + p.z()).toList())));
        }
        BLOCKS.clear();
        CORNERS.clear();
        return !all.isEmpty();
    }

    private static void add(ClientState s, Minecraft mc, Targeting.Target t) {
        boolean image = mode().equals("image");
        String text = image ? Options.raw("annotation.url", "") : s.annotationText;
        if (text.isBlank()) {
            s.notify(Lang.t(image ? "annotation.enter_url" : "input.enter_the_annotation_text_in_the"));
            return;
        }
        // Flat on the side that was clicked.
        var side = BuilderInput.side(t);
        boolean fixed = !image && Options.raw("annotation.billboard", "center").equals("fixed");
        double yaw = !fixed || side.dy != 0 ? Math.round(mc.player.getYRot() / 90f) * 90f : Math.toDegrees(Math.atan2(side.dx, -side.dz));
        s.action("annotation_add", style(image ? "image" : "text").pos(t.hit()).put("px", t.hitVec().x + (fixed ? side.dx * 0.03 : 0))
                .put("py", t.hitVec().y + (fixed ? side.dy * 0.03 : image ? 0 : 0.3)).put("pz", t.hitVec().z + (fixed ? side.dz * 0.03 : 0))
                .put("text", text).put("width", Options.raw(image ? "annotation.width" : "annotation.size", image ? "4" : "1"))
                .put("yaw", yaw).put("pitch", fixed ? side.dy * 90 : 0).put("shadow", Options.raw("annotation.shadow", "false"))
                .put("billboard", Options.raw("annotation.billboard", "center")));
    }

    private static double round(double v) {
        return Math.round(v * 100) / 100.0;
    }

    /** Where an annotation is, as it is drawn. */
    public static Vec3 at(Map<String, String> row) {
        double x = Double.parseDouble(row.get("x")), y = Double.parseDouble(row.get("y")), z = Double.parseDouble(row.get("z"));
        // Those added with a command only name a block.
        boolean block = !row.containsKey("points") && x == Math.rint(x) && y == Math.rint(y) && z == Math.rint(z);
        return block ? new Vec3(x + 0.5, y + 1.4, z + 0.5) : new Vec3(x, y, z);
    }

    private static double[] project(Vec3 p) {
        Vec3 d = p.subtract(Targeting.eye(1f));
        Vec3[] v = Pointer.view();
        double f = d.dot(v[0]);
        return f < 0.05 ? null : new double[] { d.dot(v[1]) / v[1].lengthSqr() / f, d.dot(v[2]) / v[2].lengthSqr() / f };
    }

    private static Map<String, String> nearest(ClientState s) {
        double[] c = Pointer.inEditor() ? Pointer.screen() : new double[] { 0, 0 };
        Map<String, String> best = null;
        double least = 0.15;
        for (Map<String, String> r : s.listing("annotations")) {
            double[] p = project(at(r));
            if (p != null && Math.hypot(p[0] - c[0], p[1] - c[1]) < least) {
                least = Math.hypot(p[0] - c[0], p[1] - c[1]);
                best = r;
            }
        }
        return best;
    }

    private static void erase(ClientState s) {
        double[] r = rectangle();
        List<String> ids = new ArrayList<>();
        for (Map<String, String> row : s.listing("annotations")) {
            double[] p = project(at(row));
            if (p != null && p[0] >= r[0] && p[0] <= r[2] && p[1] >= r[1] && p[1] <= r[3] && ids.size() < 2000) {
                ids.add(row.get("id"));
            }
        }
        if (!ids.isEmpty()) {
            s.action("annotation_remove", ActionArgs.create().put("id", String.join(",", ids)));
        }
    }

    public static int color(Map<String, String> row) {
        String c = row.getOrDefault("color", "#FFFF55").replace("#", "").toLowerCase(Locale.ROOT);
        return 0xFF000000 | Integer.parseInt(c.length() > 6 ? c.substring(c.length() - 6) : c, 16);
    }
}
