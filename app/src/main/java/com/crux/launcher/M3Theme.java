package com.crux.launcher;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;

/**
 * Pure-Java Material 3 tonal palette and component helper (API 16+ safe, zero external deps).
 */
public final class M3Theme {

    private M3Theme() {}

    public static final class Palette {
        public final int seed;
        public final boolean light;
        public final int surface;
        public final int surfaceLow;
        public final int surfaceContainer;
        public final int surfaceHigh;
        public final int primary;
        public final int onPrimary;
        public final int primaryContainer;
        public final int onPrimaryContainer;
        public final int secondaryContainer;
        public final int onSecondaryContainer;
        public final int onSurface;
        public final int onSurfaceVariant;
        public final int outline;
        public final int outlineVariant;

        Palette(int seed, boolean light,
                int surface, int surfaceLow, int surfaceContainer, int surfaceHigh,
                int primary, int onPrimary,
                int primaryContainer, int onPrimaryContainer,
                int secondaryContainer, int onSecondaryContainer,
                int onSurface, int onSurfaceVariant,
                int outline, int outlineVariant) {
            this.seed = seed;
            this.light = light;
            this.surface = surface;
            this.surfaceLow = surfaceLow;
            this.surfaceContainer = surfaceContainer;
            this.surfaceHigh = surfaceHigh;
            this.primary = primary;
            this.onPrimary = onPrimary;
            this.primaryContainer = primaryContainer;
            this.onPrimaryContainer = onPrimaryContainer;
            this.secondaryContainer = secondaryContainer;
            this.onSecondaryContainer = onSecondaryContainer;
            this.onSurface = onSurface;
            this.onSurfaceVariant = onSurfaceVariant;
            this.outline = outline;
            this.outlineVariant = outlineVariant;
        }
    }

    public static Palette fromSeed(int seed, boolean light) {
        float[] hsv = new float[3];
        Color.colorToHSV(seed, hsv);
        float h = hsv[0];
        float s = hsv[1];
        float baseSat = s > 0.08f ? s : 0.65f;

        if (!light) {
            int surface = hsvColor(h, clamp(s * 0.22f, 0f, 0.18f), 0.09f);
            int surfaceLow = hsvColor(h, clamp(s * 0.26f, 0f, 0.22f), 0.13f);
            int surfaceContainer = hsvColor(h, clamp(s * 0.30f, 0f, 0.26f), 0.17f);
            int surfaceHigh = hsvColor(h, clamp(s * 0.32f, 0f, 0.28f), 0.22f);

            int primary = hsvColor(h, clamp(baseSat, 0.45f, 0.80f), 0.94f);
            int onPrimary = contrastOn(primary, hsvColor(h, clamp(baseSat, 0.2f, 0.7f), 0.14f), 0xFFFFFFFF);
            int primaryContainer = hsvColor(h, clamp(baseSat * 0.80f, 0.30f, 0.68f), 0.32f);
            int onPrimaryContainer = hsvColor(h, clamp(baseSat * 0.25f, 0.05f, 0.24f), 0.96f);

            int secondaryContainer = hsvColor(h, clamp(baseSat * 0.42f, 0.18f, 0.38f), 0.28f);
            int onSecondaryContainer = hsvColor(h, clamp(baseSat * 0.22f, 0.04f, 0.24f), 0.95f);

            int onSurface = hsvColor(h, 0.04f, 0.95f);
            int onSurfaceVariant = hsvColor(h, 0.10f, 0.76f);
            int outline = hsvColor(h, 0.12f, 0.54f);
            int outlineVariant = hsvColor(h, 0.16f, 0.32f);

            return new Palette(seed, false, surface, surfaceLow, surfaceContainer, surfaceHigh,
                    primary, onPrimary, primaryContainer, onPrimaryContainer,
                    secondaryContainer, onSecondaryContainer, onSurface, onSurfaceVariant,
                    outline, outlineVariant);
        } else {
            int surface = hsvColor(h, clamp(s * 0.08f, 0f, 0.06f), 0.98f);
            int surfaceLow = hsvColor(h, clamp(s * 0.10f, 0f, 0.09f), 0.94f);
            int surfaceContainer = hsvColor(h, clamp(s * 0.12f, 0f, 0.11f), 0.91f);
            int surfaceHigh = hsvColor(h, clamp(s * 0.14f, 0f, 0.13f), 0.87f);

            int primary = hsvColor(h, clamp(baseSat, 0.52f, 0.86f), 0.72f);
            int onPrimary = contrastOn(primary, 0xFF141519, 0xFFFFFFFF);
            int primaryContainer = hsvColor(h, clamp(baseSat * 0.32f, 0.16f, 0.34f), 0.93f);
            int onPrimaryContainer = hsvColor(h, clamp(baseSat * 0.82f, 0.35f, 0.80f), 0.22f);

            int secondaryContainer = hsvColor(h, clamp(baseSat * 0.26f, 0.12f, 0.28f), 0.88f);
            int onSecondaryContainer = hsvColor(h, clamp(baseSat * 0.65f, 0.25f, 0.70f), 0.24f);

            int onSurface = 0xFF1A1C20;
            int onSurfaceVariant = 0xFF45484F;
            int outline = 0xFF74777F;
            int outlineVariant = 0xFFC5C7D0;

            return new Palette(seed, true, surface, surfaceLow, surfaceContainer, surfaceHigh,
                    primary, onPrimary, primaryContainer, onPrimaryContainer,
                    secondaryContainer, onSecondaryContainer, onSurface, onSurfaceVariant,
                    outline, outlineVariant);
        }
    }

    /** Extracts a vibrant dominant seed from album art (fast sampled quantization). */
    public static int extractSeedFromBitmap(Bitmap bmp, int fallbackSeed) {
        if (bmp == null || bmp.isRecycled()) return fallbackSeed;
        int w = bmp.getWidth();
        int h = bmp.getHeight();
        if (w <= 0 || h <= 0) return fallbackSeed;

        int stepX = Math.max(1, w / 16);
        int stepY = Math.max(1, h / 16);
        final int bins = 24;
        float[] binScore = new float[bins];
        float[] binHue = new float[bins];
        float[] binSat = new float[bins];
        float[] binVal = new float[bins];
        float[] hsv = new float[3];

        for (int y = 0; y < h; y += stepY) {
            for (int x = 0; x < w; x += stepX) {
                int px = bmp.getPixel(x, y);
                if (Color.alpha(px) < 128) continue;
                Color.colorToHSV(px, hsv);
                float sat = hsv[1];
                float val = hsv[2];
                if (val < 0.15f || (val > 0.95f && sat < 0.14f) || sat < 0.14f) continue;

                int b = ((int) (hsv[0] / 15f)) % bins;
                float weight = (0.35f + sat * 1.8f) * (0.45f + 0.55f * val);
                binScore[b] += weight;
                binHue[b] += hsv[0] * weight;
                binSat[b] += sat * weight;
                binVal[b] += val * weight;
            }
        }

        int best = -1;
        float bestScore = 0f;
        for (int i = 0; i < bins; i++) {
            if (binScore[i] > bestScore) {
                bestScore = binScore[i];
                best = i;
            }
        }
        if (best < 0 || bestScore <= 0f) return fallbackSeed;

        float meanH = binHue[best] / bestScore;
        float meanS = clamp((binSat[best] / bestScore) * 1.08f, 0.44f, 0.86f);
        float meanV = clamp(binVal[best] / bestScore, 0.55f, 0.92f);
        return hsvColor(meanH, meanS, meanV);
    }

    public static Palette fromBitmap(Bitmap bmp, int fallbackSeed, boolean light) {
        return fromSeed(extractSeedFromBitmap(bmp, fallbackSeed), light);
    }

    public static GradientDrawable cardDrawable(int fillColor, int strokeColor, float cornerPx, int strokePx) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.RECTANGLE);
        d.setColor(fillColor);
        d.setCornerRadius(cornerPx);
        if (strokePx > 0 && Color.alpha(strokeColor) > 0) {
            d.setStroke(strokePx, strokeColor);
        }
        return d;
    }

    public static GradientDrawable pillDrawable(int fillColor, int strokeColor, int strokePx) {
        return cardDrawable(fillColor, strokeColor, 999f, strokePx);
    }

    public static int withAlpha(int color, int alpha) {
        return Color.argb(Math.max(0, Math.min(255, alpha)),
                Color.red(color), Color.green(color), Color.blue(color));
    }

    public static int blend(int c1, int c2, float ratio) {
        float r = clamp(ratio, 0f, 1f);
        float inv = 1f - r;
        int a = Math.round(Color.alpha(c1) * inv + Color.alpha(c2) * r);
        int red = Math.round(Color.red(c1) * inv + Color.red(c2) * r);
        int g = Math.round(Color.green(c1) * inv + Color.green(c2) * r);
        int b = Math.round(Color.blue(c1) * inv + Color.blue(c2) * r);
        return Color.argb(a, red, g, b);
    }

    public static int contrastOn(int bgColor, int darkFg, int lightFg) {
        float lum = (0.299f * Color.red(bgColor)
                + 0.587f * Color.green(bgColor)
                + 0.114f * Color.blue(bgColor)) / 255f;
        return lum > 0.60f ? darkFg : lightFg;
    }

    /**
     * Authentic Material 3 Switch (52dp x 32dp track, 24dp ON thumb / 16dp OFF thumb + 2dp outline).
     */
    public static FrameLayout createSwitch(Context ctx, float s, boolean on, Palette pal) {
        FrameLayout sw = new FrameLayout(ctx);
        int strokeW = Math.max(1, Math.round(2f * s));
        GradientDrawable track = new GradientDrawable();
        track.setShape(GradientDrawable.RECTANGLE);
        track.setCornerRadius(16f * s);
        if (on) {
            track.setColor(pal.primary);
        } else {
            track.setColor(pal.surfaceHigh);
            track.setStroke(strokeW, pal.outline);
        }
        sw.setBackground(track);

        View thumb = new View(ctx);
        GradientDrawable k = new GradientDrawable();
        k.setShape(GradientDrawable.OVAL);
        k.setColor(on ? pal.onPrimary : pal.outline);
        thumb.setBackground(k);

        int knobSz = Math.round((on ? 24f : 16f) * s);
        FrameLayout.LayoutParams klp = new FrameLayout.LayoutParams(knobSz, knobSz);
        klp.gravity = (on ? Gravity.RIGHT : Gravity.LEFT) | Gravity.CENTER_VERTICAL;
        int margin = Math.round((on ? 4f : 8f) * s);
        klp.leftMargin = margin;
        klp.rightMargin = margin;
        sw.addView(thumb, klp);
        return sw;
    }

    private static int hsvColor(float h, float s, float v) {
        return Color.HSVToColor(new float[]{(h % 360f + 360f) % 360f, clamp(s, 0f, 1f), clamp(v, 0f, 1f)});
    }

    private static float clamp(float val, float min, float max) {
        return Math.max(min, Math.min(max, val));
    }
}
