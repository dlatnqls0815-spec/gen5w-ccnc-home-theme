"""KitKat state transitions using real packaged descriptors and isolated fixtures."""
from pathlib import Path
import subprocess
import tempfile
from zipfile import ZipFile
from build import ANDROID, BT, HERE, OUT, PACK_VERSION, SDK

import os
adb = [SDK/'platform-tools/adb.exe', '-s', os.environ.get('K8_EMU', 'emulator-5580')]
if subprocess.check_output(adb+['shell','getprop','ro.hardware']).strip() not in (b'goldfish',b'ranchu'):
    raise SystemExit('emulator required')
src = HERE.parents[1]/'src/io/github/k8home'
with tempfile.TemporaryDirectory() as tmp:
    work = Path(tmp)
    prefix = '/data/local/tmp/k8-' + work.name + '-'
    code = (src/'SplitExtension.java').read_text(encoding='utf8')
    code = code.replace('/data/hmgapi/public/state.json',prefix+'state')
    code = code.replace('"/data/hmgapi/mods/" + id + "/mod.json"', '"'+prefix+'" + id')
    assert '/data/hmgapi' not in code
    (work/'SplitExtension.java').write_text(code,encoding='utf8')
    live = work/'hmgapi/hook/Live$1.java'
    live.parent.mkdir(parents=True)
    live.write_text('package hmgapi.hook; public class Live$1 extends android.content.BroadcastReceiver {'
                    ' public void onReceive(android.content.Context c, android.content.Intent i) { } }', encoding='utf8')
    subprocess.run(['javac','-encoding','UTF-8','-source','8','-target','8','-bootclasspath',ANDROID,
                    '-d',work,work/'SplitExtension.java',src/'ThemePrefs.java',HERE/'ExtensionTest.java',live],check=True)
    subprocess.run(['java','-cp',BT/'lib/d8.jar','com.android.tools.r8.D8','--min-api','19',
                    '--lib',ANDROID,'--output',work/'test.jar',*work.rglob('*.class')],check=True)
    files = ['test.jar']
    for part, mid in [('theme','blackr-ccnc-theme-for-5w'),('widgets','custom-split-main')]:
        with ZipFile(OUT/(part+'-bench.zip')) as pkg:
            (work/mid).write_bytes(pkg.read('mod.json'))
        files.append(mid)
    try:
        for name in files:
            subprocess.run(adb+['push',work/name,prefix+name],check=True)
        # app_process: 1.0.142 부터 SplitExtension 이 Handler 를 써서 맨 dalvikvm 으로는 못 돈다
        log = subprocess.check_output(adb+['shell','CLASSPATH=/system/framework/android.test.runner.jar:'+prefix+'test.jar'
                ' app_process /system/bin io.github.k8home.ExtensionTest '+prefix+'state '+PACK_VERSION])
        print(log.decode('utf8','replace'))
        if b'K8_EXTENSION_STATE_OK' not in log or b'K8_EXTENSION_HOOKS_OK' not in log:
            raise SystemExit('extension state failed')
    finally:
        for name in files+['state']:
            subprocess.run(adb+['shell','rm','-f',prefix+name],check=True)
