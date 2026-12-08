package com.shutterbug.gallery;

import com.shutterbug.ModConfig;
import com.shutterbug.Shutterbug;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.file.FileVisitOption;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Walks the screenshots directory (all subfolders) and builds the folder tree. */
public final class ScreenshotScanner {
    private static final int MAX_DEPTH = 8;
    private static final Set<String> EXTENSIONS = Set.of(".png", ".jpg", ".jpeg");

    private ScreenshotScanner() {}

    public static final class Result {
        public final List<ScreenshotEntry> entries;
        public final FolderNode root;

        Result(List<ScreenshotEntry> entries, FolderNode root) {
            this.entries = entries;
            this.root = root;
        }
    }

    /** The game's own folder: .minecraft/screenshots */
    public static Path defaultScreenshotsDir() {
        return FabricLoader.getInstance().getGameDir().resolve("screenshots").toAbsolutePath().normalize();
    }

    /** Where screenshots are saved and browsed: the custom folder from the settings, or the game's own one. */
    public static Path screenshotsDir() {
        ModConfig cfg = Shutterbug.config;
        Path custom = cfg == null ? null : parseDir(cfg.screenshotDirectory);
        return custom != null ? custom : defaultScreenshotsDir();
    }

    /**
     * A folder path typed by the player, made absolute. Surrounding quotes are dropped, ~ is the home folder and a
     * relative path is inside the game folder. Returns null for an empty or impossible path.
     */
    public static Path parseDir(String text) {
        if (text == null) return null;
        String t = text.trim();
        if (t.length() >= 2 && t.startsWith("\"") && t.endsWith("\"")) t = t.substring(1, t.length() - 1).trim();
        if (t.isEmpty()) return null;
        if (t.equals("~") || t.startsWith("~/") || t.startsWith("~\\")) {
            t = System.getProperty("user.home") + t.substring(1);
        }
        try {
            Path p = Path.of(t);
            if (!p.isAbsolute()) p = FabricLoader.getInstance().getGameDir().resolve(p);
            return p.toAbsolutePath().normalize();
        } catch (InvalidPathException e) {
            return null;
        }
    }

    public static Result scan(Path dir) {
        List<ScreenshotEntry> entries = new ArrayList<>();
        if (Files.isDirectory(dir)) {
            try {
                Files.walkFileTree(dir, EnumSet.noneOf(FileVisitOption.class), MAX_DEPTH, new SimpleFileVisitor<>() {
                    @Override
                    public FileVisitResult preVisitDirectory(Path d, BasicFileAttributes attrs) {
                        // skip hidden folders (cache, trash, ...) but never the root itself
                        if (!d.equals(dir) && d.getFileName().toString().startsWith(".")) {
                            return FileVisitResult.SKIP_SUBTREE;
                        }
                        return FileVisitResult.CONTINUE;
                    }

                    @Override
                    public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                        if (attrs.isRegularFile() && isImage(file.getFileName().toString())) {
                            Path parent = file.getParent();
                            String rel = parent == null ? "" : dir.relativize(parent).toString().replace('\\', '/');
                            entries.add(new ScreenshotEntry(file, rel, attrs.size(), attrs.lastModifiedTime().toMillis()));
                        }
                        return FileVisitResult.CONTINUE;
                    }

                    @Override
                    public FileVisitResult visitFileFailed(Path file, IOException exc) {
                        return FileVisitResult.CONTINUE;
                    }
                });
            } catch (IOException ignored) {
                // return whatever was found before the error
            }
        }
        return new Result(entries, buildTree(entries, null));
    }

    private static boolean isImage(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        int dot = lower.lastIndexOf('.');
        return dot > 0 && EXTENSIONS.contains(lower.substring(dot));
    }

    /**
     * Builds the folder tree from a list of entries.
     * @param previous an older tree whose expanded/collapsed state should be kept (may be null)
     */
    public static FolderNode buildTree(Collection<ScreenshotEntry> entries, FolderNode previous) {
        Map<String, Boolean> expandedBefore = new HashMap<>();
        if (previous != null) {
            collectExpanded(previous, expandedBefore);
        }

        FolderNode root = new FolderNode("", "All screenshots", 0);
        root.expanded = expandedBefore.getOrDefault("", true);
        Map<String, FolderNode> nodes = new HashMap<>();
        nodes.put("", root);

        for (ScreenshotEntry e : entries) {
            FolderNode node = root;
            root.total++;
            if (!e.relDir.isEmpty()) {
                StringBuilder path = new StringBuilder();
                int depth = 0;
                for (String part : e.relDir.split("/")) {
                    if (part.isEmpty()) continue;
                    if (path.length() > 0) path.append('/');
                    path.append(part);
                    depth++;
                    String p = path.toString();
                    FolderNode child = nodes.get(p);
                    if (child == null) {
                        child = new FolderNode(p, part, depth);
                        child.expanded = expandedBefore.getOrDefault(p, false);
                        nodes.put(p, child);
                        node.children.add(child);
                    }
                    child.total++;
                    node = child;
                }
            }
            node.direct++;
        }
        sortChildren(root);
        return root;
    }

    private static void collectExpanded(FolderNode node, Map<String, Boolean> out) {
        out.put(node.path, node.expanded);
        for (FolderNode c : node.children) {
            collectExpanded(c, out);
        }
    }

    private static void sortChildren(FolderNode node) {
        node.children.sort((a, b) -> a.name.compareToIgnoreCase(b.name));
        for (FolderNode c : node.children) {
            sortChildren(c);
        }
    }
}
