"""블루투스↔와이파이를 N번 오가며 홈의 미디어 연결 서비스를 시험한다(에뮬레이터 전용, 화면에는 아무것도 안 뜬다).

python tools/emu_bridge_flip.py --serial emulator-5584 [--rounds 40]
기기에 깔린 홈 APK 안의 진짜 CarBridgeService 를 app_process 로 부른다(tools/bridge_flip). 블루투스는 로컬 소켓으로 대신한다.
"""
import argparse, os, subprocess, sys, tempfile
from pathlib import Path
import fake_r

ROOT = Path(__file__).resolve().parent.parent
SDK = Path(os.environ.get('ANDROID_SDK', Path.home() / '.local/share/android-sdk'))
JDK = Path(os.environ.get('JAVA_HOME', r'C:\Program Files\Eclipse Adoptium\jdk-17.0.21.10002-hotspot'))
SRC = ROOT / 'tools/bridge_flip/src/io/github/k8home/bridge/net/FlipTest.java'


def main():
    ap = argparse.ArgumentParser(); ap.add_argument('--serial', required=True); ap.add_argument('--rounds', type=int, default=40); ap.add_argument('--apk', help='설치하지 않고 이 홈 APK 로 시험'); ap.add_argument('--old', action='store_true', help='번호표를 모르는 예전 휴대폰')
    a = ap.parse_args()
    if not a.serial.startswith('emulator-'): sys.exit('에뮬레이터에서만 실행합니다')
    adb = lambda *c: subprocess.run([str(SDK / 'platform-tools/adb'), '-s', a.serial, *c], capture_output=True, env=dict(os.environ, MSYS_NO_PATHCONV='1')).stdout.decode('utf-8', 'replace').replace('\r', '')
    lib = SDK / 'platforms/android-19/android.jar'
    with tempfile.TemporaryDirectory() as t:
        t = Path(t); (t / 'c').mkdir(); (t / 'd').mkdir()
        subprocess.run([str(JDK / 'bin/javac'), '-encoding', 'UTF-8', '--release', '8', '-nowarn', '-Xlint:-options', '-implicit:none', '-cp', str(lib),
                        '-sourcepath', str(ROOT / 'src') + os.pathsep + str(ROOT / 'stubs') + os.pathsep + str(fake_r.write(ROOT, t / 'gen').parents[3]), '-d', str(t / 'c'), str(SRC)], check=True)
        subprocess.run([str(JDK / 'bin/java'), '-cp', str(SDK / 'build-tools/35.0.1/lib/d8.jar'), 'com.android.tools.r8.D8', '--min-api', '19', '--lib', str(lib),
                        '--output', str(t / 'd/flip.jar'), *map(str, (t / 'c').rglob('*.class'))], check=True, stderr=subprocess.DEVNULL)
        adb('push', str(t / 'd/flip.jar'), '/data/local/tmp/flip.jar')
    if a.apk: adb('push', a.apk, '/data/local/tmp/flip_home.apk')
    apk = '/data/local/tmp/flip_home.apk' if a.apk else adb('shell', 'pm path io.github.k8home').strip().split('package:')[-1].split('\n')[0]
    out = adb('shell', f'CLASSPATH={apk}:/data/local/tmp/flip.jar app_process / io.github.k8home.bridge.net.FlipTest {a.rounds}{" old" if a.old else ""}')
    print('\n'.join(l for l in out.splitlines() if 'linker' not in l)); sys.exit('FLIP_OK' not in out)


if __name__ == '__main__':
    sys.stdout.reconfigure(encoding='utf-8'); main()
