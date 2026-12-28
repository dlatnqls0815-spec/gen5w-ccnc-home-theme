"""진짜 순정 분할 + HMG-API 가상 차량(D:\\AVN5W-HMG)에서 내비 -> 홈 전환을 찍어 잰다.
  python tools/hmg5w/measure.py --name 1.0.200 --rounds 4
분할은 미리 켜 둔다(split_screen_status=1). 결과: 홈이 나온 뒤 분할·하단바·공조바 자리가 최종 홈과 달라진 채 남은 시간."""
import argparse, re, struct, subprocess, time
from pathlib import Path
import numpy as np
from PIL import Image
OUT = Path('D:/AVN5W-HMG/shots'); ADB = ['D:/AVN5W/sdk/platform-tools/adb.exe', '-P', '5065', '-s', 'emulator-5590']
def adb(*a, t=60): return subprocess.run([*ADB, *a], stdin=subprocess.DEVNULL, capture_output=True, timeout=t).stdout.decode('utf8', 'replace').replace('\r', '')
def sh(c, t=60): return adb('shell', c, t=t)
HOME = 'am start -a android.intent.action.MAIN -c android.intent.category.HOME -f 0x10200000 -n io.github.k8home/com.android.launcher3.view.Launcher'
def attached():
    g = [l for l in sh('logcat -d -v time -s K8Split:*').splitlines() if ' gate ' in l and 'geometry' not in l]
    return bool(g) and 'attached safe=true' in g[-1]
def settle(want=50, limit=90):
    """가상 차량이 한가해질 때까지 기다린다(밀린 일이 있으면 전환 시간이 몇 배로 늘어 비교가 안 된다)."""
    end = time.time() + limit; ok = 0; idle = 0
    def stat(): return [int(x) for x in sh('cat /proc/stat').split('\n')[0].split()[1:8]]
    a = stat()
    while time.time() < end:
        time.sleep(2); b = stat(); d = [y - x for x, y in zip(a, b)]; idle = 100 * d[3] // max(1, sum(d)); a = b; ok = ok + 1 if idle >= want else 0
        if ok >= 2: break
    return idle
def one(name, i, via):
    settle()
    sh('logcat -c; am start -n com.mnsoft.navi/.NaviApp')
    for _ in range(25):
        time.sleep(1)
        if attached(): break
    else: print('분할이 안 붙음', sh('settings get system split_screen_status')); return None
    idle = settle(); print(f'(여유 {idle}%)', end=' ')
    if not attached(): print('분할이 흔들림'); return None
    cam = subprocess.Popen([*ADB, 'shell', 'CLASSPATH=/data/local/tmp/homecam.jar app_process / HomeCam 11000 /data/local/tmp/hc.bin'], stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL)
    while b'READY' not in cam.stdout.readline(): pass
    time.sleep(.5); sh('input tap 231 673' if via == 'bar' else HOME); cam.communicate(timeout=60)
    f = OUT / f'{name}-{via}-{i}.bin'; adb('pull', '/data/local/tmp/hc.bin', str(f)); log = sh('logcat -d -v time'); (OUT / f'{name}-{via}-{i}.txt').write_text(log, encoding='utf8')
    return analyze(f, log)
def analyze(f, log):
    d = f.read_bytes(); W, H, n = struct.unpack('>3i', d[:12]); T = []; F = []
    for k in range(n):
        p = 12 + k * (8 + W * H * 2); T.append(struct.unpack('>q', d[p:p + 8])[0]); v = np.frombuffer(d, '<u2', W * H, p + 8).reshape(H, W); F.append(np.dstack(((v >> 11) << 3, (v >> 5 & 63) << 2, (v & 31) << 3)).astype(np.int16))
    box = dict(map=(0, 40, 300, 200), split=(434, 10, 600, 200), bar=(0, 212, 420, 238), rail=(612, 10, 638, 200))
    # 첫 장(내비 + 분할)과 견줘 그 자리가 아직 그대로인가
    keep = {k: [float((np.abs(g[y0:y1, x0:x1] - F[0][y0:y1, x0:x1]).max(2) > 24).mean()) < .35 for g in F] for k, (x0, y0, x1, y1) in box.items()}
    keep['rail'] = [float((np.abs(g[10:200, 612:638] - F[0][10:200, 612:638]).max(2) > 24).mean()) < .5 for g in F]
    c0 = F[0][10:200, 434:600].min(2) > 150                                                        # 분할 시계의 흰 눈금·바늘
    keep['split'] = [float((g[10:200, 434:600].min(2)[c0] > 110).mean()) > .6 for g in F]
    m = re.findall(r'(\d\d):(\d\d):(\d\d)\.(\d+).*START u0.*Launcher', log); q = lambda x: (x + 9 * 3600000) % 86400000
    m = m[-1] if m else None; t0 = ((int(m[0]) * 60 + int(m[1])) * 60 + int(m[2])) * 1000 + int(m[3]) if m else q(T[0]); t = [q(x) - t0 for x in T]
    h = next((k for k in range(n) if not keep['map'][k]), None)
    if h is None: print(f.stem, '홈이 안 나옴'); return None
    left = lambda k: max([t[j] for j in range(h, n) if keep[k][j]], default=t[h]) - t[h]           # 홈이 나온 뒤에도 남은 시간
    gone = next((j for j in range(h + 1) if not keep['split'][j]), h)                              # 홈보다 먼저 없어져 맨 지도가 보인 시간
    r = dict(home=t[h], split=left('split'), bar=left('bar'), rail=left('rail'), bare=t[h] - t[gone])
    print(f'{f.stem}: 홈 {r["home"]}ms | 홈 위에 남음: 분할 {r["split"]} 하단바 {r["bar"]} 공조바 {r["rail"]} | 홈 전 맨 지도 {r["bare"]} (간격 {int(np.median(np.diff(T)))}ms)', flush=True)
    pick = [j for j in range(max(0, gone - 2), n) if j in (gone - 2, gone - 1, gone, h - 1) or h <= j < h + 14][:20]; S2 = Image.new('RGB', (4 * 480, 5 * 184))
    for c, j in enumerate(pick): S2.paste(Image.fromarray(F[j].astype(np.uint8)).resize((476, 178)), ((c % 4) * 480, (c // 4) * 184))
    S2.save(f.with_suffix('.png')); return r
if __name__ == '__main__':
    ap = argparse.ArgumentParser(); ap.add_argument('--name', required=True); ap.add_argument('--rounds', type=int, default=2); ap.add_argument('--via', default='bar'); ap.add_argument('--again', action='store_true', help='찍어 둔 것만 다시 계산'); a = ap.parse_args(); OUT.mkdir(exist_ok=True)
    if a.again: R = [r for r in (analyze(f, f.with_suffix('.txt').read_text(encoding='utf8')) for f in sorted(OUT.glob(f'{a.name}-{a.via}-*.bin'))) if r]
    else: adb('push', 'D:/AVN5W-HMG/homecam.jar', '/data/local/tmp/homecam.jar'); R = [r for r in (one(a.name, i, a.via) for i in range(a.rounds)) if r]
    for k in ('home', 'split', 'bar', 'rail', 'bare'):
        v = sorted(r[k] for r in R)
        if v: print(k, '중앙', v[len(v) // 2], '최대', v[-1])
