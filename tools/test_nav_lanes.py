"""차량·에뮬레이터 없이 실제 도우미의 순정 차선 기록 해석과 만료를 검사한다."""
from pathlib import Path
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[1]
SOURCE = ROOT / "helper/src/io/github/k8home/helper/NaviInfoWatch.java"

PROBE = r"""
package io.github.k8home.helper;

class KeyHelper {
    static void log(String message) {}
    static void closeProcess(Process p) {}
}

class LaneProbe {
    static final long NOW = 100000;
    static final String PREFIX = "[NEngRG][P][Lane][123] rd:171 ";
    static final String NORMAL = "[lane:0 level:0 vari:0 over:1 skip:0 dir:0 idx:1 valid:3]";
    static final String RIGHT = "[lane:0 level:0 vari:0 over:1 skip:0 dir:3 idx:3 valid:2]";
    static final String LEFT = "[lane:0 level:0 vari:0 over:2 skip:0 dir:9 idx:39 valid:2 dir:6 idx:56 valid:3]";
    static final String LANES = PREFIX + NORMAL + NORMAL + NORMAL + RIGHT + " RHD:0";

    static String turn(int ico) { return turn(ico, 171); }
    static String turn(int ico, int rd) {
        return "[NEngRG][P][TBT][Items] typ:0 1 rd:" + rd + " sd:532 rt:2 ico:" + ico
            + " way:0 item:1 dn:도로 pn:시험 rotExit:0 angle:313 soc:255";
    }
    static void expect(long now, String lanes) {
        String result = NaviInfoWatch.answerTbt(now);
        if (!result.startsWith("ok ") || (lanes.isEmpty() ? result.contains("\tC ") : !result.endsWith("\tC " + lanes)))
            throw new AssertionError("차선 " + lanes + " / " + result);
    }
    static final String STRAIGHT = "[lane:0 level:0 vari:0 over:1 skip:0 dir:0 idx:1 valid:1]";
    public static void main(String[] args) {
        NaviInfoWatch.resetForTest();
        NaviInfoWatch.feed(turn(2), NOW);
        expect(NOW, "");
        // 회전 교차로: 4차선 우회전 추천, 회전 m 가 줄면 남은 거리도 준다
        NaviInfoWatch.feed(LANES, NOW);
        expect(NOW, "03,03,03,22 171");
        NaviInfoWatch.feed(turn(2, 100), NOW + 5000);
        expect(NOW + 5000, "03,03,03,22 100");
        NaviInfoWatch.feed("[NEngRG][S][Lane][Callback] Guide end.", NOW + 6000);
        expect(NOW + 6000, "");
        // 직진 교차로(회전은 500 m 뒤): 직진 차로(valid:1)만 경로, 교차로를 15 m 넘게 지나면 끝
        NaviInfoWatch.feed(turn(2, 500), NOW + 7000);
        NaviInfoWatch.feed(PREFIX + LEFT.replace("valid:2", "valid:3") + STRAIGHT + STRAIGHT + " RHD:0", NOW + 7000);
        expect(NOW + 7000, "1353,01,01 171");
        NaviInfoWatch.feed(turn(2, 340), NOW + 15000);
        expect(NOW + 15000, "1353,01,01 11");
        NaviInfoWatch.feed(turn(2, 310), NOW + 17000);
        expect(NOW + 17000, "");
        // 실차 vari:1, 모르는 방향은 뺌
        NaviInfoWatch.feed(turn(2), NOW + 20000);
        NaviInfoWatch.feed(PREFIX + NORMAL + NORMAL + RIGHT.replace("vari:0", "vari:1") + " RHD:0", NOW + 20000);
        expect(NOW + 20000, "03,03,22 171");
        NaviInfoWatch.feed(PREFIX + NORMAL + RIGHT.replace("dir:3", "dir:8") + " RHD:0", NOW + 20000);
        expect(NOW + 20000, "03, 171");
        // 회전이 바뀌면(재탐색) 옛 차선은 버림
        NaviInfoWatch.feed(turn(2), NOW + 20500);
        NaviInfoWatch.feed(LANES, NOW + 20500);
        expect(NOW + 20500, "03,03,03,22 171");
        NaviInfoWatch.feed(turn(1, 900), NOW + 20600);
        expect(NOW + 20600, "");
        for (String invalid : new String[] { LANES.replace("valid:2", "valid:3"), LANES.replace("RHD:0", "RHD:1"),
                LANES.replace("skip:0", "skip:1"), LANES.substring(0, LANES.length()-8), PREFIX + RIGHT + " RHD:0",
                "[NEngRG][P][Lane] keep hide" }) {
            NaviInfoWatch.feed(LANES, NOW + 21000);
            NaviInfoWatch.feed(invalid, NOW + 21000);
            expect(NOW + 21000, "");
        }
        // 1.0.67: 과속카메라·안전운행 'Guide end' 는 회전·차선을 지우지 않는다(실차 19:24:00)
        NaviInfoWatch.resetForTest();
        NaviInfoWatch.feed(turn(2, 129), NOW + 30000);
        NaviInfoWatch.feed(LANES.replace("rd:171", "rd:129"), NOW + 30000);
        NaviInfoWatch.feed("[NEngRG][S][Camera][Callback] Guide end. Event:0x80073", NOW + 30000);
        NaviInfoWatch.feed("[NEngRG][S][Safety][Callback] Guide end. Event:0x80073", NOW + 30000);
        NaviInfoWatch.feed(turn(2, 124), NOW + 30900);
        expect(NOW + 30900, "03,03,03,22 124");
        // 1.0.67: 회전 12 m 앞에서 243 m 앞 교차로 차선을 받고 회전을 지나면(Turn Guide end) 새 회전에 다시 묶어 유지(실차 19:19:41)
        NaviInfoWatch.resetForTest();
        NaviInfoWatch.feed(turn(1, 12), NOW + 40000);
        NaviInfoWatch.feed(LANES.replace("rd:171", "rd:243"), NOW + 40000);
        expect(NOW + 40000, "03,03,03,22 243");
        NaviInfoWatch.feed("[NEngRG][S][Turn][Callback] Guide end. Event:0x60", NOW + 43000);
        NaviInfoWatch.feed(turn(2, 3540), NOW + 43500);
        expect(NOW + 43500, "03,03,03,22 231");
        NaviInfoWatch.feed(turn(2, 3440), NOW + 49000);
        expect(NOW + 49000, "03,03,03,22 131");
        // 같은 상황인데 Guide end 없이 회전만 바뀌어도(회전 지점 근처였으면) 유지
        NaviInfoWatch.resetForTest();
        NaviInfoWatch.feed(turn(1, 12), NOW + 50000);
        NaviInfoWatch.feed(LANES.replace("rd:171", "rd:243"), NOW + 50000);
        expect(NOW + 50000, "03,03,03,22 243");
        NaviInfoWatch.feed(turn(2, 3540), NOW + 51000);
        expect(NOW + 51000, "03,03,03,22 243");
        // 1.0.67: 새 목록 → 차선 줄 → (지난 회전의) JunctionView Guide end 순서면 차선 유지(실차 19:19:41)
        NaviInfoWatch.resetForTest();
        NaviInfoWatch.feed(turn(1, 12), NOW + 60000);
        NaviInfoWatch.feed(turn(2, 3540), NOW + 61000);
        NaviInfoWatch.feed(LANES.replace("rd:171", "rd:243"), NOW + 61000);
        NaviInfoWatch.feed("[NEngRG][S][JunctionView][Callback] Guide end. Event:0x60", NOW + 61000);
        NaviInfoWatch.feed(turn(2, 3534), NOW + 61600);
        expect(NOW + 61600, "03,03,03,22 237");
        System.out.println("추천 차선 검사 통과");
    }
}
"""

if __name__ == "__main__":
    with tempfile.TemporaryDirectory() as tmp:
        test = Path(tmp) / "LaneProbe.java"
        test.write_text(PROBE, encoding="utf-8")
        subprocess.run(["javac", "-encoding", "UTF-8", "-d", tmp, str(SOURCE), str(test)], check=True)
        subprocess.run(["java", "-cp", tmp, "io.github.k8home.helper.LaneProbe"], check=True)
