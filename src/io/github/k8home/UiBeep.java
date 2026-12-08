package io.github.k8home;

import android.content.Context;
import android.media.AudioManager;
import android.media.SoundPool;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * 테마 화면 단추를 누를 때 나는 짧은 비프음(설정 › 테마 설정 › 터치 효과음).
 *
 * 순정 5W 비프음은 안드로이드 소리 파일이 아니라 마이컴이 직접 낸다(MicomAudioManager REQ_BEEPSOUND)
 * → 테마 화면에서만 우리 소리(assets/sfx/touch-beep.mp3)를 SoundPool 로 낸다.
 * 스트림: 차 프레임워크의 안드로이드 내비 스트림(AudioManager.STREAM_NAVI = 12, NUM_STREAM_TYPES 16, 미디어 위에 섞여 나옴).
 * (마이컴 쪽 NAVI_SOUNDEFFECT 69 는 MicomAudioManager 번호라 안드로이드 스트림이 아님.)
 * 그 스트림이 없는 기기(에뮬레이터 등, NUM_STREAM_TYPES 10)는 STREAM_SYSTEM.
 * 에셋은 압축돼 APK 에 들어가므로 파일로 한 번 풀어 경로로 불러온다.
 */
final class UiBeep {
    private static final String TAG = "K8Beep";
    private static final String ASSET = "sfx/touch-beep.mp3";
    private static final int STREAM_NAVI = 12;
    private static final long MIN_GAP_MS = 60L;

    private static SoundPool pool;
    private static int soundId;
    private static volatile boolean ready;
    private static long lastPlayAt;

    private UiBeep() {}

    /** 미리 불러 둔다(첫 누름에도 바로 나게). 여러 번 불러도 된다. */
    static synchronized void prepare(Context context) {
        if (pool != null) return;
        Context app = context.getApplicationContext();
        try {
            File file = new File(app.getFilesDir(), "touch-beep.mp3");
            copyAsset(app, file);
            int stream = pickStream();
            pool = new SoundPool(2, stream, 0);
            pool.setOnLoadCompleteListener(new SoundPool.OnLoadCompleteListener() {
                @Override public void onLoadComplete(SoundPool sp, int id, int status) {
                    ready = status == 0;
                    Log.i(TAG, "touch beep loaded status=" + status);
                }
            });
            soundId = pool.load(file.getAbsolutePath(), 1);
            Log.i(TAG, "touch beep prepare stream=" + stream);
        } catch (Exception e) {
            Log.w(TAG, "touch beep prepare failed: " + e);
            release();
        }
    }

    static void play(Context context) {
        prepare(context);
        SoundPool p;
        synchronized (UiBeep.class) {
            long now = android.os.SystemClock.uptimeMillis();
            if (!ready || pool == null || now - lastPlayAt < MIN_GAP_MS) return;
            lastPlayAt = now;
            p = pool;
        }
        p.play(soundId, 1f, 1f, 1, 0, 1f);
    }

    static synchronized void release() {
        if (pool != null) {
            try { pool.release(); } catch (Exception ignored) {}
        }
        pool = null;
        ready = false;
    }

    private static int pickStream() {
        try {
            Class<?> sys = Class.forName("android.media.AudioSystem");
            int count = (Integer) sys.getMethod("getNumStreamTypes").invoke(null);
            if (count > STREAM_NAVI) return STREAM_NAVI;
        } catch (Throwable ignored) {}
        return AudioManager.STREAM_SYSTEM;
    }

    private static void copyAsset(Context app, File file) throws Exception {
        InputStream in = app.getAssets().open(ASSET);
        try {
            int size = in.available();
            if (file.isFile() && size > 0 && file.length() == size) return;
            OutputStream out = new FileOutputStream(file);
            try {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            } finally {
                out.close();
            }
        } finally {
            in.close();
        }
    }
}
