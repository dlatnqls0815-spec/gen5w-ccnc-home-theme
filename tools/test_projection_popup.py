#!/usr/bin/env python3
"""PC JVM unit tests for 1.0.160 Android Auto / CarPlay right-side media OSD popup cancel."""
import fake_r
from pathlib import Path
import os
import shutil
import subprocess
import sys
import tempfile

ROOT = Path(__file__).resolve().parents[1]


def find_android_jar():
    candidates = [
        Path(os.environ.get("ANDROID_SDK_ROOT", "")) / "platforms/android-19/android.jar",
        Path(os.environ.get("ANDROID_HOME", "")) / "platforms/android-19/android.jar",
        Path.home() / ".local/share/android-sdk/platforms/android-19/android.jar",
        Path(os.environ.get("HOMEDRIVE", "C:") + os.environ.get("HOMEPATH", "")) / ".local/share/android-sdk/platforms/android-19/android.jar",
        ROOT.parent / "k8-ambient-sync/.tools/android19/android-4.4.2/android.jar",
    ]
    for p in candidates:
        if p.is_file():
            return p
    raise FileNotFoundError("android-19 android.jar not found")


def find_jdk():
    for cand in [
        Path(os.environ.get("JAVA_HOME", "")),
        Path.home() / ".local/share/jdk",
        Path("C:/Program Files/Eclipse Adoptium"),
        Path("C:/Program Files/Java"),
    ]:
        if not cand or not cand.exists():
            continue
        for exe in [cand / "bin/javac.exe", cand / "bin/javac"]:
            if exe.is_file():
                return cand
        for sub in sorted(cand.glob("jdk*")):
            for exe in [sub / "bin/javac.exe", sub / "bin/javac"]:
                if exe.is_file():
                    return sub
    javac = shutil.which("javac")
    if javac:
        return Path(javac).resolve().parents[1]
    raise RuntimeError("JDK not found")


ANDROID_SHIMS = {
    "android/content/Intent.java": r"""
package android.content;
import java.util.HashMap;
import java.util.Map;
public class Intent {
    private String action;
    private String pkg;
    private final Map<String, Object> extras = new HashMap<String, Object>();
    public Intent() {}
    public Intent(String action) { this.action = action; }
    public String getAction() { return action; }
    public Intent setPackage(String p) { this.pkg = p; return this; }
    public String getPackage() { return pkg; }
    public Intent putExtra(String k, int v) { extras.put(k, v); return this; }
    public Intent putExtra(String k, boolean v) { extras.put(k, v); return this; }
    public int getIntExtra(String k, int def) {
        Object v = extras.get(k);
        return v instanceof Integer ? (Integer) v : def;
    }
    public boolean getBooleanExtra(String k, boolean def) {
        Object v = extras.get(k);
        return v instanceof Boolean ? (Boolean) v : def;
    }
}
""",
    "android/content/Context.java": r"""
package android.content;
public abstract class Context {
    public Context getApplicationContext() { return this; }
    public void sendBroadcast(Intent intent) {}
}
""",
    "android/os/SystemClock.java": r"""
package android.os;
public final class SystemClock {
    public static long elapsedRealtime() { return 100000L; }
    public static long uptimeMillis() { return 100000L; }
}
""",
    "android/os/Looper.java": r"""
package android.os;
public final class Looper {
    private static final Looper MAIN = new Looper();
    public static Looper getMainLooper() { return MAIN; }
    public static Looper myLooper() { return MAIN; }
}
""",
    "android/os/Handler.java": r"""
package android.os;
public class Handler {
    public Handler() {}
    public Handler(Looper l) {}
    public boolean post(Runnable r) { return true; }
    public boolean postDelayed(Runnable r, long delay) { return true; }
}
""",
    "android/os/HandlerThread.java": r"""
package android.os;
public class HandlerThread extends Thread {
    public HandlerThread(String name) { super(name); }
    @Override public void start() {}
    public Looper getLooper() { return Looper.getMainLooper(); }
}
""",
    "android/util/Log.java": r"""
package android.util;
public final class Log {
    public static int i(String t, String m) { return 0; }
    public static int w(String t, String m) { return 0; }
    public static int w(String t, String m, Throwable e) { return 0; }
}
""",
}

TEST_JAVA = r"""
package io.github.k8home;

import android.content.Context;
import android.content.Intent;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

public class ProjectionPopupUnitTest {
    static final class RecordingContext extends Context {
        final List<Intent> sent = new ArrayList<Intent>();
        @Override public void sendBroadcast(Intent intent) {
            sent.add(intent);
        }
    }

    static void setOsdGuardMask(int mask) throws Exception {
        Field mf = CallPopupHost.class.getDeclaredField("osdMask");
        Field af = CallPopupHost.class.getDeclaredField("osdAt");
        mf.setAccessible(true);
        af.setAccessible(true);
        mf.setInt(null, mask);
        af.setLong(null, mask == 0 ? -1L : 100000L);
    }

    static void assertEq(String msg, Object want, Object got) {
        if (want == null ? got != null : !want.equals(got)) {
            throw new AssertionError(msg + ": want=" + want + " got=" + got);
        }
    }

    static void assertTrue(String msg, boolean cond) {
        if (!cond) throw new AssertionError(msg);
    }

    public static void main(String[] args) throws Exception {
        // 1. cancelMaskFor includes CANCEL_PROJECTION for aa and carplay, not for bt/radio/usb/stream
        int aaMask = MediaKeys.cancelMaskFor("aa");
        int cpMask = MediaKeys.cancelMaskFor("carplay");
        int btMask = MediaKeys.cancelMaskFor("bt");
        int fmMask = MediaKeys.cancelMaskFor("fm");
        int usbMask = MediaKeys.cancelMaskFor("usb");
        int melonMask = MediaKeys.cancelMaskFor("melon");
        int emptyMask = MediaKeys.cancelMaskFor("");

        assertEq("aa mask", MediaKeys.CANCEL_MEDIA | MediaKeys.CANCEL_PROJECTION, aaMask);
        assertEq("carplay mask", MediaKeys.CANCEL_MEDIA | MediaKeys.CANCEL_PROJECTION, cpMask);
        assertTrue("bt has no CANCEL_PROJECTION", (btMask & MediaKeys.CANCEL_PROJECTION) == 0);
        assertTrue("fm has no CANCEL_PROJECTION", (fmMask & MediaKeys.CANCEL_PROJECTION) == 0);
        assertTrue("usb has no CANCEL_PROJECTION", (usbMask & MediaKeys.CANCEL_PROJECTION) == 0);
        assertTrue("melon has no CANCEL_PROJECTION", (melonMask & MediaKeys.CANCEL_PROJECTION) == 0);
        assertTrue("unknown includes CANCEL_PROJECTION", (emptyMask & MediaKeys.CANCEL_PROJECTION) != 0);

        // 2. withoutGuarded: when HMG split guard does NOT report OSD_PROJECTION, keep aa/carplay mask
        setOsdGuardMask(0);
        assertEq("unguarded aa", aaMask, MediaKeys.withoutGuarded(aaMask, "aa"));
        assertEq("unguarded carplay", cpMask, MediaKeys.withoutGuarded(cpMask, "carplay"));

        setOsdGuardMask(CallPopupHost.OSD_BT | CallPopupHost.OSD_RADIO);
        assertEq("other guards only -> aa still active", aaMask, MediaKeys.withoutGuarded(aaMask, "aa"));

        // When HMG split guard DOES report OSD_PROJECTION, both CANCEL_PROJECTION and CANCEL_MEDIA are cleared
        setOsdGuardMask(CallPopupHost.OSD_PROJECTION);
        assertEq("guarded aa -> 0", 0, MediaKeys.withoutGuarded(aaMask, "aa"));
        assertEq("guarded carplay -> 0", 0, MediaKeys.withoutGuarded(cpMask, "carplay"));
        // BT must remain unaffected when only OSD_PROJECTION is set
        assertEq("guarded projection -> bt unaffected", btMask, MediaKeys.withoutGuarded(btMask, "bt"));
        setOsdGuardMask(0);

        // 3. sendProjectionOsdCancel sends package-targeted PAGE_CHANGED(0) and NEVER a global broadcast
        RecordingContext ctx = new RecordingContext();
        MediaKeys.sendProjectionOsdCancel(ctx, "aa");
        assertEq("aa cancel count", 2, ctx.sent.size());
        assertEq("aa[0] action", "com.android.launcher3.PAGE_CHANGED", ctx.sent.get(0).getAction());
        assertEq("aa[0] page", 0, ctx.sent.get(0).getIntExtra("com.android.launcher3.current_page", -1));
        assertEq("aa[0] pkg", MediaKeys.AA_PACKAGE, ctx.sent.get(0).getPackage());
        assertEq("aa[1] pkg", MediaKeys.SPLITSCREEN_PACKAGE, ctx.sent.get(1).getPackage());

        ctx.sent.clear();
        MediaKeys.sendProjectionOsdCancel(ctx, "carplay");
        assertEq("carplay cancel count", 2, ctx.sent.size());
        assertEq("carplay[0] pkg", MediaKeys.CARPLAY_PACKAGE, ctx.sent.get(0).getPackage());
        assertEq("carplay[1] pkg", MediaKeys.SPLITSCREEN_PACKAGE, ctx.sent.get(1).getPackage());

        ctx.sent.clear();
        MediaKeys.sendProjectionOsdCancel(ctx, "");
        assertEq("both cancel count", 3, ctx.sent.size());
        assertEq("both[0] pkg", MediaKeys.AA_PACKAGE, ctx.sent.get(0).getPackage());
        assertEq("both[1] pkg", MediaKeys.CARPLAY_PACKAGE, ctx.sent.get(1).getPackage());
        assertEq("both[2] pkg", MediaKeys.SPLITSCREEN_PACKAGE, ctx.sent.get(2).getPackage());
        for (Intent i : ctx.sent) {
            assertTrue("never global broadcast", i.getPackage() != null && !i.getPackage().isEmpty());
        }

        System.out.println("PROJECTION_POPUP_UNIT_OK");
    }
}
"""


def main():
    jdk = find_jdk()
    exe = ".exe" if os.name == "nt" else ""
    javac = jdk / "bin" / ("javac" + exe)
    java = jdk / "bin" / ("java" + exe)
    sdk_jar = find_android_jar()

    # Verify PopupGuardService wires projection sources into track-change cancel
    pg = (ROOT / "src/io/github/k8home/PopupGuardService.java").read_text(encoding="utf-8")
    assert "boolean projSrc = StockMedia.isProjection(next.source);" in pg, "projSrc missing in PopupGuardService"
    assert "|| projSrc;" in pg, "projSrc not included in mediaSrc"

    with tempfile.TemporaryDirectory(prefix="k8-proj-test-") as tmp:
        stage = Path(tmp)
        shim_src = stage / "shims"
        shim_cls = stage / "shim_cls"
        app_stubs = stage / "app_stubs"
        app_cls = stage / "app_cls"
        test_cls = stage / "test_cls"
        for d in (shim_src, shim_cls, app_stubs, app_cls, test_cls):
            d.mkdir(parents=True)

        # Compile minimal JVM shims for Android Intent/Context/SystemClock/Log
        shim_files = []
        for rel, body in ANDROID_SHIMS.items():
            p = shim_src / rel
            p.parent.mkdir(parents=True, exist_ok=True)
            p.write_text(body, encoding="utf-8")
            shim_files.append(str(p))
        subprocess.run([str(javac), "-encoding", "UTF-8", "-source", "8", "-target", "8",
                        "-d", str(shim_cls), *shim_files], check=True)

        # Compile app classes against android-19 jar
        subprocess.run([str(javac), "-encoding", "UTF-8", "-source", "8", "-target", "8", "-Xlint:-options",
                        "-bootclasspath", str(sdk_jar), "-d", str(app_stubs),
                        *[str(p) for p in sorted((ROOT / "stubs").rglob("*.java"))]], check=True)
        subprocess.run([str(javac), "-encoding", "UTF-8", "-source", "8", "-target", "8", "-Xlint:-options",
                        "-bootclasspath", str(sdk_jar), "-classpath", str(app_stubs), "-d", str(app_cls),
                        *[str(p) for p in sorted((ROOT / "src").rglob("*.java"))], str(fake_r.write(ROOT, stage / "gen"))], check=True)

        # Compile and run unit test with shims first on classpath, then app classes, then android.jar
        test_file = stage / "io/github/k8home/ProjectionPopupUnitTest.java"
        test_file.parent.mkdir(parents=True, exist_ok=True)
        test_file.write_text(TEST_JAVA, encoding="utf-8")
        sep = ";" if os.name == "nt" else ":"
        cp_compile = sep.join([str(shim_cls), str(app_cls), str(sdk_jar)])
        subprocess.run([str(javac), "-encoding", "UTF-8", "-source", "8", "-target", "8",
                        "-cp", cp_compile, "-d", str(test_cls), str(test_file)], check=True)
        cp_run = sep.join([str(test_cls), str(shim_cls), str(app_cls), str(sdk_jar)])
        res = subprocess.run([str(java), "-cp", cp_run, "io.github.k8home.ProjectionPopupUnitTest"],
                             capture_output=True, text=True)
        print(res.stdout, end="")
        if res.returncode != 0:
            print(res.stderr, file=sys.stderr)
            raise SystemExit(res.returncode)
        assert "PROJECTION_POPUP_UNIT_OK" in res.stdout


if __name__ == "__main__":
    main()
