package dev.seraphicness.linkbuilder.paper.edit;

import dev.seraphicness.linkbuilder.common.i18n.Tr;
import dev.seraphicness.linkbuilder.common.math.BlockPos;
import dev.seraphicness.linkbuilder.paper.ce.CraftEngineBridge;
import dev.seraphicness.linkbuilder.paper.world.BlockCodec;
import dev.seraphicness.linkbuilder.paper.world.WorldView;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.TileState;
import org.bukkit.block.data.BlockData;
import org.bukkit.craftbukkit.block.CraftBlock;

import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.stream.LongStream;

/**
 * Writes a {@link Plan} into a world and records every real change into a {@link ChangeSet}.
 *
 * <p>All rules, masks and patterns are evaluated on the worker threads first; the main thread only
 * writes the blocks that really change, chunk by chunk.
 *
 * <p>Furniture removals run before the first block and placements after the last, so a
 * moved/pasted furniture lands on the blocks it was copied with.
 */
public final class ApplyJob implements Job {

    private static final int SLICE = 8192;
    /** A brush stamp is computed in well under this, and then lands in the same tick. */
    private static final long SHORT_WAIT_NANOS = 2_000_000;

    /** The real changes of one slice or of the whole edit. */
    private record Edits(long[] pos, Target[] target) {
    }

    private final World world;
    private final WorldView view;
    private final Plan plan;
    private final BlockCodec codec;
    private final ChangeSet changes;
    private final List<FurnitureOp> furniture;
    private final Runnable onStart;
    private final Consumer<ApplyJob> onDone;
    private final Consumer<Throwable> onError;
    private final LongAdder computed = new LongAdder();
    private final ChunkGate gate;
    private volatile boolean cancelled;
    private CompletableFuture<Edits> computing;
    private Edits edits;
    private int index;
    private boolean done;

    /** @param onStart runs on the main thread right before the first change */
    public ApplyJob(World world, Plan plan, BlockCodec codec, ChangeSet changes, List<FurnitureOp> furniture,
                    Runnable onStart, Consumer<ApplyJob> onDone, Consumer<Throwable> onError) {
        this.world = world;
        this.view = new WorldView(world);
        this.plan = plan;
        this.codec = codec;
        this.changes = changes;
        this.furniture = furniture;
        this.onStart = onStart;
        this.onDone = onDone;
        this.onError = onError;
        this.gate = new ChunkGate(world);
    }

    public ChangeSet changes() {
        return changes;
    }

    // ------------------------------------------------------- worker threads

    private Edits compute() {
        long size = plan.size();
        if (size == 0) {
            return new Edits(new long[0], new Target[0]);
        }
        plan.pos(0);
        LongStream slices = LongStream.range(0, (size + SLICE - 1) / SLICE);
        List<Edits> parts = (plan.parallel() ? slices.parallel() : slices.sequential())
                .mapToObj(s -> slice(s * SLICE, Math.min(size, (s + 1) * SLICE))).toList();
        int n = 0;
        for (Edits e : parts) {
            n = Math.addExact(n, e.pos.length);
        }
        long[] pos = new long[n];
        Target[] target = new Target[n];
        int at = 0;
        for (Edits e : parts) {
            System.arraycopy(e.pos, 0, pos, at, e.pos.length);
            System.arraycopy(e.target, 0, target, at, e.pos.length);
            at += e.pos.length;
        }
        return byChunk(pos, target);
    }

    private Edits slice(long from, long to) {
        long[] pos = new long[(int) (to - from)];
        Target[] target = new Target[pos.length];
        int n = 0;
        for (long i = from; i < to; i++) {
            if ((i & 255) == 0 && cancelled) {
                throw new CancellationException(Tr.t("edit.cancelled"));
            }
            long packed = plan.pos(i);
            BlockPos p = BlockPos.unpack(packed);
            if (!view.inWorld(p.y())) {
                continue;
            }
            BlockData current = view.data(p.x(), p.y(), p.z());
            Target t = plan.target(i, p.x(), p.y(), p.z(), current);
            if (t != null && (t.tile() != null || !t.data().equals(current))) {
                pos[n] = packed;
                target[n++] = t;
            }
        }
        computed.add(to - from);
        return new Edits(Arrays.copyOf(pos, n), Arrays.copyOf(target, n));
    }

    /** Groups the changes by chunk, so writing touches one chunk after another. */
    private static Edits byChunk(long[] pos, Target[] target) {
        int n = pos.length;
        long[] key = new long[n];
        boolean sorted = true;
        for (int i = 0; i < n; i++) {
            BlockPos p = BlockPos.unpack(pos[i]);
            key[i] = ((long) (p.x() >> 4) << 32) | ((p.z() >> 4) & 0xFFFFFFFFL);
            sorted &= i == 0 || key[i] >= key[i - 1];
        }
        if (sorted) {
            return new Edits(pos, target);
        }
        // Counting sort by chunk: stable, and there are few chunks compared to blocks.
        long[] distinct = Arrays.stream(key).parallel().distinct().sorted().toArray();
        int[] next = new int[distinct.length + 1];
        int[] bucket = new int[n];
        for (int i = 0; i < n; i++) {
            bucket[i] = i > 0 && key[i] == key[i - 1] ? bucket[i - 1] : Arrays.binarySearch(distinct, key[i]);
            next[bucket[i] + 1]++;
        }
        for (int i = 1; i < next.length; i++) {
            next[i] += next[i - 1];
        }
        long[] p2 = new long[n];
        Target[] t2 = new Target[n];
        for (int i = 0; i < n; i++) {
            int to = next[bucket[i]]++;
            p2[to] = pos[i];
            t2[to] = target[i];
        }
        return new Edits(p2, t2);
    }

    /** What a plan would change, without changing it. Worker threads only. */
    public static void preview(World world, Plan plan, BiConsumer<long[], Target[]> result) {
        Edits e = new ApplyJob(world, plan, null, null, List.of(), null, null, null).compute();
        result.accept(e.pos, e.target);
    }

    // ---------------------------------------------------------- main thread

    @Override
    public int step(int budget, long deadlineNanos) throws Exception {
        CraftEngineBridge ce = codec.craftEngine();
        if (edits == null) {
            if (computing == null) {
                computing = Workers.submit(this::compute);
                try {
                    computing.get(SHORT_WAIT_NANOS, TimeUnit.NANOSECONDS);
                } catch (TimeoutException large) {
                    return 0;
                }
            }
            if (!computing.isDone()) {
                return 0;
            }
            edits = computing.get();
            onStart.run();
            for (FurnitureOp op : furniture) {
                if (op.kind() == FurnitureOp.Kind.REMOVE) {
                    op.forward(ce, world);
                    changes.furniture().add(op);
                }
            }
        }
        gate.reset();
        int n = 0;
        while (n < budget && index < edits.pos.length) {
            BlockPos p = BlockPos.unpack(edits.pos[index]);
            if (!gate.ready(p.x(), p.z())) {
                return 0;
            }
            Target t = edits.target[index];
            index++;
            n++;
            Block block = world.getBlockAt(p.x(), p.y(), p.z());
            BlockData current = block.getBlockData();
            if (t.tile() != null || !t.data().equals(current)) {
                BlockState beforeTile = tileSnapshot(block);
                codec.write(block, t.data(), t.tile());
                changes.changes().add(new ChangeSet.Change(p.pack(), current, beforeTile, t.data(), t.tile()));
            }
            if ((n & 63) == 0 && System.nanoTime() > deadlineNanos) {
                break;
            }
        }
        if (index >= edits.pos.length) {
            for (FurnitureOp op : furniture) {
                if (op.kind() == FurnitureOp.Kind.ADD) {
                    op.forward(ce, world);
                    changes.furniture().add(op);
                }
            }
            done = true;
        }
        return Math.max(n, 1);
    }

    /** Snapshot of the block entity (if any) so undo restores contents, not just the block. */
    static BlockState tileSnapshot(Block block) {
        boolean has = ((CraftBlock) block).getBlockState().hasBlockEntity();
        return has && block.getState(true) instanceof TileState t ? t : null;
    }

    @Override
    public boolean isDone() {
        return done;
    }

    @Override
    public long done() {
        return edits == null ? computed.sum() : index;
    }

    @Override
    public long total() {
        return edits == null ? plan.size() : edits.pos.length;
    }

    @Override
    public void complete(Throwable error) {
        if (error != null) {
            cancelled = true;
            onError.accept(error);
        } else {
            onDone.accept(this);
        }
    }
}
