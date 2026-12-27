#!/usr/bin/env python3
"""1.0.184 단위·정적 검증: (1) 내비 하단바 남은 시간·km 세로 정렬/높이 비율, (2) EV·PHEV 전용 배터리 가드(가솔린·K8 HEV 차단)."""
import os
import shutil
import subprocess
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / "src" / "io" / "github" / "k8home"


def find_javac_and_java():
    candidates = [
        Path(r"C:\Program Files\Eclipse Adoptium\jdk-17.0.21.10002-hotspot\bin"),
        Path(os.environ.get("JAVA_HOME", "")) / "bin",
    ]
    for d in candidates:
        jc = d / ("javac.exe" if os.name == "nt" else "javac")
        jv = d / ("java.exe" if os.name == "nt" else "java")
        if jc.is_file() and jv.is_file():
            return str(jc), str(jv)
    return shutil.which("javac"), shutil.which("java")


def test_ev_guard_java():
    javac, java = find_javac_and_java()
    assert javac and java, "JDK(javac/java)를 찾을 수 없습니다."
    sdk = Path(os.environ.get("ANDROID_SDK_ROOT", r"C:\Users\dlatn\.local\share\android-sdk"))
    android_jar = sdk / "platforms" / "android-19" / "android.jar"

    with tempfile.TemporaryDirectory(prefix="k8_v184_ev_") as tmp:
        td = Path(tmp)
        # 최소 org.json.JSONObject 스텁(android.jar의 Stub! 대체)
        (td / "org" / "json").mkdir(parents=True)
        (td / "org" / "json" / "JSONException.java").write_text(
            "package org.json; public class JSONException extends Exception { public JSONException(String m) { super(m); } }\n",
            encoding="utf-8",
        )
        (td / "org" / "json" / "JSONArray.java").write_text(
            "package org.json; import java.util.*; public class JSONArray { final List<Object> a = new ArrayList<>(); public JSONArray put(int v) { a.add(v); return this; } }\n",
            encoding="utf-8",
        )
        (td / "org" / "json" / "JSONObject.java").write_text(
            "package org.json; import java.util.*;\n"
            "public class JSONObject {\n"
            "  final Map<String, Object> m = new HashMap<>();\n"
            "  public JSONObject() {}\n"
            "  public JSONObject put(String k, Object v) { m.put(k, v); return this; }\n"
            "  public JSONObject put(String k, int v) { m.put(k, v); return this; }\n"
            "  public JSONObject put(String k, boolean v) { m.put(k, v); return this; }\n"
            "  public boolean has(String k) { return m.containsKey(k); }\n"
            "  public Object remove(String k) { return m.remove(k); }\n"
            "  public int optInt(String k, int d) { Object v = m.get(k); return v instanceof Number ? ((Number) v).intValue() : d; }\n"
            "  public boolean optBoolean(String k, boolean d) { Object v = m.get(k); return v instanceof Boolean ? (Boolean) v : d; }\n"
            "  public String optString(String k, String d) { Object v = m.get(k); return v instanceof String ? (String) v : d; }\n"
            "}\n",
            encoding="utf-8",
        )
        out = td / "classes"
        out.mkdir()
        test_java = td / "V184EvGuardTest.java"
        test_java.write_text(r'''
package io.github.k8home;

import org.json.JSONObject;

public class V184EvGuardTest {
    static int n = 0;
    static void check(boolean ok, String msg) {
        n++;
        if (!ok) throw new AssertionError("FAIL: " + msg);
        System.out.println("  OK " + msg);
    }

    public static void main(String[] args) {
        // 1. K8 하이브리드(HEV) 실차 패턴 — gasRange 미수신(-1), totalRange=540, socPercent=54
        JSONObject k8HevNoGas = new JSONObject()
            .put("soc", 108).put("socPercent", 54).put("totalRange", 540).put("mode", 2).put("ready", 1).put("avgFuel", 175);
        check(!StockHybrid.isEvVehicle(k8HevNoGas), "K8 HEV(gasRange 미수신) -> EV 아님");
        check(StockHybrid.evDisplaySoc(k8HevNoGas) == -1, "K8 HEV(gasRange 미수신) -> evDisplaySoc=-1");

        // 2. K8 하이브리드(HEV) 센티넬 패턴 — chargeState=9/255, evRange=1023/511, fastCharging=255
        JSONObject k8HevSentinel = new JSONObject()
            .put("soc", 112).put("socPercent", 56).put("totalRange", 610).put("evRange", 1023)
            .put("chargeState", 9).put("fastCharging", 255).put("stdCharging", 255).put("mode", 1);
        check(!StockHybrid.isEvVehicle(k8HevSentinel), "K8 HEV(센티넬 chargeState=9/evRange=1023) -> EV 아님");

        // 3. 하드웨어 피처 HW_HEV 강제 차단 (어떤 CAN 신호가 와도 HEV는 EV로 오판 금지)
        JSONObject noisyHev = new JSONObject().put("socPercent", 60).put("evRange", 200);
        check(!StockHybrid.isEvVehicle(noisyHev, StockHybrid.HW_HEV), "HW_HEV 피처 차량 -> 무조건 EV 차단");

        // 4. 가솔린(ICE) 빈 스냅샷 / failure 존재 -> EV 아님
        JSONObject ice = new JSONObject().put("failure", "IllegalArgumentException");
        check(!StockHybrid.isEvVehicle(ice), "가솔린 ICE -> EV 아님");
        check(StockHybrid.evDisplaySoc(ice) == -1, "가솔린 ICE -> evDisplaySoc=-1");

        // 5. 순수 전기차(EV, 실차 issue20 패턴: mode=255, socPercent=89, evRange=461, gasRange=65535, chargeState=9)
        JSONObject realEv = new JSONObject()
            .put("soc", 178).put("socPercent", 89).put("evRange", 461).put("gasRange", 65535)
            .put("totalRange", 461).put("mode", 255).put("ready", 255).put("chargeState", 9);
        check(StockHybrid.isEvVehicle(realEv), "순수 전기차(EV 실차 패턴) -> EV 정상 인식");
        check(StockHybrid.evDisplaySoc(realEv) == 89, "순수 전기차(EV) -> 89% 표시 유지");

        // 6. HW_EV / HW_PHEV 피처 차량 -> 초기 evRange 수신 전이라도 EV/PHEV 인식
        JSONObject earlyEv = new JSONObject().put("socPercent", 73);
        check(StockHybrid.isEvVehicle(earlyEv, StockHybrid.HW_EV), "HW_EV 피처 차량 -> EV 허용");
        check(StockHybrid.isEvVehicle(earlyEv, StockHybrid.HW_PHEV), "HW_PHEV 피처 차량 -> PHEV 허용");

        // 7. PHEV (evRange=42, gasRange=480, totalRange=522)
        JSONObject phev = new JSONObject()
            .put("socPercent", 62).put("evRange", 42).put("gasRange", 480).put("totalRange", 522);
        check(StockHybrid.isEvVehicle(phev), "PHEV -> 정상 인식");
        check(StockHybrid.evDisplaySoc(phev) == 62, "PHEV -> 62% 표시 유지");

        // 8. 충전 중 EV (targetSocSlow / batteryCapWh / fastCharging=1)
        check(StockHybrid.isEvVehicle(new JSONObject().put("socPercent", 40).put("targetSocSlow", 80)), "EV targetSocSlow -> EV");
        check(StockHybrid.isEvVehicle(new JSONObject().put("socPercent", 40).put("batteryCapWh", 77400)), "EV 77.4kWh -> EV");
        check(StockHybrid.isEvVehicle(new JSONObject().put("socPercent", 40).put("fastCharging", 1)), "EV fastCharging=1 -> EV");

        // 9. 1.0.185 정정: HEV 배터리 잔량(%) 표시 유지 + 가솔린(ICE) 배터리 차단 + HEV '급속 충전 중' 센티넬 제거
        check(StockHybrid.batteryDisplaySoc(k8HevNoGas) == 54, "K8 HEV 배터리 잔량 54% 유지");
        check(StockHybrid.batteryDisplaySoc(ice) == -1, "가솔린 ICE 배터리 잔량 표시 차단(-1)");
        check(StockHybrid.batteryDisplaySoc(realEv) == 89, "EV 배터리 잔량 89% 유지");
        check(StockHybrid.batteryDisplaySoc(phev) == 62, "PHEV 배터리 잔량 62% 유지");

        try {
            JSONObject hevDirty = new JSONObject()
                .put("socPercent", 54).put("mode", 1).put("chargeState", 9).put("fastCharging", 255).put("stdCharging", 1).put("chargeRemMin", 30);
            StockHybrid.sanitizeChargeFields(hevDirty, false);
            check(!hevDirty.has("chargeState") && !hevDirty.has("fastCharging") && !hevDirty.has("stdCharging") && !hevDirty.has("chargeRemMin"),
                "HEV 충전/급속충전 센티넬 전부 제거");
            check(hevDirty.optInt("socPercent", -1) == 54, "HEV socPercent(54%)는 그대로 유지");

            JSONObject evIdle = new JSONObject().put("socPercent", 89).put("chargeState", 9).put("fastCharging", 255).put("stdCharging", 0);
            StockHybrid.sanitizeChargeFields(evIdle, true);
            check(evIdle.optInt("chargeState", -1) == 0 && evIdle.optInt("fastCharging", -1) == 0,
                "EV 비충전 대기(chargeState=9, fastCharging=255) -> 0 정규화");

            JSONObject evFast = new JSONObject().put("socPercent", 72).put("chargeState", 1).put("fastCharging", 1).put("stdCharging", 0);
            StockHybrid.sanitizeChargeFields(evFast, true);
            check(evFast.optInt("chargeState", -1) == 1 && evFast.optInt("fastCharging", -1) == 1,
                "EV 실제 급속 충전(1) 유지");
        } catch (Exception e) {
            throw new AssertionError("sanitizeChargeFields 예외: " + e);
        }

        System.out.println("V184_EV_GUARD_OK " + n);
    }
}
''', encoding="utf-8")

        files = [
            str(td / "org" / "json" / "JSONException.java"),
            str(td / "org" / "json" / "JSONArray.java"),
            str(td / "org" / "json" / "JSONObject.java"),
            str(SRC / "StockHybrid.java"),
            str(SRC / "MediaWork.java"),
            str(SRC / "NavBarService.java"),
        ]
        # StockHybrid만 독립 검증하기 위해 NavBarService 최소 스텁만 사용 (전체 src 컴파일 대비 20배 빠름)
        (td / "io" / "github" / "k8home").mkdir(parents=True)
        (td / "io" / "github" / "k8home" / "NavBarService.java").write_text(
            "package io.github.k8home; final class NavBarService { static boolean isEmulator() { return false; } }\n",
            encoding="utf-8",
        )
        (td / "io" / "github" / "k8home" / "MediaWork.java").write_text(
            "package io.github.k8home; import android.os.*; final class MediaWork { static final Handler HANDLER = null; }\n",
            encoding="utf-8",
        )
        stubs = [str(p) for p in (ROOT / "stubs").rglob("*.java")]
        compile_files = [
            str(td / "org" / "json" / "JSONException.java"),
            str(td / "org" / "json" / "JSONArray.java"),
            str(td / "org" / "json" / "JSONObject.java"),
            str(td / "io" / "github" / "k8home" / "NavBarService.java"),
            str(td / "io" / "github" / "k8home" / "MediaWork.java"),
            str(SRC / "StockHybrid.java"),
            str(test_java),
        ] + stubs
        r = subprocess.run([javac, "-encoding", "UTF-8", "-cp", str(android_jar), "-d", str(out)] + compile_files,
                           capture_output=True, text=True)
        assert r.returncode == 0, f"javac 실패:\n{r.stderr}"
        cp = f"{out}{os.pathsep}{android_jar}"
        r = subprocess.run([java, "-Dfile.encoding=UTF-8", "-Dstdout.encoding=UTF-8", "-cp", cp, "io.github.k8home.V184EvGuardTest"],
                           capture_output=True, text=True, encoding="utf-8", errors="replace")
        assert r.returncode == 0 and "V184_EV_GUARD_OK" in r.stdout, f"실행 실패:\n{r.stdout}\n{r.stderr}"
        print(r.stdout.strip())


def test_navbar_and_static():
    nav = (ROOT / "assets" / "navbar.html").read_text(encoding="utf-8")
    assert ".bb-route-info .bb-route-value { font-size: 35px;" in nav, "navbar.html 숫자 35px 미반영"
    assert ".bb-route-info #bb-distance-metric, .bb-route-info .bb-time { position: absolute; top: 2px; }" in nav, \
        "navbar.html top:2px 잉크 기준선 보정 미반영"
    assert ".bb-route-info .bb-time.is-hm-long { top: 2px; }" in nav, "navbar.html is-hm-long top:2px 미반영"
    assert ".bb-route-info .bb-route-unit.is-ko { font-size: 22px; margin-left: 3px; position: relative; top: -1px; }" in nav, \
        "navbar.html 한글 단위 기준선 보정 미반영"

    idx = (ROOT / "assets" / "index.html").read_text(encoding="utf-8")
    assert ".bb-route-metric strong { display: inline; font-size: 20.5px;" in idx, "index.html 상세 내비 숫자 비율 미반영"

    nbs = (SRC / "NavBarService.java").read_text(encoding="utf-8")
    assert "StockHybrid.allowsEvBattery(this, h, routeSoc)" in nbs, "NavBarService 내비 하단바 EV·PHEV 전용 가드 미반영"
    assert "StockHybrid.evDisplaySoc(" in nbs, "NavBarService 내비 하단바 EV·PHEV 전용 SOC 미반영"

    sp = (ROOT / "assets" / "split_panel.html").read_text(encoding="utf-8")
    assert "var evCharging = isEv && (chargeState === 1 || chargeState === 2 || info.fastCharging === 1 || info.stdCharging === 1);" in sp, \
        "split_panel.html EV 전용 실충전 판별 누락"
    assert "setTextInPlace(hyStatEls.socN, socPct >= 0 ? String(socPct)" in sp, \
        "split_panel.html HEV 배터리 잔량(%) 유지 누락"
    print("  OK navbar/index/split_panel 정렬·HEV 충전·하단바 EV전용·분할 SOC% 정적 확인")


if __name__ == "__main__":
    test_ev_guard_java()
    test_navbar_and_static()
    print("ALL_V184_TESTS_PASSED")
