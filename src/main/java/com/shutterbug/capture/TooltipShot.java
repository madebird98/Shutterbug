package com.shutterbug.capture;

import com.mojang.blaze3d.platform.NativeImage;
import com.shutterbug.Shutterbug;
import com.shutterbug.gallery.GalleryCompat;
import com.shutterbug.gallery.ScreenshotActions;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.inventory.Slot;


/**
 * Tooltip screenshots: the Screenshot Chat / Tooltip key in a screen that shows a tooltip (an inventory, a chest,
 * the creative menu...) saves a picture of just that tooltip, with everything around it see-through.
 *
 * Every tooltip is drawn at the end of the frame, from one deferred call (GuiGraphicsExtractor), in a stratum of its
 * own; mods that restyle tooltips (Legendary Tooltips and Iceberg, with their borders and 3D item models) draw
 * inside that call. While a tooltip screenshot is waiting, everything drawn there is added up (TooltipDrawMixin and
 * TooltipBoundsMixin), which gives a box around the tooltip.
 *
 * That box is bigger than the tooltip itself: vanilla's tooltip picture has a see-through margin of 9 GUI pixels
 * around it, restyled tooltips have rounded or cut corners, and parts of a tooltip are see-through (vanilla's light
 * purple border is drawn at 31%), so the screen's picture always has some of what was behind it. Instead, on the
 * photographed frame the tooltip is drawn a second time, alone, on a canvas of nothing (FrameSplit): that picture is
 * the tooltip and only the tooltip, with its real see-through parts. Its nearly solid parts (vanilla's 94% background,
 * the border over it) are saved solid, its corners and margin see-through. Nothing changes on screen.
 *
 * If that canvas can not be made, the screen's picture is used, compared with the same frame read just before the
 * tooltip was drawn (clean()).
 */
public final class TooltipShot {
    /** How different (0 - 255, per color) a pixel must be from the frame without the tooltip to be the tooltip. */
    private static final int THRESHOLD = 12;
    /** Frames to wait for a tooltip before saying there is none. */
    private static final int GIVE_UP_FRAMES = 6;

    private static boolean pending;    // the key was pressed; the picture is not taken yet
    private static boolean marked;     // this frame is split before the tooltip (FrameSplit)
    private static boolean inTooltip;  // inside the deferred tooltip call of a frame
    private static int frames;         // frames drawn since the key was pressed
    private static boolean found;
    private static int minX, minY, maxX, maxY; // the tooltip's box in this frame, GUI coordinates
    private static int[] rect;                 // the same in pixels {x, y, width, height}
    private static volatile int[] behind;      // ARGB pixels of rect just before the tooltip was drawn
    private static volatile int[] alone;       // ARGB pixels of rect with the tooltip drawn on nothing
    /** From this alpha (0 - 255) on, a pixel of the tooltip is saved solid. */
    private static final int SOLID_FROM = 217;
    /** Below this alpha, a near-black pixel is a drop shadow, not part of the tooltip. */
    private static final int SHADOW_BELOW = 128;
    private static String itemName;            // the hovered item, for the file name and details

    private TooltipShot() {}

    /** The key was pressed in a screen. */
    static void request(Minecraft mc, Screen screen) {
        if (pending) return; // one is already being taken
        pending = true;
        marked = false;
        frames = 0;
        found = false;
        behind = null;
        itemName = null;
        if (screen instanceof AbstractContainerScreen<?> container) {
            Slot slot = hoveredSlot(container);
            if (slot != null && slot.hasItem()) itemName = slot.getItem().getHoverName().getString();
        }
    }

    /** The slot under the mouse: inventories are made of slot widgets, the hovered one is it. */
    private static Slot hoveredSlot(net.minecraft.client.gui.components.events.ContainerEventHandler parent) {
        for (var child : parent.children()) {
            if (child instanceof net.minecraft.client.gui.components.inventory.SlotWidget slot && slot.isHovered()) {
                return slot.slot();
            }
            if (child instanceof net.minecraft.client.gui.components.events.ContainerEventHandler inner) {
                Slot found = hoveredSlot(inner);
                if (found != null) return found;
            }
        }
        return null;
    }

    /** A frame's deferred elements start (TooltipDrawMixin): the box is measured anew. */
    public static void frameStart() {
        if (!pending || marked) return;
        frames++;
        found = false;
        minX = minY = Integer.MAX_VALUE;
        maxX = maxY = Integer.MIN_VALUE;
    }

    /**
     * The tooltip is about to be drawn, in a stratum of its own (TooltipDrawMixin). From the second frame on, this
     * frame is the one photographed: it is split just before the tooltip.
     */
    public static void beginTooltip(Object guiRenderState) {
        inTooltip = pending;
        if (pending && !marked && frames >= 2) {
            marked = true;
            FrameSplit.mark(guiRenderState, TooltipShot::readBehind, TooltipShot::shoot);
        }
    }

    public static void endTooltip() {
        inTooltip = false;
    }

    /** True while the tooltip being drawn is being measured (TooltipBoundsMixin). */
    public static boolean measuring() {
        return inTooltip;
    }

    /** Something of the tooltip was drawn in this box (GUI coordinates). */
    public static void include(int left, int top, int right, int bottom) {
        if (right <= left || bottom <= top) return;
        found = true;
        minX = Math.min(minX, left);
        minY = Math.min(minY, top);
        maxX = Math.max(maxX, right);
        maxY = Math.max(maxY, bottom);
    }

    /** How many times bigger than on screen tooltip pictures are saved (the Tooltip screenshot size setting). */
    public static int sizeFactor() {
        var cfg = Shutterbug.config;
        return cfg == null ? 1 : Math.max(1, Math.min(4, cfg.tooltipShotScale));
    }

    /** The split point of the photographed frame (FrameSplit): the tooltip is measured, and not drawn yet. */
    private static void readBehind(FrameSplit.Layer tooltip) {
        rect = null;
        behind = null;
        alone = null;
        if (!found) return;
        var window = Minecraft.getInstance().getWindow();
        int scale = window.getGuiScale();
        int x0 = Math.max(0, minX * scale), y0 = Math.max(0, minY * scale);
        int x1 = Math.min(window.getWidth(), maxX * scale), y1 = Math.min(window.getHeight(), maxY * scale);
        if (x1 - x0 < 2 || y1 - y0 < 2) return;
        rect = new int[]{x0, y0, x1 - x0, y1 - y0};
        Minecraft mc = Minecraft.getInstance();
        // the comparison picture is only needed when the canvas can not be made (it rarely can't)
        if (tooltip == null || !BigCapture.drawAlone(mc, tooltip, rect, px -> alone = px)) {
            BigCapture.readRegion(mc, rect, px -> behind = px);
        }
    }

    /** The photographed frame is finished (FrameSplit): the picture is taken from it. */
    private static void shoot() {
        pending = false;
        marked = false;
        Minecraft mc = Minecraft.getInstance();
        if (rect == null) {
            noTooltip();
            return;
        }
        String name = itemName;
        int scale = mc.getWindow().getGuiScale();
        BigCapture.takeRegion(mc, rect, BigCapture.TOOLTIPS_DIR,
                name != null ? Shutterbug.fileNamePart(name) : "tooltip",
                name != null ? "Tooltip: " + name : "Tooltip",
                image -> BigCapture.enlarge(alone != null ? fromCanvas(image, alone) : clean(image, behind, scale),
                        sizeFactor()));
    }

    private static void noTooltip() {
        ScreenshotActions.post(Component.literal("Point at something with a tooltip (like an item) first, then press "
                + Shutterbug.chatShotKey.getTranslatedKeyMessage().getString()).withStyle(ChatFormatting.GRAY));
    }

    /** End of every client tick: gives up when the screen was closed, or no tooltip is drawn. */
    public static void tick(Minecraft mc) {
        if (!pending || marked) return;
        if (GalleryCompat.currentScreen(mc) == null || mc.level == null) {
            pending = false; // the screen was closed first
            return;
        }
        if (frames >= GIVE_UP_FRAMES) {
            pending = false;
            noTooltip();
        }
    }

    /**
     * The tooltip drawn on nothing (canvas: ARGB, its color multiplied by its alpha, as drawing on see-through black
     * leaves it), cut to where it has anything: nearly solid pixels are saved solid, fainter ones keep their alpha,
     * empty ones are see-through. image (the screen's picture, same size) is only closed.
     */
    static NativeImage fromCanvas(NativeImage image, int[] canvas) {
        int w = image.getWidth(), h = image.getHeight();
        if (canvas.length != w * h) return image;
        int[] px = new int[w * h];
        int x0 = w, y0 = h, x1 = -1, y1 = -1;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int p = clear(canvas[y * w + x]);
                px[y * w + x] = p;
                if (p == 0) continue;
                x0 = Math.min(x0, x);
                y0 = Math.min(y0, y);
                x1 = Math.max(x1, x);
                y1 = Math.max(y1, y);
            }
        }
        if (x1 < x0) return image; // nothing was drawn: keep the screen's picture
        image.close();
        int cw = x1 - x0 + 1, ch = y1 - y0 + 1;
        NativeImage out = new NativeImage(cw, ch, true);
        for (int y = 0; y < ch; y++) {
            for (int x = 0; x < cw; x++) out.setPixel(x, y, px[(y + y0) * w + x + x0]);
        }
        return out;
    }

    /**
     * One pixel of the canvas (its color multiplied by its alpha) as it is saved: nearly solid becomes solid, a
     * faint near-black one becomes see-through (the soft drop shadow Legendary Tooltips draws along the right and
     * bottom edges, which would hang off the picture as a grey strip), anything else keeps its alpha.
     */
    private static int clear(int c) {
        int p = BigCapture.unpremultiply(c);
        int a = p >>> 24;
        if (a == 0) return 0;
        int r = p >> 16 & 255, g = p >> 8 & 255, b = p & 255;
        if (a < SHADOW_BELOW && Math.max(r, Math.max(g, b)) < 24) return 0;
        return (a >= SOLID_FROM ? 255 : a) << 24 | r << 16 | g << 8 | b;
    }

    /**
     * The tooltip out of the cropped picture: the pixels the tooltip changed (compared with back, the same area
     * without the tooltip) make its shape. Small specks that changed on their own (enchantment glint, animated
     * textures, the world moving behind an inventory) are not part of it; the shape's holes (dark text on a dark
     * background behind) are, as long as the tooltip's border goes round them. The picture is cut to the shape's
     * box and the rest made see-through. The original is closed, unless it is returned as it is.
     */
    static NativeImage clean(NativeImage image, int[] back, int guiScale) {
        int w = image.getWidth(), h = image.getHeight();
        if (back == null || back.length != w * h) return image;
        boolean[] diff = new boolean[w * h];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int a = image.getPixel(x, y), b = back[y * w + x];
                int d = Math.max(Math.abs((a >> 16 & 255) - (b >> 16 & 255)),
                        Math.max(Math.abs((a >> 8 & 255) - (b >> 8 & 255)), Math.abs((a & 255) - (b & 255))));
                diff[y * w + x] = d > THRESHOLD;
            }
        }
        // the biggest connected piece is the tooltip (its border runs all the way round); specks elsewhere are not
        boolean[] shape = biggestPiece(diff, w, h);
        if (shape == null) return image;
        // the background's outer edge, one GUI pixel outside the border, barely changes what is behind it when that
        // is about as dark (the darkened world below an inventory): it is found by matching the background's mix
        for (int step = 0; step < Math.max(1, guiScale); step++) {
            boolean[] grown = dilate(shape, w, h);
            for (int i = 0; i < grown.length; i++) {
                grown[i] = shape[i] || grown[i] && isBackgroundMix(image.getPixel(i % w, i / w), back[i]);
            }
            shape = grown;
        }
        fillHoles(shape, w, h);
        solidBackground(image, back, shape, w);

        int x0 = w, y0 = h, x1 = -1, y1 = -1;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                if (!shape[y * w + x]) continue;
                x0 = Math.min(x0, x);
                y0 = Math.min(y0, y);
                x1 = Math.max(x1, x);
                y1 = Math.max(y1, y);
            }
        }
        if (x1 < x0 || y1 < y0) return image;
        int cw = x1 - x0 + 1, ch = y1 - y0 + 1;
        NativeImage out = new NativeImage(cw, ch, true);
        for (int y = 0; y < ch; y++) {
            for (int x = 0; x < cw; x++) {
                int i = (y + y0) * w + x + x0;
                out.setPixel(x, y, shape[i] ? image.getPixel(x + x0, y + y0) | 0xFF000000 : 0);
            }
        }
        image.close();
        return out;
    }

    /**
     * Vanilla's tooltip background (and the classic one other tooltip mods keep, like the default of Legendary
     * Tooltips) is dark purple #100010 at 94% (alpha 240), so a little of what is behind shows through. Where a pixel
     * is exactly that mix, it is put back to the solid color, so nothing of the inventory is left in the picture.
     * Text, borders, items and other backgrounds do not match the mix and are left as they are.
     */
    private static void solidBackground(NativeImage image, int[] back, boolean[] shape, int w) {
        for (int i = 0; i < shape.length; i++) {
            if (!shape[i]) continue;
            int x = i % w, y = i / w;
            if (isBackgroundMix(image.getPixel(x, y), back[i])) image.setPixel(x, y, 0xFF000000 | BACKGROUND);
        }
    }

    private static final int BACKGROUND = 0x100010, BACKGROUND_ALPHA = 240;

    /** True if seen (ARGB) is the tooltip background drawn over behind (ARGB). */
    private static boolean isBackgroundMix(int seen, int behind) {
        for (int shift = 0; shift <= 16; shift += 8) {
            if (!near(seen >> shift & 255, BACKGROUND >> shift & 255, behind >> shift & 255, BACKGROUND_ALPHA)) return false;
        }
        return true;
    }

    /** True if seen is color drawn at alpha (0 - 255) over behind, give or take rounding. */
    private static boolean near(int seen, int color, int behind, int alpha) {
        return Math.abs(seen - (color * alpha + behind * (255 - alpha)) / 255.0) <= 2.5;
    }

    /** A pixel is set if it or any of its 8 neighbours is set. */
    private static boolean[] dilate(boolean[] m, int w, int h) {
        boolean[] out = new boolean[m.length];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                if (!m[y * w + x]) continue;
                for (int dy = -1; dy <= 1; dy++) {
                    int yy = y + dy;
                    if (yy < 0 || yy >= h) continue;
                    for (int dx = -1; dx <= 1; dx++) {
                        int xx = x + dx;
                        if (xx >= 0 && xx < w) out[yy * w + xx] = true;
                    }
                }
            }
        }
        return out;
    }

    /** The biggest group of set pixels that touch (sideways or up/down), or null if none are set. */
    private static boolean[] biggestPiece(boolean[] m, int w, int h) {
        int[] label = new int[m.length];
        int[] queue = new int[m.length];
        int best = 0, bestSize = 0, next = 0;
        for (int start = 0; start < m.length; start++) {
            if (!m[start] || label[start] != 0) continue;
            int id = ++next, size = 0, head = 0, tail = 0;
            queue[tail++] = start;
            label[start] = id;
            while (head < tail) {
                int i = queue[head++];
                size++;
                int x = i % w, y = i / w;
                if (x > 0 && m[i - 1] && label[i - 1] == 0) { label[i - 1] = id; queue[tail++] = i - 1; }
                if (x < w - 1 && m[i + 1] && label[i + 1] == 0) { label[i + 1] = id; queue[tail++] = i + 1; }
                if (y > 0 && m[i - w] && label[i - w] == 0) { label[i - w] = id; queue[tail++] = i - w; }
                if (y < h - 1 && m[i + w] && label[i + w] == 0) { label[i + w] = id; queue[tail++] = i + w; }
            }
            if (size > bestSize) {
                bestSize = size;
                best = id;
            }
        }
        if (best == 0) return null;
        boolean[] out = new boolean[m.length];
        for (int i = 0; i < m.length; i++) out[i] = label[i] == best;
        return out;
    }

    /** Sets every pixel that cannot be reached from the edge of the picture without crossing the shape. */
    private static void fillHoles(boolean[] shape, int w, int h) {
        boolean[] outside = new boolean[shape.length];
        int[] queue = new int[shape.length];
        int tail = 0;
        for (int x = 0; x < w; x++) {
            tail = seed(shape, outside, queue, tail, x);
            tail = seed(shape, outside, queue, tail, (h - 1) * w + x);
        }
        for (int y = 0; y < h; y++) {
            tail = seed(shape, outside, queue, tail, y * w);
            tail = seed(shape, outside, queue, tail, y * w + w - 1);
        }
        for (int head = 0; head < tail; head++) {
            int i = queue[head], x = i % w, y = i / w;
            if (x > 0) tail = seed(shape, outside, queue, tail, i - 1);
            if (x < w - 1) tail = seed(shape, outside, queue, tail, i + 1);
            if (y > 0) tail = seed(shape, outside, queue, tail, i - w);
            if (y < h - 1) tail = seed(shape, outside, queue, tail, i + w);
        }
        for (int i = 0; i < shape.length; i++) if (!outside[i]) shape[i] = true;
    }

    private static int seed(boolean[] shape, boolean[] outside, int[] queue, int tail, int i) {
        if (shape[i] || outside[i]) return tail;
        outside[i] = true;
        queue[tail] = i;
        return tail + 1;
    }
}
