#!/usr/bin/env python3
"""차 없이 도우미의 순정 내비(ExSL) 로그 읽기 권한을 Android 4.4 에뮬레이터에서 시험한다.

2026-12-04 경로 선택 하단바 3버튼이 "또" 안 나온 원인: Android 4.4 커널 로거는 log 그룹도 CAP_SYSLOG 도 없는
프로세스에게 자기 uid 가 쓴 줄만 보여 준다. NEMESIS 가 부팅 때 uid=system 으로 띄운 도우미(uid/gid 1000, 보조 그룹
없음)는 순정 내비(u0_a19)의 ExSL 을 한 줄도 못 받았고, adb 로 설치한 직후에만(adb 셸의 log 그룹을 물려받아) 됐다.

두 방식으로 도우미 워처를 띄우고, 다른 uid(10019 = 실차 순정 내비 u0_a19)로 실차 ExSL 줄
(검색 → 경로 개요 + 경로 선택 대기 → 지도)을 찍어 navistate 답을 본다.
  예전(old-system): root → uid·gid 1000 만(= NEMESIS uid=system 부팅)   기대: route-sel 안 나옴, ExSL 0줄
  지금(keys.sh)   : root → HelperLaunch → uid 1000·gid log, 다시 실행    기대: sub → route-sel → map

사용: python tools/helper_exsl_emu.py [--serial emulator-5580]
에뮬레이터는 tools/emu_open.ps1 또는 emu_screens.cjs 로 켠다(AVD k8-ccnc, eng 빌드라 adb 가 root).
"""
import argparse
import os
from pathlib import Path
import re
import subprocess
import sys
import tempfile
import threading
import time

ROOT = Path(__file__).resolve().parents[1]
HELPER_SRC = ROOT / "helper" / "src"
TEST_SRC = ROOT / "tools" / "helper_test"
KEYS_SH = ROOT / "nemesis" / "svc" / "keys.sh"
DEFAULT_SDK = Path.home() / ".local/share/android-sdk"
DEFAULT_JDK = Path(os.environ.get("JAVA_HOME", r"C:\Program Files\Eclipse Adoptium\jdk-17.0.21.10002-hotspot"))
PKG = "/data/nemesis/apps/k8home-exsltest"
DATA = "/data/nemesis/logs/k8home.keys"
PROBE = "io.github.k8home.helper.ExslAccessProbe"
NAVI_UID = 10019

# 실차 ExSL 줄(2026-12-03 16:51:48~57, test116 실패 구간에서 그대로).
FILLER = "[1765][virtual void CSystemControl::o: 4507] [CSystemControl] isValidGeoCoord true. send mapmatching data."
SEARCH = ("[1765][mBool SessionInteraction::upda: 1209] top scene updated: screen(1), updateScene(Search_Places), "
          "prevScene(Map_Normal), curScene(Search_Places), getForegroundStatus(0)")
# 1.0.81: 지도에서 빈 곳 찍기(pick 1111) · 지도에서 POI 찍기(poi 1111) · 검색 결과(poi-scene 1111) 구분 검증
PICK_EMPTY = ("[1765][mBool CMapControl::setScrollMo: 14088] [MC] setScrollMode session(Front), activity(Mainview), "
              "_bScrollMode(1), _bBySceneChange(0), _bSkipFollowingCar(1)")
PICK_POI = ("[1765][mBool CMapControl::pickPOISymb: 30937] [MC] pickPOISymbol session(Front) activity(Mainview) m_ForceInfoboxUpdate(0)")
PICK_POI_SYNC = ("[1765][mBool CMapControl::syncMultiPO: 5941] [MC] syncMultiPOIList session(Front), activity(Mainview), isGroupDriving(0), pickingType(1)")
PICK_OFF = ("[1765][mBool CMapControl::setScrollMo: 14088] [MC] setScrollMode session(Front), activity(Mainview), "
            "_bScrollMode(0), _bBySceneChange(0), _bSkipFollowingCar(0)")
# 1.0.81: Search_Places_Result 는 검색 결과 목록(screen=2)과 장소 지도(screen=1) 구분을 위해 "poi-scene 1111" 응답
RESULT = ("[1765][mBool SessionInteraction::upda: 1209] top scene updated: screen(1), updateScene(Search_Places_Result), "
          "prevScene(Search_Places), curScene(Search_Places_Result), getForegroundStatus(0)")
PREVIEW = ("[1765][mBool SessionInteraction::upda: 1209] top scene updated: screen(1), updateScene(Map_Preview), "
           "prevScene(Search_Places_Result), curScene(Map_Preview), getForegroundStatus(1)")
OVERVIEW = ("[1765][mBool SessionInteraction::upda: 1209] top scene updated: screen(1), updateScene(Map_Overview), "
            "prevScene(Map_Preview), curScene(Map_Overview), getForegroundStatus(1)")
WAITING = ("[1765][mBool CMapControl::updateRoute: 37202] [MC] updateRouteSymbol session(Front), activity(Overview), "
           "_bRouteEdit(0), _isGuidance(0), _isWaitingSelectRoute(1), _isGuidanceCompleteState(0), ")
NORMAL = ("[1765][mBool SessionInteraction::upda: 1209] top scene updated: screen(1), updateScene(Map_Normal), "
          "prevScene(Map_Overview), curScene(Map_Normal), getForegroundStatus(0)")
# (보낼 때 초, 줄들) — 내비가 앞이면 ExSL 은 1초마다 찍힌다.
SCHEDULE = [(0.0, [FILLER]), (1.0, [FILLER, SEARCH]), (2.0, [FILLER, RESULT]), (3.0, [FILLER, PREVIEW]), (4.0, [OVERVIEW, WAITING])] \
    + [(float(t), [FILLER]) for t in range(5, 9)] + [(9.0, [NORMAL])] \
    + [(10.0, [FILLER, PICK_EMPTY]), (11.0, [FILLER, PICK_POI, PICK_POI_SYNC]), (12.0, [FILLER, PICK_OFF])] \
    + [(float(t), [FILLER]) for t in range(13, 15)]


class Adb:
    def __init__(self, adb, serial):
        self.base = [str(adb), "-s", serial]

    def sh(self, cmd, check=True, timeout=60):
        r = subprocess.run(self.base + ["shell", cmd], capture_output=True, text=True, encoding="utf-8",
                           errors="replace", timeout=timeout)
        if check and r.returncode != 0:
            raise SystemExit(f"adb shell failed ({r.returncode}): {cmd}\n{r.stdout}{r.stderr}")
        return r.stdout.replace("\r", "")

    def push(self, local, remote):
        subprocess.run(self.base + ["push", str(local), remote], check=True, capture_output=True)

    def popen(self, cmd):
        return subprocess.Popen(self.base + ["shell", cmd], stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                                text=True, encoding="utf-8", errors="replace")


def compile_dex(jdk, sdk, out_dir):
    suffix = ".exe" if os.name == "nt" else ""
    android_jar = sdk / "platforms" / "android-19" / "android.jar"
    d8 = sdk / "build-tools" / "35.0.1" / "lib" / "d8.jar"
    classes = out_dir / "classes"
    dex_dir = out_dir / "dex"
    classes.mkdir()
    dex_dir.mkdir()
    sources = sorted(str(p) for p in list(HELPER_SRC.rglob("*.java")) + list(TEST_SRC.glob("*.java")))
    subprocess.run([str(jdk / "bin" / ("javac" + suffix)), "-encoding", "UTF-8", "-source", "8", "-target", "8",
                    "-Xlint:-options", "-bootclasspath", str(android_jar), "-d", str(classes)] + sources, check=True)
    class_files = sorted(str(p) for p in classes.rglob("*.class"))
    subprocess.run([str(jdk / "bin" / ("java" + suffix)), "-cp", str(d8), "com.android.tools.r8.D8", "--min-api", "19",
                    "--lib", str(android_jar), "--output", str(dex_dir)] + class_files, check=True)
    return dex_dir / "classes.dex"


def prepare_schedule(adb, tmp):
    # 느린 PC에서 adb를 매초 새로 띄우면 15초 시험이 끝난 뒤에야 지도 복귀 줄이 도착한다.
    # 같은 시각·같은 uid로 에뮬레이터 안에서 한 번에 재생한다.
    import shlex
    script = []
    prev = 0
    for at, lines in SCHEDULE:
        if at > prev:
            script.append(f"sleep {int(at - prev)}")
        script.extend("log -p i -t ExSL " + shlex.quote(line) for line in lines)
        prev = at
    path = tmp / "schedule.sh"
    path.write_bytes(("\n".join(script) + "\n").encode("utf-8"))
    adb.push(path, f"{PKG}/schedule.sh")
    adb.sh(f"chmod 644 {PKG}/schedule.sh")


def emit_schedule(adb, start_event, done):
    try:
        if start_event.wait(60):
            adb.sh(f"su {NAVI_UID} sh {PKG}/schedule.sh")
    finally:
        done.set()


def run_scenario(adb, name, cmd):
    print(f"\n=== {name}\n    {cmd}")
    adb.sh("logcat -c", check=False)   # 앞 시험 줄이 버퍼에서 다시 읽히지 않게(에뮬레이터만)
    proc = adb.popen(cmd)
    ready, done = threading.Event(), threading.Event()
    sender = threading.Thread(target=emit_schedule, args=(adb, ready, done), daemon=True)
    sender.start()
    out = []
    for raw in proc.stdout:
        line = raw.rstrip()
        if not line or "WARNING: linker" in line:
            continue
        out.append(line)
        print("    " + line)
        if line.endswith(" ready"):
            ready.set()
        if " result lines=" in line:
            # keys.sh 의 root 복사 루프(test149, 진단 로그 USB)가 adb 터미널(/dev/tty)을 물고 있어 세션이 안 끝난다.
            # 차(NEMESIS)에는 제어 터미널이 없어 해당 없음. 시험에서는 결과 줄 뒤에 끈다.
            adb.sh(f"kill $(cat {DATA}/boot/usb-copier.pid) 2>/dev/null", check=False)
    proc.wait(timeout=90)
    done.wait(30)
    return out


def states(out):
    return [m.group(1) for m in (re.search(r" state (.+)$", l) for l in out) if m]


def check_package(adb, usb_zip, test_dex, tmp):
    """빌드한 USB 묶음 그대로 NEMESIS 자리(/data/nemesis/apps/k8home.install)에 놓고 root 로 keys.sh 를 띄워,
    진짜 KeyHelper 가 uid 1000·gid log 로 돌고(스레드 모두), 소켓을 열고, 테마 앱 uid 만 받는지 본다."""
    import io
    import zipfile
    problems = []
    with zipfile.ZipFile(usb_zip) as z:
        inner_name = next(n for n in z.namelist() if n.startswith("packages/") and n.endswith(".zip"))
        inner = zipfile.ZipFile(io.BytesIO(z.read(inner_name)))
    pkg = tmp / "pkg"
    for name in ("svc/keys.sh", "bin/k8home-keys.dex", "scripts/postinstall.sh", "app/k8-home.apk"):
        (pkg / name).parent.mkdir(parents=True, exist_ok=True)
        (pkg / name).write_bytes(inner.read(name))
    if "path=svc/keys.sh\nuid=root\n" not in inner.read("NEMESIS.data").decode("utf-8"):
        problems.append("묶음 NEMESIS.data 의 keys 서비스가 uid=root 가 아님")
    subprocess.run(adb.base + ["install", "-r", str(pkg / "app" / "k8-home.apk")], check=True, capture_output=True)
    app_uid = next((l.split()[1] for l in adb.sh("cat /data/system/packages.list").splitlines()
                    if l.startswith("io.github.k8home ")), None)
    real = "/data/nemesis/apps/k8home.install"
    adb.sh(f"rm -rf {real} /data/local/tmp/k8client; mkdir -p {real}/svc {real}/bin {real}/scripts "
           f"/data/local/tmp/k8client/a/dalvik-cache /data/local/tmp/k8client/s/dalvik-cache; "
           f"chmod 777 /data/local/tmp/k8client/a/dalvik-cache /data/local/tmp/k8client/s/dalvik-cache "
           f"/data/local/tmp/k8client/a /data/local/tmp/k8client/s")
    for name in ("svc/keys.sh", "bin/k8home-keys.dex", "scripts/postinstall.sh"):
        adb.push(pkg / name, f"{real}/{name}")
    adb.push(test_dex, "/data/local/tmp/k8client/t.dex")
    adb.sh(f"chmod 755 {real}/svc/keys.sh {real}/scripts/postinstall.sh; chmod 644 {real}/bin/k8home-keys.dex "
           f"/data/local/tmp/k8client/t.dex; sh {real}/scripts/postinstall.sh")
    adb.sh("logcat -c", check=False)
    print(f"\n=== 실제 묶음: {usb_zip.name} (NEMESIS uid=root → keys.sh → KeyHelper)")
    proc = adb.popen(f"sh {real}/svc/keys.sh")
    pid = None
    for _ in range(40):
        time.sleep(0.5)
        found = re.findall(r"/proc/(\d+)/cmdline",
                           adb.sh("grep -l 'io.github.k8home.helper.KeyHelpe[r]' /proc/[0-9]*/cmdline 2>/dev/null",
                                  check=False))
        pid = found[0] if len(found) == 1 else pid
        if pid and "@k8home.keys" in adb.sh("cat /proc/net/unix", check=False):
            break
    if not pid:
        problems.append("도우미 프로세스를 못 찾음")
    else:
        time.sleep(1)
        status = adb.sh(f"cat /proc/{pid}/status")
        uid_line = next(l for l in status.splitlines() if l.startswith("Uid:"))
        gid_line = next(l for l in status.splitlines() if l.startswith("Gid:"))
        thread_uids = [l.split()[2] for l in adb.sh(f"cat /proc/{pid}/task/*/status").splitlines() if l.startswith("Uid:")]
        print(f"    pid {pid}  {uid_line.split()}  {gid_line.split()}  threads {len(thread_uids)} root {thread_uids.count('0')}")
        if uid_line.split()[1:] != ["1000"] * 4 or gid_line.split()[1:] != ["1007"] * 4:
            problems.append(f"도우미 권한이 uid 1000·gid 1007 이 아님: {uid_line} / {gid_line}")
        if not thread_uids or any(u != "1000" for u in thread_uids):
            problems.append(f"도우미 스레드에 uid 1000 이 아닌 것이 있음: {thread_uids}")
        if "@k8home.keys" not in adb.sh("cat /proc/net/unix"):
            problems.append("소켓 k8home.keys 가 안 열림")
        ping = 'trap "" PIPE; ANDROID_DATA=/data/local/tmp/k8client/{d} CLASSPATH=/data/local/tmp/k8client/t.dex ' \
               'app_process /system/bin io.github.k8home.helper.SocketPing navistate'
        as_app = adb.sh(f"su {app_uid} sh -c '{ping.format(d='a')}'", check=False)
        as_shell = adb.sh(f"su 2000 sh -c '{ping.format(d='s')}'", check=False)
        reply_app = re.findall(r"reply (.*)", as_app)
        reply_shell = re.findall(r"reply (.*)", as_shell)
        print(f"    테마 앱 uid {app_uid} → {reply_app}   shell uid 2000 → {reply_shell}")
        # 에뮬레이터엔 순정 모드 관리자가 없어 앞 화면을 몰라 "not-navi" 가 정상 답이다.
        if reply_app != ["not-navi"]:
            problems.append(f"테마 앱 uid 요청에 답이 이상함: {as_app.strip()}")
        if reply_shell != ["denied"]:
            problems.append(f"다른 uid 를 막지 않음: {as_shell.strip()}")
        # 1.0.46 차량 상태. 순정 로그 형식만 재현하고 다른 차량 값은 보내지 않는다.
        if b"bodyfuel" in (pkg / "bin/k8home-keys.dex").read_bytes():
            fuel_ping = ping.format(d="a").replace("navistate", "bodyfuel")
            for raw, expected in [(58, 58), (0, 0), (255, -1)]:
                adb.sh(f"su {NAVI_UID} log -p d -t '[NODE]' "
                       f"'Vehicle.Drivetrain.FuelSystem.FuelLevel, isForce: false, int value:{raw}'")
                for attempt in range(8):
                    reply = adb.sh(f"su {app_uid} sh -c '{fuel_ping}'", check=False)
                    if f"reply {expected}" in reply.splitlines():
                        break
                    time.sleep(0.25)
                else:
                    problems.append(f"연료 {raw} 응답 오류: {reply.strip()}")
                print(f"    연료 입력 {raw} → {reply.strip()}")
        logs = adb.sh("logcat -d -v brief -s K8KeyHelper")
        for l in logs.splitlines():
            if "started as root" in l or "re-exec" in l or "creds " in l:
                print("    " + l.strip())
        if "otherAppLogs=yes" not in logs:
            problems.append("도우미 logcat 에 otherAppLogs=yes 없음")
        # test149: 진단 로그 USB 저장. 차처럼 media_rw 만 쓸 수 있는 USB 자리를 붙이고 테마 앱 uid 로 "log" 를 보낸다.
        # 도우미(uid 1000·gid log)는 직접 못 쓰고 keys.sh 의 root 복사 루프가 옮겨야 한다.
        # 일부 API 19 에뮬레이터는 상위 폴더가 0700이라 media_rw 그룹이 usb0에 접근조차 못 한다.
        # 실제 폴더 권한은 건드리지 않고 시험 중에만 빈 임시 마운트로 감싼다.
        adb.sh("rm -rf /data/local/tmp/k8-emu-usb0 && mkdir -p /data/local/tmp/k8-emu-usb0 && "
               "mount -t tmpfs -o uid=1023,gid=1023,mode=0710 tmpfs /mnt/media_rw && "
               "mkdir /mnt/media_rw/usb0 && "
               "mount -o bind /data/local/tmp/k8-emu-usb0 /mnt/media_rw/usb0 && "
               "chown 1023:1023 /mnt/media_rw/usb0 && chmod 0770 /mnt/media_rw/usb0", check=False)
        as_log = adb.sh(f"su {app_uid} sh -c '{ping.format(d='a').replace('navistate', 'log')}'", check=False, timeout=90)
        reply_log = re.findall(r"reply (.*)", as_log)
        saved = adb.sh("ls -l /mnt/media_rw/usb0", check=False)
        print(f"    진단 로그 'log' → {reply_log}   USB: {' '.join(saved.split()[-1:]) or '(없음)'}")
        if (not reply_log or not (reply_log[0] == "ok usb0" or reply_log[0].startswith("ok usb0 K8-ccNC-log-"))
                or "K8-ccNC-log-" not in saved):
            problems.append(f"진단 로그 USB 저장 실패: {as_log.strip()} / {saved.strip()}")
        size = re.search(r"\s(\d+)\s+\d{4}-\d\d-\d\d \d\d:\d\d K8-ccNC-log-", saved)
        if size and int(size.group(1)) < 1000:
            problems.append(f"진단 로그가 너무 작음({size.group(1)} 바이트)")
        # 1.0.156: 주행 기록은 진단 로그와 다른 파일로 USB 에만. 이름·길이가 틀리면 거절, 임시 파일은 안 남는다.
        for cmd, size, want in [("drivelog 50000 K8-ccNC-log-drive-20261224-120000.zip", 50000, "ok usb0 K8-ccNC-log-drive-20261224-120000.zip"),
                                ("drivelog 50000 ../evil.zip", 0, "bad"), ("drivelog 99999999 K8-ccNC-log-drive-20261224-120001.zip", 0, "bad"),
                                ("drivelog 50000 K8-ccNC-log-drive-20261224-120002.zip", 0, "fail")]:
            got = re.findall(r"reply (.*)", adb.sh(f"su {app_uid} sh -c '" + ping.format(d='a').replace('navistate', f'"{cmd}"' + (f' {size}' if size else '')) + "'", check=False, timeout=60))
            print(f"    주행 기록 {cmd.split()[1:]} 내용 {size} → {got}")
            if got != [want]:
                problems.append(f"주행 기록 저장 답이 다름: {cmd} → {got}")
        drive = adb.sh("ls -l /mnt/media_rw/usb0; ls " + DATA.rsplit('/data', 1)[0] + " >/dev/null; ls /data/nemesis/logs/k8home.keys/usb-logs", check=False)
        if " 50000 " not in drive or drive.count("log-drive-") != 1:
            problems.append(f"주행 기록 파일이 USB 에 하나만 있어야 함: {drive.strip()}")
        for l in adb.sh(f"cat {DATA}/keys.log", check=False).splitlines():
            if "log save" in l or "usb copier" in l or "log handed" in l or "UsbCopier" in l:
                print("    " + l.strip())
        adb.sh(f"kill {pid}", check=False)
        adb.sh(f"kill $(cat {DATA}/boot/usb-copier.pid) 2>/dev/null; umount /mnt/media_rw/usb0; "
               "umount /mnt/media_rw; rm -rf /data/local/tmp/k8-emu-usb0", check=False)
    try:
        proc.wait(timeout=10)
    except subprocess.TimeoutExpired:
        proc.kill()
    adb.sh(f"rm -rf {real} /data/local/tmp/k8client", check=False)
    return problems


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--serial", default="emulator-5580")
    ap.add_argument("--sdk", type=Path, default=DEFAULT_SDK)
    ap.add_argument("--jdk", type=Path, default=DEFAULT_JDK)
    ap.add_argument("--package", type=Path, help="빌드한 K8-ccNC-Home-NEMESIS-*-USB.zip 도 그대로 띄워 본다")
    args = ap.parse_args()
    if not re.fullmatch(r"emulator-\d+", args.serial):
        raise SystemExit("Android emulator required")
    adb = Adb(args.sdk / "platform-tools" / ("adb.exe" if os.name == "nt" else "adb"), args.serial)
    if not adb.sh("id").startswith("uid=0("):
        raise SystemExit("emulator adb shell is not root (AVD k8-ccnc eng build expected)")
    if adb.sh("getprop ro.build.version.sdk").strip() != "19":
        raise SystemExit("needs the Android 4.4 (API 19) emulator")

    with tempfile.TemporaryDirectory(prefix="k8-exsl-emu-") as tmp:
        tmp = Path(tmp)
        dex = compile_dex(args.jdk, args.sdk, tmp)
        keys = KEYS_SH.read_text(encoding="utf-8").replace(
            "main=io.github.k8home.helper.KeyHelper", f"main={PROBE}")
        if f"main={PROBE}" not in keys:
            raise SystemExit("keys.sh main class line not found")
        keys_local = tmp / "keys.sh"
        keys_local.write_bytes(keys.encode("utf-8"))
        # 차의 NEMESIS 배치와 같게: 패키지 폴더(svc/keys.sh, bin/k8home-keys.dex), 777 데이터 폴더, exsl.seen 표시
        adb.sh(f"rm -rf {PKG} {DATA}/boot {DATA}/private /data/local/tmp/k8-exsl-old; "
               f"mkdir -p {PKG}/svc {PKG}/bin {DATA} /data/local/tmp/k8-exsl-old/dalvik-cache; chmod 777 {DATA}; "
               f"echo 1 > {DATA}/exsl.seen; chmod 644 {DATA}/exsl.seen")
        adb.push(dex, f"{PKG}/bin/k8home-keys.dex")
        adb.push(keys_local, f"{PKG}/svc/keys.sh")
        prepare_schedule(adb, tmp)
        adb.sh(f"chmod 755 {PKG}/svc/keys.sh; chmod 644 {PKG}/bin/k8home-keys.dex")

        old = run_scenario(adb, "예전: NEMESIS uid=system 부팅 상태(uid/gid 1000, 보조 그룹 없음)",
                           f"ANDROID_DATA=/data/local/tmp/k8-exsl-old CLASSPATH={PKG}/bin/k8home-keys.dex "
                           f"app_process /system/bin {PROBE} old-system 15000")
        new = run_scenario(adb, "지금: NEMESIS uid=root → keys.sh → HelperLaunch(uid 1000·gid log, 다시 실행)",
                           f"sh {PKG}/svc/keys.sh")
        # 옛 등록(uid=system)이 남아 keys.sh 가 system 으로 뜬 경우: 죽지 않고 돌되 "못 읽음"을 알려야 한다.
        legacy = run_scenario(adb, "옛 등록: keys.sh 가 uid=system 으로 뜸(예전 경로, 못 읽음 알림 확인)",
                              f"su 1000 sh {PKG}/svc/keys.sh")
        adb.sh(f"rm -rf {PKG}", check=False)
        package_problems = check_package(adb, args.package, dex, tmp) if args.package else []

    old_states, new_states = states(old), states(new)
    problems = []
    if "route-sel" in old_states:
        problems.append("예전 방식인데 route-sel 이 나옴(재현 실패: 에뮬레이터 로거가 차와 다름?)")
    if not any("result lines=0 " in l for l in old):
        problems.append("예전 방식인데 ExSL 줄을 받음(재현 실패)")
    if not any("otherAppLogs=yes" in l for l in new):
        problems.append("지금 방식 권한에 log 그룹이 없음")
    if not any("stage 2" in l for l in new):
        problems.append("지금 방식이 다시 실행되지 않음(stage 2 없음)")
    if not any("threads root 0 /" in l for l in new):
        problems.append("다시 실행한 도우미에 root 스레드가 남음")
    try:
        i = new_states.index("route-sel")
        if "map" not in new_states[i + 1:]:
            problems.append("route-sel 뒤 지도(Map_Normal)로 안 돌아옴")
    except ValueError:
        problems.append("지금 방식에서 route-sel 이 안 나옴")
    if "poi-scene 1111" not in new_states:
        problems.append("검색 결과 장면(Search_Places_Result)에서 poi-scene 1111 이 안 나옴")
    if "pick 1111" not in new_states:
        problems.append("지도 빈 곳 찍기에서 pick 1111 이 안 나옴")
    if "route-sel" in new_states:
        before_route = new_states[:new_states.index("route-sel")]
        if "poi-scene 1111" not in before_route or "poi 1111" not in before_route[before_route.index("poi-scene 1111") + 1:]:
            problems.append("검색 결과 목록 다음 장소 지도(Map_Preview)에서 poi 1111 이 안 나옴")
    if "pick 1111" not in new_states or "poi 1111" not in new_states[new_states.index("pick 1111") + 1:]:
        problems.append("지도 POI 찍기(pickPOISymbol/pickingType(1))에서 poi 1111 이 안 나옴")
    if not any(s.startswith("sub Search_Places") for s in new_states):
        problems.append("검색 화면(sub Search_Places)을 못 알아봄")
    legacy_states = states(legacy)
    if not any(l.endswith(" ready") for l in legacy) or "unknown" not in legacy_states or "route-sel" in legacy_states:
        problems.append("옛 등록(uid=system) 경로에서 도우미가 안 돌거나 '못 읽음(unknown)'을 안 알림")
    problems += package_problems

    print("\n예전 상태 흐름:", " → ".join(old_states) or "(없음)")
    print("지금 상태 흐름:", " → ".join(new_states) or "(없음)")
    print("옛 등록 흐름:", " → ".join(legacy_states) or "(없음)")
    if problems:
        print("실패:\n  - " + "\n  - ".join(problems))
        sys.exit(1)
    print("통과: 예전 방식은 다른 uid 의 ExSL 을 못 읽어 경로 선택이 안 나오고, 지금 방식은 검색 → 경로 선택 → 지도를 모두 알아봄")


if __name__ == "__main__":
    main()
