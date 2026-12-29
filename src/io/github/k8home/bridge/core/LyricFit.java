package io.github.k8home.bridge.core;

import android.graphics.Paint;

/**
 * Lays one lyric line out for a two-row box: one row if it fits, else two rows of similar length, else
 * the same in smaller type. What is still too long at the smallest size gets more rows, shown two at a
 * time, so words are never cut off. k8home has the same class for the real split panel; keep them equal.
 */
public final class LyricFit {
    public static final int ROWS = 2;
    private static final float STEP_PX = 2f;

    public final float size;
    public final int[] starts, ends;

    private LyricFit(float size, int[] starts, int[] ends) {
        this.size = size;
        this.starts = starts;
        this.ends = ends;
    }

    /** 26 -> 20 and 32 -> 24. */
    public static float minSize(float base) { return Math.min(base, Math.max(20f, base * 0.75f)); }

    /** Leaves {@code p} at the chosen size. */
    public static LyricFit fit(String text, float base, float avail, Paint p) {
        int len = text.length();
        float min = minSize(base);
        for (float size = base; ; size = Math.max(min, size - STEP_PX)) {
            p.setTextSize(size);
            float[] x = cumulative(text, p);
            if (x[len] <= avail) return new LyricFit(size, new int[] { 0 }, new int[] { len });
            int cut = bestCut(text, x, avail);
            if (cut > 0) return new LyricFit(size, new int[] { 0, skip(text, cut) }, new int[] { back(text, cut), len });
            if (size > min) continue;
            // Same number of rows, but as narrow as possible, so the last one is not a single word.
            int[][] rows = rows(text, x, avail);
            for (float w = avail * 0.96f; w > avail * 0.5f; w -= avail * 0.04f) {
                int[][] tighter = rows(text, x, w);
                if (tighter[0].length != rows[0].length) break;
                rows = tighter;
            }
            return new LyricFit(size, rows[0], rows[1]);
        }
    }

    /** Where the longer of the two rows is shortest, or -1 if two rows cannot hold the text. */
    private static int bestCut(String t, float[] x, float avail) {
        int len = t.length(), best = -1;
        boolean anywhere = longWord(t, x, avail);
        float bestWidth = avail + 0.01f;
        for (int i = 1; i < len; i++) {
            if (t.charAt(i - 1) != ' ' && (!anywhere || Character.isLowSurrogate(t.charAt(i)))) continue;
            float width = Math.max(x[back(t, i)], x[len] - x[skip(t, i)]);
            if (width < bestWidth) { bestWidth = width; best = i; }
        }
        return best;
    }

    /** Text without spaces (Japanese, Chinese) may break between any two letters. */
    private static boolean longWord(String t, float[] x, float avail) {
        for (int from = 0, i = 0; i <= t.length(); i++) {
            if (i < t.length() && t.charAt(i) != ' ') continue;
            if (x[i] - x[from] > avail) return true;
            from = Math.min(t.length(), i + 1);
        }
        return false;
    }

    private static int[][] rows(String t, float[] x, float avail) {
        int len = t.length(), n = 0;
        int[] starts = new int[len], ends = new int[len];
        for (int at = skip(t, 0); at < len; ) {
            int end = at + 1;
            while (end < len && x[end + 1] - x[at] <= avail) end++;
            if (end < len) {
                if (Character.isLowSurrogate(t.charAt(end))) end += end - 1 > at ? -1 : 1;
                int space = t.lastIndexOf(' ', end);
                if (space > at) end = space;
            }
            starts[n] = at;
            ends[n++] = Math.max(at + 1, back(t, end));
            at = skip(t, end);
        }
        return new int[][] { java.util.Arrays.copyOf(starts, n), java.util.Arrays.copyOf(ends, n) };
    }

    private static int skip(String t, int i) { while (i < t.length() && t.charAt(i) == ' ') i++; return i; }
    private static int back(String t, int i) { while (i > 0 && t.charAt(i - 1) == ' ') i--; return i; }

    private static float[] cumulative(String t, Paint p) {
        float[] widths = new float[t.length()], x = new float[t.length() + 1];
        p.getTextWidths(t, widths);
        for (int i = 0; i < widths.length; i++) x[i + 1] = x[i] + widths[i];
        return x;
    }

    /** First row of the pair being sung. */
    public static int pageStart(java.util.List<Integer> rowStarts, float charProgress) {
        int first = 0;
        for (int i = ROWS; i < rowStarts.size(); i += ROWS) if (charProgress >= rowStarts.get(i)) first = i;
        return first;
    }
}
