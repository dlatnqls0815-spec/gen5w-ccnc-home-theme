package io.github.k8home;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.SystemClock;
import android.util.Base64;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import javax.net.ssl.HttpsURLConnection;

/**
 * Shared album-art encoder & online cover fallback (iTunes Search API -> NetEase fallback).
 *
 * - Broadcast artwork_raw_image(byte[]): deduplicated per hash across HomeActivity, NavBarService,
 *   and CornerService via inFlightRaw + shared LRU, decoded & resized to <=384px JPEG once.
 * - Online fallback: latest-track prioritized (queued stale tracks skip HTTP I/O immediately so
 *   rapid skipping never starves the newest song), deduplicated across all 3 screens, memory LRU +
 *   atomic disk cache (cache/online-cover/, 32 files), 10 min miss TTL (only on definitive search
 *   miss — never on CDN download failure), 30s 429 backoff.
 */
final class OnlineCoverArt {
    interface Callback {
        /** Called on background thread; empty string when unavailable. */
        void done(String image);
    }

    private static final String TAG = "K8OnlineCover";
    private static final String PREFIX = "data:image/jpeg;base64,";
    private static final String ITUNES = "https://itunes.apple.com/search";
    private static final String NETEASE = "https://music.163.com/api/search/get";
    private static final int MAX_DIM = 384;
    private static final int MAX_DOWNLOAD_BYTES = 2 * 1024 * 1024;
    private static final int MEM_MAX = 24;
    private static final int RAW_MAX = 8;
    private static final int MISS_MAX = 64;
    private static final int DISK_MAX = 32;
    private static final long MISS_TTL_MS = 10 * 60 * 1000L;
    private static final long BACKOFF_MS = 30 * 1000L;

    private static final Object LOCK = new Object();
    private static final Object DISK_LOCK = new Object();
    private static final LinkedHashMap<String, String> memCache = new LinkedHashMap<String, String>(32, 0.75f, true);
    private static final LinkedHashMap<Integer, String> rawCache = new LinkedHashMap<Integer, String>(12, 0.75f, true);
    private static final LinkedHashMap<String, Long> missCache = new LinkedHashMap<String, Long>(32, 0.75f, true);
    private static final Map<Integer, List<Callback>> inFlightRaw = new HashMap<Integer, List<Callback>>();
    private static final Map<String, List<Callback>> inFlightNet = new HashMap<String, List<Callback>>();
    private static Context appContext;
    private static File cacheDir;
    private static volatile long backoffUntil;
    /** Tracks the latest requested online trackKey so stale queued songs skip network immediately. */
    private static volatile String latestOnlineKey = "";

    private static final ExecutorService rawPool = new ThreadPoolExecutor(
        1, 1, 0L, TimeUnit.MILLISECONDS, new LinkedBlockingQueue<Runnable>(8),
        new ThreadPoolExecutor.AbortPolicy());
    private static final ExecutorService netPool = new ThreadPoolExecutor(
        1, 1, 0L, TimeUnit.MILLISECONDS, new LinkedBlockingQueue<Runnable>(16),
        new ThreadPoolExecutor.AbortPolicy());

    private OnlineCoverArt() {}

    static void init(Context context) {
        synchronized (LOCK) {
            if (appContext == null && context != null) {
                appContext = context.getApplicationContext();
            }
        }
    }

    /** Marks the active track key so any earlier queued online fetches bail out before HTTP I/O. */
    static void setLatestTrackKey(String trackKey) {
        latestOnlineKey = trackKey == null ? "" : trackKey;
    }

    /** Fast non-blocking lookup in shared memory cache (returns empty string if absent). */
    static String peekMemory(String trackKey) {
        if (trackKey == null || trackKey.isEmpty()) return "";
        synchronized (LOCK) {
            String hit = memCache.get(trackKey);
            return hit != null ? hit : "";
        }
    }

    /** Fast non-blocking lookup of previously encoded broadcast raw artwork. */
    static String peekRaw(int hash) {
        if (hash == 0) return "";
        synchronized (LOCK) {
            String hit = rawCache.get(hash);
            return hit != null ? hit : "";
        }
    }

    /** Encodes broadcast artwork_raw_image bytes off the UI thread, deduplicating across all 3 screens. */
    static void encodeRawAsync(final byte[] bytes, final int hash, final Callback callback) {
        if (bytes == null || bytes.length == 0 || hash == 0) {
            callback.done("");
            return;
        }
        synchronized (LOCK) {
            String cached = rawCache.get(hash);
            if (cached != null && !cached.isEmpty()) {
                callback.done(cached);
                return;
            }
            List<Callback> waiters = inFlightRaw.get(hash);
            if (waiters != null) {
                waiters.add(callback);
                return;
            }
            waiters = new ArrayList<Callback>(3);
            waiters.add(callback);
            inFlightRaw.put(hash, waiters);
        }
        try {
            rawPool.execute(new Runnable() {
                @Override public void run() {
                    String encoded = "";
                    try {
                        encoded = decodeAndEncode(bytes);
                    } catch (Throwable failure) {
                        Log.w(TAG, "raw cover decode error: " + failure);
                    } finally {
                        List<Callback> waiters;
                        synchronized (LOCK) {
                            if (!encoded.isEmpty()) {
                                rawCache.put(hash, encoded);
                                trimLru(rawCache, RAW_MAX);
                            }
                            waiters = inFlightRaw.remove(hash);
                        }
                        notifyAllWaiters(waiters, encoded);
                    }
                }
            });
        } catch (RejectedExecutionException full) {
            List<Callback> waiters;
            synchronized (LOCK) {
                waiters = inFlightRaw.remove(hash);
            }
            notifyAllWaiters(waiters, "");
        }
    }

    /** Looks up online cover art (memory -> disk -> iTunes -> NetEase), deduplicating across screens. */
    static void request(Context context, final String trackKey, final String title, final String artist,
            final long durationMs, final Callback callback) {
        init(context);
        if (trackKey == null || trackKey.isEmpty() || title == null || title.trim().isEmpty()) {
            callback.done("");
            return;
        }
        latestOnlineKey = trackKey;
        long now = SystemClock.elapsedRealtime();
        synchronized (LOCK) {
            String hit = memCache.get(trackKey);
            if (hit != null && !hit.isEmpty()) {
                callback.done(hit);
                return;
            }
            Long missUntil = missCache.get(trackKey);
            if (missUntil != null) {
                if (now < missUntil) {
                    callback.done("");
                    return;
                }
                missCache.remove(trackKey);
            }
            List<Callback> waiters = inFlightNet.get(trackKey);
            if (waiters != null) {
                waiters.add(callback);
                return;
            }
            waiters = new ArrayList<Callback>(3);
            waiters.add(callback);
            inFlightNet.put(trackKey, waiters);
        }

        try {
            netPool.execute(new Runnable() {
                @Override public void run() {
                    String result = "";
                    boolean definitiveMiss = false;
                    try {
                        // 빠른 연속 곡 넘김 중 이미 더 최신 곡이 요청됐으면 옛 곡의 디스크·네트워크 I/O를 즉시 건너뛴다.
                        if (!trackKey.equals(latestOnlineKey)) return;
                        result = loadDisk(trackKey);
                        if (result.isEmpty() && trackKey.equals(latestOnlineKey)) {
                            long nowMs = SystemClock.elapsedRealtime();
                            if (nowMs >= backoffUntil) {
                                FetchOutcome outcome = fetchOnline(trackKey, title.trim(),
                                    artist == null ? "" : artist.trim(),
                                    durationMs > 0 ? (int) (durationMs / 1000L) : 0);
                                result = outcome.image;
                                definitiveMiss = outcome.notFound;
                                if (!result.isEmpty()) {
                                    saveDisk(trackKey, result);
                                }
                            }
                        }
                    } catch (Throwable failure) {
                        Log.w(TAG, "online cover error: " + failure);
                    } finally {
                        List<Callback> waiters;
                        synchronized (LOCK) {
                            if (!result.isEmpty()) {
                                memCache.put(trackKey, result);
                                trimLru(memCache, MEM_MAX);
                                missCache.remove(trackKey);
                            } else if (definitiveMiss) {
                                missCache.put(trackKey, SystemClock.elapsedRealtime() + MISS_TTL_MS);
                                trimLru(missCache, MISS_MAX);
                            }
                            waiters = inFlightNet.remove(trackKey);
                        }
                        notifyAllWaiters(waiters, result);
                    }
                }
            });
        } catch (RejectedExecutionException full) {
            List<Callback> waiters;
            synchronized (LOCK) {
                waiters = inFlightNet.remove(trackKey);
            }
            notifyAllWaiters(waiters, "");
        }
    }

    private static void notifyAllWaiters(List<Callback> waiters, String image) {
        if (waiters == null) return;
        for (int i = 0; i < waiters.size(); i++) {
            try { waiters.get(i).done(image); } catch (RuntimeException ignored) { }
        }
    }

    private static final class FetchOutcome {
        final String image;
        final boolean notFound;
        FetchOutcome(String image, boolean notFound) {
            this.image = image;
            this.notFound = notFound;
        }
    }

    private static FetchOutcome fetchOnline(String trackKey, String title, String artist, int durationSec) {
        boolean anySearchSuccess = false;
        boolean anyDownloadFailed = false;
        boolean anySearchFailed = false;   // 한 곳이라도 응답을 못 받았으면(시간 초과 등) '곡 없음'으로 10분 묶지 않는다
        // 1. iTunes Search API (kr -> us fallback)
        String[] countries = new String[] {"kr", "us"};
        for (int c = 0; c < countries.length; c++) {
            if (!trackKey.equals(latestOnlineKey)) return new FetchOutcome("", false);
            try {
                String url = searchItunes(title, artist, durationSec, countries[c]);
                anySearchSuccess = true;
                if (url != null && !url.isEmpty()) {
                    if (!trackKey.equals(latestOnlineKey)) return new FetchOutcome("", false);
                    String img = downloadCoverUrl(url, null);
                    if (!img.isEmpty()) {
                        Log.i(TAG, "online cover hit itunes(" + countries[c] + ") for " + title);
                        return new FetchOutcome(img, false);
                    }
                    anyDownloadFailed = true;
                }
            } catch (RateLimitException limited) {
                backoffUntil = SystemClock.elapsedRealtime() + BACKOFF_MS;
                Log.w(TAG, "online cover rate limited (429), backing off 30s");
                return new FetchOutcome("", false);
            } catch (IOException | JSONException failure) {
                Log.w(TAG, "itunes(" + countries[c] + ") failed: " + failure);
                anySearchFailed = true;
            }
        }
        // 2. NetEase Cloud Music fallback (same public search endpoint as StockLyrics)
        if (!trackKey.equals(latestOnlineKey)) return new FetchOutcome("", false);
        try {
            String url = searchNetease(title, artist, durationSec);
            anySearchSuccess = true;
            if (url != null && !url.isEmpty()) {
                if (!trackKey.equals(latestOnlineKey)) return new FetchOutcome("", false);
                String img = downloadCoverUrl(url, "https://music.163.com/");
                if (!img.isEmpty()) {
                    Log.i(TAG, "online cover hit netease for " + title);
                    return new FetchOutcome(img, false);
                }
                anyDownloadFailed = true;
            }
        } catch (RateLimitException limited) {
            backoffUntil = SystemClock.elapsedRealtime() + BACKOFF_MS;
            Log.w(TAG, "netease cover rate limited, backing off 30s");
            return new FetchOutcome("", false);
        } catch (IOException | JSONException failure) {
            Log.w(TAG, "netease cover failed: " + failure);
            anySearchFailed = true;
        }
        // URL은 찾았으나 이미지 다운로드/디코딩이 일시 실패한 경우는 '곡 없음' 캐시에 넣지 않는다.
        return new FetchOutcome("", anySearchSuccess && !anyDownloadFailed && !anySearchFailed);
    }

    private static String searchItunes(String title, String artist, int durationSec, String country)
            throws IOException, JSONException, RateLimitException {
        String term = artist.isEmpty() ? title : artist + " " + title;
        String url = ITUNES + "?media=music&entity=song&limit=6&country=" + country + "&term=" + enc(term);
        String body = httpGetString(url, null);
        if (body == null || body.isEmpty()) return null;
        JSONArray results = new JSONObject(body).optJSONArray("results");
        if (results == null || results.length() == 0) return null;

        String wantTitle = norm(title);
        String wantArtist = norm(artist);
        String bestUrl = null;
        int bestScore = -1;
        for (int i = 0; i < results.length(); i++) {
            JSONObject item = results.optJSONObject(i);
            if (item == null) continue;
            String art100 = item.optString("artworkUrl100", "");
            if (art100.isEmpty()) continue;
            String gotTitle = norm(item.optString("trackName", ""));
            String gotArtist = norm(item.optString("artistName", ""));
            if (!titleMatches(wantTitle, gotTitle)) continue;

            int score = gotTitle.equals(wantTitle) ? 4 : 2;
            if (!wantArtist.isEmpty()) {
                if (artistMatches(wantArtist, gotArtist)) score += 4;
                else continue;   // 아티스트가 명시된 경우 다른 가수 곡은 채택하지 않는다
            }
            int ms = item.optInt("trackTimeMillis", 0);
            if (durationSec > 0 && ms > 0) {
                int diff = Math.abs((ms / 1000) - durationSec);
                if (diff <= 4) score += 2;
                else if (diff > 15 && wantArtist.isEmpty()) continue;
            }
            if (score > bestScore) {
                bestScore = score;
                bestUrl = art100;
            }
        }
        return bestUrl;
    }

    private static String searchNetease(String title, String artist, int durationSec)
            throws IOException, JSONException, RateLimitException {
        String query = artist.isEmpty() ? title : title + " " + artist;
        String url = NETEASE + "?type=1&limit=8&s=" + enc(query);
        String body = httpGetString(url, "https://music.163.com/");
        if (body == null || body.isEmpty()) return null;
        JSONObject result = new JSONObject(body).optJSONObject("result");
        JSONArray songs = result == null ? null : result.optJSONArray("songs");
        if (songs == null || songs.length() == 0) return null;

        String wantTitle = norm(title);
        String wantArtist = norm(artist);
        String bestUrl = null;
        int bestScore = -1;
        for (int i = 0; i < songs.length(); i++) {
            JSONObject song = songs.optJSONObject(i);
            if (song == null) continue;
            JSONObject album = song.optJSONObject("album");
            if (album == null) continue;
            String pic = album.optString("picUrl", "");
            if (pic.isEmpty()) pic = album.optString("blurPicUrl", "");
            if (pic.isEmpty()) continue;

            String gotTitle = norm(song.optString("name", ""));
            if (!titleMatches(wantTitle, gotTitle)) continue;
            int score = gotTitle.equals(wantTitle) ? 4 : 2;

            if (!wantArtist.isEmpty()) {
                JSONArray artists = song.optJSONArray("artists");
                boolean matched = false;
                if (artists != null) {
                    for (int a = 0; a < artists.length(); a++) {
                        JSONObject ar = artists.optJSONObject(a);
                        if (ar != null && artistMatches(wantArtist, norm(ar.optString("name", "")))) {
                            matched = true;
                            break;
                        }
                    }
                }
                if (matched) score += 4;
                else continue;
            }
            int ms = song.optInt("duration", 0);
            if (durationSec > 0 && ms > 0) {
                int diff = Math.abs((ms / 1000) - durationSec);
                if (diff <= 4) score += 2;
                else if (diff > 15 && wantArtist.isEmpty()) continue;
            }
            if (score > bestScore) {
                bestScore = score;
                bestUrl = pic;
            }
        }
        if (bestUrl == null) return null;
        if (bestUrl.startsWith("http://")) bestUrl = "https://" + bestUrl.substring(7);
        return bestUrl.indexOf('?') < 0 ? bestUrl + "?param=300y300" : bestUrl;
    }

    private static String downloadCoverUrl(String url, String referer) throws IOException, RateLimitException {
        if (url.contains("100x100bb")) {
            String hi = url.replace("100x100bb", "300x300bb");
            try {
                byte[] hiBytes = httpGetBytes(hi, referer);
                String encoded = decodeAndEncode(hiBytes);
                if (!encoded.isEmpty()) return encoded;
            } catch (IOException ignored) { }
        }
        byte[] bytes = httpGetBytes(url, referer);
        return decodeAndEncode(bytes);
    }

    private static String httpGetString(String url, String referer) throws IOException, RateLimitException {
        byte[] bytes = httpGetBytes(url, referer);
        return bytes == null ? null : new String(bytes, "UTF-8");
    }

    private static byte[] httpGetBytes(String url, String referer) throws IOException, RateLimitException {
        HttpURLConnection http = (HttpURLConnection) new URL(url).openConnection();
        if (http instanceof HttpsURLConnection) {
            ((HttpsURLConnection) http).setSSLSocketFactory(StockLyrics.tls12Factory());
        }
        http.setConnectTimeout(5000);
        http.setReadTimeout(7000);
        http.setInstanceFollowRedirects(true);
        http.setRequestProperty("User-Agent", "K8ccNCHome/0.5");
        if (referer != null) http.setRequestProperty("Referer", referer);
        try {
            int code = http.getResponseCode();
            if (code == 429) throw new RateLimitException();
            if (code == 404) return null;
            if (code != 200) throw new IOException("HTTP " + code);
            return readBounded(http.getInputStream(), MAX_DOWNLOAD_BYTES);
        } finally {
            http.disconnect();
        }
    }

    private static byte[] readBounded(InputStream in, int maxBytes) throws IOException {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int total = 0;
            int n;
            while ((n = in.read(buf)) > 0) {
                total += n;
                if (total > maxBytes) throw new IOException("response too large");
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        } finally {
            try { in.close(); } catch (IOException ignored) { }
        }
    }

    static String decodeAndEncode(byte[] raw) {
        if (raw == null || raw.length < 32 || raw.length > MAX_DOWNLOAD_BYTES) return "";
        Bitmap decoded = null;
        Bitmap scaled = null;
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(raw, 0, raw.length, bounds);
            int w = bounds.outWidth;
            int h = bounds.outHeight;
            if (w <= 0 || h <= 0 || w > 6000 || h > 6000) return "";

            BitmapFactory.Options opts = new BitmapFactory.Options();
            int sample = 1;
            int longest = Math.max(w, h);
            while (longest / (sample * 2) >= MAX_DIM) sample *= 2;
            opts.inSampleSize = sample;
            opts.inPreferredConfig = Bitmap.Config.RGB_565;
            decoded = BitmapFactory.decodeByteArray(raw, 0, raw.length, opts);
            if (decoded == null) return "";

            int dw = decoded.getWidth();
            int dh = decoded.getHeight();
            int side = Math.max(dw, dh);
            Bitmap src = decoded;
            if (side > MAX_DIM) {
                int tw = Math.max(1, Math.round((float) dw * MAX_DIM / side));
                int th = Math.max(1, Math.round((float) dh * MAX_DIM / side));
                scaled = Bitmap.createScaledBitmap(decoded, tw, th, true);
                src = scaled;
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            if (!src.compress(Bitmap.CompressFormat.JPEG, 85, out)) return "";
            byte[] jpeg = out.toByteArray();
            if (jpeg.length == 0) return "";
            return PREFIX + Base64.encodeToString(jpeg, Base64.NO_WRAP);
        } catch (OutOfMemoryError | RuntimeException failure) {
            Log.w(TAG, "cover decode failed: " + failure);
            return "";
        } finally {
            if (scaled != null && scaled != decoded) scaled.recycle();
            if (decoded != null) decoded.recycle();
        }
    }

    private static File ensureCacheDir() {
        synchronized (DISK_LOCK) {
            if (cacheDir != null) return cacheDir;
            Context ctx;
            synchronized (LOCK) { ctx = appContext; }
            if (ctx == null) return null;
            File dir = new File(ctx.getCacheDir(), "online-cover");
            if (!dir.isDirectory() && !dir.mkdirs()) return null;
            cacheDir = dir;
            return cacheDir;
        }
    }

    private static String loadDisk(String trackKey) {
        File dir = ensureCacheDir();
        if (dir == null) return "";
        File file = new File(dir, sha256(trackKey) + ".jpg");
        synchronized (DISK_LOCK) {
            if (!file.isFile() || file.length() < 32 || file.length() > 512 * 1024) return "";
            try {
                byte[] jpeg = readBounded(new FileInputStream(file), 512 * 1024);
                file.setLastModified(System.currentTimeMillis());
                return PREFIX + Base64.encodeToString(jpeg, Base64.NO_WRAP);
            } catch (IOException failure) {
                return "";
            }
        }
    }

    private static void saveDisk(String trackKey, String dataUri) {
        if (!dataUri.startsWith(PREFIX)) return;
        File dir = ensureCacheDir();
        if (dir == null) return;
        byte[] jpeg;
        try {
            jpeg = Base64.decode(dataUri.substring(PREFIX.length()), Base64.DEFAULT);
        } catch (IllegalArgumentException ignored) {
            return;
        }
        if (jpeg == null || jpeg.length < 32) return;
        String name = sha256(trackKey);
        File target = new File(dir, name + ".jpg");
        File tmp = new File(dir, name + ".tmp");
        synchronized (DISK_LOCK) {
            FileOutputStream out = null;
            try {
                out = new FileOutputStream(tmp);
                out.write(jpeg);
                out.flush();
                out.close();
                out = null;
                if (!tmp.renameTo(target)) {
                    target.delete();
                    tmp.renameTo(target);
                }
                pruneDisk(dir);
            } catch (IOException failure) {
                Log.w(TAG, "online cover disk save failed: " + failure);
                tmp.delete();
            } finally {
                if (out != null) {
                    try { out.close(); } catch (IOException ignored) { }
                }
            }
        }
    }

    private static void pruneDisk(File dir) {
        File[] files = dir.listFiles();
        if (files == null || files.length <= DISK_MAX) return;
        Arrays.sort(files, new Comparator<File>() {
            @Override public int compare(File a, File b) {
                long diff = b.lastModified() - a.lastModified();
                return diff < 0 ? -1 : diff > 0 ? 1 : 0;
            }
        });
        for (int i = DISK_MAX; i < files.length; i++) files[i].delete();
    }

    private static boolean titleMatches(String want, String got) {
        if (want.isEmpty() || got.isEmpty()) return false;
        if (got.equals(want)) return true;
        // 짧은 제목("love")이 "lovely…"에 붙지 않게, 포함 일치는 짧은 쪽이 4글자 이상일 때만(검수 2026-12-01)
        if (Math.min(want.length(), got.length()) < 4) return false;
        return got.contains(want) || want.contains(got);
    }

    private static boolean artistMatches(String want, String got) {
        if (want.isEmpty() || got.isEmpty()) return false;
        return got.equals(want) || got.contains(want) || want.contains(got);
    }

    private static String norm(String raw) {
        if (raw == null) return "";
        String cleaned = raw.replaceAll("\\([^)]*\\)|\\[[^\\]]*\\]", " ");
        return cleaned.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{Nd}]", "");
    }

    private static String enc(String value) throws IOException {
        return URLEncoder.encode(value, "UTF-8");
    }

    private static String sha256(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (int i = 0; i < digest.length; i++) {
                sb.append(Character.forDigit((digest[i] >> 4) & 0xf, 16));
                sb.append(Character.forDigit(digest[i] & 0xf, 16));
            }
            return sb.toString();
        } catch (Exception failure) {
            return Integer.toHexString(value.hashCode());
        }
    }

    private static <K, V> void trimLru(LinkedHashMap<K, V> map, int max) {
        Iterator<Map.Entry<K, V>> it = map.entrySet().iterator();
        while (map.size() > max && it.hasNext()) {
            it.next();
            it.remove();
        }
    }

    private static final class RateLimitException extends Exception {}
}
