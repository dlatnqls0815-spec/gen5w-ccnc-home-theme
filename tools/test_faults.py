"""앱 멈춤·분할 화면·도우미 오류 감지(FaultWatch) PC 시험.
사용: python tools/test_faults.py [--logs <실차 로그 zip> ...]   (실차 로그는 읽기만 하고 결과 줄 수와 종류만 보여 준다)"""
import argparse, os, re, subprocess, tempfile, zipfile
from pathlib import Path
ROOT = Path(__file__).resolve().parents[1]
H = ROOT / "helper/src/io/github/k8home/helper"
TEST = r'''
package io.github.k8home.helper;
import java.io.*; import java.util.*; import java.nio.file.*;
public class FaultTest {
  static int n; static File dir, store, traces; static FaultWatch w; static long wall = 1798416000000L;
  static void check(boolean ok, String what) { n++; if (!ok) throw new AssertionError(what + " / " + rows()); System.out.println("  OK " + what); }
  static List<String> rows() { try { return store.exists() ? Files.readAllLines(store.toPath()) : new ArrayList<String>(); } catch (IOException e) { throw new RuntimeException(e); } }
  static void fresh() { store.delete(); w = new FaultWatch(store, traces); }
  static void feed(String lv, String tag, int pid, String... body) { for (String b : body) w.see("12-28 09:00:00.000 " + lv + "/" + tag + "(" + String.format("%5d", pid) + "): " + b, wall, 500); }
  static void done() { w.endTurn(); w.endTurn(); w.endTurn(); }
  static String one() { List<String> r = rows(); return r.size() == 1 ? r.get(0).split("\\|", 4)[3] : r.toString(); }
  static void trace(String s) throws IOException { Files.write(traces.toPath(), s.getBytes("UTF-8")); traces.setLastModified(wall - 3000); }
  public static void main(String[] a) throws Exception {
    dir = new File(a[0]); dir.mkdirs(); store = new File(dir, "faults.txt"); traces = new File(dir, "traces.txt");
    String tr = "\n----- pid 700 at 2026-12-28 09:00:00 -----\nCmd line: com.other\n\nDALVIK THREADS:\n\"main\" prio=5 tid=1 WAIT\n  at com.other.Secret.x(Secret.java:1)\n  at android.app.ActivityThread.main(ActivityThread.java:5017)\n----- end 700 -----\n"
      + "\n----- pid 900 at 2026-12-28 09:00:00 -----\nCmd line: io.github.k8home\n\nDALVIK THREADS:\n\"main\" prio=5 tid=1 TIMED_WAIT\n  | group=\"main\" sCount=1\n"
      + "  at android.os.BinderProxy.transact(Native Method)\n  at android.app.X.call(X.java:55)\n  at io.github.k8home.StockCabin.read(StockCabin.java:321)\n  at io.github.k8home.NavBarService$12.run(NavBarService.java:777)\n  at android.os.Handler.handleCallback(Handler.java:733)\n  at android.app.ActivityThread.main(ActivityThread.java:5017)\n\n"
      + "\"other\" prio=5 tid=9\n  at io.github.k8home.Nope.x(Nope.java:9)\n----- end 900 -----\n";
    trace(tr); fresh();
    feed("E", "ActivityManager", 663, "ANR in io.github.k8home (io.github.k8home/.HomeActivity)", "PID: 900", "Reason: Input dispatching timed out (Waiting because 010-1234-5678)", "Load: 1.0"); done();
    check(one().equals("ThemeAnrInputError|BinderProxy.transact:-2,X.call:55,Handler.handleCallback:733,StockCabin.read:321,NavBarService$12.run:777"), "테마 멈춤: 종류와 메인 스레드 위치만");
    trace(tr.substring(0, tr.indexOf("----- pid 900")) + "0 cgrp=[x] handle=1\n" + tr.substring(tr.indexOf("  at android.os.BinderProxy"))); fresh();
    feed("E", "ActivityManager", 663, "ANR in io.github.k8home", "PID: 900", "Reason: Input dispatching timed out"); done();
    check(one().contains("StockCabin.read:321") && !one().contains("Secret"), "겹쳐 써서 머리말이 깨져도 번호로 찾음");
    traces.setLastModified(wall - 3600000); fresh();
    feed("E", "ActivityManager", 663, "ANR in io.github.k8home", "Reason: Broadcast of Intent { act=x }"); done();
    check(one().equals("ThemeAnrBroadcastError|"), "예전 멈춤 기록 파일은 쓰지 않음");
    fresh(); feed("E", "ActivityManager", 663, "ANR in com.mnsoft.navi", "Reason: Input dispatching timed out"); done(); check(rows().isEmpty(), "다른 앱 멈춤은 무시");

    fresh(); feed("E", "AndroidRuntime", 1131, "FATAL EXCEPTION: main", "Process: com.mobis.splitscreen.right, PID: 1131", "java.lang.RuntimeException: tel 010-1234-5678", "\tat kr.blackr.split.hook.StockPanelEntry.show(StockPanelEntry.java:88)");
    w.endTurn();   // 여러 줄 기록이 읽기 두 번에 나뉘어 옴
    feed("E", "AndroidRuntime", 1131, "Caused by: java.lang.NullPointerException: secret title", "\tat android.view.View.draw(View.java:5)", "\t... 12 more"); done();
    check(one().equals("SplitHostNullPointerException|View.draw:5,StockPanelEntry.show:88"), "분할 화면 오류: 나뉘어 와도 한 건, 진짜 원인");
    check(!new String(Files.readAllBytes(store.toPath())).matches("(?s).*(010|secret|tel).*"), "오류 원문은 어디에도 안 남음");
    check(w.takeNotes().toString().contains("SplitHostNullPointerException") && w.takeNotes().isEmpty(), "블랙박스 요약 줄은 한 번만");
    fresh(); feed("E", "AndroidRuntime", 50, "*** FATAL EXCEPTION IN SYSTEM PROCESS: k8home-navi", "java.lang.IllegalStateException: x", "\tat io.github.k8home.helper.NaviInfoWatch.run(NaviInfoWatch.java:12)"); done();
    check(one().equals("HelperIllegalStateException|NaviInfoWatch.run:12"), "도우미 오류");
    fresh(); feed("E", "AndroidRuntime", 51, "FATAL EXCEPTION: main", "Process: io.github.k8home, PID: 51", "java.lang.IllegalStateException: x", "\tat io.github.k8home.A.b(A.java:1)");
    feed("E", "AndroidRuntime", 52, "FATAL EXCEPTION: main", "Process: com.stock.app, PID: 52", "java.lang.IllegalStateException", "\tat com.stock.B.c(B.java:1)"); done();
    check(rows().isEmpty(), "앱이 직접 남기는 테마 자바 오류와 남의 오류는 무시");
    fresh(); feed("E", "AndroidRuntime", 53, "FATAL EXCEPTION: main", "Process: com.hmg.launcher, PID: 53", "java.lang.StackOverflowError", "\tat kr.blackr.split.core.PhoneState.get(PhoneState.java:3)"); done();
    check(one().startsWith("HostStackOverflowError|"), "다른 순정 앱 안에서 돈 우리 코드의 오류");

    fresh(); feed("I", "DEBUG", 163, "pid: 5376, tid: 5376, name: ps  >>> ps <<<", "signal 13 (SIGPIPE), code -6", "    #00  pc 000225cc  /system/lib/libc.so (write+12)");
    feed("I", "DEBUG", 163, "pid: 1131, tid: 2080, name: Binder_7  >>> com.mobis.splitscreen.right <<<", "signal 11 (SIGSEGV), code 1 (SEGV_MAPERR), fault addr 00020176", "backtrace:", "    #00  pc 00000190  /dev/ashmem/dalvik-jit-code-cache (deleted)", "    #01  pc 0007b82d  /system/lib/libdvm.so (x+1)"); done();
    check(one().equals("SplitHostNativeSIGSEGVError|dalvik_jit_code_cache.pc00000190:0,libdvm_so.pc0007b82d:0"), "분할 프로세스 네이티브 종료(ps 종료는 무시)");

    long s1 = Long.parseLong(w.next(0).split("\\|")[0]);
    check(w.next(0).startsWith(s1 + "|") && new FaultWatch(store, traces).next(0).startsWith(s1 + "|"), "받았다고 하기 전에는 도우미가 다시 떠도 보관");
    check(w.next(s1).equals("none") && !store.exists() && w.next(0).equals("none"), "받았다고 하면 지움");
    for (int i = 0; i < 20; i++) { feed("E", "ActivityManager", 663, "ANR in kr.blackr.customsplit", "Reason: Executing service x"); done(); }
    Set<String> ids = new HashSet<String>(); for (String r : rows()) ids.add(r.split("\\|")[0]);
    check(rows().size() == FaultWatch.KEEP && ids.size() == FaultWatch.KEEP && store.length() < 65536, "최근 8건만, 번호 안 겹침");
    Files.write(store.toPath(), "garbage\n1|2\n".getBytes()); check(w.next(0).equals("none"), "망가진 파일은 버림");
    String d = "12-28 09:00:00.000 I/DEBUG   (  163): ";
    check(LogRing.noise(d + "    r0 ffffffe0  r1 b71bc0a0") && LogRing.noise(d + "*** *** ***") && LogRing.noise(d + "    #00  78f25a98  00000000")
      && !LogRing.noise(d + "    #00  pc 00000190  /system/lib/libc.so") && !LogRing.noise(d + "signal 11 (SIGSEGV)") && !LogRing.noise(d + "pid: 1, tid: 1, name: x  >>> x <<<"), "블랙박스에서 메모리 덤프만 뺌");
    check(!LogRing.noise(d + "pid: 1, tid: 2, name: Binder_7  >>> com.mobis.splitscreen.right <<<") && !LogRing.noise(d + "    r4 778ac3fa  r5 784ccf34")
      && !LogRing.noise(d + "    ip 787d8a2b  sp 78f25a98  lr 787e6831  pc 7876b190  cpsr 800e0010") && LogRing.noise(d + "    d0  006c006f00460064")
      && LogRing.noise(d + "memory near r4:") && LogRing.noise(d + "    778ac3d8 001420f4") && !LogRing.noise(d + "memory near r5:")
      && !LogRing.noise(d + "    784ccf34 6f59bcf1") && LogRing.noise(d + "memory near r6:") && LogRing.noise(d + "    73578350 6ed95f48")
      && !LogRing.noise(d + "pid: 1, tid: 1, name: ps  >>> ps <<<") && LogRing.noise(d + "    r0 ffffffe0"), "우리 프로세스의 종료는 핵심 값만 남김");
    System.out.println("FAULTS_OK " + n);
    for (int i = 1; i < a.length; i++) {
      fresh(); List<String> all = Files.readAllLines(Paths.get(a[i])); long before = 0, after = 0; int notes = 0; Set<String> kinds = new TreeSet<String>(); long t0 = System.nanoTime();
      for (int k = 0; k < all.size(); k++) { String s = all.get(k); w.see(s, wall, 1); if (k % 500 == 0) { w.endTurn(); for (String x : w.takeNotes()) { notes++; kinds.add(x); } } }
      long us = (System.nanoTime() - t0) / 1000; done(); for (String x : w.takeNotes()) { notes++; kinds.add(x); }
      for (String s : all) { int b = s.getBytes("UTF-8").length + 1; before += b; if (!LogRing.noise(s)) after += b; }
      System.out.println("  실차 " + all.size() + "줄: 감지 " + notes + " " + kinds + " · 줄당 " + us * 1000 / all.size() + "ns · 블랙박스 " + before / 1024 + "→" + after / 1024 + "KB");
    }
  }
}
'''
def main():
    ap = argparse.ArgumentParser(description=__doc__); ap.add_argument("--logs", nargs="*", default=[]); a = ap.parse_args()
    jdk = Path(os.environ.get("JAVA_HOME") or "C:/Program Files/Eclipse Adoptium/jdk-17.0.21.10002-hotspot") / "bin"
    with tempfile.TemporaryDirectory() as t:
        t = Path(t); (t / "FaultTest.java").write_text(TEST, encoding="utf8")
        subprocess.run([str(jdk / "javac"), "-encoding", "UTF-8", "-d", str(t / "o"), str(t / "FaultTest.java"), *[str(H / f) for f in ("FaultWatch.java", "LogMask.java", "LogRing.java")]], check=True)
        texts = []
        for i, z in enumerate(a.logs):
            f = t / f"{i}.txt"; f.write_bytes(zipfile.ZipFile(z).read("2-blackbox.txt").decode("utf8", "replace").encode("utf8")); texts.append(str(f))
        subprocess.run([str(jdk / "java"), "-Dstdout.encoding=UTF-8", "-cp", str(t / "o"), "io.github.k8home.helper.FaultTest", str(t / "q"), *texts], check=True)
if __name__ == "__main__": main()
