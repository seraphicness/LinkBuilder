package dev.seraphicness.linkbuilder.paper.ce;

import dev.seraphicness.linkbuilder.common.math.BlockPos;
import dev.seraphicness.linkbuilder.common.math.Box;
import dev.seraphicness.linkbuilder.common.math.Direction;
import dev.seraphicness.linkbuilder.common.protocol.PaletteEntry;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Entity;

import java.util.List;
import java.util.UUID;

/**
 * Everything LinkBuilder needs from CraftEngine, behind an interface so the plugin loads and
 * works without it. Only {@link CraftEngineHook} touches CraftEngine classes, and it is only
 * instantiated after confirming the plugin is enabled.
 */
public interface CraftEngineBridge {

    boolean present();

    /** CraftEngine state text ({@code ns:id[props]}) for a custom block state, else {@code null}. */
    String encode(BlockData data);

    /** Real server BlockData for a CraftEngine state text, else {@code null} if unknown. */
    BlockData decode(String stateText);

    /** Places a CraftEngine state through CraftEngine's API (no physics, no drops). */
    boolean place(Block block, BlockData data);

    /** Human-readable name (translation key prefixed with {@code translate:} when available). */
    String displayName(String stateText);

    List<PaletteEntry> palette();

    // ---- furniture ----

    boolean isFurnitureId(String id);

    /** Furniture whose anchor lies inside the box. */
    List<FurnitureSnapshot> furnitureIn(World world, Box box);

    /** Same, but returns the live entities' UUIDs paired with the snapshot (for removal). */
    List<UUID> furnitureUuidsIn(World world, Box box);

    FurnitureSnapshot snapshot(UUID baseEntity);

    boolean removeFurniture(UUID baseEntity);

    /** @return UUID of the new furniture's base entity, or {@code null} on failure */
    UUID placeFurniture(World world, FurnitureSnapshot snapshot);

    /** Fresh furniture of an id (default/explicit variant). */
    UUID placeFurniture(World world, String id, String variant, double x, double y, double z, float yaw);

    /** Furniture id of an entity belonging to a furniture (base, hitbox, seat), or {@code null}. */
    UUID furnitureOf(Entity entity);

    /** The item that places a block or furniture, or {@code null}. */
    default org.bukkit.inventory.ItemStack itemOf(String id) {
        return null;
    }

    /** The id of a CraftEngine item, or {@code null} for any other. */
    default String itemId(org.bukkit.inventory.ItemStack item) {
        return null;
    }

    /** The state a CraftEngine block item would be placed as, or {@code null} if the item places none. Main thread. */
    default BlockData placed(org.bukkit.entity.Player player, org.bukkit.inventory.EquipmentSlot hand, org.bukkit.inventory.ItemStack item,
                             BlockPos at, Direction face, double hx, double hy, double hz) {
        return null;
    }

    /** Names how a furniture looks, for {@link #looks}. */
    default String look(FurnitureSnapshot s) {
        return s.id();
    }

    /** The display entities every furniture variant consists of; one row per entity. */
    default List<java.util.Map<String, String>> looks() {
        return List.of();
    }

    /** State text of the block an item places, or {@code null} if it is not a CraftEngine block. */
    String blockOf(org.bukkit.inventory.ItemStack item);

    /** No-op stand-in when CraftEngine is absent. */
    CraftEngineBridge NONE = new CraftEngineBridge() {
        public boolean present() {
            return false;
        }

        public String encode(BlockData data) {
            return null;
        }

        public BlockData decode(String stateText) {
            return null;
        }

        public boolean place(Block block, BlockData data) {
            return false;
        }

        public String displayName(String stateText) {
            return stateText;
        }

        public List<PaletteEntry> palette() {
            return List.of();
        }

        public boolean isFurnitureId(String id) {
            return false;
        }

        public List<FurnitureSnapshot> furnitureIn(World world, Box box) {
            return List.of();
        }

        public List<UUID> furnitureUuidsIn(World world, Box box) {
            return List.of();
        }

        public FurnitureSnapshot snapshot(UUID baseEntity) {
            return null;
        }

        public boolean removeFurniture(UUID baseEntity) {
            return false;
        }

        public UUID placeFurniture(World world, FurnitureSnapshot snapshot) {
            return null;
        }

        public UUID placeFurniture(World world, String id, String variant, double x, double y, double z, float yaw) {
            return null;
        }

        public UUID furnitureOf(Entity entity) {
            return null;
        }

        public String blockOf(org.bukkit.inventory.ItemStack item) {
            return null;
        }
    };
}
