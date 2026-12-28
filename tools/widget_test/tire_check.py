"""1.0.167: 공기압 칸 겹침·잘림 전수 검사(에뮬레이터 KitKat Canvas, 앱 설치 없음). 사용: python tools/widget_test/tire_check.py [VehicleRenderer.java]"""
import os
import subprocess
import sys
import tempfile
from pathlib import Path

root = Path(__file__).resolve().parents[2]
sdk = Path.home()/'.local/share/android-sdk'
jar = sdk/'platforms/android-19/android.jar'
adb = [str(sdk/'platform-tools/adb.exe'), '-s', os.environ.get('K8_EMU', 'emulator-5580')]
if subprocess.check_output(adb + ['shell', 'getprop', 'ro.hardware']).strip() not in (b'goldfish', b'ranchu'):
    raise SystemExit('K8 emulator required')
renderer = Path(sys.argv[1]) if len(sys.argv) > 1 else root/'src/io/github/k8home/VehicleRenderer.java'
with tempfile.TemporaryDirectory() as tmp:
    subprocess.run(['javac', '-encoding', 'UTF-8', '-source', '8', '-target', '8', '-bootclasspath',
                    jar, '-d', tmp, renderer, root/'src/io/github/k8home/UiFonts.java', Path(__file__).with_name('TireCheck.java')], check=True)
    subprocess.run(['java', '-cp', sdk/'build-tools/35.0.1/lib/d8.jar', 'com.android.tools.r8.D8',
                    '--min-api', '19', '--lib', jar, '--output', tmp, *Path(tmp).rglob('*.class')], check=True)
    remote = '/data/local/tmp/k8-tire-check.dex'
    subprocess.run(adb + ['push', str(Path(tmp)/'classes.dex'), remote], check=True, capture_output=True)
    # 첫 실행이 dex 최적화 파일을 만들므로 하나 먼저, 나머지는 동시에
    cmd = lambda w: adb + ['shell', 'CLASSPATH=' + remote, 'app_process', '/system/bin', 'io.github.k8home.TireCheck', str(w)]
    results = [subprocess.run(cmd(616), capture_output=True, timeout=120).stdout]
    jobs = [subprocess.Popen(cmd(w), stdout=subprocess.PIPE) for w in (540, 522)]
    results += [j.communicate(timeout=120)[0] for j in jobs]
text = b''.join(results).decode(errors='replace')
print('\n'.join(l for l in text.splitlines() if 'WARNING: linker' not in l))
if text.count('PASS cases=240') != 3:
    raise SystemExit(1)
