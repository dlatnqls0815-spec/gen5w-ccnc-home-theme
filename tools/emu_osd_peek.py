"""Emulator check: no frame of the stock ergo / air-cleaning / seat popup may show behind our banner.

  python tools/k8_split/lab/build_lab.py build/k8-lab.apk
  python tools/emu_osd_peek.py --serial emulator-5584 --lab build/k8-lab.apk [--part ergo|air|mix|safety|all]

The lab app runs the real notice classes against a stand-in of the stock RightSideOsd (same call order, front-of-queue show,
200ms slide) and looks at every drawn frame of SS_OSD_Window. It is not the stock app or the hook engine: those are car-only.
K8_NOTICE=<dir> with build_lab.py builds the same lab with older notice classes for a before/after comparison.
"""
import argparse, os, re, subprocess, sys, time
from pathlib import Path

ADB = str(Path.home() / '.local/share/android-sdk/platform-tools' / ('adb.exe' if os.name == 'nt' else 'adb'))
ENV = dict(os.environ, MSYS_NO_PATHCONV='1')
SERIAL = ''

def adb(*a):
    return subprocess.run([ADB, '-s', SERIAL, *a], env=ENV, capture_output=True).stdout.decode('utf-8', 'replace')

def cmd(c):
    adb('shell', 'am', 'broadcast', '-a', 'io.github.k8lab.CMD', '-n', 'io.github.k8lab/k8lab.Cmd', '--es', 'c', "'" + c + "'")

def popups(group, n, hold, gap):
    """One dict per popup group: lab counters + cards attached + veil lines."""
    adb('logcat', '-c')
    cmd(f'osd {group} {n} {hold} {gap}')
    end = time.time() + n * (hold * len(group.split('+')) + gap) / 1000 * 1.5 + 15
    while time.time() < end:
        time.sleep(1)
        log = adb('logcat', '-d', '-v', 'time', 'K8LAB:V', 'CustomSplitNotice:V', 'AndroidRuntime:E', '*:S')
        if f'OSD done {group}' in log: break
    else:
        raise SystemExit(f'{group}: no result')
    rows, att, veil = [], 0, []
    for l in log.splitlines():
        if 'FATAL' in l or 'K8LAB' in l and 'FAIL' in l: raise SystemExit(l)
        if ' osd attached' in l: att += 1
        m = re.search(r'\): (osd veil .*)', l)
        if m: veil.append(m.group(1))
        m = re.search(r'\): OSD \S+ n=\d+ (.*)', l)
        if m:
            d = {k: float(v) if re.fullmatch(r'-?[\d.]+', v) else v for k, v in (x.split('=') for x in m.group(1).split())}
            d['cards'] = att; d['veil'] = veil; rows.append(d); att, veil = 0, []
    return rows

BAD = []
# After the last popup is hidden: check (0.25s) + stock exit (0.2s) + LEAVE_MS (0.54s), and room for a busy PC.
GAP = 1600
def report(name, rows, cards=None, exposed=0, extra=None):
    """cards = banners per group, exposed = allowed stock frames (None = not checked)."""
    off = [v for r in rows for v in r['veil'] if ' off ' in v]
    held = [v for v in off if not re.search(r'reason=(exit|other-osd|priority)', v)]
    ok = all((cards is None or r['cards'] == cards) and (exposed is None or r['exposed'] == exposed)
             and r['hiddenOther'] == 0 for r in rows) and (extra is None or extra(rows))
    if exposed == 0 and held: ok = False
    if not ok: BAD.append(name)
    print(('OK  ' if ok else 'BAD ') + f"{name}: {len(rows)}회, 카드 {sorted({r['cards'] for r in rows})}, 순정 노출 프레임 {int(sum(r['exposed'] for r in rows))}"
          f"/{int(sum(r['frames'] for r in rows))}, 도중 해제 {len(held)}, 표시됨 {sorted({r['on'] for r in rows})}, 다른 안내 가림 {int(sum(r['hiddenOther'] for r in rows))}", flush=True)
    if not ok:
        for i, r in enumerate(rows):
            if extra is None or not extra([r]) or r['exposed'] != (exposed or 0) or (cards is not None and r['cards'] != cards): print('     ', i, r)
    return rows

ENDED = lambda rows: all(r['endAlpha'] == 1 and r['card'] == 'false' for r in rows)
def shown(n): return lambda rows: ENDED(rows) and all(r['on'] == n and r['off'] == n for r in rows)

def part_ergo(n): report('에르고 단독', popups('ergo', n, 500, GAP), 1, extra=shown(1))
def part_air(n): report('공기청정 단독', popups('air', n, 500, GAP), 1, extra=shown(1))
def part_mix(n):
    report('에르고→공기청정', popups('ergo+air', n // 2, 500, GAP), 2, extra=shown(2))
    report('공기청정→에르고', popups('air+ergo', n - n // 2, 500, GAP), 2, extra=shown(2))
def part_safety(n):
    report('무중력 시트', popups('seat', 5, 500, GAP), 1, extra=shown(1))
    report('에르고 연타 5번', popups('ergo+ergo+ergo+ergo+ergo', 3, 160, GAP), 1, extra=ENDED)
    report('공기청정 켬↔끔', popups('air+air', 3, 400, GAP), 1, extra=ENDED)
    report('사라지는 중 다시', popups('ergo', 8, 300, 260))
    report('사라지는 중 교대', popups('air+ergo+seat', 4, 260, 260))
    r = report('다른 순정 안내', popups('ergo+other', 3, 500, GAP), 1, extra=ENDED)
    print('     다른 안내 첫 화면까지 ms', [int(x['otherMs']) for x in r])
    report('같은 창에서 바뀜(W)', popups('ergo+swap', 3, 500, GAP), 1, extra=ENDED)
    report('요청만 하고 안 뜸', popups('skip', 2, 200, 1300), 0, None, ENDED)
    report('안전·통화 화면', popups('ergo+prio', 1, 500, GAP), 1, None, lambda rows: rows[0]['exposed'] > 0 and ENDED(rows))
    cmd('prio off'); time.sleep(1.5)
    cmd('nohook handleShow,d,show,W,aa')
    report('후크가 하나도 안 걸림', popups('ergo+air', 2, 500, GAP), 2, extra=shown(2)); cmd('nohook')
    cmd('fault 1')
    for k in ('ergo', 'air', 'seat'):
        r = report(f'카드가 안 그려짐({k})', popups(k, 1, 1300, GAP), 1, None, lambda rows: 700 <= rows[0]["exposedMs"] <= 800 and ENDED(rows))
        print('     순정 복구까지 ms', int(r[0]['exposedMs']))
    cmd('fault 2'); report('카드 창 거부', popups('ergo', 1, 500, GAP), 0, None, lambda rows: 0 <= rows[0]['exposedMs'] <= 100 and ENDED(rows)); cmd('fault 0')

def main():
    global SERIAL
    ap = argparse.ArgumentParser()
    ap.add_argument('--serial', required=True); ap.add_argument('--lab', required=True)
    ap.add_argument('--part', default='all', choices=['ergo', 'air', 'mix', 'safety', 'all'])
    ap.add_argument('--repeat', type=int, default=30)
    a = ap.parse_args(); SERIAL = a.serial
    if not SERIAL.startswith('emulator-'): raise SystemExit('emulator only')
    if 'Success' not in adb('install', '-r', a.lab): raise SystemExit('install failed')
    adb('shell', 'am', 'force-stop', 'io.github.k8lab')
    cmd('init'); time.sleep(4); cmd('osd'); cmd('slow 45'); time.sleep(1.5)
    for name, f in (('ergo', part_ergo), ('air', part_air), ('mix', part_mix), ('safety', part_safety)):
        if a.part in (name, 'all'): f(a.repeat)
    if BAD: raise SystemExit('EMU_OSD_PEEK_FAILED ' + ', '.join(BAD))
    print('EMU_OSD_PEEK_OK')

if __name__ == '__main__':
    sys.stdout.reconfigure(encoding='utf-8'); main()
