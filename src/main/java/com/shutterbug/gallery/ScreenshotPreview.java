package com.shutterbug.gallery;

import com.mojang.blaze3d.platform.NativeImage;
import com.shutterbug.ModConfig;
import com.shutterbug.Shutterbug;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.resources.Identifier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayInputStream;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The little picture of the screenshot you just took. It slides in from the side, stays for the
 * configured time and slides out again. Drawn after the toasts (see ToastManagerMixin), so it shows
 * in-game and over menus. Hidden while F1 hides the HUD, so it does not end up in your next screenshot.
 */
public final class ScreenshotPreview {
    public static final int[] WIDTHS = {96, 136, 184};
    public static final String[] SIZE_NAMES = {"Small", "Medium", "Large"};

    private static final int MARGIN = 6;
    private static final int BORDER = 2;
    private static final int CAPTION_H = 12;
    private static final long SLIDE_MS = 220;
    private static final AtomicInteger TEXTURE_COUNTER = new AtomicInteger();
    private static final Logger LOGGER = LoggerFactory.getLogger("shutterbug");

    // main thread only
    private static Identifier texture;
    private static int texW;
    private static int texH;
    private static long shownAt;
    private static String caption = "";
    private static int loadToken;
    private static boolean loggedDraw;

    private ScreenshotPreview() {}

    /** Starts loading the preview for a freshly saved file. Main thread. */
    public static void show(Path file) {
        ModConfig cfg = Shutterbug.config;
        if (cfg != null && !cfg.previewEnabled) {
            return;
        }
        final int token = ++loadToken;
        final Minecraft mc = Minecraft.getInstance();
        final int maxW = WIDTHS[WIDTHS.length - 1] * 2; // enough for the largest size on a scaled GUI
        SystemActions.async(() -> {
            NativeImage image = null;
            try {
                byte[] png = ThumbnailCache.scaledPng(file, maxW, maxW);
                image = NativeImage.read(new ByteArrayInputStream(png));
            } catch (Throwable ignored) {
                // no preview for this one; the chat message still works
            }
            final NativeImage result = image;
            mc.execute(() -> onLoaded(token, result, file));
        });
    }

    private static void onLoaded(int token, NativeImage image, Path file) {
        if (image == null) {
            return;
        }
        if (token != loadToken) {
            image.close(); // a newer screenshot replaced this one
            return;
        }
        release();
        try {
            texW = image.getWidth();
            texH = image.getHeight();
            Identifier id = GalleryCompat.id("preview/" + TEXTURE_COUNTER.incrementAndGet());
            GalleryCompat.registerTexture(id, image, !MetadataIndex.pixelShot(file));
            texture = id;
            caption = file.getFileName().toString();
            shownAt = System.currentTimeMillis();
            loggedDraw = false;
            LOGGER.debug("Screenshot preview ready for {} ({}x{})", caption, texW, texH);
        } catch (Throwable t) {
            texture = null;
        }
    }

    private static void release() {
        if (texture != null) {
            GalleryCompat.releaseTexture(texture);
            texture = null;
        }
    }

    /**
     * Draws the preview. {@code toastsBottom} is how far down the vanilla toasts (top right) currently reach,
     * so a top-right preview can sit below them instead of on top of them.
     */
    public static void render(GuiGraphicsExtractor g, int toastsBottom) {
        if (texture == null) {
            return;
        }
        ModConfig cfg = Shutterbug.config;
        long duration = 1000L * (cfg != null ? cfg.previewDurationSeconds : 4);
        long age = System.currentTimeMillis() - shownAt;
        if (age > duration + SLIDE_MS) {
            release();
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        boolean photoMode = com.shutterbug.photo.PhotoMode.active();
        if (photoMode && com.shutterbug.capture.BigCapture.capturing) {
            return; // a capture is drawing the GUI (a high-res shot with the HUD): keep the preview out of it
        }
        // F1 keeps the screen clean (the timer keeps running); photo mode hides the HUD too, but there the
        // preview is how you see that the shot was taken
        if (mc.gui == null || mc.gui.hud == null || (mc.gui.hud.isHidden() && !photoMode)) {
            return;
        }
        ModConfig.PreviewCorner corner = cfg != null ? cfg.previewCorner : ModConfig.PreviewCorner.TOP_RIGHT;
        int sizeIndex = cfg != null ? cfg.previewSize : 1;

        int screenW = g.guiWidth();
        int screenH = g.guiHeight();

        // image size: fixed width, keep the aspect ratio, never taller than wide-ish
        int imgW = Math.min(WIDTHS[sizeIndex], screenW / 2);
        int imgH = Math.max(1, Math.round(imgW * texH / (float) texW));
        if (imgH > imgW) {
            imgH = imgW;
            imgW = Math.max(1, Math.round(imgH * texW / (float) texH));
        }
        int boxW = imgW + BORDER * 2;
        int boxH = imgH + BORDER * 2 + CAPTION_H;

        // slide in from / out to the nearest side edge
        double p = 1.0;
        if (age < SLIDE_MS) {
            p = ease(age / (double) SLIDE_MS);
        } else if (age > duration) {
            p = 1.0 - ease((age - duration) / (double) SLIDE_MS);
        }
        int restX = corner.right() ? screenW - MARGIN - boxW : MARGIN;
        int hiddenX = corner.right() ? screenW + 2 : -boxW - 2;
        int x = (int) Math.round(hiddenX + (restX - hiddenX) * p);
        int y;
        if (corner.top()) {
            y = MARGIN;
            if (corner == ModConfig.PreviewCorner.TOP_RIGHT && toastsBottom > 0) {
                y = Math.max(y, toastsBottom + 4);
            }
        } else {
            y = screenH - MARGIN - boxH;
        }

        if (!loggedDraw) {
            loggedDraw = true;
            LOGGER.debug("Screenshot preview drawn at {},{} ({}x{}, {})", x, y, boxW, boxH, corner);
        }
        GalleryCompat.nextLayer(g);
        GalleryCompat.fill(g, x, y, x + boxW, y + boxH, 0xE0101010);
        GalleryCompat.outline(g, x, y, boxW, boxH, 0xFFE0E0E0);
        GalleryCompat.blit(g, texture, x + BORDER, y + BORDER, imgW, imgH, texW, texH);

        int textY = y + BORDER + imgH + 2;
        String text = Fmt.ellipsize(mc.font, caption, boxW - 6);
        GalleryCompat.text(g, mc.font, text, x + 3, textY, 0xFFFFFFFF, false);

        // time left, as a thin bar along the bottom edge
        double left = 1.0 - Math.min(1.0, age / (double) Math.max(1, duration));
        int barW = (int) Math.round((boxW - 2) * left);
        GalleryCompat.fill(g, x + 1, y + boxH - 2, x + 1 + barW, y + boxH - 1, 0xFF5599FF);
    }

    private static double ease(double t) {
        t = Math.max(0, Math.min(1, t));
        return 1 - Math.pow(1 - t, 3);
    }
}
