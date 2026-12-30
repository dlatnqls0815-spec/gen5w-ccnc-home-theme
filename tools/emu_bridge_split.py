#!/usr/bin/env python3
"""지도 분할 칸의 '스마트폰 음악'(BridgeSplitHost) 시험. 에뮬레이터 전용.

가짜 휴대폰을 붙이고 분할 칸을 실제로 누르고 민다.
  1 열기·칸 넘겨 띄우기  2 목록·앨범·가사 오가기  3 곡 고르기  4 끊김→재연결  5 표지 유실 복구
  6 가사 10초 그리기 시간  7 여닫기·페이지 넘기기 N번 뒤 메모리·창 수
사용: python tools/emu_bridge_split.py --serial emulator-5584 [--only 123] [--rounds 12] [--out private/emu/bsplit]
"""
import argparse, re, sys, time
from pathlib import Path
from emu_bridge_stress import Phone, es, lit, far, PKG, OPEN, HOME, ROOT  # noqa: F401
from PIL import Image

SPLIT = "am startservice -n io.github.k8home/.NavBarService -a io.github.k8home.action.EMU_SPLIT --es op "
WIN = "K8HomeBridgeSplit"


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--serial", required=True); ap.add_argument("--only", default="1234567")
    ap.add_argument("--port", type=int, default=47834); ap.add_argument("--rounds", type=int, default=12)
    ap.add_argument("--out", default=str(ROOT / "private/emu/bsplit"))
    a = ap.parse_args()
    if not re.fullmatch(r"emulator-\d+", a.serial): raise SystemExit("에뮬레이터에서만 돌린다")
    r = es.Rig(a); sh = r.sh; bad = []

    def shot(name):
        p = Path(a.out) / (name + ".png"); p.parent.mkdir(parents=True, exist_ok=True)
        sh("screencap -p /data/local/tmp/bq.png"); r.host("pull", "/data/local/tmp/bq.png", str(p))
        return Image.open(p).convert("RGB")

    def check(name, ok, note=""):
        print(("통과 " if ok else "실패 ") + name + (" — " + note if note else ""), flush=True)
        if not ok: bad.append(name)

    def rect():  # 보이는 분할 음악 창의 자리
        m = re.search(WIN + r"[\s\S]*?(?=\n  Window #|\Z)", sh("dumpsys window windows"))
        if not m or "mViewVisibility=0x0" not in m.group(0): return None
        f = re.search(r"mFrame=\[(\d+),(\d+)\]\[(\d+),(\d+)\]", m.group(0)); al = re.search(r"alpha=([\d.]+)", m.group(0))
        return tuple(map(int, f.groups())) if f and not (al and float(al.group(1)) < .05) else None

    def flip(up=True):
        y = (560, 220) if up else (220, 560); sh(f"input swipe {px} {y[0]} {px} {y[1]} 150"); time.sleep(1)

    def show():
        for _ in range(8):
            if rect(): return rect()
            flip()
        return rect()

    def pid(): return next((x.split()[1] for x in sh("ps").split("\n") if x.strip().endswith(PKG)), "")

    def mem():
        sh(f"kill -10 {pid()}; sleep 1"); t = sh(f"dumpsys meminfo {PKG}"); w = sh("dumpsys window windows")
        return int(re.search(r"TOTAL\s+(\d+)", t).group(1)), len(set(re.findall(r"Window\{\w+ \S+ (K8Home\w+)\}", w)))

    def alive():
        log = sh("logcat -d -v brief"); return "FATAL EXCEPTION" not in log and "ANR in " + PKG not in log

    px = 1600
    sh(f"logcat -c; am force-stop {PKG}; setprop debug.hwui.profile true; {OPEN}"); time.sleep(8)
    r.host("forward", f"tcp:{a.port}", "tcp:47821"); r.connect(); time.sleep(2)
    sh(HOME); time.sleep(2); sh(SPLIT + "open"); time.sleep(3)
    box = show(); shot("1"); check("1 분할 칸에 스마트폰 음악이 뜬다", bool(box), str(box))
    if not box: raise SystemExit(1)
    x0, y0, x1, y1 = box; px = (x0 + x1) // 2
    tap = lambda x, y, w=1.2: (sh(f"input tap {x0 + x} {y}"), time.sleep(w))
    LIST, ALBUM, LYR = (280, 50), (394, 50), (510, 50)   # 목록 모양과 재생 모양에서 모두 맞는 자리
    art = lambda im, row: lit(im.crop((x0 + 18, 148 + 83 * row, x0 + 70, 198 + 83 * row)))
    want = lambda k: k in a.only

    def again(setup=None):
        r.cut(); time.sleep(1); r.connect(setup=setup); time.sleep(2.5)

    if want("2"):
        tap(*LIST); one = shot("2-목록"); tap(*ALBUM); two = shot("2-앨범"); tap(*LYR); three = shot("2-가사"); tap(*LIST); back = shot("2-목록2")
        c = lambda im: im.crop((x0, 90, x1, 460))
        check("2 목록·앨범·가사를 오가면 제 모습으로", far(c(one), c(two)) > 5 and far(c(two), c(three)) > 5 and far(c(one), c(back)) < 1, f"목록 되돌아옴 {far(c(one), c(back)):.2f}%")
    if want("3"):
        tap(*LIST); tap(300, 257, 1.8); tap(300, 340, 1.5); n = r.phone.index; shot("3")
        tap(560, 566, 1); m = r.phone.index
        check("3 폴더 안 곡을 고르고 다음 곡으로", n == 2 and m == 3, f"고른 곡 {n}, 다음 {m}, 요청 {r.phone.asked}")
        again(lambda p: p.late.update(drive=1.6)); home = shot("3-처음")
        tap(300, 257, .4); tap(300, 257, .1)
        asked = list(r.phone.asked); tap(*LIST); time.sleep(2.5); shot("3-늦은답"); check("3 늦은 답에도 죽지 않는다", alive(), str(asked)); again()
    if want("4"):
        tap(*LIST); base = shot("4-전"); r.cut(); time.sleep(1.5); off = shot("4-끊김"); r.connect(); time.sleep(3); on = shot("4-다시")
        c = lambda im: im.crop((x0, 90, x1, 460)); d = far(c(base), c(on))
        check("4 끊기면 안내, 다시 붙으면 목록", far(c(base), c(off)) > 3 and art(on, 1), f"다시 붙은 뒤 다른 곳 {d:.2f}%")
        again(lambda p: p.drop.add("")); again(); check("4 목록 받다 끊겨도 다시 받는다", art(shot("4-받다끊김"), 1), str(r.phone.asked))
    if want("5"):
        tap(*LIST); sh(SPLIT + "close"); r.cut(); sh(f"am force-stop {PKG}; {OPEN}"); time.sleep(7); r.connect(setup=lambda p: setattr(p, "lose_art", True)); sh(HOME); time.sleep(1.5); sh(SPLIT + "open"); time.sleep(3)
        show(); was = art(shot("5-유실"), 1); r.phone.lose_art = False
        for _ in range(18): time.sleep(1); r.phone.state()
        now = art(shot("5-복구"), 1); check("5 표지 답을 잃어도 다시 나타난다", not was and now, f"처음 {was}, 나중 {now}")
    if want("6"):
        tap(*LYR); time.sleep(1); sh(f"dumpsys gfxinfo {PKG} >/dev/null"); j = r.jiffies(); time.sleep(2); per = []
        for _ in range(4):
            time.sleep(2); per += [sum(map(float, m)) for m in re.findall(r"^\s+([\d.]+)\s+([\d.]+)\s+([\d.]+)\s*$", sh(f"dumpsys gfxinfo {PKG}"), re.M)]
        cpu = (r.jiffies() - j) / 10; per.sort()
        print(f"   가사 10초: {len(per)}장, 중간 {per[len(per)//2]:.1f}ms, 상위5% {per[int(len(per)*.95)]:.1f}ms, 최대 {per[-1]:.1f}ms, CPU 약 {cpu:.1f}%")
        check("6 가사가 흐른다", len(per) > 20 and alive())
    if want("7"):
        tap(*LIST); marks = [mem()]
        for i in range(a.rounds):
            k = i % 4
            if k == 0: flip(True); flip(False)
            elif k == 1: sh(SPLIT + "close"); time.sleep(1); sh(SPLIT + "open"); time.sleep(1.5); show()
            elif k == 2: tap(*ALBUM, .5); tap(*LYR, .5); r.phone.step(1); r.phone.state(); tap(*LIST, .5)
            else: r.cut(); time.sleep(.4); r.connect(); time.sleep(1)
            if (i + 1) % max(1, a.rounds // 3) == 0: marks.append(mem())
        ok = bool(show()); time.sleep(1); im = shot("7"); print("   메모리(kB)/우리 창 수:", " → ".join("%d/%d" % m for m in marks))
        check("7 여닫고 넘겨도 멀쩡하다", ok and art(im, 1) and alive() and marks[-1][0] < marks[1][0] * 1.12 + 4000 and marks[-1][1] <= marks[1][1])
    r.cut(); sh(SPLIT + "close"); check("0 죽거나 멈추지 않는다", alive())
    print("BSPLIT_OK" if not bad else f"BSPLIT_FAIL {len(bad)}: {bad}")
    raise SystemExit(bool(bad))


if __name__ == "__main__":
    main()
