package io.github.k8home.bridge.ui;

import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.AbsListView;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import io.github.k8home.R;
import io.github.k8home.bridge.core.ArtDecodePool;
import io.github.k8home.bridge.core.BridgeModels;
import io.github.k8home.bridge.core.K8LocalLyricsStore;
import io.github.k8home.bridge.core.LrcParser;
import io.github.k8home.bridge.net.CarBridgeContract;
import io.github.k8home.bridge.net.CarBridgeService;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Embedded 3-pane ccNC Media Bridge stage hosted directly inside HomeActivity (no Activity launch,
 * transparent root so index.html theme wallpaper shines through translucent themed surfaces).
 *
 * Java 8 / Android API 19 (KitKat) compatible, zero external dependencies.
 */
public final class BridgeStageView extends FrameLayout implements CarBridgeContract.Listener {
    public interface HostCallbacks {
        void onToast(String msg);
        void onOpenSplitSettings();
        void onExitToHub();
    }

    private static final int TAB_BROWSE = 0;
    private static final int TAB_QUEUE = 1;
    private static final int TAB_LYRICS = 2;
    private static final int TAB_SEARCH = 3;
    private static final int TAB_NOTIF = 4;

    private static final String PREFS = "k8_bridge_stage_ui";
    private static final String KEY_RECENT_SEARCH = "recent_searches";
    private static final String STANDALONE_PKG = "io.github.k8mediabridge";
    private static final String[] QUICK_QUERIES = {
        "드라이브 팝송", "신나는 댄스", "최신 가요 TOP 100",
        "재즈 카페", "비 오는 날 발라드", "90년대 명곡"
    };

    private final Context ctx;
    private final HostCallbacks host;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private ArtDecodePool artPool;
    private K8LocalLyricsStore localLyrics;

    private CarBridgeContract.Actions service;
    private boolean bound;
    private boolean destroyed;
    private boolean stageActive;
    private boolean hostResumed = true;

    private BridgeThemePalette palette;
    private boolean compact8in;
    private int stageWidth;
    private int stageHeight;
    private int currentTab = TAB_BROWSE;

    private final List<BridgeModels.AppEntry> apps = new ArrayList<BridgeModels.AppEntry>();
    private String selectedPkg = "";
    private String lastAppsRailSig = "";
    private String connectedDeviceName = "";

    private final List<NavCrumb> browseStack = new ArrayList<NavCrumb>();
    private final List<BridgeModels.BrowseItem> browseItems = new ArrayList<BridgeModels.BrowseItem>();
    private final List<BridgeModels.BrowseFilter> browseFilters = new ArrayList<BridgeModels.BrowseFilter>();
    private final List<BridgeModels.BrowseSection> browseSections = new ArrayList<BridgeModels.BrowseSection>();
    private int themeRev, dirty;
    private static final int DIRTY_APPS = 1, DIRTY_PLAY = 2, DIRTY_QUEUE = 4,
            DIRTY_BROWSE = 8, DIRTY_SEARCH = 16, DIRTY_ART = 32, DIRTY_CONNECTION = 64,
            DIRTY_LYRICS = 128, DIRTY_OFFSET = 256, DIRTY_NOTIF = 512;
    private BridgeModels.BrowseResp pendingBrowse, pendingSearch;
    private BridgeModels.NowPlaying pendingPlaying;
    private long pendingPlayingAt;
    private boolean pendingConnected;
    private String pendingTransport, pendingDevice;
    private boolean flushing;
    private boolean centerPending;
    private boolean browseLoading;
    private String browseError = "";

    private BridgeModels.QueueList queueList =
        new BridgeModels.QueueList("", -1L, Collections.<BridgeModels.QueueEntry>emptyList());
    private BridgeModels.NowPlaying nowPlaying;
    private long nowPlayingAnchorElapsed;
    private boolean userSeeking;
    private long pendingSeekTargetMs = -1L;
    private long pendingSeekAnchorElapsed;
    private long pendingSeekUntilElapsed;
    private String pendingSeekTrackKey = "";

    // Lyrics state
    private String lyricsTrackKey = "";
    private BridgeModels.LyricsResp currentLyrics;
    private List<LrcParser.Line> parsedLrc = Collections.emptyList();
    private boolean hasWordTimings;
    private int activeLrcIdx = -1;
    private BridgeKaraokeView activeKaraokeView;
    private boolean lyricsLoading;
    private int currentLyricsOffsetMs;
    private boolean globalSyncMode = true;
    private final Set<String> lyricsUpgradeTried = new HashSet<String>();

    // Search state
    private final List<BridgeModels.BrowseItem> searchResults = new ArrayList<BridgeModels.BrowseItem>();
    private String lastSearchQuery = "";
    private boolean searchLoading;
    private String searchError = "";

    // Layout root containers
    private LinearLayout leftPane, centerPane, rightPane;
    private View vDivider1, vDivider2, leftBottomDivider, centerTopDivider;

    // Left rail views
    private TextView brandLabel, connBadge, btnSettings;
    private LinearLayout appListBox;

    // Center pane views
    private TextView tabBrowseLbl, tabQueueLbl, tabLyricsLbl, tabSearchLbl, tabNotifLbl;
    private View tabBrowseLine, tabQueueLine, tabLyricsLine, tabSearchLine, tabNotifLine;
    private TextView btnRefresh;
    private LinearLayout crumbBar;
    private TextView btnBack, crumbTitle, crumbCount;
    private HorizontalScrollView filterBar;
    private LinearLayout filterChipBox;
    private FrameLayout listContainer;
    private ListView mainList;
    private CenterListAdapter listAdapter;
    private TextView emptyView;
    private boolean listFlinging;

    // Notifications inbox tab views
    private LinearLayout notifPane;
    private HorizontalScrollView notifAppBar;
    private LinearLayout notifAppChipBox;
    private TextView btnNotifPrivacy;
    private TextView btnClearNotif;
    private FrameLayout notifListBox;
    private ListView notifList;
    private NotifListAdapter notifAdapter;
    private TextView notifEmptyView;
    private String notifSelectedPkg = "";
    private final SimpleDateFormat notifTimeFmt = new SimpleDateFormat("a h:mm", Locale.KOREA);

    // Lyrics tab views
    private LinearLayout lyricsPane;
    private FrameLayout lyricsStageBox;
    private TextView lyricsSongTitle, lyricsSourceBadge, lyricsEmptyView, lyricsOffsetLbl;
    private TextView btnSyncScope, btnSyncMinus, btnSyncPlus;
    private ListView lyricsList;
    private LyricsAdapter lyricsAdapter;
    private ScrollView lyricsPlainScroll;
    private TextView lyricsPlainText;

    // Search tab views
    private LinearLayout searchPane;
    private EditText searchInput;
    private TextView btnClearSearch, btnSearchGo, quickSearchHeader, recentSearchHeader;
    private final List<TextView> quickChips = new ArrayList<TextView>();
    private LinearLayout searchSuggestBox;
    private FrameLayout searchResultsBox;
    private ListView searchList;
    private SearchResultsAdapter searchAdapter;
    private TextView searchEmptyView;
    private LinearLayout recentSearchBox;

    // Right Now Playing views
    private BridgeThemePalette.SlashView npSrcSlash;
    private TextView npAppLabel, npDeviceLabel;
    private FrameLayout heroArtFrame;
    private ImageView heroArtImg;
    private BridgeThemePalette.FallbackGlyphView heroArtFallback;
    private BridgeThemePalette.CornerNotchView heroArtNotch;
    private TextView npTitle, npArtist, npPos, npDur;
    private BridgeKaraokeView npMiniLyric;
    private SeekBar npSeek;
    private ImageView btnPrev, btnPlay, btnNext;
    private ImageView btnLike, btnShuffle, btnRepeat;
    private TextView toastBanner;

    private long lastDrawnPosSec = -1L;
    private long lastDrawnDurSec = -1L;
    private int lastDrawnSeekProg = -1;

    private static final class NavCrumb {
        final String parentId;
        final String title;
        NavCrumb(String parentId, String title) { this.parentId = parentId; this.title = title; }
    }

    private static final class ArtTarget {
        String hash;
        final ImageView img;
        final View fallback;
        ArtTarget(String hash, ImageView img, View fallback) {
            this.hash = hash;
            this.img = img;
            this.fallback = fallback;
        }
    }

    private void resumeChanges() {
        if (!isActivelyVisible()) return;
        int changes = dirty;
        dirty = 0;
        flushing = true;
        try {
            if ((changes & DIRTY_CONNECTION) != 0)
                onConnectionChanged(pendingConnected, pendingTransport, pendingDevice);
            if ((changes & DIRTY_APPS) != 0) applyApps();
            if ((changes & DIRTY_PLAY) != 0) {
                applyPlaying(pendingPlaying, pendingPlayingAt);
                pendingPlaying = null;
            }
            if ((changes & DIRTY_BROWSE) != 0) {
                onBrowseResult(pendingBrowse);
                pendingBrowse = null;
            }
            if ((changes & DIRTY_SEARCH) != 0) {
                if (pendingSearch != null) onBrowseResult(pendingSearch);
                else renderSearchState();
                pendingSearch = null;
            }
            if ((changes & DIRTY_QUEUE) != 0 && currentTab == TAB_QUEUE) centerPending = true;
            if ((changes & DIRTY_LYRICS) != 0) applyCurrentLyrics();
            if ((changes & DIRTY_OFFSET) != 0) updateLyricsOffsetLabel();
            if ((changes & DIRTY_NOTIF) != 0) {
                updateNotifTabBadge();
                if (currentTab == TAB_NOTIF) renderNotifPane();
            }
        } finally {
            flushing = false;
        }
        if (centerPending) {
            centerPending = false;
            refreshCenterList();
        }
        if ((changes & DIRTY_ART) != 0) {
            if (nowPlaying != null && heroArtImg.getVisibility() != View.VISIBLE) bindHeroArt(nowPlaying.artHash);
            visitArt(null, null);
        }
        updateSeekProgress();
        updateActiveLyricLine((changes & DIRTY_OFFSET) != 0);
    }

    private final ArtDecodePool.Callback artDecodedCb = new ArtDecodePool.Callback() {
        @Override public void onDecoded(String hash, Bitmap bmp) {
            if (destroyed || bmp == null) return;
            if (!isActivelyVisible()) { dirty |= DIRTY_ART; return; }
            applyDecodedArt(hash, bmp);
        }
    };

    private final SharedPreferences.OnSharedPreferenceChangeListener offsetListener =
        new SharedPreferences.OnSharedPreferenceChangeListener() {
            @Override public void onSharedPreferenceChanged(SharedPreferences sp, String key) {
                if (destroyed || localLyrics == null) return;
                currentLyricsOffsetMs = localLyrics.getOffsetMs(lyricsTrackKey);
                ui.post(new Runnable() {
                    @Override public void run() {
                        if (destroyed) return;
                        if (!isActivelyVisible()) { dirty |= DIRTY_OFFSET; return; }
                        updateLyricsOffsetLabel();
                        updateActiveLyricLine(true);
                        scheduleProgressTick();
                    }
                });
            }
        };

    private final ServiceConnection conn = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName name, IBinder binder) {
            if (destroyed) return;
            if (binder instanceof CarBridgeContract.Actions) {
                service = (CarBridgeContract.Actions) binder;
                service.addListener(BridgeStageView.this);
                syncFromService();
                if (isActivelyVisible() && service.isConnected()) {
                    service.sendControl("syncPos", "", 0L);
                }
            }
        }
        @Override public void onServiceDisconnected(ComponentName name) {
            service = null;
            if (!destroyed) onConnectionChanged(false, CarBridgeContract.TRANSPORT_NONE, "");
        }
    };

    private final Runnable progressTick = new Runnable() {
        @Override public void run() {
            if (!isActivelyVisible()) return;
            updateSeekProgress();
            updateActiveLyricLine(false);
            scheduleProgressTick();
        }
    };

    private final Runnable hideToast = new Runnable() {
        @Override public void run() {
            if (toastBanner != null) toastBanner.setVisibility(View.GONE);
        }
    };

    public BridgeStageView(Context ctx, HostCallbacks host) {
        super(ctx);
        this.ctx = ctx;
        this.host = host;
        this.palette = BridgeThemePalette.of("none", false, "");
        this.artPool = ArtDecodePool.shared();
        this.localLyrics = K8LocalLyricsStore.shared(ctx);
        this.localLyrics.registerOffsetListener(offsetListener);

        DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
        this.stageWidth = dm.widthPixels;
        this.stageHeight = 564;
        this.compact8in = dm.widthPixels < 1500;

        setBackgroundColor(Color.TRANSPARENT);
        buildHierarchy();
        applyPaletteToViews();
        startAndBindService();
    }

    // ── Public Host Lifecycle & Control API ───────────────────────────────────

    public void setStageActive(boolean active) {
        if (destroyed) return;
        this.stageActive = active;
        CarBridgeService.setStageVisible(isActivelyVisible());
        if (active) {
            startAndBindService();
            resumeChanges();
            if (service != null && hostResumed) {
                if (service.isConnected()) service.sendControl("syncPos", "", 0L);
            }
            scheduleProgressTick();
        } else {
            ui.removeCallbacks(progressTick);
            hideKeyboard();
        }
    }

    public void onHostResume() {
        if (destroyed) return;
        hostResumed = true;
        CarBridgeService.setStageVisible(stageActive);
        if (stageActive) {
            startAndBindService();
            resumeChanges();
            if (service != null) {
                if (service.isConnected()) service.sendControl("syncPos", "", 0L);
            }
            scheduleProgressTick();
        }
    }

    public void onHostPause() {
        hostResumed = false;
        CarBridgeService.setStageVisible(false);
        ui.removeCallbacks(progressTick);
        hideKeyboard();
    }

    public void onHostDestroy() {
        if (destroyed) return;
        destroyed = true;
        stageActive = false;
        hostResumed = false;
        CarBridgeService.setStageVisible(false);
        ui.removeCallbacks(progressTick);
        ui.removeCallbacks(hideToast);
        if (service != null) {
            service.removeListener(this);
            service = null;
        }
        if (bound) {
            try { ctx.unbindService(conn); } catch (RuntimeException ignored) { }
            bound = false;
        }
        if (artPool != null) {
            artPool.cancelCallback(artDecodedCb);
            artPool = null;
        }
        if (localLyrics != null) {
            localLyrics.unregisterOffsetListener(offsetListener);
            localLyrics = null;
        }
    }

    public boolean handleBack() {
        if (currentTab == TAB_SEARCH && !lastSearchQuery.isEmpty()) {
            clearSearchResults();
            return true;
        }
        if (currentTab != TAB_BROWSE) {
            switchTab(TAB_BROWSE);
            return true;
        }
        if (browseStack.size() > 1) {
            navigateUp();
            return true;
        }
        if (!browseStack.isEmpty() && !browseStack.get(0).parentId.isEmpty()) {
            openRootFor(selectedPkg);
            return true;
        }
        return false;
    }

    public void applyTheme(String season, boolean dayTone, String bgMode) {
        if (destroyed) return;
        BridgeThemePalette next = BridgeThemePalette.of(season, dayTone, bgMode);
        if (palette != null && palette.dayTone == next.dayTone
                && palette.season.equals(next.season)
                && palette.bgMode.equals(next.bgMode)) {
            return;
        }
        this.palette = next;
        themeRev++;
        applyPaletteToViews();
    }

    private int computeLeftW() {
        int w = stageWidth > 0 ? stageWidth : (compact8in ? 1280 : 1920);
        return Math.round(w * 0.244f);
    }

    private int computeRightW() {
        int w = stageWidth > 0 ? stageWidth : (compact8in ? 1280 : 1920);
        return Math.round(w * 0.248f);
    }

    public void onStageResize(int w, int h) {
        if (destroyed || w <= 0 || h <= 0) return;
        boolean nextCompact = w < 1500;
        boolean changed = (nextCompact != compact8in)
            || Math.abs(w - stageWidth) >= 16
            || Math.abs(h - stageHeight) >= 16;
        stageWidth = w;
        stageHeight = h;
        compact8in = nextCompact;
        if (!changed) return;

        int leftW = computeLeftW();
        int rightW = computeRightW();
        if (leftPane != null) {
            ViewGroup.LayoutParams lp = leftPane.getLayoutParams();
            if (lp != null) { lp.width = leftW; leftPane.setLayoutParams(lp); }
        }
        if (brandLabel != null) brandLabel.setTextSize(TypedValue.COMPLEX_UNIT_PX, compact8in ? 27 : 34);
        if (connBadge != null) connBadge.setTextSize(TypedValue.COMPLEX_UNIT_PX, compact8in ? 18 : 22);
        if (btnSettings != null) btnSettings.setTextSize(TypedValue.COMPLEX_UNIT_PX, compact8in ? 22 : 26);
        if (rightPane != null) {
            ViewGroup.LayoutParams lp = rightPane.getLayoutParams();
            if (lp != null) { lp.width = rightW; rightPane.setLayoutParams(lp); }
            int hPad = compact8in ? 18 : 28;
            int vPad = h <= 590 ? 10 : 18;
            rightPane.setPadding(hPad, vPad, hPad, vPad);
        }
        if (centerPane != null) {
            int cPadH = compact8in ? 16 : 26;
            int cPadV = h <= 590 ? 10 : 16;
            centerPane.setPadding(cPadH, cPadV, cPadH, cPadV);
        }

        boolean shortStage = h <= 590;
        int artSize = shortStage ? (compact8in ? 102 : 118) : (compact8in ? 132 : 156);
        if (heroArtFrame != null) {
            ViewGroup.LayoutParams lp = heroArtFrame.getLayoutParams();
            if (lp != null) { lp.width = artSize; lp.height = artSize; heroArtFrame.setLayoutParams(lp); }
        }
        if (npTitle != null) {
            npTitle.setTextSize(TypedValue.COMPLEX_UNIT_PX, compact8in ? 21 : (shortStage ? 25 : 29));
            ViewGroup.LayoutParams lp = npTitle.getLayoutParams();
            if (lp != null) { lp.height = shortStage ? (compact8in ? 52 : 60) : (compact8in ? 62 : 76); npTitle.setLayoutParams(lp); }
        }
        if (npArtist != null) {
            npArtist.setTextSize(TypedValue.COMPLEX_UNIT_PX, compact8in ? 17 : 20);
        }
        if (npMiniLyric != null) {
            ViewGroup.LayoutParams lp = npMiniLyric.getLayoutParams();
            if (lp != null) { lp.height = shortStage ? (compact8in ? 52 : 58) : (compact8in ? 60 : 70); npMiniLyric.setLayoutParams(lp); }
        }
        int sideBtn = shortStage ? (compact8in ? 56 : 64) : (compact8in ? 62 : 72);
        int mainBtn = shortStage ? (compact8in ? 68 : 78) : (compact8in ? 76 : 90);
        resizeCircleBtn(btnPrev, sideBtn, shortStage ? 14 : 16);
        resizeCircleBtn(btnPlay, mainBtn, shortStage ? 16 : 19);
        resizeCircleBtn(btnNext, sideBtn, shortStage ? 14 : 16);

        lastAppsRailSig = "";
        renderAppsRail();
        if (currentTab == TAB_BROWSE) refreshCenterList();
        updateActiveLyricLine(true);
    }

    private void resizeCircleBtn(ImageView btn, int size, int pad) {
        if (btn == null) return;
        ViewGroup.LayoutParams lp = btn.getLayoutParams();
        if (lp != null) {
            lp.width = size;
            lp.height = size;
            btn.setLayoutParams(lp);
        }
        btn.setPadding(pad, pad, pad, pad);
    }

    private boolean isActivelyVisible() {
        return !destroyed && stageActive && hostResumed;
    }

    // ── Service Binding ───────────────────────────────────────────────────────

    private void startAndBindService() {
        if (bound || destroyed) return;
        Intent svc = new Intent(ctx, CarBridgeService.class);
        try { ctx.startService(svc); } catch (RuntimeException ignored) { }
        try {
            bound = ctx.bindService(svc, conn, Context.BIND_AUTO_CREATE);
        } catch (RuntimeException ignored) {
            bound = false;
        }
    }

    private void syncFromService() {
        if (service == null) return;
        onConnectionChanged(service.isConnected(), service.getTransport(), service.getDeviceName());
        List<BridgeModels.AppEntry> a = service.getApps();
        if (a != null && !a.isEmpty()) onAppsUpdated(a);
        BridgeModels.NowPlaying np = service.getNowPlaying();
        if (np != null) onNowPlaying(np);
        BridgeModels.QueueList q = service.getQueue();
        if (q != null) onQueueUpdated(q);
        updateNotifTabBadge();
        if (currentTab == TAB_NOTIF) renderNotifPane();
    }

    // ── View Hierarchy Construction ───────────────────────────────────────────

    private void buildHierarchy() {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setBackgroundColor(Color.TRANSPARENT);

        int leftW = computeLeftW();
        int rightW = computeRightW();

        leftPane = buildLeftRail();
        vDivider1 = new View(ctx);
        centerPane = buildCenterPane();
        vDivider2 = new View(ctx);
        rightPane = buildRightPane();

        row.addView(leftPane, new LinearLayout.LayoutParams(leftW, ViewGroup.LayoutParams.MATCH_PARENT));
        row.addView(vDivider1, new LinearLayout.LayoutParams(1, ViewGroup.LayoutParams.MATCH_PARENT));
        row.addView(centerPane, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        row.addView(vDivider2, new LinearLayout.LayoutParams(1, ViewGroup.LayoutParams.MATCH_PARENT));
        row.addView(rightPane, new LinearLayout.LayoutParams(rightW, ViewGroup.LayoutParams.MATCH_PARENT));

        addView(row, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        toastBanner = makeText("", compact8in ? 18 : 20, palette.textPrimary, true);
        toastBanner.setPadding(24, 12, 24, 12);
        toastBanner.setVisibility(View.GONE);
        FrameLayout.LayoutParams tlp = new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        tlp.bottomMargin = 18;
        addView(toastBanner, tlp);
    }

    private LinearLayout buildLeftRail() {
        LinearLayout col = new LinearLayout(ctx);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(0, compact8in ? 14 : 18, 0, 0);

        LinearLayout head = new LinearLayout(ctx);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(compact8in ? 20 : 28, 0, compact8in ? 14 : 18, compact8in ? 10 : 14);

        brandLabel = makeText("미디어", compact8in ? 27 : 34, palette.textPrimary, true);
        head.addView(brandLabel, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        connBadge = makeText("● 대기", compact8in ? 18 : 22, palette.textMuted, true);
        head.addView(connBadge);
        col.addView(head, lpMatchWrap(0, 0, 0, 0));

        ScrollView scroll = new ScrollView(ctx);
        scroll.setVerticalScrollBarEnabled(false);
        appListBox = new LinearLayout(ctx);
        appListBox.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(appListBox, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        col.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        renderAppsRail();
        return col;
    }

    private LinearLayout buildCenterPane() {
        LinearLayout col = new LinearLayout(ctx);
        col.setOrientation(LinearLayout.VERTICAL);
        int hPad = compact8in ? 16 : 26;
        int vPad = stageHeight <= 590 ? 10 : 16;
        col.setPadding(hPad, vPad, hPad, vPad);

        LinearLayout topBar = new LinearLayout(ctx);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);

        int tabH = compact8in ? 46 : 52;
        topBar.addView(makeUnderlineTab("탐색", TAB_BROWSE, tabH), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, tabH));
        topBar.addView(makeUnderlineTab("대기열", TAB_QUEUE, tabH), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, tabH));
        topBar.addView(makeUnderlineTab("가사", TAB_LYRICS, tabH), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, tabH));
        topBar.addView(makeUnderlineTab("검색", TAB_SEARCH, tabH), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, tabH));
        topBar.addView(makeUnderlineTab("알림", TAB_NOTIF, tabH), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, tabH));

        topBar.addView(new View(ctx), new LinearLayout.LayoutParams(0, 1, 1f));

        btnRefresh = makeText("↻ 새로고침", compact8in ? 16 : 19, palette.textSecondary, true);
        btnRefresh.setGravity(Gravity.CENTER);
        btnRefresh.setPadding(compact8in ? 14 : 18, 0, compact8in ? 14 : 18, 0);
        btnRefresh.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) { refreshCurrentView(); }
        });
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, compact8in ? 40 : 44);
        rlp.bottomMargin = 3;
        topBar.addView(btnRefresh, rlp);

        col.addView(topBar, lpMatchWrap(0, 0, 0, 0));

        centerTopDivider = new View(ctx);
        col.addView(centerTopDivider, lpMatchPx(1, 0, 0, 0, compact8in ? 8 : 12));

        // Breadcrumb bar
        crumbBar = new LinearLayout(ctx);
        crumbBar.setOrientation(LinearLayout.HORIZONTAL);
        crumbBar.setGravity(Gravity.CENTER_VERTICAL);
        crumbBar.setVisibility(View.GONE);

        btnBack = makeText("‹ 뒤로", compact8in ? 18 : 21, palette.textPrimary, true);
        btnBack.setGravity(Gravity.CENTER);
        btnBack.setPadding(16, 0, 18, 0);
        btnBack.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) { navigateUp(); }
        });
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, compact8in ? 42 : 46);
        blp.rightMargin = 12;
        crumbBar.addView(btnBack, blp);

        crumbTitle = makeText("", compact8in ? 20 : 23, palette.textPrimary, true);
        crumbTitle.setSingleLine(true);
        crumbTitle.setEllipsize(TextUtils.TruncateAt.END);
        crumbBar.addView(crumbTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        crumbCount = makeText("", compact8in ? 16 : 19, palette.textMuted, false);
        crumbBar.addView(crumbCount);
        col.addView(crumbBar, lpMatchWrap(0, 0, 0, compact8in ? 8 : 10));

        // Filter chips bar
        filterBar = new HorizontalScrollView(ctx);
        filterBar.setHorizontalScrollBarEnabled(false);
        filterBar.setVisibility(View.GONE);
        filterChipBox = new LinearLayout(ctx);
        filterChipBox.setOrientation(LinearLayout.HORIZONTAL);
        filterChipBox.setGravity(Gravity.CENTER_VERTICAL);
        filterBar.addView(filterChipBox, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        col.addView(filterBar, lpMatchWrap(0, 0, 0, compact8in ? 10 : 12));

        // Body stack
        FrameLayout body = new FrameLayout(ctx);

        listContainer = new FrameLayout(ctx);
        listContainer.setPadding(1, 1, 1, 1);
        mainList = new ListView(ctx);
        mainList.setDividerHeight(1);
        mainList.setSelector(android.R.color.transparent);
        mainList.setCacheColorHint(0);
        mainList.setScrollingCacheEnabled(false);
        mainList.setAnimationCacheEnabled(false);
        mainList.setOverScrollMode(View.OVER_SCROLL_NEVER);
        listAdapter = new CenterListAdapter();
        mainList.setAdapter(listAdapter);
        mainList.setRecyclerListener(coverRecycler);
        mainList.setOnScrollListener(flingArtDeferrer);
        mainList.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override public void onItemClick(AdapterView<?> parent, View view, int pos, long id) {
                onListItemClicked(pos);
            }
        });
        listContainer.addView(mainList, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        body.addView(listContainer, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));


        emptyView = makeText("스마트폰에서 ccNC 미디어 브리지 앱을 켜면\n음악 목록과 대기열이 자동으로 나타납니다.",
            compact8in ? 18 : 20, palette.textMuted, false);
        emptyView.setGravity(Gravity.CENTER);
        emptyView.setLineSpacing(6f, 1.15f);
        emptyView.setPadding(24, 24, 24, 24);
        body.addView(emptyView, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        lyricsPane = buildLyricsPane();
        lyricsPane.setVisibility(View.GONE);
        body.addView(lyricsPane, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        searchPane = buildSearchPane();
        searchPane.setVisibility(View.GONE);
        body.addView(searchPane, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        notifPane = buildNotifPane();
        notifPane.setVisibility(View.GONE);
        body.addView(notifPane, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        col.addView(body, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        updateTabStyles();
        return col;
    }

    private View makeUnderlineTab(String label, final int tab, int height) {
        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        int tabW = compact8in ? 82 : 106;

        TextView tv = makeText(label, compact8in ? 19 : 23, palette.textMuted, false);
        tv.setGravity(Gravity.CENTER);
        tv.setSingleLine(true);
        box.addView(tv, new LinearLayout.LayoutParams(tabW, height - 3));

        View line = new View(ctx);
        box.addView(line, new LinearLayout.LayoutParams(tabW - 18, 3));

        if (tab == TAB_BROWSE) { tabBrowseLbl = tv; tabBrowseLine = line; }
        else if (tab == TAB_QUEUE) { tabQueueLbl = tv; tabQueueLine = line; }
        else if (tab == TAB_LYRICS) { tabLyricsLbl = tv; tabLyricsLine = line; }
        else if (tab == TAB_SEARCH) { tabSearchLbl = tv; tabSearchLine = line; }
        else { tabNotifLbl = tv; tabNotifLine = line; }

        box.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) { switchTab(tab); }
        });
        return box;
    }

    private LinearLayout buildLyricsPane() {
        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);

        LinearLayout hdr = new LinearLayout(ctx);
        hdr.setOrientation(LinearLayout.HORIZONTAL);
        hdr.setGravity(Gravity.CENTER_VERTICAL);
        lyricsSongTitle = makeText("재생 중인 곡의 가사가 여기에 표시됩니다", compact8in ? 18 : 20, palette.textPrimary, true);
        lyricsSongTitle.setSingleLine(true);
        lyricsSongTitle.setEllipsize(TextUtils.TruncateAt.END);
        hdr.addView(lyricsSongTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        lyricsSourceBadge = makeText("", compact8in ? 13 : 15, palette.accentText, false);
        LinearLayout.LayoutParams sblp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sblp.leftMargin = 12;
        hdr.addView(lyricsSourceBadge, sblp);
        box.addView(hdr, lpMatchWrap(2, 0, 2, 8));

        lyricsStageBox = new FrameLayout(ctx);
        lyricsStageBox.setPadding(1, 1, 1, 1);

        lyricsList = new ListView(ctx);
        lyricsList.setDivider(null);
        lyricsList.setSelector(android.R.color.transparent);
        lyricsList.setCacheColorHint(0);
        lyricsList.setPadding(20, 18, 20, 18);
        lyricsList.setClipToPadding(false);
        lyricsAdapter = new LyricsAdapter();
        lyricsList.setAdapter(lyricsAdapter);
        lyricsList.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override public void onItemClick(AdapterView<?> parent, View view, int pos, long id) {
                if (pos < 0 || pos >= parsedLrc.size() || nowPlaying == null) return;
                long target = Math.max(0L, parsedLrc.get(pos).timeMs - currentLyricsOffsetMs);
                beginOptimisticSeek(target);
                sendCtrl("seekTo", target);
                showToast("가사 위치로 이동: " + BridgeThemePalette.formatDuration(target));
            }
        });
        lyricsStageBox.addView(lyricsList, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        lyricsPlainScroll = new ScrollView(ctx);
        lyricsPlainScroll.setVisibility(View.GONE);
        lyricsPlainText = makeText("", compact8in ? 20 : 23, palette.textPrimary, false);
        lyricsPlainText.setLineSpacing(10f, 1.25f);
        lyricsPlainText.setPadding(26, 20, 26, 24);
        lyricsPlainScroll.addView(lyricsPlainText, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        lyricsStageBox.addView(lyricsPlainScroll, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        lyricsEmptyView = makeText("재생 중인 곡이 없습니다.\n곡이 재생되면 K8 가사 캐시와 스마트폰에서 자동으로 가사를 불러옵니다.",
            compact8in ? 18 : 20, palette.textMuted, false);
        lyricsEmptyView.setGravity(Gravity.CENTER);
        lyricsEmptyView.setLineSpacing(6f, 1.15f);
        lyricsEmptyView.setPadding(24, 24, 24, 24);
        lyricsStageBox.addView(lyricsEmptyView, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        box.addView(lyricsStageBox, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Sync bar: [공통 싱크 / 이 곡만]  [-0.1초]  label(tap reset)  [+0.1초]
        LinearLayout bar = new LinearLayout(ctx);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);

        btnSyncScope = makeText("공통 싱크", compact8in ? 16 : 18, palette.accentText, true);
        btnSyncScope.setGravity(Gravity.CENTER);
        btnSyncScope.setPadding(16, 0, 16, 0);
        btnSyncScope.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) {
                globalSyncMode = !globalSyncMode;
                updateLyricsOffsetLabel();
            }
        });

        btnSyncMinus = makeText("-0.1초", compact8in ? 16 : 18, palette.textPrimary, true);
        btnSyncMinus.setGravity(Gravity.CENTER);
        btnSyncMinus.setPadding(20, 0, 20, 0);
        btnSyncMinus.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) { shiftLyricsOffset(-100); }
        });

        lyricsOffsetLbl = makeText("공통 싱크: 0.0초 (누르면 초기화)", compact8in ? 15 : 17, palette.textMuted, false);
        lyricsOffsetLbl.setGravity(Gravity.CENTER);
        lyricsOffsetLbl.setSingleLine(true);
        lyricsOffsetLbl.setEllipsize(TextUtils.TruncateAt.END);
        lyricsOffsetLbl.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) {
                if (localLyrics == null) return;
                if (globalSyncMode) {
                    localLyrics.setGlobalOffsetMs(0);
                } else if (!lyricsTrackKey.isEmpty()) {
                    localLyrics.setOffsetMs(lyricsTrackKey, 0);
                }
                currentLyricsOffsetMs = localLyrics.getOffsetMs(lyricsTrackKey);
                updateLyricsOffsetLabel();
                updateActiveLyricLine(true);
            }
        });

        btnSyncPlus = makeText("+0.1초", compact8in ? 16 : 18, palette.textPrimary, true);
        btnSyncPlus.setGravity(Gravity.CENTER);
        btnSyncPlus.setPadding(20, 0, 20, 0);
        btnSyncPlus.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) { shiftLyricsOffset(100); }
        });

        int bh = compact8in ? 42 : 46;
        LinearLayout.LayoutParams scLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, bh);
        scLp.rightMargin = 8;
        bar.addView(btnSyncScope, scLp);
        bar.addView(btnSyncMinus, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, bh));
        bar.addView(lyricsOffsetLbl, new LinearLayout.LayoutParams(0, bh, 1f));
        bar.addView(btnSyncPlus, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, bh));
        box.addView(bar, lpMatchWrap(0, 8, 0, 0));
        updateLyricsOffsetLabel();
        return box;
    }

    private LinearLayout buildSearchPane() {
        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);

        LinearLayout bar = new LinearLayout(ctx);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);

        searchInput = new EditText(ctx);
        searchInput.setTypeface(BridgeThemePalette.font(ctx, false));
        searchInput.setTextSize(TypedValue.COMPLEX_UNIT_PX, compact8in ? 19 : 22);
        searchInput.setHint("가수명이나 곡명을 검색해 목록에서 고르세요");
        searchInput.setSingleLine(true);
        searchInput.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        searchInput.setPadding(16, 10, 16, 10);
        searchInput.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override public boolean onEditorAction(TextView v, int actionId, KeyEvent event) {
                if (actionId == EditorInfo.IME_ACTION_SEARCH
                        || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                        && event.getAction() == KeyEvent.ACTION_UP)) {
                    submitSearch(searchInput.getText().toString());
                    return true;
                }
                return false;
            }
        });
        int barH = compact8in ? 50 : 56;
        bar.addView(searchInput, new LinearLayout.LayoutParams(0, barH, 1f));

        btnClearSearch = makeText("✕", compact8in ? 18 : 20, palette.textMuted, true);
        btnClearSearch.setGravity(Gravity.CENTER);
        btnClearSearch.setVisibility(View.GONE);
        btnClearSearch.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) { clearSearchResults(); }
        });
        LinearLayout.LayoutParams clrLp = new LinearLayout.LayoutParams(compact8in ? 48 : 54, barH);
        clrLp.leftMargin = 8;
        bar.addView(btnClearSearch, clrLp);

        btnSearchGo = makeText("검색", compact8in ? 18 : 20, palette.accentText, true);
        btnSearchGo.setGravity(Gravity.CENTER);
        btnSearchGo.setPadding(24, 0, 24, 0);
        btnSearchGo.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) { submitSearch(searchInput.getText().toString()); }
        });
        LinearLayout.LayoutParams goLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, barH);
        goLp.leftMargin = 8;
        bar.addView(btnSearchGo, goLp);
        box.addView(bar, lpMatchWrap(0, 2, 0, 12));

        FrameLayout searchBody = new FrameLayout(ctx);

        searchSuggestBox = new LinearLayout(ctx);
        searchSuggestBox.setOrientation(LinearLayout.VERTICAL);
        quickSearchHeader = makeText("빠른 검색", compact8in ? 16 : 18, palette.textMuted, false);
        searchSuggestBox.addView(quickSearchHeader, lpMatchWrap(2, 0, 0, 8));

        LinearLayout quickRow1 = new LinearLayout(ctx);
        quickRow1.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout quickRow2 = new LinearLayout(ctx);
        quickRow2.setOrientation(LinearLayout.HORIZONTAL);
        quickChips.clear();
        for (int i = 0; i < QUICK_QUERIES.length; i++) {
            final String q = QUICK_QUERIES[i];
            TextView chip = makeText(q, compact8in ? 16 : 19, palette.textPrimary, false);
            chip.setGravity(Gravity.CENTER);
            chip.setOnClickListener(new OnClickListener() {
                @Override public void onClick(View v) {
                    searchInput.setText(q);
                    submitSearch(q);
                }
            });
            quickChips.add(chip);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, compact8in ? 46 : 52, 1f);
            if (i % 3 != 0) clp.leftMargin = 10;
            (i < 3 ? quickRow1 : quickRow2).addView(chip, clp);
        }
        searchSuggestBox.addView(quickRow1, lpMatchWrap(0, 0, 0, 8));
        searchSuggestBox.addView(quickRow2, lpMatchWrap(0, 0, 0, 14));

        recentSearchHeader = makeText("최근 검색", compact8in ? 16 : 18, palette.textMuted, false);
        searchSuggestBox.addView(recentSearchHeader, lpMatchWrap(2, 0, 0, 8));
        recentSearchBox = new LinearLayout(ctx);
        recentSearchBox.setOrientation(LinearLayout.VERTICAL);
        searchSuggestBox.addView(recentSearchBox, lpMatchWrap(0, 0, 0, 0));
        searchBody.addView(searchSuggestBox, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        searchResultsBox = new FrameLayout(ctx);
        searchResultsBox.setPadding(1, 1, 1, 1);
        searchResultsBox.setVisibility(View.GONE);

        searchList = new ListView(ctx);
        searchList.setDividerHeight(1);
        searchList.setSelector(android.R.color.transparent);
        searchList.setCacheColorHint(0);
        searchList.setScrollingCacheEnabled(false);
        searchList.setAnimationCacheEnabled(false);
        searchList.setOverScrollMode(View.OVER_SCROLL_NEVER);
        searchAdapter = new SearchResultsAdapter();
        searchList.setAdapter(searchAdapter);
        searchList.setRecyclerListener(coverRecycler);
        searchList.setOnScrollListener(flingArtDeferrer);
        searchList.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override public void onItemClick(AdapterView<?> parent, View view, int pos, long id) {
                if (pos < 0 || pos >= searchResults.size()) return;
                BridgeModels.BrowseItem item = searchResults.get(pos);
                if (item.browsable && !item.playable) {
                    currentTab = TAB_BROWSE;
                    updateTabStyles();
                    searchPane.setVisibility(View.GONE);
                    navigateInto(item);
                } else {
                    onBrowseItemTapped(item);
                }
            }
        });
        searchResultsBox.addView(searchList, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        searchEmptyView = makeText("", compact8in ? 18 : 20, palette.textMuted, false);
        searchEmptyView.setGravity(Gravity.CENTER);
        searchEmptyView.setPadding(24, 24, 24, 24);
        searchEmptyView.setVisibility(View.GONE);
        searchResultsBox.addView(searchEmptyView, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        searchBody.addView(searchResultsBox, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        box.addView(searchBody, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        renderRecentSearches();
        return box;
    }

    private LinearLayout buildRightPane() {
        LinearLayout col = new LinearLayout(ctx);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        boolean shortStage = stageHeight <= 590;
        int hPad = compact8in ? 18 : 28;
        int vPad = shortStage ? 10 : 18;
        col.setPadding(hPad, vPad, hPad, vPad);

        // Source header: / 앱 이름 ... 기기명
        LinearLayout top = new LinearLayout(ctx);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);

        npSrcSlash = new BridgeThemePalette.SlashView(ctx, palette.accent);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(9, 16);
        slp.rightMargin = 8;
        top.addView(npSrcSlash, slp);

        npAppLabel = makeText("현재 재생 없음", compact8in ? 16 : 19, palette.accentMuted, true);
        npAppLabel.setSingleLine(true);
        npAppLabel.setEllipsize(TextUtils.TruncateAt.END);
        top.addView(npAppLabel, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        npDeviceLabel = makeText("", compact8in ? 14 : 16, palette.textMuted, false);
        npDeviceLabel.setSingleLine(true);
        npDeviceLabel.setEllipsize(TextUtils.TruncateAt.END);
        top.addView(npDeviceLabel);
        col.addView(top, lpMatchWrap(0, 0, 0, 6));

        // Hero album art
        int artSize = shortStage ? (compact8in ? 102 : 118) : (compact8in ? 132 : 156);
        heroArtFrame = new FrameLayout(ctx);
        heroArtFrame.setPadding(1, 1, 1, 1);

        heroArtFallback = new BridgeThemePalette.FallbackGlyphView(
            ctx, BridgeThemePalette.FallbackGlyphView.GLYPH_MUSIC, palette.textDim);
        heroArtFrame.addView(heroArtFallback, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        heroArtImg = new ImageView(ctx);
        heroArtImg.setScaleType(ImageView.ScaleType.CENTER_CROP);
        heroArtImg.setVisibility(View.GONE);
        heroArtFrame.addView(heroArtImg, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        heroArtNotch = new BridgeThemePalette.CornerNotchView(ctx, palette.accent);
        heroArtFrame.addView(heroArtNotch, new FrameLayout.LayoutParams(
            compact8in ? 16 : 20, compact8in ? 24 : 30, Gravity.TOP | Gravity.LEFT));
        col.addView(heroArtFrame, new LinearLayout.LayoutParams(artSize, artSize));

        // Flexible spacer
        col.addView(new View(ctx), new LinearLayout.LayoutParams(1, 0, 1f));

        // Track title (fixed 2-line box)
        npTitle = makeText("재생 중인 곡이 없습니다", compact8in ? 21 : 25, palette.textPrimary, true);
        npTitle.setGravity(Gravity.CENTER);
        npTitle.setMaxLines(2);
        npTitle.setEllipsize(TextUtils.TruncateAt.END);
        col.addView(npTitle, lpMatchPx(shortStage ? (compact8in ? 52 : 60) : (compact8in ? 62 : 76), 0, 2, 0, 2));

        npArtist = makeText("왼쪽에서 음악을 선택해 주세요", compact8in ? 17 : 20, palette.textSecondary, false);
        npArtist.setGravity(Gravity.CENTER);
        npArtist.setSingleLine(true);
        npArtist.setEllipsize(TextUtils.TruncateAt.END);
        col.addView(npArtist, lpMatchWrap(0, 0, 0, 4));

        // Fixed 2-row BridgeKaraokeView mini lyric
        npMiniLyric = new BridgeKaraokeView(ctx);
        npMiniLyric.setPaddingPx(6, 2);
        npMiniLyric.setMaxRows(2);
        npMiniLyric.setVisibility(View.INVISIBLE);
        npMiniLyric.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) { switchTab(TAB_LYRICS); }
        });
        col.addView(npMiniLyric, lpMatchPx(shortStage ? (compact8in ? 52 : 58) : (compact8in ? 60 : 70), 2, 0, 2, 4));

        // Custom SeekBar with 2.2s optimistic seek hold
        npSeek = new SeekBar(ctx);
        npSeek.setMax(1000);
        npSeek.setPadding(10, 10, 10, 10);
        npSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (fromUser && nowPlaying != null && nowPlaying.durMs > 0L) {
                    long target = (nowPlaying.durMs * progress) / 1000L;
                    npPos.setText(BridgeThemePalette.formatDuration(target));
                }
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) { userSeeking = true; }
            @Override public void onStopTrackingTouch(SeekBar seekBar) {
                userSeeking = false;
                if (service != null && nowPlaying != null && nowPlaying.durMs > 0L) {
                    long target = (nowPlaying.durMs * seekBar.getProgress()) / 1000L;
                    beginOptimisticSeek(target);
                    service.sendControl("seekTo", nowPlaying.pkg, target);
                }
            }
        });
        col.addView(npSeek, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 36));

        LinearLayout times = new LinearLayout(ctx);
        times.setOrientation(LinearLayout.HORIZONTAL);
        npPos = makeText("0:00", compact8in ? 15 : 17, palette.textMuted, false);
        npDur = makeText("0:00", compact8in ? 15 : 17, palette.textMuted, false);
        npDur.setGravity(Gravity.RIGHT);
        times.addView(npPos, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        times.addView(npDur, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        col.addView(times, lpMatchWrap(4, 0, 4, 8));

        // Circular transport buttons (mb_ic_ctrl_prev / play / pause / next)
        LinearLayout ctrls = new LinearLayout(ctx);
        ctrls.setOrientation(LinearLayout.HORIZONTAL);
        ctrls.setGravity(Gravity.CENTER);

        int sideBtn = shortStage ? (compact8in ? 56 : 64) : (compact8in ? 62 : 72);
        int mainBtn = shortStage ? (compact8in ? 68 : 78) : (compact8in ? 76 : 90);
        int sidePad = shortStage ? 14 : 16;
        int mainPad = shortStage ? 16 : 19;

        btnPrev = makeCircleCtrlBtn(R.drawable.mb_ic_ctrl_prev, sidePad, "이전 곡", new OnClickListener() {
            @Override public void onClick(View v) { sendCtrl("prev", 0L); }
        });
        btnPlay = makeCircleCtrlBtn(R.drawable.mb_ic_ctrl_play, mainPad, "재생 또는 일시정지", new OnClickListener() {
            @Override public void onClick(View v) { sendCtrl("toggle", 0L); }
        });
        btnNext = makeCircleCtrlBtn(R.drawable.mb_ic_ctrl_next, sidePad, "다음 곡", new OnClickListener() {
            @Override public void onClick(View v) { sendCtrl("next", 0L); }
        });

        ctrls.addView(btnPrev, new LinearLayout.LayoutParams(sideBtn, sideBtn));
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(mainBtn, mainBtn);
        plp.leftMargin = compact8in ? 18 : 24;
        plp.rightMargin = compact8in ? 18 : 24;
        ctrls.addView(btnPlay, plp);
        ctrls.addView(btnNext, new LinearLayout.LayoutParams(sideBtn, sideBtn));
        col.addView(ctrls, lpMatchWrap(0, 0, 0, 10));

        // Icon-only ★/♥ · shuffle · repeat row
        LinearLayout extras = new LinearLayout(ctx);
        extras.setOrientation(LinearLayout.HORIZONTAL);

        int exPad = compact8in ? 7 : 9;
        btnLike = makeExtraToggleBtn(R.drawable.mb_ic_ctrl_star, exPad, "좋아요", new OnClickListener() {
            @Override public void onClick(View v) { sendCtrl("like", 0L); }
        });
        btnShuffle = makeExtraToggleBtn(R.drawable.mb_ic_ctrl_shuffle, exPad, "랜덤", new OnClickListener() {
            @Override public void onClick(View v) {
                int next = (nowPlaying != null && nowPlaying.shuffle != 0) ? 0 : 1;
                sendCtrl("shuffle", next);
            }
        });
        btnRepeat = makeExtraToggleBtn(R.drawable.mb_ic_ctrl_repeat, exPad, "반복", new OnClickListener() {
            @Override public void onClick(View v) {
                int cur = nowPlaying == null ? 0 : nowPlaying.repeat;
                int next = cur == 0 ? 2 : (cur == 2 ? 1 : 0);
                sendCtrl("repeat", next);
            }
        });

        int exh = shortStage ? 44 : 50;
        extras.addView(btnLike, new LinearLayout.LayoutParams(0, exh, 1f));
        LinearLayout.LayoutParams shLp = new LinearLayout.LayoutParams(0, exh, 1f);
        shLp.leftMargin = 8;
        extras.addView(btnShuffle, shLp);
        LinearLayout.LayoutParams rpLp = new LinearLayout.LayoutParams(0, exh, 1f);
        rpLp.leftMargin = 8;
        extras.addView(btnRepeat, rpLp);
        col.addView(extras, lpMatchWrap(0, 0, 0, 0));

        return col;
    }

    private ImageView makeCircleCtrlBtn(int resId, int pad, String desc, OnClickListener onClick) {
        ImageView iv = new ImageView(ctx);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        iv.setPadding(pad, pad, pad, pad);
        iv.setImageResource(resId);
        iv.setContentDescription(desc);
        iv.setOnClickListener(onClick);
        return iv;
    }

    private ImageView makeExtraToggleBtn(int resId, int pad, String desc, OnClickListener onClick) {
        ImageView iv = new ImageView(ctx);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        iv.setPadding(0, pad, 0, pad);
        iv.setImageResource(resId);
        iv.setContentDescription(desc);
        iv.setOnClickListener(onClick);
        return iv;
    }

    // ── Theme Application (Full Live Re-Skin) ─────────────────────────────────

    private void applyPaletteToViews() {
        BridgeThemePalette p = palette;
        setBackgroundColor(Color.TRANSPARENT);

        if (leftPane != null) leftPane.setBackgroundColor(p.railBg);
        if (centerPane != null) centerPane.setBackgroundColor(p.panelBg);
        if (rightPane != null) rightPane.setBackgroundColor(p.panelBg);
        if (vDivider1 != null) vDivider1.setBackgroundColor(p.hairline);
        if (vDivider2 != null) vDivider2.setBackgroundColor(p.hairline);
        if (leftBottomDivider != null) leftBottomDivider.setBackgroundColor(p.hairline);
        if (centerTopDivider != null) centerTopDivider.setBackgroundColor(p.hairline);

        if (brandLabel != null) brandLabel.setTextColor(p.textPrimary);
        boolean connected = service != null && service.isConnected();
        if (connBadge != null) connBadge.setTextColor(connected ? p.accentText : p.textMuted);
        if (btnSettings != null) {
            btnSettings.setTextColor(p.textSecondary);
            btnSettings.setBackground(BridgeThemePalette.touchRow(0x00000000, p.btnPressedBg));
        }

        updateTabStyles();
        if (tabBrowseLine != null) tabBrowseLine.setBackgroundColor(p.accent);
        if (tabQueueLine != null) tabQueueLine.setBackgroundColor(p.accent);
        if (tabLyricsLine != null) tabLyricsLine.setBackgroundColor(p.accent);
        if (tabSearchLine != null) tabSearchLine.setBackgroundColor(p.accent);
        if (tabNotifLine != null) tabNotifLine.setBackgroundColor(p.accent);

        if (btnRefresh != null) {
            btnRefresh.setTextColor(p.textSecondary);
            btnRefresh.setBackground(BridgeThemePalette.touchCard(p.btnBg, p.btnPressedBg, p.border, 1, BridgeThemePalette.RADIUS_SHARP));
        }
        if (btnBack != null) {
            btnBack.setTextColor(p.textPrimary);
            btnBack.setBackground(BridgeThemePalette.touchCard(p.btnBg, p.btnPressedBg, p.border, 1, BridgeThemePalette.RADIUS_SHARP));
        }
        if (crumbTitle != null) crumbTitle.setTextColor(p.textPrimary);
        if (crumbCount != null) crumbCount.setTextColor(p.textMuted);

        int solidListBg = solidListSurface(p.rowBg);
        if (listContainer != null) {
            listContainer.setBackground(BridgeThemePalette.roundRect(solidListBg, p.border, 1, BridgeThemePalette.RADIUS_SHARP));
        }
        if (mainList != null) {
            mainList.setDivider(BridgeThemePalette.roundRect(p.hairline, 0, 0, 0f));
            mainList.setDividerHeight(1);
        }
        if (emptyView != null) emptyView.setTextColor(p.textMuted);

        // Notifications inbox pane
        updateNotifPrivacyBtn();
        if (btnClearNotif != null) {
            btnClearNotif.setTextColor(p.textSecondary);
            btnClearNotif.setBackground(BridgeThemePalette.touchCard(p.btnBg, p.btnPressedBg, p.border, 1, BridgeThemePalette.RADIUS_SHARP));
        }
        if (notifListBox != null) {
            notifListBox.setBackground(BridgeThemePalette.roundRect(solidListBg, p.border, 1, BridgeThemePalette.RADIUS_SHARP));
        }
        if (notifList != null) {
            notifList.setDivider(BridgeThemePalette.roundRect(p.hairline, 0, 0, 0f));
            notifList.setDividerHeight(1);
        }
        if (notifEmptyView != null) notifEmptyView.setTextColor(p.textMuted);
        if (currentTab == TAB_NOTIF) renderNotifPane();

        // Lyrics pane
        if (lyricsSongTitle != null) lyricsSongTitle.setTextColor(p.textPrimary);
        if (lyricsSourceBadge != null) lyricsSourceBadge.setTextColor(p.accentText);
        if (lyricsStageBox != null) {
            lyricsStageBox.setBackground(BridgeThemePalette.roundRect(p.rowBg, p.border, 1, BridgeThemePalette.RADIUS_SHARP));
        }
        if (lyricsPlainText != null) lyricsPlainText.setTextColor(p.textPrimary);
        if (lyricsEmptyView != null) lyricsEmptyView.setTextColor(p.textMuted);
        if (btnSyncMinus != null) {
            btnSyncMinus.setTextColor(p.textPrimary);
            btnSyncMinus.setBackground(BridgeThemePalette.touchCard(p.btnBg, p.btnPressedBg, p.border, 1, BridgeThemePalette.RADIUS_SHARP));
        }
        if (btnSyncPlus != null) {
            btnSyncPlus.setTextColor(p.textPrimary);
            btnSyncPlus.setBackground(BridgeThemePalette.touchCard(p.btnBg, p.btnPressedBg, p.border, 1, BridgeThemePalette.RADIUS_SHARP));
        }
        if (lyricsOffsetLbl != null) lyricsOffsetLbl.setTextColor(p.textMuted);
        updateLyricsOffsetLabel();

        // Search pane
        if (searchInput != null) {
            searchInput.setTextColor(p.textPrimary);
            searchInput.setHintTextColor(p.textDim);
            searchInput.setBackground(BridgeThemePalette.roundRect(p.cardBg, p.border, 1, BridgeThemePalette.RADIUS_SHARP));
        }
        if (btnClearSearch != null) {
            btnClearSearch.setTextColor(p.textMuted);
            btnClearSearch.setBackground(BridgeThemePalette.touchCard(p.btnBg, p.btnPressedBg, p.border, 1, BridgeThemePalette.RADIUS_SHARP));
        }
        if (btnSearchGo != null) {
            btnSearchGo.setTextColor(p.accentText);
            btnSearchGo.setBackground(BridgeThemePalette.touchCard(p.chipActiveBg, p.btnPressedBg, p.accent, 1, BridgeThemePalette.RADIUS_SHARP));
        }
        if (quickSearchHeader != null) quickSearchHeader.setTextColor(p.textMuted);
        if (recentSearchHeader != null) recentSearchHeader.setTextColor(p.textMuted);
        for (int i = 0; i < quickChips.size(); i++) {
            TextView chip = quickChips.get(i);
            chip.setTextColor(p.textPrimary);
            chip.setBackground(BridgeThemePalette.touchCard(p.cardBg, p.btnPressedBg, p.border, 1, BridgeThemePalette.RADIUS_SHARP));
        }
        if (searchResultsBox != null) {
            searchResultsBox.setBackground(BridgeThemePalette.roundRect(solidListSurface(p.rowBg), p.border, 1, BridgeThemePalette.RADIUS_SHARP));
        }
        if (searchList != null) {
            searchList.setDivider(BridgeThemePalette.roundRect(p.hairline, 0, 0, 0f));
            searchList.setDividerHeight(1);
        }
        if (searchEmptyView != null) searchEmptyView.setTextColor(p.textMuted);
        renderRecentSearches();

        // Right Now Playing pane
        if (npSrcSlash != null) npSrcSlash.setColor(p.accent);
        if (npAppLabel != null) npAppLabel.setTextColor(p.accentMuted);
        if (npDeviceLabel != null) npDeviceLabel.setTextColor(p.textMuted);
        if (heroArtFrame != null) {
            heroArtFrame.setBackground(BridgeThemePalette.roundRect(p.cardBg, p.border, 1, BridgeThemePalette.RADIUS_ART));
        }
        if (heroArtFallback != null) heroArtFallback.setColor(p.textDim);
        if (heroArtNotch != null) heroArtNotch.setColor(p.accent);
        if (npTitle != null) npTitle.setTextColor(p.textPrimary);
        if (npArtist != null) npArtist.setTextColor(p.textSecondary);
        if (npSeek != null) {
            npSeek.setProgressDrawable(BridgeThemePalette.seekProgressDrawable(p.progressBg, p.progressFill));
            npSeek.setThumb(BridgeThemePalette.seekThumbDrawable(p.textPrimary, compact8in ? 15 : 17));
        }
        if (npPos != null) npPos.setTextColor(p.textMuted);
        if (npDur != null) npDur.setTextColor(p.textMuted);

        if (btnPrev != null) {
            btnPrev.setBackground(BridgeThemePalette.touchCircle(p.btnBg, p.btnPressedBg, p.ringNeutral, 2));
            btnPrev.setColorFilter(BridgeThemePalette.tintColorFilter(p.textPrimary));
        }
        if (btnPlay != null) {
            btnPlay.setBackground(BridgeThemePalette.touchCircle(p.btnBg, p.btnPressedBg, p.ringBorder, 2));
            btnPlay.setColorFilter(BridgeThemePalette.tintColorFilter(p.textPrimary));
        }
        if (btnNext != null) {
            btnNext.setBackground(BridgeThemePalette.touchCircle(p.btnBg, p.btnPressedBg, p.ringNeutral, 2));
            btnNext.setColorFilter(BridgeThemePalette.tintColorFilter(p.textPrimary));
        }
        updateExtraToggleButtons();

        if (toastBanner != null) {
            toastBanner.setTextColor(p.textPrimary);
            toastBanner.setBackground(BridgeThemePalette.roundRect(p.cardBg, p.accent, 1, BridgeThemePalette.RADIUS_SHARP));
        }

        // Refresh dynamic lists & active karaoke colors
        lastAppsRailSig = "";
        renderAppsRail();
        renderFilterChips();
        if (listAdapter != null) listAdapter.notifyDataSetChanged();
        if (searchAdapter != null) searchAdapter.notifyDataSetChanged();
        if (lyricsAdapter != null) lyricsAdapter.notifyDataSetChanged();
        updateActiveLyricLine(true);
    }

    private void updateExtraToggleButtons() {
        if (btnLike == null || btnShuffle == null || btnRepeat == null) return;
        BridgeThemePalette p = palette;
        BridgeModels.NowPlaying np = nowPlaying;

        boolean lkOn = np != null && np.liked;
        String lkLbl = (np == null || np.likeLabel.isEmpty())
            ? ((np != null && BridgeModels.PKG_APPLE_MUSIC.equals(np.pkg)) ? "별표" : "좋아요")
            : np.likeLabel;
        boolean star = "별표".equals(lkLbl) || "즐겨찾기".equals(lkLbl);
        int likeIcon = star
            ? (lkOn ? R.drawable.mb_ic_ctrl_star_on : R.drawable.mb_ic_ctrl_star)
            : (lkOn ? R.drawable.mb_ic_ctrl_heart_on : R.drawable.mb_ic_ctrl_heart);
        styleToggleBtn(btnLike, likeIcon, lkOn, p);

        boolean shOn = np != null && np.shuffle != 0;
        styleToggleBtn(btnShuffle, shOn ? R.drawable.mb_ic_ctrl_shuffle_on : R.drawable.mb_ic_ctrl_shuffle, shOn, p);

        int rep = np == null ? 0 : np.repeat;
        boolean rpOn = rep != 0;
        int repIcon = rep == 1 ? R.drawable.mb_ic_ctrl_repeat_one
            : (rep == 2 ? R.drawable.mb_ic_ctrl_repeat_on : R.drawable.mb_ic_ctrl_repeat);
        styleToggleBtn(btnRepeat, repIcon, rpOn, p);
    }

    private static void styleToggleBtn(ImageView iv, int iconRes, boolean on, BridgeThemePalette p) {
        iv.setImageResource(iconRes);
        iv.setColorFilter(BridgeThemePalette.tintColorFilter(on ? p.accentText : p.textMuted));
        iv.setBackground(BridgeThemePalette.touchCard(
            on ? p.rowActiveBg : p.cardBg,
            p.btnPressedBg,
            on ? p.accent : p.border,
            1, BridgeThemePalette.RADIUS_SHARP));
    }

    // ── Settings Dialog (Standalone App Notice + Split Guide) ─────────────────

    private void openSettingsDialog() {
        final List<String> labels = new ArrayList<String>();
        final List<Runnable> actions = new ArrayList<Runnable>();

        final boolean standaloneInstalled = CarBridgeService.isStandaloneInstalled(ctx);
        if (standaloneInstalled) {
            labels.add("⚠ 구 별도 앱(ccNC Media Bridge) 제거 안내");
            actions.add(new Runnable() {
                @Override public void run() { showStandaloneUninstallDialog(); }
            });
        }

        if (service != null) {
            final BridgeModels.NotifConfig ncfg = service.getNotifConfig();
            labels.add("차량 알림 팝업: " + (ncfg.enabled ? "켜짐" : "꺼짐"));
            actions.add(new Runnable() {
                @Override public void run() {
                    BridgeModels.NotifConfig next = new BridgeModels.NotifConfig(
                            !ncfg.enabled, ncfg.privacyMode, ncfg.hideAppName, ncfg.durationSec);
                    service.updateNotifConfig(next);
                    showToast(next.enabled ? "차량 알림 팝업을 켰습니다" : "차량 알림 팝업을 껐습니다");
                }
            });
            labels.add("알림 프라이버시 모드: " + (ncfg.privacyMode ? "켜짐 (내용 숨김)" : "꺼짐"));
            actions.add(new Runnable() {
                @Override public void run() {
                    BridgeModels.NotifConfig next = new BridgeModels.NotifConfig(
                            ncfg.enabled, !ncfg.privacyMode, ncfg.hideAppName, ncfg.durationSec);
                    service.updateNotifConfig(next);
                    showToast(next.privacyMode ? "프라이버시 모드 켜짐 (알림만 표시)" : "프라이버시 모드 꺼짐");
                }
            });
            labels.add("알림 앱 이름까지 숨김: " + (ncfg.hideAppName ? "켜짐" : "꺼짐"));
            actions.add(new Runnable() {
                @Override public void run() {
                    BridgeModels.NotifConfig next = new BridgeModels.NotifConfig(
                            ncfg.enabled, ncfg.privacyMode, !ncfg.hideAppName, ncfg.durationSec);
                    service.updateNotifConfig(next);
                    showToast(next.hideAppName ? "프라이버시 시 앱 이름도 숨깁니다" : "프라이버시 시 앱 이름은 표시합니다");
                }
            });
            final boolean followStock = service.isFollowStockPrivacy();
            final boolean stockNow = service.isStockPrivacyActive();
            labels.add("순정 프라이버시 자동 연동: " + (followStock ? "켜짐" : "꺼짐")
                    + (stockNow ? " (차량 감지됨)" : ""));
            actions.add(new Runnable() {
                @Override public void run() {
                    service.setFollowStockPrivacy(!followStock);
                    showToast(!followStock ? "차량 순정 프라이버시(조수석 착석)와 자동 연동합니다"
                            : "순정 프라이버시 자동 연동을 껐습니다");
                }
            });
        }

        labels.add("분할화면 설정 열기");
        actions.add(new Runnable() {
            @Override public void run() {
                if (host != null) {
                    host.onOpenSplitSettings();
                } else {
                    showToast("홈 설정에서 분할화면 설정을 열어 주세요");
                }
            }
        });

        labels.add("분할화면 미디어 사용 안내");
        actions.add(new Runnable() {
            @Override public void run() { showSplitGuideDialog(); }
        });

        if (host != null) {
            labels.add("미디어 허브로 돌아가기");
            actions.add(new Runnable() {
                @Override public void run() { host.onExitToHub(); }
            });
        }

        int themeId = palette.dayTone
            ? AlertDialog.THEME_DEVICE_DEFAULT_LIGHT
            : AlertDialog.THEME_DEVICE_DEFAULT_DARK;
        AlertDialog.Builder b = new AlertDialog.Builder(ctx, themeId)
            .setTitle("미디어 브리지 설정")
            .setItems(labels.toArray(new String[0]), new DialogInterface.OnClickListener() {
                @Override public void onClick(DialogInterface dialog, int which) {
                    if (which >= 0 && which < actions.size()) actions.get(which).run();
                }
            })
            .setNegativeButton("닫기", null);
        try { b.show(); } catch (RuntimeException ignored) { }
    }

    private void showStandaloneUninstallDialog() {
        int themeId = palette.dayTone
            ? AlertDialog.THEME_DEVICE_DEFAULT_LIGHT
            : AlertDialog.THEME_DEVICE_DEFAULT_DARK;
        try {
            new AlertDialog.Builder(ctx, themeId)
                .setTitle("구 별도 앱 제거 안내")
                .setMessage("ccNC Media Bridge 기능이 이제 K8 ccNC 홈 테마에 완전 통합되었습니다.\n\n"
                    + "기존 별도 앱(" + STANDALONE_PKG + ")이 함께 설치되어 있으면 블루투스·Wi-Fi 연결이 "
                    + "겹칠 수 있으므로 제거를 권장합니다.")
                .setPositiveButton("앱 정보 열기", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface dialog, int which) {
                        try {
                            Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.parse("package:" + STANDALONE_PKG));
                            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                            ctx.startActivity(i);
                        } catch (RuntimeException e) {
                            showToast("설정에서 ccNC Media Bridge 앱을 제거해 주세요");
                        }
                    }
                })
                .setNegativeButton("닫기", null)
                .show();
        } catch (RuntimeException ignored) { }
    }

    private void showSplitGuideDialog() {
        int themeId = palette.dayTone
            ? AlertDialog.THEME_DEVICE_DEFAULT_LIGHT
            : AlertDialog.THEME_DEVICE_DEFAULT_DARK;
        try {
            new AlertDialog.Builder(ctx, themeId)
                .setTitle("분할화면 미디어 안내")
                .setMessage("내비게이션 분할화면에서도 별도 앱 없이 동일 프로세스(0-IPC)로 빠르게 동작합니다.\n\n"
                    + "• 상단 탭으로 [목록] · [앨범] · [가사] 모드를 전환합니다.\n"
                    + "• 앨범 표지 또는 가사를 누르면 앨범↔가사 화면이 바로 바뀝니다.\n"
                    + "• 재생바를 터치·드래그해 원하는 구간으로 바로 이동할 수 있습니다.\n"
                    + "• 위/아래 스와이프로 분할 페이지 전환, 왼쪽 가장자리 스와이프로 닫기, ↗ 버튼으로 전체 화면을 엽니다.")
                .setPositiveButton("확인", null)
                .show();
        } catch (RuntimeException ignored) { }
    }

    // ── Navigation & Actions ──────────────────────────────────────────────────

    private void switchTab(int tab) {
        currentTab = tab;
        updateTabStyles();
        if (tab == TAB_SEARCH) {
            crumbBar.setVisibility(View.GONE);
            filterBar.setVisibility(View.GONE);
            listContainer.setVisibility(View.GONE);
            emptyView.setVisibility(View.GONE);
            lyricsPane.setVisibility(View.GONE);
            notifPane.setVisibility(View.GONE);
            searchPane.setVisibility(View.VISIBLE);
            renderRecentSearches();
            renderSearchState();
        } else if (tab == TAB_LYRICS) {
            crumbBar.setVisibility(View.GONE);
            filterBar.setVisibility(View.GONE);
            listContainer.setVisibility(View.GONE);
            emptyView.setVisibility(View.GONE);
            searchPane.setVisibility(View.GONE);
            notifPane.setVisibility(View.GONE);
            hideKeyboard();
            lyricsPane.setVisibility(View.VISIBLE);
            renderLyricsView();
            updateActiveLyricLine(true);
            scheduleProgressTick();
        } else if (tab == TAB_NOTIF) {
            crumbBar.setVisibility(View.GONE);
            filterBar.setVisibility(View.GONE);
            listContainer.setVisibility(View.GONE);
            emptyView.setVisibility(View.GONE);
            searchPane.setVisibility(View.GONE);
            lyricsPane.setVisibility(View.GONE);
            hideKeyboard();
            notifPane.setVisibility(View.VISIBLE);
            if (service != null) service.markNotificationsRead();
            updateNotifTabBadge();
            renderNotifPane();
        } else {
            searchPane.setVisibility(View.GONE);
            lyricsPane.setVisibility(View.GONE);
            notifPane.setVisibility(View.GONE);
            hideKeyboard();
            if (tab == TAB_BROWSE && browseItems.isEmpty() && browseSections.isEmpty()
                    && !browseLoading && !selectedPkg.isEmpty()) {
                openRootFor(selectedPkg);
            }
            refreshCenterList();
        }
    }

    private void updateTabStyles() {
        styleUnderlineTab(tabBrowseLbl, tabBrowseLine, currentTab == TAB_BROWSE);
        styleUnderlineTab(tabQueueLbl, tabQueueLine, currentTab == TAB_QUEUE);
        styleUnderlineTab(tabLyricsLbl, tabLyricsLine, currentTab == TAB_LYRICS);
        styleUnderlineTab(tabSearchLbl, tabSearchLine, currentTab == TAB_SEARCH);
        styleUnderlineTab(tabNotifLbl, tabNotifLine, currentTab == TAB_NOTIF);
    }

    private void styleUnderlineTab(TextView tv, View line, boolean active) {
        if (tv == null || line == null) return;
        tv.setTextColor(active ? palette.textPrimary : palette.textMuted);
        tv.setTypeface(BridgeThemePalette.font(ctx, active), Typeface.NORMAL);
        line.setBackgroundColor(palette.accent);
        line.setVisibility(active ? View.VISIBLE : View.INVISIBLE);
    }

    private void selectApp(String pkg) {
        if (pkg == null || pkg.isEmpty()) return;
        selectedPkg = pkg;
        lastAppsRailSig = "";
        renderAppsRail();
        if (service != null) service.sendControl("selectApp", pkg, 0L);
        BridgeModels.AppEntry entry = findApp(pkg);
        if (entry != null && !entry.canBrowse && entry.hasQueue) {
            switchTab(TAB_QUEUE);
            return;
        }
        if (currentTab != TAB_BROWSE) {
            browseItems.clear();
            browseSections.clear();
            browseLoading = false;
            switchTab(TAB_BROWSE);
        } else {
            openRootFor(pkg);
        }
    }

    private void openRootFor(String pkg) {
        browseStack.clear();
        browseStack.add(new NavCrumb("", BridgeModels.defaultAppLabel(pkg)));
        requestCurrentFolder();
    }

    private void navigateInto(BridgeModels.BrowseItem folder) {
        browseStack.add(new NavCrumb(folder.mediaId, folder.title));
        requestCurrentFolder();
    }

    private void navigateUp() {
        if (browseStack.size() <= 1) return;
        browseStack.remove(browseStack.size() - 1);
        requestCurrentFolder();
    }

    private void selectFilter(BridgeModels.BrowseFilter filter) {
        if (filter == null) return;
        browseStack.clear();
        browseStack.add(new NavCrumb(filter.id, filter.id.isEmpty() ? selectedAppLabel() : filter.label));
        requestCurrentFolder();
    }

    private void requestCurrentFolder() {
        if (service == null || !service.isConnected() || selectedPkg.isEmpty()) {
            refreshCenterList();
            return;
        }
        NavCrumb top = browseStack.isEmpty() ? new NavCrumb("", selectedAppLabel()) : browseStack.get(browseStack.size() - 1);
        browseLoading = true;
        browseError = "";
        browseItems.clear();
        browseSections.clear();
        refreshCenterList();
        service.requestBrowse(selectedPkg, top.parentId, 0, 80);
    }

    private void refreshCurrentView() {
        if (service == null || !service.isConnected()) {
            showToast("스마트폰과 연결되지 않았습니다");
            return;
        }
        if (currentTab == TAB_BROWSE) {
            if (browseStack.isEmpty() && !selectedPkg.isEmpty()) openRootFor(selectedPkg);
            else requestCurrentFolder();
        } else if (currentTab == TAB_LYRICS) {
            if (nowPlaying != null && !nowPlaying.title.isEmpty()) {
                lyricsTrackKey = "";
                requestLyricsForCurrent(true);
            }
        } else if (currentTab == TAB_SEARCH) {
            if (!lastSearchQuery.isEmpty()) submitSearch(lastSearchQuery);
        } else if (currentTab == TAB_NOTIF) {
            renderNotifPane();
        } else {
            service.sendControl("refresh", selectedPkg, 0L);
        }
    }

    private void onListItemClicked(int pos) {
        if (service == null || !service.isConnected()) {
            showToast("스마트폰 연결 후 이용해 주세요");
            return;
        }
        if (currentTab == TAB_BROWSE) {
            if (pos < 0 || pos >= listAdapter.getCount()) return;
            Object entry = listAdapter.getItem(pos);
            if (entry instanceof BridgeModels.BrowseItem) onBrowseItemTapped((BridgeModels.BrowseItem) entry);
        } else if (currentTab == TAB_QUEUE) {
            if (queueList == null || pos < 0 || pos >= queueList.items.size()) return;
            BridgeModels.QueueEntry qe = queueList.items.get(pos);
            String pkg = !queueList.pkg.isEmpty() ? queueList.pkg : selectedPkg;
            service.playItem(pkg, qe.mediaId, qe.queueId);
            showToast("대기열 선택: " + qe.title);
        }
    }

    private void submitSearch(String raw) {
        String q = raw == null ? "" : raw.trim();
        if (q.isEmpty()) return;
        hideKeyboard();
        saveRecentSearch(q);
        renderRecentSearches();
        if (service == null || !service.isConnected()) {
            showToast("스마트폰 연결 후 검색할 수 있습니다");
            return;
        }
        String pkg = !selectedPkg.isEmpty() ? selectedPkg
            : (nowPlaying != null ? nowPlaying.pkg : BridgeModels.PKG_YT_MUSIC);
        lastSearchQuery = q;
        searchLoading = true;
        searchError = "";
        searchResults.clear();
        renderSearchState();
        service.requestBrowse(pkg, BridgeModels.PREFIX_SEARCH_BROWSE + q, 0, 30);
    }

    private void clearSearchResults() {
        lastSearchQuery = "";
        searchLoading = false;
        searchError = "";
        searchResults.clear();
        if (searchInput != null) searchInput.setText("");
        renderSearchState();
    }

    private void renderSearchState() {
        if (searchSuggestBox == null || searchResultsBox == null) return;
        boolean showResults = !lastSearchQuery.isEmpty();
        btnClearSearch.setVisibility(showResults ? View.VISIBLE : View.GONE);
        searchSuggestBox.setVisibility(showResults ? View.GONE : View.VISIBLE);
        searchResultsBox.setVisibility(showResults ? View.VISIBLE : View.GONE);
        if (!showResults) return;

        if (searchLoading) {
            searchList.setVisibility(View.GONE);
            searchEmptyView.setText("\"" + lastSearchQuery + "\" 검색 중입니다...");
            searchEmptyView.setVisibility(View.VISIBLE);
        } else if (!searchError.isEmpty()) {
            searchList.setVisibility(View.GONE);
            searchEmptyView.setText(searchError);
            searchEmptyView.setVisibility(View.VISIBLE);
        } else if (searchResults.isEmpty()) {
            searchList.setVisibility(View.GONE);
            searchEmptyView.setText("\"" + lastSearchQuery + "\"에 대한 검색 결과가 없습니다.");
            searchEmptyView.setVisibility(View.VISIBLE);
        } else {
            searchEmptyView.setVisibility(View.GONE);
            searchList.setVisibility(View.VISIBLE);
        }
        searchAdapter.notifyDataSetChanged();
    }

    private void sendCtrl(String action, long val) {
        if (service == null || !service.isConnected()) {
            showToast("스마트폰 연결 대기 중입니다");
            return;
        }
        String pkg = nowPlaying != null && !nowPlaying.pkg.isEmpty() ? nowPlaying.pkg : selectedPkg;
        service.sendControl(action, pkg, val);
    }

    private void hideKeyboard() {
        try {
            InputMethodManager imm = (InputMethodManager) ctx.getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null && searchInput != null) imm.hideSoftInputFromWindow(searchInput.getWindowToken(), 0);
        } catch (RuntimeException ignored) { }
    }

    // ── CarBridgeContract.Listener ────────────────────────────────────────────

    @Override public void onConnectionChanged(boolean connected, String transport, String deviceName) {
        if (destroyed) return;
        if (!connected) {
            // No answer is coming any more, also when the screen is hidden and the failure is dropped below.
            browseLoading = false;
            if (searchLoading) {
                searchLoading = false;
                searchError = "연결이 끊겼습니다. 다시 검색해 주세요.";
                if (isActivelyVisible()) renderSearchState();
                else dirty |= DIRTY_SEARCH;
            }
        }
        if (!isActivelyVisible()) {
            pendingConnected = connected;
            pendingTransport = transport;
            pendingDevice = deviceName;
            dirty |= DIRTY_CONNECTION;
            if (!connected) {
                dirty &= ~(DIRTY_PLAY | DIRTY_BROWSE);
                pendingPlaying = null;
                pendingBrowse = pendingSearch = null;
            }
            return;
        }
        connectedDeviceName = connected && deviceName != null ? deviceName : "";
        if (connected) {
            boolean wifi = CarBridgeContract.TRANSPORT_WIFI.equals(transport);
            connBadge.setText(wifi ? "● Wi-Fi" : "● BT");
            connBadge.setTextColor(palette.accentText);
            npDeviceLabel.setText(connectedDeviceName.isEmpty() ? "스마트폰" : connectedDeviceName);
            artRetryAt = 0L;
            retryMissingArt();
            // The list was lost with the old connection. A list still on its way is asked again by the service.
            if (currentTab == TAB_BROWSE && !browseLoading && !selectedPkg.isEmpty()
                    && browseItems.isEmpty() && browseSections.isEmpty()) {
                if (browseStack.isEmpty()) openRootFor(selectedPkg);
                else requestCurrentFolder();
                return;
            }
        } else {
            connBadge.setText("● 대기");
            connBadge.setTextColor(palette.textMuted);
            npDeviceLabel.setText("");
            nowPlaying = null;
            clearPendingSeek();
            ui.removeCallbacks(progressTick);
            npAppLabel.setText("현재 재생 없음");
            npTitle.setText("재생 중인 곡이 없습니다");
            npArtist.setText("스마트폰 연결을 기다리는 중");
            btnPlay.setImageResource(R.drawable.mb_ic_ctrl_play);
            heroArtImg.setVisibility(View.GONE);
            heroArtFallback.setVisibility(View.VISIBLE);
            if (npMiniLyric != null) npMiniLyric.setVisibility(View.INVISIBLE);
            updateExtraToggleButtons();
            updateSeekProgress();
            requestLyricsForCurrent(false);
            lastAppsRailSig = "";
            renderAppsRail();
        }
        refreshCenterList();
    }

    @Override public void onAppsUpdated(List<BridgeModels.AppEntry> updated) {
        if (destroyed) return;
        apps.clear();
        if (updated != null) apps.addAll(updated);
        Collections.sort(apps, new Comparator<BridgeModels.AppEntry>() {
            @Override public int compare(BridgeModels.AppEntry a, BridgeModels.AppEntry b) {
                int r = BridgeModels.priorityRank(a.pkg) - BridgeModels.priorityRank(b.pkg);
                return r != 0 ? r : a.label.compareToIgnoreCase(b.label);
            }
        });
        if (!isActivelyVisible()) { dirty |= DIRTY_APPS; return; }
        applyApps();
    }

    private void applyApps() {
        if (selectedPkg.isEmpty() && !apps.isEmpty()) {
            String activePkg = "";
            for (int i = 0; i < apps.size(); i++) {
                if (apps.get(i).active) { activePkg = apps.get(i).pkg; break; }
            }
            selectedPkg = activePkg.isEmpty() ? apps.get(0).pkg : activePkg;
            if (currentTab == TAB_BROWSE) openRootFor(selectedPkg);
        }
        renderAppsRail();
    }

    private static boolean sameTrackAndControls(BridgeModels.NowPlaying a, BridgeModels.NowPlaying b) {
        if (a == b) return true;
        if (a == null || b == null) return false;
        return a.pkg.equals(b.pkg) && a.appLabel.equals(b.appLabel) && a.title.equals(b.title)
            && a.artist.equals(b.artist) && a.artHash.equals(b.artHash) && a.playing == b.playing
            && a.durMs == b.durMs && a.liked == b.liked && a.canLike == b.canLike
            && a.likeLabel.equals(b.likeLabel) && a.shuffle == b.shuffle && a.repeat == b.repeat;
    }

    @Override public void onNowPlaying(BridgeModels.NowPlaying np) {
        if (destroyed) return;
        long received = SystemClock.elapsedRealtime();
        if (!isActivelyVisible()) {
            pendingPlaying = np;
            pendingPlayingAt = received;
            dirty |= DIRTY_PLAY;
            return;
        }
        applyPlaying(np, received);
    }

    private void applyPlaying(BridgeModels.NowPlaying np, long received) {
        BridgeModels.NowPlaying prev = nowPlaying;
        long prevEstPos = currentPlaybackPosMs();
        long nowElapsed = SystemClock.elapsedRealtime();
        if (np == null) {
            nowPlaying = null;
            clearPendingSeek();
            updateExtraToggleButtons();
            refreshHighlights();
            requestLyricsForCurrent(false);
            return;
        }
        if (pendingSeekTargetMs >= 0L) {
            String key = trackKey(np);
            if (!key.equals(pendingSeekTrackKey) || nowElapsed >= pendingSeekUntilElapsed) {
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
        nowPlayingAnchorElapsed = received;
        long curEstPos = currentPlaybackPosMs();
        boolean stateOrJump = prev == null || prev.playing != np.playing || !prev.title.equals(np.title)
            || Math.abs(curEstPos - prevEstPos) > 700L;
        if (sameTrackAndControls(prev, np)) {
            retryMissingArt();
            updateSeekProgress();
            updateActiveLyricLine(stateOrJump);
            scheduleProgressTick();
            return;
        }
        if (selectedPkg.isEmpty() && !np.pkg.isEmpty()) selectedPkg = np.pkg;
        String src = np.appLabel.isEmpty() ? BridgeModels.defaultAppLabel(np.pkg) : np.appLabel;
        npAppLabel.setText(src.isEmpty() ? "스마트폰 미디어" : src);
        npTitle.setText(np.title.isEmpty() ? "제목 없음" : np.title);
        npArtist.setText(np.artist.isEmpty() ? "아티스트 정보 없음" : np.artist);
        btnPlay.setImageResource(np.playing ? R.drawable.mb_ic_ctrl_pause : R.drawable.mb_ic_ctrl_play);
        updateExtraToggleButtons();

        updateSeekProgress();
        updateActiveLyricLine(stateOrJump);
        scheduleProgressTick();
        bindHeroArt(np.artHash);
        requestLyricsForCurrent(false);
        renderAppsRail();
        refreshHighlights();
    }

    @Override public void onQueueUpdated(BridgeModels.QueueList queue) {
        if (destroyed) return;
        queueList = queue == null
            ? new BridgeModels.QueueList("", -1L, Collections.<BridgeModels.QueueEntry>emptyList())
            : queue;
        if (!isActivelyVisible()) { dirty |= DIRTY_QUEUE; return; }
        if (currentTab == TAB_QUEUE) refreshCenterList();
    }

    @Override public void onBrowseResult(BridgeModels.BrowseResp resp) {
        if (destroyed || resp == null) return;
        if (!isActivelyVisible()) {
            if (resp.parentId.startsWith(BridgeModels.PREFIX_SEARCH_BROWSE)) {
                if (!lastSearchQuery.isEmpty() && !resp.parentId.equals(
                        BridgeModels.PREFIX_SEARCH_BROWSE + lastSearchQuery)) return;
                pendingSearch = resp;
                dirty |= DIRTY_SEARCH;
            } else if (isCurrentFolder(resp)) {
                pendingBrowse = resp;
                dirty |= DIRTY_BROWSE;
            }
            return;
        }
        if (resp.parentId.startsWith(BridgeModels.PREFIX_SEARCH_BROWSE)) {
            String q = resp.parentId.substring(BridgeModels.PREFIX_SEARCH_BROWSE.length());
            if (!lastSearchQuery.isEmpty() && !q.equals(lastSearchQuery)) return;
            searchLoading = false;
            searchResults.clear();
            if (resp.ok) {
                searchError = "";
                searchResults.addAll(resp.items);
            } else {
                searchError = resp.error.isEmpty() ? "검색 결과를 불러오지 못했습니다." : resp.error;
            }
            renderSearchState();
            return;
        }
        if (!isCurrentFolder(resp)) return;
        browseLoading = false;
        browseItems.clear();
        browseFilters.clear();
        browseSections.clear();
        if (resp.ok) {
            browseError = "";
            browseItems.addAll(resp.items);
            browseFilters.addAll(resp.filters);
            browseSections.addAll(resp.sections);
            if (!resp.error.isEmpty()) showToast(resp.error);
            if (!resp.parentTitle.isEmpty() && !browseStack.isEmpty()) {
                NavCrumb top = browseStack.get(browseStack.size() - 1);
                if (top.parentId.equals(resp.parentId)) {
                    browseStack.set(browseStack.size() - 1, new NavCrumb(top.parentId, resp.parentTitle));
                }
            }
        } else {
            browseError = resp.error.isEmpty()
                ? "이 앱은 외부 목록 탐색을 제한합니다.\n[대기열] 또는 [검색] 탭을 이용해 주세요." : resp.error;
        }
        if (currentTab == TAB_BROWSE) refreshCenterList();
    }

    /** A late answer for a folder the user already left must not replace the list on screen. */
    private boolean isCurrentFolder(BridgeModels.BrowseResp resp) {
        if (!selectedPkg.isEmpty() && !resp.pkg.equals(selectedPkg)) return false;
        return browseStack.isEmpty() || browseStack.get(browseStack.size() - 1).parentId.equals(resp.parentId);
    }

    @Override public void onArtLoaded(String artHash, byte[] jpeg) {
        if (destroyed || artHash == null || artHash.isEmpty() || jpeg == null || jpeg.length == 0 || artPool == null) return;
        if (!isActivelyVisible()) { dirty |= DIRTY_ART; return; }
        if ((nowPlaying != null && artHash.equals(nowPlaying.artHash)) || visitArt(artHash, null))
            artPool.decodeAsync(artHash, jpeg, artDecodedCb);
    }

    @Override public void onLyricsLoaded(BridgeModels.LyricsResp resp) {
        if (destroyed || resp == null) return;
        String respKey = resp.key.isEmpty() ? K8LocalLyricsStore.keyFor(resp.title, resp.artist) : resp.key;
        if (!respKey.equals(lyricsTrackKey)) return;
        lyricsLoading = false;
        if (currentLyrics != null && currentLyrics.found) {
            if (!resp.found) return;
            if (LrcParser.hasWordTimings(currentLyrics.syncedLrc) && !LrcParser.hasWordTimings(resp.syncedLrc)) return;
        }
        currentLyrics = resp;
        if (resp.found && localLyrics != null) localLyrics.saveAsync(resp);
        applyCurrentLyrics();
    }

    @Override public void onNotificationsChanged() {
        if (destroyed) return;
        if (!isActivelyVisible()) { dirty |= DIRTY_NOTIF; return; }
        if (currentTab == TAB_NOTIF && service != null && service.getUnreadNotifCount() > 0) {
            service.markNotificationsRead();
        }
        updateNotifTabBadge();
        if (currentTab == TAB_NOTIF) renderNotifPane();
    }

    @Override public void onError(String message) {
        if (destroyed || message == null || message.isEmpty() || message.contains("syncPos")) return;
        if (isActivelyVisible()) showToast(message);
    }

    // ── Lyrics Pipeline & 2.2s Optimistic Seek ────────────────────────────────

    private void requestLyricsForCurrent(boolean forceRemote) {
        if (nowPlaying == null || nowPlaying.title.isEmpty()) {
            lyricsTrackKey = "";
            currentLyrics = null;
            parsedLrc = Collections.emptyList();
            activeLrcIdx = -1;
            lyricsLoading = false;
            if (npMiniLyric != null) npMiniLyric.setVisibility(View.INVISIBLE);
            renderLyricsView();
            return;
        }
        final String key = K8LocalLyricsStore.keyFor(nowPlaying.title, nowPlaying.artist);
        if (!forceRemote && key.equals(lyricsTrackKey)) return;
        lyricsTrackKey = key;
        currentLyrics = null;
        parsedLrc = Collections.emptyList();
        activeLrcIdx = -1;
        lyricsLoading = true;
        currentLyricsOffsetMs = localLyrics == null ? 0 : localLyrics.getOffsetMs(key);
        if (npMiniLyric != null) npMiniLyric.setVisibility(View.INVISIBLE);
        renderLyricsView();

        final String title = nowPlaying.title;
        final String artist = nowPlaying.artist;
        final long durMs = nowPlaying.durMs;

        if (!forceRemote && service != null) {
            BridgeModels.LyricsResp mem = service.getCachedLyrics(key);
            if (mem != null && mem.found) {
                lyricsLoading = false;
                currentLyrics = mem;
                applyCurrentLyrics();
                maybeUpgradeToWordLyrics(key, title, artist, durMs, mem);
                return;
            }
        }
        if (!forceRemote && localLyrics != null) {
            localLyrics.lookupAsync(title, artist, new K8LocalLyricsStore.LookupCallback() {
                @Override public void onResult(String doneKey, BridgeModels.LyricsResp hit) {
                    if (destroyed || !doneKey.equals(lyricsTrackKey)) return;
                    if (hit != null && hit.found) {
                        lyricsLoading = false;
                        currentLyrics = hit;
                        applyCurrentLyrics();
                        maybeUpgradeToWordLyrics(doneKey, title, artist, durMs, hit);
                    } else if (service != null && service.isConnected()) {
                        service.requestLyrics(title, artist, durMs, false);
                    } else {
                        lyricsLoading = false;
                        renderLyricsView();
                    }
                }
            });
        } else if (service != null && service.isConnected()) {
            lyricsUpgradeTried.add(key);
            service.requestLyrics(title, artist, durMs, true);
        } else {
            lyricsLoading = false;
            renderLyricsView();
        }
    }

    private void maybeUpgradeToWordLyrics(String key, String title, String artist, long durMs,
            BridgeModels.LyricsResp current) {
        if (service == null || !service.isConnected() || current == null) return;
        if (LrcParser.hasWordTimings(current.syncedLrc)) return;
        if (lyricsUpgradeTried.add(key)) {
            service.requestLyrics(title, artist, durMs, true);
        }
    }

    private void applyCurrentLyrics() {
        if (!isActivelyVisible()) { dirty |= DIRTY_LYRICS; return; }
        parsedLrc = (currentLyrics != null && currentLyrics.found)
                ? LrcParser.parseCached(currentLyrics.syncedLrc) : Collections.<LrcParser.Line>emptyList();
        hasWordTimings = false;
        for (int i = 0; i < parsedLrc.size(); i++) {
            if (!parsedLrc.get(i).words.isEmpty()) { hasWordTimings = true; break; }
        }
        activeLrcIdx = -1;
        activeKaraokeView = null;
        renderLyricsView();
        updateActiveLyricLine(true);
        scheduleProgressTick();
    }

    private void renderLyricsView() {
        if (lyricsPane == null) return;
        if (nowPlaying == null || nowPlaying.title.isEmpty()) {
            lyricsSongTitle.setText("재생 중인 곡 없음");
            lyricsSourceBadge.setText("");
            lyricsList.setVisibility(View.GONE);
            lyricsPlainScroll.setVisibility(View.GONE);
            lyricsEmptyView.setText("재생 중인 곡이 없습니다.\n곡이 재생되면 K8 가사 캐시와 스마트폰에서 자동으로 가사를 불러옵니다.");
            lyricsEmptyView.setVisibility(View.VISIBLE);
            updateLyricsOffsetLabel();
            return;
        }
        String hdr = nowPlaying.artist.isEmpty() ? nowPlaying.title : nowPlaying.title + " — " + nowPlaying.artist;
        lyricsSongTitle.setText(hdr);
        updateLyricsOffsetLabel();

        if (lyricsLoading) {
            lyricsSourceBadge.setText("불러오는 중");
            lyricsList.setVisibility(View.GONE);
            lyricsPlainScroll.setVisibility(View.GONE);
            lyricsEmptyView.setText("가사를 불러오는 중입니다...");
            lyricsEmptyView.setVisibility(View.VISIBLE);
        } else if (!parsedLrc.isEmpty()) {
            String src = (currentLyrics != null && !currentLyrics.source.isEmpty()) ? currentLyrics.source : "싱크 가사";
            lyricsSourceBadge.setText(src + (hasWordTimings ? " · 음절 노래방" : " · 싱크 가사") + " · 터치로 이동");
            lyricsEmptyView.setVisibility(View.GONE);
            lyricsPlainScroll.setVisibility(View.GONE);
            lyricsList.setVisibility(View.VISIBLE);
            lyricsAdapter.notifyDataSetChanged();
        } else if (currentLyrics != null && currentLyrics.found && !currentLyrics.plain.isEmpty()) {
            lyricsSourceBadge.setText(currentLyrics.source.isEmpty() ? "일반 가사" : currentLyrics.source + " · 일반");
            lyricsEmptyView.setVisibility(View.GONE);
            lyricsList.setVisibility(View.GONE);
            lyricsPlainText.setText(currentLyrics.plain);
            lyricsPlainScroll.scrollTo(0, 0);
            lyricsPlainScroll.setVisibility(View.VISIBLE);
        } else {
            lyricsSourceBadge.setText("가사 없음");
            lyricsList.setVisibility(View.GONE);
            lyricsPlainScroll.setVisibility(View.GONE);
            lyricsEmptyView.setText("이 곡의 가사를 찾지 못했습니다.");
            lyricsEmptyView.setVisibility(View.VISIBLE);
        }
    }

    private void shiftLyricsOffset(int deltaMs) {
        if (localLyrics == null) return;
        if (globalSyncMode) {
            localLyrics.adjustGlobalOffsetMs(deltaMs);
        } else {
            if (lyricsTrackKey.isEmpty()) return;
            localLyrics.adjustOffsetMs(lyricsTrackKey, deltaMs);
        }
        currentLyricsOffsetMs = localLyrics.getOffsetMs(lyricsTrackKey);
        updateLyricsOffsetLabel();
        updateActiveLyricLine(true);
    }

    private void updateLyricsOffsetLabel() {
        if (lyricsOffsetLbl == null) return;
        int globalMs = localLyrics == null ? 0 : localLyrics.getGlobalOffsetMs();
        int songMs = (localLyrics == null || lyricsTrackKey.isEmpty()) ? 0 : localLyrics.getSongOffsetMs(lyricsTrackKey);
        if (btnSyncScope != null) {
            btnSyncScope.setText(globalSyncMode ? "공통 싱크" : "이 곡만");
            btnSyncScope.setTextColor(globalSyncMode ? palette.accentText : palette.textPrimary);
            btnSyncScope.setBackground(BridgeThemePalette.touchCard(
                globalSyncMode ? palette.chipActiveBg : palette.btnBg,
                palette.btnPressedBg,
                globalSyncMode ? palette.accent : palette.border,
                1, BridgeThemePalette.RADIUS_SHARP));
        }
        double gSec = globalMs / 1000.0;
        double sSec = songMs / 1000.0;
        String gSign = gSec > 0 ? "+" : "";
        String sSign = sSec > 0 ? "+" : "";
        if (globalSyncMode) {
            lyricsOffsetLbl.setText(String.format(Locale.US,
                "공통(BT): %s%.1f초 · 이 곡 %s%.1f초 (초기화)", gSign, gSec, sSign, sSec));
        } else {
            lyricsOffsetLbl.setText(String.format(Locale.US,
                "이 곡: %s%.1f초 · 공통 %s%.1f초 (초기화)", sSign, sSec, gSign, gSec));
        }
    }

    private static String trackKey(BridgeModels.NowPlaying np) {
        return np == null ? "" : (np.pkg + "\n" + np.title + "\n" + np.artist);
    }

    private void clearPendingSeek() {
        pendingSeekTargetMs = -1L;
        pendingSeekUntilElapsed = 0L;
        pendingSeekTrackKey = "";
    }

    private void beginOptimisticSeek(long targetMs) {
        if (nowPlaying == null || nowPlaying.durMs <= 0L) return;
        long clamped = Math.max(0L, Math.min(nowPlaying.durMs, targetMs));
        long now = SystemClock.elapsedRealtime();
        pendingSeekTargetMs = clamped;
        pendingSeekAnchorElapsed = now;
        pendingSeekUntilElapsed = now + 2200L;
        pendingSeekTrackKey = trackKey(nowPlaying);
        updateSeekProgress();
        updateActiveLyricLine(true);
    }

    private long currentPlaybackPosMs() {
        if (nowPlaying == null) return 0L;
        long now = SystemClock.elapsedRealtime();
        long pos;
        if (pendingSeekTargetMs >= 0L) {
            if (now < pendingSeekUntilElapsed && trackKey(nowPlaying).equals(pendingSeekTrackKey)) {
                pos = pendingSeekTargetMs + (nowPlaying.playing ? Math.max(0L, now - pendingSeekAnchorElapsed) : 0L);
            } else {
                clearPendingSeek();
                pos = nowPlaying.posMs + (nowPlaying.playing ? Math.max(0L, now - nowPlayingAnchorElapsed) : 0L);
            }
        } else {
            pos = nowPlaying.posMs;
            if (nowPlaying.playing) pos += Math.max(0L, now - nowPlayingAnchorElapsed);
        }
        if (nowPlaying.durMs > 0L && pos > nowPlaying.durMs) pos = nowPlaying.durMs;
        return Math.max(0L, pos);
    }

    private long lineEndFor(int idx) {
        if (idx < 0 || idx >= parsedLrc.size()) return 0L;
        if (idx + 1 < parsedLrc.size()) return parsedLrc.get(idx + 1).timeMs;
        LrcParser.Line ln = parsedLrc.get(idx);
        if (ln.endMs > ln.timeMs) return ln.endMs;
        return nowPlaying != null && nowPlaying.durMs > ln.timeMs ? nowPlaying.durMs : ln.timeMs + 4000L;
    }

    private void updateActiveLyricLine(boolean forceScroll) {
        if (parsedLrc.isEmpty()) {
            if (npMiniLyric != null) npMiniLyric.setVisibility(View.INVISIBLE);
            return;
        }
        long pos = currentPlaybackPosMs() + currentLyricsOffsetMs;
        int idx = LrcParser.activeIndex(parsedLrc, pos);
        if (idx != activeLrcIdx || forceScroll) {
            int previous = activeLrcIdx;
            activeLrcIdx = idx;
            activeKaraokeView = null;
            if (npMiniLyric != null) {
                if (idx >= 0 && idx < parsedLrc.size()) {
                    float basePx = stageHeight <= 590 ? (compact8in ? 19f : 22f) : (compact8in ? 21f : 25f);
                    npMiniLyric.bindLine(parsedLrc.get(idx), lineEndFor(idx), basePx,
                        palette.unsungText, palette.sungText, pos, false, true);
                    npMiniLyric.setVisibility(View.VISIBLE);
                } else {
                    npMiniLyric.setVisibility(View.INVISIBLE);
                }
            }
            if (currentTab == TAB_LYRICS && lyricsList != null && lyricsList.getVisibility() == View.VISIBLE) {
                int first = lyricsList.getFirstVisiblePosition();
                for (int i = 0; i < lyricsList.getChildCount(); i++) {
                    int line = first + i;
                    if (line >= parsedLrc.size()) break;
                    if (line >= Math.min(previous, idx) && line <= Math.max(previous, idx) + 3)
                        lyricsAdapter.getView(line, lyricsList.getChildAt(i), lyricsList);
                }
                if (idx >= 0) {
                    int h = lyricsList.getHeight();
                    int offset = h > 0 ? h / 4 : 84;
                    View target = lyricsList.getChildAt(idx - first);
                    if (target == null || Math.abs(target.getTop() - offset) > Math.max(12, h / 12)) {
                        if (forceScroll) lyricsList.setSelectionFromTop(idx, offset);
                        else lyricsList.smoothScrollToPositionFromTop(idx, offset, 240);
                    }
                }
            }
        } else if (idx >= 0) {
            if (currentTab == TAB_LYRICS && activeKaraokeView != null) {
                activeKaraokeView.updateTime(pos);
            }
            if (npMiniLyric != null && npMiniLyric.getVisibility() == View.VISIBLE) {
                npMiniLyric.updateTime(pos);
            }
        }
    }

    // ── Rendering Helpers ─────────────────────────────────────────────────────

    private void renderAppsRail() {
        if (appListBox == null) return;
        String playingPkg = (nowPlaying != null && nowPlaying.playing) ? nowPlaying.pkg : "";
        StringBuilder sig = new StringBuilder();
        sig.append(selectedPkg).append('|').append(playingPkg).append('|').append(apps.size())
            .append('|').append(palette.accent).append('|').append(palette.dayTone ? 'D' : 'N')
            .append('|').append(compact8in ? 'C' : 'W');
        for (int i = 0; i < apps.size(); i++) {
            BridgeModels.AppEntry a = apps.get(i);
            sig.append(';').append(a.pkg).append(':').append(a.label).append(':').append(a.active ? '1' : '0');
        }
        String nextSig = sig.toString();
        if (nextSig.equals(lastAppsRailSig) && appListBox.getChildCount() > 0) return;
        lastAppsRailSig = nextSig;

        appListBox.removeAllViews();
        if (apps.isEmpty()) {
            String[] defaults = {
                BridgeModels.PKG_YT_MUSIC, BridgeModels.PKG_APPLE_MUSIC, BridgeModels.PKG_MELON, BridgeModels.PKG_SPOTIFY
            };
            for (int i = 0; i < defaults.length; i++) {
                String pkg = defaults[i];
                appListBox.addView(buildAppRow(
                    new BridgeModels.AppEntry(pkg, BridgeModels.defaultAppLabel(pkg), true, true, false, BridgeModels.MODE_BROWSE),
                    true));
            }
            return;
        }
        for (int i = 0; i < apps.size(); i++) {
            appListBox.addView(buildAppRow(apps.get(i), false));
        }
    }

    private View buildAppRow(final BridgeModels.AppEntry a, final boolean placeholder) {
        boolean sel = a.pkg.equals(selectedPkg);
        boolean playingApp = nowPlaying != null && nowPlaying.playing && a.pkg.equals(nowPlaying.pkg);

        FrameLayout frame = new FrameLayout(ctx);
        int rowH = compact8in ? 64 : 74;
        frame.setBackground(BridgeThemePalette.touchRow(sel ? palette.rowActiveBg : 0x00000000, palette.btnPressedBg));
        frame.setAlpha(placeholder ? 0.50f : 1f);

        if (sel) {
            BridgeThemePalette.SlashView slash = new BridgeThemePalette.SlashView(ctx, palette.accent);
            FrameLayout.LayoutParams slp = new FrameLayout.LayoutParams(
                compact8in ? 14 : 18, compact8in ? 28 : 34, Gravity.LEFT | Gravity.CENTER_VERTICAL);
            slp.leftMargin = compact8in ? 8 : 12;
            frame.addView(slash, slp);
        }

        LinearLayout inner = new LinearLayout(ctx);
        inner.setOrientation(LinearLayout.HORIZONTAL);
        inner.setGravity(Gravity.CENTER_VERTICAL);
        inner.setPadding(compact8in ? 26 : 42, 0, compact8in ? 16 : 24, 0);

        TextView name = makeText(a.label, compact8in ? 24 : 31,
            sel ? palette.accentText : palette.textMuted, sel);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        inner.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (playingApp || (a.active && !placeholder)) {
            BridgeThemePalette.EqBarsView eq = new BridgeThemePalette.EqBarsView(ctx, palette.accent);
            LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(compact8in ? 18 : 22, compact8in ? 16 : 20);
            elp.leftMargin = 10;
            inner.addView(eq, elp);
        }

        frame.addView(inner, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        frame.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) {
                if (placeholder) {
                    showToast("스마트폰 앱을 먼저 연결해 주세요");
                    return;
                }
                selectApp(a.pkg);
            }
        });
        frame.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, rowH));
        return frame;
    }

    private void refreshCenterList() {
        if (currentTab == TAB_SEARCH || currentTab == TAB_LYRICS || currentTab == TAB_NOTIF) return;
        if (flushing) { centerPending = true; return; }
        if (!isActivelyVisible()) { centerPending = true; return; }
        boolean connected = service != null && service.isConnected();
        if (currentTab == TAB_BROWSE) {
            renderFilterChips();
            boolean inSub = browseStack.size() > 1;
            crumbBar.setVisibility(inSub ? View.VISIBLE : View.GONE);
            if (inSub) {
                NavCrumb top = browseStack.get(browseStack.size() - 1);
                crumbTitle.setText(top.title.isEmpty() ? selectedAppLabel() : top.title);
                int totalCount = countBrowseItems();
                crumbCount.setText(totalCount > 0 ? totalCount + "개" : "");
            }
            if (!connected) {
                showEmpty("스마트폰에서 ccNC 미디어 브리지 앱을 켜면\n블루투스·Wi-Fi로 자동 연결되어 음악 목록이 표시됩니다.");
            } else if (browseLoading) {
                showEmpty("목록을 불러오는 중입니다...");
            } else if (!browseError.isEmpty()) {
                showEmpty(browseError);
            } else if (!browseSections.isEmpty()) {
                showList();
            } else if (browseItems.isEmpty()) {
                showEmpty("표시할 항목이 없습니다.\n[대기열] 또는 [검색] 탭을 이용해 보세요.");
            } else {
                showList();
            }
        } else if (currentTab == TAB_QUEUE) {
            filterBar.setVisibility(View.GONE);
            int n = queueList == null ? 0 : queueList.items.size();
            crumbBar.setVisibility(View.VISIBLE);
            btnBack.setVisibility(View.GONE);
            String qLabel = queueList != null && !queueList.pkg.isEmpty()
                ? BridgeModels.defaultAppLabel(queueList.pkg) + " 재생 대기열" : "현재 재생 대기열";
            crumbTitle.setText(qLabel);
            crumbCount.setText(n > 0 ? n + "곡" : "");
            if (!connected) {
                showEmpty("스마트폰과 연결되면 현재 재생 대기열이 표시됩니다.");
            } else if (n == 0) {
                showEmpty("현재 앱에서 제공하는 재생 대기열이 없습니다.\n[탐색] 또는 [검색] 탭을 이용해 주세요.");
            } else {
                showList();
            }
        }
        if (currentTab == TAB_BROWSE) btnBack.setVisibility(View.VISIBLE);
        listAdapter.submit();
    }

    private int countBrowseItems() {
        if (!browseSections.isEmpty()) {
            int n = 0;
            for (int i = 0; i < browseSections.size(); i++) n += browseSections.get(i).items.size();
            return n;
        }
        return browseItems.size();
    }

    private void showEmpty(String msg) {
        listContainer.setVisibility(View.GONE);
        emptyView.setText(msg);
        emptyView.setVisibility(View.VISIBLE);
    }

    private void showList() {
        emptyView.setVisibility(View.GONE);
        listContainer.setVisibility(View.VISIBLE);
    }


    private void renderFilterChips() {
        if (filterChipBox == null) return;
        filterChipBox.removeAllViews();
        if (currentTab != TAB_BROWSE || browseFilters.isEmpty() || browseStack.size() > 1) {
            filterBar.setVisibility(View.GONE);
            return;
        }
        filterBar.setVisibility(View.VISIBLE);
        int h = compact8in ? 40 : 44;
        for (int i = 0; i < browseFilters.size(); i++) {
            final BridgeModels.BrowseFilter f = browseFilters.get(i);
            TextView chip = makeText(f.label, compact8in ? 17 : 19,
                f.active ? palette.accentText : palette.textMuted, true);
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(compact8in ? 14 : 18, 0, compact8in ? 14 : 18, 0);
            chip.setBackground(BridgeThemePalette.touchCard(
                f.active ? palette.chipActiveBg : palette.cardBg,
                palette.btnPressedBg,
                f.active ? palette.accent : palette.border,
                1, h * 0.5f));
            chip.setOnClickListener(new OnClickListener() {
                @Override public void onClick(View v) { selectFilter(f); }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, h);
            if (i > 0) lp.leftMargin = 10;
            filterChipBox.addView(chip, lp);
        }
    }

    private static int solidListSurface(int color) {
        int alpha = Color.alpha(color);
        return alpha >= 0xF2 ? color : ((color & 0x00FFFFFF) | 0xF2000000);
    }

    private LinearLayout buildNotifPane() {
        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);

        LinearLayout header = new LinearLayout(ctx);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        notifAppBar = new HorizontalScrollView(ctx);
        notifAppBar.setHorizontalScrollBarEnabled(false);
        notifAppBar.setOverScrollMode(View.OVER_SCROLL_NEVER);
        notifAppChipBox = new LinearLayout(ctx);
        notifAppChipBox.setOrientation(LinearLayout.HORIZONTAL);
        notifAppChipBox.setGravity(Gravity.CENTER_VERTICAL);
        notifAppBar.addView(notifAppChipBox, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        header.addView(notifAppBar, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        btnNotifPrivacy = makeText("프라이버시", compact8in ? 16 : 18, palette.textSecondary, true);
        btnNotifPrivacy.setGravity(Gravity.CENTER);
        btnNotifPrivacy.setPadding(compact8in ? 14 : 18, 0, compact8in ? 14 : 18, 0);
        btnNotifPrivacy.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) {
                if (service == null) return;
                BridgeModels.NotifConfig cur = service.getNotifConfig();
                BridgeModels.NotifConfig next = new BridgeModels.NotifConfig(
                        cur.enabled, !cur.privacyMode, cur.hideAppName, cur.durationSec);
                service.updateNotifConfig(next);
                showToast(next.privacyMode ? "프라이버시 모드 켜짐 (알림 내용 숨김)" : "프라이버시 모드 꺼짐");
                updateNotifPrivacyBtn();
                renderNotifPane();
            }
        });
        LinearLayout.LayoutParams prvLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, compact8in ? 40 : 44);
        prvLp.leftMargin = 10;
        header.addView(btnNotifPrivacy, prvLp);

        btnClearNotif = makeText("비우기", compact8in ? 16 : 18, palette.textSecondary, true);
        btnClearNotif.setGravity(Gravity.CENTER);
        btnClearNotif.setPadding(compact8in ? 14 : 18, 0, compact8in ? 14 : 18, 0);
        btnClearNotif.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) {
                if (service == null) return;
                service.clearNotificationHistory(notifSelectedPkg);
                showToast(notifSelectedPkg.isEmpty() ? "모든 알림을 비웠습니다" : "선택한 앱 알림을 비웠습니다");
                renderNotifPane();
            }
        });
        LinearLayout.LayoutParams clrLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, compact8in ? 40 : 44);
        clrLp.leftMargin = 10;
        header.addView(btnClearNotif, clrLp);
        box.addView(header, lpMatchWrap(0, 0, 0, compact8in ? 10 : 12));

        notifListBox = new FrameLayout(ctx);
        notifListBox.setPadding(1, 1, 1, 1);

        notifList = new ListView(ctx);
        notifList.setDividerHeight(1);
        notifList.setSelector(android.R.color.transparent);
        notifList.setCacheColorHint(0);
        notifList.setScrollingCacheEnabled(false);
        notifList.setAnimationCacheEnabled(false);
        notifList.setOverScrollMode(View.OVER_SCROLL_NEVER);
        notifAdapter = new NotifListAdapter();
        notifList.setAdapter(notifAdapter);
        notifListBox.addView(notifList, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        notifEmptyView = makeText("아직 도착한 스마트폰 알림이 없습니다.\n휴대폰 앱 설정에서 알림 받을 앱을 선택해 주세요.",
            compact8in ? 18 : 20, palette.textMuted, false);
        notifEmptyView.setGravity(Gravity.CENTER);
        notifEmptyView.setLineSpacing(6f, 1.15f);
        notifEmptyView.setPadding(24, 24, 24, 24);
        notifListBox.addView(notifEmptyView, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        box.addView(notifListBox, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        return box;
    }

    private void updateNotifTabBadge() {
        if (tabNotifLbl == null) return;
        int unread = service == null ? 0 : service.getUnreadNotifCount();
        tabNotifLbl.setText(unread > 0 ? ("알림 " + unread) : "알림");
    }

    private void updateNotifPrivacyBtn() {
        if (btnNotifPrivacy == null) return;
        boolean on = service != null && service.getNotifConfig().privacyMode;
        btnNotifPrivacy.setText(on ? "프라이버시 켜짐" : "프라이버시");
        if (on) {
            int copper = palette.dayTone ? 0xFFB8652E : 0xFFC77B48;
            int fill = palette.dayTone ? 0x26B8652E : 0x33C77B48;
            btnNotifPrivacy.setTextColor(copper);
            btnNotifPrivacy.setBackground(BridgeThemePalette.touchCard(
                    fill, palette.btnPressedBg, copper, 1, BridgeThemePalette.RADIUS_SHARP));
        } else {
            btnNotifPrivacy.setTextColor(palette.textSecondary);
            btnNotifPrivacy.setBackground(BridgeThemePalette.touchCard(
                    palette.btnBg, palette.btnPressedBg, palette.border, 1, BridgeThemePalette.RADIUS_SHARP));
        }
    }

    public void openNotificationInbox(String pkgFilter) {
        notifSelectedPkg = pkgFilter == null ? "" : pkgFilter;
        switchTab(TAB_NOTIF);
        renderNotifPane();
    }

    private void renderNotifPane() {
        if (notifAppChipBox == null || notifAdapter == null) return;
        updateNotifPrivacyBtn();
        List<BridgeModels.PhoneNotification> all = service == null
            ? Collections.<BridgeModels.PhoneNotification>emptyList()
            : service.getNotificationHistory();
        BridgeModels.NotifConfig cfg = service == null ? null : service.getNotifConfig();
        boolean privacy = cfg != null && cfg.privacyMode;
        boolean hideApp = privacy && cfg.hideAppName;

        // Group counts by app package (ordered by latest arrival)
        LinkedHashMap<String, String> appLabels = new LinkedHashMap<String, String>();
        LinkedHashMap<String, Integer> appCounts = new LinkedHashMap<String, Integer>();
        for (int i = 0; i < all.size(); i++) {
            BridgeModels.PhoneNotification pn = all.get(i);
            String pkg = pn.pkg == null || pn.pkg.isEmpty() ? "_other" : pn.pkg;
            String lbl = hideApp ? "비공개" : (!pn.appLabel.isEmpty() ? pn.appLabel : BridgeModels.defaultAppLabel(pkg));
            if (!appLabels.containsKey(pkg)) appLabels.put(pkg, lbl);
            Integer prev = appCounts.get(pkg);
            appCounts.put(pkg, prev == null ? 1 : prev + 1);
        }
        if (service != null && !notifSelectedPkg.isEmpty() && !appCounts.containsKey(notifSelectedPkg)) {
            notifSelectedPkg = "";
        }

        notifAppChipBox.removeAllViews();
        int chipH = compact8in ? 40 : 44;
        addNotifFilterChip("", "전체 (" + all.size() + ")", notifSelectedPkg.isEmpty(), chipH, true);
        if (!hideApp) {
            for (Map.Entry<String, Integer> entry : appCounts.entrySet()) {
                String pkg = entry.getKey();
                String label = appLabels.get(pkg) + " (" + entry.getValue() + ")";
                addNotifFilterChip(pkg, label, pkg.equals(notifSelectedPkg), chipH, false);
            }
        }

        List<BridgeModels.PhoneNotification> filtered = new ArrayList<BridgeModels.PhoneNotification>();
        for (int i = 0; i < all.size(); i++) {
            BridgeModels.PhoneNotification pn = all.get(i);
            String pkg = pn.pkg == null || pn.pkg.isEmpty() ? "_other" : pn.pkg;
            if (notifSelectedPkg.isEmpty() || notifSelectedPkg.equals(pkg)) filtered.add(pn);
        }
        if (btnClearNotif != null) btnClearNotif.setVisibility(all.isEmpty() ? View.GONE : View.VISIBLE);
        notifAdapter.submit(filtered, privacy, hideApp);
        boolean empty = filtered.isEmpty();
        notifList.setVisibility(empty ? View.GONE : View.VISIBLE);
        notifEmptyView.setVisibility(empty ? View.VISIBLE : View.GONE);
    }

    private void addNotifFilterChip(final String pkg, String label, boolean active, int h, boolean first) {
        TextView chip = makeText(label, compact8in ? 17 : 19,
            active ? palette.accentText : palette.textMuted, true);
        chip.setGravity(Gravity.CENTER);
        chip.setPadding(compact8in ? 14 : 18, 0, compact8in ? 14 : 18, 0);
        chip.setBackground(BridgeThemePalette.touchCard(
            active ? palette.chipActiveBg : palette.cardBg,
            palette.btnPressedBg,
            active ? palette.accent : palette.border,
            1, h * 0.5f));
        chip.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) {
                if (pkg.equals(notifSelectedPkg)) return;
                notifSelectedPkg = pkg;
                renderNotifPane();
            }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, h);
        if (!first) lp.leftMargin = 10;
        notifAppChipBox.addView(chip, lp);
    }

    private static final class CardHolder {
        LinearLayout root;
        FrameLayout artBox;
        BridgeThemePalette.FallbackGlyphView glyph;
        ImageView img;
        BridgeThemePalette.CornerNotchView notch;
        LinearLayout cap;
        TextView title;
        TextView sub;
        ArtTarget artTarget;
        BridgeModels.BrowseItem item;
        int cachedRev = -1;
        int cachedW = -1;
    }

    // The strip keeps its full scroll range and recycles off-screen cards in a small pool (0 allocs during scroll).
    private final class CardsRow extends HorizontalScrollView {
        final FrameLayout strip;
        final ArrayDeque<CardHolder> pool = new ArrayDeque<CardHolder>();
        BridgeModels.BrowseSection section;
        int cardW, stride, revision = -1, first = -1, last = -1;

        CardsRow() {
            super(BridgeStageView.this.ctx);
            strip = new FrameLayout(ctx);
            setHorizontalScrollBarEnabled(false);
            setOverScrollMode(View.OVER_SCROLL_NEVER);
            setPadding(0, 0, 0, 4);
            addView(strip, new FrameLayout.LayoutParams(1, ViewGroup.LayoutParams.WRAP_CONTENT));
        }

        void recycleAll() {
            for (int i = strip.getChildCount() - 1; i >= 0; i--) {
                View child = strip.getChildAt(i);
                strip.removeViewAt(i);
                recycleChild(child);
            }
            first = last = -1;
        }

        private void recycleChild(View child) {
            if (child.getTag() instanceof CardHolder) {
                CardHolder ch = (CardHolder) child.getTag();
                ch.img.setImageDrawable(null);
                ch.artTarget.hash = "";
                ch.item = null;
                if (pool.size() < 8) pool.addLast(ch);
            }
        }

        void bind(BridgeModels.BrowseSection next) {
            int width = compact8in ? 160 : 192;
            if (section != next || revision != themeRev || width != cardW) {
                boolean reset = section != next;
                section = next;
                revision = themeRev;
                cardW = width;
                stride = cardW + (compact8in ? 10 : 12);
                recycleAll();
                ViewGroup.LayoutParams lp = strip.getLayoutParams();
                lp.width = (next.items.size() - 1) * stride + cardW;
                // KitKat measures horizontal children with an unspecified width.
                strip.setMinimumWidth(lp.width);
                strip.setLayoutParams(lp);
                if (reset) scrollTo(0, 0);
            }
            syncCards(getScrollX(), getWidth());
        }

        @Override protected void onMeasure(int w, int h) {
            syncCards(getScrollX(), MeasureSpec.getSize(w));
            super.onMeasure(w, h);
        }

        @Override protected void onScrollChanged(int x, int y, int oldX, int oldY) {
            super.onScrollChanged(x, y, oldX, oldY);
            syncCards(x, getWidth());
        }

        void syncCards(int x, int width) {
            if (section == null || width <= 0) return;
            int start = Math.max(0, x / stride);
            int end = Math.min(section.items.size() - 1, (x + width - 1) / stride);
            if (start == first && end == last) return;
            for (int i = strip.getChildCount() - 1; i >= 0; i--) {
                View child = strip.getChildAt(i);
                int index = ((FrameLayout.LayoutParams) child.getLayoutParams()).leftMargin / stride;
                if (index < start || index > end) {
                    strip.removeViewAt(i);
                    recycleChild(child);
                }
            }
            int artH = compact8in ? 120 : 144;
            for (int i = start; i <= end; i++) {
                if (i >= first && i <= last) continue;
                CardHolder ch = pool.isEmpty() ? createVisualCard(cardW, artH) : pool.removeFirst();
                bindVisualCard(ch, section.items.get(i), cardW, artH, i == 0);
                FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(cardW, ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.leftMargin = i * stride;
                strip.addView(ch.root, Math.min(i - start, strip.getChildCount()), lp);
            }
            first = start;
            last = end;
        }
    }

    private CardHolder createVisualCard(int cardW, int artH) {
        final CardHolder ch = new CardHolder();
        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(1, 1, 1, 1);

        FrameLayout artBox = new FrameLayout(ctx);
        BridgeThemePalette.FallbackGlyphView glyph = new BridgeThemePalette.FallbackGlyphView(
            ctx, BridgeThemePalette.FallbackGlyphView.GLYPH_MUSIC, palette.textDim);
        artBox.addView(glyph, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        ImageView img = new ImageView(ctx);
        img.setScaleType(ImageView.ScaleType.CENTER_CROP);
        img.setVisibility(View.GONE);
        artBox.addView(img, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        BridgeThemePalette.CornerNotchView notch = new BridgeThemePalette.CornerNotchView(ctx, palette.accent);
        notch.setVisibility(View.GONE);
        artBox.addView(notch, new FrameLayout.LayoutParams(15, 22, Gravity.TOP | Gravity.LEFT));
        card.addView(artBox, new LinearLayout.LayoutParams(cardW - 2, artH));

        LinearLayout cap = new LinearLayout(ctx);
        cap.setOrientation(LinearLayout.VERTICAL);
        cap.setPadding(10, 8, 10, 10);

        TextView title = makeText("", compact8in ? 17 : 19, palette.textPrimary, true);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        cap.addView(title);

        TextView sub = makeText("", compact8in ? 14 : 16, palette.textMuted, false);
        sub.setSingleLine(true);
        sub.setEllipsize(TextUtils.TruncateAt.END);
        cap.addView(sub, lpMatchWrap(0, 2, 0, 0));

        card.addView(cap, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        card.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) {
                if (ch.item != null) onBrowseItemTapped(ch.item);
            }
        });

        ch.root = card;
        ch.artBox = artBox;
        ch.glyph = glyph;
        ch.img = img;
        ch.notch = notch;
        ch.cap = cap;
        ch.title = title;
        ch.sub = sub;
        ch.artTarget = new ArtTarget("", img, glyph);
        card.setTag(ch);
        return ch;
    }

    private void bindVisualCard(CardHolder ch, BridgeModels.BrowseItem item, int cardW, int artH, boolean showNotch) {
        ch.item = item;
        ch.artTarget.hash = item.artHash;
        if (ch.cachedRev != themeRev || ch.cachedW != cardW) {
            ch.cachedRev = themeRev;
            ch.cachedW = cardW;
            ch.root.setBackground(BridgeThemePalette.touchCard(
                palette.cardBg, palette.btnPressedBg, palette.border, 1, BridgeThemePalette.RADIUS_SHARP));
            ch.artBox.setBackgroundColor(palette.btnBg);
            ViewGroup.LayoutParams abLp = ch.artBox.getLayoutParams();
            if (abLp != null) { abLp.width = cardW - 2; abLp.height = artH; ch.artBox.setLayoutParams(abLp); }
            ch.notch.setColor(palette.accent);
            ch.cap.setBackgroundColor(palette.cardCaptionBg);
            ch.title.setTextColor(palette.textPrimary);
            ch.sub.setTextColor(palette.textMuted);
        }
        boolean folder = item.browsable && !item.playable;
        ch.notch.setVisibility(showNotch ? View.VISIBLE : View.GONE);
        ch.title.setText(item.title.isEmpty() ? "(이름 없음)" : item.title);
        ch.sub.setText(item.subtitle.isEmpty() ? (folder ? "플레이리스트" : "") : item.subtitle);

        Bitmap bmp = lookupArtForScroll(item.artHash);
        if (bmp != null) {
            ch.img.setImageBitmap(bmp);
            ch.img.setVisibility(View.VISIBLE);
            ch.glyph.setVisibility(View.GONE);
        } else {
            ch.img.setImageDrawable(null);
            ch.img.setVisibility(View.GONE);
            ch.glyph.setGlyph(
                folder ? BridgeThemePalette.FallbackGlyphView.GLYPH_FOLDER : BridgeThemePalette.FallbackGlyphView.GLYPH_MUSIC,
                folder ? palette.accent : palette.textDim);
            ch.glyph.setVisibility(View.VISIBLE);
        }
    }


    private void onBrowseItemTapped(BridgeModels.BrowseItem item) {
        if (service == null || !service.isConnected()) {
            showToast("스마트폰 연결 후 이용해 주세요");
            return;
        }
        if (item.browsable && !item.playable) {
            navigateInto(item);
        } else if (item.playable) {
            service.playItem(selectedPkg, item.mediaId, -1L);
            showToast("재생 요청: " + item.title);
        } else if (item.browsable) {
            navigateInto(item);
        }
    }

    private boolean isItemPlaying(BridgeModels.BrowseItem item) {
        if (nowPlaying == null || !item.playable || item.title.isEmpty()) return false;
        if (!item.title.equals(nowPlaying.title)) return false;
        if (nowPlaying.artist.isEmpty() || item.subtitle.isEmpty()) return true;
        return item.subtitle.contains(nowPlaying.artist) || nowPlaying.artist.contains(item.subtitle);
    }

    private boolean isQueueEntryPlaying(BridgeModels.QueueEntry qe) {
        if (queueList != null && queueList.activeQueueId >= 0 && qe.queueId == queueList.activeQueueId) return true;
        if (nowPlaying == null || qe.title.isEmpty() || !qe.title.equals(nowPlaying.title)) return false;
        if (nowPlaying.artist.isEmpty() || qe.artist.isEmpty()) return true;
        return qe.artist.contains(nowPlaying.artist) || nowPlaying.artist.contains(qe.artist);
    }

    private final AbsListView.OnScrollListener flingArtDeferrer = new AbsListView.OnScrollListener() {
        @Override public void onScrollStateChanged(AbsListView view, int scrollState) {
            boolean was = listFlinging;
            listFlinging = (scrollState == AbsListView.OnScrollListener.SCROLL_STATE_FLING);
            if (was && !listFlinging) {
                visitArt(null, null);
            }
        }
        @Override public void onScroll(AbsListView view, int first, int visible, int total) { }
    };

    private final android.widget.AbsListView.RecyclerListener coverRecycler =
            new android.widget.AbsListView.RecyclerListener() {
        @Override public void onMovedToScrapHeap(View view) {
            if (view.getTag() instanceof RowHolder) {
                RowHolder h = (RowHolder) view.getTag();
                h.art.setImageDrawable(null);
                h.boundArtHash = null;
            } else if (view instanceof CardsRow) {
                ((CardsRow) view).recycleAll();
            }
        }
    };

    private ListView visibleRows() {
        if (currentTab == TAB_SEARCH) return searchList;
        return currentTab == TAB_LYRICS || currentTab == TAB_NOTIF || listContainer.getVisibility() != View.VISIBLE
            ? null : mainList;
    }

    private void refreshHighlights() {
        ListView list = visibleRows();
        if (list == null) return;
        for (int i = 0; i < list.getChildCount(); i++) {
            Object tag = list.getChildAt(i).getTag();
            if (!(tag instanceof RowHolder)) continue;
            RowHolder h = (RowHolder) tag;
            boolean active = h.item instanceof BridgeModels.BrowseItem
                    ? isItemPlaying((BridgeModels.BrowseItem) h.item)
                    : isQueueEntryPlaying((BridgeModels.QueueEntry) h.item);
            listAdapter.styleRow(h, active);
        }
    }

    // Null hash retries missing covers after resume. Null bitmap probes a received hash.
    private boolean visitArt(String hash, Bitmap bmp) {
        ListView list = visibleRows();
        if (list == null || list.getVisibility() != View.VISIBLE) return false;
        boolean found = false;
        for (int i = 0; i < list.getChildCount(); i++) {
            View child = list.getChildAt(i);
            if (child instanceof CardsRow) {
                FrameLayout strip = ((CardsRow) child).strip;
                for (int j = 0; j < strip.getChildCount(); j++) {
                    Object tag = strip.getChildAt(j).getTag();
                    ArtTarget t = tag instanceof CardHolder ? ((CardHolder) tag).artTarget : (ArtTarget) tag;
                    if (t != null) found |= updateCover(t.hash, t.img, t.fallback, hash, bmp);
                }
            } else if (child.getTag() instanceof RowHolder) {
                RowHolder h = (RowHolder) child.getTag();
                found |= updateCover(h.boundArtHash, h.art, h.glyph, hash, bmp);
            }
        }
        return found;
    }

    private boolean updateCover(String boundHash, ImageView img, View fallback, String hash, Bitmap bmp) {
        if (hash == null) {
            if (img.getVisibility() == View.VISIBLE) return false;
            bmp = lookupOrRequestArt(boundHash);
        } else if (!hash.equals(boundHash)) return false;
        if (bmp != null) {
            img.setImageBitmap(bmp);
            img.setVisibility(View.VISIBLE);
            fallback.setVisibility(View.GONE);
        }
        return true;
    }

    private long artRetryAt;

    /** A cover answer can get lost with the connection. ArtCache limits each cover to one request in 15 seconds. */
    private void retryMissingArt() {
        long now = SystemClock.elapsedRealtime();
        if (now < artRetryAt || listFlinging) return;
        artRetryAt = now + 2000L;
        if (nowPlaying != null && heroArtImg.getVisibility() != View.VISIBLE) bindHeroArt(nowPlaying.artHash);
        visitArt(null, null);
    }

    private void bindHeroArt(String hash) {
        Bitmap bmp = lookupOrRequestArt(hash);
        if (bmp != null) {
            heroArtImg.setImageBitmap(bmp);
            heroArtImg.setVisibility(View.VISIBLE);
            heroArtFallback.setVisibility(View.GONE);
        } else {
            heroArtImg.setImageDrawable(null);
            heroArtImg.setVisibility(View.GONE);
            heroArtFallback.setVisibility(View.VISIBLE);
        }
    }

    private Bitmap lookupArtForScroll(String hash) {
        if (hash == null || hash.isEmpty() || artPool == null) return null;
        if (listFlinging) return artPool.getCached(hash);
        return lookupOrRequestArt(hash);
    }

    private Bitmap lookupOrRequestArt(String hash) {
        if (hash == null || hash.isEmpty() || artPool == null) return null;
        if (!isActivelyVisible()) { dirty |= DIRTY_ART; return null; }
        Bitmap cached = artPool.getCached(hash);
        if (cached != null) return cached;
        if (service != null) {
            byte[] raw = service.getCachedArt(hash);
            if (raw != null && raw.length > 0) {
                artPool.decodeAsync(hash, raw, artDecodedCb);
            } else {
                service.requestArt(hash);
            }
        }
        return null;
    }

    private void applyDecodedArt(String artHash, Bitmap bmp) {
        if (nowPlaying != null && artHash.equals(nowPlaying.artHash)) {
            heroArtImg.setImageBitmap(bmp);
            heroArtImg.setVisibility(View.VISIBLE);
            heroArtFallback.setVisibility(View.GONE);
        }
        visitArt(artHash, bmp);
    }

    private void updateSeekProgress() {
        if (userSeeking) return;
        if (nowPlaying == null || nowPlaying.durMs <= 0L) {
            if (lastDrawnSeekProg != 0) { npSeek.setProgress(0); lastDrawnSeekProg = 0; }
            if (lastDrawnPosSec != 0L) { npPos.setText("0:00"); lastDrawnPosSec = 0L; }
            if (lastDrawnDurSec != 0L) { npDur.setText("0:00"); lastDrawnDurSec = 0L; }
            return;
        }
        long pos = currentPlaybackPosMs();
        long posSec = pos / 1000L;
        long durSec = nowPlaying.durMs / 1000L;
        int prog = (int) ((pos * 1000L) / nowPlaying.durMs);
        if (posSec != lastDrawnPosSec) {
            lastDrawnPosSec = posSec;
            npPos.setText(BridgeThemePalette.formatDuration(pos));
        }
        if (durSec != lastDrawnDurSec) {
            lastDrawnDurSec = durSec;
            npDur.setText(BridgeThemePalette.formatDuration(nowPlaying.durMs));
        }
        if (prog != lastDrawnSeekProg) {
            lastDrawnSeekProg = prog;
            npSeek.setProgress(prog);
        }
    }

    private void scheduleProgressTick() {
        ui.removeCallbacks(progressTick);
        if (!isActivelyVisible()) return;
        if (nowPlaying == null || !nowPlaying.playing) return;
        long raw = currentPlaybackPosMs();
        long delay = 1000L - raw % 1000L;
        if (!parsedLrc.isEmpty()) {
            long pos = raw + currentLyricsOffsetMs;
            int idx = LrcParser.activeIndex(parsedLrc, pos);
            if (idx + 1 < parsedLrc.size())
                delay = Math.min(delay, parsedLrc.get(idx + 1).timeMs - pos);
            if (idx >= 0 && hasWordTimings) {
                List<LrcParser.Word> words = parsedLrc.get(idx).words;
                for (int i = 0; i < words.size(); i++) {
                    LrcParser.Word word = words.get(i);
                    if (pos > word.endMs + BridgeKaraokeView.SETTLE_MS) continue;
                    delay = Math.min(delay, pos >= word.startMs ? 33L : word.startMs - pos);
                    break;
                }
            }
        }
        ui.postDelayed(progressTick, Math.max(16L, delay));
    }

    private void showToast(String msg) {
        if (msg == null || msg.isEmpty()) return;
        if (host != null) {
            host.onToast(msg);
            return;
        }
        if (toastBanner != null) {
            toastBanner.setText(msg);
            toastBanner.setVisibility(View.VISIBLE);
            ui.removeCallbacks(hideToast);
            ui.postDelayed(hideToast, 2400L);
        }
    }

    private BridgeModels.AppEntry findApp(String pkg) {
        for (int i = 0; i < apps.size(); i++) {
            if (apps.get(i).pkg.equals(pkg)) return apps.get(i);
        }
        return null;
    }

    private String selectedAppLabel() {
        BridgeModels.AppEntry a = findApp(selectedPkg);
        if (a != null) return a.label;
        return selectedPkg.isEmpty() ? "보관함" : BridgeModels.defaultAppLabel(selectedPkg);
    }

    private void saveRecentSearch(String q) {
        SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String cur = sp.getString(KEY_RECENT_SEARCH, "");
        List<String> list = new ArrayList<String>();
        list.add(q);
        for (String part : cur.split("\n")) {
            String t = part.trim();
            if (!t.isEmpty() && !t.equals(q) && list.size() < 5) list.add(t);
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) sb.append('\n');
            sb.append(list.get(i));
        }
        sp.edit().putString(KEY_RECENT_SEARCH, sb.toString()).apply();
    }

    private void renderRecentSearches() {
        if (recentSearchBox == null) return;
        recentSearchBox.removeAllViews();
        String cur = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_RECENT_SEARCH, "");
        boolean any = false;
        for (String part : cur.split("\n")) {
            final String t = part.trim();
            if (t.isEmpty()) continue;
            any = true;
            TextView row = makeText("⌕  " + t, compact8in ? 16 : 18, palette.textSecondary, false);
            row.setPadding(16, 10, 16, 10);
            row.setBackground(BridgeThemePalette.touchCard(
                palette.cardBg, palette.btnPressedBg, palette.border, 1, BridgeThemePalette.RADIUS_SHARP));
            row.setOnClickListener(new OnClickListener() {
                @Override public void onClick(View v) {
                    searchInput.setText(t);
                    submitSearch(t);
                }
            });
            recentSearchBox.addView(row, lpMatchWrap(0, 0, 0, 8));
        }
        if (!any) {
            recentSearchBox.addView(makeText("최근 검색 기록이 없습니다.", compact8in ? 15 : 17, palette.textDim, false));
        }
    }

    private TextView makeText(String s, int px, int color, boolean bold) {
        TextView tv = new TextView(ctx);
        tv.setText(s);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_PX, px);
        tv.setTextColor(color);
        tv.setTypeface(BridgeThemePalette.font(ctx, bold), Typeface.NORMAL);
        return tv;
    }

    private static LinearLayout.LayoutParams lpMatchWrap(int l, int t, int r, int b) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(l, t, r, b);
        return lp;
    }

    private static LinearLayout.LayoutParams lpMatchPx(int heightPx, int l, int t, int r, int b) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, heightPx);
        lp.setMargins(l, t, r, b);
        return lp;
    }

    // ── Adapters ──────────────────────────────────────────────────────────────

    private static final class RowHolder {
        Object item;
        String boundArtHash;
        boolean cachedBgActive;
        int cachedThemeRev = -1;
        LinearLayout root;
        FrameLayout artBox;
        ImageView art;
        BridgeThemePalette.FallbackGlyphView glyph;
        TextView title;
        TextView sub;
        TextView trailing;
        BridgeThemePalette.EqBarsView eq;
    }

    private final class CenterListAdapter extends BaseAdapter {
        private static final int TYPE_SECTION_HEADER = 0, TYPE_CARDS_ROW = 1, TYPE_TRACK_ROW = 2;
        // Stable snapshot while hidden callbacks update the source models.
        private final ArrayList<Object> rows = new ArrayList<>();

        void submit() {
            rows.clear();
            if (currentTab == TAB_QUEUE) {
                if (queueList != null) rows.addAll(queueList.items);
            } else if (browseSections.isEmpty()) {
                rows.addAll(browseItems);
            } else {
                for (BridgeModels.BrowseSection section : browseSections) {
                    if (section.items.isEmpty()) continue;
                    if (!section.title.isEmpty()) rows.add(section.title);
                    if (BridgeModels.LAYOUT_CARDS.equals(section.layout)) rows.add(section);
                    else rows.addAll(section.items);
                }
            }
            notifyDataSetChanged();
        }

        @Override public int getCount() { return rows.size(); }
        @Override public Object getItem(int position) { return rows.get(position); }
        @Override public int getViewTypeCount() { return 3; }
        @Override public int getItemViewType(int position) {
            Object item = getItem(position);
            if (item instanceof String) return TYPE_SECTION_HEADER;
            return item instanceof BridgeModels.BrowseSection ? TYPE_CARDS_ROW : TYPE_TRACK_ROW;
        }
        @Override public boolean areAllItemsEnabled() { return false; }
        @Override public boolean isEnabled(int position) { return getItemViewType(position) == TYPE_TRACK_ROW; }

        @Override public long getItemId(int position) { return position; }

        @Override public View getView(int position, View convertView, ViewGroup parent) {
            Object entry = getItem(position);
            int type = getItemViewType(position);
            if (type == TYPE_SECTION_HEADER) {
                TextView heading = convertView == null
                        ? makeText("", compact8in ? 18 : 20, palette.textMuted, true) : (TextView) convertView;
                heading.setText((String) entry);
                heading.setTextColor(palette.textMuted);
                heading.setSingleLine(true);
                heading.setEllipsize(TextUtils.TruncateAt.END);
                heading.setPadding(2, position == 0 ? 0 : 14, 2, 8);
                return heading;
            }
            if (type == TYPE_CARDS_ROW) {
                CardsRow cards = convertView == null ? new CardsRow() : (CardsRow) convertView;
                cards.bind((BridgeModels.BrowseSection) entry);
                return cards;
            }
            RowHolder h;
            if (convertView == null) {
                h = createRow();
                convertView = h.root;
                convertView.setTag(h);
            } else {
                h = (RowHolder) convertView.getTag();
            }

            h.item = entry;
            if (entry instanceof BridgeModels.BrowseItem) {
                BridgeModels.BrowseItem item = (BridgeModels.BrowseItem) entry;
                boolean folder = item.browsable && !item.playable;
                bindRow(h, item.title, item.subtitle, item.artHash, folder,
                    folder ? "›" : (item.durationMs > 0 ? BridgeThemePalette.formatDuration(item.durationMs) : ""),
                    isItemPlaying(item));
            } else {
                BridgeModels.QueueEntry qe = (BridgeModels.QueueEntry) entry;
                bindRow(h, qe.title, qe.artist, qe.artHash, false,
                    qe.durationMs > 0 ? BridgeThemePalette.formatDuration(qe.durationMs) : "",
                    isQueueEntryPlaying(qe));
            }
            return convertView;
        }

        private RowHolder createRow() {
            RowHolder h = new RowHolder();
            int rowH = compact8in ? 68 : 76;
            LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(compact8in ? 12 : 16, 0, compact8in ? 12 : 16, 0);
            row.setMinimumHeight(rowH);
            row.setLayoutParams(new AbsListView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, rowH));

            int thumb = compact8in ? 46 : 52;
            h.artBox = new FrameLayout(ctx);
            h.glyph = new BridgeThemePalette.FallbackGlyphView(
                ctx, BridgeThemePalette.FallbackGlyphView.GLYPH_MUSIC, palette.textDim);
            h.artBox.addView(h.glyph, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            h.art = new ImageView(ctx);
            h.art.setScaleType(ImageView.ScaleType.CENTER_CROP);
            h.art.setVisibility(View.GONE);
            h.artBox.addView(h.art, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(thumb, thumb);
            alp.rightMargin = 14;
            row.addView(h.artBox, alp);

            LinearLayout texts = new LinearLayout(ctx);
            texts.setOrientation(LinearLayout.VERTICAL);
            h.title = makeText("", compact8in ? 20 : 23, palette.textPrimary, true);
            h.title.setSingleLine(true);
            h.title.setEllipsize(TextUtils.TruncateAt.END);
            h.sub = makeText("", compact8in ? 15 : 18, palette.textMuted, false);
            h.sub.setSingleLine(true);
            h.sub.setEllipsize(TextUtils.TruncateAt.END);
            texts.addView(h.title);
            texts.addView(h.sub, lpMatchWrap(0, 2, 0, 0));
            row.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            h.trailing = makeText("", compact8in ? 16 : 18, palette.textDim, false);
            LinearLayout.LayoutParams trLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            trLp.leftMargin = 12;
            row.addView(h.trailing, trLp);

            h.eq = new BridgeThemePalette.EqBarsView(ctx, palette.accent);
            h.eq.setVisibility(View.GONE);
            LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(18, 17);
            elp.leftMargin = 12;
            row.addView(h.eq, elp);

            h.root = row;
            return h;
        }

        private void bindRow(RowHolder h, String title, String sub, String artHash,
                boolean folder, String trailing, boolean active) {
            h.boundArtHash = artHash;
            styleRow(h, active);
            h.title.setText(title.isEmpty() ? "(이름 없음)" : title);
            h.sub.setText(sub);
            h.sub.setVisibility(sub.isEmpty() ? View.GONE : View.VISIBLE);
            h.trailing.setText(trailing);

            Bitmap bmp = lookupArtForScroll(artHash);
            if (bmp != null) {
                h.art.setImageBitmap(bmp);
                h.art.setVisibility(View.VISIBLE);
                h.glyph.setVisibility(View.GONE);
            } else {
                h.art.setImageDrawable(null);
                h.art.setVisibility(View.GONE);
                h.glyph.setGlyph(
                    folder ? BridgeThemePalette.FallbackGlyphView.GLYPH_FOLDER : BridgeThemePalette.FallbackGlyphView.GLYPH_MUSIC,
                    folder ? palette.accent : palette.textDim);
                h.glyph.setVisibility(View.VISIBLE);
            }
        }

        private void styleRow(RowHolder h, boolean active) {
            if (h.cachedThemeRev == themeRev && h.cachedBgActive == active) return;
            if (h.cachedThemeRev != themeRev) {
                h.artBox.setBackground(BridgeThemePalette.roundRect(palette.btnBg, palette.border, 1, 3f));
                h.sub.setTextColor(palette.textMuted);
                h.trailing.setTextColor(palette.textDim);
                h.eq.setColor(palette.accent);
            }
            h.cachedThemeRev = themeRev;
            h.cachedBgActive = active;
            h.root.setBackground(BridgeThemePalette.touchRow(active ? palette.rowActiveBg : 0x00000000, palette.btnPressedBg));
            h.title.setTextColor(active ? palette.accentText : palette.textPrimary);
            h.title.setTypeface(BridgeThemePalette.font(ctx, active), Typeface.NORMAL);
            h.trailing.setVisibility(active ? View.GONE : View.VISIBLE);
            h.eq.setVisibility(active ? View.VISIBLE : View.GONE);
        }
    }

    private final class LyricsAdapter extends BaseAdapter {
        @Override public int getCount() { return parsedLrc.size(); }
        @Override public Object getItem(int position) { return parsedLrc.get(position); }
        @Override public long getItemId(int position) { return position; }

        @Override public View getView(int position, View convertView, ViewGroup parent) {
            BridgeKaraokeView kv;
            if (convertView instanceof BridgeKaraokeView) {
                kv = (BridgeKaraokeView) convertView;
            } else {
                kv = new BridgeKaraokeView(ctx);
            }
            boolean active = position == activeLrcIdx;
            int delta = activeLrcIdx >= 0 ? (position - activeLrcIdx) : position;
            long pos = currentPlaybackPosMs() + currentLyricsOffsetMs;
            int rgb = palette.sungText & 0x00FFFFFF;
            int baseColor;
            if (active) {
                baseColor = palette.unsungText;
            } else if (delta < 0) {
                baseColor = 0x48000000 | rgb;
            } else if (delta == 1) {
                baseColor = 0x88000000 | rgb;
            } else if (delta == 2) {
                baseColor = 0x62000000 | rgb;
            } else if (delta == 3) {
                baseColor = 0x44000000 | rgb;
            } else {
                baseColor = 0x30000000 | rgb;
            }
            kv.setMaxRows(active ? 0 : 2);
            kv.setPaddingPx(compact8in ? 20 : 30, active ? 15 : 11);
            kv.bindLine(parsedLrc.get(position), lineEndFor(position),
                active ? (compact8in ? 26f : 33f) : (compact8in ? 20f : 25f),
                baseColor, palette.sungText, pos, true, active);
            kv.setBackground(null);
            if (active) activeKaraokeView = kv;
            else if (activeKaraokeView == kv) activeKaraokeView = null;
            return kv;
        }
    }

    private final class SearchResultsAdapter extends BaseAdapter {
        @Override public int getCount() { return searchResults.size(); }
        @Override public Object getItem(int position) { return searchResults.get(position); }
        @Override public long getItemId(int position) { return position; }

        @Override public View getView(int position, View convertView, ViewGroup parent) {
            RowHolder h;
            if (convertView == null) {
                h = listAdapter.createRow();
                convertView = h.root;
                convertView.setTag(h);
            } else {
                h = (RowHolder) convertView.getTag();
            }
            BridgeModels.BrowseItem item = searchResults.get(position);
            h.item = item;
            boolean folder = item.browsable && !item.playable;
            String trail = folder ? "›" : (item.durationMs > 0 ? BridgeThemePalette.formatDuration(item.durationMs) : "");
            listAdapter.bindRow(h, item.title, item.subtitle, item.artHash, folder, trail, isItemPlaying(item));
            return convertView;
        }
    }

    private static final class NotifRowHolder {
        LinearLayout root;
        View bar;
        TextView header;
        TextView time;
        TextView body;
        int cachedRev = -1;
    }

    private final class NotifListAdapter extends BaseAdapter {
        private final ArrayList<BridgeModels.PhoneNotification> items = new ArrayList<BridgeModels.PhoneNotification>();
        private boolean privacy;
        private boolean hideApp;

        void submit(List<BridgeModels.PhoneNotification> list, boolean privacyMode, boolean hideAppName) {
            items.clear();
            if (list != null) items.addAll(list);
            privacy = privacyMode;
            hideApp = hideAppName;
            notifyDataSetChanged();
        }

        @Override public int getCount() { return items.size(); }
        @Override public BridgeModels.PhoneNotification getItem(int position) { return items.get(position); }
        @Override public long getItemId(int position) { return position; }

        @Override public View getView(int position, View convertView, ViewGroup parent) {
            NotifRowHolder h;
            if (convertView == null) {
                h = createNotifRow();
                convertView = h.root;
                convertView.setTag(h);
            } else {
                h = (NotifRowHolder) convertView.getTag();
            }
            if (h.cachedRev != themeRev) {
                h.cachedRev = themeRev;
                h.root.setBackground(BridgeThemePalette.touchRow(0x00000000, palette.btnPressedBg));
                h.header.setTextColor(palette.textPrimary);
                h.time.setTextColor(palette.textDim);
                h.body.setTextColor(palette.textSecondary);
            }
            BridgeModels.PhoneNotification pn = items.get(position);
            boolean masked = privacy || pn.privateMode;
            h.bar.setBackgroundColor(masked
                    ? (palette.dayTone ? 0xFFB8652E : 0xFFC77B48)
                    : BridgeNotifOverlay.tonedAppAccent(pn.accentColor, pn.pkg, palette.dayTone));

            String app = (masked && hideApp) ? "" : (!pn.appLabel.isEmpty() ? pn.appLabel : BridgeModels.defaultAppLabel(pn.pkg));
            if (masked) {
                h.header.setText(app.isEmpty() ? "비공개 알림" : app);
                h.body.setText("새 알림이 도착했습니다");
                h.body.setMaxLines(1);
            } else {
                String hdr;
                if (!app.isEmpty() && !pn.title.isEmpty() && !app.equals(pn.title)) hdr = app + "  ·  " + pn.title;
                else if (!pn.title.isEmpty()) hdr = pn.title;
                else if (!app.isEmpty()) hdr = app;
                else hdr = "알림";
                h.header.setText(hdr);
                h.body.setText(pn.text.isEmpty() ? "새 알림이 도착했습니다" : pn.text);
                h.body.setMaxLines(3);
            }
            h.time.setText(pn.timeMs > 0L ? notifTimeFmt.format(new Date(pn.timeMs)) : "");
            return convertView;
        }

        private NotifRowHolder createNotifRow() {
            NotifRowHolder h = new NotifRowHolder();
            LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(compact8in ? 14 : 18, compact8in ? 12 : 14, compact8in ? 14 : 18, compact8in ? 12 : 14);

            h.bar = new View(ctx);
            LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(4, compact8in ? 44 : 52);
            barLp.rightMargin = 14;
            row.addView(h.bar, barLp);

            LinearLayout col = new LinearLayout(ctx);
            col.setOrientation(LinearLayout.VERTICAL);

            LinearLayout top = new LinearLayout(ctx);
            top.setOrientation(LinearLayout.HORIZONTAL);
            top.setGravity(Gravity.CENTER_VERTICAL);

            h.header = makeText("", compact8in ? 19 : 22, palette.textPrimary, true);
            h.header.setSingleLine(true);
            h.header.setEllipsize(TextUtils.TruncateAt.END);
            top.addView(h.header, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            h.time = makeText("", compact8in ? 15 : 17, palette.textDim, false);
            LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tLp.leftMargin = 12;
            top.addView(h.time, tLp);
            col.addView(top, lpMatchWrap(0, 0, 0, 4));

            h.body = makeText("", compact8in ? 17 : 20, palette.textSecondary, false);
            h.body.setEllipsize(TextUtils.TruncateAt.END);
            h.body.setMaxLines(3);
            h.body.setLineSpacing(2f, 1.08f);
            col.addView(h.body, lpMatchWrap(0, 0, 0, 0));

            row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            h.root = row;
            return h;
        }
    }
}
