package io.github.k8home.bridge.core;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import io.github.k8home.bridge.core.BridgeModels;
import io.github.k8home.bridge.core.BridgeProtocol;
import io.github.k8home.bridge.core.MiniJson;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Shared local lyrics store compatible with k8-ccnc-home-theme's StockLyrics format:
 *   /sdcard/K8Home/lyrics/<hex(hashCode(title + "\n" + artist))>.json
 *   /data/nemesis/logs/k8home.keys/lyrics/<hex>.json
 *   JSON: {"synced": "...", "plain": "...", "album": "..."}
 *
 * Reuses all existing K8 Home Theme & USB-imported lyrics immediately (0ms, offline),
 * and writes back newly fetched phone lyrics so both apps share one lyrics cache.
 */
public final class K8LocalLyricsStore {
    public interface LookupCallback {
        void onResult(String key, BridgeModels.LyricsResp hitOrNull);
    }

    private static final String OFFSET_PREFS = "ccnc_lyrics_offset";
    private static final String KEY_GLOBAL_OFFSET = "__global_bt_offset__";

    private final Context app;
    private final File k8PrimaryDir;
    private final File k8BackupDir;
    private final File ownCacheDir;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private volatile String lastSavedSig = "";

    public K8LocalLyricsStore(Context context) {
        this.app = context.getApplicationContext();
        this.k8PrimaryDir = new File(Environment.getExternalStorageDirectory(), "K8Home/lyrics");
        this.k8BackupDir = new File("/data/nemesis/logs/k8home.keys/lyrics");
        this.ownCacheDir = new File(app.getCacheDir(), "lyrics_v1");
    }

    public static String keyFor(String title, String artist) {
        String t = title == null ? "" : title.trim();
        String a = artist == null ? "" : artist.trim();
        return t + "\n" + a;
    }

    public void lookupAsync(final String title, final String artist, final LookupCallback cb) {
        final String key = keyFor(title, artist);
        if (title == null || title.trim().isEmpty()) {
            main.post(new Runnable() { @Override public void run() { cb.onResult(key, null); } });
            return;
        }
        io.execute(new Runnable() {
            @Override public void run() {
                final BridgeModels.LyricsResp hit = readLocal(key, title.trim(), artist == null ? "" : artist.trim());
                main.post(new Runnable() { @Override public void run() { cb.onResult(key, hit); } });
            }
        });
    }

    public void saveAsync(final BridgeModels.LyricsResp resp) {
        if (resp == null || !resp.found) return;
        if (resp.syncedLrc.isEmpty() && resp.plain.isEmpty()) return;
        final String key = resp.key.isEmpty() ? keyFor(resp.title, resp.artist) : resp.key;
        final String sig = key + "|" + resp.syncedLrc.length() + "|" + resp.plain.length() + "|" + resp.source;
        if (sig.equals(lastSavedSig)) return;
        lastSavedSig = sig;
        io.execute(new Runnable() {
            @Override public void run() {
                String name = Integer.toHexString(key.hashCode()) + ".json";
                Map<String, Object> m = new LinkedHashMap<String, Object>();
                if (!resp.syncedLrc.isEmpty()) m.put("synced", resp.syncedLrc);
                if (!resp.plain.isEmpty()) m.put("plain", resp.plain);
                if (!resp.source.isEmpty()) m.put("source", resp.source);
                byte[] data = MiniJson.stringify(m).getBytes(BridgeProtocol.UTF_8);
                writeSafe(k8PrimaryDir, name, data);
                writeSafe(ownCacheDir, name, data);
            }
        });
    }

    /** Total effective offset = global Bluetooth car delay + per-song fine adjustment. */
    public int getOffsetMs(String key) {
        return getGlobalOffsetMs() + getSongOffsetMs(key);
    }

    public int getGlobalOffsetMs() {
        return app.getSharedPreferences(OFFSET_PREFS, Context.MODE_PRIVATE)
            .getInt(KEY_GLOBAL_OFFSET, 0);
    }

    public int adjustGlobalOffsetMs(int deltaMs) {
        int next = Math.max(-5000, Math.min(5000, getGlobalOffsetMs() + deltaMs));
        setGlobalOffsetMs(next);
        return next;
    }

    public void setGlobalOffsetMs(int ms) {
        SharedPreferences sp = app.getSharedPreferences(OFFSET_PREFS, Context.MODE_PRIVATE);
        SharedPreferences.Editor ed = sp.edit();
        if (ms == 0) ed.remove(KEY_GLOBAL_OFFSET);
        else ed.putInt(KEY_GLOBAL_OFFSET, Math.max(-5000, Math.min(5000, ms)));
        ed.apply();
    }

    public int getSongOffsetMs(String key) {
        if (key == null || key.isEmpty()) return 0;
        return app.getSharedPreferences(OFFSET_PREFS, Context.MODE_PRIVATE)
            .getInt(Integer.toHexString(key.hashCode()), 0);
    }

    public int adjustOffsetMs(String key, int deltaMs) {
        if (key == null || key.isEmpty()) return 0;
        int next = Math.max(-10000, Math.min(10000, getSongOffsetMs(key) + deltaMs));
        setOffsetMs(key, next);
        return getOffsetMs(key);
    }

    public void setOffsetMs(String key, int ms) {
        if (key == null || key.isEmpty()) return;
        SharedPreferences sp = app.getSharedPreferences(OFFSET_PREFS, Context.MODE_PRIVATE);
        int keepGlobal = sp.getInt(KEY_GLOBAL_OFFSET, 0);
        SharedPreferences.Editor ed = sp.edit();
        if (sp.getAll().size() > 1000) {
            ed.clear();
            if (keepGlobal != 0) ed.putInt(KEY_GLOBAL_OFFSET, keepGlobal);
        }
        String h = Integer.toHexString(key.hashCode());
        if (ms == 0) ed.remove(h); else ed.putInt(h, Math.max(-10000, Math.min(10000, ms)));
        ed.apply();
    }

    public void registerOffsetListener(SharedPreferences.OnSharedPreferenceChangeListener listener) {
        if (listener == null) return;
        app.getSharedPreferences(OFFSET_PREFS, Context.MODE_PRIVATE)
            .registerOnSharedPreferenceChangeListener(listener);
    }

    public void unregisterOffsetListener(SharedPreferences.OnSharedPreferenceChangeListener listener) {
        if (listener == null) return;
        app.getSharedPreferences(OFFSET_PREFS, Context.MODE_PRIVATE)
            .unregisterOnSharedPreferenceChangeListener(listener);
    }

    public void shutdown() {
        io.shutdownNow();
    }

    private BridgeModels.LyricsResp readLocal(String key, String title, String artist) {
        String name = Integer.toHexString(key.hashCode()) + ".json";
        BridgeModels.LyricsResp hit = readFile(new File(k8PrimaryDir, name), key, title, artist, "K8 가사 캐시");
        if (hit != null) return hit;
        hit = readFile(new File(k8BackupDir, name), key, title, artist, "K8 가사 캐시");
        if (hit != null) return hit;
        return readFile(new File(ownCacheDir, name), key, title, artist, "저장된 가사");
    }

    private static BridgeModels.LyricsResp readFile(File f, String key, String title, String artist, String defaultSrc) {
        if (f == null || !f.isFile() || f.length() <= 2 || f.length() > 256 * 1024) return null;
        try {
            FileInputStream in = new FileInputStream(f);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try {
                byte[] buf = new byte[4096];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            } finally {
                in.close();
            }
            String json = new String(out.toByteArray(), BridgeProtocol.UTF_8);
            Map<String, Object> m = MiniJson.parseObject(json);
            if (MiniJson.bool(m, "none", false)) return null;
            String synced = MiniJson.str(m, "synced", "");
            String plain = MiniJson.str(m, "plain", "");
            if (synced.isEmpty() && plain.isEmpty()) return null;
            String src = MiniJson.str(m, "source", defaultSrc);
            return new BridgeModels.LyricsResp(key, title, artist, synced, plain, src, true);
        } catch (IOException | RuntimeException ignored) {
            return null;
        }
    }

    private static void writeSafe(File dir, String name, byte[] data) {
        try {
            if (!dir.exists() && !dir.mkdirs()) return;
            File tmp = new File(dir, name + ".tmp");
            File target = new File(dir, name);
            FileOutputStream out = new FileOutputStream(tmp);
            try { out.write(data); } finally { out.close(); }
            if (!tmp.renameTo(target)) tmp.delete();
        } catch (IOException | SecurityException ignored) { }
    }
}
