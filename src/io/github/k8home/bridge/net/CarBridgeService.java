package io.github.k8home.bridge.net;

import android.app.Service;
import android.bluetooth.*;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.*;
import android.util.LruCache;
import io.github.k8home.OverlayCoordinator;
import io.github.k8home.StockRoute;
import io.github.k8home.bridge.net.CarBridgeContract;
import io.github.k8home.bridge.core.*;
import io.github.k8home.bridge.core.BridgeModels.*;
import io.github.k8home.bridge.ui.BridgeNotifOverlay;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import static io.github.k8home.bridge.net.CarBridgeContract.*;
import static io.github.k8home.bridge.core.BridgeProtocol.*;
import static io.github.k8home.bridge.net.WifiTcpServer.closeQuietly;

public final class CarBridgeService extends Service {
    /** The former separate app. It uses the same Bluetooth UUID and TCP port. */
    private static final String STANDALONE_PKG = "io.github.k8mediabridge";
    private static final String NOTIF_PREFS = "k8home_bridge_notif_cfg";
    /** Emulator-only internal action to preview the phone notification banner. */
    public static final String ACTION_TEST_NOTIF = "io.github.k8home.bridge.TEST_NOTIF";
    /** Intent extra used when tapping a phone notification banner to open the inbox tab directly. */
    public static final String EXTRA_OPEN_NOTIF_PKG = "k8_open_notif_pkg";
    /** Told on the main thread when the full-screen media stage appears or goes away. */
    public interface StageVisibilityListener { void onStageVisibilityChanged(boolean visible); }

    /** True while the full-screen media stage is on screen. Change it with {@link #setStageVisible} only. */
    public static volatile boolean stageVisible;
    private static final CopyOnWriteArraySet<StageVisibilityListener> stageListeners =
            new CopyOnWriteArraySet<StageVisibilityListener>();

    public static void addStageVisibilityListener(StageVisibilityListener l) { if (l != null) stageListeners.add(l); }
    public static void removeStageVisibilityListener(StageVisibilityListener l) { if (l != null) stageListeners.remove(l); }

    public static void setStageVisible(final boolean visible) {
        synchronized (stageListeners) {
            if (stageVisible == visible) return;
            stageVisible = visible;
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            for (StageVisibilityListener l : stageListeners) l.onStageVisibilityChanged(visible);
            return;
        }
        new Handler(Looper.getMainLooper()).post(new Runnable() { public void run() {
            for (StageVisibilityListener l : stageListeners) l.onStageVisibilityChanged(visible);
        } });
    }

    private static volatile CarBridgeService instance;
    private static volatile Boolean dayToneHint;

    /** Starts the embedded bridge in the background (boot / home launch) when notifications are enabled and standalone is absent. */
    public static void ensureStarted(Context ctx) {
        if (ctx == null) return;
        Context app = ctx.getApplicationContext();
        if (isStandaloneInstalled(app)) return;
        boolean enabled = true;
        try {
            enabled = app.getSharedPreferences(NOTIF_PREFS, MODE_PRIVATE).getBoolean("enabled", true);
        } catch (RuntimeException ignored) { }
        if (!enabled) return;
        try {
            app.startService(new Intent(app, CarBridgeService.class));
        } catch (RuntimeException ignored) { }
    }

    /** Updates day/night tone from HomeActivity; falls back to StockRoute.peekNight when null. */
    /** True while the phone app is connected. Any thread. */
    public static boolean isPhoneConnected() {
        CarBridgeService service = instance;
        return service != null && service.active != null;
    }

    /** Same-process synchronous access to the live bridge binder (0-delay split attach). */
    public static CarBridgeContract.Actions getLocalActions() {
        CarBridgeService service = instance;
        return service == null ? null : service.binder;
    }

    /** 1.0.249: Read-only snapshot of active Wi-Fi audio playback for Home/NavBar bottom-right media tile. */
    public static final class WifiAudioMedia {
        public final String pkg, title, artist, album, appLabel, artHash;
        public final boolean playing;
        public final long posMs, durMs;
        public final byte[] artBytes;

        WifiAudioMedia(String pkg, String title, String artist, String album, String appLabel, String artHash,
                boolean playing, long posMs, long durMs, byte[] artBytes) {
            this.pkg = pkg == null ? "" : pkg;
            this.title = title == null ? "" : title;
            this.artist = artist == null ? "" : artist;
            this.album = album == null ? "" : album;
            this.appLabel = appLabel == null ? "" : appLabel;
            this.artHash = artHash == null ? "" : artHash;
            this.playing = playing;
            this.posMs = posMs;
            this.durMs = durMs;
            this.artBytes = artBytes;
        }
    }

    public interface WifiAudioListener { void onWifiAudioChanged(WifiAudioMedia media); }

    private static final CopyOnWriteArraySet<WifiAudioListener> wifiAudioListeners =
            new CopyOnWriteArraySet<WifiAudioListener>();
    private static volatile String lastWifiAudioSig = "";

    public static void addWifiAudioListener(WifiAudioListener l) {
        if (l != null) wifiAudioListeners.add(l);
    }

    public static void removeWifiAudioListener(WifiAudioListener l) {
        if (l != null) wifiAudioListeners.remove(l);
    }

    /** Returns an active Wi-Fi audio media snapshot while WifiAudioPlayer is playing, or null otherwise. */
    public static WifiAudioMedia currentWifiAudio() {
        CarBridgeService service = instance;
        if (service == null) return null;
        WifiAudioPlayer p = service.player;
        if (p == null || !p.isPlaying()) return null;
        NowPlaying np = service.heard(service.now);
        String pkg = np != null && np.pkg != null ? np.pkg : "";
        String title = (np != null && np.title != null && !np.title.isEmpty()) ? np.title : "스마트폰 음악";
        String artist = (np != null && np.artist != null && !np.artist.isEmpty())
                ? np.artist : (np != null && np.appLabel != null && !np.appLabel.isEmpty() ? np.appLabel : "Wi-Fi 오디오");
        String album = np != null && np.album != null ? np.album : "";
        String appLabel = np != null && np.appLabel != null ? np.appLabel : "Wi-Fi 오디오";
        String artHash = np != null && np.artHash != null ? np.artHash : "";
        byte[] artBytes = !artHash.isEmpty() ? service.art.get(artHash) : null;
        long pos = np != null ? Math.max(0L, np.posMs) : 0L;
        long dur = np != null ? Math.max(0L, np.durMs) : 0L;
        return new WifiAudioMedia(pkg, title, artist, album, appLabel, artHash, true, pos, dur, artBytes);
    }

    private void notifyWifiAudioChanged() {
        final WifiAudioMedia snap = currentWifiAudio();
        String sig = snap == null ? "" : (snap.title + "\n" + snap.artist + "\n" + snap.artHash + "\n"
                + (snap.artBytes != null ? snap.artBytes.length : 0) + "\n" + (snap.posMs / 1000L) + "\n" + snap.durMs);
        if (sig.equals(lastWifiAudioSig)) return;
        lastWifiAudioSig = sig;
        if (wifiAudioListeners.isEmpty()) return;
        main.post(new Runnable() {
            public void run() {
                for (WifiAudioListener l : wifiAudioListeners) l.onWifiAudioChanged(snap);
            }
        });
    }

    public static void setDayTone(boolean dayTone) {
        dayToneHint = Boolean.valueOf(dayTone);
        CarBridgeService service = instance;
        if (service != null && service.notifOverlay != null) {
            service.notifOverlay.setDayTone(dayTone);
        }
    }

    /** Called by OverlayCoordinator on rearview camera / AVM / screen-off / active call. */
    public static void dismissNotifOverlay() {
        CarBridgeService service = instance;
        if (service != null && service.notifOverlay != null) {
            service.notifOverlay.dismissImmediate();
        }
    }

    /** Called by OverlayCoordinator to keep the notification banner above lower system-error windows. */
    public static void bringNotifOverlayToFront() {
        CarBridgeService service = instance;
        if (service != null && service.notifOverlay != null) {
            service.notifOverlay.bringToFront();
        }
    }

    /** Called from K8App.onTrimMemory. Covers and lyrics come back from the phone or the local store. */
    public static void trimMemory(int level) {
        CarBridgeService service = instance;
        if (service == null || level < TRIM_MEMORY_RUNNING_MODERATE) return;
        service.art.clear();
        service.lyrics.evictAll();
    }

    public static boolean isStandaloneInstalled(Context ctx) {
        if (ctx == null) return false;
        try {
            ctx.getPackageManager().getPackageInfo(STANDALONE_PKG, 0);
            return true;
        } catch (PackageManager.NameNotFoundException | RuntimeException absent) {
            return false;
        }
    }

    /** Socket taken (old separate app) or adapter busy: 3, 4, then every 5 seconds. */
    static long backoffMs(int failures) { return Math.min(5000L, 2000L + 1000L * Math.max(1, failures)); }

    private final Handler main = new Handler(Looper.getMainLooper());
    private final LocalBinder binder = new LocalBinder();
    private final ArtCache art = new ArtCache();
    private final LruCache<String, LyricsResp> lyrics = new LruCache<>(24);
    // The activity and the split widget can browse different folders at the same time.
    private final Map<Integer, BrowseReq> pendingBrowses = new LinkedHashMap<>();
    private final Map<String, PendingLyrics> pendingLyricsReqs = new LinkedHashMap<>();
    private static final class PendingLyrics {
        final int id;
        final LyricsReq req;
        PendingLyrics(int id, LyricsReq req) { this.id = id; this.req = req; }
    }
    private final AtomicInteger ids = new AtomicInteger();
    private final ScheduledExecutorService clock = Executors.newScheduledThreadPool(2);
    private volatile Listener primaryListener;
    private final CopyOnWriteArraySet<Listener> listeners = new CopyOnWriteArraySet<Listener>();
    private volatile List<AppEntry> apps = Collections.emptyList();
    private volatile NowPlaying now;
    /** The last tapped song, kept a moment in case the link changes before it arrives. */
    private static final long PLAY_AGAIN_MS = 5000L;
    private static final String TICKETS = Long.toHexString(System.nanoTime() ^ System.currentTimeMillis()) + "-";
    private volatile String lastPlay;
    private long lastPlayAt;
    private int phoneCaps;
    private volatile long nowReceivedElapsed;
    private volatile QueueList queue;
    private volatile Link active;
    private Link bt;
    /** Address of the last phone on Bluetooth. While Wi-Fi is in use only this phone may come back as the spare link. */
    private String btPeer = "";
    private WifiTcpServer offer;
    private ScheduledFuture<?> wifiRetry;
    private volatile int wifiFailures;
    static long wifiRetryMs = 15000L;
    interface WifiListenerFactory {
        WifiTcpServer open(ScheduledExecutorService timer) throws IOException;
    }
    private final WifiListenerFactory wifiFactory;

    public CarBridgeService() {
        this(new WifiListenerFactory() {
            public WifiTcpServer open(ScheduledExecutorService timer) throws IOException {
                String host = WifiAddressFinder.find();
                return host == null ? null : new WifiTcpServer(host, DEFAULT_TCP_PORT, timer);
            }
        });
    }

    CarBridgeService(WifiListenerFactory wifiFactory) { this.wifiFactory = wifiFactory; }
    private volatile BluetoothServerSocket radio;
    private volatile ServerSocket dev;
    private volatile boolean stopped;
    private boolean emulator;
    private int devPort;
    private static final int MAX_NOTIF_HISTORY = 50;
    private volatile NotifConfig notifConfig = new NotifConfig(true, false, false, 5);
    private volatile boolean followStockPrivacy = true;
    private volatile boolean stockPrivacyActive = false;
    private volatile boolean stockOverrideOff = false;
    private volatile StockPrivacyMonitor stockPrivacy;
    private volatile BridgeNotifOverlay notifOverlay;
    private final ArrayDeque<PhoneNotification> notifHistory = new ArrayDeque<PhoneNotification>();
    private int unreadNotifCount;

    public final class LocalBinder extends Binder implements CarBridgeContract.Actions {
        public boolean isConnected() { return active != null; }
        public String getTransport() { Link l = active; return l == null ? TRANSPORT_NONE : l.kind; }
        public String getDeviceName() { Link l = active; return l == null ? "" : l.name; }
        public List<AppEntry> getApps() { return apps; }
        public NowPlaying getNowPlaying() {
            NowPlaying snap;
            long anchor;
            synchronized (CarBridgeService.this) {
                snap = now;
                anchor = nowReceivedElapsed;
            }
            if (snap == null || !snap.playing || anchor <= 0L) return snap;
            long elapsed = Math.max(0L, SystemClock.elapsedRealtime() - anchor);
            long adjusted = snap.posMs + elapsed;
            if (snap.durMs > 0L && adjusted > snap.durMs) adjusted = snap.durMs;
            return heard(new NowPlaying(snap.pkg, snap.appLabel, snap.title, snap.artist, snap.album, snap.artHash,
                    adjusted, snap.durMs, snap.playing, System.currentTimeMillis(), snap.shuffle, snap.repeat,
                    snap.browseMode, snap.liked, snap.canLike, snap.likeLabel));
        }
        public QueueList getQueue() { return queue; }
        public byte[] getCachedArt(String h) { return art.get(h); }
        public void setListener(Listener l) {
            Listener prev = primaryListener;
            if (prev != null) listeners.remove(prev);
            primaryListener = l;
            if (l != null) listeners.add(l);
        }
        public void addListener(Listener l) { if (l != null) listeners.add(l); }
        public void removeListener(Listener l) {
            if (l == null) return;
            listeners.remove(l);
            if (primaryListener == l) primaryListener = null;
        }
        public void requestArt(String h) {
            if (art.markInFlight(h) && !send(TYPE_ART_REQ, BridgeModels.artReqJson(h))) art.complete(h);
        }
        public LyricsResp getCachedLyrics(String key) {
            return key == null ? null : lyrics.get(key);
        }
        public void requestLyrics(String title, String artist, long durationMs) {
            requestLyrics(title, artist, durationMs, false);
        }
        public void requestLyrics(String title, String artist, long durationMs, boolean forceRefresh) {
            LyricsReq req = new LyricsReq(title, artist, durationMs);
            LyricsResp hit = lookupOrRequestLyrics(req, forceRefresh);
            if (hit != null) deliverLyrics(hit);
        }
        public void requestBrowse(String p, String parent, int offset, int limit) {
            startBrowse(new BrowseReq(p, parent, offset, limit));
        }
        public void playItem(String p, String id, long q) {
            synchronized (CarBridgeService.this) {
                int n = ids.incrementAndGet();
                lastPlay = new PlayItem(p, id, q, TICKETS + n).toJson();
                lastPlayAt = SystemClock.elapsedRealtime();
                Link l = active;
                if (l != null) l.send(TYPE_PLAY_ITEM, n, lastPlay); else lastPlay = null;
            }
        }
        public void searchPlay(String p, String query) {
            lastPlay = null;
            send(TYPE_SEARCH_PLAY, new SearchPlay(p, query).toJson());
        }
        public void sendControl(String action, String p, long value) {
            if (!"refresh".equals(action)) lastPlay = null;   // the driver already asked for something else
            send(TYPE_CONTROL, new ControlCmd(action, p, value).toJson());
        }
        public NotifConfig getNotifConfig() {
            return effectiveNotifConfig();
        }
        public void updateNotifConfig(NotifConfig config) {
            if (config == null) return;
            stockOverrideOff = !config.privacyMode && followStockPrivacy && stockPrivacyActive;
            applyNotifConfig(config, true);
        }
        public boolean isFollowStockPrivacy() {
            return followStockPrivacy;
        }
        public void setFollowStockPrivacy(boolean follow) {
            followStockPrivacy = follow;
            stockOverrideOff = false;
            try {
                getSharedPreferences(NOTIF_PREFS, MODE_PRIVATE).edit()
                        .putBoolean("followStockPrivacy", follow).apply();
            } catch (RuntimeException ignored) { }
            if (follow) refreshStockPrivacy();
            syncEffectiveNotifConfig(true);
        }
        public boolean isStockPrivacyActive() {
            refreshStockPrivacy();
            return stockPrivacyActive;
        }
        public void sendNotifReply(String key, String text) {
            if (key == null || key.isEmpty() || text == null || text.trim().isEmpty()) return;
            send(TYPE_NOTIF_REPLY, new NotifReply(key, text.trim()).toJson());
        }
        public List<PhoneNotification> getNotificationHistory() {
            synchronized (CarBridgeService.this) {
                return new ArrayList<PhoneNotification>(notifHistory);
            }
        }
        public int getUnreadNotifCount() {
            synchronized (CarBridgeService.this) {
                return unreadNotifCount;
            }
        }
        public void markNotificationsRead() {
            boolean changed;
            synchronized (CarBridgeService.this) {
                changed = unreadNotifCount != 0;
                unreadNotifCount = 0;
            }
            if (changed) notifyNotificationsChanged();
        }
        public void clearNotificationHistory(String pkgFilter) {
            boolean changed;
            synchronized (CarBridgeService.this) {
                if (pkgFilter == null || pkgFilter.isEmpty()) {
                    changed = !notifHistory.isEmpty() || unreadNotifCount != 0;
                    notifHistory.clear();
                    unreadNotifCount = 0;
                } else {
                    int before = notifHistory.size();
                    Iterator<PhoneNotification> it = notifHistory.iterator();
                    while (it.hasNext()) {
                        if (pkgFilter.equals(it.next().pkg)) it.remove();
                    }
                    changed = notifHistory.size() != before;
                    if (unreadNotifCount > notifHistory.size()) unreadNotifCount = notifHistory.size();
                }
            }
            if (changed) notifyNotificationsChanged();
        }
        private boolean send(int type, String json) {
            Link l = active;
            return l != null && l.send(type, ids.incrementAndGet(), json);
        }
    }

    private void browseFailure(BrowseReq req, String message) {
        final BrowseResp result = new BrowseResp(req.pkg, req.parentId, "", false, message, 0, req.offset, null);
        post(new Event() { public void deliver(Listener l) { l.onBrowseResult(result); } });
    }

    private synchronized void startBrowse(BrowseReq req) {
        if (stopped) return;
        // Only the last request for a given page may finish or time out.
        Iterator<BrowseReq> it = pendingBrowses.values().iterator();
        while (it.hasNext()) {
            BrowseReq old = it.next();
            if (old.pkg.equals(req.pkg) && old.parentId.equals(req.parentId) && old.offset == req.offset)
                it.remove();
        }
        final int id = ids.incrementAndGet();
        if (active == null || !active.send(TYPE_BROWSE_REQ, id, req.toJson())) {
            browseFailure(req, "목록을 요청할 수 없습니다. 연결을 확인해 주세요");
            return;
        }
        pendingBrowses.put(id, req);
        clock.schedule(new Runnable() {
            public void run() {
                synchronized (CarBridgeService.this) {
                    BrowseReq pending = pendingBrowses.remove(id);
                    if (pending != null)
                        browseFailure(pending, "응답 시간이 초과되었습니다. 새로고침을 눌러 주세요");
                }
            }
        }, 10, TimeUnit.SECONDS);
    }

    private synchronized LyricsResp lookupOrRequestLyrics(LyricsReq req, boolean forceRefresh) {
        final String key = req.cacheKey();
        if (forceRefresh) lyrics.remove(key);
        LyricsResp hit = lyrics.get(key);
        if (hit != null || stopped || active == null || req.title.trim().isEmpty()
                || pendingLyricsReqs.containsKey(key)) return hit;
        final int id = ids.incrementAndGet();
        if (active.send(TYPE_LYRICS_REQ, id, req.toJson())) {
            final PendingLyrics pending = new PendingLyrics(id, req);
            pendingLyricsReqs.put(key, pending);
            // Allow retry when the peer never replies. Never expire a newer request.
            clock.schedule(new Runnable() {
                public void run() {
                    synchronized (CarBridgeService.this) {
                        if (pendingLyricsReqs.get(key) == pending) pendingLyricsReqs.remove(key);
                    }
                }
            }, 20, TimeUnit.SECONDS);
        }
        return null;
    }

    private void deliverLyrics(final LyricsResp resp) {
        if (stopped) return;
        if (Looper.myLooper() == Looper.getMainLooper()) {
            for (Listener listener : listeners) listener.onLyricsLoaded(resp);
        } else {
            post(new Event() { public void deliver(Listener l) { l.onLyricsLoaded(resp); } });
        }
    }

    private interface Event { void deliver(Listener l); }
    private void post(Event event) {
        main.post(new Runnable() { public void run() {
            if (stopped) return;
            for (Listener l : listeners) event.deliver(l);
        } });
    }

    private void select(Link link) {
        Link previous = active;
        active = link;
        if (previous != link) {
            art.resetPending();
            if (link == null) {
                for (BrowseReq req : pendingBrowses.values()) browseFailure(req, "연결이 끊겼습니다");
                pendingBrowses.clear();
                pendingLyricsReqs.clear();
            } else if (previous != null && !stopped) {
                // Retain the original IDs and deadlines. Only these two reads are safe to replay.
                for (Map.Entry<Integer, BrowseReq> entry : pendingBrowses.entrySet())
                    link.send(TYPE_BROWSE_REQ, entry.getKey(), entry.getValue().toJson());
                for (PendingLyrics pending : pendingLyricsReqs.values())
                    link.send(TYPE_LYRICS_REQ, pending.id, pending.req.toJson());
                // A song tapped just as the link broke was lost. The ticket keeps the phone from playing it twice.
                if (lastPlay != null && (phoneCaps & CAP_PLAY_ONCE) != 0
                        && SystemClock.elapsedRealtime() - lastPlayAt <= PLAY_AGAIN_MS)
                    link.send(TYPE_PLAY_ITEM, ids.incrementAndGet(), lastPlay);
            }
            if (link != null && !stopped) {
                refreshStockPrivacy();
                syncEffectiveNotifConfig(true);
            }
        }
        if (link == null) {
            lastPlay = null;
            phoneCaps = 0;
            apps = Collections.emptyList();
            now = null;
            nowReceivedElapsed = 0L;
            queue = null;
        }
        String transport = binder.getTransport(), name = binder.getDeviceName();
        post(new Event() { public void deliver(Listener l) { l.onConnectionChanged(link != null, transport, name); } });
    }

    public IBinder onBind(Intent intent) { return binder; }

    public void onCreate() {
        super.onCreate();
        instance = this;
        loadNotifConfig();
        try {
            stockPrivacy = new StockPrivacyMonitor(this, new StockPrivacyMonitor.Listener() {
                @Override public void onStockPrivacyChanged(boolean active) {
                    stockPrivacyActive = active;
                    stockOverrideOff = false;
                    if (followStockPrivacy) syncEffectiveNotifConfig(true);
                }
            });
            // The first answer comes from the background through the listener above.
            stockPrivacy.start();
        } catch (RuntimeException ignored) { }
        try {
            notifOverlay = new BridgeNotifOverlay(this, new BridgeNotifOverlay.Callback() {
                @Override public void onTogglePrivacyRequested() {
                    NotifConfig cur = notifConfig;
                    boolean currentlyPrivate = effectiveNotifConfig().privacyMode;
                    boolean nextPrivacy = !currentlyPrivate;
                    stockOverrideOff = !nextPrivacy && followStockPrivacy && stockPrivacyActive;
                    applyNotifConfig(new NotifConfig(cur.enabled, nextPrivacy, cur.hideAppName, cur.durationSec), true);
                }
                @Override public void onBannerClicked(String pkg) {
                    try {
                        Intent launch = new Intent();
                        launch.setClassName(CarBridgeService.this, "io.github.k8home.HomeActivity");
                        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP
                                | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
                        launch.putExtra(EXTRA_OPEN_NOTIF_PKG, pkg == null ? "" : pkg);
                        startActivity(launch);
                    } catch (RuntimeException ignored) { }
                }
                @Override public void onQuickReplyRequested(String key, String text) {
                    if (key == null || key.isEmpty() || text == null || text.trim().isEmpty()) return;
                    Link l = active;
                    if (l != null) {
                        l.send(TYPE_NOTIF_REPLY, ids.incrementAndGet(), new NotifReply(key, text.trim()).toJson());
                    }
                    final String sentMsg = "빠른 답장 전송: " + text.trim();
                    post(new Event() { public void deliver(Listener l) { l.onError(sentMsg); } });
                }
            });
        } catch (RuntimeException ignored) { }
        try {
            emulator = DevTcp.allowed(BluetoothAdapter.getDefaultAdapter() == null,
                    Build.FINGERPRINT, Build.PRODUCT);
        } catch (SecurityException denied) {
            emulator = false;
        }
        startDev(DEFAULT_TCP_PORT);
        new Thread(new Runnable() { public void run() { bluetooth(); } }, "bridge-bt").start();
    }

    static final class DevTcp {
        static boolean allowed(boolean noAdapter, String fingerprint, String product) {
            String fp = String.valueOf(fingerprint).toLowerCase(Locale.US);
            return noAdapter || fp.contains("generic") || fp.contains("sdk")
                    || String.valueOf(product).toLowerCase(Locale.US).contains("sdk");
        }

        static ServerSocket listen(int port) throws IOException {
            return new ServerSocket(port, 1, InetAddress.getByName("127.0.0.1"));
        }
    }

    public int onStartCommand(Intent intent, int flags, int id) {
        if (intent != null && ACTION_START_DEV_TCP.equals(intent.getAction())) {
            startDev(intent.getIntExtra(EXTRA_DEV_TCP_PORT, DEFAULT_TCP_PORT));
        } else if (emulator && intent != null && ACTION_TEST_NOTIF.equals(intent.getAction())) {
            boolean day = intent.hasExtra("day_tone")
                    ? intent.getBooleanExtra("day_tone", false)
                    : isDayToneNow();
            if (intent.hasExtra("day_tone")) dayToneHint = Boolean.valueOf(day);
            triggerTestNotification(day,
                    intent.getStringExtra("pkg"),
                    intent.getStringExtra("app"),
                    intent.getStringExtra("title"),
                    intent.getStringExtra("text"),
                    intent.getBooleanExtra("can_reply", true));
        }
        return START_NOT_STICKY;
    }

    private synchronized void startDev(final int port) {
        if (!emulator || stopped || port < 1 || port > 65535 || devPort == port) return;
        devPort = port;
        closeQuietly(dev);
        new Thread(new Runnable() { public void run() { loopback(port); } }, "bridge-local").start();
    }

    private void loopback(int port) {
        int failures = 0;
        while (true) {
            synchronized (this) { if (stopped || devPort != port) return; }
            try (ServerSocket server = DevTcp.listen(port)) {
                synchronized (this) {
                    if (stopped || devPort != port) return;
                    dev = server;
                }
                failures = 0;
                while (!stopped && !server.isClosed()) {
                    try (Socket s = server.accept()) {
                        serveLoopback(s);
                    } catch (IOException e) {
                        // A lost peer is normal; a failing accept must not spin.
                        if (!server.isClosed()) SystemClock.sleep(200);
                    }
                }
            } catch (IOException | RuntimeException e) {
                if (failures++ == 0)
                    post(new Event() { public void deliver(Listener l) { l.onError("개발용 포트를 열 수 없습니다."); } });
            }
            SystemClock.sleep(backoffMs(failures));
        }
    }

    void serveLoopback(Socket s) throws IOException {
        new Link(s, TRANSPORT_WIFI, "").run(s.getInputStream(), s.getOutputStream(), null);
    }

    private void bluetooth() {
        int failures = 0;
        while (!stopped) {
            BluetoothServerSocket server = null;
            try {
                BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
                if (adapter == null) return;
                if (adapter.isEnabled()) {
                    server = adapter.listenUsingRfcommWithServiceRecord(SERVICE_NAME, SERVICE_UUID);
                    radio = server;
                    while (!stopped) {
                        try (BluetoothSocket s = server.accept()) {
                            failures = 0;
                            BluetoothDevice device = s.getRemoteDevice();
                            serveBluetooth(s, s.getInputStream(), s.getOutputStream(),
                                    device == null ? "" : device.getAddress());
                        }
                    }
                }
            } catch (IOException | RuntimeException ignored) {
                // Socket in use, adapter switched off or its service gone (KitKat throws NPE): try again later.
                failures++;
            } finally { closeQuietly(server); }
            if (!stopped) SystemClock.sleep(backoffMs(failures));
        }
    }

    void serveBluetooth(Closeable socket, InputStream input, OutputStream output, String peer) {
        Link link = new Link(socket, TRANSPORT_BT, "");
        link.peer = peer == null ? "" : peer;
        link.run(input, output, null);
    }

    private void startUpgrade(final Link owner) {
        new Thread(new Runnable() { public void run() { upgrade(owner); } }, "bridge-wifi").start();
    }

    private synchronized void retryUpgrade(final Link owner, long delayMs) {
        if (stopped || owner == null || active != owner || bt != owner || offer != null || wifiRetry != null) return;
        wifiRetry = clock.schedule(new Runnable() {
            public void run() {
                synchronized (CarBridgeService.this) {
                    if (stopped || bt != owner) return;
                    wifiRetry = null;
                    if (active == owner && offer == null) startUpgrade(owner);
                }
            }
        }, delayMs, TimeUnit.MILLISECONDS);
    }

    private void upgrade(Link owner) {
        long retry = wifiRetryMs;
        try {
            WifiTcpServer opened;
            try {
                opened = wifiFactory.open(clock);
                wifiFailures = 0;
            } catch (IOException | RuntimeException taken) {
                retry = backoffMs(++wifiFailures);
                return;
            }
            try (WifiTcpServer server = opened) {
                if (server == null) return;
                synchronized (this) {
                    if (stopped || bt != owner || active != owner || offer != null) return;
                    offer = server;
                    owner.send(TYPE_WIFI_OFFER, 0, server.offer.toJson());
                }
                try (Socket s = server.authenticate()) {
                    if (s == null) return;
                    server.close();
                    synchronized (this) { if (offer == server) offer = null; }
                    new Link(s, TRANSPORT_WIFI, server.device).run(s.getInputStream(), s.getOutputStream(), owner);
                } finally {
                    synchronized (this) { if (offer == server) offer = null; }
                }
            }
        } catch (IOException | RuntimeException ignored) {
            // BT stays available when Wi-Fi is unavailable.
        } finally {
            // Also covers an offer nobody took and a port that was in use.
            retryUpgrade(owner, retry);
        }
    }

    private final class Link {
        final Closeable socket;
        final String kind;
        volatile String name;
        String peer = "";
        volatile long last = SystemClock.elapsedRealtime();
        long ping = last;
        final ExecutorService writer = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS,
                new ArrayBlockingQueue<Runnable>(128));
        OutputStream out;

        Link(Closeable socket, String kind, String name) {
            this.socket = socket;
            this.kind = kind;
            this.name = name;
        }

        boolean send(int type, int id, String json) {
            try {
                writer.execute(new Runnable() { public void run() {
                    try { writeFrame(out, Frame.ofJson(type, id, json)); }
                    catch (IOException | RuntimeException e) { closeQuietly(socket); }
                } });
                return true;
            } catch (RejectedExecutionException e) { return false; }
        }

        void tick() {
            long t = SystemClock.elapsedRealtime();
            if (t - last >= LINK_TIMEOUT_MS) closeQuietly(socket);
            else if (t - ping >= HEARTBEAT_MS) {
                ping = t;
                if (!send(TYPE_PING, ids.incrementAndGet(), "{}")) closeQuietly(socket);
            }
        }

        void run(InputStream in, OutputStream output, Link owner) {
            ScheduledFuture<?> heartbeat;
            synchronized (CarBridgeService.this) {
                // Bluetooth coming back while Wi-Fi is in use is kept as the spare link. Refusing it made the phone
                // reconnect every three seconds without end.
                boolean spare = owner == null && TRANSPORT_BT.equals(kind) && bt == null && active != null
                        && TRANSPORT_WIFI.equals(active.kind) && !peer.isEmpty() && peer.equals(btPeer);
                if (stopped || (active != owner && !spare)) return;
                out = output;
                if (owner == null) send(TYPE_HELLO, 0, new Hello("car", Build.MODEL, VERSION,
                        CAP_BROWSE | CAP_QUEUE | CAP_SEARCH | CAP_WIFI_TCP | CAP_LYRICS | CAP_NOTIFICATIONS | CAP_AUDIO_PCM, "1").toJson());
                heartbeat = clock.scheduleAtFixedRate(new Runnable() { public void run() { tick(); } }, 1, 1, TimeUnit.SECONDS);
                if (TRANSPORT_BT.equals(kind)) {
                    bt = this;
                    btPeer = peer;
                    if (!spare) startUpgrade(this);
                }
                if (!spare) select(this);
                // Initial BT state may still be in transit when authentication completes.
                if (owner != null) binder.sendControl("refresh", "", 0);
            }
            try {
                Frame f;
                while (!stopped && (f = readFrame(in)) != null) {
                    last = SystemClock.elapsedRealtime();
                    if (f.type == TYPE_PING) send(TYPE_PONG, f.reqId, "{}");
                    else receive(this, f);
                }
            } catch (IOException | RuntimeException ignored) {
                // EOF, malformed frame or watchdog shutdown. This runs inside the home app: never let it crash.
            } finally {
                heartbeat.cancel(false);
                closeAudio(this);
                synchronized (CarBridgeService.this) {
                    if (bt == this) {
                        bt = null;
                        if (wifiRetry != null) wifiRetry.cancel(false);
                        wifiRetry = null;
                        closeQuietly(offer);
                        offer = null;
                    }
                    if (active == this) {
                        select(bt);
                        if (bt != null && !stopped) {
                            binder.sendControl("refresh", "", 0);
                            retryUpgrade(bt, wifiRetryMs);
                        }
                    }
                }
                // Only after the other link took over: a list or lyrics asked in between was refused here ("목록을 요청할 수
                // 없습니다") although Bluetooth was still there. Now it waits in the pending maps and select() sends it again.
                writer.shutdownNow();
            }
        }
    }

    /** The link that is sending sound, and its player. Changed only while holding this service's lock. */
    private Link audioLink;
    private volatile WifiAudioPlayer player;

    private synchronized void openAudio(final Link src) {
        closeAudio(audioLink);
        if (stopped || !TRANSPORT_WIFI.equals(src.kind)) return;
        audioLink = src;
        player = new WifiAudioPlayer(this, new WifiAudioPlayer.Host() {
            public boolean busy() { return audioBusy(); }
            public void onAudioState(String state, int delayMs, int gaps, long dropped) {
                Map<String, Object> m = new LinkedHashMap<String, Object>();
                m.put("state", state);
                m.put("delayMs", delayMs);
                m.put("gaps", gaps);
                m.put("droppedMs", WifiAudioPlayer.ms(dropped));
                src.send(TYPE_AUDIO_STATE, 0, MiniJson.stringify(m));
                // Lyrics and the progress bar follow what is heard in the car, not what the phone plays.
                final NowPlaying np = binder.getNowPlaying();
                if (np != null) post(new Event() { public void deliver(Listener l) { l.onNowPlaying(np); } });
                notifyWifiAudioChanged();
            }
        });
    }

    private synchronized void closeAudio(Link owner) {
        if (owner == null || audioLink != owner) return;
        audioLink = null;
        WifiAudioPlayer old = player;
        player = null;
        if (old != null) old.close();
        notifyWifiAudioChanged();
    }

    private boolean audioBusy() {
        android.media.AudioManager am = (android.media.AudioManager) getSystemService(AUDIO_SERVICE);
        return OverlayCoordinator.isCallActive()
                || am.getMode() != android.media.AudioManager.MODE_NORMAL;
    }

    /** Wi-Fi sound is heard later than the phone plays it. */
    private NowPlaying heard(NowPlaying np) {
        WifiAudioPlayer p = player;
        int late = p == null ? 0 : p.delayMs();
        if (np == null || late == 0 || !np.playing) return np;
        return new NowPlaying(np.pkg, np.appLabel, np.title, np.artist, np.album, np.artHash,
                Math.max(0L, np.posMs - late), np.durMs, np.playing, np.updatedAtMs, np.shuffle, np.repeat,
                np.browseMode, np.liked, np.canLike, np.likeLabel);
    }

    /** Reads the message without the lock; the lock is only held to swap state, so the UI never waits for JSON. */
    private void receive(Link src, Frame f) throws IOException {
        if (f.type == TYPE_HELLO) {
            Hello hello = Hello.fromJson(f.payloadString());
            String deviceName = hello.deviceName;
            synchronized (this) {
                phoneCaps = hello.capabilities;
                src.name = deviceName;
                if (active == src) select(src);
            }
            return;
        }
        if (active != src) return;
        switch (f.type) {
            case TYPE_APPS_LIST:
                List<AppEntry> list = Collections.unmodifiableList(AppEntry.listFromJson(f.payloadString()));
                synchronized (this) {
                    if (active != src) return;
                    apps = list;
                    post(new Event() { public void deliver(Listener l) { l.onAppsUpdated(list); } });
                }
                break;
            case TYPE_NOW_PLAYING:
                NowPlaying np = NowPlaying.fromJson(f.payloadString());
                synchronized (this) {
                    if (active != src) return;
                    now = np;
                    nowReceivedElapsed = src.last;
                    final NowPlaying shown = heard(np);
                    post(new Event() { public void deliver(Listener l) { l.onNowPlaying(shown); } });
                }
                if (player != null && player.isPlaying()) notifyWifiAudioChanged();
                break;
            case TYPE_QUEUE_LIST:
                QueueList q = QueueList.fromJson(f.payloadString());
                synchronized (this) {
                    if (active != src) return;
                    queue = q;
                    post(new Event() { public void deliver(Listener l) { l.onQueueUpdated(q); } });
                }
                break;
            case TYPE_BROWSE_RESP:
                synchronized (this) { if (!pendingBrowses.containsKey(f.reqId)) break; }
                BrowseResp r = BrowseResp.fromJson(f.payloadString());
                synchronized (this) {
                    // Timed out or replaced while it was being read.
                    if (active != src || pendingBrowses.remove(f.reqId) == null) break;
                    post(new Event() { public void deliver(Listener l) { l.onBrowseResult(r); } });
                }
                break;
            case TYPE_LYRICS_RESP:
                LyricsResp resp = LyricsResp.fromJson(f.payloadString());
                String key = resp.key.isEmpty() ? new LyricsReq(resp.title, resp.artist, 0).cacheKey() : resp.key;
                synchronized (this) {
                    PendingLyrics asked = pendingLyricsReqs.get(key);
                    if (asked == null || asked.id != f.reqId) break;
                }
                // Every screen shows these lines: split them here once, not on the main thread.
                if (resp.found && !resp.syncedLrc.isEmpty()) LrcParser.parseCached(resp.syncedLrc);
                synchronized (this) {
                    PendingLyrics pending = pendingLyricsReqs.get(key);
                    if (active != src || pending == null || pending.id != f.reqId) break;
                    pendingLyricsReqs.remove(key);
                    if (resp.found || !"offline".equals(resp.source)) lyrics.put(key, resp);
                    deliverLyrics(resp);
                }
                break;
            case TYPE_ART_RESP:
                ArtPacket a = ArtPacket.decode(f.payload);
                // "No cover" stays marked, so it is not asked again for 15 seconds. put() clears the mark.
                if (a.jpeg.length > 0 && a.jpeg.length <= 15 * 1024) {
                    synchronized (this) {
                        if (active != src) return;
                        art.put(a.hash, a.jpeg);
                        post(new Event() { public void deliver(Listener l) { l.onArtLoaded(a.hash, a.jpeg); } });
                    }
                    if (player != null && player.isPlaying()) notifyWifiAudioChanged();
                }
                break;
            case TYPE_ERROR:
                String message = MiniJson.str(MiniJson.parseObject(f.payloadString()), "message", "");
                synchronized (this) {
                    if (active != src) return;
                    BrowseReq failed = pendingBrowses.remove(f.reqId);
                    if (failed != null) browseFailure(failed, message);
                    Iterator<PendingLyrics> it = pendingLyricsReqs.values().iterator();
                    while (it.hasNext()) if (it.next().id == f.reqId) { it.remove(); break; }
                    post(new Event() { public void deliver(Listener l) { l.onError(message); } });
                }
                break;
            case TYPE_AUDIO_START: openAudio(src); break;
            case TYPE_AUDIO_DATA:
                WifiAudioPlayer sink = player;
                if (sink != null) sink.data(f.payload);
                break;
            case TYPE_AUDIO_STOP: closeAudio(src); break;
            case TYPE_NOTIF_POST:
                PhoneNotification pn = PhoneNotification.fromJson(f.payloadString());
                String pnJson = pn.toJson();
                boolean dayTone = isDayToneNow();
                boolean projectionTop = OverlayCoordinator.checkProjectionForeground(this);
                synchronized (this) {
                    if (stopped || active != src) return;
                    NotifConfig cfg = effectiveNotifConfig();
                    recordNotificationLocked(pn);
                    broadcastNotif("post", pn.key, pnJson, cfg.toJson());
                    if (cfg.enabled && notifOverlay != null && !projectionTop
                            && !OverlayCoordinator.isSafetyBlocked() && !OverlayCoordinator.isCallActive()) {
                        notifOverlay.show(pn, cfg, dayTone);
                    }
                }
                notifyNotificationsChanged();
                // After show(): a changed answer then also hides the text of this banner.
                refreshStockPrivacy();
                break;
            case TYPE_NOTIF_DISMISS:
                String dKey = BridgeModels.parseNotifDismissKey(f.payloadString());
                synchronized (this) {
                    if (stopped || active != src) return;
                    broadcastNotif("dismiss", dKey, "", effectiveNotifConfig().toJson());
                    if (notifOverlay != null) notifOverlay.dismissIfKey(dKey);
                }
                break;
            case TYPE_NOTIF_CONFIG:
                NotifConfig incoming = NotifConfig.fromJson(f.payloadString());
                synchronized (this) {
                    if (stopped || active != src) return;
                    if (incoming.privacyMode) stockOverrideOff = false;
                    applyNotifConfig(incoming, false);
                    if (followStockPrivacy && stockPrivacyActive && !stockOverrideOff && !incoming.privacyMode) {
                        syncEffectiveNotifConfig(true);
                    }
                }
                break;
        }
    }

    /** The last known answer is used right away; a different one arrives through the monitor's listener. */
    private void refreshStockPrivacy() {
        StockPrivacyMonitor monitor = stockPrivacy;
        if (monitor != null) monitor.refreshAsync();
    }

    private boolean isDayToneNow() {
        Boolean hint = dayToneHint;
        if (hint != null) return hint.booleanValue();
        try {
            int night = StockRoute.peekNight(this);
            if (night == 0) return true;
            if (night == 1) return false;
        } catch (RuntimeException ignored) { }
        return false;
    }

    private NotifConfig effectiveNotifConfig() {
        NotifConfig base = notifConfig;
        boolean stockEnforced = followStockPrivacy && stockPrivacyActive && !stockOverrideOff;
        boolean effectivePrivacy = base.privacyMode || stockEnforced;
        if (effectivePrivacy == base.privacyMode) return base;
        return new NotifConfig(base.enabled, true, base.hideAppName, base.durationSec);
    }

    private void loadNotifConfig() {
        try {
            SharedPreferences sp = getSharedPreferences(NOTIF_PREFS, MODE_PRIVATE);
            notifConfig = new NotifConfig(
                    sp.getBoolean("enabled", true),
                    sp.getBoolean("privacyMode", false),
                    sp.getBoolean("hideAppName", false),
                    sp.getInt("durationSec", 5));
            followStockPrivacy = sp.getBoolean("followStockPrivacy", true);
        } catch (RuntimeException ignored) { }
    }

    private void applyNotifConfig(NotifConfig cfg, boolean pushToPhone) {
        notifConfig = cfg;
        try {
            getSharedPreferences(NOTIF_PREFS, MODE_PRIVATE).edit()
                    .putBoolean("enabled", cfg.enabled)
                    .putBoolean("privacyMode", cfg.privacyMode)
                    .putBoolean("hideAppName", cfg.hideAppName)
                    .putInt("durationSec", cfg.durationSec)
                    .apply();
        } catch (RuntimeException ignored) { }
        syncEffectiveNotifConfig(pushToPhone);
    }

    private void syncEffectiveNotifConfig(boolean pushToPhone) {
        NotifConfig eff = effectiveNotifConfig();
        if (notifOverlay != null) notifOverlay.updatePrivacyVisual(eff.privacyMode);
        if (pushToPhone) {
            Link l = active;
            if (l != null) l.send(TYPE_NOTIF_CONFIG, ids.incrementAndGet(), eff.toJson());
        }
        final Intent state = new Intent(ACTION_NOTIF_STATE)
                .putExtra(EXTRA_NOTIF_CONFIG_JSON, eff.toJson());
        main.post(new Runnable() { public void run() { if (!stopped) sendBroadcast(state); } });
        notifyNotificationsChanged();
    }

    private void recordNotificationLocked(PhoneNotification pn) {
        if (pn == null) return;
        if (!pn.key.isEmpty()) {
            Iterator<PhoneNotification> it = notifHistory.iterator();
            while (it.hasNext()) {
                if (pn.key.equals(it.next().key)) {
                    it.remove();
                    break;
                }
            }
        }
        notifHistory.addFirst(pn);
        while (notifHistory.size() > MAX_NOTIF_HISTORY) notifHistory.removeLast();
        if (unreadNotifCount < MAX_NOTIF_HISTORY) unreadNotifCount++;
    }

    private void notifyNotificationsChanged() {
        post(new Event() { public void deliver(Listener l) { l.onNotificationsChanged(); } });
    }

    private void broadcastNotif(String event, String key, String notifJson, String cfgJson) {
        final Intent i = new Intent(ACTION_NOTIFICATION)
                .putExtra(EXTRA_NOTIF_EVENT, event)
                .putExtra(EXTRA_NOTIF_KEY, key == null ? "" : key)
                .putExtra(EXTRA_NOTIF_JSON, notifJson == null ? "" : notifJson)
                .putExtra(EXTRA_NOTIF_CONFIG_JSON, cfgJson == null ? "" : cfgJson);
        main.post(new Runnable() { public void run() { if (!stopped) sendBroadcast(i); } });
    }

    private void triggerTestNotification(boolean dayTone, String pkg, String app, String title, String text, boolean canReply) {
        refreshStockPrivacy();
        NotifConfig cfg = effectiveNotifConfig();
        boolean privacy = cfg.privacyMode;
        boolean hideApp = privacy && cfg.hideAppName;
        String safePkg = pkg == null || pkg.isEmpty() ? "com.kakao.talk" : pkg;
        String safeApp = app == null || app.isEmpty() ? "카카오톡" : app;
        String safeTitle = title == null || title.isEmpty() ? "김민수" : title;
        String safeText = text == null || text.isEmpty() ? "지금 출발했어요! 10분 뒤 도착 예정입니다." : text;
        int sampleAccent = 0xFF2BB79B;
        if ("com.kakao.talk".equals(safePkg)) sampleAccent = 0xFFFEE500;
        else if ("com.samsung.android.messaging".equals(safePkg) || "com.google.android.apps.messaging".equals(safePkg)) sampleAccent = 0xFF3A8BFF;
        else if ("com.towneers.www".equals(safePkg)) sampleAccent = 0xFFFF6F0F;
        PhoneNotification sample = new PhoneNotification(
                "car_test:" + System.currentTimeMillis(),
                safePkg,
                hideApp ? "" : safeApp,
                privacy ? "" : safeTitle,
                privacy ? "" : safeText,
                System.currentTimeMillis(),
                privacy,
                hideApp ? 0xFF2BB79B : sampleAccent,
                !privacy && canReply);
        synchronized (this) {
            recordNotificationLocked(sample);
        }
        notifyNotificationsChanged();
        if (notifOverlay != null) notifOverlay.show(sample, cfg, dayTone);
    }

    public synchronized void onDestroy() {
        stopped = true;
        closeAudio(audioLink);
        if (instance == this) instance = null;
        if (stockPrivacy != null) stockPrivacy.stop();
        if (notifOverlay != null) notifOverlay.destroy();
        primaryListener = null;
        listeners.clear();
        closeQuietly(radio);
        closeQuietly(dev);
        closeQuietly(offer);
        if (active != null) closeQuietly(active.socket);
        if (bt != null) closeQuietly(bt.socket);
        clock.shutdownNow();
        super.onDestroy();
    }
}
