package dev.seraphicness.linkbuilder.mod.render;

import dev.seraphicness.linkbuilder.mod.LinkBuilderClient;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Pictures of annotations. Their addresses come from other players, so they are only loaded with the player's consent:
 * whoever runs the web server sees the address of everyone who loads from it.
 */
final class WebImages {

    private static final int MAX_BYTES = 8 << 20, MAX_SIDE = 8192;
    /** Pink and black: nothing to show. */
    private static final int[][] MISSING = { { 0xFFF800F8, 0xFF000000 }, { 0xFF000000, 0xFFF800F8 } };

    private static final Map<String, CompletableFuture<int[][]>> LOADED = new ConcurrentHashMap<>();
    private static HttpClient client;

    private WebImages() {
    }

    /** @param allowed whether it may be loaded now if it is not here yet */
    static int[][] get(String url, boolean allowed) {
        CompletableFuture<int[][]> f = LOADED.get(url);
        if (f == null && allowed) {
            if (LOADED.size() > 64) {
                LOADED.clear();
            }
            f = LOADED.computeIfAbsent(url, u -> CompletableFuture.supplyAsync(() -> load(u)));
        }
        return f == null ? MISSING : f.getNow(MISSING);
    }

    private static int[][] load(String url) {
        try {
            if (client == null) {
                client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).connectTimeout(Duration.ofSeconds(10)).build();
            }
            HttpResponse<InputStream> r = client.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(20)).build(), HttpResponse.BodyHandlers.ofInputStream());
            byte[] data;
            try (InputStream in = r.body()) {
                data = in.readNBytes(MAX_BYTES + 1);
            }
            if (r.statusCode() != 200 || data.length > MAX_BYTES) {
                return MISSING;
            }
            try (var in = ImageIO.createImageInputStream(new ByteArrayInputStream(data))) {
                var readers = ImageIO.getImageReaders(in);
                if (!readers.hasNext()) {
                    return MISSING;
                }
                var reader = readers.next();
                try {
                    reader.setInput(in);
                    // Small files can claim to be huge.
                    if (reader.getWidth(0) > MAX_SIDE || reader.getHeight(0) > MAX_SIDE) {
                        return MISSING;
                    }
                    BufferedImage img = reader.read(0);
                    return ReferenceImage.cells(img);
                } finally {
                    reader.dispose();
                }
            }
        } catch (IOException | RuntimeException | LinkageError e) {
            LinkBuilderClient.LOGGER.info("Could not load the picture of an annotation: {}", e.toString());
            return MISSING;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return MISSING;
        }
    }
}
