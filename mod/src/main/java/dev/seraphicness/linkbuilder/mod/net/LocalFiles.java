package dev.seraphicness.linkbuilder.mod.net;

import dev.seraphicness.linkbuilder.common.action.ActionArgs;
import dev.seraphicness.linkbuilder.mod.Lang;
import dev.seraphicness.linkbuilder.mod.LinkBuilderClient;
import dev.seraphicness.linkbuilder.mod.input.BuilderInput;
import dev.seraphicness.linkbuilder.mod.state.ClientState;
import net.minecraft.client.Minecraft;
import org.lwjgl.sdl.SDLDialog;
import org.lwjgl.sdl.SDL_DialogFileCallback;
import org.lwjgl.sdl.SDL_DialogFileFilter;
import org.lwjgl.system.MemoryUtil;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** Files on the player's own computer: the system's file window, and the clipboard's way to and from the server. */
public final class LocalFiles {

    /** Bytes per packet: base64 makes 4 characters of 3, and the server takes 32,767 bytes. */
    private static final int PART = 21_000;
    private static final int MAX_FILE = 16 << 20;

    private static ByteArrayOutputStream incoming;
    private static int nextPart;
    private static Path saveTo;
    private static Runnable afterSave;

    private LocalFiles() {
    }

    public static void open(String kind, String extensions, Consumer<Path> then) {
        ask(false, kind, extensions, then);
    }

    /** @param then runs on the client thread, only if a file was chosen */
    private static void ask(boolean save, String kind, String extensions, Consumer<Path> then) {
        Minecraft mc = Minecraft.getInstance();
        // All of this has to live until the window is closed, which is long after this method.
        SDL_DialogFileFilter.Buffer filter = SDL_DialogFileFilter.calloc(1);
        ByteBuffer name = MemoryUtil.memUTF8(kind), pattern = MemoryUtil.memUTF8(extensions);
        filter.get(0).name(name).pattern(pattern);
        SDL_DialogFileCallback[] self = new SDL_DialogFileCallback[1];
        self[0] = SDL_DialogFileCallback.create((user, files, which) -> {
            long first = files == 0 ? 0 : MemoryUtil.memGetAddress(files);
            String chosen = first == 0 ? null : MemoryUtil.memUTF8(first);
            boolean failed = files == 0;
            mc.execute(() -> {
                self[0].free();
                filter.free();
                MemoryUtil.memFree(name);
                MemoryUtil.memFree(pattern);
                if (failed) {
                    ClientState.get().notify(Lang.t("files.no_window"));
                } else if (chosen != null) {
                    then.accept(Path.of(chosen));
                }
            });
        });
        long window = mc.getWindow().handle();
        if (save) {
            SDLDialog.SDL_ShowSaveFileDialog(self[0], 0, window, filter, (CharSequence) null);
        } else {
            SDLDialog.SDL_ShowOpenFileDialog(self[0], 0, window, filter, (CharSequence) null, false);
        }
    }

    // ------------------------------------------------------------ clipboard → server

    /** Every kind of file the server can read into the clipboard. */
    public static final String SCHEMATICS = "schem;schematic;nbt;lbp;litematic;bp";

    public static void chooseSchematic() {
        open(Lang.t("files.schematics"), SCHEMATICS, LocalFiles::upload);
    }

    /** A folder of this computer. */
    public static void chooseFolder(Consumer<Path> then) {
        Minecraft mc = Minecraft.getInstance();
        SDL_DialogFileCallback[] self = new SDL_DialogFileCallback[1];
        self[0] = SDL_DialogFileCallback.create((user, files, which) -> {
            long first = files == 0 ? 0 : MemoryUtil.memGetAddress(files);
            String chosen = first == 0 ? null : MemoryUtil.memUTF8(first);
            boolean failed = files == 0;
            mc.execute(() -> {
                self[0].free();
                if (failed) {
                    ClientState.get().notify(Lang.t("files.no_window"));
                } else if (chosen != null) {
                    then.accept(Path.of(chosen));
                }
            });
        });
        SDLDialog.SDL_ShowOpenFolderDialog(self[0], 0, mc.getWindow().handle(), (CharSequence) null, false);
    }

    /** Whether the server can read the file into the clipboard. */
    public static boolean isSchematic(Path p) {
        String n = p.getFileName().toString().toLowerCase(java.util.Locale.ROOT);
        int dot = n.lastIndexOf('.');
        return dot > 0 && java.util.Arrays.asList(SCHEMATICS.split(";")).contains(n.substring(dot + 1));
    }

    /** Into the clipboard, then {@code then} once the server has read it. */
    public static void uploadThen(Path file, Runnable then) {
        int id = upload(file, false, null);
        if (id >= 0) {
            ClientState.get().afterSuccess.put(id, then);
        }
    }

    /** Loads the file into the server's clipboard; its blocks then float in front of the player. */
    public static void upload(Path file) {
        upload(file, true, null);
    }

    /**
     * @param place whether the blocks then float to be placed, or only go into the clipboard
     * @param at    where they float, {@code null} = in front of the player
     */
    public static int upload(Path file, boolean place, dev.seraphicness.linkbuilder.common.math.BlockPos at) {
        ClientState s = ClientState.get();
        byte[] data;
        try {
            if (Files.size(file) > MAX_FILE) {
                s.notify(Lang.t("files.too_large", MAX_FILE >> 20));
                return -1;
            }
            data = Files.readAllBytes(file);
        } catch (IOException e) {
            s.notify(Lang.t("files.cannot_read", file.getFileName()));
            return -1;
        }
        int parts = Math.max(1, (data.length + PART - 1) / PART), id = -1;
        for (int i = 0; i < parts; i++) {
            byte[] part = java.util.Arrays.copyOfRange(data, i * PART, Math.min(data.length, (i + 1) * PART));
            id = s.action("clip_upload", ActionArgs.create().put("name", file.getFileName().toString()).put("part", i).put("parts", parts)
                    .put("data", Base64.getEncoder().encodeToString(part)));
            if (id < 0) {
                return -1;
            }
        }
        if (place) {
            s.placeAfter = id;
            s.placeAt = at != null ? at : BuilderInput.front();
        }
        return id;
    }

    /** Asks the server for the clipboard or the selection as a file and writes it to {@code to}; {@code done} runs after. */
    public static void download(Path to, String format, boolean selection, Runnable done) {
        saveTo = to;
        afterSave = done;
        String name = to.getFileName().toString().replaceFirst("\\.[^.]+$", "");
        ActionArgs a = ActionArgs.create().put("format", format).put("name", name);
        ClientState.get().action("clip_download", selection ? a.put("source", "selection") : a);
    }

    // ------------------------------------------------------------ clipboard ← server

    /** @param format schem, nbt, lbp or csv */
    public static void save(String format, boolean selection) {
        ask(true, format.toUpperCase(java.util.Locale.ROOT), format, p -> {
            afterSave = null;
            saveTo = p.getFileName().toString().toLowerCase(java.util.Locale.ROOT).endsWith("." + format) ? p : p.resolveSibling(p.getFileName() + "." + format);
            String name = saveTo.getFileName().toString();
            ActionArgs a = ActionArgs.create().put("format", format).put("name", name.substring(0, name.length() - format.length() - 1));
            ClientState.get().action("clip_download", selection ? a.put("source", "selection") : a);
        });
    }

    /** One part of the file asked for with {@link #save}. Parts nobody asked for are dropped. */
    public static void receive(List<Map<String, String>> rows) {
        if (rows.isEmpty() || saveTo == null) {
            return;
        }
        Map<String, String> r = rows.getFirst();
        int part = Integer.parseInt(r.get("part")), parts = Integer.parseInt(r.get("parts"));
        if (part == 0) {
            incoming = new ByteArrayOutputStream();
            nextPart = 0;
        }
        if (incoming == null || part != nextPart++) {
            incoming = null;
            return;
        }
        // Every part but the last has a length that base64 can end on.
        incoming.writeBytes(Base64.getDecoder().decode(r.get("data")));
        if (part == parts - 1) {
            Path to = saveTo;
            try {
                Files.createDirectories(to.getParent());
                Files.write(to, incoming.toByteArray());
                ClientState.get().notify(Lang.t("files.saved", to.getFileName()));
                if (afterSave != null) {
                    afterSave.run();
                }
            } catch (IOException e) {
                LinkBuilderClient.LOGGER.warn("Could not write {}", to, e);
                ClientState.get().notify(Lang.t("files.cannot_write", to.getFileName()));
            }
            incoming = null;
            saveTo = null;
            afterSave = null;
        }
    }

    /** Writes the server's clipboard into the folder of the mod. */
    public static void saveOwn(String name) {
        if (!name.isBlank()) {
            afterSave = null;
            saveTo = own().resolve(name.replaceAll("[^\\p{L}\\p{N} ._-]", "_") + ".lbp");
            ClientState.get().action("clip_download", ActionArgs.create().put("format", "lbp").put("name", name));
        }
    }

    public static Path own() {
        Path d = dev.seraphicness.linkbuilder.mod.state.Prefs.dir().resolve("blueprints");
        try {
            Files.createDirectories(d);
        } catch (IOException e) {
            LinkBuilderClient.LOGGER.warn("Could not create {}", d, e);
        }
        return d;
    }

    private static List<Path> files = List.of();
    private static long listed;

    /** Blueprints and schematics in the folder of the mod. */
    public static List<Path> ownFiles() {
        if (System.currentTimeMillis() - listed > 2000) {
            listed = System.currentTimeMillis();
            try (var all = Files.list(own())) {
                files = all.filter(p -> p.toString().matches("(?i).*\\.(lbp|schem|schematic|nbt)")).sorted().toList();
            } catch (IOException e) {
                files = List.of();
            }
        }
        return files;
    }

    // ------------------------------------------------------------------ own fonts

    private static String fontPath, drawnFor;
    private static java.awt.Font font;
    private static String[] drawn;

    /** Draws the text here if the font is a file of this computer: the server does not have it. */
    public static void drawText(ClientState s, ActionArgs a) {
        String path = dev.seraphicness.linkbuilder.mod.state.Options.raw("text.file", "");
        if (path.isEmpty() || s.text.isBlank()) {
            return;
        }
        if (!path.equals(fontPath)) {
            fontPath = path;
            drawnFor = null;
            try {
                font = java.awt.Font.createFont(java.awt.Font.TRUETYPE_FONT, new java.io.File(path));
            } catch (java.awt.FontFormatException | IOException | RuntimeException e) {
                font = null;
                s.notify(Lang.t("files.cannot_read", Path.of(path).getFileName()));
            }
        }
        if (font == null) {
            return;
        }
        boolean full = Boolean.parseBoolean(dev.seraphicness.linkbuilder.mod.state.Options.raw("text.full_blocks", "true"));
        String key = s.text + "\n" + s.textSize + s.textBold + full;
        if (!key.equals(drawnFor)) {
            drawnFor = key;
            drawn = draw(s.text, font.deriveFont(s.textBold ? java.awt.Font.BOLD : java.awt.Font.PLAIN, (float) s.textSize * (full ? 1 : 2)));
        }
        if (drawn != null) {
            a.put("picture", drawn[0]).put("picture_w", drawn[1]).put("picture_h", drawn[2]);
        }
    }

    private static String[] draw(String text, java.awt.Font f) {
        var b = f.getStringBounds(text, new java.awt.font.FontRenderContext(null, false, false));
        int w = Math.max(1, (int) Math.ceil(b.getWidth())), h = Math.max(1, (int) Math.ceil(b.getHeight()));
        if ((long) w * h > 4_000_000) {
            return null;
        }
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_BYTE_GRAY);
        var g = img.createGraphics();
        g.setRenderingHint(java.awt.RenderingHints.KEY_TEXT_ANTIALIASING, java.awt.RenderingHints.VALUE_TEXT_ANTIALIAS_OFF);
        g.setFont(f);
        g.drawString(text, (float) -b.getX(), (float) -b.getY());
        g.dispose();
        byte[] bits = new byte[(w * h + 7) / 8];
        for (int i = 0; i < w * h; i++) {
            if (img.getRaster().getSample(i % w, i / w, 0) > 127) {
                bits[i >> 3] |= (byte) (1 << (i & 7));
            }
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (var z = new java.util.zip.DeflaterOutputStream(out)) {
            z.write(bits);
        } catch (IOException e) {
            return null;
        }
        return new String[] { Base64.getEncoder().encodeToString(out.toByteArray()), Integer.toString(w), Integer.toString(h) };
    }

    // ------------------------------------------------------------------- pictures

    /** Sends a picture to the server's image folder, for projecting it onto blocks. */
    public static void uploadImage(Path file) {
        ClientState s = ClientState.get();
        byte[] data;
        try {
            if (Files.size(file) > MAX_FILE) {
                s.notify(Lang.t("files.too_large", MAX_FILE >> 20));
                return;
            }
            data = Files.readAllBytes(file);
        } catch (IOException e) {
            s.notify(Lang.t("files.cannot_read", file.getFileName()));
            return;
        }
        int parts = Math.max(1, (data.length + PART - 1) / PART);
        for (int i = 0; i < parts; i++) {
            byte[] part = java.util.Arrays.copyOfRange(data, i * PART, Math.min(data.length, (i + 1) * PART));
            if (s.action("image_upload", ActionArgs.create().put("name", file.getFileName().toString()).put("part", i).put("parts", parts)
                    .put("data", Base64.getEncoder().encodeToString(part))) < 0) {
                return;
            }
        }
    }

    public static void chooseImage(Consumer<Path> then) {
        open(Lang.t("ui.image"), "png;jpg;jpeg", then);
    }

    /** Copies a picture next to the others and gives its name there. */
    public static void choosePicture(Consumer<String> then) {
        open(Lang.t("ui.image"), "png;jpg;jpeg;bmp;gif", p -> {
            try {
                Path to = dev.seraphicness.linkbuilder.mod.state.Prefs.dir().resolve("images").resolve(p.getFileName().toString());
                if (!Files.exists(to) || !Files.isSameFile(p, to)) {
                    Files.copy(p, to, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                }
                then.accept(to.getFileName().toString());
            } catch (IOException e) {
                ClientState.get().notify(Lang.t("files.cannot_read", p.getFileName()));
            }
        });
    }

    /** A picture as the shape of the elevation brush: 33×33 grey values. */
    public static void chooseHeights(Consumer<String> then) {
        open(Lang.t("ui.image"), "png;jpg;jpeg;bmp;gif", p -> {
            try {
                BufferedImage img = ImageIO.read(p.toFile());
                if (img == null) {
                    throw new IOException("not a picture");
                }
                int n = 33;
                byte[] out = new byte[n * n];
                for (int i = 0; i < n * n; i++) {
                    // The average of the part of the picture this value stands for.
                    int x0 = i % n * img.getWidth() / n, y0 = i / n * img.getHeight() / n;
                    int x1 = Math.max(x0 + 1, (i % n + 1) * img.getWidth() / n), y1 = Math.max(y0 + 1, (i / n + 1) * img.getHeight() / n);
                    double sum = 0;
                    for (int y = y0; y < y1; y++) {
                        for (int x = x0; x < x1; x++) {
                            int c = img.getRGB(x, y);
                            sum += (0.299 * (c >> 16 & 255) + 0.587 * (c >> 8 & 255) + 0.114 * (c & 255)) * (c >>> 24) / 255;
                        }
                    }
                    out[i] = (byte) Math.round(sum / ((x1 - x0) * (y1 - y0)));
                }
                then.accept(Base64.getEncoder().encodeToString(out));
            } catch (IOException e) {
                ClientState.get().notify(Lang.t("files.cannot_read", p.getFileName()));
            }
        });
    }
}
