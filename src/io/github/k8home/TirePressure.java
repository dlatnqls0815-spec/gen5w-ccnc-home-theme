package io.github.k8home;

/**
 * 1.0.150: 순정 CAN-FD TPMS_01_200ms_1(CAN 0x03A1) 해석(순수 Java, 읽기만).
 *
 * 데이터 8바이트: 0~2 CRC·카운터, 3 바퀴별 2비트 저압 경고, 4~7 공기압(앞 왼쪽·앞 오른쪽·뒤 왼쪽·뒤 오른쪽, 1psi 단위).
 *  - 메시지 번호·경고 자리: K8 순정 펌웨어(com.infobank CanGEN3HevMessage/GeneralMessage 0x3A1, CanGEN3Csm.parseTPMS_01_200ms_1).
 *    순정 파서의 배열은 0번에 메시지 번호가 들어가(ConvertType.byteArrayToShortForParser) 순정 [4] = 데이터 3번이다.
 *  - 공기압 자리·단위: DVWburner/Gen5WLauncher(MIT) DirectCarServiceBridge.pollTpms 가 다른 Gen5W 차에서 계기판과 맞춰 본 값.
 *    K8 실차 숫자 대조는 아직이다.
 * 1.0.163: CAN-FD 가 아닌 차(베뉴 등)는 TPMS11(CAN 0x0593, 6바이트)을 쓴다. 0 = 경고(4~7비트 앞왼·앞오·뒤왼·뒤오), 1 = 상태·단위(3~4비트),
 *  2~5 = 공기압. 경고 자리는 순정 Can2ACsm.parseTPMS11, 단위·공기압 자리는 공개 opendbc(BO_ 1427)로 맞췄다. 실차 숫자 대조 전.
 *
 * 바퀴 센서가 자는 동안(주차 뒤)은 0 이 온다 → 마지막으로 받은 값을 유지하고, 한 번도 못 받았으면 -1(화면 '–').
 */
final class TirePressure {
    static final int CAN_ID = 0x03A1;
    static final int CAN_ID_OLD = 0x0593;
    static final int CAN_ID_ESC03_2 = 0x0177;          // CAN-FD ESC_03_20ms_2 (BO_ 373 TCS bytes 8..15)
    private static final int OLD_LEN = 6;
    private static final int OLD_NORMAL_MIN = 28;      // 경고도 없는데 네 바퀴가 모두 이보다 낮으면 psi 가 아니다(예: bar x10)
    private static final int RECORD = 10;              // getOneTimeServiceData: [ID 상위][ID 하위][데이터 8]
    private static final int MIN_PSI = 5, MAX_PSI = 80; // 벗어나면 다른 형식의 메시지로 보고 통째로 버린다

    final int[] psi = {-1, -1, -1, -1};
    final int[] warn = {-1, -1, -1, -1};

    /** 데이터 8바이트를 반영한다. 이 형식이 아니면 false(값은 그대로). */
    boolean apply(byte[] b, int p) {
        if (b == null || p < 0 || p + 8 > b.length) return false;
        for (int i = 0; i < 4; i++) {
            int v = b[p + 4 + i] & 0xff;
            if (!asleep(v) && (v < MIN_PSI || v > MAX_PSI)) return false;
        }
        int flags = b[p + 3] & 0xff;
        for (int i = 0; i < 4; i++) {
            int v = b[p + 4 + i] & 0xff;
            if (!asleep(v)) psi[i] = v;
            int w = (flags >> (i * 2)) & 3;
            warn[i] = w == 0 ? 0 : w == 3 ? -1 : 1;    // 0 꺼짐, 1·2 점등·점멸, 3 무효
        }
        return true;
    }

    /** 0x0593 데이터 6바이트. psi 로 확신할 수 없으면 false. */
    boolean applyOld(byte[] b, int p) {
        if (b == null || p < 0 || p + OLD_LEN > b.length) return false;
        if ((b[p + 1] >> 3 & 3) != 0) return false;    // 단위 0 이 아닌 값의 뜻은 확인하지 못했다
        int flags = b[p] >> 4 & 15, max = -1;
        for (int i = 0; i < 4; i++) {
            int v = b[p + 2 + i] & 0xff;
            if (asleep(v)) continue;
            if (v < MIN_PSI || v > MAX_PSI) return false;
            if (v > max) max = v;
        }
        if (max < 0) return false;                     // 아직 받은 값이 없다(경고 0 도 믿지 않는다)
        if (flags == 0 && max < OLD_NORMAL_MIN) return false;
        for (int i = 0; i < 4; i++) {
            int v = b[p + 2 + i] & 0xff;
            if (!asleep(v)) psi[i] = v;
            warn[i] = flags >> i & 1;
        }
        return true;
    }

    /**
     * 0x0593 레코드의 데이터 시작 위치. 이 묶음은 레코드 길이가 메시지마다(2~8) 달라 칸 수로 못 찾으므로,
     * 번호가 같고 다음 레코드 번호(0x7ff 이하)나 끝이 이어지는 자리가 딱 하나일 때만 인정한다.
     */
    static int findOld(byte[] all) {
        if (all == null) return -1;
        int found = -1;
        for (int i = 0; i + 2 + OLD_LEN <= all.length; i++) {
            if ((all[i] & 0xff) != CAN_ID_OLD >> 8 || (all[i + 1] & 0xff) != (CAN_ID_OLD & 0xff)) continue;
            int next = i + 2 + OLD_LEN;
            if (next != all.length && (next + 1 >= all.length || (all[next] & 0xff) > 7)) continue;
            if (found >= 0) return -1;
            found = i + 2;
        }
        return found;
    }

    /** 데이터 8바이트(0x03A1)에 실제 공기압이 하나라도 있는가. 순정이 아직 못 받은 레코드는 전부 0 이다. */
    static boolean hasPressure(byte[] b, int p) {
        for (int i = 0; i < 4; i++) if (!asleep(b[p + 4 + i] & 0xff)) return true;
        return false;
    }

    /**
     * 1.0.201: 순정 0x03A1 레코드에 실제 TPMS ECU 가 살아 있는지(주행 중 숫자이거나,
     * 정차 중 센서 잠듦 0xFF + 살아 있는 CRC/카운터 + 정상 경고 바이트).
     * 미장착 빈 슬롯(전부 0x00)이나 쓰레기(전부 0xFF·범위 밖 바이트)는 false.
     */
    static boolean isLive(byte[] b, int p) {
        if (b == null || p < 0 || p + 8 > b.length) return false;
        boolean hasPsi = false, hasFf = false;
        for (int i = 0; i < 4; i++) {
            int v = b[p + 4 + i] & 0xff;
            if (v == 0xff) hasFf = true;
            else if (v != 0) {
                if (v < MIN_PSI || v > MAX_PSI) return false;
                hasPsi = true;
            }
        }
        if (hasPsi) return true;
        if (!hasFf) return false;
        if ((b[p + 3] & 0xff) == 0xff) return false;
        return ((b[p] | b[p + 1] | b[p + 2]) & 0xff) != 0;
    }

    /**
     * 순정 묶음의 레코드 수로 차종을 가려 @hscan_mux 의 TPMS_01_200ms_1 번호를 고른다(펌웨어 CanGEN3*Message 변환표).
     * 표에 없는 10바이트 묶음은 예전처럼 하이브리드 번호, 이전 세대 묶음은 -1(mux 형식이 다르다).
     */
    static int muxCode(byte[] all) {
        if (all != null && all.length % RECORD != 0) return -1;
        if (all == null) return 0x00fc;
        switch (all.length / RECORD) {
            case 211: return 0x00c0;   // 휘발유·디젤·LPG
            case 303: return 0x0118;   // 플러그인 하이브리드
            case 307: return 0x00de;   // 전기차
            default: return 0x00fc;    // 268 = 하이브리드
        }
    }

    /**
     * 1.0.207: 순정 묶음에서 CAN-FD ESC_03_20ms_2(0x0177)가 확인된 차종에 한해
     * @hscan_mux 의 fn 번호를 돌려준다(펌웨어 CanGEN3*Message 변환표). 확인되지 않은 차종은 -1.
     */
    static int tcsMuxCode(byte[] all) {
        if (all == null || all.length == 0 || all.length % RECORD != 0) return -1;
        boolean hasEsc03 = false;
        for (int i = 0; i < all.length; i += RECORD) {
            if ((((all[i] & 0xff) << 8) | (all[i + 1] & 0xff)) == CAN_ID_ESC03_2) {
                hasEsc03 = true;
                break;
            }
        }
        if (!hasEsc03) return -1;
        switch (all.length / RECORD) {
            case 211: return 0x0077;   // CanGEN3General (휘발유·디젤·LPG)
            case 268: return 0x0084;   // CanGEN3Hev (하이브리드)
            case 303: return 0x0098;   // CanGEN3Phev (플러그인 하이브리드)
            case 307: return 0x0089;   // CanGEN3Ev (전기차)
            default: return -1;
        }
    }

    /** 순정 getOneTimeServiceData() 묶음에서 0x03A1 레코드의 데이터 시작 위치, 없으면 -1. */
    static int find(byte[] all) {
        if (all == null || all.length % RECORD != 0) return -1;
        for (int i = 0; i < all.length; i += RECORD) {
            if ((((all[i] & 0xff) << 8) | (all[i + 1] & 0xff)) == CAN_ID) return i + 2;
        }
        return -1;
    }

    boolean known() {
        for (int v : psi) if (v > 0) return true;
        return false;
    }

    private static boolean asleep(int v) { return v == 0 || v == 0xff; }
}
