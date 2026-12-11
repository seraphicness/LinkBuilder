package dev.seraphicness.linkbuilder.paper.world;

import dev.seraphicness.linkbuilder.common.i18n.Tr;
import dev.seraphicness.linkbuilder.common.math.BlockPos;
import dev.seraphicness.linkbuilder.common.math.Box;
import dev.seraphicness.linkbuilder.common.math.Transform;
import dev.seraphicness.linkbuilder.paper.clipboard.Clipboard;
import dev.seraphicness.linkbuilder.paper.edit.ChangeSet;
import dev.seraphicness.linkbuilder.paper.session.Region;
import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Biome;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.IntFunction;

/** Biome reading and editing. Minecraft stores one biome per 4×4×4 cell. */
public final class Biomes {

    private Biomes() {
    }

    /** {@code null} if the server has no such biome. */
    public static Biome find(String id) {
        NamespacedKey key = NamespacedKey.fromString(id.contains(":") ? id : "minecraft:" + id);
        return key == null ? null : RegistryAccess.registryAccess().getRegistry(RegistryKey.BIOME).get(key);
    }

    public static Biome parse(String id) {
        Biome b = find(id);
        if (b == null) {
            throw new IllegalArgumentException(Tr.t("operations.unknown_biome", id));
        }
        return b;
    }

    public static List<String> all() {
        return RegistryAccess.registryAccess().getRegistry(RegistryKey.BIOME).stream().map(b -> b.getKey().asString()).sorted().toList();
    }

    /** Corners of the cells a region covers. */
    public static List<int[]> cells(WorldView v, Region reg) {
        Box box = reg.bounds();
        List<int[]> cells = new ArrayList<>();
        for (int x = box.min().x() & ~3; x <= box.max().x(); x += 4) {
            for (int y = Math.max(v.minY(), box.min().y()) & ~3; y <= box.max().y() && y < v.maxY(); y += 4) {
                for (int z = box.min().z() & ~3; z <= box.max().z(); z += 4) {
                    if (reg.isBox() || reg.contains(x + 2, y + 2, z + 2) || reg.contains(x, y, z)) {
                        cells.add(new int[] { x, y, z });
                    }
                }
            }
        }
        return cells;
    }

    /** A biome edit that has not happened yet: {@code redo()} (main thread) does it. {@code null} results keep a cell. */
    public static ChangeSet.Extra change(World world, List<int[]> cells, IntFunction<Biome> to) {
        List<Biome> before = new ArrayList<>(cells.size());
        return new ChangeSet.Extra() {
            @Override
            public void redo() {
                if (before.isEmpty()) {
                    for (int[] p : cells) {
                        before.add(world.getBiome(p[0], p[1], p[2]));
                    }
                }
                set(world, cells, to);
            }

            @Override
            public void undo() {
                set(world, cells, before::get);
            }
        };
    }

    private static void set(World world, List<int[]> cells, IntFunction<Biome> biome) {
        Set<Long> chunks = new LinkedHashSet<>();
        for (int i = 0; i < cells.size(); i++) {
            int[] p = cells.get(i);
            Biome b = biome.apply(i);
            if (b != null) {
                world.setBiome(p[0], p[1], p[2], b);
                chunks.add(((long) (p[0] >> 4) << 32) | ((p[2] >> 4) & 0xFFFFFFFFL));
            }
        }
        chunks.forEach(k -> world.refreshChunk((int) (k >> 32), (int) (long) k));
    }

    /** Biome of every block of a box, in clipboard order. */
    public static Biome[] read(WorldView view, Box box) {
        Map<String, Biome> known = new HashMap<>();
        Biome[] out = new Biome[Math.toIntExact(box.volume())];
        int i = 0;
        for (int y = box.min().y(); y <= box.max().y(); y++) {
            for (int z = box.min().z(); z <= box.max().z(); z++) {
                for (int x = box.min().x(); x <= box.max().x(); x++, i++) {
                    // Four blocks share a cell: look up only the first.
                    out[i] = x > box.min().x() && (x & 3) != 0 ? out[i - 1] : known.computeIfAbsent(view.biome(x, y, z), Biomes::find);
                }
            }
        }
        return out;
    }

    /** The biomes of a clipboard placed at {@code at}; {@code null} if it has none. */
    public static ChangeSet.Extra paste(WorldView view, Clipboard clip, BlockPos at, Transform t) {
        if (clip.biomes() == null) {
            return null;
        }
        Map<BlockPos, Biome> cells = new LinkedHashMap<>();
        for (int i = 0; i < clip.volume(); i++) {
            BlockPos p = at.offset(t.apply(clip.relative(i)));
            if (clip.biomes()[i] != null && view.inWorld(p.y())) {
                cells.put(new BlockPos(p.x() & ~3, p.y() & ~3, p.z() & ~3), clip.biomes()[i]);
            }
        }
        List<Biome> to = List.copyOf(cells.values());
        return cells.isEmpty() ? null
                : change(view.world(), cells.keySet().stream().map(p -> new int[] { p.x(), p.y(), p.z() }).toList(), to::get);
    }
}
