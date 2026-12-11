package io.github.k8home;

import android.content.Context;
import android.util.Log;
import java.lang.reflect.Method;

/**
 * USB 음악 좋아요(엄지 올림) — 순정 시스템 서비스 com.hkmc.favorite.FavoriteSongManager 를 그대로 쓴다
 * (2026-12-05 test136, 사용자 승인).
 *
 * 순정 USB 음악 앱(HKMC_USBMusic)과 라디오 앱이 직접 쓰는 공용 API(automotive.jar):
 *   isThumbUpSong(title, artist, album)
 *   addThumbUpSongFromApp(title, artist, album, sourceType)
 *   releaseThumbUpSongFromApp(title, artist, album, sourceType)
 * 인자 순서는 순정 라디오 앱(RadioUtils fS=제목·fR=가수·fT=앨범, sourceType 2)으로 확인했고,
 * FavoriteConstants$SourceType 은 USB_MUSIC=1, RADIO=2, BT_AUDIO=3. 여기선 USB(1)만 쓴다.
 * 저장한 곡은 순정 USB 음악의 '좋아요' 목록(FAVORITE_LIST)에 같이 보인다.
 * 바인더 호출이라 UI 스레드 밖(JavaBridge·MediaWork)에서 부른다.
 */
final class StockFavorite {
    static final int SOURCE_USB_MUSIC = 1;
    private static final String TAG = "K8Favorite";
    private static final int MAX_LEN = 512;

    private static boolean tried;
    private static Object manager;
    private static Method isThumbUp, addThumbUp, releaseThumbUp;
    private static volatile boolean warned;

    private StockFavorite() {}

    private static synchronized Object manager(Context context) {
        if (manager != null || tried) return manager;
        tried = true;
        try {
            Class<?> cls = Class.forName("com.hkmc.favorite.FavoriteSongManager");
            Object mgr = cls.getConstructor(Context.class).newInstance(context.getApplicationContext());
            isThumbUp = cls.getMethod("isThumbUpSong", String.class, String.class, String.class);
            addThumbUp = cls.getMethod("addThumbUpSongFromApp", String.class, String.class, String.class, int.class);
            releaseThumbUp = cls.getMethod("releaseThumbUpSongFromApp", String.class, String.class, String.class, int.class);
            manager = mgr;
            Log.i(TAG, "FavoriteSongManager ready");
        } catch (Exception | LinkageError failure) {
            Log.w(TAG, "FavoriteSongManager unavailable: " + failure);
        }
        return manager;
    }

    private static String clean(String value) {
        if (value == null) return "";
        String v = value.trim();
        return v.length() > MAX_LEN ? v.substring(0, MAX_LEN) : v;
    }

    /**
     * 1.0.13: "좋아요가 바로 적용이 안 돼"(사용자 2026-12-11). 예전엔 켜기/끄기 직후 순정 서비스에 다시 물은 값을 그대로 썼는데,
     * 순정이 저장을 마치기 전이면 옛 값이 와서 하트가 안 바뀐 것처럼 보였다(알림은 반대로 뜸). 이제 보낸 값을 믿고,
     * 순정이 따라올 때까지(최대 OVERRIDE_MS) 같은 곡을 물으면 보낸 값을 돌려준다.
     */
    private static final long OVERRIDE_MS = 5000L;
    private static String overrideKey = "";
    private static int overrideState = -1;
    private static long overrideAt;

    private static String key(String t, String a, String al) { return t + "\u0001" + a + "\u0001" + al; }

    /** 1 좋아요, 0 아님, -1 모름(서비스 없음·제목 없음). */
    static int usbState(Context context, String title, String artist, String album) {
        String t = clean(title);
        if (t.isEmpty()) return -1;
        Object mgr = manager(context);
        if (mgr == null) return -1;
        try {
            int now = Boolean.TRUE.equals(isThumbUp.invoke(mgr, t, clean(artist), clean(album))) ? 1 : 0;
            synchronized (StockFavorite.class) {
                if (overrideState >= 0 && key(t, clean(artist), clean(album)).equals(overrideKey)) {
                    if (now == overrideState || android.os.SystemClock.uptimeMillis() - overrideAt > OVERRIDE_MS) overrideState = -1;
                    else return overrideState;   // 순정이 아직 저장 중
                }
            }
            return now;
        } catch (Exception failure) {
            if (!warned) {
                warned = true;
                Log.w(TAG, "isThumbUpSong failed: " + failure);
            }
            return -1;
        }
    }

    /** 좋아요를 켜거나 끈 뒤 순정 서비스에 다시 물어 본 상태를 돌려준다(1/0/-1). */
    static int setUsb(Context context, String title, String artist, String album, boolean on) {
        String t = clean(title), a = clean(artist), al = clean(album);
        if (t.isEmpty()) return -1;
        Object mgr = manager(context);
        if (mgr == null) return -1;
        try {
            (on ? addThumbUp : releaseThumbUp).invoke(mgr, t, a, al, SOURCE_USB_MUSIC);
            Log.i(TAG, "usb thumb " + (on ? "up" : "release") + " sent");
        } catch (Exception failure) {
            Log.w(TAG, (on ? "addThumbUpSongFromApp" : "releaseThumbUpSongFromApp") + " failed: " + failure);
            return -1;
        }
        synchronized (StockFavorite.class) {
            overrideKey = key(t, a, al);
            overrideState = on ? 1 : 0;
            overrideAt = android.os.SystemClock.uptimeMillis();
        }
        int check = usbState(context, t, a, al);   // 진단: 순정이 바로 따라왔는지
        Log.i(TAG, "usb thumb now " + check + " (sent " + (on ? 1 : 0) + ")");
        return on ? 1 : 0;
    }
}
