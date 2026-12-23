package io.github.k8home;

/**
 * 1.0.150: 순정 CAN-FD TPMS_01_200ms_1(CAN 0x03A1) 해석(순수 Java, 읽기만).
 *
 * 데이터 8바이트: 0~2 CRC·카운터, 3 바퀴별 2비트 저압 경고, 4~7 공기압(앞 왼쪽·앞 오른쪽·뒤 왼쪽·뒤 오른쪽, 1psi 단위).
 *  - 메시지 번호·경고 자리: K8 순정 펌웨어(com.infobank CanGEN3HevMessage/GeneralMessage 0x3A1, CanGEN3Csm.parseTPMS_01_200ms_1).
 *    순정 파서의 배열은 0번에 메시지 번호가 들어가(ConvertType.byteArrayToShortForParser) 순정 [4] = 데이터 3번이다.
 *  - 공기압 자리·단위: DVWburner/Gen5WLauncher(MIT) DirectCarServiceBridge.pollTpms 가 다른 Gen5W 차에서 계기판과 맞춰 본 값.
 *    K8 실차 숫자 대조는 아직이다.
 * 바퀴 센서가 자는 동안(주차 뒤)은 0 이 온다 → 마지막으로 받은 값을 유지하고, 한 번도 못 받았으면 -1(화면 '–').
 */
final class TirePressure {
    static final int CAN_ID = 0x03A1;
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
