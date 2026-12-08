package com.shutterbug.gallery;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.font.FontRenderContext;
import java.awt.font.LineMetrics;
import java.awt.font.TextLayout;
import java.awt.geom.AffineTransform;
import java.awt.geom.Path2D;
import java.awt.geom.Rectangle2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.util.function.Consumer;

/**
 * Text markup turned into coverage masks. Glyph outlines come from Java's font engine and are filled into an
 * off-screen image (Minecraft runs Java's graphics headless, so no window system is involved); the masks are then
 * blended into the editor's pixels like every other shape.
 *
 * All coordinates are image pixels relative to the text's top-left corner.
 */
final class TextRaster {
    static final int PLAIN = 0;
    static final int OUTLINE = 1;
    static final int BOX = 2;
    static final String[] STYLE_NAMES = {"Plain", "Outline", "Box"};

    private static final FontRenderContext FRC = new FontRenderContext(null, true, true);
    private static final float BOX_ALPHA = 0.62f;

    /** Mask area. */
    final int x0, y0, w, h;
    /** Coverage 0..255 of the letters. */
    final byte[] fill;
    /** Coverage of the outline or the background box; null for plain text. */
    final byte[] back;
    final int style;
    /** The text box including its padding: x, y, w, h. */
    final float[] bounds;

    private TextRaster(int x0, int y0, int w, int h, byte[] fill, byte[] back, int style, float[] bounds) {
        this.x0 = x0;
        this.y0 = y0;
        this.w = w;
        this.h = h;
        this.fill = fill;
        this.back = back;
        this.style = style;
        this.bounds = bounds;
    }

    // ================================================================== metrics

    static Font font(float size) {
        return new Font(Font.SANS_SERIF, Font.BOLD, 1).deriveFont(Math.max(1f, size));
    }

    private static LineMetrics metrics(Font font) {
        return font.getLineMetrics("Ag", FRC);
    }

    static float lineHeight(float size) {
        LineMetrics m = metrics(font(size));
        return m.getAscent() + m.getDescent() + m.getLeading();
    }

    /** Width of a piece of one line. */
    static float advance(String s, float size) {
        if (s.isEmpty()) return 0;
        return new TextLayout(s, font(size), FRC).getAdvance();
    }

    static float outlineWidth(float size) {
        return Math.max(1.5f, size * 0.09f);
    }

    static float padding(float size, int style) {
        return switch (style) {
            case OUTLINE -> outlineWidth(size) + 1;
            case BOX -> Math.max(3f, size * 0.3f);
            default -> 1f;
        };
    }

    /** Loads the font engine in the background so the first letter typed does not stutter. */
    static void warmUp() {
        SystemActions.async(() -> {
            try {
                render("Ag", 16, OUTLINE);
            } catch (Throwable ignored) {
                // reported again when text is really drawn
            }
        });
    }

    // ================================================================== rendering

    static TextRaster render(String text, float size, int style) {
        Font font = font(size);
        LineMetrics m = metrics(font);
        float lh = m.getAscent() + m.getDescent() + m.getLeading();
        String[] lines = text.split("\n", -1);

        Path2D.Float glyphs = new Path2D.Float();
        float maxW = 0;
        for (int i = 0; i < lines.length; i++) {
            if (lines[i].isEmpty()) continue;
            TextLayout layout = new TextLayout(lines[i], font, FRC);
            maxW = Math.max(maxW, layout.getAdvance());
            glyphs.append(layout.getOutline(AffineTransform.getTranslateInstance(0, m.getAscent() + i * lh)), false);
        }
        float totalH = lines.length * lh;
        float pad = padding(size, style);
        Rectangle2D.Float box = new Rectangle2D.Float(-pad, -pad, maxW + 2 * pad, totalH + 2 * pad);

        Rectangle2D area = box.getBounds2D();
        Rectangle2D ink = glyphs.getBounds2D();
        if (!ink.isEmpty()) {
            float grow = style == OUTLINE ? outlineWidth(size) : 0;
            ink.setRect(ink.getX() - grow, ink.getY() - grow, ink.getWidth() + 2 * grow, ink.getHeight() + 2 * grow);
            area = area.createUnion(ink);
        }
        int ax0 = (int) Math.floor(area.getMinX()) - 1;
        int ay0 = (int) Math.floor(area.getMinY()) - 1;
        int aw = (int) Math.ceil(area.getMaxX()) + 1 - ax0;
        int ah = (int) Math.ceil(area.getMaxY()) + 1 - ay0;

        byte[] fill = rasterize(aw, ah, ax0, ay0, g -> g.fill(glyphs));
        byte[] back = null;
        if (style == OUTLINE) {
            float ow = outlineWidth(size);
            back = rasterize(aw, ah, ax0, ay0, g -> {
                g.setStroke(new BasicStroke(ow * 2, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                g.draw(glyphs);
                g.fill(glyphs);
            });
        } else if (style == BOX) {
            float r = Math.min(pad * 1.6f, Math.min(box.width, box.height));
            Shape rounded = new RoundRectangle2D.Float(box.x, box.y, box.width, box.height, r, r);
            back = rasterize(aw, ah, ax0, ay0, g -> g.fill(rounded));
        }
        return new TextRaster(ax0, ay0, aw, ah, fill, back, style,
                new float[]{box.x, box.y, box.width, box.height});
    }

    private static byte[] rasterize(int w, int h, int x0, int y0, Consumer<Graphics2D> draw) {
        BufferedImage img = new BufferedImage(Math.max(1, w), Math.max(1, h), BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g.setColor(Color.WHITE);
            g.translate(-x0, -y0);
            draw.accept(g);
        } finally {
            g.dispose();
        }
        int[] argb = ((DataBufferInt) img.getRaster().getDataBuffer()).getData();
        byte[] cov = new byte[argb.length];
        for (int i = 0; i < argb.length; i++) {
            cov[i] = (byte) (argb[i] >>> 24);
        }
        return cov;
    }

    // ================================================================== painting

    /** Black around light colours, white around dark ones. */
    static int contrastColor(int rgb, int style) {
        int r = (rgb >> 16) & 0xFF, g = (rgb >> 8) & 0xFF, b = rgb & 0xFF;
        double lum = 0.299 * r + 0.587 * g + 0.114 * b;
        return lum > (style == BOX ? 110 : 60) ? 0x000000 : 0xFFFFFF;
    }

    /**
     * Paints the text with its top-left corner at (ax, ay). Returns the touched area {x0, y0, x1, y1}
     * (x1/y1 exclusive), or null if nothing landed on the image.
     */
    int[] paint(int[] px, int imgW, int imgH, int ax, int ay, int rgb) {
        int left = ax + x0, top = ay + y0;
        int cx0 = Math.max(0, left), cy0 = Math.max(0, top);
        int cx1 = Math.min(imgW, left + w), cy1 = Math.min(imgH, top + h);
        if (cx0 >= cx1 || cy0 >= cy1) return null;
        if (back != null) {
            blend(px, imgW, left, top, cx0, cy0, cx1, cy1, back, style == BOX ? BOX_ALPHA : 1f, contrastColor(rgb, style));
        }
        blend(px, imgW, left, top, cx0, cy0, cx1, cy1, fill, 1f, rgb);
        return new int[]{cx0, cy0, cx1, cy1};
    }

    private void blend(int[] px, int imgW, int left, int top, int cx0, int cy0, int cx1, int cy1,
                       byte[] cov, float alpha, int rgb) {
        int sr = (rgb >> 16) & 0xFF, sg = (rgb >> 8) & 0xFF, sb = rgb & 0xFF;
        for (int y = cy0; y < cy1; y++) {
            int mrow = (y - top) * w - left;
            int prow = y * imgW;
            for (int x = cx0; x < cx1; x++) {
                int c = cov[mrow + x] & 0xFF;
                if (c == 0) continue;
                float a = c / 255f * alpha;
                int i = prow + x;
                if (a >= 0.999f) {
                    px[i] = 0xFF000000 | rgb;
                    continue;
                }
                int d = px[i];
                int da = (d >>> 24) & 0xFF;
                int dr = (d >> 16) & 0xFF, dg = (d >> 8) & 0xFF, db = d & 0xFF;
                float ia = 1 - a;
                int oa = Math.round(a * 255 + da * ia);
                int or = Math.round(sr * a + dr * ia);
                int og = Math.round(sg * a + dg * ia);
                int ob = Math.round(sb * a + db * ia);
                px[i] = (oa << 24) | (or << 16) | (og << 8) | ob;
            }
        }
    }
}
