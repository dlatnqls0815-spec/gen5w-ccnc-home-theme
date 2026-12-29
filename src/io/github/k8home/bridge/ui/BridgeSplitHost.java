package io.github.k8home.bridge.ui;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;
import io.github.k8home.R;
import io.github.k8home.bridge.core.ArtDecodePool;
import io.github.k8home.bridge.core.BridgeModels;
import io.github.k8home.bridge.core.K8LocalLyricsStore;
import io.github.k8home.bridge.core.LrcParser;
import io.github.k8home.bridge.net.CarBridgeContract;
import io.github.k8home.bridge.net.CarBridgeService;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Same-process 0-IPC / 0-RemoteViews non-HMG split-panel host replacing ExternalSplitHost.
 *
 * Binds directly to CarBridgeService in-process, renders native Views for List / Album / Lyrics
 * modes with K8 ccNC day/night split palette 1:1 parity, interactive drag seek with 2.2s
 * optimistic hold, BridgeKaraokeView LyricFit rendering, 1.0.219 wholeLines busy-CPU fallback,
 * and smooth setAlpha() fade support for NavBarService.applyOverlayAlpha.
 */
public final class BridgeSplitHost implements CarBridgeContract.Listener {
    public interface Callbacks {
        void onStepPage(int delta);
        void onCloseSplit();
        void onOpenFullBridge();
    }

    private static final String TAG = "K8BridgeSplitHost";
    private static final String PREFS = "k8_bridge_split_ui";
    private static final String KEY_MODE = "mode";
    private static final int MODE_LIST = 0;
    private static final int MODE_PLAYER = 1;
    private static final int MODE_LYRICS = 2;
    private static final int PAGE_SIZE = 4;
    private static final long TOGGLE_ANSWER_MS = 4000L;

    private final Context ctx;
    private final WindowManager windows;
    private final Callbacks callbacks;
    private final Handler ui = new Handler(Looper.getMainLooper());

    private ArtDecodePool thumbs;
    private K8LocalLyricsStore lyricsStore;
    private CarBridgeContract.Actions bridge;
    private boolean bridgeBound;

    private SwipeHostFrame root;
    private WindowManager.LayoutParams params;
    private boolean attached;
    private boolean hidden, dirty, themeDirty, deferredLyrics, deferredBrowse;
    private final String[] rowArtHashes = new String[PAGE_SIZE];
    private String miniArtHash, heroArtHash;
    private final int[] rowStyles = new int[PAGE_SIZE];
    private static final int[] NIGHT_LINES = { 0x45FFFFFF, 0xFFFFFFFF, 0x88FFFFFF, 0x58FFFFFF, 0x38FFFFFF };
    private static final int[] DAY_LINES = { 0x58F4F2EF, 0xFFFFFFFF, 0xA8F4F2EF, 0x74F4F2EF, 0x50F4F2EF };
    private String lastMiniMessage, lastFullMessage;

    private boolean deferRender() {
        if (hidden) dirty = true;
        return hidden;
    }

    private void resumePanel() {
        if (themeDirty) {
            applyThemeColors();
            themeDirty = false;
            dirty = true;
        }
        if (deferredBrowse && connected && bridge != null && !stack.isEmpty()) {
            deferredBrowse = false;
            bridge.requestBrowse(selectedPkg, stack.get(stack.size() - 1).id, 0, 80);
        }
        if (dirty) renderAll();
        else updateDynamicPlayback(false);
        if (deferredLyrics && lookupPending && nowPlaying != null) {
            deferredLyrics = false;
            loadLyrics(nowPlaying);
        }
    }
    private boolean darkTheme = true;
    private float overlayAlpha = 1f;
    private int panelWidth;
    private int panelHeight;

    // Mode & list navigation state
    private int viewMode;
    private boolean connected;
    private String transport = CarBridgeContract.TRANSPORT_NONE;
    private final List<BridgeModels.AppEntry> apps = new ArrayList<BridgeModels.AppEntry>();
    private String selectedPkg = "";
    private boolean showQueue;
    private boolean showAppPicker;
    private int musicPage;
    private int appPage;
    private final List<Crumb> stack = new ArrayList<Crumb>();
    private final List<BridgeModels.BrowseItem> browseItems = new ArrayList<BridgeModels.BrowseItem>();
    private BridgeModels.QueueList queueList =
        new BridgeModels.QueueList("", -1L, Collections.<BridgeModels.QueueEntry>emptyList());
    private boolean browseLoading;
    private String browseError = "";
    private final Set<String> visibleArt = new HashSet<String>();

    // NowPlaying & 2.2s optimistic seek state
    private BridgeModels.NowPlaying nowPlaying;
    private long positionAnchor;
    private boolean userSeeking;
    private long pendingSeekTargetMs = -1L;
    private long pendingSeekAnchorElapsed;
    private long pendingSeekUntilElapsed;
    private String pendingSeekTrackKey = "";
    private long toggledAt = -TOGGLE_ANSWER_MS;

    // Lyrics & 1.0.219 wholeLines busy-CPU detection state
    private String lyricsKey = "";
    private List<LrcParser.Line> lines = Collections.emptyList();
    private String lyricMessage = "재생 중인 곡 없음";
    private boolean lookupPending;
    private int activeLyricIdx = -2;
    private long lastDrawnPosSec = -1L;
    private long lastDrawnDurSec = -1L;
    private int lastDrawnSeekProg = -1;
    private final Set<String> upgradeTried = new HashSet<String>();
    private long tickDue;
    private final long[] lateAt = new long[5];
    private int lateTicks;
    private boolean wholeLines;

    // ── List mode views ───────────────────────────────────────────────────────
    private LinearLayout listShell;
    private TextView listAppBtn, listTabBrowse, listTabQueue, listModeAlbum, listModeLyrics, listOpenFull;
    private View listBrowseLine, listQueueLine;
    private TextView listBackBtn, listCrumbTitle, listPageInfo, listEmptyView;
    private LinearLayout listRowsContainer, listPageBar, listMiniPlayer;
    private TextView listPagePrev, listPageNext;
    private final LinearLayout[] rowBoxes = new LinearLayout[PAGE_SIZE];
    private final ImageView[] rowArts = new ImageView[PAGE_SIZE];
    private final TextView[] rowTitles = new TextView[PAGE_SIZE];
    private final TextView[] rowSubs = new TextView[PAGE_SIZE];
    private final TextView[] rowTrails = new TextView[PAGE_SIZE];
    private ImageView miniArt, miniPrev, miniPlay, miniNext;
    private TextView miniTitle, miniSub;

    // ── Player & Lyrics mode views ────────────────────────────────────────────
    private LinearLayout playerShell;
    private TextView pAppLabel, pModeList, pModeAlbum, pModeLyrics, pOpenFull;
    private View pModeListLine, pModeAlbumLine, pModeLyricsLine;
    private LinearLayout albumBox, lyricsBox, lyricsLinesBox;
    private ImageView pArtImg;
    private FrameLayout pArtFrame;
    private BridgeThemePalette.FallbackGlyphView pArtFallback;
    private TextView pTitle, pArtist, pMiniFallback;
    private BridgeKaraokeView pMiniKaraoke;
    private final TextView[] pLyrLines = new TextView[5];
    private BridgeKaraokeView pMainKaraoke;
    private TextView pLyrEmpty, pLyrSong;
    private SeekBar pSeek;
    private TextView pPos, pDur;
    private ImageView pCtrlPrev, pCtrlPlay, pCtrlNext;
    private ImageView pBtnLike, pBtnShuffle, pBtnRepeat;

    private static final class Crumb {
        final String id, title;
        Crumb(String id, String title) { this.id = id; this.title = title; }
    }

    private final ArtDecodePool.Callback thumbReady = new ArtDecodePool.Callback() {
        @Override public void onDecoded(String hash, Bitmap bitmap) {
            if (!attached || bitmap == null) return;
            applyDecodedThumb(hash, bitmap);
        }
    };

    private final SharedPreferences.OnSharedPreferenceChangeListener offsetListener =
        new SharedPreferences.OnSharedPreferenceChangeListener() {
            @Override public void onSharedPreferenceChanged(SharedPreferences sp, String key) {
                if (!attached) return;
                ui.post(new Runnable() {
                    @Override public void run() {
                        if (attached && viewMode != MODE_LIST) {
                            activeLyricIdx = -2;
                            updateDynamicPlayback(true);
                        }
                    }
                });
            }
        };

    private final ServiceConnection bridgeConn = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName name, IBinder binder) {
            if (!attached) return;
            if (binder instanceof CarBridgeContract.Actions) {
                bridge = (CarBridgeContract.Actions) binder;
                bridge.addListener(BridgeSplitHost.this);
                syncFromBridge();
                if (bridge.isConnected()) bridge.sendControl("syncPos", "", 0L);
            }
        }
        @Override public void onServiceDisconnected(ComponentName name) {
            bridge = null;
            if (attached) onConnectionChanged(false, CarBridgeContract.TRANSPORT_NONE, "");
        }
    };

    private final Runnable karaokeTick = new Runnable() {
        @Override public void run() {
            if (!attached || hidden) return;
            noteLateness(SystemClock.elapsedRealtime() - tickDue);
            updateDynamicPlayback(false);
            if (shouldTick()) scheduleKaraoke();
        }
    };

    public BridgeSplitHost(Context ctx, WindowManager windows, Callbacks callbacks) {
        this.ctx = ctx.getApplicationContext();
        this.windows = windows;
        this.callbacks = callbacks;
        int saved = this.ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(KEY_MODE, MODE_LIST);
        this.viewMode = (saved >= MODE_LIST && saved <= MODE_LYRICS) ? saved : MODE_LIST;
    }

    // ── Public NavBarService Contract ─────────────────────────────────────────

    public boolean isShowing() {
        return attached;
    }

    public void show(int x, int y, int width, int height, boolean dark, boolean startHidden) {
        if (windows == null) {
            hide();
            return;
        }
        boolean themeChanged = (darkTheme != dark);
        darkTheme = dark;
        boolean wasHidden = hidden;
        panelWidth = Math.max(1, width);
        panelHeight = Math.max(1, height);

        if (!attached) {
            hidden = startHidden;
            java.util.Arrays.fill(rowStyles, 0);
            lastMiniMessage = lastFullMessage = null;
            thumbs = ArtDecodePool.shared();
            lyricsStore = K8LocalLyricsStore.shared(ctx);
            lyricsStore.registerOffsetListener(offsetListener);

            root = new SwipeHostFrame(ctx);
            buildViews();
            themeDirty = hidden;
            if (!hidden) applyThemeColors();
            params = buildParams(x, y, panelWidth, panelHeight, startHidden);
            try {
                windows.addView(root, params);
                attached = true;
            } catch (RuntimeException e) {
                Log.w(TAG, "addView failed", e);
                cleanupLocalResources();
                root = null;
                params = null;
                return;
            }
            bindBridge();
            renderAll();
        } else {
            updateGeometry(x, y, panelWidth, panelHeight, startHidden);
            if (themeChanged) themeDirty = true;
            if (!hidden && (wasHidden || themeDirty)) resumePanel();
            if (!hidden && bridge != null && bridge.isConnected()) {
                bridge.sendControl("syncPos", "", 0L);
            }
            syncTimer();
        }
    }

    public void setHidden(boolean hide) {
        if (!attached || root == null || params == null || windows == null) return;
        if (hidden == hide) return;
        hidden = hide;
        params.alpha = hide ? 0f : overlayAlpha;
        if (hide) {
            params.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            ui.removeCallbacks(karaokeTick);
        } else {
            params.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            resumePanel();
            syncTimer();
        }
        try {
            windows.updateViewLayout(root, params);
        } catch (RuntimeException ignored) { }
    }

    public void setAlpha(float alpha) {
        float clamped = alpha < 0f ? 0f : (alpha > 1f ? 1f : alpha);
        overlayAlpha = clamped;
        if (!attached || root == null || params == null || windows == null) return;
        float effective = hidden ? 0f : overlayAlpha;
        if (Math.abs(params.alpha - effective) < 0.001f) return;
        params.alpha = effective;
        try {
            windows.updateViewLayout(root, params);
        } catch (RuntimeException ignored) { }
    }

    public void hide() {
        ui.removeCallbacks(karaokeTick);
        if (!attached && !bridgeBound) return;
        unbindBridge();
        if (attached && root != null && windows != null) {
            try { windows.removeViewImmediate(root); } catch (RuntimeException ignored) { }
        }
        attached = false;
        hidden = false;
        root = null;
        params = null;
        activeLyricIdx = -2;
        lastDrawnPosSec = -1L;
        lastDrawnDurSec = -1L;
        lastDrawnSeekProg = -1;
        visibleArt.clear();
        deferredBrowse = deferredLyrics = false;
        resetLyrics("");
        nowPlaying = null;
        cleanupLocalResources();
    }

    private void cleanupLocalResources() {
        if (thumbs != null) {
            thumbs.cancelCallback(thumbReady);
            thumbs = null;
        }
        if (lyricsStore != null) {
            lyricsStore.unregisterOffsetListener(offsetListener);
            lyricsStore = null;
        }
    }

    private WindowManager.LayoutParams buildParams(int x, int y, int w, int h, boolean startHidden) {
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(
            Math.max(1, w), Math.max(1, h),
            WindowManager.LayoutParams.TYPE_SYSTEM_ERROR,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED
                | (startHidden ? WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE : 0),
            PixelFormat.OPAQUE);
        p.gravity = Gravity.TOP | Gravity.LEFT;
        p.x = x;
        p.y = y;
        p.alpha = startHidden ? 0f : overlayAlpha;
        p.setTitle("K8HomeBridgeSplit");
        return p;
    }

    private void updateGeometry(int x, int y, int w, int h, boolean startHidden) {
        if (!attached || root == null || params == null || windows == null) return;
        float targetAlpha = startHidden ? 0f : overlayAlpha;
        boolean changed = params.x != x || params.y != y || params.width != w || params.height != h
            || hidden != startHidden || Math.abs(params.alpha - targetAlpha) >= 0.001f;
        if (!changed) return;
        params.x = x;
        params.y = y;
        params.width = w;
        params.height = h;
        hidden = startHidden;
        params.alpha = targetAlpha;
        if (startHidden) params.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        else params.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        adjustArtSizeForHeight(h);
        try {
            windows.updateViewLayout(root, params);
        } catch (RuntimeException ignored) { }
    }

    // ── Service Binding (0-IPC in-process) ────────────────────────────────────

    private void bindBridge() {
        if (bridgeBound) return;
        Intent svc = new Intent(ctx, CarBridgeService.class);
        try { ctx.startService(svc); } catch (RuntimeException ignored) { }
        try {
            bridgeBound = ctx.bindService(svc, bridgeConn, Context.BIND_AUTO_CREATE);
        } catch (RuntimeException e) {
            Log.w(TAG, "bindService failed", e);
            bridgeBound = false;
        }
    }

    private void unbindBridge() {
        if (bridge != null) {
            bridge.removeListener(this);
            bridge = null;
        }
        if (bridgeBound) {
            try { ctx.unbindService(bridgeConn); } catch (RuntimeException ignored) { }
            bridgeBound = false;
        }
    }

    private void syncFromBridge() {
        if (bridge == null) return;
        connected = bridge.isConnected();
        transport = bridge.getTransport();
        List<BridgeModels.AppEntry> a = bridge.getApps();
        if (a != null && !a.isEmpty()) onAppsUpdated(a);
        BridgeModels.QueueList q = bridge.getQueue();
        if (q != null) queueList = q;
        BridgeModels.NowPlaying np = bridge.getNowPlaying();
        onNowPlaying(np);
        renderAll();
    }

    // ── Palette Tokens (K8 ccNC Split 1:1) ────────────────────────────────────

    private int cRoot() { return darkTheme ? 0xFF2F2E2D : 0xFF525150; }
    private int cSurface() { return darkTheme ? 0xFF242322 : 0xFF464544; }
    private int cPressed() { return darkTheme ? 0xFF3A3938 : 0xFF5E5D5C; }
    private int cRowActive() { return darkTheme ? 0xFF1E3B33 : 0xFF2F544B; }
    private int cTextPrimary() { return 0xFFF4F2EF; }
    private int cTextSub() { return darkTheme ? 0xFFA9A7A4 : 0xFFD6D3CE; }
    private int cAccentText() { return darkTheme ? 0xFF6EC49C : 0xFF7FE0CF; }
    private int cAccentBar() { return 0xFF2BB79B; }
    private int cProgressBg() { return darkTheme ? 0xFF464544 : 0xFF3A3938; }
    private int cProgressFill() { return 0xFFC77B48; }
    private int cRingNeutral() { return 0xFF8D9095; }
    private int cRingPlay() { return 0xFF8A7360; }
    private int cUnsung() { return darkTheme ? 0x66FFFFFF : 0x78F4F2EF; }
    private int cSung() { return 0xFFFFFFFF; }

    // ── Native View Hierarchy Construction ────────────────────────────────────

    private void buildViews() {
        listShell = buildListShell();
        playerShell = buildPlayerShell();
        root.addView(listShell, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        root.addView(playerShell, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private LinearLayout buildListShell() {
        LinearLayout col = new LinearLayout(ctx);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(8, 8, 8, 8);

        // Row 1: Top bar
        LinearLayout top = new LinearLayout(ctx);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);

        listAppBtn = makeText("음악 앱 ▼", 22, cTextPrimary(), true);
        listAppBtn.setGravity(Gravity.CENTER);
        listAppBtn.setSingleLine(true);
        listAppBtn.setEllipsize(TextUtils.TruncateAt.END);
        listAppBtn.setPadding(6, 0, 6, 0);
        listAppBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                showAppPicker = !showAppPicker;
                appPage = 0;
                renderListMode();
            }
        });
        top.addView(listAppBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 2.25f));

        FrameLayout browseBox = new FrameLayout(ctx);
        listTabBrowse = makeText("탐색", 21, cTextPrimary(), true);
        listTabBrowse.setGravity(Gravity.CENTER);
        listBrowseLine = new View(ctx);
        browseBox.addView(listTabBrowse, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        browseBox.addView(listBrowseLine, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 4, Gravity.BOTTOM));
        browseBox.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                showAppPicker = false;
                musicPage = 0;
                appPage = 0;
                showQueue = false;
                if (browseItems.isEmpty() && !browseLoading && !selectedPkg.isEmpty()) openRoot(selectedPkg);
                renderListMode();
            }
        });
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        bLp.leftMargin = 4;
        top.addView(browseBox, bLp);

        FrameLayout queueBox = new FrameLayout(ctx);
        listTabQueue = makeText("대기열", 21, cTextPrimary(), true);
        listTabQueue.setGravity(Gravity.CENTER);
        listQueueLine = new View(ctx);
        queueBox.addView(listTabQueue, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        queueBox.addView(listQueueLine, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 4, Gravity.BOTTOM));
        queueBox.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                showAppPicker = false;
                musicPage = 0;
                appPage = 0;
                showQueue = true;
                if (bridge != null && connected && !selectedPkg.isEmpty()) {
                    bridge.sendControl("selectApp", selectedPkg, 0L);
                }
                renderListMode();
            }
        });
        LinearLayout.LayoutParams qLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        qLp.leftMargin = 4;
        top.addView(queueBox, qLp);

        listModeAlbum = makeText("앨범", 21, cTextPrimary(), true);
        listModeAlbum.setGravity(Gravity.CENTER);
        listModeAlbum.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { setViewMode(MODE_PLAYER); }
        });
        LinearLayout.LayoutParams aLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        aLp.leftMargin = 4;
        top.addView(listModeAlbum, aLp);

        listModeLyrics = makeText("가사", 21, cTextPrimary(), true);
        listModeLyrics.setGravity(Gravity.CENTER);
        listModeLyrics.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { setViewMode(MODE_LYRICS); }
        });
        LinearLayout.LayoutParams lLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        lLp.leftMargin = 4;
        top.addView(listModeLyrics, lLp);

        listOpenFull = makeText("↗", 22, cTextPrimary(), true);
        listOpenFull.setGravity(Gravity.CENTER);
        listOpenFull.setContentDescription("전체 화면");
        listOpenFull.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (callbacks != null) callbacks.onOpenFullBridge();
            }
        });
        LinearLayout.LayoutParams fLp = new LinearLayout.LayoutParams(54, ViewGroup.LayoutParams.MATCH_PARENT);
        fLp.leftMargin = 6;
        top.addView(listOpenFull, fLp);

        col.addView(top, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 56));

        // Row 2: Breadcrumb
        LinearLayout crumb = new LinearLayout(ctx);
        crumb.setOrientation(LinearLayout.HORIZONTAL);
        crumb.setGravity(Gravity.CENTER_VERTICAL);

        listBackBtn = makeText("‹ 뒤로", 20, cTextPrimary(), true);
        listBackBtn.setGravity(Gravity.CENTER);
        listBackBtn.setPadding(12, 0, 12, 0);
        listBackBtn.setVisibility(View.GONE);
        listBackBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (!showAppPicker && !showQueue && stack.size() > 1) {
                    stack.remove(stack.size() - 1);
                    musicPage = 0;
                    requestCurrentFolder();
                }
            }
        });
        LinearLayout.LayoutParams bkLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT);
        bkLp.rightMargin = 8;
        crumb.addView(listBackBtn, bkLp);

        listCrumbTitle = makeText("보관함", 22, cTextPrimary(), true);
        listCrumbTitle.setSingleLine(true);
        listCrumbTitle.setEllipsize(TextUtils.TruncateAt.END);
        crumb.addView(listCrumbTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        listPageInfo = makeText("", 16, cTextSub(), false);
        LinearLayout.LayoutParams piLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        piLp.leftMargin = 8;
        crumb.addView(listPageInfo, piLp);

        LinearLayout.LayoutParams crLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 46);
        crLp.topMargin = 4;
        col.addView(crumb, crLp);

        // Row 3: 4 interactive items + empty message
        listRowsContainer = new LinearLayout(ctx);
        listRowsContainer.setOrientation(LinearLayout.VERTICAL);

        listEmptyView = makeText("스마트폰 앱을 연결하면\n음악 목록이 표시됩니다", 20, cTextSub(), false);
        listEmptyView.setGravity(Gravity.CENTER);
        listEmptyView.setPadding(16, 16, 16, 16);
        listRowsContainer.addView(listEmptyView, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        for (int i = 0; i < PAGE_SIZE; i++) {
            final int slot = i;
            LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(10, 0, 12, 0);
            row.setVisibility(View.GONE);

            ImageView art = new ImageView(ctx);
            art.setScaleType(ImageView.ScaleType.CENTER_CROP);
            art.setVisibility(View.GONE);
            row.addView(art, new LinearLayout.LayoutParams(52, 52));

            LinearLayout texts = new LinearLayout(ctx);
            texts.setOrientation(LinearLayout.VERTICAL);
            TextView title = makeText("", 23, cTextPrimary(), true);
            title.setSingleLine(true);
            title.setEllipsize(TextUtils.TruncateAt.END);
            TextView sub = makeText("", 18, cTextSub(), false);
            sub.setSingleLine(true);
            sub.setEllipsize(TextUtils.TruncateAt.END);
            texts.addView(title);
            texts.addView(sub);
            LinearLayout.LayoutParams txLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            txLp.leftMargin = 10;
            row.addView(texts, txLp);

            TextView trail = makeText("", 18, cTextSub(), true);
            LinearLayout.LayoutParams trLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            trLp.leftMargin = 8;
            row.addView(trail, trLp);

            row.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { onListSlotClicked(slot); }
            });

            rowBoxes[i] = row;
            rowArts[i] = art;
            rowTitles[i] = title;
            rowSubs[i] = sub;
            rowTrails[i] = trail;
            listRowsContainer.addView(row, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        }

        LinearLayout.LayoutParams rcLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        rcLp.topMargin = 4;
        col.addView(listRowsContainer, rcLp);

        // Row 4: Paging bar
        listPageBar = new LinearLayout(ctx);
        listPageBar.setOrientation(LinearLayout.HORIZONTAL);
        listPageBar.setVisibility(View.GONE);

        listPagePrev = makeText("◀ 이전", 20, cTextPrimary(), true);
        listPagePrev.setGravity(Gravity.CENTER);
        listPagePrev.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { movePage(-1); }
        });
        listPageBar.addView(listPagePrev, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));

        listPageNext = makeText("다음 ▶", 20, cTextPrimary(), true);
        listPageNext.setGravity(Gravity.CENTER);
        listPageNext.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { movePage(1); }
        });
        LinearLayout.LayoutParams pnLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        pnLp.leftMargin = 8;
        listPageBar.addView(listPageNext, pnLp);

        LinearLayout.LayoutParams pbLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 50);
        pbLp.topMargin = 6;
        col.addView(listPageBar, pbLp);

        // Row 5: Bottom mini player
        listMiniPlayer = new LinearLayout(ctx);
        listMiniPlayer.setOrientation(LinearLayout.HORIZONTAL);
        listMiniPlayer.setGravity(Gravity.CENTER_VERTICAL);
        listMiniPlayer.setPadding(10, 0, 10, 0);

        miniArt = new ImageView(ctx);
        miniArt.setScaleType(ImageView.ScaleType.CENTER_CROP);
        miniArt.setVisibility(View.GONE);
        miniArt.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { setViewMode(MODE_PLAYER); }
        });
        listMiniPlayer.addView(miniArt, new LinearLayout.LayoutParams(54, 54));

        LinearLayout miniTexts = new LinearLayout(ctx);
        miniTexts.setOrientation(LinearLayout.VERTICAL);
        miniTitle = makeText("재생 중인 곡 없음", 21, cTextPrimary(), true);
        miniTitle.setSingleLine(true);
        miniTitle.setEllipsize(TextUtils.TruncateAt.END);
        miniSub = makeText("스마트폰 연결 대기", 17, cTextSub(), false);
        miniSub.setSingleLine(true);
        miniSub.setEllipsize(TextUtils.TruncateAt.END);
        miniTexts.addView(miniTitle);
        miniTexts.addView(miniSub);
        miniTexts.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { setViewMode(MODE_PLAYER); }
        });
        LinearLayout.LayoutParams mtLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        mtLp.leftMargin = 10;
        mtLp.rightMargin = 8;
        listMiniPlayer.addView(miniTexts, mtLp);

        miniPrev = makeIconBtn(R.drawable.mb_ic_ctrl_prev, 13, "이전 곡", new View.OnClickListener() {
            @Override public void onClick(View v) { sendSimpleCtrl("prev"); }
        });
        miniPlay = makeIconBtn(R.drawable.mb_ic_ctrl_play, 14, "재생 또는 일시정지", new View.OnClickListener() {
            @Override public void onClick(View v) { sendSimpleCtrl("toggle"); }
        });
        miniNext = makeIconBtn(R.drawable.mb_ic_ctrl_next, 13, "다음 곡", new View.OnClickListener() {
            @Override public void onClick(View v) { sendSimpleCtrl("next"); }
        });

        LinearLayout.LayoutParams mprLp = new LinearLayout.LayoutParams(58, 58);
        mprLp.leftMargin = 6;
        listMiniPlayer.addView(miniPrev, mprLp);
        LinearLayout.LayoutParams mplLp = new LinearLayout.LayoutParams(68, 68);
        mplLp.leftMargin = 6;
        listMiniPlayer.addView(miniPlay, mplLp);
        LinearLayout.LayoutParams mnxLp = new LinearLayout.LayoutParams(58, 58);
        mnxLp.leftMargin = 6;
        listMiniPlayer.addView(miniNext, mnxLp);

        LinearLayout.LayoutParams mpLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 84);
        mpLp.topMargin = 4;
        col.addView(listMiniPlayer, mpLp);

        return col;
    }

    private LinearLayout buildPlayerShell() {
        LinearLayout col = new LinearLayout(ctx);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(8, 8, 8, 8);

        // Top bar: / AppName | 목록 | 앨범 | 가사 | ↗
        LinearLayout top = new LinearLayout(ctx);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);

        pAppLabel = makeText("/ 음악 앱", 22, cTextPrimary(), true);
        pAppLabel.setGravity(Gravity.LEFT | Gravity.CENTER_VERTICAL);
        pAppLabel.setSingleLine(true);
        pAppLabel.setEllipsize(TextUtils.TruncateAt.END);
        pAppLabel.setPadding(8, 0, 4, 0);
        top.addView(pAppLabel, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 2.25f));

        FrameLayout mListBox = makeModeTab("목록", MODE_LIST);
        FrameLayout mAlbumBox = makeModeTab("앨범", MODE_PLAYER);
        FrameLayout mLyricsBox = makeModeTab("가사", MODE_LYRICS);

        LinearLayout.LayoutParams tLp1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        tLp1.leftMargin = 4;
        top.addView(mListBox, tLp1);
        LinearLayout.LayoutParams tLp2 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        tLp2.leftMargin = 4;
        top.addView(mAlbumBox, tLp2);
        LinearLayout.LayoutParams tLp3 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        tLp3.leftMargin = 4;
        top.addView(mLyricsBox, tLp3);

        pOpenFull = makeText("↗", 22, cTextPrimary(), true);
        pOpenFull.setGravity(Gravity.CENTER);
        pOpenFull.setContentDescription("전체 화면");
        pOpenFull.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (callbacks != null) callbacks.onOpenFullBridge();
            }
        });
        LinearLayout.LayoutParams pfLp = new LinearLayout.LayoutParams(54, ViewGroup.LayoutParams.MATCH_PARENT);
        pfLp.leftMargin = 4;
        top.addView(pOpenFull, pfLp);

        col.addView(top, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 56));

        // Center stage (Album vs Lyrics)
        FrameLayout center = new FrameLayout(ctx);

        // Album Box
        albumBox = new LinearLayout(ctx);
        albumBox.setOrientation(LinearLayout.VERTICAL);
        albumBox.setGravity(Gravity.CENTER);

        int artDim = (panelHeight > 0 && panelHeight < 600) ? 142 : 168;
        pArtFrame = new FrameLayout(ctx);
        pArtFallback = new BridgeThemePalette.FallbackGlyphView(
            ctx, BridgeThemePalette.FallbackGlyphView.GLYPH_MUSIC, 0xFF8D9095);
        pArtFrame.addView(pArtFallback, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        pArtImg = new ImageView(ctx);
        pArtImg.setScaleType(ImageView.ScaleType.CENTER_CROP);
        pArtImg.setVisibility(View.GONE);
        pArtFrame.addView(pArtImg, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        pArtFrame.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { toggleAlbumLyrics(); }
        });
        albumBox.addView(pArtFrame, new LinearLayout.LayoutParams(artDim, artDim));

        pTitle = makeText("재생 중인 곡 없음", 28, cTextPrimary(), true);
        pTitle.setGravity(Gravity.CENTER);
        pTitle.setSingleLine(true);
        pTitle.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams tiLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 40);
        tiLp.topMargin = 4;
        albumBox.addView(pTitle, tiLp);

        pArtist = makeText("스마트폰 연결 대기", 21, cTextSub(), false);
        pArtist.setGravity(Gravity.CENTER);
        pArtist.setSingleLine(true);
        pArtist.setEllipsize(TextUtils.TruncateAt.END);
        albumBox.addView(pArtist, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 28));

        FrameLayout miniLyricWrap = new FrameLayout(ctx);
        pMiniFallback = makeText("", 23, cTextSub(), false);
        pMiniFallback.setGravity(Gravity.CENTER);
        pMiniFallback.setMaxLines(2);
        pMiniFallback.setEllipsize(TextUtils.TruncateAt.END);
        pMiniFallback.setPadding(8, 0, 8, 0);
        miniLyricWrap.addView(pMiniFallback, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        pMiniKaraoke = new BridgeKaraokeView(ctx);
        pMiniKaraoke.setPaddingPx(8, 2);
        pMiniKaraoke.setMaxRows(2);
        pMiniKaraoke.setVisibility(View.GONE);
        miniLyricWrap.addView(pMiniKaraoke, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        miniLyricWrap.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { toggleAlbumLyrics(); }
        });
        albumBox.addView(miniLyricWrap, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 74));

        center.addView(albumBox, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Lyrics Box (5 lines, center line is BridgeKaraokeView with LyricFit)
        lyricsBox = new LinearLayout(ctx);
        lyricsBox.setOrientation(LinearLayout.VERTICAL);
        lyricsBox.setGravity(Gravity.CENTER);
        lyricsBox.setVisibility(View.GONE);
        lyricsBox.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { toggleAlbumLyrics(); }
        });

        FrameLayout lyrBody = new FrameLayout(ctx);
        lyricsLinesBox = new LinearLayout(ctx);
        lyricsLinesBox.setOrientation(LinearLayout.VERTICAL);
        lyricsLinesBox.setGravity(Gravity.CENTER);

        int[] lyrHeights = { 42, 86, 46, 42, 40 };
        int[] lyrSizes = { 17, 30, 18, 17, 16 };
        for (int i = 0; i < 5; i++) {
            if (i == 1) {
                pMainKaraoke = new BridgeKaraokeView(ctx);
                pMainKaraoke.setPaddingPx(8, 2);
                pMainKaraoke.setMaxRows(2);
                pMainKaraoke.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) { toggleAlbumLyrics(); }
                });
                lyricsLinesBox.addView(pMainKaraoke, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, lyrHeights[i]));
            } else {
                TextView tv = makeText("", lyrSizes[i], cTextSub(), false);
                tv.setGravity(Gravity.CENTER);
                tv.setIncludeFontPadding(false);
                tv.setMaxLines(2);
                tv.setEllipsize(TextUtils.TruncateAt.END);
                tv.setPadding(6, 0, 6, 0);
                pLyrLines[i] = tv;
                lyricsLinesBox.addView(tv, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, lyrHeights[i]));
            }
        }
        lyrBody.addView(lyricsLinesBox, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        pLyrEmpty = makeText("재생 중인 곡 없음", 21, cTextSub(), false);
        pLyrEmpty.setGravity(Gravity.CENTER);
        pLyrEmpty.setMaxLines(7);
        pLyrEmpty.setEllipsize(TextUtils.TruncateAt.END);
        pLyrEmpty.setPadding(12, 12, 12, 12);
        pLyrEmpty.setVisibility(View.GONE);
        lyrBody.addView(pLyrEmpty, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        lyricsBox.addView(lyrBody, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        pLyrSong = makeText("", 20, cTextPrimary(), true);
        pLyrSong.setGravity(Gravity.CENTER);
        pLyrSong.setSingleLine(true);
        pLyrSong.setEllipsize(TextUtils.TruncateAt.END);
        lyricsBox.addView(pLyrSong, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 36));

        center.addView(lyricsBox, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        col.addView(center, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Interactive touch/drag SeekBar (with 2.2s optimistic seek hold)
        pSeek = new SeekBar(ctx);
        pSeek.setMax(1000);
        pSeek.setPadding(10, 6, 10, 6);
        pSeek.setOnTouchListener(new View.OnTouchListener() {
            @Override public boolean onTouch(View v, MotionEvent event) {
                int a = event.getActionMasked();
                if (a == MotionEvent.ACTION_DOWN || a == MotionEvent.ACTION_MOVE) {
                    if (v.getParent() != null) v.getParent().requestDisallowInterceptTouchEvent(true);
                } else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
                    if (v.getParent() != null) v.getParent().requestDisallowInterceptTouchEvent(false);
                }
                return false;
            }
        });
        pSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (fromUser && nowPlaying != null && nowPlaying.durMs > 0L) {
                    long target = (nowPlaying.durMs * progress) / 1000L;
                    pPos.setText(BridgeThemePalette.formatDuration(target));
                }
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) { userSeeking = true; }
            @Override public void onStopTrackingTouch(SeekBar seekBar) {
                userSeeking = false;
                BridgeModels.NowPlaying np = nowPlaying;
                if (bridge != null && connected && np != null && !np.pkg.isEmpty() && np.durMs > 0L) {
                    long target = (np.durMs * seekBar.getProgress()) / 1000L;
                    performSeek(np, target);
                }
            }
        });
        col.addView(pSeek, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 30));

        // Time row
        LinearLayout times = new LinearLayout(ctx);
        times.setOrientation(LinearLayout.HORIZONTAL);
        pPos = makeText("0:00", 19, cTextSub(), false);
        pPos.setGravity(Gravity.LEFT | Gravity.CENTER_VERTICAL);
        pDur = makeText("0:00", 19, cTextSub(), false);
        pDur.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
        times.addView(pPos, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        times.addView(pDur, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        col.addView(times, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 26));

        // Circular transport controls: 72 / 90 / 72
        LinearLayout ctrls = new LinearLayout(ctx);
        ctrls.setOrientation(LinearLayout.HORIZONTAL);
        ctrls.setGravity(Gravity.CENTER);

        pCtrlPrev = makeIconBtn(R.drawable.mb_ic_ctrl_prev, 16, "이전 곡", new View.OnClickListener() {
            @Override public void onClick(View v) { sendSimpleCtrl("prev"); }
        });
        pCtrlPlay = makeIconBtn(R.drawable.mb_ic_ctrl_play, 19, "재생 또는 일시정지", new View.OnClickListener() {
            @Override public void onClick(View v) { sendSimpleCtrl("toggle"); }
        });
        pCtrlNext = makeIconBtn(R.drawable.mb_ic_ctrl_next, 16, "다음 곡", new View.OnClickListener() {
            @Override public void onClick(View v) { sendSimpleCtrl("next"); }
        });

        ctrls.addView(pCtrlPrev, new LinearLayout.LayoutParams(72, 72));
        LinearLayout.LayoutParams playLp = new LinearLayout.LayoutParams(90, 90);
        playLp.leftMargin = 28;
        playLp.rightMargin = 28;
        ctrls.addView(pCtrlPlay, playLp);
        ctrls.addView(pCtrlNext, new LinearLayout.LayoutParams(72, 72));

        LinearLayout.LayoutParams ctLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 94);
        ctLp.bottomMargin = 8;
        col.addView(ctrls, ctLp);

        // Icon-only ★/♥ · shuffle · repeat row
        LinearLayout extras = new LinearLayout(ctx);
        extras.setOrientation(LinearLayout.HORIZONTAL);

        pBtnLike = makeIconBtn(R.drawable.mb_ic_ctrl_star, 9, "좋아요", new View.OnClickListener() {
            @Override public void onClick(View v) { sendToggleCtrl("like"); }
        });
        pBtnShuffle = makeIconBtn(R.drawable.mb_ic_ctrl_shuffle, 9, "랜덤", new View.OnClickListener() {
            @Override public void onClick(View v) { sendToggleCtrl("shuffle"); }
        });
        pBtnRepeat = makeIconBtn(R.drawable.mb_ic_ctrl_repeat, 9, "반복", new View.OnClickListener() {
            @Override public void onClick(View v) { sendToggleCtrl("repeat"); }
        });

        extras.addView(pBtnLike, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        LinearLayout.LayoutParams shLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        shLp.leftMargin = 4;
        extras.addView(pBtnShuffle, shLp);
        LinearLayout.LayoutParams rpLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        rpLp.leftMargin = 4;
        extras.addView(pBtnRepeat, rpLp);

        col.addView(extras, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 52));
        return col;
    }

    private FrameLayout makeModeTab(String label, final int mode) {
        FrameLayout box = new FrameLayout(ctx);
        TextView tv = makeText(label, 21, cTextPrimary(), true);
        tv.setGravity(Gravity.CENTER);
        tv.setSingleLine(true);
        View line = new View(ctx);
        box.addView(tv, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        box.addView(line, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 4, Gravity.BOTTOM));
        box.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { setViewMode(mode); }
        });
        if (mode == MODE_LIST) { pModeList = tv; pModeListLine = line; }
        else if (mode == MODE_PLAYER) { pModeAlbum = tv; pModeAlbumLine = line; }
        else { pModeLyrics = tv; pModeLyricsLine = line; }
        return box;
    }

    private ImageView makeIconBtn(int resId, int pad, String desc, View.OnClickListener onClick) {
        ImageView iv = new ImageView(ctx);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        iv.setPadding(pad, pad, pad, pad);
        iv.setImageResource(resId);
        iv.setContentDescription(desc);
        iv.setOnClickListener(onClick);
        return iv;
    }

    private TextView makeText(String s, int px, int color, boolean bold) {
        TextView tv = new TextView(ctx);
        tv.setText(s);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_PX, px);
        tv.setTextColor(color);
        tv.setTypeface(BridgeThemePalette.font(ctx, bold), Typeface.NORMAL);
        return tv;
    }

    private void adjustArtSizeForHeight(int h) {
        if (pArtFrame == null || h <= 0) return;
        int artDim = h < 600 ? 142 : 168;
        ViewGroup.LayoutParams lp = pArtFrame.getLayoutParams();
        if (lp != null && lp.width != artDim) {
            lp.width = artDim;
            lp.height = artDim;
            pArtFrame.setLayoutParams(lp);
        }
    }

    // ── Theme Styling ─────────────────────────────────────────────────────────

    private void applyThemeColors() {
        if (root == null) return;
        int rootBg = cRoot();
        int surf = cSurface();
        int press = cPressed();
        int primary = cTextPrimary();
        int sub = cTextSub();
        int bar = cAccentBar();

        root.setBackgroundColor(rootBg);
        listShell.setBackgroundColor(rootBg);
        playerShell.setBackgroundColor(rootBg);

        listAppBtn.setBackground(BridgeThemePalette.touchCard(surf, press, 0, 0, 4f));
        listTabBrowse.setBackground(BridgeThemePalette.touchCard(surf, press, 0, 0, 4f));
        listTabQueue.setBackground(BridgeThemePalette.touchCard(surf, press, 0, 0, 4f));
        listModeAlbum.setBackground(BridgeThemePalette.touchCard(surf, press, 0, 0, 4f));
        listModeLyrics.setBackground(BridgeThemePalette.touchCard(surf, press, 0, 0, 4f));
        listOpenFull.setBackground(BridgeThemePalette.touchCard(surf, press, 0, 0, 4f));
        listBrowseLine.setBackgroundColor(bar);
        listQueueLine.setBackgroundColor(bar);
        listModeAlbum.setTextColor(primary);
        listModeLyrics.setTextColor(primary);
        listOpenFull.setTextColor(primary);

        listBackBtn.setBackground(BridgeThemePalette.touchCard(surf, press, 0, 0, 4f));
        listBackBtn.setTextColor(primary);
        listCrumbTitle.setTextColor(primary);
        listPageInfo.setTextColor(sub);
        listRowsContainer.setBackgroundColor(surf);
        listEmptyView.setTextColor(sub);
        listPagePrev.setBackground(BridgeThemePalette.touchCard(surf, press, 0, 0, 4f));
        listPageNext.setBackground(BridgeThemePalette.touchCard(surf, press, 0, 0, 4f));
        listPagePrev.setTextColor(primary);
        listPageNext.setTextColor(primary);

        listMiniPlayer.setBackgroundColor(surf);
        miniTitle.setTextColor(primary);
        miniSub.setTextColor(sub);
        miniPrev.setBackground(BridgeThemePalette.touchCircle(press, bar, 0, 0));
        miniPlay.setBackground(BridgeThemePalette.touchCircle(bar, press, 0, 0));
        miniNext.setBackground(BridgeThemePalette.touchCircle(press, bar, 0, 0));
        miniPrev.setColorFilter(BridgeThemePalette.tintColorFilter(primary));
        miniPlay.setColorFilter(BridgeThemePalette.tintColorFilter(0xFFFFFFFF));
        miniNext.setColorFilter(BridgeThemePalette.tintColorFilter(primary));

        // Player / Lyrics shell
        pAppLabel.setTextColor(primary);
        pModeList.setBackground(BridgeThemePalette.touchCard(surf, press, 0, 0, 4f));
        pModeAlbum.setBackground(BridgeThemePalette.touchCard(surf, press, 0, 0, 4f));
        pModeLyrics.setBackground(BridgeThemePalette.touchCard(surf, press, 0, 0, 4f));
        pModeListLine.setBackgroundColor(bar);
        pModeAlbumLine.setBackgroundColor(bar);
        pModeLyricsLine.setBackgroundColor(bar);
        pOpenFull.setBackground(BridgeThemePalette.touchCard(surf, press, 0, 0, 4f));
        pOpenFull.setTextColor(primary);

        pArtFrame.setBackgroundColor(surf);
        pTitle.setTextColor(primary);
        pArtist.setTextColor(sub);
        pMiniFallback.setTextColor(sub);
        pLyrEmpty.setTextColor(sub);
        pLyrSong.setTextColor(primary);

        pSeek.setProgressDrawable(BridgeThemePalette.seekProgressDrawable(cProgressBg(), cProgressFill()));
        pSeek.setThumb(BridgeThemePalette.seekThumbDrawable(0xFFFFFFFF, 16));
        pPos.setTextColor(sub);
        pDur.setTextColor(sub);

        pCtrlPrev.setBackground(BridgeThemePalette.touchCircle(surf, press, cRingNeutral(), 2));
        pCtrlPlay.setBackground(BridgeThemePalette.touchCircle(surf, press, cRingPlay(), 2));
        pCtrlNext.setBackground(BridgeThemePalette.touchCircle(surf, press, cRingNeutral(), 2));
        pCtrlPrev.setColorFilter(BridgeThemePalette.tintColorFilter(primary));
        pCtrlPlay.setColorFilter(BridgeThemePalette.tintColorFilter(primary));
        pCtrlNext.setColorFilter(BridgeThemePalette.tintColorFilter(primary));

        pBtnLike.setBackground(BridgeThemePalette.touchCard(surf, press, 0, 0, 4f));
        pBtnShuffle.setBackground(BridgeThemePalette.touchCard(surf, press, 0, 0, 4f));
        pBtnRepeat.setBackground(BridgeThemePalette.touchCard(surf, press, 0, 0, 4f));
    }

    // ── Mode & Controls ───────────────────────────────────────────────────────

    private void setViewMode(int mode) {
        if (mode < MODE_LIST || mode > MODE_LYRICS) return;
        if (viewMode == mode) return;
        viewMode = mode;
        showAppPicker = false;
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt(KEY_MODE, mode).apply();
        activeLyricIdx = -2;
        renderAll();
        syncTimer();
    }

    private void toggleAlbumLyrics() {
        if (viewMode == MODE_PLAYER) setViewMode(MODE_LYRICS);
        else if (viewMode == MODE_LYRICS) setViewMode(MODE_PLAYER);
    }

    private void sendSimpleCtrl(String cmd) {
        if (bridge == null || !connected) return;
        String pkg = (nowPlaying != null && !nowPlaying.pkg.isEmpty()) ? nowPlaying.pkg : selectedPkg;
        bridge.sendControl(cmd, pkg, 0L);
    }

    private void sendToggleCtrl(String cmd) {
        BridgeModels.NowPlaying np = nowPlaying;
        if (bridge == null || !connected || np == null || np.pkg.isEmpty()) return;
        long value = 0L;
        if ("shuffle".equals(cmd)) value = np.shuffle == 0 ? 1L : 0L;
        else if ("repeat".equals(cmd)) value = np.repeat == 0 ? 2L : (np.repeat == 2 ? 1L : 0L);
        toggledAt = SystemClock.elapsedRealtime();
        bridge.sendControl(cmd, np.pkg, value);
    }

    private void selectApp(BridgeModels.AppEntry app, boolean notifyPhone) {
        showAppPicker = false;
        musicPage = 0;
        appPage = 0;
        selectedPkg = app.pkg;
        stack.clear();
        browseItems.clear();
        browseLoading = false;
        browseError = "";
        deferredBrowse = false;
        showQueue = !app.canBrowse && app.hasQueue;
        if (notifyPhone && bridge != null && connected) {
            bridge.sendControl("selectApp", selectedPkg, 0L);
        }
        if (showQueue) renderListMode();
        else openRoot(selectedPkg);
    }

    private void openRoot(String pkg) {
        stack.clear();
        stack.add(new Crumb("", appLabel(pkg)));
        musicPage = 0;
        requestCurrentFolder();
    }

    private void requestCurrentFolder() {
        if (bridge == null || !connected || selectedPkg.isEmpty()) {
            renderListMode();
            return;
        }
        Crumb top = stack.isEmpty() ? new Crumb("", appLabel(selectedPkg)) : stack.get(stack.size() - 1);
        browseLoading = true;
        browseError = "";
        browseItems.clear();
        renderListMode();
        deferredBrowse = hidden;
        if (!hidden) bridge.requestBrowse(selectedPkg, top.id, 0, 80);
    }

    private void movePage(int delta) {
        int total = currentItemCount();
        int maxPage = Math.max(0, (total - 1) / PAGE_SIZE);
        if (showAppPicker) {
            appPage = Math.max(0, Math.min(maxPage, appPage + delta));
        } else {
            musicPage = Math.max(0, Math.min(maxPage, musicPage + delta));
        }
        renderListMode();
    }

    private void onListSlotClicked(int slot) {
        if (bridge == null || !connected) return;
        int page = showAppPicker ? appPage : musicPage;
        int idx = page * PAGE_SIZE + slot;
        if (showAppPicker) {
            if (idx >= 0 && idx < apps.size()) selectApp(apps.get(idx), true);
            return;
        }
        if (showQueue) {
            if (queueList == null || idx < 0 || idx >= queueList.items.size()) return;
            BridgeModels.QueueEntry qe = queueList.items.get(idx);
            String pkg = !queueList.pkg.isEmpty() ? queueList.pkg : selectedPkg;
            bridge.playItem(pkg, qe.mediaId, qe.queueId);
        } else {
            if (idx < 0 || idx >= browseItems.size()) return;
            BridgeModels.BrowseItem item = browseItems.get(idx);
            if (item.browsable && !item.playable) {
                stack.add(new Crumb(item.mediaId, item.title));
                musicPage = 0;
                requestCurrentFolder();
            } else if (item.playable) {
                bridge.playItem(selectedPkg, item.mediaId, -1L);
            } else if (item.browsable) {
                stack.add(new Crumb(item.mediaId, item.title));
                musicPage = 0;
                requestCurrentFolder();
            }
        }
    }

    // ── Rendering (0-IPC Direct View Updates) ─────────────────────────────────

    private void renderAll() {
        if (!attached || root == null) return;
        if (deferRender()) return;
        dirty = false;
        visibleArt.clear();
        if (viewMode == MODE_LIST) {
            listShell.setVisibility(View.VISIBLE);
            playerShell.setVisibility(View.GONE);
            renderListMode();
        } else {
            listShell.setVisibility(View.GONE);
            playerShell.setVisibility(View.VISIBLE);
            renderPlayerMode();
        }
    }

    private void renderListMode() {
        if (!attached || listShell == null) return;
        if (deferRender()) return;
        java.util.Arrays.fill(rowArtHashes, null);
        miniArtHash = null;
        visibleArt.clear();
        int accent = cAccentText();
        int primary = cTextPrimary();
        int sub = cTextSub();

        listAppBtn.setText(appLabel(selectedPkg) + (showAppPicker ? " ▲" : " ▼"));
        listAppBtn.setTextColor(showAppPicker ? accent : primary);
        listBrowseLine.setVisibility(!showAppPicker && !showQueue ? View.VISIBLE : View.INVISIBLE);
        listQueueLine.setVisibility(!showAppPicker && showQueue ? View.VISIBLE : View.INVISIBLE);
        listTabBrowse.setTextColor(!showAppPicker && !showQueue ? accent : sub);
        listTabQueue.setTextColor(!showAppPicker && showQueue ? accent : sub);

        boolean canBack = !showAppPicker && !showQueue && stack.size() > 1;
        listBackBtn.setVisibility(canBack ? View.VISIBLE : View.GONE);

        String crumb;
        if (showAppPicker) crumb = "음악 앱 선택";
        else if (showQueue) crumb = appLabel(selectedPkg) + " 대기열";
        else {
            Crumb top = stack.isEmpty() ? null : stack.get(stack.size() - 1);
            crumb = (top != null && !top.title.isEmpty()) ? top.title : appLabel(selectedPkg);
        }
        listCrumbTitle.setText(crumb);

        int total = currentItemCount();
        int totalPages = Math.max(1, (total + PAGE_SIZE - 1) / PAGE_SIZE);
        int curPage = showAppPicker ? appPage : musicPage;
        if (curPage >= totalPages) {
            curPage = Math.max(0, totalPages - 1);
            if (showAppPicker) appPage = curPage; else musicPage = curPage;
        }
        listPageInfo.setText(total > 0 ? (curPage + 1) + "/" + totalPages + " (" + total + ")" : "");

        String emptyMsg = null;
        if (!connected) emptyMsg = "스마트폰 앱을 연결하면\n음악 목록이 표시됩니다";
        else if (showAppPicker) {
            if (total == 0) emptyMsg = "사용 가능한 음악 앱이 없습니다";
        } else if (!showQueue && browseLoading) emptyMsg = "목록을 불러오는 중...";
        else if (!showQueue && !browseError.isEmpty()) emptyMsg = browseError;
        else if (total == 0) emptyMsg = showQueue ? "현재 대기열이 비어 있습니다" : "표시할 항목이 없습니다";

        if (emptyMsg != null) {
            listEmptyView.setText(emptyMsg);
            listEmptyView.setVisibility(View.VISIBLE);
            for (int i = 0; i < PAGE_SIZE; i++) rowBoxes[i].setVisibility(View.GONE);
            listPageBar.setVisibility(View.GONE);
        } else {
            listEmptyView.setVisibility(View.GONE);
            int start = curPage * PAGE_SIZE;
            for (int i = 0; i < PAGE_SIZE; i++) {
                int idx = start + i;
                if (idx >= total) {
                    rowBoxes[i].setVisibility(View.GONE);
                    continue;
                }
                rowBoxes[i].setVisibility(View.VISIBLE);
                String rTitle, rSub, rArt, rTrail;
                boolean playingRow;
                if (showAppPicker) {
                    BridgeModels.AppEntry app = apps.get(idx);
                    playingRow = app.pkg.equals(selectedPkg);
                    rTitle = app.label;
                    rSub = app.active ? "재생 중" : (app.canBrowse ? "탐색 가능" : (app.hasQueue ? "대기열" : "검색 재생"));
                    rTrail = playingRow ? "✓" : "";
                    rArt = "";
                } else if (showQueue) {
                    BridgeModels.QueueEntry qe = queueList.items.get(idx);
                    rTitle = qe.title;
                    rSub = qe.artist;
                    rArt = qe.artHash;
                    playingRow = queueList.activeQueueId >= 0
                        ? qe.queueId == queueList.activeQueueId : isPlaying(qe.title, qe.artist);
                    rTrail = playingRow ? "재생 중" : formatMsShort(qe.durationMs);
                } else {
                    BridgeModels.BrowseItem bi = browseItems.get(idx);
                    rTitle = bi.title;
                    rSub = bi.subtitle;
                    rArt = bi.artHash;
                    playingRow = bi.playable && isPlaying(bi.title, bi.subtitle);
                    boolean folder = bi.browsable && !bi.playable;
                    rTrail = playingRow ? "재생 중" : (folder ? "›" : formatMsShort(bi.durationMs));
                }

                int style = (darkTheme ? 3 : 1) + (playingRow ? 1 : 0);
                if (rowStyles[i] != style) {
                    rowStyles[i] = style;
                    rowBoxes[i].setBackground(BridgeThemePalette.touchRow(
                            playingRow ? cRowActive() : cSurface(), cPressed()));
                }
                rowTitles[i].setText(rTitle.isEmpty() ? "(이름 없음)" : rTitle);
                rowTitles[i].setTextColor(playingRow ? accent : primary);
                rowSubs[i].setText(rSub);
                rowSubs[i].setTextColor(sub);
                rowSubs[i].setVisibility(rSub.isEmpty() ? View.GONE : View.VISIBLE);
                rowTrails[i].setText(rTrail);
                rowTrails[i].setTextColor(playingRow ? accent : sub);

                rowArtHashes[i] = rArt;
                Bitmap thumb = thumbFor(rArt);
                if (thumb != null) {
                    rowArts[i].setImageBitmap(thumb);
                    rowArts[i].setVisibility(View.VISIBLE);
                } else {
                    rowArts[i].setImageDrawable(null);
                    rowArts[i].setVisibility(View.GONE);
                }
            }
            listPageBar.setVisibility(totalPages > 1 ? View.VISIBLE : View.GONE);
        }

        // Mini player bar
        if (nowPlaying != null && !nowPlaying.title.isEmpty()) {
            miniTitle.setText(nowPlaying.title);
            miniSub.setText(nowPlaying.artist.isEmpty() ? appLabel(nowPlaying.pkg) : nowPlaying.artist);
            miniPlay.setImageResource(nowPlaying.playing ? R.drawable.mb_ic_ctrl_pause : R.drawable.mb_ic_ctrl_play);
            miniArtHash = nowPlaying.artHash;
            Bitmap npThumb = thumbFor(miniArtHash);
            if (npThumb != null) {
                miniArt.setImageBitmap(npThumb);
                miniArt.setVisibility(View.VISIBLE);
            } else {
                miniArt.setVisibility(View.GONE);
            }
        } else {
            miniTitle.setText("재생 중인 곡 없음");
            miniSub.setText(connected ? (transport + " 연결됨") : "스마트폰 연결 대기");
            miniPlay.setImageResource(R.drawable.mb_ic_ctrl_play);
            miniArt.setVisibility(View.GONE);
        }
    }

    private void renderPlayerMode() {
        if (!attached || playerShell == null) return;
        if (deferRender()) return;
        heroArtHash = null;
        visibleArt.clear();
        BridgeModels.NowPlaying np = nowPlaying;
        String pkg = (np == null || np.pkg.isEmpty()) ? selectedPkg : np.pkg;
        String app = (np == null || np.appLabel.isEmpty()) ? appLabel(pkg) : np.appLabel;
        String title = (np == null || np.title.isEmpty()) ? "재생 중인 곡 없음" : np.title;
        String artist = (np == null) ? (connected ? "" : "스마트폰 연결 대기") : np.artist;

        pAppLabel.setText("/ " + app);
        stylePlayerModeTab(pModeList, pModeListLine, viewMode == MODE_LIST);
        stylePlayerModeTab(pModeAlbum, pModeAlbumLine, viewMode == MODE_PLAYER);
        stylePlayerModeTab(pModeLyrics, pModeLyricsLine, viewMode == MODE_LYRICS);

        boolean album = viewMode == MODE_PLAYER;
        albumBox.setVisibility(album ? View.VISIBLE : View.GONE);
        lyricsBox.setVisibility(album ? View.GONE : View.VISIBLE);

        if (album) {
            heroArtHash = np == null ? null : np.artHash;
            Bitmap bmp = thumbFor(heroArtHash);
            if (bmp != null) {
                pArtImg.setImageBitmap(bmp);
                pArtImg.setVisibility(View.VISIBLE);
                pArtFallback.setVisibility(View.GONE);
            } else {
                pArtImg.setVisibility(View.GONE);
                pArtFallback.setVisibility(View.VISIBLE);
            }
            pTitle.setText(title);
            pArtist.setText(artist);
        } else {
            pLyrSong.setText(artist.isEmpty() ? title : title + " · " + artist);
        }

        pCtrlPlay.setImageResource(np != null && np.playing ? R.drawable.mb_ic_ctrl_pause : R.drawable.mb_ic_ctrl_play);

        boolean liked = np != null && np.liked;
        boolean shuffle = np != null && np.shuffle != 0;
        int repeat = np == null ? 0 : np.repeat;
        String label = (np != null && !np.likeLabel.isEmpty()) ? np.likeLabel
            : (BridgeModels.PKG_APPLE_MUSIC.equals(pkg) ? "별표" : "좋아요");
        boolean star = "별표".equals(label) || "즐겨찾기".equals(label);
        bindPlayerToggle(pBtnLike, star
            ? (liked ? R.drawable.mb_ic_ctrl_star_on : R.drawable.mb_ic_ctrl_star)
            : (liked ? R.drawable.mb_ic_ctrl_heart_on : R.drawable.mb_ic_ctrl_heart), liked);
        bindPlayerToggle(pBtnShuffle, shuffle ? R.drawable.mb_ic_ctrl_shuffle_on : R.drawable.mb_ic_ctrl_shuffle, shuffle);
        bindPlayerToggle(pBtnRepeat, repeat == 1 ? R.drawable.mb_ic_ctrl_repeat_one
            : (repeat == 2 ? R.drawable.mb_ic_ctrl_repeat_on : R.drawable.mb_ic_ctrl_repeat), repeat != 0);

        activeLyricIdx = -2;
        updateDynamicPlayback(true);
    }

    private void stylePlayerModeTab(TextView tv, View line, boolean active) {
        tv.setTextColor(active ? cAccentText() : cTextSub());
        line.setVisibility(active ? View.VISIBLE : View.INVISIBLE);
    }

    private void bindPlayerToggle(ImageView iv, int iconRes, boolean on) {
        iv.setImageResource(iconRes);
        iv.setColorFilter(BridgeThemePalette.tintColorFilter(on ? cAccentText() : cTextSub()));
    }

    private void updateDynamicPlayback(boolean forceBind) {
        if (!attached || viewMode == MODE_LIST || deferRender()) return;
        BridgeModels.NowPlaying np = nowPlaying;
        long rawPos = currentPositionMs();
        long dur = np == null ? 0L : np.durMs;

        if (!userSeeking) {
            long posSec = rawPos / 1000L;
            long durSec = dur / 1000L;
            int prog = dur > 0L ? (int) ((rawPos * 1000L) / dur) : 0;
            if (forceBind || posSec != lastDrawnPosSec) {
                lastDrawnPosSec = posSec;
                pPos.setText(BridgeThemePalette.formatDuration(rawPos));
            }
            if (forceBind || durSec != lastDrawnDurSec) {
                lastDrawnDurSec = durSec;
                pDur.setText(BridgeThemePalette.formatDuration(dur));
            }
            if (forceBind || prog != lastDrawnSeekProg) {
                lastDrawnSeekProg = prog;
                pSeek.setProgress(prog);
            }
        }

        boolean hasLyrics = !lines.isEmpty();
        if (viewMode == MODE_PLAYER) {
            if (!hasLyrics) {
                pMiniKaraoke.setVisibility(View.GONE);
                pMiniFallback.setVisibility(View.VISIBLE);
                if (!lyricMessage.equals(lastMiniMessage)) {
                    lastMiniMessage = lyricMessage;
                    int nl = lyricMessage.indexOf('\n');
                    pMiniFallback.setText(nl < 0 ? lyricMessage : lyricMessage.substring(0, nl));
                }
                return;
            }
            pMiniFallback.setVisibility(View.GONE);
            pMiniKaraoke.setVisibility(View.VISIBLE);
            pMiniKaraoke.setWholeLines(wholeLines);
            long pos = rawPos + currentOffsetMs();
            int idx = Math.max(0, LrcParser.activeIndex(lines, pos));
            if (forceBind || idx != activeLyricIdx) {
                activeLyricIdx = idx;
                pMiniKaraoke.bindLine(lines.get(idx), lineEndFor(idx), 25f, cUnsung(), cSung(), pos, false, true);
            } else {
                pMiniKaraoke.updateTime(pos);
            }
        } else {
            if (!hasLyrics) {
                lyricsLinesBox.setVisibility(View.GONE);
                pLyrEmpty.setVisibility(View.VISIBLE);
                if (!lyricMessage.equals(lastFullMessage)) {
                    lastFullMessage = lyricMessage;
                    pLyrEmpty.setText(lyricMessage.substring(0, Math.min(400, lyricMessage.length())));
                }
                return;
            }
            pLyrEmpty.setVisibility(View.GONE);
            lyricsLinesBox.setVisibility(View.VISIBLE);
            pMainKaraoke.setWholeLines(wholeLines);
            long pos = rawPos + currentOffsetMs();
            int idx = Math.max(0, LrcParser.activeIndex(lines, pos));
            if (forceBind || idx != activeLyricIdx) {
                activeLyricIdx = idx;
                pMainKaraoke.bindLine(lines.get(idx), lineEndFor(idx), 30f, cUnsung(), cSung(), pos, false, true);
                int[] lineColors = darkTheme ? NIGHT_LINES : DAY_LINES;
                for (int i = 0; i < 5; i++) {
                    if (i == 1 || pLyrLines[i] == null) continue;
                    int li = idx + i - 1;
                    pLyrLines[i].setText((li >= 0 && li < lines.size()) ? lines.get(li).text : "");
                    pLyrLines[i].setTextColor(lineColors[i]);
                }
            } else {
                pMainKaraoke.updateTime(pos);
            }
        }
    }

    // ── 1.0.219 Busy-CPU wholeLines + Smart Karaoke Tick ──────────────────────

    private boolean shouldTick() {
        return attached && !hidden && viewMode != MODE_LIST && nowPlaying != null && nowPlaying.playing;
    }

    private void syncTimer() {
        ui.removeCallbacks(karaokeTick);
        if (shouldTick()) scheduleKaraoke();
    }

    private void scheduleKaraoke() {
        long wait = nextKaraokeDelay();
        tickDue = SystemClock.elapsedRealtime() + wait;
        ui.removeCallbacks(karaokeTick);
        ui.postDelayed(karaokeTick, wait);
    }

    private void noteLateness(long late) {
        if (wholeLines || lines.isEmpty() || late <= 150L) return;
        long now = SystemClock.elapsedRealtime();
        lateAt[lateTicks++ % lateAt.length] = now;
        if (lateTicks < lateAt.length || now - lateAt[lateTicks % lateAt.length] > 10000L) return;
        Log.i(TAG, "lyrics: car is busy, switching to whole lines for this song");
        wholeLines = true;
        if (pMiniKaraoke != null) pMiniKaraoke.setWholeLines(true);
        if (pMainKaraoke != null) pMainKaraoke.setWholeLines(true);
        activeLyricIdx = -2;
    }

    private long nextKaraokeDelay() {
        long pos = currentPositionMs();
        long wait = 1000L - (pos % 1000L);
        if (lines.isEmpty()) return Math.max(16L, wait);
        pos += currentOffsetMs();
        int idx = LrcParser.activeIndex(lines, pos);
        if (idx + 1 < lines.size()) {
            wait = Math.min(wait, lines.get(idx + 1).timeMs - pos);
        }
        if (idx >= 0 && !wholeLines) {
            List<LrcParser.Word> words = lines.get(idx).words;
            for (int i = 0; i < words.size(); i++) {
                LrcParser.Word w = words.get(i);
                if (pos >= w.startMs && pos <= w.endMs + BridgeKaraokeView.SETTLE_MS) return 33L;
                if (w.startMs > pos) {
                    wait = Math.min(wait, w.startMs - pos);
                    break;
                }
            }
        }
        return Math.max(16L, wait);
    }

    // ── Optimistic 2.2s Seek & Position Calculation ───────────────────────────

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
        long pos;
        if (hasActivePendingSeek(np, now)) {
            pos = pendingSeekTargetMs + (np.playing ? Math.max(0L, now - pendingSeekAnchorElapsed) : 0L);
        } else {
            pos = np.posMs + (np.playing ? Math.max(0L, now - positionAnchor) : 0L);
        }
        if (np.durMs > 0L && pos > np.durMs) pos = np.durMs;
        return Math.max(0L, pos);
    }

    private void performSeek(BridgeModels.NowPlaying np, long target) {
        long clamped = Math.max(0L, np.durMs > 0L ? Math.min(np.durMs, target) : target);
        long now = SystemClock.elapsedRealtime();
        pendingSeekTargetMs = clamped;
        pendingSeekAnchorElapsed = now;
        pendingSeekUntilElapsed = now + 2200L;
        pendingSeekTrackKey = trackKey(np);
        activeLyricIdx = -2;
        lastDrawnPosSec = -1L;
        lastDrawnSeekProg = -1;
        bridge.sendControl("seekTo", np.pkg, clamped);
        updateDynamicPlayback(true);
    }

    private int currentOffsetMs() {
        return lyricsStore == null ? 0 : lyricsStore.getOffsetMs(lyricsKey);
    }

    private long lineEndFor(int idx) {
        if (idx < 0 || idx >= lines.size()) return 0L;
        if (idx + 1 < lines.size()) return lines.get(idx + 1).timeMs;
        LrcParser.Line ln = lines.get(idx);
        if (ln.endMs > ln.timeMs) return ln.endMs;
        return (nowPlaying != null && nowPlaying.durMs > ln.timeMs) ? nowPlaying.durMs : ln.timeMs + 4000L;
    }

    // ── Lyrics Loading Pipeline ───────────────────────────────────────────────

    private void resetLyrics(String key) {
        deferredLyrics = false;
        lyricsKey = key;
        lines = Collections.emptyList();
        wholeLines = false;
        lateTicks = 0;
        activeLyricIdx = -2;
        lookupPending = !key.isEmpty();
        lyricMessage = lookupPending ? "가사를 불러오는 중…" : "재생 중인 곡 없음";
    }

    private void loadLyrics(final BridgeModels.NowPlaying np) {
        if (bridge != null) {
            BridgeModels.LyricsResp cached = bridge.getCachedLyrics(lyricsKey);
            if (cached != null && cached.found) {
                applyLyrics(cached);
                maybeUpgradeLyrics(lyricsKey, np, cached);
                return;
            }
        }
        if (lyricsStore != null) {
            lyricsStore.lookupAsync(np.title, np.artist, new K8LocalLyricsStore.LookupCallback() {
                @Override public void onResult(String key, BridgeModels.LyricsResp local) {
                    if (!attached || !lookupPending || !key.equals(lyricsKey)) return;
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
        } else if (bridge != null && connected) {
            bridge.requestLyrics(np.title, np.artist, np.durMs, false);
        } else {
            applyLyrics(null);
        }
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
        String synced = (resp != null && resp.found) ? resp.syncedLrc : "";
        lines = LrcParser.parseCached(synced);
        lyricMessage = (resp != null && resp.found && !resp.plain.trim().isEmpty())
            ? resp.plain.trim() : "표시할 가사가 없습니다";
        activeLyricIdx = -2;
        if (viewMode != MODE_LIST) updateDynamicPlayback(true);
        syncTimer();
    }

    // ── CarBridgeContract.Listener ────────────────────────────────────────────

    @Override public void onConnectionChanged(boolean c, String t, String dev) {
        if (!attached) return;
        connected = c;
        transport = t == null ? CarBridgeContract.TRANSPORT_NONE : t;
        if (!c) {
            deferredBrowse = false;
            showAppPicker = false;
            musicPage = 0;
            appPage = 0;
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
            queueList = new BridgeModels.QueueList("", -1L, Collections.<BridgeModels.QueueEntry>emptyList());
            if (thumbs != null) thumbs.cancelCallback(thumbReady);
            syncTimer();
        }
        renderAll();
    }

    @Override public void onAppsUpdated(List<BridgeModels.AppEntry> updated) {
        if (!attached) return;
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
        for (int i = 0; i < apps.size(); i++) {
            BridgeModels.AppEntry app = apps.get(i);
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
        } else if (!found && preferred != null) {
            selectApp(preferred, false);
            return;
        }
        if (viewMode == MODE_LIST) renderListMode();
    }

    private static boolean sameTrackUi(BridgeModels.NowPlaying a, BridgeModels.NowPlaying b) {
        if (a == b) return true;
        if (a == null || b == null) return false;
        return a.pkg.equals(b.pkg) && a.title.equals(b.title) && a.artist.equals(b.artist)
            && a.artHash.equals(b.artHash) && a.playing == b.playing && a.durMs == b.durMs
            && a.liked == b.liked && a.canLike == b.canLike && a.likeLabel.equals(b.likeLabel)
            && a.shuffle == b.shuffle && a.repeat == b.repeat;
    }

    @Override public void onNowPlaying(BridgeModels.NowPlaying np) {
        if (!attached) return;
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

        boolean posOnly = sameTrackUi(prev, np);
        if (posOnly) retryMissingArt();
        if (viewMode == MODE_LIST && posOnly) return;
        String key = (np == null || np.title.trim().isEmpty()) ? "" : K8LocalLyricsStore.keyFor(np.title, np.artist);
        if (!key.equals(lyricsKey)) {
            resetLyrics(key);
            deferredLyrics = hidden && lookupPending;
            if (!hidden && lookupPending) loadLyrics(np);
            posOnly = false;
        }
        if (posOnly) {
            updateDynamicPlayback(false);
        } else {
            renderAll();
        }
        syncTimer();
    }

    @Override public void onQueueUpdated(BridgeModels.QueueList queue) {
        if (!attached) return;
        queueList = queue == null
            ? new BridgeModels.QueueList("", -1L, Collections.<BridgeModels.QueueEntry>emptyList())
            : queue;
        if (viewMode == MODE_LIST && showQueue) renderListMode();
    }

    @Override public void onBrowseResult(BridgeModels.BrowseResp resp) {
        if (!attached || resp == null) return;
        if (!resp.pkg.equals(selectedPkg) || stack.isEmpty()
                || !stack.get(stack.size() - 1).id.equals(resp.parentId)) return;
        browseLoading = false;
        browseItems.clear();
        musicPage = 0;
        if (resp.ok) {
            browseError = "";
            if (!resp.items.isEmpty()) {
                browseItems.addAll(resp.items);
            } else if (resp.hasSections()) {
                for (int i = 0; i < resp.sections.size(); i++) {
                    browseItems.addAll(resp.sections.get(i).items);
                }
            }
            if (!resp.parentTitle.isEmpty() && !stack.isEmpty()) {
                Crumb top = stack.get(stack.size() - 1);
                if (top.id.equals(resp.parentId)) {
                    stack.set(stack.size() - 1, new Crumb(top.id, resp.parentTitle));
                }
            }
        } else {
            browseError = resp.error.isEmpty()
                ? "이 앱은 외부 탐색이 제한됩니다.\n[대기열] 탭을 이용해 주세요." : resp.error;
        }
        if (viewMode == MODE_LIST && !showQueue) renderListMode();
    }

    @Override public void onArtLoaded(String artHash, byte[] jpeg) {
        if (!attached || thumbs == null || artHash == null || artHash.isEmpty()
                || jpeg == null || jpeg.length == 0) return;
        if (visibleArt.contains(artHash) && !deferRender()) {
            thumbs.decodeAsync(artHash, jpeg, thumbReady);
        }
    }

    @Override public void onLyricsLoaded(BridgeModels.LyricsResp resp) {
        if (!attached || resp == null || lyricsStore == null) return;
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

    @Override public void onNotificationsChanged() { }

    @Override public void onError(String message) {
        if (!attached || hidden || message == null || message.isEmpty() || CarBridgeService.stageVisible
                || SystemClock.elapsedRealtime() - toggledAt > TOGGLE_ANSWER_MS) return;
        toggledAt = -TOGGLE_ANSWER_MS;
        Toast.makeText(ctx, message, Toast.LENGTH_LONG).show();
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private int currentItemCount() {
        if (showAppPicker) return apps.size();
        if (showQueue) {
            return (queueList == null || (!queueList.pkg.isEmpty() && !queueList.pkg.equals(selectedPkg)))
                ? 0 : queueList.items.size();
        }
        return browseItems.size();
    }

    private boolean isPlaying(String title, String artist) {
        return nowPlaying != null && selectedPkg.equals(nowPlaying.pkg)
            && !title.isEmpty() && title.equals(nowPlaying.title)
            && (artist.isEmpty() || nowPlaying.artist.isEmpty() || artist.equals(nowPlaying.artist));
    }

    private String appLabel(String pkg) {
        if (pkg == null || pkg.isEmpty()) return "음악 앱";
        for (int i = 0; i < apps.size(); i++) {
            if (apps.get(i).pkg.equals(pkg)) return apps.get(i).label;
        }
        return BridgeModels.defaultAppLabel(pkg);
    }

    private Bitmap thumbFor(String hash) {
        if (hash == null || hash.isEmpty() || thumbs == null) return null;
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

    private long artRetryAt;

    /** A cover answer can get lost with the connection. ArtCache limits each cover to one request in 15 seconds. */
    private void retryMissingArt() {
        long now = SystemClock.elapsedRealtime();
        if (now < artRetryAt || hidden) return;
        artRetryAt = now + 2000L;
        for (String hash : new java.util.ArrayList<String>(visibleArt)) {
            if (thumbs != null && thumbs.getCached(hash) == null) thumbFor(hash);
        }
    }

    private void applyDecodedThumb(String hash, Bitmap bmp) {
        if (!visibleArt.contains(hash) || deferRender()) return;
        if (viewMode == MODE_LIST) {
            for (int i = 0; i < PAGE_SIZE; i++) {
                if (!hash.equals(rowArtHashes[i])) continue;
                rowArts[i].setImageBitmap(bmp);
                rowArts[i].setVisibility(View.VISIBLE);
            }
            if (hash.equals(miniArtHash)) {
                miniArt.setImageBitmap(bmp);
                miniArt.setVisibility(View.VISIBLE);
            }
        } else if (viewMode == MODE_PLAYER && hash.equals(heroArtHash)) {
            pArtImg.setImageBitmap(bmp);
            pArtImg.setVisibility(View.VISIBLE);
            pArtFallback.setVisibility(View.GONE);
        }
    }

    private static String formatMsShort(long ms) {
        return ms <= 0L ? "" : BridgeThemePalette.formatDuration(ms);
    }

    /**
     * Passes taps and seekbar drags through to child Views while capturing clear vertical swipes
     * (page flip) and left-edge right swipes (close split panel).
     */
    private final class SwipeHostFrame extends FrameLayout {
        private float downX, downY;
        private boolean consumed;

        SwipeHostFrame(Context c) {
            super(c);
        }

        @Override public boolean onInterceptTouchEvent(MotionEvent ev) {
            if (userSeeking) return false;
            int action = ev.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                downX = ev.getX();
                downY = ev.getY();
                consumed = false;
                return false;
            }
            if (action == MotionEvent.ACTION_MOVE && !consumed) {
                float dx = ev.getX() - downX;
                float dy = ev.getY() - downY;
                if (Math.abs(dy) > 54f && Math.abs(dy) > Math.abs(dx) * 1.4f) {
                    consumed = true;
                    final int delta = dy < 0f ? 1 : -1;
                    ui.post(new Runnable() {
                        @Override public void run() {
                            if (callbacks != null) callbacks.onStepPage(delta);
                        }
                    });
                    return true;
                }
                if (downX < 40f && dx > 48f && Math.abs(dx) > Math.abs(dy) * 1.5f) {
                    consumed = true;
                    ui.post(new Runnable() {
                        @Override public void run() {
                            if (callbacks != null) callbacks.onCloseSplit();
                        }
                    });
                    return true;
                }
            }
            return consumed;
        }
    }
}
