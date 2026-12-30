package io.github.k8home.bridge.ui;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.ClipDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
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
import io.github.k8home.bridge.core.LyricFit;
import io.github.k8home.bridge.core.VinylPalette;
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
        void onDragPage(float offsetFraction);
        void onCancelDragPage();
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
    private static final long SKIP_MS = 10000L;
    private static final int COVER_PX = 180;
    private static final float MINI_LYRIC_PX = 24f;
    private static final int EQ_LEFT = 54, EQ_RIGHT = 20, TIME_PX = 56, TIME_LONG_PX = 84;
    private static final long PAGE_FLIP_MS = 260L;

    private final Context ctx;
    private final WindowManager windows;
    private final Callbacks callbacks;
    private final Handler ui = new Handler(Looper.getMainLooper());

    private ArtDecodePool thumbs;
    private K8LocalLyricsStore lyricsStore;
    private CarBridgeContract.Actions bridge;
    private boolean bridgeBound;

    private SwipeHostFrame root;
    private FrameLayout cardShell;
    private WindowManager.LayoutParams params;
    private boolean attached;
    private boolean hidden, handoffFrozen, preparingResume, dirty, themeDirty, deferredLyrics, deferredBrowse;
    private boolean pageAnimRunning;
    private long pageAnimStartMs;
    private long pageAnimDurMs;
    private float pageAnimFromY;
    private float pageAnimToY;
    private Runnable pageAnimDone;
    private final android.view.Choreographer.FrameCallback pageAnimFrame =
        new android.view.Choreographer.FrameCallback() {
            @Override public void doFrame(long frameTimeNanos) {
                if (!pageAnimRunning || !attached || cardShell == null) {
                    pageAnimRunning = false;
                    return;
                }
                long nowMs = frameTimeNanos / 1000000L;
                long elapsed = Math.max(0L, nowMs - pageAnimStartMs);
                float t = pageAnimDurMs <= 0L ? 1f : Math.min(1f, (float) elapsed / (float) pageAnimDurMs);
                float inv = 1f - t;
                // OutCubic/OutQuint deceleration matching split_panel.html .pages.anim (0.26s)
                float ease = 1f - inv * inv * inv * (float) Math.sqrt(inv);
                cardShell.setTranslationY(pageAnimFromY + (pageAnimToY - pageAnimFromY) * ease);
                if (t < 1f) {
                    android.view.Choreographer.getInstance().postFrameCallback(this);
                } else {
                    pageAnimRunning = false;
                    Runnable done = pageAnimDone;
                    pageAnimDone = null;
                    if (done != null) done.run();
                }
            }
        };
    private final String[] rowArtHashes = new String[PAGE_SIZE];
    private String miniArtHash, heroArtHash;
    private final int[] rowStyles = new int[PAGE_SIZE];
    private static final int[] NIGHT_LINES = { 0x45FFFFFF, 0xFFFFFFFF, 0x88FFFFFF, 0x58FFFFFF, 0x38FFFFFF };
    private static final int[] DAY_LINES = { 0x58F4F2EF, 0xFFFFFFFF, 0xA8F4F2EF, 0x74F4F2EF, 0x50F4F2EF };
    private String lastMiniMessage, lastFullMessage;

    private boolean deferRender() {
        if (hidden && !preparingResume) {
            dirty = true;
            return true;
        }
        return false;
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
    private GlyphView pAppBadge, pOpenFull;
    private TextView pAppLabel, pModeList, pModeAlbum, pModeLyrics;
    private View pModeListLine, pModeAlbumLine, pModeLyricsLine;
    private LinearLayout albumBox, lyricsBox, lyricsLinesBox;
    private FrameLayout pArtStage, pArtFrame;
    private ImageView pDisc;
    private View pCoverShade;
    private CoverView pArtImg;
    private BridgeThemePalette.FallbackGlyphView pArtFallback;
    private TextView pTitle, pArtist, pMiniFallback;
    private BridgeKaraokeView pMiniKaraoke;
    private GlyphView pEq;
    private final Paint eqPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextView[] pLyrLines = new TextView[5];
    private BridgeKaraokeView pMainKaraoke;
    private TextView pLyrEmpty, pLyrSong;
    private SeekBar pSeek;
    private TextView pPos, pDur;
    private GradientDrawable pSeekTrack, pSeekFill;
    private GlyphView pBack10, pFwd10;
    private ImageView pCtrlPrev, pCtrlPlay, pCtrlNext;
    private ToggleCell pBtnLike, pBtnShuffle, pBtnRepeat;

    // Album colours: index into VinylPalette, re-read only when the song, its cover or day/night changes
    private int paletteIdx = -1;
    private boolean paletteDark;
    private String paletteHash = "";
    private int accent = 0xFF65E4D4;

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
                CarBridgeContract.Actions next = (CarBridgeContract.Actions) binder;
                if (bridge == next) return;
                if (bridge != null) bridge.removeListener(BridgeSplitHost.this);
                bridge = next;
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
            paletteIdx = -1;
            paletteHash = "";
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
            if (bridge == null) renderAll();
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

    /**
     * 1.0.241: 홈 복귀 전환(beginExitToHome) 중 창을 미리 alpha=0 으로 꺼버리지 않고,
     * 하단바·분할·공조바와 동일하게 터치 차단과 타이머 정지만 걸어 화면을 유지한다.
     */
    public void setHandoffFreeze(boolean freeze) {
        if (!attached || root == null || params == null || windows == null || hidden) return;
        if (freeze) cancelPageAnim(true);
        if (handoffFrozen == freeze) return;
        handoffFrozen = freeze;
        if (freeze) {
            params.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            ui.removeCallbacks(karaokeTick);
        } else {
            params.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            syncTimer();
        }
        try {
            windows.updateViewLayout(root, params);
        } catch (RuntimeException ignored) { }
    }

    /** 1.0.241: 웜 스탠바이 복원 직전, 창이 아직 투명(alpha=0)인 상태에서 미뤄둔 렌더링을 먼저 끝낸다. */
    public void prepareResume() {
        if (!attached || root == null || !hidden) return;
        preparingResume = true;
        try {
            resumePanel();
        } finally {
            preparingResume = false;
        }
    }

    /** 1.0.241: 다른 분할 페이지에서 미디어 브리지로 넘어올 때 split_panel.html 과 같은 속도(260ms)로 세로 슬라이드인한다. */
    public void animateEnter(int dir, float startFraction) {
        if (!attached || root == null || cardShell == null || params == null || windows == null) return;
        cancelPageAnim(false);
        float clamped = Math.max(0.05f, Math.min(1f, startFraction));
        float fromY = (dir >= 0 ? 1f : -1f) * Math.max(1, panelHeight) * clamped;
        if (hidden) prepareResume();
        cardShell.setTranslationY(fromY);
        if (hidden) {
            handoffFrozen = false;
            hidden = false;
            params.alpha = overlayAlpha;
            params.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            try { windows.updateViewLayout(root, params); } catch (RuntimeException ignored) { }
            syncTimer();
        } else if ((params.flags & WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) != 0) {
            params.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            try { windows.updateViewLayout(root, params); } catch (RuntimeException ignored) { }
        }
        long dur = Math.max(120L, Math.round(PAGE_FLIP_MS * clamped));
        startPageAnim(fromY, 0f, dur, null);
    }

    /** 1.0.241: 미디어 브리지에서 위/아래 페이지로 넘길 때 현재 드래그 위치에서 이어서 세로 슬라이드아웃한다. */
    public void animateExit(int delta, final Runnable onDone) {
        if (!attached || root == null || cardShell == null || params == null || windows == null || hidden) {
            cancelPageAnim(true);
            if (onDone != null) onDone.run();
            return;
        }
        cancelPageAnim(false);
        float curY = cardShell.getTranslationY();
        float h = Math.max(1, panelHeight);
        float toY = (delta > 0 ? -1f : 1f) * h;
        float rem = Math.max(0.08f, Math.min(1f, Math.abs(toY - curY) / h));
        params.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        try { windows.updateViewLayout(root, params); } catch (RuntimeException ignored) { }
        long dur = Math.max(120L, Math.round(PAGE_FLIP_MS * rem));
        startPageAnim(curY, toY, dur, new Runnable() {
            @Override public void run() {
                if (onDone != null) onDone.run();
                if (cardShell != null) cardShell.setTranslationY(0f);
            }
        });
    }

    public boolean isPageAnimating() {
        return pageAnimRunning;
    }

    private void cancelPageAnim(boolean resetTranslation) {
        if (pageAnimRunning) {
            pageAnimRunning = false;
            android.view.Choreographer.getInstance().removeFrameCallback(pageAnimFrame);
        }
        pageAnimDone = null;
        if (resetTranslation && cardShell != null) {
            cardShell.setTranslationY(0f);
        }
    }

    private void startPageAnim(float fromY, float toY, long durMs, Runnable onDone) {
        cancelPageAnim(false);
        if (cardShell == null) {
            if (onDone != null) onDone.run();
            return;
        }
        cardShell.setTranslationY(fromY);
        if (Math.abs(toY - fromY) < 1f || durMs <= 0L) {
            cardShell.setTranslationY(toY);
            if (onDone != null) onDone.run();
            return;
        }
        pageAnimFromY = fromY;
        pageAnimToY = toY;
        pageAnimDurMs = durMs;
        pageAnimStartMs = SystemClock.uptimeMillis();
        pageAnimDone = onDone;
        pageAnimRunning = true;
        android.view.Choreographer.getInstance().postFrameCallback(pageAnimFrame);
    }

    public void setHidden(boolean hide) {
        if (!attached || root == null || params == null || windows == null) return;
        handoffFrozen = false;
        if (hide) cancelPageAnim(true);
        if (hidden == hide) return;
        hidden = hide;
        params.alpha = hide ? 0f : overlayAlpha;
        if (hide) {
            params.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            ui.removeCallbacks(karaokeTick);
            try {
                windows.updateViewLayout(root, params);
            } catch (RuntimeException ignored) { }
        } else {
            params.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            resumePanel();
            try {
                windows.updateViewLayout(root, params);
            } catch (RuntimeException ignored) { }
            syncTimer();
        }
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
        cancelPageAnim(true);
        if (!attached && !bridgeBound) return;
        unbindBridge();
        if (attached && root != null && windows != null) {
            try { windows.removeViewImmediate(root); } catch (RuntimeException ignored) { }
        }
        attached = false;
        hidden = false;
        handoffFrozen = false;
        preparingResume = false;
        root = null;
        cardShell = null;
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
            PixelFormat.TRANSLUCENT);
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
        if (bridge == null) {
            CarBridgeContract.Actions local = CarBridgeService.getLocalActions();
            if (local != null) {
                bridge = local;
                bridge.addListener(this);
                syncFromBridge();
                if (bridge.isConnected()) bridge.sendControl("syncPos", "", 0L);
            }
        }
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

    private int cSurface() { return darkTheme ? 0x52000000 : 0x3D000000; }
    private int cPressed() { return 0x33FFFFFF; }
    private int cRowActive() { return (accent & 0x00FFFFFF) | 0x38000000; }
    private int cArtBox() { return darkTheme ? 0xFF1B2026 : 0xFF3A3F45; }
    private int cTextPrimary() { return 0xFFF4F2EF; }
    private int cTextSub() { return darkTheme ? 0xFFB4BBC4 : 0xFFDDE0E4; }
    private int cHairline() { return 0x26FFFFFF; }
    private int cTrack() { return darkTheme ? 0xFF46505C : 0xFF6A737E; }
    private int cOnAccent() { return 0xFF12202A; }
    private int cUnsung() { return darkTheme ? 0x66FFFFFF : 0x78F4F2EF; }
    private int cSung() { return 0xFFFFFFFF; }

    /**
     * Picks up the colours of the current cover. A cover that is not decoded yet gives the default set,
     * so the previous song never lends its colours; one merely dropped from the cache keeps its own.
     */
    private boolean syncPalette() {
        String hash = nowPlaying == null || nowPlaying.artHash == null ? "" : nowPlaying.artHash;
        boolean ready = thumbs != null && !hash.isEmpty() && thumbs.getCached(hash) != null;
        int p = paletteIdx;
        if (ready) {
            p = thumbs.paletteFor(hash);
            paletteHash = hash;
        } else if (p < 0 || !hash.equals(paletteHash)) {
            p = VinylPalette.DEFAULT;
            paletteHash = "";
        }
        if (p == paletteIdx && paletteDark == darkTheme) return false;
        paletteIdx = p;
        paletteDark = darkTheme;
        accent = VinylPalette.accent(p, darkTheme);
        applyPalette();
        return true;
    }

    private void applyPalette() {
        if (cardShell == null) return;
        cardShell.setBackgroundResource(VinylPalette.background(paletteIdx, darkTheme));
        pDisc.setImageResource(VinylPalette.disc(paletteIdx));
        int play = VinylPalette.play(paletteIdx, darkTheme);
        pCtrlPlay.setBackgroundResource(play);
        miniPlay.setBackgroundResource(play);
        listBrowseLine.setBackgroundColor(accent);
        listQueueLine.setBackgroundColor(accent);
        pModeListLine.setBackgroundColor(accent);
        pModeAlbumLine.setBackgroundColor(accent);
        pModeLyricsLine.setBackgroundColor(accent);
        pSeekFill.setColor(accent);
        pPos.setTextColor(accent);
        pEq.setColor(accent);
        pArtFallback.setColor(accent);
    }

    // ── Native View Hierarchy Construction ────────────────────────────────────

    private void buildViews() {
        cardShell = new FrameLayout(ctx);
        listShell = buildListShell();
        playerShell = buildPlayerShell();
        cardShell.addView(listShell, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        cardShell.addView(playerShell, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        root.addView(cardShell, new FrameLayout.LayoutParams(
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
        miniPlay = makeIconBtn(R.drawable.mb_ic_ctrl_play, 15, "재생 또는 일시정지", new View.OnClickListener() {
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
        miniPlay.setOnTouchListener(pressDim);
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

        // Top bar: badge AppName | 목록 | 앨범 | 가사 | expand, over a hairline
        FrameLayout topBox = new FrameLayout(ctx);
        LinearLayout top = new LinearLayout(ctx);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(20, 0, 10, 0);

        pAppBadge = new GlyphView(ctx, GlyphView.NOTE_BADGE, 32);
        top.addView(pAppBadge, new LinearLayout.LayoutParams(32, 32));
        pAppLabel = makeText("음악 앱", 22, cTextPrimary(), true);
        pAppLabel.setGravity(Gravity.LEFT | Gravity.CENTER_VERTICAL);
        pAppLabel.setSingleLine(true);
        pAppLabel.setEllipsize(TextUtils.TruncateAt.END);
        pAppLabel.setPadding(10, 0, 6, 0);
        top.addView(pAppLabel, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));

        top.addView(makeModeTab("목록", MODE_LIST), new LinearLayout.LayoutParams(73, ViewGroup.LayoutParams.MATCH_PARENT));
        top.addView(makeModeTab("앨범", MODE_PLAYER), new LinearLayout.LayoutParams(73, ViewGroup.LayoutParams.MATCH_PARENT));
        top.addView(makeModeTab("가사", MODE_LYRICS), new LinearLayout.LayoutParams(73, ViewGroup.LayoutParams.MATCH_PARENT));

        pOpenFull = new GlyphView(ctx, GlyphView.EXPAND, 30);
        pOpenFull.setContentDescription("전체 화면");
        pOpenFull.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (callbacks != null) callbacks.onOpenFullBridge();
            }
        });
        top.addView(pOpenFull, new LinearLayout.LayoutParams(52, 60));

        FrameLayout.LayoutParams hairLp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1, Gravity.BOTTOM);
        hairLp.leftMargin = hairLp.rightMargin = 20;
        topBox.addView(makeHairline(), hairLp);
        topBox.addView(top, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        col.addView(topBox, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 68));

        // Center stage (Album vs Lyrics)
        FrameLayout center = new FrameLayout(ctx);

        // Album Box
        albumBox = new LinearLayout(ctx);
        albumBox.setOrientation(LinearLayout.VERTICAL);
        albumBox.setGravity(Gravity.CENTER_HORIZONTAL);

        // Sleeve with the record half out of it; the record never turns
        pArtStage = new FrameLayout(ctx);
        pDisc = new ImageView(ctx);
        pDisc.setScaleType(ImageView.ScaleType.FIT_CENTER);
        pArtStage.addView(pDisc, new FrameLayout.LayoutParams(1, 1));
        pCoverShade = new View(ctx);
        pCoverShade.setBackground(new GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT, new int[] { 0x66000000, 0x00000000 }));
        pArtStage.addView(pCoverShade, new FrameLayout.LayoutParams(1, 1));

        pArtFrame = new FrameLayout(ctx);
        pArtFallback = new BridgeThemePalette.FallbackGlyphView(
            ctx, BridgeThemePalette.FallbackGlyphView.GLYPH_MUSIC, accent);
        pArtFrame.addView(pArtFallback, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        pArtImg = new CoverView(ctx);
        pArtImg.setVisibility(View.GONE);
        pArtFrame.addView(pArtImg, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        pArtStage.addView(pArtFrame, new FrameLayout.LayoutParams(1, 1));
        pArtStage.setContentDescription("가사 보기");
        pArtStage.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { toggleAlbumLyrics(); }
        });
        LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(1, 1);
        stLp.topMargin = 12;
        albumBox.addView(pArtStage, stLp);
        adjustArtSizeForHeight(panelHeight);

        pTitle = makeText("재생 중인 곡 없음", 33, cTextPrimary(), true);
        pTitle.setGravity(Gravity.CENTER);
        pTitle.setSingleLine(true);
        pTitle.setIncludeFontPadding(false);
        pTitle.setPadding(24, 0, 24, 0);
        pTitle.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams tiLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 44);
        tiLp.topMargin = 6;
        albumBox.addView(pTitle, tiLp);

        pArtist = makeText("스마트폰 연결 대기", 21, cTextSub(), false);
        pArtist.setGravity(Gravity.CENTER);
        pArtist.setSingleLine(true);
        pArtist.setIncludeFontPadding(false);
        pArtist.setPadding(24, 0, 24, 0);
        pArtist.setEllipsize(TextUtils.TruncateAt.END);
        albumBox.addView(pArtist, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 28));

        FrameLayout miniLyricWrap = new FrameLayout(ctx);
        pMiniFallback = makeText("", 22, cTextSub(), false);
        pMiniFallback.setGravity(Gravity.CENTER);
        pMiniFallback.setMaxLines(2);
        pMiniFallback.setEllipsize(TextUtils.TruncateAt.END);
        pMiniFallback.setIncludeFontPadding(false);
        pMiniFallback.setPadding(24, 0, 24, 0);
        miniLyricWrap.addView(pMiniFallback, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        pMiniKaraoke = new BridgeKaraokeView(ctx);
        pMiniKaraoke.setPaddingPx(0, 0);
        pMiniKaraoke.setMaxRows(2);
        pMiniKaraoke.setVisibility(View.GONE);
        FrameLayout.LayoutParams mkLp = new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        mkLp.leftMargin = EQ_LEFT;
        mkLp.rightMargin = EQ_RIGHT;
        miniLyricWrap.addView(pMiniKaraoke, mkLp);
        pEq = new GlyphView(ctx, GlyphView.EQ, 26);
        pEq.setVisibility(View.GONE);
        miniLyricWrap.addView(pEq, new FrameLayout.LayoutParams(26, 26, Gravity.LEFT | Gravity.CENTER_VERTICAL));
        eqPaint.setTypeface(BridgeThemePalette.font(ctx, true));
        miniLyricWrap.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { toggleAlbumLyrics(); }
        });
        albumBox.addView(miniLyricWrap, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        center.addView(albumBox, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Lyrics Box (5 lines, center line is BridgeKaraokeView with LyricFit)
        lyricsBox = new LinearLayout(ctx);
        lyricsBox.setOrientation(LinearLayout.VERTICAL);
        lyricsBox.setGravity(Gravity.CENTER);
        lyricsBox.setPadding(12, 6, 12, 0);
        lyricsBox.setVisibility(View.GONE);
        lyricsBox.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { toggleAlbumLyrics(); }
        });

        FrameLayout lyrBody = new FrameLayout(ctx);
        lyricsLinesBox = new LinearLayout(ctx);
        lyricsLinesBox.setOrientation(LinearLayout.VERTICAL);
        lyricsLinesBox.setGravity(Gravity.CENTER);

        int[] lyrHeights = { 42, 94, 46, 42, 40 };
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
        pSeek.setPadding(10, 12, 10, 12);
        pSeekTrack = BridgeThemePalette.roundRect(cTrack(), 0, 0, 3f);
        pSeekFill = BridgeThemePalette.roundRect(accent, 0, 0, 3f);
        LayerDrawable seekBar = new LayerDrawable(new Drawable[] {
            pSeekTrack, new ClipDrawable(pSeekFill, Gravity.LEFT, ClipDrawable.HORIZONTAL) });
        seekBar.setId(0, android.R.id.background);
        seekBar.setId(1, android.R.id.progress);
        seekBar.setLayerInset(0, 0, 5, 0, 5);
        seekBar.setLayerInset(1, 0, 5, 0, 5);
        pSeek.setProgressDrawable(seekBar);
        pSeek.setThumb(BridgeThemePalette.seekThumbDrawable(0xFFFFFFFF, 16));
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
        // 1:24 ━━━●──── 3:42
        LinearLayout times = new LinearLayout(ctx);
        times.setOrientation(LinearLayout.HORIZONTAL);
        times.setGravity(Gravity.CENTER_VERTICAL);
        times.setPadding(18, 0, 18, 0);
        pPos = makeText("0:00", 20, accent, false);
        pPos.setGravity(Gravity.LEFT | Gravity.CENTER_VERTICAL);
        pPos.setSingleLine(true);
        pPos.setPadding(4, 0, 0, 0);
        pDur = makeText("0:00", 20, cTextSub(), false);
        pDur.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
        pDur.setSingleLine(true);
        pDur.setPadding(0, 0, 4, 0);
        times.addView(pPos, new LinearLayout.LayoutParams(TIME_PX, ViewGroup.LayoutParams.MATCH_PARENT));
        times.addView(pSeek, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        times.addView(pDur, new LinearLayout.LayoutParams(TIME_PX, ViewGroup.LayoutParams.MATCH_PARENT));
        col.addView(times, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 40));

        // -10 · prev · play · next · +10
        LinearLayout ctrls = new LinearLayout(ctx);
        ctrls.setOrientation(LinearLayout.HORIZONTAL);
        ctrls.setGravity(Gravity.CENTER_VERTICAL);
        ctrls.setPadding(32, 0, 32, 0);

        pBack10 = new GlyphView(ctx, GlyphView.BACK_10, 44);
        pBack10.setContentDescription("10초 뒤로");
        pBack10.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { skipBy(-SKIP_MS); }
        });
        pFwd10 = new GlyphView(ctx, GlyphView.FWD_10, 44);
        pFwd10.setContentDescription("10초 앞으로");
        pFwd10.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { skipBy(SKIP_MS); }
        });
        pCtrlPrev = makeIconBtn(R.drawable.mb_ic_ctrl_prev, 7, "이전 곡", new View.OnClickListener() {
            @Override public void onClick(View v) { sendSimpleCtrl("prev"); }
        });
        pCtrlPlay = makeIconBtn(R.drawable.mb_ic_ctrl_play, 17, "재생 또는 일시정지", new View.OnClickListener() {
            @Override public void onClick(View v) { sendSimpleCtrl("toggle"); }
        });
        pCtrlPlay.setOnTouchListener(pressDim);
        pCtrlNext = makeIconBtn(R.drawable.mb_ic_ctrl_next, 7, "다음 곡", new View.OnClickListener() {
            @Override public void onClick(View v) { sendSimpleCtrl("next"); }
        });

        ctrls.addView(pBack10, new LinearLayout.LayoutParams(72, 72));
        ctrls.addView(new View(ctx), new LinearLayout.LayoutParams(0, 1, 15f));
        ctrls.addView(pCtrlPrev, new LinearLayout.LayoutParams(72, 72));
        ctrls.addView(new View(ctx), new LinearLayout.LayoutParams(0, 1, 27f));
        FrameLayout playRing = new FrameLayout(ctx);
        playRing.setBackground(BridgeThemePalette.circle(0x5C1F3F49, 0, 0));
        playRing.addView(pCtrlPlay, new FrameLayout.LayoutParams(78, 78, Gravity.CENTER));
        ctrls.addView(playRing, new LinearLayout.LayoutParams(86, 86));
        ctrls.addView(new View(ctx), new LinearLayout.LayoutParams(0, 1, 27f));
        ctrls.addView(pCtrlNext, new LinearLayout.LayoutParams(72, 72));
        ctrls.addView(new View(ctx), new LinearLayout.LayoutParams(0, 1, 15f));
        ctrls.addView(pFwd10, new LinearLayout.LayoutParams(72, 72));
        col.addView(ctrls, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 98));

        LinearLayout.LayoutParams exLineLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1);
        exLineLp.leftMargin = exLineLp.rightMargin = 23;
        exLineLp.topMargin = 2;
        col.addView(makeHairline(), exLineLp);

        // ★/♥ | shuffle | repeat, each with its name
        LinearLayout extras = new LinearLayout(ctx);
        extras.setOrientation(LinearLayout.HORIZONTAL);
        extras.setGravity(Gravity.CENTER_VERTICAL);
        extras.setPadding(16, 0, 16, 0);

        pBtnLike = new ToggleCell("즐겨찾기", "like");
        pBtnShuffle = new ToggleCell("셔플", "shuffle");
        pBtnRepeat = new ToggleCell("반복", "repeat");
        extras.addView(pBtnLike.box, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        extras.addView(makeHairline(), new LinearLayout.LayoutParams(1, 24));
        extras.addView(pBtnShuffle.box, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        extras.addView(makeHairline(), new LinearLayout.LayoutParams(1, 24));
        extras.addView(pBtnRepeat.box, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));

        col.addView(extras, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 61));
        return col;
    }

    private View makeHairline() {
        View v = new View(ctx);
        v.setBackgroundColor(cHairline());
        return v;
    }

    /** Picture-backed round buttons have no pressed picture, so they dim while touched. */
    private final View.OnTouchListener pressDim = new View.OnTouchListener() {
        @Override public boolean onTouch(View v, MotionEvent event) {
            int a = event.getActionMasked();
            if (a == MotionEvent.ACTION_DOWN) v.setAlpha(0.7f);
            else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) v.setAlpha(1f);
            return false;
        }
    };

    private final class ToggleCell {
        final LinearLayout box;
        final ImageView icon;
        final TextView label;

        ToggleCell(String name, final String cmd) {
            box = new LinearLayout(ctx);
            box.setOrientation(LinearLayout.HORIZONTAL);
            box.setGravity(Gravity.CENTER);
            box.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { sendToggleCtrl(cmd); }
            });
            icon = new ImageView(ctx);
            icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
            box.addView(icon, new LinearLayout.LayoutParams(24, 24));
            label = makeText(name, 20, cTextSub(), false);
            label.setSingleLine(true);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.leftMargin = 9;
            box.addView(label, lp);
        }

        void bind(int iconRes, String name, boolean on) {
            int color = on ? accent : cTextSub();
            icon.setImageResource(iconRes);
            icon.setColorFilter(BridgeThemePalette.tintColorFilter(color));
            label.setText(name);
            label.setTextColor(color);
            box.setContentDescription(name);
        }
    }

    private FrameLayout makeModeTab(String label, final int mode) {
        FrameLayout box = new FrameLayout(ctx);
        TextView tv = makeText(label, 21, cTextPrimary(), true);
        tv.setGravity(Gravity.CENTER);
        tv.setSingleLine(true);
        View line = new View(ctx);
        box.addView(tv, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        box.addView(line, new FrameLayout.LayoutParams(48, 4, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL));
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

    /** 180px sleeve, 170px record sticking out 105px; a shorter panel shrinks all three together. */
    private void adjustArtSizeForHeight(int h) {
        if (pArtStage == null || h <= 0) return;
        int art = h >= 596 ? COVER_PX : Math.max(110, COVER_PX - (596 - h));
        ViewGroup.LayoutParams stage = pArtStage.getLayoutParams();
        if (stage != null && stage.height == art) return;
        int disc = Math.round(art * 170f / COVER_PX);
        int out = Math.round(art * 105f / COVER_PX);
        if (stage != null) {
            stage.width = art + out;
            stage.height = art;
            pArtStage.setLayoutParams(stage);
        }
        placeInStage(pDisc, disc, disc, art + out - disc, (art - disc) / 2);
        placeInStage(pCoverShade, 9, art - 12, art, 6);
        placeInStage(pArtFrame, art, art, 0, 0);
    }

    private static void placeInStage(View v, int w, int h, int left, int top) {
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(w, h, Gravity.LEFT | Gravity.TOP);
        lp.leftMargin = left;
        lp.topMargin = top;
        v.setLayoutParams(lp);
    }

    // ── Theme Styling ─────────────────────────────────────────────────────────

    private void applyThemeColors() {
        if (root == null) return;
        int surf = cSurface();
        int press = cPressed();
        int primary = cTextPrimary();
        int sub = cTextSub();

        listAppBtn.setBackground(BridgeThemePalette.touchCard(surf, press, 0, 0, 4f));
        listTabBrowse.setBackground(BridgeThemePalette.touchCard(surf, press, 0, 0, 4f));
        listTabQueue.setBackground(BridgeThemePalette.touchCard(surf, press, 0, 0, 4f));
        listModeAlbum.setBackground(BridgeThemePalette.touchCard(surf, press, 0, 0, 4f));
        listModeLyrics.setBackground(BridgeThemePalette.touchCard(surf, press, 0, 0, 4f));
        listOpenFull.setBackground(BridgeThemePalette.touchCard(surf, press, 0, 0, 4f));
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
        miniPrev.setBackground(BridgeThemePalette.touchCircle(0x1FFFFFFF, press, 0, 0));
        miniNext.setBackground(BridgeThemePalette.touchCircle(0x1FFFFFFF, press, 0, 0));
        miniPrev.setColorFilter(BridgeThemePalette.tintColorFilter(primary));
        miniPlay.setColorFilter(BridgeThemePalette.tintColorFilter(cOnAccent()));
        miniNext.setColorFilter(BridgeThemePalette.tintColorFilter(primary));

        // Player / Lyrics shell
        pAppLabel.setTextColor(primary);
        pOpenFull.setBackground(BridgeThemePalette.touchCard(0, press, 0, 0, 8f));
        pOpenFull.setColor(primary);

        pArtFrame.setBackground(BridgeThemePalette.roundRect(cArtBox(), 0, 0, CoverView.RADIUS));
        pTitle.setTextColor(primary);
        pArtist.setTextColor(sub);
        pMiniFallback.setTextColor(sub);
        pLyrEmpty.setTextColor(sub);
        pLyrSong.setTextColor(primary);

        pSeekTrack.setColor(cTrack());
        pDur.setTextColor(sub);

        pBack10.setBackground(BridgeThemePalette.touchCircle(0, press, 0, 0));
        pCtrlPrev.setBackground(BridgeThemePalette.touchCircle(0, press, 0, 0));
        pCtrlNext.setBackground(BridgeThemePalette.touchCircle(0, press, 0, 0));
        pFwd10.setBackground(BridgeThemePalette.touchCircle(0, press, 0, 0));
        pBack10.setColor(primary);
        pFwd10.setColor(primary);
        pCtrlPrev.setColorFilter(BridgeThemePalette.tintColorFilter(primary));
        pCtrlPlay.setColorFilter(BridgeThemePalette.tintColorFilter(cOnAccent()));
        pCtrlNext.setColorFilter(BridgeThemePalette.tintColorFilter(primary));

        pBtnLike.box.setBackground(BridgeThemePalette.touchCard(0, press, 0, 0, 8f));
        pBtnShuffle.box.setBackground(BridgeThemePalette.touchCard(0, press, 0, 0, 8f));
        pBtnRepeat.box.setBackground(BridgeThemePalette.touchCard(0, press, 0, 0, 8f));

        syncPalette();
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

    /** Same seekTo the bar sends, so it only works where the bar does. */
    private void skipBy(long deltaMs) {
        BridgeModels.NowPlaying np = nowPlaying;
        if (bridge == null || !canSeek(np)) return;
        performSeek(np, currentPositionMs() + deltaMs);
    }

    private boolean canSeek(BridgeModels.NowPlaying np) {
        return connected && np != null && !np.pkg.isEmpty() && np.durMs > 0L;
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
        syncPalette();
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

                int style = 1 + (playingRow ? 1 + paletteIdx * 2 + (darkTheme ? 1 : 0) : 0);
                if (rowStyles[i] != style) {
                    rowStyles[i] = style;
                    rowBoxes[i].setBackground(BridgeThemePalette.touchRow(
                            playingRow ? cRowActive() : 0, cPressed()));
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
        visibleArt.clear();
        syncPalette();
        BridgeModels.NowPlaying np = nowPlaying;
        String pkg = (np == null || np.pkg.isEmpty()) ? selectedPkg : np.pkg;
        String app = (np == null || np.appLabel.isEmpty()) ? appLabel(pkg) : np.appLabel;
        String title = (np == null || np.title.isEmpty()) ? "재생 중인 곡 없음" : np.title;
        String artist = (np == null) ? (connected ? "" : "스마트폰 연결 대기") : np.artist;

        pAppLabel.setText(app);
        pAppBadge.setColor(VinylPalette.badgeColor(pkg));
        stylePlayerModeTab(pModeList, pModeListLine, viewMode == MODE_LIST);
        stylePlayerModeTab(pModeAlbum, pModeAlbumLine, viewMode == MODE_PLAYER);
        stylePlayerModeTab(pModeLyrics, pModeLyricsLine, viewMode == MODE_LYRICS);

        boolean album = viewMode == MODE_PLAYER;
        albumBox.setVisibility(album ? View.VISIBLE : View.GONE);
        lyricsBox.setVisibility(album ? View.GONE : View.VISIBLE);

        heroArtHash = np == null ? null : np.artHash;
        bindCover(thumbFor(heroArtHash));   // the lyrics tab needs it too, for its colours
        if (album) {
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
        pBtnLike.bind(star
            ? (liked ? R.drawable.mb_ic_ctrl_star_on : R.drawable.mb_ic_ctrl_star)
            : (liked ? R.drawable.mb_ic_ctrl_heart_on : R.drawable.mb_ic_ctrl_heart),
            star ? "즐겨찾기" : "좋아요", liked);
        pBtnShuffle.bind(shuffle ? R.drawable.mb_ic_ctrl_shuffle_on : R.drawable.mb_ic_ctrl_shuffle, "셔플", shuffle);
        pBtnRepeat.bind(repeat == 1 ? R.drawable.mb_ic_ctrl_repeat_one
            : (repeat == 2 ? R.drawable.mb_ic_ctrl_repeat_on : R.drawable.mb_ic_ctrl_repeat),
            repeat == 1 ? "한 곡" : "반복", repeat != 0);

        float skipAlpha = canSeek(np) ? 1f : 0.35f;
        pBack10.setAlpha(skipAlpha);
        pFwd10.setAlpha(skipAlpha);

        activeLyricIdx = -2;
        updateDynamicPlayback(true);
    }

    private void stylePlayerModeTab(TextView tv, View line, boolean active) {
        tv.setTextColor(active ? accent : cTextSub());
        line.setVisibility(active ? View.VISIBLE : View.INVISIBLE);
    }

    private void bindCover(Bitmap bmp) {
        pArtImg.setBitmap(bmp);
        pArtImg.setVisibility(bmp != null ? View.VISIBLE : View.GONE);
        pArtFallback.setVisibility(bmp != null ? View.GONE : View.VISIBLE);
    }

    /** Keeps the little level bars just left of the sung line, wherever its centred text starts. */
    private void placeEq(String text) {
        float avail = Math.max(60, panelWidth - EQ_LEFT - EQ_RIGHT);
        LyricFit fit = LyricFit.fit(text, MINI_LYRIC_PX, avail, eqPaint);
        float widest = 0f;
        for (int i = 0; i < fit.starts.length; i++) {
            widest = Math.max(widest, eqPaint.measureText(text, fit.starts[i], fit.ends[i]));
        }
        pEq.setTranslationX(Math.round(EQ_LEFT + Math.max(0f, avail - widest) * 0.5f - 36f));
        pEq.setVisibility(text.trim().isEmpty() ? View.GONE : View.VISIBLE);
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
                int timeW = dur >= 3600000L ? TIME_LONG_PX : TIME_PX;
                if (pDur.getLayoutParams().width != timeW) {
                    pPos.getLayoutParams().width = timeW;
                    pDur.getLayoutParams().width = timeW;
                    pPos.requestLayout();
                    pDur.requestLayout();
                }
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
                pEq.setVisibility(View.GONE);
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
                pMiniKaraoke.bindLine(lines.get(idx), lineEndFor(idx), MINI_LYRIC_PX, cUnsung(), cSung(), pos, false, true);
                String sung = lines.get(idx).text;
                placeEq(sung == null ? "" : sung);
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
                pMainKaraoke.bindLine(lines.get(idx), lineEndFor(idx), 32f, cUnsung(), cSung(), pos, false, true);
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
        if (nowPlaying != null && hash.equals(nowPlaying.artHash) && syncPalette()) {
            renderAll();   // new colours reach the tabs, rows and switches as well
            return;
        }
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
        } else if (hash.equals(heroArtHash)) {
            bindCover(bmp);
        }
    }

    private static String formatMsShort(long ms) {
        return ms <= 0L ? "" : BridgeThemePalette.formatDuration(ms);
    }

    /** Centre-cropped cover with rounded corners. The shader is rebuilt only for a new cover or size. */
    private static final class CoverView extends View {
        static final float RADIUS = 7f;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final RectF box = new RectF();
        private final Matrix fit = new Matrix();
        private Bitmap bitmap;
        private BitmapShader shader;

        CoverView(Context c) { super(c); }

        void setBitmap(Bitmap b) {
            if (bitmap == b) return;
            bitmap = b;
            shader = b == null ? null : new BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            paint.setShader(shader);
            fitShader();
            invalidate();
        }

        @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) { fitShader(); }

        private void fitShader() {
            int w = getWidth(), h = getHeight();
            if (shader == null || w <= 0 || h <= 0) return;
            float scale = Math.max(w / (float) bitmap.getWidth(), h / (float) bitmap.getHeight());
            fit.setScale(scale, scale);
            fit.postTranslate((w - bitmap.getWidth() * scale) * 0.5f, (h - bitmap.getHeight() * scale) * 0.5f);
            shader.setLocalMatrix(fit);
            paint.setShader(shader);
        }

        @Override protected void onDraw(Canvas c) {
            if (shader == null) return;
            box.set(0f, 0f, getWidth(), getHeight());
            c.drawRoundRect(box, RADIUS, RADIUS, paint);
        }
    }

    /** Line icons the app has no picture for, drawn on a 48-unit grid and centred in the view. */
    private static final class GlyphView extends View {
        static final int NOTE_BADGE = 0, EXPAND = 1, BACK_10 = 2, FWD_10 = 3, EQ = 4;
        private static final float[] EQ_BARS = {
            5f, 20f, 5f, 28f, 14f, 9f, 14f, 39f, 23f, 14f, 23f, 34f,
            32f, 5f, 32f, 43f, 41f, 17f, 41f, 31f };
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final RectF arc = new RectF();
        private final int glyph;
        private final float sizePx;
        private int color = 0xFFF4F2EF;

        GlyphView(Context c, int glyph, float sizePx) {
            super(c);
            this.glyph = glyph;
            this.sizePx = sizePx;
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setTypeface(BridgeThemePalette.font(c, true));
            paint.setTextSize(17f);
            if (glyph == NOTE_BADGE) {
                path.moveTo(19f, 33f); path.lineTo(19f, 15f); path.lineTo(34f, 12f); path.lineTo(34f, 30f);
            } else if (glyph == EXPAND) {
                path.moveTo(29f, 8f); path.lineTo(40f, 8f); path.lineTo(40f, 19f);
                path.moveTo(40f, 8f); path.lineTo(28f, 20f);
                path.moveTo(19f, 40f); path.lineTo(8f, 40f); path.lineTo(8f, 29f);
                path.moveTo(8f, 40f); path.lineTo(20f, 28f);
            } else if (glyph == BACK_10 || glyph == FWD_10) {
                float dir = glyph == BACK_10 ? 1f : -1f;
                arc.set(7f, 10f, 41f, 44f);
                path.addArc(arc, -90f, dir * 305f);
                path.moveTo(24f + dir * 5.5f, 4f); path.lineTo(24f - dir * 0.5f, 10f); path.lineTo(24f + dir * 5.5f, 16f);
            }
        }

        void setColor(int color) {
            if (this.color == color) return;
            this.color = color;
            invalidate();
        }

        @Override protected void onDraw(Canvas c) {
            c.save();
            c.translate((getWidth() - sizePx) * 0.5f, (getHeight() - sizePx) * 0.5f);
            c.scale(sizePx / 48f, sizePx / 48f);
            paint.setColor(color);
            if (glyph == NOTE_BADGE) {
                paint.setStyle(Paint.Style.FILL);
                arc.set(0f, 0f, 48f, 48f);
                c.drawRoundRect(arc, 11f, 11f, paint);
                paint.setColor(0xFFFFFFFF);
                c.drawCircle(15.5f, 33.5f, 4.6f, paint);
                c.drawCircle(30.5f, 30.5f, 4.6f, paint);
                stroke(3.6f);
                c.drawPath(path, paint);
            } else if (glyph == EQ) {
                stroke(4f);
                c.drawLines(EQ_BARS, paint);
            } else {
                stroke(glyph == EXPAND ? 3.6f : 2.8f);
                c.drawPath(path, paint);
                if (glyph != EXPAND) {
                    paint.setStyle(Paint.Style.FILL);
                    c.drawText("10", 24f, 33f, paint);
                }
            }
            c.restore();
        }

        private void stroke(float width) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(width);
        }
    }

    /**
     * Passes taps and seekbar drags through to child Views while capturing clear vertical swipes
     * (page flip) and left-edge right swipes (close split panel).
     */
    private final class SwipeHostFrame extends FrameLayout {
        private float downX, downY, lastY, velY;
        private long lastMoveAt, lastDragEmitAt;
        private float lastDragEmitY;
        private boolean draggingY;
        private boolean consumedClose;

        SwipeHostFrame(Context c) {
            super(c);
        }

        private void emitDrag(float dy, boolean force) {
            if (callbacks == null || panelHeight <= 0) return;
            long now = SystemClock.uptimeMillis();
            if (!force && now - lastDragEmitAt < 16L && Math.abs(dy - lastDragEmitY) < 4f) return;
            lastDragEmitAt = now;
            lastDragEmitY = dy;
            callbacks.onDragPage(dy / (float) panelHeight);
        }

        private void finishVerticalDrag(float dy, boolean cancelled) {
            draggingY = false;
            boolean commit = !cancelled && (Math.abs(dy) >= 48f || (Math.abs(dy) >= 24f && Math.abs(velY) > 0.30f));
            if (commit) {
                emitDrag(dy, true);
                final int delta = dy < 0f ? 1 : -1;
                if (callbacks != null) callbacks.onStepPage(delta);
            } else {
                float cur = cardShell != null ? cardShell.getTranslationY() : 0f;
                startPageAnim(cur, 0f, 180L, null);
                if (callbacks != null) callbacks.onCancelDragPage();
            }
        }

        @Override public boolean onInterceptTouchEvent(MotionEvent ev) {
            if (userSeeking) return false;
            int action = ev.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                downX = ev.getX();
                downY = ev.getY();
                lastY = downY;
                lastMoveAt = SystemClock.uptimeMillis();
                velY = 0f;
                draggingY = false;
                consumedClose = false;
                return false;
            }
            if (action == MotionEvent.ACTION_MOVE && !draggingY && !consumedClose) {
                float dx = ev.getX() - downX;
                float dy = ev.getY() - downY;
                if (Math.abs(dy) > 18f && Math.abs(dy) > Math.abs(dx) * 1.25f) {
                    draggingY = true;
                    cancelPageAnim(false);
                    if (cardShell != null) cardShell.setTranslationY(dy);
                    emitDrag(dy, true);
                    lastY = ev.getY();
                    lastMoveAt = SystemClock.uptimeMillis();
                    return true;
                }
                if (downX < 40f && dx > 48f && Math.abs(dx) > Math.abs(dy) * 1.5f) {
                    consumedClose = true;
                    ui.post(new Runnable() {
                        @Override public void run() {
                            if (callbacks != null) callbacks.onCloseSplit();
                        }
                    });
                    return true;
                }
            }
            return draggingY || consumedClose;
        }

        @Override public boolean onTouchEvent(MotionEvent ev) {
            if (userSeeking) return false;
            int action = ev.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                downX = ev.getX();
                downY = ev.getY();
                lastY = downY;
                lastMoveAt = SystemClock.uptimeMillis();
                velY = 0f;
                draggingY = false;
                consumedClose = false;
                return true;
            }
            if (action == MotionEvent.ACTION_MOVE) {
                float dx = ev.getX() - downX;
                float dy = ev.getY() - downY;
                long now = SystemClock.uptimeMillis();
                long dt = now - lastMoveAt;
                if (dt > 0L) velY = (ev.getY() - lastY) / (float) dt;
                lastY = ev.getY();
                lastMoveAt = now;
                if (!draggingY && !consumedClose) {
                    if (Math.abs(dy) > 18f && Math.abs(dy) > Math.abs(dx) * 1.25f) {
                        draggingY = true;
                        cancelPageAnim(false);
                    } else if (downX < 40f && dx > 48f && Math.abs(dx) > Math.abs(dy) * 1.5f) {
                        consumedClose = true;
                        ui.post(new Runnable() {
                            @Override public void run() {
                                if (callbacks != null) callbacks.onCloseSplit();
                            }
                        });
                        return true;
                    }
                }
                if (draggingY) {
                    if (cardShell != null) cardShell.setTranslationY(dy);
                    emitDrag(dy, false);
                    return true;
                }
            }
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                if (draggingY) {
                    finishVerticalDrag(ev.getY() - downY, action == MotionEvent.ACTION_CANCEL);
                    return true;
                }
                consumedClose = false;
            }
            return draggingY || consumedClose || super.onTouchEvent(ev);
        }
    }
}
