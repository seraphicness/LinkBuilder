package dev.seraphicness.linkbuilder.paper.ops;

import dev.seraphicness.linkbuilder.common.i18n.Tr;
import dev.seraphicness.linkbuilder.common.math.BlockPos;
import dev.seraphicness.linkbuilder.common.math.Box;
import dev.seraphicness.linkbuilder.common.noise.Noise;
import dev.seraphicness.linkbuilder.common.noise.NoiseType;
import dev.seraphicness.linkbuilder.common.pattern.Pattern;
import dev.seraphicness.linkbuilder.common.protocol.PaletteEntry;
import dev.seraphicness.linkbuilder.common.state.BlockStateString;
import dev.seraphicness.linkbuilder.paper.clipboard.Clipboard;
import dev.seraphicness.linkbuilder.paper.edit.Target;
import dev.seraphicness.linkbuilder.paper.world.TileNbt;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Tag;
import org.bukkit.block.BlockState;
import org.bukkit.block.Sign;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.sign.Side;
import org.bukkit.craftbukkit.block.data.CraftBlockData;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * WorldEdit's special patterns, usable wherever a block is:
 * <pre>
 *  ##wool  ##*stairs       a random block of a tag (* = random state too)
 *  *oak_log                a random state of a block
 *  ^spruce_stairs          change the type, keep the properties
 *  ^[waterlogged=true]     change properties, keep the type
 *  #clipboard  #clipboard@[1,0,2]   the clipboard, repeated
 *  #simplex[8][stone,andesite]      noise bands (perlin, simplex, voronoi, ridgedmulti)
 *  hand  offhand  pos1     the held block / the block at pos1
 *  oak_sign|Hello|World    sign text
 *  chest{Items:[…]}        block entity data
 * </pre>
 */
final class PatternParts {

    private PatternParts() {
    }

    static boolean special(String s) {
        return s.startsWith("#") || s.startsWith("*") || s.startsWith("^") || s.indexOf('|') > 0 || s.indexOf('{') > 0
                || s.equals("hand") || s.equals("offhand") || s.equals("pos1");
    }

    static Editor.Fill of(Ctx c, Editor ed, String s) {
        long seed = Editor.seed(c);
        if (s.startsWith("##")) {
            boolean states = s.startsWith("##*");
            List<BlockData> all = new ArrayList<>();
            for (Material m : tag(s.substring(states ? 3 : 2)).getValues()) {
                all.addAll(states ? states(ed, m.getKey().asString()) : List.of(m.createBlockData()));
            }
            return random(all, seed);
        }
        if (s.startsWith("*")) {
            return random(states(ed, s.substring(1)), seed);
        }
        if (s.startsWith("^")) {
            return apply(c, ed, s.substring(1));
        }
        if (s.startsWith("#")) {
            return named(c, ed, s.substring(1));
        }
        switch (s) {
            case "hand", "offhand" -> {
                Target t = Target.of(held(c, ed, s.equals("hand")));
                return (x, y, z) -> t;
            }
            case "pos1" -> {
                BlockPos p = c.session().corner(true);
                if (p == null) {
                    throw new IllegalStateException(Tr.t("edit.select_an_area_first"));
                }
                Target t = Target.of(c.view().data(p.x(), p.y(), p.z()));
                return (x, y, z) -> t;
            }
            default -> {
                Target t = withData(ed, s);
                return (x, y, z) -> t;
            }
        }
    }

    static Tag<Material> tag(String id) {
        NamespacedKey k = NamespacedKey.fromString(id.toLowerCase(Locale.ROOT));
        Tag<Material> t = k == null ? null : Bukkit.getTag(Tag.REGISTRY_BLOCKS, k, Material.class);
        if (t == null || t.getValues().isEmpty()) {
            throw new IllegalArgumentException(Tr.t("edit.unknown_tag", id));
        }
        return t;
    }

    private static Editor.Fill random(List<BlockData> all, long seed) {
        Target[] t = all.stream().map(Target::of).toArray(Target[]::new);
        return (x, y, z) -> t[(int) Long.remainderUnsigned(mix(x, y, z, seed), t.length)];
    }

    private static long mix(int x, int y, int z, long seed) {
        long h = seed ^ x * 0x9E3779B97F4A7C15L ^ y * 0xC2B2AE3D27D4EB4FL ^ z * 0x165667B19E3779F9L;
        h = (h ^ h >>> 33) * 0xFF51AFD7ED558CCDL;
        return h ^ h >>> 33;
    }

    /** Every state of a block, CraftEngine's included. */
    private static List<BlockData> states(Editor ed, String text) {
        String id = BlockStateString.parse(text).id();
        for (PaletteEntry e : ed.ce().palette()) {
            if (e.isBlock() && e.id().equals(id)) {
                return e.visualStates().keySet().stream().map(ed.codec()::decode).toList();
            }
        }
        List<BlockData> out = new ArrayList<>();
        ((CraftBlockData) ed.codec().decode(id)).getState().getBlock().getStateDefinition().getPossibleStates()
                .forEach(st -> out.add(st.asBlockData()));
        return out;
    }

    /** {@code block}, {@code block[props]} or {@code [props]} on top of what is there. */
    private static Editor.Fill apply(Ctx c, Editor ed, String text) {
        boolean keepType = text.startsWith("[");
        BlockStateString want = BlockStateString.parse(keepType ? "x" + text : text);
        if (!keepType) {
            ed.codec().decode(want.toString());
        }
        Map<BlockData, Target> done = new ConcurrentHashMap<>();
        return (x, y, z) -> done.computeIfAbsent(c.view().data(x, y, z), cur -> {
            BlockStateString has = BlockStateString.parse(ed.codec().encode(cur));
            BlockStateString ok = new BlockStateString(keepType ? has.id() : want.id(), keepType ? has.properties() : Map.of());
            // Property by property: the new block may not have all of them.
            Map<String, String> wanted = new LinkedHashMap<>(has.properties());
            wanted.putAll(want.properties());
            for (Map.Entry<String, String> e : wanted.entrySet()) {
                try {
                    BlockStateString step = ok.with(e.getKey(), e.getValue());
                    String made = ed.codec().encode(ed.codec().decode(step.toString()));
                    if (e.getValue().equals(BlockStateString.parse(made).properties().get(e.getKey()))) {
                        ok = step;
                    }
                } catch (IllegalArgumentException missing) {
                    // not a property of this block
                }
            }
            return Target.of(ok.equals(has) ? cur : ed.codec().decode(ok.toString()));
        });
    }

    private static Editor.Fill named(Ctx c, Editor ed, String s) {
        String name = s.split("[@\\[]", 2)[0].toLowerCase(Locale.ROOT);
        switch (name) {
            case "clipboard", "copy" -> {
                Clipboard clip = c.session().clipboard();
                if (clip == null) {
                    throw new IllegalStateException(Tr.t("command.the_clipboard_is_empty"));
                }
                int[] off = new int[3];
                if (s.contains("@")) {
                    String[] p = s.substring(s.indexOf('@') + 1).replaceAll("[\\[\\]]", "").split(",");
                    for (int i = 0; i < 3 && i < p.length; i++) {
                        off[i] = Integer.parseInt(p[i].trim());
                    }
                }
                Box b = clip.sourceBox();
                return (x, y, z) -> {
                    int i = clip.index(Math.floorMod(x - off[0], b.sizeX()), Math.floorMod(y - off[1], b.sizeY()), Math.floorMod(z - off[2], b.sizeZ()));
                    return clip.block(i) == null ? null : new Target(clip.block(i), clip.tile(i));
                };
            }
            case "simplex", "perlin", "voronoi", "ridgedmulti" -> {
                int a = s.indexOf('['), b = s.indexOf(']');
                if (a < 0 || b < 0 || b + 2 >= s.length() || s.charAt(b + 1) != '[') {
                    throw new IllegalArgumentException(Tr.t("edit.noise_pattern_form", name));
                }
                double scale = Math.max(0.5, Double.parseDouble(s.substring(a + 1, b)));
                Pattern p = Pattern.parse(s.substring(b + 2, s.lastIndexOf(']')));
                Editor.Fill[] parts = p.entries().stream().map(e -> ed.fill(c, e.state())).toArray(Editor.Fill[]::new);
                double total = p.entries().stream().mapToDouble(Pattern.Entry::weight).sum();
                Noise noise = new Noise(name.equals("voronoi") ? NoiseType.VORONOI : name.equals("perlin") ? NoiseType.PERLIN : NoiseType.SIMPLEX,
                        scale, (int) Editor.seed(c));
                boolean ridged = name.equals("ridgedmulti");
                return (x, y, z) -> {
                    double v = noise.sample(x, y, z);
                    double left = Math.clamp(ridged ? 1 - Math.abs(v * 2 - 1) : v, 0, 1) * total;
                    for (int i = 0; i < parts.length - 1; i++) {
                        left -= p.entries().get(i).weight();
                        if (left < 0) {
                            return parts[i].at(x, y, z);
                        }
                    }
                    return parts[parts.length - 1].at(x, y, z);
                };
            }
            default -> throw new IllegalArgumentException(Tr.t("edit.unknown_pattern", "#" + name));
        }
    }

    private static BlockData held(Ctx c, Editor ed, boolean main) {
        ItemStack i = ed.onMain(() -> {
            var inv = c.player().getInventory();
            return main ? inv.getItemInMainHand() : inv.getItemInOffHand();
        });
        String custom = ed.ce().blockOf(i);
        if (custom != null) {
            return ed.codec().decode(custom);
        }
        Material m = i.getType();
        if (!m.isBlock()) {
            throw new IllegalArgumentException(Tr.t("edit.not_a_block_in_hand"));
        }
        return m.createBlockData();
    }

    private static Target withData(Editor ed, String s) {
        int brace = s.indexOf('{'), bar = s.indexOf('|');
        boolean nbt = brace > 0 && (bar < 0 || brace < bar);
        BlockData data = ed.codec().decode(s.substring(0, nbt ? brace : bar));
        BlockState tile = data.createBlockState();
        if (nbt) {
            if (!TileNbt.load(tile, s.substring(brace))) {
                throw new IllegalArgumentException(Tr.t("edit.unknown_block", s));
            }
        } else if (tile instanceof Sign sign) {
            String[] lines = s.substring(bar + 1).split("\\|", -1);
            for (int i = 0; i < 4 && i < lines.length; i++) {
                sign.getSide(Side.FRONT).line(i, Component.text(lines[i].replace('_', ' ')));
            }
        } else {
            throw new IllegalArgumentException(Tr.t("edit.unknown_block", s));
        }
        return new Target(data, tile);
    }
}
