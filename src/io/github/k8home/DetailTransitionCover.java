package io.github.k8home;

import android.app.Activity;
import android.content.ComponentCallbacks2;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.os.Handler;
import android.os.IBinder;
import android.os.SystemClock;
import android.util.Log;
import android.view.Choreographer;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.webkit.WebView;
import android.widget.FrameLayout;

/**
 * 1.0.205: 미디어·설정·전화 ↔ 홈 전환용 순수 Android HWUI 60fps 페이드 막.
 * - Chrome 30 WebView 의 11~16프레임 복합 CSS 애니메이션 대신, 떠나는 화면 1장을 캡처해 덮고
 *   뒤에서 즉시 1회 교체한 뒤 준비 신호를 받아 HWUI 로 130ms 부드럽게 페이드아웃한다.
 * - 단일 재사용 RGB_565 비트맵 1장만 사용하며 메모리 부족·directCover·비활성 시 즉시 폴백한다.
 * - 후방카메라·포커스 이탈·onPause·터치 유입 시 지체 없이 막을 걷어 입력 유실·화면 가림을 차단한다.
 */
final class DetailTransitionCover {
    private static final String TAG = "K8Perf";
    private static final long READY_FALLBACK_MS = 450L;
    private static final long FADE_DURATION_MS = 135L;
    private static final long MAP_WAIT_CAP_MS = 160L;

    interface Host {
        WebView webView();
        FrameLayout mapSlotView();
        /** 홈 화면 창 안의 통화 배너(안 떠 있으면 null). */
        View callBanner();
        /** 원색으로 먼저 그려 볼 자리. */
        Bitmap scratch(int w, int h);
        /** 1.0.247: 홈·앱 목록 캐시 비트맵이 깨끗하면 상세 진입 캡처(250ms)를 건너뛰고 재사용한다. */
        Bitmap cachedDeckBitmap(String fromPage);
        boolean isMap2dVisible();
        int mapAbsX();
        int mapAbsY();
        boolean isActivityActive();
        void onDetailCommitJs(String nextPage, int seq);
        void onDetailFadeFinished();
    }

    private final Activity activity;
    private final WindowManager wm;
    private final Handler ui;
    private final Host host;

    private Bitmap snapBmp;
    private Bitmap freshBmp;
    private Bitmap drawBmp;
    private CoverView view;
    private WindowManager.LayoutParams winParams;
    private boolean winAdded;
    private boolean winVisible;

    private boolean active;
    private boolean waitingReady;
    private boolean fading;
    private int seq;
    private boolean targetIsHome;
    private long fadeStartMs;
    private float coverAlpha = 1f;
    private boolean animScheduled;

    DetailTransitionCover(Activity activity, Handler ui, Host host) {
        this.activity = activity;
        this.wm = activity.getWindowManager();
        this.ui = ui;
        this.host = host;
    }

    boolean isActive() {
        return active || fading;
    }

    /** JS showPage() 직전에 호출: 현재 화면 1장을 덮고 뒤에서 즉시 교체하도록 커밋 신호를 보낸다. */
    void prepare(final String fromPage, final String nextPage, final int reqSeq) {
        stopAll("reprepare");
        seq = reqSeq;
        targetIsHome = "home".equals(nextPage);
        WebView w = host.webView();
        if (!host.isActivityActive() || w == null || w.getWidth() <= 64 || w.getHeight() <= 64) {
            host.onDetailCommitJs(nextPage, reqSeq);
            return;
        }
        if (!captureFullScreen(w, fromPage)) {
            host.onDetailCommitJs(nextPage, reqSeq);
            return;
        }
        coverAlpha = 1f;
        active = true;
        waitingReady = true;
        fading = false;
        if (!showCover()) {
            active = false;
            waitingReady = false;
            host.onDetailCommitJs(nextPage, reqSeq);
            return;
        }
        view.invalidate();
        ui.removeCallbacks(readyFallback);
        ui.postDelayed(readyFallback, READY_FALLBACK_MS);
        host.onDetailCommitJs(nextPage, reqSeq);
    }

    /** JS 가 즉시 교체 + 2 rAF 를 마친 뒤 호출. */
    void onReady(final int doneSeq) {
        if (!active || !waitingReady || doneSeq != seq) return;
        waitingReady = false;
        ui.removeCallbacks(readyFallback);
        if (targetIsHome && host.isMap2dVisible()) {
            // 홈 복귀 시 라이브 지도가 이미 보이면 1프레임 뒤 페이드 시작
            ui.post(startFadeTask);
        } else if (targetIsHome) {
            ui.postDelayed(startFadeTask, 32L);
        } else {
            ui.post(startFadeTask);
        }
    }

    private final Runnable startFadeTask = new Runnable() {
        @Override public void run() {
            if (!active || fading) return;
            beginFadeOut();
        }
    };

    private final Runnable readyFallback = new Runnable() {
        @Override public void run() {
            if (!active) return;
            waitingReady = false;
            if (!fading) beginFadeOut();
        }
    };

    private void beginFadeOut() {
        if (!active || !winAdded || view == null) {
            dismissNow("fade-no-view");
            return;
        }
        fading = true;
        fadeStartMs = SystemClock.uptimeMillis();
        scheduleFrame();
    }

    private final Choreographer.FrameCallback fadeCallback = new Choreographer.FrameCallback() {
        @Override public void doFrame(long frameTimeNanos) {
            animScheduled = false;
            if (!fading || !active) return;
            long elapsed = SystemClock.uptimeMillis() - fadeStartMs;
            float t = FADE_DURATION_MS > 0 ? Math.min(1f, Math.max(0f, elapsed / (float) FADE_DURATION_MS)) : 1f;
            // easeOutQuad
            float eased = 1f - (1f - t) * (1f - t);
            coverAlpha = Math.max(0f, 1f - eased);
            if (view != null) {
                view.setAlpha(coverAlpha);
            }
            if (t >= 1f) {
                dismissNow("fade-done");
            } else {
                scheduleFrame();
            }
        }
    };

    private void scheduleFrame() {
        if (animScheduled) return;
        animScheduled = true;
        Choreographer.getInstance().postFrameCallback(fadeCallback);
    }

    private void stopFrame() {
        if (animScheduled) {
            Choreographer.getInstance().removeFrameCallback(fadeCallback);
            animScheduled = false;
        }
    }

    /** 페이드 중 사용자가 즉시 탭/스와이프하면 막을 바로 걷어 터치가 100% 통과되게 한다. */
    void onUserTouch() {
        if (fading) {
            dismissNow("user-touch");
        }
    }

    void onPause() {
        stopAll("pause");
        detachWindowNow();
    }

    void onWindowFocusChanged(boolean hasFocus) {
        if (!hasFocus) {
            stopAll("focus-lost");
            detachWindowNow();
        }
    }

    void onSafetyCutoff() {
        stopAll("safety");
        detachWindowNow();
    }

    void onTrimMemory(int level) {
        if (active || fading) return;
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW
                && level != ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            detachWindowNow();
            recycleSnap();
        } else if (level == ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            detachWindowNow();
        }
    }

    void release() {
        stopAll("release");
        detachWindowNow();
        recycleSnap();
    }

    private void dismissNow(String why) {
        boolean wasActive = active || fading;
        stopAll(why);
        if (wasActive) {
            host.onDetailFadeFinished();
        }
    }

    private void stopAll(String why) {
        stopFrame();
        ui.removeCallbacks(readyFallback);
        ui.removeCallbacks(startFadeTask);
        active = false;
        waitingReady = false;
        fading = false;
        coverAlpha = 1f;
        hideCover();
    }

    private boolean captureFullScreen(WebView w, String fromPage) {
        int bw = w.getWidth();
        int bh = w.getHeight();
        if (bw <= 64 || bh <= 64) return false;
        long t0 = SystemClock.uptimeMillis();
        try {
            Bitmap cached = !targetIsHome ? host.cachedDeckBitmap(fromPage) : null;
            if (cached != null && !cached.isRecycled() && cached.getWidth() == bw && cached.getHeight() == bh) {
                boolean needMap = "home".equals(fromPage) && host.isMap2dVisible();
                View banner = host.callBanner();
                boolean needBanner = banner != null && banner.getWidth() > 0;
                if (!needMap && !needBanner) {
                    drawBmp = cached;
                    long dt = SystemClock.uptimeMillis() - t0;
                    Log.i(TAG, "detailCover cap ms=" + dt + " size=" + bw + "x" + bh + " toHome=false cached=direct");
                    return true;
                }
                if (snapBmp == null || snapBmp.isRecycled() || snapBmp.getWidth() != bw || snapBmp.getHeight() != bh) {
                    if (snapBmp != null && !snapBmp.isRecycled()) snapBmp.recycle();
                    snapBmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.RGB_565);
                }
                Canvas dst = new Canvas(snapBmp);
                dst.drawBitmap(cached, 0f, 0f, null);
                if (needMap) {
                    FrameLayout slot = host.mapSlotView();
                    if (slot != null && slot.getVisibility() == View.VISIBLE && slot.getWidth() > 0 && slot.getHeight() > 0) {
                        dst.save();
                        dst.translate(host.mapAbsX(), host.mapAbsY());
                        dst.clipRect(0, 0, slot.getWidth(), slot.getHeight());
                        slot.draw(dst);
                        dst.restore();
                    }
                }
                if (needBanner) {
                    dst.save();
                    dst.translate(banner.getLeft(), banner.getTop());
                    banner.draw(dst);
                    dst.restore();
                }
                drawBmp = snapBmp;
                long dt = SystemClock.uptimeMillis() - t0;
                Log.i(TAG, "detailCover cap ms=" + dt + " size=" + bw + "x" + bh + " toHome=false cached=true");
                return true;
            }
            // 1.0.248: 135ms 페이드용 신규 캡처는 웹뷰 CSS 1:1 해상도(2/3 = 1280x480) ARGB_8888 로 직접 그려
            // 소프트웨어 래스터 픽셀 수를 2.25배 줄이고 ARGB_8888→RGB_565 디더 복사 패스(60~90ms)와 초록 색띠를 함께 제거한다.
            int fw = Math.max(64, (bw * 2 + 1) / 3);
            int fh = Math.max(64, (bh * 2 + 1) / 3);
            if (freshBmp == null || freshBmp.isRecycled() || freshBmp.getWidth() != fw || freshBmp.getHeight() != fh) {
                if (freshBmp != null && !freshBmp.isRecycled()) freshBmp.recycle();
                freshBmp = Bitmap.createBitmap(fw, fh, Bitmap.Config.ARGB_8888);
                freshBmp.setHasAlpha(false);
            }
            Canvas c = new Canvas(freshBmp);
            c.drawColor(0xff000000);
            c.save();
            c.scale(fw / (float) bw, fh / (float) bh);
            w.draw(c);
            if (!targetIsHome && host.isMap2dVisible()) {
                FrameLayout slot = host.mapSlotView();
                if (slot != null && slot.getVisibility() == View.VISIBLE && slot.getWidth() > 0 && slot.getHeight() > 0) {
                    c.save();
                    c.translate(host.mapAbsX(), host.mapAbsY());
                    c.clipRect(0, 0, slot.getWidth(), slot.getHeight());
                    slot.draw(c);
                    c.restore();
                }
            }
            View banner = host.callBanner();
            if (banner != null && banner.getWidth() > 0) {   // 막이 배너를 가려 깜빡이지 않게 같은 자리에 함께 찍는다
                c.save();
                c.translate(banner.getLeft(), banner.getTop());
                banner.draw(c);
                c.restore();
            }
            c.restore();
            drawBmp = freshBmp;
            long dt = SystemClock.uptimeMillis() - t0;
            Log.i(TAG, "detailCover cap ms=" + dt + " size=" + fw + "x" + fh + " toHome=" + targetIsHome + " cached=false");
            return true;
        } catch (RuntimeException | OutOfMemoryError e) {
            Log.w(TAG, "detailCover cap failed: " + e);
            drawBmp = null;
            return false;
        }
    }

    private boolean showCover() {
        WebView w = host.webView();
        if (w == null || w.getWidth() <= 64 || w.getHeight() <= 64) return false;
        if (!winAdded) {
            IBinder token = activity.getWindow() != null && activity.getWindow().getDecorView() != null
                    ? activity.getWindow().getDecorView().getWindowToken() : null;
            if (token == null) return false;
            if (view == null) view = new CoverView();
            winParams = new WindowManager.LayoutParams(
                    w.getWidth(), w.getHeight(), 0, 0,
                    WindowManager.LayoutParams.TYPE_APPLICATION_PANEL,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                            | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                    PixelFormat.TRANSLUCENT);
            winParams.gravity = Gravity.TOP | Gravity.LEFT;
            winParams.token = token;
            winParams.windowAnimations = 0;
            winParams.setTitle("K8DetailCover");
            try {
                wm.addView(view, winParams);
                winAdded = true;
            } catch (RuntimeException e) {
                Log.w(TAG, "detailCover addView failed: " + e);
                winAdded = false;
                return false;
            }
        }
        view.setAlpha(1f);
        if (view.getVisibility() != View.VISIBLE) view.setVisibility(View.VISIBLE);
        winVisible = true;
        return true;
    }

    private void hideCover() {
        winVisible = false;
        if (winAdded && view != null) {
            view.setAlpha(1f);
            if (view.getVisibility() != View.INVISIBLE) view.setVisibility(View.INVISIBLE);
        }
        // 상세 전환은 빈도가 낮으므로 완료 직후 창을 분리해 평소 ViewRootImpl 수를 늘리지 않는다.
        detachWindowNow();
    }

    private void detachWindowNow() {
        winVisible = false;
        if (winAdded && view != null) {
            try { wm.removeViewImmediate(view); } catch (RuntimeException ignored) { }
            winAdded = false;
        }
    }

    private void recycleSnap() {
        drawBmp = null;
        if (snapBmp != null && !snapBmp.isRecycled()) snapBmp.recycle();
        snapBmp = null;
        if (freshBmp != null && !freshBmp.isRecycled()) freshBmp.recycle();
        freshBmp = null;
    }

    private final class CoverView extends View {
        private final Paint paint = new Paint();
        private final android.graphics.Rect dstRect = new android.graphics.Rect();

        CoverView() {
            super(activity);
            paint.setDither(false);
        }

        @Override public boolean hasOverlappingRendering() { return false; }

        @Override protected void onDraw(Canvas canvas) {
            Bitmap b = drawBmp;
            if (b != null && !b.isRecycled()) {
                int vw = getWidth(), vh = getHeight();
                if (b.getWidth() == vw && b.getHeight() == vh) {
                    paint.setFilterBitmap(false);
                    canvas.drawBitmap(b, 0f, 0f, paint);
                } else {
                    paint.setFilterBitmap(true);
                    dstRect.set(0, 0, vw, vh);
                    canvas.drawBitmap(b, null, dstRect, paint);
                }
            }
        }
    }
}
