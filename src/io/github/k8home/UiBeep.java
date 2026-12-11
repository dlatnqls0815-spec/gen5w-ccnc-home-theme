package io.github.k8home;

import android.content.Context;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.util.Log;

import java.lang.reflect.Method;

/**
 * 테마 화면 단추를 누를 때 나는 비프음(설정 › 테마 설정 › 터치 효과음).
 *
 * 1.0.7: 순정 비프음 그대로. 순정 런처·화면이 터치마다 부르는 MicomAudioManager.beep() 를 같은 식으로 부른다
 * (마이컴이 직접 내는 소리라 순정과 똑같고, 순정 "비프음" 설정을 따른다).
 * 1.0.5~1.0.6 은 mp3 를 SoundPool 로 안드로이드 내비 스트림(12)에 냈는데, 차 로그(2026-12-09)에서 재생은 됐지만
 * (AudioTrack streamType 12 → output 102 startOutput/stopOutput) 스피커로 안 나왔다: 순정 내비는 안내음 전에
 * 마이컴에 통로를 열어 달라고(startGuideVoice) 하는데 우리는 그게 없었다.
 * 바인더 호출이라 화면 스레드가 아닌 따로 된 스레드에서 부른다. 마이컴 라이브러리가 없으면(에뮬레이터) 조용히 넘어간다.
 */
final class UiBeep {
    private static final String TAG = "K8Beep";
    private static final long MIN_GAP_MS = 60L;

    private static Handler worker;
    private static Object manager;
    private static Method beep;
    private static boolean unavailable;
    private static long lastPlayAt;

    private UiBeep() {}

    /** 마이컴 관리자를 미리 만들어 둔다(첫 누름에도 바로 나게). 여러 번 불러도 된다. */
    static void prepare(Context context) {
        final Context app = context.getApplicationContext();
        Handler h = worker();
        if (h != null) h.post(new Runnable() { @Override public void run() { load(app); } });
    }

    static void play(Context context) {
        final Context app = context.getApplicationContext();
        synchronized (UiBeep.class) {
            long now = SystemClock.uptimeMillis();
            if (unavailable || now - lastPlayAt < MIN_GAP_MS) return;
            lastPlayAt = now;
        }
        Handler h = worker();
        if (h == null) return;
        h.post(new Runnable() {
            @Override public void run() {
                if (!load(app)) return;
                try {
                    beep.invoke(manager);
                } catch (Throwable t) {
                    Log.w(TAG, "stock beep failed: " + t);
                }
            }
        });
    }

    static synchronized void release() {
        if (worker != null) worker.getLooper().quit();
        worker = null;
        manager = null;
        beep = null;
    }

    private static synchronized Handler worker() {
        if (worker == null) {
            HandlerThread t = new HandlerThread("K8Beep");
            t.start();
            worker = new Handler(t.getLooper());
        }
        return worker;
    }

    /** 작업 스레드에서만 부른다. */
    private static boolean load(Context app) {
        if (beep != null) return true;
        if (unavailable) return false;
        try {
            Class<?> api = Class.forName("com.hkmc.media.MicomAudioManager");
            manager = api.getConstructor(Context.class).newInstance(app);
            beep = api.getMethod("beep");
            Log.i(TAG, "stock beep ready");
            return true;
        } catch (Throwable t) {
            unavailable = true;
            Log.i(TAG, "stock beep unavailable: " + t);
            return false;
        }
    }
}
