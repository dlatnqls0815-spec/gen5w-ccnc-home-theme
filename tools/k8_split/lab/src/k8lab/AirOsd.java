package k8lab;

import android.content.Context;
import android.graphics.PixelFormat;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

/** Stand-in for the K8 split "SS_OSD_Window" (2046, 644x720 at x=1276) showing the air-cleaning OSD. */
public final class AirOsd {
    private static final String P = "com.mobis.splitscreen.right";
    private final Context c;
    private final WindowManager wm;
    private FrameLayout window;
    private FrameLayout osd;
    private TextView text;
    private ImageView wood;
    public static volatile boolean HW = true;
    public AirOsd(Context c) { this.c = c; wm = (WindowManager) c.getSystemService(Context.WINDOW_SERVICE); }
    public View root() { return window; }
    public void show(boolean on, boolean withText) {
        if (window == null) {
            window = new FrameLayout(c);
            FrameLayout host = new FrameLayout(c);
            host.setId(LabRes.id(P, "id", "osd_view"));
            host.setBackgroundColor(0xcc202020);
            osd = new FrameLayout(c);
            osd.setId(LabRes.id(P, "id", "ui_climate_aircleaning_osd_system_ly"));
            osd.setBackgroundColor(0xff3a3f44);
            wood = new ImageView(c);
            wood.setBackgroundColor(0xff5fb27a);
            osd.addView(wood, new FrameLayout.LayoutParams(120, 120, Gravity.CENTER_HORIZONTAL | Gravity.TOP));
            text = new TextView(c);
            text.setTextColor(0xffffffff);
            text.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, 30);
            text.setGravity(Gravity.CENTER);
            FrameLayout.LayoutParams tl = new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER);
            osd.addView(text, tl);
            host.addView(osd, new FrameLayout.LayoutParams(-1, -1));
            FrameLayout.LayoutParams hl = new FrameLayout.LayoutParams(640, 720);
            hl.leftMargin = 4;
            window.addView(host, hl);
            WindowManager.LayoutParams p = new WindowManager.LayoutParams(644, 720, 2046,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                    | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
            p.gravity = Gravity.TOP | Gravity.LEFT; p.x = 1276; p.y = 0; p.setTitle("SS_OSD_Window");
            // LAB_HW: 1 = hardware accelerated like an activity window (root alpha applies), 0 = software.
            if (HW) p.flags |= WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED;
            wm.addView(window, p);
        }
        wood.setId(LabRes.id(P, "id", on ? "air_clean_wood" : "off_air_clean_wood"));
        text.setText(withText ? (on ? "공기청정 모드를 켰습니다." : "공기청정 모드를 껐습니다.") : "");
        text.setVisibility(withText ? View.VISIBLE : View.GONE);
        osd.setVisibility(View.VISIBLE);
    }
    public void end() { if (osd != null) osd.setVisibility(View.GONE); }
    public void remove() { if (window != null) { try { wm.removeViewImmediate(window); } catch (RuntimeException ignored) { } window = null; } }
    /** True when the stock OSD is actually visible (not made transparent by the module). */
    public boolean stockVisible() { return window != null && window.getAlpha() > 0f && osd.getVisibility() == View.VISIBLE; }
}
