package com.shutterbug.gallery;

import com.mojang.blaze3d.platform.NativeImage;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.LinkedBlockingDeque;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * Thumbnails are decoded and scaled on background threads, cached on disk (so the second
 * time you open the gallery it is instant) and uploaded to the GPU on the main thread.
 *
 * All public methods except the background tasks must be called from the main thread.
 */
public final class ThumbnailCache {
    public static final int MAX_W = 384;
    public static final int MAX_H = 216;
    private static final int MAX_TEXTURES = 220;

    public enum Status { LOADING, READY, FAILED }

    public static final class Thumb {
        public volatile Status status = Status.LOADING;
        public Identifier textureId;
        public int width;
        public int height;
        private volatile long lastUsedTick;
    }

    // access-ordered: eldest entry == least recently requested
    private static final Map<String, Thumb> THUMBS = new LinkedHashMap<>(256, 0.75f, true);
    /**
     * LIFO queue: the most recently requested thumbnail (what is on screen right now) is loaded first,
     * so fast scrolling never waits behind thumbnails that already scrolled out of view.
     */
    private static final ThreadPoolExecutor POOL = new ThreadPoolExecutor(2, 2, 0L, TimeUnit.MILLISECONDS,
            new LinkedBlockingDeque<Runnable>() {
                @Override
                public boolean offer(Runnable r) {
                    return offerFirst(r);
                }
            },
            r -> {
                Thread t = new Thread(r, "Shutterbug-Thumbnails");
                t.setDaemon(true);
                t.setPriority(Thread.MIN_PRIORITY);
                return t;
            });

    /** A queued thumbnail nobody has asked for in this many ticks is dropped instead of decoded. */
    private static final int STALE_TICKS = 40;

    private static volatile long tickCounter;
    /** Bumped by clearAll() so results of tasks started before a clear are discarded. */
    private static int generation;
    private static Path cacheDir;

    static {
        ImageIO.setUseCache(false);
    }

    private ThumbnailCache() {}

    // ------------------------------------------------------------------ public API

    /** Returns the thumbnail for an entry, starting a background load the first time. */
    public static Thumb request(ScreenshotEntry entry) {
        Thumb t = THUMBS.get(entry.key);
        if (t == null) {
            t = new Thumb();
            t.lastUsedTick = tickCounter;
            THUMBS.put(entry.key, t);
            startLoad(entry, generation, t);
        }
        t.lastUsedTick = tickCounter;
        return t;
    }

    /** Returns the thumbnail only if it is already loaded; never starts a load. */
    public static Thumb peek(ScreenshotEntry entry) {
        Thumb t = THUMBS.get(entry.key);
        return t != null && t.status == Status.READY ? t : null;
    }

    public static boolean hasTextures() {
        return !THUMBS.isEmpty();
    }

    /** Drop one entry (after delete/rename), including its disk cache file. */
    public static void forget(ScreenshotEntry entry) {
        Thumb t = THUMBS.remove(entry.key);
        if (t != null) {
            GalleryCompat.releaseTexture(t.textureId);
        }
        try {
            Files.deleteIfExists(cacheDir().resolve(entry.key + ".png"));
        } catch (IOException ignored) {
        }
    }

    /**
     * Called once per client tick. Evicts textures that have not been requested for a few ticks,
     * and frees everything once the player has left the gallery screens.
     */
    public static void tick(boolean galleryOpen) {
        tickCounter++;
        if (!galleryOpen) {
            if (!THUMBS.isEmpty()) {
                clearAll();
            }
            return;
        }
        if (THUMBS.size() <= MAX_TEXTURES) {
            return;
        }
        // Only evict textures that were not drawn in the last couple of frames, otherwise the
        // GUI renderer could still be holding a reference to them.
        Iterator<Map.Entry<String, Thumb>> it = THUMBS.entrySet().iterator();
        while (it.hasNext() && THUMBS.size() > MAX_TEXTURES) {
            Thumb t = it.next().getValue();
            if (t.lastUsedTick >= tickCounter - 3) {
                break; // everything after this is newer
            }
            GalleryCompat.releaseTexture(t.textureId);
            it.remove();
        }
    }

    public static void clearAll() {
        generation++;
        for (Thumb t : THUMBS.values()) {
            GalleryCompat.releaseTexture(t.textureId);
        }
        THUMBS.clear();
    }

    /** Deletes cached thumbnails of screenshots that no longer exist. Safe to call from any thread. */
    public static void pruneDiskCache(Set<String> liveKeys) {
        Path dir = cacheDir();
        if (!Files.isDirectory(dir)) {
            return;
        }
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(dir, "*.png")) {
            for (Path p : stream) {
                String name = p.getFileName().toString();
                String key = name.substring(0, name.length() - 4);
                if (!liveKeys.contains(key)) {
                    try {
                        Files.deleteIfExists(p);
                    } catch (IOException ignored) {
                    }
                }
            }
        } catch (IOException ignored) {
        }
    }

    // ------------------------------------------------------------------ loading

    private static void startLoad(ScreenshotEntry entry, int gen, Thumb thumb) {
        POOL.execute(() -> {
            if (tickCounter - thumb.lastUsedTick > STALE_TICKS) {
                // scrolled away before we got to it: forget it so it can be requested again later
                Minecraft.getInstance().execute(() -> finish(entry.key, gen, null, true));
                return;
            }
            NativeImage image = null;
            try {
                byte[] png = loadOrGenerate(entry);
                image = NativeImage.read(new ByteArrayInputStream(png));
            } catch (Throwable ignored) {
                // leave image null -> FAILED
            }
            final NativeImage result = image;
            Minecraft.getInstance().execute(() -> finish(entry.key, gen, result, false));
        });
    }

    private static void finish(String key, int gen, NativeImage image, boolean skipped) {
        Thumb t = THUMBS.get(key);
        if (t == null || gen != generation || t.status != Status.LOADING) {
            if (image != null) image.close();
            return;
        }
        if (skipped) {
            THUMBS.remove(key);
            return;
        }
        if (image == null) {
            t.status = Status.FAILED;
            return;
        }
        try {
            Identifier id = GalleryCompat.id("thumb/" + key);
            t.width = image.getWidth();
            t.height = image.getHeight();
            GalleryCompat.registerTexture(id, image, false);
            t.textureId = id;
            t.status = Status.READY;
        } catch (Throwable e) {
            t.status = Status.FAILED;
        }
    }

    private static byte[] loadOrGenerate(ScreenshotEntry entry) throws IOException {
        Path dir = cacheDir();
        Path cached = dir.resolve(entry.key + ".png");
        if (Files.isRegularFile(cached)) {
            try {
                byte[] bytes = Files.readAllBytes(cached);
                if (bytes.length > 0) {
                    return bytes;
                }
            } catch (IOException ignored) {
                // fall through and regenerate
            }
        }
        byte[] png = generate(entry.path);
        try {
            Files.createDirectories(dir);
            Path tmp = dir.resolve(entry.key + ".tmp");
            Files.write(tmp, png);
            Files.move(tmp, cached, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException ignored) {
            // cache is optional
        }
        return png;
    }

    private static byte[] generate(Path file) throws IOException {
        return scaledPng(file, MAX_W, MAX_H);
    }

    /** Reads an image and returns it as PNG bytes, shrunk to fit maxW x maxH (never enlarged). Blocking. */
    static byte[] scaledPng(Path file, int maxW, int maxH) throws IOException {
        BufferedImage src = ImageIO.read(file.toFile());
        if (src == null) {
            throw new IOException("Unsupported image: " + file);
        }
        int sw = src.getWidth();
        int sh = src.getHeight();
        double scale = Math.min(1.0, Math.min((double) maxW / sw, (double) maxH / sh));
        int dw = Math.max(1, (int) Math.round(sw * scale));
        int dh = Math.max(1, (int) Math.round(sh * scale));

        int[] pixels = src.getRGB(0, 0, sw, sh, null, 0, sw);
        src.flush();
        int[] scaled = (dw == sw && dh == sh) ? pixels : boxDownscale(pixels, sw, sh, dw, dh);

        BufferedImage out = new BufferedImage(dw, dh, BufferedImage.TYPE_INT_RGB);
        out.setRGB(0, 0, dw, dh, scaled, 0, dw);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(48 * 1024);
        if (!ImageIO.write(out, "png", bytes)) {
            throw new IOException("No PNG writer available");
        }
        return bytes.toByteArray();
    }

    /** Area-averaging downscale. Pure array maths, so it never touches AWT graphics. */
    private static int[] boxDownscale(int[] src, int sw, int sh, int dw, int dh) {
        int[] dst = new int[dw * dh];
        for (int dy = 0; dy < dh; dy++) {
            int sy0 = (int) ((long) dy * sh / dh);
            int sy1 = Math.max(sy0 + 1, (int) ((long) (dy + 1) * sh / dh));
            for (int dx = 0; dx < dw; dx++) {
                int sx0 = (int) ((long) dx * sw / dw);
                int sx1 = Math.max(sx0 + 1, (int) ((long) (dx + 1) * sw / dw));
                long r = 0, g = 0, b = 0;
                int n = 0;
                for (int y = sy0; y < sy1; y++) {
                    int row = y * sw;
                    for (int x = sx0; x < sx1; x++) {
                        int p = src[row + x];
                        r += (p >> 16) & 0xFF;
                        g += (p >> 8) & 0xFF;
                        b += p & 0xFF;
                        n++;
                    }
                }
                dst[dy * dw + dx] = 0xFF000000 | ((int) (r / n) << 16) | ((int) (g / n) << 8) | (int) (b / n);
            }
        }
        return dst;
    }

    private static Path cacheDir() {
        if (cacheDir == null) {
            cacheDir = FabricLoader.getInstance().getGameDir().resolve("shutterbug_cache");
        }
        return cacheDir;
    }
}
