"""터널 공기 차단 알림과 에르고·공기청정·무중력 카드를 겹쳐 띄워 자리가 겹치는지, 끝나고 남는지 본다(에뮬레이터 전용, 시험 앱 필요).

python tools/emu_notice_overlap.py --serial emulator-5584 --lab <시험 앱> [--rounds 30]
"""
import argparse, random, re, sys, time
import emu_osd_peek as e

TUNNEL = "notice CLIMATE_OSD 터널에 진입하여 외부 공기를 차단합니다."
CARDS = ('CustomSplitStockNotice', 'CustomSplitBluetoothNotice', 'CustomSplitAirNotice')


def main():
    ap = argparse.ArgumentParser(); ap.add_argument('--serial', required=True); ap.add_argument('--lab'); ap.add_argument('--rounds', type=int, default=30); ap.add_argument('--seed', type=int, default=5)
    a = ap.parse_args(); e.SERIAL = a.serial
    if not a.serial.startswith('emulator-'): sys.exit('에뮬레이터에서만 실행합니다')
    if a.lab and 'Success' not in e.adb('install', '-r', a.lab): sys.exit('설치 실패')
    e.start(); rnd = random.Random(a.seed)

    def cards():
        w = e.adb('shell', 'dumpsys window windows'); out = {}
        for b in re.split(r'\n  Window #', w):
            m = re.match(r'\d+ Window\{\w+ \S+ (\w+)\}', b); f = re.search(r'mShownFrame=\[([\d.-]+),([\d.-]+)\]\[([\d.-]+),([\d.-]+)\]', b)
            if m and m.group(1) in CARDS and f and 'mViewVisibility=0x0' in b: out.setdefault(m.group(1), []).append(tuple(map(float, f.groups())))
        return out

    both = clash = left = lost = 0
    dead = 0
    for n in range(a.rounds):
        k = rnd.choice(['ergo', 'air', 'seat']); wait = rnd.choice([0, .1, .3, .7]); first = rnd.random() < .5
        acts = [TUNNEL, f'osd {k} 1 4200 300']
        e.adb('logcat', '-c')
        for c in acts if first else acts[::-1]: e.cmd(c); time.sleep(wait)
        time.sleep(1.1); s = cards(); rects = [r for v in s.values() for r in v]
        both += len(s) > 1; lost += len(s) < 2
        hit = any(p[0] < q[2] and q[0] < p[2] and p[1] < q[3] - 1 and q[1] < p[3] - 1 for i, p in enumerate(rects) for q in rects[i + 1:])
        clash += hit
        if hit or len(s) < 2: print('  ', n, '터널 먼저' if first else '카드 먼저', k, wait, s, '\n' + '\n'.join('      ' + l[6:170] for l in e.adb('logcat', '-d', '-v', 'time', 'K8LAB:V', 'CustomSplitNotice:V', '*:S').splitlines() if l.strip() and 'beginning' not in l), flush=True)
        e.adb('shell', 'am broadcast -a io.github.k8lab.CMD -n io.github.k8lab/k8lab.Cmd --es c clear')
        time.sleep(2.0); s = cards()
        if s: time.sleep(4); s = cards()
        left += bool(s); dead += 'FATAL' in e.adb('logcat', '-d', 'AndroidRuntime:E', '*:S')
        if s: print('  ', n, '끝나고 남음', s, flush=True)
    print(f'OVERLAP {a.rounds}번: 둘 다 뜸 {both}, 하나만 {lost}, 자리 겹침 {clash}, 끝나고 남음 {left}, 죽음 {int(dead)}')


if __name__ == '__main__':
    sys.stdout.reconfigure(encoding='utf-8'); main()
