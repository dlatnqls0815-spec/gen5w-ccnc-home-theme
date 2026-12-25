"""차량 없이 순정 라디오 로그 → 지금 프로그램 해석(도우미 RadioInfoWatch)과 테마 쪽 판정(RadioSchedule 정적 함수)을 검사한다.

줄 모양은 순정 HKMC_RadioGE(v250916)의 로그 문자열 그대로다(utils/bc.java L·M·N, utils/af j(), services/b, 2026-12-23 분석).
실제 편성표가 담긴 실차 로그는 아직 없다: 앞부분(시각·태그·pid)과 getTeleStationName·isCCSActivated 줄만 실차에서 본 것.
"""
from pathlib import Path
import os
import re
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[1]
HELPER = ROOT / "helper/src/io/github/k8home/helper"
SCHEDULE = (ROOT / "src/io/github/k8home/RadioSchedule.java").read_text(encoding="utf-8")
JDK = Path(os.environ.get("JAVA_HOME", r"C:\Program Files\Eclipse Adoptium\jdk-17.0.21.10002-hotspot"))

PROBE = r"""
package io.github.k8home.helper;

class KeyHelper {
    static void log(String message) {}
    static void closeProcess(Process p) {}
}

class RadioProbe {
    static final java.text.SimpleDateFormat F = new java.text.SimpleDateFormat("MM-dd HH:mm:ss.SSS");
    static final String DIR = "/data/data/com.hkmc.av.app.radioge/epg_logo/";
    static long now = System.currentTimeMillis();

    static void raw(long at, String msg) {
        RadioInfoWatch.feed(F.format(new java.util.Date(at)) + " D/HKMC_RadioGE_v250916( 2394): " + msg, now);
    }
    static void program(int i, String code, String title) {
        raw(now, "[EPGManager] : onCompleted() - scheduleDetails[" + i + "] programCode : " + code + " : title : " + title
            + ", imgUrl : https://img.example/a/" + code + ".jpg?x=1");
    }
    static void freq(long at, int f) {
        raw(at, "[EPGManager] : getStationLogo() - frequency : " + f + ", code : 5, stationCode : 1, KeyCode : 50001");
    }
    static void path(long at, String p) { raw(at, "[EPGManager] : getStationLogo() - path : " + p); }
    static void image(long at, String code) {
        raw(at, "[EPGManager] : getStationLogo() - requestImage, programCode : " + code + ", url : https://img.example/a, url : b.jpg".replace(", url : b", "/b"));
    }
    static void is(String want, int kHz, long at) {
        String got = RadioInfoWatch.answer(kHz, at);
        if (!(want.endsWith("*") ? got.startsWith(want.substring(0, want.length() - 1)) : got.equals(want)))
            throw new AssertionError("want " + want + " got " + got);
    }
    static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }

    public static void main(String[] a) throws Exception {
        RadioInfoWatch.resetForTest();
        is("none ccs=-1*", 91900, now);
        program(0, "P0", "굿모닝FM 테이입니다");
        program(1, "P1", "정오의 희망곡 김신영입니다");
        program(2, "P2", "제목 : title : 안에, imgUrl : 이 있어도");
        // 그림이 저장돼 있을 때
        freq(now, 91900); path(now + 1, DIR + "P1###a.jpg");
        is("ok\tP1###a.jpg\t정오의 희망곡 김신영입니다", 91900, now + 10);
        is("none*", 95900, now + 10);                 // 다른 방송 주파수엔 답하지 않는다
        is("none*", 91900, now + 100200);             // 순정이 더 안 찍으면(라디오 끔) 만료
        // 그림이 아직 없을 때: 빈 path + requestImage
        now += 30000; freq(now, 95900); path(now, ""); image(now, "P2");
        is("ok\t-\t제목 : title : 안에, imgUrl : 이 있어도", 95900, now);
        // logcat 을 다시 띄워 옛 줄이 또 와도 지금 값은 그대로
        freq(now - 30000, 91900); path(now - 30000, DIR + "P1###a.jpg");
        is("ok\t-\t제목*", 95900, now);
        // 프로그램이 없는 시간: 주파수 줄만 두 번 → 옛 프로그램을 지운다
        now += 30000; freq(now, 95900); now += 30000; freq(now, 95900);
        is("none*", 95900, now);
        // 제목 줄을 놓친 코드: 답 없음 → 편성표 재확인 줄(teleProgramTitle)로 배움. 다른 주파수·null 은 안 배움
        path(now, DIR + "N1###n.png");
        is("none*", 95900, now);
        String task = "[RadioAppService] : doInBackground() - RefreshAfterEPGRegionSchedulesTask, freq : %d, signal : 50, "
            + "getStationNameKor : MBC FM4U [수도권], getStationNameEng : MBC FM4U [Seoul], teleProgramTitle : %s";
        raw(now, String.format(task, 91900, "다른 방송")); raw(now, String.format(task, 95900, "null"));
        is("none*", 95900, now);
        raw(now, String.format(task, 95900, "새 프로그램"));
        is("ok\tN1###n.png\t새 프로그램", 95900, now);
        // 순정 화면이 정한 이름: 바로 뒤 코드만, 이미 아는 제목은 안 덮음
        now += 30000; raw(now, "[RadioUtils] : setProgrameName() - value : 화면 이름"); freq(now + 5, 95900); path(now + 6, DIR + "N2###n.png");
        is("ok\tN2###n.png\t화면 이름", 95900, now + 10);
        now += 30000; raw(now, "[RadioUtils] : setProgrameName() - value : 틀린 이름"); freq(now + 5, 95900); path(now + 6, DIR + "P1###a.jpg");
        is("ok\tP1###a.jpg\t정오의 희망곡 김신영입니다", 95900, now + 10);
        // 폴더 밖 그림은 이름을 넘기지 않는다
        now += 30000; freq(now, 95900); path(now, "/data/data/com.android.phone/P1###a.jpg");
        is("ok\t-\t정오의*", 95900, now);
        check(RadioInfoWatch.artFile("../x###a.jpg") == null && RadioInfoWatch.artFile("a.jpg") == null
            && RadioInfoWatch.artFile("..") == null && RadioInfoWatch.artFile("P1###a.jpg") != null, "artFile");
        raw(now, "[EPGManager] : isCCSActivated() - isCheckAvailableServiceState  : 3");
        is("none ccs=3*", 91900, now);
        check(RadioInfoWatch.tagOf("D/HKMC_RadioGE_v260911: x").equals("HKMC_RadioGE_v260911"), "tag");
        check(RadioInfoWatch.tagOf("D/HKMC_Radio: x").isEmpty(), "other tag");
        byte[] w = new byte[40]; w[0]='R'; w[1]='I'; w[2]='F'; w[3]='F'; w[4]=32; w[8]='W'; w[9]='E'; w[10]='B'; w[11]='P';
        check(RadioInfoWatch.isImage(w), "webp"); w[4] = 60; check(!RadioInfoWatch.isImage(w), "half-written webp");
        // 저장·다시 읽기(도우미 재시작)
        java.io.File f = new java.io.File(a[0]);
        RadioInfoWatch.save(f); RadioInfoWatch.resetForTest(); RadioInfoWatch.load(f);
        now += 30000; freq(now, 91900); path(now, DIR + "P1###a.jpg");
        is("ok\tP1###a.jpg\t정오의 희망곡 김신영입니다", 91900, now);
        System.out.println("helper ok");
    }
}
"""

THEME = """
import java.util.Locale;
class ThemeProbe {
%s
    static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }
    public static void main(String[] a) {
        check(fmKHz("91.9 MHz") == 91900 && fmKHz("107.7 MHz") == 107700 && fmKHz("91.9MHz") == 91900
            && fmKHz("FM 91.9 MHz") == 91900 && fmKHz("FM1 107.7") == 107700 && fmKHz("91.9") == 91900
            && fmKHz("900 kHz") == 0 && fmKHz("AM 900") == 0 && fmKHz("") == 0 && fmKHz(null) == 0, "kHz");
        check(parseStock("ok\\t-\\t제목")[1].isEmpty() && parseStock("ok\\tP###a\\t제목")[1].equals("P###a"), "reply");
        check(parseStock("wait") == null && parseStock("bad") == null && parseStock("ok\\t-\\t ") == null, "no reply");
        check(sameTitle("정오의 희망곡", "정오의 희망곡, 김신영입니다"), "same");
        check(!sameTitle("정오의 희망곡", "두시의 데이트") && !sameTitle("", "가나"), "different");
        System.out.println("theme ok");
    }
}
"""


def method(name):
    m = re.search(r"    (?:private )?static [\w\[\]]+ " + name + r"\(.*?\n    \}\n", SCHEDULE, re.S)
    return m.group(0)


with tempfile.TemporaryDirectory() as tmp:
    tmp = Path(tmp)
    sdk = tmp / "android/os/SystemClock.java"
    sdk.parent.mkdir(parents=True)
    sdk.write_text("package android.os; public class SystemClock { public static long elapsedRealtime() { return System.nanoTime() / 1000000; } }")
    (tmp / "Probe.java").write_text(PROBE, encoding="utf-8")
    (tmp / "ThemeProbe.java").write_text(THEME % "\n".join(map(method, ("fmKHz", "parseStock", "sameTitle", "plainTitle"))), encoding="utf-8")
    files = [tmp / "Probe.java", tmp / "ThemeProbe.java", sdk, HELPER / "RadioInfoWatch.java", HELPER / "NaviInfoWatch.java"]
    subprocess.run([str(JDK / "bin/javac"), "-encoding", "UTF-8", "-nowarn", "-d", str(tmp / "out")] + list(map(str, files)), check=True)
    java = [str(JDK / "bin/java"), "-Dfile.encoding=UTF-8", "-cp", str(tmp / "out")]
    subprocess.run(java + ["io.github.k8home.helper.RadioProbe", str(tmp / "titles.tsv")], check=True)
    subprocess.run(java + ["ThemeProbe"], check=True)
