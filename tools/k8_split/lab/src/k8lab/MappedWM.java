package k8lab;

import android.view.Display;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;

/**
 * The car's vehicle window types (2037 volume, 2045 split, 2046 OSD) do not exist on the AOSP emulator.
 * They are drawn as TYPE_SYSTEM_ERROR; the view keeps the original type in its LayoutParams so the
 * module's own checks (type==2046 …) see what they see in the car.
 */
public final class MappedWM implements WindowManager {
    /** Main-thread time one card costs in the car (40-50ms in the 2026-12-28 log). */
    public static volatile int slowMs;
    /** 1 = the card window is added but never draws, 2 = the window is refused. */
    public static volatile int cardFault;
    private final WindowManager base;
    public MappedWM(WindowManager base) { this.base = base; }
    private static int map(int type) { return type == 2037 || type == 2045 || type == 2046 ? WindowManager.LayoutParams.TYPE_SYSTEM_ERROR : type; }
    @Override public void addView(View view, ViewGroup.LayoutParams params) {
        if (!(params instanceof WindowManager.LayoutParams)) { base.addView(view, params); return; }
        WindowManager.LayoutParams p = (WindowManager.LayoutParams) params;
        if (cardFault != 0 && "CustomSplitAirNotice".contentEquals(p.getTitle())) {
            if (cardFault == 2) throw new BadTokenException("lab");
            view.setVisibility(View.INVISIBLE);
        }
        if (slowMs > 0 && "CustomSplitAirNotice".contentEquals(p.getTitle())) android.os.SystemClock.sleep(slowMs);
        int original = p.type;
        p.type = map(original);
        try { base.addView(view, p); } finally { p.type = original; }
        android.util.Log.i("K8LAB", "window add " + p.getTitle() + " type=" + original + " " + p.width + "x" + p.height + " @" + p.x + "," + p.y);
    }
    @Override public void updateViewLayout(View view, ViewGroup.LayoutParams params) {
        if (!(params instanceof WindowManager.LayoutParams)) { base.updateViewLayout(view, params); return; }
        WindowManager.LayoutParams p = (WindowManager.LayoutParams) params;
        int original = p.type;
        p.type = map(original);
        try { base.updateViewLayout(view, p); } finally { p.type = original; }
    }
    @Override public void removeView(View view) { base.removeView(view); }
    @Override public void removeViewImmediate(View view) { base.removeViewImmediate(view); }
    @Override public Display getDefaultDisplay() { return base.getDefaultDisplay(); }
}
