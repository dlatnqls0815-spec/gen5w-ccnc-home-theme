package io.github.k8home;

/** 1.0.150: 공기압(CAN 0x03A1) 해석 시험(JVM). 순정 서비스 묶음과 @hscan_mux 프레임 두 경로. */
public final class TpmsParserTest {
    private static byte[] frame(int[][] recs) {
        byte[] f = new byte[264];
        int[] hdr = {0xff, 0x0b, 0x8e, 0x01, 0x8b, 0xc7};
        for (int i = 0; i < hdr.length; i++) f[i] = (byte) hdr[i];
        f[9] = (byte) recs.length;
        int off = 11;
        for (int[] r : recs) {
            f[off] = (byte) (r[0] >> 8); f[off + 1] = (byte) r[0]; f[off + 2] = 8;
            for (int i = 0; i < 8; i++) f[off + 3 + i] = (byte) r[1 + i];
            off += 11;
        }
        return f;
    }

    private static byte[] bytes(int... v) {
        byte[] b = new byte[v.length];
        for (int i = 0; i < v.length; i++) b[i] = (byte) v[i];
        return b;
    }

    private static int checks;
    private static void check(boolean ok, String what) { checks++; if (!ok) throw new AssertionError(what); }
    private static void eq(int[] got, String want, String what) {
        check(java.util.Arrays.toString(got).equals(want), what + " " + java.util.Arrays.toString(got));
    }

    public static void main(String[] a) {
        TirePressure t = new TirePressure();
        check(!t.known(), "unknown at start");
        // 정상 36·35·34·37psi, 경고 없음: 1.0.148 은 앞왼 36(0x24)을 경고 비트로 잘못 읽어 정상 바퀴에 저압을 띄웠다
        check(t.apply(bytes(0x11, 0x22, 0x33, 0, 36, 35, 34, 37), 0), "applied");
        eq(t.psi, "[36, 35, 34, 37]", "order FL FR RL RR");
        eq(t.warn, "[0, 0, 0, 0]", "no false warning");
        // 뒤 왼쪽만 경고(bit4-5=1), 앞 오른쪽 점멸(bit2-3=2), 뒤 오른쪽 무효(bit6-7=3)
        check(t.apply(bytes(0, 0, 0, 0xd8, 36, 20, 19, 37), 0), "warn applied");
        eq(t.warn, "[0, 1, 1, -1]", "warn bits");
        // 센서 잠듦(0)·무효(0xff): 마지막 값 유지
        check(t.apply(bytes(0, 0, 0, 0, 0, 0, 0xff, 0), 0), "asleep");
        eq(t.psi, "[36, 20, 19, 37]", "keeps last");
        // 다른 형식이면 통째로 버림
        check(!t.apply(bytes(0, 0, 0, 0x55, 36, 200, 35, 35), 0), "implausible rejected");
        eq(t.warn, "[0, 0, 0, 0]", "warn untouched when rejected");
        check(!t.apply(bytes(1, 2, 3), 0) && !t.apply(null, 0), "short");
        TirePressure cold = new TirePressure();
        check(cold.apply(new byte[8], 0) && !cold.known(), "asleep from start stays unknown");

        // 순정 서비스 묶음: 10바이트 레코드. 데이터 안의 03 a1 에 속지 않는다
        byte[] all = bytes(0x01, 0x00, 0x03, 0xa1, 0x03, 0xa1, 0x03, 0xa1, 0x03, 0xa1,
                           0x03, 0xa1, 9, 9, 9, 0, 33, 34, 35, 36,
                           0x03, 0xa2, 0, 0, 0, 0, 0, 0, 0, 0);
        check(TirePressure.find(all) == 12, "find " + TirePressure.find(all));
        check(t.apply(all, 12), "service applied");
        eq(t.psi, "[33, 34, 35, 36]", "service psi");
        check(TirePressure.find(null) == -1 && TirePressure.find(new byte[0]) == -1 && TirePressure.find(new byte[13]) == -1
                && TirePressure.find(new byte[20]) == -1, "not found");

        // @hscan_mux
        StockBody.HscanLampParser p = new StockBody.HscanLampParser();
        byte[] f = frame(new int[][] {{0xfc, 0, 0, 0, 0, 36, 36, 35, 35}});
        p.feed(f, f.length);
        check(!p.tpmsDirty, "ignored before gen3");
        f = frame(new int[][] {{0xd0, 0, 0, 0, 0, 0, 1, 0, 0}, {0xfc, 1, 2, 3, 0, 36, 36, 35, 35}, {0xfd, 9, 9, 9, 9, 9, 9, 9, 9}});
        check(p.feed(f, f.length) == 264 && p.tpmsDirty, "dirty");
        TirePressure m = new TirePressure();
        check(m.apply(p.tpms1, 0), "mux applied");
        eq(m.psi, "[36, 36, 35, 35]", "mux psi");
        check("fc=01 02 03 00 24 24 23 23 fd=09 09 09 09 09 09 09 09".equals(p.takeTpmsLog(10000)), "log");
        p.tpmsDirty = false;
        f = frame(new int[][] {{0xfc, 7, 8, 9, 0, 36, 36, 35, 35}});
        p.feed(f, f.length);
        check(!p.tpmsDirty && p.takeTpmsLog(20000) == null, "counter only: no update, no log");
        f = frame(new int[][] {{0xfc, 7, 8, 9, 0, 36, 36, 34, 35}});
        p.feed(f, f.length);
        check(p.tpmsDirty && p.takeTpmsLog(20001) != null, "pressure change");
        System.out.println("TPMS_PARSER_OK " + checks);
    }
}
