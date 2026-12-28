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
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.WindowManager;
import android.webkit.WebView;
import android.widget.FrameLayout;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 1.0.204 (v2): 순수 Android HWUI 60fps 연속 멀티페이지 덱 스와이프 오버레이.
 * - 전체 덱 페이지([standby, home, apps1, apps2, ...])를 하나의 연속 좌표(scrollX)로 관리해
 *   연속·왕복 스와이프 중에도 WebView showPage() 호출 없이 60fps 로 이어서 밀 수 있다.
 * - 플링이 멈춘 뒤 짧은 유예(110ms) 동안 새 터치가 없을 때만 뒤의 WebView 를 최종 페이지로 1회 교체한다.
 * - 부팅/테마 변경 직후 1회만 모든 덱 페이지를 묶어 선행 캐시하고, 이후 스와이프 직후에는
 *   peek 커버를 다시 올리지 않아 테두리 깜빡임과 연속 스와이프 중 UI 스레드 멈춤을 없앤다.
 */
final class HomeSwipeOverlay {
    private static final String TAG = "K8Perf";
    private static final int MAX_CACHED_PAGES = 6;
    private static final long COMMIT_GRACE_MS = 280L;
    private static final long SNAP_FALLBACK_MS = 650L;
    private static final long PEEK_TIMEOUT_MS = 2600L;
    private static final long TAP_REPLAY_MAX_MS = 650L;
    private static final float SLOP_DP = 7f;
    private static final float COMMIT_RATIO = 0.14f;
    private static final float COMMIT_VELOCITY_PX_S = 180f;

    interface Host {
        WebView webView();
        FrameLayout mapSlotView();
        boolean isMap2dVisible();
        int mapAbsX();
        int mapAbsY();
        boolean isActivityActive();
        boolean isTouching();
        void onNativeSwipeStarted();
        void onNativePagerDot(String page);
        void onNativeSwipeSnap(String nextPage, int seq);
        void onNativeSwipeFinished(String landedPage, boolean committed);
        void onNativePeekRequest(String page, boolean show, int seq);
        void replayDeckTap(float rawX, float rawY);
    }

    private final Activity activity;
    private final WindowManager wm;
    private final Handler ui;
    private final Host host;
    private final float slopPx;

    private final LinkedHashMap<String, Bitmap> cache = new LinkedHashMap<String, Bitmap>(8, 0.75f, true);
    private final List<String> pages = new ArrayList<String>(6);
    private String currentPage = "home";
    private String webCommittedPage = "home";
    private boolean canSwipe;
    private int deckL, deckT, deckW, deckH;
    private int bgColor = 0xff0c121b;

    private SwipeView view;
    private WindowManager.LayoutParams winParams;
    private boolean winAdded;
    private boolean winVisible;

    // Continuous carousel state: scrollX = pageIndex * deckW
    private boolean tracking;
    private boolean dragging;
    private boolean settling;
    private boolean graceWaiting;
    private boolean waitingSnap;
    private boolean grabbedFromActive;
    private boolean tapCandidate;
    private boolean mapBlittedForDown;
    private float downX, downY;
    private float dragStartX, dragStartScrollX;
    private float scrollX;
    private int dragAnchorIdx;
    private int targetIdx;
    private VelocityTracker velocity;
    private int snapSeq;
    private int snapDoneSeq;

    // 1.0.205: 착지 유예·커밋 대기 중 짧은 탭 유실 방지(커밋 완료 뒤 1회 안전 재전달)
    private boolean pendingTapValid;
    private float pendingTapX, pendingTapY;
    private String pendingTapPage = "";
    private long pendingTapAt;

    // Atomic cache swap: 갱신 완료 전까지 기존 비트맵을 유지해 200ms 캐시 공백 제거
    private final java.util.HashSet<String> dirtyPages = new java.util.HashSet<String>();
    private final List<Bitmap> deferredRecycle = new ArrayList<Bitmap>(4);

    // Choreographer settle animation
    private float animFrom, animTo;
    private long animStartMs, animDurationMs;
    private boolean animScheduled;

    // One-shot batch pre-cache (boot / theme change only; never pops up after swipes)
    private int captureGen;
    private boolean peeking;
    private int peekSeq;
    private final List<String> peekQueue = new ArrayList<String>(6);
    private String peekPage = "";
    private Bitmap peekCoverBmp;
    private boolean bootPrewarmDone;
    private boolean currentDirtyDuringPeek;

    HomeSwipeOverlay(Activity activity, Handler ui, Host host) {
        this.activity = activity;
        this.wm = activity.getWindowManager();
        this.ui = ui;
        this.host = host;
        float density = activity.getResources().getDisplayMetrics().density;
        this.slopPx = Math.max(8f, SLOP_DP * density);
    }

    boolean isActive() {
        return dragging || settling || graceWaiting || waitingSnap;
    }

    boolean isPeeking() {
        return peeking;
    }

    void updateDeckState(int l, int t, int w, int h, String page, String pagesCsv, boolean swipeAllowed, int bg) {
        boolean wasCanSwipe = canSwipe;
        boolean nextCanSwipe = swipeAllowed && w > 64 && h > 64;
        if (!nextCanSwipe) {
            canSwipe = false;
            cancelScheduledCapture();
            if (peeking) abortPeek("not-deck");
            if (isActive()) cancelAll("not-deck");
            return;
        }
        boolean geomChanged = (l != deckL || t != deckT || w != deckW || h != deckH);
        deckL = l;
        deckT = t;
        deckW = w;
        deckH = h;
        bgColor = bg | 0xff000000;
        canSwipe = true;
        if (page != null && !page.isEmpty()) {
            webCommittedPage = page;
            if (!isActive()) currentPage = page;
        }
        pages.clear();
        if (pagesCsv != null && !pagesCsv.isEmpty()) {
            String[] parts = pagesCsv.split(",");
            for (String p : parts) {
                String trimmed = p.trim();
                if (!trimmed.isEmpty()) pages.add(trimmed);
            }
        }
        if (geomChanged) {
            if (isActive()) cancelAll("geom-changed");
            if (peeking) abortPeek("geom-changed");
            clearCache();
            bootPrewarmDone = false;
            updateWindowBounds();
        }
        if (!isActive() && !peeking) {
            long delay = !wasCanSwipe ? 680L : 220L;
            if (!cache.containsKey(currentPage)) {
                scheduleCapture(currentPage, delay, !bootPrewarmDone);
            } else if (!bootPrewarmDone) {
                scheduleBootPrewarm(650L);
            }
        }
    }

    void invalidateCache(String scope) {
        captureGen++;
        if ("all".equals(scope) || scope == null || scope.isEmpty()) {
            if (peeking) abortPeek("invalidate-all");
            clearCache();
            bootPrewarmDone = false;
            if (canSwipe && !isActive() && host.isActivityActive()) {
                scheduleCapture(currentPage, 260L, true);
            }
            return;
        }
        if ("apps".equals(scope)) {
            if (peeking) abortPeek("invalidate-apps");
            Iterator<Map.Entry<String, Bitmap>> it = cache.entrySet().iterator();
            while (it.hasNext()) {
                Map.Entry<String, Bitmap> e = it.next();
                if (e.getKey().startsWith("apps")) {
                    safeRecycle(e.getValue());
                    it.remove();
                }
            }
            bootPrewarmDone = false;
            if (canSwipe && !isActive() && host.isActivityActive()) {
                scheduleCapture(currentPage, 260L, true);
            }
            return;
        }
        // 단일 페이지 무효화(예: 홈 미디어/지도 갱신, apps 계절 이미지 완료):
        // 기존 캐시 비트맵을 즉시 지우지 않고 dirty 표시 후 새 비트맵 완성 시 원자적으로 교체해 공백을 없앤다.
        if (peeking) {
            if (scope.equals(currentPage)) {
                currentDirtyDuringPeek = true;
            } else if (!scope.equals(peekPage)) {
                dirtyPages.add(scope);
                if (pages.contains(scope) && !peekQueue.contains(scope)) {
                    peekQueue.add(scope);
                }
            }
            return;
        }
        dirtyPages.add(scope);
        if (canSwipe && !isActive() && host.isActivityActive() && scope.equals(currentPage)) {
            scheduleCapture(currentPage, 200L, !bootPrewarmDone);
        }
    }

    void onResume() {
        if (canSwipe && !isActive() && !peeking && !cache.containsKey(currentPage)) {
            scheduleCapture(currentPage, 750L, !bootPrewarmDone);
        }
    }

    void onPause() {
        cancelScheduledCapture();
        if (peeking) abortPeek("pause");
        cancelAll("pause");
        detachWindowNow();
    }

    void onWindowFocusChanged(boolean hasFocus) {
        if (!hasFocus) {
            cancelScheduledCapture();
            if (peeking) abortPeek("focus-lost");
            cancelAll("focus-lost");
            detachWindowNow();
        }
    }

    void onSafetyCutoff() {
        cancelScheduledCapture();
        if (peeking) abortPeek("safety");
        cancelAll("safety");
        detachWindowNow();
    }

    void onTrimMemory(int level) {
        if (isActive()) return;
        if (peeking) abortPeek("trim");
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW
                && level != ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            clearCache();
            bootPrewarmDone = false;
            detachWindowNow();
            return;
        }
        if (level == ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            detachWindowNow();
        }
    }

    void release() {
        cancelScheduledCapture();
        if (peeking) abortPeek("release");
        cancelAll("release");
        detachWindowNow();
        clearCache();
    }

    /**
     * HomeActivity.dispatchTouchEvent 에서 호출.
     * true 반환 시 이 터치는 네이티브 60fps 연속 캐러셀이 소비한다.
     */
    boolean onTouchEvent(MotionEvent ev) {
        int action = ev.getActionMasked();
        if (peeking) {
            if (action == MotionEvent.ACTION_DOWN) {
                abortPeek("touch");
            } else {
                return false;
            }
        }

        if (action == MotionEvent.ACTION_DOWN) {
            cancelScheduledCapture();
            clearPendingTap();
            mapBlittedForDown = false;
            if (!canSwipe || deckW <= 64 || deckH <= 64 || pages.size() < 2 || !host.isActivityActive()) {
                if (isActive()) commitNowAndDismiss();
                tracking = false;
                return false;
            }
            float x = ev.getRawX();
            float y = ev.getRawY();
            if (x < deckL || x > deckL + deckW || y < deckT || y > deckT + deckH) {
                if (isActive()) commitNowAndDismiss();
                tracking = false;
                return false;
            }

            if (settling || graceWaiting || waitingSnap) {
                // 연속 스와이프! 현재 scrollX 위치에서 그대로 이어 잡는다(점프 0, WebView 간섭 0).
                // 이미 멈춘 상태(graceWaiting/waitingSnap)에서의 정지 탭은 커밋 완료 후 1회 재전달 후보로 기록한다.
                boolean wasStopped = !settling;
                stopAnimation();
                ui.removeCallbacks(commitGraceTask);
                ui.removeCallbacks(snapFallback);
                settling = false;
                graceWaiting = false;
                waitingSnap = false;
                grabbedFromActive = true;
                tapCandidate = wasStopped;
                tracking = true;
                dragging = false;
                downX = x;
                downY = y;
                dragStartX = x;
                dragStartScrollX = scrollX;
                dragAnchorIdx = clampIdx(Math.round(scrollX / (float) deckW));
                resetVelocity();
                addVelocitySample(ev);
                return true;
            }

            Bitmap curBmp = getValidBitmap(currentPage);
            if (curBmp == null) {
                tracking = false;
                return false;
            }
            // 첫 ACTION_MOVE 지연을 없애기 위해 ACTION_DOWN 단계에서 라이브 2D 지도를 미리 합성한다.
            if ("home".equals(currentPage)) {
                blitLiveMap2dInto(curBmp);
                mapBlittedForDown = true;
            }
            grabbedFromActive = false;
            tapCandidate = false;
            tracking = true;
            dragging = false;
            downX = x;
            downY = y;
            resetVelocity();
            addVelocitySample(ev);
            return false;
        }

        if (!tracking) return false;

        if (action == MotionEvent.ACTION_POINTER_DOWN) {
            if (dragging || grabbedFromActive) {
                finishDrag(ev, true);
                return true;
            }
            tracking = false;
            recycleVelocity();
            return false;
        }

        if (action == MotionEvent.ACTION_MOVE) {
            addVelocitySample(ev);
            float x = ev.getRawX();
            float y = ev.getRawY();
            float dx = x - downX;
            float dy = y - downY;
            float absX = Math.abs(dx);
            float absY = Math.abs(dy);

            if (!dragging) {
                if (!grabbedFromActive && absY > slopPx * 1.4f && absY > absX) {
                    tracking = false;
                    recycleVelocity();
                    return false;
                }
                if (absX > slopPx && (grabbedFromActive || absX > 1.15f * absY)) {
                    if (grabbedFromActive) {
                        dragging = true;
                        dragStartX = x;
                        dragStartScrollX = scrollX;
                        scrollX = clampScrollX(dragStartScrollX - (x - dragStartX));
                        if (view != null) view.invalidate();
                        return true;
                    }
                    int curIdx = pages.indexOf(currentPage);
                    int dir = dx < 0f ? 1 : -1;
                    int nextIdx = curIdx + dir;
                    if (curIdx < 0 || nextIdx < 0 || nextIdx >= pages.size()) {
                        tracking = false;
                        recycleVelocity();
                        return false;
                    }
                    Bitmap cBmp = getValidBitmap(pages.get(curIdx));
                    Bitmap nBmp = getValidBitmap(pages.get(nextIdx));
                    if (cBmp == null || nBmp == null) {
                        tracking = false;
                        recycleVelocity();
                        return false;
                    }
                    if ("home".equals(currentPage) && !mapBlittedForDown) {
                        blitLiveMap2dInto(cBmp);
                    }
                    dragAnchorIdx = curIdx;
                    dragStartScrollX = curIdx * (float) deckW;
                    dragStartX = downX + (dx > 0f ? slopPx : -slopPx);
                    scrollX = clampScrollX(dragStartScrollX - (x - dragStartX));
                    dragging = true;
                    host.onNativeSwipeStarted();
                    showOverlay();
                    if (view != null) view.invalidate();
                    return true;
                }
                return grabbedFromActive;
            }

            scrollX = clampScrollX(dragStartScrollX - (x - dragStartX));
            if (view != null) view.invalidate();
            return true;
        }

        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            boolean wasDragging = dragging;
            boolean wasGrabbed = grabbedFromActive;
            boolean wasTapCand = tapCandidate;
            grabbedFromActive = false;
            tapCandidate = false;
            if (wasDragging) {
                addVelocitySample(ev);
                finishDrag(ev, action == MotionEvent.ACTION_CANCEL);
                return true;
            }
            if (wasGrabbed) {
                tracking = false;
                recycleVelocity();
                float x = ev.getRawX();
                float y = ev.getRawY();
                float snappedX = clampIdx(Math.round(scrollX / (float) deckW)) * (float) deckW;
                if (Math.abs(scrollX - snappedX) < 2f) {
                    scrollX = snappedX;
                    currentPage = pages.get(clampIdx(Math.round(scrollX / (float) deckW)));
                    if (action == MotionEvent.ACTION_UP && wasTapCand
                            && Math.abs(x - downX) < slopPx && Math.abs(y - downY) < slopPx) {
                        pendingTapValid = true;
                        pendingTapX = x;
                        pendingTapY = y;
                        pendingTapPage = currentPage;
                        pendingTapAt = SystemClock.uptimeMillis();
                    }
                    commitNowAndDismiss();
                } else {
                    finishDrag(ev, action == MotionEvent.ACTION_CANCEL);
                }
                return true;
            }
            tracking = false;
            recycleVelocity();
            return false;
        }
        return grabbedFromActive;
    }

    private int clampIdx(int idx) {
        if (pages.isEmpty()) return 0;
        return Math.max(0, Math.min(pages.size() - 1, idx));
    }

    private float clampScrollX(float sx) {
        if (pages.isEmpty() || deckW <= 0) return 0f;
        int minIdx = dragAnchorIdx;
        int maxIdx = dragAnchorIdx;
        while (minIdx > 0 && getValidBitmap(pages.get(minIdx - 1)) != null) minIdx--;
        while (maxIdx < pages.size() - 1 && getValidBitmap(pages.get(maxIdx + 1)) != null) maxIdx++;
        float lo = minIdx * (float) deckW;
        float hi = maxIdx * (float) deckW;
        return Math.max(lo, Math.min(hi, sx));
    }

    private void finishDrag(MotionEvent ev, boolean cancelled) {
        dragging = false;
        tracking = false;
        float vx = 0f;
        if (velocity != null) {
            velocity.computeCurrentVelocity(1000, 14000f);
            vx = velocity.getXVelocity();
            recycleVelocity();
        }

        int baseIdx = clampIdx(Math.round(scrollX / (float) deckW));
        float deltaFromAnchor = scrollX - dragAnchorIdx * (float) deckW; // >0 = moving right in page list
        int destIdx = baseIdx;
        if (!cancelled) {
            if (Math.abs(vx) >= COMMIT_VELOCITY_PX_S) {
                // 플릭 방향 우선: 현재 위치에서 가장 가까운 다음 페이지로 자연스럽게 넘김
                if (vx < 0f) {
                    destIdx = clampIdx((int) Math.floor(scrollX / (float) deckW) + 1);
                } else {
                    destIdx = clampIdx((int) Math.ceil(scrollX / (float) deckW) - 1);
                }
            } else if (Math.abs(deltaFromAnchor) >= deckW * COMMIT_RATIO) {
                destIdx = clampIdx(dragAnchorIdx + (deltaFromAnchor > 0f ? 1 : -1));
            }
        }
        // 목적 페이지 비트맵이 캐시되어 있는지 확인(없으면 가장 가까운 캐시 페이지로)
        if (destIdx >= 0 && destIdx < pages.size() && getValidBitmap(pages.get(destIdx)) == null) {
            destIdx = dragAnchorIdx;
        }
        targetIdx = clampIdx(destIdx);
        String destPage = pages.get(targetIdx);
        currentPage = destPage;

        float endX = targetIdx * (float) deckW;
        float remaining = Math.abs(endX - scrollX);
        float remRatio = deckW > 0 ? Math.min(1f, remaining / (float) deckW) : 1f;
        float speedPxMs = Math.abs(vx) / 1000f;
        int baseMs = 225 + Math.round(remRatio * 80f) - Math.round(Math.min(2.2f, speedPxMs) * 24f);
        long ms = Math.max(185, Math.min(300, baseMs));

        if (remaining < 1f) {
            scrollX = endX;
            if (view != null) view.invalidate();
            onSettleAnimEnd();
            return;
        }

        settling = true;
        animFrom = scrollX;
        animTo = endX;
        animStartMs = SystemClock.uptimeMillis();
        animDurationMs = ms;
        scheduleAnimFrame();
    }

    private void onSettleAnimEnd() {
        settling = false;
        if (currentPage.equals(webCommittedPage)) {
            // 원래 페이지로 되돌아옴: WebView 호출 없이 바로 오버레이 종료
            finishOverlayAndNotify(false);
            return;
        }
        // 연속 스와이프를 위해 110ms 유예: 그 안에 다시 밀면 WebView showPage 를 건너뛰고 60fps 로 이어간다.
        graceWaiting = true;
        ui.removeCallbacks(commitGraceTask);
        ui.postDelayed(commitGraceTask, COMMIT_GRACE_MS);
    }

    private final Runnable commitGraceTask = new Runnable() {
        @Override public void run() {
            if (!graceWaiting) return;
            graceWaiting = false;
            commitWebToCurrentPage();
        }
    };

    private void commitWebToCurrentPage() {
        if (currentPage.equals(webCommittedPage)) {
            finishOverlayAndNotify(false);
            return;
        }
        waitingSnap = true;
        snapSeq++;
        host.onNativeSwipeSnap(currentPage, snapSeq);
        ui.removeCallbacks(snapFallback);
        ui.postDelayed(snapFallback, SNAP_FALLBACK_MS);
    }

    private void commitNowAndDismiss() {
        stopAnimation();
        ui.removeCallbacks(commitGraceTask);
        settling = false;
        graceWaiting = false;
        dragging = false;
        tracking = false;
        grabbedFromActive = false;
        if (!currentPage.equals(webCommittedPage)) {
            commitWebToCurrentPage();
        } else {
            finishOverlayAndNotify(false);
        }
    }

    void onDeckPageSnapped(final int seq) {
        if (seq > snapDoneSeq) snapDoneSeq = seq;
        if (waitingSnap && snapDoneSeq >= snapSeq && !dragging && !settling && !graceWaiting) {
            ui.removeCallbacks(snapFallback);
            ui.post(new Runnable() {
                @Override public void run() {
                    if (waitingSnap && snapDoneSeq >= snapSeq && !dragging && !settling && !graceWaiting) {
                        finishWaitingSnapNow();
                    }
                }
            });
        }
    }

    private final Runnable snapFallback = new Runnable() {
        @Override public void run() {
            if (waitingSnap && !dragging && !settling && !graceWaiting) finishWaitingSnapNow();
        }
    };

    private void finishWaitingSnapNow() {
        waitingSnap = false;
        ui.removeCallbacks(snapFallback);
        webCommittedPage = currentPage;
        finishOverlayAndNotify(true);
    }

    private void finishOverlayAndNotify(boolean committed) {
        String landed = currentPage;
        hideOverlayKeepWarm();
        flushDeferredRecycles();
        boolean replay = pendingTapValid
                && pendingTapPage.equals(landed)
                && host.isActivityActive()
                && (SystemClock.uptimeMillis() - pendingTapAt) <= TAP_REPLAY_MAX_MS;
        float rx = pendingTapX;
        float ry = pendingTapY;
        clearPendingTap();
        host.onNativeSwipeFinished(landed, committed);
        if (replay) {
            host.replayDeckTap(rx, ry);
            return;
        }
        // 스와이프 뒤에는 peek 커버를 올리지 않는다(테두리 깜빡임·연속 스와이프 간섭 방지).
        // 미캐시 또는 dirty 페이지에 착지한 경우에만 오버레이 없이 조용히 현재 페이지를 오프스크린 재캡처한다.
        if (canSwipe && (!cache.containsKey(landed) || dirtyPages.contains(landed))) {
            scheduleCapture(landed, 350L, false);
        }
    }

    private void clearPendingTap() {
        pendingTapValid = false;
        pendingTapPage = "";
    }

    private final Choreographer.FrameCallback animCallback = new Choreographer.FrameCallback() {
        @Override public void doFrame(long frameTimeNanos) {
            animScheduled = false;
            if (!settling) return;
            long elapsed = SystemClock.uptimeMillis() - animStartMs;
            float t = animDurationMs > 0 ? Math.min(1f, Math.max(0f, elapsed / (float) animDurationMs)) : 1f;
            float eased = easeOutDeck(t);
            scrollX = animFrom + (animTo - animFrom) * eased;
            if (view != null) view.invalidate();
            if (t >= 1f) {
                onSettleAnimEnd();
            } else {
                scheduleAnimFrame();
            }
        }
    };

    /** cubic-bezier(0.22, 0.61, 0.36, 1.0) 정확 평가(4회 뉴턴 보간, 할당 0). */
    private static float easeOutDeck(float x) {
        if (x <= 0f) return 0f;
        if (x >= 1f) return 1f;
        float t = x;
        for (int i = 0; i < 4; i++) {
            float u = 1f - t;
            float bx = 3f * u * u * t * 0.22f + 3f * u * t * t * 0.36f + t * t * t;
            float dbx = 3f * u * u * 0.22f + 6f * u * t * (0.36f - 0.22f) + 3f * t * t * (1f - 0.36f);
            if (Math.abs(dbx) < 1e-5f) break;
            t -= (bx - x) / dbx;
            if (t < 0f) t = 0f;
            else if (t > 1f) t = 1f;
        }
        float u = 1f - t;
        return 3f * u * u * t * 0.61f + 3f * u * t * t * 1.0f + t * t * t;
    }

    private void scheduleAnimFrame() {
        if (animScheduled) return;
        animScheduled = true;
        Choreographer.getInstance().postFrameCallback(animCallback);
    }

    private void stopAnimation() {
        if (animScheduled) {
            Choreographer.getInstance().removeFrameCallback(animCallback);
            animScheduled = false;
        }
    }

    private void cancelAll(String reason) {
        stopAnimation();
        ui.removeCallbacks(commitGraceTask);
        ui.removeCallbacks(snapFallback);
        clearPendingTap();
        boolean wasActive = isActive();
        tracking = false;
        dragging = false;
        settling = false;
        graceWaiting = false;
        waitingSnap = false;
        grabbedFromActive = false;
        tapCandidate = false;
        recycleVelocity();
        if (winVisible) hideOverlayKeepWarm();
        flushDeferredRecycles();
        if (wasActive) {
            if (!currentPage.equals(webCommittedPage)) {
                host.onNativeSwipeSnap(currentPage, ++snapSeq);
                webCommittedPage = currentPage;
            }
            host.onNativeSwipeFinished(currentPage, false);
        }
    }

    // ---- Offscreen capture & one-shot boot/theme batch pre-cache ----

    private String pendingCapturePage = "";
    private int pendingCaptureGen;
    private boolean pendingStartBootPrewarm;

    private final Runnable captureTask = new Runnable() {
        @Override public void run() {
            if (pendingCaptureGen != captureGen) return;
            if (!canSwipe || isActive() || peeking || !host.isActivityActive() || host.isTouching()) return;
            if (!pendingCapturePage.equals(currentPage)) return;
            if (capturePageNow(currentPage) && pendingStartBootPrewarm && !bootPrewarmDone) {
                scheduleBootPrewarm(650L);
            }
        }
    };

    private void scheduleCapture(String page, long delayMs, boolean thenPrewarm) {
        ui.removeCallbacks(captureTask);
        pendingCapturePage = page == null ? "" : page;
        pendingCaptureGen = captureGen;
        pendingStartBootPrewarm = thenPrewarm;
        ui.postDelayed(captureTask, delayMs);
    }

    private void cancelScheduledCapture() {
        ui.removeCallbacks(captureTask);
        ui.removeCallbacks(bootPrewarmTask);
    }

    private boolean capturePageNow(String page) {
        WebView w = host.webView();
        if (w == null || deckW <= 64 || deckH <= 64 || w.getWidth() <= 0 || w.getHeight() <= 0) return false;
        long t0 = SystemClock.uptimeMillis();
        // 원자적 교체: 기존 캐시 비트맵이 있으면 새 비트맵에 그려 넣은 뒤 한 번에 교체해 공백·tear 방지
        Bitmap prev = cache.get(page);
        Bitmap bmp = allocateFreshBitmap();
        if (bmp == null) return false;
        try {
            Canvas c = new Canvas(bmp);
            c.drawColor(bgColor);
            c.save();
            c.translate(-deckL, -deckT);
            w.draw(c);
            c.restore();
            if ("home".equals(page)) {
                blitLiveMap2dInto(bmp);
            }
            cache.put(page, bmp);
            dirtyPages.remove(page);
            if (prev != null && prev != bmp) {
                if (isActive() || peeking) deferredRecycle.add(prev);
                else safeRecycle(prev);
            }
            evictIfNeeded(page);
            long dt = SystemClock.uptimeMillis() - t0;
            Log.i(TAG, "deckCache cap page=" + page + " ms=" + dt + " size=" + deckW + "x" + deckH);
            return true;
        } catch (RuntimeException | OutOfMemoryError e) {
            safeRecycle(bmp);
            Log.w(TAG, "capture failed page=" + page + ": " + e);
            return false;
        }
    }

    private void blitLiveMap2dInto(Bitmap homeBmp) {
        if (homeBmp == null || homeBmp.isRecycled() || !host.isMap2dVisible()) return;
        FrameLayout slot = host.mapSlotView();
        if (slot == null || slot.getVisibility() != View.VISIBLE || slot.getWidth() <= 0 || slot.getHeight() <= 0) return;
        int rx = host.mapAbsX() - deckL;
        int ry = host.mapAbsY() - deckT;
        Canvas c = new Canvas(homeBmp);
        c.save();
        c.translate(rx, ry);
        c.clipRect(0, 0, slot.getWidth(), slot.getHeight());
        slot.draw(c);
        c.restore();
    }

    private void scheduleBootPrewarm(long delayMs) {
        if (bootPrewarmDone || !canSwipe || isActive() || peeking) return;
        ui.removeCallbacks(bootPrewarmTask);
        ui.postDelayed(bootPrewarmTask, delayMs);
    }

    private final Runnable bootPrewarmTask = new Runnable() {
        @Override public void run() {
            if (bootPrewarmDone || !canSwipe || isActive() || peeking || !host.isActivityActive() || host.isTouching()) return;
            Bitmap cover = getValidBitmap(currentPage);
            if (cover == null) {
                if (!capturePageNow(currentPage)) return;
                cover = getValidBitmap(currentPage);
            }
            peekQueue.clear();
            // 현재 페이지 양옆부터 우선순위로 1회 일괄 수집
            int curIdx = pages.indexOf(currentPage);
            for (int dist = 1; dist < pages.size(); dist++) {
                if (curIdx + dist < pages.size()) {
                    String p = pages.get(curIdx + dist);
                    if (getValidBitmap(p) == null && peekQueue.size() < MAX_CACHED_PAGES - 1) peekQueue.add(p);
                }
                if (curIdx - dist >= 0) {
                    String p = pages.get(curIdx - dist);
                    if (getValidBitmap(p) == null && peekQueue.size() < MAX_CACHED_PAGES - 1) peekQueue.add(p);
                }
            }
            if (peekQueue.isEmpty() || cover == null) {
                bootPrewarmDone = true;
                return;
            }
            if ("home".equals(currentPage)) blitLiveMap2dInto(cover);
            peeking = true;
            peekCoverBmp = cover;
            showOverlay();
            if (view != null) view.invalidate();
            startNextQueuedPeek();
        }
    };

    private void startNextQueuedPeek() {
        if (!peeking) return;
        if (peekQueue.isEmpty()) {
            bootPrewarmDone = true;
            host.onNativePeekRequest("", false, peekSeq);
            return;
        }
        peekPage = peekQueue.remove(0);
        peekSeq++;
        ui.removeCallbacks(peekTimeout);
        ui.postDelayed(peekTimeout, PEEK_TIMEOUT_MS);
        host.onNativePeekRequest(peekPage, true, peekSeq);
    }

    void onDeckPeekReady(final String page, final int seq) {
        if (!peeking || seq != peekSeq || page == null || !page.equals(peekPage)) return;
        capturePageNow(page);
        if (!peekQueue.isEmpty()) {
            startNextQueuedPeek();
        } else {
            bootPrewarmDone = true;
            host.onNativePeekRequest(page, false, peekSeq);
        }
    }

    void onDeckPeekRestored(final int seq) {
        if (!peeking || seq != peekSeq) return;
        ui.removeCallbacks(peekTimeout);
        peeking = false;
        peekPage = "";
        peekCoverBmp = null;
        peekQueue.clear();
        hideOverlayKeepWarm();
        Log.i(TAG, "deckCache prewarmDone cached=" + cache.size());
        if (currentDirtyDuringPeek) {
            currentDirtyDuringPeek = false;
            if (canSwipe && !isActive() && host.isActivityActive()) {
                scheduleCapture(currentPage, 180L, false);
            }
        }
    }

    private final Runnable peekTimeout = new Runnable() {
        @Override public void run() {
            if (peeking) abortPeek("timeout");
        }
    };

    private void abortPeek(String why) {
        if (!peeking) return;
        ui.removeCallbacks(peekTimeout);
        String pg = peekPage;
        int seq = peekSeq;
        peeking = false;
        peekPage = "";
        peekCoverBmp = null;
        peekQueue.clear();
        currentDirtyDuringPeek = false;
        Log.i(TAG, "deckCache abortPeek why=" + why + " page=" + pg);
        host.onNativePeekRequest(pg, false, seq);
        hideOverlayKeepWarm();
        if (!bootPrewarmDone && canSwipe && host.isActivityActive()
                && ("touch".equals(why) || "timeout".equals(why))) {
            scheduleBootPrewarm(1400L);
        }
    }

    // ---- Window management ----

    private boolean ensureWindow() {
        if (winAdded) {
            updateWindowBounds();
            return true;
        }
        if (deckW <= 64 || deckH <= 64) return false;
        IBinder token = activity.getWindow() != null && activity.getWindow().getDecorView() != null
                ? activity.getWindow().getDecorView().getWindowToken() : null;
        if (token == null) return false;
        if (view == null) view = new SwipeView();
        winParams = new WindowManager.LayoutParams(
                deckW, deckH, deckL, deckT,
                WindowManager.LayoutParams.TYPE_APPLICATION_PANEL,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.RGB_565);
        winParams.gravity = Gravity.TOP | Gravity.LEFT;
        winParams.token = token;
        winParams.windowAnimations = 0;
        winParams.setTitle("K8HomeSwipe");
        try {
            wm.addView(view, winParams);
            winAdded = true;
            winVisible = true;
            return true;
        } catch (RuntimeException e) {
            Log.w(TAG, "addView failed: " + e);
            winAdded = false;
            winVisible = false;
            return false;
        }
    }

    private void updateWindowBounds() {
        if (!winAdded || view == null || winParams == null || deckW <= 64 || deckH <= 64) return;
        if (winParams.x == deckL && winParams.y == deckT && winParams.width == deckW && winParams.height == deckH) return;
        winParams.x = deckL;
        winParams.y = deckT;
        winParams.width = deckW;
        winParams.height = deckH;
        try {
            wm.updateViewLayout(view, winParams);
        } catch (RuntimeException ignored) { }
    }

    private void showOverlay() {
        if (!ensureWindow()) return;
        if (view.getVisibility() != View.VISIBLE) {
            view.setVisibility(View.VISIBLE);
        }
        winVisible = true;
    }

    private void hideOverlayKeepWarm() {
        winVisible = false;
        if (winAdded && view != null && view.getVisibility() != View.INVISIBLE) {
            view.setVisibility(View.INVISIBLE);
        }
    }

    private void detachWindowNow() {
        winVisible = false;
        if (winAdded && view != null) {
            try { wm.removeViewImmediate(view); } catch (RuntimeException ignored) { }
            winAdded = false;
        }
    }

    // ---- Bitmap pool helpers ----

    private Bitmap getValidBitmap(String page) {
        if (page == null) return null;
        Bitmap b = cache.get(page);
        if (b != null && !b.isRecycled() && b.getWidth() == deckW && b.getHeight() == deckH) return b;
        if (b != null) {
            cache.remove(page);
            safeRecycle(b);
        }
        return null;
    }

    private Bitmap allocateFreshBitmap() {
        try {
            return Bitmap.createBitmap(deckW, deckH, Bitmap.Config.RGB_565);
        } catch (OutOfMemoryError oom) {
            clearCache();
            try {
                return Bitmap.createBitmap(deckW, deckH, Bitmap.Config.RGB_565);
            } catch (OutOfMemoryError oom2) {
                return null;
            }
        }
    }

    private void flushDeferredRecycles() {
        if (deferredRecycle.isEmpty()) return;
        for (int i = 0; i < deferredRecycle.size(); i++) {
            safeRecycle(deferredRecycle.get(i));
        }
        deferredRecycle.clear();
    }

    private void evictIfNeeded(String keepPage) {
        while (cache.size() > MAX_CACHED_PAGES) {
            String victim = null;
            for (String k : cache.keySet()) {
                if (!k.equals(keepPage) && !k.equals(currentPage)) { victim = k; break; }
            }
            if (victim == null) break;
            safeRecycle(cache.remove(victim));
        }
    }

    private void clearCache() {
        for (Bitmap b : cache.values()) safeRecycle(b);
        cache.clear();
        dirtyPages.clear();
        flushDeferredRecycles();
    }

    private static void safeRecycle(Bitmap b) {
        if (b != null && !b.isRecycled()) b.recycle();
    }

    private void resetVelocity() {
        if (velocity == null) velocity = VelocityTracker.obtain();
        else velocity.clear();
    }

    private void addVelocitySample(MotionEvent ev) {
        if (velocity == null) return;
        MotionEvent copy = MotionEvent.obtain(ev);
        copy.setLocation(ev.getRawX(), ev.getRawY());
        try { velocity.addMovement(copy); } finally { copy.recycle(); }
    }

    private void recycleVelocity() {
        if (velocity != null) {
            velocity.recycle();
            velocity = null;
        }
    }

    private final class SwipeView extends View {
        private final Paint paint = new Paint();

        SwipeView() {
            super(activity);
            paint.setFilterBitmap(false);
            paint.setDither(false);
        }

        @Override protected void onDraw(Canvas canvas) {
            if (peeking) {
                if (peekCoverBmp != null && !peekCoverBmp.isRecycled()) {
                    canvas.drawBitmap(peekCoverBmp, 0f, 0f, paint);
                } else {
                    canvas.drawColor(bgColor);
                }
                return;
            }
            canvas.drawColor(bgColor);
            if (deckW <= 0 || pages.isEmpty()) return;
            float sx = Math.round(scrollX);
            int first = Math.max(0, (int) Math.floor(sx / (float) deckW));
            int last = Math.min(pages.size() - 1, (int) Math.ceil(sx / (float) deckW));
            for (int i = first; i <= last; i++) {
                Bitmap b = getValidBitmap(pages.get(i));
                if (b != null) {
                    float left = i * (float) deckW - sx;
                    canvas.drawBitmap(b, left, 0f, paint);
                }
            }
        }
    }
}
