"""차량·에뮬레이터 없이 StockLyrics·LyricsPrefetch의 오프라인 캐시·디바운스·별칭 색인·워커 분리를 검증한다."""
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile

ROOT = Path(__file__).resolve().parents[1]
STOCK_LYRICS = ROOT / "src/io/github/k8home/StockLyrics.java"
LYRICS_PREFETCH = ROOT / "src/io/github/k8home/LyricsPrefetch.java"

STUBS = {
    "android/util/Log.java": r"""
package android.util;
public class Log {
    public static int i(String tag, String msg) { return 0; }
    public static int w(String tag, String msg) { return 0; }
    public static int w(String tag, String msg, Throwable t) { return 0; }
}
""",
    "android/os/Environment.java": r"""
package android.os;
import java.io.File;
public class Environment {
    public static File getExternalStorageDirectory() { return new File(System.getProperty("java.io.tmpdir")); }
}
""",
    "android/os/SystemClock.java": r"""
package android.os;
public class SystemClock {
    public static long elapsedRealtime() { return System.nanoTime() / 1000000L; }
}
""",
    "android/os/Looper.java": r"""
package android.os;
public class Looper {
    public static Looper getMainLooper() { return new Looper(); }
}
""",
    "android/os/Handler.java": r"""
package android.os;
public class Handler {
    public Handler(Looper l) {}
    public void removeCallbacks(Runnable r) {}
    public boolean postDelayed(Runnable r, long delay) { return true; }
}
""",
    "android/net/NetworkInfo.java": r"""
package android.net;
public class NetworkInfo {
    public boolean isConnected() { return false; }
    public int getType() { return -1; }
}
""",
    "android/net/ConnectivityManager.java": r"""
package android.net;
public class ConnectivityManager {
    public static final int TYPE_WIFI = 1;
    public NetworkInfo getActiveNetworkInfo() { return null; }
}
""",
    "android/content/SharedPreferences.java": r"""
package android.content;
import java.util.*;
public interface SharedPreferences {
    int getInt(String key, int defValue);
    long getLong(String key, long defValue);
    String getString(String key, String defValue);
    Map<String, ?> getAll();
    Editor edit();
    interface Editor {
        Editor putInt(String key, int value);
        Editor putLong(String key, long value);
        Editor putString(String key, String value);
        Editor remove(String key);
        Editor clear();
        void apply();
    }
}
""",
    "android/content/Context.java": r"""
package android.content;
import java.io.File;
public class Context {
    public static final int MODE_PRIVATE = 0;
    public static final String CONNECTIVITY_SERVICE = "connectivity";
    public Context getApplicationContext() { return this; }
    public File getCacheDir() { return new File(System.getProperty("java.io.tmpdir")); }
    public SharedPreferences getSharedPreferences(String name, int mode) { return null; }
    public Object getSystemService(String name) { return null; }
}
""",
    "io/github/k8home/ThemePrefs.java": r"""
package io.github.k8home;
import android.content.Context;
final class ThemePrefs {
    static boolean lyrics(Context c) { return true; }
}
""",
    "io/github/k8home/StockPlaylist.java": r"""
package io.github.k8home;
import android.content.Context;
final class StockPlaylist {
    interface Callback { void onPlaylist(String src, String json); }
    StockPlaylist(Context c) {}
    void requestUsbCategory(String cat, String a, String b, boolean force, Callback cb) {}
    void request(String src, int userType, String q, boolean force, Callback cb) {}
}
""",
    "org/json/JSONException.java": r"""
package org.json;
public class JSONException extends Exception {
    public JSONException(String s) { super(s); }
}
""",
    "org/json/JSONTokener.java": r"""
package org.json;
class JSONTokener {
    private final String s;
    private int pos;
    JSONTokener(String s) { this.s = s == null ? "" : s; }
    Object nextValue() throws JSONException {
        skipWs();
        if (pos >= s.length()) throw new JSONException("EOF");
        char c = s.charAt(pos);
        if (c == '{') return readObject();
        if (c == '[') return readArray();
        if (c == '"') return readString();
        return readLiteral();
    }
    private void skipWs() {
        while (pos < s.length() && Character.isWhitespace(s.charAt(pos))) pos++;
    }
    private JSONObject readObject() throws JSONException {
        JSONObject o = new JSONObject();
        pos++; // '{'
        skipWs();
        if (pos < s.length() && s.charAt(pos) == '}') { pos++; return o; }
        while (true) {
            skipWs();
            if (pos >= s.length() || s.charAt(pos) != '"') throw new JSONException("Expected key at " + pos);
            String k = readString();
            skipWs();
            if (pos >= s.length() || s.charAt(pos) != ':') throw new JSONException("Expected ':' at " + pos);
            pos++;
            Object v = nextValue();
            o.put(k, v);
            skipWs();
            if (pos >= s.length()) throw new JSONException("Unterminated object");
            char c = s.charAt(pos++);
            if (c == '}') return o;
            if (c != ',') throw new JSONException("Expected ',' or '}' at " + pos);
        }
    }
    private JSONArray readArray() throws JSONException {
        JSONArray a = new JSONArray();
        pos++; // '['
        skipWs();
        if (pos < s.length() && s.charAt(pos) == ']') { pos++; return a; }
        while (true) {
            a.put(nextValue());
            skipWs();
            if (pos >= s.length()) throw new JSONException("Unterminated array");
            char c = s.charAt(pos++);
            if (c == ']') return a;
            if (c != ',') throw new JSONException("Expected ',' or ']' at " + pos);
        }
    }
    private String readString() throws JSONException {
        pos++; // '"'
        StringBuilder sb = new StringBuilder();
        while (pos < s.length()) {
            char c = s.charAt(pos++);
            if (c == '"') return sb.toString();
            if (c == '\\') {
                if (pos >= s.length()) throw new JSONException("Bad escape");
                char e = s.charAt(pos++);
                switch (e) {
                    case '"': case '\\': case '/': sb.append(e); break;
                    case 'b': sb.append('\b'); break;
                    case 'f': sb.append('\f'); break;
                    case 'n': sb.append('\n'); break;
                    case 'r': sb.append('\r'); break;
                    case 't': sb.append('\t'); break;
                    case 'u':
                        sb.append((char) Integer.parseInt(s.substring(pos, pos + 4), 16));
                        pos += 4;
                        break;
                    default: throw new JSONException("Unknown escape \\" + e);
                }
            } else {
                sb.append(c);
            }
        }
        throw new JSONException("Unterminated string");
    }
    private Object readLiteral() throws JSONException {
        int start = pos;
        while (pos < s.length() && ",]} \t\r\n".indexOf(s.charAt(pos)) < 0) pos++;
        String tok = s.substring(start, pos);
        if (tok.isEmpty()) throw new JSONException("Empty literal at " + start);
        if ("true".equals(tok)) return Boolean.TRUE;
        if ("false".equals(tok)) return Boolean.FALSE;
        if ("null".equals(tok)) return JSONObject.NULL;
        try {
            if (tok.indexOf('.') >= 0 || tok.indexOf('e') >= 0 || tok.indexOf('E') >= 0) return Double.valueOf(tok);
            long lv = Long.parseLong(tok);
            if (lv >= Integer.MIN_VALUE && lv <= Integer.MAX_VALUE) return Integer.valueOf((int) lv);
            return Long.valueOf(lv);
        } catch (NumberFormatException bad) {
            throw new JSONException("Invalid literal: " + tok);
        }
    }
    static String quote(String s) {
        StringBuilder sb = new StringBuilder("\"");
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"': sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\b': sb.append("\\b"); break;
                case '\f': sb.append("\\f"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                default:
                    if (c < 0x20) sb.append(String.format("\\u%04x", (int) c));
                    else sb.append(c);
            }
        }
        return sb.append('"').toString();
    }
    static String stringify(Object v) {
        if (v == null || v == JSONObject.NULL) return "null";
        if (v instanceof String) return quote((String) v);
        if (v instanceof Boolean || v instanceof Number) return v.toString();
        return v.toString();
    }
}
""",
    "org/json/JSONArray.java": r"""
package org.json;
import java.util.*;
public class JSONArray {
    private final List<Object> list = new ArrayList<Object>();
    public JSONArray() {}
    public JSONArray(String json) throws JSONException {
        Object v = new JSONTokener(json).nextValue();
        if (!(v instanceof JSONArray)) throw new JSONException("Not a JSONArray");
        list.addAll(((JSONArray) v).list);
    }
    public int length() { return list.size(); }
    public JSONArray put(Object v) { list.add(v); return this; }
    public JSONObject getJSONObject(int i) throws JSONException {
        Object v = list.get(i);
        if (v instanceof JSONObject) return (JSONObject) v;
        throw new JSONException("Not object at " + i);
    }
    public JSONObject optJSONObject(int i) {
        if (i < 0 || i >= list.size()) return null;
        Object v = list.get(i);
        return v instanceof JSONObject ? (JSONObject) v : null;
    }
    public String optString(int i) { return optString(i, ""); }
    public String optString(int i, String fb) {
        if (i < 0 || i >= list.size()) return fb;
        Object v = list.get(i);
        return (v == null || v == JSONObject.NULL) ? fb : String.valueOf(v);
    }
    @Override public String toString() {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(JSONTokener.stringify(list.get(i)));
        }
        return sb.append(']').toString();
    }
}
""",
    "org/json/JSONObject.java": r"""
package org.json;
import java.util.*;
public class JSONObject {
    public static final Object NULL = new Object() { @Override public String toString() { return "null"; } };
    private final Map<String, Object> map = new LinkedHashMap<String, Object>();
    public JSONObject() {}
    public JSONObject(String json) throws JSONException {
        Object v = new JSONTokener(json).nextValue();
        if (!(v instanceof JSONObject)) throw new JSONException("Not a JSONObject");
        map.putAll(((JSONObject) v).map);
    }
    public boolean has(String k) { return map.containsKey(k); }
    public Object remove(String k) { return map.remove(k); }
    public JSONObject put(String k, Object v) throws JSONException {
        if (v == null) map.remove(k); else map.put(k, v);
        return this;
    }
    public JSONObject put(String k, int v) throws JSONException { map.put(k, Integer.valueOf(v)); return this; }
    public JSONObject put(String k, long v) throws JSONException { map.put(k, Long.valueOf(v)); return this; }
    public JSONObject put(String k, boolean v) throws JSONException { map.put(k, Boolean.valueOf(v)); return this; }
    public JSONObject getJSONObject(String k) throws JSONException {
        Object v = map.get(k);
        if (v instanceof JSONObject) return (JSONObject) v;
        throw new JSONException("Missing object " + k);
    }
    public JSONObject optJSONObject(String k) {
        Object v = map.get(k);
        return v instanceof JSONObject ? (JSONObject) v : null;
    }
    public JSONArray optJSONArray(String k) {
        Object v = map.get(k);
        return v instanceof JSONArray ? (JSONArray) v : null;
    }
    public String optString(String k) { return optString(k, ""); }
    public String optString(String k, String fb) {
        Object v = map.get(k);
        return (v == null || v == NULL) ? fb : String.valueOf(v);
    }
    public int optInt(String k) { return optInt(k, 0); }
    public int optInt(String k, int fb) {
        Object v = map.get(k);
        if (v instanceof Number) return ((Number) v).intValue();
        if (v instanceof String) { try { return Integer.parseInt((String) v); } catch (Exception ignored) {} }
        return fb;
    }
    public long optLong(String k) { return optLong(k, 0L); }
    public long optLong(String k, long fb) {
        Object v = map.get(k);
        if (v instanceof Number) return ((Number) v).longValue();
        if (v instanceof String) { try { return Long.parseLong((String) v); } catch (Exception ignored) {} }
        return fb;
    }
    public double optDouble(String k, double fb) {
        Object v = map.get(k);
        if (v instanceof Number) return ((Number) v).doubleValue();
        if (v instanceof String) { try { return Double.parseDouble((String) v); } catch (Exception ignored) {} }
        return fb;
    }
    public boolean optBoolean(String k, boolean fb) {
        Object v = map.get(k);
        if (v instanceof Boolean) return ((Boolean) v).booleanValue();
        return fb;
    }
    @Override public String toString() {
        StringBuilder sb = new StringBuilder("{");
        boolean first = true;
        for (Map.Entry<String, Object> e : map.entrySet()) {
            if (!first) sb.append(',');
            first = false;
            sb.append(JSONTokener.quote(e.getKey())).append(':').append(JSONTokener.stringify(e.getValue()));
        }
        return sb.append('}').toString();
    }
}
""",
}

PROBE = r"""
package io.github.k8home;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

public class LyricsCacheProbe {
    private static void check(boolean cond, String msg) {
        if (!cond) throw new AssertionError(msg);
    }

    private static String sampleLyrics(String line, String album, int dur) {
        return "{\"synced\":\"[00:10.00] " + line + "\",\"plain\":\"\",\"album\":\"" + album + "\",\"dur\":" + dur + "}";
    }

    private static void writeRawCache(File dir, String key, String json) throws Exception {
        dir.mkdirs();
        String name = Integer.toHexString(key.hashCode()) + ".json";
        File f = new File(dir, name);
        FileOutputStream out = new FileOutputStream(f);
        try {
            out.write((key + '\u0000' + json).getBytes("UTF-8"));
        } finally {
            out.close();
        }
    }

    private static void testNoteDebounce() {
        LyricsPrefetch.NoteDebounce db = new LyricsPrefetch.NoteDebounce();
        // 1) 새 곡 도착 -> 타이머 예약(true)
        check(db.offer("404 (New Era)", "키키", 179), "first offer must schedule");
        // 2) 1초 안의 반복 위치 방송 -> 타이머 리셋 금지(false)!
        for (int i = 0; i < 10; i++) {
            check(!db.offer("404 (New Era)", "키키", 179), "position tick must NOT reset debounce timer");
        }
        LyricsPrefetch.NoteDebounce.Commit c1 = db.takeCommit();
        check(c1 != null && "404 (New Era)".equals(c1.title) && "키키".equals(c1.artist) && c1.seconds == 179,
            "commit must carry track + duration");
        // 3) 이미 기록된 같은 곡의 위치 방송 -> 재예약 안 함
        check(!db.offer("404 (New Era)", "키키", 179), "already committed track must not reschedule");

        // 4) artistFillIn + 늦은 duration 보강
        check(db.offer("How Sweet", "", 0), "title-only should schedule");
        check(db.offer("How Sweet", "뉴진스", 0), "artist fill-in should reschedule");
        check(!db.offer("How Sweet", "뉴진스", 219), "duration update while scheduled should NOT reset timer");
        LyricsPrefetch.NoteDebounce.Commit c2 = db.takeCommit();
        check(c2 != null && "뉴진스".equals(c2.artist) && c2.seconds == 219, "commit must include enriched artist & duration");

        // 5) duration=0 으로 먼저 확정된 뒤 나중에 duration 도착 -> 1회 재기록 허용
        check(db.offer("Replay", "Baby DONT Cry", 0), "track with unknown dur should schedule");
        LyricsPrefetch.NoteDebounce.Commit c3 = db.takeCommit();
        check(c3 != null && c3.seconds == 0, "first commit with 0s");
        check(db.offer("Replay", "Baby DONT Cry", 198), "late duration arrival must schedule update");
        LyricsPrefetch.NoteDebounce.Commit c3b = db.takeCommit();
        check(c3b != null && c3b.seconds == 198, "second commit with 198s");
        check(!db.offer("Replay", "Baby DONT Cry", 198), "duplicate after duration update must not reschedule");

        // 6) 다른 곡 들렀다가 다시 같은 곡 재생 -> 다시 기록
        check(db.offer("404 (New Era)", "키키", 179), "replaying earlier song after another song must schedule");
        check(db.takeCommit() != null, "replayed song commits");
    }

    private static void testAliasAutoIndexAndOfflineLookup() throws Exception {
        File root = Files.createTempDirectory("k8lyr-alias").toFile();
        File keep = new File(root, "keep"), bak = new File(root, "bak"), legacy = new File(root, "legacy");
        StockLyrics sl = new StockLyrics(null, legacy, keep, bak);

        // 멜론 표기 저장 -> BT 표기 오프라인 조회
        String withKey = "With\nRESCENE (리센느)";
        String withJson = sampleLyrics("With you", "SCENEDROME", 195);
        sl.writePersistent(Integer.toHexString(withKey.hashCode()) + ".json", withKey, withJson, "With", "RESCENE (리센느)", 195);
        String hitBt = sl.aliasLookup("With", "리센느", 195);
        check(hitBt != null && hitBt.contains("With you"), "Melon->BT alias lookup failed: " + hitBt);

        // & 포함 듀엣 가수(artistVariants 원문+분리 모두 일치)
        String smileKey = "Die With A Smile\nLady Gaga & Bruno Mars";
        String smileJson = sampleLyrics("If the world was ending", "Single", 251);
        sl.writePersistent(Integer.toHexString(smileKey.hashCode()) + ".json", smileKey, smileJson, "Die With A Smile", "Lady Gaga & Bruno Mars", 251);
        check(sl.aliasLookup("Die With A Smile", "Lady Gaga", 0) != null, "split artist lookup failed");
        check(sl.aliasLookup("Die With A Smile", "Lady Gaga & Bruno Mars", 0) != null, "whole artist lookup failed");

        // 가수 괄호 표기 + 빈 가수 길이(±2s) 매칭
        String unspKey = "Unspecial\n태연 (TAEYEON)";
        String unspJson = sampleLyrics("Unspecial line", "Letter", 201);
        sl.writePersistent(Integer.toHexString(unspKey.hashCode()) + ".json", unspKey, unspJson, "Unspecial", "태연 (TAEYEON)", 201);
        check(sl.aliasLookup("Unspecial", "태연", 0) != null, "Korean artist variant lookup failed");
        check(sl.aliasLookup("Unspecial", "", 200) != null, "empty artist ±2s duration lookup failed");

        // 동명이곡 오매칭 방지 (거리에서: 성시경 279s vs 릴러말즈 209s)
        String stKey = "거리에서\n성시경";
        sl.writePersistent(Integer.toHexString(stKey.hashCode()) + ".json", stKey,
            sampleLyrics("니가 없는 거리에는", "The Ballads", 279), "거리에서", "성시경", 279);
        check(sl.aliasLookup("거리에서", "릴러말즈", 209) == null, "same title different artist+duration must NOT match");
    }

    private static void testBackfillExistingCache() throws Exception {
        File root = Files.createTempDirectory("k8lyr-backfill").toFile();
        File keep = new File(root, "keep"), bak = new File(root, "bak"), legacy = new File(root, "legacy");
        writeRawCache(keep, "밤양갱\n비비 (BIBI)", sampleLyrics("달디달고 달디단 밤양갱", "밤양갱", 147));
        StockLyrics sl = new StockLyrics(null, legacy, keep, bak);
        check(sl.aliasLookup("밤양갱", "비비", 147) == null, "before backfill alias should not exist");
        int n1 = sl.backfillAliasIndexSync();
        check(n1 == 1, "backfill should index 1 song, got " + n1);
        String got = sl.aliasLookup("밤양갱", "비비", 0);
        check(got != null && got.contains("달디달고"), "after backfill alias lookup must hit");
        int n2 = sl.backfillAliasIndexSync();
        check(n2 == 0, "second backfill must be skipped by marker, got " + n2);
    }

    private static void testReadAnyNoneShadowingAndPrune() throws Exception {
        File root = Files.createTempDirectory("k8lyr-shadow").toFile();
        File keep = new File(root, "keep"), bak = new File(root, "bak"), legacy = new File(root, "legacy");
        String key = "How Sweet\n뉴진스";
        String name = Integer.toHexString(key.hashCode()) + ".json";
        writeRawCache(keep, key, "{\"none\":true}");
        writeRawCache(bak, key, sampleLyrics("All I know is now", "How Sweet", 219));
        StockLyrics sl = new StockLyrics(null, legacy, keep, bak);
        StockLyrics.CachedHit hit = sl.readAny(name, key);
        check(hit != null && hit.json.contains("All I know is now"), "backupKeepDir valid lyrics must beat keepDir NONE");
        // keepDir 로 동기화되었는지도 확인
        StockLyrics.CachedHit hit2 = sl.readAny(name, key);
        check(hit2 != null && hit2.json.contains("All I know is now"), "synced hit ok");

        // prune 시 t*.json 보호 검증
        File pdir = new File(root, "prune");
        pdir.mkdirs();
        for (int i = 0; i < 6; i++) {
            File f = new File(pdir, Integer.toHexString(("song" + i).hashCode()) + ".json");
            writeRawCache(pdir, "song" + i + "\na", "{\"synced\":\"x\"}");
            f.setLastModified(100000L + i * 1000L);
        }
        File alias1 = new File(pdir, "t1234abcd.json");
        File alias2 = new File(pdir, "t5678ef01.json");
        new FileOutputStream(alias1).close();
        new FileOutputStream(alias2).close();
        alias1.setLastModified(1L); // 일부러 가장 오래되게
        alias2.setLastModified(2L);
        sl.prune(pdir, 4);
        check(alias1.isFile() && alias2.isFile(), "prune must NEVER delete t*.json alias indexes");
        int remainingSongs = 0;
        for (String n : pdir.list()) if (n.endsWith(".json") && !n.startsWith("t")) remainingSongs++;
        check(remainingSongs <= 4, "song files should be pruned <= 4, got " + remainingSongs);
    }

    private static void testNeteaseErrorCode() throws Exception {
        boolean threwSearch = false;
        try {
            StockLyrics.parseNeteaseSearch("{\"code\":-460,\"msg\":\"Cheating\"}", "How Sweet", "뉴진스", 219, new String[1]);
        } catch (IOException expected) {
            threwSearch = true;
        }
        check(threwSearch, "NetEase search code -460 must throw IOException");

        boolean threwLyric = false;
        try {
            StockLyrics.parseNeteaseLyric("{\"code\":-460,\"msg\":\"Cheating\"}", "", 219000);
        } catch (IOException expected) {
            threwLyric = true;
        }
        check(threwLyric, "NetEase lyric code -460 must throw IOException");

        long[] empty = StockLyrics.parseNeteaseSearch("{\"code\":200,\"result\":{\"songCount\":0}}", "NoSuch", "Nobody", 180, new String[1]);
        check(empty == null, "Normal NetEase code 200 empty result should return null (NONE)");
    }

    private static void testWorkerIsolationAndInFlightRace() throws Exception {
        File root = Files.createTempDirectory("k8lyr-workers").toFile();
        File keep = new File(root, "keep"), bak = new File(root, "bak"), legacy = new File(root, "legacy");

        // Part A: dead Wi-Fi netWorker 블로킹 중에도 캐시된 곡(lengthMismatch 포함)은 즉시 응답
        final CountDownLatch netEntered = new CountDownLatch(1);
        final CountDownLatch releaseNet = new CountDownLatch(1);
        StockLyrics slA = new StockLyrics(null, legacy, keep, bak) {
            @Override boolean lyricsEnabled() { return true; }
            @Override boolean wifiAvailable() { return true; }
            @Override String fetchOnline(String title, String artist, int seconds, Visibility v) {
                netEntered.countDown();
                try { releaseNet.await(5, TimeUnit.SECONDS); } catch (InterruptedException ignored) {}
                return null;
            }
        };
        String cachedKey = "CachedSong\nArtistB";
        slA.writePersistent(Integer.toHexString(cachedKey.hashCode()) + ".json", cachedKey,
            sampleLyrics("Instant offline line", "AlbumB", 200), "CachedSong", "ArtistB", 200);

        slA.request("UncachedSlow\nArtistA", "UncachedSlow", "ArtistA", 180,
            new StockLyrics.Visibility() { @Override public boolean active() { return true; } },
            new StockLyrics.Callback() { @Override public void done(String k, String j) {} });
        check(netEntered.await(2, TimeUnit.SECONDS), "netWorker should start slow fetch");

        // 다른 인스턴스(예: NavBarService/LyricsWidget)가 캐시된 곡(길이 10초 차이 = lengthMismatch)을 요청
        StockLyrics slB = new StockLyrics(null, legacy, keep, bak) {
            @Override boolean lyricsEnabled() { return true; }
            @Override boolean wifiAvailable() { return true; }
            @Override String fetchOnline(String title, String artist, int seconds, Visibility v) { return null; }
        };
        final CountDownLatch gotCached = new CountDownLatch(1);
        final AtomicReference<String> cachedReply = new AtomicReference<String>();
        long t0 = System.currentTimeMillis();
        slB.request(cachedKey, "CachedSong", "ArtistB", 210,
            new StockLyrics.Visibility() { @Override public boolean active() { return true; } },
            new StockLyrics.Callback() {
                @Override public void done(String k, String j) {
                    cachedReply.set(j);
                    gotCached.countDown();
                }
            });
        check(gotCached.await(500, TimeUnit.MILLISECONDS),
            "cached song MUST reply immediately even while netWorker is stalled (" + (System.currentTimeMillis() - t0) + "ms)");
        check(cachedReply.get() != null && cachedReply.get().contains("Instant offline line"), "cached lyrics payload mismatch");
        releaseNet.countDown();

        // Part B: IN_FLIGHT_KEYS 경합 — UI가 탭 이탈로 request() 취소 시 prefetchSync()가 대기 후 직접 저장
        final CountDownLatch uiFetchStarted = new CountDownLatch(1);
        final CountDownLatch allowUiAbort = new CountDownLatch(1);
        final AtomicBoolean uiActive = new AtomicBoolean(true);
        final AtomicInteger fetchCalls = new AtomicInteger(0);
        StockLyrics slRace = new StockLyrics(null, legacy, keep, bak) {
            @Override boolean lyricsEnabled() { return true; }
            @Override boolean wifiAvailable() { return true; }
            @Override String fetchOnline(String title, String artist, int seconds, Visibility v) {
                int n = fetchCalls.incrementAndGet();
                if (n == 1) {
                    uiFetchStarted.countDown();
                    try { allowUiAbort.await(3, TimeUnit.SECONDS); } catch (InterruptedException ignored) {}
                    return v.active() ? sampleLyrics("from ui", "al", 190) : null;
                }
                return sampleLyrics("saved by prefetch", "al", 190);
            }
        };
        final String raceKey = "RaceSong\nArtistC";
        slRace.request(raceKey, "RaceSong", "ArtistC", 190,
            new StockLyrics.Visibility() { @Override public boolean active() { return uiActive.get(); } },
            new StockLyrics.Callback() { @Override public void done(String k, String j) {} });
        check(uiFetchStarted.await(2, TimeUnit.SECONDS), "ui fetch should start");

        final AtomicInteger preRes = new AtomicInteger(-1);
        Thread preThread = new Thread(new Runnable() {
            @Override public void run() {
                preRes.set(slRace.prefetchSync(raceKey, "RaceSong", "ArtistC", 190,
                    new StockLyrics.Visibility() { @Override public boolean active() { return true; } }));
            }
        });
        preThread.start();
        Thread.sleep(100);
        // 사용자가 가사 탭을 나감 -> request()는 저장 없이 종료
        uiActive.set(false);
        allowUiAbort.countDown();
        preThread.join(5000);
        check(preRes.get() == StockLyrics.PRE_SAVED, "prefetchSync must save after cancelled UI request, got " + preRes.get());
        StockLyrics.CachedHit saved = slRace.readAny(Integer.toHexString(raceKey.hashCode()) + ".json", raceKey);
        check(saved != null && saved.json.contains("saved by prefetch"), "disk must have prefetched lyrics");
    }

    public static void main(String[] args) throws Exception {
        testNoteDebounce();
        testAliasAutoIndexAndOfflineLookup();
        testBackfillExistingCache();
        testReadAnyNoneShadowingAndPrune();
        testNeteaseErrorCode();
        testWorkerIsolationAndInFlightRace();
        System.out.println("ALL 6 LYRICS CACHE & DEBOUNCE TESTS PASSED");
        System.exit(0);
    }
}
"""


def find_jdk_bin():
    candidates = []
    if os.environ.get("JAVA_HOME"):
        candidates.append(Path(os.environ["JAVA_HOME"]) / "bin")
    adoptium = Path(r"C:\Program Files\Eclipse Adoptium")
    if adoptium.is_dir():
        for d in sorted(adoptium.iterdir(), reverse=True):
            candidates.append(d / "bin")
    for c in candidates:
        if (c / "javac.exe").is_file() and (c / "java.exe").is_file():
            return str(c / "javac.exe"), str(c / "java.exe")
    javac = shutil.which("javac")
    java = shutil.which("java")
    if javac and java:
        return javac, java
    raise RuntimeError("javac/java not found")


def main():
    javac, java = find_jdk_bin()
    with tempfile.TemporaryDirectory(prefix="k8lyrics_test_") as tmp:
        tmp_path = Path(tmp)
        src_files = []
        for rel, body in STUBS.items():
            p = tmp_path / rel
            p.parent.mkdir(parents=True, exist_ok=True)
            p.write_text(body, encoding="utf-8")
            src_files.append(str(p))
        probe = tmp_path / "io/github/k8home/LyricsCacheProbe.java"
        probe.parent.mkdir(parents=True, exist_ok=True)
        probe.write_text(PROBE, encoding="utf-8")
        src_files.append(str(probe))
        src_files.append(str(STOCK_LYRICS))
        src_files.append(str(LYRICS_PREFETCH))

        out_dir = tmp_path / "classes"
        out_dir.mkdir()
        subprocess.run(
            [javac, "-encoding", "UTF-8", "-d", str(out_dir)] + src_files,
            check=True,
        )
        res = subprocess.run(
            [java, "-cp", str(out_dir), "io.github.k8home.LyricsCacheProbe"],
            check=True,
            text=True,
            capture_output=True,
        )
        print(res.stdout.strip())


if __name__ == "__main__":
    main()
