#!/usr/bin/env python3
"""1.0.198(#38) 카플레이 통화 종료 뒤 '통화 중' 배너 잔류: CallTracker 순서 시험(PC) + 배선 확인."""
import os, pathlib, shutil, subprocess, sys, tempfile

ROOT = pathlib.Path(__file__).resolve().parent.parent
SRC = ROOT / "src/io/github/k8home"
DRIVER = r'''
package io.github.k8home;
public final class CallTrackerCheck {
    static final String BT = CallTracker.BLUETOOTH, CP = CallTracker.CARPLAY;
    static int bad;
    static void ok(String name, boolean v) { if (!v) { bad++; System.out.println("FAIL " + name); } }
    public static void main(String[] a) {
        CallTracker t = new CallTracker();
        t.update(CP, 1, "A", 1000); t.update(CP, 2, "A", 3000);
        ok("starts at connect", t.current().startedAt == 3000);
        ok("carplay end", t.end(CP) && !t.active());

        // 카플레이·블루투스가 같은 통화를 번갈아 알림: 어느 순서로 끝나도 남지 않는다
        for (int order = 0; order < 2; order++) {
            t = new CallTracker();
            t.update(BT, 6, "", 0); t.update(CP, 1, "A", 100); t.update(BT, 2, "", 200); t.update(CP, 2, "A", 300);
            if (order == 0) t.end(BT); else t.carplayFinished(900);
            ok("other source still shown " + order, t.active() && t.current().source.equals(order == 0 ? CP : BT));
            if (order == 0) t.carplayFinished(900); else t.end(BT);
            ok("both ended " + order, !t.active() && t.current() == null);
        }

        // 다른 출처의 대기 신호는 진행 중 통화를 끄지 않는다
        t = new CallTracker(); t.update(BT, 2, "B", 0);
        t.end(CP); t.carplayFinished(10);
        ok("bt call kept", t.active() && t.current().source.equals(BT));

        // 같은 상태의 1초 신호가 화면 출처를 빼앗지 않는다
        t = new CallTracker(); t.update(CP, 2, "A", 0); t.update(BT, 9, "B", 500); t.update(CP, 2, "A", 1000);
        ok("waiting call stays visible", t.current().source.equals(BT));

        // 끝난 뒤 늦은 신호는 무시, 새 통화는 받는다
        t = new CallTracker(); t.update(CP, 2, "A", 0); t.carplayFinished(5000);
        ok("late tick", t.lateCarplayTick(2, 5200) && !t.lateCarplayTick(1, 5200) && !t.lateCarplayTick(2, 7000));
        t.carplayStarted(); ok("new call accepted", !t.lateCarplayTick(2, 5300));

        // 1초 신호가 끊기면 정리, 한 번만 보내는 유선 통화는 그대로
        t = new CallTracker(); long now = 0;
        for (int i = 0; i < 6; i++) t.update(CP, 2, "A", now += 1000);
        ok("still ticking", !t.expireSilentCarplay(now + 9000));
        ok("silence ends", t.expireSilentCarplay(now + 10001) && !t.active());
        t.update(CP, 1, "A", 0); t.update(CP, 2, "A", 5000);
        ok("wired call kept", !t.expireSilentCarplay(5000 + 3600000) && t.active());

        // 블루투스 직접 조회: 통화 중 값을 준 적 없는 차에서는 0 을 믿지 않는다
        t = new CallTracker(); t.update(BT, 2, "B", 0);
        for (int i = 0; i < 20; i++) ok("untrusted zero", !t.bluetoothRead(0));
        ok("unknown", !t.bluetoothRead(-1));
        t.bluetoothRead(2);
        ok("one zero is not enough", !t.bluetoothRead(0) && t.active());
        t.bluetoothRead(2); t.bluetoothRead(0);
        ok("two zeros end", t.bluetoothRead(0) && !t.active());
        System.out.println(bad == 0 ? "CALL_TRACKER_OK" : "bad=" + bad);
        System.exit(bad == 0 ? 0 : 1);
    }
}
'''


def tool(name):
    home = os.environ.get("JAVA_HOME")
    p = pathlib.Path(home, "bin", name + (".exe" if os.name == "nt" else "")) if home else None
    return str(p) if p and p.exists() else shutil.which(name) or sys.exit(name + " 없음")


def main():
    with tempfile.TemporaryDirectory() as d:
        drv = pathlib.Path(d, "CallTrackerCheck.java")
        drv.write_text(DRIVER, encoding="utf-8")
        subprocess.check_call([tool("javac"), "-encoding", "UTF-8", "-d", d, str(SRC / "CallTracker.java"), str(drv)])
        subprocess.check_call([tool("java"), "-cp", d, "io.github.k8home.CallTrackerCheck"])
    guard = (SRC / "PopupGuardService.java").read_text(encoding="utf-8")
    home = (SRC / "HomeActivity.java").read_text(encoding="utf-8")
    assert '"com.daudio.app.dipo.callstatus"' in guard and "filter.addAction(CARPLAY_CALL_STATUS)" in guard
    assert "!callSource.equals(src)) return;" not in guard, "다른 출처라고 종료 신호를 버리면 안 됨"
    assert "PopupGuardService.isRunning() || PopupGuardService.callActive" in home
    print("v1.0.198 calls OK")


if __name__ == "__main__":
    main()
