#!/usr/bin/env python3
"""1.0.151 로그 블랙박스 PC 시험: 개인정보 가림, 파일 순환, 겹친 줄·쏟아지는 줄 처리, 요약, 그리고 소스의 기록 이름이 모두 등록됐는지.
사용: python tools/test_blackbox.py [--speed <실차 로그 txt>]   (JDK 11 이상)"""
import argparse, os, re, subprocess, sys, tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
H = ROOT / "helper/src/io/github/k8home/helper"
TEST = r'''
package io.github.k8home.helper;
import java.io.*; import java.util.*;
public class BlackBoxTest {
  static int n;
  static void check(boolean ok, String what) { n++; if (!ok) throw new AssertionError(what); System.out.println("  OK " + what); }
  static String line(String t, String tag, String body) { return "12-08 " + t + ".123 I/" + tag + "( 1234): " + body; }
  static String all(LogRing r) throws Exception { StringBuilder b = new StringBuilder();
    for (File f : r.files()) b.append(new String(java.nio.file.Files.readAllBytes(f.toPath()), "UTF-8")); return b.toString(); }
  public static void main(String[] a) throws Exception {
    String p = line("15:02:17", "K8Home", "");
    check(LogMask.mask(p + "tel 010-1234-5678 / 01012345678 / +82 10 1234 5678").equals(p + "tel <전화> / <전화> / <전화>"), "전화번호 가림");
    check(LogMask.mask(p + "dev AA:BB:CC:DD:EE:FF up").equals(p + "dev <mac> up"), "블루투스 주소 가림");
    check(LogMask.mask(p + "ip 192.168.0.12/24").equals(p + "ip <ip>/24"), "IP 가림");
    check(LogMask.mask(p + "dest-set lat=37.56651,126.97796").equals(p + "dest-set lat=37.5<위치>,126.9<위치>"), "위치 가림(약 10km 만 남김)");
    check(LogMask.mask(p + "KNAAA0000AA000000").equals(p + "<차대번호>"), "차대번호 가림");
    check(LogMask.mask(line("15:02:17", "ExSL  ", "addr 서울시 중구 세종대로 110 x")).endsWith("addr <가림> x"), "내비 기록의 주소 한글 가림");
    check(LogMask.mask(p + "곡 = 아이브 | LOVE DIVE").contains("아이브"), "테마 기록의 노래 제목은 그대로");
    String keep = p + "freq=95900 w=1826 t=1702011123456 ver=1.0.151 soc=57.5";
    check(LogMask.mask(keep).equals(keep), "주파수·폭·시각·버전은 그대로");

    File d = new File(a[0]); d.mkdirs();
    LogRing r = new LogRing(d, 20000, 4);
    check(r.add(line("15:02:17", "K8Home", "one"), 0) && !r.add(line("15:02:17", "K8Home", "one"), 0), "logcat 재시작으로 겹친 줄은 한 번만");
    check(!r.due(9999) && r.due(10000), "10초마다 모아서 한 번 쓰기");
    for (int i = 0; i < 100; i++) r.add(line("15:02:3" + i % 10, "K8Cabin", "flood " + i), 100);
    r.add(line("15:02:41", "K8Home", "next"), 200);
    r.flush(false);
    String s = all(r);
    check(s.split("flood").length - 1 == LogRing.TAG_LIMIT && s.contains("(K8Cabin 40줄 생략)"), "한 태그가 쏟아지면 10초에 60줄만 + 생략 수 기록");
    r.mark("★★★ 지금 이상해요", 300); check(r.due(300), "표시는 바로 저장"); r.flush(true);
    for (int i = 0; i < 3000; i++) { r.add(String.format("12-08 16:%02d:%02d.000 I/K8Home  ( 1): row %d padding padding padding", i / 60, i % 60, i), 400); if (r.due(400)) r.flush(false); }
    r.flush(false);
    long size = 0; for (File f : r.files()) { size += f.length(); }
    check(r.files().length <= 4 && size <= 4 * 20000 + 40000, "오래된 조각부터 지움(" + r.files().length + "개 " + size + "바이트)");
    check(all(r).contains("row 2999 "), "가장 최근 줄은 남음");
    LogRing again = new LogRing(d, 20000, 4);
    check(!again.add("12-08 16:49:59.000 I/K8Home  ( 1): row 2999 padding padding padding", 0) && again.add(line("17:00:00", "K8Home", "after boot"), 0), "도우미가 다시 떠도 이어 쓰고 겹치지 않음");

    String cp = "12-24 11:30:00.123 E/CarPlay_( 1234): [ DipoService ] SerivceReceiver LAUNCHER_PAGE_CHANGED mLastWigetPage[0], page[0]";
    String rs = "12-24 11:30:00.123 W/ActivityManager(  890): Unable to start service Intent { act=android.intent.action.REMOTE.SPLIT.SERVICE } U=0: not found";
    check(LogRing.noise(cp) && LogRing.noise(rs), "순정이 되풀이하는 뜻 없는 줄은 뺌");
    check(!LogRing.noise(cp.replace("LAUNCHER_PAGE_CHANGED", "connected")) && !LogRing.noise(rs.replace("REMOTE.SPLIT.SERVICE", "OTHER"))
        && !LogRing.noise(line("10:00:00", "K8Home", "LAUNCHER_PAGE_CHANGED")) && !LogRing.noise(""), "다른 줄은 그대로 남김");
    String wf = "12-24 22:12:19.123 D/WifiService(  890): ";
    check(LogRing.noise(wf + "getConfiguredNetworks ModuleVersion") && !LogRing.noise(wf + "setWifiEnabled: false pid=1, uid=1000")
        && !LogRing.noise(wf + "persistWifiApState true"), "Wi-Fi·핫스팟은 켜고 끈 줄만 남김");

    LogSummary sum = new LogSummary();
    for (String x : new String[] {"===== 블랙박스 시작", line("10:00:00", "K8Home", "a"), "★★★ 지금 이상해요 12-08 10:00:05 (map)",
        "12-08 10:00:06.000 I/Choreographer(  9): Skipped 45 frames!  The application may be doing too much work",
        "12-08 10:00:07.000 E/AndroidRuntime(  9): FATAL EXCEPTION: main", "12-08 10:00:08.000 W/K8Media (  9): bad", line("10:00:09", "K8Home", "z")}) sum.see(x);
    String t = sum.text();
    check(t.contains("12-08 10:00:00 ~ 12-08 10:00:09") && t.contains("1번, 가장 긴 것 45장면") && t.contains("FATAL EXCEPTION") && t.contains("(map)") && t.contains("K8Media"), "요약에 범위·끊김·오류·표시");
    System.out.println("BLACKBOX_OK " + n);
    if (a.length > 1) {
      String[] rows = new String(java.nio.file.Files.readAllBytes(new File(a[1]).toPath()), "UTF-8").split("\n");
      for (int k = 0; k < 3; k++) for (String x : rows) LogMask.mask(x);
      long t0 = System.nanoTime(); for (String x : rows) LogMask.mask(x);
      System.out.println("가림 속도(PC): " + rows.length + "줄 " + (System.nanoTime() - t0) / 1000000 + "ms");
    }
  }
}
'''

def main():
    ap = argparse.ArgumentParser(); ap.add_argument("--speed"); a = ap.parse_args()
    src = "\n".join(p.read_text(encoding="utf8", errors="replace") for base in ("src", "helper/src", "tools/k8_split")
                    for p in (ROOT / base).rglob("*.java"))
    used = set(re.findall(r'Log\.[iwe]\("([A-Za-z0-9_]+)"', src)) | set(re.findall(r'TAG\s*=\s*"((?:K8|CustomSplit)[A-Za-z0-9_]+)"', src))
    box = (H / "BlackBox.java").read_text(encoding="utf8")
    listed = {t.split(":")[0] for t in re.findall(r'"([^"]+)"', box[box.index("TAGS = {"):box.index("};", box.index("TAGS = {"))])}
    missing = sorted(t for t in used - listed if not t.endswith("Emu"))
    if missing: sys.exit("블랙박스 태그 목록에 없는 기록: %s" % missing)
    oem_long_tags = {"MobisAvrcpControllerService"}  # 5W 순정 logcat 태그(27자)
    long = [t for t in listed if len(t) > 23 and t not in oem_long_tags]
    if long: sys.exit("태그가 너무 김: %s" % long)
    print("  OK 소스의 기록 이름 %d개가 모두 등록됨" % len(used))
    java = Path(os.environ["JAVA_HOME"]) / "bin" if os.environ.get("JAVA_HOME") else Path("C:/Program Files/Eclipse Adoptium/jdk-17.0.21.10002-hotspot/bin")
    with tempfile.TemporaryDirectory() as t:
        t = Path(t); (t / "BlackBoxTest.java").write_text(TEST, encoding="utf8")
        subprocess.run([str(java / "javac"), "-encoding", "UTF-8", "-d", str(t / "o"), str(t / "BlackBoxTest.java"),
                        *[str(H / f) for f in ("LogMask.java", "LogRing.java", "FaultWatch.java", "LogSummary.java")]], check=True)
        subprocess.run([str(java / "java"), "-Dfile.encoding=UTF-8", "-Dstdout.encoding=UTF-8", "-cp", str(t / "o"), "io.github.k8home.helper.BlackBoxTest", str(t / "box")]
                       + ([a.speed] if a.speed else []), check=True)

if __name__ == "__main__":
    main()
