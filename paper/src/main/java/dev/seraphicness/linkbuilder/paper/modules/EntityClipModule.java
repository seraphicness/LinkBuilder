package dev.seraphicness.linkbuilder.paper.modules;

import dev.seraphicness.linkbuilder.common.action.ActionArgs;
import dev.seraphicness.linkbuilder.common.i18n.Tr;
import dev.seraphicness.linkbuilder.paper.ops.ActionRegistry;
import dev.seraphicness.linkbuilder.paper.ops.Ctx;
import dev.seraphicness.linkbuilder.paper.ops.Editor;
import dev.seraphicness.linkbuilder.paper.world.EntityHistory;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Marker;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Copies of single display and marker entities: Ctrl+C, Ctrl+V and an item that places them. */
public final class EntityClipModule implements Listener {

    private static final int MAX_ITEM = 24_000;

    /** Main thread only. */
    private final Map<UUID, byte[]> copied = new HashMap<>();
    private final Editor ed;
    private final NamespacedKey key;
    private final ActionRegistry registry;
    private final java.util.function.Function<Player, dev.seraphicness.linkbuilder.paper.session.PlayerSession> sessions;

    private EntityClipModule(ActionRegistry registry, Editor ed, java.util.function.Function<Player, dev.seraphicness.linkbuilder.paper.session.PlayerSession> sessions) {
        this.registry = registry;
        this.ed = ed;
        this.sessions = sessions;
        key = new NamespacedKey(ed.plugin(), "entity");
    }

    public static void register(ActionRegistry r, Editor ed, java.util.function.Function<Player, dev.seraphicness.linkbuilder.paper.session.PlayerSession> sessions) {
        EntityClipModule m = new EntityClipModule(r, ed, sessions);
        ed.plugin().getServer().getPluginManager().registerEvents(m, ed.plugin());
        String cat = "display";
        r.register(cat, "entity_copy", c -> {
            m.copied.put(c.player().getUniqueId(), EntityHistory.serialize(find(c)));
            c.reply().ok(Tr.t("display.copied"), 1);
        });
        r.register(cat, "entity_paste", c -> {
            byte[] data = m.copied.get(c.player().getUniqueId());
            if (data == null) {
                throw new IllegalArgumentException(Tr.t("display.nothing_copied"));
            }
            m.place(c, data);
        });
        r.register(cat, "entity_item", c -> m.give(c));
        // What the item does; the event below calls it, so that permissions and limits count.
        r.register(cat, "entity_place", c -> m.place(c, c.player().getInventory().getItemInMainHand().getPersistentDataContainer().get(m.key, PersistentDataType.BYTE_ARRAY)));
    }

    private static boolean allowed(Entity e) {
        return (e instanceof Display || e instanceof Marker) && e.getPassengers().stream().allMatch(EntityClipModule::allowed);
    }

    private static Entity find(Ctx c) {
        Entity e = c.world().getEntity(UUID.fromString(c.args().require("uuid")));
        while (e != null && e.getVehicle() instanceof Display root) {
            e = root;
        }
        if (e == null || !allowed(e)) {
            throw new IllegalArgumentException(Tr.t("display.display_not_found"));
        }
        return e;
    }

    private void place(Ctx c, byte[] data) {
        // The bytes of an item can come from anybody in creative mode.
        Entity e;
        try {
            e = data == null ? null : EntityHistory.deserialize(data, c.world(), false);
        } catch (RuntimeException broken) {
            e = null;
        }
        if (e == null || !allowed(e)) {
            throw new IllegalArgumentException(Tr.t("display.display_not_found"));
        }
        ActionArgs a = c.args();
        Location l = c.player().getLocation();
        Location to = new Location(c.world(), a.decimal("x", l.getX()), a.decimal("y", l.getY()), a.decimal("z", l.getZ()),
                (float) a.decimal("yaw", e.getYaw()), e.getPitch());
        if (!EntityHistory.spawn(e, to)) {
            throw new IllegalArgumentException(Tr.t("display.display_not_found"));
        }
        ed.recordExtra(c, Tr.t("display.pasted"), EntityHistory.change(c.world(), null, EntityHistory.snap(e)));
        c.reply().ok(Tr.t("display.pasted"), 1);
        if (e instanceof Marker) {
            MarkerModule.list(c, ed);
        } else {
            DisplayModule.list(c, ed);
        }
    }

    private void give(Ctx c) {
        Entity e = find(c);
        byte[] data = EntityHistory.serialize(e);
        if (data.length > MAX_ITEM) {
            throw new IllegalArgumentException(Tr.t("display.too_large_for_an_item"));
        }
        ItemStack look = e instanceof ItemDisplay d && !d.getItemStack().isEmpty() ? d.getItemStack().asOne()
                : new ItemStack(e instanceof BlockDisplay b && b.getBlock().getMaterial().isItem() ? b.getBlock().getMaterial() : e instanceof Marker ? Material.ARMOR_STAND : Material.NAME_TAG);
        look.editMeta(m -> {
            m.itemName(Component.translatable(e.getType().translationKey(), NamedTextColor.AQUA));
            m.setEnchantmentGlintOverride(true);
            m.getPersistentDataContainer().set(key, PersistentDataType.BYTE_ARRAY, data);
        });
        c.player().getInventory().setItemInMainHand(look);
        c.reply().ok(Tr.t("display.item_given"), 1);
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onUse(PlayerInteractEvent e) {
        ItemStack item = e.getItem();
        if (item == null || !item.getPersistentDataContainer().has(key, PersistentDataType.BYTE_ARRAY)) {
            return;
        }
        e.setCancelled(true);
        Player p = e.getPlayer();
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK || e.getHand() != org.bukkit.inventory.EquipmentSlot.HAND || e.getInteractionPoint() == null) {
            return;
        }
        // Towards the player in quarter turns; finer with the sneak (45°) or sprint key (15°).
        int step = p.isSneaking() ? 45 : p.getCurrentInput().isSprint() ? 15 : 90;
        Location at = e.getInteractionPoint();
        ActionArgs a = ActionArgs.create().put("x", at.getX()).put("y", at.getY()).put("z", at.getZ())
                .put("yaw", Location.normalizeYaw(Math.round((p.getYaw() + 180) / step) * step));
        registry.dispatch(new Ctx(p, sessions.apply(p), a, (ok, message, n) -> {
            if (!ok && !message.isEmpty()) {
                p.sendActionBar(Component.text(dev.seraphicness.linkbuilder.paper.Lang.render(message, p)));
            }
        }, ed), "entity_place");
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        copied.remove(e.getPlayer().getUniqueId());
    }
}
