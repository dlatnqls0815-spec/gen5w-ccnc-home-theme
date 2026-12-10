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
final class StockLyrics {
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
    private static final Object CACHE_IO_LOCK = new Object();
    private static final java.util.Set<String> IN_FLIGHT_KEYS = new java.util.HashSet<String>();
    private static int writesSincePrune;
    private final Context app;
    private Runnable pending;
    private boolean scheduled;
    private static final ExecutorService worker = Executors.newSingleThreadExecutor();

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
        app = context.getApplicationContext();
        dir = new File(context.getCacheDir(), "lyrics3");   // test60: NetEase·앨범 추가 전 저장분은 다시 찾는다
        keepDir = new File(android.os.Environment.getExternalStorageDirectory(), "K8Home/lyrics");
        backupKeepDir = new File("/data/nemesis/logs/k8home.keys/lyrics");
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

    /** Fetches on a background thread; {@code callback} runs there too (caller moves it to the UI thread). */
    synchronized void request(final String key, final String title, final String artist, final int seconds,
            final Visibility visibility, final Callback rawCallback) {
        if (!ThemePrefs.lyrics(app) || !visibility.active()) return;
        final Callback callback = new Callback() {   // 1.0.9: 어느 화면이든 곡별 손 맞춤 값을 같이 받는다
            @Override public void done(String doneKey, String json) { rawCallback.done(doneKey, withOffset(app, doneKey, json)); }
        };
        pending = new Runnable() {
            @Override public void run() {
                if (!ThemePrefs.lyrics(app) || !visibility.active()) return;
                String name = Integer.toHexString(key.hashCode()) + ".json";
                CachedHit hit = readAny(name, key);
                String json = hit == null ? null : hit.json;
                if (json == null || NONE.equals(json)) {   // USB 로 넣은 가사: 제목·가수 표기가 달라도 제목 색인으로
                    String alias = aliasLookup(title, artist, seconds);
                    if (alias != null) {
                        writePersistent(name, key, alias);
                        json = alias;
                    }
                }
                // 못 찾은 곡은 7일 지나면 Wi-Fi 가 있을 때 다시 찾는다(없으면 그대로 "없음")
                if (NONE.equals(json) && System.currentTimeMillis() - hit.lastModified > NONE_RETRY_MS && isWifiConnected(app)) json = null;
                // 1.0.9: 저장된 가사가 다른 길이(다른 버전·라이브)로 맞춘 것이면 곡 길이로 다시 찾는다(못 찾으면 있던 것을 그대로 씀)
                String otherVersion = null;
                if (json != null && !NONE.equals(json) && seconds > 0 && lengthMismatch(json, seconds) && isWifiConnected(app)) {
                    Log.i(TAG, "cached lyrics are for another length: refetch with " + seconds + "s");
                    otherVersion = json;
                    json = null;
                }
                if (json == null) {
                    if (!ThemePrefs.lyrics(app) || !visibility.active()) return;
                    if (!isWifiConnected(app)) {   // 차량 내장 LTE/모뎀 등 비-Wi-Fi 경로에서는 가사 외부 요청을 보내지 않는다
                        Log.i(TAG, "lyrics skipped: wifi not connected");
                        callback.done(key, NONE);
                        return;
                    }
                    synchronized (IN_FLIGHT_KEYS) {
                        while (IN_FLIGHT_KEYS.contains(key)) {
                            try { IN_FLIGHT_KEYS.wait(500); } catch (InterruptedException ignored) { break; }
                            if (!ThemePrefs.lyrics(app) || !visibility.active()) return;
                        }
                        CachedHit afterWait = readAny(name, key);
                        if (afterWait != null && otherVersion == null && !(NONE.equals(afterWait.json)
                                && System.currentTimeMillis() - afterWait.lastModified > NONE_RETRY_MS)) {
                            callback.done(key, afterWait.json);
                            return;
                        }
                        IN_FLIGHT_KEYS.add(key);
                    }
                    try {
                        json = fetch(title, artist, seconds, new Visibility() {
                            @Override public boolean active() {
                                return ThemePrefs.lyrics(app) && visibility.active() && isWifiConnected(app);
                            }
                        });
                        if (otherVersion != null && (json == null || NONE.equals(json))) json = otherVersion;
                        else if (json != null) writePersistent(name, key, json);
                    } finally {
                        synchronized (IN_FLIGHT_KEYS) {
                            IN_FLIGHT_KEYS.remove(key);
                            IN_FLIGHT_KEYS.notifyAll();
                        }
                    }
                    if (!ThemePrefs.lyrics(app) || !visibility.active()) return;
                    if (json == null) {   // 네트워크 실패: 저장하지 않아 다음에 다시 시도
                        callback.done(key, NONE);
                        return;
                    }
                }
                callback.done(key, json);
            }
        };
        schedule();
    }

    private synchronized void schedule() {
        if (scheduled || pending == null) return;
        scheduled = true;
        worker.execute(new Runnable() {
            @Override public void run() {
                final Runnable request;
                synchronized (StockLyrics.this) {
                    request = pending;
                    pending = null;
                }
                try {
                    request.run();
                } finally {
                    synchronized (StockLyrics.this) {
                        scheduled = false;
                        schedule();
                    }
                }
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
    private static boolean isWifiConnected(Context context) {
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
            if (!visibility.active()) return null;
            if (hit == null || !hasLyrics(hit)) {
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
        JSONArray songs = body == null ? null : new JSONObject(body).optJSONObject("result") == null ? null
            : new JSONObject(body).getJSONObject("result").optJSONArray("songs");
        long id = -1, durMs = 0;
        String album = "";
        for (int i = 0; songs != null && i < songs.length() && id < 0; i++) {
            JSONObject o = songs.getJSONObject(i);
            if (!same(o.optString("name"), title)) continue;
            JSONArray artists = o.optJSONArray("artists");
            boolean artistOk = artists != null && artists.length() > 0 && same(artists.getJSONObject(0).optString("name"), artist);
            if (seconds > 0 ? Math.abs(o.optLong("duration") / 1000.0 - seconds) <= 3 : artistOk) {
                id = o.optLong("id");
                durMs = o.optLong("duration");
                JSONObject al = o.optJSONObject("album");
                album = al == null ? "" : al.optString("name", "");
            }
        }
        if (id < 0) {
            Log.i(TAG, "netease none");
            return NONE;
        }
        if (!visibility.active()) return null;
        String lyric = get(NETEASE + "song/lyric?lv=1&id=" + id);
        JSONObject lrc = lyric == null ? null : new JSONObject(lyric).optJSONObject("lrc");
        String text = lrc == null ? "" : CREDIT.matcher(lrc.optString("lyric", "")).replaceAll("").trim();
        if (text.isEmpty()) return NONE;
        boolean synced = text.matches("(?s)\\s*\\[\\d+:\\d+.*");
        Log.i(TAG, "netease " + (synced ? "synced" : "plain"));
        JSONObject out = new JSONObject().put("synced", synced ? text : "").put("plain", synced ? "" : text).put("album", album);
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

    private static final class CachedHit {
        final String json;
        final long lastModified;

        CachedHit(String json, long lastModified) {
            this.json = json;
            this.lastModified = lastModified;
        }
    }

    /** 1차(/sdcard) → 2차(/data/nemesis) → 구 내부 캐시 순으로 찾고, 내부 캐시분은 영속 폴더로 옮긴다. */
    private CachedHit readAny(String name, String key) {
        synchronized (CACHE_IO_LOCK) {
            File primary = new File(keepDir, name);
            String json = read(primary, key);
            if (json != null) return new CachedHit(json, primary.lastModified());
            File secondary = new File(backupKeepDir, name);
            json = read(secondary, key);
            if (json != null) return new CachedHit(json, secondary.lastModified());
            File legacy = new File(dir, name);
            json = read(legacy, key);
            if (json != null) {
                writePersistentLocked(name, key, json);
                return new CachedHit(json, legacy.lastModified());
            }
            return null;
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

    private void writePersistent(String name, String key, String json) {
        synchronized (CACHE_IO_LOCK) {
            writePersistentLocked(name, key, json);
        }
    }

    private void writePersistentLocked(String name, String key, String json) {
        if (writeAtomic(keepDir, name, key, json, false)) {
            maybePruneLocked(keepDir);
            return;
        }
        if (writeAtomic(backupKeepDir, name, key, json, true)) {
            maybePruneLocked(backupKeepDir);
            return;
        }
        Log.w(TAG, "lyrics persistent storage unavailable; falling back to app cache");
        writeAtomic(dir, name, key, json, false);
    }

    private void maybePruneLocked(File folder) {
        if (++writesSincePrune >= 50) {
            writesSincePrune = 0;
            prune(folder);
        }
    }

    /** PRE_SKIPPED: 하루 안에 받다가 실패한 곡이라 이번엔 건너뜀(실패 기록은 LyricsPrefetch 화면 '나중에 다시 받을 곡'). */
    static final int PRE_CACHED = 0, PRE_SAVED = 1, PRE_NONE = 2, PRE_FAILED = 3, PRE_NO_WIFI = 4, PRE_SKIPPED = 5;

    /**
     * 가사 미리 받기(LyricsPrefetch)용: request() 와 같은 저장 규칙으로 한 곡을 부르는 스레드에서 바로 처리한다.
     * key 는 화면과 같은 "제목
가수". 이미 있으면 PRE_CACHED, Wi-Fi 가 아니면 PRE_NO_WIFI(받지 않음).
     */
    int prefetchSync(String key, String title, String artist, int seconds, final Visibility visibility) {
        String name = Integer.toHexString(key.hashCode()) + ".json";
        CachedHit hit = readAny(name, key);
        String json = hit == null ? null : hit.json;
        if (json == null || NONE.equals(json)) {
            String alias = aliasLookup(title, artist, seconds);
            if (alias != null) {
                writePersistent(name, key, alias);
                return PRE_CACHED;
            }
        }
        boolean staleNone = NONE.equals(json) && System.currentTimeMillis() - hit.lastModified > NONE_RETRY_MS;
        if (json != null && !staleNone) return PRE_CACHED;
        SharedPreferences fails = app.getSharedPreferences(FAIL_PREFS, Context.MODE_PRIVATE);
        long failedAt = fails.getLong(name, 0L);
        long now = System.currentTimeMillis();
        if (failedAt > 0 && now - failedAt >= 0 && now - failedAt < FAIL_RETRY_MS) return PRE_SKIPPED;
        if (!isWifiConnected(app)) return PRE_NO_WIFI;
        synchronized (IN_FLIGHT_KEYS) {
            if (!IN_FLIGHT_KEYS.add(key)) return PRE_CACHED;
        }
        String got;
        try {
            got = fetch(title, artist, seconds, new Visibility() {
                @Override public boolean active() { return visibility.active() && isWifiConnected(app); }
            });
            if (got != null) writePersistent(name, key, got);
        } finally {
            synchronized (IN_FLIGHT_KEYS) {
                IN_FLIGHT_KEYS.remove(key);
                IN_FLIGHT_KEYS.notifyAll();
            }
        }
        if (got == null) {
            // 멈춤·Wi-Fi 끊김으로 못 받은 것은 실패로 적지 않는다(다음에 바로 다시 받게).
            if (visibility.active() && isWifiConnected(app)) noteFailure(fails, name, now);
            return PRE_FAILED;
        }
        if (failedAt > 0) fails.edit().remove(name).apply();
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

    private static java.util.Set<String> artistVariants(String artist) {
        java.util.Set<String> out = new java.util.HashSet<String>();
        for (String part : (artist == null ? "" : artist).split("(?i)\\s*(?:,|&|/|·|\\sx\\s|\\sand\\s|\\s?feat\\.?\\s|\\s?ft\\.?\\s)\\s*")) {
            if (!part.trim().isEmpty()) out.addAll(variants(part.trim()));
        }
        return out;
    }

    /**
     * 정확한 키가 없을 때 USB 제목 색인(t*.json)에서 찾는다: 제목 별칭이 같고, 가수 별칭이 겹치거나 곡 길이가 2초 안.
     * 둘 다 안 맞으면(같은 제목 다른 곡일 수 있음) 쓰지 않는다.
     */
    private String aliasLookup(String title, String artist, int seconds) {
        java.util.Set<String> artists = artistVariants(artist);
        for (String nt : variants(title)) {
            if (nt.length() < 2) continue;
            String key = '\u0001' + nt;
            String name = "t" + Integer.toHexString(key.hashCode()) + ".json";
            String body;
            synchronized (CACHE_IO_LOCK) {
                body = read(new File(keepDir, name), key);
                if (body == null) body = read(new File(backupKeepDir, name), key);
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

    /**
     * USB 의 K8Home/lyrics 를 영속 폴더로 들여온다. 이미 가사가 있는 곡은 그대로 두고 "없음"·없는 곡만 채운다.
     * 제목 색인(t*.json)은 USB 쪽으로 바꾼다. 들여온 곡 수(색인 제외)를 돌려준다.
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
                if (!n.startsWith("t")) {
                    CachedHit have = readAny(n, key);
                    if (have != null && !NONE.equals(have.json)) continue;
                }
                if (!writeAtomic(keepDir, n, key, json, false) && !writeAtomic(backupKeepDir, n, key, json, true)) continue;
            }
            if (!n.startsWith("t")) added++;
        }
        synchronized (CACHE_IO_LOCK) {
            prune(keepDir);
        }
        return added;
    }

    /** 오래 남는 폴더(1차·2차 영속 경로)에 저장된 가사 수("없음" 표시 포함). */
    int storedCount() {
        synchronized (CACHE_IO_LOCK) {
            java.util.HashSet<String> unique = new java.util.HashSet<String>();
            collectJsonNames(keepDir, unique);
            collectJsonNames(backupKeepDir, unique);
            return unique.size();
        }
    }

    private static void collectJsonNames(File folder, java.util.Set<String> out) {
        String[] names = folder.list();
        if (names == null) return;
        for (String n : names) {
            if (n.endsWith(".json") && !n.startsWith("t")) out.add(n);   // t*.json = USB 제목 색인(곡 수 아님)
        }
    }

    static boolean wifiOn(Context context) { return isWifiConnected(context); }

    /** 오래 남는 가사 폴더가 너무 커지지 않게: KEEP_MAX_FILES 를 넘으면 오래된 것부터 지운다. */
    private void prune(File folder) {
        File[] files = folder.listFiles();
        if (files == null || files.length <= KEEP_MAX_FILES) return;
        final java.util.HashMap<File, Long> mtime = new java.util.HashMap<File, Long>();   // 정렬 중 stat 반복을 막는다
        for (File f : files) mtime.put(f, f.lastModified());
        Arrays.sort(files, new java.util.Comparator<File>() {
            @Override public int compare(File a, File b) { return Long.compare(mtime.get(a), mtime.get(b)); }
        });
        int remove = files.length - KEEP_MAX_FILES + KEEP_MAX_FILES / 10;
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
