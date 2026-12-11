package dev.seraphicness.linkbuilder.mod.state;

import dev.seraphicness.linkbuilder.common.math.BlockPos;
import dev.seraphicness.linkbuilder.common.math.Transform;
import dev.seraphicness.linkbuilder.mod.Lang;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Builder symmetry around the node ({@code symX}, {@code symY}, {@code symZ}): mirrors on any of the three axes
 * and 2- or 4-fold rotation, freely combined. A mode is written as the mirrored axes followed by the rotation,
 * for example {@code xz} or {@code yrot4}. Each copy carries the transform that maps the original onto it so
 * the server turns stairs, logs and furniture to match.
 */
public final class Symmetry {

    /** The usual ones, for menus. */
    public static final String[] MODES = { "none", "x", "y", "z", "xz", "xyz", "rot2", "rot4" };

    public record Image(Transform transform, boolean flipY) {
        public boolean isIdentity() {
            return transform.isIdentity() && !flipY;
        }
    }

    public record Copy(BlockPos pos, Transform transform, boolean flipY) {
        public boolean isIdentity() {
            return transform.isIdentity() && !flipY;
        }
    }

    private Symmetry() {
    }

    public static String label(String mode) {
        List<String> parts = new ArrayList<>();
        for (String axis : new String[] { "x", "y", "z" }) {
            if (mode.contains(axis)) {
                parts.add(Lang.t("symmetry." + axis + "_mirror"));
            }
        }
        if (mode.endsWith("rot2")) {
            parts.add(Lang.t("symmetry.2_way_rotation"));
        } else if (mode.endsWith("rot4")) {
            parts.add(Lang.t("symmetry.4_way_rotation"));
        }
        return parts.isEmpty() ? Lang.t("command.none") : String.join(" + ", parts);
    }

    /** Switches the mirror on one axis (0 = x, 1 = y, 2 = z). */
    public static String flip(String mode, int axis) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 3; i++) {
            char c = "xyz".charAt(i);
            if (mode.indexOf(c) >= 0 != (i == axis)) {
                sb.append(c);
            }
        }
        return name(sb + (mode.endsWith("rot2") ? "rot2" : mode.endsWith("rot4") ? "rot4" : ""));
    }

    /** None, four-fold, two-fold, none… */
    public static String rotate(String mode) {
        String flips = mode.equals("none") ? "" : mode.replaceAll("rot.", "");
        return name(flips + (mode.endsWith("rot4") ? "rot2" : mode.endsWith("rot2") ? "" : "rot4"));
    }

    private static String name(String s) {
        return s.isEmpty() ? "none" : s;
    }

    public static List<Image> images(String mode) {
        List<Image> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        boolean mx = mode.contains("x"), my = mode.contains("y"), mz = mode.contains("z");
        int step = mode.endsWith("rot4") ? 1 : mode.endsWith("rot2") ? 2 : 4;
        for (int flips = 0; flips < 8; flips++) {
            boolean x = (flips & 1) != 0, z = (flips & 2) != 0, y = (flips & 4) != 0;
            if (x && !mx || y && !my || z && !mz) {
                continue;
            }
            for (int turns = 0; turns < 4; turns += step) {
                Transform t = new Transform(turns, x, z);
                // Two mirrors are the same as half a turn: each image only once.
                if (seen.add(Arrays.toString(t.apply(1, 0)) + Arrays.toString(t.apply(0, 1)) + y)) {
                    out.add(new Image(t, y));
                }
            }
        }
        return out;
    }

    /** The original first, then each distinct mirrored/rotated copy. */
    public static List<Copy> copies(ClientState s, BlockPos p) {
        List<Copy> out = new ArrayList<>();
        Set<BlockPos> seen = new HashSet<>();
        for (Image i : images(s.symmetry)) {
            double[] r = i.transform.apply(p.x() + 0.5 - s.symX, p.z() + 0.5 - s.symZ);
            int y = i.flipY ? (int) Math.floor(2 * s.symY - p.y() - 0.5) : p.y();
            BlockPos q = new BlockPos((int) Math.floor(s.symX + r[0]), y, (int) Math.floor(s.symZ + r[1]));
            if (seen.add(q)) {
                out.add(new Copy(q, i.transform, i.flipY));
            }
        }
        return out;
    }
}
