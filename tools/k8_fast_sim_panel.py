#!/usr/bin/env python3
"""K8 5W 듀얼 시뮬레이터 차량 버튼 컨트롤러.
- 기본: 고속 x86 에뮬레이터(k8-ccnc, 4코어 + GPU 가속, 실차 이상 속도)
- 전환 가능: 순정 5W 펌웨어 에뮬레이터(D:/AVN5W Gen5W, 순정 내비·순정 앱 확인용)
에르고 모션 시트, 무중력 시트(운전석·조수석), 공기청정, 공조 버튼을 직접 눌러 시험할 수 있습니다.
"""
import datetime
import os
import subprocess
import threading
import time
import tkinter as tk
from pathlib import Path

REPO = Path(__file__).resolve().parents[1]
FAST_PS1 = REPO / "tools" / "start_fast_emu.ps1"
SDK_ADB = Path.home() / ".local" / "share" / "android-sdk" / "platform-tools" / "adb.exe"

AVN_ROOT = Path(r"D:\AVN5W")
AVN_ADB = AVN_ROOT / "sdk" / "platform-tools" / "adb.exe"
AVN_PS1 = AVN_ROOT / "start-k8-navi.ps1"
CAP_DIR = AVN_ROOT / "captures"


class K8DualSimPanel:
    def __init__(self, root: tk.Tk):
        self.root = root
        self.root.title("K8 5W 시뮬레이터 컨트롤러 (고속 x86 + 순정 5W 겸용)")
        self.root.geometry("860x555+40+490")
        self.root.configure(bg="#141820")
        self.root.resizable(False, False)

        # 'fast' = k8-ccnc x86 (port 5580, default adb 5037)
        # 'stock5w' = D:\AVN5W Gen5W ARM (port 5592, adb 5061)
        self.mode = tk.StringVar(value="fast")
        self.connected = False

        self.drv_temp = 22.0
        self.psg_temp = 22.0
        self.blower = 3
        self.auto_on = True
        self.recirc_on = False

        self._build_ui()
        self._poll_status()

    def _adb_cfg(self):
        if self.mode.get() == "stock5w":
            env = os.environ.copy()
            env["ANDROID_ADB_SERVER_PORT"] = "5061"
            return str(AVN_ADB), ["-P", "5061", "-s", "emulator-5592"], env
        return str(SDK_ADB), ["-s", "emulator-5580"], os.environ.copy()

    def run_adb(self, *args, timeout=10):
        exe, base, env = self._adb_cfg()
        return subprocess.run(
            [exe] + base + list(args),
            env=env,
            capture_output=True,
            text=True,
            timeout=timeout,
            creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0),
        )

    def shell_cmd(self, cmd_str, timeout=8):
        r = self.run_adb("shell", cmd_str, timeout=timeout)
        return r.returncode == 0, (r.stdout or "").strip()

    def _build_ui(self):
        # 상단: 모드 전환 바 (고속 x86 vs 순정 5W)
        mode_bar = tk.Frame(self.root, bg="#0f172a", padx=14, pady=8)
        mode_bar.pack(fill="x")
        tk.Label(mode_bar, text="대상 에뮬레이터:", fg="#94a3b8", bg="#0f172a", font=("맑은 고딕", 9, "bold")).pack(side="left", padx=(0, 8))
        tk.Radiobutton(
            mode_bar, text="★ 고속 x86 (실차 이상 속도 · 테마/팝업/지도 테스트)", variable=self.mode, value="fast",
            command=self._on_mode_change, fg="#4ade80", bg="#0f172a", selectcolor="#1e293b",
            activebackground="#0f172a", activeforeground="#4ade80", font=("맑은 고딕", 9, "bold"),
        ).pack(side="left", padx=6)
        tk.Radiobutton(
            mode_bar, text="순정 5W 펌웨어 (D:\\AVN5W · 순정 앱 확인용)", variable=self.mode, value="stock5w",
            command=self._on_mode_change, fg="#fbbf24", bg="#0f172a", selectcolor="#1e293b",
            activebackground="#0f172a", activeforeground="#fbbf24", font=("맑은 고딕", 9, "bold"),
        ).pack(side="left", padx=6)

        # 상태 & 실행 바
        top = tk.Frame(self.root, bg="#1c222e", padx=14, pady=10)
        top.pack(fill="x")

        self.status_lbl = tk.Label(
            top, text="● 연결 상태 확인 중...", fg="#fbbf24", bg="#1c222e", font=("맑은 고딕", 10, "bold"),
        )
        self.status_lbl.pack(side="left")

        btn_bar = tk.Frame(top, bg="#1c222e")
        btn_bar.pack(side="right")
        self._mk_btn(btn_bar, "에뮬 켜기", self.start_emu, bg="#1d4ed8", w=9).pack(side="left", padx=3)
        self._mk_btn(btn_bar, "최신 APK 설치", self.install_latest_apk, bg="#0f766e", w=12).pack(side="left", padx=3)
        self._mk_btn(btn_bar, "홈으로", self.go_home, bg="#334155", w=7).pack(side="left", padx=3)
        self._mk_btn(btn_bar, "화면 저장", self.save_shot, bg="#334155", w=9).pack(side="left", padx=3)
        self._mk_btn(btn_bar, "에뮬 끄기", self.stop_emu, bg="#991b1b", w=9).pack(side="left", padx=3)

        body = tk.Frame(self.root, bg="#141820", padx=14, pady=8)
        body.pack(fill="both", expand=True)

        # 1. 에르고 모션 시트
        f_ergo = self._section(body, "1. 에르고 모션 시트 (운전석)")
        self._mk_btn(f_ergo, "골반 (1)", lambda: self.send_ergo(1), bg="#0f766e", w=12).pack(side="left", padx=4)
        self._mk_btn(f_ergo, "허리 (2)", lambda: self.send_ergo(2), bg="#0f766e", w=12).pack(side="left", padx=4)
        self._mk_btn(f_ergo, "전신 (3)", lambda: self.send_ergo(3), bg="#0f766e", w=12).pack(side="left", padx=4)
        self._mk_btn(f_ergo, "꺼짐 (4)", lambda: self.send_ergo(4), bg="#475569", w=12).pack(side="left", padx=4)
        self._mk_btn(f_ergo, "연속 순환 (1→2→3→4)", self.cycle_ergo, bg="#0369a1", w=20).pack(side="left", padx=4)

        # 2. 무중력 시트
        f_seat = self._section(body, "2. 무중력 시트 (릴렉션 컴포트 — 운전석 · 조수석)")
        self._mk_btn(f_seat, "운전석 무중력", lambda: self.send_seat("driver", "relax"), bg="#4338ca", w=15).pack(side="left", padx=4)
        self._mk_btn(f_seat, "조수석 무중력", lambda: self.send_seat("passenger", "relax"), bg="#6d28d9", w=15).pack(side="left", padx=4)
        self._mk_btn(f_seat, "운전석 원위치", lambda: self.send_seat("driver", "return"), bg="#334155", w=14).pack(side="left", padx=4)
        self._mk_btn(f_seat, "조수석 원위치", lambda: self.send_seat("passenger", "return"), bg="#334155", w=14).pack(side="left", padx=4)
        self._mk_btn(f_seat, "안전 확인 안내", lambda: self.send_seat("driver", "warn"), bg="#b45309", w=14).pack(side="left", padx=4)

        # 3. 공기청정
        f_air = self._section(body, "3. 공기청정 버튼")
        self._mk_btn(f_air, "공기청정 켜기", lambda: self.send_air(1), bg="#0284c7", w=16).pack(side="left", padx=4)
        self._mk_btn(f_air, "공기청정 끄기", lambda: self.send_air(2), bg="#475569", w=16).pack(side="left", padx=4)
        self._mk_btn(f_air, "미세먼지 자동 실행", lambda: self.send_air(3), bg="#0369a1", w=18).pack(side="left", padx=4)
        self._mk_btn(f_air, "켜기→끄기 연타 시험", self.toggle_air_twice, bg="#1d4ed8", w=19).pack(side="left", padx=4)

        # 4. 공조
        f_cli = self._section(body, "4. 공조 버튼 (온도 · 풍량 · AUTO · 외기/터널 차단)")
        row1 = tk.Frame(f_cli, bg="#1c222e")
        row1.pack(fill="x", pady=(0, 6))
        self.cli_lbl = tk.Label(row1, text=self._climate_text(), fg="#38bdf8", bg="#1c222e", font=("맑은 고딕", 10, "bold"))
        self.cli_lbl.pack(side="left", padx=4)

        row2 = tk.Frame(f_cli, bg="#1c222e")
        row2.pack(fill="x", pady=(0, 6))
        self._mk_btn(row2, "운전석 온도 ▼", lambda: self.adj_temp("drv", -0.5), bg="#2563eb", w=13).pack(side="left", padx=3)
        self._mk_btn(row2, "운전석 온도 ▲", lambda: self.adj_temp("drv", +0.5), bg="#dc2626", w=13).pack(side="left", padx=3)
        self._mk_btn(row2, "조수석 온도 ▼", lambda: self.adj_temp("psg", -0.5), bg="#2563eb", w=13).pack(side="left", padx=3)
        self._mk_btn(row2, "조수석 온도 ▲", lambda: self.adj_temp("psg", +0.5), bg="#dc2626", w=13).pack(side="left", padx=3)
        self._mk_btn(row2, "풍량 ▼", lambda: self.adj_blower(-1), bg="#334155", w=8).pack(side="left", padx=3)
        self._mk_btn(row2, "풍량 ▲", lambda: self.adj_blower(+1), bg="#334155", w=8).pack(side="left", padx=3)

        row3 = tk.Frame(f_cli, bg="#1c222e")
        row3.pack(fill="x")
        self._mk_btn(row3, "AUTO 토글", self.toggle_auto, bg="#0f766e", w=12).pack(side="left", padx=3)
        self._mk_btn(row3, "내기 / 외기 전환", self.toggle_recirc, bg="#0f766e", w=15).pack(side="left", padx=3)
        self._mk_btn(row3, "터널 외부공기 차단 팝업", self.send_tunnel, bg="#0369a1", w=21).pack(side="left", padx=3)
        self._mk_btn(row3, "공조 팝업 열기", self.open_climate_bar, bg="#475569", w=15).pack(side="left", padx=3)

        self.log_var = tk.StringVar(value="준비됨 — 기본은 고속 x86 모드입니다. 순정 앱 확인이 필요하면 위에서 [순정 5W 펌웨어]를 선택하세요.")
        tk.Label(
            self.root, textvariable=self.log_var, fg="#cbd5e1", bg="#0f131a",
            anchor="w", padx=14, pady=8, font=("맑은 고딕", 9),
        ).pack(fill="x", side="bottom")

    def _section(self, parent, title):
        box = tk.LabelFrame(
            parent, text=f"  {title}  ", fg="#e2e8f0", bg="#1c222e",
            font=("맑은 고딕", 10, "bold"), padx=10, pady=8, bd=1, relief="groove",
        )
        box.pack(fill="x", pady=5)
        return box

    def _mk_btn(self, parent, text, cmd, bg="#334155", w=12):
        return tk.Button(
            parent, text=text, command=cmd, bg=bg, fg="#ffffff",
            activebackground="#64748b", activeforeground="#ffffff",
            relief="flat", width=w, pady=6, cursor="hand2", font=("맑은 고딕", 9, "bold"),
        )

    def _climate_text(self):
        return (
            f"운전석 {self.drv_temp:.1f}°C  |  조수석 {self.psg_temp:.1f}°C  |  "
            f"풍량 {self.blower}단  |  AUTO {'ON' if self.auto_on else 'OFF'}  |  "
            f"{'내기 순환' if self.recirc_on else '외기 유입'}"
        )

    def _set_log(self, msg):
        self.root.after(0, lambda: self.log_var.set(msg))

    def _bg(self, fn):
        threading.Thread(target=fn, daemon=True).start()

    def _on_mode_change(self):
        m = "고속 x86 (k8-ccnc)" if self.mode.get() == "fast" else "순정 5W 펌웨어 (D:\\AVN5W)"
        self._set_log(f"대상 전환: {m}")

    def _poll_status(self):
        def check():
            m = self.mode.get()
            label = "고속 x86 (5580)" if m == "fast" else "순정 5W (5592)"
            try:
                ok, out = self.shell_cmd("getprop sys.boot_completed", timeout=3)
                booted = ok and out.strip() == "1"
            except Exception:
                booted = False
            self.connected = booted
            if booted:
                self.root.after(0, lambda: self.status_lbl.config(text=f"● {label} 연결됨", fg="#4ade80"))
            else:
                self.root.after(0, lambda: self.status_lbl.config(text=f"● {label} 꺼짐 ('에뮬 켜기'를 누르세요)", fg="#f87171"))
            self.root.after(3000, self._poll_status)
        self._bg(check)

    def _ensure_connected(self):
        if not self.connected:
            self._set_log("선택한 에뮬레이터가 꺼져 있습니다. 오른쪽 위 [에뮬 켜기]를 먼저 눌러 주세요.")
            return False
        return True

    def start_emu(self):
        if self.mode.get() == "fast":
            self._set_log("고속 x86 에뮬레이터(k8-ccnc, GPU 가속)를 켜는 중... (약 10~15초)")
            def work():
                subprocess.Popen(
                    ["powershell.exe", "-NoProfile", "-ExecutionPolicy", "Bypass", "-File", str(FAST_PS1)],
                    cwd=str(REPO),
                )
            self._bg(work)
        else:
            self._set_log("순정 5W 펌웨어 에뮬레이터(D:\\AVN5W, GPU host)를 켜는 중... (약 40~60초)")
            def work():
                subprocess.Popen(
                    ["powershell.exe", "-NoProfile", "-ExecutionPolicy", "Bypass", "-File", str(AVN_PS1), "-Gpu", "host"],
                    cwd=str(AVN_ROOT),
                )
            self._bg(work)

    def stop_emu(self):
        self._set_log("에뮬레이터를 안전하게 종료하는 중...")
        def work():
            if self.mode.get() == "fast":
                subprocess.run(
                    ["powershell.exe", "-NoProfile", "-ExecutionPolicy", "Bypass", "-File", str(FAST_PS1), "-Stop"],
                    cwd=str(REPO), creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0),
                )
            else:
                subprocess.run(
                    ["powershell.exe", "-NoProfile", "-ExecutionPolicy", "Bypass", "-File", str(AVN_PS1), "-Stop"],
                    cwd=str(AVN_ROOT), creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0),
                )
            self._set_log("에뮬레이터 종료 완료.")
        self._bg(work)

    def install_latest_apk(self):
        if not self._ensure_connected():
            return
        def work():
            apks = sorted((REPO / "dist").glob("k8home-*.apk"), key=lambda p: p.stat().st_mtime, reverse=True)
            if not apks:
                self._set_log("dist 폴더에 k8home-*.apk 파일이 없습니다.")
                return
            apk = apks[0]
            self._set_log(f"최신 APK 설치 중: {apk.name}...")
            import shutil, tempfile
            tmp = Path(tempfile.gettempdir()) / "k8_panel_install.apk"
            shutil.copyfile(apk, tmp)
            self.run_adb("push", str(tmp), "/data/local/tmp/k8panel.apk", timeout=60)
            ok, out = self.shell_cmd("pm install -r /data/local/tmp/k8panel.apk", timeout=120)
            self.shell_cmd("rm -f /data/local/tmp/k8panel.apk")
            self.shell_cmd("am start -n io.github.k8home/com.android.launcher3.view.Launcher")
            self._set_log(f"설치 완료 ({apk.name}): {out.splitlines()[-1] if out else ok}")
        self._bg(work)

    def go_home(self):
        if not self._ensure_connected():
            return
        self._bg(lambda: (
            self.shell_cmd("am start -n io.github.k8home/com.android.launcher3.view.Launcher"),
            self._set_log("K8 ccNC 홈 화면으로 이동했습니다."),
        ))

    def save_shot(self):
        if not self._ensure_connected():
            return
        def work():
            CAP_DIR.mkdir(parents=True, exist_ok=True)
            ts = datetime.datetime.now().strftime("%Y%m%d-%H%M%S")
            dst = CAP_DIR / f"sim-{self.mode.get()}-{ts}.png"
            self.shell_cmd("screencap -p /data/local/tmp/k8sim.png", timeout=20)
            self.run_adb("pull", "/data/local/tmp/k8sim.png", str(dst), timeout=20)
            self.shell_cmd("rm -f /data/local/tmp/k8sim.png")
            self._set_log(f"스크린샷 저장 완료: {dst}")
        self._bg(work)

    def _is_stock5w(self):
        return self.mode.get() == "stock5w"

    def send_ergo(self, mode: int):
        if not self._ensure_connected():
            return
        names = {1: "골반", 2: "허리", 3: "전신", 4: "꺼짐"}
        inj = " --ez stock_inject true" if self._is_stock5w() else ""
        tag = "순정 신호" if self._is_stock5w() else "고속 시뮬"
        self._bg(lambda: (
            self.shell_cmd(f"am broadcast -a io.github.k8home.EMU_SIM_EVENT --es kind ergo --ei mode {mode}{inj}"),
            self._set_log(f"에르고 모션 시트 [{names.get(mode, mode)}] ({tag}) 전송 완료"),
        ))

    def cycle_ergo(self):
        if not self._ensure_connected():
            return
        inj = " --ez stock_inject true" if self._is_stock5w() else ""
        def work():
            for m, name in [(1, "골반"), (2, "허리"), (3, "전신"), (4, "꺼짐")]:
                self.shell_cmd(f"am broadcast -a io.github.k8home.EMU_SIM_EVENT --es kind ergo --ei mode {m}{inj}")
                self._set_log(f"에르고 연속 시험: [{name}] 전송")
                time.sleep(1.3)
        self._bg(work)

    def send_seat(self, side: str, action: str):
        if not self._ensure_connected():
            return
        side_ko = "운전석" if side == "driver" else "조수석"
        act_ko = {"relax": "무중력 시트 작동", "return": "원위치 복귀", "warn": "안전 확인 안내"}.get(action, action)
        inj = " --ez stock_inject true" if self._is_stock5w() else ""
        tag = "순정 신호" if self._is_stock5w() else "고속 시뮬"
        self._bg(lambda: (
            self.shell_cmd(f"am broadcast -a io.github.k8home.EMU_SIM_EVENT --es kind seat --es side {side} --es action {action}{inj}"),
            self._set_log(f"무중력 시트 [{side_ko} · {act_ko}] ({tag}) 전송 완료"),
        ))

    def send_air(self, state: int):
        if not self._ensure_connected():
            return
        labels = {1: "공기청정 켜기", 2: "공기청정 끄기", 3: "미세먼지 자동 실행"}
        def work():
            if self._is_stock5w():
                # Real K8 stock broadcast observed in 203937 car log!
                chg_val = 1 if state in (1, 3) else 0
                self.shell_cmd(f"am broadcast -a com.hkmc.intent.action.CLIMATE_CHANGE --ei OSD_FLAG 12 --ei VALUE {chg_val}")
                self.shell_cmd(f"am broadcast -a com.hkmc.intent.action.CLIMATE_OSD --ei OSD_FLAG 15 --ei VALUE {state}")
                self._set_log(f"공기청정 [{labels.get(state, state)}] 순정 CLIMATE_OSD(15/{state}) 발사 완료")
            else:
                self.shell_cmd(f"am broadcast -a io.github.k8home.EMU_SIM_EVENT --es kind air --ei state {state}")
                self._set_log(f"공기청정 [{labels.get(state, state)}] 전송 완료")
        self._bg(work)

    def toggle_air_twice(self):
        if not self._ensure_connected():
            return
        def work():
            if self._is_stock5w():
                self.shell_cmd("am broadcast -a com.hkmc.intent.action.CLIMATE_CHANGE --ei OSD_FLAG 12 --ei VALUE 1")
                self.shell_cmd("am broadcast -a com.hkmc.intent.action.CLIMATE_OSD --ei OSD_FLAG 15 --ei VALUE 1")
                self._set_log("공기청정 순정 연타 시험: 켜기(15/1) 발사")
                time.sleep(1.3)
                self.shell_cmd("am broadcast -a com.hkmc.intent.action.CLIMATE_CHANGE --ei OSD_FLAG 12 --ei VALUE 0")
                self.shell_cmd("am broadcast -a com.hkmc.intent.action.CLIMATE_OSD --ei OSD_FLAG 15 --ei VALUE 2")
                self._set_log("공기청정 순정 연타 시험: 끄기(15/2) 발사")
            else:
                self.shell_cmd("am broadcast -a io.github.k8home.EMU_SIM_EVENT --es kind air --ei state 1")
                self._set_log("공기청정 연타 시험: 켜기 전송")
                time.sleep(1.3)
                self.shell_cmd("am broadcast -a io.github.k8home.EMU_SIM_EVENT --es kind air --ei state 2")
                self._set_log("공기청정 연타 시험: 끄기 전송")
        self._bg(work)

    def _push_climate(self, note: str):
        self.cli_lbl.config(text=self._climate_text())
        if not self._ensure_connected():
            return
        drv, psg, blw = self.drv_temp, self.psg_temp, self.blower
        auto = 1 if self.auto_on else 0
        rec = 1 if self.recirc_on else 0
        self._bg(lambda: (
            self.shell_cmd(
                f"am broadcast -a io.github.k8home.EMU_SIM_EVENT --es kind climate "
                f"--ef drv_temp {drv:.1f} --ef psg_temp {psg:.1f} --ei blower {blw} --ei auto {auto} --ei recirc {rec}"
            ),
            self._set_log(f"공조 변경: {note}"),
        ))

    def adj_temp(self, who: str, delta: float):
        if who == "drv":
            self.drv_temp = max(17.0, min(27.0, round(self.drv_temp + delta, 1)))
            self._push_climate(f"운전석 {self.drv_temp:.1f}°C")
        else:
            self.psg_temp = max(17.0, min(27.0, round(self.psg_temp + delta, 1)))
            self._push_climate(f"조수석 {self.psg_temp:.1f}°C")

    def adj_blower(self, delta: int):
        self.blower = max(0, min(8, self.blower + delta))
        self.auto_on = False
        self._push_climate(f"풍량 {self.blower}단")

    def toggle_auto(self):
        self.auto_on = not self.auto_on
        self._push_climate(f"AUTO {'ON' if self.auto_on else 'OFF'}")

    def toggle_recirc(self):
        self.recirc_on = not self.recirc_on
        self._push_climate("내기 순환" if self.recirc_on else "외기 유입")

    def send_tunnel(self):
        if not self._ensure_connected():
            return
        self._bg(lambda: (
            self.shell_cmd("am broadcast -a io.github.k8home.EMU_SIM_EVENT --es kind tunnel"),
            self._set_log("터널 외부 공기 차단 팝업 전송 완료"),
        ))

    def open_climate_bar(self):
        if not self._ensure_connected():
            return
        self._bg(lambda: (
            self.shell_cmd("input swipe 960 705 960 500 180"),
            self._set_log("하단 공조 팝업 열기 스와이프 전송 완료"),
        ))


def main():
    import sys
    root = tk.Tk()
    app = K8DualSimPanel(root)
    if "--autostart" in sys.argv:
        root.after(600, app.start_emu)
    root.mainloop()


if __name__ == "__main__":
    main()
