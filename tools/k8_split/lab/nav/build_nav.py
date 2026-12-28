"""Emulator lab only: build_nav.py <PanelEdgeHandle.java> <out.apk>  (also builds build/cam/navcam.jar)"""
import os, shutil, subprocess, sys, tempfile, zipfile
from pathlib import Path
HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parent))
from build_lab import ROOT, JDK, BT, ANDROID, EXE, run

def dex(jar, out):
    run(JDK / 'bin' / ('java' + EXE), '-cp', BT / 'lib/d8.jar', 'com.android.tools.r8.D8', '--min-api', '19', '--lib', ANDROID, '--output', out, jar)

def main(handle, out):
    with tempfile.TemporaryDirectory(prefix='k8-nav-') as t:
        t = Path(t); src = t / 'src'; cls = t / 'c'; cls.mkdir(); cam = t / 'cam'; cam.mkdir()
        shutil.copytree(HERE / 'src', src)
        shutil.copy(handle, src / 'kr/blackr/split/hook/PanelEdgeHandle.java')
        javac = [JDK / 'bin' / ('javac' + EXE), '-encoding', 'UTF-8', '--release', '8', '-nowarn', '-cp', ANDROID, '-d']
        run(*javac, cls, *sorted(src.rglob('*.java'))); run(*javac, cam, HERE / 'cam/NavCam.java')
        for d, name in ((cls, 'lab.jar'), (cam, 'cam.jar')):
            with zipfile.ZipFile(t / name, 'w') as z:
                for c in sorted(d.rglob('*.class')): z.write(c, c.relative_to(d).as_posix())
        (ROOT / 'build/cam').mkdir(parents=True, exist_ok=True)
        dex(t / 'cam.jar', ROOT / 'build/cam/navcam.jar'); dex(t / 'lab.jar', t)
        u = t / 'u.apk'; run(BT / ('aapt2' + EXE), 'link', '-o', u, '--manifest', HERE / 'AndroidManifest.xml', '-I', ANDROID)
        with zipfile.ZipFile(u, 'a') as z: z.write(t / 'classes.dex', 'classes.dex')
        a = t / 'a.apk'; run(BT / ('zipalign' + EXE), '-f', '4', u, a)
        run(JDK / 'bin' / ('java' + EXE), '-jar', BT / 'lib/apksigner.jar', 'sign', '--ks', ROOT / '.build/k8-lab.p12', '--ks-key-alias', 'k8lab', '--ks-pass', 'pass:android', '--out', out, a)
        print('nav lab', out)

if __name__ == '__main__': main(sys.argv[1], sys.argv[2])
