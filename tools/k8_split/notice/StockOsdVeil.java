package kr.blackr.split.hook;

import android.os.Handler;
import android.os.SystemClock;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.WindowManager;

/**
 * K8 1.0.89: the stock right popup window (SS_OSD_Window) is CLOSED by default and opened only for popups that are not ours.
 *
 * Until 1.0.88 it was the other way round: open by default, transparent while one of our three popups (ergo, air cleaning,
 * seat position) was up AND everything else went well. Any exception to that - banners not allowed right now (call, reverse
 * camera, first half second after start, one failed provider call), a card that drew late, a refused card window - gave the
 * whole stock popup back, and that is what kept jumping out. Rules now:
 *  - what is visible depends only on what the stock window contains, never on our card. A failed card means no banner;
 *  - it is decided again right before every frame of that window (OnPreDraw), after every show call and every 0.25s;
 *  - any other stock popup, and anything unknown, opens the window before its first frame;
 *  - the stock popups come back only when the module is off, on an unknown window layout, or after three popups in a row
 *    without any banner (then the information would be lost for good).
 * Changes only the alpha of three views of this process: the window root, osd_parent and osd_view. The root alone is not
 * enough: 4.4 ignores the alpha of a window root when that window is drawn in software. osd_parent also carries the 4px edge
 * picture beside osd_view, the opaque background.
 * The stock state machine, its timers and its slide keep running untouched. Main thread only.
 */
final class StockOsdVeil {
    static final int OTHER = -1, NONE = 0, AIR = 1, ERGO = 2, SEAT = 3;
    /** A card that has not drawn by then is thrown away and built once more. */
    static final long DEADLINE_MS = 1500L;
    static final int MAX_TRIES = 4, MAX_LOST = 3;
    private static final String TAG = "CustomSplitNotice";
    private static final String PKG = "com.mobis.splitscreen.right";
    private static final String[] NAMES = { "none", "air", "ergo", "seatpos" };

    interface Guard {
        /** Module on and the theme home answering: our three stock popups stay hidden. */
        boolean covering();
        /** Banners may be shown now (no call, no reverse camera …). Never decides what the stock window shows. */
        boolean cardAllowed();
        /** One of our popups came on screen: build its card soon. */
        void managed(int kind);
        /** Another stock popup came on screen: our cards go. */
        void other();
        /** The card of this popup did not draw in time: remove it, it is built again. */
        void cardLate(int kind);
    }

    private final Handler ui;
    private final Guard guard;
    private View window, slide, host;
    private ViewTreeObserver observer;
    private final ViewTreeObserver.OnPreDrawListener preDraw = new ViewTreeObserver.OnPreDrawListener() {
        @Override public boolean onPreDraw() { apply("frame"); return true; }
    };

    /** The popup on screen now: NONE, OTHER or one of ours. */
    private int now;
    private int serial, tries, lost;
    /** hidden = the stock window is really closed for the popup on screen; without that no card is built or counted. */
    private boolean hidden, drawn, blocked, gaveUp;
    /** One popup counts as lost once, however often it is shown again while it is up. */
    private boolean counted;
    private long since;
    private Runnable deadline;

    StockOsdVeil(Handler ui, Guard guard) { this.ui = ui; this.guard = guard; }

    // ── content of the stock window ──
    private static int idAir, idErgo, idErgoNavi, idSeat, idSeatNavi, idSlide, idHost;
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
    /** Contains that popup and it is really showing: air cleaning shares its layout file with other climate notices. */
    private static boolean has(View v, int id) {
        View at = id == 0 ? null : v.findViewById(id);
        while (at != null && at.getVisibility() == View.VISIBLE) {
            if (at == v) return true;
            at = at.getParent() instanceof View ? (View) at.getParent() : null;
        }
        return false;
    }

    /** Which of our popups this stock view is (attached or not); NONE for any other. */
    static int kindOf(View v) {
        if (v == null) return NONE;
        ids(v);
        if (has(v, idAir)) return AIR;
        if (has(v, idErgo) || has(v, idErgoNavi)) return ERGO;
        if (has(v, idSeat) || has(v, idSeatNavi)) return SEAT;
        return NONE;
    }

    /** What the stock window shows now. Anything visible that is not ours wins: it must never be hidden. */
    static int shown(View window) {
        if (window == null) return NONE;
        ids(window);
        View host = idHost == 0 ? null : window.findViewById(idHost);
        if (!(host instanceof ViewGroup)) return OTHER;
        if (!host.isShown()) return NONE;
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

    /** The popup window of the K8 (640 wide) or of ECOUI cars (644). Any other layout is left to the stock app. */
    static boolean known(int type, int x, int y, int width, int height) {
        if (type != 2046 || y != 0 || (height != 720 && height != ViewGroup.LayoutParams.MATCH_PARENT)) return false;
        return (x == 1280 && (width == 640 || width == ViewGroup.LayoutParams.MATCH_PARENT))
            || (x == 1276 && (width == 644 || width == ViewGroup.LayoutParams.MATCH_PARENT));
    }
    private static boolean known(View w) {
        if (!(w.getLayoutParams() instanceof WindowManager.LayoutParams)) return false;
        WindowManager.LayoutParams p = (WindowManager.LayoutParams) w.getLayoutParams();
        return known(p.type, p.x, p.y, p.width, p.height);
    }

    // ── the one decision ──
    /** Follow this window. Cheap when nothing changed; called by every hook and every 0.25s. */
    void watch(View w) {
        if (w == null) return;
        ViewTreeObserver live = w.getViewTreeObserver();
        if (w == window && live == observer) return;
        try { if (observer != null && observer.isAlive()) observer.removeOnPreDrawListener(preDraw); }
        catch (RuntimeException ignored) { }
        ids(w);
        window = w;
        slide = idSlide == 0 ? null : w.findViewById(idSlide);
        host = idHost == 0 ? null : w.findViewById(idHost);
        // A window that attaches later merges its listeners into the live observer: never leave two.
        live.removeOnPreDrawListener(preDraw);
        live.addOnPreDrawListener(preDraw);
        observer = live;
        Log.i(TAG, "osd cover watching known=" + known(w) + " covering=" + guard.covering());
    }

    void apply(String from) {
        View w = window;
        if (w == null) return;
        int kind;
        boolean hide;
        try {
            kind = shown(w);
            hide = kind != OTHER && !gaveUp && guard.covering() && known(w);
        } catch (RuntimeException | LinkageError unreadable) { kind = OTHER; hide = false; }
        boolean leak = hide && kind != NONE && now == kind && (w.getAlpha() > 0f || slide != null && slide.getAlpha() > 0f);
        set(w, hide);
        set(slide, hide);
        set(host, hide);
        if (leak) Log.w(TAG, "osd cover restored #" + serial + " " + NAMES[kind] + " from=" + from);
        boolean closedNow = hide && !hidden;
        hidden = hide;
        if (kind != now) changed(kind, from, hide);
        else if (closedNow && kind > NONE) begin();
    }

    private static void set(View v, boolean hide) {
        float a = hide ? 0f : 1f;
        if (v != null && v.getAlpha() != a) v.setAlpha(a);
    }

    private void changed(int kind, String from, boolean hide) {
        if (now > NONE) {
            Log.i(TAG, "osd cover end #" + serial + " " + NAMES[now] + " " + (SystemClock.elapsedRealtime() - since) + "ms card="
                + (drawn ? "drawn" : blocked ? "failed" : "none"));
            disarm();
        }
        now = kind;
        counted = false;
        if (kind == OTHER) guard.other();
        else if (kind != NONE) {
            begin();
            Log.i(TAG, "osd cover #" + serial + " " + NAMES[kind] + " from=" + from + " hidden=" + hide
                + (hide ? "" : gaveUp ? " (no card 3 times)" : known(window) ? " (module off)" : " (unknown window)")
                + " card=" + guard.cardAllowed());
            guard.managed(kind);
        }
    }

    // ── our card for the popup on screen ──
    private void begin() {
        serial++;
        tries = 0; drawn = false; blocked = false;
        since = SystemClock.elapsedRealtime();
        arm();
    }

    /** handleShow / W put this popup on screen (again). A card that failed gets a new chance. */
    void shownAgain(int kind) { if (kind == now && blocked) begin(); }

    /** This popup is on screen and hidden, and its card has not failed for good. */
    boolean cardWanted(int kind) { return kind == now && hidden && !blocked; }

    /** A card window was added: from here it has the whole deadline, however late it was built. */
    void attached(int kind) {
        if (kind != now) return;
        drawn = false;
        arm();
    }

    void drawn(int kind) {
        if (kind != now || drawn) return;
        drawn = true; lost = 0; tries = 0;
        disarm();
        Log.i(TAG, "osd card first-frame #" + serial + " " + NAMES[kind] + " +" + (SystemClock.elapsedRealtime() - since) + "ms");
    }

    /** The card could not be built. The stock popup stays hidden; the next check tries again. */
    void failed(int kind, String reason) {
        if (!cardWanted(kind)) return;
        drawn = false;
        if (++tries < MAX_TRIES) return;
        blocked = true;
        disarm();
        if (!counted) { counted = true; lost++; }
        gaveUp = lost >= MAX_LOST;
        Log.w(TAG, "osd card failed #" + serial + " " + NAMES[kind] + " reason=" + reason + " lost=" + lost
            + (gaveUp ? " -> stock popups are back until the next start" : ""));
        apply("failed");
    }

    private void arm() {
        disarm();
        final int id = serial;
        final boolean allowed = guard.cardAllowed();
        deadline = new Runnable() {
            @Override public void run() {
                deadline = null;
                if (id != serial || now <= NONE || drawn || blocked) return;
                int kind = now;
                if (hidden && allowed && guard.cardAllowed()) { // allowed only since a moment: a new deadline instead
                    guard.cardLate(kind);
                    tries++; // counts double: two late cards are enough
                    failed(kind, "no-first-frame");
                }
                if (!blocked) arm();
            }
        };
        ui.postDelayed(deadline, DEADLINE_MS);
    }

    /** On our own handler: View.postDelayed waits for the window to attach, which is exactly what may have failed. */
    private void disarm() {
        if (deadline != null) ui.removeCallbacks(deadline);
        deadline = null;
    }
}
