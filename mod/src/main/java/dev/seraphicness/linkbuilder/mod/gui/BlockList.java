package dev.seraphicness.linkbuilder.mod.gui;

import dev.seraphicness.linkbuilder.common.math.Lab;
import dev.seraphicness.linkbuilder.common.pattern.Pattern;
import dev.seraphicness.linkbuilder.common.protocol.PaletteEntry;
import dev.seraphicness.linkbuilder.common.state.BlockStateString;
import dev.seraphicness.linkbuilder.mod.gui.ui.Ui;
import dev.seraphicness.linkbuilder.mod.gui.ui.Ui.Item;
import dev.seraphicness.linkbuilder.mod.render.Icons;
import dev.seraphicness.linkbuilder.mod.render.TextureColors;
import dev.seraphicness.linkbuilder.mod.state.ClientState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;

/** Every block and furniture the player can choose, the game's and CraftEngine's, with its picture and its colour. */
public final class BlockList {

    record Cell(ItemStack icon, String value, String name, String search, int kind) {
        static final int VANILLA = 1, CUSTOM_BLOCK = 2, FURNITURE = 3;
    }

    /** What a block must be like to be offered for a colour. */
    static final int FULL = 1, SOLID = 2, OPAQUE = 4, SAME = 8;

    private record Shade(Cell cell, Lab lab, int flags) {
    }

    private static final ItemStack NO_ICON = new ItemStack(Items.BARRIER);
    private static List<Cell> cells = List.of();
    private static final Map<String, Cell> BY_ID = new HashMap<>();
    private static List<Shade> shades = List.of();
    private static Object language, first, models;

    private BlockList() {
    }

    static List<Cell> all() {
        ClientState s = ClientState.get();
        // Names depend on the language, the rest on the server's palette.
        Object lang = net.minecraft.locale.Language.getInstance();
        Object now = s.palette.isEmpty() ? null : s.palette.getFirst(); // every refresh brings new entries
        if (language == lang && first == now && !cells.isEmpty()) {
            return cells;
        }
        language = lang;
        first = now;
        models = null;
        List<Cell> all = new ArrayList<>();
        for (PaletteEntry e : s.palette) {
            String name = ClientState.displayName(e.displayName()).getString();
            all.add(new Cell(Icons.of(e), e.isBlock() ? e.defaultState() : e.id(), name, (e.id() + " " + name).toLowerCase(Locale.ROOT),
                    e.isBlock() ? Cell.CUSTOM_BLOCK : Cell.FURNITURE));
        }
        for (Block block : BuiltInRegistries.BLOCK) {
            Identifier id = BuiltInRegistries.BLOCK.getKey(block);
            String name = block.getName().getString();
            all.add(new Cell(block.asItem() == Items.AIR ? null : new ItemStack(block.asItem()), id.toString(), name,
                    (id + " " + name).toLowerCase(Locale.ROOT), Cell.VANILLA));
        }
        BY_ID.clear();
        all.forEach(c -> BY_ID.put(id(c.value), c));
        cells = all;
        return all;
    }

    public static String id(String state) {
        int b = state.indexOf('[');
        String id = (b < 0 ? state : state.substring(0, b)).trim();
        return id.indexOf(':') < 0 ? "minecraft:" + id : id;
    }

    /** {@code null} for a block nobody knows. */
    static Cell of(String state) {
        all();
        return BY_ID.get(id(state));
    }

    static String name(String state) {
        Cell c = of(state);
        return c == null ? state : c.name;
    }

    private static final ItemStack WATER = new ItemStack(net.minecraft.world.item.Items.WATER_BUCKET), LAVA = new ItemStack(net.minecraft.world.item.Items.LAVA_BUCKET);

    static void draw(Ui ui, String state, int cx, int cy, int size) {
        Cell c = of(state);
        if (c == null || c.icon == null) {
            if (!Icons.drawBlock(ui.graphics(), state, cx, cy, size)) {
                String id = id(state);
                // Fluids have no item of their own and no side texture in the atlas the icons use.
                Icons.draw(ui.graphics(), id.endsWith("water") ? WATER : id.endsWith("lava") ? LAVA : NO_ICON, cx, cy, size);
            }
        } else {
            Icons.draw(ui.graphics(), c.icon, cx, cy, size);
        }
    }

    /** The state of the block an item in the hand or a slot places, or {@code null}. */
    public static String placedBy(ItemStack item) {
        if (item.isEmpty()) {
            return null;
        }
        for (Cell c : all()) {
            if (c.kind == Cell.CUSTOM_BLOCK && c.icon != null && ItemStack.isSameItem(c.icon, item)
                    && java.util.Objects.equals(c.icon.get(net.minecraft.core.component.DataComponents.ITEM_MODEL), item.get(net.minecraft.core.component.DataComponents.ITEM_MODEL))
                    && java.util.Objects.equals(c.icon.get(net.minecraft.core.component.DataComponents.CUSTOM_MODEL_DATA), item.get(net.minecraft.core.component.DataComponents.CUSTOM_MODEL_DATA))) {
                return c.value;
            }
        }
        return item.getItem() instanceof net.minecraft.world.item.BlockItem b ? BuiltInRegistries.BLOCK.getKey(b.getBlock()).toString() : null;
    }

    private static Object looksFor;
    private static final Map<BlockState, String> LOOKS = new HashMap<>();

    /** The block a state in this client's world stands for: CraftEngine's come as states of the game's own blocks. */
    public static String shown(BlockState state) {
        all();
        if (looksFor != first) {
            looksFor = first;
            LOOKS.clear();
            ClientState.get().visualStates.forEach((custom, look) -> {
                BlockState st = TextureColors.state(look, ClientState.get());
                if (st != null) {
                    LOOKS.putIfAbsent(st, custom);
                }
            });
        }
        String custom = LOOKS.get(state);
        return custom != null ? custom : net.minecraft.commands.arguments.blocks.BlockStateParser.serialize(state);
    }

    // ------------------------------------------------------------------- colours

    private static List<Shade> shades() {
        all();
        if (models != TextureColors.generation()) {
            models = TextureColors.generation();
            ClientState s = ClientState.get();
            List<Shade> out = new ArrayList<>();
            for (Cell c : cells) {
                BlockState st = c.kind == Cell.FURNITURE || c.icon == null && c.kind == Cell.VANILLA ? null : TextureColors.state(c.value, s);
                int rgb = st == null || st.isAir() ? -1 : TextureColors.of(st);
                if (rgb >= 0) {
                    int f = (Block.isShapeFullBlock(st.getShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO)) ? FULL : 0) | (st.isSolid() ? SOLID : 0)
                            | (st.canOcclude() ? OPAQUE : 0) | (TextureColors.sameSides(st) ? SAME : 0);
                    out.add(new Shade(c, Lab.of(rgb), f));
                }
            }
            shades = out;
        }
        return shades;
    }

    static int color(String state) {
        return TextureColors.of(state, ClientState.get());
    }

    private static final Map<Long, List<Cell>> NEAR = new HashMap<>();
    private static Object nearFor;

    /** The blocks whose colour comes closest, best first. */
    static List<Cell> near(int rgb, int flags) {
        List<Shade> all = shades();
        if (nearFor != all || NEAR.size() > 200) {
            nearFor = all;
            NEAR.clear();
        }
        return NEAR.computeIfAbsent((long) flags << 32 | rgb & 0xFFFFFF, k -> {
            Lab want = Lab.of(rgb);
            return all.stream().filter(s -> (s.flags & flags) == flags).sorted(Comparator.comparingDouble(s -> s.lab.distanceSq(want))).limit(120).map(Shade::cell).toList();
        });
    }

    // ------------------------------------------------------------------ patterns

    static List<Pattern.Entry> entries(String pattern) {
        try {
            return pattern.isBlank() ? List.of() : Pattern.parse(pattern).entries();
        } catch (RuntimeException unfinished) {
            return List.of();
        }
    }

    static String join(List<Pattern.Entry> all) {
        boolean plain = all.stream().allMatch(e -> e.weight() == 1);
        return String.join(",", all.stream().map(e -> plain ? e.state() : Ui.format(e.weight()) + "%" + e.state()).toList());
    }

    /**
     * The blocks of a pattern as pictures: drag them elsewhere, drop others on them, right click for their
     * properties, their share and to take them out.
     */
    static void slots(Ui ui, String id, String pattern, Consumer<String> set) {
        List<Pattern.Entry> all = entries(pattern);
        int n = all.size() + 1;
        ui.slots(n, 34, (i, cx, cy, size, hot) -> {
            String value = i < all.size() ? all.get(i).state() : "";
            if (value.isEmpty()) {
                ui.text("+", cx + size / 2 - 4, cy, size, hot ? Ui.LIGHT : Ui.MUTED);
                if (hot) {
                    ui.tip(dev.seraphicness.linkbuilder.mod.Lang.t("slot.drop_here"));
                }
            } else {
                draw(ui, value, cx + size / 2, cy + size / 2, 28);
                if (hot) {
                    ui.tip(name(value) + "\n" + value + "\n" + dev.seraphicness.linkbuilder.mod.Lang.t("slot.hint"));
                }
                if (ui.rightClick(cx, cy, size, size)) {
                    ui.contextMenu("slot:" + id, menu(value, v -> set.accept(change(all, i, v)), all.size() < 2 ? null : w -> {
                        List<Pattern.Entry> l = new ArrayList<>(all);
                        l.set(i, new Pattern.Entry(value, w));
                        set.accept(join(l));
                    }));
                }
                ui.source(id + i, value, cx, cy, size, size);
            }
            String drop = ui.dropped(cx, cy, size, size);
            if (drop != null && !drop.startsWith("asset:")) {
                set.accept(i < all.size() ? change(all, i, drop) : pattern.isBlank() ? drop : pattern + "," + drop);
            }
        });
    }

    /**
     * One square for one block: drop a block on it, click it for the block in use ({@code current}), right click for its
     * properties or to empty it.
     */
    static void cell(Ui ui, String id, String value, int cx, int cy, int size, String current, Consumer<String> set) {
        boolean hot = ui.hover(cx, cy, size, size);
        ui.rect(cx, cy, size, size, hot ? Ui.HOVER : Ui.DARK);
        if (value.isBlank()) {
            ui.text("+", cx + size / 2 - 4, cy, size, hot ? Ui.LIGHT : Ui.MUTED);
            if (hot) {
                ui.tip(dev.seraphicness.linkbuilder.mod.Lang.t("slot.drop_or_click"));
            }
            if (ui.click(cx, cy, size, size)) {
                set.accept(first(current));
            }
        } else {
            draw(ui, first(value), cx + size / 2, cy + size / 2, size - 6);
            if (hot) {
                ui.tip(name(first(value)) + "\n" + value + "\n" + dev.seraphicness.linkbuilder.mod.Lang.t("slot.hint_cell"));
            }
            if (ui.rightClick(cx, cy, size, size)) {
                ui.contextMenu("cell:" + id, menu(first(value), set, null));
            }
            if (ui.source(id, value, cx, cy, size, size) == 1) {
                set.accept(first(current));
            }
        }
        String drop = ui.dropped(cx, cy, size, size);
        if (drop != null && !drop.startsWith("asset:")) {
            set.accept(drop);
        }
    }

    /** The first block of a pattern, without its share. */
    static String first(String pattern) {
        List<Pattern.Entry> all = entries(pattern);
        return all.isEmpty() ? "" : all.get(0).state();
    }

    /** One row of a conversion: the old block, an arrow, the new one, their names and a button to take the row out. */
    static void pair(Ui ui, String id, String from, String to, String current, Consumer<String> setFrom, Consumer<String> setTo, Runnable remove) {
        int size = 30, x = ui.cursorX(), w = ui.columnWidth(), top = ui.reserve(size);
        cell(ui, id + ":from", from, x, top, size, current, setFrom);
        ui.text("\u2192", x + size + 5, top, size, Ui.MUTED);
        cell(ui, id + ":to", to, x + size + 20, top, size, current, setTo);
        int tx = x + 2 * size + 28, tw = w - (tx - x) - 26;
        String names = (from.isBlank() ? "?" : name(first(from))) + " \u2192 " + (to.isBlank() ? "?" : name(first(to)));
        if (tw > 20) {
            ui.text(ui.fit(names, tw), tx, top, size, Ui.TEXT);
        }
        int bx = x + w - 22, by = top + (size - 22) / 2;
        boolean hot = ui.hover(bx, by, 22, 22);
        ui.icon(dev.seraphicness.linkbuilder.mod.gui.ui.Icon.CLOSE, bx + 11, by + 11, hot ? Ui.LIGHT : Ui.MUTED);
        if (ui.click(bx, by, 22, 22)) {
            remove.run();
        }
    }

    private static String change(List<Pattern.Entry> all, int i, String value) {
        List<Pattern.Entry> l = new ArrayList<>(all);
        if (value.isEmpty()) {
            l.remove(i);
        } else {
            l.set(i, new Pattern.Entry(value, all.get(i).weight()));
        }
        return join(l);
    }

    /** The values each property of a block may have. */
    static Map<String, List<String>> properties(String state) {
        Map<String, List<String>> out = new TreeMap<>();
        String id = id(state);
        for (PaletteEntry e : ClientState.get().palette) {
            if (e.isBlock() && e.id().equals(id)) {
                out.putAll(e.properties());
                return out;
            }
        }
        Identifier key = Identifier.tryParse(id);
        if (key != null && BuiltInRegistries.BLOCK.containsKey(key)) {
            for (var p : BuiltInRegistries.BLOCK.getValue(key).getStateDefinition().getProperties()) {
                out.put(p.getName(), p.getPossibleValues().stream().map(v -> valueName(p, v)).toList());
            }
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    private static <T extends Comparable<T>> String valueName(net.minecraft.world.level.block.state.properties.Property<T> p, Object v) {
        return p.getName((T) v);
    }

    /** The value each property has when the state does not say. */
    static Map<String, String> defaults(String state) {
        Map<String, String> defaults = new HashMap<>();
        Cell c = of(state);
        if (c != null && c.kind == Cell.CUSTOM_BLOCK) {
            defaults.putAll(BlockStateString.parse(c.value).properties());
        } else {
            BlockState st = TextureColors.state(id(state), ClientState.get());
            if (st != null) {
                st.getProperties().forEach(p -> defaults.put(p.getName(), valueName(p, st.getValue(p))));
            }
        }
        return defaults;
    }

    /** @param set gets the changed state, or an empty text to take the block out @param weight {@code null} = there is only one block */
    static List<Item> menu(String state, Consumer<String> set, java.util.function.DoubleConsumer weight) {
        List<Item> out = new ArrayList<>();
        BlockStateString now = BlockStateString.parse(state);
        Cell c = of(state);
        Map<String, String> defaults = new HashMap<>();
        if (c != null && c.kind == Cell.CUSTOM_BLOCK) {
            defaults.putAll(BlockStateString.parse(c.value).properties());
        } else {
            BlockState st = TextureColors.state(id(state), ClientState.get());
            if (st != null) {
                st.getProperties().forEach(p -> defaults.put(p.getName(), valueName(p, st.getValue(p))));
            }
        }
        out.add(Item.of(dev.seraphicness.linkbuilder.mod.Lang.t("slot.remove"), () -> set.accept("")));
        out.add(Item.of(dev.seraphicness.linkbuilder.mod.Lang.t("slot.copy"), () -> net.minecraft.client.Minecraft.getInstance().keyboardHandler.setClipboard(state)));
        if (weight != null) {
            out.add(Item.LINE);
            for (int w : new int[] { 1, 5, 10, 20, 50, 100 }) {
                out.add(Item.of(dev.seraphicness.linkbuilder.mod.Lang.t("slot.share", w), () -> weight.accept(w)));
            }
        }
        properties(state).forEach((name, values) -> {
            out.add(Item.LINE);
            for (String v : values.size() > 16 ? values.subList(0, 16) : values) {
                out.add(new Item(name + ": " + v, "", v.equals(now.properties().getOrDefault(name, defaults.get(name))), () -> {
                    Map<String, String> p = new TreeMap<>(now.properties());
                    p.put(name, v);
                    set.accept(new BlockStateString(id(state), p).toString());
                }));
            }
        });
        return out;
    }
}
