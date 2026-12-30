"""홈을 켠 직후(그림 준비 중) 가운데 카드를 눌러 화면이 열리는지 센다.  python tools/emu_cold_tap.py --serial emulator-5584 [--n 12] [--from 1.5] [--to 3.5]"""
import argparse, random, subprocess, sys
from pathlib import Path
ap = argparse.ArgumentParser(); ap.add_argument('--serial', required=True); ap.add_argument('--n', type=int, default=12)
ap.add_argument('--from', dest='a', type=float, default=1.5); ap.add_argument('--to', type=float, default=3.5); ap.add_argument('--seed', type=int, default=1); ap.add_argument('--wait', type=float, default=2); a = ap.parse_args()
if not a.serial.startswith('emulator-'): sys.exit('에뮬레이터에서만 실행합니다')
sys.stdout.reconfigure(encoding='utf-8'); random.seed(a.seed); P = 'io.github.k8home'; bad = 0
for i in range(a.n):
    t = random.uniform(a.a, a.to)
    log = subprocess.run([str(Path.home() / '.local/share/android-sdk/platform-tools/adb.exe'), '-s', a.serial, 'shell',
        f'am force-stop {P}; sleep .4; logcat -c; am start -n {P}/com.android.launcher3.view.Launcher >/dev/null 2>&1; sleep {t:.2f}; log -t K8Perf TAP; input tap 1550 400; sleep {a.wait}; logcat -d -v time -s K8Perf:I'],
        capture_output=True).stdout.decode('utf-8', 'replace').replace('\r', '')
    if 'TAP' not in log: print('- 기록이 비어 셈에서 뺌'); continue
    ok = 'detailCover cap' in log.split('TAP', 1)[-1]; bad += not ok
    print('O' if ok else 'X', f'{t:.2f}', '' if ok else '\n' + '\n'.join(l[6:110] for l in log.splitlines() if 'K8Perf' in l), flush=True)
print(f'COLDTAP 안 열림 {bad}/{a.n}'); sys.exit(bool(bad))
