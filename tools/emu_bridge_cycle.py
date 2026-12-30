#!/usr/bin/env python3
"""미디어 화면을 오래 반복하는 시험(에뮬레이터 전용, 1.0.232~). 매번 처음 본 같은 상태의 화면과 견준다.

  R 연결을 아무 때나 끊었다 붙이기: 곡·표지·목록이 돌아오는가        T 가사 분할을 띄운 채 낮밤·테마 바꾸기: 색·글자가 제 모습인가
  S 분할 여닫기·칸 넘기기·탭 오가기: 제 모습인가, 창이 쌓이지 않는가   N 곡 고르기·다음·이전: 마지막 곡이 화면에 맞는가
사용: python tools/emu_bridge_cycle.py --serial emulator-5584 --only R [--rounds 30] [--seed 3]
"""
import argparse, os, random, re, subprocess, time
from pathlib import Path
from emu_bridge_stress import es, lit, far, PKG, OPEN, HOME, MID, SIDE, ROOT
from emu_bridge_split import SPLIT, WIN
from PIL import Image

CAR = dict(day='com.hkmc.intent.action.SYSTEM_STATE_ILLUMINATE_ON', night='com.hkmc.intent.action.SYSTEM_STATE_ILLUMINATE_OFF')


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--serial", required=True); ap.add_argument("--only", default="R"); ap.add_argument("--rounds", type=int, default=30)
    ap.add_argument("--seed", type=int, default=3); ap.add_argument("--port", type=int, default=47835); ap.add_argument("--cdp", type=int, default=9351)
    ap.add_argument("--out", default=str(ROOT / "private/emu/bcycle")); a = ap.parse_args()
    if not re.fullmatch(r"emulator-\d+", a.serial): raise SystemExit("에뮬레이터에서만 돌린다")
    r = es.Rig(a); sh = r.sh; rnd = random.Random(a.seed); bad = []

    def shot(name):
        p = Path(a.out) / (name + ".png"); p.parent.mkdir(parents=True, exist_ok=True)
        sh("screencap -p /data/local/tmp/bc.png"); r.host("pull", "/data/local/tmp/bc.png", str(p))
        return Image.open(p).convert("RGB")

    def windows():
        w = sh("dumpsys window windows"); return w, len(set(re.findall(r"Window\{\w+ \S+ (K8Home\w+)\}", w)))

    def rect():
        m = re.search(WIN + r"[\s\S]*?(?=\n  Window #|\Z)", windows()[0])
        if not m or "mViewVisibility=0x0" not in m.group(0): return None
        al = re.search(r"alpha=([\d.]+)", m.group(0))   # 다른 칸에 있을 때는 창을 투명하게 숨겨 둔다
        f = re.search(r"mFrame=\[(\d+),(\d+)\]\[(\d+),(\d+)\]", m.group(0)); return tuple(map(int, f.groups())) if f and not (al and float(al.group(1)) < .95) else None

    def show():
        for _ in range(8):
            if rect(): time.sleep(.5)
            if rect(): break
            sh("input swipe 1600 560 1600 220 150"); time.sleep(1)
        return rect()

    def js(code):
        env = dict(os.environ, K8_CDP_PORT=str(a.cdp))
        subprocess.run(["node", "-e", "require('./tools/car_cdp.cjs').evaluate(process.argv[1]).then(()=>process.exit(0),e=>{console.log(''+e);process.exit(1)})", code], cwd=ROOT, env=env, timeout=30)

    def settle(name, box, ref, limit=.6, tries=4):
        """가장 늦어도 몇 초 안에 기준 화면과 같아져야 한다. (걸린 횟수, 마지막 차이)"""
        d = 100.0
        for k in range(tries):
            im = shot(name).crop(box); d = far(ref, im)
            if d < limit: return k, d
            time.sleep(.8)
        return -1, d

    def result(name, waits, note=""):
        ng = sum(w < 0 for w in waits); print(f"{'실패' if ng else '통과'} {name}: {len(waits)}번 중 어긋남 {ng}번, 늦게 맞춰진 것 {sum(w > 0 for w in waits)}번 {note}", flush=True)
        if ng: bad.append(name)

    sh(f"logcat -c; am force-stop {PKG}; {OPEN}"); time.sleep(8); r.host("forward", f"tcp:{a.port}", "tcp:47821")
    still = lambda i=1: (lambda p: (setattr(p, "playing", False), setattr(p, "index", i)))
    r.connect(setup=still()); time.sleep(3)
    if a.only in "RN":
        ref = shot("R-기준"); box = (480, 90, 1910, 618); waits = []
        if a.only == "R":
            for i in range(a.rounds):
                sh("input tap 1000 640") if i % 7 == 6 else None
                r.cut(); time.sleep(rnd.choice([.02, .1, .4, 1.2]))
                if i % 3 == 1: r.connect(setup=still()); time.sleep(rnd.choice([.03, .1, .25])); r.cut(); time.sleep(.1)   # 붙자마자 또 끊김
                r.connect(setup=still()); time.sleep(1.2); w, d = settle("R", box, ref.crop(box)); waits.append(w)
                if w < 0: shot(f"R-실패{i}"); print(f"   {i}번째 {d:.1f}% 다름", flush=True)
            result("R 끊고 붙이기", waits)
        else:
            refs = {}
            for i in range(a.rounds):
                for _ in range(rnd.randint(1, 5)): r.phone.step(rnd.choice([1, 1, -1])); r.phone.state(); time.sleep(rnd.choice([.02, .08, .2]))
                time.sleep(.9); k = r.phone.index; im = shot("N").crop(SIDE)
                if k not in refs: time.sleep(1.5); refs[k] = shot("N").crop(SIDE)
                w, d = settle("N", SIDE, refs[k]); waits.append(w)
                if w < 0: shot(f"N-실패{i}"); print(f"   {i}번째 곡 {k} {d:.1f}% 다름", flush=True)
            result("N 곡 넘기기", waits, f"(곡 {len(refs)}개)")
    else:
        pid = re.search(r"webview_devtools_remote_(\d+)", sh("cat /proc/net/unix")).group(1); r.host("forward", f"tcp:{a.cdp}", f"localabstract:webview_devtools_remote_{pid}")
        sh(HOME); time.sleep(2); sh(SPLIT + "open"); time.sleep(3); b = show()
        if not b: raise SystemExit("분할 음악 칸이 안 뜸")
        x0 = b[0]; box = (x0, 90, b[2], b[3]); tab = {"목록": 280, "앨범": 394, "가사": 510}; refs, waits = {}, []; cur = "가사"
        go = lambda t: sh(f"input tap {x0 + tab[t]} 50"); go(cur); time.sleep(1.5); first = windows()[1]
        looks = [("none", "day"), ("none", "night"), ("citypop", "day"), ("citypop", "night")]; look = None
        for i in range(a.rounds):
            if a.only == "T":
                look = rnd.choice([x for x in looks if x != look]); js(f"(K8Home.setSeasonTheme('{look[0]}'),K8Home.setThemeLightMode('{look[1]}'),1)"); sh('am broadcast -a ' + CAR[look[1]])   # 분할 칸은 차의 낮밤 신호를 따른다
                if i % 3 == 0: cur = rnd.choice(list(tab)); time.sleep(rnd.choice([0, .2, .5])); go(cur)
            else:
                k = rnd.randrange(4)
                if k == 0: sh(SPLIT + "close"); time.sleep(rnd.choice([.1, .4, 1])); sh(SPLIT + "open"); time.sleep(1.2)
                elif k == 1: sh("input swipe 1600 560 1600 220 150"); time.sleep(.6)
                elif k == 2: sh("input swipe 1600 220 1600 560 150; input swipe 1600 560 1600 220 150"); time.sleep(.6)
                if not show(): raise SystemExit('음악 칸을 못 찾음')
                cur = rnd.choice(list(tab)); go(cur)
            time.sleep(1.3); key = (look, cur)
            if key not in refs:
                time.sleep(1.5); refs[key] = shot(f"{a.only}-기준-{'-'.join(map(str, look or ['그대로']))}-{cur}").crop(box); continue
            w, d = settle(a.only, box, refs[key]); waits.append(w)
            if w < 0: shot(f"{a.only}-실패{i}"); print(f"   {i}번째 {key} {d:.1f}% 다름", flush=True)
        result({"T": "T 가사 분할에서 낮밤·테마 바꾸기", "S": "S 분할 여닫기·탭"}[a.only], waits, f"(기준 {len(refs)}장, 우리 창 {first} → {windows()[1]})")
        js("(K8Home.setSeasonTheme('none'),K8Home.setThemeLightMode('auto'),1)"); sh(SPLIT + "close")
    r.cut(); log = sh("logcat -d -v brief"); dead = "FATAL EXCEPTION" in log or "ANR in " + PKG in log
    if dead: bad.append("죽음")
    print("CYCLE_OK" if not bad else f"CYCLE_FAIL {bad}"); raise SystemExit(bool(bad))


if __name__ == "__main__":
    main()
