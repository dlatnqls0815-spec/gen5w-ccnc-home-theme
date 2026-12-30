package io.github.k8widgettest;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.SystemClock;
import android.util.Log;
import android.view.Choreographer;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import kr.blackr.split.addons.AddonDiscovery;
import kr.blackr.split.addons.AddonPager;
import kr.blackr.split.addons.PageSwipeFrame;

/**
 * Emulator only: the split panel's real pager (AddonPager + AddonSession + PageSwipeFrame) with the real widgets of the home,
 * swiped by synthetic fingers on the UI thread. Per swipe it logs the frame gaps from touch to rest and when the new page's
 * picture was on screen. Run by tools/emu_split_pager.py.
 */
public final class PagerLab extends Activity {
    private static final String TAG = "K8PagerLab";
    private final Handler ui = new Handler();
    private PageSwipeFrame gesture;
    private FrameLayout host;
    private AddonPager pager;
    private int count;
    private String status = "";
    private final List<Long> gaps = new ArrayList<Long>();
    private long last, down, up, shown, still;
    private boolean measuring;
    private float lastY = Float.NaN;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        if (!android.os.Build.FINGERPRINT.startsWith("generic") && !android.os.Build.HARDWARE.matches("goldfish|ranchu")) { finish(); return; }
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xff101315);
        setContentView(root);
        gesture = new PageSwipeFrame(this);
        host = new FrameLayout(this);
        gesture.addView(host, new FrameLayout.LayoutParams(-1, -1));
        FrameLayout.LayoutParams at = new FrameLayout.LayoutParams(616, 602);
        at.leftMargin = 1292; at.topMargin = 12;
        root.addView(gesture, at);
        pager = new AddonPager(this, host, new AddonPager.Listener() {
            @Override public void onPage(int current, int n, String title) { count = n; Log.i(TAG, "page " + current + "/" + n + " " + pager_key()); }
            @Override public void onStatus(String value) { status = value; if (!value.isEmpty()) Log.i(TAG, "status " + value); }
        });
        TextView builtin = new TextView(this);
        builtin.setText("순정 카드"); builtin.setTextSize(60); builtin.setTextColor(Color.WHITE); builtin.setBackgroundColor(0xff335577); builtin.setTag("media");
        pager.addExtraPage(builtin, "");
        Hook.stage(gesture, pager);
        gesture.setOnPage(new PageSwipeFrame.OnPage() { @Override public boolean onMove(int delta) { return pager.move(delta); } });
        List<AddonDiscovery.Addon> all = new ArrayList<AddonDiscovery.Addon>();
        String only = getIntent().getStringExtra("ids");
        for (AddonDiscovery.Addon a : AddonDiscovery.find(this))
            if (only == null || Arrays.asList(only.split(",")).contains(a.widgetId)) all.add(a);
        pager.setPages(all);
        if (!all.isEmpty()) pager.restoreSelection("addon:" + all.get(0).key());
        pager.setVisible(true);
        registerReceiver(new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent i) { run(i); }
        }, new IntentFilter("io.github.k8widgettest.PAGER"));
        Choreographer.getInstance().postFrameCallback(frame);
        Log.i(TAG, "ready pages=" + count);
    }

    private String pager_key() { return pager == null ? "" : String.valueOf(pager.selectedKey()).replaceAll(".*#", ""); }

    private final Choreographer.FrameCallback frame = new Choreographer.FrameCallback() {
        @Override public void doFrame(long nanos) {
            long now = nanos / 1000000L;
            if (measuring) {
                if (last > 0) gaps.add(now - last);
                if (up > 0 && shown == 0 && picture()) shown = SystemClock.uptimeMillis();
                float y = host.getTranslationY();
                if (up > 0 && y == lastY) { if (still == 0) still = SystemClock.uptimeMillis(); } else still = 0;
                lastY = y;
            }
            last = now;
            Choreographer.getInstance().postFrameCallback(this);
        }
    };

    /** The page now selected has content inside the panel. */
    private boolean picture() {
        for (int i = 0; i < host.getChildCount(); i++) {
            View v = host.getChildAt(i);
            if (v.getVisibility() != View.VISIBLE) continue;
            if (Math.abs(v.getTranslationY()) > 1) continue; // another page of the strip
            return !Hook.boxed() || ((ViewGroup) v).getChildCount() > 0;
        }
        return false;
    }

    private void run(Intent i) {
        String c = i.getStringExtra("c");
        if ("theme".equals(c)) { pager.setLightTheme(i.getBooleanExtra("light", false)); return; }
        if ("visible".equals(c)) { pager.setVisible(i.getBooleanExtra("on", true)); return; }
        if ("views".equals(c)) {
            StringBuilder b = new StringBuilder();
            for (int k = 0; k < host.getChildCount(); k++) {
                View v = host.getChildAt(k);
                b.append(" [").append(v.getVisibility() == 0 ? "V" : "I").append(" y=").append((int) v.getTranslationY()).append(" layer=").append(v.getLayerType())
                    .append(" kids=").append(v instanceof ViewGroup ? ((ViewGroup) v).getChildCount() : -1).append("]");
            }
            Log.i(TAG, "views " + pager_key() + " host=" + host.getTranslationY() + b);
            return;
        }
        final int dir = i.getIntExtra("dir", 1), ms = i.getIntExtra("ms", 160), dist = i.getIntExtra("dist", 260), rest = i.getIntExtra("rest", 1200);
        final int times = i.getIntExtra("n", 1);
        final boolean cancel = i.getBooleanExtra("back", false);
        swipes(dir, ms, dist, rest, times, cancel);
    }

    private void swipes(final int dir, final int ms, final int dist, final int rest, final int left, final boolean back) {
        if (left <= 0) { Log.i(TAG, "done"); return; }
        swipe(dir, ms, dist, back, new Runnable() { @Override public void run() {
            ui.postDelayed(new Runnable() { @Override public void run() { report(dir); swipes(dir, ms, dist, rest, left - 1, back); } }, rest);
        }});
    }

    private void swipe(final int dir, final int ms, final int dist, final boolean back, final Runnable end) {
        final float x = 300, from = dir > 0 ? 450 : 150;
        gaps.clear(); up = shown = still = 0; measuring = true;
        down = SystemClock.uptimeMillis();
        send(MotionEvent.ACTION_DOWN, x, from);
        final Choreographer.FrameCallback move = new Choreographer.FrameCallback() {
            @Override public void doFrame(long n) {
                float t = Math.min(1f, (SystemClock.uptimeMillis() - down) / (float) ms);
                float p = back ? (t < .5f ? 2 * t : 2 - 2 * t) : t;
                send(MotionEvent.ACTION_MOVE, x, from - dir * dist * p);
                if (t < 1f) { Choreographer.getInstance().postFrameCallback(this); return; }
                send(MotionEvent.ACTION_UP, x, from - dir * dist * p);
                up = SystemClock.uptimeMillis();
                if (picture()) shown = up;
                end.run();
            }
        };
        Choreographer.getInstance().postFrameCallback(move);
    }

    private void send(int action, float x, float y) {
        MotionEvent e = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0);
        gesture.dispatchTouchEvent(e);
        e.recycle();
    }

    private void report(int dir) {
        measuring = false;
        List<Long> until = new ArrayList<Long>();
        long sum = 0, total = (still == 0 ? SystemClock.uptimeMillis() : still) - down;
        for (Long g : gaps) { if (sum > total) break; until.add(g); sum += g; }
        long worst = 0; int late = 0, very = 0;
        for (Long g : until) { worst = Math.max(worst, g); if (g > 20) late++; if (g > 34) very++; }
        long worstAll = 0; for (Long g : gaps) worstAll = Math.max(worstAll, g);
        Log.i(TAG, "SWIPE dir=" + dir + " to=" + pager_key() + " frames=" + until.size() + " late=" + late + " very=" + very + " worst=" + worst
            + " picture=" + (shown == 0 ? -1 : shown - up) + " rest=" + (still == 0 ? -1 : still - up) + " worstAfter=" + worstAll + " status=" + status);
    }

    @Override public void onDestroy() { if (pager != null) pager.close(); super.onDestroy(); }
}
