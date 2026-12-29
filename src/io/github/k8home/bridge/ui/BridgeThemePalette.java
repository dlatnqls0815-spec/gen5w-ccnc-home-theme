package io.github.k8home.bridge.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.ClipDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.StateListDrawable;
import android.view.Gravity;
import android.view.View;

/**
 * Multi-theme visual palette, font loader, drawable factories, and lightweight vector views
 * for the embedded K8 ccNC Media Bridge UI (Java 8 / Android API 19 KitKat).
 */
public final class BridgeThemePalette {
    public static final float RADIUS_SHARP = 4f;
    public static final float RADIUS_ART = 6f;

    public final String season;
    public final boolean dayTone;
    public final String bgMode;

    public final int panelBg;
    public final int railBg;
    public final int cardBg;
    public final int cardCaptionBg;
    public final int rowBg;
    public final int rowActiveBg;
    public final int btnBg;
    public final int btnPressedBg;
    public final int border;
    public final int hairline;
    public final int accent;
    public final int accentText;
    public final int accentMuted;
    public final int chipActiveBg;
    public final int progressBg;
    public final int progressFill;
    public final int ringBorder;
    public final int ringNeutral;
    public final int textPrimary;
    public final int textSecondary;
    public final int textMuted;
    public final int textDim;
    public final int sungText;
    public final int unsungText;

    private static volatile Typeface fontRegular;
    private static volatile Typeface fontMedium;
    private static volatile boolean fontsLoaded;

    private BridgeThemePalette(
            String season, boolean dayTone, String bgMode,
            int panelBg, int railBg, int cardBg, int cardCaptionBg,
            int rowBg, int rowActiveBg, int btnBg, int btnPressedBg,
            int border, int hairline,
            int accent, int accentText, int accentMuted, int chipActiveBg,
            int progressBg, int progressFill, int ringBorder, int ringNeutral,
            int textPrimary, int textSecondary, int textMuted, int textDim,
            int sungText, int unsungText) {
        this.season = season;
        this.dayTone = dayTone;
        this.bgMode = bgMode;
        this.panelBg = panelBg;
        this.railBg = railBg;
        this.cardBg = cardBg;
        this.cardCaptionBg = cardCaptionBg;
        this.rowBg = rowBg;
        this.rowActiveBg = rowActiveBg;
        this.btnBg = btnBg;
        this.btnPressedBg = btnPressedBg;
        this.border = border;
        this.hairline = hairline;
        this.accent = accent;
        this.accentText = accentText;
        this.accentMuted = accentMuted;
        this.chipActiveBg = chipActiveBg;
        this.progressBg = progressBg;
        this.progressFill = progressFill;
        this.ringBorder = ringBorder;
        this.ringNeutral = ringNeutral;
        this.textPrimary = textPrimary;
        this.textSecondary = textSecondary;
        this.textMuted = textMuted;
        this.textDim = textDim;
        this.sungText = sungText;
        this.unsungText = unsungText;
    }

    public static BridgeThemePalette of(String season, boolean dayTone, String bgMode) {
        String s = season == null ? "none" : season.trim().toLowerCase(java.util.Locale.US);
        String bg = bgMode == null ? "" : bgMode.trim().toLowerCase(java.util.Locale.US);
        if (s.isEmpty()) s = "none";

        // initiald is always night-locked even when dayTone is true.
        if ("initiald".equals(s)) {
            return new BridgeThemePalette(
                "initiald", false, bg,
                0xDC101014, 0xE60C0C10, 0xE218181E, 0xE81B1B22,
                0xD415151A, 0x4AE62438, 0xDC1C1C24, 0x55E62438,
                0x4AECECE8, 0x26ECECE8,
                0xFFE62438, 0xFFFFFFFF, 0xFFE86A78, 0x4AE62438,
                0x36FFFFFF, 0xFFE62438, 0xFFE62438, 0x5CECECE8,
                0xFFF5F5F2, 0xFFD0D0CC, 0xFF969692, 0xFF7A7A76,
                0xFFFFFFFF, 0x66F5F5F2
            );
        }

        if ("christmas".equals(s)) {
            if (dayTone) {
                return new BridgeThemePalette(
                    "christmas", true, bg,
                    0xCCF2F7FD, 0xD8E8F1FB, 0xE6FFFFFF, 0xF0FFFFFF,
                    0xD8FFFFFF, 0x30967840, 0xE0FFFFFF, 0x2E8A6A28,
                    0x44967840, 0x22967840,
                    0xFF8A6A28, 0xFF7D5F22, 0xFF8A6A28, 0x2A967840,
                    0x261B2432, 0xFF967840, 0xFF967840, 0x44967840,
                    0xFF1B2432, 0xFF4E5C70, 0xFF6B788A, 0xFF818FA0,
                    0xFF1B2432, 0x661B2432
                );
            }
            return new BridgeThemePalette(
                "christmas", false, bg,
                0xCC0F1624, 0xD60B121F, 0xD4152034, 0xDC18243A,
                0xC4131D30, 0x44DEC084, 0xD41A2740, 0x44DABE88,
                0x44DABE88, 0x24DABE88,
                0xFFDEC084, 0xFFF1DCAA, 0xFFD3BA86, 0x40DEC084,
                0x33FFFFFF, 0xFFC6A76C, 0xFFC6A76C, 0x52DABE88,
                0xFFF6F2E8, 0xFFA7B4C8, 0xFF7E8FA8, 0xFF697A92,
                0xFFFFFFFF, 0x66F6F2E8
            );
        }

        if ("capybara".equals(s)) {
            if (dayTone) {
                return new BridgeThemePalette(
                    "capybara", true, bg,
                    0xCCFBF5EA, 0xD8F5ECDC, 0xE8FFFDF8, 0xF2FFFDF8,
                    0xDCFFFDF8, 0x30A6762C, 0xE4FFFDF8, 0x2E9A631B,
                    0x46A6762C, 0x22A6762C,
                    0xFF9A631B, 0xFF85561A, 0xFF9A631B, 0x2AA6762C,
                    0x262A1E15, 0xFFA6762C, 0xFFA6762C, 0x46A6762C,
                    0xFF2A1E15, 0xFF6B5744, 0xFF87735F, 0xFF9E8A76,
                    0xFF2A1E15, 0x662A1E15
                );
            }
            return new BridgeThemePalette(
                "capybara", false, bg,
                0xCC1C140F, 0xD6150F0B, 0xD4271C15, 0xDC2C2018,
                0xC4221812, 0x44F0C46C, 0xD42E2118, 0x44E8B666,
                0x46E8B666, 0x24E8B666,
                0xFFF0C46C, 0xFFF4D89E, 0xFFDFB874, 0x40F0C46C,
                0x33FFFFFF, 0xFFCFA058, 0xFFCFA058, 0x52E8B666,
                0xFFFAF0DC, 0xFFD8C8B4, 0xFFA89682, 0xFF8C7B68,
                0xFFFFFFFF, 0x66FAF0DC
            );
        }

        if ("cheesecat".equals(s)) {
            if (dayTone) {
                return new BridgeThemePalette(
                    "cheesecat", true, bg,
                    0xCCF8F4FD, 0xD8F1EAF9, 0xE8FFFFFF, 0xF2FFFFFF,
                    0xDCFFFFFF, 0x309A7422, 0xE4FFFFFF, 0x2E8F6814,
                    0x469A7422, 0x229A7422,
                    0xFF8F6814, 0xFF7A5A10, 0xFF8F6814, 0x2A9A7422,
                    0x261E1833, 0xFF9A7422, 0xFF9A7422, 0x469A7422,
                    0xFF1E1833, 0xFF5A5270, 0xFF787090, 0xFF928AA8,
                    0xFF1E1833, 0x661E1833
                );
            }
            return new BridgeThemePalette(
                "cheesecat", false, bg,
                0xCC17122A, 0xD6120D22, 0xD4211A3B, 0xDC261E44,
                0xC41D1634, 0x44F5D278, 0xD4292148, 0x44F5D278,
                0x46F5D278, 0x24F5D278,
                0xFFF5D278, 0xFFFBE4A6, 0xFFE3C270, 0x40F5D278,
                0x33FFFFFF, 0xFFD6A94A, 0xFFD6A94A, 0x52F5D278,
                0xFFF7F4FF, 0xFFD6CEEA, 0xFFA49AC0, 0xFF887EA4,
                0xFFFFFFFF, 0x66F7F4FF
            );
        }

        if ("citypop".equals(s)) {
            if (dayTone) {
                return new BridgeThemePalette(
                    "citypop", true, bg,
                    0xCCF0F9FB, 0xD8E4F3F7, 0xE8FFFFFF, 0xF2FFFFFF,
                    0xDCFFFFFF, 0x2E17838B, 0xE4FFFFFF, 0x2E11727A,
                    0x4417838B, 0x2217838B,
                    0xFF11727A, 0xFF0E6068, 0xFF11727A, 0x2A17838B,
                    0x26172235, 0xFFB83E79, 0xFF11727A, 0x4417838B,
                    0xFF172235, 0xFF4B5D73, 0xFF6B7D94, 0xFF8697AC,
                    0xFF172235, 0x66172235
                );
            }
            return new BridgeThemePalette(
                "citypop", false, bg,
                0xCC120F24, 0xD60E0B1D, 0xD41B1736, 0xDC201B3F,
                0xC4181430, 0x405CE1E6, 0xD4231E44, 0x405CE1E6,
                0x485CE1E6, 0x265CE1E6,
                0xFF5CE1E6, 0xFFA6F4F7, 0xFF72D6DC, 0x3C5CE1E6,
                0x33FFFFFF, 0xFFE86CA8, 0xFF5CE1E6, 0x545CE1E6,
                0xFFF4F7FF, 0xFFCBD6EA, 0xFF909EB8, 0xFF74829C,
                0xFFFFFFFF, 0x66F4F7FF
            );
        }

        // Default "none" (including blue / frame translucent night variants)
        if (dayTone) {
            return new BridgeThemePalette(
                "none", true, bg,
                0xD8F2F6FB, 0xE2EAF1F8, 0xE8FFFFFF, 0xF2FFFFFF,
                0xD8FFFFFF, 0x301E8A79, 0xE4FFFFFF, 0x2A1E8A79,
                0x281B2432, 0x1A1B2432,
                0xFF1E8A79, 0xFF127565, 0xFF1E8A79, 0x281E8A79,
                0x261B2432, 0xFF1E8A79, 0xFF1E8A79, 0x481B2432,
                0xFF1B2432, 0xFF4E5C70, 0xFF6B788A, 0xFF8390A2,
                0xFF1B2432, 0x661B2432
            );
        }

        if ("blue".equals(bg) || "frame".equals(bg)) {
            return new BridgeThemePalette(
                "none", false, bg,
                0xB814171C, 0xC8101318, 0xC81C212A, 0xD2202630,
                0xB41A1F27, 0x382FAE9C, 0xC8202630, 0x442FAE9C,
                0x22FFFFFF, 0x18FFFFFF,
                0xFF2FAE9C, 0xFF6EC49C, 0xFF73A98F, 0x3C2FAE9C,
                0x33FFFFFF, 0xFFC77B48, 0xFF8A7360, 0x48FFFFFF,
                0xFFF4F2EF, 0xFFA9A7A4, 0xFF7B7A78, 0xFF6A6A68,
                0xFFFFFFFF, 0x66FFFFFF
            );
        }

        // Standard ccNC night
        return new BridgeThemePalette(
            "none", false, bg,
            0xEB111113, 0xF00B0B0D, 0xFF1B1B1D, 0xFF1D1E20,
            0xFF19191B, 0xFF1A2E2A, 0xFF1F1F22, 0xFF2E2E32,
            0x1EFFFFFF, 0x18FFFFFF,
            0xFF2BB79B, 0xFF6EC49C, 0xFF73A98F, 0xFF183530,
            0x33FFFFFF, 0xFFC77B48, 0xFF8A7360, 0xFF44464A,
            0xFFF4F2EF, 0xFFA9A7A4, 0xFF7B7A78, 0xFF6B6A68,
            0xFFFFFFFF, 0x66FFFFFF
        );
    }

    public static Typeface font(Context ctx, boolean bold) {
        if (!fontsLoaded && ctx != null) {
            synchronized (BridgeThemePalette.class) {
                if (!fontsLoaded) {
                    fontsLoaded = true;
                    try {
                        fontRegular = Typeface.createFromAsset(ctx.getAssets(), "fonts/K8Ui-Regular.ttf");
                    } catch (RuntimeException ignored) { }
                    try {
                        fontMedium = Typeface.createFromAsset(ctx.getAssets(), "fonts/K8Ui-Medium.ttf");
                    } catch (RuntimeException ignored) { }
                    if (fontRegular == null) {
                        try {
                            fontRegular = Typeface.createFromFile("/system/fonts/Mobis-Regular.ttf");
                        } catch (RuntimeException ignored) {
                            fontRegular = Typeface.DEFAULT;
                        }
                    }
                    if (fontMedium == null) {
                        fontMedium = fontRegular != null ? fontRegular : Typeface.DEFAULT_BOLD;
                    }
                }
            }
        }
        if (bold) return fontMedium != null ? fontMedium : Typeface.DEFAULT_BOLD;
        return fontRegular != null ? fontRegular : Typeface.DEFAULT;
    }

    public static GradientDrawable roundRect(int fill, int stroke, int strokePx, float radiusPx) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.RECTANGLE);
        d.setColor(fill);
        d.setCornerRadius(radiusPx);
        if (strokePx > 0 && stroke != 0) d.setStroke(strokePx, stroke);
        return d;
    }

    public static GradientDrawable circle(int fill, int stroke, int strokePx) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(fill);
        if (strokePx > 0 && stroke != 0) d.setStroke(strokePx, stroke);
        return d;
    }

    public static StateListDrawable touchRow(int normal, int pressed) {
        StateListDrawable s = new StateListDrawable();
        s.addState(new int[] { android.R.attr.state_pressed }, roundRect(pressed, 0, 0, 0f));
        s.addState(new int[] {}, roundRect(normal, 0, 0, 0f));
        return s;
    }

    public static StateListDrawable touchCard(int normal, int pressed, int stroke, int strokePx, float radiusPx) {
        StateListDrawable s = new StateListDrawable();
        s.addState(new int[] { android.R.attr.state_pressed }, roundRect(pressed, stroke, strokePx, radiusPx));
        s.addState(new int[] {}, roundRect(normal, stroke, strokePx, radiusPx));
        return s;
    }

    public static StateListDrawable touchCircle(int normal, int pressed, int stroke, int strokePx) {
        StateListDrawable s = new StateListDrawable();
        s.addState(new int[] { android.R.attr.state_pressed }, circle(pressed, stroke, strokePx));
        s.addState(new int[] {}, circle(normal, stroke, strokePx));
        return s;
    }

    private static final android.util.SparseArray<ColorFilter> TINTS = new android.util.SparseArray<>(32);

    public static synchronized ColorFilter tintColorFilter(int color) {
        ColorFilter tint = TINTS.get(color);
        if (tint == null) {
            if (TINTS.size() >= 32) TINTS.removeAt(0);
            tint = new PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN);
            TINTS.put(color, tint);
        }
        return tint;
    }

    public static Drawable seekProgressDrawable(int bgColor, int fillColor) {
        GradientDrawable bg = roundRect(bgColor, 0, 0, 3f);
        GradientDrawable fg = roundRect(fillColor, 0, 0, 3f);
        ClipDrawable clip = new ClipDrawable(fg, Gravity.LEFT, ClipDrawable.HORIZONTAL);
        LayerDrawable layer = new LayerDrawable(new Drawable[] { bg, clip });
        layer.setId(0, android.R.id.background);
        layer.setId(1, android.R.id.progress);
        return layer;
    }

    public static Drawable seekThumbDrawable(int color, int sizePx) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(color);
        d.setSize(sizePx, sizePx);
        return d;
    }

    public static String formatDuration(long ms) {
        if (ms <= 0L) return "0:00";
        long totalSec = ms / 1000L;
        long h = totalSec / 3600L;
        long m = (totalSec % 3600L) / 60L;
        long s = totalSec % 60L;
        if (h > 0L) {
            return h + ":" + (m < 10 ? "0" : "") + m + ":" + (s < 10 ? "0" : "") + s;
        }
        return m + ":" + (s < 10 ? "0" : "") + s;
    }

    /** Signature Kia ccNC slanted parallelogram indicator (/). */
    static final class SlashView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();

        SlashView(Context ctx, int color) {
            super(ctx);
            paint.setColor(color);
            paint.setStyle(Paint.Style.FILL);
        }

        void setColor(int color) {
            if (paint.getColor() == color) return;
            paint.setColor(color);
            invalidate();
        }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            float skew = h * 0.36f;
            float barW = Math.max(4f, w - skew);
            path.reset();
            path.moveTo(skew, 0f);
            path.lineTo(skew + barW, 0f);
            path.lineTo(barW, h);
            path.lineTo(0f, h);
            path.close();
            c.drawPath(path, paint);
        }
    }

    /** Signature Kia ccNC top-left diagonal accent triangle notch on cards & album art. */
    static final class CornerNotchView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();

        CornerNotchView(Context ctx, int color) {
            super(ctx);
            paint.setColor(color);
            paint.setStyle(Paint.Style.FILL);
        }

        void setColor(int color) {
            if (paint.getColor() == color) return;
            paint.setColor(color);
            invalidate();
        }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            path.reset();
            path.moveTo(0f, 0f);
            path.lineTo(w, 0f);
            path.lineTo(0f, h);
            path.close();
            c.drawPath(path, paint);
        }
    }

    /** Crisp 4-bar equalizer indicator for active app & track rows. */
    static final class EqBarsView extends View {
        private static final float[] HEIGHTS = { 0.55f, 1.00f, 0.42f, 0.80f };
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        EqBarsView(Context ctx, int color) {
            super(ctx);
            paint.setColor(color);
            paint.setStyle(Paint.Style.FILL);
        }

        void setColor(int color) {
            if (paint.getColor() == color) return;
            paint.setColor(color);
            invalidate();
        }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            float barW = Math.max(2.5f, w / 7f);
            float gap = (w - barW * 4f) / 3f;
            for (int i = 0; i < 4; i++) {
                float x = i * (barW + gap);
                float bh = h * HEIGHTS[i];
                c.drawRect(x, h - bh, x + barW, h, paint);
            }
        }
    }

    /** Vector fallback art icon (music note or folder) with zero bitmap allocation. */
    static final class FallbackGlyphView extends View {
        static final int GLYPH_MUSIC = 1;
        static final int GLYPH_FOLDER = 2;

        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final RectF rf = new RectF();
        private int glyph;
        private int color;

        FallbackGlyphView(Context ctx, int glyph, int color) {
            super(ctx);
            this.glyph = glyph;
            this.color = color;
        }

        void setGlyph(int glyph, int color) {
            if (this.glyph == glyph && this.color == color) return;
            this.glyph = glyph;
            this.color = color;
            invalidate();
        }

        void setColor(int color) {
            if (this.color == color) return;
            this.color = color;
            invalidate();
        }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            paint.setColor(color);
            if (glyph == GLYPH_FOLDER) {
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(Math.max(2.5f, Math.min(w, h) * 0.065f));
                paint.setStrokeJoin(Paint.Join.ROUND);
                path.reset();
                float l = w * 0.22f, r = w * 0.78f, t = h * 0.28f, b = h * 0.74f;
                path.moveTo(l, t);
                path.lineTo(l + (r - l) * 0.38f, t);
                path.lineTo(l + (r - l) * 0.48f, t + (b - t) * 0.18f);
                path.lineTo(r, t + (b - t) * 0.18f);
                path.lineTo(r, b);
                path.lineTo(l, b);
                path.close();
                c.drawPath(path, paint);
            } else {
                paint.setStyle(Paint.Style.FILL);
                float r = Math.min(w, h) * 0.11f;
                rf.set(w * 0.36f - r, h * 0.68f - r, w * 0.36f + r, h * 0.68f + r);
                c.drawOval(rf, paint);
                rf.set(w * 0.66f - r, h * 0.60f - r, w * 0.66f + r, h * 0.60f + r);
                c.drawOval(rf, paint);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(Math.max(2.6f, Math.min(w, h) * 0.068f));
                paint.setStrokeCap(Paint.Cap.ROUND);
                path.reset();
                path.moveTo(w * 0.36f + r * 0.75f, h * 0.68f);
                path.lineTo(w * 0.36f + r * 0.75f, h * 0.30f);
                path.lineTo(w * 0.66f + r * 0.75f, h * 0.22f);
                path.lineTo(w * 0.66f + r * 0.75f, h * 0.60f);
                c.drawPath(path, paint);
            }
        }
    }
}
