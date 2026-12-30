"""Emulator check: the stock ergo / air-cleaning / seat popup may never reach the screen, whatever happens to our banner.

  python tools/k8_split/lab/build_lab.py build/k8-lab.apk
  python tools/emu_osd_peek.py --serial emulator-5584 --lab build/k8-lab.apk [--part ergo|air|mix|fail|other|off|soft|all] [--repeat 10]

The lab app runs the real notice classes against a stand-in of the stock RightSideOsd (same call order, front-of-queue show,
200ms slide, software layer of osd_view). Two independent counts per popup:
  - PeekCam reads the composed screen every 8-15ms (stock popup = red, another stock popup = green),
  - the lab counts frames of SS_OSD_Window drawn with every view alpha above 0.
It is not the stock app or the hook engine: those are car-only. K8_NOTICE=<dir> with build_lab.py builds the same lab with
older notice classes for a before/after comparison (1.0.88: parts fail and soft are BAD).
"""
import argparse, os, re, subprocess, sys, time
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SDK = Path(os.environ.get('ANDROID_SDK', Path.home() / '.local/share/android-sdk'))
JDK = Path(os.environ.get('JAVA_HOME', r'C:\Program Files\Eclipse Adoptium\jdk-17.0.21.10002-hotspot'))
EXE = '.exe' if os.name == 'nt' else ''
ADB = str(SDK / 'platform-tools' / ('adb' + EXE))
ENV = dict(os.environ, MSYS_NO_PATHCONV='1')
SERIAL = ''
BAD = []
GAP = 900   # after hiding: check (0.25s) + stock exit (0.2s), and room for a busy PC

def adb(*a):
    return subprocess.run([ADB, '-s', SERIAL, *a], env=ENV, capture_output=True).stdout.decode('utf-8', 'replace')

def cmd(c):
    adb('shell', 'am', 'broadcast', '-a', 'io.github.k8lab.CMD', '-n', 'io.github.k8lab/k8lab.Cmd', '--es', 'c', "'" + c + "'")

def camera():
    out = ROOT / 'build' / 'cam'; out.mkdir(parents=True, exist_ok=True)
    lib = SDK / 'platforms/android-19/android.jar'
    subprocess.run([str(JDK / 'bin' / ('javac' + EXE)), '--release', '8', '-nowarn', '-cp', str(lib), '-d', str(out),
                    str(ROOT / 'tools/k8_split/lab/cam/src/PeekCam.java')], check=True, capture_output=True)
    subprocess.run([str(JDK / 'bin' / ('java' + EXE)), '-cp', str(SDK / 'build-tools/35.0.1/lib/d8.jar'), 'com.android.tools.r8.D8',
                    '--min-api', '19', '--lib', str(lib), '--output', str(out / 'peekcam.jar'), str(out / 'PeekCam.class')], check=True)
    adb('push', str(out / 'peekcam.jar'), '/data/local/tmp/peekcam.jar')

def popups(group, n, hold, gap):
    """(lab rows, camera counts) of n popup groups."""
    secs = n * (hold * len(group.split('+')) + gap) / 1000 + 1.5
    cam = subprocess.Popen([ADB, '-s', SERIAL, 'shell', f'CLASSPATH=/data/local/tmp/peekcam.jar app_process / PeekCam {int(secs + 1)}'],
                           env=ENV, stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
    time.sleep(0.6); adb('logcat', '-c')
    cmd(f'osd {group} {n} {hold} {gap}')
    seen = cam.communicate(timeout=secs + 40)[0].decode('utf-8', 'replace')
    for _ in range(12):
        log = adb('logcat', '-d', '-v', 'time', 'K8LAB:V', 'CustomSplitNotice:V', 'AndroidRuntime:E', '*:S')
        if f'OSD done {group}' in log: break
        time.sleep(1)
    else:
        raise SystemExit(f'{group}: no result')
    if 'FATAL' in log or re.search(r'K8LAB.*FAIL', log): raise SystemExit(log[-3000:])
    m = re.search(r'CAM done frames=(\d+) red=(\d+) green=(\d+) worstGapMs=(\d+)', seen)
    if not m: raise SystemExit('camera: ' + seen[-600:])
    rows, cards, built = [], 0, 0
    for l in log.splitlines():
        if ' first-frame ' in l: cards += 1
        if ' osd attached ' in l: built += 1
        r = re.search(r'\): OSD \S+ n=\d+ (.*)', l)
        if r:
            d = {k: float(v) if re.fullmatch(r'-?[\d.]+', v) else v for k, v in (x.split('=') for x in r.group(1).split())}
            d['cards'] = cards; d['built'] = built; rows.append(d); cards = built = 0
    return rows, dict(zip(('frames', 'red', 'green', 'gap'), map(int, m.groups())))

def report(name, group, n, hold=500, gap=GAP, cards=None, leak=False, other=False, on=None, end=0, built=None):
    """cards = banners per group, leak = the stock popup must be back, other = another stock popup must be seen."""
    # 15 at a time: Android 4.4 keeps 256KB of log, 30 popups push out the first card's lines ("카드 0")
    rows, cam = [], dict(frames=0, red=0, green=0, gap=0)
    for i in range(0, n, 15):
        r, c = popups(group, min(15, n - i), hold, gap); rows += r
        cam = {k: max(cam[k], c[k]) if k == 'gap' else cam[k] + c[k] for k in cam}
    why = []
    if len(rows) != n: why.append('빠진 결과')
    if leak != (cam['red'] > 0): why.append('화면')
    if not leak and any(r['exposed'] for r in rows): why.append('프레임')
    if other != (cam['green'] > 0): why.append('다른 안내')
    if any(r['hiddenOther'] for r in rows): why.append('다른 안내 가림')
    if cards is not None and any(r['cards'] != cards for r in rows): why.append('카드 수')
    if built is not None and any(r['built'] != built for r in rows): why.append('카드 다시 만듦')
    if on is not None and any(r['on'] != on or r['off'] != on for r in rows): why.append('순정 상태 알림')
    # end=None: the next popup starts before the last card has left; only the last state counts, once it had time to leave
    if end is None:
        time.sleep(1); left = [l for l in adb('shell', 'dumpsys', 'window', 'windows').splitlines() if 'CustomSplitAirNotice' in l]
        if left: why.append('카드가 남음')
    elif any(r['endAlpha'] != end or r['card'] != 'false' for r in rows): why.append('끝 상태')
    if why: BAD.append(name)
    print(('OK  ' if not why else 'BAD ') + f"{name}: {n}회, 화면 {cam['frames']}장 중 순정 {cam['red']}장(간격 최대 {cam['gap']}ms), "
          f"그린 프레임 {int(sum(r['exposed'] for r in rows))}/{int(sum(r['frames'] for r in rows))}, 카드 {sorted({r['cards'] for r in rows})}, "
          f"다른 안내 {cam['green']}장" + (' <- ' + ', '.join(why) if why else ''), flush=True)
    if why:
        for r in rows: print('     ', r)
    return rows

def part_ergo(n):
    report('에르고', 'ergo', n, cards=1, on=1)
    report('에르고 연타 5번', 'ergo+ergo+ergo+ergo+ergo', 3, 160, cards=1)
def part_air(n):
    report('공기청정', 'air', n, cards=1, on=1)
    report('공기청정 켬↔끔', 'air+air', 3, 400, cards=1)
    report('무중력 시트', 'seat', 5, cards=1, on=1)
def part_mix(n):
    report('에르고→공기청정', 'ergo+air', n // 2, cards=2, on=2)
    report('공기청정→에르고', 'air+ergo', n - n // 2, cards=2, on=2)
    report('바로 다시 뜸', 'ergo+again', 2, 1900, built=1)
    report('사라지는 중 다시', 'ergo', 8, 300, 260, end=None)
    report('사라지는 중 교대', 'air+ergo+seat', 4, 260, 300, end=None)
def part_fail(n):
    """What used to give the whole stock popup back."""
    cmd('prio on'); time.sleep(1)
    report('통화·후방 중', 'ergo', 3, cards=0, on=1); cmd('prio off'); time.sleep(1.2)
    cmd('nohook handleShow,d,show,W,aa')
    report('후크가 하나도 안 걸림', 'ergo+air', 2, cards=2, on=2); cmd('nohook')
    cmd('fault 1'); report('카드가 안 그려짐', 'ergo', 1, 3600, cards=0, on=1); cmd('fault 0')
    report('다음 팝업은 정상', 'air', 1, cards=1, on=1)
    cmd('fault 2'); report('카드 창 거부', 'air', 1, 1200, cards=0, on=1); cmd('fault 0')
    report('다음 팝업은 정상 2', 'ergo', 1, cards=1, on=1)
def part_other(n):
    rows = report('다른 순정 안내', 'ergo+other', 4, cards=1, other=True)
    print('     다른 안내 첫 화면까지 ms', [int(x['otherMs']) for x in rows])
    report('다른 안내만', 'other', 4, cards=0, other=True, on=1)
    report('다른 공조 안내', 'ergo+shared', 2, cards=1, other=True)
    report('같은 창에서 바뀜(W)', 'ergo+swap', 3, cards=1, other=True)
    report('요청만 하고 안 뜸', 'skip', 2, 200, cards=0)
def part_off(n):
    """Every way back to the stock popups, last: three lost cards stay until the process starts again."""
    cmd('mod off'); time.sleep(1.2); report('모듈 끔', 'ergo', 2, cards=0, leak=True, on=1, end=1)
    cmd('mod on'); time.sleep(1.2); report('모듈 다시 켬', 'ergo', 2, cards=1, on=1)
    cmd('fault 2'); report('카드 연속 실패 2번', 'air', 2, 1200, cards=0)
    report('카드 연속 실패 3번째부터 순정', 'air', 2, 1300, cards=0, leak=True, end=1); cmd('fault 0')

def start(soft=False):
    adb('shell', 'am', 'force-stop', 'io.github.k8lab')
    cmd('init'); time.sleep(3)
    if soft: cmd('osdsw')
    cmd('osd'); cmd('slow 45'); time.sleep(1.2)
def part_soft(n):
    start(True)
    report('가속 없이 그림', 'ergo+air', 3, cards=2, on=2)
    report('가속 없이 다른 안내', 'other', 2, cards=0, other=True, on=1)
    start()

def backdrop():
    """A plain screen behind the popups: a green cover or wallpaper there counts as "another popup" and HIDES the red count."""
    adb('shell', 'am', 'start', '-a', 'android.settings.SETTINGS'); time.sleep(3)
    seen = adb('shell', 'CLASSPATH=/data/local/tmp/peekcam.jar app_process / PeekCam 2')
    m = re.search(r'CAM done frames=(\d+) red=(\d+) green=(\d+)', seen)
    if not m or int(m.group(1)) < 5 or int(m.group(2)) or int(m.group(3)):
        raise SystemExit('배경에 빨강·초록이 있어 판정할 수 없습니다: ' + seen[-200:])

def main():
    global SERIAL
    ap = argparse.ArgumentParser()
    ap.add_argument('--serial', required=True); ap.add_argument('--lab', required=True)
    parts = {'ergo': part_ergo, 'air': part_air, 'mix': part_mix, 'fail': part_fail, 'other': part_other, 'soft': part_soft, 'off': part_off}
    ap.add_argument('--part', default='all', help='comma list of ' + ', '.join(parts) + ' or all')
    ap.add_argument('--repeat', type=int, default=10)
    a = ap.parse_args(); SERIAL = a.serial
    if not SERIAL.startswith('emulator-'): raise SystemExit('emulator only')
    camera()
    if 'Success' not in adb('install', '-r', a.lab): raise SystemExit('install failed')
    backdrop(); start()
    for name, f in parts.items():
        if a.part == 'all' or name in a.part.split(','): f(a.repeat)
    if BAD: raise SystemExit('EMU_OSD_PEEK_FAILED ' + ', '.join(BAD))
    print('EMU_OSD_PEEK_OK')

if __name__ == '__main__':
    sys.stdout.reconfigure(encoding='utf-8'); main()
