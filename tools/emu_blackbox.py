#!/usr/bin/env python3
"""1.0.151 로그 블랙박스를 Android 4.4 에뮬레이터에서 실제 USB 묶음의 도우미로 시험한다.

묶음을 NEMESIS 자리(/data/nemesis/apps/k8home.install)에 놓고 root 로 keys.sh 를 띄운 뒤:
 1 기록이 쌓이는지  2 "지금 이상해요" 버튼(표시·화면 사진)  3 도우미가 죽었다 살아나도 앞 기록이 남는지
 4 개인정보 가림  5 USB 저장 묶음(zip)  6 끄고 켜기  7 부담: 실차처럼 초당 330줄일 때 도우미·logcat CPU 와 홈 프레임(끔/켬)
사용: python tools/emu_blackbox.py --serial emulator-5590 --package <Home USB zip> [--out private/emu/bb]
"""
import argparse
import io
import json
import os
from pathlib import Path
import re
import subprocess
import tempfile
import time
import zipfile

from helper_exsl_emu import Adb, DEFAULT_JDK, DEFAULT_SDK, compile_dex

ROOT = Path(__file__).resolve().parents[1]
REAL = "/data/nemesis/apps/k8home.install"
DATA = "/data/nemesis/logs/k8home.keys"
BOX = DATA + "/blackbox"
CL = "/data/local/tmp/k8bb"
bad = []


def ok(name, cond, note=""):
    print(("  통과 " if cond else "  실패 ") + name + (" — " + str(note) if note != "" else ""), flush=True)
    if not cond:
        bad.append(name)


def avg_fps(rows):
    return sum(x[2].get("fps", 0) for x in rows) / len(rows)


def finish():
    print("EMU_BLACKBOX_OK" if not bad else "EMU_BLACKBOX_FAIL " + ", ".join(bad))
    raise SystemExit(1 if bad else 0)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--serial", required=True)
    ap.add_argument("--package", type=Path, required=True)
    ap.add_argument("--out", type=Path, default=ROOT / "private/emu/bb")
    ap.add_argument("--port", type=int, default=9391)
    ap.add_argument("--load", type=int, default=20, help="부담 측정 한 구간(초)")
    ap.add_argument("--only-save", action="store_true", help="기록이 초당 2700줄 쏟아지고 CPU 가 바쁠 때 USB 저장 시간만(이슈 #21)")
    ap.add_argument("--only-load", action="store_true", help="부담 측정만")
    a = ap.parse_args()
    if not re.fullmatch(r"emulator-\d+", a.serial):
        raise SystemExit("에뮬레이터 전용")
    adb = Adb(DEFAULT_SDK / "platform-tools" / ("adb.exe" if os.name == "nt" else "adb"), a.serial)
    if not adb.sh("id").startswith("uid=0("):
        raise SystemExit("adb root 필요")
    a.out.mkdir(parents=True, exist_ok=True)

    def pids(word):
        return re.findall(r"/proc/(\d+)/cmdline", adb.sh(f"grep -l '{word}' /proc/[0-9]*/cmdline 2>/dev/null", check=False))

    def helper():
        p = pids("k8home.helper.KeyHelpe[r]")
        return p[0] if p else None

    def kill_all():
        for p in pids("k8home.helper.KeyHelpe[r]") + pids("k8home.helper.UsbCopie[r]"):
            adb.sh(f"kill -9 {p}", check=False)

    def launch():
        proc = adb.popen(f"sh {REAL}/svc/keys.sh")
        for _ in range(40):
            time.sleep(0.5)
            if helper() and "@k8home.keys" in adb.sh("cat /proc/net/unix", check=False):
                return proc
        raise SystemExit("도우미가 안 뜸: " + adb.sh(f"tail -20 {DATA}/keys.log", check=False))

    with tempfile.TemporaryDirectory(prefix="k8-bb-") as tmp:
        tmp = Path(tmp)
        dex = compile_dex(DEFAULT_JDK, DEFAULT_SDK, tmp)
        with zipfile.ZipFile(a.package) as z:
            inner = zipfile.ZipFile(io.BytesIO(z.read(next(n for n in z.namelist() if n.startswith("packages/") and n.endswith(".zip")))))
        for n in ("svc/keys.sh", "bin/k8home-keys.dex", "scripts/postinstall.sh", "app/k8-home.apk"):
            (tmp / "pkg" / n).parent.mkdir(parents=True, exist_ok=True)
            (tmp / "pkg" / n).write_bytes(inner.read(n))
        kill_all()
        subprocess.run(adb.base + ["install", "-r", "-d", str(tmp / "pkg/app/k8-home.apk")], check=True, capture_output=True)
        uid = next(l.split()[1] for l in adb.sh("cat /data/system/packages.list").splitlines() if l.startswith("io.github.k8home "))
        adb.sh(f"rm -rf {REAL} {CL} {BOX} {BOX}.off; mkdir -p {REAL}/svc {REAL}/bin {REAL}/scripts {CL}/dalvik-cache; chmod 777 {CL} {CL}/dalvik-cache")
        for n in ("svc/keys.sh", "bin/k8home-keys.dex", "scripts/postinstall.sh"):
            adb.push(tmp / "pkg" / n, f"{REAL}/{n}")
        adb.push(dex, f"{CL}/t.dex")
        adb.sh(f"chmod 755 {REAL}/svc/keys.sh {REAL}/scripts/postinstall.sh; chmod 644 {REAL}/bin/k8home-keys.dex {CL}/t.dex; sh {REAL}/scripts/postinstall.sh")
        env = f"ANDROID_DATA={CL} CLASSPATH={CL}/t.dex app_process /system/bin io.github.k8home.helper."

        def ask(cmd):
            out = adb.sh(f"su {uid} sh -c 'trap \"\" PIPE; {env}SocketPing \"{cmd}\"'", check=False, timeout=200)
            m = re.search(r"reply (.*)", out)
            return m.group(1).strip() if m else "(무응답) " + out.strip()[-200:]

        def mount_usb():
            adb.sh("umount /mnt/media_rw/usb0; umount /mnt/media_rw; rm -rf /data/local/tmp/k8-emu-usb0; mkdir -p /data/local/tmp/k8-emu-usb0 && "
                   "mount -t tmpfs -o uid=1023,gid=1023,mode=0710 tmpfs /mnt/media_rw && mkdir /mnt/media_rw/usb0 && "
                   "mount -o bind /data/local/tmp/k8-emu-usb0 /mnt/media_rw/usb0 && chown 1023:1023 /mnt/media_rw/usb0 && chmod 0770 /mnt/media_rw/usb0", check=False)

        def box_text():
            return adb.sh(f"for f in $(ls {BOX}); do case $f in *.png) ;; *) cat {BOX}/$f;; esac; done", check=False)

        def box_size():
            return len(box_text().encode())

        def js(expr, timeout=40):
            f = tmp / "x.js"
            f.write_text(expr, encoding="utf-8")
            r = subprocess.run(["node", str(ROOT / "tools/car_cdp.cjs"), str(f)], capture_output=True, text=True, encoding="utf-8",
                               env=dict(os.environ, K8_CDP_PORT=str(a.port)), timeout=timeout)
            if r.returncode:
                raise SystemExit("CDP: " + r.stderr[-400:])
            return json.loads(r.stdout)

        def app():
            adb.sh("am start -n io.github.k8home/.HomeActivity", check=False)
            for _ in range(30):
                time.sleep(1)
                pid = next((l.split()[1] for l in adb.sh("ps").splitlines() if l.rstrip().endswith(" io.github.k8home")), None)
                if pid and f"webview_devtools_remote_{pid}" in adb.sh("cat /proc/net/unix", check=False):
                    subprocess.run(adb.base + ["forward", f"tcp:{a.port}", f"localabstract:webview_devtools_remote_{pid}"], check=True, capture_output=True)
                    time.sleep(3)
                    return
            raise SystemExit("홈이 안 뜸")

        def measure():
            print("[5] 끄고 켜기 + 부담(초당 330줄)")

            def cpu():
                """도우미, 블랙박스 logcat 의 누적 CPU(ms)."""
                def ms(pid):
                    f = adb.sh(f"cat /proc/{pid}/stat", check=False).rsplit(")", 1)[-1].split()
                    return (int(f[11]) + int(f[12])) * 10 if len(f) > 12 else 0
                cat = pids("K8BlackBox:[I]")
                return ms(helper()), sum(ms(p) for p in cat), len(cat)

            frames = ("(function(){var n=0,late=0,max=0,last=0,t0=0;window.__bbf=null;function f(t){if(!t0){t0=t;}else{var d=t-last;n++;if(d>34)late++;if(d>max)max=d;}"
                      "last=t;if(t-t0<%d)requestAnimationFrame(f);else window.__bbf={n:n,late:late,max:Math.round(max),fps:Math.round(n*1000/(t-t0))};}requestAnimationFrame(f);return 1;})()" % (a.load * 1000))

            def load(label):
                storm = adb.popen(f"{env}LogStorm {a.load + 7}")
                time.sleep(3)
                c0, t0 = cpu(), time.time()
                js(frames)
                time.sleep(max(0, a.load - (time.time() - t0)))
                c1, dt = cpu(), time.time() - t0
                time.sleep(1.5)
                fr = js("window.__bbf") or {"late": 999}
                storm.wait(timeout=60)
                h, l = (c1[0] - c0[0]) / dt / 10, (c1[1] - c0[1]) / dt / 10
                print(f"    {label}: 도우미 {h:.2f}% · 블랙박스 logcat {l:.2f}% (한 코어 기준) · 프레임 {fr}", flush=True)
                return h, l, fr, c1[2]

            res = {"off": [], "on": []}
            for want in ("off", "on", "off", "on"):
                r = ask("blackbox " + want)
                time.sleep(5)
                s0 = box_size()
                res[want].append(load("끔" if want == "off" else "켬"))
                time.sleep(17 if want == "on" else 1)
                grew = box_size() - s0
                ok(f"{want}: 응답·logcat 수·기록", r == want and res[want][-1][3] == (1 if want == "on" else 0) and ((grew > 0) == (want == "on")), f"{r}, logcat {res[want][-1][3]}개, +{grew}바이트")
            avg = lambda k, i: sum(x[i] for x in res[k]) / len(res[k])
            extra = avg("on", 0) + avg("on", 1) - avg("off", 0) - avg("off", 1)
            ok("늘어난 CPU 2% 미만(한 코어)", extra < 2.0, f"{extra:+.2f}%")
            fps = [avg_fps(res[k]) for k in ("off", "on")]
            ok("홈 프레임이 10% 넘게 줄지 않음", fps[1] >= fps[0] * 0.9, f"초당 끔 {fps[0]:.1f} / 켬 {fps[1]:.1f}(에뮬레이터는 원래 느림)")

        try:
            adb.sh("logcat -c", check=False)
            print("[1] 기록")
            launch()
            app()
            if a.only_load:
                measure()
                return finish()
            if a.only_save:
                print("[저장] 초당 2700줄 + 바쁜 CPU")
                mount_usb()
                storm = [adb.popen(f"{env}LogStorm 100 270")]
                cores = int(adb.sh("grep -c ^processor /proc/cpuinfo").strip())
                storm += [adb.popen("while true; do :; done") for _ in range(cores + 1)]
                time.sleep(12)
                began = time.time()
                r = ask("log")
                took = time.time() - began
                for p in storm:
                    p.kill()
                for p in pids("helper.LogStor[m]"):
                    adb.sh(f"kill -9 {p}", check=False)
                for l in adb.sh("ps").splitlines():   # 헛도는 셸
                    f = l.split()
                    if f and f[-1] == "/system/bin/sh" and int(adb.sh(f"cat /proc/{f[1]}/stat", check=False).split()[13:14][0:1][0] if adb.sh(f"cat /proc/{f[1]}/stat", check=False) else 0) > 300:
                        adb.sh(f"kill -9 {f[1]}", check=False)
                ok("30초 안에 저장", r.startswith("ok usb0") and took < 30, f"{took:.1f}초 {r}")
                names = [n for n in adb.sh("ls /mnt/media_rw/usb0", check=False).split() if n.endswith(".zip")]
                if names:
                    subprocess.run(adb.base + ["pull", f"/mnt/media_rw/usb0/{names[0]}", str(tmp / "s.zip")], check=True, capture_output=True)
                    with zipfile.ZipFile(tmp / "s.zip") as z:
                        now = z.read("3-car-now.txt").decode("utf-8", "replace")
                        print("    " + " / ".join(re.findall(r"\(전체 .*\)|\(기록을 받지.*\)", now)) + f" / 압축 {(tmp / 's.zip').stat().st_size // 1024}KB, 차 기록 {len(now) // 1024}KB")
                        ok("최근 줄까지 담김", "중간에 멈춤" not in now)
                        ok("차 기록·도우미 기록 담김", "===== logcat main+system" in now and "===== helper keys.log" in now and len(now) > 100000)
                adb.sh("umount /mnt/media_rw/usb0; umount /mnt/media_rw; rm -rf /data/local/tmp/k8-emu-usb0", check=False)
                ok("가리기 전 원본이 안 남음", "logcat.tmp" not in adb.sh(f"ls {DATA}", check=False))
                return finish()
            adb.sh("log -t K8Trace 'tel 010-1234-5678 at 37.56651,126.97801 mac AA:BB:CC:DD:EE:FF'; log -p e -t AndroidRuntime 'FATAL EXCEPTION: bbtest'")
            time.sleep(17)
            t = box_text()
            ok("블랙박스 시작 줄", "블랙박스 시작" in t)
            ok("테마 기록 담김", "K8" in t, f"{len(t.splitlines())}줄")
            ok("오류 담김", "bbtest" in t)
            ok("개인정보 가림", not re.search(r"010-1234|37\.5665|AA:BB:CC", t) and "<전화>" in t and ("<mac>" in t or "XX:XX:XX:XX:XX:XX" in t))   # 1.0.192~ BlackBox.redactMac
            ls = adb.sh(f"ls -ld {BOX}")
            ok("확인용 표시 줄은 안 남김", "tick#" not in t)
            ok("다른 앱이 못 읽는 폴더", ls.startswith("drwx------"), ls.split()[0])

            print("[2] 지금 이상해요 버튼")
            js("(function(){document.getElementById('qc-bug-btn').click();return 1;})()")
            time.sleep(7)
            t = box_text()
            shots = [s for s in adb.sh(f"ls {BOX}").split() if s.endswith(".png")]
            ok("시각 표시", "★★★ 지금 이상해요" in t, (re.findall(r"★★★.*", t) or [""])[-1])
            ok("화면 사진", len(shots) == 1, (re.findall(r"screen shot .*", adb.sh("logcat -d -s K8BlackBox", check=False)) or [""])[-1].strip())

            print("[3] 도우미가 죽었다 다시 뜬 뒤")
            kill_all()
            launch()
            time.sleep(12)
            t = box_text()
            ok("재워 둔 logcat 이 하나만", len(pids("K8BlackBox:[I]")) == 1, pids("K8BlackBox:[I]"))
            ok("앞 기록 유지", "bbtest" in t and "★★★" in t and t.count("블랙박스 시작") == 2, f"시작 {t.count('블랙박스 시작')}번")

            print("[4] USB 저장")
            mount_usb()
            adb.sh("log -t K8Trace 'just-before-save'")
            began = time.time()
            r = ask("log")
            took = time.time() - began
            names = [n for n in adb.sh("ls /mnt/media_rw/usb0", check=False).split() if n.startswith("K8-ccNC-log-")]
            ok("저장 응답", r.startswith("ok usb0"), f"{r} · {took:.1f}초")
            ok("파일 1개(zip)", len(names) == 1 and names[0].endswith(".zip"), names)
            if names:
                local = a.out / names[0]
                subprocess.run(adb.base + ["pull", f"/mnt/media_rw/usb0/{names[0]}", str(local)], check=True, capture_output=True)
                with zipfile.ZipFile(local) as z:
                    ok("압축 정상", z.testzip() is None, f"{local.stat().st_size // 1024}KB " + ", ".join(z.namelist()))
                    alltext = "".join(z.read(n).decode("utf-8", "replace") for n in z.namelist() if n.endswith(".txt"))
                    ok("저장 직전 줄까지 담김", "just-before-save" in z.read("2-blackbox.txt").decode("utf-8"))
                    ok("묶음에도 개인정보 없음", not re.search(r"010-1234|37\.5665|AA:BB:CC", alltext))
                    s = z.read("1-summary.txt").decode("utf-8")
                    ok("요약에 버전·표시·오류", "versionName" in s and "★" in s and "bbtest" in s)
                    (a.out / "1-summary.txt").write_text(s, encoding="utf-8")
                    for n in z.namelist():
                        if n.endswith(".png"):
                            (a.out / "marked-screen.png").write_bytes(z.read(n))
            adb.sh("umount /mnt/media_rw/usb0; umount /mnt/media_rw; rm -rf /data/local/tmp/k8-emu-usb0", check=False)

            measure()
        finally:
            kill_all()
            subprocess.run(adb.base + ["forward", "--remove", f"tcp:{a.port}"], capture_output=True)
            adb.sh(f"rm -rf {REAL} {CL}", check=False)
    finish()


if __name__ == "__main__":
    main()
