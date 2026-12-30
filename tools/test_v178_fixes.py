"""Unit tests for 1.0.178 (HMG split 1.0.80): BT reboot cover, Initial D left line, AA/CarPlay top pin, Ergo 4-mode popup, AirBlock/DVRS relay."""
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

public final class V178NoticeTest {
    private static void check(boolean cond, String msg) {
        if (!cond) throw new AssertionError("FAILED: " + msg);
    }

    public static void main(String[] args) {
        // 1. AirCirculationEvent matching (top system banner -> right popup)
        check(AirCirculationEvent.isAirNoticeText("쾌적한 실내 환경을 위해 외부 공기를 차단합니다."), "air block");
        check(AirCirculationEvent.isAirNoticeText("쾌적한 실내 환경을 위해 창문을 닫고 외부 공기를 차단합니다."), "air block win");
        check(AirCirculationEvent.isAirNoticeText("터널에 진입하여 외부 공기를 차단합니다."), "tunnel");
        check(AirCirculationEvent.isAirNoticeText("터널에 진입하여 외부 공기를 차단합니다. 창문이 닫힙니다."), "tunnel win");
        check(AirCirculationEvent.isAirNoticeText("공기청정모드가 실행되어 외부 공기를 차단합니다."), "air clean block");
        check(AirCirculationEvent.isAirNoticeText("와셔액 냄새 유입을 줄이기 위해 내부 공기 순환 모드로 전환합니다."), "washer");
        check(AirCirculationEvent.isAirNoticeText("지능형 공기 순환이 시작됩니다."), "smart vent");
        check(AirCirculationEvent.isAirNoticeText("오토 디포그 기능 작동으로 외부 공기 차단을 해제합니다."), "auto defog clear");
        check(!AirCirculationEvent.isAirNoticeText("배터리가 부족합니다."), "unrelated system notice rejected");
        check(!AirCirculationEvent.isAirNoticeText(""), "empty rejected");
        check(!AirCirculationEvent.isAirNoticeText(null), "null rejected");

        // 2. StockNoticeKind matching (ClimateNotification, SYSTEM_AIR, DVRS tag & null tag)
        check(StockNoticeKind.match("com.hkmc.telematics.service.apps.climate", "ClimateNotification", 1) == StockNoticeKind.CLIMATE_OSD, "climate tag");
        check(StockNoticeKind.match("com.hkmc.telematics.service.apps.climate", null, 99) == StockNoticeKind.CLIMATE_OSD, "climate null tag");
        check(StockNoticeKind.match("com.hkmc.telematics.service.apps.climate", "ClimateNotification_SmartVent", 15) == StockNoticeKind.SMART_VENT, "smartvent");
        check(StockNoticeKind.match("android", null, 7) == StockNoticeKind.SYSTEM_AIR, "android null tag -> SYSTEM_AIR");
        check(StockNoticeKind.match("android", "any", 7) == StockNoticeKind.SYSTEM_AIR, "android any tag -> SYSTEM_AIR");
        check(StockNoticeKind.match("com.daudio.app.dvrs", "DVRS_OSD_TAG", 10) == StockNoticeKind.BUILTIN_CAM, "dvrs tag");
        check(StockNoticeKind.match("com.daudio.app.dvrs", null, 10) == StockNoticeKind.BUILTIN_CAM, "dvrs null tag");
        check(StockNoticeKind.CLIMATE_OSD.isAir() && StockNoticeKind.SYSTEM_AIR.isAir() && StockNoticeKind.SMART_VENT.isAir(), "air kinds");
        check("공조".equals(StockNoticeKind.heading(StockNoticeKind.CLIMATE_OSD)), "climate heading");
        check("공조".equals(StockNoticeKind.heading(StockNoticeKind.SYSTEM_AIR)), "system air heading");
        check("빌트인 캠".equals(StockNoticeKind.heading(StockNoticeKind.BUILTIN_CAM)), "dvrs heading");
        check(StockNoticeKind.CARPLAY_CONNECTED.isProjection() && StockNoticeKind.ANDROID_AUTO_CONNECTED.isProjection()
            && StockNoticeKind.ANDROID_AUTO_OSD.isProjection() && StockNoticeKind.CARPLAY_STATUS.isProjection(), "projection kinds");
        check(!StockNoticeKind.BLUETOOTH.isProjection() && !StockNoticeKind.BUILTIN_CAM.isProjection(), "non-projection kinds");

        // 3. AA / CarPlay popup position pinned to top (y=12)
        BluetoothConnectionNotice.Layout homeLayout = new BluetoothConnectionNotice.Layout(94, 635, true, false);
        BluetoothConnectionNotice.overNavi = false;
        int[] homeNormal = BluetoothConnectionNotice.bannerGeometry(homeLayout, false);
        int[] homeProj = BluetoothConnectionNotice.bannerGeometry(homeLayout, true);
        check(homeNormal != null && homeNormal[1] == 95, "home normal banner keeps y=95: " + Arrays.toString(homeNormal));
        check(homeProj != null && homeProj[1] == 12, "AA/CarPlay banner pinned to top y=12: " + Arrays.toString(homeProj));
        BluetoothConnectionNotice.overNavi = true;
        int[] overNaviBounds = BluetoothConnectionNotice.bannerGeometry(homeLayout, false);
        check(overNaviBounds != null && overNaviBounds[1] == 12, "overNavi/CarPlay/AA banner pinned to top y=12: " + Arrays.toString(overNaviBounds));
        BluetoothConnectionNotice.overNavi = false;

        // 4. ErgoSeatNotice mode detection (all 4 functions)
        check(ErgoSeatNotice.detectSelectedIndex(null, "골반의 좌우 운동을 실행합니다.") == 0, "ergo pelvic kr");
        check(ErgoSeatNotice.detectSelectedIndex(null, "허리의 전후 운동을 실행합니다.") == 1, "ergo lumbar kr");
        check(ErgoSeatNotice.detectSelectedIndex(null, "전신의 피로 완화 운동을 실행합니다.") == 2, "ergo whole kr");
        check(ErgoSeatNotice.detectSelectedIndex(null, "에르고 모션 시트를 종료합니다.") == 3, "ergo off kr");
        check(ErgoSeatNotice.detectSelectedIndex(null, "Performed for pelvic balance.") == 0, "ergo pelvic en");
        check(ErgoSeatNotice.detectSelectedIndex(null, "Performed for lumbar balance.") == 1, "ergo lumbar en");
        check(ErgoSeatNotice.detectSelectedIndex(null, "Performed for whole body balance.") == 2, "ergo whole en");
        check(ErgoSeatNotice.detectSelectedIndex(null, "Stopped Ergo-Motion Seat.") == 3, "ergo off en");

        System.out.println("V178_NOTICE_JVM_OK");
    }
}
"""


def main():
    # 1. Static assertions on Home app & CSS changes
    idx = (ROOT / "assets" / "index.html").read_text(encoding="utf-8")
    assert "border: 1px solid; border-color: inherit; border-left: 0; border-bottom: 0;" in idx, "Initial D double left border fix missing"
    assert "-webkit-transform: translateZ(0) scaleX(.6667);" in idx, "hcard::before GPU stabilization missing"

    bt_art = (ROOT / "src/io/github/k8home/BluetoothCoverArt.java").read_text(encoding="utf-8")
    assert "app.getFilesDir(), \"bt-cover-v2\"" in bt_art, "bt-cover-v2 filesDir persistence missing"
    assert "!usedSameArtistFallback && freshForPersist" in bt_art, "cold-boot persistToDisk fix missing"
    assert "[phone_0B_noread]" in bt_art, "0B noread diagnostic missing"

    cs = (ROOT / "src/io/github/k8home/CoverStore.java").read_text(encoding="utf-8")
    assert "app.getFilesDir(), \"cover-store-v1\"" in cs, "CoverStore filesDir persistence missing"

    mcc = (ROOT / "src/io/github/k8home/MediaCoverController.java").read_text(encoding="utf-8")
    assert "!\"bt\".equals(currentSource) || priority == PRIO_BROADCAST" in mcc, "BT broadcast persist missing"

    pgs = (ROOT / "src/io/github/k8home/PopupGuardService.java").read_text(encoding="utf-8")
    assert "captureEarlyBtCover(next)" in pgs, "PopupGuardService early BT cover capture missing"

    home = (ROOT / "src/io/github/k8home/HomeActivity.java").read_text(encoding="utf-8")
    assert "boolean guardHasArt = live.artworkBytes != null" in home, "HomeActivity adoptLatestMedia same-track art adoption missing"

    cph = (ROOT / "src/io/github/k8home/CallPopupHost.java").read_text(encoding="utf-8")
    assert "k8_bt_cover_push" in cph and "ingestSplitBtCover" in cph, "CallPopupHost split BT cover ingest missing"
    assert "\"system_server\", \"android\"" in cph, "CallPopupHost system_server notice sender missing"

    bb = (ROOT / "helper/src/io/github/k8home/helper/BlackBox.java").read_text(encoding="utf-8")
    for tag in ("AvrcpControllerService:I", "MobisAvrcpControllerService:I", "BluetoothAvrcpCT:I"):
        assert tag in bb, f"BlackBox missing {tag}"
    assert "redactMac(s)" in bb, "BlackBox MAC redaction missing"

    # 2. JVM execution test for split notice classes
    notice_dir = ROOT / "tools" / "k8_split" / "notice"
    stubs = ROOT / "private" / "blackr-theme" / "stubs" / "hmgapi" / "hook"
    with tempfile.TemporaryDirectory() as tmp:
        tmp_path = Path(tmp)
        test_java = tmp_path / "V178NoticeTest.java"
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
            ["java", "-ea", "-cp", f"{tmp_path}{os.pathsep}{ANDROID_JAR}", "kr.blackr.split.hook.V178NoticeTest"]
        ).decode("utf-8")
        assert "V178_NOTICE_JVM_OK" in out, f"Unexpected output: {out}"
    print("ALL_V178_TESTS_PASSED")


if __name__ == "__main__":
    main()
