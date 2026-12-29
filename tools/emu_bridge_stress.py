#!/usr/bin/env python3
"""홈에 합쳐진 미디어 브리지(음악 화면) 끊김·꼬임·렉 시험. 에뮬레이터 전용.

가짜 휴대폰(gen5w-media-bridge/tools/mock_phone.py)을 붙이고 화면을 실제로 누르고 밀며 본다.
  1 재생 중 끊김: 재생 막대가 멈추는가          2 목록 받다 끊김: 다시 붙으면 목록이 나오는가
  3 늦게 온 폴더 답: 지금 화면을 덮지 않는가     4 다른 화면에 가려지면 쉬는가
  5 80곡 목록 넘기기: 한 장 그리는 시간           6 표지 답 유실: 다시 나타나는가
  (블루투스→와이파이 전환은 가짜 블루투스가 없어 못 본다)  8 끝내 답이 없으면 안내로 바뀌는가
  9 곡 60번 연속 넘김 뒤 화면 = 새로 켠 화면      A 섞어 쓰기 N번: 메모리·스레드·죽음
  B 별난 곡(표지 없음·긴 제목·빈 값)으로 넘어가도 앞 곡이 안 남는가
사용: python tools/emu_bridge_stress.py --serial emulator-5584 [--only 123] [--rounds 40] [--out private/emu/bridge]
"""
import argparse, hashlib, io, os, random, re, socket, sys, time
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
HERE = [Path(os.environ.get("K8_MEDIA_TOOLS", ".")), *(p / "gen5w-media-bridge/tools" for p in ROOT.parents)]
sys.path.insert(0, str(next(p for p in HERE if (p / "emu_stress.py").is_file())))
import emu_stress as es  # noqa: E402
import mock_phone as mp  # noqa: E402
from PIL import Image, ImageChops  # noqa: E402

PKG = es.PKG = "io.github.k8home"
OPEN = "am start -n io.github.k8home/.HomeActivity --ez io.github.k8home.extra.OPEN_MEDIA_BRIDGE true"
HOME = "am start -n io.github.k8home/com.android.launcher3.view.Launcher"  # 홈 앱이 둘이라 홈 키는 선택창이 뜬다
MID, SIDE, BAR, HERO = (480, 150, 1420, 618), (1446, 90, 1910, 618), (1470, 420, 1900, 480), (1624, 124, 1740, 240)


class Phone(es.Phone):
    lose_art = False

    def add_cover(self, seed):  # 진짜 휴대폰처럼 256px 표지
        src = Image.open(io.BytesIO(mp.cover(seed))).convert("RGB").resize((256, 256))
        b = io.BytesIO(); src.save(b, "JPEG", quality=60)
        data = b.getvalue(); key = hashlib.sha256(data + bytes([seed % 256])).hexdigest()[:16]
        self.images[key] = data
        return key

    def handle(self, kind, req, rid):
        if not (kind == mp.ART and self.lose_art): super().handle(kind, req, rid)


es.Phone = Phone


def lit(img):
    b = img.resize((12, 12)).tobytes()
    return sum(max(b[i:i+3]) - min(b[i:i+3]) > 40 for i in range(0, len(b), 3)) > 60


def far(a, b):
    h = ImageChops.difference(a, b).convert("L").histogram()
    return sum(h[40:]) * 100.0 / (a.size[0] * a.size[1])


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--serial", required=True); ap.add_argument("--only", default="12345689AB")
    ap.add_argument("--port", type=int, default=47833); ap.add_argument("--rounds", type=int, default=40)
    ap.add_argument("--out", default=str(ROOT / "private/emu/bridge"))
    a = ap.parse_args()
    if not re.fullmatch(r"emulator-\d+", a.serial): raise SystemExit("에뮬레이터에서만 돌린다")
    r = es.Rig(a); sh = r.sh; bad = []

    def shot(name, box=(0, 0, 1920, 720)):
        p = Path(a.out) / (name + ".png"); p.parent.mkdir(parents=True, exist_ok=True)
        sh("screencap -p /data/local/tmp/bs.png"); r.host("pull", "/data/local/tmp/bs.png", str(p))
        return Image.open(p).convert("RGB").crop(box)

    def check(name, ok, note=""):
        print(("통과 " if ok else "실패 ") + name + (" — " + note if note else ""), flush=True)
        if not ok: bad.append(name)

    def restart():
        sh(f"am force-stop {PKG}; setprop debug.hwui.profile true; {OPEN}")
        for _ in range(30):
            time.sleep(.5)
            if "47821" in sh("netstat") and "HomeActivity" in sh("dumpsys window windows | grep mCurrentFocus"): break
        time.sleep(5)
        r.host("forward", f"tcp:{a.port}", "tcp:47821")

    def pid(): return next((x.split()[1] for x in sh("ps").split("\n") if x.strip().endswith(PKG)), "")

    def mem():
        p = pid(); sh(f"kill -10 {p}; sleep 1"); t = sh(f"dumpsys meminfo {PKG}")
        v = re.search(r"Views:\s+(\d+)", t)
        return int(re.search(r"TOTAL\s+(\d+)", t).group(1)), len(sh(f"ls /proc/{p}/task").split()), int(v.group(1)) if v else 0, p

    def cpu(sec):
        j = r.jiffies(); time.sleep(sec); return (r.jiffies() - j) / sec

    def frames(cmd):
        sh(f"dumpsys gfxinfo {PKG} >/dev/null"); sh(cmd)
        return sorted(sum(map(float, m)) for m in re.findall(r"^\s+([\d.]+)\s+([\d.]+)\s+([\d.]+)\s*$", sh(f"dumpsys gfxinfo {PKG}"), re.M))

    def alive():
        log = sh("logcat -d -v brief"); return "FATAL EXCEPTION" not in log and "ANR in " + PKG not in log

    def at(i, tracks=None):
        def setup(p):
            p.playing, p.index = False, i
            if tracks: p.tracks = tracks
        return setup

    want = lambda k: k in a.only
    sh("logcat -c"); restart()
    if want("1"):
        r.connect(); time.sleep(2.5); r.cut(); time.sleep(1.5)
        one = shot("1a", BAR); time.sleep(2.2)
        check("1 끊기면 재생 막대가 멈춘다", far(one, shot("1b", BAR)) == 0)
    if want("2"):
        restart(); r.connect(setup=lambda p: p.drop.add("")); time.sleep(1.5); r.cut(); time.sleep(1); r.connect(); time.sleep(2.5)
        check("2 다시 붙으면 목록을 새로 받는다", "" in r.phone.asked and lit(shot("2", (701, 250, 891, 390))), f"요청 {r.phone.asked}"); r.cut()
    if want("3"):
        restart(); r.connect(setup=lambda p: (at(0)(p), p.late.update(drive=1.6))); time.sleep(3)
        home = shot("3a", MID); sh("input tap 796 320; sleep 0.4; input keyevent 4"); time.sleep(3)
        d = far(home, shot("3b", MID)); check("3 늦게 온 폴더 답이 첫 화면을 덮지 않는다", d < .5, f"다른 곳 {d:.1f}%, 요청 {r.phone.asked}"); r.cut()
    if want("4"):
        r.connect(); time.sleep(2); on = cpu(4); sh(HOME); time.sleep(3); off = cpu(5)
        print(f"   음악 화면에서 CPU {on:.1f}%, 홈으로 나간 뒤 {off:.1f}%"); r.cut(); time.sleep(1); idle = cpu(5)
        check("4 홈에 있으면 음악 화면은 쉰다", off < idle + 4, f"연결 끊은 홈 {idle:.1f}%"); sh(OPEN); time.sleep(2)
    if want("5"):
        restart(); r.connect(many=True); time.sleep(3); sh("input tap 796 320"); time.sleep(2)
        for n in range(2):
            v = frames("for i in 1 2 3 4; do input swipe 900 580 900 200 120; done; for i in 1 2; do input swipe 900 200 900 580 120; done")
            if v: print(f"   {n+1}번째 넘기기: {len(v)}장, 중간 {v[len(v)//2]:.1f}ms, 상위5% {v[int(len(v)*.95)]:.1f}ms, 최대 {v[-1]:.1f}ms, 16.7ms 넘음 {sum(x > 16.7 for x in v)}장")
        time.sleep(1.5); im = shot("5"); n = sum(lit(im.crop((512, y, 564, y + 12))) for y in range(260, 600, 14))
        check("5 80곡 목록을 넘긴 뒤 표지가 다 보인다", n >= 12 and alive(), f"{n}줄"); r.cut()
    if want("6"):
        restart(); r.connect(setup=lambda p: setattr(p, "lose_art", True)); time.sleep(3); was = lit(shot("6a", HERO)); r.phone.lose_art = False
        for _ in range(18): time.sleep(1); r.phone.state()
        im = shot("6b"); big, card = lit(im.crop(HERO)), lit(im.crop((701, 250, 891, 390)))
        check("6 표지 답을 잃어도 다시 나타난다", not was and big and card, f"큰 표지 {big}, 카드 {card}"); r.cut()
    if want("8"):
        restart(); r.connect(setup=lambda p: (at(0)(p), p.drop.add(""))); time.sleep(2); w = shot("8a", MID); time.sleep(12)
        check("8 답이 없으면 안내로 바뀐다", far(w, shot("8b", MID)) > .1); r.cut()

    def same(name, got, setup, limit=.5):
        r.cut(); restart(); r.connect(setup=setup); time.sleep(3); d = far(got, shot(name + "-기준", SIDE))
        check(name, d < limit and alive(), f"새로 켠 화면과 다른 곳 {d:.2f}%")
    if want("9"):
        restart(); r.connect(setup=at(0)); time.sleep(2)
        for i in range(60): r.phone.step(1); r.phone.state(); time.sleep([.03, .06, .09][i % 3])
        time.sleep(3); same("9 곡 60번 연속 넘김", shot("9", SIDE), at(r.phone.index)); r.cut()
    if want("B"):
        restart(); r.connect(setup=at(0)); base = r.phone.tracks
        odd = [("표지없음", dict(title="표지 없는 곡", artist="가수", artHash="")), ("긴제목", dict(title="아주 " + "긴 제목 " * 60, artist="긴 가수 " * 40)),
               ("빈값", dict(title=None, artist=None, artHash=None, durationMs=0))]
        for name, o in odd:
            tr = [base[0], dict(base[1], mediaId="odd", **o)]; r.cut(); time.sleep(.5); r.connect(setup=at(0, tr)); time.sleep(2.5)
            r.phone.index = 1; r.phone.state(); time.sleep(1.5); same("B 별난 곡 " + name, shot("B-" + name, SIDE), at(1, tr))
        r.cut()
    if want("A"):
        restart(); r.connect(many=True); time.sleep(3); rnd = random.Random(5); marks = [mem()]
        for i in range(a.rounds):
            k = rnd.randrange(7)
            if k < 2: r.phone.step(1); r.phone.state()
            elif k == 2: r.cut(); time.sleep(.3); r.connect(many=True)
            elif k == 3: sh(f"input tap {rnd.choice([548, 654, 760, 866, 972])} 118")
            elif k == 4: sh("input swipe 900 580 900 220 120; input swipe 900 220 900 580 120")
            elif k == 5: sh(f"input tap 230 {rnd.choice([196, 270, 344, 418, 492])}")
            else: sh(HOME + "; sleep 0.4; " + OPEN)
            time.sleep(.35)
            if (i + 1) % max(1, a.rounds // 3) == 0: marks.append(mem())
        print("   메모리(kB)/스레드/화면조각:", " → ".join("%d/%d/%d" % m[:3] for m in marks)); shot("A")
        check("A 섞어 써도 죽지 않고 늘지 않는다", alive() and marks[-1][3] == marks[0][3] and marks[-1][0] < marks[1][0] * 1.12 + 4000 and marks[-1][1] <= marks[1][1] + 6)
        r.cut()
    check("0 죽거나 멈추지 않는다", alive())
    print("BRIDGE_OK" if not bad else f"BRIDGE_FAIL {len(bad)}: {bad}")
    raise SystemExit(bool(bad))


if __name__ == "__main__":
    main()
