"""분할 화면 넘기기 시험(에뮬레이터 전용): 실제 넘김 코드(AddonPager·AddonSession·PageSwipeFrame)와 설치된 홈의 실제 위젯.

  python tools/emu_split_pager.py --serial emulator-5584 --build            # 지금 코드로 시험 앱을 만들어 설치
  python tools/emu_split_pager.py --serial emulator-5584 --src <폴더> --build # 다른 판(전후 비교)
  python tools/emu_split_pager.py --serial emulator-5584 --run               # 끝까지 넘기고 돌아오기를 재서 출력

순정 분할 화면·hook 엔진은 아니다(차에서만). 재는 값: 손을 대서 멈출 때까지의 장 간격, 놓은 뒤 새 화면 그림이 보인 시각.
"""
import argparse, os, re, subprocess, sys, tempfile, time, zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SDK = Path(os.environ.get('ANDROID_SDK', Path.home() / '.local/share/android-sdk'))
JDK = Path(os.environ.get('JAVA_HOME', r'C:\Program Files\Eclipse Adoptium\jdk-17.0.21.10002-hotspot')) / 'bin'
BT, JAR = SDK / 'build-tools/35.0.1', SDK / 'platforms/android-19/android.jar'
ENV = dict(os.environ, MSYS_NO_PATHCONV='1')

ap = argparse.ArgumentParser()
ap.add_argument('--serial', required=True); ap.add_argument('--src'); ap.add_argument('--build', action='store_true')
ap.add_argument('--run', action='store_true'); ap.add_argument('--ids'); ap.add_argument('--live', action='store_true')
ap.add_argument('--rest', type=int, default=1300); ap.add_argument('--rounds', type=int, default=1); ap.add_argument('--settle', type=float, default=5)
o = ap.parse_args()

def run(*a): subprocess.run([str(x) for x in a], check=True, env=ENV)
def adb(*a): return subprocess.run([str(SDK / 'platform-tools/adb.exe'), '-s', o.serial, *map(str, a)], env=ENV, capture_output=True).stdout.decode('utf-8', 'replace')
if adb('shell', 'getprop', 'ro.hardware').strip() not in ('goldfish', 'ranchu'): raise SystemExit('에뮬레이터만')

if o.build:
    sys.path.insert(0, str(ROOT / 'tools/k8_split'))
    import overlay
    up = ROOT / 'private/blackr-split'
    with tempfile.TemporaryDirectory() as t:
        t = Path(t); gen = Path(o.src).resolve() if o.src else t / 'gen'
        if not o.src:
            gen.mkdir()
            for f in (overlay.addon_pager, overlay.addon_session, overlay.page_swipe): f(gen)
        code = (gen / 'AddonSession.java').read_text(encoding='utf8')
        if not o.live: # 시험 자료(가짜 주행·날씨)로
            assert code.count('msg.setData(data);') >= 1
            code = code.replace('msg.setData(data);\n            try{provider.send(msg);}', 'data.putBoolean("k8_demo",true);msg.setData(data);\n            try{provider.send(msg);}')
        (t / 'AddonSession.java').write_text(code, encoding='utf8')
        strip = 'setStage(' in (gen / 'PageSwipeFrame.java').read_text(encoding='utf8')
        (t / 'Hook.java').write_text('package io.github.k8widgettest;import kr.blackr.split.addons.*;final class Hook{static void stage(PageSwipeFrame g,AddonPager p){%s}static boolean boxed(){return %s;}}'
                                     % (('g.setStage(p);', 'true') if strip else ('', 'false')), encoding='utf8')
        (t / 'AndroidManifest.xml').write_text('''<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="io.github.k8widgettest">
<uses-sdk android:minSdkVersion="19" android:targetSdkVersion="19"/>
<application android:theme="@android:style/Theme.Black.NoTitleBar.Fullscreen" android:hardwareAccelerated="true">
<activity android:name=".PagerLab" android:exported="true" android:screenOrientation="landscape" android:launchMode="singleTask"/></application></manifest>''', encoding='utf8')
        out = t / 'cls'; out.mkdir()
        run(JDK / 'javac', '-encoding', 'UTF-8', '-nowarn', '-source', '8', '-target', '8', '-bootclasspath', JAR, '-d', out, t / 'AddonSession.java', t / 'Hook.java',
            gen / 'AddonPager.java', gen / 'PageSwipeFrame.java', overlay.ORDER_SRC / 'PageOrdering.java', up / 'app/src/kr/blackr/split/addons/AddonDiscovery.java',
            up / 'sdk/src/kr/blackr/split/sdk/WidgetProtocol.java', ROOT / 'tools/widget_test/PagerLab.java')
        run(JDK / 'java', '-cp', BT / 'lib/d8.jar', 'com.android.tools.r8.D8', '--min-api', '19', '--lib', JAR, '--output', t, *out.rglob('*.class'))
        apk = t / 'lab.apk'
        run(BT / 'aapt.exe', 'package', '-M', t / 'AndroidManifest.xml', '-I', JAR, '-F', apk)
        with zipfile.ZipFile(apk, 'a') as z: z.write(t / 'classes.dex', 'classes.dex')
        run(JDK / 'java', '-jar', BT / 'lib/apksigner.jar', 'sign', '--ks', ROOT / '.build/k8-home.p12', '--ks-pass', 'pass:android', apk)
        r = adb('install', '-r', apk)
        print('설치', r.strip().splitlines()[-1] if r.strip() else '실패')

def log(): return [l.split('): ', 1)[-1] for l in adb('logcat', '-d', '-s', 'K8PagerLab:I', 'AndroidRuntime:E').splitlines() if '): ' in l]
def swipe(d, n, rest, *more):
    adb('logcat', '-c')
    adb('shell', 'am', 'broadcast', '-a', 'io.github.k8widgettest.PAGER', '--ei', 'dir', d, '--ei', 'n', n, '--ei', 'rest', rest, *more)
    for _ in range(80):
        time.sleep(.5); l = log()
        if any('FATAL' in x for x in l): raise SystemExit('\n'.join(l[-20:]))
        if 'done' in l: return [x for x in l if x.startswith('SWIPE')]
    raise SystemExit('응답 없음 ' + '\n'.join(l[-8:]))

if o.run:
    adb('logcat', '-c')
    adb('shell', 'am', 'start', '-S', '-W', '-n', 'io.github.k8widgettest/.PagerLab', *(['--es', 'ids', o.ids] if o.ids else []))
    time.sleep(o.settle)
    n = next((int(m.group(1)) for m in (re.search(r'ready pages=(\d+)', l) for l in log()) if m), 0)
    if n < 2: raise SystemExit('화면 없음\n' + '\n'.join(log()))
    rows = []
    for _ in range(o.rounds): rows += swipe(1, n - 1, o.rest) + swipe(-1, n - 1, o.rest)
    for r in rows: print(r)
    v = {k: [int(re.search(rf'\b{k}=(-?\d+)', r).group(1)) for r in rows] for k in ('frames', 'late', 'very', 'worst', 'picture', 'rest', 'worstAfter')}
    pic = sorted(p if p >= 0 else 9999 for p in v['picture'])
    print(f"넘김 {len(rows)}번 | 장 {sum(v['frames'])} 늦은 장(20ms+) {sum(v['late'])} 많이 늦은 장(34ms+) {sum(v['very'])} 최악 {max(v['worst'])}ms"
          f" | 놓은 뒤 그림 보임 중간 {pic[len(pic)//2]}ms 최악 {pic[-1]}ms | 멈춤까지 중간 {sorted(v['rest'])[len(rows)//2]}ms")
