"""홈을 새로 켠 직후 첫 10번 넘김이 부드러운 방식(HomeSwipeOverlay)으로 도는지 하나씩 센다.

python tools/emu_cold_swipe.py --serial emulator-5584 [--start 1.5,3,4.5] [--gap 0.9] [--load 0] [--n 10]
--load N: 기기 안에서 빈 계산 N개를 같이 돌려 느린 차를 흉내 낸다. 마지막 줄: 부드러움/전체, 준비가 끝난 시각.
"""
import argparse, re, subprocess, sys
from pathlib import Path

PKG = 'io.github.k8home'


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--serial', required=True); ap.add_argument('--start', default='1.5,3,4.5')
    ap.add_argument('--gap', type=float, default=.9); ap.add_argument('--load', type=int, default=0); ap.add_argument('--n', type=int, default=10)
    ap.add_argument('--adb', default=str(Path.home() / '.local/share/android-sdk/platform-tools/adb.exe'))
    ap.add_argument('-v', action='store_true'); a = ap.parse_args()
    if not a.serial.startswith('emulator-'): sys.exit('에뮬레이터에서만 실행합니다')
    sh = lambda c: subprocess.run([a.adb, '-s', a.serial, 'shell', c], capture_output=True).stdout.decode('utf-8', 'replace').replace('\r', '')
    moves = [1, -1, -1, 1] * 5          # 홈→앱→홈→대기→홈 ...
    good = total = 0
    for t0 in map(float, a.start.split(',')):
        load = ''.join('(while :; do :; done) & ' for _ in range(a.load))
        sw = ''.join(f'log -t COLD s{i}; input swipe {"1500 400 500" if m > 0 else "500 400 1500"} 400 120; sleep {a.gap}; ' for i, m in enumerate(moves[:a.n]))
        log = sh(f'am force-stop {PKG}; logcat -c; {load} log -t COLD begin; am start -n {PKG}/com.android.launcher3.view.Launcher >/dev/null 2>&1; '
                 f'sleep {t0}; {sw} sleep 1; log -t COLD end; kill $(jobs -p) 2>/dev/null; logcat -d -v time -s COLD:I K8Perf:I')
        at = lambda l: sum(float(x) * k for x, k in zip(l[6:18].split(':'), (3600, 60, 1)))
        begin = next((at(l) for l in log.splitlines() if ': begin' in l), None)
        if begin is None: print(f'켜고 {t0}초 뒤부터: 기록이 없어 셈에서 뺌', flush=True); continue
        # 느림은 '그림이 없어 웹 방식으로 넘긴' 기록으로 센다. 완료 기록은 다음 손짓 뒤에 찍히기도 해 순서로 짝지으면 틀린다.
        cur, slow, ready = -1, set(), None
        for l in log.splitlines():
            m = re.search(r'COLD\W.*: s(\d+)', l)
            if m: cur = int(m.group(1))
            elif 'deck not ready' in l: slow.add(cur)
            if 'cap page=apps1' in l and ready is None: ready = at(l) - begin
        done = log.count('swipe to=')
        total += a.n; good += a.n - len(slow)
        print(f'켜고 {t0}초 뒤부터: 부드러움 {a.n - len(slow)}/{a.n}', ''.join('x' if i in slow else 'O' for i in range(a.n)), f'넘김 완료 {done}번', f'옆 화면 준비 {ready:.1f}초' if ready else '옆 화면 준비 안 됨', flush=True)
        if a.v: print(log)
    print(f'COLD {good}/{total}')


if __name__ == '__main__':
    sys.stdout.reconfigure(encoding='utf-8'); main()
