"""Compile the Blackr SDK consumer into an emulator-only smoke test APK."""
import os, subprocess, sys, tempfile, time, zipfile
from pathlib import Path

root = Path(__file__).resolve().parents[2]
sdk = Path.home()/'.local/share/android-sdk'
bt = sdk/'build-tools/35.0.1'
jar = sdk/'platforms/android-19/android.jar'
source = root/'private/blackr-split'
overlay = root/'tools/k8_split'
sys.path.insert(0,str(overlay))
from overlay import cover, lease
out = root/'private/widget-test'
out.mkdir(exist_ok=True)
def run(*args):
    subprocess.run(list(map(str,args)), check=True)
adb = [sdk/'platform-tools/adb.exe', '-s', 'emulator-5580']
if subprocess.check_output(adb+['shell','getprop','ro.hardware']).strip() not in (b'goldfish',b'ranchu'):
    raise SystemExit('K8 emulator required')
preview = '--preview' in sys.argv
bench = '--bench' in sys.argv
if preview and '--live' in sys.argv:
    raise SystemExit('preview uses simulated data')
with tempfile.TemporaryDirectory() as tmp:
    t=Path(tmp)
    mf=t/'AndroidManifest.xml'
    mf.write_text('''<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="io.github.k8widgettest">
    <uses-sdk android:minSdkVersion="19" android:targetSdkVersion="19"/>
    <application android:theme="@android:style/Theme.Black.NoTitleBar.Fullscreen">
    <activity android:name=".WidgetTest" android:exported="true" android:screenOrientation="landscape" />
    <activity android:name=".SplitPreview" android:label="K8 분할 미리보기" android:exported="true" android:screenOrientation="landscape">
      <intent-filter><action android:name="android.intent.action.MAIN"/><category android:name="android.intent.category.LAUNCHER"/></intent-filter>
    </activity>
    </application></manifest>''',encoding='utf8')
    addon=source/'app/src/kr/blackr/split/addons'
    extra=[]
    resources=[]
    if bench:
        import shutil
        from overlay import cards
        clock=(source/'app/AndroidManifest.xml').read_text(encoding='utf8').split('<service android:name="kr.blackr.split.clock.ClockWidgetService"')[1].split('</service>')[0]
        mf.write_text(mf.read_text(encoding='utf8').replace('</application>',
            '<activity android:name=".Bench" android:exported="true" android:screenOrientation="landscape"/>'
            '<service android:name="kr.blackr.split.clock.ClockWidgetService"'+clock+'</service></application>'),encoding='utf8')
        (t/'res/layout').mkdir(parents=True)
        shutil.copy(source/'app/res/layout/widget_clock_builtin.xml',t/'res/layout')
        resources=['-S',t/'res']
        extra=[addon/'AddonPager.java',addon/'PageSwipeFrame.java',*cards(t),
               *list((addon.parent/'clock').glob('*.java')),Path(__file__).with_name('Bench.java')]
    # Reuse the simulator's map without recompiling or altering the installed home app.
    original=(root/'src/io/github/k8home/EmuNaviActivity.java').read_text(encoding='utf8')
    start=original.index('private static final class FakeMap')
    body=original[start:original.rindex('}')].replace('private static final class FakeMap','final class FakeMap',1)
    (t/'FakeMap.java').write_text('package io.github.k8widgettest;\nimport android.content.Context;\n'
        'import android.graphics.*;\nimport android.view.View;\n'+body,encoding='utf8')
    session=(addon/'AddonSession.java').read_text(encoding='utf8')
    assert 'msg.setData(data);' in session
    # 1.0.41: --day 면 주간(theme=light)으로 띄운다(데모일 때 위젯은 호스트가 준 테마를 따른다).
    day='data.putString("theme","light");' if '--day' in sys.argv else ''
    (t/'AddonSession.java').write_text(session.replace('msg.setData(data);','data.putBoolean("k8_demo",true);'+day+'msg.setData(data);') if '--live' not in sys.argv else session,encoding='utf8')
    run('javac','-encoding','UTF-8','-source','8','-target','8','-bootclasspath',jar,'-d',t,
        t/'AddonSession.java',addon/'AddonDiscovery.java',source/'sdk/src/kr/blackr/split/sdk/WidgetProtocol.java',
        *extra,cover(t),lease(t),Path(__file__).with_name('LeaseTest.java'),
        t/'FakeMap.java',Path(__file__).with_name('SplitPreview.java'),Path(__file__).with_name('WidgetTest.java'))
    run('java','-cp',bt/'lib/d8.jar','com.android.tools.r8.D8','--min-api','19','--lib',jar,'--output',t,*t.rglob('*.class'))
    apk=t/'test.apk'
    run(bt/'aapt.exe','package','-M',mf,'-I',jar,'-F',apk,*resources)
    if bench:
        with zipfile.ZipFile(root/'private/k8-overlay-bench/theme-bench.zip') as mod, zipfile.ZipFile(apk,'a') as z:
            z.writestr('assets/bar.jar',mod.read('hooks.jar'))
    with zipfile.ZipFile(apk,'a') as z: z.write(t/'classes.dex','classes.dex')
    run('java','-jar',bt/'lib/apksigner.jar','sign','--ks',root/'.build/k8-home.p12','--ks-pass','pass:android',apk)
    import xml.etree.ElementTree as ET
    version=ET.parse(root/'AndroidManifest.xml').getroot().get('{http://schemas.android.com/apk/res/android}versionName')
    home=root/'build'/f'k8home-{version}.apk'
    installed=subprocess.check_output(adb+['shell','pm','path','io.github.k8home']).strip()
    skip_home=False
    if installed.startswith(b'package:/data/app/') and (preview or bench):
        copy=t/'installed.apk'
        run(*adb,'pull',installed.decode().split(':',1)[1],copy)
        skip_home=copy.read_bytes()==home.read_bytes()
    for f in ([apk] if skip_home else [home,apk]):
        remote='/data/local/tmp/k8-widget-'+f.name
        run(*adb,'push',f,remote)
        result=subprocess.check_output(adb+['shell','pm','install','-r',remote])
        if b'Success' not in result: raise RuntimeError(result)
if bench:
    run(*adb,'shell','am','start','-W','-n','io.github.k8widgettest/.Bench','--ei','cycles',
        int(sys.argv[sys.argv.index('--cycles')+1]) if '--cycles' in sys.argv else 0)
    raise SystemExit(0)
if preview:
    run(*adb,'shell','am','start','-W','-n','io.github.k8widgettest/.SplitPreview')
    raise SystemExit(0)
for page in (['mydrive'] if '--mydrive' in sys.argv else ['vehicle'] if '--vehicle' in sys.argv else ['lyrics','hybrid','weather','mydrive','vehicle','all']):
    run(*adb,'shell','am','start','-S','-W','-n','io.github.k8widgettest/.WidgetTest',*(['--es','only','k8.'+page] if page!='all' else []))
    if page == 'mydrive' and '--pulse' in sys.argv:
        if '--live' in sys.argv:
            raise SystemExit('pulse requires demo data')
        # 실제 호스트가 합성한 616×602 칸에서 페달 막대의 10% 위치를 읽는다.
        from PIL import Image
        time.sleep(0.6)
        end = time.monotonic() + 8
        transitions = []
        while time.monotonic() < end:
            remote_shot = '/data/local/tmp/k8-pedal.png'
            for args in (['shell','screencap','-p',remote_shot], ['pull',remote_shot,out/'pulse.png']):
                subprocess.run(adb+args, check=True, capture_output=True, timeout=5)
            with Image.open(out/'pulse.png') as source:
                shot = source.convert('RGB')
            x = (shot.width - 616)//2 + round(456*616/783)
            y = (shot.height - 602)//2 + round(411*602/765)
            red, green, blue = shot.getpixel((x,y))
            if red > 210 and 90 < green < 180 and blue < 140:
                value = 48
            elif 25 <= red <= 85 and abs(red-green) < 12 and abs(red-blue) < 12:
                value = 0
            else:
                continue
            if not transitions or transitions[-1] != value:
                transitions.append(value)
                shot.crop(((shot.width-616)//2,(shot.height-602)//2,
                           (shot.width+616)//2,(shot.height+602)//2)).save(out/f'pedal-{value}.png')
            time.sleep(0.10)
        print('pedal', transitions)
        if transitions.count(48) < 2 or sum(a == 48 and b == 0 for a,b in zip(transitions,transitions[1:])) < 2:
            raise SystemExit('pedal did not return to zero twice')
    else:
        time.sleep(3.6)
    run(*adb,'shell','screencap','-p','/data/local/tmp/k8widget.png')
    run(*adb,'pull','/data/local/tmp/k8widget.png',out/(page+'.png'))
    from PIL import Image
    im=Image.open(out/(page+'.png'))
    im.crop((246,42,1674,677)).resize((999,444)).save(out/(page+'-view.png'))
    print(page,im.size)
