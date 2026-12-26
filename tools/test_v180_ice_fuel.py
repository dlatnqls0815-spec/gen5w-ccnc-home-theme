#!/usr/bin/env python3
"""1.0.180 가솔린(ICE) 평균연비·DTE 단위/정적 검증."""
import os
import subprocess
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / "src" / "io" / "github" / "k8home"

JAVA_TEST = r'''
import java.lang.reflect.Method;

public class V180IceFuelTest {
    static int passed = 0;
    static void check(boolean ok, String msg) {
        passed++;
        if (!ok) throw new AssertionError("FAIL: " + msg);
        System.out.println("  OK " + msg);
    }

    public static void main(String[] args) throws Exception {
        Class<?> trk = Class.forName("io.github.k8home.IceFuelTracker");
        Method reset = trk.getDeclaredMethod("reset"); reset.setAccessible(true);
        Method sample = trk.getDeclaredMethod("sample", double.class, double.class, double.class, double.class, int.class, long.class); sample.setAccessible(true);
        Method tripAvg = trk.getDeclaredMethod("tripAvgKmL"); tripAvg.setAccessible(true);
        Method rec10s = trk.getDeclaredMethod("recent10sKmL", long.class); rec10s.setAccessible(true);
        Method best = trk.getDeclaredMethod("bestAverageKmL", long.class); best.setAccessible(true);
        Method dte = trk.getDeclaredMethod("dteKm"); dte.setAccessible(true);

        // 1. Initial empty state
        reset.invoke(null);
        check((Double) best.invoke(null, 1000L) < 0, "empty tracker -> -1");
        check((Integer) dte.invoke(null) < 0, "empty dte -> -1");

        // 2. First sample before 0.1km driven: immediately uses TM_HSCANService 10s average + DTE
        sample.invoke(null, 31400.0, 31400.0, 11.4, 9.8, 420, 10_000L);
        check(Math.abs((Double) rec10s.invoke(null, 10_000L) - 11.4) < 0.05, "initial 10s avg = 11.4 km/L");
        check(Math.abs((Double) best.invoke(null, 10_000L) - 11.4) < 0.05, "bestAverage uses 10s avg before 0.1km");
        check((Integer) dte.invoke(null) == 420, "DTE = 420 km");

        // 3. Harmonic distance-weighted average across 2 equal segments:
        //    10 km @ 10 km/L (1.0 L) + 10 km @ 20 km/L (0.5 L) = 20 km / 1.5 L = 13.3 km/L
        sample.invoke(null, 31400.0, 31410.0, 10.0, 10.0, 410, 20_000L);
        sample.invoke(null, 31400.0, 31420.0, 20.0, 20.0, 400, 30_000L);
        check(Math.abs((Double) tripAvg.invoke(null) - 13.3) < 0.05, "harmonic trip avg 20km/1.5L = 13.3 km/L");
        check(Math.abs((Double) best.invoke(null, 30_000L) - 13.3) < 0.05, "bestAverage prefers tripAvg (13.3)");

        // 4. Red light idle (0.0 km/L) and coasting fuel-cut (120.0 km/L) must NOT erase average!
        sample.invoke(null, 31400.0, 31420.0, 0.0, 0.0, 400, 60_000L);
        sample.invoke(null, 31400.0, 31420.0, 120.0, 150.0, 400, 90_000L);
        check(Math.abs((Double) best.invoke(null, 90_000L) - 13.3) < 0.05, "idle/fuel-cut preserves 13.3 km/L");

        // 5. Fallback to econNow when econ10s is 0 on older CAN
        reset.invoke(null);
        sample.invoke(null, 5000.0, 5000.0, 0.0, 12.0, 350, 10_000L);
        sample.invoke(null, 5000.0, 5002.0, 0.0, 12.0, 348, 20_000L);
        check(Math.abs((Double) tripAvg.invoke(null) - 12.0) < 0.05, "accumulates from econNow when econ10s=0");

        // 6. New ignition cycle (startOdo changes >= 0.5km) resets trip accumulator cleanly
        sample.invoke(null, 5005.0, 5005.0, 8.6, 8.6, 340, 30_000L);
        check((Double) tripAvg.invoke(null) < 0, "new ignition resets tripAvg");
        check(Math.abs((Double) best.invoke(null, 30_000L) - 8.6) < 0.05, "new ignition uses fresh 10s avg (8.6)");

        System.out.println("V180_ICE_FUEL_OK " + passed);
    }
}
'''


def main():
    body_src = (SRC / "StockBody.java").read_text(encoding="utf-8")
    assert "get10sFuelEconomy" in body_src and "getDistanceEmptyInfo" in body_src, "StockBody missing HSCAN 10s/DTE getters"
    assert "IceFuelTracker.sample" in body_src and "econTrip" in body_src and "econ10s" in body_src, "StockBody missing IceFuelTracker wiring"

    veh_src = (SRC / "StockVehicle.java").read_text(encoding="utf-8")
    assert "StockBody.refreshIceFuelQuick" in veh_src and "IceFuelTracker.bestAverageKmL" in veh_src, "StockVehicle missing ICE fallback"

    rend_src = (SRC / "VehicleRenderer.java").read_text(encoding="utf-8")
    idx_hy = rend_src.index('else if (avgFuel > 0 && avgFuel < 1023)')
    idx_trip = rend_src.index('else if (tripFuel > 0 && tripFuel < 100)')
    idx_10s = rend_src.index('else if (eco10s > 0 && eco10s < 100)')
    assert idx_hy < idx_trip < idx_10s, "VehicleRenderer must preserve HEV avgFuel priority above ICE fallback"

    split_html = (ROOT / "assets" / "split_panel.html").read_text(encoding="utf-8")
    assert "d.econTrip" in split_html and "d.econ10s" in split_html and "d.dte" in split_html, "split_panel.html missing ICE econ/dte"

    idx_html = (ROOT / "assets" / "index.html").read_text(encoding="utf-8")
    assert "d.econTrip" in idx_html and "d.econ10s" in idx_html and "vehicleInfo.dte" in idx_html, "index.html missing ICE econ/dte"

    sdk = Path(os.environ.get("ANDROID_SDK_ROOT", r"C:\Users\dlatn\.local\share\android-sdk"))
    android_jar = sdk / "platforms" / "android-19" / "android.jar"
    java_bin = Path(os.environ["JAVA_HOME"]) / "bin" if os.environ.get("JAVA_HOME") else Path(r"C:\Program Files\Eclipse Adoptium\jdk-17.0.21.10002-hotspot\bin")
    javac = str(java_bin / "javac.exe") if (java_bin / "javac.exe").exists() else "javac"
    java = str(java_bin / "java.exe") if (java_bin / "java.exe").exists() else "java"

    with tempfile.TemporaryDirectory() as td:
        td = Path(td)
        out = td / "classes"
        out.mkdir()
        test_java = td / "V180IceFuelTest.java"
        test_java.write_text(JAVA_TEST, encoding="utf-8")
        subprocess.run([javac, "-encoding", "UTF-8", "-cp", str(android_jar), "-d", str(out),
                        str(SRC / "IceFuelTracker.java"), str(test_java)], check=True)
        subprocess.run([java, "-Dfile.encoding=UTF-8", "-cp", str(out), "V180IceFuelTest"], check=True)
    print("ALL_V180_ICE_FUEL_TESTS_PASSED")


if __name__ == "__main__":
    main()
