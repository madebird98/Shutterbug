package com.shutterbug.upload;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Which screenshots were uploaded, with their link and delete code or page (config/shutterbug-uploads.json).
 * Keyed by the file's full path; the size and date tell whether the file changed since.
 */
public final class UploadHistory {
    public static final class Entry {
        public String host;        // UploadHost id; missing in entries from before ImgBB = Imgur
        public String link;
        public String deleteHash;  // Imgur: deleted through the API
        public String deleteUrl;   // ImgBB: a delete page opened in the browser
        public long size;
        public long modified;
        public long uploaded;
        public long expires;       // when the site deletes it by itself (epoch ms), 0 = never

        public UploadHost host() {
            UploadHost h = UploadHost.byId(host);
            return h != null ? h : UploadHost.IMGUR;
        }

        public boolean expired() {
            return expires > 0 && System.currentTimeMillis() >= expires;
        }
    }

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static Map<String, Entry> entries;

    private UploadHistory() {}

    private static Path file() {
        return FabricLoader.getInstance().getConfigDir().resolve("shutterbug-uploads.json");
    }

    private static String key(Path file) {
        return file.toAbsolutePath().normalize().toString();
    }

    private static Map<String, Entry> entries() {
        if (entries == null) {
            entries = new LinkedHashMap<>();
            Path f = file();
            if (Files.isRegularFile(f)) {
                try (Reader r = Files.newBufferedReader(f, StandardCharsets.UTF_8)) {
                    Map<String, Entry> loaded = GSON.fromJson(r, new TypeToken<LinkedHashMap<String, Entry>>() {}.getType());
                    if (loaded != null) {
                        loaded.forEach((k, v) -> {
                            if (k != null && v != null && v.link != null) entries.put(k, v);
                        });
                    }
                } catch (Exception e) {
                    LoggerFactory.getLogger("shutterbug").warn("Could not read the upload history", e);
                }
            }
        }
        return entries;
    }

    /** The last upload of this file, changed since or not. */
    public static synchronized Entry get(Path file) {
        return entries().get(key(file));
    }

    /** The last upload of this file, but only if the file has not changed since and it was not deleted by itself. */
    public static synchronized Entry current(Path file) {
        Entry e = get(file);
        if (e == null || e.expired()) return null;
        try {
            BasicFileAttributes a = Files.readAttributes(file, BasicFileAttributes.class);
            return a.size() == e.size && a.lastModifiedTime().toMillis() == e.modified ? e : null;
        } catch (IOException ex) {
            return null;
        }
    }

    public static synchronized Entry put(Path file, UploadHost host, String link, String deleteHash,
                                         String deleteUrl, long expires) {
        Entry e = new Entry();
        e.host = host.id;
        e.link = link;
        e.deleteHash = deleteHash;
        e.deleteUrl = deleteUrl;
        e.expires = expires;
        e.uploaded = System.currentTimeMillis();
        try {
            BasicFileAttributes a = Files.readAttributes(file, BasicFileAttributes.class);
            e.size = a.size();
            e.modified = a.lastModifiedTime().toMillis();
        } catch (IOException ignored) {
            // still remember the link
        }
        Map<String, Entry> map = entries();
        map.remove(key(file)); // newest last
        map.put(key(file), e);
        save();
        return e;
    }

    /** Forgets an upload, but only if it is still the one remembered for this file. */
    public static synchronized void remove(Path file, String link) {
        Entry e = get(file);
        if (e != null && e.link != null && e.link.equals(link)) {
            entries().remove(key(file));
            save();
        }
    }

    private static void save() {
        Path f = file();
        try {
            Files.createDirectories(f.getParent());
            Path tmp = f.resolveSibling(f.getFileName() + ".tmp");
            try (Writer w = Files.newBufferedWriter(tmp, StandardCharsets.UTF_8)) {
                GSON.toJson(entries, w);
            }
            Files.move(tmp, f, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            LoggerFactory.getLogger("shutterbug").warn("Could not save the upload history", e);
        }
    }
}
