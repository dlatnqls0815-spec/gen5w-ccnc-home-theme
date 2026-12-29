package io.github.k8home;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Environment;
import android.os.Handler;
import android.os.HandlerThread;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 테마 설정을 앱 밖에 백업해 두고, 새로 설치된 뒤 처음 켜질 때 되살린다.
 *
 * NEMESIS "install --update" 는 덮어 설치가 아니라 지우고 다시 설치한다(실차 2026-12-03 14:54:
 * "Force stopping io.github.k8home … uninstall pkg" → PACKAGE_REMOVED → PACKAGE_ADDED). 그래서 앱 데이터
 * (SharedPreferences: 홈 배치·테마 옵션·바로가기·프로젝션)가 업데이트마다 지워졌다.
 *
 * 백업 위치(둘 다 쓰고, 되살릴 때는 더 최근 것):
 *  - /data/nemesis/logs/k8home.keys/theme-settings.json : 설치 스크립트가 777 로 만드는 폴더, 업데이트 뒤에도 남음(exsl.seen 확인)
 *  - /sdcard/K8Home/theme-settings.json
 * 되살리는 조건: 이 앱 데이터에 "backup_state/initialized" 가 없을 때(= 새 데이터 폴더)만. 한 번이라도 켜진 설치에서는
 * 지금 값을 덮지 않는다.
 */
final class SettingsBackup {
    private static final String TAG = "K8SettingsBackup";
    // 1.0.230: 가사 싱크(공통·곡별, K8LocalLyricsStore)와 알림 설정(CarBridgeService)도 업데이트 뒤에 남긴다.
    private static final String[] FILES = {ThemePrefs.FILE, "display", "shortcuts", "projection", "vehicle_caps",
        "ccnc_lyrics_offset", "k8home_bridge_notif_cfg"};
    private static final String STATE = "backup_state";
    private static final String NAME = "theme-settings.json";
    private static final File NEMESIS_DIR = new File("/data/nemesis/logs/k8home.keys");
    // 1.0.11: 1.5초 → 10초. 음원을 바꿀 때마다(미디어 허브 최근 순서) 사진까지 든 백업(수 MB)을 두 곳에 fsync 했다 → 몰아서 한 번.
    private static final long SAVE_DELAY_MS = 10000;

    private static boolean started;
    private static Handler worker;
    private static Context app;
    // getSharedPreferences 는 리스너를 약하게 잡으므로 여기서 붙잡아 둔다.
    private static final List<SharedPreferences.OnSharedPreferenceChangeListener> LISTENERS = new ArrayList<>();
    private static final Runnable SAVE = new Runnable() {
        @Override public void run() { save(); }
    };

    private SettingsBackup() { }

    /** Application.onCreate 에서 다른 화면·서비스가 설정을 읽기 전에 한 번 부른다. */
    static synchronized void start(Context context) {
        if (started) return;
        started = true;
        app = context.getApplicationContext();
        HandlerThread thread = new HandlerThread("k8home-settings-backup", android.os.Process.THREAD_PRIORITY_BACKGROUND);
        thread.start();
        worker = new Handler(thread.getLooper());

        SharedPreferences state = app.getSharedPreferences(STATE, Context.MODE_PRIVATE);
        if (!state.getBoolean("initialized", false)) {
            boolean restored = restore();
            if (restored || !StorageGuard.isStorageBlocked()) {
                state.edit().putBoolean("initialized", true).commit();
            }
        }
        SharedPreferences.OnSharedPreferenceChangeListener listener = new SharedPreferences.OnSharedPreferenceChangeListener() {
            @Override public void onSharedPreferenceChanged(SharedPreferences prefs, String key) { scheduleSave(); }
        };
        LISTENERS.add(listener);
        for (String file : FILES) app.getSharedPreferences(file, Context.MODE_PRIVATE).registerOnSharedPreferenceChangeListener(listener);
        // 이미 백업이 있으면 매 부팅마다 수 MB(사진 포함)를 중복 fsync 하지 않고 실제 설정 변경 시에만 저장한다.
        worker.post(new Runnable() {
            @Override public void run() {
                if (newest() == null) save();
            }
        });
    }

    private static void scheduleSave() {
        Handler h = worker;
        if (h == null) return;
        h.removeCallbacks(SAVE);
        h.postDelayed(SAVE, SAVE_DELAY_MS);
    }

    private static boolean restore() {
        File source = newest();
        if (source == null) return false;
        try {
            JSONObject root = new JSONObject(readText(source));
            JSONObject files = root.getJSONObject("files");
            int count = 0;
            for (String file : FILES) {
                JSONObject entries = files.optJSONObject(file);
                if (entries == null) continue;
                SharedPreferences.Editor edit = app.getSharedPreferences(file, Context.MODE_PRIVATE).edit();
                Iterator<String> keys = entries.keys();
                while (keys.hasNext()) {
                    String key = keys.next();
                    JSONObject item = entries.optJSONObject(key);
                    if (item == null) continue;
                    String type = item.optString("t");
                    if ("s".equals(type)) edit.putString(key, item.optString("v"));
                    else if ("b".equals(type)) edit.putBoolean(key, item.optBoolean("v"));
                    else if ("i".equals(type)) edit.putInt(key, item.optInt("v"));
                    else if ("l".equals(type)) edit.putLong(key, item.optLong("v"));
                    else if ("f".equals(type)) edit.putFloat(key, (float) item.optDouble("v"));
                    else if ("set".equals(type)) {
                        JSONArray array = item.optJSONArray("v");
                        Set<String> set = new HashSet<>();
                        if (array != null) for (int i = 0; i < array.length(); i++) set.add(array.optString(i));
                        edit.putStringSet(key, set);
                    } else continue;
                    count++;
                }
                edit.commit();
            }
            Log.i(TAG, "restored " + count + " settings from " + source);
            return true;
        } catch (Exception failure) {
            Log.w(TAG, "restore " + source + " failed: " + failure);
            return false;
        }
    }

    private static void save() {
        try {
            JSONObject files = new JSONObject();
            for (String file : FILES) {
                JSONObject entries = new JSONObject();
                for (Map.Entry<String, ?> e : app.getSharedPreferences(file, Context.MODE_PRIVATE).getAll().entrySet()) {
                    Object value = e.getValue();
                    JSONObject item = new JSONObject();
                    if (value instanceof String) item.put("t", "s").put("v", value);
                    else if (value instanceof Boolean) item.put("t", "b").put("v", value);
                    else if (value instanceof Integer) item.put("t", "i").put("v", value);
                    else if (value instanceof Long) item.put("t", "l").put("v", value);
                    else if (value instanceof Float) item.put("t", "f").put("v", ((Float) value).doubleValue());
                    else if (value instanceof Set) {
                        JSONArray array = new JSONArray();
                        for (Object s : (Set<?>) value) array.put(String.valueOf(s));
                        item.put("t", "set").put("v", array);
                    } else continue;
                    entries.put(e.getKey(), item);
                }
                files.put(file, entries);
            }
            String text = new JSONObject().put("v", 1).put("saved", System.currentTimeMillis()).put("files", files).toString();
            int ok = 0;
            for (File dir : dirs()) if (write(dir, text)) ok++;
            if (ok == 0) Log.w(TAG, "settings backup: no writable place");
        } catch (Exception failure) {
            Log.w(TAG, "settings backup failed: " + failure);
        }
    }

    private static File[] dirs() {
        return new File[] { NEMESIS_DIR, new File(Environment.getExternalStorageDirectory(), "K8Home") };
    }

    private static File newest() {
        File best = null;
        for (File dir : dirs()) {
            File f = new File(dir, NAME);
            if (f.isFile() && f.canRead() && f.length() > 0 && (best == null || f.lastModified() > best.lastModified())) best = f;
        }
        return best;
    }

    /** 임시 파일에 쓰고 이름을 바꿔, 쓰다가 꺼져도 앞 백업이 깨지지 않게 한다. 다시 설치돼 uid 가 바뀌어도 읽히게 모두 읽기 허용. */
    private static boolean write(File dir, String text) {
        try {
            if (!dir.isDirectory() && !dir.mkdirs()) return false;
            File tmp = new File(dir, NAME + ".tmp");
            FileOutputStream out = new FileOutputStream(tmp);
            try {
                out.write(text.getBytes("UTF-8"));
                out.getFD().sync();
            } finally {
                out.close();
            }
            tmp.setReadable(true, false);
            File target = new File(dir, NAME);
            if (!tmp.renameTo(target)) {
                tmp.delete();
                return false;
            }
            return true;
        } catch (IOException | RuntimeException failure) {
            return false;
        }
    }

    private static String readText(File file) throws IOException {
        FileInputStream in = new FileInputStream(file);
        try {
            byte[] data = new byte[(int) Math.min(file.length(), 4 * 1024 * 1024)];
            int at = 0;
            while (at < data.length) {
                int n = in.read(data, at, data.length - at);
                if (n < 0) break;
                at += n;
            }
            return new String(data, 0, at, "UTF-8");
        } finally {
            in.close();
        }
    }
}
