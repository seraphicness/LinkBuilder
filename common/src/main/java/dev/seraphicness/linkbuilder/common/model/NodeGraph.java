package dev.seraphicness.linkbuilder.common.model;

import dev.seraphicness.linkbuilder.common.i18n.Tr;
import dev.seraphicness.linkbuilder.common.math.Rotation3;
import dev.seraphicness.linkbuilder.common.noise.Noise;
import dev.seraphicness.linkbuilder.common.noise.NoiseType;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/**
 * Geometry nodes on voxels. One node per line (or separated by {@code ;}): {@code id=type(k=v,k=v)}, inputs as {@code in=a} or
 * {@code in=a,b}. Grids are relative to the pivot block, whose centre is the point {@code 0.5,0.5,0.5}; that is also the default pivot of
 * the modifier nodes ({@code px,py,pz} to move it).
 */
public final class NodeGraph {

    /** Grids only the server has, relative to the pivot block. */
    public interface Sources {
        VoxelGrid selection();

        VoxelGrid clipboard();
    }

    public record Node(String id, String type, Params params, List<String> inputs) {
    }

    private static final Set<String> TYPES = Set.of("shape", "selection", "clipboard", "transform", "boolean", "material", "scatter", "noise", "output");

    private final Map<String, Node> nodes;

    private NodeGraph(Map<String, Node> nodes) {
        this.nodes = nodes;
    }

    public Map<String, Node> nodes() {
        return nodes;
    }

    public static NodeGraph parse(String text) {
        Map<String, Node> out = new LinkedHashMap<>();
        for (String raw : split(text == null ? "" : text)) {
            String line = raw.trim();
            if (line.isEmpty() || line.startsWith("#") || line.startsWith("//")) {
                continue;
            }
            int eq = line.indexOf('='), open = line.indexOf('('), close = line.lastIndexOf(')');
            if (eq <= 0 || open < eq || close < open || !line.substring(close + 1).isBlank()) {
                throw new IllegalArgumentException(Tr.t("model.nodes_bad_line", line));
            }
            String id = line.substring(0, eq).trim(), type = line.substring(eq + 1, open).trim().toLowerCase(Locale.ROOT);
            if (!id.matches("[A-Za-z_][A-Za-z0-9_]*")) {
                throw new IllegalArgumentException(Tr.t("model.nodes_bad_line", line));
            }
            if (!TYPES.contains(type) && !Modifiers.NAMES.contains(type)) {
                throw new IllegalArgumentException(Tr.t("model.nodes_unknown_type", id, type));
            }
            Params p = Params.parse(type, line.substring(open + 1, close));
            List<String> in = new ArrayList<>();
            for (String s : p.string("in", "").split(",")) {
                if (!s.isBlank()) {
                    in.add(s.trim());
                }
            }
            if (out.put(id, new Node(id, type, p, in)) != null) {
                throw new IllegalArgumentException(Tr.t("model.nodes_duplicate", id));
            }
        }
        if (out.isEmpty()) {
            throw new IllegalArgumentException(Tr.t("model.nodes_empty"));
        }
        return new NodeGraph(out);
    }

    /** Lines, and {@code ;} outside brackets. */
    private static List<String> split(String text) {
        List<String> out = new ArrayList<>();
        StringBuilder sb = new StringBuilder();
        int depth = 0;
        for (char ch : text.toCharArray()) {
            if (ch == '(') {
                depth++;
            } else if (ch == ')') {
                depth = Math.max(0, depth - 1);
            }
            if (ch == '\n' || ch == '\r' || ch == ';' && depth == 0) {
                out.add(sb.toString());
                sb.setLength(0);
            } else {
                sb.append(ch);
            }
        }
        out.add(sb.toString());
        return out;
    }

    private static int needs(String type) {
        return switch (type) {
            case "shape", "selection", "clipboard" -> 0;
            case "scatter" -> 2;
            default -> 1;
        };
    }

    /** The grid of the {@code output} node (or, without one, of the last node). */
    public VoxelGrid evaluate(StateOps ops, Sources src) {
        Node out = nodes.values().stream().filter(n -> n.type().equals("output")).findFirst().orElse(null);
        if (out == null) {
            out = new ArrayList<>(nodes.values()).getLast();
        }
        return eval(out.id(), ops, src, new HashMap<>(), new HashSet<>());
    }

    private VoxelGrid eval(String id, StateOps ops, Sources src, Map<String, VoxelGrid> done, Set<String> busy) {
        VoxelGrid have = done.get(id);
        if (have != null) {
            return have;
        }
        Node n = nodes.get(id);
        if (!busy.add(id)) {
            throw new IllegalArgumentException(Tr.t("model.nodes_cycle", id));
        }
        if (n.inputs().size() < needs(n.type())) {
            throw new IllegalArgumentException(Tr.t("model.nodes_missing_input", id, n.type(), needs(n.type())));
        }
        List<VoxelGrid> in = new ArrayList<>();
        for (String i : n.inputs()) {
            if (!nodes.containsKey(i)) {
                throw new IllegalArgumentException(Tr.t("model.nodes_unknown_input", id, i));
            }
            in.add(eval(i, ops, src, done, busy));
        }
        busy.remove(id);
        VoxelGrid g = run(n, in, ops, src);
        if (g.size() > Modifiers.MAX_CELLS) {
            throw new IllegalArgumentException(Tr.t("model.too_many_cells", id, g.size(), Modifiers.MAX_CELLS));
        }
        done.put(id, g);
        return g;
    }

    private static StateOps.Filler filler(StateOps ops, Params p, String def) {
        StateOps.Filler f = ops.filler(p.string("pattern", def));
        if (f == null) {
            f = ops.filler(def);
        }
        return f == null ? (x, y, z) -> 0 : f;
    }

    private static VoxelGrid run(Node n, List<VoxelGrid> in, StateOps ops, Sources src) {
        Params p = n.params();
        double[] pivot = { p.decimal("px", 0.5), p.decimal("py", 0.5), p.decimal("pz", 0.5) };
        if (n.type().equals("boolean") && in.size() >= 2) {
            return Modifiers.combine(in.get(0), in.get(1), p.string("op", "union"), n.id());
        }
        if (Modifiers.NAMES.contains(n.type())) {
            return Modifiers.apply(in.getFirst(), n.type(), p, pivot, ops);
        }
        return switch (n.type()) {
            case "shape" -> {
                double r = p.decimal("r", 4);
                var set = Modifiers.primitive(n.id(), p.string("kind", "sphere"), p.decimal("rx", r), p.decimal("ry", r), p.decimal("rz", r));
                StateOps.Filler f = filler(ops, p, "minecraft:stone");
                VoxelGrid g = new VoxelGrid(set.size());
                set.forEach((x, y, z) -> g.set(x, y, z, f.at(x, y, z)));
                yield g;
            }
            case "selection" -> src.selection().copy();
            case "clipboard" -> src.clipboard().copy();
            case "output" -> in.getFirst();
            case "material" -> {
                StateOps.Filler f = filler(ops, p, "minecraft:stone");
                VoxelGrid g = new VoxelGrid(in.getFirst().size());
                in.getFirst().forEach((x, y, z, s) -> g.set(x, y, z, f.at(x, y, z)));
                yield g;
            }
            case "transform" -> transform(in.getFirst(), p, ops);
            case "noise" -> {
                Noise noise = new Noise(NoiseType.SIMPLEX, Math.max(0.5, p.decimal("scale", 8)), p.integer("seed", 1));
                double th = p.decimal("threshold", 0.5);
                VoxelGrid g = new VoxelGrid(in.getFirst().size());
                in.getFirst().forEach((x, y, z, s) -> {
                    if (noise.sample(x, y, z) > th) {
                        g.set(x, y, z, s);
                    }
                });
                yield g;
            }
            case "scatter" -> scatter(in.get(0), in.get(1), p, ops);
            default -> throw new IllegalArgumentException(Tr.t("model.nodes_unknown_type", n.id(), n.type()));
        };
    }

    /** Scaled ({@code sx,sy,sz}) and turned ({@code turns} clockwise about Y) about the pivot block, then moved by {@code dx,dy,dz}. */
    static VoxelGrid transform(VoxelGrid g, Params p, StateOps ops) {
        double[] o = { 0.5, 0.5, 0.5 };
        if (g.isEmpty()) {
            return g;
        }
        if (p.decimal("sx", 1) != 1 || p.decimal("sy", 1) != 1 || p.decimal("sz", 1) != 1) {
            g = Modifiers.scale(g, p, o);
        }
        int turns = Math.floorMod(p.integer("turns", 0), 4);
        if (turns != 0) {
            g = Geo.rotateExact(g, Rotation3.of(90 * turns, 0, 0), o, o, ops);
        }
        return g.translate(p.integer("dx", 0), p.integer("dy", 0), p.integer("dz", 0));
    }

    /**
     * Up to {@code count} copies of the instance on top of the surface (cells with nothing above), at least {@code spacing} apart, picked by
     * {@code seed}; {@code turn=true} turns each a random number of quarter turns. {@code keep=false} leaves the surface out.
     */
    static VoxelGrid scatter(VoxelGrid surface, VoxelGrid instance, Params p, StateOps ops) {
        int count = Math.clamp(p.integer("count", 10), 0, Modifiers.MAX_COPIES);
        double spacing = Math.max(0, p.decimal("spacing", 4));
        Random rnd = new Random(p.integer("seed", 1));
        boolean turn = p.bool("turn", false);
        List<long[]> tops = new ArrayList<>();
        surface.forEach((x, y, z, s) -> {
            if (!surface.has(x, y + 1, z)) {
                tops.add(new long[] { x, y, z });
            }
        });
        tops.sort((a, b) -> a[0] != b[0] ? Long.compare(a[0], b[0]) : a[2] != b[2] ? Long.compare(a[2], b[2]) : Long.compare(a[1], b[1]));
        java.util.Collections.shuffle(tops, rnd);
        VoxelGrid out = p.bool("keep", true) ? surface.copy() : new VoxelGrid();
        if (instance.isEmpty()) {
            return out;
        }
        int bottom = instance.bounds().min().y();
        List<long[]> chosen = new ArrayList<>();
        double[] o = { 0.5, 0.5, 0.5 };
        for (long[] t : tops) {
            if (chosen.size() >= count) {
                break;
            }
            boolean far = true;
            for (long[] c : chosen) {
                double dx = c[0] - t[0], dy = c[1] - t[1], dz = c[2] - t[2];
                if (dx * dx + dy * dy + dz * dz < spacing * spacing) {
                    far = false;
                    break;
                }
            }
            if (!far) {
                continue;
            }
            chosen.add(t);
            int q = turn ? rnd.nextInt(4) : 0;
            VoxelGrid inst = q == 0 ? instance : Geo.rotateExact(instance, Rotation3.of(90 * q, 0, 0), o, o, ops);
            inst.translate((int) t[0], (int) t[1] + 1 - bottom, (int) t[2]).forEach(out::setIfEmpty);
        }
        return out;
    }
}
