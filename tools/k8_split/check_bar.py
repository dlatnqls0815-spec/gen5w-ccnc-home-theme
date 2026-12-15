"""KitKat emulator only. Run layout math without registering a mod or starting a vehicle app."""
from pathlib import Path
import subprocess
import tempfile
import zipfile

here = Path(__file__).resolve().parent
sdk = Path.home()/'.local/share/android-sdk'
jar = sdk/'platforms/android-19/android.jar'
adb = [sdk/'platform-tools/adb.exe','-s','emulator-5580']
if subprocess.check_output(adb+['shell','getprop','ro.hardware']).strip() not in (b'goldfish',b'ranchu'):
    raise SystemExit('emulator required')
with tempfile.TemporaryDirectory() as tmp:
    work = Path(tmp)
    with zipfile.ZipFile(here.parents[1]/'private/k8-overlay-bench/theme-bench.zip') as z:
        (work/'layout.jar').write_bytes(z.read('hooks.jar'))
    subprocess.run(['javac','-source','8','-target','8','-bootclasspath',jar,'-d',work,here/'BarTest.java'],check=True)
    subprocess.run(['java','-cp',sdk/'build-tools/35.0.1/lib/d8.jar','com.android.tools.r8.D8','--min-api','19',
                    '--lib',jar,'--output',work/'test.jar',*work.rglob('*.class')],check=True)
    paths=[]
    try:
        for name in ('test.jar','layout.jar'):
            target='/data/local/tmp/k8-1444-'+name
            subprocess.run(adb+['push',work/name,target],check=True)
            paths.append(target)
        log=subprocess.check_output(adb+['shell','dalvikvm','-cp',':'.join(paths),'dev.neev.ccnc_media.BarTest'])
        print(log.decode('utf8','replace'))
        if b'K8_BAR_OK' not in log:
            raise SystemExit('bar layout failed')
    finally:
        for path in paths:
            subprocess.run(adb+['shell','rm',path],check=True)
