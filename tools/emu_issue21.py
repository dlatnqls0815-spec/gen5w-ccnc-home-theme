#!/usr/bin/env python3
"""1.0.157 이슈 #21·#22 재현 시험(Android 4.4 에뮬레이터 전용). 예전 APK 와 새 APK 를 같은 순서로 돌려 견준다.
 1 홈이 두 개 생기는 순서(홈 키 아닌 길로 열림 → 홈 키 → 다시 처음 길) 뒤에도 홈이 하나이고 지도가 차 위치를 받는지
 2 순정 라디오가 같은 방송을 되풀이해도 팝업 취소를 다시 보내지 않는지(보내면 순정과 끝없이 주고받는다), 채널을 바꾸면 보내는지
 3 편성표가 없는 방송의 홈 표지(순정 로고가 없는 에뮬레이터에서는 이름 그림)
사용: python tools/emu_issue21.py --serial emulator-5590 --apk <APK> --out private/emu/iss21 [--size 1280x720]"""
import argparse, os, re, shutil, subprocess, tempfile, time
from pathlib import Path

from PIL import Image, ImageChops

from helper_exsl_emu import DEFAULT_JDK, DEFAULT_SDK, compile_dex

ADB = Path.home() / ".local/share/android-sdk/platform-tools" / ("adb.exe" if os.name == "nt" else "adb")
APP, GIS = "io.github.k8home", "com.hkmc.telematics.gis.extra.NAVI_GPS_"


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--serial", required=True); ap.add_argument("--apk", type=Path, required=True)
    ap.add_argument("--out", type=Path, required=True); ap.add_argument("--size", default="1920x720")
    a = ap.parse_args()
    if not re.fullmatch(r"emulator-\d+", a.serial): raise SystemExit("에뮬레이터 전용")
    a.out.mkdir(parents=True, exist_ok=True)
    env = dict(os.environ, MSYS_NO_PATHCONV="1")

    def adb(*x, raw=False):
        r = subprocess.run([str(ADB), "-s", a.serial, *x], capture_output=True, env=env, timeout=90)
        return r.stdout if raw else r.stdout.decode("utf8", "replace").replace("\r", "")
    sh = lambda c: adb("shell", c)
    log = lambda *t: adb("logcat", "-d", "-v", "time", "-s", *t)
    bad = []

    def ok(name, cond, note=""):
        print(("  통과 " if cond else "  실패 ") + name + (f" — {note}" if note != "" else ""), flush=True)
        if not cond: bad.append(name)

    def shot(name):
        sh("screencap -p /data/local/tmp/s.png")
        with tempfile.TemporaryDirectory() as t:
            adb("pull", "/data/local/tmp/s.png", str(Path(t) / "s.png")); shutil.copy(Path(t) / "s.png", a.out / (name + ".png"))

    def gps(i):
        sh(f"am broadcast -a com.hkmc.telematics.gis.action.NAVI_GPS_CHANGED --es {GISX}LAT {37.5665 + i * 9e-5:.6f} --es {GISX}LON 126.977000 --ei {GISX}HEADING 0")

    src = Path("tools/emu_map2d.cjs").read_text(encoding="utf8")
    global GISX
    GISX = re.search(r"GIS\s*=\s*'([^']+)'", src).group(1)

    with tempfile.TemporaryDirectory() as t:   # adb 는 한글 경로를 못 읽어 조용히 실패한다
        shutil.copy(a.apk, Path(t) / "k8.apk"); said = adb("install", "-r", "-d", str(Path(t) / "k8.apk"))
    want = re.search(r"(\d+\.\d+\.\d+)\.apk$", a.apk.name).group(1)
    if f"versionName={want}" not in sh(f"dumpsys package {APP}"): raise SystemExit("설치 안 됨: " + said[-200:])
    sh("pm enable com.android.launcher"); sh(f"wm size {a.size}"); sh(f"am force-stop {APP}"); time.sleep(1)
    adb("logcat", "-c")

    radio = lambda mhz, name: sh(f"am broadcast -a com.hkmc.radio.widgetupdate --es radio_mode FM --ef frq_total {mhz} --es broad_name '{name}' --ez radio_sound_off false")
    count = lambda: len(re.findall(r"HomeActivity|view\.Launcher", "\n".join(l for l in sh("dumpsys activity activities").split("\n") if re.search(r"\* Hist #\d+: ActivityRecord", l) and APP in l)))

    print("1) 홈 두 개")
    sh("am start -n com.android.launcher/com.android.launcher2.Launcher"); time.sleep(1)   # 순정 홈이 떠 있을 때 테마가 바로가기 길로 열린다
    sh(f"am start -n {APP}/.HomeActivity -f 0x10020000 --ez emu_map2d_stats true"); time.sleep(9)
    sh("pm disable com.android.launcher")   # 홈 고르는 창 없이 테마 홈이 열리게(차에서 테마를 고른 상태). 끝나면 되돌린다
    sh("am start -a android.settings.SETTINGS"); time.sleep(2)   # 다른 화면이 앞일 때 홈 키(제보: 통화 화면)
    sh("am start -a android.intent.action.MAIN -c android.intent.category.HOME -f 0x10200000"); time.sleep(8)
    two = count()
    sh(f"am start -n {APP}/.HomeActivity -f 0x10020000"); time.sleep(5)
    print(f"    두 번째 홈 뒤 {two}개, 처음 길로 다시 연 뒤 {count()}개")
    ok("홈은 하나만", count() == 1, count())
    for i in range(3): gps(i); time.sleep(1)
    shot("1-map-a"); adb("logcat", "-c")
    for i in range(3, 9): gps(i); time.sleep(1)
    shot("1-map-b")
    fix = re.findall(r"snapfix raw=([\d.]+)", log("K8Map2d"))
    with Image.open(a.out / "1-map-a.png") as x, Image.open(a.out / "1-map-b.png") as y:
        moved = sum(ImageChops.difference(x.convert("L"), y.convert("L")).point(lambda v: 255 if v > 24 else 0).histogram()[255:])
    ok("앞에 보이는 지도가 차를 따라 움직임", moved > 3000 and len(fix) >= 4, f"바뀐 점 {moved}개, 위치 {len(fix)}번")
    (a.out / "map.log").write_text(log("K8Home", "K8Map2d"), encoding="utf8")

    print("2) 라디오 되풀이 방송")
    CL = "/data/local/tmp/k8echo"
    with tempfile.TemporaryDirectory() as t:
        dex = compile_dex(DEFAULT_JDK, DEFAULT_SDK, Path(t))
        shutil.copy(dex, Path(t) / "t.dex"); sh(f"mkdir -p {CL}/dalvik-cache; chmod -R 777 {CL}"); adb("push", str(Path(t) / "t.dex"), f"{CL}/t.dex")
    # 가짜 순정 라디오: 채널을 바꾸고, 팝업 닫기 방송을 받을 때마다 같은 채널 방송을 되돌려 보낸다
    said = sh(f"chmod 644 {CL}/t.dex; su 1000 sh -c 'ANDROID_DATA={CL} CLASSPATH={CL}/t.dex app_process /system/bin io.github.k8home.helper.RadioEcho 12'")
    m = re.search(r"page0=(\d+) widget=(\d+) last2s=(\d+)", said)
    if not m: raise SystemExit("가짜 라디오 실패: " + said[-500:])
    sh(f"rm -rf {CL}")
    page, back, late = map(int, m.groups())
    ok("채널을 바꾸면 팝업 닫기를 보냄", page > 0, f"{page}번")
    ok("되받아쳐도 곧 멈춤(12초 뒤쪽 2초에 0번)", late == 0, f"12초 동안 닫기 {page}번·되돌아온 방송 {back}번, 마지막 2초 {late}번")

    print("3) 방송국 그림")
    adb("logcat", "-c"); radio(99.3, "TBC 드림FM [대구]"); time.sleep(4); shot("3-radio-home")
    t = log("K8Radio", "K8HomeCover"); m = re.findall(r"(?:Launcher|HomeActivity) show prio=(\d) len=(\d+)", t)
    ok("이름 그림이 홈 표지로", any(int(n) > 2000 for _, n in m), m[-2:])
    adb("logcat", "-c"); radio(100.4, ""); time.sleep(3); shot("3-radio-noname")
    t = log("K8Radio", "K8HomeCover"); m = re.findall(r"(?:Launcher|HomeActivity) show prio=(\d) len=(\d+)", t)
    ok("이름 없는 주파수는 기본 그림", bool(m) and m[-1][1] == "0", m[-2:])
    err = log("AndroidRuntime:E"); ok("앱 오류 없음", "FATAL" not in err, err[-300:] if "FATAL" in err else "")
    sh("pm enable com.android.launcher"); sh("wm size reset")
    print("EMU_ISSUE21_OK" if not bad else "EMU_ISSUE21_FAIL " + ", ".join(bad))
    raise SystemExit(1 if bad else 0)


main()
