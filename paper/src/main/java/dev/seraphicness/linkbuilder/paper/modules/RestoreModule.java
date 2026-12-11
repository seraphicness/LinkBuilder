package dev.seraphicness.linkbuilder.paper.modules;

import dev.seraphicness.linkbuilder.common.action.ActionArgs;
import dev.seraphicness.linkbuilder.common.i18n.Tr;
import dev.seraphicness.linkbuilder.common.math.BlockPos;
import dev.seraphicness.linkbuilder.common.math.Box;
import dev.seraphicness.linkbuilder.common.math.Transform;
import dev.seraphicness.linkbuilder.paper.ce.FurnitureSnapshot;
import dev.seraphicness.linkbuilder.paper.clipboard.Clipboard;
import dev.seraphicness.linkbuilder.paper.clipboard.ReadJob;
import dev.seraphicness.linkbuilder.paper.edit.FurnitureOp;
import dev.seraphicness.linkbuilder.paper.edit.Plans;
import dev.seraphicness.linkbuilder.paper.edit.Target;
import dev.seraphicness.linkbuilder.paper.edit.Workers;
import dev.seraphicness.linkbuilder.paper.ops.ActionRegistry;
import dev.seraphicness.linkbuilder.paper.ops.Ctx;
import dev.seraphicness.linkbuilder.paper.ops.Editor;
import dev.seraphicness.linkbuilder.paper.session.Region;
import dev.seraphicness.linkbuilder.paper.world.Biomes;
import dev.seraphicness.linkbuilder.paper.world.EntityEdit;
import dev.seraphicness.linkbuilder.paper.world.SideWorlds;
import dev.seraphicness.linkbuilder.paper.world.WorldView;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.block.Biome;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * {@code //regen} and world snapshots ({@code //restore}). Both read from a {@link SideWorlds side
 * world} and then are ordinary edits: masked, undoable, usable as a brush, with CraftEngine blocks
 * and furniture.
 */
public final class RestoreModule {

    private static final DateTimeFormatter NAME = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss");
    private static final Pattern DATE = Pattern.compile("(\\d{4})\\D?(\\d{2})\\D?(\\d{2})(?:\\D?(\\d{2})\\D?(\\d{2})(?:\\D?(\\d{2}))?)?");

    /** A backup: a folder or a zip, anywhere under the snapshot folder. */
    private record Snapshot(String name, Path path, Instant time) {
        boolean zip() {
            return !Files.isDirectory(path);
        }
    }

    private RestoreModule() {
    }

    public static void register(ActionRegistry r, Editor ed, SideWorlds sides) {
        String cat = "restore";
        r.compute(cat, "regen", c -> regen(c, ed, sides));
        r.compute(cat, "snapshot_list", c -> {
            List<Map<String, String>> rows = rows(ed, c.world());
            ed.sync().listing(c.player(), "snapshots", rows);
            String filter = c.args().string("filter", "");
            c.reply().ok(c.args().bool("quiet", false) ? "" : rows.isEmpty() ? Tr.t("restore.no_snapshots", folder(ed)) : Tr.t("restore.snapshots", rows.size()) + "\n"
                    + String.join("\n", rows.stream().map(m -> m.get("id")).filter(n -> n.contains(filter)).limit(20).toList()), rows.size());
        });
        r.compute(cat, "snapshot_create", c -> create(c, ed));
        r.compute(cat, "snapshot_restore", c -> restore(c, ed, sides));
        r.compute(cat, "snapshot_use", c -> {
            Snapshot s = find(ed, c.world(), c.args());
            c.session().setSnapshot(s.name());
            c.reply().ok(Tr.t("restore.using_snapshot", s.name()), 1);
        });
        r.compute(cat, "snapshot_delete", c -> {
            Snapshot s = find(ed, c.world(), ActionArgs.create().put("name", c.args().require("name")));
            try (Stream<Path> all = Files.walk(s.path())) {
                for (Path p : all.sorted(Comparator.reverseOrder()).toList()) {
                    Files.delete(p);
                }
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            ed.sync().listing(c.player(), "snapshots", rows(ed, c.world()));
            c.reply().ok(Tr.t("restore.snapshot_deleted", s.name()), 1);
        });
    }

    // ---------------------------------------------------------------- regen

    private static void regen(Ctx c, Editor ed, SideWorlds sides) {
        ActionArgs a = c.args();
        Region reg = region(c, ed);
        ed.checkVolume(c.player(), reg.volume());
        String text = a.string("seed", "").trim();
        long seed;
        try {
            seed = text.isEmpty() ? c.world().getSeed() : Long.parseLong(text);
        } catch (NumberFormatException words) {
            seed = text.hashCode(); // as in the world creation screen
        }
        SideWorlds.Side side = sides.generated(c.world(), seed);
        try {
            Clipboard clip = readNow(ed, side.world(), reg.bounds(), false, false);
            apply(c, ed, reg, clip, side, Tr.t("restore.regenerate"), a.bool("biomes", false), a.bool("furniture", true), false);
        } finally {
            sides.release(side);
        }
    }

    /** The target, or the whole chunks it touches with {@code chunks=true} ({@code //delchunks}). */
    private static Region region(Ctx c, Editor ed) {
        Region reg = ed.target(c);
        if (!c.args().bool("chunks", false)) {
            return reg;
        }
        Box b = reg.bounds();
        return Region.box(new Box(new BlockPos(b.min().x() & ~15, c.view().minY(), b.min().z() & ~15),
                new BlockPos(b.max().x() | 15, c.view().maxY() - 1, b.max().z() | 15)));
    }

    /** Reads a box of any world and waits for it. Worker threads only. */
    private static Clipboard readNow(Editor ed, World w, Box box, boolean furniture, boolean entities) {
        CompletableFuture<Clipboard> f = new CompletableFuture<>();
        ed.main(() -> ed.runner().submit(UUID.randomUUID(),
                new ReadJob(w, box, box.min(), furniture, entities, ed.ce(), f::complete, f::completeExceptionally)));
        return Workers.await(f);
    }

    /** Puts what a side world has into the real one. */
    private static void apply(Ctx c, Editor ed, Region reg, Clipboard clip, SideWorlds.Side side, String label,
                              boolean biomes, boolean furniture, boolean entities) {
        Box box = reg.bounds();
        Editor.BoundMask mask = ed.mask(c, c.args().string("mask", ""));
        c.view().preload(box);
        var plan = Plans.region(reg, (x, y, z, cur) -> {
            if (!side.has(x, z) || !mask.test(x, y, z)) {
                return null;
            }
            int i = clip.index(x - box.min().x(), y - box.min().y(), z - box.min().z());
            return new Target(clip.block(i), clip.tile(i));
        });
        List<FurnitureOp> ops = new ArrayList<>();
        if (furniture) {
            for (FurnitureOp op : ed.removeFurnitureOps(c.world(), reg)) {
                if (side.has((int) Math.floor(op.snapshot().x()), (int) Math.floor(op.snapshot().z()))) {
                    ops.add(op);
                }
            }
            for (FurnitureSnapshot f : clip.furniture()) {
                double x = box.min().x() + f.x(), y = box.min().y() + f.y(), z = box.min().z() + f.z();
                if (reg.contains((int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z))) {
                    ops.add(new FurnitureOp(FurnitureOp.Kind.ADD, f.at(x, y, z, f.yaw()), null));
                }
            }
        }
        EntityEdit moved = null;
        if (entities) {
            Clipboard now = readNow(ed, c.world(), box, false, true);
            moved = ed.onMain(() -> new EntityEdit(c.world()).take(now)).place(clip, box.min(), Transform.IDENTITY);
        }
        var after = !biomes ? null : biomes(c, reg, side);
        ed.apply(c, label, plan, ops, moved, after);
    }

    private static dev.seraphicness.linkbuilder.paper.edit.ChangeSet.Extra biomes(Ctx c, Region reg, SideWorlds.Side side) {
        WorldView from = new WorldView(side.world());
        from.preload(reg.bounds());
        List<int[]> cells = Biomes.cells(c.view(), reg).stream().filter(p -> side.has(p[0], p[2])).toList();
        List<Biome> to = cells.stream().map(p -> Biomes.find(from.biome(p[0], p[1], p[2]))).toList();
        return cells.isEmpty() ? null : Biomes.change(c.world(), cells, to::get);
    }

    // ------------------------------------------------------------ snapshots

    private static Path folder(Editor ed) {
        return ed.plugin().getDataFolder().toPath().resolve(ed.settings().snapshotDirectory()).normalize();
    }

    /** Newest first. */
    private static List<Snapshot> snapshots(Editor ed, World w) {
        List<Snapshot> out = new ArrayList<>();
        Path root = folder(ed);
        if (Files.isDirectory(root)) {
            scan(root, root, w, out);
        }
        out.sort(Comparator.comparing(Snapshot::time).reversed());
        return out;
    }

    private static void scan(Path root, Path in, World w, List<Snapshot> out) {
        try (Stream<Path> files = Files.list(in)) {
            for (Path p : (Iterable<Path>) files::iterator) {
                String file = p.getFileName().toString();
                boolean dir = Files.isDirectory(p);
                if (dir && in.equals(root) && file.equals(w.getName()) && world(p, w) == null) {
                    scan(root, p, w, out); // WorldEdit's layout: snapshots/<world>/<backup>
                } else if (dir || file.endsWith(".zip")) {
                    out.add(new Snapshot(root.relativize(p).toString().replace('\\', '/'), p, time(p)));
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** When it was taken: the date in its name, else the file's. */
    private static Instant time(Path p) throws IOException {
        LocalDateTime t = date(p.getFileName().toString());
        return t != null ? t.atZone(ZoneId.systemDefault()).toInstant() : Files.getLastModifiedTime(p).toInstant();
    }

    private static LocalDateTime date(String text) {
        Matcher m = DATE.matcher(text);
        if (!m.find()) {
            return null;
        }
        try {
            int[] v = new int[6];
            for (int i = 0; i < 6; i++) {
                v[i] = m.group(i + 1) == null ? 0 : Integer.parseInt(m.group(i + 1));
            }
            return LocalDateTime.of(v[0], v[1], v[2], v[3], v[4], v[5]);
        } catch (java.time.DateTimeException notADate) {
            return null;
        }
    }

    private static List<Map<String, String>> rows(Editor ed, World w) {
        return snapshots(ed, w).stream().map(s -> Map.of("id", s.name(),
                "time", NAME.format(LocalDateTime.ofInstant(s.time(), ZoneId.systemDefault())), "kind", s.zip() ? "zip" : "folder")).toList();
    }

    /** {@code name}, or the newest one ({@code before}/{@code after} a date), or the one chosen with snapshot_use. */
    private static Snapshot find(Editor ed, World w, ActionArgs a) {
        List<Snapshot> all = snapshots(ed, w);
        String name = a.string("name", "");
        for (String bound : new String[] { "before", "after" }) {
            if (a.has(bound)) {
                LocalDateTime t = date(a.require(bound));
                if (t == null) {
                    throw new IllegalArgumentException(Tr.t("restore.date_form"));
                }
                Instant limit = t.atZone(ZoneId.systemDefault()).toInstant();
                boolean before = bound.equals("before");
                Stream<Snapshot> fit = all.stream().filter(s -> before ? s.time().isBefore(limit) : !s.time().isBefore(limit));
                return (before ? fit.max(Comparator.comparing(Snapshot::time)) : fit.min(Comparator.comparing(Snapshot::time)))
                        .orElseThrow(() -> new IllegalArgumentException(Tr.t("restore.no_snapshot_then")));
            }
        }
        if (all.isEmpty()) {
            throw new IllegalArgumentException(Tr.t("restore.no_snapshots", folder(ed)));
        }
        if (name.isEmpty() || name.equals("latest")) {
            return all.getFirst();
        }
        return all.stream().filter(s -> s.name().equals(name)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException(Tr.t("restore.unknown_snapshot", name)));
    }

    /** The folder holding {@code region} of a world inside a backup, or {@code null}. */
    private static Path world(Path root, World w) {
        List<Path> bases = new ArrayList<>(List.of(root, root.resolve(w.getName()), root.resolve(Bukkit.getWorlds().getFirst().getName())));
        try (Stream<Path> files = Files.list(root)) {
            files.filter(Files::isDirectory).forEach(bases::add);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        for (Path b : bases) {
            Path p = b.resolve("dimensions").resolve(w.getKey().getNamespace()).resolve(w.getKey().getKey());
            if (Files.isDirectory(p.resolve("region"))) {
                return p;
            }
        }
        // Backups made before 26.1 keep the overworld at the top and the others in DIM folders.
        String dim = switch (w.getEnvironment()) {
            case NETHER -> "DIM-1";
            case THE_END -> "DIM1";
            default -> "";
        };
        bases.add(1, root.resolve(w.getName()).resolve(dim));
        for (Path b : bases) {
            Path p = dim.isEmpty() || b.endsWith(dim) ? b : b.resolve(dim);
            if (Files.isDirectory(p.resolve("region"))) {
                return p;
            }
        }
        return null;
    }

    private static Set<Long> regions(Box b) {
        Set<Long> out = new HashSet<>();
        for (int x = b.min().x() >> 9; x <= b.max().x() >> 9; x++) {
            for (int z = b.min().z() >> 9; z <= b.max().z() >> 9; z++) {
                out.add(SideWorlds.key(x, z));
            }
        }
        return out;
    }

    private static void restore(Ctx c, Editor ed, SideWorlds sides) {
        ActionArgs a = c.args();
        Region reg = region(c, ed);
        ed.checkVolume(c.player(), reg.volume());
        if (!a.has("name") && !a.has("before") && !a.has("after") && c.session().snapshot() != null) {
            a = ActionArgs.create().put("name", c.session().snapshot());
        }
        Snapshot s = find(ed, c.world(), a);
        SideWorlds.Side side;
        try (FileSystem zip = s.zip() ? FileSystems.newFileSystem(s.path()) : null) {
            Path world = world(zip == null ? s.path() : zip.getPath("/"), c.world());
            if (world == null) {
                throw new IllegalArgumentException(Tr.t("restore.world_not_in_snapshot", c.world().getName(), s.name()));
            }
            side = sides.backup(c.world(), s.name() + "@" + s.time(), world, regions(reg.bounds()));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        try {
            if (reg.bounds().volume() > 0 && !anyChunk(side, reg.bounds())) {
                throw new IllegalArgumentException(Tr.t("restore.area_not_in_snapshot", s.name()));
            }
            boolean furniture = c.args().bool("furniture", true), entities = c.args().bool("entities", false);
            Box box = reg.bounds();
            hold(ed, side.world(), box, true, furniture || entities);
            Clipboard clip;
            try {
                clip = readNow(ed, side.world(), box, furniture, entities);
            } finally {
                hold(ed, side.world(), box, false, false);
            }
            apply(c, ed, reg, clip, side, Tr.t("restore.restore", s.name()), c.args().bool("biomes", false), furniture, entities);
        } finally {
            sides.release(side);
        }
    }

    private static boolean anyChunk(SideWorlds.Side side, Box b) {
        for (int x = b.min().x() & ~15; x <= b.max().x(); x += 16) {
            for (int z = b.min().z() & ~15; z <= b.max().z(); z += 16) {
                if (side.has(x, z)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Keeps chunks loaded while they are read; furniture and entities arrive a moment after the blocks. */
    private static void hold(Editor ed, World w, Box b, boolean on, boolean waitForEntities) {
        if (on) {
            new WorldView(w).preload(b);
        }
        Set<int[]> chunks = new LinkedHashSet<>();
        for (int x = b.min().x() >> 4; x <= b.max().x() >> 4; x++) {
            for (int z = b.min().z() >> 4; z <= b.max().z() >> 4; z++) {
                chunks.add(new int[] { x, z });
            }
        }
        ed.onMain(() -> {
            for (int[] p : chunks) {
                if (on) {
                    w.addPluginChunkTicket(p[0], p[1], ed.plugin());
                } else {
                    w.removePluginChunkTicket(p[0], p[1], ed.plugin());
                }
            }
            return null;
        });
        for (int i = 0; waitForEntities && i < 200; i++) {
            if (ed.onMain(() -> chunks.stream().allMatch(p -> w.getChunkAt(p[0], p[1]).isEntitiesLoaded()))) {
                break;
            }
            pause(50);
        }
        if (waitForEntities) {
            // CraftEngine picks its furniture up one tick after the entities exist.
            pause(150);
        }
    }

    private static void pause(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private static void create(Ctx c, Editor ed) {
        boolean whole = c.args().bool("whole", false);
        Set<Long> regions = whole ? null : regions(ed.target(c).bounds());
        String name = c.args().string("name", "").trim();
        if (name.isEmpty()) {
            name = NAME.format(LocalDateTime.now());
        }
        if (!name.matches("[\\p{L}\\p{N}_. -]{1,64}") || name.startsWith(".")) {
            throw new IllegalArgumentException(Tr.t("restore.bad_name"));
        }
        Path to = folder(ed).resolve(name);
        if (Files.exists(to)) {
            throw new IllegalArgumentException(Tr.t("restore.name_taken", name));
        }
        World w = c.world();
        ed.onMain(() -> {
            w.save(true);
            return null;
        });
        Path from = SideWorlds.path(w), inside = to.resolve("dimensions").resolve(w.getKey().getNamespace()).resolve(w.getKey().getKey());
        long bytes = 0;
        for (String part : SideWorlds.PARTS) {
            bytes += SideWorlds.copy(from.resolve(part), inside.resolve(part), regions);
        }
        ed.sync().listing(c.player(), "snapshots", rows(ed, w));
        c.reply().ok(Tr.t("restore.snapshot_created", name, String.format("%.1f", bytes / 1048576.0)), 1);
    }
}
