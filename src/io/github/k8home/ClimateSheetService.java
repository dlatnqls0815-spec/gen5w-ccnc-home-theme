package io.github.k8home;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.graphics.PixelFormat;
import android.os.Handler;
import android.os.IBinder;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

/**
 * test66/1.0.191: 시트(위)·공조(아래) 팝업.
 * - 풀 공조 시트(하단 위로 스와이프): 순수 Android 네이티브 뷰(ClimateNativeSheetView)로 5~15ms 즉각 오픈 + 60fps 슬라이드.
 *   두 번째 WebView 를 상주시키지 않아 평소 ViewRootImpl 1개를 유지하며 홈 스와이프에 0% 간섭.
 * - 사이드 열선·통풍 카드(OPEN_SIDE): 기존 climate_sheet.html?side=1 유지.
 */
public final class ClimateSheetService extends Service {
    private static final String TAG = "K8ClimateSheet";
    private static final String PAGE = "file:///android_asset/climate_sheet.html";
    static final String OPEN = "io.github.k8home.action.OPEN_CLIMATE_SHEET";
    /** 1.0.88: 사이드 공조바 WAM → 오른쪽(분할 자리 1280..공조바 앞) 열선·통풍 카드. 다시 누르면 닫는다. */
    static final String OPEN_SIDE = "io.github.k8home.action.OPEN_CLIMATE_SIDE";
    private boolean side;

    private final Handler handler = new Handler();
    private WindowManager windows;
    private View rootView;
    private ClimateNativeSheetView nativeSheet;
    private WebView sideWeb;
    private boolean ready;
    private ClimateController controller;
    private boolean subscribed;
    private WindowManager.LayoutParams sheetParams;
    private static ClimateSheetService shown;   // 메인 스레드에서만 읽고 쓴다

    private final ClimateController.Listener climateListener = new ClimateController.Listener() {
        @Override public void onClimateState(ClimateState state) {
            pushState(state);
        }
    };

    static void bringToFront() {
        final ClimateSheetService s = shown;
        if (s == null || s.rootView == null || s.sheetParams == null) return;
        try {
            s.windows.removeViewImmediate(s.rootView);
            s.windows.addView(s.rootView, s.sheetParams);
        } catch (RuntimeException failure) {
            Log.w(TAG, "sheet re-raise failed", failure);
        }
    }

    static void toggleSide(Context context) {
        try {
            context.startService(new Intent(context, ClimateSheetService.class).setAction(OPEN_SIDE));
        } catch (RuntimeException failure) {
            Log.w(TAG, "side open failed", failure);
        }
    }

    static void open(Context context) {
        try {
            context.startService(new Intent(context, ClimateSheetService.class).setAction(OPEN));
        } catch (RuntimeException failure) {
            Log.w(TAG, "open failed", failure);
        }
    }

    @Override public void onCreate() {
        super.onCreate();
        windows = (WindowManager) getSystemService(WINDOW_SERVICE);
        controller = ClimateController.get(this);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        String act = intent == null ? null : intent.getAction();
        if (OPEN_SIDE.equals(act)) {
            if (rootView != null) { if (side) close(); return START_NOT_STICKY; }
            side = true;
            showSide();
        } else if (OPEN.equals(act) && rootView == null) {
            side = false;
            showNative();
        }
        return START_NOT_STICKY;
    }

    private void showNative() {
        if (!OverlayCoordinator.canShowUserModal(this)) {
            stopSelf();
            return;
        }
        QuickSheetService.closeIfShown();
        NavBarService.closeModals();
        closing = false;
        nativeSheet = new ClimateNativeSheetView(this, themeDay, new ClimateNativeSheetView.ActionCallback() {
            @Override public void onAction(String action, int value) {
                handle(action, value);
            }
        });
        WindowManager.LayoutParams params = new WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_SYSTEM_ERROR,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.LEFT;
        params.setTitle("K8HomeClimateSheet");
        try {
            if (controller != null) nativeSheet.applyState(controller.latest());
            windows.addView(nativeSheet, params);
            rootView = nativeSheet;
            sheetParams = params;
            ready = true;
            shown = this;
            NavBarService.syncPopupEdge();
            OverlayCoordinator.onWindowAttached(OverlayCoordinator.P3_USER_MODAL);
            if (!subscribed && controller != null) {
                subscribed = true;
                controller.subscribe(ClimateController.SCOPE_FULL, climateListener);
            }
            nativeSheet.animateOpen();
        } catch (RuntimeException failure) {
            Log.w(TAG, "native sheet window unavailable", failure);
            close();
        }
    }

    private void showSide() {
        if (!OverlayCoordinator.canShowUserModal(this)) {
            stopSelf();
            return;
        }
        QuickSheetService.closeIfShown();
        NavBarService.closeModals();
        closing = false;
        sideWeb = new WebView(this);
        WebSettings settings = sideWeb.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setTextZoom(100);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setBlockNetworkLoads(true);
        sideWeb.setVerticalScrollBarEnabled(false);
        sideWeb.setHorizontalScrollBarEnabled(false);
        sideWeb.setBackgroundColor(0);
        sideWeb.addJavascriptInterface(new Bridge(), "K8Climate");
        sideWeb.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView v, String url) { return true; }
            @Override public void onReceivedError(WebView v, int errorCode, String description, String failingUrl) {
                Log.w(TAG, "climate side page failed: " + errorCode + " " + description);
                if (v == sideWeb) handler.post(new Runnable() { @Override public void run() { close(); } });
            }
            @Override public void onPageFinished(WebView v, String url) {
                if (v != sideWeb) return;
                lastState = "";
                ready = true;
                String lang = ThemePrefs.language(ClimateSheetService.this);
                boolean naviDay = StockRoute.peekNight(ClimateSheetService.this) != 1;
                v.evaluateJavascript(
                    "window.K8I18N&&window.K8I18N.setLang('" + lang + "');"
                        + "window.K8Sheet&&window.K8Sheet.naviDay&&window.K8Sheet.naviDay(" + naviDay + ");",
                    null);
                if (controller != null) pushState(controller.latest());
            }
        });
        WindowManager.LayoutParams params = new WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_SYSTEM_ERROR,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED, PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.LEFT;
        android.graphics.Point size = new android.graphics.Point();
        windows.getDefaultDisplay().getRealSize(size);
        float k = size.x / 1920f;
        int railRef = Math.max(ThemePrefs.sideClimateRailRef(this), ThemePrefs.RAIL_OURS);
        params.x = Math.round(1280 * k);
        params.width = Math.round((1920 - railRef) * k) - params.x;
        params.height = Math.round(626 * size.y / 720f);
        params.y = 0;
        params.setTitle("K8HomeClimateSheet");
        try {
            windows.addView(sideWeb, params);
            rootView = sideWeb;
            sheetParams = params;
            shown = this;
            OverlayCoordinator.onWindowAttached(OverlayCoordinator.P3_USER_MODAL);
            NavBarService.notifyOverlayPrefsChanged();
            if (!subscribed && controller != null) {
                subscribed = true;
                controller.subscribe(ClimateController.SCOPE_FULL, climateListener);
            }
            String initLang = ThemePrefs.language(this);
            boolean initNaviDay = StockRoute.peekNight(this) != 1;
            sideWeb.loadUrl(PAGE + "?side=1&nd=" + (initNaviDay ? "1" : "0") + "&lang=" + initLang);
        } catch (RuntimeException failure) {
            Log.w(TAG, "side sheet window unavailable", failure);
            close();
        }
    }

    private String lastState = "";
    private boolean closing;

    private void pushState(ClimateState state) {
        if (!ready || state == null) return;
        if (nativeSheet != null) {
            nativeSheet.applyState(state);
            return;
        }
        if (sideWeb == null) return;
        String text = state.toCabinJson().toString();
        if (text.equals(lastState)) return;
        lastState = text;
        WebJs.eval(sideWeb, "window.K8Sheet && window.K8Sheet.state(" + WebJs.quote(text) + ")");
    }

    private static volatile boolean themeDay;

    static boolean themeDay() { return themeDay; }

    static void setThemeDay(boolean day) {
        if (themeDay == day) return;
        themeDay = day;
        ClimateSheetService s = shown;
        if (s != null && !s.side && s.nativeSheet != null) s.nativeSheet.setDayTheme(day);
        QuickSheetService.notifyThemeDay(day);
    }

    /** 화면 전체를 덮는 공조 팝업만. 옆 카드(1280~공조바)는 분할 버튼 자리와 겹치지 않는다. */
    static boolean coversSplitButton() {
        ClimateSheetService s = shown;
        return s != null && !s.side && s.rootView != null;
    }

    static boolean isSideOpen() {
        ClimateSheetService s = shown;
        return s != null && s.side && s.rootView != null;
    }

    static void closeSide() {
        final ClimateSheetService s = shown;
        if (s == null || !s.side) return;
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            if (s.side && s.rootView != null) s.close();
        } else {
            s.handler.post(new Runnable() {
                @Override public void run() {
                    if (s.side && s.rootView != null) s.close();
                }
            });
        }
    }

    static void closeIfShown() {
        final ClimateSheetService s = shown;
        if (s == null) return;
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            if (s.rootView != null) s.close();
        } else {
            s.handler.post(new Runnable() {
                @Override public void run() {
                    if (s.rootView != null) s.close();
                }
            });
        }
    }

    static void notifyNaviDay(final boolean day) {
        final ClimateSheetService s = shown;
        if (s == null || !s.side) return;
        s.handler.post(new Runnable() {
            @Override public void run() {
                if (s.sideWeb != null && s.ready) {
                    s.sideWeb.evaluateJavascript("window.K8Sheet && window.K8Sheet.naviDay && window.K8Sheet.naviDay(" + day + ")", null);
                }
            }
        });
    }

    static void notifyLanguageChanged(Context context) {
        QuickSheetService.notifyLanguageChanged(context);
        final ClimateSheetService svc = shown;
        if (svc == null || context == null) return;
        final String js = "window.K8I18N && window.K8I18N.setLang('" + ThemePrefs.language(context) + "')";
        svc.handler.post(new Runnable() {
            @Override public void run() {
                if (svc.nativeSheet != null) svc.nativeSheet.refreshLanguage();
                else if (svc.sideWeb != null && svc.ready) svc.sideWeb.evaluateJavascript(js, null);
            }
        });
    }

    private void close() {
        if (closing) return;
        closing = true;
        handler.removeCallbacksAndMessages(null);
        if (shown == this) shown = null;
        NavBarService.syncPopupEdge();
        if (subscribed && controller != null) {
            subscribed = false;
            controller.unsubscribe(climateListener);
        }
        ready = false;
        if (rootView != null) {
            View v = rootView;
            rootView = null;
            try { windows.removeViewImmediate(v); } catch (IllegalArgumentException ignored) { }
        }
        nativeSheet = null;
        if (sideWeb != null) {
            WebView w = sideWeb;
            sideWeb = null;
            w.removeJavascriptInterface("K8Climate");
            w.destroy();
        }
        if (side) NavBarService.notifyOverlayPrefsChanged();
        stopSelf();
    }

    private void handle(final String action, final int value) {
        if ("close".equals(action)) { close(); return; }
        if (controller != null) controller.dispatch(action, value);
    }

    private final class Bridge {
        @JavascriptInterface public void action(final String action, final int value) {
            handler.post(new Runnable() {
                @Override public void run() {
                    if (sideWeb != null) handle(action, value);
                }
            });
        }
    }

    @Override public void onDestroy() {
        close();
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) {
        return null;
    }
}
