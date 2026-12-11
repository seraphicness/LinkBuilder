package dev.seraphicness.linkbuilder.paper.edit;

/** Work spread across ticks by the {@link JobRunner}. Steps run on the main thread; heavy parts
 * should be handed to {@link Workers} while {@link #step} returns 0. */
public interface Job {

    /**
     * Does up to {@code budget} units of work, stopping early at {@code deadlineNanos}.
     *
     * @return units actually done; 0 = waiting (workers, chunks), come back next tick
     */
    int step(int budget, long deadlineNanos) throws Exception;

    boolean isDone();

    long done();

    long total();

    /** Called once on the main thread after {@link #isDone()} turns true, or on failure with the error. */
    void complete(Throwable error);
}
