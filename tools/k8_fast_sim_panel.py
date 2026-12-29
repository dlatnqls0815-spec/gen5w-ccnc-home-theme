#!/usr/bin/env python3
"""K8 5W 듀얼 시뮬레이터 차량 버튼 컨트롤러.
- 기본: 고속 x86 에뮬레이터(k8-ccnc, 4코어 + GPU 가속, 실차 이상 속도)
- 전환 가능: 순정 5W 펌웨어 에뮬레이터(D:/AVN5W Gen5W, 순정 내비·순정 앱 확인용)
에르고 모션 시트, 무중력 시트(운전석·조수석), 공기청정, 공조 버튼을 직접 눌러 시험할 수 있습니다.
"""
import ctypes
import datetime
import json
import math
import os
import re
import shutil
import subprocess
import sys
import tempfile
import threading
import time
import tkinter as tk
from pathlib import Path

# 실제 서울 세종대로(북향) -> 세종로 사거리 우회전 -> 종로(동향) OSM 실도로 좌표 (emu_map2d.cjs 동일)
SIM_ROUTE_PATH = [
    (37.56104, 126.97588), (37.56376, 126.97690), (37.56398, 126.97698), (37.56493, 126.97721),
    (37.56725, 126.97724), (37.56961, 126.97721), (37.56982, 126.97721), (37.57014, 126.97721),
    (37.57014, 126.97755), (37.57013, 126.98121), (37.57013, 126.98224),
]
SIM_TURN_IDX = 7
SIM_LEFT_AFTER = 507
MAP_PACK_CANDIDATES = [
    Path(r"D:\AI 통합\네메시스\research\k8-ccnc-home-theme\deliverables\검수전\지도자료-USB\K8Home\map2d\k8map2d.pack"),
    Path(r"E:\K8Home\map2d\k8map2d.pack"),
    Path(r"D:\AI 통합\네메시스\research\k8-ccnc-home-theme\private\map4\k8map2d.pack"),
]


def _seg_meters(a, b):
    k = math.pi / 180.0
    x = (b[1] - a[1]) * k * math.cos((a[0] + b[0]) * 0.5 * k)
    y = (b[0] - a[0]) * k
    return math.hypot(x, y) * 6371000.0


def _seg_bearing(a, b):
    k = math.pi / 180.0
    x = (b[1] - a[1]) * math.cos((a[0] + b[0]) * 0.5 * k)
    y = b[0] - a[0]
    return int(round((math.degrees(math.atan2(x, y)) + 360.0) % 360.0)) % 360


SIM_CUM = [0.0]
for _i in range(1, len(SIM_ROUTE_PATH)):
    SIM_CUM.append(SIM_CUM[-1] + _seg_meters(SIM_ROUTE_PATH[_i - 1], SIM_ROUTE_PATH[_i]))


def _route_point(dist_m):
    for i in range(1, len(SIM_ROUTE_PATH)):
        if dist_m <= SIM_CUM[i]:
            span = max(0.001, SIM_CUM[i] - SIM_CUM[i - 1])
            t = (dist_m - SIM_CUM[i - 1]) / span
            a, b = SIM_ROUTE_PATH[i - 1], SIM_ROUTE_PATH[i]
            return a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t, _seg_bearing(a, b)
    a, b = SIM_ROUTE_PATH[-2], SIM_ROUTE_PATH[-1]
    return b[0], b[1], _seg_bearing(a, b)

REPO = Path(__file__).resolve().parents[1]
FAST_PS1 = REPO / "tools" / "start_fast_emu.ps1"
BT_BRIDGE_PY = REPO / "tools" / "bt_car_bridge.py"
BT_STATUS_FILE = Path(tempfile.gettempdir()) / "bt_car_bridge_status.json"
SDK_ADB = Path.home() / ".local" / "share" / "android-sdk" / "platform-tools" / "adb.exe"

AVN_ROOT = Path(r"D:\AVN5W")
AVN_ADB = AVN_ROOT / "sdk" / "platform-tools" / "adb.exe"
AVN_PS1 = AVN_ROOT / "start-k8-navi.ps1"
CAP_DIR = AVN_ROOT / "captures"


class K8DualSimPanel:
    def __init__(self, root: tk.Tk):
        self.root = root
        self.root.title("K8 5W 시뮬레이터 컨트롤러 (고속 x86 + 순정 5W 겸용)")
        self.root.geometry("880x860+40+100")
        self.root.configure(bg="#141820")
        self.root.resizable(False, False)
        self._last_bt_autostart = 0.0

        # 'fast' = k8-ccnc x86 (port 5580, default adb 5037)
        # 'stock5w' = D:\AVN5W Gen5W ARM (port 5592, adb 5061)
        self.mode = tk.StringVar(value="fast")
        self.connected = False

        self.drv_temp = 22.0
        self.psg_temp = 22.0
        self.blower = 3
        self.auto_on = True
        self.recirc_on = False
        self.driving = False
        self.drive_kmh = 45
        self.guiding = True
        self.day_mode = False
        self.cur_theme = "citypop"

        self.proj_kind = None
        self.media_src = "bt"
        self.media_playing = False
        self.media_idx = 0
        self.media_pos = 0
        self.media_tracks = {
            "aa": [
                ("Running in the 90s", "Max Coveri", 282000),
                ("Deja Vu (Initial D Eurobeat Mix)", "Dave Rodgers", 264000),
                ("밤양갱", "비비 (BIBI)", 146000),
            ],
            "carplay": [
                ("Blinding Lights", "The Weeknd", 200000),
                ("Space Boy (Extended Eurobeat)", "Dave Rodgers", 312000),
                ("Hype Boy", "NewJeans", 179000),
            ],
            "bt": [
                ("Gas Gas Gas", "Manuel", 271000),
                ("좋은 날 (Good Day)", "아이유 (IU)", 233000),
                ("Night of Fire (Super Eurobeat Extended)", "Niko", 305000),
            ],
        }

        self._build_ui()
        self._poll_status()
        self._tick_media()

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

        # 스마트폰 ↔ 에뮬레이터 블루투스 브리지 상시 상태 바
        bt_bar = tk.Frame(self.root, bg="#161c26", padx=14, pady=6)
        bt_bar.pack(fill="x")
        self.bt_lbl = tk.Label(
            bt_bar, text="● 폰 브리지: 상태 확인 중...", fg="#fbbf24", bg="#161c26", font=("맑은 고딕", 9, "bold"),
        )
        self.bt_lbl.pack(side="left")
        bt_btns = tk.Frame(bt_bar, bg="#161c26")
        bt_btns.pack(side="right")
        self._mk_btn(bt_btns, "미디어 브리지 열기", self.open_media_bridge, bg="#0f766e", w=15).pack(side="left", padx=3)
        self._mk_btn(bt_btns, "폰 브리지 재시작", self.restart_bt_bridge, bg="#1d4ed8", w=14).pack(side="left", padx=3)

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

        # 5. 2D 지도 주행 시뮬레이션 & 테마 6종
        f_map = self._section(body, "5. 2D 지도 주행 시뮬레이션 (실도로 주행 · 경로선 · 속도 축척 · 테마 6종)")
        mr1 = tk.Frame(f_map, bg="#1c222e")
        mr1.pack(fill="x", pady=(0, 6))
        self.drive_btn = self._mk_btn(mr1, "▶ 주행 시작", self.toggle_drive, bg="#15803d", w=13)
        self.drive_btn.pack(side="left", padx=3)
        self._mk_btn(mr1, "경로선 ON/OFF", self.toggle_guiding, bg="#0369a1", w=13).pack(side="left", padx=3)
        self._mk_btn(mr1, "정차(0)", lambda: self.set_speed(0), bg="#475569", w=7).pack(side="left", padx=2)
        self._mk_btn(mr1, "시내(45)", lambda: self.set_speed(45), bg="#334155", w=8).pack(side="left", padx=2)
        self._mk_btn(mr1, "간선(65)", lambda: self.set_speed(65), bg="#334155", w=8).pack(side="left", padx=2)
        self._mk_btn(mr1, "고속(100)", lambda: self.set_speed(100), bg="#334155", w=9).pack(side="left", padx=2)
        self._mk_btn(mr1, "지도 팩 넣기", self.install_map_pack, bg="#b45309", w=12).pack(side="left", padx=3)

        mr2 = tk.Frame(f_map, bg="#1c222e")
        mr2.pack(fill="x", pady=(0, 6))
        self._mk_btn(mr2, "서울시청", lambda: self.jump_spot("서울 시청", 37.56493, 126.97721, 0), bg="#1e3a8a", w=9).pack(side="left", padx=3)
        self._mk_btn(mr2, "강남역", lambda: self.jump_spot("강남역", 37.49790, 127.02760, 0), bg="#1e3a8a", w=8).pack(side="left", padx=3)
        self._mk_btn(mr2, "부산서면", lambda: self.jump_spot("부산 서면", 35.15770, 129.05960, 30), bg="#1e3a8a", w=9).pack(side="left", padx=3)
        self._mk_btn(mr2, "포항", lambda: self.jump_spot("포항", 36.03990, 129.36400, 20), bg="#1e3a8a", w=7).pack(side="left", padx=3)
        self._mk_btn(mr2, "주간 / 야간", self.toggle_day_night, bg="#7c3aed", w=11).pack(side="left", padx=4)
        self.map_lbl = tk.Label(mr2, text="대기 (속도 45km/h · 경로선 ON)", fg="#38bdf8", bg="#1c222e", font=("맑은 고딕", 9, "bold"))
        self.map_lbl.pack(side="left", padx=6)

        mr3 = tk.Frame(f_map, bg="#1c222e")
        mr3.pack(fill="x")
        for label, key in [("기본", "none"), ("이니셜D", "initiald"), ("시티팝", "citypop"), ("치즈냥", "cheesecat"), ("카피바라", "capybara"), ("크리스마스", "christmas")]:
            self._mk_btn(mr3, label, lambda k=key, lb=label: self.set_theme(k, lb), bg="#334155", w=9).pack(side="left", padx=2)
        self._mk_btn(mr3, "12.3인치", lambda: self.set_screen_size(1920, 720, "12.3인치 (1920×720)"), bg="#0f766e", w=9).pack(side="left", padx=3)
        self._mk_btn(mr3, "8인치(16:9)", lambda: self.set_screen_size(1280, 720, "8인치 (1280×720)"), bg="#0284c7", w=11).pack(side="left", padx=2)

        # 6. 폰 프로젝션 (Android Auto · Apple CarPlay) · 블루투스 음악
        f_med = self._section(body, "6. 폰 프로젝션 (Android Auto · Apple CarPlay) · 블루투스 음악")
        pr1 = tk.Frame(f_med, bg="#1c222e")
        pr1.pack(fill="x", pady=(0, 6))
        self._mk_btn(pr1, "AA 연결", lambda: self.connect_media("aa"), bg="#0f766e", w=11).pack(side="left", padx=3)
        self._mk_btn(pr1, "CarPlay 연결", lambda: self.connect_media("carplay"), bg="#4f46e5", w=13).pack(side="left", padx=3)
        self._mk_btn(pr1, "BT 음악", lambda: self.connect_media("bt"), bg="#2563eb", w=10).pack(side="left", padx=3)
        self._mk_btn(pr1, "연결 해제", self.disconnect_projection, bg="#475569", w=10).pack(side="left", padx=3)
        self.media_lbl = tk.Label(pr1, text="미연결", fg="#38bdf8", bg="#1c222e", font=("맑은 고딕", 9, "bold"))
        self.media_lbl.pack(side="left", padx=8)

        pr2 = tk.Frame(f_med, bg="#1c222e")
        pr2.pack(fill="x")
        self._mk_btn(pr2, "◀ 이전 곡", lambda: self.step_media(-1), bg="#334155", w=11).pack(side="left", padx=3)
        self.play_btn = self._mk_btn(pr2, "▶ / ❚❚ 재생·정지", self.toggle_media_play, bg="#15803d", w=16)
        self.play_btn.pack(side="left", padx=3)
        self._mk_btn(pr2, "다음 곡 ▶", lambda: self.step_media(1), bg="#334155", w=11).pack(side="left", padx=3)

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

    @staticmethod
    def _is_pid_alive(pid: int) -> bool:
        if not pid or pid <= 0:
            return False
        try:
            k32 = ctypes.windll.kernel32
            h = k32.OpenProcess(0x1000, False, int(pid))  # PROCESS_QUERY_LIMITED_INFORMATION
            if not h:
                return False
            try:
                code = ctypes.c_ulong(0)
                ok = k32.GetExitCodeProcess(h, ctypes.byref(code))
                return bool(ok and code.value == 259)  # STILL_ACTIVE
            finally:
                k32.CloseHandle(h)
        except Exception:
            return False

    def _start_bt_bridge_bg(self):
        if not BT_BRIDGE_PY.is_file():
            return
        pyw = shutil.which("pythonw.exe") or sys.executable
        try:
            subprocess.Popen(
                [pyw, str(BT_BRIDGE_PY), "--serial", "emulator-5580", "--target", "auto"],
                cwd=str(REPO),
                creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0),
            )
        except Exception as e:
            self._set_log(f"폰 브리지 시작 실패: {e}")

    def restart_bt_bridge(self):
        self._set_log("폰 블루투스 브리지를 재시작하고 에뮬레이터 포트를 복구하는 중...")
        def work():
            try:
                if BT_STATUS_FILE.is_file():
                    data = json.loads(BT_STATUS_FILE.read_text(encoding="utf-8"))
                    pid = int(data.get("pid") or 0)
                    if self._is_pid_alive(pid):
                        subprocess.run(
                            ["taskkill", "/F", "/PID", str(pid)],
                            capture_output=True,
                            creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0),
                        )
                        time.sleep(0.6)
            except Exception:
                pass
            self._last_bt_autostart = time.time()
            self._start_bt_bridge_bg()
            self._set_log("폰 블루투스 브리지 재시작 완료 (휴대폰이 자동 재연결됩니다)")
        self._bg(work)

    def open_media_bridge(self):
        if not self._ensure_connected():
            return
        self._bg(lambda: (
            self.shell_cmd("am force-stop io.github.k8mediabridge"),
            self.shell_cmd("am start -n io.github.k8home/.HomeActivity --ez io.github.k8home.extra.OPEN_MEDIA_BRIDGE true"),
            self._set_log("테마 내장 미디어 브리지 화면을 열었습니다."),
        ))

    def _poll_bt_bridge(self, emu_booted: bool):
        alive = False
        state = "off"
        detail = ""
        try:
            if BT_STATUS_FILE.is_file():
                data = json.loads(BT_STATUS_FILE.read_text(encoding="utf-8"))
                pid = int(data.get("pid") or 0)
                if self._is_pid_alive(pid):
                    alive = True
                    state = str(data.get("state") or "waiting")
                    detail = str(data.get("detail") or "")
        except Exception:
            pass

        if not alive:
            now = time.time()
            if emu_booted and self.mode.get() == "fast" and (now - self._last_bt_autostart) > 10.0:
                self._last_bt_autostart = now
                self._start_bt_bridge_bg()
                self.root.after(0, lambda: self.bt_lbl.config(text="● 폰 브리지: 자동 시작 중...", fg="#fbbf24"))
            else:
                self.root.after(0, lambda: self.bt_lbl.config(text="● 폰 브리지: 꺼짐 ('폰 브리지 재시작'을 누르세요)", fg="#f87171"))
            return

        if state == "connected":
            msg = f"● 폰 브리지: {detail or '휴대폰 연결됨'}"
            self.root.after(0, lambda m=msg: self.bt_lbl.config(text=m, fg="#4ade80"))
        elif state == "waiting":
            msg = f"● 폰 브리지: {detail or '휴대폰 연결 대기 중'}"
            self.root.after(0, lambda m=msg: self.bt_lbl.config(text=m, fg="#fbbf24"))
        elif state == "emu_off":
            msg = f"● 폰 브리지: {detail or '에뮬레이터 대기 중'}"
            self.root.after(0, lambda m=msg: self.bt_lbl.config(text=m, fg="#94a3b8"))
        else:
            msg = f"● 폰 브리지: {detail or state}"
            self.root.after(0, lambda m=msg: self.bt_lbl.config(text=m, fg="#f87171"))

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
            self._poll_bt_bridge(booted)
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
            self._set_log("순정 5W 펌웨어 에뮬레이터(D:\\AVN5W)를 켜는 중... (약 40~60초)")
            def work():
                subprocess.Popen(
                    ["powershell.exe", "-NoProfile", "-ExecutionPolicy", "Bypass", "-File", str(AVN_PS1)],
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

    # ── 5. 2D 지도 주행 시뮬레이션 ──
    def _send_gps(self, lat: float, lon: float, hd: int):
        gis = "com.hkmc.telematics.gis.extra."
        self.shell_cmd(
            f"am broadcast -a com.hkmc.telematics.gis.action.NAVI_GPS_CHANGED "
            f"--es {gis}LAT {lat:.6f} --es {gis}LON {lon:.6f} --ei {gis}HEADING {int(hd) % 360}"
        )

    def _update_map_status(self):
        st = "주행 중" if self.driving else "대기"
        g = "ON" if self.guiding else "OFF"
        dn = "주간" if self.day_mode else "야간"
        self.root.after(0, lambda: self.map_lbl.config(text=f"{st} ({self.drive_kmh}km/h · 경로선 {g} · {dn})"))

    def install_map_pack(self):
        if not self._ensure_connected():
            return
        src = next((p for p in MAP_PACK_CANDIDATES if p.is_file()), None)
        if not src:
            self._set_log("PC에서 k8map2d.pack(172MB) 파일을 찾지 못했습니다.")
            return
        def work():
            self._set_log(f"2D 지도 팩(172MB) 복사 중... ({src.name})")
            self.run_adb("root", timeout=10)
            time.sleep(0.8)
            tmp = Path(tempfile.gettempdir()) / "k8map2d_panel.pack"
            if not tmp.is_file() or tmp.stat().st_size != src.stat().st_size:
                shutil.copyfile(src, tmp)
            self.run_adb("push", str(tmp), "/data/local/tmp/k8map2d.pack", timeout=90)
            _, pkg_dump = self.shell_cmd("dumpsys package io.github.k8home", timeout=15)
            m = re.search(r"userId=(\d+)", pkg_dump)
            uid = m.group(1) if m else ""
            cmd = (
                "mkdir -p /data/data/io.github.k8home/files/map2d && "
                "mv /data/local/tmp/k8map2d.pack /data/data/io.github.k8home/files/map2d/k8map2d.pack && "
                "chmod 755 /data/data/io.github.k8home/files /data/data/io.github.k8home/files/map2d && "
                "chmod 644 /data/data/io.github.k8home/files/map2d/k8map2d.pack"
            )
            if uid:
                cmd += f" && chown {uid}.{uid} /data/data/io.github.k8home/files /data/data/io.github.k8home/files/map2d /data/data/io.github.k8home/files/map2d/k8map2d.pack"
            self.shell_cmd(cmd, timeout=20)
            self._enable_map2d_pref(uid)
            self.shell_cmd("am force-stop io.github.k8home")
            time.sleep(0.5)
            self.shell_cmd("am start -n io.github.k8home/com.android.launcher3.view.Launcher")
            time.sleep(1.5)
            self._send_gps(37.56493, 126.97721, 0)
            self._set_log("2D 지도 팩 설치 및 2D 지도 켜기 완료! 홈 화면에 실제 한국 지도가 표시됩니다.")
        self._bg(work)

    def _enable_map2d_pref(self, uid: str):
        _, cur = self.shell_cmd("cat /data/data/io.github.k8home/shared_prefs/theme.xml 2>/dev/null")
        if 'name="home_map_2d"' in cur and 'value="true"' in cur:
            return
        if "</map>" in cur:
            nxt = re.sub(r'<boolean name="home_map_2d"[^/]*/>', "", cur).replace("</map>", '<boolean name="home_map_2d" value="true" /></map>')
        else:
            nxt = '<?xml version="1.0" encoding="utf-8" standalone="yes" ?><map><boolean name="home_map_2d" value="true" /></map>'
        tmp = Path(tempfile.gettempdir()) / "k8_theme_panel.xml"
        tmp.write_text(nxt.strip(), encoding="utf-8")
        self.run_adb("push", str(tmp), "/data/local/tmp/theme.xml", timeout=15)
        c = "mkdir -p /data/data/io.github.k8home/shared_prefs && mv /data/local/tmp/theme.xml /data/data/io.github.k8home/shared_prefs/theme.xml && chmod 660 /data/data/io.github.k8home/shared_prefs/theme.xml"
        if uid:
            c += f" && chown {uid}.{uid} /data/data/io.github.k8home/shared_prefs /data/data/io.github.k8home/shared_prefs/theme.xml"
        self.shell_cmd(c, timeout=15)

    def set_screen_size(self, w: int, h: int, label: str):
        if not self._ensure_connected():
            return
        def work():
            self.shell_cmd(f"wm size {w}x{h}")
            self.shell_cmd("am force-stop io.github.k8home")
            time.sleep(0.6)
            self.shell_cmd("am start -n io.github.k8home/com.android.launcher3.view.Launcher")
            time.sleep(1.2)
            self._send_gps(37.56880, 126.97721, 0)
            self._set_log(f"화면 크기 전환 완료: {label}")
        self._bg(work)

    def toggle_drive(self):
        if self.driving:
            self.driving = False
            self.drive_btn.config(text="▶ 주행 시작", bg="#15803d")
            self._update_map_status()
            self._set_log("지도 주행 시뮬레이션을 멈췄습니다.")
            return
        if not self._ensure_connected():
            return
        self.driving = True
        self.drive_btn.config(text="■ 주행 정지", bg="#b91c1c")
        self._update_map_status()
        self._set_log("서울 세종대로 → 세종로사거리 우회전 → 종로 실도로 주행 시뮬레이션 시작!")
        self._bg(self._drive_loop)

    def _drive_loop(self):
        total = SIM_CUM[-1]
        turn_d = SIM_CUM[SIM_TURN_IDX]
        dist = 0.0
        step = 0
        self.shell_cmd(f"am start -n io.github.k8home/.HomeActivity --ei emu_fake_speed {self.drive_kmh} --ez emu_map2d_snap true")
        while self.driving and self.connected:
            lat, lon, hd = _route_point(dist)
            self._send_gps(lat, lon, hd)
            if self.guiding:
                left = int(round(turn_d - dist))
                if step % 3 == 0:
                    if left > 0:
                        tlist = f"L 3;2,0,180,종로;1,{SIM_LEFT_AFTER},270,우정국로;115,150,-1,"
                        self.shell_cmd(f"am start -n io.github.k8home/.HomeActivity --ei emu_turn_ico 2 --ei emu_turn_m {left} --es emu_turn_list '{tlist}'")
                    else:
                        rem = max(30, SIM_LEFT_AFTER + left)
                        tlist = "L 2;1,0,270,우정국로;115,150,-1,"
                        self.shell_cmd(f"am start -n io.github.k8home/.HomeActivity --ei emu_turn_ico 1 --ei emu_turn_m {rem} --es emu_turn_list '{tlist}'")
            step += 1
            step_m = max(0.0, self.drive_kmh / 3.6) * 0.65
            dist += step_m
            if dist >= total - 15.0:
                dist = 0.0
                step = 0
            time.sleep(0.65)
        self.driving = False
        self.root.after(0, lambda: self.drive_btn.config(text="▶ 주행 시작", bg="#15803d"))
        self._update_map_status()

    def set_speed(self, kmh: int):
        self.drive_kmh = kmh
        self._update_map_status()
        if not self._ensure_connected():
            return
        self._bg(lambda: (
            self.shell_cmd(f"am start -n io.github.k8home/.HomeActivity --ei emu_fake_speed {kmh}"),
            self._set_log(f"시뮬레이션 속도 {kmh} km/h 설정 완료"),
        ))

    def toggle_guiding(self):
        self.guiding = not self.guiding
        self._update_map_status()
        if not self._ensure_connected():
            return
        if not self.guiding:
            self._bg(lambda: (
                self.shell_cmd("am start -n io.github.k8home/.HomeActivity --ei emu_turn_ico -1 --ez emu_guiding false"),
                self._set_log("경로선 · 회전 안내 끔"),
            ))
        else:
            tlist = f"L 3;2,150,180,종로;1,{SIM_LEFT_AFTER},270,우정국로;115,150,-1,"
            self._bg(lambda: (
                self.shell_cmd(f"am start -n io.github.k8home/.HomeActivity --ez emu_guiding true --ei emu_turn_ico 2 --ei emu_turn_m 150 --es emu_turn_list '{tlist}'"),
                self._set_log("경로선 · 회전 안내 켬"),
            ))

    def jump_spot(self, name: str, lat: float, lon: float, hd: int):
        if not self._ensure_connected():
            return
        self.driving = False
        self.drive_btn.config(text="▶ 주행 시작", bg="#15803d")
        self._update_map_status()
        def work():
            self.shell_cmd("am start -n io.github.k8home/.HomeActivity --ei emu_fake_speed 0 --ei emu_turn_ico -1")
            for _ in range(2):
                self._send_gps(lat, lon, hd)
                time.sleep(0.4)
            self._set_log(f"위치 이동 완료: {name} ({lat:.4f}, {lon:.4f})")
        self._bg(work)

    def set_theme(self, key: str, label: str):
        self.cur_theme = key
        if not self._ensure_connected():
            return
        day = "true" if self.day_mode else "false"
        self._bg(lambda: (
            self.shell_cmd(f"am start -n io.github.k8home/.HomeActivity --es emu_theme {key} --ez emu_day {day}"),
            self._set_log(f"테마 전환: {label} ({'주간' if self.day_mode else '야간'})"),
        ))

    def toggle_day_night(self):
        self.day_mode = not self.day_mode
        self._update_map_status()
        if not self._ensure_connected():
            return
        day = "true" if self.day_mode else "false"
        self._bg(lambda: (
            self.shell_cmd(f"am start -n io.github.k8home/.HomeActivity --es emu_theme {self.cur_theme} --ez emu_day {day}"),
            self._set_log(f"화면 모드 전환: {'주간' if self.day_mode else '야간'}"),
        ))

    # ── 6. 폰 프로젝션 (Android Auto · Apple CarPlay) · 블루투스 음악 ──
    @staticmethod
    def _sh_quote(s: str) -> str:
        return "'" + str(s).replace("'", "'\\''") + "'"

    def _update_media_label(self):
        title, artist, _ = self.media_tracks[self.media_src][self.media_idx]
        tag = {"aa": "Android Auto", "carplay": "Apple CarPlay", "bt": "BT 오디오"}[self.media_src]
        icon = "▶" if self.media_playing else "❚❚"
        short = title if len(title) <= 22 else title[:21] + "…"
        self.root.after(0, lambda: self.media_lbl.config(text=f"{tag} · {icon} {short} ({artist})"))

    def _send_media_broadcast(self, src: str, switch_mode: bool):
        title, artist, dur = self.media_tracks[src][self.media_idx]
        mode = 0x73 if src == "carplay" else (0x74 if src == "aa" else 0x36)
        act = (
            "com.hkmc.dipoaudio.widgetupdate" if src == "carplay"
            else "com.hkmc.gpmaudio.widgetupdate" if src == "aa"
            else "com.hkmc.audio.btaudio.widgetupdate"
        )
        if switch_mode:
            self.shell_cmd(f"am broadcast -a com.hkmc.intent.action.MODE_CHANGED --ei com.hkmc.mode.EXTRA_MODE_TYPE {mode}")
        cmd = (
            f"am broadcast -a {act}"
            f" --es filename {self._sh_quote(title)}"
            f" --es artist_name {self._sh_quote(artist)}"
            f" --el audio_current_time {int(self.media_pos)}"
            f" --el audio_total_time {int(dur)}"
            f" --ez valid_media true --ez invisible false"
        )
        if src == "bt":
            cmd += f" --ez playstate {'true' if self.media_playing else 'false'}"
        else:
            cmd += f" --ei playstate {1 if self.media_playing else 0} --ei update_key 8735"
        self.shell_cmd(cmd)

    def connect_media(self, src: str):
        if not self._ensure_connected():
            return
        self.media_src = src
        self.media_idx = 0
        self.media_pos = 12000
        self.media_playing = True
        if src in ("aa", "carplay"):
            self.proj_kind = src
        self._update_media_label()
        tag = {"aa": "Android Auto", "carplay": "Apple CarPlay", "bt": "블루투스 오디오"}[src]

        def work():
            if src in ("aa", "carplay"):
                pkg = "com.daudio.app.dipo" if src == "carplay" else "com.google.android.projection.sink"
                self.shell_cmd(f"am broadcast -a com_phoneprojection_status_change --es PhoneProjection_PackageName {self._sh_quote(pkg)}")
                if src == "carplay":
                    self.shell_cmd("am broadcast -a com.daudio.app.dipo.START")
            self._send_media_broadcast(src, switch_mode=True)
            self._set_log(f"{tag} 연결 및 음악 재생 시뮬레이션 전송 완료")
        self._bg(work)

    def disconnect_projection(self):
        if not self._ensure_connected():
            return
        kind = self.proj_kind
        self.proj_kind = None
        self.media_playing = False
        self.root.after(0, lambda: self.media_lbl.config(text="연결 해제됨"))

        def work():
            self.shell_cmd("am broadcast -a com_phoneprojection_status_change --es PhoneProjection_PackageName ''")
            if kind == "carplay":
                self.shell_cmd("am broadcast -a com.daudio.app.dipo.CLOSE")
            self._send_media_broadcast(self.media_src, switch_mode=False)
            self._set_log("폰 프로젝션 연결 해제 및 재생 정지 전송 완료")
        self._bg(work)

    def toggle_media_play(self):
        if not self._ensure_connected():
            return
        self.media_playing = not self.media_playing
        self._update_media_label()
        src = self.media_src
        st = "재생" if self.media_playing else "일시정지"
        self._bg(lambda: (
            self._send_media_broadcast(src, switch_mode=False),
            self._set_log(f"미디어 {st} 전송 완료"),
        ))

    def step_media(self, delta: int):
        if not self._ensure_connected():
            return
        tracks = self.media_tracks[self.media_src]
        self.media_idx = (self.media_idx + delta) % len(tracks)
        self.media_pos = 0
        self.media_playing = True
        self._update_media_label()
        title, artist, _ = tracks[self.media_idx]
        src = self.media_src
        self._bg(lambda: (
            self._send_media_broadcast(src, switch_mode=False),
            self._set_log(f"곡 변경: {title} — {artist}"),
        ))

    def _tick_media(self):
        if self.media_playing and self.connected:
            _, _, dur = self.media_tracks[self.media_src][self.media_idx]
            self.media_pos += 1000
            src = self.media_src
            if self.media_pos >= dur:
                self.media_idx = (self.media_idx + 1) % len(self.media_tracks[src])
                self.media_pos = 0
                self._update_media_label()
            self._bg(lambda s=src: self._send_media_broadcast(s, switch_mode=False))
        self.root.after(1000, self._tick_media)


def main():
    import sys
    root = tk.Tk()
    app = K8DualSimPanel(root)
    if "--autostart" in sys.argv:
        root.after(600, app.start_emu)
    root.mainloop()


if __name__ == "__main__":
    main()
