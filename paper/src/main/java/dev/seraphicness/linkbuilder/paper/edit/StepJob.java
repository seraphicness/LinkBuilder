package dev.seraphicness.linkbuilder.paper.edit;

import dev.seraphicness.linkbuilder.common.math.BlockPos;
import org.bukkit.World;

import java.util.function.Consumer;

/** Visits a list of positions on the main thread within the per-tick budget. */
public final class StepJob implements Job {

    @FunctionalInterface
    public interface Visitor {
        void visit(int index, int x, int y, int z);
    }

    private final long[] positions;
    private final Visitor visitor;
    private final Consumer<Throwable> onComplete;
    private final ChunkGate gate;
    private final int perTick;
    private int index;

    /** @param perTick fixed speed, or 0 for as fast as the budget allows */
    public StepJob(World world, long[] positions, int perTick, Visitor visitor, Consumer<Throwable> onComplete) {
        this.positions = positions;
        this.visitor = visitor;
        this.onComplete = onComplete;
        this.perTick = perTick;
        this.gate = new ChunkGate(world);
    }

    /** Positions already visited. */
    public int index() {
        return index;
    }

    @Override
    public int step(int budget, long deadlineNanos) {
        gate.reset();
        int limit = perTick > 0 ? perTick : budget, n = 0;
        while (n < limit && index < positions.length) {
            BlockPos p = BlockPos.unpack(positions[index]);
            if (!gate.ready(p.x(), p.z())) {
                return 0;
            }
            visitor.visit(index++, p.x(), p.y(), p.z());
            if ((++n & 63) == 0 && System.nanoTime() > deadlineNanos) {
                break;
            }
        }
        // 0 = nothing more this tick.
        return perTick > 0 ? 0 : Math.max(1, n);
    }

    @Override
    public boolean isDone() {
        return index >= positions.length;
    }

    @Override
    public long done() {
        return index;
    }

    @Override
    public long total() {
        return positions.length;
    }

    @Override
    public void complete(Throwable error) {
        onComplete.accept(error);
    }
}
