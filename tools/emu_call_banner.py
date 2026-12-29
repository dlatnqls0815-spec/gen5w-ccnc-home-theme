#!/usr/bin/env python3
"""통화 배너가 홈 화면 덮개(좌우 넘김·상세 화면 전환)에 가려 깜빡이지 않는지 보는 에뮬레이터 시험(1.0.215~).

통화 배너를 띄운 채 네 방향으로 밀고, 전화 카드를 눌러 상세 화면으로 들어가며 연속 촬영한다.
배너 자리가 처음 모습과 25% 넘게 다르면 '사라짐', 아래 띠 배경색이 달라지면 '색 바뀜'으로 센다.

사용: python tools/emu_call_banner.py --serial emulator-5584 [--out private/emu/banner]
"""
import argparse
import os
import re
import subprocess
import tempfile

from PIL import Image, ImageChops

ap = argparse.ArgumentParser()
ap.add_argument("--serial", required=True)
ap.add_argument("--out", default="private/emu/banner")
A = ap.parse_args()
if not re.fullmatch(r"emulator-\d+", A.serial):
    raise SystemExit("에뮬레이터에서만 돌린다")
SDK = os.environ.get("ANDROID_SDK_ROOT") or os.path.expanduser("~/.local/share/android-sdk")
ADB = os.path.join(SDK, "platform-tools", "adb.exe" if os.name == "nt" else "adb")
os.makedirs(A.out, exist_ok=True)
TMP = os.path.join(tempfile.gettempdir(), "k8banner-%s.raw" % A.serial)
HOME = "am start -n io.github.k8home/com.android.launcher3.view.Launcher >/dev/null 2>&1"
CALL = "am broadcast -a com.hkmc.phone.widgetupdate --ei phone_call_direction 1 --es phone_call_name Kim --ei phone_call_state "
BANNER, STRIP, MOVE = (780, 100, 1150, 165), (10, 690, 600, 716), (60, 480, 1860, 560)


def sh(c):
    return subprocess.run([ADB, "-s", A.serial, "shell", c], capture_output=True).stdout.decode("utf8", "replace")


def pull(name):
    subprocess.run([ADB, "-s", A.serial, "pull", "/data/local/tmp/" + name, TMP], capture_output=True)
    with open(TMP, "rb") as f:
        b = f.read()
    w, h = int.from_bytes(b[:4], "little"), int.from_bytes(b[4:8], "little")
    return Image.frombytes("RGBA", (w, h), b[12:12 + w * h * 4]).convert("RGB")


def changed(a, b, box, level=40):
    hist = ImageChops.difference(a.crop(box), b.crop(box)).convert("L").histogram()
    return sum(hist[level:]) / float((box[2] - box[0]) * (box[3] - box[1]))


def mean(im):
    q = im.crop(STRIP).tobytes()
    return tuple(round(sum(q[z::3]) / (len(q) / 3.0)) for z in range(3))


def burst(action, n):
    sh(f"(sleep 0.1; {action}) & i=0; while [ $i -lt {n} ]; do screencap /data/local/tmp/kb_$i; i=$((i+1)); done; wait; sleep 1.3")
    return [pull("kb_%d" % i) for i in range(n)]


bad = 0
sh(HOME + "; sleep 2; " + CALL + "1; sleep 2.5; rm -f /data/local/tmp/kb_*; screencap /data/local/tmp/kb_ref")
ref = pull("kb_ref")
for name, action, n, times in (("홈→앱", "input swipe 1360 330 560 330 900", 12, 1), ("앱→홈", "input swipe 560 330 1360 330 900", 12, 1),
                               ("홈→대기", "input swipe 560 330 1360 330 900", 12, 1), ("대기→홈", "input swipe 1360 330 560 330 900", 12, 1),
                               ("전화 상세", "input tap 1150 560", 10, 4)):
    gone = mid = tint = 0
    for t in range(times):
        ims = burst(action, n)
        for i, im in enumerate(ims):
            lost = changed(im, ref, BANNER) > .25
            moving = min(changed(im, ims[0], MOVE, 30), changed(im, ims[-1], MOVE, 30)) > .01
            gone += lost
            mid += moving
            if name == "전화 상세":
                tint += mean(im) != mean(ref)
            if lost:
                im.save(os.path.join(A.out, f"{name}-{t}-{i}-사라짐.png"))
        if name == "전화 상세":
            sh(HOME + "; sleep 1.5")
    bad += gone + tint
    print(f"{name}: 배너 사라짐 {gone}/{n * times}, 미는 도중 {mid}, 색 바뀜 {tint}", flush=True)
sh(CALL + "0; rm -f /data/local/tmp/kb_*")
print("BANNER_OK" if not bad else f"BANNER_FAIL {bad}")
raise SystemExit(1 if bad else 0)
