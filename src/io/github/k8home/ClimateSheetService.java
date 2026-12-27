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

import org.json.JSONObject;

/**
 * test66: 시트(위)·공조(아래) 팝업. ccNC 테마 하단바 가운데나 순정 내비 하단바(미디어 칸 밖)에서 위로 쓸면 아래에서 올라온다.
 * 전체 화면 투명 창(뒤는 HTML 이 어둡게 깔고, 어두운 곳을 누르면 닫힘). 닫기는 아래로 끌기, 바깥 누르기.
 * 1.0.113 (Phase 2): 자체 HandlerThread·StockClimate·StockCabin·700ms 폴링을 제거하고
 * 단일 ClimateController(SCOPE_FULL) 구독 및 dispatch() 진입점으로 통합했다.
 */
public final class ClimateSheetService extends Service {
    private static final String TAG = "K8ClimateSheet";
    private static final String PAGE = "file:///android_asset/climate_sheet.html";
    static final String OPEN = "io.github.k8home.action.OPEN_CLIMATE_SHEET";
    /** 1.0.190: 홈 유휴 시 풀 공조 시트 WebView 를 사전 워밍업해 스와이프 업 즉시(0ms 로드) 연다. */
    static final String PREWARM = "io.github.k8home.action.PREWARM_CLIMATE_SHEET";
    /** 1.0.88: 사이드 공조바 WAM → 오른쪽(분할 자리 1280..공조바 앞) 열선·통풍 카드. 다시 누르면 닫는다. */
    static final String OPEN_SIDE = "io.github.k8home.action.OPEN_CLIMATE_SIDE";
    private boolean side;

    private final Handler handler = new Handler();
    private WindowManager windows;
    private WebView web;
    private boolean ready;
    private WebView warmWeb;
    private boolean warmReady;
    private boolean destroying;
    private ClimateController controller;
    private boolean subscribed;
    private WindowManager.LayoutParams sheetParams;
    private static ClimateSheetService shown;   // 메인 스레드에서만 읽고 쓴다

    private final ClimateController.Listener climateListener = new ClimateController.Listener() {
        @Override public void onClimateState(ClimateState state) {
            pushState(state);
        }
    };

    /**
     * 공조 팝업은 늘 맨 앞(사용자 요청 2026-12-01): 분할 화면 동안 하단바·분할 칸이 TYPE_SYSTEM_ERROR 로 다시 붙으면
     * 같은 층에서 나중에 붙은 창이 위라 공조 팝업이 뒤로 갔다. 그 창들을 붙인 뒤 이걸 불러 공조 팝업을 다시 맨 위로 올린다.
     */
    static void bringToFront() {
        final ClimateSheetService s = shown;
        if (s == null || s.web == null || s.sheetParams == null) return;
        try {
            s.windows.removeViewImmediate(s.web);
            s.windows.addView(s.web, s.sheetParams);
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

    /** 1.0.190: 홈 유휴 시점에 풀 공조 시트 WebView 를 백그라운드로 미리 로드해 둔다. */
    static void prewarm(Context context) {
        try {
            context.startService(new Intent(context, ClimateSheetService.class).setAction(PREWARM));
        } catch (RuntimeException failure) {
            Log.w(TAG, "prewarm failed", failure);
        }
    }

    @Override public void onCreate() {
        super.onCreate();
        windows = (WindowManager) getSystemService(WINDOW_SERVICE);
        controller = ClimateController.get(this);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        String act = intent == null ? null : intent.getAction();
        if (PREWARM.equals(act)) {
            if (web == null && warmWeb == null) startPrewarm();
        } else if (OPEN_SIDE.equals(act)) {
            if (web != null) { if (side) close(); return START_NOT_STICKY; }
            side = true;
            show();
        } else if (OPEN.equals(act) && web == null) {
            side = false;
            show();
        }
        return START_NOT_STICKY;
    }

    private WebView createConfiguredWebView() {
        WebView view = new WebView(this);
        WebSettings settings = view.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setTextZoom(100);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setBlockNetworkLoads(true);
        view.setVerticalScrollBarEnabled(false);
        view.setHorizontalScrollBarEnabled(false);
        view.setBackgroundColor(0);
        view.addJavascriptInterface(new Bridge(), "K8Climate");
        view.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView v, String url) { return true; }
            @Override public void onReceivedError(WebView v, int errorCode, String description, String failingUrl) {
                Log.w(TAG, "climate sheet page failed: " + errorCode + " " + description);
                if (v == web) handler.post(new Runnable() { @Override public void run() { close(); } });
                else if (v == warmWeb) handler.post(new Runnable() { @Override public void run() { destroyWarmWeb(); } });
            }
            @Override public void onPageFinished(WebView v, String url) {
                if (v == warmWeb) {
                    warmReady = true;
                    Log.i(TAG, "climate sheet prewarm ready");
                    return;
                }
                if (v != web) return;
                lastState = "";
                ready = true;
                String lang = ThemePrefs.language(ClimateSheetService.this);
                StringBuilder initJs = new StringBuilder();
                initJs.append("window.K8I18N&&window.K8I18N.setLang('").append(lang).append("');");
                if (side) {
                    boolean naviDay = StockRoute.peekNight(ClimateSheetService.this) != 1;
                    initJs.append("window.K8Sheet&&window.K8Sheet.naviDay&&window.K8Sheet.naviDay(").append(naviDay).append(");");
                } else {
                    initJs.append(dayScript()).append(";");
                }
                v.evaluateJavascript(initJs.toString(), null);
                if (controller != null) pushState(controller.latest());
            }
        });
        return view;
    }

    private void startPrewarm() {
        if (warmWeb != null || windows == null) return;
        try {
            // 1.0.190: NavBarService.prewarm 과 동일하게 WindowManager 에 붙이지 않고(1x1 축소 방지) 백그라운드 로드 후 onPause() 보관.
            warmWeb = createConfiguredWebView();
            warmReady = false;
            String initLang = ThemePrefs.language(this);
            warmWeb.loadUrl(PAGE + "?prewarm=1&day=" + (themeDay ? "1" : "0") + "&lang=" + initLang);
        } catch (RuntimeException failure) {
            Log.w(TAG, "climate prewarm failed", failure);
            destroyWarmWeb();
        }
    }

    private void destroyWarmWeb() {
        if (warmWeb != null) {
            WebView v = warmWeb;
            warmWeb = null;
            warmReady = false;
            v.removeJavascriptInterface("K8Climate");
            v.destroy();
        }
    }

    private void show() {
        if (!OverlayCoordinator.canShowUserModal(this)) {
            if (warmWeb == null) stopSelf();
            return;
        }
        QuickSheetService.closeIfShown();
        closing = false;
        boolean reusedWarm = false;
        if (!side && warmWeb != null && warmReady) {
            web = warmWeb;
            warmWeb = null;
            warmReady = false;
            ready = true;
            reusedWarm = true;
            web.setVisibility(android.view.View.VISIBLE);
        } else {
            web = createConfiguredWebView();
            ready = false;
        }
        WindowManager.LayoutParams params = new WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            // 순정 분할 창(층 211000)·분할 중 우리 하단바·분할 칸(TYPE_SYSTEM_ERROR)보다 위여야 해서 같은 종류로 맨 나중에 붙인다.
            WindowManager.LayoutParams.TYPE_SYSTEM_ERROR,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                // 서비스 창은 이 깃발이 없으면 CPU 로 그려 올라오는 움직임이 끊긴다(test62 재생 시트와 같다).
                | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED, PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.LEFT;
        if (side) {
            android.graphics.Point size = new android.graphics.Point();
            windows.getDefaultDisplay().getRealSize(size);
            float k = size.x / 1920f;
            int railRef = Math.max(ThemePrefs.sideClimateRailRef(this), ThemePrefs.RAIL_OURS);
            params.x = Math.round(1280 * k);
            params.width = Math.round((1920 - railRef) * k) - params.x;   // 546 = 카드 12 + 522 + 12
            params.height = Math.round(626 * size.y / 720f);              // 하단바(94) 위까지
            params.y = 0;
        }
        params.setTitle("K8HomeClimateSheet");
        try {
            windows.addView(web, params);
            sheetParams = params;
            shown = this;
            OverlayCoordinator.onWindowAttached(OverlayCoordinator.P3_USER_MODAL);
            if (side) NavBarService.notifyOverlayPrefsChanged();
            if (!subscribed && controller != null) {
                subscribed = true;
                controller.subscribe(ClimateController.SCOPE_FULL, climateListener);
            }
            final String initLang = ThemePrefs.language(this);
            if (reusedWarm) {
                ClimateState latest = controller != null ? controller.latest() : null;
                String json = latest != null ? latest.toCabinJson().toString() : "";
                lastState = json;
                final String argJson = json.isEmpty() ? "null" : WebJs.quote(json);
                final WebView target = web;
                final String js = "window.K8Sheet&&window.K8Sheet.reopen&&window.K8Sheet.reopen("
                    + themeDay + "," + WebJs.quote(initLang) + "," + argJson + ")";
                handler.postDelayed(new Runnable() {
                    @Override public void run() {
                        if (web == target && !closing) WebJs.eval(target, js);
                    }
                }, 16L);
            } else {
                boolean initNaviDay = side && StockRoute.peekNight(this) != 1;
                web.loadUrl(side
                    ? PAGE + "?side=1&nd=" + (initNaviDay ? "1" : "0") + "&lang=" + initLang
                    : PAGE + "?day=" + (themeDay ? "1" : "0") + "&lang=" + initLang);
            }
        } catch (RuntimeException failure) {
            Log.w(TAG, "sheet window unavailable", failure);
            close();
        }
    }

    private String lastState = "";
    private boolean closing;

    private void pushState(ClimateState state) {
        if (web == null || !ready || state == null) return;
        String text = state.toCabinJson().toString();
        if (text.equals(lastState)) return;   // 변한 값이 없으면 WebView JS 재평가를 생략한다
        lastState = text;
        Log.i(TAG, "state " + text);   // 차에서 읽은 값 확인용
        WebJs.eval(web, "window.K8Sheet && window.K8Sheet.state(" + WebJs.quote(text) + ")");
    }

    /**
     * 1.0.13(사용자 요청 2026-12-11): 공조 팝업도 테마 주간 톤을 따른다. 테마 화면(index.html syncHomeMapLight)이 테마 톤이
     * 바뀔 때마다 알려 준다(계절 테마 + 주간일 때만 true, 기본 ccNC 는 늘 어두움). 메인 스레드에서만.
     */
    private static volatile boolean themeDay;

    /** 테마 주간 톤인가(지도 미디어 팝업 NavBarService 도 같이 쓴다). */
    static boolean themeDay() { return themeDay; }

    static void setThemeDay(boolean day) {
        if (themeDay == day) return;
        themeDay = day;
        ClimateSheetService s = shown;
        if (s != null && !s.side && s.web != null && s.ready) s.web.evaluateJavascript(dayScript(), null);
        QuickSheetService.notifyThemeDay(day);
    }

    /** 1.0.97: 오른쪽 열선·통풍 카드가 열려 있는가(열린 동안 뒤층 분할 손잡이 막대를 숨겨 12px 여백 비침 방지). */
    static boolean isSideOpen() {
        ClimateSheetService s = shown;
        return s != null && s.side && s.web != null;
    }

    /** 1.0.108: 내비 하위 화면 이탈·통화 진입·홈 복귀·공조바 해제 시 열려 있는 오른쪽 열선·통풍 카드를 즉시 닫는다. */
    static void closeSide() {
        final ClimateSheetService s = shown;
        if (s == null || !s.side) return;
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            if (s.side && s.web != null) s.close();
        } else {
            s.handler.post(new Runnable() {
                @Override public void run() {
                    if (s.side && s.web != null) s.close();
                }
            });
        }
    }

    /** 1.0.108: 후방 카메라·화면 꺼짐 시 떠 있는 공조 시트·사이드 카드를 즉시 닫는다. */
    static void closeIfShown() {
        final ClimateSheetService s = shown;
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

    /** 1.0.95: 사이드 열선·통풍 카드가 열려 있는 동안 순정 내비 주·야간이 바뀌면 즉시 배경색(#686765/#1b1a1b)을 맞춘다. */
    static void notifyNaviDay(final boolean day) {
        final ClimateSheetService s = shown;
        if (s == null || !s.side) return;
        s.handler.post(new Runnable() {
            @Override public void run() {
                if (s.web != null && s.ready) {
                    s.web.evaluateJavascript("window.K8Sheet && window.K8Sheet.naviDay && window.K8Sheet.naviDay(" + day + ")", null);
                }
            }
        });
    }

    private static String dayScript() {
        return "window.K8Sheet && window.K8Sheet.day && window.K8Sheet.day(" + themeDay + ")";
    }

    static void notifyLanguageChanged(Context context) {
        QuickSheetService.notifyLanguageChanged(context);
        final ClimateSheetService svc = shown;
        if (svc == null || context == null) return;
        final String js = "window.K8I18N && window.K8I18N.setLang('" + ThemePrefs.language(context) + "')";
        svc.handler.post(new Runnable() {
            @Override public void run() {
                if (svc.web != null && svc.ready) svc.web.evaluateJavascript(js, null);
            }
        });
    }

    private void close() {
        if (closing) return;
        closing = true;
        handler.removeCallbacksAndMessages(null);
        if (shown == this) shown = null;
        if (subscribed && controller != null) {
            subscribed = false;
            controller.unsubscribe(climateListener);
        }
        boolean rewarmAfter = !destroying && !side && web != null;
        if (web != null) {
            WebView view = web;
            web = null;
            ready = false;
            try { windows.removeViewImmediate(view); } catch (IllegalArgumentException ignored) { }
            view.removeJavascriptInterface("K8Climate");
            view.destroy();
        }
        if (side) NavBarService.notifyOverlayPrefsChanged();
        if (rewarmAfter && warmWeb == null) {
            // 1.0.190: KitKat WebView 는 removeView->addView 재부착 시 EGL Surface 가 멈출 수 있으므로
            // 닫을 때 안전하게 destroy 한 뒤 백그라운드에서 새 사전 워밍업 WebView 를 준비해 매번 0ms 로 연다.
            handler.postDelayed(new Runnable() {
                @Override public void run() {
                    if (!destroying && web == null && warmWeb == null) startPrewarm();
                }
            }, 220L);
        } else if (warmWeb == null) {
            stopSelf();
        }
    }

    @Override public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level >= TRIM_MEMORY_RUNNING_LOW && web == null && warmWeb != null) {
            destroyWarmWeb();
            stopSelf();
        }
    }

    private void handle(final String action, final int value) {
        if ("close".equals(action)) { close(); return; }
        if (controller != null) controller.dispatch(action, value);
    }

    private final class Bridge {
        @JavascriptInterface public void action(final String action, final int value) {
            handler.post(new Runnable() {
                @Override public void run() {
                    if (web != null) handle(action, value);
                }
            });
        }
    }

    @Override public void onDestroy() {
        destroying = true;
        close();
        destroyWarmWeb();
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) {
        return null;
    }
}
