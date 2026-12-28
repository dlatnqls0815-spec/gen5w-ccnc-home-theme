"""앱 멈춤·분할 화면·도우미 오류의 자동 감지 → 요약 → 전송을 Android 4.4 에뮬레이터와 PC 가짜 서버로 시험한다. 바깥으로 보내지 않는다.

앱 멈춤은 진짜로 만든다(앱을 얼린 채 화면을 눌러 순정 '응답 없음'을 일으킴). 분할·도우미 오류는 같은 형식의 기록 줄로 만든다.
먼저: python build.py ... --drive-profile owner --drive-offline
사용: python tools/drive_reports/emu_faults.py --serial emulator-5596
"""
import argparse, json, os, re, shutil, subprocess, tempfile, time, urllib.request
from pathlib import Path
import emu_reports as E
from helper_exsl_emu import compile_dex
ok, ROOT, APP = E.ok, E.ROOT, E.APP
REAL, DATA, CL = "/data/nemesis/apps/k8home.install", "/data/nemesis/logs/k8home.keys", "/data/local/tmp/k8ft"

def main():
    ap = argparse.ArgumentParser(description=__doc__); ap.add_argument("--serial", required=True); ap.add_argument("--port", type=int, default=18744); a = ap.parse_args()
    if not re.fullmatch(r"emulator-\d+", a.serial): raise SystemExit("에뮬레이터 전용")
    if "LOCALTEST_DISABLED_" not in (E.OFF / "owner.json").read_text(): raise SystemExit("보낼 수 없는 시험 설정이 아님")
    E.KEY = next(p for p in (ROOT / "build/k8-home.p12", ROOT / "private/k8-home.p12", ROOT / ".build/k8-home.p12") if p.exists())
    adb = E.Adb(E.DEFAULT_SDK / "platform-tools/adb.exe", a.serial); sh = lambda c, **k: adb.sh(c, check=False, **k)
    if float(sh("cat /proc/uptime").split()[0]) < 185: raise SystemExit("켠 지 3분이 지나야 함")
    pids = lambda w: re.findall(r"/proc/(\d+)/cmdline", sh(f"grep -l '{w}' /proc/[0-9]*/cmdline 2>/dev/null"))
    helper = lambda: (pids("k8home.helper.KeyHelpe[r]") or [None])[0]
    def kill_helper():
        for p in pids("k8home.helper.KeyHelpe[r]") + pids("k8home.helper.UsbCopie[r]"): sh(f"kill -9 {p}")
    def launch():
        adb.popen(f"sh {REAL}/svc/keys.sh")
        for _ in range(40):
            time.sleep(0.5)
            if helper() and "@k8home.keys" in sh("cat /proc/net/unix"): return
        raise SystemExit("도우미가 안 뜸 " + sh(f"tail -5 {DATA}/keys.log"))
    def rows():
        """도우미가 들고 있는 것 + 앱이 이미 가져가 대기열에 둔 것(앱은 켜지고 1분 뒤 스스로 가져간다)."""
        have = [l.strip().split("|")[1:] for l in sh(f"cat {DATA}/faults.txt 2>/dev/null").splitlines() if l.count("|") == 4]
        for s in re.findall(r"\{.*?\}", sh(f"cat /data/data/{APP}/app_reports_owner/*.json 2>/dev/null")):
            d = json.loads(s); have.append([str(d["time"]), str(d["uptime"]), d["error"], ",".join(d["frames"])])
        return have
    def wait(n, secs):
        end = time.time() + secs
        while time.time() < end and len(rows()) < n: time.sleep(1)
        return rows()
    def cpu(p): f = sh(f"cat /proc/{p}/stat").rsplit(")", 1)[-1].split(); return (int(f[11]) + int(f[12])) * 10
    srv = None
    with tempfile.TemporaryDirectory() as t:
        t = Path(t); dex = compile_dex(E.DEFAULT_JDK, E.DEFAULT_SDK, t); E.build_probe(E.DEFAULT_SDK, E.DEFAULT_JDK, t / "probe.apk")
        for f in (E.OFF / "owner-offline.apk", t / "probe.apk"):
            adb.push(f, "/data/local/tmp/t.apk"); r = sh("pm install -r /data/local/tmp/t.apk")
            if "Success" not in r: raise SystemExit("설치 실패: " + r[-300:])
        kill_helper(); sh(f"am force-stop {APP}; rm -rf {REAL} {DATA}/faults.txt {DATA}/blackbox /data/data/{APP}/app_reports_owner/*; mkdir -p {REAL}/svc {REAL}/bin; logcat -c")
        adb.push(ROOT / "nemesis/svc/keys.sh", REAL + "/svc/keys.sh"); adb.push(dex, REAL + "/bin/k8home-keys.dex")
        sh(f"mkdir -p {DATA}; chmod 777 {DATA}; chmod 755 {REAL}/svc/keys.sh; chmod 644 {REAL}/bin/k8home-keys.dex")
        try:
            launch(); sh(f"am start -n {APP}/.HomeActivity"); time.sleep(14)
            print("[진짜 앱 멈춤]")
            # 얼리고 누른다. 순정이 기록 파일을 만들기 시작하면 녹여서 앱이 자기 위치를 적게 한다(실제 멈춤에서는 순정이 바로 받아 적는다)
            for attempt in range(2):
                pid = next(l.split()[1] for l in sh("ps").splitlines() if l.rstrip().endswith(" " + APP))
                sh(f"rm -f /data/anr/traces.txt; kill -STOP {pid}; (input tap 900 300 &); sleep 1; (input tap 900 320 &); i=0; while [ $i -lt 15 ] && [ ! -s /data/anr/traces.txt ]; do sleep 1; i=$((i+1)); done; kill -CONT {pid}", timeout=40)
                if sh("ls /data/anr/traces.txt 2>/dev/null").strip(): break
                time.sleep(5)
            r = wait(1, 35); print("   ", r, "|", sh("logcat -d -s ActivityManager:E | grep -m2 -E 'ANR in|Reason'").replace("\n", " ")[:260])
            ok("순정 '응답 없음'을 테마 멈춤으로 알아봄", len(r) == 1 and r[0][2] == "ThemeAnrInputError")
            ok("메인 스레드 위치가 담김", bool(r) and "." in r[0][3], sh("ls -l /data/anr").strip()[-120:])
            print("[분할 화면·도우미 오류]")
            sh("log -p e -t AndroidRuntime \"FATAL EXCEPTION: main\nProcess: com.mobis.splitscreen.right, PID: 1131\njava.lang.IllegalStateException: DO_NOT_EXPORT 010-1234-5678\n\tat kr.blackr.split.hook.StockPanelEntry.show(StockPanelEntry.java:88)\"")
            sh("log -p i -t DEBUG \"pid: 9, tid: 9, name: ps  >>> ps <<<\nsignal 13 (SIGPIPE), code -6\"")
            sh("log -p e -t AndroidRuntime \"*** FATAL EXCEPTION IN SYSTEM PROCESS: x\njava.lang.NullPointerException\n\tat io.github.k8home.helper.NaviInfoWatch.run(NaviInfoWatch.java:12)\"")
            r = wait(3, 40); kinds = sorted(x[2] for x in r)
            ok("분할·도우미 오류를 구분하고 ps 종료는 무시", kinds == ["HelperNullPointerException", "SplitHostIllegalStateException", "ThemeAnrInputError"], kinds)
            box = sh(f"cat {DATA}/blackbox/bb-*.log")
            ok("USB 로그에도 요약 줄이 남음", box.count("◆ 자동 감지") == 3)
            kill_helper(); launch(); time.sleep(22)
            ok("도우미가 다시 떠도 같은 오류를 또 세지 않음", len(rows()) == 3, len(rows()))
            print("[가져와서 보내기: 가짜 서버]")
            node = shutil.which("node") or str(Path(os.environ["LOCALAPPDATA"]) / "k8-tools/node/node.exe")
            srv = subprocess.Popen([node, str(Path(__file__).with_name("fake_server.cjs")), str(a.port), str(E.OFF)], stdout=subprocess.PIPE, text=True); srv.stdout.readline()
            sh(f"am force-stop {APP}")
            out = sh(f"am instrument -w -r -e port {a.port} -e pull 1 -e kick 1 -e drain 1 -e secs 30 io.github.k8driveprobe/{APP}.DriveProbe", timeout=120)
            files = json.loads(urllib.request.urlopen(f"http://127.0.0.1:{a.port}/stats", timeout=5).read())["files"]
            text = "\n".join(f["text"] for f in files)
            ok("3건 모두 저장되고 대기열이 빔", len(files) == 3 and "queue=[]" in out, f"{len(files)}건 " + " ".join(re.findall(r"RESULT: (.*)", out)))
            ok("종류와 코드 위치가 서버에 남음", all(k in text for k in kinds) and "StockPanelEntry.show:88" in text)
            ok("오류 원문·전화번호 없음", "DO_NOT_EXPORT" not in text + sh(f"cat {DATA}/faults.txt 2>/dev/null") and "010-1234" not in text)
            ok("도우미·앱 보관이 모두 비워짐", not rows())
            (ROOT / "private/emu/reports/faults.txt").write_text(text, encoding="utf8")
            p = helper(); c0 = cpu(p); time.sleep(20); print(f"    쉬는 동안 도우미 CPU {(cpu(p) - c0) / 200:.2f}% (한 코어, 20초)")
        finally:
            kill_helper(); sh(f"am force-stop {APP}; rm -rf {REAL} {DATA}/faults.txt"); srv and srv.kill()
    print("EMU_FAULTS_OK" if not E.bad else "EMU_FAULTS_FAIL " + ", ".join(E.bad)); raise SystemExit(bool(E.bad))

if __name__ == "__main__": main()
