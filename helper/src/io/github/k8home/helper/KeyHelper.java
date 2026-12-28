package io.github.k8home.helper;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.media.MediaMetadataRetriever;
import android.net.LocalServerSocket;
import android.net.LocalSocket;
import android.os.IBinder;
import android.os.Parcel;
import android.os.SystemClock;
import android.util.Base64;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileWriter;
import java.io.FileReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Method;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Runs as the system uid with gid log (NEMESIS starts it as root; HelperLaunch drops to uid 1000 / gid 1007 at once so
 * the stock navi's ExSL log lines are readable). Accepts one media key per connection on the abstract
 * socket "k8home.keys", only from the K8 home theme app's uid and only previous / play-pause / next,
 * and replays it through IModeManager.generateKeyEvent like the steering-wheel switch.
 * A normal app cannot do this itself: the mode manager drops keys from callers without
 * INJECT_EVENTS (confirmed in the car on 2026-11-16).
 */
public final class KeyHelper {
    static final String SOCKET = "k8home.keys";
    static final String CLIENT_PACKAGE = "io.github.k8home";
    static final String SERVICE = "com.hkmc.micom.mode";
    static final String DESCRIPTOR = "com.hkmc.mode.IModeManager";
    static final int TRANSACTION_GENERATE_KEY_EVENT = 0x62;
    static final long MIN_INTERVAL_MS = 250;
    /**
     * "guide": the stock navigation's guidance-list expand/collapse button sits under the theme's navigation
     * row (bottom-right of the 1920x720 navi screen; another Gen5W theme taps the same spot from inside the
     * navi app). Only this one point, and only while the stock navi is in front.
     */
    static final int GUIDE = 1000, GUIDE_SPLIT = 1009;
    static final int BACK = 1001;
    /**
     * "aa" / "carplay": open the connected projection screen. Their activities are not exported (system uid only);
     * the stock launcher opens them the same way. Fixed components only.
     */
    static final int AA = 1002, CARPLAY = 1003;
    static final int WEATHER = 1004;   // 1.0.19: 순정 날씨(Kia Connect) 화면 — 내보내지 않은 활동이라 테마가 직접 못 연다
    /** "log": 테스터 진단 로그를 USB 에 저장(saveLog). */
    static final int SAVE_LOG = 1050; // WEATHER(1004)와 겹치면 로그 대신 날씨가 열린다.
    /**
     * "navistate" / "navistate split": 상주 ExSL 로그 워처로 순정 내비의 현재 상태(map / pick 1111 /
     * route-sel / sub <씬> / unknown / not-navi)를 1ms 안에 돌려준다.
     * "pickscan" / "pickscan split": 좌표 찍기 단추 4개를 확인해 자리를 기억한다(ExSL 환경에서는
     * uiautomator 폴백을 타지 않으며, 비-ExSL 기기에서만 uiautomator dump 로 폴백).
     * "pick1".."pick4": 기억한 자리를 한 번 누른다(순정 내비가 앞일 때만).
     */
    static final int PICK_SCAN = 1005, NAVI_STATE = 1006, NAVI_STATE_SPLIT = 1007, PICK_SCAN_SPLIT = 1008;
    static final int PICK_TAP = 1010;
    static final String[] PICK_LABELS = {"목적지 설정", "경유지 추가", "위치 저장", "주변 검색"};
    // K8 Gen5W 순정 내비(OpenGL SurfaceView, 1920x720) 좌표 찍기 하단 4버튼 중심(2026-11-30 실차 픽셀 측정).
    static final float[][] STOCK_PICK_POINTS = {
        {238f, 673f}, {720f, 673f}, {1201f, 673f}, {1682f, 673f}
    };
    // 분할화면(좌 1280px, 실차 캡처 navi-nearby-result.png 확인) 좌표 찍기 하단 4버튼 중심.
    static final float[][] STOCK_PICK_POINTS_SPLIT = {
        {160f, 673f}, {480f, 673f}, {800f, 673f}, {1120f, 673f}
    };
    // 경로 선택 화면(검색 → 경로 개요, 추천/빠른 경로) 순정 하단 3버튼: 안내 시작·경유지 추가·경로 탐색 옵션.
    // 하단 줄을 3등분한 칸 가운데(실차 사진 2026-12-03, 전체 1920). 분할(왼쪽 1280px)은 같은 비율로 추정(실차 미확인).
    static final String[] ROUTE_LABELS = {"안내 시작", "경유지 추가", "경로 탐색 옵션"};
    static final float[][] STOCK_ROUTE_POINTS = { {320f, 673f}, {960f, 673f}, {1600f, 673f} };
    static final float[][] STOCK_ROUTE_POINTS_SPLIT = { {213f, 673f}, {640f, 673f}, {1067f, 673f} };
    static final int ROUTE_TAP = PICK_TAP + 4;   // "pick5".."pick7"
    private static volatile boolean lastStateSplit;
    static final String PICK_DUMP = "/data/system/k8home-pick.xml";
    // 순정 좌표 찍기는 지도를 누른 때부터 15~18초에 저절로 끝난다(실측). 화면 읽기 시작 때부터 14초만 쓴다(검수: 끝난 뒤 엉뚱한 탭).
    static final long PICK_VALID_MS = 14000;
    // 상주 ExSL 워처: 스크롤 모드 안전 상한(순정 15~18초 + 여유), 유휴 자동 정지(120초), 초기 버퍼 워밍업(250ms).
    static final long EXSL_SCROLL_MAX_MS = 25000;
    /** 검색 결과 장소를 지도에 띄운 순정 화면(하단 4단추, 4번째는 주차장). */
    static final String POI_RESULT_SCENE = "Search_Places_Result";
    private static final String POI_PREVIEW_SCENE = "Map_Preview";
    static final long EXSL_IDLE_STOP_MS = 120000;
    static final long EXSL_WARMUP_MS = 250;
    // 워처 멈춤 감시: 실차(2026-12-03 16:47~, 재부팅 뒤) 도우미의 "logcat -s ExSL:I" 가 살아 있는데 줄을 하나도 안 내보내
    // (logcat poll 대기·읽기 스레드 pipe_wait) 상태가 "map" 에 굳었다 → 검색·경로 선택(route-sel)·좌표 찍기를 못 알아봄.
    // 내비가 켜져 있으면 ExSL 은 2초 넘게 조용한 적이 없다(실차 15분 기록). 테마가 상태를 묻는 중(지도 앞)인데
    // 6초 동안 한 줄도 없으면 logcat 을 죽여 다시 띄운다(다시 띄우면 버퍼의 최근 줄로 지금 화면을 되찾는다).
    static final long EXSL_STALL_MS = 6000;
    private static volatile long exslLastLineAt;
    // 2026-12-04: 위 "멈춤"의 실제 원인은 권한이었다(HelperLaunch). 다시 띄워도 소용없으므로 줄 없이 다시 띄운 횟수만큼
    // 간격을 늘리고(6·12·24·48·60초), 테마가 10초 넘게 물었는데 ExSL 을 한 줄도 못 받았으면 "못 읽음"으로 본다.
    // 못 읽음이면 exsl.seen 표시 파일이 있어도 "map" 대신 "unknown" 을 답한다(전엔 "map" 이 고장을 가려 경로 선택·좌표 찍기가
    // 조용히 안 나왔다). 내비가 앞이면 ExSL 은 1초마다 찍히므로(실차 15분 기록) 10초 0줄은 정상일 수 없다.
    static final long EXSL_BLIND_MS = 10000;
    static final long EXSL_STALL_MAX_MS = 60000;
    private static long exslLinesTotal;
    private static int exslQuietRestarts;
    private static boolean exslBlind;
    /** 탭할 때마다 올림. 탭 뒤에 끝난 화면 읽기 결과는 버린다(검수: 늦은 결과가 지난 좌표를 되살림). */
    private static int pickGen;
    private static final float[][] pickPoints = new float[PICK_LABELS.length][];
    private static long pickScanAt;
    private static volatile long lastPickTapAt;

    private static final Object exslLock = new Object();
    private static boolean everSawExsl;
    // everSawExsl 을 도우미 재시작(업데이트 설치·NEMESIS 재기동) 뒤에도 기억하는 표시 파일. 메모리에만 두면 재시작 직후
    // 로그 버퍼(실차 2~3분 분량)에 ExSL 줄이 없을 때 uiautomator 로 폴백해 "notext" 가 나고, 테마가 그 세션 내내
    // 좌표 찍기를 못 한다고 보고 지도를 누를 때마다 하단바를 18초 숨겼다(실차 test112, 2026-12-03).
    static final String EXSL_SEEN_MARK = "/data/nemesis/logs/k8home.keys/exsl.seen";
    // 표시 파일이 없을 때 첫 좌표 찍기 조회가 ExSL 줄을 기다리는 시간(지도를 누르면 곧 ExSL 스크롤 로그가 나온다).
    static final long EXSL_FIRST_WAIT_MS = 1200;
    private static long exslStartedAt;
    private static long exslLastQueryAt;
    private static int exslScrollMode;
    private static long exslScrollAt;
    /** 1.0.81: 지도에서 POI(장소·시설물)를 찍었는지 여부(pickPOISymbol / pickingType(1) / Preview 스크롤).
     *  true 면 순정 하단 4번째 단추가 '주차장'("poi 1111"), false 면 '주변 검색'("pick 1111"). */
    private static boolean exslPickPoi;
    private static String exslScene = "";
    private static boolean exslSubScreen;
    private static boolean exslWaitingRoute;
    private static boolean exslWatcherRunning;
    private static int exslWatcherGen;
    private static Process exslProcess;
    private static int exslWarmupThreads;
    static final String AA_COMPONENT = "com.google.android.projection.sink/.ui.MainActivity";
    static final String CARPLAY_COMPONENT = "com.daudio.app.dipo/.ui.DipoActivity";
    static final String WEATHER_COMPONENT = "com.hkmc.telematics.Weather/.ui.WeatherActivity";
    static final float GUIDE_X = 1850f, GUIDE_Y = 675f;
    static final float GUIDE_SPLIT_X = 1210f, GUIDE_SPLIT_Y = 675f;
    /**
     * 1.0.13 "navmenu" / "navmenu split": 순정 지도 하단 왼쪽 '메뉴' 단추(테마 하단바 아래)를 한 번 누른다 → 지도 위 빠른 메뉴
     * (경로 탐색·주변 정보·위치 저장·내 차 위치 공유·주변 교통정보·화면 끄기). 실차 2026-12-11 캡처: 단추 x 4~143, y 628~716,
     * 눌러도 장면은 Map_Normal 그대로(ExSL "quick menu state updated: screen(1), state(1)"). 분할은 왼쪽 끝이라 같은 자리로 추정(미확인).
     * 좌표 찍기·경로 선택·하위 화면에선 그 자리에 다른 단추가 있으므로 "map" 일 때만 누르고 아니면 "not-map".
     */
    static final int NAVI_MENU = 1020, NAVI_MENU_SPLIT = 1021;
    static final float NAVI_MENU_X = 73f, NAVI_MENU_Y = 672f;
    static final String NAVI_PACKAGE = "com.mnsoft.navi";
    static final String STREAM_COVER_DIR = "/data/data/com.daudio.app.musicstreaming/cache/image_manager_disk_cache";
    static final String[] STREAM_DB_PATHS = {
        "/securedata/com.daudio.app.musicstreaming/StreamingMusic.db",
        "/data/data/com.daudio.app.musicstreaming/databases/StreamingMusic.db"
    };
    static final int STREAM_LIST_MAX_ITEMS = 300;
    static final int USB_LIST_MAX_ITEMS = 300;
    static final int USB_SCAN_MAX_DEPTH = 5;
    static final int USB_SCAN_MAX_ENTRIES = 2500;
    static final int PLAYLIST_MAX_BYTES = 320 * 1024;
    static final int KEYCODE_TUNE_UP = 223;
    static final int KEYCODE_TUNE_DOWN = 224;
    static final int KEYCODE_TUNE_ENTER = 243;
    private static final int MAX_PLAYLIST_WORKERS = 2;
    private static final Object playlistLock = new Object();
    private static int playlistWorkers;
    static final int STREAM_COVER_MIN_BYTES = 128;
    static final int STREAM_COVER_MAX_BYTES = 2 * 1024 * 1024;
    static final int STREAM_COVER_SKIP_MAX_LEN = 160;
    private static final int STREAM_URL_MAX_LEN = 512;
    private static final long STREAM_WATCH_IDLE_STOP_MS = 120000L;
    private static final String STREAM_THUMB_MARKER = "getThumbImage url:";
    private static final String STREAM_MOVE_INFO_MARKER = "moveIndex changeIndex:";
    private static final String STREAM_MOVE_NEW_MARKER = "moveIndex mChangeIndex is ";
    private static final Object streamLock = new Object();
    private static boolean streamWatcherRunning;
    private static int streamWatcherGen;
    private static long streamLastQueryAt;
    private static Process streamProcess;
    private static String lastObservedStreamUrl = "";
    /** 표지 주소 ↔ 곡 이름 짝(streamLock 으로 보호). 2026-12-08 이전 곡 표지가 새 곡에 뜨던 문제. */
    private static final StreamTitleThumbs titleThumbs = new StreamTitleThumbs();
    private static final String STREAM_SONG_MARKER = "songName == ";
    private static long lastObservedStreamUrlWall;
    private static int lastTuneChangeIdx = -1;
    private static int lastTuneCurIdx = -1;
    private static int lastTuneListSize = -1;
    private static int lastTuneSeq;
    private static long lastTuneAt;
    private static int streamJumpGen;
    private static long lastStreamLineAt;
    private static long lastStreamLineWall;
    private static final String[] recentStreamLines = new String[3];
    private static int recentStreamPos;

    private static long lastKeyMs;

    private static int acceptFails;

    private KeyHelper() {}

    public static void main(String[] args) throws IOException {
        // NEMESIS 가 root 로 띄우면 gid=log·uid=system 으로 내려가 다시 실행한다(그래야 순정 내비 ExSL 이 보인다, HelperLaunch).
        HelperLaunch.dropRootIfNeeded(KeyHelper.class.getName(), args);
        log("start");
        log("creds " + HelperLaunch.describeCreds());
        loadExslSeenMark();
        watchOwnDex();
        BlackBox.start();
        // 업데이트 때 앞 도우미가 아직 소켓을 쥐고 있으면 바로 실패해 NEMESIS 가 5번 만에 포기했다(실차 2026-11-23).
        // 최대 60초 동안 1초마다 다시 잡는다.
        LocalServerSocket server = null;
        for (int tries = 0; server == null; tries++) {
            try {
                server = new LocalServerSocket(SOCKET);
            } catch (IOException busy) {
                if (tries >= 60) throw busy;
                log("socket busy, retry " + (tries + 1));
                try { Thread.sleep(1000); } catch (InterruptedException ignored) { }
            }
        }
        while (true) {
            LocalSocket client;
            try {
                client = server.accept();
                client.setSoTimeout(2000);
                acceptFails = 0;
            } catch (IOException e) {
                // 핸들이 모자라면(EMFILE) 바로 죽지 않고 잠깐 쉬었다 다시. 계속되면 끝내 NEMESIS 가 새로 띄우게 한다.
                log("accept: " + e);
                if (++acceptFails >= 20) throw e;
                try { Thread.sleep(500); } catch (InterruptedException ignored) { }
                continue;
            }
            boolean handedOff = false;
            try {
                handedOff = handle(client);
            } catch (Exception e) {
                log("client error: " + e);
            } finally {
                if (!handedOff) {
                    closeClient(client);
                }
            }
        }
    }

    /** true 면 그 연결은 다른 스레드가 맡아 닫는다(좌표 찍기 화면 구조 읽기: 수 초 걸려 미디어 키 등을 막지 않게). */
    static boolean handle(LocalSocket client) throws Exception {
        int uid = client.getPeerCredentials().getUid();
        int allowed = clientUid(false);
        if (uid != allowed) allowed = clientUid(true);
        OutputStream out = client.getOutputStream();
        if (uid != allowed) {
            log("rejected uid " + uid);
            out.write("denied\n".getBytes("US-ASCII"));
            return false;
        }
        String line = readLine(client.getInputStream());
        String trimmed = line == null ? "" : line.trim();
        if (trimmed.equals("streamcover") || trimmed.startsWith("streamcover ")) {
            return startStreamCover(client, out, trimmed);
        }
        if (trimmed.equals("streamlist") || trimmed.startsWith("streamlist ")) {
            return startStreamList(client, out, trimmed);
        }
        if (trimmed.equals("streamjump") || trimmed.startsWith("streamjump ")) {
            return startStreamJump(client, out, trimmed);
        }
        if (trimmed.equals("usblist")) {
            return startUsbList(client, out);
        }
        if (trimmed.startsWith("usbart ")) {
            return startUsbArt(client, out, trimmed);
        }
        if (trimmed.startsWith("stockframe ")) {
            return startStockFrame(client, out, trimmed);
        }
        if (trimmed.startsWith("radioprog ")) {   // 1.0.149: 순정 라디오의 지금 프로그램(RadioInfoWatch, 읽기만, UTF-8 한 줄)
            int kHz = 0;
            try { kHz = Integer.parseInt(trimmed.substring(10).trim()); } catch (NumberFormatException ignored) { }
            boolean fm = kHz >= 76000 && kHz <= 108000;
            out.write(((fm ? RadioInfoWatch.query(kHz, new File(LOG).getParentFile()) : "bad") + "\n").getBytes("UTF-8"));
            return false;
        }
        if (trimmed.startsWith("radioart ")) {
            return startRadioArt(client, out, trimmed);
        }
        if (trimmed.startsWith("mark ")) {   // 1.0.151: "지금 이상해요" — 시각 표시 + 화면 저장(블랙박스)
            String where = trimmed.substring(5).replaceAll("[^A-Za-z0-9_-]", "");
            out.write((BlackBox.mark(where.length() > 24 ? where.substring(0, 24) : where) + "\n").getBytes("US-ASCII"));
            return false;
        }
        if (trimmed.equals("markshot")) {   // 방금 표시한 순간의 화면 사진이 저장됐는지
            out.write((BlackBox.shotState() + "\n").getBytes("US-ASCII"));
            return false;
        }
        if (trimmed.matches("faults \\d{1,18}")) {   // 앱이 스스로 남길 수 없는 이상(FaultWatch) 한 건씩
            out.write((BlackBox.FAULTS.next(Long.parseLong(trimmed.substring(7))) + "\n").getBytes("US-ASCII"));
            return false;
        }
        if (trimmed.startsWith("blackbox ")) {
            String want = trimmed.substring(9);
            out.write((("on".equals(want) || "off".equals(want) ? BlackBox.set("on".equals(want)) : BlackBox.state()) + "\n").getBytes("US-ASCII"));
            return false;
        }
        if (trimmed.startsWith("drivelog ")) {
            return startDriveLog(client, out, trimmed);
        }
        if (trimmed.startsWith("vehdiag ")) {
            return receiveVehicleDiag(client, out, trimmed);
        }
        if (trimmed.startsWith("candump ")) {   // 1.0.196: 다른 차와 비교할 CAN 기록(앱이 읽고 가려서 보낸 글)
            return receiveVehicleDiag(client, out, trimmed);
        }
        if (trimmed.startsWith("logpull ")) {
            return startLogPull(client, out, trimmed);
        }
        if (trimmed.equals("bodyfuel")) {
            out.write((NaviInfoWatch.queryFuel() + "\n").getBytes("US-ASCII"));
            return false;
        }
        if (trimmed.equals("navtbt")) {   // 1.0.43: 홈 지도 카드 회전 안내(NaviInfoWatch 다음 회전, 읽기만, UTF-8 한 줄)
            out.write((NaviInfoWatch.queryTbt() + "\n").getBytes("UTF-8"));
            return false;
        }
        if (trimmed.equals("navinfo")) {   // 1.0.7: 순정 지도 주야간 + EV 도착 배터리(NaviInfoWatch, 읽기만)
            out.write((NaviInfoWatch.query() + "\n").getBytes("US-ASCII"));
            return false;
        }
        int code = parseKey(trimmed);
        if (code < 0) {
            out.write("bad\n".getBytes("US-ASCII"));
            return false;
        }
        if (code == NAVI_STATE || code == NAVI_STATE_SPLIT) {
            return handleNaviState(client, out, code == NAVI_STATE_SPLIT);   // 연타 제한·pickScanning 과 무관
        }
        if (code == PICK_SCAN || code == PICK_SCAN_SPLIT) {
            return startPickScan(client, out, code == PICK_SCAN_SPLIT);      // 연타 제한(lastKeyMs)과 따로
        }
        long now = System.currentTimeMillis();
        if (now - lastKeyMs < MIN_INTERVAL_MS) {
            out.write("busy\n".getBytes("US-ASCII"));
            return false;
        }
        lastKeyMs = now;
        if (code == GUIDE || code == GUIDE_SPLIT) {
            if (!NAVI_PACKAGE.equals(foregroundPackage())) {
                out.write("not-navi\n".getBytes("US-ASCII"));
                return false;
            }
            float gx = code == GUIDE_SPLIT ? GUIDE_SPLIT_X : GUIDE_X;
            float gy = code == GUIDE_SPLIT ? GUIDE_SPLIT_Y : GUIDE_Y;
            if (!tap(gx, gy)) {
                out.write("fail\n".getBytes("US-ASCII"));
                return false;
            }
        } else if (code == NAVI_MENU || code == NAVI_MENU_SPLIT) {
            if (!NAVI_PACKAGE.equals(foregroundPackage())) {
                out.write("not-navi\n".getBytes("US-ASCII"));
                return false;
            }
            ensureExslWatcher();
            boolean plainMap;
            synchronized (exslLock) {   // readNaviState 와 달리 좌표 찍기 자리를 채우지 않고 상태만 본다
                plainMap = everSawExsl && !exslBlind && !exslSubScreen && !exslWaitingRoute
                    && !(exslScrollMode == 1 && SystemClock.elapsedRealtime() - exslScrollAt <= EXSL_SCROLL_MAX_MS);
            }
            if (!plainMap) {
                out.write("not-map\n".getBytes("US-ASCII"));
                return false;
            }
            if (!tap(NAVI_MENU_X, NAVI_MENU_Y)) {
                out.write("fail\n".getBytes("US-ASCII"));
                return false;
            }
            log("navi quick menu tap" + (code == NAVI_MENU_SPLIT ? " split" : ""));
        } else if (code == BACK) {
            if (!NAVI_PACKAGE.equals(foregroundPackage())) {
                out.write("not-navi\n".getBytes("US-ASCII"));
                return false;
            }
            sendBackKey();
        } else if (code == AA || code == CARPLAY || code == WEATHER) {
            final int startCode = code;
            new Thread(new Runnable() {
                @Override public void run() {
                    try {
                        if (startCode == AA) startActivity(AA_COMPONENT);
                        else if (startCode == WEATHER) startActivity(WEATHER_COMPONENT);
                        // test141: 순정 런처(Launcher_WP3)는 DipoActivity 를 CarPlayMode=2·EXTRA_TAB_VALUE=-1 을 실어 연다.
                        else startActivity(CARPLAY_COMPONENT, "--ei", "CarPlayMode", "2", "--ei", "EXTRA_TAB_VALUE", "-1");
                        out.write("ok\n".getBytes("US-ASCII"));
                        out.flush();
                    } catch (Exception e) {
                        log("start activity err: " + e);
                        try { out.write("fail\n".getBytes("US-ASCII")); out.flush(); } catch (IOException ignored) { }
                    } finally {
                        closeClient(client);
                    }
                }
            }, "k8home-start").start();
            return true;
        } else if (code > PICK_TAP && code <= PICK_TAP + PICK_LABELS.length) {
            int index = code - PICK_TAP - 1;
            if (!NAVI_PACKAGE.equals(foregroundPackage())) {
                out.write("not-navi\n".getBytes("US-ASCII"));
                return false;
            }
            float[] at;
            synchronized (pickPoints) {
                at = pickPoints[index];
                boolean fresh = at != null && SystemClock.elapsedRealtime() - pickScanAt <= PICK_VALID_MS;
                // 한 번 누르면 좌표 찍기가 끝나므로 기억한 자리를 지운다(끝난 뒤 엉뚱한 단추를 누르지 않게).
                for (int i = 0; i < pickPoints.length; i++) pickPoints[i] = null;
                pickScanAt = 0;
                pickGen++;
                if (!fresh) at = null;
            }
            if (at == null) {
                out.write("stale\n".getBytes("US-ASCII"));
                return false;
            }
            lastPickTapAt = SystemClock.elapsedRealtime();
            if (!tap(at[0], at[1])) {   // 주입이 거절되면 성공으로 답하지 않는다
                out.write("fail\n".getBytes("US-ASCII"));
                return false;
            }
            lastPickTapAt = SystemClock.elapsedRealtime();
            // 목적지 설정(0)·경유지 추가(1)는 경로 탐색/경유지로 빠져나가므로 스크롤 모드를 닫는다.
            // 위치 저장(2)·주변 검색/주차장(3)은 돌아왔을 때 순정 십자선이 살아 있으므로 강제로 지우지 않는다.
            if (index == 0 || index == 1) {
                synchronized (exslLock) {
                    exslScrollMode = 0;
                    exslScrollAt = 0;
                    exslPickPoi = false;
                }
            }
        } else if (code > ROUTE_TAP && code <= ROUTE_TAP + ROUTE_LABELS.length) {
            int index = code - ROUTE_TAP - 1;
            if (!NAVI_PACKAGE.equals(foregroundPackage())) {
                out.write("not-navi\n".getBytes("US-ASCII"));
                return false;
            }
            boolean waiting;
            synchronized (exslLock) { waiting = exslWaitingRoute && !exslSubScreen && "Map_Overview".equals(exslScene); }
            if (!waiting) {   // 경로 선택 화면이 이미 끝났으면(자동 안내 시작 등) 엉뚱한 자리를 누르지 않는다
                out.write("stale\n".getBytes("US-ASCII"));
                return false;
            }
            float[] at = (lastStateSplit ? STOCK_ROUTE_POINTS_SPLIT : STOCK_ROUTE_POINTS)[index];
            if (!tap(at[0], at[1])) {
                out.write("fail\n".getBytes("US-ASCII"));
                return false;
            }
            log("route tap " + ROUTE_LABELS[index] + (lastStateSplit ? " split" : ""));
        } else if (code == SAVE_LOG) {
            if (!saveLogBusy.compareAndSet(false, true)) {
                out.write("busy\n".getBytes("US-ASCII"));
                return false;
            }
            new Thread(new Runnable() {
                @Override public void run() {
                    try {
                        String reply = saveLog();
                        out.write(((reply != null && !reply.isEmpty() ? reply : "fail") + "\n").getBytes("US-ASCII"));
                        out.flush();
                    } catch (Exception e) {
                        log("saveLog err: " + e);
                        try { out.write("fail\n".getBytes("US-ASCII")); out.flush(); } catch (IOException ignored) { }
                    } finally {
                        saveLogBusy.set(false);
                        closeClient(client);
                    }
                }
            }, "k8home-savelog").start();
            return true;
        } else {
            sendKey(code);
        }
        out.write("ok\n".getBytes("US-ASCII"));
        return false;
    }

    private static volatile boolean pickScanning;

    /**
     * navistate 요청 처리: 워처가 이미 warm 상태면 메모리에서 1ms 안에 즉시 응답하고,
     * 최초 1회 워밍업(최대 250ms)만 별도 스레드로 넘겨 미디어 키 등 다른 명령을 막지 않는다.
     */
    static boolean handleNaviState(final LocalSocket client, final OutputStream out, final boolean split) throws IOException {
        if (!NAVI_PACKAGE.equals(foregroundPackage())) {
            out.write("not-navi\n".getBytes("US-ASCII"));
            return false;
        }
        if (ensureExslWatcher()) {
            out.write((readNaviState(split) + "\n").getBytes("US-ASCII"));
            return false;
        }
        boolean spawn = false;
        synchronized (exslLock) {
            if (exslWarmupThreads < 4) {
                exslWarmupThreads++;
                spawn = true;
            }
        }
        if (!spawn) {
            out.write((readNaviState(split) + "\n").getBytes("US-ASCII"));
            return false;
        }
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    waitExslWarmup(EXSL_WARMUP_MS);
                    String reply = queryNaviState(split);
                    out.write((reply + "\n").getBytes("US-ASCII"));
                } catch (Exception e) {
                    log("navistate: " + e);
                } finally {
                    synchronized (exslLock) {
                        if (exslWarmupThreads > 0) exslWarmupThreads--;
                    }
                    closeClient(client);
                }
            }
        }, "k8home-navistate").start();
        return true;
    }

    /** 화면 구조 읽기는 따로 스레드에서 한 번에 하나만(진행 중이면 "busy"). 그동안 다른 명령은 그대로 받는다. */
    static boolean startPickScan(final LocalSocket client, final OutputStream out, final boolean split) throws IOException {
        if (pickScanning) {
            out.write("busy\n".getBytes("US-ASCII"));
            return false;
        }
        pickScanning = true;
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    String reply = NAVI_PACKAGE.equals(foregroundPackage()) ? scanPick(split) : "not-navi";
                    out.write((reply + "\n").getBytes("US-ASCII"));
                } catch (Exception e) {
                    log("pick scan: " + e);
                } finally {
                    pickScanning = false;
                    closeClient(client);
                }
            }
        }, "k8home-pick-scan").start();
        return true;
    }

    private static final class StreamCoverCandidate {
        final File file;
        final String name;
        final long len;
        final long mtime;
        final String version;

        StreamCoverCandidate(File file, String name, long len, long mtime) {
            this.file = file;
            this.name = name;
            this.len = len;
            this.mtime = mtime;
            this.version = name + ":" + len + ":" + mtime;
        }
    }

    private static final java.util.concurrent.ExecutorService streamCoverPool =
        java.util.concurrent.Executors.newFixedThreadPool(2);
    private static final java.util.concurrent.atomic.AtomicBoolean saveLogBusy =
        new java.util.concurrent.atomic.AtomicBoolean(false);
    // 1.0.182: 앱이 진단 로그 저장 직전에 소켓으로 전달한 타차종 호환성 보고서(최대 128KB, 2분 보관).
    private static final Object VEH_DIAG_LOCK = new Object();
    private static final int MAX_VEH_DIAG_BYTES = 128 * 1024;
    private static final long VEH_DIAG_TTL_MS = 120_000L;
    private static String lastVehDiagText = "";
    private static long lastVehDiagAt;
    private static String lastCanDump = "";
    private static long lastCanDumpAt;

    /** "vehdiag <bytes>\n<utf8>"(또는 "candump …") — 앱이 생성한 타차종 호환성 보고서를 받아 메모리에 잠시 보관한다. */
    private static boolean receiveVehicleDiag(LocalSocket client, OutputStream out, String header) throws IOException {
        int size;
        try {
            size = Integer.parseInt(header.substring(header.indexOf(' ') + 1).trim());
        } catch (NumberFormatException bad) {
            out.write("bad\n".getBytes("US-ASCII"));
            return false;
        }
        if (size <= 0 || size > MAX_VEH_DIAG_BYTES) {
            out.write("bad\n".getBytes("US-ASCII"));
            return false;
        }
        client.setSoTimeout(5000);
        InputStream in = client.getInputStream();
        byte[] buf = new byte[size];
        int got = 0;
        while (got < size) {
            int n = in.read(buf, got, size - got);
            if (n < 0) break;
            got += n;
        }
        if (got != size) {
            out.write("short\n".getBytes("US-ASCII"));
            return false;
        }
        String text = new String(buf, "UTF-8");
        synchronized (VEH_DIAG_LOCK) {
            if (header.startsWith("candump ")) {
                lastCanDump = text;
                lastCanDumpAt = SystemClock.elapsedRealtime();
            } else {
                lastVehDiagText = text;
                lastVehDiagAt = SystemClock.elapsedRealtime();
            }
        }
        log(header.substring(0, 7) + " received " + size + " bytes");
        out.write("ok\n".getBytes("US-ASCII"));
        return false;
    }

    private static boolean startStreamCover(final LocalSocket client, final OutputStream out, final String line) {
        streamCoverPool.execute(new Runnable() {
            @Override public void run() {
                try {
                    handleStreamCover(out, line);
                } catch (Exception e) {
                    log("streamcover err: " + e);
                } finally {
                    closeClient(client);
                }
            }
        });
        return true;
    }

    static boolean handleStreamCover(OutputStream out, String line) throws IOException {
        return handleStreamCover(out, line, new File(STREAM_COVER_DIR));
    }

    /**
     * Read-only lookup of the active Melon/Genie track's album art:
     * 1) Extract the exact album-art URL from stock HKMC_MusicStreaming's own MusicStreaming:D log
     *    ("getThumbImage url: https://..."), then check Glide 3.x disk cache (<sha256(url)>.0) with no mtime cutoff.
     * 2) If not in Glide disk cache (background playback downloads via AsyncTaskGetAlbumImg to RAM only),
     *    reply with "url <ver> <url>\n" so the theme can fetch that exact official CDN image once and cache it.
     * 3) If no URL log is available yet, fall back to scanning STREAM_COVER_DIR by mtime >= earliestMs.
     * Request : "streamcover <earliestMs>" or "streamcover <earliestMs> <skipVersion>"
     * Reply   : "bad\n" | "none\n" | "same <version>\n" | "url <version> <url>\n" | "ok <version> <len>\n" + <bytes>
     */
    static boolean handleStreamCover(OutputStream out, String line, File dir) throws IOException {
        if (line == null) {
            out.write("bad\n".getBytes("US-ASCII"));
            out.flush();
            return false;
        }
        String[] parts = line.trim().split("\\s+");
        if (parts.length < 2 || parts.length > 4 || !"streamcover".equals(parts[0])) {
            out.write("bad\n".getBytes("US-ASCII"));
            out.flush();
            return false;
        }
        long earliestMs;
        try {
            earliestMs = Long.parseLong(parts[1]);
        } catch (NumberFormatException e) {
            out.write("bad\n".getBytes("US-ASCII"));
            out.flush();
            return false;
        }
        if (earliestMs < 0) {
            out.write("bad\n".getBytes("US-ASCII"));
            out.flush();
            return false;
        }
        String skipVersion;
        if (parts.length >= 3) {
            skipVersion = "-".equals(parts[2].trim()) ? "" : parts[2].trim();
            if (skipVersion.length() > STREAM_COVER_SKIP_MAX_LEN) {
                out.write("bad\n".getBytes("US-ASCII"));
                out.flush();
                return false;
            }
        } else {
            skipVersion = "";
        }
        // 4번째 칸: 곡 제목(Base64 URL-safe, UTF-8). 있으면 그 제목에 묶인 표지 주소만 돌려준다.
        String reqTitle = "";
        if (parts.length == 4) {
            try {
                reqTitle = new String(Base64.decode(parts[3].trim(), Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING), "UTF-8");
            } catch (IllegalArgumentException e) {
                reqTitle = "";
            }
        }
        ensureStreamWatcher();
        String thumbUrl;
        long thumbWall;
        boolean titleMode = false;
        synchronized (streamLock) {
            thumbUrl = lastObservedStreamUrl;
            thumbWall = lastObservedStreamUrlWall;
            if (!reqTitle.isEmpty() && titleThumbs.seen()) {
                titleMode = true;
                thumbUrl = titleThumbs.lookup(reqTitle);
                thumbWall = 0L;   // 제목으로 확인한 주소는 시간 제한 없이 쓴다
            }
        }
        // 1.0.174: 로그(sendSongInfoCluster)를 놓쳤거나 부팅·백그라운드 재생·로그 순환으로 titleThumbs 에 없으면
        // 순정 StreamingMusic.db(img_duration)에서 제목 기준 공식 표지 URL 을 읽기 전용·캐시로 조회한다.
        boolean matchedByTitle = !thumbUrl.isEmpty() && titleMode;
        if (thumbUrl.isEmpty() && !reqTitle.isEmpty()) {
            String dbUrl = lookupStreamDbCoverUrl(reqTitle);
            if (!dbUrl.isEmpty()) {
                thumbUrl = dbUrl;
                thumbWall = 0L;
                matchedByTitle = true;
            }
        }
        if (titleMode && !matchedByTitle) {
            // DB 에서도 못 찾았으면: 이번 곡 시작(earliestMs) 이후에 새로 찍힌 표지 URL 이 있을 때만 사용한다.
            String freshObs = "";
            long freshWall = 0L;
            synchronized (streamLock) {
                if (!lastObservedStreamUrl.isEmpty() && earliestMs > 0 && lastObservedStreamUrlWall >= earliestMs) {
                    freshObs = lastObservedStreamUrl;
                    freshWall = lastObservedStreamUrlWall;
                }
            }
            if (freshObs.isEmpty()) {
                out.write("none\n".getBytes("US-ASCII"));
                out.flush();
                return false;
            }
            thumbUrl = freshObs;
            thumbWall = freshWall;
        }
        if (matchedByTitle) {
            skipVersion = "";   // 같은 앨범 연속 곡도 제목으로 확인했으니 "same" 으로 미루지 않는다
        }
        if (!thumbUrl.isEmpty()) {
            String sha = sha256Hex(thumbUrl);
            if (sha.length() >= 16) {
                boolean urlFresh = earliestMs <= 0 || thumbWall <= 0 || thumbWall >= earliestMs;
                String urlVer = "url:" + sha.substring(0, 16);
                if (dir != null && dir.isDirectory()) {
                    File exact = new File(dir, sha + ".0");
                    if (exact.isFile()) {
                        long len = exact.length();
                        long mtime = exact.lastModified();
                        if (len >= STREAM_COVER_MIN_BYTES && len <= STREAM_COVER_MAX_BYTES && isImageFile(exact)) {
                            String ver = "glide:" + sha.substring(0, 16) + ":" + len;
                            if (!skipVersion.isEmpty() && ver.equals(skipVersion)) {
                                out.write(("same " + ver + "\n").getBytes("US-ASCII"));
                                out.flush();
                                return false;
                            }
                            if (urlFresh || mtime >= earliestMs) {
                                byte[] data = readFileBounded(exact, len, mtime);
                                if (data != null) {
                                    out.write(("ok " + ver + " " + data.length + "\n").getBytes("US-ASCII"));
                                    out.write(data);
                                    out.flush();
                                    return false;
                                }
                            }
                        }
                    }
                }
                if (!skipVersion.isEmpty() && urlVer.equals(skipVersion)) {
                    out.write(("same " + urlVer + "\n").getBytes("US-ASCII"));
                    out.flush();
                    return false;
                }
                if (urlFresh) {
                    out.write(("url " + urlVer + " " + thumbUrl + "\n").getBytes("US-ASCII"));
                    out.flush();
                    return false;
                }
            }
        }
        if (dir == null || !dir.isDirectory()) {
            out.write("none\n".getBytes("US-ASCII"));
            out.flush();
            return false;
        }
        File[] files = dir.listFiles();
        if (files == null || files.length == 0) {
            out.write("none\n".getBytes("US-ASCII"));
            out.flush();
            return false;
        }
        java.util.List<StreamCoverCandidate> candidates = new java.util.ArrayList<StreamCoverCandidate>();
        for (int i = 0; i < files.length; i++) {
            File f = files[i];
            if (f == null || !f.isFile()) continue;
            String name = f.getName();
            if (name == null || name.isEmpty() || "journal".equals(name)
                    || name.startsWith("journal.") || name.endsWith(".tmp")
                    || !isSafeTokenName(name)) {
                continue;
            }
            long len = f.length();
            if (len < STREAM_COVER_MIN_BYTES || len > STREAM_COVER_MAX_BYTES) continue;
            long mtime = f.lastModified();
            if (mtime < earliestMs) continue;
            candidates.add(new StreamCoverCandidate(f, name, len, mtime));
        }
        if (candidates.isEmpty()) {
            out.write("none\n".getBytes("US-ASCII"));
            out.flush();
            return false;
        }
        final String skipFinal = skipVersion;
        java.util.Collections.sort(candidates, new java.util.Comparator<StreamCoverCandidate>() {
            @Override public int compare(StreamCoverCandidate a, StreamCoverCandidate b) {
                if (a.mtime != b.mtime) return a.mtime < b.mtime ? 1 : -1;
                if (!skipFinal.isEmpty()) {
                    boolean aSkip = a.version.equals(skipFinal);
                    boolean bSkip = b.version.equals(skipFinal);
                    if (aSkip != bSkip) return aSkip ? 1 : -1;
                }
                return b.name.compareTo(a.name);
            }
        });
        for (int i = 0; i < candidates.size(); i++) {
            StreamCoverCandidate c = candidates.get(i);
            if (!isImageFile(c.file)) continue;
            if (!skipVersion.isEmpty() && c.version.equals(skipVersion)) {
                out.write(("same " + c.version + "\n").getBytes("US-ASCII"));
                out.flush();
                return false;
            }
            byte[] data = readFileBounded(c.file, c.len, c.mtime);
            if (data == null) {
                out.write("none\n".getBytes("US-ASCII"));
                out.flush();
                return false;
            }
            out.write(("ok " + c.version + " " + data.length + "\n").getBytes("US-ASCII"));
            out.write(data);
            out.flush();
            return false;
        }
        out.write("none\n".getBytes("US-ASCII"));
        out.flush();
        return false;
    }

    /**
     * 멜론·지니 순정 SQLite DB(StreamingMusic.db)에서 현재 재생 목록을 읽기 전용으로 조회한다.
     * 단일 accept 루프를 막지 않기 위해 별도 워커 스레드로 넘기고, finally 에서 반드시 소켓을 닫는다.
     * 요청: "streamlist <melon|genie> [userType] [base64UrlTitle]"
     * 응답: "ok <byteLen>\n" + <UTF-8 JSON> | "empty\n" | "none\n" | "busy\n" | "bad\n"
     */
    static boolean startStreamList(final LocalSocket client, final OutputStream out, final String line) throws IOException {
        String[] parts = line == null ? new String[0] : line.trim().split("\\s+");
        if (parts.length < 2 || parts.length > 4 || !"streamlist".equals(parts[0])) {
            out.write("bad\n".getBytes("US-ASCII"));
            out.flush();
            return false;
        }
        final String source = parts[1];
        if (!"melon".equals(source) && !"genie".equals(source)) {
            out.write("bad\n".getBytes("US-ASCII"));
            out.flush();
            return false;
        }
        int userType = 0;
        if (parts.length >= 3) {
            try {
                userType = Integer.parseInt(parts[2]);
            } catch (NumberFormatException ignored) {
                userType = 0;
            }
        }
        final int prefUser = (userType == 1 || userType == 2) ? userType : 0;
        String decodedTitle = "";
        if (parts.length >= 4 && parts[3].length() <= 240 && !"-".equals(parts[3])) {
            try {
                byte[] raw = Base64.decode(parts[3], Base64.URL_SAFE | Base64.NO_WRAP);
                decodedTitle = new String(raw, "UTF-8").trim();
            } catch (Exception ignored) {
                decodedTitle = "";
            }
        }
        final String currentTitle = decodedTitle;
        synchronized (playlistLock) {
            if (playlistWorkers >= MAX_PLAYLIST_WORKERS) {
                out.write("busy\n".getBytes("US-ASCII"));
                out.flush();
                return false;
            }
            playlistWorkers++;
        }
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    writePlaylistReply(out, readStreamingPlaylistJson(source, prefUser, currentTitle));
                } catch (Exception e) {
                    log("streamlist " + source + ": " + e);
                    try {
                        out.write("none\n".getBytes("US-ASCII"));
                        out.flush();
                    } catch (IOException ignored) { }
                } finally {
                    synchronized (playlistLock) {
                        if (playlistWorkers > 0) playlistWorkers--;
                    }
                    closeClient(client);
                }
            }
        }, "k8home-streamlist").start();
        return true;
    }

    /** USB 마운트 디렉터리에서 오디오 파일 목록을 읽기 전용으로 스캔한다(워커 스레드). */
    static boolean startUsbList(final LocalSocket client, final OutputStream out) throws IOException {
        synchronized (playlistLock) {
            if (playlistWorkers >= MAX_PLAYLIST_WORKERS) {
                out.write("busy\n".getBytes("US-ASCII"));
                out.flush();
                return false;
            }
            playlistWorkers++;
        }
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    writePlaylistReply(out, scanUsbPlaylistJson());
                } catch (Exception e) {
                    log("usblist: " + e);
                    try {
                        out.write("none\n".getBytes("US-ASCII"));
                        out.flush();
                    } catch (IOException ignored) { }
                } finally {
                    synchronized (playlistLock) {
                        if (playlistWorkers > 0) playlistWorkers--;
                    }
                    closeClient(client);
                }
            }
        }, "k8home-usblist").start();
        return true;
    }

    /** USB 오디오 파일의 내장 ID3 앨범아트(또는 같은 폴더 cover/folder 이미지)를 읽기 전용으로 추출한다. */
    private static boolean startUsbArt(final LocalSocket client, final OutputStream out, String command)
            throws IOException {
        final String arg = command.substring("usbart ".length()).trim();
        if (arg.isEmpty() || arg.length() > 800) {
            out.write("bad\n".getBytes("US-ASCII"));
            out.flush();
            return false;
        }
        final String path;
        try {
            path = new String(Base64.decode(arg, Base64.URL_SAFE), "UTF-8").trim();
        } catch (Exception e) {
            out.write("bad\n".getBytes("US-ASCII"));
            out.flush();
            return false;
        }
        if (!isAllowedUsbAudioPath(path)) {
            out.write("bad\n".getBytes("US-ASCII"));
            out.flush();
            return false;
        }
        synchronized (playlistLock) {
            if (playlistWorkers >= 2) {
                out.write("busy\n".getBytes("US-ASCII"));
                out.flush();
                return false;
            }
            playlistWorkers++;
        }
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    byte[] img = extractUsbArtworkBytes(path);
                    if (img != null && img.length >= 32 && img.length <= STREAM_COVER_MAX_BYTES) {
                        out.write(("ok " + img.length + "\n").getBytes("US-ASCII"));
                        out.write(img);
                    } else {
                        out.write("none\n".getBytes("US-ASCII"));
                    }
                    out.flush();
                } catch (Exception e) {
                    log("usbart: " + e);
                    try {
                        out.write("none\n".getBytes("US-ASCII"));
                        out.flush();
                    } catch (IOException ignored) { }
                } finally {
                    synchronized (playlistLock) {
                        if (playlistWorkers > 0) playlistWorkers--;
                    }
                    closeClient(client);
                }
            }
        }, "k8home-usbart").start();
        return true;
    }

    /** 1.0.149: "radioart <파일 이름 base64>" — 순정 라디오가 저장한 프로그램 그림(epg_logo 폴더 안의 것만, 읽기 전용). */
    private static boolean startRadioArt(final LocalSocket client, final OutputStream out, String command)
            throws IOException {
        File art = null;
        try {
            art = RadioInfoWatch.artFile(new String(Base64.decode(command.substring(9).trim(), Base64.URL_SAFE), "UTF-8"));
        } catch (IllegalArgumentException ignored) { }
        if (art == null) {
            out.write("bad\n".getBytes("US-ASCII"));
            out.flush();
            return false;
        }
        synchronized (playlistLock) {
            if (playlistWorkers >= 2) {
                out.write("busy\n".getBytes("US-ASCII"));
                out.flush();
                return false;
            }
            playlistWorkers++;
        }
        final File file = art;
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    byte[] img = readSmallFileBytes(file, RadioInfoWatch.ART_MAX_BYTES);
                    if (RadioInfoWatch.isImage(img)) {
                        out.write(("ok " + img.length + "\n").getBytes("US-ASCII"));
                        out.write(img);
                    } else {
                        log("radioart: " + (file.exists() ? file.canRead() ? "not an image" : "unreadable" : "missing"));
                        out.write("none\n".getBytes("US-ASCII"));
                    }
                    out.flush();
                } catch (Exception e) {
                    log("radioart: " + e);
                } finally {
                    synchronized (playlistLock) {
                        if (playlistWorkers > 0) playlistWorkers--;
                    }
                    closeClient(client);
                }
            }
        }, "k8home-radioart").start();
        return true;
    }

    /**
     * "stockframe 1|2": 순정 화면구성 › 디지털 액자 › 대기 화면 이미지(운전자 1·2)를 읽기 전용으로 돌려준다.
     * 순정 테마설정(com.android.themesettings, system uid)의 DigitalFrame.db 표 driverN_front(name, file_path)
     * 첫 줄의 파일. 답은 "ok 길이\n"+바이트 / "none\n". DB·파일은 열기만 하고 바꾸지 않는다.
     */
    static final String[] STOCK_FRAME_DB_PATHS = {
        "/data/data/com.android.themesettings/databases/DigitalFrame.db",
        "/data/user/0/com.android.themesettings/databases/DigitalFrame.db"
    };
    static final int STOCK_FRAME_MAX_BYTES = 6 * 1024 * 1024;

    private static boolean startStockFrame(final LocalSocket client, final OutputStream out, String command)
            throws IOException {
        String arg = command.substring("stockframe ".length()).trim();
        final int user = "2".equals(arg) ? 2 : "1".equals(arg) ? 1 : 0;
        if (user == 0) {
            out.write("bad\n".getBytes("US-ASCII"));
            out.flush();
            return false;
        }
        synchronized (playlistLock) {
            if (playlistWorkers >= 2) {
                out.write("busy\n".getBytes("US-ASCII"));
                out.flush();
                return false;
            }
            playlistWorkers++;
        }
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    byte[] img = readStockFrame(user);
                    if (img != null) {
                        out.write(("ok " + img.length + "\n").getBytes("US-ASCII"));
                        out.write(img);
                    } else {
                        out.write("none\n".getBytes("US-ASCII"));
                    }
                    out.flush();
                } catch (Exception e) {
                    log("stockframe: " + e);
                    try {
                        out.write("none\n".getBytes("US-ASCII"));
                        out.flush();
                    } catch (IOException ignored) { }
                } finally {
                    synchronized (playlistLock) {
                        if (playlistWorkers > 0) playlistWorkers--;
                    }
                    closeClient(client);
                }
            }
        }, "k8home-stockframe").start();
        return true;
    }

    private static byte[] readStockFrame(int user) {
        java.util.List<String> paths = new java.util.ArrayList<String>();
        for (int i = 0; i < STOCK_FRAME_DB_PATHS.length && paths.isEmpty(); i++) {
            File f = new File(STOCK_FRAME_DB_PATHS[i]);
            if (!f.isFile() || !f.canRead()) continue;
            SQLiteDatabase db = null;
            android.database.Cursor c = null;
            try {
                db = SQLiteDatabase.openDatabase(f.getAbsolutePath(), null,
                    SQLiteDatabase.OPEN_READONLY | SQLiteDatabase.NO_LOCALIZED_COLLATORS);
                c = db.rawQuery("SELECT file_path FROM driver" + user + "_front ORDER BY _id LIMIT 8", null);
                while (c.moveToNext()) {
                    String p = c.getString(0);
                    if (p == null) continue;
                    p = p.trim();
                    // 순정은 "file:///oem_data/wallpaper/User_1/front_image/<시각>_0" 처럼 URL 로 저장한다(2026-12-04 실차).
                    if (p.startsWith("file://")) p = android.net.Uri.decode(p.substring("file://".length()));
                    if (!p.isEmpty()) paths.add(p);
                }
            } catch (Throwable t) {
                log("stockframe db: " + t);
            } finally {
                if (c != null) {
                    try { c.close(); } catch (Throwable ignored) { }
                }
                if (db != null) {
                    try { db.close(); } catch (Throwable ignored) { }
                }
            }
        }
        for (int i = 0; i < paths.size(); i++) {
            String p = paths.get(i);
            if (!p.startsWith("/") || p.indexOf("..") >= 0 || p.indexOf('\0') >= 0 || p.length() > 512) continue;
            File img = new File(p);
            if (!img.isFile() || !img.canRead() || img.length() < 64 || img.length() > STOCK_FRAME_MAX_BYTES) continue;
            byte[] bytes = readSmallFileBytes(img, STOCK_FRAME_MAX_BYTES);
            if (bytes == null || bytes.length < 64) continue;
            boolean jpeg = (bytes[0] & 0xff) == 0xff && (bytes[1] & 0xff) == 0xd8;
            boolean png = (bytes[0] & 0xff) == 0x89 && bytes[1] == 'P' && bytes[2] == 'N' && bytes[3] == 'G';
            boolean webp = bytes[0] == 'R' && bytes[1] == 'I' && bytes[2] == 'F' && bytes[3] == 'F'
                && bytes[8] == 'W' && bytes[9] == 'E' && bytes[10] == 'B' && bytes[11] == 'P';
            boolean bmp = bytes[0] == 'B' && bytes[1] == 'M';
            if (jpeg || png || webp || bmp) return bytes;
            log("stockframe: unknown image header " + String.format(Locale.US, "%02x%02x%02x%02x",
                bytes[0] & 0xff, bytes[1] & 0xff, bytes[2] & 0xff, bytes[3] & 0xff) + " in " + img.getName());
        }
        if (!paths.isEmpty()) log("stockframe: no readable image among " + paths.size());
        return null;
    }

    private static boolean isAllowedUsbAudioPath(String path) {
        if (path == null || path.isEmpty() || path.length() > 512) return false;
        if (path.indexOf("..") >= 0 || path.indexOf('\0') >= 0) return false;
        return path.startsWith("/storage/usb") || path.startsWith("/mnt/media_rw/usb");
    }

    private static byte[] extractUsbArtworkBytes(String path) {
        File f = new File(path);
        if (!f.isFile() && path.startsWith("/storage/usb")) {
            File alt = new File("/mnt/media_rw/" + path.substring("/storage/".length()));
            if (alt.isFile()) f = alt;
        }
        if (!f.isFile() || !f.canRead()) return null;
        MediaMetadataRetriever mmr = null;
        try {
            mmr = new MediaMetadataRetriever();
            mmr.setDataSource(f.getAbsolutePath());
            byte[] pic = mmr.getEmbeddedPicture();
            if (pic != null && pic.length >= 32 && pic.length <= STREAM_COVER_MAX_BYTES) {
                return pic;
            }
        } catch (Throwable ignored) {
        } finally {
            if (mmr != null) {
                try { mmr.release(); } catch (Throwable ignored) { }
            }
        }
        File parent = f.getParentFile();
        if (parent != null && parent.isDirectory()) {
            String[] names = { "cover.jpg", "folder.jpg", "albumart.jpg", "Cover.jpg", "Folder.jpg", "cover.png", "folder.png" };
            for (int i = 0; i < names.length; i++) {
                File img = new File(parent, names[i]);
                if (img.isFile() && img.canRead() && img.length() >= 32 && img.length() <= STREAM_COVER_MAX_BYTES) {
                    byte[] bytes = readSmallFileBytes(img, STREAM_COVER_MAX_BYTES);
                    if (bytes != null) return bytes;
                }
            }
        }
        return null;
    }

    private static byte[] readSmallFileBytes(File file, int maxBytes) {
        java.io.FileInputStream in = null;
        try {
            long len = file.length();
            if (len < 32 || len > maxBytes) return null;
            byte[] buf = new byte[(int) len];
            in = new java.io.FileInputStream(file);
            int off = 0;
            while (off < buf.length) {
                int n = in.read(buf, off, buf.length - off);
                if (n <= 0) break;
                off += n;
            }
            return off == buf.length ? buf : null;
        } catch (Throwable ignored) {
            return null;
        } finally {
            if (in != null) try { in.close(); } catch (Throwable ignored) { }
        }
    }

    private static void writePlaylistReply(OutputStream out, String json) throws IOException {
        if (json == null) {
            out.write("none\n".getBytes("US-ASCII"));
            out.flush();
            return;
        }
        if (json.isEmpty()) {
            out.write("empty\n".getBytes("US-ASCII"));
            out.flush();
            return;
        }
        byte[] data = json.getBytes("UTF-8");
        if (data.length > PLAYLIST_MAX_BYTES) {
            out.write("none\n".getBytes("US-ASCII"));
            out.flush();
            return;
        }
        out.write(("ok " + data.length + "\n").getBytes("US-ASCII"));
        out.write(data);
        out.flush();
    }

    private static final Object STREAM_DB_COVER_LOCK = new Object();
    private static String streamDbCoverSig = "";
    private static long streamDbCoverCheckedAt = 0L;
    private static final long STREAM_DB_COVER_CHECK_MS = 1500L;
    private static final int STREAM_DB_COVER_MAX = 600;
    private static java.util.LinkedHashMap<String, String> streamDbCoverMap =
        new java.util.LinkedHashMap<String, String>(64, 0.75f, false);

    private static final String[] STREAM_DB_COVER_TABLES = {
        "FirstUserMelonSong", "SecondUserMelonSong",
        "FirstUserGenieSong", "SecondUserGenieSong",
        "FirstUserRadioSearchMelonSong", "SecondUserRadioSearchMelonSong",
        "FirstUserRadioSearchGenieSong", "SecondUserRadioSearchGenieSong",
        "DataCommonSong"
    };

    /**
     * 1.0.174: 멜론·지니 순정 StreamingMusic.db 의 song_name -> img_duration(공식 CDN 표지 URL) 매핑을
     * 파일 mtime/크기 지문으로 캐시해 O(1) 조회한다. DB 변경이 없으면 SQLite 를 다시 열지 않는다.
     */
    static String lookupStreamDbCoverUrl(String reqTitle) {
        String key = StreamTitleThumbs.norm(reqTitle);
        if (key.isEmpty()) return "";
        synchronized (STREAM_DB_COVER_LOCK) {
            long now = SystemClock.elapsedRealtime();
            if (streamDbCoverSig.isEmpty() || now - streamDbCoverCheckedAt >= STREAM_DB_COVER_CHECK_MS) {
                streamDbCoverCheckedAt = now;
                refreshStreamDbCoverMapLocked();
            }
            return lookupNormalizedCoverUrl(streamDbCoverMap, key);
        }
    }

    static String lookupNormalizedCoverUrl(java.util.Map<String, String> map, String key) {
        if (map == null || map.isEmpty() || key == null || key.isEmpty()) return "";
        String exact = map.get(key);
        if (exact != null && !exact.isEmpty()) return exact;
        boolean hasNonAscii = false;
        for (int i = 0; i < key.length(); i++) {
            if (key.charAt(i) >= 0x80) { hasNonAscii = true; break; }
        }
        int minLen = hasNonAscii ? 2 : 4;
        if (key.length() < minLen) return "";
        String found = "";
        for (java.util.Map.Entry<String, String> e : map.entrySet()) {
            String k = e.getKey();
            if (k == null || Math.min(k.length(), key.length()) < minLen) continue;
            if (k.startsWith(key) || key.startsWith(k)) found = e.getValue();
        }
        return found;
    }

    private static void refreshStreamDbCoverMapLocked() {
        java.util.List<File> dbs = new java.util.ArrayList<File>();
        StringBuilder sig = new StringBuilder();
        for (int i = 0; i < STREAM_DB_PATHS.length; i++) {
            File f = new File(STREAM_DB_PATHS[i]);
            if (f.isFile() && f.canRead() && f.length() > 0) {
                dbs.add(f);
                sig.append(f.getAbsolutePath()).append(':').append(f.length()).append(':').append(f.lastModified()).append(';');
            }
        }
        String nextSig = sig.toString();
        if (nextSig.equals(streamDbCoverSig)) return;
        streamDbCoverSig = nextSig;
        streamDbCoverMap.clear();
        if (dbs.isEmpty()) return;
        java.util.Collections.sort(dbs, new java.util.Comparator<File>() {
            @Override public int compare(File a, File b) {
                long am = a.lastModified(), bm = b.lastModified();
                return am == bm ? 0 : (am < bm ? 1 : -1);
            }
        });
        for (int i = 0; i < dbs.size() && streamDbCoverMap.size() < STREAM_DB_COVER_MAX; i++) {
            SQLiteDatabase db = null;
            try {
                db = SQLiteDatabase.openDatabase(dbs.get(i).getAbsolutePath(), null,
                    SQLiteDatabase.OPEN_READONLY | SQLiteDatabase.NO_LOCALIZED_COLLATORS);
                java.util.Set<String> tables = new java.util.HashSet<String>();
                Cursor mc = null;
                try {
                    mc = db.rawQuery("SELECT name FROM sqlite_master WHERE type='table'", null);
                    while (mc != null && mc.moveToNext()) {
                        String n = mc.getString(0);
                        if (n != null) tables.add(n);
                    }
                } finally {
                    if (mc != null) try { mc.close(); } catch (Throwable ignored) { }
                }
                for (int t = 0; t < STREAM_DB_COVER_TABLES.length && streamDbCoverMap.size() < STREAM_DB_COVER_MAX; t++) {
                    String tbl = STREAM_DB_COVER_TABLES[t];
                    if (!tables.contains(tbl)) continue;
                    Cursor c = null;
                    try {
                        c = db.rawQuery("SELECT song_name, img_duration FROM " + tbl + " LIMIT 300", null);
                        while (c != null && c.moveToNext() && streamDbCoverMap.size() < STREAM_DB_COVER_MAX) {
                            String name = safeTrim(c.getString(0), 120);
                            String rawImg = safeTrim(c.getString(1), STREAM_URL_MAX_LEN);
                            if (name.isEmpty() || !isSafeStreamUrl(rawImg)) continue;
                            String k = StreamTitleThumbs.norm(name);
                            if (!k.isEmpty() && !streamDbCoverMap.containsKey(k)) {
                                streamDbCoverMap.put(k, rawImg);
                            }
                        }
                    } catch (Throwable ignored) {
                    } finally {
                        if (c != null) try { c.close(); } catch (Throwable ignored) { }
                    }
                }
            } catch (Throwable t) {
                log("streamcover db " + dbs.get(i).getName() + ": " + t);
            } finally {
                if (db != null) try { db.close(); } catch (Throwable ignored) { }
            }
        }
    }

    private static String readStreamingPlaylistJson(String source, int prefUser, String currentTitle) {
        java.util.List<File> dbs = new java.util.ArrayList<File>();
        for (int i = 0; i < STREAM_DB_PATHS.length; i++) {
            File f = new File(STREAM_DB_PATHS[i]);
            if (f.isFile() && f.canRead() && f.length() > 0) dbs.add(f);
        }
        if (dbs.isEmpty()) return null;
        java.util.Collections.sort(dbs, new java.util.Comparator<File>() {
            @Override public int compare(File a, File b) {
                long am = a.lastModified(), bm = b.lastModified();
                return am == bm ? 0 : (am < bm ? 1 : -1);
            }
        });
        boolean openedAny = false;
        for (int i = 0; i < dbs.size(); i++) {
            SQLiteDatabase db = null;
            try {
                db = SQLiteDatabase.openDatabase(dbs.get(i).getAbsolutePath(), null,
                    SQLiteDatabase.OPEN_READONLY | SQLiteDatabase.NO_LOCALIZED_COLLATORS);
                openedAny = true;
                String json = queryStreamingDb(db, source, prefUser, currentTitle);
                if (json != null && !json.isEmpty()) return json;
            } catch (Throwable t) {
                log("streamlist open " + dbs.get(i).getName() + ": " + t);
            } finally {
                if (db != null) {
                    try { db.close(); } catch (Throwable ignored) { }
                }
            }
        }
        return openedAny ? "" : null;
    }

    private static String queryStreamingDb(SQLiteDatabase db, String source, int prefUser, String currentTitle) {
        java.util.Set<String> tables = new java.util.HashSet<String>();
        Cursor mc = null;
        try {
            mc = db.rawQuery("SELECT name FROM sqlite_master WHERE type='table'", null);
            while (mc != null && mc.moveToNext()) {
                String n = mc.getString(0);
                if (n != null) tables.add(n);
            }
        } catch (Throwable ignored) {
        } finally {
            if (mc != null) try { mc.close(); } catch (Throwable ignored) { }
        }
        if (tables.isEmpty()) return "";

        final String serviceKey = "melon".equals(source) ? "Melon" : "genie_music";
        int[] userCurIdx = new int[] { -1, -1, -1 };   // index 1 -> userId 1, index 2 -> userId 2
        int infoMatchedUser = 0;
        if (tables.contains("UserStreamingInfo")) {
            Cursor uc = null;
            try {
                uc = db.rawQuery(
                    "SELECT userId, user_last_streaming_song_cur_index, user_last_streaming_song_name "
                        + "FROM UserStreamingInfo WHERE streaming_service=?",
                    new String[] { serviceKey });
                while (uc != null && uc.moveToNext()) {
                    int uid = uc.getInt(0);
                    int cidx = uc.getInt(1);
                    String lastName = uc.getString(2);
                    if (uid == 1 || uid == 2) {
                        userCurIdx[uid] = cidx;
                        if (!currentTitle.isEmpty() && lastName != null
                                && currentTitle.equalsIgnoreCase(lastName.trim())) {
                            infoMatchedUser = uid;
                        }
                    }
                }
            } catch (Throwable ignored) {
            } finally {
                if (uc != null) try { uc.close(); } catch (Throwable ignored) { }
            }
        }

        int firstUser = prefUser == 2 ? 2 : (infoMatchedUser == 2 && prefUser == 0 ? 2 : 1);
        int secondUser = firstUser == 1 ? 2 : 1;
        String[] candidates = "melon".equals(source)
            ? new String[] {
                firstUser == 1 ? "FirstUserMelonSong" : "SecondUserMelonSong",
                secondUser == 1 ? "FirstUserMelonSong" : "SecondUserMelonSong",
                firstUser == 1 ? "FirstUserRadioSearchMelonSong" : "SecondUserRadioSearchMelonSong",
                secondUser == 1 ? "FirstUserRadioSearchMelonSong" : "SecondUserRadioSearchMelonSong"
            }
            : new String[] {
                firstUser == 1 ? "FirstUserGenieSong" : "SecondUserGenieSong",
                secondUser == 1 ? "FirstUserGenieSong" : "SecondUserGenieSong",
                firstUser == 1 ? "FirstUserRadioSearchGenieSong" : "SecondUserRadioSearchGenieSong",
                secondUser == 1 ? "FirstUserRadioSearchGenieSong" : "SecondUserRadioSearchGenieSong"
            };

        int[] bestBudget = new int[] { PLAYLIST_MAX_BYTES - 4096 };
        JSONArray bestItems = null;
        String bestTable = "";
        int bestCur = -1;
        for (int i = 0; i < candidates.length; i++) {
            String tbl = candidates[i];
            if (!tables.contains(tbl)) continue;
            boolean radioTable = tbl.contains("RadioSearch");
            int tableUser = tbl.startsWith("SecondUser") ? 2 : 1;
            int[] tryBudget = new int[] { PLAYLIST_MAX_BYTES - 4096 };
            JSONArray items = readSongTable(db, tbl, radioTable, tryBudget);
            if (items == null || items.length() == 0) continue;
            int matchedPos = findTitleInItems(items, currentTitle);
            if (matchedPos >= 0) {
                bestItems = items;
                bestTable = tbl;
                bestCur = matchedPos;
                bestBudget = tryBudget;
                break;
            }
            if (bestItems == null) {
                bestItems = items;
                bestTable = tbl;
                bestCur = !radioTable ? userCurIdx[tableUser] : -1;
                bestBudget = tryBudget;
            }
        }
        if ((bestItems == null || bestItems.length() == 0) && tables.contains("DataCommonSong")) {
            int[] tryBudget = new int[] { PLAYLIST_MAX_BYTES - 4096 };
            JSONArray common = readCommonSongTable(db, "DataCommonSong", serviceKey, tryBudget);
            if (common != null && common.length() > 0) {
                bestItems = common;
                bestTable = "DataCommonSong";
                bestCur = findTitleInItems(common, currentTitle);
                bestBudget = tryBudget;
            }
        }
        if (bestItems == null || bestItems.length() == 0) return "";
        // 라디오 검색곡 테이블이 따로 있으면 남은 바이트 예산 안에서만 첨부(320KB 초과로 본 목록까지 유실되는 문제 차단).
        JSONArray radioItems = null;
        if (!bestTable.contains("RadioSearch") && bestBudget[0] > 4096) {
            String[] radioTables = "melon".equals(source)
                ? new String[] {
                    firstUser == 1 ? "FirstUserRadioSearchMelonSong" : "SecondUserRadioSearchMelonSong",
                    secondUser == 1 ? "FirstUserRadioSearchMelonSong" : "SecondUserRadioSearchMelonSong"
                }
                : new String[] {
                    firstUser == 1 ? "FirstUserRadioSearchGenieSong" : "SecondUserRadioSearchGenieSong",
                    secondUser == 1 ? "FirstUserRadioSearchGenieSong" : "SecondUserRadioSearchGenieSong"
                };
            for (int r = 0; r < radioTables.length; r++) {
                if (tables.contains(radioTables[r])) {
                    int[] radioBudget = new int[] { bestBudget[0] };
                    JSONArray tmp = readSongTable(db, radioTables[r], true, radioBudget);
                    if (tmp != null && tmp.length() > 0) { radioItems = tmp; break; }
                }
            }
        }
        try {
            int totalRows = queryTableCount(db, bestTable,
                "DataCommonSong".equals(bestTable) ? serviceKey : null);
            if (totalRows < bestItems.length()) totalRows = bestItems.length();
            JSONObject root = new JSONObject();
            root.put("ok", true);
            root.put("source", source);
            root.put("layer", "helper-db");
            root.put("cur", bestCur);
            root.put("total", totalRows);
            root.put("items", bestItems);
            if (radioItems != null && radioItems.length() > 0) root.put("radioItems", radioItems);
            String json = root.toString();
            if (radioItems != null && json.getBytes("UTF-8").length > PLAYLIST_MAX_BYTES) {
                root.remove("radioItems");
                json = root.toString();
            }
            return json;
        } catch (Exception e) {
            log("streamlist json " + bestTable + ": " + e);
            return "";
        }
    }

    private static int queryTableCount(SQLiteDatabase db, String table, String serviceKey) {
        Cursor c = null;
        try {
            c = serviceKey == null
                ? db.rawQuery("SELECT COUNT(*) FROM " + table, null)
                : db.rawQuery("SELECT COUNT(*) FROM " + table + " WHERE streaming_service=?", new String[] { serviceKey });
            if (c != null && c.moveToFirst()) return c.getInt(0);
        } catch (Throwable ignored) {
        } finally {
            if (c != null) try { c.close(); } catch (Throwable ignored) { }
        }
        return 0;
    }

    private static JSONArray readSongTable(SQLiteDatabase db, String table, boolean radioTable, int[] remainingBudget) {
        String sql = radioTable
            ? ("SELECT * FROM " + table + " ORDER BY search_time DESC, id DESC LIMIT " + STREAM_LIST_MAX_ITEMS)
            : ("SELECT * FROM " + table + " ORDER BY song_index ASC, id ASC LIMIT " + STREAM_LIST_MAX_ITEMS);
        Cursor c = null;
        try {
            c = db.rawQuery(sql, null);
            return cursorToSongArray(c, radioTable, remainingBudget);
        } catch (Throwable ignored) {
            if (c != null) { try { c.close(); } catch (Throwable ignored2) { } c = null; }
            try {
                c = db.rawQuery("SELECT * FROM " + table + " ORDER BY id ASC LIMIT " + STREAM_LIST_MAX_ITEMS, null);
                return cursorToSongArray(c, true, remainingBudget);
            } catch (Throwable ignored3) {
                return null;
            }
        } finally {
            if (c != null) try { c.close(); } catch (Throwable ignored) { }
        }
    }

    private static JSONArray readCommonSongTable(SQLiteDatabase db, String table, String serviceKey, int[] remainingBudget) {
        Cursor c = null;
        try {
            c = db.rawQuery(
                "SELECT * FROM " + table
                    + " WHERE streaming_service=? ORDER BY song_index ASC, id ASC LIMIT " + STREAM_LIST_MAX_ITEMS,
                new String[] { serviceKey });
            return cursorToSongArray(c, false, remainingBudget);
        } catch (Throwable ignored) {
            return null;
        } finally {
            if (c != null) try { c.close(); } catch (Throwable ignored) { }
        }
    }

    private static JSONArray cursorToSongArray(Cursor c, boolean radioTable, int[] remainingBudget) throws Exception {
        JSONArray arr = new JSONArray();
        if (c == null) return arr;
        int iName = c.getColumnIndex("song_name");
        int iArtist = c.getColumnIndex("artist_name");
        int iAlbum = c.getColumnIndex("album_name");
        int iAlbumId = c.getColumnIndex("album_id");
        int iSongId = c.getColumnIndex("song_id");
        int iImg = c.getColumnIndex("img_duration");
        int iFav = c.getColumnIndex("favorite");
        int iDur = radioTable ? -1 : c.getColumnIndex("duration");
        int iSongIdx = radioTable ? -1 : c.getColumnIndex("song_index");
        int seq = 0;
        int dbPos = 0;
        while (c.moveToNext()) {
            int rowPos = dbPos++;
            String title = iName >= 0 ? safeTrim(c.getString(iName), 120) : "";
            if (title.isEmpty()) continue;
            String artist = iArtist >= 0 ? safeTrim(c.getString(iArtist), 100) : "";
            String album = iAlbum >= 0 ? safeTrim(c.getString(iAlbum), 100) : "";
            String albumId = iAlbumId >= 0 ? safeTrim(c.getString(iAlbumId), 48) : "";
            String songId = iSongId >= 0 ? safeTrim(c.getString(iSongId), 48) : "";
            String rawImg = iImg >= 0 ? safeTrim(c.getString(iImg), STREAM_URL_MAX_LEN) : "";
            String imgUrl = isSafeStreamUrl(rawImg) ? rawImg : "";
            int fav = (iFav >= 0 && !c.isNull(iFav)) ? c.getInt(iFav) : 0;
            long dur = (iDur >= 0 && !c.isNull(iDur)) ? c.getLong(iDur) : 0L;
            if (dur > 0 && dur < 3600) dur *= 1000L;   // 초 단위 저장 대응
            int sidx = (iSongIdx >= 0 && !c.isNull(iSongIdx)) ? c.getInt(iSongIdx) : seq;
            int rowEst = 140 + (title.length() + artist.length() + album.length()) * 3
                + albumId.length() + songId.length() + imgUrl.length() + (imgUrl.length() / 4);
            if (remainingBudget[0] - rowEst < 0) break;
            remainingBudget[0] -= rowEst;
            JSONObject obj = new JSONObject();
            obj.put("t", title);
            obj.put("a", artist);
            if (!album.isEmpty()) obj.put("al", album);
            if (!albumId.isEmpty()) obj.put("aid", albumId);
            if (!songId.isEmpty()) obj.put("sid", songId);
            if (!imgUrl.isEmpty()) obj.put("img", imgUrl);
            if (fav > 0) obj.put("fav", 1);
            if (dur > 0) obj.put("d", dur);
            obj.put("i", sidx);
            obj.put("q", rowPos);
            arr.put(obj);
            seq++;
        }
        return arr;
    }

    private static int findTitleInItems(JSONArray items, String currentTitle) {
        if (items == null || currentTitle == null || currentTitle.isEmpty()) return -1;
        String needle = currentTitle.trim();
        for (int i = 0; i < items.length(); i++) {
            JSONObject o = items.optJSONObject(i);
            if (o == null) continue;
            String t = o.optString("t", "").trim();
            if (t.equalsIgnoreCase(needle)) return i;
        }
        return -1;
    }

    private static String safeTrim(String s, int maxLen) {
        if (s == null) return "";
        String t = s.trim();
        return t.length() > maxLen ? t.substring(0, maxLen) : t;
    }

    private static String scanUsbPlaylistJson() {
        java.util.List<String> dirs = usbDirs();
        if (dirs.isEmpty()) return "";
        java.util.List<String> storageDirs = new java.util.ArrayList<String>();
        java.util.List<String> rawDirs = new java.util.ArrayList<String>();
        for (int i = 0; i < dirs.size(); i++) {
            String d = dirs.get(i);
            if (d.startsWith("/storage/")) storageDirs.add(d);
            else rawDirs.add(d);
        }
        java.util.List<String[]> found = new java.util.ArrayList<String[]>();
        int[] budget = new int[] { USB_SCAN_MAX_ENTRIES };
        scanUsbRoots(storageDirs, found, budget);
        if (found.isEmpty()) {
            budget[0] = USB_SCAN_MAX_ENTRIES;
            scanUsbRoots(rawDirs, found, budget);
        }
        if (found.isEmpty()) return "";
        java.util.Collections.sort(found, new java.util.Comparator<String[]>() {
            @Override public int compare(String[] a, String[] b) {
                return a[0].compareToIgnoreCase(b[0]);
            }
        });
        try {
            JSONArray items = new JSONArray();
            int approxBytes = 64;
            int limit = Math.min(found.size(), USB_LIST_MAX_ITEMS);
            for (int i = 0; i < limit; i++) {
                String[] row = found.get(i);   // [relPath, titleNoExt, folder]
                approxBytes += 48 + (row[1].length() + row[2].length()) * 3;
                if (approxBytes > PLAYLIST_MAX_BYTES - 2048) break;
                JSONObject o = new JSONObject();
                o.put("t", row[1]);
                o.put("f", row[1]);
                o.put("a", row[2]);
                o.put("i", i);
                items.put(o);
            }
            JSONObject root = new JSONObject();
            root.put("ok", true);
            root.put("source", "usb");
            root.put("layer", "helper-fs");
            root.put("cur", -1);
            root.put("items", items);
            return root.toString();
        } catch (Exception e) {
            log("usblist json: " + e);
            return "";
        }
    }

    private static void scanUsbRoots(java.util.List<String> roots, java.util.List<String[]> out, int[] budget) {
        for (int i = 0; i < roots.size(); i++) {
            File root = new File(roots.get(i));
            if (!root.isDirectory()) continue;
            scanUsbDir(root, "", "", 0, out, budget);
            if (out.size() >= USB_LIST_MAX_ITEMS || budget[0] <= 0) break;
        }
    }

    private static void scanUsbDir(File dir, String relPrefix, String folderName, int depth,
            java.util.List<String[]> out, int[] budget) {
        if (depth > USB_SCAN_MAX_DEPTH || out.size() >= USB_LIST_MAX_ITEMS || budget[0] <= 0) return;
        File[] list = dir.listFiles();
        if (list == null || list.length == 0) return;
        java.util.Arrays.sort(list, new java.util.Comparator<File>() {
            @Override public int compare(File a, File b) {
                boolean ad = a.isDirectory(), bd = b.isDirectory();
                if (ad != bd) return ad ? 1 : -1;
                return a.getName().compareToIgnoreCase(b.getName());
            }
        });
        for (int i = 0; i < list.length; i++) {
            if (out.size() >= USB_LIST_MAX_ITEMS || budget[0] <= 0) return;
            budget[0]--;
            File f = list[i];
            if (f == null) continue;
            String name = f.getName();
            if (name == null || name.isEmpty() || name.startsWith(".")) continue;
            if (f.isDirectory()) {
                if ("System Volume Information".equalsIgnoreCase(name)
                        || "$RECYCLE.BIN".equalsIgnoreCase(name)
                        || "LOST.DIR".equals(name)
                        || "Android".equals(name)) {
                    continue;
                }
                String nextPrefix = relPrefix.isEmpty() ? name : (relPrefix + "/" + name);
                scanUsbDir(f, nextPrefix, name, depth + 1, out, budget);
            } else if (f.isFile() && isAudioFileName(name)) {
                int dot = name.lastIndexOf('.');
                String base = dot > 0 ? name.substring(0, dot).trim() : name.trim();
                if (base.isEmpty()) continue;
                String rel = relPrefix.isEmpty() ? name : (relPrefix + "/" + name);
                out.add(new String[] { rel, safeTrim(base, 120), safeTrim(folderName, 80) });
            }
        }
    }

    private static boolean isAudioFileName(String name) {
        int dot = name.lastIndexOf('.');
        if (dot < 0 || dot >= name.length() - 1) return false;
        String ext = name.substring(dot + 1).toLowerCase(Locale.US);
        return "mp3".equals(ext) || "flac".equals(ext) || "wav".equals(ext) || "m4a".equals(ext)
            || "aac".equals(ext) || "ogg".equals(ext) || "wma".equals(ext) || "opus".equals(ext)
            || "mp2".equals(ext) || "aif".equals(ext) || "aiff".equals(ext);
    }

    /**
     * 상주 `logcat -b main -v time -s MusicStreaming:D` 워처를 필요 시 시작한다(120초 미조회 시 자동 종료).
     * 동기 `logcat -d`로 단일 accept 루프가 막혀 navistate·pickscan 타임아웃이 나던 회귀(test106)를 원천 차단한다.
     */
    private static void ensureStreamWatcher() {
        synchronized (streamLock) {
            streamLastQueryAt = SystemClock.elapsedRealtime();
            if (streamWatcherRunning) return;
            streamWatcherRunning = true;
            final int myGen = ++streamWatcherGen;
            startStreamWatcherLocked(myGen);
        }
    }

    private static void startStreamWatcherLocked(final int myGen) {
        Thread reader = new Thread(new Runnable() {
            @Override public void run() {
                while (true) {
                    synchronized (streamLock) {
                        if (!streamWatcherRunning || streamWatcherGen != myGen) break;
                    }
                    Process p = null;
                    BufferedReader r = null;
                    try {
                        p = new ProcessBuilder("logcat", "-b", "main", "-v", "time", "-s", "MusicStreaming:D")
                            .redirectErrorStream(true).start();
                        synchronized (streamLock) {
                            if (!streamWatcherRunning || streamWatcherGen != myGen) {
                                p.destroy();
                                break;
                            }
                            streamProcess = p;
                        }
                        r = new BufferedReader(new java.io.InputStreamReader(p.getInputStream(), "UTF-8"));
                        String row;
                        while ((row = r.readLine()) != null) {
                            feedStreamLogLine(row);
                            synchronized (streamLock) {
                                if (!streamWatcherRunning || streamWatcherGen != myGen) break;
                            }
                        }
                    } catch (Exception ignored) {
                    } finally {
                        if (r != null) {
                            try { r.close(); } catch (IOException ignored) { }
                        }
                        if (p != null) {
                            p.destroy();
                            try { p.waitFor(); } catch (InterruptedException ignored) { }
                            closeProcess(p);
                            synchronized (streamLock) {
                                if (streamProcess == p) streamProcess = null;
                            }
                        }
                    }
                    boolean shouldRestart = false;
                    synchronized (streamLock) {
                        if (!streamWatcherRunning || streamWatcherGen != myGen) break;
                        if (SystemClock.elapsedRealtime() - streamLastQueryAt >= STREAM_WATCH_IDLE_STOP_MS) {
                            stopStreamWatcherLocked();
                            break;
                        }
                        shouldRestart = true;
                    }
                    if (shouldRestart) {
                        try { Thread.sleep(1000); } catch (InterruptedException ignored) { }
                    }
                }
            }
        }, "k8home-stream-watch");
        reader.setDaemon(true);
        reader.start();

        Thread reaper = new Thread(new Runnable() {
            @Override public void run() {
                while (true) {
                    long sleepMs;
                    synchronized (streamLock) {
                        if (!streamWatcherRunning || streamWatcherGen != myGen) return;
                        long idle = SystemClock.elapsedRealtime() - streamLastQueryAt;
                        if (idle >= STREAM_WATCH_IDLE_STOP_MS) {
                            stopStreamWatcherLocked();
                            return;
                        }
                        long rem = STREAM_WATCH_IDLE_STOP_MS - idle;
                        sleepMs = rem < 1000 ? 1000 : (rem > 15000 ? 15000 : rem);
                    }
                    try { Thread.sleep(sleepMs); } catch (InterruptedException ignored) { }
                }
            }
        }, "k8home-stream-idle");
        reaper.setDaemon(true);
        reaper.start();
    }

    private static void stopStreamWatcherLocked() {
        streamWatcherRunning = false;
        streamWatcherGen++;
        Process p = streamProcess;
        streamProcess = null;
        if (p != null) p.destroy();
    }

    static void feedStreamLogLine(String row) {
        if (row == null) return;
        long parsedTs = parseLogcatTime(row);
        long nowEl = SystemClock.elapsedRealtime();
        synchronized (streamLock) {
            lastStreamLineAt = nowEl;
            if (parsedTs > 0) lastStreamLineWall = parsedTs;
            String trimRow = row.length() > 140 ? row.substring(0, 140) : row;
            recentStreamLines[recentStreamPos++ % recentStreamLines.length] = trimRow;
            streamLock.notifyAll();
        }
        int idx = row.indexOf(STREAM_THUMB_MARKER);
        if (idx >= 0) {
            String cand = row.substring(idx + STREAM_THUMB_MARKER.length()).trim();
            int sp = cand.indexOf(' ');
            if (sp > 0) cand = cand.substring(0, sp);
            if (!isSafeStreamUrl(cand)) return;
            long wall = parsedTs > 0 ? parsedTs : System.currentTimeMillis();
            synchronized (streamLock) {
                lastObservedStreamUrl = cand;
                lastObservedStreamUrlWall = wall;
                titleThumbs.onThumb(cand, wall);
            }
            return;
        }
        int songIdx = row.indexOf(STREAM_SONG_MARKER);
        if (songIdx >= 0 && row.indexOf("sendSongInfoCluster") >= 0) {
            String name = row.substring(songIdx + STREAM_SONG_MARKER.length());
            int end = name.indexOf(" / isUserInput");
            if (end >= 0) name = name.substring(0, end);
            long wall = parsedTs > 0 ? parsedTs : System.currentTimeMillis();
            synchronized (streamLock) {
                titleThumbs.onSong(name.trim(), wall);
            }
            return;
        }
        int mInfo = row.indexOf(STREAM_MOVE_INFO_MARKER);
        if (mInfo >= 0) {
            if (parsedTs > 0 && System.currentTimeMillis() - parsedTs > 10000L) return;
            int cur = parseIntAfter(row, "currentIndex:");
            int sz = parseIntAfter(row, "listSize:");
            synchronized (streamLock) {
                if (parsedTs > 0 && streamJumpMinWallMs > 0 && parsedTs < streamJumpMinWallMs) return;
                if (cur >= 0) lastTuneCurIdx = cur;
                if (sz > 0) lastTuneListSize = sz;
            }
            return;
        }
        int mNew = row.indexOf(STREAM_MOVE_NEW_MARKER);
        if (mNew >= 0) {
            if (parsedTs > 0 && System.currentTimeMillis() - parsedTs > 10000L) return;
            int next = parseIntAfter(row, STREAM_MOVE_NEW_MARKER);
            if (next >= 0) {
                synchronized (streamLock) {
                    if (parsedTs > 0 && streamJumpMinWallMs > 0 && parsedTs < streamJumpMinWallMs) return;
                    lastTuneChangeIdx = next;
                    lastTuneSeq++;
                    lastTuneAt = SystemClock.elapsedRealtime();
                    streamLock.notifyAll();
                }
            }
        }
    }

    static int parseIntAfter(String s, String marker) {
        if (s == null || marker == null) return Integer.MIN_VALUE;
        int pos = s.indexOf(marker);
        if (pos < 0) return Integer.MIN_VALUE;
        int i = pos + marker.length();
        int n = s.length();
        while (i < n && s.charAt(i) == ' ') i++;
        if (i >= n) return Integer.MIN_VALUE;
        boolean neg = false;
        if (s.charAt(i) == '-') {
            neg = true;
            i++;
        }
        if (i >= n || s.charAt(i) < '0' || s.charAt(i) > '9') return Integer.MIN_VALUE;
        int val = 0;
        while (i < n) {
            char c = s.charAt(i);
            if (c < '0' || c > '9') break;
            if (val > 1000000) return Integer.MIN_VALUE;
            val = val * 10 + (c - '0');
            i++;
        }
        return neg ? -val : val;
    }

    static int shortestTuneDist(int from, int to, int size) {
        if (size <= 1 || from < 0 || to < 0) return 0;
        int f = ((from % size) + size) % size;
        int t = ((to % size) + size) % size;
        int fwd = (t - f + size) % size;
        int bwd = (f - t + size) % size;
        return Math.min(fwd, bwd);
    }

    static int shortestTuneDir(int from, int to, int size) {
        if (size <= 1 || from < 0 || to < 0) return KEYCODE_TUNE_UP;
        int f = ((from % size) + size) % size;
        int t = ((to % size) + size) % size;
        int fwd = (t - f + size) % size;
        int bwd = (f - t + size) % size;
        return fwd <= bwd ? KEYCODE_TUNE_UP : KEYCODE_TUNE_DOWN;
    }

    /**
     * 멜론·지니 곡 고속 점프: TUNE_UP(223)/TUNE_DOWN(224)로 오디오 버퍼링 없이 PlayListManager.mChangeIndex를
     * 최단 원형 경로로 이동시키며 MusicStreaming:D moveIndex 로그로 실측 확인 뒤 TUNE_ENTER(243) 1회로 확정 재생.
     * 요청: "streamjump cancel" | "streamjump <melon|genie> <targetIdx> [curIdx] [listSize]"
     * 응답: "ok <idx>\n" | "unsupported\n" | "cancelled\n" | "range\n" | "stalled\n" | "timeout\n" | "bad\n"
     */
    private static long streamJumpMinWallMs;

    private static boolean startStreamJump(final LocalSocket client, final OutputStream out, String command)
            throws IOException {
        String[] parts = command.trim().split("\\s+");
        if (parts.length == 2 && "cancel".equals(parts[1])) {
            synchronized (streamLock) {
                streamJumpGen++;
                streamLock.notifyAll();
            }
            out.write("ok\n".getBytes("US-ASCII"));
            out.flush();
            return false;
        }
        if (parts.length < 3 || parts.length > 5) {
            out.write("bad\n".getBytes("US-ASCII"));
            out.flush();
            return false;
        }
        final String source = parts[1];
        if (!"melon".equals(source) && !"genie".equals(source)) {
            out.write("bad\n".getBytes("US-ASCII"));
            out.flush();
            return false;
        }
        final int targetIdx;
        final int curHint;
        final int sizeHint;
        try {
            targetIdx = Integer.parseInt(parts[2]);
            curHint = parts.length >= 4 ? Integer.parseInt(parts[3]) : -1;
            sizeHint = parts.length >= 5 ? Integer.parseInt(parts[4]) : 0;
        } catch (NumberFormatException e) {
            out.write("bad\n".getBytes("US-ASCII"));
            out.flush();
            return false;
        }
        if (targetIdx < 0 || targetIdx >= 2000) {
            out.write("bad\n".getBytes("US-ASCII"));
            out.flush();
            return false;
        }
        final int myGen;
        final boolean watcherWasRunning;
        synchronized (streamLock) {
            myGen = ++streamJumpGen;
            watcherWasRunning = streamWatcherRunning;
            lastTuneListSize = -1;
            lastTuneChangeIdx = -1;
            streamJumpMinWallMs = System.currentTimeMillis() - 300L;
            streamLock.notifyAll();
        }
        ensureStreamWatcher();
        new Thread(new Runnable() {
            @Override public void run() {
                String reply = "fail";
                try {
                    reply = runStreamJump(myGen, source, targetIdx, curHint, sizeHint, watcherWasRunning);
                } catch (Exception e) {
                    log("streamjump " + source + " err: " + e);
                    reply = "fail";
                } finally {
                    try {
                        out.write((reply + "\n").getBytes("US-ASCII"));
                        out.flush();
                    } catch (IOException ignored) { }
                    closeClient(client);
                }
            }
        }, "k8home-streamjump").start();
        return true;
    }

    private static boolean waitForTuneAdvance(int myGen, int afterSeq, long timeoutMs) {
        long deadline = SystemClock.elapsedRealtime() + timeoutMs;
        synchronized (streamLock) {
            while (streamJumpGen == myGen && lastTuneSeq <= afterSeq) {
                long rem = deadline - SystemClock.elapsedRealtime();
                if (rem <= 0) return false;
                try { streamLock.wait(rem); } catch (InterruptedException ignored) { return false; }
            }
            return streamJumpGen == myGen && lastTuneSeq > afterSeq;
        }
    }

    private static boolean waitForTuneSettle(int myGen, int afterSeq, long quietMs, long maxWaitMs) {
        long deadline = SystemClock.elapsedRealtime() + maxWaitMs;
        synchronized (streamLock) {
            while (streamJumpGen == myGen && lastTuneSeq <= afterSeq) {
                long rem = deadline - SystemClock.elapsedRealtime();
                if (rem <= 0) return false;
                try { streamLock.wait(rem); } catch (InterruptedException ignored) { return false; }
            }
            if (streamJumpGen != myGen) return false;
            while (streamJumpGen == myGen) {
                long now = SystemClock.elapsedRealtime();
                long quietRem = quietMs - (now - lastTuneAt);
                long maxRem = deadline - now;
                if (quietRem <= 0 || maxRem <= 0) break;
                try { streamLock.wait(Math.min(quietRem, maxRem)); } catch (InterruptedException ignored) { break; }
            }
            return streamJumpGen == myGen;
        }
    }

    /** 추가 로그가 없을 때도 최소 quietMs 동안 안정화하고, 도중 로그가 오면 마지막 로그 뒤 quietMs 를 더 기다린다. */
    private static boolean waitForTuneQuiet(int myGen, long quietMs, long maxWaitMs) {
        long start = SystemClock.elapsedRealtime();
        long minUntil = start + quietMs;
        long deadline = start + maxWaitMs;
        synchronized (streamLock) {
            while (streamJumpGen == myGen) {
                long now = SystemClock.elapsedRealtime();
                long quietTarget = Math.max(minUntil, lastTuneAt + quietMs);
                long rem = Math.min(quietTarget, deadline) - now;
                if (rem <= 0) break;
                try { streamLock.wait(rem); } catch (InterruptedException ignored) { break; }
            }
            return streamJumpGen == myGen;
        }
    }

    /** 신규 MusicStreaming logcat 워처가 과거 링버퍼 폭주를 마치고 실시간 끝단에 도달할 때까지 짧게 대기한다. */
    private static boolean waitForStreamWatcherDrain(int myGen, long minWaitMs, long maxWaitMs) {
        long start = SystemClock.elapsedRealtime();
        long minUntil = start + minWaitMs;
        long deadline = start + maxWaitMs;
        synchronized (streamLock) {
            while (streamJumpGen == myGen) {
                long now = SystemClock.elapsedRealtime();
                if (now >= deadline) break;
                if (now >= minUntil) {
                    long idle = lastStreamLineAt > 0 ? (now - lastStreamLineAt) : (now - start);
                    boolean nearLive = lastStreamLineWall > 0
                        && Math.abs(System.currentTimeMillis() - lastStreamLineWall) <= 2500L;
                    if (idle >= 140L || (nearLive && idle >= 60L)) break;
                }
                long wait = Math.min(80L, deadline - now);
                if (wait <= 0) break;
                try { streamLock.wait(wait); } catch (InterruptedException ignored) { break; }
            }
            return streamJumpGen == myGen;
        }
    }

    private static String recentStreamSummary() {
        synchronized (streamLock) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < recentStreamLines.length; i++) {
                String s = recentStreamLines[(recentStreamPos + i) % recentStreamLines.length];
                if (s != null && !s.isEmpty()) {
                    if (sb.length() > 0) sb.append(" | ");
                    sb.append(s);
                }
            }
            return sb.toString();
        }
    }

    private static String runStreamJump(int myGen, String source, int targetIdx, int curHint,
            int sizeHint, boolean watcherWasRunning) throws Exception {
        long jumpStart = SystemClock.elapsedRealtime();
        if (!watcherWasRunning) {
            if (!waitForStreamWatcherDrain(myGen, 250L, 1200L)) return "cancelled";
        }
        int initSize = sizeHint > 1 ? sizeHint : Math.max(targetIdx + 1, 2);
        int initCur = (curHint >= 0 && curHint < initSize) ? curHint : 0;
        int probeDir = shortestTuneDir(initCur, targetIdx, initSize);
        int seq0;
        synchronized (streamLock) {
            if (streamJumpGen != myGen) return "cancelled";
            streamLastQueryAt = SystemClock.elapsedRealtime();
            streamJumpMinWallMs = System.currentTimeMillis() - 1000L;
            seq0 = lastTuneSeq;
        }
        sendKey(probeDir, false);
        boolean probed = waitForTuneAdvance(myGen, seq0, 1200L);
        if (!probed) {
            synchronized (streamLock) {
                if (streamJumpGen != myGen) return "cancelled";
                seq0 = lastTuneSeq;
            }
            Thread.sleep(150);
            synchronized (streamLock) {
                if (streamJumpGen != myGen) return "cancelled";
            }
            sendKey(probeDir, false);
            probed = waitForTuneAdvance(myGen, seq0, 1200L);
        }
        if (!probed) {
            synchronized (streamLock) {
                if (streamJumpGen != myGen) return "cancelled";
            }
            log("streamjump " + source + " unsupported (no moveIndex after 2 probes; recent=" + recentStreamSummary() + ")");
            return "unsupported";
        }
        int liveIdx;
        int liveSize;
        int startSeq;
        synchronized (streamLock) {
            liveIdx = lastTuneChangeIdx;
            liveSize = lastTuneListSize > 0 ? lastTuneListSize : initSize;
            startSeq = lastTuneSeq;
        }
        log("streamjump " + source + " probe idx=" + liveIdx + "/" + liveSize + " target=" + targetIdx);
        if (liveIdx < 0 || liveSize <= 0 || targetIdx >= liveSize) {
            return "range";
        }

        // test165: 완전 직렬 ACK 폐루프(maxInFlight = 1).
        // 2키 겹침(inFlight=2)은 ModeKeyDispatcher DOWN/UP 교차로 순정 MusicStreaming.onKeyForService의
        // "upKey is invalid" 키 드롭을 유발할 수 있고, 키별 keys.log 디스크 쓰기도 지연을 키웠다.
        // 1키 송신 → moveIndex ACK 수신 즉시 다음 키(20ms 최소 호흡, 스톨 재시도 후 70ms 완화)로
        // 겹침·오버슈트·진동을 원천 차단하고 12~100곡 이상도 안정적으로 도달한다.
        long deadline = SystemClock.elapsedRealtime() + 25000L;
        int totalSent = 1;
        int stalled = 0;
        long paceMs = 20L;
        while (SystemClock.elapsedRealtime() < deadline && totalSent < 500) {
            int curSeq;
            synchronized (streamLock) {
                if (streamJumpGen != myGen) return "cancelled";
                streamLastQueryAt = SystemClock.elapsedRealtime();
                liveIdx = lastTuneChangeIdx;
                if (lastTuneListSize > 0) liveSize = lastTuneListSize;
                curSeq = lastTuneSeq;
            }
            if (targetIdx >= liveSize) return "range";
            int dist = shortestTuneDist(liveIdx, targetIdx, liveSize);
            if (dist == 0) {
                if (!waitForTuneQuiet(myGen, 120L, 400L)) return "cancelled";
                synchronized (streamLock) {
                    if (streamJumpGen != myGen) return "cancelled";
                    liveIdx = lastTuneChangeIdx;
                    if (lastTuneListSize > 0) liveSize = lastTuneListSize;
                }
                if (liveIdx == targetIdx) break;
                continue;
            }
            int stepDir = shortestTuneDir(liveIdx, targetIdx, liveSize);
            if (paceMs > 0) {
                Thread.sleep(paceMs);
                synchronized (streamLock) {
                    if (streamJumpGen != myGen) return "cancelled";
                    liveIdx = lastTuneChangeIdx;
                    if (lastTuneListSize > 0) liveSize = lastTuneListSize;
                    curSeq = lastTuneSeq;
                }
                if (shortestTuneDist(liveIdx, targetIdx, liveSize) == 0) continue;
                stepDir = shortestTuneDir(liveIdx, targetIdx, liveSize);
            }
            sendKey(stepDir, false);
            totalSent++;
            if (!waitForTuneAdvance(myGen, curSeq, 800L)) {
                synchronized (streamLock) {
                    if (streamJumpGen != myGen) return "cancelled";
                }
                paceMs = 70L;
                if (++stalled >= 4) {
                    int acked;
                    synchronized (streamLock) { acked = lastTuneSeq - startSeq; liveIdx = lastTuneChangeIdx; }
                    log("streamjump " + source + " stalled live=" + liveIdx + "/" + liveSize
                        + " target=" + targetIdx + " ticks=" + totalSent + " acked=" + acked
                        + " ms=" + (SystemClock.elapsedRealtime() - jumpStart));
                    return "stalled";
                }
            } else {
                stalled = 0;
            }
        }

        int acked;
        synchronized (streamLock) {
            if (streamJumpGen != myGen) return "cancelled";
            liveIdx = lastTuneChangeIdx;
            acked = lastTuneSeq - startSeq;
        }
        if (liveIdx != targetIdx) {
            log("streamjump " + source + " miss live=" + liveIdx + "/" + liveSize + " target=" + targetIdx
                + " ticks=" + totalSent + " acked=" + acked + " ms=" + (SystemClock.elapsedRealtime() - jumpStart));
            return "timeout";
        }
        sendKey(KEYCODE_TUNE_ENTER, false);
        log("streamjump " + source + " ok target=" + targetIdx + "/" + liveSize
            + " ticks=" + totalSent + " acked=" + acked + " ms=" + (SystemClock.elapsedRealtime() - jumpStart));
        return "ok " + targetIdx;
    }

    private static boolean isSafeStreamUrl(String url) {
        if (url == null || url.length() < 12 || url.length() > STREAM_URL_MAX_LEN) return false;
        if (!url.startsWith("https://") && !url.startsWith("http://")) return false;
        return isSafeTokenName(url);
    }

    private static String sha256Hex(String value) {
        try {
            byte[] hash = java.security.MessageDigest.getInstance("SHA-256").digest(value.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder(hash.length * 2);
            for (int i = 0; i < hash.length; i++) {
                int v = hash[i] & 0xFF;
                if (v < 16) sb.append('0');
                sb.append(Integer.toHexString(v));
            }
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }

    private static boolean isSafeTokenName(String name) {
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c <= ' ' || c >= 127) return false;
        }
        return true;
    }

    private static boolean isImageFile(File file) {
        java.io.FileInputStream in = null;
        try {
            in = new java.io.FileInputStream(file);
            byte[] head = new byte[12];
            int off = 0;
            while (off < head.length) {
                int n = in.read(head, off, head.length - off);
                if (n < 0) break;
                off += n;
            }
            return hasImageMagic(head, off);
        } catch (IOException e) {
            return false;
        } finally {
            if (in != null) {
                try { in.close(); } catch (IOException ignored) { }
            }
        }
    }

    static boolean hasImageMagic(byte[] b, int n) {
        if (b == null || n < 4) return false;
        int b0 = b[0] & 0xFF, b1 = b[1] & 0xFF, b2 = b[2] & 0xFF, b3 = b[3] & 0xFF;
        if (b0 == 0xFF && b1 == 0xD8) return true;
        if (b0 == 0x89 && b1 == 0x50 && b2 == 0x4E && b3 == 0x47) return true;
        if (b0 == 0x52 && b1 == 0x49 && b2 == 0x46 && b3 == 0x46) return true;
        if (b0 == 0x47 && b1 == 0x49 && b2 == 0x46 && b3 == 0x38) return true;
        return false;
    }

    private static byte[] readFileBounded(File file, long expectedLen, long expectedMtime) {
        if (expectedLen < STREAM_COVER_MIN_BYTES || expectedLen > STREAM_COVER_MAX_BYTES) return null;
        int len = (int) expectedLen;
        byte[] data = new byte[len];
        java.io.FileInputStream in = null;
        try {
            in = new java.io.FileInputStream(file);
            int off = 0;
            while (off < len) {
                int n = in.read(data, off, len - off);
                if (n < 0) return null;
                off += n;
            }
            if (in.read() != -1) return null;
        } catch (IOException e) {
            return null;
        } finally {
            if (in != null) {
                try { in.close(); } catch (IOException ignored) { }
            }
        }
        if (file.length() != expectedLen || file.lastModified() != expectedMtime) return null;
        return data;
    }

    /** Only the three media keys and fixed helper commands are accepted; anything else returns -1. */
    static int parseKey(String line) {
        if (line == null) return -1;
        String s = line.trim();
        if ("166".equals(s)) return 166;
        if ("91".equals(s)) return 91;
        if ("167".equals(s)) return 167;
        if ("guide".equals(s)) return GUIDE;
        if ("guide split".equals(s)) return GUIDE_SPLIT;
        if ("back".equals(s)) return BACK;
        if ("aa".equals(s)) return AA;
        if ("carplay".equals(s)) return CARPLAY;
        if ("weather".equals(s)) return WEATHER;
        if ("log".equals(s)) return SAVE_LOG;
        if ("navmenu".equals(s)) return NAVI_MENU;
        if ("navmenu split".equals(s)) return NAVI_MENU_SPLIT;
        if ("navistate".equals(s)) return NAVI_STATE;
        if ("navistate split".equals(s)) return NAVI_STATE_SPLIT;
        if ("pickscan".equals(s)) return PICK_SCAN;
        if ("pickscan split".equals(s)) return PICK_SCAN_SPLIT;
        if (s.length() == 5 && s.startsWith("pick") && s.charAt(4) >= '1' && s.charAt(4) <= '7') {
            return PICK_TAP + (s.charAt(4) - '0');
        }
        return -1;
    }

    /** 상주 ExSL 워처 상태 기반 순정 내비 상태 조회(<1ms). */
    static String queryNaviState(boolean split) {
        if (!NAVI_PACKAGE.equals(foregroundPackage())) return "not-navi";
        ensureExslWatcher();
        return readNaviState(split);
    }

    // exslLock 안에서만 호출. 실차 12-20: 검색 결과 목록 다음 Map_Preview는 이미 장소 지도다.
    // 검색 때의 screen=2 방송이 남아도 지도에서 장소를 직접 찍었을 때처럼 4단추를 표시한다.
    private static String placeSceneReply() {
        if (!exslSubScreen || exslWaitingRoute) return null;
        if (POI_PREVIEW_SCENE.equals(exslScene)) return "poi 1111";
        return POI_RESULT_SCENE.equals(exslScene) ? "poi-scene 1111" : null;
    }

    /** 메모리상의 ExSL 상태를 해석해 응답 문자열을 만든다(순정 내비가 앞임을 확인한 뒤 호출). */
    static String readNaviState(boolean split) {
        lastStateSplit = split;
        final int currentPickGen;
        synchronized (pickPoints) {
            currentPickGen = pickGen;
        }
        synchronized (exslLock) {
            if (!everSawExsl || exslBlind) return "unknown";
            // 1.0.81: Search_Places_Result 는 검색 결과 목록(screen=2, 목적지 설정 중)과 장소 지도(screen=1)에 모두 쓰일 수 있다.
            // 직접 지도 위에서 POI/좌표를 찍은 경우("poi 1111")와 구분해 "poi-scene 1111" 로 돌려주어,
            // NavBarService 가 screen=2(목적지 설정 목록)에서는 하단바를 띄우지 않고 지도 화면(screen=1)에서만 띄우게 한다.
            String place = placeSceneReply();
            if (place != null) {
                long tapAt = lastPickTapAt;
                long now = SystemClock.elapsedRealtime();
                if (tapAt > 0 && now - tapAt < 400) return "map";   // 방금 누름: 화면이 바뀌는 중(떼지 않음)
                if (!fillStockPickPoints(split, now, currentPickGen)) return "map";
                return place;
            }
            if (exslSubScreen) return "sub " + sanitizeToken(exslScene);
            // 하단바를 3버튼으로 바꾸는 "route-sel" 은 경로 개요 화면에서 경로 선택을 기다릴 때만. 다른 화면에서 켜진 대기
            // (setMapScrollMode Overview 줄만 온 경우 등)는 예전처럼 하위 화면으로 알려 하단바를 떼게 한다.
            if (exslWaitingRoute) return "Map_Overview".equals(exslScene) ? "route-sel" : "sub route-wait";
            if (exslScrollMode == 1) {
                long now = SystemClock.elapsedRealtime();
                if (now - exslScrollAt <= EXSL_SCROLL_MAX_MS) {
                    long tapAt = lastPickTapAt;
                    if (tapAt > 0 && now - tapAt < 400) return "map";
                    if (!fillStockPickPoints(split, now, currentPickGen)) return "map";
                    return exslPickPoi ? "poi 1111" : "pick 1111";
                }
                exslScrollMode = 0;
                exslScrollAt = 0;
                exslPickPoi = false;
            }
            return "map";
        }
    }

    /** 순정 내비 좌표 찍기 4버튼 좌표를 전체/분할 모드에 맞게 채운다. expectedGen 불일치 시 false. */
    static boolean fillStockPickPoints(boolean split, long at, int expectedGen) {
        float[][] src = split ? STOCK_PICK_POINTS_SPLIT : STOCK_PICK_POINTS;
        synchronized (pickPoints) {
            if (expectedGen >= 0 && expectedGen != pickGen) return false;
            for (int i = 0; i < src.length; i++) {
                pickPoints[i] = new float[] {src[i][0], src[i][1]};
            }
            pickScanAt = at;
            return true;
        }
    }

    /**
     * 순정 내비 좌표 찍기(스크롤 모드) 감지:
     * 1) Gen5W 순정 내비(com.mnsoft.navi)는 전체 UI가 단일 OpenGL SurfaceView라 uiautomator에 텍스트가 0개다(실차 2026-11-30).
     *    상주 ExSL 워처가 한 번이라도 ExSL 로그를 본 기기에서는 절대 uiautomator로 폴백하지 않는다(notext 오염 차단).
     * 2) ExSL 로그가 없는 기기에서만 기존 uiautomator dump 경로로 폴백한다.
     */
    static String scanPick() {
        return scanPick(false);
    }

    static String scanPick(boolean split) {
        final long startedAt = SystemClock.elapsedRealtime();
        final int gen;
        synchronized (pickPoints) { gen = pickGen; }
        boolean wasWarm = ensureExslWatcher();
        boolean seen;
        synchronized (exslLock) { seen = everSawExsl; }
        if (!wasWarm || !seen) {
            long deadline = SystemClock.elapsedRealtime() + (seen ? 350 : EXSL_FIRST_WAIT_MS);
            while (SystemClock.elapsedRealtime() < deadline) {
                boolean ready;
                synchronized (exslLock) {
                    ready = everSawExsl && (SystemClock.elapsedRealtime() - exslStartedAt >= EXSL_WARMUP_MS);
                }
                if (ready) break;
                try { Thread.sleep(50); } catch (InterruptedException ignored) { break; }
            }
        }
        synchronized (exslLock) {
            if (everSawExsl) {
                String place = placeSceneReply();
                if (place != null) {
                    if (!fillStockPickPoints(split, startedAt, gen)) return "none";
                    return place;
                }
                if (exslSubScreen || exslWaitingRoute) return "sub";
                if (exslScrollMode == 1) {
                    long now = SystemClock.elapsedRealtime();
                    if (now - exslScrollAt <= EXSL_SCROLL_MAX_MS) {
                        if (!fillStockPickPoints(split, startedAt, gen)) return "none";
                        return exslPickPoi ? "poi 1111" : "ok 1111";
                    }
                    exslScrollMode = 0;
                    exslScrollAt = 0;
                    exslPickPoi = false;
                }
                return "none";
            }
        }
        float[][] found = new float[PICK_LABELS.length][];
        boolean[] ambiguous = new boolean[PICK_LABELS.length];
        File dump = new File(PICK_DUMP);
        dump.delete();
        Process pickProc = null;
        try {
            final Process p = new ProcessBuilder("uiautomator", "dump", PICK_DUMP).redirectErrorStream(true).start();
            pickProc = p;
            Thread killer = new Thread(new Runnable() {
                @Override public void run() {
                    try { Thread.sleep(6000); p.destroy(); } catch (InterruptedException ignored) { }
                }
            });
            killer.setDaemon(true);
            killer.start();
            // 실패 원인을 남긴다(차의 uiautomator 가 캐시 폴더 권한 등으로 안 될 수 있음, Sol 검토).
            StringBuilder said = new StringBuilder();
            InputStream talk = p.getInputStream();
            byte[] chunk = new byte[512];
            for (int n; (n = talk.read(chunk)) > 0; ) {   // 끝까지 읽어 비운다(앞 600자만 남김)
                if (said.length() < 600) said.append(new String(chunk, 0, n, "UTF-8"));
            }
            talk.close();
            int exit = p.waitFor();
            killer.interrupt();
            closeProcess(p);   // 입력·오류 파이프까지 닫는다(안 닫으면 터치마다 2개씩 새어 "Too many open files" 로 죽음, 실차 2026-12-01)
            if (exit != 0 || !dump.isFile()) log("pick dump exit " + exit + ": " + said.toString().trim());
        } catch (Exception e) {
            log("pick dump: " + e);
            closeProcess(pickProc);
            return "fail";
        }
        String xml;
        try {
            byte[] data = new byte[(int) Math.min(dump.length(), 2 * 1024 * 1024)];
            java.io.FileInputStream in = new java.io.FileInputStream(dump);
            try {
                int at = 0;
                while (at < data.length) {
                    int n = in.read(data, at, data.length - at);
                    if (n < 0) break;
                    at += n;
                }
            } finally {
                in.close();
            }
            xml = new String(data, "UTF-8");
        } catch (Exception e) {
            log("pick read: " + e);
            return "fail";
        } finally {
            dump.delete();
        }
        if (xml.indexOf("<hierarchy") < 0) return "fail";
        java.util.regex.Matcher node = java.util.regex.Pattern.compile("<node [^>]*>").matcher(xml);
        java.util.regex.Pattern bounds = java.util.regex.Pattern.compile("bounds=\"\\[(\\d+),(\\d+)\\]\\[(\\d+),(\\d+)\\]\"");
        StringBuilder mask = new StringBuilder();
        boolean any = false;
        int naviNodes = 0, naviTexts = 0;
        while (node.find()) {
            String tag = node.group();
            if (tag.indexOf("package=\"" + NAVI_PACKAGE + "\"") < 0) continue;
            naviNodes++;
            String text = attribute(tag, "text").trim(), desc = attribute(tag, "content-desc").trim();
            if (text.length() > 0 || desc.length() > 0) naviTexts++;
            if (tag.indexOf("enabled=\"false\"") >= 0) continue;
            java.util.regex.Matcher b = bounds.matcher(tag);
            if (!b.find()) continue;
            int x1 = Integer.parseInt(b.group(1)), y1 = Integer.parseInt(b.group(2));
            int x2 = Integer.parseInt(b.group(3)), y2 = Integer.parseInt(b.group(4));
            if (y1 < 600 || x2 <= x1 || y2 <= y1 || x2 > 1920 || y2 > 720) continue;   // 화면 아래 줄 안
            for (int i = 0; i < PICK_LABELS.length; i++) {
                // text·content-desc 를 따로, 글자가 똑같을 때만(별칭은 ccNC 의 "선택지 주변 검색" 하나).
                boolean match = isLabel(text, i) || isLabel(desc, i);
                if (!match) continue;
                float cx = (x1 + x2) / 2f, cy = (y1 + y2) / 2f;
                if (found[i] == null && !ambiguous[i]) { found[i] = new float[] {cx, cy, x1, y1, x2, y2}; continue; }
                // 부모(content-desc)·자식(text) 처럼 영역이 겹치면 같은 단추. 떨어진 곳에 또 있으면 어느 쪽인지 몰라 쓰지 않는다.
                if (found[i] != null && cx >= found[i][2] && cx <= found[i][4] && cy >= found[i][3] && cy <= found[i][5]) continue;
                found[i] = null;
                ambiguous[i] = true;
            }
        }
        for (float[] at : found) { mask.append(at == null ? '0' : '1'); if (at != null) any = true; }
        log("pick scan " + mask + " navi nodes " + naviNodes + " texts " + naviTexts);
        if (naviNodes == 0) return "no-ui";      // 활성 창이 내비가 아님(팝업 등)
        if (naviTexts == 0) return "notext";     // 내비 단추가 글자 없는 그림(GL 등): 이 방법을 쓸 수 없다
        if (!any) {                              // 좌표 찍기가 아니었다(확대·이동 등) — 혹시 글자가 달라 못 찾았는지 볼 수 있게 아래 줄 글자를 남긴다
            log("pick none, bottom texts: " + bottomTexts(xml) + " " + (SystemClock.elapsedRealtime() - startedAt) + "ms");
            return "none";
        }
        synchronized (pickPoints) {
            if (gen != pickGen) return "none";   // 읽는 사이 이미 눌렀다: 좌표 찍기가 끝났다
            for (int i = 0; i < found.length; i++) pickPoints[i] = found[i];
            pickScanAt = startedAt;
        }
        return "ok " + mask;
    }

    /**
     * 상주 ExSL 로그 워처를 필요 시 시작하고 마지막 조회 시각을 갱신한다.
     * 이미 실행 중이고 초기 버퍼 워밍업(EXSL_WARMUP_MS)이 지났으면 true.
     */
    static boolean ensureExslWatcher() {
        synchronized (exslLock) {
            long now = SystemClock.elapsedRealtime();
            exslLastQueryAt = now;
            if (!exslWatcherRunning) {
                exslWatcherRunning = true;
                exslStartedAt = now;
                final int myGen = ++exslWatcherGen;
                startExslWatcherLocked(myGen);
                return false;
            }
            return now - exslStartedAt >= EXSL_WARMUP_MS;
        }
    }

    /** 초기 워밍업(최대 maxWaitMs)이 끝날 때까지 짧게 대기한다. */
    static void waitExslWarmup(long maxWaitMs) {
        long deadline = SystemClock.elapsedRealtime() + maxWaitMs;
        while (SystemClock.elapsedRealtime() < deadline) {
            synchronized (exslLock) {
                if (!exslWatcherRunning || SystemClock.elapsedRealtime() - exslStartedAt >= maxWaitMs) return;
            }
            try { Thread.sleep(25); } catch (InterruptedException ignored) { return; }
        }
    }

    /** 상주 `logcat -b main -v time -s ExSL:I` 리더 스레드 + 120초 유휴 자동 정지 감시 스레드를 시작한다. */
    private static void startExslWatcherLocked(final int myGen) {
        Thread reader = new Thread(new Runnable() {
            @Override public void run() {
                // 차 logcat 은 몇 분이면 밀려나 시작 때 권한 줄이 안 남으므로, 내비가 앞에 올 때마다 여기서도 남긴다
                log("exsl watcher start; " + HelperLaunch.describeCreds());
                while (true) {
                    synchronized (exslLock) {
                        if (!exslWatcherRunning || exslWatcherGen != myGen) break;
                    }
                    Process p = null;
                    BufferedReader r = null;
                    try {
                        p = new ProcessBuilder("logcat", "-b", "main", "-v", "time", "-s", "ExSL:I")
                            .redirectErrorStream(true).start();
                        synchronized (exslLock) {
                            if (!exslWatcherRunning || exslWatcherGen != myGen) {
                                p.destroy();
                                break;
                            }
                            exslProcess = p;
                        }
                        exslLastLineAt = SystemClock.elapsedRealtime();
                        r = new BufferedReader(new java.io.InputStreamReader(p.getInputStream(), "UTF-8"));
                        String line;
                        while ((line = r.readLine()) != null) {
                            exslLastLineAt = SystemClock.elapsedRealtime();
                            feedExslLine(line);
                            synchronized (exslLock) {
                                if (!exslWatcherRunning || exslWatcherGen != myGen) break;
                            }
                        }
                    } catch (Exception e) {
                        boolean active;
                        synchronized (exslLock) {
                            active = exslWatcherRunning && exslWatcherGen == myGen;
                        }
                        if (active) log("exsl watcher err: " + e);
                    } finally {
                        if (r != null) {
                            try { r.close(); } catch (IOException ignored) { }
                        }
                        if (p != null) {
                            p.destroy();
                            try { p.waitFor(); } catch (InterruptedException ignored) { }
                            closeProcess(p);
                            synchronized (exslLock) {
                                if (exslProcess == p) exslProcess = null;
                            }
                        }
                    }
                    boolean shouldRestart = false;
                    boolean stoppedIdle = false;
                    synchronized (exslLock) {
                        if (!exslWatcherRunning || exslWatcherGen != myGen) break;
                        if (SystemClock.elapsedRealtime() - exslLastQueryAt >= EXSL_IDLE_STOP_MS) {
                            stopExslWatcherLocked();
                            stoppedIdle = true;
                        } else {
                            shouldRestart = true;
                        }
                    }
                    if (stoppedIdle) {
                        log("exsl watcher idle stop");
                        break;
                    }
                    if (shouldRestart) {
                        log("exsl logcat eof, restart in 1s");
                        try { Thread.sleep(1000); } catch (InterruptedException ignored) { }
                    }
                }
            }
        }, "k8home-exsl-watch");
        reader.setDaemon(true);
        reader.start();

        // readLine()이 조용한 구간에서 무기한 대기해도 120초 유휴 시 logcat을 확실히 종료하는 감시 스레드.
        Thread reaper = new Thread(new Runnable() {
            @Override public void run() {
                while (true) {
                    long sleepMs;
                    boolean stopped = false;
                    long stalledFor = 0;
                    long blindAfter = 0;
                    synchronized (exslLock) {
                        if (!exslWatcherRunning || exslWatcherGen != myGen) return;
                        long now = SystemClock.elapsedRealtime();
                        long idle = now - exslLastQueryAt;
                        if (idle >= EXSL_IDLE_STOP_MS) {
                            stopExslWatcherLocked();
                            stopped = true;
                            sleepMs = 0;
                        } else {
                            long rem = EXSL_IDLE_STOP_MS - idle;
                            // 테마가 묻는 중(최근 3초)이면 2초마다 멈춤을 본다
                            sleepMs = idle < 3000 ? 2000 : (rem < 1000 ? 1000 : (rem > 15000 ? 15000 : rem));
                            Process p = exslProcess;
                            long quiet = now - exslLastLineAt;
                            // 줄 없이 다시 띄울수록 기다림을 늘린다(권한 문제면 다시 띄워도 소용없다)
                            long stallMs = Math.min(EXSL_STALL_MAX_MS, EXSL_STALL_MS << Math.min(exslQuietRestarts, 4));
                            // exslLastQueryAt 은 순정 내비가 앞일 때만 올라간다(handleNaviState 가 먼저 not-navi 로 돌려보냄)
                            if (idle < 3000 && p != null && now - exslStartedAt > EXSL_STALL_MS && quiet > stallMs) {
                                stalledFor = quiet;
                                exslQuietRestarts++;
                                exslLastLineAt = now;   // 다시 띄우는 동안 또 죽이지 않게
                                p.destroy();            // 읽기 스레드가 EOF 를 받고 1초 뒤 다시 띄운다
                            }
                            if (idle < 3000 && !exslBlind && exslLinesTotal == 0 && now - exslStartedAt >= EXSL_BLIND_MS) {
                                exslBlind = true;
                                blindAfter = now - exslStartedAt;
                            }
                        }
                    }
                    if (stalledFor > 0) log("exsl watcher stalled " + stalledFor + "ms: restart logcat");
                    if (blindAfter > 0) {
                        log("exsl BLIND: no ExSL line in " + blindAfter + "ms while navi in front -> answer unknown; "
                            + HelperLaunch.describeCreds());
                    }
                    if (stopped) {
                        log("exsl watcher idle stop");
                        return;
                    }
                    try { Thread.sleep(sleepMs); } catch (InterruptedException ignored) { }
                }
            }
        }, "k8home-exsl-idle");
        reaper.setDaemon(true);
        reaper.start();
    }

    /** 시작 때: 전에 ExSL 을 본 기기면(표시 파일) 처음부터 ExSL 기기로 본다. */
    static void loadExslSeenMark() {
        if (new File(EXSL_SEEN_MARK).isFile()) {
            synchronized (exslLock) { everSawExsl = true; }
            log("exsl seen before (mark)");
        }
    }

    /** ExSL 을 처음 본 순간 표시 파일을 남긴다(실패해도 이번 실행 동안은 메모리 값으로 동작). */
    private static void markExslSeen() {
        try {
            File mark = new File(EXSL_SEEN_MARK);
            if (!mark.isFile()) {
                java.io.FileOutputStream o = new java.io.FileOutputStream(mark);
                try { o.write('1'); } finally { o.close(); }
            }
        } catch (IOException e) {
            log("exsl mark: " + e);
        }
    }

    /** 유휴 정지 시 실행 중인 logcat을 닫고 일시 상태를 비운다(everSawExsl 은 영구 유지). */
    private static void stopExslWatcherLocked() {
        exslWatcherRunning = false;
        exslWatcherGen++;
        Process p = exslProcess;
        exslProcess = null;
        exslScrollMode = 0;
        exslScrollAt = 0;
        exslPickPoi = false;
        exslScene = "";
        exslSubScreen = false;
        exslWaitingRoute = false;
        if (p != null) p.destroy();
    }

    /**
     * 실차 ExSL 로그 1줄을 파싱해 상태(씬 전환·지도 스크롤 모드·경로 선택 대기)를 갱신한다.
     * 단위 테스트에서 직접 호출할 수 있도록 static 메서드로 분리했다.
     */
    static void feedExslLine(String line) {
        feedExslLine(line, SystemClock.elapsedRealtime(), System.currentTimeMillis());
    }

    /** 이보다 오래된 지난 로그 줄은 하위 화면·경로 선택을 "세우지" 않는다(워처 재시작 때 옛 상태 부활 방지). */
    static final long EXSL_STALE_MS = 60000;

    static void feedExslLine(String line, long nowElapsed, long nowWall) {
        if (line == null || line.length() == 0) return;
        String sceneLog = null;
        String scrollLog = null;
        String routeLog = null;
        boolean tsParsed = false;
        long ts = -1;
        boolean stale = false;
        boolean visibleAgain = false;
        synchronized (exslLock) {
            if (line.indexOf("ExSL") >= 0) {
                exslLinesTotal++;
                exslQuietRestarts = 0;
                if (exslBlind) {
                    exslBlind = false;
                    visibleAgain = true;
                }
            }
            if (!everSawExsl && line.indexOf("ExSL") >= 0) {
                everSawExsl = true;
                markExslSeen();
            }

            // ① 씬 전환 ([CSystemControl] 필수, [CSystemService]의 숫자 _eSceneID(2) 무시)
            if (line.indexOf("[CSystemControl]") >= 0
                    && line.indexOf("sceneChange") >= 0
                    && line.indexOf("_eScreenID(1)") >= 0) {
                String scene = extractParenValue(line, "_eSceneID(");
                if (scene.length() > 0 && !isDigitsOnly(scene)) {
                    boolean changed = !scene.equals(exslScene);
                    if ("Map_Normal".equals(scene)) {
                        exslSubScreen = false;
                        exslWaitingRoute = false;
                        if (changed) { exslScrollMode = 0; exslScrollAt = 0; exslPickPoi = false; }
                    } else if ("Map_Overview".equals(scene) && exslWaitingRoute) {
                        // _isWaitingSelectRoute(1) 가 Map_Overview 보다 먼저 온 경우에도 경로 선택(route-sel) 유지
                        exslSubScreen = false;
                        exslScrollMode = 0;
                        exslScrollAt = 0;
                        exslPickPoi = false;
                    } else {
                        // 씬 줄은 바뀔 때만 찍히므로 오래됐어도 마지막 줄이 지금 화면이다. 나이를 따지면 설정·검색에 1분 넘게
                        // 머문 뒤 워처가 다시 읽을 때 "지도"로 잘못 알아 하단바가 그 화면을 덮었다(검수 2026-12-01).
                        // 오래된 줄 무시는 잠깐 상태인 스크롤 모드·경로 선택 줄에만 쓴다.
                        exslSubScreen = true;
                        exslScrollMode = 0;
                        exslScrollAt = 0;
                        exslPickPoi = false;
                        if (!"Map_Overview".equals(scene) && !"Route_SettingOption".equals(scene)
                                && !"Route_Edit".equals(scene)) {
                            exslWaitingRoute = false;
                        }
                    }
                    if (changed) {
                        exslScene = scene;
                        sceneLog = "exsl scene -> " + scene;
                    }
                }
            }

            // ①-2 "top scene updated: screen(1), updateScene(X)": 검색 → 경로 개요(Map_Overview)·경로 확정 → 지도(Map_Normal)는
            // [CSystemControl] sceneChange 줄 없이 이 줄만 찍힌다(실차 2026-12-03). 안 보면 검색(Search_Places) 하위 화면으로 남아
            // 경로 선택(route-sel)을 못 알아봤다. 경로 개요는 안내 중 전체 보기 등에도 쓰여 일단 하위 화면으로 두고,
            // 바로 뒤 _isWaitingSelectRoute(1)(아래 ③)이 오면 경로 선택 대기로 바꾼다.
            else if (line.indexOf("top scene updated: screen(1)") >= 0) {
                String scene = extractParenValue(line, "updateScene(");
                if (scene.length() > 0 && !isDigitsOnly(scene)) {
                    boolean changed = !scene.equals(exslScene);
                    if ("Map_Normal".equals(scene)) {
                        exslSubScreen = false;
                        exslWaitingRoute = false;
                        if (changed) { exslScrollMode = 0; exslScrollAt = 0; exslPickPoi = false; }
                    } else if ("Map_Overview".equals(scene) && exslWaitingRoute) {
                        exslSubScreen = false;
                        exslScrollMode = 0;
                        exslScrollAt = 0;
                        exslPickPoi = false;
                    } else {
                        exslSubScreen = true;
                        exslScrollMode = 0;
                        exslScrollAt = 0;
                        exslPickPoi = false;
                        if (!"Map_Overview".equals(scene) && !"Route_SettingOption".equals(scene)
                                && !"Route_Edit".equals(scene)) {
                            exslWaitingRoute = false;
                        }
                    }
                    if (changed) {
                        exslScene = scene;
                        sceneLog = "exsl scene -> " + scene;
                    }
                }
            }

            // ② 지도 위치선택(스크롤 모드·POI 피킹) — Front 세션의 Mainview / Preview / PreviewSearchResult
            // (SplitWidget / Overview / Enter(4) / m_eSessionType(4) 제외)
            int scrollMatch = -1;
            boolean mainviewMap = false;
            boolean previewActivity = line.indexOf("activity(Preview)") >= 0
                    || line.indexOf("activity(PreviewSearchResult)") >= 0;
            boolean pickActivity = line.indexOf("activity(Mainview)") >= 0 || previewActivity;
            if (line.indexOf("setScrollMode") >= 0
                    && line.indexOf("session(Front)") >= 0
                    && pickActivity) {
                if (line.indexOf("_bScrollMode(1)") >= 0) {
                    mainviewMap = true;
                    scrollMatch = 1;
                    if (previewActivity) {
                        if (!tsParsed) {
                            ts = parseLogcatTime(line);
                            tsParsed = true;
                            stale = ts > 0 && nowWall - ts > EXSL_STALE_MS;
                        }
                        if (!stale) exslPickPoi = true;
                    }
                } else if (line.indexOf("_bScrollMode(0)") >= 0) {
                    scrollMatch = 0;
                }
            } else if (line.indexOf("releaseScrollMode") >= 0
                    && line.indexOf("session(Front)") >= 0
                    && pickActivity) {
                scrollMatch = 0;
            } else if (line.indexOf("ScrollCursor") >= 0) {
                if (line.indexOf("Enter(0) : setElementVisible ScrollCursor 1") >= 0
                        || (line.indexOf("m_eSessionType(0)") >= 0 && line.indexOf("_bShow(1)") >= 0)) {
                    mainviewMap = true;
                    scrollMatch = 1;
                } else if (line.indexOf("Enter(0) : setElementVisible ScrollCursor 0") >= 0
                        || (line.indexOf("m_eSessionType(0)") >= 0 && line.indexOf("_bShow(0)") >= 0)) {
                    scrollMatch = 0;
                }
            } else if (line.indexOf("onCurrentTopAppChanged") >= 0
                    && line.indexOf("session(Front)") >= 0
                    && line.indexOf("activity(Mainview)") >= 0) {
                if (line.indexOf("isScrollMode(1)") >= 0) {
                    mainviewMap = true;
                    scrollMatch = 1;
                } else if (line.indexOf("isScrollMode(0)") >= 0) {
                    scrollMatch = 0;
                }
            } else if (line.indexOf("pickPOISymbol") >= 0
                    && line.indexOf("session(Front)") >= 0
                    && pickActivity) {
                // 1.0.81(실차 로그 car-live-test95.txt:196176): 지도에서 POI/시설물을 찍으면 pickPOISymbol + pickingType(1) 이 찍히고
                // 순정 하단에 [목적지 설정 | 경유지 추가 | 위치 저장 | 주차장] 4버튼이 뜬다.
                if (!tsParsed) {
                    ts = parseLogcatTime(line);
                    tsParsed = true;
                    stale = ts > 0 && nowWall - ts > EXSL_STALE_MS;
                }
                if (!stale) {
                    exslPickPoi = true;
                    mainviewMap = true;
                    scrollMatch = 1;
                }
            } else if (line.indexOf("syncMultiPOIList") >= 0
                    && line.indexOf("session(Front)") >= 0
                    && pickActivity) {
                if (line.indexOf("pickingType(1)") >= 0) {
                    if (!tsParsed) {
                        ts = parseLogcatTime(line);
                        tsParsed = true;
                        stale = ts > 0 && nowWall - ts > EXSL_STALE_MS;
                    }
                    if (!stale) {
                        exslPickPoi = true;
                        mainviewMap = true;
                        scrollMatch = 1;
                    }
                } else if (line.indexOf("pickingType(0)") >= 0) {
                    exslPickPoi = false;
                }
            }
            // 스크롤 모드가 끝나는 줄(releaseScrollMode·_bScrollMode(0)·isScrollMode(0))은 지도에서 하위 화면으로 넘어갈 때도
            // 찍히므로 지도 복귀 증거로 쓰지 않는다(검수 2026-12-01). 지도에서 스크롤 모드가 켜질 때만 확실하다.
            if (mainviewMap && scrollMatch == 1) {
                if (!tsParsed) {
                    ts = parseLogcatTime(line);
                    tsParsed = true;
                    stale = ts > 0 && nowWall - ts > EXSL_STALE_MS;
                }
                if (!stale && (exslSubScreen || exslWaitingRoute)) {
                    exslSubScreen = false;
                    exslWaitingRoute = false;
                    routeLog = "exsl mainview -> map";
                }
            }
            if (scrollMatch == 1) {
                long eventNow = nowElapsed;
                if (!tsParsed) {
                    ts = parseLogcatTime(line);
                    tsParsed = true;
                    stale = ts > 0 && nowWall - ts > EXSL_STALE_MS;
                }
                if (ts > 0) {
                    long diff = nowWall - ts;
                    // 워처 시작 때 다시 읽는 지난 로그: 오래된 줄은 그만큼 과거로 둬 25초 상한에 걸리게 한다(2분 넘은 줄을 새것으로 보던 문제).
                    if (diff > 2000) eventNow = nowElapsed - diff;
                }
                scrollLog = setScrollStateLocked(1, eventNow);
            } else if (scrollMatch == 0) {
                exslPickPoi = false;
                scrollLog = setScrollStateLocked(0, 0);
            }

            // ③ 경로 선택 대기 (_isWaitingSelectRoute)
            // 주의(test159): setMapScrollMode session(Front), activity(Overview), type(0) 는 경로 선택 진입이 아니라
            // ACTION_ROUTE_SEARCH(집/사무실 바로가기) 직행 길안내 시작·재탐색·Overview 종료 때 찍히는 정리 줄이다
            // (실차 로그 car-test112-barhide-live.txt:616556/701683, car-routesel2-live.txt:228388/576258).
            // 여기서 exslWaitingRoute 를 켜면 Map_Normal 에서 "sub route-wait" 에 영구 고정돼 하단바가 사라지므로 절대 켜지 않는다.
            if (line.indexOf("updateRouteSymbol") >= 0 && line.indexOf("session(Front)") >= 0) {
                if (line.indexOf("_isWaitingSelectRoute(1)") >= 0) {
                    if (!tsParsed) {
                        ts = parseLogcatTime(line);
                        tsParsed = true;
                        stale = ts > 0 && nowWall - ts > EXSL_STALE_MS;
                    }
                    if (!stale && !exslWaitingRoute) {
                        exslWaitingRoute = true;
                        routeLog = "exsl waitingRoute -> 1";
                    }
                    // 경로 개요 화면의 경로 선택 대기: 하위 화면이 아니라 하단바가 3버튼으로 바뀌는 상태(사용자 요청 2026-12-03)
                    if (!stale && "Map_Overview".equals(exslScene)) exslSubScreen = false;
                } else if (line.indexOf("_isWaitingSelectRoute(0)") >= 0) {
                    if (exslWaitingRoute) {
                        exslWaitingRoute = false;
                        routeLog = "exsl waitingRoute -> 0";
                    }
                    boolean mainGuide = line.indexOf("activity(Mainview)") >= 0 && line.indexOf("_isGuidance(1)") >= 0;
                    if (mainGuide) {
                        if (!tsParsed) {
                            ts = parseLogcatTime(line);
                            tsParsed = true;
                            stale = ts > 0 && nowWall - ts > EXSL_STALE_MS;
                        }
                        if (!stale && "Map_Overview".equals(exslScene)) {
                            exslScene = "Map_Normal";
                            exslSubScreen = false;
                            sceneLog = "exsl scene -> Map_Normal";
                        }
                    } else if ("Map_Overview".equals(exslScene)) {
                        exslSubScreen = true;
                    }
                }
            }
        }
        if (visibleAgain) log("exsl lines visible again");
        if (sceneLog != null) log(sceneLog);
        if (scrollLog != null) log(scrollLog);
        if (routeLog != null) log(routeLog);
    }

    /** 시험·진단용: 도우미 시작 뒤 받은 ExSL 줄 수와 "못 읽음" 판정. */
    static long exslLinesSeen() {
        synchronized (exslLock) { return exslLinesTotal; }
    }

    static boolean exslBlindNow() {
        synchronized (exslLock) { return exslBlind; }
    }

    /** exslLock 보유 상태에서 스크롤 모드를 갱신한다. 상태가 바뀔 때만 로그 문구를 돌려준다. */
    private static String setScrollStateLocked(int mode, long at) {
        String msg = exslScrollMode != mode ? ("exsl scroll -> " + mode) : null;
        exslScrollMode = mode;
        exslScrollAt = mode == 1 ? at : 0;
        return msg;
    }

    static String extractParenValue(String line, String prefix) {
        int start = line.indexOf(prefix);
        if (start < 0) return "";
        start += prefix.length();
        int end = line.indexOf(')', start);
        if (end <= start) return "";
        return line.substring(start, end).trim();
    }

    static boolean isDigitsOnly(String s) {
        if (s == null || s.length() == 0) return false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < '0' || c > '9') return false;
        }
        return true;
    }

    static String sanitizeToken(String s) {
        if (s == null) return "unknown";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length() && sb.length() < 32; i++) {
            char c = s.charAt(i);
            if (c > ' ' && c < 127) sb.append(c);
        }
        return sb.length() == 0 ? "unknown" : sb.toString();
    }

    private static final ThreadLocal<SimpleDateFormat> LOGCAT_TIME_FMT = new ThreadLocal<SimpleDateFormat>() {
        @Override protected SimpleDateFormat initialValue() {
            return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US);
        }
    };

    /** `MM-DD HH:mm:ss.SSS` 앞부분을 현재 연도 기준 epoch ms 로 변환. 실패 시 -1. */
    static long parseLogcatTime(String line) {
        if (line == null || line.length() < 18) return -1;
        try {
            int year = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR);
            Date d = LOGCAT_TIME_FMT.get().parse(year + "-" + line.substring(0, 18));
            return d == null ? -1 : d.getTime();
        } catch (Exception ignored) {
            return -1;
        }
    }

    /** 아래 줄(y 520 이상) 내비 노드의 글자 최대 8개(진단용). */
    static String bottomTexts(String xml) {
        StringBuilder out = new StringBuilder();
        java.util.regex.Matcher node = java.util.regex.Pattern.compile("<node [^>]*>").matcher(xml);
        java.util.regex.Pattern bounds = java.util.regex.Pattern.compile("bounds=\"\\[(\\d+),(\\d+)\\]");
        int count = 0;
        while (node.find() && count < 8) {
            String tag = node.group();
            if (tag.indexOf("package=\"" + NAVI_PACKAGE + "\"") < 0) continue;
            String label = (shortText(attribute(tag, "text")) + "|" + shortText(attribute(tag, "content-desc"))).trim();
            if ("|".equals(label)) continue;
            java.util.regex.Matcher b = bounds.matcher(tag);
            if (!b.find() || Integer.parseInt(b.group(2)) < 520) continue;
            out.append('[').append(label).append(" @").append(b.group(1)).append(',').append(b.group(2)).append("] ");
            count++;
        }
        return out.length() == 0 ? "(none)" : out.toString();
    }

    /** 단추 글자처럼 짧은 것만 그대로, 긴 것(주소 등)은 글자 수만. */
    static String shortText(String value) {
        String v = value.trim();
        return v.length() <= 10 ? v : "<" + v.length() + "자>";
    }

    static boolean isLabel(String value, int index) {
        return value.equals(PICK_LABELS[index]) || (index == 3 && value.equals("선택지 주변 검색"));
    }

    static String attribute(String tag, String name) {
        int at = tag.indexOf(" " + name + "=\"");
        if (at < 0) return "";
        int start = at + name.length() + 3, end = tag.indexOf('"', start);
        return end < 0 ? "" : tag.substring(start, end);
    }

    /** am start as the system uid (allowed for these non-exported system activities). */
    static void startActivity(String component, String... extras) throws Exception {
        java.util.List<String> cmd = new java.util.ArrayList<String>();
        cmd.add("am"); cmd.add("start"); cmd.add("-n"); cmd.add(component);
        for (String e : extras) cmd.add(e);
        Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        // am start 는 화면을 못 열어도 0 으로 끝날 때가 있어 출력도 남긴다(CarPlay 실행 확인용).
        StringBuilder said = new StringBuilder();
        InputStream in = p.getInputStream();
        byte[] chunk = new byte[512];
        for (int n; (n = in.read(chunk)) > 0; ) if (said.length() < 400) said.append(new String(chunk, 0, n, "UTF-8"));
        in.close();
        int code = p.waitFor();
        closeProcess(p);
        log("start " + component + (extras.length > 0 ? " " + java.util.Arrays.toString(extras) : "")
            + " -> " + code + " " + said.toString().replace('\n', ' ').trim());
    }

    static String readLine(InputStream in) throws IOException {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 1024; i++) {   // 줄바꿈까지 읽는다(streamcover·streamlist·usbart 명령 포함 최대 1024자)
            int c = in.read();
            if (c < 0 || c == '\n') break;
            sb.append((char) c);
        }
        return sb.toString();
    }

    private static final Object PKG_UID_LOCK = new Object();
    private static long cachedPkgMtime = -1L, cachedPkgSize = -1L;
    private static int cachedClientUid = -2;

    /** The app's uid from /data/system/packages.list ("name uid debug dataDir ..."), or -2. Cached by (mtime, size). */
    static int clientUid() {
        return clientUid(false);
    }

    static int clientUid(boolean force) {
        File pkgList = new File("/data/system/packages.list");
        long mtime = pkgList.lastModified();
        long size = pkgList.length();
        synchronized (PKG_UID_LOCK) {
            if (!force && cachedClientUid >= 10000 && mtime == cachedPkgMtime && size == cachedPkgSize) {
                return cachedClientUid;
            }
        }
        int found = -2;
        BufferedReader r = null;
        try {
            r = new BufferedReader(new FileReader(pkgList));
            String line;
            while ((line = r.readLine()) != null) {
                int uid = uidFromLine(line);
                if (uid >= 0) { found = uid; break; }
            }
        } catch (IOException e) {
            log("packages.list: " + e);
        } finally {
            if (r != null) {
                try {
                    r.close();
                } catch (IOException ignored) {
                }
            }
        }
        synchronized (PKG_UID_LOCK) {
            cachedPkgMtime = mtime;
            cachedPkgSize = size;
            cachedClientUid = found;
        }
        return found;
    }

    static int uidFromLine(String line) {
        if (line == null) return -1;
        int len = line.length();
        int i = 0;
        while (i < len && line.charAt(i) <= ' ') i++;
        if (!line.startsWith(CLIENT_PACKAGE, i)) return -1;
        int pEnd = i + CLIENT_PACKAGE.length();
        if (pEnd >= len || line.charAt(pEnd) > ' ') return -1;
        int uStart = pEnd;
        while (uStart < len && line.charAt(uStart) <= ' ') uStart++;
        int uEnd = uStart;
        while (uEnd < len && line.charAt(uEnd) > ' ') uEnd++;
        if (uEnd <= uStart) return -1;
        try {
            int uid = Integer.parseInt(line.substring(uStart, uEnd));
            return uid >= 10000 ? uid : -1;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static final Object SERVICE_CACHE_LOCK = new Object();
    private static Method smGetServiceMethod;
    private static IBinder cachedModeBinder;
    private static Object cachedModeInterface;
    private static Method cachedGetFgMethod;
    private static Object cachedInputManager;
    private static Method cachedInjectMethod;

    private static IBinder modeBinder() throws Exception {
        synchronized (SERVICE_CACHE_LOCK) {
            if (cachedModeBinder != null && cachedModeBinder.isBinderAlive()) return cachedModeBinder;
            if (smGetServiceMethod == null) {
                smGetServiceMethod = Class.forName("android.os.ServiceManager").getMethod("getService", String.class);
            }
            IBinder b = (IBinder) smGetServiceMethod.invoke(null, SERVICE);
            if (b != null) {
                cachedModeBinder = b;
                cachedModeInterface = null;
                cachedGetFgMethod = null;
            }
            return b;
        }
    }

    static void sendKey(int code) throws Exception {
        sendKey(code, true);
    }

    static void sendKey(int code, boolean logIt) throws Exception {
        IBinder binder = modeBinder();
        if (binder == null) throw new IllegalStateException("mode service missing");
        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESCRIPTOR);
            data.writeInt(code);
            data.writeInt(0);
            binder.transact(TRANSACTION_GENERATE_KEY_EVENT, data, reply, 0);
            reply.readException();
            if (logIt) log("key " + code);
        } catch (Exception e) {
            synchronized (SERVICE_CACHE_LOCK) { cachedModeBinder = null; cachedModeInterface = null; }
            throw e;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    /** Foreground package from the mode manager (same service as the keys), or "". */
    static String foregroundPackage() {
        try {
            Object mode;
            Method getFg;
            synchronized (SERVICE_CACHE_LOCK) {
                IBinder binder = modeBinder();
                if (binder == null) return "";
                if (cachedModeInterface == null || cachedGetFgMethod == null) {
                    Class<?> stub = Class.forName("com.hkmc.mode.IModeManager$Stub");
                    cachedModeInterface = stub.getMethod("asInterface", IBinder.class).invoke(null, binder);
                    cachedGetFgMethod = cachedModeInterface.getClass().getMethod("getForegroundPackageName");
                }
                mode = cachedModeInterface;
                getFg = cachedGetFgMethod;
            }
            Object pkg = getFg.invoke(mode);
            return pkg == null ? "" : pkg.toString();
        } catch (Exception e) {
            synchronized (SERVICE_CACHE_LOCK) { cachedModeBinder = null; cachedModeInterface = null; cachedGetFgMethod = null; }
            log("foreground: " + e);
            return "";
        }
    }

    /** One finger tap through InputManager (the system uid holds INJECT_EVENTS). */
    static boolean tap(float x, float y) throws Exception {
        Object manager;
        Method inject;
        synchronized (SERVICE_CACHE_LOCK) {
            if (cachedInputManager == null || cachedInjectMethod == null) {
                Class<?> im = Class.forName("android.hardware.input.InputManager");
                cachedInputManager = im.getMethod("getInstance").invoke(null);
                cachedInjectMethod = im.getMethod("injectInputEvent", Class.forName("android.view.InputEvent"), int.class);
            }
            manager = cachedInputManager;
            inject = cachedInjectMethod;
        }
        long down = SystemClock.uptimeMillis();
        MotionEvent press = MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, x, y, 0);
        MotionEvent release = MotionEvent.obtain(down, down + 60, MotionEvent.ACTION_UP, x, y, 0);
        press.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        release.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        try {
            Object down1 = inject.invoke(manager, press, 2); // INJECT_INPUT_EVENT_MODE_WAIT_FOR_FINISH
            Thread.sleep(60);
            Object up1 = inject.invoke(manager, release, 2);
            boolean ok = !Boolean.FALSE.equals(down1) && !Boolean.FALSE.equals(up1);
            log("tap " + (int) x + "," + (int) y + (ok ? "" : " refused"));
            return ok;
        } finally {
            press.recycle();
            release.recycle();
        }
    }

    /** 순정 내비 하위 화면에서 뒤로가기 키를 InputManager로 전달한다. */
    static void sendBackKey() throws Exception {
        Class<?> im = Class.forName("android.hardware.input.InputManager");
        Object manager = im.getMethod("getInstance").invoke(null);
        Method inject = im.getMethod("injectInputEvent", Class.forName("android.view.InputEvent"), int.class);
        long now = SystemClock.uptimeMillis();
        KeyEvent down = new KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK, 0, 0,
            -1, 0, 0, InputDevice.SOURCE_KEYBOARD);
        KeyEvent up = new KeyEvent(now, now + 40, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK, 0, 0,
            -1, 0, 0, InputDevice.SOURCE_KEYBOARD);
        inject.invoke(manager, down, 2);
        Thread.sleep(40);
        inject.invoke(manager, up, 2);
        log("back key");
    }

    static final String LOG = "/data/nemesis/logs/k8home.keys/keys.log";
    static final long LOG_LIMIT = 256 * 1024;

    /**
     * 테스터 진단 로그: 차 전체 logcat(main·system) + 테마 버전 + 이 도우미 기록을 1회 수집한 뒤
     * 1) KeyHelper 직접 쓰기 → 2) UsbCopier(uid=1000, gid=1023 media_rw) 복사 → 3) 실패 시 "pull <파일명>"으로
     * HomeActivity(WRITE_EXTERNAL_STORAGE, gid=1015 sdcard_rw)가 LocalSocket logpull 로 받아 /storage/usb* 에 직접 저장한다.
     * 반환: "ok usb0" / "pull K8-ccNC-log-....zip" / "fail".
     */
    static String saveLog() {
        String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
        java.util.List<String> dirs = usbDirs();
        log("log save: usb mounts " + dirs);
        File box = ensureUsbLogBox();
        if (box == null) {
            // usb-logs 폴더 불가 시 예전 직접 쓰기만 시도
            for (String dir : dirs) {
                File file = new File(dir, "K8-ccNC-log-" + stamp + ".zip");
                try {
                    writeLog(file, stamp);
                    log("log saved " + file + " (" + file.length() + " bytes)");
                    return "ok " + dir.substring(dir.lastIndexOf('/') + 1) + " " + file.getName();
                } catch (Exception e) {
                    log("log save " + dir + ": " + e);
                    file.delete();
                }
            }
            return "fail";
        }
        cleanupStaleLogFiles(box);
        File staged = new File(box, "K8-ccNC-log-" + stamp + ".zip");
        try {
            writeLog(staged, stamp);
        } catch (Exception e) {
            log("log save stage err: " + e);
            staged.delete();
            return "fail";
        }
        // 1차: KeyHelper 직접 복사(adb 설치 직후 sdcard_rw 보조 그룹이 있을 때)
        for (String dir : dirs) {
            File out = new File(dir, staged.getName());
            try {
                UsbCopier.copy(staged, out);
                log("log saved " + out + " (" + out.length() + " bytes)");
                staged.delete();
                return "ok " + dir.substring(dir.lastIndexOf('/') + 1) + " " + staged.getName();
            } catch (Exception e) {
                log("log save " + dir + ": " + e);
                out.delete();
            }
        }
        // 2차: keys.sh 가 띄운 UsbCopier(uid=1000, gid=1023 media_rw)에 핸드오프
        String viaCopier = handoffToUsbCopier(box, staged, dirs.isEmpty() ? 2000L : 20000L);
        if (viaCopier != null) {
            return "ok " + viaCopier + " " + staged.getName();
        }
        // 3차: UsbCopier 실패/미응답 시 HomeActivity(gid=1015 sdcard_rw)가 logpull 로 받아 /storage/usb* 또는 내부 백업에 쓰게 함
        if (staged.isFile() && staged.length() > 0) {
            log("log save fallback -> pull " + staged.getName() + " (" + staged.length() + " bytes)");
            return "pull " + staged.getName();
        }
        return "fail";
    }

    /** 1.0.156: 앱이 보낸 주행 기록 zip("drivelog 길이 이름" 뒤에 내용)을 USB 에만 쓴다. 못 쓰면 바로 지운다(위치가 들어 있다). */
    private static boolean startDriveLog(final LocalSocket client, final OutputStream out, String command) throws IOException {
        String[] a = command.split(" ");
        long want = -1;
        try { if (a.length == 3) want = Long.parseLong(a[1]); } catch (NumberFormatException ignored) { }
        if (want <= 0 || want > MAX_LOGPULL_BYTES || !a[2].matches("K8-ccNC-log-drive-[0-9]{8}-[0-9]{6}\\.zip")) {
            out.write("bad\n".getBytes("US-ASCII"));
            return false;
        }
        if (!saveLogBusy.compareAndSet(false, true)) {
            out.write("busy\n".getBytes("US-ASCII"));
            return false;
        }
        final long size = want;
        final String name = a[2];
        new Thread(new Runnable() {
            @Override public void run() {
                File box = null, file = null;
                String reply = "fail";
                try {
                    client.setSoTimeout(15000);
                    box = ensureUsbLogBox();
                    if (box != null) {
                        file = new File(box, name);
                        InputStream in = client.getInputStream();
                        java.io.FileOutputStream o = new java.io.FileOutputStream(file);
                        long left = size;
                        try {
                            byte[] b = new byte[16384];
                            for (int n; left > 0 && (n = in.read(b, 0, (int) Math.min(b.length, left))) > 0; left -= n) o.write(b, 0, n);
                        } finally { o.close(); }
                        java.util.List<String> dirs = usbDirs();
                        if (left == 0 && !dirs.isEmpty()) {
                            String usb = handoffToUsbCopier(box, file, 10000L);
                            if (usb != null) reply = "ok " + usb + " " + name;
                        }
                    }
                } catch (Exception e) {
                    log("drivelog err: " + e);
                } finally {
                    if (file != null) file.delete();
                    saveLogBusy.set(false);
                }
                log("drivelog " + size + " bytes -> " + reply);
                try {
                    out.write((reply + "\n").getBytes("US-ASCII"));
                    out.flush();
                } catch (IOException ignored) { }
                closeClient(client);
            }
        }, "k8home-drivelog").start();
        return true;
    }

    /** UsbCopier 와 주고받는 폴더. 도우미(system)가 직접 만든다(test149 의 usb-out 은 root 가 만들어 못 씀). */
    static final String USB_LOG_BOX = "/data/nemesis/logs/k8home.keys/usb-logs";
    private static final long MAX_LOGPULL_BYTES = 16L * 1024L * 1024L;

    private static File ensureUsbLogBox() {
        File box = new File(USB_LOG_BOX);
        if (!box.isDirectory()) box.mkdirs();
        HelperFiles.chmod(box, 0700);   // 로그에 logcat 이 들어가니 다른 앱이 못 읽게(같은 uid 인 UsbCopier 만)
        if (!box.isDirectory() || !box.canWrite()) {
            log("log save: usb log box not usable " + USB_LOG_BOX);
            return null;
        }
        return box;
    }

    private static void cleanupStaleLogFiles(File box) {
        File[] files = box.listFiles();
        if (files == null) return;
        long cutoff = System.currentTimeMillis() - 60000L;
        for (File f : files) {
            if (f != null && f.isFile() && f.lastModified() < cutoff) f.delete();
        }
    }

    private static String handoffToUsbCopier(File box, File file, long waitMs) {
        File ready = new File(box, file.getName() + ".ready");
        File result = new File(box, file.getName() + ".result");
        try {
            result.delete();
            if (!ready.createNewFile()) throw new IOException("ready marker");
            log("log handed to usb copier: " + file + " (" + file.length() + " bytes)");
            long until = SystemClock.uptimeMillis() + waitMs;
            while (SystemClock.uptimeMillis() < until) {
                if (result.isFile()) {
                    BufferedReader r = new BufferedReader(new FileReader(result));
                    String said;
                    try { said = r.readLine(); } finally { r.close(); }
                    result.delete();
                    log("usb copier answered: " + said);
                    if (said != null && !said.isEmpty() && !"fail".equals(said.trim())) return said.trim();
                    return null;
                }
                SystemClock.sleep(200);
            }
            log("usb copier: no answer in " + waitMs + "ms");
        } catch (Exception e) {
            log("log save via usb copier: " + e);
        } finally {
            ready.delete();
        }
        return null;
    }

    /** 인증된 테마 앱(io.github.k8home)이 임시 수집된 진단 로그 파일을 LocalSocket 으로 받아간다(test165). */
    private static boolean startLogPull(final LocalSocket client, final OutputStream out, String command) throws IOException {
        final String name = command.substring("logpull ".length()).trim();
        if (!name.startsWith("K8-ccNC-log-") || !(name.endsWith(".zip") || name.endsWith(".txt"))
                || name.indexOf('/') >= 0 || name.indexOf('\\') >= 0 || name.indexOf("..") >= 0 || name.length() > 64) {
            out.write("bad\n".getBytes("US-ASCII"));
            out.flush();
            return false;
        }
        new Thread(new Runnable() {
            @Override public void run() {
                File box = new File(USB_LOG_BOX);
                File f = new File(box, name);
                try {
                    File canonBox = box.getCanonicalFile();
                    File canonFile = f.getCanonicalFile();
                    if (!f.isFile() || !canonBox.equals(canonFile.getParentFile()) || !name.equals(canonFile.getName())) {
                        out.write("none\n".getBytes("US-ASCII"));
                        out.flush();
                        return;
                    }
                    long len = f.length();
                    if (len <= 0 || len > MAX_LOGPULL_BYTES) {
                        out.write("none\n".getBytes("US-ASCII"));
                        out.flush();
                        return;
                    }
                    out.write(("ok " + len + "\n").getBytes("US-ASCII"));
                    InputStream in = new java.io.FileInputStream(f);
                    try {
                        copy(in, out);
                    } finally {
                        in.close();
                    }
                    out.flush();
                    f.delete();
                    log("logpull streamed " + name + " (" + len + " bytes)");
                } catch (Exception e) {
                    log("logpull err: " + e);
                } finally {
                    closeClient(client);
                }
            }
        }, "k8home-logpull").start();
        return true;
    }

    /** /proc/mounts 의 쓰기 가능 실제 USB 자리(/storage/usbN 먼저, 그다음 /mnt/media_rw/usbN). tmpfs 등 의사 파일시스템 제외. */
    static java.util.List<String> usbDirs() {
        java.util.List<String> storage = new java.util.ArrayList<>(), raw = new java.util.ArrayList<>();
        try {
            BufferedReader r = new BufferedReader(new FileReader("/proc/mounts"));
            try {
                String line;
                while ((line = r.readLine()) != null) {
                    String[] f = line.split(" ");
                    if (f.length < 4) continue;
                    String mp = f[1], fs = f[2], opts = f[3];
                    if (isPseudoFs(fs) || isReadOnlyMount(opts)) continue;
                    if ((mp.matches("/storage/usb[0-9]+") || mp.matches("/storage/udisk[0-9]*")
                            || mp.matches("/mnt/usb[0-9]*") || mp.startsWith("/mnt/usb_storage"))
                            && !storage.contains(mp)) {
                        storage.add(mp);
                    } else if ((mp.matches("/mnt/media_rw/usb[0-9]+") || mp.matches("/mnt/media_rw/udisk[0-9]*"))
                            && !raw.contains(mp)) {
                        raw.add(mp);
                    }
                }
            } finally {
                r.close();
            }
        } catch (IOException e) {
            log("mounts: " + e);
        }
        storage.addAll(raw);
        return storage;
    }

    private static boolean isPseudoFs(String fs) {
        return "tmpfs".equals(fs) || "rootfs".equals(fs) || "sysfs".equals(fs)
            || "proc".equals(fs) || "devtmpfs".equals(fs) || "cgroup".equals(fs)
            || "debugfs".equals(fs) || "usbfs".equals(fs);
    }

    private static boolean isReadOnlyMount(String opts) {
        if (opts == null) return false;
        for (String o : opts.split(",")) {
            if ("ro".equals(o)) return true;
        }
        return false;
    }

    /** 1.0.151: 한 파일(zip)로 묶는다 — 요약, 블랙박스(그동안의 기록), 지금 차 전체 기록, "지금 이상해요" 화면. */
    static void writeLog(File file, String stamp) throws Exception {
        long began = SystemClock.elapsedRealtime();
        // 1.0.157(이슈 #21): BACKGROUND(10)는 배경 묶음(CPU 약 5%)으로 들어가 차가 바쁘면 1~3분씩 걸렸다(실차 64초·169초).
        // 한 단계 위(9)는 양보는 하면서 그 묶음에는 안 들어간다.
        try { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND - 1); } catch (RuntimeException ignored) { }
        java.io.FileOutputStream raw = new java.io.FileOutputStream(file);
        try {
            java.util.zip.ZipOutputStream zip = new java.util.zip.ZipOutputStream(new java.io.BufferedOutputStream(raw, 65536));
            zip.setLevel(java.util.zip.Deflater.BEST_SPEED);
            // 작은 쓰기마다 압축기를 부르지 않게 모아 넣는다. 항목이 끝날 때마다 비운다.
            OutputStream out = new java.io.BufferedOutputStream(zip, 32768);
            // 1.0.182: 타차종 호환성 진단 보고서(0-vehicle.txt, 개인정보 0%)를 맨 앞에 포함한다.
            String appVehReport;
            long appVehAge;
            synchronized (VEH_DIAG_LOCK) {
                long age = lastVehDiagAt > 0 ? SystemClock.elapsedRealtime() - lastVehDiagAt : Long.MAX_VALUE;
                if (age >= 0 && age <= VEH_DIAG_TTL_MS && !lastVehDiagText.isEmpty()) {
                    appVehReport = lastVehDiagText;
                    appVehAge = age;
                } else {
                    appVehReport = "";
                    appVehAge = -1L;
                }
            }
            zip.putNextEntry(new java.util.zip.ZipEntry("0-vehicle.txt"));
            HelperDiag.write(out, stamp, appVehReport, appVehAge);
            out.flush();
            zip.closeEntry();
            String can;
            synchronized (VEH_DIAG_LOCK) {
                can = lastCanDumpAt > 0 && SystemClock.elapsedRealtime() - lastCanDumpAt <= VEH_DIAG_TTL_MS ? lastCanDump : "";
            }
            if (!can.isEmpty()) {
                zip.putNextEntry(new java.util.zip.ZipEntry("4-can.txt"));
                out.write(can.getBytes("UTF-8"));
                out.flush();
                zip.closeEntry();
            }
            zip.putNextEntry(new java.util.zip.ZipEntry("2-blackbox.txt"));
            LogSummary sum = BlackBox.export(out);
            out.flush();
            zip.closeEntry();
            zip.putNextEntry(new java.util.zip.ZipEntry("3-car-now.txt"));
            writeCarNow(out, stamp);
            out.flush();
            zip.closeEntry();
            for (File shot : BlackBox.shots()) {
                InputStream in;
                try { in = new java.io.FileInputStream(shot); } catch (IOException gone) { continue; }
                try {
                    zip.putNextEntry(new java.util.zip.ZipEntry(shot.getName()));
                    copy(in, out);
                    out.flush();
                    zip.closeEntry();
                } finally { in.close(); }
            }
            zip.putNextEntry(new java.util.zip.ZipEntry("1-summary.txt"));
            out.write(("K8 ccNC 진단 로그 " + stamp + "\n블랙박스 " + BlackBox.state()
                + " · 묶는 데 " + (SystemClock.elapsedRealtime() - began) + "ms\n").getBytes("UTF-8"));
            section(out, "theme version", new String[] {"dumpsys", "package", "io.github.k8home"}, "versionName");
            section(out, "split version", new String[] {"dumpsys", "package", "kr.blackr.customsplit"}, "versionName");
            // 1.0.159: "분할이 안 나온다" 제보를 로그만으로 가를 수 있게 — 테마 설치 때 HMG 분할을 넣은 결과 그대로
            section(out, "HMG split install", new String[] {"cat", "/data/nemesis/logs/k8home.keys/hmg-split.txt"}, null);
            out.write(("\n" + sum.text()).getBytes("UTF-8"));
            out.flush();
            zip.closeEntry();
            zip.finish();
            out.flush();
            raw.getFD().sync();   // 바로 뽑아도 파일이 다 써져 있게
        } finally {
            raw.close();
        }
    }

    private static void writeCarNow(OutputStream out, String stamp) throws Exception {
        out.write(("K8 ccNC 차 기록(저장한 순간의 1~2분) " + stamp + "\n").getBytes("UTF-8"));
        section(out, "mounts", new String[] {"cat", "/proc/mounts"}, null);
        section(out, "focus", new String[] {"dumpsys", "window", "windows"}, "mCurrentFocus");
        // logcat 은 몇 분이면 밀려나니, 그때 상태도 같이 남긴다(검수). 개인정보(주소·기기 이름)는 없다.
        section(out, "theme services", new String[] {"dumpsys", "activity", "services", "io.github.k8home"}, null);
        section(out, "bt cover files", new String[] {"ls", "-la", "/mnt/bt_cover_art/0", "/mnt/bt_cover_art/1"}, null);
        section(out, "streaming cover cache", new String[] {"ls", "-la", STREAM_COVER_DIR}, null);
        section(out, "streaming db files", new String[] {"ls", "-la",
            "/securedata/com.daudio.app.musicstreaming",
            "/data/data/com.daudio.app.musicstreaming/databases"}, null);
        section(out, "theme switches", new String[] {"cat", "/data/data/io.github.k8home/shared_prefs/theme.xml"}, null);
        section(out, "projection", new String[] {"cat", "/data/data/io.github.k8home/shared_prefs/projection.xml"}, null);
        writeLogcat(out);
        appendFile(out, "helper keys.log", new File(LOG));
        appendFile(out, "usb copier.err", new File("/data/nemesis/logs/k8home.keys/copier.err"));
    }

    private static final long LOGCAT_WAIT_MS = 10000L, LOGCAT_MASK_MS = 20000L, LOGCAT_MAX = 4L * 1024 * 1024;

    /**
     * 1.0.157: 차 전체 기록을 먼저 파일로 빨리 뜬 뒤 가린다. 예전처럼 가리면서 읽으면 그 사이 순정이 새 줄을 계속 써서 끝이
     * 도망갔다. 뜨는 시간·가리는 시간·크기 모두 끝을 정해 두고, 넘치면 오래된 쪽을 버린다(최근 것이 중요).
     */
    private static void writeLogcat(OutputStream out) throws Exception {
        out.write("\n===== logcat main+system =====\n".getBytes("UTF-8"));
        File tmp = new File(new File(LOG).getParentFile(), "logcat.tmp");   // 가리기 전 원본: 도우미 전용 폴더에만 두고 바로 지운다
        tmp.delete();
        Process p = null;
        long began = SystemClock.elapsedRealtime();
        try {
            // 뜨는 1~2초만 보통 순서로: 자식은 띄운 스레드의 순서를 물려받는다. 밀리면 오래된 줄부터라 정작 최근 줄이 빠진다.
            try { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_DEFAULT); } catch (RuntimeException ignored) { }
            try {
                p = new ProcessBuilder("logcat", "-d", "-v", "time", "-b", "main", "-b", "system", "-f", tmp.getPath())
                    .redirectErrorStream(true).start();
            } finally {
                try { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND - 1); } catch (RuntimeException ignored) { }
            }
            p.getOutputStream().close();
            boolean ended = false;
            while (!ended && SystemClock.elapsedRealtime() - began < LOGCAT_WAIT_MS && tmp.length() < LOGCAT_MAX * 2) {
                try { p.exitValue(); ended = true; } catch (IllegalThreadStateException running) { Thread.sleep(50L); }
            }
            closeProcess(p);
            p = null;
            HelperFiles.chmod(tmp, 0600);
            long size = tmp.length(), read = SystemClock.elapsedRealtime() - began;
            if (size == 0) { out.write("(기록을 받지 못했습니다)\n".getBytes("UTF-8")); return; }
            java.io.RandomAccessFile at = new java.io.RandomAccessFile(tmp, "r");
            try {
                if (size > LOGCAT_MAX) at.seek(size - LOGCAT_MAX);
                InputStream in = new java.io.FileInputStream(at.getFD());
                boolean all = copyMasked(in, out, null, SystemClock.elapsedRealtime() + LOGCAT_MASK_MS);
                out.write(("(전체 " + size / 1024 + "KB, 뜨는 데 " + read + "ms" + (ended ? "" : ", 중간에 멈춤")
                    + (size > LOGCAT_MAX ? ", 앞부분 생략" : "") + (all ? "" : ", 시간이 넘어 뒷부분 생략") + ")\n").getBytes("UTF-8"));
            } finally { at.close(); }
        } finally {
            closeProcess(p);
            tmp.delete();
        }
    }

    private static void appendFile(OutputStream out, String title, File f) throws IOException {
        if (!f.isFile() || f.length() == 0) return;
        out.write(("\n===== " + title + " =====\n").getBytes("UTF-8"));
        InputStream in = new java.io.FileInputStream(f);
        try { copyMasked(in, out, null, Long.MAX_VALUE); } finally { in.close(); }
    }

    /** 줄마다 개인정보를 가려 쓴다. grep 이 있으면 그 글자가 든 줄만. */
    private static boolean copyMasked(InputStream in, OutputStream out, String grep, long until) throws IOException {
        BufferedReader r = new BufferedReader(new java.io.InputStreamReader(in, "UTF-8"), 32768);
        int n = 0;
        for (String line; (line = r.readLine()) != null; ) {
            if ((++n & 255) == 0 && SystemClock.elapsedRealtime() > until) return false;
            if (grep != null) {
                if (!line.contains(grep)) continue;
                line = line.trim();
            }
            out.write(LogMask.mask(line).getBytes("UTF-8"));
            out.write('\n');
        }
        return true;
    }

    private static final long SECTION_TIMEOUT_MS = 2500L;

    /** 명령 출력을 쓴다. grep 이 있으면 그 글자가 든 줄만. Android 4.4 행 걸림 방지를 위해 타임아웃을 둔다. */
    static void section(OutputStream out, String title, String[] cmd, String grep) throws Exception {
        sectionTimeout(out, title, cmd, grep, SECTION_TIMEOUT_MS);
    }

    static void sectionTimeout(OutputStream out, String title, String[] cmd, final String grep, long timeoutMs) throws Exception {
        out.write(("\n===== " + title + " =====\n").getBytes("UTF-8"));
        final Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        try { p.getOutputStream().close(); } catch (IOException ignored) { }
        final boolean[] timedOut = new boolean[1];
        final Object doneLock = new Object();
        final boolean[] finished = new boolean[1];
        Thread watchdog = new Thread(new Runnable() {
            @Override public void run() {
                synchronized (doneLock) {
                    if (!finished[0]) {
                        try { doneLock.wait(timeoutMs); } catch (InterruptedException ignored) { }
                    }
                    if (!finished[0]) {
                        timedOut[0] = true;
                        closeProcess(p);
                    }
                }
            }
        }, "k8home-sec-wd");
        watchdog.setDaemon(true);
        watchdog.start();
        InputStream in = p.getInputStream();
        try {
            copyMasked(in, out, grep, SystemClock.elapsedRealtime() + timeoutMs);
        } catch (IOException e) {
            if (!timedOut[0]) throw e;
        } finally {
            synchronized (doneLock) {
                finished[0] = true;
                doneLock.notifyAll();
            }
            try { in.close(); } catch (IOException ignored) { }
            closeProcess(p);
        }
        if (timedOut[0]) {
            out.write(("(시간 초과: " + timeoutMs + "ms)\n").getBytes("UTF-8"));
        }
    }

    /** 끝난(또는 끝낼) 프로세스의 세 파이프를 모두 닫는다. 4.4 는 destroy 를 안 부르면 입력·오류 파이프가 남는다. */
    static void closeProcess(Process p) {
        if (p == null) return;
        try { p.getOutputStream().close(); } catch (Exception ignored) { }
        try { p.getInputStream().close(); } catch (Exception ignored) { }
        try { p.getErrorStream().close(); } catch (Exception ignored) { }
        try { p.destroy(); } catch (Exception ignored) { }
    }

    /**
     * 받은 소켓 닫기. 안드로이드 4.4 의 LocalServerSocket.accept 는 받은 소켓의 mFdCreatedInternally 를 켜지 않아
     * LocalSocket.close() 가 핸들을 닫지 않는다(5.0 에서 고쳐짐). 그래서 요청마다 하나씩 새어 12분 만에
     * "Too many open files" 로 죽었다(실차 2026-12-01 23:00). close 뒤에도 핸들이 살아 있으면 직접 닫는다.
     */
    static void closeClient(LocalSocket client) {
        if (client == null) return;
        java.io.FileDescriptor fd = null;
        try { fd = client.getFileDescriptor(); } catch (Exception ignored) { }
        try { client.close(); } catch (Exception ignored) { }
        if (fd == null || !fd.valid()) return;   // 플랫폼이 닫았으면 무효(-1)가 된다: 두 번 닫지 않는다
        try {
            Class<?> libcore = Class.forName("libcore.io.Libcore");
            Object os = libcore.getField("os").get(null);
            os.getClass().getMethod("close", java.io.FileDescriptor.class).invoke(os, fd);
        } catch (Exception e) {
            if (!closeWarned) { closeWarned = true; log("client fd close: " + e); }
        }
    }

    private static boolean closeWarned;

    static void copy(InputStream in, OutputStream out) throws IOException {
        byte[] buf = new byte[16384];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
    }

    /**
     * 테마를 업데이트하면 NEMESIS 가 새 도우미를 띄우지만 앞 도우미는 살아서 소켓을 쥐고 있어, 새 도우미가 60초씩 실패를 되풀이하고
     * 그 사이 버튼이 한 번 먹통이 됐다(실차 2026-11-23). 내 dex 파일이 바뀌면(업데이트) 스스로 끝낸다.
     * ZIP_TIME 고정 + 동일 길이 업데이트도 놓치지 않도록 5회마다(10초) CRC32 도 비교한다.
     */
    private static void watchOwnDex() {
        String cp = System.getenv("CLASSPATH");
        if (cp == null || cp.isEmpty()) return;
        final File dex = new File(cp.split(":")[0]);
        final long stamp = dex.lastModified(), size = dex.length(), hash = crc32(dex);
        Thread watcher = new Thread(new Runnable() {
            @Override public void run() {
                int tick = 0;
                while (true) {
                    try { Thread.sleep(2000); } catch (InterruptedException ignored) { }
                    tick++;
                    boolean changed = !dex.exists() || dex.lastModified() != stamp || dex.length() != size;
                    if (!changed && hash >= 0 && tick % 15 == 0) {
                        long cur = crc32(dex);
                        if (cur >= 0 && cur != hash) changed = true;
                    }
                    if (changed) {
                        log("dex replaced, exiting for the new helper");
                        System.exit(0);
                    }
                }
            }
        }, "dex-watch");
        watcher.setDaemon(true);
        watcher.start();
    }

    static long crc32(File file) {
        java.util.zip.CRC32 crc = new java.util.zip.CRC32();
        java.io.FileInputStream in = null;
        try {
            in = new java.io.FileInputStream(file);
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) crc.update(buf, 0, n);
            return crc.getValue();
        } catch (IOException e) {
            return -1L;
        } finally {
            if (in != null) {
                try { in.close(); } catch (IOException ignored) { }
            }
        }
    }

    private static final Object LOG_LOCK = new Object();
    private static final SimpleDateFormat LOG_FMT = new SimpleDateFormat("MM-dd HH:mm:ss", Locale.US);

    static void log(String msg) {
        synchronized (LOG_LOCK) {
            String line = LOG_FMT.format(new Date()) + " " + msg;
            System.out.println(line);
            // keys.log 는 adb 셸이 못 읽는다(실차 Permission denied). 같은 줄을 logcat 에도 남겨 `logcat -s K8KeyHelper` 로 본다.
            try { android.util.Log.i("K8KeyHelper", msg); } catch (Throwable ignored) { }
            try {
                File f = new File(LOG);
                if (f.length() > LOG_LIMIT) f.renameTo(new File(LOG + ".1"));
                FileWriter w = new FileWriter(f, true);
                try {
                    w.write(line + "\n");
                } finally {
                    w.close();
                }
            } catch (IOException ignored) {
            }
        }
    }
}
