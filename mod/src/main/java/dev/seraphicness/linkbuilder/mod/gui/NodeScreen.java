package dev.seraphicness.linkbuilder.mod.gui;

import dev.seraphicness.linkbuilder.mod.Lang;
import dev.seraphicness.linkbuilder.mod.gui.NodeGraph.Node;
import dev.seraphicness.linkbuilder.mod.gui.ui.Icon;
import dev.seraphicness.linkbuilder.mod.gui.ui.Ui;
import dev.seraphicness.linkbuilder.mod.gui.ui.Ui.Item;
import dev.seraphicness.linkbuilder.mod.render.Ghosts;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.PreeditEvent;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The geometry-node editor: nodes on a canvas over the world, wired output to input. Each node makes or changes a
 * shape of blocks; the output node's result is previewed in the world and built with "Build".
 */
final class NodeScreen extends Screen {

    private static final Ui UI = new Ui();
    private static final int BAR = 32, NODE_W = 230, HEAD = 24, SOCKET = 7;

    private final ModelPanel owner;
    private final NodeGraph graph;
    private double panX, panY;
    private boolean preview = true;

    /** What the left button holds: a node by its header, a wire from an output, or the canvas. */
    private Node moving, wiring;
    private boolean panning;
    private double lastX, lastY;
    private boolean down, pressed, released, rightPressed;

    NodeScreen(ModelPanel owner) {
        super(Component.literal("LinkBuilder nodes"));
        this.owner = owner;
        this.graph = NodeGraph.parse(owner.graph);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    protected void init() {
    }

    @Override
    public void removed() {
        super.removed();
        save();
        UI.blur();
        UI.closePopup();
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        // the world stays visible behind the canvas
    }

    private void save() {
        owner.graph = graph.text(true);
    }

    private int height(Node n) {
        NodeGraph.Type t = NodeGraph.type(n.type);
        int rows = t == null ? 0 : t.params().length;
        int ins = t == null ? 0 : t.inputs();
        return HEAD + 10 + Math.max(ins * 22, 0) + rows * (Ui.ROW + 4) + 10;
    }

    private int nx(Node n) {
        return (int) (n.x + panX);
    }

    private int ny(Node n) {
        return (int) (n.y + panY) + BAR;
    }

    private double[] inSocket(Node n, int i) {
        return new double[] { nx(n), ny(n) + HEAD + 14 + i * 22 };
    }

    private double[] outSocket(Node n) {
        return new double[] { nx(n) + NODE_W, ny(n) + HEAD / 2.0 };
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        if (minecraft.player == null) {
            return;
        }
        UI.begin(g);
        int w = UI.width(), h = UI.height();
        double mx = UI.mouseX(), my = UI.mouseY();
        UI.rect(0, BAR, w, h - BAR, 0xB0101418);
        UI.cover(0, 0, w, h);
        // wires under the nodes
        for (Node n : graph.nodes) {
            for (int i = 0; i < n.in.size(); i++) {
                Node from = graph.find(n.in.get(i));
                if (from != null) {
                    wire(outSocket(from), inSocket(n, i), 0xFFB0BEC5);
                }
            }
        }
        if (wiring != null) {
            wire(outSocket(wiring), new double[] { mx, my }, UI.accent());
        }
        Node over = null;
        List<Node> order = new ArrayList<>(graph.nodes);
        for (Node n : order) {
            if (drawNode(n, mx, my)) {
                over = n;
            }
        }
        input(mx, my, over);
        bar(w);
        if (preview && owner != null) {
            Ghosts.show("nodes", owner.nodeArgs().put("graph", graph.text(false)));
        }
        UI.end();
        pressed = released = rightPressed = false;
    }

    private void wire(double[] a, double[] b, int color) {
        // A curve made of small squares: out to the right, in from the left.
        double dx = Math.max(40, Math.abs(b[0] - a[0]) / 2);
        double px = a[0], py = a[1];
        int steps = 48;
        for (int i = 1; i <= steps; i++) {
            double t = i / (double) steps, u = 1 - t;
            double x = u * u * u * a[0] + 3 * u * u * t * (a[0] + dx) + 3 * u * t * t * (b[0] - dx) + t * t * t * b[0];
            double y = u * u * u * a[1] + 3 * u * u * t * a[1] + 3 * u * t * t * b[1] + t * t * t * b[1];
            int n = (int) Math.max(1, Math.hypot(x - px, y - py) / 2);
            for (int k = 0; k < n; k++) {
                double f = (k + 1) / (double) n;
                UI.rect((int) (px + (x - px) * f) - 1, (int) (py + (y - py) * f) - 1, 3, 3, color);
            }
            px = x;
            py = y;
        }
    }

    /** @return whether the mouse is on it */
    private boolean drawNode(Node n, double mx, double my) {
        NodeGraph.Type t = NodeGraph.type(n.type);
        int x = nx(n), y = ny(n), hh = height(n);
        boolean out = n.type.equals("output");
        UI.rect(x - 1, y - 1, NODE_W + 2, hh + 2, out ? UI.accent() : 0xFF2B3138);
        UI.rect(x, y, NODE_W, hh, Ui.BACK);
        UI.rect(x, y, NODE_W, HEAD, color(n.type));
        UI.text(Lang.t("node." + n.type) + "  ·  " + n.id, x + 8, y, HEAD, Ui.TEXT);
        if (t == null) {
            UI.text(Lang.t("node.unknown"), x + 8, y + HEAD, HEAD, 0xFFFF6B6B);
            return mx >= x && my >= y && mx < x + NODE_W && my < y + hh;
        }
        while (n.in.size() < t.inputs()) {
            n.in.add("");
        }
        for (int i = 0; i < t.inputs(); i++) {
            double[] s = inSocket(n, i);
            UI.rect((int) s[0] - SOCKET / 2, (int) s[1] - SOCKET / 2, SOCKET, SOCKET, n.in.get(i).isEmpty() ? Ui.MUTED : 0xFF81C784);
            String name = t.inputs() == 1 ? Lang.t("node.in") : Lang.t("node.in_" + n.type + "_" + i);
            UI.text(name, (int) s[0] + 10, (int) s[1] - 10, 20, Ui.MUTED);
        }
        if (!out) {
            double[] s = outSocket(n);
            UI.rect((int) s[0] - SOCKET / 2, (int) s[1] - SOCKET / 2, SOCKET, SOCKET, 0xFFFFB74D);
        }
        if (t.params().length > 0) {
            int py = y + HEAD + 6 + t.inputs() * 22;
            UI.beginPanel("node:" + n.id, x + 4, py, NODE_W - 8, hh - (py - y) - 2);
            for (String[] p : t.params()) {
                String key = p[0], now = n.params.getOrDefault(key, p[1]), id = n.id + "." + key, label = Lang.t("modp." + key);
                if (p.length > 2) {
                    List<String> choices = p[2].contains(",") ? List.of(p[2].split(",")) : p[2].chars().mapToObj(c -> String.valueOf((char) c)).toList();
                    UI.select(id, label, now, choices, v -> v.length() == 1 ? v.toUpperCase(Locale.ROOT) : Lang.option(v), v -> {
                        n.params.put(key, v);
                        save();
                    });
                } else if (key.equals("pattern") || key.equals("points")) {
                    UI.text(id, label, now, key.equals("pattern") ? "minecraft:stone" : "x/y/z|…", v -> {
                        n.params.put(key, v);
                        save();
                    });
                } else {
                    UI.number(id, label, Ui.parse(now, 0), key.equals("count") || key.equals("seed") || key.equals("turns") ? 1 : 0.5, -4096, 4096, v -> {
                        n.params.put(key, Ui.format(v));
                        save();
                    });
                }
            }
            UI.endPanel();
        }
        return mx >= x && my >= y && mx < x + NODE_W && my < y + hh;
    }

    private static int color(String type) {
        return switch (type) {
            case "shape", "selection", "clipboard" -> 0xFF2E7D32;
            case "boolean" -> 0xFFAD1457;
            case "output" -> 0xFF37474F;
            case "material", "noise" -> 0xFF6A1B9A;
            case "scatter" -> 0xFF00695C;
            case "transform" -> 0xFF1565C0;
            default -> 0xFF4E5D6C;
        };
    }

    private void input(double mx, double my, Node over) {
        if (pressed && my > BAR) {
            // An output socket starts a wire, an input socket loses its wire, a header moves the node.
            for (Node n : graph.nodes) {
                double[] o = outSocket(n);
                if (!n.type.equals("output") && Math.hypot(mx - o[0], my - o[1]) < SOCKET + 3) {
                    wiring = n;
                    return;
                }
                NodeGraph.Type t = NodeGraph.type(n.type);
                for (int i = 0; t != null && i < t.inputs(); i++) {
                    double[] s = inSocket(n, i);
                    if (Math.hypot(mx - s[0], my - s[1]) < SOCKET + 3) {
                        n.in.set(i, "");
                        save();
                        return;
                    }
                }
            }
            if (over != null && my < ny(over) + HEAD) {
                moving = over;
                graph.nodes.remove(over);
                graph.nodes.add(over);
            } else if (over == null) {
                panning = true;
            }
            lastX = mx;
            lastY = my;
        }
        if (rightPressed && my > BAR) {
            if (over != null) {
                Node n = over;
                UI.contextMenu("node", List.of(Item.of(Lang.t("model.delete_node"), () -> {
                    graph.remove(n);
                    save();
                }), Item.of(Lang.t("model.duplicate"), () -> {
                    Node c = graph.add(n.type, n.x + 30, n.y + 30);
                    c.params.putAll(n.params);
                    save();
                })));
            } else {
                UI.contextMenu("node_add", addItems(mx - panX, my - panY - BAR));
            }
        }
        if (down && moving != null) {
            moving.x += mx - lastX;
            moving.y += my - lastY;
        } else if (down && panning) {
            panX += mx - lastX;
            panY += my - lastY;
        }
        lastX = mx;
        lastY = my;
        if (released) {
            if (wiring != null) {
                for (Node n : graph.nodes) {
                    NodeGraph.Type t = NodeGraph.type(n.type);
                    for (int i = 0; t != null && i < t.inputs() && n != wiring; i++) {
                        double[] s = inSocket(n, i);
                        if (Math.hypot(mx - s[0], my - s[1]) < SOCKET + 8) {
                            n.in.set(i, wiring.id);
                        }
                    }
                }
            }
            if (moving != null || wiring != null) {
                save();
            }
            moving = wiring = null;
            panning = false;
        }
    }

    private List<Item> addItems(double x, double y) {
        List<Item> out = new ArrayList<>();
        for (NodeGraph.Type t : NodeGraph.TYPES) {
            out.add(Item.of(Lang.t("node." + t.name()), () -> {
                graph.add(t.name(), x, y);
                save();
            }));
        }
        return out;
    }

    private void bar(int w) {
        UI.rect(0, 0, w, BAR, Ui.BACK);
        int x = 0;
        x += tab(Icon.ADD, Lang.t("model.add_node"), false, x, () -> UI.menu("node_bar_add", 0, BAR, 200, 0, addItems(60 - panX, 60 - panY)));
        x += tab(Icon.CHECK, Lang.t("model.nodes_run"), false, x, () -> {
            save();
            owner.runNodes();
        });
        x += tab(null, Lang.t("model.preview"), preview, x, () -> preview = !preview);
        x += tab(null, Lang.t("model.nodes_example"), false, x, () -> {
            graph.nodes.clear();
            graph.nodes.addAll(NodeGraph.parse(NodeGraph.EXAMPLE).nodes);
            save();
        });
        x += tab(null, Lang.t("editor.clear"), false, x, () -> {
            graph.nodes.clear();
            graph.add("output", 600, 150);
            save();
        });
        UI.text(Lang.t("model.nodes_help"), x + 12, 0, BAR, Ui.MUTED);
        if (UI.tab(Icon.CLOSE, "", false, w - 34, 0, 34, BAR)) {
            minecraft.execute(this::onClose);
        }
    }

    private int tab(String icon, String label, boolean on, int x, Runnable r) {
        int tw = UI.textWidth(label) + (icon == null ? 24 : 44);
        if (UI.tab(icon, label, on, x, 0, tw, BAR)) {
            r.run();
        }
        return tw;
    }

    // --------------------------------------------------------------------- input

    @Override
    public boolean mouseClicked(MouseButtonEvent e, boolean twice) {
        UI.mouse(e.button(), true, e.x(), e.y(), twice);
        if (e.button() == 0) {
            down = pressed = true;
        } else if (e.button() == 1) {
            rightPressed = true;
        }
        return true;
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent e) {
        UI.mouse(e.button(), false, e.x(), e.y(), false);
        if (e.button() == 0) {
            down = false;
            released = true;
        }
        return true;
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double h, double v) {
        UI.wheel(v);
        return true;
    }

    @Override
    public boolean charTyped(CharacterEvent e) {
        UI.type(e.codepointAsString());
        return true;
    }

    @Override
    public boolean preeditUpdated(PreeditEvent e) {
        UI.preedit(e == null ? "" : e.fullText());
        return true;
    }

    @Override
    public boolean keyPressed(KeyEvent e) {
        if (UI.typing()) {
            UI.key(e);
            return true;
        }
        if (e.isEscape()) {
            if (UI.popupOpen()) {
                UI.closePopup();
            } else {
                onClose();
            }
        }
        return true;
    }
}
