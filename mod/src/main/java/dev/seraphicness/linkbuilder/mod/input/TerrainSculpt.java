package dev.seraphicness.linkbuilder.mod.input;

import dev.seraphicness.linkbuilder.common.math.Box;
import dev.seraphicness.linkbuilder.common.terrain.TerrainEdits;
import dev.seraphicness.linkbuilder.mod.render.WorldPreview;
import dev.seraphicness.linkbuilder.mod.state.ClientState;
import net.minecraft.client.Minecraft;

/**
 * Shapes the terrain preview with the mouse before anything is built: the right button does the chosen stroke, the
 * left one the opposite (raise and lower) or the same. The strokes go with the build.
 */
public final class TerrainSculpt {

    private static boolean down;
    private static int cooldown;
    private static double flatTo = Double.NaN;

    private TerrainSculpt() {
    }

    public static boolean active(ClientState s) {
        return s.terrainSculpt && s.terrainPreview && s.terrainSpec != null && s.selection() != null;
    }

    static void tick(ClientState s, Minecraft mc) {
        boolean use = Pointer.useDown(mc), attack = Pointer.attackDown(mc);
        while (Pointer.nextUse(mc)) {
            use = true;
        }
        while (Pointer.nextAttack(mc)) {
            attack = true;
        }
        if (!use && !attack) {
            down = false;
            flatTo = Double.NaN;
            return;
        }
        if (!down) {
            down = true;
            cooldown = 0;
            s.terrainEditMarks.push(s.terrainEdits.size());
        }
        if (cooldown-- > 0) {
            return;
        }
        double[] hit = WorldPreview.terrainHit(Targeting.eye(1f), Targeting.dir(1f));
        Box b = s.selection();
        if (hit == null || b == null) {
            return;
        }
        cooldown = 1;
        TerrainEdits.Kind kind = TerrainEdits.Kind.byId(s.terrainSculptKind);
        if (attack && !use) {
            kind = kind == TerrainEdits.Kind.RAISE ? TerrainEdits.Kind.LOWER : kind == TerrainEdits.Kind.LOWER ? TerrainEdits.Kind.RAISE : kind;
        }
        double amount = switch (kind) {
            case FLATTEN -> {
                if (Double.isNaN(flatTo)) {
                    flatTo = Math.rint(hit[2]);
                }
                yield flatTo;
            }
            case SMOOTH -> Math.clamp(s.terrainSculptStrength / 4, 0.05, 1);
            default -> s.terrainSculptStrength;
        };
        s.terrainEdits = s.terrainEdits.with(new TerrainEdits.Stroke(kind, hit[0] - b.min().x(), hit[1] - b.min().z(), s.terrainSculptRadius, amount));
    }

    /** Takes the last stroke of the mouse back. */
    public static void undo(ClientState s) {
        Integer mark = s.terrainEditMarks.poll();
        s.terrainEdits = mark == null ? s.terrainEdits.first(0) : s.terrainEdits.first(mark);
    }

    public static void clear(ClientState s) {
        s.terrainEditMarks.clear();
        s.terrainEdits = TerrainEdits.NONE;
    }
}
