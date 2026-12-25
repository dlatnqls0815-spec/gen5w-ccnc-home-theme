"""실차 안정화 3종(BT 재바인딩, AA 표지 버스트 합침, 정차 중 목적지 길찾기 백오프) 단위 검증."""
from pathlib import Path
import os
import re
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[1]
JDK = Path(os.environ.get("JAVA_HOME", r"C:\Program Files\Eclipse Adoptium\jdk-17.0.21.10002-hotspot"))

POPUP = (ROOT / "src/io/github/k8home/PopupGuardService.java").read_text(encoding="utf-8")
COVER = (ROOT / "src/io/github/k8home/MediaCoverController.java").read_text(encoding="utf-8")
MAP2D = (ROOT / "src/io/github/k8home/Map2dView.java").read_text(encoding="utf-8")

bt_fn = re.search(r"    private static final int MAX_OEM_HEADSET_RETRIES = \d+;", POPUP).group(0) + "\n" + \
        re.search(r"    static long nextHeadsetRebindDelayMs\(.*?\n    \}\n", POPUP, re.S).group(0)
cov_fn = "    private static final int PRIO_NONE = 0, PRIO_LOCAL = 1, PRIO_URI = 2, PRIO_BROADCAST = 3;\n" + \
         re.search(r"    private static final long RAW_COALESCE_MS = \d+L;", COVER).group(0) + "\n" + \
         re.search(r"    static long rawDecodeDelayMs\(.*?\n    \}\n", COVER, re.S).group(0)
map_fn = re.search(r"    static long destRouteCooldownMs\(.*?\n    \}\n", MAP2D, re.S).group(0)

PROBE = f"""
class ResilienceProbe {{
{bt_fn}
{cov_fn}
{map_fn}
    static void check(boolean ok, String what) {{ if (!ok) throw new AssertionError(what); }}
    public static void main(String[] args) {{
        // 1. BT OEM headset rebind backoff & caps
        check(nextHeadsetRebindDelayMs(true, 0, false) == -1L, "already connected -> no rebind");
        check(nextHeadsetRebindDelayMs(false, 0, true) == 1500L, "STATE_ON/CONNECTED -> 1.5s rebind");
        check(nextHeadsetRebindDelayMs(false, 0, false) == 2000L, "disconnect retry 0 -> 2s");
        check(nextHeadsetRebindDelayMs(false, 1, false) == 5000L, "disconnect retry 1 -> 5s");
        check(nextHeadsetRebindDelayMs(false, 2, false) == 5000L, "disconnect retry 2 -> 5s");
        check(nextHeadsetRebindDelayMs(false, 3, false) == -1L, "disconnect retry >= 3 -> stop loop");

        // 2. AA/CarPlay duplicate cover burst coalescing
        check(rawDecodeDelayMs(PRIO_NONE) == 0L, "first cover immediate");
        check(rawDecodeDelayMs(PRIO_LOCAL) == 0L, "upgrade from local immediate");
        check(rawDecodeDelayMs(PRIO_URI) == 0L, "upgrade from uri immediate");
        check(rawDecodeDelayMs(PRIO_BROADCAST) == 250L, "same-track broadcast burst coalesced 250ms");

        // 3. Stationary 2D dest-route recompute backoff
        check(destRouteCooldownMs(0, 0, false) == 1200L, "first moving retry 1.2s");
        check(destRouteCooldownMs(1, 0, false) == 2500L, "second moving retry 2.5s");
        check(destRouteCooldownMs(2, 0, false) == 5000L, "moving mismatch 5s");
        check(destRouteCooldownMs(2, 2, false) == 12000L, "moving same-gap 12s");
        check(destRouteCooldownMs(2, 2, true) == 15000L, "stationary same-gap 15s");
        check(destRouteCooldownMs(0, 0, true) == 1200L, "stationary fresh input wakes immediately");
        System.out.println("RESILIENCE_PACK_UNIT_OK");
    }}
}}
"""

with tempfile.TemporaryDirectory() as tmp:
    tmp = Path(tmp)
    (tmp / "ResilienceProbe.java").write_text(PROBE, encoding="utf-8")
    subprocess.run([str(JDK / "bin/javac"), "-encoding", "UTF-8", "-d", str(tmp), str(tmp / "ResilienceProbe.java")], check=True)
    subprocess.run([str(JDK / "bin/java"), "-cp", str(tmp), "ResilienceProbe"], check=True)
