package com.shutterbug.gallery;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntConsumer;

/**
 * Pop-up colour chooser for the editor: a hue/saturation wheel, a brightness bar, preset and recent swatches
 * and a hex code field. The owning screen draws it on top and routes mouse and keyboard input to it while open.
 */
final class ColorPicker {
    static final int[] PRESETS = {
            0xFF3B30, 0xFF9500, 0xFFCC00, 0x34C759, 0x00C7BE, 0x007AFF,
            0xAF52DE, 0xFF2D92, 0xFFFFFF, 0xA0A0A0, 0x505050, 0x000000
    };
    private static final int PAD = 6;
    private static final int WHEEL = 80;
    private static final int BAR_W = 10;
    private static final int GAP = 6;
    private static final int SW = 14;       // swatch size
    private static final int SW_STEP = 16;  // swatch size + gap
    private static final int SW_COLS = 6;
    private static final int FIELD_H = 14;
    private static final int RES = 128;     // wheel texture resolution
    private static final AtomicInteger TEXTURE_COUNTER = new AtomicInteger();

    private enum Drag { NONE, WHEEL, BAR }

    private final IntConsumer onChange;
    private final List<Integer> recent;

    private int x;
    private int y;
    private int w;
    private int h;

    private float hue;
    private float sat;
    private float val;
    private int rgb;
    private String hex = "";
    private boolean hexFocused;
    private Drag drag = Drag.NONE;

    private Identifier wheelId;
    private DynamicTexture wheelTexture;
    private float wheelVal = -1;

    ColorPicker(int rgb, List<Integer> recent, IntConsumer onChange) {
        this.onChange = onChange;
        this.recent = recent;
        setColor(rgb, false);
    }

    // ================================================================== layout

    void layout(int anchorX, int anchorY, int screenW, int screenH) {
        w = PAD * 2 + WHEEL + GAP + BAR_W;
        int rows = 2 + (recent.isEmpty() ? 0 : 1);
        h = PAD + WHEEL + GAP + rows * SW_STEP - 2 + GAP + FIELD_H + PAD;
        x = Math.max(2, Math.min(anchorX, screenW - w - 2));
        y = Math.max(2, Math.min(anchorY, screenH - h - 2));
    }

    boolean contains(double mx, double my) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }

    private int wheelX() { return x + PAD; }
    private int wheelY() { return y + PAD; }
    private int barX() { return x + PAD + WHEEL + GAP; }
    private int swatchY() { return y + PAD + WHEEL + GAP; }

    private int fieldY() {
        int rows = 2 + (recent.isEmpty() ? 0 : 1);
        return swatchY() + rows * SW_STEP - 2 + GAP;
    }

    private int fieldW() {
        return w - PAD * 2 - FIELD_H - 4;
    }

    // ================================================================== colour state

    int rgb() {
        return rgb;
    }

    /** Sets the colour from outside (or from a swatch / the hex field). Keeps hue and saturation for greys. */
    void setColor(int rgb, boolean notify) {
        this.rgb = rgb & 0xFFFFFF;
        float r = ((rgb >> 16) & 0xFF) / 255f, g = ((rgb >> 8) & 0xFF) / 255f, b = (rgb & 0xFF) / 255f;
        float max = Math.max(r, Math.max(g, b)), min = Math.min(r, Math.min(g, b));
        val = max;
        if (max > 0) {
            float s = (max - min) / max;
            if (s > 0) {
                sat = s;
                float d = max - min;
                float hh;
                if (max == r) hh = ((g - b) / d) % 6;
                else if (max == g) hh = (b - r) / d + 2;
                else hh = (r - g) / d + 4;
                hue = ((hh / 6f) % 1f + 1f) % 1f;
            } else {
                sat = 0;
            }
        }
        hex = String.format(Locale.ROOT, "%06X", this.rgb);
        if (notify) onChange.accept(this.rgb);
    }

    private void setHsv(float h, float s, float v) {
        hue = ((h % 1f) + 1f) % 1f;
        sat = Math.max(0, Math.min(1, s));
        val = Math.max(0, Math.min(1, v));
        rgb = hsvToRgb(hue, sat, val);
        hex = String.format(Locale.ROOT, "%06X", rgb);
        onChange.accept(rgb);
    }

    static int hsvToRgb(float h, float s, float v) {
        float c = v * s;
        float hp = h * 6f;
        float xx = c * (1 - Math.abs(hp % 2 - 1));
        float r = 0, g = 0, b = 0;
        switch ((int) Math.floor(hp) % 6) {
            case 0 -> { r = c; g = xx; }
            case 1 -> { r = xx; g = c; }
            case 2 -> { g = c; b = xx; }
            case 3 -> { g = xx; b = c; }
            case 4 -> { r = xx; b = c; }
            default -> { r = c; b = xx; }
        }
        float m = v - c;
        return (Math.round((r + m) * 255) << 16) | (Math.round((g + m) * 255) << 8) | Math.round((b + m) * 255);
    }

    /** Parses "#RGB", "RGB", "#RRGGBB" or "RRGGBB". Returns -1 if it is not a colour. */
    static int parseHex(String text) {
        String t = text.strip();
        if (t.startsWith("#")) t = t.substring(1);
        if (!t.matches("[0-9a-fA-F]{3}|[0-9a-fA-F]{6}")) return -1;
        if (t.length() == 3) {
            t = "" + t.charAt(0) + t.charAt(0) + t.charAt(1) + t.charAt(1) + t.charAt(2) + t.charAt(2);
        }
        return Integer.parseInt(t, 16);
    }

    // ================================================================== wheel texture

    private void ensureWheel() {
        if (wheelTexture == null) {
            wheelId = GalleryCompat.id("editor/wheel_" + TEXTURE_COUNTER.incrementAndGet());
            NativeImage img = new NativeImage(RES, RES, false);
            wheelTexture = GalleryCompat.registerDynamicTexture(wheelId, img, true);
            wheelVal = -1;
        }
        if (Math.abs(wheelVal - val) < 0.002f) return;
        wheelVal = val;
        NativeImage img = wheelTexture.getPixels();
        if (img == null) return;
        float c = RES / 2f;
        float radius = RES / 2f - 1;
        for (int py = 0; py < RES; py++) {
            for (int px = 0; px < RES; px++) {
                float dx = px + 0.5f - c, dy = py + 0.5f - c;
                float dist = (float) Math.sqrt(dx * dx + dy * dy);
                float alpha = Math.max(0, Math.min(1, radius - dist + 0.5f)); // soft edge
                if (alpha <= 0) {
                    img.setPixel(px, py, 0);
                    continue;
                }
                float hh = (float) (Math.atan2(dy, dx) / (2 * Math.PI));
                int col = hsvToRgb((hh + 1f) % 1f, Math.min(1f, dist / radius), val);
                img.setPixel(px, py, (Math.round(alpha * 255) << 24) | col);
            }
        }
        GalleryCompat.upload(wheelTexture);
    }

    void close() {
        if (wheelId != null) {
            GalleryCompat.releaseTexture(wheelId);
            wheelId = null;
            wheelTexture = null;
        }
    }

    // ================================================================== rendering

    void render(GuiGraphicsExtractor g, Font font) {
        ensureWheel();
        GalleryCompat.fill(g, x, y, x + w, y + h, 0xF0101010);
        GalleryCompat.outline(g, x, y, w, h, 0xFFA0A0A0);

        // wheel and its marker
        int wx = wheelX(), wy = wheelY();
        GalleryCompat.blit(g, wheelId, wx, wy, WHEEL, WHEEL, RES, RES);
        double angle = hue * 2 * Math.PI;
        int mx = (int) Math.round(wx + WHEEL / 2.0 + Math.cos(angle) * sat * (WHEEL / 2.0 - 1));
        int my = (int) Math.round(wy + WHEEL / 2.0 + Math.sin(angle) * sat * (WHEEL / 2.0 - 1));
        GalleryCompat.outline(g, mx - 3, my - 3, 6, 6, 0xFF000000);
        GalleryCompat.outline(g, mx - 2, my - 2, 4, 4, 0xFFFFFFFF);

        // brightness bar
        int bx = barX();
        g.fillGradient(bx, wy, bx + BAR_W, wy + WHEEL, 0xFF000000 | hsvToRgb(hue, sat, 1f), 0xFF000000);
        GalleryCompat.outline(g, bx - 1, wy - 1, BAR_W + 2, WHEEL + 2, 0xFF606060);
        int vy = wy + Math.round((1 - val) * (WHEEL - 1));
        GalleryCompat.fill(g, bx - 2, vy - 1, bx + BAR_W + 2, vy + 2, 0xFF000000);
        GalleryCompat.fill(g, bx - 1, vy, bx + BAR_W + 1, vy + 1, 0xFFFFFFFF);

        // swatches
        int sy = swatchY();
        for (int i = 0; i < PRESETS.length; i++) {
            drawSwatch(g, x + PAD + (i % SW_COLS) * SW_STEP, sy + (i / SW_COLS) * SW_STEP, PRESETS[i]);
        }
        for (int i = 0; i < recent.size() && i < SW_COLS; i++) {
            drawSwatch(g, x + PAD + i * SW_STEP, sy + 2 * SW_STEP, recent.get(i));
        }

        // hex field + preview
        int fy = fieldY();
        int fx = x + PAD;
        int fw = fieldW();
        GalleryCompat.fill(g, fx, fy, fx + fw, fy + FIELD_H, 0xFF000000);
        GalleryCompat.outline(g, fx, fy, fw, FIELD_H, hexFocused ? 0xFFFFFFFF : 0xFF808080);
        boolean valid = parseHex(hex) >= 0;
        String shown = "#" + hex + (hexFocused && (System.currentTimeMillis() / 500) % 2 == 0 ? "_" : "");
        GalleryCompat.text(g, font, shown, fx + 4, fy + 3, valid ? 0xFFFFFFFF : 0xFFFF6666, false);
        int px = fx + fw + 4;
        GalleryCompat.fill(g, px, fy, px + FIELD_H, fy + FIELD_H, 0xFF000000 | rgb);
        GalleryCompat.outline(g, px, fy, FIELD_H, FIELD_H, 0xFFFFFFFF);
    }

    private void drawSwatch(GuiGraphicsExtractor g, int sx, int sy, int color) {
        GalleryCompat.fill(g, sx, sy, sx + SW, sy + SW, 0xFF000000 | color);
        boolean current = (color & 0xFFFFFF) == rgb;
        GalleryCompat.outline(g, sx, sy, SW, SW, current ? 0xFFFFFFFF : 0xFF404040);
        if (current) GalleryCompat.outline(g, sx - 1, sy - 1, SW + 2, SW + 2, 0xFF000000);
    }

    // ================================================================== input

    /** Returns true if the click was inside the picker (and therefore handled). */
    boolean mouseClicked(double mx, double my) {
        if (!contains(mx, my)) {
            hexFocused = false;
            return false;
        }
        hexFocused = false;
        if (inWheel(mx, my)) {
            drag = Drag.WHEEL;
            pickWheel(mx, my);
            return true;
        }
        if (mx >= barX() - 2 && mx < barX() + BAR_W + 2 && my >= wheelY() - 2 && my < wheelY() + WHEEL + 2) {
            drag = Drag.BAR;
            pickBar(my);
            return true;
        }
        int swatch = swatchAt(mx, my);
        if (swatch >= 0) {
            setColor(swatch, true);
            return true;
        }
        int fy = fieldY();
        if (my >= fy && my < fy + FIELD_H && mx >= x + PAD && mx < x + PAD + fieldW()) {
            hexFocused = true;
        }
        return true;
    }

    boolean mouseDragged(double mx, double my) {
        switch (drag) {
            case WHEEL -> pickWheel(mx, my);
            case BAR -> pickBar(my);
            default -> { return false; }
        }
        return true;
    }

    boolean mouseReleased() {
        boolean was = drag != Drag.NONE;
        drag = Drag.NONE;
        return was;
    }

    private boolean inWheel(double mx, double my) {
        double dx = mx - (wheelX() + WHEEL / 2.0), dy = my - (wheelY() + WHEEL / 2.0);
        return dx * dx + dy * dy <= (WHEEL / 2.0 + 2) * (WHEEL / 2.0 + 2);
    }

    private void pickWheel(double mx, double my) {
        double dx = mx - (wheelX() + WHEEL / 2.0), dy = my - (wheelY() + WHEEL / 2.0);
        float s = (float) Math.min(1, Math.hypot(dx, dy) / (WHEEL / 2.0 - 1));
        float hh = (float) (Math.atan2(dy, dx) / (2 * Math.PI));
        // picking on the wheel while the colour is black would do nothing visible, so brighten it
        setHsv(hh, s, val < 0.05f ? 1f : val);
    }

    private void pickBar(double my) {
        float v = 1f - (float) ((my - wheelY()) / (WHEEL - 1));
        setHsv(hue, sat, v);
    }

    private int swatchAt(double mx, double my) {
        int sy = swatchY();
        if (mx < x + PAD || my < sy) return -1;
        int col = (int) ((mx - x - PAD) / SW_STEP);
        int row = (int) ((my - sy) / SW_STEP);
        if (col >= SW_COLS || (mx - x - PAD) - col * SW_STEP >= SW || (my - sy) - row * SW_STEP >= SW) return -1;
        if (row < 2) {
            int i = row * SW_COLS + col;
            return i < PRESETS.length ? PRESETS[i] : -1;
        }
        if (row == 2 && col < recent.size()) return recent.get(col) & 0xFFFFFF;
        return -1;
    }

    boolean hexFocused() {
        return hexFocused;
    }

    /** Typing into the hex field. Returns true if the key was used. */
    boolean keyPressed(int key, int mods) {
        if (!hexFocused) return false;
        switch (key) {
            case InputConstants.KEY_BACKSPACE -> {
                if (!hex.isEmpty()) hex = hex.substring(0, hex.length() - 1);
                return true;
            }
            case InputConstants.KEY_ESCAPE, InputConstants.KEY_TAB -> {
                hexFocused = false;
                setColor(rgb, false); // throw away an unfinished code
                return true;
            }
            case InputConstants.KEY_V -> {
                if (GalleryCompat.ctrl(mods)) {
                    int c = parseHex(GalleryCompat.clipboard(Minecraft.getInstance()));
                    if (c >= 0) setColor(c, true);
                    return true;
                }
                return false;
            }
            default -> {
                if (GalleryCompat.isEnter(key)) {
                    int c = parseHex(hex);
                    if (c >= 0) setColor(c, true);
                    hexFocused = false;
                    return true;
                }
                return false;
            }
        }
    }

    boolean charTyped(int codepoint) {
        if (!hexFocused) return false;
        char ch = (char) codepoint;
        if (Character.digit(ch, 16) >= 0) {
            if (hex.length() >= 6) hex = "";
            hex += Character.toUpperCase(ch);
            if (hex.length() == 6) {
                int c = parseHex(hex);
                if (c >= 0) setColor(c, true);
            }
        }
        return true;
    }
}
