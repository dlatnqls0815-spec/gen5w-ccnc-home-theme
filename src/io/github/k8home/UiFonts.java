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

    private UiFonts() {}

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
