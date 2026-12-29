package io.github.k8home;

import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

/**
 * 1.0.112 (Phase 1): 앱 전체 오버레이·팝업의 6단계 공통 Z-order / 안전 양보 조정자.
 *
 * 표준 우선순위(낮은 숫자가 더 높음):
 *   1. P1_SAFETY        : 안전·차량경고 (후방카메라 2035, AVM, 화면 꺼짐)
 *   2. P2_CALL_CRITICAL : 전화·중요알림 (K8HomeCallBanner, K8HomeSplitCall)
 *   3. P3_USER_MODAL    : 사용자 조작 팝업 (공조 시트, 퀵 시트, 미디어 시트, 음성, 경로 팝업)
 *   4. P4_CHROME_BAR    : 상하단바·사이드 공조바 (K8HomeNavBar, K8HomeClimateRail, CornerService)
 *   5. P5_CONTENT_SPLIT : 지도·미디어·분할 (K8HomeSplitPanel, SplitHandle, QuickPull, GuideButton)
 *   6. P6_BACKGROUND    : 홈·내비 앱 본체
 *
 * 핵심 보장:
 *  - K8App.onCreate() 에서 상시 등록하므로 홈 화면(NavBarService 미동작)에서 공조/퀵 시트를 연 채
 *    후방카메라(REARVIEW_ON)·어라운드뷰(CAMERA_VISIBILITY)·화면꺼짐(SCREEN_OFF)이 들어와도 즉시 모두 닫는다.
 *  - 통화 시작 시 P3 사용자 모달·P5 분할을 자동 양보시키고, 통화 중에는 공조/퀵 시트가 전화 배너 위로 올라오지 못하게 막는다.
 *  - 분할 모듈(K8NoticeBridge·VoiceSkin)에도 ACTION_PRIORITY_CHANGED 를 즉시 방송해 500ms 폴링 지연 없이 양보시킨다.
 */
public final class OverlayCoordinator {
    private static final String TAG = "K8Overlay";

    static final int P1_SAFETY = 1;
    static final int P2_CALL_CRITICAL = 2;
    static final int P3_USER_MODAL = 3;
    static final int P4_CHROME_BAR = 4;
    static final int P5_CONTENT_SPLIT = 5;
    static final int P6_BACKGROUND = 6;

    /** 분할 모듈(K8NoticeBridge·VoiceSkin)에 후방·통화 상태 변경을 즉시 알리는 앱 발신 방송. */
    static final String ACTION_PRIORITY_CHANGED = "io.github.k8home.OVERLAY_PRIORITY";
    static final String ACTION_CAMERA_VISIBILITY = "dev.blackr.ccnc.shortcuts.CAMERA_VISIBILITY";

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static Context appContext;
    private static boolean initialized;
    private static volatile boolean safetyBlocked;
    private static volatile boolean callActive;
    private static volatile boolean projectionActive;

    private static final String[] PROJECTION_PARTS = {
        "com.google.android.projection", "com.daudio.app.dipo",
        "phoneprojection", "carplay", "androidauto", "carlife", "mirrorlink"
    };

    private OverlayCoordinator() { }

    static synchronized void init(Context context) {
        if (initialized || context == null) return;
        initialized = true;
        appContext = context.getApplicationContext();
        IntentFilter filter = new IntentFilter();
        filter.addAction(StockNavigation.REARVIEW_ON);
        filter.addAction(Intent.ACTION_SCREEN_OFF);
        filter.addAction(Intent.ACTION_SCREEN_ON);
        filter.addAction(ACTION_CAMERA_VISIBILITY);
        filter.addAction(PopupGuardService.ACTION_CALL_STATE_UPDATED);
        try {
            appContext.registerReceiver(receiver, filter);
        } catch (RuntimeException failure) {
            Log.w(TAG, "safety receiver unavailable", failure);
        }
    }

    private static final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (intent == null) return;
            String action = intent.getAction();
            if (StockNavigation.REARVIEW_ON.equals(action)) {
                onSafetyCutoff("rearview-broadcast");
            } else if (Intent.ACTION_SCREEN_OFF.equals(action)) {
                onSafetyCutoff("screen-off");
            } else if (Intent.ACTION_SCREEN_ON.equals(action)) {
                onSafetyCleared("screen-on");
            } else if (ACTION_CAMERA_VISIBILITY.equals(action)) {
                boolean visible = intent.getBooleanExtra("visible", false)
                    || intent.getBooleanExtra("camera_visible", false);
                if (visible) onSafetyCutoff("camera-visibility");
                else onSafetyCleared("camera-hidden");
            } else if (PopupGuardService.ACTION_CALL_STATE_UPDATED.equals(action)) {
                onCallStateChanged(PopupGuardService.isCallActive(context));
            }
        }
    };

    private static volatile int cutoffSeq;
    private static volatile long cutoffAt;

    public static boolean isSafetyBlocked() { return safetyBlocked; }

    /** 차단이 걸릴 때마다 바뀐다: 그 전에 읽은 "카메라 꺼짐"으로 새 차단을 풀지 않게 비교한다. */
    static int cutoffSeq() { return cutoffSeq; }
    static long cutoffAt() { return cutoffAt; }

    public static boolean isCallActive() { return callActive; }

    public static boolean isProjectionActive() { return projectionActive; }

    public static boolean isHomeTop() { return HomeActivity.isHomeResumed(); }

    public static boolean isProjectionComponent(ComponentName top) {
        if (top == null) return false;
        String pkg = top.getPackageName();
        String cls = top.getClassName();
        String combined = ((pkg == null ? "" : pkg) + "/" + (cls == null ? "" : cls)).toLowerCase(java.util.Locale.US);
        for (int i = 0; i < PROJECTION_PARTS.length; i++) {
            if (combined.contains(PROJECTION_PARTS[i])) return true;
        }
        return false;
    }

    /** Background-thread safe check for Android Auto / Apple CarPlay foreground. */
    public static boolean checkProjectionForeground(Context context) {
        if (projectionActive) return true;
        if (context == null) return false;
        try {
            return isProjectionComponent(StockNavigation.foreground(context));
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    static void onProjectionStateChanged(boolean active) {
        if (projectionActive == active) return;
        projectionActive = active;
        if (active) {
            Log.i(TAG, "projection foreground active (AA/CarPlay): dismissing phone notif banner");
            io.github.k8home.bridge.net.CarBridgeService.dismissNotifOverlay();
        }
    }

    /**
     * P1 안전(후방카메라/AVM/화면꺼짐) 진입 시 홈·내비 구분 없이 모든 P2~P5 오버레이를 원자적으로 닫는다.
     * 어떤 스레드에서 불러도 메인 스레드에서 실행된다.
     */
    static void onSafetyCutoff(final String reason) {
        cutoffAt = android.os.SystemClock.elapsedRealtime();
        cutoffSeq++;
        safetyBlocked = true;
        publishPriority(reason);
        Runnable task = new Runnable() {
            @Override public void run() {
                Log.i(TAG, "P1 safety cutoff (" + reason + "): closing all overlays");
                DriveReports.dismissConsent();
                ClimateSheetService.closeIfShown();
                QuickSheetService.closeIfShown();
                PopupGuardService.dismissBanners();
                io.github.k8home.bridge.net.CarBridgeService.dismissNotifOverlay();
                NavBarService.onSafetyCutoff(reason);
            }
        };
        if (Looper.myLooper() == Looper.getMainLooper()) task.run();
        else MAIN.post(task);
    }

    /** 안전 차단 해제(화면 켜짐·카메라 종료 등). */
    static void onSafetyCleared(String reason) {
        if (!safetyBlocked) return;
        safetyBlocked = false;
        publishPriority(reason);
    }

    /**
     * P2 통화 상태 전이: 통화 시작 시 P3 사용자 조작 팝업(전체/사이드 공조·퀵·미디어·음성·경로)이
     * 전화 배너를 가리지 않도록 즉시 양보시킨다.
     */
    static void onCallStateChanged(final boolean active) {
        boolean changed = (callActive != active);
        callActive = active;
        if (changed) publishPriority(active ? "call-start" : "call-end");
        if (!active) return;
        Runnable task = new Runnable() {
            @Override public void run() {
                DriveReports.dismissConsent();
                ClimateSheetService.closeIfShown();
                QuickSheetService.closeIfShown();
                PopupGuardService.dismissBanners();
                io.github.k8home.bridge.net.CarBridgeService.dismissNotifOverlay();
                NavBarService.onCallModalYield();
            }
        };
        if (Looper.myLooper() == Looper.getMainLooper()) task.run();
        else MAIN.post(task);
    }

    /**
     * P3 모달(공조 시트·퀵 시트)을 새로 띄우기 전에 안전(P1)·통화(P2) 차단 여부를 확인한다.
     * - 후방카메라(StockRadio.rearViewOn) 중에는 절대 열지 않는다.
     * - 통화 중에는 전체 화면 모달이 전화 배너(P2)를 가리지 않도록 차단한다(단, 사용자가 직접 호출할 때도
     *   후방카메라는 최우선 차단, 통화 중에는 전화 배너를 다시 위로 올려 가림을 방지한다).
     */
    static boolean canShowUserModal(Context context) {
        if (context != null && StockRadio.rearViewOn(context)) {
            onSafetyCutoff("modal-blocked-rearview");
            return false;
        }
        // REARVIEW_ON 방송 뒤 이미 카메라가 꺼졌을 수 있으므로 실측 후방 상태가 false 면 차단을 해제한다.
        if (safetyBlocked && context != null && !StockRadio.rearViewOn(context)) {
            safetyBlocked = false;
            publishPriority("rearview-cleared-check");
        }
        return !safetyBlocked;
    }

    /**
     * TYPE_SYSTEM_ERROR(2010) 동일 층에 창을 새로 붙인 뒤 호출한다.
     * 더 높은 우선순위 창이 뒤에 깔리지 않도록 중앙 정책으로 Z-order 를 정렬한다:
     *   P2 전화 배너 > 음성·곡 알림 배너 > P3 공조/퀵 시트 > P3 재생 팝업 > P4 하단바·공조바 > P5 분할.
     * 떠 있는 팝업이 없으면 아무 창도 건드리지 않는다.
     * 메인 스레드에서만 호출한다.
     */
    static void onWindowAttached(int attachedPriority) {
        if (attachedPriority > P3_USER_MODAL && !callActive) {
            NavBarService.bringSheetToFront();
            ClimateSheetService.bringToFront();
            QuickSheetService.bringToFront();
        }
        if (attachedPriority > P2_CALL_CRITICAL && !callActive) {
            PopupGuardService.bringBannersToFront();
            io.github.k8home.bridge.net.CarBridgeService.bringNotifOverlayToFront();
            NavBarService.bringVoiceToFront();
        }
        if (attachedPriority > P2_CALL_CRITICAL && callActive) {
            NavBarService.bringCallBannerToFront();
        }
    }

    private static void publishPriority(String reason) {
        Context c = appContext;
        if (c == null) return;
        try {
            Intent i = new Intent(ACTION_PRIORITY_CHANGED);
            i.putExtra("safety_blocked", safetyBlocked);
            i.putExtra("call_active", callActive);
            i.putExtra("reason", reason == null ? "" : reason);
            c.sendBroadcast(i);
        } catch (RuntimeException ignored) { }
    }
}
