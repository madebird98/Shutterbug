package com.shutterbug.gallery;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;
import org.lwjgl.system.MemoryUtil;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * The viewer's 360 degree mode: shows the part of a panorama you look at, as if standing inside it. Drag to look
 * around, scroll to zoom. The picture is only redrawn when the view changes: quickly at half resolution while
 * dragging, then sharp once you stop.
 */
final class PanoramaView {
    static final float MIN_FOV = 30;
    static final float MAX_FOV = 110;
    static final float DEFAULT_FOV = 75;
    private static final int MAX_TEX_W = 2560;
    private static final int MAX_TEX_H = 1600;
    private static final long SETTLE_MS = 150;
    private static final AtomicInteger COUNTER = new AtomicInteger();

    private final int[] src;
    private final int sw;
    private final int sh;
    private float yaw;
    private float pitch;
    private float fov = DEFAULT_FOV;

    private Identifier textureId;
    private DynamicTexture texture;
    private NativeImage image;
    private int[] pixels;
    private int vw;
    private int vh;
    private boolean dirty = true;
    private boolean roughShown;
    private long lastChange;

    PanoramaView(int[] src, int width, int height) {
        this.src = src;
        this.sw = width;
        this.sh = height;
    }

    float fov() {
        return fov;
    }

    void drag(double dx, double dy, int viewHeight) {
        float degPerPixel = fov / Math.max(1, viewHeight);
        yaw = wrap(yaw - (float) dx * degPerPixel);
        pitch = clamp(pitch + (float) dy * degPerPixel, -90, 90);
        changed();
    }

    void turn(float dYaw, float dPitch) {
        yaw = wrap(yaw + dYaw);
        pitch = clamp(pitch + dPitch, -90, 90);
        changed();
    }

    /** notches > 0 zooms in. */
    void zoom(double notches) {
        fov = clamp((float) (fov / Math.pow(1.15, notches)), MIN_FOV, MAX_FOV);
        changed();
    }

    void reset() {
        yaw = 0;
        pitch = 0;
        fov = DEFAULT_FOV;
        changed();
    }

    private void changed() {
        dirty = true;
        lastChange = System.currentTimeMillis();
    }

    /** Draws the view into the given GUI rectangle. */
    void draw(GuiGraphicsExtractor g, Minecraft mc, int x, int y, int w, int h) {
        if (w <= 0 || h <= 0) return;
        double scale = GalleryCompat.guiScale(mc);
        int tw = (int) Math.round(w * scale), th = (int) Math.round(h * scale);
        double fit = Math.min(1.0, Math.min(MAX_TEX_W / (double) tw, MAX_TEX_H / (double) th));
        tw = Math.max(16, (int) (tw * fit));
        th = Math.max(16, (int) (th * fit));
        if (textureId == null || tw != vw || th != vh) {
            createTexture(tw, th);
        }
        boolean moving = System.currentTimeMillis() - lastChange < SETTLE_MS;
        if (dirty || (roughShown && !moving)) {
            boolean rough = moving && (long) vw * vh > 400_000;
            PanoramaProjection.project(src, sw, sh, yaw, pitch, fov, pixels, vw, vh, rough ? 2 : 1, !rough);
            MemoryUtil.memIntBuffer(image.getPointer(), pixels.length).put(pixels);
            GalleryCompat.upload(texture);
            dirty = false;
            roughShown = rough;
        }
        GalleryCompat.blit(g, textureId, x, y, w, h, vw, vh);
    }

    private void createTexture(int w, int h) {
        close();
        vw = w;
        vh = h;
        pixels = new int[w * h];
        image = new NativeImage(w, h, false);
        textureId = GalleryCompat.id("panorama/" + COUNTER.incrementAndGet());
        texture = GalleryCompat.registerDynamicTexture(textureId, image, true);
        dirty = true;
    }

    /** Frees the texture. The view can still be drawn again afterwards (it makes a new one). */
    void close() {
        if (textureId != null) {
            GalleryCompat.releaseTexture(textureId); // also frees the NativeImage
            textureId = null;
            texture = null;
            image = null;
        }
    }

    private static float wrap(float deg) {
        deg %= 360;
        if (deg > 180) deg -= 360;
        if (deg < -180) deg += 360;
        return deg;
    }

    private static float clamp(float v, float lo, float hi) {
        return v < lo ? lo : Math.min(hi, v);
    }
}
