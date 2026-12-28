"""Emulator lab APK: the K8 split module classes (tools/k8_split) + stand-ins of the stock apps.

Never shipped. Two lab-only patches, both trust checks the one-process lab cannot pass:
  - the K8 home provider URI -> the lab provider (no caller checks),
  - StockNoticeRelay.splitCaller also accepts the lab's own uid (car: split runs as system uid 1000).
"""
import os, re, shutil, subprocess, sys, tempfile, zipfile
from pathlib import Path

HERE = Path(__file__).resolve().parent
SPLIT = HERE.parent
ROOT = SPLIT.parent.parent
SDK = Path(os.environ.get('ANDROID_SDK', Path.home() / '.local/share/android-sdk'))
JDK = Path(os.environ.get('JAVA_HOME', r'C:\Program Files\Eclipse Adoptium\jdk-17.0.21.10002-hotspot'))
BT = SDK / 'build-tools' / '35.0.1'
ANDROID = SDK / 'platforms' / 'android-19' / 'android.jar'
EXE = '.exe' if os.name == 'nt' else ''

def run(*a):
    subprocess.run([str(x) for x in a], check=True)

def patch(text, name):
    text = text.replace('content://io.github.k8home.callhost', 'content://io.github.k8lab.callhost')
    if name == 'StockNoticeRelay.java':
        a = 'if(uid!=Process.SYSTEM_UID || pid<0)return false;'
        assert text.count(a) == 1
        text = text.replace(a, 'if(uid==Process.myUid())return true;' + a)
    return text

def main(out):
    with tempfile.TemporaryDirectory(prefix='k8-lab-') as t:
        t = Path(t); src = t / 'src'; cls = t / 'classes'; cls.mkdir()
        shutil.copytree(HERE / 'src', src)
        mod = src / 'kr/blackr/split/hook'; mod.mkdir(parents=True)
        files = sorted(Path(os.environ.get('K8_NOTICE', SPLIT / 'notice')).glob('*.java')) + [SPLIT / 'VoiceSkin.java', SPLIT / 'VoiceSceneGate.java', SPLIT / 'K8PopupGuard.java']
        for f in files:
            (mod / f.name).write_text(patch(f.read_text(encoding='utf-8'), f.name), encoding='utf-8')
        run(JDK / 'bin' / ('javac' + EXE), '-encoding', 'UTF-8', '--release', '8', '-nowarn', '-cp', ANDROID, '-d', cls, *sorted(src.rglob('*.java')))
        jar = t / 'classes.jar'
        with zipfile.ZipFile(jar, 'w') as z:
            for c in sorted(cls.rglob('*.class')): z.write(c, c.relative_to(cls).as_posix())
        run(JDK / 'bin' / ('java' + EXE), '-cp', BT / 'lib/d8.jar', 'com.android.tools.r8.D8', '--min-api', '19', '--lib', ANDROID, '--output', t, jar)
        unsigned = t / 'unsigned.apk'
        run(BT / ('aapt2' + EXE), 'link', '-o', unsigned, '--manifest', HERE / 'AndroidManifest.xml', '-I', ANDROID)
        with zipfile.ZipFile(unsigned, 'a') as z: z.write(t / 'classes.dex', 'classes.dex')
        aligned = t / 'aligned.apk'
        run(BT / ('zipalign' + EXE), '-f', '4', unsigned, aligned)
        key = ROOT / '.build' / 'k8-lab.p12'
        key.parent.mkdir(exist_ok=True)
        if not key.exists():
            run(JDK / 'bin' / ('keytool' + EXE), '-genkeypair', '-noprompt', '-storetype', 'PKCS12', '-keystore', key, '-storepass', 'android',
                '-alias', 'k8lab', '-dname', 'CN=K8 Lab', '-keyalg', 'RSA', '-keysize', '2048', '-validity', '10000')
        Path(out).parent.mkdir(parents=True, exist_ok=True)
        run(JDK / 'bin' / ('java' + EXE), '-jar', BT / 'lib/apksigner.jar', 'sign', '--ks', key, '--ks-key-alias', 'k8lab',
            '--ks-pass', 'pass:android', '--out', out, aligned)
        print('lab apk', out)

if __name__ == '__main__':
    main(sys.argv[1] if len(sys.argv) > 1 else str(ROOT / 'build' / 'k8-lab.apk'))
