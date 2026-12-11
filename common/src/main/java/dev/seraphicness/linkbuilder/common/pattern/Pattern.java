package dev.seraphicness.linkbuilder.common.pattern;

import java.util.ArrayList;
import java.util.List;

/**
 * Weighted block palette: {@code stone}, {@code 70%stone,30%andesite},
 * {@code default:palm_log[axis=y],2%default:palm_leaves}.
 *
 * <p>Picks are a pure function of position and seed, so re-running an operation, previewing
 * it and undoing/redoing it always produce the same blocks.
 */
public final class Pattern {

    public record Entry(String state, double weight) {
    }

    private final List<Entry> entries;
    private final double total;

    private Pattern(List<Entry> entries) {
        this.entries = List.copyOf(entries);
        double t = 0;
        for (Entry e : entries) {
            t += e.weight;
        }
        this.total = t;
    }

    public static Pattern single(String state) {
        return new Pattern(List.of(new Entry(state, 1)));
    }

    public static Pattern parse(String text) {
        List<Entry> list = new ArrayList<>();
        for (String part : Lists.splitTopLevel(text)) {
            double weight = 1;
            String state = part;
            int pct = part.indexOf('%');
            int bracket = part.indexOf('[');
            int bar = part.indexOf('|');
            if (pct > 0 && (bracket < 0 || pct < bracket) && (bar < 0 || pct < bar)) {
                try {
                    weight = Double.parseDouble(part.substring(0, pct).trim());
                    state = part.substring(pct + 1).trim();
                } catch (NumberFormatException ignored) {
                    // Not a weight prefix; treat the whole thing as a state.
                }
            }
            if (weight > 0 && !state.isEmpty()) {
                list.add(new Entry(state, weight));
            }
        }
        if (list.isEmpty()) {
            throw new IllegalArgumentException("Empty pattern: '" + text + "'");
        }
        return new Pattern(list);
    }

    public List<Entry> entries() {
        return entries;
    }

    public boolean isSingle() {
        return entries.size() == 1;
    }

    public int pickIndex(int x, int y, int z, long seed) {
        if (entries.size() == 1) {
            return 0;
        }
        double r = unit(hash(x, y, z, seed)) * total;
        for (int i = 0; i < entries.size(); i++) {
            r -= entries.get(i).weight;
            if (r < 0) {
                return i;
            }
        }
        return entries.size() - 1;
    }

    public String pick(int x, int y, int z, long seed) {
        return entries.get(pickIndex(x, y, z, seed)).state;
    }

    static long hash(int x, int y, int z, long seed) {
        long h = seed ^ 0x9E3779B97F4A7C15L;
        h ^= x * 0xBF58476D1CE4E5B9L;
        h = Long.rotateLeft(h, 31) ^ (y * 0x94D049BB133111EBL);
        h = Long.rotateLeft(h, 27) ^ (z * 0xD6E8FEB86659FD93L);
        h ^= h >>> 33;
        h *= 0xFF51AFD7ED558CCDL;
        h ^= h >>> 33;
        h *= 0xC4CEB9FE1A85EC53L;
        h ^= h >>> 33;
        return h;
    }

    static double unit(long h) {
        return (h >>> 11) * 0x1.0p-53;
    }

    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder();
        for (Entry e : entries) {
            if (!sb.isEmpty()) {
                sb.append(',');
            }
            if (entries.size() > 1) {
                sb.append(e.weight).append('%');
            }
            sb.append(e.state);
        }
        return sb.toString();
    }
}
