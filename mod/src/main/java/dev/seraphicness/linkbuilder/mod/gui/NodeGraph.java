package dev.seraphicness.linkbuilder.mod.gui;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * A geometry-node graph as text: one node per line, {@code id=type(k=v,k=v,in=a,b)}, which is what the server
 * evaluates. Where each node sits on the canvas is kept in lines starting with {@code #pos} that only the editor reads.
 */
final class NodeGraph {

    static final String EXAMPLE = """
            base=shape(kind=box,rx=6,ry=4,rz=6,pattern=minecraft:stone_bricks)
            hole=shape(kind=sphere,rx=5,ry=5,rz=5)
            cut=boolean(op=difference,in=base,hole)
            out=output(in=cut)
            #pos base 40 60
            #pos hole 40 260
            #pos cut 330 150
            #pos out 600 150
            """;

    /** A kind of node: its settings with defaults, and how many inputs it takes. */
    record Type(String name, int inputs, String[][] params) {
    }

    static final List<Type> TYPES = types();

    private static List<Type> types() {
        List<Type> t = new ArrayList<>();
        t.add(new Type("shape", 0, new String[][] { { "kind", "sphere", "sphere,box,cylinder,cone,torus,pyramid" }, { "rx", "5" }, { "ry", "5" }, { "rz", "5" },
                { "pattern", "" } }));
        t.add(new Type("selection", 0, new String[0][]));
        t.add(new Type("clipboard", 0, new String[0][]));
        t.add(new Type("transform", 1, new String[][] { { "dx", "0" }, { "dy", "0" }, { "dz", "0" }, { "turns", "0" }, { "sx", "1" }, { "sy", "1" }, { "sz", "1" } }));
        for (ModelPanel.Mod m : ModelPanel.MODS) {
            if (!m.name().equals("boolean")) {
                t.add(new Type(m.name(), 1, m.params()));
            }
        }
        t.add(new Type("boolean", 2, new String[][] { { "op", "difference", "union,difference,intersect" } }));
        t.add(new Type("material", 1, new String[][] { { "pattern", "minecraft:stone" } }));
        t.add(new Type("scatter", 2, new String[][] { { "count", "12" }, { "spacing", "4" }, { "seed", "1" }, { "turn", "true", "true,false" } }));
        t.add(new Type("noise", 1, new String[][] { { "scale", "8" }, { "threshold", "0" }, { "seed", "1" } }));
        t.add(new Type("output", 1, new String[0][]));
        return t;
    }

    static Type type(String name) {
        return TYPES.stream().filter(t -> t.name.equals(name)).findFirst().orElse(null);
    }

    static final class Node {
        String id, type;
        final Map<String, String> params = new LinkedHashMap<>();
        final List<String> in = new ArrayList<>();
        double x, y;
    }

    final List<Node> nodes = new ArrayList<>();

    static NodeGraph parse(String text) {
        NodeGraph g = new NodeGraph();
        Map<String, double[]> pos = new LinkedHashMap<>();
        for (String raw : text.split("\n")) {
            String line = raw.trim();
            if (line.startsWith("#pos ")) {
                String[] p = line.split("\\s+");
                if (p.length == 4) {
                    try {
                        pos.put(p[1], new double[] { Double.parseDouble(p[2]), Double.parseDouble(p[3]) });
                    } catch (NumberFormatException ignored) {
                        // left where it falls
                    }
                }
                continue;
            }
            int eq = line.indexOf('='), open = line.indexOf('('), close = line.lastIndexOf(')');
            if (line.isEmpty() || line.startsWith("#") || eq < 1 || open < eq || close < open) {
                continue;
            }
            Node n = new Node();
            n.id = line.substring(0, eq).trim();
            n.type = line.substring(eq + 1, open).trim();
            String body = line.substring(open + 1, close);
            int in = body.indexOf("in=");
            if (in >= 0) {
                for (String a : body.substring(in + 3).split(",")) {
                    if (!a.isBlank()) {
                        n.in.add(a.trim());
                    }
                }
                body = body.substring(0, in);
            }
            for (String kv : body.split(",")) {
                int i = kv.indexOf('=');
                if (i > 0) {
                    n.params.put(kv.substring(0, i).trim(), kv.substring(i + 1).trim());
                }
            }
            g.nodes.add(n);
        }
        for (int i = 0; i < g.nodes.size(); i++) {
            Node n = g.nodes.get(i);
            double[] p = pos.get(n.id);
            n.x = p != null ? p[0] : 40 + i * 260;
            n.y = p != null ? p[1] : 60;
        }
        return g;
    }

    /** @param positions whether to keep where the nodes sit */
    String text(boolean positions) {
        StringBuilder sb = new StringBuilder();
        for (Node n : nodes) {
            sb.append(n.id).append('=').append(n.type).append('(');
            List<String> parts = new ArrayList<>();
            n.params.forEach((k, v) -> {
                if (!v.isEmpty()) {
                    parts.add(k + "=" + v);
                }
            });
            if (!n.in.isEmpty()) {
                parts.add("in=" + String.join(",", n.in));
            }
            sb.append(String.join(",", parts)).append(")\n");
        }
        if (positions) {
            for (Node n : nodes) {
                sb.append(String.format(Locale.ROOT, "#pos %s %.0f %.0f%n", n.id, n.x, n.y));
            }
        }
        return sb.toString();
    }

    /** The graph without the editor's lines, for the server. */
    static String forServer(String text) {
        return parse(text).text(false);
    }

    Node find(String id) {
        return nodes.stream().filter(n -> n.id.equals(id)).findFirst().orElse(null);
    }

    String freeId(String base) {
        for (int i = 1; ; i++) {
            String id = base + i;
            if (find(id) == null) {
                return id;
            }
        }
    }

    Node add(String type, double x, double y) {
        Type t = type(type);
        Node n = new Node();
        n.type = type;
        n.id = freeId(type);
        n.x = x;
        n.y = y;
        for (String[] p : t.params) {
            n.params.put(p[0], p[1]);
        }
        nodes.add(n);
        return n;
    }

    void remove(Node n) {
        nodes.remove(n);
        for (Node o : nodes) {
            o.in.replaceAll(i -> i.equals(n.id) ? "" : i);
        }
    }
}
