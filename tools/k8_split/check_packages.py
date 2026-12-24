"""Offline archive, APK signature and overlay artifact checks for the local bench."""
import io
import hashlib
import json
import re
from pathlib import Path
import subprocess
import tempfile
import zipfile
from pack import HOME, EXTRA, DEST, PACK_VERSION, HOME_PACKAGE_VERSION, HOME_VERSION_CODE, TEMPLATE

root = Path(__file__).resolve().parents[2]
bench = root/'private/k8-overlay-bench'
sdk = Path.home()/'.local/share/android-sdk/build-tools/35.0.1'
mods = {'widgets': 'custom-split-main'}
assert {f.name for f in bench.glob('*.zip')} >= {key+'-bench.zip' for key in mods}


def checked(data):
    z = zipfile.ZipFile(io.BytesIO(data))
    assert z.testzip() is None and len(z.namelist())==len(set(z.namelist()))
    return z


with tempfile.TemporaryDirectory() as temp:
    tmp = Path(temp)
    apks = {}
    for part, mid in mods.items():
        z = checked((bench/(part+'-bench.zip')).read_bytes())
        meta = json.loads(z.read('mod.json'))
        assert meta['id']==mid and 'META-HMGAPI/signature' in z.namelist()
        manifest=json.loads(z.read('META-HMGAPI/manifest.json'))
        assert manifest['id']==mid and manifest['version']==meta['version']
        assert manifest['files']=={n:hashlib.sha256(z.read(n)).hexdigest()
                                   for n in z.namelist() if not n.startswith('META-HMGAPI/')}
        dex = checked(z.read('hooks.jar')).read('classes.dex')
        assert meta['hooks']['entry'].replace('.','/').encode() in dex
        for unsupported in [b'mSplitRightWindowWidth',b'PhoneWindowManager',b'io/github/k8widgettest']:
            assert unsupported not in dex
        for signal in (b'io.github.k8home.CHECK_MAP_LAYOUT',b'io.github.k8home.MAP_LAYOUT_READY',
                       b'dev.blackr.ccnc.shortcuts.CAMERA_VISIBILITY'):
            assert signal in dex
        assert not meta.get('requires') and meta['version']==PACK_VERSION
        assert b'PanelClock' not in dex and b'PanelEdgeHandle' in dex and b'PanelRestore' in dex
        assert b'page_order' in dex and b'com.nemesis.manager' in dex and b'PageOrdering' in dex
        assert 'app/CustomSplit.apk.idsig' not in z.namelist()
        assert z.read('app/CustomSplit.apk')==(bench/'CustomSplit-k8.apk').read_bytes()
        assert b'page_order' in checked(z.read('app/CustomSplit.apk')).read('classes.dex')
        apks.update({Path(n).name:z.read(n) for n in z.namelist() if n.endswith('.apk')})
    assert {f.name for f in DEST.glob('*.zip')} == {HOME, EXTRA}
    assert (DEST/HOME).read_bytes() == (bench/'home'/HOME).read_bytes()
    for name in (HOME, EXTRA):
        assert hashlib.sha256((DEST/name).read_bytes()).hexdigest()+'  '+name in (DEST/'SHA256SUMS.txt').read_text()
    usb = checked((DEST/HOME).read_bytes())
    base = f'packages/k8home.install-{HOME_PACKAGE_VERSION}.zip'
    assert set(usb.namelist()) == {'NEMESIS.data', base}
    home = checked(usb.read(base))
    assert set(home.namelist()) == {'NEMESIS.data','app/k8-home.apk','svc/keys.sh',
                                    'scripts/postinstall.sh','scripts/preuninstall.sh','bin/k8home-keys.dex',
                                    'scripts/hmg_split.sh','hmg/split.zip','hmg/version'}
    # 1.0.155: 테마 안의 분할 모듈은 따로 나누는 모듈과 한 바이트도 다르지 않다
    assert home.read('hmg/split.zip')==(bench/'widgets-bench.zip').read_bytes()
    assert home.read('hmg/version').decode().strip()==PACK_VERSION
    assert b'hmg_split.sh install' in home.read('scripts/postinstall.sh')
    assert b'hmg_split.sh uninstall' in home.read('scripts/preuninstall.sh')
    assert b'depends=' not in home.read('NEMESIS.data')
    extra = checked((DEST/EXTRA).read_bytes())
    listing = extra.read('NEMESIS.data').decode()
    assert 'type=list' in listing and len(extra.namelist()) == 2 and listing.count('[package.') == 1
    for index, (part, mid) in enumerate(mods.items()):
        name = f'packages/hmgapi.{mid}-{PACK_VERSION}.zip'
        assert f'[package.{index}]\npath={name}\n' in listing
        pkg = checked(extra.read(name))
        assert set(pkg.namelist()) == {'NEMESIS.data','mod/id','mod/package.zip','bin/open.sh',
                    'scripts/preinstall.sh','scripts/postinstall.sh','scripts/preuninstall.sh'}
        data = pkg.read('NEMESIS.data').decode()
        deps = 'hmgapi@>=1.0.2,k8home.install@>=' + HOME_PACKAGE_VERSION
        assert f'depends="{deps}"' in data and f'id=hmgapi.{mid}\n' in data
        assert not re.search(r'@[A-Z_]+@',data) and pkg.read('mod/id').decode().strip() == mid
        assert pkg.read('mod/package.zip') == (bench/(part+'-bench.zip')).read_bytes()
        for script in (n for n in pkg.namelist() if n.endswith('.sh')):
            original = TEMPLATE if script.startswith('bin/') else TEMPLATE/'mod'
            assert pkg.read(script) == (original/script).read_text(encoding='utf8').encode()
            assert pkg.getinfo(script).external_attr >> 16 & 0o111 == 0o111
    apks['k8-home.apk']=home.read('app/k8-home.apk')
    assert apks['k8-home.apk']==(root/f'build/k8home-{HOME_PACKAGE_VERSION}.apk').read_bytes()
    for asset in ['assets/split_panel.html','assets/index.html','assets/i18n.js']:
        assert checked(apks['k8-home.apk']).read(asset)==(root/asset).read_bytes()
    assert set(apks)=={'CustomSplit.apk','k8-home.apk'}
    for name, data in apks.items():
        apk=tmp/name
        apk.write_bytes(data)
        subprocess.run(['java','-jar',sdk/'lib/apksigner.jar','verify','--min-sdk-version','19',apk],check=True)
        info = subprocess.check_output([sdk/'aapt.exe','dump','xmltree',apk,'AndroidManifest.xml']).decode('utf8','replace')
        print(name, re.search(r'A: package="([^"]+)"',info)[1])
        minimum = re.search(r'android:minSdkVersion.*?\(type 0x10\)0x([0-9a-f]+)',info)
        assert not minimum or int(minimum[1],16)<=19
        if name=='k8-home.apk':
            assert (f'versionName(0x0101021c)="{HOME_PACKAGE_VERSION}"' in info
                    and f'versionCode(0x0101021b)=(type 0x10)0x{HOME_VERSION_CODE:x}' in info)
    print('K8_PACKAGES_OK')
