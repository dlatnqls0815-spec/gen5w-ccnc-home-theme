"""Emulator check: stock navigation <-> theme home, measured on the composed screen (SurfaceControl captures).

  python tools/k8_split/lab/nav/build_nav.py tools/k8_split/PanelEdgeHandle.java build/navlab.apk
  python tools/emu_navi_home.py --serial emulator-5596 --home-apk <k8home.apk> --lab build/navlab.apk [--rounds 8] [--via bar|key|both] [--block 800 --defer false|true] [--load 0] [--setup]

Lab = the real PanelEdgeHandle on a magenta stand-in split window that never closes by itself (worst case), driven by the theme's
own broadcast. Not the stock split app: absolute times are the emulator's, only before/after comparison counts.
"""
import argparse, json, os, re, statistics as st, subprocess, time
from pathlib import Path
ROOT = Path(__file__).resolve().parent.parent
SDK = Path(os.environ.get('ANDROID_SDK', Path.home() / '.local/share/android-sdk'))
ADB = str(SDK / 'platform-tools' / ('adb.exe' if os.name == 'nt' else 'adb'))
ENV = dict(os.environ, MSYS_NO_PATHCONV='1'); PKG = 'io.github.k8home'; S = ''
def adb(*a, t=90): return subprocess.run([ADB, '-s', S, *a], env=ENV, capture_output=True, timeout=t).stdout.decode('utf-8', 'replace').replace('\r', '')
def sh(c, t=90): return adb('shell', c, t=t)
def install(apk):
    adb('push', str(apk), '/data/local/tmp/i.apk'); r = sh('pm install -r -d /data/local/tmp/i.apk; rm /data/local/tmp/i.apk')
    if 'Success' not in r: raise SystemExit(f'{apk}: ' + r[-300:])
def setup(home, lab):
    for _ in range(60):
        if '1' in sh('getprop sys.boot_completed').split(): break
        time.sleep(1)
    sh(f'pm uninstall {PKG}; pm uninstall io.github.k8navlab'); install(home)
    fake = ROOT / 'private/emu/hmgfake'; install(fake / 'fake.apk')
    state = json.loads((fake / 'state.json').read_text(encoding='utf-8')); state['emu_hooks'] = True
    tmp = ROOT / 'build/_state.json'; tmp.write_text(json.dumps(state), encoding='utf-8')
    sh('mkdir -p /data/hmgapi/public /data/hmgapi/mods/custom-split-main'); adb('push', str(tmp), '/data/hmgapi/public/state.json')
    adb('push', str(fake / 'mod.json'), '/data/hmgapi/mods/custom-split-main/mod.json')
    sh('chmod 755 /data/hmgapi /data/hmgapi/public /data/hmgapi/mods /data/hmgapi/mods/custom-split-main; chmod 644 /data/hmgapi/public/state.json /data/hmgapi/mods/custom-split-main/mod.json')
    sh(f'am start -n {PKG}/.HomeActivity'); time.sleep(6); sh(f'am force-stop {PKG}'); time.sleep(1)
    p = f'/data/data/{PKG}/shared_prefs/theme.xml'; x = sh(f'cat {p}')
    if '<map>' not in x: x = '<?xml version="1.0" encoding="utf-8" standalone="yes" ?>\n<map>\n</map>'
    for k, line in {'side-climate-bar': '<string name="side-climate-bar">rail</string>', 'stock-nav-bar-preview': '<boolean name="stock-nav-bar-preview" value="true" />', 'nav-bar-always': '<boolean name="nav-bar-always" value="true" />'}.items():
        x = re.sub(rf'\s*<[^<]*name="{k}"[^>]*?(/>|>[^<]*</string>)', '', x); x = x.replace('</map>', '    ' + line + '\n</map>')
    tmp.write_text(x.strip() + '\n', encoding='utf-8', newline='\n'); adb('push', str(tmp), '/data/local/tmp/t.xml')
    u = re.search(r'(u0_a\d+)', sh(f'ls -ld /data/data/{PKG}')).group(1)
    sh(f'cp /data/local/tmp/t.xml {p}; chown {u}:{u} {p}; chmod 660 {p}')
    install(lab); adb('push', str(ROOT / 'build/cam/navcam.jar'), '/data/local/tmp/navcam.jar')
    sh(f'am start -n {PKG}/com.android.launcher3.view.Launcher'); time.sleep(7)
def record(action, secs=3):
    """frames (ms from the activity start), log lines (ms, text)"""
    adb('logcat', '-c'); cam = subprocess.Popen([ADB, '-s', S, 'shell', f'CLASSPATH=/data/local/tmp/navcam.jar app_process / NavCam {secs}'], env=ENV, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL)
    time.sleep(.5); sh(action); raw = cam.communicate(timeout=secs + 40)[0].decode('utf-8', 'replace')
    F = [(int(m[1]), *map(int, m.groups()[1:])) for m in re.finditer(r'F (\d+) navi=(-?\d+) split=(-?\d+) bare=(-?\d+) low=(-?\d+) all=(-?\d+)', raw)]
    L = []
    for l in adb('logcat', '-d', '-v', 'time').splitlines():
        m = re.match(r'(\d\d)-(\d\d) (\d\d):(\d\d):(\d\d)\.(\d+)\s+(.*)', l)
        if m: L.append((((int(m[3]) * 60 + int(m[4])) * 60 + int(m[5])) * 1000 + int(m[6]), m[7]))
    s = [t for t, x in L if 'START u0' in x and ('Launcher' in x or 'EmuNavi' in x)]
    if not s or not F: raise SystemExit('no start: ' + raw[-300:])
    off = int(sh('date +%z')[:3] or 0) * 3600000
    return [((f[0] + off) % 86400000 - s[0], *f[1:]) for f in F], [(t - s[0], x) for t, x in L]
def leave(via):
    F, L = record('input tap 185 675' if via == 'bar' else f'am start -a android.intent.action.MAIN -c android.intent.category.HOME -f 0x10200000 -n {PKG}/com.android.launcher3.view.Launcher')
    A = [f for f in F if f[0] >= 0]; home = next((f[0] for f in A if f[1] < 5), None); fin = A[-1]
    gone = max([f[0] for f in A if f[2] > 3], default=0); low = max([f[0] for f in A if f[4] != fin[4]], default=0)
    return dict(home=home, split_over=max(0, gone - (home or 0)), split_gone=gone, bar_over=max(0, low - (home or 0)), bare=sum(1 for f in A if f[1] > 50 and f[3] > 20),
                fade=len({f[2] for f in A if 3 < f[2] < 95}), n=len(A), left=fin[2], phases=[(t, x.split('): ')[-1]) for t, x in L if 'K8NavEmu' in x])
def enter(tap):
    F, L = record(tap); A = [f for f in F if f[0] >= 0]; fin = A[-1]
    navi = next((f[0] for f in A if f[1] > 50), None); bar = next((f[0] for f in A if f[1] > 50 and f[3] < 5), None); sp = next((f[0] for f in A if f[2] > 90), None)
    return dict(navi=navi, bar=bar, split=sp, bare=sum(1 for f in A if f[1] > 50 and f[3] > 20), settle=max([f[0] for f in A if f[4] != fin[4]], default=0), n=len(A),
                phases=[(t, x.split('): ')[-1]) for t, x in L if 'K8NavEmu' in x], attach=[(t, x.split('): ')[-1][:70]) for t, x in L if 'K8HomeNavBar' in x][:14])
def show(name, rows, keys):
    print(f'{name} ({len(rows)}회)  ' + '  '.join(f"{k}={int(st.median(v))}/{max(v)}" for k in keys for v in [[r[k] for r in rows if r[k] is not None]] if v), flush=True)
if __name__ == '__main__':
    ap = argparse.ArgumentParser(); [ap.add_argument('--' + k, default=d) for k, d in dict(serial='emulator-5596', home_apk='', lab='', via='both', map='500 350', busy='0', load='0', block='0', defer='false').items()]
    ap.add_argument('--rounds', type=int, default=6); ap.add_argument('--setup', action='store_true'); ap.add_argument('-v', action='store_true'); a = ap.parse_args(); S = a.serial
    if a.setup: setup(a.home_apk, a.lab)
    sh('am force-stop io.github.k8navlab'); sh('settings put system split_screen_status 1')
    sh(f'am startservice -n io.github.k8navlab/navlab.SplitStandIn --ei busy {a.busy} --ei block {a.block} --ez defer {a.defer}')
    LOAD = [subprocess.Popen([ADB, '-s', S, 'shell', 'i=0; while [ $i -lt 9000000 ]; do i=$((i+1)); done'], env=ENV, stdout=subprocess.DEVNULL) for _ in range(int(a.load))]   # busy car
    for via in (['bar', 'key'] if a.via == 'both' else [a.via]):
        E, X = [], []
        for _ in range(a.rounds):
            E.append(enter(f'input tap {a.map}')); X.append(leave(via)); time.sleep(.6)
            if a.v: print(E[-1]); print(X[-1])
        show(f'홈→내비 [{via}]', E, ['navi', 'bar', 'split', 'bare', 'settle']); show(f'내비→홈 [{via}]', X, ['home', 'split_gone', 'split_over', 'bar_over', 'bare', 'fade', 'left'])
    for p in LOAD: p.kill()
    if LOAD: sh("for p in $(ps | grep ' sh$' | while read u i r; do echo $i; done); do kill -9 $p; done")
