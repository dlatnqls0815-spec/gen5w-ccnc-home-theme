#!/usr/bin/env python3
"""홈 지도 카드 회전 안내(1.0.43~) 에뮬레이터 시험. 차 없이 실제 도우미 + 실제 테마 앱으로 끝까지 확인한다.

1) 빌드한 홈 USB 묶음 그대로 NEMESIS 자리에 놓고 root 로 keys.sh → KeyHelper(uid 1000·gid log)를 띄운다
   (tools/helper_exsl_emu.py 의 실제 묶음 시험과 같은 배치).
2) 테마를 에뮬레이터 전용 가짜 지도 칸(--ez emu_fake_map true)으로 연다(순정 지도가 없어 지도 칸이 원래 안 보임).
3) 순정 내비 uid(10019)로 실차와 같은 "[NEngRG][P][TBT][Items] typ:0/1 1 …" 줄을 Navi 태그로 1초마다 찍는다
   → 도우미 NaviInfoWatch 가 읽고 → 테마가 "navtbt" 로 물어 → MapMotionView 오른쪽 위에 그린다.
4) 장면마다 화면 사진 + 테마 로그(home map tbt …)를 확인. 마지막 "guide end" 줄에 숨는지도 본다.

사용: python tools/emu_tbt.py --package <Gen5W-ccNC-Home-NEMESIS-*.zip> [--out <폴더>]
에뮬레이터는 tools/emu_open.ps1 또는 emu_screens.cjs 로 켠다(AVD k8-ccnc, eng 빌드라 adb 가 root).
"""
import argparse
import io
import os
from pathlib import Path
import re
import subprocess
import sys
import tempfile
import time
import zipfile

sys.path.insert(0, str(Path(__file__).resolve().parent))
import helper_exsl_emu as hx  # noqa: E402

ROOT = Path(__file__).resolve().parents[1]
REAL = "/data/nemesis/apps/k8home.install"
NAVI_UID = 10019
LINE = ("  [2566][ccos::HResult HGuidanceProxy::: 1276] [NEngRG][P][TBT][Items] typ:{typ} {n} rd:{rd} sd:{sd} rt:2 "
        "ico:{ico} way:0 item:1 dn:{dn} pn:{pn}{tn} rotExit:0 traffic:3 ev:0 conge:255 utc:0 angle:313 soc:255 "
        "charging:4294967295 poi:71 LHD")
# 실차 로그(2026-12-03·12-12)에 있던 값 그대로. (이름, rd, ico, dn, pn, tn, 그다음 (ico, sd) 또는 None)
SCENES = [
    ("1-right-1.5km", 1487, 2, "괴동로", "우회전", "", (1, 1127)),
    ("2-right-350m", 352, 2, "괴동로", "우회전", "", (1, 1127)),
    ("3-left-long", 2615, 1, "제2.3.4산단, 오천", "좌회전", "", (2, 857)),
    ("4-keep-right", 5844, 4, "제3.4산단", "오른쪽 방향", "", (5, 180)),
    ("5-uturn", 230, 5, "동해안로", "U 턴", "", (3, 2400)),
    ("6-underpass", 12565, 40, "", "황성지하도", "지하차도 진입", (7, 640)),
    ("7-unknown", 640, 7, "언양.경주IC", "금성삼거리", "", (115, 90)),
    ("7b-city-typ0", 310, 2, "중앙로", "우회전", "", (1, 470)),
    ("8-destination", 120, 115, "사무실", "목적지", "", None),
]
GUIDE_END = "  [2566][ccos::HResult HGuidanceProxy:::  999] [NEngRG][S][TBT][%llu] guide end.378450"

# 1.0.45 계기판 보완(상시 유지) + 2번째 회전 거리 + 과속단속·안전운행 카드 검증 줄(실차 2026-12-03·12-12 형식)
CL_PE02 = "W [2566][mBool FrameCluster::sendTurnDa: 1766] [PE02] TBT_DisplayType 67, TBT_Side_Street 0, TBT_Direction 0, TBT_CombinedSideStreet 0, TBT_DistanceTurnPoint 350, TBT_Scale 0, TBT_DistanceToTurnPoint 0"
CL_LIST = "W [2566][mBool FrameCluster::sendTBTLis: 2294] [FrameCluster] sendTBTListTPData     DisplayType1 : (67), TBT Name : (괴동로), Name Length : (3), DisplayType2 : (70), TBT Name2 : ()"
CL_SUB2C = "NaviCluster.updateTBTSubInfo2C() distToPoint1_unit: 0 distToPoint1_F: 0 distToPoint1_I: 350 distToPoint2_unit: 1 distToPoint2_F: 1 distToPoint2_I: 1 distToPoint3_unit: 0 distToPoint3_F: 0 distToPoint3_I: 0"
CL_ARRIVED = "W [2566][mBool FrameCluster::sendTurnDa: 1766] [PE02] TBT_DisplayType 3, TBT_Side_Street 0, TBT_Direction 0, TBT_CombinedSideStreet 0, TBT_DistanceTurnPoint 0, TBT_Scale 0, TBT_DistanceToTurnPoint 0"

CAM_LINE = "[2566][mBool CGuidanceData::updateAle:  709] [GUIDE] updateAlertMainCameraInfo : type[{t}] cameraType[{ct}] speedLimit[{sl}] remainDist[{rd}]"
SAFE_LINE = "[2566][mVoid CGuidanceData::updateAle:  723] [GUIDE] updateAlertMainSafeInfo : _type[{t}] safeType[{st}] remainDist[{rd}]"
TRAP_LINE = "W [2566][mBool FrameCluster::sendTrapIn: 1983] [TrapInfo] Nav_OverSpdAlam {over}, Nav_SpdLimitUnit 1, Nav_SpdLimit {sl}, Nav_SpdLimitType 0, Nav_NonSpdTrap 0, Nav_WarningZone {wz}, Nav_WarningZone2 0, Nav_WarningZone3 0, Nav_WarningZone4 0, Nav_CurveWarning 0, Nav_SpdInfoType {sit}, DispTG 0, BarLevel 0, Nav_CameraSafetyAlert {csa}, Nav_DisplayCountry 1"


def start_helper(adb, usb_zip, tmp):
    with zipfile.ZipFile(usb_zip) as z:
        inner_name = next(n for n in z.namelist() if n.startswith("packages/") and n.endswith(".zip"))
        inner = zipfile.ZipFile(io.BytesIO(z.read(inner_name)))
    pkg = tmp / "pkg"
    for name in ("svc/keys.sh", "bin/k8home-keys.dex", "scripts/postinstall.sh", "app/k8-home.apk"):
        (pkg / name).parent.mkdir(parents=True, exist_ok=True)
        (pkg / name).write_bytes(inner.read(name))
    r = subprocess.run(adb.base + ["install", "-r", str(pkg / "app" / "k8-home.apk")], capture_output=True, text=True)
    if r.returncode or "Success" not in r.stdout: raise RuntimeError(r.stdout + r.stderr)
    print("설치:", (r.stdout.strip().splitlines() or ["?"])[-1])
    adb.sh("pkill -f io.github.k8home.helper.KeyHelper", check=False)
    for pid in re.findall(r"/proc/(\d+)/cmdline", adb.sh(
            "grep -l 'io.github.k8home.helper.KeyHelpe[r]' /proc/[0-9]*/cmdline 2>/dev/null", check=False)):
        adb.sh(f"kill {pid}", check=False)
    adb.sh(f"rm -rf {REAL}; mkdir -p {REAL}/svc {REAL}/bin {REAL}/scripts")
    for name in ("svc/keys.sh", "bin/k8home-keys.dex", "scripts/postinstall.sh"):
        adb.push(pkg / name, f"{REAL}/{name}")
    adb.sh(f"chmod 755 {REAL}/svc/keys.sh {REAL}/scripts/postinstall.sh; chmod 644 {REAL}/bin/k8home-keys.dex; "
           f"sh {REAL}/scripts/postinstall.sh", check=False)
    proc = adb.popen(f"sh {REAL}/svc/keys.sh")
    for _ in range(40):
        time.sleep(0.5)
        if "@k8home.keys" in adb.sh("cat /proc/net/unix", check=False):
            print("도우미 소켓 열림")
            return proc
    raise SystemExit("도우미 소켓이 안 열림")


def emit(adb, tmp, lines, times, tag="Navi", prio="i", uid=NAVI_UID):
    """순정 내비/시스템 uid 로 지정 태그 줄(들)을 1초 간격으로 times 번 찍는다(한글은 파일로 넘겨 깨짐 방지)."""
    f = tmp / "tbt_line.txt"
    f.write_bytes(("\n".join(lines) + "\n").encode("utf-8"))
    adb.push(f, "/data/local/tmp/tbt_line.txt")
    adb.sh("chmod 644 /data/local/tmp/tbt_line.txt")
    for i in range(times):
        adb.sh(f"su {uid} sh -c 'while IFS= read -r l; do log -p {prio} -t {tag} \"$l\"; done < /data/local/tmp/tbt_line.txt'",
               check=False)
        if i < times - 1:
            time.sleep(1.0)


def shot(adb, out, name):
    adb.sh("screencap -p /data/local/tmp/tbt.png")
    subprocess.run(adb.base + ["pull", "/data/local/tmp/tbt.png", str(out / f"{name}.png")], capture_output=True)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--package", type=Path, required=True)
    ap.add_argument("--serial", default="emulator-5580")
    ap.add_argument("--sdk", type=Path, default=hx.DEFAULT_SDK)
    ap.add_argument("--out", type=Path)
    args = ap.parse_args()
    suffix = ".exe" if os.name == "nt" else ""
    adb = hx.Adb(args.sdk / "platform-tools" / f"adb{suffix}", args.serial)
    if adb.sh("getprop ro.hardware").strip() not in ("ranchu", "goldfish"):
        raise SystemExit("에뮬레이터 전용")
    subprocess.run(adb.base + ["root"], capture_output=True)
    time.sleep(1.5)
    out = args.out or ROOT / "private" / "emu" / ("tbt-" + time.strftime("%Y%m%d-%H%M%S"))
    out.mkdir(parents=True, exist_ok=True)
    problems = []
    with tempfile.TemporaryDirectory() as td:
        tmp = Path(td)
        proc = start_helper(adb, args.package, tmp)
        try:
            adb.sh("am force-stop io.github.k8home", check=False)
            adb.sh("logcat -c", check=False)
            adb.sh("am start -n io.github.k8home/.HomeActivity --ez emu_fake_map true --ei emu_fake_speed 50", check=False)
            time.sleep(10)
            log = adb.sh("logcat -d -v brief -s K8Home", check=False)
            if "emu fake home map on" not in log:
                problems.append("가짜 지도 칸이 안 켜짐(에뮬레이터 시험 모드)")
            shot(adb, out, "0-no-guidance")
            for name, rd, ico, dn, pn, tn, nxt in SCENES:
                typ = 0 if name.endswith("-typ0") else 1
                lines = [LINE.format(typ=typ, n=1, rd=rd, sd=1587, ico=ico, dn=dn, pn=pn, tn=(" tn:" + tn) if tn else "")]
                if nxt:
                    lines.append(LINE.format(typ=typ, n=2, rd=rd + nxt[1], sd=nxt[1], ico=nxt[0], dn="다음", pn="다음", tn=""))
                want = f"ico={ico} "
                want_next = f"next={nxt[0]}/{nxt[1]}" if nxt else "next=-1/-1"
                if typ == 0: want += f"m={rd} "
                emit(adb, tmp, lines, 5)
                shot(adb, out, name)
                log = adb.sh("logcat -d -v brief -s K8Home", check=False)
                got = [l for l in log.splitlines() if "home map tbt ico=" in l]
                last = got[-1].split("home map tbt ", 1)[1].strip() if got else "(없음)"
                ok = bool(got) and want in got[-1] and want_next in got[-1]
                print(f"{name}: {last}  → {'OK' if ok else '확인 필요'}")
                if not ok:
                    problems.append(f"{name}: 테마 로그에 {want}{want_next} 없음 (마지막: {last})")
            emit(adb, tmp, [GUIDE_END], 1)
            time.sleep(3.5)
            shot(adb, out, "9-guide-end")
            log = adb.sh("logcat -d -v brief -s K8Home", check=False)
            hidden = "home map tbt hidden" in log
            print("9-guide-end:", "숨김 OK" if hidden else "숨김 로그 없음")
            if not hidden:
                problems.append("길안내 끝 줄 뒤에 회전 안내가 안 숨음")

            # 10) 계기판 보완 상시 유지(6.5초 뒤에도 유지) + 2번째 회전 거리(1.1km)
            emit(adb, tmp, [CL_LIST, CL_PE02], 1, tag="CoNA")
            emit(adb, tmp, [CL_SUB2C], 1, tag="ClusterService", prio="d", uid=1000)
            time.sleep(6.5)
            shot(adb, out, "10-cluster-persist")
            log = adb.sh("logcat -d -v brief -s K8Home", check=False)
            got = [l for l in log.splitlines() if "home map tbt ico=" in l]
            last = got[-1].split("home map tbt ", 1)[1].strip() if got else "(없음)"
            ok_cl = bool(got) and "ico=2 m=350" in got[-1] and "next=1/1100" in got[-1]
            print(f"10-cluster-persist: {last}  → {'OK' if ok_cl else '확인 필요'}")
            if not ok_cl:
                problems.append(f"10-cluster-persist: 계기판 상시 유지·다음 거리 실패 ({last})")

            # 11) 회전 지시 바로 밑 신호·과속 단속(60 km/h, 350m, 정상 속도)
            emit(adb, tmp, [TRAP_LINE.format(over=0, sl=60, wz=0, sit=5, csa=3)], 1, tag="CoNA")
            emit(adb, tmp, [SAFE_LINE.format(t=2, st=0, rd=0), CAM_LINE.format(t=0, ct=6, sl=60, rd=350)], 3, tag="ExSL")
            shot(adb, out, "11-alert-signal-60")
            log = adb.sh("logcat -d -v brief -s K8Home", check=False)
            al = [l for l in log.splitlines() if "home map alert kind=" in l]
            ok_a1 = bool(al) and "kind=2 lim=60 m=350 over=0" in al[-1]
            print("11-alert-signal-60:", al[-1].split("home map alert ", 1)[1] if al else "(없음)", "→", "OK" if ok_a1 else "확인 필요")
            if not ok_a1:
                problems.append("11-alert-signal-60: 신호·과속 단속 표시 실패")

            # 12) 과속 경보(빨간 강조, 60 km/h, 180m, over=1)
            emit(adb, tmp, [TRAP_LINE.format(over=1, sl=60, wz=0, sit=5, csa=3)], 1, tag="CoNA")
            emit(adb, tmp, [CAM_LINE.format(t=0, ct=6, sl=60, rd=180)], 3, tag="ExSL")
            shot(adb, out, "12-alert-overspeed")
            log = adb.sh("logcat -d -v brief -s K8Home", check=False)
            al = [l for l in log.splitlines() if "home map alert kind=" in l]
            ok_a2 = bool(al) and "kind=2 lim=60 m=180 over=1" in al[-1]
            print("12-alert-overspeed:", al[-1].split("home map alert ", 1)[1] if al else "(없음)", "→", "OK" if ok_a2 else "확인 필요")
            if not ok_a2:
                problems.append("12-alert-overspeed: 과속 경보 표시 실패")

            # 13) 어린이보호구역 단속(30 km/h, 150m)
            emit(adb, tmp, [TRAP_LINE.format(over=0, sl=30, wz=0, sit=5, csa=6)], 1, tag="CoNA")
            emit(adb, tmp, [SAFE_LINE.format(t=0, st=13, rd=0), CAM_LINE.format(t=0, ct=7, sl=30, rd=150)], 3, tag="ExSL")
            shot(adb, out, "13-alert-school-cam")
            log = adb.sh("logcat -d -v brief -s K8Home", check=False)
            al = [l for l in log.splitlines() if "home map alert kind=" in l]
            ok_a3 = bool(al) and "kind=3 lim=30 m=150 over=0" in al[-1]
            print("13-alert-school-cam:", al[-1].split("home map alert ", 1)[1] if al else "(없음)", "→", "OK" if ok_a3 else "확인 필요")
            if not ok_a3:
                problems.append("13-alert-school-cam: 어린이보호구역 단속 표시 실패")

            # 14) 길안내 종료(도착) + 자유 주행 과속방지턱(80m)
            emit(adb, tmp, [CL_ARRIVED, TRAP_LINE.format(over=3, sl=0, wz=8, sit=9, csa=59)], 1, tag="CoNA")
            emit(adb, tmp, [CAM_LINE.format(t=10, ct=0, sl=0, rd=0), SAFE_LINE.format(t=0, st=1, rd=80)], 3, tag="ExSL")
            shot(adb, out, "14-free-drive-bump")
            log = adb.sh("logcat -d -v brief -s K8Home", check=False)
            al = [l for l in log.splitlines() if "home map alert kind=" in l]
            ok_a4 = bool(al) and "kind=6 lim=0 m=80 over=0" in al[-1]
            print("14-free-drive-bump:", al[-1].split("home map alert ", 1)[1] if al else "(없음)", "→", "OK" if ok_a4 else "확인 필요")
            if not ok_a4:
                problems.append("14-free-drive-bump: 자유 주행 과속방지턱 표시 실패")

            # 15) 단속·안전 통과 후 즉시 숨김
            emit(adb, tmp, [TRAP_LINE.format(over=3, sl=0, wz=0, sit=9, csa=0)], 1, tag="CoNA")
            emit(adb, tmp, [CAM_LINE.format(t=10, ct=0, sl=0, rd=0), SAFE_LINE.format(t=2, st=0, rd=0)], 1, tag="ExSL")
            time.sleep(2.5)
            shot(adb, out, "15-alert-clear")
            log = adb.sh("logcat -d -v brief -s K8Home", check=False)
            ok_clear = "home map alert hidden" in log
            print("15-alert-clear:", "숨김 OK" if ok_clear else "숨김 로그 없음")
            if not ok_clear:
                problems.append("15-alert-clear: 통과 뒤 단속 카드가 안 숨음")

            # 16~20) 1.0.46 테마별 색상 연동 캡처 (기본 ccNC / 크리스마스 주간 / 카피바라 야간 / 치즈냥이 야간 / 시티팝 야간)
            emit(adb, tmp, [CL_LIST, CL_PE02, TRAP_LINE.format(over=0, sl=70, wz=0, sit=1, csa=1)], 1, tag="CoNA")
            emit(adb, tmp, [CL_SUB2C], 1, tag="ClusterService", prio="d", uid=1000)
            for tname, season, day_flag in [
                ("16-theme-ccnc-night", "none", "false"),
                ("17-theme-christmas-day", "christmas", "true"),
                ("18-theme-capybara-night", "capybara", "false"),
                ("19-theme-cheesecat-night", "cheesecat", "false"),
                ("20-theme-citypop-night", "citypop", "false"),
            ]:
                adb.sh(f"am start -n io.github.k8home/.HomeActivity --ez emu_fake_map true --ei emu_fake_speed 50 "
                       f"--es emu_theme {season} --ez emu_day {day_flag}", check=False)
                emit(adb, tmp, [CAM_LINE.format(t=0, ct=100, sl=70, rd=500)], 2, tag="ExSL")
                shot(adb, out, tname)
                print(f"{tname}: 캡처 OK")
            helper_log = adb.sh("cat /data/nemesis/logs/k8home.keys/keys.log", check=False)
            for l in helper_log.splitlines()[-200:]:
                if "navinfo" in l:
                    print("    도우미:", l.strip())
        finally:
            adb.sh("pkill -f io.github.k8home.helper.KeyHelper", check=False)
            for pid in re.findall(r"/proc/(\d+)/cmdline", adb.sh(
                    "grep -l 'io.github.k8home.helper.KeyHelpe[r]' /proc/[0-9]*/cmdline 2>/dev/null", check=False)):
                adb.sh(f"kill {pid}", check=False)
            try:
                proc.wait(timeout=10)
            except subprocess.TimeoutExpired:
                proc.kill()
            adb.sh(f"rm -rf {REAL}", check=False)
    (out / "00-report.txt").write_text("\n".join(problems or ["문제 없음"]) + "\n", encoding="utf-8")
    print("사진:", out)
    print("문제:", len(problems))
    for p in problems:
        print("  -", p)
    sys.exit(1 if problems else 0)


if __name__ == "__main__":
    main()
