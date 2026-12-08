package com.shutterbug.gallery;

import java.util.Comparator;

public enum SortMode {
    NEWEST("Newest first"),
    OLDEST("Oldest first"),
    NAME_ASC("Name A-Z"),
    NAME_DESC("Name Z-A"),
    SIZE_DESC("Largest first"),
    FOLDER("Subfolder");

    public final String label;

    SortMode(String label) {
        this.label = label;
    }

    public SortMode next() {
        SortMode[] all = values();
        return all[(ordinal() + 1) % all.length];
    }

    /** Date headers only make sense when the list is ordered by date. */
    public boolean byDate() {
        return this == NEWEST || this == OLDEST;
    }

    public Comparator<ScreenshotEntry> comparator() {
        switch (this) {
            case OLDEST:
                return (a, b) -> {
                    int c = Long.compare(a.modified, b.modified);
                    return c != 0 ? c : a.fileName.compareToIgnoreCase(b.fileName);
                };
            case NAME_ASC:
                return (a, b) -> a.fileName.compareToIgnoreCase(b.fileName);
            case NAME_DESC:
                return (a, b) -> b.fileName.compareToIgnoreCase(a.fileName);
            case FOLDER:
                // top-level screenshots first, then folders A-Z, newest first inside each folder
                return (a, b) -> {
                    int c = a.relDir.compareToIgnoreCase(b.relDir);
                    if (c != 0) return c;
                    c = Long.compare(b.modified, a.modified);
                    return c != 0 ? c : a.fileName.compareToIgnoreCase(b.fileName);
                };
            case SIZE_DESC:
                return (a, b) -> {
                    int c = Long.compare(b.size, a.size);
                    return c != 0 ? c : a.fileName.compareToIgnoreCase(b.fileName);
                };
            case NEWEST:
            default:
                return (a, b) -> {
                    int c = Long.compare(b.modified, a.modified);
                    return c != 0 ? c : a.fileName.compareToIgnoreCase(b.fileName);
                };
        }
    }
}
