"""Unit tests for 1.0.187 (HMG split 1.0.81):
1. K8 (640x720, x=1280) + ECOUI (644x720, x=1276) SS_OSD_Window host matching for ErgoSeatNotice & AirCleaningNotice.
2. Stock Navi (com.mnsoft.navi tag=Java_Layer) tunnel / outside-air-block OSD interception & strict whitelisting.
3. Unified right-top popup styling, day/night sync, and CallPopupHost sender authorization.
"""
import os
from pathlib import Path
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[1]
SDK = Path.home() / ".local" / "share" / "android-sdk"
ANDROID_JAR = SDK / "platforms" / "android-19" / "android.jar"

JAVA_TEST = r"""
package kr.blackr.split.hook;

import java.util.Arrays;

public final class V187NoticeTest {
    private static void check(boolean cond, String msg) {
        if (!cond) throw new AssertionError("FAILED: " + msg);
    }

    public static void main(String[] args) {
        // 1. K8 GL3HEV (non-ECOUI: 640x720, x=1280) & ECOUI (644x720, x=1276) SS_OSD_Window host check
        check(ErgoSeatNotice.isExpectedOsdHost(640, 720, 2046, 1280, 0, 640, 720, 0, 0, 640, 720), "K8 local rect");
        check(ErgoSeatNotice.isExpectedOsdHost(640, 720, 2046, 1280, 0, 640, -1, 1280, 0, 1920, 720), "K8 screen rect + MATCH_PARENT h");
        check(ErgoSeatNotice.isExpectedOsdHost(644, 720, 2046, 1276, 0, 644, 720, 4, 0, 644, 720), "ECOUI local rect");
        check(ErgoSeatNotice.isExpectedOsdHost(644, 720, 2046, 1276, 0, 644, 720, 1280, 0, 1920, 720), "ECOUI screen rect");
        // Mismatched / unsafe hosts must be rejected (fail-closed)
        check(!ErgoSeatNotice.isExpectedOsdHost(640, 720, 2046, 1276, 0, 640, 720, 0, 0, 640, 720), "wrong x for K8");
        check(!ErgoSeatNotice.isExpectedOsdHost(644, 720, 2046, 1280, 0, 644, 720, 4, 0, 644, 720), "wrong x for ECOUI");
        check(!ErgoSeatNotice.isExpectedOsdHost(640, 720, 2003, 1280, 0, 640, 720, 0, 0, 640, 720), "wrong type");
        check(!ErgoSeatNotice.isExpectedOsdHost(1920, 720, 2046, 0, 0, 1920, 720, 0, 0, 1920, 720), "fullscreen rejected");
        check(!ErgoSeatNotice.isExpectedOsdHost(640, 635, 2046, 1280, 0, 640, 635, 0, 0, 640, 635), "wrong height");
        check(!ErgoSeatNotice.isExpectedOsdHost(640, 720, 2046, 1280, 0, 640, 720, 4, 0, 644, 720), "ECOUI rect on K8 window");

        // 2. Stock Navi tunnel / outside-air-block notification kind matching
        check(StockNoticeKind.match("com.mnsoft.navi", "Java_Layer", 1) == StockNoticeKind.NAVI_AIR, "navi Java_Layer id=1");
        check(StockNoticeKind.match("com.mnsoft.navi", "Java_Layer", 731) == StockNoticeKind.NAVI_AIR, "navi Java_Layer ongoing");
        check(StockNoticeKind.match("com.mnsoft.navi", null, 1) == StockNoticeKind.NAVI_AIR, "navi null tag");
        check(StockNoticeKind.match("com.mnsoft.navi", "OtherTag", 1) == null, "navi unrelated tag ignored");
        check(StockNoticeKind.NAVI_AIR.isAir(), "NAVI_AIR isAir");
        check("공조".equals(StockNoticeKind.heading(StockNoticeKind.NAVI_AIR)), "NAVI_AIR heading");

        // 3. AirCirculationEvent strict whitelist (accepts all tunnel/air variants, rejects unrelated Navi OSDs)
        check(AirCirculationEvent.isAirNoticeText("쾌적한 실내 환경을 위해 외부 공기를 차단합니다."), "pleasant air block");
        check(AirCirculationEvent.isAirNoticeText("터널 쾌적한 공기를 위해 외부 공기를 차단합니다."), "tunnel pleasant air block");
        check(AirCirculationEvent.isAirNoticeText("터널에 진입하여 외부 공기를 차단합니다."), "tunnel enter");
        check(AirCirculationEvent.isAirNoticeText("터널에 진입하여 외부 공기를 차단합니다. 창문이 닫힙니다."), "tunnel enter + window");
        check(AirCirculationEvent.isAirNoticeText("터널 진입으로 외부 공기 차단 및 창문을 닫습니다."), "short phrase");
        check(AirCirculationEvent.isAirNoticeText("외부 공기를 차단하고 창문을 닫습니다."), "conjunction phrase");
        check(AirCirculationEvent.isAirNoticeText("외부공기 차단 모드로 전환합니다."), "no space phrase");
        check(AirCirculationEvent.isAirNoticeText("와셔액 냄새 유입을 줄이기 위해 내부 공기 순환 모드로 전환합니다."), "washer");
        check(AirCirculationEvent.isAirNoticeText("내기 순환 모드로 전환합니다."), "inner circulation");
        check(AirCirculationEvent.isAirNoticeText("Blocking outside air for pleasant cabin air."), "english outside air");
        check(AirCirculationEvent.isAirNoticeText("Switching to recirculation mode."), "english recirc");
        // Unrelated Navi OSDs MUST stay untouched on stock UI
        check(!AirCirculationEvent.isAirNoticeText("경로를 재탐색합니다."), "reroute rejected");
        check(!AirCirculationEvent.isAirNoticeText("전방 500m 과속단속 구간입니다."), "camera rejected");
        check(!AirCirculationEvent.isAirNoticeText("목적지 부근입니다. 안내를 종료합니다."), "dest rejected");
        check(!AirCirculationEvent.isAirNoticeText("GPS 신호를 수신할 수 없습니다."), "gps rejected");
        check(!AirCirculationEvent.isAirNoticeText("터널 구간입니다."), "generic tunnel without air action rejected");
        check(!AirCirculationEvent.isAirNoticeText("배터리가 부족합니다."), "battery rejected");

        // 4. Banner geometry (right-top position over Navi y=12, over Home y=95, clearing 94px rail)
        BluetoothConnectionNotice.Layout navLayout = new BluetoothConnectionNotice.Layout(94, 635, true, false);
        BluetoothConnectionNotice.overNavi = true;
        int[] overNav = BluetoothConnectionNotice.bannerGeometry(navLayout, false);
        check(overNav != null && overNav[0] == 24 && overNav[1] == 12 && overNav[2] == 522, "overNavi right-top bounds: " + Arrays.toString(overNav));
        BluetoothConnectionNotice.overNavi = false;
        int[] overHome = BluetoothConnectionNotice.bannerGeometry(new BluetoothConnectionNotice.Layout(0, 635, true, false), false);
        check(overHome != null && overHome[0] == 24 && overHome[1] == 95 && overHome[2] == 616, "overHome right-top bounds: " + Arrays.toString(overHome));

        // 5. Day/night sync via homeNaviNight
        BluetoothConnectionNotice.homeNaviNight = 0;
        check(BluetoothConnectionNotice.isLightTheme(null), "homeNaviNight=0 -> light");
        BluetoothConnectionNotice.homeNaviNight = 1;
        check(!BluetoothConnectionNotice.isLightTheme(null), "homeNaviNight=1 -> dark");
        BluetoothConnectionNotice.homeNaviNight = -1;

        System.out.println("V187_NOTICE_JVM_OK");
    }
}
"""


def main():
    # 1. Static assertions across home app & split hook
    cph = (ROOT / "src/io/github/k8home/CallPopupHost.java").read_text(encoding="utf-8")
    assert '"com.mnsoft.navi"' in cph, "CallPopupHost NOTICE_SENDERS missing com.mnsoft.navi"

    ov = (ROOT / "tools/k8_split/overlay.py").read_text(encoding="utf-8")
    assert '"com.mnsoft.navi".equals(app.packageName)' in ov, "overlay.py StockPanelEntry missing com.mnsoft.navi relay"

    relay = (ROOT / "tools/k8_split/notice/StockNoticeRelay.java").read_text(encoding="utf-8")
    assert "kind==StockNoticeKind.NAVI_AIR" in relay, "StockNoticeRelay missing NAVI_AIR strict whitelist"
    assert "!kind.isAir() && shown!=null && shown.icon!=0" in relay, "StockNoticeRelay should use unified air icon"

    bld = (ROOT / "tools/k8_split/build.py").read_text(encoding="utf-8")
    import re as _re
    _m = _re.search(r"PACK_VERSION\s*=\s*'1\.0\.(\d+)'", bld)
    assert _m and int(_m.group(1)) >= 81, f"tools/k8_split/build.py PACK_VERSION must be >= 1.0.81"

    ergo = (ROOT / "tools/k8_split/notice/ErgoSeatNotice.java").read_text(encoding="utf-8")
    assert "new TimerCard(c)" in ergo and "card.startTimer(" in ergo, "ErgoSeatNotice missing unified timer bar"
    assert "isExpectedOsdHost(" in ergo and "isDedicatedHost(" in ergo, "ErgoSeatNotice missing K8 640x720 host/dedicated check"

    air = (ROOT / "tools/k8_split/notice/AirCleaningNotice.java").read_text(encoding="utf-8")
    assert "ErgoSeatNotice.hostState(" in air and "isExpectedOsdHost(" in ergo, "AirCleaningNotice missing K8 640x720 host check"

    # 2. JVM test for split notice classes
    notice_dir = ROOT / "tools" / "k8_split" / "notice"
    with tempfile.TemporaryDirectory() as tmp:
        tmp_path = Path(tmp)
        test_java = tmp_path / "V187NoticeTest.java"
        test_java.write_text(JAVA_TEST, encoding="utf-8")
        srcs = [
            notice_dir / "AirCirculationEvent.java",
            notice_dir / "StockNoticeKind.java",
            notice_dir / "UiColors.java",
            notice_dir / "BluetoothNoticeMessage.java",
            notice_dir / "BluetoothNoticeWindow.java",
            notice_dir / "BluetoothConnectionNotice.java",
            notice_dir / "StockOsdVeil.java",
            notice_dir / "TimerCard.java",
            notice_dir / "ErgoSeatNotice.java",
            test_java,
        ]
        subprocess.run(
            ["javac", "-encoding", "UTF-8", "--release", "8", "-cp", str(ANDROID_JAR), "-d", str(tmp_path), *[str(p) for p in srcs]],
            check=True,
        )
        out = subprocess.check_output(
            ["java", "-ea", "-cp", f"{tmp_path}{os.pathsep}{ANDROID_JAR}", "kr.blackr.split.hook.V187NoticeTest"]
        ).decode("utf-8")
        assert "V187_NOTICE_JVM_OK" in out, f"Unexpected output: {out}"

    print("ALL_V187_TESTS_PASSED")


if __name__ == "__main__":
    main()
