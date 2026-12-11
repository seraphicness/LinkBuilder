package dev.seraphicness.linkbuilder.paper.edit;

import dev.seraphicness.linkbuilder.common.math.BlockPos;
import dev.seraphicness.linkbuilder.paper.world.BlockCodec;
import org.bukkit.World;
import org.bukkit.block.Block;

import java.util.List;
import java.util.function.Consumer;

/** Plays a {@link ChangeSet} backwards (undo) or forwards (redo). */
public final class ReplayJob implements Job {

    private final World world;
    private final ChangeSet set;
    private final boolean undo;
    private final BlockCodec codec;
    private final Consumer<Throwable> onComplete;
    private final ChunkGate gate;
    private java.util.concurrent.CompletableFuture<?> chunks;
    private int index;
    private boolean furnitureDone;

    public ReplayJob(World world, ChangeSet set, boolean undo, BlockCodec codec, Consumer<Throwable> onComplete) {
        this.world = world;
        this.set = set;
        this.undo = undo;
        this.codec = codec;
        this.onComplete = onComplete;
        this.gate = new ChunkGate(world);
    }

    @Override
    public int step(int budget, long deadlineNanos) {
        List<ChangeSet.Change> list = set.changes();
        if (chunks == null) {
            // Load everything the replay touches in parallel, off the main thread.
            chunks = Workers.submit(() -> {
                java.util.Set<Long> keys = new java.util.HashSet<>();
                for (ChangeSet.Change c : list) {
                    BlockPos p = BlockPos.unpack(c.pos());
                    keys.add(org.bukkit.Chunk.getChunkKey(p.x() >> 4, p.z() >> 4));
                }
                new dev.seraphicness.linkbuilder.paper.world.WorldView(world).preload(keys);
                return null;
            });
        }
        if (!chunks.isDone()) {
            return 0;
        }
        gate.reset();
        // Undo removes the edit's furniture before restoring blocks; redo mirrors ApplyJob.
        if (!furnitureDone && undo) {
            List<FurnitureOp> ops = set.furniture();
            for (int i = ops.size() - 1; i >= 0; i--) {
                if (ops.get(i).kind() == FurnitureOp.Kind.ADD) {
                    ops.get(i).backward(codec.craftEngine(), world);
                }
            }
        }
        if (!furnitureDone && !undo) {
            for (FurnitureOp op : set.furniture()) {
                if (op.kind() == FurnitureOp.Kind.REMOVE) {
                    op.forward(codec.craftEngine(), world);
                }
            }
        }
        if (!furnitureDone) {
            set.extras().forEach(e -> e.prepare(undo));
        }
        furnitureDone = true;
        int n = 0;
        while (n < budget && index < list.size()) {
            ChangeSet.Change c = undo ? list.get(list.size() - 1 - index) : list.get(index);
            BlockPos p = BlockPos.unpack(c.pos());
            if (!gate.ready(p.x(), p.z())) {
                return 0;
            }
            index++;
            n++;
            Block block = world.getBlockAt(p.x(), p.y(), p.z());
            if (undo) {
                codec.write(block, c.before(), c.beforeTile());
            } else {
                codec.write(block, c.after(), c.afterTile());
            }
            if ((n & 63) == 0 && System.nanoTime() > deadlineNanos) {
                break;
            }
        }
        if (isDone()) {
            if (undo) {
                for (FurnitureOp op : set.furniture()) {
                    if (op.kind() == FurnitureOp.Kind.REMOVE) {
                        op.backward(codec.craftEngine(), world);
                    }
                }
            } else {
                for (FurnitureOp op : set.furniture()) {
                    if (op.kind() == FurnitureOp.Kind.ADD) {
                        op.forward(codec.craftEngine(), world);
                    }
                }
            }
        }
        return Math.max(n, 1);
    }

    @Override
    public boolean isDone() {
        return furnitureDone && index >= set.changes().size();
    }

    @Override
    public long done() {
        return index;
    }

    @Override
    public long total() {
        return set.changes().size();
    }

    @Override
    public void complete(Throwable error) {
        if (error == null) {
            try {
                set.replayExtras(undo);
            } catch (RuntimeException e) {
                error = e;
            }
        }
        onComplete.accept(error);
    }
}
