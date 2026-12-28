#!/usr/bin/env python3
"""카플레이 통화가 끝난 뒤 '통화 중' 배너가 남는지 보는 에뮬레이터 시험(1.0.198~).

순정 HKMC_DiPO 가 보내는 방송 순서를 그대로 흉내 내고, 가짜 내비 지도 위 통화 배너 창이 실제로 떠 있는지/내려갔는지
dumpsys window 로 센다. 순정은 끊는 순간 블루투스 통화가 덜 정리돼 있으면 종료 방송(phone_call_state=3)을 보내지 않고
("Not Send Call widget") com.daudio.app.dipo.callstatus status=0 만 보낸다.

사용: python tools/emu_carplay_call.py --serial emulator-5584 [--apk <apk>] [--shot <폴더>] [--only 이름,이름]
"""
import argparse, os, re, subprocess, sys, time

ap = argparse.ArgumentParser()
ap.add_argument("--serial", required=True)
ap.add_argument("--apk")
ap.add_argument("--shot")
ap.add_argument("--only")
A = ap.parse_args()
SDK = os.environ.get("ANDROID_SDK_ROOT") or os.path.expanduser("~/.local/share/android-sdk")
ADB = os.path.join(SDK, "platform-tools", "adb.exe" if os.name == "nt" else "adb")


def adb(*a, timeout=60):
    r = subprocess.run([ADB, "-s", A.serial, *a], capture_output=True, timeout=timeout)
    return (r.stdout + r.stderr).decode("utf-8", "replace").replace("\r", "")


def sh(c, timeout=60):
    return adb("shell", c, timeout=timeout)


CP = "am broadcast -a com.hkmc.carplay.call.widgetupdate --ei phone_call_direction 2 --es phone_call_name Kim --ei phone_call_state "
ST = "am broadcast -a com.daudio.app.dipo.callstatus --ei status "
BT = "am broadcast -a com.broadcom.bt.hfdevice.profile.action.MOBIS_BT_CALL_STATUS --ei STATUS "


def cp(n): return CP + str(n)
def st(n): return ST + str(n)
def bt(n): return BT + str(n)


TICK = [cp(2), "sleep 0.7"]
# 이름, 설명, 통화 중까지, 끊을 때, 끝난 뒤 기대(True = 배너 남아야 함), 기다릴 초
CASES = [
    ("normal", "정상 종료(3)", [st(1), cp(1), st(2), cp(2)], [st(0), cp(3)], False, 1.5),
    ("suppressed", "순정이 종료(3)를 안 보냄", [st(1), cp(1), st(2), cp(2)], [st(0)], False, 1.5),
    ("bt-mixed", "블루투스 종료가 먼저 오고 3은 안 옴", [bt(1), cp(1), bt(2), st(2), cp(2)], [bt(0), st(0)], False, 1.5),
    ("bt-last", "블루투스가 마지막으로 켠 뒤 카플레이 3만 옴", [cp(1), cp(2), bt(2)], [cp(3), st(0), bt(0)], False, 1.5),
    ("late-tick", "종료 뒤 늦은 1초 신호가 한 번 더", [st(2), cp(2)], [st(0), cp(2)], False, 1.5),
    ("silent", "아무 종료 신호 없이 1초 신호만 끊김", [st(2)] + TICK * 6, [], False, 13),
    ("bt-kept", "블루투스 통화 중 카플레이 대기 신호", [bt(2)], [cp(8), cp(-1), cp(0), st(0)], True, 1.5),
    ("redial", "끊고 바로 다시 걸기", [st(2), cp(2), st(0), cp(3)], [st(1), cp(1), st(2), cp(2)], True, 1.0),
]


def banner():
    w = sh("dumpsys window windows")
    return len(re.findall(r"Window #\d+ Window\{[^}]*K8HomeCallBanner", w, re.I))


def shot(name):
    if A.shot:
        os.makedirs(A.shot, exist_ok=True)
        sh("screencap -p /data/local/tmp/cp.png")
        adb("pull", "/data/local/tmp/cp.png", os.path.join(A.shot, name + ".png"))


adb("root")
adb("wait-for-device")
if A.apk:
    adb("push", A.apk, "/data/local/tmp/k8home.apk", timeout=120)
    print("설치:", sh("pm install -r -d /data/local/tmp/k8home.apk", timeout=120).strip().split("\n")[-1])
print("앱:", (re.findall(r"versionName=(\S+)", sh("dumpsys package io.github.k8home")) or ["?"])[0])
sh("am force-stop io.github.k8home; am start -n io.github.k8home/.HomeActivity; sleep 6; "
   "am startservice -n io.github.k8home/.NavBarService -a io.github.k8home.action.OPENED_MAP; "
   "am start -n io.github.k8home/.EmuNaviActivity; sleep 5")
bad = 0
only = set(A.only.split(",")) if A.only else None
for name, title, start, end, keep, wait in CASES:
    if only and name not in only:
        continue
    sh("logcat -c; " + "; ".join(start) + "; sleep 0.8")
    if name == "redial":
        mid = 1
    else:
        mid = banner()
    shot(name + "-1-call")
    sh("; ".join(end) + "; sleep %s" % wait if end else "sleep %s" % wait)
    left = banner()
    shot(name + "-2-end")
    ok = mid == 1 and left == (1 if keep else 0)
    bad += not ok
    print("%-10s %-34s 통화 중 배너 %d → 끝난 뒤 %d (기대 %d) %s" % (name, title, mid, left, 1 if keep else 0, "OK" if ok else "<<< 문제"))
    # 다음 시험을 위해 어떤 상태든 확실히 비운다
    sh("; ".join([cp(3), bt(0), cp(3), "am broadcast -a com.daudio.app.dipo.close", bt(0), "sleep 2"]))
    if banner():
        sh("am force-stop io.github.k8home; am start -n io.github.k8home/.HomeActivity; sleep 5; "
           "am startservice -n io.github.k8home/.NavBarService -a io.github.k8home.action.OPENED_MAP; "
           "am start -n io.github.k8home/.EmuNaviActivity; sleep 4")
crash = [l for l in adb("logcat", "-d", "-v", "brief").split("\n") if "FATAL EXCEPTION" in l]
print("앱 오류 %d건 / 문제 %d건" % (len(crash), bad))
sys.exit(1 if bad or crash else 0)
