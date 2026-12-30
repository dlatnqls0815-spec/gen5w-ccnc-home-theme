package io.github.k8home;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.Debug;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.View;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 1.0.56(시험) 홈 지도 칸을 순정 3D 대신 직접 그리는 주행 방향 2D 지도(ccNC 색: 청록 경로선·흰 진행 화살표).
 * 위치·방향 = 순정 GPS 방송(StockRoute), 도로·건물·이름 = OSM 자료(Map2dData), 경로선 = 순정 다음 회전으로 어림(Map2dRoute).
 *
 * 그리기: 작업 스레드가 차 둘레를 북쪽 위로 큰 그림(base, RGB_565) 한 장에 미리 그려 두고, 화면은 매 프레임 그 그림을
 * 차 위치·방향만큼 옮기고 돌려 붙인다(가벼움). 차가 그림 가장자리에 가까워지거나 축척·주야간이 바뀌면 새로 그린다.
 * 글자(건물·장소·도로 이름)는 매 프레임 바로 세워 그린다.
 *
 * 1.0.58: UI 스레드(onDraw·경로 계산)는 매 프레임 객체를 만들지 않는다(위치 배열·글자 자리 상자·경로선 Path 를 필드로 다시 씀).
 * 꺾쇠는 Path 하나로 미리 만들어 한 번에 그리고, 도로 이름은 놓을 구간(가장 긴 구간)을 작업 스레드에서 미리 골라 둔다.
 *
 * 1.0.60 도로 자석(표시 전용 맵 매칭): GPS 가 올 때마다(1초) 진행 방향과 맞는 가까운 도로(Map2dRoute.snap)로의 차이를
 * 보정값으로 정하고, 위치 보간과 같은 시간에 이전 보정값에서 새 보정값으로 옮긴다(튀지 않음). 12 m 안은 완전히,
 * 28 m 까지 점점 약하게, 그 밖은 GPS 그대로(주차장·지도에 없는 길). 방향도 도로와 15° 안이면 도로 방위로(30° 까지 약하게).
 * 거의 멈춰 있으면 보정값을 그대로 둔다. 경로선 계산(trace)은 예전처럼 GPS 원래 위치·방향으로 한다(정확도 시험 그대로).
 */
final class Map2dView extends View {
    interface Listener {
        void readyChanged(boolean ready);
        void scaleChanged(int mode, int meters);
        /** 홈이 안 보이는 동안 부탁한 바탕이 새로 준비됐다. */
        void idleReady();
    }

    static final int SCALE_AUTO = 0, SCALE_50 = 1, SCALE_100 = 2;
    private static final float PPM_50 = 2.0f;
    private static final float PPM_100 = 1.0f;
    private static final float PPM_200 = 0.72f;

    private static final String TAG = "K8Map2d";
    // 1.0.143(이슈 #19 "경로선이 자주 이탈했다 정상화·점선"): 진단 로그(logcat 은 저장 직전 약 2분뿐)에 경로 판정 흐름을
    // 남긴다. 좌표·도로 이름은 넣지 않는다(진단 로그는 이슈에 공개로 올라온다). 최근 24건, 같은 줄 반복은 횟수만.
    private static final String[] DIAG = new String[24];
    private static int diagCount, diagRepeat;
    private static String diagLast = "";

    static void diag(String event) {
        String key = event.replaceAll("[0-9]+ms$", "");
        synchronized (DIAG) {
            if (key.equals(diagLast) && diagCount > 0) { diagRepeat++; return; }
            String t = new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(new java.util.Date());
            if (diagRepeat > 0 && diagCount > 0) {
                int i = (diagCount - 1) % DIAG.length;
                DIAG[i] = DIAG[i] + " (x" + (diagRepeat + 1) + ")";
            }
            diagRepeat = 0;
            diagLast = key;
            DIAG[diagCount++ % DIAG.length] = t + " " + event;
        }
    }

    static void logRouteEventsForDiagnostics() {
        synchronized (DIAG) {
            int n = Math.min(diagCount, DIAG.length);
            Log.i("K8Diag", "map2d route events (" + n + "/" + diagCount + ")" + (diagRepeat > 0 ? " last x" + (diagRepeat + 1) : "") + ":");
            for (int k = diagCount - n; k < diagCount; k++) Log.i("K8Diag", "map2d " + DIAG[k % DIAG.length]);
        }
    }
    private static final float CAR_Y = 0.66f;
    /** 글자·차 표시 크기 기준: 화면 높이(차 720px). 지도 칸 높이로 잡으면 카드 크기에 따라 너무 작아진다. */
    private float unit() {
        if (unitCache <= 0) unitCache = Math.max(480, getResources().getDisplayMetrics().heightPixels) / 720f;
        return unitCache;
    }
    /** 1.0.126: 지도 안 표시(내 차·도착 핀) 크기 단위. 8인치(16:9)는 지도 칸이 좁은 만큼 줄인다(MapMotionView 와 같은 배수). */
    private float markUnit() {
        return unit() * MapMotionView.aspectScale(getResources(), getWidth(), getHeight());
    }
    private float unitCache;
    private static final int MAX_TILES = 24;

    private final Listener listener;
    private final HandlerThread thread;
    private final Handler worker;
    /** 1.0.111: 목적지 직접 길찾기 전용 워커(큰 그림 렌더·UI 와 독립). */
    private final HandlerThread routeThread;
    private final Handler routeWorker;
    private final Handler ui = new Handler(Looper.getMainLooper());

    private volatile Map2dData data;
    private boolean day;
    private int speed = -1;
    private boolean active;
    /** 1.0.188/1.0.191: 홈 좌우 스와이프 중에는 frameTick 뿐 아니라 GPS·경로·타일 invalidate()도 전부 유예해 WebView 넘김 끊김을 막는다. */
    private boolean swipePaused;
    private boolean pendingRedrawWhilePaused;

    @Override public void invalidate() {
        if (swipePaused) {
            pendingRedrawWhilePaused = true;
            return;
        }
        super.invalidate();
    }

    @Override public void postInvalidate() {
        if (swipePaused) {
            pendingRedrawWhilePaused = true;
            return;
        }
        super.postInvalidate();
    }

    void setSwipePaused(boolean paused) {
        if (swipePaused == paused) return;
        swipePaused = paused;
        if (paused) {
            removeCallbacks(frameTick);
        } else if (active) {
            boolean need = pendingRedrawWhilePaused;
            pendingRedrawWhilePaused = false;
            if (need) super.invalidate();
            else super.invalidate();
        }
    }

    // 위치(단위 좌표)·방향 보간
    private boolean hasFix;
    private double fromX, fromY, toX, toY;
    private float fromH, toH;
    private long fromT, toT, lastFixAt;
    // 1.0.60 도로 자석: 보간 위치·방향에 더하는 보정값(단위 좌표·도). from→to 를 위치 보간과 같은 시간(fromT..toT)에 옮긴다.
    private double offFromX, offFromY, offToX, offToY;
    private float hOffFrom, hOffTo;
    private int snapC = -1;
    private final Map2dMatcher matcher = new Map2dMatcher();
    /** 1.0.153: 이만큼 이어서 맞춘 뒤에는 GPS 가 더 밀려도(25 m 까지 완전히, 45 m 까지 점점 약하게) 그 도로를 믿는다. */
    private static final int SNAP_SURE = 4;
    private static final double SNAP_SURE_M = 25;
    /**
     * 1.0.154: 안내선을 시작하는 자리·방향·도로 id. 맞춘 도로를 믿을 만하면 그 도로 위 자리, 아니면(막 꺾는 중·지도에 없는 길)
     * GPS 원래 자리에 -1. 예전엔 늘 GPS 원래 자리라 차 표시는 큰길인데 안내선만 옆 골목에서 시작했다.
     */
    private double navX, navY;
    private float navH;
    private int navRoad = -1;
    private static final float NAV_TURNING = 25f;
    /** 1.0.154: 목적지까지 직접 찾은 선이 바로 앞에서 순정 회전 안내를 따라간 선과 다른 길로 감(이때는 뒤의 것을 그린다). */
    private boolean planLeavesNear;
    private boolean snapped;
    private final double[] snapBuf = new double[4];
    private static final double SNAP_FULL_M = 12;
    private static boolean snapOn = true;

    // 축척(px/m): 50m = 2.0, 100m = 1.0, 고속 200m = 0.72
    private int scaleMode = SCALE_AUTO;
    private float targetPpm = PPM_50, zoomFrom = PPM_50;
    private long zoomAt;
    private static final long ZOOM_MS = 700;

    // 회전 안내 → 경로선
    /** 1.0.57: 순정 남은 회전 목록(최대 5개). 없으면 null. */
    private Map2dRoute.Turn[] turns;
    private String turnsLogged = "", routeStopLogged = "";
    /** 회전 목록을 받은 때의 차 자리: 다음 목록이 올 때까지 그 뒤 간 거리만큼 첫 회전 m 를 줄인다(GPS 는 1초, 회전 거리는 늦게 바뀜). */
    private double turnsAtX, turnsAtY;
    private Map2dRoute.Result route;
    private double routeCx, routeCy;
    /** 1.0.64/1.0.93: 회전 통과·경로 이탈(off-route) 뒤 다음 안내가 올 때까지 기존 경로선 유지 한도. */
    private static final long ROUTE_HOLD_MS = 45000;
    private static final double ROUTE_HOLD_M = 1200;
    private static final long FOLLOW_HOLD_MS = 8000;
    private static final double FOLLOW_HOLD_M = 120;
    /** 1.0.75: 차가 이보다 덜 움직였으면(정차·신호 대기) 시간과 관계없이 직전 경로선을 둔다. */
    private static final double ROUTE_STILL_M = 30;
    /** 1.0.93: 기존 경로선에서 이 거리(m) 넘게 벗어나면 경로 이탈(off-route)로 보고 다음 안내 수신 전까지 기존 선을 유지한다. */
    private static final double ROUTE_OFFROUTE_M = 30;
    private static final long ROUTE_OFFROUTE_MAX_MS = 90000;
    /** 1.0.75: 순정 길안내 중인가(StockRoute). 회전 안내가 아직 없어도 지금 길을 따라 선을 그린다. */
    private boolean guiding;
    private long routeOkAt;
    /** 1.0.156: 지금 선을 만든 회전 목록, 그 선이 아직 맞다고 본 마지막 시각(회전 앞뒤에서 지키는 동안 갱신). */
    private Map2dRoute.Turn[] routeList;
    private Map2dRoute.Graph routeGraph;
    private long routeTrustAt;
    private static final long ROUTE_TURN_MS = 20000L;
    private int turnSigSeq, routeTurnSeq = -1, lastFirstMeters = -1;
    private String lastTurnSig = "";
    private int lastRouteStartId = -1, lastRouteTurnId = -1;
    // 1.0.58: 경로선·꺾쇠·회전 화살표 Path 는 다시 쓴다(routeReady = 지금 route·routeBase 로 만들어 둠)
    private final Path routePath = new Path(), predRoutePath = new Path(), turnArrow = new Path(), chevronPath = new Path();
    private final DashPathEffect predDash = new DashPathEffect(new float[] {18f, 12f}, 0f);
    private boolean routeReady, hasConfirmedRoute, hasPredRoute, hasTurnArrow, hasChevrons;
    private float[] routeBp = new float[256], arrowPts = new float[64];
    private int routeBpN;   // routeBp 안 점 개수(1.0.79 이름표가 경로선을 덮지 않게)
    private Base routeBase;
    // 1.0.111: 목적지 기반 전체 경로(직접 길찾기 + 순정 대조 + 회전 경유 재탐색 + 예상 경로 흐림)
    private boolean hasDest;
    private double destX, destY;
    private int destWaypoints, stockTotalMeters = -1, destRouteEpoch;
    private Map2dDestRoute.Plan destPlan;
    private volatile int ufiCachedSeq = -1;
    private volatile ExternalUfiRoute.Resolved ufiCachedResolved;
    private final StockCenterRoute.Listener centerRouteListener = new StockCenterRoute.Listener() {
        @Override public void onCenterRouteChanged() {
            ufiCachedSeq = -1;
            ufiCachedResolved = null;
            if (hasDest && (guiding || turns != null)) scheduleDestRoute(true);
        }
    };
    private int destReqSeq;
    private int destInFlight;
    private long lastDestReqAt, lastCrossCheckAt;
    private double routeBuiltAtX, routeBuiltAtY;
    private String destPlanLogged = "";

    private volatile Base base;
    private Bitmap spare;
    private boolean spareFree;
    private boolean rendering, readySent;
    private long renderStartedAt;

    private final Paint bmpPaint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint halo = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    // 1.0.58: 글자 자리 상자는 미리 만든 것을 다시 쓴다(매 프레임 new RectF 없음)
    private RectF[] placed = new RectF[48];
    private int placedN;
    private final RectF probe = new RectF();
    private final String[] usedRoads = new String[8];
    private int usedRoadN;
    // 1.0.79: 한 화면에 같은 이름(예: OSM 윤곽 이름 + 상가정보 점 이름) 두 번 안 쓰기
    private final String[] shownNames = new String[64];
    private int shownNameN;
    private final double[] posBuf = new double[2];
    private final StringBuilder turnsKey = new StringBuilder();

    // ---- 색(docs/map2d-concept.html 과 같은 계열) ----
    static final class Pal {
        int land, forest, park, water, bldg, bldgEdge, rail, ink, haloC, roadInk, hospital, parkInk, station, note;
        final int[] casing = new int[8], fill = new int[8];
        /** 1.0.66/1.0.190: 경로선(테두리·안)·진행 화살촉·회전 화살표(테두리·안)·차 표시 모양(테마 번호). 기본 ccNC 는 순정 매뉴얼 에메랄드 그린(#1CA075/#0F6B4E). */
        int routeCase = 0xFF0F6B4E, routeFill = 0xFF1CA075, chevron = 0xFFFFFFFF, arrowCase = 0xFF23323C, arrowFill = 0xFFFFFFFF;
        int car;
    }

    // 1.0.66: 테마별 지도 색·차 표시(테마 선택은 index.html → K8Host.setHomeThemeStyle). 0 기본 ccNC · 1 크리스마스 · 2 카피바라 · 3 치즈냥 · 4 시티팝 · 5 이니셜D
    static final int TH_NONE = 0, TH_XMAS = 1, TH_CAPY = 2, TH_CAT = 3, TH_CITY = 4, TH_INITIALD = 5;
    private static final Pal[] PALS = new Pal[12];
    static {
        for (int t = 0; t < 6; t++) {
            PALS[t * 2] = palette(true, t);
            PALS[t * 2 + 1] = palette(false, t);
        }
    }

    static Pal pal(boolean day) { return pal(day, TH_NONE); }

    static Pal pal(boolean day, int theme) {
        if (theme == TH_INITIALD) day = false;
        return PALS[Math.max(0, Math.min(5, theme)) * 2 + (day ? 0 : 1)];
    }

    static int themeOf(String season) {
        if ("christmas".equals(season)) return TH_XMAS;
        if ("capybara".equals(season)) return TH_CAPY;
        if ("cheesecat".equals(season)) return TH_CAT;
        if ("citypop".equals(season)) return TH_CITY;
        if ("initiald".equals(season)) return TH_INITIALD;
        return TH_NONE;
    }

    private static int mix(int a, int b, float t) {
        int ar = (a >> 16) & 255, ag = (a >> 8) & 255, ab = a & 255, br = (b >> 16) & 255, bg = (b >> 8) & 255, bb = b & 255;
        return 0xFF000000 | (Math.round(ar + (br - ar) * t) << 16) | (Math.round(ag + (bg - ag) * t) << 8) | Math.round(ab + (bb - ab) * t);
    }

    private static Pal palette(boolean day, int theme) {
        Pal p = palette(day);
        p.car = theme;
        int tint;
        switch (theme) {
            case TH_XMAS:
                if (day) {
                    p.land = 0xFFF1EEE8; p.forest = 0xFFDCE6D2; p.park = 0xFFBFDCC2; p.water = 0xFF9CCBE6;
                    p.bldg = 0xFFDCD5CC; p.bldgEdge = 0xFFC8BFB3; p.ink = 0xFF3A3028; p.roadInk = 0xFF6E5E4E;
                    p.routeCase = 0xFF8A2430; p.routeFill = 0xFFD9434F;
                } else {
                    p.land = 0xFF141B2B; p.forest = 0xFF17282A; p.park = 0xFF1C4436; p.water = 0xFF1F3F63;
                    p.bldg = 0xFF323E58; p.bldgEdge = 0xFF3E4B67; p.ink = 0xFFF3EBDD; p.haloC = 0xFF141B2B; p.roadInk = 0xFFE8DCC4;
                    p.routeCase = 0xFF6B4E1E; p.routeFill = 0xFFE8C46A; p.chevron = 0xFF8E1F2A; p.arrowCase = 0xFF6B1A22;
                }
                tint = day ? 0xFFC9A46A : 0xFFC6A76C;
                break;
            case TH_CAPY:
                if (day) {
                    p.land = 0xFFF5EEE2; p.forest = 0xFFE2E6CE; p.park = 0xFFC9DDB0; p.water = 0xFF9FD0DC;
                    p.bldg = 0xFFE3D3BC; p.bldgEdge = 0xFFD2BFA3; p.ink = 0xFF4A3424; p.haloC = 0xFFFAF4EA; p.roadInk = 0xFF7A5E44;
                    p.routeCase = 0xFF8A5418; p.routeFill = 0xFFE59A3A;
                } else {
                    p.land = 0xFF221A14; p.forest = 0xFF242A1A; p.park = 0xFF34472A; p.water = 0xFF2A4A55;
                    p.bldg = 0xFF4A3A2C; p.bldgEdge = 0xFF574535; p.ink = 0xFFF6E9D6; p.haloC = 0xFF241B14; p.roadInk = 0xFFE8D6BC;
                    p.routeCase = 0xFF7A4A16; p.routeFill = 0xFFF0B45C; p.arrowCase = 0xFF4A2E12;
                }
                tint = 0xFFB88234;
                break;
            case TH_CAT:
                if (day) {
                    p.land = 0xFFF5F1FA; p.forest = 0xFFE2E8D8; p.park = 0xFFCFE3CF; p.water = 0xFFA9C7EE;
                    p.bldg = 0xFFE1D9EE; p.bldgEdge = 0xFFCFC4E3; p.ink = 0xFF3A2E58; p.haloC = 0xFFF9F6FC; p.roadInk = 0xFF6A5A8A;
                    p.routeCase = 0xFF9A7024; p.routeFill = 0xFFF2C14E; p.chevron = 0xFF6B4E12;
                } else {
                    p.land = 0xFF1C1733; p.forest = 0xFF1D2430; p.park = 0xFF2A4A46; p.water = 0xFF27386A;
                    p.bldg = 0xFF3B3260; p.bldgEdge = 0xFF473D70; p.ink = 0xFFF3EEFF; p.haloC = 0xFF1C1733; p.roadInk = 0xFFDCD3F2;
                    p.routeCase = 0xFF8A6A1E; p.routeFill = 0xFFF5D278; p.chevron = 0xFF6B4E12; p.arrowCase = 0xFF3A2E58;
                }
                tint = day ? 0xFF9A86C8 : 0xFF8E7CC8;
                break;
            case TH_CITY:
                if (day) {
                    p.land = 0xFFF1F4FB; p.forest = 0xFFDCEBE4; p.park = 0xFFC4E6DA; p.water = 0xFF95CDEF;
                    p.bldg = 0xFFDCD6EE; p.bldgEdge = 0xFFC9C0E2; p.ink = 0xFF2E2650; p.haloC = 0xFFF6F7FC; p.roadInk = 0xFF5A5284;
                    p.routeCase = 0xFFB0347E; p.routeFill = 0xFFFF7EC8;
                } else {
                    p.land = 0xFF181332; p.forest = 0xFF1A2236; p.park = 0xFF1F4150; p.water = 0xFF1B3F6E;
                    p.bldg = 0xFF372C5C; p.bldgEdge = 0xFF46396E; p.ink = 0xFFF0EAFF; p.haloC = 0xFF181332; p.roadInk = 0xFFCFE9F5;
                    p.routeCase = 0xFF8E2D6A; p.routeFill = 0xFFFF6FBF; p.arrowCase = 0xFF3A1D4E;
                }
                tint = day ? 0xFFA88AD8 : 0xFF7A6AC8;
                break;
            case TH_INITIALD:
                // 1.0.143: 이니셜D 만화풍은 야간 전용(먹선 차콜 바탕 + 대비 보강 지형 + 크림슨 경로선)
                p.land = 0xFF101015; p.forest = 0xFF17201C; p.park = 0xFF21302A; p.water = 0xFF1E3046;
                p.bldg = 0xFF2E2E38; p.bldgEdge = 0xFF4A4A58; p.ink = 0xFFF5F5F2; p.haloC = 0xFF101015; p.roadInk = 0xFFDADAD6;
                p.routeCase = 0xFF7A0E1A; p.routeFill = 0xFFFF3347; p.chevron = 0xFFFFFFFF; p.arrowCase = 0xFF101015;
                tint = 0xFF2C2C34;
                break;
            default:
                return p;
        }
        for (int i = 0; i < 8; i++) {   // 도로도 테마 쪽으로 살짝 물들인다(밤은 진하게, 낮은 흰 도로 유지)
            p.fill[i] = mix(p.fill[i], tint, day ? 0.06f : 0.30f);
            p.casing[i] = mix(p.casing[i], day ? tint : p.land, day ? 0.22f : 0.45f);
        }
        p.rail = mix(p.rail, tint, 0.3f);
        return p;
    }

    private static Pal palette(boolean day) {
        Pal p = new Pal();
        if (day) {
            p.land = 0xFFECEAE6; p.forest = 0xFFDCE8D5; p.park = 0xFFB9E2C7; p.water = 0xFF8BD1F0;
            p.bldg = 0xFFCED9E5; p.bldgEdge = 0xFFB6C7D8; p.rail = 0xFFB3BBC6;
            int[] cas = {0xFFAFBBCA, 0xFFB5C0CE, 0xFFBEC8D4, 0xFFBEC8D4, 0xFFC4CDD8, 0xFFCBD4DF, 0xFFD2D9E2, 0xFFD6DCE4};
            int[] fil = {0xFFFFFFFF, 0xFFFFFFFF, 0xFFFFFFFF, 0xFFFFFFFF, 0xFFFFFFFF, 0xFFFBFDFF, 0xFFF7F9FC, 0xFFF4F6F9};
            System.arraycopy(cas, 0, p.casing, 0, 8);
            System.arraycopy(fil, 0, p.fill, 0, 8);
            p.ink = 0xFF364860; p.haloC = 0xFFF7F9FC; p.roadInk = 0xFF607488; p.hospital = 0xFFA74448;
            p.parkInk = 0xFF207953; p.station = 0xFF2F5FA8; p.note = 0xFF607488;
        } else {
            p.land = 0xFF171F2A; p.forest = 0xFF1A2829; p.park = 0xFF224D46; p.water = 0xFF275574;
            p.bldg = 0xFF3F4C63; p.bldgEdge = 0xFF4A5871; p.rail = 0xFF2E3848;
            int[] cas = {0xFF10161F, 0xFF121822, 0xFF141B26, 0xFF141B26, 0xFF161E2A, 0xFF1C2433, 0xFF1D2534, 0xFF1D2534};
            int[] fil = {0xFF66768F, 0xFF617089, 0xFF56647A, 0xFF525F75, 0xFF4C596E, 0xFF434F63, 0xFF3A4659, 0xFF354052};
            System.arraycopy(cas, 0, p.casing, 0, 8);
            System.arraycopy(fil, 0, p.fill, 0, 8);
            p.ink = 0xFFE5ECFB; p.haloC = 0xFF1A2433; p.roadInk = 0xFFD2DBEA; p.hospital = 0xFFFFADA9;
            p.parkInk = 0xFFA6E4CB; p.station = 0xFF9CC4FF; p.note = 0xFF9AA8BA;
            p.routeCase = 0xFF0B523B; p.routeFill = 0xFF1FB584;
        }
        return p;
    }

    /** 도로 등급별 폭(m)·최소 px. */
    private static final float[] ROAD_M = {20f, 18f, 15f, 13f, 11f, 7.5f, 5f, 3.5f};
    private static final float[] ROAD_MIN = {5f, 5f, 4f, 4f, 3.5f, 3f, 2.2f, 1.6f};

    private static final class Label {
        int x, y, kind, prio;
        String text;
        float width;
        /** 1.0.131: 건물 외곽 상자 가운데(bx,by)와 반폭·반높이(ex,ey), 단위 좌표. ex=ey=0 이면 점 이름표(장소). */
        int bx, by, ex, ey;
    }

    // 1.0.197: 상호·건물 이름이 화면에 남아 있는데 사라졌다 다시 뜸(실차). 예전엔 프레임마다 자리를 처음부터 다시 정해,
    // 글자 끝이 가장자리에 닿거나 새 역·도로·주차장 이름이 겹치면 떠 있던 이름이 바로 지워졌다.
    // 이제 한 번 뜬 이름은 붙잡아 두고(Held) 글자가 화면을 완전히 벗어날 때 놓는다. 새 이름은 남는 자리에만 뜬다.
    // 회전하다 이름끼리 정말 겹치면 덜 중요한 쪽만 서서히 지우고, 그 자리가 화면을 벗어날 때까지 다시 띄우지 않는다.
    private static final class Held {
        Label l;
        RoadLabel r;
        int rank;
        /** 화면 가운데 자리와 글자만의 반폭·반높이(도로는 돌린 글자의 외곽 상자), 도로 글자 각도. */
        float cx, cy, hw, hh, ang;
        float alpha;
        /** 가장자리 안쪽으로 밀어 둔 건물 이름을 원래 자리로 풀어 준 거리(px). 0 이면 아직 안 풀었음. */
        float slide;
        boolean shifted, sliding;
        /** leaving: 겹쳐서 지우는 중. alpha 0 이 되면 화면을 벗어날 때까지 안 그리고 기억만 한다. */
        boolean leaving, covered;
        long badAt;
    }
    private static final int HELD_MAX = 96, RANK_ROAD = 11;
    private static final float FADE_MS = 200f, SLIDE_PX_MS = 0.3f;
    private static final long CLASH_MS = 600;
    private final Held[] held = new Held[HELD_MAX];
    private int heldN;
    private long heldAt;
    private boolean labelsMoving, hadRoute;
    /** 놓을 자리 계산 결과(holdSpot, roadSpot). */
    private float spotX, spotY, spotNX, spotNY, spotAng, spotEx, spotEy;
    // 떠 있는 주차 아이콘(Map2dParking 번호)과 이름을 같이 쓰는지
    private static final int PARK_HELD = 12;
    private final int[] parkHeld = new int[PARK_HELD];
    private final boolean[] parkHeldName = new boolean[PARK_HELD];
    private int parkHeldN;
    private Map2dParking parkHeldOf;
    private int laneCount;

    /** 1.0.65: 지도 아래 차선 막대 칸 수(0 = 없음). 그 자리에 이름표를 놓지 않는다. */
    void setLaneCount(int n) {
        if (n == laneCount) return;
        laneCount = n;
        invalidate();
    }

    private static final class RoadLabel {
        int[] pts;
        String text;
        float width;
        int cls;
        /** 1.0.58: 글자를 얹을 가장 긴 구간(단위 좌표)과 길이. 화면 변환은 회전+같은 배율이라 가장 긴 구간이 늘 같다. */
        int ax, ay, bx, by;
        double ulen;
    }

    private static final class Base {
        Bitmap bmp;
        double ax, ay, scale, mpu;
        float ppm;
        boolean day;
        int theme;
        int size, tiles;
        int firstKind;
        float heading;
        Label[] labels;
        /** 1.0.59: labelFrom[p] = 중요도 p 이하가 시작하는 labels 자리(내림차순 정렬). 단계마다 위 중요도를 다시 훑지 않게. */
        int[] labelFrom;
        RoadLabel[] roads;
        Map2dRoute.Graph graph;
    }

    // 작업 스레드 전용
    private final Paint measure = new Paint(Paint.ANTI_ALIAS_FLAG), measureBold = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint roadMeasure = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint renderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path areaPath = new Path();
    // 1.0.115: render() 호출마다 Path 최대 19개·HashSet<Integer> 재생성을 제거하는 작업 스레드 전용 풀
    private final Path waterPath = new Path(), railPath = new Path(), bldPath = new Path();
    private final Path[] roadPaths = new Path[8], tunnelPaths = new Path[8];
    private final boolean[] roadUsed = new boolean[8], tunnelUsed = new boolean[8];
    private final HashSet<String> roadNamesScratch = new HashSet<String>();
    private int[] seenRoadSet = new int[1024];
    private int seenRoadCount;

    private void resetSeenRoads() {
        Arrays.fill(seenRoadSet, 0);
        seenRoadCount = 0;
    }

    private boolean addSeenRoad(int roadId) {
        int key = roadId == 0 ? Integer.MIN_VALUE : roadId;
        if ((seenRoadCount + 1) * 2 >= seenRoadSet.length) {
            int[] old = seenRoadSet;
            seenRoadSet = new int[old.length * 2];
            int mask = seenRoadSet.length - 1;
            for (int v : old) {
                if (v == 0) continue;
                int s = (v * 0x9E3779B9) & mask;
                while (seenRoadSet[s] != 0) s = (s + 1) & mask;
                seenRoadSet[s] = v;
            }
        }
        int mask = seenRoadSet.length - 1;
        int s = (key * 0x9E3779B9) & mask;
        while (true) {
            int cur = seenRoadSet[s];
            if (cur == 0) { seenRoadSet[s] = key; seenRoadCount++; return true; }
            if (cur == key) return false;
            s = (s + 1) & mask;
        }
    }
    /** 1.0.58: 직전 큰 그림과 칸 묶음이 같으면 경로 그래프를 다시 만들지 않는다. */
    private List<Map2dData.Tile> graphTiles;
    private Map2dRoute.Graph graphCache;
    private List<Map2dData.Tile> graphSeed;
    private final LinkedHashMap<Long, Map2dData.Tile> cache = new LinkedHashMap<Long, Map2dData.Tile>(32, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<Long, Map2dData.Tile> e) { return size() > MAX_TILES; }
    };

    Map2dView(Context context, Listener listener) {
        super(context);
        this.listener = listener;
        thread = new HandlerThread("k8-map2d");
        thread.start();
        worker = new Handler(thread.getLooper());
        routeThread = new HandlerThread("k8-map2d-route");
        routeThread.start();
        routeWorker = new Handler(routeThread.getLooper());
        halo.setStyle(Paint.Style.STROKE);
        halo.setStrokeJoin(Paint.Join.ROUND);
        halo.setTextAlign(Paint.Align.CENTER);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        stroke.setStrokeJoin(Paint.Join.ROUND);
        measureBold.setTypeface(UiFonts.medium(context));
        for (int i = 0; i < placed.length; i++) placed[i] = new RectF();   // 글자 자리 상자는 미리(그리는 중엔 안 만듦)
        for (int i = 0; i < 8; i++) { roadPaths[i] = new Path(); tunnelPaths[i] = new Path(); }
        StockCenterRoute.addListener(centerRouteListener);
    }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        unitCache = 0;
    }

    // ---------------------------------------------------------------- 바깥에서 부르는 것(UI 스레드)

    void setData(Map2dData d) {
        Map2dData old = data;
        if (old == d) return;
        data = d;
        destPlan = null;
        destReqSeq++;
        routeReady = false;
        final Base oldBase = base;
        final Bitmap oldSpare = spare;
        base = null;
        spare = null;
        spareFree = false;
        readySent = false;
        worker.post(new Runnable() {
            @Override public void run() {
                cache.clear();
                graphTiles = null;
                graphCache = null;
                graphSeed = null;
                if (oldBase != null && oldBase.bmp != null && !oldBase.bmp.isRecycled()) oldBase.bmp.recycle();
                if (oldSpare != null && (oldBase == null || oldSpare != oldBase.bmp) && !oldSpare.isRecycled()) oldSpare.recycle();
            }
        });
        if (old != null) {
            final Map2dData closing = old;
            // 1.0.112: worker 와 routeWorker 모두 old 사용을 끝낸 뒤 닫아 RandomAccessFile 닫힘 레이스를 막는다.
            worker.post(new Runnable() {
                @Override public void run() {
                    routeWorker.post(new Runnable() {
                        @Override public void run() { closing.close(); }
                    });
                }
            });
        }
        if (d != null && hasDest && (guiding || turns != null)) scheduleDestRoute(true);
        invalidate();
    }

    boolean hasData() { return data != null; }

    void flushDriveLog() { DriveLog.flush(worker, true); }

    void setActive(boolean on) {
        active = on;
        if (!on) DriveLog.flush(worker, true);
        if (on) invalidate();
    }

    void setDay(boolean d) {
        if (day == d) return;
        day = d;
        invalidate();
        refreshIdleSoon();
    }

    /** 홈이 안 보이면 onDraw 가 없어 새 색 바탕이 안 만들어진다 → 한꺼번에 바뀐 주야간·테마를 모아 한 번 부탁한다. */
    private void refreshIdleSoon() {
        if (active) return;
        ui.removeCallbacks(idleRefresh);
        ui.postDelayed(idleRefresh, 60L);
    }

    private final Runnable idleRefresh = new Runnable() {
        @Override public void run() { if (!active) idleDrawable(true); }
    };

    private boolean idleWanted;

    /**
     * 홈이 안 보이는 동안(넘김용 그림을 찍거나 손을 댈 때) 지금 색·위치로 그릴 만한지. 바탕 끝이 조금 모자란 정도면 그린다
     * (빈칸이나 옛 자리보다 낫다). request 면 색이 다르거나 곧 벗어날 때 새 바탕을 부탁하고, 다 되면 listener.idleReady() 로 알린다.
     */
    boolean idleDrawable(boolean request) {
        int w = getWidth(), h = getHeight();
        if (data == null || !hasFix || w <= 0 || h <= 0) return false;
        long now = SystemClock.uptimeMillis();
        Base b = base;
        double room = -1e9, reach = 0;
        if (b != null && b.day == day && b.theme == theme) {
            float carX = w * 0.5f, carY = h * CAR_Y;
            reach = Math.hypot(Math.max(carX, w - carX), Math.max(carY, h - carY));
            double scaleNow = shownPpm(now) * b.mpu;
            double[] pos = shownPos(now, posBuf);
            double away = Math.hypot(pos[0] - b.ax, pos[1] - b.ay);
            away = Math.max(away, Math.hypot(toX - b.ax, toY - b.ay));   // 1초 뒤 가 있을 자리까지 덮어야 한다
            room = b.size / 2.0 * (scaleNow / b.scale) - away * scaleNow - reach;
        }
        if (request && room < 24) {
            idleWanted = true;
            requestRender(now);
        }
        return room > -reach * 0.5;
    }

    private int theme = TH_NONE;

    /** 1.0.66: 시즌 테마(none/christmas/capybara/cheesecat/citypop) — 지도 색·경로선·차 표시. */
    void setTheme(String season) {
        int t = themeOf(season);
        if (t == theme) return;
        int oldKind = Math.max(0, Math.min(CAR_RES.length - 1, pal(day, theme).car));
        theme = t;
        int newKind = Math.max(0, Math.min(CAR_RES.length - 1, pal(day, theme).car));
        if (oldKind != newKind) {
            if (carBmp[oldKind] != null && !carBmp[oldKind].isRecycled()) carBmp[oldKind].recycle();
            carBmp[oldKind] = null;
            if (destBmp[oldKind] != null && !destBmp[oldKind].isRecycled()) destBmp[oldKind].recycle();
            destBmp[oldKind] = null;
            destBmpTried[oldKind] = false;
        }
        invalidate();
        refreshIdleSoon();
    }

    static int scaleModeOf(String pref) {
        if ("50".equals(pref)) return SCALE_50;
        if ("100".equals(pref)) return SCALE_100;
        return SCALE_AUTO;
    }

    static String scaleModePref(int mode) {
        if (mode == SCALE_50) return "50";
        if (mode == SCALE_100) return "100";
        return "auto";
    }

    int scaleMode() {
        return scaleMode;
    }

    int scaleMeters() {
        return targetPpm >= 1.5f ? 50 : targetPpm >= 0.85f ? 100 : 200;
    }

    /** 1.0.68: 축척 모드 전환(AUTO / 50m / 100m). */
    void setScaleMode(int mode, boolean animate) {
        int m = mode == SCALE_50 ? SCALE_50 : mode == SCALE_100 ? SCALE_100 : SCALE_AUTO;
        boolean changed = m != scaleMode;
        scaleMode = m;
        float want;
        if (m == SCALE_50) want = PPM_50;
        else if (m == SCALE_100) want = PPM_100;
        else want = speed >= 90 ? PPM_200 : speed >= 50 ? PPM_100 : PPM_50;
        if (want != targetPpm) {
            applyTargetPpm(want, animate);
        } else if (changed && listener != null) {
            listener.scaleChanged(scaleMode, scaleMeters());
        }
    }

    /** 1.0.68: 단일 버튼 순환(AUTO -> 50m -> 100m -> AUTO). */
    int cycleScaleMode() {
        int next = scaleMode == SCALE_AUTO ? SCALE_50 : scaleMode == SCALE_50 ? SCALE_100 : SCALE_AUTO;
        setScaleMode(next, true);
        Log.i(TAG, "scale cycle mode=" + scaleModePref(scaleMode) + " " + scaleMeters() + "m ppm=" + targetPpm);
        return scaleMode;
    }

    private void applyTargetPpm(float want, boolean animate) {
        long now = SystemClock.uptimeMillis();
        zoomFrom = animate ? shownPpm(now) : want;
        zoomAt = animate ? now : 0L;
        targetPpm = want;
        invalidate();
        if (listener != null) listener.scaleChanged(scaleMode, scaleMeters());
    }

    /** 차속으로 AUTO 축척 3단계(50m=2.0 · 100m=1.0 · 200m=0.72 px/m). 올라갈 때 50·90, 내려올 때 40·80 km/h. */
    void setSpeed(int kmh) {
        speed = kmh;
        if (kmh < 0 || scaleMode != SCALE_AUTO) return;
        float want;
        if (targetPpm >= 1.5f) want = kmh >= 90 ? PPM_200 : kmh >= 50 ? PPM_100 : PPM_50;
        else if (targetPpm >= 0.85f) want = kmh >= 90 ? PPM_200 : kmh < 40 ? PPM_50 : PPM_100;
        else want = kmh < 40 ? PPM_50 : kmh < 80 ? PPM_100 : PPM_200;
        if (want != targetPpm) applyTargetPpm(want, true);
    }

    /** 순정 GPS(위도·경도·방향 0~359, 북쪽 0 시계방향). */
    void setFix(double lat, double lon, int heading) {
        long now = SystemClock.uptimeMillis();
        double x = Map2dData.unitX(lon), y = Map2dData.unitY(lat);
        double mpu = Map2dData.metersPerUnit(lat);
        boolean wasFixed = hasFix;
        double prevToX = toX, prevToY = toY;
        float prevToH = toH;
        boolean moved = true;
        if (!hasFix || Math.hypot(x - toX, y - toY) * mpu > 500) {
            fromX = toX = x;
            fromY = toY = y;
            fromH = toH = heading;
            fromT = toT = now;
            hasFix = true;
            snapC = -1;
            matcher.reset();
            snapTarget(x, y, heading, true);
            offFromX = offToX;
            offFromY = offToY;
            hOffFrom = hOffTo;
        } else {
            double[] cur = position(now, posBuf);
            float curH = headingAt(now);
            // 지금 보이는 보정값에서 새 보정값으로(위치 보간을 바꾸기 전에 지금 값을 잡는다)
            float f = fixFrac(now);
            offFromX = offFromX + (offToX - offFromX) * f;
            offFromY = offFromY + (offToY - offFromY) * f;
            hOffFrom = hOffFrom + (hOffTo - hOffFrom) * f;
            moved = Math.hypot(x - toX, y - toY) * mpu > 1.5;
            fromX = cur[0];
            fromY = cur[1];
            fromH = curH;
            toX = x;
            toY = y;
            if (moved || speed > 3) toH = curH + Map2dRoute.angleDiff(heading, curH);
            else toH = curH;
            long gap = lastFixAt == 0 ? 1000 : Math.max(250, Math.min(1500, now - lastFixAt));
            fromT = now;
            toT = now + gap;
            if (!moved && speed >= 0 && speed <= 3) {
                // 1.0.63: 멈춤 — 보간 없이 지금 보이는 자리에 둔다. 예전엔 GPS 가 올 때마다 1초씩
                // '움직이는 중'이 돼 정차 중에도 초당 60번 다시 그렸다(실차 2026-12-17, CPU 1코어 77%).
                toX = fromX;
                toY = fromY;
                toH = fromH;
                toT = now;
            }
            if (moved || speed > 3) {
                if (stats) {
                    int a0 = Debug.getThreadAllocCount();
                    long t0 = System.nanoTime();
                    snapTarget(x, y, toH, speed < 0 || speed > 3);
                    statSnap.add(System.nanoTime() - t0, Debug.getThreadAllocCount() - a0);
                } else {
                    snapTarget(x, y, toH, speed < 0 || speed > 3);
                }
            } else {   // 거의 멈춤: GPS 가 제자리에서 흔들려도 차가 도로 위에서 떨지 않게 보정값 유지
                offToX = offFromX;
                offToY = offFromY;
                hOffTo = hOffFrom;
            }
        }
        lastFixAt = now;
        Base curBase = base;
        if (wasFixed && !moved && speed >= 0 && speed <= 3 && !guiding && turns == null
                && curBase != null && curBase.day == day && curBase.theme == theme
                && Math.abs(curBase.ppm - targetPpm) <= 0.01f
                && Math.hypot(toX - prevToX, toY - prevToY) * mpu < 0.5
                && Math.abs(Map2dRoute.angleDiff(toH, prevToH)) < 1.0f) {
            // 1.0.168(경량화): 완전 정차 중 동일 위치·방향·비안내 상태에선 매초 retrace/invalidate 를 건너뛴다.
            if (DriveLog.on()) recordDrive(x, y, heading, mpu);
            return;
        }
        retrace();
        if (hasDest && (guiding || turns != null)) {
            checkDestRouteProgress(now);
            judgePlan();
        } else if (route != null && routeReady) {
            if (Map2dRoute.hyp(toX - routeBuiltAtX, toY - routeBuiltAtY) * mpu >= 4.0) routeReady = false;
        }
        // 2층 주행 자동 학습: 활성 커넥티드 경로가 있을 때만 백그라운드 스레드에 GPS 1점 전달
        if (hasDest && guiding) {
            final StockCenterRoute.ActiveRoute ar = StockCenterRoute.peekActive();
            if (ar != null) {
                final double fLat = lat, fLon = lon;
                final float fHdg = heading;
                final int fRem = stockTotalMeters;
                routeWorker.post(new Runnable() {
                    @Override public void run() {
                        try {
                            RouteLinkLearner.of(getContext()).recordGps(ar, fLat, fLon, fHdg, fRem);
                        } catch (Throwable ignored) {}
                    }
                });
            }
        }
        if (stats) logSnapFix(x, y, heading);
        if (DriveLog.on()) recordDrive(x, y, heading, mpu);
        invalidate();
    }

    // 1.0.144/1.0.161: 순정 [RG][MM] P_id 직결 학습 상태(UI 스레드 부담 방지용 중복 필터)
    private int lastStockLinkId;
    private double lastStockLinkLat, lastStockLinkLon;

    /** 순정 맵매칭 현재 영구 도로 번호([RG][MM] P_id)를 받아 최신 GPS 와 1:1 S등급 학습한다. */
    void setCurrentStockLink(final int linkId, final int dir) {
        if (linkId <= 0 || !hasFix) return;
        long now = SystemClock.uptimeMillis();
        if (now - lastFixAt > 5000L) return; // 오래된 GPS 와 잘못 묶이지 않게 5초 이내만
        final double lat = Map2dData.latOf(toY);
        final double lon = toX / Map2dData.WORLD * 360.0 - 180.0;
        if (!(lat > 31.0 && lat < 40.0 && lon > 123.0 && lon < 133.0)) return;
        if (linkId == lastStockLinkId
                && StockCenterRoute.haversineMeters(lastStockLinkLat, lastStockLinkLon, lat, lon) < 30.0) {
            return;
        }
        lastStockLinkId = linkId;
        lastStockLinkLat = lat;
        lastStockLinkLon = lon;
        final float hdg = toH;
        routeWorker.post(new Runnable() {
            @Override public void run() {
                try {
                    RouteLinkLearner.of(getContext()).recordDirectLink(linkId, dir, lat, lon, hdg);
                } catch (Throwable ignored) {}
            }
        });
    }

    /** 1.0.156: 주행 기록을 켰을 때만(DriveLog). 움직일 때 1초에 한 줄, 그리는 선은 바뀔 때만. */
    private void recordDrive(double x, double y, int heading, double mpu) {
        if (speed >= 0 && speed <= 1) { DriveLog.flush(worker, false); return; }
        int firstM = -1;
        if (turns != null) firstM = (int) Math.max(0, Math.round(turns[0].meters - Math.hypot(toX - turnsAtX, toY - turnsAtY) * mpu));
        DriveLog.fix(x, y, heading, speed, navX, navY, navRoad, firstM);
        boolean dest = hasActiveDestPlan();
        float[] joined = dest ? joinedLine(mpu) : null;
        if (joined != null) DriveLog.line(joined, true, "join " + destPlan.summary, joined, destPlan.originX, destPlan.originY, navX, navY, mpu);
        else if (dest) DriveLog.line(destPlan, true, destPlan.summary, destPlan.pts, destPlan.originX, destPlan.originY, navX, navY, mpu);
        else if (route != null) DriveLog.line(route, false, route.stop, route.pts, routeCx, routeCy, navX, navY, mpu);
        else DriveLog.line(null, false, "", null, 0, 0, navX, navY, mpu);
        DriveLog.flush(worker, false);
    }


    /** 에뮬레이터 비교 시험용(am start … --ez emu_map2d_snap false). 차에서는 늘 켜짐. */
    static void setSnap(boolean on) {
        snapOn = on;
        Log.i(TAG, "snap " + (on ? "on" : "off"));
    }

    /** 1.0.60: GPS 원래 자리 (x,y)·방향 h 에서 붙을 도로를 찾아 새 보정값(offTo·hOffTo)을 정한다. 객체를 만들지 않는다. */
    private void snapTarget(double x, double y, float h, boolean useHeading) {
        Base b = base;
        Map2dRoute.Graph g = b == null ? null : b.graph;
        int c = -1;
        if (snapOn && g != null) {
            // 1.0.153: 매번 가장 가까운 길 → 이어져 온 길(Map2dMatcher). 옆 골목으로 옮겨 붙지 않게
            c = matcher.update(g, x, y, h, useHeading, speed, b.mpu, lastRouteStartId, null, snapBuf);
        }
        float w = 0;
        if (c >= 0) {
            double d = snapBuf[3];
            boolean sure = matcher.steps() >= SNAP_SURE && g.CLS[c] < 6;   // 통로·주차장 길엔 멀리서 끌어오지 않는다(지도에 없는 길을 달릴 때)
            double full = sure ? SNAP_SURE_M : SNAP_FULL_M, max = sure ? Map2dMatcher.RANGE_M : Map2dRoute.SNAP_M;
            w = d <= full ? 1f : (float) Math.max(0, (max - d) / (max - full));
        }
        snapC = c;
        pickNav(x, y, h, g, c);
        if (w <= 0) {
            offToX = offToY = 0;
            hOffTo = 0;
        } else {
            offToX = (snapBuf[0] - x) * w;
            offToY = (snapBuf[1] - y) * w;
            float hd = Map2dRoute.angleDiff((float) snapBuf[2], h);
            float ah = Math.abs(hd);
            float wh = !useHeading ? 0f : ah <= 15 ? w : ah >= 30 ? 0f : w * (30 - ah) / 15f;
            hOffTo = hd * wh;
        }
        boolean on = w > 0;
        if (on != snapped) {   // 붙음·떨어짐이 바뀔 때만(차에서 GPS 튐 진단)
            snapped = on;
            Log.i(TAG, "snap " + (on ? "road" : "free") + (c >= 0 ? " d=" + Math.round(snapBuf[3]) + "m" : ""));
        }
    }

    /** 1.0.154: 안내선 시작 자리를 정한다(snapTarget 바로 뒤, snapBuf 가 이번 GPS 것일 때만). */
    private void pickNav(double x, double y, float h, Map2dRoute.Graph g, int c) {
        if (c >= 0 && matcher.steps() >= SNAP_SURE && g.CLS[c] < 6
                && Math.abs(Map2dRoute.angleDiff((float) snapBuf[2], h)) < NAV_TURNING) {
            navX = snapBuf[0];
            navY = snapBuf[1];
            navH = (float) snapBuf[2];
            navRoad = matcher.roadId();
        } else {
            navX = x;
            navY = y;
            navH = h;
            navRoad = -1;
        }
    }

    /** 1.0.154: 두 안내선이 바로 앞에서 갈리나 다시 본다(GPS 마다·새 목적지 안내선이 올 때). */
    private void judgePlan() {
        Map2dDestRoute.Plan dp = destPlan;
        Map2dRoute.Result r = route;
        Base b = base;
        boolean leaves = dp != null && b != null && isStrongRoute(r) && SystemClock.uptimeMillis() - routeTrustAt < (planLeavesNear ? 8000 : 2500)   // 잠깐 못 구해도 두 선을 오가지 않게
            && Map2dRoute.leavesNearLine(r.pts, routeCx, routeCy, dp.pts, dp.originX, dp.originY, navX, navY, b.mpu);
        if (leaves == planLeavesNear) return;
        planLeavesNear = leaves;
        routeReady = false;
        routeBase = null;
        String tag = leaves ? "line near (dest leaves) " + r.stop : "line dest";
        Log.i(TAG, tag);
        diag(tag);
    }

    /** 성능 기록 켰을 때만: GPS 원래 자리와 보정된 목표 자리(에뮬레이터 시험이 실제 길과의 거리를 잰다). */
    private void logSnapFix(double x, double y, int heading) {
        double dx = x + offToX, dy = y + offToY;
        Log.i(TAG, "snapfix raw=" + String.format(java.util.Locale.ROOT, "%.6f,%.6f", Map2dData.latOf(y), x / Map2dData.WORLD * 360.0 - 180.0)
            + " disp=" + String.format(java.util.Locale.ROOT, "%.6f,%.6f", Map2dData.latOf(dy), dx / Map2dData.WORLD * 360.0 - 180.0)
            + " h=" + heading + " dh=" + Math.round((((toH + hOffTo) % 360) + 360) % 360) + " c=" + snapC);
    }

    /** 순정 다음 회전 종류(MapMotionView.TURN_*)·m 와 그다음 회전(첫 회전 뒤로부터 m). 없으면 -1. */
    void setTurns(int kind, int meters, int kind2, int meters2) {
        setTurnList(kind <= MapMotionView.TURN_NONE || meters < 0 ? null
            : kind2 <= MapMotionView.TURN_NONE || meters2 < 0 ? new Map2dRoute.Turn[] {new Map2dRoute.Turn(kind, meters, "", -1)}
            : new Map2dRoute.Turn[] {new Map2dRoute.Turn(kind, meters, "", -1), new Map2dRoute.Turn(kind2, meters2, "", -1)});
    }

    /** 1.0.75: 순정 길안내 중인지. 켜져 있으면 회전 안내가 없을 때(경로 설정 직후·정차·재탐색)도 선을 유지하거나 지금 길을 따른다. */
    void setGuiding(boolean on) {
        if (guiding == on) return;
        guiding = on;
        if (!on) {
            lastTurnSig = "";
            lastFirstMeters = -1;
            clearDestRoute();
        }
        Log.i(TAG, "guiding " + (on ? "on" : "off"));
        retrace();
        if (on && hasDest) scheduleDestRoute(true);
        invalidate();
    }

    /**
     * 1.0.111: 도우미가 읽은 순정 목적지 좌표·경유지 수·전체 거리·재탐색 세대 전달.
     * 목적지나 세대(routeEpoch)가 바뀌면 즉시 백그라운드 직접 길찾기를 다시 돌리고,
     * 같은 세대에서는 최신 순정 길이·회전과 지속 대조해 어긋나면 회전 경유 재탐색을 건다.
     */
    void setDestRoute(double lat, double lon, int waypoints, int totalMeters, int routeEpoch) {
        if (Double.isNaN(lat) || Double.isNaN(lon) || lat < 31.5 || lat > 40.5 || lon < 122.0 || lon > 133.5) {
            clearDestRoute();
            return;
        }
        double nx = Map2dData.unitX(lon), ny = Map2dData.unitY(lat);
        int wp = Math.max(0, waypoints);
        boolean destChanged = !hasDest || Math.abs(nx - destX) > 2.0 || Math.abs(ny - destY) > 2.0
            || wp != destWaypoints;
        boolean epochChanged = hasDest && routeEpoch > 0 && routeEpoch != destRouteEpoch;
        boolean distChanged = totalMeters > 0 && stockTotalMeters > 0
            && Math.abs(totalMeters - stockTotalMeters) > Math.max(300, stockTotalMeters * 0.15);
        hasDest = true;
        destX = nx;
        destY = ny;
        destWaypoints = wp;
        if (totalMeters > 0) stockTotalMeters = totalMeters;
        if (routeEpoch > 0) destRouteEpoch = routeEpoch;
        if (destChanged || epochChanged) {
            Log.i(TAG, "dest-set lat=" + String.format(java.util.Locale.ROOT, "%.5f,%.5f", lat, lon)
                + " wp=" + wp + " totalM=" + stockTotalMeters + " ep=" + destRouteEpoch
                + (epochChanged ? " (reroute)" : ""));
            DriveLog.dest(true, destX, destY, wp, stockTotalMeters);
            destPlan = null;
            routeReady = false;
            scheduleDestRoute(true);
            invalidate();   // 1.0.121: 도착 표시를 바로 띄운다
        } else if (distChanged || destPlan == null) {
            scheduleDestRoute(false);
        }
    }

    void clearDestRoute() {
        if (!hasDest && destPlan == null) return;
        DriveLog.dest(false, 0, 0, 0, 0);
        hasDest = false;
        destWaypoints = 0;
        stockTotalMeters = -1;
        destRouteEpoch = 0;
        destPlan = null;
        destPlanLogged = "";
        destRetryStreak = 0;
        destSameCount = 0;
        destLastGap = Double.NaN;
        destLastReqX = Double.NaN;
        destLastReqY = Double.NaN;
        destLastReqTotM = -1;
        destLastReqEpoch = -1;
        destLastReqTurnKey = 0;
        ufiCachedSeq = -1;
        ufiCachedResolved = null;
        routeWorker.post(new Runnable() {
            @Override public void run() {
                try {
                    RouteLinkLearner.of(getContext()).onGuidanceEnded();
                } catch (Throwable ignored) {}
            }
        });
        destReqSeq++;
        routeReady = false;
        routeBase = null;
        invalidate();   // 1.0.121: 도착 표시도 지운다
    }

    /** 1.0.57/1.0.93: 순정 남은 회전 목록(첫 항목 m 는 차에서, 나머지는 앞 회전에서). null 이면 경로선 끔(단, 길안내 중이면 유지). */
    void setTurnList(Map2dRoute.Turn[] next) {
        if (next != null && next.length == 0) next = null;
        if (sameTurns(next, turns)) return;
        turns = next;
        turnsAtX = toX;
        turnsAtY = toY;
        DriveLog.turns(next);
        // 목록 모양(종류·이름·angle)이 바뀌거나 남은 거리가 60m 넘게 늘면 새 안내(다음 회전/재탐색)로 판정한다.
        StringBuilder key = turnsKey;
        key.setLength(0);
        boolean sigChanged = false, distJumped = false;
        if (next != null) {
            for (Map2dRoute.Turn t : next) key.append(t.kind).append('/').append(t.name).append("/a").append(t.inAngle).append(' ');
            sigChanged = !lastTurnSig.contentEquals(key);
            distJumped = lastFirstMeters >= 0 && next[0].meters > lastFirstMeters + 60;
            if (sigChanged || distJumped) {
                turnSigSeq++;
                lastTurnSig = key.toString();
            }
            lastFirstMeters = next[0].meters;
        } else if (!guiding) {
            lastTurnSig = "";
            lastFirstMeters = -1;
        }
        if (!turnsLogged.contentEquals(key)) {
            turnsLogged = key.toString();
            Log.i(TAG, "turns " + (next == null ? "none" : next.length + " [" + turnsLogged.trim() + "] first m=" + next[0].meters)
                + " heading=" + Math.round(((toH % 360) + 360) % 360));
        }
        if (next == null || sigChanged || distJumped || route == null || SystemClock.uptimeMillis() - lastFixAt > 1500) retrace();   // 거리만 줄었으면 다음 GPS 때 한 번만
        if (hasDest && (guiding || next != null)) {
            if ((sigChanged || distJumped) && (destPlan == null || !destPlan.verified)) {
                destRetryStreak = 0;
                destSameCount = 0;   // 순정 회전 목록이 바뀌면 다시 빠르게
                scheduleDestRoute(false);
            } else {
                checkDestRouteProgress(SystemClock.uptimeMillis());
            }
        }
        invalidate();
    }

    private static boolean sameTurns(Map2dRoute.Turn[] a, Map2dRoute.Turn[] b) {
        if (a == b) return true;
        if (a == null || b == null || a.length != b.length) return false;
        for (int i = 0; i < a.length; i++) {
            if (a[i].kind != b[i].kind || a[i].meters != b[i].meters || a[i].inAngle != b[i].inAngle || a[i].outAngle != b[i].outAngle || !a[i].name.equals(b[i].name)) return false;
        }
        return true;
    }

    void release() {
        StockCenterRoute.removeListener(centerRouteListener);
        DriveLog.flush(null, true);
        worker.removeCallbacksAndMessages(null);
        routeWorker.removeCallbacksAndMessages(null);
        destReqSeq++;
        final Map2dData d = data;
        data = null;
        // 1.0.112: worker 종료 작업 뒤에 routeWorker 로 d.close() 와 quit() 을 체인해 두 스레드 간 파일 닫힘 레이스를 제거한다.
        worker.post(new Runnable() {
            @Override public void run() {
                cache.clear();
                thread.quit();
                routeWorker.post(new Runnable() {
                    @Override public void run() {
                        if (d != null) d.close();
                        routeThread.quit();
                    }
                });
            }
        });
    }

    /** 1.0.168(경량화): 현재 2D 지도 프레임 식별자(동일 정지 화면이면 홈 이탈 스냅샷 재캡처 생략). */
    String snapshotSignature() {
        Base b = base;
        if (b == null || b.day != day || b.theme != theme) return "";
        return (day ? "1" : "0") + ":" + theme + ":" + Math.round(targetPpm * 100f)
            + ":" + Math.round(toX) + ":" + Math.round(toY) + ":" + Math.round(toH)
            + ":" + (guiding ? "1" : "0") + ":" + routeTurnSeq + ":" + b.tiles;
    }

    /** 1.0.168(경량화): onTrimMemory/onLowMemory 단계별 타일·도로·마커 캐시 축소(UI 스레드 호출). */
    void trimMemory(final int level) {
        int curKind = Math.max(0, Math.min(CAR_RES.length - 1, pal(day, theme).car));
        for (int i = 0; i < CAR_RES.length; i++) {
            if (i == curKind) continue;
            if (carBmp[i] != null && !carBmp[i].isRecycled()) carBmp[i].recycle();
            carBmp[i] = null;
            if (destBmp[i] != null && !destBmp[i].isRecycled()) destBmp[i].recycle();
            destBmp[i] = null;
            destBmpTried[i] = false;
        }
        if (spareFree && spare != null) {
            Base b = base;
            if (b == null || spare != b.bmp) {
                if (!spare.isRecycled()) spare.recycle();
                spare = null;
                spareFree = false;
            }
        }
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            ufiCachedSeq = -1;
            ufiCachedResolved = null;
        }
        final int keepTiles = level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL ? (active ? 4 : 0)
            : level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW ? 6 : 12;
        final int keepRoads = level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL ? 0
            : level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW ? 16 : 64;
        final boolean clearGraph = !active && level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL;
        final Map2dData d = data;
        worker.post(new Runnable() {
            @Override public void run() {
                if (keepTiles == 0) {
                    cache.clear();
                } else {
                    java.util.Iterator<Map.Entry<Long, Map2dData.Tile>> it = cache.entrySet().iterator();
                    while (cache.size() > keepTiles && it.hasNext()) { it.next(); it.remove(); }
                }
                if (d != null) d.trimRoadCache(keepRoads);
                if (clearGraph) {
                    graphTiles = null;
                    graphCache = null;
                    graphSeed = null;
                }
            }
        });
    }

    /** 홈 복귀 때 보여 줄 작은 사진(순정 지도의 captureSnapshot 과 같은 쓰임). */
    Bitmap captureSnapshot(int width) {
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0 || base == null || base.day != day || base.theme != theme) return null;
        int sh = Math.max(1, Math.round(h * (width / (float) w)));
        Bitmap out = Bitmap.createBitmap(width, sh, Bitmap.Config.RGB_565);
        Canvas c = new Canvas(out);
        c.scale(width / (float) w, width / (float) w);
        drawMap(c, SystemClock.uptimeMillis(), false);
        return out;
    }

    // ---------------------------------------------------------------- 보간

    /** 지금 보간 위치를 out 에 넣고 돌려준다(1.0.58: 새 배열 안 만듦). */
    private double[] position(long now, double[] out) {
        if (now >= toT || toT <= fromT) {
            out[0] = toX;
            out[1] = toY;
        } else {
            double t = (now - fromT) / (double) (toT - fromT);
            out[0] = fromX + (toX - fromX) * t;
            out[1] = fromY + (toY - fromY) * t;
        }
        return out;
    }

    /** 위치 보간 진행 정도 0..1(보정값도 같은 비율로 옮긴다). */
    private float fixFrac(long now) {
        if (now >= toT || toT <= fromT) return 1f;
        return (now - fromT) / (float) (toT - fromT);
    }

    /** 1.0.60: 화면에 보일 위치 = 보간 위치 + 도로 자석 보정값. */
    private double[] shownPos(long now, double[] out) {
        position(now, out);
        float f = fixFrac(now);
        out[0] += offFromX + (offToX - offFromX) * f;
        out[1] += offFromY + (offToY - offFromY) * f;
        return out;
    }

    private float shownHeading(long now) {
        float f = fixFrac(now);
        return headingAt(now) + hOffFrom + (hOffTo - hOffFrom) * f;
    }

    private float headingAt(long now) {
        if (now >= toT || toT <= fromT) return toH;
        float t = (now - fromT) / (float) (toT - fromT);
        return fromH + (toH - fromH) * t;
    }

    private float shownPpm(long now) {
        if (now - zoomAt >= ZOOM_MS) return targetPpm;
        float t = (now - zoomAt) / (float) ZOOM_MS;
        t = 1 - (1 - t) * (1 - t);
        return zoomFrom + (targetPpm - zoomFrom) * t;
    }

    // ---------------------------------------------------------------- 그리기(UI)

    @Override protected void onDraw(Canvas canvas) {
        long now = SystemClock.uptimeMillis();
        boolean moving;
        if (stats) {
            int a0 = Debug.getThreadAllocCount();
            long t0 = System.nanoTime();
            statMark[0] = statMark[1] = statMark[2] = statMark[3] = a0;
            moving = drawMap(canvas, now, true);
            int a1 = Debug.getThreadAllocCount();
            statDraw.add(System.nanoTime() - t0, a1 - a0);
            if (a1 > a0) {   // 어느 단계에서 생겼나(바탕 그림·경로선 / 글자 / 차·나머지)
                int m1 = statMark[1] > 0 ? statMark[1] : a0, m2 = statMark[2] > 0 ? statMark[2] : m1;
                statAllocAt[0] += m1 - a0;
                statAllocAt[1] += m2 - m1;
                statAllocAt[2] += a1 - m2;
            }
            if (statDraw.n % 120 == 0) logStats();
        } else {
            moving = drawMap(canvas, now, true);
        }
        // 1.0.63: 주행 중 다시 그리기를 초당 30번(시속 20km 이하 20번)으로 줄인다. 예전엔 화면 주기(60번)마다.
        // 지도는 1초에 몇 m 만 움직여 눈으로는 차이가 거의 없고, KitKat 은 한 칸만 바뀌어도 창 전체를 다시 그려 비싸다.
        removeCallbacks(frameTick);
        if (active && !swipePaused && moving) {
            long gap = speed >= 0 && speed <= 20 ? 50 : 33;
            long wait = gap - (SystemClock.uptimeMillis() - now);
            postOnAnimationDelayed(frameTick, wait > 0 ? wait : 0);
        }
    }

    private final Runnable frameTick = new Runnable() {
        @Override public void run() { invalidate(); }
    };

    // ---------------------------------------------------------------- 1.0.58 성능 기록(에뮬레이터 시험 전용, 차에서는 꺼짐)

    /** am start … --ez emu_map2d_stats true(tools/emu_map2d.cjs --stats): 프레임마다 그리기 시간·UI 스레드 객체 생성 수를 모은다. */
    private static boolean stats;
    private static final class Stat {
        final int[] hist = new int[400];   // 50 µs 칸(0~20 ms)
        int n, allocFrames, allocMax;
        long sumNs, maxNs, allocSum;
        void add(long ns, int alloc) {
            n++;
            sumNs += ns;
            if (ns > maxNs) maxNs = ns;
            int b = (int) Math.min(hist.length - 1, ns / 50000);
            hist[b]++;
            if (alloc > 0) allocFrames++;
            if (alloc > allocMax) allocMax = alloc;
            allocSum += alloc;
        }
        long pct(double q) {
            int want = (int) Math.ceil(n * q), acc = 0;
            for (int i = 0; i < hist.length; i++) { acc += hist[i]; if (acc >= want) return (i + 1) * 50L; }
            return hist.length * 50L;
        }
        String line() {
            if (n == 0) return "n=0";
            return "n=" + n + " avgUs=" + (sumNs / n / 1000) + " p50Us=" + pct(0.5) + " p95Us=" + pct(0.95) + " maxUs=" + (maxNs / 1000)
                + " allocFrames=" + allocFrames + " allocAvg=" + String.format(java.util.Locale.ROOT, "%.2f", allocSum / (double) n)
                + " allocMax=" + allocMax;
        }
    }
    private static final Stat statDraw = new Stat(), statTrace = new Stat(), statSnap = new Stat();
    private static final int[] statMark = new int[4], statAllocAt = new int[3];

    static void setStats(boolean on) {
        if (on) {
            Debug.startAllocCounting();
            Debug.resetThreadAllocCount();
            synchronized (statDraw) {
                java.util.Arrays.fill(statDraw.hist, 0);
                java.util.Arrays.fill(statTrace.hist, 0);
                java.util.Arrays.fill(statSnap.hist, 0);
                statDraw.n = statTrace.n = statSnap.n = 0;
                statSnap.sumNs = statSnap.maxNs = statSnap.allocSum = 0;
                statSnap.allocFrames = statSnap.allocMax = 0;
                statDraw.sumNs = statDraw.maxNs = statDraw.allocSum = statTrace.sumNs = statTrace.maxNs = statTrace.allocSum = 0;
                statDraw.allocFrames = statDraw.allocMax = statTrace.allocFrames = statTrace.allocMax = 0;
                statAllocAt[0] = statAllocAt[1] = statAllocAt[2] = 0;
            }
        }
        if (!on && stats) logStats();
        stats = on;
        Log.i(TAG, "stats " + (on ? "on" : "off"));
    }

    private static void logStats() {
        Log.i(TAG, "stats draw " + statDraw.line() + " allocAt map/labels/car=" + statAllocAt[0] + "/" + statAllocAt[1] + "/" + statAllocAt[2]
            + " | trace " + statTrace.line() + " | snap " + statSnap.line());
    }

    /** 돌려줌: 아직 움직이는 중(다음 프레임 필요). */
    private boolean drawMap(Canvas canvas, long now, boolean live) {
        int w = getWidth(), h = getHeight();
        Pal pal = pal(day, theme);
        canvas.drawColor(pal.land);
        Base b = base;
        if (live && b != null) spareFree = true;
        if (data == null || !hasFix || b == null) {
            if (live) {
                if (data != null && hasFix) requestRender(now);
                note(canvas, pal, w, h, data == null ? "지도 자료 없음" : !hasFix ? "위치 기다리는 중" : "지도 그리는 중");
            }
            return false;
        }
        double[] pos = shownPos(now, posBuf);
        float hd = shownHeading(now);
        float ppm = shownPpm(now);
        double scaleNow = ppm * b.mpu;
        float ratio = (float) (scaleNow / b.scale);
        float carX = w * 0.5f, carY = h * CAR_Y;
        float bx = (float) ((pos[0] - b.ax) * b.scale + b.size / 2.0);
        float by = (float) ((pos[1] - b.ay) * b.scale + b.size / 2.0);

        canvas.save();
        canvas.translate(carX, carY);
        canvas.rotate(-hd);
        canvas.scale(ratio, ratio);
        canvas.translate(-bx, -by);
        canvas.drawBitmap(b.bmp, 0, 0, bmpPaint);
        drawRoute(canvas, b, pos, scaleNow);
        canvas.restore();

        if (stats) statMark[1] = Debug.getThreadAllocCount();
        drawLabels(canvas, b, pal, pos, hd, scaleNow, carX, carY, w, h, now);
        if (stats) statMark[2] = Debug.getThreadAllocCount();
        drawDest(canvas, pos, hd, scaleNow, carX, carY, w, h);
        drawCar(canvas, carX, carY, h);
        // 1.0.66 지도 오른쪽 아래 "© OpenStreetMap" 글자는 사용자 요청으로 뺌(개인 차량용).
        if (b.tiles == 0) note(canvas, pal, w, h, "이 지역 지도 자료 없음");

        if (live && !swipePaused) {
            float rx = Math.max(carX, w - carX), ry = Math.max(carY, h - carY);
            float reach = (float) Math.sqrt(rx * rx + ry * ry);
            double ux = pos[0] - b.ax, uy = pos[1] - b.ay;
            float fromAnchor = (float) (Math.sqrt(ux * ux + uy * uy) * scaleNow);
            boolean guidanceChanged = turns != null && (b.firstKind != turns[0].kind
                || Math.abs(Map2dRoute.angleDiff(toH, b.heading)) > 45);
            boolean stale = guidanceChanged || b.day != day || b.theme != theme || Math.abs(b.ppm - targetPpm) > 0.01f
                || fromAnchor + reach > b.size / 2f * ratio - 24;
            if (stale) requestRender(now);
        }
        return now < toT || now - zoomAt < ZOOM_MS || labelsMoving;
    }

    private void note(Canvas canvas, Pal pal, int w, int h, String msg) {
        text.setTypeface(UiFonts.regular());
        text.setTextSize(18f * unit());
        text.setColor(pal.note);
        text.setTextAlign(Paint.Align.CENTER);
        canvas.drawText(msg, w / 2f, h * 0.18f, text);
    }

    // 1.0.66 차 표시: tools/car_markers/*.svg 를 그린 고화질 그림(res/drawable-nodpi/k8_car_*.png).
    // 지도는 늘 진행 방향이 위라 돌리지 않고 그대로 붙인다. 둥근 표시는 SVG 98 = r, 썰매는 SVG 100 = r.
    private static final String[] CAR_RES = { "k8_car_none", "k8_car_xmas", "k8_car_capy", "k8_car_cat", "k8_car_city", "k8_car_initiald" };
    private final Bitmap[] carBmp = new Bitmap[CAR_RES.length];

    private void drawCar(Canvas canvas, float x, float y, int h) {
        float r = CAR_R * markUnit();
        int kind = Math.max(0, Math.min(CAR_RES.length - 1, pal(day, theme).car));
        Bitmap bm = carBmp[kind];
        if (bm == null) {
            try {
                int id = getResources().getIdentifier(CAR_RES[kind], "drawable", getContext().getPackageName());
                if (id != 0) bm = carBmp[kind] = BitmapFactory.decodeResource(getResources(), id);
            } catch (Throwable ignored) { }
        }
        if (bm == null) {
            fill.setStyle(Paint.Style.FILL);
            fill.setColor(0xFF197675);
            canvas.drawCircle(x, y, r, fill);
            return;
        }
        if (kind == TH_XMAS) {
            float k = r / 100f;
            carRect.set(x - 100f * k, y - 200f * k, x + 100f * k, y + 120f * k);
        } else {
            // 1.0.188: 모든 테마 차량 아이콘을 순정 ccNC 홈 지도 원형 외경(80px, CAR_R=40)과 같은 시각 크기로 통일.
            float refR = carSolidRadius(kind);
            float k = r / refR;
            carRect.set(x - 120f * k, y - 120f * k, x + 120f * k, y + 120f * k);
        }
        canvas.drawBitmap(bm, null, carRect, bmpPaint);
    }

    /** 1.0.188: 각 240x240 차량 PNG 내부 실제 본체 반지름(px) — 모든 테마가 순정 ccNC(80px)과 동일한 체감 크기로 그려진다. */
    static float carSolidRadius(int kind) {
        switch (kind) {
            case TH_CITY: return 88f;     // k8_car_city solid 176x176 -> 80px
            case TH_CAT: return 92f;      // k8_car_cat solid 176x191 -> ~80px
            case TH_INITIALD: return 96f; // k8_car_initiald solid 192x192 -> 80px
            case TH_CAPY: return 98f;     // k8_car_capy solid 140x216 -> ~88px tall
            default: return 98f;          // k8_car_none solid 196x196 -> 80.0px (순정 ccNC 79.3~81.3px 일치)
        }
    }

    // 1.0.121 목적지(도착) 표시: tools/dest_markers/*.svg → res/drawable-nodpi/k8_dest_*.png(160×200, 핀 끝 = 아래 가운데 y 180).
    // 지도는 돌지만 표시는 늘 똑바로 세운다. 화면 밖이면 그리지 않는다. 차 표시가 위에 온다.
    private static final String[] DEST_RES = { "k8_dest_none", "k8_dest_xmas", "k8_dest_capy", "k8_dest_cat", "k8_dest_city", "k8_dest_initiald" };
    private final Bitmap[] destBmp = new Bitmap[DEST_RES.length];
    private final boolean[] destBmpTried = new boolean[DEST_RES.length];
    private final RectF destRect = new RectF();
    private static final float DEST_H = 66f;

    private void drawDest(Canvas canvas, double[] pos, float hd, double scaleNow, float carX, float carY, int w, int h) {
        if (!hasDest || !(guiding || turns != null)) return;
        double dx = (destX - pos[0]) * scaleNow, dy = (destY - pos[1]) * scaleNow;
        double a = Math.toRadians(-hd), c = Math.cos(a), s = Math.sin(a);
        float sx = (float) (carX + dx * c - dy * s), sy = (float) (carY + dx * s + dy * c);
        float hh = DEST_H * markUnit(), hw = hh * 0.8f;
        if (sx < -hw || sx > w + hw || sy < -hh * 0.2f || sy > h + hh) return;
        int kind = Math.max(0, Math.min(DEST_RES.length - 1, pal(day, theme).car));
        Bitmap bm = destBmp[kind];
        if (bm == null && !destBmpTried[kind]) {
            destBmpTried[kind] = true;
            try {
                int id = getResources().getIdentifier(DEST_RES[kind], "drawable", getContext().getPackageName());
                if (id != 0) bm = destBmp[kind] = BitmapFactory.decodeResource(getResources(), id);
            } catch (Throwable ignored) { }
        }
        if (bm == null) {   // 그림이 없을 때: 빨간 점
            fill.setStyle(Paint.Style.FILL);
            fill.setColor(0xFFD9434F);
            canvas.drawCircle(sx, sy, 9f * markUnit(), fill);
            return;
        }
        // 핀 끝(그림 y 180/200)이 목적지에 닿게
        float top = sy - hh * 0.9f;
        destRect.set(sx - hw * 0.5f, top, sx + hw * 0.5f, top + hh);
        canvas.drawBitmap(bm, null, destRect, bmpPaint);
    }

    // 1.0.188: 순정 ccNC 홈 화면 지도 차량 아이콘 실측 외경(80px @ 1920x720)에 맞춰 반지름 30 -> 40 통일.
    static final float CAR_R = 40f;
    private final RectF carRect = new RectF();

    private void drawRoute(Canvas canvas, Base b, double[] pos, double scaleNow) {
        boolean useDest = hasActiveDestPlan();
        if (!useDest && route == null) return;
        // GPS 목표점 대신 화면의 보간 위치에서 자른다. 마커 안에서는 Path를 재사용한다.
        if (routeBase != b || !routeReady || routePathWidth != routeWidth(b)
                || Map2dRoute.hyp(pos[0] - routeBuiltAtX, pos[1] - routeBuiltAtY) * scaleNow >= 14.0)
            buildRoutePaths(b, pos);
        if (!routeReady) return;
        float wpx = routeWidth(b);
        stroke.setStyle(Paint.Style.STROKE);
        Pal pal = pal(day, theme);
        // 1.0.111: 순정과 불일치·미검증 꼬리 구간은 흐린 점선(예상 경로)으로 먼저 그린다.
        if (hasPredRoute) {
            stroke.setPathEffect(predDash);
            stroke.setColor((pal.routeCase & 0x00FFFFFF) | 0x60000000);
            stroke.setStrokeWidth(wpx + 3f);
            canvas.drawPath(predRoutePath, stroke);
            stroke.setColor((pal.routeFill & 0x00FFFFFF) | 0x78000000);
            stroke.setStrokeWidth(wpx * 0.9f);
            canvas.drawPath(predRoutePath, stroke);
            stroke.setPathEffect(null);
        }
        if (hasConfirmedRoute) {
            stroke.setColor(pal.routeCase);
            stroke.setStrokeWidth(wpx + 4.8f);
            canvas.drawPath(routePath, stroke);
            stroke.setColor(pal.routeFill);
            stroke.setStrokeWidth(wpx);
            canvas.drawPath(routePath, stroke);
            // 1.0.190: 순정 ccNC 와 같은 속이 꽉 찬 날렵한 진행 화살촉(Path 하나로 한 번에 채움)
            if (hasChevrons) {
                fill.setColor(pal.chevron);
                canvas.drawPath(chevronPath, fill);
            }
        }
        if (hasTurnArrow) {
            stroke.setColor(pal.arrowCase);
            stroke.setStrokeWidth(wpx * 0.54f + 3.4f);
            canvas.drawPath(turnArrow, stroke);
            stroke.setColor(pal.arrowFill);
            stroke.setStrokeWidth(wpx * 0.54f);
            canvas.drawPath(turnArrow, stroke);
        }
    }

    private boolean hasActiveDestPlan() {
        return hasDest && !planLeavesNear && (guiding || turns != null) && destPlan != null && destPlan.pts != null && destPlan.pts.length >= 4;
    }

    /**
     * 1.0.157: 앞쪽은 순정 회전 안내를 따라간 선, 그 뒤는 목적지 선(Map2dRoute.joinLines). PC 가상 주행에서 옆길로 샌 시간이
     * 시내 1.13→0.49%, 도시고속 1.26→1.12% 로 줄었다. 두 선이 그대로면 다시 만들지 않는다. 이을 수 없으면 null(목적지 선만).
     */
    private float[] joinedPts;
    private final int[] joinedAt = new int[2];
    private Map2dRoute.Result joinedNear;
    private Map2dDestRoute.Plan joinedDest;
    private double joinedCx, joinedCy;

    private float[] joinedLine(double mpu) {
        Map2dRoute.Result r = route;
        Map2dDestRoute.Plan dp = destPlan;
        if (r == null || dp == null || !isStrongRoute(r) || SystemClock.uptimeMillis() - routeTrustAt >= 2500) return null;
        if (r != joinedNear || dp != joinedDest || routeCx != joinedCx || routeCy != joinedCy) {
            joinedNear = r;
            joinedDest = dp;
            joinedCx = routeCx;
            joinedCy = routeCy;
            joinedPts = Map2dRoute.joinLines(r.pts, routeCx, routeCy, dp.pts, dp.originX, dp.originY, mpu, joinedAt);
        }
        return joinedPts;
    }

    private float routePathWidth;

    private float routeWidth(Base b) {
        float normal = Math.max(10f, Math.min(20f, 11.5f * b.ppm));
        int meters = turns == null ? -1 : turns[0].meters;
        if (meters < 0 || meters >= 300) return normal;
        // 안내 300m부터 점차 확대. 200m +30%, 100m 이내 +50%.
        return normal * (meters > 200 ? 1f + (300 - meters) * .003f
                : 1.3f + (200 - Math.max(100, meters)) * .002f);
    }

    /** 경로선·꺾쇠·첫 회전 화살표를 base 좌표 Path 로(경로나 base 가 바뀔 때만, 1초에 한 번쯤). 필드 Path·배열을 다시 쓴다. */
    private void buildRoutePaths(Base b, double[] pos) {
        routePathWidth = routeWidth(b);
        routeBase = b;
        routeReady = hasConfirmedRoute = hasPredRoute = hasTurnArrow = hasChevrons = false;
        routeBpN = 0;
        boolean useDest = hasActiveDestPlan();
        float[] p;
        double origX, origY;
        int totalN, confN, turnPtIdx;
        if (useDest) {
            Map2dDestRoute.Plan dp = destPlan;
            p = dp.pts;
            origX = dp.originX;
            origY = dp.originY;
            totalN = p.length / 2;
            confN = Math.max(0, Math.min(totalN, dp.confirmedPts));
            turnPtIdx = dp.turnPt;
            float[] joined = joinedLine(b.mpu);
            if (joined != null) {
                p = joined;
                totalN = p.length / 2;
                confN = Math.min(totalN, joinedAt[0] + Math.max(0, confN - joinedAt[1]));
                turnPtIdx = route.turnPt;
            }
        } else {
            Map2dRoute.Result r = route;
            if (r == null) return;
            p = r.pts;
            origX = routeCx;
            origY = routeCy;
            totalN = p.length / 2;
            confN = totalN;
            turnPtIdx = r.turnPt;
        }
        if (totalN < 2) return;

        // 1.0.111/1.0.131: 지나간 뒤쪽 경로선을 차량 현재 위치에서 바로 잘라 잔류를 없앤다(destPlan·일반 route 모두 적용).
        int startIdx = 0;
        int endIdx = totalN;
        boolean snapStartToCar = false;
        double snapRelX = 0, snapRelY = 0;
        if (hasFix) {
            double relCarX = pos[0] - origX, relCarY = pos[1] - origY;
            // 긴 직선과 회전 구간에서도 꼭짓점 대신 선분까지의 거리를 사용한다.
            double bestD2 = Double.MAX_VALUE;
            int nearest = 0;
            boolean passedEnd = false;
            double x = p[0], y = p[1];
            for (int i = 1; i < totalN; i++) {
                double ax = x, ay = y;
                x = p[i * 2];
                y = p[i * 2 + 1];
                double dx = relCarX - ax, dy = relCarY - ay;
                double vx = x - ax, vy = y - ay;
                double len2 = vx * vx + vy * vy;
                if (len2 <= 1e-12) continue;
                double t = Math.max(0, Math.min(1, (dx * vx + dy * vy) / len2));
                dx -= t * vx;
                dy -= t * vy;
                double d2 = dx * dx + dy * dy;
                if (d2 < bestD2) {
                    bestD2 = d2;
                    nearest = i - 1;
                    passedEnd = i == totalN - 1 && t >= 1.0;
                }
            }
            if (Math.sqrt(bestD2) * b.mpu <= 45.0) {
                if (passedEnd) {
                    // 마지막 선분을 지나면 차량 뒤로 선을 되긋지 않는다.
                    routeBuiltAtX = pos[0];
                    routeBuiltAtY = pos[1];
                    routeReady = true;
                    return;
                }
                startIdx = nearest;
                snapStartToCar = true;
                snapRelX = relCarX;
                snapRelY = relCarY;
            } else {
                // 멀리 벗어난 길과 차량을 잇지 않는다.
                startIdx = useDest ? Math.max(0, nearest - 1) : 0;
            }
            if (useDest) {
                // 차 속도에 따른 전방 우선 구간 거리(최소 450m, 고속 2500m) + Base 반경
                double spdMps = speed > 0 ? speed / 3.6 : 12.0;
                double prioM = Math.max(450.0, Math.min(2500.0, spdMps * 35.0));
                double baseHalfM = (b.size * 0.5 / b.scale) * b.mpu;
                double maxDrawM = Math.max(prioM, baseHalfM + 260.0);
                double accM = 0.0;
                endIdx = startIdx + 1;
                while (endIdx < totalN) {
                    double dx = p[endIdx * 2] - p[(endIdx - 1) * 2];
                    double dy = p[endIdx * 2 + 1] - p[(endIdx - 1) * 2 + 1];
                    accM += Math.sqrt(dx * dx + dy * dy) * b.mpu;
                    endIdx++;
                    if (accM >= maxDrawM) break;
                }
            }
            routeBuiltAtX = pos[0];
            routeBuiltAtY = pos[1];
        }

        int n = endIdx - startIdx;
        if (n < 2) return;
        if (routeBp.length < n * 2) routeBp = new float[Math.max(n * 2, routeBp.length * 2)];
        float[] bp = routeBp;
        routeBpN = n;
        double off = b.size / 2.0;
        for (int i = 0; i < n; i++) {
            int src = startIdx + i;
            double rx = (i == 0 && snapStartToCar) ? snapRelX : p[src * 2];
            double ry = (i == 0 && snapStartToCar) ? snapRelY : p[src * 2 + 1];
            bp[i * 2] = (float) ((origX + rx - b.ax) * b.scale + off);
            bp[i * 2 + 1] = (float) ((origY + ry - b.ay) * b.scale + off);
        }

        int confRel = Math.max(0, Math.min(n, confN - startIdx));
        if (confRel >= 2) {
            Path path = routePath;
            path.rewind();
            path.moveTo(bp[0], bp[1]);
            for (int i = 1; i < confRel; i++) path.lineTo(bp[i * 2], bp[i * 2 + 1]);
            hasConfirmedRoute = true;
        }
        if (confRel < n) {
            int pStart = confRel >= 2 ? confRel - 1 : 0;
            if (n - pStart >= 2) {
                Path pred = predRoutePath;
                pred.rewind();
                pred.moveTo(bp[pStart * 2], bp[pStart * 2 + 1]);
                for (int i = pStart + 1; i < n; i++) pred.lineTo(bp[i * 2], bp[i * 2 + 1]);
                hasPredRoute = true;
            }
        }
        routeReady = hasConfirmedRoute || hasPredRoute;

        // 1.0.190: 순정 ccNC 매뉴얼과 동일한 채워진 날렵한 화살촉(뒤가 살짝 오목한 4점 다각형)을 102px 간격으로 배치.
        if (hasConfirmedRoute) {
            float rw = routeWidth(b);
            float tip = rw * 0.42f;
            float tail = rw * 0.34f;
            float wing = rw * 0.28f;
            float notch = rw * 0.14f;
            Path ch = chevronPath;
            ch.rewind();
            float step = 102f, acc = 52f;
            for (int i = 1; i < confRel; i++) {
                float x0 = bp[i * 2 - 2], y0 = bp[i * 2 - 1], x1 = bp[i * 2], y1 = bp[i * 2 + 1];
                float seg = (float) Math.sqrt((x1 - x0) * (x1 - x0) + (y1 - y0) * (y1 - y0));
                if (seg <= 0) continue;
                float ux = (x1 - x0) / seg, uy = (y1 - y0) / seg;
                float px = -uy, py = ux;
                while (acc <= seg) {
                    float t = acc / seg;
                    float x = x0 + (x1 - x0) * t, y = y0 + (y1 - y0) * t;
                    ch.moveTo(x + tip * ux, y + tip * uy);
                    ch.lineTo(x - tail * ux + wing * px, y - tail * uy + wing * py);
                    ch.lineTo(x - notch * ux, y - notch * uy);
                    ch.lineTo(x - tail * ux - wing * px, y - tail * uy - wing * py);
                    ch.close();
                    hasChevrons = true;
                    acc += step;
                }
                acc -= seg;
            }
        }
        // 첫 회전 자리 흰 화살표: 회전 전 25 m ~ 회전 뒤 20 m
        int relTurnPt = turnPtIdx - startIdx;
        if (relTurnPt > 0 && relTurnPt < n - 1) {
            float before = (float) (25 / b.mpu * b.scale), after = (float) (20 / b.mpu * b.scale);
            // 뒤로 가며 모은 점(거꾸로) → 뒤집기 → 앞으로 가며 붙이기
            int an = 0;
            float back = 0;
            int i = relTurnPt;
            an = putPt(an, bp[i * 2], bp[i * 2 + 1]);
            while (i > 0 && back < before) {
                float dx = bp[i * 2] - bp[i * 2 - 2], dy = bp[i * 2 + 1] - bp[i * 2 - 1];
                float seg = (float) Math.sqrt(dx * dx + dy * dy);
                if (back + seg >= before) {
                    float t = (before - back) / seg;
                    an = putPt(an, bp[i * 2] - dx * t, bp[i * 2 + 1] - dy * t);
                    back = before;
                } else {
                    an = putPt(an, bp[i * 2 - 2], bp[i * 2 - 1]);
                    back += seg;
                }
                i--;
            }
            float[] ap = arrowPts;
            for (int a = 0, z = an / 2 - 1; a < z; a++, z--) {
                float tx = ap[a * 2], ty = ap[a * 2 + 1];
                ap[a * 2] = ap[z * 2];
                ap[a * 2 + 1] = ap[z * 2 + 1];
                ap[z * 2] = tx;
                ap[z * 2 + 1] = ty;
            }
            float fwd = 0;
            i = relTurnPt;
            float hx = 0, hy = 0, ex = bp[i * 2], ey = bp[i * 2 + 1];
            while (i < n - 1 && fwd < after) {
                float dx = bp[i * 2 + 2] - bp[i * 2], dy = bp[i * 2 + 3] - bp[i * 2 + 1];
                float seg = (float) Math.sqrt(dx * dx + dy * dy);
                if (seg <= 0) { i++; continue; }
                hx = dx / seg;
                hy = dy / seg;
                if (fwd + seg >= after) {
                    float t = (after - fwd) / seg;
                    ex = bp[i * 2] + dx * t;
                    ey = bp[i * 2 + 1] + dy * t;
                    fwd = after;
                } else {
                    ex = bp[i * 2 + 2];
                    ey = bp[i * 2 + 3];
                    fwd += seg;
                }
                an = putPt(an, ex, ey);
                i++;
            }
            ap = arrowPts;
            if (an >= 4 && (hx != 0 || hy != 0)) {
                Path a = turnArrow;
                a.rewind();
                a.moveTo(ap[0], ap[1]);
                for (int k = 2; k < an; k += 2) a.lineTo(ap[k], ap[k + 1]);
                float hs = Math.max(9f, 11f * b.ppm);
                a.moveTo(ex - hx * hs - hy * hs * 0.8f, ey - hy * hs + hx * hs * 0.8f);
                a.lineTo(ex, ey);
                a.lineTo(ex - hx * hs + hy * hs * 0.8f, ey - hy * hs - hx * hs * 0.8f);
                hasTurnArrow = true;
            }
        }
    }

    /** 회전 화살표 점 배열에 (x,y) 붙이기(모자라면 늘림). 돌려줌: 새 길이. */
    private int putPt(int an, float x, float y) {
        if (an + 2 > arrowPts.length) arrowPts = Arrays.copyOf(arrowPts, arrowPts.length * 2);
        arrowPts[an] = x;
        arrowPts[an + 1] = y;
        return an + 2;
    }

    private void drawLabels(Canvas canvas, Base b, Pal pal, double[] pos, float hd, double scale,
            float carX, float carY, int w, int h, long now) {
        placedN = 0;
        float u = unit(), mu = markUnit(), mk = mu / u;   // mk: 지도 안 표시 배수(K8 = 1)
        float cr = CAR_R * mu * 1.3f;
        // 크리스마스 썰매는 앞(위)으로 루돌프가 길게 나와서 위쪽을 더 비운다
        place(carX - cr, carY - CAR_R * mu * (theme == TH_XMAS ? 1.9f : 1.3f), carX + cr, carY + cr);
        // 위에 얹히는 속도(왼쪽 위)·회전 안내 카드(오른쪽 위) 자리는 비운다(MapMotionView)
        place(0, 0, 150f * mu, 110f * mu);
        if (turns != null) place(w - 360f * mu, 0, w, 150f * mu);
        if (laneCount > 0) {   // 1.0.65: 아래 가운데 차선 막대 자리(MapMotionView.drawLanes 와 같은 크기)
            float lh = h * mk * 0.13f, lg = h * mk * 0.009f;
            float lw = lg + Math.min(h * mk * 0.11f, (w * 0.8f - lg) / laneCount) * laneCount;
            place((w - lw) / 2f - 8f * u, h - h * mk * 0.035f - lh - 6f * u, (w + lw) / 2f + 8f * u, h);
        }
        // 1.0.190: 오른쪽 아래 축척 버튼 자리(MapMotionView.drawScale 과 같은 크기 0.300h + 여유)
        place(w - h * mk * 0.315f, h - h * mk * 0.175f, w, h);
        // 1.0.190: 왼쪽 아래 (i) 출처 버튼 자리(MapMotionView.drawInfo)
        place(0, h - h * mk * 0.06f, h * mk * 0.06f, h);
        double a = Math.toRadians(-hd);
        float cos = (float) Math.cos(a), sin = (float) Math.sin(a);
        shownNameN = 0;
        usedRoadN = 0;
        int fixedN = placedN;
        keepRouteClear(b, pos, scale, carX, carY, cos, sin, w, h);
        boolean route = placedN > fixedN;
        float size = 15.5f * u, roadSize = 13.5f * u;
        float hw = Math.max(2.5f, size * 0.2f);
        halo.setStrokeWidth(hw);
        halo.setColor(pal.haloC);
        text.setTextAlign(Paint.Align.CENTER);
        float margin = size * 0.5f;
        // 1.0.197: 0) 떠 있는 이름이 먼저 자리를 지킨다
        long gone = now - heldAt;
        float dt = gone < 0 || gone > 100 ? 100 : gone;
        boolean fresh = heldN == 0 || gone < 0 || gone > 1500;   // 지도가 처음 나올 때는 서서히 나타나지 않게
        heldAt = now;
        labelsMoving = false;
        speedBox.set(0, 20f * mu, 108f * mu, 92f * mu);
        updateHeld(pos, scale, carX, carY, cos, sin, w, h, size, roadSize, margin, dt, now,
            route && !hadRoute ? fixedN : -1, placedN);
        hadRoute = route;
        placeHeldParks(canvas, pal, pos, scale, b.mpu, carX, carY, cos, sin, w, h, size);
        int top = 0, roads = 0, mid = 0, low = 0, area = 0;
        for (int k = 0; k < heldN; k++) {
            Held x = held[k];
            if (x.leaving) continue;
            if (x.r != null) roads++;
            else if (x.l.prio >= 6) top++;
            else if (x.l.prio >= 4) mid++;
            else if (x.l.prio == 3) low++;
            else area++;
        }
        int shown = top + roads + mid + low;
        // 1) 중요 장소(역·병원·학교·공원·관공서)
        shown += placeLabels(b, pos, scale, carX, carY, cos, sin, w, h, size, margin, 6, 15, 12 - top, fresh);
        // 2) 도로 이름
        shown += placeRoads(b, pos, scale, carX, carY, cos, sin, w, h, roadSize, 6 - roads, fresh);
        // 1.0.144: 주차장(P) — 50·100 m 축척에서만, 가까운 순으로 6개까지. 건물·가게 이름보다 먼저 자리 잡는다
        // (아이콘은 작아서 이름표를 거의 안 밀어냄, 주차장 이름은 자리가 남을 때만).
        placeParking(canvas, b, pal, pos, scale, carX, carY, cos, sin, w, h, size, margin, 6 - parkHeldN);
        // 3) 아파트·이름 있는 건물(1.0.59~ 이름 없는 건물은 안의 가게·사무실 이름을 지도 자료에서 올려 둠)
        // 1.0.77: 상가정보로 건물 이름이 늘어 18 → 22개, 가게 7 → 10개(겹치면 원래대로 안 그림)
        shown += placeLabels(b, pos, scale, carX, carY, cos, sin, w, h, size, margin, 4, 5, 22 - shown, fresh);
        // 4) 작은 가게·시설(1.0.58 까지 동네 이름과 합쳐 4개 → 7개 → 1.0.77 10개), 5) 동네 이름은 따로 2개까지(가게에 밀리지 않게)
        shown += placeLabels(b, pos, scale, carX, carY, cos, sin, w, h, size, margin, 3, 3, Math.min(10 - low, 30 - shown), fresh);
        placeLabels(b, pos, scale, carX, carY, cos, sin, w, h, size, margin, 0, 2, Math.min(2 - area, 32 - shown), fresh);
        drawHeld(canvas, pal, size, roadSize);
        if (labelTrace) traceEnd(w, h, hd, SystemClock.uptimeMillis(), pos, scale, carX, carY, cos, sin);
    }

    private final RectF speedBox = new RectF();

    /**
     * 이름표 글자의 화면 자리. 건물 이름은 건물이 화면에 걸쳐 있는 동안 안쪽으로 밀어 둔다(1.0.131).
     * 1.0.197: 밀어 둔 글자 가운데가 건물 외곽을 벗어나지 않게 해, 건물이 나갈 때 이름도 같이 미끄러져 나간다(예전엔 그 자리에서 사라짐).
     */
    private void holdSpot(Label l, double[] pos, double scale, float carX, float carY, float cos, float sin,
            float lo, float hi, float top, float bot) {
        float dx = (float) ((l.x - pos[0]) * scale), dy = (float) ((l.y - pos[1]) * scale);
        float sx = carX + dx * cos - dy * sin, sy = carY + dx * sin + dy * cos;
        spotNX = spotX = sx;
        spotNY = spotY = sy;
        if ((l.ex | l.ey) == 0 || lo > hi || top > bot || (sx >= lo && sx <= hi && sy >= top && sy <= bot)) return;
        float bdx = (float) ((l.bx - pos[0]) * scale), bdy = (float) ((l.by - pos[1]) * scale);
        float bsx = carX + bdx * cos - bdy * sin, bsy = carY + bdx * sin + bdy * cos;
        float ex = (float) (l.ex * scale), ey = (float) (l.ey * scale);
        float mx = Math.max(Math.abs(ex * cos) + Math.abs(ey * sin), Math.abs(sx - bsx));
        float my = Math.max(Math.abs(ex * sin) + Math.abs(ey * cos), Math.abs(sy - bsy));
        spotX = Math.max(bsx - mx, Math.min(bsx + mx, Math.max(lo, Math.min(hi, sx))));
        spotY = Math.max(bsy - my, Math.min(bsy + my, Math.max(top, Math.min(bot, sy))));
    }

    /** 도로 이름의 화면 자리·각도·외곽 상자. 구간이 글자보다 짧으면 false. */
    private boolean roadSpot(RoadLabel rl, double[] pos, double scale, float carX, float carY, float cos, float sin, float size) {
        // 가장 긴 구간은 작업 스레드에서 골라 둠(화면 길이 = 단위 길이 × scale)
        if (rl.ulen <= 0 || rl.ulen * scale < rl.width + size * 2) return false;
        float dx0 = (float) ((rl.ax - pos[0]) * scale), dy0 = (float) ((rl.ay - pos[1]) * scale);
        float dx1 = (float) ((rl.bx - pos[0]) * scale), dy1 = (float) ((rl.by - pos[1]) * scale);
        float bsx0 = carX + dx0 * cos - dy0 * sin, bsy0 = carY + dx0 * sin + dy0 * cos;
        float bsx1 = carX + dx1 * cos - dy1 * sin, bsy1 = carY + dx1 * sin + dy1 * cos;
        spotX = spotNX = (bsx0 + bsx1) / 2;
        spotY = spotNY = (bsy0 + bsy1) / 2;
        float ang = (float) Math.toDegrees(Math.atan2(bsy1 - bsy0, bsx1 - bsx0));
        if (ang > 90) ang -= 180;
        if (ang < -90) ang += 180;
        double ra = Math.toRadians(ang);
        spotAng = ang;
        spotEx = (float) (Math.abs(Math.cos(ra)) * rl.width / 2 + Math.abs(Math.sin(ra)) * size / 2);
        spotEy = (float) (Math.abs(Math.sin(ra)) * rl.width / 2 + Math.abs(Math.cos(ra)) * size / 2);
        return true;
    }

    /** 떠 있는 이름들의 새 자리. routeFrom >= 0: 경로선이 방금 생김 → 그 선(placed[routeFrom..routeTo))에 걸친 이름은 한 번 비킨다. */
    private void updateHeld(double[] pos, double scale, float carX, float carY, float cos, float sin, int w, int h,
            float size, float roadSize, float margin, float dt, long now, int routeFrom, int routeTo) {
        int n = 0;
        for (int i = 0; i < heldN; i++) {
            Held x = held[i];
            boolean fits = true;
            if (x.r != null) {
                fits = roadSpot(x.r, pos, scale, carX, carY, cos, sin, roadSize);
                if (fits) { x.hw = spotEx; x.hh = spotEy; x.ang = spotAng; }
                x.shifted = false;
            } else {
                float half = x.l.width * 0.5f + 4;
                holdSpot(x.l, pos, scale, carX, carY, cos, sin, margin + half, w - margin - half, margin + size, h - margin - size);
                float mx = spotX - spotNX, my = spotY - spotNY, d = (float) Math.sqrt(mx * mx + my * my);
                if (x.sliding) {
                    x.slide += dt * SLIDE_PX_MS;
                    float k = d <= x.slide ? 0 : 1f - x.slide / d;
                    spotX = spotNX + mx * k;
                    spotY = spotNY + my * k;
                    d *= k;
                }
                x.shifted = d > 0.5f;
            }
            if (fits) { x.cx = spotX; x.cy = spotY; }
            // 글자가 화면을 완전히 벗어났을 때만 놓는다
            if (x.cx + x.hw <= 0 || x.cx - x.hw >= w || x.cy + x.hh <= 0 || x.cy - x.hh >= h) {
                held[i] = null;
                recycle(x);
                continue;
            }
            if (!fits && !x.leaving) { x.leaving = true; }
            held[i] = null;
            held[n++] = x;
        }
        heldN = n;
        for (int i = 0; i < heldN; i++) {
            Held x = held[i];
            if (!x.leaving && routeFrom >= 0) {
                for (int k = routeFrom; k < routeTo; k++) {
                    RectF p = placed[k];
                    if (p.left < x.cx + x.hw && p.right > x.cx - x.hw && p.top < x.cy + x.hh && p.bottom > x.cy - x.hh) { x.leaving = true; break; }
                }
            }
            if (!x.leaving) {
                boolean clash = false;
                for (int j = 0; j < i && !clash; j++) {
                    Held y = held[j];
                    if (y.leaving || !clash(x, y, size)) continue;
                    // 가장자리에 밀어 둔 건물 이름과 부딪히면 지우지 않고 밀어 둔 쪽을 풀어 화면 밖으로 미끄러지게 한다
                    if (x.shifted) x.sliding = true;
                    else if (y.shifted) y.sliding = true;
                    else clash = true;
                }
                if (!clash) x.badAt = 0;
                else if (x.badAt == 0) { x.badAt = now; labelsMoving = true; }
                else if (now - x.badAt >= CLASH_MS) x.leaving = true;
                else labelsMoving = true;
            }
            if (x.sliding && x.shifted) labelsMoving = true;
            // 배경 없는 속도 숫자 밑을 지날 때만 잠깐 흐리게(이름은 붙잡아 둠). 회전 안내·차선·축척 칸은 배경이 있어 위에 덮인다.
            x.covered = x.cx - x.hw < speedBox.right && x.cy + x.hh > speedBox.top && x.cy - x.hh < speedBox.bottom;
            float want = x.leaving || x.covered ? 0f : 1f;
            if (x.alpha != want) {
                float step = dt / FADE_MS;
                x.alpha = want > x.alpha ? Math.min(want, x.alpha + step) : Math.max(want, x.alpha - step);
                if (x.alpha != want) labelsMoving = true;
            }
            if (x.leaving) continue;
            if (x.r != null) {
                place(x.cx - x.hw, x.cy - x.hh, x.cx + x.hw, x.cy + x.hh);
                if (usedRoadN < usedRoads.length) usedRoads[usedRoadN++] = x.r.text;
            } else {
                place(x.cx - x.hw - 10, x.cy - size * 0.75f, x.cx + x.hw + 10, x.cy + size * 0.75f);
                if (shownNameN < shownNames.length) shownNames[shownNameN++] = x.l.text;
            }
        }
    }

    /** 두 글자가 읽기 어려울 만큼 겹쳤나(살짝 닿는 것은 봐준다). 비스듬한 도로 이름은 외곽 상자가 글자보다 커서 줄여 본다. */
    private static boolean clash(Held a, Held b, float size) {
        float ka = a.r != null ? 0.7f : 1f, kb = b.r != null ? 0.7f : 1f;
        float ox = a.hw * ka + b.hw * kb - Math.abs(a.cx - b.cx), oy = a.hh * ka + b.hh * kb - Math.abs(a.cy - b.cy);
        return ox > Math.min(size, 0.3f * Math.min(a.hw, b.hw)) && oy > size * 0.35f;
    }

    private final Held[] heldFree = new Held[HELD_MAX];
    private int heldFreeN;
    private void recycle(Held x) {
        x.l = null;
        x.r = null;
        if (heldFreeN < heldFree.length) heldFree[heldFreeN++] = x;
    }

    /** 새 이름을 중요도 순서 자리에 넣는다(같은 중요도면 먼저 뜬 것이 앞). */
    private void hold(Label l, RoadLabel r, int rank, float hw, float hh, boolean fresh) {
        Held x = heldFreeN > 0 ? heldFree[--heldFreeN] : new Held();
        x.l = l;
        x.r = r;
        x.rank = rank;
        x.cx = spotX;
        x.cy = spotY;
        x.hw = hw;
        x.hh = hh;
        x.ang = spotAng;
        x.alpha = fresh ? 1f : 0f;
        x.slide = 0;
        x.shifted = x.sliding = x.leaving = x.covered = false;
        x.badAt = 0;
        if (!fresh) labelsMoving = true;
        int i = heldN++;
        while (i > 0 && held[i - 1].rank < rank) { held[i] = held[i - 1]; i--; }
        held[i] = x;
    }

    private boolean isHeld(Label l) {
        for (int i = 0; i < heldN; i++) { Label o = held[i].l; if (o != null && o.x == l.x && o.y == l.y) return true; }
        return false;
    }

    private boolean isHeld(RoadLabel r) {
        for (int i = 0; i < heldN; i++) { RoadLabel o = held[i].r; if (o != null && o.ax == r.ax && o.ay == r.ay && o.text.equals(r.text)) return true; }
        return false;
    }

    private void drawHeld(Canvas canvas, Pal pal, float size, float roadSize) {
        halo.setColor(pal.haloC);
        for (int i = heldN - 1; i >= 0; i--) {
            Held x = held[i];
            if (labelTrace && !(x.leaving && x.alpha <= 0f)) {
                if (x.r != null) traceLabel("road", x.r.ax, x.r.ay, x.r.text, x.cx, x.cy, x.hw, x.hh, x.alpha);
                else traceLabel("poi" + x.l.prio, x.l.x, x.l.y, x.l.text, x.cx, x.cy, x.hw, x.hh, x.alpha);
            }
            int a = Math.round(x.alpha * 255f);
            if (a <= 0) continue;
            float ts = x.r != null ? roadSize : size;
            text.setTypeface(x.r == null && x.l.prio >= 6 ? UiFonts.medium() : UiFonts.regular());
            halo.setTypeface(text.getTypeface());
            text.setTextSize(ts);
            halo.setTextSize(ts);
            int k = x.r != null ? -1 : x.l.kind;
            text.setColor(k < 0 ? pal.roadInk : k == 1 ? pal.hospital : k == 3 ? pal.parkInk : k == 5 ? pal.station : pal.ink);
            text.setAlpha(a);
            halo.setAlpha(a);
            if (x.r != null) {
                canvas.save();
                canvas.translate(x.cx, x.cy);
                canvas.rotate(x.ang);
                canvas.drawText(x.r.text, 0, ts * 0.36f, halo);
                canvas.drawText(x.r.text, 0, ts * 0.36f, text);
                canvas.restore();
            } else {
                canvas.drawText(x.l.text, x.cx, x.cy + ts * 0.36f, halo);
                canvas.drawText(x.l.text, x.cx, x.cy + ts * 0.36f, text);
            }
        }
        text.setAlpha(255);
        halo.setAlpha(255);
    }

    // ---------------------------------------------------------------- 1.0.197 이름표 기록(에뮬레이터 시험 전용, tools/emu_map2d_labels.cjs)
    /** 켜면 이름표가 사라질 때마다 '그 순간 글자가 화면 안에 몇 % 남아 있나(마지막 자리 + 그동안 지도가 움직인 만큼)', 다시 뜨면 '몇 ms 만인가'를 로그로 남긴다. */
    private static boolean labelTrace;
    static void setLabelTrace(boolean on) { labelTrace = on; Log.i(TAG, "labeltrace " + (on ? "on" : "off")); }
    private static final class Seen { String key; int x, y; float l, t, r, b, alpha, sx, sy; long at; }
    private final java.util.HashMap<String, Seen> traceNow = new java.util.HashMap<String, Seen>(), traceWas = new java.util.HashMap<String, Seen>();
    private final java.util.HashMap<String, Long> traceGone = new java.util.HashMap<String, Long>();
    private long traceFrames, traceDrawn;

    private void traceLabel(String kind, int x, int y, String name, float cx, float cy, float halfW, float halfH, float alpha) {
        Seen s = new Seen();
        s.x = x;
        s.y = y;
        s.key = kind + "|" + name + "|" + x + "," + y;
        s.l = cx - halfW; s.r = cx + halfW; s.t = cy - halfH; s.b = cy + halfH; s.alpha = alpha;
        traceNow.put(s.key, s);
    }

    private void traceEnd(int w, int h, float hd, long now, double[] pos, double scale, float carX, float carY, float cos, float sin) {
        for (int pass = 0; pass < 2; pass++) {
            for (Seen s : (pass == 0 ? traceNow : traceWas).values()) {
                float dx = (float) ((s.x - pos[0]) * scale), dy = (float) ((s.y - pos[1]) * scale);
                float sx = carX + dx * cos - dy * sin, sy = carY + dx * sin + dy * cos;
                if (pass == 1 && !traceNow.containsKey(s.key)) { s.l += sx - s.sx; s.r += sx - s.sx; s.t += sy - s.sy; s.b += sy - s.sy; }
                s.sx = sx;
                s.sy = sy;
            }
        }
        traceFrames++;
        traceDrawn += traceNow.size();
        for (Seen s : traceWas.values()) {
            if (traceNow.containsKey(s.key)) continue;
            float vw = Math.min(w, s.r) - Math.max(0, s.l), vh = Math.min(h, s.b) - Math.max(0, s.t);
            int vis = vw <= 0 || vh <= 0 ? 0 : Math.round(100f * vw * vh / ((s.r - s.l) * (s.b - s.t)));
            traceGone.put(s.key, now);
            Log.i(TAG, "lt gone vis=" + vis + " life=" + (now - s.at) + " at=" + Math.round((s.l + s.r) / 2) + "," + Math.round((s.t + s.b) / 2)
                + " hd=" + Math.round(hd) + " a=" + Math.round(s.alpha * 100) + " " + s.key);
        }
        for (Seen s : traceNow.values()) {
            Seen o = traceWas.get(s.key);
            if (o != null) {
                s.at = o.at;
                float jump = Math.max(Math.abs(s.l - o.l), Math.abs(s.t - o.t));
                if (jump > 40) Log.i(TAG, "lt jump px=" + Math.round(jump) + " " + s.key);
                continue;
            }
            s.at = now;
            Long g = traceGone.get(s.key);
            if (g != null) Log.i(TAG, "lt back gap=" + (now - g) + " " + s.key);
        }
        traceWas.clear();
        traceWas.putAll(traceNow);
        traceNow.clear();
        if (traceFrames % 50 == 0) Log.i(TAG, "lt frames=" + traceFrames + " drawn=" + traceDrawn + " view=" + w + "x" + h);
    }

    /** 새 이름을 남는 자리에 띄운다(떠 있는 이름은 updateHeld 가 먼저 자리를 잡았다). 돌려줌: 새로 띄운 수. */
    private int placeLabels(Base b, double[] pos, double scale, float carX, float carY, float cos, float sin, int w, int h,
            float size, float margin, int minPrio, int maxPrio, int limit, boolean fresh) {
        if (b.labels == null || limit <= 0) return 0;
        int n = 0;
        // 화면 안에 들 수 있는 거리(단위 좌표): 이보다 먼 이름은 돌려 보지도 않는다
        float rx = Math.max(carX, w - carX), ry = Math.max(carY, h - carY);
        double reachU = Math.sqrt(rx * rx + ry * ry) / scale;
        double px = pos[0], py = pos[1];
        Label[] labels = b.labels;
        // 1.0.131: 0) 화면 안쪽 이름, 1) 가장자리로 밀어야 하는 건물 이름(남는 자리만)
        for (int pass = 0; pass < 2 && n < limit; pass++)
        for (int li = b.labelFrom[Math.min(maxPrio, 16)]; li < labels.length; li++) {
            Label l = labels[li];
            if (l.prio > maxPrio) continue;
            if (l.prio < minPrio) break;   // 우선순위 높은 순으로 정렬돼 있음
            if (pass == 1 && (l.ex | l.ey) == 0) continue;
            double ux = l.x - px, uy = l.y - py;
            double reach = reachU + Math.max(l.ex, l.ey);
            if (ux > reach || ux < -reach || uy > reach || uy < -reach) continue;
            float half = l.width * 0.5f + 4;
            float lo = margin + half, hi = w - margin - half, top = margin + size, bot = h - margin - size;
            holdSpot(l, pos, scale, carX, carY, cos, sin, lo, hi, top, bot);
            boolean inside = spotNX >= lo && spotNX <= hi && spotNY >= top && spotNY <= bot;
            if (inside != (pass == 0)) continue;
            if (spotX < lo - 0.5f || spotX > hi + 0.5f || spotY < top - 0.5f || spotY > bot + 0.5f) continue;
            probe.set(spotX - half - 6, spotY - size * 0.75f, spotX + half + 6, spotY + size * 0.75f);
            if (overlaps(probe) || nameShown(l.text) || isHeld(l)) continue;
            if (heldN >= HELD_MAX) return n;
            place(probe.left, probe.top, probe.right, probe.bottom);
            if (shownNameN < shownNames.length) shownNames[shownNameN++] = l.text;
            hold(l, null, l.prio * 2, l.width * 0.5f, size * 0.5f, fresh);
            if (++n >= limit) break;
        }
        return n;
    }

    private int placeRoads(Base b, double[] pos, double scale, float carX, float carY, float cos, float sin, int w, int h,
            float size, int limit, boolean fresh) {
        if (b.roads == null || limit <= 0) return 0;
        int n = 0;
        RoadLabel[] roads = b.roads;
        for (int ri = 0; ri < roads.length; ri++) {
            RoadLabel rl = roads[ri];
            if (usedRoadN >= usedRoads.length || heldN >= HELD_MAX) break;
            if (isUsed(rl.text, usedRoadN) || !roadSpot(rl, pos, scale, carX, carY, cos, sin, size)) continue;
            // 1.0.79: 가운데만 보던 것을 글자 상자 전체가 화면 안에 들 때만 새로 띄운다(가장자리에서 잘린 도로 이름 막기)
            float pad = size * 0.4f, edge = size * 1.5f, mx = spotX, my = spotY, ex = spotEx, ey = spotEy;
            if (mx < edge || mx > w - edge || my < edge || my > h - edge) continue;
            if (mx - ex < pad || mx + ex > w - pad || my - ey < pad || my + ey > h - pad) continue;
            probe.set(mx - ex, my - ey, mx + ex, my + ey);
            if (overlaps(probe) || isHeld(rl)) continue;
            place(probe.left, probe.top, probe.right, probe.bottom);
            usedRoads[usedRoadN++] = rl.text;
            hold(null, rl, RANK_ROAD, ex, ey, fresh);
            if (++n >= limit) break;
        }
        return n;
    }

    private boolean nameShown(String t) {
        for (int i = 0; i < shownNameN; i++) if (shownNames[i].equals(t)) return true;
        return false;
    }

    /**
     * 1.0.79: 경로선 위에 이름표가 올라가 선을 가리지 않게, 화면에 보이는 경로선을 따라 작은 빈 자리를 미리 차지한다.
     * 경로선 점(routeBp, base 그림 좌표) → 화면: 차 자리 + 회전 × (점 − 지금 위치) × ratio. 새 객체를 만들지 않는다.
     */
    private void keepRouteClear(Base b, double[] pos, double scale, float carX, float carY,
            float cos, float sin, int w, int h) {
        if ((!hasActiveDestPlan() && route == null) || !routeReady || routeBase != b || routeBpN < 2) return;
        float ratio = (float) (scale / b.scale);
        float bx = (float) ((pos[0] - b.ax) * b.scale + b.size / 2.0);
        float by = (float) ((pos[1] - b.ay) * b.scale + b.size / 2.0);
        float r = routeWidth(b) * ratio * 0.5f + 3f;
        float step = Math.max(14f, r * 1.6f);
        float[] bp = routeBp;
        float px = 0, py = 0, acc = 0;
        int boxes = 0;
        for (int i = 0; i < routeBpN && boxes < 160; i++) {
            float dx = (bp[i * 2] - bx) * ratio, dy = (bp[i * 2 + 1] - by) * ratio;
            float sx = carX + dx * cos - dy * sin, sy = carY + dx * sin + dy * cos;
            if (i == 0) {
                px = sx;
                py = sy;
                continue;
            }
            float ex = sx - px, ey = sy - py;
            float seg = (float) Math.sqrt(ex * ex + ey * ey);
            while (acc <= seg && boxes < 160) {
                float t = seg > 0 ? acc / seg : 0;
                float x = px + ex * t, y = py + ey * t;
                if (x > -r && x < w + r && y > -r && y < h + r) {
                    place(x - r, y - r, x + r, y + r);
                    boxes++;
                }
                acc += step;
            }
            acc -= seg;
            px = sx;
            py = sy;
        }
    }

    // 1.0.144 주차장 그리기용(프레임마다 새로 만들지 않음)
    private static final int PARK_CAP = 96;
    private final int[] parkIx = new int[PARK_CAP];
    private final float[] parkD = new float[PARK_CAP], parkSX = new float[PARK_CAP], parkSY = new float[PARK_CAP];
    private final RectF parkRect = new RectF();
    private static final int PARK_BLUE = 0xFF2F6BD8;

    /** 1.0.197: 떠 있는 주차 아이콘은 화면을 벗어날 때까지 그대로 둔다(예전엔 가까운 6곳을 프레임마다 다시 골라 깜빡였다). */
    private void placeHeldParks(Canvas canvas, Pal pal, double[] pos, double scale, double mpu, float carX, float carY,
            float cos, float sin, int w, int h, float size) {
        Map2dData d = data;
        Map2dParking pk = d == null ? null : d.parking;
        double ppm = scale / mpu;
        if (pk == null || pk != parkHeldOf || ppm < 0.9) { parkHeldN = 0; parkHeldOf = pk; return; }
        float icon = size * 1.45f, half = icon * 0.5f, nameSize = size * 0.9f;
        int n = 0;
        for (int k = 0; k < parkHeldN; k++) {
            int i = parkHeld[k];
            boolean named = parkHeldName[k];
            if (pk.type(i) == Map2dParking.ENTR && ppm < 1.5) continue;
            float dx = (float) ((pk.x[i] - pos[0]) * scale), dy = (float) ((pk.y[i] - pos[1]) * scale);
            float sx = carX + dx * cos - dy * sin, sy = carY + dx * sin + dy * cos;
            float nw = 0;
            if (named) { text.setTypeface(UiFonts.regular()); text.setTextSize(nameSize); nw = text.measureText(pk.label(i)) + 8; }
            if (sx + half + nw <= 0 || sx - half >= w || sy + half <= 0 || sy - half >= h) continue;
            for (int j = 0; named && j < heldN; j++) {   // 회전하다 이름끼리 겹치면 주차장 이름만 뺀다(아이콘은 둠)
                Held x = held[j];
                if (!x.leaving && x.cx - x.hw < sx + half + nw && x.cx + x.hw > sx + half + 4
                    && Math.abs(x.cy - sy) < x.hh + nameSize * 0.2f) named = false;
            }
            place(sx - half - 2, sy - half - 2, sx + half + 2 + (named ? nw : 0), sy + half + 2);
            drawPark(canvas, pk, i, sx, sy, icon, nameSize, named, pal);
            parkHeld[n] = i;
            parkHeldName[n++] = named;
        }
        parkHeldN = n;
    }

    private void drawPark(Canvas canvas, Map2dParking pk, int i, float sx, float sy, float icon, float nameSize, boolean withName, Pal pal) {
        drawParkIcon(canvas, pk.type(i), sx, sy, icon, pal);
        if (labelTrace) traceLabel("park", (int) pk.x[i], (int) pk.y[i], pk.label(i), sx, sy, icon * 0.5f, icon * 0.5f, 1f);
        if (!withName) return;
        String name = pk.label(i);
        text.setTextAlign(Paint.Align.LEFT);
        halo.setTextAlign(Paint.Align.LEFT);
        text.setTypeface(UiFonts.regular());
        halo.setTypeface(UiFonts.regular());
        text.setTextSize(nameSize);
        halo.setTextSize(nameSize);
        text.setColor(pal.ink);
        float tx = sx + icon * 0.5f + 4, base = sy + nameSize * 0.36f;
        canvas.drawText(name, tx, base, halo);
        canvas.drawText(name, tx, base, text);
        text.setTextAlign(Paint.Align.CENTER);
        halo.setTextAlign(Paint.Align.CENTER);
    }

    private int placeParking(Canvas canvas, Base b, Pal pal, double[] pos, double scale, float carX, float carY,
            float cos, float sin, int w, int h, float size, float margin, int limit) {
        Map2dData d = data;
        Map2dParking pk = d == null ? null : d.parking;
        if (pk == null || pk.n == 0 || limit <= 0 || b.mpu <= 0) return 0;
        double ppm = scale / b.mpu;
        if (ppm < 0.9) return 0;                 // 200 m 축척(고속 주행)에서는 안 그림
        boolean near = ppm >= 1.5;               // 입구는 50 m 축척에서만
        float icon = size * 1.45f, half = icon * 0.5f;
        float rx = Math.max(carX, w - carX), ry = Math.max(carY, h - carY);
        double reachU = Math.sqrt(rx * rx + ry * ry) / scale;
        double px = pos[0], py = pos[1];
        int lo = (int) Math.max(Integer.MIN_VALUE, Math.floor(px - reachU));
        double hi = px + reachU;
        int cn = 0, worst = -1;
        for (int i = pk.lowerBound(lo); i < pk.n && pk.x[i] <= hi; i++) {
            double uy = pk.y[i] - py;
            if (uy > reachU || uy < -reachU) continue;
            int t = pk.type(i);
            if (t == Map2dParking.ENTR && !near) continue;
            boolean up = false;
            for (int k = 0; k < parkHeldN && !up; k++) up = parkHeld[k] == i;
            if (up) continue;   // 이미 떠 있음(placeHeldParks)
            float dx = (float) ((pk.x[i] - px) * scale), dy = (float) (uy * scale);
            float sx = carX + dx * cos - dy * sin, sy = carY + dx * sin + dy * cos;
            if (sx < margin + icon || sx > w - margin - icon || sy < margin + icon || sy > h - margin - icon) continue;
            float dd = dx * dx + dy * dy;
            // 이름 없는 OSM 주차장(아파트 지상 주차장 등)은 이름 있는 곳보다 뒤로
            if ((pk.kind[i] & Map2dParking.F_PUBLIC) == 0 && t == Map2dParking.LOT && pk.label(i).isEmpty()) dd *= 2.5f;
            if (cn < PARK_CAP) {
                parkIx[cn] = i; parkD[cn] = dd; parkSX[cn] = sx; parkSY[cn] = sy;
                if (worst < 0 || dd > parkD[worst]) worst = cn;
                cn++;
            } else if (dd < parkD[worst]) {
                parkIx[worst] = i; parkD[worst] = dd; parkSX[worst] = sx; parkSY[worst] = sy;
                worst = 0;
                for (int k = 1; k < cn; k++) if (parkD[k] > parkD[worst]) worst = k;
            }
        }
        if (cn == 0) return 0;
        for (int a = 1; a < cn; a++) {   // 가까운 순(삽입 정렬, 많아야 96개)
            int ix = parkIx[a]; float dv = parkD[a], xv = parkSX[a], yv = parkSY[a];
            int k = a - 1;
            while (k >= 0 && parkD[k] > dv) {
                parkIx[k + 1] = parkIx[k]; parkD[k + 1] = parkD[k]; parkSX[k + 1] = parkSX[k]; parkSY[k + 1] = parkSY[k];
                k--;
            }
            parkIx[k + 1] = ix; parkD[k + 1] = dv; parkSX[k + 1] = xv; parkSY[k + 1] = yv;
        }
        float nameSize = size * 0.9f;
        int shown = 0, named = 0, before = parkHeldN;
        for (int k = 0; k < before; k++) if (parkHeldName[k]) named++;   // 주차장 이름은 3개까지(건물 이름 자리를 너무 뺏지 않게)
        for (int c = 0; c < cn && shown < limit; c++) {
            int i = parkIx[c];
            float sx = parkSX[c], sy = parkSY[c];
            probe.set(sx - half - 2, sy - half - 2, sx + half + 2, sy + half + 2);
            if (overlaps(probe)) continue;
            String name = pk.label(i);
            boolean withName = false;
            float nw = 0;
            if (!name.isEmpty() && named < 3) {
                text.setTextSize(nameSize);
                nw = text.measureText(name);
                float right = sx + half + 4 + nw + 4;
                if (right < w - margin) {
                    probe.set(sx - half - 2, sy - half - 2, right, sy + half + 2);
                    withName = !overlaps(probe);
                }
                if (!withName) probe.set(sx - half - 2, sy - half - 2, sx + half + 2, sy + half + 2);
            }
            place(probe.left, probe.top, probe.right, probe.bottom);
            if (withName) named++;
            drawPark(canvas, pk, i, sx, sy, icon, nameSize, withName, pal);
            if (parkHeldN < PARK_HELD) { parkHeld[parkHeldN] = i; parkHeldName[parkHeldN++] = withName; }
            shown++;
        }
        return shown;
    }

    /** 파란 네모 P(지상·건물형), 지하는 아래 오른쪽에 작은 B, 입구는 흰 바탕 파란 테두리 P. */
    private void drawParkIcon(Canvas canvas, int type, float cx, float cy, float s, Pal pal) {
        float half = s * 0.5f, r = s * 0.22f;
        parkRect.set(cx - half, cy - half, cx + half, cy + half);
        boolean entr = type == Map2dParking.ENTR;
        fill.setStyle(Paint.Style.FILL);
        fill.setColor(entr ? 0xFFFFFFFF : PARK_BLUE);
        canvas.drawRoundRect(parkRect, r, r, fill);
        fill.setStyle(Paint.Style.STROKE);
        fill.setStrokeWidth(Math.max(1.5f, s * 0.08f));
        fill.setColor(entr ? PARK_BLUE : 0xFFFFFFFF);
        canvas.drawRoundRect(parkRect, r, r, fill);
        fill.setStyle(Paint.Style.FILL);
        text.setTextAlign(Paint.Align.CENTER);
        text.setTypeface(UiFonts.medium());
        text.setTextSize(s * 0.72f);
        text.setColor(entr ? PARK_BLUE : 0xFFFFFFFF);
        canvas.drawText("P", cx, cy + s * 0.26f, text);
        if (type == Map2dParking.UNDER || type == Map2dParking.MULTI || entr) {
            float br = s * 0.24f, bx = cx + half - br * 0.3f, by = cy + half - br * 0.3f;
            fill.setColor(entr ? PARK_BLUE : 0xFF1C2D4F);
            canvas.drawCircle(bx, by, br, fill);
            text.setTextSize(br * 1.3f);
            text.setColor(0xFFFFFFFF);
            canvas.drawText(entr ? "↓" : type == Map2dParking.UNDER ? "B" : "F", bx, by + br * 0.45f, text);
        }
    }

    private boolean overlaps(RectF r) {
        for (int i = 0; i < placedN; i++) if (RectF.intersects(placed[i], r)) return true;
        return false;
    }

    /** 글자 자리 상자 하나 더 차지(미리 만든 RectF 를 다시 씀, 모자라면 한 번만 늘림). */
    private void place(float l, float t, float r, float b) {
        if (placedN == placed.length) placed = Arrays.copyOf(placed, placedN * 2);
        RectF x = placed[placedN];
        if (x == null) placed[placedN] = x = new RectF();
        x.set(l, t, r, b);
        placedN++;
    }

    private boolean isUsed(String text, int usedN) {
        for (int i = 0; i < usedN; i++) if (usedRoads[i].equals(text)) return true;
        return false;
    }

    // ---------------------------------------------------------------- 경로선

    private void retrace() {
        if (!stats) { retraceNow(); return; }
        int a0 = Debug.getThreadAllocCount();
        long t0 = System.nanoTime();
        retraceNow();
        if (base != null && turns != null) statTrace.add(System.nanoTime() - t0, Debug.getThreadAllocCount() - a0);
    }

    /** 1.0.93: 실제 회전까지 정상 추적됐거나(stopK>0) 목적지·원거리·끝까지 이어진 신뢰 경로선인가. */
    private static boolean isStrongRoute(Map2dRoute.Result r) {
        return r != null && !"follow".equals(r.stopWhy)
            && (r.stopK > 0 || "far".equals(r.stopWhy) || "dest".equals(r.stopWhy) || "end".equals(r.stopWhy));
    }

    private void retraceNow() {
        Base b = base;
        long nowMs = SystemClock.uptimeMillis();
        double sinceRoute = b != null ? Math.hypot(navX - routeCx, navY - routeCy) * b.mpu : Double.MAX_VALUE;
        if (turns == null && guiding && b != null && b.graph != null && hasFix) {
            // 1.0.75/1.0.93: 길안내 중인데 회전 안내가 아직 없거나 경로 이탈·재탐색으로 잠시 비었음.
            // 기존에 그려 둔 실제 경로선이 있으면 정차 중에는 무제한, 주행·이탈 중에도 다음 안내 수신 전까지(45초·1.2km) 유지한다.
            if (route != null && !"follow".equals(route.stopWhy)
                    && (sinceRoute < ROUTE_STILL_M || (nowMs - routeOkAt < ROUTE_HOLD_MS && sinceRoute < ROUTE_HOLD_M))) {
                String tag = sinceRoute < ROUTE_STILL_M ? "hold-still" : "hold-wait";
                if (!tag.equals(routeStopLogged)) {
                    routeStopLogged = tag;
                    Log.i(TAG, "route " + tag + " " + route.stop);
                }
                return;
            }
            Map2dRoute.Result fnext = Map2dRoute.trace(b.graph, navX, navY, navH, b.mpu, Map2dRoute.FOLLOW_ONLY, Map2dRoute.FOLLOW_M,
                lastRouteStartId, -1, -1, navRoad);
            if (fnext == null && route != null && "follow".equals(route.stopWhy)
                    && nowMs - routeOkAt < FOLLOW_HOLD_MS && sinceRoute < FOLLOW_HOLD_M) {
                if (!"hold-follow".equals(routeStopLogged)) {
                    routeStopLogged = "hold-follow";
                    Log.i(TAG, "route hold follow");
                }
                return;
            }
            setRoute(fnext, null, -1, -1);
            return;
        }
        if (turns == null || b == null || b.graph == null || !hasFix) {
            if (route != null) {
                route = null;
                routeReady = false;
            }
            routeTurnSeq = -1;
            lastRouteStartId = lastRouteTurnId = -1;
            return;
        }
        Map2dRoute.Turn[] list = turns;
        double mx = toX - turnsAtX, my = toY - turnsAtY;
        double moved = Math.sqrt(mx * mx + my * my) * b.mpu;
        // 400 m 넘게 안 바뀌었으면(낡은 값) 그대로. 1.0.58: 목록을 복사하지 않고 첫 회전 m 만 바꿔 넘긴다.
        int firstM = moved >= 1 && moved < 400 ? (int) Math.max(0, Math.round(list[0].meters - moved)) : -1;
        int effFirstM = firstM >= 0 ? firstM : list[0].meters;

        boolean hasRealRoute = route != null && !"follow".equals(route.stopWhy);
        boolean sameGuidance = hasRealRoute && routeTurnSeq == turnSigSeq;
        // 1.0.156: 회전 직전·직후에는 순정 안내가 실제보다 일찍/늦게 바뀐다. 차가 방금까지 맞던 선 위에 있으면 그 선을 지킨다.
        if (hasRealRoute && isStrongRoute(route) && (nowMs - routeOkAt < ROUTE_TURN_MS || sinceRoute < 45)
                && Map2dRoute.holdAtTurn(route, routeCx, routeCy, routeList, list, navX, navY, navH, b.mpu)) {
            routeTrustAt = nowMs;
            if (!"hold-turn".equals(routeStopLogged)) {
                routeStopLogged = "hold-turn";
                Log.i(TAG, "route hold turn " + route.stop);
                diag("route hold turn " + route.stop);
            }
            return;
        }
        if (hasRealRoute && routeGraph == b.graph
                && Map2dRoute.keepLine(route, routeCx, routeCy, sameGuidance, nowMs - routeOkAt, navX, navY, b.mpu)) {
            routeTrustAt = nowMs;
            return;
        }
        double distToPrev = hasRealRoute
            ? Map2dRoute.distanceToRoute(route, routeCx, routeCy, navX, navY, b.mpu) : Double.MAX_VALUE;

        // 1.0.93: 지정 방향이 아닌 다른 길로 벗어나(off-route > 30m) 아직 순정의 다음 안내(재탐색)가 오지 않았으면
        // 구 안내로 엉뚱한 짧은 선을 그리거나 끊지 않고, 다음 지시가 올 때까지 기존 경로선을 지도 위에 그대로 유지한다.
        if (sameGuidance && distToPrev > ROUTE_OFFROUTE_M
                && nowMs - routeOkAt < ROUTE_OFFROUTE_MAX_MS && sinceRoute < ROUTE_HOLD_M) {
            if (!"hold-offroute".equals(routeStopLogged)) {
                routeStopLogged = "hold-offroute";
                Log.i(TAG, "route hold off-route d=" + Math.round(distToPrev) + "m " + route.stop);
            }
            return;
        }

        double maxM = Map2dRoute.rangeMeters(b.ppm);
        Map2dRoute.Result next = Map2dRoute.trace(b.graph, navX, navY, navH, b.mpu, list, maxM, lastRouteStartId, lastRouteTurnId, firstM, navRoad);
        boolean canHold = route != null && (nowMs - routeOkAt < ROUTE_HOLD_MS && sinceRoute < ROUTE_HOLD_M
                || sinceRoute < ROUTE_STILL_M && !"follow".equals(route.stopWhy));
        if (next == null && canHold) {
            // 1.0.75/1.0.93: 정차(30 m 안)면 무제한, 주행·이탈 중에도 45초·1.2km 안에서 직전 경로선 유지.
            if (!"hold".equals(routeStopLogged)) {
                routeStopLogged = "hold";
                Log.i(TAG, "route hold " + route.stop);
            }
            return;
        }
        // 1.0.93: 정상 경로선(strong)을 들고 있는데 새 계산이 0/n 실패 조각(no-match·ambig·stuck)으로 무너진 경우:
        // 같은 안내이거나 교차로 통과 직후(<=40m)·기존선 근처(<=45m)라면 실패 조각으로 덮어쓰지 않고 기존 경로선을 유지한다.
        if (next != null && canHold && isStrongRoute(route) && !isStrongRoute(next)
                && (sameGuidance || effFirstM <= 40 || distToPrev <= 45.0)) {
            if (!"hold-strong".equals(routeStopLogged)) {
                routeStopLogged = "hold-strong";
                Log.i(TAG, "route hold strong keep=" + route.stop + " drop=" + next.stop);
                diag("route hold strong keep=" + route.stop + " drop=" + next.stop);
            }
            return;
        }
        setRoute(next, list, firstM, turnSigSeq);
    }

    /** 새 경로선(없으면 null)을 쓰고 진단 로그를 남긴다. list 가 null 이면(따라가기) 실패 기록은 안 남긴다. */
    private void setRoute(Map2dRoute.Result next, Map2dRoute.Turn[] list, int firstM, int seq) {
        route = next;
        if (route != null) {
            routeOkAt = routeTrustAt = SystemClock.uptimeMillis();
            routeList = list;
            routeGraph = base == null ? null : base.graph;
            routeTurnSeq = seq;
            lastRouteStartId = route.startRoadId;
            lastRouteTurnId = route.firstTurnRoadId;
        } else {
            routeTurnSeq = -1;
            lastRouteStartId = lastRouteTurnId = -1;
        }
        String stop = route == null ? "none" : route.stop;
        if (!stop.equals(routeStopLogged)) {   // 경로선이 몇 번째 회전까지 이어졌고 왜 끝났나(차에서 틀릴 때 진단)
            routeStopLogged = stop;
            Log.i(TAG, "route " + stop);
            diag("route " + stop);
            if (list != null && (route == null || "no-match".equals(route.stopWhy) || "ambig".equals(route.stopWhy))) {
                recordMiss(stop, list, firstM);
            }
        }
        routeCx = navX;
        routeCy = navY;
        if (!hasActiveDestPlan()) {
            routeReady = false;
            routeBase = null;
        }
    }

    /** 1.0.111: 주행 중 캐시된 목적지 경로의 진행·이탈·순정 대조를 지속 확인한다. */
    private void checkDestRouteProgress(long now) {
        if (!hasDest || !hasFix || data == null) return;
        Base b = base;
        double mpu = b != null ? b.mpu : Map2dData.metersPerUnit(Map2dData.latOf(toY));
        // 1.0.131/1.0.139: 차가 4m 이상 전진하면 destPlan 폴백(dp == null) 상태에서도 지나간 뒤쪽 경로선을 즉시 잘라 잔류 방지.
        if (Map2dRoute.hyp(toX - routeBuiltAtX, toY - routeBuiltAtY) * mpu >= 4.0) {
            routeReady = false;
        }
        Map2dDestRoute.Plan dp = destPlan;
        if (dp == null) {
            scheduleDestRoute(false);
            return;
        }
        // 1초마다 순정 남은 거리·최대 5개 회전과 지속 대조(재탐색 지연 축소)
        if (now - lastCrossCheckAt < 1000L) return;
        lastCrossCheckAt = now;
        int firstM = -1;
        if (turns != null && turns.length > 0) {
            double moved = Map2dRoute.hyp(toX - turnsAtX, toY - turnsAtY) * mpu;
            if (moved >= 1 && moved < 400) firstM = (int) Math.max(0, Math.round(turns[0].meters - moved));
        }
        boolean stillOk = Map2dDestRoute.stillMatchesStock(dp, navX, navY, stockTotalMeters, turns, firstM, mpu);
        if (!stillOk) {
            scheduleDestRoute(false);
        } else {
            destRetryStreak = 0;
            destSameCount = 0;
            destLastGap = Double.NaN;
        }
    }

    // 1.0.131: 순정과 어긋난 첫 재탐색은 1.2초 만에(표시 지연 축소), 다시 찾아도 계속 어긋나면(지도 자료에 없는 길 등)
    // 2.5초 → 5초로 늘려 차 CPU 에서 길찾기를 쉬지 않고 돌리지 않게 한다. 순정과 맞으면·목적지/순정 재탐색이 바뀌면 처음으로.
    private int destRetryStreak;
    // 1.0.143/1.0.168(이슈 #19/#28 로그): 순정 남은 거리와 계속 어긋나는 같은 경로(verified 포함)를 정차 중 5초마다
    // 똑같이 다시 찾던 문제 방지 — 차가 4m 미만 정차 + 같은 거리·회전·세대에서 동일 오차가 반복되면 15초로 쉰다.
    private int destSameCount;
    private double destLastGap = Double.NaN;
    private double destLastReqX = Double.NaN, destLastReqY = Double.NaN;
    private int destLastReqTotM = -1, destLastReqEpoch = -1, destLastReqTurnKey;

    static long destRouteCooldownMs(int retryStreak, int sameCount, boolean stationarySameInputs) {
        if (stationarySameInputs && sameCount >= 2) return 15000L;
        if (retryStreak <= 0) return 1200L;
        if (retryStreak == 1) return 2500L;
        return sameCount >= 2 ? 12000L : 5000L;
    }

    private static int turnSignature(Map2dRoute.Turn[] tList) {
        if (tList == null || tList.length == 0) return 0;
        Map2dRoute.Turn t0 = tList[0];
        int h = tList.length * 31 + (t0 == null ? 0 : (t0.kind * 17 + (t0.meters / 20)));
        if (tList.length > 1 && tList[1] != null) h = h * 31 + tList[1].kind;
        return h;
    }

    /** 1.0.111: 전용 백그라운드 스레드(k8-map2d-route)로 목적지 직접 길찾기·재탐색을 요청한다. */
    private void scheduleDestRoute(boolean immediate) {
        final Map2dData d = data;
        if (!hasDest || !hasFix || d == null || (!guiding && turns == null)) return;
        long now = SystemClock.uptimeMillis();
        final double cx = navX, cy = navY, dx = destX, dy = destY;
        final double mpu = base != null ? base.mpu : Map2dData.metersPerUnit(Map2dData.latOf(cy));
        final int wp = destWaypoints, totM = stockTotalMeters, ep = destRouteEpoch;
        final Map2dRoute.Turn[] tList = turns;
        final int turnKey = turnSignature(tList);
        boolean stationarySameInputs = !immediate
            && !Double.isNaN(destLastReqX)
            && Map2dRoute.hyp(cx - destLastReqX, cy - destLastReqY) * mpu < 4.0
            && totM == destLastReqTotM && ep == destLastReqEpoch && turnKey == destLastReqTurnKey;
        if (!stationarySameInputs) {
            destSameCount = 0;
            destLastGap = Double.NaN;
        }
        long cooldown = destRouteCooldownMs(destRetryStreak, destSameCount, stationarySameInputs);
        if (!immediate && (destInFlight > 0 || now - lastDestReqAt < cooldown)) return;
        destRetryStreak = immediate ? 0 : destRetryStreak + 1;
        if (immediate) { destSameCount = 0; destLastGap = Double.NaN; }
        lastDestReqAt = now;
        destLastReqX = cx;
        destLastReqY = cy;
        destLastReqTotM = totM;
        destLastReqEpoch = ep;
        destLastReqTurnKey = turnKey;
        destInFlight++;
        final int seq = ++destReqSeq;
        final float hdg = navH;
        final int onRoad = navRoad;
        final boolean useH = speed < 0 || speed > 3;
        int fm = -1;
        if (tList != null && tList.length > 0) {
            double moved = Map2dRoute.hyp(toX - turnsAtX, toY - turnsAtY) * mpu;
            if (moved >= 1 && moved < 400) fm = (int) Math.max(0, Math.round(tList[0].meters - moved));
        }
        final int firstM = fm;
        final Map2dRoute.Result pref = (route != null && isStrongRoute(route)) ? route : null;
        final double prefCx = routeCx, prefCy = routeCy;
        routeWorker.post(new Runnable() {
            @Override public void run() {
                Map2dDestRoute.Plan computed = null;
                try {
                    double destLat = Map2dData.latOf(dy);
                    double destLon = dx / Map2dData.WORLD * 360.0 - 180.0;
                    StockCenterRoute.ActiveRoute ar = (wp == 0)
                        ? StockCenterRoute.resolveForDestination(destLat, destLon, totM, -1) : null;
                    double[] hintAnchors = null;
                    if (ar != null && ar.candidate != null) {
                        // 3층: 차량 순정 ADAS 지도(VIT_KOR_ADAS.hafaip) 우선, 없으면 외부 UFI_NETWORK.db 로 순정 좌표열 직접 조립
                        long ufiT0 = System.currentTimeMillis();
                        ExternalUfiRoute.Resolved ext = (ufiCachedSeq == ar.seq) ? ufiCachedResolved : null;
                        if (ufiCachedSeq != ar.seq) {
                            ext = StockAdasRoute.resolve(ar.candidate);
                            if (ext == null) {
                                ext = ExternalUfiRoute.resolve(ar.candidate);
                            }
                            ufiCachedSeq = ar.seq;
                            ufiCachedResolved = ext;
                        }
                        if (ext != null) {
                            computed = Map2dDestRoute.planFromExternalStrips(
                                d, ext.strips, ext.matched, ext.total, ext.gaps, ext.lengthMeters,
                                cx, cy, dx, dy, mpu,
                                wp, totM, tList, firstM, ep, System.currentTimeMillis() - ufiT0, ext.source);
                        }
                        // 2층: 외부 DB가 없거나 미매칭이면 주행 자동 학습 앵커 추출
                        if (computed == null) {
                            hintAnchors = RouteLinkLearner.of(getContext()).extractHintAnchors(
                                ar.candidate.ids, cx, cy, dx, dy, mpu);
                        }
                    }
                    // 2층(학습 앵커) → 1층(기존 1.0.140/1.0.154 TBT-유도 A*) 통합 계산
                    if (computed == null) {
                        computed = Map2dDestRoute.compute(d, cx, cy, hdg, useH, mpu, dx, dy, wp, totM,
                            tList, firstM, pref, prefCx, prefCy, ep, onRoad, hintAnchors);
                    }
                } catch (Throwable t) {
                    Log.w(TAG, "dest-route failed", t);
                }
                final Map2dDestRoute.Plan res = computed;
                ui.post(new Runnable() {
                    @Override public void run() {
                        if (destInFlight > 0) destInFlight--;
                        if (seq != destReqSeq || !hasDest || data != d) return;
                        if (res != null && totM > 0) {
                            double gap = res.totalMeters - totM;
                            destSameCount = !Double.isNaN(destLastGap) && Math.abs(gap - destLastGap) <= 25.0 ? destSameCount + 1 : 0;
                            destLastGap = gap;
                        } else {
                            destSameCount = 0;
                            destLastGap = Double.NaN;
                        }
                        destPlan = res;
                        judgePlan();
                        routeReady = false;
                        routeBase = null;
                        String tag = res == null ? "none" : res.summary;
                        if (!tag.equals(destPlanLogged)) {
                            destPlanLogged = tag;
                            Log.i(TAG, "dest-route " + tag);
                            diag("dest-route " + tag);
                        }
                        invalidate();
                    }
                });
            }
        });
    }

    // 1.0.67: 경로선이 회전 지점을 못 찾은 장면(위치·방향·순정 회전 목록)을 파일로 남긴다.
    // 차에서 adb pull /sdcard/K8Home/map2d/route-miss.log → PC 에서 같은 장면으로 Map2dRoute 를 다듬는다.
    private static final String MISS_LOG = "/sdcard/K8Home/map2d/route-miss.log";
    private long missAt;

    private void recordMiss(String stop, Map2dRoute.Turn[] list, int firstM) {
        long now = SystemClock.uptimeMillis();
        if (now - missAt < 3000) return;   // 같은 장면이 연달아 바뀌면 3초에 한 번만
        missAt = now;
        final StringBuilder sb = new StringBuilder(256);
        sb.append(new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US).format(new java.util.Date()))
            .append('\t').append(stop)
            .append('\t').append(String.format(java.util.Locale.US, "%.6f,%.6f", Map2dData.latOf(toY), toX / Map2dData.WORLD * 360.0 - 180.0))
            .append('\t').append(Math.round(toH))
            .append('\t').append(speed)
            .append('\t').append(firstM)
            .append('\t');
        for (int i = 0; i < list.length; i++) {
            Map2dRoute.Turn t = list[i];
            if (i > 0) sb.append('|');
            sb.append(t.kind).append(':').append(t.meters).append(':').append(t.inAngle).append(':').append(t.layerHint)
                .append(':').append(t.name.replace('|', '/').replace('\t', ' '));
        }
        sb.append('\n');
        worker.post(new Runnable() {
            @Override public void run() {
                try {
                    java.io.File f = new java.io.File(MISS_LOG);
                    java.io.File dir = f.getParentFile();
                    if (dir != null && !dir.isDirectory() && !dir.mkdirs()) return;
                    if (f.length() > 512 * 1024) {
                        java.io.File old = new java.io.File(MISS_LOG + ".old");
                        old.delete();
                        f.renameTo(old);
                    }
                    java.io.FileOutputStream o = new java.io.FileOutputStream(f, true);
                    try { o.write(sb.toString().getBytes("UTF-8")); } finally { o.close(); }
                } catch (Throwable e) {
                    Log.w(TAG, "route miss log: " + e);
                }
            }
        });
    }

    // ---------------------------------------------------------------- 큰 그림(작업 스레드)

    private int hintW, hintH;

    /** 1.0.249: 콜드 부팅 중 웹뷰가 지도 크기를 보내기 전 저장된 크기로 2D 지도 바탕을 병렬 선행 렌더링한다. */
    void prewarmSize(int w, int h) {
        if (w <= 0 || h <= 0) return;
        hintW = w;
        hintH = h;
        if (base == null && data != null && hasFix) {
            requestRender(SystemClock.uptimeMillis());
        }
    }

    private void requestRender(long now) {
        if (rendering) {
            if (now - renderStartedAt < 8000) return;
            Log.w(TAG, "render stuck > 8s, retrying");
        }
        final Map2dData d = data;
        if (d == null || !hasFix) return;
        int w = getWidth() > 0 ? getWidth() : hintW;
        int h = getHeight() > 0 ? getHeight() : hintH;
        if (w <= 0 || h <= 0) return;
        float carX = w * 0.5f, carY = h * CAR_Y;
        float reach = (float) Math.hypot(Math.max(carX, w - carX), Math.max(carY, h - carY));
        final int size = Math.min(2048, ((int) Math.ceil(2 * (reach + Math.max(260f, reach * 0.4f))) + 1) & ~1);
        final float ppm = targetPpm;
        final boolean dayNow = day;
        final int themeNow = theme;
        double[] pos = shownPos(now, posBuf);
        final double mpu = Map2dData.metersPerUnit(Map2dData.latOf(pos[1]));
        final double scale = ppm * mpu;
        // 진행 방향으로 여유를 더 둔다
        double lead = (size / 2.0 - reach - 24) * 0.55 / scale;
        double rad = Math.toRadians(toH);
        final double ax = pos[0] + Math.sin(rad) * lead, ay = pos[1] - Math.cos(rad) * lead;
        final float textSize = 15.5f * unit(), roadSize = 13.5f * unit();
        final Bitmap reuse = spareFree && spare != null && spare.getWidth() == size ? spare : null;
        if (reuse != null) spare = null;
        rendering = true;
        renderStartedAt = now;
        // 1.0.58: 일감 객체를 다시 쓴다(멈춘 일감을 다시 시도할 때만 새로 만듦)
        RenderJob job = renderJob.busy ? new RenderJob() : renderJob;
        job.busy = true;
        job.d = d;
        job.ax = ax;
        job.ay = ay;
        job.scale = scale;
        job.mpu = mpu;
        job.ppm = ppm;
        job.heading = toH;
        job.turnList = turns;
        job.cx = toX;
        job.cy = toY;
        job.day = dayNow;
        job.theme = themeNow;
        job.size = size;
        job.reuse = reuse;
        job.textSize = textSize;
        job.roadSize = roadSize;
        job.done = null;
        worker.post(job);
    }

    private final RenderJob renderJob = new RenderJob();

    /** 큰 그림 일감: 작업 스레드에서 render → UI 스레드에서 base 바꾸기(같은 객체가 두 쪽을 오감). */
    private final class RenderJob implements Runnable {
        boolean busy;
        Map2dData d;
        double ax, ay, scale, mpu;
        float ppm, textSize, roadSize, heading;
        double cx, cy;
        Map2dRoute.Turn[] turnList;
        boolean day;
        int theme;
        int size;
        Bitmap reuse;
        Base done;
        private final Runnable deliver = new Runnable() {
            @Override public void run() { finish(); }
        };

        @Override public void run() {
            Base nb = null;
            try {
                nb = render(d, ax, ay, scale, mpu, ppm, day, theme, size, reuse, textSize, roadSize, this);
            } catch (Throwable t) {
                Log.w(TAG, "render failed", t);
            }
            done = nb;
            ui.post(deliver);
        }

        private void finish() {
            Base nb = done;
            Map2dData src = d;
            done = null;
            reuse = null;
            d = null;
            turnList = null;
            busy = false;
            rendering = false;
            if (nb == null || data != src) {
                if (nb != null && nb.bmp != null && !nb.bmp.isRecycled()) nb.bmp.recycle();
                return;
            }
            Base old = base;
            base = nb;
            spareFree = false;
            if (old != null && old.bmp != nb.bmp) spare = old.bmp;
            retrace();
            if (hasDest && (guiding || turns != null) && isStrongRoute(route) && (destPlan == null || !destPlan.verified)) {
                scheduleDestRoute(false);
            }
            // 주야간이나 테마 변경 뒤에도 새 바탕이 완성된 시점에 넘김용 사진을 다시 만든다.
            if (nb.day == day && nb.theme == theme
                    && (!readySent || old == null || old.day != nb.day || old.theme != nb.theme)) {
                readySent = true;
                listener.readyChanged(true);
            }
            if (idleWanted && nb.day == day && nb.theme == theme) {
                idleWanted = false;
                if (!active) listener.idleReady();
            } else if (idleWanted && !active) {
                refreshIdleSoon();   // 만드는 사이 색이 또 바뀜
            }
            invalidate();
        }
    }

    private Map2dData.Tile tile(Map2dData d, int x, int y) {
        long key = ((long) x << 32) ^ (y & 0xFFFFFFFFL);
        Map2dData.Tile t = cache.get(key);
        if (t == null) {
            t = d.load(x, y);
            cache.put(key, t);
        }
        return t;
    }

    private Base render(Map2dData d, double ax, double ay, double scale, double mpu, float ppm, boolean dayMode, int themeMode,
            int size, Bitmap reuse, float textSize, float roadSize, RenderJob job) {
        long t0 = SystemClock.uptimeMillis();
        Bitmap bmp = reuse != null ? reuse : Bitmap.createBitmap(size, size, Bitmap.Config.RGB_565);
        Canvas cv = new Canvas(bmp);
        Pal pal = pal(dayMode, themeMode);
        cv.drawColor(pal.land);
        double half = size / 2.0 / scale;
        int tu = d.tileUnits;
        int x0 = (int) Math.floor((ax - half) / tu), x1 = (int) Math.floor((ax + half) / tu);
        int y0 = (int) Math.floor((ay - half) / tu), y1 = (int) Math.floor((ay + half) / tu);
        List<Map2dData.Tile> tiles = new ArrayList<Map2dData.Tile>();
        int nonEmpty = 0;
        for (int x = x0; x <= x1; x++) {
            for (int y = y0; y <= y1; y++) {
                Map2dData.Tile t = tile(d, x, y);
                tiles.add(t);
                if (t.roadId.length + t.buildingPts.length + t.areaKind.length > 0) nonEmpty++;
            }
        }
        long tTiles = SystemClock.uptimeMillis();
        double off = size / 2.0;
        Paint p = renderPaint;
        p.reset();
        p.setAntiAlias(true);
        // 1) 면: 숲 → 공원 → 물(Path 하나를 비워 가며 다시 씀)
        p.setStyle(Paint.Style.FILL);
        for (int kind = Map2dData.AREA_FOREST; kind >= Map2dData.AREA_WATER; kind--) {
            p.setColor(kind == Map2dData.AREA_FOREST ? pal.forest : kind == Map2dData.AREA_PARK ? pal.park : pal.water);
            for (Map2dData.Tile t : tiles) {
                for (int i = 0; i < t.areaKind.length; i++) {
                    if (t.areaKind[i] != kind) continue;
                    Path path = areaPath;
                    path.rewind();
                    path.setFillType(Path.FillType.EVEN_ODD);
                    for (int[] ring : t.areaRings[i]) addPoly(path, ring, ax, ay, scale, off, true);
                    cv.drawPath(path, p);
                }
            }
        }
        // 2) 물길·철도
        waterPath.rewind();
        railPath.rewind();
        resetSeenRoads();
        for (Map2dData.Tile t : tiles) {
            for (int i = 0; i < t.roadId.length; i++) {
                int c = t.roadClass[i];
                if (c != Map2dData.WATERLINE && c != Map2dData.RAIL) continue;
                if (!addSeenRoad(t.roadId[i])) continue;
                addPoly(c == Map2dData.WATERLINE ? waterPath : railPath, t.roadPts[i], ax, ay, scale, off, false);
            }
        }
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeJoin(Paint.Join.ROUND);
        p.setColor(pal.water);
        p.setStrokeWidth(Math.max(2f, Math.min(18f, 8f * ppm)));
        cv.drawPath(waterPath, p);
        // 3) 건물(이름표는 칸마다 한 번 만들어 칸에 붙여 두고 다시 씀: 1.0.58)
        bldPath.rewind();
        List<Label> labels = new ArrayList<Label>();
        for (Map2dData.Tile t : tiles) {
            for (int i = 0; i < t.buildingPts.length; i++) addPoly(bldPath, t.buildingPts[i], ax, ay, scale, off, true);
            Label[] tl = tileLabels(t, textSize);
            for (int i = 0; i < tl.length; i++) labels.add(tl[i]);
        }
        long tLabels = SystemClock.uptimeMillis();
        p.setStyle(Paint.Style.FILL);
        p.setColor(pal.bldg);
        cv.drawPath(bldPath, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1f);
        p.setColor(pal.bldgEdge);
        cv.drawPath(bldPath, p);
        // 4) 철도
        p.setStrokeWidth(Math.max(2f, 2.2f * ppm));
        p.setColor(pal.rail);
        cv.drawPath(railPath, p);
        // 5) 도로: 등급별 한 줄로 모아 테두리 → 채움. 터널은 흐리게 먼저.
        for (int c = 0; c < 8; c++) {
            roadPaths[c].rewind();
            tunnelPaths[c].rewind();
            roadUsed[c] = false;
            tunnelUsed[c] = false;
        }
        List<RoadLabel> roadLabels = new ArrayList<RoadLabel>();
        roadMeasure.setTextSize(roadSize);
        resetSeenRoads();
        roadNamesScratch.clear();
        for (Map2dData.Tile t : tiles) {
            for (int i = 0; i < t.roadId.length; i++) {
                int c = t.roadClass[i];
                if (c > 7 || !addSeenRoad(t.roadId[i])) continue;
                boolean tunnel = (t.roadFlags[i] & Map2dData.F_TUNNEL) != 0;
                Path[] set = tunnel ? tunnelPaths : roadPaths;
                boolean[] used = tunnel ? tunnelUsed : roadUsed;
                used[c] = true;
                addPoly(set[c], t.roadPts[i], ax, ay, scale, off, false);
                String name = t.name(t.roadName[i]);
                if (!tunnel && c <= 5 && !name.isEmpty()) {
                    RoadLabel rl = new RoadLabel();
                    rl.pts = t.roadPts[i];
                    rl.text = name;
                    rl.cls = c;
                    rl.width = roadMeasure.measureText(name);
                    longestSeg(rl);
                    roadLabels.add(rl);
                    roadNamesScratch.add(name);
                }
            }
        }
        p.setStrokeCap(Paint.Cap.ROUND);
        for (int pass = 0; pass < 2; pass++) {
            Path[] set = pass == 0 ? tunnelPaths : roadPaths;
            boolean[] used = pass == 0 ? tunnelUsed : roadUsed;
            p.setAlpha(255);
            for (int c = 7; c >= 0; c--) {
                if (!used[c]) continue;
                float wpx = Math.max(ROAD_MIN[c], ROAD_M[c] * ppm);
                p.setColor(pal.casing[c]);
                if (pass == 0) p.setAlpha(80);
                p.setStrokeWidth(wpx + Math.max(2f, wpx * 0.18f));
                cv.drawPath(set[c], p);
            }
            for (int c = 7; c >= 0; c--) {
                if (!used[c]) continue;
                float wpx = Math.max(ROAD_MIN[c], ROAD_M[c] * ppm);
                p.setColor(pal.fill[c]);
                if (pass == 0) p.setAlpha(80);
                p.setStrokeWidth(wpx);
                cv.drawPath(set[c], p);
            }
        }
        long tDraw = SystemClock.uptimeMillis();
        Base nb = new Base();
        nb.bmp = bmp;
        nb.ax = ax;
        nb.ay = ay;
        nb.scale = scale;
        nb.mpu = mpu;
        nb.ppm = ppm;
        nb.day = dayMode;
        nb.theme = themeMode;
        nb.size = size;
        nb.tiles = nonEmpty;
        Label[] la = labels.toArray(new Label[0]);
        Arrays.sort(la, new Comparator<Label>() {
            @Override public int compare(Label a, Label b) {
                if (a.prio != b.prio) return b.prio - a.prio;
                return a.text.length() - b.text.length();
            }
        });
        la = thinLabels(la, ax, ay, scale, size, textSize);
        nb.labels = la;
        nb.labelFrom = new int[17];
        for (int pr = 16, li = 0; pr >= 0; pr--) {
            while (li < la.length && la[li].prio > pr) li++;
            nb.labelFrom[pr] = li;
        }
        RoadLabel[] ra = roadLabels.toArray(new RoadLabel[0]);
        Arrays.sort(ra, new Comparator<RoadLabel>() {
            @Override public int compare(RoadLabel a, RoadLabel b) { return a.cls - b.cls; }
        });
        nb.roads = ra;
        long tSort = SystemClock.uptimeMillis();
        // 그림과 이름표가 끝난 뒤, 길안내 중에만 진행할 쪽의 도로를 더 읽는다.
        int visible = tiles.size();
        nb.firstKind = job.turnList == null ? MapMotionView.TURN_NONE : job.turnList[0].kind;
        nb.heading = job.heading;
        Map2dRoute.extendTiles(d, tiles, graphTiles, job.cx, job.cy, mpu, job.heading, ppm, job.turnList);
        List<Map2dData.Tile> seed = new ArrayList<Map2dData.Tile>(tiles);
        Map2dRoute.Graph was = graphCache;
        if (was != null && seed.equals(graphSeed)) {
            tiles = graphTiles;   // 칸 묶음이 같음(같은 칸 객체 같은 순서) → 그래프도 같다
        } else {
            graphCache = Map2dRoute.build(tiles);
            graphSeed = seed;
        }
        // 1.0.156: 회전 목록을 맞춰 보다 읽어 둔 지도 끝에 닿으면 그 앞을 더 읽는다
        graphCache = Map2dRoute.grow(d, tiles, graphCache, job.cx, job.cy, mpu, job.heading, ppm, job.turnList, visible + Map2dRoute.EXTRA_TILES + Map2dRoute.GROW_TILES);
        if (graphCache != was) graphCache.compact();
        nb.graph = graphCache;
        graphTiles = tiles;
        long tEnd = SystemClock.uptimeMillis();
        Log.i(TAG, "render " + size + "px ppm=" + ppm + " tiles=" + visible + "/" + nonEmpty + " extra=" + (tiles.size() - visible) + " labels=" + la.length
            + " roads=" + roadNamesScratch.size() + " in " + (tEnd - t0) + "ms (tiles " + (tTiles - t0) + " areas+bld " + (tLabels - tTiles)
            + " roads " + (tDraw - tLabels) + " sort " + (tSort - tDraw) + " graph " + (tEnd - tSort) + ")");
        return nb;
    }

    /**
     * 1.0.59: 이름표 후보 줄이기(작업 스레드). 건물 이름이 늘어 UI 스레드가 매 프레임 훑는 후보가 많아진 것을 줄인다.
     * - 큰 그림 밖(이 그림을 쓰는 동안 화면에 못 들어옴) 이름표는 뺀다.
     * - 더 중요한(같은 중요도면 먼저 정렬된) 이름표와 중심이 아주 가까워 어느 방향으로 돌려도 늘 겹치는 이름표는 뺀다.
     *   글자 상자(폭/2+10, 높이/2 = 0.75×글자 크기) 두 개의 중심 거리 d 가 높이 합(1.5×크기)과 폭 합보다 작으면
     *   화면 회전과 관계없이 |dx|,|dy| ≤ d 라 겹친다.
     * 객체는 결과 배열과 int 배열 두 개만 만든다(GC 가 UI 스레드를 멈추지 않게).
     */
    private static Label[] thinLabels(Label[] la, double ax, double ay, double scale, int size, float textSize) {
        if (la.length == 0 || scale <= 0) return la;
        float cellPx = 1.5f * textSize;
        int g = (int) Math.ceil(size / cellPx) + 1;
        int[] head = new int[g * g];
        Arrays.fill(head, -1);
        int[] next = new int[la.length];
        Label[] kept = new Label[la.length];
        float[] kx = new float[la.length], ky = new float[la.length];
        double off = size / 2.0;
        int n = 0;
        for (Label l : la) {
            float x = (float) ((l.x - ax) * scale + off), y = (float) ((l.y - ay) * scale + off);
            if (x < 0 || y < 0 || x >= size || y >= size) continue;
            int gx = (int) (x / cellPx), gy = (int) (y / cellPx);
            boolean drop = false;
            for (int ix = Math.max(0, gx - 1); ix <= Math.min(g - 1, gx + 1) && !drop; ix++) {
                for (int iy = Math.max(0, gy - 1); iy <= Math.min(g - 1, gy + 1) && !drop; iy++) {
                    for (int k = head[iy * g + ix]; k >= 0; k = next[k]) {
                        float dx = kx[k] - x, dy = ky[k] - y;
                        float d = (float) Math.sqrt(dx * dx + dy * dy);
                        if (d < cellPx && d < (kept[k].width + l.width) * 0.5f + 20) { drop = true; break; }
                    }
                }
            }
            if (drop) continue;
            kept[n] = l;
            kx[n] = x;
            ky[n] = y;
            next[n] = head[gy * g + gx];
            head[gy * g + gx] = n;
            n++;
        }
        return n == la.length ? la : Arrays.copyOf(kept, n);
    }

    /** 칸 하나의 이름표(건물 이름·장소). 칸 자료와 글자 크기만으로 정해지므로 칸에 붙여 두고 다시 쓴다(작업 스레드 전용). */
    private Label[] tileLabels(Map2dData.Tile t, float textSize) {
        if (t.drawCache instanceof Label[] && t.drawKey == textSize) return (Label[]) t.drawCache;
        measure.setTextSize(textSize);
        measureBold.setTextSize(textSize);
        List<Label> out = new ArrayList<Label>();
        for (int i = 0; i < t.buildingPts.length; i++) {
            String name = t.name(t.buildingName[i]);
            if (name.isEmpty()) continue;
            int[] pts = t.buildingPts[i];
            int m = pts.length / 2;
            if (m == 0) continue;
            Label l = new Label();
            long sx = 0, sy = 0;
            int x0 = Integer.MAX_VALUE, y0 = Integer.MAX_VALUE, x1 = Integer.MIN_VALUE, y1 = Integer.MIN_VALUE;
            for (int k = 0; k < m; k++) {
                int px = pts[k * 2], py = pts[k * 2 + 1];
                sx += px; sy += py;
                if (px < x0) x0 = px;
                if (px > x1) x1 = px;
                if (py < y0) y0 = py;
                if (py > y1) y1 = py;
            }
            l.x = (int) (sx / m);
            l.y = (int) (sy / m);
            l.bx = (int) (((long) x0 + x1) / 2);
            l.by = (int) (((long) y0 + y1) / 2);
            l.ex = (x1 - x0 + 1) / 2;
            l.ey = (y1 - y0 + 1) / 2;
            l.text = name;
            l.kind = name.contains("아파트") ? 6 : 8;
            l.prio = name.contains("아파트") ? 5 : 4;
            l.width = measure.measureText(name);
            out.add(l);
        }
        for (int i = 0; i < t.labelKind.length; i++) {
            Label l = new Label();
            l.x = t.labelX[i];
            l.y = t.labelY[i];
            l.kind = t.labelKind[i];
            l.prio = t.labelPrio[i];
            l.text = t.name(t.labelName[i]);
            if (l.text.isEmpty()) continue;
            l.width = (l.prio >= 6 ? measureBold : measure).measureText(l.text);
            out.add(l);
        }
        Label[] arr = out.toArray(new Label[0]);
        t.drawCache = arr;
        t.drawKey = textSize;
        return arr;
    }

    /** 도로 이름을 얹을 가장 긴 구간(단위 좌표). 화면에선 회전·같은 배율만 하므로 프레임마다 다시 찾지 않는다. */
    private static void longestSeg(RoadLabel rl) {
        int[] p = rl.pts;
        double best = 0;
        for (int i = 0; i + 3 < p.length; i += 2) {
            double dx = p[i + 2] - p[i], dy = p[i + 3] - p[i + 1];
            double len = Math.sqrt(dx * dx + dy * dy);
            if (len > best) {
                best = len;
                rl.ax = p[i]; rl.ay = p[i + 1]; rl.bx = p[i + 2]; rl.by = p[i + 3];
            }
        }
        rl.ulen = best;
    }

    private static void addPoly(Path path, int[] pts, double ax, double ay, double scale, double off, boolean close) {
        int n = pts.length / 2;
        if (n < 2) return;
        path.moveTo((float) ((pts[0] - ax) * scale + off), (float) ((pts[1] - ay) * scale + off));
        for (int i = 1; i < n; i++) {
            path.lineTo((float) ((pts[i * 2] - ax) * scale + off), (float) ((pts[i * 2 + 1] - ay) * scale + off));
        }
        if (close) path.close();
    }
}
