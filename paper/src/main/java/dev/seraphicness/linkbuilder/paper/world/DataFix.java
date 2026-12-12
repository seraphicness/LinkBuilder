package dev.seraphicness.linkbuilder.paper.world;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.datafixers.DSL;
import com.mojang.serialization.Dynamic;
import dev.seraphicness.linkbuilder.common.nbt.Nbt;
import dev.seraphicness.linkbuilder.common.state.BlockStateString;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.nbt.TagParser;
import net.minecraft.util.datafix.DataFixers;
import net.minecraft.util.datafix.fixes.References;
import org.bukkit.Bukkit;

import java.util.LinkedHashMap;
import java.util.Map;

/** Upgrades data from older Minecraft versions with vanilla's own data fixer (old schematics). */
public final class DataFix {

    private DataFix() {
    }

    @SuppressWarnings("deprecation")
    public static int current() {
        return Bukkit.getUnsafe().getDataVersion();
    }

    private static Map<String, Object> fix(DSL.TypeReference type, Map<String, Object> in, int from) {
        if (from <= 0 || from >= current()) {
            return in;
        }
        try {
            CompoundTag tag = TagParser.parseCompoundFully(Nbt.toSnbt(in));
            Tag out = DataFixers.getDataFixer().update(type, new Dynamic<Tag>(NbtOps.INSTANCE, tag), from, current()).getValue();
            return Nbt.parseCompound(out.toString());
        } catch (CommandSyntaxException | RuntimeException e) {
            return in;
        }
    }

    public static Map<String, Object> blockEntity(Map<String, Object> nbt, int from) {
        return fix(References.BLOCK_ENTITY, nbt, from);
    }

    public static Map<String, Object> entity(Map<String, Object> nbt, int from) {
        return fix(References.ENTITY, nbt, from);
    }

    public static String state(String text, int from) {
        BlockStateString s = BlockStateString.parse(text);
        if (!s.isMinecraft() || from <= 0 || from >= current()) {
            return text;
        }
        Map<String, Object> in = new LinkedHashMap<>();
        in.put("Name", s.id());
        if (!s.properties().isEmpty()) {
            in.put("Properties", new LinkedHashMap<String, Object>(s.properties()));
        }
        return text(fix(References.BLOCK_STATE, in, from));
    }

    /** {id, properties} (26.3) or {Name, Properties} (older) → {@code name[k=v]}. */
    public static String text(Map<?, ?> state) {
        Map<String, String> props = new LinkedHashMap<>();
        Object p = state.get("properties") instanceof Map<?, ?> lower ? lower : state.get("Properties");
        if (p instanceof Map<?, ?> m) {
            m.forEach((k, v) -> props.put(String.valueOf(k), String.valueOf(v)));
        }
        Object name = state.get("id") instanceof String id ? id : state.get("Name");
        return new BlockStateString(name == null ? "minecraft:air" : String.valueOf(name), props).toString();
    }
}
