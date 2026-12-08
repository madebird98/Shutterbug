package com.shutterbug.gallery;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntConsumer;

/**
 * A pop-up list that opens below a button (dropdown) or at the mouse (right-click menu). The owning
 * screen draws it last and routes mouse input to it first while it is open; anything outside closes it.
 */
final class DropdownMenu {
    static final String ARROW = " ▼";

    private static final int ROW_H = 13;
    private static final int PAD_X = 5;
    private static final int INDENT = 8;

    static final class Option {
        final String label;
        final String detail;
        final int depth;
        final int color; // 0 = default

        Option(String label, String detail, int depth) {
            this(label, detail, depth, 0);
        }

        Option(String label, String detail, int depth, int color) {
            this.label = label;
            this.detail = detail == null ? "" : detail;
            this.depth = depth;
            this.color = color;
        }
    }

    private final AbstractWidget anchor; // null for a menu opened at a point
    private final int pointX;
    private final int pointY;
    private final List<Option> options = new ArrayList<>();
    private final int selected;
    private final IntConsumer onPick;

    private int x;
    private int y;
    private int w;
    private int h;
    private double scroll;

    DropdownMenu(AbstractWidget anchor, List<Option> options, int selected, IntConsumer onPick) {
        this(anchor, 0, 0, options, selected, onPick);
    }

    /** A right-click style menu with its top-left corner at (x, y). */
    static DropdownMenu atPoint(int x, int y, List<Option> options, IntConsumer onPick) {
        return new DropdownMenu(null, x, y, options, -1, onPick);
    }

    private DropdownMenu(AbstractWidget anchor, int pointX, int pointY, List<Option> options, int selected,
                         IntConsumer onPick) {
        this.anchor = anchor;
        this.pointX = pointX;
        this.pointY = pointY;
        this.options.addAll(options);
        this.selected = selected;
        this.onPick = onPick;
    }

    /** The button this list belongs to, or null for a right-click menu. */
    AbstractWidget anchor() {
        return anchor;
    }

    /** Fits the list on screen: below the anchor (or at the point), inside [0, screenW) x [minTop, maxBottom). */
    void layout(Font font, int screenW, int minTop, int maxBottom) {
        int widest = 0;
        for (Option o : options) {
            int detailW = o.detail.isEmpty() ? 0 : font.width(o.detail) + 10;
            widest = Math.max(widest, o.depth * INDENT + font.width(o.label) + detailW);
        }
        w = Math.max(anchor != null ? anchor.getWidth() : 90, widest + PAD_X * 2 + 2);
        w = Math.min(w, Math.max(60, screenW - 8));
        int full = options.size() * ROW_H + 2;
        if (anchor != null) {
            x = Math.max(4, Math.min(anchor.getX(), screenW - 4 - w));
            y = anchor.getY() + anchor.getHeight() + 1;
        } else {
            x = Math.max(4, Math.min(pointX, screenW - 4 - w));
            y = pointY;
            if (y + full > maxBottom) {
                y = Math.max(minTop, Math.min(pointY, maxBottom) - full); // open upwards near the bottom
            }
        }
        h = Math.max(ROW_H + 2, Math.min(full, maxBottom - y));

        // open with the current choice in view
        if (selected >= 0) {
            double target = selected * ROW_H - (h - ROW_H) / 2.0;
            scroll = target;
        }
        clampScroll();
    }

    private double maxScroll() {
        return Math.max(0, options.size() * ROW_H + 2 - h);
    }

    private void clampScroll() {
        scroll = Math.max(0, Math.min(maxScroll(), scroll));
    }

    boolean contains(double mx, double my) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }

    void render(GuiGraphicsExtractor g, Font font, int mouseX, int mouseY) {
        GalleryCompat.fill(g, x, y, x + w, y + h, 0xF0101010);
        GalleryCompat.outline(g, x, y, w, h, 0xFFA0A0A0);

        GalleryCompat.enableScissor(g, x + 1, y + 1, x + w - 1, y + h - 1);
        int top = y + 1 - (int) Math.round(scroll);
        boolean scrollable = maxScroll() > 0;
        int right = x + w - PAD_X - (scrollable ? 4 : 0);
        for (int i = 0; i < options.size(); i++) {
            int ry = top + i * ROW_H;
            if (ry + ROW_H <= y || ry >= y + h) continue;
            Option o = options.get(i);
            boolean over = contains(mouseX, mouseY) && mouseY >= ry && mouseY < ry + ROW_H;
            if (i == selected) {
                GalleryCompat.fill(g, x + 1, ry, x + w - 1, ry + ROW_H, 0x905599FF);
            } else if (over) {
                GalleryCompat.fill(g, x + 1, ry, x + w - 1, ry + ROW_H, 0x40FFFFFF);
            }
            int detailW = o.detail.isEmpty() ? 0 : font.width(o.detail);
            int labelX = x + PAD_X + o.depth * INDENT;
            int labelMax = right - labelX - (detailW > 0 ? detailW + 6 : 0);
            String label = Fmt.ellipsize(font, o.label, Math.max(0, labelMax));
            int color = o.color != 0 ? o.color : (i == selected || over ? 0xFFFFFFFF : 0xFFCCCCCC);
            GalleryCompat.text(g, font, label, labelX, ry + 3, color, false);
            if (detailW > 0) {
                GalleryCompat.text(g, font, o.detail, right - detailW, ry + 3, 0xFF808080, false);
            }
        }
        GalleryCompat.disableScissor(g);

        if (scrollable) {
            int trackH = h - 2;
            int thumbH = Math.max(10, (int) ((long) trackH * trackH / (options.size() * ROW_H + 2)));
            int thumbY = y + 1 + (int) Math.round((trackH - thumbH) * (scroll / maxScroll()));
            GalleryCompat.fill(g, x + w - 4, thumbY, x + w - 2, thumbY + thumbH, 0xFF909090);
        }
    }

    /** Returns true if the click landed in the list (and picks the row under it). */
    boolean click(double mx, double my) {
        if (!contains(mx, my)) {
            return false;
        }
        int index = (int) Math.floor((my - y - 1 + scroll) / ROW_H);
        if (index >= 0 && index < options.size()) {
            onPick.accept(index);
        }
        return true;
    }

    void scrollBy(double amount) {
        scroll -= amount * ROW_H * 3;
        clampScroll();
    }
}
