"""Create a separate optional NEMESIS list. Never modify the home USB or contact a device."""
import hashlib
import io
import json
from pathlib import Path
import subprocess
import sys
import tempfile
from zipfile import ZipFile, ZIP_STORED

from build import HMG, OUT, PACK_VERSION, PRIVATE

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from build_nemesis import HOME_PACKAGE_VERSION, HOME_VERSION_CODE, HOME_PACKAGE_ID, entry

DEST = PRIVATE / f'k8-{HOME_PACKAGE_VERSION}-pc'
HOME = f'Gen5W-ccNC-Home-NEMESIS-{HOME_PACKAGE_VERSION}-USB.zip'
EXTRA = f'Gen5W-ccNC-Split-Optional-NEMESIS-{PACK_VERSION}-USB.zip'
TEMPLATE = HMG / 'install/nemesis'
PARTS = ('widgets',)


def wrap(part, temp):
    raw = (OUT / (part + '-bench.zip')).read_bytes()
    with ZipFile(io.BytesIO(raw)) as mod:
        descriptor = temp / 'mod.json'
        descriptor.write_bytes(mod.read('mod.json'))
        meta = json.loads(descriptor.read_bytes())
    if meta['version'] != PACK_VERSION or not meta['name'].startswith('K8 ccNC '):
        raise ValueError('Rebuild the K8 widget module first')
    package_id = 'hmgapi.' + meta['id']
    needs = f'hmgapi@{meta["hmgapi"]},{HOME_PACKAGE_ID}@>={HOME_PACKAGE_VERSION}'
    deps = subprocess.check_output([sys.executable, HMG/'tools/nemesis-meta.py', 'depends',
                                    package_id, needs, '--mod', descriptor], cwd=HMG, text=True).strip()
    label = meta['name']
    values = dict(PACKAGE_ID=package_id, NAME=label, PACKAGE_VERSION=PACK_VERSION,
                  SHORT_DESC=label + ' (HMG-API)', OS='any', DEPENDS=deps,
                  DETAILED_DESC=label + ' · K8 PC 시험본 · HMG-API 1.0.2 이상 필요')
    data = (TEMPLATE/'mod/NEMESIS.data.in').read_text(encoding='utf8')
    for name, value in values.items():
        data = data.replace('@' + name + '@', value)
    buffer = io.BytesIO()
    with ZipFile(buffer, 'w', allowZip64=False) as z:
        z.writestr(entry('NEMESIS.data'), data)
        z.writestr(entry('mod/id'), meta['id'] + '\n')
        z.writestr(entry('mod/package.zip', compress=ZIP_STORED), raw)
        for name in ('bin/open.sh', 'scripts/preinstall.sh', 'scripts/postinstall.sh', 'scripts/preuninstall.sh'):
            src = TEMPLATE if name.startswith('bin/') else TEMPLATE/'mod'
            z.writestr(entry(name, 0o755), (src/name).read_text(encoding='utf8'))
    return f'packages/{package_id}-{PACK_VERSION}.zip', label, buffer.getvalue()


def main():
    home = (OUT/'home'/HOME).read_bytes()
    extra = io.BytesIO()
    rows = ['[nemesis]', 'version=1.1', 'type=list', '']
    with tempfile.TemporaryDirectory() as tmp, ZipFile(extra, 'w', allowZip64=False) as z:
        for i, part in enumerate(PARTS):
            path, label, package = wrap(part, Path(tmp))
            rows += [f'[package.{i}]', f'path={path}', f'name={i+1}. {label}',
                     'short-desc=K8 optional extension (HMG-API 1.0.2+)', '']
            z.writestr(entry(path, compress=ZIP_STORED), package)
        z.writestr(entry('NEMESIS.data'), '\n'.join(rows))
    DEST.mkdir(exist_ok=True)
    hashes = []
    for name, data in ((HOME, home), (EXTRA, extra.getvalue())):
        (DEST/name).write_bytes(data)
        hashes.append(hashlib.sha256(data).hexdigest() + '  ' + name)
    (DEST/'SHA256SUMS.txt').write_text('\n'.join(hashes) + '\n', encoding='ascii')
    (DEST/'시험본 안내.txt').write_text(f"""K8 ccNC {HOME_PACKAGE_VERSION} · PC 검사용
차량 설치와 공개 배포는 보류합니다. 분할 위젯 설정 앱은 원본과 서명이 달라 덮어쓸 수 없습니다.
기존 설정 앱이 있으면 설치를 중단하세요. 앱 삭제 시 위젯 설정이 사라지므로 별도 백업과 승인 후 이전해야 합니다.

{HOME}
기본 테마입니다. 네메시스용 홈과 도우미가 들어 있습니다. HMG-API 없이 사용할 수 있습니다.

{EXTRA}
선택 확장팩입니다. 기본 테마와 HMG-API 1.0.2 이상이 필요합니다. HMG-API 본체는 포함하지 않습니다.
두 USB 파일은 각각 NEMESIS.data를 사용하므로 한 USB에 섞어 풀지 마세요.
분할 위젯만 포함합니다. 홈 테마의 하단바를 그대로 사용합니다.
기존 Blackr 하단바가 켜져 있으면 이 구성과 다릅니다. 차량 적용은 보류하세요.
테마 설정의 분할 화면 탭에서 분할 위젯 설정을 엽니다.
차량에서 설치·제거, 지도, 터치, 시동 후 복원, 후진 화면은 검증하지 않았습니다.

원본 https://github.com/b-lack-kr/ccnc-theme-for-5w
https://github.com/neev-c5g/custom-split-widgets-5w
https://github.com/Open-HMG/HMG-API
""", encoding='utf-8-sig')
    print(DEST)


if __name__ == '__main__':
    main()
