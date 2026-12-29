package io.github.k8home;

import android.app.ActivityManager;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ResolveInfo;
import android.graphics.PixelFormat;
import android.graphics.Point;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.PowerManager;
import android.util.Log;
import android.view.Gravity;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONObject;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * ccNC keeps two blocks floating in the bottom corners of every detail screen: back / home / menu on
 * the left and the now-playing box on the right. This service draws the same two blocks over stock
 * screens. It hides itself over the theme (which draws its own), launchers, the stock navigation
 * (the navigation row is NavBarService's job) and phone projection or camera screens.
 */
public final class CornerService extends Service {
    private static final String TAG = "K8HomeCorners";
    private static final String PAGE = "file:///android_asset/corners.html";
    private static final long POLL_MS = 400;
    private static final long POLL_HOME_STEADY_MS = 930;
    private static final long POLL_IDLE_MS = 1500;
    private int steadyHomePolls;
    private static final float HEIGHT = 0.125f;
    // Measured on the manual's settings screen: 230 and 234 of 944 px.
    private static final float KEYS_WIDTH = 0.244f;
    private static final float MEDIA_WIDTH = 0.248f;
    private static final String[] HIDDEN_PARTS = {
        "phoneprojection", "carplay", "androidauto",
        "com.google.android.projection", "com.daudio.app.dipo", "carlife", "mirrorlink",
        "camera", "rvm", "avm", "pdw",
        "com.android.launcher3/" // stock 5W menu (AppsMenu) has its own row; HOME may be moved to the theme
    };

    private static volatile CornerService activeService;
    private final Handler handler = new Handler();
    private final Set<String> launchers = new HashSet<String>();
    private WindowManager windows;
    private WebView keys, mediaBox;
    private boolean keysReady, mediaReady, attached;
    private volatile boolean rearView;
    private volatile long rearAt;
    /** 후진 방송이 실제 상태보다 먼저 올 수 있어, 방송 직후의 "카메라 꺼짐"은 믿지 않는다. */
    private static final long REAR_SETTLE_MS = 1500L;
    private volatile int rearSeq;   // 방송이 올 때마다 +1: 그 전에 시작한 조회 결과가 새 상태를 지우지 못하게 한다
    private volatile boolean running;
    private HandlerThread pollThread;
    private Handler pollWorker;
    // Elapsed-time marks; 0 = not shown. A missed close broadcast expires after the limit below.
    private long keyboardAt, voiceAt, navBarRetryAt;
    // 1.0.179 (이슈 #30 개선 1): 내비 ↔ Android Auto 왕복 시 분할화면 상태 기억/고정용 존 추적(0 기타, 1 내비, 2 AA).
    private int lastSplitZone;
    private long lastSplitApplyAt;
    // 하단바 재시작 간격: 3초 → 0.8초(2026-12-01). 음성 인식이 끝나거나 순정이 지도·길안내 시작을 알리면 기다리지 않고 바로 본다.
    private static final long NAV_BAR_RETRY_MS = 800;
    private StockRoute route;
    private final StockRoute.Listener routeListener = new StockRoute.Listener() {
        @Override public void routeChanged(boolean guidanceStarted) {
            if (guidanceStarted) checkNavBarSoon();
        }
    };
    private static final long INPUT_LIMIT_MS = 120000;
    // Stock Korean keyboard and navi keyboard (split screen listens to the same), voice recognition.
    private static final String[] KEYBOARD_SHOW = {"com.android.inputmethod.Korean.action.showwindow", "com.mobis.intent.action.navi_keyboard_show"};
    private static final String[] KEYBOARD_HIDE = {"com.android.inputmethod.Korean.action.hidewindow", "com.mobis.intent.action.navi_keyboard_hide"};
    private static final String[] VOICE_START = {"com.mobis.intent.action.VR_START", "com.hkmc.intent.action.start_dialog_vr"};
    private static final String[] VOICE_END = {"com.mobis.intent.action.VR_FINISH", "com.hkmc.intent.action.end_dialog_vr"};

    private static boolean recent(long at) {
        return at != 0 && android.os.SystemClock.elapsedRealtime() - at < INPUT_LIMIT_MS;
    }

    private static boolean any(String[] list, String action) {
        for (String each : list) if (each.equals(action)) return true;
        return false;
    }
    private StockMedia media = StockMedia.EMPTY;
    private MediaCoverController coverArt;
    private String coverImage = "";
    private boolean coverSearching;
    private boolean needWideBtCover = true;
    private boolean needWideStreamCover = true;

    /** Starts or stops the service to match the setting. */
    static void sync(Context context) {
        Intent intent = new Intent(context, CornerService.class);
        try {
            // 모서리 버튼·내비 하단바·내비/AA 분할 자동 전환 중 하나라도 켜져 있으면 감시 서비스를 유지한다.
            if (ThemePrefs.corners(context) || ThemePrefs.navBar(context) || !"keep".equals(ThemePrefs.navAaSplitMode(context))) {
                context.startService(intent);
            } else {
                context.stopService(intent);
            }
        } catch (RuntimeException failure) {
            Log.w(TAG, "Corner service unavailable", failure);
        }
    }

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (intent == null) return;
            String action = intent.getAction();
            if (StockNavigation.REARVIEW_ON.equals(action) || StockNavigation.REARVIEW_OFF.equals(action)) {
                rearSeq++;
                rearView = StockNavigation.REARVIEW_ON.equals(action);
                if (rearView) rearAt = android.os.SystemClock.elapsedRealtime();
                else scheduleSample(0L);   // 꺼지면 바로 확인해 하단바·분할을 되돌린다
                if (rearView) detach();
                return;
            }
            if (any(KEYBOARD_SHOW, action) || any(KEYBOARD_HIDE, action)) {
                keyboardAt = any(KEYBOARD_SHOW, action) ? android.os.SystemClock.elapsedRealtime() : 0;
                if (keyboardAt != 0) detach();
                return;
            }
            if (any(VOICE_START, action) || any(VOICE_END, action)) {
                voiceAt = any(VOICE_START, action) ? android.os.SystemClock.elapsedRealtime() : 0;
                if (voiceAt != 0) detach();
                else checkNavBarSoon();   // 음성 명령으로 목적지를 고른 뒤 내비가 바로 앞에 온다
                return;
            }
            if (NavBarService.NAVI_SCREEN_CHANGED.equals(action)) {
                if (intent.getIntExtra("screen", -1) == 1) checkNavBarSoon();   // 순정 지도로 돌아옴
                return;
            }
            StockMedia next = media.update(intent.getAction(), intent.getExtras());
            if (next == media) return;
            media = next;
            UsbMusicClient.get(CornerService.this).setClientActive("corner", attached, "usb".equals(media.source));
            boolean isBt = "bt".equals(media.source);
            boolean isStream = StockMedia.isStreaming(media.source);
            boolean isUsb = "usb".equals(media.source);
            boolean isRadio = StationArt.isRadio(media.source);
            if (mediaBox != null && coverArt != null && (isBt || isStream || isUsb || isRadio)) {
                long notBefore = 0;
                if (!media.title.isEmpty() && !media.placeholderTitle) {
                    if (isBt && needWideBtCover) {
                        needWideBtCover = false;
                        notBefore = System.currentTimeMillis() - 600000;
                    } else if (isStream && needWideStreamCover) {
                        needWideStreamCover = false;
                        notBefore = System.currentTimeMillis() - 600000;
                    }
                }
                coverArt.update(media, notBefore);
            } else if (coverArt != null) {
                coverArt.clear();
            }
            pushMedia();
        }
    };

    /** 재시작 대기를 풀고 지금·0.25초·0.7초 뒤에 하단바가 필요한지 본다(내비가 앞에 오는 시점이 조금씩 달라서). */
    private void checkNavBarSoon() {
        if (!running) return;
        steadyHomePolls = 0;
        navBarRetryAt = 0;
        scheduleSample(0L);
        handler.postDelayed(new Runnable() { @Override public void run() { if (running) { navBarRetryAt = 0; scheduleSample(0L); } } }, 240);
        handler.postDelayed(new Runnable() { @Override public void run() { if (running) { navBarRetryAt = 0; scheduleSample(0L); } } }, 690);
    }

    private void scheduleSample(long delayMs) {
        Handler w = pollWorker;
        if (w == null || !running) return;
        w.removeCallbacks(sampleTask);
        if (delayMs > 0L) w.postDelayed(sampleTask, delayMs);
        else w.post(sampleTask);
    }

    /** AMS getRunningTasks(1) + PowerManager.isScreenOn() 은 메인 스레드를 막지 않도록 전용 백그라운드 스레드에서 읽는다. */
    private final Runnable sampleTask = new Runnable() {
        @Override public void run() {
            if (!running) return;
            final boolean cornersOn = ThemePrefs.corners(CornerService.this);
            final boolean navBarOn = ThemePrefs.navBar(CornerService.this);
            final String splitMode = ThemePrefs.navAaSplitMode(CornerService.this);
            if (!cornersOn && !navBarOn && "keep".equals(splitMode)) {
                handler.post(new Runnable() {
                    @Override public void run() {
                        Log.i(TAG, "corners and nav bar off: stop watcher");
                        stopSelf();
                    }
                });
                return;
            }
            final ComponentName top = StockNavigation.foreground(CornerService.this);
            final boolean screen = screenOn();
            OverlayCoordinator.onProjectionStateChanged(screen && OverlayCoordinator.isProjectionComponent(top));
            if (screen && !rearView && !"keep".equals(splitMode) && top != null) {
                syncNavAaSplitOffUi(splitMode, top);
            }
            final boolean onHome = screen && top != null && getPackageName().equals(top.getPackageName());
            if (onHome && !attached && !rearView) {
                if (steadyHomePolls < 4) steadyHomePolls++;
            } else {
                steadyHomePolls = 0;
            }
            // 1.0.201: 어라운드뷰는 REARVIEW_ON 방송 없이 지도 위에 뜬다. 모르고 하단바를 켜면 하단바가 바로 스스로 끝나 0.8초마다
            // 켜고 끄기를 되풀이했다(실차 25초 동안 약 30회). 켜기 직전에만 실제 상태를 여기(배경)에서 본다.
            final int rear = rearSeq;
            final int cutoff = OverlayCoordinator.cutoffSeq();
            final boolean rearSettled = android.os.SystemClock.elapsedRealtime()
                - Math.max(rearAt, OverlayCoordinator.cutoffAt()) >= REAR_SETTLE_MS;
            final boolean wasRear = rearView;
            final boolean blocked = screen && OverlayCoordinator.isSafetyBlocked();
            final boolean camera = (wasRear || blocked || (navBarOn && screen && !NavBarService.sessionActive && StockNavigation.MAP.equals(top)))
                && StockRadio.rearViewOn(CornerService.this);
            handler.post(new Runnable() {
                @Override public void run() {
                    // 조회하는 사이 카메라·화면 꺼짐이 왔으면 이 결과는 낡았다(하단바를 카메라 위에 다시 띄울 수 있다).
                    if (!running || rear != rearSeq || cutoff != OverlayCoordinator.cutoffSeq()) return;
                    // 카메라가 꺼졌는데 안전 차단이 남으면 분할이 순정 화면으로 남는다(어라운드뷰는 끝났다는 방송이 없다).
                    if (blocked && !camera && rearSettled) {
                        OverlayCoordinator.onSafetyCleared("camera-off");
                    }
                    applyPollResult(cornersOn, navBarOn, top, screen, wasRear && rearSettled, camera);
                }
            });
            long nextDelay = (NavBarService.sessionActive && !cornersOn) ? POLL_IDLE_MS
                : (steadyHomePolls >= 3 ? POLL_HOME_STEADY_MS : POLL_MS);
            if (running) scheduleSample(nextDelay);
        }
    };

    /** 1.0.201: 홈을 떠나는 순간. 홈에서는 0.93초마다만 보므로 물리 MAP 버튼으로 내비를 열면 하단바가 늦었다. */
    static void nudge() {
        final CornerService svc = activeService;
        if (svc == null || !svc.running || NavBarService.sessionActive) return;
        svc.steadyHomePolls = 0;
        svc.scheduleSample(130L);
    }

    private void applyPollResult(boolean cornersOn, boolean navBarOn, ComponentName top, boolean screen, boolean wasRear, boolean camera) {
        if (!running) return;
        // 1.0.186: REARVIEW_OFF 방송이 누락되어 rearView 플래그가 고착된 경우 실제 ModeManager 상태로 자동 복구한다.
        if (rearView && wasRear && !camera) {
            rearView = false;
        }
        if (camera || OverlayCoordinator.isSafetyBlocked()) {
            if (attached) detach();
            return;
        }
        // test65: ccNC 하단바는 테마에서 지도를 열 때만 켜져, MAP·NAV 버튼이나 공조 화면에서 내비로 돌아오면 없었다(실차).
        // 순정 지도가 앞인데 하단바가 꺼져 있으면 여기서 켠다.
        long nowMs = android.os.SystemClock.elapsedRealtime();
        if (StockNavigation.MAP.equals(top) && !rearView && !camera && !NavBarService.sessionActive && screen
                && navBarOn && nowMs >= navBarRetryAt
                && nowMs >= Math.max(NavBarService.suppressRestartUntil, NavBarService.homeSuppressUntil)) {   // 일부러 끈 직후·붙이기 실패 반복이면 쉰다
            navBarRetryAt = nowMs + NAV_BAR_RETRY_MS;
            Log.i(TAG, "map in front without nav bar: start it");
            try {
                startService(new Intent(CornerService.this, NavBarService.class).setAction(NavBarService.OPENED_MAP));
            } catch (RuntimeException failure) {
                Log.w(TAG, "nav bar restart failed", failure);
            }
        }
        boolean want = cornersOn && !rearView && !recent(keyboardAt) && !recent(voiceAt)
            && keysReady && mediaReady && screen && allowed(top);
        if (want && !attached) attach();
        else if (!want && attached) detach();
    }

    /** 1.0.179 (이슈 #30 개선 1): 내비(com.mnsoft.navi) ↔ Android Auto(com.google.android.projection.sink) 전환 시 분할 상태 복원/고정. */
    static int splitZoneForPackage(String pkg) {
        if (pkg == null) return 0;
        if ("com.mnsoft.navi".equals(pkg)) return 1;
        if (pkg.startsWith("com.google.android.projection")) return 2;
        return 0;
    }

    private void syncNavAaSplitOffUi(String mode, ComponentName top) {
        if (recent(keyboardAt) || recent(voiceAt) || PopupGuardService.isCallActive(this)) return;
        int zone = splitZoneForPackage(top.getPackageName());
        if (zone == 0) return;
        Object mgr = MediaKeys.splitScreenManager(this);
        if (mgr == null) return;
        Boolean curOn = null;
        try {
            Object raw = mgr.getClass().getMethod("isSplitScreenOn", boolean.class).invoke(mgr, false);
            if (raw instanceof Boolean) curOn = (Boolean) raw;
        } catch (Exception | LinkageError ignored) { }
        long now = android.os.SystemClock.elapsedRealtime();
        if (zone == lastSplitZone) {
            // 같은 화면에 머무는 동안 사용자가 분할을 켜거나 껐다면 remember 모드에 기록한다.
            if ("remember".equals(mode) && curOn != null && now - lastSplitApplyAt > 1800L) {
                if (zone == 1 && ThemePrefs.savedNavSplit(this) != (curOn ? 1 : 0)) {
                    ThemePrefs.setSavedNavSplit(this, curOn);
                } else if (zone == 2 && ThemePrefs.savedAaSplit(this) != (curOn ? 1 : 0)) {
                    ThemePrefs.setSavedAaSplit(this, curOn);
                }
            }
            return;
        }
        int prevZone = lastSplitZone;
        lastSplitZone = zone;
        if (prevZone == 0 || now - lastSplitApplyAt < 1200L) return;
        Boolean desired = null;
        if ("navi-full-aa-split".equals(mode)) {
            desired = Boolean.valueOf(zone == 2);
        } else if ("remember".equals(mode)) {
            int saved = zone == 1 ? ThemePrefs.savedNavSplit(this) : ThemePrefs.savedAaSplit(this);
            if (saved >= 0) desired = Boolean.valueOf(saved == 1);
        }
        if (desired == null || (curOn != null && curOn.equals(desired))) return;
        try {
            mgr.getClass().getMethod("requestSplitScreenOn", boolean.class, boolean.class).invoke(mgr, desired, true);
            lastSplitApplyAt = now;
            Log.i(TAG, "nav-aa split policy (" + mode + ") zone=" + zone + " -> split=" + desired);
        } catch (Exception | LinkageError failure) {
            Log.w(TAG, "nav-aa split apply failed: " + failure.getClass().getSimpleName());
        }
    }

    static void notifyLanguageChanged(Context context) {
        final CornerService svc = activeService;
        if (svc == null || context == null) return;
        final String js = "window.K8I18N && window.K8I18N.setLang('" + ThemePrefs.language(context) + "')";
        svc.handler.post(new Runnable() {
            @Override public void run() {
                if (svc.keys != null && svc.keysReady) svc.keys.evaluateJavascript(js, null);
                if (svc.mediaBox != null && svc.mediaReady) svc.mediaBox.evaluateJavascript(js, null);
            }
        });
    }

    @Override public void onCreate() {
        super.onCreate();
        activeService = this;
        StockMedia.syncModeOwnerFromMode(StockRadio.currentMode(this));
        windows = (WindowManager) getSystemService(WINDOW_SERVICE);
        pollThread = new HandlerThread("k8home-corner-poll");
        pollThread.start();
        pollWorker = new Handler(pollThread.getLooper());
        IntentFilter filter = new IntentFilter();
        StockMedia.addActions(filter);
        filter.addAction(StockNavigation.REARVIEW_ON);
        filter.addAction(StockNavigation.REARVIEW_OFF);
        for (String[] list : new String[][] {KEYBOARD_SHOW, KEYBOARD_HIDE, VOICE_START, VOICE_END}) {
            for (String each : list) filter.addAction(each);
        }
        filter.addAction(NavBarService.NAVI_SCREEN_CHANGED);
        registerReceiver(receiver, filter);
        // 경로 방송 수신을 늘 유지한다: 테마 홈·하단바가 모두 꺼진 틈(음성 명령 중 등)에도 길안내 시작을 놓치지 않게(2026-12-01).
        route = StockRoute.of(this);
        route.startPassive(routeListener);
        Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
        try {
            for (ResolveInfo info : getPackageManager().queryIntentActivities(home, 0)) {
                if (info.activityInfo != null) launchers.add(info.activityInfo.packageName);
            }
        } catch (RuntimeException ignored) { }
        launchers.add(getPackageName());
        if (ThemePrefs.corners(this)) ensureViews();   // 모서리 버튼이 꺼져 있으면(하단바 감시만) 화면을 만들지 않는다(검수: 메모리)
    }

    private void ensureViews() {
        if (coverArt == null) {
            coverArt = new MediaCoverController(this, new BluetoothCoverArt.Listener() {
                @Override public void changed(String image) {
                    coverImage = image;
                    pushMedia();
                }
                @Override public void searching(boolean on) {
                    coverSearching = on;
                    pushMedia();
                }
            });
            coverArt.setUsbMetaListener(new UsbCoverArt.MetaListener() {
                @Override public void onUsbMeta(UsbCoverArt.PlayInfo info) {
                    if (info == null || !"usb".equals(media.source)) return;
                    StockMedia enriched = media.withUsbMetadata(info.title, info.artist, info.album,
                        info.position, info.duration, info.audioId, info.albumId, info.fullPath);
                    if (enriched != media) {
                        media = enriched;
                        coverArt.notifyUsbMetaEnriched(media);
                        pushMedia();
                    }
                }
            });
        }
        if (keys == null) keys = createWebView(true);
        if (mediaBox == null) mediaBox = createWebView(false);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        // 모서리 버튼이 꺼져 있어도 내비 하단바가 켜져 있으면 돈다: 음성 명령·순정 홈·MAP 버튼으로 연 내비에 하단바를 켜는 감시가
        // 이 서비스다. 전엔 모서리 버튼(test65 부터 기본 꺼짐)만 보고 바로 꺼져 그 경로에서 하단바가 없었다(2026-11-30, Neon 검토).
        if (!ThemePrefs.corners(this) && !ThemePrefs.navBar(this)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (ThemePrefs.corners(this) && mediaBox == null) {   // 모서리 버튼을 켜면 그때 만들고 지금 곡 표지를 찾는다
            ensureViews();
            needWideBtCover = true;
            needWideStreamCover = true;
            if ("bt".equals(media.source) || StockMedia.isStreaming(media.source)
                    || "usb".equals(media.source) || StationArt.isRadio(media.source)) {
                long notBefore = !media.title.isEmpty() && !media.placeholderTitle ? System.currentTimeMillis() - 600000 : 0;
                if (notBefore > 0) {
                    if ("bt".equals(media.source)) needWideBtCover = false;
                    else if (StockMedia.isStreaming(media.source)) needWideStreamCover = false;
                }
                if (coverArt != null) coverArt.update(media, notBefore);
            }
        }
        if (!running) {
            running = true;
            sendBroadcast(new Intent(StockMedia.REQUEST));
            scheduleSample(0L);
        }
        return START_STICKY;
    }

    private WebView createWebView(final boolean isKeys) {
        WebView view = new WebView(this);
        WebSettings settings = view.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setTextZoom(100);
        settings.setMinimumFontSize(1);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setAllowFileAccessFromFileURLs(false);
        settings.setAllowUniversalAccessFromFileURLs(false);
        settings.setBlockNetworkLoads(true);
        view.setVerticalScrollBarEnabled(false);
        view.setHorizontalScrollBarEnabled(false);
        view.setBackgroundColor(0x00000000); // the page draws the block with its rounded inner corner
        view.addJavascriptInterface(new Bridge(), "K8Corners");
        view.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView loaded, String url) {
                return true;
            }

            @Override public void onPageFinished(WebView loaded, String url) {
                if (!PAGE.equals(url)) return;
                loaded.evaluateJavascript(
                    "window.K8I18N && window.K8I18N.setLang('" + ThemePrefs.language(CornerService.this) + "');"
                    + "window.K8CornerView.part('" + (isKeys ? "keys" : "media") + "');"
                    + "window.K8CornerView.fit && window.K8CornerView.fit()", null);
                if (isKeys) keysReady = true;
                else {
                    mediaReady = true;
                    sentCover = null;   // 새 페이지: 표지도 다시 보낸다
                    pushMedia();
                }
            }
        });
        view.loadUrl(PAGE);
        return view;
    }

    private final class Bridge {
        @JavascriptInterface public void action(final String action) {
            handler.post(new Runnable() {
                @Override public void run() {
                    if ("cover-failed".equals(action)) { sentCover = null; return; }   // 다음 갱신 때 표지를 다시 보낸다
                    if (attached) handle(action);
                }
            });
        }
    }

    private void handle(String action) {
        // 순정 앱 위 모서리 단추는 홈·지도와 별도 WebView라 터치 효과음도 여기서 요청한다.
        if (ThemePrefs.touchBeep(this)) UiBeep.play(this);
        if ("home".equals(action)) openTheme(false, false);
        else if ("menu".equals(action)) openTheme(true, false);
        else if ("back".equals(action)) {
            if (!previousTask()) openTheme(false, false);
        } else if ("media".equals(action)) {
            // ccNC opens the playing source; with nothing playing it opens the media screen.
            if (media.title.isEmpty() || !StockApps.openPlayer(this, media.source)) openTheme(false, true);
        }
    }

    private void openTheme(boolean apps, boolean mediaPage) {
        try {
            Intent go = new Intent(this, com.android.launcher3.view.Launcher.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(HomeActivity.EXTRA_OPEN_APPS, apps).putExtra(HomeActivity.EXTRA_OPEN_MEDIA, mediaPage);
            startActivity(go, HomeActivity.homeTransitionOptions(this));
            detach();
        } catch (RuntimeException failure) {
            Log.w(TAG, "Theme home unavailable", failure);
        }
    }

    /**
     * A normal app cannot send the BACK key to another app, so the corner back key brings the
     * previously used screen to the front instead. Stock screens keep their own back arrow.
     */
    @SuppressWarnings("deprecation")
    private boolean previousTask() {
        ActivityManager manager = (ActivityManager) getSystemService(ACTIVITY_SERVICE);
        if (manager == null) return false;
        try {
            List<ActivityManager.RunningTaskInfo> tasks = manager.getRunningTasks(2);
            if (tasks.size() < 2) return false;
            manager.moveTaskToFront(tasks.get(1).id, 0);
            return true;
        } catch (RuntimeException failure) {
            Log.w(TAG, "Previous screen unavailable", failure);
            return false;
        }
    }

    /** 프로젝션(안드로이드 오토·카플레이)·카메라·순정 앱메뉴 등 모서리 오버레이를 가려야 하는 화면인지 판정. */
    static boolean isHiddenComponent(String flattenedComponent) {
        if (flattenedComponent == null || flattenedComponent.isEmpty()) return true;
        String lower = flattenedComponent.toLowerCase(java.util.Locale.US);
        for (String part : HIDDEN_PARTS) if (lower.contains(part)) return true;
        return false;
    }

    private boolean allowed(ComponentName top) {
        if (top == null) return false;
        String name = top.getPackageName();
        if (launchers.contains(name) || StockNavigation.PACKAGE.equals(name)) return false;
        return !isHiddenComponent(top.flattenToString());
    }

    private void attach() {
        if (windows == null) return;
        Point size = new Point();
        windows.getDefaultDisplay().getRealSize(size);
        if (size.x <= 0 || size.y <= 0) return;
        int height = Math.round(size.y * HEIGHT);
        try {
            windows.addView(keys, params(Math.round(size.x * KEYS_WIDTH), height, Gravity.LEFT, "K8HomeCornerKeys"));
            try {
                windows.addView(mediaBox, params(Math.round(size.x * MEDIA_WIDTH), height, Gravity.RIGHT, "K8HomeCornerMedia"));
            } catch (RuntimeException failure) {
                windows.removeViewImmediate(keys);
                throw failure;
            }
            attached = true;
            UsbMusicClient.get(this).setClientActive("corner", true, "usb".equals(media.source));
            handler.post(new Runnable() {
                @Override public void run() {
                    if (!attached) return;
                    if (keysReady && keys != null) keys.evaluateJavascript("window.K8CornerView && window.K8CornerView.fit && window.K8CornerView.fit()", null);
                    if (mediaReady && mediaBox != null) mediaBox.evaluateJavascript("window.K8CornerView && window.K8CornerView.fit && window.K8CornerView.fit()", null);
                }
            });
            pushMedia();
        } catch (RuntimeException failure) {
            Log.w(TAG, "overlay window was refused", failure);
        }
    }

    private static WindowManager.LayoutParams params(int width, int height, int side, String title) {
        WindowManager.LayoutParams params = new WindowManager.LayoutParams(width, height,
            WindowManager.LayoutParams.TYPE_PHONE,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.BOTTOM | side;
        params.setTitle(title);
        return params;
    }

    private void detach() {
        if (!attached) return;
        attached = false;
        UsbMusicClient.get(this).setClientActive("corner", false, "usb".equals(media.source));
        for (WebView view : new WebView[] { keys, mediaBox }) {
            try {
                windows.removeViewImmediate(view);
            } catch (RuntimeException ignored) { }
        }
    }

    private String sentCover;   // 이 창에 마지막으로 보낸 표지(null = 아직 안 보냄)

    private void pushMedia() {
        // 안 보이는 동안은 보내지 않는다: 붙을 때(attach) 다시 보낸다. 표지(약 30KB)는 바뀔 때만 보낸다(랙 검토 2026-11-30).
        if (!attached || !mediaReady || mediaBox == null) return;
        boolean hasCoverSrc = "bt".equals(media.source) || "usb".equals(media.source)
            || StockMedia.isStreaming(media.source) || StationArt.isRadio(media.source);
        String cover = hasCoverSrc && !media.title.isEmpty() ? coverImage : "";
        String coverArg = cover.equals(sentCover) ? "null" : quote(cover);
        sentCover = cover;
        mediaBox.evaluateJavascript("window.K8CornerView && window.K8CornerView.media(" + quote(media.title) + ","
            + quote(media.artist.isEmpty() ? media.settings : media.artist) + "," + Boolean.TRUE.equals(media.playing)
            + "," + coverArg + "," + (coverSearching && hasCoverSrc && !media.title.isEmpty()) + "," + quote(media.source) + ")", null);
    }

    @SuppressWarnings("deprecation")
    private boolean screenOn() {
        PowerManager power = (PowerManager) getSystemService(POWER_SERVICE);
        return power != null && power.isScreenOn();
    }

    @Override public void onDestroy() {
        if (activeService == this) activeService = null;
        running = false;
        handler.removeCallbacksAndMessages(null);
        if (pollWorker != null) pollWorker.removeCallbacksAndMessages(null);
        pollWorker = null;
        if (pollThread != null) { pollThread.quit(); pollThread = null; }
        try { unregisterReceiver(receiver); } catch (IllegalArgumentException ignored) { }
        UsbMusicClient.get(this).setClientActive("corner", false, false);
        if (route != null) route.stopPassive(routeListener);
        if (coverArt != null) coverArt.close();
        detach();
        for (WebView view : new WebView[] { keys, mediaBox }) {
            if (view == null) continue;
            view.removeJavascriptInterface("K8Corners");
            view.destroy();
        }
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) {
        return null;
    }

    private static String quote(String value) {
        return WebJs.quote(value);
    }
}
