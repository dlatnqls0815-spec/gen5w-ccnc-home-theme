package io.github.k8home;

import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.ServiceConnection;
import android.os.Parcel;
import android.os.RemoteException;
import android.graphics.PixelFormat;
import android.graphics.Point;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Message;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;


/** Hosts the optional ccNC row for a map session opened from the theme. */
public final class NavBarService extends Service {
    static final String OPENED_MAP = "io.github.k8home.action.OPENED_MAP";
    static final String SEARCHING_MAP = "io.github.k8home.action.SEARCHING_MAP";
    private static final String TAG = "K8HomeNavBar";
    private static final String PAGE = "file:///android_asset/navbar.html";
    private static final String ROUTE_PAGE = "file:///android_asset/route_panel.html";
    private static final String SKIN_PAGE = "file:///android_asset/naviskin.html";
    // The stock navi hides the stock split button the same way (NativeCall.controlSplitScreenStatus).
    private static final String NAVI_SCREEN = "com.mnsoft.navi.NaviApp";
    private static final String SHEET_PAGE = "file:///android_asset/media_sheet.html";
    private static final boolean SPLIT_PANEL = true;
    /** 1.0.35: 분할 위젯 확장(custom-split)이 켜져 있으면 순정 분할 칸과 손잡이(PanelEdgeHandle)를 그쪽이 전담한다. */
    private static boolean ownSplitPanel() { return SPLIT_PANEL && !SplitExtension.hasPanel(); }
    private static final String SPLIT_PAGE = "file:///android_asset/split_panel.html";
    // 재생 상세 시트: 화면 위 62px(1920x720 기준)은 지도가 보이게 비운다(순정 ccNC 사진).
    private static final int SHEET_TOP = 62;
    // Navigation IInterfaceService call 5 = isMapView_State() (vtable order of com.mnsoft.navi.g, 2026-11-22).
    private static final String NAVI_DESCRIPTOR = "com.mnsoft.navi.IInterfaceService";
    private static final int NAVI_IS_MAP_VIEW = 5;
    // Split handle window at the right screen edge (1920×720). Hidden while the system split screen is open
    // (the stock panel closes itself); the navi's own junction close-up is not a split, the handle stays there.
    // shortcut: handle height is an estimate, re-measure on the car.
    private static final int HANDLE_WIDTH = 60, HANDLE_HEIGHT = 220, HANDLE_TOP = 230;
    private static final int REFERENCE_WIDTH = 1920;
    private static final int REFERENCE_HEIGHT = 720;
    // The live 1920×720 stock strip begins at y=627, including its upper edge.
    private static final int ROW_HEIGHT = 94;
    // 250ms 마다 메인 스레드에서 Binder IPC 3개를 돌리면 순정 내비 주행 중 버벅임이 생긴다 → 400ms + 버튼 재확인 간격 완화.
    private static final long POLL_MS = 400;
    private static final long FAST_POLL_MS = 35, FAST_POLL_WINDOW_MS = 1500;
    private static final long STANDBY_STOP_MS = 15000L;
    /** 1.0.241: 홈→지도 복귀 직후 순정 split_screen_status 가 0→1 로 올라오는 동안(400~800ms) isSSUserOn 을 신뢰한다. */
    private static final long SPLIT_ENTRY_GRACE_MS = 1800L;
    private static volatile Boolean cachedUserSplit;

    static void noteUserSplit(boolean on) {
        cachedUserSplit = on;
    }
    private static final long ENTRY_TIMEOUT_MS = 10000;
    // 2026-12-02(test103): 하단바 WebView 를 ApplicationContext + 정적 위임 브리지로 사전 예열·보관해
    // 내비 진입 시 WebView 콜드 부팅(350~600ms) 없이 즉시 띄운다.
    private static volatile NavBarService activeService;
    private static WebView parkedBarWeb;
    private static boolean parkedBarReady;
    private static final StaticBarBridge STATIC_BAR_BRIDGE = new StaticBarBridge();
    private static final WebViewClient BAR_WEB_CLIENT = new WebViewClient() {
        @Override public boolean shouldOverrideUrlLoading(WebView view, String url) {
            return true;
        }
        @Override public android.webkit.WebResourceResponse shouldInterceptRequest(WebView view, String url) {
            if (url != null && url.startsWith(CoverWork.COVER_URL)) {
                return CoverWork.serveCover(url);
            }
            if (url != null && url.startsWith(StockRadio.RADIO_LOGO_URL)) {
                NavBarService svc = activeService;
                StockRadio r = svc == null ? null : (svc.navRadio != null ? svc.navRadio : (svc.navRadio = new StockRadio(svc)));
                byte[] logo = r == null ? null : r.logoBytes(url);
                return logo == null ? null : new android.webkit.WebResourceResponse("image/png", null, new java.io.ByteArrayInputStream(logo));
            }
            return null;
        }
        @Override public void onPageFinished(WebView view, String url) {
            if (!PAGE.equals(url)) return;
            if (view == parkedBarWeb) {
                parkedBarReady = true;
                view.evaluateJavascript(langScript(ThemePrefs.language(view.getContext())), null);
                view.onPause();
                Log.i(TAG, "nav bar prewarm ready");
                return;
            }
            NavBarService svc = activeService;
            if (svc != null && svc.web == view && !svc.sessionEnded) {
                svc.pageReady = true;
                view.evaluateJavascript(langScript(ThemePrefs.language(svc)), null);
                if (svc.attached && svc.entryFadePending) svc.syncNavBarSideClimate(false);
                svc.pollNow();
            }
        }
    };

    private static String langScript(String lang) {
        return "window.K8I18N && window.K8I18N.setLang('" + ThemePrefs.normalizeLanguage(lang) + "')";
    }

    static void notifyClimateSwipeChanged(Context context) {
        if (context == null) return;
        final String js = "window.K8NavBarView && window.K8NavBarView.setClimateSwipe && window.K8NavBarView.setClimateSwipe("
            + ThemePrefs.climateSwipe(context) + ")";
        final NavBarService svc = activeService;
        if (svc != null) {
            svc.handler.post(new Runnable() {
                @Override public void run() {
                    if (svc.sessionEnded) return;
                    if (svc.web != null && svc.pageReady) svc.web.evaluateJavascript(js, null);
                }
            });
        }
        final WebView parked = parkedBarWeb;
        if (parked != null && parkedBarReady) {
            parked.post(new Runnable() {
                @Override public void run() {
                    if (parked == parkedBarWeb && parkedBarReady) parked.evaluateJavascript(js, null);
                }
            });
        }
    }

    static void notifyLanguageChanged(Context context) {
        if (context == null) return;
        final String js = langScript(ThemePrefs.language(context));
        final NavBarService svc = activeService;
        if (svc != null) {
            svc.handler.post(new Runnable() {
                @Override public void run() {
                    if (svc.sessionEnded) return;
                    if (svc.web != null && svc.pageReady) svc.web.evaluateJavascript(js, null);
                    if (svc.panel != null) svc.panel.evaluateJavascript(js, null);
                    if (svc.sheet != null && svc.sheetReady) svc.sheet.evaluateJavascript(js, null);
                    if (svc.splitPanel != null && svc.splitReady) svc.splitPanel.evaluateJavascript(js, null);
                    if (svc.splitParked != null && svc.splitParkedReady) svc.splitParked.evaluateJavascript(js, null);
                }
            });
        }
        final WebView parked = parkedBarWeb;
        if (parked != null && parkedBarReady) {
            parked.post(new Runnable() {
                @Override public void run() {
                    try { parked.evaluateJavascript(js, null); } catch (RuntimeException ignored) { }
                }
            });
        }
    }
    private long fastPollUntil;
    private int splitBtnPollSkip;

    private final Handler handler = new Handler();
    private WindowManager windows;
    private WebView web;
    private WebView panel;
    private WebView sheet;
    private WebView splitPanel;
    private io.github.k8home.bridge.ui.BridgeSplitHost externalSplit;
    private boolean splitReady, splitPanelFailed;
    private int viewFalseStreak, otherNaviStreak;   // 하단바 떼기 전 두 번 연속 확인
    // 상태는 작업 스레드에서 따로 샘플링한다: 새 샘플이 왔을 때만 연속 횟수를 센다(늦은 샘플 하나를 두 번 세면 한 번 흔들림에 떼짐, 검수 test97)
    private int stateSampleSeq, streakSampleSeq, mapViewRevision;
    // 분할 칸을 닫아도 웹뷰는 버리지 않고 보관했다가 다음에 바로 붙인다(열 때 순정 화면이 먼저 보이지 않게, 사용자 요청 2026-12-01).
    private WebView splitParked;
    private boolean splitParkedReady;
    /** 1.0.119: 보관 칸을 창에서 떼지 않고 투명·터치 통과로 붙여 둔 상태. 다시 열 때 웹뷰 첫 그리기(타일 재업로드 0.3~1초 UI 정지)를 피한다. */
    private boolean splitParkedMounted;
    private volatile long splitOpenRequestedAt;   // 우리 손잡이로 열기를 요청한 때: 순정이 켜졌다고 답하기 전 우리 칸을 닫지 않는다
    private long splitCloseRequestedAt;  // 우리 손잡이로 닫기를 요청한 때: 순정이 아직 true 를 주는 틈에 재부착(검은 깜빡임)을 막는다
    private boolean splitClosePending;   // 순정 분할 닫힘 애니메이션이 끝날 때까지 우리 칸으로 가려 두는 중
    private boolean wasCallActive;       // 직전 통화 상태(시작 시 즉시 분할 양보, 종료 시 순정 분할 닫힘 확인 뒤 복원)
    private long callEndedAt;            // 통화 종료 시각: 순정 통화 사이드 팝업이 내려가는 동안 낡은 cachedSplit 으로 우리 칸을 띄우지 않는다
    private static final long CALL_END_SPLIT_GRACE_MS = 600L;
    private final Runnable postCallResync = new Runnable() {
        @Override public void run() {
            if (sessionEnded) return;
            sampleStockState();
            pollNow();
        }
    };
    private boolean exitingToHome;       // 홈으로 복귀 중인 세 창은 터치를 통과시킨다.
    // SIDE_CLIMATE_RAIL protocol shared with PanelEdgeHandle. Times use boot uptime.
    private static final int OFF=0, PREPARE=1, ENTER=2, HOLD=3, LEAVE=4, SHOWN=5;
    private int navPhase;
    private long navStart, navDuration;
    private float navFrom;
    private boolean entryRunning, exitRunning;
    private boolean entryFadePending;
    private static final long ENTRY_FADE_MS = 110L;
    private int entryRevision;
    private boolean entryBarReady;
    private final Runnable entryFadeFailsafe = new Runnable() {
        @Override public void run() { startEntryFadeIn(); }
    };
    private android.database.ContentObserver splitStatusObserver;
    /** 1.0.201: 정상 전환은 홈이 그려진 직후 끝난다(HomeActivity.watchHomeDraw). 이 값은 홈이 못 뜰 때의 상한이다(실차 홈 onResume 최대 0.9초). */
    private static final long HOME_HANDOFF_MAX_MS = 1200L;
    /** 홈을 그리기 시작해 화면에 나타날 때까지 분할이 흐려지는 시간. 신호가 이보다 늦게 가면 분할은 바로 숨는다(공유 시계). */
    private static final long REENTRY_SETTLE_MS = 1000L;
    private static final long HOME_SPLIT_FADE_MS = 90L;
    private final Runnable homeHandoffTimeout = new Runnable() {
        @Override public void run() {
            if (exitingToHome && !sessionEnded) {
                Log.i(TAG, "home handoff timeout: warm standby");
                if (ThemePrefs.navBar(NavBarService.this) && !OverlayCoordinator.isSafetyBlocked()) {
                    enterWarmStandby();
                } else {
                    endSession();
                }
            }
        }
    };
    private final Runnable deferredSplitClose = new Runnable() {
        @Override public void run() {
            splitClosePending = false;
            closeSplitPanel("stock split closed");
        }
    };
    private Object splitListener;        // 순정 SplitScreenManager$SplitListener(켜짐/꺼짐 알림)
    private long splitPosition = -1, splitPositionAt;
    private StockLyrics lyrics;
    private volatile String albumKey = "";
    private int lyricsReqSec;
    private String sheetAlbum = "";
    private String sheetAlbumTrackKey = "";
    private String albumPeekKey = "";
    private boolean splitLyricsOpen, sheetLyricsOpen;
    /** 1.0.18: 분할 화면 3번째 페이지(하이브리드 에너지 흐름)용. 칸이 붙어 있는 동안만 순정 HEV 값을 듣는다. */
    private StockHybrid splitHybrid;
    /** 1.0.179 (이슈 #30 버그 1): 내비 하단바 EV 배터리 잔량(HEVManager DISPLAY_SOC 0x19) 공용 Core 공유 구독. */
    private StockHybrid navHybrid;
    private StockRadio navRadio;
    private int lastNavHybridEvSoc = -1;
    // 1.0.19: 지도 분할 화면 날씨 페이지(순정 날씨 + 공조 바깥 기온)
    private StockWeather splitWeather;
    private StockBody splitBody;
    private MyDriveSplitClient splitMyDrive;
    private String splitCurrentPage = "album";
    /** 1.0.223: 칸을 채우며 마지막 페이지로 되돌리는 동안만 값이 있다. 그 사이 다른 페이지(기본 앨범) 보고는 미뤄 둔다. */
    private String splitRestorePage, splitRestoreSeen;
    private int splitRestoreSeq;
    /** 1.0.223: 미디어 브리지가 칸을 덮고 있어 뒤쪽 웹뷰 갱신을 미루는 중. */
    private boolean splitWebHeld;
    /** 1.0.223: 다른 페이지로 넘어가 숨긴 채 잠시 남겨 둔 미디어 브리지. */
    private boolean externalSplitWarm;
    private boolean externalSplitExiting;
    private boolean externalSplitDragging;
    private static final long EXTERNAL_SPLIT_WARM_MS = 30000L;
    private final Runnable releaseExternalSplit = new Runnable() {
        @Override public void run() { if (externalSplitWarm) dropExternalSplit(); }
    };
    private ClimateController climateController;
    private boolean splitClimateSubscribed;
    private final ClimateController.Listener splitClimateListener = new ClimateController.Listener() {
        @Override public void onClimateState(ClimateState state) { pushSplitWeather(); }
    };
    private String lyricsJson = "";
    private boolean sheetReady;
    private StockPhone phone;
    private String panelPage = "";
    private MediaCoverController coverArt;
    private WebView skin;
    private boolean skinAttached, naviBound, stockButtonHidden;
    private volatile IBinder navi;
    private volatile ComponentName cachedForeground;
    private volatile boolean cachedSplit;
    private Boolean cachedMapView;
    private HandlerThread stockStateThread;
    private Handler stockStateHandler;
    private boolean stateSamplePending;
    private int sessionSeq;
    private volatile boolean splitRequestBusy;
    private int splitStateRevision;
    private final MediaWork actionWork = new MediaWork();
    private static final java.util.concurrent.ExecutorService helperActions =
        java.util.concurrent.Executors.newSingleThreadExecutor();
    private final ServiceConnection naviConnection = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName name, final IBinder binder) {
            stockStateHandler.post(new Runnable() {
                @Override public void run() {
                    try {
                        if (NAVI_DESCRIPTOR.equals(binder.getInterfaceDescriptor())) navi = binder;
                    } catch (RemoteException ignored) { }
                }
            });
        }

        @Override public void onServiceDisconnected(ComponentName name) {
            stockStateHandler.post(new Runnable() {
                @Override public void run() { navi = null; }
            });
        }
    };
    private String coverImage = "";
    private boolean coverSearching;
    private boolean attached;
    private volatile boolean pageReady;
    private volatile boolean sessionEnded;   // 좌표 찍기 단추·ExSL 상태 스레드도 읽음
    private long lastStreamRolloverReqAt;
    /**
     * Stock guidance-list button stand-in (the stock one is under this row). 1920×720 positions of the
     * turn-box corner: list closed → top-right corner of the simple guidance box, list open → left of the
     * list's top tab (same spots another Gen5W theme uses). Open/closed is our own guess: the stock state
     * is not readable from outside the navi app, so each tap flips it (the helper's "ok" is the only
     * evidence that a tap landed). The button draws itself on the pixel grid, so the 48 unit window keeps
     * the same look on every screen scale.
     */
    // 지도 상단 길안내 상세 펼치기/접기 버튼(GuideButton): 펼침·접힘과 상관없이 항상 우측 상단 구석(전체 1856, 분할 1216).
    // test107 은 축약 TBT 카드일 때 카드 좌측 상단(1310/764)으로 옮겼으나, 사용자 요청(2026-12-03)으로 구석에 고정.
    // 세로: 접힌 TBT 카드(윗줄 "← 700m")에선 윗줄 숫자를 가리지 않게 아랫줄(도로명 줄) 오른쪽 구석. 실차 캡처(2026-12-03)
    // test117 실차 캡처(2026-12-03 16:57): 아랫줄 칸은 위 칸 경계선(y 92~93) 아래 y 94~145, 오른쪽 끝선 x=1916.
    // 50px 버튼(86~135)은 경계선에 걸쳐 칸 밖으로 나옴 → 접힘일 땐 40px 로 줄여 칸 정중앙(y 100~139),
    // 위·아래·오른쪽 여백 모두 6(x 1870~1909). 분할은 같은 오른쪽 기준으로 +14(1230).
    // 펼친 목록(요약|휴게소|전체)에선 예전처럼 50px 맨 위 구석(y 14).
    private static final int GUIDE_SIZE = 50, GUIDE_Y = 14;
    private static final int GUIDE_FULL_X = 1856, GUIDE_SPLIT_X = 1216;
    private static final int GUIDE_COLLAPSED_SIZE = 40, GUIDE_COLLAPSED_Y = 100;
    private static final int GUIDE_COLLAPSED_FULL_X = 1870, GUIDE_COLLAPSED_SPLIT_X = 1230;
    private GuideButton guide;
    private WindowManager.LayoutParams rowParams, guideParams;
    private boolean rowHigh;
    private boolean splitPickHidden;   // 분할 중 좌표 찍기: 순정 단추가 보이게 하단바를 내려 둔 상태
    private long splitPickSince;   // 하단바 창이 지금 순정 분할 창 위 층(TYPE_SYSTEM_ERROR)인지
    private boolean guideExpanded;
    private volatile boolean guideBusy;
    private long guideQuietUntil;
    /**
     * 1.0.12: 하단바 경로 단추(안내 시작·경유지 추가·경로 탐색 옵션)를 누른 뒤 순정이 다음 화면으로 넘어가기 전까지
     * 도우미가 잠깐(실차 0.3~0.8초) 아직 경로 선택이라고 답한다. 그 답으로 경로 단추를 다시 띄웠다가 지도 판정에 또 내려
     * "안내 시작 누르면 하단바 깜박임"(1.0.10 실차 보고 2026-12-11)이 났다 → 이 시각까지는 경로 선택 답을 무시한다.
     * 경로 선택이 아닌 실제 상태가 오면 바로 푼다(옵션 창을 닫고 경로 선택으로 돌아오면 다시 단추).
     */
    private long routeTapQuietUntil;
    static final long ROUTE_TAP_QUIET_MS = 2500;
    private boolean searchSuspended, sawOtherScreen, enteredNavi;
    /** 내비를 벗어난 때(0 = 내비 안). 잠깐 덮는 창에 세션을 끝내지 않게. */
    private long awaySince;
    private static final long AWAY_END_MS = 1200;
    /** 이 세션에서 도우미가 한 번이라도 실제 내비 상태를 답했나: 그 뒤 일시적 늦음·빈 답은 18초 숨김으로 넘기지 않는다. */
    private long lastLiveNaviStateAt;   // 도우미가 실제 상태(map·pick·sub)를 마지막으로 답한 때: 멈추면 예전 방식으로 돌아간다
    private boolean leftForOtherNaviActivity;   // 내비 안 다른 화면에 갔다가 지도로 돌아오는지
    /** CornerService 가 하단바를 다시 켜지 않을 때까지(일부러 끈 직후·붙이기 실패 반복). elapsedRealtime. */
    static volatile long suppressRestartUntil;
    /** 1.0.201: 홈으로 돌아가는 중에만 거는 억제. 홈을 다시 떠나면(물리 MAP 버튼 등) 바로 풀어 하단바가 늦지 않게 한다. */
    static volatile long homeSuppressUntil;
    private static int attachFailStreak;
    private int naviScreen = -1;
    private long searchSince;
    private static final long SEARCH_GIVE_UP_MS = 120000;
    /** 좌표 찍기 단추를 하단바에 띄운 동안(0 = 아님). */
    private long pickUntil, pickScanAt;
    private volatile boolean pickBusy;
    private boolean pickScanInFlight, pickRescanPending;
    private int pickScanSeq;
    static final long PICK_SHOW_MS = 14000;
    // 경로 선택 화면(추천/빠른 경로): 하단바 가운데를 순정 하단 3버튼(안내 시작·경유지 추가·경로 탐색 옵션)으로 바꾼다.
    // navbar.html 의 bb-pick 단추 5~7번. 상태 조회(0.35초)마다 늘리고, 화면이 끝나면 "map"/"sub" 에서 지운다.
    static final String ROUTE_MASK = "0000111";
    static final long ROUTE_SHOW_MS = 3000;
    private int pickToken;   // 떼었다 붙일 때마다 올림: 늦게 온 화면 확인 결과를 버린다
    /** 도우미가 순정 단추 글자를 못 읽는 차면(GL) 이번 세션은 화면 구조를 다시 읽지 않고 예전처럼 하단바를 잠깐 내린다. */
    private boolean pickUnsupported;
    private static final long NAVI_STATE_POLL_MS = 350;
    /** 1.0.81: 내비 하위 화면(목적지 설정 등)에서 서비스가 막 시작됐을 때 첫 ExSL 응답을 잠깐 기다려 오노출을 막는다. */
    private static final long INITIAL_STATE_WAIT_MS = 120;
    private static final int MSG_NAVI_POLL = 1;
    private static final int MSG_NAVI_CHECK = 2;
    private HandlerThread naviStateThread;
    private volatile Handler naviStateHandler;
    private boolean exslSubScreen;
    private int exslSubStreak;
    private String lastNaviState = "";
    // 1.0.51: 검색에서 고른 장소 지도(순정 Search_Places_Result) — 하위 화면이지만 하단바를 떼지 않고 4단추를 띄운다.
    private boolean poiScreen;
    static final String POI_PARKING_SLOT = "0000";   // 마스크 4~7번(경로 3단추 + 자리 맞춤) 뒤 8번째가 "주차장"
    private volatile boolean naviStateUnsupported;
    private String currentPickMask = "";
    private boolean lastRouteActive;
    private boolean cancelPending, needWideBtCover, needWideStreamCover;
    private StockMedia media = StockMedia.EMPTY;
    private long entryDeadline, resumeAfter, sessionStartedAt;
    private StockRoute route;
    static final String NAVI_SCREEN_CHANGED = "com.mnsoft.navi.action.Navi_Screen_Changed";
    private StockTransport transport;

    static boolean isNaviSubScreen(int screen) {
        return screen == 2 || screen == 4 || screen == 5 || screen == 6;
    }

    private final StockRoute.Listener routeListener = new StockRoute.Listener() {
        @Override public void routeChanged(boolean guidanceStarted) {
            if (sessionEnded) return;
            if (guidanceStarted && navigationInFront()) {
                // test159: 집/사무실 바로가기(ACTION_ROUTE_SEARCH) 등 직행 길안내 시작 시 searchSuspended=false 여도
                // 탐색 도중 남은 하위 화면 판정을 지우고 즉시 지도 상태를 재확인해 하단바를 붙인다.
                viewFalseStreak = 0;
                cachedMapView = null;
                mapViewRevision++;
                if (isNaviSubScreen(naviScreen)) naviScreen = -1;
                exslSubScreen = false;
                exslSubStreak = 0;
                resumeOverlay();
                triggerNaviStateCheck(150);
                pollIn(260);   // 길안내 시작: 다음 폴링(최대 0.4초)을 기다리지 않는다
            }
            StockRoute.Snapshot data = route.snapshot();
            if (guidanceStarted || (!lastRouteActive && data.active)) {
                if (pickUntil != 0 || !currentPickMask.isEmpty()) showPick("");
            }
            lastRouteActive = data.active;
            if (data.known && !data.active && cancelPending) {
                cancelPending = false;
                handler.removeCallbacks(cancelFallback);
            }
            pushRoute();
        }
    };

    /** 바인더로 "실제 곡 변경"이라 확인된 USB 방송(다시 받을 때 후보 검사를 건너뛴다). 메인 스레드에서만. */
    private Intent usbTuneConfirmed;
    private long usbTuneSeq;

    private void checkUsbTuneBrowse(final Context context, final Intent intent, final String name) {
        queryUsbTune(context, intent, name, ++usbTuneSeq, 0);
    }

    /** 홈(HomeActivity.queryUsbTune)과 같다: 탐색이면 1.2초 뒤 한 번 더 묻고, 그 곡이 실제로 재생 중이면 곡 변경으로 받는다. */
    private void queryUsbTune(final Context context, final Intent intent, final String name, final long seq, final int attempt) {
        Handler worker = stockStateHandler;
        if (worker == null) {
            if (attempt == 0) { usbTuneConfirmed = intent; receiver.onReceive(context, intent); }
            return;
        }
        worker.postDelayed(new Runnable() {
            @Override public void run() {
                UsbCoverArt.PlayInfo info = UsbCoverArt.queryCurrentPlayInfo(NavBarService.this);
                final boolean known = info != null && !info.fullPath.isEmpty();
                final boolean same = known && HomeActivity.sameUsbName(info.fullPath, info.title, name);
                handler.post(new Runnable() {
                    @Override public void run() {
                        if (sessionEnded || seq != usbTuneSeq || !"usb".equals(media.source)) return;
                        if (attempt > 0) {
                            if (!same) return;
                        } else if (known && !same) {   // 탐색: 지금 곡 표시 그대로
                            queryUsbTune(context, intent, name, seq, 1);
                            return;
                        }
                        usbTuneConfirmed = intent;
                        receiver.onReceive(context, intent);
                    }
                });
            }
        }, attempt == 0 ? 0 : 1200);
    }

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (intent == null) return;
            String action = intent.getAction();
            if (Intent.ACTION_SCREEN_OFF.equals(action) || StockNavigation.REARVIEW_ON.equals(action)) {
                if (!sessionEnded || standbyMode || standbyMounted) {
                    OverlayCoordinator.onSafetyCutoff(Intent.ACTION_SCREEN_OFF.equals(action) ? "screen off" : "rear camera");
                }
                return;
            }
            if (sessionEnded) return;
            if (PopupGuardService.ACTION_CALL_STATE_UPDATED.equals(action)) {
                handler.removeCallbacks(callBannerSyncPost);
                handleCallStateTransition(PopupGuardService.isCallActive(NavBarService.this));
                syncCallBanner();
                pollNow();
                return;
            }
            if (VOICE_STOCK_SCENE.equals(action)) {
                onVoiceStockScene("broadcast");
                return;
            }
            if (isVoiceStartAction(action)) {
                voiceStockScene = false;
                handleVoiceEvent(true, extractVoiceScene(intent), extractVoiceText(intent), true);
                return;
            }
            if (isVoiceEndAction(action)) {
                voiceStockScene = false;
                handleVoiceEvent(false, "", "", false);
                pollNow();   // 1.0.142: 숨겨 둔 하단바·공조바를 바로 되돌린다
                return;
            }
            if ("com.hkmc.phone.widgetupdate".equals(action)
                    || "com.hkmc.carplay.call.widgetupdate".equals(action)
                    || "com.hkmc.bluelink.call.widgetupdate".equals(action)
                    || PopupGuardService.BT_CALL_STATE_CHANGED.equals(action)
                    || PopupGuardService.BT_MOBIS_CALL_STATUS.equals(action)) {
                handler.removeCallbacks(callBannerSyncPost);
                handler.postDelayed(callBannerSyncPost, 40L);
                return;
            }
            if (PopupGuardService.BT_POSITION.equals(action)) {
                Object pos = intent.getExtras() == null ? null : intent.getExtras().get("POSITION");
                if ("bt".equals(media.source) && pos instanceof Number) {
                    long ms = ((Number) pos).longValue();
                    splitPosition = ms;
                    splitPositionAt = SystemClock.elapsedRealtime();
                    if (ms >= 0) {
                        if (splitReady && !splitWebHeld) evalSplit("position(" + ms + ")");
                        if (sheet != null && sheetReady) {
                            sheet.evaluateJavascript("window.K8Sheet && window.K8Sheet.position && window.K8Sheet.position(" + ms + ")", null);
                        }
                    }
                }
                return;
            }
            if (NAVI_SCREEN_CHANGED.equals(action)) {   // 순정 내비 화면 바뀜: 1=지도, 2/4/5/6=검색·설정·메뉴·EV 등 하위 화면, 0=전환/숨김
                StringBuilder v = new StringBuilder();
                android.os.Bundle x = intent.getExtras();
                if (x != null) for (String k : x.keySet()) v.append(k).append('=').append(x.get(k)).append(' ');
                int screen = intent.getIntExtra("screen", -1);
                if (screen >= 0) naviScreen = screen;
                Log.i(TAG, "navi screen " + v);
                if (isNaviSubScreen(screen)) {
                    if (searchSuspended) sawOtherScreen = true;
                    poiScreen = false;
                    if (attached) {
                        Log.i(TAG, "subscreen (screen=" + screen + "): detach bar");
                        detach("navi subscreen broadcast");
                    }
                    triggerNaviStateCheck(120);
                } else if (screen == 1) {
                    // 순정이 지도라고 알림: 하위 화면 때의 "지도 아님" 샘플·연속 횟수를 버린다(새 샘플 전까지 하단바가 안 붙던 것, 검수 test97)
                    viewFalseStreak = 0;
                    cachedMapView = null;
                    mapViewRevision++;
                    // 1.0.81: 목적지 설정(Search_Places 등) 도중 순정이 잠깐 screen=1 을 쏴도 도우미 ExSL 이 아직 하위 화면이면
                    // 성급히 하단바를 붙이지 않고 즉시 재조회해 실제 지도 복귀일 때만 붙인다(실차 car-test112-barhide-live.txt:780049).
                    boolean exslStillSub = naviMonitorTrusted()
                        && ("sub".equals(lastNaviState) || lastNaviState.startsWith("sub "));
                    if (!exslStillSub) {
                        exslSubScreen = false;
                        exslSubStreak = 0;
                        if (searchSuspended && sawOtherScreen) resumeOverlay();
                    }
                    triggerNaviStateCheck(0);
                    triggerNaviStateCheck(180);
                    triggerNaviStateCheck(450);
                    pollNow();
                }
                return;
            }
            // 1.0.11: USB 다이얼 탐색(시간 흐림 + 다른 곡 이름)은 재생 곡이 그대로다 — 홈(HomeActivity)과 같이 순정에 물어
            // 탐색이면 하단바·분할 칸 곡 표시를 바꾸지 않는다(전엔 다이얼을 돌리면 탐색 중인 곡 이름으로 바뀌었다).
            if (intent != usbTuneConfirmed) {
                String tuneName = StockMedia.usbTuneCandidate(action, intent.getExtras(), media);
                if (tuneName != null) { checkUsbTuneBrowse(context, intent, tuneName); return; }
            }
            if (intent != usbTuneConfirmed && StockMedia.USB.equals(action) && intent.hasExtra("filename")) usbTuneSeq++;
            usbTuneConfirmed = null;
            StockMedia prev = media;
            StockMedia next = media.update(action, intent.getExtras());
            if (next == media) return;
            if (!media.source.equals(next.source)) transport.close();
            boolean sameTrack = media.source.equals(next.source) && media.title.equals(next.title)
                && (media.artist.equals(next.artist) || media.artist.isEmpty());
            splitPosition = !sameTrack || (intent.hasExtra("audio_current_time") && next.position >= 0)
                ? next.position : currentSplitPosition();
            splitPositionAt = SystemClock.elapsedRealtime();
            // 곡이 바뀔 때 순정 곡 팝업 닫기는 항상 떠 있는 PopupGuardService 가 맡는다.
            media = next;
            if (StockMedia.needsWidgetRefresh(media.source) && prev.source.equals(media.source) && prev.title.equals(media.title)) {
                boolean posReset = (prev.position >= 5000L && media.position >= 0L
                    && media.position + 4000L < prev.position)
                    || (prev.position >= 2000L && media.position >= 0L && media.position <= 1500L);
                boolean durChanged = prev.duration > 0L && media.duration > 0L
                    && Math.abs(media.duration - prev.duration) >= 2000L;
                long nowMono = SystemClock.elapsedRealtime();
                if ((posReset || durChanged) && nowMono - lastStreamRolloverReqAt >= 1800L) {
                    lastStreamRolloverReqAt = nowMono;
                    handler.removeCallbacks(refreshMedia);
                    handler.postDelayed(refreshMedia, 250);
                    handler.postDelayed(refreshMediaSecond, 1300);
                }
            } else if (!media.title.isEmpty() && !media.placeholderTitle
                    && (!media.title.equals(prev.title)
                        || (!media.artist.isEmpty() && !media.artist.equals(prev.artist)))) {
                handler.removeCallbacks(refreshMediaSecond);
            }
            UsbMusicClient.get(NavBarService.this).setClientActive("navbar",
                attached || sheet != null || splitPanel != null, "usb".equals(media.source));
            if ("usb".equals(media.source) && !media.title.isEmpty() && !media.placeholderTitle) {
                UsbMusicClient.get(NavBarService.this).updateCurrentTrack(
                    media.title, media.rawFilename, media.usbAudioId, media.usbFullPath);
            }
            // 하단바가 뜬 직후 첫 실제 곡 동기화 1회만 10분 안 표지 파일까지 찾는다(BT·스트리밍 각각 독립 유지, 5초 만료 없음).
            long notBefore = 0;
            if (!media.title.isEmpty() && !media.placeholderTitle) {
                if ("bt".equals(media.source) && needWideBtCover) {
                    needWideBtCover = false;
                    notBefore = System.currentTimeMillis() - 600000;
                } else if (StockMedia.isStreaming(media.source) && needWideStreamCover) {
                    needWideStreamCover = false;
                    notBefore = System.currentTimeMillis() - 600000;
                }
            }
            coverArt.update(media, notBefore);
            pushMedia();
        }
    };

    private int tracedState = -1;
    private String tracedForeground = "";

    /** 1.0.151: 지도 위 상태가 바뀔 때만 과정 기록 한 줄(0.4초마다 불리지만 그대로면 정수·글자 비교뿐). */
    private void traceState() {
        String fg = cachedForeground == null ? "" : cachedForeground.getPackageName();
        int s = (attached ? 1 : 0) | (cachedSplit ? 2 : 0) | (splitPanel != null ? 4 : 0) | (climateRail != null ? 8 : 0)
            | (chromeHiddenForVoice ? 16 : 0) | (searchSuspended ? 32 : 0) | (voiceActive ? 64 : 0);
        if (s == tracedState && fg.equals(tracedForeground)) return;
        tracedState = s;
        tracedForeground = fg;
        Trace.put("지도 위", "앞=" + fg + " 하단바=" + attached + " 순정분할=" + cachedSplit + " 분할칸=" + (splitPanel != null)
            + " 공조바=" + (climateRail != null) + " 음성숨김=" + chromeHiddenForVoice + " 검색=" + searchSuspended + " 음성=" + voiceActive);
    }

    private final Runnable poll = new Runnable() {
        @Override public void run() {
            if (sessionEnded || exitingToHome) return;
            traceState();
            sampleStockState();
            if (!naviBound && mapInFront()) ensureMapViewConnection();
            long now = SystemClock.elapsedRealtime();
            if (!ThemePrefs.navBar(NavBarService.this) || !screenOnRecent()) {
                endSession();
                return;
            }
            if (navigationInFront()) {
                enteredNavi = true;
                awaySince = 0;
            }
            boolean mapNow = mapInFront();
            if (mapNow) {
                voiceStockScene = false;
                if (voiceHold.backToMap(SystemClock.elapsedRealtime())) Log.i(TAG, "voice over: map in front");
                if (chromeHiddenForVoice && attached) setChromeHidden(false, "map back");
            }
            boolean freshSample = stateSampleSeq != streakSampleSeq;
            streakSampleSeq = stateSampleSeq;
            if (freshSample) otherNaviStreak = !mapNow && navigationInFront() ? otherNaviStreak + 1 : 0;
            if ((mapNow || (otherNaviStreak == 1 && attached)) && pageReady) {   // 앞 화면 판정 한 번 흔들림은 지도로 본다
                if (leftForOtherNaviActivity) {
                    // 내비 안 다른 화면에서 지도로 돌아옴: 그 화면에서 남은 하위 화면 판정을 비우고 다시 확인한다(검수 2026-12-01)
                    leftForOtherNaviActivity = false;
                    naviScreen = -1;
                    exslSubScreen = false;
                    exslSubStreak = 0;
                    triggerNaviStateCheck(0);
                }
                // 순정 내비 하위 화면(검색·위치 저장 편집·주변 검색·메뉴·설정 등)은 같은 NaviApp 안이라 screen/ExSL/isMapView_State 로 구분한다.
                // 실차 확인(2026-11-30): 주변 검색·검색 화면(screen=2)에서도 isMapView_State()가 true 를 줄 수 있어 screen·ExSL 을 우선 본다.
                Boolean view = cachedMapView;
                // 순정 지도 상태 조회 하나만 "지도 아님"이면 두 번 연속일 때만 하위 화면으로 본다(한 번 흔들림에 하단바가 사라지지 않게,
                // 사용자 요청 2026-12-01). 방송(screen)·도우미 ExSL 판정은 믿을 수 있어 바로 쓴다.
                if (freshSample) viewFalseStreak = Boolean.FALSE.equals(view) ? viewFalseStreak + 1 : 0;
                // 1.0.81: 순정 isMapView_State() 는 지도 좌표/POI 찍기·경로 선택에서도 false 를 줄 수 있다(실차 로그 확인).
                // 도우미 ExSL 감시가 살아 있고 지도 계열(map/pick/poi/route-sel)을 확인한 동안은 viewFalse 로 하단바를 떼지 않는다.
                boolean viewFalseSub = !exslMapConfirmed() && viewFalseStreak >= 2;
                boolean onSubScreen = !poiShown() && (isNaviSubScreen(naviScreen) || viewFalseSub || exslSubScreen);
                boolean onMapNow = !onSubScreen && (naviScreen == 1 || exslMapConfirmed() || (naviScreen != 0 && Boolean.TRUE.equals(view)));
                boolean waitingInitialState = !attached && !standbyMounted && !searchSuspended && naviScreen < 0
                    && !naviStateUnsupported && lastLiveNaviStateAt == 0
                    && now - sessionStartedAt < INITIAL_STATE_WAIT_MS;
                if (searchSuspended) {
                    if (onSubScreen) sawOtherScreen = true;
                    else if (onMapNow && sawOtherScreen) resumeOverlay();
                    else if (onMapNow && now - searchSince > SEARCH_GIVE_UP_MS) {
                        Log.i(TAG, "search give-up: map state " + view + " screen=" + naviScreen + ", bar back");
                        resumeOverlay();
                    }
                }
                boolean closingSplit = now - splitCloseRequestedAt < SPLIT_CLOSE_GRACE_MS;
                boolean split = !closingSplit && splitScreenOn();
                // 우리 손잡이·순정 알림으로 막 열기 시작한 동안(순정이 아직 꺼짐이라 답함)도 분할로 본다.
                boolean splitSoon = !closingSplit && (split || now - splitOpenRequestedAt < SPLIT_OPEN_GRACE_MS);
                if (splitPickHidden && (!split || now - splitPickSince > 20000)) splitPickHidden = false;   // 분할 닫힘·안전 시간
                if (onSubScreen && attached) {
                    Log.i(TAG, "subscreen (mapView=" + view + " screen=" + naviScreen + " exsl=" + exslSubScreen + "): detach bar");
                    detach("navi subscreen poll");
                } else if (!onSubScreen && !searchSuspended && !splitPickHidden && !waitingInitialState && now >= resumeAfter && !attached) {
                    if (!attach()) {
                        // 붙이기가 계속 실패하면 감시 서비스가 0.8초마다 다시 띄우지 않게 3·6·12…최대 30초 쉰다(검수 2026-12-01)
                        attachFailStreak = Math.min(attachFailStreak + 1, 6);
                        suppressRestartUntil = now + Math.min(30000L, 1500L << attachFailStreak);
                        endSession();
                        return;
                    }
                    attachFailStreak = 0;
                    handler.postDelayed(new Runnable() { @Override public void run() {   // 위쪽을 당기면 바로 내려오게
                        if (attached && !sessionEnded) QuickSheetService.warm(NavBarService.this);
                    } }, 4000L);
                    // attach()가 순정 설정을 다시 읽었다. 같은 프레임의 분할도 갱신된 값으로 판단한다.
                    split = !closingSplit && splitScreenOn();
                    splitSoon = !closingSplit && (split || now - splitOpenRequestedAt < SPLIT_OPEN_GRACE_MS);
                    if (!splitSoon) prewarmSplitPanel();   // 분할 칸을 미리 불러 둔다(열 때 바로 보이게)
                }
                boolean callActiveNow = PopupGuardService.isCallActiveRecent(NavBarService.this, RECENT_STATE_MS);
                handleCallStateTransition(callActiveNow);
                boolean callYield = ownSplitPanel() && callActiveNow;
                boolean callEndGrace = !callActiveNow && callEndedAt > 0 && now - callEndedAt < CALL_END_SPLIT_GRACE_MS;
                // 통화 중엔 오른쪽 손잡이·순정 버튼 숨김·상단 퀵컨트롤 띠도 양보해 순정 통화 팝업·통화 배너와 충돌하지 않게 한다(1.0.82).
                // 1.0.168: 초기 상태 대기·시트/패널 표시 중엔 우리 손잡이 창만 내리고 순정 버튼 숨김(addBtnOffScreen)은 유지해 깜빡임 차단.
                boolean wantSkinView = !searchSuspended && !onSubScreen && !waitingInitialState && !callYield
                    && sheet == null && panel == null && !chromeHiddenForVoice && !exitingToHome;
                boolean hideStockHandleNow = !searchSuspended && !onSubScreen && !splitSoon && !callYield;
                syncSkin(wantSkinView, hideStockHandleNow);
                // During a settings APK replacement the built-in pages may already cover
                // the HMG panel. Yield without toggling the stock split switch.
                if (SplitExtension.hasPanel() && !emuSplitPinned) {
                    if (splitPanel != null) closeSplitPanel("widget extension ready");
                    if (splitParked != null || prewarmPending) dropParkedSplit();
                } else if (callYield) {
                    if (splitPanel != null) closeSplitPanel("call active");
                } else if (!split && now - splitOpenRequestedAt < SPLIT_OPEN_GRACE_MS) {
                    // 우리 손잡이로 열기 요청 직후: 순정이 아직 켜졌다고 답하지 않았다. 먼저 붙인 우리 칸을 그대로 둔다.
                } else if (splitClosePending) {
                    // 우리 손잡이로 닫기 요청 중: 순정 분할이 완전히 내려간 뒤(deferredSplitClose) 우리 칸을 떼어 순정 비침을 막는다.
                } else if (!split && !emuSplitPinned) {
                    closeSplitPanel("stock split closed");
                    splitPanelFailed = false;
                    if (splitParked == null && attached && pageReady) prewarmSplitPanel();
                } else if (ownSplitPanel() && attached && !onSubScreen && !searchSuspended && !callEndGrace
                        && splitPanel == null && !splitPanelFailed && panel == null && sheet == null) {
                    openSplitPanel();
                }
                syncClimateRail();
                syncNavBarSideClimate(true);
                syncCallBanner();
                syncVoiceOverlay();
                updatePopupEdge();
                if (popupOwnsEdge) queueStockButtons();   // 순정이 분할 상태를 바꾸며 버튼을 다시 켜도 다시 숨긴다
                if (split && splitPanel != null && attached && !callYield) syncSplitButton(true);   // 우리 칸 손잡이로 닫으니 순정 ▶ 숨김
            } else if (searchSuspended && navigationInFront() && !mapInFront()) {
                sawOtherScreen = true;   // 순정 검색 화면 등
            } else if (navigationInFront()) {
                // 2026-12-01: 내비 안의 다른 화면(팝업·하위 Activity)은 하단바만 떼고 세션은 둔다. 전엔 세션을 끝내 지도로
                // 돌아와도 감시 서비스 재시작(최대 3초)·웹뷰 재로딩을 기다려 하단바가 늦게 나왔다.
                detach("other navi activity");
                leftForOtherNaviActivity = true;
            } else {
                // 1.0.201 / 1.0.241: ⌂ 직후 또는 홈에서 지도 복귀 직후(standbyMounted 포함) 앞 화면이 아직 null 이거나
                // 떠나는 중인 홈일 때 "내비를 떠났다"고 떼면 웜 스탠바이 창이 파괴되고 콜드 부착으로 떨어진다.
                if ((attached || standbyMounted) && now - searchSince < REENTRY_SETTLE_MS && (cachedForeground == null
                        || getPackageName().equals(cachedForeground.getPackageName()))) {
                    handler.postDelayed(this, FAST_POLL_MS);
                    return;
                }
                // 물리 홈 버튼 등으로 테마 홈으로 바로 나가는 경우: 하단바가 홈 등장보다 먼저 사라지지 않도록 핸드오프(test165).
                if (attached && cachedForeground != null && getPackageName().equals(cachedForeground.getPackageName())) {
                    beginExitToHome(HOME_HANDOFF_MAX_MS);
                    return;
                }
                // 내비를 벗어남: 하단바는 바로 떼고, 음성 인식 창처럼 잠깐 덮는 경우를 위해 1.2초 넘게 계속 벗어나 있을 때만 끝낸다.
                // (화면 꺼짐·후방 카메라는 방송에서 바로 끝낸다.) 내비에 아직 못 들어갔으면 예전처럼 entryDeadline 까지 기다린다.
                // 1.0.83/1.0.131: 음성인식(com.mobis.voicehandler)이 잠깐 앞 화면에 떠 있는 동안은 세션을 조기 종료하지 않고 유지한다.
                // HMG 분할 모듈(VoiceSkin+VoiceSplitGate)이 살아 있으면 VR_START 방송보다 앞 화면 전환이 먼저 와도 하단바를 유지하고,
                // 순정 결과 화면(VOICE_STOCK_SCENE)으로 넘어갈 때만 하단바를 내린다.
                // 1.0.142: 음성 세션(VoiceHold) 안에서는 세션을 끝내지 않는다. 듣는 화면은 하단바·공조바·분할을 그대로,
                // 순정 결과 화면(장소 선택 등)은 창을 떼지 않고 투명하게만 숨겨 음성이 끝나면 같은 창을 바로 다시 보인다.
                // 전엔 순정 결과 화면 신호에 하단바·공조바를 떼고 1.2초 뒤 세션까지 끝내, 지도로 돌아와도 감시 서비스가 다시
                // 띄울 때까지(최대 3초) 하단바가 없거나 다른 폭으로 붙었다(실차 2026-12-21).
                boolean voiceFront = isVoiceForeground(cachedForeground);
                boolean hmgVoiceLive = CallPopupHost.hookSeen() || CallPopupHost.splitModuleLive();
                if (voiceFront && !voiceActive && !voiceStockScene && !hmgVoiceLive && ThemePrefs.voiceOverlay(NavBarService.this)) {
                    handleVoiceEvent(true, "", "", true);
                }
                int voicePhase = voiceHold.phase(voiceFront, hmgVoiceLive, now);
                if (voicePhase == ChromeTransition.VoiceHold.OFF && voiceFront && voiceActive) {
                    voicePhase = ChromeTransition.VoiceHold.KEEP;   // 예전처럼: VR_START 를 받은 음성(테마 말풍선)
                }
                if (voicePhase != ChromeTransition.VoiceHold.OFF && attached) {
                    setChromeHidden(voicePhase == ChromeTransition.VoiceHold.HIDE, "voice");
                    syncVoiceOverlay();
                    awaySince = 0;
                } else if (voicePhase != ChromeTransition.VoiceHold.OFF) {
                    syncVoiceOverlay();
                    awaySince = 0;   // 1.0.151: 하단바가 이미 떨어졌어도 음성 동안은 세션을 살려 둬 지도로 돌아오면 바로 붙인다
                } else {
                    detach("left navi");
                    if (awaySince == 0) awaySince = now;
                    boolean gone = enteredNavi ? now - awaySince >= AWAY_END_MS : now >= entryDeadline;
                    if (gone) {
                        endSession();
                        return;
                    }
                }
            }
            long nextDelay = (!attached && !searchSuspended && now < fastPollUntil) ? FAST_POLL_MS : POLL_MS;
            handler.postDelayed(this, nextDelay);
        }
    };

    private final Handler.Callback naviStateCallback = new Handler.Callback() {
        @Override public boolean handleMessage(Message msg) {
            if (sessionEnded || naviStateUnsupported) return true;
            if (msg.what == MSG_NAVI_POLL && naviStateHandler != null) {
                naviStateHandler.removeMessages(MSG_NAVI_CHECK);
            }
            runNaviStateQuery();
            Handler h = naviStateHandler;
            if (h != null && !sessionEnded && !naviStateUnsupported) {
                h.removeMessages(MSG_NAVI_POLL);
                h.sendEmptyMessageDelayed(MSG_NAVI_POLL, NAVI_STATE_POLL_MS);
            }
            return true;
        }
    };

    private void ensureNaviStateThread() {
        if (naviStateThread != null && naviStateHandler != null) return;
        naviStateThread = new HandlerThread("k8home-navistate");
        naviStateThread.start();
        naviStateHandler = new Handler(naviStateThread.getLooper(), naviStateCallback);
    }

    private void startNaviStateMonitor() {
        exslSubScreen = false;
        exslSubStreak = 0;
        poiScreen = false;
        lastLiveNaviStateAt = 0;
        splitPickHidden = false;
        leftForOtherNaviActivity = false;
        awaySince = 0;
        lastNaviState = "";
        currentPickMask = "";
        naviStateUnsupported = false;
        ensureNaviStateThread();
        Handler h = naviStateHandler;
        if (h != null) {
            h.removeCallbacksAndMessages(null);
            h.sendEmptyMessage(MSG_NAVI_POLL);
        }
    }

    private void stopNaviStateMonitor() {
        Handler h = naviStateHandler;
        naviStateHandler = null;
        if (h != null) h.removeCallbacksAndMessages(null);
        HandlerThread t = naviStateThread;
        naviStateThread = null;
        if (t != null) t.quit();
    }

    private void triggerNaviStateCheck(long delayMs) {
        if (sessionEnded || naviStateUnsupported) return;
        Handler h = naviStateHandler;
        if (h == null) return;
        if (delayMs == 0) h.removeMessages(MSG_NAVI_CHECK);
        else if (h.hasMessages(MSG_NAVI_CHECK)) return;
        h.sendEmptyMessageDelayed(MSG_NAVI_CHECK, Math.max(0L, delayMs));
    }

    private void runNaviStateQuery() {
        if (sessionEnded || naviStateUnsupported) return;
        if (!pageReady || pickBusy || guideBusy || !mapInFront()) return;
        final String reply = MediaKeys.queryNaviState(splitScreenOn());
        if (sessionEnded) return;
        handler.post(new Runnable() {
            @Override public void run() {
                applyNaviState(reply);
            }
        });
    }

    /** 마지막 navistate 응답이 실제 내비 상태였나(map / pick / sub / route-sel). */
    /** 도우미 상태 감시를 믿어도 되는가: 지원되고, 최근 5초 안에 실제 상태를 답했다. */
    private boolean naviMonitorTrusted() {
        if (naviStateUnsupported || lastLiveNaviStateAt == 0) return false;
        // 마지막 답(lastNaviState)은 도우미가 죽어도 남으므로 시간으로만 본다(상태 조회는 0.35초마다 돈다)
        return SystemClock.elapsedRealtime() - lastLiveNaviStateAt < 5000;
    }

    /** 장소 지도 화면이라 하단바를 붙여 둔다(도우미 감시가 살아 있을 때만). */
    private boolean poiShown() {
        return poiScreen && naviMonitorTrusted();
    }

    /** 도우미 ExSL 감시가 살아 있고 현재 화면이 지도 계열(map / pick / poi / route-sel)인지 확인. */
    private boolean exslMapConfirmed() {
        if (!naviMonitorTrusted()) return false;
        String s = lastNaviState;
        return "map".equals(s)
            || s.startsWith("pick ")
            || s.startsWith("poi ")
            || (poiScreen && s.startsWith("poi-scene "))
            || ("route-sel".equals(s) && ThemePrefs.navBarAlways(this));
    }

    private boolean naviStateLive() {
        String s = lastNaviState;
        return "map".equals(s) || s.startsWith("pick ") || s.startsWith("poi ") || s.startsWith("poi-scene ")
            || "sub".equals(s) || s.startsWith("sub ") || "route-sel".equals(s);
    }

    private void applyNaviState(String reply) {
        if (sessionEnded || exitingToHome) return;
        if (reply == null) reply = "";
        if (!reply.equals(lastNaviState)) {
            Log.i(TAG, "navi state -> " + reply);
            noteBarEvent("navi state -> " + reply);
            lastNaviState = reply;
        }
        if (naviStateLive()) {
            lastLiveNaviStateAt = SystemClock.elapsedRealtime();
            if (!"route-sel".equals(reply)) routeTapQuietUntil = 0;
        }
        boolean poiDirect = reply.startsWith("poi ") && reply.length() >= 8;
        boolean poiScene = reply.startsWith("poi-scene ") && reply.length() >= 14;
        // 1.0.81: Search_Places_Result("poi-scene") 는 목적지 설정 목록(screen=2)일 때 하단바가 뜨면 안 된다.
        // 지도 화면(screen=1, 또는 하위 화면 방송이 없고 검색 유예 중이 아닐 때)에서만 POI 4단추로 표시한다.
        // 지도에서 직접 POI를 찍은 "poi 1111" 은 실제 지도 위 위치 선택이므로 항상 하단바 + [목적지 설정|경유지 추가|위치 저장|주차장] 표시.
        boolean poiSceneAllowed = poiScene && !isNaviSubScreen(naviScreen) && (!searchSuspended || naviScreen == 1);
        poiScreen = (poiDirect || poiSceneAllowed) && ThemePrefs.navBarAlways(this);
        if (poiScreen) {
            exslSubScreen = false;
            exslSubStreak = 0;
            splitPickHidden = false;
            long now = SystemClock.elapsedRealtime();
            if (searchSuspended && (poiDirect || naviScreen == 1)) resumeOverlay();
            if (!attached && !searchSuspended && now >= resumeAfter && mapInFront() && pageReady) attach();
            if (attached && !pickBusy) {
                String mask = poiDirect ? reply.substring(4, 8) : reply.substring(10, 14);
                if (!route.snapshot().active && mask.charAt(1) == '1') {   // 길안내 중이 아니면 순정 '경유지 추가'는 비활성
                    mask = mask.charAt(0) + "0" + mask.substring(2);
                }
                String full = mask.substring(0, 3) + POI_PARKING_SLOT + mask.charAt(3);
                pickUntil = now + PICK_SHOW_MS;
                if (!full.equals(currentPickMask)) showPick(full);
                schedulePickEnd();
            }
            if (!attached) pollIn(Math.max(50, resumeAfter - now + 10));   // 막 검색에서 돌아왔으면 resumeAfter 뒤 곧바로 붙인다
            return;
        }
        if (poiDirect && !ThemePrefs.navBarAlways(this)) {
            if (attached) hideForStockPick();
            return;
        }
        if ("bad".equals(reply)) {
            naviStateUnsupported = true;
            Handler h = naviStateHandler;
            if (h != null) h.removeCallbacksAndMessages(null);
            return;
        }
        if ("route-sel".equals(reply) && ThemePrefs.navBarAlways(this)) {
            // 사용자 요청(2026-12-03): 경로 선택 화면에서도 하단바는 살아 있고 좌표 찍기처럼 순정 단추로 바뀐다.
            exslSubScreen = false;
            exslSubStreak = 0;
            splitPickHidden = false;
            if (searchSuspended && sawOtherScreen && !isNaviSubScreen(naviScreen) && naviScreen == 1) resumeOverlay();
            if (!attached && !isNaviSubScreen(naviScreen) && !searchSuspended
                    && SystemClock.elapsedRealtime() >= resumeAfter && mapInFront() && pageReady) {
                attach();
            }
            if (SystemClock.elapsedRealtime() < routeTapQuietUntil) return;   // 방금 누른 경로 단추: 낡은 답(깜박임 방지)
            if (attached && !pickBusy) {
                pickUntil = SystemClock.elapsedRealtime() + ROUTE_SHOW_MS;
                if (!ROUTE_MASK.equals(currentPickMask)) showPick(ROUTE_MASK);
                schedulePickEnd();
            }
            return;
        }
        if ("sub".equals(reply) || reply.startsWith("sub ") || "route-sel".equals(reply) || poiScene) {
            exslSubStreak++;
            // 1.0.81: 하단바가 아직 안 붙은 상태(!attached)에서는 첫 "sub" 응답부터 즉시 하위 화면으로 잠가
            // 목적지 설정 화면 위에 하단바가 잠깐 뜨는 현상을 막는다.
            boolean corroborated = !attached || isNaviSubScreen(naviScreen) || Boolean.FALSE.equals(cachedMapView) || exslSubStreak >= 2;
            if (!corroborated) {
                triggerNaviStateCheck(180);
                return;
            }
            exslSubScreen = true;
            if (pickUntil != 0 || !currentPickMask.isEmpty()) showPick("");
            if (searchSuspended) sawOtherScreen = true;
            if (attached) {
                Log.i(TAG, "exsl subscreen (" + reply + "): detach bar");
                detach("ExSL subscreen");
            }
            syncSkin(false, !splitScreenOn());
            return;
        }
        if (reply.startsWith("pick ") && reply.length() >= 9) {
            exslSubScreen = false;
            exslSubStreak = 0;
            if (!ThemePrefs.navBarAlways(this)) {
                if (attached) hideForStockPick();
                return;
            }
            splitPickHidden = false;
            long now = SystemClock.elapsedRealtime();
            if (searchSuspended && !isNaviSubScreen(naviScreen)) resumeOverlay();
            // 분할 중에도 하단바·분할 칸을 내리지 않는다(사용자 요청 2026-12-01 test97). 도우미가 "navistate split" 에서
            // 분할용 순정 단추 자리(왼쪽 1280px, STOCK_PICK_POINTS_SPLIT)를 기억하므로 우리 타일로 누를 수 있다.
            if (!attached && !isNaviSubScreen(naviScreen) && !searchSuspended
                    && now >= resumeAfter && mapInFront() && pageReady) {
                attach();
            }
            if (attached && !isNaviSubScreen(naviScreen)) {
                String mask = reply.substring(5, 9);
                if (!route.snapshot().active && mask.charAt(1) == '1') {
                    mask = mask.charAt(0) + "0" + mask.substring(2);
                }
                pickUntil = now + PICK_SHOW_MS;
                if (!mask.equals(currentPickMask)) showPick(mask);
                schedulePickEnd();
            }
            if (!attached && !isNaviSubScreen(naviScreen)) pollIn(Math.max(50, resumeAfter - now + 10));
            return;
        }
        if ("map".equals(reply)) {
            if (splitPickHidden) {
                splitPickHidden = false;
                pollNow();   // 좌표 찍기 끝: 하단바·분할 칸 다시
            }
            exslSubScreen = false;
            exslSubStreak = 0;
            if (pickUntil != 0 || !currentPickMask.isEmpty()) showPick("");
            if (searchSuspended && sawOtherScreen && !isNaviSubScreen(naviScreen) && naviScreen != 0) {
                resumeOverlay();
            }
            if (!attached && !isNaviSubScreen(naviScreen) && !searchSuspended
                    && SystemClock.elapsedRealtime() >= resumeAfter && mapInFront() && pageReady) {
                attach();
            }
        }
    }

    private final Runnable cancelFallback = new Runnable() {
        @Override public void run() {
            if (!cancelPending) return;
            if (mapInFront()) toast("순정 하단줄에서 경로 상태를 확인하세요.");
            suppressRestartUntil = SystemClock.elapsedRealtime() + 5000;   // 순정 하단줄을 보라고 했으니 바로 다시 덮지 않는다
            endSession();
        }
    };

    private final UsbMusicClient.StateListener usbClientListener = new UsbMusicClient.StateListener() {
        @Override public void onUsbTiming(long positionMs, long durationMs) {
            if (sessionEnded || !"usb".equals(media.source)) return;
            long prevDur = media.duration;
            StockMedia next = media.withUsbTiming(positionMs, durationMs);
            if (next != media) {
                splitPosition = next.position >= 0 ? next.position : currentSplitPosition();
                splitPositionAt = SystemClock.elapsedRealtime();
                media = next;
                if (next.duration != prevDur) {
                    pushMedia();
                } else if (next.position >= 0) {
                    long ms = next.position;
                    if (splitReady && !splitWebHeld) evalSplit("position(" + ms + ")");
                    if (sheet != null && sheetReady) {
                        sheet.evaluateJavascript("window.K8Sheet && window.K8Sheet.position && window.K8Sheet.position(" + ms + ")", null);
                    }
                    if (pageReady && attached) {
                        web.evaluateJavascript("window.K8NavBarView && window.K8NavBarView.position && window.K8NavBarView.position(" + ms + ")", null);
                    }
                }
            }
        }

        @Override public void onUsbTrackOrder(int idx, int total, String lt, String lk, String ln) {
            if (sessionEnded || !"usb".equals(media.source)) return;
            pushSheet();
        }
    };

    /** 1.0.249: Wi-Fi 오디오 재생 중 내비 하단바 우측 미디어 칸 표시용 읽기 전용 리스너. */
    private final io.github.k8home.bridge.net.CarBridgeService.WifiAudioListener wifiAudioListener =
        new io.github.k8home.bridge.net.CarBridgeService.WifiAudioListener() {
            @Override public void onWifiAudioChanged(io.github.k8home.bridge.net.CarBridgeService.WifiAudioMedia wa) {
                if (sessionEnded || !attached) return;
                pushMedia();
                pushCover();
            }
        };

    @Override public void onCreate() {
        super.onCreate();
        activeService = this;
        io.github.k8home.bridge.net.CarBridgeService.addWifiAudioListener(wifiAudioListener);
        getSharedPreferences("display", MODE_PRIVATE).registerOnSharedPreferenceChangeListener(displayListener);
        StockMedia.syncModeOwnerFromMode(StockRadio.currentMode(this));
        stockStateThread = new HandlerThread("k8home-stock-state");
        stockStateThread.start();
        stockStateHandler = new Handler(stockStateThread.getLooper());
        ensureMapViewConnection();
        navHybrid = new StockHybrid(this, new Runnable() {
            @Override public void run() {
                if (sessionEnded) return;
                int ev = currentHybridEvSoc();
                if (ev != lastNavHybridEvSoc) {
                    lastNavHybridEvSoc = ev;
                    pushRoute();
                }
            }
        });
        navHybrid.start();
        transport = new StockTransport(this);
        coverArt = new MediaCoverController(this, new BluetoothCoverArt.Listener() {
            @Override public void changed(String image) {
                coverImage = image;
                pushCover();
            }
            @Override public void searching(boolean on) {
                coverSearching = on;
                if (pageReady && attached) web.evaluateJavascript("window.K8NavBarView.coverSearching(" + on + ")", null);
                if (sheet != null && sheetReady) sheet.evaluateJavascript("window.K8Sheet && window.K8Sheet.coverSearching && window.K8Sheet.coverSearching(" + on + ")", null);
                if (!splitWebHeld) evalSplit("coverSearching(" + on + ")");
            }
        });
        coverArt.setUsbMetaListener(new UsbCoverArt.MetaListener() {
            @Override public void onUsbMeta(UsbCoverArt.PlayInfo info) {
                if (sessionEnded || info == null || !"usb".equals(media.source)) return;
                StockMedia enriched = media.withUsbMetadata(info.title, info.artist, info.album,
                    info.position, info.duration, info.audioId, info.albumId, info.fullPath);
                if (enriched != media) {
                    if (enriched.position >= 0) {
                        splitPosition = enriched.position;
                        splitPositionAt = SystemClock.elapsedRealtime();
                    }
                    media = enriched;
                    if (!media.usbAlbum.isEmpty()) {
                        sheetAlbum = media.usbAlbum;
                        sheetAlbumTrackKey = media.source + "\n" + media.title + "\n" + media.artist;
                    }
                    if (!media.title.isEmpty() && !media.placeholderTitle) {
                        UsbMusicClient.get(NavBarService.this).updateCurrentTrack(
                            media.title, media.rawFilename, media.usbAudioId, media.usbFullPath);
                    }
                    coverArt.notifyUsbMetaEnriched(media);
                    pushMedia();
                }
            }
        });
        UsbMusicClient.get(this).addListener(usbClientListener);
        windows = (WindowManager) getSystemService(WINDOW_SERVICE);
        IntentFilter filter = new IntentFilter(Intent.ACTION_SCREEN_OFF);
        filter.addAction(StockNavigation.REARVIEW_ON);
        filter.addAction(NAVI_SCREEN_CHANGED);
        filter.addAction(PopupGuardService.BT_POSITION);
        filter.addAction(PopupGuardService.ACTION_CALL_STATE_UPDATED);
        filter.addAction(PopupGuardService.BT_CALL_STATE_CHANGED);
        filter.addAction(PopupGuardService.BT_MOBIS_CALL_STATUS);
        filter.addAction("com.hkmc.phone.widgetupdate");
        filter.addAction("com.hkmc.carplay.call.widgetupdate");
        filter.addAction("com.hkmc.bluelink.call.widgetupdate");
        for (String a : VOICE_START) filter.addAction(a);
        for (String a : VOICE_END) filter.addAction(a);
        filter.addAction(VOICE_STOCK_SCENE);
        StockMedia.addActions(filter);
        registerReceiver(receiver, filter);
        listenStockSplit(true);
        if (splitStatusObserver == null) {
            splitStatusObserver = new android.database.ContentObserver(handler) {
                @Override public void onChange(boolean selfChange) {
                    if (sessionEnded || exitingToHome || EmuStock.useFakeNavi(NavBarService.this)) return;
                    int st = Settings.System.getInt(getContentResolver(), "split_screen_status", -1);
                    if (st == 0 || st == 1) onStockSplitOnOff(st == 1);
                }
            };
            try {
                getContentResolver().registerContentObserver(
                    Settings.System.getUriFor("split_screen_status"), false, splitStatusObserver);
            } catch (RuntimeException ignored) { splitStatusObserver = null; }
        }
        tellSplitRail(0);
        route = StockRoute.of(this);
        route.start(routeListener);
        ensureNaviStateThread();
    }

    // 1.0.26: 에뮬레이터 시험 모드. 순정 내비가 없는 에뮬레이터에서 지도 분할 칸(split_panel)만 띄워
    // 설정 저장값 → 분할 칸 연동·날씨·페이지 넘김을 실제 Java 코드로 확인한다. 차(에뮬레이터 아님)에서는 무시.
    //   adb root; adb shell am startservice -n io.github.k8home/.NavBarService -a io.github.k8home.action.EMU_SPLIT --es op open|close
    static final String EMU_SPLIT = "io.github.k8home.action.EMU_SPLIT";
    static final String EMU_VOICE = "io.github.k8home.action.EMU_VOICE";
    static final String EMU_CLIMATE_RAIL = "io.github.k8home.action.EMU_CLIMATE_RAIL";
    /** 1.0.142 에뮬레이터 시험: 순정 곡 방송(표지 바이트 포함)을 흉내 낸다(am 으로는 byte[] 를 못 보냄). 차에서는 무시. */
    static final String EMU_MEDIA = "io.github.k8home.action.EMU_MEDIA";
    private static final String VOICE_STOCK_SCENE = "kr.blackr.split.action.VOICE_STOCK_SCENE";
    private static final String[] VOICE_START = {
        "com.mobis.intent.action.VR_START", "com.hkmc.intent.action.start_dialog_vr"
    };
    private static final String[] VOICE_END = {
        "com.mobis.intent.action.VR_FINISH", "com.hkmc.intent.action.end_dialog_vr"
    };

    private static boolean isVoiceStartAction(String action) {
        for (String a : VOICE_START) if (a.equals(action)) return true;
        return false;
    }

    private static boolean isVoiceEndAction(String action) {
        for (String a : VOICE_END) if (a.equals(action)) return true;
        return false;
    }

    static boolean isEmulator() {
        String hw = android.os.Build.HARDWARE, fp = android.os.Build.FINGERPRINT;
        return "goldfish".equals(hw) || "ranchu".equals(hw) || (fp != null && fp.startsWith("generic"));
    }

    private boolean emuSplitPinned;

    /**
     *   adb shell am startservice -n io.github.k8home/.NavBarService -a io.github.k8home.action.EMU_MEDIA
     *       --es stock com.hkmc.dipoaudio.widgetupdate [--es title T] [--es artist A] [--es art /data/local/tmp/a.jpg]
     *   title 이 없으면 filename 을 빈 값으로 보낸다(제목 없는 표지 방송).
     */
    private int emuMedia(Intent intent) {
        if (!isEmulator()) return START_NOT_STICKY;
        String action = intent.getStringExtra("stock");
        if (action == null || action.isEmpty()) return START_NOT_STICKY;
        Intent out = new Intent(action);
        String title = intent.getStringExtra("title");
        out.putExtra("filename", title == null ? "" : title);
        String artist = intent.getStringExtra("artist");
        if (artist != null) out.putExtra("artist_name", artist);
        out.putExtra("playstate", 1);
        String art = intent.getStringExtra("art");
        if (art != null) {
            try {
                java.io.File f = new java.io.File(art);
                byte[] data = new byte[(int) f.length()];
                java.io.FileInputStream in = new java.io.FileInputStream(f);
                try {
                    int at = 0;
                    while (at < data.length) { int n = in.read(data, at, data.length - at); if (n < 0) break; at += n; }
                } finally { in.close(); }
                out.putExtra("artwork_raw_image", data);
            } catch (Exception failed) {
                Log.w(TAG, "emu media art unreadable: " + failed);
            }
        }
        Log.i(TAG, "emu media " + action + " title=" + title + " artist=" + artist + " art=" + (art != null));
        sendBroadcast(out);
        return START_NOT_STICKY;
    }

    private int emuSplit(Intent intent) {
        if (!isEmulator()) return START_NOT_STICKY;
        String op = intent.getStringExtra("op");
        Log.i(TAG, "emu split " + op);
        if ("stock".equals(op)) {
            // 1.0.142: 순정 분할 켬/끔 알림을 겹쳐 보낸다(리스너·split_screen_status 관찰자·폴링이 거의 같이 오는 실차 흉내).
            final boolean on = intent.getBooleanExtra("on", true);
            int repeat = Math.max(1, intent.getIntExtra("repeat", 1));
            long gap = Math.max(0, intent.getIntExtra("gap", 15));
            EmuStock.SPLIT.setQuiet(on);
            for (int i = 0; i < repeat; i++) {
                handler.postDelayed(new Runnable() {
                    @Override public void run() { onStockSplitOnOff(on); }
                }, i * gap);
            }
            return START_NOT_STICKY;
        }
        if ("user".equals(op)) {
            // 우리 손잡이를 누른 것과 같은 길(openOurSplitThen → 45ms 뒤 순정 분할 요청)
            handler.post(new Runnable() {
                @Override public void run() {
                    if (sessionEnded || splitRequestBusy) return;
                    if (!splitScreenOn()) {
                        openOurSplitThen(new Runnable() {
                            @Override public void run() {
                                if (!sessionEnded && (splitPanel != null || !ownSplitPanel()) && !splitClosePending) changeSplitScreen(true);
                            }
                        });
                    } else {
                        beginOwnSplitClose();
                    }
                }
            });
            return START_NOT_STICKY;
        }
        if ("close".equals(op)) {
            emuSplitPinned = false;
            closeSplitPanel("emu close");
        } else {
            emuSplitPinned = true;
            if (splitPanel == null) {
                sessionEnded = false;
                openSplitPanel();
            }
        }
        return START_NOT_STICKY;
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && EMU_SPLIT.equals(intent.getAction())) return emuSplit(intent);
        if (intent != null && EMU_VOICE.equals(intent.getAction())) return emuVoice(intent);
        if (intent != null && EMU_CLIMATE_RAIL.equals(intent.getAction())) return emuClimateRail(intent);
        if (intent != null && EMU_MEDIA.equals(intent.getAction())) return emuMedia(intent);
        boolean searching = intent != null && SEARCHING_MAP.equals(intent.getAction());
        Log.i(TAG, "start " + (intent == null ? "null" : intent.getAction()) + " active=" + sessionActive + " attached=" + attached
            + " always=" + ThemePrefs.navBarAlways(this));
        if (intent == null || (!searching && !OPENED_MAP.equals(intent.getAction())) || !ThemePrefs.navBar(this)) {
            endSession();
            return START_NOT_STICKY;
        }
        handler.removeCallbacks(standbyStopTask);
        handler.removeCallbacks(standbyPauseWork);
        standbyMode = false;
        if (web == null) buildBar();
        if (standbyMounted && !searching && standbyWebPaused) {
            standbyWebPaused = false;
            if (web != null) web.onResume();
            if (splitPanel != null) splitPanel.onResume();
        }
        sessionSeq++;
        sessionEnded = false;
        if (exitingToHome) cancelHomeHandoff(true);
        if (attached) setRowTouchable(true);
        // 이전 endSession() 이 handler 콜백을 지워 stateSamplePending·cachedForeground 가 고착되는 데드락을 방지한다.
        stateSamplePending = false;
        cachedForeground = null;
        cachedMapView = null;
        exslSubScreen = false;
        exslSubStreak = 0;
        poiScreen = false;
        viewFalseStreak = 0;
        otherNaviStreak = 0;
        wasCallActive = PopupGuardService.isCallActive(this);
        callEndedAt = 0;
        handler.removeCallbacks(postCallResync);
        listenStockSplit(true);
        recoverPopupEdge();
        syncLiveAudioModeAsync();
        if (!sessionActive) {
            sessionStartedAt = SystemClock.elapsedRealtime();
            needWideBtCover = true;
            needWideStreamCover = true;
        }
        sessionActive = true;
        searchSuspended = searching;
        searchSince = SystemClock.elapsedRealtime();
        sawOtherScreen = false;
        enteredNavi = navigationInFront();
        naviScreen = -1;
        lastRouteActive = route != null && route.snapshot().active;
        // 지난 세션의 완료·복구 콜백이 endSession 에서 지워져 남은 값들(검수)
        pickBusy = false;
        guideBusy = false;
        pickScanInFlight = false;
        pickRescanPending = false;
        pickUnsupported = false;
        showPick("");   // 붙어 있는 채 다시 시작돼도 남은 좌표 찍기 단추를 지운다(pickUntil·pickToken 도 정리)
        if (searching) detach();
        else if (ownSplitPanel()) setStockHandleHidden(true);   // 내비 진입 첫 프레임부터 순정 오른쪽 분할 버튼(SS_Button_Window) 노출 차단
        resumeAfter = 0;
        long nowStart = SystemClock.elapsedRealtime();
        entryDeadline = nowStart + ENTRY_TIMEOUT_MS;
        fastPollUntil = searching ? 0 : nowStart + FAST_POLL_WINDOW_MS;
        handler.removeCallbacks(poll);
        sampleStockState();
        handler.post(poll);
        startNaviStateMonitor();
        return START_NOT_STICKY;
    }

    /** 홈 화면이 안정된 뒤 하단바 WebView 를 백그라운드에 미리 불러 둔다(내비 진입 시 콜드 부팅 0ms). 메인 스레드에서 호출. */
    static void prewarm(Context context) {
        if (context == null || !ThemePrefs.navBar(context) || sessionActive || activeService != null || parkedBarWeb != null) return;
        Context app = context.getApplicationContext();
        notifyOverlayPrefsChanged(app);
        try {
            WebView view = createPrewarmableBarView(app);
            parkedBarWeb = view;
            parkedBarReady = false;
            view.loadUrl(PAGE);
            Log.i(TAG, "nav bar prewarm started");
        } catch (RuntimeException failure) {
            Log.w(TAG, "nav bar prewarm failed", failure);
            dropPrewarmed();
        }
    }

    static void dropPrewarmed() {
        WebView view = parkedBarWeb;
        if (view != null && !ThemePrefs.navBar(view.getContext())) {
            notifyOverlayPrefsChanged(view.getContext());
        }
        parkedBarWeb = null;
        parkedBarReady = false;
        if (view != null) {
            try {
                view.setOnTouchListener(null);
                view.removeJavascriptInterface("K8NavBar");
                view.destroy();
            } catch (RuntimeException ignored) { }
        }
    }

    private static WebView createPrewarmableBarView(Context app) {
        WebView view = new WebView(app);
        WebSettings settings = view.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setTextZoom(100);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setAllowFileAccessFromFileURLs(false);
        settings.setAllowUniversalAccessFromFileURLs(false);
        settings.setBlockNetworkLoads(true);
        view.setVerticalScrollBarEnabled(false);
        view.setHorizontalScrollBarEnabled(false);
        view.setBackgroundColor(0xff686765);
        view.addJavascriptInterface(STATIC_BAR_BRIDGE, "K8NavBar");
        view.setWebViewClient(BAR_WEB_CLIENT);
        WindowManager wm = (WindowManager) app.getSystemService(WINDOW_SERVICE);
        if (wm != null) {
            Point size = new Point();
            wm.getDefaultDisplay().getRealSize(size);
            if (size.x > 0 && size.y > 0) {
                int height = Math.round(size.y * ROW_HEIGHT / (float) REFERENCE_HEIGHT);
                if (height > 0) {
                    view.measure(View.MeasureSpec.makeMeasureSpec(size.x, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
                    view.layout(0, 0, size.x, height);
                }
            }
        }
        return view;
    }

    private void buildBar() {
        if (parkedBarWeb != null) {
            web = parkedBarWeb;
            boolean ready = parkedBarReady;
            parkedBarWeb = null;
            parkedBarReady = false;
            web.onResume();
            pageReady = ready;
            if (ready) web.evaluateJavascript(langScript(ThemePrefs.language(this)), null);
            Log.i(TAG, "reused prewarmed bar ready=" + ready);
            return;
        }
        web = createPrewarmableBarView(getApplicationContext());
        web.loadUrl(PAGE);
    }

    /** 0.5.0-test58: ccNC split handle (a short vertical line) at the right edge of the map. A left swipe or a tap
     *  opens the stock split screen. */
    private void syncSkin(boolean want, boolean hideStock) {
        syncQcPull(want, !hideStock);
        if (!ownSplitPanel()) {
            // 1.0.35: 분할 위젯 확장의 PanelEdgeHandle 이 순정 손잡이(SS_Button_Window)를 숨기고 스와이프를 처리한다.
            detachSplitHandleOnly();
            return;
        }
        if (want && skin == null) {
            skin = createWebView();
            skin.setBackgroundColor(0);
            skin.setWebViewClient(new WebViewClient() {
                @Override public boolean shouldOverrideUrlLoading(WebView view, String url) {
                    return true;
                }
            });
            // Touch is read here, not in the page: Chrome 30 loses a swipe once the finger leaves the 60 px window.
            skin.setOnTouchListener(new View.OnTouchListener() {
                private float downX;
                @Override public boolean onTouch(View view, MotionEvent event) {
                    int act = event.getActionMasked();
                    if (act == MotionEvent.ACTION_DOWN) downX = event.getRawX();
                    if (act == MotionEvent.ACTION_DOWN || act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) {
                        skin.evaluateJavascript("document.getElementById('stage').className='"
                            + (act == MotionEvent.ACTION_DOWN ? "down" : "") + "'", null);
                    }
                    if (act != MotionEvent.ACTION_UP) return true;
                    float dx = event.getRawX() - downX, slop = view.getWidth() * 0.4f;
                    boolean open = splitScreenOn();
                    // closed: tap or left swipe opens; open: tap or right swipe closes
                    if (!splitRequestBusy && (open ? dx >= -slop : dx <= slop)) {
                        if (!open) {
                            // 45ms 유예: 우리 불투명 분할 창(#0d0d0e) 첫 프레임이 SurfaceFlinger 에 올라간 뒤 순정 분할을 시작해 비침 차단
                            openOurSplitThen(new Runnable() {
                                @Override public void run() {
                                    if (!sessionEnded && !exitingToHome && !searchSuspended && !chromeHiddenForVoice
                                            && !isNaviSubScreen(naviScreen) && !exslSubScreen
                                            && (splitPanel != null || !ownSplitPanel()) && !splitClosePending) changeSplitScreen(true);
                                }
                            });
                        } else {
                            beginOwnSplitClose();
                        }
                    }
                    return true;
                }
            });
            skin.loadUrl(SKIN_PAGE);
        }
        if (!want) {
            removeQcPull();
            removeSplitHandleViewOnly();
            setStockHandleHidden(hideStock);
            return;
        }
        if (ClimateSheetService.isSideOpen()) {
            setStockHandleHidden(hideStock);
            removeSplitHandleViewOnly();
            return;
        }
        if (skin == null) return;
        setStockHandleHidden(hideStock);
        Point size = new Point();
        realDisplaySize(size);
        int handleW = Math.round(size.x * HANDLE_WIDTH / (float) REFERENCE_WIDTH);
        int targetX = navBarWidthPx(size.x) - handleW;
        if (skinAttached) {
            if (skin.getLayoutParams() instanceof WindowManager.LayoutParams) {
                WindowManager.LayoutParams cur = (WindowManager.LayoutParams) skin.getLayoutParams();
                if (cur.x != targetX) {
                    cur.x = targetX;
                    try { windows.updateViewLayout(skin, cur); } catch (RuntimeException ignored) { }
                }
            }
            return;
        }
        WindowManager.LayoutParams params = new WindowManager.LayoutParams(
            handleW,
            Math.round(size.y * HANDLE_HEIGHT / (float) REFERENCE_HEIGHT), WindowManager.LayoutParams.TYPE_PHONE,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.LEFT;
        params.x = targetX;
        params.y = Math.round(size.y * HANDLE_TOP / (float) REFERENCE_HEIGHT);
        params.alpha = (entryFadePending || entryRunning) && rowParams != null ? rowParams.alpha : 1f;
        params.setTitle("K8HomeSplitHandle");
        try {
            windows.addView(skin, params);
            skinAttached = true;
        } catch (RuntimeException failure) {
            Log.w(TAG, "Split handle unavailable", failure);
        }
    }

    private final java.util.concurrent.ConcurrentHashMap<String, java.lang.reflect.Method> splitMethodCache =
        new java.util.concurrent.ConcurrentHashMap<String, java.lang.reflect.Method>();

    /** Calls a stock SplitScreenManager method by reflection; null when the service or method is not there. */
    private Object split(String name, Class<?>[] types, Object... args) {
        Object manager = MediaKeys.splitScreenManager(this);
        if (manager == null) return null;
        try {
            String key = name + "#" + (types == null ? 0 : types.length);
            java.lang.reflect.Method m = splitMethodCache.get(key);
            if (m == null) {
                m = manager.getClass().getMethod(name, types);
                splitMethodCache.put(key, m);
            }
            return m.invoke(manager, args);
        } catch (Exception failure) {
            Log.w(TAG, "Split screen call failed: " + name, failure);
            return null;
        }
    }

    /** Stock isSplitScreenOn(ignoreVR=false). */
    private boolean splitScreenOn() {
        return cachedSplit;
    }

    private void syncLiveAudioModeAsync() {
        final int mySession = sessionSeq;
        final Context app = getApplicationContext();
        stockStateHandler.post(new Runnable() {
            @Override public void run() {
                final int curMode = StockRadio.currentMode(app);
                if (curMode < 0) return;
                StockMedia.syncModeOwnerFromMode(curMode);
                final String[] mapped = StockMedia.modeSource(curMode);
                if (mapped == null) return;
                handler.post(new Runnable() {
                    @Override public void run() {
                        if (sessionEnded || mySession != sessionSeq) return;
                        if (!mapped[0].equals(media.source)) {
                            android.os.Bundle extras = new android.os.Bundle();
                            extras.putInt(StockMedia.MODE_TYPE, curMode);
                            StockMedia next = media.update(StockMedia.MODE_CHANGED, extras);
                            if (next != media) {
                                transport.close();
                                media = next;
                                splitPosition = -1;
                                splitPositionAt = SystemClock.elapsedRealtime();
                                UsbMusicClient.get(NavBarService.this).setClientActive("navbar",
                                    attached || sheet != null || splitPanel != null, "usb".equals(media.source));
                                coverArt.update(media, 0);
                                pushMedia();
                            }
                        }
                    }
                });
            }
        });
    }

    private void sampleStockState() {
        if (sessionEnded || exitingToHome || stateSamplePending) return;
        stateSamplePending = true;
        final int revision = splitStateRevision;
        final int mySession = sessionSeq;
        // 1.0.11: 지도 복귀 방송 번호도 메인 스레드에서 미리 잡는다(조회 스레드에서 읽으면 늦거나 낡은 값을 볼 수 있음).
        final int viewRev = mapViewRevision;
        stockStateHandler.post(new Runnable() {
            @Override public void run() {
                final ComponentName foreground = StockNavigation.foreground(NavBarService.this);
                final boolean map = StockNavigation.MAP.equals(foreground);
                // 1.0.206: 내비 진입 직후 아직 앞 화면이 지도가 아니고 하단바도 안 붙었으면
                // 불필요한 후방/화면/통화/지도상태 바인더 조회를 건너뛰어 35ms 뒤 다음 폴링이 지도를 즉시 잡게 한다.
                if (!attached && !map) {
                    handler.post(new Runnable() {
                        @Override public void run() {
                            if (mySession != sessionSeq) return;
                            stateSamplePending = false;
                            if (sessionEnded) return;
                            cachedForeground = foreground;
                            cachedMapView = null;
                            stateSampleSeq++;
                        }
                    });
                    return;
                }
                if (StockRadio.rearViewOn(NavBarService.this)) {
                    // 어라운드뷰·후방 카메라: 하단바(TYPE_SYSTEM_ERROR)가 카메라 화면 위에 남지 않게 후진 방송과 같이 끝낸다.
                    handler.post(new Runnable() {
                        @Override public void run() {
                            if (mySession != sessionSeq) return;
                            stateSamplePending = false;
                            if (sessionEnded) return;
                            Log.i(TAG, "rear view on (around view / camera): end session");
                            OverlayCoordinator.onSafetyCutoff("around-view");
                        }
                    });
                    return;
                }
                // 1.0.142: UI 스레드 감시(poll)가 쓰는 화면 켜짐·통화 오디오 모드도 여기(배경)에서 미리 읽어 둔다(바인더).
                sampledScreenOn = screenOn();
                sampledScreenAt = SystemClock.elapsedRealtime();
                PopupGuardService.isCallActive(NavBarService.this);
                final boolean splitOn = map && Boolean.TRUE.equals(
                    split("isSplitScreenOn", new Class<?>[] {boolean.class}, false));
                final Object rawUserOn = map ? split("isSSUserOn", new Class<?>[0]) : null;
                final Boolean userSplitOn = rawUserOn instanceof Boolean ? (Boolean) rawUserOn : null;
                if (userSplitOn != null) cachedUserSplit = userSplitOn;
                // 앞 화면·분할은 먼저 알린다: 내비 지도 상태 조회(바인더)가 늦어도 다른 앱으로 넘어간 걸 바로 반영(검수 test97)
                handler.post(new Runnable() {
                    @Override public void run() {
                        if (sessionEnded || mySession != sessionSeq) return;
                        long nowMs = SystemClock.elapsedRealtime();
                        boolean closing = nowMs - splitCloseRequestedAt < SPLIT_CLOSE_GRACE_MS;
                        Boolean effectiveUser = userSplitOn != null ? userSplitOn : cachedUserSplit;
                        boolean entryGrace = map && !closing
                            && nowMs - sessionStartedAt < SPLIT_ENTRY_GRACE_MS
                            && Boolean.TRUE.equals(effectiveUser);
                        boolean effectiveSplit = closing ? false : (splitOn || entryGrace);
                        boolean changed = !java.util.Objects.equals(cachedForeground, foreground)
                            || (revision == splitStateRevision && cachedSplit != effectiveSplit);
                        cachedForeground = foreground;
                        // 순정 메뉴를 연 뒤 내비·테마가 아닌 앱(순정 라디오·전화 등)으로 넘어갔으면 메뉴 "<" 복귀가 아니다
                        // (1.0.11: 하단바 🔍 순정 검색도 같다 — 검색 뒤 순정 라디오 등으로 갔다가 나중에 테마로 오면 지도가 열렸다)
                        if ((naviMenuOpenedAt != 0 || searchOpenedAt != 0) && foreground != null
                                && !StockNavigation.PACKAGE.equals(foreground.getPackageName())
                                && !getPackageName().equals(foreground.getPackageName())) {
                            Log.i(TAG, "navi menu/search left to " + foreground.getPackageName() + ": no map reopen");
                            naviMenuOpenedAt = 0;
                            searchOpenedAt = 0;
                        }
                        // 1.0.142: 지도가 아니면(음성 화면 등) 순정 분할 상태를 읽을 수 없다(isSplitScreenOn 은 지도에서만 묻는다).
                        // 전엔 이때 "꺼짐"으로 기록해 음성 중 하단바 비율·공조바가 빠졌다 → 지도일 때만 바꾸고, HMG 분할 모듈이
                        // 음성 동안 분할을 붙잡는 동안·끝나 다시 여는 동안(VoiceHold)의 "꺼짐"은 사용자 닫기로 보지 않는다.
                        boolean voiceKeep = cachedSplit && !effectiveSplit && !ownSplitPanel()
                            && voiceHold.holdsSplit(SystemClock.elapsedRealtime());
                        if (revision == splitStateRevision && map && !voiceKeep) cachedSplit = effectiveSplit;
                        if (!map) cachedMapView = null;
                        if (changed) {
                            if (map && lastLiveNaviStateAt == 0) triggerNaviStateCheck(0);
                            pollNow();
                        }
                    }
                });
                final Boolean mapView = map ? mapViewQuery() : null;
                handler.post(new Runnable() {
                    @Override public void run() {
                        if (mySession != sessionSeq) return;
                        stateSamplePending = false;
                        if (sessionEnded) return;
                        // 조회하는 사이 앞 화면이 바뀌었거나 지도 복귀 방송이 왔으면 이 결과는 버린다
                        if (viewRev == mapViewRevision && java.util.Objects.equals(cachedForeground, foreground)) cachedMapView = mapView;
                        stateSampleSeq++;
                    }
                });
            }
        });
    }

    /** 1.0.162: HMG 없을 때(ownSplitPanel) 모든 닫기 진입점(분할 안 손잡이·가장자리 손잡이·퀵컨트롤)을 하나로 통일해
     *  순정 분할 닫힘 애니메이션 동안 우리 칸으로 덮어 두고 순정 분할바 깜빡임을 막는다. */
    private void beginOwnSplitClose() {
        splitOpenRequestedAt = 0;
        cachedUserSplit = Boolean.FALSE;
        if (ownSplitPanel() && splitPanel != null) {
            splitCloseRequestedAt = SystemClock.elapsedRealtime();
            splitClosePending = true;
            splitStateRevision++;
            cachedSplit = false;
            handler.removeCallbacks(deferredSplitClose);
            handler.postDelayed(deferredSplitClose, 600);
        }
        changeSplitScreen(false);
    }

    private void changeSplitScreen(final boolean on) {
        if (splitRequestBusy) return;
        splitRequestBusy = true;
        final boolean own = ownSplitPanel();
        // 1.0.162: 분할이 열려 있는 동안엔 닫힌 지도 손잡이(skin)가 내려가 hideStockHandle==false 이다.
        // 따라서 닫기(!on) 시 지도 화면 위라면 즉시 순정 손잡이 억제(addBtnOffScreen + requestSplitButton(false))를 선반영한다.
        final boolean wantHandleAfterClose = !on && own && (hideStockHandle || (attached && mapInFront() && !splitPickHidden));
        if (wantHandleAfterClose) hideStockHandle = true;
        stockStateHandler.post(new Runnable() {
            @Override public void run() {
                stockStateHandler.removeCallbacks(forceHideStockSplitButton);
                stockStateHandler.removeCallbacks(forceHideStockHandle);
                if (on && !sessionEnded) {
                    // 1.0.162: removeBtnOffScreen 전·후·요청 후 3중으로 requestSplitButton(false) 호출해
                    // 순정 분할바/버튼(SS_Button_Window, 층 241000)이 1프레임도 깜빡이지 않게 억제
                    if (own) {
                        splitBtnOff = Boolean.TRUE.equals(split("requestSplitButton", new Class<?>[] {boolean.class}, false));
                    }
                    if (stockButtonHidden) {
                        stockButtonHidden = false;
                        splitBtnPollSkip = 0;
                        split("removeBtnOffScreen", new Class<?>[] {String.class}, NAVI_SCREEN);
                    }
                    splitBtnOff = Boolean.TRUE.equals(split("requestSplitButton", new Class<?>[] {boolean.class}, false));
                } else if (wantHandleAfterClose && !sessionEnded) {
                    // 닫기 시작 전에도 순정 분할바 노출 억제 유지
                    splitBtnOff = Boolean.TRUE.equals(split("requestSplitButton", new Class<?>[] {boolean.class}, false));
                }
                final boolean ok = !sessionEnded && requestSplitScreen(on);
                if (on && ok && !sessionEnded) {
                    splitBtnOff = Boolean.TRUE.equals(split("requestSplitButton", new Class<?>[] {boolean.class}, false));
                    if (own) {
                        stockStateHandler.postDelayed(forceHideStockSplitButton, 40);
                        stockStateHandler.postDelayed(forceHideStockSplitButton, 120);
                        stockStateHandler.postDelayed(forceHideStockSplitButton, 240);
                        stockStateHandler.postDelayed(forceHideStockSplitButton, 400);
                        stockStateHandler.postDelayed(forceHideStockSplitButton, 650);
                        stockStateHandler.postDelayed(forceHideStockSplitButton, 1000);
                    }
                } else if (wantHandleAfterClose && ok && !sessionEnded) {
                    // 1.0.162: 순정 분할 닫힘 직후 addBtnOffScreen + requestSplitButton(false) 를 0ms 지연으로 즉시 선반영해
                    // 닫히는 동안 순정 ◀ 분할바가 잠깐 뜨는 현상을 차단
                    stockButtonHidden = Boolean.TRUE.equals(split("addBtnOffScreen", new Class<?>[] {String.class}, NAVI_SCREEN));
                    splitBtnPollSkip = 0;
                    splitBtnOff = Boolean.TRUE.equals(split("requestSplitButton", new Class<?>[] {boolean.class}, false));
                    stockStateHandler.postDelayed(forceHideStockHandle, 120);
                    stockStateHandler.postDelayed(forceHideStockHandle, 280);
                }
                handler.post(new Runnable() {
                    @Override public void run() {
                        splitRequestBusy = false;
                        if (sessionEnded) return;
                        if (ok) {
                            // 확장 분할은 요청 수락과 창 열림이 다를 수 있다. 상태 알림/실제 조회를 따른다.
                            if (ownSplitPanel()) {
                                splitStateRevision++;
                                cachedSplit = on;
                            }
                        } else {
                            if (on) { splitOpenRequestedAt = 0; closeSplitPanel("split request failed"); }
                            else {
                                handler.removeCallbacks(deferredSplitClose);
                                splitClosePending = false;
                                splitCloseRequestedAt = 0;
                            }
                            toast("순정 분할 화면을 바꿀 수 없습니다.");
                        }
                        pollNow();
                    }
                });
            }
        });
    }

    /** Same request the stock split button makes: requestSplitScreenOn(isOn, isUser). */
    private boolean requestSplitScreen(boolean on) {
        return Boolean.TRUE.equals(split("requestSplitScreenOn", new Class<?>[] {boolean.class, boolean.class}, on, true));
    }

    private boolean splitBtnOff;     // 펼친 분할에서 순정 ▶ 를 requestSplitButton(false) 로 숨겼는지
    private int splitBtnCheck;

    /**
     * 펼친 분할 동안 순정 ▶ 버튼을 숨기고 우리 분할 칸 왼쪽 끝 손잡이로 닫게 한다. addBtnOffScreen 은 펼친 상태에선
     * 순정이 분할을 닫아 버려(차 로그 isBtnOff) 못 쓰고, requestSplitButton(false) 는 분할을 둔 채 버튼만 숨긴다(실차 2026-12-01).
     * 2026-12-02(test105): 지도 위에서 분할을 닫을 때 requestSplitButton(true) 를 먼저 부르면 순정 ◀ 버튼이
     * 깜빡였으므로, 지도 위(!cachedSplit && hideStockHandle)에선 addBtnOffScreen 만 즉시 걸고 순정 버튼 복원은
     * 내비를 벗어날 때(!hideStockHandle)만 수행한다.
     */
    private volatile boolean hideStockSplitButton;
    private volatile boolean hideStockHandle;
    /** 1.0.88: 공조바가 떠 있으면 순정 분할 버튼 창(SS_Button_Window, 닫힌 분할에선 x 1840..1920·y 264..456)이
     * 공조바 위층에서 풍량~AUTO 터치를 가로챈다(실차 2026-12-18 dumpsys) → 버튼을 숨기고 분할은 공조바 밀기로 연다. */
    private volatile boolean railOwnsEdge;
    /**
     * 1.0.194(사용자 2026-12-28): 분할 여는 아이콘(SS_Button_Window, 층 241000)은 앱이 띄울 수 있는 가장 높은 층(221000)보다 위라
     * 팝업 위로 튀어나와 보였다. 층으로는 이길 수 없으니 팝업이 떠 있는 동안만 버튼을 숨기고 닫으면 바로 돌려놓는다.
     */
    private volatile boolean popupOwnsEdge;
    private static final String POPUP_EDGE_PREF = "popup_hid_split_button";

    /** 재생 팝업·경로 창·공조·퀵 시트가 열리거나 닫힐 때 부른다(메인 스레드). */
    static void syncPopupEdge() {
        NavBarService s = activeService;
        if (s != null) s.updatePopupEdge();
    }

    private void updatePopupEdge() {
        boolean own = !sessionEnded && attached && !PopupGuardService.callActive
            && (sheet != null || panel != null || ClimateSheetService.coversSplitButton() || QuickSheetService.isShown());
        if (own == popupOwnsEdge) return;
        popupOwnsEdge = own;
        Log.i(TAG, "popup owns split button=" + own);
        // 앱이 팝업을 띄운 채 죽어도 다음 지도 진입에서 버튼을 되살리도록 적어 둔다.
        if (own) getSharedPreferences(POPUP_EDGE_PREF, MODE_PRIVATE).edit().putBoolean("on", true).apply();
        if (own || !attached || sessionEnded) {
            queueStockButtons();
        } else {   // 퀵 → 공조처럼 팝업을 갈아탈 때 버튼이 그 사이 깜빡이지 않게 잠깐 뒤에 돌려놓는다
            stockStateHandler.removeCallbacks(syncStockButtons);
            stockStateHandler.postDelayed(syncStockButtons, 180);
        }
    }

    /** 지난번에 팝업을 띄운 채 앱이 죽었으면 숨긴 채 남은 순정 분할 버튼을 되살린다. */
    private void recoverPopupEdge() {
        if (popupOwnsEdge || !getSharedPreferences(POPUP_EDGE_PREF, MODE_PRIVATE).getBoolean("on", false)) return;
        stockStateHandler.post(new Runnable() {
            @Override public void run() {
                if (!popupOwnsEdge) splitBtnOff = true;   // 아래 동기화가 다른 숨김 이유가 없을 때만 다시 켠다
            }
        });
        queueStockButtons();
    }
    private final Runnable syncStockButtons = new Runnable() {
        @Override public void run() {
            // 닫힌 분할에서 이미 addBtnOffScreen 으로 숨겨 둔 동안엔 팝업 때문에 한 번 더 끄지 않는다(복원 짝이 어긋나지 않게)
            final boolean closedHidden = hideStockHandle && !cachedSplit && splitOpenRequestedAt == 0;
            final boolean hideBtn = hideStockSplitButton || railOwnsEdge || (popupOwnsEdge && !closedHidden);
            if (hideStockHandle && !cachedSplit && splitOpenRequestedAt == 0) {
                if (!stockButtonHidden || (++splitBtnPollSkip >= 3 && Boolean.TRUE.equals(split("isSplitButtonOn", new Class<?>[0])))) {
                    splitBtnPollSkip = 0;
                    stockButtonHidden = Boolean.TRUE.equals(split("addBtnOffScreen", new Class<?>[] {String.class}, NAVI_SCREEN));
                }
                if (!hideBtn && splitBtnOff) splitBtnOff = false;
            } else {
                if (stockButtonHidden) {
                    if (hideBtn) {
                        // 1.0.162: removeBtnOffScreen 전에 requestSplitButton(false) 를 먼저 호출해 1프레임 깜빡임 방지
                        split("requestSplitButton", new Class<?>[] {boolean.class}, false);
                    }
                    stockButtonHidden = false;
                    splitBtnPollSkip = 0;
                    split("removeBtnOffScreen", new Class<?>[] {String.class}, NAVI_SCREEN);
                    // removeBtnOffScreen 직후 순정이 SS_Button_Window 를 다시 켜므로 아래에서 requestSplitButton(false) 를 반드시 재실행
                    splitBtnOff = false;
                }
                if (!hideStockHandle && !hideBtn && splitBtnOff) {
                    splitBtnOff = false;
                    split("requestSplitButton", new Class<?>[] {boolean.class}, true);
                }
            }
            if (!popupOwnsEdge && getSharedPreferences(POPUP_EDGE_PREF, MODE_PRIVATE).getBoolean("on", false)) {
                getSharedPreferences(POPUP_EDGE_PREF, MODE_PRIVATE).edit().remove("on").apply();
            }
            if (hideBtn) {
                if (!splitBtnOff || (++splitBtnCheck >= 3 && Boolean.TRUE.equals(split("isSplitButtonOn", new Class<?>[0])))) {
                    splitBtnCheck = 0;
                    splitBtnOff = Boolean.TRUE.equals(split("requestSplitButton", new Class<?>[] {boolean.class}, false));
                }
            }
        }
    };

    private final Runnable forceHideStockSplitButton = new Runnable() {
        @Override public void run() {
            if (sessionEnded || !hideStockSplitButton) return;
            splitBtnCheck = 0;
            splitBtnOff = Boolean.TRUE.equals(split("requestSplitButton", new Class<?>[] {boolean.class}, false));
        }
    };

    private final Runnable forceHideStockHandle = new Runnable() {
        @Override public void run() {
            if (sessionEnded || !hideStockHandle || cachedSplit) return;
            stockButtonHidden = Boolean.TRUE.equals(split("addBtnOffScreen", new Class<?>[] {String.class}, NAVI_SCREEN));
            splitBtnPollSkip = 0;
            if (Boolean.TRUE.equals(split("isSplitButtonOn", new Class<?>[0]))) {
                split("requestSplitButton", new Class<?>[] {boolean.class}, false);
            }
        }
    };

    private void queueStockButtons() {
        stockStateHandler.removeCallbacks(syncStockButtons);
        stockStateHandler.post(syncStockButtons);
    }

    private void syncSplitButton(boolean hide) {
        if (!hide && !hideStockSplitButton) return;
        hideStockSplitButton = hide;
        queueStockButtons();
    }

    private void setStockHandleHidden(boolean hide) {
        if (!hide && !hideStockHandle) return;
        hideStockHandle = hide;
        queueStockButtons();
    }

    /**
     * 1.0.15(사용자 요청 2026-12-11): 순정 지도에서도 퀵 컨트롤. ccNC 처럼 지도 위쪽 가운데(순정 시계 칸 위)에 짧은 손잡이를 두고,
     * 아래로 당기거나 누르면 테마 홈을 퀵 컨트롤이 열린 채 띄운다(HomeActivity EXTRA_OPEN_QUICK). 닫으면 지도로 돌아간다.
     * 퀵 컨트롤 화면은 홈 웹 안에 있어(조작·편집·상태 연동이 많음) 따로 창을 만들지 않았다.
     * 하위 화면·검색 중엔 분할 손잡이와 같이 숨기고, 좌표 찍기·시트·패널이 떠 있는 동안도 숨긴다(순정 위쪽 주소 칸을 가리지 않게).
     */
    // 1.0.16(사용자 요청 2026-12-11 "퀵가이드 버튼은 없애"): 손잡이는 그리지 않는 투명 띠. 위쪽 가장자리에서 아래로 쓸 때만 연다(누르기는 무시).
    private static final int QC_PULL_WIDTH = 480, QC_PULL_HEIGHT = 30;
    private View qcPull;
    private boolean qcPullAttached, qcPullSplit;

    private void syncQcPull(boolean want, boolean split) {
        boolean show = want && attached && !exitingToHome && pickUntil == 0 && currentPickMask.isEmpty()
            && sheet == null && panel == null;
        if (!show) {
            removeQcPull();
            return;
        }
        if (qcPullAttached && qcPullSplit == split) return;
        removeQcPull();
        if (qcPull == null) qcPull = new QcPullView(this);
        Point size = new Point();
        realDisplaySize(size);
        float scale = size.x / (float) REFERENCE_WIDTH;
        int pullX = Math.round((split ? 400 : 720) * scale);
        int pullW = Math.round((split ? 800 : QC_PULL_WIDTH) * scale);
        WindowManager.LayoutParams params = new WindowManager.LayoutParams(
            pullW, Math.round(QC_PULL_HEIGHT * scale), WindowManager.LayoutParams.TYPE_PHONE,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.LEFT;
        // 1.0.131: 분할 중에도 지도 가운데(640)와 화면 상단 중앙(960) 모두에서 퀵 컨트롤 아래로 당기기 인식(분할창 1280 왼쪽).
        params.x = pullX;
        params.y = 0;
        params.setTitle("K8HomeQuickPull");
        try {
            windows.addView(qcPull, params);
            qcPullAttached = true;
            qcPullSplit = split;
        } catch (RuntimeException failure) {
            Log.w(TAG, "Quick control pull unavailable", failure);
        }
    }

    private void removeQcPull() {
        if (!qcPullAttached) return;
        qcPullAttached = false;
        try {
            windows.removeViewImmediate(qcPull);
        } catch (RuntimeException ignored) { }
    }

    private void openQuickFromMap() {
        if (sessionEnded || exitingToHome) return;
        if (ThemePrefs.touchBeep(this)) UiBeep.play(this);
        Log.i(TAG, "quick pull -> direct quick sheet over map");
        QuickSheetService.open(this);
    }

    static boolean isSessionAlive() {
        NavBarService svc = activeService;
        return svc != null && !svc.sessionEnded;
    }

    static boolean currentSplitState() {
        NavBarService svc = activeService;
        return svc != null && svc.cachedSplit;
    }

    static void toggleSplitFromQuick() {
        final NavBarService svc = activeService;
        if (svc == null) return;
        svc.handler.post(new Runnable() {
            @Override public void run() {
                if (svc.sessionEnded || svc.splitRequestBusy) return;
                boolean open = svc.splitScreenOn();
                if (!open) {
                    svc.openOurSplitThen(new Runnable() {
                        @Override public void run() {
                            if (!svc.sessionEnded && !svc.exitingToHome && !svc.searchSuspended && !svc.chromeHiddenForVoice
                                    && !isNaviSubScreen(svc.naviScreen) && !svc.exslSubScreen
                                    && (svc.splitPanel != null || !ownSplitPanel()) && !svc.splitClosePending) svc.changeSplitScreen(true);
                        }
                    });
                } else {
                    svc.beginOwnSplitClose();
                }
                QuickSheetService.notifySplitChanged(!open);
            }
        });
    }

    /** 지도 위쪽 가장자리의 투명 띠: 아래로 18px 넘게 쓸면 퀵 컨트롤을 지도 위에 바로 연다. */
    private final class QcPullView extends View {
        private final android.graphics.Paint paint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.RectF rect = new android.graphics.RectF();
        private float downX, downY;
        private boolean pressed, fired;

        QcPullView(Context context) { super(context); }

        @Override protected void onDraw(android.graphics.Canvas canvas) {
            // 투명: 보이는 단추 없음(사용자 요청). 쓸어내리기만 받는다.
        }

        @Override public boolean onTouchEvent(MotionEvent event) {
            float s = getWidth() / (float) (qcPullSplit ? 800 : QC_PULL_WIDTH);   // 분할 때 띠 폭 800 → 당김 거리 기준은 화면 배율 그대로
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = event.getRawX();
                    downY = event.getRawY();
                    fired = false;
                    pressed = true;
                    invalidate();
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    float dx = event.getRawX() - downX, dy = event.getRawY() - downY;
                    if (!fired && dy > 18 * s && dy > Math.abs(dx)) {
                        fired = true;
                        openQuickFromMap();
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP: {
                    pressed = false;
                    invalidate();
                    return true;
                }
                case MotionEvent.ACTION_CANCEL:
                    pressed = false;
                    invalidate();
                    return true;
                default:
                    return true;
            }
        }
    }

    private void removeSplitHandleViewOnly() {
        if (!skinAttached) return;
        skinAttached = false;
        try {
            windows.removeViewImmediate(skin);
        } catch (RuntimeException ignored) { }
    }

    private void detachSplitHandleOnly() {
        setStockHandleHidden(false);
        removeSplitHandleViewOnly();
    }

    private void detachSkin() {
        removeQcPull();
        detachSplitHandleOnly();
    }

    /** 순정 지도 화면이면 TRUE, 다른 화면이면 FALSE, 아직 모르면(연결 전) null. */
    /** 순정 지도 화면이면 TRUE, 다른 화면이면 FALSE, 모르면(연결 전·조회 실패) null. 실패를 FALSE 로 보면 하단바가 떨어졌다. */
    private Boolean mapViewQuery() {
        IBinder binder = navi;
        if (binder == null) return null;
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(NAVI_DESCRIPTOR);
            if (!binder.transact(NAVI_IS_MAP_VIEW, data, reply, 0)) return null;
            reply.readException();
            return reply.readInt() != 0;
        } catch (RemoteException | RuntimeException failure) {
            return null;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    /** 1.0.142: 내비 상태 서비스 연결이 실패한 뒤 다시 시도할 수 있는 시각(elapsedRealtime). */
    private long naviBindRetryAt;

    private void ensureMapViewConnection() {
        if (naviBound) return;
        long now = SystemClock.elapsedRealtime();
        if (now < naviBindRetryAt) return;
        try {
            naviBound = bindService(new Intent().setComponent(new ComponentName(StockNavigation.PACKAGE,
                StockNavigation.PACKAGE + ".InterfaceService")), naviConnection, BIND_AUTO_CREATE);
        } catch (SecurityException failure) {
            Log.w(TAG, "Navigation state service refused", failure);
        }
        if (!naviBound) {
            // 1.0.142(렉·누수 점검): bindService 가 false 여도 연결 객체는 등록돼 남는다(Android 문서: 실패해도 unbindService).
            // 전엔 해제하지 않아 서비스 종료 때 ServiceConnectionLeaked 가 났고, 내비가 재시작·업데이트 중이면
            // 하단바 감시(0.4초)마다 UI 스레드에서 다시 bindService 를 불렀다. 해제하고 5초 뒤에 다시 본다.
            try { unbindService(naviConnection); } catch (RuntimeException ignored) { }
            naviBindRetryAt = now + 5000L;
        }
    }

    private WebView createWebView() {
        return createWebView(false);
    }

    private WebView createWebView(boolean forSplitPanel) {
        WebView view = new WebView(this);
        WebSettings settings = view.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setTextZoom(100);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setAllowFileAccessFromFileURLs(false);
        settings.setAllowUniversalAccessFromFileURLs(false);
        settings.setBlockNetworkLoads(true);
        view.setVerticalScrollBarEnabled(false);
        view.setHorizontalScrollBarEnabled(false);
        view.addJavascriptInterface(new Bridge(forSplitPanel ? view : null), "K8NavBar");
        return view;
    }

    private static final class StaticBarBridge {
        @JavascriptInterface public void beep() {
            NavBarService svc = activeService;
            if (svc != null) svc.tapBeep();
        }

        @JavascriptInterface public void action(final String action) {
            final NavBarService svc = activeService;
            if (svc == null || action == null) return;
            svc.handler.post(new Runnable() {
                @Override public void run() { svc.dispatchBarAction(action); }
            });
        }
    }

    /** 1.0.10: 하단바 단추 터치 효과음(순정 비프음, 테마 '터치 효과음' 설정을 따름). JS 스레드에서 불려도 됨. */
    void tapBeep() {
        if (ThemePrefs.touchBeep(this)) UiBeep.play(this);
    }

    private void dispatchBarAction(String action) {
        if (guideBusy || pickBusy || SystemClock.uptimeMillis() < guideQuietUntil) {
            Log.i(TAG, "ignored during guide tap: " + action);
            return;
        }
        Trace.act("하단바", action);
        if (!sessionEnded && attached && mapInFront()) handle(action);
    }

    private final class Bridge {
        private final WebView source;

        Bridge(WebView source) { this.source = source; }

        @JavascriptInterface public void beep() { tapBeep(); }

        @JavascriptInterface public void action(final String action) {
            handler.post(new Runnable() {
                @Override public void run() {
                    if (action == null) return;
                    Trace.act("분할·시트", action);
                    if ("split-close".equals(action)) {
                        // 분할 칸 왼쪽 끝 손잡이 누름·오른쪽 밀기: 순정 ▶ 대신 전체 화면으로(사용자 요청 2026-12-01)
                        // 순정 분할이 닫히기 전에 우리 칸을 먼저 떼면 순정 화면이 잠깐 비친다(실차 test103) →
                        // 우리 칸으로 덮어 둔 채 순정에 닫기 요청 후 onChangeOnOff(false)+140ms(안전 480ms)에 뗀다.
                        if (source == null || source != splitPanel || sessionEnded || splitRequestBusy) return;
                        beginOwnSplitClose();
                        return;
                    }
                    if ("split-ready".equals(action) && source != null && source == splitParked) {
                        splitParkedReady = true;   // 미리 불러 둔 칸: 붙일 때 바로 곡 정보를 넣는다
                        scheduleParkedSplitMount();
                        return;
                    }
                    if (action.startsWith("split-pagename:")) {   // 1.0.24: 손으로 넘긴 마지막 페이지(이름)를 기억
                        if (source != null && source == splitPanel && !sessionEnded) {
                            String name = action.substring("split-pagename:".length());
                            if (name.matches("album|lyrics|hybrid|weather|mydrive|vehicle|mediabridge")) {
                                ThemePrefs.of(NavBarService.this).edit().putString("split-page-name", name).apply();
                            }
                        }
                        return;
                    }
                    if (action.startsWith("mydrive-tap:")) {
                        if (source != null && source == splitPanel && splitReady && !sessionEnded && splitMyDrive != null) {
                            splitMyDrive.tap(action.substring("mydrive-tap:".length()));
                        }
                        return;
                    }
                    if (action.startsWith("split-entering:mediabridge:")) {
                        if (source == null || source != splitPanel || sessionEnded || !splitReady) return;
                        if (!emuSplitPinned && (!attached || !mapInFront())) return;
                        String rest = action.substring("split-entering:mediabridge:".length());
                        int colon = rest.indexOf(':');
                        int dir = 1;
                        float rem = 1f;
                        try {
                            dir = Integer.parseInt(colon >= 0 ? rest.substring(0, colon) : rest);
                            if (colon >= 0) rem = Float.parseFloat(rest.substring(colon + 1));
                        } catch (NumberFormatException ignored) { }
                        beginExternalSplitEnter(dir, rem);
                        return;
                    }
                    if ("split-ready".equals(action) || action.startsWith("split-page:")) {
                        // split-ready 는 한 번만 오므로 앞 화면 조건으로 버리면 칸이 영영 빈 채로 남는다(검수 2026-12-01)
                        if (source == null || source != splitPanel || sessionEnded) return;
                        if (!"split-ready".equals(action) && !emuSplitPinned && (!attached || !mapInFront())) return;
                        if ("split-ready".equals(action)) {
                            if (splitReady) return;
                            sendSplitInitial();
                        } else if (splitReady) {
                            String page = action.substring("split-page:".length());
                            if (splitRestorePage != null) {
                                splitRestoreSeen = page;
                                if (!page.equals(splitRestorePage)) return;
                            }
                            applySplitPage(page);
                        }
                        return;
                    }
                    if ("open-weather".equals(action)) {   // 1.0.19: 지도 분할 화면 날씨 페이지를 누름
                        if (source != null && source == splitPanel && splitReady && !sessionEnded) StockApps.openWeather(NavBarService.this);
                        return;
                    }
                    if ("sheet-lyrics:1".equals(action) || "sheet-lyrics:0".equals(action)) {
                        if (source == sheet && sheetReady && attached && !sessionEnded) {
                            sheetLyricsOpen = "sheet-lyrics:1".equals(action) && ThemePrefs.lyrics(NavBarService.this);
                            refreshLyrics();
                        }
                        return;
                    }
                    if (action.startsWith("sheet-effect:")) {
                        if (source != null && source == sheet && sheetReady && !sessionEnded && attached && mapInFront()
                                && action.length() == 14) {
                            setSheetEffect(action.charAt(13) - '0');
                        }
                        return;
                    }
                    if (source != null && source == sheet && !sheetReady) return;
                    if (source != null && source != sheet && (source != splitPanel || !splitReady
                            || (!"previous".equals(action) && !"play".equals(action) && !"next".equals(action))
                            || !splitScreenOn())) return;
                    // 길안내 목록 버튼 탭 중에는 도우미의 탭이 하단바(미디어 칸)로 들어올 수 있다 → 무시(실차 2026-11-23).
                    if (guideBusy || pickBusy || SystemClock.uptimeMillis() < guideQuietUntil) {
                        Log.i(TAG, "ignored during guide tap: " + action);
                        return;
                    }
                    if (!sessionEnded && attached && mapInFront()) handle(action);
                }
            });
        }
    }

    private final Runnable refreshMedia = new Runnable() {
        @Override public void run() {
            if (sessionEnded) return;
            Log.i("K8Media", "navbar widget refresh request src=" + media.source + " owner=" + StockMedia.modeOwner());
            final Context app = getApplicationContext();
            MediaWork.HANDLER.post(new Runnable() {
                @Override public void run() {
                    if (!sessionEnded) {
                        try { app.sendBroadcast(new Intent(StockMedia.REQUEST)); } catch (RuntimeException ignored) { }
                    }
                }
            });
        }
    };
    private final Runnable refreshMediaSecond = new Runnable() {
        @Override public void run() { refreshMedia.run(); }
    };

    // 1.0.7: 순정 내비가 메뉴 방송을 무시하면(이 차 내비 판에서 안 받으면) 예전처럼 테마 앱 목록을 열고, 이번 실행 동안은 바로 그쪽으로.
    private static final long NAVI_MENU_CHECK_MS = 1500;
    private static boolean naviMenuUnsupported;
    private long naviMenuAt;
    private final Runnable naviMenuCheck = new Runnable() {
        @Override public void run() {
            if (naviMenuAt == 0) return;
            naviMenuAt = 0;
            if (!attached || isNaviSubScreen(naviScreen) || !mapInFront() || sessionEnded || exitingToHome) return;
            Log.w(TAG, "stock navi menu did not open in " + NAVI_MENU_CHECK_MS + "ms: fall back to theme apps");
            naviMenuOpenedAt = 0;
            naviMenuUnsupported = true;
            handle("menu");
        }
    };

    private void handle(String action) {
        if (exitingToHome) return;
        if (action.length() == 5 && action.startsWith("pick") && action.charAt(4) >= '1' && action.charAt(4) <= '7') {
            pressPick(action.charAt(4) - '0');
            return;
        }
        if ("pick-close".equals(action)) { showPick(""); return; }
        if ("climate-sheet".equals(action)) {   // test66/1.0.181: 미디어 칸 밖에서 위로 쓸면 시트·공조 팝업(설정 토글 반영)
            if (ThemePrefs.climateSwipe(this)) ClimateSheetService.open(this);
            return;
        }
        if ("menu".equals(action) && attached && mapInFront() && !quickMenuUnsupported) {
            // 1.0.13(사용자 요청 2026-12-11): ≡ = 순정 지도 하단 '메뉴' 단추와 같게(지도 위 빠른 메뉴: 경로 탐색·주변 정보·위치 저장·
            // 내 차 위치 공유·주변 교통정보·화면 끄기). 전체 화면 '검색/경로'(Menu_Main) 가 아니다. 그 단추는 하단바 밑에 있으니
            // 도우미가 대신 누른다(길안내 목록 단추와 같은 방식). 장면이 지도 그대로라 하단바는 붙은 채다.
            tapStockQuickMenu();
            return;
        }
        if ("menu".equals(action) && !naviMenuUnsupported && attached && mapInFront()) {
            // 1.0.7: ccNC 의 ≡ 는 "그 앱의 메뉴 목록"(지도: 재탐색·경로·주변 정보 …), ⌂ 만 홈. 순정 내비 메뉴를 연다.
            // 메뉴는 순정 하위 화면이라 하단바는 늘 하던 대로 떨어졌다가 지도로 돌아오면 다시 붙는다.
            if (StockNavigation.request(this, StockNavigation.MENU)) {
                Log.i(TAG, "menu key -> stock navi menu");
                naviMenuAt = SystemClock.elapsedRealtime();
                naviMenuOpenedAt = naviMenuAt;   // 1.0.10: 순정 메뉴에서 "<" 로 테마 홈에 떨어지면 지도로 되돌린다(HomeActivity)
                handler.removeCallbacks(naviMenuCheck);
                handler.postDelayed(naviMenuCheck, NAVI_MENU_CHECK_MS);
                triggerNaviStateCheck(300);
                triggerNaviStateCheck(800);
                return;
            }
        }
        if ("home".equals(action) || "menu".equals(action) || "quick".equals(action)) {
            naviMenuOpenedAt = 0;
            // 홈 화면이 첫 프레임을 그릴 때까지 하단바 스트립만 유지한 뒤 크로스페이드해 순정 하단바 노출·조기 소멸을 막는다(test165).
            suppressRestartUntil = SystemClock.elapsedRealtime() + 1500;
            boolean opened = false;
            try {
                Intent go = new Intent(this, com.android.launcher3.view.Launcher.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    .putExtra(HomeActivity.EXTRA_OPEN_APPS, "menu".equals(action))
                    .putExtra(HomeActivity.EXTRA_OPEN_QUICK, "quick".equals(action));
                startActivity(go, HomeActivity.homeTransitionOptions(this));
                opened = true;
            } catch (RuntimeException failure) {
                Log.w(TAG, "Theme home unavailable", failure);
            }
            if (opened) beginExitToHome(HOME_HANDOFF_MAX_MS);
            else endSession();
        } else if ("back".equals(action)) {
            boolean wasPick = pickUntil != 0 || !currentPickMask.isEmpty();
            if (wasPick) showPick("");
            // 뒤로가기 버튼으로 하단바 세션을 종료(숨김)하지 않고 유지한다.
            if (sheet != null) {
                sheet.evaluateJavascript("window.K8Sheet && window.K8Sheet.close()", null);
            } else if (panel != null) {
                dismissPanel();
            } else if (wasPick || Boolean.FALSE.equals(cachedMapView)) {
                actionWork.submit("back", new Runnable() {
                    @Override public void run() {
                        if (!sessionEnded) MediaKeys.sendBack();
                    }
                });
                if (wasPick) triggerNaviStateCheck(250);
            }
        } else if ("search".equals(action)) {
            searchOpenedAt = SystemClock.elapsedRealtime();   // 순정 검색에서 "<" 로 테마 홈에 떨어지면 지도로 되돌린다(HomeActivity)
            searchSuspended = true;
            searchSince = SystemClock.elapsedRealtime();
            sawOtherScreen = false;
            entryDeadline = SystemClock.elapsedRealtime() + ENTRY_TIMEOUT_MS;
            detach();
            StockNavigation.request(this, StockNavigation.SEARCH);
        } else if ("cancel".equals(action) && !cancelPending && route.snapshot().active) {
            if (StockNavigation.cancelRoute(this)) {
                cancelPending = true;
                handler.postDelayed(cancelFallback, 2200);
            } else {
                suppressRestartUntil = SystemClock.elapsedRealtime() + 5000;
                endSession();
            }
        } else if ("media".equals(action)) {
            if (io.github.k8home.bridge.net.CarBridgeService.currentWifiAudio() != null) {
                openThemeMediaBridge();
            } else if (StockMedia.hasPlayerSheet(media.source)) {
                openSheet();
            } else {
                openThemeMedia();
            }
        } else if ("sheet-close".equals(action)) {
            closeSheet();
        } else if ("media-page".equals(action)) {   // 시트의 ≡: 테마 미디어 화면으로
            suppressRestartUntil = SystemClock.elapsedRealtime() + 1500;
            closeSheet();
            openThemeMedia();
        } else if ("usb-album".equals(action)) {    // USB 시트 ⑪ 앨범아트 탭 -> 해당 곡의 앨범 목록으로 이동
            suppressRestartUntil = SystemClock.elapsedRealtime() + 1500;
            closeSheet();
            openThemeUsbAlbum();
        } else if ("usb-shuffle".equals(action)) {
            UsbMusicClient.get(this).toggleShuffle(new Runnable() {
                @Override public void run() { pushSheet(); }
            });
        } else if ("usb-repeat".equals(action)) {
            UsbMusicClient.get(this).toggleRepeat(new Runnable() {
                @Override public void run() { pushSheet(); }
            });
        } else if ("usb-like".equals(action)) {
            toggleUsbLike();
        } else if ("usb-hide".equals(action)) {
            UsbMusicClient.get(this).hideCurrentTrack(new Runnable() {
                @Override public void run() {
                    sendBroadcast(new Intent(StockMedia.REQUEST));
                    pushSheet();
                }
            });
        } else if (action != null && action.startsWith("usb-seek:")) {
            try {
                int ms = Integer.parseInt(action.substring("usb-seek:".length()));
                if (ms >= 0) {
                    UsbMusicClient.get(this).seekTo(ms, new Runnable() {
                        @Override public void run() { pushSheet(); }
                    });
                }
            } catch (NumberFormatException ignored) { }
        } else if ("route-details".equals(action) && route.snapshot().active) {
            // 1.0.259: 1.5x 밀도(1920×720)에서 .summary(남은 거리·도착 예정)가 하단에서 잘리지 않도록 창 높이를 166→224px로 보정.
            togglePanel(ROUTE_PAGE, 460, 224);
        } else if ("route-close".equals(action)) {
            dismissPanel();
        } else if ("media-player".equals(action)) {
            if (StockApps.openPlayer(this, media.source)) {
                suppressRestartUntil = SystemClock.elapsedRealtime() + 1500;
                endSession();
            } else toast("순정 미디어 화면을 열 수 없습니다.");
        } else if ("play".equals(action) || "previous".equals(action) || "next".equals(action)) {
            io.github.k8home.bridge.net.CarBridgeService.WifiAudioMedia wa =
                io.github.k8home.bridge.net.CarBridgeService.currentWifiAudio();
            io.github.k8home.bridge.net.CarBridgeContract.Actions ba =
                wa != null ? io.github.k8home.bridge.net.CarBridgeService.getLocalActions() : null;
            if (ba != null) {
                if ("previous".equals(action)) {
                    if (pageReady && attached) web.evaluateJavascript("window.K8Motion && K8Motion.hint(true)", null);
                    ba.sendControl("prev", wa.pkg, 0L);
                } else if ("next".equals(action)) {
                    if (pageReady && attached) web.evaluateJavascript("window.K8Motion && K8Motion.hint(false)", null);
                    ba.sendControl("next", wa.pkg, 0L);
                } else {
                    ba.sendControl("toggle", wa.pkg, 0L);
                }
                return;
            }
            int key = "previous".equals(action) ? KeyEvent.KEYCODE_MEDIA_PREVIOUS
                : "next".equals(action) ? KeyEvent.KEYCODE_MEDIA_NEXT : KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE;
            // 분할 칸·재생 시트의 곡 넘김도 지도 하단바와 같은 방향으로.
            if (pageReady && attached && key != KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
                web.evaluateJavascript("window.K8Motion && K8Motion.hint(" + "previous".equals(action) + ")", null);
            transport.play(media.source, key);
            // 멜론·지니: 누른 상태를 하단바·시트·분할 칸에 바로 보이고, 0.7초 뒤 위젯 다시 받기로 실제 상태에 맞춘다(test98)
            StockMedia hinted = media.withPlayHint();
            if (hinted != media) {
                splitPosition = currentSplitPosition();
                splitPositionAt = SystemClock.elapsedRealtime();
                media = hinted;
                pushMedia();
            }
            handler.removeCallbacks(refreshMedia);
            handler.removeCallbacks(refreshMediaSecond);
            handler.postDelayed(refreshMedia, 500);
            if (StockMedia.needsWidgetRefresh(media.source) || StockMedia.needsWidgetRefresh(StockMedia.modeOwner())) {
                handler.postDelayed(refreshMediaSecond, 1600);
            }
        }
    }

    /** Opens the theme media screen for the source that is playing. Falls back to the stock player. */
    private void openThemeMediaBridge() {
        suppressRestartUntil = SystemClock.elapsedRealtime() + 1500;
        boolean opened = false;
        try {
            Intent go = new Intent(this, com.android.launcher3.view.Launcher.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(HomeActivity.EXTRA_OPEN_MEDIA_BRIDGE, true);
            startActivity(go, HomeActivity.directTransitionOptions(this, false));
            opened = true;
        } catch (RuntimeException failure) {
            Log.w(TAG, "Theme media bridge unavailable", failure);
        }
        if (opened) beginExitToHome(HOME_HANDOFF_MAX_MS);
    }

    private void openThemeMedia() {
        suppressRestartUntil = SystemClock.elapsedRealtime() + 1500;
        boolean opened = false;
        try {
            Intent go = new Intent(this, com.android.launcher3.view.Launcher.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(HomeActivity.EXTRA_OPEN_MEDIA, true)
                .putExtra(HomeActivity.EXTRA_OPEN_MEDIA_SOURCE, media.source);
            startActivity(go, HomeActivity.directTransitionOptions(this, false));
            opened = true;
        } catch (RuntimeException failure) {
            Log.w(TAG, "Theme media screen unavailable", failure);
        }
        if (opened) {
            beginExitToHome(HOME_HANDOFF_MAX_MS);
        } else {
            endSession();
            if (!StockApps.openPlayer(this, media.source)) toast("미디어 화면을 열 수 없습니다.");
        }
    }

    /** USB 시트 ⑪ 앨범아트 탭: HomeActivity 의 USB 음악 -> 해당 앨범 드릴다운 목록으로 바로 연다. */
    private void openThemeUsbAlbum() {
        suppressRestartUntil = SystemClock.elapsedRealtime() + 1500;
        boolean opened = false;
        try {
            Intent go = new Intent(this, com.android.launcher3.view.Launcher.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(HomeActivity.EXTRA_OPEN_MEDIA, true)
                .putExtra(HomeActivity.EXTRA_OPEN_MEDIA_SOURCE, "usb")
                .putExtra(HomeActivity.EXTRA_OPEN_USB_ALBUM_KEY, media.usbAlbumId > 0 ? String.valueOf(media.usbAlbumId) : "")
                .putExtra(HomeActivity.EXTRA_OPEN_USB_ALBUM_NAME, !media.usbAlbum.isEmpty() ? media.usbAlbum : sheetAlbum);
            startActivity(go, HomeActivity.directTransitionOptions(this, false));
            opened = true;
        } catch (RuntimeException failure) {
            Log.w(TAG, "Theme USB album screen unavailable", failure);
        }
        if (opened) beginExitToHome(HOME_HANDOFF_MAX_MS);
        else endSession();
    }

    private void togglePanel(final String page, int width, int height) {
        if (windows == null || !attached) return;
        if (page.equals(panelPage)) {
            dismissPanel();
            return;
        }
        dismissPanel();
        closeSheet();
        ClimateSheetService.closeIfShown();
        QuickSheetService.closeIfShown();
        Point size = new Point();
        realDisplaySize(size);
        float scaleX = size.x / (float) REFERENCE_WIDTH;
        float scaleY = size.y / (float) REFERENCE_HEIGHT;
        float panelScale = Math.max(scaleX, scaleY);
        final WebView view = createWebView();
        view.setBackgroundColor(0xff202225);
        view.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView view, String url) {
                return true;
            }

            @Override public void onPageFinished(WebView loaded, String url) {
                if (panel != loaded || !page.equals(url)) return;
                loaded.evaluateJavascript(langScript(ThemePrefs.language(NavBarService.this)), null);
                lastRoutePanelScript = "";
                pushRoute();
            }
        });
        int pw = Math.min(Math.max(120, size.x - 16), Math.round(width * panelScale));
        int ph = Math.min(Math.max(80, size.y - Math.round((ROW_HEIGHT + 16) * scaleY)), Math.round(height * scaleY));
        WindowManager.LayoutParams params = new WindowManager.LayoutParams(
            pw, ph, WindowManager.LayoutParams.TYPE_SYSTEM_ERROR,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.OPAQUE);
        params.gravity = Gravity.BOTTOM | Gravity.RIGHT;
        params.y = Math.round((ROW_HEIGHT + 8) * scaleY);
        params.x = Math.round(8 * scaleX);
        params.setTitle("K8HomeRoutePanel");
        try {
            windows.addView(view, params);
            OverlayCoordinator.onWindowAttached(OverlayCoordinator.P3_USER_MODAL);
            panel = view;
            panelPage = page;
            updatePopupEdge();
            removeQcPull();
            removeSplitHandleViewOnly();
            view.loadUrl(page);
        } catch (RuntimeException failure) {
            if (panel == view) dismissPanel();
            else {
                view.removeJavascriptInterface("K8NavBar");
                view.destroy();
            }
            Log.w(TAG, "Navigation panel unavailable", failure);
        }
    }

    /** ccNC 재생 상세를 지도 위로 밑에서 올린다(블루투스·USB). 위 62px 은 지도가 보이게 비운 투명 창. */
    private void openSheet() {
        if (windows == null || !attached || sheet != null || sessionEnded || exitingToHome || !mapInFront()) {
            Log.i(TAG, "media sheet skipped attached=" + attached + " open=" + (sheet != null) + " ended=" + sessionEnded
                + " exiting=" + exitingToHome + " map=" + mapInFront());
            return;
        }
        dismissPanel();
        ClimateSheetService.closeIfShown();
        QuickSheetService.closeIfShown();
        Point size = new Point();
        realDisplaySize(size);
        final WebView view = createWebView(true);
        view.setBackgroundColor(0);
        view.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView view, String url) {
                return true;
            }

            @Override public void onPageFinished(WebView loaded, String url) {
                if (sheet != loaded) return;
                sheetReady = true;
                loaded.evaluateJavascript(langScript(ThemePrefs.language(NavBarService.this)), null);
                sheetMediaScript = null;
                sheetCover = null;   // 새 시트: 표지도 다시 보낸다
                sheetExtras = null;
                sheetUser = Integer.MIN_VALUE;
                sheetEffectAt = 0;
                sheetEffectSource = "";
                sheetDevice = "";
                sheetDeviceAt = 0;
                pushSheet();
            }
        });
        WindowManager.LayoutParams params = new WindowManager.LayoutParams(
            size.x, Math.round(size.y * (REFERENCE_HEIGHT - SHEET_TOP) / (float) REFERENCE_HEIGHT),
            WindowManager.LayoutParams.TYPE_SYSTEM_ERROR,   // 하단바·분할 칸과 같은 층(공조 팝업은 bringToFront 로 늘 위)
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                // 서비스가 붙인 창은 이 깃발이 없으면 CPU 로 그려 올라오는 움직임이 뚝뚝 끊긴다(활동 창만 기본 GPU).
                | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED, PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.BOTTOM | Gravity.LEFT;
        params.setTitle("K8HomeMediaSheet");
        try {
            windows.addView(view, params);
            OverlayCoordinator.onWindowAttached(OverlayCoordinator.P4_CHROME_BAR);
            sheet = view;
            sheetParams = params;
            updatePopupEdge();
            sheetReady = false;
            Log.i(TAG, "media sheet open src=" + media.source);
            setSplitHiddenForSheet(true);
            removeQcPull();
            removeSplitHandleViewOnly();
            syncGuide(route != null && route.snapshot().active);
            if (phone == null) {
                phone = new StockPhone(this, new Runnable() {
                    @Override public void run() { pushSheet(); }
                });
            }
            phone.start();
            UsbMusicClient.get(this).setClientActive("navbar", true, "usb".equals(media.source));
            view.loadUrl(SHEET_PAGE);
        } catch (RuntimeException failure) {
            if (sheet == view) closeSheet();
            else {
                view.removeJavascriptInterface("K8NavBar");
                view.destroy();
            }
            Log.w(TAG, "Media sheet unavailable", failure);
            openThemeMedia();
        }
    }

    private void closeSheet() {
        sheetLyricsOpen = false;
        if (!splitLyricsOpen) albumKey = "";
        if (phone != null) phone.stop();
        if (sheet == null) return;
        WebView view = sheet;
        sheet = null;
        sheetReady = false;
        updatePopupEdge();
        try {
            windows.removeViewImmediate(view);
        } catch (IllegalArgumentException ignored) { }
        view.removeJavascriptInterface("K8NavBar");
        view.destroy();
        setSplitHiddenForSheet(false);
        UsbMusicClient.get(this).setClientActive("navbar", attached || splitPanel != null, "usb".equals(media.source));
        syncGuide(route != null && route.snapshot().active);
    }

    /** 1.0.168: 재생 시트(상단 62px 투명) 표시 중 우리 분할 칸(y=0)이 위로 삐져나오지 않도록 잠시 투명·터치 통과로 숨긴다. */
    private void setSplitHiddenForSheet(boolean hide) {
        if (windows == null || splitPanel == null || !(splitPanel.getLayoutParams() instanceof WindowManager.LayoutParams)) return;
        WindowManager.LayoutParams sp = (WindowManager.LayoutParams) splitPanel.getLayoutParams();
        if (hide) {
            sp.alpha = 0f;
            sp.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        } else if (!chromeHiddenForVoice && !exitingToHome && attached) {
            sp.alpha = (entryFadePending || entryRunning) && rowParams != null ? rowParams.alpha : 1f;
            sp.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        } else {
            return;
        }
        try { windows.updateViewLayout(splitPanel, sp); } catch (RuntimeException ignored) { }
        setExternalSplitHidden(hide || chromeHiddenForVoice || sheet != null);
    }

    private void openSplitPanel() {
        Point size = new Point();
        realDisplaySize(size);
        int left = splitLeftPx(size.x);
        WindowManager.LayoutParams params = splitPanelParams(size, false);

        if (splitParked != null) {
            final WebView parked = splitParked;
            boolean ready = splitParkedReady;
            boolean mounted = splitParkedMounted;
            handler.removeCallbacks(mountParkedSplit);
            handler.removeCallbacks(releaseHiddenSplit);
            splitParked = null;
            splitParkedReady = false;
            splitParkedMounted = false;
            try {
                parked.onResume();
                if (mounted) windows.updateViewLayout(parked, params);   // 투명 → 보이게(표면·타일 유지, 다시 그리기 거의 없음)
                else windows.addView(parked, params);
                OverlayCoordinator.onWindowAttached(OverlayCoordinator.P5_CONTENT_SPLIT);
                splitPanel = parked;
                Log.i(TAG, "Split panel attached (kept page, ready=" + ready + ", mounted=" + mounted + ")");
                guideExpanded = false;
                syncGuide(route != null && route.snapshot().active);
                syncClimateRail();
                syncNavBarSideClimate(true);
                if (ready) sendSplitInitial();
                return;
            } catch (RuntimeException failure) {
                Log.w(TAG, "Split panel re-attach failed", failure);
                if (mounted) {
                    try { windows.removeViewImmediate(parked); } catch (RuntimeException ignored) { }
                }
                destroySplitView(parked);   // 아래에서 새로 만든다
            }
        }
        final WebView view = newSplitView();
        try {
            windows.addView(view, params);
            OverlayCoordinator.onWindowAttached(OverlayCoordinator.P5_CONTENT_SPLIT);
            splitPanel = view;
            guideExpanded = false;
            syncGuide(route != null && route.snapshot().active);
            syncClimateRail();
            syncNavBarSideClimate(true);
            Log.i(TAG, "Split panel attached: stock split open, x=" + left + " y=0 "
                + params.width + "x" + params.height);
            view.loadUrl(SPLIT_PAGE);
        } catch (RuntimeException failure) {
            splitPanelFailed = true;
            Log.w(TAG, splitPanel == view ? "Split panel loadUrl failed" : "Split panel addView failed", failure);
            if (splitPanel == view) closeSplitPanel("page load failed");
            else destroySplitView(view);
            return;
        }
        handler.postDelayed(new Runnable() {
            @Override public void run() {
                if (splitPanel != view) return;
                int[] location = new int[2];
                view.getLocationOnScreen(location);
                Log.i(TAG, "Split panel isShown=" + view.isShown() + " windowVisibility="
                    + view.getWindowVisibility() + " location=" + location[0] + "," + location[1]);
            }
        }, 1000);
    }

    /** 분할 칸 창 배치. parked=true 면 같은 자리·크기에 투명(보이지 않게)으로 두고 터치를 받지 않는다. */
    private WindowManager.LayoutParams splitPanelParams(Point size, boolean parked) {
        int left = splitLeftPx(size.x);
        int width = splitPanelWidthPx(size.x);
        WindowManager.LayoutParams params = new WindowManager.LayoutParams(
            width, Math.round(size.y * (REFERENCE_HEIGHT - ROW_HEIGHT) / (float) REFERENCE_HEIGHT),   // 하단바 창(94px, 위 끝에 진행 막대)과 안 겹치게
            // 순정 분할 창(com.mobis.splitscreen.right)은 OEM 종류 2045 로 층 21(211000)이라 TYPE_PHONE(층 3)은 그 밑에 깔려
            // 안 보였다(실차 2026-12-01 dumpsys window). 앱 권한(SYSTEM_ALERT_WINDOW)으로 그 위에 갈 수 있는 건 TYPE_SYSTEM_ERROR 뿐.
            // 순정 ▶ 닫기 단추(2026, 층 24)·헤즈업은 여전히 위. 후방 카메라(2035, 층 20)보다 위라 후진 방송에서 바로 닫는다(REARVIEW_ON).
            WindowManager.LayoutParams.TYPE_SYSTEM_ERROR,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED, PixelFormat.OPAQUE);
        params.gravity = Gravity.TOP | Gravity.LEFT;
        params.x = left;
        params.setTitle("K8HomeSplitPanel");
        if (!parked && (chromeHiddenForVoice || sheet != null)) {
            params.alpha = 0f;
            params.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        } else if (!parked && (entryFadePending || entryRunning) && rowParams != null) {
            params.alpha = rowParams.alpha;
        }
        if (parked) {
            // TYPE_SYSTEM_ERROR 는 FLAG_LAYOUT_NO_LIMITS 가 안 먹어 화면 밖으로 못 뺀다(에뮬레이터 dumpsys: x=1928 이 1280 으로 당겨짐).
            // 같은 자리·크기에서 창 투명도 0 + 터치 통과로 숨긴다. SurfaceFlinger 는 투명도 0 층을 합성하지 않는다.
            params.alpha = 0f;
            params.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        }
        return params;
    }

    private void closeSplitPanel(String reason) {
        boolean keepStockSuppressed = "left navi".equals(reason)
            || (attached && mapInFront() && ownSplitPanel()
                && !PopupGuardService.isCallActiveRecent(this, RECENT_STATE_MS)
                && ("stock split closed".equals(reason) || "own split close settled".equals(reason)));
        if (!keepStockSuppressed) syncSplitButton(false);   // 내비 이탈 완료·통화 양보 등에서 순정 ▶ 복원
        WebView view = splitPanel;
        if (view == null) return;
        boolean wasReady = splitReady;
        splitPanel = null;
        splitReady = false;
        splitInstantReveal = false;
        splitRestorePage = null;
        splitWebHeld = false;
        splitLyricsOpen = false;
        lastSplitWeatherSig = null;
        lastSplitHybridSig = null;
        lastSplitVehicleSig = null;
        if (splitHybrid != null) splitHybrid.stop();
        stopSplitWeather();
        stopSplitVehicle();
        stopSplitMyDrive();
        dropExternalSplit();
        if (!sheetLyricsOpen) albumKey = "";
        // 세션이 이어지거나 홈 복귀 웜 스탠바이(15초)면 페이지를 버리지 않고 보관한다(재진입 시 0ms 복원). 오류·하드 종료는 버린다.
        boolean keep = (!sessionEnded || "warm standby".equals(reason)) && wasReady && !reason.startsWith("page load failed")
            && !"session ended".equals(reason) && !"service destroyed".equals(reason)
            && splitParked == null;
        // 1.0.119: 하단바가 붙어 있는 동안은 창을 떼지 않고 투명하게만 숨긴다(다시 열 때 첫 그리기 정지 방지).
        boolean mount = keep && attached && windows != null;
        boolean moved = false;
        if (mount) {
            try {
                Point size = new Point();
                realDisplaySize(size);
                windows.updateViewLayout(view, splitPanelParams(size, true));
                moved = true;
            } catch (RuntimeException failure) {
                Log.w(TAG, "Split panel park-hidden failed", failure);
            }
        }
        if (!moved) {
            try {
                windows.removeViewImmediate(view);
            } catch (RuntimeException failure) {
                Log.w(TAG, "Split panel removeView failed", failure);
            }
        }
        if (keep) {
            view.evaluateJavascript("window.K8Split && K8Split.park()", null);
            view.onPause();   // 보관 중엔 그리기·애니메이션을 멈춘다
            splitParked = view;
            splitParkedReady = true;
            splitParkedMounted = moved;
            if (moved) {
                handler.removeCallbacks(releaseHiddenSplit);
                handler.postDelayed(releaseHiddenSplit, HIDDEN_SPLIT_KEEP_MS);
            }
        } else {
            destroySplitView(view);
        }
        Log.i(TAG, "Split panel detached: " + reason + (keep ? (moved ? " (kept hidden)" : " (kept)") : ""));
        guideExpanded = false;
        syncGuide(route != null && route.snapshot().active);
        syncClimateRail();
        syncNavBarSideClimate(true);
    }

    /** 분할 칸 웹뷰(페이지는 안 불러옴). prewarm 시 0x0 으로 로드돼 scale=1.0 비율이 깨지지 않도록 실제 분할 크기로 미리 배치한다. */
    private WebView newSplitView() {
        final WebView view = createWebView(true);
        view.setBackgroundColor(barNight == 1 ? 0xff1b1a1b : 0xff686765);
        if (windows != null) {
            Point size = new Point();
            realDisplaySize(size);
            if (size.x > 0 && size.y > 0) {
                int w = splitWidthPx(size.x);
                int h = Math.round(size.y * (REFERENCE_HEIGHT - ROW_HEIGHT) / (float) REFERENCE_HEIGHT);
                if (w > 0 && h > 0) {
                    view.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY));
                    view.layout(0, 0, w, h);
                }
            }
        }
        view.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView v, String url) {
                return true;
            }

            @Override public android.webkit.WebResourceResponse shouldInterceptRequest(WebView v, String url) {
                if (url != null && url.startsWith(CoverWork.COVER_URL)) {
                    return CoverWork.serveCover(url);
                }
                if (url != null && url.startsWith(StockRadio.RADIO_LOGO_URL)) {
                    StockRadio r = navRadio != null ? navRadio : (navRadio = new StockRadio(NavBarService.this));
                    byte[] logo = r.logoBytes(url);
                    return logo == null ? null : new android.webkit.WebResourceResponse("image/png", null, new java.io.ByteArrayInputStream(logo));
                }
                return null;
            }

            @Override public void onReceivedError(final WebView failed, int code, String description, String url) {
                if (!SPLIT_PAGE.equals(url)) return;
                if (failed == splitParked) {
                    Log.w(TAG, "Split panel prewarm error " + code + ": " + description);
                    prewarmFails++;
                    handler.post(new Runnable() {
                        @Override public void run() { if (splitParked == failed) dropParkedSplit(); }
                    });
                    return;
                }
                if (failed != splitPanel) return;
                splitPanelFailed = true;
                Log.w(TAG, "Split panel page error " + code + ": " + description);
                handler.post(new Runnable() {   // 웹뷰 자기 콜백 안에서 destroy 하지 않는다
                    @Override public void run() { closeSplitPanel("page load failed"); }
                });
            }
        });
        return view;
    }

    /** 하단바가 붙은 뒤 분할 칸 페이지를 미리 불러 둔다(처음 열 때도 순정 화면이 먼저 안 보이게). */
    private boolean prewarmPending;
    private int prewarmFails;

    private void prewarmSplitPanel() {
        // 1.0.119: 홈에 다녀와 창에서만 떼어 둔 보관 칸은 다시 투명하게 붙여 첫 그리기를 미리 끝낸다.
        if (splitParked != null && splitParkedReady && !splitParkedMounted && splitPanel == null) {
            scheduleParkedSplitMount();
            return;
        }
        // 폴링마다 불려도 예약은 하나만(다시 걸면 영영 안 돈다). 페이지 오류가 3번이면 이번 세션은 미리 불러 두지 않는다.
        if (!ownSplitPanel() || sessionEnded || prewarmPending || prewarmFails >= 3
                || splitParked != null || splitPanel != null || splitPanelFailed) return;
        prewarmPending = true;
        handler.postDelayed(prewarmSplit, 500);   // 내비 진입 직후 분할을 열어도 즉시 예열된 창을 쓰도록 500ms로 단축
    }

    private final Runnable prewarmSplit = new Runnable() {
        @Override public void run() {
            prewarmPending = false;
            if (!ownSplitPanel() || sessionEnded || splitParked != null || splitPanel != null || !attached) return;
            WebView view = newSplitView();
            splitParked = view;
            splitParkedReady = false;
            try {
                view.loadUrl(SPLIT_PAGE);
                Log.i(TAG, "Split panel prewarm");
            } catch (RuntimeException failure) {
                Log.w(TAG, "Split panel prewarm failed", failure);
                dropParkedSplit();
            }
        }
    };

    private void dropParkedSplit() {
        handler.removeCallbacks(prewarmSplit);
        handler.removeCallbacks(mountParkedSplit);
        handler.removeCallbacks(releaseHiddenSplit);
        prewarmPending = false;
        WebView view = splitParked;
        boolean mounted = splitParkedMounted;
        splitParked = null;
        splitParkedReady = false;
        splitParkedMounted = false;
        if (view != null) {
            if (mounted && windows != null) {
                try { windows.removeViewImmediate(view); } catch (RuntimeException ignored) { }
            }
            destroySplitView(view);
        }
    }

    /** 투명하게 붙여 둔 보관 칸을 창에서만 뗀다(웹뷰·페이지는 유지). 하단바가 떨어질 때(홈 복귀 등) 쓴다. */
    private void unmountParkedSplit() {
        handler.removeCallbacks(mountParkedSplit);
        handler.removeCallbacks(releaseHiddenSplit);
        if (splitParked == null || !splitParkedMounted) return;
        splitParkedMounted = false;
        try { windows.removeViewImmediate(splitParked); } catch (RuntimeException ignored) { }
    }

    private static final long PARKED_MOUNT_DELAY_MS = 2500L;
    /**
     * 투명 보관 칸은 그래픽 버퍼를 붙잡는다(에뮬레이터 Ashmem +10~18MB). 다시 여는 일은 대개 닫은 직후라
     * 닫은 뒤(또는 미리 붙인 뒤) 이만큼 안 열면 창에서만 떼어 1.0.118 과 같은 메모리로 돌아간다(웹뷰는 보관).
     */
    private static final long HIDDEN_SPLIT_KEEP_MS = 60000L;

    private final Runnable releaseHiddenSplit = new Runnable() {
        @Override public void run() {
            if (splitParked != null && splitParkedMounted && splitPanel == null) {
                unmountParkedSplit();
                Log.i(TAG, "Split panel hidden window released (idle)");
            }
        }
    };

    /** 미리 불러 둔 칸을 한가할 때 투명하게 붙여 첫 그리기를 미리 끝낸다(처음 열 때도 정지 없게). */
    private long mountScheduledAt;

    private void scheduleParkedSplitMount() {
        if (splitParked == null || splitParkedMounted || !attached || sessionEnded) return;
        long now = SystemClock.uptimeMillis();
        if (now - mountScheduledAt < PARKED_MOUNT_DELAY_MS) return;   // 이미 예약됨(폴링마다 불려도 미뤄지지 않게)
        mountScheduledAt = now;
        handler.removeCallbacks(mountParkedSplit);
        handler.postDelayed(mountParkedSplit, PARKED_MOUNT_DELAY_MS);
    }

    private final Runnable mountParkedSplit = new Runnable() {
        @Override public void run() {
            final WebView view = splitParked;
            if (view == null || splitParkedMounted || !attached || sessionEnded || windows == null || splitPanel != null) return;
            if (panel != null || sheet != null || PopupGuardService.callActive) {   // 다른 창·통화 중이면 조금 더 미룬다
                handler.postDelayed(this, 1000L);
                return;
            }
            try {
                Point size = new Point();
                realDisplaySize(size);
                view.onResume();   // 첫 그리기(타일 올리기)를 끝내도록 잠시 깨운다
                windows.addView(view, splitPanelParams(size, true));
                splitParkedMounted = true;
                Log.i(TAG, "Split panel prewarm mounted hidden");
                handler.removeCallbacks(releaseHiddenSplit);
                handler.postDelayed(releaseHiddenSplit, HIDDEN_SPLIT_KEEP_MS);
                handler.postDelayed(new Runnable() {
                    @Override public void run() {
                        if (splitParked == view && splitParkedMounted) view.onPause();
                    }
                }, 1200L);
            } catch (RuntimeException failure) {
                Log.w(TAG, "Split panel prewarm mount failed", failure);
                splitParkedMounted = false;
            }
        }
    };

    /** 붙인 칸에 지금 곡·표지·가사를 넣는다(split-ready 와 같은 일). */
    private void sendSplitInitial() {
        splitReady = true;
        if (splitPanel != null) {
            splitPanel.setBackgroundColor(barNight == 1 ? 0xff1b1a1b : 0xff686765);
            splitPanel.evaluateJavascript(langScript(ThemePrefs.language(this)), null);
        }
        evalSplit("night(" + (barNight == 1) + ")");
        peekAlbumForOverlayIfNeeded();
        pushSplitMedia();
        evalSplit("coverSearching(" + coverSearching + ")");
        pushSplitCover();
        pushSplitLyrics();
        lastSplitWeatherSig = null;
        lastSplitHybridSig = null;
        lastSplitVehicleSig = null;
        startSplitHybrid();
        startSplitWeather();
        evalSplit("mediaBridgeAvailable(true)");
        pushSplitPages();
        // 1.0.24: 순정 분할을 열 때마다 앨범으로 돌아가지 않고 마지막에 본 페이지로(사용자 요청)
        String lastPage = ThemePrefs.of(this).getString("split-page-name", "album");
        // 별표가 있는 경우에만 마지막 페이지보다 우선한다.
        try {
            String favorite = new JSONObject(getSharedPreferences("display", MODE_PRIVATE)
                    .getString("layout", "{}")).optString("favoriteSplit", "");
            if (!favorite.isEmpty()) lastPage = favorite;
        } catch (org.json.JSONException ignored) { }
        if (!HeadUnitInfo.isK8Vehicle(this) && "mydrive".equals(lastPage)) lastPage = "album";
        splitCurrentPage = lastPage;
        syncSplitExtraSources();
        restoreSplitPage(lastPage);
        boolean instant = splitInstantReveal;
        splitInstantReveal = false;
        evalSplit(instant ? "reveal(true)" : "reveal()");
        revealEntryWhenReady();
    }

    /**
     * 1.0.223: 새 페이지는 목록을 맞추는 동안 기본 앨범을 먼저 보고한다. 그대로 따르면 미디어 브리지 창을 만들었다 없애고
     * 다시 만들게 되므로, 되돌리기가 끝날 때까지는 목표 페이지 보고만 받고 끝난 뒤의 실제 페이지로 맞춘다.
     */
    private void restoreSplitPage(String page) {
        if (splitPanel == null || sessionEnded) return;
        final int seq = ++splitRestoreSeq;
        splitRestorePage = page;
        splitRestoreSeen = null;
        final Runnable done = new Runnable() {
            @Override public void run() {
                if (seq != splitRestoreSeq || splitRestorePage == null) return;
                splitRestorePage = null;
                String seen = splitRestoreSeen;
                splitRestoreSeen = null;
                if (seen != null && splitReady && !sessionEnded && !seen.equals(splitCurrentPage)) applySplitPage(seen);
            }
        };
        splitPanel.evaluateJavascript("window.K8Split.wantPage(" + quote(page) + ");window.K8Split.reportPage()",
            new android.webkit.ValueCallback<String>() {
                // 보고(split-page)는 이 회신보다 먼저 줄에 서 있으므로 한 번 더 뒤로 보내 순서를 지킨다.
                @Override public void onReceiveValue(String ignored) { handler.post(done); }
            });
        handler.postDelayed(done, 1500L);   // 회신이 안 와도 페이지 보고가 계속 막히지 않게
    }

    private void applySplitPage(String page) {
        splitCurrentPage = page;
        splitLyricsOpen = "lyrics".equals(page);   // 1.0.25: 페이지 순서를 바꿀 수 있어 이름으로
        refreshLyrics();
        syncSplitExtraSources();
    }

    private void startSplitHybrid() {
        if (splitHybrid == null) {
            splitHybrid = new StockHybrid(this, new Runnable() {
                @Override public void run() { pushSplitHybrid(); }
            });
        }
        splitHybrid.start();
        pushSplitHybrid();
    }

    private void startSplitWeather() {
        Runnable push = new Runnable() {
            @Override public void run() { pushSplitWeather(); }
        };
        if (splitWeather == null) splitWeather = new StockWeather(this, push);
        if (climateController == null) climateController = ClimateController.get(this);
        splitWeather.start();
        if (!splitClimateSubscribed) {
            splitClimateSubscribed = true;
            climateController.subscribe(ClimateController.SCOPE_WEATHER, splitClimateListener);
        }
        pushSplitWeather();
    }

    private void stopSplitWeather() {
        if (splitWeather != null) splitWeather.stop();
        if (splitClimateSubscribed && climateController != null) {
            splitClimateSubscribed = false;
            climateController.unsubscribe(splitClimateListener);
        }
    }

    private String lastSplitWeatherSig, lastSplitHybridSig, lastSplitVehicleSig;
    private boolean lastSplitHybridAvailable;

    private void pushSplitWeather() {
        if (!splitReady || splitWebHeld || splitWeather == null || climateController == null) return;
        String w = splitWeather.snapshot().toString();
        String c = climateController.latest().toClimateJson().toString();
        String sig = w + "\0" + c;
        if (sig.equals(lastSplitWeatherSig)) return;
        lastSplitWeatherSig = sig;
        evalSplit("weather(" + quote(w) + "," + quote(c) + ")");
    }

    private void pushSplitHybrid() {
        if (!splitReady || splitHybrid == null) return;
        JSONObject snap = splitHybrid.snapshot();
        // 하이브리드 유무는 넘길 수 있는 페이지 목록을 정하므로, 미루는 동안에도 유무가 바뀐 값은 보낸다.
        boolean available = snap.optString("failure", "").isEmpty()
            && (snap.opt("mode") instanceof Number || snap.optBoolean("isEv", false) || snap.optInt("socPercent", -1) >= 0);
        if (splitWebHeld && lastSplitHybridSig != null && available == lastSplitHybridAvailable) return;
        lastSplitHybridAvailable = available;
        String h = snap.toString();
        if (!h.equals(lastSplitHybridSig)) {
            lastSplitHybridSig = h;
            evalSplit("hybrid(" + quote(h) + ")");
        }
        if ("vehicle".equals(splitCurrentPage)) pushSplitVehicle();
    }

    /** 1.0.174: 기본 분할 화면에서 차량 상태·마이 드라이브 페이지가 활성화될 때만 소스를 켜고 이탈 시 즉시 중지한다. */
    private void syncSplitExtraSources() {
        if ("vehicle".equals(splitCurrentPage) && splitPanel != null && splitReady && !sessionEnded) {
            startSplitVehicle();
        } else {
            stopSplitVehicle();
        }
        if ("mydrive".equals(splitCurrentPage) && HeadUnitInfo.isK8Vehicle(this) && splitPanel != null && splitReady && !sessionEnded) {
            startSplitMyDrive();
        } else {
            stopSplitMyDrive();
        }
        syncExternalSplit();
    }

    /** 1.0.220: 논-HMG 자체 분할화면에서 내장 미디어 브리지(스마트폰 음악) 페이지를 동일 프로세스 0-IPC 네이티브 호스트로 표시한다. */
    private void syncExternalSplit() {
        boolean open = splitPanel != null && splitReady && !sessionEnded && !exitingToHome && ownSplitPanel();
        if (!open || !"mediabridge".equals(splitCurrentPage)) {
            // 1.0.223: 칸은 그대로 두고 페이지만 넘겼으면 창을 숨겨 30초 남겨 둔다(되돌아올 때 다시 만들지 않음).
            if (open) keepExternalSplitWarm();
            else dropExternalSplit();
            if (splitWebHeld) {
                splitWebHeld = false;
                pushHeldSplit();
            }
            return;
        }
        handler.removeCallbacks(releaseExternalSplit);
        externalSplitWarm = false;
        externalSplitExiting = false;
        externalSplitDragging = false;
        ensureExternalSplitHost();
        Point size = new Point();
        realDisplaySize(size);
        float sx = size.x / (float) REFERENCE_WIDTH;
        float sy = size.y / (float) REFERENCE_HEIGHT;
        int panelLeft = splitLeftPx(size.x);
        int panelW = splitPanelWidthPx(size.x);
        int panelH = Math.round(size.y * (REFERENCE_HEIGHT - ROW_HEIGHT) / (float) REFERENCE_HEIGHT);
        int padL = Math.round(10f * sx);
        int padR = Math.round(14f * sx);
        int padT = Math.round(14f * sy);
        int padB = Math.round(10f * sy);
        boolean startHidden = chromeHiddenForVoice || sheet != null || resumingStandby;
        if (!startHidden && (entryFadePending || entryRunning) && rowParams != null) {
            externalSplit.setAlpha(rowParams.alpha);
        }
        externalSplit.show(panelLeft + padL, padT,
            Math.max(1, panelW - padL - padR), Math.max(1, panelH - padT - padB),
            barNight == 1, startHidden);
        if (resumingStandby) externalSplit.prepareResume();
        splitWebHeld = externalSplit.isShowing();
    }

    private void ensureExternalSplitHost() {
        if (externalSplit != null) return;
        externalSplit = new io.github.k8home.bridge.ui.BridgeSplitHost(this, windows,
            new io.github.k8home.bridge.ui.BridgeSplitHost.Callbacks() {
                @Override public void onDragPage(float offsetFraction) {
                    if (splitPanel == null || !splitReady || sessionEnded) return;
                    if (!externalSplitDragging) {
                        externalSplitDragging = true;
                        if (splitWebHeld) {
                            splitWebHeld = false;
                            pushHeldSplit();
                        }
                    }
                    evalSplit("bridgeDrag(" + offsetFraction + ")");
                }
                @Override public void onCancelDragPage() {
                    externalSplitDragging = false;
                    if (splitPanel == null || !splitReady || sessionEnded) return;
                    evalSplit("bridgeDragEnd(0)");
                }
                @Override public void onStepPage(int delta) {
                    externalSplitDragging = false;
                    if (splitPanel == null || !splitReady || sessionEnded) return;
                    if (splitWebHeld) {   // 넘어가는 움직임 중에 옛 곡이 보이지 않게 먼저 채운다
                        splitWebHeld = false;
                        pushHeldSplit();
                    }
                    externalSplitExiting = true;
                    evalSplit("bridgeDragEnd(" + delta + ")");
                    if (externalSplit != null) {
                        externalSplit.animateExit(delta, new Runnable() {
                            @Override public void run() {
                                externalSplitExiting = false;
                                keepExternalSplitWarm();
                            }
                        });
                    } else {
                        externalSplitExiting = false;
                    }
                }
                @Override public void onCloseSplit() {
                    if (splitPanel != null && !splitClosePending) beginOwnSplitClose();
                }
                @Override public void onOpenFullBridge() {
                    Intent open = new Intent(NavBarService.this, com.android.launcher3.view.Launcher.class)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP)
                        .putExtra(HomeActivity.EXTRA_OPEN_MEDIA_BRIDGE, true);
                    try { startActivity(open); } catch (RuntimeException ignored) { }
                }
            });
    }

    /** 1.0.241: 다른 분할 페이지에서 미디어 브리지로 슬라이드 진입 시작 시 같은 프레임에 네이티브 카드를 슬라이드인한다. */
    private void beginExternalSplitEnter(int dir, float remFrac) {
        if (splitPanel == null || !splitReady || sessionEnded || exitingToHome || !ownSplitPanel()) return;
        if (chromeHiddenForVoice || sheet != null) return;
        splitCurrentPage = "mediabridge";
        handler.removeCallbacks(releaseExternalSplit);
        externalSplitWarm = false;
        externalSplitExiting = false;
        externalSplitDragging = false;
        ensureExternalSplitHost();
        Point size = new Point();
        realDisplaySize(size);
        float sx = size.x / (float) REFERENCE_WIDTH;
        float sy = size.y / (float) REFERENCE_HEIGHT;
        int panelLeft = splitLeftPx(size.x);
        int panelW = splitPanelWidthPx(size.x);
        int panelH = Math.round(size.y * (REFERENCE_HEIGHT - ROW_HEIGHT) / (float) REFERENCE_HEIGHT);
        int padL = Math.round(10f * sx);
        int padR = Math.round(14f * sx);
        int padT = Math.round(14f * sy);
        int padB = Math.round(10f * sy);
        externalSplit.show(panelLeft + padL, padT,
            Math.max(1, panelW - padL - padR), Math.max(1, panelH - padT - padB),
            barNight == 1, true);
        externalSplit.animateEnter(dir, remFrac);
        splitWebHeld = externalSplit.isShowing();
    }

    /** 1.0.223: 숨겨 남겨 둔 창은 시트·음성·복귀 처리가 끝나도 다시 드러나면 안 된다. */
    private void setExternalSplitHidden(boolean hide) {
        if (externalSplit != null) externalSplit.setHidden(hide || externalSplitWarm);
    }

    private void keepExternalSplitWarm() {
        if (externalSplitExiting && externalSplit != null && externalSplit.isPageAnimating()) return;
        externalSplitExiting = false;
        externalSplitDragging = false;
        if (externalSplit == null || !externalSplit.isShowing() || externalSplitWarm) return;
        externalSplitWarm = true;
        externalSplit.setHidden(true);
        handler.removeCallbacks(releaseExternalSplit);
        handler.postDelayed(releaseExternalSplit, EXTERNAL_SPLIT_WARM_MS);
    }

    private void dropExternalSplit() {
        handler.removeCallbacks(releaseExternalSplit);
        externalSplitWarm = false;
        externalSplitExiting = false;
        externalSplitDragging = false;
        if (externalSplit != null) externalSplit.hide();
    }

    /** 미디어 브리지가 덮고 있는 동안 미룬 값을 지금 상태로 한 번에 넣는다. */
    private void pushHeldSplit() {
        pushSplitMedia();
        evalSplit("coverSearching(" + coverSearching + ")");
        pushSplitCover();
        pushSplitLyrics();
        pushSplitHybrid();
        pushSplitWeather();
    }

    private void startSplitVehicle() {
        if (splitBody == null) {
            splitBody = new StockBody(this, new Runnable() {
                @Override public void run() { pushSplitVehicle(); }
            });
        }
        splitBody.start();
        pushSplitVehicle();
    }

    private void stopSplitVehicle() {
        if (splitBody != null) splitBody.stop();
        lastSplitVehicleSig = null;
    }

    private void pushSplitVehicle() {
        if (!splitReady || splitBody == null) return;
        JSONObject o = splitBody.snapshot();
        try {
            if (isEmulator() && !o.optBoolean("conn", false)) {
                o = new JSONObject("{\"conn\":true,\"door\":[0,0,0,0],\"trunk\":0,\"hood\":0,"
                    + "\"win\":[0,0,0,0],\"sunroof\":0,\"park\":1,"
                    + "\"lamp\":[1,0,1,0,0,0],\"tail\":1,\"brake\":0,\"tpms\":[35,35,34,34],\"tpmsWarn\":[0,0,0,0],"
                    + "\"fuel\":62,\"trip\":28.4,\"odo\":12345,\"tmin\":42,"
                    + "\"hy\":{\"ready\":1,\"mode\":2,\"totalRange\":540,\"avgFuel\":158}}");
            } else if (splitHybrid != null) {
                JSONObject hy = splitHybrid.snapshot();
                if (hy != null) {
                    JSONObject pick = new JSONObject();
                    if (hy.has("mode")) pick.put("mode", hy.opt("mode"));
                    if (hy.has("ready")) pick.put("ready", hy.opt("ready"));
                    if (hy.has("totalRange")) pick.put("totalRange", hy.opt("totalRange"));
                    if (hy.has("avgFuel")) pick.put("avgFuel", hy.opt("avgFuel"));
                    if (hy.has("socPercent")) pick.put("socPercent", hy.opt("socPercent"));
                    if (hy.has("evRange")) pick.put("evRange", hy.opt("evRange"));
                    if (hy.has("rangeUnit")) pick.put("rangeUnit", hy.opt("rangeUnit"));
                    if (hy.has("isEv")) pick.put("isEv", hy.opt("isEv"));
                    if (hy.has("chargeState")) pick.put("chargeState", hy.opt("chargeState"));
                    if (hy.has("chargeRemMin")) pick.put("chargeRemMin", hy.opt("chargeRemMin"));
                    o.put("hy", pick);
                }
            }
        } catch (org.json.JSONException ignored) { }
        String v = o.toString();
        if (v.equals(lastSplitVehicleSig)) return;
        lastSplitVehicleSig = v;
        evalSplit("vehicle(" + quote(v) + ")");
    }

    private void startSplitMyDrive() {
        if (splitMyDrive == null) {
            splitMyDrive = new MyDriveSplitClient(isEmulator(), new MyDriveSplitClient.Listener() {
                @Override public void onMyDriveJson(String json) {
                    if (splitReady && !sessionEnded) evalSplit("mydrive(" + quote(json) + ")");
                }
            });
        }
        splitMyDrive.start();
    }

    private void stopSplitMyDrive() {
        if (splitMyDrive != null) splitMyDrive.stop();
    }

    static final long SPLIT_OPEN_GRACE_MS = 1500;
    static final long SPLIT_CLOSE_GRACE_MS = 1500;

    /**
     * 1.0.142: 사용자가 열 때(손잡이·퀵 컨트롤). 보관 칸이 창에서 떨어져 있으면(60초 넘게 안 엶) 투명하게 먼저 붙여 첫 그리기를
     * 끝낸 뒤 칸·공조바·하단바 비율을 같은 메시지에서 함께 보이고, 45ms 뒤 순정 분할을 연다(stockRequest).
     * 전엔 칸을 바로 붙여 웹뷰 첫 그리기(0.3~1초 UI 정지) 동안 공조바 밀기·하단바 애니메이션이 끊기고 칸이 늦게 채워졌다.
     */
    private void openOurSplitThen(final Runnable stockRequest) {
        final WebView v = splitParked;
        if (ownSplitPanel() && attached && splitPanel == null && panel == null && sheet == null && !searchSuspended
                && v != null && splitParkedReady && !splitParkedMounted && windows != null) {
            handler.removeCallbacks(mountParkedSplit);
            try {
                Point size = new Point();
                windows.getDefaultDisplay().getRealSize(size);
                v.onResume();
                windows.addView(v, splitPanelParams(size, true));
                splitParkedMounted = true;
                final long t0 = SystemClock.uptimeMillis();
                whenDrawn(v, 260L, new Runnable() {
                    @Override public void run() {
                        if (sessionEnded || exitingToHome || !attached || searchSuspended || chromeHiddenForVoice
                                || isNaviSubScreen(naviScreen) || exslSubScreen
                                || PopupGuardService.isCallActive(NavBarService.this)
                                || splitParked != v || splitPanel != null) return;
                        Log.i(TAG, "chrome: split prepared in " + (SystemClock.uptimeMillis() - t0) + "ms, show together");
                        openOurSplitFirst();
                        handler.postDelayed(stockRequest, 45);
                    }
                });
                return;
            } catch (RuntimeException failure) {
                Log.w(TAG, "split prepare mount failed", failure);
                splitParkedMounted = false;
            }
        }
        final boolean freshPanel = (splitParked == null);
        openOurSplitFirst();
        handler.postDelayed(stockRequest, freshPanel ? 65 : 45);
    }

    /** 창이 처음 그려진 다음 프레임에 한 번 부른다(늦어도 maxMs). */
    private void whenDrawn(final View view, long maxMs, final Runnable action) {
        final boolean[] done = {false};
        final Runnable once = new Runnable() {
            @Override public void run() {
                if (done[0]) return;
                done[0] = true;
                action.run();
            }
        };
        final android.view.ViewTreeObserver.OnDrawListener[] holder = new android.view.ViewTreeObserver.OnDrawListener[1];
        holder[0] = new android.view.ViewTreeObserver.OnDrawListener() {
            @Override public void onDraw() {
                handler.post(new Runnable() {   // 그리는 중에는 목록에서 빼지 않는다(4.4 는 ArrayList 순회)
                    @Override public void run() {
                        try { view.getViewTreeObserver().removeOnDrawListener(holder[0]); } catch (RuntimeException ignored) { }
                        handler.postDelayed(once, 16L);
                    }
                });
            }
        };
        try {
            view.getViewTreeObserver().addOnDrawListener(holder[0]);
        } catch (RuntimeException unavailable) {
            handler.post(once);
            return;
        }
        handler.postDelayed(once, maxMs);
    }

    /** 우리 손잡이로 열 때: 순정 분할을 켜기 전에 우리 칸을 먼저 붙인다(순정 화면이 먼저 안 보이게, 하단바는 창 교체 없이 유지). */
    private void openOurSplitFirst() {
        if (!SPLIT_PANEL || !attached || splitPanel != null || panel != null || sheet != null || searchSuspended) return;
        if (!ownSplitPanel()) {
            // 확장은 순정 창에서 열린다. 요청 시점에 바만 먼저 줄이지 않고 실제 열림 신호에 맞춘다.
            handler.removeCallbacks(deferredSplitClose);
            splitClosePending = false;
            splitCloseRequestedAt = 0;
            splitOpenRequestedAt = SystemClock.elapsedRealtime();
            return;
        }
        handler.removeCallbacks(deferredSplitClose);
        splitClosePending = false;
        splitCloseRequestedAt = 0;
        splitOpenRequestedAt = SystemClock.elapsedRealtime();
        openSplitPanel();
        syncSplitButton(true);
    }

    /** 순정 분할 켜짐/꺼짐 알림을 받아 폴링(0.4초)을 기다리지 않고 바로 맞춘다. */
    private void listenStockSplit(final boolean on) {
        stockStateHandler.post(new Runnable() {
            @Override public void run() { updateStockSplitListener(on); }
        });
    }

    /** 순정 SplitListener.onChangeOnOff 알림(아무 스레드). 1.0.27: 에뮬레이터 가짜 관리자도 여기로 보낸다. */
    private void onStockSplitOnOff(final boolean splitOn) {
        handler.post(new Runnable() {
            @Override public void run() {
                if (sessionEnded || exitingToHome) return;
                if (standbyMounted) {
                    if (!splitOn && SystemClock.elapsedRealtime() - sessionStartedAt < SPLIT_ENTRY_GRACE_MS
                            && Boolean.TRUE.equals(cachedUserSplit)) {
                        return;
                    }
                    splitStateRevision++;
                    cachedSplit = splitOn;
                    return;
                }
                if (splitOn && SystemClock.elapsedRealtime() - splitCloseRequestedAt < SPLIT_CLOSE_GRACE_MS) return;
                if (splitOn == cachedSplit && !splitClosePending && (splitOn || splitOpenRequestedAt == 0)) return;
                if (!splitOn && cachedSplit && !ownSplitPanel() && !splitClosePending
                        && voiceHold.holdsSplit(SystemClock.elapsedRealtime())) {
                    // 1.0.142: 음성 결과 화면 때 순정 분할이 잠깐 비키는 것(음성이 끝나면 순정이 다시 연다): 상태를 그대로 둔다.
                    Log.i(TAG, "stock split off during voice: keep split state");
                    return;
                }
                splitStateRevision++;
                cachedSplit = splitOn;
                if (splitOn) refreshHmgRail();
                handler.removeCallbacks(raiseOverStockSplit);
                if (splitOn) handler.postDelayed(raiseOverStockSplit, 300);
                QuickSheetService.notifySplitChanged(splitOn);
                Log.i(TAG, "stock split on=" + splitOn);
                boolean callEndGrace = callEndedAt > 0 && SystemClock.elapsedRealtime() - callEndedAt < CALL_END_SPLIT_GRACE_MS;
                if (splitOn && attached && mapInFront() && !splitPickHidden && ownSplitPanel()
                        && !isNaviSubScreen(naviScreen) && !exslSubScreen && !searchSuspended && !chromeHiddenForVoice
                        && panel == null && sheet == null && !callEndGrace
                        && !PopupGuardService.isCallActive(NavBarService.this)) {
                    openOurSplitFirst();
                    // 순정 분할이 열리며 SS_Button_Window(▶) 를 다시 켤 수 있어 +80ms, +220ms, +450ms 에 재차 억제
                    stockStateHandler.postDelayed(forceHideStockSplitButton, 80);
                    stockStateHandler.postDelayed(forceHideStockSplitButton, 220);
                    stockStateHandler.postDelayed(forceHideStockSplitButton, 450);
                } else if (splitOn && PopupGuardService.isCallActive(NavBarService.this)) {
                    stockStateHandler.removeCallbacks(forceHideStockSplitButton);
            stockStateHandler.removeCallbacks(forceHideStockHandle);
                    splitOpenRequestedAt = 0;
                    if (splitPanel != null) closeSplitPanel("call active");
                } else if (!splitOn) {
                    splitOpenRequestedAt = 0;
                    if (splitClosePending && splitPanel != null) {
                        // 1.0.162: 순정 분할 닫기 시작 알림 수신 후 슬라이드아웃 완료(+340ms) 뒤에 우리 칸을 떼어 순정 분할바/패널 비침 차단
                        handler.removeCallbacks(deferredSplitClose);
                        handler.postDelayed(deferredSplitClose, 340);
                    } else {
                        splitClosePending = false;
                        splitCloseRequestedAt = 0;
                        closeSplitPanel("stock split closed");
                    }
                }
                syncGuide(route != null && route.snapshot().active);
                syncClimateRail();
                syncNavBarSideClimate(true);
                syncCallBanner();
                pollNow();
            }
        });
    }

    static void emuStockSplitChanged(boolean on) {
        NavBarService service = activeService;
        if (service != null && isEmulator()) service.onStockSplitOnOff(on);
    }

    private void updateStockSplitListener(boolean on) {
        Object manager = MediaKeys.splitScreenManager(this);
        if (manager == null) return;
        try {
            Class<?> type = Class.forName("com.hkmc.split.manager.SplitScreenManager$SplitListener", true,
                manager.getClass().getClassLoader());
            if (on && splitListener == null) {
                splitListener = java.lang.reflect.Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type},
                    new java.lang.reflect.InvocationHandler() {
                        @Override public Object invoke(Object proxy, java.lang.reflect.Method method, Object[] args) {
                            String name = method.getName();
                            if ("onChangeOnOff".equals(name)) {
                                onStockSplitOnOff(args != null && args.length > 0 && Boolean.TRUE.equals(args[0]));
                                return null;
                            }
                            if ("hashCode".equals(name)) return System.identityHashCode(proxy);
                            if ("equals".equals(name)) return args != null && args.length > 0 && proxy == args[0];
                            if ("toString".equals(name)) return "K8SplitListener";
                            return null;
                        }
                    });
                manager.getClass().getMethod("addSplitListener", type).invoke(manager, splitListener);
            } else if (!on && splitListener != null) {
                Object listener = splitListener;
                splitListener = null;
                manager.getClass().getMethod("removeSplitListener", type).invoke(manager, listener);
            }
        } catch (Exception | LinkageError failure) {
            Log.w(TAG, "split listener " + (on ? "add" : "remove") + " failed: " + failure);
            if (on) splitListener = null;
        }
    }

    private void destroySplitView(WebView view) {
        view.removeJavascriptInterface("K8NavBar");
        view.destroy();
    }

    // 1.0.25: 테마 설정 › 분할 화면에서 고른 지도 분할 페이지 순서·켬/끔(display 저장값 navSplit).
    // 설정을 바꾸면 저장값이 바뀌므로, 열려 있는 분할 칸에도 바로 넘긴다(리스너는 약한 참조라 필드로 잡아 둔다).
    private final android.content.SharedPreferences.OnSharedPreferenceChangeListener displayListener =
        new android.content.SharedPreferences.OnSharedPreferenceChangeListener() {
            @Override public void onSharedPreferenceChanged(android.content.SharedPreferences prefs, String key) {
                if ("layout".equals(key)) pushSplitPages();
            }
        };

    private void pushSplitPages() {
        if (!splitReady || sessionEnded) return;
        String pages = "";
        boolean allowMyDrive = HeadUnitInfo.isK8Vehicle(this);
        try {
            JSONArray list = new JSONObject(getSharedPreferences("display", MODE_PRIVATE).getString("layout", "{}"))
                .optJSONArray("navSplit");
            if (list != null) {
                if (!allowMyDrive) {
                    JSONArray filtered = new JSONArray();
                    boolean sawMyDrive = false;
                    for (int i = 0; i < list.length(); i++) {
                        JSONObject item = list.optJSONObject(i);
                        if (item == null) continue;
                        if ("mydrive".equals(item.optString("id"))) {
                            sawMyDrive = true;
                            JSONObject off = new JSONObject();
                            off.put("id", "mydrive");
                            off.put("enabled", false);
                            filtered.put(off);
                        } else {
                            filtered.put(item);
                        }
                    }
                    if (!sawMyDrive) {
                        JSONObject off = new JSONObject();
                        off.put("id", "mydrive");
                        off.put("enabled", false);
                        filtered.put(off);
                    }
                    pages = filtered.toString();
                } else {
                    pages = list.toString();
                }
            } else if (!allowMyDrive) {
                pages = "[{\"id\":\"mydrive\",\"enabled\":false}]";
            }
        } catch (Exception ignored) { }
        evalSplit("pages(" + quote(pages) + ")");
    }

    private void evalSplit(String call) {
        if (splitReady && !sessionEnded) splitPanel.evaluateJavascript("window.K8Split." + call, null);
    }

    private long currentSplitPosition() {
        if (splitPosition < 0 || !Boolean.TRUE.equals(media.playing)) return splitPosition;
        long now = splitPosition + SystemClock.elapsedRealtime() - splitPositionAt;
        return media.duration > 0 ? Math.min(now, media.duration) : now;
    }

    private void pushSplitMedia() {
        if (!splitReady || splitWebHeld) return;
        String albumText = "usb".equals(media.source) && !media.usbAlbum.isEmpty() ? media.usbAlbum : sheetAlbum;
        evalSplit("lyricsEnabled(" + ThemePrefs.lyrics(this) + ");window.K8Split.media(" + quote(media.title) + "," + quote(media.artist) + ","
            + Boolean.TRUE.equals(media.playing) + "," + currentSplitPosition() + "," + media.duration + ","
            + quote(media.source) + "," + quote(albumText) + ")");
    }

    private void pushSplitLyrics() {
        String key = media.title + "\n" + media.artist;
        if (!ThemePrefs.lyrics(this) || !(media.source + "\n" + key).equals(albumKey) || lyricsJson.isEmpty()) return;
        // 1.0.9: 홈 가사 칸에서 바꾼 손 맞춤을 늘 지금 값으로(받아 둔 JSON 에 다시 넣음)
        String json = StockLyrics.withOffset(this, key, lyricsJson);
        if (splitLyricsOpen) evalSplit("lyrics(" + quote(key) + "," + quote(json) + ")");
        if (sheetLyricsOpen && sheet != null && sheetReady) {
            sheet.evaluateJavascript("window.K8Sheet.lyrics(" + quote(key) + "," + quote(json) + ")", null);
        }
    }

    private void refreshLyrics() {
        boolean supported = "bt".equals(media.source) || "usb".equals(media.source)
            || "melon".equals(media.source) || "genie".equals(media.source)
            || "aa".equals(media.source) || "carplay".equals(media.source);
        final String trackKey = media.source + "\n" + media.title + "\n" + media.artist;
        if (!supported || media.title.isEmpty() || media.placeholderTitle) {
            albumKey = "";
            lyricsReqSec = 0;
            sheetAlbum = "";
            sheetAlbumTrackKey = "";
            albumPeekKey = "";
            lyricsJson = "";
            return;
        }
        if (!trackKey.equals(sheetAlbumTrackKey)) {
            sheetAlbum = "usb".equals(media.source) ? media.usbAlbum : "";
            sheetAlbumTrackKey = trackKey;
            albumPeekKey = "";
        }
        peekAlbumForOverlayIfNeeded();
        // 가사 탭이 닫혔거나(페이지 0 복귀) 가사가 꺼져 있어도 같은 곡의 sheetAlbum 은 보존한다.
        if (!ThemePrefs.lyrics(this) || (!splitLyricsOpen && !sheetLyricsOpen)) {
            albumKey = "";
            lyricsReqSec = 0;
            lyricsJson = "";
            return;
        }
        final String key = media.title + "\n" + media.artist;
        final int sec = media.duration > 0 ? (int) (media.duration / 1000) : 0;
        boolean needNewTrack = !trackKey.equals(albumKey);
        boolean needDurRetry = !needNewTrack && lyricsReqSec <= 0 && sec > 0;
        if (needNewTrack || needDurRetry) {
            final String requestKey = trackKey;
            albumKey = requestKey;
            lyricsReqSec = sec;
            if (needNewTrack) lyricsJson = "";
            if (lyrics == null) lyrics = new StockLyrics(this);
            lyrics.request(key, media.title.trim(), media.artist.trim(), sec,
                new StockLyrics.Visibility() {
                    @Override public boolean active() { return !sessionEnded && requestKey.equals(albumKey); }
                }, new StockLyrics.Callback() {
                    @Override public void done(String doneKey, final String json) {
                        handler.post(new Runnable() {
                            @Override public void run() {
                                if (sessionEnded || !ThemePrefs.lyrics(NavBarService.this)
                                        || !requestKey.equals(albumKey)) return;
                                lyricsJson = json;
                                try {
                                    String foundAlbum = new JSONObject(json).optString("album", "").trim();
                                    if (!foundAlbum.isEmpty()) {
                                        sheetAlbum = foundAlbum;
                                        sheetAlbumTrackKey = requestKey;
                                    }
                                } catch (org.json.JSONException ignored) { }
                                pushSheet();
                                pushSplitMedia();
                                pushSplitLyrics();
                            }
                        });
                    }
                });
        } else {
            pushSplitLyrics();
        }
    }

    /** 분할창·재생 시트 표시 중 비-USB 곡의 앨범명이 비어 있으면 로컬 가사 캐시·멜론/지니 순정 DB에서 오프라인 조회한다. */
    private void peekAlbumForOverlayIfNeeded() {
        if (sessionEnded || (splitPanel == null && sheet == null)) return;
        final String src = media.source;
        if (!"bt".equals(src) && !"melon".equals(src) && !"genie".equals(src)
                && !"aa".equals(src) && !"carplay".equals(src)) return;
        if (media.title.isEmpty() || media.placeholderTitle) return;
        final String trackKey = src + "\n" + media.title + "\n" + media.artist;
        if (trackKey.equals(sheetAlbumTrackKey) && !sheetAlbum.isEmpty()) return;
        if (trackKey.equals(albumPeekKey)) return;
        albumPeekKey = trackKey;
        final String title = media.title;
        final String artist = media.artist;
        final int seconds = media.duration > 0 ? (int) (media.duration / 1000) : 0;
        if (lyrics == null) lyrics = new StockLyrics(this);
        final StockLyrics lyricsRef = lyrics;
        actionWork.submit("album-peek", new Runnable() {
            @Override public void run() {
                String album = "";
                if (StockMedia.isStreaming(src)) {
                    int user = sheetUser >= 0 ? sheetUser : HeadUnitInfo.profile(NavBarService.this, new JSONObject());
                    album = StockPlaylist.lookupStreamingAlbumSync(src, user, title, artist);
                }
                if (album.isEmpty()) {
                    album = lyricsRef.peekCachedAlbum(title + "\n" + artist, title, artist, seconds);
                }
                if (album.isEmpty()) return;
                final String found = album;
                handler.post(new Runnable() {
                    @Override public void run() {
                        if (sessionEnded) return;
                        String curKey = media.source + "\n" + media.title + "\n" + media.artist;
                        if (!trackKey.equals(curKey)) return;
                        sheetAlbum = found;
                        sheetAlbumTrackKey = trackKey;
                        pushSplitMedia();
                        pushSheet();
                    }
                });
            }
        });
    }

    private String sheetMediaScript;
    private String sheetCover;   // 재생 시트에 마지막으로 보낸 표지(null = 아직 안 보냄)
    private String sheetExtras;  // 재생 시트에 마지막으로 보낸 오른쪽 열·배지 값(null = 아직 안 보냄)
    // USB 좋아요(test136): 곡(제목·가수·앨범)마다 순정 FavoriteSongManager 에 한 번만 묻고 기억한다. -1 = 모름·숨김.
    private String sheetLikeKey = "";
    private String sheetLikeTitle = "", sheetLikeArtist = "", sheetLikeAlbum = "";
    private int sheetLike = -1;
    private boolean sheetLikeBusy;
    private int sheetUser = Integer.MIN_VALUE;   // 시트를 연 동안의 순정 사용자(0 게스트, 1·2 운전자)
    private long sheetUserAt, sheetEffectAt;      // 사용자·사운드 모드를 마지막으로 읽은 때(pushSheet 는 1초마다 불린다)
    private int sheetEffectIndex = -1;
    private String sheetDevice = "";
    private long sheetDeviceAt;
    private String sheetEffectSource = "";

    private boolean sheetEffectWriting;

    private void setSheetEffect(final int index) {
        if (index < 0 || index > 2 || sheetEffectWriting || index == sheetEffectIndex
                || !media.source.equals(sheetEffectSource)) return;
        if (!ThemePrefs.soundWrite(this)) {
            toast("사운드 직접 변경 스위치가 꺼져 있습니다.");
            return;
        }
        final String mediaSource = media.source;
        final WebView target = sheet;
        sheetEffectWriting = true;
        actionWork.submit("sheet-effect", new Runnable() {
            @Override public void run() {
                int user = HeadUnitInfo.profile(NavBarService.this, new JSONObject());
                final boolean ok = StockSound.setEffectIndex(NavBarService.this, mediaSource, user, index);
                handler.post(new Runnable() {
                    @Override public void run() {
                        sheetEffectWriting = false;
                        if (sheet != target || !sheetReady || !mediaSource.equals(media.source)) return;
                        if (ok) sheetEffectIndex = index;
                        sheetEffectAt = 0;
                        pushSheet();
                        if (!ok) toast("순정 사운드 모드를 변경할 수 없습니다.");
                    }
                });
            }
        });
    }

    private boolean sheetInfoPending;

    private void refreshSheetInfo() {
        if (sheetInfoPending || sheetEffectWriting) return;
        final long now = SystemClock.uptimeMillis();
        final boolean readDevice = phone != null && (sheetDeviceAt == 0 || now - sheetDeviceAt >= 5000);
        final int previousUser = sheetUser;
        final boolean readUser = previousUser == Integer.MIN_VALUE || (previousUser < 0 && now - sheetUserAt >= 30000);
        final String source = media.source;
        final boolean readEffect = readUser || !source.equals(sheetEffectSource)
            || sheetEffectAt == 0 || now - sheetEffectAt >= 2000;
        if (!readDevice && !readEffect) return;
        final WebView target = sheet;
        final StockPhone currentPhone = phone;
        sheetInfoPending = true;
        actionWork.submit("sheet-info", new Runnable() {
            @Override public void run() {
                final int user = readUser ? HeadUnitInfo.profile(NavBarService.this, new JSONObject()) : previousUser;
                final int effect = readEffect ? StockSound.effectIndex(NavBarService.this, source, user) : -1;
                final String device = readDevice ? currentPhone.audioDevices().optString(0, "") : "";
                handler.post(new Runnable() {
                    @Override public void run() {
                        sheetInfoPending = false;
                        if (sheet != target || !sheetReady) return;
                        if (readUser) {
                            sheetUser = user;
                            sheetUserAt = now;
                        }
                        if (readEffect && source.equals(media.source)) {
                            sheetEffectIndex = effect;
                            sheetEffectSource = source;
                            sheetEffectAt = now;
                        }
                        if (readDevice) {
                            sheetDevice = device;
                            sheetDeviceAt = now;
                        }
                        pushSheet();
                    }
                });
            }
        });
    }

    /** 순정 내비 주야간(pushRoute 가 갱신, 1 야간). 재생 팝업 색에 쓴다. */
    private int barNight = -1;

    /** 지금 USB 곡의 좋아요 상태(캐시). 곡이 바뀌면 작업 스레드에서 순정 서비스에 묻고 시트를 다시 보낸다. */
    private int usbLikeFor(String rawTitle, String rawArtist, String rawAlbum) {
        final String title = rawTitle == null ? "" : rawTitle;
        final String artist = rawArtist == null ? "" : rawArtist;
        final String album = rawAlbum == null ? "" : rawAlbum;
        final String key = title.length() + "|" + artist.length() + "|" + title + artist + album;
        if (key.equals(sheetLikeKey)) return sheetLike;
        sheetLikeKey = key;
        sheetLikeTitle = title;
        sheetLikeArtist = artist;
        sheetLikeAlbum = album;
        sheetLike = -1;
        if (title.isEmpty()) return -1;
        final Context app = getApplicationContext();
        MediaWork.HANDLER.post(new Runnable() {
            @Override public void run() {
                final int state = StockFavorite.usbState(app, title, artist, album);
                handler.post(new Runnable() {
                    @Override public void run() {
                        if (!key.equals(sheetLikeKey)) return;
                        sheetLike = state;
                        pushSheet();
                    }
                });
            }
        });
        return -1;
    }

    private void toggleUsbLike() {
        if (!"usb".equals(media.source) || sheetLike < 0 || sheetLikeBusy) return;
        final String key = sheetLikeKey;
        final String title = sheetLikeTitle, artist = sheetLikeArtist, album = sheetLikeAlbum;
        if (title.isEmpty()) return;
        final boolean on = sheetLike != 1;
        final Context app = getApplicationContext();
        sheetLikeBusy = true;
        MediaWork.HANDLER.post(new Runnable() {
            @Override public void run() {
                final int state = StockFavorite.setUsb(app, title, artist, album, on);
                handler.post(new Runnable() {
                    @Override public void run() {
                        sheetLikeBusy = false;
                        if (!key.equals(sheetLikeKey)) return;
                        if (state >= 0) sheetLike = state;
                        else toast("좋아요를 저장하지 못했습니다.");
                        pushSheet();
                    }
                });
            }
        });
    }

    private void pushSheet() {
        if (sheet == null || !sheetReady) return;
        refreshSheetInfo();
        peekAlbumForOverlayIfNeeded();
        boolean isUsb = "usb".equals(media.source);
        String albumText = isUsb && !media.usbAlbum.isEmpty() ? media.usbAlbum : sheetAlbum;
        String device = phone == null ? "" : sheetDevice;
        String mediaKey = media.title + "\0" + media.artist + "\0" + Boolean.TRUE.equals(media.playing) + "\0"
            + media.position + "\0" + media.duration + "\0" + media.source + "\0" + device + "\0"
            + albumText + "\0" + ThemePrefs.lyrics(this) + "\0" + coverSearching + "\0" + barNight
            + "\0" + ClimateSheetService.themeDay();
        boolean mediaChanged = !mediaKey.equals(sheetMediaScript);
        boolean coverChanged = !coverImage.equals(sheetCover);
        if (mediaChanged || coverChanged) {
            StringBuilder js = new StringBuilder();
            if (mediaChanged) {
                js.append("window.K8Sheet.media(").append(quote(media.title)).append(',').append(quote(media.artist)).append(',')
                    .append(Boolean.TRUE.equals(media.playing)).append(',').append(currentSplitPosition()).append(',').append(media.duration).append(',')
                    .append(quote(media.source)).append(',').append(quote(device)).append(',').append(quote(albumText)).append(")")
                    .append(";window.K8Sheet.lyricsEnabled(").append(ThemePrefs.lyrics(this)).append(")")
                    .append(";window.K8Sheet.coverSearching(").append(coverSearching).append(")")
                    .append(";window.K8Sheet.night&&window.K8Sheet.night(").append(barNight == 1).append(")")
                    // 1.0.13: 테마 주간 톤이면 밝은 팝업(테마 재생 상세와 같은 색, 사용자 요청 2026-12-11)
                    .append(";window.K8Sheet.day&&window.K8Sheet.day(").append(ClimateSheetService.themeDay()).append(")");
                sheetMediaScript = mediaKey;
            }
            if (coverChanged) {
                if (js.length() > 0) js.append(';');
                js.append("window.K8Sheet.cover(").append(quote(coverImage)).append(")");
                sheetCover = coverImage;
            }
            sheet.evaluateJavascript(js.toString(), null);
        }
        // 순정 멜론 재생 화면처럼 오른쪽 위 사운드 모드 칸(네모 3개 + 기본·서라운드·커스텀)과 오른쪽 열(랜덤·반복).
        // 멜론·지니는 위젯 방송(filename·artist_name·시간·playstate·표지)밖에 안 내보내 랜덤·반복·좋아요·곡 번호·음질은 모른다
        // (HKMC_MusicStreaming WidgetSender 확인, 2026-12-01) → -1(숨김). USB 는 순정이 랜덤·반복 상태를 보낸다.
        int effect = media.source.equals(sheetEffectSource) ? sheetEffectIndex : -1;
        UsbMusicClient usbClient = UsbMusicClient.get(this);
        String trackOrder = "";
        if (isUsb && usbClient.lastTrackTotal() > 0 && usbClient.lastTrackIndex() > 0) {
            trackOrder = usbClient.lastTrackIndex() + "/" + usbClient.lastTrackTotal();
        }
        String extras = "{\"track\":" + quote(trackOrder) + ",\"shuffle\":" + media.sheetShuffle()
            + ",\"repeat\":" + media.sheetRepeat()
            + ",\"hide\":" + (isUsb ? 1 : -1)
            + ",\"like\":" + (isUsb ? usbLikeFor(media.title, media.artist, media.usbAlbum) : -1)
            + ",\"info\":-1,\"quality\":\"\",\"effect\":"
            + quote(effect == 0 ? "기본" : effect == 1 ? "서라운드" : effect == 2 ? "커스텀" : "")
            + ",\"effectIndex\":" + effect
            + ",\"seekable\":" + isUsb
            + ",\"album\":" + quote(albumText) + "}";
        if (!extras.equals(sheetExtras)) {
            sheet.evaluateJavascript("window.K8Sheet.extras && window.K8Sheet.extras(" + extras + ")", null);
            sheetExtras = extras;
        }
    }

    private void dismissPanel() {
        if (panel == null) return;
        WebView view = panel;
        panel = null;
        panelPage = "";
        updatePopupEdge();
        try {
            windows.removeViewImmediate(view);
        } catch (IllegalArgumentException ignored) { }
        view.removeJavascriptInterface("K8NavBar");
        view.destroy();
        syncGuide(route != null && route.snapshot().active);
    }

    // 순정 내비 지도를 누르면 좌표 찍기 화면이 되고 순정 하단줄에 그 화면 단추가 나온다. 내비가 이를 알려 주지 않아
    // (Navi_Screen_Changed 안 옴, 2026-11-27 차) 하단바 밖을 누르면(다른 앱 창이라 좌표가 0,0) 하단바를 내리고,
    // 좌표 찍기가 저절로 끝나는 시간(실측 15~18초) 뒤 다시 올린다. 테마 자신의 창(손잡이 등)을 누른 건 좌표가 있어 빼낸다.
    static final long PICK_HIDE_MS = 18000;
    private final View.OnTouchListener outsideTouch = new View.OnTouchListener() {
        @Override public boolean onTouch(View v, MotionEvent event) {
            // 분할 화면에선 순정 분할 닫기 단추·왼쪽 지도 누름도 (0,0) 바깥 누름으로 온다: 하단바를 내리지 않는다(검수 2026-12-01)
            if (event.getActionMasked() == MotionEvent.ACTION_OUTSIDE && event.getX() == 0 && event.getY() == 0
                    && attached && mapInFront() && !guideBusy && !pickBusy) {
                noteBarEvent("map touch split=" + (splitPanel != null || cachedSplit) + " trusted=" + naviMonitorTrusted()
                    + " always=" + ThemePrefs.navBarAlways(NavBarService.this));
                if (splitPanel != null || cachedSplit) {
                    // 분할 중(바인더 조회 없이 캐시 사용): 분할 닫기 단추·지도 누름도 (0,0) 으로 온다.
                    // 하단바는 내리지 않고, 도우미 감시가 살아 있을 때만 상태를 물어 좌표 찍기 타일을 띄운다.
                    if (naviMonitorTrusted()) triggerNaviStateCheck(120);   // 한 건만(상태 조회는 0.35초마다 따로 돈다)
                } else if (ThemePrefs.navBarAlways(NavBarService.this)) {
                    // 도우미가 실제 상태를 답할 때만 상태 조회로 처리한다. 도우미 없음("")·늦음·ExSL 아직 못 봄(unknown)은
                    // 예전 방식(화면 확인 → 못 하면 하단바 잠깐 내림)으로: 안 그러면 순정 좌표 찍기 단추가 가린 채 남는다.
                    if (naviMonitorTrusted()) {
                        triggerNaviStateCheck(120);
                    } else {
                        mapTouched();
                    }
                } else {
                    Log.i(TAG, "map touched: hide bar for stock pick mode");
                    hideForStockPick();
                }
            }
            return false;
        }
    };

    private void hideForStockPick() {
        Log.i(TAG, "hide bar for stock pick " + PICK_HIDE_MS + "ms");
        noteBarEvent("hide bar for stock pick (trusted=" + naviMonitorTrusted() + " always=" + ThemePrefs.navBarAlways(this) + ")");
        pickRescanPending = false;
        handler.removeCallbacks(pickRescan);
        resumeAfter = SystemClock.elapsedRealtime() + PICK_HIDE_MS;
        handler.post(new Runnable() { @Override public void run() { if (attached) detach(); } });
    }

    private final Runnable pickRescan = new Runnable() {
        @Override public void run() {
            if (sessionEnded || !attached || !mapInFront() || pickBusy || guideBusy) {
                pickRescanPending = false;
                return;
            }
            if (pickRescanPending) {
                pickRescanPending = false;
                startPickScan(200, false);
            }
        }
    };

    /**
     * 구형 도우미 폴백(항상 표시): 지도를 누르면 도우미가 순정 하단줄에 좌표 찍기 단추가 나왔는지 확인하고,
     * 나왔으면 하단바 가운데에 같은 단추를 띄운다. 도우미가 없거나 화면 구조를 못 읽으면 예전처럼 하단바를 잠깐 내린다.
     */
    private void mapTouched() {
        if (pickUnsupported) { Log.i(TAG, "map touched: pick unsupported, hide bar"); hideForStockPick(); return; }
        if (sheet != null || panel != null) return;   // 우리 시트·패널을 닫는 누름
        if (pickUntil != 0) handler.removeCallbacks(pickEnd);   // 14초 경계 타이머가 새 스캔 결과를 폐기하지 않게
        long now = SystemClock.elapsedRealtime();
        // 스캔 진행 중이거나 500ms 쿨다운 중 터치가 들어오면 버리지 않고 1회 재실행을 예약한다.
        if (pickScanInFlight) {
            pickRescanPending = true;
            return;
        }
        long wait = 500 - (now - pickScanAt);
        if (wait > 0) {
            pickRescanPending = true;
            handler.removeCallbacks(pickRescan);
            handler.postDelayed(pickRescan, wait);
            return;
        }
        pickRescanPending = false;
        handler.removeCallbacks(pickRescan);
        startPickScan(200, false);
    }

    private void startPickScan(final long delayMs, final boolean isRetry) {
        if (sessionEnded || !attached || !mapInFront() || pickBusy || guideBusy || sheet != null || panel != null) return;
        long now = SystemClock.elapsedRealtime();
        pickScanAt = now;
        pickScanInFlight = true;
        final int token = pickToken, scan = ++pickScanSeq;
        final long touchedAt = now;
        final boolean split = splitScreenOn();
        helperActions.execute(new Runnable() {
            @Override public void run() {
                if (delayMs > 0) {
                    try { Thread.sleep(delayMs); } catch (InterruptedException ignored) { }   // 순정 ExSL setScrollMode 기록될 때까지
                }
                if (sessionEnded) {
                    handler.post(new Runnable() {
                        @Override public void run() {
                            if (scan == pickScanSeq) pickScanInFlight = false;
                        }
                    });
                    return;
                }
                final String reply = MediaKeys.scanPickButtons(split);
                handler.post(new Runnable() {
                    @Override public void run() {
                        if (scan == pickScanSeq) pickScanInFlight = false;
                        Log.i(TAG, "pick scan -> " + reply);
                        if (token != pickToken || sessionEnded || !attached || !mapInFront()) {
                            pickRescanPending = false;
                            return;
                        }
                        if ((reply.startsWith("ok ") && reply.length() >= 7)
                                || (reply.startsWith("poi ") && reply.length() >= 8)
                                || (reply.startsWith("poi-scene ") && reply.length() >= 14 && !isNaviSubScreen(naviScreen))) {
                            // 순정 단추는 누른 때부터 15~18초에 사라진다: 누른 때부터 14초만 보인다(검수: 끝난 뒤 엉뚱한 탭)
                            pickUntil = touchedAt + PICK_SHOW_MS;
                            if (pickUntil <= SystemClock.elapsedRealtime()) { pickUntil = 0; return; }
                            boolean isPoi = reply.startsWith("poi ");
                            boolean isPoiScene = reply.startsWith("poi-scene ");
                            String mask = isPoi ? reply.substring(4, 8)
                                : (isPoiScene ? reply.substring(10, 14) : reply.substring(3, 7));
                            // 길안내 중이 아니면 순정 '경유지 추가'(2번째)는 비활성이라 하단바에서도 뺀다(실차 2026-11-30).
                            if (!route.snapshot().active && mask.charAt(1) == '1') {
                                mask = mask.charAt(0) + "0" + mask.substring(2);
                            }
                            String full = (isPoi || isPoiScene)
                                ? (mask.substring(0, 3) + POI_PARKING_SLOT + mask.charAt(3)) : mask;
                            showPick(full);
                            schedulePickEnd();
                        } else if ("none".equals(reply)) {
                            if (pickUntil != 0 || !currentPickMask.isEmpty()) showPick("");   // 좌표 찍기가 끝났거나 아니었다(확대·이동 등)
                            if (!isRetry && !pickRescanPending && scan == pickScanSeq) {
                                // 첫 스캔 결과가 "none"이면 손가락 뗌/드래그 대응으로 450ms 뒤 1회 재스캔
                                final int retryToken = pickToken;
                                final int retryScan = scan;
                                handler.postDelayed(new Runnable() {
                                    @Override public void run() {
                                        if (sessionEnded || !attached || !mapInFront() || pickBusy || guideBusy) return;
                                        if (retryToken != pickToken || retryScan != pickScanSeq || pickScanInFlight) return;
                                        startPickScan(0, true);
                                    }
                                }, 450);
                            }
                        } else if ("sub".equals(reply) || reply.startsWith("sub ") || reply.startsWith("poi-scene ") || "route-sel".equals(reply)) {
                            // 하위 화면: 18초 숨김 대신 떼기만 한다(지도로 돌아오면 바로 다시 붙게, 2026-12-01).
                            if (naviMonitorTrusted()) {   // 상태 감시가 살아 있어야 지도로 돌아온 걸 알고 다시 붙인다
                                exslSubScreen = true;
                                if (attached) detach();
                            } else if (attached) {
                                hideForStockPick();   // 감시가 없으면 예전처럼 잠깐만 내린다(영영 안 붙는 것 방지)
                            }
                        } else if (!isRetry && ("timeout".equals(reply) || "no-ui".equals(reply) || reply.isEmpty())) {
                            // 일시 실패(도우미 늦음·팝업·막 켜지는 중): 바로 숨기지 않고 0.3초 뒤 한 번 더 본다.
                            final int retryToken = pickToken;
                            final int retryScan = scan;
                            handler.postDelayed(new Runnable() {
                                @Override public void run() {
                                    if (sessionEnded || !attached || !mapInFront() || pickBusy || guideBusy) return;
                                    if (retryToken != pickToken || retryScan != pickScanSeq || pickScanInFlight || pickRescanPending) return;
                                    startPickScan(0, true);
                                }
                            }, 300);
                        } else if ("busy".equals(reply) || "not-navi".equals(reply)) {
                            if (pickUntil != 0) schedulePickEnd();
                        } else {
                            // "" 도우미 없음, "timeout" 늦음, "fail" 화면 구조 못 읽음, "no-ui" 팝업 등, "notext" 글자 없는 내비:
                            // 순정 단추를 직접 누르게 예전처럼 잠깐 내린다. 글자 없는 내비·옛 도우미만 이번 세션은 다시 읽지 않는다.
                            // 2026-12-01 사용자 요청(특정 상황 말고는 절대 안 사라지게): 도우미 없음·늦음·화면 못 읽음 같은 일시 실패로는
                            // 하단바를 내리지 않는다(전엔 지도를 누를 때마다 18초 사라졌다). 글자 없는 내비·옛 도우미만 예전처럼 내린다.
                            // "notext" 는 이 차(내비 GL 화면)에선 도우미가 ExSL 을 아직 못 본 일시 상태였다(실차 test112): 세션 내내
                            // 지원 안 함으로 굳히면 지도를 누를 때마다 하단바가 18초 사라졌다. 옛 도우미("bad")만 지원 안 함으로 본다.
                            if ("bad".equals(reply)) {
                                pickUnsupported = true;
                                hideForStockPick();
                            } else if (!isRetry) {
                                Log.i(TAG, "pick scan failed (" + reply + "): retry, keep bar");
                                final int retryToken = pickToken;
                                final int retryScan = scan;
                                handler.postDelayed(new Runnable() {
                                    @Override public void run() {
                                        if (sessionEnded || !attached || !mapInFront() || pickBusy || guideBusy) return;
                                        if (retryToken != pickToken || retryScan != pickScanSeq || pickScanInFlight || pickRescanPending) return;
                                        startPickScan(0, true);
                                    }
                                }, 400);
                            } else {
                                // 일시적 타임아웃·응답 없음으로 하단바를 18초 숨기지 않는다(test107: navBarAlways 유지).
                                Log.i(TAG, "pick scan failed twice (" + reply + "): keep bar");
                            }
                        }
                        if (pickRescanPending && !pickScanInFlight && !sessionEnded && attached && mapInFront()
                                && !pickBusy && !guideBusy) {
                            long wait = Math.max(0, 500 - (SystemClock.elapsedRealtime() - pickScanAt));
                            handler.removeCallbacks(pickRescan);
                            if (wait == 0) {
                                pickRescanPending = false;
                                startPickScan(200, false);
                            } else {
                                handler.postDelayed(pickRescan, wait);
                            }
                        }
                    }
                });
            }
        });
    }

    private final Runnable pickEnd = new Runnable() {
        @Override public void run() {
            if (pickUntil == 0) return;
            if (SystemClock.elapsedRealtime() < pickUntil) { schedulePickEnd(); return; }
            showPick("");
        }
    };

    private void schedulePickEnd() {
        handler.removeCallbacks(pickEnd);
        handler.postDelayed(pickEnd, Math.max(200, pickUntil - SystemClock.elapsedRealtime()));
    }

    private void showPick(String mask) {
        if (mask.isEmpty()) {
            pickUntil = 0;
            currentPickMask = "";
            handler.removeCallbacks(pickEnd);
            pickToken++;   // 늦게 온 결과가 다시 띄우지 않게
            if (pageReady && attached) web.evaluateJavascript("window.K8NavBarView && window.K8NavBarView.pickMode && window.K8NavBarView.pickMode('')", null);
            syncGuide(route != null && route.snapshot().active);
            return;
        }
        if (!pageReady || !attached) return;
        currentPickMask = mask;
        guideExpanded = false;
        syncGuide(route != null && route.snapshot().active);
        web.evaluateJavascript("window.K8NavBarView && window.K8NavBarView.pickMode && window.K8NavBarView.pickMode('" + mask + "')", null);
    }

    /** 하단바의 좌표 찍기 단추: 하단바를 잠깐 터치 안 받음으로 하고 도우미가 그 아래 순정 단추를 누른다(안내 목록 단추와 같은 방식). */
    private void pressPick(final int index) {
        if (pickBusy || guideBusy || !attached || rowParams == null || sessionEnded || !mapInFront() || pickUntil == 0) return;
        pickBusy = true;
        helperActions.execute(new Runnable() {
            @Override public void run() {
                // 1.0.11: 차례가 왔을 때 잠근다(앞의 좌표 검사가 최대 8초 걸리는 동안 하단바가 먹통이었다). 그새 상황이 바뀌었으면 안 누른다.
                if (!lockRowForTap(true)) {
                    handler.post(new Runnable() { @Override public void run() { pickBusy = false; } });
                    return;
                }
                try { Thread.sleep(250); } catch (InterruptedException ignored) { }   // 터치 안 받음이 창에 적용될 때까지
                // 그사이 후방 카메라·화면 꺼짐 등으로 세션이 끝났으면 누르지 않는다(검수)
                final String reply = sessionEnded ? "ended" : MediaKeys.tapPickButton(index);
                handler.postDelayed(new Runnable() {
                    @Override public void run() {
                        setRowTouchable(true);
                        pickBusy = false;
                        guideQuietUntil = SystemClock.uptimeMillis() + 400;
                        if (index >= 5 && "ok".equals(reply)) routeTapQuietUntil = SystemClock.elapsedRealtime() + ROUTE_TAP_QUIET_MS;
                        showPick("");
                        Log.i(TAG, "pick " + index + " -> " + reply);
                        if (index >= 5 && "stale".equals(reply)) toast("경로 선택이 이미 끝났습니다.");
                        else if ("stale".equals(reply) || "fail".equals(reply)) toast(index >= 5 ? "순정 단추를 직접 눌러 주세요." : "지도를 다시 눌러 주세요.");
                        else if (reply.isEmpty()) toast("이 단추는 NEMESIS 도우미가 필요합니다.");
                        if (!sessionEnded) {
                            triggerNaviStateCheck(300);
                            triggerNaviStateCheck(850);
                        }
                    }
                }, 150);
            }
        });
    }

    private void syncSplitStatusFromSettings() {
        if (EmuStock.useFakeNavi(this) || emuSplitPinned) return;
        if (!ownSplitPanel() && cachedSplit && voiceHold.holdsSplit(SystemClock.elapsedRealtime())) return;
        long now = SystemClock.elapsedRealtime();
        if (now - splitCloseRequestedAt < SPLIT_CLOSE_GRACE_MS || now - splitOpenRequestedAt < SPLIT_OPEN_GRACE_MS) return;
        int st = Settings.System.getInt(getContentResolver(), "split_screen_status", -1);
        if (st == 0 && now - sessionStartedAt < SPLIT_ENTRY_GRACE_MS && Boolean.TRUE.equals(cachedUserSplit)) {
            if (!cachedSplit) {
                cachedSplit = true;
                splitStateRevision++;
            }
            return;
        }
        if (st == 0 || st == 1) {
            cachedSplit = (st == 1);
            splitStateRevision++;
        }
    }

    private void applyOverlayAlpha(float alpha) {
        float a = Math.max(0f, Math.min(1f, alpha));
        if (windows == null) return;
        boolean wantTouch = a > 0f && !exitingToHome && !chromeHiddenForVoice && attached;
        if (web != null && rowParams != null) {
            boolean clearNt = wantTouch && !guideBusy && !pickBusy
                && (rowParams.flags & WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) != 0;
            if (rowParams.alpha != a || clearNt) {
                rowParams.alpha = a;
                if (clearNt) rowParams.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
                try { windows.updateViewLayout(web, rowParams); } catch (RuntimeException ignored) { }
            }
        }
        if (splitPanel != null && sheet == null && splitPanel.getLayoutParams() instanceof WindowManager.LayoutParams) {
            WindowManager.LayoutParams sp = (WindowManager.LayoutParams) splitPanel.getLayoutParams();
            boolean clearNt = wantTouch && (sp.flags & WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) != 0;
            if (sp.alpha != a || clearNt) {
                sp.alpha = a;
                if (clearNt) sp.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
                try { windows.updateViewLayout(splitPanel, sp); } catch (RuntimeException ignored) { }
            }
        }
        if (skinAttached && skin != null && skin.getLayoutParams() instanceof WindowManager.LayoutParams) {
            WindowManager.LayoutParams sk = (WindowManager.LayoutParams) skin.getLayoutParams();
            boolean clearNt = wantTouch && (sk.flags & WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) != 0;
            if (sk.alpha != a || clearNt) {
                sk.alpha = a;
                if (clearNt) sk.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
                try { windows.updateViewLayout(skin, sk); } catch (RuntimeException ignored) { }
            }
        }
        if (climateRailHost != null && climateRailParams != null) {
            boolean clearNt = wantTouch && (climateRailParams.flags & WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) != 0;
            if (climateRailParams.alpha != a || clearNt) {
                climateRailParams.alpha = a;
                if (clearNt) climateRailParams.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
                try { windows.updateViewLayout(climateRailHost, climateRailParams); } catch (RuntimeException ignored) { }
            }
        }
        if (externalSplit != null && sheet == null && !chromeHiddenForVoice) {
            if (wantTouch && splitPanel != null && externalSplit.isShowing() && !externalSplitWarm) {
                externalSplit.setHidden(false);
            }
            externalSplit.setAlpha(a);
        }
    }

    private void cancelEntryFade() {
        entryRevision++;
        entryBarReady = false;
        entryFadePending = false;
        handler.removeCallbacks(entryFadeFailsafe);
        if (entryRunning) {
            entryRunning = false;
            android.view.Choreographer.getInstance().removeFrameCallback(navFrame);
        }
    }

    private void splitPhase(int phase, float from, long duration) {
        navPhase = phase;
        navFrom = from;
        navDuration = Math.min(10000L, duration);
        navStart = SystemClock.uptimeMillis();
        tellSplitRail(phase == OFF ? 0 : climateRail != null ? ClimateRailView.RAIL_WIDTH_REF : activeRailRef());
    }

    // Use the same vsync timestamp across processes. No frame broadcasts or boxed floats.
    private final android.view.Choreographer.FrameCallback navFrame = new android.view.Choreographer.FrameCallback() {
        @Override public void doFrame(long nanos) {
            if ((!entryRunning && !exitRunning) || sessionEnded || !attached) return;
            long elapsed = Math.max(0L, nanos / 1000000L - navStart);
            float left = elapsed >= navDuration ? 0f : 1f - (float) elapsed / navDuration;
            applyOverlayAlpha(exitRunning ? navFrom * left * left : 1f - left * left);
            if (left > 0f) android.view.Choreographer.getInstance().postFrameCallback(this);
            else if (exitRunning) {
                exitRunning = false;
                endSession();
            } else {
                entryRunning = false;
                restoreOverlayTouchability();
            }
        }
    };

    private void startNavFade(boolean leaving, long ms) {
        float scale = 1f;
        try { scale = Settings.Global.getFloat(getContentResolver(), Settings.Global.ANIMATOR_DURATION_SCALE, 1f); }
        catch (RuntimeException ignored) { }
        entryRunning = !leaving;
        exitRunning = leaving;
        splitPhase(leaving ? LEAVE : ENTER, leaving ? rowParams.alpha : 0f, Math.max(0, Math.round(ms * scale)));
        android.view.Choreographer.getInstance().postFrameCallback(navFrame);
    }

    // 기본 분할이 함께 열렸으면 두 웹 화면이 준비된 시점에 같은 프레임으로 시작한다.
    // 확장 분할은 순정 창이 담당한다. 외부 신호를 기다리다 하단바가 늦어지지 않게 한다.
    private void revealEntryWhenReady() {
        if (!entryFadePending || !entryBarReady || (splitPanel != null && !splitReady)) return;
        startEntryFadeIn();
    }

    private void startEntryFadeIn() {
        if (!entryFadePending || sessionEnded || exitingToHome || !attached) return;
        entryFadePending = false;
        handler.removeCallbacks(entryFadeFailsafe);
        startNavFade(false, ENTRY_FADE_MS);
    }

    /** 1.0.244: 웜 스탠바이·홈 복귀 취소·페이드인 진입 시 숨길 때 걸어 둔 터치 통과 플래그를 복원한다. */
    private void restoreOverlayTouchability() {
        if (windows == null || chromeHiddenForVoice || exitingToHome || !attached) return;
        if (web != null && rowParams != null && !guideBusy && !pickBusy
                && (rowParams.flags & WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) != 0) {
            rowParams.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            try { windows.updateViewLayout(web, rowParams); } catch (RuntimeException ignored) { }
        }
        if (climateRailHost != null && climateRailParams != null
                && (climateRailParams.flags & WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) != 0) {
            climateRailParams.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            try { windows.updateViewLayout(climateRailHost, climateRailParams); } catch (RuntimeException ignored) { }
        }
        if (splitPanel != null && sheet == null && splitPanel.getLayoutParams() instanceof WindowManager.LayoutParams) {
            WindowManager.LayoutParams sp = (WindowManager.LayoutParams) splitPanel.getLayoutParams();
            if ((sp.flags & WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) != 0) {
                sp.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
                try { windows.updateViewLayout(splitPanel, sp); } catch (RuntimeException ignored) { }
            }
        }
        if (skinAttached && skin != null && skin.getLayoutParams() instanceof WindowManager.LayoutParams) {
            WindowManager.LayoutParams sk = (WindowManager.LayoutParams) skin.getLayoutParams();
            if ((sk.flags & WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) != 0) {
                sk.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
                try { windows.updateViewLayout(skin, sk); } catch (RuntimeException ignored) { }
            }
        }
        if (splitPanel != null && externalSplit != null && externalSplit.isShowing() && !externalSplitWarm && sheet == null) {
            externalSplit.setHidden(false);
        }
    }

    private boolean attach() {
        if (standbyMounted) {
            if (resumeFromStandby()) return true;
            detach("standby resume fallback");
        }
        if (windows == null) return false;
        if (StockRadio.rearViewOnRecent(this, RECENT_STATE_MS)) return false;   // 1.0.166: 최근 캐시 활용(UI 스레드 동기 바인더 제거)
        syncSplitStatusFromSettings();
        refreshHmgRail();
        Point size = new Point();
        realDisplaySize(size);
        if ((long) size.x * REFERENCE_HEIGHT != (long) size.y * REFERENCE_WIDTH || size.x <= 0) return false;
        int height = Math.round(size.y * ROW_HEIGHT / (float) REFERENCE_HEIGHT);
        int barW = navBarWidthPx(size.x);
        // 2026-12-02(test102): 하단바를 처음부터 TYPE_SYSTEM_ERROR 로 붙여 분할 열기/닫기 시
        // removeViewImmediate/addView(raiseRow) 로 하단바가 150~300ms 사라지는 깜빡임을 없앤다.
        // 후방 카메라(REARVIEW_ON)·화면 꺼짐·내비 이탈·하위 화면에선 즉시 detach/endSession 된다.
        WindowManager.LayoutParams params = new WindowManager.LayoutParams(
            barW, height, WindowManager.LayoutParams.TYPE_SYSTEM_ERROR,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.OPAQUE);
        params.gravity = Gravity.BOTTOM | Gravity.LEFT;
        params.alpha = 0f;
        params.setTitle("K8HomeNavBar");
        try {
            web.setOnTouchListener(outsideTouch);
            windows.addView(web, params);
            OverlayCoordinator.onWindowAttached(OverlayCoordinator.P4_CHROME_BAR);
            rowParams = params;
            rowHigh = true;
            attached = true;
            Log.i(TAG, "bar attached ms=" + (SystemClock.elapsedRealtime() - sessionStartedAt) + " ready=" + pageReady);
            syncNaviCallPopupHide();
            lastBarRailRef = -1; lastToldWinRef = -1;
            cancelPendingShrink();
            cancelEntryFade();
            chrome.reset();
            chromeHiddenForVoice = false;
            entryFadePending = true;
            splitPhase(PREPARE, 0f, 0L);
            syncClimateRail(false);
            syncNavBarSideClimate(false);
            // 1.0.166: 자체 분할이 이미 켜진 상태라면 poll()을 기다리지 않고 같은 프레임에 함께 붙여 3자(하단바·분할·사이드바)를 동시 페이드인한다.
            boolean callEndGrace = callEndedAt > 0 && SystemClock.elapsedRealtime() - callEndedAt < CALL_END_SPLIT_GRACE_MS;
            if (ownSplitPanel() && cachedSplit && !splitPanelFailed && splitPanel == null
                    && panel == null && sheet == null && !searchSuspended && !callEndGrace
                    && !PopupGuardService.isCallActiveRecent(this, RECENT_STATE_MS)) {
                splitInstantReveal = true;
                openSplitPanel();
            }
            boolean splitStillLoading = (splitPanel != null && !splitReady);
            handler.postDelayed(entryFadeFailsafe, (pageReady && !splitStillLoading) ? 45L : 260L);
            naviMenuOpenedAt = 0;   // 지도로 돌아와 하단바가 붙었으면 메뉴는 끝남
            UsbMusicClient.get(this).setClientActive("navbar", true, "usb".equals(media.source));
            if (!cachedSplit && ownSplitPanel()) setStockHandleHidden(true);
            showPick("");   // 떨어져 있던 동안 끝난 좌표 찍기 단추가 남지 않게
            triggerNaviStateCheck(80);   // 하위 화면(주변 검색 등) 복귀 시 순정 십자선이 살아 있으면 즉시 pick 버튼 복원
            lastRouteScript = "";
            pushRoute();
            pushMedia();
            pushCover();
            sendBroadcast(new Intent(StockMedia.REQUEST));
            return true;
        } catch (RuntimeException failure) {
            Log.w(TAG, "Navigation row unavailable", failure);
            return false;
        }
    }

    private boolean mapInFront() {
        return StockNavigation.MAP.equals(cachedForeground);
    }

    private boolean navigationInFront() {
        ComponentName foreground = cachedForeground;
        return foreground != null && StockNavigation.PACKAGE.equals(foreground.getPackageName());
    }

    @SuppressWarnings("deprecation")
    private boolean screenOn() {
        PowerManager power = (PowerManager) getSystemService(POWER_SERVICE);
        return power != null && power.isScreenOn();
    }

    /**
     * 1.0.142(렉 점검): UI 스레드용 화면 켜짐. 하단바 상태 수집(배경 스레드, 0.4초)이 RECENT_STATE_MS 안에 잰 값이 있으면 그 값,
     * 없으면 직접 조회. 화면 꺼짐은 SCREEN_OFF 방송(OverlayCoordinator)이 바로 세션을 끝내므로 최근값으로 충분하다.
     */
    private volatile boolean sampledScreenOn = true;
    private volatile long sampledScreenAt;
    static final long RECENT_STATE_MS = 1000L;

    private boolean screenOnRecent() {
        long at = sampledScreenAt;
        if (at != 0 && SystemClock.elapsedRealtime() - at <= RECENT_STATE_MS) return sampledScreenOn;
        return screenOn();
    }

    /**
     * 1.0.142(렉 점검): Android 4.4 Display.getRealSize() 는 부를 때마다 DisplayManager 바인더로 화면 정보를 새로 받는다
     * (DisplayManagerGlobal 캐시 꺼짐). 하단바 감시(0.4초)마다 syncNavBarSideClimate·통화 배너 등에서 불렀다.
     * 차 화면 크기는 고정이므로 한 번 읽어 두고 설정 변경(onConfigurationChanged) 때만 다시 읽는다.
     */
    private final Point displaySizeCache = new Point();

    private synchronized void realDisplaySize(Point out) {
        if (displaySizeCache.x <= 0 || displaySizeCache.y <= 0) {
            WindowManager wm = windows != null ? windows : (WindowManager) getSystemService(WINDOW_SERVICE);
            if (wm != null) wm.getDefaultDisplay().getRealSize(displaySizeCache);
        }
        out.set(displaySizeCache.x, displaySizeCache.y);
    }

    @Override public void onConfigurationChanged(android.content.res.Configuration config) {
        super.onConfigurationChanged(config);
        synchronized (this) { displaySizeCache.set(0, 0); }
    }

    /** 하단바 "목적지 검색"으로 순정 통합 검색을 연 때(0 = 아님). 지도로 돌아오면 지운다. elapsedRealtime. */
    static volatile long searchOpenedAt;

    // 1.0.10: 하단바가 사라진 이유를 진단 로그에 남긴다. 차 logcat 버퍼는 순정 로그가 많아 저장 때 15초 분량밖에 없어
    // (테스터 로그 2026-12-10) "좌표 찍으면 하단바 사라짐" 순간이 안 담겼다 → 최근 60건을 기억해 저장 직전에 K8Diag 로 찍는다.
    private static final java.util.ArrayDeque<String> BAR_EVENTS = new java.util.ArrayDeque<String>();
    private static final java.text.SimpleDateFormat BAR_EVENT_TIME = new java.text.SimpleDateFormat("MM-dd HH:mm:ss", java.util.Locale.US);

    static void noteBarEvent(String line) {
        synchronized (BAR_EVENTS) {
            BAR_EVENTS.addLast(BAR_EVENT_TIME.format(new java.util.Date()) + " " + line);
            while (BAR_EVENTS.size() > 60) BAR_EVENTS.removeFirst();
        }
    }

    /** 진단 로그 저장 직전에 부른다(HomeActivity). */
    static void logBarEventsForDiagnostics() {
        synchronized (BAR_EVENTS) {
            Log.i("K8Diag", "navbar events (" + BAR_EVENTS.size() + "):");
            for (String line : BAR_EVENTS) Log.i("K8Diag", "navbar " + line);
        }
    }
    /** 하단바 ≡ 로 순정 내비 메뉴(Menu_Main)를 연 때(0 = 아님). 지도로 돌아와 하단바가 붙으면 지운다. elapsedRealtime.
     *  1.0.7 실차(2026-12-10 테스터): 메뉴에서 뒤로 가면 순정은 메뉴를 연 앱(테마 홈)으로 돌아와 ⌂ 와 같아 보였다. */
    static volatile long naviMenuOpenedAt;

    private void resumeOverlay() {
        searchOpenedAt = 0;
        if (searchSuspended) Log.i(TAG, "search over: bar back");
        sawOtherScreen = false;
        if (!searchSuspended) return;
        searchSuspended = false;
        long now = SystemClock.elapsedRealtime();
        resumeAfter = now + 250;   // 전엔 850ms: 길안내 시작 뒤 하단바가 1초 넘게 늦었다
        entryDeadline = now + ENTRY_TIMEOUT_MS;
    }

    /** 다음 폴링을 지금 돌린다(세션이 살아 있을 때). */
    private void pollNow() {
        pollIn(0);
    }

    /** poll 밖에서만 부른다(남은 예약을 지우고 다시 건다: 루프는 늘 하나). */
    private void pollIn(long delayMs) {
        if (sessionEnded) return;
        handler.removeCallbacks(poll);
        handler.postDelayed(poll, delayMs);
    }

    private String lastRouteScript = "", lastRoutePanelScript = "";

    private void pushRoute() {
        if (!pageReady || !attached) return;
        StockRoute.Snapshot data = route.snapshot();
        // 길안내 중인데 남은 시간·도착 시각이 비면(테마가 다시 뜬 직후, 차가 멈춰 순정이 시간을 안 보낼 때) 목적지 정보를 다시
        // 묻는다. 답(DestRemainTime)에 남은 시간이 온다(1.5초 간격 제한은 refresh 안에 있다).
        if (data.active && data.remaining.isEmpty() && data.arrival.isEmpty()) route.refresh();
        syncGuide(data.active);
        boolean nightChanged = data.night != barNight;
        barNight = data.night;
        if (nightChanged && splitReady) {
            if (splitPanel != null) splitPanel.setBackgroundColor(barNight == 1 ? 0xff1b1a1b : 0xff686765);
            evalSplit("night(" + (barNight == 1) + ")");
            syncExternalSplit();
        }
        if (nightChanged) {
            int barBg = barNight == 1 ? 0xff1b1a1b : 0xff686765;
            if (web != null) web.setBackgroundColor(barBg);
            if (splitParked != null) splitParked.setBackgroundColor(barBg);
            if (callBanner != null || splitCallView != null) syncCallBanner();
            if (climateRail != null) climateRail.setNight(barNight == 1);
            if (voiceOverlay != null) voiceOverlay.setNight(barNight == 1);
            ClimateSheetService.notifyNaviDay(barNight != 1);
            if (sheet != null && sheetReady) pushSheet();
            io.github.k8home.bridge.net.CarBridgeService.setDayTone(barNight != 1);
            tellSplitRail(toldSplitRail >= 0 ? toldSplitRail : 0);
        }
        Point disp = new Point();
        if (windows != null) realDisplaySize(disp);
        int dispW = disp.x > 0 ? disp.x : REFERENCE_WIDTH;
        int curRailRef = activeRailRef();
        String barScript = "window.K8NavBarView.route(" + quote(data.distance) + ","
            + quote(data.remaining) + "," + quote(data.destination) + "," + data.active + ","
            + quote(data.arrival) + "," + quote(data.road) + ");"
            // 순정 내비 주야간에 맞춰 하단바 색(같은 호출에 붙여 보냄, 페이지는 바뀔 때만 다시 칠한다)
            + "window.K8NavBarView.night&&window.K8NavBarView.night(" + (data.night == 1) + ");"
            // 1.0.83/1.0.117: 사이드 공조바 활성(분할화면 열림 시 94px / HMG 76px) 여부에 맞춰 하단바 비율을 맞춘다.
            + "window.K8NavBarView.setSideClimate&&window.K8NavBarView.setSideClimate("
            + (curRailRef > 0) + "," + curRailRef + ",false," + currentWindowRefWidth(dispW) + ");"
            // 1.0.7/1.0.179(#30): 전기차면 남은 시간 차례에 거리 대신 배터리 %(ExSL 도착 SOC 우선, 없으면 HEVManager DISPLAY_SOC 0x19)
            + "window.K8NavBarView.ev&&window.K8NavBarView.ev(" + effectiveEvSoc(data) + ");"
            // 1.0.181: 하단 위로 스와이프 공조 팝업 ON/OFF 설정 동기화
            + "window.K8NavBarView.setClimateSwipe&&window.K8NavBarView.setClimateSwipe(" + ThemePrefs.climateSwipe(this) + ")";
        if (!barScript.equals(lastRouteScript)) {
            lastRouteScript = barScript;
            web.evaluateJavascript(barScript, null);
        }
        if (ROUTE_PAGE.equals(panelPage)) {
            if (!data.active) {
                dismissPanel();
            } else {
                String panelScript = "window.K8RoutePanel && window.K8RoutePanel.update("
                    + quote(data.destination) + "," + quote(data.distance) + "," + quote(data.remaining) + ","
                    + quote(data.arrival) + ")";
                if (!panelScript.equals(lastRoutePanelScript)) {
                    lastRoutePanelScript = panelScript;
                    panel.evaluateJavascript(panelScript, null);
                }
            }
        }
    }

    private void invalidateLyricsForNewTrack() {
        String trackKey = media.source + "\n" + media.title + "\n" + media.artist;
        if (!trackKey.equals(sheetAlbumTrackKey)) {
            sheetAlbum = "usb".equals(media.source) ? media.usbAlbum : "";
            sheetAlbumTrackKey = trackKey;
            albumPeekKey = "";
        }
        if (!ThemePrefs.lyrics(this) || !trackKey.equals(albumKey)) {
            albumKey = "";
            lyricsReqSec = 0;
            lyricsJson = "";
        }
    }

    private void pushMedia() {
        io.github.k8home.bridge.net.CarBridgeService.WifiAudioMedia wa =
            io.github.k8home.bridge.net.CarBridgeService.currentWifiAudio();
        if (wa != null) {
            if (pageReady && attached) web.evaluateJavascript("window.K8NavBarView.media(" + quote(wa.title) + ","
                + quote(wa.artist) + "," + wa.playing + "," + wa.posMs + "," + wa.durMs + ",'bridge')", null);
            return;
        }
        SplitMediaBridge.updateMedia(media);
        invalidateLyricsForNewTrack();
        peekAlbumForOverlayIfNeeded();
        pushSheet();
        pushSplitMedia();
        if (albumKey.isEmpty() || (lyricsReqSec <= 0 && media.duration >= 1000L)) refreshLyrics();
        if (pageReady && attached) web.evaluateJavascript("window.K8NavBarView.media(" + quote(media.title) + ","
            + quote(media.artist.isEmpty() ? media.settings : media.artist) + "," + Boolean.TRUE.equals(media.playing)
            + "," + media.position + "," + media.duration + "," + quote(media.source) + ")", null);
    }

    private int splitCoverSeq;

    private int currentHybridEvSoc() {
        StockHybrid h = navHybrid != null ? navHybrid : splitHybrid;
        return h == null ? -1 : StockHybrid.evDisplaySoc(h.snapshot());
    }

    private int effectiveEvSoc(StockRoute.Snapshot data) {
        StockHybrid h = navHybrid != null ? navHybrid : splitHybrid;
        int routeSoc = data != null ? data.evSoc : -1;
        // 1.0.186: 내비 하단바의 배터리 잔량 표시(%)는 순수 EV·PHEV 전용(하이브리드 HEV·가솔린 ICE는 숨김).
        // 분할화면의 하이브리드 배터리 잔량(SOC% + 게이지)은 HybridWidget/split_panel.html에서 그대로 유지한다.
        if (!StockHybrid.allowsEvBattery(this, h, routeSoc)) return -1;
        if (routeSoc >= 0 && routeSoc <= 100) return routeSoc;
        return currentHybridEvSoc();
    }

    private String effectiveCoverImage() {
        if (coverImage != null && !coverImage.isEmpty()) return coverImage;
        if ("dmb".equals(media.source) && !media.title.isEmpty()) {
            StockRadio r = navRadio != null ? navRadio : (navRadio = new StockRadio(this));
            String logo = r.dmbLogo(media.title);
            if (!logo.isEmpty()) return logo;
        }
        return "";
    }

    private void pushSplitCover() {
        if (!splitReady || splitWebHeld) return;
        final String img = effectiveCoverImage();
        if (img.startsWith(StockRadio.RADIO_LOGO_URL)) {
            evalSplit("cover(" + quote(img) + ")");
            return;
        }
        final int seq = ++splitCoverSeq;
        CoverWork.resolveCoverUrlAsync(img, new CoverWork.UrlCallback() {
            @Override public void ready(String url) {
                if (seq != splitCoverSeq || !splitReady || splitWebHeld) return;
                evalSplit("cover(" + quote(url) + ")");
            }
        });
    }

    private void pushCover() {
        io.github.k8home.bridge.net.CarBridgeService.WifiAudioMedia wa =
            io.github.k8home.bridge.net.CarBridgeService.currentWifiAudio();
        if (wa != null) {
            String url = (wa.artBytes != null && wa.artBytes.length > 0)
                ? CoverWork.registerCoverBytes("wifi:" + wa.artHash, wa.artBytes) : "";
            if (pageReady && attached) web.evaluateJavascript("window.K8NavBarView.cover(" + quote(url)
                + ");window.K8NavBarView.coverSearching(false)", null);
            return;
        }
        String img = effectiveCoverImage();
        SplitMediaBridge.updateCover(media, img);
        pushSheet();
        pushSplitCover();
        if (pageReady && attached) web.evaluateJavascript("window.K8NavBarView.cover(" + quote(img)
            + ");window.K8NavBarView.coverSearching(" + coverSearching + ")", null);
    }

    /** CornerService 가 본다: 내비가 앞인데 하단바가 없으면(MAP·NAV 버튼, 공조에서 돌아옴 등) 다시 켠다. */
    static volatile boolean sessionActive;

    /**
     * 홈 복귀 시 터치를 즉시 통과시키고 기본 분할·공조바·하단바를 함께 지운다.
     * 후방·화면 꺼짐 등 안전 컷오프는 기존대로 즉시 detach한다.
     */
    private void beginExitToHome(long maxHoldMs) {
        if (sessionEnded || exitingToHome) return;
        if (!attached || web == null) {
            endSession();
            return;
        }
        exitingToHome = true;
        cancelPendingShrink();
        CallPopupHost.setNaviWants(false);
        cancelEntryFade();
        splitPhase(HOLD, rowParams == null ? 0f : rowParams.alpha, Math.max(150L, maxHoldMs));
        sessionActive = false;
        homeSuppressUntil = Math.max(homeSuppressUntil, SystemClock.elapsedRealtime() + 1500);
        handler.removeCallbacks(poll);
        handler.removeCallbacks(deferredSplitClose);
        splitClosePending = false;
        splitOpenRequestedAt = 0;
        splitCloseRequestedAt = 0;
        stopNaviStateMonitor();
        removeGuide();
        removeCallBanner();
        freezeClimateRailForHandoff();
        ClimateSheetService.closeIfShown();
        QuickSheetService.closeNaviSheet();
        clearVoiceOverlay();
        if (splitPanel != null && (!splitReady || !setSplitHandoff(true))) closeSplitPanel("exiting to home");
        if (pickUntil != 0 || !currentPickMask.isEmpty()) showPick("");
        pickRescanPending = false;
        handler.removeCallbacks(pickRescan);
        pickToken++;
        removeQcPull();
        removeSplitHandleViewOnly();
        dismissPanel();
        closeSheet();
        setRowTouchable(false);
        handler.removeCallbacks(homeHandoffTimeout);
        handler.postDelayed(homeHandoffTimeout, Math.max(150L, maxHoldMs));
    }

    /**
     * 1.0.241: 웜 스탠바이에서 이미 마운트된 하단바·분할·브리지·공조바를 창 분리·재생성 없이 1프레임에 동시 복원한다.
     * WebView 타일 재업로드·BridgeSplitHost 재빌드·ClimateRailView 재생성·K8Split 슬라이드인·다중 창 페이드 IPC 를 모두 생략한다.
     */
    private boolean resumeFromStandby() {
        standbyMounted = false;
        if (windows == null || web == null || rowParams == null) return false;
        if (StockRadio.rearViewOnRecent(this, RECENT_STATE_MS)) return false;
        syncSplitStatusFromSettings();
        refreshHmgRail();
        Point size = new Point();
        realDisplaySize(size);
        if ((long) size.x * REFERENCE_HEIGHT != (long) size.y * REFERENCE_WIDTH || size.x <= 0) return false;
        int height = Math.round(size.y * ROW_HEIGHT / (float) REFERENCE_HEIGHT);
        int barW = navBarWidthPx(size.x);
        boolean callActive = PopupGuardService.isCallActiveRecent(this, RECENT_STATE_MS);
        boolean callEndGrace = callEndedAt > 0 && SystemClock.elapsedRealtime() - callEndedAt < CALL_END_SPLIT_GRACE_MS;
        boolean wantOwnSplit = ownSplitPanel() && (cachedSplit || emuSplitPinned) && !splitPanelFailed
            && panel == null && sheet == null && !searchSuspended && !callEndGrace && !callActive;
        boolean wantRail = sideClimateRailOn() && isSplitOpenForRail();

        if (standbyWebPaused) {
            standbyWebPaused = false;
            web.onResume();
            if (splitPanel != null) splitPanel.onResume();
        }
        attached = true;
        rowHigh = true;
        OverlayCoordinator.onWindowAttached(OverlayCoordinator.P4_CHROME_BAR);
        syncNaviCallPopupHide();
        lastBarRailRef = -1; lastToldWinRef = -1;
        cancelPendingShrink();
        cancelEntryFade();
        chrome.reset();
        chromeHiddenForVoice = false;
        splitOpenRequestedAt = 0;
        splitCloseRequestedAt = 0;

        // 1) 홈에 있던 동안 바뀐 분할/공조바 상태·창 크기를 투명(alpha=0) 상태에서 먼저 정리한다.
        if (!wantOwnSplit && splitPanel != null) {
            closeSplitPanel("standby split off");
        } else if (wantOwnSplit && splitPanel != null) {
            WindowManager.LayoutParams sp = splitPanelParams(size, false);
            sp.alpha = 0f;
            sp.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            try { windows.updateViewLayout(splitPanel, sp); } catch (RuntimeException ignored) { }
        }
        if (!wantRail && climateRailHost != null) {
            removeClimateRailImmediate(activeRailRef());
        }
        if (rowParams.width != barW || rowParams.height != height) {
            rowParams.width = barW;
            rowParams.height = height;
            rowParams.alpha = 0f;
            rowParams.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            try { windows.updateViewLayout(web, rowParams); } catch (RuntimeException ignored) { }
        }

        boolean freshlyAddedSplit = false;
        if (wantOwnSplit && splitPanel == null) {
            splitInstantReveal = true;
            openSplitPanel();
            splitInstantReveal = false;
            freshlyAddedSplit = (splitPanel != null);
        }
        if (wantRail && climateRailHost == null) {
            entryFadePending = true;
            syncClimateRail(false);
            entryFadePending = false;
        }

        // 2) 마운트된 창의 데이터·구독·브리지 렌더링을 아직 alpha=0 인 동안 미리 끝낸다.
        int prevNight = barNight;
        if (route != null) {
            int latestNight = route.snapshot().night;
            if (latestNight == 0 || latestNight == 1) barNight = latestNight;
        }
        boolean nightChangedInStandby = barNight != prevNight;
        String curLang = ThemePrefs.language(this);
        if (web != null && pageReady) {
            web.evaluateJavascript(langScript(curLang), null);
        }
        if (nightChangedInStandby) {
            int barBg = barNight == 1 ? 0xff1b1a1b : 0xff686765;
            if (web != null) {
                web.setBackgroundColor(barBg);
                if (pageReady) web.evaluateJavascript("window.K8NavBarView&&window.K8NavBarView.night&&window.K8NavBarView.night(" + (barNight == 1) + ")", null);
            }
            if (splitParked != null) splitParked.setBackgroundColor(barBg);
            ClimateSheetService.notifyNaviDay(barNight != 1);
        }
        io.github.k8home.bridge.net.CarBridgeService.setDayTone(barNight != 1);
        boolean waitExternalSplit = !ownSplitPanel() && (cachedSplit || wantRail);
        resumingStandby = true;
        try {
            if (wantOwnSplit && splitPanel != null && !freshlyAddedSplit) {
                splitReady = true;
                splitPanel.setBackgroundColor(barNight == 1 ? 0xff1b1a1b : 0xff686765);
                splitPanel.evaluateJavascript(langScript(curLang), null);
                evalSplit("night(" + (barNight == 1) + ")");
                evalSplit("standbyResume()");
                peekAlbumForOverlayIfNeeded();
                pushSplitMedia();
                pushSplitCover();
                pushSplitLyrics();
                startSplitHybrid();
                startSplitWeather();
                pushSplitPages();
                syncSplitExtraSources();
            }
            if (wantRail && climateRail != null) {
                climateRail.setNight(barNight == 1);
                climateRail.setLanguage(ThemePrefs.language(this));
                railOwnsEdge = ownSplitPanel();
                startClimateRailFeed();
            }
            if (waitExternalSplit || freshlyAddedSplit) entryFadePending = true;
            syncNavBarSideClimate(false);
        } finally {
            resumingStandby = false;
        }

        // 3) 동시 표시: ownSplitPanel 또는 분할 OFF(!cachedSplit && !wantRail)는 1프레임에 즉시 복원하고,
        // HMG/내장 분할이 켜진 경우(waitExternalSplit)나 신규 분할 부착만 기존 PREPARE→ENTER 동기화를 유지한다.
        if (waitExternalSplit || freshlyAddedSplit) {
            splitPhase(PREPARE, 0f, 0L);
            handler.postDelayed(entryFadeFailsafe, pageReady ? 45L : 220L);
        } else {
            showMountedOverlaysImmediate(wantOwnSplit, wantRail);
            splitPhase(SHOWN, 1f, 0L);
        }

        Log.i(TAG, "bar resumed from warm standby ms=" + (SystemClock.elapsedRealtime() - sessionStartedAt)
            + " split=" + (splitPanel != null)
            + " bridge=" + (externalSplit != null && externalSplit.isShowing() && !externalSplitWarm)
            + " rail=" + (climateRailHost != null));
        naviMenuOpenedAt = 0;
        if (!cachedSplit && ownSplitPanel()) setStockHandleHidden(true);
        if (cachedSplit && ownSplitPanel() && splitPanel != null && !callActive) syncSplitButton(true);
        showPick("");
        triggerNaviStateCheck(80);
        lastRouteScript = "";
        pushRoute();
        pushMedia();
        pushCover();
        syncCallBanner();
        final int resumeSeq = sessionSeq;
        handler.postDelayed(new Runnable() {
            @Override public void run() {
                if (sessionEnded || !attached || resumeSeq != sessionSeq) return;
                UsbMusicClient.get(NavBarService.this).setClientActive("navbar", true, "usb".equals(media.source));
                sendBroadcast(new Intent(StockMedia.REQUEST));
            }
        }, 48L);
        return true;
    }

    /** 1.0.241: 정리 작업을 끼우지 않고 붙어 있는 모든 오버레이 창을 한 번에 투명·터치통과로 숨긴다. */
    private void hideAllMountedOverlaysImmediate() {
        if (windows == null) return;
        if (externalSplit != null && externalSplit.isShowing()) {
            externalSplit.setHidden(true);
        }
        if (splitPanel != null && splitPanel.getLayoutParams() instanceof WindowManager.LayoutParams) {
            WindowManager.LayoutParams sp = (WindowManager.LayoutParams) splitPanel.getLayoutParams();
            if (sp.alpha != 0f || (sp.flags & WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) == 0) {
                sp.alpha = 0f;
                sp.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
                try { windows.updateViewLayout(splitPanel, sp); } catch (RuntimeException ignored) { }
            }
        }
        if (skinAttached && skin != null && skin.getLayoutParams() instanceof WindowManager.LayoutParams) {
            WindowManager.LayoutParams sk = (WindowManager.LayoutParams) skin.getLayoutParams();
            if (sk.alpha != 0f || (sk.flags & WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) == 0) {
                sk.alpha = 0f;
                sk.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
                try { windows.updateViewLayout(skin, sk); } catch (RuntimeException ignored) { }
            }
        }
        if (climateRailHost != null && climateRailParams != null) {
            if (climateRailParams.alpha != 0f || (climateRailParams.flags & WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) == 0) {
                climateRailParams.alpha = 0f;
                climateRailParams.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
                try { windows.updateViewLayout(climateRailHost, climateRailParams); } catch (RuntimeException ignored) { }
            }
        }
        if (web != null && rowParams != null) {
            if (rowParams.alpha != 0f || (rowParams.flags & WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) == 0) {
                rowParams.alpha = 0f;
                rowParams.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
                try { windows.updateViewLayout(web, rowParams); } catch (RuntimeException ignored) { }
            }
        }
    }

    /** 1.0.241: 준비 완료된 마운트 창들을 중간 작업 없이 연속으로 한 프레임에 동시 복원한다. */
    private void showMountedOverlaysImmediate(boolean showSplit, boolean showRail) {
        if (windows == null) return;
        if (web != null && rowParams != null) {
            rowParams.alpha = 1f;
            if (!guideBusy && !pickBusy) rowParams.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            try { windows.updateViewLayout(web, rowParams); } catch (RuntimeException ignored) { }
        }
        if (showRail && climateRailHost != null && climateRailParams != null) {
            climateRailParams.alpha = 1f;
            climateRailParams.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            try { windows.updateViewLayout(climateRailHost, climateRailParams); } catch (RuntimeException ignored) { }
        }
        if (skinAttached && skin != null && skin.getLayoutParams() instanceof WindowManager.LayoutParams) {
            WindowManager.LayoutParams sk = (WindowManager.LayoutParams) skin.getLayoutParams();
            sk.alpha = 1f;
            sk.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            try { windows.updateViewLayout(skin, sk); } catch (RuntimeException ignored) { }
        }
        if (showSplit && splitPanel != null && splitPanel.getLayoutParams() instanceof WindowManager.LayoutParams) {
            WindowManager.LayoutParams sp = (WindowManager.LayoutParams) splitPanel.getLayoutParams();
            sp.alpha = 1f;
            sp.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            try { windows.updateViewLayout(splitPanel, sp); } catch (RuntimeException ignored) { }
        }
        if (showSplit && externalSplit != null && externalSplit.isShowing() && !externalSplitWarm) {
            externalSplit.setAlpha(1f);
            externalSplit.setHidden(false);
        }
    }

    private boolean setSplitHandoff(boolean freeze) {
        if (windows == null || splitPanel == null || !(splitPanel.getLayoutParams() instanceof WindowManager.LayoutParams)) return false;
        WindowManager.LayoutParams sp = (WindowManager.LayoutParams) splitPanel.getLayoutParams();
        if (freeze) sp.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        else sp.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        try {
            windows.updateViewLayout(splitPanel, sp);
            if (externalSplit != null) externalSplit.setHandoffFreeze(freeze);
            return true;
        }
        catch (RuntimeException ignored) { return false; }
    }

    private void cancelHomeHandoff(boolean returningToMap) {
        if (returningToMap && exitingToHome && splitPanel != null && !setSplitHandoff(false)) closeSplitPanel("handoff interrupted");
        exitingToHome = false;
        handler.removeCallbacks(homeHandoffTimeout);
        if (exitRunning) {
            exitRunning = false;
            android.view.Choreographer.getInstance().removeFrameCallback(navFrame);
        }
        // 종료 직전 마지막 프레임에 이미 사라진 창을 다시 불투명하게 만들지 않는다.
        if (!returningToMap) return;
        if (web != null && web.getAlpha() != 1f) web.setAlpha(1f);
        if (climateRailHost != null && climateRailParams != null && windows != null) {
            climateRailParams.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            climateRailParams.alpha = 1f;
            try { windows.updateViewLayout(climateRailHost, climateRailParams); } catch (RuntimeException ignored) { }
        }
        if (attached) {
            applyOverlayAlpha(1f);
            if (chromeHiddenForVoice) chromeHiddenForVoice = false;
            restoreOverlayTouchability();
            splitPhase(SHOWN, 1f, 0L);
            // 1.0.255: beginExitToHome() 에서 중단한 공조바 구독·퀵컨트롤/분할 손잡이·통화 배너를 즉시 복원한다.
            if (climateRail != null) startClimateRailFeed();
            syncSkin(true, !cachedSplit);
            syncCallBanner();
        }
    }

    /** HomeActivity onStart/onResume 에서 호출: 붙어 있는 하단바가 있으면 홈 페이드인까지 핸드오프를 예약한다. */
    static boolean prepareHomeHandoff() {
        NavBarService svc = activeService;
        if (svc == null || svc.sessionEnded || !svc.attached || svc.web == null) return false;
        svc.beginExitToHome(HOME_HANDOFF_MAX_MS);
        return true;
    }

    /** 1.0.201: 홈 첫 화면을 그리기 시작했다. 다른 프로세스인 분할은 신호가 가는 동안 홈이 다 그려지므로 지금 알린다(하단바는 아직 둔다). */
    static void homeDrawing() {
        NavBarService svc = activeService;
        if (svc != null && !svc.sessionEnded && svc.exitingToHome && svc.navPhase == HOLD) svc.splitPhase(LEAVE, svc.navFrom, HOME_SPLIT_FADE_MS);
    }

    private boolean standbyMode;
    private boolean standbyMounted;
    private boolean standbyWebPaused;
    private boolean resumingStandby;
    private boolean splitInstantReveal;
    private final Runnable standbyStopTask = new Runnable() {
        @Override public void run() {
            if (standbyMode) {
                standbyMode = false;
                endSession();
            }
        }
    };
    private final Runnable standbyPauseWork = new Runnable() {
        @Override public void run() {
            if (!standbyMode || !standbyMounted) return;
            UsbMusicClient.get(NavBarService.this).setClientActive("navbar", false, false);
            stopNaviStateMonitor();
            listenStockSplit(false);
            removeGuide();
            removeCallBanner();
            detachSkin();
            dismissPanel();
            closeSheet();
            ClimateSheetService.closeIfShown();
            QuickSheetService.closeNaviSheet();
            clearVoiceOverlay();
            if (pickUntil != 0 || !currentPickMask.isEmpty()) showPick("");
            pickRescanPending = false;
            handler.removeCallbacks(pickRescan);
            pickToken++;
            unmountParkedSplit();
            if (splitHybrid != null) splitHybrid.stop();
            stopSplitWeather();
            stopSplitVehicle();
            stopSplitMyDrive();
            if (railClimateSubscribed && climateController != null) {
                railClimateSubscribed = false;
                climateController.unsubscribe(railClimateListener);
            }
            if (railOwnsEdge) {
                railOwnsEdge = false;
                queueStockButtons();
            }
            standbyWebPaused = true;
            if (splitPanel != null) {
                splitPanel.evaluateJavascript("window.K8Split && K8Split.standbyPause && K8Split.standbyPause()", null);
                splitPanel.onPause();
            }
            if (web != null) web.onPause();
            updatePopupEdge();
            queueStockButtons();
        }
    };

    static boolean isInStandby() {
        NavBarService s = activeService;
        return s != null && s.standbyMode && !s.attached;
    }

    /**
     * 1.0.206 / 1.0.241: 홈 복귀 직후 4개 오버레이 창(하단바·분할·브리지·공조바)을 정리 작업 끼움 없이
     * 한 번에 alpha=0 + 터치통과로 숨기고 15초간 마운트 웜 스탠바이로 둔다.
     * 재진입 시 addView·WebView 타일 재업로드·브리지/공조바 재생성 없이 1프레임에 동시 복원한다.
     */
    private void enterWarmStandby() {
        Log.i(TAG, "enter warm standby attached=" + attached + " ready=" + pageReady);
        noteBarEvent("warm standby attached=" + attached);
        if (cachedSplit && cachedUserSplit == null) cachedUserSplit = Boolean.TRUE;
        boolean canMount = attached && windows != null && web != null && rowParams != null
            && !OverlayCoordinator.isSafetyBlocked() && !StockRadio.rearViewOnRecent(this, RECENT_STATE_MS);
        cancelHomeHandoff(false);
        sessionEnded = true;
        sessionActive = false;
        standbyMode = true;
        CallPopupHost.setNaviWants(false);
        stateSamplePending = false;
        handler.removeCallbacksAndMessages(null);
        if (!canMount) {
            UsbMusicClient.get(this).setClientActive("navbar", false, false);
            stopNaviStateMonitor();
            detach("warm standby");
            listenStockSplit(false);
            handler.postDelayed(standbyStopTask, STANDBY_STOP_MS);
            return;
        }
        attached = false;
        standbyMounted = true;
        standbyWebPaused = false;
        splitPhase(OFF, 0f, 0L);
        cancelEntryFade();
        cancelPendingShrink();
        chromeHiddenForVoice = false;
        hideAllMountedOverlaysImmediate();
        handler.postDelayed(standbyPauseWork, 60L);
        handler.postDelayed(standbyStopTask, STANDBY_STOP_MS);
    }

    /** HomeActivity playResumeAnim(또는 onPause)에서 호출: 홈 페이드인과 함께 하단바를 크로스페이드 후 종료한다. */
    static void completeHomeHandoff(final long fadeMs) {
        final NavBarService svc = activeService;
        if (svc == null || svc.sessionEnded || !svc.exitingToHome) return;
        Runnable finish = new Runnable() {
            @Override public void run() {
                if (svc.sessionEnded || !svc.exitingToHome) return;
                svc.handler.removeCallbacks(svc.homeHandoffTimeout);
                if (fadeMs <= 0L || !svc.attached || svc.web == null || svc.rowParams == null || svc.windows == null) {
                    if (ThemePrefs.navBar(svc) && !OverlayCoordinator.isSafetyBlocked()) svc.enterWarmStandby();
                    else svc.endSession();
                    // 앞 화면이 이미 바뀌었으니 되살림 억제(1.5초)를 더 끌 까닭이 없다: 바로 내비로 돌아가면 하단바가 늦었다.
                    suppressRestartUntil = 0;
                    homeSuppressUntil = SystemClock.elapsedRealtime() + 300;
                    return;
                }
                if (!svc.exitRunning) svc.startNavFade(true, fadeMs);
            }
        };
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) finish.run();
        else svc.handler.post(finish);
    }

    private void endSession() {
        // 1.0.166: 매 종료마다 Throwable 스택 생성 제거(ARMv7 랙 방지)
        Log.i(TAG, "end session attached=" + attached + " ready=" + pageReady + " search=" + searchSuspended);
        noteBarEvent("end session attached=" + attached);
        handler.removeCallbacks(standbyStopTask);
        handler.removeCallbacks(standbyPauseWork);
        standbyMode = false;
        cancelHomeHandoff(false);
        dropExternalSplit();
        externalSplit = null;
        if (navHybrid != null) { navHybrid.stop(); navHybrid = null; }
        sessionEnded = true;
        sessionActive = false;
        CallPopupHost.setNaviWants(false);
        stateSamplePending = false;
        UsbMusicClient.get(this).setClientActive("navbar", false, false);
        stopNaviStateMonitor();
        transport.close();
        detach("session ended");
        dropParkedSplit();
        listenStockSplit(false);
        handler.removeCallbacksAndMessages(null);
        stopSelf();
    }

    /** Shows the ccNC guidance-list button while a route is being guided (fixed per full/split map mode, hidden in pick/sheet). */
    private void syncGuide(boolean active) {
        boolean hidden = !active || !attached || sessionEnded || exitingToHome || searchSuspended || windows == null
            || !mapInFront() || isNaviSubScreen(naviScreen) || exslSubScreen
            || pickUntil != 0 || !currentPickMask.isEmpty() || sheet != null || panel != null;
        if (hidden) {
            removeGuide();
            if (!active) guideExpanded = false;
            return;
        }
        boolean splitNow = (splitPanel != null && !splitClosePending) || cachedSplit;
        Point size = new Point();
        realDisplaySize(size);
        float scale = size.x / (float) REFERENCE_WIDTH;
        int px = Math.round((guideExpanded ? GUIDE_SIZE : GUIDE_COLLAPSED_SIZE) * scale);
        int railShift = !splitNow ? activeRailRef() : 0;
        int baseX = guideExpanded
            ? (splitNow ? GUIDE_SPLIT_X : (GUIDE_FULL_X - railShift))
            : (splitNow ? GUIDE_COLLAPSED_SPLIT_X : (GUIDE_COLLAPSED_FULL_X - railShift));
        int x = Math.round(baseX * scale);
        int y = Math.round((guideExpanded ? GUIDE_Y : GUIDE_COLLAPSED_Y) * scale);
        if (guide == null) {
            guide = new GuideButton(this);
            guide.setOnClickListener(new android.view.View.OnClickListener() {
                @Override public void onClick(android.view.View v) { toggleGuide(); }
            });
            guideParams = new WindowManager.LayoutParams(px, px, WindowManager.LayoutParams.TYPE_PHONE,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                    | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
            guideParams.gravity = Gravity.TOP | Gravity.LEFT;
            guideParams.setTitle("K8HomeGuideButton");
            guideParams.x = x;
            guideParams.y = y;
            try {
                windows.addView(guide, guideParams);
            } catch (RuntimeException failure) {
                Log.w(TAG, "Guide button unavailable", failure);
                guide = null;
                return;
            }
        } else if (guideParams.x != x || guideParams.y != y
                || guideParams.width != px || guideParams.height != px) {
            guideParams.x = x;
            guideParams.y = y;
            guideParams.width = px;   // the screen scale may have changed: keep the same logical size
            guideParams.height = px;
            try {
                windows.updateViewLayout(guide, guideParams);
            } catch (RuntimeException failure) {
                Log.w(TAG, "Guide button layout update failed", failure);
            }
        }
        guide.setExpanded(guideExpanded);
    }

    private void removeGuide() {
        if (guide == null) return;
        try {
            windows.removeViewImmediate(guide);
        } catch (RuntimeException ignored) { }
        guide = null;
    }

    /**
     * Taps the stock guidance-list button through the NEMESIS helper. The theme row lies over that button,
     * so the row stops taking touches for the moment of the tap. The helper only taps while the stock navi
     * is in front and answers "not-navi" otherwise; the button stays (the navi can come back) and says so.
     */
    private void toggleGuide() {
        if (guideBusy || pickBusy || !attached || rowParams == null) return;
        final boolean splitNow = (splitPanel != null && !splitClosePending) || cachedSplit;
        guideBusy = true;
        helperActions.execute(new Runnable() {
            @Override public void run() {
                if (!lockRowForTap(false)) {   // 1.0.11: 차례가 왔을 때 잠근다(pressPick 과 같음)
                    handler.post(new Runnable() { @Override public void run() { guideBusy = false; } });
                    return;
                }
                // 하단바를 "터치 안 받음"으로 바꾼 것이 창에 적용되기 전에 도우미가 탭하면 탭이 하단바 미디어 칸으로 갔다
                // (목록 접을 때 미디어 화면이 열림, 실차 2026-11-23). 적용될 때까지 잠깐 기다린다.
                try { Thread.sleep(250); } catch (InterruptedException ignored) { }
                // 기다리는 사이 화면 꺼짐·후방 카메라 등으로 세션이 끝났으면 누르지 않는다(검수 test97)
                final String reply = sessionEnded ? "ended" : MediaKeys.toggleStockGuide(splitNow);
                if (sessionEnded) return;
                handler.postDelayed(new Runnable() {
                    @Override public void run() {
                        if (sessionEnded) return;
                        setRowTouchable(true);
                        guideBusy = false;
                        guideQuietUntil = SystemClock.uptimeMillis() + 400;
                        if ("ok".equals(reply)) {
                            guideExpanded = !guideExpanded;
                            syncGuide(route.snapshot().active);
                        } else if ("not-navi".equals(reply)) {
                            // Another app is in front for now; the button works again once the navi is back.
                            toast("순정 길안내 화면에서만 목록을 펼칠 수 있습니다.");
                        } else if (reply.isEmpty()) {
                            toast("길안내 목록 버튼은 NEMESIS 도우미가 필요합니다.");
                        }
                    }
                }, 150);
            }
        });
    }

    /** 1.0.13: 예전 도우미(navmenu 모름)·도우미 없음이면 이번 실행 동안 예전처럼 순정 '검색/경로' 메뉴를 연다. */
    private static boolean quickMenuUnsupported;

    private void tapStockQuickMenu() {
        if (guideBusy || pickBusy || !attached || rowParams == null) return;
        final boolean splitNow = (splitPanel != null && !splitClosePending) || cachedSplit;
        guideBusy = true;
        helperActions.execute(new Runnable() {
            @Override public void run() {
                if (!lockRowForTap(false)) {
                    handler.post(new Runnable() { @Override public void run() { guideBusy = false; } });
                    return;
                }
                try { Thread.sleep(250); } catch (InterruptedException ignored) { }   // 터치 안 받음이 창에 적용될 때까지
                final String reply = sessionEnded ? "ended" : MediaKeys.tapNaviMenu(splitNow);
                if (sessionEnded) return;
                handler.postDelayed(new Runnable() {
                    @Override public void run() {
                        if (sessionEnded) return;
                        setRowTouchable(true);
                        guideBusy = false;
                        guideQuietUntil = SystemClock.uptimeMillis() + 400;
                        Log.i(TAG, "menu key -> stock quick menu: " + reply);
                        noteBarEvent("quick menu " + reply);
                        if ("not-map".equals(reply)) {
                            toast("지도 화면에서 다시 눌러 주세요.");
                        } else if ("bad".equals(reply) || reply.isEmpty()) {
                            quickMenuUnsupported = true;   // 도우미가 없거나 예전 판: 예전 ≡(순정 검색/경로 메뉴)로
                            handle("menu");
                        } else if (!"ok".equals(reply) && !"ended".equals(reply)) {
                            toast("순정 메뉴를 열지 못했습니다. 다시 눌러 주세요.");
                        }
                    }
                }, 150);
            }
        });
    }

    /**
     * 도우미 작업 스레드에서: 아직 누를 때인지 메인 스레드에서 다시 보고(앞 작업을 기다리는 사이 하단바가 떨어졌거나
     * 지도가 아니거나 좌표 모드가 끝났으면 false) 맞으면 하단바를 터치 안 받음으로 바꾼다. false 면 누르지 말 것.
     */
    private boolean lockRowForTap(final boolean forPick) {
        final java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
        final boolean[] ok = {false};
        handler.post(new Runnable() {
            @Override public void run() {
                ok[0] = !sessionEnded && attached && rowParams != null && mapInFront() && (!forPick || pickUntil != 0);
                if (ok[0]) setRowTouchable(false);
                done.countDown();
            }
        });
        try {
            if (!done.await(600, java.util.concurrent.TimeUnit.MILLISECONDS)) return false;   // 서비스가 끝나며 지워졌으면
        } catch (InterruptedException ignored) {
            return false;
        }
        return ok[0];
    }

    private void setRowTouchable(boolean touchable) {
        if (!attached || rowParams == null) return;
        if (touchable) rowParams.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        else rowParams.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        try {
            windows.updateViewLayout(web, rowParams);
        } catch (RuntimeException ignored) { }
    }

    private void detach() {
        detach("bar detached");
    }

    private void detach(String reason) {
        boolean wasAttached = attached;
        boolean wasMounted = wasAttached || standbyMounted;
        attached = false;   // 최우선 설정: 하위 closeSplitPanel/showPick/dismissPanel/closeSheet 의 syncGuide()가 GuideButton 을 재부착하지 못한다
        standbyMounted = false;
        splitInstantReveal = false;
        CallPopupHost.setNaviWants(false);
        if (exitingToHome) cancelHomeHandoff(false);
        splitPhase(OFF, 0f, 0L);
        cancelEntryFade();
        cancelPendingShrink();
        // 1.0.241: 콜드 이탈에서도 개별 removeViewImmediate·onPause 사이의 시차로 창이 따로 꺼지지 않게 먼저 일괄 숨긴다.
        hideAllMountedOverlaysImmediate();
        lastBarRailRef = -1; lastToldWinRef = -1;
        chrome.reset();
        chromeHiddenForVoice = false;
        splitOpenRequestedAt = 0;
        splitCloseRequestedAt = 0;
        handler.removeCallbacks(deferredSplitClose);
        splitClosePending = false;
        closeSplitPanel(reason);
        unmountParkedSplit();   // 1.0.119: 하단바가 떨어지면 투명 보관 칸도 창에서 뗀다(웹뷰는 보관)
        if (pickUntil != 0 || !currentPickMask.isEmpty()) showPick("");   // 다시 붙을 때 지난 좌표 찍기 단추가 남지 않게
        pickRescanPending = false;
        handler.removeCallbacks(pickRescan);
        pickToken++;
        if ("left navi".equals(reason)) {
            removeQcPull();
            removeSplitHandleViewOnly();
        } else {
            detachSkin();
        }
        dismissPanel();
        closeSheet();
        updatePopupEdge();   // 지도를 떠나면(후방 카메라·화면 꺼짐 포함) 팝업이 남아 있어도 버튼은 순정에 돌려준다
        queueStockButtons();   // 위의 늦춘 복원이 서비스 종료로 버려지지 않게 바로 처리
        removeGuide();
        removeCallBanner();
        removeClimateRailImmediate(0);
        ClimateSheetService.closeSide();
        clearVoiceOverlay();
        if (!wasMounted) return;
        // 하단바가 사라진 이유를 늘 남긴다(차에서 "K8HomeNavBar bar hidden" 으로 확인, 사용자 요청 2026-12-01)
        String hiddenLine = "bar hidden: " + reason + " screen=" + naviScreen + " exsl=" + exslSubScreen + " viewFalse=" + viewFalseStreak
            + " otherNavi=" + otherNaviStreak + " resumeIn=" + Math.max(0, resumeAfter - SystemClock.elapsedRealtime())
            + " state=" + lastNaviState + " trusted=" + naviMonitorTrusted();
        Log.i(TAG, hiddenLine);
        noteBarEvent(hiddenLine);
        try {
            windows.removeViewImmediate(web);
        } catch (RuntimeException failure) {
            Log.w(TAG, "Navigation row already detached", failure);
        }
    }

    @Override public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE) {
            if (standbyMode && standbyMounted) {
                endSession();
                return;
            }
            if (splitPanel == null && splitParkedMounted) {
                unmountParkedSplit();
            }
        }
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW
                || level == android.content.ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) {
            if (standbyMode) {
                endSession();
                return;
            }
            if (externalSplitWarm) dropExternalSplit();
            if (splitPanel == null && splitParked != null) dropParkedSplit();
            if (!attached && parkedBarWeb != null) {
                WebView pb = parkedBarWeb;
                parkedBarWeb = null;
                parkedBarReady = false;
                try { pb.removeJavascriptInterface("K8NavBar"); pb.destroy(); } catch (RuntimeException ignored) { }
            }
        }
    }

    @Override public void onLowMemory() {
        super.onLowMemory();
        onTrimMemory(android.content.ComponentCallbacks2.TRIM_MEMORY_COMPLETE);
    }

    @Override public void onDestroy() {
        io.github.k8home.bridge.net.CarBridgeService.removeWifiAudioListener(wifiAudioListener);
        if (activeService == this) activeService = null;
        getSharedPreferences("display", MODE_PRIVATE).unregisterOnSharedPreferenceChangeListener(displayListener);
        cancelHomeHandoff(false);
        dropExternalSplit();
        externalSplit = null;
        if (navHybrid != null) { navHybrid.stop(); navHybrid = null; }
        sessionEnded = true;
        sessionActive = false;
        CallPopupHost.setNaviWants(false);
        if (splitHybrid != null) splitHybrid.stop();
        stopSplitWeather();
        stopSplitVehicle();
        stopSplitMyDrive();
        dropExternalSplit();
        boolean wasReady = pageReady;
        pageReady = false;
        stopNaviStateMonitor();
        UsbMusicClient.get(this).removeListener(usbClientListener);
        UsbMusicClient.get(this).setClientActive("navbar", false, false);
        transport.close();
        coverArt.close();
        handler.removeCallbacksAndMessages(null);
        unregisterReceiver(receiver);
        if (splitStatusObserver != null) {
            try { getContentResolver().unregisterContentObserver(splitStatusObserver); } catch (RuntimeException ignored) { }
            splitStatusObserver = null;
        }
        route.stop(routeListener);
        detach("service destroyed");
        dropParkedSplit();
        listenStockSplit(false);
        if (web != null) {
            web.setOnTouchListener(null);
            if (ThemePrefs.navBar(this) && wasReady && parkedBarWeb == null) {
                web.onPause();
                parkedBarWeb = web;
                parkedBarReady = true;
            } else {
                web.removeJavascriptInterface("K8NavBar");
                web.destroy();
            }
            web = null;
        }
        if (skin != null) {
            skin.removeJavascriptInterface("K8NavBar");
            skin.destroy();
            skin = null;
        }
        if (naviBound) {
            unbindService(naviConnection);
            naviBound = false;
        }
        stockStateThread.quitSafely();
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) {
        return null;
    }

    private void toast(String message) {
        Toast.makeText(this, UiText.t(this, message), Toast.LENGTH_SHORT).show();
    }

    private static String quote(String value) {
        return WebJs.quote(value);
    }

    // 1.0.38 / 1.0.44 / 1.0.87: 전화 팝업(위쪽 배너(받기·끊기) ↔ 분할 화면 전체), 사이드 공조바(94px), 음성명령 pill 오버레이.
    private CallBannerView callBanner;
    private SplitCallView splitCallView;
    private int dismissedCallSeq = -1;
    private ClimateRailView climateRail;
    private android.widget.FrameLayout climateRailHost;
    private WindowManager.LayoutParams climateRailParams;
    private boolean railClimateSubscribed;
    private final ClimateController.Listener railClimateListener = new ClimateController.Listener() {
        @Override public void onClimateState(ClimateState state) {
            if (climateRail != null && !sessionEnded) climateRail.applyState(state);
        }
    };
    private VoiceOverlayView voiceOverlay;
    private boolean voiceActive, voiceListening, voiceStockScene;
    /** 1.0.142: 분할 칸·하단바·공조바 통합 전환 상태와 음성 세션. */
    private final ChromeTransition chrome = new ChromeTransition();
    private final ChromeTransition.VoiceHold voiceHold = new ChromeTransition.VoiceHold();
    private boolean chromeHiddenForVoice;
    /** 에뮬레이터 시험: 이 패키지가 앞이면 순정 음성 앱으로 본다(EMU_VOICE --es fg). */
    private static volatile String emuVoiceFg = "";
    private String voiceText = "", voiceScene = "";
    private final Runnable voiceTimeout = new Runnable() {
        @Override public void run() {
            clearVoiceOverlay();
        }
    };

    private static final long RAIL_ANIM_MS = ChromeTransition.MS;   // 1.0.142: 하단바 비율·창 폭 맞춤과 같은 시계
    private boolean lastBarSideClimate;
    private int lastBarRailRef = -1;
    private int lastToldWinRef = -1;   // 1.0.132: 하단바 웹에 마지막으로 알린 창 폭(1920 기준)
    private boolean railAnimatingOut;
    private void cancelPendingShrink() {
        handler.removeCallbacks(shrinkNavBarForRail);
    }
    private final Runnable shrinkNavBarForRail = new Runnable() {
        @Override public void run() {
            chrome.settled();
            if (sessionEnded || !attached || windows == null || web == null || rowParams == null) return;
            Point size = new Point();
            realDisplaySize(size);
            int dw = size.x > 0 ? size.x : REFERENCE_WIDTH;
            int targetW = navBarWidthPx(dw);
            if (rowParams.width != targetW) {
                rowParams.width = targetW;
                try { windows.updateViewLayout(web, rowParams); } catch (RuntimeException ignored) { }
            }
            tellBarSideClimate(activeRailRef(), false, dw, null);
            Log.i(TAG, "chrome settle: bar w=" + targetW + " ref=" + chrome.target());
        }
    };

    /** 하단바 웹에 공조바 폭·창 폭을 알린다(창 폭이 웹에 알린 값과 같고 애니메이션이 아니면 보내지 않음). */
    private void tellBarSideClimate(int ref, boolean animate, int dw, android.webkit.ValueCallback<String> done) {
        if (!pageReady || web == null) return;
        int winRef = currentWindowRefWidth(dw);
        lastToldWinRef = winRef;
        web.evaluateJavascript(
            "window.K8NavBarView&&window.K8NavBarView.setSideClimate&&window.K8NavBarView.setSideClimate("
                + (ref > 0) + "," + ref + "," + animate + "," + winRef + ")",
            done);
    }

    /** 현재 하단바 창이 차지하는 1920 기준 논리 폭(DPR 무관). 전체 창이면 1920, 축소 창이면 1826/1844. */
    private int currentWindowRefWidth(int displayWidth) {
        if (rowParams == null || displayWidth <= 0 || rowParams.width >= displayWidth) return REFERENCE_WIDTH;
        return Math.max(1, Math.round(rowParams.width * (float) REFERENCE_WIDTH / displayWidth));
    }

    /** 1.0.117: 우측 94px 사이드 공조바는 분할화면이 열려 있을 때만 표시한다(닫기·통화 양보 제외). */
    private boolean isSplitOpenForRail() {
        long now = SystemClock.elapsedRealtime();
        if (ownSplitPanel() && splitClosePending && splitPanel != null) return true;
        boolean closing = splitClosePending || (now - splitCloseRequestedAt < SPLIT_CLOSE_GRACE_MS);
        if (closing) return false;
        // 1.0.131: 전화가 와도 HMG 분할 모듈(!ownSplitPanel)은 분할 칸을 그대로 두고, 모듈 카드·테마 통화 카드(splitWidthPx)가
        // 공조바 94px 앞에서 끝나므로 공조바를 유지한다(전엔 전화 수신 때 공조바가 꺼지고 하단바가 1920으로 늘어났다).
        // 우리 분할 칸(ownSplitPanel)만 통화 때 순정 통화 화면에 자리를 내주므로(callYield) 그때만 숨긴다.
        if (PopupGuardService.callActive && ownSplitPanel()) return false;
        if (splitPanel != null || emuSplitPinned) return true;
        if (cachedSplit) return true;
        return ownSplitPanel() && now - splitOpenRequestedAt < SPLIT_OPEN_GRACE_MS;
    }

    /** 현재 화면 오른쪽에 공조바가 실제로 차지하는 기준 폭(1920 기준 px). 분할화면이 닫혀 있으면 0(우측 하단 빈 공간 방지). */
    private int activeRailRef() {
        if (sideClimateRailOn()) return isSplitOpenForRail() ? ThemePrefs.RAIL_OURS : 0;
        int cfg = ThemePrefs.sideClimateRailRef(this);
        return cfg > 0 && hmgRailShown && isSplitOpenForRail() ? cfg : 0;
    }

    /**
     * 1.0.131(이슈 #15 "공조를 끄면 오른쪽 하단이 비어 보임"): "align" 모드는 HMG 분할의 공조바(76px)가 있다고 가정해
     * 하단바를 늘 1844 로 줄였다. HMG 분할 설정에서 공조바를 끄거나(climate_rail) 공조바가 하단바 높이까지 내려오지 않으면
     * (rail_covers_footer=false) 그 76px 이 빈 지도로 남았다. 분할 앱의 공개 설정(content://kr.blackr.customsplit.config,
     * "snapshot", 읽기 전용)을 내비 진입·분할 열림 때 백그라운드에서 읽어 실제로 공조바가 하단까지 있을 때만 비운다.
     * 분할 앱이 없거나 읽기 실패면 예전처럼 76px(true) 유지.
     */
    private volatile boolean hmgRailShown = true;
    private static final android.net.Uri HMG_SPLIT_CONFIG = android.net.Uri.parse("content://kr.blackr.customsplit.config");

    private void refreshHmgRail() {
        if (!"align".equals(ThemePrefs.sideClimateMode(this))) return;
        final Context app = getApplicationContext();
        helperActions.execute(new Runnable() {
            @Override public void run() {
                boolean shown = true;
                try {
                    android.os.Bundle b = app.getContentResolver().call(HMG_SPLIT_CONFIG, "snapshot", null, null);
                    if (b != null) shown = b.getBoolean("climate_rail", false) && b.getBoolean("rail_covers_footer", true);
                } catch (RuntimeException unavailable) {
                    shown = true;
                }
                final boolean next = shown;
                handler.post(new Runnable() {
                    @Override public void run() {
                        if (next == hmgRailShown) return;
                        hmgRailShown = next;
                        Log.i(TAG, "hmg climate rail shown=" + next);
                        if (!sessionEnded) syncNavBarSideClimate(true);
                    }
                });
            }
        });
    }

    private boolean sideClimateAligned() {
        return activeRailRef() > 0;
    }

    private boolean sideClimateRailOn() {
        return ThemePrefs.sideClimateBar(this);
    }

    private int navBarWidthPx(int displayWidth) {
        int ref = activeRailRef();
        return ref > 0 ? Math.max(1, displayWidth - Math.round(ref * displayWidth / (float) REFERENCE_WIDTH)) : displayWidth;
    }

    private int splitLeftPx(int displayWidth) {
        return Math.round(displayWidth * 1280f / REFERENCE_WIDTH);
    }

    private int splitWidthPx(int displayWidth) {
        return Math.max(1, navBarWidthPx(displayWidth) - splitLeftPx(displayWidth));
    }

    /** 분할 패널 자체의 폭("rail" 모드면 공조바 94px 자리를 항상 비우고 연다. HMG 없는 align 모드에서는 640px 전체). */
    private int splitPanelWidthPx(int displayWidth) {
        int ref = sideClimateRailOn() ? ThemePrefs.RAIL_OURS : 0;
        int rightEdge = ref > 0 ? Math.max(1, displayWidth - Math.round(ref * displayWidth / (float) REFERENCE_WIDTH)) : displayWidth;
        return Math.max(1, rightEdge - splitLeftPx(displayWidth));
    }

    /**
     * 1.0.117: 사이드 공조바 활성 상태에 맞춰 하단바 창 폭과 내부 비율을 자연스러운 애니메이션으로 전환한다.
     * 1.0.142: ChromeTransition 으로 한 번만 계획한다. 목표(공조바 폭)가 같은 신호(분할 열림 신호 중복·폴링·리스너)는 진행 중
     * 전환을 건드리지 않는다. 전엔 두 번째 호출이 예약된 줄이기를 지우고 창 폭을 그 자리에서 바꿔 애니메이션 도중 폭이 튀었다.
     * 시작: 공조바 밀기(syncClimateRail)·하단바 비율 애니메이션이 같은 메시지에서 함께. 끝: SETTLE_MS 에 하단바 창 폭 맞춤.
     */
    private void syncNavBarSideClimate(boolean animate) {
        if (windows == null || !attached || exitingToHome || rowParams == null || web == null) return;
        Point size = new Point();
        realDisplaySize(size);
        int dw = size.x > 0 ? size.x : REFERENCE_WIDTH;
        int ref = activeRailRef();
        boolean on = ref > 0;
        int targetW = navBarWidthPx(dw);
        long now = SystemClock.uptimeMillis();
        final boolean triggerEntry = entryFadePending;
        final int revision = triggerEntry ? ++entryRevision : entryRevision;
        android.webkit.ValueCallback<String> entryDone = triggerEntry ? new android.webkit.ValueCallback<String>() {
            @Override public void onReceiveValue(String value) {
                if (entryRevision != revision || !entryFadePending) return;
                entryBarReady = true;
                revealEntryWhenReady();
            }
        } : null;
        int plan = chrome.plan(ref, animate && pageReady && !chromeHiddenForVoice
            && !entryFadePending && !entryRunning, now);
        lastBarSideClimate = on;
        lastBarRailRef = ref;
        if (plan == ChromeTransition.NONE) {
            if (chrome.inFlight(now)) {
                // 같은 목표의 중복 신호: 진행 중 전환 그대로(창 폭은 예약된 시각에 맞춘다)
                if (triggerEntry && pageReady) tellBarSideClimate(ref, false, dw, entryDone);
                return;
            }
            if (rowParams.width != targetW) {
                rowParams.width = targetW;
                try { windows.updateViewLayout(web, rowParams); } catch (RuntimeException ignored) { }
            }
            if (pageReady && (!animate || triggerEntry || currentWindowRefWidth(dw) != lastToldWinRef)) {
                tellBarSideClimate(ref, false, dw, entryDone);
            }
            return;
        }
        handler.removeCallbacks(shrinkNavBarForRail);
        if (plan == ChromeTransition.START && targetW < rowParams.width) {
            // 공조바가 들어온다: 넓은 창 그대로 비율만 애니메이션 → 끝나면(공조바가 덮은 뒤) 창을 줄인다.
            tellBarSideClimate(ref, true, dw, entryDone);
            handler.postDelayed(shrinkNavBarForRail, chrome.settleDelay(now));
            Log.i(TAG, "chrome transition: rail in ref=" + ref + " bar " + rowParams.width + "->" + targetW
                + " at +" + chrome.settleDelay(now) + "ms");
            return;
        }
        if (rowParams.width != targetW) {
            rowParams.width = targetW;
            try { windows.updateViewLayout(web, rowParams); } catch (RuntimeException ignored) { }
        }
        boolean anim = plan == ChromeTransition.START;
        tellBarSideClimate(ref, anim, dw, entryDone);
        if (anim) {
            // 공조바가 빠진다: 창은 먼저 넓히고(공조바 아래) 비율은 공조바 밀기와 같은 시간에.
            handler.postDelayed(shrinkNavBarForRail, chrome.settleDelay(now));
            Log.i(TAG, "chrome transition: rail out bar w=" + targetW);
        } else {
            chrome.settled();
        }
    }

    /** 설정 변경 시 실행 중인 하단바·공조바·분할창·전화/음성 팝업에 즉시 반영한다(1.0.83/1.0.131). */
    static void notifyOverlayPrefsChanged() {
        notifyOverlayPrefsChanged(null);
    }

    @SuppressWarnings("deprecation")
    static void notifyOverlayPrefsChanged(Context ctx) {
        final NavBarService svc = activeService;
        if (svc == null || svc.sessionEnded) {
            if (svc != null && svc.standbyMode && ctx != null && !ThemePrefs.navBar(ctx)) {
                svc.handler.post(new Runnable() {
                    @Override public void run() { if (svc.standbyMode) svc.endSession(); }
                });
            }
            if (ctx != null) {
                int cfgRail = ThemePrefs.sideClimateBar(ctx) ? ThemePrefs.RAIL_OURS : 0;
                try {
                    // Keep the cold-start gate closed while the navbar is enabled.
                    boolean managed = ThemePrefs.navBar(ctx);
                    ctx.getApplicationContext().sendStickyBroadcast(new Intent("io.github.k8home.SIDE_CLIMATE_RAIL")
                        .addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
                        .putExtra("rail", 0)
                        .putExtra("split_rail", cfgRail)
                        .putExtra("nav_phase", managed ? OFF : -1)
                        .putExtra("nav_visible", !managed)
                        .putExtra("navi_night", StockRoute.peekNight(ctx))
                        .putExtra("pid", android.os.Process.myPid()));
                } catch (RuntimeException ignored) { }
            }
            return;
        }
        svc.handler.post(new Runnable() {
            @Override public void run() {
                if (svc.sessionEnded) return;
                svc.applyOverlayPrefsLive();
            }
        });
    }

    private void applyOverlayPrefsLive() {
        if (windows != null && attached && rowParams != null && web != null) {
            Point size = new Point();
            realDisplaySize(size);
            if (splitPanel != null) {
                WindowManager.LayoutParams sp = (WindowManager.LayoutParams) splitPanel.getLayoutParams();
                int sw = splitPanelWidthPx(size.x);
                if (sp != null && sp.width != sw) {
                    sp.x = splitLeftPx(size.x);
                    sp.width = sw;
                    try { windows.updateViewLayout(splitPanel, sp); } catch (RuntimeException ignored) { }
                    syncExternalSplit();
                }
            }
            syncNavBarSideClimate(false);
        }
        refreshHmgRail();
        syncClimateRail();
        syncCallBanner();
        syncVoiceOverlay();
        syncGuide(route != null && route.snapshot().active);
        boolean lyricsOn = ThemePrefs.lyrics(this);
        if (!lyricsOn) {
            sheetLyricsOpen = false;
            splitLyricsOpen = false;
            refreshLyrics();
        }
        if (sheet != null && sheetReady) pushSheet();
        if (splitPanel != null && splitReady) evalSplit("lyricsEnabled(" + lyricsOn + ")");
        pollNow();
    }

    private final Runnable callBannerSyncPost = new Runnable() {
        @Override public void run() { syncCallBanner(); }
    };
    private final Runnable callBannerTick = new Runnable() {
        @Override public void run() {
            if (callBanner != null) callBanner.updateText();
            if (splitCallView != null) splitCallView.updateText();
            if ((callBanner != null || splitCallView != null) && PopupGuardService.callStartedAt > 0L) {
                handler.postDelayed(this, 1000L);
            }
        }
    };

    /** 1.0.112 (OverlayCoordinator): P1 안전(후방/AVM/화면꺼짐) 시 내비 오버레이 세션을 즉시 정리한다. */
    static void onSafetyCutoff(final String reason) {
        final NavBarService s = activeService;
        if (s == null || (s.sessionEnded && !s.standbyMode && !s.standbyMounted)) return;
        s.emuSplitPinned = false;
        s.removeClimateRailImmediate(0);
        s.closeSplitPanel(reason);
        s.endSession();
    }

    /** 1.0.112 (OverlayCoordinator): P2 통화 시작 시 P3 부가 모달(미디어 시트·경로 팝업·음성)을 즉시 양보시킨다. */
    static void onCallModalYield() {
        final NavBarService s = activeService;
        if (s == null || s.sessionEnded) return;
        // 1.0.131: 우리 분할 칸만 통화 때 양보한다. HMG 분할 모듈은 분할을 그대로 두므로 공조바도 함께 유지된다.
        if (ownSplitPanel()) {
            s.emuSplitPinned = false;
            s.closeSplitPanel("call started");
        }
        s.dismissPanel();
        s.closeSheet();
        s.clearVoiceOverlay();
        s.syncClimateRail();
        s.syncNavBarSideClimate(true);
    }

    private WindowManager.LayoutParams sheetParams;

    /** 1.0.259: 퀵시트·공조시트(전체/사이드) 등 다른 P3 모달이 열릴 때 내비 미디어 시트·경로 팝업이 겹쳐 남지 않게 닫는다. */
    static void closeModals() {
        final NavBarService s = activeService;
        if (s == null || s.sessionEnded) return;
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            s.dismissPanel();
            s.closeSheet();
        } else {
            s.handler.post(new Runnable() {
                @Override public void run() {
                    if (!s.sessionEnded) {
                        s.dismissPanel();
                        s.closeSheet();
                    }
                }
            });
        }
    }

    /** 1.0.194: 재생 팝업이 떠 있는데 같은 층에 하단바·공조바·분할 칸이 새로 붙으면 그 밑에 깔린다 → 팝업을 다시 위로. */
    static void bringSheetToFront() {
        final NavBarService s = activeService;
        if (s == null || s.sessionEnded || s.windows == null || s.sheet == null || s.sheetParams == null) return;
        try {
            s.windows.removeViewImmediate(s.sheet);
            s.windows.addView(s.sheet, s.sheetParams);
        } catch (RuntimeException failure) {
            Log.w(TAG, "media sheet re-raise failed", failure);
        }
    }

    /** 1.0.194: 음성 표시줄도 나중에 붙은 창 밑에 깔리지 않게 다시 위로. */
    static void bringVoiceToFront() {
        final NavBarService s = activeService;
        if (s == null || s.sessionEnded || s.windows == null || s.voiceOverlay == null
                || !(s.voiceOverlay.getLayoutParams() instanceof WindowManager.LayoutParams)) return;
        VoiceOverlayView v = s.voiceOverlay;
        WindowManager.LayoutParams lp = (WindowManager.LayoutParams) v.getLayoutParams();
        try {
            s.windows.removeViewImmediate(v);
            s.windows.addView(v, lp);
        } catch (RuntimeException failure) {
            Log.w(TAG, "voice overlay re-raise failed", failure);
        }
    }

    /** 순정 분할 창(2045)은 우리 팝업과 같은 층이라 나중에 열리면 팝업을 덮는다. 열림 알림 뒤 한 번만 다시 올린다. */
    private final Runnable raiseOverStockSplit = new Runnable() {
        @Override public void run() {
            if (!sessionEnded && cachedSplit) OverlayCoordinator.onWindowAttached(OverlayCoordinator.P5_CONTENT_SPLIT);
        }
    };

    /** 1.0.112 (OverlayCoordinator): TYPE_SYSTEM_ERROR(2010) 동일 층에서 P2 전화 배너·카드가 항상 P3~P5 위에 있도록 재정렬. */
    static void bringCallBannerToFront() {
        final NavBarService s = activeService;
        if (s == null || s.sessionEnded || s.windows == null) return;
        android.view.View v = s.splitCallView != null ? s.splitCallView : s.callBanner;
        if (v == null || !(v.getLayoutParams() instanceof WindowManager.LayoutParams)) return;
        WindowManager.LayoutParams lp = (WindowManager.LayoutParams) v.getLayoutParams();
        try {
            s.windows.removeViewImmediate(v);
            s.windows.addView(v, lp);
        } catch (RuntimeException failure) {
            Log.w(TAG, "call banner re-raise failed", failure);
        }
    }

    private void handleCallStateTransition(boolean active) {
        if (active == wasCallActive) return;
        wasCallActive = active;
        if (active) {
            callEndedAt = 0;
            handler.removeCallbacks(postCallResync);
            handler.removeCallbacks(deferredSplitClose);
            stockStateHandler.removeCallbacks(forceHideStockSplitButton);
            stockStateHandler.removeCallbacks(forceHideStockHandle);
            splitClosePending = false;
            splitOpenRequestedAt = 0;
            if (ownSplitPanel() && splitPanel != null) closeSplitPanel("call active");
            dismissPanel();
            closeSheet();
            ClimateSheetService.closeIfShown();
            QuickSheetService.closeIfShown();
            clearVoiceOverlay();
            syncClimateRail();
            syncNavBarSideClimate(true);
            Log.i(TAG, "call started: yielded split panel, modals and handle");
        } else {
            callEndedAt = SystemClock.elapsedRealtime();
            sampleStockState();
            handler.removeCallbacks(postCallResync);
            handler.postDelayed(postCallResync, CALL_END_SPLIT_GRACE_MS + 40L);
            Log.i(TAG, "call ended: resyncing stock split state before restoring");
        }
    }

    /** 1.0.131: 내비 화면이 순정 전화 팝업·순정 전화 분할 대신 테마 통화 배너/카드를 보여 줄 수 있는지 CallPopupHost 에 알린다. */
    private void syncNaviCallPopupHide() {
        boolean dismissed = PopupGuardService.callActive && PopupGuardService.callSessionSeq == dismissedCallSeq;
        boolean want = CallBannerView.ENABLED && attached && !sessionEnded && !exitingToHome
            && !"off".equals(ThemePrefs.callPopupMode(this))
            && !dismissed && !StockRadio.rearViewOnRecent(this, RECENT_STATE_MS);
        CallPopupHost.setNaviWants(want);
    }

    private void onUserCallAnswer() {
        if (CallPopupHost.request(1)) return;
        MediaWork.HANDLER.post(new Runnable() {
            @Override public void run() {
                final boolean ok = PopupGuardService.answerCall();
                if (!ok) {
                    handler.post(new Runnable() {
                        @Override public void run() { StockApps.open(NavBarService.this, StockApps.PHONE); }
                    });
                }
            }
        });
    }

    private void onUserCallRejectOrEnd() {
        if (CallPopupHost.request(2)) return;
        MediaWork.HANDLER.post(new Runnable() {
            @Override public void run() {
                final boolean ok = PopupGuardService.rejectOrHangupCall();
                if (!ok) {
                    handler.post(new Runnable() {
                        @Override public void run() { StockApps.open(NavBarService.this, StockApps.PHONE); }
                    });
                }
            }
        });
    }

    private void syncCallBanner() {
        syncNaviCallPopupHide();
        String mode = ThemePrefs.callPopupMode(this);
        boolean show = CallBannerView.ENABLED && attached && !sessionEnded && !exitingToHome && !chromeHiddenForVoice
            && !HomeActivity.isHomeResumed()
            && !searchSuspended && !isNaviSubScreen(naviScreen) && !exslSubScreen && !"off".equals(mode)
            && CallPopupHost.hookLive()   // 1.0.102: HMG 없으면 순정 팝업이 뜨므로 배너 안 띄움
            && PopupGuardService.callActive
            && PopupGuardService.callSessionSeq != dismissedCallSeq
            && !StockRadio.rearViewOnRecent(this, RECENT_STATE_MS);
        if (!show) {
            removeCallBanner();
            return;
        }
        boolean night = barNight == 1;
        Point size = new Point();
        realDisplaySize(size);
        int dw = size.x > 0 ? size.x : REFERENCE_WIDTH;
        int dh = size.y > 0 ? size.y : REFERENCE_HEIGHT;
        float s = dw / (float) REFERENCE_WIDTH;
        int splitLeft = splitLeftPx(dw);
        int splitW = splitWidthPx(dw);

        android.view.View.OnClickListener openClick = new android.view.View.OnClickListener() {
            @Override public void onClick(android.view.View v) { StockApps.open(NavBarService.this, StockApps.PHONE); }
        };
        android.view.View.OnClickListener closeClick = new android.view.View.OnClickListener() {
            @Override public void onClick(android.view.View v) {
                dismissedCallSeq = PopupGuardService.callSessionSeq;
                removeCallBanner();
                syncNaviCallPopupHide();
            }
        };
        android.view.View.OnClickListener ansClick = new android.view.View.OnClickListener() {
            @Override public void onClick(android.view.View v) { onUserCallAnswer(); }
        };
        android.view.View.OnClickListener rejClick = new android.view.View.OnClickListener() {
            @Override public void onClick(android.view.View v) { onUserCallRejectOrEnd(); }
        };

        if ("split".equals(mode)) {
            removeTopCallBannerOnly();
            int splitH = Math.round(dh * (REFERENCE_HEIGHT - ROW_HEIGHT) / (float) REFERENCE_HEIGHT);
            if (splitCallView == null) {
                try {
                    SplitCallView view = new SplitCallView(this, dw, ansClick, rejClick, openClick, closeClick);
                    view.setNight(night);
                    view.updateText();
                    WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                        splitW, splitH, WindowManager.LayoutParams.TYPE_SYSTEM_ERROR,
                        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                        PixelFormat.TRANSLUCENT);
                    lp.gravity = Gravity.TOP | Gravity.LEFT;
                    lp.x = splitLeft;
                    lp.y = 0;
                    lp.setTitle("K8HomeSplitCall");
                    windows.addView(view, lp);
                    splitCallView = view;
                    Log.i(TAG, "split call overlay attached x=" + splitLeft + " w=" + splitW);
                } catch (RuntimeException failure) {
                    Log.w(TAG, "split call attach failed", failure);
                    splitCallView = null;
                    return;
                }
            } else if (splitCallView.getLayoutParams() instanceof WindowManager.LayoutParams) {
                WindowManager.LayoutParams lp = (WindowManager.LayoutParams) splitCallView.getLayoutParams();
                if (lp.x != splitLeft || lp.width != splitW || lp.height != splitH) {
                    lp.x = splitLeft;
                    lp.width = splitW;
                    lp.height = splitH;
                    try { windows.updateViewLayout(splitCallView, lp); } catch (RuntimeException ignored) { }
                }
            }
            splitCallView.setNight(night);
            splitCallView.updateText();
        } else {
            removeSplitCallViewOnly();
            int pad = Math.round(12f * s);
            int bannerW = Math.max(Math.round(420f * s), Math.min(CallBannerView.widthPx(dw), splitW - pad * 2));
            int bannerX = splitLeft + Math.max(0, (splitW - bannerW) / 2);
            if (callBanner == null) {
                try {
                    CallBannerView view = new CallBannerView(this, dw, ansClick, rejClick, openClick, closeClick);
                    view.setNight(night);
                    view.updateText();
                    WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                        bannerW, CallBannerView.heightPx(dw), WindowManager.LayoutParams.TYPE_SYSTEM_ERROR,
                        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                        PixelFormat.TRANSLUCENT);
                    lp.gravity = Gravity.TOP | Gravity.LEFT;
                    lp.x = bannerX;
                    lp.y = Math.round(14f * s);
                    lp.setTitle("K8HomeCallBanner");
                    windows.addView(view, lp);
                    callBanner = view;
                    Log.i(TAG, "call banner attached x=" + bannerX + " w=" + bannerW);
                } catch (RuntimeException failure) {
                    Log.w(TAG, "call banner attach failed", failure);
                    callBanner = null;
                    return;
                }
            } else if (callBanner.getLayoutParams() instanceof WindowManager.LayoutParams) {
                WindowManager.LayoutParams lp = (WindowManager.LayoutParams) callBanner.getLayoutParams();
                if (lp.x != bannerX || lp.width != bannerW) {
                    lp.x = bannerX;
                    lp.width = bannerW;
                    try { windows.updateViewLayout(callBanner, lp); } catch (RuntimeException ignored) { }
                }
            }
            callBanner.setNight(night);
            callBanner.updateText();
        }
        handler.removeCallbacks(callBannerTick);
        if (PopupGuardService.callStartedAt > 0L) {
            handler.postDelayed(callBannerTick, 1000L);
        }
    }

    private void removeTopCallBannerOnly() {
        CallBannerView v = callBanner;
        callBanner = null;
        if (v == null || windows == null) return;
        try { windows.removeViewImmediate(v); } catch (RuntimeException ignored) { }
    }

    private void removeSplitCallViewOnly() {
        SplitCallView v = splitCallView;
        splitCallView = null;
        if (v == null || windows == null) return;
        try { windows.removeViewImmediate(v); } catch (RuntimeException ignored) { }
    }

    private void removeCallBanner() {
        handler.removeCallbacks(callBannerSyncPost);
        handler.removeCallbacks(callBannerTick);
        removeTopCallBannerOnly();
        removeSplitCallViewOnly();
    }

    // ── 1.0.83/1.0.94/1.0.117/1.0.130: 오른쪽 끝 세로 사이드 공조바(분할화면 열림 시에만 표시 · 94px / HMG 76px 정렬 동기화) ──
    private void syncClimateRail() {
        syncClimateRail(true);
    }

    private void syncClimateRail(boolean animate) {
        if (exitingToHome) return;
        animate = animate && !entryFadePending && !entryRunning;
        boolean activeMap = attached && !sessionEnded
            && !StockRadio.rearViewOnRecent(this, RECENT_STATE_MS) && windows != null;
        boolean show = sideClimateRailOn() && activeMap && isSplitOpenForRail();
        if (!show) {
            int fallbackRef = activeMap ? activeRailRef() : 0;
            if (!activeMap || !sideClimateRailOn() || !animate) {
                removeClimateRailImmediate(fallbackRef);
            } else {
                removeClimateRailAnimated(fallbackRef);
            }
            return;
        }
        if (climateRail != null && railAnimatingOut) {
            railAnimatingOut = false;
            climateRail.animate().cancel();
            if (animate) {
                climateRail.animate().translationX(0f).setDuration(RAIL_ANIM_MS)
                    .setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
            } else {
                climateRail.setTranslationX(0f);
            }
            railOwnsEdge = ownSplitPanel();
            tellSplitRail(ClimateRailView.RAIL_WIDTH_REF);
            queueStockButtons();
            startClimateRailFeed();
        } else if (climateRail == null) {
            try {
                Point size = new Point();
                realDisplaySize(size);
                int dw = size.x > 0 ? size.x : REFERENCE_WIDTH;
                int dh = size.y > 0 ? size.y : REFERENCE_HEIGHT;
                int railW = ClimateRailView.widthPx(dw);
                ClimateRailView view = new ClimateRailView(this, dw, new ClimateRailView.Listener() {
                    @Override public void onAction(String action, int value) { handleClimateRailAction(action, value); }
                });
                view.setNight(barNight == 1);
                view.setLanguage(ThemePrefs.language(this));
                // KitKat ViewRootImpl 소프트웨어 렌더는 루트 뷰 translationX 를 무시하므로 FrameLayout 래퍼 안의 자식 뷰를 슬라이드한다.
                android.widget.FrameLayout host = new android.widget.FrameLayout(this);
                host.setClipChildren(true);
                host.addView(view, new android.widget.FrameLayout.LayoutParams(
                    android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                    android.widget.FrameLayout.LayoutParams.MATCH_PARENT));
                WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    railW, dh, WindowManager.LayoutParams.TYPE_SYSTEM_ERROR,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT);
                lp.gravity = Gravity.TOP | Gravity.LEFT;
                lp.x = dw - railW;
                lp.y = 0;
                lp.alpha = chromeHiddenForVoice ? 0f
                    : ((entryFadePending || entryRunning) && rowParams != null) ? rowParams.alpha : 1f;
                if (chromeHiddenForVoice) lp.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
                lp.setTitle("K8HomeClimateRail");
                view.setTranslationX(animate ? railW : 0f);
                windows.addView(host, lp);
                OverlayCoordinator.onWindowAttached(OverlayCoordinator.P4_CHROME_BAR);
                climateRail = view;
                climateRailHost = host;
                climateRailParams = lp;
                railAnimatingOut = false;
                // 1.0.130: HMG 분할 모듈(!ownSplitPanel) 활성 시 SS_Button_Window 는 왼쪽(x=1200..1280)에 있어 공조바와 안 겹친다.
                // railOwnsEdge 로 숨기면 왼쪽 손잡이·카드 스와이프 닫기(stockClose)가 모두 막히므로 ownSplitPanel 일 때만 숨긴다.
                railOwnsEdge = ownSplitPanel();
                tellSplitRail(ClimateRailView.RAIL_WIDTH_REF);
                queueStockButtons();
                startClimateRailFeed();
                if (animate) {
                    view.animate().translationX(0f).setDuration(RAIL_ANIM_MS)
                        .setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
                }
                Log.i(TAG, "climate rail attached x=" + lp.x + " w=" + railW + " h=" + dh + " anim=" + animate);
            } catch (RuntimeException failure) {
                Log.w(TAG, "climate rail attach failed", failure);
                climateRail = null;
                climateRailHost = null;
                climateRailParams = null;
                return;
            }
        }
        climateRail.setNight(barNight == 1);
        climateRail.setLanguage(ThemePrefs.language(this));
    }

    /** 1.0.130: 홈 복귀 전환 중 공조바를 먼저 떼지 않고 터치만 막아 하단바와 동시에 크로스페이드 종료한다. */
    private void freezeClimateRailForHandoff() {
        if (railOwnsEdge) {
            railOwnsEdge = false;
            queueStockButtons();
        }
        if (railClimateSubscribed && climateController != null) {
            railClimateSubscribed = false;
            climateController.unsubscribe(railClimateListener);
        }
        if (climateRail != null) {
            climateRail.animate().cancel();
            if (!railAnimatingOut) climateRail.setTranslationX(0f);
        }
        if (climateRailHost != null && climateRailParams != null && windows != null) {
            climateRailParams.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            try { windows.updateViewLayout(climateRailHost, climateRailParams); } catch (RuntimeException ignored) { }
        }
    }

    private void startClimateRailFeed() {
        if (climateController == null) climateController = ClimateController.get(this);
        if (!railClimateSubscribed) {
            railClimateSubscribed = true;
            climateController.subscribe(ClimateController.SCOPE_FULL, railClimateListener);
        } else if (climateRail != null && !sessionEnded) {
            climateRail.applyState(climateController.latest());
        }
    }

    private void handleClimateRailAction(final String action, final int value) {
        if ("split-open".equals(action) || "split-close".equals(action)) {   // 1.0.88: 공조바 옆으로 밀기
            boolean on = "split-open".equals(action);
            if (on != cachedSplit && !sessionEnded && !splitRequestBusy) {
                Log.i(TAG, "climate rail swipe -> split " + (on ? "open" : "close"));
                if (on) {
                    openOurSplitThen(new Runnable() {
                        @Override public void run() {
                            if (!sessionEnded && !exitingToHome && !searchSuspended && !chromeHiddenForVoice
                                    && !isNaviSubScreen(naviScreen) && !exslSubScreen
                                    && (splitPanel != null || !ownSplitPanel()) && !splitClosePending) changeSplitScreen(true);
                        }
                    });
                } else {
                    beginOwnSplitClose();
                }
            }
            return;
        }
        if (climateController == null) climateController = ClimateController.get(this);
        climateController.dispatch(action, value);
    }

    /** 1.0.89/1.0.92/1.0.130/1.0.166: 분할 모듈에 공조바 폭(rail), 분할 예약 폭(split_rail), 내비 표시 여부(nav_visible)를 변경 시에만 알린다. */
    private int toldSplitRail = -1;
    private int toldSplitConfigRail = -1;
    private int toldPhase = -2;
    private int toldNight = -2;
    private long toldStart;
    @SuppressWarnings("deprecation")
    private void tellSplitRail(int rail) {
        int cfgRail = sideClimateRailOn() ? ThemePrefs.RAIL_OURS : 0;
        int phase = navPhase == OFF && !ThemePrefs.navBar(this) ? -1 : navPhase;
        int night = barNight >= 0 ? barNight : StockRoute.peekNight(this);
        long start = phase > PREPARE ? navStart : 0L;
        if (rail == toldSplitRail && cfgRail == toldSplitConfigRail && phase == toldPhase && night == toldNight && start == toldStart) return;
        try {
            sendStickyBroadcast(new Intent("io.github.k8home.SIDE_CLIMATE_RAIL")
                .addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
                .putExtra("rail", rail)
                .putExtra("split_rail", cfgRail)
                .putExtra("nav_visible", phase != OFF && phase != PREPARE && phase != LEAVE)
                .putExtra("nav_phase", phase)
                .putExtra("nav_start", start)
                .putExtra("nav_duration", navDuration)
                .putExtra("nav_from", navFrom)
                .putExtra("navi_night", night)
                .putExtra("pid", android.os.Process.myPid()));
            toldSplitRail = rail;
            toldSplitConfigRail = cfgRail;
            toldPhase = phase;
            toldNight = night;
            toldStart = start;
        } catch (RuntimeException failure) {
            Log.w(TAG, "split rail broadcast failed", failure);
        }
    }

    private void removeClimateRail() {
        removeClimateRailImmediate(0);
    }

    private void removeClimateRailImmediate(int splitRailRef) {
        if (railOwnsEdge) {
            railOwnsEdge = false;
            queueStockButtons();
        }
        tellSplitRail(splitRailRef);
        ClimateSheetService.closeSide();
        railAnimatingOut = false;
        ClimateRailView v = climateRail;
        android.widget.FrameLayout host = climateRailHost;
        climateRail = null;
        climateRailHost = null;
        climateRailParams = null;
        if (v != null) v.animate().cancel();
        if (host != null && windows != null) {
            try { windows.removeViewImmediate(host); } catch (RuntimeException ignored) { }
        }
        if (railClimateSubscribed && climateController != null) {
            railClimateSubscribed = false;
            climateController.unsubscribe(railClimateListener);
        }
    }

    /** 1.0.117: 분할화면 닫힘 시 공조바를 오른쪽으로 부드럽게 밀어내고 종료 직후 창을 제거한다(안전/종료 시에는 Immediate 경로로 0ms 제거). */
    private void removeClimateRailAnimated(int splitRailRef) {
        if (railOwnsEdge) {
            railOwnsEdge = false;
            queueStockButtons();
        }
        tellSplitRail(splitRailRef);
        ClimateSheetService.closeSide();
        if (railClimateSubscribed && climateController != null) {
            railClimateSubscribed = false;
            climateController.unsubscribe(railClimateListener);
        }
        final ClimateRailView v = climateRail;
        final android.widget.FrameLayout host = climateRailHost;
        if (v == null || host == null) {
            climateRail = null;
            climateRailHost = null;
            climateRailParams = null;
            return;
        }
        if (railAnimatingOut) return;
        if (windows == null) {
            climateRail = null;
            climateRailHost = null;
            climateRailParams = null;
            return;
        }
        railAnimatingOut = true;
        int slideW = v.getWidth() > 0 ? v.getWidth() : ClimateRailView.RAIL_WIDTH_REF;
        v.animate().cancel();
        v.animate().translationX(slideW).setDuration(RAIL_ANIM_MS)
            .setInterpolator(new android.view.animation.DecelerateInterpolator())
            .withEndAction(new Runnable() {
                @Override public void run() {
                    if (climateRail != v || !railAnimatingOut) return;
                    railAnimatingOut = false;
                    climateRail = null;
                    climateRailHost = null;
                    climateRailParams = null;
                    if (windows != null) {
                        try { windows.removeViewImmediate(host); } catch (RuntimeException ignored) { }
                    }
                    Log.i(TAG, "climate rail detached (animated)");
                }
            }).start();
    }

    private int emuClimateRail(Intent intent) {
        if (!isEmulator()) return START_NOT_STICKY;
        if (climateController == null) climateController = ClimateController.get(this);
        if (intent.getBooleanExtra("clear", false)) {
            climateController.setEmulatorOverride(null);
            return START_NOT_STICKY;
        }
        boolean stateOnly = intent.getBooleanExtra("state_only", false);
        if (!stateOnly) syncClimateRail();
        try {
            ClimateState.Builder b = new ClimateState.Builder();
            String dr = intent.getStringExtra("dr");
            String ps = intent.getStringExtra("ps");
            String out = intent.getStringExtra("outside");
            if (dr != null) b.driver = ClimateState.cabinTempFromStock(Double.parseDouble(dr));
            if (ps != null) b.passenger = ClimateState.cabinTempFromStock(Double.parseDouble(ps));
            if (out != null) b.outside = Double.parseDouble(out);
            int unitRaw = intent.getIntExtra("unit", 0);
            b.unit = unitRaw == 2 ? 1 : (unitRaw == 1 || unitRaw == 0 ? unitRaw : 0);
            b.blower = intent.getIntExtra("fan", 2);
            b.power = intent.getIntExtra("power", 1);
            b.auto = intent.getIntExtra("auto", 1);
            b.ac = intent.getIntExtra("ac", 1);
            b.mode = intent.getIntExtra("mode", 1);
            b.sync = intent.getIntExtra("sync", 0);
            int intakeRaw = intent.getIntExtra("intake", 0);
            b.intake = ClimateState.normalizeIntake(intakeRaw);
            b.drv = intent.getIntExtra("drv_seat", 2);
            b.ast = intent.getIntExtra("ps_seat", 2);
            b.rl = intent.getIntExtra("rl_seat", 2);
            b.rr = intent.getIntExtra("rr_seat", 2);
            b.drvOpt = intent.getIntExtra("drv_opt", -1);
            b.astOpt = intent.getIntExtra("ps_opt", -1);
            b.rlOpt = intent.getIntExtra("rl_opt", -1);
            b.rrOpt = intent.getIntExtra("rr_opt", -1);
            b.swOpt = intent.getIntExtra("sw_opt", -1);
            b.wheelState = intent.getIntExtra("wheel", -1);
            b.frontControl = intent.getIntExtra("front_ctrl", -1);
            b.frontMtc = intent.getIntExtra("front_mtc", -1);
            String cMode = intent.getStringExtra("climate_mode");
            if (cMode != null) b.climateMode = cMode;
            b.purifier = intent.getIntExtra("purifier", -1);
            b.airClean = intent.getIntExtra("air_clean", -1);
            b.rearDefog = intent.getIntExtra("rear_defog", -1);
            b.rearDefogOpt = intent.getIntExtra("rear_defog_opt", -1);
            b.defog = ClimateState.isDefogMode(b.mode) ? 1 : 0;
            ClimateState injected = b.build();
            climateController.setEmulatorOverride(injected);
            if (climateRail != null) climateRail.applyState(injected);
        } catch (Exception ignored) { }
        return START_NOT_STICKY;
    }

    // ── 1.0.83: 음성명령 상단 가운데 pill 오버레이 (VoiceSkin / VoiceSceneGate 스타일) ──
    private static String extractVoiceScene(Intent intent) {
        if (intent == null) return "";
        String[] keys = { "scene", "SCENE", "vr_scene", "state", "STATE" };
        for (String k : keys) {
            String v = intent.getStringExtra(k);
            if (v != null && !v.trim().isEmpty()) return v.trim();
        }
        return "";
    }

    private static String extractVoiceText(Intent intent) {
        if (intent == null) return "";
        String[] keys = { "text", "TEXT", "partial", "utterance", "vr_text", "prompt", "result" };
        for (String k : keys) {
            String v = intent.getStringExtra(k);
            if (v != null && !v.trim().isEmpty()) return v.trim();
        }
        return "";
    }

    private void handleVoiceEvent(boolean active, String scene, String text, boolean listening) {
        long nowVoice = SystemClock.elapsedRealtime();
        if (active) voiceHold.start(nowVoice);
        else voiceHold.end(nowVoice);
        voiceActive = active;
        voiceScene = scene == null ? "" : scene;
        voiceText = text == null ? "" : text;
        voiceListening = listening;
        handler.removeCallbacks(voiceTimeout);
        if (active) {
            handler.postDelayed(voiceTimeout, 20000L);
            Log.i(TAG, "voice start scene=" + voiceScene + " allow=" + VoiceOverlayView.shouldShowForScene(voiceScene));
        } else {
            Log.i(TAG, "voice end");
        }
        syncVoiceOverlay();
    }

    private int emuVoice(Intent intent) {
        if (!isEmulator()) return START_NOT_STICKY;
        String state = intent.getStringExtra("state");
        String text = intent.getStringExtra("text");
        String fg = intent.getStringExtra("fg");
        if (fg != null) emuVoiceFg = fg;
        if ("stock".equalsIgnoreCase(state)) {   // 1.0.142: HMG VoiceSkin 의 순정 결과 화면 알림(VOICE_STOCK_SCENE) 흉내
            onVoiceStockScene("emu");
        } else if ("end".equalsIgnoreCase(state)) {
            handleVoiceEvent(false, "", "", false);
        } else if ("list".equalsIgnoreCase(state)) {
            handleVoiceEvent(true, "Scene_RESULT_LIST", text, false);
        } else if ("no_recog".equalsIgnoreCase(state)) {
            handleVoiceEvent(true, "Scene_NO_RECOG_EXIT", text, false);
        } else if ("partial".equalsIgnoreCase(state)) {
            handleVoiceEvent(true, "Scene_PARTIAL_RESULT", text, true);
        } else {
            handleVoiceEvent(true, "Scene_MAINMENU", text, true);
        }
        pollNow();
        return START_NOT_STICKY;
    }

    private void onVoiceStockScene(String from) {
        voiceStockScene = true;
        voiceHold.stockScene(SystemClock.elapsedRealtime());
        clearVoiceOverlay();
        Log.i(TAG, "voice stock scene (" + from + "): hide bar/rail in place, keep session");
        pollNow();
    }

    private static boolean isVoiceForeground(ComponentName fg) {
        if (fg == null) return false;
        String pkg = fg.getPackageName();
        if ("com.mobis.voicehandler".equals(pkg)) return true;
        String emu = emuVoiceFg;
        return !emu.isEmpty() && isEmulator() && emu.equals(pkg);
    }

    /**
     * 1.0.142: 순정 음성 결과 화면 동안 하단바·공조바·우리 분할 칸을 창에서 떼지 않고 투명·터치 통과로만 숨긴다(다시 보일 때
     * 웹뷰 다시 불러오기·첫 그리기 없이 같은 모양 그대로). 되돌릴 때는 하단바 진입과 같은 짧은 페이드로 함께 보인다.
     */
    private void setChromeHidden(boolean hidden, String why) {
        if (hidden == chromeHiddenForVoice) return;
        if (hidden && !attached) return;
        chromeHiddenForVoice = hidden;
        String line = "chrome " + (hidden ? "hidden" : "shown") + " (" + why + ") split=" + cachedSplit + " rail=" + (climateRail != null);
        Log.i(TAG, line);
        noteBarEvent(line);
        setChromeTouchable(!hidden);
        setExternalSplitHidden(hidden || sheet != null);
        if (hidden) {
            splitPhase(OFF, 0f, 0L);
            cancelEntryFade();
            applyOverlayAlpha(0f);
            removeGuide();
            removeCallBanner();
            detachSkin();
            dismissPanel();
            closeSheet();
            ClimateSheetService.closeIfShown();
            QuickSheetService.closeIfShown();
        } else {
            cancelEntryFade();
            entryFadePending = true;
            startEntryFadeIn();
        }
    }

    private void setChromeTouchable(boolean touchable) {
        if (windows == null) return;
        setRowTouchable(touchable);
        if (climateRailHost != null && climateRailParams != null) {
            if (touchable) climateRailParams.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            else climateRailParams.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            try { windows.updateViewLayout(climateRailHost, climateRailParams); } catch (RuntimeException ignored) { }
        }
        if (splitPanel != null && splitPanel.getLayoutParams() instanceof WindowManager.LayoutParams) {
            WindowManager.LayoutParams sp = (WindowManager.LayoutParams) splitPanel.getLayoutParams();
            if (touchable) sp.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            else sp.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            try { windows.updateViewLayout(splitPanel, sp); } catch (RuntimeException ignored) { }
        }
        if (skinAttached && skin != null && skin.getLayoutParams() instanceof WindowManager.LayoutParams) {
            WindowManager.LayoutParams sk = (WindowManager.LayoutParams) skin.getLayoutParams();
            if (touchable) sk.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            else sk.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            try { windows.updateViewLayout(skin, sk); } catch (RuntimeException ignored) { }
        }
    }

    private void syncVoiceOverlay() {
        // 1.0.103/1.0.146: HMG K8 분할 모듈(VoiceSkin)이 살아 있으면 테마 표시줄을 중복 띄우지 않는다.
        // 1.0.174(#26/#27): attached 제한을 풀어 홈·전환·8인치 화면에서도 음성 오버레이를 표시한다.
        boolean allowed = ThemePrefs.voiceOverlay(this) && voiceActive
            && !CallPopupHost.hookSeen() && !CallPopupHost.splitModuleLive()
            && VoiceOverlayView.shouldShowForScene(voiceScene)
            && !sessionEnded && !exitingToHome && !PopupGuardService.isCallActiveRecent(this, RECENT_STATE_MS)
            && !StockRadio.rearViewOnRecent(this, RECENT_STATE_MS) && windows != null;
        if (!allowed) {
            removeVoiceOverlay();
            return;
        }
        PopupGuardService.dismissVoiceOverlay();
        boolean night = barNight == 1;
        if (voiceOverlay == null) {
            try {
                Point size = new Point();
                realDisplaySize(size);
                int dw = size.x > 0 ? size.x : REFERENCE_WIDTH;
                float s = VoiceOverlayView.scaleForWidth(dw);
                VoiceOverlayView view = new VoiceOverlayView(this, dw, new android.view.View.OnClickListener() {
                    @Override public void onClick(android.view.View v) {
                        clearVoiceOverlay();
                    }
                });
                view.setNight(night);
                view.update(voiceText, voiceListening);
                WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    VoiceOverlayView.widthPx(dw), VoiceOverlayView.heightPx(dw),
                    WindowManager.LayoutParams.TYPE_SYSTEM_ERROR,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                    PixelFormat.TRANSLUCENT);
                lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
                lp.y = Math.round(18f * s);
                lp.setTitle("K8HomeVoiceOverlay");
                windows.addView(view, lp);
                voiceOverlay = view;
                Log.i(TAG, "voice overlay attached (" + dw + "x" + size.y + ")");
            } catch (RuntimeException failure) {
                Log.w(TAG, "voice overlay attach failed", failure);
                voiceOverlay = null;
                return;
            }
        }
        voiceOverlay.setNight(night);
        voiceOverlay.update(voiceText, voiceListening);
    }

    /** 1.0.108: 통화 진입·내비 이탈·닫기 시 음성 세션을 완전히 정리해 이후 부활·무한 잔류를 막는다. */
    private void clearVoiceOverlay() {
        voiceActive = false;
        voiceListening = false;
        voiceScene = "";
        voiceText = "";
        removeVoiceOverlay();
    }

    private void removeVoiceOverlay() {
        if (!voiceActive) handler.removeCallbacks(voiceTimeout);
        VoiceOverlayView v = voiceOverlay;
        voiceOverlay = null;
        if (v == null || windows == null) return;
        try { windows.removeViewImmediate(v); } catch (RuntimeException ignored) { }
    }
}
