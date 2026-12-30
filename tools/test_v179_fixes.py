#!/usr/bin/env python3
"""1.0.179 단위·정적 검증: EV 배터리(HEVManager), CarPlay #11, DMB 로고 #34, BuiltInPhotoPicker #30, AA/내비 분할 #30, #32."""
import fake_r
import os
import subprocess
import sys
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / "src" / "io" / "github" / "k8home"

JAVA_TEST = r'''
import org.json.JSONObject;
import java.lang.reflect.Method;

public class V179Test {
    static int passed = 0;
    static void check(boolean ok, String msg) {
        passed++;
        if (!ok) throw new AssertionError("FAIL: " + msg);
        System.out.println("  OK " + msg);
    }

    public static void main(String[] args) throws Exception {
        // 1. StockHybrid EV battery pure logic (ccNC for Gen5W flags & 0.5% floor)
        Class<?> hy = Class.forName("io.github.k8home.StockHybrid");
        Method percent = hy.getDeclaredMethod("percent", int.class); percent.setAccessible(true);
        Method capWh = hy.getDeclaredMethod("capacityWh", int.class); capWh.setAccessible(true);
        Method remMin = hy.getDeclaredMethod("validChargeRemMin", int.class); remMin.setAccessible(true);
        Method tSoc = hy.getDeclaredMethod("validTargetSoc", int.class); tSoc.setAccessible(true);
        Method isEv = hy.getDeclaredMethod("isEvVehicle", JSONObject.class); isEv.setAccessible(true);
        Method evSoc = hy.getDeclaredMethod("evDisplaySoc", JSONObject.class); evSoc.setAccessible(true);

        check((Integer) percent.invoke(null, 0) == 0, "DISPLAY_SOC 0 -> 0%");
        check((Integer) percent.invoke(null, 1) == 0, "DISPLAY_SOC 1 -> 0% (floor)");
        check((Integer) percent.invoke(null, 80) == 40, "DISPLAY_SOC 80 -> 40% (no 2x bug <=50%)");
        check((Integer) percent.invoke(null, 99) == 49, "DISPLAY_SOC 99 -> 49% (floor)");
        check((Integer) percent.invoke(null, 137) == 68, "DISPLAY_SOC 137 -> 68% (floor)");
        check((Integer) percent.invoke(null, 200) == 100, "DISPLAY_SOC 200 -> 100%");
        check((Integer) percent.invoke(null, 201) == -1, "DISPLAY_SOC 201 -> invalid -1");
        check((Integer) percent.invoke(null, -1) == -1, "DISPLAY_SOC -1 -> invalid -1");

        check((Integer) capWh.invoke(null, 500) == 1000, "CAPACITY 500 -> 1000 Wh");
        check((Integer) capWh.invoke(null, 38700) == 77400, "CAPACITY 38700 -> 77400 Wh");
        check((Integer) capWh.invoke(null, 499) == -1, "CAPACITY 499 -> invalid");
        check((Integer) capWh.invoke(null, 100001) == -1, "CAPACITY 100001 -> invalid");

        check((Integer) remMin.invoke(null, 0) == -1, "CHARGING_REM_TIME 0 -> invalid");
        check((Integer) remMin.invoke(null, 1) == 1, "CHARGING_REM_TIME 1 -> 1m");
        check((Integer) remMin.invoke(null, 6000) == 6000, "CHARGING_REM_TIME 6000 -> 6000m");
        check((Integer) remMin.invoke(null, 6001) == -1, "CHARGING_REM_TIME 6001 -> invalid");

        check((Integer) tSoc.invoke(null, 0) == -1, "TARGET_SOC 0 -> invalid");
        check((Integer) tSoc.invoke(null, 160) == 80, "TARGET_SOC 160 -> 80%");
        check((Integer) tSoc.invoke(null, 200) == -1, "TARGET_SOC 200 (100%) -> invalid (1..99 only)");

        JSONObject pureEv = new JSONObject("{\"socPercent\":45,\"evRange\":210,\"gasRange\":0,\"totalRange\":210}");
        check((Boolean) isEv.invoke(null, pureEv), "pure EV detected");
        check((Integer) evSoc.invoke(null, pureEv) == 45, "pure EV soc=45%");

        JSONObject phev = new JSONObject("{\"socPercent\":62,\"evRange\":35,\"gasRange\":400,\"totalRange\":435}");
        check((Boolean) isEv.invoke(null, phev), "PHEV detected");
        check((Integer) evSoc.invoke(null, phev) == 62, "PHEV soc=62%");

        JSONObject k8Hev = new JSONObject("{\"soc\":108,\"socPercent\":54,\"gasRange\":500,\"totalRange\":500,\"mode\":2}");
        check(!(Boolean) isEv.invoke(null, k8Hev), "K8 HEV NOT treated as EV");
        check((Integer) evSoc.invoke(null, k8Hev) == -1, "K8 HEV evDisplaySoc=-1 (keeps km in navbar)");

        JSONObject ice = new JSONObject("{}");
        check(!(Boolean) isEv.invoke(null, ice), "ICE NOT treated as EV");
        check((Integer) evSoc.invoke(null, ice) == -1, "ICE evDisplaySoc=-1");

        // 2. DMB station logo mapping (#34)
        Class<?> sr = Class.forName("io.github.k8home.StockRadio");
        Method dmbLogo = sr.getDeclaredMethod("dmbLogoDrawable", String.class); dmbLogo.setAccessible(true);
        check("img_radio_logo_0x04".equals(dmbLogo.invoke(null, "KBS STAR")), "DMB KBS STAR -> KBS logo");
        check("img_radio_logo_0x09".equals(dmbLogo.invoke(null, "MY MBC")), "DMB MY MBC -> MBC logo");
        check("img_radio_logo_0x0d".equals(dmbLogo.invoke(null, "SBS u TV")), "DMB SBS u TV -> SBS logo");
        check("img_radio_logo_0x22".equals(dmbLogo.invoke(null, "YTN DMB")), "DMB YTN DMB -> YTN logo");
        check("img_radio_logo_0x0b".equals(dmbLogo.invoke(null, "EBS U")), "DMB EBS U -> EBS logo");
        check("".equals(dmbLogo.invoke(null, "U1")), "DMB unknown U1 -> empty");

        // 3. BuiltInPhotoPicker image extensions (#30 bug 2)
        Class<?> bp = Class.forName("io.github.k8home.BuiltInPhotoPicker");
        Method imgOk = bp.getDeclaredMethod("isSupportedImageName", String.class); imgOk.setAccessible(true);
        check((Boolean) imgOk.invoke(null, "photo.JPG"), "photo.JPG supported");
        check((Boolean) imgOk.invoke(null, "avatar.png"), "avatar.png supported");
        check((Boolean) imgOk.invoke(null, "pic.webp"), "pic.webp supported");
        check(!(Boolean) imgOk.invoke(null, "song.mp3"), "song.mp3 rejected");
        check(!(Boolean) imgOk.invoke(null, (Object) null), "null rejected");

        // 4. AA <-> Navi split zone (#30 imp 1)
        Class<?> cs = Class.forName("io.github.k8home.CornerService");
        Method zone = cs.getDeclaredMethod("splitZoneForPackage", String.class); zone.setAccessible(true);
        check((Integer) zone.invoke(null, "com.mnsoft.navi") == 1, "com.mnsoft.navi -> zone 1");
        check((Integer) zone.invoke(null, "com.google.android.projection.sink") == 2, "AA projection -> zone 2");
        check((Integer) zone.invoke(null, "io.github.k8home") == 0, "home -> zone 0");

        // 5. TrackBannerView source labels (#30 imp 3)
        Class<?> tb = Class.forName("io.github.k8home.TrackBannerView");
        Method srcLbl = tb.getDeclaredMethod("sourceLabel", String.class); srcLbl.setAccessible(true);
        check("CarPlay".equals(srcLbl.invoke(null, "carplay")), "TrackBanner CarPlay label");
        check("AA".equals(srcLbl.invoke(null, "aa")), "TrackBanner AA label");
        check("DMB".equals(srcLbl.invoke(null, "dmb")), "TrackBanner DMB label");

        System.out.println("V179_JAVA_OK " + passed);
    }
}
'''


def main():
    # Static checks for #11, #32, #10, #29, #30
    media_src = (SRC / "StockMedia.java").read_text(encoding="utf-8")
    assert "projTitleChanged" in media_src and "isProjectionTrackReset" in media_src, "#11 CarPlay fix missing"

    guard_src = (SRC / "PopupGuardService.java").read_text(encoding="utf-8")
    assert "com.mobis.intent.action.VR_FINISH" in guard_src and "com.hkmc.intent.action.end_dialog_vr" in guard_src, "#32 VR_FINISH missing"
    assert "showTrackTopBannerIfEnabled" in guard_src, "#30(3) track top banner missing"

    home_src = (SRC / "HomeActivity.java").read_text(encoding="utf-8")
    assert "BuiltInPhotoPicker.show" in home_src, "#30(2) built-in photo picker missing"
    assert "resumeAnimArmed = false;" in home_src, "#32 opaque home resume missing"
    assert "setVehicleBodyActive" in home_src, "#29 8-inch StockBody bridge missing"

    html = (ROOT / "assets" / "index.html").read_text(encoding="utf-8")
    assert "tpms-modal" in html and "openTpmsModal" in html, "#29 TPMS modal missing"
    assert "detail-settings-row has-out" in html, "#32 legacy overlap fix missing"
    assert "nav-aa-split-mode-toggle" in html and "track-popup-mode-toggle" in html, "#30(1)/(3) toggles missing"

    # Compile & run pure JVM tests against android-19 android.jar + stub org.json (android.jar includes org.json!)
    sdk = Path(os.environ.get("ANDROID_SDK_ROOT", r"C:\Users\dlatn\.local\share\android-sdk"))
    android_jar = sdk / "platforms" / "android-19" / "android.jar"
    java_bin = Path(os.environ["JAVA_HOME"]) / "bin" if os.environ.get("JAVA_HOME") else Path(r"C:\Program Files\Eclipse Adoptium\jdk-17.0.21.10002-hotspot\bin")
    javac = str(java_bin / "javac.exe") if (java_bin / "javac.exe").exists() else "javac"
    java = str(java_bin / "java.exe") if (java_bin / "java.exe").exists() else "java"

    # Compile minimal pure subset? StockHybrid imports com.hkmc.hev.HEVManager (in libs/ or stubs) -> use build_nemesis/javac classpath with stubs!
    stubs_dir = ROOT / "stubs"
    with tempfile.TemporaryDirectory() as td:
        td = Path(td)
        out = td / "classes"
        out.mkdir()
        src_files = [
            SRC / "StockHybrid.java",
            SRC / "MediaWork.java",
            SRC / "StockRadio.java",
            SRC / "BuiltInPhotoPicker.java",
            SRC / "TrackBannerView.java",
            SRC / "VoiceOverlayView.java",
            SRC / "CornerService.java",
            SRC / "ThemePrefs.java",
            SRC / "StockMedia.java",
            SRC / "StockNavigation.java",
            SRC / "StockRoute.java",
            SRC / "MediaKeys.java",
            SRC / "CoverWork.java",
            SRC / "CoverStore.java",
            SRC / "CoverIndex.java",
            SRC / "MediaCoverController.java",
            SRC / "BluetoothCoverArt.java",
            SRC / "BroadcastCoverArt.java",
            SRC / "OnlineCoverArt.java",
            SRC / "StationArt.java",
            SRC / "UsbCoverArt.java",
            SRC / "UsbMusicClient.java",
            SRC / "UsbMounts.java",
            SRC / "NavBarService.java",
            SRC / "PopupGuardService.java",
        ]
        # Compile the full src tree (fast ~2s) so all cross-references resolve cleanly
        all_java = [str(p) for p in (ROOT / "src").rglob("*.java")]
        if stubs_dir.is_dir():
            all_java += [str(p) for p in stubs_dir.rglob("*.java")]
        all_java.append(str(fake_r.write(ROOT, td / "gen")))
        test_java = td / "V179Test.java"
        test_java.write_text(JAVA_TEST, encoding="utf-8")
        subprocess.run([javac, "-encoding", "UTF-8", "-cp", str(android_jar), "-d", str(out), *all_java, str(test_java)], check=True)
        # Provide minimal org.json? android.jar has stub JSONObject (throws RuntimeException("Stub!")), so add json.jar if needed —
        # Actually, let's check if android.jar stubs JSONObject! Use pure Python or tiny JSONObject shim on classpath BEFORE android.jar!
        shim = td / "org" / "json"
        shim.mkdir(parents=True)
        (shim / "JSONException.java").write_text("package org.json; public class JSONException extends Exception { public JSONException(String m){super(m);} }\n", encoding="utf-8")
        (shim / "JSONArray.java").write_text("package org.json; import java.util.*; public class JSONArray { final List<Object> l=new ArrayList<>(); public JSONArray put(Object v){l.add(v);return this;} public int length(){return l.size();} }\n", encoding="utf-8")
        (shim / "JSONObject.java").write_text(r'''package org.json;
import java.util.*;
public class JSONObject {
  final Map<String,Object> m = new LinkedHashMap<>();
  public JSONObject() {}
  public JSONObject(String s) throws JSONException {
    s = s.trim();
    if (s.startsWith("{") && s.endsWith("}")) s = s.substring(1, s.length()-1).trim();
    if (s.isEmpty()) return;
    for (String part : s.split(",")) {
      int c = part.indexOf(':');
      if (c < 0) continue;
      String k = part.substring(0, c).trim().replace("\"", "");
      String v = part.substring(c + 1).trim();
      if ("true".equals(v)) m.put(k, Boolean.TRUE);
      else if ("false".equals(v)) m.put(k, Boolean.FALSE);
      else if (v.startsWith("\"")) m.put(k, v.substring(1, v.length()-1));
      else m.put(k, Integer.valueOf(Integer.parseInt(v)));
    }
  }
  public JSONObject put(String k, Object v) throws JSONException { m.put(k, v); return this; }
  public JSONObject put(String k, int v) throws JSONException { m.put(k, v); return this; }
  public JSONObject put(String k, boolean v) throws JSONException { m.put(k, v); return this; }
  public Object remove(String k) { return m.remove(k); }
  public boolean has(String k) { return m.containsKey(k); }
  public int optInt(String k, int def) { Object v = m.get(k); return v instanceof Number ? ((Number)v).intValue() : def; }
  public boolean optBoolean(String k, boolean def) { Object v = m.get(k); return v instanceof Boolean ? (Boolean)v : def; }
  public String optString(String k, String def) { Object v = m.get(k); return v == null ? def : String.valueOf(v); }
}
''', encoding="utf-8")
        shim_out = td / "shim"
        shim_out.mkdir()
        subprocess.run([javac, "-encoding", "UTF-8", "-d", str(shim_out),
                        str(shim / "JSONException.java"), str(shim / "JSONArray.java"), str(shim / "JSONObject.java")], check=True)
        cp = os.pathsep.join([str(shim_out), str(out), str(android_jar)])
        subprocess.run([java, "-Dfile.encoding=UTF-8", "-cp", cp, "V179Test"], check=True)
    print("ALL_V179_TESTS_PASSED")


if __name__ == "__main__":
    main()
