package dev.seraphicness.linkbuilder.paper.modules;

import dev.seraphicness.linkbuilder.common.i18n.Tr;
import dev.seraphicness.linkbuilder.common.action.ActionArgs;
import dev.seraphicness.linkbuilder.common.math.BlockPos;
import dev.seraphicness.linkbuilder.common.math.Box;
import dev.seraphicness.linkbuilder.common.nbt.ForeignSchematics;
import dev.seraphicness.linkbuilder.common.nbt.Nbt;
import dev.seraphicness.linkbuilder.common.voxel.ThumbLayout;
import dev.seraphicness.linkbuilder.common.nbt.NbtList;
import dev.seraphicness.linkbuilder.paper.ce.FurnitureSnapshot;
import dev.seraphicness.linkbuilder.paper.clipboard.Clipboard;
import dev.seraphicness.linkbuilder.paper.clipboard.SchematicIO;
import dev.seraphicness.linkbuilder.paper.ops.ActionRegistry;
import dev.seraphicness.linkbuilder.paper.ops.Ctx;
import dev.seraphicness.linkbuilder.paper.ops.Editor;
import dev.seraphicness.linkbuilder.paper.world.BlockCodec;
import dev.seraphicness.linkbuilder.paper.world.DataFix;
import dev.seraphicness.linkbuilder.paper.world.TileNbt;
import org.bukkit.block.BlockState;
import org.bukkit.block.data.BlockData;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Blueprints ({@code .lbp}: gzipped NBT with CraftEngine-aware palette, block entities,
 * furniture, entities and metadata), Sponge schematic ({@code .schem} v2/v3) import/export and
 * vanilla structure ({@code .nbt}) import/export, and import of Litematica ({@code .litematic}) and
 * Axiom ({@code .bp}) schematics.
 */
public final class BlueprintModule {

    private BlueprintModule() {
    }

    static File dir(Editor ed) {
        File d = new File(ed.settings().blueprintDirectory());
        if (!d.isAbsolute()) {
            d = new File(ed.plugin().getDataFolder(), ed.settings().blueprintDirectory());
        }
        d.mkdirs();
        return d;
    }

    static String safeName(String name) {
        String n = name.trim().replaceAll("[^A-Za-z0-9_\\-가-힣 ]", "").trim();
        if (n.isEmpty() || n.length() > 64) {
            throw new IllegalArgumentException(Tr.t("blueprint.names_must_be_1_64_characters"));
        }
        return n;
    }

    public static void register(ActionRegistry r, Editor ed) {
        String cat = "blueprint";
        r.register(cat, "blueprint_save", c -> save(c, ed));
        r.register(cat, "blueprint_load", c -> load(c, ed));
        r.register(cat, "blueprint_list", c -> list(c, ed));
        r.register(cat, "blueprint_delete", c -> {
            String name = safeName(c.args().require("name"));
            File f = blueprint(ed, name);
            boolean admin = c.player().hasPermission("linkbuilder.blueprint.admin");
            String player = c.player().getName();
            ed.async(c, () -> {
                String author = admin ? "" : String.valueOf(Nbt.read(Files.readAllBytes(f.toPath())).getOrDefault("Author", ""));
                if (!author.isEmpty() && !author.equals(player)) {
                    throw new IllegalArgumentException(Tr.t("blueprint.you_cannot_delete_another_builders_blueprint"));
                }
                Files.delete(f.toPath());
                return name;
            }, n -> c.reply().ok(Tr.t("blueprint.blueprint_deleted", n), 0));
        });
        r.register(cat, "blueprint_tag", c -> {
            String name = safeName(c.args().require("name"));
            File f = blueprint(ed, name);
            ed.async(c, () -> {
                Map<String, Object> root = Nbt.read(Files.readAllBytes(f.toPath()));
                root.put("Tags", tags(c.args().string("tags", "")));
                if (c.args().has("description")) {
                    root.put("Description", c.args().require("description"));
                }
                Files.write(f.toPath(), Nbt.writeGzip("", root));
                return name;
            }, n -> c.reply().ok(Tr.t("blueprint.tags_changed", n), 0));
        });
        TransferModule.register(r, ed);
        r.register(cat, "schematic_export", c -> export(c, ed));
        r.register(cat, "schematic_import", c -> importSchematic(c, ed));
        r.register(cat, "schematic_delete", c -> deleteSchematic(c, ed));
    }

    private static File blueprint(Editor ed, String name) {
        File f = new File(dir(ed), name + ".lbp");
        if (!f.isFile()) {
            throw new IllegalArgumentException(Tr.t("blueprint.blueprint_not_found", name));
        }
        return f;
    }

    private static NbtList tags(String csv) {
        NbtList l = new NbtList(Nbt.STRING);
        for (String t : csv.split(",")) {
            if (!t.isBlank()) {
                l.add(t.trim().toLowerCase(Locale.ROOT));
            }
        }
        return l;
    }

    // --------------------------------------------------------------- .lbp

    private static void save(Ctx c, Editor ed) {
        Clipboard clip = ClipboardModule.clipboard(c.session());
        ActionArgs a = c.args();
        String name = safeName(a.require("name"));
        File f = new File(dir(ed), name + ".lbp");
        if (f.exists() && !a.bool("overwrite", false)) {
            throw new IllegalArgumentException(Tr.t("blueprint.this_name_already_exists_overwrite_true", name));
        }
        String author = c.player().getName();
        writeAsync(c, ed, f, () -> encode(ed, clip, name, author, a),
                Tr.t("blueprint.blueprint_saved", name, Tr.t("command.blocks", clip.nonAirCount())));
    }

    static Map<String, Object> encode(Editor ed, Clipboard clip, String name, String author, ActionArgs a) {
        Box b = clip.sourceBox();
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("Version", 1);
        root.put("Name", name);
        root.put("Author", author);
        root.put("Description", a.string("description", ""));
        root.put("Tags", tags(a.string("tags", "")));
        root.put("Created", System.currentTimeMillis());
        root.put("Size", new int[] { b.sizeX(), b.sizeY(), b.sizeZ() });
        BlockPos anchor = clip.anchor().subtract(b.min());
        root.put("Anchor", new int[] { anchor.x(), anchor.y(), anchor.z() });
        NbtList palette = new NbtList(Nbt.STRING);
        Map<BlockData, Integer> ids = new HashMap<>();
        int[] blocks = new int[clip.volume()];
        NbtList tiles = new NbtList(Nbt.COMPOUND);
        int nonAir = 0;
        for (int i = 0; i < clip.volume(); i++) {
            BlockData d = clip.block(i);
            if (d == null) {
                blocks[i] = 0;
                continue;
            }
            blocks[i] = ids.computeIfAbsent(d, k -> {
                palette.add(ed.codec().encode(k));
                return palette.size();
            });
            nonAir += d.getMaterial().isAir() ? 0 : 1;
            BlockState t = clip.tile(i);
            if (t != null) {
                String snbt = TileNbt.save(t);
                if (snbt != null) {
                    Map<String, Object> te = new LinkedHashMap<>();
                    te.put("Index", i);
                    te.put("Snbt", snbt);
                    tiles.add(te);
                }
            }
        }
        root.put("Palette", palette);
        root.put("Blocks", blocks);
        root.put("BlockCount", nonAir);
        root.put("BlockEntities", tiles);
        NbtList furniture = new NbtList(Nbt.COMPOUND);
        for (FurnitureSnapshot fs : clip.furniture()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("Id", fs.id());
            m.put("Data", fs.data() == null ? new byte[0] : fs.data());
            m.put("Pos", new NbtList(Nbt.DOUBLE, List.of(fs.x(), fs.y(), fs.z())));
            m.put("Rot", new NbtList(Nbt.FLOAT, List.of(fs.yaw(), fs.pitch())));
            furniture.add(m);
        }
        root.put("Furniture", furniture);
        NbtList entities = new NbtList(Nbt.COMPOUND);
        for (Clipboard.EntitySnapshot es : clip.entities()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("Data", es.data());
            m.put("Pos", new NbtList(Nbt.DOUBLE, List.of(es.x(), es.y(), es.z())));
            m.put("Rot", new NbtList(Nbt.FLOAT, List.of(es.yaw(), es.pitch())));
            entities.add(m);
        }
        root.put("Entities", entities);
        return root;
    }

    private static final Set<String> UNSEEN = Set.of("minecraft:air", "minecraft:cave_air", "minecraft:void_air",
            "minecraft:barrier", "minecraft:light", "minecraft:structure_void");

    /**
     * Top-down 16×16 preview as content, not colours: which block each texel shows, and which
     * furniture stands in the open. The mod draws it with the textures of its own resource packs,
     * so CraftEngine content looks like itself. Built from the stored blocks, so it works for
     * blueprints of any age.
     *
     * <ul>
     *   <li>{@code thumb_palette}: state texts, newline separated</li>
     *   <li>{@code thumb_cells}: 256 × two hex digits, 1-based palette index, 00 = empty</li>
     *   <li>{@code thumb_furniture}: {@code id x z} in blocks from the corner, newline separated</li>
     * </ul>
     */
    private static void thumbnail(Map<String, Object> root, Map<String, String> row) {
        if (!(root.get("Size") instanceof int[] size) || !(root.get("Blocks") instanceof int[] blocks)
                || !(root.get("Palette") instanceof List<?> palette)) {
            return;
        }
        boolean[] seen = new boolean[palette.size() + 1];
        for (int i = 0; i < palette.size(); i++) {
            seen[i + 1] = !UNSEEN.contains(String.valueOf(palette.get(i)).replaceAll("\\[.*", ""));
        }
        Map<Integer, Integer> used = new LinkedHashMap<>();
        StringBuilder cells = new StringBuilder(512);
        for (int t = 0; t < 256; t++) {
            int[] cell = ThumbLayout.cell(size[0], size[2], t % 16, t / 16);
            int y = cell == null ? -1 : top(size, blocks, seen, cell[0], cell[1]);
            int id = y < 0 ? 0 : used.computeIfAbsent(blocks[(y * size[2] + cell[1]) * size[0] + cell[0]], k -> used.size() + 1);
            cells.append(String.format("%02x", id > 255 ? 0 : id));
        }
        row.put("thumb_palette", String.join("\n", used.keySet().stream().limit(255).map(i -> String.valueOf(palette.get(i - 1))).toList()));
        row.put("thumb_cells", cells.toString());
        if (root.get("Furniture") instanceof List<?> furniture && root.get("Anchor") instanceof int[] anchor) {
            List<String> out = new ArrayList<>();
            for (Object o : furniture) {
                Map<?, ?> m = (Map<?, ?>) o;
                List<?> pos = (List<?>) m.get("Pos");
                double x = anchor[0] + (Double) pos.get(0), y = anchor[1] + (Double) pos.get(1), z = anchor[2] + (Double) pos.get(2);
                int bx = Math.clamp((int) Math.floor(x), 0, size[0] - 1), bz = Math.clamp((int) Math.floor(z), 0, size[2] - 1);
                if (out.size() < 24 && y >= top(size, blocks, seen, bx, bz)) {
                    out.add(String.format(Locale.ROOT, "%s %.2f %.2f", m.get("Id"), x, z));
                }
            }
            row.put("thumb_furniture", String.join("\n", out));
        }
    }

    /** Height of the highest visible block in a column, or -1. */
    private static int top(int[] size, int[] blocks, boolean[] seen, int x, int z) {
        for (int y = size[1] - 1; y >= 0; y--) {
            int id = blocks[(y * size[2] + z) * size[0] + x];
            if (id > 0 && id < seen.length && seen[id]) {
                return y;
            }
        }
        return -1;
    }

    /** Encodes, compresses and writes off the main thread; clipboards are immutable. */
    private static void writeAsync(Ctx c, Editor ed, File f, java.util.concurrent.Callable<Map<String, Object>> content, String okMessage) {
        ed.async(c, () -> {
            // Whole file or nothing: a crash mid-write must not leave a broken schematic behind.
            java.nio.file.Path tmp = Files.createTempFile(f.getParentFile().toPath(), "save", ".tmp");
            try {
                Files.write(tmp, Nbt.writeGzip("", content.call()));
                Files.move(tmp, f.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            } finally {
                Files.deleteIfExists(tmp);
            }
            return f.getName();
        }, name -> c.reply().ok(okMessage + " → " + name, 0));
    }

    private static Map<String, String> readMeta(File f) {
        Map<String, String> row = new LinkedHashMap<>();
        try {
            Map<String, Object> root = Nbt.read(Files.readAllBytes(f.toPath()));
            row.put("name", String.valueOf(root.getOrDefault("Name", f.getName())));
            row.put("author", String.valueOf(root.getOrDefault("Author", "")));
            row.put("description", String.valueOf(root.getOrDefault("Description", "")));
            Object tags = root.get("Tags");
            row.put("tags", tags instanceof List<?> l ? String.join(",", l.stream().map(String::valueOf).toList()) : "");
            if (root.get("Size") instanceof int[] s) {
                row.put("size", s[0] + "x" + s[1] + "x" + s[2]);
            }
            row.put("blocks", String.valueOf(root.getOrDefault("BlockCount", 0)));
            row.put("created", String.valueOf(root.getOrDefault("Created", 0L)));
            thumbnail(root, row);
        } catch (IOException e) {
            row.put("name", f.getName());
            row.put("error", e.getMessage());
        }
        return row;
    }

    /** Files are read in parallel: each row needs the whole blueprint for its thumbnail. */
    private static void list(Ctx c, Editor ed) {
        String filter = c.args().string("filter", "").toLowerCase(Locale.ROOT);
        String tag = c.args().string("tag", "").toLowerCase(Locale.ROOT);
        boolean onlySchematics = c.args().string("kind", "").equals("schematic");
        File own = dir(ed);
        List<File> dirs = schematicDirs(ed);
        ed.background(c, () -> {
            List<File> files = new ArrayList<>();
            for (File folder : dirs) {
                File[] found = folder.listFiles((x, n) -> isSchematic(n) || (!onlySchematics && folder.equals(own) && n.endsWith(".lbp")));
                if (found != null) {
                    Arrays.sort(found);
                    files.addAll(Arrays.asList(found));
                }
            }
            return files.parallelStream().map(BlueprintModule::row)
                    .filter(r -> filter.isEmpty() || (r.get("name") + " " + r.getOrDefault("description", "")).toLowerCase(Locale.ROOT).contains(filter))
                    .filter(r -> tag.isEmpty() || Arrays.asList(r.getOrDefault("tags", "").split(",")).contains(tag))
                    .toList();
        }, rows -> {
            ed.sync().listing(c.player(), "blueprints", rows);
            String names = String.join(", ", rows.stream().limit(50).map(r -> r.get("name")).toList());
            c.reply().ok(Tr.t("blueprint.blueprints", rows.size(), (c.session().modAccepted() || rows.isEmpty() ? "" : ": " + names)), rows.size());
        });
    }

    private static Map<String, String> row(File f) {
        Map<String, String> row;
        if (f.getName().endsWith(".lbp")) {
            row = readMeta(f);
            row.put("name", f.getName().substring(0, f.getName().length() - 4));
            row.put("format", "lbp");
        } else {
            row = new LinkedHashMap<>();
            row.put("name", f.getName());
            row.put("format", f.getName().substring(f.getName().lastIndexOf('.') + 1));
            row.put("tags", "");
        }
        return row;
    }

    private static void load(Ctx c, Editor ed) {
        String name = safeName(c.args().require("name"));
        readAsync(c, ed, blueprint(ed, name), root -> {
            SchematicIO.checkSize(root);
            return decode(ed, root);
        }, r -> {
            c.session().setClipboard(r.clip());
            ed.sync().clipboard(c.player(), c.session());
            c.reply().ok(Tr.t("blueprint.blueprint_loaded", name, Tr.t("command.blocks", r.clip().nonAirCount()), missing(r.missing())), r.clip().volume());
        });
    }

    /** Reads a blueprint's blocks. Off the main thread. */
    static Clipboard read(Editor ed, String name) {
        try {
            return decode(ed, Nbt.read(Files.readAllBytes(blueprint(ed, safeName(name)).toPath()))).clip();
        } catch (IOException e) {
            throw new IllegalArgumentException(Tr.t("blueprint.blueprint_not_found", name));
        }
    }

    static SchematicIO.Result decode(Editor ed, Map<String, Object> root) {
        int[] size = (int[]) root.get("Size");
        int[] anchor = (int[]) root.get("Anchor");
        List<?> palette = (List<?>) root.get("Palette");
        int[] blocks = (int[]) root.get("Blocks");
        BlockData[] states = new BlockData[palette.size() + 1];
        java.util.Set<String> missing = new java.util.TreeSet<>();
        for (int i = 0; i < palette.size(); i++) {
            String s = String.valueOf(palette.get(i));
            try {
                states[i + 1] = ed.codec().decode(s);
            } catch (IllegalArgumentException e) {
                states[i + 1] = BlockCodec.AIR;
                missing.add(s);
            }
        }
        BlockData[] data = new BlockData[blocks.length];
        for (int i = 0; i < blocks.length; i++) {
            data[i] = blocks[i] <= 0 || blocks[i] >= states.length ? null : states[blocks[i]];
        }
        Map<Integer, BlockState> tiles = new HashMap<>();
        if (root.get("BlockEntities") instanceof List<?> l) {
            for (Object o : l) {
                Map<?, ?> te = (Map<?, ?>) o;
                int idx = (Integer) te.get("Index");
                if (idx >= 0 && idx < data.length && data[idx] != null) {
                    BlockState st = data[idx].createBlockState();
                    if (TileNbt.load(st, String.valueOf(te.get("Snbt")))) {
                        tiles.put(idx, st);
                    }
                }
            }
        }
        List<FurnitureSnapshot> furniture = new ArrayList<>();
        if (root.get("Furniture") instanceof List<?> l) {
            for (Object o : l) {
                Map<?, ?> m = (Map<?, ?>) o;
                List<?> pos = (List<?>) m.get("Pos");
                List<?> rot = (List<?>) m.get("Rot");
                furniture.add(new FurnitureSnapshot(String.valueOf(m.get("Id")), (byte[]) m.get("Data"),
                        (Double) pos.get(0), (Double) pos.get(1), (Double) pos.get(2), (Float) rot.get(0), (Float) rot.get(1)));
            }
        }
        List<Clipboard.EntitySnapshot> entities = new ArrayList<>();
        if (root.get("Entities") instanceof List<?> l) {
            for (Object o : l) {
                Map<?, ?> m = (Map<?, ?>) o;
                List<?> pos = (List<?>) m.get("Pos");
                List<?> rot = (List<?>) m.get("Rot");
                entities.add(new Clipboard.EntitySnapshot((byte[]) m.get("Data"), (Double) pos.get(0), (Double) pos.get(1),
                        (Double) pos.get(2), (Float) rot.get(0), (Float) rot.get(1)));
            }
        }
        Box b = new Box(BlockPos.ZERO, new BlockPos(size[0] - 1, size[1] - 1, size[2] - 1));
        Clipboard clip = new Clipboard(b, new BlockPos(anchor[0], anchor[1], anchor[2]), data, tiles, furniture, entities);
        return new SchematicIO.Result(clip, missing);
    }

    /** Reads and decodes off the main thread, then hands the result over on it. */
    private static <T> void readAsync(Ctx c, Editor ed, File f, java.util.function.Function<Map<String, Object>, T> decode,
                                      java.util.function.Consumer<T> onMain) {
        ed.async(c, () -> decode.apply(Nbt.read(Files.readAllBytes(f.toPath()))), onMain);
    }

    // ---------------------------------------------------------- schematics

    /** Own folder first, then WorldEdit's, so existing schematics load without copying them. */
    private static List<File> schematicDirs(Editor ed) {
        File plugins = ed.plugin().getDataFolder().getParentFile();
        List<File> out = new ArrayList<>(List.of(dir(ed)));
        for (String we : List.of("WorldEdit", "FastAsyncWorldEdit")) {
            File d = new File(plugins, we + "/schematics");
            if (d.isDirectory()) {
                out.add(d);
            }
        }
        return out;
    }

    private static boolean isSchematic(String name) {
        String n = name.toLowerCase(Locale.ROOT);
        return n.endsWith(".schem") || n.endsWith(".nbt") || n.endsWith(".schematic") || n.endsWith(".litematic") || n.endsWith(".bp");
    }

    private static File findSchematic(List<File> dirs, String raw) {
        String name = raw.trim().replaceAll("[^\\p{L}\\p{N}_\\-() .]", "");
        if (name.contains("..") || name.isEmpty()) {
            throw new IllegalArgumentException(Tr.t("blueprint.invalid_file_name"));
        }
        for (File d : dirs) {
            for (String ext : List.of("", ".schem", ".nbt", ".schematic", ".litematic", ".bp")) {
                File f = new File(d, name + ext);
                if (f.isFile() && isSchematic(f.getName())) {
                    return f;
                }
            }
        }
        throw new IllegalArgumentException(Tr.t("blueprint.file_not_found", name));
    }

    /** {@code format=schem} (Sponge v3, WorldEdit) or {@code format=nbt} (vanilla structure). */
    private static void export(Ctx c, Editor ed) {
        Clipboard clip = ClipboardModule.clipboard(c.session());
        String name = safeName(c.args().require("name"));
        String author = c.player().getName();
        boolean structure = c.args().string("format", "schem").equalsIgnoreCase("nbt");
        File f = new File(dir(ed), name + (structure ? ".nbt" : ".schem"));
        if (f.exists() && !c.args().bool("overwrite", false)) {
            throw new IllegalArgumentException(Tr.t("blueprint.this_name_already_exists_overwrite_true", name));
        }
        Box b = clip.sourceBox();
        boolean tooBig = structure && (b.sizeX() > 48 || b.sizeY() > 48 || b.sizeZ() > 48);
        SchematicIO io = new SchematicIO(ed.codec());
        writeAsync(c, ed, f, () -> structure ? io.toStructure(clip, author) : io.toSponge(clip, name, author),
                Tr.t("blueprint.schematic_saved_blocks_furniture_entities", clip.nonAirCount(), clip.furniture().size(), clip.entities().size()) + (tooBig ? Tr.t("blueprint.structure_blocks_only_load_up_to") : ""));
    }

    private static void importSchematic(Ctx c, Editor ed) {
        File file = findSchematic(schematicDirs(ed), c.args().require("name"));
        ed.async(c, () -> {
            Map<String, Object> root = readSchematic(file);
            SchematicIO.checkSize(root);
            return new SchematicIO(ed.codec()).read(root);
        }, r -> {
            Clipboard clip = r.clip();
            c.session().setClipboard(clip);
            ed.sync().clipboard(c.player(), c.session());
            c.reply().ok(Tr.t("blueprint.schematic_loaded_blocks_furniture_entities", file.getName(), clip.nonAirCount(), clip.furniture().size(), clip.entities().size()) + missing(r.missing()), clip.volume());
        });
    }

    /** Litematica ({@code .litematic}) and Axiom ({@code .bp}) files come back as a Sponge schematic. */
    private static Map<String, Object> readSchematic(File f) throws IOException {
        return ForeignSchematics.read(Files.readAllBytes(f.toPath()), DataFix.current());
    }

    static String missing(java.util.Collection<String> missing) {
        return missing.isEmpty() ? "" : Tr.t("blueprint.unknown_block_types_replaced_with_air", missing.size(), String.join(", ", missing.stream().limit(5).toList()));
    }

    private static void deleteSchematic(Ctx c, Editor ed) {
        File f = findSchematic(List.of(dir(ed)), c.args().require("name"));
        boolean admin = c.player().hasPermission("linkbuilder.blueprint.admin");
        String player = c.player().getName();
        ed.async(c, () -> {
            if (!admin) {
                Map<String, Object> root = readSchematic(f);
                Object meta = root.get("Schematic") instanceof Map<?, ?> s ? s.get("Metadata") : null;
                Object author = meta instanceof Map<?, ?> m ? m.get("Author") : root.get("author");
                if (!player.equals(author)) {
                    throw new IllegalArgumentException(Tr.t("blueprint.you_cannot_delete_another_builders_blueprint"));
                }
            }
            Files.delete(f.toPath());
            return f.getName();
        }, name -> c.reply().ok(Tr.t("blueprint.schematic_deleted", name), 0));
    }
}
