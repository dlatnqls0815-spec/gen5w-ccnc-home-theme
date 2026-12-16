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

    /** 1.0.43: 다음 회전 줄은 이 안에 찍힌 것만 쓴다(길안내 중 약 1초마다 찍힘). */
    static final long TBT_FRESH_MS = 5000L;
    private static int tbtIco = -1, tbtRd = -1;
    private static String tbtPn = "", tbtDn = "", tbtTn = "";
    private static long tbtAt;
    /** 그다음 회전(typ:1 2): 아이콘 + 구간 거리 sd(첫 회전 → 둘째 회전, 순정 ccNC 안내판 위 작은 줄). */
    private static int tbt2Ico = -1, tbt2Sd = -1;
    private static long tbt2At;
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
            if (tbtAt > 0 && tbtRd >= 0 && age >= -2000 && age <= TBT_FRESH_MS) {
                // 그다음 줄은 첫 줄 바로 뒤에 찍힌다: 같은 묶음(또는 바로 전 묶음, 읽는 사이 끼어든 경우)만 쓴다
                boolean second = tbt2At > 0 && tbt2At >= tbtAt - 1500 && tbt2Ico >= 0 && tbt2Sd >= 0;
                tbtPart = "ok " + tbtIco + " " + tbtRd + " " + Math.max(0L, age) + "\t" + tbtPn + "\t" + tbtDn + "\t" + tbtTn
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
            if (tbtPart != null) return tbtPart + "\t" + alertPart;
            if (aKind != ALERT_NONE) return "ok -1 -1 0\t\t\t\t-1 -1\t" + alertPart;
            return "none";
        }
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

    /** 읽은 줄 하나를 반영한다. */
    static void feed(String line, long now) {
        int dn = parseDayNight(line);
        if (dn >= 0) {
            synchronized (LOCK) {
                if (mapNight != dn) KeyHelper.log("navinfo map day/night -> " + (dn == 1 ? "night" : "day"));
                mapNight = dn;
            }
            return;
        }
        if (line != null && line.indexOf("uide end") >= 0 && line.indexOf("NEngRG") >= 0) {
            // "Guide end" 는 길안내 전체 끝이 아니라 회전 하나를 지날 때마다 찍힌다(실차 2026-12-16): 목록 줄만 지운다
            synchronized (LOCK) {
                tbtAt = tbt2At = 0;
                tbtRd = tbtIco = tbt2Ico = tbt2Sd = -1;
            }
            return;
        }
        if (feedCluster(line, now)) return;
        if (feedAlert(line, now)) return;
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
                        KeyHelper.log("navinfo tbt ico " + turn[0] + " rd " + turn[1]);
                    }
                    tbtIco = (Integer) turn[0];
                    tbtRd = (Integer) turn[1];
                    tbtPn = (String) turn[2];
                    tbtDn = (String) turn[3];
                    tbtTn = (String) turn[4];
                    tbtAt = at > 0 ? at : now;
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
        }
        return true;
    }

    /** 과속단속·안전운행 경고 줄(ExSL / CoNA [TrapInfo] / ClusterService updateNaviWarnDist)이면 반영하고 true. */
    private static boolean feedAlert(String line, long now) {
        if (line == null) return false;
        int[] cam = parseMainCamera(line);
        if (cam != null) {
            long at = lineWall(line, now);
            long t = at > 0 ? at : now;
            synchronized (LOCK) {
                if (at > 0 && at < camAt) return true;
                if (camKind != cam[0] || camLimit != cam[1]) {
                    KeyHelper.log("navinfo cam kind=" + cam[0] + " lim=" + cam[1] + " m=" + cam[2]);
                }
                camKind = cam[0];
                camLimit = cam[1];
                camDist = cam[2];
                camAt = t;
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
                    KeyHelper.log("navinfo safe kind=" + safe[0] + " m=" + safe[1]);
                }
                safeKind = safe[0];
                safeDist = safe[1];
                safeAt = t;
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
                    KeyHelper.log("navinfo trap kind=" + trap[0] + " lim=" + trap[1] + " over=" + trap[2]);
                }
                trapKind = trap[0];
                trapLimit = trap[1];
                trapOver = trap[2];
                trapAt = t;
                trapGen = gen;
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
            tbtIco = tbtRd = -1;
            tbtPn = tbtDn = tbtTn = "";
            tbtAt = tbt2At = 0;
            tbt2Ico = tbt2Sd = -1;
            clIco = clDist = clIco2 = clDist2 = -1;
            clName = "";
            clAt = clGapAt = 0;
            clGen = -1;
            camKind = safeKind = trapKind = ALERT_NONE;
            camLimit = trapLimit = trapOver = 0;
            camDist = safeDist = warnDist = -1;
            camAt = safeAt = trapAt = warnDistAt = 0;
            trapGen = -1;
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
                            || line.indexOf("[TBT][Items] typ:1 ") >= 0 || line.indexOf("[TBT][Items] typ:0 1 ") >= 0
                            || line.indexOf("[TBT][Items] typ:0 2 ") >= 0 || line.indexOf("uide end") >= 0
                            || line.indexOf("[PE02] TBT_") >= 0 || line.indexOf("sendTBTListTPData") >= 0
                            || line.indexOf("updateTurnData") >= 0 || line.indexOf("updateTBTSubInfo2C()") >= 0
                            || line.indexOf("updateAlertMainCameraInfo") >= 0 || line.indexOf("updateAlertMainSafeInfo") >= 0
                            || line.indexOf("[TrapInfo] ") >= 0 || line.indexOf("updateNaviWarnDist() warnDistOverDec:") >= 0) {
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
