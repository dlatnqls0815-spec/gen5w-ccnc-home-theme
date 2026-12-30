#!/usr/bin/env python3
"""1.0.241 / split 1.0.94 회귀 검증:
1) EV6 ECOUI 분할 창(x=1276, w=644) + K8(x=1280, w=640) 높이 대여(PanelHeightLease) 및 StockPanelEntry/BluetoothConnectionNotice JVM 검증
2) EV6 CAN-FD 창문 상세 콜백(StockBody.winDetailState / combineWindowState / windowListener 선등록) JVM 검증
3) VehicleWidget / VehicleRenderer / NavBarService / HomeActivity(nav-bar-toggle) 정적 검증
4) split_panel.html 및 index.html EV6 실차 페이로드 + K8 HEV 회귀 Playwright(Edge) 실행 검증
"""
import argparse
import os
import shutil
import subprocess
import sys
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / "src" / "io" / "github" / "k8home"
SPLIT_TOOLS = ROOT / "tools" / "k8_split"


def find_sdk_and_jdk():
    sdk_candidates = [
        Path(os.environ.get("ANDROID_SDK_ROOT", "")),
        Path(os.environ.get("ANDROID_HOME", "")),
        Path("/Users/hwan-i/k8-tools/android-sdk"),
        Path.home() / ".local" / "share" / "android-sdk",
    ]
    android_jar = None
    for s in sdk_candidates:
        if not str(s):
            continue
        jar = s / "platforms" / "android-19" / "android.jar"
        if jar.is_file():
            android_jar = jar
            break
    assert android_jar, "android-19/android.jar not found"

    jdk_candidates = [
        Path(os.environ.get("JAVA_HOME", "")) / "bin",
        Path("/Users/hwan-i/k8-tools/jdk17/Contents/Home/bin"),
    ]
    javac = java = None
    for d in jdk_candidates:
        jc = d / ("javac.exe" if os.name == "nt" else "javac")
        jv = d / ("java.exe" if os.name == "nt" else "java")
        if jc.is_file() and jv.is_file():
            javac, java = str(jc), str(jv)
            break
    if not javac:
        javac, java = shutil.which("javac"), shutil.which("java")
    assert javac and java, "javac/java not found"
    return android_jar, javac, java


def test_split_overlay_and_lease(android_jar, javac, java):
    """Test PanelHeightLease (K8 1280x640 & EV6 1276x644) and StockPanelEntry generation + compile."""
    sys.path.insert(0, str(SPLIT_TOOLS))
    import overlay

    hook_dir = ROOT / "private" / "blackr-split" / "hook" / "src" / "kr" / "blackr" / "split" / "hook"
    stubs_dir = ROOT / "private" / "blackr-theme" / "stubs" / "hmgapi" / "hook"
    assert hook_dir.is_dir(), f"Missing {hook_dir}"

    with tempfile.TemporaryDirectory(prefix="k8_v241_lease_") as tmp:
        td = Path(tmp)
        lease_java = overlay.lease(td)
        entry_java = overlay.entry(td)
        entry_text = entry_java.read_text(encoding="utf-8")
        assert "root.getWidth()==640 || root.getWidth()==644" in entry_text, "entry leaseFailCount missing 644"
        assert "(location[0]==1276 && root.getWidth()==644)" in entry_text, "entry geometrySafe missing root 1276/644"
        assert "(location[0]==1276 && parent.getWidth()==644)" in entry_text, "entry geometrySafe missing parent 1276/644"

        # 1a. Compile PanelHeightLease with minimal JVM runtime stubs so we can execute acquire/release directly!
        stub_dir = td / "stubs"
        (stub_dir / "android" / "util").mkdir(parents=True)
        (stub_dir / "android" / "view").mkdir(parents=True)
        (stub_dir / "android" / "util" / "DisplayMetrics.java").write_text(
            "package android.util;\n"
            "public class DisplayMetrics { public int widthPixels = 1920, heightPixels = 720, densityDpi = 240; }\n",
            encoding="utf-8",
        )
        (stub_dir / "android" / "view" / "Gravity.java").write_text(
            "package android.view;\n"
            "public class Gravity {\n"
            "  public static final int LEFT = 3;\n"
            "  public static final int RIGHT = 5;\n"
            "  public static final int TOP = 48;\n"
            "  public static final int HORIZONTAL_GRAVITY_MASK = 7;\n"
            "  public static final int VERTICAL_GRAVITY_MASK = 112;\n"
            "}\n",
            encoding="utf-8",
        )
        (stub_dir / "android" / "view" / "Display.java").write_text(
            "package android.view;\n"
            "import android.util.DisplayMetrics;\n"
            "public class Display {\n"
            "  public int id = 0, w = 1920, h = 720, dpi = 240;\n"
            "  public int getDisplayId() { return id; }\n"
            "  public void getRealMetrics(DisplayMetrics m) { m.widthPixels = w; m.heightPixels = h; m.densityDpi = dpi; }\n"
            "}\n",
            encoding="utf-8",
        )
        (stub_dir / "android" / "view" / "ViewGroup.java").write_text(
            "package android.view;\n"
            "public class ViewGroup {\n"
            "  public static class LayoutParams {\n"
            "    public static final int MATCH_PARENT = -1;\n"
            "    public int width, height;\n"
            "  }\n"
            "}\n",
            encoding="utf-8",
        )
        (stub_dir / "android" / "view" / "WindowManager.java").write_text(
            "package android.view;\n"
            "public interface WindowManager {\n"
            "  Display getDefaultDisplay();\n"
            "  void updateViewLayout(View v, ViewGroup.LayoutParams p);\n"
            "  class LayoutParams extends ViewGroup.LayoutParams {\n"
            "    public int type, x, y, gravity;\n"
            "    private CharSequence title = \"\";\n"
            "    public CharSequence getTitle() { return title; }\n"
            "    public void setTitle(CharSequence t) { title = t == null ? \"\" : t; }\n"
            "    public int copyFrom(LayoutParams o) {\n"
            "      this.type = o.type; this.x = o.x; this.y = o.y; this.width = o.width; this.height = o.height;\n"
            "      this.gravity = o.gravity; this.title = o.title; return 0;\n"
            "    }\n"
            "  }\n"
            "}\n",
            encoding="utf-8",
        )
        (stub_dir / "android" / "view" / "View.java").write_text(
            "package android.view;\n"
            "public class View {\n"
            "  public int w, h;\n"
            "  public ViewGroup.LayoutParams lp;\n"
            "  public int getWidth() { return w; }\n"
            "  public int getHeight() { return h; }\n"
            "  public ViewGroup.LayoutParams getLayoutParams() { return lp; }\n"
            "}\n",
            encoding="utf-8",
        )

        test_java = td / "LeaseUnitTest.java"
        test_java.write_text(
            """
package kr.blackr.split.hook;

import android.view.Display;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;

public class LeaseUnitTest {
    static int n = 0;
    static void check(boolean ok, String msg) {
        n++;
        if (!ok) throw new AssertionError("FAIL: " + msg);
        System.out.println("  OK " + msg);
    }

    static class FakeWM implements WindowManager {
        final Display display = new Display();
        int updates = 0;
        @Override public Display getDefaultDisplay() { return display; }
        @Override public void updateViewLayout(View v, ViewGroup.LayoutParams p) {
            updates++;
            LayoutParams lp = (LayoutParams) p;
            LayoutParams cur = (LayoutParams) v.lp;
            cur.copyFrom(lp);
            if (lp.height > 0) v.h = lp.height;
            if (lp.width > 0) v.w = lp.width;
        }
    }

    static View makeRoot(int x, int w, int h, int lpH, int type, int gravity, String title) {
        View v = new View();
        v.w = w; v.h = h;
        WindowManager.LayoutParams p = new WindowManager.LayoutParams();
        p.type = type; p.x = x; p.y = 0; p.width = w; p.height = lpH; p.gravity = gravity;
        p.setTitle(title);
        v.lp = p;
        return v;
    }

    public static void main(String[] args) {
        // 1. K8 (x=1280, w=640, h=720) -> lease to 626 & release to 720
        FakeWM wmK8 = new FakeWM();
        PanelHeightLease leaseK8 = new PanelHeightLease(wmK8);
        View rootK8 = makeRoot(1280, 640, 720, 720, 2045, Gravity.LEFT | Gravity.TOP, "");
        check(leaseK8.acquire(rootK8, 626), "K8 1280x640 acquire(626)");
        check(rootK8.h == 626 && ((WindowManager.LayoutParams) rootK8.lp).height == 626, "K8 height updated to 626");
        leaseK8.release();
        check(rootK8.h == 720 && ((WindowManager.LayoutParams) rootK8.lp).height == 720, "K8 release restores 720");

        // 2. EV6 ECOUI (x=1276, w=644, h=720) -> lease to 626 & release to 720
        FakeWM wmEv6 = new FakeWM();
        PanelHeightLease leaseEv6 = new PanelHeightLease(wmEv6);
        View rootEv6 = makeRoot(1276, 644, 720, 720, 2045, Gravity.LEFT | Gravity.TOP, "com.mobis.splitscreen.right");
        check(leaseEv6.acquire(rootEv6, 626), "EV6 1276x644 acquire(626)");
        check(rootEv6.h == 626 && ((WindowManager.LayoutParams) rootEv6.lp).height == 626, "EV6 height updated to 626");
        leaseEv6.release();
        check(rootEv6.h == 720 && ((WindowManager.LayoutParams) rootEv6.lp).height == 720, "EV6 release restores 720");

        // 3. EV6 already at 626 -> idempotent acquire & release restores 720
        FakeWM wmEv6Re = new FakeWM();
        PanelHeightLease leaseEv6Re = new PanelHeightLease(wmEv6Re);
        View rootEv6Re = makeRoot(1276, 644, 626, 626, 2045, Gravity.LEFT | Gravity.TOP, "");
        check(leaseEv6Re.acquire(rootEv6Re, 626), "EV6 already-626 re-acquire(626)");
        leaseEv6Re.release();
        check(rootEv6Re.h == 720, "EV6 already-626 release restores 720");

        // 4. Reject invalid geometries/types/gravity/reservedTop
        FakeWM wmBad = new FakeWM();
        PanelHeightLease leaseBad = new PanelHeightLease(wmBad);
        check(!leaseBad.acquire(makeRoot(1276, 640, 720, 720, 2045, Gravity.LEFT, ""), 626), "Reject mismatched (1276, 640)");
        check(!leaseBad.acquire(makeRoot(1280, 644, 720, 720, 2045, Gravity.LEFT, ""), 626), "Reject mismatched (1280, 644)");
        check(!leaseBad.acquire(makeRoot(1200, 640, 720, 720, 2045, Gravity.LEFT, ""), 626), "Reject unknown x=1200");
        check(!leaseBad.acquire(makeRoot(1276, 644, 720, 720, 2002, Gravity.LEFT, ""), 626), "Reject wrong type=2002");
        check(!leaseBad.acquire(makeRoot(1276, 644, 720, 720, 2045, Gravity.RIGHT, ""), 626), "Reject wrong gravity=RIGHT");
        check(!leaseBad.acquire(makeRoot(1276, 644, 720, 720, 2045, Gravity.LEFT, ""), 635), "Reject wrong reservedTop=635");

        System.out.println("LEASE_UNIT_OK " + n);
    }
}
""",
            encoding="utf-8",
        )
        cls_dir = td / "cls"
        cls_dir.mkdir()
        stub_files = [str(p) for p in stub_dir.rglob("*.java")]
        subprocess.run(
            [javac, "-encoding", "UTF-8", "--release", "8", "-d", str(cls_dir), *stub_files, str(lease_java), str(test_java)],
            check=True,
        )
        subprocess.run([java, "-cp", str(cls_dir), "kr.blackr.split.hook.LeaseUnitTest"], check=True)

        # 1b. Compile BluetoothConnectionNotice + K8NoticeBridge + K8PopupGuard with android-19 + check 644 & fallback reflection
        bt_src = (SPLIT_TOOLS / "notice" / "BluetoothConnectionNotice.java").read_text(encoding="utf-8")
        assert "(hostWidth!=640 && hostWidth!=644)" in bt_src, "BluetoothConnectionNotice missing 644"
        cg_java = overlay.call_guard(td)
        pe_java = overlay.phone_end(td)
        bp_java = overlay.bluetooth_panel(td)
        bp_text = bp_java.read_text(encoding="utf-8")
        assert 'uniqueField(host, "nG", host, true)' in bp_text
        assert 'uniqueField(host, "oI", panel, false)' in bp_text
        assert 'uniqueField(panel, "vV", Bitmap.class, false)' in bp_text

        reflect_test = td / "Ev6ReflectUnitTest.java"
        reflect_test.write_text(
            """
package kr.blackr.split.hook;

import java.lang.reflect.Field;

public class Ev6ReflectUnitTest {
    static int n = 0;
    static void check(boolean ok, String msg) {
        n++;
        if (!ok) throw new AssertionError("FAIL: " + msg);
        System.out.println("  OK " + msg);
    }

    static class K8Home { static K8Home nG; int mCallStatus = 0; }
    static class Ev6Home { static Ev6Home pZ; int mCallStatus = 0; }
    static class AmbigHome { static AmbigHome a; static AmbigHome b; int mCallStatus = 0; }

    public static class CallStateHolder { public int getCallState() { return 0; } }
    static class K8Meta { CallStateHolder iU; String other; }
    static class Ev6Meta { String title; CallStateHolder kQ; int flag; }
    static class AmbigMeta { CallStateHolder a; CallStateHolder b; }

    public static void main(String[] args) throws Exception {
        // StockCallGuard: K8 nG
        K8Home.nG = new K8Home();
        StockCallGuard gK8 = new StockCallGuard(K8Home.class);
        check(!gK8.stockRequired(), "StockCallGuard K8 nG mCallStatus=0 -> false");
        K8Home.nG.mCallStatus = 2;
        check(gK8.stockRequired(), "StockCallGuard K8 nG mCallStatus=2 -> true");

        // StockCallGuard: EV6 renamed singleton pZ
        Ev6Home.pZ = new Ev6Home();
        StockCallGuard gEv6 = new StockCallGuard(Ev6Home.class);
        check(!gEv6.stockRequired(), "StockCallGuard EV6 renamed singleton pZ mCallStatus=0 -> false");
        Ev6Home.pZ.mCallStatus = 1;
        check(gEv6.stockRequired(), "StockCallGuard EV6 renamed singleton pZ mCallStatus=1 -> true");

        // StockCallGuard: Ambiguous -> fail-open true
        AmbigHome.a = new AmbigHome(); AmbigHome.b = new AmbigHome();
        StockCallGuard gAmb = new StockCallGuard(AmbigHome.class);
        check(gAmb.stockRequired(), "StockCallGuard ambiguous -> fail-open true");

        // K8PopupGuard.findCallStateHolderField: K8 iU, EV6 renamed kQ, ambiguous throws
        Field f1 = K8PopupGuard.findCallStateHolderField(K8Meta.class, "iU");
        check("iU".equals(f1.getName()), "K8PopupGuard K8 iU exact match");
        Field f2 = K8PopupGuard.findCallStateHolderField(Ev6Meta.class, "iU");
        check("kQ".equals(f2.getName()), "K8PopupGuard EV6 renamed kQ fallback match");
        boolean threw = false;
        try { K8PopupGuard.findCallStateHolderField(AmbigMeta.class, "iU"); }
        catch (NoSuchFieldException expected) { threw = true; }
        check(threw, "K8PopupGuard ambiguous CallStateHolder throws NoSuchFieldException");

        System.out.println("EV6_REFLECT_UNIT_OK " + n);
    }
}
""",
            encoding="utf-8",
        )
        cls_split = td / "cls_split"
        cls_split.mkdir()
        notice_files = [str(p) for p in (SPLIT_TOOLS / "notice").glob("*.java")]
        hook_stubs = [str(p) for p in stubs_dir.glob("*.java")]
        subprocess.run(
            [javac, "-encoding", "UTF-8", "--release", "8", "-cp", str(android_jar), "-d", str(cls_split),
             *hook_stubs, str(SPLIT_TOOLS / "K8PopupGuard.java"), str(cg_java), str(pe_java), str(reflect_test), *notice_files],
            check=True,
        )
        cls_uri = td / "cls_uri"
        (td / "uri_src" / "android" / "net").mkdir(parents=True)
        (td / "uri_src" / "android" / "net" / "Uri.java").write_text(
            "package android.net;\npublic class Uri { public static Uri parse(String s) { return new Uri(); } }\n",
            encoding="utf-8",
        )
        cls_uri.mkdir()
        subprocess.run([javac, "-encoding", "UTF-8", "--release", "8", "-d", str(cls_uri),
                        str(td / "uri_src" / "android" / "net" / "Uri.java")], check=True)
        subprocess.run([java, "-cp", f"{cls_uri}{os.pathsep}{cls_split}{os.pathsep}{android_jar}", "kr.blackr.split.hook.Ev6ReflectUnitTest"], check=True)
        print("  OK BluetoothConnectionNotice + K8NoticeBridge + K8PopupGuard + StockCallGuard/PhoneEnd/BluetoothPanelState (640/644 + EV6 reflect)")


def test_stock_body_windows(android_jar, javac, java):
    """Test StockBody.winDetailState, combineWindowState, listener registration order, and onWindowDetailOpenStateChanged."""
    sb_text = (SRC / "StockBody.java").read_text(encoding="utf-8")
    assert "onWindowDetailOpenStateChanged" in sb_text, "StockBody missing onWindowDetailOpenStateChanged"
    idx_win = sb_text.index("windowListener = add(new Window(owner));")
    idx_door = sb_text.index("doorListener = add(new Door(owner));")
    assert idx_win < idx_door, "StockBody must register windowListener BEFORE doorListener"

    with tempfile.TemporaryDirectory(prefix="k8_v241_body_") as tmp:
        td = Path(tmp)
        test_java = td / "StockBodyWinTest.java"
        test_java.write_text(
            """
package io.github.k8home;

public class StockBodyWinTest {
    static int n = 0;
    static void check(boolean ok, String msg) {
        n++;
        if (!ok) throw new AssertionError("FAIL: " + msg);
        System.out.println("  OK " + msg);
    }

    public static void main(String[] args) {
        // winDetailState: 0 -> 0(closed), 1..100 -> 1(open), invalid/sentinel -> -1
        check(StockBody.winDetailState(0) == 0, "detail 0 -> closed(0)");
        check(StockBody.winDetailState(1) == 1, "detail 1 -> open(1)");
        check(StockBody.winDetailState(50) == 1, "detail 50 -> open(1)");
        check(StockBody.winDetailState(100) == 1, "detail 100 -> open(1)");
        check(StockBody.winDetailState(-1) == -1, "detail -1 -> unknown(-1)");
        check(StockBody.winDetailState(101) == -1, "detail 101 -> unknown(-1)");
        check(StockBody.winDetailState(254) == -1, "detail 254 -> unknown(-1)");
        check(StockBody.winDetailState(255) == -1, "detail 255 -> unknown(-1)");

        // combineWindowState: EV6 detail-only, K8 basic-only, both, unknown
        check(StockBody.combineWindowState(0, 1) == 1, "EV6 basic=0 detail=1 -> open(1)");
        check(StockBody.combineWindowState(-1, 1) == 1, "EV6 basic=-1 detail=1 -> open(1)");
        check(StockBody.combineWindowState(-1, 0) == 0, "EV6 basic=-1 detail=0 -> closed(0)");
        check(StockBody.combineWindowState(0, 0) == 0, "EV6 basic=0 detail=0 -> closed(0)");
        check(StockBody.combineWindowState(1, -1) == 1, "K8 basic=1 detail=-1 -> open(1)");
        check(StockBody.combineWindowState(0, -1) == 0, "K8 basic=0 detail=-1 -> closed(0)");
        check(StockBody.combineWindowState(1, 0) == 1, "Either open (basic=1, detail=0) -> open(1)");
        check(StockBody.combineWindowState(-1, -1) == -1, "Both unknown -> -1");

        System.out.println("STOCK_BODY_WIN_OK " + n);
    }
}
""",
            encoding="utf-8",
        )
        cls_dir = td / "cls"
        cls_dir.mkdir()
        bcm_stubs = [str(p) for p in (ROOT / "stubs").rglob("*.java")]
        mk_stub = td / "MediaKeys.java"
        mk_stub.write_text("package io.github.k8home;\nfinal class MediaKeys { static int queryBodyFuel() { return -1; } }\n", encoding="utf-8")
        subprocess.run(
            [javac, "-encoding", "UTF-8", "--release", "8", "-cp", str(android_jar), "-d", str(cls_dir),
             *bcm_stubs,
             str(SRC / "TirePressure.java"),
             str(SRC / "CanDump.java"),
             str(SRC / "IceFuelTracker.java"),
             str(mk_stub),
             str(SRC / "StockBody.java"),
             str(test_java)],
            check=True,
        )
        subprocess.run([java, "-cp", f"{cls_dir}{os.pathsep}{android_jar}", "io.github.k8home.StockBodyWinTest"], check=True)


def test_java_wiring_static():
    vw = (SRC / "VehicleWidget.java").read_text(encoding="utf-8")
    for k in ('"socPercent"', '"evRange"', '"rangeUnit"', '"isEv"', '"chargeState"', '"chargeRemMin"'):
        assert k in vw, f"VehicleWidget missing {k}"

    vr = (SRC / "VehicleRenderer.java").read_text(encoding="utf-8")
    assert 'hy.optBoolean("isEv", false)' in vr
    assert 'hy.optInt("socPercent", -1)' in vr
    assert '"배터리 잔량"' in vr and '"평균 전비"' in vr and '"km/kWh"' in vr

    nb = (SRC / "NavBarService.java").read_text(encoding="utf-8")
    assert 'snap.optBoolean("isEv", false)' in nb and 'snap.optInt("socPercent", -1) >= 0' in nb

    ha = (SRC / "HomeActivity.java").read_text(encoding="utf-8")
    idx_toggle = ha.index('if ("nav-bar-toggle".equals(action))')
    assert "NavBarService.notifyOverlayPrefsChanged(this);" in ha[idx_toggle:idx_toggle + 600]
    idx_hev = ha.index('"stock-hev".equals(action)')
    assert "com.mobis.intent.action.EV_SHORTCUT" in ha[idx_hev:idx_hev + 400], "HomeActivity stock-hev missing EV_SHORTCUT fallback"

    sc = (SRC / "StockClimate.java").read_text(encoding="utf-8")
    assert "DirectBinding" in sc and "com.hkmc.micom.datc" in sc, "StockClimate missing DirectBinding fallback"
    for forbidden in ("setFrontClimateControl", "setVRClimateStatus", "setVRClimateFloatVal"):
        assert forbidden not in sc, f"StockClimate must stay strictly read-only (found {forbidden})"

    bsh = (SRC / "bridge" / "ui" / "BridgeSplitHost.java").read_text(encoding="utf-8")
    assert "setHandoffFreeze" in bsh and "prepareResume" in bsh and "getLocalActions()" in bsh

    print("  OK VehicleWidget / VehicleRenderer / NavBarService / HomeActivity / StockClimate / BridgeSplitHost static wiring")


def test_browser_ev6_and_hev(capture=False):
    node = shutil.which("node") or "/Users/hwan-i/k8-tools/node/bin/node"
    pw = os.environ.get("K8_PLAYWRIGHT", "/Users/hwan-i/k8-tools/pw/node_modules/playwright-core")
    if not Path(pw).exists():
        print("  SKIP Playwright browser test (K8_PLAYWRIGHT not found)")
        return

    script = r"""
const path = require('path');
const fs = require('fs');
const { chromium } = require(process.env.K8_PLAYWRIGHT);

const ROOT = process.env.K8_ROOT;
const CAPTURE = process.env.K8_CAPTURE === '1';

function findBrowser() {
  const cands = [
    '/Applications/Microsoft Edge.app/Contents/MacOS/Microsoft Edge',
    '/Applications/Google Chrome.app/Contents/MacOS/Google Chrome',
    'C:\\Program Files (x86)\\Microsoft\\Edge\\Application\\msedge.exe',
    'C:\\Program Files\\Microsoft\\Edge\\Application\\msedge.exe',
  ];
  for (const p of cands) if (fs.existsSync(p)) return p;
  return undefined;
}

(async () => {
  const execPath = findBrowser();
  const browser = await chromium.launch({ executablePath: execPath, headless: true });
  try {
    // 1. split_panel.html EV6 + K8 HEV verification
    const page = await browser.newPage({ viewport: { width: 783, height: 765 } });
    await page.goto('file://' + path.join(ROOT, 'assets/split_panel.html'), { waitUntil: 'load' });
    await page.evaluate(() => {
      document.body.classList.add('widget');
      document.body.style.width = '783px';
      document.body.style.height = '765px';
      if (window.K8Split && window.K8Split.reveal) window.K8Split.reveal(true);
    });

    // EV6 real-car payload from 0-vehicle.txt / 2-blackbox.txt + open driver window + TPMS
    const ev6Hybrid = {
      isEv: true, soc: 186, socPercent: 93, evRange: 313, totalRange: 313,
      avgFuel: 57, mode: 255, ready: 255, batteryCapWh: 77400, chargeState: 0, rangeUnit: 'km'
    };
    const ev6Vehicle = {
      door: [0, 0, 0, 0], win: [1, 0, 0, 0], trunk: 0, sunroof: 0, hood: 0, park: 1,
      lamp: [0, 0, 0], tire: [36, 36, 35, 34], tpmsWarn: [0, 0, 0, 1], tireUnit: 'psi', tireSeen: true,
      tmin: 42, trip: 24.8, odo: 41250, hy: ev6Hybrid
    };

    const ev6VehRes = await page.evaluate((payload) => {
      window.K8Split.wantPage('vehicle');
      window.K8Split.vehicle(JSON.stringify(payload));
      const root = document.getElementById('vs-in');
      return {
        text: root.innerText,
        dialVal: root.querySelector('.vs-dial-val') && root.querySelector('.vs-dial-val').innerText.trim(),
        rwCap: root.querySelector('.vs-rw-cap') && root.querySelector('.vs-rw-cap').innerText.trim(),
        dialSub: root.querySelector('.vs-dial-sub') && root.querySelector('.vs-dial-sub').innerText.trim(),
        rngVal: root.querySelector('.vs-rng-val') && root.querySelector('.vs-rng-val').innerText.trim(),
        tires: Array.from(root.querySelectorAll('.vs-tire')).map(e => e.innerText.replace(/\s+/g, ' ').trim()),
        warnTires: root.querySelectorAll('.vs-tire.warn').length,
        openWinBars: root.querySelectorAll('.vs-wbar.open').length,
      };
    }, ev6Vehicle);

    const assert = (cond, msg) => { if (!cond) throw new Error('FAIL: ' + msg + ' | got=' + JSON.stringify(ev6VehRes)); };
    assert(ev6VehRes.dialVal === '93%', 'EV6 vehicle dial should be 93%');
    assert(ev6VehRes.rwCap === '배터리 잔량', 'EV6 vehicle cap should be 배터리 잔량');
    assert(ev6VehRes.dialSub === '배터리', 'EV6 vehicle sub should be 배터리');
    assert(ev6VehRes.rngVal.includes('313') && ev6VehRes.rngVal.includes('km'), 'EV6 vehicle range should be 313 km');
    assert(ev6VehRes.text.includes('평균 전비') && ev6VehRes.text.includes('5.7') && ev6VehRes.text.includes('km/kWh'), 'EV6 vehicle efficiency should be 평균 전비 5.7 km/kWh');
    assert(ev6VehRes.text.includes('운전석 열림') && ev6VehRes.openWinBars === 1, 'EV6 vehicle open driver window');
    assert(ev6VehRes.tires.length === 4 && ev6VehRes.warnTires === 1, 'EV6 vehicle 4 TPMS boxes with 1 warn');
    console.log('  OK split_panel EV6 vehicle page (93%, 313km, 5.7 km/kWh, open window, 4 TPMS)');

    if (CAPTURE) {
      const capDir = path.join(ROOT, 'captures');
      fs.mkdirSync(capDir, { recursive: true });
      await page.screenshot({ path: path.join(capDir, 'v241_ev6_vehicle_day.png') });
      const nightWarnBg = await page.evaluate((payload) => {
        document.body.classList.add('is-night');
        window.K8Split.vehicle(JSON.stringify(payload));
        const warnEl = document.querySelector('#vs-in .vs-tire.warn');
        return warnEl ? getComputedStyle(warnEl).backgroundColor : '';
      }, ev6Vehicle);
      if (nightWarnBg !== 'rgb(255, 138, 92)') {
        throw new Error('FAIL night .vs-tire.warn background overridden! got=' + nightWarnBg);
      }
      await page.screenshot({ path: path.join(capDir, 'v241_ev6_vehicle_night.png') });
      await page.evaluate(() => document.body.classList.remove('is-night'));
    } else {
      const nightWarnBg = await page.evaluate((payload) => {
        document.body.classList.add('is-night');
        window.K8Split.vehicle(JSON.stringify(payload));
        const warnEl = document.querySelector('#vs-in .vs-tire.warn');
        const bg = warnEl ? getComputedStyle(warnEl).backgroundColor : '';
        document.body.classList.remove('is-night');
        window.K8Split.vehicle(JSON.stringify(payload));
        return bg;
      }, ev6Vehicle);
      if (nightWarnBg !== 'rgb(255, 138, 92)') {
        throw new Error('FAIL night .vs-tire.warn background overridden! got=' + nightWarnBg);
      }
    }

    // EV6 hybrid page (even if mode omitted -> isEv/socPercent still opens page!)
    const ev6HyNoMode = Object.assign({}, ev6Hybrid);
    delete ev6HyNoMode.mode;
    const ev6HyRes = await page.evaluate((payload) => {
      window.K8Split.hybrid(JSON.stringify(payload));
      window.K8Split.wantPage('hybrid');
      return {
        hidden: document.getElementById('page-hybrid').hidden,
        cap: document.getElementById('hy-cap').textContent,
        mode: document.getElementById('hy-mode').textContent,
        soc: document.getElementById('hy-soc-n').textContent + document.getElementById('hy-soc-unit').textContent,
        fuelL: document.getElementById('hy-fuel-l').textContent,
        fuel: document.getElementById('hy-fuel').textContent,
        fuelU: document.getElementById('hy-fuel-u').textContent,
        range: document.getElementById('hy-range').textContent + document.getElementById('hy-range-u').textContent,
      };
    }, ev6HyNoMode);
    if (ev6HyRes.hidden || ev6HyRes.cap !== '전기차' || ev6HyRes.soc !== '93%' ||
        ev6HyRes.fuelL !== '평균 전비' || ev6HyRes.fuel !== '5.7' || ev6HyRes.fuelU !== 'km/kWh' || ev6HyRes.range !== '313km') {
      throw new Error('FAIL EV6 hybrid page: ' + JSON.stringify(ev6HyRes));
    }
    console.log('  OK split_panel EV6 hybrid page (전기차, 93%, 평균 전비 5.7 km/kWh, 313km)');

    if (CAPTURE) {
      await page.screenshot({ path: path.join(ROOT, 'captures', 'v241_ev6_hybrid_day.png') });
    }

    // K8 HEV regression check
    const k8Hev = { isEv: false, soc: 112, socPercent: 56, totalRange: 580, avgFuel: 182, mode: 2, ready: 1, rangeUnit: 'km' };
    const k8Veh = { door: [0, 0, 0, 0], win: [0, 0, 0, 0], trunk: 0, sunroof: 0, hood: 0, park: 0, fuel: 72, hy: k8Hev };
    const k8Res = await page.evaluate((veh, hy) => {
      window.K8Split.wantPage('vehicle');
      window.K8Split.vehicle(JSON.stringify(veh));
      const root = document.getElementById('vs-in');
      const vRes = {
        dialVal: root.querySelector('.vs-dial-val').innerText.trim(),
        rwCap: root.querySelector('.vs-rw-cap').innerText.trim(),
        dialSub: root.querySelector('.vs-dial-sub').innerText.trim(),
        text: root.innerText,
        tires: root.querySelectorAll('.vs-tire').length,
      };
      window.K8Split.hybrid(JSON.stringify(hy));
      window.K8Split.wantPage('hybrid');
      const hRes = {
        cap: document.getElementById('hy-cap').textContent,
        fuelL: document.getElementById('hy-fuel-l').textContent,
        fuelU: document.getElementById('hy-fuel-u').textContent,
      };
      return { vRes, hRes };
    }, k8Veh, k8Hev);
    if (k8Res.vRes.dialVal !== '72%' || k8Res.vRes.rwCap !== '연료 잔량' || !k8Res.vRes.text.includes('km/L') ||
        k8Res.vRes.tires !== 0 || k8Res.hRes.cap !== '하이브리드' || k8Res.hRes.fuelL !== '평균 연비' || k8Res.hRes.fuelU !== 'km/L') {
      throw new Error('FAIL K8 HEV regression: ' + JSON.stringify(k8Res));
    }
    console.log('  OK split_panel K8 HEV regression (연료 잔량 72%, 평균 연비 km/L, 하이브리드, TPMS hidden when unseen)');

    // 2. index.html EV6 TPMS modal verification
    const idxPage = await browser.newPage({ viewport: { width: 1920, height: 720 } });
    await idxPage.goto('file://' + path.join(ROOT, 'assets/index.html'), { waitUntil: 'load' });
    const finalIdx = await idxPage.evaluate((veh, hy) => {
      // Navigate through apps pages to find and click the TPMS tile
      const dotBtns = Array.from(document.querySelectorAll('[data-page^="apps"]'));
      let tile = document.querySelector('article.app-tile[data-tile-id="tpms"]');
      for (const b of dotBtns) {
        if (tile) break;
        b.click();
        tile = document.querySelector('article.app-tile[data-tile-id="tpms"]');
      }
      if (tile) tile.click();
      window.K8Home.hybridChanged(JSON.stringify(hy));
      window.K8Home.bodyChanged(JSON.stringify(veh));
      const modal = document.getElementById('tpms-modal');
      const meta = document.getElementById('tpms-meta');
      return {
        foundTile: !!tile,
        modalOpen: modal ? !modal.hidden : false,
        metaText: meta ? meta.innerText.trim() : '',
      };
    }, ev6Vehicle, ev6Hybrid);
    if (!finalIdx.modalOpen || !finalIdx.metaText.includes('EV 배터리 93%') ||
        !finalIdx.metaText.includes('주행 가능 313 km') ||
        !finalIdx.metaText.includes('평균 전비 5.7 km/kWh') ||
        !finalIdx.metaText.includes('창문 열림 1곳') ||
        finalIdx.metaText.includes('연료 ')) {
      throw new Error('FAIL index.html EV6 TPMS modal: ' + JSON.stringify(finalIdx));
    }
    console.log('  OK index.html EV6 TPMS modal (EV 배터리 93%, 313 km, 평균 전비 5.7 km/kWh, 창문 열림 1곳)');

    console.log('BROWSER_V241_OK');
  } finally {
    await browser.close();
  }
})().catch((e) => { console.error(e); process.exit(1); });
"""
    env = dict(os.environ, K8_PLAYWRIGHT=pw, K8_ROOT=str(ROOT), K8_CAPTURE="1" if capture else "0")
    subprocess.run([node, "-e", script], env=env, check=True)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--capture", action="store_true", help="Save visual verification PNGs to captures/")
    args = ap.parse_args()

    android_jar, javac, java = find_sdk_and_jdk()
    print("=== 1. PanelHeightLease & StockPanelEntry & BluetoothConnectionNotice (K8 640 + EV6 644) ===")
    test_split_overlay_and_lease(android_jar, javac, java)
    print("=== 2. StockBody EV6 window detail callback & combineWindowState ===")
    test_stock_body_windows(android_jar, javac, java)
    print("=== 3. VehicleWidget / VehicleRenderer / NavBarService / HomeActivity wiring ===")
    test_java_wiring_static()
    print("=== 4. split_panel.html EV6 real-car payload & K8 HEV regression (Playwright) ===")
    test_browser_ev6_and_hev(capture=args.capture)
    print("ALL_V241_EV6_TESTS_PASSED")


if __name__ == "__main__":
    main()
