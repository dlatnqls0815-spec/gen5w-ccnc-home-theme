"""Unit tests for 1.0.189 (HMG split 1.0.83):
1. Ergo & AirCleaning 2nd-press regression fix: no 1200ms static-card self-destruct / blockedSource blacklist,
   in-place update on toggle/cycle, managed OSD sibling acceptance in isDedicatedHost().
2. Public RightSideOsd hooks (d(int,int,boolean), show(int,int), W(View)) for air + ergo + seatpos.
3. Zero-Gravity / Relaxation Comfort Seat (SeatPositionNotice) zero-peek suppression & right-top banner + title normalization.
4. EmuSimOverlay strictly gated behind ro.kernel.qemu=1 (zero impact on real vehicles).
"""
import os
import re
import subprocess
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SDK = Path.home() / ".local" / "share" / "android-sdk"
ANDROID_JAR = SDK / "platforms" / "android-19" / "android.jar"

JAVA_TEST = r"""
package kr.blackr.split.hook;

public final class V189FixTest {
    private static void check(boolean cond, String msg) {
        if (!cond) throw new AssertionError("FAILED: " + msg);
    }

    public static void main(String[] args) {
        check("운전석".equals(SeatPositionNotice.normalizeTitle("운전자")), "운전자 -> 운전석");
        check("동승석".equals(SeatPositionNotice.normalizeTitle("조수석")), "조수석 -> 동승석");
        check("동승석".equals(SeatPositionNotice.normalizeTitle("동승석")), "동승석 유지");
        check("무중력 · 시트".equals(SeatPositionNotice.normalizeTitle("")), "empty -> default");
        check(ErgoSeatNotice.seatPositionToIndex(1) == 3, "ergo 1 -> 3 (off)");
        check(ErgoSeatNotice.seatPositionToIndex(4) == 2, "ergo 4 -> 2 (whole body)");
        System.out.println("V189_NOTICE_JVM_OK");
    }
}
"""


def main():
    ergo = (ROOT / "tools/k8_split/notice/ErgoSeatNotice.java").read_text(encoding="utf-8")
    air = (ROOT / "tools/k8_split/notice/AirCleaningNotice.java").read_text(encoding="utf-8")
    seat = (ROOT / "tools/k8_split/notice/SeatPositionNotice.java").read_text(encoding="utf-8")
    bridge = (ROOT / "tools/k8_split/notice/K8NoticeBridge.java").read_text(encoding="utf-8")
    bld = (ROOT / "tools/k8_split/build.py").read_text(encoding="utf-8")
    emu = (ROOT / "src/io/github/k8home/EmuSimOverlay.java").read_text(encoding="utf-8")

    # 1. No 1200ms self-destruct in ErgoSeatNotice / AirCleaningNotice / SeatPositionNotice
    assert "now - lastDrawAt > 1200" not in ergo, "ErgoSeatNotice still has 1200ms self-destruct!"
    assert "now-lastDrawAt>1200" not in air, "AirCleaningNotice still has 1200ms self-destruct!"
    # 1.0.237 (split 1.0.93): the time-left bar moves by itself (TimerCard); the cards are not repainted for it.
    for name, src in (("ergo", ergo), ("air", air), ("seat", seat)):
        assert "TimerCard" in src and ".startTimer(timerStart" in src and "postInvalidateDelayed" not in src, name
    assert "isManagedOsdChild(" in ergo, "ErgoSeatNotice missing isManagedOsdChild sibling acceptance"
    assert "if(!text.equals(message))" in air and "body.setText(text)" in air, "AirCleaningNotice missing in-place toggle update"

    # 2. Public RightSideOsd hooks for air + ergo + seatpos
    assert 'getDeclaredMethod("d", int.class, int.class, boolean.class)' in bridge, "Missing public RightSideOsd.d(int,int,boolean) hook"
    assert 'getDeclaredMethod("show", int.class, int.class)' in bridge, "Missing public RightSideOsd.show(int,int) hook"
    assert 'getDeclaredMethod("W", android.view.View.class)' in bridge, "Missing public RightSideOsd.W(View) hook"
    assert "kind == StockOsdVeil.SEAT" in bridge and "seatPos.shownAgain()" in bridge, "Missing SeatPosition zero-peek hook"

    # 3. Split version >= 1.0.83 & SeatPositionNotice in allowlist
    m = re.search(r"PACK_VERSION\s*=\s*'1\.0\.(\d+)'", bld)
    assert m and int(m.group(1)) >= 83, "PACK_VERSION must be >= 1.0.83"
    assert "SeatPositionNotice" in bld, "SeatPositionNotice missing from build.py allowlist"

    # 4. EmuSimOverlay strictly gated to ro.kernel.qemu=1
    assert '"ro.kernel.qemu"' in emu and "if (activity == null || root == null || !isQemuEmulator()) return null;" in emu

    # 5. JVM compile & execute test
    notice_dir = ROOT / "tools" / "k8_split" / "notice"
    with tempfile.TemporaryDirectory() as tmp:
        tmp_path = Path(tmp)
        test_java = tmp_path / "V189FixTest.java"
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
            notice_dir / "SeatPositionNotice.java",
            test_java,
        ]
        subprocess.run(
            ["javac", "-encoding", "UTF-8", "--release", "8", "-cp", str(ANDROID_JAR), "-d", str(tmp_path), *[str(p) for p in srcs]],
            check=True,
        )
        out = subprocess.check_output(
            ["java", "-ea", "-cp", f"{tmp_path}{os.pathsep}{ANDROID_JAR}", "kr.blackr.split.hook.V189FixTest"]
        ).decode("utf-8")
        assert "V189_NOTICE_JVM_OK" in out, f"Unexpected JVM output: {out}"

    print("ALL_V189_TESTS_PASSED")


if __name__ == "__main__":
    main()
