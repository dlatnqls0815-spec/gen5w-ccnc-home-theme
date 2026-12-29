package io.github.k8home.bridge.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.view.View;
import io.github.k8home.bridge.core.LrcParser;
import io.github.k8home.bridge.core.LyricFit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Unified 30fps Apple Music-style soft-feather karaoke renderer for Android 4.4 (API 19).
 *
 * Combines:
 * - Zero-allocation per-frame horizontal LinearGradient + Matrix.setTranslate()
 * - Pre-computed cumulative character widths (rowCharX) -> zero measureText() in onDraw()
 * - LyricFit.fit() 1-row -> balanced 2-row -> gradual shrink -> auto page turn (0 ellipsis cutoffs)
 * - Optional wholeLines fallback mode when car CPU is busy
 */
public final class BridgeKaraokeView extends View {
    public static final long SETTLE_MS = 260L;
    private static final float MAX_LIFT_PX = 2.5f;
    private static final long RISE_MS = 140L;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Matrix waveMatrix = new Matrix();
    private final Paint.FontMetrics fm = new Paint.FontMetrics();
    private int progressWord, animationWord;
    private long progressTime = Long.MIN_VALUE, animationTime = Long.MIN_VALUE;
    private LinearGradient waveShader;
    private float cachedFeather = -1f;
    private int cachedSung;
    private int cachedUnsung;

    private final List<String> rows = new ArrayList<String>(4);
    private final List<Float> rowWidths = new ArrayList<Float>(4);
    private final List<Integer> rowStarts = new ArrayList<Integer>(4);
    private final List<Integer> rowEnds = new ArrayList<Integer>(4);
    private final List<float[]> rowCharX = new ArrayList<float[]>(4);

    private LrcParser.Line currentLine;
    private long lineEndMs;
    private String text = "";
    private long posMs;
    private float lastCharProg = -1f;
    private boolean karaokeActive = true;
    private boolean wholeLines;
    private boolean alignLeft;
    private int unsungColor = 0x66FFFFFF;
    private int sungColor = 0xFFFFFFFF;
    private int padH = 12;
    private int padV = 6;
    private int maxRows = LyricFit.ROWS;
    private int lastMeasuredWidth = -1;
    private float baseSize = 26f;
    private int drawnPage;

    public BridgeKaraokeView(Context ctx) {
        super(ctx);
        paint.setTextAlign(Paint.Align.LEFT);
        paint.setTypeface(BridgeThemePalette.font(ctx, true));
    }

    public void setPaddingPx(int h, int v) {
        if (this.padH == h && this.padV == v) return;
        this.padH = h;
        this.padV = v;
        this.lastMeasuredWidth = -1;
        requestLayout();
    }

    public void setMaxRows(int maxRows) {
        if (this.maxRows == maxRows) return;
        this.maxRows = maxRows;
        this.lastMeasuredWidth = -1;
        requestLayout();
    }

    public void setTypeface(Typeface tf) {
        Typeface safe = tf == null ? Typeface.DEFAULT_BOLD : tf;
        if (paint.getTypeface() == safe) return;
        paint.setTypeface(safe);
        lastMeasuredWidth = -1;
        requestLayout();
        invalidate();
    }

    public void setWholeLines(boolean whole) {
        if (this.wholeLines == whole) return;
        this.wholeLines = whole;
        invalidate();
    }

    public void setKaraokeActive(boolean active) {
        if (this.karaokeActive == active) return;
        this.karaokeActive = active;
        invalidate();
    }

    public void bindLine(LrcParser.Line line, long lineEndMs, float basePx,
            int unsung, int sung, long nowMs, boolean leftAlign) {
        bindLineInternal(line, lineEndMs, basePx, unsung, sung, nowMs, leftAlign, true);
    }

    public void bindLine(LrcParser.Line line, long lineEndMs, float basePx,
            int unsung, int sung, long nowMs, boolean leftAlign, boolean active) {
        bindLineInternal(line, lineEndMs, basePx, unsung, sung, nowMs, leftAlign, active);
    }

    private void bindLineInternal(LrcParser.Line line, long lineEndMs, float basePx,
            int unsung, int sung, long nowMs, boolean leftAlign, boolean active) {
        String safe = (line == null || line.text == null) ? "" : line.text;
        boolean layoutChanged = !safe.equals(this.text)
            || Math.abs(this.baseSize - basePx) > 0.5f;

        boolean changed = layoutChanged || line != currentLine || lineEndMs != this.lineEndMs
                || unsung != unsungColor || sung != sungColor || active != karaokeActive
                || leftAlign != alignLeft;
        if (line != currentLine) {
            progressWord = animationWord = 0;
            progressTime = animationTime = Long.MIN_VALUE;
        }
        float oldProgress = lastCharProg;
        long oldTime = posMs;
        this.currentLine = line;
        this.lineEndMs = lineEndMs;
        this.text = safe;
        this.unsungColor = unsung;
        this.sungColor = sung;
        this.posMs = nowMs;
        this.alignLeft = leftAlign;
        this.karaokeActive = active;
        this.lastCharProg = (active && hasActiveWords()) ? computeCharProgress(line, nowMs) : 0f;

        if (layoutChanged) {
            this.baseSize = basePx;
            paint.setTextSize(basePx);
            this.lastMeasuredWidth = -1;
            requestLayout();
        }
        if (changed || oldProgress != lastCharProg || (active && oldTime != nowMs
                && (hasActiveWords() ? hasAnimatingWord(line, oldTime) || hasAnimatingWord(line, nowMs)
                                     : page() != drawnPage))) invalidate();
    }

    public void updateTime(long nowMs) {
        if (!karaokeActive || currentLine == null) return;
        if (!hasActiveWords()) {
            this.posMs = nowMs;
            if (page() != drawnPage) invalidate();
            return;
        }
        float nextChar = computeCharProgress(currentLine, nowMs);
        boolean wasAnimating = hasAnimatingWord(currentLine, this.posMs);
        boolean animating = hasAnimatingWord(currentLine, nowMs) || wasAnimating;
        if (!animating && Math.abs(nextChar - lastCharProg) < 0.005f) {
            this.posMs = nowMs;
            return;
        }
        this.posMs = nowMs;
        this.lastCharProg = nextChar;
        invalidate();
    }

    public boolean isAnimatingAt(long nowMs) {
        if (!karaokeActive || !hasActiveWords()) return false;
        return hasAnimatingWord(currentLine, nowMs);
    }

    private boolean hasActiveWords() {
        return !wholeLines && currentLine != null && !currentLine.words.isEmpty();
    }

    private float computeCharProgress(LrcParser.Line line, long nowMs) {
        if (line == null || line.words.isEmpty()) return 0f;
        List<LrcParser.Word> words = line.words;
        if (nowMs < progressTime) progressWord = 0;
        progressTime = nowMs;
        float cp = progressWord == 0 ? 0f : words.get(progressWord - 1).charEnd;
        for (int i = progressWord; i < words.size(); i++) {
            LrcParser.Word w = words.get(i);
            if (nowMs >= w.endMs) {
                cp = w.charEnd;
                progressWord = i + 1;
            } else if (nowMs >= w.startMs) {
                float f = (float) (nowMs - w.startMs) / (float) Math.max(1L, w.endMs - w.startMs);
                if (f < 0f) f = 0f; else if (f > 1f) f = 1f;
                cp = w.charStart + (w.charEnd - w.charStart) * f;
                break;
            } else {
                break;
            }
        }
        int len = line.text == null ? 0 : line.text.length();
        return Math.max(0f, Math.min((float) len, cp));
    }

    private boolean hasAnimatingWord(LrcParser.Line line, long nowMs) {
        List<LrcParser.Word> words = line.words;
        if (nowMs < animationTime) animationWord = 0;
        animationTime = nowMs;
        while (animationWord < words.size()) {
            LrcParser.Word w = words.get(animationWord);
            if (nowMs <= w.endMs + SETTLE_MS) return nowMs >= w.startMs;
            animationWord++;
        }
        return false;
    }

    private static float wordLiftPx(LrcParser.Word w, long nowMs) {
        if (nowMs <= w.startMs) return 0f;
        if (nowMs < w.endMs) {
            float p = Math.min(1f, (float) (nowMs - w.startMs) / (float) RISE_MS);
            float inv = 1f - p;
            return MAX_LIFT_PX * (1f - inv * inv * inv);
        }
        long after = nowMs - w.endMs;
        if (after >= SETTLE_MS) return 0f;
        float q = (float) after / (float) SETTLE_MS;
        return MAX_LIFT_PX * (1f - q * q * (3f - 2f * q));
    }

    private static int blendArgb(int c0, int c1, float t) {
        int a0 = (c0 >>> 24) & 0xFF, r0 = (c0 >>> 16) & 0xFF, g0 = (c0 >>> 8) & 0xFF, b0 = c0 & 0xFF;
        int a1 = (c1 >>> 24) & 0xFF, r1 = (c1 >>> 16) & 0xFF, g1 = (c1 >>> 8) & 0xFF, b1 = c1 & 0xFF;
        return (Math.round(a0 + (a1 - a0) * t) << 24)
            | (Math.round(r0 + (r1 - r0) * t) << 16)
            | (Math.round(g0 + (g1 - g0) * t) << 8)
            | Math.round(b0 + (b1 - b0) * t);
    }

    private void ensureWaveShader(float feather) {
        if (waveShader != null && Math.abs(cachedFeather - feather) < 0.5f
                && cachedSung == sungColor && cachedUnsung == unsungColor) {
            return;
        }
        cachedFeather = feather;
        cachedSung = sungColor;
        cachedUnsung = unsungColor;
        int mid = blendArgb(sungColor, unsungColor, 0.50f);
        waveShader = new LinearGradient(0f, 0f, feather, 0f,
            new int[] { sungColor, mid, unsungColor },
            new float[] { 0f, 0.48f, 1f },
            Shader.TileMode.CLAMP);
    }

    private int page() {
        if (maxRows <= 0 || rows.size() <= maxRows || currentLine == null) return 0;
        if (hasActiveWords()) return LyricFit.pageStart(rowStarts, Math.max(0f, lastCharProg));
        long end = lineEndMs > currentLine.timeMs ? lineEndMs : currentLine.endMs;
        long length = end - currentLine.timeMs;
        if (length <= 0L) return 0;
        float estChar = text.length() * (float) (posMs - currentLine.timeMs) / (float) length;
        return LyricFit.pageStart(rowStarts, Math.max(0f, estChar));
    }

    private void wrapForWidth(int availW) {
        if (availW <= 0) availW = 480;
        if (availW == lastMeasuredWidth) return;
        lastMeasuredWidth = availW;
        rows.clear();
        rowWidths.clear();
        rowStarts.clear();
        rowEnds.clear();
        rowCharX.clear();
        if (text.isEmpty()) return;

        if (maxRows > 0) {
            LyricFit fit = LyricFit.fit(text, baseSize, availW, paint);
            for (int i = 0; i < fit.starts.length; i++) {
                String seg = text.substring(fit.starts[i], fit.ends[i]);
                float[] cx = karaokeActive && hasActiveWords() ? buildCharX(seg) : null;
                rows.add(seg);
                rowWidths.add(cx == null ? paint.measureText(seg) : cx[seg.length()]);
                rowStarts.add(fit.starts[i]);
                rowEnds.add(fit.ends[i]);
                rowCharX.add(cx);
            }
            return;
        }

        paint.setTextSize(baseSize);
        int start = 0;
        int len = text.length();
        while (start < len) {
            int count = paint.breakText(text, start, len, true, availW, null);
            if (count <= 0) count = 1;
            int end = start + count;
            if (end < len) {
                int space = text.lastIndexOf(' ', end);
                if (space > start) end = space + 1;
            }
            int trimStart = start;
            int trimEnd = end;
            while (trimStart < trimEnd && text.charAt(trimStart) == ' ') trimStart++;
            while (trimEnd > trimStart && text.charAt(trimEnd - 1) == ' ') trimEnd--;
            if (trimEnd > trimStart) {
                String seg = text.substring(trimStart, trimEnd);
                float[] cx = karaokeActive && hasActiveWords() ? buildCharX(seg) : null;
                rows.add(seg);
                rowWidths.add(cx == null ? paint.measureText(seg) : cx[seg.length()]);
                rowStarts.add(trimStart);
                rowEnds.add(trimEnd);
                rowCharX.add(cx);
            }
            start = end;
            while (start < len && text.charAt(start) == ' ') start++;
        }
    }

    private float[] buildCharX(String seg) {
        int n = seg.length();
        float[] widths = new float[n];
        paint.getTextWidths(seg, widths);
        float[] cum = new float[n + 1];
        float acc = 0f;
        for (int i = 0; i < n; i++) {
            acc += widths[i];
            cum[i + 1] = acc;
        }
        return cum;
    }

    private static float charXAt(float[] cum, float localChar) {
        int len = cum.length - 1;
        if (localChar <= 0f || len <= 0) return 0f;
        if (localChar >= len) return cum[len];
        int whole = (int) localChar;
        float frac = localChar - whole;
        if (frac <= 0.001f || whole >= len) return cum[whole];
        return cum[whole] + (cum[whole + 1] - cum[whole]) * frac;
    }

    private void drawRowWithWordFloat(Canvas c, String r, float[] cum, int rStart, int rEnd, float x, float baseline) {
        List<LrcParser.Word> words = currentLine == null ? Collections.<LrcParser.Word>emptyList() : currentLine.words;
        int rLen = r.length();
        int cursor = 0;
        for (int wi = 0; wi < words.size(); wi++) {
            LrcParser.Word w = words.get(wi);
            if (w.charEnd <= rStart) continue;
            if (w.charStart >= rEnd) break;
            float lift = wordLiftPx(w, posMs);
            if (lift < 0.08f) continue;
            int ws = Math.max(cursor, w.charStart - rStart);
            int we = Math.min(rLen, w.charEnd - rStart);
            if (we <= ws) continue;
            if (ws > cursor) {
                c.drawText(r, cursor, ws, x + cum[cursor], baseline, paint);
            }
            c.drawText(r, ws, we, x + cum[ws], baseline - lift, paint);
            cursor = we;
        }
        if (cursor == 0) {
            c.drawText(r, x, baseline, paint);
        } else if (cursor < rLen) {
            c.drawText(r, cursor, rLen, x + cum[cursor], baseline, paint);
        }
    }

    @Override protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int w = MeasureSpec.getSize(widthMeasureSpec);
        if (w <= 0) w = 600;
        wrapForWidth(w - padH * 2);
        paint.getFontMetrics(fm);
        float lineH = (fm.descent - fm.ascent) * 1.26f;
        int rowCount = Math.max(1, maxRows > 0 ? Math.min(maxRows, rows.size()) : rows.size());
        int contentH = Math.round(rowCount * lineH) + padV * 2;
        int hMode = MeasureSpec.getMode(heightMeasureSpec);
        int hSize = MeasureSpec.getSize(heightMeasureSpec);
        int h = (hMode == MeasureSpec.EXACTLY && hSize > 0) ? hSize : contentH;
        setMeasuredDimension(w, h);
    }

    @Override protected void onDraw(Canvas c) {
        int w = getWidth();
        if (w <= 0 || text.isEmpty()) return;
        wrapForWidth(w - padH * 2);
        if (rows.isEmpty()) return;

        paint.getFontMetrics(fm);
        float natural = fm.descent - fm.ascent;
        float lineH = natural * 1.26f;
        boolean wordsActive = karaokeActive && hasActiveWords();
        float charProg = wordsActive ? Math.max(0f, lastCharProg) : 0f;
        float feather = Math.max(18f, paint.getTextSize() * 1.15f);

        int first = page();
        int last = maxRows > 0 ? Math.min(rows.size(), first + maxRows) : rows.size();
        drawnPage = first;

        float yTop;
        if (maxRows > 0) {
            if (last - first > 1) {
                lineH = Math.min(lineH, Math.max(natural * 0.92f, (getHeight() - natural) / (last - first - 1)));
            }
            yTop = (getHeight() - natural - (last - first - 1) * lineH) * 0.5f;
        } else {
            float totalH = rows.size() * lineH;
            yTop = getHeight() > totalH + padV * 2 ? (getHeight() - totalH) * 0.5f : padV;
        }

        for (int i = first; i < last; i++) {
            String r = rows.get(i);
            float rw = rowWidths.get(i).floatValue();
            int rStart = rowStarts.get(i).intValue();
            int rEnd = rowEnds.get(i).intValue();
            float[] cum = rowCharX.get(i);
            if (wordsActive && cum == null) {
                cum = buildCharX(r);
                rowCharX.set(i, cum);
            }
            float x = alignLeft ? padH : (w - rw) * 0.5f;
            float baseline = yTop - fm.ascent;

            if (!karaokeActive) {
                paint.setShader(null);
                paint.setColor(unsungColor);
                c.drawText(r, x, baseline, paint);
            } else if (!wordsActive) {
                paint.setShader(null);
                paint.setColor(sungColor);
                c.drawText(r, x, baseline, paint);
            } else {
                float localProg = charProg - rStart;
                int rLen = r.length();
                if (localProg <= 0.001f) {
                    paint.setShader(null);
                    paint.setColor(unsungColor);
                    drawRowWithWordFloat(c, r, cum, rStart, rEnd, x, baseline);
                } else if (localProg >= rLen - 0.001f) {
                    paint.setShader(null);
                    paint.setColor(sungColor);
                    drawRowWithWordFloat(c, r, cum, rStart, rEnd, x, baseline);
                } else {
                    float fillPx = charXAt(cum, localProg);
                    float ratio = rw > 0.5f ? Math.max(0f, Math.min(1f, fillPx / rw)) : 1f;
                    float gradStart = x + fillPx - feather * (1f - ratio);
                    ensureWaveShader(feather);
                    waveMatrix.setTranslate(gradStart, 0f);
                    waveShader.setLocalMatrix(waveMatrix);
                    paint.setColor(0xFFFFFFFF);
                    paint.setShader(waveShader);
                    drawRowWithWordFloat(c, r, cum, rStart, rEnd, x, baseline);
                    paint.setShader(null);
                }
            }
            yTop += lineH;
        }
    }
}
