package dev.seraphicness.linkbuilder.paper.edit;

import dev.seraphicness.linkbuilder.common.math.BlockPos;
import org.bukkit.Bukkit;

import java.util.function.Consumer;

/** Visits positions at given times, in ticks after the first step. */
public final class TimedJob implements Job {

    private final long[] positions;
    private final double[] ticks;
    private final StepJob.Visitor visitor;
    private final Consumer<Throwable> onComplete;
    private int index;
    private int start = -1;

    /** @param ticks ascending */
    public TimedJob(long[] positions, double[] ticks, StepJob.Visitor visitor, Consumer<Throwable> onComplete) {
        this.positions = positions;
        this.ticks = ticks;
        this.visitor = visitor;
        this.onComplete = onComplete;
    }

    public int index() {
        return index;
    }

    @Override
    public int step(int budget, long deadlineNanos) {
        if (start < 0) {
            start = Bukkit.getCurrentTick();
        }
        int now = Bukkit.getCurrentTick() - start;
        for (int n = 0; n < budget && index < positions.length && ticks[index] <= now; n++) {
            BlockPos p = BlockPos.unpack(positions[index]);
            visitor.visit(index++, p.x(), p.y(), p.z());
            if ((n & 63) == 63 && System.nanoTime() > deadlineNanos) {
                break;
            }
        }
        return 0;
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
