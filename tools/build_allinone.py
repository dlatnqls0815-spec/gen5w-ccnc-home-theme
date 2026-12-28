"""한방 설치 USB 묶음: 홈 테마 목록 + 분할 모듈 목록(+ 지도팩)을 NEMESIS.data 하나로 합친다.

NEMESIS.data 는 설치 목록 파일([nemesis] type=list, [package.N] 여러 개)이라, 두 USB 의 항목을
한 목록에 넣으면 Package Store › USB 에 둘 다 뜬다. 원래 묶음 안의 설치 파일(packages/*.zip)은
한 바이트도 바꾸지 않고 그대로 옮긴다. 차·기기에는 아무것도 보내지 않는다.

사용:
  python tools/build_allinone.py --home <Home-NEMESIS-USB.zip> [--split <Split-Optional-USB.zip>]
                                 [--map <Map2D-Korea-USB.zip>] [--parking <k8parking.bin>] --out <폴더>
"""
import argparse
import hashlib
import io
import re
import sys
import zipfile
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from build_nemesis import entry, check_no_drive_profile  # 같은 고정 시각·권한으로 묶는다

MAP_PATH = 'K8Home/map2d/k8map2d.pack'
# 1.0.135: 지도 자료(OpenStreetMap 가공 데이터베이스)를 나눠 줄 때 함께 두는 출처·라이선스 안내(ODbL 4.3·4.6).
MAP_LICENSE_PATH = 'K8Home/map2d/LICENSE-지도자료.txt'
PARKING_PATH = 'K8Home/map2d/k8parking.bin'
MAP_LICENSE = '''K8 ccNC 홈 테마 - 홈 2D 지도 자료 (k8map2d.pack)

이 지도 자료는 OpenStreetMap 데이터를 가공해 만들었습니다.
This map data is derived from OpenStreetMap data.

(c) OpenStreetMap contributors
https://www.openstreetmap.org/copyright

이 자료는 Open Database License(ODbL) 1.0 으로 제공됩니다.
This database is made available under the Open Database License (ODbL) 1.0:
https://opendatacommons.org/licenses/odbl/1-0/

원본: OpenStreetMap 대한민국 추출본, 바다: OSM water polygons (osmdata.openstreetmap.de).
만드는 방법: 테마 저장소 tools/map2d_build.py

주차장 자료(k8parking.bin): 공공데이터포털 '전국주차장정보표준데이터' 와 OpenStreetMap(ODbL 1.0)을 합쳐
만들었고 같은 ODbL 1.0 으로 제공됩니다. 만드는 방법: tools/parking_fetch.py, tools/parking_pack.py
'''

README = """K8 ccNC 홈 테마 한방 설치 USB ({version})
※ NEMESIS가 설치된 현대·기아 Gen5W 차량 전용입니다.

1) 이 폴더 안의 것을 모두 FAT32 USB "맨 바깥"에 그대로 두세요.
   (USB 를 열었을 때 NEMESIS.data, packages, K8Home 이 바로 보여야 합니다 — 폴더 안 폴더 금지)
   ※ 32GB 이하 FAT32 USB 권장 (64GB 이상은 Windows 기본 포맷에서 FAT32가 보이지 않습니다)
2) 차를 P 단에 두고 USB 를 꽂습니다.
3) NEMESIS → Package Store → USB 에서 `88_ccNC_Theme` 하나만 설치합니다.
   - HMG-API 1.0.2 이상이 있는 차는 분할 위젯 설치와 HMG 지도 확인까지 함께 합니다.
     처음 한 번은 1~2분 걸립니다. 끝날 때까지 시동을 끄지 마세요.
   - 원작 "분할화면 커스텀" 모듈이 있으면 그대로 둡니다. K8용으로 바꾸려면 HMG-API 앱에서 원작을
     제거한 뒤 테마를 다시 설치하세요.
4) [중요] 홈 2D 지도를 쓰실 분은 USB를 뽑지 말고 꽂아 둔 채로 시동을 껐다가(화면 완전 종료) 다시 켭니다.
5) 설정 › ccNC 테마 설정 › 홈·대기 화면 › 홈 카드 › "홈 지도 직접 그리기 (시험)" 를 켭니다.
   ★ "공용 저장 완료"가 나올 때까지 USB를 꽂아 두세요. 완료된 뒤에 USB를 빼면 됩니다.
   이후에는 테마만 업데이트해도 지도가 남습니다.
   이전 버전의 앱 내부 지도가 지워졌다면 이 USB를 꽂고 홈 지도 설정을 껐다 켜세요.
   NEMESIS에서 테마를 업데이트하면 지도가 유지됩니다. 테마를 제거하면 차량에 복사한 홈 지도도 삭제됩니다.
   APK만 삭제하면 공용 지도는 남습니다. 순정 내비 지도와 USB 원본은 그대로 유지됩니다.
   "공용 저장 실패"가 나오면 저장 공간과 쓰기 권한을 확인하세요. USB에서 읽는 중에는 빼지 마세요.

자세한 사진 설명서: https://github.com/dlatnqls0815-spec/gen5w-ccnc-home-theme/blob/main/docs/한방설치.md
"""


def read_list(zf, label):
    text = zf.read('NEMESIS.data').decode('utf-8')
    if not re.search(r'^type=list\s*$', text, re.M):
        raise SystemExit(f'{label}: NEMESIS.data 가 설치 목록(type=list)이 아님')
    packages = []
    for block in re.split(r'^\[package\.\d+\]\s*$', text, flags=re.M)[1:]:
        fields = {}
        for line in block.strip().splitlines():
            if '=' in line and not line.startswith('['):
                k, v = line.split('=', 1)
                fields[k.strip()] = v.strip()
        if 'path' not in fields or 'name' not in fields:
            raise SystemExit(f'{label}: path/name 없는 항목')
        packages.append(fields)
    if not packages:
        raise SystemExit(f'{label}: 설치 항목이 없음')
    return packages


def check_inner(raw, path):
    with zipfile.ZipFile(io.BytesIO(raw)) as inner:
        bad = inner.testzip()
        if bad:
            raise SystemExit(f'{path}: 깨진 파일 {bad}')
        if 'NEMESIS.data' not in inner.namelist():
            raise SystemExit(f'{path}: 안에 NEMESIS.data 없음')


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--home', required=True, type=Path)
    ap.add_argument('--split', type=Path, help='분할 모듈을 따로 한 줄 더 띄울 때만(1.0.155~ 는 테마 안에 들어 있다)')
    ap.add_argument('--map', type=Path)
    ap.add_argument('--parking', type=Path, help='주차장 자료 k8parking.bin(1.0.144~)')
    ap.add_argument('--out', required=True, type=Path)
    a = ap.parse_args()

    # 줄바꿈이 LF 면 윈도우에서 실행되지 않는다(v1.0.151 에 그렇게 올라간 적이 있다)
    bat = (Path(__file__).resolve().parent / 'usb_oneshot/Make-K8-USB.bat').read_bytes()
    if bat.count(b'\n') != bat.count(b'\r\n'):
        raise SystemExit('Make-K8-USB.bat 의 줄바꿈이 CRLF 가 아님')

    m = re.search(r'NEMESIS-(\d+\.\d+\.\d+)-USB', a.home.name)
    version = m.group(1) if m else 'test'
    rows = ['[nemesis]', 'version=1.1', 'type=list', '']
    files = []  # (path, bytes)
    seen = set()
    n = 0
    for src, label in ((a.home, '홈 테마'), (a.split, '분할 모듈')):  # 테마가 먼저(분할은 테마에 기댐)
        if src is None:
            continue
        with zipfile.ZipFile(src) as zf:
            for pkg in read_list(zf, label):
                path = pkg['path']
                if path in seen:
                    raise SystemExit(f'같은 경로가 두 번: {path}')
                seen.add(path)
                raw = zf.read(path)
                check_inner(raw, path)
                check_no_drive_profile(raw, path)
                if label == '홈 테마' and not a.split and 'hmg/split.zip' not in zipfile.ZipFile(io.BytesIO(raw)).namelist():
                    raise SystemExit('테마 묶음에 HMG 분할 모듈이 없음: build_nemesis.py --split 으로 다시 만들 것')
                files.append((path, raw))
                rows.append(f'[package.{n}]')
                rows += [f'{k}={v}' for k, v in pkg.items()]  # 원래 칸 그대로(이름·설명 유지)
                rows.append('')
                n += 1
    data = '\n'.join(rows)

    map_raw = None
    if a.map:
        with zipfile.ZipFile(a.map) as mz:
            map_raw = mz.read(MAP_PATH)

    a.out.mkdir(parents=True, exist_ok=True)
    name = f'Gen5W-ccNC-AllInOne-NEMESIS-{version}-USB.zip'
    target = a.out / name
    with zipfile.ZipFile(target, 'w', allowZip64=True) as z:
        z.writestr(entry('NEMESIS.data'), data)
        for path, raw in files:
            z.writestr(entry(path, compress=zipfile.ZIP_STORED), raw)
        if map_raw is not None:
            z.writestr(entry(MAP_PATH), map_raw)
            if a.parking:
                z.writestr(entry(PARKING_PATH), a.parking.read_bytes())
            z.writestr(entry(MAP_LICENSE_PATH), MAP_LICENSE.encode('utf-8-sig'))
        z.writestr(entry('먼저 읽어 주세요.txt'), README.format(version=version).encode('utf-8-sig'))

    with zipfile.ZipFile(target) as z:  # 다시 열어 검사
        if z.testzip():
            raise SystemExit('묶음이 깨짐')
        if read_list(z, '한방 묶음') != [dict(r) for r in _parse(data)]:
            raise SystemExit('목록 다시 읽기 불일치')
    digest = hashlib.sha256(target.read_bytes()).hexdigest()
    print(data)
    print(f'{target}  {target.stat().st_size} B  sha256 {digest}')


def _parse(data):
    class Z:
        def read(self, _):
            return data.encode('utf-8')
    return read_list(Z(), '목록')


if __name__ == '__main__':
    main()
