package com.shutterbug.gallery;

import com.shutterbug.ModConfig;
import com.shutterbug.Shutterbug;

import java.nio.file.Path;
import java.util.Collection;
import java.util.HashSet;
import java.util.Set;

/**
 * Starred screenshots, kept in the config as full file paths. Renames and deletes in the gallery and viewer keep
 * the list up to date; a file moved or deleted outside the game simply stops showing up.
 */
final class Favorites {
    private static Set<String> cache;
    private static Object cachedFrom; // the config list the cache was built from (a reloaded config has a new one)

    private Favorites() {}

    private static String key(Path p) {
        return p.toAbsolutePath().normalize().toString();
    }

    private static Set<String> set() {
        ModConfig cfg = Shutterbug.config;
        Object list = cfg != null ? cfg.favoriteScreenshots : null;
        if (cache == null || cachedFrom != list) {
            cache = new HashSet<>();
            if (cfg != null) cache.addAll(cfg.favoriteScreenshots);
            cachedFrom = list;
        }
        return cache;
    }

    private static void save() {
        ModConfig cfg = Shutterbug.config;
        if (cfg == null) return;
        cfg.favoriteScreenshots.clear();
        cfg.favoriteScreenshots.addAll(cache);
        cfg.favoriteScreenshots.sort(null);
        cfg.save();
    }

    static boolean has(Path p) {
        return set().contains(key(p));
    }

    /** Stars or un-stars all of them at once. */
    static void set(Collection<Path> paths, boolean favorite) {
        Set<String> s = set();
        boolean changed = false;
        for (Path p : paths) {
            changed |= favorite ? s.add(key(p)) : s.remove(key(p));
        }
        if (changed) save();
    }

    /** Flips one; returns whether it is a favorite now. */
    static boolean toggle(Path p) {
        boolean now = !has(p);
        set(java.util.List.of(p), now);
        return now;
    }

    static void moved(Path from, Path to) {
        Set<String> s = set();
        if (s.remove(key(from))) {
            s.add(key(to));
            save();
        }
    }

    static void removed(Collection<Path> paths) {
        set(paths, false);
    }
}
