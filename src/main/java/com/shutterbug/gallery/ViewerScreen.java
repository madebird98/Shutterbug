package com.shutterbug.gallery;

import com.shutterbug.Tips;

import com.mojang.blaze3d.platform.NativeImage;
import com.shutterbug.metadata.PngText;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import com.mojang.blaze3d.platform.InputConstants;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * Full-size screenshot viewer, opened by clicking a thumbnail. Mouse wheel zooms towards the cursor,
 * drag pans, left/right arrow keys (or A/D) move through the gallery's current list, double-click
 * toggles fit / 100%. Esc or the X button goes back to the gallery.
 */
public class ViewerScreen extends Screen {
    private static final int TOP_H = 24;
    private static final int BOTTOM_H = 28;
    private static final int PAD = 6;
    private static final int NAV_ZONE = 48;
    /** Deepest zoom: one image pixel covers this many real screen pixels. */
    private static final double MAX_SCREEN_PX_PER_IMAGE_PX = 64.0;
    private static final double ZOOM_STEP = 1.25;
    private static final AtomicInteger TEXTURE_COUNTER = new AtomicInteger();

    private final GalleryScreen gallery;
    /** Where Esc / X goes: the gallery, or straight back to the game when opened from the chat message. */
    private final Screen closeTo;
    private final List<ScreenshotEntry> list;
    private int index;

    private Identifier fullTexture;
    /** The 360 degree view, for panoramas (null otherwise). */
    private PanoramaView pano;
    private boolean panoFlat; // a panorama shown as the flat image instead
    private int imgW;
    private int imgH;
    private boolean loading;
    private String loadError;
    private int loadToken;
    /** Text stored in the PNG (coordinates, day, ...), shown in the Info panel. */
    private Map<String, String> metadata = Map.of();
    /** Set while showing a file the gallery's scan has not delivered yet (see the Path constructor). */
    private ScreenshotEntry pendingEntry;

    private double zoom = 1.0;
    private double panX;
    private double panY;
    private boolean showInfo;
    private boolean dragging;
    private String status;
    private long statusUntil;

    private Button prevButton;
    private Button starButton;
    private Button tpButton;     // under the Info panel, when the screenshot knows where it was taken
    private Button titleButton;  // top left, for panoramas
    private int infoBottom;
    private Boolean starShown; // what the star button shows now, to update it only on change
    private Button nextButton;
    private Button zoomOutButton;
    private Button zoomInButton;
    private Button fitButton;

    public ViewerScreen(GalleryScreen gallery, int index) {
        this(gallery, index, gallery);
    }

    public ViewerScreen(GalleryScreen gallery, int index, Screen closeTo) {
        super(Component.literal("Screenshot"));
        this.gallery = gallery;
        this.closeTo = closeTo;
        this.list = gallery.visibleEntries();
        this.index = Math.max(0, Math.min(index, list.size() - 1));
    }

    /**
     * Shows one file right away, before the gallery has finished scanning (opened from the chat message).
     * Moving to other screenshots works as soon as the scan is in.
     */
    ViewerScreen(GalleryScreen gallery, Path file, Screen closeTo) {
        super(Component.literal("Screenshot"));
        this.gallery = gallery;
        this.closeTo = closeTo;
        this.list = gallery.visibleEntries();
        this.index = 0;
        this.pendingEntry = entryFor(file);
    }

    private static ScreenshotEntry entryFor(Path file) {
        Path p = file.toAbsolutePath().normalize();
        long size = 0;
        long modified = 0;
        try {
            java.nio.file.attribute.BasicFileAttributes a =
                    Files.readAttributes(p, java.nio.file.attribute.BasicFileAttributes.class);
            size = a.size();
            modified = a.lastModifiedTime().toMillis();
        } catch (IOException ignored) {
        }
        String relDir = "";
        Path dir = ScreenshotScanner.screenshotsDir().toAbsolutePath().normalize();
        Path parent = p.getParent();
        if (parent != null && parent.startsWith(dir)) {
            relDir = dir.relativize(parent).toString().replace('\\', '/');
        }
        return new ScreenshotEntry(p, relDir, size, modified);
    }

    @Override
    public void tick() {
        super.tick();
        if (pendingEntry != null && gallery.pollScanDone()) {
            // the scan is in: find the same file in the full list and carry on from there
            Path target = pendingEntry.path;
            for (int i = 0; i < list.size(); i++) {
                if (list.get(i).path.toAbsolutePath().normalize().equals(target)) {
                    index = i;
                    pendingEntry = null; // same file, so the loaded image stays on screen
                    break;
                }
            }
            updateButtons();
        }
    }

    // ================================================================== dialogs shared with the gallery

    /** Rename dialog. Used by this viewer and by the gallery (F2). */
    static DialogScreen renameDialog(Screen parent, GalleryScreen gallery, ScreenshotEntry entry,
                                     Consumer<ScreenshotEntry> onRenamed) {
        return DialogScreen.prompt(parent, "Rename screenshot", entry.baseName, "Rename",
                text -> {
                    String clean = SystemActions.sanitizeFileName(text);
                    if (clean.isEmpty()) return "Name cannot be empty";
                    if (clean.equals(entry.baseName)) return ""; // unchanged: disabled, no message
                    if (!clean.equalsIgnoreCase(entry.baseName)
                            && Files.exists(entry.path.resolveSibling(clean + entry.extension))) {
                        return "A file with that name already exists";
                    }
                    return null;
                },
                text -> {
                    try {
                        ScreenshotEntry renamed = gallery.renameEntry(entry, text);
                        if (onRenamed != null) onRenamed.accept(renamed);
                    } catch (IOException ex) {
                        gallery.setStatus("Rename failed: " + ex.getMessage(), true);
                    }
                    // if the renamed file dropped out of the filtered list there is nothing left to show here
                    return gallery.visibleEntries().isEmpty() ? gallery : null;
                });
    }

    // ================================================================== lifecycle

    private ScreenshotEntry current() {
        if (pendingEntry != null) return pendingEntry;
        return index >= 0 && index < list.size() ? list.get(index) : null;
    }

    /** Number of screenshots the arrows move through (1 until the scan is in). */
    private int count() {
        return pendingEntry != null ? 1 : list.size();
    }

    @Override
    protected void init() {
        // top right: close (back to the gallery) and info
        this.addRenderableWidget(Button.builder(Component.literal("✕"), b -> onClose())
                .tooltip(Tips.of("Close (Esc)"))
                .bounds(this.width - PAD - 20, 2, 20, 20).build());
        this.addRenderableWidget(Button.builder(Component.literal("Info"), b -> showInfo = !showInfo)
                .bounds(this.width - PAD - 20 - 3 - 44, 2, 44, 20).build());
        // added as a widget only (not drawn with the others): it is drawn after the Info panel, see below
        tpButton = this.addWidget(Button.builder(Component.literal("Copy /tp"), b -> copyTp())
                .tooltip(Tips.of(
                        "Copy a command that takes you to where this screenshot was taken, facing the same way "
                                + "(needs cheats or operator)"))
                .bounds(8, 0, 70, 20).build());
        tpButton.setVisible(false);
        titleButton = this.addRenderableWidget(Button.builder(Component.empty(), b -> toggleTitleScreen())
                .tooltip(Tips.of("Use this panorama as the background of the title screen"))
                .bounds(PAD, 2, 96, 20).build());
        titleButton.setVisible(false);
        starButton = this.addRenderableWidget(Button.builder(Component.literal("\u2606"), b -> toggleFavorite())
                .tooltip(Tips.of("Favorite (S)"))
                .bounds(this.width - PAD - 20 - 3 - 44 - 3 - 20, 2, 20, 20).build());
        starShown = null;

        int by = this.height - BOTTOM_H + 4;
        int x = PAD;
        prevButton = this.addRenderableWidget(Button.builder(Component.literal("<"), b -> go(-1))
                .tooltip(Tips.of("Previous (Left arrow)"))
                .bounds(x, by, 20, 20).build());
        x += 23;
        nextButton = this.addRenderableWidget(Button.builder(Component.literal(">"), b -> go(1))
                .tooltip(Tips.of("Next (Right arrow)"))
                .bounds(x, by, 20, 20).build());
        x += 23 + 6;
        zoomOutButton = this.addRenderableWidget(Button.builder(Component.literal("-"), b -> zoomCentered(1 / ZOOM_STEP))
                .tooltip(Tips.of("Zoom out (scroll down / -)"))
                .bounds(x, by, 20, 20).build());
        x += 23;
        zoomInButton = this.addRenderableWidget(Button.builder(Component.literal("+"), b -> zoomCentered(ZOOM_STEP))
                .tooltip(Tips.of("Zoom in (scroll up / +)"))
                .bounds(x, by, 20, 20).build());
        x += 23 + 6;

        int n = 7;
        int gap = 3;
        // leave room on the right for the zoom percentage
        int bw = Math.max(20, Math.min(80, (this.width - PAD - 40 - x - gap * (n - 1)) / n));
        fitButton = this.addRenderableWidget(Button.builder(Component.literal("100%"), b -> toggleFit())
                .bounds(x, by, bw, 20).build());
        x += bw + gap;
        this.addRenderableWidget(Button.builder(Component.literal("Edit"), b -> edit())
                .tooltip(Tips.of("Crop or draw on this screenshot (E)"))
                .bounds(x, by, bw, 20).build());
        x += bw + gap;
        this.addRenderableWidget(Button.builder(Component.literal("Rename"), b -> rename())
                .bounds(x, by, bw, 20).build());
        x += bw + gap;
        this.addRenderableWidget(Button.builder(Component.literal("Open"), b -> openExternal())
                .bounds(x, by, bw, 20).build());
        x += bw + gap;
        this.addRenderableWidget(Button.builder(Component.literal("Copy"), b -> copyToClipboard())
                .bounds(x, by, bw, 20).build());
        x += bw + gap;
        this.addRenderableWidget(Button.builder(Component.literal("Upload"), b -> upload())
                .tooltip(Tips.of("Upload and copy the link (U)"))
                .bounds(x, by, bw, 20).build());
        x += bw + gap;
        this.addRenderableWidget(Button.builder(Component.literal("Delete"), b -> confirmDelete())
                .bounds(x, by, bw, 20).build());

        if (fullTexture == null && !loading && loadError == null && current() != null) {
            loadCurrent();
        }
        updateButtons();
    }

    @Override
    public void removed() {
        loadToken++;
        loading = false;
        loadError = null;
        releaseTexture();
        super.removed();
    }

    @Override
    public void onClose() {
        GalleryCompat.setScreen(this.minecraft, closeTo);
    }

    private void updateButtons() {
        if (prevButton == null) return;
        boolean many = count() > 1;
        prevButton.active = many;
        nextButton.active = many;
        fitButton.active = fullTexture != null;
        fitButton.setMessage(Component.literal(pano != null ? (panoFlat ? "360\u00b0" : "Flat") : zoom > 1.001 ? "Fit" : "100%"));
        if (in360()) {
            zoomOutButton.active = pano.fov() < PanoramaView.MAX_FOV - 0.01f;
            zoomInButton.active = pano.fov() > PanoramaView.MIN_FOV + 0.01f;
            return;
        }
        zoomOutButton.active = fullTexture != null && zoom > 1.001;
        zoomInButton.active = fullTexture != null && zoom < maxZoom() - 0.001;
    }

    // ================================================================== loading

    private void releaseTexture() {
        if (fullTexture != null) {
            GalleryCompat.releaseTexture(fullTexture);
            fullTexture = null;
        }
        if (pano != null) {
            pano.close();
            pano = null;
        }
    }

    private void loadCurrent() {
        releaseTexture();
        ScreenshotEntry entry = current();
        if (entry == null) return;
        loadError = null;
        loading = true;
        metadata = Map.of();
        zoom = 1.0;
        panX = 0;
        panY = 0;
        final int token = ++loadToken;
        final Minecraft mc = this.minecraft;
        SystemActions.async(() -> {
            NativeImage image = null;
            String error = null;
            Map<String, String> meta = Map.of();
            int[] panoPixels = null;
            try {
                byte[] bytes = Files.readAllBytes(entry.path);
                if (PngText.isPng(bytes)) meta = PngText.read(bytes);
                image = NativeImage.read(bytes);
                if (isPanorama(entry, meta, image.getWidth(), image.getHeight())) panoPixels = image.getPixels();
            } catch (Throwable t) {
                error = "Could not load image";
            }
            final NativeImage result = image;
            final String err = error;
            final Map<String, String> fm = meta;
            final int[] pp = panoPixels;
            mc.execute(() -> onLoaded(token, result, err, fm, pp));
        });
        updateButtons();
    }

    /** A 360 degree panorama: marked as one by the mod, or a 2:1 image in the panorama folder. */
    static boolean isPanorama(ScreenshotEntry entry, Map<String, String> meta, int w, int h) {
        if (com.shutterbug.capture.BigCapture.EQUIRECTANGULAR.equals(
                meta.get(com.shutterbug.capture.BigCapture.PANORAMA_KEY))) return true;
        return entry.isPanorama() && w == 2 * h;
    }

    private boolean in360() {
        return pano != null && !panoFlat;
    }

    private void onLoaded(int token, NativeImage image, String error, Map<String, String> meta, int[] panoPixels) {
        if (token != loadToken) {
            if (image != null) image.close(); // user already moved on
            return;
        }
        loading = false;
        metadata = meta;
        if (image == null) {
            loadError = error != null ? error : "Could not load image";
            return;
        }
        try {
            imgW = image.getWidth();
            imgH = image.getHeight();
            Identifier id = GalleryCompat.id("viewer/" + TEXTURE_COUNTER.incrementAndGet());
            boolean crisp = MetadataIndex.pixelShot(current())
                    || String.valueOf(meta != null ? meta.get(com.shutterbug.metadata.ScreenshotMetadata.SCREENSHOT_TYPE) : null)
                    .matches("Chat|Tooltip.*");
            GalleryCompat.registerTexture(id, image, !crisp);
            fullTexture = id;
            if (panoPixels != null) {
                pano = new PanoramaView(panoPixels, imgW, imgH);
                panoFlat = false;
            }
        } catch (Throwable t) {
            loadError = "Could not upload image";
        }
        updateButtons();
    }

    // ================================================================== navigation / transform

    private void go(int delta) {
        if (count() <= 1) return;
        index = ((index + delta) % list.size() + list.size()) % list.size();
        loadCurrent();
    }

    private void goTo(int target) {
        if (pendingEntry != null || list.isEmpty()) return;
        int clamped = Math.max(0, Math.min(list.size() - 1, target));
        if (clamped == index) return;
        index = clamped;
        loadCurrent();
    }

    private int viewTop() {
        return TOP_H;
    }

    private int viewBottom() {
        return this.height - BOTTOM_H;
    }

    private double centerX() {
        return this.width / 2.0;
    }

    private double centerY() {
        return (viewTop() + viewBottom()) / 2.0;
    }

    private double fitScale() {
        double availW = Math.max(16, this.width - 8);
        double availH = Math.max(16, viewBottom() - viewTop() - 8);
        return Math.min(availW / imgW, availH / imgH);
    }

    private double maxZoom() {
        if (imgW <= 0 || imgH <= 0) return 1.0;
        double screenPxPerImagePx = fitScale() * GalleryCompat.guiScale(this.minecraft);
        return Math.max(1.0, MAX_SCREEN_PX_PER_IMAGE_PX / screenPxPerImagePx);
    }

    /** Zoom factor at which one image pixel is one screen pixel. */
    private double pixelZoom() {
        return (1.0 / GalleryCompat.guiScale(this.minecraft)) / fitScale();
    }

    private void clampPan() {
        if (zoom <= 1.0001) {
            panX = 0;
            panY = 0;
            return;
        }
        double scale = fitScale() * zoom;
        double overflowX = Math.max(0, (imgW * scale - this.width) / 2.0);
        double overflowY = Math.max(0, (imgH * scale - (viewBottom() - viewTop())) / 2.0);
        panX = Math.max(-overflowX, Math.min(overflowX, panX));
        panY = Math.max(-overflowY, Math.min(overflowY, panY));
    }

    private void zoomAt(double factor, double mx, double my) {
        if (fullTexture == null) return;
        double fit = fitScale();
        double oldScale = fit * zoom;
        double newZoom = Math.max(1.0, Math.min(maxZoom(), zoom * factor));
        double newScale = fit * newZoom;
        double rx = mx - centerX();
        double ry = my - centerY();
        panX = rx - (rx - panX) * (newScale / oldScale);
        panY = ry - (ry - panY) * (newScale / oldScale);
        zoom = newZoom;
        clampPan();
        updateButtons();
    }

    private void zoomCentered(double factor) {
        if (in360()) {
            pano.zoom(factor > 1 ? 1 : -1);
            updateButtons();
            return;
        }
        zoomAt(factor, centerX(), centerY());
    }

    private void toggleFit() {
        if (fullTexture == null) return;
        if (pano != null) {
            // panoramas: switch between the 360 degree view and the flat image
            panoFlat = !panoFlat;
            zoom = 1.0;
            panX = 0;
            panY = 0;
            updateButtons();
            return;
        }
        if (zoom > 1.001) {
            zoom = 1.0;
            panX = 0;
            panY = 0;
        } else {
            double target = pixelZoom() < 1.05 ? 2.0 : pixelZoom();
            zoomAt(Math.min(maxZoom(), target) / zoom, centerX(), centerY());
        }
        updateButtons();
    }

    // ================================================================== actions

    private void setStatus(String message, boolean error) {
        status = (error ? "\u00a7c" : "\u00a7a") + message;
        statusUntil = System.currentTimeMillis() + 3500;
    }

    /** Rename / delete change the gallery's lists, so they wait for the first scan (a fraction of a second). */
    private boolean stillScanning() {
        if (pendingEntry == null) return false;
        setStatus("Still loading the screenshot list, try again in a moment", true);
        return true;
    }

    private void rename() {
        ScreenshotEntry entry = current();
        if (entry == null || stillScanning()) return;
        GalleryCompat.setScreen(this.minecraft, renameDialog(this, gallery, entry, renamed -> {
            int i = list.indexOf(renamed);
            if (i >= 0) {
                index = i;
            } else if (!list.isEmpty()) {
                index = Math.min(index, list.size() - 1);
            }
        }));
    }

    private void confirmDelete() {
        ScreenshotEntry entry = current();
        if (entry == null || stillScanning()) return;
        GalleryCompat.setScreen(this.minecraft, DialogScreen.confirm(this, "Delete this screenshot?",
                List.of(entry.fileName, ScreenshotActions.deleteNote(1)), "Delete", input -> {
                    gallery.deleteEntries(List.of(entry));
                    if (list.isEmpty()) {
                        return gallery;
                    }
                    index = Math.min(index, list.size() - 1); // the next screenshot slid into this slot
                    return this;
                }));
    }

    private void edit() {
        ScreenshotEntry entry = current();
        if (entry == null) return;
        EditorScreen.open(this.minecraft, entry.path, this, (saved, overwrote) -> {
            gallery.entrySaved(saved);
            showFile(saved);
            return this;
        });
    }

    /** Points the viewer at a file the editor just saved (the copy, or the overwritten original). */
    private void showFile(Path saved) {
        Path target = saved.toAbsolutePath().normalize();
        boolean found = false;
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).path.toAbsolutePath().normalize().equals(target)) {
                index = i;
                found = true;
                break;
            }
        }
        if (found) {
            pendingEntry = null;
        } else if (pendingEntry != null) {
            pendingEntry = entryFor(saved); // list not in yet: show the saved file on its own
        }
        index = Math.max(0, Math.min(index, list.size() - 1));
        // init() loads the image again when this screen is shown
        loadToken++;
        loading = false;
        loadError = null;
        releaseTexture();
    }

    private void openExternal() {
        ScreenshotEntry entry = current();
        if (entry == null) return;
        SystemActions.async(() -> SystemActions.open(entry.path));
    }

    /** "/execute in <dimension> run tp @s x y z yaw pitch" from the screenshot's hidden details, or null. */
    private String tpCommand() {
        String coords = metadata.get(com.shutterbug.metadata.ScreenshotMetadata.COORDINATES);
        if (coords == null) return null;
        String[] xyz = coords.split(",");
        if (xyz.length != 3) return null;
        StringBuilder cmd = new StringBuilder();
        String dimension = metadata.get(com.shutterbug.metadata.ScreenshotMetadata.DIMENSION);
        if (dimension != null && dimension.matches("[a-z0-9_.-]+:[a-z0-9_./-]+")) {
            cmd.append("/execute in ").append(dimension).append(" run tp @s");
        } else {
            cmd.append("/tp @s");
        }
        for (String c : xyz) {
            String v = c.trim();
            if (!v.matches("-?\\d+(\\.\\d+)?")) return null;
            cmd.append(' ').append(v);
        }
        // facing is stored like "South (yaw 12.3, pitch -4.5)"
        String facing = metadata.get(com.shutterbug.metadata.ScreenshotMetadata.FACING);
        if (facing != null) {
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("yaw (-?\\d+(?:\\.\\d+)?), pitch (-?\\d+(?:\\.\\d+)?)").matcher(facing);
            if (m.find()) cmd.append(' ').append(m.group(1)).append(' ').append(m.group(2));
        }
        return cmd.toString();
    }

    private void copyTp() {
        String cmd = tpCommand();
        if (cmd == null) return;
        this.minecraft.keyboardHandler.setClipboard(cmd);
        setStatus("Copied: " + cmd, false);
    }

    private void toggleTitleScreen() {
        ScreenshotEntry entry = current();
        if (entry == null || pano == null) return;
        boolean on = com.shutterbug.capture.TitlePanorama.isChosen(entry.path);
        try {
            com.shutterbug.capture.TitlePanorama.choose(this.minecraft, on ? null : entry.path);
            setStatus(on ? "The title screen uses the game's own background again" : "Title screen background set", false);
        } catch (Throwable t) {
            setStatus("Could not change the title screen background", true);
        }
    }

    private void toggleFavorite() {
        ScreenshotEntry entry = current();
        if (entry == null) return;
        boolean now = Favorites.toggle(entry.path);
        gallery.favoritesChanged();
        setStatus(now ? "Added to favorites" : "Removed from favorites", false);
    }

    private void upload() {
        ScreenshotEntry entry = current();
        if (entry == null) return;
        Uploads.upload(this.minecraft, entry.path, this, this::setStatus);
    }

    private void copyToClipboard() {
        ScreenshotEntry entry = current();
        if (entry == null) return;
        setStatus("Copying...", false);
        final Minecraft mc = this.minecraft;
        SystemActions.async(() -> {
            String error = SystemActions.copyImage(entry.path);
            mc.execute(() -> {
                if (error == null) setStatus("Copied image to clipboard", false);
                else setStatus(error, true);
            });
        });
    }

    // ================================================================== rendering

    @Override
    public void extractRenderState(GuiGraphicsExtractor g) {
        int mouseX = g.mouseX(), mouseY = g.mouseY(); // 26.4: the mouse and frame time come from the graphics
        float delta = g.partialTicks();
        ScreenshotEntry shown = current();
        if (tpButton != null) {
            tpButton.setVisible(showInfo && infoBottom > 0 && shown != null && tpCommand() != null);
            tpButton.setY(infoBottom + 4);
        }
        if (titleButton != null) {
            titleButton.setVisible(pano != null && shown != null);
            if (titleButton.isVisible()) {
                titleButton.setMessage(Component.literal(com.shutterbug.capture.TitlePanorama.isChosen(shown.path)
                        ? "Title screen: On" : "Title screen: Off"));
            }
        }
        super.extractRenderState(g);

        ScreenshotEntry entry = current();
        int top = viewTop();
        int bottom = viewBottom();

        GalleryCompat.fill(g, 0, top, this.width, bottom, 0xFF0B0B0B);
        GalleryCompat.fill(g, 0, top - 1, this.width, top, 0xFF000000);
        GalleryCompat.fill(g, 0, bottom, this.width, bottom + 1, 0xFF000000);

        if (entry == null) {
            GalleryCompat.centeredText(g, this.font, "No screenshots", this.width / 2, (top + bottom) / 2, 0xFF999999, true);
            return;
        }

        GalleryCompat.enableScissor(g, 0, top, this.width, bottom);
        drawImage(g, entry);
        GalleryCompat.disableScissor(g);

        // title
        int titleMax = this.width - 2 * (PAD + 20 + 3 + 44 + 3 + 20 + 6);
        boolean starred = Favorites.has(entry.path);
        if (starButton != null && !Boolean.valueOf(starred).equals(starShown)) {
            starShown = starred;
            starButton.setMessage(Component.literal(starred ? "\u00a7e\u2605" : "\u2606"));
        }
        String title = Fmt.ellipsize(this.font, (starred ? "\u00a7e\u2605\u00a7r " : "") + entry.fileName
                + (pendingEntry != null ? "" : "  (" + (index + 1) + "/" + list.size() + ")"), titleMax);
        GalleryCompat.centeredText(g, this.font, title, this.width / 2, 8, 0xFFFFFFFF, true);

        // navigation hints, only while the whole image is fitted (otherwise drags would hit them)
        if (count() > 1 && zoom <= 1.001 && !in360() && mouseY >= top && mouseY < bottom) {
            if (mouseX < NAV_ZONE) drawNavZone(g, 0, "<");
            else if (mouseX >= this.width - NAV_ZONE) drawNavZone(g, this.width - NAV_ZONE, ">");
        }

        if (in360()) {
            String z = "360\u00b0 view - drag to look around - " + Math.round(pano.fov()) + "\u00b0";
            GalleryCompat.text(g, this.font, z, this.width - PAD - this.font.width(z), bottom - 12, 0xFFAAAAAA, true);
        } else if (fullTexture != null) {
            String z = Math.round(fitScale() * zoom * GalleryCompat.guiScale(this.minecraft) * 100) + "%";
            GalleryCompat.text(g, this.font, z, this.width - PAD - this.font.width(z), bottom - 12, 0xFFAAAAAA, true);
        }
        if (status != null && System.currentTimeMillis() < statusUntil) {
            GalleryCompat.text(g, this.font, status, PAD, bottom - 12, 0xFFFFFFFF, true);
        }
        if (showInfo) {
            drawInfo(g, entry, top);
            if (tpButton != null && tpButton.isVisible()) {
                GalleryCompat.nextLayer(g);
                tpButton.extractRenderState(g);
            }
        }
    }

    private void drawImage(GuiGraphicsExtractor g, ScreenshotEntry entry) {
        if (in360()) {
            pano.draw(g, this.minecraft, 0, viewTop(), this.width, viewBottom() - viewTop());
            return;
        }
        double cx = centerX();
        double cy = centerY();
        if (fullTexture != null) {
            double scale = fitScale() * zoom;
            int dw = Math.max(1, (int) Math.round(imgW * scale));
            int dh = Math.max(1, (int) Math.round(imgH * scale));
            int x = (int) Math.round(cx + panX - dw / 2.0);
            int y = (int) Math.round(cy + panY - dh / 2.0);
            GalleryCompat.blit(g, fullTexture, x, y, dw, dh, imgW, imgH);
            return;
        }
        // placeholder: the gallery thumbnail, scaled up, while the full image loads
        ThumbnailCache.Thumb thumb = ThumbnailCache.request(entry);
        if (thumb.status == ThumbnailCache.Status.READY && thumb.textureId != null && loadError == null) {
            double availW = Math.max(16, this.width - 8);
            double availH = Math.max(16, viewBottom() - viewTop() - 8);
            double s = Math.min(availW / thumb.width, availH / thumb.height);
            int dw = Math.max(1, (int) Math.round(thumb.width * s));
            int dh = Math.max(1, (int) Math.round(thumb.height * s));
            GalleryCompat.blit(g, thumb.textureId, (int) Math.round(cx - dw / 2.0), (int) Math.round(cy - dh / 2.0),
                    dw, dh, thumb.width, thumb.height);
        }
        if (loadError != null) {
            GalleryCompat.centeredText(g, this.font, loadError, (int) cx, (int) cy - 4, 0xFFFF6666, true);
        } else if (loading) {
            GalleryCompat.centeredText(g, this.font, "Loading...", (int) cx, (int) cy - 4, 0xFFFFFFFF, true);
        }
    }

    private void drawNavZone(GuiGraphicsExtractor g, int x, String arrow) {
        GalleryCompat.fill(g, x, viewTop(), x + NAV_ZONE, viewBottom(), 0x50000000);
        GalleryCompat.centeredText(g, this.font, arrow, x + NAV_ZONE / 2, (viewTop() + viewBottom()) / 2 - 4, 0xFFFFFFFF, true);
    }

    private void drawInfo(GuiGraphicsExtractor g, ScreenshotEntry entry, int top) {
        int panelW = Math.min(320, this.width - 16);
        int textW = panelW - 10;
        List<String> lines = new ArrayList<>(List.of(
                "Name: " + entry.fileName,
                "Folder: " + (entry.relDir.isEmpty() ? "(screenshots)" : entry.relDir),
                "Resolution: " + (fullTexture != null ? imgW + " x " + imgH : "..."),
                "File size: " + Fmt.size(entry.size),
                "Modified: " + Fmt.dateTime(entry.modified),
                "Path: " + entry.path.toAbsolutePath()
        ));
        int pathLine = lines.size() - 1;
        com.shutterbug.upload.UploadHistory.Entry upload =
                com.shutterbug.upload.UploadHistory.get(entry.path);
        if (upload != null) {
            boolean same = com.shutterbug.upload.UploadHistory.current(entry.path) != null;
            lines.add(upload.host().label + ": " + upload.link
                    + (upload.expired() ? " (deleted by itself)" : same ? "" : " (older version)"));
        }
        int metaStart = -1;
        if (!metadata.isEmpty()) {
            metaStart = lines.size();
            for (Map.Entry<String, String> e : metadata.entrySet()) {
                lines.add(e.getKey() + ": " + e.getValue().replace('\n', ' '));
            }
        }
        int x = 8;
        int y = top + 6;
        int gapH = metaStart >= 0 ? 6 : 0;
        int buttonRoom = tpCommand() != null ? 24 : 0; // the Copy /tp button goes under the panel
        int maxLines = Math.max(1, (viewBottom() - y - 8 - gapH - 4 - buttonRoom) / 11);
        int shown = Math.min(lines.size(), maxLines);
        int h = shown * 11 + 8 + (metaStart >= 0 && metaStart < shown ? gapH : 0);
        GalleryCompat.fill(g, x, y, x + panelW, y + h, 0xD0000000);
        GalleryCompat.outline(g, x, y, panelW, h, 0xFF404040);
        infoBottom = y + h;
        int ly = y + 5;
        for (int i = 0; i < shown; i++) {
            if (i == metaStart) {
                GalleryCompat.fill(g, x + 5, ly + 1, x + panelW - 5, ly + 2, 0xFF404040);
                ly += gapH;
            }
            String line = i == pathLine
                    ? Fmt.ellipsizeStart(this.font, lines.get(i), textW)
                    : Fmt.ellipsize(this.font, lines.get(i), textW);
            int color = metaStart >= 0 && i >= metaStart ? 0xFFB8E0FF : 0xFFDDDDDD;
            GalleryCompat.text(g, this.font, line, x + 5, ly, color, false);
            ly += 11;
        }
    }

    // ================================================================== input

    private boolean inViewport(double my) {
        return my >= viewTop() && my < viewBottom();
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (super.mouseClicked(event, doubleClick)) {
            return true;
        }
        double mx = GalleryCompat.mouseX(event);
        double my = GalleryCompat.mouseY(event);
        if (!GalleryCompat.isLeftClick(event) || !inViewport(my)) {
            return false;
        }
        if (count() > 1 && zoom <= 1.001 && !in360()) {
            if (mx < NAV_ZONE) {
                go(-1);
                return true;
            }
            if (mx >= this.width - NAV_ZONE) {
                go(1);
                return true;
            }
        }
        if (doubleClick) {
            if (in360()) {
                pano.reset();
                updateButtons();
            } else {
                toggleFit();
            }
            return true;
        }
        dragging = true;
        return true;
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (dragging && in360()) {
            pano.drag(dx, dy, viewBottom() - viewTop());
            return true;
        }
        if (dragging && zoom > 1.001) {
            panX += dx;
            panY += dy;
            clampPan();
            return true;
        }
        return super.mouseDragged(event, dx, dy);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        dragging = false;
        return super.mouseReleased(event);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (super.mouseScrolled(mouseX, mouseY, scrollX, scrollY)) {
            return true;
        }
        if (inViewport(mouseY) && scrollY != 0 && in360()) {
            pano.zoom(scrollY);
            updateButtons();
            return true;
        }
        if (inViewport(mouseY) && scrollY != 0) {
            zoomAt(Math.pow(ZOOM_STEP, scrollY), mouseX, mouseY); // one notch = one +/- step
            return true;
        }
        return false;
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        int key = GalleryCompat.key(event);
        boolean ctrl = GalleryCompat.ctrl(GalleryCompat.mods(event));
        switch (key) {
            case InputConstants.KEY_LEFT:
            case InputConstants.KEY_A:
                go(-1);
                return true;
            case InputConstants.KEY_RIGHT:
            case InputConstants.KEY_D:
                go(1);
                return true;
            case InputConstants.KEY_HOME:
                goTo(0);
                return true;
            case InputConstants.KEY_END:
                goTo(list.size() - 1);
                return true;
            case InputConstants.KEY_UP:
            case InputConstants.KEY_EQUALS:
            case InputConstants.KEY_ADD:
                zoomCentered(ZOOM_STEP);
                return true;
            case InputConstants.KEY_DOWN:
            case InputConstants.KEY_MINUS:
            case GalleryCompat.KEY_NUMPAD_SUBTRACT:
                zoomCentered(1 / ZOOM_STEP);
                return true;
            case InputConstants.KEY_F:
            case InputConstants.KEY_0:
                toggleFit();
                return true;
            case InputConstants.KEY_I:
                showInfo = !showInfo;
                return true;
            case InputConstants.KEY_O:
                openExternal();
                return true;
            case InputConstants.KEY_E:
                edit();
                return true;
            case InputConstants.KEY_U:
                upload();
                return true;
            case InputConstants.KEY_S:
                toggleFavorite();
                return true;
            case InputConstants.KEY_C:
                if (ctrl) {
                    copyToClipboard();
                    return true;
                }
                break;
            case InputConstants.KEY_F2:
                rename();
                return true;
            case InputConstants.KEY_DELETE:
                confirmDelete();
                return true;
            case InputConstants.KEY_BACKSPACE:
                onClose();
                return true;
            default:
                break;
        }
        return super.keyPressed(event);
    }
}
