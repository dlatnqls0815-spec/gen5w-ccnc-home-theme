package kr.blackr.split.hook;

import android.app.ActivityManager;
import android.content.*;
import android.graphics.PixelFormat;
import android.os.*;
import android.util.Log;
import android.view.*;
import android.widget.*;
import hmgapi.hook.ModContext;

/**
 * Stand-in of the stock split process: a magenta split window + the stock button window, and the phase plumbing of
 * overlay.py (updateHomeNavFromIntent / syncPanel / 1s foreground poll / 250ms scan) around the REAL PanelEdgeHandle.
 */
public final class NavLab {
    private static NavLab self;
    private final Context c; private final Handler ui = new Handler(Looper.getMainLooper()); private final Handler worker;
    private final PanelEdgeHandle edge = new PanelEdgeHandle(); private final ModContext mod = new ModContext();
    private int homePhase = -1, last = -9; private long homeStart, homeDuration, awaySince; private float homeFrom; private Boolean navFg; private final int busy;

    /** block = ms this thread is held while the widgets are released (car log 2026-12-28: 500-1100), defer = overlay.py 1.0.90 order. */
    private static int block; private static boolean defer; private boolean attached = true; private long hiddenSince;
    public static void start(Context c, int busy, int block, boolean defer) { NavLab.block = block; NavLab.defer = defer; if (self == null) self = new NavLab(c.getApplicationContext(), busy); }
    private final Runnable phaseEnd = new Runnable() { @Override public void run() { sync("end"); } };

    private NavLab(Context c, int busy) {
        this.c = c; this.busy = busy;
        HandlerThread t = new HandlerThread("poll"); t.start(); worker = new Handler(t.getLooper());
        WindowManager wm = (WindowManager) c.getSystemService(Context.WINDOW_SERVICE);
        FrameLayout panel = new FrameLayout(c); panel.setBackgroundColor(0xffff00ff);
        wm.addView(panel, params("com.mobis.splitscreen.right", 1280, 0, 640, 626));
        FrameLayout button = new FrameLayout(c);
        for (int i = 0; i < 2; i++) { ImageButton b = new ImageButton(c); b.setVisibility(i == 0 ? View.VISIBLE : View.GONE); button.addView(b, new FrameLayout.LayoutParams(80, 192)); }
        wm.addView(button, params("SS_Button_Window", 1840, 217, 80, 192));
        edge.start(mod);
        c.registerReceiver(new BroadcastReceiver() { @Override public void onReceive(Context x, Intent i) { signal(i); } },
            new IntentFilter("io.github.k8home.SIDE_CLIMATE_RAIL"), null, ui);
        worker.post(new Runnable() { @Override public void run() {
            java.util.List<ActivityManager.RunningTaskInfo> r = ((ActivityManager) NavLab.this.c.getSystemService(Context.ACTIVITY_SERVICE)).getRunningTasks(1);
            final boolean nav = !r.isEmpty() && r.get(0).topActivity.getClassName().endsWith("EmuNaviActivity");
            ui.post(new Runnable() { @Override public void run() {
                navFg = nav; if (nav) awaySince = 0; else if (awaySince == 0) awaySince = SystemClock.uptimeMillis(); sync("poll"); } });
            worker.postDelayed(this, 1000);
        } });
        ui.post(new Runnable() { @Override public void run() { sync("scan"); ui.postDelayed(this, 250); } });
    }
    private static WindowManager.LayoutParams params(String title, int x, int y, int w, int h) {
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(w, h, WindowManager.LayoutParams.TYPE_SYSTEM_ALERT,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS, PixelFormat.TRANSLUCENT);
        p.gravity = Gravity.TOP | Gravity.LEFT; p.x = x; p.y = y; p.setTitle(title); return p;
    }
    private void signal(Intent i) {
        if (busy > 0) SystemClock.sleep(busy);
        int phase = i.getIntExtra("nav_phase", i.getBooleanExtra("nav_visible", true) ? -1 : PanelEdgeHandle.OFF);
        homeStart = phase < 0 ? 0 : Math.min(SystemClock.uptimeMillis(), i.getLongExtra("nav_start", 0));
        homeDuration = phase < 0 ? 0 : Math.min(10000L, Math.max(0L, i.getLongExtra("nav_duration", 0)));
        homeFrom = phase < 0 ? 0f : i.getFloatExtra("nav_from", 0f);
        if (homePhase != phase) awaySince = 0;
        homePhase = phase;
        if (defer) { ui.removeCallbacks(phaseEnd); if (phase == PanelEdgeHandle.HOLD || phase == PanelEdgeHandle.LEAVE) ui.postAtTime(phaseEnd, homeStart + homeDuration); }
        Log.i("K8NavEmu", "signal phase=" + phase + " age=" + (homeStart == 0 ? -1 : SystemClock.uptimeMillis() - homeStart) + " dur=" + homeDuration);
        sync("signal");
    }
    private void sync(String why) {
        long now = SystemClock.uptimeMillis();
        int p = PanelEdgeHandle.resolvePhase(homePhase, false, false, navFg, awaySince == 0 ? 0 : now - awaySince, now - homeStart, homeDuration);
        boolean mask = p == PanelEdgeHandle.SHOWN && PanelEdgeHandle.shouldMaskButton(homePhase, false, false, p);
        if (p == PanelEdgeHandle.OFF || p == PanelEdgeHandle.SHOWN) edge.transition(p, 0, 0, 0f, mask);
        else edge.transition(p, homeStart, homeDuration, homeFrom, false);
        if (p != PanelEdgeHandle.OFF) { hiddenSince = 0; if (p != PanelEdgeHandle.HOLD && p != PanelEdgeHandle.LEAVE) attached = true; }
        else { if (hiddenSince == 0) hiddenSince = now; if (attached && (!defer || now - hiddenSince >= 300)) { attached = false; SystemClock.sleep(block); } }
        if (p != last) { last = p; Log.i("K8NavEmu", "phase " + p + " by " + why); }
    }
}
