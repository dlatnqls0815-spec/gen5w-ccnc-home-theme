"""Run the home registry reader against private KitKat fixtures, without installing modules."""
import io
import json
import os
from pathlib import Path
import subprocess
import tempfile
from zipfile import ZipFile
from build import HERE, OUT, PACK_VERSION, SDK

sdk = Path(os.environ.get("ANDROID_SDK_ROOT", SDK))
android = sdk / "platforms/android-19/android.jar"
bt = sdk / "build-tools/35.0.1"
serial = os.environ.get('K8_EMU', 'emulator-5580')
adb = [sdk / "platform-tools" / ("adb.exe" if os.name == "nt" else "adb"), "-s", serial]
if not serial.startswith("emulator-") or subprocess.check_output(adb+['shell','getprop','ro.kernel.qemu']).strip() != b'1':
    raise SystemExit('emulator required')
src = HERE.parents[1]/'src/io/github/k8home'
with tempfile.TemporaryDirectory() as tmp:
    work = Path(tmp)
    fixtures = work / 'fixtures'
    prefix = '/data/local/tmp/k8-' + work.name
    code = (src/'SplitExtension.java').read_text(encoding='utf8')
    for path in ('/data/hmgapi', '/data/ngcore', '/system/bin/hmgapid'):
        code = code.replace('"' + path + '"', '"' + prefix + '/' + path.split('/')[-1] + '"')
        assert '"' + path not in code
    (work/'SplitExtension.java').write_text(code, encoding='utf8')
    sources = [work/'SplitExtension.java', src/'ThemePrefs.java', HERE/'ExtensionTest.java']
    live = work/'hmgapi/hook/Live$1.java'
    live.parent.mkdir(parents=True)
    live.write_text('package hmgapi.hook; public class Live$1 extends android.content.BroadcastReceiver {'
                    ' public void onReceive(android.content.Context c, android.content.Intent i) { } }', encoding='utf8')
    sources.append(live)
    embedded = None
    if os.environ.get('K8_NOHMG_USB'):
        with ZipFile(os.environ['K8_NOHMG_USB']) as usb:
            with ZipFile(io.BytesIO(usb.read("packages/k8home.splitengine-1.0.0.zip"))) as engine_zip:
                embedded = engine_zip.read("mod/custom-split-main/mod.json")
    versions = {'hmgapi': PACK_VERSION, 'ngcore': json.loads(embedded)['version'] if embedded else PACK_VERSION}
    for engine in ['hmgapi', 'ngcore']:
        root = fixtures / engine
        (root/'public').mkdir(parents=True)
        (root/'public/state.json').touch()
        for part, mid in [('theme','blackr-ccnc-theme-for-5w'),('widgets','custom-split-main')]:
            dest = root/'mods'/mid/'mod.json'
            dest.parent.mkdir(parents=True)
            package = OUT/(part+'-bench.zip')
            if engine == 'ngcore' and embedded and part == 'widgets':
                dest.write_bytes(embedded)
            elif package.exists() and versions[engine] == PACK_VERSION:
                with ZipFile(package) as z:
                    dest.write_bytes(z.read('mod.json'))
            else:
                print("Synthetic descriptor:", engine, mid)
                dest.write_text(json.dumps(dict(id=mid, name='K8 ccNC '+part, version=versions[engine])))
    (fixtures/'ngcore/lib').mkdir()
    (fixtures/'ngcore/lib/libdvm_ngcore.so').touch()
    (fixtures/'hmgapid').touch()
    subprocess.run(['javac','-encoding','UTF-8','-source','8','-target','8','-bootclasspath',android,
                    '-d',work,*sources],check=True)
    subprocess.run(['java','-cp',bt/'lib/d8.jar','com.android.tools.r8.D8','--min-api','19',
                    '--lib',android,'--output',fixtures/'test.jar',*work.rglob('*.class')],check=True)
    try:
        subprocess.run(adb+['push',fixtures,prefix],check=True)
        for engine in ['hmgapi', 'ngcore']:
            if engine == 'ngcore':
                subprocess.run(adb+['shell','rm',prefix+'/hmgapid'],check=True)
            log = subprocess.check_output(adb+['shell','CLASSPATH=/system/framework/android.test.runner.jar:'+prefix+'/test.jar'
                    ' app_process /system/bin io.github.k8home.ExtensionTest '+prefix+'/'+engine+'/public/state.json '+versions[engine]],
                    timeout=30)
            print(engine, versions[engine], log.decode('utf8','replace'))
            if b'K8_EXTENSION_STATE_OK' not in log or b'K8_EXTENSION_HOOKS_OK' not in log:
                raise SystemExit('extension state failed')
    finally:
        subprocess.run(adb+['shell','rm','-r',prefix],check=True)
