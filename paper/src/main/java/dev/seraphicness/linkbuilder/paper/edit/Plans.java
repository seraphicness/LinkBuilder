package dev.seraphicness.linkbuilder.paper.edit;

import dev.seraphicness.linkbuilder.common.math.BlockPos;
import dev.seraphicness.linkbuilder.common.math.Box;
import dev.seraphicness.linkbuilder.common.voxel.VoxelSet;
import org.bukkit.block.data.BlockData;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Ready-made {@link Plan}s. */
public final class Plans {

    @FunctionalInterface
    public interface Rule {
        /**
         * Called from several threads at once.
         *
         * @return target for {@code (x,y,z)} given its current state, or {@code null} to keep
         */
        Target apply(int x, int y, int z, BlockData current);
    }

    private Plans() {
    }

    /** Every position of a box, in y-z-x order, decided by a rule. */
    public static Plan box(Box box, Rule rule) {
        int sx = box.sizeX(), sz = box.sizeZ();
        BlockPos min = box.min();
        return new Plan() {
            public long size() {
                return box.volume();
            }

            public long pos(long i) {
                long rest = i / sx;
                return min.offset((int) (i % sx), (int) (rest / sz), (int) (rest % sz)).pack();
            }

            public Target target(long i, int x, int y, int z, BlockData current) {
                return rule.apply(x, y, z, current);
            }
        };
    }

    /** Every cell of a selection region. */
    public static Plan region(dev.seraphicness.linkbuilder.paper.session.Region region, Rule rule) {
        return region.isBox() ? box(region.bounds(), rule) : ofArray(region.packedPositions(), rule);
    }

    /** Every position of a voxel set, offset into the world. */
    public static Plan voxels(VoxelSet set, int ox, int oy, int oz, Rule rule) {
        long[] packed = new long[set.size()];
        int[] i = { 0 };
        set.forEach((x, y, z) -> packed[i[0]++] = new BlockPos(x + ox, y + oy, z + oz).pack());
        return ofArray(packed, rule);
    }

    public static Plan ofArray(long[] packed, Rule rule) {
        return new Plan() {
            public long size() {
                return packed.length;
            }

            public long pos(long i) {
                return packed[(int) i];
            }

            public Target target(long i, int x, int y, int z, BlockData current) {
                return rule.apply(x, y, z, current);
            }
        };
    }

    /** Several plans that share no position, as one. */
    public static Plan concat(List<? extends Plan> parts) {
        long[] start = new long[parts.size() + 1];
        for (int i = 0; i < parts.size(); i++) {
            start[i + 1] = start[i] + parts.get(i).size();
        }
        return new Plan() {
            private int part(long i) {
                int k = Arrays.binarySearch(start, i);
                if (k < 0) {
                    return -k - 2;
                }
                // Empty parts share their start with the next one: take the last.
                while (start[k + 1] == i) {
                    k++;
                }
                return k;
            }

            public long size() {
                return start[parts.size()];
            }

            public long pos(long i) {
                int k = part(i);
                return parts.get(k).pos(i - start[k]);
            }

            public Target target(long i, int x, int y, int z, BlockData current) {
                int k = part(i);
                return parts.get(k).target(i - start[k], x, y, z, current);
            }
        };
    }

    @FunctionalInterface
    public interface Filter {
        boolean test(int x, int y, int z, BlockData current);
    }

    /** The same plan, leaving positions that fail the filter alone. */
    public static Plan filter(Plan plan, Filter filter) {
        return new Plan() {
            public long size() {
                return plan.size();
            }

            public long pos(long i) {
                return plan.pos(i);
            }

            public Target target(long i, int x, int y, int z, BlockData current) {
                return filter.test(x, y, z, current) ? plan.target(i, x, y, z, current) : null;
            }

            public boolean parallel() {
                return plan.parallel();
            }
        };
    }

    /** The same plan, evaluated on one worker in order. */
    public static Plan sequential(Plan plan) {
        return new Plan() {
            public long size() {
                return plan.size();
            }

            public long pos(long i) {
                return plan.pos(i);
            }

            public Target target(long i, int x, int y, int z, BlockData current) {
                return plan.target(i, x, y, z, current);
            }

            public boolean parallel() {
                return false;
            }
        };
    }

    /**
     * Explicit targets. Later puts overwrite earlier ones, so "clear source, write target" just
     * works. Filled by one thread, then read by many.
     */
    public static final class MapPlan implements Plan {
        private LinkedHashMap<Long, Target> targets = new LinkedHashMap<>();
        private volatile long[] positions;
        private Target[] values;

        public void put(BlockPos pos, Target target) {
            targets.put(pos.pack(), target);
        }

        public boolean has(BlockPos pos) {
            return targets.containsKey(pos.pack());
        }

        public void putIfAbsent(BlockPos pos, Target target) {
            targets.putIfAbsent(pos.pack(), target);
        }

        public void forEach(java.util.function.BiConsumer<BlockPos, Target> action) {
            targets.forEach((p, t) -> action.accept(BlockPos.unpack(p), t));
        }

        public synchronized long size() {
            return positions != null ? positions.length : targets.size();
        }

        private synchronized void freeze() {
            if (positions != null) {
                return;
            }
            long[] p = new long[targets.size()];
            Target[] v = new Target[p.length];
            int i = 0;
            for (Map.Entry<Long, Target> e : targets.entrySet()) {
                p[i] = e.getKey();
                v[i++] = e.getValue();
            }
            targets = null;
            values = v;
            positions = p;
        }

        public long pos(long i) {
            if (positions == null) {
                freeze();
            }
            return positions[(int) i];
        }

        public Target target(long i, int x, int y, int z, BlockData current) {
            return values[(int) i];
        }
    }
}
