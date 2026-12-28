#!/usr/bin/env python3
"""1.0.196: 진단 로그 저장 → 4-can.txt 가 USB 묶음에 들어가는지 Android 4.4 에뮬레이터에서 끝까지 확인한다.
순정 @hscan_mux 는 tools/widget_test/FakeMux.java 가 흉내 낸다(순정 tm_hscan_service 는 에뮬레이터에 없음).
사용: python tools/emu_can.py --serial emulator-5584 --package <Home USB zip> [--out private/emu/can]"""
import argparse
import io
import json
import os
import re
import subprocess
import tempfile
import time
import zipfile
from pathlib import Path

from can_compare import parse
from helper_exsl_emu import Adb, DEFAULT_JDK, DEFAULT_SDK

ROOT = Path(__file__).resolve().parents[1]
REAL = "/data/nemesis/apps/k8home.install"


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--serial", required=True)
    ap.add_argument("--package", type=Path, required=True)
    ap.add_argument("--out", type=Path, default=ROOT / "private/emu/can")
    ap.add_argument("--port", type=int, default=9396)
    a = ap.parse_args()
    if not re.fullmatch(r"emulator-\d+", a.serial):
        raise SystemExit("에뮬레이터 전용")
    adb = Adb(DEFAULT_SDK / "platform-tools" / ("adb.exe" if os.name == "nt" else "adb"), a.serial)
    a.out.mkdir(parents=True, exist_ok=True)
    jar = DEFAULT_SDK / "platforms/android-19/android.jar"
    with tempfile.TemporaryDirectory(prefix="k8-can-") as tmp:
        tmp = Path(tmp)
        (tmp / "c").mkdir()
        subprocess.run([str(DEFAULT_JDK / "bin/javac"), "-encoding", "UTF-8", "-source", "8", "-target", "8", "-Xlint:-options", "-bootclasspath",
                        str(jar), "-d", str(tmp / "c"), str(ROOT / "tools/widget_test/FakeMux.java")], check=True)
        subprocess.run([str(DEFAULT_JDK / "bin/java"), "-cp", str(DEFAULT_SDK / "build-tools/35.0.1/lib/d8.jar"), "com.android.tools.r8.D8", "--min-api", "19",
                        "--lib", str(jar), "--output", str(tmp), *map(str, (tmp / "c").glob("*.class"))], check=True)
        with zipfile.ZipFile(a.package) as z:
            inner = zipfile.ZipFile(io.BytesIO(z.read(next(n for n in z.namelist() if n.startswith("packages/") and n.endswith(".zip")))))
        files = ("svc/keys.sh", "bin/k8home-keys.dex", "scripts/postinstall.sh")
        for n in files + ("app/k8-home.apk",):
            (tmp / n).parent.mkdir(parents=True, exist_ok=True)
            (tmp / n).write_bytes(inner.read(n))
        for word in ("k8home.helper.KeyHelpe[r]", "k8home.helper.UsbCopie[r]", "FakeMu[x]"):
            for pid in re.findall(r"/proc/(\d+)/", adb.sh(f"grep -l '{word}' /proc/[0-9]*/cmdline 2>/dev/null", check=False)):
                adb.sh(f"kill -9 {pid}", check=False)
        subprocess.run(adb.base + ["install", "-r", "-d", str(tmp / "app/k8-home.apk")], check=True, capture_output=True)
        adb.sh(f"mkdir -p /data/nemesis/logs; chmod 755 /data/nemesis/logs; rm -rf {REAL}; mkdir -p {REAL}/svc {REAL}/bin {REAL}/scripts")
        for n in files:
            adb.push(tmp / n, f"{REAL}/{n}")
        adb.push(tmp / "classes.dex", "/data/local/tmp/fakemux.dex")
        adb.sh(f"chmod 755 {REAL}/svc/keys.sh {REAL}/scripts/postinstall.sh; chmod 644 {REAL}/bin/k8home-keys.dex; sh {REAL}/scripts/postinstall.sh")
        adb.sh("umount /mnt/media_rw/usb0; umount /mnt/media_rw; rm -rf /data/local/tmp/k8-emu-usb0; mkdir -p /data/local/tmp/k8-emu-usb0 && "
               "mount -t tmpfs -o uid=1023,gid=1023,mode=0710 tmpfs /mnt/media_rw && mkdir /mnt/media_rw/usb0 && "
               "mount -o bind /data/local/tmp/k8-emu-usb0 /mnt/media_rw/usb0 && chown 1023:1023 /mnt/media_rw/usb0 && chmod 0770 /mnt/media_rw/usb0", check=False)
        procs = [adb.popen(f"sh {REAL}/svc/keys.sh"),
                 adb.popen("CLASSPATH=/data/local/tmp/fakemux.dex app_process /system/bin FakeMux 100")]
        try:
            adb.sh("logcat -c; am start -n io.github.k8home/.HomeActivity", check=False)
            for _ in range(30):
                time.sleep(1)
                net = adb.sh("cat /proc/net/unix", check=False)
                pid = re.search(r"webview_devtools_remote_(\d+)", net)
                if pid and "@k8home.keys" in net and "@hscan_mux" in net:
                    break
            else:
                raise SystemExit("홈·도우미·가짜 CAN 중 하나가 안 뜸")
            subprocess.run(adb.base + ["forward", f"tcp:{a.port}", f"localabstract:webview_devtools_remote_{pid.group(1)}"], check=True, capture_output=True)
            time.sleep(4)
            js = tmp / "x.js"
            js.write_text("(function(){K8Host.performAction('save-log');return 1})()", encoding="utf-8")
            for attempt in range(4):   # 막 켠 홈은 바빠서 첫 연결이 멈출 수 있다
                try:
                    subprocess.run(["node", str(ROOT / "tools/car_cdp.cjs"), str(js)], check=True, capture_output=True,
                                   env=dict(os.environ, K8_CDP_PORT=str(a.port)), timeout=10)
                    break
                except (subprocess.TimeoutExpired, subprocess.CalledProcessError):
                    if attempt == 3:
                        raise
            began, name = time.time(), ""
            while time.time() - began < 60 and not name:
                time.sleep(1)
                got = adb.sh("logcat -d -v brief -s K8Home K8Keys K8MediaKeys K8Diag", check=False)
                names = [n for n in adb.sh("ls /mnt/media_rw/usb0", check=False).split() if n.endswith(".zip")]
                if names and "tmp" not in names[0]:
                    name = names[0]
            took = time.time() - began
            if not name:
                raise SystemExit("USB 에 로그가 안 생김\n" + got[-1500:])
            time.sleep(2)
            subprocess.run(adb.base + ["pull", f"/mnt/media_rw/usb0/{name}", str(a.out / name)], check=True, capture_output=True)
        finally:
            for p in procs:
                p.terminate()
    with zipfile.ZipFile(a.out / name) as z:
        entries = z.namelist()
        text = z.read("4-can.txt").decode("utf-8")
    car = parse(text, {})
    print(text)
    assert car["live"][0xfc][2] == "0000000025252424", "공기압 원본"
    assert set(car["live"][0x4d][1]) == {"x"}, "누적 주행거리 가림"
    assert car["live"][0x22][3] == "0000000040010000", "바뀐 비트"
    assert "1122334455667788" not in text
    assert {"0-vehicle.txt", "1-summary.txt", "2-blackbox.txt", "3-car-now.txt"} <= set(entries)
    print(f"EMU_CAN_OK 저장 {took:.0f}초 {json.dumps(entries)}")


if __name__ == "__main__":
    main()
