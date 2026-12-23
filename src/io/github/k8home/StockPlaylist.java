package io.github.k8home;

import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.database.Cursor;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Parcel;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 멜론·지니·USB 음악의 재생 목록을 비동기 조회한다.
 * - 멜론·지니: system-uid 도우미(KeyHelper.streamlist)로 순정 StreamingMusic.db 를 OPEN_READONLY 조회.
 * - USB 음악: ① 순정 USBMUSIC_REMOTE_SERVICE 바인더(getCurrentListInfo → getListInfo("SONG"))
 *             → ② MediaStore(external_udisk) → ③ MediaStore(external USB 경로)
 *             → ④ 앱 USB 경로 스캔 → ⑤ 도우미(KeyHelper.usblist) 폴백 순으로 조회.
 */
final class StockPlaylist {
    private static final String TAG = "K8Playlist";
    private static final long CACHE_TTL_MS = 25000L;
    private static final long USB_META_CACHE_TTL_MS = 30000L;
    private static final java.util.regex.Pattern MULTI_WS = java.util.regex.Pattern.compile("\\s+");
    private static final java.util.regex.Pattern USB_ROOT_A = java.util.regex.Pattern.compile("/storage/usb[0-9]");
    private static final java.util.regex.Pattern USB_ROOT_B = java.util.regex.Pattern.compile("/mnt/media_rw/usb[0-9]");
    private static final int USB_MAX_ITEMS = 300;
    private static final int USB_PARCEL_MAX_SCAN = 2000;
    private static final int USB_META_MAX_ROWS = 2500;
    private static final long USB_BIND_TIMEOUT_MS = 1200L;
    // HKMC_USBMusic.odex 분석: IMusicServiceListener.dm() -> getCurrentListInfo(), t(String) -> getListInfo(type)
    private static final int USB_TX_GET_CURRENT_LIST = 115;
    private static final int USB_TX_GET_LIST_BY_TYPE = 117;
    private static final int USB_SCAN_MAX_DEPTH = 5;
    private static final int USB_SCAN_MAX_ENTRIES = 2500;
    private static final String[] USB_SCAN_ROOTS = {
        "/storage/usb0", "/storage/usb1", "/storage/usb2",
        "/mnt/media_rw/usb0", "/mnt/media_rw/usb1", "/mnt/media_rw/usb2"
    };

    interface Callback {
        void onPlaylist(String source, String json);
    }

    private static final class CacheEntry {
        final String json;
        final long atMs;
        final int count;

        CacheEntry(String json, long atMs, int count) {
            this.json = json;
            this.atMs = atMs;
            this.count = count;
        }
    }

    private final Context appContext;
    private final HandlerThread workerThread;
    private final Handler worker;
    private final AtomicInteger generation = new AtomicInteger();
    /** request()(소스별 재생 목록) 작업 표식: USB 카테고리 작업까지 지우지 않게 이것만 지운다. */
    private final Object playlistToken = new Object();
    // 1.0.11: 음원마다 따로 센다(전엔 USB 요청이 멜론·지니 요청을, 또는 그 반대를 지워 앞 요청의 결과가 오지 않았다)
    private final java.util.Map<String, AtomicInteger> sourceGen = new java.util.HashMap<String, AtomicInteger>();
    private final java.util.Map<String, Object> sourceToken = new java.util.HashMap<String, Object>();

    private synchronized AtomicInteger genFor(String source) {
        AtomicInteger g = sourceGen.get(source);
        if (g == null) { g = new AtomicInteger(); sourceGen.put(source, g); }
        return g;
    }

    private synchronized Object tokenFor(String source) {
        Object t = sourceToken.get(source);
        if (t == null) { t = new Object(); sourceToken.put(source, t); }
        return t;
    }
    /** USB 카테고리는 키(카테고리+드릴다운)마다 최신 요청만 살린다. 다른 키 요청은 서로 취소하지 않는다(검수 test124). */
    private final Map<String, Integer> usbCategoryGen = new HashMap<>();
    private final Map<String, CacheEntry> cache = new HashMap<>();
    private Map<String, TrackMeta> cachedUsbMeta;
    private long cachedUsbMetaAt;
    private volatile boolean closed;

    private static final Object STREAM_ALBUM_LOCK = new Object();
    private static final Map<String, String> streamAlbumByPair = new HashMap<>();
    private static final Map<String, String> streamAlbumByTitle = new HashMap<>();
    private static long lastStreamAlbumFetchAt;

    StockPlaylist(Context context) {
        this.appContext = context.getApplicationContext();
        this.workerThread = new HandlerThread("k8home-playlist");
        this.workerThread.start();
        this.worker = new Handler(this.workerThread.getLooper());
    }

    void close() {
        closed = true;
        generation.incrementAndGet();
        worker.removeCallbacksAndMessages(null);
        workerThread.quit();
    }

    void invalidate(String source) {
        synchronized (cache) {
            if (source == null || source.isEmpty()) {
                cache.clear();
                cachedUsbMeta = null;
                cachedUsbMetaAt = 0L;
            } else {
                cache.remove(source);
                if ("usb".equals(source)) {
                    cachedUsbMeta = null;
                    cachedUsbMetaAt = 0L;
                }
            }
        }
    }

    void request(final String source, final int userType, final String currentTitle,
            final boolean force, final Callback callback) {
        if (closed || callback == null) return;
        if (!"melon".equals(source) && !"genie".equals(source) && !"usb".equals(source)) return;
        if (!force) {
            CacheEntry cached;
            synchronized (cache) {
                cached = cache.get(source);
            }
            if (cached != null && cached.count > 0
                    && SystemClock.elapsedRealtime() - cached.atMs < CACHE_TTL_MS) {
                callback.onPlaylist(source, cached.json);
                return;
            }
        }
        final AtomicInteger srcGen = genFor(source);
        final int gen = srcGen.incrementAndGet();
        final int allGen = generation.get();
        final String safeTitle = currentTitle == null ? "" : currentTitle.trim();
        final Object token = tokenFor(source);
        worker.removeCallbacksAndMessages(token);
        worker.postAtTime(new Runnable() {
            @Override public void run() {
                if (closed || gen != srcGen.get() || allGen != generation.get()) return;
                String json = "usb".equals(source)
                    ? loadUsbPlaylist(safeTitle)
                    : loadStreamingPlaylist(source, userType, safeTitle);
                if (closed || gen != srcGen.get() || allGen != generation.get()) return;
                int count = countItems(json);
                if (count > 0) {
                    synchronized (cache) {
                        cache.put(source, new CacheEntry(json, SystemClock.elapsedRealtime(), count));
                    }
                }
                callback.onPlaylist(source, json);
            }
        }, token, SystemClock.uptimeMillis());
    }

    private String loadStreamingPlaylist(String source, int userType, String currentTitle) {
        MediaKeys.PlaylistReply reply = MediaKeys.queryStreamingPlaylist(source, userType, currentTitle);
        if ("ok".equals(reply.status) && !reply.json.isEmpty()) {
            String enriched = enrichStreamingPlaylist(source, reply.json);
            Log.i(TAG, source + " helper-db count=" + countItems(enriched));
            return enriched;
        }
        String status = "empty".equals(reply.status) ? "empty"
            : ("rejected".equals(reply.status) || reply.status.isEmpty()) ? "helper_old"
            : "busy".equals(reply.status) || "timeout".equals(reply.status) ? "retry"
            : "empty";
        Log.i(TAG, source + " helper-db status=" + reply.status + " -> " + status);
        return buildStatusJson(source, status, "helper-db");
    }

    /**
     * 도우미가 DB(img_duration)에서 읽어 온 공식 CDN 앨범아트 URL을:
     * 1) UsbMusicClient(k8streamart/) 썸네일 경로("art")로 등록해 목록 행마다 앨범아트를 표시하고,
     * 2) StreamingCoverArt 시드 캐시로 등록해 우측 대형 표지도 로그 지연 없이 즉시 표시한다.
     */
    private String enrichStreamingPlaylist(String source, String rawJson) {
        try {
            JSONObject root = new JSONObject(rawJson);
            UsbMusicClient client = UsbMusicClient.get(appContext);
            Map<String, String> seeds = new HashMap<String, String>();
            int artCount = attachStreamThumbs(client, source, root.optJSONArray("items"), seeds);
            artCount += attachStreamThumbs(client, source, root.optJSONArray("radioItems"), seeds);
            if (!seeds.isEmpty()) StreamingCoverArt.seedPlaylistUrls(seeds);
            if (artCount > 0) Log.i(TAG, source + " thumbs registered=" + artCount);
            return root.toString();
        } catch (Exception e) {
            return rawJson;
        }
    }

    private static int attachStreamThumbs(UsbMusicClient client, String source, JSONArray arr, Map<String, String> seeds) {
        if (arr == null || arr.length() == 0) return 0;
        int count = 0;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            String img = o.optString("img", "");
            if (img.isEmpty()) continue;
            String thumb = client.registerStreamThumbUrl(img);
            if (!thumb.isEmpty()) {
                try {
                    o.put("art", thumb);
                    o.remove("img");
                    count++;
                } catch (JSONException ignored) { }
            }
            String title = o.optString("t", "").trim();
            String artist = o.optString("a", "").trim();
            String album = o.optString("al", "").trim();
            if (!title.isEmpty()) {
                seeds.put(source + "\n" + title + "\n" + artist, img);
                if (!album.isEmpty()) cacheStreamingAlbum(source, title, artist, album);
            }
        }
        return count;
    }

    private static void cacheStreamingAlbum(String source, String title, String artist, String album) {
        String nt = normMatchKey(title);
        if (nt.isEmpty() || album == null || album.isEmpty()) return;
        String na = normMatchKey(artist);
        synchronized (STREAM_ALBUM_LOCK) {
            if (streamAlbumByPair.size() > 2000) streamAlbumByPair.clear();
            if (streamAlbumByTitle.size() > 2000) streamAlbumByTitle.clear();
            if (!na.isEmpty()) streamAlbumByPair.put(source + "\n" + nt + "\n" + na, album);
            streamAlbumByTitle.put(source + "\n" + nt, album);
        }
    }

    private static void indexStreamingAlbumsFromJson(String source, String rawJson) {
        if (rawJson == null || rawJson.isEmpty()) return;
        try {
            JSONObject root = new JSONObject(rawJson);
            String[] keys = { "items", "radioItems" };
            for (String k : keys) {
                JSONArray arr = root.optJSONArray(k);
                if (arr == null) continue;
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.optJSONObject(i);
                    if (o == null) continue;
                    String t = o.optString("t", "").trim();
                    String a = o.optString("a", "").trim();
                    String al = o.optString("al", "").trim();
                    if (!t.isEmpty() && !al.isEmpty()) cacheStreamingAlbum(source, t, a, al);
                }
            }
        } catch (JSONException ignored) { }
    }

    private static String peekStreamingAlbumCache(String source, String title, String artist) {
        String nt = normMatchKey(title);
        if (nt.isEmpty()) return "";
        String na = normMatchKey(artist);
        synchronized (STREAM_ALBUM_LOCK) {
            if (!na.isEmpty()) {
                String hit = streamAlbumByPair.get(source + "\n" + nt + "\n" + na);
                if (hit != null && !hit.isEmpty()) return hit;
            }
            String byTitle = streamAlbumByTitle.get(source + "\n" + nt);
            return byTitle == null ? "" : byTitle;
        }
    }

    /** 워커 스레드 전용: 멜론·지니 순정 StreamingMusic.db 캐시(없으면 도우미 1회 조회)에서 앨범명을 읽는다. */
    static String lookupStreamingAlbumSync(String source, int userType, String title, String artist) {
        if (!"melon".equals(source) && !"genie".equals(source)) return "";
        if (title == null || title.trim().isEmpty()) return "";
        String cached = peekStreamingAlbumCache(source, title, artist);
        if (!cached.isEmpty()) return cached;
        long now = SystemClock.elapsedRealtime();
        synchronized (STREAM_ALBUM_LOCK) {
            if (now - lastStreamAlbumFetchAt < 10000L) return "";
            lastStreamAlbumFetchAt = now;
        }
        MediaKeys.PlaylistReply reply = MediaKeys.queryStreamingPlaylist(source, userType, title.trim());
        if ("ok".equals(reply.status) && !reply.json.isEmpty()) {
            indexStreamingAlbumsFromJson(source, reply.json);
            return peekStreamingAlbumCache(source, title, artist);
        }
        return "";
    }

    private static final class UsbBinderSong {
        final String itemKey;
        final String displayName;
        final String subText;

        UsbBinderSong(String itemKey, String displayName, String subText) {
            this.itemKey = itemKey;
            this.displayName = displayName;
            this.subText = subText;
        }
    }

    private static final class UsbBinderList {
        final String playListType;
        final String listKey;
        final String listName;
        final List<UsbBinderSong> songs;

        UsbBinderList(String playListType, String listKey, String listName, List<UsbBinderSong> songs) {
            this.playListType = playListType;
            this.listKey = listKey;
            this.listName = listName;
            this.songs = songs;
        }

        boolean isUsable() {
            return !playListType.isEmpty() && !"NONE".equals(playListType)
                && !listKey.isEmpty() && !songs.isEmpty();
        }
    }

    private static final class TrackMeta {
        final int audioId;
        final int albumId;
        final String fullPath;
        final String title;
        final String fileBase;
        final String artist;
        final String album;
        final String folder;
        final long dur;

        TrackMeta(int audioId, int albumId, String fullPath, String title, String fileBase,
                String artist, String album, String folder, long dur) {
            this.audioId = audioId;
            this.albumId = albumId;
            this.fullPath = fullPath == null ? "" : fullPath;
            this.title = title;
            this.fileBase = fileBase;
            this.artist = artist;
            this.album = album;
            this.folder = folder;
            this.dur = dur;
        }
    }

    private boolean isLatestUsbCategory(String cacheKey, int gen) {
        synchronized (usbCategoryGen) {
            Integer cur = usbCategoryGen.get(cacheKey);
            return cur != null && cur == gen;
        }
    }

    /** USB 6개 카테고리(CURRENT/FILE/SONG/ALBUM/ARTIST/FAVORITE_LIST) + 폴더·앨범·아티스트 드릴다운 비동기 조회. */
    void requestUsbCategory(final String category, final String drillKey, final String currentTitle,
            final boolean force, final Callback callback) {
        if (closed || callback == null) return;
        final String cat = (category == null || category.isEmpty()) ? "CURRENT" : category.trim().toUpperCase(Locale.US);
        final String key = drillKey == null ? "" : drillKey;
        final String cacheKey = "usb:" + cat + ":" + key;
        if (!force) {
            CacheEntry cached;
            synchronized (cache) {
                cached = cache.get(cacheKey);
            }
            if (cached != null && cached.count > 0
                    && SystemClock.elapsedRealtime() - cached.atMs < CACHE_TTL_MS) {
                callback.onPlaylist(cacheKey, cached.json);
                return;
            }
        }
        final int gen;
        synchronized (usbCategoryGen) {
            Integer prev = usbCategoryGen.get(cacheKey);
            gen = prev == null ? 1 : prev + 1;
            usbCategoryGen.put(cacheKey, gen);
        }
        final String safeTitle = currentTitle == null ? "" : currentTitle.trim();
        worker.post(new Runnable() {
            @Override public void run() {
                if (closed || !isLatestUsbCategory(cacheKey, gen)) return;
                String json = loadUsbCategory(cat, key, safeTitle);
                if (closed || !isLatestUsbCategory(cacheKey, gen)) return;
                int count = countItems(json);
                if (count > 0) {
                    synchronized (cache) {
                        cache.put(cacheKey, new CacheEntry(json, SystemClock.elapsedRealtime(), count));
                    }
                }
                callback.onPlaylist(cacheKey, json);
            }
        });
    }

    private String loadUsbCategory(String category, String drillKey, String currentTitle) {
        UsbMusicClient client = UsbMusicClient.get(appContext);
        UsbMusicClient.ListPage page = client.queryListSync(category, drillKey);
        if ((page == null || page.items.isEmpty()) && "CURRENT".equals(category)) {
            page = client.queryListSync("SONG", "");
        }
        if (page != null && !page.items.isEmpty()) {
            return formatUsbCategoryPage(client, category, drillKey, page, currentTitle);
        }
        // 바인더 미응답 시 CURRENT/SONG 은 기존 MediaStore/파일시스템 폴백으로 최소 목록을 제공한다.
        if ("CURRENT".equals(category) || "SONG".equals(category) || "FILE".equals(category)
                || "ALBUM".equals(category) || "ARTIST".equals(category)) {
            String fallback = loadUsbCategoryFromMediaStore(client, category, drillKey, currentTitle);
            if (fallback != null) return fallback;
        }
        return buildCategoryJson(category, drillKey, "", "", "", -1, 0, new JSONArray(), "empty");
    }

    private String formatUsbCategoryPage(UsbMusicClient client, String reqCat, String drillKey,
            UsbMusicClient.ListPage page, String currentTitle) {
        Map<String, TrackMeta> metaMap = queryUsbMetaLookup();
        String normCur = normMatchKey(currentTitle);
        // test152: 파일(폴더) 목록에서 곡을 고르면 순정 "현재 목록"이 그 폴더 목록 자체가 된다(하위 폴더 섞임).
        // 재생 목록 탭은 순정처럼 곡만 보여 준다 → 폴더 항목을 빼고 현재 곡 번호도 곡 기준으로 다시 센다.
        boolean songsOnly = "CURRENT".equals(reqCat);
        // 순정 파일 목록(addFileListInfo)은 항목의 audioId·albumId 칸에 MediaStore 번호가 아니라 파일 순번을 넣는다.
        // 그 숫자로 곡 정보를 찾으면 다른 곡의 제목·표지가 붙어, 누르면 "이상한 곡"(실제 그 파일)이 나왔다 → 경로로만 찾는다.
        boolean fileList = "FILE".equalsIgnoreCase(page.playListType) || "FILE".equals(reqCat);
        // fF=0(항상 0번) 헤더 인덱스가 현재 재생 곡 제목 매칭을 선점해 1/N 에 고정되지 않도록 제목 일치를 항상 우선한다.
        int headerIdx = -1;
        int titleIdx = -1;
        List<UsbMusicClient.CachedTrack> cachedTracks = songsOnly ? new ArrayList<UsbMusicClient.CachedTrack>() : null;
        JSONArray arr = new JSONArray();
        int total = page.items.size();
        int cap = Math.min(total, USB_MAX_ITEMS);
        int dropped = 0;
        for (int i = 0; i < cap; i++) {
            UsbMusicClient.ListItem it = page.items.get(i);
            if (songsOnly && !it.isSong) {
                dropped++;
                continue;
            }
            int row = i - dropped;
            if (i == page.currentIndex && headerIdx < 0) headerIdx = row;
            try {
                JSONObject o = new JSONObject();
                o.put("k", it.itemKey);
                o.put("i", row);
                if (!it.isSong) {
                    o.put("g", true);
                    o.put("t", it.displayName);
                    if (!it.subText.isEmpty()) o.put("a", it.subText);
                    if (it.songCount > 0) o.put("cnt", it.songCount);
                    if (it.albumId > 0) {
                        String thumb = client.registerUsbThumb(it.albumId, -1, "");
                        if (!thumb.isEmpty()) o.put("art", thumb);
                    }
                    arr.put(o);
                    continue;
                }
                String cleanDisp = stripAudioExt(it.displayName);
                String dispKey = normMatchKey(cleanDisp);
                boolean pathKey = it.itemKey.startsWith("/");
                boolean trustIds = !fileList && !pathKey;
                TrackMeta meta = pathKey ? metaMap.get("p:" + it.itemKey) : null;
                if (meta == null && pathKey) meta = metaMap.get("r:" + usbRelPath(it.itemKey));
                if (meta == null && trustIds) meta = metaMap.get("id:" + it.itemKey);
                if (meta == null && trustIds && it.audioId > 0) meta = metaMap.get("id:" + it.audioId);
                if (meta == null && !pathKey) meta = metaMap.get("p:" + it.itemKey);
                if (meta == null && !dispKey.isEmpty()) meta = metaMap.get("f:" + dispKey);
                if (meta == null && !fileList && !dispKey.isEmpty()) meta = metaMap.get("t:" + dispKey);
                String title = (meta != null && !meta.title.isEmpty()) ? meta.title : cleanDisp;
                String fileBase = (meta != null && !meta.fileBase.isEmpty()) ? meta.fileBase : cleanDisp;
                String artist = !it.subText.isEmpty() ? it.subText
                    : (meta != null && !meta.artist.isEmpty() ? meta.artist
                    : (meta != null && !meta.folder.isEmpty() ? meta.folder : ""));
                String album = meta != null ? meta.album : "";
                int albId = trustIds && it.albumId > 0 ? it.albumId : (meta != null ? meta.albumId : -1);
                int audId = trustIds && it.audioId > 0 ? it.audioId : (meta != null ? meta.audioId : -1);
                String fullPath = meta != null && !meta.fullPath.isEmpty() ? meta.fullPath
                    : (it.itemKey.startsWith("/") ? it.itemKey : "");
                String thumb = client.registerUsbThumb(albId, audId, fullPath);
                o.put("t", title);
                if (!fileBase.isEmpty() && !fileBase.equals(title)) o.put("f", fileBase);
                o.put("a", artist);
                if (!album.isEmpty()) o.put("al", album);
                if (meta != null && meta.dur > 0) o.put("d", meta.dur);
                if (!thumb.isEmpty()) o.put("art", thumb);
                arr.put(o);
                String normTitle = normMatchKey(title);
                String normBase = normMatchKey(fileBase);
                if (cachedTracks != null) {
                    cachedTracks.add(new UsbMusicClient.CachedTrack(audId, fullPath, normTitle, normBase));
                }
                if (titleIdx < 0 && !normCur.isEmpty()
                        && (normCur.equals(normTitle) || normCur.equals(normBase))) {
                    titleIdx = row;
                }
            } catch (JSONException ignored) { }
        }
        int matchIdx = titleIdx >= 0 ? titleIdx : headerIdx;
        int effectiveTotal = Math.max(page.totalCount, total) - dropped;
        if (songsOnly && dropped > 0) Log.i(TAG, "usb-cat CURRENT: dropped " + dropped + " folder rows (type=" + page.playListType + ")");
        if ("CURRENT".equals(reqCat) && effectiveTotal > 0) {
            if (cachedTracks != null) {
                client.cacheCurrentList(cachedTracks, effectiveTotal, page.playListType, page.listKey, page.listName);
            }
            client.noteTrackOrder(matchIdx >= 0 ? matchIdx + 1 : 0, effectiveTotal,
                page.playListType, page.listKey, page.listName);
        }
        Log.i(TAG, "usb-cat " + reqCat + " type=" + page.playListType + " total=" + effectiveTotal + " sent=" + arr.length());
        return buildCategoryJson(reqCat, drillKey, page.playListType, page.listKey, page.listName,
            matchIdx, effectiveTotal, arr, "ok");
    }

    private String loadUsbCategoryFromMediaStore(UsbMusicClient client, String cat, String drillKey, String currentTitle) {
        Map<String, TrackMeta> metaMap = queryUsbMetaLookup();
        if (metaMap.isEmpty()) return null;
        // 중복 키 제거 후 경로순 정렬
        Map<String, TrackMeta> unique = new HashMap<String, TrackMeta>();
        for (TrackMeta m : metaMap.values()) {
            String uk = !m.fullPath.isEmpty() ? m.fullPath : (m.title + "|" + m.artist);
            unique.put(uk, m);
        }
        List<TrackMeta> all = new ArrayList<TrackMeta>(unique.values());
        Collections.sort(all, new Comparator<TrackMeta>() {
            @Override public int compare(TrackMeta a, TrackMeta b) {
                return a.fullPath.compareToIgnoreCase(b.fullPath);
            }
        });
        JSONArray arr = new JSONArray();
        String normCur = normMatchKey(currentTitle);
        int matchIdx = -1;
        if (("FILE".equals(cat) || "ALBUM".equals(cat) || "ARTIST".equals(cat)) && drillKey.isEmpty()) {
            Map<String, Integer> counts = new HashMap<String, Integer>();
            Map<String, Integer> albIds = new HashMap<String, Integer>();
            List<String> keys = new ArrayList<String>();
            for (TrackMeta m : all) {
                String gk = "FILE".equals(cat) ? (m.folder.isEmpty() ? "USB" : m.folder)
                    : "ALBUM".equals(cat) ? (m.album.isEmpty() ? "알 수 없는 앨범" : m.album)
                    : (m.artist.isEmpty() ? "알 수 없는 아티스트" : m.artist);
                if (!counts.containsKey(gk)) {
                    keys.add(gk);
                    counts.put(gk, 1);
                    if (m.albumId > 0) albIds.put(gk, m.albumId);
                } else {
                    counts.put(gk, counts.get(gk) + 1);
                }
            }
            Collections.sort(keys, String.CASE_INSENSITIVE_ORDER);
            for (int i = 0; i < Math.min(keys.size(), USB_MAX_ITEMS); i++) {
                String gk = keys.get(i);
                try {
                    JSONObject o = new JSONObject();
                    o.put("g", true);
                    o.put("k", gk);
                    o.put("t", gk);
                    o.put("cnt", counts.get(gk));
                    Integer aid = albIds.get(gk);
                    if (aid != null && aid > 0) o.put("art", client.registerUsbThumb(aid, -1, ""));
                    o.put("i", i);
                    arr.put(o);
                } catch (JSONException ignored) { }
            }
            return buildCategoryJson(cat, "", cat, "", "", -1, arr.length(), arr, "ok");
        }
        int idx = 0;
        for (TrackMeta m : all) {
            if (!drillKey.isEmpty()) {
                String gk = "FILE".equals(cat) ? (m.folder.isEmpty() ? "USB" : m.folder)
                    : "ALBUM".equals(cat) ? (m.album.isEmpty() ? "알 수 없는 앨범" : m.album)
                    : "ARTIST".equals(cat) ? (m.artist.isEmpty() ? "알 수 없는 아티스트" : m.artist) : "";
                if (!drillKey.equalsIgnoreCase(gk)) continue;
            }
            if (idx >= USB_MAX_ITEMS) break;
            try {
                JSONObject o = new JSONObject();
                o.put("t", m.title);
                if (!m.fileBase.isEmpty() && !m.fileBase.equals(m.title)) o.put("f", m.fileBase);
                o.put("a", m.artist.isEmpty() ? m.folder : m.artist);
                if (!m.album.isEmpty()) o.put("al", m.album);
                if (m.dur > 0) o.put("d", m.dur);
                String thumb = client.registerUsbThumb(m.albumId, m.audioId, m.fullPath);
                if (!thumb.isEmpty()) o.put("art", thumb);
                o.put("i", idx);
                arr.put(o);
                if (matchIdx < 0 && !normCur.isEmpty()
                        && (normCur.equals(normMatchKey(m.title)) || normCur.equals(normMatchKey(m.fileBase)))) {
                    matchIdx = idx;
                }
                idx++;
            } catch (JSONException ignored) { }
        }
        return arr.length() > 0 ? buildCategoryJson(cat, drillKey, cat, drillKey, drillKey, matchIdx, arr.length(), arr, "ok") : null;
    }

    /** USB 안쪽 경로(소문자): /storage/usb0/a/b.mp3 · /mnt/media_rw/usb0/a/b.mp3 → "a/b.mp3". 마운트 이름이 달라도 같은 파일로 맞춘다. */
    static String usbRelPath(String path) {
        if (path == null || path.isEmpty()) return "";
        java.util.regex.Matcher m = USB_ROOT.matcher(path);
        String rel = m.find() ? path.substring(m.end()) : "";
        return rel.toLowerCase(Locale.ROOT);
    }

    private static final java.util.regex.Pattern USB_ROOT =
        java.util.regex.Pattern.compile("^/(?:storage|mnt/media_rw|mnt/usb_storage|mnt)/(?:usb|udisk|sd[a-z])[^/]*/");

    private static String buildCategoryJson(String category, String drillKey, String playListType,
            String listKey, String listName, int cur, int total, JSONArray items, String status) {
        try {
            JSONObject root = new JSONObject();
            root.put("ok", "ok".equals(status) && items.length() > 0);
            root.put("source", "usb");
            root.put("cat", category);
            root.put("drill", drillKey == null ? "" : drillKey);
            root.put("status", status);
            root.put("cur", cur);
            root.put("total", total);
            if (playListType != null && !playListType.isEmpty()) root.put("pt", playListType);
            if (listKey != null && !listKey.isEmpty()) root.put("lk", listKey);
            if (listName != null && !listName.isEmpty()) root.put("ln", listName);
            root.put("items", items);
            return root.toString();
        } catch (JSONException ignored) {
            return "{\"ok\":false,\"source\":\"usb\",\"items\":[]}";
        }
    }

    private String loadUsbPlaylist(String currentTitle) {
        // 0) 순정 HKMC_USBMusic 원격 바인더: 현재 재생 목록(폴더/앨범/전체곡)과 직접 점프 키를 바로 읽는다.
        String binderJson = queryUsbBinderPlaylist(currentTitle);
        if (binderJson != null) return binderJson;

        // 1) 순정 HKMC_USBMusic 과 동일한 MediaStore volume: external_udisk
        JSONArray items = queryMediaStore(MediaStore.Audio.Media.getContentUri("external_udisk"), true, false);
        String layer = "udisk-db";
        if (items.length() == 0) {
            items = queryMediaStore(MediaStore.Audio.Media.getContentUri("external_udisk"), false, false);
        }
        // 2) 표준 external 볼륨 중 USB 경로 필터
        if (items.length() == 0) {
            layer = "ext-db";
            items = queryMediaStore(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, true, true);
        }
        if (items.length() == 0) {
            items = queryMediaStore(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, false, true);
        }
        // 3) 앱 직접 USB 경로 읽기 전용 스캔 (READ_EXTERNAL_STORAGE)
        if (items.length() == 0) {
            layer = "app-fs";
            items = scanUsbStorageLocal();
        }
        if (items.length() > 0) {
            Log.i(TAG, "usb " + layer + " count=" + items.length());
            return buildItemsJson("usb", layer, -1, items, "", "");
        }
        // 4) system-uid 도우미 USB 경로 읽기 전용 스캔 (/mnt/media_rw/usb* 대응)
        MediaKeys.PlaylistReply helper = MediaKeys.queryUsbPlaylistFromHelper();
        if ("ok".equals(helper.status) && !helper.json.isEmpty()) {
            Log.i(TAG, "usb helper-fs count=" + countItems(helper.json));
            return helper.json;
        }
        Log.i(TAG, "usb empty helper=" + helper.status);
        return buildStatusJson("usb", "empty", "usb");
    }

    /**
     * 순정 USBMUSIC_REMOTE_SERVICE(IMusicServiceListener)에 일시 바인드해 활성 재생 목록을 읽는다.
     * 현재 목록이 폴더 전용이거나 비어 있으면 전체 곡 목록("SONG")으로 자동 폴백하고, 완료 즉시 언바인드한다.
     */
    private String queryUsbBinderPlaylist(String currentTitle) {
        final CountDownLatch latch = new CountDownLatch(1);
        final AtomicReference<IBinder> ref = new AtomicReference<>();
        ServiceConnection conn = new ServiceConnection() {
            @Override public void onServiceConnected(ComponentName name, IBinder service) {
                ref.set(service);
                latch.countDown();
            }
            @Override public void onServiceDisconnected(ComponentName name) {
                ref.set(null);
            }
        };
        boolean bound = false;
        try {
            Intent intent = new Intent(StockTransport.USB_DIRECT_ACTION)
                .setComponent(ComponentName.unflattenFromString(StockTransport.USB_DIRECT_COMPONENT));
            bound = appContext.bindService(intent, conn, Context.BIND_AUTO_CREATE);
            if (!bound) return null;
            if (!latch.await(USB_BIND_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
                Log.w(TAG, "usb-binder connect timeout");
                return null;
            }
            IBinder binder = ref.get();
            if (binder == null || closed) return null;
            UsbBinderList list = transactUsbList(binder, USB_TX_GET_CURRENT_LIST, null);
            if (list == null || !list.isUsable()) {
                list = transactUsbList(binder, USB_TX_GET_LIST_BY_TYPE, "SONG");
            }
            if (list == null || !list.isUsable()) return null;
            return formatUsbBinderList(list, currentTitle);
        } catch (Throwable failure) {
            Log.w(TAG, "usb-binder query failed: " + failure.getClass().getSimpleName());
            return null;
        } finally {
            // 1.0.142: bindService 가 false 여도 연결 객체가 등록돼 남으므로(Android 문서) 실패해도 해제한다(매번 새 연결이라 쌓였음).
            try {
                appContext.unbindService(conn);
            } catch (Throwable ignored) { }
        }
    }

    private UsbBinderList transactUsbList(IBinder binder, int txCode, String arg) {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(StockTransport.USB_DIRECT_DESCRIPTOR);
            if (arg != null) data.writeString(arg);
            if (!binder.transact(txCode, data, reply, 0)) return null;
            reply.readException();
            if (reply.dataAvail() < 4 || reply.readInt() == 0) return null;
            return parseUsbListInfo(reply);
        } catch (Throwable failure) {
            Log.w(TAG, "usb-binder tx=" + txCode + " failed: " + failure.getClass().getSimpleName());
            return null;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    /** HKMC_USBMusic IListInfo(a/a/q) + IListItem(a/a/t) Parcel 직렬화 순서에 맞춰 방어적으로 읽는다. */
    private UsbBinderList parseUsbListInfo(Parcel reply) {
        if (reply.dataAvail() < 36) return null;
        reply.readInt();  // foff 0x48
        reply.readInt();  // foff 0x44
        reply.readLong(); // foff 0x30
        reply.readInt();  // foff 0x3c
        reply.readInt();  // foff 0x38
        reply.readLong(); // foff 0x28
        reply.readInt();  // foff 0x24
        String playListType = safeStr(reply.readString(), 32); // foff 0x10
        String listKey = rawKeyStr(reply.readString(), 512);   // foff 0x20 (원본 키 그대로 유지)
        reply.readString();                                    // foff 0x18 parentKey
        String listName = cleanTag(reply.readString(), 120);   // foff 0x14 mDisplayName
        if (reply.dataAvail() < 4) return null;
        int count = reply.readInt();                           // writeTypedList length
        if (count <= 0 || count > 50000) return null;
        int scanCap = Math.min(count, USB_PARCEL_MAX_SCAN);
        List<UsbBinderSong> songs = new ArrayList<>();
        for (int i = 0; i < scanCap; i++) {
            if (reply.dataAvail() < 4) break;
            if (reply.readInt() == 0) continue; // null element
            if (reply.dataAvail() < 44) break;
            reply.readByte();                        // foff 0x44 (dL)
            reply.readByte();                        // foff 0x34 (as)
            boolean isSong = reply.readByte() != 0;  // foff 0x28 (dM -> isSong)
            reply.readByte();                        // foff 0x40 (isChecked)
            reply.readLong();                        // foff 0x20 (fileSize)
            reply.readLong();                        // foff 0x18 (dw)
            reply.readInt();                         // foff 0x2c (dK)
            reply.readInt();                         // foff 0x14 (dN)
            reply.readInt();                         // foff 0x30 (dO)
            String itemKey = rawKeyStr(reply.readString(), 512); // foff 0x10 (getKey, 원본 유지)
            String dispName = safeStr(reply.readString(), 160); // foff 0x08 (mDisplayName)
            String subText = cleanTag(reply.readString(), 100); // foff 0x0c (dQ)
            if (reply.dataAvail() < 8) break;
            reply.readInt();                         // foff 0x38 (dP)
            reply.readInt();                         // foff 0x3c (dR)
            if (!isSong || itemKey.isEmpty() || dispName.isEmpty()) continue;
            songs.add(new UsbBinderSong(itemKey, dispName, subText));
        }
        return new UsbBinderList(playListType, listKey, listName, songs);
    }

    private String formatUsbBinderList(UsbBinderList list, String currentTitle) {
        Map<String, TrackMeta> metaMap = queryUsbMetaLookup();
        String fallbackArtist = (!list.listName.isEmpty() && !"ROOT".equalsIgnoreCase(list.listName))
            ? list.listName : "";
        int total = list.songs.size();
        String[] titles = new String[total];
        String[] files = new String[total];
        String[] artists = new String[total];
        String[] albums = new String[total];
        long[] durs = new long[total];
        String normCur = normMatchKey(currentTitle);
        int matchIdx = -1;

        for (int i = 0; i < total; i++) {
            UsbBinderSong s = list.songs.get(i);
            String cleanDisp = stripAudioExt(s.displayName);
            String dispKey = normMatchKey(cleanDisp);
            TrackMeta meta = metaMap.get("id:" + s.itemKey);
            if (meta == null) meta = metaMap.get("p:" + s.itemKey);
            if (meta == null && !dispKey.isEmpty()) meta = metaMap.get("f:" + dispKey);
            if (meta == null && !dispKey.isEmpty()) meta = metaMap.get("t:" + dispKey);

            String title = (meta != null && !meta.title.isEmpty()) ? meta.title : cleanDisp;
            String fileBase = (meta != null && !meta.fileBase.isEmpty()) ? meta.fileBase : cleanDisp;
            String artist = !s.subText.isEmpty() ? s.subText
                : (meta != null && !meta.artist.isEmpty() ? meta.artist
                : (meta != null && !meta.folder.isEmpty() ? meta.folder : fallbackArtist));
            titles[i] = title;
            files[i] = fileBase;
            artists[i] = artist;
            albums[i] = meta != null ? meta.album : "";
            durs[i] = meta != null ? meta.dur : 0L;

            if (matchIdx < 0 && !normCur.isEmpty()) {
                if (normCur.equals(normMatchKey(title)) || normCur.equals(normMatchKey(fileBase))) {
                    matchIdx = i;
                }
            }
        }

        int start = 0;
        int end = Math.min(total, USB_MAX_ITEMS);
        if (total > USB_MAX_ITEMS && matchIdx >= 0) {
            start = Math.max(0, Math.min(total - USB_MAX_ITEMS, matchIdx - 100));
            end = Math.min(total, start + USB_MAX_ITEMS);
        }

        // MediaStore 에 ID3 태그가 없거나 FILE 모드라 파일명만 나온 경우, 읽을 수 있는 MP3에서 ID3 제목·아티스트를 빠르게 보강한다(최대 450ms).
        long id3Deadline = SystemClock.elapsedRealtime() + 450L;
        int id3Checked = 0;
        for (int i = start; i < end && id3Checked < 35 && SystemClock.elapsedRealtime() < id3Deadline; i++) {
            boolean needTag = artists[i].isEmpty() || artists[i].equals(fallbackArtist);
            if (!needTag) continue;
            UsbBinderSong s = list.songs.get(i);
            File audioFile = resolveReadableAudioFile(list.listKey, s.itemKey, s.displayName);
            if (audioFile == null) continue;
            id3Checked++;
            MediaMetadataRetriever mmr = null;
            try {
                mmr = new MediaMetadataRetriever();
                mmr.setDataSource(audioFile.getAbsolutePath());
                String id3Title = cleanTag(mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE), 120);
                String id3Artist = cleanTag(mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST), 100);
                String id3Album = cleanTag(mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM), 100);
                if (!id3Title.isEmpty()) titles[i] = id3Title;
                if (!id3Artist.isEmpty()) artists[i] = id3Artist;
                if (!id3Album.isEmpty() && albums[i].isEmpty()) albums[i] = id3Album;
            } catch (Throwable ignored) {
            } finally {
                if (mmr != null) try { mmr.release(); } catch (Throwable ignored) { }
            }
        }

        UsbMusicClient usbClient = UsbMusicClient.get(appContext);
        JSONArray arr = new JSONArray();
        for (int i = start; i < end; i++) {
            UsbBinderSong s = list.songs.get(i);
            try {
                JSONObject o = new JSONObject();
                o.put("t", titles[i]);
                if (!files[i].isEmpty() && !files[i].equals(titles[i])) o.put("f", files[i]);
                o.put("a", artists[i]);
                if (!albums[i].isEmpty()) o.put("al", albums[i]);
                if (durs[i] > 0) o.put("d", durs[i]);
                String dispKey = normMatchKey(stripAudioExt(s.displayName));
                TrackMeta m = metaMap.get("id:" + s.itemKey);
                if (m == null) m = metaMap.get("p:" + s.itemKey);
                if (m == null && !dispKey.isEmpty()) m = metaMap.get("f:" + dispKey);
                if (m == null && !dispKey.isEmpty()) m = metaMap.get("t:" + dispKey);
                String thumb = m != null ? usbClient.registerUsbThumb(m.albumId, m.audioId, m.fullPath) : "";
                if (!thumb.isEmpty()) o.put("art", thumb);
                o.put("k", s.itemKey);
                o.put("i", i - start);
                arr.put(o);
            } catch (JSONException ignored) { }
        }
        if (total > 0) {
            usbClient.noteTrackOrder(matchIdx >= 0 ? matchIdx + 1 : 0, total,
                list.playListType, list.listKey, list.listName);
        }
        Log.i(TAG, "usb usb-binder type=" + list.playListType + " total=" + total + " sent=" + arr.length());
        return buildItemsJson("usb", "usb-binder", matchIdx >= start ? matchIdx - start : -1, arr, list.playListType, list.listKey);
    }

    private static File resolveReadableAudioFile(String listKey, String itemKey, String displayName) {
        String[] candidates = {
            itemKey,
            (listKey != null && listKey.startsWith("/") && displayName != null && !displayName.isEmpty())
                ? (listKey.endsWith("/") ? listKey + displayName : listKey + "/" + displayName) : ""
        };
        for (int i = 0; i < candidates.length; i++) {
            String p = candidates[i];
            if (p == null || !p.startsWith("/")) continue;
            File f = new File(p);
            if (f.isFile() && f.canRead()) return f;
            if (p.startsWith("/storage/usb")) {
                File alt = new File("/mnt/media_rw/" + p.substring("/storage/".length()));
                if (alt.isFile() && alt.canRead()) return alt;
            }
        }
        return null;
    }

    /** USB 바인더 목록 항목에 ID3 아티스트·앨범·재생시간·파일명을 보강하기 위한 빠른 MediaStore 조회(30초 캐시). */
    private Map<String, TrackMeta> queryUsbMetaLookup() {
        long now = SystemClock.elapsedRealtime();
        synchronized (cache) {
            if (cachedUsbMeta != null && !cachedUsbMeta.isEmpty() && now - cachedUsbMetaAt < USB_META_CACHE_TTL_MS) {
                return cachedUsbMeta;
            }
        }
        Map<String, TrackMeta> map = new HashMap<>();
        populateMetaFromUri(map, MediaStore.Audio.Media.getContentUri("external_udisk"), null);
        if (map.isEmpty()) {
            populateMetaFromUri(map, MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                "(" + MediaStore.Audio.Media.DATA + " LIKE '/storage/usb%' OR "
                    + MediaStore.Audio.Media.DATA + " LIKE '/mnt/media_rw/usb%')");
        }
        if (!map.isEmpty()) {
            synchronized (cache) {
                cachedUsbMeta = map;
                cachedUsbMetaAt = SystemClock.elapsedRealtime();
            }
        }
        return map;
    }

    private void populateMetaFromUri(Map<String, TrackMeta> map, Uri uri, String selection) {
        Cursor c = null;
        try {
            String[] projection = {
                MediaStore.Audio.Media._ID,
                MediaStore.Audio.Media.ALBUM_ID,
                MediaStore.Audio.Media.DATA,
                MediaStore.Audio.Media.TITLE,
                MediaStore.Audio.Media.ARTIST,
                MediaStore.Audio.Media.ALBUM,
                MediaStore.Audio.Media.DURATION
            };
            c = appContext.getContentResolver().query(uri, projection, selection, null, null);
            if (c == null) return;
            int iId = c.getColumnIndex(MediaStore.Audio.Media._ID);
            int iAlbId = c.getColumnIndex(MediaStore.Audio.Media.ALBUM_ID);
            int iData = c.getColumnIndex(MediaStore.Audio.Media.DATA);
            int iTitle = c.getColumnIndex(MediaStore.Audio.Media.TITLE);
            int iArtist = c.getColumnIndex(MediaStore.Audio.Media.ARTIST);
            int iAlbum = c.getColumnIndex(MediaStore.Audio.Media.ALBUM);
            int iDur = c.getColumnIndex(MediaStore.Audio.Media.DURATION);
            int rows = 0;
            while (c.moveToNext() && rows++ < USB_META_MAX_ROWS) {
                int audioId = (iId >= 0 && !c.isNull(iId)) ? c.getInt(iId) : -1;
                int albumId = (iAlbId >= 0 && !c.isNull(iAlbId)) ? c.getInt(iAlbId) : -1;
                String path = iData >= 0 ? safeStr(c.getString(iData), 260) : "";
                String fileBase = fileBaseName(path);
                String folder = parentFolderName(path);
                String rawTitle = iTitle >= 0 ? cleanTag(c.getString(iTitle), 120) : "";
                String title = !rawTitle.isEmpty() ? rawTitle : fileBase;
                if (title.isEmpty()) continue;
                String artist = iArtist >= 0 ? cleanTag(c.getString(iArtist), 100) : "";
                String album = iAlbum >= 0 ? cleanTag(c.getString(iAlbum), 100) : "";
                long dur = (iDur >= 0 && !c.isNull(iDur)) ? c.getLong(iDur) : 0L;
                TrackMeta meta = new TrackMeta(audioId, albumId, path, title, fileBase, artist, album, folder, dur);
                if (audioId > 0) map.put("id:" + audioId, meta);
                if (!path.isEmpty()) map.put("p:" + path, meta);
                String rel = usbRelPath(path);
                if (!rel.isEmpty() && !map.containsKey("r:" + rel)) map.put("r:" + rel, meta);
                String fKey = normMatchKey(fileBase);
                if (!fKey.isEmpty() && !map.containsKey("f:" + fKey)) map.put("f:" + fKey, meta);
                String tKey = normMatchKey(title);
                if (!tKey.isEmpty() && !map.containsKey("t:" + tKey)) map.put("t:" + tKey, meta);
            }
        } catch (Throwable ignored) {
            // external_udisk 미지원/권한 없음 시 바인더 항목 기본 텍스트만 사용
        } finally {
            if (c != null) try { c.close(); } catch (Throwable ignored) { }
        }
    }

    private JSONArray queryMediaStore(Uri uri, boolean onlyMusic, boolean filterUsbPath) {
        JSONArray arr = new JSONArray();
        if (uri == null) return arr;
        ContentResolver resolver = appContext.getContentResolver();
        String[] projection = {
            MediaStore.Audio.Media.DATA,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM,
            MediaStore.Audio.Media.DURATION
        };
        StringBuilder sel = new StringBuilder();
        if (onlyMusic) sel.append(MediaStore.Audio.Media.IS_MUSIC).append("!=0");
        if (filterUsbPath) {
            if (sel.length() > 0) sel.append(" AND ");
            sel.append("(").append(MediaStore.Audio.Media.DATA).append(" LIKE '/storage/usb%' OR ")
                .append(MediaStore.Audio.Media.DATA).append(" LIKE '/mnt/media_rw/usb%')");
        }
        Cursor c = null;
        try {
            c = resolver.query(uri, projection, sel.length() > 0 ? sel.toString() : null,
                null, MediaStore.Audio.Media.DATA + " ASC");
            if (c == null) return arr;
            int iData = c.getColumnIndex(MediaStore.Audio.Media.DATA);
            int iTitle = c.getColumnIndex(MediaStore.Audio.Media.TITLE);
            int iArtist = c.getColumnIndex(MediaStore.Audio.Media.ARTIST);
            int iAlbum = c.getColumnIndex(MediaStore.Audio.Media.ALBUM);
            int iDur = c.getColumnIndex(MediaStore.Audio.Media.DURATION);
            int seq = 0;
            while (c.moveToNext() && arr.length() < USB_MAX_ITEMS) {
                String path = iData >= 0 ? safeStr(c.getString(iData), 260) : "";
                String fileBase = fileBaseName(path);
                String folder = parentFolderName(path);
                String rawTitle = iTitle >= 0 ? cleanTag(c.getString(iTitle), 120) : "";
                String title = !rawTitle.isEmpty() ? rawTitle : fileBase;
                if (title.isEmpty()) continue;
                String artist = iArtist >= 0 ? cleanTag(c.getString(iArtist), 100) : "";
                if (artist.isEmpty() && !folder.isEmpty()) artist = folder;
                String album = iAlbum >= 0 ? cleanTag(c.getString(iAlbum), 100) : "";
                long dur = (iDur >= 0 && !c.isNull(iDur)) ? c.getLong(iDur) : 0L;
                JSONObject o = new JSONObject();
                o.put("t", title);
                if (!fileBase.isEmpty() && !fileBase.equals(title)) o.put("f", fileBase);
                o.put("a", artist);
                if (!album.isEmpty()) o.put("al", album);
                if (dur > 0) o.put("d", dur);
                o.put("i", seq++);
                arr.put(o);
            }
        } catch (Throwable ignored) {
            // external_udisk 미지원 또는 권한 없음 시 다음 레이어로 폴백
        } finally {
            if (c != null) try { c.close(); } catch (Throwable ignored) { }
        }
        return arr;
    }

    private JSONArray scanUsbStorageLocal() {
        List<String[]> found = new ArrayList<>();
        int[] budget = new int[] { USB_SCAN_MAX_ENTRIES };
        for (int i = 0; i < 3; i++) {
            File root = new File(USB_SCAN_ROOTS[i]);
            if (root.isDirectory()) scanDir(root, "", "", 0, found, budget);
            if (found.size() >= USB_MAX_ITEMS || budget[0] <= 0) break;
        }
        if (found.isEmpty()) {
            budget[0] = USB_SCAN_MAX_ENTRIES;
            for (int i = 3; i < USB_SCAN_ROOTS.length; i++) {
                File root = new File(USB_SCAN_ROOTS[i]);
                if (root.isDirectory()) scanDir(root, "", "", 0, found, budget);
                if (found.size() >= USB_MAX_ITEMS || budget[0] <= 0) break;
            }
        }
        Collections.sort(found, new Comparator<String[]>() {
            @Override public int compare(String[] a, String[] b) {
                return a[0].compareToIgnoreCase(b[0]);
            }
        });
        JSONArray arr = new JSONArray();
        int limit = Math.min(found.size(), USB_MAX_ITEMS);
        for (int i = 0; i < limit; i++) {
            String[] row = found.get(i);
            try {
                JSONObject o = new JSONObject();
                o.put("t", row[1]);
                o.put("f", row[1]);
                o.put("a", row[2]);
                o.put("i", i);
                arr.put(o);
            } catch (JSONException ignored) { }
        }
        return arr;
    }

    private static void scanDir(File dir, String relPrefix, String folder, int depth,
            List<String[]> out, int[] budget) {
        if (depth > USB_SCAN_MAX_DEPTH || out.size() >= USB_MAX_ITEMS || budget[0] <= 0) return;
        File[] list = dir.listFiles();
        if (list == null || list.length == 0) return;
        Arrays.sort(list, new Comparator<File>() {
            @Override public int compare(File a, File b) {
                boolean ad = a.isDirectory(), bd = b.isDirectory();
                if (ad != bd) return ad ? 1 : -1;
                return a.getName().compareToIgnoreCase(b.getName());
            }
        });
        for (File f : list) {
            if (out.size() >= USB_MAX_ITEMS || budget[0] <= 0) return;
            budget[0]--;
            if (f == null) continue;
            String name = f.getName();
            if (name == null || name.isEmpty() || name.startsWith(".")) continue;
            if (f.isDirectory()) {
                if ("System Volume Information".equalsIgnoreCase(name)
                        || "$RECYCLE.BIN".equalsIgnoreCase(name)
                        || "LOST.DIR".equals(name)
                        || "Android".equals(name)) continue;
                String nextPrefix = relPrefix.isEmpty() ? name : (relPrefix + "/" + name);
                scanDir(f, nextPrefix, name, depth + 1, out, budget);
            } else if (f.isFile() && isAudioFile(name)) {
                int dot = name.lastIndexOf('.');
                String base = dot > 0 ? name.substring(0, dot).trim() : name.trim();
                if (base.isEmpty()) continue;
                String rel = relPrefix.isEmpty() ? name : (relPrefix + "/" + name);
                out.add(new String[] { rel, safeStr(base, 120), safeStr(folder, 80) });
            }
        }
    }

    private static boolean isAudioFile(String name) {
        int dot = name.lastIndexOf('.');
        if (dot < 0 || dot >= name.length() - 1) return false;
        String ext = name.substring(dot + 1).toLowerCase(Locale.US);
        return "mp3".equals(ext) || "flac".equals(ext) || "wav".equals(ext) || "m4a".equals(ext)
            || "aac".equals(ext) || "ogg".equals(ext) || "wma".equals(ext) || "opus".equals(ext)
            || "mp2".equals(ext) || "aif".equals(ext) || "aiff".equals(ext);
    }

    private static String fileBaseName(String path) {
        if (path == null || path.isEmpty()) return "";
        int slash = path.lastIndexOf('/');
        String name = slash >= 0 ? path.substring(slash + 1) : path;
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        return safeStr(base, 120);
    }

    private static String parentFolderName(String path) {
        if (path == null || path.isEmpty()) return "";
        int slash = path.lastIndexOf('/');
        if (slash <= 0) return "";
        String parent = path.substring(0, slash);
        if (USB_ROOT_A.matcher(parent).matches() || USB_ROOT_B.matcher(parent).matches()) return "";
        int prev = parent.lastIndexOf('/');
        String folder = prev >= 0 ? parent.substring(prev + 1) : parent;
        return safeStr(folder, 80);
    }

    private static String cleanTag(String value, int maxLen) {
        String s = safeStr(value, maxLen);
        if (s.isEmpty() || "<unknown>".equalsIgnoreCase(s) || "unknown".equalsIgnoreCase(s)) return "";
        return s;
    }

    private static String stripAudioExt(String name) {
        if (name == null || name.isEmpty()) return "";
        String t = name.trim();
        if (isAudioFile(t)) {
            int dot = t.lastIndexOf('.');
            if (dot > 0) t = t.substring(0, dot).trim();
        }
        return safeStr(t, 120);
    }

    private static String normMatchKey(String s) {
        if (s == null || s.isEmpty()) return "";
        String t = stripAudioExt(s).toLowerCase(Locale.US);
        return MULTI_WS.matcher(t).replaceAll(" ").trim();
    }

    private static String rawKeyStr(String value, int maxLen) {
        if (value == null || value.isEmpty() || value.length() > maxLen) return "";
        return value;
    }

    private static String safeStr(String value, int maxLen) {
        if (value == null) return "";
        String t = value.trim();
        return t.length() > maxLen ? t.substring(0, maxLen) : t;
    }

    private static String buildItemsJson(String source, String layer, int cur, JSONArray items,
            String playListType, String listKey) {
        try {
            JSONObject obj = new JSONObject();
            obj.put("ok", true);
            obj.put("status", items.length() > 0 ? "ok" : "empty");
            obj.put("source", source);
            obj.put("layer", layer);
            if (playListType != null && !playListType.isEmpty()) obj.put("pt", playListType);
            if (listKey != null && !listKey.isEmpty()) obj.put("lk", listKey);
            obj.put("cur", cur);
            obj.put("items", items);
            return obj.toString();
        } catch (JSONException ignored) {
            return "{\"ok\":false,\"status\":\"empty\",\"items\":[]}";
        }
    }

    private static String buildStatusJson(String source, String status, String layer) {
        try {
            JSONObject obj = new JSONObject();
            obj.put("ok", false);
            obj.put("status", status);
            obj.put("source", source);
            obj.put("layer", layer);
            obj.put("cur", -1);
            obj.put("items", new JSONArray());
            return obj.toString();
        } catch (JSONException ignored) {
            return "{\"ok\":false,\"status\":\"empty\",\"items\":[]}";
        }
    }

    private static int countItems(String json) {
        if (json == null || json.isEmpty()) return 0;
        try {
            JSONArray arr = new JSONObject(json).optJSONArray("items");
            return arr == null ? 0 : arr.length();
        } catch (JSONException ignored) {
            return 0;
        }
    }
}
