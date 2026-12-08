package com.shutterbug.gallery;

import java.util.stream.IntStream;

/**
 * Draws the view into a 360 degree panorama (equirectangular, twice as wide as high): for every screen pixel the
 * direction it looks in is turned into a spot in the panorama. Plain maths, no game classes; rows run in
 * parallel. Uses a fast arctangent accurate to about 0.0006 degrees, far below one panorama pixel.
 */
final class PanoramaProjection {
    private static final float PI = (float) Math.PI;

    private PanoramaProjection() {}

    /**
     * Fills dst (vw x vh, ABGR as stored by NativeImage) with the view looking at yaw / pitch (degrees, yaw to
     * the right, pitch up) with a vertical field of view of vfov degrees. step 2 draws every other pixel as a
     * 2x2 block (for quick redraws while dragging); smooth blends neighbouring panorama pixels.
     */
    static void project(int[] src, int sw, int sh, float yaw, float pitch, float vfov,
                        int[] dst, int vw, int vh, int step, boolean smooth) {
        float f = (float) (0.5 * vh / Math.tan(Math.toRadians(vfov) / 2));
        float cy = (float) Math.cos(Math.toRadians(yaw)), sy = (float) Math.sin(Math.toRadians(yaw));
        float cp = (float) Math.cos(Math.toRadians(pitch)), sp = (float) Math.sin(Math.toRadians(pitch));
        int rows = (vh + step - 1) / step;
        IntStream.range(0, rows).parallel().forEach(r -> {
            int j = r * step;
            int jEnd = Math.min(vh, j + step);
            float ry = -(j + step * 0.5f - vh * 0.5f) / f;
            float yUp = ry * cp + sp;      // pitch: rotate the ray around the sideways axis
            float zFw = -ry * sp + cp;
            for (int i = 0; i < vw; i += step) {
                float rx = (i + step * 0.5f - vw * 0.5f) / f;
                float x2 = rx * cy + zFw * sy; // yaw: rotate around the vertical axis
                float z2 = -rx * sy + zFw * cy;
                float lon = atan2(x2, z2);
                float lat = atan2(yUp, (float) Math.sqrt(x2 * x2 + z2 * z2));
                float u = (lon / (2 * PI) + 0.5f) * sw - 0.5f;
                float v = (0.5f - lat / PI) * sh - 0.5f;
                int argb = smooth ? bilinear(src, sw, sh, u, v) : nearest(src, sw, sh, u, v);
                int abgr = (argb & 0xFF00FF00) | ((argb >> 16) & 0xFF) | ((argb & 0xFF) << 16);
                int iEnd = Math.min(vw, i + step);
                for (int y = j; y < jEnd; y++) {
                    int row = y * vw;
                    for (int x = i; x < iEnd; x++) dst[row + x] = abgr;
                }
            }
        });
    }

    private static int nearest(int[] src, int sw, int sh, float u, float v) {
        int x = Math.round(u);
        int y = Math.round(v);
        x = ((x % sw) + sw) % sw;
        y = y < 0 ? 0 : y >= sh ? sh - 1 : y;
        return src[y * sw + x];
    }

    private static int bilinear(int[] src, int sw, int sh, float u, float v) {
        int x0 = (int) Math.floor(u);
        int y0 = (int) Math.floor(v);
        float fx = u - x0, fy = v - y0;
        int x1 = x0 + 1, y1 = y0 + 1;
        x0 = ((x0 % sw) + sw) % sw; // wraps around left / right
        x1 = ((x1 % sw) + sw) % sw;
        y0 = y0 < 0 ? 0 : y0 >= sh ? sh - 1 : y0;
        y1 = y1 < 0 ? 0 : y1 >= sh ? sh - 1 : y1;
        int a = src[y0 * sw + x0], b = src[y0 * sw + x1], c = src[y1 * sw + x0], d = src[y1 * sw + x1];
        return 0xFF000000
                | mix(a >> 16, b >> 16, c >> 16, d >> 16, fx, fy) << 16
                | mix(a >> 8, b >> 8, c >> 8, d >> 8, fx, fy) << 8
                | mix(a, b, c, d, fx, fy);
    }

    private static int mix(int a, int b, int c, int d, float fx, float fy) {
        a &= 0xFF;
        b &= 0xFF;
        c &= 0xFF;
        d &= 0xFF;
        float top = a + (b - a) * fx;
        float bottom = c + (d - c) * fx;
        return (int) (top + (bottom - top) * fy + 0.5f);
    }

    /** atan2 with a polynomial, much faster than Math.atan2; max error about 1e-5 radians. */
    static float atan2(float y, float x) {
        float ax = Math.abs(x), ay = Math.abs(y);
        float mx = Math.max(ax, ay);
        if (mx == 0) return 0;
        float a = Math.min(ax, ay) / mx;
        float s = a * a;
        // Abramowitz & Stegun 4.4.49: atan(a) for 0 <= a <= 1, error at most 1e-5
        float r = a * (0.9998660f + s * (-0.3302995f + s * (0.1801410f + s * (-0.0851330f + s * 0.0208351f))));
        if (ay > ax) r = PI / 2 - r;
        if (x < 0) r = PI - r;
        return y < 0 ? -r : r;
    }
}
