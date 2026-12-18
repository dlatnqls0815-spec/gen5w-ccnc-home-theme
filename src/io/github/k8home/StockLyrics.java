package io.github.k8home;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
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
import java.net.InetAddress;
import java.net.Socket;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * Lyrics for the playing Bluetooth/USB track from LRCLIB (lrclib.net, free, no key), then NetEase Cloud Music
 * (music.163.com, unofficial, has many Korean songs LRCLIB lacks). Only title, artist and length leave the car. Results (also "not found") are cached in the app's cache dir so a song is fetched once.
 * Result JSON for the page: {"synced": LRC text, "plain": text, "album": name} or {"none": true}.
 */
class StockLyrics {
    interface Visibility { boolean active(); }
    interface Callback { void done(String key, String json); }

    private static final String TAG = "K8Lyrics";
    private static final String API = "https://lrclib.net/api/";
    private static final String NETEASE = "https://music.163.com/api/";
    // NetEase puts credits as timed lines ("[00:00.00] 作词 : …"); they are not lyrics.
    private static final java.util.regex.Pattern CREDIT = java.util.regex.Pattern.compile(
        "(?m)^\\[[^\\]]*\\][ \\t]*(作词|作曲|编曲|制作人|制作|混音|母带|监制|和声|吉他|贝斯|鼓|录音|出品|发行|词|曲)[^:：\\n]{0,8}[:：].*(\\n|$)");
    private static final String NONE = "{\"none\":true}";

    private final File dir;            // 앱 안 예전 저장(업데이트 때 지워짐) — 읽기만, 찾으면 영속 폴더로 옮긴다
    private final File keepDir;        // 1차 영속: /sdcard/K8Home/lyrics (NEMESIS 업데이트에도 남음)
    private final File backupKeepDir;  // 2차 영속 폴백: /data/nemesis/logs/k8home.keys/lyrics (postinstall 777, 업데이트에도 남음)
    private static final long NONE_RETRY_MS = 7L * 24 * 60 * 60 * 1000;   // "가사 없음"은 7일 뒤 다시 찾아본다
    private static final long FAIL_RETRY_MS = 24L * 60 * 60 * 1000;     // 미리 받기에서 실패한 곡은 하루 동안 다시 받지 않는다
    private static final String FAIL_PREFS = "lyrics_prefetch_fail";      // 파일 이름(해시) → 실패 시각
    private static final int FAIL_PRUNE_AT = 4000;
    private static final int KEEP_MAX_FILES = 20000;                      // 곡당 수 KB, 넘으면 오래된 것부터 지움(USB 가져오기 포함)
    private static final int ALIAS_BUCKET_MAX = 30;                       // 같은 정규화 제목 아래 별칭 색인 최대 항목 수
    private static final String ALIAS_BACKFILL_MARKER = ".alias_v1";
    private static final Object CACHE_IO_LOCK = new Object();
    private static final java.util.Set<String> IN_FLIGHT_KEYS = new java.util.HashSet<String>();
    private static int writesSincePrune;
    private static volatile boolean aliasBackfillStarted;
    private static volatile String lastDiagEvent = "init";
    private final Context app;
    private volatile int requestSeq;
    // 로컬 디스크 조회(cacheWorker)와 외부 네트워크(netWorker)를 분리해 죽은 Wi-Fi/무선 AA 타임아웃이 캐시 읽기를 막지 않게 한다.
    private static final ExecutorService cacheWorker = Executors.newSingleThreadExecutor();
    private static final ExecutorService netWorker = Executors.newSingleThreadExecutor();

    // 1.0.9: 곡별 가사 손 맞춤(ms). 키 = 가사 키(제목·가수) 해시. 0 이면 지움.
    private static final String OFFSET_PREFS = "lyrics_offset";

    static int offset(Context context, String key) {
        if (key == null) return 0;
        return context.getSharedPreferences(OFFSET_PREFS, Context.MODE_PRIVATE).getInt(Integer.toHexString(key.hashCode()), 0);
    }

    static void setOffset(Context context, String key, int ms) {
        if (key == null || key.isEmpty()) return;
        android.content.SharedPreferences prefs = context.getSharedPreferences(OFFSET_PREFS, Context.MODE_PRIVATE);
        int v = Math.max(-10000, Math.min(10000, ms));
        android.content.SharedPreferences.Editor e = prefs.edit();
        if (prefs.getAll().size() > 2000) e.clear();   // 곡 수천 개면 한 번 비운다(값은 작은 보정이라 잃어도 괜찮음)
        String name = Integer.toHexString(key.hashCode());
        if (v == 0) e.remove(name); else e.putInt(name, v);
        e.apply();
        Log.i(TAG, "lyrics offset " + v + "ms");
    }

    /** 가사 JSON 에 지금 손 맞춤 값을 넣는다(없거나 "없음"이면 그대로). */
    static String withOffset(Context context, String key, String json) {
        if (json == null || json.isEmpty() || NONE.equals(json)) return json;
        int v = offset(context, key);
        try {
            JSONObject o = new JSONObject(json);
            if (v == 0 && !o.has("offset")) return json;
            if (v == 0) o.remove("offset"); else o.put("offset", v);
            return o.toString();
        } catch (JSONException bad) {
            return json;
        }
    }

    StockLyrics(Context context) {
        this(context,
            new File(context.getCacheDir(), "lyrics3"),   // test60: NetEase·앨범 추가 전 저장분은 다시 찾는다
            new File(android.os.Environment.getExternalStorageDirectory(), "K8Home/lyrics"),
            new File("/data/nemesis/logs/k8home.keys/lyrics"));
    }

    StockLyrics(Context context, File legacyDir, File keepDir, File backupKeepDir) {
        this.app = context == null ? null : context.getApplicationContext();
        this.dir = legacyDir;
        this.keepDir = keepDir;
        this.backupKeepDir = backupKeepDir;
    }

    /**
     * 네트워크 호출 없이 로컬 영속 캐시(/sdcard/K8Home/lyrics 등)와 USB 가사 색인에서만 앨범명을 조회한다.
     * 홈 화면·분할창 미디어 카드의 앨범명 분리 표시에 사용(워커 스레드 호출).
     */
    String peekCachedAlbum(String key, String title, String artist, int seconds) {
        if (key == null || title == null || title.trim().isEmpty()) return "";
        String name = Integer.toHexString(key.hashCode()) + ".json";
        CachedHit hit = readAny(name, key);
        String json = hit == null ? null : hit.json;
        if (json == null || NONE.equals(json)) {
            String alias = aliasLookup(title.trim(), artist == null ? "" : artist.trim(), seconds);
            if (alias != null) json = alias;
        }
        if (json == null || NONE.equals(json)) return "";
        try {
            return new JSONObject(json).optString("album", "").trim();
        } catch (JSONException ignored) {
            return "";
        }
    }

    boolean lyricsEnabled() { return app == null || ThemePrefs.lyrics(app); }
    boolean wifiAvailable() { return app != null && isWifiConnected(app); }
    String fetchOnline(String title, String artist, int seconds, Visibility visibility) {
        return fetch(title, artist, seconds, visibility);
    }

    /** Fetches on background threads; local cache replies immediately without waiting on network timeouts. */
    synchronized void request(final String key, final String title, final String artist, final int seconds,
            final Visibility visibility, final Callback rawCallback) {
        if (!lyricsEnabled() || !visibility.active()) return;
        final int seq = ++requestSeq;
        final Callback callback = new Callback() {   // 1.0.9: 어느 화면이든 곡별 손 맞춤 값을 같이 받는다
            @Override public void done(String doneKey, String json) {
                rawCallback.done(doneKey, app == null ? json : withOffset(app, doneKey, json));
            }
        };
        cacheWorker.execute(new Runnable() {
            @Override public void run() {
                if (seq != requestSeq || !lyricsEnabled() || !visibility.active()) return;
                String name = Integer.toHexString(key.hashCode()) + ".json";
                CachedHit hit = readAny(name, key);
                String json = hit == null ? null : hit.json;
                if (json == null || NONE.equals(json)) {   // USB·온라인 자동 색인: 제목·가수 표기가 달라도 제목 색인으로
                    String alias = aliasLookup(title, artist, seconds);
                    if (alias != null) {
                        writePersistent(name, key, alias, title, artist, seconds);
                        json = alias;
                        hit = null;
                    }
                }
                // 못 찾은 곡은 7일 지나면 Wi-Fi 가 있을 때 다시 찾는다(없으면 그대로 "없음")
                boolean staleNone = NONE.equals(json) && hit != null
                    && System.currentTimeMillis() - hit.lastModified > NONE_RETRY_MS && wifiAvailable();
                // 1.0.9: 저장된 가사가 다른 길이(다른 버전·라이브)로 맞춘 것이면 먼저 캐시를 즉시 보여 주고, 뒤에서 길이로 다시 찾는다
                boolean mismatch = json != null && !NONE.equals(json) && seconds > 0
                    && lengthMismatch(json, seconds) && wifiAvailable();
                if (json != null && !staleNone) {
                    lastDiagEvent = "hit:" + (NONE.equals(json) ? "none" : (mismatch ? "mismatch" : "ok"));
                    callback.done(key, json);
                    if (!mismatch) return;
                    Log.i(TAG, "cached lyrics are for another length: background refetch with " + seconds + "s");
                    dispatchNetFetch(seq, name, key, title, artist, seconds, json, visibility, callback);
                    return;
                }
                if (!wifiAvailable()) {   // 차량 내장 LTE/모뎀 등 비-Wi-Fi 경로에서는 가사 외부 요청을 보내지 않는다
                    lastDiagEvent = "miss:nowifi";
                    Log.i(TAG, "lyrics skipped: wifi not connected");
                    callback.done(key, NONE);
                    return;
                }
                dispatchNetFetch(seq, name, key, title, artist, seconds, null, visibility, callback);
            }
        });
    }

    private void dispatchNetFetch(final int seq, final String name, final String key, final String title,
            final String artist, final int seconds, final String otherVersion,
            final Visibility visibility, final Callback callback) {
        netWorker.execute(new Runnable() {
            @Override public void run() {
                if (seq != requestSeq || !lyricsEnabled() || !visibility.active()) return;
                synchronized (IN_FLIGHT_KEYS) {
                    while (IN_FLIGHT_KEYS.contains(key)) {
                        try { IN_FLIGHT_KEYS.wait(500); } catch (InterruptedException ignored) { break; }
                        if (seq != requestSeq || !lyricsEnabled() || !visibility.active()) return;
                    }
                    CachedHit afterWait = readAny(name, key);
                    if (afterWait != null && otherVersion == null && !(NONE.equals(afterWait.json)
                            && System.currentTimeMillis() - afterWait.lastModified > NONE_RETRY_MS)) {
                        lastDiagEvent = "hit:wait";
                        callback.done(key, afterWait.json);
                        return;
                    }
                    IN_FLIGHT_KEYS.add(key);
                }
                String fetched;
                try {
                    fetched = fetchOnline(title, artist, seconds, new Visibility() {
                        @Override public boolean active() {
                            return seq == requestSeq && lyricsEnabled() && visibility.active() && wifiAvailable();
                        }
                    });
                    if (fetched != null) {
                        if (otherVersion == null || !NONE.equals(fetched)) {
                            writePersistent(name, key, fetched, title, artist, seconds);
                        }
                        lastDiagEvent = "net:" + (NONE.equals(fetched) ? "none" : "saved");
                    } else {
                        lastDiagEvent = "net:fail";
                    }
                } finally {
                    synchronized (IN_FLIGHT_KEYS) {
                        IN_FLIGHT_KEYS.remove(key);
                        IN_FLIGHT_KEYS.notifyAll();
                    }
                }
                if (seq != requestSeq || !lyricsEnabled() || !visibility.active()) return;
                if (otherVersion != null) {
                    if (fetched != null && !NONE.equals(fetched)) callback.done(key, fetched);
                    return;
                }
                callback.done(key, fetched != null ? fetched : NONE);
            }
        });
    }

    /**
     * Wi-Fi 로 인터넷이 될 때 true(차량 내장 LTE/모뎀으로는 가사 요청을 보내지 않는다).
     * 1) 안드로이드가 아는 Wi-Fi(TYPE_WIFI, 내장 Wi-Fi 차).
     * 2) 1.0.9: 안드로이드가 모르는 무선 동글 — Wi-Fi 미탑재 차에 JMK 동글 등으로 붙인 핫스팟은 스크립트가 올린 커널
     *    인터페이스(rtwlan* 등)라 연결 관리자는 Wi-Fi 로 모른다(제보: 23년식 K8 + JMK 동글에서 "Wi-Fi 끊김").
     *    기본 경로(/proc/net/route 0.0.0.0)가 무선 이름(wlan·rtwlan·wl·ra·rtw) 인터페이스로 나가고, 그 인터페이스가 켜져 IPv4 가 있으면 Wi-Fi 로 본다.
     */
    static boolean isWifiConnected(Context context) {
        try {
            ConnectivityManager cm = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
            NetworkInfo active = cm == null ? null : cm.getActiveNetworkInfo();
            if (active != null && active.isConnected() && active.getType() == ConnectivityManager.TYPE_WIFI) return true;
        } catch (RuntimeException failure) {
            Log.w(TAG, "wifi state check failed: " + failure);
        }
        return wirelessDefaultRoute() != null;
    }

    private static volatile long routeCheckedAt;
    private static volatile String routeIface;

    /** 기본 경로가 나가는 무선 인터페이스 이름(켜져 있고 IPv4 있음), 없으면 null. 2초 동안 결과를 다시 쓴다. */
    static String wirelessDefaultRoute() {
        long now = android.os.SystemClock.elapsedRealtime();
        if (routeCheckedAt != 0 && now - routeCheckedAt < 2000) return routeIface;
        String found = null;
        java.io.BufferedReader r = null;
        try {
            r = new java.io.BufferedReader(new java.io.FileReader("/proc/net/route"));
            String line = r.readLine();   // 머리줄
            while ((line = r.readLine()) != null) {
                String[] f = line.trim().split("\\s+");
                if (f.length < 4 || !"00000000".equals(f[1])) continue;
                int flags;
                try { flags = Integer.parseInt(f[3], 16); } catch (NumberFormatException bad) { continue; }
                if ((flags & 1) == 0 || !isWirelessName(f[0])) continue;   // RTF_UP
                java.net.NetworkInterface ni = java.net.NetworkInterface.getByName(f[0]);
                if (ni == null || !ni.isUp()) continue;
                for (java.util.Enumeration<java.net.InetAddress> a = ni.getInetAddresses(); a.hasMoreElements(); ) {
                    java.net.InetAddress addr = a.nextElement();
                    if (addr instanceof java.net.Inet4Address && !addr.isLoopbackAddress()) { found = f[0]; break; }
                }
                if (found != null) break;
            }
        } catch (Exception failure) {
            found = null;
        } finally {
            if (r != null) try { r.close(); } catch (java.io.IOException ignored) { }
        }
        String before = routeIface;
        routeIface = found;
        routeCheckedAt = now;
        if (found != null ? !found.equals(before) : before != null) Log.i(TAG, "wireless default route: " + found);
        return found;
    }

    static boolean isWirelessName(String iface) {
        if (iface == null) return false;
        String n = iface.toLowerCase(java.util.Locale.ROOT);
        return n.startsWith("wlan") || n.startsWith("rtwlan") || n.startsWith("rtw") || n.startsWith("wl") || n.startsWith("ra");
    }

    /** Lyrics JSON, NONE when LRCLIB has none, null when the network failed. */
    private static String fetch(String title, String artist, int seconds, Visibility visibility) {
        try {
            JSONObject hit = null;
            if (!artist.isEmpty() && seconds > 0) {
                String body = get(API + "get?track_name=" + enc(title) + "&artist_name=" + enc(artist) + "&duration=" + seconds);
                if (body != null) hit = new JSONObject(body);
            }
            if (hit == null || !hasLyrics(hit)) {
                if (!visibility.active()) return null;
                String query = artist.isEmpty() ? "q=" + enc(title) : "track_name=" + enc(title) + "&artist_name=" + enc(artist);
                String body = get(API + "search?" + query);
                hit = body == null ? null : best(new JSONArray(body), seconds);
            }
            Log.i(TAG, "lyrics " + (hit == null ? "none" : hit.optString("syncedLyrics").isEmpty() ? "plain" : "synced"));
            if (hit == null) return visibility.active() ? netease(title, artist, seconds, visibility) : null;
            JSONObject out = new JSONObject().put("synced", hit.optString("syncedLyrics", ""))
                .put("plain", hit.optString("plainLyrics", "")).put("album", hit.optString("albumName", ""));
            double dur = hit.optDouble("duration", 0);
            if (dur > 0) out.put("dur", Math.round(dur));   // 1.0.9: 맞춘 가사의 곡 길이(초) — 다른 버전 판별용
            return out.toString();
        } catch (IOException | JSONException | RuntimeException failure) {
            Log.w(TAG, "lyrics fetch failed: " + failure);
            return null;
        }
    }

    /** NetEase search: a song with the same title and a length within 3 s (or the same artist when the length is unknown). */
    private static String netease(String title, String artist, int seconds, Visibility visibility) throws IOException, JSONException {
        String body = get(NETEASE + "search/get?type=1&limit=10&s=" + enc(artist.isEmpty() ? title : title + " " + artist));
        String[] albumOut = new String[] { "" };
        long[] match = parseNeteaseSearch(body, title, artist, seconds, albumOut);
        if (match == null) {
            Log.i(TAG, "netease none");
            return NONE;
        }
        if (!visibility.active()) return null;
        String lyric = get(NETEASE + "song/lyric?lv=1&id=" + match[0]);
        return parseNeteaseLyric(lyric, albumOut[0], match[1]);
    }

    /** NetEase 검색 JSON 파싱. HTTP 200 이라도 code != 200(예: -460 차단)이면 IOException 으로 일시 실패 처리한다. */
    static long[] parseNeteaseSearch(String body, String title, String artist, int seconds, String[] albumOut)
            throws IOException, JSONException {
        if (body == null) return null;
        JSONObject root = new JSONObject(body);
        int code = root.optInt("code", 200);
        if (code != 200) throw new IOException("NetEase search code " + code);
        JSONObject res = root.optJSONObject("result");
        JSONArray songs = res == null ? null : res.optJSONArray("songs");
        for (int i = 0; songs != null && i < songs.length(); i++) {
            JSONObject o = songs.getJSONObject(i);
            if (!same(o.optString("name"), title)) continue;
            JSONArray artists = o.optJSONArray("artists");
            boolean artistOk = artists != null && artists.length() > 0 && same(artists.getJSONObject(0).optString("name"), artist);
            if (seconds > 0 ? Math.abs(o.optLong("duration") / 1000.0 - seconds) <= 3 : artistOk) {
                JSONObject al = o.optJSONObject("album");
                if (albumOut != null && albumOut.length > 0) albumOut[0] = al == null ? "" : al.optString("name", "");
                return new long[] { o.optLong("id"), o.optLong("duration") };
            }
        }
        return null;
    }

    /** NetEase 가사 JSON 파싱. code != 200 이면 IOException 으로 일시 실패 처리해 7일 NONE 고착을 막는다. */
    static String parseNeteaseLyric(String lyric, String album, long durMs) throws IOException, JSONException {
        if (lyric == null) return NONE;
        JSONObject root = new JSONObject(lyric);
        int code = root.optInt("code", 200);
        if (code != 200) throw new IOException("NetEase lyric code " + code);
        JSONObject lrc = root.optJSONObject("lrc");
        String text = lrc == null ? "" : CREDIT.matcher(lrc.optString("lyric", "")).replaceAll("").trim();
        if (text.isEmpty()) return NONE;
        boolean synced = text.matches("(?s)\\s*\\[\\d+:\\d+.*");
        Log.i(TAG, "netease " + (synced ? "synced" : "plain"));
        JSONObject out = new JSONObject().put("synced", synced ? text : "").put("plain", synced ? "" : text)
            .put("album", album == null ? "" : album);
        if (durMs > 0) out.put("dur", Math.round(durMs / 1000.0));
        return out.toString();
    }

    /** 저장 가사의 곡 길이("dur", 초)가 지금 곡과 3초 넘게 다르면 true. 길이 없는 가사(예전 저장·USB 가져오기)는 false. */
    static boolean lengthMismatch(String json, int seconds) {
        try {
            long dur = new JSONObject(json).optLong("dur", 0);
            return dur > 0 && seconds > 0 && Math.abs(dur - seconds) > 3;
        } catch (JSONException bad) {
            return false;
        }
    }

    private static boolean same(String a, String b) {
        return a.replaceAll("\\s+", "").equalsIgnoreCase(b.replaceAll("\\s+", ""));
    }

    private static boolean hasLyrics(JSONObject o) {
        return !o.optString("syncedLyrics", "").isEmpty() || !o.optString("plainLyrics", "").isEmpty();
    }

    /** First result with synced lyrics and a length within 3 s, else the first one with any lyrics. */
    private static JSONObject best(JSONArray results, int seconds) {
        JSONObject any = null;
        for (int i = 0; i < results.length(); i++) {
            JSONObject o = results.optJSONObject(i);
            if (o == null || !hasLyrics(o)) continue;
            boolean close = seconds <= 0 || Math.abs(o.optDouble("duration", 0) - seconds) <= 3;
            if (close && !o.optString("syncedLyrics", "").isEmpty()) return o;
            if (any == null && close) any = o;
        }
        return any;
    }

    /** Body of a 200 reply, null for 404; throws on network errors. */
    private static String get(String url) throws IOException {
        HttpURLConnection http = (HttpURLConnection) new URL(url).openConnection();
        if (http instanceof HttpsURLConnection) ((HttpsURLConnection) http).setSSLSocketFactory(Tls12.INSTANCE);
        http.setConnectTimeout(8000);
        http.setReadTimeout(10000);
        http.setRequestProperty("User-Agent", "K8ccNCHome/0.5");
        if (url.startsWith(NETEASE)) http.setRequestProperty("Referer", "https://music.163.com/");
        try {
            int code = http.getResponseCode();
            if (code == 404) return null;
            if (code != 200) throw new IOException("HTTP " + code);
            return new String(readAll(http.getInputStream()), "UTF-8");
        } finally {
            http.disconnect();
        }
    }

    private static String enc(String value) throws IOException {
        return URLEncoder.encode(value, "UTF-8");
    }

    private static byte[] readAll(InputStream in) throws IOException {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            for (int n; (n = in.read(buffer)) > 0; ) out.write(buffer, 0, n);
            return out.toByteArray();
        } finally {
            in.close();
        }
    }

    static final class CachedHit {
        final String json;
        final long lastModified;

        CachedHit(String json, long lastModified) {
            this.json = json;
            this.lastModified = lastModified;
        }
    }

    /** 1차(/sdcard) → 2차(/data/nemesis) → 구 내부 캐시 순으로 찾는다. 상위 경로에 NONE 이 있어도 하위에 유효 가사가 있으면 우선한다. */
    CachedHit readAny(String name, String key) {
        synchronized (CACHE_IO_LOCK) {
            CachedHit noneHit = null;
            if (keepDir != null) {
                File primary = new File(keepDir, name);
                String json = read(primary, key);
                if (json != null) {
                    if (!NONE.equals(json)) return new CachedHit(json, primary.lastModified());
                    noneHit = new CachedHit(json, primary.lastModified());
                }
            }
            if (backupKeepDir != null) {
                File secondary = new File(backupKeepDir, name);
                String json = read(secondary, key);
                if (json != null) {
                    if (!NONE.equals(json)) {
                        if (keepDir != null) writeAtomic(keepDir, name, key, json, false);
                        return new CachedHit(json, secondary.lastModified());
                    }
                    if (noneHit == null) noneHit = new CachedHit(json, secondary.lastModified());
                }
            }
            if (dir != null) {
                File legacy = new File(dir, name);
                String json = read(legacy, key);
                if (json != null) {
                    if (!NONE.equals(json)) {
                        writePersistentLocked(name, key, json, null, null, 0);
                        return new CachedHit(json, legacy.lastModified());
                    }
                    if (noneHit == null) {
                        writePersistentLocked(name, key, json, null, null, 0);
                        noneHit = new CachedHit(json, legacy.lastModified());
                    }
                }
            }
            return noneHit;
        }
    }

    /** Cached JSON for this exact key, or null. The first line of the file is the key (guards hash collisions). */
    private static String read(File file, String key) {
        if (!file.isFile()) return null;
        try {
            String text = new String(readAll(new FileInputStream(file)), "UTF-8");
            int cut = text.indexOf('\u0000');
            return cut > 0 && text.substring(0, cut).equals(key) ? text.substring(cut + 1) : null;
        } catch (IOException failure) {
            return null;
        }
    }

    private static boolean ensureDir(File target, boolean worldOpen) {
        if (target == null) return false;
        if (!target.isDirectory() && !target.mkdirs()) return false;
        if (worldOpen) {
            target.setReadable(true, false);
            target.setWritable(true, false);
            target.setExecutable(true, false);
        }
        return true;
    }

    /** 임시 파일에 쓴 뒤 이름을 바꿔 전원 차단 손상을 줄이고, 재설치 뒤 새 UID 에서도 읽고 지울 수 있게 권한을 연다. */
    private static boolean writeAtomic(File parent, String name, String key, String json, boolean worldOpen) {
        if (!ensureDir(parent, worldOpen)) return false;
        File target = new File(parent, name);
        File tmp = new File(parent, name + ".tmp");
        try {
            byte[] data = (key + '\u0000' + json).getBytes("UTF-8");
            FileOutputStream out = new FileOutputStream(tmp);
            try {
                out.write(data);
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
                    try { direct.write(data); } finally { direct.close(); }
                    if (worldOpen) {
                        target.setReadable(true, false);
                        target.setWritable(true, false);
                    }
                }
            }
            return true;
        } catch (IOException | RuntimeException failure) {
            tmp.delete();
            Log.w(TAG, "lyrics cache write failed (" + parent + "): " + failure);
            return false;
        }
    }

    void writePersistent(String name, String key, String json, String title, String artist, int seconds) {
        synchronized (CACHE_IO_LOCK) {
            writePersistentLocked(name, key, json, title, artist, seconds);
        }
    }

    private void writePersistentLocked(String name, String key, String json, String title, String artist, int seconds) {
        boolean wroteKeep = keepDir != null && writeAtomic(keepDir, name, key, json, false);
        if (wroteKeep) {
            maybePruneLocked(keepDir);
        } else if (backupKeepDir != null && writeAtomic(backupKeepDir, name, key, json, true)) {
            maybePruneLocked(backupKeepDir);
        } else if (dir != null) {
            Log.w(TAG, "lyrics persistent storage unavailable; falling back to app cache");
            writeAtomic(dir, name, key, json, false);
        }
        if (json != null && !NONE.equals(json) && title != null && !title.trim().isEmpty()) {
            updateAliasIndexLocked(title.trim(), artist == null ? "" : artist.trim(), seconds, json);
        }
    }

    private void maybePruneLocked(File folder) {
        if (++writesSincePrune >= 50) {
            writesSincePrune = 0;
            prune(folder, KEEP_MAX_FILES);
        }
    }

    /** PRE_SKIPPED: 하루 안에 받다가 실패한 곡이라 이번엔 건너뜀(실패 기록은 LyricsPrefetch 화면 '나중에 다시 받을 곡'). */
    static final int PRE_CACHED = 0, PRE_SAVED = 1, PRE_NONE = 2, PRE_FAILED = 3, PRE_NO_WIFI = 4, PRE_SKIPPED = 5;

    /**
     * 가사 미리 받기(LyricsPrefetch)용: request() 와 같은 저장 규칙으로 한 곡을 부르는 스레드에서 바로 처리한다.
     * key 는 화면과 같은 "제목\n가수". 이미 있으면 PRE_CACHED, Wi-Fi 가 아니면 PRE_NO_WIFI(받지 않음).
     */
    int prefetchSync(String key, String title, String artist, int seconds, final Visibility visibility) {
        String name = Integer.toHexString(key.hashCode()) + ".json";
        CachedHit hit = readAny(name, key);
        String json = hit == null ? null : hit.json;
        if (json == null || NONE.equals(json)) {
            String alias = aliasLookup(title, artist, seconds);
            if (alias != null) {
                writePersistent(name, key, alias, title, artist, seconds);
                return PRE_CACHED;
            }
        }
        boolean staleNone = NONE.equals(json) && hit != null && System.currentTimeMillis() - hit.lastModified > NONE_RETRY_MS;
        boolean mismatch = json != null && !NONE.equals(json) && seconds > 0 && lengthMismatch(json, seconds);
        if (json != null && !staleNone && !mismatch) return PRE_CACHED;
        String otherVersion = mismatch ? json : null;
        SharedPreferences fails = app == null ? null : app.getSharedPreferences(FAIL_PREFS, Context.MODE_PRIVATE);
        long failedAt = fails == null ? 0L : fails.getLong(name, 0L);
        long now = System.currentTimeMillis();
        if (failedAt > 0 && now - failedAt >= 0 && now - failedAt < FAIL_RETRY_MS) {
            return otherVersion != null ? PRE_CACHED : PRE_SKIPPED;
        }
        if (!wifiAvailable()) return otherVersion != null ? PRE_CACHED : PRE_NO_WIFI;
        synchronized (IN_FLIGHT_KEYS) {
            while (IN_FLIGHT_KEYS.contains(key)) {
                try { IN_FLIGHT_KEYS.wait(500); } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                    return otherVersion != null ? PRE_CACHED : PRE_FAILED;
                }
                if (!visibility.active()) return otherVersion != null ? PRE_CACHED : PRE_FAILED;
            }
            CachedHit afterWait = readAny(name, key);
            String afterJson = afterWait == null ? null : afterWait.json;
            boolean afterStaleNone = NONE.equals(afterJson) && afterWait != null
                && System.currentTimeMillis() - afterWait.lastModified > NONE_RETRY_MS;
            boolean afterMismatch = afterJson != null && !NONE.equals(afterJson)
                && seconds > 0 && lengthMismatch(afterJson, seconds);
            if (afterJson != null && !afterStaleNone && !afterMismatch) return PRE_CACHED;
            IN_FLIGHT_KEYS.add(key);
        }
        String got;
        try {
            got = fetchOnline(title, artist, seconds, new Visibility() {
                @Override public boolean active() { return visibility.active() && wifiAvailable(); }
            });
            if (got != null && (otherVersion == null || !NONE.equals(got))) {
                writePersistent(name, key, got, title, artist, seconds);
            }
        } finally {
            synchronized (IN_FLIGHT_KEYS) {
                IN_FLIGHT_KEYS.remove(key);
                IN_FLIGHT_KEYS.notifyAll();
            }
        }
        if (got == null) {
            if (otherVersion != null) return PRE_CACHED;
            // 멈춤·Wi-Fi 끊김으로 못 받은 것은 실패로 적지 않는다(다음에 바로 다시 받게).
            if (fails != null && visibility.active() && wifiAvailable()) noteFailure(fails, name, now);
            return PRE_FAILED;
        }
        if (otherVersion != null && NONE.equals(got)) return PRE_CACHED;
        if (fails != null && failedAt > 0) fails.edit().remove(name).apply();
        return NONE.equals(got) ? PRE_NONE : PRE_SAVED;
    }

    private static void noteFailure(SharedPreferences fails, String name, long now) {
        SharedPreferences.Editor edit = fails.edit().putLong(name, now);
        java.util.Map<String, ?> all = fails.getAll();
        if (all.size() >= FAIL_PRUNE_AT) {
            for (java.util.Map.Entry<String, ?> e : all.entrySet()) {
                Object v = e.getValue();
                if (!(v instanceof Long) || now - (Long) v >= FAIL_RETRY_MS || (Long) v > now) edit.remove(e.getKey());
            }
        }
        edit.apply();
    }

    // ───────── USB 로 넣은 가사(tools/lyrics_usb.cjs) ─────────
    // 같은 규칙이 tools/lyrics_usb.cjs 의 norm()·variants() 에 있다. 바꾸면 둘 다 바꿀 것.

    static String norm(String s) {
        String base = java.text.Normalizer.normalize(s == null ? "" : s, java.text.Normalizer.Form.NFKC)
            .toLowerCase(java.util.Locale.ROOT);
        String cut = base.replaceAll("\\([^)]*\\)|\\[[^\\]]*\\]|【[^】]*】|〈[^〉]*〉", " ")
            .replaceFirst("\\s(feat\\.?|ft\\.?|featuring)\\s.*$", "")
            .replaceFirst("\\s-\\s.*$", "");
        String out = cut.replaceAll("[^\\p{L}\\p{N}]", "");
        return out.isEmpty() ? base.replaceAll("[^\\p{L}\\p{N}]", "") : out;
    }

    private static final java.util.regex.Pattern BRACKET = java.util.regex.Pattern.compile("\\(([^)]*)\\)|\\[([^\\]]*)\\]");
    private static final java.util.regex.Pattern BRACKET_SKIP = java.util.regex.Pattern.compile(
        "(?i)^(feat|ft|prod|with|from|inst|live|remaster|ver|version|official|audio|mv)\\b.*");

    /** 표기 별칭: "비비 (BIBI)" → 비비·bibi, "Bam Yang Gang (밤양갱)" → bamyanggang·밤양갱 (정규화한 값). */
    static java.util.LinkedHashSet<String> variants(String s) {
        java.util.LinkedHashSet<String> out = new java.util.LinkedHashSet<String>();
        String raw = s == null ? "" : s;
        out.add(norm(raw));
        String bare = raw.replaceAll("\\([^)]*\\)|\\[[^\\]]*\\]", " ").trim();
        if (!bare.isEmpty()) out.add(norm(bare));
        java.util.regex.Matcher m = BRACKET.matcher(raw);
        while (m.find()) {
            String inner = (m.group(1) != null ? m.group(1) : m.group(2)).trim();
            if (!inner.isEmpty() && !BRACKET_SKIP.matcher(inner).matches()) out.add(norm(inner));
        }
        out.remove("");
        return out;
    }

    static java.util.Set<String> artistVariants(String artist) {
        java.util.Set<String> out = new java.util.HashSet<String>();
        String clean = artist == null ? "" : artist.trim();
        if (!clean.isEmpty()) out.addAll(variants(clean));
        for (String part : clean.split("(?i)\\s*(?:,|&|/|·|\\sx\\s|\\sand\\s|\\s?feat\\.?\\s|\\s?ft\\.?\\s)\\s*")) {
            if (!part.trim().isEmpty()) out.addAll(variants(part.trim()));
        }
        return out;
    }

    /**
     * 정확한 키가 없을 때 제목 색인(t*.json)에서 찾는다: 제목 별칭이 같고, 가수 별칭이 겹치거나 곡 길이가 2초 안.
     * 둘 다 안 맞으면(같은 제목 다른 곡일 수 있음) 쓰지 않는다.
     */
    String aliasLookup(String title, String artist, int seconds) {
        java.util.Set<String> artists = artistVariants(artist);
        for (String nt : variants(title)) {
            if (nt.length() < 2) continue;
            String key = '\u0001' + nt;
            String name = "t" + Integer.toHexString(key.hashCode()) + ".json";
            String body;
            synchronized (CACHE_IO_LOCK) {
                body = keepDir == null ? null : read(new File(keepDir, name), key);
                if (body == null && backupKeepDir != null) body = read(new File(backupKeepDir, name), key);
            }
            if (body == null) continue;
            try {
                JSONArray list = new JSONArray(body);
                JSONObject byLength = null;
                for (int i = 0; i < list.length(); i++) {
                    JSONObject e = list.getJSONObject(i);
                    JSONArray a = e.optJSONArray("a");
                    for (int j = 0; a != null && j < a.length(); j++) {
                        if (artists.contains(a.optString(j))) return e.getJSONObject("l").toString();
                    }
                    int d = e.optInt("d");
                    if (byLength == null && seconds > 0 && d > 0 && Math.abs(d - seconds) <= 2) byLength = e;
                }
                if (byLength != null) return byLength.getJSONObject("l").toString();
            } catch (JSONException failure) {
                Log.w(TAG, "alias read failed " + name + ": " + failure);
            }
        }
        return null;
    }

    /** 온라인 저장·기존 캐시 백필 시 제목 별칭 색인(t*.json)을 병합 갱신한다(CACHE_IO_LOCK 보유 상태). */
    private void updateAliasIndexLocked(String title, String artist, int seconds, String json) {
        try {
            JSONObject raw = new JSONObject(json);
            String synced = raw.optString("synced", "");
            String plain = raw.optString("plain", "");
            if (synced.isEmpty() && plain.isEmpty()) return;
            int dur = raw.optInt("dur", 0);
            if (dur <= 0 && seconds > 0) dur = seconds;
            java.util.Set<String> av = artistVariants(artist);
            if (av.isEmpty() && dur <= 0) return;
            JSONObject cleanL = new JSONObject().put("synced", synced).put("plain", plain)
                .put("album", raw.optString("album", ""));
            if (dur > 0) cleanL.put("dur", dur);
            JSONObject entry = new JSONObject();
            JSONArray aArr = new JSONArray();
            for (String s : av) aArr.put(s);
            entry.put("a", aArr).put("d", dur).put("l", cleanL);
            JSONArray single = new JSONArray().put(entry);
            for (String nt : variants(title)) {
                if (nt.length() < 2) continue;
                String aKey = '\u0001' + nt;
                String aName = "t" + Integer.toHexString(aKey.hashCode()) + ".json";
                mergeAndWriteAliasLocked(aName, aKey, single);
            }
        } catch (JSONException ignored) { }
    }

    private void mergeAndWriteAliasLocked(String aName, String aKey, JSONArray incoming) {
        String existingBody = keepDir == null ? null : read(new File(keepDir, aName), aKey);
        if (existingBody == null && backupKeepDir != null) existingBody = read(new File(backupKeepDir, aName), aKey);
        JSONArray list;
        if (existingBody != null) {
            try { list = new JSONArray(existingBody); } catch (JSONException bad) { list = new JSONArray(); }
        } else {
            list = new JSONArray();
        }
        boolean changed = false;
        for (int k = 0; k < incoming.length(); k++) {
            JSONObject inc = incoming.optJSONObject(k);
            if (inc == null) continue;
            JSONObject incL = inc.optJSONObject("l");
            if (incL == null) continue;
            java.util.Set<String> incA = jsonStringSet(inc.optJSONArray("a"));
            int incD = inc.optInt("d", 0);
            JSONObject matched = null;
            for (int i = 0; i < list.length(); i++) {
                JSONObject e = list.optJSONObject(i);
                if (e == null) continue;
                java.util.Set<String> curA = jsonStringSet(e.optJSONArray("a"));
                boolean artistOverlap = false;
                for (String s : incA) { if (curA.contains(s)) { artistOverlap = true; break; } }
                int curD = e.optInt("d", 0);
                boolean durClose = incD > 0 && curD > 0 && Math.abs(curD - incD) <= 2;
                if (artistOverlap || durClose) { matched = e; break; }
            }
            try {
                if (matched != null) {
                    java.util.Set<String> curA = jsonStringSet(matched.optJSONArray("a"));
                    int beforeSize = curA.size();
                    curA.addAll(incA);
                    if (curA.size() != beforeSize) {
                        JSONArray mergedA = new JSONArray();
                        for (String s : curA) mergedA.put(s);
                        matched.put("a", mergedA);
                        changed = true;
                    }
                    if (matched.optInt("d", 0) <= 0 && incD > 0) {
                        matched.put("d", incD);
                        changed = true;
                    }
                    JSONObject curL = matched.optJSONObject("l");
                    if (curL == null || !curL.toString().equals(incL.toString())) {
                        matched.put("l", incL);
                        changed = true;
                    }
                } else if (list.length() < ALIAS_BUCKET_MAX) {
                    list.put(inc);
                    changed = true;
                }
            } catch (JSONException ignored) { }
        }
        if (!changed && existingBody != null) return;
        String serialized = list.toString();
        if (keepDir == null || !writeAtomic(keepDir, aName, aKey, serialized, false)) {
            if (backupKeepDir != null) writeAtomic(backupKeepDir, aName, aKey, serialized, true);
        }
    }

    private static java.util.Set<String> jsonStringSet(JSONArray arr) {
        java.util.Set<String> out = new java.util.LinkedHashSet<String>();
        if (arr == null) return out;
        for (int i = 0; i < arr.length(); i++) {
            String v = arr.optString(i, "");
            if (!v.isEmpty()) out.add(v);
        }
        return out;
    }

    /** 기존에 저장돼 있던 가사 파일(.json)의 제목 별칭 색인(t*.json)을 업데이트 후 1회 저우선순위 스레드에서 보강한다. */
    void backfillAliasIndexAsync() {
        if (aliasBackfillStarted || hasAliasBackfillMarker()) return;
        aliasBackfillStarted = true;
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                backfillAliasIndexSync();
            }
        }, "k8-lyrics-alias-backfill");
        t.setPriority(Thread.MIN_PRIORITY);
        t.start();
    }

    int backfillAliasIndexSync() {
        if (hasAliasBackfillMarker()) return 0;
        int indexed = 0;
        File[] folders = new File[] { keepDir, backupKeepDir };
        for (File folder : folders) {
            if (folder == null || !folder.isDirectory()) continue;
            String[] names = folder.list();
            if (names == null) continue;
            for (String n : names) {
                if (!n.endsWith(".json") || n.startsWith("t")) continue;
                String text;
                try {
                    text = new String(readAll(new FileInputStream(new File(folder, n))), "UTF-8");
                } catch (IOException failure) {
                    continue;
                }
                int cut = text.indexOf('\u0000');
                if (cut <= 0) continue;
                String key = text.substring(0, cut);
                String json = text.substring(cut + 1);
                if (NONE.equals(json)) continue;
                int nl = key.indexOf('\n');
                String title = (nl >= 0 ? key.substring(0, nl) : key).trim();
                String artist = (nl >= 0 ? key.substring(nl + 1) : "").trim();
                if (title.isEmpty()) continue;
                synchronized (CACHE_IO_LOCK) {
                    updateAliasIndexLocked(title, artist, 0, json);
                }
                indexed++;
            }
        }
        writeAliasBackfillMarker();
        Log.i(TAG, "alias index backfill: " + indexed + " songs");
        return indexed;
    }

    private boolean hasAliasBackfillMarker() {
        return (keepDir != null && new File(keepDir, ALIAS_BACKFILL_MARKER).isFile())
            || (backupKeepDir != null && new File(backupKeepDir, ALIAS_BACKFILL_MARKER).isFile());
    }

    private void writeAliasBackfillMarker() {
        byte[] data = "v1\n".getBytes();
        if (writeMarkerFile(keepDir, data, false)) return;
        writeMarkerFile(backupKeepDir, data, true);
    }

    private static boolean writeMarkerFile(File folder, byte[] data, boolean worldOpen) {
        if (!ensureDir(folder, worldOpen)) return false;
        File target = new File(folder, ALIAS_BACKFILL_MARKER);
        try {
            FileOutputStream out = new FileOutputStream(target);
            try { out.write(data); } finally { out.close(); }
            if (worldOpen) {
                target.setReadable(true, false);
                target.setWritable(true, false);
            }
            return true;
        } catch (IOException | RuntimeException ignored) {
            return false;
        }
    }

    /**
     * USB 의 K8Home/lyrics 를 영속 폴더로 들여온다. 이미 가사가 있는 곡은 그대로 두고 "없음"·없는 곡만 채운다.
     * 제목 색인(t*.json)은 기존 차 내 색인과 병합한다. 들여온 곡 수(색인 제외)를 돌려준다.
     */
    int importFrom(File usbDir) {
        String[] names = usbDir.list();
        if (names == null) return -1;
        int added = 0;
        for (String n : names) {
            if (!n.matches("t?[0-9a-f]{1,8}\\.json")) continue;
            String text;
            try {
                text = new String(readAll(new FileInputStream(new File(usbDir, n))), "UTF-8");
            } catch (IOException failure) {
                continue;
            }
            int cut = text.indexOf('\u0000');
            if (cut <= 0) continue;
            String key = text.substring(0, cut), json = text.substring(cut + 1);
            if (!(Integer.toHexString(key.hashCode()) + ".json").equals(n.startsWith("t") ? n.substring(1) : n)) continue;
            synchronized (CACHE_IO_LOCK) {
                if (n.startsWith("t")) {
                    try {
                        mergeAndWriteAliasLocked(n, key, new JSONArray(json));
                    } catch (JSONException ignored) { }
                    continue;
                }
                CachedHit have = readAny(n, key);
                if (have != null && !NONE.equals(have.json)) continue;
                boolean ok = (keepDir != null && writeAtomic(keepDir, n, key, json, false))
                    || (backupKeepDir != null && writeAtomic(backupKeepDir, n, key, json, true));
                if (!ok) continue;
            }
            added++;
        }
        synchronized (CACHE_IO_LOCK) {
            if (keepDir != null) prune(keepDir, KEEP_MAX_FILES);
            if (backupKeepDir != null) prune(backupKeepDir, KEEP_MAX_FILES);
        }
        return added;
    }

    /** 오래 남는 폴더(1차·2차 영속 경로)에 저장된 가사 수("없음" 표시 포함). */
    int storedCount() {
        synchronized (CACHE_IO_LOCK) {
            java.util.HashSet<String> unique = new java.util.HashSet<String>();
            if (keepDir != null) collectJsonNames(keepDir, unique);
            if (backupKeepDir != null) collectJsonNames(backupKeepDir, unique);
            return unique.size();
        }
    }

    /** 진단 로그(K8Diag)용 가사 저장소·색인 요약. */
    String diagnostics() {
        synchronized (CACHE_IO_LOCK) {
            int[] keepStats = folderStats(keepDir);
            int[] bakStats = folderStats(backupKeepDir);
            return "keep(ok=" + (keepDir != null && keepDir.isDirectory() && keepDir.canWrite())
                + ",songs=" + keepStats[0] + ",alias=" + keepStats[1] + ")"
                + " bak(ok=" + (backupKeepDir != null && backupKeepDir.isDirectory() && backupKeepDir.canWrite())
                + ",songs=" + bakStats[0] + ",alias=" + bakStats[1] + ")"
                + " last=" + lastDiagEvent;
        }
    }

    private static int[] folderStats(File folder) {
        int songs = 0, alias = 0;
        String[] names = folder == null ? null : folder.list();
        if (names != null) {
            for (String n : names) {
                if (!n.endsWith(".json")) continue;
                if (n.startsWith("t")) alias++; else songs++;
            }
        }
        return new int[] { songs, alias };
    }

    private static void collectJsonNames(File folder, java.util.Set<String> out) {
        String[] names = folder == null ? null : folder.list();
        if (names == null) return;
        for (String n : names) {
            if (n.endsWith(".json") && !n.startsWith("t")) out.add(n);   // t*.json = 제목 색인(곡 수 아님)
        }
    }

    static boolean wifiOn(Context context) { return isWifiConnected(context); }

    /** 오래 남는 가사 폴더가 너무 커지지 않게: maxFiles 를 넘으면 일반 곡 캐시만 오래된 것부터 지운다(t*.json 색인은 보호). */
    void prune(File folder, int maxFiles) {
        File[] all = folder == null ? null : folder.listFiles();
        if (all == null) return;
        List<File> songFiles = new ArrayList<File>();
        for (File f : all) {
            String n = f.getName();
            if (n.endsWith(".json") && !n.startsWith("t")) songFiles.add(f);
        }
        if (songFiles.size() <= maxFiles) return;
        File[] files = songFiles.toArray(new File[songFiles.size()]);
        final java.util.HashMap<File, Long> mtime = new java.util.HashMap<File, Long>();   // 정렬 중 stat 반복을 막는다
        for (File f : files) mtime.put(f, f.lastModified());
        Arrays.sort(files, new java.util.Comparator<File>() {
            @Override public int compare(File a, File b) { return Long.compare(mtime.get(a), mtime.get(b)); }
        });
        int remove = files.length - maxFiles + Math.max(1, maxFiles / 10);
        for (int i = 0; i < remove && i < files.length; i++) files[i].delete();
        Log.i(TAG, "lyrics keep pruned " + remove + " in " + folder);
    }

    /** Android 4.4 TLS 1.2 소켓 팩토리. */
    static SSLSocketFactory tls12Factory() {
        return Tls12.INSTANCE;
    }

    /** Android 4.4 supports TLS 1.2 but leaves it off; lrclib.net refuses TLS 1.0. */
    private static final class Tls12 extends SSLSocketFactory {
        static final Tls12 INSTANCE = new Tls12();
        private final SSLSocketFactory base;

        private Tls12() {
            SSLSocketFactory factory;
            try {
                SSLContext context = SSLContext.getInstance("TLS");
                context.init(null, null, null);
                factory = context.getSocketFactory();
            } catch (Exception failure) {
                factory = HttpsURLConnection.getDefaultSSLSocketFactory();
            }
            base = factory;
        }

        private static Socket on(Socket socket) {
            if (socket instanceof SSLSocket) {
                SSLSocket ssl = (SSLSocket) socket;
                List<String> want = new ArrayList<>();
                List<String> supported = Arrays.asList(ssl.getSupportedProtocols());
                for (String p : new String[] {"TLSv1.2", "TLSv1.1", "TLSv1"}) if (supported.contains(p)) want.add(p);
                ssl.setEnabledProtocols(want.toArray(new String[want.size()]));
            }
            return socket;
        }

        @Override public String[] getDefaultCipherSuites() { return base.getDefaultCipherSuites(); }
        @Override public String[] getSupportedCipherSuites() { return base.getSupportedCipherSuites(); }
        @Override public Socket createSocket(Socket s, String host, int port, boolean autoClose) throws IOException {
            return on(base.createSocket(s, host, port, autoClose));
        }
        @Override public Socket createSocket(String host, int port) throws IOException { return on(base.createSocket(host, port)); }
        @Override public Socket createSocket(String host, int port, InetAddress local, int localPort) throws IOException {
            return on(base.createSocket(host, port, local, localPort));
        }
        @Override public Socket createSocket(InetAddress host, int port) throws IOException { return on(base.createSocket(host, port)); }
        @Override public Socket createSocket(InetAddress host, int port, InetAddress local, int localPort) throws IOException {
            return on(base.createSocket(host, port, local, localPort));
        }
    }
}
