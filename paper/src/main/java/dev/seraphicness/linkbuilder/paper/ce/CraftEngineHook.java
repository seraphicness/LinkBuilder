package dev.seraphicness.linkbuilder.paper.ce;

import dev.seraphicness.linkbuilder.common.math.Box;
import dev.seraphicness.linkbuilder.common.protocol.PaletteEntry;
import dev.seraphicness.linkbuilder.common.state.BlockStateString;
import io.papermc.paper.datacomponent.DataComponentTypes;
import dev.seraphicness.linkbuilder.common.math.BlockPos;
import dev.seraphicness.linkbuilder.common.math.Direction;
import net.momirealms.craftengine.bukkit.api.BukkitAdaptor;
import net.momirealms.craftengine.bukkit.api.CraftEngineBlocks;
import net.momirealms.craftengine.core.entity.player.InteractionHand;
import net.momirealms.craftengine.core.world.BlockHitResult;
import net.momirealms.craftengine.core.world.Vec3d;
import net.momirealms.craftengine.core.world.context.BlockPlaceContext;
import org.bukkit.inventory.EquipmentSlot;
import net.momirealms.craftengine.bukkit.entity.furniture.element.BlockDisplayFurnitureElementConfig;
import net.momirealms.craftengine.bukkit.entity.furniture.element.ItemDisplayFurnitureElementConfig;
import net.momirealms.craftengine.bukkit.api.CraftEngineFurniture;
import net.momirealms.craftengine.bukkit.api.CraftEngineItems;
import net.momirealms.craftengine.bukkit.api.event.CraftEngineReloadEvent;
import net.momirealms.craftengine.bukkit.entity.furniture.BukkitFurniture;
import net.momirealms.craftengine.bukkit.item.BukkitItemDefinition;
import net.momirealms.craftengine.bukkit.item.BukkitItemManager;
import net.momirealms.craftengine.core.entity.player.Player;
import net.momirealms.craftengine.core.block.BlockDefinition;
import net.momirealms.craftengine.core.block.ImmutableBlockState;
import net.momirealms.craftengine.core.block.UpdateFlags;
import net.momirealms.craftengine.core.block.property.Property;
import net.momirealms.craftengine.core.entity.furniture.FurnitureDefinition;
import net.momirealms.craftengine.core.entity.furniture.FurniturePersistentData;
import net.momirealms.craftengine.core.util.Key;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Entity;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.bukkit.util.BoundingBox;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

/**
 * The only class that links against CraftEngine.
 *
 * <p>CraftEngine registers its custom block states as real server block states and only
 * swaps them for vanilla-looking ones in outgoing packets. So on the server a CraftEngine
 * block is a perfectly ordinary {@link BlockData}: reading, storing, undoing and re-placing
 * it all go through the same path as vanilla, and nothing is lost. This class only
 * translates between that BlockData and CraftEngine's own ids, and handles furniture, which
 * is entity-based.
 */
public final class CraftEngineHook implements CraftEngineBridge, Listener {

    /** Place without neighbour updates or drops, but still tell clients. */
    private static final int PLACE_FLAGS = dev.seraphicness.linkbuilder.paper.world.BlockCodec.FLAGS;

    private final Plugin plugin;
    private final Runnable onReload;
    /** Canonical state text → state. */
    private volatile Map<String, ImmutableBlockState> states = Map.of();
    /** Block id → every state of that block. */
    private volatile Map<String, List<ImmutableBlockState>> statesById = Map.of();
    /** Partial/unsorted text → resolved data (null-safe via Optional-like sentinel). */
    private final Map<String, BlockData> decodeCache = new ConcurrentHashMap<>();
    private volatile List<PaletteEntry> palette = List.of();

    public CraftEngineHook(Plugin plugin, Runnable onReload) {
        this.plugin = plugin;
        this.onReload = onReload;
    }

    public void enable() {
        Bukkit.getPluginManager().registerEvents(this, plugin);
        rebuild();
    }

    @EventHandler
    public void onCraftEngineReload(CraftEngineReloadEvent event) {
        // CraftEngine reloads on its own threads; rebuild on the main thread where Bukkit is safe.
        Bukkit.getScheduler().runTask(plugin, () -> {
            rebuild();
            onReload.run();
        });
    }

    private void rebuild() {
        Map<String, ImmutableBlockState> byText = new HashMap<>();
        Map<String, List<ImmutableBlockState>> byId = new HashMap<>();
        List<PaletteEntry> entries = new ArrayList<>();
        try {
            for (BlockDefinition def : CraftEngineBlocks.loadedBlocks().values()) {
                String id = def.id().asString();
                List<ImmutableBlockState> all = def.variantProvider().states();
                byId.put(id, List.copyOf(all));
                Map<String, String> visuals = new LinkedHashMap<>();
                for (ImmutableBlockState s : all) {
                    String text = text(s);
                    byText.put(text, s);
                    visuals.put(text, visual(s));
                }
                Map<String, List<String>> props = new TreeMap<>();
                for (Property<?> p : def.properties()) {
                    props.put(p.name(), valueNames(p));
                }
                Icon icon = icon(def.id());
                ImmutableBlockState def0 = def.defaultState();
                entries.add(new PaletteEntry(PaletteEntry.BLOCK, id, name(def.translationKey(), id),
                        icon.model, icon.base, icon.data, text(def0), visual(def0), props, visuals));
            }
            for (FurnitureDefinition def : CraftEngineFurniture.loadedFurniture().values()) {
                String id = def.id().asString();
                List<String> variants = new ArrayList<>(def.variants().keySet());
                // The item that places it carries its resource-pack image; ids usually match, but need not.
                Key item = def.settings().itemId();
                Icon icon = icon(item == null ? def.id() : item);
                entries.add(new PaletteEntry(PaletteEntry.FURNITURE, id, name(def.translationKey(), id),
                        icon.model, icon.base, icon.data, def.anyVariantName() == null ? "" : def.anyVariantName(), null,
                        Map.of("variant", variants), Map.of()));
            }
        } catch (Throwable t) {
            plugin.getLogger().log(Level.WARNING, "Failed to index CraftEngine content", t);
        }
        entries.sort(Comparator.comparingInt(PaletteEntry::kind).thenComparing(PaletteEntry::id));
        states = byText;
        statesById = byId;
        decodeCache.clear();
        palette = List.copyOf(entries);
        plugin.getLogger().info("CraftEngine indexed: " + byId.size() + " blocks (" + byText.size()
                + " states), " + (entries.size() - byId.size()) + " furniture");
    }

    private static List<String> valueNames(Property<?> p) {
        return valueNamesTyped(p);
    }

    private static <T extends Comparable<T>> List<String> valueNamesTyped(Property<T> p) {
        List<String> out = new ArrayList<>();
        for (T v : p.possibleValues()) {
            out.add(p.valueName(v));
        }
        return out;
    }

    /** Canonical text: id plus properties sorted by name. */
    static String text(ImmutableBlockState state) {
        String id = state.owner().value().id().asString();
        Map<String, String> sorted = new TreeMap<>();
        for (Map.Entry<Property<?>, Comparable<?>> e : state.propertyEntries().entrySet()) {
            sorted.put(e.getKey().name(), Property.formatValue(e.getKey(), e.getValue()));
        }
        return new BlockStateString(id, sorted).toString();
    }

    private static String visual(ImmutableBlockState s) {
        try {
            var v = s.visualBlockState();
            return v == null ? null : v.getAsString();
        } catch (Throwable t) {
            return null;
        }
    }

    private static String name(String translationKey, String id) {
        return translationKey == null || translationKey.isEmpty() ? id : "translate:" + translationKey + "|" + id;
    }

    /** How the palette draws an entry; without {@code base} there is no item. */
    private record Icon(String model, String base, float data) {
    }

    private static Icon icon(Key id) {
        try {
            BukkitItemDefinition item = CraftEngineItems.byId(id);
            if (item == null) {
                return new Icon(null, null, 0);
            }
            ItemStack stack = item.buildBukkitItem();
            try {
                // What players receive: material, model and (obfuscated) model ids can differ from the server's stack.
                stack = BukkitItemManager.instance().s2c(stack, (Player) null).orElse(stack);
            } catch (Throwable needsPlayer) {
                // keep the server's stack
            }
            // Every stack has a model, the vanilla one unless somebody changed it.
            var model = stack.getData(DataComponentTypes.ITEM_MODEL);
            if (model != null && model.equals(stack.getType().getDefaultData(DataComponentTypes.ITEM_MODEL))) {
                model = null;
            }
            var custom = stack.getData(DataComponentTypes.CUSTOM_MODEL_DATA);
            float data = custom == null || custom.floats().isEmpty() ? 0 : custom.floats().getFirst();
            return new Icon(model != null ? model.asString() : data != 0 ? null : id.asString(), stack.getType().getKey().asString(), data);
        } catch (Throwable t) {
            return new Icon(id.asString(), "minecraft:paper", 0);
        }
    }

    // ------------------------------------------------------------------ blocks

    @Override
    public boolean present() {
        return true;
    }

    @Override
    public String encode(BlockData data) {
        ImmutableBlockState s = CraftEngineBlocks.getCustomBlockState(data);
        return s == null || s.isEmpty() ? null : text(s);
    }

    @Override
    public BlockData decode(String stateText) {
        BlockData cached = decodeCache.get(stateText);
        if (cached != null) {
            return cached.clone();
        }
        BlockStateString parsed = BlockStateString.parse(stateText);
        List<ImmutableBlockState> candidates = statesById.get(parsed.id());
        if (candidates == null) {
            return null;
        }
        ImmutableBlockState exact = states.get(new BlockStateString(parsed.id(), new TreeMap<>(parsed.properties())).toString());
        ImmutableBlockState chosen = exact != null ? exact : bestMatch(candidates, parsed.properties());
        if (chosen == null) {
            return null;
        }
        BlockData data = CraftEngineBlocks.getBukkitBlockData(chosen);
        if (data != null) {
            decodeCache.put(stateText, data);
            return data.clone();
        }
        return null;
    }

    /** Among states matching every given property, the one closest to the default state. */
    private static ImmutableBlockState bestMatch(List<ImmutableBlockState> candidates, Map<String, String> wanted) {
        ImmutableBlockState best = null;
        int bestScore = Integer.MAX_VALUE;
        for (ImmutableBlockState s : candidates) {
            int score = 0;
            boolean ok = true;
            for (Map.Entry<String, String> w : wanted.entrySet()) {
                Property<?> p = s.getProperty(w.getKey());
                if (p == null) {
                    continue;
                }
                if (!Property.formatValue(p, s.get(cast(p))).equals(w.getValue())) {
                    ok = false;
                    break;
                }
            }
            if (!ok) {
                continue;
            }
            for (Map.Entry<Property<?>, Comparable<?>> e : s.propertyEntries().entrySet()) {
                if (!wanted.containsKey(e.getKey().name()) && !e.getValue().equals(e.getKey().defaultValue())) {
                    score++;
                }
            }
            if (score < bestScore) {
                best = s;
                bestScore = score;
            }
        }
        return best;
    }

    @SuppressWarnings({ "unchecked", "rawtypes" })
    private static Property cast(Property<?> p) {
        return p;
    }

    @Override
    public boolean place(Block block, BlockData data) {
        ImmutableBlockState s = CraftEngineBlocks.getCustomBlockState(data);
        if (s == null) {
            return false;
        }
        return CraftEngineBlocks.place(block.getLocation(), s, PLACE_FLAGS, false, false);
    }

    @Override
    public String displayName(String stateText) {
        BlockStateString parsed = BlockStateString.parse(stateText);
        BlockDefinition def = CraftEngineBlocks.byId(Key.of(parsed.id()));
        return def == null ? parsed.id() : name(def.translationKey(), parsed.id());
    }

    @Override
    public String itemId(ItemStack item) {
        Key id = item == null || item.isEmpty() ? null : CraftEngineItems.getCustomItemId(item);
        return id == null ? null : id.toString();
    }

    @Override
    public String blockOf(org.bukkit.inventory.ItemStack item) {
        Key id = item == null || item.isEmpty() ? null : net.momirealms.craftengine.bukkit.api.CraftEngineItems.getCustomItemId(item);
        if (id == null) {
            return null;
        }
        // Block and item share their id; what the item is called differently falls back to "no block".
        return palette().stream().filter(e -> e.isBlock() && e.id().equals(id.toString())).map(PaletteEntry::id).findFirst().orElse(null);
    }

    @Override
    public List<PaletteEntry> palette() {
        return palette;
    }

    // --------------------------------------------------------------- furniture

    @Override
    public boolean isFurnitureId(String id) {
        return CraftEngineFurniture.byId(Key.of(id)) != null;
    }

    private static List<BukkitFurniture> furnitureEntities(World world, Box box) {
        BoundingBox bb = new BoundingBox(box.min().x(), box.min().y(), box.min().z(),
                box.max().x() + 1, box.max().y() + 1, box.max().z() + 1);
        List<BukkitFurniture> out = new ArrayList<>();
        // A little more than the box: entities without a size do not "touch" the side they stand on.
        for (Entity e : world.getNearbyEntities(bb.clone().expand(0.01))) {
            if (!CraftEngineFurniture.isFurniture(e)) {
                continue;
            }
            BukkitFurniture f = CraftEngineFurniture.getLoadedFurnitureByMetaEntity(e);
            if (f != null && f.isValid()) {
                Location l = f.location();
                if (box.containsPoint(l.getX(), l.getY(), l.getZ())) {
                    out.add(f);
                }
            }
        }
        return out;
    }

    private static FurnitureSnapshot snapshot(BukkitFurniture f) {
        Location l = f.location();
        byte[] bytes;
        try {
            bytes = f.persistentData().toBytes();
        } catch (Exception e) {
            bytes = new byte[0];
        }
        return new FurnitureSnapshot(f.id().asString(), bytes, l.getX(), l.getY(), l.getZ(), l.getYaw(), l.getPitch());
    }

    @Override
    public List<FurnitureSnapshot> furnitureIn(World world, Box box) {
        List<FurnitureSnapshot> out = new ArrayList<>();
        for (BukkitFurniture f : furnitureEntities(world, box)) {
            out.add(snapshot(f));
        }
        return out;
    }

    @Override
    public List<UUID> furnitureUuidsIn(World world, Box box) {
        List<UUID> out = new ArrayList<>();
        for (BukkitFurniture f : furnitureEntities(world, box)) {
            out.add(f.bukkitEntity().getUniqueId());
        }
        return out;
    }

    private static BukkitFurniture byUuid(UUID uuid) {
        Entity e = Bukkit.getEntity(uuid);
        return e == null ? null : CraftEngineFurniture.getLoadedFurnitureByMetaEntity(e);
    }

    @Override
    public FurnitureSnapshot snapshot(UUID baseEntity) {
        BukkitFurniture f = byUuid(baseEntity);
        return f == null ? null : snapshot(f);
    }

    @Override
    public boolean removeFurniture(UUID baseEntity) {
        BukkitFurniture f = byUuid(baseEntity);
        if (f == null) {
            return false;
        }
        // No drops, no break sound: this is an edit, not a player breaking it.
        CraftEngineFurniture.remove(f, false, false);
        return true;
    }

    @Override
    public UUID placeFurniture(World world, FurnitureSnapshot s) {
        FurnitureDefinition def = CraftEngineFurniture.byId(Key.of(s.id()));
        if (def == null) {
            return null;
        }
        Location loc = new Location(world, s.x(), s.y(), s.z(), s.yaw(), s.pitch());
        BukkitFurniture placed;
        try {
            FurniturePersistentData data = s.data().length == 0
                    ? FurniturePersistentData.ofVariant(def.anyVariantName())
                    : FurniturePersistentData.fromBytes(s.data());
            placed = CraftEngineFurniture.place(loc, def, data, false);
        } catch (Exception e) {
            placed = CraftEngineFurniture.place(loc, def, def.anyVariantName(), false);
        }
        return placed == null ? null : placed.bukkitEntity().getUniqueId();
    }

    @Override
    public UUID placeFurniture(World world, String id, String variant, double x, double y, double z, float yaw) {
        FurnitureDefinition def = CraftEngineFurniture.byId(Key.of(id));
        if (def == null) {
            return null;
        }
        String v = variant == null || variant.isEmpty() || def.getVariant(variant) == null ? def.anyVariantName() : variant;
        BukkitFurniture placed = CraftEngineFurniture.place(new Location(world, x, y, z, yaw, 0), def, v, false);
        return placed == null ? null : placed.bukkitEntity().getUniqueId();
    }

    @Override
    public ItemStack itemOf(String id) {
        var def = CraftEngineItems.byId(Key.of(id));
        return def == null ? null : def.buildBukkitItem();
    }

    @Override
    public BlockData placed(org.bukkit.entity.Player player, EquipmentSlot hand, ItemStack item, BlockPos at, Direction face, double hx, double hy, double hz) {
        String id = blockOf(item);
        BlockDefinition def = id == null ? null : CraftEngineBlocks.byId(Key.of(id));
        if (def == null) {
            return null;
        }
        ImmutableBlockState s = null;
        try {
            var hit = new BlockHitResult(new Vec3d(at.x() + hx, at.y() + hy, at.z() + hz), net.momirealms.craftengine.core.util.Direction.valueOf(face.name()),
                    new net.momirealms.craftengine.core.world.BlockPos(at.x(), at.y(), at.z()), false);
            s = def.getStateForPlacement(new BlockPlaceContext(BukkitAdaptor.adapt(player.getWorld()), BukkitAdaptor.adapt(player),
                    hand == EquipmentSlot.OFF_HAND ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND, BukkitAdaptor.adapt(item), hit));
        } catch (RuntimeException e) {
            plugin.getLogger().log(Level.FINE, "No placement state for " + id, e);
        }
        return CraftEngineBlocks.getBukkitBlockData(s == null || s.isEmpty() ? def.defaultState() : s);
    }

    @Override
    public String look(FurnitureSnapshot s) {
        String variant = null;
        try {
            variant = s.data().length == 0 ? null : FurniturePersistentData.fromBytes(s.data()).variant().orElse(null);
        } catch (Exception unreadable) {
            // the default variant
        }
        FurnitureDefinition def = CraftEngineFurniture.byId(Key.of(s.id()));
        return s.id() + "#" + (variant == null && def != null ? def.anyVariantName() : variant);
    }

    @Override
    public List<Map<String, String>> looks() {
        List<Map<String, String>> rows = new ArrayList<>();
        for (FurnitureDefinition def : CraftEngineFurniture.loadedFurniture().values()) {
            def.variants().forEach((name, variant) -> {
                for (Object e : variant.elementConfigs()) {
                    Map<String, String> row = new LinkedHashMap<>();
                    row.put("look", def.id().asString() + "#" + name);
                    try {
                        switch (e) {
                            case ItemDisplayFurnitureElementConfig c -> {
                                Icon icon = icon(c.itemId);
                                if (icon.base == null) {
                                    icon = vanilla(c.itemId);
                                }
                                row.put("base", icon.base);
                                row.put("model", icon.model == null ? "" : icon.model);
                                row.put("data", Float.toString(icon.data));
                                row.put("context", c.displayContext.name().toLowerCase(java.util.Locale.ROOT));
                                transform(row, c.position, c.translation, c.scale, c.rotation, c.xRot, c.yRot, c.billboard.name());
                            }
                            case BlockDisplayFurnitureElementConfig c -> {
                                row.put("block", c.blockState.get().getAsString());
                                transform(row, c.position, c.translation, c.scale, c.rotation, c.xRot, c.yRot, c.billboard.name());
                            }
                            default -> {
                                continue;
                            }
                        }
                        rows.add(row);
                    } catch (Throwable unsupported) {
                        // Shown as a box instead.
                    }
                }
            });
        }
        return rows;
    }

    private static Icon vanilla(Key id) {
        return new Icon(null, id.asString(), 0);
    }

    private static void transform(Map<String, String> row, org.joml.Vector3f at, org.joml.Vector3f move, org.joml.Vector3f scale,
                                  org.joml.Quaternionf turn, float xRot, float yRot, String billboard) {
        row.put("at", at.x + "," + at.y + "," + at.z);
        row.put("move", move.x + "," + move.y + "," + move.z);
        row.put("scale", scale.x + "," + scale.y + "," + scale.z);
        row.put("turn", turn.x + "," + turn.y + "," + turn.z + "," + turn.w);
        row.put("rot", xRot + "," + yRot);
        row.put("billboard", billboard.toLowerCase(java.util.Locale.ROOT));
    }

    @Override
    public UUID furnitureOf(Entity entity) {
        BukkitFurniture f = CraftEngineFurniture.getLoadedFurnitureByMetaEntity(entity);
        if (f == null) {
            f = CraftEngineFurniture.getLoadedFurnitureByCollider(entity);
        }
        if (f == null) {
            f = CraftEngineFurniture.getLoadedFurnitureBySeat(entity);
        }
        return f == null ? null : f.bukkitEntity().getUniqueId();
    }
}
