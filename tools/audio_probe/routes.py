"""Collect only audio format and output state lines, never raw device dumps."""
import argparse
from pathlib import Path
import re
import subprocess

parser = argparse.ArgumentParser()
parser.add_argument("source", choices=["usb", "bluetooth", "pcm441", "pcm480"])
parser.add_argument("--serial", required=True)
parser.add_argument("--port", default="5037", type=int)
args = parser.parse_args()
out = Path(__file__).resolve().parents[2] / "captures/audio-probe"
out.mkdir(parents=True, exist_ok=True)
lines = []
for service in ("media.audio_flinger", "audio"):
    dump = subprocess.check_output(["adb", "-P", str(args.port), "-s", args.serial, "shell",
                                    "dumpsys", service], encoding="utf8", errors="replace", timeout=15)
    lines.append("[" + service + "]")
    matched = 0
    for line in dump.splitlines():
        if re.match(r"^\s*(?:Output thread|Output device|Sample rate|HAL format|Format:|"
                    r"Channel mask|Frame count|Standby:|Mixer thread|STREAM_MUSIC\b)", line, re.I):
            lines.append(line.strip())
            matched += 1
    if not matched:
        lines.append("No recognized format lines")
if len(lines) == 4 and lines.count("No recognized format lines") == 2:
    raise SystemExit("No audio diagnostics available")
dest = out / (args.source + ".txt")
dest.write_text("\n".join(lines) + "\n", encoding="utf8")
print(dest)
