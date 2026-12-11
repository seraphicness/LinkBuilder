package dev.seraphicness.linkbuilder.paper.modules;

import dev.seraphicness.linkbuilder.common.i18n.Tr;
import dev.seraphicness.linkbuilder.common.math.BlockPos;
import dev.seraphicness.linkbuilder.common.math.Box;
import dev.seraphicness.linkbuilder.common.math.Transform;
import dev.seraphicness.linkbuilder.paper.clipboard.Clipboard;
import dev.seraphicness.linkbuilder.paper.edit.Plans;
import dev.seraphicness.linkbuilder.paper.edit.Target;
import dev.seraphicness.linkbuilder.paper.ops.ActionRegistry;
import dev.seraphicness.linkbuilder.paper.ops.Ctx;
import dev.seraphicness.linkbuilder.paper.ops.Editor;
import dev.seraphicness.linkbuilder.paper.world.Capture;
import dev.seraphicness.linkbuilder.paper.world.EntityEdit;
import dev.seraphicness.linkbuilder.paper.world.EntityHistory;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import org.bukkit.block.TileState;
import org.bukkit.block.data.BlockData;
import org.bukkit.craftbukkit.CraftWorld;
import org.bukkit.craftbukkit.block.CraftBlockStates;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** {@code //feature} and {@code //structure}: whatever the world generator can place, data packs included. */
public final class FeatureModule {

    private FeatureModule() {
    }

    public static void register(ActionRegistry r, Editor ed) {
        String cat = "generator";
        r.compute(cat, "feature_list", c -> {
            List<Map<String, String>> rows = new ArrayList<>();
            ids(Registries.FEATURE).forEach(id -> rows.add(Map.of("id", id, "kind", "feature")));
            ids(Registries.STRUCTURE).forEach(id -> rows.add(Map.of("id", id, "kind", "structure")));
            ed.sync().listing(c.player(), "features", rows);
            c.reply().ok(c.args().bool("quiet", false) ? "" : Tr.t("feature.found", rows.size()), rows.size());
        });
        r.compute(cat, "feature_place", c -> feature(c, ed));
        r.compute(cat, "structure_place", c -> structure(c, ed));
    }

    private static <T> Registry<T> registry(ResourceKey<? extends Registry<? extends T>> key) {
        return MinecraftServer.getServer().registryAccess().lookupOrThrow(key);
    }

    public static <T> List<String> ids(ResourceKey<? extends Registry<? extends T>> key) {
        return registry(key).keySet().stream().map(Identifier::toString).sorted().toList();
    }

    private static <T> Holder.Reference<T> find(ResourceKey<? extends Registry<? extends T>> key, String id) {
        Identifier i = Identifier.tryParse(id);
        return (i == null ? java.util.Optional.<Holder.Reference<T>>empty() : FeatureModule.<T>registry(key).get(i))
                .orElseThrow(() -> new IllegalArgumentException(Tr.t("feature.unknown", id)));
    }

    /** On top of the block clicked, or at the position itself with {@code on=false}. */
    private static BlockPos place(Ctx c, Editor ed) {
        if (c.args().has("bx")) {
            BlockPos p = ed.centre(c, null);
            return p.offset(0, 1, 0);
        }
        BlockPos p = c.args().blockPos(null);
        return p == null ? Editor.blockPos(c.player().getLocation()) : c.args().bool("on", true) ? p.offset(0, 1, 0) : p;
    }

    private static void feature(Ctx c, Editor ed) {
        String id = c.args().require("id");
        var feature = find(Registries.FEATURE, id).value();
        BlockPos p = place(c, ed);
        c.view().preload(new Box(p, p).expand(16, 0, 16));
        ServerLevel level = ((CraftWorld) c.world()).getHandle();
        net.minecraft.core.BlockPos at = new net.minecraft.core.BlockPos(p.x(), p.y(), p.z());
        long seed = Editor.seed(c);
        Capture cap = ed.onMain(() -> {
            Capture k = new Capture(level);
            // Features try random spots: some attempts place nothing although there is room.
            for (int i = 0; i < 10 && k.blocks.isEmpty(); i++) {
                long attempt = seed + i;
                k.watchChunks(at, () -> feature.place(k.level, level.getChunkSource().getGenerator(),
                        RandomSource.create(attempt), at));
            }
            return k;
        });
        commit(c, ed, cap, Tr.t("feature.feature", id));
    }

    private static void structure(Ctx c, Editor ed) {
        String id = c.args().require("id");
        Holder.Reference<Structure> structure = find(Registries.STRUCTURE, id);
        BlockPos p = place(c, ed);
        ServerLevel level = ((CraftWorld) c.world()).getHandle();
        ChunkGenerator gen = level.getChunkSource().getGenerator();
        var random = level.getChunkSource().randomState();
        long seed = c.args().has("seed") ? c.args().integer("seed", 0) : Editor.seed(c);
        // Laying out a structure only reads the generator: done here, off the main thread.
        StructureStart start = structure.value().generate(structure, level.dimension(), level.registryAccess(), gen, gen.getBiomeSource(),
                random.createClimateSampler(SamplerContext.EMPTY_UNCACHED), random, level.getStructureTemplateManager(), seed,
                new ChunkPos(p.x() >> 4, p.z() >> 4), 0, level, biome -> true);
        if (!start.isValid()) {
            throw new IllegalArgumentException(Tr.t("feature.no_room", id));
        }
        BoundingBox b = start.getBoundingBox();
        Box box = Box.of(new BlockPos(b.minX(), b.minY(), b.minZ()), new BlockPos(b.maxX(), b.maxY(), b.maxZ()));
        c.view().preload(box.expand(16, 0, 16));
        Capture cap = new Capture(level);
        for (int x = b.minX() >> 4; x <= b.maxX() >> 4; x++) {
            for (int z = b.minZ() >> 4; z <= b.maxZ() >> 4; z++) {
                ChunkPos chunk = new ChunkPos(x, z);
                // One chunk per main-thread visit: a village never holds up a tick.
                ed.onMain(() -> {
                    start.placeInChunk(cap.level, level.structureManager(), gen, RandomSource.create(seed ^ chunk.pack()), new BoundingBox(chunk.getMinBlockX(), level.getMinY(),
                            chunk.getMinBlockZ(), chunk.getMaxBlockX(), level.getMaxY(), chunk.getMaxBlockZ()), chunk);
                    return null;
                });
            }
        }
        commit(c, ed, cap, Tr.t("feature.structure", id));
    }

    private static void commit(Ctx c, Editor ed, Capture cap, String label) {
        if (cap.blocks.isEmpty()) {
            throw new IllegalArgumentException(Tr.t("feature.no_room", label));
        }
        Plans.MapPlan plan = new Plans.MapPlan();
        List<Clipboard.EntitySnapshot> entities = new ArrayList<>();
        ed.onMain(() -> {
            cap.blocks.forEach((p, s) -> {
                BlockData d = s.asBlockData();
                var tile = cap.tiles.get(p);
                org.bukkit.block.BlockState t = tile == null ? null : CraftBlockStates.getBlockState(c.world(), p, s, tile);
                plan.put(new BlockPos(p.getX(), p.getY(), p.getZ()), new Target(d, t instanceof TileState ? t : null));
            });
            for (var e : cap.entities) {
                try {
                    var b = e.getBukkitEntity();
                    var l = EntityEdit.anchor(b);
                    entities.add(new Clipboard.EntitySnapshot(EntityHistory.serialize(b), l.getX(), l.getY(), l.getZ(), l.getYaw(), l.getPitch()));
                } catch (RuntimeException unsupported) {
                    // Placed without it.
                }
            }
            return null;
        });
        Clipboard holder = new Clipboard(new Box(BlockPos.ZERO, BlockPos.ZERO), BlockPos.ZERO, new BlockData[1], Map.of(), List.of(), entities);
        ed.apply(c, label, plan, List.of(), new EntityEdit(c.world()).place(holder, BlockPos.ZERO, Transform.IDENTITY));
    }
}
