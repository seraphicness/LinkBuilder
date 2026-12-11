package dev.seraphicness.linkbuilder.mod.input;

import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;

/**
 * Where the tools point and which buttons are held: the crosshair and the game's attack/use keys
 * while playing, the mouse cursor and the editor's own buttons while the editor is open.
 */
public final class Pointer {

    private static boolean editor, inWorld;
    private static double ndcX, ndcY;
    private static boolean use, attack, grab;
    private static int useClicks, attackClicks, pickClicks;

    private Pointer() {
    }

    // ------------------------------------------------------------- set by the editor

    public static void openEditor() {
        editor = true;
        inWorld = false;
    }

    public static void closeEditor() {
        editor = inWorld = grab = false;
        release();
        useClicks = attackClicks = pickClicks = 0;
    }

    /** @param x cursor position over the window, -1 (left) to 1; y from -1 (bottom) to 1 */
    public static void cursor(double x, double y, boolean overWorld) {
        ndcX = x;
        ndcY = y;
        inWorld = overWorld;
    }

    public static void press(boolean isAttack) {
        if (isAttack) {
            attack = true;
            attackClicks++;
        } else {
            use = true;
            useClicks++;
        }
    }

    /** A click without holding. */
    public static void click(boolean isAttack) {
        if (isAttack) {
            attackClicks++;
        } else {
            useClicks++;
        }
    }

    public static void pick() {
        pickClicks++;
    }

    public static void release() {
        use = attack = false;
    }

    /** The button that holds a handle. */
    public static void grab(boolean down) {
        grab = down;
    }

    static boolean grabbing() {
        return grab;
    }

    /** The cursor over the window: x and y from -1 to 1, and 0. */
    public static double[] screen() {
        return new double[] { ndcX, ndcY, 0 };
    }

    /** Forward, and what half the screen to the right and up is at distance 1. */
    static Vec3[] view() {
        Minecraft mc = Minecraft.getInstance();
        Camera cam = mc.gameRenderer.mainCamera();
        double h = Math.tan(Math.toRadians(cam.getFov()) / 2), w = h * mc.getWindow().getWidth() / Math.max(1, mc.getWindow().getHeight());
        var f = cam.forwardVector();
        var u = cam.upVector();
        var l = cam.leftVector();
        return new Vec3[] { new Vec3(f.x(), f.y(), f.z()), new Vec3(l.x(), l.y(), l.z()).scale(-w), new Vec3(u.x(), u.y(), u.z()).scale(h) };
    }

    // --------------------------------------------------------------- read by the tools

    public static boolean inEditor() {
        return editor;
    }

    /** Whether tools react and show their preview now. */
    public static boolean ready() {
        return editor ? inWorld || use || attack : Minecraft.getInstance().gui.screen() == null;
    }

    static boolean useDown(Minecraft mc) {
        return editor ? use : mc.options.keyUse.isDown();
    }

    static boolean attackDown(Minecraft mc) {
        return editor ? attack : mc.options.keyAttack.isDown();
    }

    static boolean nextUse(Minecraft mc) {
        return editor ? useClicks > 0 && useClicks-- > 0 : mc.options.keyUse.consumeClick();
    }

    static boolean nextAttack(Minecraft mc) {
        return editor ? attackClicks > 0 && attackClicks-- > 0 : mc.options.keyAttack.consumeClick();
    }

    static boolean nextPick(Minecraft mc) {
        return editor ? pickClicks > 0 && pickClicks-- > 0 : mc.options.keyPickItem.consumeClick();
    }

    /** Direction through the cursor, or {@code null} to use the middle of the screen. */
    static Vec3 ray() {
        if (!editor) {
            return null;
        }
        Vec3[] v = view();
        if (dev.seraphicness.linkbuilder.mod.render.Ortho.on()) {
            return v[0];
        }
        return v[0].add(v[1].scale(ndcX)).add(v[2].scale(ndcY)).normalize();
    }

    /** In the orthographic view rays are parallel: they start where the cursor is on the camera's plane. */
    static Vec3 orthoOffset() {
        if (!editor || !dev.seraphicness.linkbuilder.mod.render.Ortho.on()) {
            return Vec3.ZERO;
        }
        Vec3[] v = view();
        double[] h = dev.seraphicness.linkbuilder.mod.render.Ortho.half();
        return v[1].normalize().scale(ndcX * h[0]).add(v[2].normalize().scale(ndcY * h[1]));
    }
}
