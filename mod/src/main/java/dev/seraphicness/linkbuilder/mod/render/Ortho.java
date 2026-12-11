package dev.seraphicness.linkbuilder.mod.render;

import dev.seraphicness.linkbuilder.mod.input.Pointer;
import dev.seraphicness.linkbuilder.mod.state.Studio;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.Projection;
import org.joml.Matrix4f;

/**
 * The orthographic view (numpad 5): no perspective, for straight front, side and top views. The camera stays where
 * it is; the wheel changes how many blocks the view is high.
 */
public final class Ortho {

    private static Projection level;
    private static long version;
    private static boolean was;
    private static double size;

    private Ortho() {
    }

    public static boolean on() {
        return Studio.ortho && Pointer.inEditor();
    }

    public static void levelProjection(Projection p) {
        level = p;
        boolean now = on();
        if (now != was || now && size != Studio.orthoSize) {
            was = now;
            size = Studio.orthoSize;
            version++;
        }
    }

    public static boolean isLevel(Projection p) {
        return p == level;
    }

    public static long version() {
        return version;
    }

    /** Half the view's width and height in blocks. */
    public static double[] half() {
        var w = Minecraft.getInstance().getWindow();
        double h = Studio.orthoSize / 2;
        return new double[] { h * w.getWidth() / Math.max(1, w.getHeight()), h };
    }

    public static Matrix4f matrix(Matrix4f dest) {
        double[] h = half();
        float far = Minecraft.getInstance().options.getEffectiveRenderDistance() * 16f * 4f;
        return dest.setOrtho((float) -h[0], (float) h[0], (float) -h[1], (float) h[1], 0.05f, far);
    }

    /** Zooms the orthographic view. */
    public static void zoom(double wheel) {
        Studio.orthoSize = Math.clamp(Studio.orthoSize * Math.pow(0.88, wheel), 4, 2048);
    }
}
