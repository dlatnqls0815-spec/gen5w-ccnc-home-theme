package io.github.k8home;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Base64;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

import javax.net.ssl.HttpsURLConnection;

/**
 * Loads Melon & Genie album art from the stock streaming app's Glide disk cache via the system-uid
 * NEMESIS helper ("streamcover" over LocalSocket "k8home.keys"), with shared memory and disk caches.
 */
final class StreamingCoverArt {
    private static final String TAG = "K8HomeCover";
    private static final String PREFIX = "data:image/jpeg;base64,";
    private static final long POLL_MS = 250L;
    private static final long FAST_WINDOW_MS = 8000L;
    private static final long SLOW_MS = 1000L;
    private static final long GIVE_UP_MS = 15000L;
    private static final long SEARCHING_MS = 10000L;
    private static final long SAME_ACCEPT_MS = 2500L;
    private static final long INITIAL_WINDOW_MS = 600000L;
    private static final int MEMORY = 24;
    private static final int ENCODED_MAX = 12;
    private static final int SAVED = 48;
    private static final int FETCH_CONNECT_MS = 4000;
    private static final int FETCH_READ_MS = 6000;
    private static final int FETCH_MAX_BYTES = 2 * 1024 * 1024;
    private static final int FETCH_MAX_REDIRECTS = 2;

    private static final Object INIT = new Object();
    private static final Object IO = new Object();
    private static Context app;
    private static File savedDir;
    private static Handler saver;

    /** trackKey ("source\ntitle\nartist") -> {version, dataUri}. Main thread only. */
    private static final LinkedHashMap<String, String[]> recent =
        new LinkedHashMap<String, String[]>(24, 0.75f, true);
    /** version ("name:len:mtime") -> dataUri. Shared across HomeActivity/NavBar/Corner. */
    private static final LinkedHashMap<String, String> encoded =
        new LinkedHashMap<String, String>(8, 0.75f, true);
    /** trackKey -> saved dataUri hash. Guarded by IO lock. */
    private static final Map<String, Integer> savedHash = new HashMap<String, Integer>();
    /** StreamingMusic.db img_duration 시드 URL 캐시("source\ntitle\nartist" -> url). */
    private static final Object SEED_LOCK = new Object();
    private static final LinkedHashMap<String, String> seededUrls =
        new LinkedHashMap<String, String>(320, 0.75f, true);
    private static final int SEED_MAX = 320;

    static void trimMemory(int level) {
        final int keep = level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW ? 1 : 3;
        synchronized (encoded) {
            java.util.Iterator<Map.Entry<String, String>> it = encoded.entrySet().iterator();
            while (encoded.size() > keep && it.hasNext()) { it.next(); it.remove(); }
        }
        new Handler(Looper.getMainLooper()).post(new Runnable() {
            @Override public void run() {
                java.util.Iterator<Map.Entry<String, String[]>> it = recent.entrySet().iterator();
                while (recent.size() > keep && it.hasNext()) { it.next(); it.remove(); }
            }
        });
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Handler worker;
    private final BluetoothCoverArt.Listener listener;
    private String track = "";
    private String shownVersion = "";
    private String shownImage = "";
    private String lastConfirmedVersion = "";
    private boolean searching;
    private long lastPollStartAt;
    private static final long RETRY_COOLDOWN_MS = 3000L;
    private volatile int generation;
    private final Runnable stopSearching = new Runnable() {
        @Override public void run() { setSearching(false); }
    };

    StreamingCoverArt(Context context, BluetoothCoverArt.Listener listener) {
        this.listener = listener;
        synchronized (INIT) {
            if (app == null) {
                app = context.getApplicationContext();
                saver = new Handler(CoverWork.saveLooper());
            }
        }
        worker = new Handler(CoverWork.fetchLooper());
    }

    void setTrack(String nextTrack) {
        setTrack(nextTrack, 0L);
    }

    /**
     * Updates the streaming track being tracked (main thread).
     * nextTrack format: source + "\n" + title + "\n" + artist, or "" to clear.
     */
    void setTrack(String rawNextTrack, long notBefore) {
        final String nextTrack = rawNextTrack == null ? "" : rawNextTrack;
        if (track.equals(nextTrack)) {
            if (!nextTrack.isEmpty() && shownImage.isEmpty()) {
                String[] hit = recent.get(nextTrack);
                if (hit != null) {
                    if (!hit[0].startsWith("saved:")) lastConfirmedVersion = hit[0];
                    show(hit[0], hit[1]);
                    return;
                }
                long elapsedSincePoll = SystemClock.elapsedRealtime() - lastPollStartAt;
                if (!searching && (notBefore > 0 || elapsedSincePoll >= RETRY_COOLDOWN_MS)) {
                    final int request = ++generation;
                    worker.removeCallbacksAndMessages(null);
                    main.removeCallbacks(stopSearching);
                    setSearching(true);
                    main.postDelayed(stopSearching, SEARCHING_MS);
                    long now = System.currentTimeMillis();
                    long earliest = notBefore > 0
                        ? Math.max(0L, Math.min(notBefore, now - 5000L))
                        : Math.max(0L, now - INITIAL_WINDOW_MS);
                    startPoll(request, nextTrack, earliest, "");
                }
            }
            return;
        }
        final String previousTrack = track;
        track = nextTrack;
        final int request = ++generation;
        worker.removeCallbacksAndMessages(null);
        main.removeCallbacks(stopSearching);
        if (nextTrack.isEmpty()) {
            setSearching(false);
            show("", "");
            return;
        }
        String[] hit = recent.get(nextTrack);
        if (hit != null) {
            if (!hit[0].startsWith("saved:")) lastConfirmedVersion = hit[0];
            show(hit[0], hit[1]);
            return;
        }
        final boolean sameTitleFill = !previousTrack.isEmpty()
            && source(previousTrack).equals(source(nextTrack))
            && !title(nextTrack).isEmpty()
            && title(previousTrack).equals(title(nextTrack))
            && artist(previousTrack).isEmpty();
        if (sameTitleFill && !shownImage.isEmpty()) {
            remember(nextTrack, shownVersion, shownImage);
            save(nextTrack, shownImage);
            setSearching(false);
            return;
        }
        setSearching(true);
        show("", "");
        main.postDelayed(stopSearching, SEARCHING_MS);

        final long now = System.currentTimeMillis();
        final long earliest;
        if (notBefore > 0) {
            earliest = Math.max(0L, Math.min(notBefore, now - 5000L));
        } else if (previousTrack.isEmpty() || sameTitleFill) {
            earliest = Math.max(0L, now - INITIAL_WINDOW_MS);
        } else {
            earliest = Math.max(0L, now / 1000L * 1000L - 3000L);
        }
        final String skipVersion = (!previousTrack.isEmpty() && !sameTitleFill)
            ? lastConfirmedVersion : "";
        startPoll(request, nextTrack, earliest, skipVersion);
    }

    static void seedPlaylistUrls(Map<String, String> entries) {
        if (entries == null || entries.isEmpty()) return;
        synchronized (SEED_LOCK) {
            for (Map.Entry<String, String> e : entries.entrySet()) {
                String k = e.getKey();
                String v = e.getValue();
                if (k == null || k.isEmpty() || v == null || v.isEmpty()) continue;
                seededUrls.put(k, v);
            }
            Iterator<Map.Entry<String, String>> it = seededUrls.entrySet().iterator();
            while (seededUrls.size() > SEED_MAX && it.hasNext()) {
                it.next();
                it.remove();
            }
        }
    }

    static boolean hasNetwork(Context context) {
        if (context == null) return true;
        try {
            ConnectivityManager cm = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return false;
            NetworkInfo active = cm.getActiveNetworkInfo();
            return active != null && active.isConnected();
        } catch (RuntimeException ignored) {
            return true;
        }
    }

    /** 재생 목록 DB 에서 새로 채워진 img_duration URL 이 있으면 시드 URL 만 비동기로 시도한다(메인 스레드). */
    void retrySeeded() {
        if (track.isEmpty() || !shownImage.isEmpty()) return;
        final String targetTrack = track;
        final String seededUrl = lookupSeededUrl(targetTrack);
        if (seededUrl.isEmpty()) return;
        final int expectedGen = generation;
        worker.post(new Runnable() {
            @Override public void run() {
                if (generation != expectedGen) return;
                final String seedVer = "seed:" + Integer.toHexString(seededUrl.hashCode());
                String seedImg = peekEncoded(seedVer);
                if (seedImg.isEmpty()) {
                    byte[] downloaded = fetchStreamImage(seededUrl);
                    if (generation != expectedGen) return;
                    if (downloaded != null && downloaded.length > 0) {
                        seedImg = encodeShared(seedVer, downloaded);
                    }
                }
                if (!seedImg.isEmpty()) {
                    final String showImage = seedImg;
                    main.post(new Runnable() {
                        @Override public void run() {
                            if (generation != expectedGen || !targetTrack.equals(track) || !shownImage.isEmpty()) return;
                            Log.i(TAG, "stream cover (retrySeeded) " + seedVer);
                            remember(targetTrack, seedVer, showImage);
                            show(seedVer, showImage);
                            save(targetTrack, showImage);
                        }
                    });
                }
            }
        });
    }

    static String lookupSeededUrl(String trackKey) {
        if (trackKey == null || trackKey.isEmpty()) return "";
        synchronized (SEED_LOCK) {
            String direct = seededUrls.get(trackKey);
            if (direct != null && !direct.isEmpty()) return direct;
            // 아티스트가 비어 있거나 표기가 약간 다를 때 source + title 로 2차 조회
            String src = source(trackKey);
            String t = title(trackKey).trim();
            if (src.isEmpty() || t.isEmpty()) return "";
            String prefix = src + "\n" + t + "\n";
            for (Map.Entry<String, String> e : seededUrls.entrySet()) {
                if (e.getKey().startsWith(prefix)) return e.getValue();
            }
            return "";
        }
    }

    private void startPoll(final int request, final String nextTrack, final long earliest, final String initialSkip) {
        final long startedAt = SystemClock.elapsedRealtime();
        lastPollStartAt = startedAt;
        worker.post(new Runnable() {
            private boolean triedSaved;
            private boolean triedSeeded;
            private boolean clearedSameSkip;
            private String skipVersion = initialSkip == null ? "" : initialSkip;
            private String failedUrlVersion = "";
            private int failedUrlAttempts;

            @Override public void run() {
                if (generation != request) return;
                if (!triedSaved) {
                    triedSaved = true;
                    String saved = loadSaved(nextTrack);
                    if (generation != request) return;
                    if (!saved.isEmpty()) {
                        final String savedImage = saved;
                        final String savedVer = "saved:" + nextTrack.hashCode();
                        final long took = SystemClock.elapsedRealtime() - startedAt;
                        main.post(new Runnable() {
                            @Override public void run() {
                                if (generation != request) return;
                                Log.i(TAG, "stream cover " + savedVer + " after " + took + "ms");
                                remember(nextTrack, savedVer, savedImage);
                                show(savedVer, savedImage);
                            }
                        });
                        return;
                    }
                }
                if (!triedSeeded) {
                    triedSeeded = true;
                    String seededUrl = lookupSeededUrl(nextTrack);
                    if (!seededUrl.isEmpty()) {
                        final String seedVer = "seed:" + Integer.toHexString(seededUrl.hashCode());
                        String seedImg = peekEncoded(seedVer);
                        if (seedImg.isEmpty()) {
                            byte[] downloaded = fetchStreamImage(seededUrl);
                            if (generation != request) return;
                            if (downloaded != null && downloaded.length > 0) {
                                seedImg = encodeShared(seedVer, downloaded);
                            }
                        }
                        if (!seedImg.isEmpty()) {
                            final String showImage = seedImg;
                            final long took = SystemClock.elapsedRealtime() - startedAt;
                            main.post(new Runnable() {
                                @Override public void run() {
                                    if (generation != request) return;
                                    Log.i(TAG, "stream cover " + seedVer + " after " + took + "ms");
                                    remember(nextTrack, seedVer, showImage);
                                    show(seedVer, showImage);
                                    save(nextTrack, showImage);
                                }
                            });
                            return;
                        }
                    }
                }
                final long elapsed = SystemClock.elapsedRealtime() - startedAt;
                if (elapsed >= GIVE_UP_MS) {
                    Log.i(TAG, "no stream cover after " + elapsed + "ms");
                    postStopSearching(request);
                    return;
                }
                MediaKeys.StreamCoverReply reply = MediaKeys.queryStreamingCover(earliest, skipVersion, title(nextTrack));
                if (generation != request) return;
                if (reply == null || "rejected".equals(reply.status)) {
                    postStopSearching(request);
                    return;
                }
                if (reply.status == null || reply.status.isEmpty() || "timeout".equals(reply.status)) {
                    long after = SystemClock.elapsedRealtime() - startedAt;
                    if (after >= GIVE_UP_MS) {
                        Log.i(TAG, "no stream cover after " + after + "ms (" + (reply.status == null ? "" : reply.status) + ")");
                        postStopSearching(request);
                        return;
                    }
                    worker.postDelayed(this, SLOW_MS);
                    return;
                }
                String resolvedImage = "";
                String resolvedVersion = reply.version == null ? "" : reply.version;
                boolean urlFetchFailed = false;
                if ("ok".equals(reply.status) && reply.bytes != null && reply.bytes.length > 0) {
                    resolvedImage = encodeShared(resolvedVersion, reply.bytes);
                } else if ("url".equals(reply.status) && reply.url != null && !reply.url.isEmpty()) {
                    resolvedImage = peekEncoded(resolvedVersion);
                    if (!resolvedVersion.equals(failedUrlVersion)) {
                        // 진단: 어느 곡에 어느 표지 주소가 갔는지(이전 곡 표지 문제 확인용, 같은 주소는 한 번만)
                        Log.i(TAG, "stream cover url " + resolvedVersion + " for '" + title(nextTrack) + "'");
                    }
                    if (resolvedImage.isEmpty()) {
                        byte[] downloaded = fetchStreamImage(reply.url);
                        if (generation != request) return;
                        if (downloaded != null && downloaded.length > 0) {
                            resolvedImage = encodeShared(resolvedVersion, downloaded);
                        } else {
                            urlFetchFailed = true;
                        }
                    }
                } else if ("same".equals(reply.status) && !clearedSameSkip && elapsed >= SAME_ACCEPT_MS
                        && !skipVersion.isEmpty() && (skipVersion.startsWith("url:") || skipVersion.startsWith("glide:"))) {
                    // 같은 앨범 연속 곡이면 URL 이 이전 곡과 같다: 2.5초 기다린 뒤에도 같으면 같은 앨범 표지로 채택한다.
                    clearedSameSkip = true;
                    String cachedSame = peekEncoded(resolvedVersion);
                    if (!cachedSame.isEmpty()) {
                        resolvedImage = cachedSame;
                    } else {
                        skipVersion = "";
                        worker.postDelayed(this, 60L);
                        return;
                    }
                }
                if (generation != request) return;
                if (!resolvedImage.isEmpty()) {
                    final String showImage = resolvedImage;
                    final String showVersion = resolvedVersion;
                    final long took = SystemClock.elapsedRealtime() - startedAt;
                    main.post(new Runnable() {
                        @Override public void run() {
                            if (generation != request) return;
                            Log.i(TAG, "stream cover " + showVersion + " after " + took + "ms");
                            if (!showVersion.isEmpty()) lastConfirmedVersion = showVersion;
                            remember(nextTrack, showVersion, showImage);
                            show(showVersion, showImage);
                            save(nextTrack, showImage);
                        }
                    });
                    return;
                }
                long retryDelayOverride = -1L;
                if (urlFetchFailed && !resolvedVersion.isEmpty()) {
                    if (resolvedVersion.equals(failedUrlVersion)) {
                        failedUrlAttempts++;
                    } else {
                        failedUrlVersion = resolvedVersion;
                        failedUrlAttempts = 1;
                    }
                    if (failedUrlAttempts >= 3) {
                        skipVersion = resolvedVersion;
                    } else {
                        retryDelayOverride = failedUrlAttempts == 1 ? 400L : 1000L;
                    }
                } else if ("ok".equals(reply.status) && reply.version != null && !reply.version.isEmpty()) {
                    skipVersion = reply.version;
                }
                long after = SystemClock.elapsedRealtime() - startedAt;
                if (after >= GIVE_UP_MS) {
                    Log.i(TAG, "no stream cover after " + after + "ms");
                    postStopSearching(request);
                    return;
                }
                long delay = retryDelayOverride > 0 ? retryDelayOverride : (after < FAST_WINDOW_MS ? POLL_MS : SLOW_MS);
                worker.postDelayed(this, delay);
            }
        });
    }

    private void postStopSearching(final int request) {
        main.post(new Runnable() {
            @Override public void run() {
                if (generation != request) return;
                main.removeCallbacks(stopSearching);
                setSearching(false);
            }
        });
    }

    void close() {
        main.removeCallbacks(stopSearching);
        setTrack("", 0L);
    }

    private void setSearching(boolean on) {
        if (searching == on) return;
        searching = on;
        listener.searching(on);
    }

    private void show(String version, String image) {
        shownVersion = version == null ? "" : version;
        String next = image == null ? "" : image;
        if (!next.equals(shownImage)) {
            shownImage = next;
            listener.changed(next);
        }
        if (!next.isEmpty()) {
            main.removeCallbacks(stopSearching);
            setSearching(false);
        }
    }

    private static String source(String track) {
        int c1 = track.indexOf('\n');
        return c1 < 0 ? "" : track.substring(0, c1);
    }

    private static String title(String track) {
        int c1 = track.indexOf('\n');
        if (c1 < 0) return track;
        int c2 = track.indexOf('\n', c1 + 1);
        return c2 < 0 ? track.substring(c1 + 1) : track.substring(c1 + 1, c2);
    }

    private static String artist(String track) {
        int c1 = track.indexOf('\n');
        if (c1 < 0) return "";
        int c2 = track.indexOf('\n', c1 + 1);
        return c2 < 0 ? "" : track.substring(c2 + 1);
    }

    private static void remember(String track, String version, String image) {
        if (track == null || track.isEmpty() || image == null || image.isEmpty()) return;
        recent.put(track, new String[] {version == null ? "" : version, image});
        Iterator<Map.Entry<String, String[]>> it = recent.entrySet().iterator();
        while (recent.size() > MEMORY && it.hasNext()) {
            it.next();
            it.remove();
        }
    }

    private static String peekEncoded(String version) {
        if (version == null || version.isEmpty()) return "";
        synchronized (encoded) {
            String done = encoded.get(version);
            return done != null ? done : "";
        }
    }

    /** Downloads the exact official album-art URL reported by stock HKMC_MusicStreaming (TLS 1.2 enabled for KitKat). */
    static byte[] fetchStreamImage(String rawUrl) {
        String current = rawUrl;
        for (int hops = 0; hops <= FETCH_MAX_REDIRECTS; hops++) {
            HttpURLConnection conn = null;
            try {
                URL url = new URL(current);
                String proto = url.getProtocol();
                if (!"https".equalsIgnoreCase(proto) && !"http".equalsIgnoreCase(proto)) return null;
                if (!isAllowedImageHost(url.getHost())) return null;
                conn = (HttpURLConnection) url.openConnection();
                if (conn instanceof HttpsURLConnection) {
                    ((HttpsURLConnection) conn).setSSLSocketFactory(StockLyrics.tls12Factory());
                }
                conn.setInstanceFollowRedirects(false);
                conn.setConnectTimeout(FETCH_CONNECT_MS);
                conn.setReadTimeout(FETCH_READ_MS);
                conn.setRequestProperty("Accept", "image/*");
                int code = conn.getResponseCode();
                if (code == HttpURLConnection.HTTP_MOVED_PERM || code == HttpURLConnection.HTTP_MOVED_TEMP
                        || code == HttpURLConnection.HTTP_SEE_OTHER || code == 307 || code == 308) {
                    String loc = conn.getHeaderField("Location");
                    if (loc == null || loc.trim().isEmpty()) return null;
                    current = new URL(url, loc.trim()).toString();
                    continue;
                }
                if (code != HttpURLConnection.HTTP_OK) return null;
                int contentLen = conn.getContentLength();
                if (contentLen > FETCH_MAX_BYTES) return null;
                InputStream in = conn.getInputStream();
                try {
                    ByteArrayOutputStream out = new ByteArrayOutputStream(contentLen > 0 ? Math.min(contentLen, 65536) : 16384);
                    byte[] buf = new byte[8192];
                    int total = 0;
                    int n;
                    while ((n = in.read(buf)) != -1) {
                        total += n;
                        if (total > FETCH_MAX_BYTES) return null;
                        out.write(buf, 0, n);
                    }
                    return total >= 32 ? out.toByteArray() : null;
                } finally {
                    try { in.close(); } catch (Exception ignored) { }
                }
            } catch (Exception failed) {
                Log.w(TAG, "stream cover url fetch failed: " + failed);
                return null;
            } finally {
                if (conn != null) conn.disconnect();
            }
        }
        return null;
    }

    private static boolean isAllowedImageHost(String host) {
        if (host == null) return false;
        String h = host.trim().toLowerCase(Locale.ROOT);
        if (h.isEmpty() || h.indexOf('.') < 0) return false;
        if ("localhost".equals(h) || h.endsWith(".local") || h.startsWith("127.")
                || h.startsWith("10.") || h.startsWith("192.168.") || h.startsWith("169.254.")
                || h.startsWith("0.") || h.indexOf(':') >= 0) {
            return false;
        }
        if (h.startsWith("172.")) {
            int dot = h.indexOf('.', 4);
            if (dot > 4) {
                try {
                    int second = Integer.parseInt(h.substring(4, dot));
                    if (second >= 16 && second <= 31) return false;
                } catch (NumberFormatException ignored) { }
            }
        }
        return true;
    }

    private static String encodeShared(String version, byte[] raw) {
        if (version != null && !version.isEmpty()) {
            synchronized (encoded) {
                String done = encoded.get(version);
                if (done != null) return done;
            }
        }
        String image = BroadcastCoverArt.decodeAndEncode(raw);
        if (image == null || image.isEmpty()) return "";
        if (version != null && !version.isEmpty()) {
            synchronized (encoded) {
                encoded.put(version, image);
                Iterator<Map.Entry<String, String>> it = encoded.entrySet().iterator();
                while (encoded.size() > ENCODED_MAX && it.hasNext()) {
                    it.next();
                    it.remove();
                }
            }
        }
        return image;
    }

    private static File savedDir() {
        synchronized (INIT) {
            if (savedDir == null) {
                savedDir = new File(app.getCacheDir(), "stream-cover-v2");   // 1.0.131: 새 화질(ARGB·92%)
                CoverWork.dropOldDir(new File(app.getCacheDir(), "stream-cover"));
            }
            return savedDir;
        }
    }

    private static File savedFile(String track) {
        String name;
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(track.getBytes("UTF-8"));
            StringBuilder hex = new StringBuilder();
            for (int i = 0; i < 16; i++) hex.append(String.format(Locale.ROOT, "%02x", hash[i] & 0xff));
            name = hex.toString();
        } catch (Exception unavailable) {
            name = Integer.toHexString(track.hashCode()) + "-" + track.length();
        }
        return new File(savedDir(), name + ".jpg");
    }

    private static String loadSaved(String track) {
        synchronized (IO) {
            File file = savedFile(track);
            if (!file.isFile() || file.length() <= 0 || file.length() > 512 * 1024) return "";
            FileInputStream in = null;
            try {
                in = new FileInputStream(file);
                byte[] data = new byte[(int) file.length()];
                int at = 0;
                while (at < data.length) {
                    int n = in.read(data, at, data.length - at);
                    if (n < 0) return "";
                    at += n;
                }
                file.setLastModified(System.currentTimeMillis());
                return PREFIX + Base64.encodeToString(data, Base64.NO_WRAP);
            } catch (Exception failed) {
                return "";
            } finally {
                try { if (in != null) in.close(); } catch (Exception ignored) { }
            }
        }
    }

    private static void save(final String track, final String image) {
        if (track == null || track.isEmpty() || image == null || !image.startsWith(PREFIX)) return;
        saver.post(new Runnable() {
            @Override public void run() {
                synchronized (IO) {
                    try {
                        File dir = savedDir();
                        if (!dir.isDirectory() && !dir.mkdirs()) return;
                        File file = savedFile(track);
                        File temp = new File(dir, file.getName() + ".tmp");
                        Integer before = savedHash.get(track);
                        if (before != null && before == image.hashCode() && file.isFile()) return;
                        FileOutputStream out = new FileOutputStream(temp);
                        try {
                            out.write(Base64.decode(image.substring(PREFIX.length()), Base64.NO_WRAP));
                        } finally {
                            out.close();
                        }
                        boolean existed = file.exists();
                        if (existed) file.delete();
                        if (!temp.renameTo(file)) {
                            temp.delete();
                            return;
                        }
                        if (savedHash.size() > 64) savedHash.clear();
                        savedHash.put(track, image.hashCode());
                        File[] all = existed ? null : dir.listFiles();
                        if (all != null && all.length > SAVED) {
                            Arrays.sort(all, new Comparator<File>() {
                                @Override public int compare(File a, File b) {
                                    long x = a.lastModified(), y = b.lastModified();
                                    return x < y ? 1 : x > y ? -1 : 0;
                                }
                            });
                            for (int i = SAVED; i < all.length; i++) all[i].delete();
                        }
                    } catch (Exception failed) {
                        Log.w(TAG, "stream cover cache write failed", failed);
                    }
                }
            }
        });
    }
}
