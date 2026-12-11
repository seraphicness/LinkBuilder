package dev.seraphicness.linkbuilder.mod.input;

import dev.seraphicness.linkbuilder.common.i18n.Tr;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

/**
 * Editor cameras, applied to vanilla's camera every frame (see {@code CameraMixin}).
 *
 * <ul>
 *   <li>ORBIT — the camera circles a pivot; mouse look orbits, scroll zooms, arrow keys /
 *       PgUp / PgDn pan the pivot.</li>
 *   <li>PINNED — the camera stays at a fixed point (look still follows the mouse) while the
 *       player body is free; useful to watch an area from a vantage point while building.</li>
 * </ul>
 * Targeting casts from this camera, so tools work from the orbit/pinned viewpoint.
 */
public final class CameraControl {

    public enum Mode {
        NORMAL(Tr.t("camera.normal")), ORBIT(Tr.t("camera.orbit")), PINNED(Tr.t("camera.pinned"));

        private final String label;

        Mode(String label) {
            this.label = label;
        }

        public String label() {
            return dev.seraphicness.linkbuilder.mod.Lang.render(label);
        }
    }

    private static Mode mode = Mode.NORMAL;
    private static Vec3 pivot = Vec3.ZERO;
    private static double distance = 12;
    private static Vec3 pinned = Vec3.ZERO;

    private CameraControl() {
    }

    public static Mode mode() {
        return mode;
    }

    public static boolean active() {
        return mode != Mode.NORMAL && Minecraft.getInstance().player != null;
    }

    public static Vec3 pivot() {
        return pivot;
    }

    public static double distance() {
        return distance;
    }

    public static void orbit(Vec3 around, double dist) {
        pivot = around;
        distance = Math.clamp(dist, 2, 256);
        mode = Mode.ORBIT;
    }

    public static void pin(Vec3 at) {
        pinned = at;
        mode = Mode.PINNED;
    }

    public static void reset() {
        mode = Mode.NORMAL;
    }

    public static void zoom(double wheel) {
        distance = Math.clamp(distance * Math.pow(0.88, wheel), 2, 256);
    }

    /** Moves the pivot (orbit) or the pinned point. */
    public static void pan(double dx, double dy, double dz) {
        if (mode == Mode.ORBIT) {
            pivot = pivot.add(dx, dy, dz);
        } else if (mode == Mode.PINNED) {
            pinned = pinned.add(dx, dy, dz);
        }
    }

    /** Camera position for this frame (only meaningful while {@link #active()}). */
    public static Vec3 eye(float partialTick) {
        Entity e = Minecraft.getInstance().getCameraEntity();
        if (mode == Mode.PINNED || e == null) {
            return pinned;
        }
        return pivot.subtract(e.getViewVector(partialTick).scale(distance));
    }

    public static Vec3 look(float partialTick) {
        Entity e = Minecraft.getInstance().getCameraEntity();
        return e == null ? new Vec3(0, 0, 1) : e.getViewVector(partialTick);
    }
}
