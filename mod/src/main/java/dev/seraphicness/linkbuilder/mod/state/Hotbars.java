package dev.seraphicness.linkbuilder.mod.state;

import net.minecraft.client.Minecraft;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.world.item.ItemStack;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Any number of hotbars, kept per server or world. The one in use is the player's own; the others wait here. */
public final class Hotbars {

    private static final List<ItemStack[]> ROWS = new ArrayList<>();
    private static int current;
    private static Path file;

    private Hotbars() {
    }

    private static Path path() {
        Minecraft mc = Minecraft.getInstance();
        String name = mc.getCurrentServer() != null ? mc.getCurrentServer().ip : mc.getSingleplayerServer() != null
                ? mc.getSingleplayerServer().getWorldData().getLevelName() : "default";
        return Prefs.dir().resolve("hotbars").resolve(name.replaceAll("[^\\p{L}\\p{N}._-]", "_") + ".nbt");
    }

    private static ItemStack[] empty() {
        ItemStack[] r = new ItemStack[9];
        Arrays.fill(r, ItemStack.EMPTY);
        return r;
    }

    /** Reads the file of the server joined last, if that has not happened yet. */
    private static void open() {
        Path p = path();
        if (p.equals(file)) {
            return;
        }
        file = p;
        ROWS.clear();
        current = 0;
        if (!Files.exists(p)) {
            return;
        }
        try {
            CompoundTag t = NbtIo.read(p);
            var ops = Minecraft.getInstance().level.registryAccess().createSerializationContext(NbtOps.INSTANCE);
            current = t == null ? 0 : Math.max(0, t.getIntOr("current", 0));
            for (Tag row : t == null ? new ListTag() : t.getListOrEmpty("rows")) {
                ItemStack[] items = empty();
                ListTag l = ((CompoundTag) row).getListOrEmpty("items");
                for (int i = 0; i < Math.min(9, l.size()); i++) {
                    items[i] = ItemStack.OPTIONAL_CODEC.parse(ops, l.get(i)).result().orElse(ItemStack.EMPTY);
                }
                ROWS.add(items);
            }
        } catch (IOException | RuntimeException unreadable) {
            ROWS.clear();
        }
    }

    private static void save() {
        var ops = Minecraft.getInstance().level.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        ListTag rows = new ListTag();
        for (ItemStack[] r : ROWS) {
            ListTag l = new ListTag();
            for (ItemStack i : r) {
                l.add(ItemStack.OPTIONAL_CODEC.encodeStart(ops, i).result().orElseGet(CompoundTag::new));
            }
            CompoundTag row = new CompoundTag();
            row.put("items", l);
            rows.add(row);
        }
        CompoundTag t = new CompoundTag();
        t.putInt("current", current);
        t.put("rows", rows);
        try {
            Files.createDirectories(file.getParent());
            NbtIo.write(t, file);
        } catch (IOException e) {
            ClientState.get().notify(e.getMessage());
        }
    }

    public static int current() {
        open();
        return current;
    }

    public static ItemStack[] row(int i) {
        open();
        if (i == current) {
            ItemStack[] r = empty();
            for (int k = 0; k < 9; k++) {
                r[k] = Minecraft.getInstance().player.getInventory().getItem(k);
            }
            return r;
        }
        return i < ROWS.size() ? ROWS.get(i) : empty();
    }

    /** One more than are in use, so there is always an empty one. */
    public static int count() {
        open();
        return Math.max(ROWS.size(), current + 1) + 1;
    }

    private static void keep(int i, ItemStack[] row) {
        while (ROWS.size() <= i) {
            ROWS.add(empty());
        }
        ROWS.set(i, Arrays.stream(row).map(ItemStack::copy).toArray(ItemStack[]::new));
    }

    /** Puts one item into the player's hotbar, as the creative inventory does. */
    public static void give(int slot, ItemStack item) {
        Minecraft mc = Minecraft.getInstance();
        mc.player.getInventory().setItem(slot, item);
        mc.gameMode.handleCreativeModeItemAdd(item, 36 + slot);
    }

    /** Swaps to another hotbar. */
    public static void use(int i) {
        open();
        Minecraft mc = Minecraft.getInstance();
        if (i == current || mc.player == null || !mc.player.isCreative()) {
            return;
        }
        ItemStack[] next = row(i);
        keep(current, row(current));
        current = i;
        for (int k = 0; k < 9; k++) {
            give(k, next[k].copy());
        }
        save();
    }

    /** The block looked at, from another saved hotbar. @return whether one of them has it and the one in use has not */
    public static boolean pick() {
        Minecraft mc = Minecraft.getInstance();
        if (!Prefs.get().theme.pickHotbar || !ClientState.get().accepted || mc.player == null || !mc.player.isCreative() || mc.hasControlDown()
                || !(mc.hitResult instanceof net.minecraft.world.phys.BlockHitResult h) || h.getType() != net.minecraft.world.phys.HitResult.Type.BLOCK) {
            return false;
        }
        String id = dev.seraphicness.linkbuilder.mod.gui.BlockList.id(dev.seraphicness.linkbuilder.mod.gui.BlockList.shown(mc.level.getBlockState(h.getBlockPos())));
        int own = slot(row(current()), id);
        for (int i = 0; own < 0 && i < ROWS.size(); i++) {
            int slot = i == current ? -1 : slot(ROWS.get(i), id);
            if (slot >= 0) {
                use(i);
                mc.player.getInventory().setSelectedSlot(slot);
                return true;
            }
        }
        return false;
    }

    private static int slot(ItemStack[] row, String id) {
        for (int i = 0; i < 9; i++) {
            String has = dev.seraphicness.linkbuilder.mod.gui.BlockList.placedBy(row[i]);
            if (has != null && dev.seraphicness.linkbuilder.mod.gui.BlockList.id(has).equals(id)) {
                return i;
            }
        }
        return -1;
    }

    public static void set(int row, int slot, ItemStack item) {
        open();
        if (row == current) {
            give(slot, item);
            return;
        }
        ItemStack[] r = row(row).clone();
        r[slot] = item;
        keep(row, r);
        save();
    }

    /** Empties all saved hotbars; what the player holds stays. */
    public static void clear() {
        open();
        ROWS.clear();
        current = 0;
        save();
    }
}
