"""Unit tests for 1.0.188 (HMG split 1.0.82):
1. ErgoSeatNotice zero-peek preHide + delayed exit restore + mSeatPosition direct mapping + bottom guide text removed.
2. BluetoothConnectionNotice bottom padding clearance (26px) above 6px timer bar.
3. Home map swipe responsiveness (Map2dView.setSwipePaused, MapMotionView passive tap passthrough, HomeActivity INVISIBLE + 0ms pause, index.html quickSwipe).
4. Home 2D map car icon size unified to stock ccNC home map (80px @ 1920x720, CAR_R=40f) across all 6 themes.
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

public final class V188FixTest {
    private static void check(boolean cond, String msg) {
        if (!cond) throw new AssertionError("FAILED: " + msg);
    }

    public static void main(String[] args) {
        // 1. Direct mSeatPosition (1..4) -> pill index (0..3)
        check(ErgoSeatNotice.seatPositionToIndex(1) == 0, "pos 1 -> pelvic(0)");
        check(ErgoSeatNotice.seatPositionToIndex(2) == 1, "pos 2 -> lumbar(1)");
        check(ErgoSeatNotice.seatPositionToIndex(3) == 2, "pos 3 -> whole(2)");
        check(ErgoSeatNotice.seatPositionToIndex(4) == 3, "pos 4 -> off(3)");
        check(ErgoSeatNotice.seatPositionToIndex(0) == -1, "pos 0 -> unknown");
        check(ErgoSeatNotice.seatPositionToIndex(99) == -1, "pos 99 -> unknown");

        // 2. Generic bottom guide must NOT false-match off(3)
        check(ErgoSeatNotice.detectSelectedIndex(null, "버튼을 눌러 원하는 모드를 선택할 수 있으며 기능을 끌 수 있습니다.") == -1,
            "generic bottom guide must not force off(3)");
        check(ErgoSeatNotice.detectSelectedIndex(null, "골반의 좌우 운동을 실행합니다.") == 0, "pelvic guide");
        check(ErgoSeatNotice.detectSelectedIndex(null, "허리의 전후 운동을 실행합니다.") == 1, "lumbar guide");
        check(ErgoSeatNotice.detectSelectedIndex(null, "전신의 피로 완화 운동을 실행합니다.") == 2, "whole guide");
        check(ErgoSeatNotice.detectSelectedIndex(null, "에르고 모션 시트를 종료합니다.") == 3, "off guide");

        System.out.println("V188_NOTICE_JVM_OK");
    }
}
"""


def main():
    # 1. Ergo & AirCleaning zero-peek & no bottom guide text
    ergo = (ROOT / "tools/k8_split/notice/ErgoSeatNotice.java").read_text(encoding="utf-8")
    assert "void preHide(" in ergo, "ErgoSeatNotice missing preHide()"
    assert "veil.leave(" in ergo, "ErgoSeatNotice missing delayed exit restore"
    assert "void restoreStockNow(" in ergo, "ErgoSeatNotice missing restoreStockNow()"
    assert "guideView" not in ergo, "ErgoSeatNotice bottom guideView should be completely removed"
    assert "box.setPadding(26, 20, 26, 26);" in ergo, "ErgoSeatNotice missing 26px bottom padding"

    air = (ROOT / "tools/k8_split/notice/AirCleaningNotice.java").read_text(encoding="utf-8")
    assert "void preHide(" in air, "AirCleaningNotice missing preHide()"
    assert "veil.leave(" in air, "AirCleaningNotice missing delayed exit restore"
    assert "void restoreStockNow(" in air, "AirCleaningNotice missing restoreStockNow()"
    assert "ErgoSeatNotice.hostState(" in air, "AirCleaningNotice missing dedicated-host check"

    bridge = (ROOT / "tools/k8_split/notice/K8NoticeBridge.java").read_text(encoding="utf-8")
    assert "installErgoHook(" in bridge and "ergo.preHide(w, from, showing)" in bridge, "K8NoticeBridge missing synchronous ergo preHide hook"
    assert "installRightSideOsdHook(" in bridge and "air.preHide(w, from, showing)" in bridge and "handleShow" in bridge, "K8NoticeBridge missing synchronous RightSideOsd zero-peek hook (air+ergo)"

    bcn = (ROOT / "tools/k8_split/notice/BluetoothConnectionNotice.java").read_text(encoding="utf-8")
    assert "setPadding(26,20,26,26);" in bcn, "BluetoothConnectionNotice missing 26px bottom padding"

    bld = (ROOT / "tools/k8_split/build.py").read_text(encoding="utf-8")
    import re as _re
    _m = _re.search(r"PACK_VERSION\s*=\s*'1\.0\.(\d+)'", bld)
    assert _m and int(_m.group(1)) >= 82, "split PACK_VERSION must be >= 1.0.82"

    # 2. Home map swipe smoothness & touch passthrough
    mmv = (ROOT / "src/io/github/k8home/MapMotionView.java").read_text(encoding="utf-8")
    assert "handlePassiveTap(" in mmv, "MapMotionView missing handlePassiveTap"
    assert "@Override public boolean onTouchEvent(MotionEvent event) {\n        return false;\n    }" in mmv, "MapMotionView must pass all touches through"

    ha = (ROOT / "src/io/github/k8home/HomeActivity.java").read_text(encoding="utf-8")
    assert "map2dView.setSwipePaused(true);" in ha and "mapSlot.setVisibility(View.INVISIBLE);" in ha, "HomeActivity missing swipe pause / INVISIBLE"
    assert "mapMotion.handlePassiveTap(" in ha, "HomeActivity missing passive map tap dispatch"

    idx = (ROOT / "assets/index.html").read_text(encoding="utf-8")
    assert "now - g.startAt < 450 && absX > 7 && absX > 1.05 * absY" in idx, "index.html quickSwipe tuning missing"

    # 3. Car icon size unified to stock ccNC home map (80px @ 1920x720, CAR_R=40f)
    m2d = (ROOT / "src/io/github/k8home/Map2dView.java").read_text(encoding="utf-8")
    assert "static final float CAR_R = 40f;" in m2d, "Map2dView CAR_R must be 40f (80px diameter = stock ccNC)"
    assert "static float carSolidRadius(int kind)" in m2d, "Map2dView missing per-theme carSolidRadius normalization"
    assert "void setSwipePaused(boolean paused)" in m2d, "Map2dView missing setSwipePaused"

    # 4. JVM test for ErgoSeatNotice
    notice_dir = ROOT / "tools" / "k8_split" / "notice"
    with tempfile.TemporaryDirectory() as tmp:
        tmp_path = Path(tmp)
        test_java = tmp_path / "V188FixTest.java"
        test_java.write_text(JAVA_TEST, encoding="utf-8")
        srcs = [
            notice_dir / "AirCirculationEvent.java",
            notice_dir / "StockNoticeKind.java",
            notice_dir / "UiColors.java",
            notice_dir / "BluetoothNoticeMessage.java",
            notice_dir / "BluetoothNoticeWindow.java",
            notice_dir / "BluetoothConnectionNotice.java",
            notice_dir / "StockOsdVeil.java",
            notice_dir / "ErgoSeatNotice.java",
            test_java,
        ]
        subprocess.run(
            ["javac", "-encoding", "UTF-8", "--release", "8", "-cp", str(ANDROID_JAR), "-d", str(tmp_path), *[str(p) for p in srcs]],
            check=True,
        )
        out = subprocess.check_output(
            ["java", "-ea", "-cp", f"{tmp_path}{os.pathsep}{ANDROID_JAR}", "kr.blackr.split.hook.V188FixTest"]
        ).decode("utf-8")
        assert "V188_NOTICE_JVM_OK" in out, f"Unexpected output: {out}"

    print("ALL_V188_TESTS_PASSED")


if __name__ == "__main__":
    main()
