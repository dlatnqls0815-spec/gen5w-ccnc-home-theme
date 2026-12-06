package io.github.k8home;

import android.content.Context;
import android.os.Environment;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * 가사 미리 받기(2026-12-06). 무선 안드로이드 오토 중에는 차 Wi-Fi 가 AA 용 핫스팟이라 인터넷이 없어
 * 새 가사를 못 받는다 → Wi-Fi(폰 핫스팟 등)가 있을 때 "내가 들을 곡"의 가사를 미리 받아
 * StockLyrics 의 오래 남는 폴더(/sdcard/K8Home/lyrics)에 넣어 둔다.
 *
 * - 자동: 곡이 바뀔 때마다 들은 곡 기록(/sdcard/K8Home/lyrics-history.json, 최근 500곡)에 넣고, Wi-Fi 면 그 곡 하나를 받는다.
 * - 버튼: 들은 곡 → USB 전체 곡 → 멜론·지니 재생 목록 순서로 모아, 없는 곡만 천천히(1.2초 간격) 받는다.
 * 가사는 각자 차에서 들을 곡만 받는다(묶음에 미리 넣어 배포하지 않음 — 가사 저작권).
 */
final class LyricsPrefetch {
    interface Listener { void onState(String json); }

    private static final String TAG = "K8LyricsPre";
    private static final int HISTORY_MAX = 500;
    private static final int RUN_MAX = 3000;
    private static final long NET_GAP_MS = 1200;

    private static LyricsPrefetch instance;

    static synchronized LyricsPrefetch get(Context context) {
        if (instance == null) instance = new LyricsPrefetch(context.getApplicationContext());
        return instance;
    }

    private final Context app;
    private final StockLyrics lyrics;
    private final File historyFile;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private volatile Listener listener;
    private volatile boolean running, stopRequested;
    private volatile int total, done, saved, none, failed;
    private volatile String phase = "";
    private volatile long lastPushAt;
    private String lastNotedKey = "";
    private StockPlaylist lists;   // 화면용과 따로(화면 쪽 요청을 취소하지 않게)

    private LyricsPrefetch(Context app) {
        this.app = app;
        this.lyrics = new StockLyrics(app);
        this.historyFile = new File(Environment.getExternalStorageDirectory(), "K8Home/lyrics-history.json");
    }

    void setListener(Listener l) { listener = l; }

    /** 곡이 바뀔 때(HomeActivity.syncMedia). 같은 곡이면 아무것도 안 한다. */
    void notePlayed(final String title, final String artist, long durationMs, String source) {
        if (title == null || title.trim().isEmpty()) return;
        if (!"bt".equals(source) && !"usb".equals(source) && !"melon".equals(source) && !"genie".equals(source)
                && !"aa".equals(source) && !"carplay".equals(source)) return;
        final String a = artist == null ? "" : artist;
        final String key = title + "\n" + a;
        synchronized (this) {
            if (key.equals(lastNotedKey)) return;
            lastNotedKey = key;
        }
        final int seconds = durationMs > 0 ? (int) (durationMs / 1000) : 0;
        worker.execute(new Runnable() {
            @Override public void run() {
                addHistory(title, a, seconds);
                if (running || !ThemePrefs.lyrics(app)) return;
                int r = lyrics.prefetchSync(key, title.trim(), a.trim(), seconds, always());
                if (r == StockLyrics.PRE_SAVED) Log.i(TAG, "saved while playing: " + title);
            }
        });
    }

    void start(final int userType) {
        if (running) { push(true); return; }
        running = true;
        stopRequested = false;
        total = done = saved = none = failed = 0;
        phase = "collect";
        push(true);
        worker.execute(new Runnable() {
            @Override public void run() {
                try {
                    runAll(userType);
                } catch (Throwable t) {
                    Log.w(TAG, "prefetch failed", t);
                    phase = "error";
                } finally {
                    running = false;
                    push(true);
                }
            }
        });
    }

    void stop() { stopRequested = true; }

    void pushState() { push(true); }

    private void runAll(int userType) {
        List<String[]> songs = new ArrayList<String[]>();   // {제목, 가수, 초}
        Set<String> seen = new HashSet<String>();
        addAll(songs, seen, readHistory());
        if (!stopRequested) addAll(songs, seen, fromList("usb", userType));
        if (!stopRequested) addAll(songs, seen, fromList("melon", userType));
        if (!stopRequested) addAll(songs, seen, fromList("genie", userType));
        total = Math.min(songs.size(), RUN_MAX);
        phase = "fetch";
        push(true);
        Log.i(TAG, "prefetch start: " + total + " songs");
        for (int i = 0; i < total; i++) {
            if (stopRequested) { phase = "stopped"; return; }
            if (!ThemePrefs.lyrics(app)) { phase = "off"; return; }
            if (!StockLyrics.wifiOn(app)) { phase = "nowifi"; return; }
            String[] s = songs.get(i);
            int r = lyrics.prefetchSync(s[0] + "\n" + s[1], s[0].trim(), s[1].trim(), parse(s[2]), new StockLyrics.Visibility() {
                @Override public boolean active() { return !stopRequested; }
            });
            done = i + 1;
            if (r == StockLyrics.PRE_SAVED) saved++;
            else if (r == StockLyrics.PRE_NONE) none++;
            else if (r == StockLyrics.PRE_FAILED) failed++;
            else if (r == StockLyrics.PRE_NO_WIFI) { phase = "nowifi"; return; }
            push(false);
            if (r != StockLyrics.PRE_CACHED) sleep(NET_GAP_MS);   // 저장돼 있던 곡은 바로 다음으로
        }
        phase = "done";
        Log.i(TAG, "prefetch done: saved " + saved + ", none " + none + ", failed " + failed + " / " + total);
    }

    private static void addAll(List<String[]> out, Set<String> seen, List<String[]> in) {
        for (String[] s : in) {
            if (s[0] == null || s[0].trim().isEmpty()) continue;
            String k = s[0] + "\n" + s[1];
            if (seen.add(k)) out.add(s);
        }
    }

    /** USB(SONG 전체)·멜론·지니 목록. 화면용 StockPlaylist 와 따로 묻고 최대 20초 기다린다. */
    private List<String[]> fromList(final String source, int userType) {
        final List<String[]> out = new ArrayList<String[]>();
        final CountDownLatch latch = new CountDownLatch(1);
        final String[] got = new String[1];
        try {
            synchronized (this) {
                if (lists == null) lists = new StockPlaylist(app);
            }
            StockPlaylist.Callback cb = new StockPlaylist.Callback() {
                @Override public void onPlaylist(String src, String json) { got[0] = json; latch.countDown(); }
            };
            if ("usb".equals(source)) lists.requestUsbCategory("SONG", "", "", false, cb);
            else lists.request(source, userType, "", false, cb);
            latch.await(20, TimeUnit.SECONDS);
            JSONArray items = got[0] == null ? null : new JSONObject(got[0]).optJSONArray("items");
            if (items == null) return out;
            for (int i = 0; i < items.length(); i++) {
                JSONObject o = items.optJSONObject(i);
                if (o == null) continue;
                String t = o.optString("t", ""), a = o.optString("a", "");
                if (t.isEmpty() || o.optBoolean("folder", false)) continue;
                long d = o.optLong("d", 0);
                out.add(new String[] { t, a, String.valueOf(d > 10000 ? d / 1000 : d) });
            }
            Log.i(TAG, source + " list: " + out.size());
        } catch (Throwable t) {
            Log.w(TAG, source + " list failed: " + t);
        }
        return out;
    }

    private synchronized void addHistory(String title, String artist, int seconds) {
        try {
            JSONArray old = readHistoryJson();
            JSONArray next = new JSONArray();
            JSONObject me = new JSONObject();
            me.put("t", title);
            me.put("a", artist);
            me.put("s", seconds);
            next.put(me);
            for (int i = 0; i < old.length() && next.length() < HISTORY_MAX; i++) {
                JSONObject o = old.optJSONObject(i);
                if (o == null || (title.equals(o.optString("t")) && artist.equals(o.optString("a")))) continue;
                next.put(o);
            }
            File parent = historyFile.getParentFile();
            if (parent != null && !parent.isDirectory()) parent.mkdirs();
            FileOutputStream out = new FileOutputStream(historyFile);
            try { out.write(next.toString().getBytes("UTF-8")); } finally { out.close(); }
        } catch (Throwable t) {
            Log.w(TAG, "history write failed: " + t);
        }
    }

    private synchronized JSONArray readHistoryJson() {
        try {
            if (!historyFile.isFile()) return new JSONArray();
            FileInputStream in = new FileInputStream(historyFile);
            try {
                byte[] buf = new byte[(int) Math.min(historyFile.length(), 512 * 1024)];
                int n = 0, r;
                while (n < buf.length && (r = in.read(buf, n, buf.length - n)) > 0) n += r;
                return new JSONArray(new String(buf, 0, n, "UTF-8"));
            } finally { in.close(); }
        } catch (Throwable t) {
            return new JSONArray();
        }
    }

    private List<String[]> readHistory() {
        List<String[]> out = new ArrayList<String[]>();
        JSONArray arr = readHistoryJson();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o != null) out.add(new String[] { o.optString("t", ""), o.optString("a", ""), String.valueOf(o.optInt("s", 0)) });
        }
        return out;
    }

    int historyCount() { return readHistoryJson().length(); }

    private void push(boolean force) {
        Listener l = listener;
        if (l == null) return;
        long now = System.currentTimeMillis();
        if (!force && now - lastPushAt < 400) return;
        lastPushAt = now;
        try {
            JSONObject o = new JSONObject();
            o.put("running", running);
            o.put("phase", phase);
            o.put("total", total);
            o.put("done", done);
            o.put("saved", saved);
            o.put("none", none);
            o.put("failed", failed);
            o.put("stored", lyrics.storedCount());
            o.put("history", historyCount());
            o.put("wifi", StockLyrics.wifiOn(app));
            l.onState(o.toString());
        } catch (Throwable ignored) { }
    }

    private static StockLyrics.Visibility always() {
        return new StockLyrics.Visibility() { @Override public boolean active() { return true; } };
    }

    private static int parse(String s) {
        try { return Integer.parseInt(s); } catch (Exception e) { return 0; }
    }

    private static void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
    }
}
