package com.shutterbug.gallery;

import java.util.stream.IntStream;

/**
 * The editor's colour adjustments: brightness, contrast, saturation, warmth and a vignette. They change the
 * photo underneath the drawings (so a red arrow stays exactly red) and are worked out on the processor only
 * when a slider moves, so nothing runs while you just look at the picture.
 */
final class ColorAdjust {
    int brightness; // -100..100
    int contrast;   // -100..100
    int saturation; // -100..100
    int warmth;     // -100..100 (cooler .. warmer)
    int vignette;   // 0..100

    /** Starting points for the sliders: each sets all five, to be fine-tuned after. */
    enum Preset {
        VIVID("Vivid", "Stronger colors and a little more contrast", 0, 15, 35, 0, 0),
        WARM("Warm", "Warmer, a little more colorful", 0, 0, 10, 45, 0),
        COOL("Cool", "Cooler and crisp", 0, 5, 0, -40, 0),
        FADED("Faded", "Soft, washed out colors", 10, -30, -35, 5, 0),
        DRAMA("Drama", "Hard contrast, muted colors and dark corners", -5, 40, -10, 0, 55),
        MONO("B&W", "Black and white with a bit more contrast", 0, 15, -100, 0, 0),
        GOLDEN("Golden", "Golden hour: warm, bright and glowing, with soft corners", 5, 5, 20, 60, 25),
        NIGHT("Night", "Darker and blue, with dark corners", -20, 10, -20, -50, 40);

        final String label, description;
        final int brightness, contrast, saturation, warmth, vignette;

        Preset(String label, String description, int brightness, int contrast, int saturation, int warmth, int vignette) {
            this.label = label;
            this.description = description;
            this.brightness = brightness;
            this.contrast = contrast;
            this.saturation = saturation;
            this.warmth = warmth;
            this.vignette = vignette;
        }
    }

    void set(Preset p) {
        set(p.brightness, p.contrast, p.saturation, p.warmth, p.vignette);
    }

    void set(int brightness, int contrast, int saturation, int warmth, int vignette) {
        this.brightness = clamp(brightness, -100, 100);
        this.contrast = clamp(contrast, -100, 100);
        this.saturation = clamp(saturation, -100, 100);
        this.warmth = clamp(warmth, -100, 100);
        this.vignette = clamp(vignette, 0, 100);
    }

    boolean matches(int brightness, int contrast, int saturation, int warmth, int vignette) {
        return this.brightness == brightness && this.contrast == contrast && this.saturation == saturation
                && this.warmth == warmth && this.vignette == vignette;
    }

    private static int clamp(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }

    boolean isNeutral() {
        return brightness == 0 && contrast == 0 && saturation == 0 && warmth == 0 && vignette == 0;
    }

    void reset() {
        brightness = contrast = saturation = warmth = vignette = 0;
    }

    /** dst = src with the adjustments (alpha kept). Rows are done in parallel. */
    void apply(int[] src, int[] dst, int w, int h) {
        if (isNeutral()) {
            System.arraycopy(src, 0, dst, 0, src.length);
            return;
        }
        final float bright = brightness / 100f * 0.35f;
        final float c = contrast / 100f;
        final float contrastK = c >= 0 ? 1 + c * 1.5f : 1 + c * 0.9f;
        final float satK = 1 + saturation / 100f * (saturation > 0 ? 1.0f : 1.0f);
        final float warm = warmth / 100f * 0.12f;
        final float vig = vignette / 100f;
        final float cx = (w - 1) / 2f, cy = (h - 1) / 2f;
        final float maxD = (float) Math.sqrt(cx * cx + cy * cy);
        IntStream.range(0, h).parallel().forEach(y -> {
            float dy = (y - cy);
            int row = y * w;
            for (int x = 0; x < w; x++) {
                int p = src[row + x];
                float r = ((p >> 16) & 255) / 255f;
                float g = ((p >> 8) & 255) / 255f;
                float b = (p & 255) / 255f;
                // warmth: a little more red, a little less blue (or the other way round)
                r += warm;
                b -= warm;
                // brightness, then contrast around the middle grey
                r = (r + bright - 0.5f) * contrastK + 0.5f;
                g = (g + bright - 0.5f) * contrastK + 0.5f;
                b = (b + bright - 0.5f) * contrastK + 0.5f;
                // saturation: away from or towards the pixel's own grey
                float lum = 0.2126f * r + 0.7152f * g + 0.0722f * b;
                r = lum + (r - lum) * satK;
                g = lum + (g - lum) * satK;
                b = lum + (b - lum) * satK;
                if (vig > 0) {
                    float dx = x - cx;
                    float d = (float) Math.sqrt(dx * dx + dy * dy) / maxD; // 0 in the middle, 1 in the corners
                    float t = Math.max(0, Math.min(1, (d - 0.35f) / 0.65f));
                    float k = 1 - vig * 0.85f * t * t * (3 - 2 * t);
                    r *= k;
                    g *= k;
                    b *= k;
                }
                dst[row + x] = (p & 0xFF000000) | (clamp(r) << 16) | (clamp(g) << 8) | clamp(b);
            }
        });
    }

    private static int clamp(float v) {
        int i = Math.round(v * 255f);
        return i < 0 ? 0 : Math.min(255, i);
    }
}
