package dev.seraphicness.linkbuilder.paper.clipboard;

import dev.seraphicness.linkbuilder.common.math.BlockPos;
import dev.seraphicness.linkbuilder.common.math.Box;
import dev.seraphicness.linkbuilder.paper.ce.CraftEngineBridge;
import dev.seraphicness.linkbuilder.paper.ce.FurnitureSnapshot;
import dev.seraphicness.linkbuilder.paper.edit.ChunkGate;
import dev.seraphicness.linkbuilder.paper.edit.Job;
import dev.seraphicness.linkbuilder.paper.edit.Workers;
import dev.seraphicness.linkbuilder.paper.world.EntityEdit;
import dev.seraphicness.linkbuilder.paper.world.EntityHistory;
import dev.seraphicness.linkbuilder.paper.world.WorldView;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.TileState;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.util.BoundingBox;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.Consumer;
import java.util.stream.IntStream;

/**
 * Reads a box into a {@link Clipboard}. Worker threads read the blocks, one layer each; block
 * entities, furniture and entities follow on the main thread, which is the only one allowed to
 * touch them.
 */
public final class ReadJob implements Job {

    private final World world;
    private final Box box;
    private final BlockPos anchor;
    private final boolean withFurniture, withEntities;
    private final CraftEngineBridge ce;
    private final Consumer<Clipboard> onDone;
    private final Consumer<Throwable> onError;
    private final BlockData[] blocks;
    private final LongAdder read = new LongAdder();
    private final ChunkGate gate;
    private final Map<Integer, BlockState> tiles = new HashMap<>();
    /** Indices of blocks with a block entity. */
    private CompletableFuture<int[]> reading;
    private int tileIndex;
    private Clipboard result;

    public ReadJob(World world, Box box, BlockPos anchor, boolean withFurniture, boolean withEntities, CraftEngineBridge ce,
                   Consumer<Clipboard> onDone, Consumer<Throwable> onError) {
        this.world = world;
        this.box = box;
        this.anchor = anchor;
        this.withFurniture = withFurniture;
        this.withEntities = withEntities;
        this.ce = ce;
        this.onDone = onDone;
        this.onError = onError;
        this.blocks = new BlockData[Math.toIntExact(box.volume())];
        this.gate = new ChunkGate(world);
    }

    private int[] readBlocks() {
        WorldView view = new WorldView(world);
        view.preload(box);
        int sx = box.sizeX(), sz = box.sizeZ();
        return IntStream.range(0, box.sizeY()).parallel().flatMap(ly -> {
            List<Integer> withTile = new ArrayList<>();
            int i = ly * sx * sz, y = box.min().y() + ly;
            for (int z = box.min().z(); z <= box.max().z(); z++) {
                for (int x = box.min().x(); x <= box.max().x(); x++, i++) {
                    blocks[i] = view.data(x, y, z);
                    if (view.hasBlockEntity(x, y, z)) {
                        withTile.add(i);
                    }
                }
            }
            read.add((long) sx * sz);
            return withTile.stream().mapToInt(Integer::intValue);
        }).toArray();
    }

    @Override
    public int step(int budget, long deadlineNanos) throws Exception {
        if (reading == null) {
            reading = Workers.submit(this::readBlocks);
        }
        if (!reading.isDone()) {
            return 0;
        }
        int[] at = reading.get();
        gate.reset();
        int n = 0;
        while (tileIndex < at.length && n < budget) {
            int i = at[tileIndex], sx = box.sizeX(), sz = box.sizeZ();
            BlockPos p = box.min().offset(i % sx, i / sx / sz, i / sx % sz);
            if (!gate.ready(p.x(), p.z())) {
                return 0;
            }
            Block block = world.getBlockAt(p.x(), p.y(), p.z());
            if (block.getState(true) instanceof TileState t) {
                tiles.put(i, t);
                // The block may have changed since the workers read it: keep the pair consistent.
                blocks[i] = t.getBlockData();
            }
            tileIndex++;
            if ((++n & 63) == 0 && System.nanoTime() > deadlineNanos) {
                break;
            }
        }
        if (tileIndex >= at.length) {
            result = new Clipboard(box, anchor, blocks, tiles, furniture(), entities());
        }
        return Math.max(n, 1);
    }

    private List<FurnitureSnapshot> furniture() {
        return !withFurniture ? List.of() : ce.furnitureIn(world, box).stream()
                .map(f -> f.at(f.x() - anchor.x(), f.y() - anchor.y(), f.z() - anchor.z(), f.yaw()))
                .toList();
    }

    private List<Clipboard.EntitySnapshot> entities() {
        List<Clipboard.EntitySnapshot> out = new ArrayList<>();
        if (!withEntities) {
            return out;
        }
        BoundingBox bb = new BoundingBox(box.min().x(), box.min().y(), box.min().z(),
                box.max().x() + 1, box.max().y() + 1, box.max().z() + 1);
        // A little more than the box: entities without a size do not "touch" the side they stand on.
        for (Entity e : world.getNearbyEntities(bb.clone().expand(0.01))) {
            // Riders are saved with their vehicle.
            if (e instanceof Player || e.isInsideVehicle() || ce.furnitureOf(e) != null) {
                continue;
            }
            Location l = EntityEdit.anchor(e);
            if (!bb.contains(l.toVector())) {
                continue;
            }
            try {
                out.add(new Clipboard.EntitySnapshot(EntityHistory.serialize(e), l.getX() - anchor.x(), l.getY() - anchor.y(),
                        l.getZ() - anchor.z(), l.getYaw(), l.getPitch(), e.getUniqueId(), 1));
            } catch (Throwable ignored) {
                // Entities the server refuses to serialise are skipped.
            }
        }
        return out;
    }

    @Override
    public boolean isDone() {
        return result != null;
    }

    @Override
    public long done() {
        return read.sum();
    }

    @Override
    public long total() {
        return blocks.length;
    }

    @Override
    public void complete(Throwable error) {
        if (error != null) {
            onError.accept(error);
        } else {
            onDone.accept(result);
        }
    }
}
