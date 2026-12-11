package dev.seraphicness.linkbuilder.mod.render;

import dev.seraphicness.linkbuilder.mod.Lang;
import dev.seraphicness.linkbuilder.mod.state.ClientState;
import dev.seraphicness.linkbuilder.mod.state.Prefs;
import net.minecraft.gizmos.GizmoStyle;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.world.phys.Vec3;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * A reference image from {@code config/linkbuilder/images/} floating in the world as a grid
 * of translucent quads (downsampled to at most 64 cells on the long side).
 */
public final class ReferenceImage {

    private static final int MAX_CELLS = 64;

    private static String loadedName;
    private static int[][] pixels; // [row][col] ARGB

    private ReferenceImage() {
    }

    /** The picture as it is shown in the panel; {@code null} = none. */
    public static int[][] current() {
        return pixels;
    }

    static void draw(ClientState s) {
        if (!s.refVisible || s.refImage.isBlank() || !s.builderMode && !s.refInGame) {
            return;
        }
        prepare(s);
        if (pixels == null) {
            return;
        }
        draw(pixels, new Vec3(s.refX, s.refY, s.refZ), s.refWidth, s.refYaw, s.refVertical, s.refOpacity);
    }

    public static void prepare(ClientState s) {
        if (!(s.refImage + s.refSmooth).equals(loadedName)) {
            loadedName = s.refImage + s.refSmooth;
            pixels = null;
            if (!s.refImage.isBlank()) {
                load(s.refImage, s.refSmooth);
            }
        }
    }

    /** @param origin lower left corner */
    static void draw(int[][] pixels, Vec3 origin, double width, double degrees, boolean vertical, double opacity) {
        int rows = pixels.length, cols = pixels[0].length;
        double cell = width / cols, yaw = Math.toRadians(degrees);
        // Right vector (along the image's width) and up/forward vector.
        Vec3 right = new Vec3(-Math.cos(yaw), 0, -Math.sin(yaw)).scale(cell);
        Vec3 up = vertical ? new Vec3(0, cell, 0) : new Vec3(-Math.sin(yaw), 0, Math.cos(yaw)).scale(cell);
        int alpha = (int) (Math.clamp(opacity, 0.05, 1) * 255);
        for (int r = 0; r < rows; r++) {
            for (int c = 0; c < cols; c++) {
                int argb = pixels[r][c];
                if ((argb >>> 24) < 16) {
                    continue;
                }
                Vec3 a = origin.add(right.scale(c)).add(up.scale(rows - 1 - r));
                Vec3 b = a.add(right), d = a.add(up), e = b.add(up);
                Gizmos.rect(a, b, e, d, GizmoStyle.fill((alpha << 24) | (argb & 0xFFFFFF)));
            }
        }
    }

    static int[][] cells(BufferedImage img) {
        return cells(img, false);
    }

    /** At most {@link #MAX_CELLS} cells on the long side. @param smooth each cell is the average of its part of the picture */
    private static int[][] cells(BufferedImage img, boolean smooth) {
        double scale = Math.min(1.0, MAX_CELLS / (double) Math.max(img.getWidth(), img.getHeight()));
        int cols = Math.max(1, (int) Math.round(img.getWidth() * scale)), rows = Math.max(1, (int) Math.round(img.getHeight() * scale));
        int[][] px = new int[rows][cols];
        for (int r = 0; r < rows; r++) {
            for (int c = 0; c < cols; c++) {
                px[r][c] = smooth ? average(img, c / (double) cols, r / (double) rows, (c + 1) / (double) cols, (r + 1) / (double) rows) : img.getRGB(Math.min(img.getWidth() - 1, (int) (c / scale)), Math.min(img.getHeight() - 1, (int) (r / scale)));
            }
        }
        return px;
    }

    private static int average(BufferedImage img, double u0, double v0, double u1, double v1) {
        int x0 = (int) (u0 * img.getWidth()), y0 = (int) (v0 * img.getHeight());
        int x1 = Math.max(x0 + 1, (int) (u1 * img.getWidth())), y1 = Math.max(y0 + 1, (int) (v1 * img.getHeight()));
        long a = 0, r = 0, g = 0, b = 0;
        for (int y = y0; y < y1; y++) {
            for (int x = x0; x < x1; x++) {
                int c = img.getRGB(x, y), w = c >>> 24;
                a += w;
                r += (long) (c >> 16 & 255) * w;
                g += (long) (c >> 8 & 255) * w;
                b += (long) (c & 255) * w;
            }
        }
        return a == 0 ? 0 : (int) (a / ((long) (x1 - x0) * (y1 - y0))) << 24 | (int) (r / a) << 16 | (int) (g / a) << 8 | (int) (b / a);
    }

    private static void load(String name, boolean smooth) {
        try {
            Path p = Prefs.dir().resolve("images").resolve(name.replaceAll("[\\\\/]", ""));
            if (!Files.exists(p)) {
                String error = Lang.t("image.image_not_found", p);
                ClientState.get().notify(error);
                return;
            }
            BufferedImage img = ImageIO.read(p.toFile());
            if (img == null) {
                String error = Lang.t("image.cannot_read_the_image", name);
                ClientState.get().notify(error);
                return;
            }
            pixels = cells(img, smooth);
        } catch (Exception | LinkageError e) {
            String error = Lang.t("image.loading_the_reference_image_failed", e.getMessage());
            ClientState.get().notify(error);
        }
    }
}
