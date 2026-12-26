package io.github.k8home;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.util.Log;
import android.util.LruCache;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 공용 순정 HKMC_USBMusic(USBMUSIC_REMOTE_SERVICE) 클라이언트 & 썸네일 서빙 캐시.
 *
 * - HomeActivity, NavBarService, CornerService 가 하나의 바인더 연결·1초 시간 폴러·썸네일 캐시를 공유한다.
 * - USB 모드이고 화면/시트가 활성일 때만 바인드하고 이탈 시 자동 언바인드해 순정 USB 서비스를 붙잡지 않는다.
 * - 썸네일은 검증된 file:///android_asset/k8usbart/ 및 k8streamart/ 경로로 WebView shouldInterceptRequest 에 공급하며,
 *   4MB LruCache + 직렬 단일 추출 스레드 + 동시 동일 키 중복 방지로 Chrome 30 IO 스레드 차단을 막는다.
 */
final class UsbMusicClient {
    static final String USB_ART_URL = "file:///android_asset/k8usbart/";
    static final String STREAM_ART_URL = "file:///android_asset/k8streamart/";

    interface StateListener {
        void onUsbTiming(long positionMs, long durationMs);
        void onUsbTrackOrder(int indexOneBased, int totalCount, String listType, String listKey, String listName);
    }

    interface ThumbReadyListener {
        void onThumbsReady();
    }

    static final class CachedTrack {
        final int audioId;
        final String fullPath;
        final String normTitle;
        final String normFileBase;

        CachedTrack(int audioId, String fullPath, String normTitle, String normFileBase) {
            this.audioId = audioId;
            this.fullPath = fullPath == null ? "" : fullPath;
            this.normTitle = normTitle == null ? "" : normTitle;
            this.normFileBase = normFileBase == null ? "" : normFileBase;
        }
    }

    static final class ListItem {
        final boolean isSong;
        final String itemKey;
        final String displayName;
        final String subText;
        final int audioId;
        final int albumId;
        final int songCount;

        ListItem(boolean isSong, String itemKey, String displayName, String subText,
                int audioId, int albumId, int songCount) {
            this.isSong = isSong;
            this.itemKey = itemKey == null ? "" : itemKey;
            this.displayName = displayName == null ? "" : displayName;
            this.subText = subText == null ? "" : subText;
            this.audioId = audioId;
            this.albumId = albumId;
            this.songCount = songCount;
        }
    }

    static final class ListPage {
        final String playListType;
        final String listKey;
        final String parentKey;
        final String listName;
        final int currentIndex;
        final int totalCount;
        final List<ListItem> items;

        ListPage(String playListType, String listKey, String parentKey, String listName,
                int currentIndex, int totalCount, List<ListItem> items) {
            this.playListType = playListType == null ? "" : playListType;
            this.listKey = listKey == null ? "" : listKey;
            this.parentKey = parentKey == null ? "" : parentKey;
            this.listName = listName == null ? "" : listName;
            this.currentIndex = currentIndex;
            this.totalCount = totalCount;
            this.items = items;
        }
    }

    private static final String TAG = "K8UsbClient";
    // HKMC_USBMusic.odex IMusicServiceListener 검증된 트랜잭션 코드
    static final int TX_TOGGLE_SHUFFLE = 22;   // ck()V
    static final int TX_TOGGLE_REPEAT = 23;    // cl()V
    static final int TX_SEEK_TO = 97;          // ac(I)I (seekToPosition, ms -> actualMs)
    static final int TX_PLAY_BY_KEY = 46;      // a(String,String,String,Z)V
    static final int TX_IS_PLAYING = 78;       // isPlaying()Z
    static final int TX_HIDE_CURRENT = 83;     // cJ()Z (FileDeleteThread -> /Hidden_ 이동)
    static final int TX_GET_DURATION = 96;     // getDuration()I (ms)
    static final int TX_GET_POSITION = 100;    // bL()I (ms)
    static final int TX_GET_CURRENT_PLAY = 114;
    static final int TX_GET_CURRENT_LIST = 115;
    static final int TX_GET_LIST_BY_TYPE = 117;
    static final int TX_GET_LIST_BY_KEY = 118;

    private static final int THUMB_PX = 96;
    private static final int THUMB_CACHE_BYTES = 4 * 1024 * 1024;
    private static final long POLL_INTERVAL_MS = 1000L;
    private static final int MAX_PARCEL_ITEMS = 800;

    private static volatile UsbMusicClient instance;

    private final Context appContext;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final HandlerThread binderThread;
    private final Handler binderHandler;
    private final HandlerThread thumbThread;
    private final Handler thumbHandler;

    private final Object bindLock = new Object();
    private final Set<String> activeOwners = new HashSet<String>();
    private final CopyOnWriteArraySet<StateListener> listeners = new CopyOnWriteArraySet<StateListener>();
    private boolean usbModeActive;
    private boolean bound;
    private volatile IBinder remoteBinder;

    private final LruCache<String, byte[]> thumbCache = new LruCache<String, byte[]>(THUMB_CACHE_BYTES) {
        @Override protected int sizeOf(String key, byte[] value) {
            return value == null ? 0 : value.length;
        }
    };

    static void trimMemory(int level) {
        UsbMusicClient c = instance;
        if (c == null) return;
        int limit = level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL ? 0
            : level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW ? (1024 * 1024)
            : (2 * 1024 * 1024);
        c.thumbCache.trimToSize(limit);
    }
    private final Object thumbMetaLock = new Object();
    private final Map<String, ThumbSpec> thumbSpecs = new HashMap<String, ThumbSpec>();
    private final Set<String> missingThumbs = new HashSet<String>();
    private final Set<String> inFlightThumbs = new HashSet<String>();
    private final Map<String, Long> streamThumbFailAt = new HashMap<String, Long>();
    private final ExecutorService streamThumbPool = Executors.newFixedThreadPool(2,
        new java.util.concurrent.ThreadFactory() {
            @Override public Thread newThread(final Runnable r) {
                return new Thread(new Runnable() {
                    @Override public void run() {
                        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
                        r.run();
                    }
                }, "k8-stream-thumb");
            }
        });
    private final Object streamThumbDiskLock = new Object();
    private final AtomicInteger streamDiskWrites = new AtomicInteger();
    private static final int STREAM_THUMB_DISK_MAX = 250;
    private static final int THUMB_META_MAX = 2000;
    private static final long STREAM_FAIL_COOLDOWN_MS = 30000L;
    private final CopyOnWriteArraySet<ThumbReadyListener> thumbListeners = new CopyOnWriteArraySet<ThumbReadyListener>();
    private final Runnable notifyThumbReadyTask = new Runnable() {
        @Override public void run() {
            for (ThumbReadyListener l : thumbListeners) l.onThumbsReady();
        }
    };
    private volatile int thumbGen = 1;

    private volatile int lastTrackIndex = -1;
    private volatile int lastTrackTotal = -1;
    private volatile String lastListType = "";
    private volatile String lastListKey = "";
    private volatile String lastListName = "";
    private volatile long lastPosMs = -1L;
    private volatile long lastDurMs = -1L;

    private final Object currentListLock = new Object();
    private List<CachedTrack> cachedCurrentTracks = new ArrayList<CachedTrack>();
    private int cachedCurrentTotal;
    private String cachedListType = "";
    private String cachedListKey = "";
    private String cachedListName = "";
    private long lastAsyncListFetchAt;
    private boolean asyncListFetchPending;
    private static final long ASYNC_LIST_DEBOUNCE_MS = 1500L;
    private static final java.util.regex.Pattern MULTI_WS = java.util.regex.Pattern.compile("\\s+");
    private static final java.util.regex.Pattern USB_ROOT_PREFIX =
        java.util.regex.Pattern.compile("^/(?:storage|mnt/media_rw|mnt/usb_storage|mnt)/(?:usb|udisk|sd[a-z])[^/]*/");

    private static final class ThumbSpec {
        final int albumId;
        final int audioId;
        final String fullPath;

        ThumbSpec(int albumId, int audioId, String fullPath) {
            this.albumId = albumId;
            this.audioId = audioId;
            this.fullPath = fullPath == null ? "" : fullPath;
        }
    }

    private final ServiceConnection conn = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName name, IBinder service) {
            remoteBinder = service;
            Log.i(TAG, "USBMUSIC_REMOTE_SERVICE connected");
            schedulePoll(0);
        }

        @Override public void onServiceDisconnected(ComponentName name) {
            remoteBinder = null;
            Log.i(TAG, "USBMUSIC_REMOTE_SERVICE disconnected");
        }
    };

    private final Runnable pollTask = new Runnable() {
        @Override public void run() {
            IBinder b = remoteBinder;
            if (b == null || !shouldStayBound()) return;
            long dur = UsbCoverArt.transactInt(b, TX_GET_DURATION);
            long pos = UsbCoverArt.transactInt(b, TX_GET_POSITION);
            if (!StockMedia.isValidDuration(dur)) dur = -1L;
            if (pos < 0 || (dur > 0 && pos > dur + 2000L)) pos = -1L;
            if (dur > 0 || pos >= 0) {
                lastPosMs = pos;
                lastDurMs = dur;
                final long outPos = pos;
                final long outDur = dur;
                main.post(new Runnable() {
                    @Override public void run() {
                        for (StateListener l : listeners) {
                            l.onUsbTiming(outPos, outDur);
                        }
                    }
                });
            }
            if (shouldStayBound()) {
                binderHandler.postDelayed(this, POLL_INTERVAL_MS);
            }
        }
    };

    static UsbMusicClient get(Context context) {
        UsbMusicClient c = instance;
        if (c != null) return c;
        synchronized (UsbMusicClient.class) {
            if (instance == null) {
                instance = new UsbMusicClient(context.getApplicationContext());
            }
            return instance;
        }
    }

    static IBinder peekBinder() {
        UsbMusicClient c = instance;
        return c == null ? null : c.remoteBinder;
    }

    private UsbMusicClient(Context appContext) {
        this.appContext = appContext;
        this.binderThread = new HandlerThread("k8home-usb-client");
        this.binderThread.start();
        this.binderHandler = new Handler(binderThread.getLooper());
        this.thumbThread = new HandlerThread("k8home-usb-thumb", android.os.Process.THREAD_PRIORITY_BACKGROUND);
        this.thumbThread.start();
        this.thumbHandler = new Handler(thumbThread.getLooper());
    }

    void addListener(StateListener l) {
        if (l != null) listeners.add(l);
    }

    void removeListener(StateListener l) {
        if (l != null) listeners.remove(l);
    }

    /** USB 모드 여부와 활성 화면(home/navbar/corner)을 조합해 꼭 필요할 때만 바인드한다. */
    void setClientActive(String ownerTag, boolean uiActive, boolean isUsbMode) {
        boolean wantBind;
        synchronized (bindLock) {
            if (ownerTag != null && !ownerTag.isEmpty()) {
                if (uiActive) activeOwners.add(ownerTag);
                else activeOwners.remove(ownerTag);
            }
            // 화면이 꺼지며(uiActive=false) 넘기는 모드 값은 믿지 않는다: 다른 화면이 USB 를 보고 있어도 끊겼다(검수 test124).
            if (uiActive) usbModeActive = isUsbMode;
            wantBind = usbModeActive && !activeOwners.isEmpty();
        }
        updateBinding(wantBind);
    }

    void setUsbMode(boolean isUsbMode) {
        boolean wantBind;
        synchronized (bindLock) {
            usbModeActive = isUsbMode;
            wantBind = usbModeActive && !activeOwners.isEmpty();
        }
        updateBinding(wantBind);
    }

    private boolean shouldStayBound() {
        synchronized (bindLock) {
            return usbModeActive && !activeOwners.isEmpty();
        }
    }

    private void updateBinding(boolean wantBind) {
        synchronized (bindLock) {
            if (wantBind && !bound) {
                try {
                    Intent intent = new Intent(StockTransport.USB_DIRECT_ACTION)
                        .setComponent(ComponentName.unflattenFromString(StockTransport.USB_DIRECT_COMPONENT));
                    bound = appContext.bindService(intent, conn, Context.BIND_AUTO_CREATE);
                    if (bound) schedulePoll(250);
                    else { try { appContext.unbindService(conn); } catch (Throwable ignored) { } }   // 1.0.142: 실패해도 등록 해제
                } catch (Throwable failure) {
                    Log.w(TAG, "bind USBMUSIC failed: " + failure.getClass().getSimpleName());
                    bound = false;
                }
            } else if (!wantBind && bound) {
                binderHandler.removeCallbacks(pollTask);
                remoteBinder = null;
                try { appContext.unbindService(conn); } catch (Throwable ignored) { }
                bound = false;
                Log.i(TAG, "USBMUSIC_REMOTE_SERVICE unbound (idle)");
            }
        }
    }

    private void schedulePoll(long delayMs) {
        binderHandler.removeCallbacks(pollTask);
        binderHandler.postDelayed(pollTask, delayMs);
    }

    int lastTrackIndex() { return lastTrackIndex; }
    int lastTrackTotal() { return lastTrackTotal; }
    String lastListType() { return lastListType; }
    String lastListKey() { return lastListKey; }
    String lastListName() { return lastListName; }
    long lastPosMs() { return lastPosMs; }
    long lastDurMs() { return lastDurMs; }
    int thumbGeneration() { return thumbGen; }

    void noteTrackOrder(int indexOneBased, int totalCount, String listType, String listKey, String listName) {
        lastTrackIndex = indexOneBased;
        lastTrackTotal = totalCount;
        lastListType = listType == null ? "" : listType;
        lastListKey = listKey == null ? "" : listKey;
        lastListName = listName == null ? "" : listName;
        main.post(new Runnable() {
            @Override public void run() {
                for (StateListener l : listeners) {
                    l.onUsbTrackOrder(lastTrackIndex, lastTrackTotal, lastListType, lastListKey, lastListName);
                }
            }
        });
    }

    /** StockPlaylist 또는 내부 비동기 조회에서 얻은 현재 USB 재생 목록(곡만)을 캐시해 곡 변경 시 즉시 번호를 산출한다. */
    void cacheCurrentList(List<CachedTrack> tracks, int totalCount, String listType, String listKey, String listName) {
        if (tracks == null) return;
        List<CachedTrack> copy = new ArrayList<CachedTrack>(tracks);
        int tot = Math.max(totalCount, copy.size());
        synchronized (currentListLock) {
            cachedCurrentTracks = copy;
            cachedCurrentTotal = tot;
            cachedListType = listType == null ? "" : listType;
            cachedListKey = listKey == null ? "" : listKey;
            cachedListName = listName == null ? "" : listName;
        }
    }

    /**
     * USB 재생 곡이 바뀌거나 바인더/ID3 메타가 보강될 때 호출한다.
     * 1) 캐시된 CURRENT 목록에서 audioId → fullPath → 정규화 제목/파일명 순으로 즉시 번호를 찾는다(IPC 0회).
     * 2) 캐시가 비었거나 미매칭(다음 폴더 이동 등)이면 1.5초 디바운스로 CURRENT 목록을 비동기 재조회한다.
     */
    void updateCurrentTrack(final String title, final String rawFilename, final int audioId, final String fullPath) {
        final String normT = normTrackKey(title);
        final String normRaw = normTrackKey(rawFilename);
        final String cleanPath = fullPath == null ? "" : fullPath.trim();
        if (normT.isEmpty() && normRaw.isEmpty() && audioId <= 0 && cleanPath.isEmpty()) return;

        int hit = -1;
        int tot = 0;
        String lt = "", lk = "", ln = "";
        boolean needAsyncFetch = false;
        synchronized (currentListLock) {
            if (!cachedCurrentTracks.isEmpty()) {
                hit = matchTrackInList(cachedCurrentTracks, normT, normRaw, audioId, cleanPath);
                if (hit >= 0) {
                    tot = Math.max(cachedCurrentTotal, cachedCurrentTracks.size());
                    lt = cachedListType;
                    lk = cachedListKey;
                    ln = cachedListName;
                }
            }
            if (hit < 0) {
                long now = android.os.SystemClock.elapsedRealtime();
                if (!asyncListFetchPending && now - lastAsyncListFetchAt >= ASYNC_LIST_DEBOUNCE_MS) {
                    asyncListFetchPending = true;
                    lastAsyncListFetchAt = now;
                    needAsyncFetch = true;
                }
            }
        }
        if (hit >= 0) {
            int oneBased = hit + 1;
            if (oneBased != lastTrackIndex || tot != lastTrackTotal) {
                noteTrackOrder(oneBased, tot, lt, lk, ln);
            }
            return;
        }
        if (!needAsyncFetch) return;

        binderHandler.post(new Runnable() {
            @Override public void run() {
                try {
                    ListPage page = queryListSync("CURRENT", "");
                    if (page == null || page.items.isEmpty()) return;
                    boolean fileList = "FILE".equalsIgnoreCase(page.playListType);
                    List<CachedTrack> tracks = new ArrayList<CachedTrack>(page.items.size());
                    int dropped = 0;
                    for (int i = 0; i < page.items.size(); i++) {
                        ListItem it = page.items.get(i);
                        if (!it.isSong) {
                            dropped++;
                            continue;
                        }
                        boolean pathKey = it.itemKey.startsWith("/");
                        int audId = (!fileList && !pathKey) ? it.audioId : -1;
                        String path = pathKey ? it.itemKey : "";
                        String nTitle = normTrackKey(it.displayName);
                        String nBase = path.isEmpty() ? nTitle : normTrackKey(fileBaseFromPath(path));
                        tracks.add(new CachedTrack(audId, path, nTitle, nBase));
                    }
                    int effectiveTotal = Math.max(page.totalCount, page.items.size()) - dropped;
                    if (effectiveTotal < tracks.size()) effectiveTotal = tracks.size();
                    cacheCurrentList(tracks, effectiveTotal, page.playListType, page.listKey, page.listName);
                    int matched = matchTrackInList(tracks, normT, normRaw, audioId, cleanPath);
                    if (matched >= 0) {
                        noteTrackOrder(matched + 1, effectiveTotal, page.playListType, page.listKey, page.listName);
                    } else if (effectiveTotal > 0 && lastTrackTotal <= 0) {
                        noteTrackOrder(0, effectiveTotal, page.playListType, page.listKey, page.listName);
                    }
                } finally {
                    synchronized (currentListLock) {
                        asyncListFetchPending = false;
                    }
                }
            }
        });
    }

    private static int matchTrackInList(List<CachedTrack> list, String normT, String normRaw,
            int audioId, String cleanPath) {
        if (audioId > 0) {
            for (int i = 0; i < list.size(); i++) {
                if (list.get(i).audioId == audioId) return i;
            }
        }
        if (!cleanPath.isEmpty()) {
            String rel = usbRelPath(cleanPath);
            for (int i = 0; i < list.size(); i++) {
                String tp = list.get(i).fullPath;
                if (tp.isEmpty()) continue;
                if (cleanPath.equals(tp) || (!rel.isEmpty() && rel.equals(usbRelPath(tp)))) return i;
            }
        }
        if (!normT.isEmpty() || !normRaw.isEmpty()) {
            for (int i = 0; i < list.size(); i++) {
                CachedTrack ct = list.get(i);
                if (!normT.isEmpty() && (normT.equals(ct.normTitle) || normT.equals(ct.normFileBase))) return i;
                if (!normRaw.isEmpty() && (normRaw.equals(ct.normFileBase) || normRaw.equals(ct.normTitle))) return i;
            }
        }
        return -1;
    }

    private static String usbRelPath(String path) {
        if (path == null || path.isEmpty()) return "";
        return USB_ROOT_PREFIX.matcher(path).replaceFirst("");
    }

    private static String fileBaseFromPath(String path) {
        if (path == null || path.isEmpty()) return "";
        int slash = path.lastIndexOf('/');
        String name = slash >= 0 ? path.substring(slash + 1) : path;
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }

    private static String normTrackKey(String s) {
        if (s == null || s.isEmpty()) return "";
        String t = s.trim();
        int slash = t.lastIndexOf('/');
        if (slash >= 0 && slash + 1 < t.length()) t = t.substring(slash + 1).trim();
        int dot = t.lastIndexOf('.');
        if (dot > 0 && dot < t.length() - 1) {
            String ext = t.substring(dot + 1).toLowerCase(Locale.US);
            if ("mp3".equals(ext) || "flac".equals(ext) || "wav".equals(ext) || "m4a".equals(ext)
                    || "aac".equals(ext) || "ogg".equals(ext) || "wma".equals(ext) || "opus".equals(ext)
                    || "mp2".equals(ext) || "aif".equals(ext) || "aiff".equals(ext)) {
                t = t.substring(0, dot).trim();
            }
        }
        return MULTI_WS.matcher(t.toLowerCase(Locale.US)).replaceAll(" ").trim();
    }

    void addThumbReadyListener(ThumbReadyListener l) {
        if (l != null) thumbListeners.add(l);
    }

    void removeThumbReadyListener(ThumbReadyListener l) {
        if (l != null) thumbListeners.remove(l);
    }

    private void scheduleThumbReadyNotify() {
        if (thumbListeners.isEmpty()) return;
        main.removeCallbacks(notifyThumbReadyTask);
        main.postDelayed(notifyThumbReadyTask, 220L);
    }

    private void capThumbMetaLocked() {
        if (thumbSpecs.size() > THUMB_META_MAX) thumbSpecs.clear();
        if (missingThumbs.size() > THUMB_META_MAX) missingThumbs.clear();
        if (streamThumbFailAt.size() > THUMB_META_MAX) streamThumbFailAt.clear();
    }

    void resetThumbCache() {
        thumbGen++;
        thumbCache.evictAll();
        synchronized (thumbMetaLock) {
            missingThumbs.clear();
            thumbSpecs.clear();
            inFlightThumbs.clear();
            streamThumbFailAt.clear();
        }
    }

    /** 목록 응답 생성 시 각 행의 썸네일 조회 메타데이터를 등록하고 WebView 용 자산 경로를 돌려준다. */
    String registerUsbThumb(int albumId, int audioId, String fullPath) {
        String key;
        if (albumId > 0) key = "alb_" + albumId;
        else if (audioId > 0) key = "aud_" + audioId;
        else if (fullPath != null && !fullPath.isEmpty()) key = "p_" + (fullPath.hashCode() & 0x7fffffff);
        else return "";
        synchronized (thumbMetaLock) {
            capThumbMetaLocked();
            if (!thumbSpecs.containsKey(key)) {
                thumbSpecs.put(key, new ThumbSpec(albumId, audioId, fullPath));
            }
        }
        return USB_ART_URL + key + ".jpg?v=" + thumbGen;
    }

    /** 멜론/지니 로컬 표지 파일을 WebView 자산 경로로 등록한다. */
    String registerStreamThumb(String id, String filePath) {
        if (id == null || id.isEmpty() || filePath == null || filePath.isEmpty()) return "";
        String key = "st_" + (id.hashCode() & 0x7fffffff);
        synchronized (thumbMetaLock) {
            capThumbMetaLocked();
            if (!thumbSpecs.containsKey(key)) {
                thumbSpecs.put(key, new ThumbSpec(-1, -1, filePath));
            }
        }
        return STREAM_ART_URL + key + ".jpg?v=" + thumbGen;
    }

    /** 멜론/지니 DB img_duration CDN URL을 WebView 자산 경로로 등록한다(KitKat TLS 1.2 + 디스크/메모리 캐시). */
    String registerStreamThumbUrl(String remoteUrl) {
        if (remoteUrl == null) return "";
        String u = remoteUrl.trim();
        if (!u.startsWith("https://") && !u.startsWith("http://")) return "";
        String key = "su_" + shortUrlHash(u);
        synchronized (thumbMetaLock) {
            capThumbMetaLocked();
            if (!thumbSpecs.containsKey(key)) {
                thumbSpecs.put(key, new ThumbSpec(-1, -1, u));
            }
            missingThumbs.remove(key);
            streamThumbFailAt.remove(key);
        }
        return STREAM_ART_URL + key + ".jpg?v=" + thumbGen;
    }

    private static String shortUrlHash(String url) {
        try {
            byte[] h = MessageDigest.getInstance("SHA-256").digest(url.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder(16);
            for (int i = 0; i < 8; i++) sb.append(String.format(Locale.ROOT, "%02x", h[i] & 0xff));
            return sb.toString();
        } catch (Exception e) {
            return Integer.toHexString(url.hashCode() & 0x7fffffff);
        }
    }

    /**
     * WebView shouldInterceptRequest 전용(IO 스레드 호출).
     * LruCache 히트 또는 MediaStore albumart 빠른 경로는 즉시 반환하고, 느린 ID3 MMR 추출은
     * 단일 직렬 워커 큐 + 중복 키 병합으로 보호해 IO 스레드 정지를 막는다.
     */
    byte[] serveThumb(String url) {
        if (url == null) return null;
        String raw;
        boolean stream;
        if (url.startsWith(USB_ART_URL)) {
            raw = url.substring(USB_ART_URL.length());
            stream = false;
        } else if (url.startsWith(STREAM_ART_URL)) {
            raw = url.substring(STREAM_ART_URL.length());
            stream = true;
        } else {
            return null;
        }
        int q = raw.indexOf('?');
        if (q >= 0) raw = raw.substring(0, q);
        if (raw.endsWith(".jpg")) raw = raw.substring(0, raw.length() - 4);
        if (raw.isEmpty()) return null;

        byte[] hit = thumbCache.get(raw);
        if (hit != null) return hit;

        ThumbSpec spec;
        synchronized (thumbMetaLock) {
            if (missingThumbs.contains(raw)) return null;
            spec = thumbSpecs.get(raw);
        }
        if (spec == null) {
            if (!stream && raw.startsWith("alb_")) {
                try {
                    int alb = Integer.parseInt(raw.substring(4));
                    spec = new ThumbSpec(alb, -1, "");
                } catch (NumberFormatException ignored) { }
            }
        }
        if (spec == null) return null;

        if (stream) {
            if (spec.fullPath.startsWith("https://") || spec.fullPath.startsWith("http://")) {
                byte[] disk = readStreamThumbDisk(raw);
                if (disk != null) {
                    thumbCache.put(raw, disk);
                    return disk;
                }
                // Chrome 30 shouldInterceptRequest IO 스레드를 막지 않도록 비동기 다운로드 후 완료 통지한다.
                enqueueStreamFetch(raw, spec.fullPath);
                return null;
            }
            byte[] scaled = readAndScaleFile(spec.fullPath);
            if (scaled != null) {
                thumbCache.put(raw, scaled);
                return scaled;
            }
            synchronized (thumbMetaLock) { missingThumbs.add(raw); }
            return null;
        }

        // 빠른 경로: MediaStore external_udisk albumart (로컬 캐시 파일 1회 읽기)
        if (spec.albumId > 0) {
            byte[] fast = UsbCoverArt.readAlbumArtFast(appContext, spec.albumId);
            if (fast != null) {
                byte[] scaled = scaleToJpeg(fast);
                if (scaled != null) {
                    thumbCache.put(raw, scaled);
                    return scaled;
                }
            }
        }

        // 느린 ID3 추출은 IO 스레드에서 직접 돌리지 않고 단일 직렬 워커에 예약(중복 요청 차단).
        if (spec.audioId > 0 || !spec.fullPath.isEmpty()) {
            enqueueSlowExtract(raw, spec);
        } else {
            synchronized (thumbMetaLock) { missingThumbs.add(raw); }
        }
        return null;
    }

    private void enqueueStreamFetch(final String key, final String url) {
        if (!StreamingCoverArt.hasNetwork(appContext)) return;
        final long now = android.os.SystemClock.elapsedRealtime();
        synchronized (thumbMetaLock) {
            if (inFlightThumbs.contains(key)) return;
            Long failedAt = streamThumbFailAt.get(key);
            if (failedAt != null && now - failedAt < STREAM_FAIL_COOLDOWN_MS) return;
            inFlightThumbs.add(key);
        }
        streamThumbPool.execute(new Runnable() {
            @Override public void run() {
                try {
                    if (thumbCache.get(key) != null) return;
                    byte[] disk = readStreamThumbDisk(key);
                    if (disk != null) {
                        thumbCache.put(key, disk);
                        scheduleThumbReadyNotify();
                        return;
                    }
                    byte[] downloaded = StreamingCoverArt.fetchStreamImage(url);
                    byte[] scaled = downloaded != null ? scaleToJpeg(downloaded) : null;
                    if (scaled != null) {
                        thumbCache.put(key, scaled);
                        writeStreamThumbDisk(key, scaled);
                        synchronized (thumbMetaLock) { streamThumbFailAt.remove(key); }
                        scheduleThumbReadyNotify();
                    } else {
                        synchronized (thumbMetaLock) {
                            streamThumbFailAt.put(key, android.os.SystemClock.elapsedRealtime());
                        }
                    }
                } finally {
                    synchronized (thumbMetaLock) { inFlightThumbs.remove(key); }
                }
            }
        });
    }

    private void enqueueSlowExtract(final String key, final ThumbSpec spec) {
        synchronized (thumbMetaLock) {
            if (inFlightThumbs.contains(key) || missingThumbs.contains(key)) return;
            inFlightThumbs.add(key);
        }
        thumbHandler.post(new Runnable() {
            @Override public void run() {
                try {
                    byte[] rawBytes = UsbCoverArt.readEmbeddedArt(appContext, spec.audioId, spec.fullPath);
                    byte[] scaled = rawBytes != null ? scaleToJpeg(rawBytes) : null;
                    if (scaled != null) {
                        thumbCache.put(key, scaled);
                        scheduleThumbReadyNotify();
                    } else {
                        synchronized (thumbMetaLock) { missingThumbs.add(key); }
                    }
                } finally {
                    synchronized (thumbMetaLock) { inFlightThumbs.remove(key); }
                }
            }
        });
    }

    private File streamThumbDir() {
        return new File(appContext.getCacheDir(), "stream-thumb");
    }

    private byte[] readStreamThumbDisk(String key) {
        synchronized (streamThumbDiskLock) {
            File f = new File(streamThumbDir(), key + ".jpg");
            if (!f.isFile() || f.length() < 32 || f.length() > 256 * 1024) return null;
            FileInputStream in = null;
            try {
                byte[] buf = new byte[(int) f.length()];
                in = new FileInputStream(f);
                int off = 0;
                while (off < buf.length) {
                    int n = in.read(buf, off, buf.length - off);
                    if (n <= 0) return null;
                    off += n;
                }
                f.setLastModified(System.currentTimeMillis());
                return buf;
            } catch (Throwable ignored) {
                return null;
            } finally {
                if (in != null) try { in.close(); } catch (Throwable ignored) { }
            }
        }
    }

    private void writeStreamThumbDisk(String key, byte[] jpeg) {
        if (jpeg == null || jpeg.length < 32 || jpeg.length > 256 * 1024) return;
        boolean needPrune = false;
        synchronized (streamThumbDiskLock) {
            File dir = streamThumbDir();
            if (!dir.isDirectory() && !dir.mkdirs()) return;
            File target = new File(dir, key + ".jpg");
            File tmp = new File(dir, key + ".tmp");
            FileOutputStream out = null;
            try {
                out = new FileOutputStream(tmp);
                out.write(jpeg);
                out.flush();
                out.close();
                out = null;
                boolean existed = target.exists();
                if (!tmp.renameTo(target)) {
                    if (existed) target.delete();
                    if (!tmp.renameTo(target)) {
                        tmp.delete();
                        return;
                    }
                }
                if (!existed && streamDiskWrites.incrementAndGet() % 25 == 0) {
                    needPrune = true;
                }
            } catch (Throwable ignored) {
                tmp.delete();
            } finally {
                if (out != null) try { out.close(); } catch (Throwable ignored) { }
            }
        }
        if (needPrune) {
            thumbHandler.post(new Runnable() {
                @Override public void run() { pruneStreamThumbDisk(); }
            });
        }
    }

    private void pruneStreamThumbDisk() {
        // 1.0.11: 정렬 중에 다른 스레드(readStreamThumbDisk)가 setLastModified 하면 비교값이 바뀌어 TimSort 가
        // "Comparison method violates its general contract" 를 던지고, 이 스레드(잡지 않음)에서 나면 앱이 죽는다.
        // 같은 잠금 안에서 시각을 한 번만 읽어 정렬하고, 쓰는 중인 .tmp 는 건드리지 않는다.
        synchronized (streamThumbDiskLock) {
            File[] all = streamThumbDir().listFiles();
            if (all == null || all.length <= STREAM_THUMB_DISK_MAX) return;
            java.util.List<File> files = new java.util.ArrayList<File>();
            final java.util.HashMap<File, Long> mtime = new java.util.HashMap<File, Long>();
            for (File f : all) {
                if (!f.getName().endsWith(".jpg")) continue;
                files.add(f);
                mtime.put(f, f.lastModified());
            }
            if (files.size() <= STREAM_THUMB_DISK_MAX) return;
            java.util.Collections.sort(files, new Comparator<File>() {
                @Override public int compare(File a, File b) { return Long.compare(mtime.get(b), mtime.get(a)); }   // 최근 것 먼저
            });
            for (int i = STREAM_THUMB_DISK_MAX; i < files.size(); i++) files.get(i).delete();
        }
    }

    private static byte[] readAndScaleFile(String path) {
        if (path == null || path.isEmpty()) return null;
        File f = new File(path);
        if (!f.isFile() || !f.canRead() || f.length() < 32 || f.length() > 2 * 1024 * 1024) return null;
        FileInputStream in = null;
        try {
            byte[] buf = new byte[(int) f.length()];
            in = new FileInputStream(f);
            int off = 0;
            while (off < buf.length) {
                int n = in.read(buf, off, buf.length - off);
                if (n <= 0) break;
                off += n;
            }
            return off == buf.length ? scaleToJpeg(buf) : null;
        } catch (Throwable ignored) {
            return null;
        } finally {
            if (in != null) try { in.close(); } catch (Throwable ignored) { }
        }
    }

    private static byte[] scaleToJpeg(byte[] raw) {
        if (raw == null || raw.length < 32) return null;
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(raw, 0, raw.length, bounds);
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;
            int sample = 1;
            int maxDim = Math.max(bounds.outWidth, bounds.outHeight);
            while (maxDim / (sample * 2) >= THUMB_PX) sample *= 2;
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            opts.inPreferredConfig = Bitmap.Config.RGB_565;
            Bitmap bmp = BitmapFactory.decodeByteArray(raw, 0, raw.length, opts);
            if (bmp == null) return null;
            Bitmap scaled = bmp;
            if (bmp.getWidth() > THUMB_PX * 2 || bmp.getHeight() > THUMB_PX * 2) {
                scaled = Bitmap.createScaledBitmap(bmp, THUMB_PX, THUMB_PX, true);
                if (scaled != bmp) bmp.recycle();
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream(4096);
            scaled.compress(Bitmap.CompressFormat.JPEG, 78, out);
            scaled.recycle();
            return out.toByteArray();
        } catch (Throwable ignored) {
            return null;
        }
    }

    // -------------------------------------------------------------------------
    // 순정 USBMUSIC_REMOTE_SERVICE 제어 트랜잭션 (사용자 승인 완료)
    // -------------------------------------------------------------------------

    void toggleShuffle(final Runnable onDone) {
        runVoidControl(TX_TOGGLE_SHUFFLE, "shuffle", onDone);
    }

    void toggleRepeat(final Runnable onDone) {
        runVoidControl(TX_TOGGLE_REPEAT, "repeat", onDone);
    }

    void seekTo(final int ms, final Runnable onDone) {
        if (ms < 0) return;
        binderHandler.post(new Runnable() {
            @Override public void run() {
                binderHandler.removeCallbacks(pollTask);
                final int[] sought = new int[]{-1};
                boolean ok = transactWithBinder(new BinderOp() {
                    @Override public boolean run(IBinder b) throws Exception {
                        Parcel d = Parcel.obtain();
                        Parcel r = Parcel.obtain();
                        try {
                            d.writeInterfaceToken(StockTransport.USB_DIRECT_DESCRIPTOR);
                            d.writeInt(ms);
                            if (!b.transact(TX_SEEK_TO, d, r, 0)) return false;
                            r.readException();
                            int res = r.dataAvail() >= 4 ? r.readInt() : -1;
                            sought[0] = res;
                            return res >= 0;
                        } finally {
                            d.recycle();
                            r.recycle();
                        }
                    }
                });
                Log.i(TAG, "seekTo(" + ms + ") tx=" + TX_SEEK_TO + " -> " + ok + " (res=" + sought[0] + ")");
                if (ok) {
                    final long outPos = sought[0];
                    final long outDur = lastDurMs;
                    lastPosMs = outPos;
                    if (shouldStayBound()) schedulePoll(500);
                    main.post(new Runnable() {
                        @Override public void run() {
                            for (StateListener l : listeners) {
                                l.onUsbTiming(outPos, outDur);
                            }
                            if (onDone != null) onDone.run();
                        }
                    });
                } else {
                    if (shouldStayBound()) schedulePoll(250);
                    if (onDone != null) main.post(onDone);
                }
            }
        });
    }

    /** 현재 곡 숨김(tx=83 cJ(): 순정 FileDeleteThread 가 USB /Hidden_ 폴더로 이동). 반드시 확인 팝업 후 호출한다. */
    void hideCurrentTrack(final Runnable onDone) {
        binderHandler.post(new Runnable() {
            @Override public void run() {
                boolean ok = transactWithBinder(new BinderOp() {
                    @Override public boolean run(IBinder b) throws Exception {
                        Parcel d = Parcel.obtain();
                        Parcel r = Parcel.obtain();
                        try {
                            d.writeInterfaceToken(StockTransport.USB_DIRECT_DESCRIPTOR);
                            if (!b.transact(TX_HIDE_CURRENT, d, r, 0)) return false;
                            r.readException();
                            return r.dataAvail() >= 4 && r.readInt() != 0;
                        } finally {
                            d.recycle();
                            r.recycle();
                        }
                    }
                });
                Log.i(TAG, "hideCurrentTrack(tx=83) -> " + ok);
                if (onDone != null) main.post(onDone);
            }
        });
    }

    private void runVoidControl(final int txCode, final String label, final Runnable onDone) {
        binderHandler.post(new Runnable() {
            @Override public void run() {
                boolean ok = transactWithBinder(new BinderOp() {
                    @Override public boolean run(IBinder b) throws Exception {
                        Parcel d = Parcel.obtain();
                        Parcel r = Parcel.obtain();
                        try {
                            d.writeInterfaceToken(StockTransport.USB_DIRECT_DESCRIPTOR);
                            if (!b.transact(txCode, d, r, 0)) return false;
                            r.readException();
                            return true;
                        } finally {
                            d.recycle();
                            r.recycle();
                        }
                    }
                });
                Log.i(TAG, label + "(tx=" + txCode + ") -> " + ok);
                if (ok) {
                    appContext.sendBroadcast(new Intent(StockMedia.REQUEST));
                }
                if (onDone != null) main.post(onDone);
            }
        });
    }

    /** 워커 스레드에서 호출: tx=115(CURRENT), tx=117(카테고리 루트), tx=118(드릴다운) 조회. */
    ListPage queryListSync(final String category, final String drillKey) {
        final ListPage[] holder = new ListPage[1];
        transactWithBinder(new BinderOp() {
            @Override public boolean run(IBinder b) throws Exception {
                Parcel d = Parcel.obtain();
                Parcel r = Parcel.obtain();
                try {
                    d.writeInterfaceToken(StockTransport.USB_DIRECT_DESCRIPTOR);
                    int tx;
                    if (category == null || category.isEmpty() || "CURRENT".equals(category)) {
                        tx = TX_GET_CURRENT_LIST;
                    } else if (drillKey == null || drillKey.isEmpty()) {
                        tx = TX_GET_LIST_BY_TYPE;
                        d.writeString(category);
                    } else {
                        tx = TX_GET_LIST_BY_KEY;
                        d.writeString(category);
                        d.writeString(drillKey);
                    }
                    if (!b.transact(tx, d, r, 0)) return false;
                    r.readException();
                    if (r.dataAvail() < 4 || r.readInt() == 0) return false;
                    holder[0] = parseListPage(r);
                    return holder[0] != null;
                } finally {
                    d.recycle();
                    r.recycle();
                }
            }
        });
        return holder[0];
    }

    private interface BinderOp {
        boolean run(IBinder binder) throws Exception;
    }

    private boolean transactWithBinder(BinderOp op) {
        IBinder b = remoteBinder;
        if (b != null && b.isBinderAlive()) {
            try {
                return op.run(b);
            } catch (Throwable failure) {
                Log.w(TAG, "shared binder op failed: " + failure.getClass().getSimpleName());
            }
        }
        // 일시 연결 폴백 (바인드 전 호출 시)
        final java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
        final java.util.concurrent.atomic.AtomicReference<IBinder> ref = new java.util.concurrent.atomic.AtomicReference<IBinder>();
        ServiceConnection tmpConn = new ServiceConnection() {
            @Override public void onServiceConnected(ComponentName name, IBinder service) {
                ref.set(service);
                latch.countDown();
            }
            @Override public void onServiceDisconnected(ComponentName name) {
                ref.set(null);
            }
        };
        boolean tmpBound = false;
        try {
            Intent intent = new Intent(StockTransport.USB_DIRECT_ACTION)
                .setComponent(ComponentName.unflattenFromString(StockTransport.USB_DIRECT_COMPONENT));
            tmpBound = appContext.bindService(intent, tmpConn, Context.BIND_AUTO_CREATE);
            if (!tmpBound) return false;
            if (!latch.await(1200L, java.util.concurrent.TimeUnit.MILLISECONDS)) return false;
            IBinder tmp = ref.get();
            if (tmp == null) return false;
            return op.run(tmp);
        } catch (Throwable failure) {
            Log.w(TAG, "tmp binder op failed: " + failure.getClass().getSimpleName());
            return false;
        } finally {
            // 1.0.142: bindService 가 false 여도 연결 객체가 등록돼 남으므로(Android 문서) 실패해도 해제한다(매번 새 연결이라 쌓였음).
            try { appContext.unbindService(tmpConn); } catch (Throwable ignored) { }
        }
    }

    /** HKMC_USBMusic IListInfo(a/a/q) + IListItem(a/a/t) 파서: 폴더/그룹(isSong=false)과 곡(isSong=true) 모두 반환. */
    static ListPage parseListPage(Parcel reply) {
        if (reply.dataAvail() < 36) return null;
        int fF = reply.readInt();          // foff 0x48
        int fG = reply.readInt();          // foff 0x44
        reply.readLong();                  // foff 0x30 (fH)
        int fI = reply.readInt();          // foff 0x3c
        int fJ = reply.readInt();          // foff 0x38
        reply.readLong();                  // foff 0x28 (fK)
        int fL = reply.readInt();          // foff 0x24
        String playListType = cleanStr(reply.readString(), 32);
        String listKey = rawStr(reply.readString(), 512);
        String parentKey = rawStr(reply.readString(), 512);
        String listName = cleanStr(reply.readString(), 120);
        if (reply.dataAvail() < 4) return null;
        int count = reply.readInt();
        if (count < 0 || count > 50000) return null;
        int cap = Math.min(count, MAX_PARCEL_ITEMS);
        List<ListItem> items = new ArrayList<ListItem>(cap);
        int rawCur = (fF >= 0 && fF < count) ? fF : (fI >= 0 && fI < count ? fI : -1);
        int curIdx = -1;   // 걸러낸 뒤 목록 기준 번호(검수 test124)
        for (int i = 0; i < cap; i++) {
            if (reply.dataAvail() < 4) break;
            if (reply.readInt() == 0) continue;
            if (reply.dataAvail() < 44) break;
            reply.readByte();                        // foff 0x44
            reply.readByte();                        // foff 0x34
            boolean isSong = reply.readByte() != 0;  // foff 0x28
            reply.readByte();                        // foff 0x40
            reply.readLong();                        // foff 0x20 (fileSize)
            reply.readLong();                        // foff 0x18 (date_added)
            int dK = reply.readInt();                // foff 0x2c (mPlayIndex / count)
            int dN = reply.readInt();                // foff 0x14 (audioId / ha)
            int dO = reply.readInt();                // foff 0x30 (albumId / hb)
            String itemKey = rawStr(reply.readString(), 512);
            String rawDisp = rawStr(reply.readString(), 160).trim();
            String dispName = cleanStr(rawDisp, 160);
            String subText = cleanStr(reply.readString(), 100);
            if (reply.dataAvail() < 8) break;
            int dP = reply.readInt();                // foff 0x38 (hd)
            int dR = reply.readInt();                // foff 0x3c (he)
            if (dispName.isEmpty() && !isSong && !rawDisp.isEmpty()) dispName = "알 수 없음";   // <unknown> 앨범·아티스트 묶음도 보이게
            if (itemKey.isEmpty() || dispName.isEmpty()) continue;
            if (i == rawCur) curIdx = items.size();
            int songCnt = isSong ? 0 : Math.max(0, dK > 0 ? dK : dP);
            items.add(new ListItem(isSong, itemKey, dispName, subText,
                isSong ? dN : -1, isSong ? dO : (dO > 0 ? dO : dR), songCnt));
        }
        return new ListPage(playListType, listKey, parentKey, listName, curIdx, count, items);
    }

    private static String rawStr(String s, int maxLen) {
        if (s == null) return "";
        return s.length() > maxLen ? s.substring(0, maxLen) : s;
    }

    private static String cleanStr(String s, int maxLen) {
        if (s == null) return "";
        String t = s.trim();
        if ("<unknown>".equalsIgnoreCase(t) || "unknown".equalsIgnoreCase(t)) return "";
        return t.length() > maxLen ? t.substring(0, maxLen) : t;
    }
}
