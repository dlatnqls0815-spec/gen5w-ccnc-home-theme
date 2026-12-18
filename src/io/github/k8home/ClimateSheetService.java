package io.github.k8home;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.graphics.PixelFormat;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.util.Log;
import android.view.Gravity;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONException;
import org.json.JSONObject;

/**
 * test66: 시트(위)·공조(아래) 팝업. ccNC 테마 하단바 가운데나 순정 내비 하단바(미디어 칸 밖)에서 위로 쓸면 아래에서 올라온다.
 * 전체 화면 투명 창(뒤는 HTML 이 어둡게 깔고, 어두운 곳을 누르면 닫힘). 닫기는 아래로 끌기, 바깥 누르기.
 * 창이 떠 있는 동안만 0.7초마다 시트·공조 상태를 다시 읽어 보낸다.
 * 순정 라이브러리 호출(바인더)은 화면을 그리는 메인 스레드를 막지 않도록 전용 작업 스레드에서만 한다.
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
    private WebView web;
    private boolean ready;
    private StockClimate climate;
    private StockCabin cabin;
    private HandlerThread workerThread;
    private Handler worker;
    private WindowManager.LayoutParams sheetParams;
    private static ClimateSheetService shown;   // 메인 스레드에서만 읽고 쓴다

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

    private final Runnable poll = new Runnable() {
        @Override public void run() {
            push();
            handler.postDelayed(this, 700);
        }
    };

    @Override public void onCreate() {
        super.onCreate();
        windows = (WindowManager) getSystemService(WINDOW_SERVICE);
        cabin = new StockCabin(this);
        workerThread = new HandlerThread("K8ClimateSheet");
        workerThread.start();
        worker = new Handler(workerThread.getLooper());
        climate = new StockClimate(this, new Runnable() {
            @Override public void run() { push(); }
        });
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        String act = intent == null ? null : intent.getAction();
        if (OPEN_SIDE.equals(act)) {
            if (web != null) { if (side) close(); return START_NOT_STICKY; }
            side = true;
            show();
        } else if (OPEN.equals(act) && web == null) {
            side = false;
            show();
        }
        return START_NOT_STICKY;
    }

    private void show() {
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
        web.addJavascriptInterface(new Bridge(), "K8Climate");
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView view, String url) { return true; }
            @Override public void onPageFinished(WebView view, String url) {
                if (view != web) return;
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
                view.evaluateJavascript(initJs.toString(), null);
                push();
            }
        });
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
            if (side) NavBarService.notifyOverlayPrefsChanged();
            climate.start();
            worker.post(new Runnable() { @Override public void run() { cabin.listen(true); cabin.listenVr(true); } });
            cabin.useDatc(climate.manager());
            String initLang = ThemePrefs.language(this);
            boolean initNaviDay = side && StockRoute.peekNight(this) != 1;
            web.loadUrl(side
                ? PAGE + "?side=1&nd=" + (initNaviDay ? "1" : "0") + "&lang=" + initLang
                : PAGE + "?day=" + (themeDay ? "1" : "0") + "&lang=" + initLang);
            handler.post(poll);
        } catch (RuntimeException failure) {
            Log.w(TAG, "sheet window unavailable", failure);
            close();
        }
    }

    private volatile JSONObject climateState = new JSONObject();
    private volatile String lastState = "";
    private boolean closing;

    private void push() {
        if (web == null || !ready) return;
        climateState = climate.snapshot();   // 리스너가 메인에서 채운 값이라 메인에서 읽는다
        worker.removeCallbacks(read);         // 밀린 읽기는 하나로 합친다
        worker.post(read);
    }

    private final Runnable read = new Runnable() {
        @Override public void run() {
            JSONObject state = cabin.snapshot();
            try {
                if (!state.has("climate")) state.put("climate", climateState);
            } catch (JSONException ignored) { }
            String text = state.toString();
            if (text.equals(lastState)) return;   // 변한 값이 없으면 700ms 마다 WebView JS 재평가를 생략한다
            lastState = text;
            Log.i(TAG, "state " + text);   // 차에서 읽은 값 확인용
            final String script = "window.K8Sheet && window.K8Sheet.state(" + JSONObject.quote(text) + ")";
            handler.post(new Runnable() {
                @Override public void run() {
                    if (web != null && ready) web.evaluateJavascript(script, null);
                }
            });
        }
    };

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
        if (shown == this) shown = null;
        handler.removeCallbacks(poll);
        if (climate != null) climate.stop();
        if (worker != null) {
            worker.removeCallbacks(read);
            worker.post(new Runnable() { @Override public void run() { cabin.listen(false); cabin.listenVr(false); } });
        }
        if (web != null) {
            WebView view = web;
            web = null;
            ready = false;
            try { windows.removeViewImmediate(view); } catch (IllegalArgumentException ignored) { }
            view.removeJavascriptInterface("K8Climate");
            view.destroy();
        }
        if (side) NavBarService.notifyOverlayPrefsChanged();
        stopSelf();
    }

    private void handle(final String action, final int value) {
        if ("close".equals(action)) { close(); return; }
        worker.post(new Runnable() {
            @Override public void run() {
                send(action, value);
                handler.post(new Runnable() { @Override public void run() { push(); } });
            }
        });
        handler.postDelayed(new Runnable() { @Override public void run() { push(); } }, 350);
    }

    /** 작업 스레드에서만 부른다. */
    private void send(String action, int value) {
        boolean heat = action.endsWith("-heat");
        if (action.startsWith("seat-")) {
            String which = action.substring(5, action.lastIndexOf('-'));
            cabin.seat(which, heat, value);
        } else if ("wheel".equals(action)) {
            cabin.wheel();
        } else if ("auto".equals(action)) {
            cabin.climate(StockCabin.C_AUTO, 1);   // K8: AUTO 는 누름(1)만 받는다. 0 은 무시됨(2026-11-27 차). 다시 누르면 단계가 돈다
        } else if ("ac".equals(action)) {
            cabin.climate(StockCabin.C_AC, value == 1 ? 0 : 1);
        } else if ("defog".equals(action)) {
            cabin.frontDefog(value != 1);   // value = 지금 상태(1 켜짐) → 반대로
        } else if ("rdefog".equals(action)) {
            cabin.rearDefog();
        } else if ("intake".equals(action)) {
            cabin.climate(StockCabin.C_INTAKE, value == 1 ? 0 : 1);
        } else if ("sync".equals(action)) {
            cabin.climate(StockCabin.C_SYNC, value == 1 ? 1 : 2);   // K8: SYNC 켜기 2, 끄기 1(0 은 무시, 2026-11-27 차)
        } else if ("aircln".equals(action)) {
            cabin.climate(StockCabin.C_AIR_CLEANING, value == 1 ? 0 : 1);
        } else if ("mode".equals(action)) {   // 바람 방향: 1 정면, 2 정면+발, 3 발, 4 발+앞유리, 5 앞유리
            if (value >= 1 && value <= 5) cabin.climate(StockCabin.C_BLOWER_MODE, value);
        } else if ("off".equals(action)) {
            cabin.climate(StockCabin.C_OFF_REQ, 1);
        } else if ("fan".equals(action)) {   // value = 원하는 바람 단계 1..8, 순정은 2..9 를 받는다
            if (value >= 1 && value <= 8) cabin.climate(StockCabin.C_BLOWER_LEVEL, value + 1);
        } else if ("temp-dr".equals(action) || "temp-ps".equals(action)) {   // value 1 = 올림, 2 = 내림
            if (value == 1 || value == 2) cabin.climate("temp-dr".equals(action) ? StockCabin.C_TEMP_DR_UPDN : StockCabin.C_TEMP_PS_UPDN, value);
        }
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
        close();
        // quit() 은 대기 중인 cabin.listen(false)/listenVr(false) 를 버려 Binder 리스너 3종이 누수된다 → quitSafely() 사용
        workerThread.quitSafely();
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) {
        return null;
    }
}
