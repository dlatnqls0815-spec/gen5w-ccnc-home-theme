"""실제 HMG-API 엔진으로 '이미 JIT 된 함수를 뒤늦게 가로채면 종료' 를 재현하고 고친 방식과 비교한다.

  python tools/k8_split/lab/jit/run_jit.py --engine <hmgapi-1.0.2-adb.zip> [--repeat 5]

Android 4.4 ARM 가상 기기(D:/AVN5W ArmCheck, adb 5063 / emulator-5594)가 켜져 있어야 한다. 차에는 쓰지 않는다.
"""
import argparse, subprocess, tempfile, zipfile
from pathlib import Path

HERE = Path(__file__).resolve().parent
RESEARCH = next(p for p in HERE.parents if (p/'k8-ccnc-home-theme').is_dir())
HOOK = RESEARCH/'k8-ccnc-home-theme/private/hmg-k8-ref/core/runtime/java/hmgapi/hook'
SDK = Path.home()/'.local/share/android-sdk'
ANDROID = SDK/'platforms/android-19/android.jar'
ADB = ['D:/AVN5W/sdk/platform-tools/adb.exe', '-P', '5063', '-s', 'emulator-5594']
DIR = '/data/local/tmp/k8jit'

def adb(*a):
    return subprocess.run([*ADB, *a], stdin=subprocess.DEVNULL, capture_output=True, timeout=45).stdout.decode('utf8', 'replace')

def main():
    ap = argparse.ArgumentParser(); ap.add_argument('--engine', type=Path, required=True); ap.add_argument('--repeat', type=int, default=5)
    a = ap.parse_args()
    if adb('shell', 'getprop', 'ro.kernel.qemu').strip() != '1': raise SystemExit('ARM 가상 기기가 아니다')
    with tempfile.TemporaryDirectory() as t:
        t = Path(t); so = t/'libhmgapi_hook.so'
        with zipfile.ZipFile(a.engine) as z: so.write_bytes(z.read(next(n for n in z.namelist() if n.endswith('/libhmgapi_hook.so'))))
        subprocess.run(['javac', '-encoding', 'UTF-8', '--release', '8', '-nowarn', '-cp', str(ANDROID), '-d', str(t/'c'),
                        str(HOOK/'Bridge.java'), str(HOOK/'MethodHook.java'), *map(str, (HERE/'hmgapi/hook').glob('*.java'))], check=True, capture_output=True)
        subprocess.run(['java', '-cp', str(SDK/'build-tools/35.0.1/lib/d8.jar'), 'com.android.tools.r8.D8', '--debug', '--lib', str(ANDROID),
                        '--min-api', '19', '--output', str(t/'jit.jar'), *map(str, (t/'c').rglob('*.class'))], check=True)
        adb('shell', 'mkdir -p ' + DIR)
        for f in (so, t/'jit.jar'): adb('push', str(f), DIR + '/' + f.name)
    score = {}
    for mode in ('late', 'early'):
        for _ in range(a.repeat):
            adb('logcat', '-c')
            out = adb('shell', f'cd {DIR}; K8JIT={mode} HMGAPI_SELFTEST={DIR}/jit.jar LD_PRELOAD={DIR}/libhmgapi_hook.so '
                               'CLASSPATH=/system/framework/am.jar app_process /system/bin com.android.commands.am.Am 2>&1')
            log = adb('logcat', '-d')
            r = 'ok' if f'K8JIT {mode} calls=2000 seen=2000 ran=2000 OK' in out else \
                'jit-crash' if 'SIGSEGV' in log and 'dalvik-jit-code-cache' in log else 'other'
            score.setdefault(mode, []).append(r)
    adb('shell', 'rm -r ' + DIR)
    print('JIT_HOOK', score)
    assert set(score['early']) == {'ok'}, '고친 방식이 실패'

if __name__ == '__main__': main()
