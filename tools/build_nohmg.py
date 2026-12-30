"""Refresh only the home in the verified 1.0.232 NoHMG release. Never run installers."""
import argparse
import hashlib
import io
import zipfile
from pathlib import Path

from build_allinone import check_inner, read_list
from build_nemesis import (HOME_PACKAGE_VERSION, HOME_VERSION_CODE, HOME_APP_ID,
                           check_no_drive_profile, entry, read_apk_version)

BASE_SHA = "85892574b38d5eb75db9d75d2c00e9355fdfe7c4edcd581d3a8ece01f5d2dc26"


def build(base, home, out):
    raw = base.read_bytes()
    if hashlib.sha256(raw).hexdigest() != BASE_SHA:
        raise SystemExit("원본 1.0.232 NoHMG SHA-256 불일치")
    version = HOME_PACKAGE_VERSION
    with zipfile.ZipFile(io.BytesIO(raw)) as old, zipfile.ZipFile(home) as new:
        original, engine = read_list(old, "NoHMG")
        theme, = read_list(new, "Home")
        if theme['path'] != f'packages/k8home.install-{version}.zip' or theme['name'] != original['name']:
            raise SystemExit("홈 패키지 이름이나 버전 불일치")
        payload = new.read(theme['path'])
        module = old.read(engine['path'])
        manifest = old.read('NEMESIS.data').replace(original['path'].encode(), theme['path'].encode())
    for item, data in [(theme, payload), (engine, module)]:
        check_inner(data, item['path'])
        check_no_drive_profile(data, item['path'])
    with zipfile.ZipFile(io.BytesIO(payload)) as app:
        if any(n.startswith('hmg/') or n.endswith('/hmg_split.sh') for n in app.namelist()):
            raise SystemExit("HMG 포함 홈은 NoHMG 묶음에 사용할 수 없습니다")
        apk = io.BytesIO(app.read('app/k8-home.apk'))
        if read_apk_version(apk) != (version, HOME_VERSION_CODE, HOME_APP_ID):
            raise SystemExit("홈 APK 버전 불일치")
        if f'package-version={version}' not in app.read('NEMESIS.data').decode().splitlines():
            raise SystemExit("홈 설치 정보 불일치")
    out.mkdir(parents=True, exist_ok=True)
    path = out / f'Gen5W-ccNC-AllInOne-NoHMG-{version}-USB.zip'
    with zipfile.ZipFile(path, 'w', allowZip64=False) as z:
        z.writestr(entry('NEMESIS.data'), manifest)
        for item, data in [(theme, payload), (engine, module)]:
            z.writestr(entry(item['path'], compress=zipfile.ZIP_STORED), data)
    with zipfile.ZipFile(path) as z:
        if (z.testzip() or read_list(z, 'NoHMG') != [dict(original, path=theme['path']), engine]
                or z.read(engine['path']) != module or z.read(theme['path']) != payload):
            raise SystemExit('통합 묶음 검증 실패')
    print(path, hashlib.sha256(path.read_bytes()).hexdigest())


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    for flag in ['base', 'home', 'out']:
        parser.add_argument('--' + flag, required=True, type=Path)
    build(**vars(parser.parse_args()))
