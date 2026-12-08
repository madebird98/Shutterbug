package com.shutterbug.gallery;

import java.util.Arrays;

/**
 * One markup shape in image pixel coordinates, and the code that paints it into an ARGB pixel array.
 *
 * Everything is drawn with a per-shape coverage mask (anti-aliased, and overlapping parts of one stroke are not
 * painted twice), using plain array maths and no GPU work. Text gets its letter shapes from {@link TextRaster}.
 */
final class Annotation {
    enum Kind { PEN, RECT, ELLIPSE, ARROW, TEXT, BLUR }

    final Kind kind;
    int rgb; // only changed on a text that is still being typed
    final float width; // blur: the block size
    /** x0, y0, x1, y1, ... For shapes only the first and last point matter. */
    private float[] pts = new float[16];
    private int count; // number of floats used
    /** Shift held: square / circle / angle snapped arrow. */
    boolean constrain;

    // text only: the first point is the top-left corner
    String text = "";
    float fontSize = 40;
    int textStyle = TextRaster.OUTLINE;
    private TextRaster raster;
    private String rasterKey;
    private boolean rasterFailed;

    Annotation(Kind kind, int rgb, float width, float x, float y) {
        this.kind = kind;
        this.rgb = rgb & 0xFFFFFF;
        this.width = Math.max(1f, width);
        add(x, y);
    }

    void add(float x, float y) {
        if (count + 2 > pts.length) pts = Arrays.copyOf(pts, pts.length * 2);
        pts[count++] = x;
        pts[count++] = y;
    }

    /** Pen: appends a point; shapes: moves the end point. */
    void dragTo(float x, float y) {
        if (kind == Kind.PEN) {
            float lx = pts[count - 2];
            float ly = pts[count - 1];
            // skip points closer than a quarter pixel, they add nothing
            if ((x - lx) * (x - lx) + (y - ly) * (y - ly) >= 0.0625f) add(x, y);
        } else if (count == 2) {
            add(x, y);
        } else {
            pts[2] = x;
            pts[3] = y;
        }
    }

    /** False for a click without a drag on the shape tools (the pen leaves a dot), or an empty text. */
    boolean isVisible() {
        if (kind == Kind.PEN) return true;
        if (kind == Kind.TEXT) return !text.isBlank();
        if (count < 4) return false;
        float[] e = end();
        return Math.abs(e[0] - pts[0]) >= 1 || Math.abs(e[1] - pts[1]) >= 1;
    }

    /** End point after the Shift constraint. */
    private float[] end() {
        float x0 = pts[0], y0 = pts[1];
        float x1 = count >= 4 ? pts[2] : x0, y1 = count >= 4 ? pts[3] : y0;
        if (!constrain) return new float[]{x1, y1};
        float dx = x1 - x0, dy = y1 - y0;
        if (kind == Kind.ARROW) {
            double len = Math.hypot(dx, dy);
            double step = Math.PI / 4; // 45 degrees
            double a = Math.round(Math.atan2(dy, dx) / step) * step;
            return new float[]{(float) (x0 + Math.cos(a) * len), (float) (y0 + Math.sin(a) * len)};
        }
        float side = Math.max(Math.abs(dx), Math.abs(dy));
        return new float[]{x0 + Math.copySign(side, dx == 0 ? 1 : dx), y0 + Math.copySign(side, dy == 0 ? 1 : dy)};
    }

    // ================================================================== painting

    /**
     * Paints the shape into px (w * h ARGB). Returns the touched area {x0, y0, x1, y1} (x1/y1 exclusive),
     * or null if nothing landed on the image.
     */
    int[] paint(int[] px, int w, int h) {
        if (kind == Kind.TEXT) return paintText(px, w, h);
        if (kind == Kind.BLUR) return paintBlur(px, w, h);
        float r = width / 2f;
        float[] e = end();
        float x0 = pts[0], y0 = pts[1], x1 = e[0], y1 = e[1];

        // bounds of everything we might touch
        float minX, minY, maxX, maxY;
        float pad = r + 2;
        if (kind == Kind.PEN) {
            minX = maxX = pts[0];
            minY = maxY = pts[1];
            for (int i = 0; i < count; i += 2) {
                minX = Math.min(minX, pts[i]);
                maxX = Math.max(maxX, pts[i]);
                minY = Math.min(minY, pts[i + 1]);
                maxY = Math.max(maxY, pts[i + 1]);
            }
        } else {
            minX = Math.min(x0, x1);
            maxX = Math.max(x0, x1);
            minY = Math.min(y0, y1);
            maxY = Math.max(y0, y1);
            if (kind == Kind.ARROW) pad += headHalfWidth() + 1;
        }
        int bx0 = Math.max(0, (int) Math.floor(minX - pad));
        int by0 = Math.max(0, (int) Math.floor(minY - pad));
        int bx1 = Math.min(w, (int) Math.ceil(maxX + pad) + 1);
        int by1 = Math.min(h, (int) Math.ceil(maxY + pad) + 1);
        if (bx0 >= bx1 || by0 >= by1) return null;

        Mask m = new Mask(bx0, by0, bx1, by1);
        switch (kind) {
            case PEN -> {
                if (count == 2) {
                    m.segment(pts[0], pts[1], pts[0], pts[1], r);
                } else {
                    for (int i = 2; i < count; i += 2) {
                        m.segment(pts[i - 2], pts[i - 1], pts[i], pts[i + 1], r);
                    }
                }
            }
            case RECT -> m.rectRing(Math.min(x0, x1), Math.min(y0, y1), Math.max(x0, x1), Math.max(y0, y1), r);
            case ELLIPSE -> m.ellipseRing((x0 + x1) / 2f, (y0 + y1) / 2f, Math.abs(x1 - x0) / 2f, Math.abs(y1 - y0) / 2f, r);
            case ARROW -> paintArrow(m, x0, y0, x1, y1, r);
            default -> { }
        }
        m.composite(px, w, rgb);
        return new int[]{bx0, by0, bx1, by1};
    }

    // ================================================================== blur

    /**
     * Pixelates the rectangle: every block becomes the average of what is under it (earlier shapes included).
     * Blocks start at the rectangle's corner, so repainting after an undo gives the same result. Unlike a soft
     * blur, this cannot be undone by sharpening the picture.
     */
    private int[] paintBlur(int[] px, int w, int h) {
        float[] e = end();
        int x0 = Math.max(0, (int) Math.floor(Math.min(pts[0], e[0])));
        int y0 = Math.max(0, (int) Math.floor(Math.min(pts[1], e[1])));
        int x1 = Math.min(w, (int) Math.ceil(Math.max(pts[0], e[0])));
        int y1 = Math.min(h, (int) Math.ceil(Math.max(pts[1], e[1])));
        if (x0 >= x1 || y0 >= y1) return null;
        int block = Math.max(2, Math.round(width));
        for (int by = y0; by < y1; by += block) {
            int ey = Math.min(y1, by + block);
            for (int bx = x0; bx < x1; bx += block) {
                int ex = Math.min(x1, bx + block);
                long a = 0, r = 0, g = 0, b = 0;
                for (int y = by; y < ey; y++) {
                    int row = y * w;
                    for (int x = bx; x < ex; x++) {
                        int c = px[row + x];
                        a += c >>> 24;
                        r += (c >> 16) & 0xFF;
                        g += (c >> 8) & 0xFF;
                        b += c & 0xFF;
                    }
                }
                int n = (ex - bx) * (ey - by);
                int avg = (int) (a / n) << 24 | (int) (r / n) << 16 | (int) (g / n) << 8 | (int) (b / n);
                for (int y = by; y < ey; y++) {
                    int row = y * w;
                    java.util.Arrays.fill(px, row + bx, row + ex, avg);
                }
            }
        }
        return new int[]{x0, y0, x1, y1};
    }

    // ================================================================== text

    /** A separate copy of a text, so changing it never touches the one kept for undo. */
    Annotation copyText() {
        Annotation a = new Annotation(Kind.TEXT, rgb, width, pts[0], pts[1]);
        a.text = text;
        a.fontSize = fontSize;
        a.textStyle = textStyle;
        a.raster = raster;
        a.rasterKey = rasterKey;
        return a;
    }

    boolean sameText(Annotation o) {
        return o != null && o.kind == Kind.TEXT && text.equals(o.text) && rgb == o.rgb && fontSize == o.fontSize
                && textStyle == o.textStyle && pts[0] == o.pts[0] && pts[1] == o.pts[1];
    }

    float x() {
        return pts[0];
    }

    float y() {
        return pts[1];
    }

    void moveTo(float x, float y) {
        pts[0] = x;
        pts[1] = y;
    }

    /** The letter masks for the current text, size and style (made again only when one of those changes). */
    private TextRaster raster() {
        String key = fontSize + "|" + textStyle + "|" + text;
        if (!key.equals(rasterKey)) {
            rasterKey = key;
            raster = null;
            rasterFailed = false;
            try {
                raster = TextRaster.render(text, fontSize, textStyle);
            } catch (Throwable t) {
                rasterFailed = true;
            }
        }
        return raster;
    }

    /** True if the font engine could not draw this text. */
    boolean textFailed() {
        raster();
        return rasterFailed;
    }

    private int[] paintText(int[] px, int w, int h) {
        TextRaster r = raster();
        if (r == null) return null;
        return r.paint(px, w, h, Math.round(pts[0]), Math.round(pts[1]), rgb);
    }

    /** The text box (with padding) in image pixels: x, y, w, h. Has a size even while the text is empty. */
    float[] textBounds() {
        TextRaster r = raster();
        float ax = Math.round(pts[0]), ay = Math.round(pts[1]);
        if (r == null) {
            float lh = fontSize * 1.2f;
            return new float[]{ax, ay, Math.max(2, fontSize * 0.1f), lh};
        }
        float[] b = r.bounds;
        return new float[]{ax + b[0], ay + b[1], Math.max(b[2], fontSize * 0.25f), b[3]};
    }

    boolean textContains(float ix, float iy) {
        float[] b = textBounds();
        return ix >= b[0] && ix <= b[0] + b[2] && iy >= b[1] && iy <= b[1] + b[3];
    }

    /** Where the caret goes before character index: x, top, height in image pixels. */
    float[] caretAt(int index) {
        index = Math.max(0, Math.min(text.length(), index));
        int lineStart = index == 0 ? 0 : text.lastIndexOf('\n', index - 1) + 1;
        int line = 0;
        for (int i = 0; i < lineStart; i++) {
            if (text.charAt(i) == '\n') line++;
        }
        float lh;
        float before;
        try {
            lh = TextRaster.lineHeight(fontSize);
            before = TextRaster.advance(text.substring(lineStart, index), fontSize);
        } catch (Throwable t) {
            lh = fontSize * 1.2f;
            before = 0;
        }
        return new float[]{Math.round(pts[0]) + before, Math.round(pts[1]) + line * lh, lh};
    }

    private float headLength() {
        return Math.max(width * 3.2f, 12f);
    }

    private float headHalfWidth() {
        return Math.max(width * 1.9f, 7f);
    }

    private void paintArrow(Mask m, float x0, float y0, float x1, float y1, float r) {
        float dx = x1 - x0, dy = y1 - y0;
        float len = (float) Math.hypot(dx, dy);
        if (len < 0.5f) {
            m.segment(x0, y0, x0, y0, r);
            return;
        }
        float ux = dx / len, uy = dy / len;
        // a short arrow gets a smaller head instead of a head longer than the arrow
        float scale = Math.min(1f, len * 0.6f / headLength());
        float hl = headLength() * scale;
        float hw = headHalfWidth() * scale;
        float bx = x1 - ux * hl, by = y1 - uy * hl;
        // the shaft stops inside the head so its round end never pokes out of the tip
        float sx = x1 - ux * hl * 0.6f, sy = y1 - uy * hl * 0.6f;
        m.segment(x0, y0, sx, sy, r);
        m.triangle(x1, y1, bx - uy * hw, by + ux * hw, bx + uy * hw, by - ux * hw);
    }

    /** Coverage (0..1) per pixel for the bounding box of one shape. */
    private static final class Mask {
        final int x0, y0, w, h;
        final float[] cov;

        Mask(int x0, int y0, int x1, int y1) {
            this.x0 = x0;
            this.y0 = y0;
            this.w = x1 - x0;
            this.h = y1 - y0;
            this.cov = new float[w * h];
        }

        private void put(int x, int y, float c) {
            if (c <= 0) return;
            int i = (y - y0) * w + (x - x0);
            if (c > cov[i]) cov[i] = Math.min(1f, c);
        }

        /** Thick line with round ends. */
        void segment(float ax, float ay, float bx, float by, float r) {
            int sx0 = Math.max(x0, (int) Math.floor(Math.min(ax, bx) - r - 1));
            int sx1 = Math.min(x0 + w, (int) Math.ceil(Math.max(ax, bx) + r + 1) + 1);
            int sy0 = Math.max(y0, (int) Math.floor(Math.min(ay, by) - r - 1));
            int sy1 = Math.min(y0 + h, (int) Math.ceil(Math.max(ay, by) + r + 1) + 1);
            float dx = bx - ax, dy = by - ay;
            float len2 = dx * dx + dy * dy;
            for (int y = sy0; y < sy1; y++) {
                float py = y + 0.5f;
                for (int x = sx0; x < sx1; x++) {
                    float px = x + 0.5f;
                    float t = len2 == 0 ? 0 : ((px - ax) * dx + (py - ay) * dy) / len2;
                    t = Math.max(0, Math.min(1, t));
                    float qx = ax + t * dx - px, qy = ay + t * dy - py;
                    float d = (float) Math.sqrt(qx * qx + qy * qy);
                    put(x, y, r + 0.5f - d);
                }
            }
        }

        /** Rectangle outline centred on the given edges, with square corners. */
        void rectRing(float rx0, float ry0, float rx1, float ry1, float r) {
            float reach = r + 1;
            for (int y = y0; y < y0 + h; y++) {
                float py = y + 0.5f;
                boolean middleRow = py > ry0 + reach && py < ry1 - reach;
                if (middleRow) {
                    // only the left and right edges can be hit on this row
                    rectSpan(y, py, (int) Math.floor(rx0 - reach), (int) Math.ceil(rx0 + reach), rx0, ry0, rx1, ry1, r);
                    rectSpan(y, py, (int) Math.floor(rx1 - reach), (int) Math.ceil(rx1 + reach), rx0, ry0, rx1, ry1, r);
                } else {
                    rectSpan(y, py, x0, x0 + w, rx0, ry0, rx1, ry1, r);
                }
            }
        }

        private void rectSpan(int y, float py, int from, int to, float rx0, float ry0, float rx1, float ry1, float r) {
            from = Math.max(x0, from);
            to = Math.min(x0 + w, to + 1);
            for (int x = from; x < to; x++) {
                float px = x + 0.5f;
                float d;
                if (px >= rx0 && px <= rx1 && py >= ry0 && py <= ry1) {
                    d = Math.min(Math.min(px - rx0, rx1 - px), Math.min(py - ry0, ry1 - py));
                } else {
                    float ox = Math.max(Math.max(rx0 - px, px - rx1), 0);
                    float oy = Math.max(Math.max(ry0 - py, py - ry1), 0);
                    d = Math.max(ox, oy);
                }
                put(x, y, r + 0.5f - d);
            }
        }

        /** Ellipse outline centred on the ellipse through the bounding box. */
        void ellipseRing(float cx, float cy, float a, float b, float r) {
            if (a < 0.5f || b < 0.5f) {
                // flat ellipse: a line
                segment(cx - a, cy - b, cx + a, cy + b, r);
                return;
            }
            float ia = a - r - 2, ib = b - r - 2; // inside this smaller ellipse nothing is painted
            for (int y = y0; y < y0 + h; y++) {
                float qy = y + 0.5f - cy;
                float skip = -1;
                if (ia > 0 && ib > 0 && Math.abs(qy) < ib) {
                    skip = ia * (float) Math.sqrt(1 - (qy / ib) * (qy / ib));
                }
                for (int x = x0; x < x0 + w; x++) {
                    float qx = x + 0.5f - cx;
                    if (Math.abs(qx) < skip) {
                        // jump to the right half of the ring
                        int jump = (int) Math.floor(cx + skip - 0.5f);
                        if (jump > x) x = jump;
                        continue;
                    }
                    float k0 = (float) Math.sqrt((qx / a) * (qx / a) + (qy / b) * (qy / b));
                    float k1 = (float) Math.sqrt((qx / (a * a)) * (qx / (a * a)) + (qy / (b * b)) * (qy / (b * b)));
                    float d = k1 == 0 ? Math.min(a, b) : Math.abs(k0 * (k0 - 1) / k1);
                    put(x, y, r + 0.5f - d);
                }
            }
        }

        /** Filled triangle. */
        void triangle(float ax, float ay, float bx, float by, float cx, float cy) {
            // make the winding consistent so "outside" is always the positive side
            float area = (bx - ax) * (cy - ay) - (by - ay) * (cx - ax);
            if (area < 0) {
                float tx = bx, ty = by;
                bx = cx;
                by = cy;
                cx = tx;
                cy = ty;
            }
            int sx0 = Math.max(x0, (int) Math.floor(Math.min(ax, Math.min(bx, cx)) - 1));
            int sx1 = Math.min(x0 + w, (int) Math.ceil(Math.max(ax, Math.max(bx, cx)) + 1) + 1);
            int sy0 = Math.max(y0, (int) Math.floor(Math.min(ay, Math.min(by, cy)) - 1));
            int sy1 = Math.min(y0 + h, (int) Math.ceil(Math.max(ay, Math.max(by, cy)) + 1) + 1);
            for (int y = sy0; y < sy1; y++) {
                float py = y + 0.5f;
                for (int x = sx0; x < sx1; x++) {
                    float px = x + 0.5f;
                    float d = Math.max(edge(ax, ay, bx, by, px, py),
                            Math.max(edge(bx, by, cx, cy, px, py), edge(cx, cy, ax, ay, px, py)));
                    put(x, y, 0.5f - d);
                }
            }
        }

        /**
         * Signed distance from p to the line a->b. With the winding fixed in {@link #triangle} (positive area),
         * points inside have a positive cross product for every edge, so this is negative inside, positive outside.
         */
        private static float edge(float ax, float ay, float bx, float by, float px, float py) {
            float dx = bx - ax, dy = by - ay;
            float len = (float) Math.sqrt(dx * dx + dy * dy);
            if (len == 0) return 0;
            return ((px - ax) * dy - (py - ay) * dx) / len;
        }

        void composite(int[] px, int imgW, int rgb) {
            int sr = (rgb >> 16) & 0xFF, sg = (rgb >> 8) & 0xFF, sb = rgb & 0xFF;
            for (int y = 0; y < h; y++) {
                int row = (y0 + y) * imgW + x0;
                for (int x = 0; x < w; x++) {
                    float a = cov[y * w + x];
                    if (a <= 0) continue;
                    int i = row + x;
                    int d = px[i];
                    if (a >= 1) {
                        px[i] = 0xFF000000 | rgb;
                        continue;
                    }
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
}
