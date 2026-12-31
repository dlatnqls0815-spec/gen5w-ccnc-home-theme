package io.github.k8home;

import android.app.Activity;
import android.content.ComponentCallbacks2;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.os.Handler;
import android.os.IBinder;
import android.os.SystemClock;
import android.util.Log;
import android.view.Choreographer;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewTreeObserver;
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
    private static final int MAX_CACHED_PAGES = 7;   // 대기 화면은 글자 있는·없는 두 장
    /** 손을 떼거나 점·버튼을 눌렀을 때 남은 거리를 가는 시간. 거리·속도와 상관없이 늘 같다(순정 ccNC 홈과 같은 0.4초). */
    private static final long SETTLE_MS = 400L;
    private static final long COMMIT_GRACE_MS = 160L;    // 멈춘 뒤 이어 밀기를 기다리는 시간. SETTLE_MS 와 더해 웹 확정까지 예전과 같다
    /** 이만큼 남았으면 다 온 것으로 본다: 끝의 느린 구간에서 누른 것이 버려지지 않게. */
    private static final float ARRIVED_PX = 12f;
    private static final long SNAP_FALLBACK_MS = 4000L;   // 웹이 답하지 않을 때만. 0.65초는 켠 직후·바쁠 때 정상 답보다 빨라 떠난 쪽이 비쳤다
    private static final long PEEK_TIMEOUT_MS = 3200L;
    private static final String STANDBY = "standby";
    /** 대기 화면에서 시계·곡명만 숨긴 그림. 들어올 때 쓰므로 옛 시각이 보였다 바뀌지 않는다. */
    private static final String STANDBY_CLEAN = "standby#clean";
    private static final long PREWARM_AFTER_MS = 250L;   // 지금 쪽을 찍은 뒤 옆 쪽을 찍기까지. 0.65초는 켜자마자 넘기면 끝내 시작하지 못했다
    private static final long WEB_SLIDE_MS = 700L;
    private static final long BLEND_MS = 170L;
    private static final long HOME_REFRESH_IDLE_MS = 1500L;
    private static final long HOME_REFRESH_GAP_MS = 15000L;
    /** 곡·표지처럼 내용이 바뀐 때의 대기·간격(분만 바뀐 때보다 짧게: 옛 곡이 보이다 바뀌지 않게). */
    private static final long HOME_CONTENT_IDLE_MS = 1000L;
    private static final long HOME_CONTENT_GAP_MS = 2500L;
    private static final long TAP_REPLAY_MAX_MS = 1600L;
    private static final float SLOP_DP = 7f;
    private static final float COMMIT_RATIO = 0.14f;
    private static final float COMMIT_VELOCITY_PX_S = 180f;

    interface Host {
        WebView webView();
        FrameLayout mapSlotView();
        /** 홈 화면 창 안의 통화 배너(안 떠 있으면 null). */
        View callBanner();
        boolean isMap2dVisible();
        /** 홈이 안 보이는 동안 지금 지도를 홈 화면 자리에 그린다. capture(새로 찍는 중)면 바탕이 모자라도 그리고 새 바탕을 부탁한다. */
        boolean drawIdleMap(Canvas canvas, boolean capture);
        int mapAbsX();
        int mapAbsY();
        boolean isActivityActive();
        /** 웹이 다 떠서 쪽 바꾸기 부탁을 받을 수 있는지. 그 전의 부탁은 버려진다. */
        boolean isPageReady();
        boolean isTouching();
        void onNativeSwipeStarted();
        void onNativePagerDot(String page);
        void onNativeSwipeSnap(String nextPage, int seq);
        /** 웹에 맡긴 넘김이 되돌아갔으면 to 로 넘긴다. */
        void onEnsureDeckPage(String from, String to);
        void onNativeSwipeFinished(String landedPage, boolean committed);
        void onNativePeekRequest(String page, boolean show, int seq);
        void replayDeckTap(float rawX, float rawY);
        /** 켜질 때 덮은 뼈대 뒤가 아직 준비 중이면 true(기다렸다 찍는다). urgent = 이미 손을 댔다. */
        boolean bootCoverBusy(boolean urgent);
        /** 뼈대만 보이고 웹은 아직 손짓을 못 받는 때. */
        boolean bootCovering();
        /** 지금 홈을 찍어 덮는 창에 올렸다: 뼈대를 걷어도 된다(걷히는 동안 옆 쪽 준비를 이어 간다). */
        void bootCaptured();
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
    // 1.0.211: 대기 화면이 낀 넘김·미리 찍기는 화면 전체를 덮는 창에서 그린다(사진이 덱 밖 테두리까지 깔리므로).
    private CoverView cover;
    private boolean coverAdded;
    private boolean coverVisible;
    private int capW, capH;
    private Bitmap scratch;
    private Bitmap spare;
    private final Paint ditherPaint = new Paint(Paint.DITHER_FLAG);
    private boolean blending;
    private boolean enterClean;      // 다른 화면에서 대기 화면으로 들어가는 넘김(글자 없는 그림을 쓴다)
    private boolean lingering;       // 미리 찍기를 그만둔 뒤 WebView 가 제 화면으로 돌아올 때까지 덮개를 잠깐 더 둔다
    private long blendStartMs;
    private Bitmap blendFrom;
    private boolean homeStale;
    private boolean homeContentStale;
    private long lastHomeRefreshAt;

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
        return dragging || settling || graceWaiting || waitingSnap || blending;
    }

    /** 대기 화면·앱 목록에 가만히 있어 언제든 홈으로 넘길 수 있는 때(이때만 숨은 지도의 바탕을 지금 자리에 맞춰 둔다). */
    boolean wantsIdleMap() {
        return canSwipe && !isActive() && !peeking && !"home".equals(currentPage) && cache.containsKey("home") && host.isActivityActive();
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
            clearHeld();
            return;
        }
        boolean geomChanged = (l != deckL || t != deckT || w != deckW || h != deckH);
        deckL = l;
        deckT = t;
        deckW = w;
        deckH = h;
        bgColor = bg | 0xff000000;
        canSwipe = true;
        boolean webLanded = page != null && !page.isEmpty() && webSliding() && !page.equals(currentPage);
        if (webLanded) webSlideUntil = 0L;
        if (page != null && !page.isEmpty() && !page.equals(currentPage)) webOwedUntil = 0L;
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
            // 느린 웹 방식으로 넘어왔으면 다음 손짓이 오기 전에 바로 찍는다.
            long delay = webLanded ? 40L : !wasCanSwipe ? 680L : 220L;
            if (!cache.containsKey(currentPage)) {
                scheduleCapture(currentPage, delay, !bootPrewarmDone);
            } else if (!bootPrewarmDone) {
                scheduleBootPrewarm(host.bootCovering() ? 40L : PREWARM_AFTER_MS);
            }
        }
        useEarlySteps();
    }

    /** 켠 직후 웹이 첫 값을 다 받음: 정해 둔 시간을 기다리지 않고 지금 쪽부터 찍는다. */
    void onWebBootReady() {
        if (bootPrewarmDone || !canSwipe || isActive() || peeking || !host.isActivityActive()) return;
        if (useEarlyTap()) return;
        cancelScheduledCapture();
        scheduleBootPrewarm(host.bootCovering() ? 0L : 32L);
    }

    void invalidateCache(String scope) {
        if ("clock".equals(scope)) {
            // 분이 바뀜: 홈은 다음에 손을 댈 때(지도가 멈칫하지 않게), 대기 화면은 바로 다시 찍는다.
            homeStale = true;
            if (STANDBY.equals(currentPage)) {
                dirtyPages.add(STANDBY);
                if (canSwipe && !isActive() && !peeking && host.isActivityActive()) scheduleCapture(STANDBY, 250L, false);
            }
            scheduleHomeRefresh();
            return;
        }
        if ("all".equals(scope) || scope == null || scope.isEmpty()) {
            captureGen++;
            if (peeking) {
                cache.values().remove(peekCoverBmp);   // 덮고 있는 그림은 원래 화면이 돌아올 때까지 버리지 않는다
                abortPeek("invalidate-all");
            }
            clearCache();
            bootPrewarmDone = false;
            if (canSwipe && !isActive() && host.isActivityActive()) {
                // 주야간·테마가 바뀜: 지금 쪽과 옆 쪽을 한 번에 찍는다(전에는 두 번에 나눠 0.9초 뒤에야 시작해 그사이 밀면 느린 웹 방식으로 넘어갔다).
                cancelScheduledCapture();
                scheduleBootPrewarm(320L);
            }
            return;
        }
        if ("apps".equals(scope)) {
            captureGen++;
            if (peeking) {
                if (currentPage.startsWith("apps")) cache.values().remove(peekCoverBmp);
                abortPeek("invalidate-apps");
            }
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
            } else {
                // 바로 그 쪽을 찍는 중에 바뀜: 버리면 옛 곡·예비 배경이 다음 변화 때까지 남는다 → 큐에 한 번 더 넣어 재캡처한다.
                dirtyPages.add(scope);
                if ("home".equals(scope)) homeStale = homeContentStale = true;
                else if (pages.contains(scope) && !peekQueue.contains(scope)) peekQueue.add(scope);
            }
            return;
        }
        dirtyPages.add(scope);
        if ("home".equals(scope)) homeStale = homeContentStale = true;
        if (host.bootCovering() && !bootPrewarmDone && scope.equals(currentPage)) {
            return;
        }
        if (canSwipe && !isActive() && host.isActivityActive() && scope.equals(currentPage)) {
            scheduleCapture(currentPage, bootPrewarmDone ? 650L : 200L, !bootPrewarmDone);
        } else if ("home".equals(scope)) {
            scheduleHomeRefresh();
        } else if (bootPrewarmDone && canSwipe && !isActive() && host.isActivityActive() && pages.contains(scope)) {
            // 1.0.262: 다른 쪽(예: apps1/apps2) 사진이 늦게 도착해 무효화됐으면 유휴 시 1회 재캡처해 예비 배경 잔류 방지
            scheduleDirtyPageRefresh();
        }
    }

    private void scheduleDirtyPageRefresh() {
        ui.removeCallbacks(dirtyPageRefreshTask);
        if (!canSwipe || !bootPrewarmDone || isActive() || peeking) return;
        ui.postDelayed(dirtyPageRefreshTask, 900L);
    }

    private final Runnable dirtyPageRefreshTask = new Runnable() {
        @Override public void run() {
            if (!canSwipe || !bootPrewarmDone || isActive() || peeking || !host.isActivityActive()) return;
            if (lingering || host.isTouching() || webSliding()) { ui.postDelayed(this, 600L); return; }
            peekQueue.clear();
            for (String p : pages) {
                if (!p.equals(currentPage) && !"home".equals(p) && dirtyPages.contains(p)) peekQueue.add(p);
            }
            if (peekQueue.isEmpty()) return;
            Bitmap c = getValidBitmap(currentPage);
            if (c == null) {
                if (!capturePageNow(currentPage)) return;
                c = cache.get(currentPage);
            }
            if (c == null) return;
            beginPeek(c);
        }
    };

    /** 대기 화면·앱 목록에 머무는 동안 홈 그림이 낡았으면 한가할 때 한 번 다시 찍는다(움직이는 것이 없어 멈칫이 안 보인다). */
    private void scheduleHomeRefresh() {
        ui.removeCallbacks(homeRefreshTask);
        if (!homeStale || !canSwipe || !bootPrewarmDone || "home".equals(currentPage)) return;
        long wait = lastHomeRefreshAt + (homeContentStale ? HOME_CONTENT_GAP_MS : HOME_REFRESH_GAP_MS) - SystemClock.uptimeMillis();
        ui.postDelayed(homeRefreshTask, Math.max(homeContentStale ? HOME_CONTENT_IDLE_MS : HOME_REFRESH_IDLE_MS, wait));
    }

    private final Runnable homeRefreshTask = new Runnable() {
        @Override public void run() {
            if (!homeStale || !canSwipe || !bootPrewarmDone || "home".equals(currentPage) || !pages.contains("home")
                    || isActive() || peeking || !host.isActivityActive()) return;
            if (lingering || host.isTouching()) {   // 원래 화면이 돌아온 뒤, 손을 뗀 뒤 다시
                ui.postDelayed(this, HOME_REFRESH_IDLE_MS);
                return;
            }
            if (!capturePageNow(currentPage)) return;
            Bitmap c = cache.get(currentPage);
            if (c == null) return;
            lastHomeRefreshAt = SystemClock.uptimeMillis();
            peekQueue.clear();
            peekQueue.add("home");
            beginPeek(c);
        }
    };

    void onResume() {
        ensureReady(750L);
        scheduleHomeRefresh();   // 내비 등에 가 있는 동안 바뀐 것
    }

    /**
     * 넘김용 그림이 덜 준비됐으면 이어서 준비한다. 준비 중에 내비로 가거나 손을 대면 예약이 취소되는데,
     * 전에는 다시 시작하지 않아 돌아온 뒤 모든 넘김이 느린 웹 방식(한 장 약 55ms)으로 돌았다.
     */
    private void ensureReady(long delayMs) {
        if (!canSwipe || isActive() || peeking) return;
        if (!cache.containsKey(currentPage)) scheduleCapture(currentPage, delayMs, !bootPrewarmDone);
        else if (!bootPrewarmDone) scheduleBootPrewarm(delayMs);
    }

    void onPause() {
        clearEarly();
        cancelScheduledCapture();
        if (peeking) abortPeek("pause");
        cancelAll("pause");
        detachWindowNow();
    }

    void onWindowFocusChanged(boolean hasFocus) {
        if (hasFocus) ensureReady(750L);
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

    /** 그림이 없어 웹에 맡긴 손짓의 출발 쪽("" 이면 없음)과 확인할 쪽. */
    private String webSwipeFrom = "", ensureFrom = "", ensureTo = "";
    private float watchX, watchY;
    private long watchAt;
    /** 웹이 손짓을 받아 미끄러지는 중일 수 있는 때(도착 소식이 오면 0). 이때 찍으면 밀리다 만 그림이 그 쪽 그림으로 남는다. */
    private long webSlideUntil;

    /** 웹에 맡긴 넘김이 아직 끝나지 않았을 수 있는 때. 켠 직후에는 1초 넘게 밀리기도 해, 그동안 끼어들면 두 손짓이 엇갈린다. */
    private static final long WEB_OWED_MS = 2500L;
    private long webOwedUntil;

    private boolean webSliding() {
        return !webSwipeFrom.isEmpty() || SystemClock.uptimeMillis() < webSlideUntil;
    }

    private final Runnable ensureWebSwipe = new Runnable() {
        @Override public void run() {
            if (!ensureTo.isEmpty() && ensureFrom.equals(currentPage) && !isActive() && canSwipe && host.isActivityActive()) {
                host.onEnsureDeckPage(ensureFrom, ensureTo);
            }
            ensureTo = "";
        }
    };

    /**
     * 그림이 아직 없으면 웹이 손짓을 받아 넘긴다. 그런데 주야간·테마를 바꾸는 중에는 웹이 바빠 손 움직임을 띄엄띄엄 받고
     * 조금 밀다 되돌아왔다(8번 중 3번). 손짓은 여기서 정확히 아니, 뗀 뒤 넘어가지 않았으면 넘겨 준다.
     */
    private void watchWebSwipe(MotionEvent ev, int action) {
        if (action == MotionEvent.ACTION_DOWN) {
            ui.removeCallbacks(ensureWebSwipe);
            ensureTo = webSwipeFrom = "";
            watchX = ev.getRawX();
            watchY = ev.getRawY();
            watchAt = ev.getEventTime();
        } else if (action == MotionEvent.ACTION_POINTER_DOWN || action == MotionEvent.ACTION_CANCEL) {
            webSwipeFrom = "";
        } else if (action == MotionEvent.ACTION_UP) {
            // 이 손짓의 판단(아래 본문)이 끝난 뒤에 본다: 움직임 없이 '뗌'만 오면 그때 처음 그림이 없는 것을 안다.
            final float dx = ev.getRawX() - watchX, dy = ev.getRawY() - watchY;
            final long ms = Math.max(1L, ev.getEventTime() - watchAt);
            ui.post(new Runnable() {
                @Override public void run() {
                    String from = webSwipeFrom;
                    webSwipeFrom = "";
                    if (!from.isEmpty() && Math.abs(dx) > slopPx) webSlideUntil = SystemClock.uptimeMillis() + WEB_SLIDE_MS;
                    int i = pages.indexOf(from);
                    if (from.isEmpty() || i < 0 || ms > 700L || Math.abs(dx) <= slopPx || Math.abs(dx) <= 1.15f * Math.abs(dy)) return;
                    if (Math.abs(dx) < deckW * COMMIT_RATIO && Math.abs(dx) * 1000f / ms < COMMIT_VELOCITY_PX_S) return;
                    int to = i + (dx < 0f ? 1 : -1);
                    if (to < 0 || to >= pages.size()) return;
                    webOwedUntil = SystemClock.uptimeMillis() + WEB_OWED_MS;
                    ensureFrom = from;
                    ensureTo = pages.get(to);
                    ui.removeCallbacks(ensureWebSwipe);
                    ui.postDelayed(ensureWebSwipe, 260L);
                }
            });
        }
    }

    // ---- 준비 중에 온 손짓 붙들어 두기 ----
    // 옆 쪽 그림을 만드는 중에 손을 대면 준비를 버리고 느린 웹 방식으로 넘겼고, 이어 미는 동안 준비가 끝내 다시 시작하지 못했다.
    // 이제 손짓을 기억해 두고 가려는 쪽을 먼저 찍은 뒤 그 그림으로 넘긴다(덮개가 떠 있는 동안이라 웹에는 손짓을 주지 않는다).

    private static final long HOLD_MAX_MS = 2500L;
    private boolean held;            // 손이 아직 닿아 있다
    private int heldTo = -1;         // 뗀 손짓이 가려는 쪽
    private int heldDir;             // 닿아 있는 손이 미는 쪽(0 = 아직 모름)
    private float heldX, heldY;
    private long heldAt;
    private boolean heldTapValid;
    private MotionEvent heldLast;

    private final Runnable holdGiveUp = new Runnable() {
        @Override public void run() {
            if (!held && heldTo < 0) return;
            if (peeking) { abortPeek("held-late"); return; }
            String to = heldTo >= 0 && heldTo < pages.size() ? pages.get(heldTo) : null;
            clearHeld();
            Log.i(TAG, "deckCache held-late to=" + to);
            if (to != null && canSwipe && host.isActivityActive()) host.onEnsureDeckPage(currentPage, to);
        }
    };

    private boolean canHold(MotionEvent ev) {
        float x = ev.getRawX(), y = ev.getRawY();
        if (!peeking && heldTo < 0) {
            // 아직 지금 쪽도 못 찍은 때(켠 직후·테마 바뀐 직후): 웹은 바빠서 손짓을 자주 놓친다.
            if (bootPrewarmDone || isActive() || heldTapValid || !(lingering || getValidBitmap(currentPage) == null)) return false;
        }
        return canSwipe && pages.size() > 1 && host.isActivityActive() && (!peeking || getValidBitmap(currentPage) != null)
            && SystemClock.uptimeMillis() >= webOwedUntil
            && x >= deckL && x <= deckL + deckW && y >= deckT && y <= deckT + deckH;
    }

    private boolean holdGesture(MotionEvent ev, int action) {
        if (action == MotionEvent.ACTION_DOWN) {
            held = true;
            heldDir = 0;
            heldTapValid = false;
            heldX = ev.getRawX();
            heldY = ev.getRawY();
            heldAt = ev.getEventTime();
            ui.removeCallbacks(holdGiveUp);
            ui.postDelayed(holdGiveUp, HOLD_MAX_MS);
            if (!peeking) scheduleBootPrewarm(0L);
            return true;
        }
        float dx = ev.getRawX() - heldX, dy = ev.getRawY() - heldY;
        if (action == MotionEvent.ACTION_CANCEL || action == MotionEvent.ACTION_POINTER_DOWN) {
            held = false;
            heldDir = 0;
            useHeld();
            return true;
        }
        if (Math.abs(dx) > slopPx && Math.abs(dx) > 1.15f * Math.abs(dy)) heldDir = dx < 0f ? 1 : -1;
        if (action == MotionEvent.ACTION_MOVE) {
            if (heldLast != null) heldLast.recycle();
            heldLast = MotionEvent.obtain(ev);
            if (heldDir != 0) useHeld();
            return true;
        }
        if (action != MotionEvent.ACTION_UP) return true;
        held = false;
        int dir = heldDir;
        heldDir = 0;
        long ms = Math.max(1L, ev.getEventTime() - heldAt);
        if (dir != 0) {
            if (Math.abs(dx) >= deckW * COMMIT_RATIO || Math.abs(dx) * 1000f / ms >= COMMIT_VELOCITY_PX_S) {
                int to = clampIdx((heldTo >= 0 ? heldTo : pages.indexOf(currentPage)) + dir);
                heldTo = to == pages.indexOf(currentPage) ? -1 : to;
                Log.i(TAG, "deckCache held from=" + currentPage + " to=" + pages.get(to));
            }
        } else if (heldTo < 0 && Math.abs(dx) <= slopPx && Math.abs(dy) <= slopPx) {
            if (peeking || lingering) heldTapValid = true;     // 원래 화면이 돌아오면 그 자리를 눌러 준다(lingerEnd)
            else replayHeldTap();
            if (peeking) abortPeek("touch");
            else clearHeld();
            return true;
        }
        useHeld();
        return true;
    }

    /** 가려는 쪽 그림이 없을 때: 웹에 맡기지 않고 그 쪽부터 찍어 부드럽게 넘긴다. */
    private boolean peekForGesture(MotionEvent ev, int dir, Bitmap cover) {
        if (webSliding() || SystemClock.uptimeMillis() < webOwedUntil) return false;   // 웹이 앞 손짓을 처리하는 중
        boolean now = cover != null && canPeekNow() && inkDrawn();   // 손을 댄 뒤 글꼴·테마 소식으로 그림이 버려졌으면 다시 찍힐 때까지 붙든다
        cancelScheduledCapture();
        held = true;
        heldTo = -1;
        heldTapValid = false;
        heldDir = dir;
        heldX = downX;
        heldY = downY;
        heldAt = watchAt;
        if (heldLast != null) heldLast.recycle();
        heldLast = MotionEvent.obtain(ev);
        recycleVelocity();
        if (now) return startHeldPeek(cover);
        // 웹이 아직 덜 떴다: 뜨는 대로 준비 작업이 이 손짓부터 처리한다.
        bootPrewarmDone = false;
        ui.removeCallbacks(holdGiveUp);
        ui.postDelayed(holdGiveUp, HOLD_MAX_MS);
        scheduleBootPrewarm(0L);
        return true;
    }

    /** 손을 뗀 뒤 남은 목적지(to)로 간다. */
    private boolean peekFor(int to) {
        Bitmap cover = getValidBitmap(currentPage);
        if (cover == null || !canSwipe || isActive() || peeking || !canPeekNow()) return false;
        cancelScheduledCapture();
        held = false;
        heldDir = 0;
        heldTo = to;
        if (getValidBitmap(pages.get(to)) != null) {
            heldTo = -1;
            return slideTo(pages.get(to));
        }
        return startHeldPeek(cover);
    }

    private boolean canPeekNow() {
        return host.isPageReady() && !lingering && !webSliding() && SystemClock.uptimeMillis() >= webOwedUntil;
    }

    private boolean startHeldPeek(Bitmap cover) {
        fillPeekQueue();
        if (!peekQueue.isEmpty()) beginPeek(cover);
        if (!peeking) { clearHeld(); return false; }
        ui.removeCallbacks(holdGiveUp);
        ui.postDelayed(holdGiveUp, HOLD_MAX_MS);
        useHeld();
        return true;
    }

    /** 붙들어 둔 손짓이 가려는 쪽 그림이 있으면 넘기고, 없으면 그 쪽을 먼저 찍게 한다. */
    private boolean useHeld() {
        int cur = pages.indexOf(currentPage);
        int to = heldTo >= 0 ? heldTo : held && heldDir != 0 ? cur + heldDir : -1;
        if (cur < 0 || to < 0 || to >= pages.size() || to == cur) {
            if (!held) ui.removeCallbacks(holdGiveUp);
            return false;
        }
        int step = to > cur ? 1 : -1;
        for (int i = to; i != cur; i -= step) {      // 가까운 쪽이 맨 앞에 오게 먼 쪽부터 올린다
            String p = pages.get(i);
            if (getValidBitmap(p) != null || p.equals(peekPage)) continue;
            peekQueue.remove(p);
            peekQueue.add(0, p);
        }
        for (int i = cur; i != to + step; i += step) {
            if (getValidBitmap(pages.get(i)) != null) continue;
            if (!peeking) scheduleBootPrewarm(0L);
            return false;
        }
        if (lingering) return false;                 // 덮개가 걷히면 lingerEnd 가 다시 부른다
        if (heldTo >= 0) {
            if (held) return false;                  // 이어 미는 손을 뗀 뒤 한 번에
            Log.i(TAG, "deckCache held slide to=" + pages.get(to));
            heldTo = -1;
            return slideTo(pages.get(to));
        }
        MotionEvent last = heldLast;
        heldLast = null;
        if (last == null) return false;
        Log.i(TAG, "deckCache held drag to=" + pages.get(to));
        boolean fromCover = peeking && coverVisible;
        abortPeek("slide");
        slideOnCover = fromCover;
        clearHeld();
        grabbedFromActive = false;
        grabTarget = -1;
        tapCandidate = false;
        tracking = true;
        dragging = false;
        mapBlittedForDown = false;
        downX = heldX;
        downY = heldY;
        resetVelocity();
        try { onTouchEvent(last); } finally { last.recycle(); }
        return true;
    }

    /** 붙들어 둔 누르기를 웹에 넘긴다. 바로 이어 옆 쪽을 찍으면 누른 카드가 숨어 눌림이 사라지므로 준비는 조금 뒤로 미룬다. */
    private void replayHeldTap() {
        cancelScheduledCapture();
        host.replayDeckTap(heldX, heldY);
        ui.postDelayed(prewarmAgain, 800L);
    }

    // ── 뼈대만 보일 때(웹 준비 전)의 손짓: 예전엔 그냥 사라졌다. 적어 두었다가 준비되면 이어 준다(1.0.234) ──
    private boolean early, earlyTap;
    private float earlyX, earlyY;
    private long earlyAt;
    private String earlySteps = "";      // 민 방향을 순서대로('+' 다음 쪽, '-' 앞쪽)

    private boolean earlyGesture(MotionEvent ev, int action) {
        if (action == MotionEvent.ACTION_DOWN) {
            early = true;
            earlyX = ev.getRawX();
            earlyY = ev.getRawY();
            earlyAt = ev.getEventTime();
        } else if (action == MotionEvent.ACTION_CANCEL || action == MotionEvent.ACTION_POINTER_DOWN) {
            early = false;
        } else if (action == MotionEvent.ACTION_UP) {
            early = false;
            WebView w = host.webView();
            float dx = ev.getRawX() - earlyX, dy = ev.getRawY() - earlyY;
            long ms = Math.max(1L, ev.getEventTime() - earlyAt);
            if (Math.abs(dx) > slopPx && Math.abs(dx) > 1.15f * Math.abs(dy)) {
                if (w != null && (Math.abs(dx) >= w.getWidth() * COMMIT_RATIO || Math.abs(dx) * 1000f / ms >= COMMIT_VELOCITY_PX_S)
                        && earlySteps.length() < 8) earlySteps += dx < 0f ? "+" : "-";
                earlyTap = false;
            } else if (Math.abs(dx) <= slopPx && Math.abs(dy) <= slopPx && ms < 500L) {
                earlyTap = earlySteps.isEmpty();
            }
            useEarlySteps();
            if (earlyTap && canSwipe && host.isPageReady()) useEarlyTap();
        }
        return true;
    }

    private void useEarlySteps() {
        if (early || earlySteps.isEmpty() || !canSwipe || pages.size() < 2) return;
        int cur = pages.indexOf(currentPage), to = cur;
        for (int i = 0; i < earlySteps.length() && cur >= 0; i++) to = clampIdx(to + (earlySteps.charAt(i) == '+' ? 1 : -1));
        Log.i(TAG, "deckCache early " + earlySteps + " from=" + currentPage + " to=" + (to < 0 ? "-" : pages.get(to)));
        earlySteps = "";
        if (to < 0 || to == cur) return;
        heldTo = to;
        ui.removeCallbacks(holdGiveUp);
        ui.postDelayed(holdGiveUp, HOLD_MAX_MS);
        cancelScheduledCapture();
        scheduleBootPrewarm(0L);
    }

    private boolean useEarlyTap() {
        if (!earlyTap) return false;
        earlyTap = false;
        heldX = earlyX;
        heldY = earlyY;
        Log.i(TAG, "deckCache early tap");
        replayHeldTap();
        ui.postDelayed(new Runnable() { @Override public void run() { host.bootCoverBusy(true); } }, 150L);   // 누른 화면이 열리기 시작하면 걷는다
        return true;
    }

    private void clearEarly() {
        early = earlyTap = false;
        earlySteps = "";
    }

    private void clearHeld() {
        ui.removeCallbacks(holdGiveUp);
        held = false;
        heldDir = 0;
        heldTo = -1;
        if (heldLast != null) heldLast.recycle();
        heldLast = null;
    }

    /**
     * HomeActivity.dispatchTouchEvent 에서 호출.
     * true 반환 시 이 터치는 네이티브 60fps 연속 캐러셀이 소비한다.
     */
    boolean onTouchEvent(MotionEvent ev) {
        int action = ev.getActionMasked();
        if (early || (action == MotionEvent.ACTION_DOWN && !canSwipe && host.bootCovering())) return earlyGesture(ev, action);
        watchWebSwipe(ev, action);
        if (held || (action == MotionEvent.ACTION_DOWN && canHold(ev))) return holdGesture(ev, action);
        if (peeking) {
            if (action == MotionEvent.ACTION_DOWN) {
                abortPeek("touch");
            } else {
                return false;
            }
        }

        if (action == MotionEvent.ACTION_DOWN) {
            cancelScheduledCapture();
            ui.postDelayed(prewarmAgain, 2000L);   // 누르기만 하고 떼도 취소한 준비를 이어 간다(다 됐으면 아무 일도 안 한다)
            clearPendingTap();
            mapBlittedForDown = false;
            if (blending) endBlend();   // 화면은 이미 도착했으니 마무리만 끝내고 새 손길을 그대로 받는다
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
                boolean wasStopped = !settling || Math.abs(animTo - scrollX) < ARRIVED_PX;
                grabTarget = pages.indexOf(currentPage);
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

            // 바뀐 뒤 아직 못 찍었으면 지금 찍는다(옛 곡명·내용으로 잠깐 돌아가지 않게).
            // 1.0.247: 시계 분만 바뀐 경우(homeStale && !homeContentStale)는 ACTION_DOWN 251ms 멈춤을 막는다
            // (홈↔앱스 SwipeView 는 상단바를 덮지 않으며, 대기 화면 진입은 도착 직후 라이브 시계로 블렌드).
            if ((dirtyPages.contains(currentPage) || ("home".equals(currentPage) && homeContentStale))
                    && getValidBitmap(currentPage) != null) capturePageNow(currentPage);
            // 준비 전에 손을 댔다: 이번은 웹이 넘기더라도 돌아올 때는 부드럽게 넘어가도록 떠나는 쪽을 찍어 둔다.
            else if (getValidBitmap(currentPage) == null && inkDrawn()) capturePageNow(currentPage);
            Bitmap curBmp = getValidBitmap(currentPage);
            if (curBmp == null) {
                tracking = false;
                Log.i(TAG, "deck not ready page=" + currentPage + " prewarm=" + bootPrewarmDone);
                webSwipeFrom = currentPage;
                return false;
            }
            // 첫 ACTION_MOVE 지연을 없애기 위해 ACTION_DOWN 단계에서 라이브 2D 지도를 미리 합성한다.
            if ("home".equals(currentPage)) {
                blitLiveMap2dInto(curBmp);
                mapBlittedForDown = true;
            } else if (Math.abs(pages.indexOf("home") - pages.indexOf(currentPage)) == 1) {
                refreshIdleMap();   // 홈에 도착했을 때 차가 옛 자리에 있다가 튀지 않게
            }
            grabbedFromActive = false;
            grabTarget = -1;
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
                        // 손을 댄 자리부터 센다. 화면이 바쁘면 움직임이 한 번에 몰려 오는데, 지금 자리부터 세면 이어 민 손짓이 통째로 사라졌다.
                        dragStartX = downX + (dx > 0f ? slopPx : -slopPx);
                        dragStartScrollX = scrollX;
                        scrollX = clampScrollX(dragStartScrollX - (x - dragStartX));
                        redraw();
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
                        if (peekForGesture(ev, dir, cBmp)) return true;
                        Log.i(TAG, "deck not ready next=" + pages.get(nextIdx) + " prewarm=" + bootPrewarmDone);
                        webSwipeFrom = currentPage;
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
                    enterClean = !STANDBY.equals(currentPage);
                    host.onNativeSwipeStarted();
                    if (slideOnCover || inCoverZone()) showCover(); else showOverlay();
                    redraw();
                    return true;
                }
                return grabbedFromActive;
            }

            scrollX = clampScrollX(dragStartScrollX - (x - dragStartX));
            redraw();
            return true;
        }

        // 아주 빨리 튕기면(또는 손 댄 순간 화면을 찍느라 바쁘면) 움직임 소식 없이 떼는 소식만 온다.
        // 전에는 그 손짓이 느린 웹 방식으로 넘어갔다. 뗀 자리까지 움직인 것으로 보고 부드러운 넘김을 시작한다.
        if (action == MotionEvent.ACTION_UP && !dragging && !grabbedFromActive && Math.abs(ev.getRawX() - downX) > slopPx) {
            MotionEvent move = MotionEvent.obtain(ev);
            move.setAction(MotionEvent.ACTION_MOVE);
            try { onTouchEvent(move); } finally { move.recycle(); }
            if (held) return holdGesture(ev, action);
            if (!tracking) return false;
        }

        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            boolean wasDragging = dragging;
            boolean wasGrabbed = grabbedFromActive;
            boolean wasTapCand = tapCandidate;
            grabbedFromActive = false;
            tapCandidate = false;
            // 움직임 소식 없이 떼는 소식만 온 경우(화면이 바빴음)도 민 것으로 친다.
            if (wasGrabbed && !wasDragging && action == MotionEvent.ACTION_UP && Math.abs(ev.getRawX() - downX) > slopPx) {
                wasDragging = true;
                dragStartX = downX + (ev.getRawX() > downX ? slopPx : -slopPx);
                dragStartScrollX = scrollX;
            }
            if (wasDragging) {
                addVelocitySample(ev);
                if (action == MotionEvent.ACTION_UP) scrollX = clampScrollX(dragStartScrollX - (ev.getRawX() - dragStartX));
                finishDrag(ev, action == MotionEvent.ACTION_CANCEL);
                return true;
            }
            if (wasGrabbed) {
                tracking = false;
                recycleVelocity();
                float x = ev.getRawX();
                float y = ev.getRawY();
                float snappedX = clampIdx(Math.round(scrollX / (float) deckW)) * (float) deckW;
                if (Math.abs(scrollX - snappedX) < ARRIVED_PX) {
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

    /** 옆 쪽을 찍던 덮개 그대로 넘기는 중. 창을 갈아 끼우면 그 틈에 찍던 쪽이 한 장 비칠 수 있다. */
    private boolean slideOnCover;
    private int grabTarget = -1;     // 넘어가는 중에 다시 잡았을 때 가려던 쪽
    private int afterTo = -1;        // 그림이 없어 못 간 이어 밀기의 목적지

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
        // 넘어가는 중에 또 튕기면 지나가던 자리가 아니라 가려던 쪽에서부터 센다(빨리 두 번 튕겨도 한 칸만 가거나 반대로 두 칸 가던 것).
        // 그 쪽 그림이 아직 없으면(켠 직후) 기억해 두었다가 멈춘 뒤 찍어서 넘긴다. 전에는 손짓이 사라졌다.
        int rest = grabTarget >= 0 ? clampIdx(grabTarget) : dragAnchorIdx;
        boolean regrabbed = grabTarget >= 0;
        grabTarget = -1;
        float rawDx = ev.getRawX() - downX;
        // 화면이 바쁘면 움직임 소식이 몰려 와 순간 속도가 0 으로 나온다 → 손짓 전체의 빠르기로도 본다.
        boolean flick = Math.abs(vx) >= COMMIT_VELOCITY_PX_S
            || Math.abs(rawDx) * 1000f / Math.max(1L, ev.getEventTime() - watchAt) >= 4f * COMMIT_VELOCITY_PX_S;
        if (!cancelled && Math.abs(rawDx) > slopPx && (flick || Math.abs(rawDx) >= deckW * COMMIT_RATIO)) {
            int want = clampIdx((afterTo >= 0 ? afterTo : rest) + (rawDx < 0f ? 1 : -1));
            boolean ready = getValidBitmap(pages.get(want)) != null;
            if (afterTo >= 0 || (regrabbed && flick)) {
                destIdx = ready && Math.abs(want - rest) <= 1 ? want : rest;
                afterTo = destIdx == want ? -1 : want;
            } else if (!ready) {
                afterTo = want;
            }
        }
        if (afterTo >= 0) Log.i(TAG, "deckCache after want=" + pages.get(afterTo) + " anchor=" + pages.get(dragAnchorIdx));
        // 목적 페이지 비트맵이 캐시되어 있는지 확인(없으면 가장 가까운 캐시 페이지로)
        if (destIdx >= 0 && destIdx < pages.size() && getValidBitmap(pages.get(destIdx)) == null) {
            destIdx = rest;
        }
        targetIdx = clampIdx(destIdx);
        Log.i(TAG, "deck drag rest=" + pages.get(rest) + (regrabbed ? " regrab" : "") + " dx=" + Math.round(rawDx) + " vx=" + Math.round(vx)
            + " dest=" + pages.get(targetIdx) + (cancelled ? " cancelled" : ""));
        String destPage = pages.get(targetIdx);
        currentPage = destPage;

        float endX = targetIdx * (float) deckW;
        float remaining = Math.abs(endX - scrollX);

        if (remaining < 1f) {
            scrollX = endX;
            redraw();
            onSettleAnimEnd();
            return;
        }

        settling = true;
        frameLastNs = 0L;   // 앞 넘김의 시각이 남으면 쉬던 시간이 한 장 그린 시간으로 잡힌다
        animFrom = scrollX;
        animTo = endX;
        animStartMs = SystemClock.uptimeMillis();
        animDurationMs = SETTLE_MS;
        scheduleAnimFrame();
    }

    /**
     * 점·버튼·홈 키로 넘길 때도 손으로 밀 때와 같은 그림으로 넘긴다(웹 화면이 직접 밀면 한 장에 0.3~0.4초씩 걸렸다).
     * 준비된 그림이 없으면 false: 부른 쪽이 예전 방식으로 넘긴다.
     */
    boolean slideTo(String page) {
        if (dragging || tracking || !canSwipe || deckW <= 64 || deckH <= 64 || !host.isActivityActive()) return false;
        if (blending) endBlend();
        int to = pages.indexOf(page);
        boolean running = settling || graceWaiting || waitingSnap;
        int from = running ? clampIdx(Math.round(scrollX / (float) deckW)) : pages.indexOf(currentPage);
        if (to < 0 || from < 0 || (!running && to == from)) return false;
        boolean wasPeeking = peeking, fromCover = peeking && coverVisible;
        if (peeking) abortPeek("slide");
        cancelScheduledCapture();
        for (int i = Math.min(from, to); i <= Math.max(from, to); i++) if (getValidBitmap(pages.get(i)) == null) return false;
        if (!running) {
            // 옆 쪽을 찍던 중이면 웹에는 아직 그 쪽이 떠 있다: 지금 찍으면 홈 자리에 앱 목록이 남는다.
            boolean needHomeCap = "home".equals(currentPage) && (homeContentStale || (STANDBY.equals(page) && homeStale));
            if (!wasPeeking && (dirtyPages.contains(currentPage) || needHomeCap)) capturePageNow(currentPage);
            Bitmap cur = getValidBitmap(currentPage);
            if (cur == null) return false;
            if ("home".equals(currentPage)) blitLiveMap2dInto(cur);
            else refreshIdleMap();
            scrollX = from * (float) deckW;
            enterClean = !STANDBY.equals(currentPage);
            host.onNativeSwipeStarted();
        }
        stopAnimation();
        ui.removeCallbacks(commitGraceTask);
        ui.removeCallbacks(snapFallback);
        clearPendingTap();
        graceWaiting = false;
        waitingSnap = false;
        dragAnchorIdx = from;
        targetIdx = to;
        currentPage = page;
        settling = true;
        frameLastNs = 0L;   // 앞 넘김의 시각이 남으면 쉬던 시간이 한 장 그린 시간으로 잡힌다
        slideOnCover = fromCover || (running && slideOnCover);
        if (slideOnCover || inCoverZone() || STANDBY.equals(page)) showCover(); else showOverlay();
        redraw();
        animFrom = scrollX;
        animTo = to * (float) deckW;
        animStartMs = SystemClock.uptimeMillis();
        animDurationMs = SETTLE_MS;
        scheduleAnimFrame();
        return true;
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
        // 대기 화면은 끝 쪽이라 더 이어 밀 곳이 없다 → 시계가 빨리 나타나게 짧게 기다린다.
        ui.postDelayed(commitGraceTask, afterTo >= 0 ? 0L : STANDBY.equals(currentPage) ? 90L : COMMIT_GRACE_MS);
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
                        revealTries = 0;
                        reveal.run();
                    }
                }
            });
        }
    }

    /**
     * 웹이 넘겼다고 해도 바쁠 때는 옛 쪽을 몇 장 더 내준다 → 새 쪽이 그려지고 창에 나온 뒤에 덮개를 걷는다
     * (전에는 도착한 뒤 떠난 쪽이 0.1~0.3초 다시 비쳤다). 1.6초를 넘기면 그냥 걷는다.
     */
    private int revealTries;
    private final Runnable reveal = new Runnable() {
        @Override public void run() {
            ui.removeCallbacks(this);
            if (!waitingSnap || dragging || settling || graceWaiting) return;
            if (!inkDrawn() && revealTries++ < 100) {
                ui.postDelayed(this, 16L);
                return;
            }
            if (revealTries > 0) Log.i(TAG, "reveal wait=" + revealTries);
            final int seq = snapSeq;
            final Choreographer ch = Choreographer.getInstance();
            WebView w = host.webView();
            if (w != null) w.invalidate();
            ch.postFrameCallback(new Choreographer.FrameCallback() {
                // 창에 그린 그림은 줄(최대 3장)을 서서 나오는데 덮개를 숨기는 것은 바로 적용된다. 대기 화면은 뒤에 겹쳐 넘기므로 짧게.
                private int left = STANDBY.equals(currentPage) ? 1 : 5;
                @Override public void doFrame(long t) {
                    if (!waitingSnap || seq != snapSeq || dragging || settling || graceWaiting) return;
                    if (left-- <= 0) { finishWaitingSnapNow(); return; }
                    ch.postFrameCallback(this);
                }
            });
        }
    };

    private final Runnable snapFallback = new Runnable() {
        @Override public void run() {
            if (waitingSnap && !dragging && !settling && !graceWaiting) {
                Log.w(TAG, "reveal without web page=" + currentPage);
                finishWaitingSnapNow();
            }
        }
    };

    private void finishWaitingSnapNow() {
        waitingSnap = false;
        ui.removeCallbacks(snapFallback);
        Bitmap shown = STANDBY.equals(currentPage) && coverVisible ? getValidBitmap(STANDBY) : null;
        webCommittedPage = currentPage;
        enterClean = false;
        if (shown != null && capturePageNow(STANDBY) && cache.get(STANDBY) != shown) {
            // 시계·곡명이 툭 나타나지 않게 실제 화면으로 짧게 겹쳐 넘긴다.
            blendFrom = shown;
            blending = true;
            blendStartMs = SystemClock.uptimeMillis();
            redraw();
            return;
        }
        finishOverlayAndNotify(true);
    }

    private void endBlend() {
        if (!blending) return;
        blending = false;
        blendFrom = null;
        finishOverlayAndNotify(true);
    }

    private void finishOverlayAndNotify(boolean committed) {
        String landed = currentPage;
        slideOnCover = false;
        enterClean = false;
        logFrames(landed);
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
        int next = afterTo;
        afterTo = -1;
        if (next >= 0 && next < pages.size() && !pages.get(next).equals(landed) && host.isActivityActive()) {
            Log.i(TAG, "deckCache after to=" + pages.get(next));
            if (!peekFor(next)) host.onEnsureDeckPage(landed, pages.get(next));
            return;
        }
        if (replay) {
            host.replayDeckTap(rx, ry);
            return;
        }
        // 스와이프 뒤에는 peek 커버를 올리지 않는다(테두리 깜빡임·연속 스와이프 간섭 방지).
        // 미캐시 또는 dirty 페이지에 착지한 경우에만 오버레이 없이 조용히 현재 페이지를 오프스크린 재캡처한다.
        if (canSwipe && (!cache.containsKey(landed) || dirtyPages.contains(landed))) {
            scheduleCapture(landed, 350L, false);
        }
        if (canSwipe && bootPrewarmDone && !STANDBY.equals(landed) && pages.contains(STANDBY) && !cache.containsKey(STANDBY_CLEAN)) {
            bootPrewarmDone = false;
        }
        if (!bootPrewarmDone) ui.postDelayed(prewarmAgain, 700L);
        scheduleHomeRefresh();
    }

    private final Runnable prewarmAgain = new Runnable() {
        @Override public void run() { if (host.isActivityActive()) ensureReady(0L); }
    };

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
            redraw();
            if (t >= 1f) {
                onSettleAnimEnd();
            } else {
                scheduleAnimFrame();
            }
        }
    };

    /** 빠르게 나가 길게 감속(OutQuint): 0.15초에 90%를 가고 나머지는 거의 멈춘 듯 붙는다. 할당 0. */
    private static float easeOutDeck(float x) {
        if (x <= 0f) return 0f;
        if (x >= 1f) return 1f;
        float u = 1f - x, u2 = u * u;
        return 1f - u2 * u2 * u;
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
        afterTo = -1;
        slideOnCover = false;
        clearHeld();
        ui.removeCallbacks(commitGraceTask);
        ui.removeCallbacks(snapFallback);
        clearPendingTap();
        boolean wasActive = isActive();
        if (wasActive) Log.i(TAG, "swipe cancel why=" + reason + " page=" + currentPage);
        tracking = false;
        dragging = false;
        settling = false;
        graceWaiting = false;
        waitingSnap = false;
        blending = false;
        blendFrom = null;
        enterClean = false;
        grabbedFromActive = false;
        tapCandidate = false;
        recycleVelocity();
        if (winVisible || coverVisible) hideOverlayKeepWarm();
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
            if (!canSwipe || isActive() || peeking || !host.isActivityActive()) return;
            if (!pendingCapturePage.equals(currentPage)) return;
            if (lingering) { ui.postDelayed(this, 120L); return; }           // 원래 화면이 돌아오면 찍는다
            if (host.isTouching() || webSliding()) { ui.postDelayed(this, 120L); return; }   // 손을 떼고 웹이 멈추면 찍는다
            if (host.bootCovering() && !host.isPageReady()) { ui.postDelayed(this, 40L); return; }
            if (host.bootCoverBusy(held || heldTo >= 0)) { ui.postDelayed(this, 80L); return; }
            if (waitInk(this)) return;
            if (capturePageNow(currentPage) && pendingStartBootPrewarm && !bootPrewarmDone) {
                scheduleBootPrewarm(host.bootCovering() ? 0L : PREWARM_AFTER_MS);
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
        ui.removeCallbacks(prewarmAgain);
        ui.removeCallbacks(captureTask);
        ui.removeCallbacks(bootPrewarmTask);
        ui.removeCallbacks(dirtyPageRefreshTask);
        inkTries = 0;
    }

    /**
     * 웹 왼쪽 위 구석 표식의 번호(1~7, 0 = 없음). 웹은 쪽·테마를 바꾸는 순간 번호를 올리고 표식 색을 바꾼다.
     * 바쁠 때는 웹이 아직 옛 화면을 내주어, 앱 목록 자리에 홈이 찍힌 적이 있다 → 표식이 새 번호로 그려진 뒤에 찍는다.
     */
    volatile int deckInk;
    private static final int INK_PX = 6, INK_TRIES = 20;
    private final Rect inkSrc = new Rect(INK_PX + 2, 0, (INK_PX + 2) * 2, INK_PX + 2);
    private final Rect inkDst = new Rect(0, 0, INK_PX + 2, INK_PX + 2);
    private Bitmap inkProbe;
    private int inkTries;

    private boolean inkDrawn() {
        int want = deckInk;
        WebView w = host.webView();
        if (want == 0 || w == null) return true;
        if (inkProbe == null) inkProbe = Bitmap.createBitmap(INK_PX, INK_PX, Bitmap.Config.ARGB_8888);
        w.draw(new Canvas(inkProbe));
        int p = inkProbe.getPixel(2, 2);
        return (inkBit(p >> 16 & 255) | inkBit(p >> 8 & 255) << 1 | inkBit(p & 255) << 2) == want;
    }

    /** 앱 목록 카드 그림의 확인 점(HomeActivity.deckArt). 바쁘면 표식은 나왔는데 카드 그림만 빈 채 찍혀, 다음에 넘길 때도 빈 카드가 보였다. */
    volatile String deckArt = "";
    private int artTries;

    private boolean artDrawn() {
        String art = deckArt;
        WebView w = host.webView();
        if (art.length() == 0 || w == null) return true;
        try {
            String[] p = art.split(";");
            float k = w.getWidth() / Float.parseFloat(p[0]);
            if (inkProbe == null) inkProbe = Bitmap.createBitmap(INK_PX, INK_PX, Bitmap.Config.ARGB_8888);
            for (int i = 1; i < p.length; i++) {
                String[] v = p[i].split(",");
                Canvas c = new Canvas(inkProbe);
                c.translate(INK_PX / 2 - Math.round(Integer.parseInt(v[0]) * k), INK_PX / 2 - Math.round(Integer.parseInt(v[1]) * k));
                w.draw(c);
                int got = inkProbe.getPixel(INK_PX / 2, INK_PX / 2), want = Integer.parseInt(v[2]);
                for (int s = 0; s <= 16; s += 8) {
                    if (Math.abs((got >> s & 255) - (want >> s & 255)) > 14) return false;
                }
            }
        } catch (NumberFormatException e) {
            Log.w(TAG, "deckArt " + art);
        }
        return true;
    }

    private static int inkBit(int v) {
        return v <= 6 || v >= 249 ? 0 : v >= 18 && v <= 30 || v >= 225 && v <= 237 ? 1 : 8;   // 어두운 바탕 0/24, 밝은 바탕 255/231
    }

    /** 표식이 아직 옛 번호면 60ms 뒤 again 을 다시 부르고 true. 1.2초를 넘기면 그냥 찍게 둔다(부드러운 넘김이 아예 꺼지지 않게). */
    private boolean waitInk(Runnable again) {
        if (inkDrawn()) {
            if (inkTries > 0) Log.i(TAG, "deckCache inkWait=" + inkTries);
            inkTries = 0;
            return false;
        }
        if (++inkTries > INK_TRIES) {
            Log.w(TAG, "deckCache inkMiss");
            inkTries = 0;
            return false;
        }
        if (inkTries == 1 || (inkTries & 3) == 0) {
            WebView w = host.webView();
            if (w != null) w.invalidate();
        }
        ui.postDelayed(again, 60L);
        return true;
    }

    private boolean capturePageNow(String page) {
        WebView w = host.webView();
        if (w == null || deckW <= 64 || deckH <= 64 || w.getWidth() <= 0 || w.getHeight() <= 0) return false;
        if (lingering || (webSliding() && !peeking)) return false;   // 웹에는 아직 다른 쪽이 떠 있다: 지금 찍으면 그 그림이 이 쪽 그림으로 남는다
        long t0 = SystemClock.uptimeMillis();
        if (capW != w.getWidth() || capH != w.getHeight()) {
            capW = w.getWidth();
            capH = w.getHeight();
        }
        final String key = STANDBY.equals(page) && peeking ? STANDBY_CLEAN : page;
        // 원자적 교체: 기존 캐시 비트맵이 있으면 새 비트맵에 그려 넣은 뒤 한 번에 교체해 공백·tear 방지
        Bitmap prev = cache.get(key);
        Bitmap bmp = allocateFreshBitmap();
        if (bmp == null) return false;
        try {
            // 바로 565 로 그리면 색이 깎여(29→24) 손을 대는 순간 카드가 어두워지고 사진에 띠가 진다 → 원색으로 그린 뒤 디더링해 옮긴다.
            Canvas c = new Canvas(scratch(capW, capH));
            c.drawColor(bgColor);
            w.draw(c);
            if (deckInk != 0) c.drawBitmap(scratch, inkSrc, inkDst, null);   // 표식은 옆 색으로 덮는다
            new Canvas(bmp).drawBitmap(scratch, 0f, 0f, ditherPaint);
            if ("home".equals(page)) {
                if (peeking) host.drawIdleMap(new Canvas(bmp), true);   // 다른 쪽에 있어 지도가 숨은 채 찍는다
                else blitLiveMap2dInto(bmp);
            }
            cache.put(key, bmp);
            dirtyPages.remove(page);
            if ("home".equals(page)) homeStale = homeContentStale = false;
            if (prev != null && prev != bmp) {
                if (isActive() || peeking) deferredRecycle.add(prev);
                else keepSpare(prev);
            }
            evictIfNeeded(key);
            long dt = SystemClock.uptimeMillis() - t0;
            Log.i(TAG, "deckCache cap page=" + key + " ms=" + dt + " size=" + capW + "x" + capH);
            return true;
        } catch (RuntimeException | OutOfMemoryError e) {
            safeRecycle(bmp);
            Log.w(TAG, "capture failed page=" + page + ": " + e);
            return false;
        }
    }

    /** 켜질 때 덮을 뼈대용으로 지금 홈을 한 장 새로 그린다(부른 쪽이 지운다). 바쁘면 null. */
    Bitmap captureForBoot() {
        WebView w = host.webView();
        if (w == null || w.getWidth() <= 0 || w.getHeight() <= 0 || !canSwipe || !bootPrewarmDone || isActive() || peeking || lingering
                || held || heldTo >= 0 || webSliding() || !"home".equals(currentPage) || !"home".equals(webCommittedPage)) return null;
        try {
            Bitmap b = Bitmap.createBitmap(w.getWidth(), w.getHeight(), Bitmap.Config.ARGB_8888);
            b.setHasAlpha(false);
            Canvas c = new Canvas(b);
            c.drawColor(bgColor);
            w.draw(c);
            if (deckInk != 0) c.drawBitmap(b, inkSrc, inkDst, null);
            return b;
        } catch (RuntimeException | OutOfMemoryError e) {
            Log.w(TAG, "boot capture failed: " + e);
            return null;
        }
    }

    /** 1.0.247: 상세 화면 진입 덮개(DetailTransitionCover)가 재사용할 수 있는 깨끗한 현재 덱 페이지 비트맵. */
    Bitmap cachedBitmapForDetail(String fromPage) {
        if (fromPage == null || fromPage.isEmpty() || !fromPage.equals(currentPage)) return null;
        if (isActive() || peeking || lingering || webSliding()) return null;
        if (dirtyPages.contains(fromPage)) return null;
        if ("home".equals(fromPage) && homeStale) return null;
        return getValidBitmap(fromPage);
    }

    /** 원색으로 먼저 그려 보는 자리. 상세 화면 전환 덮개도 같은 자리를 빌려 쓴다(메모리를 더 잡지 않게). */
    Bitmap scratch(int w, int h) {
        if (scratch == null || scratch.isRecycled() || scratch.getWidth() != w || scratch.getHeight() != h) {
            safeRecycle(scratch);
            scratch = null;
            scratch = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            scratch.setHasAlpha(false);
        }
        return scratch;
    }

    private void blitLiveMap2dInto(Bitmap homeBmp) {
        if (homeBmp == null || homeBmp.isRecycled() || !host.isMap2dVisible()) return;
        FrameLayout slot = host.mapSlotView();
        if (slot == null || slot.getVisibility() != View.VISIBLE || slot.getWidth() <= 0 || slot.getHeight() <= 0) return;
        int rx = host.mapAbsX();
        int ry = host.mapAbsY();
        Canvas c = new Canvas(homeBmp);
        c.save();
        c.translate(rx, ry);
        c.clipRect(0, 0, slot.getWidth(), slot.getHeight());
        slot.draw(c);
        c.restore();
    }

    /** 다른 쪽에 있는 동안 지도만 새로 그려 넣는다(홈 그림을 통째로 다시 찍지 않는다). */
    void refreshIdleMap() {
        if (isActive() || peeking || "home".equals(currentPage)) return;
        Bitmap home = getValidBitmap("home");
        if (home == null) return;
        long t0 = SystemClock.uptimeMillis();
        if (host.drawIdleMap(new Canvas(home), false)) Log.i(TAG, "idleMap ms=" + (SystemClock.uptimeMillis() - t0));
    }

    private void scheduleBootPrewarm(long delayMs) {
        if (bootPrewarmDone || !canSwipe || isActive() || peeking) return;
        ui.removeCallbacks(bootPrewarmTask);
        ui.postDelayed(bootPrewarmTask, delayMs);
    }

    private final Runnable bootPrewarmTask = new Runnable() {
        @Override public void run() {
            if (bootPrewarmDone || !canSwipe || isActive() || peeking || !host.isActivityActive()) return;
            if (lingering) { ui.postDelayed(this, 120L); return; }
            if (host.isTouching() || webSliding()) { ui.postDelayed(this, 200L); return; }
            if (!host.isPageReady()) { ui.postDelayed(this, 40L); return; }
            if (host.bootCoverBusy(held || heldTo >= 0)) { ui.postDelayed(this, 40L); return; }
            if (waitInk(this)) return;
            // 화면 전체를 덮으므로 상단 시계까지 지금 모습이어야 한다. 방금 깨끗하게 찍어 둔 그림이 있으면 재사용한다.
            Bitmap c = (!dirtyPages.contains(currentPage) && !("home".equals(currentPage) && homeStale))
                ? getValidBitmap(currentPage) : null;
            if (c == null) {
                if (!capturePageNow(currentPage)) return;
                c = cache.get(currentPage);
            }
            fillPeekQueue();
            if (peekQueue.isEmpty() || c == null) {
                bootPrewarmDone = true;
                host.bootCaptured();
                if (held || heldTo >= 0) useHeld();
                return;
            }
            beginPeek(c);
            host.bootCaptured();
            if (held || heldTo >= 0) useHeld();
        }
    };

    private void fillPeekQueue() {
        peekQueue.clear();
        // 현재 페이지 양옆부터 우선순위로 1회 일괄 수집(같은 거리면 홈 쪽을 먼저: 가장 자주 돌아가는 쪽)
        int curIdx = pages.indexOf(currentPage);
        int toHome = pages.indexOf("home") < curIdx ? -1 : 1;
        for (int dist = 1; dist < pages.size(); dist++) {
            for (int side = 0; side < 2; side++) {
                int i = curIdx + (side == 0 ? toHome : -toHome) * dist;
                if (i < 0 || i >= pages.size()) continue;
                String p = pages.get(i);
                if (needsPeek(p) && peekQueue.size() < MAX_CACHED_PAGES - 1) peekQueue.add(p);
            }
        }
    }

    private boolean needsPeek(String page) {
        return STANDBY.equals(page) ? !cache.containsKey(STANDBY_CLEAN) : getValidBitmap(page) == null;
    }

    private void beginPeek(Bitmap coverBmp) {
        ui.removeCallbacks(lingerEnd);
        lingering = false;
        peeking = true;
        peekCoverBmp = coverBmp;
        if (!showCover()) {
            peeking = false;
            peekCoverBmp = null;
            peekQueue.clear();
            return;
        }
        redraw();
        // 덮는 창이 실제로 화면에 나온 다음에 WebView 를 바꾼다(사진·테두리가 비치지 않게).
        final int gen = ++peekSeq;
        Choreographer.getInstance().postFrameCallbackDelayed(new Choreographer.FrameCallback() {
            @Override public void doFrame(long t) {
                if (peeking && peekSeq == gen) startNextQueuedPeek();
            }
        }, 60L);
    }

    private void startNextQueuedPeek() {
        if (!peeking) return;
        if (peekQueue.isEmpty()) {
            bootPrewarmDone = true;
            host.onNativePeekRequest("", false, peekSeq);
            return;
        }
        peekPage = peekQueue.remove(0);
        inkTries = artTries = 0;
        deckArt = "";
        peekSeq++;
        ui.removeCallbacks(peekTimeout);
        ui.postDelayed(peekTimeout, PEEK_TIMEOUT_MS);
        host.onNativePeekRequest(peekPage, true, peekSeq);
    }

    void onDeckPeekReady(final String page, final int seq) {
        if (!peeking || seq != peekSeq || page == null || !page.equals(peekPage)) return;
        if (waitInk(new Runnable() {
            @Override public void run() { onDeckPeekReady(page, seq); }
        })) return;
        ui.removeCallbacks(peekTimeout);
        if (!artDrawn()) {
            Log.i(TAG, "deckCache artMiss=" + ++artTries + " page=" + page);
            if (artTries == 1) {          // 한 박자 늦은 것일 수 있다
                ui.postDelayed(peekTimeout, PEEK_TIMEOUT_MS);
                ui.postDelayed(new Runnable() { @Override public void run() { onDeckPeekReady(page, seq); } }, 80L);
                return;
            }
            if (artTries == 2) {          // 카드 그림을 다시 그리게 한다
                ui.postDelayed(peekTimeout, PEEK_TIMEOUT_MS);
                host.onNativePeekRequest(page, true, seq);
                return;
            }
        }
        capturePageNow(page);
        if (artTries > 2) dirtyPages.add(page);   // 끝내 못 봤으면 일단 쓰고, 그 쪽에 도착했을 때 다시 찍는다
        if ((held || heldTo >= 0) && useHeld()) return;
        if (!peekQueue.isEmpty()) {
            startNextQueuedPeek();
        } else {
            bootPrewarmDone = true;
            ui.postDelayed(peekTimeout, PEEK_TIMEOUT_MS);
            host.onNativePeekRequest(page, false, peekSeq);
        }
    }

    private final Runnable lingerEnd = new Runnable() {
        @Override public void run() {
            if (!lingering) return;
            lingering = false;
            if (!isActive() && !peeking) {
                peekCoverBmp = null;
                hideOverlayKeepWarm();
                if (heldTapValid && canSwipe && host.isActivityActive()) replayHeldTap();
                else if (held || heldTo >= 0) useHeld();
            }
            heldTapValid = false;
        }
    };

    void onDeckPeekRestored(final int seq) {
        if ((lingering || peeking) && seq == peekSeq && waitInk(new Runnable() {
            @Override public void run() { onDeckPeekRestored(seq); }
        })) return;
        if (lingering && seq == peekSeq) {
            ui.removeCallbacks(lingerEnd);
            lingerEnd.run();
            return;
        }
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
        scheduleHomeRefresh();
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
        // 글꼴·테마 때문에 그림을 다시 찍는 것이면 손짓은 그대로 붙들고 새 그림을 기다린다.
        boolean keepHeld = why.startsWith("invalidate") && (held || heldTo >= 0);
        final String heldPage = !keepHeld && heldTo >= 0 && heldTo < pages.size() && !"slide".equals(why) ? pages.get(heldTo) : null;
        if (!keepHeld) clearHeld();
        if (!"touch".equals(why)) heldTapValid = false;
        peeking = false;
        peekPage = "";
        peekQueue.clear();
        currentDirtyDuringPeek = false;
        Log.i(TAG, "deckCache abortPeek why=" + why + " page=" + pg);
        host.onNativePeekRequest(pg, false, seq);
        // 그림을 끝내 못 얻었으면 예전처럼 웹이 넘긴다(손짓이 사라지지 않게).
        if (heldPage != null && canSwipe && host.isActivityActive()) host.onEnsureDeckPage(currentPage, heldPage);
        if ("touch".equals(why) || "held-late".equals(why) || "timeout".equals(why) || "trim".equals(why) || why.startsWith("invalidate")) {
            // 바로 걷으면 찍던 중인 화면(사진 등)이 한순간 비친다.
            lingering = true;
            ui.removeCallbacks(lingerEnd);
            // 원래 화면이 돌아오면 onDeckPeekRestored 가 바로 걷는다. 이 시간은 그 소식이 끝내 안 올 때만 쓴다
            // (0.45초로는 웹이 바쁠 때 모자라 찍던 홈이 번쩍 보인 뒤 다시 대기 화면이 나왔다).
            ui.postDelayed(lingerEnd, 1600L);
        } else {
            peekCoverBmp = null;
            hideOverlayKeepWarm();
        }
        if (!bootPrewarmDone && canSwipe && host.isActivityActive()
                && ("touch".equals(why) || "timeout".equals(why) || "held-late".equals(why))) {
            scheduleBootPrewarm(700L);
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

    private boolean showCover() {
        WebView w = host.webView();
        if (w == null || w.getWidth() <= 0 || w.getHeight() <= 0) return false;
        if (!coverAdded) {
            IBinder token = activity.getWindow() != null && activity.getWindow().getDecorView() != null
                    ? activity.getWindow().getDecorView().getWindowToken() : null;
            if (token == null) return false;
            if (cover == null) cover = new CoverView();
            WindowManager.LayoutParams p = new WindowManager.LayoutParams(
                    w.getWidth(), w.getHeight(), 0, 0,
                    WindowManager.LayoutParams.TYPE_APPLICATION_PANEL,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                            | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                    PixelFormat.RGB_565);
            p.gravity = Gravity.TOP | Gravity.LEFT;
            p.token = token;
            p.windowAnimations = 0;
            p.setTitle("K8HomeSwipeCover");
            try {
                wm.addView(cover, p);
                coverAdded = true;
            } catch (RuntimeException e) {
                Log.w(TAG, "cover addView failed: " + e);
                return false;
            }
        }
        if (cover.getVisibility() != View.VISIBLE) cover.setVisibility(View.VISIBLE);
        coverVisible = true;
        quietBelow(true);
        return true;
    }

    private boolean inCoverZone() {
        return !pages.isEmpty() && STANDBY.equals(pages.get(0)) && scrollX < deckW;
    }

    private void redraw() {
        if (!coverVisible && winVisible && inCoverZone() && showCover()) {
            // 앱 목록에서 홈을 지나 대기 화면까지 이어 민 경우: 덮개가 나온 뒤 덱 창을 걷는다(덱 창이 위에 있으면 홈 그림이 남는다).
            ui.removeCallbacks(dropDeckWindow);
            ui.postDelayed(dropDeckWindow, 50L);
        }
        if (coverVisible && cover != null) cover.invalidate();
        if (winVisible && view != null) view.invalidate();
    }

    private final Runnable dropDeckWindow = new Runnable() {
        @Override public void run() {
            if (!coverVisible || !winVisible) return;
            winVisible = false;
            if (view != null) view.setVisibility(View.INVISIBLE);
        }
    };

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
        quietBelow(true);
    }

    /**
     * 밀고 있는 동안 덮개 밑의 웹 화면(시계·흐르는 글자)이 다시 그려지면 한 번에 50~130ms 씩 화면 스레드를 막아 넘김이 뚝 끊겼다.
     * 가려져 안 보이는 그리기이므로 손가락이 움직이고 자리 잡는 동안만 미룬다(미룬 그리기는 끝나면 저절로 이어진다).
     */
    private final ViewTreeObserver.OnPreDrawListener holdBelow = new ViewTreeObserver.OnPreDrawListener() {
        @Override public boolean onPreDraw() {
            return !((winVisible || coverVisible) && (dragging || settling || graceWaiting));
        }
    };
    private View quietRoot;

    private void quietBelow(boolean on) {
        if (on == (quietRoot != null)) return;
        if (on) {
            quietRoot = activity.getWindow().getDecorView();
            quietRoot.getViewTreeObserver().addOnPreDrawListener(holdBelow);
        } else {
            quietRoot.getViewTreeObserver().removeOnPreDrawListener(holdBelow);
            quietRoot = null;
        }
    }

    private void hideOverlayKeepWarm() {
        winVisible = false;
        coverVisible = false;
        lingering = false;
        quietBelow(false);
        ui.removeCallbacks(dropDeckWindow);
        if (coverAdded && cover != null && cover.getVisibility() != View.INVISIBLE) cover.setVisibility(View.INVISIBLE);
        if (winAdded && view != null && view.getVisibility() != View.INVISIBLE) {
            view.setVisibility(View.INVISIBLE);
        }
    }

    private void detachWindowNow() {
        winVisible = false;
        coverVisible = false;
        quietBelow(false);
        if (coverAdded && cover != null) {
            try { wm.removeViewImmediate(cover); } catch (RuntimeException ignored) { }
            coverAdded = false;
        }
        if (winAdded && view != null) {
            try { wm.removeViewImmediate(view); } catch (RuntimeException ignored) { }
            winAdded = false;
        }
    }

    // ---- Bitmap pool helpers ----

    private Bitmap getValidBitmap(String page) {
        if (page == null) return null;
        if (STANDBY.equals(page)) {
            // 대기 화면에 머무는 중이면 글자까지 있는 그림, 들어오는 중이면 글자 없는 그림
            boolean on = !enterClean && STANDBY.equals(webCommittedPage);
            Bitmap b = validOrDrop(on ? STANDBY : STANDBY_CLEAN);
            return b != null ? b : validOrDrop(on ? STANDBY_CLEAN : STANDBY);
        }
        return validOrDrop(page);
    }

    private Bitmap validOrDrop(String key) {
        Bitmap b = cache.get(key);
        if (b != null && !b.isRecycled() && b.getWidth() == capW && b.getHeight() == capH) return b;
        if (b != null) {
            cache.remove(key);
            safeRecycle(b);
        }
        return null;
    }

    private Bitmap allocateFreshBitmap() {
        Bitmap s = spare;
        spare = null;
        if (s != null && !s.isRecycled() && s.getWidth() == capW && s.getHeight() == capH) return s;
        safeRecycle(s);
        try {
            return Bitmap.createBitmap(capW, capH, Bitmap.Config.RGB_565);
        } catch (OutOfMemoryError oom) {
            clearCache();
            try {
                return Bitmap.createBitmap(capW, capH, Bitmap.Config.RGB_565);
            } catch (OutOfMemoryError oom2) {
                return null;
            }
        }
    }

    /** 밀려난 그림 한 장은 다음 찍기에 다시 쓴다(2.7MB 를 매번 새로 잡으면 차에서 GC 로 멈칫한다). */
    private void keepSpare(Bitmap b) {
        if (spare == null || spare.isRecycled()) spare = b;
        else safeRecycle(b);
    }

    private void flushDeferredRecycles() {
        if (deferredRecycle.isEmpty()) return;
        for (int i = 0; i < deferredRecycle.size(); i++) {
            keepSpare(deferredRecycle.get(i));
        }
        deferredRecycle.clear();
    }

    private void evictIfNeeded(String keepPage) {
        while (cache.size() > MAX_CACHED_PAGES) {
            String victim = null;
            for (String k : cache.keySet()) {
                if (!k.equals(keepPage) && !k.equals(currentPage) && !k.equals(STANDBY_CLEAN) && !k.equals("home")) { victim = k; break; }
            }
            if (victim == null) break;
            safeRecycle(cache.remove(victim));
        }
    }

    private void clearCache() {
        for (Bitmap b : cache.values()) safeRecycle(b);
        cache.clear();
        safeRecycle(scratch);
        scratch = null;
        dirtyPages.clear();
        flushDeferredRecycles();
        safeRecycle(spare);
        spare = null;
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
            markFrame();
            canvas.drawColor(bgColor);
            if (inCoverZone()) {
                canvas.translate(-deckL, -deckT);
                drawCoverZone(canvas, capW, capH, paint);
                drawCallBanner(canvas, 0, 0);
                return;
            }
            drawSlidingDeck(canvas, 0, 0, paint);
            drawCallBanner(canvas, deckL, deckT);
        }
    }

    // 손을 뗀 뒤 미끄러지는 동안 실제 그린 간격(실차 로그로 끊김을 확인하려고 한 번 넘길 때 한 줄만 남긴다).
    private int frameN, frameDrop;
    private long frameLastNs, frameMaxNs, frameSumNs;

    private void markFrame() {
        if (!settling) { frameLastNs = 0L; return; }
        long now = System.nanoTime();
        if (frameLastNs != 0L) {
            long d = now - frameLastNs;
            frameN++;
            frameSumNs += d;
            if (d > frameMaxNs) frameMaxNs = d;
            if (d > 34000000L) frameDrop++;
        }
        frameLastNs = now;
    }

    private void logFrames(String landed) {
        if (frameN > 0) {
            Log.i(TAG, "swipe to=" + landed + " frames=" + frameN + " avgMs=" + (frameSumNs / frameN / 100000L) / 10f
                    + " maxMs=" + (frameMaxNs / 100000L) / 10f + " drop=" + frameDrop + (coverVisible ? " cover" : ""));
        }
        frameN = frameDrop = 0;
        frameLastNs = frameMaxNs = frameSumNs = 0L;
    }

    private Bitmap bannerBmp;
    private boolean bannerDirty = true;

    /** 통화 배너는 홈 화면 창 안에 있어 덮개가 가렸다(통화 중에 밀거나 그림을 준비하는 동안 배너가 사라졌다 나타남) → 제자리에 다시 그린다. */
    private void drawCallBanner(Canvas canvas, int ox, int oy) {
        View b = host.callBanner();
        if (b == null || b.getWidth() <= 0 || b.getHeight() <= 0) return;
        if (bannerDirty || bannerBmp == null || bannerBmp.getWidth() != b.getWidth() || bannerBmp.getHeight() != b.getHeight()) {
            try {
                if (bannerBmp == null || bannerBmp.getWidth() != b.getWidth() || bannerBmp.getHeight() != b.getHeight()) {
                    bannerBmp = Bitmap.createBitmap(b.getWidth(), b.getHeight(), Bitmap.Config.ARGB_8888);
                } else {
                    bannerBmp.eraseColor(0);
                }
                b.draw(new Canvas(bannerBmp));
                bannerDirty = false;
            } catch (OutOfMemoryError e) {
                bannerBmp = null;
                return;
            }
        }
        canvas.drawBitmap(bannerBmp, b.getLeft() - ox, b.getTop() - oy, null);
    }

    /** 배너가 뜨거나 내려가거나 통화 시간이 바뀌었다. */
    void onCallBannerChanged() {
        bannerDirty = true;
        if (host.callBanner() == null) bannerBmp = null;
        if (coverVisible || winVisible) redraw();
    }

    private final Rect srcRect = new Rect();
    private final Rect dstRect = new Rect();

    /** 덱 영역만 옆으로 민다. ox, oy = 이 캔버스에서 덱이 시작하는 자리. */
    private void drawSlidingDeck(Canvas canvas, int ox, int oy, Paint paint) {
        if (deckW <= 0 || pages.isEmpty()) return;
        float sx = Math.round(scrollX);
        int first = Math.max(0, (int) Math.floor(sx / (float) deckW));
        int last = Math.min(pages.size() - 1, (int) Math.ceil(sx / (float) deckW));
        srcRect.set(deckL, deckT, deckL + deckW, deckT + deckH);
        for (int i = first; i <= last; i++) {
            Bitmap b = getValidBitmap(pages.get(i));
            if (b == null) continue;
            int left = ox + Math.round(i * (float) deckW - sx);
            dstRect.set(left, oy, left + deckW, oy + deckH);
            canvas.drawBitmap(b, srcRect, dstRect, paint);
        }
    }

    /** 대기 화면은 제자리, 홈은 그 위로 밀려 나가고 들어온다. */
    private void drawCoverZone(Canvas canvas, int w, int h, Paint paint) {
        Bitmap home = getValidBitmap("home");
        Bitmap st = getValidBitmap(STANDBY);
        if (st != null) canvas.drawBitmap(st, 0f, 0f, paint); else canvas.drawColor(bgColor);
        int b = Math.round((1f - Math.max(0f, scrollX) / (float) deckW) * w);
        if (home == null || b >= w) return;
        canvas.save();
        canvas.clipRect(b, 0, w, h);
        canvas.drawBitmap(home, 0f, 0f, paint);
        canvas.clipRect(b, deckT, w, deckT + deckH);
        canvas.drawBitmap(home, b, 0f, paint);
        canvas.restore();
    }

    /**
     * 화면 전체 창. 대기 화면(사진)은 제자리에 두고 홈이 그 위로 밀려 들어오고 나간다.
     * 덱 위아래 띠(상단바·쪽 표시)는 제자리에서 경계선까지만 보이므로 사진에 이음새나 검은 상자가 없다.
     */
    private final class CoverView extends View {
        private final Paint paint = new Paint();
        private final Paint blendPaint = new Paint();

        CoverView() {
            super(activity);
            paint.setFilterBitmap(false);
            paint.setDither(false);
        }

        @Override protected void onDraw(Canvas canvas) {
            paintCover(canvas);
            drawCallBanner(canvas, 0, 0);
        }

        private void paintCover(Canvas canvas) {
            if (peeking || (lingering && !isActive())) {
                if (peekCoverBmp != null && !peekCoverBmp.isRecycled()) canvas.drawBitmap(peekCoverBmp, 0f, 0f, paint);
                else canvas.drawColor(bgColor);
                return;
            }
            if (blending) {
                Bitmap to = cache.get(STANDBY);
                float t = Math.min(1f, (SystemClock.uptimeMillis() - blendStartMs) / (float) BLEND_MS);
                if (blendFrom != null && !blendFrom.isRecycled()) canvas.drawBitmap(blendFrom, 0f, 0f, paint);
                if (to != null && !to.isRecycled()) {
                    blendPaint.setAlpha(Math.round(255f * t));
                    canvas.drawBitmap(to, 0f, 0f, blendPaint);
                }
                if (t < 1f) postInvalidateOnAnimation();
                else ui.post(new Runnable() { @Override public void run() { endBlend(); } });
                return;
            }
            markFrame();
            Bitmap home = getValidBitmap("home");
            if (inCoverZone()) {
                drawCoverZone(canvas, getWidth(), getHeight(), paint);
                return;
            }
            if (home != null) canvas.drawBitmap(home, 0f, 0f, paint); else canvas.drawColor(bgColor);
            canvas.save();
            canvas.clipRect(deckL, deckT, deckL + deckW, deckT + deckH);
            canvas.drawColor(bgColor);
            drawSlidingDeck(canvas, deckL, deckT, paint);
            canvas.restore();
        }
    }
}
