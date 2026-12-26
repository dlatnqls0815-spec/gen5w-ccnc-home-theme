"""K8 build of the split settings app (kr.blackr.customsplit) from the pinned upstream 1.0.3 source.

Changes (tools/k8_split/app/*.java replace upstream files, provider/manifest edited below):
- SettingsActivity: beginner-friendly screen, no bottom-bar option, built-in media and heat/vent pages
  ordered with the widgets ("builtin/media", "builtin/climate", as in new-gen-theme split).
- PanelConfigProvider.snapshot: adds "page_order" (enabled keys in order, built-ins included).
Signed with a local key (private/k8-split-keys/app.jks). The author-signed APK
cannot be updated in place. Preserve preferences before any approved migration.
No device access.
"""
import hashlib
import os
import shutil
import subprocess
import sys
import tempfile
import zipfile
from pathlib import Path

HERE = Path(__file__).resolve().parent
PRIVATE = HERE.parents[1]/'private'
SPLIT = PRIVATE/'blackr-split'
SDK = Path.home()/'.local/share/android-sdk'
BT = SDK/'build-tools/35.0.1'
ANDROID = SDK/'platforms/android-19/android.jar'
KEYS = PRIVATE/'k8-split-keys'
OUT = PRIVATE/'k8-overlay-bench'/'CustomSplit-k8.apk'
VERSION_CODE = 13
VERSION_NAME = '1.0.7-k8'

def run(*args):
    subprocess.run([str(a) for a in args], check=True)

def tool(name):
    for ext in ('', '.exe', '.bat'):
        p = BT/(name+ext)
        if p.exists():
            return p
    raise FileNotFoundError(name)

def edited(code, name, replacements):
    for before, after in replacements:
        if code.count(before) != 1:
            raise ValueError('unrecognized ' + name + ': ' + before)
        code = code.replace(before, after)
    return code

def provider(code):
    return edited(code, 'PanelConfigProvider.java', [
        ('''        ArrayList<String> selected = new ArrayList<String>();
        for (String key : prefs.getString("order", "").split(",")) {
            if (enabled.contains(key) && !selected.contains(key)) selected.add(key);
        }''',
         '''        ArrayList<String> selected = new ArrayList<String>(), pageOrder = new ArrayList<String>();
        for (String key : prefs.getString("order", "").split(",")) {
            if (BuiltinDefaults.CLIMATE.equals(key) || !enabled.contains(key) || pageOrder.contains(key)) continue;
            pageOrder.add(key);
            if (!BuiltinDefaults.isBuiltin(key)) selected.add(key);
        }'''),
        ('boolean page = MediaOptions.page(prefs), keepBar = MediaOptions.keepBar(prefs);',
         'boolean page = enabled.contains(BuiltinDefaults.MEDIA), keepBar = false;'),
        ('result.putBoolean("climate_page_enabled", prefs.getBoolean("climate-page",false));',
         'result.putBoolean("climate_page_enabled", false);'),
        ('result.putStringArrayList("selected", selected);',
         'result.putStringArrayList("selected", selected);\n        result.putStringArrayList("page_order", pageOrder);'),
        ('out.putBoolean("page",prefs.getBoolean("climate-page",false));',
         'BuiltinDefaults.ensure(prefs);out.putBoolean("page",false);'),
    ])

def manifest(code):
    return edited(code, 'AndroidManifest.xml', [
        ('android:versionCode="9" android:versionName="1.0.3"',
         f'android:versionCode="{VERSION_CODE}" android:versionName="{VERSION_NAME}"'),
        # 차 시스템은 화면을 닫을 때(Activity.finish) getTasks 권한을 요구한다. 없으면 뒤로 가기에서 강제 종료(이슈 #20 로그).
        ('<application android:label="분할화면 커스텀"', '<uses-permission android:name="android.permission.GET_TASKS" />\n  <application android:label="분할화면 위젯"'),
        ('<activity android:name="kr.blackr.split.SettingsActivity" android:label="분할화면 커스텀"',
         '<activity android:name="kr.blackr.split.SettingsActivity" android:label="분할화면 위젯" android:screenOrientation="landscape"'),
    ])

def keystore():
    KEYS.mkdir(exist_ok=True)
    ks = KEYS/'app.jks'
    if not ks.exists():
        keytool = Path(os.environ.get('JAVA_HOME', ''))/'bin'/'keytool'
        run(keytool if keytool.parent.exists() else 'keytool', '-genkeypair', '-keystore', ks, '-storepass', 'k8split',
            '-keypass', 'k8split', '-alias', 'k8split', '-keyalg', 'RSA', '-keysize', '2048', '-validity', '10000',
            '-dname', 'CN=K8 ccNC split widgets')
    return ks

def build(out):
    app = SPLIT/'app'
    with tempfile.TemporaryDirectory() as tmp:
        work = Path(tmp)
        src = work/'src'
        for tree in (app/'src', SPLIT/'src', SPLIT/'sdk/src'):
            shutil.copytree(tree, src, dirs_exist_ok=True)
        pkg = src/'kr/blackr/split'
        for f in (HERE/'app').glob('*.java'):
            shutil.copy(f, pkg/f.name)
        p = pkg/'PanelConfigProvider.java'
        p.write_text(provider(p.read_text(encoding='utf8')), encoding='utf8')
        clk = pkg/'clock/ClockWidgetService.java'
        clk.write_text(edited(clk.read_text(encoding='utf8'), 'ClockWidgetService.java', [
            ('light?0xff45545f:0xff20242b', 'light?0xff686765:0xff1b1a1b'),
            ('light?0xff30383c:0xff424950', 'light?0xff525150:0xff2f2e2d'),
        ]), encoding='utf8')
        (work/'AndroidManifest.xml').write_text(manifest((app/'AndroidManifest.xml').read_text(encoding='utf8')), encoding='utf8')
        classes = work/'classes'
        run('javac', '-encoding', 'UTF-8', '--release', '8', '-nowarn', '-cp', ANDROID, '-d', classes, *src.rglob('*.java'))
        run('java', '-cp', BT/'lib/d8.jar', 'com.android.tools.r8.D8', '--lib', ANDROID, '--min-api', '19',
            '--release', '--output', work, *classes.rglob('*.class'))
        base = work/'base.apk'
        run(tool('aapt'), 'package', '-f', '-M', work/'AndroidManifest.xml', '-S', app/'res', '-I', ANDROID, '-F', base)
        with zipfile.ZipFile(base, 'a', zipfile.ZIP_DEFLATED) as z:
            z.write(work/'classes.dex', 'classes.dex')
        aligned = work/'aligned.apk'
        run(tool('zipalign'), '-f', '4', base, aligned)
        ks = keystore()
        out.parent.mkdir(parents=True, exist_ok=True)
        run(tool('apksigner'), 'sign', '--ks', ks, '--ks-pass', 'pass:k8split', '--key-pass', 'pass:k8split',
            '--min-sdk-version', '19', '--v4-signing-enabled', 'false', '--out', out, aligned)
        run(tool('apksigner'), 'verify', '--min-sdk-version', '19', out)
    print('app', out, hashlib.sha256(out.read_bytes()).hexdigest().upper())

if __name__ == '__main__':
    build(Path(sys.argv[1]) if len(sys.argv) > 1 else OUT)
