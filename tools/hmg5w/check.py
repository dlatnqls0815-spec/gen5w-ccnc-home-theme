"""가상 차량(D:\\AVN5W-HMG): 숨긴 진짜 분할이 다시 제대로 나오는지. python tools/hmg5w/check.py [quick kill swipe]"""
import subprocess, sys, time
import numpy as np
from PIL import Image
from measure import adb, sh, settle, HOME, OUT
NAVI = 'am start -n com.mnsoft.navi/.NaviApp'
def look(name):
    sh('screencap -p /data/local/tmp/c.png'); f = OUT / f'check-{name}.png'; adb('pull', '/data/local/tmp/c.png', str(f)); a = np.asarray(Image.open(f).convert('RGB')).astype(int)
    navi = abs(a[300, 60] - np.array([43, 57, 50])).max() < 40 or a[100:600, 40:1100, 2].max() > 220 and a[395:410, 40:460].min(2).max() > 200
    tick = (a[90:480, 1400:1700].min(2) > 170).sum(); return tick > 300        # 시계 눈금·바늘
def wait(want, name, limit=30):
    t = time.time()
    while time.time() - t < limit:
        if look(name) == want: return time.time() - t
        time.sleep(1)
    return None
def report(k, r): print(f'{k}: ' + (f'정상 ({r:.0f}초 안)' if r is not None else '*** 실패 ***'), flush=True); return r is not None
def navi_on(): sh(NAVI); return wait(True, 'base', 40) is not None
ok = True; todo = sys.argv[1:] or ['quick', 'kill', 'swipe']
OUT.mkdir(exist_ok=True); settle(); 
if not navi_on(): sys.exit('분할이 처음부터 안 나옴(밀어서 열어 둘 것)')
if 'quick' in todo:
    for gap in (.4, 1.5, 3): settle(limit=40); sh(HOME + f'; sleep {gap}; ' + NAVI); time.sleep(5); ok &= report(f'홈으로 갔다 {gap}초 만에 내비로 복귀 -> 분할 보임', wait(True, f'quick{gap}'))
if 'kill' in todo:
    settle(limit=40); sh(HOME); time.sleep(1); sh("am force-stop io.github.k8home; sleep 3; " + NAVI); time.sleep(8); r = wait(True, 'kill', 45); ok &= report('전환 중 홈 앱이 꺼진 뒤 내비로 복귀 -> 분할 보임', r)
if 'swipe' in todo:
    settle(limit=40); sh('input swipe 1300 360 1800 360 300'); ok &= report('밀어서 닫기', wait(False, 'close')); settle(limit=30); sh('input swipe 1905 360 1500 360 300'); ok &= report('밀어서 열기', wait(True, 'open'))
print('CHECK_OK' if ok else 'CHECK_FAIL')
