"""Compare screenshots on the K8 test emulator only, including close/reopen."""
from pathlib import Path
import subprocess
import sys
import time
from PIL import Image, ImageChops

root = Path(__file__).resolve().parents[2]
out = root/'private/widget-test'
adb = [Path.home()/'.local/share/android-sdk/platform-tools/adb.exe', '-s','emulator-5580']


def shell(*args):
    return subprocess.check_output(adb+['shell',*args])


def capture(name, *gesture):
    if b'io.github.k8widgettest/.SplitPreview' not in shell('dumpsys','activity','top'):
        raise SystemExit('preview must be foreground')
    if gesture:
        shell('input',*gesture)
        time.sleep(4)
    f = out/('overlay-'+name+'.png')
    remote = '/data/local/tmp/k8widget.png'
    shell('screencap','-p',remote)
    subprocess.run(adb+['pull',remote,f],check=True)
    im = Image.open(f).convert('RGB')
    assert im.size == (1920,720)
    im.resize((960,360)).save(f.with_name(f.stem+'-view.png'))
    return im


def compare(page,closed):
    delta = ImageChops.difference(page,closed)
    for area in [(0,0,1444,635),(1444,0,1456,635),(1909,0,1920,635),
                 (1444,623,1920,635),(1444,0,1640,83)]:
        assert delta.crop(area).getbbox() is None,area
    # KitKat's rounded path can dither the first pixel just outside the card.
    assert max(hi for lo,hi in delta.crop((1908,0,1909,635)).getextrema()) <= 1
    assert delta.crop((1444,83,1908,635)).getbbox() == (12,0,464,540)
    assert delta.crop((1650,0,1920,83)).getbbox()


if __name__ == '__main__':
    if shell('getprop','ro.hardware').strip() not in (b'goldfish',b'ranchu'):
        raise SystemExit('K8 emulator required')
    subprocess.run([sys.executable,Path(__file__).with_name('check.py'),'--preview'],check=True)
    time.sleep(4)
    swipe = ('swipe','1680','510','1680','210','300')
    toggle = ('tap','1680','680')
    pages = [capture('hybrid'),capture('weather',*swipe),capture('lyrics',*swipe)]
    closed = capture('closed',*toggle)
    pages.append(capture('reopened',*toggle))
    for page in pages:
        compare(page,closed)
    boxes = [page.crop((1480,153,1890,530)).tobytes() for page in pages[:3]]
    assert len(set(boxes)) == 3
    print('K8_OVERLAY_OK')
