package dev.seraphicness.linkbuilder.mod.gui;

import dev.seraphicness.linkbuilder.mod.gui.ui.Ui;

import java.util.List;

/**
 * Blender's pie menu: up to eight choices around the mouse. Move towards one and click, or let go of the key that
 * opened it with the mouse already moved there.
 */
public final class Pie {

    record Choice(String label, Runnable action) {
    }

    private static String id;
    private static List<Choice> items = List.of();
    private static double cx = -1, cy;
    private static long openedAt;
    private static final int RADIUS = 120, DEAD = 30;

    private Pie() {
    }

    static Choice item(String label, Runnable action) {
        return new Choice(label, action);
    }

    static void open(String pie, List<Choice> choices) {
        id = pie;
        items = choices.subList(0, Math.min(8, choices.size()));
        cx = -1;
        openedAt = System.currentTimeMillis();
    }

    public static boolean active() {
        return id != null;
    }

    static void close() {
        id = null;
    }

    /** The order Blender uses: left, right, down, up, then the corners. */
    private static final double[] ANGLES = { 180, 0, 270, 90, 135, 45, 225, 315 };

    private static int chosen(double mx, double my) {
        double dx = mx - cx, dy = cy - my;
        if (Math.hypot(dx, dy) < DEAD) {
            return -1;
        }
        double a = (Math.toDegrees(Math.atan2(dy, dx)) + 360) % 360;
        int best = -1;
        double bestD = 999;
        for (int i = 0; i < items.size(); i++) {
            double d = Math.abs(((a - ANGLES[i]) % 360 + 540) % 360 - 180);
            if (d < bestD) {
                bestD = d;
                best = i;
            }
        }
        return best;
    }

    /** Every frame while open; {@code click} is a left click this frame. @return whether it took the mouse */
    static boolean draw(Ui ui, boolean click, boolean rightClick) {
        if (id == null) {
            return false;
        }
        double mx = ui.mouseX(), my = ui.mouseY();
        if (cx < 0) {
            cx = mx;
            cy = my;
        }
        ui.cover(0, 0, ui.width(), ui.height());
        int c = chosen(mx, my);
        ui.rect((int) cx - 5, (int) cy - 5, 10, 10, ui.accent());
        for (int i = 0; i < items.size(); i++) {
            double r = Math.toRadians(ANGLES[i]);
            String label = items.get(i).label;
            int w = ui.textWidth(label) + 28, h = 30;
            int x = (int) (cx + Math.cos(r) * RADIUS) - w / 2, y = (int) (cy - Math.sin(r) * RADIUS) - h / 2;
            boolean on = i == c;
            ui.rect(x - 1, y - 1, w + 2, h + 2, on ? ui.accent() : 0xFF2B3138);
            ui.rect(x, y, w, h, on ? Ui.HOVER : Ui.BACK);
            ui.text(label, x + 14, y, h, on ? Ui.TEXT : Ui.MUTED);
            if (click && ui.hover(x, y, w, h)) {
                c = i;
            }
        }
        if (rightClick) {
            close();
        } else if (click) {
            run(c);
        }
        return true;
    }

    /** The key that opened it was let go. */
    static void released(Ui ui) {
        // A quick tap leaves the pie open for a click; holding and letting go picks.
        if (id != null && System.currentTimeMillis() - openedAt > 250) {
            int c = chosen(ui.mouseX(), ui.mouseY());
            if (c >= 0) {
                run(c);
            }
        }
    }

    private static void run(int c) {
        Runnable r = c >= 0 && c < items.size() ? items.get(c).action : null;
        close();
        if (r != null) {
            r.run();
        }
    }
}
