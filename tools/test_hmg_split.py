"""테마에 실린 HMG 분할 자동 설치(nemesis/scripts/hmg_split.sh) 시험. 차·기기에는 접속하지 않는다.

가짜 차 폴더에서 네메시스가 부르는 순서대로 postinstall/preuninstall 을 돌린다. 모듈 설치·적용·제거는
진짜 HMG-API 엔진(자바)을 PC 에서 그대로 쓰고, 차 파일이 있어야 하는 지도 명령만 흉내 낸다.

  python tools/test_hmg_split.py --hmg <HMG-API 소스> --split <분할 모듈 zip> [--sh <sh>]
"""
import argparse
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
import zipfile
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SCRIPTS = ROOT / 'nemesis' / 'scripts'
ID = 'custom-split-main'

HMGAPID = r'''#!/bin/sh
echo "$*" >> "$T/calls"
case $1 in
    ping|daemon|boot) [ -f "$T/ping-fails" ] && exit 1; exit 0 ;;
    sh)
        shift
        case "$1" in
            *"hmgapi.engine.Engine firmware-reset"*)
                HMGAPI_ROOT="$RW" HMGAPI_HOST=1 HMGAPI_PRODUCT="$PRODUCT" HMGAPI_LOCK_WAIT=5 exec java -Xshare:auto -cp "$CLASSES" hmgapi.engine.Engine firmware-reset ;;
            *) echo "hmgapid stub sh: $1"; exit 2 ;;
        esac ;;
    engine) shift ;;
    *) exit 2 ;;
esac
# Mirror real hmgapid.c ENGINE_OPS[] allowlist (notably, "firmware-reset" is NOT allowed via `hmgapid engine`!)
case $1 in
    plan|apply|keep|restore|status|recover|install|remove|nemesis-sync|map|map-car|verify-map|report|problem|usb-scan|update-hmgapi|apps|probe) ;;
    *) echo "usage: engine plan | apply | keep | restore | status | recover | install | remove | ..."; exit 2 ;;
esac
case $1 in
    map)
        s=$(cat "$T/map")
        case $s in
            on)   echo "hook map: probed for GL3HEV (kor 260902, mapped on this car), hooks on (map checked on this car (not yet marked verified))" ;;
            none) echo "hook map: none, hooks off (no hook map for this car)" ;;
            mismatch) echo "hook map: mismatch for K5 (kor 260902), hooks off (framework differs)" ;;
            *)    echo "hook map: mapped for K5, Sorento (kor 260902), hooks off (isn't checked on a car yet: run \`hmgapid engine verify-map\`)" ;;
        esac; exit 0 ;;
    map-car) echo mapped > "$T/map"; echo "written: this car's own map"; exit 0 ;;
    verify-map)
        case $(cat "$T/map") in none|mismatch) echo "can't check"; exit 5 ;; esac
        [ -f "$T/verify-fails" ] && { echo "the map doesn't fit this car; hooks stay off"; exit 1; }
        echo on > "$T/map"; echo "map checked on this car"; exit 0 ;;
    apply) [ -f "$T/apply-fails" ] && { echo "plan has problems: nothing changed"; exit 1; } ;;
    remove) [ -f "$T/remove-fails" ] && { echo "remove failed (simulated)"; exit 1; } ;;
    install) p=$2; command -v cygpath >/dev/null && p=$(cygpath -m "$2"); shift 2; set -- install "$p" "$@" ;;
esac
if [ -f "$T/cut-$1" ]; then   # 시동 꺼짐 흉내: 부른 스크립트까지 한꺼번에 끊는다(install 은 $(...) 안이라 한 단계 위)
    rm -f "$T/cut-$1"
    up=$PPID
    [ "$1" = install ] && up="$(cat /proc/$PPID/ppid 2>/dev/null || { read -r a b c d e < /proc/$PPID/stat; echo $d; }) $up"
    kill -9 $up; exit 9
fi
HMGAPI_ROOT="$RW" HMGAPI_HOST=1 HMGAPI_PRODUCT="$PRODUCT" HMGAPI_LOCK_WAIT=5 exec java -Xshare:auto -cp "$CLASSES" hmgapi.engine.Engine "$@"
'''


class Car:
    """가짜 차 한 대."""

    def __init__(self, env, base, name, map_state='none', product='GL3HEV.KOR.0000.V039.001.260902', hmg=True, size='1920x720'):
        self.env, self.t = env, base / name
        self.root = self.t / 'root'
        for d in ('system/bin', 'data/hmgapi/mods', 'data/hmgapi/settings', 'data/nemesis/logs', 'sdcard'):
            (self.root / d).mkdir(parents=True)
        (self.root / 'system/build.prop').write_bytes(f'ro.build.product={product}\n'.encode())
        self.product = product
        if hmg:
            self.write(self.root / 'system/bin/hmgapid', HMGAPID)
            (self.root / 'data/hmgapi/uninstall.sh').write_bytes(b'')
        (self.t / 'map').write_bytes(map_state.encode())
        (self.t / 'calls').write_bytes(b'')
        bin_ = self.t / 'bin'
        bin_.mkdir()
        self.write(bin_ / 'getprop', '#!/bin/sh\ncase $1 in sys.boot_completed) echo 1 ;; ro.build.product) echo "$PRODUCT" ;; esac\n')
        self.write(bin_ / 'wm', f'#!/bin/sh\necho "Physical size: {size}"\n')
        self.write(bin_ / 'am', '#!/bin/sh\ncase "$*" in *TOAST_MESSAGE*) echo "$6" >> "$T/toasts" ;; esac\n')
        self.write(bin_ / 'nemesis', '#!/bin/sh\nexit 0\n')
        self.pkg = self.t / 'package'

    @staticmethod
    def write(path, text):
        path.write_bytes(text.encode())
        path.chmod(0o755)

    def _run(self, script, command='nemesis install x'):
        env = dict(os.environ, ROOT=self.posix(self.root), RW=self.root.as_posix(), T=self.posix(self.t), PRODUCT=self.product,
                   CLASSES=self.env.classes.as_posix(), PATH=str(self.t / 'bin') + os.pathsep + self.env.path)
        (self.t / 'calls').write_bytes(b'')
        (self.t / 'toasts').write_bytes(b'')
        r = subprocess.run([self.env.sh, script, *command.split()[2:]], cwd=self.pkg, env=env, stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
        self.out = r.stdout.decode('utf8', 'replace')
        self.calls = [c for c in (self.t / 'calls').read_text(encoding='utf8').splitlines() if c not in ('ping', 'daemon', 'boot')]
        self.toast = (self.t / 'toasts').read_text(encoding='utf8').strip()
        return r.returncode

    def posix(self, p):
        if os.name != 'nt':
            return str(p)
        s = p.as_posix()
        return '/' + s[0].lower() + s[2:]

    def install(self, split, theme=None):
        """네메시스가 새 묶음 폴더를 놓고 postinstall 을 부르는 단계."""
        shutil.rmtree(self.pkg, ignore_errors=True)
        (self.pkg / 'scripts').mkdir(parents=True)
        (self.pkg / 'hmg').mkdir()
        shutil.copy(SCRIPTS / 'hmg_split.sh', self.pkg / 'scripts')
        shutil.copy(SCRIPTS / 'preuninstall.sh', self.pkg / 'scripts')
        post = (SCRIPTS / 'postinstall.sh').read_text(encoding='utf8')
        assert post.count('/data/nemesis/logs/k8home.keys') == 1
        post = post.replace('/data/nemesis/logs/k8home.keys', self.posix(self.root) + '/data/nemesis/logs/k8home.keys')
        self.write(self.pkg / 'scripts/postinstall.sh', post)
        if theme:
            self.write(self.pkg / 'NEMESIS.data', f'package-id=k8home.install\npackage-version={theme}\n')
        if split:
            shutil.copy(split, self.pkg / 'hmg/split.zip')
            (self.pkg / 'hmg/version').write_text(json.loads(zipfile.ZipFile(split).read('mod.json'))['version'] + '\n', newline='\n')
        return self._run('scripts/postinstall.sh')

    def uninstall(self):
        return self._run('scripts/hmg_split.sh', 'nemesis x uninstall')

    def preuninstall(self, caller_args=('uninstall', 'k8home.install'), stage=False):
        """네메시스가 preuninstall.sh 를 부르는 단계(부모 cmdline·스테이지 포함)."""
        st_dir = self.root / 'data/local/tmp/nemesis/stage/k8home.install'
        shutil.rmtree(st_dir, ignore_errors=True)
        if stage:
            st_dir.mkdir(parents=True, exist_ok=True)
            (st_dir / 'NEMESIS.data').write_bytes(b'[nemesis]\nid=k8home.install\n')
        env = dict(os.environ, ROOT=self.posix(self.root), RW=self.root.as_posix(), T=self.posix(self.t), PRODUCT=self.product,
                   CLASSES=self.env.classes.as_posix(), PATH=str(self.t / 'bin') + os.pathsep + self.env.path)
        (self.t / 'calls').write_bytes(b'')
        (self.t / 'toasts').write_bytes(b'')
        # Parent shell holds caller_args in /proc/$PPID/cmdline (just like nemesis / nemesisd).
        sh_cmd = self.posix(Path(self.env.sh))
        r = subprocess.run(
            [self.env.sh, '-c', f'"{sh_cmd}" scripts/preuninstall.sh; rc=$?; exit $rc', 'nemesis', *caller_args],
            cwd=self.pkg, env=env, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
        )
        self.out = r.stdout.decode('utf8', 'replace')
        self.calls = [c for c in (self.t / 'calls').read_text(encoding='utf8').splitlines() if c not in ('ping', 'daemon', 'boot')]
        self.toast = (self.t / 'toasts').read_text(encoding='utf8').strip()
        return r.returncode

    def mod(self):
        p = self.root / 'data/hmgapi/mods' / ID / 'mod.json'
        return json.loads(p.read_text(encoding='utf8'))['version'] if p.is_file() else None

    def map(self):
        return (self.t / 'map').read_text().strip()

    def mark(self):
        p = self.root / 'data/nemesis/logs/k8home.hmg-split'
        return p.read_text().strip() if p.is_file() else None


class Env:
    pass


def resign(env, src, out, key, version=None, name=None):
    """시험용 키로 다시 서명한 모듈(다른 버전·다른 제작자 흉내)."""
    work = out.with_suffix('')
    with zipfile.ZipFile(src) as z:
        z.extractall(work)
    shutil.rmtree(work / 'META-HMGAPI')
    meta = json.loads((work / 'mod.json').read_text(encoding='utf8'))
    meta['version'] = version or meta['version']
    meta['name'] = name or meta['name']
    (work / 'mod.json').write_text(json.dumps(meta, ensure_ascii=False, indent=2), encoding='utf8')
    subprocess.run(['java', '-cp', str(env.classes), 'hmgapi.engine.Signing', 'sign', str(work), str(key)], check=True, capture_output=True)
    with zipfile.ZipFile(out, 'w') as z:
        for f in sorted(p for p in work.rglob('*') if p.is_file()):
            z.write(f, f.relative_to(work).as_posix())
    return out


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--hmg', type=Path, required=True)
    ap.add_argument('--split', type=Path, required=True)
    ap.add_argument('--sh', default=shutil.which('dash') or shutil.which('sh') or r'C:\Program Files\Git\usr\bin\dash.exe')
    a = ap.parse_args()
    env = Env()
    env.sh = a.sh
    env.path = str(Path(a.sh).parent) + os.pathsep + os.environ['PATH']
    results = []

    def check(name, want, got):
        results.append((name, want == got, want, got))

    tmp = Path(tempfile.mkdtemp(prefix='k8hmg-'))
    try:
        env.classes = tmp / 'classes'
        env.classes.mkdir()
        shutil.copytree(a.hmg / 'core/runtime/java/hmgapi/engine', tmp / 'engine')
        if os.name == 'nt':   # 윈도우의 renameTo 는 있는 파일을 못 덮는다. 시험용 사본만 차(리눅스)처럼 덮어쓰게 한다
            for f in (tmp / 'engine').glob('*.java'):
                text = f.read_text(encoding='utf8')
                f.write_text(re.sub(r'\b(\w+)\.renameTo\(', r'WinMove.move(\1, ', text), encoding='utf8')
            (tmp / 'engine/WinMove.java').write_text(
                'package hmgapi.engine; import java.io.File; final class WinMove {'
                ' static boolean move(File a, File b) { if (b.isFile()) b.delete(); return a.renameTo(b); } }', encoding='utf8')
        src = sorted(str(p) for p in (tmp / 'engine').glob('*.java'))
        (tmp / 'src.txt').write_text('\n'.join('"' + s.replace('\\', '/') + '"' for s in src), encoding='utf8')
        subprocess.run(['javac', '--release', '8', '-Xlint:-options', '-nowarn', '-encoding', 'UTF-8', '-d', str(env.classes), f'@{tmp / "src.txt"}'], check=True, capture_output=True)
        for k in ('ours', 'other'):
            subprocess.run(['java', '-cp', str(env.classes), 'hmgapi.engine.Signing', 'keygen', str(tmp / (k + '.key'))], check=True, capture_output=True)
        real = a.split
        v = json.loads(zipfile.ZipFile(real).read('mod.json'))['version']
        v1 = resign(env, real, tmp / 'v1.zip', tmp / 'ours.key', '1.0.1')
        v2 = resign(env, real, tmp / 'v2.zip', tmp / 'ours.key', '1.0.2')
        orig = resign(env, real, tmp / 'orig.zip', tmp / 'other.key', '1.0.0', '분할화면 커스텀')
        P = (v, v1, v2, orig, real)
        jobs = [f for n, f in sorted(globals().items()) if n.startswith('case_')]
        with ThreadPoolExecutor(4) as pool:
            for f in [pool.submit(j, env, tmp, check, *P) for j in jobs]:
                f.result()
    finally:
        shutil.rmtree(tmp, ignore_errors=True)
    bad = [r for r in results if not r[1]]
    for name, ok, want, got in results:
        print(('ok    ' if ok else 'FAIL  ') + name + ('' if ok else f': {want!r} 이어야 하는데 {got!r}'))
    print(f'{len(results) - len(bad)}/{len(results)} 통과')
    sys.exit(1 if bad else 0)


READY = 'HMG 분할화면 준비가 끝났습니다. 시동을 껐다가 다시 켜 주세요.'


def case_k8_first(env, tmp, check, v, v1, v2, orig, real):
    c = Car(env, tmp, 'k8')   # K8(GL3): HMG-API 에 지도가 없는 차
    check('K8 첫 설치: 테마 설치 성공', 0, c.install(real))
    check('K8 첫 설치: 모듈이 들어감', v, c.mod())
    check('K8 첫 설치: 지도 만들고 확인', ['engine map', 'engine map-car --write', 'engine verify-map'], c.calls[-3:])
    check('K8 첫 설치: 훅 켜짐', 'on', c.map())
    check('K8 첫 설치: 안내', READY, c.toast)
    check('K8 첫 설치: 설치 기록', 'new ' + v, c.mark())
    check('강제 옵션을 쓰지 않음', False, any('--force' in x or '--any-car' in x or 'testing_maps' in x for x in c.calls))
    check('같은 버전으로 다시: 성공', 0, c.install(real))
    check('같은 버전으로 다시: 설치·지도 만들기 없음', ['engine map'], c.calls)
    check('테마 제거', 0, c.uninstall())
    check('테마 제거: 모듈도 빠짐', None, c.mod())
    check('테마 제거: 기록 지움', None, c.mark())
    check('제거 뒤 재설치', 0, c.install(real))
    check('제거 뒤 재설치: 다시 들어감', v, c.mod())


def case_shipped_map(env, tmp, check, v, v1, v2, orig, real):
    c = Car(env, tmp, 'k5', 'mapped', 'DL3.KOR.0000.V039.001.260902')
    check('지도 있는 차: 성공', 0, c.install(v1))
    check('지도 있는 차: 확인만 하고 만들지 않음', ['engine map', 'engine verify-map'], c.calls[-2:])
    check('업데이트: 성공', 0, c.install(v2))
    check('업데이트: 새 버전', '1.0.2', c.mod())
    check('업데이트: 지도는 다시 안 함', False, any('verify-map' in x or 'map-car' in x for x in c.calls))
    check('낮은 버전으로: 성공', 0, c.install(v1))
    check('낮은 버전으로: 모듈은 그대로', '1.0.2', c.mod())
    # 사용자가 HMG-API 앱에서 끔 → 업데이트해도 꺼진 채
    off = c.root / 'data/hmgapi/mods' / ID / '.disabled'
    off.write_bytes(b'')
    c.install(v2)
    check('직접 끈 모듈은 꺼진 채', True, off.exists())
    # 사용자가 HMG-API 앱에서 지움 → 테마 업데이트가 되살리지 않음
    shutil.rmtree(off.parent)
    c.root.joinpath('data/nemesis/logs/k8home.hmg-split').write_bytes(b'new 1.0.2 1.0.159')
    check('직접 지운 모듈: 테마는 성공', 0, c.install(v2, '1.0.160'))
    check('직접 지운 모듈: 되살리지 않음', (None, []), (c.mod(), c.calls))


def case_reinstall(env, tmp, check, v, v1, v2, orig, real):
    """1.0.155 제보: 분할만 지우고 테마를 오가며 덮어 설치하면 위젯이 말없이 빠졌다."""
    mods = 'data/hmgapi/mods/' + ID
    c = Car(env, tmp, 'again', 'on')
    c.install(v1, '1.0.158')
    check('설치 기록에 테마 버전', 'new 1.0.1 1.0.158', c.mark())
    c.install(v2, '1.0.159')
    check('테마 업데이트: 분할도 새 버전', ('1.0.2', 'new 1.0.2 1.0.159'), (c.mod(), c.mark()))
    shutil.rmtree(c.root / mods)
    check('분할만 지우고 같은 테마 다시 설치: 성공', 0, c.install(v2, '1.0.159'))
    check('분할만 지우고 같은 테마 다시 설치: 다시 들어감', ('1.0.2', 'new 1.0.2 1.0.159', READY), (c.mod(), c.mark(), c.toast))
    shutil.rmtree(c.root / mods)
    for theme in ('1.0.160', '1.0.161'):
        c.install(v2, theme)
        check(theme + ' 업데이트: 직접 지운 분할은 그대로 두고 알림', (None, [], True), (c.mod(), c.calls, '지우신 상태' in c.toast))
    c.uninstall()
    c.install(v2, '1.0.161')
    check('안내대로 테마를 지웠다 설치: 다시 들어감', '1.0.2', c.mod())
    log = c.root / 'data/nemesis/logs/k8home.keys/hmg-split.txt'
    check('진단 로그용 설치 결과가 남음', True, 'hooks on' in log.read_text(encoding='utf8'))
    for old in ('had 1.0.2', 'new 1.0.2'):   # 1.0.155~158 이 남긴 두 칸 기록
        c = Car(env, tmp, 'old-' + old[:3], 'on')
        (c.root / 'data/nemesis/logs/k8home.hmg-split').write_bytes(old.encode())
        c.install(v2, '1.0.159')
        check(f'1.0.155 기록({old[:3]})만 남은 차: 다시 들어감', ('1.0.2', 'new 1.0.2 1.0.159'), (c.mod(), c.mark()))


def case_original(env, tmp, check, v, v1, v2, orig, real):
    c = Car(env, tmp, 'other-car', 'on')
    shutil.copytree(orig.with_suffix(''), c.root / 'data/hmgapi/mods' / ID)
    check('원작 모듈: 테마는 성공', 0, c.install(real))
    check('원작 모듈: 그대로 둠', ('1.0.0', []), (c.mod(), c.calls))
    check('원작 모듈: 방법 안내', True, '원작을 제거한 뒤' in c.toast)
    c.uninstall()
    check('원작 모듈: 테마 제거해도 남음', '1.0.0', c.mod())


def case_had(env, tmp, check, v, v1, v2, orig, real):
    c = Car(env, tmp, 'had', 'on')   # 예전 방식(별도 분할 패키지)으로 이미 쓰던 차(우리 K8 모듈)
    shutil.copytree(v1.with_suffix(''), c.root / 'data/hmgapi/mods' / ID)
    check('이미 쓰던 차: 성공', 0, c.install(v2))
    check('이미 쓰던 차: 업데이트됨', ('1.0.2', 'had 1.0.2'), (c.mod(), c.mark()))
    check('이미 쓰던 차: 테마 제거 시 K8 분할도 함께 정리', (0, None, None), (c.uninstall(), c.mod(), c.mark()))


def case_skip(env, tmp, check, v, v1, v2, orig, real):
    c = Car(env, tmp, 'nohmg', hmg=False)
    check('HMG 없는 차: 성공, 아무 일 없음', (0, '', None), (c.install(real), c.toast, c.mod()))
    c = Car(env, tmp, 'eight', size='1280x720')
    check('8인치(1280x720): 성공, VoiceSkin 등 모듈 설치 허용', (0, v), (c.install(real), c.mod()))
    c = Car(env, tmp, 'small', size='800x480')
    check('미지원 해상도(800x480): 성공, HMG 를 건드리지 않음', (0, [], None), (c.install(real), c.calls, c.mod()))
    c = Car(env, tmp, 'nozip')
    check('분할을 안 실은 묶음: 아무 일 없음', (0, []), (c.install(None), c.calls))


def case_fail(env, tmp, check, v, v1, v2, orig, real):
    c = Car(env, tmp, 'v040', product='GL3HEV.KOR.0000.V040.001.261103')
    check('261103: 테마는 성공', 0, c.install(real))
    check('261103: 지도를 만들지 않고 훅 꺼진 채', ('none', False), (c.map(), any('map-car' in x for x in c.calls)))
    check('261103: 안내', True, '아직 지원하지 않아' in c.toast)
    for step in ('install', 'apply'):
        c = Car(env, tmp, 'cut-' + step)
        (c.t / f'cut-{step}').write_bytes(b'')
        c.install(real)
        check(f'{step} 중 시동 꺼짐: 끝나지 않은 표시', 'new -', c.mark())
        check(f'{step} 중 시동 꺼짐: 다음 설치가 마무리', (0, v, 'new ' + v, 'on'), (c.install(real), c.mod(), c.mark(), c.map()))
    c = Car(env, tmp, 'badmap')
    (c.t / 'verify-fails').write_bytes(b'')
    check('지도 확인 실패: 테마는 성공', 0, c.install(real))
    check('지도 확인 실패: 훅 꺼진 채, 안내', (False, True), (c.map() == 'on', '맞지 않아' in c.toast))
    c = Car(env, tmp, 'noapply', 'on')
    (c.t / 'apply-fails').write_bytes(b'')
    check('적용 실패: 테마는 성공', 0, c.install(real))
    check('적용 실패: 새 모듈은 되돌림', (None, None), (c.mod(), c.mark()))
    c = Car(env, tmp, 'broken', 'on')
    bad = tmp / 'bad.zip'
    with zipfile.ZipFile(v1) as i, zipfile.ZipFile(bad, 'w') as o:
        for n in i.namelist():
            o.writestr(n, i.read(n) + (b'x' if n == 'hooks.jar' else b''))
    check('변조된 모듈: 테마는 성공', 0, c.install(bad))
    check('변조된 모듈: 들어가지 않음', (None, None), (c.mod(), c.mark()))


def case_stale_journal(env, tmp, check, v, v1, v2, orig, real):
    """1.0.231: 이전 적용 중단/v040 펌웨어 업데이트 등으로 state/journal.json 이 남아 잠긴 차량 자동 복구."""
    # 1) recover 성공 경로: 정상 롤백 가능한 journal.json 이 남아 있을 때 설치 자동 해제·적용
    c = Car(env, tmp, 'j-recover', 'on')
    c.install(v1, '1.0.230')
    state_dir = c.root / 'data/hmgapi/state'
    state_dir.mkdir(parents=True, exist_ok=True)
    j = state_dir / 'journal.json'
    j.write_text('{"trial":false,"committed":false,"entries":[],"state":{"files":{},"settings":{}}}', encoding='utf8')
    check('저널 잠금(recover 가능) 업데이트: 테마 성공', 0, c.install(v2, '1.0.231'))
    check('저널 잠금(recover 가능): journal.json 제거', False, j.exists())
    check('저널 잠금(recover 가능): engine recover 호출', True, 'engine recover' in c.calls)
    check('저널 잠금(recover 가능): 새 분할 버전 설치', ('1.0.2', 'new 1.0.2 1.0.231'), (c.mod(), c.mark()))

    # 2) recover 실패 -> firmware-reset 폴백 경로 (v040 업데이트로 prev 백업이 깨진 상황 재현)
    c = Car(env, tmp, 'j-fwreset', 'on')
    c.install(v1, '1.0.230')
    state_dir = c.root / 'data/hmgapi/state'
    state_dir.mkdir(parents=True, exist_ok=True)
    j = state_dir / 'journal.json'
    j.write_text(
        '{"trial":false,"committed":false,"entries":[{"path":"/system/etc/missing.cfg","prev":"/nonexistent/prev_file","mode":"644"}],'
        '"state":{"files":{},"settings":{}}}',
        encoding='utf8',
    )
    check('저널 잠금(recover 실패→firmware-reset): 테마 성공', 0, c.install(v2, '1.0.231'))
    check('저널 잠금(firmware-reset): journal.json 제거', False, j.exists())
    check('저널 잠금(firmware-reset): recover 후 hmgapid sh firmware-reset 호출', True,
          'engine recover' in c.calls and any(x.startswith('sh ') and 'firmware-reset' in x for x in c.calls))
    check('저널 잠금(firmware-reset): 새 분할 버전 설치', ('1.0.2', 'new 1.0.2 1.0.231'), (c.mod(), c.mark()))

    # 2b) 삭제 시에도 recover 실패(깨진 prev) -> hmgapid sh firmware-reset 으로 journal.json 해제 후 모듈 삭제
    c = Car(env, tmp, 'j-fwreset-uninst', 'on')
    c.install(v2, '1.0.240')
    j = c.root / 'data/hmgapi/state/journal.json'
    j.parent.mkdir(parents=True, exist_ok=True)
    j.write_text(
        '{"trial":false,"committed":false,"entries":[{"path":"/system/etc/missing.cfg","prev":"/nonexistent/prev_file","mode":"644"}],'
        '"state":{"files":{},"settings":{}}}',
        encoding='utf8',
    )
    check('저널 잠금(recover 실패→삭제): 성공', 0, c.preuninstall(('uninstall', 'k8home.install')))
    check('저널 잠금(recover 실패→삭제): journal.json 제거 + 모듈 삭제', (False, None, None), (j.exists(), c.mod(), c.mark()))

    # 2c) trial apply 저널이 남아 있을 때는 engine keep 으로 해제 후 모듈 삭제
    c = Car(env, tmp, 'j-trial-uninst', 'on')
    c.install(v2, '1.0.240')
    j = c.root / 'data/hmgapi/state/journal.json'
    j.parent.mkdir(parents=True, exist_ok=True)
    j.write_text(
        '{"trial":true,"committed":true,"entries":[{"path":"/system/etc/missing.cfg","prev":"/nonexistent/prev_file","mode":"644"}],'
        '"state":{"files":{},"settings":{}}}',
        encoding='utf8',
    )
    check('저널 잠금(trial→keep→삭제): 성공', 0, c.preuninstall(('uninstall', 'k8home.install')))
    check('저널 잠금(trial→keep→삭제): engine keep + 모듈 삭제', (True, False, None),
          ('engine keep' in c.calls, j.exists(), c.mod()))

    # 3) 같은 버전 재설치 시 journal.json 만 남아 있을 때도 해제 + engine apply 재실행
    c = Car(env, tmp, 'j-samever', 'on')
    c.install(v2, '1.0.231')
    j = c.root / 'data/hmgapi/state/journal.json'
    j.parent.mkdir(parents=True, exist_ok=True)
    j.write_text('{"trial":false,"committed":false,"entries":[],"state":{"files":{},"settings":{}}}', encoding='utf8')
    check('저널 잠금(같은 버전 재설치): 테마 성공', 0, c.install(v2, '1.0.231'))
    check('저널 잠금(같은 버전 재설치): journal.json 제거 + apply 재적용', (False, True),
          (j.exists(), 'engine apply' in c.calls))

    # 4) 테마 삭제(uninstall) 시 journal.json 이 남아 있어도 해제 후 모듈 정상 삭제
    c = Car(env, tmp, 'j-uninstall', 'on')
    c.install(v2, '1.0.231')
    j = c.root / 'data/hmgapi/state/journal.json'
    j.parent.mkdir(parents=True, exist_ok=True)
    j.write_text('{"trial":false,"committed":false,"entries":[],"state":{"files":{},"settings":{}}}', encoding='utf8')
    check('저널 잠금(테마 삭제): 성공', 0, c.uninstall())
    check('저널 잠금(테마 삭제): journal.json 제거 + 모듈 삭제', (False, None), (j.exists(), c.mod()))


def case_uninstall_paths(env, tmp, check, v, v1, v2, orig, real):
    """1.0.239: preuninstall.sh 경유 삭제(CLI·데몬/UI·업데이트 구분), MARK 선삭제 방지, 실패 안내."""
    # 1) 업데이트 호출(CLI --update / 데몬+스테이지)과 다른 패키지 삭제는 K8 분할을 유지
    c = Car(env, tmp, 'pre-keep', 'on')
    c.install(v2, '1.0.239')
    check('preuninstall CLI 업데이트: 모듈 유지', (0, '1.0.2'),
          (c.preuninstall(('install', '--update', '/tmp/uninstall.zip'), stage=False), c.mod()))
    check('preuninstall 데몬 업데이트(stage 있음): 모듈 유지', (0, '1.0.2'),
          (c.preuninstall(('daemon',), stage=True), c.mod()))
    check('preuninstall 다른 패키지 삭제: 모듈 유지', (0, '1.0.2'),
          (c.preuninstall(('uninstall', 'other.app'), stage=False), c.mod()))

    # 2) 명시적 CLI 삭제는 이전 중단으로 스테이지가 남아 있어도 K8 분할을 삭제
    check('preuninstall CLI 삭제(잔여 stage 무시): 모듈 삭제', (0, None, None),
          (c.preuninstall(('uninstall', 'k8home.install'), stage=True), c.mod(), c.mark()))
    ulog = c.root / 'data/nemesis/logs/k8home.keys/hmg-split-uninstall.txt'
    check('preuninstall 삭제 로그 저장', True, ulog.is_file() and '삭제했습니다' in ulog.read_text(encoding='utf8'))

    # 3) NEMESIS 1.18 데몬/앱 경유 삭제(cmdline 에 uninstall 없음, stage 없음)에서도 K8 분할 삭제
    c = Car(env, tmp, 'pre-daemon', 'on')
    c.install(v2, '1.0.239')
    check('preuninstall 데몬/UI 삭제(stage 없음): 모듈 삭제', (0, None, None),
          (c.preuninstall(('daemon',), stage=False), c.mod(), c.mark()))

    # 4) 삭제 중 hmgapid 중지·remove 실패 시 MARK 를 지우지 않고 안내 토스트 출력
    c = Car(env, tmp, 'uninst-fail', 'on')
    c.install(v2, '1.0.239')
    (c.t / 'ping-fails').write_bytes(b'')
    check('삭제 중 hmgapid 중지: MARK 유지·안내', (0, '1.0.2', 'new 1.0.2 1.0.239', True),
          (c.uninstall(), c.mod(), c.mark(), '중지(stop)' in c.toast))
    (c.t / 'ping-fails').unlink()
    (c.t / 'remove-fails').write_bytes(b'')
    check('삭제 중 engine remove 실패: MARK 유지·안내', (0, '1.0.2', 'new 1.0.2 1.0.239', True),
          (c.uninstall(), c.mod(), c.mark(), '삭제하지 못했습니다' in c.toast))
    (c.t / 'remove-fails').unlink()
    check('원인 해소 후 재삭제: 정상 삭제·MARK 정리', (0, None, None), (c.uninstall(), c.mod(), c.mark()))

    # 5) 구버전 실패로 MARK 만 사라진 상태에서 1.0.239 설치 후 삭제해도 정상 삭제
    c = Car(env, tmp, 'lost-mark', 'on')
    c.install(v2, '1.0.231')
    (c.root / 'data/nemesis/logs/k8home.hmg-split').unlink()
    c.install(v2, '1.0.239')
    check('MARK 유실 후 1.0.239 설치·삭제: 정상 삭제', (0, None, None),
          (c.preuninstall(('uninstall', 'k8home.install')), c.mod(), c.mark()))


if __name__ == '__main__':
    main()
