"""Edge cases of home <-> stock navigation on the emulator (after `emu_navi_home.py --setup`).
  map   : physical MAP button (activity start without our tap)       -> when the bottom bar shows
  quick : home, then the map card again 250/400/700 ms later         -> bar/split must stay once the map is back
  media : navigation -> media shortcut (direct cover)                -> split/bar must not stay over the page
"""
import argparse, statistics as st, sys, time
from pathlib import Path
sys.path.insert(0, str(Path(__file__).resolve().parent)); import emu_navi_home as e
NAVI = f'am start -n {e.PKG}/.EmuNaviActivity'; HOME = f'am start -a android.intent.action.MAIN -c android.intent.category.HOME -f 0x10200000 -n {e.PKG}/com.android.launcher3.view.Launcher'
ap = argparse.ArgumentParser(); ap.add_argument('case'); ap.add_argument('--serial', default='emulator-5596'); ap.add_argument('--rounds', type=int, default=4); a = ap.parse_args(); e.S = a.serial
def gaps(A, col, on):
    """longest run (ms) where the column is not `on` after it was first on"""
    seen = False; t0 = None; best = 0
    for f in A:
        ok = on(f[col])
        if ok: seen = True; best = max(best, f[0] - t0) if t0 is not None else best; t0 = None
        elif seen and t0 is None: t0 = f[0]
    return best if t0 is None else max(best, A[-1][0] - t0)
if a.case == 'map':
    R = []
    for _ in range(a.rounds):
        R.append(e.enter(NAVI)); e.sh(HOME); time.sleep(2.5)
    e.show('물리 MAP → 내비', R, ['navi', 'bar', 'split', 'bare'])
if a.case == 'quick':
    for ms in (250, 400, 700):
        for _ in range(max(1, a.rounds // 2)):
            e.sh('input tap 500 350'); time.sleep(3)
            F, L = e.record(f'{HOME}; sleep {ms / 1000}; input tap 500 350', 5)
            A = [f for f in F if f[0] >= 0]; back = [i for i, f in enumerate(A) if f[1] < 5]; B = A[back[-1] + 1:] if back else A
            fin = A[-1]; start = B[0][0] if B else None
            split = next((f[0] - start for f in B if f[2] > 90), None)
            print(f'재진입 {ms}ms: 홈 보임={bool(back)} 지도 복귀={start} 분할까지={split} 분할 끊김={gaps(B, 2, lambda v: v > 90)}ms 순정줄 비침={sum(1 for f in B if f[1] > 50 and f[3] > 20)}장 끝(지도,분할,비침)={fin[1:4]}', flush=True)
            e.sh(HOME); time.sleep(2)
if a.case == 'media':
    for _ in range(a.rounds):
        e.sh('input tap 500 350'); time.sleep(3)
        F, L = e.record(HOME + ' --ez io.github.k8home.extra.OPEN_MEDIA_HUB true', 4)
        A = [f for f in F if f[0] >= 0]; home = next((f[0] for f in A if f[1] < 5), None)
        print(f'미디어: 내비 사라짐={home} 분할 사라짐={max([f[0] for f in A if f[2] > 3], default=0)} 비침={sum(1 for f in A if f[1] > 50 and f[3] > 20)} 끝={A[-1][1:4]}', [x.split("): ")[-1][:80] for t, x in L if 'direct open' in x or 'home back' in x], flush=True)
        e.sh(HOME); time.sleep(2)
