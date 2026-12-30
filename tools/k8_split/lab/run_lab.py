"""Run the K8 split module lab on the Android 4.4 emulator (k8-ccnc) and save screenshots + a result table.

  python tools/k8_split/lab/run_lab.py --home build/k8home-<ver>.apk [--out private/emu/hooklab-<ver>]

Needs the emulator running (tools/emu_open.ps1). The home APK provides the real screen underneath.
"""
import argparse, os, re, subprocess, sys, time
from pathlib import Path

ROOT = Path(__file__).resolve().parents[3]
ADB = str(Path.home() / '.local/share/android-sdk/platform-tools' / ('adb.exe' if os.name == 'nt' else 'adb'))
ENV = dict(os.environ, MSYS_NO_PATHCONV='1')

def adb(*a, check=True, out=None):
    r = subprocess.run([ADB, '-s', SERIAL, *a], env=ENV, capture_output=True)
    if out: Path(out).write_bytes(r.stdout)
    if check and r.returncode != 0: raise SystemExit(' '.join(a) + ': ' + r.stderr.decode(errors='replace'))
    return r.stdout.decode('utf-8', errors='replace')

def cmd(c, wait=0.0):
    adb('shell', 'am', 'broadcast', '-a', 'io.github.k8lab.CMD', '-n', 'io.github.k8lab/k8lab.Cmd', '--es', 'c', "'" + c + "'")
    time.sleep(wait)

SHOTS = []
def shot(name):
    p = OUT / f'{len(SHOTS)+1:02d}-{name}.png'
    adb('shell', 'screencap', '-p', '/data/local/tmp/k8lab.png')
    adb('pull', '/data/local/tmp/k8lab.png', os.path.relpath(p))
    SHOTS.append(p.name)

# (label, steps, expected RESULT line parts)
def scenarios():
    yield '음량-미디어', [('vol volume_media 15 0 45 0', 0.6, 'volume-media')], ['stockVisible=false', 'customPanel=true']
    time.sleep(2.6)
    yield '음량-내비안내', [('vol volume_naviguidance 7 0 15 0', 0.6, 'volume-navi')], ['stockVisible=false', 'customPanel=true']
    time.sleep(2.6)
    yield '음량-통화', [('vol volume_call 10 0 30 0', 0.6, 'volume-call')], ['stockVisible=false', 'customPanel=true']
    time.sleep(2.6)
    yield '음량-음소거', [('vol volume_media 0 0 45 2', 0.6, 'volume-mute')], ['stockVisible=false', 'customPanel=true']
    time.sleep(2.6)
    yield '음량-야간', [('mode night', 0, None), ('vol volume_media 22 0 45 0', 0.6, 'volume-night'), ('mode day', 0, None)], ['stockVisible=false', 'customPanel=true']
    time.sleep(2.6)
    yield '음량-모르는종류(순정 유지)', [('vol volume_unknown_lab 5 0 10 0', 0.6, 'volume-unknown')], ['stockVisible=true', 'customPanel=false']
    cmd('volhide', 0.3)
    yield '음량-모듈꺼짐(순정 유지)', [('mod off', 0, None), ('vol volume_media 15 0 45 0', 0.6, 'volume-modoff'), ('mod on', 0, None)], ['stockVisible=true', 'customPanel=false']
    cmd('volhide', 0.3)
    yield '음량-예전방식 음소거', [('volold 2', 0.6, 'volume-legacy-mute')], ['stockVisible=false', 'customPanel=true']
    time.sleep(2.6); cmd('volhide', 0.3)

    for kind, text, expect in [
        ('CARPLAY_CONNECTED', 'iPhone 15\\nApple CarPlay가 연결되었습니다.', ['held=true', 'card=true']),
        ('CARPLAY_STATUS', 'USB를 읽고 있습니다.', ['held=true', 'card=false']),
        ('SMART_VENT', '지능형 공기 순환이 시작됩니다.', ['held=true', 'card=true']),
        ('DRIVER_MEMORY', '운전자 위치 설정 1로 변경합니다.', ['held=true', 'card=true']),
        ('BLUETOOTH', 'Galaxy S24 블루투스가 연결되었습니다.', ['held=true', 'card=true']),
        ('BUILTIN_CAM', '주차 녹화를 시작합니다.', ['held=true', 'card=true']),
        ('VOICE_GUIDE', '음성 안내 중입니다. 핸들의 [★] 버튼을 눌러 종료할 수 있습니다.', ['held=true', 'card=true']),
        ('PHONE', '최근 통화 목록을 다운로드할 수 없습니다.', ['held=true', 'card=true']),
    ]:
        yield f'알림-{kind}', [(f'notice {kind} {text}', 0.9, f'notice-{kind.lower()}')], expect
        time.sleep(5.5)
    yield '알림-야간', [('mode night', 0, None), ('notice SMART_VENT 지능형 공기 순환이 시작됩니다.', 0.9, 'notice-night'), ('mode day', 0, None)], ['held=true', 'card=true']
    time.sleep(5.5)
    yield '알림-공조바94', [('rail 94', 1.2, None), ('notice BLUETOOTH Galaxy S24 블루투스가 연결되었습니다.', 0.9, 'notice-rail94'), ('rail 0', 0, None)], ['held=true', 'card=true']
    time.sleep(5.5)
    yield '알림-모듈꺼짐(순정 유지)', [('mod off', 1.2, None), ('notice SMART_VENT 지능형 공기 순환이 시작됩니다.', 0.9, 'notice-modoff'), ('mod on', 1.5, None)], ['held=false', 'card=false']
    cmd('clear', 1.0)

    yield '카플레이 연결 카드', [('connected 1 iPhone15', 0.9, 'connected-carplay')], ['held=true']
    time.sleep(5.5)
    yield '안드로이드오토 연결 카드', [('connected 2 Pixel8', 0.9, 'connected-aa')], ['held=true']
    time.sleep(5.5); cmd('connectedcancel 2', 0.5)

    yield '공기청정-켬', [('air on', 1.2, 'air-on')], ['stockVisible=false', 'card=true']
    yield '공기청정-끝남', [('air end', 1.2, 'air-end')], ['card=false']
    yield '공기청정-끔(그림만)', [('air off notext', 1.2, 'air-off')], ['stockVisible=false', 'card=true']
    cmd('air end', 1.0)
    yield '공기청정-모듈꺼짐(순정 유지)', [('mod off', 1.2, None), ('air on', 1.2, 'air-modoff')], ['stockVisible=true', 'card=false']
    cmd('mod on', 0.5); cmd('air remove', 0.5)

    yield '음성-예시문구', [('voice open', 1.5, 'voice-main')], ['stockVisible=false', 'skin=true']
    yield '음성-말하는중', [('voice dictate', 0.2, None), ('voice mic 30', 0.9, 'voice-dictate')], ['stockVisible=false', 'skin=true']
    yield '음성-결과목록(순정)', [('voice list', 1.2, 'voice-list')], ['stockVisible=true', 'skin=false']
    cmd('voice close', 1.5)
    yield '음성-야간', [('mode night', 0, None), ('voice open', 1.5, 'voice-night'), ('mode day', 0, None)], ['stockVisible=false', 'skin=true']
    cmd('voice close', 1.5)
    yield '음성-모듈꺼짐(순정)', [('mod off', 0.3, None), ('voice open', 1.5, 'voice-modoff')], ['stockVisible=true', 'skin=false']
    cmd('voice close', 1.0); cmd('mod on', 0.3)

def main():
    global SERIAL, OUT
    ap = argparse.ArgumentParser()
    ap.add_argument('--home', required=True)
    ap.add_argument('--lab', default=os.path.relpath(ROOT / 'build' / 'k8-lab.apk'))
    ap.add_argument('--out')
    ap.add_argument('--serial', help='없으면 처음 보이는 에뮬레이터')
    a = ap.parse_args()
    ver = re.search(r'(\d+\.\d+\.\d+)', Path(a.home).name)
    OUT = Path(a.out or ROOT / 'private' / 'emu' / f'hooklab-{ver.group(1) if ver else "x"}')
    OUT.mkdir(parents=True, exist_ok=True)
    devs = subprocess.run([ADB, 'devices'], capture_output=True, text=True).stdout
    m = re.search(r'^(' + (re.escape(a.serial) if a.serial else r'emulator-\d+') + r')\s+device', devs, re.M)
    if not m: raise SystemExit('emulator not running (tools/emu_open.ps1)')
    SERIAL = m.group(1)
    adb('install', '-r', a.home); adb('install', '-r', a.lab)
    adb('shell', 'am', 'force-stop', 'io.github.k8lab')
    adb('logcat', '-c')
    adb('shell', 'am', 'start', '-n', 'io.github.k8home/.HomeActivity'); time.sleep(6)
    cmd('init', 3.0)
    rows = []
    for label, steps, expect in scenarios():
        mark = len(adb('logcat', '-d', '-s', 'K8LAB:I').splitlines())
        for c, wait, name in steps:
            cmd(c, wait)
            if name: shot(name)
        time.sleep(0.4)
        lines = [l for l in adb('logcat', '-d', '-s', 'K8LAB:I').splitlines()[mark:] if 'RESULT' in l]
        got = lines[-1].split('RESULT', 1)[1].strip() if lines else '(no result)'
        ok = all(e in got for e in expect)
        rows.append((label, ok, got, SHOTS[-1] if SHOTS else ''))
        print(('OK  ' if ok else 'BAD ') + label + ' | ' + got, flush=True)
    log = adb('logcat', '-d', '-v', 'time', 'K8LAB:V', 'CustomSplitNotice:V', 'CustomSplitVoice:V', 'K8NoticeBridge:V', 'ccNCVolumeType:V', 'AndroidRuntime:E', '*:S')
    (OUT / 'log.txt').write_text(log, encoding='utf-8')
    ready = [l for l in log.splitlines() if 'READY' in l]
    crash = [l for l in log.splitlines() if 'FATAL' in l or 'FAIL ' in l]
    with open(OUT / 'result.md', 'w', encoding='utf-8') as f:
        f.write('| 장면 | 결과 | 기록 | 사진 |\n|---|---|---|---|\n')
        for label, ok, got, s in rows: f.write(f'| {label} | {"OK" if ok else "확인 필요"} | {got} | {s} |\n')
        f.write('\n' + '\n'.join(ready + crash) + '\n')
    bad = sum(1 for r in rows if not r[1])
    print(f'hooklab: {len(rows)-bad}/{len(rows)} OK, crash/fail lines {len(crash)}; {ready[0] if ready else "no READY"}')
    print('out', OUT)

if __name__ == '__main__':
    main()
