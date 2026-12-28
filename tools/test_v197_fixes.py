"""1.0.197 / split 1.0.87: review fixes of the stock popup cover, and home map names that stay until they leave the screen.

  python tools/test_v197_fixes.py
Behaviour on screen: tools/emu_map2d_labels.cjs (map names), tools/emu_osd_peek.py (stock popups).
"""
import os
import re
import subprocess
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
NOTICE = ROOT / "tools/k8_split/notice"
SDK = Path(os.environ.get("ANDROID_SDK", Path.home() / ".local/share/android-sdk"))
ANDROID_JAR = SDK / "platforms/android-19/android.jar"

JAVA = """
package kr.blackr.split.hook;
public final class V197Test {
    static Object get(Object o, String f) throws Exception { java.lang.reflect.Field x = StockOsdVeil.class.getDeclaredField(f); x.setAccessible(true); return x.get(o); }
    static void set(Object o, String f, Object v) throws Exception { java.lang.reflect.Field x = StockOsdVeil.class.getDeclaredField(f); x.setAccessible(true); x.set(o, v); }
    static void eq(int want, int got, String what) { if (want != got) throw new AssertionError(what + ": want " + want + " got " + got); }
    public static void main(String[] a) throws Exception {
        // air banner leaves after the ergo banner took the top place: other cards must stay below ergo
        BluetoothConnectionNotice.setAirReserve(StockOsdVeil.AIR, 100);
        BluetoothConnectionNotice.setAirReserve(StockOsdVeil.ERGO, 150);
        BluetoothConnectionNotice.setAirReserve(StockOsdVeil.AIR, 0);
        eq(245, BluetoothConnectionNotice.nextStackY(95), "reserve of the banner still up");
        BluetoothConnectionNotice.setAirReserve(StockOsdVeil.ERGO, 0);
        eq(95, BluetoothConnectionNotice.nextStackY(95), "reserve gone");
        // a replaced banner fails late: neither the owner nor the "leave it alone" mark may change
        StockOsdVeil v = new StockOsdVeil(null);
        StockOsdVeil.Owner now = new StockOsdVeil.Owner() { @Override public void veilFailed() { } }, old = new StockOsdVeil.Owner() { @Override public void veilFailed() { } };
        set(v, "owner", now); set(v, "generation", 7);
        v.fail(old, 6, null, "late");
        v.fail(old, 7, null, "late");
        v.fail(now, 6, null, "late");
        if (get(v, "owner") != now || get(v, "failed") != null) throw new AssertionError("late failure touched the current popup");
        System.out.println("V197_JVM_OK");
    }
}
"""


def main():
    names = ["AirCirculationEvent", "StockNoticeKind", "UiColors", "BluetoothNoticeMessage", "BluetoothNoticeWindow",
             "BluetoothConnectionNotice", "StockOsdVeil"]
    with tempfile.TemporaryDirectory() as tmp:
        t = Path(tmp) / "V197Test.java"
        t.write_text(JAVA, encoding="utf-8")
        subprocess.run(["javac", "-encoding", "UTF-8", "--release", "8", "-nowarn", "-cp", str(ANDROID_JAR), "-d", tmp,
                        *[str(NOTICE / (n + ".java")) for n in names], str(t)], check=True)
        out = subprocess.check_output(["java", "-cp", f"{tmp}{os.pathsep}{ANDROID_JAR}", "kr.blackr.split.hook.V197Test"]).decode()
        assert "V197_JVM_OK" in out, out

    seat = (NOTICE / "SeatPositionNotice.java").read_text(encoding="utf-8")
    assert seat.count("timerStart = SystemClock.elapsedRealtime();") == 2, "timer: once in restartTimer(), once for a new card"
    assert re.search(r"if \(!sig\.equals\(lastSignature\)\) \{[^}]*restartTimer\(\);", seat, re.S), "timer restarts for a new state"

    view = (ROOT / "src/io/github/k8home/Map2dView.java").read_text(encoding="utf-8")
    held = view[view.index("private void updateHeld("):view.index("private static boolean clash(")]
    assert "x.cx + x.hw <= 0 || x.cx - x.hw >= w || x.cy + x.hh <= 0 || x.cy - x.hh >= h" in held, "names leave only when fully off the screen"
    draw = view[view.index("private void drawLabels("):view.index("private void holdSpot(")]
    order = [draw.index(k) for k in ("updateHeld(", "placeHeldParks(", "placeLabels(", "placeRoads(", "placeParking(", "drawHeld(")]
    assert order == sorted(order), "names on screen keep their place before any new one"
    home = (ROOT / "src/io/github/k8home/HomeActivity.java").read_text(encoding="utf-8")
    assert 'hasExtra("emu_map2d_labels") && EmuStock.on()' in home, "label log is emulator only"
    print("V197_FIXES_OK")


if __name__ == "__main__":
    main()
