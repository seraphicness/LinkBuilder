package dev.seraphicness.linkbuilder.paper.modules;

import dev.seraphicness.linkbuilder.common.action.ActionArgs;
import dev.seraphicness.linkbuilder.common.i18n.Tr;
import dev.seraphicness.linkbuilder.common.math.BlockPos;
import dev.seraphicness.linkbuilder.common.nbt.ForeignSchematics;
import dev.seraphicness.linkbuilder.common.nbt.Nbt;
import dev.seraphicness.linkbuilder.paper.clipboard.Clipboard;
import dev.seraphicness.linkbuilder.paper.clipboard.SchematicIO;
import dev.seraphicness.linkbuilder.paper.ops.ActionRegistry;
import dev.seraphicness.linkbuilder.paper.ops.Ctx;
import dev.seraphicness.linkbuilder.paper.ops.Editor;
import dev.seraphicness.linkbuilder.paper.world.DataFix;
import org.bukkit.block.data.BlockData;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/** Schematics, structures and blueprints between the clipboard and files on the player's own computer. Nothing is stored here. */
public final class TransferModule {

    /** Base64 characters of one answer: room for the packet's other fields. */
    private static final int PART = 900_000;
    private static final int MAX_FILE = 16 << 20;

    private static final class Upload {
        private final ByteArrayOutputStream data = new ByteArrayOutputStream();
        private int next;
    }

    /** Main thread only. */
    private static final Map<UUID, Upload> UPLOADS = new HashMap<>();

    private TransferModule() {
    }

    public static void forget(UUID player) {
        UPLOADS.remove(player);
    }

    public static void register(ActionRegistry r, Editor ed) {
        r.register("blueprint", "clip_upload", c -> upload(c, ed));
        r.register("blueprint", "clip_download", c -> download(c, ed));
    }

    /** {@code data} is part {@code part} of {@code parts}; the last one fills the clipboard. */
    private static void upload(Ctx c, Editor ed) {
        ActionArgs a = c.args();
        UUID id = c.player().getUniqueId();
        int part = a.integer("part", 0), parts = a.integer("parts", 1);
        Upload u = part == 0 ? new Upload() : UPLOADS.get(id);
        if (u == null || u.next != part) {
            UPLOADS.remove(id);
            throw new IllegalArgumentException(Tr.t("blueprint.upload_incomplete"));
        }
        UPLOADS.put(id, u);
        u.data.writeBytes(Base64.getDecoder().decode(a.require("data")));
        u.next++;
        if (u.data.size() > MAX_FILE) {
            UPLOADS.remove(id);
            throw new IllegalArgumentException(Tr.t("blueprint.file_too_large", MAX_FILE >> 20));
        }
        if (u.next < parts) {
            c.reply().result(true, "", 0);
            return;
        }
        UPLOADS.remove(id);
        byte[] bytes = u.data.toByteArray();
        ed.async(c, () -> {
            // Litematica and Axiom files arrive converted to a Sponge schematic.
            Map<String, Object> root = ForeignSchematics.read(bytes, DataFix.current());
            SchematicIO.checkSize(root);
            return root.containsKey("Anchor") ? BlueprintModule.decode(ed, root) : new SchematicIO(ed.codec()).read(root);
        }, res -> {
            Clipboard clip = res.clip();
            c.session().setClipboard(clip);
            ed.sync().clipboard(c.player(), c.session());
            c.reply().ok(Tr.t("blueprint.schematic_loaded_blocks_furniture_entities", a.string("name", ""), clip.nonAirCount(), clip.furniture().size(), clip.entities().size())
                    + BlueprintModule.missing(res.missing()), clip.volume());
        });
    }

    /** {@code format}: schem, nbt, lbp or csv. {@code source=selection} reads the selection instead of the clipboard. */
    private static void download(Ctx c, Editor ed) {
        ActionArgs a = c.args();
        if (a.string("source", "").equals("selection")) {
            var reg = ed.selection(c.session());
            ed.checkVolume(c.player(), reg.bounds().volume());
            ed.read(c, reg.bounds(), reg.bounds().min(), true, false, (wc, clip) -> {
                try {
                    byte[] out = encode(wc, ed, clip, reg);
                    ed.main(() -> send(c, ed, out));
                } catch (java.io.IOException e) {
                    throw new java.io.UncheckedIOException(e);
                }
            });
        } else {
            Clipboard clip = ClipboardModule.clipboard(c.session());
            ed.async(c, () -> encode(c, ed, clip, null), out -> send(c, ed, out));
        }
    }

    private static byte[] encode(Ctx c, Editor ed, Clipboard clip, dev.seraphicness.linkbuilder.paper.session.Region only) throws java.io.IOException {
        ActionArgs a = c.args();
        String name = a.string("name", "clipboard"), author = c.player().getName();
        SchematicIO io = new SchematicIO(ed.codec());
        return switch (a.string("format", "schem").toLowerCase(Locale.ROOT)) {
            case "nbt" -> Nbt.writeGzip("", io.toStructure(clip, author));
            case "lbp" -> Nbt.writeGzip("", BlueprintModule.encode(ed, clip, name, author, a));
            case "csv" -> {
                StringBuilder sb = new StringBuilder("x,y,z,block\n");
                BlockPos min = clip.sourceBox().min();
                for (int i = 0; i < clip.volume(); i++) {
                    BlockData d = clip.block(i);
                    BlockPos p = clip.relative(i).offset(clip.anchor());
                    if (d == null || d.getMaterial().isAir() || only != null && !only.contains(p.x(), p.y(), p.z())) {
                        continue;
                    }
                    BlockPos q = only != null ? p : p.subtract(min);
                    sb.append(q.x()).append(',').append(q.y()).append(',').append(q.z()).append(",\"").append(ed.codec().encode(d)).append("\"\n");
                }
                yield sb.toString().getBytes(StandardCharsets.UTF_8);
            }
            default -> Nbt.writeGzip("", io.toSponge(clip, name, author));
        };
    }

    private static void send(Ctx c, Editor ed, byte[] data) {
        if (data.length > MAX_FILE) {
            throw new IllegalArgumentException(Tr.t("blueprint.file_too_large", MAX_FILE >> 20));
        }
        String text = Base64.getEncoder().encodeToString(data);
        int parts = Math.max(1, (text.length() + PART - 1) / PART);
        for (int i = 0; i < parts; i++) {
            ed.sync().listing(c.player(), "download", List.of(Map.of("name", c.args().string("name", "clipboard"), "format", c.args().string("format", "schem"),
                    "part", Integer.toString(i), "parts", Integer.toString(parts), "data", text.substring(i * PART, Math.min(text.length(), (i + 1) * PART)))));
        }
        c.reply().result(true, "", data.length);
    }
}
