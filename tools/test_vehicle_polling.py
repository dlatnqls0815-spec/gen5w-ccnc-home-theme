"""StockBody 브레이크 휴면/지문 최적화 + StockVehicle 이벤트 중복 억제 단위 검증."""
from pathlib import Path
import os
import re
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[1]
JDK = Path(os.environ.get("JAVA_HOME", r"C:\Program Files\Eclipse Adoptium\jdk-17.0.21.10002-hotspot"))

BODY = (ROOT / "src/io/github/k8home/StockBody.java").read_text(encoding="utf-8")
VEH = (ROOT / "src/io/github/k8home/StockVehicle.java").read_text(encoding="utf-8")

brake_fn = re.search(r"    static long brakeSleepMs\(.*?\n    \}\n", BODY, re.S).group(0)
event_fn = re.search(r"    static boolean putEventChanged\(.*?\n    \}\n", VEH, re.S).group(0)

assert "fingerprintLocked()" in BODY, "StockBody must check fingerprintLocked before JSON allocation"
assert "main.removeCallbacks(changed);" in BODY, "StockBody.stop must clear main callback"
assert "main.removeCallbacks(changed);" in VEH, "StockVehicle.stop must clear main callback"
assert "EVENT_POLL_DEBOUNCE_MS" in VEH, "StockVehicle must debounce event polls"

PROBE = f"""
import java.util.*;
class VehiclePollProbe {{
{brake_fn}
{event_fn}
    static void check(boolean ok, String what) {{ if (!ok) throw new AssertionError(what); }}
    public static void main(String[] args) {{
        check(brakeSleepMs(true) == 30L, "live hscan -> 30ms");
        check(brakeSleepMs(false) == 500L, "missing hscan -> 500ms sleep");

        Map<String, Object> m = new HashMap<String, Object>();
        check(putEventChanged(m, "phoneSignal", 3L), "initial insert");
        check(!putEventChanged(m, "phoneSignal", 3L), "identical value ignored");
        check(putEventChanged(m, "phoneSignal", 4L), "changed value accepted");
        check(putEventChanged(m, "phoneSignal", null), "removal detected");
        check(!putEventChanged(m, "phoneSignal", null), "repeated removal ignored");
        check(putEventChanged(m, "illuminate", Boolean.TRUE), "boolean true");
        check(!putEventChanged(m, "illuminate", Boolean.TRUE), "repeated boolean true ignored");
        check(putEventChanged(m, "illuminate", Boolean.FALSE), "boolean flip detected");
        System.out.println("VEHICLE_POLLING_UNIT_OK");
    }}
}}
"""

with tempfile.TemporaryDirectory() as tmp:
    tmp = Path(tmp)
    (tmp / "VehiclePollProbe.java").write_text(PROBE, encoding="utf-8")
    subprocess.run([str(JDK / "bin/javac"), "-encoding", "UTF-8", "-d", str(tmp), str(tmp / "VehiclePollProbe.java")], check=True)
    subprocess.run([str(JDK / "bin/java"), "-cp", str(tmp), "VehiclePollProbe"], check=True)
