package com.shutterbug.gallery;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;

/** One screenshot file on disk. Immutable: a rename produces a new entry. */
public final class ScreenshotEntry {
    public final Path path;
    /** Folder relative to the screenshots directory, '/'-separated. Empty for the root. */
    public final String relDir;
    public final String fileName;
    public final String baseName;
    public final String extension;
    public final long size;
    public final long modified;
    /** Stable cache key, changes when the file is moved, resized or modified. */
    public final String key;

    private LocalDate date;

    public ScreenshotEntry(Path path, String relDir, long size, long modified) {
        this.path = path;
        this.relDir = relDir;
        this.fileName = path.getFileName().toString();
        int dot = fileName.lastIndexOf('.');
        this.baseName = dot > 0 ? fileName.substring(0, dot) : fileName;
        this.extension = dot > 0 ? fileName.substring(dot) : "";
        this.size = size;
        this.modified = modified;
        String raw = path.toAbsolutePath().normalize() + "|" + size + "|" + modified;
        this.key = UUID.nameUUIDFromBytes(raw.getBytes(StandardCharsets.UTF_8)).toString().replace("-", "");
    }

    public LocalDate date() {
        if (date == null) {
            date = Instant.ofEpochMilli(modified).atZone(ZoneId.systemDefault()).toLocalDate();
        }
        return date;
    }

    /** In the panorama folder (where 360 degree panoramas are saved). */
    public boolean isPanorama() {
        int slash = relDir.indexOf('/');
        String first = slash < 0 ? relDir : relDir.substring(0, slash);
        return first.equalsIgnoreCase("panorama");
    }

    /** "World/advancements/file.png" or just "file.png" for the root. */
    public String relativePath() {
        return relDir.isEmpty() ? fileName : relDir + "/" + fileName;
    }
}
