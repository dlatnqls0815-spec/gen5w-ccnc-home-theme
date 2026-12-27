package io.github.k8home;

import android.content.Context;
import android.content.Intent;
import android.content.res.Resources;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.util.Base64;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Stock 5W radio (HKMC_RadioGE), all from the radio app's own public entry points (2026-11-24 analysis of
 * radio-live.txt / HKMC_RadioGE manifest, user approved sending them):
 * - station / preset lists: exported RadioProvider, authority com.hkmc.av.app.radioge, paths fm_stations,
 *   am_stations, presets (columns are read as-is because only the car shows them).
 * - tune: GeRadioBroadcastReceiver VIT_NOTI_AV_RADIO_SET_FREQUENCY, Value1 band (1 FM, 2 AM),
 *   Value2 frequency in kHz (FM 89.1 -> 89100, AM 531), Value3 foreground option, Value5 preset (-1 none).
 * - logos: the app's embedded logos (res drawable img_radio_logo_0xNN) looked up by station name with the
 *   app's own name table (assets/radio_logos.tsv, names only). Images are read from the car, never copied.
 * - source change: com.hkmc.mode.ModeManager.changeMode(Integer, boolean) by reflection.
 */
final class StockRadio {
    private static final String TAG = "K8Radio";
    static final String PACKAGE = "com.hkmc.av.app.radioge";
    private static final String BT_PACKAGE = "com.daudio.av.app.btaudio.ui";
    private static final String MODE_CHANGE = "android.intent.action.VIT_NOTI_AV_MODE_CHANGE";
    private static final String SET_FREQUENCY = "android.intent.action.VIT_NOTI_AV_RADIO_SET_FREQUENCY";
    private static final int MAX_ROWS = 120;

    private static Handler modeWorker;
    private static Object cachedModeManager;
    private static Method launchModeByWidgetMethod;
    private static Method changeModeMethod;
    private static Method getMediaStatusMethod;
    private static Method isRearViewOnMethod;
    private static Method getCurrentModeMethod;
    private static boolean modeReflectionLoaded;
    private static final java.util.concurrent.atomic.AtomicInteger sourceSwitchSeq = new java.util.concurrent.atomic.AtomicInteger();

    private final Context app;
    private Map<String, String> logoNames;
    private Map<String, String> logoNamesLower;
    private final Map<String, String> logoCache = java.util.Collections.synchronizedMap(
        new java.util.LinkedHashMap<String, String>(16, 0.75f, true) {
            @Override protected boolean removeEldestEntry(Map.Entry<String, String> eldest) { return size() > 32; }
        });
    private final Map<String, byte[]> logoBytesCache = java.util.Collections.synchronizedMap(
        new java.util.LinkedHashMap<String, byte[]>(16, 0.75f, true) {
            @Override protected boolean removeEldestEntry(Map.Entry<String, byte[]> eldest) { return size() > 32; }
        });
    private Resources cachedRadioRes;
    private Resources cachedNatureRes;

    void trimMemory(int level) {
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            logoCache.clear();
            logoBytesCache.clear();
        }
    }

    private static synchronized Handler modeWorker() {
        if (modeWorker == null) {
            HandlerThread thread = new HandlerThread("k8home-mode");
            thread.start();
            modeWorker = new Handler(thread.getLooper());
        }
        return modeWorker;
    }

    private static synchronized Object modeManager(Context context) {
        if (cachedModeManager != null) return cachedModeManager;
        if (modeReflectionLoaded) return null;
        modeReflectionLoaded = true;
        try {
            Class<?> type = Class.forName("com.hkmc.mode.ModeManager");
            cachedModeManager = type.getConstructor(Context.class).newInstance(context.getApplicationContext());
            try { launchModeByWidgetMethod = type.getMethod("launchModeByWidget", int.class, boolean.class); }
            catch (NoSuchMethodException ignored) { }
            try { changeModeMethod = type.getMethod("changeMode", Integer.class, boolean.class); }
            catch (NoSuchMethodException ignored) { }
            try { getCurrentModeMethod = type.getMethod("getCurrentMode"); }
            catch (NoSuchMethodException ignored) { }
            try { getMediaStatusMethod = type.getMethod("getMediaStatus", int.class); }
            catch (NoSuchMethodException ignored) { }
            try { isRearViewOnMethod = type.getMethod("isRearViewOn"); }
            catch (NoSuchMethodException ignored) { }
        } catch (Exception | LinkageError failure) {
            Log.w(TAG, "ModeManager init failed: " + failure);
        }
        return cachedModeManager;
    }

    StockRadio(Context context) {
        app = context.getApplicationContext();
    }

    private static boolean isAllowedPath(String path) {
        return "fm_audible_stations".equals(path) || "am_audible_stations".equals(path)
            || "fm_avail_stations".equals(path) || "am_avail_stations".equals(path)
            || "presets".equals(path) || "preset_lists".equals(path)
            || "fm_stations".equals(path) || "am_stations".equals(path);
    }

    /** Rows of one provider path as {"rows":[{column:value}]}. */
    String list(String path) {
        JSONObject out = new JSONObject();
        try {
            out.put("path", path);
            if (!isAllowedPath(path)) {
                return out.put("error", "path").toString();
            }
            JSONArray rows = new JSONArray();
            Cursor cursor = app.getContentResolver().query(Uri.parse("content://" + PACKAGE + "/" + path), null, null, null, null);
            if (cursor == null) return out.put("error", "null cursor").toString();
            try {
                String[] names = cursor.getColumnNames();
                while (cursor.moveToNext() && rows.length() < MAX_ROWS) {
                    JSONObject row = new JSONObject();
                    for (int i = 0; i < names.length; i++) {
                        if (cursor.getType(i) == Cursor.FIELD_TYPE_BLOB) continue;
                        // fm_audible_stations 등은 station_name_with_region 이 한글·영문 2열로 중복된다: 첫 번째(한글)를 유지한다.
                        if (!row.has(names[i])) row.put(names[i], cursor.getString(i));
                    }
                    rows.put(row);
                }
            } finally {
                cursor.close();
            }
            out.put("rows", rows);
            Log.i(TAG, "list " + path + " rows=" + rows.length() + (rows.length() > 0 ? " first=" + rows.opt(0) : ""));
        } catch (RuntimeException | JSONException failure) {
            Log.w(TAG, "list " + path + " failed", failure);
            try { out.put("error", failure.getClass().getSimpleName()); } catch (JSONException ignored) { }
        }
        return out.toString();
    }

    /** Tunes the stock radio (and makes it the audio source) without bringing the stock radio UI to the front. */
    boolean tune(boolean fm, int kHz) {
        if (fm ? kHz < 87500 || kHz > 108000 : kHz < 522 || kHz > 1629) return false;
        Intent intent = new Intent(SET_FREQUENCY).setPackage(PACKAGE)
            .putExtra("Value1", fm ? 1 : 2).putExtra("Value2", kHz).putExtra("Value3", 0).putExtra("Value5", -1);
        try {
            app.sendBroadcast(intent);
            MediaKeys.cancelStockPopup(app, "radio");
            requestMediaRefresh(app);
            Log.i(TAG, "tune " + (fm ? "FM " : "AM ") + kHz);
            return true;
        } catch (RuntimeException failure) {
            Log.w(TAG, "tune failed", failure);
            return false;
        }
    }

    static void requestMediaRefresh(final Context context) {
        requestMediaRefresh(context, false);
    }

    private static void requestMediaRefresh(final Context context, boolean bluetooth) {
        final Context appCtx = context.getApplicationContext();
        try { appCtx.sendBroadcast(new Intent(StockMedia.REQUEST)); } catch (RuntimeException ignored) { }
        Handler main = new Handler(Looper.getMainLooper());
        long[] delays = bluetooth ? new long[] { 200, 500, 950, 1500 } : new long[] { 280, 650 };
        for (long delay : delays) {
            main.postDelayed(new Runnable() {
                @Override public void run() {
                    try { appCtx.sendBroadcast(new Intent(StockMedia.REQUEST)); } catch (RuntimeException ignored) { }
                }
            }, delay);
        }
    }

    static final int MODE_ALREADY_ACTIVE = 0;
    static final int MODE_SWITCHED = 1;
    static final int MODE_SWITCH_FAILED = -1;

    static int modeForSource(String source) {
        if (source == null) return -1;
        switch (source) {
            case "fm": return 0x02;
            case "am": return 0x04;
            case "bt": return 0x36;
            case "usb": return 0x31;
            case "nature": return 0x81;
            case "genie": return 0x83;
            case "melon": return 0x84;
            case "carplay": return 0x73;
            case "aa": return 0x74;
            case "dmb": return 0x16;
            case "usbvideo": return 0x32;
            default: return -1;
        }
    }

    static boolean modeMatchesSource(int mode, String source) {
        if (mode < 0 || source == null || source.isEmpty()) return false;
        switch (source) {
            case "fm": return mode == 0x02 || mode == 0x03;
            case "am": return mode == 0x04;
            case "radio": return mode == 0x02 || mode == 0x03 || mode == 0x04;
            case "bt": return mode == 0x36;
            case "usb": return mode == 0x31 || mode == 0x21;
            case "nature": return mode == 0x81;
            case "genie": return mode == 0x83;
            case "melon": return mode == 0x84;
            case "carplay": return mode == 0x73;
            case "aa": return mode == 0x74;
            case "dmb": return mode == 0x16 || mode == 0x17;
            case "usbvideo": return mode == 0x32;
            default: return false;
        }
    }

    static boolean isVideoMode(int mode) {
        return mode == 0x16 || mode == 0x17 || mode == 0x32;
    }

    static boolean isSourceModeActive(Context context, String source) {
        int cur = currentMode(context);
        return cur >= 0 && modeMatchesSource(cur, source);
    }

    /**
     * 워커 스레드 전용: 현재 순정 ModeManager 모드가 목표 음원과 다르면(예: DMB 0x16/0x17 활성)
     * 목표 음원으로 동기 전환한다.
     */
    static int ensureSourceActiveSync(Context context, String source) {
        int targetMode = modeForSource(source);
        if (targetMode < 0) return MODE_ALREADY_ACTIVE;
        Context appCtx = context.getApplicationContext();
        int cur = currentMode(appCtx);
        if (cur < 0 || modeMatchesSource(cur, source)) return MODE_ALREADY_ACTIVE;
        Log.i(TAG, "ensureSourceActiveSync: current=0x" + Integer.toHexString(cur)
            + " -> switch to " + source + " (0x" + Integer.toHexString(targetMode) + ")");
        if ("usb".equals(source) && usbUnavailable(appCtx)) return MODE_SWITCH_FAILED;
        changeSource(appCtx, source);
        boolean fallbackTried = false;
        long start = android.os.SystemClock.elapsedRealtime();
        while (android.os.SystemClock.elapsedRealtime() - start < 650L) {
            try { Thread.sleep(100L); } catch (InterruptedException ignored) { break; }
            int nowMode = currentMode(appCtx);
            if (modeMatchesSource(nowMode, source)) {
                StockMedia.syncModeOwnerFromMode(nowMode);
                Log.i(TAG, "ensureSourceActiveSync: switched to " + source + " in "
                    + (android.os.SystemClock.elapsedRealtime() - start) + "ms");
                return MODE_SWITCHED;
            }
            if (!fallbackTried && android.os.SystemClock.elapsedRealtime() - start >= 300L) {
                fallbackTried = true;
                invokeChangeModeFallback(appCtx, source, targetMode);
            }
        }
        int endMode = currentMode(appCtx);
        if (modeMatchesSource(endMode, source)) {
            StockMedia.syncModeOwnerFromMode(endMode);
            return MODE_SWITCHED;
        }
        Log.w(TAG, "ensureSourceActiveSync: still mode=0x" + Integer.toHexString(endMode) + " for " + source);
        return MODE_SWITCH_FAILED;
    }

    /** Stock audio source change without opening the player (runs ModeManager IPC off the UI thread). */
    static boolean changeSource(Context context, final String source) {
        final Context appCtx = context.getApplicationContext();
        if ("fm".equals(source) || "am".equals(source)) {
            final int radioSeq = sourceSwitchSeq.incrementAndGet();   // 대기 중인 이전 BT/스트리밍 폴백이 라디오 전환을 덮지 않게 무효화
            final int radioMode = "fm".equals(source) ? 0x02 : 0x04;
            // ModeManager.changeMode 는 FM1_SHORTCUT(EXTRA_RUNNING_STATE=1)을 보내 순정 라디오 화면이 앞으로 뜬다.
            // 순정 라디오의 VIT_NOTI_AV_MODE_CHANGE(Value2=0, DealerMode=1)는 화면을 띄우지 않고 소리만 바꾼다.
            Intent intent = new Intent(MODE_CHANGE).setPackage(PACKAGE)
                .putExtra("Value1", "fm".equals(source) ? 1 : 2)
                .putExtra("Value2", 0)
                .putExtra("DealerMode", 1);
            try {
                appCtx.sendBroadcast(MediaKeys.homePageZero());   // 팝업이 뜰 틈을 주지 않게 먼저 알린다
                appCtx.sendBroadcast(intent);
                MediaKeys.cancelStockPopup(appCtx, "radio");
                requestMediaRefresh(appCtx, false);
                Log.i(TAG, "changeSource radio bg " + source);
                modeWorker().postDelayed(new Runnable() {
                    @Override public void run() {
                        if (radioSeq != sourceSwitchSeq.get()) return;
                        int cur = currentMode(appCtx);
                        if (cur < 0 || modeMatchesSource(cur, source)) return;
                        Log.i(TAG, "changeSource " + source + " still mode=0x" + Integer.toHexString(cur) + " -> fallback");
                        invokeModeSwitch(appCtx, source, radioMode);
                    }
                }, 350);
                return true;
            } catch (RuntimeException failure) {
                Log.w(TAG, "changeSource radio " + source + " failed: " + failure);
                return false;
            }
        }
        final int mode;
        switch (source) {
            case "bt": mode = 0x36; break;
            // dumpsys com.hkmc.micom.mode 실차 확인: USB Audio = 0x31 (49, com.daudio.av.app.usbmusic). 0x21 은 미지원.
            case "usb": mode = 0x31; break;
            case "nature": mode = 0x81; break;
            case "genie": mode = 0x83; break;
            case "melon": mode = 0x84; break;
            case "carplay": mode = 0x73; break;
            case "aa": mode = 0x74; break;
            default: return false;
        }
        final int seq = sourceSwitchSeq.incrementAndGet();
        try {
            appCtx.sendBroadcast(MediaKeys.homePageZero());
        } catch (RuntimeException ignored) { }
        MediaKeys.cancelStockPopup(appCtx, source);
        requestMediaRefresh(appCtx, "bt".equals(source) || "usb".equals(source));

        if ("bt".equals(source)) {
            // 순정 BTAudio 는 VIT_NOTI_AV_MODE_CHANGE(Value1=13, Value2=2)를 받으면 100ms+350ms 숏컷 지연 없이
            // 즉시 오디오 포커스를 요청하고 백그라운드로 BT 오디오를 시작한다(BTAudio.odex service/d 확인).
            try {
                Intent btBg = new Intent(MODE_CHANGE).setPackage(BT_PACKAGE)
                    .putExtra("Value1", 13)
                    .putExtra("Value2", 2);
                appCtx.sendBroadcast(btBg);
                Log.i(TAG, "changeSource bt fast broadcast sent");
            } catch (RuntimeException failure) {
                Log.w(TAG, "changeSource bt fast broadcast failed: " + failure);
            }
            // 서비스 미기동 등으로 120ms 안에 BT 모드로 안 바뀌었으면 ModeManager.launchModeByWidget 으로 폴백한다.
            modeWorker().postDelayed(new Runnable() {
                @Override public void run() {
                    if (seq != sourceSwitchSeq.get()) return;
                    if (currentMode(appCtx) == 0x36) {
                        Log.i(TAG, "changeSource bt already active via fast broadcast");
                        return;
                    }
                    invokeModeSwitch(appCtx, source, mode);
                }
            }, 120);
        } else {
            modeWorker().post(new Runnable() {
                @Override public void run() {
                    if (seq != sourceSwitchSeq.get()) return;
                    invokeModeSwitch(appCtx, source, mode);
                }
            });
        }
        // DMB(0x16/0x17) 등에서 launchModeByWidget 이 무시되는 경우를 대비해 모든 음원에 changeMode 폴백 검증을 둔다.
        modeWorker().postDelayed(new Runnable() {
            @Override public void run() {
                if (seq != sourceSwitchSeq.get()) return;
                int cur = currentMode(appCtx);
                if (cur < 0 || modeMatchesSource(cur, source)) {
                    Log.i(TAG, "changeSource " + source + " active mode=0x" + Integer.toHexString(cur));
                    return;
                }
                Log.i(TAG, "changeSource " + source + " check mode=0x" + Integer.toHexString(cur)
                    + " -> fallback changeMode(0x" + Integer.toHexString(mode) + ")");
                invokeChangeModeFallback(appCtx, source, mode);
            }
        }, "bt".equals(source) ? 450 : 350);
        return true;
    }

    private static void invokeChangeModeFallback(Context appCtx, String source, int mode) {
        Object manager = modeManager(appCtx);
        if (manager != null && changeModeMethod != null) {
            try {
                Object result = changeModeMethod.invoke(manager, mode, false);
                MediaKeys.cancelStockPopup(appCtx, source);
                Log.i(TAG, "changeSource " + source + " fallback changeMode(0x"
                    + Integer.toHexString(mode) + ") -> " + result);
            } catch (Exception | LinkageError failure) {
                Log.w(TAG, "changeSource " + source + " fallback failed: " + failure);
            }
        }
    }

    private static void invokeModeSwitch(Context appCtx, String source, int mode) {
        Object manager = modeManager(appCtx);
        if (manager == null) return;
        if (launchModeByWidgetMethod != null) {
            try {
                launchModeByWidgetMethod.invoke(manager, mode, false);
                MediaKeys.cancelStockPopup(appCtx, source);
                Log.i(TAG, "launchModeByWidget 0x" + Integer.toHexString(mode) + " bg");
                return;
            } catch (Exception | LinkageError widgetFailure) {
                Log.w(TAG, "launchModeByWidget " + source + " failed: " + widgetFailure);
            }
        }
        if (changeModeMethod != null) {
            try {
                Object result = changeModeMethod.invoke(manager, mode, false);
                MediaKeys.cancelStockPopup(appCtx, source);
                Log.i(TAG, "changeMode 0x" + Integer.toHexString(mode) + " -> " + result);
            } catch (Exception | LinkageError failure) {
                Log.w(TAG, "changeMode " + source + " failed: " + failure);
            }
        }
    }

    /**
     * 자연의 소리 목록(차의 순정 HKMC_NatureSound, 2026-11-24 실차 순정 목록 화면을 그대로 읽음): 10개, 이 순서.
     * 이름(차 언어)과 배경 사진은 순정 앱에서 읽는다(그림을 테마에 넣지 않는다). [{name, art(data: URL)}]
     */
    private static final String NATURE = "com.hkmc.av.app.naturesound";
    private static final String[][] NATURE_SOUNDS = {
        {"forest_sound", "sound_bg_forest"}, {"waves_sound", "sound_bg_sea_wave"}, {"city_sound", "sound_bg_city"},
        {"space_sound", "sound_bg_space"}, {"rain_sound", "sound_bg_rain"}, {"cathedral_sound", "sound_bg_cathedral"},
        {"meditation_sound", "sound_bg_temple"}, {"spring_sound", "sound_bg_spring"}, {"summer_sound", "sound_bg_summer"},
        {"autumn_sound", "sound_bg_autumn"}};
    private volatile String natureJson;
    private final Map<Integer, Integer> natureResIds = new java.util.concurrent.ConcurrentHashMap<>();

    /** 첫 자연의 소리 진입 때 UI가 멈추지 않도록 목록 이름·리소스 ID만 미리 준비한다(그림 디코딩은 화면에 보일 때 1장씩). */
    void preloadNatureList() {
        if (natureJson != null) return;
        modeWorker().post(new Runnable() {
            @Override public void run() { natureList(); }
        });
    }

    private synchronized Resources natureResources() {
        if (cachedNatureRes != null) return cachedNatureRes;
        try {
            cachedNatureRes = app.createPackageContext(NATURE, 0).getResources();
        } catch (Exception failure) {
            Log.w(TAG, "nature resources failed: " + failure);
        }
        return cachedNatureRes;
    }

    private synchronized Resources radioResources() {
        if (cachedRadioRes != null) return cachedRadioRes;
        try {
            cachedRadioRes = app.createPackageContext(PACKAGE, 0).getResources();
        } catch (Exception failure) {
            Log.w(TAG, "radio resources failed: " + failure);
        }
        return cachedRadioRes;
    }

    synchronized String natureList() {
        if (natureJson != null) return natureJson;
        JSONArray out = new JSONArray();
        try {
            Resources res = natureResources();
            if (res != null) {
                for (String[] sound : NATURE_SOUNDS) {
                    int name = res.getIdentifier(sound[0], "string", NATURE);
                    if (name == 0) continue;
                    int art = sound[1].isEmpty() ? 0 : res.getIdentifier(sound[1], "drawable", NATURE);
                    int idx = out.length();
                    if (art != 0) natureResIds.put(idx, art);
                    // 사진 바이트는 shouldInterceptRequest(natureArt)가 화면에 실제로 필요한 항목만 지연 디코딩·캐시한다:
                    // 부팅 직후 1~2MB PNG 10장을 한꺼번에 디코딩·압축하면 k8home-mode 스레드가 2.9초 CPU를 점유했다(실차 2026-11-27).
                    out.put(new JSONObject().put("name", res.getString(name))
                        .put("art", art == 0 ? "" : NATURE_ART_URL + idx + ".jpg"));
                }
            }
        } catch (Exception failure) {
            Log.w(TAG, "nature list failed: " + failure);
        }
        Log.i(TAG, "nature list " + out.length());
        if (out.length() > 0) natureJson = out.toString();
        return out.toString();
    }

    static final String NATURE_ART_URL = "file:///android_asset/k8nature/";
    static final String RADIO_LOGO_URL = "file:///android_asset/k8radio/";
    private final Map<Integer, byte[]> natureArt = new java.util.concurrent.ConcurrentHashMap<>();

    /** JPEG bytes for a nature list picture link ("…/k8nature/3.jpg"), decoded lazily on WebView worker thread. */
    byte[] natureArt(String url) {
        try {
            int idx = Integer.parseInt(url.substring(NATURE_ART_URL.length()).replaceAll("\\.jpg.*$", ""));
            byte[] cached = natureArt.get(idx);
            if (cached != null) return cached;
            Integer resId = natureResIds.get(idx);
            if (resId == null || resId == 0) {
                natureList();
                resId = natureResIds.get(idx);
            }
            if (resId == null || resId == 0) return null;
            Resources res = natureResources();
            if (res == null) return null;
            byte[] jpeg = jpeg(res, resId, 960);
            if (jpeg != null) natureArt.put(idx, jpeg);
            return jpeg;
        } catch (RuntimeException bad) {
            return null;
        }
    }

    /** Drawable as JPEG bytes, decoded at about maxWidth (the stock photos are 1~2 MB PNGs). */
    private static byte[] jpeg(Resources res, int id, int maxWidth) {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeResource(res, id, bounds);
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = 1;
        while (bounds.outWidth / (opts.inSampleSize * 2) >= maxWidth) opts.inSampleSize *= 2;
        Bitmap bitmap = BitmapFactory.decodeResource(res, id, opts);
        if (bitmap == null) return null;
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        bitmap.compress(Bitmap.CompressFormat.JPEG, 85, out);
        bitmap.recycle();
        return out.toByteArray();
    }

    /**
     * USB 음악을 지금 쓸 수 있는지(ModeManager.getMediaStatus(0x31), dumpsys com.hkmc.micom.mode 의 Status 값).
     * USB 저장장치가 없으면 0 이고 launchModeByWidget/changeMode 가 "Mode is not available" 로 거절돼(실차 test111)
     * 블루투스가 그대로 재생됐다. 모르면 false(전처럼 전환을 시도한다).
     */
    /**
     * 후방·어라운드뷰(SVM) 카메라 화면이 켜져 있나(ModeManager.isRearViewOn). 어라운드뷰 버튼으로 켜면
     * SYSTEM_STATE_REARVIEW_ON 방송 없이 RearView 상태만 바뀐다(실차 2026-12-03 15:00:17, 각 앱 onRearViewStatusChanged(true)).
     * 바인더 조회라 UI 스레드가 아닌 곳에서 부른다. 모르면 false.
     */
    private static boolean rearViewErrLogged;

    static boolean rearViewOn(Context context) {
        boolean on;
        try {
            Object manager = modeManager(context);
            on = manager != null && isRearViewOnMethod != null && Boolean.TRUE.equals(isRearViewOnMethod.invoke(manager));
            rearViewErrLogged = false;
        } catch (Exception | LinkageError failure) {
            if (!rearViewErrLogged) {
                rearViewErrLogged = true;
                Log.w(TAG, "isRearViewOn failed (keeping last=" + lastRearView + "): " + failure);
            }
            on = lastRearView;
        }
        lastRearView = on;
        lastRearViewAt = android.os.SystemClock.elapsedRealtime();
        return on;
    }

    private static volatile boolean lastRearView;
    private static volatile long lastRearViewAt;

    /**
     * 1.0.142(렉 점검): UI 스레드용. 하단바 감시(0.4초)가 syncClimateRail·syncCallBanner 등에서 이 바인더 조회를
     * 한 번에 2~4회씩 UI 스레드로 불렀다. 배경 스레드(하단바 상태 수집)가 maxAgeMs 안에 잰 값이 있으면 그 값을 쓰고,
     * 없으면 예전처럼 직접 조회한다. 후방카메라가 켜지면 배경 스레드가 그 자리에서 세션을 끝내므로(안전 차단 경로는 그대로)
     * 최근값을 써도 카메라 위에 창을 새로 붙이지 않는다.
     */
    static boolean rearViewOnRecent(Context context, long maxAgeMs) {
        long at = lastRearViewAt;
        if (at != 0 && android.os.SystemClock.elapsedRealtime() - at <= maxAgeMs) return lastRearView;
        return rearViewOn(context);
    }

    static boolean usbUnavailable(Context context) {
        try {
            Object manager = modeManager(context);
            if (manager == null || getMediaStatusMethod == null) return false;
            int status = ((Number) getMediaStatusMethod.invoke(manager, 0x31)).intValue();
            if (status == 0) Log.i(TAG, "changeSource usb skipped: USB Audio not available (status 0)");
            return status == 0;
        } catch (Exception | LinkageError failure) {
            Log.w(TAG, "getMediaStatus usb failed: " + failure);
            return false;
        }
    }

    static boolean mediaAvailable(Context context, int modeType) {
        try {
            Object manager = modeManager(context);
            if (manager == null || getMediaStatusMethod == null) return true;
            return ((Number) getMediaStatusMethod.invoke(manager, modeType)).intValue() != 0;
        } catch (Exception | LinkageError failure) {
            return true;
        }
    }

    static String mediaHubStatusJson(Context context) {
        JSONObject out = new JSONObject();
        try {
            int cur = currentMode(context);
            String[] mapped = StockMedia.modeSource(cur);
            out.put("mode", cur);
            out.put("source", mapped != null ? mapped[0] : "");
            out.put("usb", mediaAvailable(context, 0x31));
            out.put("usbVideo", mediaAvailable(context, 0x32));
            out.put("bt", mediaAvailable(context, 0x36));
            out.put("dmb", mediaAvailable(context, 0x16));
        } catch (JSONException ignored) { }
        return out.toString();
    }

    /** Stock current audio mode (ModeManager.getCurrentMode, same as the stock home widget), -1 when unknown. */
    static int currentMode(Context context) {
        try {
            Object manager = modeManager(context);
            if (manager == null || getCurrentModeMethod == null) return -1;
            return ((Number) getCurrentModeMethod.invoke(manager)).intValue();
        } catch (Exception | LinkageError failure) {
            Log.w(TAG, "getCurrentMode failed: " + failure);
            return -1;
        }
    }

    /** URL of the stock logo for a station name ("KBS 2FM (Cool FM) [수도권]"), served by shouldInterceptRequest. */
    String logo(String station) {
        if (station == null) return "";
        String name = station.replaceAll("\\s*\\[[^\\]]*\\]\\s*$", "").trim();
        if (name.isEmpty()) return "";
        if (logoCache.containsKey(name)) return logoCache.get(name);
        String drawable = names().get(name);
        if (drawable == null && logoNamesLower != null) drawable = logoNamesLower.get(name.toLowerCase(Locale.ROOT));
        String url = (drawable != null && !drawable.isEmpty()) ? RADIO_LOGO_URL + drawable + ".png" : "";
        logoCache.put(name, url);
        return url;
    }

    /**
     * 1.0.179 (이슈 #34): DMB 방송국 이름("KBS STAR", "MBC DMB", "SBS u TV", "YTN DMB", "EBS" 등)을
     * 순정 HKMC_Radio 내장 방송사 PNG 로고 URL 로 매핑한다.
     */
    private static final String[][] DMB_STATION_LOGOS = {
        {"KBS", "img_radio_logo_0x04"},
        {"MBC", "img_radio_logo_0x09"},
        {"SBS", "img_radio_logo_0x0d"},
        {"EBS", "img_radio_logo_0x0b"},
        {"YTN", "img_radio_logo_0x22"},
        {"CBS", "img_radio_logo_0x18"},
        {"TBS", "img_radio_logo_0x23"},
        {"TBN", "img_radio_logo_0x1e"},
        {"FEBC", "img_radio_logo_0x1a"},
        {"BBS", "img_radio_logo_0x1b"},
        {"CPBC", "img_radio_logo_0x1c"},
        {"WBS", "img_radio_logo_0x1d"},
        {"KNN", "img_radio_logo_0x11"},
        {"TBC", "img_radio_logo_0x14"},
        {"KBC", "img_radio_logo_0x15"},
        {"TJB", "img_radio_logo_0x0f"},
        {"CJB", "img_radio_logo_0x10"},
        {"G1", "img_radio_logo_0x0e"},
        {"JTV", "img_radio_logo_0x16"},
        {"UBC", "img_radio_logo_0x13"},
        {"JIBS", "img_radio_logo_0x17"},
        {"OBS", "img_radio_logo_0x26"},
    };

    static String dmbLogoDrawable(String channelName) {
        if (channelName == null) return "";
        String upper = channelName.toUpperCase(Locale.ROOT).trim();
        if (upper.isEmpty()) return "";
        for (String[] pair : DMB_STATION_LOGOS) {
            if (upper.contains(pair[0])) return pair[1];
        }
        if (upper.contains("국악")) return "img_radio_logo_0x1f";
        if (upper.contains("국방")) return "img_radio_logo_0x20";
        if (upper.contains("경인")) return "img_radio_logo_0x26";
        return "";
    }

    String dmbLogo(String channelName) {
        String direct = logo(channelName);
        if (!direct.isEmpty()) return direct;
        String drawable = dmbLogoDrawable(channelName);
        return drawable.isEmpty() ? "" : (RADIO_LOGO_URL + drawable + ".png");
    }

    /** PNG bytes for a radio logo URL ("…/k8radio/img_radio_logo_0xNN.png"), loaded on WebView worker thread. */
    byte[] logoBytes(String url) {
        if (url == null || !url.startsWith(RADIO_LOGO_URL)) return null;
        String drawable = url.substring(RADIO_LOGO_URL.length()).replaceAll("\\.png.*$", "");
        if (drawable.isEmpty() || !drawable.matches("[A-Za-z0-9_]+")) return null;
        byte[] cached = logoBytesCache.get(drawable);
        if (cached != null) return cached.length == 0 ? null : cached;
        Resources res = radioResources();
        if (res == null) return null;
        byte[] result = null;
        try {
            int id = res.getIdentifier(drawable, "drawable", PACKAGE);
            if (id != 0) {
                android.util.TypedValue tv = new android.util.TypedValue();
                res.getValue(id, tv, true);
                String path = tv.string == null ? "" : tv.string.toString().toLowerCase(Locale.ROOT);
                if (path.endsWith(".png") && !path.endsWith(".9.png")) {
                    // 원본 PNG 바이트를 디코딩·재압축 없이 그대로 읽어 JavaBridge/CPU 랙을 없앤다(실차 2026-11-27).
                    try (java.io.InputStream in = res.openRawResource(id)) {
                        ByteArrayOutputStream buf = new ByteArrayOutputStream();
                        byte[] chunk = new byte[4096];
                        int n;
                        while ((n = in.read(chunk)) >= 0) buf.write(chunk, 0, n);
                        result = buf.toByteArray();
                    }
                } else {
                    Bitmap bitmap = BitmapFactory.decodeResource(res, id);
                    if (bitmap != null) {
                        ByteArrayOutputStream png = new ByteArrayOutputStream();
                        bitmap.compress(Bitmap.CompressFormat.PNG, 100, png);
                        bitmap.recycle();
                        result = png.toByteArray();
                    }
                }
            }
        } catch (Exception failure) {
            Log.w(TAG, "logoBytes " + drawable + " failed: " + failure);
        }
        logoBytesCache.put(drawable, result == null ? new byte[0] : result);
        return result;
    }

    private Map<String, String> names() {
        if (logoNames != null) return logoNames;
        logoNames = new HashMap<>();
        logoNamesLower = new HashMap<>();
        try (BufferedReader in = new BufferedReader(new InputStreamReader(app.getAssets().open("radio_logos.tsv"), "UTF-8"))) {
            for (String line; (line = in.readLine()) != null; ) {
                int tab = line.indexOf('\t');
                if (tab > 0) {
                    String key = line.substring(tab + 1).trim();
                    String val = line.substring(0, tab);
                    logoNames.put(key, val);
                    logoNamesLower.put(key.toLowerCase(Locale.ROOT), val);
                }
            }
        } catch (Exception failure) {
            Log.w(TAG, "logo table missing", failure);
        }
        return logoNames;
    }
}
