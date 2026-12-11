package dev.seraphicness.linkbuilder.mod.render;

import dev.seraphicness.linkbuilder.common.math.Box;
import net.minecraft.client.Minecraft;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Blocks this player does not see for a while, as Blender hides objects: hidden objects, the local view (only one
 * thing), the clipping region (only a box) and the wireframe view of the selection. Only drawing changes: the
 * world, the server and the tools still have every block.
 */
public final class Visibility {

    /** Only inside: the clipping region (Alt+B). */
    private static Box clip;
    /** Only inside: what the local view shows. */
    private static Box isolate;
    private static final List<Box> hidden = new ArrayList<>();
    /** Drawn as lines instead of blocks. */
    private static Box wire;

    private static volatile Box[] only = new Box[0];
    private static volatile Box[] gone = new Box[0];
    private static volatile boolean on;

    private Visibility() {
    }

    /** Called while chunks are meshed, on many threads. */
    public static boolean hides(int x, int y, int z) {
        if (!on) {
            return false;
        }
        for (Box b : only) {
            if (!b.contains(x, y, z)) {
                return true;
            }
        }
        for (Box b : gone) {
            if (b.contains(x, y, z)) {
                return true;
            }
        }
        return false;
    }

    public static Box clip() {
        return clip;
    }

    public static Box isolated() {
        return isolate;
    }

    public static Box wire() {
        return wire;
    }

    public static List<Box> hidden() {
        return List.copyOf(hidden);
    }

    public static boolean active() {
        return on;
    }

    public static void clip(Box b) {
        if (!Objects.equals(clip, b)) {
            clip = b;
            changed();
        }
    }

    public static void isolate(Box b) {
        if (!Objects.equals(isolate, b)) {
            isolate = b;
            changed();
        }
    }

    public static void wire(Box b) {
        if (!Objects.equals(wire, b)) {
            wire = b;
            changed();
        }
    }

    public static void hidden(List<Box> boxes) {
        if (!hidden.equals(boxes)) {
            hidden.clear();
            hidden.addAll(boxes);
            changed();
        }
    }

    /** Everything visible again. */
    public static void reset() {
        clip = isolate = wire = null;
        hidden.clear();
        changed();
    }

    private static void changed() {
        List<Box> o = new ArrayList<>(), g = new ArrayList<>(hidden);
        if (clip != null) {
            o.add(clip);
        }
        if (isolate != null) {
            o.add(isolate);
        }
        if (wire != null) {
            g.add(wire);
        }
        only = o.toArray(Box[]::new);
        gone = g.toArray(Box[]::new);
        on = !o.isEmpty() || !g.isEmpty();
        Minecraft mc = Minecraft.getInstance();
        if (mc.levelRenderer != null && mc.level != null) {
            mc.levelRenderer.invalidateCompiledGeometry(mc.level, mc.options, mc.gameRenderer.mainCamera(), mc.getBlockColors());
        }
    }
}
