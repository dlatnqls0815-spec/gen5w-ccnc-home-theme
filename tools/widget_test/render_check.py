"""Run the real Android Canvas renderers on the local test emulator, without installing an app."""
import os
import subprocess
import tempfile
from pathlib import Path

root = Path(__file__).resolve().parents[2]
sdk = Path.home()/'.local/share/android-sdk'
jar = sdk/'platforms/android-19/android.jar'
adb = [sdk/'platform-tools/adb.exe', '-s', os.environ.get('K8_EMU', 'emulator-5580'), 'shell']
if subprocess.check_output(adb + ['getprop', 'ro.hardware']).strip() not in (b'goldfish', b'ranchu'):
    raise SystemExit('K8 emulator required')
src = root/'src/io/github/k8home'
with tempfile.TemporaryDirectory() as tmp:
    subprocess.run(['javac', '-encoding', 'UTF-8', '-source', '8', '-target', '8', '-bootclasspath',
                    jar, '-d', tmp, src/'VehicleRenderer.java', src/'MyDriveRenderer.java', src/'UiFonts.java',
                    Path(__file__).with_name('RenderCheck.java')], check=True)
    subprocess.run(['java', '-cp', sdk/'build-tools/35.0.1/lib/d8.jar', 'com.android.tools.r8.D8',
                    '--min-api', '19', '--lib', jar, '--output', tmp, *Path(tmp).rglob('*.class')], check=True)
    remote = '/data/local/tmp/k8-render-check.dex'
    subprocess.run(adb[:-1] + ['push', Path(tmp)/'classes.dex', remote], check=True)
    result = subprocess.check_output(adb + ['CLASSPATH='+remote, 'app_process', '/system/bin',
                                           'io.github.k8home.RenderCheck'], timeout=40)
    print(result.decode(errors='replace'))
    if result.count(b'PASS 42 width=') != 3:
        raise SystemExit(1)
