package io.github.k8home;

import android.content.Context;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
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
    private static final long NOTE_DEBOUNCE_MS = 1000;
    /** 다 받고 이 시간 안에 다시 누르면(들은 곡 기록도 그대로면) 목록을 다시 모으지 않고 "이미 다 받았습니다"로 끝낸다. */
    private static final long ALREADY_DONE_MS = 10L * 60 * 1000;
    private static final String RUN_PREFS = "lyrics_prefetch_run";
    private static final File NEMESIS_HISTORY = new File("/data/nemesis/logs/k8home.keys/lyrics-history.json");

    private static LyricsPrefetch instance;

    static synchronized LyricsPrefetch get(Context context) {
        if (instance == null) instance = new LyricsPrefetch(context.getApplicationContext());
        return instance;
    }

    private final Context app;
    private final StockLyrics lyrics;
    private final File historyFile;
    private final Handler debounceHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService historyWorker = Executors.newSingleThreadExecutor();
    private final ExecutorService prefetchWorker = Executors.newSingleThreadExecutor();
    private final Object historyIoLock = new Object();
    private volatile Listener listener;
    private volatile boolean running, stopRequested;
    private volatile Thread activePrefetchThread;
    private volatile int total, done, saved, none, failed, skipped;
    private volatile boolean recheck;   // 전에 끝까지 받은 적이 있음 → 화면은 "확인 중"
    private volatile int storedCountCache = -1, historyCountCache = -1;
    private volatile String phase = "";
    private volatile long lastPushAt;
    /**
     * 1.0.78: notePlayed() 디바운스 상태 머신.
     * 같은 곡의 0.3~1초 위치 방송이 들어와도 이미 예약된 1초 타이머를 리셋하지 않아
     * 자주 듣는 곡이 끝내 기록·저장되지 않던 무한 디바운스 문제를 막는다.
     */
    static final class NoteDebounce {
        static final class Commit {
            final String title, artist, key;
            final int seconds;

            Commit(String title, String artist, String key, int seconds) {
                this.title = title;
                this.artist = artist;
                this.key = key;
                this.seconds = seconds;
            }
        }

        private String lastNotedKey = "";
        private int lastNotedSeconds;
        private String pendingTitle = "", pendingArtist = "";
        private int pendingSeconds;
        private boolean scheduled;

        /** 타이머를 (재)예약해야 하면 true, 기존 예약을 유지하거나 이미 기록된 곡이면 false. */
        synchronized boolean offer(String cleanTitle, String cleanArtist, int seconds) {
            String nextArtist = cleanArtist;
            int nextSeconds = seconds;
            if (cleanTitle.equals(pendingTitle)) {
                if (nextArtist.isEmpty() && !pendingArtist.isEmpty()) nextArtist = pendingArtist;
                if (nextSeconds <= 0 && pendingSeconds > 0) nextSeconds = pendingSeconds;
            }
            boolean samePending = cleanTitle.equals(pendingTitle) && nextArtist.equals(pendingArtist);
            if (samePending && scheduled) {
                if (nextSeconds > 0 && pendingSeconds <= 0) pendingSeconds = nextSeconds;
                return false;
            }
            String nextKey = cleanTitle + "\n" + nextArtist;
            if (nextKey.equals(lastNotedKey) && samePending
                    && (nextSeconds <= 0 || lastNotedSeconds > 0)) {
                return false;
            }
            pendingTitle = cleanTitle;
            pendingArtist = nextArtist;
            pendingSeconds = nextSeconds;
            scheduled = true;
            return true;
        }

        synchronized Commit takeCommit() {
            scheduled = false;
            if (pendingTitle.isEmpty()) return null;
            String key = pendingTitle + "\n" + pendingArtist;
            if (key.equals(lastNotedKey) && (pendingSeconds <= 0 || lastNotedSeconds > 0)) return null;
            lastNotedKey = key;
            lastNotedSeconds = pendingSeconds;
            return new Commit(pendingTitle, pendingArtist, key, pendingSeconds);
        }
    }

    private final NoteDebounce noteDebounce = new NoteDebounce();
    private StockPlaylist lists;   // 화면용과 따로(화면 쪽 요청을 취소하지 않게)

    private final Runnable commitNote = new Runnable() {
        @Override public void run() {
            final NoteDebounce.Commit c = noteDebounce.takeCommit();
            if (c == null) return;
            historyWorker.execute(new Runnable() {
                @Override public void run() {
                    addHistory(c.title, c.artist, c.seconds);
                    if (running || !ThemePrefs.lyrics(app)) return;
                    int r = lyrics.prefetchSync(c.key, c.title, c.artist, c.seconds, always());
                    if (r == StockLyrics.PRE_SAVED || r == StockLyrics.PRE_NONE) {
                        storedCountCache = -1;
                    }
                    if (r == StockLyrics.PRE_SAVED) Log.i(TAG, "saved while playing: " + c.title);
                }
            });
        }
    };

    private LyricsPrefetch(Context app) {
        this.app = app;
        this.lyrics = new StockLyrics(app);
        this.historyFile = new File(Environment.getExternalStorageDirectory(), "K8Home/lyrics-history.json");
        this.lyrics.backfillAliasIndexAsync();
    }

    void setListener(Listener l) { listener = l; }

    void clearListener(Listener l) {
        if (listener == l) listener = null;
    }

    /** 곡이 바뀔 때(HomeActivity·PopupGuardService). 1초 디바운스로 중복·가수 누락 기록을 막는다. */
    void notePlayed(final String title, final String artist, long durationMs, String source) {
        if (title == null) return;
        final String cleanTitle = title.trim();
        if (cleanTitle.isEmpty()) return;
        if (!"bt".equals(source) && !"usb".equals(source) && !"melon".equals(source) && !"genie".equals(source)
                && !"aa".equals(source) && !"carplay".equals(source)) return;
        final String cleanArtist = artist == null ? "" : artist.trim();
        final int seconds = durationMs > 0 ? (int) (durationMs / 1000) : 0;
        if (!noteDebounce.offer(cleanTitle, cleanArtist, seconds)) return;
        debounceHandler.removeCallbacks(commitNote);
        debounceHandler.postDelayed(commitNote, NOTE_DEBOUNCE_MS);
    }

    void start(final int userType) {
        if (running) { pushState(); return; }
        running = true;
        stopRequested = false;
        total = done = saved = none = failed = skipped = 0;
        recheck = app.getSharedPreferences(RUN_PREFS, Context.MODE_PRIVATE).getLong("doneAt", 0L) > 0;
        phase = "collect";
        pushState();
        prefetchWorker.execute(new Runnable() {
            @Override public void run() {
                activePrefetchThread = Thread.currentThread();
                try {
                    refreshCountsIfNeeded(true);
                    if (recentlyDone()) {
                        phase = "already";
                        Log.i(TAG, "prefetch: already done " + total + " songs, history unchanged");
                    } else {
                        runAll(userType);
                    }
                } catch (Throwable t) {
                    Log.w(TAG, "prefetch failed", t);
                    phase = "error";
                } finally {
                    activePrefetchThread = null;
                    Thread.interrupted();   // stop() 인터럽트 플래그 정리
                    refreshCountsIfNeeded(true);
                    running = false;
                    push(true);
                }
            }
        });
    }

    void stop() {
        stopRequested = true;
        Thread t = activePrefetchThread;
        if (t != null) t.interrupt();
        pushState();
    }

    /** USB(tools/lyrics_usb.cjs)에서 가사 들여오기. 부르는 스레드에서 돈다. 들여온 곡 수, 못 읽으면 -1. */
    int importUsb(File dir) {
        int n = lyrics.importFrom(dir);
        if (n >= 0) {
            storedCountCache = -1;
            pushState();
        }
        return n;
    }

    void pushState() {
        historyWorker.execute(new Runnable() {
            @Override public void run() {
                refreshCountsIfNeeded(false);
                push(true);
            }
        });
    }

    private void refreshCountsIfNeeded(boolean force) {
        if (force || storedCountCache < 0) storedCountCache = lyrics.storedCount();
        if (force || historyCountCache < 0) historyCountCache = readHistoryJson().length();
    }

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
            if (r == StockLyrics.PRE_SAVED) {
                saved++;
                if (storedCountCache >= 0) storedCountCache++;
            } else if (r == StockLyrics.PRE_NONE) {
                none++;
                if (storedCountCache >= 0) storedCountCache++;
            } else if (r == StockLyrics.PRE_FAILED) failed++;
            else if (r == StockLyrics.PRE_SKIPPED) skipped++;
            else if (r == StockLyrics.PRE_NO_WIFI) { phase = "nowifi"; return; }
            push(false);
            // 저장돼 있던 곡·하루 안에 실패한 곡은 인터넷을 안 쓰므로 바로 다음으로
            if (r != StockLyrics.PRE_CACHED && r != StockLyrics.PRE_SKIPPED) sleep(NET_GAP_MS);
        }
        phase = "done";
        JSONArray historyNow = readHistoryJson();
        app.getSharedPreferences(RUN_PREFS, Context.MODE_PRIVATE).edit()
            .putLong("doneAt", System.currentTimeMillis())
            .putInt("history", historyNow.length())
            .putString("historySig", historySig(historyNow))
            .putInt("total", total).apply();
        Log.i(TAG, "prefetch done: saved " + saved + ", none " + none + ", failed " + failed
            + ", skipped " + skipped + " / " + total);
    }

    /** 방금(10분 안) 끝까지 받았고 그 뒤 새로 들은 곡이 없으면 true(total 은 그때 곡 수로 채움). */
    private boolean recentlyDone() {
        android.content.SharedPreferences prefs = app.getSharedPreferences(RUN_PREFS, Context.MODE_PRIVATE);
        long doneAt = prefs.getLong("doneAt", 0L);
        long age = System.currentTimeMillis() - doneAt;
        if (doneAt <= 0 || age < 0 || age >= ALREADY_DONE_MS) return false;
        // 1.0.11: 개수만 보면 500곡이 찬 뒤엔 새 곡을 들어도 그대로라 "방금 다 받음"으로 잘못 건너뛰었다 → 맨 앞(최근) 곡까지 본다
        if (!historySig(readHistoryJson()).equals(prefs.getString("historySig", ""))) return false;
        total = done = prefs.getInt("total", 0);
        return true;
    }

    private static String historySig(JSONArray history) {
        JSONObject first = history == null ? null : history.optJSONObject(0);
        return (history == null ? 0 : history.length()) + "|" + (first == null ? "" : first.optString("t") + "\n" + first.optString("a"));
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
                String t = o.optString("t", "").trim(), a = o.optString("a", "").trim();
                if (t.isEmpty() || o.optBoolean("g", false) || o.optBoolean("folder", false)) continue;
                long d = o.optLong("d", 0);
                out.add(new String[] { t, a, String.valueOf(d > 10000 ? d / 1000 : d) });
            }
            Log.i(TAG, source + " list: " + out.size());
        } catch (Throwable t) {
            Log.w(TAG, source + " list failed: " + t);
        }
        return out;
    }

    private void addHistory(String title, String artist, int seconds) {
        synchronized (historyIoLock) {
            try {
                JSONArray old = readHistoryJsonLocked();
                JSONArray next = new JSONArray();
                JSONObject me = new JSONObject();
                me.put("t", title);
                me.put("a", artist);
                me.put("s", seconds);
                next.put(me);
                for (int i = 0; i < old.length() && next.length() < HISTORY_MAX; i++) {
                    JSONObject o = old.optJSONObject(i);
                    if (o == null) continue;
                    String ot = o.optString("t");
                    String oa = o.optString("a");
                    if (title.equals(ot) && (artist.equals(oa) || (!artist.isEmpty() && oa.isEmpty()))) continue;
                    next.put(o);
                }
                historyCountCache = next.length();
                byte[] payload = next.toString().getBytes("UTF-8");
                int ok = 0;
                if (writeHistoryFile(historyFile, payload, false)) ok++;
                if (writeHistoryFile(NEMESIS_HISTORY, payload, true)) ok++;
                if (ok == 0) Log.w(TAG, "history write failed: no writable place");
            } catch (Throwable t) {
                Log.w(TAG, "history write failed: " + t);
            }
        }
    }

    private static boolean writeHistoryFile(File target, byte[] payload, boolean worldOpen) {
        File parent = target.getParentFile();
        if (parent == null || (!parent.isDirectory() && !parent.mkdirs())) return false;
        File tmp = new File(parent, target.getName() + ".tmp");
        try {
            FileOutputStream out = new FileOutputStream(tmp);
            try {
                out.write(payload);
                out.getFD().sync();
            } finally {
                out.close();
            }
            if (worldOpen) {
                tmp.setReadable(true, false);
                tmp.setWritable(true, false);
            }
            if (!tmp.renameTo(target)) {
                if (target.exists()) target.delete();
                if (!tmp.renameTo(target)) {
                    tmp.delete();
                    FileOutputStream direct = new FileOutputStream(target);
                    try { direct.write(payload); } finally { direct.close(); }
                    if (worldOpen) {
                        target.setReadable(true, false);
                        target.setWritable(true, false);
                    }
                }
            }
            return true;
        } catch (Throwable t) {
            tmp.delete();
            return false;
        }
    }

    private JSONArray readHistoryJson() {
        synchronized (historyIoLock) {
            return readHistoryJsonLocked();
        }
    }

    private JSONArray readHistoryJsonLocked() {
        File first = historyFile;
        File second = NEMESIS_HISTORY;
        if (second.isFile() && second.canRead() && second.length() > 0
                && (!first.isFile() || !first.canRead() || first.length() == 0
                    || second.lastModified() > first.lastModified())) {
            File swap = first;
            first = second;
            second = swap;
        }
        JSONArray parsed = parseHistoryFile(first);
        if (parsed != null) return parsed;
        parsed = parseHistoryFile(second);
        return parsed != null ? parsed : new JSONArray();
    }

    private static JSONArray parseHistoryFile(File file) {
        if (file == null || !file.isFile() || !file.canRead() || file.length() <= 0) return null;
        try {
            FileInputStream in = new FileInputStream(file);
            try {
                byte[] buf = new byte[(int) Math.min(file.length(), 512 * 1024)];
                int n = 0, r;
                while (n < buf.length && (r = in.read(buf, n, buf.length - n)) > 0) n += r;
                return new JSONArray(new String(buf, 0, n, "UTF-8"));
            } finally { in.close(); }
        } catch (Throwable t) {
            return null;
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
            o.put("skipped", skipped);
            o.put("recheck", recheck);
            o.put("stored", storedCountCache);
            o.put("history", historyCountCache < 0 ? 0 : historyCountCache);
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
