package dev.seraphicness.linkbuilder.mod.render;

import com.mojang.math.Axis;
import dev.seraphicness.linkbuilder.common.voxel.GhostBlocks;
import dev.seraphicness.linkbuilder.mod.state.ClientState;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.resources.Identifier;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomModelData;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** CraftEngine furniture in previews: display entities that exist on this client only. */
public final class GhostFurniture {

    private static final int MAX = 4000;
    /** Far below the ids servers and other mods give out. */
    private static int nextId = -1_900_000_000;

    private static final List<Entity> SHOWN = new ArrayList<>();
    private static final Set<Integer> HIDDEN = new HashSet<>();
    private static List<GhostBlocks.Furniture> current = List.of();
    private static Object looksFrom;
    private static final Map<String, List<Map<String, String>>> LOOKS = new HashMap<>();

    private GhostFurniture() {
    }

    /** Whether an entity of the world is left out because the preview removes its furniture. */
    public static boolean hidden(Entity e) {
        return !HIDDEN.isEmpty() && HIDDEN.contains(e.getId());
    }

    public static int count() {
        return SHOWN.size();
    }

    static void forget() {
        SHOWN.clear();
        HIDDEN.clear();
        current = List.of();
    }

    static void show(ClientLevel level, List<GhostBlocks.Furniture> wanted) {
        if (wanted.equals(current)) {
            return;
        }
        current = wanted;
        SHOWN.forEach(e -> level.removeEntity(e.getId(), Entity.RemovalReason.DISCARDED));
        SHOWN.clear();
        HIDDEN.clear();
        List<Map<String, String>> rows = ClientState.get().listing("furniture_looks");
        if (rows != looksFrom) {
            looksFrom = rows;
            LOOKS.clear();
            rows.forEach(r -> LOOKS.computeIfAbsent(r.get("look"), k -> new ArrayList<>()).add(r));
        }
        for (GhostBlocks.Furniture f : wanted) {
            for (Map<String, String> r : LOOKS.getOrDefault(f.id(), List.of())) {
                if (!f.add()) {
                    Vec3 at = position(f, r);
                    for (Entity e : level.getEntities((Entity) null, AABB.ofSize(at, 0.2, 0.2, 0.2).inflate(1), x -> x instanceof Display)) {
                        if (e.position().distanceToSqr(at) < 0.01) {
                            HIDDEN.add(e.getId());
                        }
                    }
                } else if (SHOWN.size() < MAX) {
                    try {
                        Entity e = create(level, f, r);
                        level.addEntity(e);
                        SHOWN.add(e);
                    } catch (RuntimeException unreadable) {
                        // left out
                    }
                }
            }
        }
    }

    private static float[] floats(Map<String, String> r, String key) {
        String[] p = r.get(key).split(",");
        float[] out = new float[p.length];
        for (int i = 0; i < p.length; i++) {
            out[i] = Float.parseFloat(p[i]);
        }
        return out;
    }

    /** CraftEngine's own arithmetic: offsets are written for a furniture facing yaw 180. */
    private static Vec3 position(GhostBlocks.Furniture f, Map<String, String> r) {
        float[] o = floats(r, "at");
        Vector3f v = Axis.YP.rotationDegrees(f.yaw() - 180).transform(new Vector3f(o[0], o[1], o[2]));
        return new Vec3(f.x() + v.x, f.y() + v.y, f.z() - v.z);
    }

    private static Entity create(ClientLevel level, GhostBlocks.Furniture f, Map<String, String> r) {
        var ops = level.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        CompoundTag tag = new CompoundTag();
        boolean block = r.containsKey("block");
        if (block) {
            BlockState s = TextureColors.state(r.get("block"), ClientState.get());
            tag.put("block_state", BlockState.CODEC.encodeStart(ops, s).getOrThrow());
        } else {
            ItemStack item = new ItemStack(BuiltInRegistries.ITEM.getOptional(Identifier.parse(r.get("base"))).orElse(Items.PAPER));
            if (!r.get("model").isEmpty()) {
                item.set(DataComponents.ITEM_MODEL, Identifier.parse(r.get("model")));
            }
            float data = Float.parseFloat(r.get("data"));
            if (data != 0) {
                item.set(DataComponents.CUSTOM_MODEL_DATA, new CustomModelData(List.of(data), List.of(), List.of(), List.of()));
            }
            tag.put("item", ItemStack.CODEC.encodeStart(ops, item).getOrThrow());
            tag.putString("item_display", r.get("context"));
        }
        float[] move = floats(r, "move"), scale = floats(r, "scale"), turn = floats(r, "turn"), rot = floats(r, "rot");
        var transform = new com.mojang.math.Transformation(new Vector3f(move[0], move[1], move[2]), new Quaternionf(turn[0], turn[1], turn[2], turn[3]),
                new Vector3f(scale[0], scale[1], scale[2]), new Quaternionf());
        tag.put("transformation", com.mojang.math.Transformation.EXTENDED_CODEC.encodeStart(ops, transform).getOrThrow());
        tag.putString("billboard", r.get("billboard"));
        Display e = block ? new Display.BlockDisplay(EntityTypes.BLOCK_DISPLAY, level) : new Display.ItemDisplay(EntityTypes.ITEM_DISPLAY, level);
        e.load(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), tag));
        e.setId(nextId++);
        Vec3 at = position(f, r);
        e.snapTo(at.x, at.y, at.z, f.yaw() + rot[1], rot[0]);
        e.setOldPosAndRot();
        return e;
    }
}
