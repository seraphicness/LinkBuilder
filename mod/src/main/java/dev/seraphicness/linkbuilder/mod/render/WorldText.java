package dev.seraphicness.linkbuilder.mod.render;

import net.minecraft.gizmos.GizmoStyle;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.world.phys.Vec3;

import java.awt.Font;
import java.awt.RenderingHints;
import java.awt.font.FontRenderContext;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Text in the world that keeps its direction. The game's own gizmo text always turns to the camera. */
final class WorldText {

    private static final int SIZE = 14, MAX = 160;

    /** Filled pieces of the rows: row, first and last column + 1. */
    private record Drawn(int width, int height, List<int[]> runs) {
    }

    private static final Map<String, Drawn> DRAWN = new HashMap<>();

    private WorldText() {
    }

    private static Drawn draw(String text) {
        Font font = new Font(Font.SANS_SERIF, Font.BOLD, SIZE);
        var bounds = font.getStringBounds(text, new FontRenderContext(null, false, false));
        int w = Math.max(1, (int) Math.ceil(bounds.getWidth())), h = Math.max(1, (int) Math.ceil(bounds.getHeight()));
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_BYTE_GRAY);
        var g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_OFF);
        g.setFont(font);
        g.drawString(text, (float) -bounds.getX(), (float) -bounds.getY());
        g.dispose();
        List<int[]> runs = new ArrayList<>();
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int from = x;
                while (x < w && img.getRaster().getSample(x, y, 0) > 127) {
                    x++;
                }
                if (x > from) {
                    runs.add(new int[] { y, from, x });
                }
            }
        }
        return new Drawn(w, h, runs);
    }

    /**
     * @param middle of the text
     * @param yaw    of somebody who reads it from the front, like {@code pitch}
     * @param height of a line in blocks
     */
    static void draw(String text, Vec3 middle, float yaw, float pitch, double height, int color, boolean shadow) {
        if (DRAWN.size() > 500) {
            DRAWN.clear();
        }
        Drawn d = DRAWN.computeIfAbsent(text.length() > MAX ? text.substring(0, MAX) : text, WorldText::draw);
        Vec3 f = Vec3.directionFromRotation(pitch, yaw), up = Vec3.directionFromRotation(pitch - 90, yaw), right = f.cross(up);
        double cell = height / d.height;
        if (shadow) {
            int dark = color & 0xFF000000 | (color & 0xFCFCFC) >> 2;
            draw(d, middle.add(right.scale(cell)).add(up.scale(-cell)).add(f.scale(0.01)), right.scale(cell), up.scale(cell), dark);
        }
        draw(d, middle, right.scale(cell), up.scale(cell), color);
    }

    private static void draw(Drawn d, Vec3 middle, Vec3 right, Vec3 up, int color) {
        Vec3 corner = middle.add(right.scale(-d.width / 2.0)).add(up.scale(d.height / 2.0));
        for (int[] r : d.runs) {
            Vec3 a = corner.add(right.scale(r[1])).add(up.scale(-r[0] - 1)), b = a.add(right.scale(r[2] - r[1]));
            Gizmos.rect(a, b, b.add(up), a.add(up), GizmoStyle.fill(color));
        }
    }
}
