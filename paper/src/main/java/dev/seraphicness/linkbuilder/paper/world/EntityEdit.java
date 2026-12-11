package dev.seraphicness.linkbuilder.paper.world;

import dev.seraphicness.linkbuilder.common.math.BlockPos;
import dev.seraphicness.linkbuilder.common.math.Transform;
import dev.seraphicness.linkbuilder.paper.clipboard.Clipboard;
import dev.seraphicness.linkbuilder.paper.edit.ChangeSet;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.decoration.HangingEntity;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.BlockFace;
import org.bukkit.craftbukkit.entity.CraftEntity;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Hanging;
import org.bukkit.entity.ItemFrame;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.Transformation;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The plain-entity half of a block edit (paste, cut, move, transform…): armour stands, item
 * frames, displays, mobs. Entities are taken out when the edit starts, put down when its blocks
 * are in place, and recorded in the same history entry, so one undo reverts all of it.
 */
public final class EntityEdit {

    private record Placement(Clipboard clip, BlockPos at, Transform t) {
    }

    private final World world;
    private boolean lifted;
    private final List<Placement> placements = new ArrayList<>();
    /** Originals leaving the world, by UUID (cut, move, transform). */
    private final Map<UUID, EntityHistory.Snap> taken = new HashMap<>();

    public EntityEdit(World world) {
        this.world = world;
    }

    public EntityEdit place(Clipboard clip, BlockPos at, Transform t) {
        if (!clip.entities().isEmpty()) {
            placements.add(new Placement(clip, at, t));
        }
        return this;
    }

    /** Takes the live originals of a freshly read clipboard. They leave the world in {@link #lift}. */
    public EntityEdit take(Clipboard clip) {
        for (Clipboard.EntitySnapshot s : clip.entities()) {
            Entity e = s.id() == null ? null : world.getEntity(s.id());
            if (e != null) {
                taken.put(s.id(), EntityHistory.snap(e));
            }
        }
        return this;
    }

    /** Takes the originals out, right before the first block changes. */
    public void lift() {
        lifted = true;
        taken.values().forEach(s -> EntityHistory.remove(world, s));
    }

    /** Finishes the edit after its blocks; a failed edit puts the originals back. */
    public void finish(ChangeSet set, boolean ok) {
        if (!lifted) {
            return;
        }
        Map<UUID, EntityHistory.Snap> left = new HashMap<>(taken);
        if (ok) {
            for (Placement p : placements) {
                for (Clipboard.EntitySnapshot s : p.clip().entities()) {
                    EntityHistory.Snap before = s.id() == null ? null : left.get(s.id());
                    Entity e = spawn(world, s, p.at(), p.t(), before != null);
                    if (e != null) {
                        left.remove(s.id());
                        set.extras().add(EntityHistory.change(world, before, EntityHistory.snap(e)));
                    } else if (before != null) {
                        left.remove(s.id());
                        EntityHistory.restore(world, before);
                    }
                }
            }
        }
        for (EntityHistory.Snap s : left.values()) {
            if (ok) {
                set.extras().add(EntityHistory.change(world, s, null));
            } else {
                EntityHistory.restore(world, s);
            }
        }
    }

    /**
     * Where an entity is anchored: its position, or for paintings and item frames the centre of
     * the block cell they hang in (their position is the picture's centre, which may be between
     * cells).
     */
    public static Location anchor(Entity e) {
        Location l = e.getLocation();
        if (((CraftEntity) e).getHandle() instanceof HangingEntity h) {
            l.set(h.getPos().getX() + 0.5, h.getPos().getY() + 0.5, h.getPos().getZ() + 0.5);
        }
        return l;
    }

    /** Spawns one clipboard entity through a transform; {@code null} if the server refuses it. */
    public static Entity spawn(World world, Clipboard.EntitySnapshot s, BlockPos at, Transform t, boolean keepId) {
        Entity e;
        try {
            e = EntityHistory.deserialize(s.data(), world, keepId);
        } catch (RuntimeException unsupported) {
            return null;
        }
        double[] q = t.apply(s.x() - 0.5, s.z() - 0.5);
        Location to = new Location(world, at.x() + q[0] + 0.5, at.y() + s.y(), at.z() + q[1] + 0.5,
                Location.normalizeYaw(t.applyYaw(s.yaw())), s.pitch());
        if (e instanceof Hanging hanging) {
            hang(hanging, to, t.mirrorX() ^ t.mirrorZ());
        }
        if (s.scale() != 1 && e instanceof Display d) {
            Transformation tr = d.getTransformation();
            tr.getScale().mul(s.scale());
            tr.getTranslation().mul(s.scale());
            d.setTransformation(tr);
        }
        world.getChunkAt(to);
        if (!EntityHistory.spawn(e, to)) {
            return null;
        }
        if (e instanceof LivingEntity living) {
            living.setRotation(to.getYaw(), to.getPitch());
            living.setBodyYaw(to.getYaw());
        }
        return e;
    }

    private static void hang(Hanging e, Location to, boolean mirrored) {
        HangingEntity h = (HangingEntity) ((CraftEntity) e).getHandle();
        BlockFace face = e.getFacing();
        if (face == BlockFace.UP || face == BlockFace.DOWN) {
            // Lying on a floor/ceiling: turn the item itself (45° steps, maps 90°).
            if (e instanceof ItemFrame f) {
                int step = f.getItem().getType() == org.bukkit.Material.FILLED_MAP ? 90 : 45;
                int turns = Math.round(to.getYaw() / step) * (face == BlockFace.UP ? 1 : -1);
                f.setRotation(org.bukkit.Rotation.values()[Math.floorMod(f.getRotation().ordinal() + turns, 8)]);
            }
            to.setYaw(0);
            return;
        }
        Direction dir = Direction.fromYRot(to.getYaw());
        e.setFacingDirection(BlockFace.valueOf(dir.name()), true);
        to.setYaw(dir.toYRot());
        if (mirrored) {
            // Even-width paintings sit half a block to one side of their cell: mirror that side too.
            Direction side = dir.getCounterClockWise();
            double off = (h.getX() - h.getPos().getX() - 0.5) * side.getStepX() + (h.getZ() - h.getPos().getZ() - 0.5) * side.getStepZ();
            int shift = (int) -Math.rint(off * 2);
            to.add(side.getStepX() * shift, 0, side.getStepZ() * shift);
        }
    }
}
