"""Android 4.4 에뮬레이터의 실제 앱에서 실제 구글 수신기로 가짜 기록을 보낸다. 사용자가 승인한 때만 쓴다.

에뮬레이터 전용. 실차 로그는 다루지 않는다. 드라이브에 owner 1건, guest 는 동의한 1건만 남아야 한다.
먼저: python build.py ... --drive-profile owner / guest,  에뮬레이터는 켠 지 3분이 지나야 한다.
사용: python tools/drive_reports/emu_live.py --serial emulator-5596 --send-synthetic --only owner|agree|deny|timeout
"""
import argparse, re, subprocess, threading, time
import emu_reports as E

DIR = E.ROOT / "private/drive-reports"
SHOT = E.ROOT / "private/emu/reports"

def main():
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--serial", required=True); ap.add_argument("--send-synthetic", action="store_true", required=True)
    ap.add_argument("--only", default="owner,agree,deny,timeout"); a = ap.parse_args()
    if not re.fullmatch(r"emulator-\d+", a.serial): raise SystemExit("에뮬레이터 전용")
    E.KEY = next(p for p in (E.ROOT / "build/k8-home.p12", E.ROOT / "private/k8-home.p12", E.ROOT / ".build/k8-home.p12") if p.exists())
    adb = E.Adb(E.DEFAULT_SDK / "platform-tools/adb.exe", a.serial)
    host = lambda *c: subprocess.run(adb.base + [str(x) for x in c], capture_output=True, text=True, encoding="utf-8", errors="replace")
    if float(adb.sh("cat /proc/uptime").split()[0]) < 185: raise SystemExit("켠 지 3분이 지나야 함")
    probe = DIR / "offline-only/probe.apk"; E.build_probe(E.DEFAULT_SDK, E.DEFAULT_JDK, probe)
    def install(f):
        host("push", f, "/data/local/tmp/t.apk"); r = adb.sh("pm install -r /data/local/tmp/t.apk", check=False)
        if "Success" not in r: raise SystemExit("설치 실패: " + r[-300:])
    install(DIR / "owner/k8home-1.0.193.apk"); install(probe)
    def count(role): return len([n for n in adb.sh(f"ls /data/data/{E.APP}/app_reports_{role}", check=False).split() if n.endswith(".json")])
    def start(role, secs):
        adb.sh(f"am force-stop {E.APP}"); adb.sh(f"rm /data/data/{E.APP}/app_reports_{role}/* 2>/dev/null", check=False)
        box = {}
        def go():
            r = adb.sh(f"am instrument -w -r -e live 1 -e bug 1 -e secs {secs} io.github.k8driveprobe/{E.APP}.DriveProbe", check=False, timeout=secs + 60)
            box.update(dict(re.findall(r"INSTRUMENTATION_RESULT: (\w+)=(.*)", r)) or {"dead": r[-300:]})
        t = threading.Thread(target=go); t.start(); return t, box
    def shot(name): adb.sh(f"screencap -p /data/local/tmp/{name}.png"); host("pull", f"/data/local/tmp/{name}.png", SHOT / f"{name}.png")
    def find(text):
        adb.sh("uiautomator dump /data/local/tmp/ui.xml", check=False)
        m = re.search(r'text="%s"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"' % re.escape(text), adb.sh("cat /data/local/tmp/ui.xml", check=False))
        return m and ((int(m[1]) + int(m[3])) // 2, (int(m[2]) + int(m[4])) // 2)
    def wait(text, secs):
        end = time.time() + secs
        while time.time() < end:
            p = find(text)
            if p: return p
            time.sleep(0.5)
    want = a.only.split(",")
    if "owner" in want:
        print("[내 차용: 버그 기록 → 실제 드라이브]"); t, box = start("owner", 25); peak = 0
        while t.is_alive():
            peak = max(peak, count("owner")); time.sleep(0.3)
        E.ok("대기열에 1건 담겼다가 저장 확인 뒤 비워짐", peak == 1 and box.get("queue") == "[]", f"최대 {peak}건, {box}")
    if set(want) & {"agree", "deny", "timeout"}: install(DIR / "guest/k8home-1.0.193.apk")
    for name, button, secs in (("deny", "차에만 저장", 12), ("agree", "동의하고 보내기", 30), ("timeout", None, 78)):
        if name not in want: continue
        print(f"[다른 차주용: {button or '아무것도 안 누름'}]"); t, box = start("guest", secs)
        p = wait(button or "동의하고 보내기", 25); shown = time.time(); shot("consent-" + name)
        E.ok("동의창이 뜨고, 누르기 전에는 담기지 않음", bool(p) and count("guest") == 0)
        peak = 0
        if p and button: adb.sh(f"input tap {p[0]} {p[1]}")
        if name == "timeout":
            time.sleep(40); E.ok("40초 뒤에도 떠 있음", bool(find("동의하고 보내기")))
            while time.time() - shown < 70 and find("동의하고 보내기"): time.sleep(1)
            E.ok("60초쯤 스스로 닫힘", not find("동의하고 보내기"), f"{time.time() - shown:.0f}초")
        while t.is_alive():
            peak = max(peak, count("guest")); time.sleep(0.3)
        if name == "agree": E.ok("동의하면 1건 보내고 비움", peak == 1 and box.get("queue") == "[]", f"최대 {peak}건, {box}")
        else: E.ok("대기열에 아무것도 담기지 않음(전송 없음)", peak == 0 and box.get("queue") == "[]", box)
    adb.sh("am force-stop " + E.APP, check=False)
    print("EMU_LIVE_OK" if not E.bad else "EMU_LIVE_FAIL " + ", ".join(E.bad)); raise SystemExit(bool(E.bad))

if __name__ == "__main__": main()
