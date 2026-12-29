package io.github.k8home.bridge.core;

import android.graphics.Paint;
import android.graphics.Typeface;
import java.util.List;

/**
 * Lays out previous / current / next three lyric lines for the HMG split, whose TextViews live in another process.
 * The car font is much taller than Roboto (32 px bold text needs 54 px a row), so fixed row heights cut the second
 * row in half. Every height here comes from the font of this car: words are never cut, and when long lines need two
 * rows the farthest lines are left out instead.
 */
public final class LyricRows {
    public static final int COUNT = 5, CURRENT = 1;
    /** Left and right margin; the split module draws its page dots inside the left one. */
    public static final int SIDE_PX = 28;
    /** Text area of the lyrics tab in the 616 x 602 px page of the HMG split. */
    public static final int WIDTH_PX = 616 - 2 * SIDE_PX - 4, HEIGHT_PX = 300;
    /** The split process draws with the car's own font; the layouts name it too, so both sides measure the same. */
    private static final String FONT = "devicedefault";
    private static final float[] BASE = { 22f, 32f, 24f, 22f, 21f };
    /** Who keeps its place when room runs out. */
    private static final int[] ORDER = { 1, 2, 0, 3, 4 };
    private static final int GAP_PX = 3;

    /** Same length as the lyric (a space becomes the line break), so karaoke letter positions stay valid. */
    public final String[] text = new String[COUNT];
    public final float[] size = new float[COUNT];
    public final int[] padY = new int[COUNT];
    public final boolean[] shown = new boolean[COUNT];

    public static LyricRows plan(List<LrcParser.Line> lines, int active) {
        LyricRows out = new LyricRows();
        int[] height = new int[COUNT];
        for (int i = 0; i < COUNT; i++) {
            int at = active + i - CURRENT;
            String line = at >= 0 && at < lines.size() ? lines.get(at).text : "";
            Paint p = paint(i == CURRENT);
            LyricFit fit = LyricFit.fit(line, BASE[i], WIDTH_PX, p);
            out.text[i] = broken(line, fit);
            out.size[i] = fit.size;
            int text = rowHeight(p) * fit.starts.length;
            // The current line always keeps room for two rows, so it does not jump up and down from line to line.
            p.setTextSize(BASE[i]);
            int slot = i == CURRENT ? Math.max(text, 2 * rowHeight(p)) : text;
            out.padY[i] = GAP_PX + (slot - text) / 2;
            height[i] = text + 2 * out.padY[i];
        }
        int left = HEIGHT_PX;
        for (int i : ORDER) {
            if (i == COUNT - 1 && !out.shown[i - 1]) continue;
            if (i != CURRENT && height[i] > left) continue;
            out.shown[i] = true;
            left -= height[i];
        }
        return out;
    }

    /** One line in a box of its own (under the cover); size[CURRENT] and text[CURRENT] are set. */
    public static LyricRows single(String line, float base, int maxHeight) {
        LyricRows out = new LyricRows();
        Paint p = paint(true);
        float from = base;
        LyricFit fit = LyricFit.fit(line, from, WIDTH_PX, p);
        while (rowHeight(p) * fit.starts.length > maxHeight && from > 16f) fit = LyricFit.fit(line, from -= 2f, WIDTH_PX, p);
        out.text[CURRENT] = broken(line, fit);
        out.size[CURRENT] = fit.size;
        return out;
    }

    private static String broken(String line, LyricFit fit) {
        if (fit.starts.length < 2) return line;
        StringBuilder sb = new StringBuilder(line);
        for (int i = 1; i < fit.starts.length; i++) {
            int at = fit.starts[i] - 1;
            if (at > 0 && sb.charAt(at) == ' ') sb.setCharAt(at, '\n');
        }
        return sb.toString();
    }

    private static Paint paint(boolean bold) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        Typeface tf = Typeface.create(FONT, bold ? Typeface.BOLD : Typeface.NORMAL);
        p.setTypeface(tf);
        p.setFakeBoldText(bold && !tf.isBold());
        return p;
    }

    private static int rowHeight(Paint p) {
        Paint.FontMetricsInt fm = p.getFontMetricsInt();
        return fm.descent - fm.ascent;
    }
}
