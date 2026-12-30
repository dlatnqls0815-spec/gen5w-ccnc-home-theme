"""순정 팝업을 무작위로 빠르게 번갈아 띄운 뒤 우리 카드가 제때 사라지는지 잰다(에뮬레이터 전용).

python tools/emu_osd_linger.py --serial emulator-5586 --rounds 30 --load 0 --seed 1 [--lab <시험 앱>]
한 번 = 에르고·공기청정·무중력·바로 다시 뜸을 2~6개 섞어 띄우고 마지막을 닫음. 
순정 창(SS_OSD_Window)이 닫혔는데 카드만 1초 넘게 남으면 BAD 와 기록을 남긴다.
가짜 순정은 띄우기(0.15초 뒤)보다 닫기가 먼저 오면 계속 떠 있다: 그때는 카드도 떠 있는 게 맞아 따로 센다.
"""
import argparse, random, re, sys, time
import emu_osd_peek as e


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--serial', required=True); ap.add_argument('--lab'); ap.add_argument('--rounds', type=int, default=30)
    ap.add_argument('--load', type=int, default=0); ap.add_argument('--seed', type=int, default=1); ap.add_argument('--limit', type=float, default=0.6)
    ap.add_argument('--group', default=''); a = ap.parse_args(); e.SERIAL = a.serial
    if not a.serial.startswith('emulator-'): sys.exit('에뮬레이터에서만 실행합니다')
    if a.lab and 'Success' not in e.adb('install', '-r', a.lab): sys.exit('설치 실패')
    e.start(); rnd = random.Random(a.seed); rounds = bad = stuck = 0; worst = 0.0
    burn = ''.join('(while :; do :; done) & ' for _ in range(a.load))
    for n in range(a.rounds):
        kinds = a.group.split('+') if a.group else ['ergo'] + [rnd.choice(['ergo', 'air', 'seat', 'again']) for _ in range(rnd.randint(1, 5))]
        # "again" 은 에르고가 떠 있을 때만 뜻이 있다
        kinds = [k if k != 'again' or i and kinds[i - 1] in ('ergo', 'again') else 'air' for i, k in enumerate(kinds)]
        hold, gap = rnd.choice([90, 170, 200, 220, 260, 350, 500]), rnd.choice([80, 200, 300])
        turns = rnd.choice([1, 2, 3]); g = '+'.join(kinds)
        span = turns * (len(kinds) * hold + gap) / 1000 + .3
        # 기기 안에서 재서 PC 가 바빠도 틀리지 않는다: 끝난 줄이 나온 뒤 창이 없어질 때까지
        out = e.adb('shell', f"logcat -c; {burn} am broadcast -a io.github.k8lab.CMD -n io.github.k8lab/k8lab.Cmd --es c 'osd {g} {turns} {hold} {gap}' >/dev/null 2>&1; "
                    f"sleep {span:.1f}; i=0; while [ $i -lt {24 + a.load * 25} ]; do dumpsys window windows > /data/local/tmp/w.txt; c=off; grep -q CustomSplitAirNotice /data/local/tmp/w.txt && c=on; "
                    f"o=$(grep -A 12 SS_OSD_Window}}: /data/local/tmp/w.txt | grep -m 1 -o 'mViewVisibility=0x[0-9a-f]*'); log -t LINGER card=$c stock=$o; "
                    f"if [ $c = off ] && logcat -d -s K8LAB:I | grep -q 'OSD done'; then break; fi; i=$((i+1)); sleep 0.1; done; kill $(jobs -p) 2>/dev/null; "
                    f"logcat -d -v time K8LAB:V CustomSplitNotice:V LINGER:V AndroidRuntime:E *:S")
        at = lambda l: sum(float(x) * k for x, k in zip(l[6:18].split(':'), (3600, 60, 1)))
        L = [l.replace('\r', '') for l in out.splitlines()]
        if 'FATAL' in out: print(out[-3000:]); sys.exit('죽음')
        hide = [at(l) for l in L if 'OSDTOP' in l]; done = [at(l) for l in L if 'OSD done' in l]
        if not hide or not done: print(n, g, '기록 없음, 뺌', flush=True); continue
        seen = [(at(l), 'card=on' in l, l.rstrip().endswith('=0x0')) for l in L if 'LINGER' in l and 'stock=mView' in l]
        rounds += 1; alone = since = 0.0
        for t, card, stock in seen:                       # 순정은 닫혔는데 카드만 떠 있던 가장 긴 시간
            since = since or t if card and not stock else 0.0
            alone = max(alone, t - since if since else 0.0)
        stuck += bool(seen and seen[-1][1] and seen[-1][2]); worst = max(worst, alone)
        if alone > a.limit or not seen:
            bad += 1; print('BAD', n, g, f'x{turns} hold={hold} gap={gap}', '카드만 %.2f초 남음' % alone, flush=True)
            print('\n'.join('    ' + l[6:170] for l in L[-60:] if l.strip()), flush=True)
    print(f'LINGER 부하={a.load} 씨앗={a.seed}: {rounds}번 중 카드만 남음 {bad}번, 카드만 있던 가장 긴 시간 {worst:.2f}초 (가짜 순정이 안 닫혀 같이 떠 있던 경우 {stuck}번)', flush=True)


if __name__ == '__main__':
    sys.stdout.reconfigure(encoding='utf-8'); main()
