#!/usr/bin/env python3
"""K8 ccNC 테마 PC 즉시 시뮬레이터 (1920x720 실제 비율 + 우측 상단 팝업 & 공조 버튼 리모컨)."""
import http.server
import os
import shutil
import socketserver
import subprocess
import sys
import threading
import time
import urllib.parse
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
ASSETS = ROOT / "assets"

SIM_HTML = r"""<!DOCTYPE html>
<html lang="ko">
<head>
<meta charset="utf-8">
<title>K8 ccNC 테마 시뮬레이터</title>
<style>
  * { box-sizing: border-box; margin: 0; padding: 0; font-family: 'Malgun Gothic', sans-serif; }
  body { background: #0c1017; color: #e2e8f0; display: flex; flex-direction: column; align-items: center; padding: 12px; gap: 10px; user-select: none; }
  .stage-wrap {
    position: relative; width: 1280px; height: 480px; border-radius: 12px; overflow: hidden;
    border: 2px solid #293245; box-shadow: 0 18px 42px rgba(0,0,0,0.65); background: #000;
    transition: width 0.2s ease;
  }
  .stage-wrap.screen-8in { width: 853px; height: 480px; }
  .stage-scale {
    width: 1920px; height: 720px; transform: scale(0.6666667); transform-origin: top left; position: relative;
  }
  .stage-wrap.screen-8in .stage-scale { width: 1280px; height: 720px; }
  #theme-frame { width: 1920px; height: 720px; border: 0; display: block; background: #000; }
  .stage-wrap.screen-8in #theme-frame { width: 1280px; height: 720px; }
  /* 우측 상단 팝업 오버레이 (1920x720 실차 좌표 동일: x=1304, y=95, w=592) */
  #notice-stack {
    position: absolute; top: 95px; right: 24px; width: 592px; display: flex; flex-direction: column; gap: 10px;
    pointer-events: none; z-index: 50;
  }
  .k8-banner {
    background: rgba(34, 38, 46, 0.96); border: 1px solid rgba(255,255,255,0.12); border-radius: 20px;
    padding: 20px 26px 26px 26px; display: flex; align-items: center; gap: 20px; position: relative; overflow: hidden;
    box-shadow: 0 14px 30px rgba(0,0,0,0.55); animation: slideIn 0.22s ease-out;
  }
  .k8-banner.light { background: rgba(246, 248, 252, 0.97); color: #161b24; border-color: rgba(15,23,42,0.12); }
  @keyframes slideIn { from { transform: translateY(-28px); opacity: 0; } to { transform: translateY(0); opacity: 1; } }
  .k8-ico { width: 52px; height: 52px; flex: 0 0 52px; display: flex; align-items: center; justify-content: center; }
  .k8-col { flex: 1; min-width: 0; }
  .k8-sub { font-size: 20px; color: #94a3b8; margin-bottom: 6px; font-weight: 600; }
  .k8-banner.light .k8-sub { color: #475569; }
  .k8-body { font-size: 27px; font-weight: 700; color: #f8fafc; line-height: 1.3; }
  .k8-banner.light .k8-body { color: #0f172a; }
  .k8-pills { display: flex; gap: 10px; margin-top: 8px; }
  .k8-pill {
    flex: 1; text-align: center; padding: 10px 0; border-radius: 12px; font-size: 23px; font-weight: 700;
    background: rgba(255,255,255,0.08); color: #94a3b8;
  }
  .k8-banner.light .k8-pill { background: rgba(15,23,42,0.07); color: #475569; }
  .k8-pill.active { background: #38bdf8; color: #081018; }
  .k8-timer {
    position: absolute; left: 0; bottom: 0; height: 6px; width: 100%; background: #38bdf8;
    animation: shrink 5s linear forwards;
  }
  @keyframes shrink { from { width: 100%; } to { width: 0%; } }
  /* 리모컨 패널 */
  .panel {
    width: 1280px; background: #161b26; border: 1px solid #263043; border-radius: 12px; padding: 12px 14px;
    display: grid; grid-template-columns: 1fr 1fr; gap: 10px 14px;
  }
  .grp { background: #1d2433; border-radius: 8px; padding: 8px 10px; }
  .grp-title { font-size: 12px; color: #94a3b8; font-weight: 700; margin-bottom: 6px; display: flex; justify-content: space-between; }
  .row { display: flex; flex-wrap: wrap; gap: 6px; }
  button {
    background: #334155; color: #fff; border: 0; border-radius: 6px; padding: 6px 11px; font-size: 12px;
    font-weight: 700; cursor: pointer; transition: background 0.12s;
  }
  button:hover { background: #475569; }
  button.teal { background: #0f766e; } button.teal:hover { background: #0d9488; }
  button.indigo { background: #4338ca; } button.indigo:hover { background: #4f46e5; }
  button.sky { background: #0284c7; } button.sky:hover { background: #0369a1; }
  button.warm { background: #b45309; } button.warm:hover { background: #d97706; }
  button.red { background: #b91c1c; } button.red:hover { background: #dc2626; }
  button.blue { background: #1d4ed8; } button.blue:hover { background: #2563eb; }
  .status { font-size: 12px; color: #38bdf8; font-weight: 700; }
</style>
</head>
<body>
  <div class="stage-wrap">
    <div class="stage-scale">
      <iframe id="theme-frame" src="/assets/index.html"></iframe>
      <div id="notice-stack"></div>
    </div>
  </div>

  <div class="panel">
    <div class="grp">
      <div class="grp-title"><span>1. 에르고 모션 시트 (운전석)</span><span class="status" id="ergo-st">대기</span></div>
      <div class="row">
        <button class="teal" onclick="showErgo(0)">골반 (1)</button>
        <button class="teal" onclick="showErgo(1)">허리 (2)</button>
        <button class="teal" onclick="showErgo(2)">전신 (3)</button>
        <button onclick="showErgo(3)">꺼짐 (4)</button>
        <button class="sky" onclick="cycleErgo()">연속 순환 (1→2→3→4)</button>
      </div>
    </div>

    <div class="grp">
      <div class="grp-title"><span>2. 무중력 시트 (릴렉션 컴포트 — 운전석 · 조수석)</span><span class="status" id="seat-st">대기</span></div>
      <div class="row">
        <button class="indigo" onclick="showSeat('운전석', '무중력 시트 (릴렉션 컴포트) 작동 중')">운전석 무중력</button>
        <button class="indigo" onclick="showSeat('동승석', '무중력 시트 (릴렉션 컴포트) 작동 중')">조수석 무중력</button>
        <button onclick="showSeat('운전석', '시트 원위치로 복귀 중')">운전석 원위치</button>
        <button onclick="showSeat('동승석', '시트 원위치로 복귀 중')">조수석 원위치</button>
        <button class="warm" onclick="showSeat('시트 안내', '뒷좌석에 공간이 충분한지 확인 후 스위치를 다시 누르십시오.')">안전 확인 안내</button>
      </div>
    </div>

    <div class="grp">
      <div class="grp-title"><span>3. 공기청정 · 터널 외부공기 차단</span><span class="status" id="air-st">꺼짐</span></div>
      <div class="row">
        <button class="sky" onclick="showAir('공기청정모드가 실행되었습니다.', '켜짐')">공기청정 켜기</button>
        <button onclick="showAir('공기청정모드가 종료되었습니다.', '꺼짐')">공기청정 끄기</button>
        <button class="sky" onclick="showAir('실내 미세먼지 농도가 증가하여 공기청정모드가 실행되었습니다.', '자동')">미세먼지 자동</button>
        <button class="teal" onclick="showAir('쾌적한 실내 환경을 위해 외부 공기를 차단합니다.', '터널 차단')">터널 외기차단 팝업</button>
      </div>
    </div>

    <div class="grp">
      <div class="grp-title"><span>4. 공조 버튼 & 테마 / 주·야간 전환</span><span class="status" id="cli-st">운전석 22.0° · 조수석 22.0° · 풍량 3 · AUTO</span></div>
      <div class="row">
        <button class="blue" onclick="adjTemp('drv', -0.5)">운전석 ▼</button>
        <button class="red" onclick="adjTemp('drv', 0.5)">운전석 ▲</button>
        <button class="blue" onclick="adjTemp('psg', -0.5)">조수석 ▼</button>
        <button class="red" onclick="adjTemp('psg', 0.5)">조수석 ▲</button>
        <button onclick="adjBlower(-1)">풍량 ▼</button>
        <button onclick="adjBlower(1)">풍량 ▲</button>
        <button class="teal" onclick="toggleAuto()">AUTO</button>
        <button class="teal" onclick="toggleRecirc()">내기/외기</button>
        <button class="warm" onclick="toggleDayNight()">주간/야간</button>
        <button onclick="nextSkin()">테마 변경</button>
        <button class="sky" id="size-btn" onclick="toggleScreenSize()">8인치 보기</button>
      </div>
    </div>
  </div>

<script>
  const state = { drv: 22.0, psg: 22.0, blower: 3, auto: true, recirc: false, light: false, skinIdx: 0 };
  const skins = ['none', 'initiald', 'citypop', 'cheesecat', 'capybara', 'christmas'];
  const skinNames = ['기본 ccNC', '이니셜D', '시티팝', '치즈냥', '카피바라', '크리스마스'];
  let activeTimer = null;

  function seatSvg() {
    return `<svg viewBox="0 0 48 48" width="44" height="44" fill="none" stroke="#38bdf8" stroke-width="3.2" stroke-linecap="round" stroke-linejoin="round">
      <circle cx="17" cy="11" r="4"/><path d="M14 19l5 12h13l4 8"/><path d="M12 24l4 10h13"/>
    </svg>`;
  }
  function airSvg() {
    return `<svg viewBox="0 0 24 24" width="42" height="42" fill="#38bdf8">
      <circle cx="8" cy="9" r="4"/><circle cx="17" cy="11" r="2"/><circle cx="13" cy="17" r="3"/>
    </svg>`;
  }
  function pushBanner(html) {
    const stack = document.getElementById('notice-stack');
    stack.innerHTML = html;
    if (activeTimer) clearTimeout(activeTimer);
    activeTimer = setTimeout(() => { stack.innerHTML = ''; }, 5000);
  }
  function showErgo(idx) {
    const labels = ['골반', '허리', '전신', '꺼짐'];
    document.getElementById('ergo-st').textContent = labels[idx];
    const pills = labels.map((l, i) => `<div class="k8-pill ${i === idx ? 'active' : ''}">${l}</div>`).join('');
    pushBanner(`
      <div class="k8-banner ${state.light ? 'light' : ''}">
        <div class="k8-ico">${seatSvg()}</div>
        <div class="k8-col">
          <div class="k8-sub">에르고 모션 시트</div>
          <div class="k8-pills">${pills}</div>
        </div>
        <div class="k8-timer"></div>
      </div>`);
  }
  function cycleErgo() {
    [0, 1, 2, 3].forEach((m, i) => setTimeout(() => showErgo(m), i * 1100));
  }
  function showSeat(title, body) {
    document.getElementById('seat-st').textContent = title;
    pushBanner(`
      <div class="k8-banner ${state.light ? 'light' : ''}">
        <div class="k8-ico">${seatSvg()}</div>
        <div class="k8-col">
          <div class="k8-sub">${title}</div>
          <div class="k8-body">${body}</div>
        </div>
        <div class="k8-timer"></div>
      </div>`);
  }
  function showAir(body, badge) {
    document.getElementById('air-st').textContent = badge;
    pushBanner(`
      <div class="k8-banner ${state.light ? 'light' : ''}">
        <div class="k8-ico">${airSvg()}</div>
        <div class="k8-col">
          <div class="k8-sub">공조</div>
          <div class="k8-body">${body}</div>
        </div>
        <div class="k8-timer"></div>
      </div>`);
  }
  function syncClimate() {
    document.getElementById('cli-st').textContent =
      `운전석 ${state.drv.toFixed(1)}° · 조수석 ${state.psg.toFixed(1)}° · 풍량 ${state.blower} · ${state.auto ? 'AUTO' : '수동'} · ${state.recirc ? '내기' : '외기'}`;
    try {
      const w = document.getElementById('theme-frame').contentWindow;
      if (w && typeof w.onClimateUpdate === 'function') {
        w.onClimateUpdate(JSON.stringify({
          driverTemp: state.drv.toFixed(1), passengerTemp: state.psg.toFixed(1),
          blower: state.blower, auto: state.auto, recirc: state.recirc, ac: true, on: true
        }));
      }
    } catch (e) {}
  }
  function adjTemp(who, d) {
    state[who] = Math.max(17, Math.min(27, Math.round((state[who] + d) * 10) / 10));
    syncClimate();
  }
  function adjBlower(d) {
    state.blower = Math.max(0, Math.min(8, state.blower + d));
    state.auto = false;
    syncClimate();
  }
  function toggleAuto() {
    state.auto = !state.auto;
    syncClimate();
  }
  function toggleRecirc() {
    state.recirc = !state.recirc;
    syncClimate();
  }
  function toggleDayNight() {
    state.light = !state.light;
    try {
      const w = document.getElementById('theme-frame').contentWindow;
      if (w && w.document && w.document.body) {
        w.document.body.classList.toggle('day', state.light);
        w.document.body.classList.toggle('theme-day', state.light);
      }
    } catch (e) {}
  }
  function nextSkin() {
    state.skinIdx = (state.skinIdx + 1) % skins.length;
    const sk = skins[state.skinIdx];
    try {
      const w = document.getElementById('theme-frame').contentWindow;
      if (w && typeof w.applyArtSkin === 'function') w.applyArtSkin(sk);
      else if (w && w.localStorage) { w.localStorage.setItem('k8_art_skin', sk); w.location.reload(); }
    } catch (e) {}
    document.getElementById('cli-st').textContent = `테마: ${skinNames[state.skinIdx]}`;
  }
  function toggleScreenSize() {
    state.is8in = !state.is8in;
    const wrap = document.querySelector('.stage-wrap');
    wrap.classList.toggle('screen-8in', state.is8in);
    document.getElementById('size-btn').textContent = state.is8in ? '12.3인치 보기' : '8인치 보기';
    document.getElementById('cli-st').textContent = state.is8in ? '8인치 (1280×720, 16:9)' : '12.3인치 (1920×720)';
  }
</script>
</body>
</html>
"""


class SimHandler(http.server.SimpleHTTPRequestHandler):
    def __init__(self, *args, **kwargs):
        super().__init__(*args, directory=str(ROOT), **kwargs)

    def log_message(self, fmt, *args):
        pass

    def do_GET(self):
        parsed = urllib.parse.urlparse(self.path)
        if parsed.path in ("/", "/sim"):
            data = SIM_HTML.encode("utf-8")
            self.send_response(200)
            self.send_header("Content-Type", "text/html; charset=utf-8")
            self.send_header("Content-Length", str(len(data)))
            self.end_headers()
            self.wfile.write(data)
            return
        super().do_GET()


def find_browser():
    for p in [
        r"C:\Program Files (x86)\Microsoft\Edge\Application\msedge.exe",
        r"C:\Program Files\Microsoft\Edge\Application\msedge.exe",
        r"C:\Program Files\Google\Chrome\Application\chrome.exe",
    ]:
        if Path(p).is_file():
            return p
    return shutil.which("msedge") or shutil.which("chrome")


def main():
    httpd = socketserver.TCPServer(("127.0.0.1", 0), SimHandler)
    port = httpd.server_address[1]
    t = threading.Thread(target=httpd.serve_forever, daemon=True)
    t.start()
    url = f"http://127.0.0.1:{port}/sim"
    browser = find_browser()
    if browser:
        prof = Path(os.environ.get("TEMP", ".")) / f"k8-ccnc-sim-{os.getpid()}"
        t0 = time.time()
        proc = subprocess.Popen([
            browser,
            f"--app={url}",
            "--new-window",
            "--no-first-run",
            "--no-default-browser-check",
            "--window-size=1330,780",
            "--window-position=80,60",
            f"--user-data-dir={prof}",
        ])
        proc.wait()
        # If Edge handed off to an existing process and returned immediately, keep server alive
        if time.time() - t0 < 4.0:
            try:
                time.sleep(3600)
            except KeyboardInterrupt:
                pass
        shutil.rmtree(prof, ignore_errors=True)
    else:
        import webbrowser
        webbrowser.open(url)
        try:
            while True:
                time.sleep(1)
        except KeyboardInterrupt:
            pass
    httpd.shutdown()


if __name__ == "__main__":
    main()
