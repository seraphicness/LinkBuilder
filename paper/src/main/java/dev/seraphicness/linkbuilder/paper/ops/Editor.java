package dev.seraphicness.linkbuilder.paper.ops;

import dev.seraphicness.linkbuilder.common.i18n.Tr;
import dev.seraphicness.linkbuilder.common.action.ActionArgs;
import dev.seraphicness.linkbuilder.common.mask.Mask;
import dev.seraphicness.linkbuilder.common.math.BlockPos;
import dev.seraphicness.linkbuilder.common.math.Box;
import dev.seraphicness.linkbuilder.common.math.Transform;
import dev.seraphicness.linkbuilder.common.pattern.Pattern;
import dev.seraphicness.linkbuilder.common.shape.ShapeGenerator;
import dev.seraphicness.linkbuilder.common.shape.ShapeSpec;
import dev.seraphicness.linkbuilder.common.shape.ShapeType;
import dev.seraphicness.linkbuilder.common.voxel.VoxelSet;
import dev.seraphicness.linkbuilder.paper.Settings;
import dev.seraphicness.linkbuilder.paper.ce.CraftEngineBridge;
import dev.seraphicness.linkbuilder.paper.ce.FurnitureSnapshot;
import dev.seraphicness.linkbuilder.paper.clipboard.Clipboard;
import dev.seraphicness.linkbuilder.paper.clipboard.ReadJob;
import dev.seraphicness.linkbuilder.paper.edit.ApplyJob;
import dev.seraphicness.linkbuilder.paper.edit.ChangeSet;
import dev.seraphicness.linkbuilder.paper.edit.FurnitureOp;
import dev.seraphicness.linkbuilder.paper.edit.JobRunner;
import dev.seraphicness.linkbuilder.paper.edit.Workers;
import dev.seraphicness.linkbuilder.paper.edit.Plan;
import dev.seraphicness.linkbuilder.paper.edit.Plans;
import dev.seraphicness.linkbuilder.paper.edit.Target;
import dev.seraphicness.linkbuilder.paper.session.PlayerSession;
import dev.seraphicness.linkbuilder.paper.session.Region;
import dev.seraphicness.linkbuilder.paper.world.BlockCodec;
import dev.seraphicness.linkbuilder.paper.world.EntityEdit;
import dev.seraphicness.linkbuilder.paper.world.WorldMaskContext;
import net.minecraft.server.MinecraftServer;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.BlockState;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.logging.Level;

/**
 * Shared editing services for every module. Callable from the main thread and from action
 * handlers on worker threads; whatever touches the server moves itself to the main thread.
 */
public final class Editor {

    /** Pushes state (history, clipboard, selection, listings) back to the mod. */
    public interface StateSync {
        void history(Player player, PlayerSession session);

        void clipboard(Player player, PlayerSession session);

        void selection(Player player, PlayerSession session);

        void placement(Player player, PlayerSession session);

        void listing(Player player, String kind, List<java.util.Map<String, String>> rows);

        /** Sends blocks only this player sees; {@code null} = nothing to show. */
        void ghost(Player player, String key, byte[] data);

        /** Sends a listing to every mod user (annotations and other shared state). */
        void listingAll(String kind, List<java.util.Map<String, String>> rows);
    }

    /** Delivers state from worker threads through the main thread, in order. */
    private final class MainSync implements StateSync {
        private final StateSync to;

        MainSync(StateSync to) {
            this.to = to;
        }

        public void history(Player player, PlayerSession session) {
            main(() -> to.history(player, session));
        }

        public void clipboard(Player player, PlayerSession session) {
            main(() -> to.clipboard(player, session));
        }

        public void selection(Player player, PlayerSession session) {
            main(() -> to.selection(player, session));
        }

        public void listing(Player player, String kind, List<java.util.Map<String, String>> rows) {
            main(() -> to.listing(player, kind, rows));
        }

        public void placement(Player player, PlayerSession session) {
            main(() -> to.placement(player, session));
        }

        public void ghost(Player player, String key, byte[] data) {
            main(() -> to.ghost(player, key, data));
        }

        public void listingAll(String kind, List<java.util.Map<String, String>> rows) {
            main(() -> to.listingAll(kind, rows));
        }
    }

    @FunctionalInterface
    public interface Fill {
        Target at(int x, int y, int z);
    }

    private final JavaPlugin plugin;
    private volatile Settings settings;
    private final BlockCodec codec;
    private final JobRunner runner;
    private final StateSync sync;

    public Editor(JavaPlugin plugin, Settings settings, BlockCodec codec, JobRunner runner, StateSync sync) {
        this.plugin = plugin;
        this.settings = settings;
        this.codec = codec;
        this.runner = runner;
        this.sync = new MainSync(sync);
    }

    public JavaPlugin plugin() {
        return plugin;
    }

    public Settings settings() {
        return settings;
    }

    public void setSettings(Settings settings) {
        this.settings = settings;
        runner.configure(settings.blocksPerTick(), settings.millisPerTick());
    }

    public BlockCodec codec() {
        return codec;
    }

    public CraftEngineBridge ce() {
        return codec.craftEngine();
    }

    public JobRunner runner() {
        return runner;
    }

    public StateSync sync() {
        return sync;
    }

    public boolean worldAllowed(World w) {
        return settings.allowedWorlds().isEmpty() || settings.allowedWorlds().contains(w.getName());
    }

    // ------------------------------------------------------------- threads

    /** Runs on the main thread: at once when already there, else as soon as it is free. */
    public void main(Runnable r) {
        if (Bukkit.isPrimaryThread()) {
            r.run();
        } else if (plugin.isEnabled()) {
            MinecraftServer.getServer().execute(r);
        }
    }

    /** Lets a worker ask the main thread for something only it may read (entities, furniture). */
    public <T> T onMain(Supplier<T> s) {
        if (Bukkit.isPrimaryThread()) {
            return s.get();
        }
        CompletableFuture<T> f = new CompletableFuture<>();
        main(() -> {
            try {
                f.complete(s.get());
            } catch (Throwable t) {
                f.completeExceptionally(t);
            }
        });
        try {
            return Workers.await(f);
        } catch (java.util.concurrent.CompletionException e) {
            throw e.getCause() instanceof RuntimeException r ? r : e;
        }
    }

    /** Runs a part of an action; what goes wrong is told to the player. */
    public void guard(Ctx c, Runnable r) {
        try {
            r.run();
        } catch (Throwable t) {
            fail(c, t);
        }
    }

    private void fail(Ctx c, Throwable thrown) {
        Throwable t = Workers.cause(thrown);
        if (!(t instanceof IllegalArgumentException || t instanceof IllegalStateException)) {
            plugin.getLogger().log(Level.WARNING, "Action failed", t);
        }
        c.reply().fail(t.getMessage() == null ? t.toString() : t.getMessage());
    }

    /** Continues an action on a worker thread; the player's next request waits for it. */
    public void offMain(Ctx c, Consumer<Ctx> handler) {
        Ctx safe = c.with((ok, message, n) -> main(() -> c.reply().result(ok, message, n)));
        async(safe, () -> {
            handler.accept(safe);
            return null;
        }, x -> {
        });
    }

    /** Runs work on a worker and its result on the main thread, before the player's next request. */
    public <T> void async(Ctx c, Callable<T> work, Consumer<T> onMain) {
        c.session().block();
        Workers.submit(work).whenComplete((value, error) -> main(() -> {
            try {
                if (error != null) {
                    fail(c, error);
                } else {
                    guard(c, () -> onMain.accept(value));
                }
            } finally {
                c.session().unblock();
            }
        }));
    }

    /** Like {@link #async}, for work nothing else depends on (listings): other requests go on. */
    public <T> void background(Ctx c, Callable<T> work, Consumer<T> onMain) {
        Workers.submit(work).whenComplete((value, error) -> main(() -> {
            if (error != null) {
                fail(c, error);
            } else {
                guard(c, () -> onMain.accept(value));
            }
        }));
    }

    // ------------------------------------------------------------ patterns

    /** A pattern with WorldEdit's special forms ({@link PatternParts}), bound to the player's world and clipboard. */
    public Fill fill(Ctx c, String patternText) {
        Pattern pattern = Pattern.parse(patternText);
        if (pattern.entries().stream().noneMatch(e -> PatternParts.special(e.state()))) {
            return fill(pattern, seed(c));
        }
        Fill[] parts = pattern.entries().stream().map(e -> PatternParts.special(e.state()) ? PatternParts.of(c, this, e.state())
                : fill(Pattern.parse(e.state()), seed(c))).toArray(Fill[]::new);
        long seed = seed(c);
        return (x, y, z) -> parts[pattern.pickIndex(x, y, z, seed)].at(x, y, z);
    }

    /** Randomness of one request: {@code rseed} makes an edit come out exactly like its preview. */
    public static long seed(Ctx c) {
        String s = c.args().string("rseed", "");
        if (s.isEmpty()) {
            return ThreadLocalRandom.current().nextLong();
        }
        try {
            return Long.parseLong(s);
        } catch (NumberFormatException e) {
            return s.hashCode();
        }
    }

    private Fill fill(Pattern pattern, long seed) {
        BlockData[] resolved = codec.resolve(pattern);
        Target[] targets = new Target[resolved.length];
        for (int i = 0; i < resolved.length; i++) {
            targets[i] = Target.of(resolved[i]);
        }
        if (targets.length == 1) {
            return (x, y, z) -> targets[0];
        }
        return (x, y, z) -> targets[pattern.pickIndex(x, y, z, seed)];
    }

    public BlockData[] palette(String patternText) {
        return codec.resolve(Pattern.parse(patternText));
    }

    public WorldMaskContext maskContext(Ctx c) {
        return new WorldMaskContext(c.view(), codec, c.session().selection());
    }

    /** A mask bound to the player's world: {@code test(x,y,z)}. */
    public interface BoundMask {
        boolean test(int x, int y, int z);

        default boolean all() {
            return false;
        }
    }

    public BoundMask mask(Ctx c, String text) {
        if (text.startsWith("lua:")) {
            return dev.seraphicness.linkbuilder.paper.modules.ScriptModule.mask(c, this, text.substring(4));
        }
        Mask m = Mask.parse(text);
        if (m.isAll()) {
            return new BoundMask() {
                public boolean test(int x, int y, int z) {
                    return true;
                }

                public boolean all() {
                    return true;
                }
            };
        }
        WorldMaskContext mc = maskContext(c);
        return (x, y, z) -> m.test(mc, x, y, z);
    }

    // ----------------------------------------------------------- regions

    public static BlockPos blockPos(Location l) {
        return new BlockPos(l.getBlockX(), l.getBlockY(), l.getBlockZ());
    }

    public Region selection(PlayerSession s) {
        if (s.selection() == null) {
            throw new IllegalStateException(Tr.t("edit.select_an_area_first"));
        }
        return s.selection();
    }

    public Box selectionBox(PlayerSession s) {
        return selection(s).bounds();
    }

    /**
     * The region an operation works on: the box {@code area=x1,y1,z1,x2,y2,z2}, a brush stamp when {@code bx,by,bz} are given
     * (with {@code radius} and {@code brush_shape}), else the selection.
     */
    public Region target(Ctx c) {
        ActionArgs a = c.args();
        if (a.has("area")) {
            String[] p = a.require("area").split(",");
            if (p.length != 6) {
                throw new IllegalArgumentException(Tr.t("edit.area_needs_6_coordinates"));
            }
            int[] v = java.util.Arrays.stream(p).mapToInt(s -> Integer.parseInt(s.trim())).toArray();
            return Region.box(Box.of(new BlockPos(v[0], v[1], v[2]), new BlockPos(v[3], v[4], v[5])));
        }
        if (a.has("bx")) {
            BlockPos centre = new BlockPos(a.integer("bx", 0), a.integer("by", 0), a.integer("bz", 0));
            double r = Math.min(settings.maxBrushRadius(), Math.max(0, a.decimal("radius", 3)));
            ShapeType shape = ShapeType.byId(a.string("brush_shape", "sphere"));
            VoxelSet set = ShapeGenerator.generate(new ShapeSpec(shape, r, a.decimal("brush_height", r), r, 0, 0, 0, 0, 0));
            Region reg = Region.of(set.translate(centre.x(), centre.y(), centre.z()));
            if (reg == null) {
                throw new IllegalArgumentException(Tr.t("edit.the_brush_is_empty"));
            }
            return reg;
        }
        return selection(c.session());
    }

    /** Brush centre, or the selection centre. */
    public BlockPos centre(Ctx c, Region r) {
        ActionArgs a = c.args();
        if (a.has("bx")) {
            return new BlockPos(a.integer("bx", 0), a.integer("by", 0), a.integer("bz", 0));
        }
        Box b = r.bounds();
        return new BlockPos((b.min().x() + b.max().x()) / 2, (b.min().y() + b.max().y()) / 2, (b.min().z() + b.max().z()) / 2);
    }

    /** Brush strength per position, in [0,1]. */
    @FunctionalInterface
    public interface Weight {
        double at(int x, int y, int z);
    }

    /**
     * Soft-edge brush weight: 1 inside {@code 1-falloff} of the radius, fading to 0 at the edge.
     * Always 1 for selections.
     */
    public static Weight weight(Ctx c) {
        ActionArgs a = c.args();
        double falloff = Math.clamp(a.decimal("falloff", 0), 0, 1);
        if (!a.has("bx") || falloff <= 0) {
            return (x, y, z) -> 1;
        }
        double r = Math.max(0.5, a.decimal("radius", 3) + 0.5), start = 1 - falloff;
        int bx = a.integer("bx", 0), by = a.integer("by", 0), bz = a.integer("bz", 0);
        return (x, y, z) -> {
            double dx = x - bx, dy = y - by, dz = z - bz;
            double d = Math.sqrt(dx * dx + dy * dy + dz * dz) / r;
            if (d <= start) {
                return 1;
            }
            double t = Math.clamp((d - start) / Math.max(1e-6, falloff), 0, 1);
            return 1 - t * t * (3 - 2 * t);
        };
    }

    /** Deterministic coin flip for soft edges. */
    public static boolean chance(double p, int x, int y, int z, long seed) {
        if (p >= 1) {
            return true;
        }
        if (p <= 0) {
            return false;
        }
        long h = seed ^ (x * 0x9E3779B97F4A7C15L) ^ (y * 0xC2B2AE3D27D4EB4FL) ^ (z * 0x165667B19E3779F9L);
        h ^= h >>> 33;
        h *= 0xFF51AFD7ED558CCDL;
        h ^= h >>> 33;
        return ((h >>> 11) * 0x1.0p-53) < p;
    }

    // --------------------------------------------------------------- limits

    /** Limits players set for themselves ({@code //limit}). */
    private final java.util.Map<UUID, Long> limits = new java.util.concurrent.ConcurrentHashMap<>();

    /** @param max blocks per edit, negative = only the server's limit */
    public void setLimit(Player player, long max) {
        if (max < 0) {
            limits.remove(player.getUniqueId());
        } else {
            limits.put(player.getUniqueId(), max);
        }
    }

    /** The most blocks one edit of this player may touch. */
    public long maxVolume(Player player) {
        return Math.min(limits.getOrDefault(player.getUniqueId(), Long.MAX_VALUE),
                player.hasPermission(ActionRegistry.PERMISSION_UNLIMITED) ? Long.MAX_VALUE : settings.maxVolume());
    }

    public void checkVolume(Player player, long volume) {
        long max = maxVolume(player);
        if (volume > max) {
            throw new IllegalArgumentException(Tr.t("edit.the_edit_of_blocks_exceeds_the", volume, max));
        }
    }

    public void busyCheck(Player player) {
        if (runner.isBusy(player.getUniqueId())) {
            throw new IllegalStateException(Tr.t("edit.the_previous_operation_is_still_running"));
        }
    }

    // ---------------------------------------------------------------- apply

    /** Runs a rule over the target region (brush or selection), respecting the {@code mask} argument. */
    public void region(Ctx c, String label, Plans.Rule rule) {
        apply(c, label, masked(c, rule), List.of());
    }

    /** {@link #region} for rules that keep state: one thread, in order. */
    public void sequentialRegion(Ctx c, String label, Plans.Rule rule) {
        apply(c, label, Plans.sequential(masked(c, rule)), List.of());
    }

    private Plan masked(Ctx c, Plans.Rule rule) {
        Region r = target(c);
        BoundMask mask = mask(c, c.args().string("mask", ""));
        Plans.Rule masked = mask.all() ? rule : (x, y, z, cur) -> mask.test(x, y, z) ? rule.apply(x, y, z, cur) : null;
        return Plans.region(r, masked);
    }

    public void apply(Ctx c, String label, Plan plan, List<FurnitureOp> furniture) {
        apply(c, label, plan, furniture, null, null);
    }

    /** @param entities plain entities that go with the edit, recorded in the same history entry; nullable */
    public void apply(Ctx c, String label, Plan plan, List<FurnitureOp> furniture, EntityEdit entities) {
        apply(c, label, plan, furniture, entities, null);
    }

    /** @param after something else that belongs to the edit (biomes), done after its blocks; nullable */
    public void apply(Ctx c, String label, Plan plan, List<FurnitureOp> furniture, EntityEdit entities, ChangeSet.Extra after) {
        main(() -> guard(c, () -> submit(c, label, plan, furniture, entities, after)));
    }

    private void submit(Ctx c, String label, Plan plan, List<FurnitureOp> furniture, EntityEdit entities, ChangeSet.Extra after) {
        Player player = c.player();
        PlayerSession s = c.session();
        if (!player.isOnline()) {
            return;
        }
        checkVolume(player, plan.size());
        if (Ghosts.wanted(c)) {
            Plan shown = plan;
            if (!s.globalMask().isEmpty()) {
                BoundMask mask = mask(c, s.globalMask());
                shown = Plans.filter(plan, (x, y, z, cur) -> mask.test(x, y, z));
            }
            Ghosts.send(c, this, shown, furniture);
            return;
        }
        String stroke = c.args().string("stroke", "");
        boolean continuing = !stroke.isEmpty() && stroke.equals(s.lastStroke());
        if (!continuing) {
            busyCheck(player);
        }
        if (!stroke.isEmpty()) {
            // Later stamps of this stroke (and symmetry mirrors) queue up instead of failing busy.
            s.setLastStroke(stroke);
        }
        World world = c.world();
        if (!s.globalMask().isEmpty()) {
            BoundMask mask = mask(c, s.globalMask());
            plan = Plans.filter(plan, (x, y, z, cur) -> mask.test(x, y, z));
        }
        ChangeSet set = new ChangeSet(label, world.getUID());
        set.setStroke(stroke.isEmpty() ? null : stroke);
        runner.submit(player.getUniqueId(), new ApplyJob(world, plan, codec, set, furniture,
                () -> {
                    if (entities != null) {
                        entities.lift();
                    }
                },
                job -> {
                    if (entities != null) {
                        entities.finish(set, true);
                    }
                    if (after != null) {
                        after.redo();
                        set.extras().add(after);
                    }
                    record(c, set, stroke, continuing);
                    if (stroke.isEmpty()) {
                        c.reply().ok(Tr.t("edit.done_blocks", label, String.format("%,d", set.changes().size()), (set.furniture().isEmpty() ? "" : Tr.t("edit.furniture", set.furniture().size())), (set.extras().isEmpty() ? "" : Tr.t("edit.entities", set.extras().size()))), set.affected());
                    } else {
                        c.reply().result(true, "", set.affected());
                    }
                },
                err -> {
                    if (entities != null) {
                        entities.finish(set, false);
                    }
                    record(c, set, stroke, continuing);
                    c.reply().fail(Tr.t("edit.failed", label, err.getMessage()));
                }));
    }

    /** Records a change that has already been applied and only needs undo/redo (biome, entity, rule…). */
    public void recordExtra(Ctx c, String label, ChangeSet.Extra extra) {
        recordExtras(c, label, List.of(extra));
    }

    public void recordExtras(Ctx c, String label, List<ChangeSet.Extra> extras) {
        main(() -> recordNow(c, label, extras));
    }

    private void recordNow(Ctx c, String label, List<ChangeSet.Extra> extras) {
        if (Ghosts.wanted(c)) {
            throw new IllegalStateException("Not an edit that can be previewed: " + label);
        }
        ChangeSet set = new ChangeSet(label, c.world().getUID());
        set.extras().addAll(extras);
        record(c, set, "", false);
    }

    private void record(Ctx c, ChangeSet set, String stroke, boolean continuing) {
        PlayerSession s = c.session();
        if (set.isEmpty()) {
            return;
        }
        if (!(continuing && s.history().mergeIntoLast(set))) {
            s.history().record(set);
        }
        if (stroke.isEmpty()) {
            s.setLastStroke(null);
        }
        sync.history(c.player(), s);
    }

    // ------------------------------------------------------------ furniture

    public List<FurnitureOp> removeFurnitureOps(World world, Region region) {
        return onMain(() -> furnitureOps(world, region));
    }

    private List<FurnitureOp> furnitureOps(World world, Region region) {
        CraftEngineBridge ce = ce();
        List<FurnitureOp> ops = new ArrayList<>();
        for (UUID id : ce.furnitureUuidsIn(world, region.bounds())) {
            FurnitureSnapshot snap = ce.snapshot(id);
            if (snap != null && (region.isBox() || region.contains((int) Math.floor(snap.x()), (int) Math.floor(snap.y()), (int) Math.floor(snap.z())))) {
                ops.add(new FurnitureOp(FurnitureOp.Kind.REMOVE, snap, id));
            }
        }
        return ops;
    }

    // ------------------------------------------------------------ clipboard

    /** Reads a box; {@code done} then runs on a worker thread, before the player's next request. */
    public void read(Ctx c, Box box, BlockPos anchor, boolean furniture, boolean entities, BiConsumer<Ctx, Clipboard> done) {
        main(() -> guard(c, () -> {
            checkVolume(c.player(), box.volume());
            busyCheck(c.player());
            c.session().block();
            runner.submit(c.player().getUniqueId(), new ReadJob(c.world(), box, anchor, furniture, entities, ce(), clip -> {
                offMain(c, w -> done.accept(w, clip));
                c.session().unblock();
            }, err -> {
                c.reply().fail(Tr.t("edit.reading_failed", err.getMessage()));
                c.session().unblock();
            }));
        }));
    }

    /** Builds the plan + furniture ops that place a clipboard with its anchor at {@code at}. */
    public void placeClipboard(Clipboard clip, BlockPos at, boolean air, boolean withFurniture,
                               Plans.MapPlan plan, List<FurnitureOp> ops) {
        placeClipboard(clip, at, clip.transform(), air, withFurniture, plan, ops, null);
    }

    /** @param keep optional filter on (world position, source state) — masks with {@code src()} */
    public void placeClipboard(Clipboard clip, BlockPos at, Transform t, boolean air, boolean withFurniture,
                               Plans.MapPlan plan, List<FurnitureOp> ops, java.util.function.BiPredicate<BlockPos, BlockData> keep) {
        BlockCodec.TransformCache turn = codec.new TransformCache(t);
        for (int i = 0; i < clip.volume(); i++) {
            BlockData d = clip.block(i);
            if (d == null || (!air && d.getMaterial().isAir())) {
                continue;
            }
            BlockPos world = at.offset(t.apply(clip.relative(i)));
            if (keep != null && !keep.test(world, d)) {
                continue;
            }
            BlockState tile = clip.tile(i);
            plan.put(world, new Target(turn.apply(d), tile));
        }
        if (withFurniture) {
            for (FurnitureSnapshot f : clip.furniture()) {
                double[] q = t.apply(f.x() - 0.5, f.z() - 0.5);
                FurnitureSnapshot placed = f.at(at.x() + q[0] + 0.5, at.y() + f.y(), at.z() + q[1] + 0.5, t.applyYaw(f.yaw()));
                ops.add(new FurnitureOp(FurnitureOp.Kind.ADD, placed, null));
            }
        }
    }
}
