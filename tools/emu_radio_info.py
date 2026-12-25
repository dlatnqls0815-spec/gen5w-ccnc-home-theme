#!/usr/bin/env python3
"""차 없이 이슈 #20(1.0.149)·차 데이터 허용(1.0.150) 확인: Wi-Fi 없는 Android 4.4 에뮬레이터에서 순정 라디오 로그·그림 파일을 흉내 내고,
빌드한 USB 묶음의 진짜 도우미(keys.sh → KeyHelper)와 진짜 테마 앱이 라디오 화면에 지금 프로그램을 띄우는지 본다.

순정 라디오 앱은 에뮬레이터에 없으므로 로그 줄·그림(WEBP)은 HKMC_RadioGE 분석으로 만든 가짜다(실차 확인이 아님).
사용: python tools/emu_radio_info.py --serial emulator-5610 --package <USB zip> --out <폴더> [--fonts <차 system 폴더>]
다른 작업이 쓰는 에뮬레이터를 건드리지 않게 --serial 은 꼭 적는다.
"""
import argparse
import io
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import tempfile
import time
import zipfile

ROOT = Path(__file__).resolve().parents[1]
ADB = Path.home() / ".local/share/android-sdk/platform-tools" / ("adb.exe" if os.name == "nt" else "adb")
APP = "io.github.k8home"
REAL = "/data/nemesis/apps/k8home.install"
RADIO = "/data/data/com.hkmc.av.app.radioge"
TAG = "HKMC_RadioGE_v250916"
CDP = 9361


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--serial", required=True)
    ap.add_argument("--package", type=Path, required=True)
    ap.add_argument("--out", type=Path, required=True)
    ap.add_argument("--fonts", type=Path)
    a = ap.parse_args()
    if not re.fullmatch(r"emulator-\d+", a.serial):
        raise SystemExit("에뮬레이터만 됩니다")
    a.out.mkdir(parents=True, exist_ok=True)
    base = [str(ADB), "-s", a.serial]

    def adb(*args, timeout=60):
        r = subprocess.run(base + list(args), capture_output=True, text=True, encoding="utf-8", errors="replace", timeout=timeout)
        return (r.stdout + r.stderr).replace("\r", "")

    def sh(cmd, timeout=60):
        return adb("shell", cmd, timeout=timeout)

    def booted():
        for _ in range(45):
            if "package:" in sh("pm path android"):
                return
            time.sleep(1)
        raise SystemExit("에뮬레이터 화면 시스템이 안 뜸")

    def js(expr):
        env = dict(os.environ, K8_CDP_PORT=str(CDP), K8_PLAYWRIGHT=os.environ.get("K8_PLAYWRIGHT")
                   or str(Path(os.environ["LOCALAPPDATA"]) / "k8-tools/pw/node_modules/playwright-core"))
        code = "require('./tools/car_cdp.cjs').evaluate(process.argv[1]).then(v=>{console.log(JSON.stringify(v));process.exit(0)},e=>{console.error(e);process.exit(1)})"
        r = subprocess.run(["node", "-e", code, expr], cwd=ROOT, env=env, capture_output=True, text=True, encoding="utf-8", timeout=40)
        if r.returncode:
            raise SystemExit("WebView 확인 실패: " + r.stderr[-400:])
        return json.loads(r.stdout or "null")

    if "uid=0(" not in sh("id"):
        adb("root"); time.sleep(2)
    booted()
    if a.fonts and "NanumGothic" not in sh("ls /system/fonts"):
        adb("remount")
        with tempfile.TemporaryDirectory() as t:   # adb 가 한글 경로를 못 읽을 수 있어 옮겨서 보낸다
            import shutil
            shutil.copytree(a.fonts / "fonts", Path(t) / "fonts")
            adb("push", str(Path(t) / "fonts") + os.sep + ".", "/system/fonts/")
            for f in ("system_fonts.xml", "fallback_fonts.xml"):
                shutil.copy(a.fonts / "etc" / f, t)
                adb("push", str(Path(t) / f), "/system/etc/" + f)
        sh("chmod 644 /system/fonts/* /system/etc/system_fonts.xml /system/etc/fallback_fonts.xml; "
           "setprop persist.sys.language ko; setprop persist.sys.country KR; setprop persist.sys.timezone Asia/Seoul; stop; start")
        time.sleep(3)
        booted()
        time.sleep(5)

    problems, report = [], []

    def note(name, ok, text):
        report.append(("통과 " if ok else "실패 ") + name + ": " + text)
        print(report[-1], flush=True)
        if not ok:
            problems.append(name)

    helper = None
    with tempfile.TemporaryDirectory(prefix="k8-radio-emu-") as t:
        t = Path(t)
        with zipfile.ZipFile(a.package) as z:
            inner = zipfile.ZipFile(io.BytesIO(z.read(next(n for n in z.namelist() if n.startswith("packages/") and n.endswith(".zip")))))
        for n in ("svc/keys.sh", "bin/k8home-keys.dex", "scripts/postinstall.sh", "app/k8-home.apk"):
            (t / Path(n).name).write_bytes(inner.read(n))
        from PIL import Image, ImageDraw
        for name, color in (("P1###a.webp", (32, 96, 200)), ("P2###b.webp", (200, 90, 30))):   # 시험용 단색 그림
            im = Image.new("RGB", (360, 360), color)
            ImageDraw.Draw(im).ellipse((90, 90, 270, 270), fill=(255, 255, 255))
            im.save(t / (name[:2] + ".webp"), "WEBP")

        sh(f"kill $(grep -l 'k8home.helper.[KU]' /proc/[0-9]*/cmdline 2>/dev/null | cut -d/ -f3) 2>/dev/null; rm -f /data/nemesis/logs/k8home.keys/radio-titles.tsv")
        print(adb("install", "-r", str(t / "k8-home.apk"), timeout=90).strip().splitlines()[-1])
        # 앞 시험에서 받아 둔 오늘 편성표가 있으면 인터넷 없이도 프로그램이 나온다(정상) → 비우고 시작
        sh(f"am force-stop {APP}; rm -rf /data/data/{APP}/cache/radioprog {REAL} {RADIO}; mkdir -p {REAL}/svc {REAL}/bin {REAL}/scripts {RADIO}/epg_logo")
        for n in ("svc/keys.sh", "bin/k8home-keys.dex", "scripts/postinstall.sh"):
            adb("push", str(t / Path(n).name), f"{REAL}/{n}")
        for code in ("P1###a.webp", "P2###b.webp"):
            adb("push", str(t / (code[:2] + ".webp")), "/data/local/tmp/r.webp")
            sh(f"cat /data/local/tmp/r.webp > '{RADIO}/epg_logo/{code}'")
        # 순정처럼 system 앱만 볼 수 있는 폴더(테마 앱은 직접 못 읽는다)
        sh(f"chown 1000:1000 {RADIO} {RADIO}/epg_logo {RADIO}/epg_logo/*; chmod 700 {RADIO} {RADIO}/epg_logo; chmod 600 {RADIO}/epg_logo/*")
        sh(f"chmod 755 {REAL}/svc/keys.sh {REAL}/scripts/postinstall.sh; chmod 644 {REAL}/bin/k8home-keys.dex; sh {REAL}/scripts/postinstall.sh; logcat -c")

        def log(*lines):
            quoted = ["log -p d -t " + TAG + " '" + l.replace("'", "") + "'" for l in lines]
            (t / "l.sh").write_bytes(("\n".join(quoted) + "\n").encode("utf-8"))
            adb("push", str(t / "l.sh"), "/data/local/tmp/l.sh")
            sh("chmod 644 /data/local/tmp/l.sh; su 1000 sh /data/local/tmp/l.sh")

        def titles():
            log(*[f"[EPGManager] : onCompleted() - scheduleDetails[{i}] programCode : {c} : title : {n}, imgUrl : https://img.example/{c}.jpg"
                  for i, (c, n) in enumerate((("P1", "정오의 희망곡 (시험)"), ("P2", "다음 방송 프로그램 (시험)")))])

        def playing(freq, path):   # 순정이 30초마다 다시 찍는 두 줄
            log(f"[EPGManager] : getStationLogo() - frequency : {freq}, code : 5, stationCode : 1, KeyCode : 50001",
                f"[EPGManager] : getStationLogo() - path : {RADIO}/epg_logo/{path}")

        def tune(mhz, name):
            sh(f"am broadcast -a com.hkmc.radio.widgetupdate --es radio_mode FM --ef frq_total {mhz} --es broad_name '{name}' --ez radio_sound_off false")

        def screen():
            return js('(function(){K8Home.showPage("radio");var t=document.body.innerText;'
                      'return {text:t};})()')

        def wait_for(pred, seconds):
            end = time.time() + seconds
            while True:
                s = screen()
                if pred(s["text"]) or time.time() > end:
                    return s
                time.sleep(1)

        def shot(name):
            sh("screencap -p /data/local/tmp/s.png")
            adb("pull", "/data/local/tmp/s.png", str(t / "s.png"))
            (a.out / (name + ".png")).write_bytes((t / "s.png").read_bytes())
            with Image.open(t / "s.png") as im:   # 재생 화면 큰 그림의 왼쪽 위
                return im.convert("RGB").getpixel((1530, 215))

        def near(got, want):
            return all(abs(x - y) < 24 for x, y in zip(got, want))

        helper = subprocess.Popen(base + ["shell", f"sh {REAL}/svc/keys.sh"], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        try:
            for _ in range(30):
                if "@k8home.keys" in sh("cat /proc/net/unix"):
                    break
                time.sleep(1)
            else:
                raise SystemExit("도우미 소켓이 안 열림")
            sh(f"am start -n {APP}/.HomeActivity")
            pid = None
            for _ in range(30):
                pid = re.search(r"webview_devtools_remote_(\d+)", sh("cat /proc/net/unix"))
                if pid:
                    break
                time.sleep(1)
            if not pid:
                raise SystemExit("테마 WebView 가 안 뜸")
            adb("forward", f"tcp:{CDP}", "localabstract:webview_devtools_remote_" + pid.group(1))
            time.sleep(4)
            wifi = "인터넷 연결 시 프로그램 정보 표시"
            net = sh("cat /proc/net/route")
            note("Wi-Fi 없음", "wlan" not in net, "기본 경로 " + ",".join(sorted({l.split()[0] for l in net.splitlines()[1:] if l.split()})))

            def data(on):   # 차 데이터(에뮬레이터의 mobile[LTE])만 켜고 끈다
                sh("svc data " + ("enable" if on else "disable"))
                for _ in range(20):
                    if ("state: CONNECTED" in sh("dumpsys connectivity | grep 'NetworkInfo: type: mobile\\['")) == on:
                        return True
                    time.sleep(1)
                return False

            # 1) 인터넷이 아예 없고 순정 정보도 없으면 안내 문구
            note("데이터 끔", data(False), "mobile 끊김")
            tune(91.9, "MBC FM4U [수도권]")
            s = wait_for(lambda x: wifi in x, 60)   # 도우미가 막 켜지면 최대 45초는 순정 줄을 기다린다
            shot("1-인터넷없음"); note("인터넷 없음", wifi in s["text"], "안내 문구")
            # 1-2) 1.0.150: Wi-Fi 없이 차 데이터만 켜도 공개 편성표(진짜 방송사 서버)로 지금 프로그램이 나온다
            note("데이터 켬", data(True), "mobile[LTE] 연결")
            got = ""
            for _ in range(20):
                tune(91.9, "MBC FM4U [수도권]")
                time.sleep(2)
                s = screen()
                got = "\n".join(re.findall(r"schedule .*programs=\d+|station .*net=\S+", sh("logcat -d -s K8RadioProg:V")))
                if "programs=" in got and wifi not in s["text"]:
                    break
            time.sleep(2); shot("1-2-데이터만")
            note("차 데이터 편성표", "programs=" in got and wifi not in s["text"], got.replace("\n", " / "))
            (a.out / "data-screen.txt").write_text(s["text"], encoding="utf-8")
            # 2) 순정이 받아 둔 정보가 있으면 Wi-Fi 없이 제목·그림
            titles(); playing(91900, "P1###a.webp")
            s = wait_for(lambda x: "정오의 희망곡" in x, 40)
            time.sleep(2); s = screen()
            px = shot("2-순정정보있음"); note("그림", near(px, (32, 96, 200)), f"색 {px}"); note("제목", "정오의 희망곡" in s["text"] and wifi not in s["text"], "Wi-Fi 없이 표시")
            # 3) 방송을 바꾸면 앞 방송 제목이 남지 않고 새 제목
            tune(107.7, "SBS POWER FM [수도권]")
            time.sleep(1); s = screen()
            note("전환 직후", "정오의 희망곡" not in s["text"], "앞 방송 제목 없음")
            playing(107700, "P2###b.webp")
            s = wait_for(lambda x: "다음 방송 프로그램" in x, 15)
            time.sleep(2); px = shot("3-방송전환"); note("전환 후 그림", near(px, (200, 90, 30)), f"색 {px}"); note("전환 후 제목", "다음 방송 프로그램" in s["text"], "새 방송 제목")
            # 4) 홈 카드
            js("K8Home.openHome(),1"); time.sleep(2); shot("4-홈")
            k = sh("cat /data/nemesis/logs/k8home.keys/keys.log")
            (a.out / "helper.log").write_text(k, encoding="utf-8")
            ps = re.findall(r"/proc/(\d+)/", sh("grep -l 'k8home.helper.KeyHelpe[r]' /proc/[0-9]*/cmdline 2>/dev/null"))
            uid = sh(f"grep -h Uid /proc/{ps[0]}/status").split() if ps else []
            note("도우미 권한", uid[1:2] == ["1000"], "uid " + " ".join(uid[1:2]))
            err = sh("logcat -d -v brief AndroidRuntime:E *:S")
            note("앱 오류", "FATAL" not in err, "멈춤 없음" if "FATAL" not in err else err[-400:])
        finally:
            sh("svc data enable; kill $(grep -l 'k8home.helper.[KU]' /proc/[0-9]*/cmdline 2>/dev/null | cut -d/ -f3) 2>/dev/null")
            adb("forward", "--remove", f"tcp:{CDP}")
            helper.kill()
    (a.out / "report.txt").write_text("\n".join(report) + "\n", encoding="utf-8")
    sys.exit(1 if problems else 0)


if __name__ == "__main__":
    main()
