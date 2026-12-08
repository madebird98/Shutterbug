package com.shutterbug.capture;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.platform.Window;
import com.mojang.blaze3d.systems.RenderSystem;
import com.shutterbug.ModConfig;
import com.shutterbug.Shutterbug;
import com.shutterbug.gallery.ScreenshotActions;
import com.shutterbug.gallery.ScreenshotScanner;
import com.shutterbug.metadata.ScreenshotMetadata;
import com.shutterbug.photo.PhotoMode;
import net.minecraft.ChatFormatting;
import net.minecraft.client.CameraType;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Files;
import java.nio.file.Path;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * High-resolution screenshots and 360 degree panoramas.
 *
 * Both work like the game's own (unused) panorama capture: for one moment the window size and the main render
 * target are changed to the capture size, the world is rendered into it (without the HUD) and read back, then
 * everything is put back. High-res shots then go through the normal screenshot saving, so they get the same file
 * names, metadata, chat links and preview as F2 screenshots. Panoramas are rendered as six 90 degree views,
 * stitched into one 2:1 image and saved in the "panorama" folder.
 */
public final class BigCapture {
    public enum Kind {
        HIGH_RES("High-res screenshot"),
        PANORAMA("Panorama"),
        /** F2 with the HUD or hand switched off: the frame is drawn again without them. */
        NORMAL("Screenshot"),
        /** The clean screenshot key: never the HUD, hand or block outline. */
        CLEAN("Clean screenshot");

        final String label;

        Kind(String label) {
            this.label = label;
        }
    }

    private static final Logger LOG = LoggerFactory.getLogger("shutterbug");
    public static final String PANORAMA_DIR = "panorama";
    /** High-res screenshots go in this folder inside the world's folder (like "advancements"). */
    public static final String HIGH_RES_DIR = "high-res";
    /** Death screenshots go in this folder inside the world's folder. */
    public static final String DEATHS_DIR = "deaths";
    /** PNG text key that marks a panorama for the viewer. */
    public static final String PANORAMA_KEY = "Panorama";
    public static final String EQUIRECTANGULAR = "equirectangular";

    private static Kind pending;
    private static boolean pendingInPhotoMode; // asked for in photo mode: dropped if photo mode ends first
    private static Kind quick; // NORMAL / CLEAN: right away, without the delay or waiting for a high-res shot
    private static long dueAt;
    private static int countdownShown = -1;
    private static volatile boolean busy; // a panorama is still being stitched and saved
    /** Set while a high-res shot is rendered without the hand (see GameRendererMixin). */
    public static volatile boolean hideHand;
    /** Set while a frame is drawn for a capture: photo mode keeps its hints out of the picture. */
    public static volatile boolean capturing;
    /** Width / height the screenshot being taken is cropped to (photo mode's frame), or 0 (see ScreenshotMixin). */
    public static volatile double cropRatio;
    /** The part of the picture a screenshot being taken keeps, {x, y, width, height} in pixels, or null. */
    public static volatile int[] cropRect;
    /** Applied to the picture after cropRect (tooltip screenshots clear what is around the tooltip), or null. */
    public static volatile java.util.function.UnaryOperator<NativeImage> cropFilter;
    /** Chat screenshots go in this folder inside the world's folder. */
    public static final String CHAT_DIR = "chat";
    /** Tooltip screenshots go in this folder inside the world's folder. */
    public static final String TOOLTIPS_DIR = "tooltips";
    private static volatile long busySince;
    /** Most pixels rendered in one go (16384 x 16384, about 1 GB on the graphics card). */
    public static final long MAX_PIXELS = 16384L * 16384L;

    private BigCapture() {}

    /** The largest image side the graphics card can render. */
    public static int maxTextureSize() {
        try {
            return RenderSystem.getDevice().getDeviceInfo().limits().maxTextureSize();
        } catch (Throwable t) {
            return 16384;
        }
    }

    /**
     * Asks for a capture. It is taken on a coming tick, after the delay from the settings; in photo mode after
     * photo mode's own timer instead (also for normal screenshots, which otherwise are taken right away).
     */
    public static void request(Minecraft mc, Kind kind) {
        if (mc.level == null || mc.player == null) return;
        boolean photo = PhotoMode.active();
        int timer = photo ? PhotoMode.timerSeconds() : 0;
        if ((kind == Kind.NORMAL || kind == Kind.CLEAN) && timer == 0) {
            quick = kind;
            return;
        }
        if (busy && System.currentTimeMillis() - busySince > 120_000) busy = false; // never finished: give up on it
        if (pending != null || busy) {
            overlay(mc, "Still busy with the last capture", true);
            return;
        }
        ModConfig cfg = Shutterbug.config;
        int delay = photo ? timer : cfg != null ? ModConfig.CAPTURE_DELAYS[cfg.captureDelay] : 0;
        pending = kind;
        pendingInPhotoMode = photo;
        dueAt = System.currentTimeMillis() + delay * 1000L;
        countdownShown = -1;
    }

    private static String countdownLabel(Kind kind) {
        if (!pendingInPhotoMode) return kind.label;
        return kind == Kind.CLEAN || kind == Kind.NORMAL ? "Screenshot" : kind.label;
    }

    /** Called at the end of every client tick: counts down and takes the capture when it is due. */
    public static void tick(Minecraft mc) {
        if (quick != null) {
            Kind kind = quick;
            quick = null;
            if (mc.level != null && mc.player != null) takeAtWindowSize(mc, kind == Kind.NORMAL);
        }
        if (pending == null) return;
        if (mc.level == null || mc.player == null || pendingInPhotoMode && !PhotoMode.active()) {
            pending = null;
            return;
        }
        long left = dueAt - System.currentTimeMillis();
        if (left > 0) {
            int seconds = (int) Math.ceil(left / 1000.0);
            if (seconds != countdownShown) {
                countdownShown = seconds;
                overlay(mc, countdownLabel(pending) + " in " + seconds + "...", false);
            }
            return;
        }
        Kind kind = pending;
        pending = null;
        if (kind == Kind.HIGH_RES) {
            takeHighRes(mc);
        } else if (kind == Kind.PANORAMA) {
            takePanorama(mc);
        } else {
            takeAtWindowSize(mc, kind == Kind.NORMAL);
        }
    }

    /** The middle of the picture in the given shape (width / height); the original is closed. */
    public static NativeImage crop(NativeImage image, double ratio) {
        int w = image.getWidth(), h = image.getHeight();
        return crop(image, PhotoMode.frameRect(w, h, ratio));
    }

    /** The part {x, y, width, height} of the picture (kept inside it); the original is closed. */
    public static NativeImage crop(NativeImage image, int[] rect) {
        int w = image.getWidth(), h = image.getHeight();
        int x0 = Math.max(0, Math.min(w - 1, rect[0])), y0 = Math.max(0, Math.min(h - 1, rect[1]));
        int[] r = {x0, y0, Math.max(1, Math.min(w - x0, rect[2])), Math.max(1, Math.min(h - y0, rect[3]))};
        if (r[2] == w && r[3] == h) return image;
        NativeImage out = new NativeImage(r[2], r[3], false);
        image.copyRect(out, r[0], r[1], 0, 0, r[2], r[3], false, false);
        image.close();
        return out;
    }

    /**
     * Reads rect {x, y, width, height} of the game's picture as it is now (the last frame drawn) into ARGB pixels,
     * row by row. They arrive a moment later, when the graphics card has them ready; an empty array if they could
     * not be read. Chat and tooltip screenshots compare the picture with one taken without the chat or tooltip.
     */
    public static void readRegion(Minecraft mc, int[] r, java.util.function.Consumer<int[]> done) {
        readTexture(mc.gameRenderer.mainRenderTarget(), r, false, px -> done.accept(px != null ? px : new int[0]));
    }

    /**
     * Reads rect {x, y, width, height} of target (a canvas of the window's size) into ARGB pixels, row by row,
     * keeping its alpha. They arrive a moment later (null if they could not be read); the target is destroyed then.
     */
    public static void readTarget(RenderTarget target, int[] r, java.util.function.Consumer<int[]> done) {
        readTexture(target, r, true, done);
    }

    /**
     * Copies only rect {x, y, width, height} (top-left origin, in pixels) of target's picture from the graphics
     * card, not the whole window, and hands it over as ARGB pixels, row by row, once it is ready (null if it could
     * not be read). Parts of rect outside the target are left 0. destroy: the target is destroyed afterwards.
     */
    private static void readTexture(RenderTarget target, int[] r, boolean destroy, java.util.function.Consumer<int[]> done) {
        var texture = target.getColorTexture();
        int width = target.width, height = target.height;
        // the part of rect inside the target
        int x0 = Math.max(0, r[0]), y0 = Math.max(0, r[1]);
        int x1 = Math.min(width, r[0] + r[2]), y1 = Math.min(height, r[1] + r[3]);
        if (texture == null || x1 <= x0 || y1 <= y0) {
            if (destroy) target.destroyBuffers();
            done.accept(null);
            return;
        }
        int cw = x1 - x0, ch = y1 - y0;
        try {
            int block = texture.getFormat().blockSize();
            var device = RenderSystem.getDevice();
            var buffer = device.createBuffer(() -> "Shutterbug region", 9, (long) cw * ch * block);
            // the texture's rows go bottom to top: the region starts height - y1 rows up
            device.createCommandEncoder().copyTextureToBuffer(texture, buffer, 0L, 0, x0, height - y1, cw, ch);
            // read once the graphics card has done the copy
            RenderSystem.queueFencedTask(() -> {
                int[] px = null;
                try (var read = buffer.map(true, false)) {
                    var data = read.data();
                    px = new int[r[2] * r[3]];
                    for (int row = 0; row < ch; row++) {
                        int y = y1 - 1 - row - r[1]; // row 0 of the copy is the region's bottom row
                        for (int col = 0; col < cw; col++) {
                            int abgr = data.getInt((col + row * cw) * block);
                            px[y * r[2] + (x0 - r[0]) + col] =
                                    (abgr & 0xFF00FF00) | (abgr & 0xFF) << 16 | (abgr >> 16 & 0xFF);
                        }
                    }
                } catch (Throwable t) {
                    LOG.warn("Could not read part of the picture", t);
                    px = null;
                } finally {
                    buffer.close();
                    if (destroy) target.destroyBuffers();
                }
                done.accept(px);
            });
        } catch (Throwable t) {
            LOG.warn("Could not read part of the picture", t);
            if (destroy) target.destroyBuffers();
            done.accept(null);
        }
    }

    /**
     * Draws layer again on a see-through canvas of the window's size and reads rect of it (ARGB, the color multiplied
     * by its alpha, as drawing on see-through black leaves it). Nothing changes on screen. The pixels arrive a moment
     * later; null if they could not be read. Returns false if the canvas could not be made at all.
     */
    public static boolean drawAlone(Minecraft mc, FrameSplit.Layer layer, int[] r, java.util.function.Consumer<int[]> done) {
        com.mojang.blaze3d.pipeline.TextureTarget canvas = null;
        try {
            var main = mc.gameRenderer.mainRenderTarget();
            canvas = new com.mojang.blaze3d.pipeline.TextureTarget("Shutterbug canvas", main.width, main.height,
                    com.mojang.renderpearl.api.GpuFormat.RGBA8_UNORM, com.mojang.renderpearl.api.GpuFormat.D32_FLOAT);
            RenderSystem.getDevice().createCommandEncoder().clearColorAndDepthTextures(
                    canvas.getColorTexture(), new org.joml.Vector4f(0, 0, 0, 0), canvas.getDepthTexture(), 0.0);
            layer.drawInto(canvas);
            readTarget(canvas, r, done);
            return true;
        } catch (Throwable t) {
            LOG.warn("Could not draw on the canvas", t);
            if (canvas != null) canvas.destroyBuffers();
            done.accept(null);
            return false;
        }
    }

    /** One canvas pixel (color multiplied by alpha) as an ordinary ARGB pixel. */
    public static int unpremultiply(int c) {
        int a = c >>> 24;
        if (a == 0) return 0;
        int r = Math.min(255, ((c >> 16 & 255) * 255 + a / 2) / a);
        int g = Math.min(255, ((c >> 8 & 255) * 255 + a / 2) / a);
        int b = Math.min(255, ((c & 255) * 255 + a / 2) / a);
        return a << 24 | r << 16 | g << 8 | b;
    }

    /** The picture made factor times bigger with sharp pixels (each pixel becomes a square); the original is closed. */
    public static NativeImage enlarge(NativeImage image, int factor) {
        if (factor <= 1) return image;
        int w = image.getWidth(), h = image.getHeight();
        NativeImage out = new NativeImage(w * factor, h * factor, true);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int c = image.getPixel(x, y);
                for (int dy = 0; dy < factor; dy++) {
                    for (int dx = 0; dx < factor; dx++) out.setPixel(x * factor + dx, y * factor + dy, c);
                }
            }
        }
        image.close();
        return out;
    }

    // ================================================================== high resolution

    private static void takeHighRes(Minecraft mc) {
        ModConfig cfg = Shutterbug.config;
        int w = cfg.hugeWidth, h = cfg.hugeHeight;
        int max = maxTextureSize();
        if (w > max || h > max) {
            error("Too big for your graphics card: it can render up to " + max + " x " + max);
            return;
        }
        if ((long) w * h > MAX_PIXELS) {
            error("Too big: at most " + MAX_PIXELS / 1_000_000 + " million pixels (like 16384 x 16384)");
            return;
        }
        int scale = cfg.hugeSmooth && w * 2 <= max && h * 2 <= max && 4L * w * h <= MAX_PIXELS ? 2 : 1;
        String name;
        try {
            String world = worldFolder();
            String folder = world != null ? world + "/" + HIGH_RES_DIR : HIGH_RES_DIR;
            name = freeName(ScreenshotScanner.screenshotsDir(), folder, stamp() + "_" + w + "x" + h);
        } catch (Exception e) {
            error("Could not use the screenshot folder: " + e.getMessage());
            return;
        }
        if (cfg.hugeShowHud && mc.gui != null && mc.gui.hud != null) {
            mc.gui.hud.setOverlayMessage(Component.empty(), false); // the countdown would be in the picture
        }
        capture(mc, w, h, scale, cfg.hugeShowHud, cfg.hugeShowHand, false, name, "high-res screenshot");
    }

    /**
     * F2 with the HUD or hand switched off (normal = true, following the settings), or a clean screenshot
     * (nothing but the world). Same size and file name as an F2 screenshot.
     */
    private static void takeAtWindowSize(Minecraft mc, boolean normal) {
        ModConfig cfg = Shutterbug.config;
        boolean hud = normal && (cfg == null || cfg.screenshotShowHud);
        boolean hand = normal && (cfg == null || cfg.screenshotShowHand);
        Window window = mc.getWindow();
        // null name: the usual F2 file name and world folder (see ScreenshotMixin.onGetFile)
        capture(mc, window.getWidth(), window.getHeight(), 1, hud, hand, normal, null,
                normal ? "screenshot" : "clean screenshot");
    }

    /**
     * Draws one frame at w x h (times scale, which is then averaged back down) with or without the HUD, hand and
     * block outline, and saves it through the normal screenshot saving: metadata, chat links, preview.
     * name is the file inside the screenshots folder, or null for the usual F2 name.
     */
    private static void capture(Minecraft mc, int w, int h, int scale, boolean hud, boolean hand, boolean outline,
                                String name, String what) {
        Window window = mc.getWindow();
        RenderTarget target = mc.gameRenderer.mainRenderTarget();
        int oldW = window.getWidth(), oldH = window.getHeight(), oldGuiScale = window.getGuiScale();
        int rw = w * scale, rh = h * scale;
        boolean resized = rw != oldW || rh != oldH;
        try {
            capturing = true;
            cropRatio = PhotoMode.cropRatio();
            hideHand = !hand;
            mc.gameRenderer.setRenderBlockOutline(outline);
            if (resized) {
                window.setWidth(rw);
                window.setHeight(rh);
                target.resize(rw, rh);
            }
            if (hud) {
                // the whole frame with the HUD, scaled so it keeps its usual size compared to the picture
                if (resized) window.setGuiScale(Math.max(1, Math.round(oldGuiScale * rh / (float) Math.max(1, oldH))));
                mc.gameRenderer.update(DeltaTracker.ONE);
                mc.gameRenderer.extract(DeltaTracker.ONE, true);
                mc.gameRenderer.render();
            } else {
                renderWorld(mc);
            }
            Screenshot.grab(mc.gameDirectory, name, target, scale, message -> mc.execute(() -> ScreenshotActions.post(message)));
            submitGpuWork();
        } catch (Throwable t) {
            LOG.error("Capture failed: " + what, t);
            error("Could not take the " + what + ": " + describe(t));
        } finally {
            capturing = false;
            cropRatio = 0;
            hideHand = false;
            mc.gameRenderer.setRenderBlockOutline(true);
            if (resized) {
                window.setWidth(oldW);
                window.setHeight(oldH);
                window.setGuiScale(oldGuiScale);
                target.resize(oldW, oldH);
            }
        }
    }

    /**
     * Sends the drawing done so far to the graphics card, as the game does once at the end of every frame. A
     * capture draws extra frames in between, and some mods (Xaero's Minimap) move on to the next of their three GPU
     * buffers for each one: without this, a panorama's six views went round all three before anything was sent,
     * and the next use of a buffer waited on itself and crashed the game.
     */
    private static void submitGpuWork() {
        RenderSystem.getDevice().createCommandEncoder().submit();
    }

    private static void renderWorld(Minecraft mc) {
        mc.gameRenderer.update(DeltaTracker.ONE);
        mc.gameRenderer.extract(DeltaTracker.ONE, true);
        mc.gameRenderer.renderLevel();
    }

    // ================================================================== chat screenshots

    /**
     * A chat or tooltip screenshot (ChatShot, TooltipShot): the last frame drawn, cropped to rect {x, y, width,
     * height} in pixels, saved as &lt;world&gt;/&lt;folder&gt;/&lt;date&gt;[_&lt;filePart&gt;].png through the
     * normal saving (details with this type, chat message, preview).
     */
    public static void takeRegion(Minecraft mc, int[] rect, String folder, String filePart, String type) {
        takeRegion(mc, rect, folder, filePart, type, null);
    }

    /** As above; filter (if not null) is applied to the cropped picture before it is saved. */
    public static void takeRegion(Minecraft mc, int[] rect, String folder, String filePart, String type,
                                  java.util.function.UnaryOperator<NativeImage> filter) {
        String name;
        try {
            String world = worldFolder();
            String base = stamp() + (filePart == null || filePart.isEmpty() ? "" : "_" + filePart);
            name = freeName(ScreenshotScanner.screenshotsDir(), world != null ? world + "/" + folder : folder, base);
        } catch (Exception e) {
            error("Could not use the screenshot folder: " + e.getMessage());
            return;
        }
        Shutterbug.regionShotType = type; // read by the details while the picture is grabbed
        cropRect = rect;
        cropFilter = filter;
        try {
            Screenshot.grab(mc.gameDirectory, name, mc.gameRenderer.mainRenderTarget(), 1,
                    msg -> mc.execute(() -> ScreenshotActions.post(msg)));
        } catch (Throwable t) {
            LOG.error(type + " screenshot failed", t);
            error("Could not take the screenshot: " + describe(t));
        } finally {
            cropRect = null;
            cropFilter = null;
            Shutterbug.regionShotType = null;
        }
    }

    // ================================================================== death screenshots

    /**
     * The automatic death screenshot: the frame on screen with the death screen in it, or (withScreen false)
     * the world drawn again without it. Saved as &lt;world&gt;/deaths/&lt;date&gt;_&lt;how you died&gt;.png.
     */
    public static void takeDeath(Minecraft mc, String message, boolean withScreen) {
        String name;
        try {
            String player = mc.player != null ? mc.player.getName().getString() : "";
            String how = message.startsWith(player) ? message.substring(player.length()) : message;
            String part = Shutterbug.fileNamePart(how);
            String world = worldFolder();
            String folder = world != null ? world + "/" + DEATHS_DIR : DEATHS_DIR;
            name = freeName(ScreenshotScanner.screenshotsDir(), folder, stamp() + "_" + (part.isEmpty() ? "death" : part));
        } catch (Exception e) {
            error("Could not use the screenshot folder: " + e.getMessage());
            return;
        }
        Shutterbug.deathScreenshotMessage = message; // read by the metadata while the picture is grabbed
        try {
            if (withScreen) {
                Screenshot.grab(mc.gameDirectory, name, mc.gameRenderer.mainRenderTarget(), 1,
                        msg -> mc.execute(() -> ScreenshotActions.post(msg)));
            } else {
                Window window = mc.getWindow();
                capture(mc, window.getWidth(), window.getHeight(), 1, false, false, false, name, "death screenshot");
            }
        } catch (Throwable t) {
            LOG.error("Death screenshot failed", t);
            error("Could not take the death screenshot: " + describe(t));
        } finally {
            Shutterbug.deathScreenshotMessage = null;
        }
    }

    // ================================================================== event screenshots

    /** Event screenshots (EventShots), as F2 would take them: &lt;world&gt;/events/&lt;date&gt;_&lt;what&gt;.png. */
    public static final String EVENTS_DIR = "events";

    public static void takeEvent(Minecraft mc, String label, String filePart) {
        if (mc.level == null || mc.player == null) return;
        String name;
        try {
            String world = worldFolder();
            String folder = world != null ? world + "/" + EVENTS_DIR : EVENTS_DIR;
            String part = Shutterbug.fileNamePart(filePart.replace('_', ' '));
            name = freeName(ScreenshotScanner.screenshotsDir(), folder, stamp() + "_" + (part.isEmpty() ? "event" : part));
        } catch (Exception e) {
            error("Could not use the screenshot folder: " + e.getMessage());
            return;
        }
        ModConfig cfg = Shutterbug.config;
        boolean hud = cfg == null || cfg.screenshotShowHud;
        boolean hand = cfg == null || cfg.screenshotShowHand;
        Shutterbug.eventScreenshotMessage = label; // read by the metadata while the picture is grabbed
        try {
            Window window = mc.getWindow();
            capture(mc, window.getWidth(), window.getHeight(), 1, hud, hand, true, name, "event screenshot");
        } finally {
            Shutterbug.eventScreenshotMessage = null;
        }
    }

    // ================================================================== panorama

    private static void takePanorama(Minecraft mc) {
        ModConfig cfg = Shutterbug.config;
        int width = ModConfig.PANORAMA_WIDTHS[cfg.panoramaSize];
        int face = width / 4; // 90 of 360 degrees
        int max = maxTextureSize();
        if (face > max) {
            error("Too big for your graphics card, pick a smaller panorama size");
            return;
        }
        int scale = face * 2 <= max ? 2 : 1; // render each face twice as big and scale down: smoother edges
        int render = face * scale;

        Path file;
        try {
            Path dir = ScreenshotScanner.screenshotsDir().resolve(PANORAMA_DIR);
            String world = worldFolder();
            // the world in the name, by the same rule as advancement screenshots (letters, digits and _)
            String suffix = Shutterbug.fileNamePart(world);
            String base = stamp() + (suffix.isEmpty() ? "" : "_" + suffix);
            file = dir.resolve(freeName(dir, null, base));
            Files.createDirectories(file.getParent());
        } catch (Exception e) {
            error("Could not use the panorama folder: " + e.getMessage());
            return;
        }
        final var fields = ScreenshotMetadata.fieldsHere();
        final Map<String, String> metadata = new LinkedHashMap<>();
        if (fields != null) metadata.putAll(ScreenshotMetadata.capture(fields));
        metadata.put(PANORAMA_KEY, EQUIRECTANGULAR);

        LocalPlayer player = mc.player;
        float xRot = player.getXRot(), yRot = player.getYRot(), xRotO = player.xRotO, yRotO = player.yRotO;
        // in photo mode the panorama is taken from the photo camera, facing where it faces
        float baseYaw = PhotoMode.active() ? PhotoMode.yaw() : yRot;
        CameraType camera = mc.options.getCameraType();
        Window window = mc.getWindow();
        RenderTarget target = mc.gameRenderer.mainRenderTarget();
        int oldW = window.getWidth(), oldH = window.getHeight();
        NativeImage[] faces = new NativeImage[6];
        int[] arrived = {0};
        busy = true;
        busySince = System.currentTimeMillis();
        boolean started = false;
        try {
            mc.options.setCameraType(CameraType.FIRST_PERSON);
            mc.gameRenderer.setRenderBlockOutline(false);
            mc.gameRenderer.mainCamera().enablePanoramicMode();
            capturing = true;
            window.setWidth(render);
            window.setHeight(render);
            target.resize(render, render);
            for (int i = 0; i < 6; i++) {
                switch (i) {
                    case 0 -> { player.setYRot(baseYaw); player.setXRot(0); }
                    case 1 -> { player.setYRot((baseYaw + 90) % 360); player.setXRot(0); }
                    case 2 -> { player.setYRot((baseYaw + 180) % 360); player.setXRot(0); }
                    case 3 -> { player.setYRot((baseYaw - 90) % 360); player.setXRot(0); }
                    case 4 -> { player.setYRot(baseYaw); player.setXRot(-90); }
                    default -> { player.setYRot(baseYaw); player.setXRot(90); }
                }
                player.yRotO = player.getYRot();
                player.xRotO = player.getXRot();
                renderWorld(mc);
                final int index = i;
                Screenshot.takeScreenshot(target, scale, image -> {
                    faces[index] = image;
                    if (++arrived[0] == 6) saveAsync(mc, faces, face, width, file, metadata);
                });
                submitGpuWork();
            }
            started = true;
        } catch (Throwable t) {
            LOG.error("Panorama failed", t);
            error("Could not take the panorama: " + describe(t));
        } finally {
            player.setXRot(xRot);
            player.setYRot(yRot);
            player.xRotO = xRotO;
            player.yRotO = yRotO;
            mc.gameRenderer.setRenderBlockOutline(true);
            mc.gameRenderer.mainCamera().disablePanoramicMode();
            capturing = false;
            mc.options.setCameraType(camera);
            window.setWidth(oldW);
            window.setHeight(oldH);
            target.resize(oldW, oldH);
            if (!started) {
                busy = false;
                // faces that did arrive are closed when the rest never will
                for (NativeImage f : faces) if (f != null) f.close();
            }
        }
    }

    /** Stitches and writes the panorama in the background, then reports it in chat. */
    private static void saveAsync(Minecraft mc, NativeImage[] faces, int face, int width, Path file, Map<String, String> metadata) {
        boolean keepFaces = Shutterbug.config != null && Shutterbug.config.panoramaFaces;
        Thread worker = new Thread(() -> {
            String error = null;
            NativeImage out = null;
            try {
                int[][] pixels = new int[6][];
                for (int i = 0; i < 6; i++) {
                    if (faces[i].getWidth() != face || faces[i].getHeight() != face) {
                        throw new IllegalStateException("a view came back at the wrong size");
                    }
                    pixels[i] = faces[i].getPixels();
                }
                if (keepFaces) {
                    // the game's own panorama format: panorama_0.png ... panorama_5.png, usable as a title screen
                    String base = file.getFileName().toString().replaceFirst("\\.png$", "");
                    Path facesDir = file.resolveSibling(base + "_faces");
                    Files.createDirectories(facesDir);
                    for (int i = 0; i < 6; i++) faces[i].writeToFile(facesDir.resolve("panorama_" + i + ".png"));
                }
                for (NativeImage f : faces) f.close();
                out = new NativeImage(width, width / 2, false);
                final NativeImage target = out;
                PanoramaStitcher.stitch(pixels, face, width, width / 2, target::setPixel);
                out.writeToFile(file);
                ScreenshotMetadata.write(file, metadata);
            } catch (Throwable t) {
                LOG.error("Could not save the panorama", t);
                error = describe(t);
                try {
                    Files.deleteIfExists(file);
                } catch (Exception ignored) {
                    // nothing more to do
                }
            } finally {
                if (out != null) out.close();
                for (NativeImage f : faces) {
                    try {
                        if (f != null) f.close();
                    } catch (Throwable ignored) {
                        // already closed
                    }
                }
                busy = false;
            }
            final String err = error;
            mc.execute(() -> {
                if (err == null) {
                    ScreenshotActions.announce(file, "Panorama saved: ");
                } else {
                    error("Could not save the panorama: " + err);
                }
            });
        }, "Shutterbug panorama");
        worker.setDaemon(true);
        worker.start();
    }

    // ================================================================== helpers

    private static String stamp() {
        return new SimpleDateFormat("yyyy-MM-dd_HH.mm.ss").format(new Date());
    }

    /** The world's folder name, like F2 screenshots use, or null. */
    private static String worldFolder() {
        String world = Shutterbug.getCurrentWorldName();
        return world == null || world.isBlank() ? null : world;
    }

    /** "folder/base.png", or with _2, _3, ... if taken. Creates the folder. */
    private static String freeName(Path dir, String folder, String base) throws Exception {
        Path parent = folder != null ? dir.resolve(folder) : dir;
        Files.createDirectories(parent);
        String prefix = folder != null ? folder + "/" : "";
        for (int i = 1; ; i++) {
            String name = base + (i == 1 ? "" : "_" + i) + ".png";
            if (!Files.exists(parent.resolve(name))) return prefix + name;
        }
    }

    private static String describe(Throwable t) {
        if (t instanceof OutOfMemoryError) return "not enough memory, try a smaller size";
        return t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName();
    }

    private static void overlay(Minecraft mc, String text, boolean error) {
        if (PhotoMode.active()) PhotoMode.showStatus(text, 1500); // the HUD (and its action bar) is hidden
        if (mc.gui != null && mc.gui.hud != null) {
            mc.gui.hud.setOverlayMessage(Component.literal(text).withStyle(error ? ChatFormatting.RED : ChatFormatting.WHITE), false);
        }
    }

    private static void error(String text) {
        ScreenshotActions.post(Component.literal(text).withStyle(ChatFormatting.RED));
    }
}
