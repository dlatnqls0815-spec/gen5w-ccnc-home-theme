"""Build local-only K8 bench candidates. No device access or USB deployment."""
import hashlib
import io
import os
import json
from pathlib import Path
import re
import struct
import subprocess
import tempfile
import zipfile
import zlib

HERE = Path(__file__).resolve().parent
PRIVATE = HERE.parents[1]/'private'
SDK = Path.home()/'.local/share/android-sdk'
BT = SDK/'build-tools/35.0.1'
ANDROID = SDK/'platforms/android-19/android.jar'
OUT = PRIVATE/'k8-overlay-bench'
THEME = PRIVATE/'blackr-theme'
SPLIT = PRIVATE/'blackr-split'
HMG = PRIVATE/'hmg-k8-ref'
PACK_VERSION = '1.0.94'
BASE_SHA = 'eb8e297d62c1a64a2345727a691ea58b521e2e3068934b8714452b2a2459821f'
SPLIT_SHA = 'f6522346fb2f2b5218bf02d44a90e25cc42e0378ba1cfcb08bb402e94c18146b'

from overlay import sources

def run(*args):
    subprocess.run([str(a) for a in args], check=True)

def inspect(dex):
    return subprocess.check_output([BT/'dexdump.exe','-d',dex]).decode('utf8','replace')

def align_bar(dex):
    # Preserve the upstream navigation width, split state and touch handling.
    # Both artwork and route layout use mediaStart(width).
    data = bytearray(dex.read_bytes())
    method = inspect(dex).split('] dev.neev.ccnc_media.BottomBarLayout.mediaStart:(I)I')[1].split('catches')[0]
    pos, = re.findall(r'^([a-f0-9]+): .*\|0001: const v1, #float 0.245 // #3e7ae148',method,re.M)
    offset = int(pos,16)+2
    if data[offset:offset+4] != struct.pack('<f',.245):
        raise ValueError('unknown media fraction')
    # K8: media starts at 1456 = the split card's left edge (panel 1444 + 12 inset).
    struct.pack_into('<f',data,offset,464/1920)
    data[12:32] = hashlib.sha1(data[32:]).digest()
    struct.pack_into('<I',data,8,zlib.adler32(data[12:]))
    dex.write_bytes(data)
    inspect(dex)


def theme_dex(dex, work):
    libs = SDK/'cmdline-tools/latest/lib'
    cp = os.pathsep.join(str(next(libs.rglob(p))) for p in ('smali-dexlib2-*.jar','guava-*.jar'))
    classes = work/'barclasses'
    run('javac','-encoding','UTF-8','--release','8','-cp',ANDROID,'-d',classes,HERE/'K8Media.java',HERE/'Diagnostic.java')
    run('java','-cp',BT/'lib/d8.jar','com.android.tools.r8.D8','--lib',ANDROID,'--min-api','19',
        '--output',work,*classes.rglob('*.class'))
    run('javac','-encoding','UTF-8','-cp',cp,'-d',work,HERE/'ThemePatch.java')
    result = work/'theme.dex'
    run('java','-cp',str(work)+os.pathsep+cp,'ThemePatch',dex,work/'classes.dex',result)
    dump = inspect(result)
    for token in ('K8Media;', 'suppressStartupAvOff', 'route_button_style','route_button_target'):
        if token not in dump:
            raise ValueError('missing theme integration: '+token)
    dex.write_bytes(result.read_bytes())


def panel_dex(dex, work):
    before = inspect(dex)
    classes = work/'classes'
    stubs = THEME/'stubs/hmgapi/hook'
    run('javac','-encoding','UTF-8','--release','8','-cp',ANDROID,'-d',classes,
        *stubs.glob('*.java'),*sources(before,work))
    run('java','-cp',BT/'lib/d8.jar','com.android.tools.r8.D8','--lib',ANDROID,'--min-api','19',
        '--classpath',classes,'--output',work,
        *(f for f in classes.rglob('*.class') if 'hmgapi' not in f.parts))
    result = work/'classes.dex'
    after = inspect(result)
    def top_level(dump):
        return {n.split('$')[0] for n in re.findall("Class descriptor  : 'L([^;]+);",dump)}
    if top_level(after) != top_level(before) | {'kr/blackr/split/hook/PanelEdgeHandle','kr/blackr/split/hook/PanelQuickHide','kr/blackr/split/hook/PanelRestore',
            'kr/blackr/split/hook/VoiceSkin','kr/blackr/split/hook/VoiceSceneGate','kr/blackr/split/hook/VoiceSplitGate',
            'kr/blackr/split/hook/K8PopupGuard','kr/blackr/split/hook/StockHookPrimer','kr/blackr/split/hook/BootWatch','kr/blackr/split/addons/PageOrdering',
            'kr/blackr/split/hook/StockNoticeKind','kr/blackr/split/hook/TimerCard','kr/blackr/split/hook/StockNoticeRelay','kr/blackr/split/hook/StockNoticeHost','kr/blackr/split/hook/BluetoothConnectionNotice','kr/blackr/split/hook/BluetoothNoticeWindow','kr/blackr/split/hook/BluetoothNoticeHost','kr/blackr/split/hook/BluetoothNoticeEvent','kr/blackr/split/hook/BluetoothNoticeMessage','kr/blackr/split/hook/UiColors','kr/blackr/split/hook/ConnectedOsdHook','kr/blackr/split/hook/K8NoticeBridge','kr/blackr/split/hook/AirCirculationEvent','kr/blackr/split/hook/VolumePanelHook','kr/blackr/split/hook/AirCleaningNotice','kr/blackr/split/hook/ErgoSeatNotice','kr/blackr/split/hook/SeatPositionNotice','kr/blackr/split/hook/StockOsdVeil'}:
        raise ValueError('unexpected panel classes')
    if 'mSplitRightWindowWidth' in after or 'PhoneWindowManager' in after:
        raise ValueError('forbidden display policy change')
    dex.write_bytes(result.read_bytes())


def variant(raw, expected, target, work):
    if hashlib.sha256(raw).hexdigest() != expected:
        raise ValueError('unrecognized upstream release')
    with zipfile.ZipFile(io.BytesIO(raw)) as pkg:
        for name in pkg.namelist():
            if name.startswith('META-HMGAPI/') or name.endswith('/'):
                continue
            path = target/name
            path.parent.mkdir(parents=True,exist_ok=True)
            path.write_bytes(pkg.read(name))
    jar = target/'hooks.jar'
    with zipfile.ZipFile(jar) as src:
        entries = {n:src.read(n) for n in src.namelist()}
    dex = work/'layout.dex'
    dex.write_bytes(entries['classes.dex'])
    if expected==BASE_SHA:
        align_bar(dex)
        theme_dex(dex,work)
    else:
        panel_dex(dex,work)
        import app_build
        app_build.build(app_build.OUT)
        (target/'app/CustomSplit.apk').write_bytes(app_build.OUT.read_bytes())
        (target/'app/CustomSplit.apk.idsig').unlink(missing_ok=True)
    entries['classes.dex'] = dex.read_bytes()
    with zipfile.ZipFile(jar,'w',zipfile.ZIP_DEFLATED) as out:
        for n,b in entries.items():
            out.writestr(n,b)
    meta = json.loads((target/'mod.json').read_bytes())
    meta['name'] = 'K8 ccNC ' + ('하단바' if expected==BASE_SHA else '분할 위젯')
    meta['version'] = PACK_VERSION
    meta['hmgapi'] = '>=1.0.2'
    if expected == SPLIT_SHA:
        # K8: the split widgets work with the home's own bar; the Blackr bar is optional.
        meta.pop('requires', None)
    meta['description'] += ' K8 local test. https://github.com/b-lack-kr/ccnc-theme-for-5w https://github.com/neev-c5g/custom-split-widgets-5w'
    return meta

def main():
    OUT.mkdir(exist_ok=True)
    keydir = PRIVATE/'k8-split-keys'
    keydir.mkdir(exist_ok=True)
    with tempfile.TemporaryDirectory() as tmp:
        work = Path(tmp)
        engine = HMG/'core/runtime/java/hmgapi/engine'
        run('javac','-encoding','UTF-8','-d',work,*engine.glob('*.java'))
        signer = ['java','-cp',work,'hmgapi.engine.Signing']
        for part in ('theme','widgets'):
            target = work/part
            target.mkdir()
            if part=='theme':
                meta=variant((PRIVATE/'blackr-base.zip').read_bytes(),BASE_SHA,target,work)
            else:
                with zipfile.ZipFile(SPLIT/'custom-split-main-1.0.3-nemesis-package.zip') as z:
                    meta=variant(z.read('mod/package.zip'),SPLIT_SHA,target,work)
            (target/'mod.json').write_text(json.dumps(meta,ensure_ascii=False,indent=2),encoding='utf8')
            key=keydir/(part+'.key')
            if not key.exists():
                run(*signer,'keygen',key)
            run(*signer,'sign',target,key)
            run(*signer,'verify',target)
            with zipfile.ZipFile(OUT/(part+'-bench.zip'),'w',zipfile.ZIP_DEFLATED) as package:
                for f in sorted(target.rglob('*')):
                    if f.is_file():
                        package.write(f,f.relative_to(target).as_posix())

if __name__=='__main__':
    main()
