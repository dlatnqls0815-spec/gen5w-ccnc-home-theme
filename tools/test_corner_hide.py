"""CornerService 프로젝션(안드로이드 오토·카플레이)·카메라·순정 앱메뉴 숨김 판정을 검증한다."""
from pathlib import Path
import os
import re
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[1]
CORNER = (ROOT / "src/io/github/k8home/CornerService.java").read_text(encoding="utf-8")
JDK = Path(os.environ.get("JAVA_HOME", r"C:\Program Files\Eclipse Adoptium\jdk-17.0.21.10002-hotspot"))

hidden_decl = re.search(r"    private static final String\[\] HIDDEN_PARTS = \{.*?\n    \};\n", CORNER, re.S).group(0)
hidden_fn = re.search(r"    static boolean isHiddenComponent\(String flattenedComponent\).*?\n    \}\n", CORNER, re.S).group(0)

PROBE = f"""
class CornerHideProbe {{
{hidden_decl}
{hidden_fn}
    static void check(boolean ok, String what) {{ if (!ok) throw new AssertionError(what); }}
    public static void main(String[] args) {{
        check(isHiddenComponent("com.google.android.projection.sink/.ProjectionActivity"), "AA sink");
        check(isHiddenComponent("com.google.android.projection.gearhead/.MainActivity"), "AA gearhead");
        check(isHiddenComponent("com.daudio.app.dipo/.MainActivity"), "CarPlay DiPO");
        check(isHiddenComponent("com.mobis.carlife/.MainActivity"), "CarLife");
        check(isHiddenComponent("com.hkmc.phoneprojection/.MainActivity"), "PhoneProjection");
        check(isHiddenComponent("com.mobis.camera.rvm/.RvmActivity"), "RVM camera");
        check(isHiddenComponent("com.android.launcher3/.AppsMenu"), "Stock AppsMenu");
        check(isHiddenComponent("") && isHiddenComponent(null), "empty/null");
        check(!isHiddenComponent("com.hkmc.av.app.radioge/.RadioActivity"), "Stock Radio allowed");
        check(!isHiddenComponent("com.android.vehiclesettings/.MainActivity"), "Stock Settings allowed");
        check(!isHiddenComponent("com.hkmc.bluetooth/.BtAudioActivity"), "Stock BT allowed");
        System.out.println("corner hide ok");
    }}
}}
"""

with tempfile.TemporaryDirectory() as tmp:
    tmp = Path(tmp)
    (tmp / "CornerHideProbe.java").write_text(PROBE, encoding="utf-8")
    subprocess.run([str(JDK / "bin/javac"), "-encoding", "UTF-8", "-d", str(tmp), str(tmp / "CornerHideProbe.java")], check=True)
    subprocess.run([str(JDK / "bin/java"), "-cp", str(tmp), "CornerHideProbe"], check=True)
