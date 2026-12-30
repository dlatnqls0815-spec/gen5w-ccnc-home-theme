#!/usr/bin/env python3
"""1.0.181 카페 제보 4건 + 공조 하단 스와이프 토글 단위·정적 검증."""
import fake_r
import os
import subprocess
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / "src" / "io" / "github" / "k8home"

JAVA_TEST = r'''
import java.lang.reflect.Method;

public class V181FixesTest {
    static int passed = 0;
    static void check(boolean ok, String msg) {
        passed++;
        if (!ok) throw new AssertionError("FAIL: " + msg);
        System.out.println("  OK " + msg);
    }

    public static void main(String[] args) throws Exception {
        // 1. CarPlay call widget state whitelist (Issue #1: HKMC_DiPO sends 8 or -1 on connect)
        Class<?> guard = Class.forName("io.github.k8home.PopupGuardService");
        Method norm = guard.getDeclaredMethod("normalizeWidgetCallCode", Object.class, Object.class, boolean.class);
        norm.setAccessible(true);

        check((Integer) norm.invoke(null, Integer.valueOf(8), null, false) == 0, "CarPlay state=8 -> idle(0)");
        check((Integer) norm.invoke(null, Integer.valueOf(-1), null, false) == 0, "CarPlay state=-1 -> idle(0)");
        check((Integer) norm.invoke(null, Integer.valueOf(0), null, false) == 0, "state=0 -> idle(0)");
        check((Integer) norm.invoke(null, Integer.valueOf(3), null, false) == 0, "state=3 -> idle(0)");
        check((Integer) norm.invoke(null, Integer.valueOf(7), null, false) == 0, "unknown state=7 -> idle(0)");
        check((Integer) norm.invoke(null, Integer.valueOf(1), null, false) == 1, "dialing=1 -> active(1)");
        check((Integer) norm.invoke(null, Integer.valueOf(2), null, false) == 2, "active=2 -> active(2)");
        check((Integer) norm.invoke(null, Integer.valueOf(4), null, false) == 4, "switching=4 -> active(4)");
        check((Integer) norm.invoke(null, Integer.valueOf(5), null, false) == 5, "hold=5 -> active(5)");
        check((Integer) norm.invoke(null, Integer.valueOf(6), null, false) == 6, "incoming=6 -> active(6)");
        check((Integer) norm.invoke(null, Integer.valueOf(9), null, false) == 9, "waiting=9 -> active(9)");
        check((Integer) norm.invoke(null, Integer.valueOf(2), null, true) == 0, "invisible=true -> idle(0)");
        check((Integer) norm.invoke(null, null, "8", false) == 0, "string call_state=8 -> idle(0)");
        check((Integer) norm.invoke(null, null, "-1", false) == 0, "string call_state=-1 -> idle(0)");
        check((Integer) norm.invoke(null, null, "CONNECTED", false) == 0, "string call_state=CONNECTED -> idle(0)");
        check((Integer) norm.invoke(null, null, "NONE", false) == 0, "string call_state=NONE -> idle(0)");
        check((Integer) norm.invoke(null, null, "ACTIVE", false) == 2, "string call_state=ACTIVE -> active(2)");
        check((Integer) norm.invoke(null, null, "RINGING", false) == 6, "string call_state=RINGING -> incoming(6)");

        // 2. Brake cylinder pressure deadband + hysteresis + debounce (Issue #3: P-gear false brake lamp)
        Class<?> body = Class.forName("io.github.k8home.StockBody");
        Method filt = body.getDeclaredMethod("filterBrakePressure", float.class, boolean.class, int.class, int[].class);
        filt.setAccessible(true);

        int[] streak = new int[1];
        // Parked (P gear / EPB): residual 0.3..2.8 bar noise must NEVER turn brake lamp on
        check((Integer) filt.invoke(null, 0.3f, true, 0, streak) == 0, "parked 0.3 bar noise -> OFF");
        check((Integer) filt.invoke(null, 1.8f, true, 0, streak) == 0, "parked 1.8 bar residual -> OFF");
        check((Integer) filt.invoke(null, 2.9f, true, 0, streak) == 0, "parked 2.9 bar residual -> OFF");
        // Parked single spike 5.0 bar -> ignored until 3 consecutive samples
        check((Integer) filt.invoke(null, 5.0f, true, 0, streak) == 0, "parked 1st spike 5.0 bar -> OFF");
        check((Integer) filt.invoke(null, 5.0f, true, 0, streak) == 0, "parked 2nd spike 5.0 bar -> OFF");
        check((Integer) filt.invoke(null, 0.0f, true, 0, streak) == 0 && streak[0] == 0, "parked spike drop resets streak");
        // Parked real pedal press (15 bar x 3 samples = 90ms) -> ON
        check((Integer) filt.invoke(null, 15.0f, true, 0, streak) == 0, "parked real press #1 -> pending");
        check((Integer) filt.invoke(null, 15.0f, true, 0, streak) == 0, "parked real press #2 -> pending");
        check((Integer) filt.invoke(null, 15.0f, true, 0, streak) == 1, "parked real press #3 -> ON");
        // Parked release -> drops below 3.5 bar -> OFF cleanly
        check((Integer) filt.invoke(null, 2.0f, true, 1, streak) == 0, "parked release to 2.0 bar -> OFF");
        // Driving: 0.4..1.2 bar sensor drift -> OFF
        streak[0] = 0;
        check((Integer) filt.invoke(null, 0.4f, false, 0, streak) == 0, "drive 0.4 bar noise -> OFF");
        check((Integer) filt.invoke(null, 1.2f, false, 0, streak) == 0, "drive 1.2 bar noise -> OFF");
        // Driving: real brake 4.0 bar x 2 samples (60ms) -> ON, holds at 1.0 bar (hysteresis), releases at 0.4 bar -> OFF
        check((Integer) filt.invoke(null, 4.0f, false, 0, streak) == 0, "drive real press #1 -> pending");
        check((Integer) filt.invoke(null, 4.0f, false, 0, streak) == 1, "drive real press #2 -> ON");
        check((Integer) filt.invoke(null, 1.0f, false, 1, streak) == 1, "drive hysteresis 1.0 bar -> stays ON");
        check((Integer) filt.invoke(null, 0.4f, false, 1, streak) == 0, "drive release 0.4 bar -> OFF");
        // Sentinel / invalid pressure -> -1
        check((Integer) filt.invoke(null, -1.0f, false, 0, streak) == -1, "negative pressure -> -1");
        check((Integer) filt.invoke(null, 409.5f, false, 0, streak) == -1, "CAN error 409.5 bar -> -1");
        check((Integer) filt.invoke(null, Float.NaN, true, 0, streak) == -1, "NaN pressure -> -1");

        System.out.println("V181_JAVA_OK " + passed);
    }
}
'''


def main():
    # Static checks for Issues #2, #4, #5
    hmg_sh = (ROOT / "nemesis" / "scripts" / "hmg_split.sh").read_text(encoding="utf-8")
    assert "repair_hmg_boot" in hmg_sh and "hook-check.sh" in hmg_sh, "hmg_split.sh missing boot hook repair"
    assert '"$H" boot' in hmg_sh and "need_state_apply" in hmg_sh, "hmg_split.sh missing hmgapid boot wake / state.json recovery"

    keys_sh = (ROOT / "nemesis" / "svc" / "keys.sh").read_text(encoding="utf-8")
    assert "/system/bin/hmgapid boot" in keys_sh, "keys.sh missing hmgapid boot nudge"

    split_ext = (SRC / "SplitExtension.java").read_text(encoding="utf-8")
    assert "reprobeHooksIfNeeded" in split_ext and "isK8CustomSplitApp" in split_ext and "APP_OR_MOD_OFF" in split_ext, "SplitExtension missing recovery/diagnosis"

    call_host = (SRC / "CallPopupHost.java").read_text(encoding="utf-8")
    assert call_host.count("SplitExtension.moduleSpoke(") >= 3, "CallPopupHost should report moduleSpoke on osd_guard/phone_popup too"

    prefs = (SRC / "ThemePrefs.java").read_text(encoding="utf-8")
    assert "climateSwipe(" in prefs and "setClimateSwipe(" in prefs, "ThemePrefs missing climateSwipe"

    navbar = (ROOT / "assets" / "navbar.html").read_text(encoding="utf-8")
    assert "climateSwipeEnabled" in navbar and "setClimateSwipe:" in navbar, "navbar.html missing climateSwipe toggle"

    idx = (ROOT / "assets" / "index.html").read_text(encoding="utf-8")
    assert "climate-swipe-toggle" in idx and "flags.climateSwipe !== false" in idx and "flags.splitProblem === 5" in idx, "index.html missing climateSwipe/splitProblem5"

    i18n = (ROOT / "assets" / "i18n.js").read_text(encoding="utf-8")
    assert "하단 위로 스와이프 공조 팝업" in i18n and "Swipe Up Climate Popup" in i18n and "Deslizar arriba para clima" in i18n, "i18n missing climateSwipe ko/en/es"

    sdk = Path(os.environ.get("ANDROID_SDK_ROOT", r"C:\Users\dlatn\.local\share\android-sdk"))
    android_jar = sdk / "platforms" / "android-19" / "android.jar"
    java_bin = Path(os.environ["JAVA_HOME"]) / "bin" if os.environ.get("JAVA_HOME") else Path(r"C:\Program Files\Eclipse Adoptium\jdk-17.0.21.10002-hotspot\bin")
    javac = str(java_bin / "javac.exe") if (java_bin / "javac.exe").exists() else "javac"
    java = str(java_bin / "java.exe") if (java_bin / "java.exe").exists() else "java"

    with tempfile.TemporaryDirectory() as td:
        td = Path(td)
        out = td / "classes"
        out.mkdir()
        stubs_out = td / "stubs"
        stubs_out.mkdir()
        test_java = td / "V181FixesTest.java"
        test_java.write_text(JAVA_TEST, encoding="utf-8")
        stubs = sorted((ROOT / "stubs").rglob("*.java"))
        srcs = sorted((ROOT / "src").rglob("*.java"))
        subprocess.run([javac, "-encoding", "UTF-8", "-source", "8", "-target", "8", "-Xlint:-options",
                        "-bootclasspath", str(android_jar), "-d", str(stubs_out), *[str(s) for s in stubs]], check=True)
        subprocess.run([javac, "-encoding", "UTF-8", "-source", "8", "-target", "8", "-Xlint:-options",
                        "-bootclasspath", str(android_jar), "-cp", str(stubs_out), "-d", str(out),
                        *[str(s) for s in srcs], str(fake_r.write(ROOT, td / "gen")), str(test_java)], check=True)
        subprocess.run([java, "-Dfile.encoding=UTF-8", "-cp", f"{out}{os.pathsep}{android_jar}{os.pathsep}{stubs_out}", "V181FixesTest"], check=True)
    print("ALL_V181_TESTS_PASSED")


if __name__ == "__main__":
    main()
