package dev.seraphicness.linkbuilder.paper.view;

import ca.spottedleaf.moonrise.common.util.MoonriseConstants;
import ca.spottedleaf.moonrise.patches.chunk_system.player.RegionizedPlayerChunkLoader;
import ca.spottedleaf.moonrise.patches.chunk_system.util.ParallelSearchRadiusIteration;
import it.unimi.dsi.fastutil.longs.LongArrays;
import org.bukkit.craftbukkit.entity.CraftPlayer;
import org.bukkit.entity.Player;
import sun.misc.Unsafe;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Arrays;

/**
 * A render distance for single players, beyond the server's view distance and beyond Paper's limit of 32.
 *
 * <p>The chunk loader keeps the distances of each player, checked only by their setters, and looks up the
 * order in which to load chunks in tables made for the limit. Longer tables are put in place once, before
 * any world exists; their new rows are filled when somebody first asks for such a distance. Raising the
 * server's own limit instead would make it track every player over the whole range.
 *
 * <p>Simulation distance is not touched: the extra chunks are loaded and sent, not ticked.
 */
public final class ViewDistance {

    /** What a client can use: it reports and receives distances as a signed byte. */
    public static final int MAX = 127;

    private static long[][] search, euclidean;
    private static Method order;

    private ViewDistance() {
    }

    /** Call while the plugin loads: later the old tables may already be compiled into the loader. */
    @SuppressWarnings("removal")
    public static void install() throws ReflectiveOperationException {
        Field theUnsafe = Unsafe.class.getDeclaredField("theUnsafe");
        theUnsafe.setAccessible(true);
        Unsafe unsafe = (Unsafe) theUnsafe.get(null);
        Method m = ParallelSearchRadiusIteration.class.getDeclaredMethod("generateBFSOrder", int.class);
        m.setAccessible(true);
        long[][] s = replace(unsafe, "SEARCH_RADIUS_ITERATION_LIST"), e = replace(unsafe, "EUCLIDEAN_RADIUS_ITERATION_LIST");
        if (ParallelSearchRadiusIteration.getEuclideanIteration(MAX + 3) != null || ParallelSearchRadiusIteration.getSearchIteration(MAX + 3) != null) {
            return; // a server started with a higher limit has them already
        }
        order = m;
        search = s;
        euclidean = e;
    }

    @SuppressWarnings({ "removal", "deprecation" })
    private static long[][] replace(Unsafe unsafe, String name) throws ReflectiveOperationException {
        Field f = ParallelSearchRadiusIteration.class.getDeclaredField(name);
        f.setAccessible(true);
        long[][] old = (long[][]) f.get(null);
        long[][] longer = Arrays.copyOf(old, Math.max(old.length, MAX + 4));
        unsafe.putObjectVolatile(unsafe.staticFieldBase(f), unsafe.staticFieldOffset(f), longer);
        return longer;
    }

    /** The highest distance this server can give. */
    public static int limit() {
        return order != null ? MAX : Math.min(MAX, MoonriseConstants.MAX_VIEW_DISTANCE);
    }

    /**
     * Main thread only.
     *
     * @param chunks 0 = the server's own distance again
     * @return the distance now in effect
     */
    public static int set(Player player, int chunks) throws ReflectiveOperationException {
        int d = chunks <= 0 ? -1 : Math.clamp(chunks, 2, limit());
        if (d > 0) {
            // Loading reaches one chunk further than sending, and looks one further still.
            for (int r = d; r <= d + 3; r++) {
                fill(r);
            }
        }
        ((CraftPlayer) player).getHandle().moonrise$getViewDistanceHolder().updateViewDistance(old ->
                new RegionizedPlayerChunkLoader.ViewDistances(old.tickViewDistance(), d < 0 ? -1 : d + 1, d));
        return d < 0 ? player.getWorld().getSendViewDistance() : d;
    }

    private static void fill(int r) throws ReflectiveOperationException {
        if (order == null || r >= euclidean.length || euclidean[r] != null) {
            return;
        }
        long[] bfs = (long[]) order.invoke(null, r), near = bfs.clone();
        LongArrays.parallelQuickSort(near, (a, b) -> Long.compare(square(a), square(b)));
        search[r] = bfs;
        euclidean[r] = near;
    }

    private static long square(long key) {
        long x = (int) key, z = (int) (key >>> 32);
        return x * x + z * z;
    }
}
