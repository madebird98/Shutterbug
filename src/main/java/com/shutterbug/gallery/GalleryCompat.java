package com.shutterbug.gallery;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.pipeline.RenderPipelines;
import net.minecraft.resources.Identifier;
import com.mojang.blaze3d.platform.InputConstants;

import org.lwjgl.system.MemoryUtil;

import java.lang.reflect.Method;

/**
 * Every Minecraft call that has changed between versions lives here.
 * Written against Minecraft 26.3 (Mojang mappings, Fabric). If a future update
 * breaks the build, this is the only file that should need touching.
 */
public final class GalleryCompat {
    public static final String NAMESPACE = "shutterbug";

    private GalleryCompat() {}

    // ------------------------------------------------------------------ screens

    public static void setScreen(Minecraft mc, Screen screen) {
        mc.gui.setScreen(screen);
    }

    public static Screen currentScreen(Minecraft mc) {
        return mc.gui.screen();
    }

    public static boolean isGalleryScreen(Screen s) {
        return s instanceof GalleryScreen || s instanceof ViewerScreen || s instanceof DialogScreen
                || s instanceof EditorScreen;
    }

    // ------------------------------------------------------------------ input

    /** SDL scancode for keypad minus; InputConstants has no named constant for it. */
    public static final int KEY_NUMPAD_SUBTRACT = 86;

    public static int key(KeyEvent e) { return e.key(); }
    public static int mods(KeyEvent e) { return e.modifiers(); }
    public static int button(MouseButtonEvent e) { return e.button(); }
    public static double mouseX(MouseButtonEvent e) { return e.x(); }
    public static double mouseY(MouseButtonEvent e) { return e.y(); }
    public static int mods(MouseButtonEvent e) { return e.modifiers(); }

    /** 26.3 uses SDL button numbers: left = 1, middle = 2, right = 3 (GLFW used 0/2/1). */
    public static boolean isLeftClick(MouseButtonEvent e) { return e.button() == InputConstants.MOUSE_BUTTON_LEFT; }
    public static boolean isRightClick(MouseButtonEvent e) { return e.button() == InputConstants.MOUSE_BUTTON_RIGHT; }
    public static boolean isMiddleClick(MouseButtonEvent e) { return e.button() == InputConstants.MOUSE_BUTTON_MIDDLE; }

    public static String clipboard(Minecraft mc) {
        String s = mc.keyboardHandler.getClipboard();
        return s == null ? "" : s;
    }

    /** Ctrl on Windows/Linux, Cmd on macOS. */
    public static boolean ctrl(int mods) {
        return (mods & (InputConstants.MOD_CONTROL | InputConstants.MOD_SUPER)) != 0;
    }

    public static boolean shift(int mods) {
        return (mods & InputConstants.MOD_SHIFT) != 0;
    }

    public static boolean isCtrlKey(int key) {
        return key == InputConstants.KEY_LCONTROL || key == InputConstants.KEY_RCONTROL
                || key == InputConstants.KEY_LGUI || key == InputConstants.KEY_RGUI;
    }

    public static boolean isShiftKey(int key) {
        return key == InputConstants.KEY_LSHIFT || key == InputConstants.KEY_RSHIFT;
    }

    public static boolean isEnter(int key) {
        return key == InputConstants.KEY_RETURN || key == InputConstants.KEY_NUMPADENTER;
    }

    // ------------------------------------------------------------------ drawing

    public static void fill(GuiGraphicsExtractor g, int x1, int y1, int x2, int y2, int argb) {
        g.fill(x1, y1, x2, y2, argb);
    }

    public static void outline(GuiGraphicsExtractor g, int x, int y, int w, int h, int argb) {
        g.outline(x, y, w, h, argb);
    }

    public static void text(GuiGraphicsExtractor g, Font font, String s, int x, int y, int argb, boolean shadow) {
        g.text(font, s, x, y, argb, shadow);
    }

    public static void centeredText(GuiGraphicsExtractor g, Font font, String s, int centerX, int y, int argb, boolean shadow) {
        g.text(font, s, centerX - font.width(s) / 2, y, argb, shadow);
    }

    /** Draws the whole texture scaled into a w*h rectangle at x,y. */
    public static void blit(GuiGraphicsExtractor g, Identifier tex, int x, int y, int w, int h, int texW, int texH) {
        g.blit(net.minecraft.client.gui.GuiPipeline.TEXTURED, tex, x, y, 0, 0, w, h, texW, texH, texW, texH);
    }

    /** Starts a new draw layer, so everything after this is drawn on top of everything before it. */
    public static void nextLayer(GuiGraphicsExtractor g) {
        g.nextStratum();
    }

    public static void enableScissor(GuiGraphicsExtractor g, int x1, int y1, int x2, int y2) {
        g.enableScissor(x1, y1, x2, y2);
    }

    public static void disableScissor(GuiGraphicsExtractor g) {
        g.disableScissor();
    }

    /** GUI scale as a double (1 image pixel == 1 screen pixel is scale 1/guiScale). */
    public static double guiScale(Minecraft mc) {
        return mc.getWindow().getGuiScale();
    }

    // ------------------------------------------------------------------ textures

    public static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath(NAMESPACE, path);
    }

    /** Pictures the mod put on the graphics card, by name, to free when they are released. */
    private static final java.util.Map<Identifier, AutoCloseable> OWNED = new java.util.HashMap<>();

    /**
     * How a picture is drawn at another size. smooth: blended when shown smaller (no jagged, skipped pixels in a
     * picture fitted to the screen) but sharp, distinct pixels when zoomed in past 100%. Not smooth: sharp pixels
     * both ways (thumbnails, and chat and tooltip shots, which are pixel text).
     */
    private static com.mojang.renderpearl.api.textures.GpuSampler sampler(boolean smooth) {
        var edge = com.mojang.renderpearl.api.textures.AddressMode.CLAMP_TO_EDGE;
        var linear = com.mojang.renderpearl.api.textures.FilterMode.LINEAR;
        var nearest = com.mojang.renderpearl.api.textures.FilterMode.NEAREST;
        return com.mojang.blaze3d.systems.RenderSystem.getSamplerCache()
                .getSampler(edge, edge, smooth ? linear : nearest, nearest, false);
    }

    /** Shows resources under id (the texture manager does not free them: OWNED does, on release). */
    private static void register(Identifier id, net.minecraft.client.renderer.texture.TextureResources resources, AutoCloseable owner) {
        AutoCloseable old = OWNED.put(id, owner);
        Minecraft.getInstance().getTextureManager().registerProvider(id,
                new net.minecraft.client.renderer.texture.ExternalTextureProvider(resources));
        closeQuietly(old);
    }

    /** Takes ownership of the image (it is closed once it is on the graphics card). Must be called on the main thread. */
    public static void registerTexture(Identifier id, NativeImage image, boolean smooth) {
        try (image) {
            var resources = net.minecraft.client.renderer.texture.TextureResources.from2dImage(id::toString, image, sampler(smooth));
            register(id, resources, resources::close);
        }
    }

    /** Like {@link #registerTexture} but keeps the image, for pictures that change and get uploaded again. */
    public static GuiTexture registerDynamicTexture(Identifier id, NativeImage image, boolean smooth) {
        var resources = net.minecraft.client.renderer.texture.TextureResources.from2dImage(id::toString, image, sampler(smooth));
        GuiTexture texture = new GuiTexture(id, image, resources);
        register(id, resources, texture::close);
        return texture;
    }

    /** Sends the texture's pixels to the GPU again. Main thread only. */
    public static void upload(GuiTexture texture) {
        texture.upload();
    }

    /**
     * Copies a rectangle of ARGB pixels into an RGBA NativeImage of the same width (created with
     * {@code new NativeImage(w, h, false)}). Writes straight into native memory; the format is little-endian
     * ABGR, exactly what NativeImage.setPixelABGR stores.
     */
    public static void writeArgb(NativeImage image, int[] argb, int stride, int x0, int y0, int x1, int y1) {
        long ptr = image.getPointer();
        int w = image.getWidth();
        for (int y = y0; y < y1; y++) {
            int src = y * stride;
            long row = ptr + ((long) y * w) * 4L;
            for (int x = x0; x < x1; x++) {
                int p = argb[src + x];
                int abgr = (p & 0xFF00FF00) | ((p >> 16) & 0xFF) | ((p & 0xFF) << 16);
                MemoryUtil.memPutInt(row + x * 4L, abgr);
            }
        }
    }

    public static void releaseTexture(Identifier id) {
        if (id != null) {
            Minecraft.getInstance().getTextureManager().release(id);
            closeQuietly(OWNED.remove(id));
        }
    }

    private static void closeQuietly(AutoCloseable c) {
        if (c == null) return;
        try {
            c.close();
        } catch (Exception ignored) {
            // already gone
        }
    }
}
