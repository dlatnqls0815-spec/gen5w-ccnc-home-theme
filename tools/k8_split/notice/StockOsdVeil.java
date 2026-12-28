package kr.blackr.split.hook;

import android.os.Handler;
import android.os.SystemClock;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.WindowManager;
import android.view.animation.Animation;

/**
 * K8 1.0.86: the only place that makes the stock right popup window (SS_OSD_Window) transparent.
 *
 * Until 1.0.85 the ergo, air-cleaning and seat banners each saved and restored the same window's alpha, and dropped the
 * cover while their own card was not attached yet (car log 2026-12-28: every popup was covered 2-5 times, the stock one
 * visible for up to 0.3s in between). Rules now:
 *  - one owner and one generation number; a new popup takes over and every release the previous one queued is void;
 *  - a card that has not drawn yet is "coming", not "failed": only the 750ms deadline gives the stock popup back;
 *  - before each frame of the stock window the content is looked at once more, so a missed call cannot show a stock frame
 *    and any other stock popup gets the window back at once.
 * Reads and changes only this process' own view (alpha, and the length of the stock slide-in). Main thread only.
 */
final class StockOsdVeil {
    static final int OTHER = -1, NONE = 0, AIR = 1, ERGO = 2, SEAT = 3;
    static final long DEADLINE_MS = 750L;
    /** Card leaves in 220ms, stock slides out in 200ms; then the empty window becomes opaque again. */
    static final long LEAVE_MS = 540L;
    private static final String TAG = "CustomSplitNotice";
    private static final String PKG = "com.mobis.splitscreen.right";
    private static final String[] NAMES = { "none", "air", "ergo", "seatpos" };

    interface Owner {
        /** The card did not appear in time: remove it, the stock popup is visible again. */
        void veilFailed();
    }
    interface Guard {
        /** A managed popup is about to be drawn. */
        void managed(int kind, View window);
        /** Another stock popup is about to be drawn. */
        void other();
    }

    private final Handler ui;
    private Owner owner;
    private int ownerKind;
    private int generation;
    private View window;
    private float stockAlpha = 1f;
    private boolean drawn, leaving;
    /** The popup was put on screen (handleShow / W), not only requested. */
    private boolean onScreen;
    private long heldAt;
    private int caught;
    private View failed;
    private Runnable deadline, release;
    private View watched;
    private ViewTreeObserver.OnPreDrawListener preDraw;

    StockOsdVeil(Handler ui) { this.ui = ui; }

    // ── content of the stock window ──
    private static int idAir, idErgo, idErgoNavi, idSeat, idSeatNavi, idHost, idSlide;
    private static void ids(View v) {
        if (idHost != 0 || v.getResources() == null) return;
        idAir = id(v, "ui_climate_aircleaning_osd_system_ly");
        idErgo = id(v, "ergoseat_osd");
        idErgoNavi = id(v, "ergoseat_osd_navi");
        idSeat = id(v, "seatposition_osd");
        idSeatNavi = id(v, "seatpositionosd_navi");
        idSlide = id(v, "osd_parent");
        idHost = id(v, "osd_view");
    }
    private static int id(View v, String name) { return v.getResources().getIdentifier(name, "id", PKG); }
    private static boolean has(View v, int id) { return id != 0 && v.findViewById(id) != null; }

    /** Which of our popups this stock view is (attached or not); NONE for any other. */
    static int kindOf(View v) {
        if (v == null) return NONE;
        ids(v);
        if (has(v, idAir)) return AIR;
        if (has(v, idErgo) || has(v, idErgoNavi)) return ERGO;
        if (has(v, idSeat) || has(v, idSeatNavi)) return SEAT;
        return NONE;
    }

    /** What the stock window shows now. Any visible view that is not ours wins: it must never be hidden. */
    static int shown(View window) {
        if (window == null) return NONE;
        ids(window);
        View host = idHost == 0 ? null : window.findViewById(idHost);
        if (!(host instanceof ViewGroup) || !host.isShown()) return NONE;
        int kind = NONE;
        ViewGroup g = (ViewGroup) host;
        for (int i = 0; i < g.getChildCount(); i++) {
            View child = g.getChildAt(i);
            if (child.getVisibility() != View.VISIBLE) continue;
            int k = kindOf(child);
            if (k == NONE) return OTHER;
            kind = k;
        }
        return kind;
    }

    // ── cover ──
    /**
     * Cover the stock window for this owner. showing = the popup is being put on screen now (not just requested):
     * only then may it take the window from another popup whose card is still up. Returns the generation, 0 = refused.
     */
    int take(Owner who, int kind, View w, String from, boolean showing) {
        if (who == null || w == null || isFailedShown()) return 0;
        if (owner == who && window == w && !leaving) {
            keep(generation);
            if (showing && !onScreen) { onScreen = true; if (!drawn) arm(); } // once: from the real show, never prolonged
            return generation;
        }
        if (owner != null && owner != who && !leaving && !showing) return 0;
        boolean covered = owner != null && window == w;
        if (owner != null && window != w) open();
        cancel();
        if (!covered) stockAlpha = w.getAlpha() > 0f ? w.getAlpha() : 1f;
        generation++;
        String before = owner == null ? "" : " after=" + NAMES[ownerKind];
        owner = who; ownerKind = kind; window = w;
        drawn = false; leaving = false; caught = 0; onScreen = showing;
        heldAt = SystemClock.elapsedRealtime();
        w.setAlpha(0f);
        arm();
        Log.i(TAG, "osd veil on gen=" + generation + " " + NAMES[kind] + " from=" + from + before + " windows=" + windows());
        return generation;
    }

    boolean owns(int gen) { return gen != 0 && gen == generation && owner != null; }

    boolean held() { return owner != null; }
    boolean covers(int kind) { return owner != null && ownerKind == kind && !leaving; }

    void keep(int gen) {
        if (!owns(gen) || window.getAlpha() == 0f) return;
        caught++;
        window.setAlpha(0f);
    }

    /** A card window was added. The deadline counts from the popup; only a second card for the same popup starts it anew. */
    void attached(int gen) {
        if (!owns(gen) || !drawn) return;
        drawn = false;
        arm();
    }

    void drawn(int gen) {
        if (!owns(gen) || drawn) return;
        drawn = true;
        if (deadline != null) { ui.removeCallbacks(deadline); deadline = null; }
        Log.i(TAG, "osd card first-frame gen=" + gen + " " + NAMES[ownerKind] + " +" + (SystemClock.elapsedRealtime() - heldAt) + "ms");
    }

    /** The stock popup is gone; open the window once both exit animations are over, unless a new popup took it. */
    void leave(final int gen) {
        if (!owns(gen)) return;
        cancel();
        leaving = true;
        release = new Runnable() { @Override public void run() { release = null; release(gen, "exit"); } };
        ui.postDelayed(release, LEAVE_MS);
    }

    void release(int gen, String reason) {
        if (owns(gen)) drop(reason);
    }

    /** Priority screens, other stock popups, module off. */
    void releaseAll(String reason) {
        if (owner != null) drop(reason);
    }

    /**
     * Give this popup back to the stock app and leave it alone until it is off the screen. Only the banner that holds the
     * window may say so: a late failure of a replaced one must not block (or uncover) the popup shown now.
     */
    void fail(Owner who, int gen, View source, String reason) {
        if (owner != who || !owns(gen)) return;
        failed = source != null ? source : shownView(window);
        release(gen, reason);
    }

    boolean isFailed(View source) { return isFailedShown() && failed == source; }

    private boolean isFailedShown() {
        if (failed != null && !failed.isShown()) failed = null;
        return failed != null;
    }

    private void drop(String reason) {
        cancel();
        open();
        Log.i(TAG, "osd veil off gen=" + generation + " " + NAMES[ownerKind] + " reason=" + reason
            + " held=" + (SystemClock.elapsedRealtime() - heldAt) + "ms drawn=" + drawn + " caught=" + caught);
        owner = null; window = null; leaving = false; drawn = false;
    }

    private void open() {
        try { if (window != null && window.getAlpha() == 0f) window.setAlpha(stockAlpha); }
        catch (RuntimeException | LinkageError ignored) { }
    }

    private void cancel() {
        if (deadline != null) ui.removeCallbacks(deadline);
        if (release != null) ui.removeCallbacks(release);
        deadline = null; release = null;
    }

    /** On our own handler: View.postDelayed waits for the window to attach, which is exactly what may have failed. */
    private void arm() {
        if (deadline != null) ui.removeCallbacks(deadline);
        final int gen = generation;
        deadline = new Runnable() {
            @Override public void run() {
                deadline = null;
                if (!owns(gen) || drawn) return;
                Owner late = owner;
                failed = shownView(window);
                drop("no-first-frame");
                late.veilFailed();
            }
        };
        ui.postDelayed(deadline, DEADLINE_MS);
    }

    private static View shownView(View w) {
        int[] all = { idAir, idErgo, idErgoNavi, idSeat, idSeatNavi };
        for (int id : all) {
            View v = id == 0 || w == null ? null : w.findViewById(id);
            if (v != null && v.isShown()) return v;
        }
        return null;
    }

    // ── last look before each stock frame ──
    void watch(View w, final Guard guard) {
        if (w == null || w == watched) return;
        try {
            if (watched != null && preDraw != null) watched.getViewTreeObserver().removeOnPreDrawListener(preDraw);
        } catch (RuntimeException ignored) { }
        watched = w;
        preDraw = new ViewTreeObserver.OnPreDrawListener() {
            @Override public boolean onPreDraw() {
                try {
                    int kind = shown(watched);
                    if (kind == OTHER) guard.other();
                    else if (kind != NONE) guard.managed(kind, watched);
                } catch (RuntimeException | LinkageError ignored) { }
                return true;
            }
        };
        w.getViewTreeObserver().addOnPreDrawListener(preDraw);
    }

    /**
     * The hidden stock popup need not slide in for 200ms. Its length becomes 0 instead of clearing it: an animation that
     * is cleared before its first frame never reports its end, and the stock app marks the popup as shown only there.
     */
    void skipSlide(int kind) {
        if (owner == null || ownerKind != kind || window == null) return;
        View slide = idSlide == 0 ? null : window.findViewById(idSlide);
        Animation a = slide == null ? null : slide.getAnimation();
        if (a != null && !a.hasStarted()) a.setDuration(0L);
    }

    /** Titles of this process' visible windows, for the car log. */
    private static String windows() {
        StringBuilder out = new StringBuilder();
        try {
            Class<?> cls = Class.forName("android.view.WindowManagerGlobal");
            java.lang.reflect.Field f = cls.getDeclaredField("mViews");
            f.setAccessible(true);
            Object views = f.get(cls.getMethod("getInstance").invoke(null));
            int n = views instanceof java.util.List ? ((java.util.List<?>) views).size() : java.lang.reflect.Array.getLength(views);
            for (int i = 0; i < n; i++) {
                Object v = views instanceof java.util.List ? ((java.util.List<?>) views).get(i) : java.lang.reflect.Array.get(views, i);
                if (!(v instanceof View) || !((View) v).isShown() || !(((View) v).getLayoutParams() instanceof WindowManager.LayoutParams)) continue;
                CharSequence title = ((WindowManager.LayoutParams) ((View) v).getLayoutParams()).getTitle();
                String t = String.valueOf(title);
                if (out.length() > 0) out.append(',');
                out.append(t.substring(t.lastIndexOf('.') + 1));
            }
        } catch (Exception | LinkageError ignored) { }
        return out.toString();
    }
}
