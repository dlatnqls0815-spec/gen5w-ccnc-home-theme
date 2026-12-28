"""1.0.148: 차량 상태 카드 상태별 사진(에뮬레이터 KitKat Canvas). 사용: python tools/widget_test/vehicle_shots.py [PC 출력 폴더]"""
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
out = Path(sys.argv[1]) if len(sys.argv) > 1 else root/'captures/vehicle-shots'
out.mkdir(parents=True, exist_ok=True)
src = root/'src/io/github/k8home'
remote_dir = '/data/local/tmp/k8-vshots'
with tempfile.TemporaryDirectory() as tmp:
    subprocess.run(['javac', '-encoding', 'UTF-8', '-source', '8', '-target', '8', '-bootclasspath',
                    jar, '-d', tmp, src/'VehicleRenderer.java', src/'UiFonts.java', Path(__file__).with_name('VehicleShots.java')], check=True)
    subprocess.run(['java', '-cp', sdk/'build-tools/35.0.1/lib/d8.jar', 'com.android.tools.r8.D8',
                    '--min-api', '19', '--lib', jar, '--output', tmp, *Path(tmp).rglob('*.class')], check=True)
    remote = '/data/local/tmp/k8-vshots.dex'
    subprocess.run(adb + ['push', str(Path(tmp)/'classes.dex'), remote], check=True, capture_output=True)
    subprocess.run(adb + ['push', str(root/'assets/fonts/K8Ui-Regular.ttf'), '/data/local/tmp/K8Ui-Regular.ttf'], check=True, capture_output=True)
    subprocess.run(adb + ['push', str(root/'assets/fonts/K8Ui-Medium.ttf'), '/data/local/tmp/K8Ui-Medium.ttf'], check=True, capture_output=True)
    subprocess.run(adb + ['shell', 'rm -rf ' + remote_dir], check=True)
    result = subprocess.check_output(adb + ['shell', 'CLASSPATH=' + remote, 'app_process', '/system/bin',
                                           'io.github.k8home.VehicleShots', remote_dir], timeout=60)
    print(result.decode(errors='replace').strip())
    if b'SHOTS_OK' not in result:
        raise SystemExit(1)
    subprocess.run(adb + ['pull', remote_dir + '/.', str(out)], check=True, capture_output=True)
print('saved', out)
