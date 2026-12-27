package io.github.k8home.helper;

import java.io.BufferedReader;
import java.io.IOException;
import java.util.Calendar;

/**
 * 순정 내비 로그에서 두 가지를 읽는다(1.0.7, 읽기만).
 *
 * 1) 지도 주야간: ExFW "NimoExSLScreen::onDayNig … screen daynight Changed|Change skip, screenId(1) daynight(1|2), mapTheme(..)".
 *    daynight(1) = 주간 지도, (2) = 야간 지도(K8 실차 로그 12-01·12-03: 22시 2, 15시 1, 15:15:20 2 → 15:15:53 1).
 *    테마가 계기 조도(ILLUMINATE)만 따르면 해 뜬 직후처럼 둘이 다를 때 지도는 주간인데 하단바는 야간이 된다(EV6 제보).
 * 2) EV 도착 배터리: Navi "[NEngRG][P][TBT][Items] typ:0 N rd:<m> sd:.. rt:<분> ico:103 … soc:<%> …".
 *    ico:103 이 목적지 항목, soc 는 도착 때 남을 배터리(0~100). 전기차가 아니면 soc:255(K8 로그 전부).
 *
 * 답: "ok <주야간 0|1|-1> <soc 0~100|-1> <남은 분|-1> <남은 m|-1>" (MediaKeys 응답 버퍼 64바이트 안).
 * 3) 1.0.43 다음 회전(홈 지도 카드 회전 안내): queryTbt() / 도우미 명령 "navtbt".
 * 테마가 물을 때만 logcat 을 띄우고, IDLE_STOP_MS 동안 안 물으면 끈다.
 */
final class NaviInfoWatch {
    static final long IDLE_STOP_MS = 90000L;
    /** 목적지 배터리 줄은 이 안에 찍힌 것만 쓴다(길안내가 끝난 뒤 옛 값을 보이지 않게). */
    static final long SOC_FRESH_MS = 10000L;

    private static final Object LOCK = new Object();
    private static boolean running;
    private static int gen;
    private static long lastQueryAt;
    private static Process proc;

    private static int mapNight = -1;
    private static int soc = -1, minutes = -1, meters = -1;
    private static long destAt;   // 목적지 줄이 찍힌 벽시계(ms)
    /*
     * 1.0.111: 순정 내비 목적지 좌표·경유지 수·전체 경로 길이·재탐색 세대(읽기만).
     *  - CoNA: "routePointMarkers ... dest(<lon*360000>:<lat*360000>) waypoint.size(<n>)"
     *  - ExSL: "setAllRoutePointMarkers ... _destCoord(<lon*360000>,<lat*360000>), size(<n>)"
     *  - Navi: "[NEngRG][P][RemainDistance] [0 rd:<m>]" (실시간 남은 전체 거리)
     *  - CoNA/ExSL: "m_byTotalDistance : <m>", "[MakeRawLvRouteInfo] ... Distance(<m>)", "totalDist [<m>]"
     */
    private static int routeDestLon360k, routeDestLat360k, routeWaypoints;
    private static int routeRemainMeters = -1, routeCalcMeters = -1;
    private static int routeEpoch;
    private static long routeDestAt, routeRemainAt, routeCalcAt, routeEpochAt;
    // 1.0.182: 타차종 진단용 내비·연료 로그 수신 통계(원문·좌표 미저장).
    private static int cntDayNight, cntTbt, cntCluster, cntLane, cntCam, cntSafe, cntTrap, cntDest, cntRemain, cntReroute, cntFuel, cntCurLink;
    private static long lastAnyNaviAt;
    static final long ROUTE_DEST_TTL_MS = 6L * 3600L * 1000L;
    static final long ROUTE_REMAIN_FRESH_MS = 15000L;
    // 1.0.144: 순정 맵매칭 현재 영구 도로 번호(CoNA "[RG][MM] P_id[<id>], P_dir[<0|1>]"). 약 3.5초마다 출력.
    private static int curLinkId = -1, curLinkDir = -1;
    private static long curLinkAt;
    static final long CUR_LINK_FRESH_MS = 10000L;

    /** 1.0.43: 다음 회전 줄은 이 안에 찍힌 것만 쓴다(길안내 중 약 1초마다 찍힘). */
    // 1.0.65: 순정 차선 안내는 회전이 아닌 교차로(직진)에도 찍힌다(교차로마다 한 번, 약 150~700 m 앞).
    // 회전과 묶지 않고 다음 차선 안내 교차로를 지날 때까지 보낸다(순정 내비처럼 지도 아래).
    private static final java.util.regex.Pattern LANE = java.util.regex.Pattern.compile(
        "\\[lane:0 level:0 vari:[0-9]+ over:[0-9]+ skip:0((?: dir:[0-9]+ idx:[0-9]+ valid:[123]){1,6})\\]");   // vari:1 도 있음(실차 포항)
    /** 차선의 방향 하나: valid 2 = 추천, 1 = 경로에 맞음(직진 교차로의 직진 차로 등), 3 = 경로 아님. */
    private static final java.util.regex.Pattern ANY_DIR = java.util.regex.Pattern.compile(
        " dir:([0-9]+) idx:[0-9]+ valid:([123])");
    private static long laneAt;
    private static int laneRd, laneTurnRd = -2, laneTurnIco = -1, laneLastMeters = -1;
    /** 차선별 "ico+valid" 쌍(쉼표로 차선 구분). 예 "1353,01,01,0302" = 1차선 좌·U턴(경로 아님), 2·3차선 직진(경로), 4차선 직진·우회전(추천). */
    private static String lanes = "";

    private static void readLanes(String line, long at) {
        if (at < laneAt) return;
        laneAt = at;
        lanes = "";
        laneTurnRd = -2;
        laneLastMeters = -1;
        int start = line.indexOf("[NEngRG][P][Lane][");
        int pos = line.indexOf("[lane:", Math.max(0, start));
        if (start < 0 || pos < 0 || line.length() > 3000 || !line.endsWith("] RHD:0")) return;
        int rd = field(line, start, "rd:");
        if (rd <= 0) return;
        StringBuilder out = new StringBuilder();
        int n = 0;
        boolean route = false;
        java.util.regex.Matcher m = LANE.matcher(line);
        while (pos < line.length() - 6) {
            if (n >= 8 || !m.region(pos, line.length()).lookingAt()) return;
            if (n > 0) out.append(',');
            java.util.regex.Matcher any = ANY_DIR.matcher(m.group(1));
            while (any.find()) {
                int d = laneTurn(intAt(any.group(1), 0, ' '));
                char v = any.group(2).charAt(0);
                if (v != '3') route = true;
                if (d >= 0) out.append((char) ('0' + d)).append(v);
            }
            n++;
            pos = m.end();
        }
        if (pos != line.length() - 6 || n < 2 || !route) return;
        laneRd = rd;
        lanes = out.toString();
        // 읽는 순간의 회전에 묶는다(다음 조회 때 묶으면 그 사이 회전이 바뀌어 엉뚱한 회전에 붙음, 에뮬레이터 8-destination)
        if (tbtAt > 0 && tbtRd > 0 && Math.abs(at - tbtAt) <= TBT_FRESH_MS) {
            laneTurnRd = tbtRd;
            laneTurnIco = tbtIco;
        } else if (clAt > 0 && clDist > 0 && Math.abs(at - clAt) <= TBT_FRESH_MS) {
            laneTurnRd = clDist;
            laneTurnIco = clIco;
        }
    }

    /** 순정 차선 dir → 순정 회전 ico(0 직진, 1 좌, 2 우, 3 왼쪽 방향, 4 오른쪽 방향, 5 U턴), 모르면 -1. */
    private static int laneTurn(int dir) {
        return dir == 0 ? 0 : dir == 9 ? 1 : dir == 3 ? 2 : dir == 11 ? 3 : dir == 1 ? 4 : dir == 6 ? 5 : -1;
    }

    /**
     * 남은 거리는 차선 줄이 찍힌 뒤 지금 회전까지 남은 m 가 준 만큼 줄여 어림한다(첫 응답 때 회전 m 를 기준으로 잡음).
     * 교차로를 15 m 지나면 끝. 회전 m 를 못 따라가면 15초만.
     */
    private static String lanePart(int ico, int meters, long turnAt, long now) {
        if (lanes.isEmpty() || now < laneAt || now - laneAt > 90000) return "";
        boolean fresh = meters > 0 && now - turnAt <= TBT_FRESH_MS;
        if (fresh && laneTurnRd == -2) {
            laneTurnRd = meters;
            laneTurnIco = ico;
        }
        int remain = -1;
        if (fresh && laneTurnRd >= 0 && (ico != laneTurnIco || meters > laneTurnRd + 30)) {
            int lastRemain = laneLastMeters >= 0 ? laneRd - (laneTurnRd - laneLastMeters) : -1;
            if (laneLastMeters >= 0 && laneLastMeters <= 80 && lastRemain > 15) {
                // 1.0.67: 회전을 막 지나 다음 회전으로 넘어감(재탐색 아님). 차선 교차로는 아직 앞이니 새 회전에 다시 묶는다
                // (실차 2026-12-17 19:19:41 좌회전 12 m 앞에서 243 m 앞 교차로 차선을 받았는데 회전이 바뀌어 버려짐).
                laneRd = lastRemain;
                laneTurnRd = meters;
                laneTurnIco = ico;
            } else {
                lanes = "";   // 회전이 바뀜(경로 재탐색 등): 옛 교차로 차선은 버린다
                return "";
            }
        }
        if (fresh && laneTurnRd >= 0) laneLastMeters = meters;
        if (fresh && laneTurnRd >= 0) {
            remain = laneRd - (laneTurnRd - meters);
            if (remain < -15) return "";
            if (remain < 0) remain = 0;
        } else if (now - laneAt > 15000) {
            return "";
        }
        return "\tC " + lanes + " " + remain;
    }

    static final long TBT_FRESH_MS = 5000L;
    private static int tbtIco = -1, tbtRd = -1;
    private static String tbtPn = "", tbtDn = "", tbtTn = "";
    private static long tbtAt;
    /** 그다음 회전(typ:1 2): 아이콘 + 구간 거리 sd(첫 회전 → 둘째 회전, 순정 ccNC 안내판 위 작은 줄). */
    private static int tbt2Ico = -1, tbt2Sd = -1;
    private static long tbt2At;
    /*
     * 1.0.57: 남은 회전 목록 전체(최대 5개, 홈 2D 지도 경로선용). 실차 한 묶음(2026-12-16):
     *   typ:0 1 rd:376 sd:1102 ico:2 dn:상공로 pn:우회전 angle:78 / typ:0 2 rd:466 sd:90 ico:1 dn:대해로91번길 … angle:211 / … / typ:0 5 … ico:103
     * 목록 줄은 경로가 바뀔 때 묶음으로만 찍혀, 회전을 지날 때("Guide end")마다 맨 앞을 뺀다. 답할 때 지금 회전(ico)과 맞춰 본다.
     * 실차 주행 로그 18건 대조 결과 angle 은 회전 지점 진입 방위의 정반대((진입 방위 + 180) % 360, 0 도 유효). 도우미는 원본 정수 그대로 넘긴다.
     */
    static final int LIST_MAX = 5;
    static final long LIST_FRESH_MS = 30L * 60L * 1000L;
    private static int[] listIco = new int[0], listSd = new int[0], listAngle = new int[0], listOutAngle = new int[0];
    private static String[] listDn = new String[0];
    private static long listAt;
    private static int buildNext;   // 묶음 안에서 다음에 올 번호(2..5), 0 이면 묶음 밖
    private static long buildAt;
    /*
     * 계기판으로 보내는 회전 정보(CoNA FrameCluster, 실차 2026-12-16): [TBT][Items] 줄은 경로가 바뀔 때만 찍혀
     * 몇 초 뒤 사라졌다. 계기판 줄은 길안내 내내 거리 단계가 바뀔 때마다 찍힌다.
     *  - "[PE02] TBT_DisplayType T, … TBT_DistanceTurnPoint D, TBT_Scale S, TBT_DistanceToTurnPoint F, …"
     *    S=0 → D m, S=1 → D.F km, 그 밖(15)은 거리 없음. T: 65 직진·IC, 66 오른쪽 방향, 67 우회전, 70 좌회전, 71 ico12,
     *    88·44 고가 진입, 91 지하차도, 113 목적지(400 m 안쪽은 13 = 방향은 목록 값 그대로), 2·8·9 회전 직후·안내 없음, 3 도착.
     *  - "sendTBTListTPData DisplayType1 : (T1), TBT Name : (방면), … DisplayType2 : (T2), …" = 지금 회전·그다음 회전.
     *  - "updateTurnData DisplayType : (T), TollGate : (..), Turn Name : (방면)".
     * (실차 로그 6개로 [TBT][Items] ico 와 맞춤: 67↔2, 70↔1, 66↔4, 65↔0, 88↔35, 91↔40, 113↔115, 71↔12.)
     */
    private static int clIco = -1, clDist = -1, clIco2 = -1, clDist2 = -1;
    private static String clName = "";
    private static long clAt;
    /** 회전 직후·안내 없음(2·8·9) 줄이 처음 온 때. 이게 CLUSTER_GAP_MS 넘게 이어지면 길안내가 끝난 것으로 본다. */
    private static long clGapAt;
    static final long CLUSTER_GAP_MS = 60000L;   // 회전 사이 빈 시간이 실차에서 25초까지 있었다. 길안내 끝은 테마가 순정 방송으로 바로 숨긴다
    private static int clGen = -1;
    private static long watchStartAt;
    /** 새 감시가 시작되고 이 안에 계기판 줄을 다시 못 보면(버퍼에도 없음) 옛 회전 정보는 버린다. */
    static final long CLUSTER_RECONFIRM_MS = 20000L;

    /*
     * 1.0.45: 과속단속·안전운행 경고(홈 지도 카드 회전 지시 바로 아래).
     * 1순위: I/ExSL CGuidanceData updateAlertMainCameraInfo / updateAlertMainSafeInfo (홈 앞·자유주행에서도 0.5~1.3초마다 1m 단위, 통과 즉시 해제).
     * 보조·과속 경보: I/CoNA [TrapInfo] (Nav_OverSpdAlam 1=과속 경보, Nav_CameraSafetyAlert/Nav_WarningZone) + D/ClusterService updateNaviWarnDist.
     */
    static final int ALERT_NONE = 0;
    static final int ALERT_SPEED_CAM = 1;       // 과속 단속 (고정·이동식, cameraType 100 / CamSafety 1)
    static final int ALERT_SIGNAL_SPEED = 2;    // 신호·과속 단속 (cameraType 6 / CamSafety 3)
    static final int ALERT_SCHOOL_CAM = 3;      // 어린이보호구역 단속 (cameraType 7 / CamSafety 6)
    static final int ALERT_NON_SPEED_CAM = 4;   // 비과속 단속 (cameraType 200 또는 SL=0 / NonSpdTrap>0)
    static final int ALERT_SCHOOL_ZONE = 5;     // 어린이 보호구역 (safeType 13 / CamSafety 53 / WarningZone 2)
    static final int ALERT_SPEED_BUMP = 6;      // 과속방지턱 (safeType 1 / CamSafety 59 / WarningZone 8)
    static final int ALERT_SAFETY_OTHER = 7;    // 기타 안전운행 주의 (기타 safeType>0 / WarningZone>0 / CurveWarning>0)
    static final long ALERT_FRESH_MS = 10000L;

    private static int camKind = ALERT_NONE, camLimit, camDist = -1;
    private static long camAt;
    private static int safeKind = ALERT_NONE, safeDist = -1;
    private static long safeAt;
    private static int trapKind = ALERT_NONE, trapLimit, trapOver;
    private static long trapAt;
    private static int trapGen = -1;
    private static int warnDist = -1;
    private static long warnDistAt;

    private NaviInfoWatch() {}

    /** 계기판 회전 코드 → [TBT][Items] ico 번호(테마 화살표용). 13 등 방향 없는 코드는 -1, 모르는 코드는 1000+코드. */
    static int clusterIco(int type) {
        switch (type) {
            case 65: return 0;
            case 66: return 4;
            case 67: return 2;
            case 70: return 1;
            case 71: return 12;
            case 44: case 88: return 35;
            case 91: return 40;
            case 113: return 115;
            case 0: case 2: case 3: case 8: case 9: case 13: return -1;
            default: return 1000 + type;
        }
    }

    /** "[PE02] …" 줄이면 {종류, 거리 m(없으면 -1)}, 아니면 null. */
    static int[] parseClusterTurn(String line) {
        if (line == null) return null;
        int i = line.indexOf("[PE02] TBT_DisplayType ");
        if (i < 0) return null;
        int type = intAt(line, i + 23, ',');
        int d = numAfter(line, i, "TBT_DistanceTurnPoint "), s = numAfter(line, i, "TBT_Scale ");
        int f = numAfter(line, i, "TBT_DistanceToTurnPoint ");
        if (type < 0) return null;
        int m = -1;
        if (s == 0 && d >= 0 && d < 65535) m = d;
        else if (s == 1 && d >= 0 && d < 1000) m = d * 1000 + (f >= 0 && f <= 9 ? f * 100 : 0);
        return new int[] { type, m };
    }

    /** "sendTBTListTPData …" 줄이면 {종류1, 종류2} + 이름, 아니면 null. */
    static Object[] parseClusterList(String line) {
        if (line == null) return null;
        int i = line.indexOf("sendTBTListTPData");
        if (i < 0) return null;
        int t1 = numAfter(line, i, "DisplayType1 : ("), t2 = numAfter(line, i, "DisplayType2 : (");
        if (t1 < 0) return null;
        return new Object[] { t1, t2, paren(line, i, "TBT Name : (") };
    }

    /** "updateTurnData …" 줄의 이름(없으면 ""), 아니면 null. */
    static String parseClusterName(String line) {
        if (line == null) return null;
        int i = line.indexOf("updateTurnData");
        return i < 0 ? null : paren(line, i, "Turn Name : (");
    }

    /** "NaviCluster.updateTBTSubInfo2C() …" 줄의 2번째 회전 거리(m, 없으면 -1). 해당 줄이 아니면 Integer.MIN_VALUE. */
    static int parseClusterSub2C(String line) {
        if (line == null) return Integer.MIN_VALUE;
        int i = line.indexOf("updateTBTSubInfo2C()");
        if (i < 0) return Integer.MIN_VALUE;
        int u = numAfter(line, i, "distToPoint2_unit: ");
        int f = numAfter(line, i, "distToPoint2_F: ");
        int d = numAfter(line, i, "distToPoint2_I: ");
        if (u == 0 && d >= 0 && d < 65535) return d;
        if (u == 1 && d >= 0 && d < 1000) return d * 1000 + (f >= 0 && f <= 9 ? f * 100 : 0);
        return -1;
    }

    /** "updateAlertMainCameraInfo : type[T] cameraType[CT] speedLimit[SL] remainDist[RD]" → {kind, limit, dist}, 아니면 null. */
    static int[] parseMainCamera(String line) {
        if (line == null) return null;
        int i = line.indexOf("updateAlertMainCameraInfo");
        if (i < 0) return null;
        int t = bracketNum(line, i, "type[");
        int ct = bracketNum(line, i, "cameraType[");
        int sl = bracketNum(line, i, "speedLimit[");
        int rd = bracketNum(line, i, "remainDist[");
        if (t < 0) return null;
        if (t != 0 || ct <= 0) return new int[] { ALERT_NONE, 0, -1 };
        int kind;
        if (ct == 100) kind = ALERT_SPEED_CAM;
        else if (ct == 6) kind = ALERT_SIGNAL_SPEED;
        else if (ct == 7) kind = ALERT_SCHOOL_CAM;
        else if (ct == 200 || sl <= 0) kind = ALERT_NON_SPEED_CAM;
        else kind = ALERT_SPEED_CAM;
        return new int[] { kind, Math.max(0, sl), Math.max(0, rd) };
    }

    /** "updateAlertMainSafeInfo : _type[T] safeType[ST] remainDist[RD]" → {kind, dist}, 아니면 null. */
    static int[] parseMainSafe(String line) {
        if (line == null) return null;
        int i = line.indexOf("updateAlertMainSafeInfo");
        if (i < 0) return null;
        int t = bracketNum(line, i, "_type[");
        int st = bracketNum(line, i, "safeType[");
        int rd = bracketNum(line, i, "remainDist[");
        if (t < 0) return null;
        if (t != 0 || st <= 0) return new int[] { ALERT_NONE, -1 };
        int kind = st == 13 ? ALERT_SCHOOL_ZONE : st == 1 ? ALERT_SPEED_BUMP : ALERT_SAFETY_OTHER;
        return new int[] { kind, Math.max(0, rd) };
    }

    /** "[TrapInfo] Nav_OverSpdAlam …" → {kind, limit, overSpeed(0|1)}, 아니면 null. */
    static int[] parseTrapInfo(String line) {
        if (line == null) return null;
        int i = line.indexOf("[TrapInfo] ");
        if (i < 0) return null;
        int overAlarm = numAfter(line, i, "Nav_OverSpdAlam ");
        int spdLimit = numAfter(line, i, "Nav_SpdLimit ");
        int nonSpd = numAfter(line, i, "Nav_NonSpdTrap ");
        int warnZone = numAfter(line, i, "Nav_WarningZone ");
        int curveWarn = numAfter(line, i, "Nav_CurveWarning ");
        int spdInfoType = numAfter(line, i, "Nav_SpdInfoType ");
        int camSafety = numAfter(line, i, "Nav_CameraSafetyAlert ");
        if (overAlarm < 0 || camSafety < 0) return null;
        int kind = ALERT_NONE;
        if (camSafety == 1) kind = ALERT_SPEED_CAM;
        else if (camSafety == 3) kind = (spdInfoType == 6 || spdLimit <= 0) ? ALERT_NON_SPEED_CAM : ALERT_SIGNAL_SPEED;
        else if (camSafety == 6) kind = ALERT_SCHOOL_CAM;
        else if (camSafety == 53 || warnZone == 2) kind = ALERT_SCHOOL_ZONE;
        else if (camSafety == 59 || warnZone == 8) kind = ALERT_SPEED_BUMP;
        else if (camSafety > 0 && camSafety < 50) kind = spdLimit > 0 ? ALERT_SPEED_CAM : ALERT_NON_SPEED_CAM;
        else if (nonSpd > 0) kind = ALERT_NON_SPEED_CAM;
        else if (camSafety >= 50 || warnZone > 0 || curveWarn > 0) kind = ALERT_SAFETY_OTHER;
        if (kind == ALERT_NONE) return new int[] { ALERT_NONE, 0, 0 };
        int limit = (kind == ALERT_SPEED_CAM || kind == ALERT_SIGNAL_SPEED || kind == ALERT_SCHOOL_CAM) && spdLimit > 0
            ? spdLimit : 0;
        int over = (overAlarm == 1 && limit > 0) ? 1 : 0;
        return new int[] { kind, limit, over };
    }

    /** "updateNaviWarnDist() warnDistOverDec: D warnDistUnderDec: F warnDistScale: S" → m(-1 해제), 아니면 Integer.MIN_VALUE. */
    static int parseWarnDist(String line) {
        if (line == null) return Integer.MIN_VALUE;
        int i = line.indexOf("updateNaviWarnDist() warnDistOverDec: ");
        if (i < 0) return Integer.MIN_VALUE;
        int d = numAfter(line, i, "warnDistOverDec: ");
        int f = numAfter(line, i, "warnDistUnderDec: ");
        int s = numAfter(line, i, "warnDistScale: ");
        if (s == 0 && d >= 0 && d < 65535) return d;
        if (s == 1 && d >= 0 && d < 1000) return d * 1000 + (f >= 0 && f <= 9 ? f * 100 : 0);
        return -1;
    }

    private static int bracketNum(String line, int from, String key) {
        int i = line.indexOf(key, from);
        return i < 0 ? -1 : intAt(line, i + key.length(), ']');
    }

    private static int numAfter(String line, int from, String key) {
        int i = line.indexOf(key, from);
        return i < 0 ? -1 : intAt(line, i + key.length(), ' ');
    }

    private static String paren(String line, int from, String key) {
        int i = line.indexOf(key, from);
        if (i < 0) return "";
        int s = i + key.length(), e = line.indexOf("), ", s);
        if (e < 0) e = line.lastIndexOf(')');
        if (e < s) return "";
        String v = line.substring(s, e).replace('\t', ' ').trim();
        return v.length() > 30 ? v.substring(0, 30) : v;
    }

    /**
     * 1.0.43: 홈 지도 카드 회전 안내. 순정 내비가 길안내 중 약 1초마다 찍는 남은 회전 목록의 첫 항목
     * "[NEngRG][P][TBT][Items] typ:1 1 rd:<m> … ico:<번호> … dn:<방면> pn:<안내/교차로> [tn:<시설>] rotExit:…"
     * (실차 2026-12-03·12-12: 지나가면 다음 항목으로 바뀌고 rd 가 줄어든다).
     * 답(UTF-8): "ok <ico> <rd> <지난 ms>\t<pn>\t<dn>\t<tn>\t<그다음 ico> <그다음 구간 m>" / 없으면 "none".
     * 그다음 회전이 없으면(목적지 직전 등) 마지막 칸은 "-1 -1".
     */
    static String queryTbt() {
        ensure();
        return answerTbt(System.currentTimeMillis());
    }

    /** queryTbt 의 답(감시는 띄우지 않음, PC 시험용으로 now 를 받는다). */
    static String answerTbt(long now) {
        synchronized (LOCK) {
            String tbtPart = null;
            long age = now - tbtAt;
            boolean items = tbtAt > 0 && tbtRd >= 0 && age >= -2000 && age <= TBT_FRESH_MS;
            if (items) {
                // 1.0.174(#28): [TBT][Items] 줄이 최대 5초간 머무는 사이 계기판(FrameCluster) 거리가 더 최신으로 줄어들었으면
                // 회전 이름·목록은 유지하되 거리·경과시간만 최신 계기판 값으로 맞춰 10~20m 지연 편차를 없앤다.
                int useRd = tbtRd;
                long useAge = Math.max(0L, age);
                boolean clConfirmed = clGen == gen || now - watchStartAt < CLUSTER_RECONFIRM_MS;
                boolean clGapExpired = clGapAt > 0 && now - clGapAt > CLUSTER_GAP_MS;
                if (clAt > tbtAt + 400L && clDist >= 0 && clDist <= tbtRd && clConfirmed && !clGapExpired
                        && now - clAt >= -2000L && now - clAt <= TBT_FRESH_MS
                        && (clIco < 0 || sameIco(clIco, tbtIco))) {
                    useRd = clDist;
                    useAge = Math.max(0L, now - clAt);
                }
                // 그다음 줄은 첫 줄 바로 뒤에 찍힌다: 같은 묶음(또는 바로 전 묶음, 읽는 사이 끼어든 경우)만 쓴다
                boolean second = tbt2At > 0 && tbt2At >= tbtAt - 1500 && tbt2Ico >= 0 && tbt2Sd >= 0;
                tbtPart = "ok " + tbtIco + " " + useRd + " " + useAge + "\t" + tbtPn + "\t" + tbtDn + "\t" + tbtTn
                    + "\t" + (second ? tbt2Ico + " " + tbt2Sd : "-1 -1");
            } else {
                // 목록 줄이 오래됐으면 계기판 줄(길안내 내내 찍힘)로. 감시가 끊겼다 다시 켜졌으면 다시 볼 때까지만 잠깐 믿는다.
                boolean confirmed = clGen == gen || now - watchStartAt < CLUSTER_RECONFIRM_MS;
                boolean gapExpired = clGapAt > 0 && now - clGapAt > CLUSTER_GAP_MS;
                if (clAt > 0 && clIco >= 0 && clDist >= 0 && confirmed && !gapExpired) {
                    tbtPart = "ok " + clIco + " " + clDist + " " + Math.max(0L, now - clAt) + "\t\t" + clName + "\t\t"
                        + (clIco2 >= 0 ? clIco2 + " " + clDist2 : "-1 -1");
                }
            }

            // 1.0.45: 과속단속·안전운행 경고 (1순위 ExSL 카메라 → 2순위 ExSL 안전주의 → 3순위 CoNA [TrapInfo] + ClusterService 거리)
            int aKind = ALERT_NONE, aLimit = 0, aDist = -1, aOver = 0;
            boolean camFresh = camAt > 0 && now - camAt >= -2000 && now - camAt <= ALERT_FRESH_MS;
            boolean safeFresh = safeAt > 0 && now - safeAt >= -2000 && now - safeAt <= ALERT_FRESH_MS;
            boolean trapConfirmed = trapAt > 0 && (trapGen == gen || now - watchStartAt < CLUSTER_RECONFIRM_MS);
            if (camFresh && camKind != ALERT_NONE) {
                aKind = camKind;
                aLimit = camLimit;
                aDist = camDist;
                if (aKind == ALERT_NON_SPEED_CAM && trapConfirmed && trapLimit > 0 && Math.abs(trapAt - camAt) <= 1500L) {
                    if (trapKind >= ALERT_SPEED_CAM && trapKind <= ALERT_SCHOOL_CAM) aKind = trapKind;
                    aLimit = trapLimit;
                }
                if (trapConfirmed && trapOver == 1 && aLimit > 0) aOver = 1;
            } else if (safeFresh && safeKind != ALERT_NONE) {
                aKind = safeKind;
                aDist = safeDist;
            } else if (trapConfirmed && trapKind != ALERT_NONE) {
                // ExSL 이 통과 직후 해제(ALERT_NONE)를 찍고 [TrapInfo] 해제가 0.3초 늦을 때 옛 단속이 되살아나지 않게 막는다
                long lastExslAt = Math.max(camAt, safeAt);
                boolean clearedByExsl = lastExslAt > trapAt && (now - lastExslAt) <= ALERT_FRESH_MS;
                if (!clearedByExsl) {
                    aKind = trapKind;
                    aLimit = trapLimit;
                    aDist = (warnDist >= 0 && warnDistAt >= trapAt - 2000L) ? warnDist : -1;
                    aOver = trapOver;
                }
            }

            String alertPart = aKind + " " + aLimit + " " + aDist + " " + aOver;
            String destPart = destPart(now);
            String linkPart = curLinkPart(now);
            if (tbtPart != null) {
                int curIco = items ? tbtIco : clIco;
                int nextIco = items ? (tbt2At > 0 && tbt2At >= tbtAt - 1500 ? tbt2Ico : -1) : clIco2;
                return tbtPart + "\t" + alertPart + "\t" + listPart(curIco, nextIco, now)
                    + lanePart(curIco, items ? tbtRd : clDist, items ? tbtAt : clAt, now)
                    + destPart + linkPart;
            }
            if (aKind != ALERT_NONE || !destPart.isEmpty() || !linkPart.isEmpty()) {
                return "ok -1 -1 0\t\t\t\t-1 -1\t" + alertPart + "\tL 0" + destPart + linkPart;
            }
            return "none";
        }
    }

    /** 목록 줄 하나(typ:0|1 N, N=1..5)면 {N, ico, sd, angle, outAngle} + dn, 아니면 null. */
    static Object[] parseListItem(String line) {
        if (line == null) return null;
        int items = line.indexOf("[TBT][Items] typ:");
        if (items < 0) return null;
        int t = items + "[TBT][Items] typ:".length();
        if (t + 3 >= line.length() || (line.charAt(t) != '0' && line.charAt(t) != '1') || line.charAt(t + 1) != ' ') return null;
        int n = intAt(line, t + 2, ' ');
        if (n < 1 || n > LIST_MAX) return null;
        int ico = field(line, items, "ico:"), sd = field(line, items, "sd:"), angle = field(line, items, "angle:");
        int outAngle = field(line, items, "poi:");
        if (outAngle < 0 || outAngle >= 360) outAngle = -1;
        if (ico < 0) return null;
        return new Object[] { n, ico, sd, angle, text(line, items, " dn:"), outAngle };
    }

    private static void feedListItem(String line, long now) {
        Object[] it = parseListItem(line);
        if (it == null) return;
        int n = (Integer) it[0];
        long at = lineWall(line, now);
        if (at <= 0) at = now;
        synchronized (LOCK) {
            int ic = (Integer) it[1], sd = (Integer) it[2], an = (Integer) it[3];
            String dnStr = (String) it[4];
            int oa = (Integer) it[5];
            if (n == 1) {
                if (at < buildAt - 1000) return;   // 늦게 읽은 옛 묶음
                buildAt = at;
                buildNext = 2;
                // 같은 첫 회전이 1초마다 반복 갱신될 때 1번과 2번 사이 틈에서 목록이 1개로 줄어 깜빡이지 않게 유지
                if (listIco.length >= 2 && listIco[0] == ic && listDn[0].equals(dnStr)) {
                    listSd[0] = sd;
                    listAngle[0] = an;
                    listOutAngle[0] = oa;
                    listAt = at;
                    return;
                }
                setList(new int[] {ic}, new int[] {sd}, new int[] {an}, new int[] {oa}, new String[] {dnStr}, 0, at);
                return;
            }
            if (n != buildNext || Math.abs(at - buildAt) > 1500) return;
            if (n <= listIco.length) {
                listIco[n - 1] = ic;
                listSd[n - 1] = sd;
                listAngle[n - 1] = an;
                listOutAngle[n - 1] = oa;
                listDn[n - 1] = dnStr;
                listAt = at;
            } else {
                if (listIco.length != n - 1) return;
                int[] ico = java.util.Arrays.copyOf(listIco, n), sdArr = java.util.Arrays.copyOf(listSd, n),
                    anArr = java.util.Arrays.copyOf(listAngle, n), oaArr = java.util.Arrays.copyOf(listOutAngle, n);
                String[] dn = java.util.Arrays.copyOf(listDn, n);
                ico[n - 1] = ic;
                sdArr[n - 1] = sd;
                anArr[n - 1] = an;
                oaArr[n - 1] = oa;
                dn[n - 1] = dnStr;
                setList(ico, sdArr, anArr, oaArr, dn, 0, at);
            }
            buildNext = n < LIST_MAX ? n + 1 : 0;
        }
    }

    private static boolean isDest(int ico) { return ico == 103 || ico == 115; }

    private static boolean sameIco(int a, int b) { return a == b || (isDest(a) && isDest(b)); }

    /** LOCK 안에서: from 번째부터 남긴 목록으로 바꾼다. */
    private static void setList(int[] ico, int[] sd, int[] angle, int[] outAngle, String[] dn, int from, long at) {
        int len = Math.max(0, ico.length - from);
        listIco = java.util.Arrays.copyOfRange(ico, from, from + len);
        listSd = java.util.Arrays.copyOfRange(sd, from, from + len);
        listAngle = java.util.Arrays.copyOfRange(angle, from, from + len);
        listOutAngle = java.util.Arrays.copyOfRange(outAngle, from, from + len);
        listDn = java.util.Arrays.copyOfRange(dn, from, from + len);
        listAt = at;
    }

    /**
     * LOCK 안에서: "L <개수>[;<ico>,<sd>,<angle>,<dn>,<outAngle>]…" — 지금 회전(curIco)과 맞는 항목부터(앞 2개까지 건너뛸 수 있음).
     * 맞는 항목이 없거나 목록이 오래됐으면 "L 0"(앱은 예전처럼 첫 회전·그다음 회전만 쓴다).
     */
    static String listPart(int curIco, int nextIco, long now) {
        if (listIco.length == 0 || curIco < 0 || now - listAt > LIST_FRESH_MS || now - listAt < -2000) return "L 0";
        int start = -1;
        for (int j = 0; j < Math.min(3, listIco.length); j++) {
            if (!sameIco(listIco[j], curIco)) continue;
            // 그다음 회전도 알면 같아야 한다("Guide end" 가 두 번 찍혀 한 칸 밀린 목록을 쓰지 않게)
            if (nextIco >= 0 && j + 1 < listIco.length && !sameIco(listIco[j + 1], nextIco)) continue;
            start = j;
            break;
        }
        if (start < 0) return "L 0";
        StringBuilder b = new StringBuilder("L ").append(listIco.length - start);
        for (int j = start; j < listIco.length; j++) {
            String dn = listDn[j] == null ? "" : listDn[j].replace(';', ' ').replace(',', ' ').replace('\t', ' ');
            b.append(';').append(listIco[j]).append(',').append(listSd[j]).append(',').append(listAngle[j])
                .append(',').append(dn).append(',').append(j < listOutAngle.length ? listOutAngle[j] : -1);
        }
        return b.toString();
    }

    /** 남은 회전 목록 첫 항목(typ:0 1 또는 typ:1 1)이면 {ico, rd} + 글자 {pn, dn, tn}, 아니면 null. */
    static Object[] parseNextTurn(String line) {
        if (line == null) return null;
        int items = line.indexOf("[TBT][Items] typ:1 1 ");
        if (items < 0) items = line.indexOf("[TBT][Items] typ:0 1 ");
        if (items < 0) return null;
        int rd = field(line, items, "rd:");
        int ico = field(line, items, "ico:");
        if (rd < 0 || ico < 0) return null;
        return new Object[] { ico, rd, text(line, items, " pn:"), text(line, items, " dn:"), text(line, items, " tn:") };
    }

    /** 남은 회전 목록 둘째 항목(typ:0 2 또는 typ:1 2)이면 {ico, sd(첫 회전에서 이 회전까지 m)}, 아니면 null. */
    static int[] parseSecondTurn(String line) {
        if (line == null) return null;
        int items = line.indexOf("[TBT][Items] typ:1 2 ");
        if (items < 0) items = line.indexOf("[TBT][Items] typ:0 2 ");
        if (items < 0) return null;
        int sd = field(line, items, "sd:");
        int ico = field(line, items, "ico:");
        if (sd < 0 || ico < 0) return null;
        return new int[] { ico, sd };
    }

    /** " key:" 뒤 글자(다음 " 영문key:" 앞까지, 탭·줄바꿈 없음, 30자까지). 없으면 "". */
    private static String text(String line, int from, String key) {
        int i = line.indexOf(key, from);
        if (i < 0) return "";
        int start = i + key.length(), end = line.length();
        for (int j = start; j < line.length(); j++) {
            if (line.charAt(j) != ' ') continue;
            int k = j + 1;
            while (k < line.length() && ((line.charAt(k) >= 'a' && line.charAt(k) <= 'z')
                    || (line.charAt(k) >= 'A' && line.charAt(k) <= 'Z'))) k++;
            if (k > j + 1 && k < line.length() && line.charAt(k) == ':') { end = j; break; }
        }
        String v = line.substring(start, end).replace('\t', ' ').replace('\r', ' ').replace('\n', ' ').trim();
        return v.length() > 30 ? v.substring(0, 30) : v;
    }

    static String query() {
        ensure();
        synchronized (LOCK) {
            boolean fresh = destAt > 0 && Math.abs(System.currentTimeMillis() - destAt) <= SOC_FRESH_MS;
            return "ok " + mapNight + " " + (fresh ? soc : -1) + " " + (fresh ? minutes : -1) + " " + (fresh ? meters : -1);
        }
    }

    // ---- 줄 해석(안드로이드 의존 없음, PC 시험용) ----

    /** ExFW 지도 주야간 줄이면 1(야간)/0(주간), 아니면 -1. */
    static int parseDayNight(String line) {
        if (line == null || line.indexOf("screen daynight Change") < 0) return -1;
        int i = line.indexOf(" daynight(");
        if (i < 0) return -1;
        int v = intAt(line, i + 10, ')');
        return v == 2 ? 1 : v == 1 ? 0 : -1;
    }

    /** TBT 목적지(ico:103, typ:0) 줄이면 {soc, 분, m}(없는 값 -1, soc 는 0~100 만), 아니면 null. */
    static int[] parseDestination(String line) {
        if (line == null) return null;
        int items = line.indexOf("[TBT][Items]");
        if (items < 0) return null;
        if (field(line, items, "typ:") != 0) return null;
        if (field(line, items, "ico:") != 103) return null;
        int s = field(line, items, "soc:");
        int rt = field(line, items, "rt:");
        int rd = field(line, items, "rd:");
        return new int[] { s >= 0 && s <= 100 ? s : -1, rt >= 0 && rt <= 10080 ? rt : -1, rd };
    }

    /** "MM-dd HH:mm:ss.SSS" 로 시작하는 logcat -v time 줄의 벽시계(ms). 못 읽으면 0. */
    static long lineWall(String line, long now) {
        if (line == null || line.length() < 18 || line.charAt(2) != '-' || line.charAt(5) != ' ') return 0;
        try {
            Calendar c = Calendar.getInstance();
            c.setTimeInMillis(now);
            int year = c.get(Calendar.YEAR);
            c.clear();
            c.set(year, Integer.parseInt(line.substring(0, 2)) - 1, Integer.parseInt(line.substring(3, 5)),
                Integer.parseInt(line.substring(6, 8)), Integer.parseInt(line.substring(9, 11)),
                Integer.parseInt(line.substring(12, 14)));
            long t = c.getTimeInMillis() + Integer.parseInt(line.substring(15, 18));
            if (t - now > 86400000L) {   // 12-31 줄을 1-1 에 읽음
                c.add(Calendar.YEAR, -1);
                t = c.getTimeInMillis() + Integer.parseInt(line.substring(15, 18));
            }
            return t;
        } catch (RuntimeException bad) {
            return 0;
        }
    }

    /** " key:<숫자>" 값(from 뒤에서 낱말 경계로 찾음). 없으면 -1. */
    private static int field(String line, int from, String key) {
        int i = from;
        while (true) {
            i = line.indexOf(key, i);
            if (i < 0) return -1;
            if (i == 0 || line.charAt(i - 1) == ' ') return intAt(line, i + key.length(), ' ');
            i += key.length();
        }
    }

    private static int intAt(String s, int start, char end) {
        long v = 0;
        int i = start;
        for (; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch < '0' || ch > '9') break;
            v = v * 10 + (ch - '0');
            if (v > Integer.MAX_VALUE) return -1;
        }
        if (i == start) return -1;
        if (i < s.length() && s.charAt(i) != end && end != ' ') return -1;
        return (int) v;
    }

    /**
     * LOCK 안에서: "\tD <lon360k> <lat360k> <waypoints> <totalMeters> <routeEpoch>" (없으면 "").
     * totalMeters 는 실시간 남은 거리([RemainDistance] → ico:103 rd → 경로 계산 총거리) 순으로 고른다.
     */
    private static String destPart(long now) {
        if (routeDestLon360k <= 0 || routeDestLat360k <= 0) return "";
        if (routeDestAt > 0 && (now - routeDestAt > ROUTE_DEST_TTL_MS || now - routeDestAt < -60000L)) return "";
        int dist = -1;
        if (routeRemainMeters > 0 && routeRemainAt > 0 && now - routeRemainAt <= ROUTE_REMAIN_FRESH_MS && now - routeRemainAt >= -2000L) {
            dist = routeRemainMeters;
        } else if (meters > 0 && destAt > 0 && now - destAt <= SOC_FRESH_MS && now - destAt >= -2000L) {
            dist = meters;
        } else if (routeCalcMeters > 0 && routeCalcAt > 0 && now - routeCalcAt <= ROUTE_DEST_TTL_MS) {
            dist = routeCalcMeters;
        }
        return "\tD " + routeDestLon360k + " " + routeDestLat360k + " " + routeWaypoints + " " + dist + " " + routeEpoch;
    }

    /** LOCK 안에서: "\tP <linkId> <dir>" (신선한 순정 맵매칭 영구 도로 번호가 없으면 ""). */
    private static String curLinkPart(long now) {
        if (curLinkId <= 0 || curLinkAt <= 0) return "";
        long age = now - curLinkAt;
        if (age > CUR_LINK_FRESH_MS || age < -2000L) return "";
        return "\tP " + curLinkId + " " + curLinkDir;
    }

    /** CoNA "[RG][MM] P_id[<id>], P_dir[<dir>]" 줄이면 {linkId, dir(0|1|-1)}, 아니면 null. */
    static int[] parseCurrentLink(String line) {
        if (line == null || line.indexOf("[RG][MM]") < 0) return null;
        int i = line.indexOf("P_id[");
        if (i < 0) return null;
        int id = intAt(line, i + 5, ']');
        if (id <= 0) return null;
        int dir = -1;
        int d = line.indexOf("P_dir[", i + 5);
        if (d >= 0) {
            int v = intAt(line, d + 6, ']');
            if (v == 0 || v == 1) dir = v;
        }
        return new int[] { id, dir };
    }

    /**
     * 1.0.111: "routePointMarkers ... dest(lon:lat) waypoint.size(n)" 또는
     * "setAllRoutePointMarkers ... _destCoord(lon,lat), size(n)" → {lon360k, lat360k, waypoints}, 아니면 null.
     * dest(0:0) 은 목적지 해제 신호({0, 0, 0}). 한국 범위(경도 122~133.5°, 위도 31.5~40.5°) 밖 값은 무시.
     */
    static int[] parseRoutePointMarkers(String line) {
        if (line == null) return null;
        int i = line.indexOf("routePointMarkers");
        if (i >= 0) {
            int d = line.indexOf("dest(", i);
            if (d < 0) return null;
            int s = d + 5;
            int colon = line.indexOf(':', s);
            int close = colon > s ? line.indexOf(')', colon + 1) : -1;
            if (close < 0) return null;
            int lon = intAt(line, s, ':');
            int lat = intAt(line, colon + 1, ')');
            int wp = 0;
            int wi = line.indexOf("waypoint.size(", close);
            if (wi >= 0) {
                int v = intAt(line, wi + 14, ')');
                if (v >= 0 && v <= 50) wp = v;
            }
            return validDestTriple(lon, lat, wp);
        }
        i = line.indexOf("setAllRoutePointMarkers");
        if (i >= 0) {
            int d = line.indexOf("_destCoord(", i);
            if (d < 0) return null;
            int s = d + 11;
            int comma = line.indexOf(',', s);
            int close = comma > s ? line.indexOf(')', comma + 1) : -1;
            if (close < 0) return null;
            int lon = intAt(line, s, ',');
            int lat = intAt(line, comma + 1, ')');
            int wp = 0;
            int wi = line.indexOf(", size(", close);
            if (wi >= 0) {
                int v = intAt(line, wi + 7, ')');
                if (v >= 0 && v <= 50) wp = v;
            }
            return validDestTriple(lon, lat, wp);
        }
        return null;
    }

    private static int[] validDestTriple(int lon, int lat, int wp) {
        if (lon == 0 && lat == 0) return new int[] { 0, 0, 0 };
        if (lon < 43920000 || lon > 48060000 || lat < 11340000 || lat > 14580000) return null;
        return new int[] { lon, lat, wp };
    }

    /** "[NEngRG][P][RemainDistance] [0 rd:<m>]" → m(>=0), 아니면 -1. */
    static int parseRemainDistance(String line) {
        if (line == null) return -1;
        int i = line.indexOf("[RemainDistance]");
        if (i < 0) return -1;
        int r = line.indexOf("rd:", i);
        if (r < 0) return -1;
        return intAt(line, r + 3, ']');
    }

    /** "m_byTotalDistance : <m>" / "[MakeRawLvRouteInfo] ... Distance(<m>)" / "totalDist [<m>]" → m(>0), 아니면 -1. */
    static int parseRouteTotalMeters(String line) {
        if (line == null) return -1;
        int i = line.indexOf("m_byTotalDistance");
        if (i >= 0) {
            int c = line.indexOf(':', i + 17);
            if (c >= 0) {
                int p = c + 1;
                while (p < line.length() && line.charAt(p) == ' ') p++;
                int v = intAt(line, p, ' ');
                if (v > 0 && v < 2000000) return v;
            }
            return -1;
        }
        i = line.indexOf("[MakeRawLvRouteInfo]");
        if (i >= 0) {
            int d = line.indexOf("Distance(", i);
            if (d >= 0) {
                int v = intAt(line, d + 9, ')');
                if (v > 0 && v < 2000000) return v;
            }
            return -1;
        }
        i = line.indexOf("totalDist [");
        if (i >= 0) {
            int v = intAt(line, i + 11, ']');
            if (v > 0 && v < 2000000) return v;
        }
        return -1;
    }

    private static boolean isRerouteEvent(String line) {
        return line != null && (line.indexOf("onReRouteStatusUpdated") >= 0
            || line.indexOf("VIT_END_ROUTESEARCH") >= 0
            || line.indexOf("[MakeRawLvRouteInfo]") >= 0);
    }

    private static boolean feedRouteMeta(String line, long now) {
        if (line == null) return false;
        int[] dm = parseRoutePointMarkers(line);
        if (dm != null) {
            long at = lineWall(line, now);
            long t = at > 0 ? at : now;
            synchronized (LOCK) {
                if (at > 0 && at < routeDestAt) return true;
                boolean changed = dm[0] != routeDestLon360k || dm[1] != routeDestLat360k || dm[2] != routeWaypoints;
                routeDestLon360k = dm[0];
                routeDestLat360k = dm[1];
                routeWaypoints = dm[2];
                routeDestAt = t;
                if (dm[0] == 0 && dm[1] == 0) {
                    routeRemainMeters = routeCalcMeters = -1;
                    routeRemainAt = routeCalcAt = 0;
                }
                if (changed) {
                    routeEpoch++;
                    routeEpochAt = t;
                    // 1.0.182: 목적지 좌표 원문은 로그에 남기지 않는다(개인정보 보호).
                    KeyHelper.log("navinfo dest=" + ((dm[0] != 0 || dm[1] != 0) ? "set" : "clear")
                        + " wp=" + dm[2] + " ep=" + routeEpoch);
                }
                cntDest++;
                lastAnyNaviAt = t;
            }
            return true;
        }
        int rem = parseRemainDistance(line);
        if (rem >= 0) {
            long at = lineWall(line, now);
            long t = at > 0 ? at : now;
            synchronized (LOCK) {
                if (at > 0 && at < routeRemainAt) return true;
                routeRemainMeters = rem;
                routeRemainAt = t;
                cntRemain++;
                lastAnyNaviAt = t;
            }
            return true;
        }
        int tot = parseRouteTotalMeters(line);
        boolean rr = isRerouteEvent(line);
        if (tot > 0 || rr) {
            long at = lineWall(line, now);
            long t = at > 0 ? at : now;
            synchronized (LOCK) {
                if (tot > 0 && (at <= 0 || at >= routeCalcAt)) {
                    // 같은 경로 탐색에서 추천/무료/최단 3줄이 0.5초 안에 이어서 찍히면 첫 번째(추천)를 우선 보관
                    if (routeCalcMeters <= 0 || t - routeCalcAt > 1500L) {
                        routeCalcMeters = tot;
                        routeCalcAt = t;
                    }
                }
                if (rr && (routeEpochAt == 0 || t - routeEpochAt >= 2500L)) {
                    routeEpoch++;
                    routeEpochAt = t;
                    cntReroute++;
                    lastAnyNaviAt = t;
                    KeyHelper.log("navinfo reroute ep=" + routeEpoch + " total=" + routeCalcMeters);
                }
            }
            return true;
        }
        return false;
    }

    /** 읽은 줄 하나를 반영한다. */
    static void feed(String line, long now) {
        int[] cl = parseCurrentLink(line);
        if (cl != null) {
            long at = lineWall(line, now);
            long t = at > 0 ? at : now;
            synchronized (LOCK) {
                if (at <= 0 || at >= curLinkAt) {
                    curLinkId = cl[0];
                    curLinkDir = cl[1];
                    curLinkAt = t;
                    cntCurLink++;
                    lastAnyNaviAt = t;
                }
            }
            return;
        }
        if (feedRouteMeta(line, now)) return;
        int dn = parseDayNight(line);
        if (dn >= 0) {
            synchronized (LOCK) {
                if (mapNight != dn) KeyHelper.log("navinfo map day/night -> " + (dn == 1 ? "night" : "day"));
                mapNight = dn;
                cntDayNight++;
                lastAnyNaviAt = now;
            }
            return;
        }
        if (line != null && line.indexOf("[NEngRG]") >= 0 && line.indexOf("[Lane]") >= 0) {
            long at = lineWall(line, now);
            synchronized (LOCK) {
                readLanes(line.trim(), at > 0 ? at : now);
                cntLane++;
                lastAnyNaviAt = now;
            }
            return;  // 차선 안내 종료는 회전 안내 종료와 별개
        }
        if (line != null && line.indexOf("uide end") >= 0 && line.indexOf("NEngRG") >= 0
                && line.indexOf("[Camera]") < 0 && line.indexOf("[Safety]") < 0) {
            // "Guide end" 는 길안내 전체 끝이 아니라 회전 하나를 지날 때마다 찍힌다(실차 2026-12-16): 목록 줄만 지운다.
            // 1.0.67: 과속카메라·안전운행 안내 끝([Camera]·[Safety] Guide end)은 회전과 무관 — 예전엔 이것까지 회전·차선을 지워
            // 차선·회전 카드·경로선이 깜빡였다(실차 2026-12-17 19:24:00 우회전 129 m 앞 차선이 바로 사라짐).
            long endAt = lineWall(line, now);
            if (endAt <= 0) endAt = now;
            synchronized (LOCK) {
                if (!lanes.isEmpty() && endAt - laneAt < 2000) {
                    // 방금(2초 안) 받은 차선은 지나는 회전 것이 아니라 다음 교차로 것(실차 19:19:41: 새 목록 → 차선 줄 → JunctionView Guide end 순)
                } else if (laneTurnRd >= 0 && laneRd > laneTurnRd + 15) {
                    // 차선 교차로가 지금 지나는 회전보다 뒤: 버리지 않고 회전 지점 기준 남은 m 로 바꿔 다음 회전에 다시 묶는다
                    laneRd -= laneTurnRd;
                    laneTurnRd = -2;
                    laneLastMeters = -1;
                } else {
                    lanes = "";
                }
                tbtAt = tbt2At = 0;
                tbtRd = tbtIco = tbt2Ico = tbt2Sd = -1;
                if (listIco.length > 0) setList(listIco, listSd, listAngle, listOutAngle, listDn, 1, listAt);
                buildNext = 0;
            }
            return;
        }
        if (feedCluster(line, now)) return;
        if (feedAlert(line, now)) return;
        feedListItem(line, now);
        int[] second = parseSecondTurn(line);
        if (second != null) {
            long at = lineWall(line, now);
            synchronized (LOCK) {
                if (at <= 0 || at >= tbt2At) {
                    tbt2Ico = second[0];
                    tbt2Sd = second[1];
                    tbt2At = at > 0 ? at : now;
                }
            }
            if (line.indexOf("ico:103") < 0) return;
        }
        Object[] turn = parseNextTurn(line);
        if (turn != null) {
            long at = lineWall(line, now);
            synchronized (LOCK) {
                if (at <= 0 || at >= tbtAt) {
                    if (tbtAt <= 0 || (Integer) turn[0] != tbtIco || !turn[3].equals(tbtDn)) {
                        KeyHelper.log("navinfo tbt ico " + turn[0] + " rd " + turn[1] + unknownIcoHint((Integer) turn[0], (String) turn[2]));
                    }
                    tbtIco = (Integer) turn[0];
                    tbtRd = (Integer) turn[1];
                    tbtPn = (String) turn[2];
                    tbtDn = (String) turn[3];
                    tbtTn = (String) turn[4];
                    tbtAt = at > 0 ? at : now;
                    cntTbt++;
                    lastAnyNaviAt = now;
                }
            }
            if (line.indexOf("ico:103") < 0) return;
        }
        int[] d = parseDestination(line);
        if (d == null) return;
        long at = lineWall(line, now);
        synchronized (LOCK) {
            if (at > 0 && at < destAt) return;
            if ((soc < 0) != (d[0] < 0)) KeyHelper.log("navinfo dest soc " + d[0]);
            soc = d[0];
            minutes = d[1];
            meters = d[2];
            destAt = at > 0 ? at : now;
        }
    }

    /** 계기판 줄이면 반영하고 true. */
    private static boolean feedCluster(String line, long now) {
        if (line == null) return false;
        int sub2 = parseClusterSub2C(line);
        if (sub2 != Integer.MIN_VALUE) {
            long at = lineWall(line, now);
            synchronized (LOCK) {
                if (at > 0 && at < clAt - 1000L) return true;
                clDist2 = sub2;
            }
            return true;
        }
        if (line.indexOf("FrameCluster") < 0) return false;
        int[] turn = parseClusterTurn(line);
        Object[] list = turn == null ? parseClusterList(line) : null;
        String name = turn == null && list == null ? parseClusterName(line) : null;
        if (turn == null && list == null && name == null) return false;
        long at = lineWall(line, now);
        synchronized (LOCK) {
            if (at > 0 && at < clAt) return true;
            if (turn != null) {
                if (turn[0] == 3) {   // 도착
                    if (clIco >= 0) KeyHelper.log("navinfo cluster arrived");
                    clIco = clDist = clIco2 = clDist2 = -1;
                    clName = "";
                    routeDestLon360k = routeDestLat360k = routeWaypoints = 0;
                    routeRemainMeters = routeCalcMeters = -1;
                } else if (turn[0] == 2 || turn[0] == 8 || turn[0] == 9) {   // 회전 직후·안내 없음: 잠깐이면 그대로 둔다
                    if (clGapAt <= 0) clGapAt = at > 0 ? at : now;
                } else if (turn[1] >= 0) {
                    clGapAt = 0;
                    int ico = clusterIco(turn[0]);
                    if (ico >= 0 && ico != clIco) KeyHelper.log("navinfo cluster ico " + ico + " m " + turn[1]);
                    if (ico >= 0) clIco = ico;   // 13(가까움)은 목록의 방향 그대로
                    clDist = turn[1];
                }
            } else if (list != null) {
                int ico = clusterIco((Integer) list[0]);
                if (ico >= 0) { clIco = ico; clGapAt = 0; }
                int t2 = (Integer) list[1];
                clIco2 = t2 > 0 ? clusterIco(t2) : -1;
                if (clIco2 < 0) clDist2 = -1;
                clName = (String) list[2];
            } else if (!name.isEmpty()) {
                clName = name;
            }
            clAt = at > 0 ? at : now;
            clGen = gen;
            cntCluster++;
            lastAnyNaviAt = now;
        }
        return true;
    }

    /**
     * 1.0.143(이슈 #16·#19 "후면 단속·구간 단속·어린이 보호구역이 안 뜸"): 차 로그 어디에도 그 장면의 순정 코드가 없어
     * 분류를 못 고쳤다. 종류가 바뀔 때만(드묾) 순정 원문을 keys.log 에 같이 남겨 다음 진단 로그로 코드를 확인한다.
     */
    static String rawTail(String line, String key) {
        int i = line == null ? -1 : line.indexOf(key);
        if (i < 0) return "";
        String raw = line.substring(i, Math.min(line.length(), i + 200)).replace('\n', ' ');
        return " raw{" + raw + "}";
    }

    private static int subCamType = -1;

    /**
     * 1.0.143(이슈 #16 "계기판은 12시·1시 방향 그림인데 홈 지도는 직진"): 베뉴 로그에 테마가 모르는 회전 번호(19·26·28·29·43 등)가
     * 많았으나 원문이 없어 뜻을 못 정했다. 모르는 번호일 때만 안내 문구에서 "N시"·"방향"·"직진" 같은 방향 낱말만 남긴다
     * (교차로·도로 이름은 진단 로그가 공개로 올라오므로 남기지 않음).
     */
    static String unknownIcoHint(int ico, String pn) {
        switch (ico) {
            case 0: case 1: case 2: case 3: case 4: case 5: case 35: case 40: case 50: case 103: case 115: return "";
            default: break;
        }
        if (pn == null) return " pn=?";
        StringBuilder sb = new StringBuilder();
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(1[0-2]|[1-9])\\s*시|왼쪽|오른쪽|직진|좌회전|우회전|유턴|U\\s*턴|방향|고가|지하|터널|요금소|톨게이트|하이패스|IC|JC|분기|합류|로터리|회전교차로").matcher(pn);
        while (m.find() && sb.length() < 60) sb.append(sb.length() == 0 ? "" : ",").append(m.group());
        return " pn=[" + sb + "]";
    }

    /** 과속단속·안전운행 경고 줄(ExSL / CoNA [TrapInfo] / ClusterService updateNaviWarnDist)이면 반영하고 true. */
    private static boolean feedAlert(String line, long now) {
        if (line == null) return false;
        int si = line.indexOf("updateAlertSubCameraInfo");
        if (si >= 0) {
            int st = bracketNum(line, si, "type[");
            synchronized (LOCK) {
                if (st != subCamType) {
                    subCamType = st;
                    KeyHelper.log("navinfo subcam type=" + st + rawTail(line, "updateAlertSubCameraInfo"));
                }
            }
            return true;
        }
        int[] cam = parseMainCamera(line);
        if (cam != null) {
            long at = lineWall(line, now);
            long t = at > 0 ? at : now;
            synchronized (LOCK) {
                if (at > 0 && at < camAt) return true;
                if (camKind != cam[0] || camLimit != cam[1]) {
                    KeyHelper.log("navinfo cam kind=" + cam[0] + " lim=" + cam[1] + " m=" + cam[2] + rawTail(line, "updateAlertMainCameraInfo"));
                }
                camKind = cam[0];
                camLimit = cam[1];
                camDist = cam[2];
                camAt = t;
                cntCam++;
                lastAnyNaviAt = now;
            }
            return true;
        }
        int[] safe = parseMainSafe(line);
        if (safe != null) {
            long at = lineWall(line, now);
            long t = at > 0 ? at : now;
            synchronized (LOCK) {
                if (at > 0 && at < safeAt) return true;
                if (safeKind != safe[0]) {
                    KeyHelper.log("navinfo safe kind=" + safe[0] + " m=" + safe[1] + rawTail(line, "updateAlertMainSafeInfo"));
                }
                safeKind = safe[0];
                safeDist = safe[1];
                safeAt = t;
                cntSafe++;
                lastAnyNaviAt = now;
            }
            return true;
        }
        int[] trap = parseTrapInfo(line);
        if (trap != null) {
            long at = lineWall(line, now);
            long t = at > 0 ? at : now;
            synchronized (LOCK) {
                if (at > 0 && at < trapAt) return true;
                if (trapKind != trap[0] || trapOver != trap[2]) {
                    KeyHelper.log("navinfo trap kind=" + trap[0] + " lim=" + trap[1] + " over=" + trap[2] + rawTail(line, "[TrapInfo] "));
                }
                trapKind = trap[0];
                trapLimit = trap[1];
                trapOver = trap[2];
                trapAt = t;
                trapGen = gen;
                cntTrap++;
                lastAnyNaviAt = now;
                if (trapKind == ALERT_NONE) warnDist = -1;
            }
            return true;
        }
        int wd = parseWarnDist(line);
        if (wd != Integer.MIN_VALUE) {
            long at = lineWall(line, now);
            long t = at > 0 ? at : now;
            synchronized (LOCK) {
                if (at > 0 && at < warnDistAt) return true;
                warnDist = wd;
                warnDistAt = t;
            }
            return true;
        }
        return false;
    }

    /** 테스트용 초기화. */
    static void resetForTest() {
        synchronized (LOCK) {
            mapNight = soc = minutes = meters = -1;
            destAt = 0;
            routeDestLon360k = routeDestLat360k = routeWaypoints = routeEpoch = 0;
            routeRemainMeters = routeCalcMeters = -1;
            routeDestAt = routeRemainAt = routeCalcAt = routeEpochAt = 0;
            curLinkId = curLinkDir = -1;
            curLinkAt = 0;
            tbtIco = tbtRd = -1;
            lanes = "";
            laneAt = 0;
            laneTurnRd = -2;
            laneTurnIco = laneLastMeters = -1;
            tbtPn = tbtDn = tbtTn = "";
            tbtAt = tbt2At = 0;
            tbt2Ico = tbt2Sd = -1;
            listIco = listSd = listAngle = listOutAngle = new int[0];
            listDn = new String[0];
            listAt = buildAt = 0;
            buildNext = 0;
            clIco = clDist = clIco2 = clDist2 = -1;
            clName = "";
            clAt = clGapAt = 0;
            clGen = -1;
            camKind = safeKind = trapKind = ALERT_NONE;
            camLimit = trapLimit = trapOver = 0;
            camDist = safeDist = warnDist = -1;
            camAt = safeAt = trapAt = warnDistAt = 0;
            trapGen = -1;
            cntDayNight = cntTbt = cntCluster = cntLane = cntCam = cntSafe = cntTrap = cntDest = cntRemain = cntReroute = cntFuel = cntCurLink = 0;
            lastAnyNaviAt = 0;
        }
    }

    /** 1.0.182: 타차종 진단 보고서(0-vehicle.txt)용 내비·연료 로그 수신 통계(원문·좌표 없음). */
    static String diagSummary(long now) {
        synchronized (LOCK) {
            long ageSec = lastAnyNaviAt > 0 && now >= lastAnyNaviAt ? (now - lastAnyNaviAt) / 1000L : -1L;
            return "running=" + running + " mapNight=" + mapNight + " fuel=" + fuelLevel
                + " destSet=" + (routeDestLon360k > 0 && routeDestLat360k > 0) + " wp=" + routeWaypoints + " ep=" + routeEpoch
                + " lastAgeSec=" + ageSec + "\n"
                + "counts: daynight=" + cntDayNight + " tbt=" + cntTbt + " cluster=" + cntCluster
                + " lane=" + cntLane + " cam=" + cntCam + " safe=" + cntSafe + " trap=" + cntTrap
                + " dest=" + cntDest + " remain=" + cntRemain + " reroute=" + cntReroute
                + " fuel=" + cntFuel + " curLink=" + cntCurLink;
        }
    }

    // 차량 상태 위젯도 기존 감시를 공유한다. [NODE]의 정확한 연료 경로와 정수만 보관한다.
    private static final long FUEL_TTL_MS = 15 * 60 * 1000L;
    private static final java.util.regex.Pattern FUEL_LINE = java.util.regex.Pattern.compile(
        "^.{18} D/\\[NODE\\] *\\( *[0-9]+\\): Vehicle\\.Drivetrain\\.FuelSystem\\.FuelLevel, isForce: (?:false|true), int value: *([0-9]{1,3}) *$");
    private static long fuelAt;
    private static int fuelLevel = -1;

    static void feedFuel(String line, long now) {
        java.util.regex.Matcher match = FUEL_LINE.matcher(line);
        if (!match.matches()) return;
        long at = lineWall(line, now);
        if (at <= 0 || at > now || now - at > FUEL_TTL_MS) return;
        int value = Integer.parseInt(match.group(1));
        synchronized (LOCK) {
            if (fuelAt <= now && at < fuelAt) return;
            fuelAt = at;
            fuelLevel = value <= 100 ? value : -1;
            cntFuel++;
        }
    }

    static int fuelAtTime(long now) {
        synchronized (LOCK) {
            return now >= fuelAt && now - fuelAt <= FUEL_TTL_MS ? fuelLevel : -1;
        }
    }

    static int queryFuel() {
        ensure();
        return fuelAtTime(System.currentTimeMillis());
    }

    // ---- logcat 감시 ----

    private static void ensure() {
        synchronized (LOCK) {
            lastQueryAt = System.currentTimeMillis();
            if (running) return;
            running = true;
            final int myGen = ++gen;
            Thread t = new Thread(new Runnable() {
                @Override public void run() { watch(myGen); }
            }, "k8home-navinfo");
            t.setDaemon(true);
            t.start();
        }
    }

    private static boolean alive(int myGen) {
        synchronized (LOCK) {
            if (!running || gen != myGen) return false;
            if (System.currentTimeMillis() - lastQueryAt < IDLE_STOP_MS) return true;
            running = false;
            if (proc != null) proc.destroy();
            return false;
        }
    }

    private static void watch(final int myGen) {
        KeyHelper.log("navinfo watcher start");
        synchronized (LOCK) { watchStartAt = System.currentTimeMillis(); }
        // 꺼져 있던 동안 바뀌었을 수 있다: 이번에 (버퍼 포함) 본 값만 알린다
        synchronized (LOCK) { mapNight = -1; }
        // 줄이 없는 동안에도 유휴 정지가 되게 따로 본다(readLine 은 조용하면 무기한 기다린다).
        Thread reaper = new Thread(new Runnable() {
            @Override public void run() {
                while (true) {
                    try { Thread.sleep(15000); } catch (InterruptedException ignored) { return; }
                    if (!alive(myGen)) return;
                }
            }
        }, "k8home-navinfo-idle");
        reaper.setDaemon(true);
        reaper.start();
        while (alive(myGen)) {
            Process p = null;
            BufferedReader r = null;
            try {
                // ClusterService(그다음 회전 거리 updateTBTSubInfo2C·단속 거리 updateNaviWarnDist)는 system 칸에만 찍힌다(실차 2026-12-16)
                p = new ProcessBuilder("logcat", "-b", "main", "-b", "system", "-v", "time", "-s",
                        "ExFW:I", "Navi:I", "CoNA:I", "ExSL:I", "ClusterService:D", "[NODE]:D")
                    .redirectErrorStream(true).start();
                synchronized (LOCK) {
                    if (!running || gen != myGen) { p.destroy(); break; }
                    proc = p;
                }
                r = new BufferedReader(new java.io.InputStreamReader(p.getInputStream(), "UTF-8"));
                String line;
                int n = 0;
                while ((line = r.readLine()) != null) {
                    // 필요한 줄 모양만 본다(나머지는 바로 버림)
                    if (line.indexOf("D/[NODE]") == 19) {
                        if (line.indexOf("Vehicle.Drivetrain.FuelSystem.FuelLevel,") >= 0)
                            feedFuel(line, System.currentTimeMillis());
                    } else if (line.indexOf("daynight") >= 0 || line.indexOf("ico:103") >= 0
                            || line.indexOf("[Lane]") >= 0 || line.indexOf("[TBT][Items] typ:") >= 0 || line.indexOf("uide end") >= 0
                            || line.indexOf("[PE02] TBT_") >= 0 || line.indexOf("sendTBTListTPData") >= 0
                            || line.indexOf("updateTurnData") >= 0 || line.indexOf("updateTBTSubInfo2C()") >= 0
                            || line.indexOf("updateAlertMainCameraInfo") >= 0 || line.indexOf("updateAlertMainSafeInfo") >= 0
                            || line.indexOf("[TrapInfo] ") >= 0 || line.indexOf("updateNaviWarnDist() warnDistOverDec:") >= 0
                            || line.indexOf("routePointMarkers") >= 0 || line.indexOf("setAllRoutePointMarkers") >= 0
                            || line.indexOf("m_byTotalDistance") >= 0 || line.indexOf("[MakeRawLvRouteInfo]") >= 0
                            || line.indexOf("[RemainDistance]") >= 0 || line.indexOf("totalDist [") >= 0
                            || line.indexOf("onReRouteStatusUpdated") >= 0 || line.indexOf("VIT_END_ROUTESEARCH") >= 0
                            || line.indexOf("[RG][MM]") >= 0) {
                        feed(line, System.currentTimeMillis());
                    }
                    if ((++n & 255) == 0 && !alive(myGen)) break;
                }
            } catch (Exception e) {
                KeyHelper.log("navinfo watcher err: " + e);
            } finally {
                if (r != null) {
                    try { r.close(); } catch (IOException ignored) { }
                }
                if (p != null) {
                    KeyHelper.closeProcess(p);
                    synchronized (LOCK) { if (proc == p) proc = null; }
                }
            }
            if (!alive(myGen)) break;
            try { Thread.sleep(1000); } catch (InterruptedException ignored) { break; }
        }
        KeyHelper.log("navinfo watcher stop");
    }
}
