package io.github.k8home.bridge.core;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;

/**
 * Shared local lyrics store compatible with k8-ccnc-home-theme's StockLyrics format:
 *   /sdcard/K8Home/lyrics/<hex(hashCode(title + "\n" + artist))>.json
 *   /data/nemesis/logs/k8home.keys/lyrics/<hex>.json
 *   JSON: {"synced": "...", "plain": "...", "album": "..."}
 *
 * Process-wide singleton via {@link #shared(Context)} keeps one background I/O thread,
 * avoids duplicate writes / .tmp collisions, caches offsets in memory (0 SharedPreferences
 * reads per karaoke tick), and pre-parses LRC on the worker thread.
 */
public final class K8LocalLyricsStore {
    public interface LookupCallback {
        void onResult(String key, BridgeModels.LyricsResp hitOrNull);
    }

    private static final String OFFSET_PREFS = "ccnc_lyrics_offset";
    private static final String KEY_GLOBAL_OFFSET = "__global_bt_offset__";
    private static volatile K8LocalLyricsStore sharedInstance;

    public static K8LocalLyricsStore shared(Context context) {
        K8LocalLyricsStore inst = sharedInstance;
        if (inst != null) return inst;
        synchronized (K8LocalLyricsStore.class) {
            if (sharedInstance == null) {
                sharedInstance = new K8LocalLyricsStore(context, true);
            }
            return sharedInstance;
        }
    }

    private final boolean shared;
    private final Context app;
    private final File k8PrimaryDir;
    private final File k8BackupDir;
    private final File ownCacheDir;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor(new ThreadFactory() {
        @Override public Thread newThread(final Runnable r) {
            return new Thread(new Runnable() {
                @Override public void run() {
                    try { Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND); }
                    catch (RuntimeException ignored) { }
                    r.run();
                }
            }, "bridge-lyrics-io");
        }
    });
    private final SharedPreferences offsetPrefs;
    private final ConcurrentHashMap<String, Integer> songOffsetCache = new ConcurrentHashMap<String, Integer>();
    private volatile int cachedGlobalOffsetMs;
    private volatile String lastSavedSig = "";

    private final SharedPreferences.OnSharedPreferenceChangeListener cacheSync =
        new SharedPreferences.OnSharedPreferenceChangeListener() {
            @Override public void onSharedPreferenceChanged(SharedPreferences sp, String key) {
                if (key == null) {
                    songOffsetCache.clear();
                    cachedGlobalOffsetMs = sp.getInt(KEY_GLOBAL_OFFSET, 0);
                } else if (KEY_GLOBAL_OFFSET.equals(key)) {
                    cachedGlobalOffsetMs = sp.getInt(KEY_GLOBAL_OFFSET, 0);
                } else {
                    if (sp.contains(key)) songOffsetCache.put(key, sp.getInt(key, 0));
                    else songOffsetCache.remove(key);
                }
            }
        };

    public K8LocalLyricsStore(Context context) {
        this(context, false);
    }

    private K8LocalLyricsStore(Context context, boolean shared) {
        this.shared = shared;
        this.app = context.getApplicationContext();
        this.k8PrimaryDir = new File(Environment.getExternalStorageDirectory(), "K8Home/lyrics");
        this.k8BackupDir = new File("/data/nemesis/logs/k8home.keys/lyrics");
        this.ownCacheDir = new File(app.getCacheDir(), "lyrics_v1");
        this.offsetPrefs = app.getSharedPreferences(OFFSET_PREFS, Context.MODE_PRIVATE);
        this.cachedGlobalOffsetMs = this.offsetPrefs.getInt(KEY_GLOBAL_OFFSET, 0);
        this.offsetPrefs.registerOnSharedPreferenceChangeListener(cacheSync);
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
                if (hit != null && hit.found && !hit.syncedLrc.isEmpty()) {
                    // Warm parsed lines off the main thread so all views hit O(1) cache.
                    LrcParser.parseCached(hit.syncedLrc);
                }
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
                if (!resp.syncedLrc.isEmpty()) LrcParser.parseCached(resp.syncedLrc);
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

    /** Total effective offset = global Bluetooth car delay + per-song fine adjustment (memory cached). */
    public int getOffsetMs(String key) {
        return cachedGlobalOffsetMs + getSongOffsetMs(key);
    }

    public int getGlobalOffsetMs() {
        return cachedGlobalOffsetMs;
    }

    public int adjustGlobalOffsetMs(int deltaMs) {
        int next = Math.max(-5000, Math.min(5000, getGlobalOffsetMs() + deltaMs));
        setGlobalOffsetMs(next);
        return next;
    }

    public void setGlobalOffsetMs(int ms) {
        int clamped = Math.max(-5000, Math.min(5000, ms));
        cachedGlobalOffsetMs = clamped;
        SharedPreferences.Editor ed = offsetPrefs.edit();
        if (clamped == 0) ed.remove(KEY_GLOBAL_OFFSET);
        else ed.putInt(KEY_GLOBAL_OFFSET, clamped);
        ed.apply();
    }

    public int getSongOffsetMs(String key) {
        if (key == null || key.isEmpty()) return 0;
        String h = Integer.toHexString(key.hashCode());
        Integer cached = songOffsetCache.get(h);
        if (cached != null) return cached.intValue();
        int val = offsetPrefs.getInt(h, 0);
        if (songOffsetCache.size() > 256) songOffsetCache.clear();
        songOffsetCache.put(h, val);
        return val;
    }

    public int adjustOffsetMs(String key, int deltaMs) {
        if (key == null || key.isEmpty()) return 0;
        int next = Math.max(-10000, Math.min(10000, getSongOffsetMs(key) + deltaMs));
        setOffsetMs(key, next);
        return getOffsetMs(key);
    }

    public void setOffsetMs(String key, int ms) {
        if (key == null || key.isEmpty()) return;
        int clamped = Math.max(-10000, Math.min(10000, ms));
        String h = Integer.toHexString(key.hashCode());
        SharedPreferences.Editor ed = offsetPrefs.edit();
        if (offsetPrefs.getAll().size() > 1000) {
            int keepGlobal = cachedGlobalOffsetMs;
            ed.clear();
            songOffsetCache.clear();
            if (keepGlobal != 0) ed.putInt(KEY_GLOBAL_OFFSET, keepGlobal);
        }
        if (clamped == 0) {
            ed.remove(h);
            songOffsetCache.put(h, 0);
        } else {
            ed.putInt(h, clamped);
            songOffsetCache.put(h, clamped);
        }
        ed.apply();
    }

    public void registerOffsetListener(SharedPreferences.OnSharedPreferenceChangeListener listener) {
        if (listener == null) return;
        offsetPrefs.registerOnSharedPreferenceChangeListener(listener);
    }

    public void unregisterOffsetListener(SharedPreferences.OnSharedPreferenceChangeListener listener) {
        if (listener == null) return;
        offsetPrefs.unregisterOnSharedPreferenceChangeListener(listener);
    }

    public void shutdown() {
        if (shared) return;
        offsetPrefs.unregisterOnSharedPreferenceChangeListener(cacheSync);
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
            File tmp = new File(dir, name + "." + Thread.currentThread().getId() + ".tmp");
            File target = new File(dir, name);
            FileOutputStream out = new FileOutputStream(tmp);
            try { out.write(data); } finally { out.close(); }
            if (!tmp.renameTo(target)) tmp.delete();
        } catch (IOException | SecurityException ignored) { }
    }
}
