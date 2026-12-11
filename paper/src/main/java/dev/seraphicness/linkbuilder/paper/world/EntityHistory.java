package dev.seraphicness.linkbuilder.paper.world;

import dev.seraphicness.linkbuilder.paper.edit.ChangeSet;
import io.papermc.paper.entity.EntitySerializationFlag;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.craftbukkit.CraftWorld;
import org.bukkit.craftbukkit.entity.CraftEntity;
import org.bukkit.entity.Entity;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.entity.Player;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Undo support for entity edits: whole-entity snapshots ({@code serializeEntity}, passengers
 * included) restored with their UUID, so later history entries that name the same entity still
 * find it. If a UUID could not be reused, {@link #ALIAS} remembers the replacement.
 */
public final class EntityHistory {

    /** Original UUID → the UUID it had to be respawned with. Main thread only. */
    private static final Map<UUID, UUID> ALIAS = new HashMap<>();

    /** A saved entity: its bytes and where it stood. */
    public record Snap(UUID id, byte[] data, Location at) {
    }

    private EntityHistory() {
    }

    public static byte[] serialize(Entity e) {
        return Bukkit.getUnsafe().serializeEntity(e, EntitySerializationFlag.FORCE, EntitySerializationFlag.PASSENGERS);
    }

    public static Entity deserialize(byte[] data, World w, boolean keepIds) {
        return Bukkit.getUnsafe().deserializeEntity(data, w, keepIds, true);
    }

    /** Adds a deserialized entity and its riders to the world (Bukkit's {@code spawnAt} forgets the riders). */
    public static boolean spawn(Entity e, Location at) {
        net.minecraft.world.entity.Entity h = ((CraftEntity) e).getHandle();
        if (h.getPassengers().isEmpty()) {
            return e.spawnAt(at);
        }
        h.snapTo(at.getX(), at.getY(), at.getZ(), at.getYaw(), at.getPitch());
        h.getSelfAndPassengers().forEach(v -> v.getPassengers().forEach(v::positionRider));
        return ((CraftWorld) at.getWorld()).getHandle().tryAddFreshEntityWithPassengers(h, CreatureSpawnEvent.SpawnReason.CUSTOM);
    }

    public static Snap snap(Entity e) {
        // Paintings and item frames are put back by their cell, not by the middle of the picture.
        return new Snap(e.getUniqueId(), serialize(e), EntityEdit.anchor(e));
    }

    /** The live entity of a snapshot, loading the chunk it was saved in if necessary. */
    public static Entity find(World w, Snap s) {
        UUID id = ALIAS.getOrDefault(s.id(), s.id());
        Entity e = w.getEntity(id);
        if (e == null) {
            for (Entity in : w.getChunkAt(s.at()).getEntities()) {
                if (in.getUniqueId().equals(id)) {
                    return in;
                }
            }
        }
        return e;
    }

    /** Removes an entity and everything riding it; players are only dismounted. */
    public static void remove(Entity e) {
        for (Entity rider : List.copyOf(e.getPassengers())) {
            e.removePassenger(rider);
            if (!(rider instanceof Player)) {
                remove(rider);
            }
        }
        e.remove();
    }

    public static void remove(World w, Snap s) {
        Entity e = find(w, s);
        if (e != null) {
            remove(e);
        }
    }

    public static void restore(World w, Snap s) {
        remove(w, s);
        w.getChunkAt(s.at());
        if (spawn(deserialize(s.data(), w, true), s.at())) {
            ALIAS.remove(s.id());
            return;
        }
        // UUID in use elsewhere (e.g. another world): respawn under a new one and remember it.
        Entity e = deserialize(s.data(), w, false);
        if (spawn(e, s.at())) {
            ALIAS.put(s.id(), e.getUniqueId());
        }
    }

    /** before = null: the entity was created; after = null: it was removed. */
    public static ChangeSet.Extra change(World w, Snap before, Snap after) {
        return new ChangeSet.Extra() {
            @Override
            public void prepare(boolean undo) {
                // Out of the way while blocks change, so item frames never pop off their wall.
                Snap present = undo ? after : before;
                if (present != null) {
                    remove(w, present);
                }
            }

            @Override
            public void undo() {
                if (before != null) {
                    restore(w, before);
                }
            }

            @Override
            public void redo() {
                if (after != null) {
                    restore(w, after);
                }
            }
        };
    }
}
