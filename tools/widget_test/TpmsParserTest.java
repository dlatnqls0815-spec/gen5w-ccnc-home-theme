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
        // 1.0.163: 순정이 아직 못 받은 0 레코드는 '받은 값'이 아니다(예전엔 여기서 mux 가 영영 막혔다)
        check(!TirePressure.hasPressure(new byte[8], 0) && !TirePressure.hasPressure(bytes(1, 2, 3, 0x55, 0, 0, 0xff, 0), 0), "empty record");
        check(TirePressure.hasPressure(bytes(0, 0, 0, 0, 0, 35, 0, 0), 0), "one wheel");
        // 1.0.201: 정차 중 센서 잠듦(0xFF) + 살아 있는 CRC/카운터는 TPMS 지원 차로 인식(K8 실차 로그), 빈 슬롯/쓰레기는 거부
        check(TirePressure.isLive(bytes(0xad, 0xff, 0xed, 0x00, 0xff, 0xff, 0xff, 0xff), 0), "k8 parked asleep live");
        check(TirePressure.isLive(bytes(0x34, 0x4a, 0x53, 0x00, 0x23, 0x23, 0x23, 0x23), 0), "k8 driving live");
        check(!TirePressure.isLive(new byte[8], 0), "empty zero slot not live");
        check(!TirePressure.isLive(bytes(0xff, 0xff, 0xff, 0xff, 0xff, 0xff, 0xff, 0xff), 0), "all-ff garbage not live");
        check(!TirePressure.isLive(bytes(0x00, 0x00, 0x00, 0x00, 0xff, 0xff, 0xff, 0xff), 0), "zero crc not live");
        check(!TirePressure.isLive(bytes(0x11, 0x22, 0x33, 0x00, 0x00, 0x00, 0x00, 0x00), 0), "all-zero pressure not live");
        check(!TirePressure.isLive(bytes(0x11, 0x22, 0x33, 0x00, 0x24, 0xc8, 0xff, 0xff), 0), "out-of-range byte not live");
        check(!TirePressure.isLive(null, 0) && !TirePressure.isLive(bytes(1, 2, 3), 0), "short not live");
        // 차종별 mux 번호
        check(TirePressure.muxCode(new byte[2680]) == 0xfc && TirePressure.muxCode(new byte[2110]) == 0xc0
                && TirePressure.muxCode(new byte[3030]) == 0x118 && TirePressure.muxCode(new byte[3070]) == 0xde
                && TirePressure.muxCode(new byte[50]) == 0xfc && TirePressure.muxCode(null) == 0xfc
                && TirePressure.muxCode(new byte[613]) == -1, "mux code");
        StockBody.HscanLampParser g = new StockBody.HscanLampParser();
        g.tpmsCode = 0xc0;
        f = frame(new int[][] {{0xfc, 0, 0, 0, 0, 40, 40, 40, 40}, {0xc0, 0, 0, 0, 0, 33, 34, 35, 36}});
        g.feed(f, f.length);
        check(g.tpmsDirty && g.tpms1[4] == 33, "gasoline code only");
        // 이전 세대 TPMS11(0x0593): 길이가 섞인 묶음(4·6·8바이트)에서 찾는다
        byte[] old = bytes(0x03, 0x16, 1, 2, 3, 4, 5, 6, 7, 8, 0x05, 0x93, 0x40, 0, 36, 35, 22, 37, 0x05, 0x41, 1, 2, 3, 4);
        check(TirePressure.find(old) == -1 && TirePressure.findOld(old) == 12, "old find " + TirePressure.findOld(old));
        TirePressure o = new TirePressure();
        check(o.applyOld(old, 12), "old applied");
        eq(o.psi, "[36, 35, 22, 37]", "old psi");
        eq(o.warn, "[0, 0, 1, 0]", "old warn");
        check(TirePressure.findOld(bytes(0x05, 0x93, 0, 0, 36, 36, 36, 36)) == 2, "old at end");
        check(TirePressure.findOld(bytes(0x05, 0x93, 0, 0, 36, 36, 36, 36, 0x55, 0)) == -1, "bad next id");
        check(TirePressure.findOld(bytes(0x05, 0x93, 0, 0, 36, 36, 36, 36, 0x05, 0x93, 0, 0, 36, 36, 36, 36)) == -1, "ambiguous");
        check(TirePressure.findOld(null) == -1 && TirePressure.findOld(new byte[5]) == -1, "old none");
        TirePressure n = new TirePressure();
        check(!n.applyOld(new byte[6], 0), "old not received");
        check(!n.applyOld(bytes(0, 0x08, 36, 36, 36, 36), 0), "other unit");
        check(!n.applyOld(bytes(0, 0, 24, 24, 25, 24), 0), "bar x10 is not psi");
        check(!n.applyOld(bytes(0, 0, 36, 240, 36, 36), 0) && !n.applyOld(bytes(1, 2), 0) && !n.known(), "old rejected");
        // 평균 연비: 단위별 km/L x10
        check(StockHybrid.kmPerLiterX10(158, 0) == 158 && StockHybrid.kmPerLiterX10(63, 1) == 159
                && StockHybrid.kmPerLiterX10(370, 2) == 157 && StockHybrid.kmPerLiterX10(446, 3) == 158, "economy units");
        check(StockHybrid.kmPerLiterX10(1023, 0) == 0 && StockHybrid.kmPerLiterX10(0, 0) == 0 && StockHybrid.kmPerLiterX10(158, 9) == 0, "economy none");

        // 1.0.207: CAN-FD ESC_03_20ms_2(0x0177) DriverBraking(bit 81 = byte2 & 0x02) 판정 및 유압 결합
        byte[] hev268 = new byte[2680]; hev268[0] = 0x01; hev268[1] = 0x77;
        byte[] ice211 = new byte[2110]; ice211[10] = 0x01; ice211[11] = 0x77;
        byte[] phev303 = new byte[3030]; phev303[20] = 0x01; phev303[21] = 0x77;
        byte[] ev307 = new byte[3070]; ev307[30] = 0x01; ev307[31] = 0x77;
        check(TirePressure.tcsMuxCode(hev268) == 0x0084, "tcs mux hev");
        check(TirePressure.tcsMuxCode(ice211) == 0x0077, "tcs mux ice");
        check(TirePressure.tcsMuxCode(phev303) == 0x0098, "tcs mux phev");
        check(TirePressure.tcsMuxCode(ev307) == 0x0089, "tcs mux ev");
        check(TirePressure.tcsMuxCode(new byte[2680]) == -1, "tcs mux requires 0x0177");
        check(TirePressure.tcsMuxCode(new byte[613]) == -1 && TirePressure.tcsMuxCode(null) == -1, "tcs mux legacy/null");

        StockBody.HscanLampParser bp = new StockBody.HscanLampParser();
        f = frame(new int[][] {{0x84, 0x01, 0x05, 0x16, 0, 1, 0, 0, 0}});
        bp.feed(f, f.length);
        check(!bp.tcsSeen && bp.tcsBrake == -1, "tcs ignored when tcsCode=-1");
        bp.tcsCode = 0x0084;
        // K8 HEV 실차 4-can.txt 값: 01 05 16 00 01 00 00 00 (DriverBraking=1, DriverBrakingLowSens=1)
        bp.feed(f, f.length);
        check(bp.tcsSeen && bp.brakeDirty && bp.tcsBrake == 1 && bp.tcsByte2 == 0x16, "k8 real brake ON");
        bp.tcsSeen = false; bp.brakeDirty = false;
        // 페달 뗌(bit1=0): 01 05 04 00 01 00 00 00
        f = frame(new int[][] {{0x84, 0x01, 0x05, 0x04, 0, 1, 0, 0, 0}});
        bp.feed(f, f.length);
        check(bp.tcsSeen && bp.brakeDirty && bp.tcsBrake == 0 && bp.tcsByte2 == 0x04, "brake OFF");
        bp.tcsSeen = false; bp.brakeDirty = false;
        // 같은 값 반복 시 brakeDirty=false, tcsSeen=true (staleness 갱신용)
        bp.feed(f, f.length);
        check(bp.tcsSeen && !bp.brakeDirty && bp.tcsBrake == 0, "brake steady touch");

        // combineBrakeState: 회생제동(press=0,tcs=1->1), 오토홀드(press=1,tcs=0->1), P단 대기(press=0,tcs=0->0), 구형차(tcs=-1)
        check(StockBody.combineBrakeState(0, 1) == 1, "hev regen brake ON");
        check(StockBody.combineBrakeState(1, 0) == 1, "autohold brake ON");
        check(StockBody.combineBrakeState(1, 1) == 1, "both ON");
        check(StockBody.combineBrakeState(0, 0) == 0, "both OFF");
        check(StockBody.combineBrakeState(0, -1) == 0 && StockBody.combineBrakeState(1, -1) == 1, "legacy fallback");
        check(StockBody.combineBrakeState(-1, 1) == 1 && StockBody.combineBrakeState(-1, 0) == 0, "tcs-only");
        check(StockBody.combineBrakeState(-1, -1) == -1, "both unknown");
        System.out.println("TPMS_PARSER_OK " + checks);
    }
}
