#!/usr/bin/env python3
"""홈 2D 지도 경로선 어림 PC 시험(차 없이). 옛 방식(git HEAD 의 Map2dRoute)과 지금 방식을 같은 가상 경로로 비교한다.

사용: python tools/map2d_route_sim/run.py [--pack private/map2d/korea.pack] [--trials 150] [--seed 7] [-v]
지도 자료는 tools/map2d_build.py 결과(한국 전체 korea.pack 권장: 서울·강남·분당·포항·부산·대전에서 시험).
"""
import argparse, os, re, shutil, subprocess, sys, tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
SRC = ROOT / 'src/io/github/k8home'
HERE = Path(__file__).resolve().parent
JDK = Path(os.environ.get('JAVA_HOME', r'C:\Program Files\Eclipse Adoptium\jdk-17.0.21.10002-hotspot'))

ap = argparse.ArgumentParser()
ap.add_argument('--pack', default=str(ROOT / 'private/map2d/korea.pack'))
ap.add_argument('--trials', type=int, default=150)
ap.add_argument('--seed', type=int, default=7)
ap.add_argument('--base', default='HEAD', help='옛 방식으로 쓸 git 판(기본 HEAD)')
ap.add_argument('-v', action='store_true')
ap.add_argument('rest', nargs='*')
ap.add_argument('--route', help='src 대신 쓸 Map2dRoute.java(실험 사본, 개선 전후 비교용)')
ap.add_argument('--probe', help='다른 시험 클래스(.java, 패키지 io.github.k8home)를 함께 컴파일해 그 main 을 지도 자료 경로로 실행')
a = ap.parse_args()

with tempfile.TemporaryDirectory() as tmp:
    t = Path(tmp)
    pkg = t / 'src/io/github/k8home'
    pkg.mkdir(parents=True)
    shutil.copy(SRC / 'Map2dData.java', pkg)
    for extra in ('Map2dParking.java', 'UsbMounts.java', 'Map2dMatcher.java'):   # 뒤에 생긴 짝 파일(없는 판도 시험할 수 있게)
        if (SRC / extra).exists():
            shutil.copy(SRC / extra, pkg)
    shutil.copy(a.route or (SRC / 'Map2dRoute.java'), pkg / 'Map2dRoute.java')
    if (SRC / 'Map2dDestRoute.java').exists():
        shutil.copy(SRC / 'Map2dDestRoute.java', pkg)
    old = subprocess.check_output(['git', 'show', a.base + ':src/io/github/k8home/Map2dRoute.java'], cwd=ROOT).decode('utf-8')
    (pkg / 'Map2dRouteOld.java').write_text(re.sub(r'\bMap2dRoute\b', 'Map2dRouteOld', old), encoding='utf-8')
    mm = (SRC / 'MapMotionView.java').read_text(encoding='utf-8')
    consts = re.search(r'static final int TURN_NONE[^;]*;', mm).group(0)
    (pkg / 'MapMotionView.java').write_text('package io.github.k8home;\nfinal class MapMotionView {\n    ' + consts + '\n}\n', encoding='utf-8')
    shutil.copy(HERE / 'RouteSim.java', pkg)
    if a.probe:
        shutil.copy(a.probe, pkg)
        if Path(a.probe).stem == 'DriveScore':
            shutil.copy(HERE / 'BeamTune.java', pkg)
        if Path(a.probe).stem == 'LineSim':   # 같은 GPS 흉내를 쓴다
            shutil.copy(HERE / 'MatchSim.java', pkg)
            shutil.copy(HERE / 'BeamTune.java', pkg)
    (t / 'src/android/util').mkdir(parents=True)
    shutil.copy(HERE / 'android/util/Log.java', t / 'src/android/util')
    (t / 'src/android/content').mkdir(parents=True)
    shutil.copy(HERE / 'android/content/Context.java', t / 'src/android/content')
    out = t / 'out'
    srcs = [str(p) for p in (t / 'src').rglob('*.java')]
    subprocess.run([str(JDK / 'bin/javac'), '-encoding', 'UTF-8', '-nowarn', '-d', str(out)] + srcs, check=True)
    java = [str(JDK / 'bin/java'), '-Dfile.encoding=UTF-8', '-Dstdout.encoding=UTF-8', '-cp', str(out)]
    if a.probe:
        cmd = java + ['io.github.k8home.' + Path(a.probe).stem, a.pack] + a.rest
    else:
        cmd = java + ['io.github.k8home.RouteSim', a.pack, str(a.trials), str(a.seed)] + (['-v'] if a.v else [])
    r = subprocess.run(cmd, stdout=subprocess.PIPE)
    sys.stdout.buffer.write(r.stdout)
    sys.exit(r.returncode)
