"""Android 4.4 에뮬레이터의 실제 앱 + PC 가짜 서버(실제 Code.gs)로 진단 전송을 시험한다. 바깥으로 보내지 않는다.

앱은 보낼 수 없는 시험 주소(LOCALTEST_DISABLED)로 빌드하고, 시험 도구(probe)가 주소를 PC 로 바꾼다.
먼저: python build.py --sdk <SDK> --jdk <JDK> --drive-profile owner --drive-offline
사용: python tools/drive_reports/emu_reports.py --serial emulator-5596   (에뮬레이터 데이터 연결·시각을 바꿨다가 되돌린다)
"""
import argparse, json, os, re, shutil, subprocess, sys, tempfile, time, urllib.request
from pathlib import Path
ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "tools"))
from helper_exsl_emu import Adb, DEFAULT_JDK, DEFAULT_SDK
OFF = ROOT / "private/drive-reports/offline-only"
APP = "io.github.k8home"
QUEUE = f"/data/data/{APP}/app_reports_owner"
bad = []

def ok(name, cond, note=""):
    print(("  통과 " if cond else "  실패 ") + name + (f" — {note}" if note != "" else ""), flush=True)
    if not cond: bad.append(name)

def build_probe(sdk, jdk, out):
    tools, jar = sdk / "build-tools/35.0.1", sdk / "platforms/android-19/android.jar"
    here = Path(__file__).resolve().parent / "probe"
    run = lambda *c: subprocess.run([str(x) for x in c], check=True, capture_output=True)
    with tempfile.TemporaryDirectory() as t:
        t = Path(t); shutil.copyfile(jar, t / "android.jar"); (t / "app").mkdir(); (t / "o").mkdir()
        src = [ROOT / "src/io/github/k8home" / f for f in ("DriveReports.java", "ReportQueue.java")]
        # 앱 클래스는 이름만 빌려 컴파일하고 probe 에는 시험 클래스만 넣는다
        run(jdk / "bin/javac", "-encoding", "UTF-8", "-source", "8", "-target", "8", "-Xlint:-options", "-bootclasspath",
            os.pathsep.join([str(t / "android.jar"), str(ROOT / "stubs")]), "-sourcepath",
            os.pathsep.join([str(ROOT / "src"), str(ROOT / "stubs")]), "-implicit:class", "-d", t / "app", *src, here / "DriveProbe.java")
        mine = sorted((t / "app/io/github/k8home").glob("DriveProbe*.class"))
        run(jdk / "bin/java", "-cp", tools / "lib/d8.jar", "com.android.tools.r8.D8", "--min-api", "19", "--lib", t / "android.jar",
            "--classpath", t / "app", "--output", t / "o", *mine)
        run(tools / "aapt2.exe" if os.name == "nt" else tools / "aapt2", "link", "-o", t / "u.apk", "--manifest", here / "AndroidManifest.xml", "-I", t / "android.jar")
        import zipfile
        with zipfile.ZipFile(t / "u.apk", "a", zipfile.ZIP_DEFLATED) as z: z.write(t / "o/classes.dex", "classes.dex")
        shutil.copyfile(ROOT / "private/k8-home.p12" if (ROOT / "private/k8-home.p12").exists() else KEY, t / "k.p12")
        run(jdk / "bin/java", "-jar", tools / "lib/apksigner.jar", "sign", "--ks", t / "k.p12", "--ks-key-alias", "k8home",
            "--ks-pass", "pass:android", "--v1-signing-enabled", "true", "--out", out, t / "u.apk")

def main():
    global KEY
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--serial", required=True); ap.add_argument("--port", type=int, default=18743)
    ap.add_argument("--only", default="", help="시험 이름(쉼표): boot,offline,repeat,lost,clock,down,load")
    a = ap.parse_args()
    if not re.fullmatch(r"emulator-\d+", a.serial): raise SystemExit("에뮬레이터 전용")
    if "LOCALTEST_DISABLED_" not in (OFF / "owner.json").read_text(): raise SystemExit("보낼 수 없는 시험 설정이 아님")
    import importlib.util
    spec = importlib.util.spec_from_file_location("k8build", ROOT / "build.py"); m = importlib.util.module_from_spec(spec); spec.loader.exec_module(m)
    KEY = getattr(m, "KEY", None) or next(p for p in (ROOT / "build/k8-home.p12", ROOT / "private/k8-home.p12", ROOT / ".build/k8-home.p12") if p.exists())
    adb = Adb(DEFAULT_SDK / "platform-tools" / ("adb.exe" if os.name == "nt" else "adb"), a.serial)
    host = lambda *c: subprocess.run(adb.base + [str(x) for x in c], capture_output=True, text=True, encoding="utf-8", errors="replace")
    want = lambda n: not a.only or n in a.only.split(",")
    probe = OFF / "probe.apk"
    build_probe(DEFAULT_SDK, DEFAULT_JDK, probe)
    for f in (OFF / "owner-offline.apk", probe):
        host("push", f, "/data/local/tmp/t.apk"); r = adb.sh("pm install -r /data/local/tmp/t.apk")
        if "Success" not in r: raise SystemExit("설치 실패: " + r[-300:])
    node = shutil.which("node") or str(Path(os.environ["LOCALAPPDATA"]) / "k8-tools/node/node.exe")
    srv = subprocess.Popen([node, str(Path(__file__).with_name("fake_server.cjs")), str(a.port), str(OFF)], stdout=subprocess.PIPE, text=True)
    assert srv.stdout.readline().strip() == "ready"
    web = lambda p: urllib.request.urlopen(f"http://127.0.0.1:{a.port}{p}", timeout=5).read().decode()
    stats = lambda: json.loads(web("/stats"))
    def probe_run(**k):
        args = " ".join(f"-e {x} {y}" for x, y in dict(port=a.port, **k).items())
        r = adb.sh(f"am instrument -w -r {args} io.github.k8driveprobe/{APP}.DriveProbe", check=False, timeout=150)
        return dict(re.findall(r"INSTRUMENTATION_RESULT: (\w+)=(.*)", r)) or {"dead": r[-200:]}
    def reset(mode="ok"):
        adb.sh(f"am force-stop {APP}"); adb.sh(f"rm {QUEUE}/* 2>/dev/null", check=False); web("/mode?m=" + mode)
    names = lambda: [n for n in adb.sh(f"ls {QUEUE}", check=False).split() if n.endswith(".json")]
    uptime = lambda: float(adb.sh("cat /proc/uptime").split()[0])
    def data(on):
        adb.sh("svc data " + ("enable" if on else "disable"))
        for _ in range(30):
            up = "CONNECTED" in re.sub("DISCONNECTED", "", "".join(l for l in adb.sh("dumpsys connectivity").splitlines() if "mobile" in l and "state:" in l)[:400])
            if up == on: return True
            time.sleep(0.5)
        return False
    try:
        if want("boot"):
            print("[시동 3분]"); reset(); up = uptime()
            if up > 165: print("  건너뜀: 켠 지 %.0f초 (에뮬레이터를 새로 켜고 바로 돌릴 것)" % up)
            else:
                before = stats()["requests"]; r = probe_run(marks=1, kick=1, secs=8)
                ok("켠 지 3분 안에는 보내지 않고 보관", stats()["requests"] == before and len(names()) == 1, r.get("queue"))
        while uptime() < 181: time.sleep(2)
        if want("repeat"):
            print("[반복 오류]"); reset("down")
            for i in range(4): probe_run(crash=1)
            probe_run(crash=2); n = names(); ok("같은 오류 4번 + 다른 오류 1번 = 2건", len(n) == 2 and any("-4-" in x for x in n), n)
            reset_mode = web("/mode?m=ok"); seen = len(stats()["files"]); r = probe_run(kick=1, drain=1, secs=20); new = stats()["files"][seen:]
            ok("다시 켜면 모두 보내고 비움", len(new) == 2 and r.get("queue") == "[]", r)
            ok("반복 횟수 4가 서버에 남음", any("반복 횟수  4" in f["text"] for f in new))
            ok("오류 원문은 보내지 않음", all("DO_NOT_EXPORT" not in f["text"] for f in stats()["files"]) and "DO_NOT" not in adb.sh(f"cat {QUEUE}/* 2>/dev/null", check=False))
            ok("코드 위치는 남음", all("DriveProbe.boom:" in f["text"] for f in new))
        if want("offline"):
            print("[인터넷 끊김]"); reset(); ok("데이터 끄기", data(False)); before = stats()["requests"]
            r = probe_run(marks=1, kick=1, secs=8); ok("끊긴 동안 시도하지 않고 보관", stats()["requests"] == before and len(names()) == 1, r.get("queue"))
            import threading
            box = {}; t = threading.Thread(target=lambda: box.update(probe_run(kick=1, drain=1, secs=60))); t.start()
            time.sleep(6); on = time.time(); up = data(True); t.join()
            ok("연결되면 앱을 다시 켜지 않아도 스스로 보냄", up and box.get("queue") == "[]" and stats()["requests"] == before + 1, f"{time.time() - on:.0f}초 {box}")
        if want("lost"):
            print("[응답 유실]"); reset("lost"); s0 = stats()
            r = probe_run(marks=1, kick=1, drain=1, secs=60); s = stats()
            ok("다시 보내도 서버에는 한 건", s["requests"] - s0["requests"] == 2 and len(s["files"]) - len(s0["files"]) == 1 and r.get("queue") == "[]", r)
        if want("down"):
            print("[서버 멈춤]"); reset("error"); before = stats()["requests"]
            r = probe_run(marks=3, kick=1, secs=20); n = stats()["requests"] - before
            ok("20초 동안 한 번만 시도하고 3건 보관", n == 1 and len(names()) == 3, f"시도 {n} {r}")
            ok("쉬는 동안 전송 스레드 없음", r.get("threads", "?/?").endswith("/0"), r.get("threads"))
        if want("clock"):
            print("[차 시계 오류]"); reset(); real = time.time()
            adb.sh("date -s 20260101.183000"); before = stats()["requests"]
            probe_run(crash=1); r = probe_run(kick=1, secs=8)
            ok("시계가 1월 1일이면 보내지 않고 보관", stats()["requests"] == before and len(names()) == 1, r.get("queue"))
            adb.sh("date -s " + time.strftime("%Y%m%d.%H%M%S", time.localtime())); seen = len(stats()["files"])
            r = probe_run(kick=1, drain=1, secs=20); new = stats()["files"][seen:]
            ok("시계가 맞으면 지우지 않고 보냄", len(new) == 1 and r.get("queue") == "[]" and "차 시계가 맞기 전" in new[0]["text"], r)
        if want("load"):
            print("[부담]"); reset("error")
            adb.sh(f"am start -n {APP}/.HomeActivity"); time.sleep(12)
            pid = adb.sh("ps | grep io.github.k8home").split()[1]
            cpu = lambda: sum(int(x) for x in adb.sh(f"cat /proc/{pid}/stat").rsplit(")", 1)[1].split()[11:13]) * 10
            c0 = cpu(); time.sleep(15); idle = cpu() - c0
            pss = re.search(r"TOTAL\s+(\d+)", adb.sh(f"dumpsys meminfo {pid}")); print(f"  홈 켜 둔 상태 CPU {idle}ms/15초, 메모리 {int(pss[1]) // 1024}MB (전송 기능 포함 앱 전체)")
            ok("대기 중 전송 스레드 없음", "k8-reports" not in adb.sh(f"cat /proc/{pid}/task/*/comm", check=False))
    finally:
        adb.sh("date -s " + time.strftime("%Y%m%d.%H%M%S", time.localtime()), check=False); data(True)
        adb.sh("am force-stop " + APP, check=False); srv.kill()
    print("EMU_REPORTS_OK" if not bad else "EMU_REPORTS_FAIL " + ", ".join(bad)); raise SystemExit(bool(bad))

if __name__ == "__main__": main()
