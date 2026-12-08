package com.shutterbug.gallery;

import com.shutterbug.Tips;

import com.shutterbug.ModConfig;
import com.shutterbug.Shutterbug;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import com.mojang.blaze3d.platform.InputConstants;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes; 
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Screenshot gallery. Shows every screenshot under .minecraft/screenshots (all subfolders),
 * with a folder dropdown to narrow it down to one subfolder.
 *
 * Layout rule used throughout: widgets (buttons, search box) live in the header and footer,
 * everything custom is drawn after super.extractRenderState() in the middle area, so the two never overlap.
 * The only exception is an open dropdown list, which is drawn on its own layer on top of everything.
 */
public class GalleryScreen extends Screen {
    private static final int[] THUMB_WIDTHS = {58, 88, 130};
    private static final String[] SIZE_NAMES = {"Small", "Medium", "Large"};

    private static final int PAD = 6;
    private static final int GAP = 4;
    private static final int LABEL_H = 11;
    private static final int DAY_HEADER_H = 16;
    private static final int HEADER_H = 54;
    private static final int FOOTER_H = 30;
    private static final int SCROLLBAR_W = 6;

    private static final DateTimeFormatter DAY_FORMAT = DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy", Locale.ENGLISH);

    private static final class Row {
        final boolean header;
        final String label;
        final int y;
        final int h;
        final int start;
        final int count;

        private Row(boolean header, String label, int y, int h, int start, int count) {
            this.header = header;
            this.label = label;
            this.y = y;
            this.h = h;
            this.start = start;
            this.count = count;
        }

        static Row header(String label, int y, int h) {
            return new Row(true, label, y, h, 0, 0);
        }

        static Row cells(int start, int count, int y, int h) {
            return new Row(false, "", y, h, start, count);
        }
    }

    private final Screen parent;
    private final Path screenshotsDir;

    // data
    private final List<ScreenshotEntry> all = new ArrayList<>();
    private final List<ScreenshotEntry> visible = new ArrayList<>();
    private FolderNode root = newRoot();
    /**
     * Folder filter: null = every screenshot, "" = top-level files only, {@link #FAVORITES} = starred ones,
     * otherwise a relative folder path.
     */
    private String folder = null;
    private static final String FAVORITES = "\u0000favorites";
    /** Favorites changed in the viewer while the favorites filter is on: filter again when the gallery shows. */
    private boolean refilterOnShow;
    private final Set<Path> selection = new HashSet<>();
    private int anchor = -1;
    private String query = "";
    private volatile ScreenshotScanner.Result scanResult;
    private boolean scanning = true;

    // view settings (persisted in the mod config)
    private SortMode sort = SortMode.NEWEST;
    private int sizeIndex = 1;
    private boolean includeSub = true;
    private boolean groupByDay = true;

    // layout
    private int gridX;
    private int gridY;
    private int gridW;
    private int gridH;
    private int cols = 1;
    private int thumbW = 64;
    private int thumbH = 36;
    private int cellH = 50;
    private int contentH;
    private double scroll;
    private int statusMaxX;
    private final List<Row> rows = new ArrayList<>();
    private final Map<ScreenshotEntry, String> labelCache = new HashMap<>();

    // widgets
    private EditBox searchBox;
    private Button folderButton;
    private Button sortButton;
    private Button sizeButton;
    private Button subButton;
    private Button dayButton;
    private Button worldButton;
    private Button typeButton;
    /** The type filter (Screenshots, Photo mode, Deaths, ...), for this visit to the gallery. */
    private MetadataIndex.Kind kind = MetadataIndex.Kind.ALL;
    private int indexVersion = -1;
    private int indexWait;

    // interaction
    private DropdownMenu dropdown;
    private boolean ctrlHeld;
    private boolean shiftHeld;
    private boolean draggingScrollbar;
    private double dragGrab;
    private String status;
    private long statusUntil;

    public GalleryScreen(Screen parent) {
        super(Component.literal("Screenshot Gallery"));
        this.parent = parent;
        this.screenshotsDir = ScreenshotScanner.screenshotsDir();

        ModConfig cfg = Shutterbug.config;
        if (cfg != null) {
            if (cfg.gallerySort != null) sort = cfg.gallerySort;
            sizeIndex = Math.max(0, Math.min(THUMB_WIDTHS.length - 1, cfg.galleryThumbnailSize));
            includeSub = cfg.galleryIncludeSubfolders;
            groupByDay = cfg.galleryGroupByDate;
        }
        startScan();
    }

    private static FolderNode newRoot() {
        FolderNode node = new FolderNode("", "All screenshots", 0);
        node.expanded = true; // the first real tree inherits this, so the world folders are visible straight away
        return node;
    }

    /** Opens the gallery on top of whatever screen is showing now (null = in-game). */
    public static void open(Minecraft mc) {
        GalleryCompat.setScreen(mc, new GalleryScreen(GalleryCompat.currentScreen(mc)));
    }

    /**
     * Opens one screenshot straight in the viewer (used by the chat message). The viewer shows the file at once;
     * the gallery is never shown, it only scans in the background so the arrow keys can move through all
     * screenshots once that is done. Closing the viewer goes back to where the player was (usually the game).
     */
    public static void openViewerFor(Minecraft mc, Path file) {
        GalleryCompat.setScreen(mc, viewerFor(ScreenshotActions.screenToReturnTo(mc), file));
    }

    /** A viewer on one screenshot, like {@link #openViewerFor}; closing it goes to back (null = the game). */
    static Screen viewerFor(Screen back, Path file) {
        return new ViewerScreen(new GalleryScreen(back), file, back);
    }

    /** For a viewer opened before the first scan finished: applies the scan if it is ready. */
    boolean pollScanDone() {
        pollScan();
        return !scanning;
    }

    @Override
    public void tick() {
        super.tick();
        pollScan();
        if ((!query.trim().isEmpty() || kind != MetadataIndex.Kind.ALL) && MetadataIndex.version() != indexVersion
                && ++indexWait >= 10) {
            indexWait = 0;
            applyFilter();
        }
    }

    private void toggleTypeMenu() {
        if (dropdown != null && dropdown.anchor() == typeButton) {
            closeDropdown();
            return;
        }
        MetadataIndex.Kind[] kinds = MetadataIndex.Kind.values();
        List<DropdownMenu.Option> options = new ArrayList<>();
        for (MetadataIndex.Kind k : kinds) options.add(new DropdownMenu.Option(k.label, null, 0));
        dropdown = new DropdownMenu(typeButton, options, kind.ordinal(), i -> {
            closeDropdown();
            if (kinds[i] == kind) return;
            kind = kinds[i];
            typeButton.setMessage(Component.literal(kind.label));
            scroll = 0;
            applyFilter();
        });
        dropdown.layout(this.font, this.width, gridY, gridY + gridH);
    }

    // ================================================================== lifecycle

    private void startScan() {
        scanning = true;
        scanResult = null;
        SystemActions.async(() -> {
            ScreenshotScanner.Result result = ScreenshotScanner.scan(screenshotsDir);
            Set<String> keys = new HashSet<>();
            for (ScreenshotEntry e : result.entries) {
                keys.add(e.key);
            }
            ThumbnailCache.pruneDiskCache(keys);
            scanResult = result;
        });
    }

    private void pollScan() {
        ScreenshotScanner.Result result = scanResult;
        if (result == null) {
            return;
        }
        scanResult = null;
        scanning = false;
        all.clear();
        all.addAll(result.entries);
        root = ScreenshotScanner.buildTree(all, root);
        pruneFolder();
        applyFilter();
    }

    @Override
    protected void init() {
        String keepQuery = searchBox != null ? searchBox.getValue() : query;
        query = keepQuery;
        dropdown = null;

        int titleW = this.font.width(this.title.getString());
        int typeW = 96;
        int searchW = Math.max(60, Math.min(170, this.width - titleW - PAD * 4 - typeW));
        searchBox = new EditBox(this.font, this.width - PAD - searchW, 6, searchW, 18, Component.literal("Search"));
        searchBox.setMaxLength(64);
        searchBox.setHint(Component.literal("Search names, biomes..."));
        typeButton = this.addRenderableWidget(Button.builder(Component.literal(kind.label), b -> toggleTypeMenu())
                .tooltip(Tips.of(
                        "Show only one kind: screenshots, photo mode shots, high-res, panoramas, advancements, deaths, "
                                + "events, chat or tooltips"))
                .bounds(this.width - PAD - searchW - 4 - typeW, 5, typeW, 20).build());
        searchBox.setValue(keepQuery);
        searchBox.setResponder(s -> {
            query = s;
            scroll = 0;
            applyFilter();
        });
        this.addRenderableWidget(searchBox);

        // header row 2: view options. The two dropdowns get a bigger share because their labels are longer.
        int gap = 3;
        int units = 8; // folder 2, sort 2, then size / subfolders / by day / this world at 1 each
        int unit = (this.width - PAD * 2 - gap * 5) / units;
        int wide = unit * 2;
        int bw = unit;
        int by = 30;
        int x = PAD;
        folderButton = this.addRenderableWidget(Button.builder(Component.empty(), b -> toggleFolderMenu())
                .bounds(x, by, wide, 20).build());
        x += wide + gap;
        sortButton = this.addRenderableWidget(Button.builder(Component.empty(), b -> toggleSortMenu())
                .bounds(x, by, wide, 20).build());
        x += wide + gap;
        sizeButton = this.addRenderableWidget(Button.builder(Component.empty(), b -> changeSize(1, true)).bounds(x, by, bw, 20).build());
        x += bw + gap;
        subButton = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
            includeSub = !includeSub;
            persistView();
            scroll = 0;
            applyFilter();
        }).bounds(x, by, bw, 20).build());
        x += bw + gap;
        dayButton = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
            groupByDay = !groupByDay;
            persistView();
            relayout();
            updateButtons();
        }).bounds(x, by, bw, 20).build());
        x += bw + gap;
        worldButton = this.addRenderableWidget(Button.builder(Component.literal("This World"), b -> selectCurrentWorld())
                .bounds(x, by, bw, 20).build());

        // footer
        int fy = this.height - FOOTER_H + 5;
        int fx = this.width - PAD - 60;
        this.addRenderableWidget(Button.builder(Component.literal("Done"), b -> onClose()).bounds(fx, fy, 60, 20).build());
        fx -= 3 + 64;
        this.addRenderableWidget(Button.builder(Component.literal("Settings"),
                        b -> GalleryCompat.setScreen(this.minecraft, new SettingsScreen(this)))
                .bounds(fx, fy, 64, 20).build());
        fx -= 3 + 88;
        this.addRenderableWidget(Button.builder(Component.literal("Open Folder"), b -> openCurrentFolder())
                .bounds(fx, fy, 88, 20).build());
        fx -= 3 + 60;
        this.addRenderableWidget(Button.builder(Component.literal("Refresh"), b -> refresh()).bounds(fx, fy, 60, 20).build());
        statusMaxX = fx - 6;

        if (refilterOnShow) {
            refilterOnShow = false;
            applyFilter();
        }
        relayout();
        updateButtons();
    }

    @Override
    public void onClose() {
        GalleryCompat.setScreen(this.minecraft, parent);
    }

    /**
     * Vanilla focuses the first widget (the type button) when a screen is shown after a key press, such as Esc
     * from the viewer, and a focused button shows its tooltip. The gallery starts with nothing focused; Tab still
     * moves through the buttons.
     */
    @Override
    protected void setInitialFocus() {
    }

    // ================================================================== data

    private void applyFilter() {
        String q = query.trim().toLowerCase(Locale.ROOT);
        visible.clear();
        boolean needDetails = !q.isEmpty() || kind != MetadataIndex.Kind.ALL;
        for (ScreenshotEntry e : all) {
            if (!matchesFolder(e)) continue;
            // the saved details (world, biome, dimension, type...) are read in the background, only when needed
            MetadataIndex.Info info = needDetails ? MetadataIndex.get(e) : null;
            if (kind != MetadataIndex.Kind.ALL && MetadataIndex.kindOf(e) != kind) continue;
            if (!q.isEmpty()
                    && !e.fileName.toLowerCase(Locale.ROOT).contains(q)
                    && !e.relDir.toLowerCase(Locale.ROOT).contains(q)
                    && (info == null || !info.text().contains(q))) {
                continue;
            }
            visible.add(e);
        }
        indexVersion = MetadataIndex.version();
        visible.sort(sort.comparator());

        Set<Path> paths = new HashSet<>();
        for (ScreenshotEntry e : visible) {
            paths.add(e.path);
        }
        selection.retainAll(paths);
        if (anchor >= visible.size()) {
            anchor = -1;
        }
        relayout();
        updateButtons();
    }

    private boolean matchesFolder(ScreenshotEntry e) {
        if (folder == null) return true;
        if (folder.equals(FAVORITES)) return Favorites.has(e.path);
        if (folder.isEmpty()) return e.relDir.isEmpty();
        return e.relDir.equals(folder) || (includeSub && e.relDir.startsWith(folder + "/"));
    }

    /** Falls back to "All screenshots" if the chosen folder no longer exists. */
    private void pruneFolder() {
        if (folder == null || folder.equals(FAVORITES)) return;
        Set<String> existing = new HashSet<>();
        collectPaths(root, existing);
        if (!existing.contains(folder)) {
            folder = null;
        }
    }

    private static void collectPaths(FolderNode node, Set<String> out) {
        out.add(node.path);
        for (FolderNode c : node.children) {
            collectPaths(c, out);
        }
    }

    private FolderNode findNode(FolderNode node, String path) {
        if (node.path.equals(path)) return node;
        for (FolderNode c : node.children) {
            FolderNode f = findNode(c, path);
            if (f != null) return f;
        }
        return null;
    }

    // ================================================================== dropdowns

    private void closeDropdown() {
        dropdown = null;
    }

    private void toggleFolderMenu() {
        if (dropdown != null && dropdown.anchor() == folderButton) {
            closeDropdown();
            return;
        }
        List<DropdownMenu.Option> options = new ArrayList<>();
        List<String> values = new ArrayList<>();
        options.add(new DropdownMenu.Option("All screenshots", String.valueOf(all.size()), 0));
        values.add(null);
        int stars = 0;
        for (ScreenshotEntry e : all) {
            if (Favorites.has(e.path)) stars++;
        }
        options.add(new DropdownMenu.Option("\u2605 Favorites", String.valueOf(stars), 0, 0xFFFFD040));
        values.add(FAVORITES);
        if (root.direct > 0 && !root.children.isEmpty()) {
            options.add(new DropdownMenu.Option("Top level only", String.valueOf(root.direct), 0));
            values.add("");
        }
        for (FolderNode c : root.children) {
            addFolderOptions(c, options, values);
        }
        int selected = values.indexOf(folder);
        dropdown = new DropdownMenu(folderButton, options, selected, i -> {
            folder = values.get(i);
            closeDropdown();
            scroll = 0;
            applyFilter();
        });
        dropdown.layout(this.font, this.width, gridY, gridY + gridH);
    }

    private void addFolderOptions(FolderNode node, List<DropdownMenu.Option> options, List<String> values) {
        String count = String.valueOf(includeSub ? node.total : node.direct);
        options.add(new DropdownMenu.Option(node.name, count, node.depth - 1));
        values.add(node.path);
        for (FolderNode c : node.children) {
            addFolderOptions(c, options, values);
        }
    }

    private void toggleSortMenu() {
        if (dropdown != null && dropdown.anchor() == sortButton) {
            closeDropdown();
            return;
        }
        SortMode[] modes = SortMode.values();
        List<DropdownMenu.Option> options = new ArrayList<>();
        for (SortMode m : modes) {
            options.add(new DropdownMenu.Option(m.label, null, 0));
        }
        dropdown = new DropdownMenu(sortButton, options, sort.ordinal(), i -> {
            closeDropdown();
            if (modes[i] == sort) return;
            sort = modes[i];
            persistView();
            scroll = 0;
            applyFilter();
        });
        dropdown.layout(this.font, this.width, gridY, gridY + gridH);
    }

    private String folderLabel() {
        if (folder == null) return "All screenshots";
        if (folder.equals(FAVORITES)) return "\u2605 Favorites";
        if (folder.isEmpty()) return "Top level only";
        FolderNode node = findNode(root, folder);
        return node != null ? node.name : folder;
    }

    private List<ScreenshotEntry> selectedEntries() {
        List<ScreenshotEntry> list = new ArrayList<>();
        for (ScreenshotEntry e : visible) {
            if (selection.contains(e.path)) {
                list.add(e);
            }
        }
        return list;
    }

    /**
     * Called by the viewer and by the delete dialog. Returns how many files were deleted, or (to the trash) how many
     * are on their way: those leave the lists straight away, the system moves them in the background, and any it
     * could not move come back with a refresh.
     */
    int deleteEntries(List<ScreenshotEntry> entries) {
        if (ScreenshotActions.deleteToTrash()) {
            List<Path> paths = new ArrayList<>();
            for (ScreenshotEntry e : entries) paths.add(e.path);
            // favorites are kept until the move is done: a screenshot that could not be moved keeps its star
            removeEntries(new ArrayList<>(entries), false);
            String trash = SystemActions.trashName();
            setStatus("Moving " + entries.size() + (entries.size() == 1 ? " screenshot" : " screenshots") + " to the " + trash + "...", false);
            net.minecraft.client.Minecraft mc = this.minecraft;
            SystemActions.async(() -> {
                List<Path> left = SystemActions.moveToTrash(paths);
                mc.execute(() -> {
                    List<Path> gone = new ArrayList<>(paths);
                    gone.removeAll(left);
                    Favorites.removed(gone);
                    int moved = gone.size();
                    if (left.isEmpty()) {
                        setStatus("Moved " + moved + (moved == 1 ? " screenshot" : " screenshots") + " to the " + trash, false);
                    } else {
                        setStatus("Moved " + moved + " to the " + trash + ", could not move " + left.size(), true);
                        refresh(); // the ones still there come back
                    }
                });
            });
            return entries.size();
        }
        int deleted = 0;
        int failed = 0;
        List<ScreenshotEntry> gone = new ArrayList<>();
        for (ScreenshotEntry e : entries) {
            try {
                Files.deleteIfExists(e.path);
                gone.add(e);
                deleted++;
            } catch (IOException ex) {
                failed++;
            }
        }
        removeEntries(gone, true);
        if (failed > 0) {
            setStatus("Deleted " + deleted + ", could not delete " + failed, true);
        } else {
            setStatus("Deleted " + deleted + (deleted == 1 ? " screenshot" : " screenshots"), false);
        }
        return deleted;
    }

    /** Takes screenshots that are gone (or going) out of the lists, the selection, favorites and the cache. */
    private void removeEntries(List<ScreenshotEntry> gone, boolean forgetFavorites) {
        List<Path> gonePaths = new ArrayList<>();
        for (ScreenshotEntry e : gone) {
            ThumbnailCache.forget(e);
            selection.remove(e.path);
            gonePaths.add(e.path);
        }
        if (forgetFavorites) Favorites.removed(gonePaths);
        all.removeAll(gone);
        afterDataChanged();
    }

    /** Renames a file on disk. Returns the new entry, already swapped into the lists. */
    ScreenshotEntry renameEntry(ScreenshotEntry entry, String newBaseName) throws IOException {
        String clean = SystemActions.sanitizeFileName(newBaseName);
        Path target = entry.path.resolveSibling(clean + entry.extension);
        if (!clean.equalsIgnoreCase(entry.baseName) && Files.exists(target)) {
            throw new IOException("A file with that name already exists");
        }
        Files.move(entry.path, target);
        Favorites.moved(entry.path, target);
        BasicFileAttributes attrs = Files.readAttributes(target, BasicFileAttributes.class);
        ScreenshotEntry renamed = new ScreenshotEntry(target, entry.relDir, attrs.size(), attrs.lastModifiedTime().toMillis());

        ThumbnailCache.forget(entry);
        int idx = all.indexOf(entry);
        if (idx >= 0) {
            all.set(idx, renamed);
        } else {
            all.add(renamed);
        }
        if (selection.remove(entry.path)) {
            selection.add(renamed.path);
        }
        afterDataChanged();
        setStatus("Renamed to " + renamed.fileName, false);
        return renamed;
    }

    /**
     * The editor saved a file: refresh its entry if it is already listed (overwritten original),
     * otherwise add it (new copy). Returns the fresh entry, or null if the file cannot be read.
     */
    ScreenshotEntry entrySaved(Path saved) {
        Path target = saved.toAbsolutePath().normalize();
        BasicFileAttributes attrs;
        try {
            attrs = Files.readAttributes(target, BasicFileAttributes.class);
        } catch (IOException ex) {
            return null;
        }
        ScreenshotEntry old = null;
        for (ScreenshotEntry e : all) {
            if (e.path.toAbsolutePath().normalize().equals(target)) {
                old = e;
                break;
            }
        }
        String relDir = "";
        Path dir = screenshotsDir.toAbsolutePath().normalize();
        Path parentDir = target.getParent();
        if (parentDir != null && parentDir.startsWith(dir)) {
            relDir = dir.relativize(parentDir).toString().replace('\\', '/');
        }
        ScreenshotEntry fresh = new ScreenshotEntry(old != null ? old.path : target, old != null ? old.relDir : relDir,
                attrs.size(), attrs.lastModifiedTime().toMillis());
        if (old != null) {
            ThumbnailCache.forget(old);
            all.set(all.indexOf(old), fresh);
            if (selection.remove(old.path)) {
                selection.add(fresh.path);
            }
        } else {
            all.add(fresh);
        }
        afterDataChanged();
        setStatus("Saved " + fresh.fileName, false);
        return fresh;
    }

    /** The viewer starred or un-starred a screenshot. */
    void favoritesChanged() {
        if (FAVORITES.equals(folder)) refilterOnShow = true;
    }

    /** The list the viewer walks through. Never replaced, only modified in place. */
    List<ScreenshotEntry> visibleEntries() {
        return visible;
    }

    private void afterDataChanged() {
        root = ScreenshotScanner.buildTree(all, root);
        pruneFolder();
        applyFilter();
    }

    void setStatus(String message, boolean error) {
        this.status = (error ? "\u00a7c" : "\u00a7a") + message;
        this.statusUntil = System.currentTimeMillis() + 4500;
    }

    // ================================================================== layout

    private void relayout() {
        if (this.width <= 0 || this.height <= 0) {
            return;
        }
        gridX = 0;
        gridY = HEADER_H;
        gridW = this.width;
        gridH = Math.max(10, this.height - HEADER_H - FOOTER_H);

        int usable = Math.max(16, gridW - PAD * 2 - SCROLLBAR_W);
        int target = THUMB_WIDTHS[sizeIndex];
        cols = Math.max(1, (usable + GAP) / (target + GAP));
        thumbW = Math.max(16, (usable - (cols - 1) * GAP) / cols);
        thumbH = thumbW * 9 / 16;
        cellH = thumbH + LABEL_H + GAP;

        rows.clear();
        labelCache.clear();
        // Section headers: one per subfolder when sorting by subfolder, one per day when sorting by date.
        boolean byFolder = sort == SortMode.FOLDER;
        boolean headers = byFolder || (groupByDay && sort.byDate());
        Object lastGroup = null;
        int y = PAD;
        int i = 0;
        while (i < visible.size()) {
            int j;
            if (headers) {
                ScreenshotEntry first = visible.get(i);
                Object group = byFolder ? first.relDir : first.date();
                if (!group.equals(lastGroup)) {
                    String label = byFolder ? folderHeader(first.relDir) : dayLabel(first.date());
                    rows.add(Row.header(label, y, DAY_HEADER_H));
                    y += DAY_HEADER_H;
                    lastGroup = group;
                }
                j = i;
                while (j < visible.size() && j - i < cols
                        && group.equals(byFolder ? visible.get(j).relDir : visible.get(j).date())) {
                    j++;
                }
            } else {
                j = Math.min(visible.size(), i + cols);
            }
            rows.add(Row.cells(i, j - i, y, cellH));
            y += cellH;
            i = j;
        }
        contentH = y + PAD;
        clampScroll();
    }

    private static String dayLabel(LocalDate day) {
        LocalDate today = LocalDate.now();
        if (day.equals(today)) return "Today";
        if (day.equals(today.minusDays(1))) return "Yesterday";
        return DAY_FORMAT.format(day);
    }

    private static String folderHeader(String relDir) {
        return relDir.isEmpty() ? "Top level" : relDir.replace("/", " / ");
    }

    private double maxScroll() {
        return Math.max(0, contentH - gridH);
    }

    private void clampScroll() {
        scroll = Math.max(0, Math.min(maxScroll(), scroll));
    }

    private int scrollbarThumbHeight() {
        if (contentH <= 0) return gridH;
        return Math.max(20, (int) ((long) gridH * gridH / Math.max(contentH, 1)));
    }

    /** Index of the first entry in the row at the top of the viewport, or 0. */
    private int firstVisibleIndex() {
        for (Row row : rows) {
            if (!row.header && row.y + row.h > scroll) {
                return row.start;
            }
        }
        return 0;
    }

    private void scrollToIndex(int index) {
        for (Row row : rows) {
            if (!row.header && index >= row.start && index < row.start + row.count) {
                scroll = row.y - PAD;
                clampScroll();
                return;
            }
        }
    }

    private void changeSize(int delta, boolean wrap) {
        int next = sizeIndex + delta;
        if (wrap) {
            next = (next + THUMB_WIDTHS.length) % THUMB_WIDTHS.length;
        } else {
            next = Math.max(0, Math.min(THUMB_WIDTHS.length - 1, next));
        }
        if (next == sizeIndex) {
            return;
        }
        int keep = firstVisibleIndex();
        sizeIndex = next;
        persistView();
        relayout();
        scrollToIndex(keep);
        updateButtons();
    }

    private void persistView() {
        ModConfig cfg = Shutterbug.config;
        if (cfg != null) {
            cfg.gallerySort = sort;
            cfg.galleryThumbnailSize = sizeIndex;
            cfg.galleryIncludeSubfolders = includeSub;
            cfg.galleryGroupByDate = groupByDay;
            cfg.save();
        }
    }

    private void updateButtons() {
        if (sortButton == null) {
            return;
        }
        folderButton.setMessage(Component.literal(folderLabel() + DropdownMenu.ARROW));
        sortButton.setMessage(Component.literal("Sort: " + sort.label + DropdownMenu.ARROW));
        sizeButton.setMessage(Component.literal("Size: " + SIZE_NAMES[sizeIndex]));
        subButton.setMessage(Component.literal("Subfolders: " + (includeSub ? "On" : "Off")));
        // only matters once a specific folder is picked ("All screenshots" always includes everything)
        FolderNode picked = folder == null || folder.isEmpty() ? null : findNode(root, folder);
        subButton.active = picked != null && !picked.children.isEmpty();
        dayButton.setMessage(Component.literal("By day: " + (groupByDay ? "On" : "Off")));
        dayButton.active = sort.byDate();

        String world = Shutterbug.getCurrentWorldName();
        worldButton.active = world != null && findNode(root, world) != null;

    }

    // ================================================================== actions

    private void selectCurrentWorld() {
        String world = Shutterbug.getCurrentWorldName();
        FolderNode node = world == null ? null : findNode(root, world);
        if (node != null) {
            folder = node.path;
            scroll = 0;
            applyFilter();
        }
    }

    private void refresh() {
        setStatus("Refreshing...", false);
        startScan();
    }

    private void openCurrentFolder() {
        final Path target = folder == null || folder.isEmpty() || folder.equals(FAVORITES)
                ? screenshotsDir : screenshotsDir.resolve(folder);
        SystemActions.async(() -> {
            try {
                Files.createDirectories(target);
            } catch (IOException ignored) {
            }
            SystemActions.open(target);
        });
    }

    private void deleteSelected() {
        confirmDelete(selectedEntries());
    }

    private void confirmDelete(List<ScreenshotEntry> list) {
        if (list.isEmpty()) {
            return;
        }
        int n = list.size();
        List<String> lines = new ArrayList<>();
        lines.add(n == 1 ? list.get(0).fileName : n + " screenshots will be "
                + (ScreenshotActions.deleteToTrash() ? "deleted." : "permanently deleted."));
        lines.add(ScreenshotActions.deleteNote(n));
        String heading = n == 1 ? "Delete this screenshot?" : "Delete " + n + " screenshots?";
        GalleryCompat.setScreen(this.minecraft, DialogScreen.confirm(this, heading, lines, "Delete", input -> {
            deleteEntries(list);
            return this;
        }));
    }

    private void renameSelected() {
        List<ScreenshotEntry> list = selectedEntries();
        if (list.size() != 1) {
            return;
        }
        ScreenshotEntry entry = list.get(0);
        GalleryCompat.setScreen(this.minecraft, ViewerScreen.renameDialog(this, this, entry, null));
    }

    private void openViewer(int index) {
        ctrlHeld = false;
        shiftHeld = false;
        GalleryCompat.setScreen(this.minecraft, new ViewerScreen(this, index));
    }

    /** Right-click menu for one thumbnail. Actions look the entry up again, in case the list changed meanwhile. */
    private void openContextMenu(int index, int mx, int my) {
        ScreenshotEntry e = visible.get(index);
        boolean inSelection = selection.contains(e.path);
        int selectedCount = inSelection ? selection.size() : 0;

        List<DropdownMenu.Option> options = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        java.util.function.BiConsumer<String, Runnable> add = (label, action) -> {
            options.add(new DropdownMenu.Option(label, null, 0));
            actions.add(action);
        };

        add.accept("View", () -> {
            int i = visible.indexOf(e);
            if (i >= 0) openViewer(i);
        });
        add.accept("Edit...", () -> EditorScreen.open(this.minecraft, e.path, this, (saved, overwrote) -> {
            entrySaved(saved);
            return this;
        }));
        add.accept("Copy image", () -> ScreenshotActions.copyImage(this.minecraft, e.path, this::setStatus));
        if (selectedCount == 2) {
            List<ScreenshotEntry> two = selectedEntries();
            add.accept("Compare the 2 selected", () -> GalleryCompat.setScreen(this.minecraft,
                    new CompareScreen(this, two.get(0), two.get(1))));
        }
        if (selectedCount > 1) {
            List<Path> paths = new ArrayList<>();
            for (ScreenshotEntry s : selectedEntries()) paths.add(s.path);
            add.accept("Upload " + selectedCount + " selected to " + Uploads.hostName() + "...",
                    () -> Uploads.uploadMany(this.minecraft, paths, this, this::setStatus));
            boolean allStarred = paths.stream().allMatch(Favorites::has);
            add.accept(allStarred ? "Remove " + selectedCount + " from favorites" : "Add " + selectedCount + " to favorites", () -> {
                Favorites.set(paths, !allStarred);
                setStatus((allStarred ? "Removed " : "Added ") + paths.size() + (allStarred ? " from" : " to") + " favorites", false);
                if (FAVORITES.equals(folder)) applyFilter();
            });
        } else {
            add.accept("Upload to " + Uploads.hostName() + "...", () -> Uploads.upload(this.minecraft, e.path, this, this::setStatus));
            boolean starred = Favorites.has(e.path);
            add.accept(starred ? "Remove from favorites" : "Add to favorites", () -> {
                Favorites.set(List.of(e.path), !starred);
                setStatus(starred ? "Removed from favorites" : "Added to favorites", false);
                if (FAVORITES.equals(folder)) applyFilter();
            });
        }
        add.accept("Copy file path", () -> {
            ScreenshotActions.copyPath(this.minecraft, e.path);
            setStatus("Copied file path", false);
        });
        add.accept("Show in folder", () -> ScreenshotActions.showInFolder(e.path));
        add.accept("Open in default app", () -> ScreenshotActions.openInDefaultApp(e.path));
        add.accept("Rename...", () -> GalleryCompat.setScreen(this.minecraft, ViewerScreen.renameDialog(this, this, e, null)));
        add.accept(inSelection ? "Deselect" : "Select", () -> {
            int i = visible.indexOf(e);
            if (i >= 0) toggleSelected(i);
        });
        if (selectedCount > 1) {
            options.add(new DropdownMenu.Option("Delete " + selectedCount + " selected...", null, 0, 0xFFFF6060));
            actions.add(this::deleteSelected);
        } else {
            options.add(new DropdownMenu.Option("Delete...", null, 0, 0xFFFF6060));
            actions.add(() -> confirmDelete(List.of(e)));
        }

        dropdown = DropdownMenu.atPoint(mx, my, options, i -> {
            closeDropdown();
            actions.get(i).run();
        });
        dropdown.layout(this.font, this.width, gridY, gridY + gridH);
    }

    private void toggleSelected(int index) {
        ScreenshotEntry e = visible.get(index);
        if (!selection.remove(e.path)) {
            selection.add(e.path);
        }
        anchor = index;
        updateButtons();
    }

    private void selectRange(int index, boolean keepExisting) {
        if (!keepExisting) {
            selection.clear();
        }
        int from = Math.min(anchor, index);
        int to = Math.max(anchor, index);
        for (int i = from; i <= to && i < visible.size(); i++) {
            selection.add(visible.get(i).path);
        }
        updateButtons();
    }

    private void selectAll() {
        for (ScreenshotEntry e : visible) {
            selection.add(e.path);
        }
        updateButtons();
    }

    // ================================================================== rendering

    @Override
    public void extractRenderState(GuiGraphicsExtractor g) {
        int mouseX = g.mouseX(), mouseY = g.mouseY(); // 26.4: the mouse and frame time come from the graphics
        float delta = g.partialTicks();
        pollScan();
        super.extractRenderState(g);

        // panels (never overlap a widget)
        GalleryCompat.fill(g, 0, gridY, this.width, gridY + gridH, 0xB0000000);
        GalleryCompat.fill(g, 0, gridY - 1, this.width, gridY, 0xFF000000);
        GalleryCompat.fill(g, 0, gridY + gridH, this.width, gridY + gridH + 1, 0xFF000000);

        GalleryCompat.text(g, this.font, this.title.getString(), PAD, 11, 0xFFFFFFFF, true);

        // while a dropdown is open the grid underneath should not react to the mouse
        int gridMouseX = dropdown != null ? -1 : mouseX;
        int gridMouseY = dropdown != null ? -1 : mouseY;
        ScreenshotEntry hovered = renderGrid(g, gridMouseX, gridMouseY);
        renderScrollbar(g);
        renderStatus(g);

        // Overlays go on a new layer: within one layer all text is drawn after all fills,
        // so without this the thumbnail labels would show through the popup's background.
        if (dropdown != null) {
            GalleryCompat.nextLayer(g);
            dropdown.render(g, this.font, mouseX, mouseY);
        } else if (hovered != null) {
            GalleryCompat.nextLayer(g);
            renderTooltip(g, hovered, mouseX, mouseY);
        }
    }

    private void renderStatus(GuiGraphicsExtractor g) {
        String text;
        if (status != null && System.currentTimeMillis() < statusUntil) {
            text = status;
        } else {
            if (scanning) {
                text = "Scanning...";
            } else {
                int n = visible.size();
                text = n + (n == 1 ? " screenshot" : " screenshots");
                if (!selection.isEmpty()) {
                    text += " - " + selection.size() + " selected (Delete key deletes them)";
                } else if (n > 0) {
                    text += " - Click to view, right-click for options, Ctrl+click to select";
                }
            }
            status = null;
        }
        int maxW = statusMaxX - PAD;
        int y = this.height - FOOTER_H + 11;
        GalleryCompat.text(g, this.font, Fmt.ellipsize(this.font, text, Math.max(0, maxW)), PAD, y, 0xFFCCCCCC, true);
    }

    private ScreenshotEntry renderGrid(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        ScreenshotEntry hovered = null;
        GalleryCompat.enableScissor(g, gridX + 1, gridY, gridX + gridW, gridY + gridH);

        if (visible.isEmpty()) {
            String msg;
            if (scanning) msg = "Scanning screenshots...";
            else if (all.isEmpty()) msg = "No screenshots yet - press F2 in game to take one";
            else msg = "No screenshots match the current filter";
            GalleryCompat.centeredText(g, this.font, msg, gridX + gridW / 2, gridY + gridH / 2 - 4, 0xFF999999, true);
        }

        boolean mouseInGrid = mouseX >= gridX && mouseX < gridX + gridW - SCROLLBAR_W
                && mouseY >= gridY && mouseY < gridY + gridH;
        int offset = (int) Math.round(scroll);
        for (Row row : rows) {
            int ry = gridY + row.y - offset;
            if (ry + row.h < gridY - cellH) continue;
            if (ry > gridY + gridH + cellH) break;
            boolean onScreen = ry + row.h > gridY && ry < gridY + gridH;

            if (row.header) {
                if (onScreen) {
                    GalleryCompat.text(g, this.font, row.label, gridX + PAD, ry + 4, 0xFFFFFFFF, true);
                    int lineX = gridX + PAD + this.font.width(row.label) + 6;
                    GalleryCompat.fill(g, lineX, ry + 8, gridX + gridW - PAD - SCROLLBAR_W, ry + 9, 0xFF404040);
                }
                continue;
            }
            for (int k = 0; k < row.count; k++) {
                ScreenshotEntry e = visible.get(row.start + k);
                // requesting also covers one row above/below the viewport so scrolling feels instant
                ThumbnailCache.Thumb thumb = ThumbnailCache.request(e);
                if (!onScreen) continue;
                int cx = gridX + PAD + k * (thumbW + GAP);
                boolean over = mouseInGrid && mouseX >= cx && mouseX < cx + thumbW
                        && mouseY >= ry && mouseY < ry + thumbH + LABEL_H;
                if (over) hovered = e;
                drawCell(g, e, thumb, cx, ry, over, selection.contains(e.path));
            }
        }
        GalleryCompat.disableScissor(g);
        return hovered;
    }

    private void drawCell(GuiGraphicsExtractor g, ScreenshotEntry e, ThumbnailCache.Thumb thumb,
                          int x, int y, boolean hovered, boolean selected) {
        GalleryCompat.fill(g, x, y, x + thumbW, y + thumbH, 0xFF1A1A1A);

        if (thumb.status == ThumbnailCache.Status.READY && thumb.textureId != null) {
            float s = Math.min(thumbW / (float) thumb.width, thumbH / (float) thumb.height);
            int dw = Math.max(1, Math.round(thumb.width * s));
            int dh = Math.max(1, Math.round(thumb.height * s));
            GalleryCompat.blit(g, thumb.textureId, x + (thumbW - dw) / 2, y + (thumbH - dh) / 2, dw, dh,
                    thumb.width, thumb.height);
        } else if (thumb.status == ThumbnailCache.Status.FAILED) {
            GalleryCompat.centeredText(g, this.font, "?", x + thumbW / 2, y + thumbH / 2 - 4, 0xFFFF6666, false);
        } else {
            GalleryCompat.centeredText(g, this.font, "...", x + thumbW / 2, y + thumbH / 2 - 4, 0xFF777777, false);
        }

        if (selected) {
            GalleryCompat.fill(g, x, y, x + thumbW, y + thumbH, 0x405599FF);
            GalleryCompat.outline(g, x - 1, y - 1, thumbW + 2, thumbH + 2, 0xFF5599FF);
            GalleryCompat.outline(g, x, y, thumbW, thumbH, 0xFF5599FF);
            GalleryCompat.fill(g, x + 3, y + 3, x + 11, y + 11, 0xFF5599FF);
            GalleryCompat.outline(g, x + 3, y + 3, 8, 8, 0xFFFFFFFF);
        } else if (hovered) {
            GalleryCompat.outline(g, x, y, thumbW, thumbH, 0xFFFFFFFF);
        }

        if (Favorites.has(e.path)) {
            GalleryCompat.text(g, this.font, "\u2605", x + thumbW - 10, y + 3, 0xFFFFD040, true);
        }
        // panoramas (2:1 in the panorama folder) get a small 360 badge
        if (e.isPanorama() && thumb.status == ThumbnailCache.Status.READY && Math.abs(thumb.width - 2 * thumb.height) <= 2) {
            int bw = this.font.width("360\u00b0") + 4;
            GalleryCompat.fill(g, x + 2, y + 2, x + 2 + bw, y + 12, 0xC0000000);
            GalleryCompat.text(g, this.font, "360\u00b0", x + 4, y + 3, 0xFF80D0FF, false);
        }

        String label = labelCache.computeIfAbsent(e, k -> Fmt.ellipsize(this.font, k.baseName, thumbW));
        GalleryCompat.text(g, this.font, label, x, y + thumbH + 2, hovered || selected ? 0xFFFFFFFF : 0xFFA0A0A0, false);
    }

    private void renderScrollbar(GuiGraphicsExtractor g) {
        double max = maxScroll();
        if (max <= 0) {
            return;
        }
        int trackX = gridX + gridW - SCROLLBAR_W + 1;
        int thumbHt = scrollbarThumbHeight();
        int thumbY = gridY + (int) Math.round((gridH - thumbHt) * (scroll / max));
        GalleryCompat.fill(g, trackX, gridY, trackX + 4, gridY + gridH, 0x40000000);
        GalleryCompat.fill(g, trackX, thumbY, trackX + 4, thumbY + thumbHt, draggingScrollbar ? 0xFFD0D0D0 : 0xFF909090);
    }

    private void renderTooltip(GuiGraphicsExtractor g, ScreenshotEntry e, int mouseX, int mouseY) {
        String[] lines = {
                e.fileName,
                Fmt.dateTime(e.modified),
                Fmt.size(e.size) + (e.relDir.isEmpty() ? "" : "  -  " + e.relDir)
        };
        int w = 0;
        for (String s : lines) {
            w = Math.max(w, this.font.width(s));
        }
        w += 8;
        int h = lines.length * 11 + 5;
        int x = mouseX + 10;
        int y = mouseY + 10;
        if (x + w > this.width - 2) x = mouseX - w - 6;
        if (y + h > this.height - 2) y = this.height - h - 2;
        x = Math.max(2, x);
        y = Math.max(2, y);
        GalleryCompat.fill(g, x, y, x + w, y + h, 0xF0100018);
        GalleryCompat.outline(g, x, y, w, h, 0xFF5040A0);
        for (int i = 0; i < lines.length; i++) {
            GalleryCompat.text(g, this.font, lines[i], x + 4, y + 3 + i * 11, i == 0 ? 0xFFFFFFFF : 0xFFBBBBBB, false);
        }
    }

    // ================================================================== input

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        double mx = GalleryCompat.mouseX(event);
        double my = GalleryCompat.mouseY(event);

        // An open dropdown gets the click first. Clicking its own button again closes it (handled by the
        // button), and clicking anywhere else just closes it without also clicking what is underneath.
        if (dropdown != null) {
            if (folderButton.isMouseOver(mx, my) || sortButton.isMouseOver(mx, my)) {
                // same button: its handler closes the list; the other button: switch straight to that list
                return super.mouseClicked(event, doubleClick);
            }
            boolean right = GalleryCompat.isRightClick(event);
            if (GalleryCompat.isLeftClick(event) && dropdown.click(mx, my)) {
                return true;
            }
            closeDropdown();
            // a right-click somewhere else opens a fresh menu there; any other click just closes this one
            if (!right) {
                return true;
            }
        }

        if (super.mouseClicked(event, doubleClick)) {
            return true;
        }
        int mods = GalleryCompat.mods(event);
        ctrlHeld = GalleryCompat.ctrl(mods);
        shiftHeld = GalleryCompat.shift(mods);

        if (my < gridY || my >= gridY + gridH) {
            return false;
        }
        return clickGrid(mx, my, GalleryCompat.isLeftClick(event), GalleryCompat.isRightClick(event));
    }

    private boolean clickGrid(double mx, double my, boolean left, boolean right) {
        // scrollbar
        if (left && maxScroll() > 0 && mx >= gridX + gridW - SCROLLBAR_W - 2) {
            int thumbHt = scrollbarThumbHeight();
            int thumbY = gridY + (int) Math.round((gridH - thumbHt) * (scroll / maxScroll()));
            if (my >= thumbY && my < thumbY + thumbHt) {
                dragGrab = my - thumbY;
            } else {
                dragGrab = thumbHt / 2.0;
                dragScrollbarTo(my);
            }
            draggingScrollbar = true;
            return true;
        }

        int index = entryIndexAt(mx, my);
        if (index < 0) {
            if (left && !ctrlHeld && !shiftHeld && !selection.isEmpty()) {
                selection.clear();
                updateButtons();
            }
            return true;
        }
        // plain left click opens the large view, right-click opens the menu,
        // Ctrl+click selects, Shift+click selects a range
        if (right) {
            openContextMenu(index, (int) mx, (int) my);
            return true;
        }
        if (left && ctrlHeld) {
            toggleSelected(index);
            return true;
        }
        if (left && shiftHeld && anchor >= 0) {
            selectRange(index, false);
            return true;
        }
        if (left) {
            openViewer(index);
            return true;
        }
        return false;
    }

    private int entryIndexAt(double mx, double my) {
        int offset = (int) Math.round(scroll);
        for (Row row : rows) {
            int ry = gridY + row.y - offset;
            if (my < ry || my >= ry + row.h) continue;
            if (row.header) return -1;
            double localX = mx - (gridX + PAD);
            if (localX < 0) return -1;
            int k = (int) (localX / (thumbW + GAP));
            if (k >= row.count) return -1;
            if (localX - k * (thumbW + GAP) >= thumbW) return -1;
            if (my - ry >= thumbH + LABEL_H) return -1;
            return row.start + k;
        }
        return -1;
    }

    private void dragScrollbarTo(double my) {
        double range = gridH - scrollbarThumbHeight();
        if (range <= 0) return;
        scroll = (my - gridY - dragGrab) / range * maxScroll();
        clampScroll();
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (draggingScrollbar) {
            dragScrollbarTo(GalleryCompat.mouseY(event));
            return true;
        }
        return super.mouseDragged(event, dx, dy);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        if (draggingScrollbar) {
            draggingScrollbar = false;
            return true;
        }
        return super.mouseReleased(event);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (dropdown != null) {
            if (dropdown.contains(mouseX, mouseY)) {
                dropdown.scrollBy(scrollY);
            }
            return true;
        }
        if (super.mouseScrolled(mouseX, mouseY, scrollX, scrollY)) {
            return true;
        }
        if (mouseY < gridY || mouseY >= gridY + gridH) {
            return false;
        }
        if (ctrlHeld) {
            changeSize(scrollY > 0 ? 1 : -1, false);
            return true;
        }
        scroll -= scrollY * Math.max(24, cellH * 0.7);
        clampScroll();
        return true;
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        int key = GalleryCompat.key(event);
        int mods = GalleryCompat.mods(event);
        if (GalleryCompat.isCtrlKey(key)) ctrlHeld = true;
        if (GalleryCompat.isShiftKey(key)) shiftHeld = true;

        if (dropdown != null && key == InputConstants.KEY_ESCAPE) {
            closeDropdown();
            return true;
        }

        if (searchBox != null && searchBox.isFocused()) {
            if (key == InputConstants.KEY_ESCAPE) {
                this.setFocused(null);
                return true;
            }
            return super.keyPressed(event);
        }

        boolean ctrl = GalleryCompat.ctrl(mods) || ctrlHeld;
        switch (key) {
            case InputConstants.KEY_ESCAPE:
                if (!selection.isEmpty()) {
                    selection.clear();
                    updateButtons();
                    return true;
                }
                break;
            case InputConstants.KEY_A:
                if (ctrl) {
                    selectAll();
                    return true;
                }
                break;
            case InputConstants.KEY_F:
                if (ctrl && searchBox != null) {
                    this.setFocused(searchBox);
                    return true;
                }
                break;
            case InputConstants.KEY_R:
                if (ctrl) {
                    refresh();
                    return true;
                }
                break;
            case InputConstants.KEY_F5:
                refresh();
                return true;
            case InputConstants.KEY_F2:
                renameSelected();
                return true;
            case InputConstants.KEY_DELETE:
                deleteSelected();
                return true;
            case InputConstants.KEY_PAGEUP:
                scroll -= gridH * 0.9;
                clampScroll();
                return true;
            case InputConstants.KEY_PAGEDOWN:
                scroll += gridH * 0.9;
                clampScroll();
                return true;
            case InputConstants.KEY_HOME:
                scroll = 0;
                return true;
            case InputConstants.KEY_END:
                scroll = maxScroll();
                return true;
            default:
                break;
        }
        return super.keyPressed(event);
    }

    @Override
    public boolean keyReleased(KeyEvent event) {
        int key = GalleryCompat.key(event);
        if (GalleryCompat.isCtrlKey(key)) ctrlHeld = false;
        if (GalleryCompat.isShiftKey(key)) shiftHeld = false;
        return super.keyReleased(event);
    }
}
