package dev.seraphicness.linkbuilder.paper.edit;

import org.bukkit.World;

import java.util.concurrent.CompletableFuture;

/** Makes a main-thread job wait for a chunk instead of loading it on the main thread. */
public final class ChunkGate {

    private final World world;
    private int cx, cz;
    private boolean open;
    private CompletableFuture<?> loading;

    public ChunkGate(World world) {
        this.world = world;
    }

    /** Call at the start of every step: chunks may have been unloaded since the last tick. */
    public void reset() {
        open = false;
    }

    /** @return false when the chunk is being loaded; try again next tick */
    public boolean ready(int x, int z) {
        int nx = x >> 4, nz = z >> 4;
        if (open && nx == cx && nz == cz) {
            return true;
        }
        if (!world.isChunkLoaded(nx, nz)) {
            if (loading == null) {
                loading = world.getChunkAtAsync(nx, nz);
            }
            if (!loading.isDone()) {
                return false;
            }
        }
        loading = null;
        cx = nx;
        cz = nz;
        open = true;
        return true;
    }
}
