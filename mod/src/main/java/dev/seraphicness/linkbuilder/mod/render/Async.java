package dev.seraphicness.linkbuilder.mod.render;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Supplier;

/**
 * A value computed on a worker thread whenever its key changes. The render thread never waits:
 * it keeps showing the previous value until the new one is ready.
 */
final class Async<T> {

    static final ExecutorService POOL = Executors.newFixedThreadPool(
            Math.clamp(Runtime.getRuntime().availableProcessors() / 2, 1, 4), r -> {
                Thread t = new Thread(r, "LinkBuilder preview");
                t.setDaemon(true);
                t.setPriority(Thread.NORM_PRIORITY - 1);
                return t;
            });

    private Object key;
    private Object runningKey;
    private CompletableFuture<T> running;
    private T value;

    /** @param work must only use what it captured, not live state; a failure counts as {@code null} */
    T get(Object wanted, Supplier<T> work) {
        if (running != null && running.isDone()) {
            value = running.isCompletedExceptionally() ? null : running.join();
            key = runningKey;
            running = null;
        }
        if (running == null && !wanted.equals(key)) {
            runningKey = wanted;
            running = CompletableFuture.supplyAsync(work, POOL);
        }
        return value;
    }
}
