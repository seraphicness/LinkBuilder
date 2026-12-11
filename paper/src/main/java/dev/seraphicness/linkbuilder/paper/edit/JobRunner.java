package dev.seraphicness.linkbuilder.paper.edit;

import dev.seraphicness.linkbuilder.common.i18n.Tr;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Level;

/**
 * Runs {@link Job}s on the main thread within a per-tick time and block budget, so a
 * million-block fill takes a few seconds instead of freezing the server.
 *
 * <p>Each player has a queue: their jobs run in order (a paste after a copy sees the copy),
 * while different players' jobs share each tick's budget fairly.
 */
public final class JobRunner {

    public interface ProgressListener {
        void progress(UUID owner, Job job, long done, long total);
    }

    private final Plugin plugin;
    private int blocksPerTick;
    private long nanosPerTick;
    private final ProgressListener progress;
    private final Map<UUID, Deque<Job>> queues = new HashMap<>();
    private BukkitTask task;
    private int tickCounter;

    public JobRunner(Plugin plugin, int blocksPerTick, int millisPerTick, ProgressListener progress) {
        this.plugin = plugin;
        this.blocksPerTick = Math.max(256, blocksPerTick);
        this.nanosPerTick = Math.max(1, millisPerTick) * 1_000_000L;
        this.progress = progress;
    }

    /** Applies new budgets (config reload). */
    public void configure(int blocksPerTick, int millisPerTick) {
        this.blocksPerTick = Math.max(256, blocksPerTick);
        this.nanosPerTick = Math.max(1, millisPerTick) * 1_000_000L;
    }

    public void start() {
        task = plugin.getServer().getScheduler().runTaskTimer(plugin, this::tick, 1L, 1L);
    }

    public void stop() {
        if (task != null) {
            task.cancel();
        }
        List.copyOf(queues.keySet()).forEach(this::cancel);
    }

    public void submit(UUID owner, Job job) {
        queues.computeIfAbsent(owner, k -> new ArrayDeque<>()).add(job);
    }

    public boolean isBusy(UUID owner) {
        Deque<Job> q = queues.get(owner);
        return q != null && !q.isEmpty();
    }

    /** Drops a player's jobs; each is told, so edits in flight are recorded and entities put back. */
    public void cancel(UUID owner) {
        Deque<Job> q = queues.remove(owner);
        if (q == null) {
            return;
        }
        for (Job job : q) {
            try {
                job.complete(new java.util.concurrent.CancellationException(Tr.t("edit.cancelled")));
            } catch (Throwable t) {
                plugin.getLogger().log(Level.WARNING, "Cancelling an edit job failed", t);
            }
        }
    }

    private void tick() {
        if (queues.isEmpty()) {
            return;
        }
        tickCounter++;
        long deadline = System.nanoTime() + nanosPerTick;
        List<UUID> owners = new ArrayList<>(queues.keySet());
        int share = Math.max(256, blocksPerTick / owners.size());
        for (UUID owner : owners) {
            Deque<Job> q = queues.get(owner);
            if (q == null || q.isEmpty()) {
                queues.remove(owner);
                continue;
            }
            int left = share;
            while (left > 0 && !q.isEmpty() && System.nanoTime() < deadline) {
                Job job = q.peek();
                try {
                    int n = job.step(left, deadline);
                    left -= n;
                    if (job.isDone()) {
                        q.poll();
                        job.complete(null);
                    } else if (tickCounter % 10 == 0) {
                        progress.progress(owner, job, job.done(), job.total());
                    }
                    if (n == 0 && !job.isDone()) {
                        break;
                    }
                } catch (Throwable thrown) {
                    Throwable t = Workers.cause(thrown);
                    q.remove(job);
                    if (!(t instanceof IllegalArgumentException || t instanceof IllegalStateException)) {
                        plugin.getLogger().log(Level.WARNING, "Edit job failed", t);
                    }
                    try {
                        job.complete(t);
                    } catch (Throwable ignored) {
                        // Reporting the failure must not kill the runner.
                    }
                }
            }
            if (q.isEmpty()) {
                queues.remove(owner);
            }
        }
        for (Iterator<Map.Entry<UUID, Deque<Job>>> it = queues.entrySet().iterator(); it.hasNext(); ) {
            if (it.next().getValue().isEmpty()) {
                it.remove();
            }
        }
    }
}
