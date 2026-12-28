package com.mobis.splitscreen.right.r;

import android.content.Context;
import android.graphics.PixelFormat;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.WindowManager;
import android.view.animation.AlphaAnimation;
import android.view.animation.Animation;
import android.view.animation.AnimationSet;
import android.view.animation.TranslateAnimation;
import android.widget.FrameLayout;
import hmgapi.hook.Bridge;
import k8lab.LabRes;

/**
 * Emulator lab only: the stock RightSideOsd order (RightScreenHome.odex, r.i / r.h / r.k), so the K8 hooks meet the
 * same sequence as in the car: d() queues the show at the FRONT of the main queue, handleShow() puts the view into
 * osd_view and slides osd_parent in from the right (200ms), hiding slides it out and then removes the view.
 * Every frame of SS_OSD_Window is recorded: the car log cannot show whether a stock frame was visible.
 */
public class i {
    private static final String P = "com.mobis.splitscreen.right";
    public static FrameLayout VM, VN, VO;
    /** Lab: draw the window in software, where 4.4 ignores the alpha of the window root. */
    public static boolean software;
    private static i current;
    private static Handler H;
    private static Context app;
    private View mNextView, mView;
    private int mState;
    private int hideReason = 3;

    // ---- records (reset per popup by the lab) ----
    /** Frames drawn with a managed popup visible / with another stock popup made invisible. */
    public static int exposed, hiddenOther, frames, slideFrames;
    public static long firstOtherAt, otherShownAt, firstExposedAt, managedShownAt;
    /** Stock "shown" / "hidden" state changes (bD): the stock app relies on them. */
    public static int stateOn, stateOff;
    public static void reset() { exposed = hiddenOther = frames = slideFrames = stateOn = stateOff = 0; firstOtherAt = otherShownAt = firstExposedAt = managedShownAt = 0; }

    public static void setOsd(final Context c, Handler handler) {
        app = c; H = handler;
        VM = new FrameLayout(c); VM.setId(LabRes.id(P, "id", "osd_root"));
        VN = new FrameLayout(c); VN.setId(LabRes.id(P, "id", "osd_parent"));
        VO = new FrameLayout(c); VO.setId(LabRes.id(P, "id", "osd_view")); VO.setBackgroundColor(0xffcc2030); // stock: opaque 640x720 picture
        VM.addView(VN, new FrameLayout.LayoutParams(-1, -1));
        VO.setLayerType(View.LAYER_TYPE_SOFTWARE, null); // split_osd_layout.xml: osd_view layerType=software
        VN.addView(VO, new FrameLayout.LayoutParams(640, -1));
        View line = new View(c); line.setBackgroundColor(0xffcc2030); // stock: 4px edge picture beside osd_view
        VN.addView(line, new FrameLayout.LayoutParams(4, -1));
        VM.setVisibility(View.GONE); VN.setVisibility(View.GONE); VO.setVisibility(View.GONE);
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(640, 720, 2046,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                | (software ? 0 : WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED), PixelFormat.TRANSLUCENT);
        p.gravity = Gravity.TOP | Gravity.LEFT; p.x = 1280; p.y = 0; p.setTitle("SS_OSD_Window");
        ((WindowManager) c.getSystemService(Context.WINDOW_SERVICE)).addView(VM, p);
        VM.setVisibility(View.VISIBLE);
        // 4.4 drops draw listeners that were added before the window is attached.
        VM.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View v) { H.post(new Runnable() { @Override public void run() {
                VM.setVisibility(View.GONE);
                VM.getViewTreeObserver().addOnDrawListener(new ViewTreeObserver.OnDrawListener() {
                    @Override public void onDraw() { record(); }
                });
            } }); }
            @Override public void onViewDetachedFromWindow(View v) { }
        });
    }

    /** After every pre-draw callback, i.e. what this frame really shows. */
    private static void record() {
        if (VM.getVisibility() != View.VISIBLE || VO.getVisibility() != View.VISIBLE || VO.getChildCount() == 0) return;
        frames++;
        boolean managed = true;
        for (int k = 0; k < VO.getChildCount(); k++) if (!"managed".equals(VO.getChildAt(k).getTag())) managed = false;
        boolean visible = VM.getAlpha() > 0f && VN.getAlpha() > 0f && VO.getAlpha() > 0f;
        Animation a = VN.getAnimation();
        if (a != null && a.hasStarted() && !a.hasEnded()) slideFrames++;
        if (managed && visible) { exposed++; if (firstExposedAt == 0) firstExposedAt = SystemClock.uptimeMillis(); }
        if (!managed) {
            if (!visible) hiddenOther++;
            else if (firstOtherAt == 0) firstOtherAt = SystemClock.uptimeMillis();
        }
    }

    public void setView(View v) { mNextView = v; }
    public View getView() { return mNextView; }
    public static boolean showing() { return current != null; }

    public void show(int a, int b) {
        Bridge.before(P, i.class, "show", this, a, b);
        d(a, b, false);
        Bridge.after(P, i.class, "show", this, null, a, b);
    }

    public void d(int a, int b, boolean c) {
        Bridge.before(P, i.class, "d", this, a, b, c);
        final i prev = current;
        if (prev != null && prev != this) { prev.hide(1); postShow(150); }
        else postShow(0);
        Bridge.after(P, i.class, "d", this, null, a, b, c);
    }

    /** "show skip" (screen off, factory mode …): the hooks see the request, nothing is shown. */
    public void skipped() {
        Bridge.before(P, i.class, "show", this, 0, 5000);
        Bridge.after(P, i.class, "show", this, null, 0, 5000);
    }

    private void postShow(long delay) {
        Message m = Message.obtain(H, new Runnable() { @Override public void run() { handleShowHooked(); } });
        if (delay == 0) H.sendMessageAtFrontOfQueue(m); // r.h.setState(2)
        else H.sendMessageDelayed(m, delay);
    }

    private void handleShowHooked() {
        Bridge.before(P, i.class, "handleShow", this);
        handleShow();
        Bridge.after(P, i.class, "handleShow", this, null);
    }

    private void handleShow() {
        if (mNextView == null) return;
        boolean slide = VN.getVisibility() != View.VISIBLE;
        if (slide) vis(View.VISIBLE);
        View old = VO.getChildAt(0);
        if (old == mNextView && mView == mNextView) { state(true); return; }
        Animation run = VN.getAnimation();
        if (run != null) run.setAnimationListener(null);
        VN.clearAnimation();
        VO.removeAllViews();
        mView = mNextView; current = this; mState = 2;
        if (mView.getParent() instanceof ViewGroup) ((ViewGroup) mView.getParent()).removeView(mView);
        VO.addView(mView);
        if (!"managed".equals(mView.getTag())) otherShownAt = SystemClock.uptimeMillis();
        else if (managedShownAt == 0) managedShownAt = SystemClock.uptimeMillis();
        if (slide) {
            Animation a = slide(1f, 0f);
            a.setAnimationListener(new End() { @Override public void onAnimationEnd(Animation x) { if (VN.getVisibility() == View.VISIBLE) state(true); } });
            VN.startAnimation(a);
        } else state(true);
    }

    /** changeCurrentOSD */
    public void W(View v) {
        Bridge.before(P, i.class, "W", this, v);
        if (v != null && v != mView && VO.getVisibility() == View.VISIBLE && mView != null) {
            VO.addView(v); VO.removeView(mView); mView = v;
            if (!"managed".equals(v.getTag())) otherShownAt = SystemClock.uptimeMillis();
        }
        Bridge.after(P, i.class, "W", this, null, v);
    }

    /** reason 1 = replaced at once, other = slides out. */
    public void hide(int reason) {
        hideReason = reason;
        final View v = mView;
        mView = null; mState = 0;
        if (current == this) current = null;
        if (reason == 1) { VO.removeAllViews(); state(false); vis(View.GONE); return; }
        H.postDelayed(new Runnable() { @Override public void run() {
            if (current != null || v == null) return;
            Animation a = slide(0f, 1f);
            a.setAnimationListener(new End() { @Override public void onAnimationEnd(Animation x) {
                if (current != null) return;
                VO.removeAllViews(); vis(View.GONE);
            } });
            state(false);
            VN.startAnimation(a);
        } }, 25);
    }

    private static void vis(int v) { VM.setVisibility(v); VN.setVisibility(v); VO.setVisibility(v); }
    private static void state(boolean on) { if (on) stateOn++; else stateOff++; }
    private static Animation slide(float from, float to) {
        AnimationSet s = new AnimationSet(false);
        TranslateAnimation t = new TranslateAnimation(1, from, 1, to, 1, 0f, 1, 0f); t.setDuration(200); s.addAnimation(t);
        AlphaAnimation f = new AlphaAnimation(1f, 1f); f.setDuration(200); s.addAnimation(f);
        return s;
    }
    private abstract static class End implements Animation.AnimationListener {
        @Override public void onAnimationStart(Animation a) { }
        @Override public void onAnimationRepeat(Animation a) { }
    }
}
