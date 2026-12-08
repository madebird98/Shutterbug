package com.shutterbug.gallery;

import java.util.List;

/**
 * The editor's pixels, all ARGB and full image size:
 * <ul>
 *   <li>base: the original image, never changed</li>
 *   <li>committed: base plus every finished shape</li>
 *   <li>work: committed plus the shape being drawn right now (this is what is shown)</li>
 * </ul>
 * Changes are tracked as a dirty rectangle so only that part is copied to the GPU texture.
 */
final class EditorCanvas {
    final int w;
    final int h;
    private final int[] original; // the image as loaded, before colour adjustments
    private final int[] base;
    private final int[] committed;
    final int[] work;

    private int[] previewArea; // where the in-progress shape was painted into work
    private int dx0, dy0, dx1, dy1; // dirty rect, x1/y1 exclusive
    private boolean dirty;

    EditorCanvas(int[] argb, int w, int h) {
        this.w = w;
        this.h = h;
        this.original = argb.clone();
        this.base = argb;
        this.committed = argb.clone();
        this.work = argb.clone();
        markDirty(0, 0, w, h);
    }

    /** Colour adjustments: the base becomes the original with them, then the shapes are painted again. */
    void adjust(ColorAdjust a, List<Annotation> shapes) {
        a.apply(original, base, w, h);
        rebuild(shapes);
    }

    /** Pixels with every committed shape, for saving. */
    int[] committed() {
        return committed;
    }

    boolean hasAlpha() {
        for (int p : base) {
            if ((p >>> 24) != 0xFF) return true;
        }
        return false;
    }

    /** Shows a shape that is still being drawn (null = remove the previous preview). */
    void preview(Annotation shape) {
        restorePreview();
        if (shape != null && shape.isVisible()) {
            previewArea = shape.paint(work, w, h);
            if (previewArea != null) markDirty(previewArea);
        }
    }

    /** Makes a finished shape permanent. */
    void commit(Annotation shape) {
        restorePreview();
        int[] area = shape.paint(committed, w, h);
        if (area != null) {
            copyRect(committed, work, area);
            markDirty(area);
        }
    }

    /** Starts over from the original image and repaints the given shapes (after undo). */
    void rebuild(List<Annotation> shapes) {
        previewArea = null;
        System.arraycopy(base, 0, committed, 0, base.length);
        for (Annotation a : shapes) {
            a.paint(committed, w, h);
        }
        System.arraycopy(committed, 0, work, 0, committed.length);
        markDirty(0, 0, w, h);
    }

    private void restorePreview() {
        if (previewArea != null) {
            copyRect(committed, work, previewArea);
            markDirty(previewArea);
            previewArea = null;
        }
    }

    private void copyRect(int[] from, int[] to, int[] r) {
        int rw = r[2] - r[0];
        for (int y = r[1]; y < r[3]; y++) {
            int i = y * w + r[0];
            System.arraycopy(from, i, to, i, rw);
        }
    }

    private void markDirty(int[] r) {
        markDirty(r[0], r[1], r[2], r[3]);
    }

    private void markDirty(int x0, int y0, int x1, int y1) {
        if (!dirty) {
            dx0 = x0;
            dy0 = y0;
            dx1 = x1;
            dy1 = y1;
            dirty = true;
        } else {
            dx0 = Math.min(dx0, x0);
            dy0 = Math.min(dy0, y0);
            dx1 = Math.max(dx1, x1);
            dy1 = Math.max(dy1, y1);
        }
    }

    /** Hands the changed area to the uploader and clears it. Returns false if nothing changed. */
    boolean flush(DirtyWriter writer) {
        if (!dirty) return false;
        dirty = false;
        writer.write(work, w, dx0, dy0, dx1, dy1);
        return true;
    }

    interface DirtyWriter {
        void write(int[] argb, int stride, int x0, int y0, int x1, int y1);
    }
}
