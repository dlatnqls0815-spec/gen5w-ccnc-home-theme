#!/usr/bin/env python3
"""1.0.182 타차종 호환성 진단 보고서(0-vehicle.txt) · 개인정보 이중 차단 · NaviInfoWatch 좌표 미노출 PC 단위 테스트."""
import os
import subprocess
import sys
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
H = ROOT / "helper/src/io/github/k8home/helper"
S = ROOT / "src/io/github/k8home"
JDK = Path(os.environ.get("JAVA_HOME", r"C:\Program Files\Eclipse Adoptium\jdk-17.0.21.10002-hotspot")) / "bin"

HELPER_TEST = r'''
package io.github.k8home.helper;
import java.io.*;
import java.util.*;

final class KeyHelper {
    static final List<String> LOGS = new ArrayList<String>();
    static void log(String s) { LOGS.add(s); }
    static void closeProcess(Process p) {
        if (p != null) { try { p.destroy(); } catch (Throwable ignored) {} }
    }
}

public final class VehicleDiagHelperTest {
    static int n;
    static void check(boolean ok, String what) {
        n++;
        if (!ok) throw new AssertionError(what);
        System.out.println("  OK " + what);
    }

    public static void main(String[] args) throws Exception {
        // 1) LogMask: 360000-unit 정수 좌표 + 해외 VIN 차단, 일반 숫자는 보존
        String p = "12-27 10:00:00.000 I/K8KeyHelper( 100): ";
        String m1 = LogMask.mask(p + "navinfo dest=46576511:12961784 wp=0 ep=1");
        check(!m1.contains("46576511") && !m1.contains("12961784") && m1.contains("<좌표>"), "360000-unit dest=lon:lat 가림");
        String m2 = LogMask.mask(p + "setAllRoutePointMarkers _destCoord(46576511,12961784), size(0)");
        check(!m2.contains("46576511") && !m2.contains("12961784") && m2.contains("<좌표>"), "360000-unit _destCoord(lon,lat) 가림");
        String m3 = LogMask.mask(p + "vin 5XYP64HC0NG123456 / 5NPE34AF9HH123456 / KNAAA0000AA000000");
        check(!m3.contains("5XYP64") && !m3.contains("5NPE34") && !m3.contains("KNAAA0") && m3.contains("<차대번호>"), "국내·해외 현대/기아 VIN 가림");
        String keep = p + "freq=95900 w=1826 t=1702011123456 ver=1.0.182 soc=57.5";
        check(LogMask.mask(keep).equals(keep), "주파수·폭·시각·버전·SOC 오탐 없음");

        // 2) NaviInfoWatch: dest 로그에 좌표 숫자 절대 미노출 + diagSummary 통계
        NaviInfoWatch.resetForTest();
        KeyHelper.LOGS.clear();
        long now = System.currentTimeMillis();
        NaviInfoWatch.feed("12-27 10:00:01.000 I/CoNA( 1544): routePointMarkers dest(46576511:12961784) waypoint.size(1)", now);
        NaviInfoWatch.feed("12-27 10:00:02.000 I/ExFW( 1544): screen daynight Changed, screenId(1) daynight(2), mapTheme(0)", now + 1000L);
        NaviInfoWatch.feed("12-27 10:00:03.000 I/CoNA( 1544): [RG][MM] P_id[3633733], P_dir[0] ECnt[234]", now + 2000L);
        String joinedLogs = String.join("\n", KeyHelper.LOGS);
        check(!joinedLogs.contains("46576511") && !joinedLogs.contains("12961784"), "NaviInfoWatch keys.log 좌표 미노출");
        check(joinedLogs.contains("navinfo dest=set wp=1"), "NaviInfoWatch dest=set 기록");
        String sum = NaviInfoWatch.diagSummary(now + 3000L);
        check(sum.contains("destSet=true") && sum.contains("daynight=1") && sum.contains("dest=1") && sum.contains("curLink=1"),
            "NaviInfoWatch diagSummary 통계: " + sum);

        // 3) HelperDiag: keylayout 필터 + 앱 보고서 이중 마스킹
        File klDir = new File(args[0], "kl");
        klDir.mkdirs();
        try (FileOutputStream fos = new FileOutputStream(new File(klDir, "daudio_key.kl"))) {
            fos.write("# comment\nkey 21 SHORTCUT_SETUP\nkey 25 SHORTCUT_CUSTOM\n".getBytes("UTF-8"));
        }
        try (FileOutputStream fos = new FileOutputStream(new File(klDir, "Generic.kl"))) {
            fos.write("key 1 ESCAPE\n".getBytes("UTF-8"));
        }
        ByteArrayOutputStream klOut = new ByteArrayOutputStream();
        HelperDiag.writeKeyLayouts(klOut, klDir);
        String klText = klOut.toString("UTF-8");
        check(klText.contains("daudio_key.kl") && klText.contains("SHORTCUT_CUSTOM") && !klText.contains("Generic.kl"),
            "daudio_*.kl 키배치표 선별 읽기");

        ByteArrayOutputStream repOut = new ByteArrayOutputStream();
        HelperDiag.write(repOut, "20261227-105500",
            "[핵심 요약]\nbrand=kia\nleak_test=010-1234-5678 46576511:12961784 AA:BB:CC:DD:EE:FF\n", 120L);
        String rep = repOut.toString("UTF-8");
        check(rep.contains("0-vehicle.txt") && rep.contains("brand=kia") && rep.contains("snapshotAgeMs=120"), "0-vehicle.txt 본문 포함");
        check(!rep.contains("010-1234-5678") && !rep.contains("46576511") && !rep.contains("AA:BB:CC:DD:EE:FF"),
            "0-vehicle.txt 앱 보고서 이중 마스킹");

        System.out.println("V182_HELPER_DIAG_OK " + n);
    }
}
'''

def main():
    with tempfile.TemporaryDirectory(prefix="k8-v182-") as td:
        t = Path(td)
        (t / "VehicleDiagHelperTest.java").write_text(HELPER_TEST, encoding="utf-8")
        out = t / "classes"
        out.mkdir()
        srcs = [
            str(t / "VehicleDiagHelperTest.java"),
            str(H / "LogMask.java"),
            str(H / "NaviInfoWatch.java"),
            str(H / "HelperDiag.java"),
        ]
        subprocess.run([str(JDK / "javac"), "-encoding", "UTF-8", "-d", str(out)] + srcs, check=True)
        subprocess.run([str(JDK / "java"), "-Dfile.encoding=UTF-8", "-Dstdout.encoding=UTF-8",
                        "-cp", str(out), "io.github.k8home.helper.VehicleDiagHelperTest", str(t)], check=True)

    # 소스 정적 점검: 위험한 개인정보/쓰기 getter가 VehicleDiagReport에 호출되지 않았는지 확인
    vdr = (S / "VehicleDiagReport.java").read_text(encoding="utf-8")
    for banned in ("getCcuIMEI", "getCcuMsisdn", "getDigitalKeyData", "getEvse_ID1", "getCCM_PCID1", "setFrontClimateControl("):
        assert banned not in vdr, f"금지 항목이 VehicleDiagReport에 포함됨: {banned}"
    assert "private static final String TAG = \"K8Diag\"" in vdr
    print("  OK VehicleDiagReport 금지 호출 0건 & K8Diag 태그 확인")
    print("V182_ALL_DIAG_TESTS_OK")

if __name__ == "__main__":
    main()
