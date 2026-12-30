package kr.blackr.split.hook;

import android.animation.TimeAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

/**
 * K8 1.0.93: banner card with its "time left" bar along the bottom edge.
 * The bar used to be painted by the card itself on two overlapping postInvalidateDelayed chains (33 + 60 ms), so it moved in
 * uneven steps and repainted the whole card (text, icon, rounded clip) every time. Now the bar is drawn once and a window over
 * it is moved on every screen frame: nothing is painted again, only two translations change.
 */
class TimerCard extends LinearLayout {
    static final int BAR = 6;
    private final FrameLayout window;
    private final Bar bar;
    private TimeAnimator ticker;
    private long started, length;

    TimerCard(Context c) {
        super(c);
        window = new FrameLayout(c);
        bar = new Bar(c);
        setClipToPadding(false); // the bar lies in the bottom padding
        window.addView(bar, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        window.setVisibility(INVISIBLE);
    }

    /** Start (or restart) the bar. The content must already be in the card. */
    final void startTimer(long at, long lengthMs, int color, int radius) {
        started = at;
        length = lengthMs;
        bar.set(color, radius);
        // 0x0 for LinearLayout (the content keeps its place and size); the real bounds are set in onLayout.
        if (window.getParent() == null) {
            addView(window, new LayoutParams(0, 0));
            placeBar();
        }
        step();
        if (isAttachedToWindow()) run();
    }

    final void stopTimer() {
        started = 0;
        window.setVisibility(INVISIBLE);
        halt();
    }

    private void run() {
        if (ticker != null || started <= 0) return;
        ticker = new TimeAnimator(); // not touched by the system "animator duration scale"
        ticker.setTimeListener(new TimeAnimator.TimeListener() {
            @Override public void onTimeUpdate(TimeAnimator a, long total, long delta) { step(); }
        });
        ticker.start();
    }

    private void halt() {
        TimeAnimator t = ticker;
        ticker = null;
        if (t != null) t.cancel();
    }

    private void step() {
        float left = started <= 0 || length <= 0 ? 0f : 1f - (float) (SystemClock.elapsedRealtime() - started) / length;
        if (left <= 0f) {
            window.setVisibility(INVISIBLE);
            halt();
            return;
        }
        float gone = getWidth() * (1f - Math.min(1f, left));
        window.setTranslationX(-gone);
        bar.setTranslationX(gone);
        if (window.getVisibility() != VISIBLE) window.setVisibility(VISIBLE);
    }

    private void placeBar() {
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0 || window.getParent() != this) return;
        window.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(BAR, MeasureSpec.EXACTLY));
        window.layout(0, h - BAR, w, h);
    }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        super.onLayout(changed, l, t, r, b);
        placeBar();
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        run();
    }

    @Override protected void onDetachedFromWindow() {
        halt();
        super.onDetachedFromWindow();
    }

    /** The full-length bar, its two lower corners following the rounded card. */
    private static final class Bar extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path shape = new Path();
        private int radius, shapeW = -1, shapeRadius;

        Bar(Context c) { super(c); }

        void set(int color, int r) {
            if (paint.getColor() == color && radius == r) return;
            paint.setColor(color);
            radius = r;
            invalidate();
        }

        static float inset(int radius, float up) {
            float y = radius - up;
            return y <= 0 ? 0f : radius - (float) Math.sqrt(Math.max(0f, radius * (float) radius - y * y));
        }

        @Override protected void onDraw(Canvas canvas) {
            int w = getWidth(), h = getHeight();
            if (radius <= 0) { canvas.drawRect(0, 0, w, h, paint); return; }
            if (shapeW != w || shapeRadius != radius) {
                shapeW = w;
                shapeRadius = radius;
                shape.reset();
                shape.moveTo(inset(radius, h), 0);
                for (int y = 0; y <= h; y++) shape.lineTo(w - inset(radius, h - y), y);
                for (int y = h; y >= 0; y--) shape.lineTo(inset(radius, h - y), y);
                shape.close();
            }
            canvas.drawPath(shape, paint);
        }
    }
}
