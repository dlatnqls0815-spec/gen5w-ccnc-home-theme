"""대기열 규칙(ReportQueue)과 공개 묶음 차단을 PC에서 시험한다. 네트워크를 쓰지 않는다. 사용: python tools/drive_reports/test_queue.py"""
import io, os, subprocess, sys, tempfile, zipfile
from pathlib import Path
ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "tools"))
TEST = r'''
package io.github.k8home;
import java.io.*; import java.util.*;
public class QueueTest {
  static int n; static long T = 1798400000000L;
  static void check(boolean ok, String what) { n++; if (!ok) throw new AssertionError(what); System.out.println("  OK " + what); }
  static String id() { return UUID.randomUUID().toString().replace("-", ""); }
  static File fresh(String base, String name) { File f = new File(base, name); f.mkdirs(); return f; }
  static String body(ReportQueue.Item i) throws Exception { return new String(ReportQueue.read(i, 6144), "UTF-8"); }
  public static void main(String[] a) throws Exception {
    ReportQueue q = new ReportQueue(fresh(a[0], "clock"));
    q.add(true, "Boot", 1767260000000L, id(), "boot".getBytes()); q.add(false, "m", T, id(), "mark".getBytes());
    check(q.list().size() == 2 && !ReportQueue.expired(q.list().get(0), T), "차 시계가 1월 1일일 때 저장한 기록은 시계가 맞아도 기한 지남으로 안 봄");
    check(!ReportQueue.expired(q.list().get(1), 1767260000000L), "지금 시계가 틀리면 기한을 따지지 않음");
    check(ReportQueue.expired(q.list().get(1), T + ReportQueue.KEEP_MS + 1) && !ReportQueue.expired(q.list().get(1), T + ReportQueue.KEEP_MS), "두 시각이 맞으면 7일 기한");
    check(body(q.list().get(0)).equals("boot"), "순서는 시계가 아니라 저장한 순서");
    q.add(false, "m", T + 9 * 86400000L, id(), "new".getBytes());
    List<ReportQueue.Item> order = q.sendOrder(T + 9 * 86400000L);
    check(body(order.get(order.size() - 1)).equals("mark") && order.size() == 3, "기한 지난 것은 지우지 않고 맨 뒤로");

    q = new ReportQueue(fresh(a[0], "same"));
    for (int i = 0; i < 100; i++) q.add(true, "NPE|A.b:1", T + i, id(), ("c" + i).getBytes());
    check(q.list().size() == 1 && q.list().get(0).count == 100 && body(q.list().get(0)).equals("c99"), "같은 오류 100번은 한 건, 횟수 100, 내용은 최근 것");
    ReportQueue.Item sending = q.list().get(0);
    q.add(true, "NPE|A.b:1", T, id(), "again".getBytes()); sending.file.delete();
    check(q.list().size() == 1 && q.list().get(0).count == 101 && !q.list().get(0).id.equals(sending.id), "보내는 중에 또 나도 새 번호로 남음");
    q.add(true, "NPE|A.b:2", T, id(), "x".getBytes()); q.add(false, "m", T, id(), "m1".getBytes()); q.add(false, "m", T, id(), "m2".getBytes());
    check(q.list().size() == 4, "다른 오류와 직접 누른 기록은 합치지 않음");

    q = new ReportQueue(fresh(a[0], "full"));
    for (int i = 0; i < 5; i++) q.add(false, "m", T, id(), ("m" + i).getBytes());
    for (int i = 0; i < 60; i++) q.add(true, "E" + i, T, id(), ("e" + i).getBytes());
    int marks = 0; for (ReportQueue.Item i : q.list()) if (!i.crash) marks++;
    check(q.list().size() == 32 && marks == 5 && body(q.list().get(31)).equals("e59") && body(q.list().get(5)).equals("e33"), "가득 차면 오래된 오류부터 지우고 버그 기록·새 오류는 남김");
    q = new ReportQueue(fresh(a[0], "marks"));
    for (int i = 0; i < 40; i++) q.add(false, "m", T, id(), ("m" + i).getBytes());
    q.add(true, "E", T, id(), "e".getBytes());
    check(q.list().size() == 32 && body(q.list().get(0)).equals("m9"), "버그 기록만 가득하면 가장 오래된 것부터");

    check(ReportQueue.gate(10000, T, true) == 170000 && ReportQueue.gate(180000, T, true) == 0, "시동 3분 뒤부터 보냄");
    check(ReportQueue.gate(200000, T, false) > 0 && ReportQueue.gate(200000, 1767260000000L, true) > 0, "인터넷이 없거나 시계가 틀리면 기다림");
    File d = fresh(a[0], "day"); q = new ReportQueue(d); q.add(true, "E", T, id(), "e".getBytes()); q.add(false, "m", T, id(), "m".getBytes());
    ReportQueue.Item c = q.list().get(0), m = q.list().get(1);
    for (int i = 0; i < 20; i++) q.notePost(T);
    check(!q.mayPost(c, T) && q.mayPost(m, T), "오류는 하루 20건, 버그 기록 몫은 남김");
    q = new ReportQueue(d); for (int i = 0; i < 10; i++) q.notePost(T);
    check(!q.mayPost(m, T) && q.mayPost(c, T + 86400000L) && q.list().size() == 2, "하루 30건, 다시 켜도 기억, 다음 날 풀림");
    new File(d, "x.tmp").createNewFile(); new File(d, "junk.json").createNewFile();
    check(q.list().size() == 2 && !new File(d, "x.tmp").exists(), "쓰다 꺼진 조각 정리");
    boolean big = false; q.add(false, "m", T, id(), new byte[7000]); try { ReportQueue.read(q.list().get(2), 6144); } catch (IOException e) { big = true; }
    check(big, "너무 큰 기록은 읽지 않음");
    System.out.println("QUEUE_OK " + n);
  }
}
'''
def zip_of(items):
    b = io.BytesIO()
    with zipfile.ZipFile(b, "w") as z:
        for k, v in items.items(): z.writestr(k, v)
    return b.getvalue()

def guard():
    from build_nemesis import check_no_drive_profile as check
    clean, bad = zip_of({"assets/index.html": "x"}), zip_of({"assets/drive-reports.json": "{}"})
    check(zip_of({"packages/a.zip": zip_of({"app/k8-home.apk": clean})}), "clean")
    for raw in (bad, zip_of({"packages/a.zip": zip_of({"app/k8-home.apk": bad})})):
        try: check(raw, "bad")
        except SystemExit: continue
        raise AssertionError("전송 설정이 든 묶음을 막지 못함")
    print("  OK 전송 설정이 든 APK·묶음은 빌드를 막음")
    from build_nemesis import check_private_owner as private
    mine = ROOT / "private/drive-reports/owner-car"
    apk = lambda role, url="https://script.google.com/x": io.BytesIO(zip_of({"assets/drive-reports.json": '{"role":"%s","url":"%s"}' % (role, url)}))
    private(apk("owner"), mine)
    for a, out in ((apk("owner"), ROOT / "deliverables"), (apk("owner"), ROOT / "private/drive-reports/../x"), (apk("guest"), mine),
                   (apk("owner", "LOCALTEST_DISABLED"), mine), (io.BytesIO(clean), mine)):
        try: private(a, out)
        except SystemExit: continue
        raise AssertionError("내 차 전용 묶음 조건을 막지 못함")
    print("  OK 내 차 전용 묶음은 소유자용 APK 로 비공개 폴더에만")

if __name__ == "__main__":
    guard()
    jdk = Path(os.environ.get("JAVA_HOME") or "C:/Program Files/Eclipse Adoptium/jdk-17.0.21.10002-hotspot") / "bin"
    with tempfile.TemporaryDirectory() as t:
        t = Path(t); (t / "QueueTest.java").write_text(TEST, encoding="utf8")
        subprocess.run([str(jdk / "javac"), "-encoding", "UTF-8", "-d", str(t / "o"), str(t / "QueueTest.java"),
                        str(ROOT / "src/io/github/k8home/ReportQueue.java")], check=True)
        subprocess.run([str(jdk / "java"), "-Dstdout.encoding=UTF-8", "-cp", str(t / "o"), "io.github.k8home.QueueTest", str(t / "q")], check=True)
