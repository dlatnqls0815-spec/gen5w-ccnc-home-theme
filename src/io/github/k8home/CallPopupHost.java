package io.github.k8home;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.SystemClock;

/**
 * 1.0.101: 홈 화면에서 순정 전화 수신 팝업 숨기기.
 *
 * K8 분할 위젯 모듈(HMG-API)의 전화 앱 훅(StockPhoneUiProbe)이 0.6초마다 이 제공자에 묻는다.
 * 홈이 앞에 있고 홈 통화 배너를 쓸 수 있으면 hide=true → 훅이 순정 수신 팝업을 투명·터치 통과로 숨기고,
 * 홈 배너의 받기·거절은 훅이 순정 팝업 단추를 대신 누른다(command 1=받기, 2=거절).
 * 홈을 떠나면(내비 등) hide=false → 훅이 순정 팝업을 원래대로 되돌린다(분할 칸 전화 카드가 준비되면 그쪽이 숨김 유지).
 * HMG·분할 모듈이 없으면 아무도 묻지 않으므로 이 클래스는 아무 일도 하지 않는다.
 */
public final class CallPopupHost extends ContentProvider {
    static final String AUTHORITY = "io.github.k8home.callhost";
    private static final long FRESH_MS = 2000L;

    private static volatile boolean homeWants;
    private static volatile boolean naviWants;
    private static volatile long seenAt = -1L;
    private static volatile int seenMask;
    private static volatile long seenSession;
    private static int command;
    private static long commandAt = -1L, commandSession;

    /** 홈 화면이 순정 팝업 대신 자기 배너를 보여 줄 수 있는지(HomeActivity 가 갱신). */
    static void setHomeWants(boolean wants) { homeWants = wants; }

    /** 1.0.131: 내비 화면이 순정 수신 팝업·순정 전화 분할 대신 테마 통화 배너/카드를 보여 줄 수 있는지(NavBarService 가 갱신). */
    static void setNaviWants(boolean wants) { naviWants = wants; }

    /**
     * 1.0.102: HMG K8 분할 모듈의 전화 훅이 살아 있는지(0.6초마다 묻는다 → 2초 안에 물었으면 살아 있음).
     * 없으면 순정 팝업을 숨길 수 없어 테마 통화 배너는 중복이므로 띄우지 않는다. 에뮬레이터는 시험용으로 항상 true.
     */
    static boolean hookLive() {
        if (NavBarService.isEmulator()) return true;
        return hookSeen();
    }

    /** 1.0.103: 에뮬레이터 예외 없이 실제로 훅이 물어왔는지. K8 분할 모듈 1.0.56 의 음성 화면(VoiceSkin)도 같이 켜져 있다는 뜻. */
    static boolean hookSeen() {
        long at = seenAt;
        return at >= 0 && SystemClock.elapsedRealtime() - at <= FRESH_MS;
    }

    /** 1.0.146: HMG 분할 모듈(K8NoticeBridge)이 0.5초마다 살아 있음을 알렸는지(BT 전화 미연결 시에도 VoiceSkin 활성 감지). */
    static boolean splitModuleLive() {
        long at;
        synchronized (CallPopupHost.class) { at = noticeHostAt; }
        return at >= 0 && SystemClock.elapsedRealtime() - at <= 3500L;
    }

    /** 훅이 최근에 물어봤고 순정 수신 팝업에 그 단추가 있는지. */
    static boolean canAct(int action) {
        long now = SystemClock.elapsedRealtime();
        return action >= 1 && action <= 4 && seenAt >= 0 && now - seenAt <= FRESH_MS
            && seenSession > 0 && (seenMask & (1 << (action - 1))) != 0;
    }

    /** 사용자가 홈·내비 통화 배너 단추를 눌렀을 때만. 훅이 받을 수 없으면 false(호출 측 폴백). */
    static boolean request(int action) {
        if ((!homeWants && !naviWants) || !canAct(action)) return false;
        synchronized (CallPopupHost.class) {
            command = action;
            commandAt = SystemClock.elapsedRealtime();
            commandSession = seenSession;
        }
        return true;
    }

    @Override public boolean onCreate() { return true; }

    // ── 1.0.104: K8 분할 모듈(1.0.57~)의 순정 팝업 원천 차단(K8PopupGuard) 상태. 분할 앱(system uid)이 30초마다 알린다. ──
    static final int OSD_STREAM = 1, OSD_USB = 2, OSD_BT = 4, OSD_RADIO = 8, OSD_PROJECTION = 16;
    private static volatile int osdMask;
    private static volatile long osdAt = -1L;

    /** 원천 차단이 걸린 팝업 종류(비트). 90초 넘게 소식이 없으면 0 → 홈이 예전처럼 직접 닫는다. */
    static int osdGuardMask() {
        long at = osdAt;
        return at >= 0 && SystemClock.elapsedRealtime() - at <= 90000L ? osdMask : 0;
    }

    // ── 1.0.105: 순정 알림 → 깃허브(new-gen-theme) 배너. 분할 앱 안의 배너 호스트(K8NoticeBridge)를 여기 등록하고,
    //    알림을 띄우려는 순정 앱(StockNoticeRelay)이 물으면 넘겨준다. 2.5초 넘게 등록이 없으면 안 넘김 → 순정 알림 그대로. ──
    private static final String[] NOTICE_SENDERS = {
        "com.daudio.app.dipo", "com.google.android.projection.sink", "com.hkmc.telematics.service.apps.climate",
        "com.android.vehiclesettings", "com.mobis.voicehandler", "com.android.btsettings", "com.hkmc.bluetooth",
        "com.daudio.app.dvrs", "com.mnsoft.navi", "system_server", "android" };
    private static android.os.ResultReceiver noticeHost;
    private static long noticeHostAt = -1L;

    private Bundle noticeCall(String method, Bundle extras) {
        int uid = Binder.getCallingUid(), pid = Binder.getCallingPid();
        long now = SystemClock.elapsedRealtime();
        if ("notice_host_register".equals(method)) {
            if (uid != android.os.Process.SYSTEM_UID || !isProcess("com.mobis.splitscreen.right", uid, pid)) return null;
            android.os.ResultReceiver next = null;
            try { next = extras == null ? null : (android.os.ResultReceiver) extras.getParcelable("host"); }
            catch (RuntimeException ignored) { }
            synchronized (CallPopupHost.class) { noticeHost = next; noticeHostAt = next == null ? -1L : now; }
            SplitExtension.moduleSpoke(getContext());
            Bundle reply = new Bundle();
            reply.putBoolean("safety_blocked", OverlayCoordinator.isSafetyBlocked());
            reply.putBoolean("call_active", OverlayCoordinator.isCallActive() || PopupGuardService.callActive);
            reply.putBoolean("navi_call_ui", naviWants);
            reply.putInt("navi_night", StockRoute.peekNight(getContext()));
            return reply;
        }
        boolean sender = false;
        for (String name : NOTICE_SENDERS) if (isProcess(name, uid, pid)) { sender = true; break; }
        if (!sender) return null;
        Bundle out = new Bundle();
        synchronized (CallPopupHost.class) {
            if (noticeHost != null && noticeHostAt >= 0 && now - noticeHostAt <= 2500L) out.putParcelable("host", noticeHost);
        }
        return out;
    }

    /** 동기 호출의 Binder PID 로 정확한 앱 프로세스인지 확인(같은 system uid 를 쓰는 앱이 많음). */
    private boolean isProcess(String name, int uid, int pid) {
        if (pid <= 0) return false;
        try {
            if ("system_server".equals(name) || "android".equals(name)) {
                if (uid != android.os.Process.SYSTEM_UID) return false;
                android.app.ActivityManager am = (android.app.ActivityManager) getContext().getSystemService(android.content.Context.ACTIVITY_SERVICE);
                java.util.List<android.app.ActivityManager.RunningAppProcessInfo> list = am == null ? null : am.getRunningAppProcesses();
                if (list != null) for (android.app.ActivityManager.RunningAppProcessInfo p : list) {
                    if (p.pid == pid && p.uid == uid && ("system".equals(p.processName) || "system_server".equals(p.processName) || "android".equals(p.processName))) return true;
                }
                return false;
            }
            if (getContext().getPackageManager().getApplicationInfo(name, 0).uid != uid) return false;
            android.app.ActivityManager am = (android.app.ActivityManager) getContext().getSystemService(android.content.Context.ACTIVITY_SERVICE);
            java.util.List<android.app.ActivityManager.RunningAppProcessInfo> list = am == null ? null : am.getRunningAppProcesses();
            if (list != null) for (android.app.ActivityManager.RunningAppProcessInfo p : list) {
                if (p.pid == pid && p.uid == uid && name.equals(p.processName)) return true;
            }
        } catch (PackageManager.NameNotFoundException | RuntimeException ignored) { }
        return false;
    }

    // ── 1.0.133: HMG 분할화면 열선·통풍 위젯(ClimateCard) 브리지.
    //    기존 검증된 ClimateController(StockCabin) 상태·제어를 12-int 규격으로 중계한다.
    //    분할 패널이 열려 있는 동안만 SCOPE_FULL 구독을 유지하고 5초 무응답·닫힘 시 자동 해제한다. ──
    private static final long CLIMATE_IDLE_MS = 5000L;
    private static final long CLIMATE_SESSION = (System.nanoTime() & Long.MAX_VALUE) | 1L;
    private static final ClimateController.Listener CLIMATE_SUB = new ClimateController.Listener() {
        @Override public void onClimateState(ClimateState state) { }
    };
    private static boolean climateSubscribed;
    private static long climateCmdSeq;
    private static android.os.Handler climateIdleHandler;
    private static android.content.Context climateAppContext;
    private static final Runnable CLIMATE_IDLE_RELEASE = new Runnable() {
        @Override public void run() {
            releaseSplitClimate();
        }
    };

    private boolean isSplitClimateCaller(int uid, int pid) {
        if (uid == android.os.Process.myUid()) return true;
        if (uid == android.os.Process.SYSTEM_UID && isProcess("com.mobis.splitscreen.right", uid, pid)) return true;
        return NavBarService.isEmulator() && isProcess("io.github.k8lab", uid, pid);
    }

    private static void touchSplitClimateLease(android.content.Context context) {
        android.content.Context app = context.getApplicationContext();
        boolean needSubscribe;
        synchronized (CallPopupHost.class) {
            climateAppContext = app;
            if (climateIdleHandler == null) {
                climateIdleHandler = new android.os.Handler(android.os.Looper.getMainLooper());
            }
            climateIdleHandler.removeCallbacks(CLIMATE_IDLE_RELEASE);
            climateIdleHandler.postDelayed(CLIMATE_IDLE_RELEASE, CLIMATE_IDLE_MS);
            needSubscribe = !climateSubscribed;
            climateSubscribed = true;
        }
        if (needSubscribe) {
            ClimateController.get(app).subscribe(ClimateController.SCOPE_FULL, CLIMATE_SUB);
        }
    }

    private static void releaseSplitClimate() {
        android.content.Context app;
        boolean wasSubscribed;
        synchronized (CallPopupHost.class) {
            wasSubscribed = climateSubscribed;
            climateSubscribed = false;
            app = climateAppContext;
            if (climateIdleHandler != null) climateIdleHandler.removeCallbacks(CLIMATE_IDLE_RELEASE);
        }
        if (wasSubscribed && app != null) {
            ClimateController.get(app).unsubscribe(CLIMATE_SUB);
        }
    }

    private Bundle splitMediaCall(String method, Bundle extras) {
        if (!isSplitClimateCaller(Binder.getCallingUid(), Binder.getCallingPid())) return null;
        if ("k8_bt_cover_push".equals(method)) {
            Bundle out = new Bundle();
            out.putBoolean("ok", ingestSplitBtCover(extras));
            return out;
        }
        if ("k8_media_state".equals(method)) {
            int mode = extras == null ? -1 : extras.getInt("mode", -1);
            long knownCover = extras == null ? -1L : extras.getLong("cover_version", -1L);
            return SplitMediaBridge.snapshot(mode, knownCover);
        }
        Bundle out = new Bundle();
        int mode = extras == null ? -1 : extras.getInt("mode", -1);
        int key = extras == null ? 0 : extras.getInt("key", 0);
        out.putBoolean("ok", SplitMediaBridge.dispatchCommand(getContext(), mode, key));
        return out;
    }

    /**
     * 1.0.178 (Claude-2 + Gemini 합동): 부팅 직후 테마가 순정 BT 1회 방송/5초 파일을 놓쳤을 때
     * 순정 SplitScreenHome(v.a.vV)이 메모리에 보관 중인 BT 표지를 분할 모듈이 역방향으로 밀어 넣어
     * CoverStore(메모리+디스크)와 홈·하단바·분할 화면에 즉시 반영한다.
     */
    private boolean ingestSplitBtCover(Bundle extras) {
        if (extras == null || getContext() == null) return false;
        final String title = extras.getString("title", "").trim();
        final String artist = extras.getString("artist", "").trim();
        final byte[] bytes = extras.getByteArray("cover_bytes");
        if (title.isEmpty() || bytes == null || bytes.length < 32 || bytes.length > 512 * 1024) return false;
        final int hash = java.util.Arrays.hashCode(bytes);
        final String dataUrl = "data:image/jpeg;base64," + android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP);
        final android.content.Context app = getContext().getApplicationContext();
        new android.os.Handler(android.os.Looper.getMainLooper()).post(new Runnable() {
            @Override public void run() {
                CoverStore.get(app).put("bt", title, artist, dataUrl, hash, true, null);
                android.util.Log.i("K8HomeCover", "split bt cover ingested len=" + bytes.length + " title=" + title);
            }
        });
        return true;
    }

    private Bundle splitClimateCall(String method, Bundle extras) {
        if (!isSplitClimateCaller(Binder.getCallingUid(), Binder.getCallingPid())) return null;
        Bundle out = new Bundle();
        if ("k8_climate_state".equals(method)) {
            if (extras != null && extras.getBoolean("release", false)) {
                releaseSplitClimate();
                return out;
            }
            touchSplitClimateLease(getContext());
            ClimateController ctrl = ClimateController.get(getContext());
            int[] state = ctrl.latest().toSplitBridgeState();
            if (state == null) {
                ctrl.awaitSample(250L);
                state = ctrl.latest().toSplitBridgeState();
            }
            if (state != null) {
                out.putLong("session", CLIMATE_SESSION);
                out.putIntArray("state", state);
            } else {
                out.putLong("session", 0L);
            }
            return out;
        }
        long session = extras == null ? 0L : extras.getLong("session", 0L);
        int action = extras == null ? 0 : extras.getInt("action", 0);
        if (session != CLIMATE_SESSION || action < 1 || action > 9) {
            out.putLong("sequence", 0L);
            return out;
        }
        touchSplitClimateLease(getContext());
        if (ClimateController.get(getContext()).dispatchSplitSeatAction(action)) {
            long seq;
            synchronized (CallPopupHost.class) { seq = ++climateCmdSeq; }
            out.putLong("sequence", seq);
        } else {
            out.putLong("sequence", 0L);
        }
        return out;
    }

    @Override public Bundle call(String method, String arg, Bundle extras) {
        if ("notice_host_register".equals(method) || "stock_notice_host".equals(method)) return noticeCall(method, extras);
        if ("k8_climate_state".equals(method) || "k8_climate_command".equals(method)) return splitClimateCall(method, extras);
        if ("k8_media_state".equals(method) || "k8_media_command".equals(method) || "k8_bt_cover_push".equals(method)) return splitMediaCall(method, extras);
        if ("overlay_state".equals(method)) {
            Bundle out = new Bundle();
            out.putBoolean("safety_blocked", OverlayCoordinator.isSafetyBlocked());
            out.putBoolean("call_active", OverlayCoordinator.isCallActive() || PopupGuardService.callActive);
            out.putBoolean("navi_call_ui", naviWants);
            out.putInt("navi_night", StockRoute.peekNight(getContext()));
            return out;
        }
        if ("osd_guard".equals(method)) {
            int uid = Binder.getCallingUid();
            if (uid != android.os.Process.SYSTEM_UID && uid != android.os.Process.myUid()) return null;
            osdMask = extras == null ? 0 : extras.getInt("mask", 0);
            osdAt = SystemClock.elapsedRealtime();
            if (osdMask != 0 && uid == android.os.Process.SYSTEM_UID) SplitExtension.moduleSpoke(getContext());
            return new Bundle();
        }
        if (!"phone_popup".equals(method) || !fromPhone(Binder.getCallingUid())) return null;
        if (Binder.getCallingUid() != android.os.Process.myUid()) SplitExtension.moduleSpoke(getContext());
        long now = SystemClock.elapsedRealtime();
        int mask = extras == null ? 0 : extras.getInt("capabilities", 0) & 15;
        long session = extras == null ? 0L : extras.getLong("session", 0L);
        seenAt = now;
        seenMask = session > 0 ? mask : 0;
        seenSession = seenMask == 0 ? 0L : session;
        Bundle out = new Bundle();
        boolean hide = homeWants || naviWants;
        out.putBoolean("hide", hide);
        synchronized (CallPopupHost.class) {
            int next = 0;
            if (hide && command > 0 && commandSession == seenSession && seenSession > 0
                    && now - commandAt <= FRESH_MS && (seenMask & (1 << (command - 1))) != 0) {
                next = command;
            }
            if (next != 0 || commandSession != seenSession || now - commandAt > FRESH_MS) {
                command = 0;
                commandAt = -1L;
            }
            out.putInt("command", next);
        }
        return out;
    }

    private boolean fromPhone(int uid) {
        if (uid == android.os.Process.myUid()) return true;
        try {
            return getContext().getPackageManager().getApplicationInfo("com.hkmc.bluetooth", 0).uid == uid;
        } catch (PackageManager.NameNotFoundException | RuntimeException absent) {
            return false;
        }
    }

    @Override public Cursor query(Uri uri, String[] p, String s, String[] a, String o) { return null; }
    @Override public String getType(Uri uri) { return null; }
    @Override public Uri insert(Uri uri, ContentValues values) { return null; }
    @Override public int delete(Uri uri, String s, String[] a) { return 0; }
    @Override public int update(Uri uri, ContentValues v, String s, String[] a) { return 0; }
}
