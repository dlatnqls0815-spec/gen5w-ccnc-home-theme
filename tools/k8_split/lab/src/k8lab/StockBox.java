package k8lab;

import android.content.Context;
import android.graphics.PixelFormat;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.TextView;

/** A plain grey box standing in for a stock OSD, so the lab screenshots show whether stock stayed or was hidden. */
public final class StockBox {
    public final TextView view;
    private final WindowManager wm;
    private final int x, y, w, h;
    private boolean added;
    public StockBox(Context c, String label, int x, int y, int w, int h) {
        this.x = x; this.y = y; this.w = w; this.h = h;
        view = new TextView(c);
        view.setBackgroundColor(0xee5a5a5a);
        view.setTextColor(0xffffffff);
        view.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, 30);
        view.setGravity(Gravity.CENTER);
        view.setText(label);
        wm = (WindowManager) c.getApplicationContext().getSystemService(Context.WINDOW_SERVICE);
    }
    public void show(String text) {
        view.setText(text);
        if (added) return;
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(w, h, WindowManager.LayoutParams.TYPE_SYSTEM_ERROR,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT);
        p.gravity = Gravity.TOP | Gravity.LEFT; p.x = x; p.y = y; p.setTitle("K8LabStock");
        try { wm.addView(view, p); added = true; } catch (RuntimeException e) { android.util.Log.w("K8LAB", "stock box " + e); }
    }
    public boolean shown() { return added && view.getVisibility() == View.VISIBLE && view.getAlpha() > 0f; }
    public void hide() { if (added) { try { wm.removeViewImmediate(view); } catch (RuntimeException ignored) { } added = false; } }
}
