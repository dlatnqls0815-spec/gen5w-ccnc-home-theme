"""Android 4.4 시험용. 실제 공용 폴더 대신 에뮬레이터의 고유 임시 폴더만 사용한다."""
import argparse
import io
import os
from pathlib import Path
import re
import subprocess
import tempfile
import uuid
import zipfile


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--serial', required=True)
    parser.add_argument('--package', type=Path, required=True)
    args = parser.parse_args()
    if not re.fullmatch(r'emulator-\d+', args.serial):
        raise SystemExit('emulator required')
    sdk = Path(os.environ.get('ANDROID_SDK_ROOT', Path.home() / '.local/share/android-sdk'))
    adb = [str(sdk / 'platform-tools' / ('adb.exe' if os.name == 'nt' else 'adb')), '-s', args.serial]

    def shell(cmd):
        return subprocess.check_output(adb + ['shell', cmd], encoding='utf8').strip()

    if shell('getprop ro.kernel.qemu') != '1':
        raise SystemExit('emulator required')
    with zipfile.ZipFile(args.package) as usb:
        payload = usb.read(next(n for n in usb.namelist() if n.startswith('packages/k8home.install-')))
    with zipfile.ZipFile(io.BytesIO(payload)) as pkg:
        assert 'preuninstall=scripts/preuninstall.sh' in pkg.read('NEMESIS.data').decode().splitlines()
        hook = pkg.read('scripts/preuninstall.sh').decode()
    root = '/data/local/tmp/map-test-' + uuid.uuid4().hex
    assert hook.count('/sdcard') == 1
    hook = hook.replace('/sdcard', root).replace('am force-stop io.github.k8home', 'echo stop')
    with tempfile.TemporaryDirectory() as tmp:
        script = Path(tmp) / 'hook.sh'
        script.write_bytes(hook.encode())
        shell(f'mkdir -p {root}/K8Home/map2d')
        subprocess.run(adb + ['push', str(script), root + '/hook.sh'], check=True)
    folder = root + '/K8Home/map2d'
    try:
        shell(f'cd {folder} && echo data > k8map2d.pack && echo tmp > k8map2d.pack.tmp && echo keep > route-miss.log')
        for args, keep in [('install --update /tmp/uninstall.zip', True), ('uninstall other.app', True),
                           ('unknown', True), ('uninstall k8home.install', False),
                           ('uninstall --force k8home.install', False)]:
            if not keep:
                shell(f'cd {folder} && echo data > k8map2d.pack && echo tmp > k8map2d.pack.tmp')
            result = shell(f"sh -c 'sh {root}/hook.sh; echo rc=$?' nemesis {args}")
            files = shell(f'ls {folder}').split()
            assert 'rc=0' in result and 'route-miss.log' in files, (args, result, files)
            for filename in ['k8map2d.pack', 'k8map2d.pack.tmp']:
                assert (filename in files) == keep, (args, result, files)
            print(args, 'kept' if keep else 'removed')
    finally:
        shell(f'rm -f {folder}/route-miss.log {folder}/k8map2d.pack {folder}/k8map2d.pack.tmp {root}/hook.sh; '
              f'rmdir {folder} {root}/K8Home {root}')


if __name__ == '__main__':
    main()
