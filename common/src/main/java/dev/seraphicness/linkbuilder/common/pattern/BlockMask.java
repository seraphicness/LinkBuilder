package dev.seraphicness.linkbuilder.common.pattern;

import dev.seraphicness.linkbuilder.common.state.BlockStateString;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Which existing blocks an operation may touch: {@code stone,dirt},
 * {@code !air}, {@code oak_stairs[half=top]}, {@code default:palm_log}, {@code *}.
 *
 * <p>An entry without properties matches every state of that block; listed properties must
 * all match. {@code !} in front of the whole list inverts it. {@code *} matches anything
 * except air; an empty mask matches everything.
 */
public final class BlockMask {

    public static final BlockMask ANY = new BlockMask(List.of(), false, true);

    private final List<BlockStateString> entries;
    private final boolean negated;
    private final boolean matchAll;
    private final boolean anyNonAir;

    private BlockMask(List<BlockStateString> entries, boolean negated, boolean matchAll) {
        this.entries = entries;
        this.negated = negated;
        this.matchAll = matchAll;
        this.anyNonAir = entries.stream().anyMatch(e -> e.id().equals("minecraft:*"));
    }

    public static BlockMask parse(String text) {
        if (text == null || text.isBlank()) {
            return ANY;
        }
        String s = text.trim();
        boolean neg = s.startsWith("!");
        if (neg) {
            s = s.substring(1);
        }
        List<BlockStateString> list = new ArrayList<>();
        for (String part : Lists.splitTopLevel(s)) {
            list.add(BlockStateString.parse(part.equals("*") ? "minecraft:*" : part));
        }
        return new BlockMask(list, neg, false);
    }

    public boolean matches(BlockStateString state) {
        if (matchAll) {
            return true;
        }
        boolean hit = false;
        for (BlockStateString e : entries) {
            if (e.id().equals("minecraft:*")) {
                if (!isAir(state.id())) {
                    hit = true;
                    break;
                }
                continue;
            }
            if (!e.id().equals(state.id())) {
                continue;
            }
            boolean all = true;
            for (Map.Entry<String, String> p : e.properties().entrySet()) {
                if (!p.getValue().equals(state.properties().get(p.getKey()))) {
                    all = false;
                    break;
                }
            }
            if (all) {
                hit = true;
                break;
            }
        }
        return hit != negated;
    }

    public boolean isMatchAll() {
        return matchAll;
    }

    public boolean mentionsAnyNonAir() {
        return anyNonAir;
    }

    public static boolean isAir(String id) {
        return id.equals("minecraft:air") || id.equals("minecraft:cave_air") || id.equals("minecraft:void_air");
    }
}
