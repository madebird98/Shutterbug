package com.shutterbug.capture;

import java.util.stream.IntStream;

/**
 * Turns the six 90 degree cube faces of a panorama into one equirectangular image (360 x 180 degrees, twice as
 * wide as high), the usual format for 360 degree photos. The middle of the image is the direction the player
 * faced; left and right edges meet behind them.
 *
 * Faces come in the game's own panorama order: front, right, back, left, up, down. Everything here is plain
 * maths with no game classes, so it can be tested on its own.
 */
public final class PanoramaStitcher {
    /** forward, right and screen-up vector of each face, relative to the front face. */
    static final float[][][] FACES = {
            {{0, 0, 1}, {1, 0, 0}, {0, 1, 0}},    // 0 front
            {{1, 0, 0}, {0, 0, -1}, {0, 1, 0}},   // 1 right (turned 90 degrees right)
            {{0, 0, -1}, {-1, 0, 0}, {0, 1, 0}},  // 2 back
            {{-1, 0, 0}, {0, 0, 1}, {0, 1, 0}},   // 3 left
            {{0, 1, 0}, {1, 0, 0}, {0, 0, -1}},   // 4 up (looking up, the top of the picture is behind)
            {{0, -1, 0}, {1, 0, 0}, {0, 0, 1}},   // 5 down
    };

    public interface PixelSink {
        void set(int x, int y, int argb);
    }

    private PanoramaStitcher() {}

    /** Which face a direction falls on. */
    static int faceFor(double dx, double dy, double dz) {
        double ax = Math.abs(dx), ay = Math.abs(dy), az = Math.abs(dz);
        if (ay >= ax && ay >= az) return dy > 0 ? 4 : 5;
        if (ax >= az) return dx > 0 ? 1 : 3;
        return dz > 0 ? 0 : 2;
    }

    /**
     * Fills a width x height equirectangular image from the faces (each size x size ARGB, row by row).
     * Rows are done in parallel; sink must accept calls from several threads for different pixels.
     */
    public static void stitch(int[][] faces, int size, int width, int height, PixelSink sink) {
        double[] sinLon = new double[width];
        double[] cosLon = new double[width];
        for (int x = 0; x < width; x++) {
            double lon = (x + 0.5) * 2 * Math.PI / width - Math.PI;
            sinLon[x] = Math.sin(lon);
            cosLon[x] = Math.cos(lon);
        }
        IntStream.range(0, height).parallel().forEach(y -> {
            double lat = Math.PI / 2 - (y + 0.5) * Math.PI / height;
            double cl = Math.cos(lat), sl = Math.sin(lat);
            for (int x = 0; x < width; x++) {
                double dx = cl * sinLon[x], dy = sl, dz = cl * cosLon[x];
                int f = faceFor(dx, dy, dz);
                float[][] v = FACES[f];
                double a = dx * v[0][0] + dy * v[0][1] + dz * v[0][2];
                double u = (dx * v[1][0] + dy * v[1][1] + dz * v[1][2]) / a;
                double w = (dx * v[2][0] + dy * v[2][1] + dz * v[2][2]) / a;
                double sx = (u + 1) * 0.5 * size - 0.5;
                double sy = (1 - w) * 0.5 * size - 0.5;
                sink.set(x, y, bilinear(faces[f], size, sx, sy));
            }
        });
    }

    /**
     * The other way round: cuts the six faces (size x size each, game order) out of an equirectangular
     * panorama, for the title screen background.
     */
    public static int[][] toFaces(int[] equirect, int width, int height, int size) {
        int[][] faces = new int[6][size * size];
        for (int f = 0; f < 6; f++) {
            float[][] v = FACES[f];
            int[] out = faces[f];
            IntStream.range(0, size).parallel().forEach(y -> {
                double w = 1 - 2 * (y + 0.5) / size;
                for (int x = 0; x < size; x++) {
                    double u = 2 * (x + 0.5) / size - 1;
                    double dx = v[0][0] + u * v[1][0] + w * v[2][0];
                    double dy = v[0][1] + u * v[1][1] + w * v[2][1];
                    double dz = v[0][2] + u * v[1][2] + w * v[2][2];
                    double lon = Math.atan2(dx, dz);
                    double lat = Math.atan2(dy, Math.sqrt(dx * dx + dz * dz));
                    double sx = (lon / (2 * Math.PI) + 0.5) * width - 0.5;
                    double sy = (0.5 - lat / Math.PI) * height - 0.5;
                    out[y * size + x] = bilinearWrap(equirect, width, height, sx, sy);
                }
            });
        }
        return faces;
    }

    /** Like bilinear, but wraps around left / right (the panorama's edges meet behind you). */
    private static int bilinearWrap(int[] px, int w, int h, double x, double y) {
        if (y < 0) y = 0;
        if (y > h - 1) y = h - 1;
        int x0 = (int) Math.floor(x), y0 = (int) y;
        double fx = x - x0, fy = y - y0;
        int x1 = x0 + 1, y1 = Math.min(h - 1, y0 + 1);
        x0 = ((x0 % w) + w) % w;
        x1 = ((x1 % w) + w) % w;
        int c00 = px[y0 * w + x0], c10 = px[y0 * w + x1], c01 = px[y1 * w + x0], c11 = px[y1 * w + x1];
        return 0xFF000000 | mix(c00 >> 16, c10 >> 16, c01 >> 16, c11 >> 16, fx, fy) << 16
                | mix(c00 >> 8, c10 >> 8, c01 >> 8, c11 >> 8, fx, fy) << 8 | mix(c00, c10, c01, c11, fx, fy);
    }

    private static int bilinear(int[] px, int size, double x, double y) {
        if (x < 0) x = 0;
        if (y < 0) y = 0;
        if (x > size - 1) x = size - 1;
        if (y > size - 1) y = size - 1;
        int x0 = (int) x, y0 = (int) y;
        int x1 = Math.min(size - 1, x0 + 1), y1 = Math.min(size - 1, y0 + 1);
        double fx = x - x0, fy = y - y0;
        int c00 = px[y0 * size + x0], c10 = px[y0 * size + x1], c01 = px[y1 * size + x0], c11 = px[y1 * size + x1];
        int r = mix(c00 >> 16, c10 >> 16, c01 >> 16, c11 >> 16, fx, fy);
        int g = mix(c00 >> 8, c10 >> 8, c01 >> 8, c11 >> 8, fx, fy);
        int b = mix(c00, c10, c01, c11, fx, fy);
        return 0xFF000000 | r << 16 | g << 8 | b;
    }

    private static int mix(int a, int b, int c, int d, double fx, double fy) {
        a &= 0xFF;
        b &= 0xFF;
        c &= 0xFF;
        d &= 0xFF;
        double top = a + (b - a) * fx;
        double bottom = c + (d - c) * fx;
        return (int) Math.round(top + (bottom - top) * fy);
    }
}
