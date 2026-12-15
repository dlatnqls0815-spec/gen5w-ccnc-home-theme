package kr.blackr.split.hook;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

/** Shared header in the cleared area of the panel. No extra Android window. */
final class PanelClock implements Runnable {
    static final int TOP = 83;
    private final View view;
    private final Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final SimpleDateFormat format = new SimpleDateFormat("h:mm a", Locale.US);
    PanelClock(View view) {
        this.view = view;
        ink.setTextAlign(Paint.Align.RIGHT);
        ink.setShadowLayer(5, 0, 2, 0xdd000000);
        ink.setColor(0xffffffff);
    }
    public void run() { view.invalidate(); }
    void stop() { view.removeCallbacks(this); }
    void draw(Canvas canvas) {
        long now = System.currentTimeMillis();
        format.setTimeZone(TimeZone.getDefault());
        String label = format.format(new Date(now));
        int split = label.lastIndexOf(' ');
        float right = view.getWidth() - 28;
        ink.setTextSize(26);
        canvas.drawText(label.substring(split+1), right, 57, ink);
        right -= ink.measureText(label.substring(split+1)) + 9;
        ink.setTextSize(47);
        canvas.drawText(label.substring(0,split), right, 57, ink);
        stop();
        view.postDelayed(this, 60010 - now % 60000);
    }
}
