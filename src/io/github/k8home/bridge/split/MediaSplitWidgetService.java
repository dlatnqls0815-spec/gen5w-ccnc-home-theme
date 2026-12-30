package io.github.k8home.bridge.split;

import android.app.PendingIntent;
import android.app.Service;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Message;
import android.os.Messenger;
import android.os.RemoteException;
import android.os.SystemClock;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.util.Log;
import android.util.TypedValue;
import android.view.View;
import android.widget.RemoteViews;
import android.widget.Toast;
import io.github.k8home.bridge.net.CarBridgeContract;
import io.github.k8home.R;
import io.github.k8home.bridge.core.BridgeModels;
import io.github.k8home.bridge.net.CarBridgeService;
import io.github.k8home.bridge.core.ArtDecodePool;
import io.github.k8home.bridge.core.K8LocalLyricsStore;
import io.github.k8home.bridge.core.LrcParser;
import io.github.k8home.bridge.core.LyricRows;
import io.github.k8home.bridge.core.VinylPalette;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * HMG Custom Split external widget provider (Blackr WidgetProtocol v1: SUBSCRIBE=1, UNSUBSCRIBE=2, FRAME=3).
 *
 * Renders an interactive 4-row app picker / music browser / queue + mini player directly inside the stock navigation
 * split panel (522px / 540px / 616px) using lightweight native RemoteViews (no large bitmaps, no WebView).
 */
public final class MediaSplitWidgetService extends Service implements CarBridgeContract.Listener {
    public static final int MSG_SUBSCRIBE = 1;
    public static final int MSG_UNSUBSCRIBE = 2;
    public static final int MSG_FRAME = 3;

    static final String ACTION_CLICK = "io.github.k8home.bridge.SPLIT_CLICK";
    static final String EXTRA_CMD = "cmd";
    private static final int PAGE_SIZE = 4;
    static final int MODE_LIST = 0, MODE_PLAYER = 1, MODE_LYRICS = 2;
    private static final String PREFS = "split_widget_ui";
    private int viewMode;
    private long positionAnchor;
    private long pendingSeekTargetMs = -1L;
    private long pendingSeekAnchorElapsed;
    private long pendingSeekUntilElapsed;
    private String pendingSeekTrackKey = "";
    private K8LocalLyricsStore lyricsStore;
    private String lyricsKey = "";
    private String rawSyncedLrc = "";
    private int lyricsRev;
    private int lastSentLyricsRev = -1;
    private boolean hasWordTimings;
    private List<LrcParser.Line> lines = Collections.emptyList();
    private String lyricMessage = "재생 중인 곡 없음";
    private boolean lookupPending;
    private boolean ticking;
    /** When the next tick is due, and how often ticks came too late lately. */
    private long tickDue;
    private final long[] lateAt = new long[5];
    private int lateTicks;
    /** The car is too busy for letter by letter: whole lines until the next song. */
    private boolean wholeLines;
    private static final long MIN_TICK_MS = 50L, LATE_MS = 150L, LATE_WINDOW_MS = 10000L;
    private final java.util.Set<String> upgradeTried = new java.util.HashSet<String>();
    private final SharedPreferences.OnSharedPreferenceChangeListener offsetListener =
            new SharedPreferences.OnSharedPreferenceChangeListener() {
                @Override public void onSharedPreferenceChanged(SharedPreferences sp, String key) {
                    if (viewMode != MODE_LIST) schedulePush();
                }
            };

    static final class Player {
        static int mode(int current, String cmd) {
            if ("mode_list".equals(cmd)) return MODE_LIST;
            if ("mode_player".equals(cmd)) return MODE_PLAYER;
            if ("mode_lyrics".equals(cmd)) return MODE_LYRICS;
            if ("toggle_art_lyrics".equals(cmd) && current != MODE_LIST)
                return current == MODE_LYRICS ? MODE_PLAYER : MODE_LYRICS;
            return current;
        }

        static boolean shouldTick(boolean subscribed, int mode, BridgeModels.NowPlaying np) {
            return subscribed && mode != MODE_LIST && np != null && np.playing;
        }

        static long position(BridgeModels.NowPlaying np, long elapsed) {
            if (np == null) return 0;
            long pos = np.posMs + (np.playing ? Math.max(0, elapsed) : 0);
            return np.durMs > 0 ? Math.min(pos, np.durMs) : pos;
        }

        static long seekSlotTarget(long durMs, int slot, int slots) {
            if (durMs <= 0L || slots <= 1) return 0L;
            int clamped = Math.max(0, Math.min(slots - 1, slot));
            if (clamped == 0) return 0L;
            if (clamped == slots - 1) return (durMs * 95L) / 100L;
            return (durMs * clamped) / (slots - 1);
        }

        /** Time until the picture changes: the next letter, line or second. Nothing is sent in between. */
        static long untilChange(List<LrcParser.Line> lines, long pos, long offset, boolean wholeLines) {
            int active = LrcParser.activeIndex(lines, pos + offset);
            long time = pos + offset;
            long wait = 1000L - pos % 1000L;
            if (active + 1 < lines.size()) wait = Math.min(wait, lines.get(active + 1).timeMs - time);
            // Lines without word times are painted whole, see karaoke().
            if (!wholeLines && active >= 0 && !lines.get(active).words.isEmpty())
                wait = Math.min(wait, nextLetterAt(lines.get(active).words,
                        LrcParser.highlightCharCount(lines, active, time), time) - time);
            return Math.max(1L, wait);
        }

        /** When letter lit + 1 lights up: LrcParser.charProgress() reaches lit + 0.5 and is rounded up. */
        private static long nextLetterAt(List<LrcParser.Word> words, int lit, long time) {
            long from = time;
            for (int i = 0; i < words.size(); i++) {
                LrcParser.Word w = words.get(i);
                if (time >= w.endMs) continue;
                if (w.charStart > lit) return Math.max(from, w.startMs);
                if (w.charEnd > lit) {
                    double part = (lit + 0.5 - w.charStart) / (w.charEnd - w.charStart);
                    return Math.max(from, w.startMs + (long) (part * (w.endMs - w.startMs)) + 1L);
                }
                from = Math.max(from, w.endMs);
            }
            return Long.MAX_VALUE;
        }

        static CharSequence karaoke(List<LrcParser.Line> lines, int index, long time, boolean dark) {
            return karaoke(lines, index, time, dark, false);
        }

        static CharSequence karaoke(List<LrcParser.Line> lines, int index, long time, boolean dark, boolean wholeLine) {
            return karaoke(lines, index, time, dark, wholeLine, null);
        }

        /** shown: the same letters with line breaks in place of spaces, or null. */
        static CharSequence karaoke(List<LrcParser.Line> lines, int index, long time, boolean dark, boolean wholeLine, String shown) {
            if (index < 0 || index >= lines.size()) return "";
            LrcParser.Line line = lines.get(index);
            String text = shown != null && shown.length() == line.text.length() ? shown : line.text;
            // White only, like the full-screen lyrics and the theme's own split: sung white, the rest grey.
            int sungColor = 0xFFFFFFFF;
            int unsungColor = dark ? 0xFF939599 : 0xFFC4C1BC;
            SpannableStringBuilder result = new SpannableStringBuilder(text);
            // Option A: line-only lyrics without word timestamps -> clean full-line highlight
            if (wholeLine || line.words.isEmpty()) {
                if (!text.isEmpty()) result.setSpan(new ForegroundColorSpan(sungColor),
                        0, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                return result;
            }
            int split = LrcParser.highlightCharCount(lines, index, time);
            if (split < text.length() && Character.isLowSurrogate(text.charAt(split)) && split > 0) split--;
            if (split > 0) result.setSpan(new ForegroundColorSpan(sungColor),
                    0, split, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            if (split < text.length()) result.setSpan(new ForegroundColorSpan(unsungColor),
                    split, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            return result;
        }
    }

    private static volatile MediaSplitWidgetService activeInstance;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ArtDecodePool thumbs = ArtDecodePool.shared();
    private final ArtDecodePool.Callback thumbReady = new ArtDecodePool.Callback() {
        public void onDecoded(String hash, Bitmap bitmap) { schedulePush(); }
    };

    /** Buttons never change what they do, and every new PendingIntent is a call to the system server. */
    private static final int MAX_CLICKS = 96;
    private final Map<String, PendingIntent> clicks = new LinkedHashMap<String, PendingIntent>(64, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, PendingIntent> eldest) {
            return size() > MAX_CLICKS;
        }
    };

    private final CarBridgeService.StageVisibilityListener stageListener = new CarBridgeService.StageVisibilityListener() {
        @Override public void onStageVisibilityChanged(boolean visible) {
            if (!visible) forgetSentFrame();   // send everything once, whatever changed underneath
            syncTimer();
            schedulePush();
        }
    };

    private CarBridgeContract.Actions bridge;
    private boolean bridgeBound;

    private Messenger client;
    private String token;
    private boolean dark = true;
    private boolean hostSupportsNativeKaraoke;
    private int lastFullLayout;
    private int lastFullPalette = -1;
    private String lastFullArtHash = "";
    private String lastFullToken = "";
    private int lastTickActive = -2;
    private int lastTickSplit = -2;
    private long lastTickSec = -1L;

    private boolean connected;
    private String transport = CarBridgeContract.TRANSPORT_NONE;
    private final List<BridgeModels.AppEntry> apps = new ArrayList<BridgeModels.AppEntry>();
    private String selectedPkg = "";
    private boolean showQueue;
    private final List<Crumb> stack = new ArrayList<Crumb>();
    private final List<BridgeModels.BrowseItem> browseItems = new ArrayList<BridgeModels.BrowseItem>();
    private BridgeModels.QueueList queueList = new BridgeModels.QueueList("", -1L, Collections.<BridgeModels.QueueEntry>emptyList());
    private BridgeModels.NowPlaying nowPlaying;
    private boolean browseLoading;
    private String browseError = "";
    private final Pages pages = new Pages();

    // Opening the picker must not lose the current folder or music page.
    static final class Pages {
        boolean showAppPicker;
        int musicPage;
        int appPage;

        void toggle() {
            showAppPicker = !showAppPicker;
            appPage = 0;
        }

        void reset() {
            showAppPicker = false;
            musicPage = 0;
            appPage = 0;
        }

        int move(int delta, int count) {
            int current = showAppPicker ? appPage : musicPage;
            int index = Math.max(0, Math.min(current + delta, (count - 1) / PAGE_SIZE));
            if (showAppPicker) appPage = index;
            else musicPage = index;
            return index;
        }

        static boolean queueOnly(BridgeModels.AppEntry app) {
            return !app.canBrowse && app.hasQueue;
        }
    }

    private boolean pushScheduled;
    private final List<String> visibleArt = new ArrayList<>(PAGE_SIZE + 1);

    private static final class Crumb {
        final String id, title;
        Crumb(String id, String title) { this.id = id; this.title = title; }
    }

    private static final int[] ROW_IDS = { R.id.sw_row_0, R.id.sw_row_1, R.id.sw_row_2, R.id.sw_row_3 };
    private static final int[] ART_IDS = { R.id.sw_art_0, R.id.sw_art_1, R.id.sw_art_2, R.id.sw_art_3 };
    private static final int[] TITLE_IDS = { R.id.sw_title_0, R.id.sw_title_1, R.id.sw_title_2, R.id.sw_title_3 };
    private static final int[] SUB_IDS = { R.id.sw_sub_0, R.id.sw_sub_1, R.id.sw_sub_2, R.id.sw_sub_3 };
    private static final int[] TRAIL_IDS = { R.id.sw_trail_0, R.id.sw_trail_1, R.id.sw_trail_2, R.id.sw_trail_3 };
    private static final int[] LYRIC_IDS = { R.id.sw_p_lyr_0, R.id.sw_p_lyr_1, R.id.sw_p_lyr_2,
            R.id.sw_p_lyr_3, R.id.sw_p_lyr_4 };
    /** Room under cover, title and artist on the album tab. */
    private static final int MINI_LYRIC_PX = 76;
    private static final int[] SEEK_IDS = {
        R.id.sw_p_seek_0, R.id.sw_p_seek_1, R.id.sw_p_seek_2, R.id.sw_p_seek_3,
        R.id.sw_p_seek_4, R.id.sw_p_seek_5, R.id.sw_p_seek_6, R.id.sw_p_seek_7,
        R.id.sw_p_seek_8, R.id.sw_p_seek_9, R.id.sw_p_seek_10, R.id.sw_p_seek_11
    };

    private final ServiceConnection bridgeConn = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName name, IBinder binder) {
            if (binder instanceof CarBridgeContract.Actions) {
                bridge = (CarBridgeContract.Actions) binder;
                bridge.addListener(MediaSplitWidgetService.this);
                syncFromBridge();
            }
        }
        @Override public void onServiceDisconnected(ComponentName name) {
            bridge = null;
            onConnectionChanged(false, CarBridgeContract.TRANSPORT_NONE, "");
        }
    };

    private final Messenger incoming = new Messenger(new Handler(Looper.getMainLooper()) {
        @Override public boolean sendMessageAtTime(Message msg, long when) {
            int uid = Binder.getCallingUid();
            if (uid == android.os.Process.myUid()) return super.sendMessageAtTime(msg, when);
            String[] callers = getPackageManager().getPackagesForUid(uid);
            if (callers != null) {
                for (String pkg : callers) {
                    if ("com.mobis.splitscreen.right".equals(pkg)
                            || "kr.blackr.customsplit".equals(pkg)
                            || "io.github.k8home".equals(pkg)
                            || "io.github.k8widgettest".equals(pkg)) {
                        return super.sendMessageAtTime(msg, when);
                    }
                }
            }
            return false;
        }

        @Override public void handleMessage(Message msg) {
            Bundle b = msg.getData();
            String id = b.getString("instance");
            if (id == null || id.isEmpty()) return;
            if (msg.what == MSG_UNSUBSCRIBE && id.equals(token)) {
                closeClient();
                return;
            }
            if (msg.what != MSG_SUBSCRIBE || msg.replyTo == null || b.getInt("version") != 1) return;
            client = msg.replyTo;
            token = id;
            dark = !"light".equals(b.getString("theme"));
            hostSupportsNativeKaraoke = b.getBoolean("supports_native_karaoke", false);
            forgetSentFrame();
            clicks.clear();
            ensureBridgeBound();
            if (bridge != null && bridge.isConnected()) {
                BridgeModels.NowPlaying fresh = bridge.getNowPlaying();
                if (fresh != null) {
                    nowPlaying = fresh;
                    positionAnchor = SystemClock.elapsedRealtime();
                }
                bridge.sendControl("syncPos", "", 0L);
            }
            syncTimer();
            schedulePush();
        }
    });

    private final Runnable pushTask = new Runnable() {
        @Override public void run() {
            pushScheduled = false;
            if (!covered()) pushFrameNow();
        }
    };

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            ticking = false;
            if (covered() || !Player.shouldTick(client != null, viewMode, nowPlaying)) return;
            noteLateness(SystemClock.elapsedRealtime() - tickDue);
            if (!pushScheduled) pushTickFrame();
            syncTimer();
        }
    };

    private void noteLateness(long late) {
        if (wholeLines || !hasWordTimings || late <= LATE_MS) return;
        long now = SystemClock.elapsedRealtime();
        lateAt[lateTicks++ % lateAt.length] = now;
        // Five late ticks within ten seconds; a single hiccup now and then is fine.
        if (lateTicks >= lateAt.length && now - lateAt[lateTicks % lateAt.length] <= LATE_WINDOW_MS) {
            Log.i("MediaBridge", "split lyrics: car is busy, whole lines for this song");
            wholeLines = true;
        }
    }

    /**
     * The full-screen stage hides the split: nothing is sent until it goes away. A new host still gets its first
     * frame, otherwise it reports the widget as not answering.
     */
    private boolean covered() {
        return CarBridgeService.stageVisible && token != null && token.equals(lastFullToken);
    }

    private void forgetSentFrame() {
        lastFullLayout = 0;
        lastFullPalette = -1;
        lastFullToken = "";
        lastSentLyricsRev = -1;
        lastTickActive = -2;
        lastTickSplit = -2;
        lastTickSec = -1L;
    }

    /** One tick exactly when something visible changes; hosts with their own lyrics view only need the seconds. */
    private void syncTimer() {
        ui.removeCallbacks(tick);
        ticking = !covered() && Player.shouldTick(client != null, viewMode, nowPlaying);
        if (!ticking) return;
        long pos = currentPositionMs();
        long wait = Math.max(MIN_TICK_MS, Player.untilChange(hostSupportsNativeKaraoke
                ? Collections.<LrcParser.Line>emptyList() : lines, pos,
                lyricsStore == null ? 0 : lyricsStore.getOffsetMs(lyricsKey), wholeLines));
        tickDue = SystemClock.elapsedRealtime() + wait;
        ui.postDelayed(tick, wait);
    }

    @Override public void onCreate() {
        super.onCreate();
        lyricsStore = K8LocalLyricsStore.shared(this);
        lyricsStore.registerOffsetListener(offsetListener);
        viewMode = getSharedPreferences(PREFS, MODE_PRIVATE).getInt("mode", MODE_LIST);
        if (viewMode < MODE_LIST || viewMode > MODE_LYRICS) viewMode = MODE_LIST;
        activeInstance = this;
        CarBridgeService.addStageVisibilityListener(stageListener);
        ensureBridgeBound();
    }

    @Override public IBinder onBind(Intent intent) {
        return incoming.getBinder();
    }

    @Override public void onDestroy() {
        if (activeInstance == this) activeInstance = null;
        CarBridgeService.removeStageVisibilityListener(stageListener);
        ui.removeCallbacks(browseTimeout);
        closeClient();
        if (bridge != null) {
            bridge.removeListener(this);
            bridge = null;
        }
        if (bridgeBound) {
            try { unbindService(bridgeConn); } catch (RuntimeException ignored) { }
            bridgeBound = false;
        }
        // Cover pool and lyrics store belong to the whole process: only let go of our callbacks.
        thumbs.cancelCallback(thumbReady);
        if (lyricsStore != null) {
            lyricsStore.unregisterOffsetListener(offsetListener);
            lyricsStore = null;
        }
        super.onDestroy();
    }

    private void ensureBridgeBound() {
        if (bridgeBound) return;
        Intent svc = new Intent(this, CarBridgeService.class);
        try { startService(svc); } catch (RuntimeException ignored) { }
        bridgeBound = bindService(svc, bridgeConn, Context.BIND_AUTO_CREATE);
    }

    private void closeClient() {
        ui.removeCallbacks(pushTask);
        pushScheduled = false;
        client = null;
        hostSupportsNativeKaraoke = false;
        lastFullLayout = 0;
        lastFullPalette = -1;
        lastFullToken = "";
        lastSentLyricsRev = -1;
        syncTimer();
        token = null;
    }

    private void syncFromBridge() {
        if (bridge == null) return;
        connected = bridge.isConnected();
        transport = bridge.getTransport();
        List<BridgeModels.AppEntry> a = bridge.getApps();
        if (a != null && !a.isEmpty()) onAppsUpdated(a);
        BridgeModels.NowPlaying np = bridge.getNowPlaying();
        onNowPlaying(np);
        BridgeModels.QueueList q = bridge.getQueue();
        if (q != null) queueList = q;
        schedulePush();
    }

    // ── Click handling from SplitWidgetReceiver ────────────────────────────────

    static void dispatchClick(Context ctx, String cmd) {
        if ("open_full".equals(cmd)) {
            Intent open = new Intent()
                .setClassName(ctx, "com.android.launcher3.view.Launcher")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra("io.github.k8home.extra.OPEN_MEDIA_BRIDGE", true);
            try { ctx.startActivity(open); } catch (RuntimeException ignored) { }
            return;
        }
        final MediaSplitWidgetService inst = activeInstance;
        if (inst != null) {
            inst.ui.post(new Runnable() {
                @Override public void run() { inst.handleCommand(cmd); }
            });
        }
    }

    private void handleCommand(String cmd) {
        if (cmd == null || cmd.isEmpty()) return;
        int next = Player.mode(viewMode, cmd);
        if (next != viewMode) {
            viewMode = next;
            pages.showAppPicker = false;
            getSharedPreferences(PREFS, MODE_PRIVATE).edit().putInt("mode", next).apply();
            syncTimer();
            schedulePush();
        } else if ("like".equals(cmd) || "shuffle".equals(cmd) || "repeat".equals(cmd)) {
            BridgeModels.NowPlaying np = nowPlaying;
            if (bridge == null || !connected || np == null || np.pkg.isEmpty()) return;
            long value = 0;
            if ("shuffle".equals(cmd)) value = np.shuffle == 0 ? 1 : 0;
            if ("repeat".equals(cmd)) value = np.repeat == 0 ? 2 : np.repeat == 2 ? 1 : 0;
            toggledAt = SystemClock.elapsedRealtime();
            bridge.sendControl(cmd, np.pkg, value);
        } else if ("app_picker".equals(cmd)) {
            pages.toggle();
            schedulePush();
        } else if (cmd.startsWith("pick:")) {
            if (!pages.showAppPicker || bridge == null || !connected) return;
            String pkg = cmd.substring(5);
            for (BridgeModels.AppEntry app : apps) {
                if (app.pkg.equals(pkg)) {
                    selectApp(app, true);
                    return;
                }
            }
        } else if ("tab_browse".equals(cmd)) {
            pages.reset();
            showQueue = false;
            if (browseItems.isEmpty() && !browseLoading && !selectedPkg.isEmpty()) openRoot(selectedPkg);
            schedulePush();
        } else if ("tab_queue".equals(cmd)) {
            pages.reset();
            showQueue = true;
            if (bridge != null && connected && !selectedPkg.isEmpty())
                bridge.sendControl("selectApp", selectedPkg, 0L);
            schedulePush();
        } else if ("back".equals(cmd)) {
            if (!pages.showAppPicker && !showQueue && stack.size() > 1) {
                stack.remove(stack.size() - 1);
                pages.musicPage = 0;
                requestCurrentFolder();
            }
        } else if ("page_prev".equals(cmd) || "page_next".equals(cmd)) {
            pages.move("page_next".equals(cmd) ? 1 : -1, currentItemCount());
            schedulePush();
        } else if ("skip_back".equals(cmd) || "skip_forward".equals(cmd)) {
            BridgeModels.NowPlaying np = nowPlaying;
            if (bridge == null || !connected || np == null || np.pkg.isEmpty() || np.durMs <= 0L) return;
            performSeek(np, currentPositionMs() + ("skip_back".equals(cmd) ? -10000L : 10000L));
        } else if (cmd.startsWith("seek_slot:")) {
            BridgeModels.NowPlaying np = nowPlaying;
            if (bridge == null || !connected || np == null || np.pkg.isEmpty() || np.durMs <= 0L) return;
            try {
                int slot = Integer.parseInt(cmd.substring(10));
                performSeek(np, Player.seekSlotTarget(np.durMs, slot, SEEK_IDS.length));
            } catch (NumberFormatException ignored) { }
        } else if ("prev".equals(cmd) || "toggle".equals(cmd) || "next".equals(cmd)) {
            if (bridge != null && connected) {
                String pkg = nowPlaying != null && !nowPlaying.pkg.isEmpty() ? nowPlaying.pkg : selectedPkg;
                bridge.sendControl(cmd, pkg, 0L);
            }
        } else if (cmd.startsWith("row_")) {
            try {
                int slot = Integer.parseInt(cmd.substring(4));
                if (!pages.showAppPicker && slot >= 0 && slot < PAGE_SIZE)
                    onRowTapped(pages.musicPage * PAGE_SIZE + slot);
            } catch (NumberFormatException ignored) { }
        }
    }

    private void selectApp(BridgeModels.AppEntry app, boolean notifyPhone) {
        pages.reset();
        selectedPkg = app.pkg;
        stack.clear();
        browseItems.clear();
        browseLoading = false;
        browseError = "";
        showQueue = Pages.queueOnly(app);
        if (notifyPhone && bridge != null && connected)
            bridge.sendControl("selectApp", selectedPkg, 0L);
        if (showQueue) schedulePush();
        else openRoot(selectedPkg);
    }

    private void openRoot(String pkg) {
        stack.clear();
        stack.add(new Crumb("", appLabel(pkg)));
        pages.musicPage = 0;
        requestCurrentFolder();
    }

    private void requestCurrentFolder() {
        if (bridge == null || !connected || selectedPkg.isEmpty()) {
            schedulePush();
            return;
        }
        Crumb top = stack.isEmpty() ? new Crumb("", appLabel(selectedPkg)) : stack.get(stack.size() - 1);
        browseLoading = true;
        browseError = "";
        browseItems.clear();
        schedulePush();
        ui.removeCallbacks(browseTimeout);
        ui.postDelayed(browseTimeout, 12000L);
        bridge.requestBrowse(selectedPkg, top.id, 0, 80);
    }

    /** 답이 끝내 안 오면 '불러오는 중'에 갇히지 않게 한다. */
    private final Runnable browseTimeout = new Runnable() {
        @Override public void run() {
            if (!browseLoading) return;
            browseLoading = false;
            browseError = "목록을 받지 못했습니다.\n[탐색]을 다시 눌러 주세요.";
            if (!showQueue) schedulePush();
        }
    };

    private void onRowTapped(int index) {
        if (bridge == null || !connected) return;
        if (showQueue) {
            if (index < 0 || index >= currentItemCount()) return;
            BridgeModels.QueueEntry qe = queueList.items.get(index);
            String pkg = !queueList.pkg.isEmpty() ? queueList.pkg : selectedPkg;
            bridge.playItem(pkg, qe.mediaId, qe.queueId);
        } else {
            if (index < 0 || index >= browseItems.size()) return;
            BridgeModels.BrowseItem item = browseItems.get(index);
            if (item.browsable && !item.playable) {
                stack.add(new Crumb(item.mediaId, item.title));
                pages.musicPage = 0;
                requestCurrentFolder();
            } else if (item.playable) {
                bridge.playItem(selectedPkg, item.mediaId, -1L);
            } else if (item.browsable) {
                stack.add(new Crumb(item.mediaId, item.title));
                pages.musicPage = 0;
                requestCurrentFolder();
            }
        }
    }

    // ── CarBridgeContract.Listener ─────────────────────────────────────────────

    @Override public void onConnectionChanged(boolean c, String t, String dev) {
        connected = c;
        transport = t;
        if (!c) {
            pages.reset();
            apps.clear();
            selectedPkg = "";
            stack.clear();
            browseItems.clear();
            browseLoading = false;
            nowPlaying = null;
            positionAnchor = 0L;
            clearPendingSeek();
            resetLyrics("");
            upgradeTried.clear();
            syncTimer();
            queueList = null;
            thumbs.cancelCallback(thumbReady);
            ui.removeCallbacks(browseTimeout);
        } else if (browseLoading) {
            // 블루투스→와이파이로 길이 바뀌면 옛 길로 오던 답은 버려진다: 다시 청한다.
            requestCurrentFolder();
        }
        schedulePush();
    }

    @Override public void onAppsUpdated(List<BridgeModels.AppEntry> updated) {
        apps.clear();
        if (updated != null) apps.addAll(updated);
        Collections.sort(apps, new Comparator<BridgeModels.AppEntry>() {
            @Override public int compare(BridgeModels.AppEntry a, BridgeModels.AppEntry b) {
                int r = BridgeModels.priorityRank(a.pkg) - BridgeModels.priorityRank(b.pkg);
                return r != 0 ? r : a.label.compareToIgnoreCase(b.label);
            }
        });
        BridgeModels.AppEntry preferred = null;
        boolean found = false;
        for (BridgeModels.AppEntry app : apps) {
            if (app.pkg.equals(selectedPkg)) found = true;
            if (preferred == null || app.active) preferred = app;
        }
        if (apps.isEmpty()) {
            selectedPkg = "";
            showQueue = false;
            browseError = "";
            stack.clear();
            browseItems.clear();
            browseLoading = false;
        } else if (!found) {
            selectApp(preferred, false);
        }
        schedulePush();
    }

    private static boolean sameTrackUi(BridgeModels.NowPlaying a, BridgeModels.NowPlaying b) {
        if (a == b) return true;
        if (a == null || b == null) return false;
        return a.pkg.equals(b.pkg) && a.appLabel.equals(b.appLabel) && a.title.equals(b.title) && a.artist.equals(b.artist)
            && a.artHash.equals(b.artHash) && a.playing == b.playing && a.durMs == b.durMs
            && a.liked == b.liked && a.canLike == b.canLike && a.likeLabel.equals(b.likeLabel)
            && a.shuffle == b.shuffle && a.repeat == b.repeat;
    }

    private void resetLyrics(String key) {
        lyricsKey = key;
        rawSyncedLrc = "";
        hasWordTimings = false;
        wholeLines = false;
        lateTicks = 0;
        lyricsRev++;
        lines = Collections.emptyList();
        lookupPending = !key.isEmpty();
        lyricMessage = lookupPending ? "가사를 불러오는 중…" : "재생 중인 곡 없음";
    }

    private static String trackKey(BridgeModels.NowPlaying np) {
        return np == null ? "" : (np.pkg + "\n" + np.title + "\n" + np.artist);
    }

    private void clearPendingSeek() {
        pendingSeekTargetMs = -1L;
        pendingSeekUntilElapsed = 0L;
        pendingSeekTrackKey = "";
    }

    private boolean hasActivePendingSeek(BridgeModels.NowPlaying np, long nowElapsed) {
        if (pendingSeekTargetMs < 0L || np == null) return false;
        if (nowElapsed >= pendingSeekUntilElapsed || !trackKey(np).equals(pendingSeekTrackKey)) {
            clearPendingSeek();
            return false;
        }
        return true;
    }

    private long currentPositionMs() {
        BridgeModels.NowPlaying np = nowPlaying;
        if (np == null) return 0L;
        long now = SystemClock.elapsedRealtime();
        if (hasActivePendingSeek(np, now)) {
            long pos = pendingSeekTargetMs + (np.playing ? Math.max(0L, now - pendingSeekAnchorElapsed) : 0L);
            return np.durMs > 0L ? Math.min(pos, np.durMs) : pos;
        }
        return Player.position(np, now - positionAnchor);
    }

    private void performSeek(BridgeModels.NowPlaying np, long target) {
        long clamped = Math.max(0L, np.durMs > 0L ? Math.min(np.durMs, target) : target);
        long now = SystemClock.elapsedRealtime();
        pendingSeekTargetMs = clamped;
        pendingSeekAnchorElapsed = now;
        pendingSeekUntilElapsed = now + 2200L;
        pendingSeekTrackKey = trackKey(np);
        lastTickSec = -1L;
        lastTickActive = -2;
        lastTickSplit = -2;
        bridge.sendControl("seekTo", np.pkg, clamped);
        if (!pushScheduled) pushTickFrame();
        syncTimer();
    }

    @Override public void onNowPlaying(BridgeModels.NowPlaying np) {
        BridgeModels.NowPlaying prev = nowPlaying;
        long nowElapsed = SystemClock.elapsedRealtime();
        if (np == null) {
            clearPendingSeek();
        } else if (pendingSeekTargetMs >= 0L) {
            if (!trackKey(np).equals(pendingSeekTrackKey) || nowElapsed >= pendingSeekUntilElapsed) {
                clearPendingSeek();
            } else {
                long expectedPending = pendingSeekTargetMs
                    + (np.playing ? Math.max(0L, nowElapsed - pendingSeekAnchorElapsed) : 0L);
                if (Math.abs(np.posMs - expectedPending) <= 2500L) {
                    clearPendingSeek();
                }
            }
        }
        nowPlaying = np;
        positionAnchor = nowElapsed;
        boolean posOnly = np != null && sameTrackUi(prev, np);
        String key = np == null || np.title.trim().isEmpty() ? "" : K8LocalLyricsStore.keyFor(np.title, np.artist);
        if (!key.equals(lyricsKey)) {
            resetLyrics(key);
            if (lookupPending) loadLyrics(np);
            posOnly = false;
        }
        if (!posOnly) schedulePush();
        else if (viewMode != MODE_LIST && !pushScheduled) pushTickFrame();   // the list shows no position
        syncTimer();
    }

    private void loadLyrics(final BridgeModels.NowPlaying np) {
        BridgeModels.LyricsResp cached = bridge == null ? null : bridge.getCachedLyrics(lyricsKey);
        if (cached != null && cached.found) {
            applyLyrics(cached);
            maybeUpgradeLyrics(lyricsKey, np, cached);
            return;
        }
        lyricsStore.lookupAsync(np.title, np.artist, new K8LocalLyricsStore.LookupCallback() {
            @Override public void onResult(String key, BridgeModels.LyricsResp local) {
                if (lyricsStore == null || !lookupPending || !key.equals(lyricsKey)) return;
                if (local != null && local.found) {
                    applyLyrics(local);
                    maybeUpgradeLyrics(key, np, local);
                } else if (bridge != null && connected) {
                    bridge.requestLyrics(np.title, np.artist, np.durMs, false);
                } else {
                    applyLyrics(null);
                }
            }
        });
    }

    private void maybeUpgradeLyrics(String key, BridgeModels.NowPlaying np, BridgeModels.LyricsResp current) {
        if (bridge == null || !connected || current == null) return;
        if (LrcParser.hasWordTimings(current.syncedLrc)) return;
        if (upgradeTried.add(key)) {
            bridge.requestLyrics(np.title, np.artist, np.durMs, true);
        }
    }

    private void applyLyrics(BridgeModels.LyricsResp resp) {
        lookupPending = false;
        rawSyncedLrc = (resp != null && resp.found) ? resp.syncedLrc : "";
        lines = LrcParser.parseCached(rawSyncedLrc);
        hasWordTimings = false;
        for (int i = 0; i < lines.size(); i++) {
            if (!lines.get(i).words.isEmpty()) { hasWordTimings = true; break; }
        }
        lyricsRev++;
        lyricMessage = resp != null && resp.found && !resp.plain.trim().isEmpty()
                ? resp.plain.trim() : "표시할 가사가 없습니다";
        syncTimer();
        if (viewMode != MODE_LIST) schedulePush();
    }

    @Override public void onQueueUpdated(BridgeModels.QueueList queue) {
        queueList = queue == null
            ? new BridgeModels.QueueList("", -1L, Collections.<BridgeModels.QueueEntry>emptyList())
            : queue;
        if (showQueue) schedulePush();
    }

    @Override public void onBrowseResult(BridgeModels.BrowseResp resp) {
        if (resp == null) return;
        if (!resp.pkg.equals(selectedPkg) || stack.isEmpty()
                || !stack.get(stack.size() - 1).id.equals(resp.parentId)) return;
        browseLoading = false;
        ui.removeCallbacks(browseTimeout);
        browseItems.clear();
        pages.musicPage = 0;
        if (resp.ok) {
            browseError = "";
            if (!resp.items.isEmpty()) {
                browseItems.addAll(resp.items);
            } else if (resp.hasSections()) {
                for (BridgeModels.BrowseSection s : resp.sections) {
                    browseItems.addAll(s.items);
                }
            }
            if (!resp.parentTitle.isEmpty() && !stack.isEmpty()) {
                Crumb top = stack.get(stack.size() - 1);
                if (top.id.equals(resp.parentId)) stack.set(stack.size() - 1, new Crumb(top.id, resp.parentTitle));
            }
        } else {
            browseError = resp.error.isEmpty() ? "이 앱은 외부 탐색이 제한됩니다.\n[대기열] 탭을 이용해 주세요." : resp.error;
        }
        if (!showQueue) schedulePush();
    }

    @Override public void onLyricsLoaded(BridgeModels.LyricsResp resp) {
        if (resp == null || lyricsStore == null) return;
        String key = resp.key.isEmpty() ? K8LocalLyricsStore.keyFor(resp.title, resp.artist) : resp.key;
        if (!key.equals(lyricsKey)) return;
        if (resp.found) {
            boolean currentWord = !lines.isEmpty() && !lines.get(0).words.isEmpty();
            if (currentWord && !LrcParser.hasWordTimings(resp.syncedLrc)) return;
            lyricsStore.saveAsync(resp);
            applyLyrics(resp);
        } else if (lookupPending) {
            applyLyrics(resp);
        }
    }

    @Override public void onArtLoaded(String artHash, byte[] jpeg) {
        if (artHash == null || artHash.isEmpty() || jpeg == null || jpeg.length == 0) return;
        if (client != null && !covered() && visibleArt.contains(artHash))
            thumbs.decodeAsync(artHash, jpeg, thumbReady);
    }

    /** Last press on star, shuffle or repeat; only the answer to that is worth a message over the map. */
    private long toggledAt = -TOGGLE_ANSWER_MS;
    private static final long TOGGLE_ANSWER_MS = 4000L;

    @Override public void onNotificationsChanged() { }

    @Override public void onError(String message) {
        if (message == null || message.isEmpty() || CarBridgeService.stageVisible
                || SystemClock.elapsedRealtime() - toggledAt > TOGGLE_ANSWER_MS) return;
        toggledAt = -TOGGLE_ANSWER_MS;
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }

    // ── RemoteViews rendering & IPC push ───────────────────────────────────────

    private void schedulePush() {
        if (client == null || pushScheduled || covered()) return;
        pushScheduled = true;
        ui.postDelayed(pushTask, 60L);
    }

    private void attachKaraokeMeta(Bundle b, String id) {
        b.putInt("karaoke_mode", viewMode);
        b.putBoolean("karaoke_dark", dark);
        if (viewMode == MODE_LIST && !lyricsKey.isEmpty()) return;
        BridgeModels.NowPlaying np = nowPlaying;
        b.putString("karaoke_key", lyricsKey);
        b.putInt("karaoke_rev", lyricsRev);
        if (lyricsRev != lastSentLyricsRev || !id.equals(lastFullToken)) {
            b.putString("karaoke_lrc", lines.isEmpty() ? "" : rawSyncedLrc);
            lastSentLyricsRev = lyricsRev;
        }
        long now = SystemClock.elapsedRealtime();
        boolean usePending = hasActivePendingSeek(np, now);
        b.putLong("karaoke_pos", np == null ? 0L : (usePending ? pendingSeekTargetMs : np.posMs));
        b.putLong("karaoke_dur", np == null ? 0L : np.durMs);
        b.putLong("karaoke_anchor", usePending ? pendingSeekAnchorElapsed : positionAnchor);
        b.putBoolean("karaoke_playing", np != null && np.playing);
        b.putInt("karaoke_offset", lyricsStore == null ? 0 : lyricsStore.getOffsetMs(lyricsKey));
    }

    /**
     * Sends only what changed since the last frame: no cover, no buttons. Every v1 host puts a frame with the same
     * layout onto the view it already shows, so this works for the HMG split module as well.
     */
    private void pushTickFrame() {
        Messenger target = client;
        String id = token;
        if (target == null || id == null || covered()) return;
        int layout = dark ? R.layout.mb_split_widget_player_dark : R.layout.mb_split_widget_player_light;
        BridgeModels.NowPlaying np = nowPlaying;
        String artHash = np == null ? "" : np.artHash;
        if (viewMode == MODE_LIST || layout != lastFullLayout || !id.equals(lastFullToken) || !artHash.equals(lastFullArtHash)
                || currentPalette(np) != lastFullPalette || lyricsRev != lastSentLyricsRev) {
            pushFrameNow();
            return;
        }
        long pos = currentPositionMs();
        long dur = np == null ? 0 : np.durMs;
        long time = pos + lyricsStore.getOffsetMs(lyricsKey);
        int active = LrcParser.activeIndex(lines, time);
        int split = hostSupportsNativeKaraoke || wholeLines || active < 0
                || lines.get(active).words.isEmpty() ? -1 : LrcParser.highlightCharCount(lines, active, time);
        long posSec = pos / 1000L;
        boolean newLine = active != lastTickActive, newLetter = newLine || split != lastTickSplit, newSecond = posSec != lastTickSec;
        if (!newLetter && !newSecond) return;
        lastTickActive = active;
        lastTickSplit = split;
        lastTickSec = posSec;

        RemoteViews rv = new RemoteViews(getPackageName(), layout);
        if (!lines.isEmpty() && newLetter && !hostSupportsNativeKaraoke) {
            if (viewMode == MODE_PLAYER) putMiniLyric(rv, active, time, newLine);
            else rv.setTextViewText(LYRIC_IDS[1], Player.karaoke(lines, active, time, dark, wholeLines, rowsFor(active).text[1]));
        }
        if (!lines.isEmpty() && newLine && viewMode == MODE_LYRICS) putLyricRows(rv, active);
        if (newSecond) {
            rv.setProgressBar(R.id.sw_p_progress, 1000, dur > 0 ? (int) (pos * 1000.0 / dur) : 0, false);
            rv.setTextViewText(R.id.sw_p_pos, pos > 0 ? formatMs(pos) : "0:00");
        }
        Message msg = Message.obtain(null, MSG_FRAME);
        Bundle b = new Bundle();
        b.putString("instance", id);
        b.putInt("version", 1);
        b.putBoolean("delta", true);
        b.putParcelable("remote_views", rv);
        attachKaraokeMeta(b, id);
        msg.setData(b);
        try {
            target.send(msg);
        } catch (RemoteException e) {
            closeClient();
        }
    }

    private LyricRows rows;
    private int rowsActive, rowsRev = -1, rowsMode = -1;

    /** Measured once per line, not per letter. */
    private LyricRows rowsFor(int active) {
        if (rows == null || rowsActive != active || rowsRev != lyricsRev || rowsMode != viewMode) {
            rows = viewMode == MODE_PLAYER ? LyricRows.single(lines.get(Math.max(0, active)).text, 24f, MINI_LYRIC_PX)
                    : LyricRows.plan(lines, active);
            rowsActive = active;
            rowsRev = lyricsRev;
            rowsMode = viewMode;
        }
        return rows;
    }

    private void putMiniLyric(RemoteViews rv, int active, long time, boolean resize) {
        LyricRows r = rowsFor(active);
        if (resize) rv.setTextViewTextSize(R.id.sw_p_mini_lyric, TypedValue.COMPLEX_UNIT_PX, r.size[1]);
        rv.setTextViewText(R.id.sw_p_mini_lyric, Player.karaoke(lines, Math.max(0, active), time, dark, wholeLines, r.text[1]));
    }

    /** Sizes, room and neighbouring lines; the current line's text is sent by the caller. */
    private void putLyricRows(RemoteViews rv, int active) {
        LyricRows r = rowsFor(active);
        for (int i = 0; i < LYRIC_IDS.length; i++) {
            rv.setViewVisibility(LYRIC_IDS[i], r.shown[i] ? View.VISIBLE : View.GONE);
            rv.setTextViewTextSize(LYRIC_IDS[i], TypedValue.COMPLEX_UNIT_PX, r.size[i]);
            rv.setViewPadding(LYRIC_IDS[i], LyricRows.SIDE_PX, r.padY[i], LyricRows.SIDE_PX, r.padY[i]);
            if (i != LyricRows.CURRENT) rv.setTextViewText(LYRIC_IDS[i], r.text[i]);
        }
    }

    private void pushFrameNow() {
        Messenger target = client;
        String id = token;
        if (target == null || id == null) return;
        RemoteViews rv = buildRemoteViews();
        lastFullLayout = rv.getLayoutId();
        lastFullPalette = currentPalette(nowPlaying);
        lastFullToken = id;
        lastFullArtHash = nowPlaying == null ? "" : nowPlaying.artHash;
        lastTickActive = -2;
        lastTickSplit = -2;
        lastTickSec = -1L;
        Message msg = Message.obtain(null, MSG_FRAME);
        Bundle b = new Bundle();
        b.putString("instance", id);
        b.putInt("version", 1);
        b.putBoolean("delta", false);
        b.putParcelable("remote_views", rv);
        attachKaraokeMeta(b, id);
        msg.setData(b);
        try {
            target.send(msg);
        } catch (RemoteException e) {
            closeClient();
        }
    }

    private RemoteViews buildRemoteViews() {
        visibleArt.clear();
        if (viewMode != MODE_LIST) return buildPlayer();
        int layout = dark ? R.layout.mb_split_widget_dark : R.layout.mb_split_widget_light;
        int textPrimary = 0xFFF4F2EF;
        int textSub = dark ? 0xFFA9A7A4 : 0xFFD6D3CE;
        int palette = currentPalette(nowPlaying);
        int accentText = VinylPalette.accent(palette, dark);
        boolean picker = pages.showAppPicker;
        RemoteViews rv = new RemoteViews(getPackageName(), layout);

        rv.setImageViewResource(R.id.sw_p_bg, VinylPalette.background(palette, dark));
        rv.setImageViewResource(R.id.sw_ctrl_play_bg, VinylPalette.play(palette, dark));
        rv.setInt(R.id.sw_ctrl_play, "setColorFilter", iconOnAccent(accentText));
        rv.setInt(R.id.sw_browse_line, "setBackgroundColor", accentText);
        rv.setInt(R.id.sw_queue_line, "setBackgroundColor", accentText);

        // Top bar
        rv.setTextViewText(R.id.sw_app_btn, appLabel(selectedPkg) + (picker ? " ▲" : " ▼"));
        rv.setTextColor(R.id.sw_app_btn, picker ? accentText : textPrimary);
        rv.setOnClickPendingIntent(R.id.sw_app_btn, clickIntent("app_picker", 101));
        rv.setViewVisibility(R.id.sw_browse_line, !picker && !showQueue ? View.VISIBLE : View.INVISIBLE);
        rv.setViewVisibility(R.id.sw_queue_line, !picker && showQueue ? View.VISIBLE : View.INVISIBLE);
        rv.setTextColor(R.id.sw_tab_browse, !picker && !showQueue ? accentText : textSub);
        rv.setTextColor(R.id.sw_tab_queue, !picker && showQueue ? accentText : textSub);
        rv.setOnClickPendingIntent(R.id.sw_tab_browse, clickIntent("tab_browse", 102));
        rv.setOnClickPendingIntent(R.id.sw_tab_queue, clickIntent("tab_queue", 103));

        rv.setOnClickPendingIntent(R.id.sw_open_full, clickIntent("open_full", 104));
        rv.setOnClickPendingIntent(R.id.sw_mode_player, clickIntent("mode_player", 111));
        rv.setOnClickPendingIntent(R.id.sw_mode_lyrics, clickIntent("mode_lyrics", 112));
        rv.setOnClickPendingIntent(R.id.sw_np_art, clickIntent("mode_player", 111));

        // Breadcrumb bar
        boolean canBack = !picker && !showQueue && stack.size() > 1;
        rv.setViewVisibility(R.id.sw_back_btn, canBack ? View.VISIBLE : View.GONE);
        rv.setOnClickPendingIntent(R.id.sw_back_btn, clickIntent("back", 105));

        String title;
        if (picker) title = "음악 앱 선택";
        else if (showQueue) title = appLabel(selectedPkg) + " 대기열";
        else {
            Crumb top = stack.isEmpty() ? null : stack.get(stack.size() - 1);
            title = top != null && !top.title.isEmpty() ? top.title : appLabel(selectedPkg);
        }
        rv.setTextViewText(R.id.sw_crumb_title, title);

        int total = currentItemCount();
        int totalPages = Math.max(1, (total + PAGE_SIZE - 1) / PAGE_SIZE);
        int pageIndex = pages.move(0, total);
        rv.setTextViewText(R.id.sw_page_info, total > 0 ? (pageIndex + 1) + "/" + totalPages + " (" + total + ")" : "");

        // Rows or empty state
        String emptyMsg = null;
        if (!connected) emptyMsg = "스마트폰 앱을 연결하면\n음악 목록이 표시됩니다";
        else if (picker) {
            if (total == 0) emptyMsg = "사용 가능한 음악 앱이 없습니다";
        } else if (!showQueue && browseLoading) emptyMsg = "목록을 불러오는 중...";
        else if (!showQueue && !browseError.isEmpty()) emptyMsg = browseError;
        else if (total == 0) emptyMsg = showQueue ? "현재 대기열이 비어 있습니다" : "표시할 항목이 없습니다";

        if (emptyMsg != null) {
            rv.setViewVisibility(R.id.sw_empty, View.VISIBLE);
            rv.setTextViewText(R.id.sw_empty, emptyMsg);
            for (int i = 0; i < PAGE_SIZE; i++) rv.setViewVisibility(ROW_IDS[i], View.GONE);
            rv.setViewVisibility(R.id.sw_page_bar, View.GONE);
        } else {
            rv.setViewVisibility(R.id.sw_empty, View.GONE);
            int start = pageIndex * PAGE_SIZE;
            for (int i = 0; i < PAGE_SIZE; i++) {
                int idx = start + i;
                if (idx >= total) {
                    rv.setViewVisibility(ROW_IDS[i], View.GONE);
                    continue;
                }
                rv.setViewVisibility(ROW_IDS[i], View.VISIBLE);
                String command = picker ? "pick:" + apps.get(idx).pkg : "row_" + i;
                rv.setOnClickPendingIntent(ROW_IDS[i], clickIntent(command, 200 + i));
                String rTitle, rSub, rArt, rTrail;
                boolean isPlayingRow;
                if (picker) {
                    BridgeModels.AppEntry app = apps.get(idx);
                    isPlayingRow = app.pkg.equals(selectedPkg);
                    rTitle = app.label;
                    rSub = app.active ? "재생 중" : app.canBrowse ? "탐색 가능"
                            : app.hasQueue ? "대기열" : "검색 재생";
                    rTrail = isPlayingRow ? "✓" : "";
                    rArt = "";
                } else if (showQueue) {
                    BridgeModels.QueueEntry qe = queueList.items.get(idx);
                    rTitle = qe.title;
                    rSub = qe.artist;
                    rArt = qe.artHash;
                    isPlayingRow = queueList.activeQueueId >= 0
                            ? qe.queueId == queueList.activeQueueId : isPlaying(qe.title, qe.artist);
                    rTrail = isPlayingRow ? "재생 중" : formatMs(qe.durationMs);
                } else {
                    BridgeModels.BrowseItem bi = browseItems.get(idx);
                    rTitle = bi.title;
                    rSub = bi.subtitle;
                    rArt = bi.artHash;
                    isPlayingRow = bi.playable && isPlaying(bi.title, bi.subtitle);
                    boolean folder = bi.browsable && !bi.playable;
                    rTrail = isPlayingRow ? "재생 중" : folder ? "›" : formatMs(bi.durationMs);
                }
                rv.setInt(ROW_IDS[i], "setBackgroundColor", isPlayingRow
                        ? (accentText & 0x00FFFFFF) | 0x19000000 : 0x44000000);
                rv.setTextViewText(TITLE_IDS[i], rTitle.isEmpty() ? "(이름 없음)" : rTitle);
                rv.setTextColor(TITLE_IDS[i], isPlayingRow ? accentText : textPrimary);
                rv.setTextViewText(SUB_IDS[i], rSub);
                rv.setViewVisibility(SUB_IDS[i], rSub.isEmpty() ? View.GONE : View.VISIBLE);
                rv.setTextViewText(TRAIL_IDS[i], rTrail);
                rv.setTextColor(TRAIL_IDS[i], isPlayingRow ? accentText : textSub);

                Bitmap thumb = thumbFor(rArt);
                if (thumb != null) {
                    rv.setImageViewBitmap(ART_IDS[i], thumb);
                    rv.setViewVisibility(ART_IDS[i], View.VISIBLE);
                } else {
                    rv.setViewVisibility(ART_IDS[i], View.GONE);
                }
            }
            rv.setViewVisibility(R.id.sw_page_bar, totalPages > 1 ? View.VISIBLE : View.GONE);
            rv.setOnClickPendingIntent(R.id.sw_page_prev, clickIntent("page_prev", 106));
            rv.setOnClickPendingIntent(R.id.sw_page_next, clickIntent("page_next", 107));
        }

        // Bottom mini player
        if (nowPlaying != null && !nowPlaying.title.isEmpty()) {
            rv.setTextViewText(R.id.sw_np_title, nowPlaying.title);
            String sub = nowPlaying.artist.isEmpty() ? appLabel(nowPlaying.pkg) : nowPlaying.artist;
            rv.setTextViewText(R.id.sw_np_sub, sub);
            rv.setImageViewResource(R.id.sw_ctrl_play, nowPlaying.playing ? R.drawable.mb_ic_ctrl_pause : R.drawable.mb_ic_ctrl_play);
            Bitmap npThumb = thumbFor(nowPlaying.artHash);
            if (npThumb != null) {
                rv.setImageViewBitmap(R.id.sw_np_art, npThumb);
                rv.setViewVisibility(R.id.sw_np_art, View.VISIBLE);
            } else {
                rv.setViewVisibility(R.id.sw_np_art, View.GONE);
            }
        } else {
            rv.setTextViewText(R.id.sw_np_title, "재생 중인 곡 없음");
            rv.setTextViewText(R.id.sw_np_sub, connected ? (transport + " 연결됨") : "스마트폰 연결 대기");
            rv.setImageViewResource(R.id.sw_ctrl_play, R.drawable.mb_ic_ctrl_play);
            rv.setViewVisibility(R.id.sw_np_art, View.GONE);
        }
        bindTransport(rv);
        return rv;
    }

    private void bindTransport(RemoteViews rv) {
        rv.setOnClickPendingIntent(R.id.sw_ctrl_prev, clickIntent("prev", 108));
        rv.setOnClickPendingIntent(R.id.sw_ctrl_play, clickIntent("toggle", 109));
        rv.setOnClickPendingIntent(R.id.sw_ctrl_next, clickIntent("next", 110));
    }

    private int currentPalette(BridgeModels.NowPlaying np) {
        return thumbs.paletteFor(np == null ? "" : np.artHash);
    }

    private int inactiveColor() {
        return dark ? 0xFFB4B8C0 : 0xFFDCDAD6;
    }

    private static int iconOnAccent(int argb) {
        int r = (argb >> 16) & 0xFF, g = (argb >> 8) & 0xFF, b = argb & 0xFF;
        return (r * 299 + g * 587 + b * 114) >= 135000 ? 0xFF14161A : 0xFFFFFFFF;
    }

    private void bindMode(RemoteViews rv, int button, int line, int mode, String action, int code, int accent) {
        boolean on = viewMode == mode;
        rv.setOnClickPendingIntent(button, clickIntent(action, code));
        rv.setViewVisibility(line, on ? View.VISIBLE : View.INVISIBLE);
        rv.setInt(line, "setBackgroundColor", accent);
        rv.setTextColor(button, on ? accent : inactiveColor());
    }

    private void bindToggle(RemoteViews rv, int iconId, int textId, int icon, String label, boolean on, int accent) {
        int color = on ? accent : inactiveColor();
        rv.setImageViewResource(iconId, icon);
        rv.setInt(iconId, "setColorFilter", color);
        rv.setTextViewText(textId, label);
        rv.setTextColor(textId, color);
    }

    private RemoteViews buildPlayer() {
        RemoteViews rv = new RemoteViews(getPackageName(), dark
                ? R.layout.mb_split_widget_player_dark : R.layout.mb_split_widget_player_light);
        BridgeModels.NowPlaying np = nowPlaying;
        // Request/decode cover even on lyrics tab so palette updates once decoded.
        Bitmap art = np == null ? null : thumbFor(np.artHash);
        int palette = currentPalette(np);
        int accent = VinylPalette.accent(palette, dark);
        rv.setImageViewResource(R.id.sw_p_bg, VinylPalette.background(palette, dark));

        String pkg = np == null || np.pkg.isEmpty() ? selectedPkg : np.pkg;
        String app = np == null || np.appLabel.isEmpty() ? appLabel(pkg) : np.appLabel;
        String title = np == null || np.title.isEmpty() ? "재생 중인 곡 없음" : np.title;
        String artist = np == null ? (connected ? "" : "스마트폰 연결 대기") : np.artist;
        rv.setInt(R.id.sw_p_badge, "setColorFilter", VinylPalette.badgeColor(pkg));
        rv.setTextViewText(R.id.sw_p_app, app);
        bindMode(rv, R.id.sw_mode_list, R.id.sw_mode_list_line, MODE_LIST, "mode_list", 113, accent);
        bindMode(rv, R.id.sw_mode_player, R.id.sw_mode_player_line, MODE_PLAYER, "mode_player", 111, accent);
        bindMode(rv, R.id.sw_mode_lyrics, R.id.sw_mode_lyrics_line, MODE_LYRICS, "mode_lyrics", 112, accent);
        rv.setOnClickPendingIntent(R.id.sw_open_full, clickIntent("open_full", 104));

        boolean album = viewMode == MODE_PLAYER;
        rv.setViewVisibility(R.id.sw_p_art_box, album ? View.VISIBLE : View.GONE);
        rv.setViewVisibility(R.id.sw_p_lyrics_box, album ? View.GONE : View.VISIBLE);
        PendingIntent toggle = clickIntent("toggle_art_lyrics", 114);
        rv.setOnClickPendingIntent(R.id.sw_p_vinyl_wrap, toggle);
        rv.setOnClickPendingIntent(R.id.sw_p_art, toggle);
        rv.setOnClickPendingIntent(R.id.sw_p_mini_lyric, toggle);
        rv.setOnClickPendingIntent(R.id.sw_p_lyrics_box, toggle);

        long pos = currentPositionMs();
        long dur = np == null ? 0 : np.durMs;
        long time = pos + lyricsStore.getOffsetMs(lyricsKey);
        int active = LrcParser.activeIndex(lines, time);
        if (album) {
            rv.setImageViewResource(R.id.sw_p_disc, VinylPalette.disc(palette));
            if (art != null) rv.setImageViewBitmap(R.id.sw_p_art, art);
            else rv.setImageViewResource(R.id.sw_p_art, R.drawable.mb_lp_empty);
            rv.setTextViewText(R.id.sw_p_title, title);
            rv.setTextViewText(R.id.sw_p_artist, artist);
            if (lines.isEmpty()) {
                int newline = lyricMessage.indexOf('\n');
                rv.setTextViewTextSize(R.id.sw_p_mini_lyric, TypedValue.COMPLEX_UNIT_PX, 24f);
                rv.setTextViewText(R.id.sw_p_mini_lyric, newline < 0 ? lyricMessage : lyricMessage.substring(0, newline));
            } else {
                putMiniLyric(rv, active, time, true);
            }
        } else {
            rv.setTextViewText(R.id.sw_p_lyr_song, artist.isEmpty() ? title : title + " · " + artist);
            rv.setViewVisibility(R.id.sw_p_lines, lines.isEmpty() ? View.GONE : View.VISIBLE);
            rv.setViewVisibility(R.id.sw_p_lyr_empty, lines.isEmpty() ? View.VISIBLE : View.GONE);
            if (lines.isEmpty()) {
                // Do not parcel an entire unsynced song on every tick.
                rv.setTextViewText(R.id.sw_p_lyr_empty, lyricMessage.substring(0, Math.min(400, lyricMessage.length())));
            } else {
                putLyricRows(rv, active);
                rv.setTextViewText(LYRIC_IDS[1], Player.karaoke(lines, active, time, dark, wholeLines, rowsFor(active).text[1]));
            }
        }

        rv.setProgressBar(R.id.sw_p_progress, 1000, dur > 0 ? (int) (pos * 1000.0 / dur) : 0, false);
        rv.setTextViewText(R.id.sw_p_pos, pos > 0 ? formatMs(pos) : "0:00");
        rv.setTextColor(R.id.sw_p_pos, accent);
        rv.setTextViewText(R.id.sw_p_dur, dur > 0 ? formatMs(dur) : "0:00");
        for (int i = 0; i < SEEK_IDS.length; i++) {
            rv.setOnClickPendingIntent(SEEK_IDS[i], clickIntent("seek_slot:" + i, 120 + i));
        }
        int skipColor = dur > 0 && connected ? 0xfff5f6f8 : 0x59f5f6f8;
        rv.setInt(R.id.sw_p_back10, "setColorFilter", skipColor);
        rv.setInt(R.id.sw_p_fwd10, "setColorFilter", skipColor);
        rv.setOnClickPendingIntent(R.id.sw_p_back10, clickIntent("skip_back", 132));
        rv.setOnClickPendingIntent(R.id.sw_p_fwd10, clickIntent("skip_forward", 133));
        rv.setImageViewResource(R.id.sw_ctrl_play_bg, VinylPalette.play(palette, dark));
        rv.setImageViewResource(R.id.sw_ctrl_play, np != null && np.playing ? R.drawable.mb_ic_ctrl_pause : R.drawable.mb_ic_ctrl_play);
        rv.setInt(R.id.sw_ctrl_play, "setColorFilter", iconOnAccent(accent));
        bindTransport(rv);

        boolean liked = np != null && np.liked;
        boolean shuffle = np != null && np.shuffle != 0;
        int repeat = np == null ? 0 : np.repeat;
        String label = np != null && !np.likeLabel.isEmpty() ? np.likeLabel
                : BridgeModels.PKG_APPLE_MUSIC.equals(pkg) ? "별표" : "좋아요";
        boolean star = "별표".equals(label) || "즐겨찾기".equals(label);
        bindToggle(rv, R.id.sw_p_like_ic, R.id.sw_p_like_tx,
                star ? (liked ? R.drawable.mb_ic_ctrl_star_on : R.drawable.mb_ic_ctrl_star)
                        : liked ? R.drawable.mb_ic_ctrl_heart_on : R.drawable.mb_ic_ctrl_heart,
                star ? "즐겨찾기" : "좋아요", liked, accent);
        bindToggle(rv, R.id.sw_p_shuffle_ic, R.id.sw_p_shuffle_tx,
                shuffle ? R.drawable.mb_ic_ctrl_shuffle_on : R.drawable.mb_ic_ctrl_shuffle,
                "셔플", shuffle, accent);
        bindToggle(rv, R.id.sw_p_repeat_ic, R.id.sw_p_repeat_tx,
                repeat == 1 ? R.drawable.mb_ic_ctrl_repeat_one
                        : repeat == 2 ? R.drawable.mb_ic_ctrl_repeat_on : R.drawable.mb_ic_ctrl_repeat,
                "반복", repeat != 0, accent);
        rv.setOnClickPendingIntent(R.id.sw_p_like, clickIntent("like", 115));
        rv.setOnClickPendingIntent(R.id.sw_p_shuffle, clickIntent("shuffle", 116));
        rv.setOnClickPendingIntent(R.id.sw_p_repeat, clickIntent("repeat", 117));
        return rv;
    }

    private PendingIntent clickIntent(String cmd, int reqCode) {
        // cmd carries the app or seek slot, so two different targets never share an entry.
        String key = reqCode + "|" + cmd;
        PendingIntent known = clicks.get(key);
        if (known != null) return known;
        Intent i = new Intent(this, SplitWidgetReceiver.class);
        i.setAction(ACTION_CLICK);
        // An old row intent must never be retargeted to a different app.
        i.setData(Uri.fromParts("k8media", cmd, null));
        i.putExtra(EXTRA_CMD, cmd);
        PendingIntent made = PendingIntent.getBroadcast(this, reqCode, i, PendingIntent.FLAG_UPDATE_CURRENT);
        clicks.put(key, made);
        return made;
    }

    private int currentItemCount() {
        if (pages.showAppPicker) return apps.size();
        if (showQueue) return queueList == null || (!queueList.pkg.isEmpty() && !queueList.pkg.equals(selectedPkg))
                ? 0 : queueList.items.size();
        return browseItems.size();
    }

    private boolean isPlaying(String title, String artist) {
        return nowPlaying != null && selectedPkg.equals(nowPlaying.pkg)
                && !title.isEmpty() && title.equals(nowPlaying.title)
                && (artist.isEmpty() || nowPlaying.artist.isEmpty() || artist.equals(nowPlaying.artist));
    }

    private String appLabel(String pkg) {
        if (pkg == null || pkg.isEmpty()) return "음악 앱";
        for (BridgeModels.AppEntry a : apps) if (a.pkg.equals(pkg)) return a.label;
        return BridgeModels.defaultAppLabel(pkg);
    }

    private Bitmap thumbFor(String hash) {
        if (hash == null || hash.isEmpty()) return null;
        visibleArt.add(hash);
        Bitmap cached = thumbs.getCached(hash);
        if (cached != null) return cached;
        if (bridge != null) {
            byte[] raw = bridge.getCachedArt(hash);
            if (raw != null && raw.length > 0) thumbs.decodeAsync(hash, raw, thumbReady);
            else bridge.requestArt(hash);
        }
        return null;
    }

    private static String formatMs(long ms) {
        if (ms <= 0L) return "";
        long sec = ms / 1000L;
        long m = sec / 60L;
        long s = sec % 60L;
        return m + ":" + (s < 10 ? "0" : "") + s;
    }
}
