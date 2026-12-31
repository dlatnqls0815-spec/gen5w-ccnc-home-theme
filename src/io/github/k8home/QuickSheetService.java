package io.github.k8home;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.graphics.PixelFormat;
import android.os.Handler;
import android.os.IBinder;
import android.util.Log;
import android.view.Gravity;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import org.json.JSONObject;

/**
 * 순정 내비 화면에서 테마 홈으로 나가지 않고 바로 띄우는 퀵 컨트롤 오버레이 서비스(공조 시트 ClimateSheetService 와 같은 방식).
 * 지도 위 손잡이(NavBarService QcPullView)를 아래로 당기거나 누르면 열린다.
 *
 * 1.0.237(사용자 "상단바 내리는 것도 버벅"): 홈 위쪽을 내릴 때도 이 창을 쓴다.
 * 화면(WebView)은 한가할 때 한 번 만들어 떼어 둔 채 두고(warm), 열 때는 상태만 넣어 붙인다. 내려오고 올라가는 움직임은
 * 시스템이 창째로 옮긴다. 전엔 당길 때마다 페이지를 새로 읽었고, 홈에서는 홈 전체를 다시 그려 중간 장면 없이 뚝 바뀌었다.
 */
public final class QuickSheetService extends Service {
    private static final String TAG = "K8QuickSheet";
    private static final String PAGE = "file:///android_asset/quick_sheet.html";
    static final String OPEN = "io.github.k8home.action.OPEN_QUICK_SHEET";
    private static final String WARM = "io.github.k8home.action.WARM_QUICK_SHEET";
    /** 창이 다 내려온 뒤에 순정 값 갱신을 화면에 넣는다(움직이는 동안 다시 그리지 않게). */
    private static final long SLIDE_MS = 380L;

    private final Handler handler = new Handler();
    private WindowManager windows;
    private WebView web;
    private boolean ready, visible, wantShow, attaching, homeMode;
    private long slideUntil, coldSince;
    private String homeLayout = "";
    private boolean homeSplit;
    private String lastState = "";
    private StockQuickControl quickControl;
    private WindowManager.LayoutParams sheetParams;
    private static QuickSheetService shown;   // 화면에 떠 있을 때만. 메인 스레드에서만 읽고 쓴다
    private static QuickSheetService live;    // 만들어 둔 서비스(떠 있지 않아도). 메인 스레드에서만
    private static volatile boolean homeReady; // 홈이 이 창으로 열어도 되는지(웹 화면이 다 준비됨). JS 스레드에서 읽는다

    /** 홈 화면 쪽: 창에서 누른 것 가운데 홈 웹이 해야 하는 일. */
    interface Home {
        void quickSheetClosed();
        void quickSheetSplit();
        void quickSheetEdit();
    }
    private static Home home;

    /** 한가할 때 미리 만들어 둔다. 이미 있으면 아무것도 하지 않는다. */
    static void warm(Context context) {
        if (live != null && live.web != null) return;
        try {
            context.startService(new Intent(context, QuickSheetService.class).setAction(WARM));
        } catch (RuntimeException failure) {
            Log.w(TAG, "warm failed", failure);
        }
    }

    static boolean readyForHome() { return homeReady; }

    /** 홈 위쪽을 내렸을 때(메인 스레드). layout: {"order":[..],"hidden":[..]}. 못 열면 false → 홈이 예전 방식으로 연다. */
    static boolean openFromHome(Home owner, String layout, boolean split) {
        QuickSheetService s = live;
        if (s == null || s.web == null || !s.ready || s.visible || s.attaching) return false;
        home = owner;
        s.homeMode = true;
        s.homeLayout = layout == null ? "" : layout;
        s.homeSplit = split;
        return s.show();
    }

    /** 홈이 가려지거나 홈·미디어·뒤로 키를 눌렀을 때. 지도 위에서 연 창은 건드리지 않는다. */
    static void closeHomeSheet() {
        QuickSheetService s = shown != null ? shown : live;
        if (s != null && s.homeMode && (s.visible || s.attaching)) s.close();
    }

    /** 1.0.253: 내비에서 홈으로 복귀할 때 지도 위에서 열어 둔 퀵시트를 즉시 닫는다(홈 퀵시트는 건드리지 않음). */
    static void closeNaviSheet() {
        final QuickSheetService s = shown != null ? shown : live;
        if (s == null || s.homeMode || (!s.visible && !s.attaching)) return;
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            s.close();
        } else {
            s.handler.post(new Runnable() {
                @Override public void run() {
                    if (!s.homeMode && (s.visible || s.attaching)) s.close();
                }
            });
        }
    }

    static void forgetHome(Home owner) {
        if (home != owner) return;
        closeHomeSheet();
        home = null;
    }

    /** 메모리가 모자라면 떠 있지 않은 화면을 버린다. 다음에 한가할 때 다시 만든다. */
    static void trimMemory(int level) {
        final QuickSheetService s = live;
        if (s == null || level < android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL
            || level == android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) return;
        s.handler.post(new Runnable() {
            @Override public void run() {
                if (s.visible || s.attaching || s.wantShow) return;
                Log.i(TAG, "warm sheet dropped (memory)");
                s.dropWeb();
                s.stopSelf();
            }
        });
    }

    static void open(Context context) {
        QuickSheetService s = live;
        if (s != null && s.web != null && s.ready) {
            if (!s.visible && !s.attaching) { s.homeMode = false; s.show(); }
            return;
        }
        try {
            context.startService(new Intent(context, QuickSheetService.class).setAction(OPEN));
        } catch (RuntimeException failure) {
            Log.w(TAG, "open failed", failure);
        }
    }

    /** 공조 시트와 마찬가지로 분할 화면 재부착 시 퀵 컨트롤 창이 뒤로 숨지 않게 맨 앞으로 올린다. */
    static void bringToFront() {
        final QuickSheetService s = shown;
        if (s == null || !s.visible || s.web == null || s.sheetParams == null) return;
        try {
            // 자리만 맨 위로: 다시 붙일 때 내려오는 움직임이 또 나오지 않게 잠깐 끈다.
            s.sheetParams.windowAnimations = 0;
            s.windows.updateViewLayout(s.web, s.sheetParams);
            s.windows.removeViewImmediate(s.web);
            s.windows.addView(s.web, s.sheetParams);
        } catch (RuntimeException failure) {
            Log.w(TAG, "sheet re-raise failed", failure);
            s.close();   // 떼어진 채 '열려 있음'으로 남지 않게
            return;
        }
        try {
            s.sheetParams.windowAnimations = R.style.K8QuickSheet;   // 닫을 때는 다시 미끄러지게
            s.windows.updateViewLayout(s.web, s.sheetParams);
        } catch (RuntimeException ignored) { }
    }

    static boolean isShown() {
        QuickSheetService s = shown;
        return s != null && s.visible;
    }

    static void notifyThemeDay(final boolean day) {
        final QuickSheetService s = shown;
        if (s == null) return;
        s.handler.post(new Runnable() {
            @Override public void run() {
                if (s.web != null && s.ready) s.web.evaluateJavascript(dayScript(day), null);
            }
        });
    }

    static void notifyLanguageChanged(Context context) {
        final QuickSheetService s = shown;
        if (s == null || context == null) return;
        final String js = "window.K8I18N && window.K8I18N.setLang('" + ThemePrefs.language(context) + "')";
        s.handler.post(new Runnable() {
            @Override public void run() {
                if (s.web != null && s.ready) s.web.evaluateJavascript(js, null);
            }
        });
    }

    static void notifySplitChanged(final boolean split) {
        final QuickSheetService s = shown;
        if (s == null) return;
        s.handler.post(new Runnable() {
            @Override public void run() {
                if (s.web != null && s.ready) {
                    s.web.evaluateJavascript("window.K8QuickSheet && window.K8QuickSheet.split(" + split + ")", null);
                }
            }
        });
    }

    /** 1.0.108: 후방 카메라·화면 꺼짐 시 떠 있는 퀵 컨트롤 시트를 즉시 닫는다. */
    static void closeIfShown() {
        final QuickSheetService s = shown;
        if (s == null) return;
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            s.close();
        } else {
            s.handler.post(new Runnable() {
                @Override public void run() { s.close(); }
            });
        }
    }

    private static String dayScript(boolean day) {
        return "window.K8QuickSheet && window.K8QuickSheet.day && window.K8QuickSheet.day(" + day + ")";
    }

    @Override public void onCreate() {
        super.onCreate();
        live = this;
        windows = (WindowManager) getSystemService(WINDOW_SERVICE);
        quickControl = new StockQuickControl(this, new StockQuickControl.Listener() {
            @Override public void onStateChanged(final JSONObject state) {
                if (state == null) return;
                final String json = state.toString();
                handler.post(new Runnable() {
                    @Override public void run() {
                        if (!visible || web == null || !ready) return;
                        long wait = slideUntil - android.os.SystemClock.uptimeMillis();
                        if (wait > 0) { handler.postDelayed(this, wait); return; }
                        if (json.equals(lastState)) return;
                        lastState = json;
                        web.evaluateJavascript("window.K8QuickSheet && window.K8QuickSheet.state(" + WebJs.quote(json) + ")", null);
                    }
                });
            }

            @Override public void onFallback(final String feature, final String reason) {
                handler.post(new Runnable() {
                    @Override public void run() {
                        handleFallback(feature, reason);
                    }
                });
            }
        });
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (WARM.equals(action)) {
            if (web == null) build();
        } else if (OPEN.equals(action) && !visible && !attaching) {
            homeMode = false;
            show();
        }
        return START_NOT_STICKY;
    }

    private boolean show() {
        if (!OverlayCoordinator.canShowUserModal(this)) return false;
        ClimateSheetService.closeIfShown();
        NavBarService.closeModals();
        handler.removeCallbacks(park);
        if (web == null) build();
        if (web == null) return false;
        if (!ready) { // 아직 만드는 중: 다 되면 바로 연다
            wantShow = true;
            coldSince = android.os.SystemClock.uptimeMillis();
            handler.removeCallbacks(giveUp);
            handler.postDelayed(giveUp, 4000L);
            return true;
        }
        wantShow = false;
        attaching = true;
        web.onResume();
        if (quickControl != null) quickControl.start();
        JSONObject snap = quickControl != null ? quickControl.snapshot() : null;
        lastState = snap == null ? "" : snap.toString();
        String js = "window.K8QuickSheet.open(" + WebJs.quote(ThemePrefs.language(this)) + "," + ClimateSheetService.themeDay() + ","
            + (homeMode ? homeSplit : NavBarService.currentSplitState()) + "," + (snap == null ? "null" : WebJs.quote(lastState)) + ","
            + homeMode + "," + (homeMode && !homeLayout.isEmpty() ? WebJs.quote(homeLayout) : "null") + ")";
        final int turn = ++openTurn;
        // 넣은 상태가 화면에 반영된 뒤 붙인다. 대답이 늦어도 0.15초 뒤엔 붙인다.
        web.evaluateJavascript(js, new android.webkit.ValueCallback<String>() {
            @Override public void onReceiveValue(String value) { if (turn == openTurn) attachWindow(); }
        });
        handler.postDelayed(new Runnable() { @Override public void run() { if (turn == openTurn) attachWindow(); } }, 150L);
        return true;
    }

    private int openTurn;
    private final Runnable giveUp = new Runnable() {
        @Override public void run() {
            if (!wantShow) return;
            Log.w(TAG, "quick sheet page not ready, dropped");
            wantShow = false;
            dropWeb();
            stopSelf();
        }
    };
    /** 다 올라간 뒤: 끌던 자리를 되돌리고 쉬게 한다. */
    private final Runnable park = new Runnable() {
        @Override public void run() {
            if (visible || attaching || web == null) return;
            web.evaluateJavascript("window.K8QuickSheet && window.K8QuickSheet.reset()", null);
            web.onPause();
        }
    };

    private void attachWindow() {
        if (!attaching || web == null) return;
        attaching = false;
        WindowManager.LayoutParams params = new WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_SYSTEM_ERROR,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED, PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.LEFT;
        params.windowAnimations = R.style.K8QuickSheet;
        params.setTitle("K8HomeQuickSheet");
        try {
            windows.addView(web, params);
        } catch (RuntimeException failure) {
            Log.w(TAG, "sheet window unavailable", failure);
            if (quickControl != null) quickControl.stop();
            tellClosed();
            dropWeb();
            stopSelf();
            return;
        }
        sheetParams = params;
        visible = true;
        shown = this;
        slideUntil = android.os.SystemClock.uptimeMillis() + SLIDE_MS;
        NavBarService.syncPopupEdge();
        OverlayCoordinator.onWindowAttached(OverlayCoordinator.P3_USER_MODAL);
        if (quickControl != null) quickControl.refresh();
    }

    private void tellClosed() {
        Home h = home;
        if (homeMode && h != null) h.quickSheetClosed();
    }

    private void build() {
        ready = false;
        web = new WebView(this);
        WebSettings settings = web.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setTextZoom(100);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setBlockNetworkLoads(true);
        web.setVerticalScrollBarEnabled(false);
        web.setHorizontalScrollBarEnabled(false);
        web.setBackgroundColor(0);
        web.addJavascriptInterface(new Bridge(), "K8Quick");
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView view, String url) { return true; }
            // 1.0.17: 페이지를 못 열면(1.0.16 은 APK 에 quick_sheet.html 이 빠져 오류 화면이 지도를 덮고 안 닫혔다) 바로 닫는다.
            @Override public void onReceivedError(WebView view, int errorCode, String description, String failingUrl) {
                Log.w(TAG, "quick sheet page failed: " + errorCode + " " + description);
                if (view == web) handler.post(new Runnable() { @Override public void run() {
                    if (visible || attaching) close();
                    wantShow = false;
                    dropWeb();
                    stopSelf();
                } });
            }
            @Override public void onPageFinished(WebView view, String url) {
                if (view != web) return;
                ready = true;
                homeReady = true;
                handler.removeCallbacks(giveUp);
                if (wantShow) {
                    Log.i(TAG, "opened cold in " + (android.os.SystemClock.uptimeMillis() - coldSince) + "ms");
                    show();
                } else {
                    view.onPause();
                }
            }
        });
        // 붙이기 전에도 화면 크기로 배치해 둔다(붙일 때 다시 배치하지 않게).
        android.graphics.Point size = new android.graphics.Point();
        windows.getDefaultDisplay().getRealSize(size);
        if (size.x > 0 && size.y > 0) {
            web.measure(android.view.View.MeasureSpec.makeMeasureSpec(size.x, android.view.View.MeasureSpec.EXACTLY),
                android.view.View.MeasureSpec.makeMeasureSpec(size.y, android.view.View.MeasureSpec.EXACTLY));
            web.layout(0, 0, size.x, size.y);
        }
        if (quickControl != null) quickControl.refresh();
        web.loadUrl(PAGE + "?day=" + (ClimateSheetService.themeDay() ? "1" : "0") + "&split=0&lang=" + ThemePrefs.language(this));
    }

    /** 창만 떼고(시스템이 올라가는 움직임을 보여 준다) 화면은 다음을 위해 남겨 둔다. */
    private void close() {
        wantShow = false;
        handler.removeCallbacks(giveUp);
        openTurn++;
        if (!visible && !attaching) return;
        boolean was = visible;
        visible = false;
        attaching = false;
        if (shown == this) shown = null;
        if (quickControl != null) quickControl.stop();
        if (was && web != null) {
            try { windows.removeViewImmediate(web); } catch (IllegalArgumentException ignored) { }
        }
        NavBarService.syncPopupEdge();
        handler.removeCallbacks(park);
        handler.postDelayed(park, 60L);
        tellClosed();
    }

    private void dropWeb() {
        homeReady = false;
        ready = false;
        handler.removeCallbacksAndMessages(null);
        WebView view = web;
        web = null;
        if (view == null) return;
        view.removeJavascriptInterface("K8Quick");
        view.destroy();
    }

    private void handleFallback(String feature, String reason) {
        if (!visible) return;
        Log.i(TAG, "fallback feature=" + feature + " reason=" + reason);
        boolean opened = false;
        if ("displayOff".equals(feature) || "display".equals(feature) || "brightness".equals(feature)) {
            opened = launchStock(StockApps.DISPLAY);
        } else if ("sound".equals(feature) || "naviVoice".equals(feature) || "naviEffect".equals(feature)) {
            opened = launchStock(StockApps.SOUND);
        } else if ("naviMute".equals(feature)) {
            opened = launchStock(StockNavigation.MAP) || launchStock(StockApps.SOUND);
        } else if ("voiceMemo".equals(feature)) {
            opened = launchStock(StockApps.VOICE_MEMO);
        } else if ("rearSleep".equals(feature)) {
            opened = launchStock(StockApps.REAR_CARE) || launchStock(StockApps.SOUND);
        } else if ("wifi".equals(feature)) {
            opened = openWifiSettings();
        }
        if (opened) close();
        else if (reason != null && !reason.isEmpty()) Toast.makeText(this, UiText.t(this, reason), Toast.LENGTH_SHORT).show();
    }

    private boolean launchStock(android.content.ComponentName component) {
        if (component == null) return false;
        try {
            Intent intent = new Intent().setComponent(component)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
            startActivity(intent);
            return true;
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    private boolean openWifiSettings() {
        if (launchStock(StockApps.WIFI_SETTINGS)) return true;
        try {
            Intent intent = new Intent(android.provider.Settings.ACTION_WIFI_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
            return true;
        } catch (RuntimeException ignored) {
            return launchStock(StockApps.GENERAL);
        }
    }

    private final class Bridge {
        @JavascriptInterface public void close() {
            handler.post(new Runnable() { @Override public void run() { QuickSheetService.this.close(); } });
        }
        /** 상단 "버그 기록". 시트가 닫힌 뒤 배경에서 처리한다. */
        @JavascriptInterface public void bugMark() {
            Trace.act(homeMode ? "홈 퀵 컨트롤" : "지도 퀵 컨트롤", "bug-mark");
            BugMark.report(QuickSheetService.this, homeMode ? "home" : "map", null);
        }
        @JavascriptInterface public void beep() {
            if (ThemePrefs.touchBeep(QuickSheetService.this)) UiBeep.play(QuickSheetService.this);
        }
        @JavascriptInterface public void displayOff() {
            if (quickControl != null) quickControl.turnDisplayOff();
        }
        @JavascriptInterface public void toggleSplit() {
            handler.post(new Runnable() {
                @Override public void run() {
                    Home h = home;
                    if (homeMode && h != null) h.quickSheetSplit();
                    else NavBarService.toggleSplitFromQuick();
                }
            });
        }
        /** 홈에서 열었을 때만 보이는 톱니바퀴: 창을 닫고 홈의 편집 화면을 연다. */
        @JavascriptInterface public void edit() {
            handler.post(new Runnable() {
                @Override public void run() {
                    Home h = home;
                    if (homeMode && h != null) h.quickSheetEdit();
                    // 홈이 편집 화면을 그린 뒤 닫아 준다(closeHomeSheet). 대답이 없으면 1초 뒤 닫는다.
                    final int turn = openTurn;
                    handler.postDelayed(new Runnable() { @Override public void run() { if (turn == openTurn) QuickSheetService.this.close(); } }, 1000L);
                }
            });
        }
        @JavascriptInterface public void setBrightnessAuto(final boolean auto) {
            if (quickControl != null) quickControl.setBrightnessAuto(auto);
        }
        @JavascriptInterface public void setBrightness(final int level, final boolean commit) {
            if (quickControl != null) quickControl.setBrightnessLevel(level, commit);
        }
        @JavascriptInterface public void toggleNaviVoiceMute() {
            if (quickControl != null) quickControl.toggleNaviVoiceMute();
        }
        @JavascriptInterface public void setNaviVoice(final int vol, final boolean commit) {
            if (quickControl != null) quickControl.setNaviVoiceVolume(vol, commit);
        }
        @JavascriptInterface public void toggleNaviEffectMute() {
            if (quickControl != null) quickControl.toggleNaviEffectMute();
        }
        @JavascriptInterface public void setNaviEffect(final int vol, final boolean commit) {
            if (quickControl != null) quickControl.setNaviEffectVolume(vol, commit);
        }
        @JavascriptInterface public void toggleVoiceMemo() {
            if (quickControl != null) quickControl.toggleVoiceMemo();
        }
        @JavascriptInterface public void toggleRearSleep() {
            if (quickControl != null) quickControl.toggleRearSleep();
        }
        @JavascriptInterface public void toggleWifi() {
            if (quickControl != null) quickControl.toggleWifi();
        }
        @JavascriptInterface public void openWifiSettings() {
            handler.post(new Runnable() {
                @Override public void run() {
                    QuickSheetService.this.openWifiSettings();
                    QuickSheetService.this.close();
                }
            });
        }
    }

    @Override public void onDestroy() {
        close();
        dropWeb();
        if (live == this) live = null;
        if (quickControl != null) quickControl.shutdown();
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) {
        return null;
    }
}
