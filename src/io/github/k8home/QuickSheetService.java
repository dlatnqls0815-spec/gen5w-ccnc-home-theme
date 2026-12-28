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
 */
public final class QuickSheetService extends Service {
    private static final String TAG = "K8QuickSheet";
    private static final String PAGE = "file:///android_asset/quick_sheet.html";
    static final String OPEN = "io.github.k8home.action.OPEN_QUICK_SHEET";

    private final Handler handler = new Handler();
    private WindowManager windows;
    private WebView web;
    private boolean ready;
    private boolean closing;
    private String lastState = "";
    private StockQuickControl quickControl;
    private WindowManager.LayoutParams sheetParams;
    private static QuickSheetService shown;   // 메인 스레드에서만 읽고 쓴다

    static void open(Context context) {
        try {
            context.startService(new Intent(context, QuickSheetService.class).setAction(OPEN));
        } catch (RuntimeException failure) {
            Log.w(TAG, "open failed", failure);
        }
    }

    /** 공조 시트와 마찬가지로 분할 화면 재부착 시 퀵 컨트롤 창이 뒤로 숨지 않게 맨 앞으로 올린다. */
    static void bringToFront() {
        final QuickSheetService s = shown;
        if (s == null || s.web == null || s.sheetParams == null) return;
        try {
            s.windows.removeViewImmediate(s.web);
            s.windows.addView(s.web, s.sheetParams);
        } catch (RuntimeException failure) {
            Log.w(TAG, "sheet re-raise failed", failure);
        }
    }

    static boolean isShown() {
        QuickSheetService s = shown;
        return s != null && s.web != null;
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
            if (s.web != null) s.close();
        } else {
            s.handler.post(new Runnable() {
                @Override public void run() {
                    if (s.web != null) s.close();
                }
            });
        }
    }

    private static String dayScript(boolean day) {
        return "window.K8QuickSheet && window.K8QuickSheet.day && window.K8QuickSheet.day(" + day + ")";
    }

    @Override public void onCreate() {
        super.onCreate();
        windows = (WindowManager) getSystemService(WINDOW_SERVICE);
        quickControl = new StockQuickControl(this, new StockQuickControl.Listener() {
            @Override public void onStateChanged(final JSONObject state) {
                if (state == null) return;
                final String json = state.toString();
                handler.post(new Runnable() {
                    @Override public void run() {
                        if (web == null || !ready) return;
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
        if (intent != null && OPEN.equals(intent.getAction()) && web == null) show();
        return START_NOT_STICKY;
    }

    private void show() {
        if (!OverlayCoordinator.canShowUserModal(this)) {
            stopSelf();
            return;
        }
        ClimateSheetService.closeIfShown();
        closing = false;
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
                if (view == web) handler.post(new Runnable() { @Override public void run() { close(); } });
            }
            @Override public void onPageFinished(WebView view, String url) {
                if (view != web) return;
                ready = true;
                String lang = ThemePrefs.language(QuickSheetService.this);
                boolean day = ClimateSheetService.themeDay();
                boolean split = NavBarService.currentSplitState();
                JSONObject snap = quickControl != null ? quickControl.snapshot() : null;
                String snapJson = snap != null ? snap.toString() : "";
                lastState = snapJson;
                String snapArg = snap != null ? WebJs.quote(snapJson) : "null";
                WebJs.eval(view,
                    "window.K8QuickSheet&&window.K8QuickSheet.init("
                        + WebJs.quote(lang) + "," + day + "," + split + "," + snapArg + ")");
            }
        });
        WindowManager.LayoutParams params = new WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_SYSTEM_ERROR,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED, PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.LEFT;
        params.setTitle("K8HomeQuickSheet");
        try {
            windows.addView(web, params);
            sheetParams = params;
            shown = this;
            NavBarService.syncPopupEdge();
            OverlayCoordinator.onWindowAttached(OverlayCoordinator.P3_USER_MODAL);
            if (quickControl != null) {
                quickControl.start();
                // 1.0.110: WebView 로딩과 병렬로 순정 상태 조회를 미리 시작해 첫 로드 뒤 재렌더 지연을 줄인다.
                quickControl.refresh();
            }
            String lang = ThemePrefs.language(this);
            boolean initDay = ClimateSheetService.themeDay();
            boolean initSplit = NavBarService.currentSplitState();
            web.loadUrl(PAGE + "?day=" + (initDay ? "1" : "0") + "&split=" + (initSplit ? "1" : "0") + "&lang=" + lang);
        } catch (RuntimeException failure) {
            Log.w(TAG, "sheet window unavailable", failure);
            close();
        }
    }

    private void close() {
        if (closing) return;
        closing = true;
        lastState = "";
        handler.removeCallbacksAndMessages(null);
        if (shown == this) shown = null;
        NavBarService.syncPopupEdge();
        if (quickControl != null) quickControl.stop();
        if (web != null) {
            WebView view = web;
            web = null;
            ready = false;
            try { windows.removeViewImmediate(view); } catch (IllegalArgumentException ignored) { }
            view.removeJavascriptInterface("K8Quick");
            view.destroy();
        }
        stopSelf();
    }

    private void handleFallback(String feature, String reason) {
        if (closing) return;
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
            Trace.act("지도 퀵 컨트롤", "bug-mark");
            BugMark.report(QuickSheetService.this, "map", null);
        }
        @JavascriptInterface public void beep() {
            if (ThemePrefs.touchBeep(QuickSheetService.this)) UiBeep.play(QuickSheetService.this);
        }
        @JavascriptInterface public void displayOff() {
            if (quickControl != null) quickControl.turnDisplayOff();
        }
        @JavascriptInterface public void toggleSplit() {
            NavBarService.toggleSplitFromQuick();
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
        if (quickControl != null) quickControl.shutdown();
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) {
        return null;
    }
}
