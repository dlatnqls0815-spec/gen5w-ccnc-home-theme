// 1.0.142 렉·누수 점검: 홈 화면(WebView, Chrome 30) 반복 소크 (에뮬레이터 전용, 차 설정 쓰기 없음).
//  홈 → 앱 → 미디어(BT/USB) → 라디오 → 설정 → 화면구성 → 대기화면 → 홈 을 한 바퀴로, 바퀴마다 곡 정보를 바꿔 넣으며
//  ① DOM 노드 수 ② JS 힙(performance.memory) ③ 살아 있는 setTimeout/setInterval 수(시작 뒤 새로 건 것)
//  ④ 화면 전환 중 rAF 프레임 간격(긴 프레임 >50ms 수, p95) ⑤ 앱 프로세스 PSS·스레드·FD 를 잰다.
//  바퀴가 늘수록 ①②③⑤가 계속 오르면 누수, ④가 나쁘면 전환 렉.
// 사용: K8_EMU_SERIAL=emulator-5620 K8_EMU_CDP_PORT=9420 node tools/emu_web_soak.cjs [--apk <apk>] [--rounds 30] [--out <폴더>]
'use strict';
const fs = require('fs');
const path = require('path');
const cp = require('child_process');

const ROOT = path.resolve(__dirname, '..');
const SDK = process.env.ANDROID_SDK_ROOT || path.join(process.env.USERPROFILE || process.env.HOME, '.local', 'share', 'android-sdk');
const ADB = path.join(SDK, 'platform-tools', process.platform === 'win32' ? 'adb.exe' : 'adb');
const SERIAL = process.env.K8_EMU_SERIAL || 'emulator-5580';
const CDP_PORT = Number(process.env.K8_EMU_CDP_PORT || 9333);
process.env.K8_CDP_PORT = String(CDP_PORT);
if (!process.env.K8_PLAYWRIGHT && process.env.LOCALAPPDATA) {
  process.env.K8_PLAYWRIGHT = path.join(process.env.LOCALAPPDATA, 'k8-tools', 'pw', 'node_modules', 'playwright-core');
}
const { evaluate } = require('./car_cdp.cjs');

const args = process.argv.slice(2);
const opt = (n, d) => { const i = args.indexOf(n); return i >= 0 && i + 1 < args.length ? args[i + 1] : d; };
const apk = opt('--apk', '');
const rounds = Math.max(2, Number(opt('--rounds', '30')));
const out = path.resolve(ROOT, opt('--out', path.join('private', 'emu', 'web-soak-' + Date.now())));
fs.mkdirSync(out, { recursive: true });
const PKG = 'io.github.k8home';
const sleep = ms => new Promise(ok => setTimeout(ok, ms));
const adb = (...a) => { const r = cp.spawnSync(ADB, ['-s', SERIAL, ...a], { encoding: 'utf8', timeout: 60000 }); return ((r.stdout || '') + (r.stderr || '')).replace(/\r/g, '').trim(); };
const sh = c => adb('shell', c);

function pidOf() {
  for (const line of sh('ps').split('\n')) {
    const c = line.trim().split(/\s+/);
    if (c[c.length - 1] === PKG) return c[1];
  }
  return '';
}
function proc(pid) {
  const mem = sh('dumpsys meminfo ' + PKG);
  const pss = Number((/TOTAL\s+(\d+)/.exec(mem) || [, 0])[1]);
  const threads = sh('ls /proc/' + pid + '/task').split(/\s+/).filter(Boolean).length;
  const fds = sh('su 0 ls /proc/' + pid + '/fd').split(/\s+/).filter(Boolean).length;
  return { pssKb: pss, threads, fds };
}

const PAGES = [
  'K8Home.openHome()',
  'K8Home.showPage("apps1")',
  'K8Home.setMediaSource("bt"), K8Home.showPage("music")',
  'K8Home.setMediaSource("usb"), K8Home.showPage("music")',
  'K8Home.setMediaSource("fm"), K8Home.showPage("radio")',
  'K8Home.showPage("settings")',
  'K8Home.showPage("screenlayout")',
  'K8Home.showPage("standby")',
  'K8Home.openHome()',
];

// 페이지 안 계측: 새로 건 타이머 수, rAF 프레임 간격 기록.
const PROBE = '(function(){if(window.__soak)return 1;var S=window.__soak={t:{},i:{},n:0,frames:[],rec:false};' +
  'var st=window.setTimeout,ct=window.clearTimeout,si=window.setInterval,ci=window.clearInterval;' +
  'window.setTimeout=function(f,ms){var id=st.apply(window,arguments);S.t[id]=1;st(function(){delete S.t[id];},(ms|0)+5);return id;};' +
  'window.clearTimeout=function(id){delete S.t[id];return ct(id);};' +
  'window.setInterval=function(){var id=si.apply(window,arguments);S.i[id]=1;return id;};' +
  'window.clearInterval=function(id){delete S.i[id];return ci(id);};' +
  'var last=0;function loop(ts){if(S.rec&&last)S.frames.push(ts-last);last=ts;window.requestAnimationFrame(loop);}window.requestAnimationFrame(loop);return 1;})()';
const SAMPLE = '(function(){var S=window.__soak;var m=window.performance&&performance.memory;' +
  'return {dom:document.getElementsByTagName("*").length,heap:m?m.usedJSHeapSize:-1,timers:Object.keys(S.t).length,intervals:Object.keys(S.i).length,' +
  'err:(window.__emuErr||[]).length};})()';

(async () => {
  if (apk) {
    adb('push', apk, '/data/local/tmp/k8home.apk');
    console.log('설치: ' + sh('pm install -r /data/local/tmp/k8home.apk').split('\n').pop());
  }
  sh('am force-stop ' + PKG);
  sh('am start -n ' + PKG + '/.HomeActivity');
  let wpid = '';
  for (let i = 0; i < 30 && !wpid; i++) {
    await sleep(1000);
    const m = /webview_devtools_remote_(\d+)/.exec(sh('cat /proc/net/unix'));
    if (m) wpid = m[1];
  }
  if (!wpid) throw new Error('테마 WebView 디버그 소켓 없음');
  cp.spawnSync(ADB, ['-s', SERIAL, 'forward', '--remove', 'tcp:' + CDP_PORT]);
  cp.spawnSync(ADB, ['-s', SERIAL, 'forward', 'tcp:' + CDP_PORT, 'localabstract:webview_devtools_remote_' + wpid]);
  await sleep(6000);
  await evaluate('(function(){window.__emuErr=[];window.addEventListener("error",function(e){window.__emuErr.push(String(e.message)+" @"+e.lineno);});return 1;})()');
  await evaluate(PROBE);
  const pid = pidOf();
  const rows = [];
  const allFrames = [];
  for (let r = 0; r < rounds; r++) {
    const title = 'Soak Song ' + r, artist = 'Artist ' + (r % 5);
    await evaluate('K8Home.mediaChanged(' + JSON.stringify(title) + ',' + JSON.stringify(artist) + ',true,' + (r * 1000) + ',240000,"bt",null),1');
    await evaluate('(window.__soak.frames=[],window.__soak.rec=true,1)');
    for (const js of PAGES) {
      await evaluate('(function(){try{' + js + ';return 1}catch(e){window.__emuErr.push("soak "+e.message);return 0}})()');
      await sleep(450);
    }
    const fr = await evaluate('(window.__soak.rec=false,window.__soak.frames)');
    allFrames.push(...fr);
    const s = await evaluate(SAMPLE);
    const p = (r % 5 === 0 || r === rounds - 1) ? proc(pid) : null;
    const long = fr.filter(x => x > 50).length;
    rows.push(Object.assign({ round: r, frames: fr.length, long50: long }, s, p || {}));
    console.log(`#${r} dom=${s.dom} heap=${(s.heap / 1048576).toFixed(2)}MB timers=${s.timers} intervals=${s.intervals} err=${s.err} frames=${fr.length} long>50ms=${long}` +
      (p ? ` pss=${(p.pssKb / 1024).toFixed(1)}MB threads=${p.threads} fds=${p.fds}` : ''));
  }
  // 힙은 GC 시점에 따라 흔들리므로 마지막에 한 번 더(2초 쉰 뒤) 잰다.
  await sleep(2500);
  const fin = await evaluate(SAMPLE);
  allFrames.sort((a, b) => a - b);
  const pct = q => allFrames.length ? allFrames[Math.min(allFrames.length - 1, Math.floor(allFrames.length * q))] : 0;
  const first = rows[1] || rows[0], last = rows[rows.length - 1];
  const sum = {
    rounds, pid, dom: [first.dom, last.dom, fin.dom], heapMB: [first.heap / 1048576, last.heap / 1048576, fin.heap / 1048576].map(v => +v.toFixed(2)),
    timers: [first.timers, last.timers], intervals: [first.intervals, last.intervals],
    pssMB: [rows[0].pssKb / 1024, last.pssKb / 1024].map(v => +v.toFixed(1)), threads: [rows[0].threads, last.threads], fds: [rows[0].fds, last.fds],
    frames: allFrames.length, long50: allFrames.filter(x => x > 50).length, p50ms: +pct(0.5).toFixed(1), p95ms: +pct(0.95).toFixed(1), p99ms: +pct(0.99).toFixed(1),
    jsErrors: await evaluate('window.__emuErr.slice(0,20)'),
  };
  fs.writeFileSync(path.join(out, 'web-soak.json'), JSON.stringify({ sum, rows }, null, 2));
  console.log('WEB_SOAK ' + JSON.stringify(sum));
})().catch(e => { console.error('WEB_SOAK_FAIL', e && e.stack || e); process.exit(1); });
