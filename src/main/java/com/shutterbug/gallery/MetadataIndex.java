package com.shutterbug.gallery;

import com.shutterbug.capture.BigCapture;
import com.shutterbug.metadata.ScreenshotMetadata;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.Inflater;

/**
 * What the gallery's search and type filter know about each screenshot: its kind and all its saved details
 * (world, dimension, biome, coordinates, ...) as one lowercase string to search in.
 *
 * Read in the background, one file at a time, and only the PNG's text chunks: the reader jumps over the image
 * data, so even a big gallery is indexed quickly and the game never waits for it. Cached by the entry's key, so
 * a file is read again only when it changes.
 */
public final class MetadataIndex {
    /** The kinds the gallery can filter by. */
    public enum Kind {
        ALL("All types"), MANUAL("Screenshots"), PHOTO_MODE("Photo mode"), HIGH_RES("High-res"),
        PANORAMA("Panoramas"), ADVANCEMENT("Advancements"), DEATH("Deaths"), EVENT("Events"), CHAT("Chat"),
        TOOLTIP("Tooltips");

        public final String label;

        Kind(String label) {
            this.label = label;
        }
    }

    public record Info(Kind kind, String text) {}

    private static final Map<String, Info> CACHE = new ConcurrentHashMap<>();
    private static final Map<String, Boolean> QUEUED = new ConcurrentHashMap<>();
    private static final AtomicInteger VERSION = new AtomicInteger();
    private static ExecutorService worker;

    private MetadataIndex() {}

    /** Changes whenever more files have been indexed (the gallery filters again when it does). */
    public static int version() {
        return VERSION.get();
    }

    /** What is known about the entry, or null while it is still being read (it is queued now). */
    public static Info get(ScreenshotEntry e) {
        Info info = CACHE.get(e.key);
        if (info != null) return info;
        if (QUEUED.putIfAbsent(e.key, Boolean.TRUE) == null) {
            worker().execute(() -> {
                try {
                    CACHE.put(e.key, index(e));
                } finally {
                    QUEUED.remove(e.key);
                    VERSION.incrementAndGet();
                }
            });
        }
        return null;
    }

    /** The entry's kind from what is known so far (its folder, until its details are read). */
    /** Chat and tooltip shots: pixel text, always shown with sharp pixels. */
    public static boolean pixelShot(ScreenshotEntry e) {
        if (e == null) return false;
        Kind kind = kindOf(e);
        return kind == Kind.CHAT || kind == Kind.TOOLTIP;
    }

    /** The same for a file only known by its path (the preview, the editor): by the folder chat and tooltip shots go in. */
    public static boolean pixelShot(java.nio.file.Path file) {
        java.nio.file.Path dir = file != null ? file.getParent() : null;
        if (dir == null || dir.getFileName() == null) return false;
        String name = dir.getFileName().toString();
        return name.equalsIgnoreCase(com.shutterbug.capture.BigCapture.CHAT_DIR)
                || name.equalsIgnoreCase(com.shutterbug.capture.BigCapture.TOOLTIPS_DIR);
    }

    public static Kind kindOf(ScreenshotEntry e) {
        Info info = CACHE.get(e.key);
        return info != null ? info.kind : kindFromFolder(e, null);
    }

    private static synchronized ExecutorService worker() {
        if (worker == null) {
            worker = Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "Shutterbug gallery index");
                t.setDaemon(true);
                t.setPriority(Thread.MIN_PRIORITY);
                return t;
            });
        }
        return worker;
    }

    private static Info index(ScreenshotEntry e) {
        Map<String, String> meta = Map.of();
        try {
            meta = readText(e);
        } catch (Exception ignored) {
            // no details: the file name and folder still count
        }
        StringBuilder text = new StringBuilder();
        for (Map.Entry<String, String> m : meta.entrySet()) {
            text.append(m.getValue()).append('\n');
        }
        String type = meta.get(ScreenshotMetadata.SCREENSHOT_TYPE);
        return new Info(kindFromFolder(e, type, meta.containsKey(BigCapture.PANORAMA_KEY)),
                text.toString().toLowerCase(Locale.ROOT));
    }

    private static Kind kindFromFolder(ScreenshotEntry e, String type) {
        return kindFromFolder(e, type, false);
    }

    private static Kind kindFromFolder(ScreenshotEntry e, String type, boolean panorama) {
        String dir = "/" + e.relDir.toLowerCase(Locale.ROOT) + "/";
        if (panorama || e.isPanorama()) return Kind.PANORAMA;
        if (type != null) {
            if (type.startsWith("Photo mode")) return Kind.PHOTO_MODE;
            if (type.startsWith("Advancement")) return Kind.ADVANCEMENT;
            if (type.startsWith("Death")) return Kind.DEATH;
            if (type.startsWith("Event")) return Kind.EVENT;
            if (type.equals("Chat")) return Kind.CHAT;
            if (type.startsWith("Tooltip")) return Kind.TOOLTIP;
        }
        if (dir.contains("/" + BigCapture.HIGH_RES_DIR + "/")) return Kind.HIGH_RES;
        if (dir.contains("/advancements/")) return Kind.ADVANCEMENT;
        if (dir.contains("/" + BigCapture.DEATHS_DIR + "/")) return Kind.DEATH;
        if (dir.contains("/" + BigCapture.EVENTS_DIR + "/")) return Kind.EVENT;
        if (dir.contains("/" + BigCapture.CHAT_DIR + "/")) return Kind.CHAT;
        if (dir.contains("/" + BigCapture.TOOLTIPS_DIR + "/")) return Kind.TOOLTIP;
        return Kind.MANUAL;
    }

    /** The PNG's text chunks (tEXt, zTXt, iTXt), skipping over everything else without reading it. */
    private static Map<String, String> readText(ScreenshotEntry e) throws IOException {
        Map<String, String> out = new java.util.LinkedHashMap<>();
        if (!e.extension.equalsIgnoreCase(".png")) return out;
        try (SeekableByteChannel ch = Files.newByteChannel(e.path, StandardOpenOption.READ)) {
            ByteBuffer head = ByteBuffer.allocate(8);
            if (readFully(ch, head) < 8) return out;
            long pos = 8;
            long size = ch.size();
            while (pos + 12 <= size) {
                ch.position(pos);
                head.clear();
                if (readFully(ch, head) < 8) break;
                long len = head.getInt(0) & 0xFFFFFFFFL;
                String type = new String(head.array(), 4, 4, StandardCharsets.ISO_8859_1);
                if (type.equals("IEND") || len > size) break;
                if ((type.equals("tEXt") || type.equals("zTXt") || type.equals("iTXt")) && len < 1 << 20) {
                    ByteBuffer data = ByteBuffer.allocate((int) len);
                    readFully(ch, data);
                    String[] kv = decode(type, data.array());
                    if (kv != null) out.putIfAbsent(kv[0], kv[1]);
                }
                pos += 12 + len; // length, type, data, CRC
            }
        }
        return out;
    }

    private static int readFully(SeekableByteChannel ch, ByteBuffer buf) throws IOException {
        int total = 0;
        while (buf.hasRemaining()) {
            int n = ch.read(buf);
            if (n < 0) break;
            total += n;
        }
        return total;
    }

    private static String[] decode(String type, byte[] d) {
        int nul = 0;
        while (nul < d.length && d[nul] != 0) nul++;
        if (nul == 0 || nul >= d.length) return null;
        String key = new String(d, 0, nul, StandardCharsets.ISO_8859_1);
        try {
            switch (type) {
                case "tEXt":
                    return new String[]{key, new String(d, nul + 1, d.length - nul - 1, StandardCharsets.ISO_8859_1)};
                case "zTXt":
                    return new String[]{key, new String(inflate(d, nul + 2), StandardCharsets.ISO_8859_1)};
                default: { // iTXt: keyword, flag, method, language\0, translated\0, text
                    int p = nul + 1;
                    boolean compressed = d[p] != 0;
                    p += 2;
                    while (p < d.length && d[p] != 0) p++;
                    p++;
                    while (p < d.length && d[p] != 0) p++;
                    p++;
                    if (p > d.length) return null;
                    byte[] text = compressed ? inflate(d, p) : java.util.Arrays.copyOfRange(d, p, d.length);
                    return new String[]{key, new String(text, StandardCharsets.UTF_8)};
                }
            }
        } catch (Exception ex) {
            return null;
        }
    }

    private static byte[] inflate(byte[] d, int from) throws Exception {
        Inflater inf = new Inflater();
        try {
            inf.setInput(d, from, d.length - from);
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            while (!inf.finished()) {
                int n = inf.inflate(buf);
                if (n == 0 && (inf.needsInput() || inf.needsDictionary())) break;
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        } finally {
            inf.end();
        }
    }
}
