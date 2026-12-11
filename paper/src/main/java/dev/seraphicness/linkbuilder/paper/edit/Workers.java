package dev.seraphicness.linkbuilder.paper.edit;

import dev.seraphicness.linkbuilder.common.i18n.Tr;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.TimeUnit;

/**
 * The plugin's worker threads. All computing (rules, masks, noise, resampling), reading and file
 * work runs here; the server thread only commits finished results. One core is left to it.
 */
public final class Workers {

    private static ForkJoinPool pool;
    private static volatile boolean stopping;

    private Workers() {
    }

    public static synchronized void start(int threads) {
        stop();
        stopping = false;
        int n = threads > 0 ? threads : Math.max(1, Runtime.getRuntime().availableProcessors() - 1);
        pool = new ForkJoinPool(n, p -> {
            var t = ForkJoinPool.defaultForkJoinWorkerThreadFactory.newThread(p);
            t.setName("LinkBuilder-" + t.getPoolIndex());
            t.setPriority(Thread.NORM_PRIORITY - 1);
            // Pool threads otherwise see only the system class loader.
            t.setContextClassLoader(Workers.class.getClassLoader());
            return t;
        }, null, true);
    }

    public static synchronized void stop() {
        if (pool != null) {
            stopping = true;
            pool.shutdown();
            try {
                // Let running file writes finish.
                pool.awaitTermination(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            pool = null;
        }
    }

    /**
     * Waits for something the main thread or the chunk system will finish. Workers only: the main
     * thread never waits for a worker that does this, so it cannot deadlock.
     */
    public static <T> T await(CompletableFuture<T> f) {
        while (true) {
            try {
                return f.get(250, TimeUnit.MILLISECONDS);
            } catch (java.util.concurrent.TimeoutException e) {
                if (stopping) {
                    throw new java.util.concurrent.CancellationException(Tr.t("edit.cancelled"));
                }
            } catch (InterruptedException e) {
                throw new java.util.concurrent.CancellationException(Tr.t("edit.cancelled"));
            } catch (ExecutionException e) {
                throw new CompletionException(cause(e));
            }
        }
    }

    public static int threads() {
        return pool.getParallelism();
    }

    /** Parallel streams started inside the work use this pool too. */
    public static <T> CompletableFuture<T> submit(Callable<T> work) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return work.call();
            } catch (RuntimeException e) {
                throw e;
            } catch (Exception e) {
                throw new CompletionException(e);
            }
        }, pool);
    }

    public static Throwable cause(Throwable t) {
        while ((t instanceof CompletionException || t instanceof ExecutionException) && t.getCause() != null) {
            t = t.getCause();
        }
        return t;
    }
}
