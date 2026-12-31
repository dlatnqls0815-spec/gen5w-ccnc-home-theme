package io.github.k8home;

import android.content.Context;
import android.graphics.Typeface;
import android.util.Log;

/**
 * 1.0.182: 경량 결합 UI 폰트(SUIT 글자 + IBM Plex Sans KR 숫자, SIL OFL 1.1) 단일 캐시 로더.
 * Android 4.4 KitKat 의 Typeface.createFromAsset() 반복 호출 메모리 누수를 막기 위해
 * 앱 생애주기 동안 1회만 로드하고, 실패하거나 JVM 단위 테스트 환경에서는 기본 시스템 폰트로 안전 폴백한다.
 */
final class UiFonts {
    private static final String TAG = "K8Home";
    private static final String PATH_REGULAR = "fonts/K8Ui-Regular.ttf";
    private static final String PATH_MEDIUM = "fonts/K8Ui-Medium.ttf";

    private static volatile boolean initialized;
    private static volatile Typeface cachedRegular;
    private static volatile Typeface cachedMedium;
    // 1.0.253: APK 내 압축(DEFLATE)된 K8Ui TTF 2종(948KB)을 부팅 초기에 백그라운드로 미리 풀어
    // WebView shouldInterceptRequest 에 메모리 직통 공급하고, 덮개 해제 후 즉시 해제한다(상시 RAM 0B).
    private static volatile byte[] webRegularBytes;
    private static volatile byte[] webMediumBytes;
    private static volatile boolean webPreloadStarted;

    private UiFonts() {}

    static void preloadWebFontBytes(Context context) {
        if (webPreloadStarted || context == null) return;
        webPreloadStarted = true;
        final Context app = context.getApplicationContext() != null ? context.getApplicationContext() : context;
        new Thread(new Runnable() {
            @Override public void run() {
                webRegularBytes = readAsset(app, PATH_REGULAR);
                webMediumBytes = readAsset(app, PATH_MEDIUM);
            }
        }, "k8-font-preload").start();
    }

    static byte[] webFontBytes(String url) {
        if (url == null) return null;
        if (url.endsWith("/" + PATH_REGULAR)) return webRegularBytes;
        if (url.endsWith("/" + PATH_MEDIUM)) return webMediumBytes;
        return null;
    }

    static void releaseWebFontBytes() {
        webRegularBytes = null;
        webMediumBytes = null;
        webPreloadStarted = false;
    }

    private static byte[] readAsset(Context ctx, String path) {
        java.io.InputStream in = null;
        try {
            if (ctx.getAssets() == null) return null;
            in = ctx.getAssets().open(path);
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream(512 * 1024);
            byte[] buf = new byte[32768];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return out.toByteArray();
        } catch (Throwable t) {
            return null;
        } finally {
            if (in != null) {
                try { in.close(); } catch (Throwable ignored) {}
            }
        }
    }

    static void init(Context context) {
        if (initialized || context == null) return;
        synchronized (UiFonts.class) {
            if (initialized) return;
            Context app = context.getApplicationContext();
            if (app == null) app = context;
            try {
                if (app.getAssets() != null) {
                    cachedRegular = Typeface.createFromAsset(app.getAssets(), PATH_REGULAR);
                    cachedMedium = Typeface.createFromAsset(app.getAssets(), PATH_MEDIUM);
                }
            } catch (Throwable t) {
                Log.w(TAG, "font asset load fallback: " + t.getMessage());
            }
            initialized = true;
        }
    }

    static Typeface regular() {
        Typeface tf = cachedRegular;
        return tf != null ? tf : Typeface.DEFAULT;
    }

    static Typeface regular(Context context) {
        if (!initialized && context != null) init(context);
        return regular();
    }

    static Typeface medium() {
        Typeface tf = cachedMedium;
        return tf != null ? tf : Typeface.DEFAULT_BOLD;
    }

    static Typeface medium(Context context) {
        if (!initialized && context != null) init(context);
        return medium();
    }
}
