package dev.seraphicness.linkbuilder.mod.input;

import dev.seraphicness.linkbuilder.common.action.ActionArgs;
import dev.seraphicness.linkbuilder.common.math.BlockPos;
import dev.seraphicness.linkbuilder.common.math.Box;
import dev.seraphicness.linkbuilder.common.math.Direction;
import dev.seraphicness.linkbuilder.common.voxel.GhostBlocks;
import dev.seraphicness.linkbuilder.mod.render.Ghosts;
import dev.seraphicness.linkbuilder.mod.state.ClientState;
import dev.seraphicness.linkbuilder.mod.state.Prefs;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Function;

/**
 * Blocks that float in the world until they are confirmed: pasted, cut, duplicated, or made by a tool such as
 * shape and text. Only this client sees them; the server changes nothing before {@link #confirm}.
 */
public final class Placement {

    private static Placement current;

    /** Made placements: the action that creates the blocks at a position. {@code null}: the server holds the blocks. */
    private final String action;
    private final Function<BlockPos, ActionArgs> args;
    private final BiConsumer<Integer, Double> turn;

    private boolean ready, cut, awaitingBlocks;
    /** Started with a builder tool: its flags count, not those of the editor. */
    private boolean builder;
    private final BlockPos near;
    /** Centre in half blocks, so turning back and forth ends where it began. */
    private double cx, cy, cz;
    private BlockPos size = new BlockPos(1, 1, 1), minOffset = BlockPos.ZERO;
    private GhostBlocks original;
    private BlockPos originalAt;
    private int version;
    private Object lastKey;
    private java.util.function.Supplier<Ghosts.Layer> lastLayer;

    private Placement(String action, Function<BlockPos, ActionArgs> args, BiConsumer<Integer, Double> turn, BlockPos near) {
        this.action = action;
        this.args = args;
        this.turn = turn;
        this.near = near;
    }

    public static Placement get() {
        return current;
    }

    public static void forget() {
        current = null;
    }

    // ------------------------------------------------------------------- starting

    /**
     * @param source clipboard, cut or duplicate
     * @param near   the block to stand on; {@code null} = where the blocks come from
     */
    public static void begin(ClientState s, String source, BlockPos near) {
        begin(s, source, near, false);
    }

    static void begin(ClientState s, String source, BlockPos near, boolean builder) {
        Prefs.Theme t = Prefs.get().theme;
        ActionArgs a = ActionArgs.create().put("source", source).put("furniture", builder || s.pasteFurniture)
                .put("entities", builder ? t.builderEntities : s.pasteEntities).put("biomes", !builder && s.pasteBiomes);
        if (!builder && s.copyMasked && !source.equals("clipboard")) {
            a.put("mask", s.mask);
        }
        if (s.action("placement_begin", a) < 0) {
            return;
        }
        current = new Placement(null, null, null, near);
        current.version = Ghosts.version("placement");
        current.builder = builder;
    }

    /** @param turn called with axis and degrees when the rings are used; {@code null} = cannot be turned */
    public static void made(String action, Function<BlockPos, ActionArgs> args, BiConsumer<Integer, Double> turn, BlockPos at) {
        Placement p = new Placement(action, args, turn, at);
        p.ready = true;
        p.cx = at.x() + 0.5;
        p.cy = at.y() + 0.5;
        p.cz = at.z() + 0.5;
        current = p;
    }

    /** The server's answer to the start or to a turn. */
    public static void listing(Map<String, String> row) {
        Placement p = current;
        if (p == null || p.action != null) {
            return;
        }
        BlockPos anchor = pos(row.get("anchor"));
        p.size = pos(row.get("size"));
        p.minOffset = pos(row.get("min"));
        p.awaitingBlocks = true;
        if (!p.ready) {
            p.ready = true;
            p.cut = Boolean.parseBoolean(row.get("cut"));
            p.originalAt = anchor;
            if (p.near == null) {
                BlockPos min = anchor.offset(p.minOffset);
                p.cx += min.x() + p.size.x() / 2.0;
                p.cy += min.y() + p.size.y() / 2.0;
                p.cz += min.z() + p.size.z() / 2.0;
            } else {
                double mx = p.cx, my = p.cy, mz = p.cz;
                p.stand(p.near);
                p.cx += mx;
                p.cy += my;
                p.cz += mz;
            }
        }
    }

    private static BlockPos pos(String s) {
        String[] v = s.split(",");
        return new BlockPos(Integer.parseInt(v[0]), Integer.parseInt(v[1]), Integer.parseInt(v[2]));
    }

    // --------------------------------------------------------------------- moving

    /** Puts the middle of the underside on a cell. */
    public void stand(BlockPos at) {
        if (action != null) {
            cx = at.x() + 0.5;
            cy = at.y() + 0.5;
            cz = at.z() + 0.5;
            return;
        }
        cx = at.x() - size.x() / 2 + size.x() / 2.0;
        cy = at.y() + size.y() / 2.0;
        cz = at.z() - size.z() / 2 + size.z() / 2.0;
    }

    public void move(double dx, double dy, double dz) {
        cx += dx;
        cy += dy;
        cz += dz;
    }

    public Vec3 centre() {
        return new Vec3(cx, cy, cz);
    }

    void centre(Vec3 v) {
        cx = v.x;
        cy = v.y;
        cz = v.z;
    }

    public boolean ready() {
        return ready;
    }

    public boolean turns() {
        return action == null || turn != null;
    }

    public boolean held() {
        return action == null;
    }

    public Box box() {
        if (action != null) {
            Box b = Ghosts.layer().box();
            return b != null ? b : new Box(at(), at());
        }
        BlockPos min = min();
        return new Box(min, min.offset(size.x() - 1, size.y() - 1, size.z() - 1));
    }

    private BlockPos min() {
        return new BlockPos((int) Math.floor(cx - size.x() / 2.0 + 1e-6), (int) Math.floor(cy - size.y() / 2.0 + 1e-6), (int) Math.floor(cz - size.z() / 2.0 + 1e-6));
    }

    /** Where the server would put the blocks: as paste positions them. */
    public BlockPos anchor() {
        return at();
    }

    /** The position the server is told. */
    private BlockPos at() {
        if (action != null) {
            return new BlockPos((int) Math.floor(cx), (int) Math.floor(cy), (int) Math.floor(cz));
        }
        BlockPos m = min();
        return new BlockPos(m.x() - minOffset.x(), m.y() - minOffset.y(), m.z() - minOffset.z());
    }

    /** Turns about an axis (0 = x, 1 = y, 2 = z). */
    public void rotate(ClientState s, int axis, double degrees) {
        if (!ready) {
            return;
        }
        if (action != null) {
            if (turn != null) {
                turn.accept(axis, degrees);
            }
        } else if (axis == 1 && degrees % 90 == 0) {
            s.action("clipboard_rotate", ActionArgs.create().put("turns", Math.floorMod((int) (degrees / 90), 4)).put("slot", "placement"));
        } else {
            s.action("clipboard_transform", ActionArgs.create().put(axis == 0 ? "rx" : axis == 1 ? "yaw" : "rz", degrees)
                    .put("algorithm", degrees % 90 == 0 ? "nearest" : s.rotateAlgorithm).put("slot", "placement"));
        }
    }

    public void transform(ClientState s, ActionArgs a) {
        if (ready && action == null) {
            s.action("clipboard_transform", a.put("slot", "placement"));
        }
    }

    public void flip(ClientState s, Direction d) {
        if (ready && action == null) {
            s.action("clipboard_flip", ActionArgs.create().put("axis", d.dx != 0 ? "x" : d.dy != 0 ? "y" : "z").put("slot", "placement"));
        }
    }

    /** Down (or up) to the first solid ground under the middle. */
    public void snapToGround() {
        var level = Minecraft.getInstance().level;
        Box b = box();
        int x = (b.min().x() + b.max().x()) / 2, z = (b.min().z() + b.max().z()) / 2;
        var p = new net.minecraft.core.BlockPos.MutableBlockPos();
        for (int y = b.max().y(); y >= level.getMinY(); y--) {
            if (level.getBlockState(p.set(x, y, z)).isSolid()) {
                cy += y + 1 - b.min().y();
                return;
            }
        }
    }

    // --------------------------------------------------------------------- ending

    private boolean air(ClientState s) {
        return builder ? Prefs.get().theme.builderAir : s.pasteAir;
    }

    private boolean keep(ClientState s) {
        return builder ? Prefs.get().theme.builderKeep : s.placeKeep;
    }

    private boolean merge(ClientState s) {
        return !builder && s.placeMerge;
    }

    private ActionArgs commitArgs(ClientState s) {
        if (action != null) {
            return s.seeded(args.apply(at())).put("keep", s.placeKeep);
        }
        ActionArgs a = ActionArgs.create().pos(at()).put("air", air(s)).put("keep", keep(s)).put("merge", merge(s)).put("furniture", builder || s.pasteFurniture)
                .put("entities", builder ? Prefs.get().theme.builderEntities : s.pasteEntities).put("biomes", !builder && s.pasteBiomes);
        if (!builder && s.leavePattern && cut) {
            a.put("leave", s.pattern);
        }
        return a;
    }

    /**
     * @param again  keeps floating for another copy
     * @param select selects the placed blocks
     */
    public void confirm(ClientState s, boolean again, boolean select) {
        if (!ready) {
            return;
        }
        ActionArgs a = commitArgs(s);
        int id = s.action(action != null ? action : "placement_commit", action != null ? a : a.put("again", again).put("select", select));
        if (id < 0) {
            return;
        }
        Ghosts.hold(id);
        s.reseed();
        if (!again) {
            current = null;
            if (action != null && select) {
                Box b = Ghosts.layer().box();
                if (b != null) {
                    s.setPos(1, b.min());
                    s.setPos(2, b.max());
                }
            }
        }
        cut = false;
    }

    public void cancel(ClientState s) {
        if (action == null) {
            s.action("placement_cancel", ActionArgs.create());
        }
        current = null;
    }

    // --------------------------------------------------------------------- drawing

    /** Every frame: the blocks as they would be. */
    public void show(ClientState s) {
        if (!ready) {
            return;
        }
        if (action != null || merge(s)) {
            Ghosts.show(action != null ? action : "placement_commit", commitArgs(s));
            return;
        }
        int now = Ghosts.version("placement");
        if (awaitingBlocks && now != version) {
            version = now;
            awaitingBlocks = false;
        }
        GhostBlocks g = Ghosts.blocks("placement");
        if (!awaitingBlocks && g != null) {
            if (original == null && cut) {
                original = g;
            }
            BlockPos at = at();
            GhostBlocks from = cut ? original : null;
            BlockPos fromAt = originalAt;
            boolean air = air(s), keep = keep(s);
            var level = Minecraft.getInstance().level;
            lastKey = List.of("placement", now, at, air, keep, cut);
            lastLayer = () -> {
                Ghosts.Layer below = from == null ? null : Ghosts.hole(from, fromAt);
                Ghosts.Layer top = Ghosts.place(g, at, air, keep ? level : null, below, s);
                return below == null ? top : Ghosts.over(below, top);
            };
        }
        if (lastKey != null) {
            Ghosts.show(lastKey, lastLayer);
        }
    }
}
