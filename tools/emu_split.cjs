// 지도 분할 칸(split_panel.html) 에뮬레이터 시험. 차 없이 실제 앱 코드(NavBarService)로 확인한다.
//
// 에뮬레이터엔 순정 내비가 없어 분할 칸이 원래 안 뜬다 → 1.0.26 부터 에뮬레이터에서만 듣는 시험 명령
// (NavBarService EMU_SPLIT)으로 분할 칸만 띄운다. 그 위에서:
//   1) 기본 페이지(미디어·가사·날씨, 하이브리드는 에뮬레이터에 없음)
//   2) 홈 설정 화면에서 분할 화면 목록을 바꿈(날씨 맨 위, 가사 끔) → 분할 칸이 그대로 따라오는지(저장값 → Java → K8Split.pages)
//   3) 순정 날씨 방송을 흉내(response_weather_to_navi, 내비 코드 0 맑음·1 흐림·2 비) → 날씨 페이지
//   4) 설정을 처음대로 돌림
// 결과 사진·보고는 --out 폴더(기본 private/emu/split-<시각>/).
//
// 사용: node tools/emu_split.cjs [--apk <k8home.apk>] [--out <폴더>]
// 필요: AVD k8-ccnc(emu_screens.cjs 와 같은 에뮬레이터), playwright-core(K8_PLAYWRIGHT).
'use strict';
const fs = require('fs');
const path = require('path');
const cp = require('child_process');
const http = require('http');

const ROOT = path.resolve(__dirname, '..');
const SDK = process.env.ANDROID_SDK_ROOT || path.join(process.env.USERPROFILE || process.env.HOME, '.local', 'share', 'android-sdk');
const ADB = path.join(SDK, 'platform-tools', process.platform === 'win32' ? 'adb.exe' : 'adb');
const EMU = path.join(SDK, 'emulator', process.platform === 'win32' ? 'emulator.exe' : 'emulator');
const SERIAL = process.env.K8_EMU_SERIAL || 'emulator-5580';
const CDP_PORT = Number(process.env.K8_EMU_CDP_PORT || 9234);
if (!process.env.K8_PLAYWRIGHT && process.env.LOCALAPPDATA) {
  process.env.K8_PLAYWRIGHT = path.join(process.env.LOCALAPPDATA, 'k8-tools', 'pw', 'node_modules', 'playwright-core');
}
const WS = require(process.env.K8_PLAYWRIGHT + '/lib/utilsBundle').ws;

const args = process.argv.slice(2);
const opt = n => { const i = args.indexOf(n); return i >= 0 ? args[i + 1] : null; };
const apk = opt('--apk');
const stamp = new Date().toISOString().replace(/[-:]/g, '').replace('T', '-').slice(0, 15);
const out = opt('--out') || path.join(ROOT, 'private', 'emu', 'split-' + stamp);
fs.mkdirSync(out, { recursive: true });

const sleep = ms => new Promise(ok => setTimeout(ok, ms));
function adb(...a) {
  const r = cp.spawnSync(ADB, ['-s', SERIAL, ...a], { encoding: 'utf8' });
  return ((r.stdout || '') + (r.stderr || '')).replace(/\r/g, '').trim();
}
const sh = cmd => adb('shell', cmd);

async function ensureEmulator() {
  const list = cp.spawnSync(ADB, ['devices'], { encoding: 'utf8' }).stdout || '';
  if (!new RegExp(SERIAL + '\\s+device').test(list)) {
    console.log('에뮬레이터 켜는 중…');
    cp.spawn(EMU, ['-avd', 'k8-ccnc', '-no-window', '-no-audio', '-no-boot-anim', '-no-snapshot',
      '-writable-system', '-gpu', 'swiftshader_indirect', '-port', '5580'], { detached: true, stdio: 'ignore' }).unref();
  }
  const ready = () => sh('getprop sys.boot_completed') === '1' || /^package:/m.test(sh('pm path android'));
  for (let i = 0; i < 120 && !ready(); i++) await sleep(2000);
  if (!ready()) throw new Error('에뮬레이터 부팅 안 됨');
  adb('root'); await sleep(1500);   // 내보내지 않은 서비스(NavBarService)를 shell 에서 부르려면 root
}

function targets() {
  return new Promise((ok, fail) => {
    http.get({ host: '127.0.0.1', port: CDP_PORT, path: '/json' }, r => {
      let b = ''; r.on('data', c => b += c); r.on('end', () => { try { ok(JSON.parse(b)); } catch (e) { fail(e); } });
    }).on('error', fail);
  });
}
let seq = 0;
async function evaluate(page, expr) {
  const t = (await targets()).find(x => new RegExp(page).test(x.url));
  if (!t) throw new Error(page + ' 페이지 없음');
  return new Promise((ok, fail) => {
    const ws = new WS(t.webSocketDebuggerUrl), id = ++seq;
    const timer = setTimeout(() => { ws.close(); fail(new Error('evaluate 시간 초과')); }, 8000);
    ws.on('open', () => ws.send(JSON.stringify({ id, method: 'Runtime.evaluate', params: { expression: expr, returnByValue: true } })));
    ws.on('message', d => {
      const m = JSON.parse(d);
      if (m.id !== id) return;
      clearTimeout(timer); ws.close();
      ok(m.result && m.result.result ? m.result.result.value : undefined);
    });
    ws.on('error', e => { clearTimeout(timer); fail(e); });
  });
}
async function waitFor(page, expr, ms) {
  for (let i = 0; i < (ms || 10000) / 500; i++) {
    try { if (await evaluate(page, expr)) return true; } catch (ignored) { }
    await sleep(500);
  }
  return false;
}
function shot(name) {
  sh('screencap -p /data/local/tmp/emu.png');
  adb('pull', '/data/local/tmp/emu.png', path.join(out, name + '.png'));
}
const PANEL = 'split_panel';
const HOME = 'index\\.html';
const panelState = '(function(){var d=document.querySelectorAll(".dots i"),on=-1;for(var i=0;i<d.length;i++)if(d[i].className==="on")on=i;' +
  'var v=[];["album","lyrics","hybrid","weather"].forEach(function(n){var e=document.getElementById("page-"+n);' +
  'if(e&&e.style.display!=="none")v.push({n:n,top:parseInt(e.style.top,10)||0})});v.sort(function(a,b){return a.top-b.top});' +
  'return v.map(function(x){return x.n}).join(",")+" | 점 "+d.length+"개, 보는 칸 "+on})()';
// 설정 › 분할 화면 목록을 손으로 누르듯 바꾼다(▲ 는 화면에서 숨겨 둔 단추지만 같은 동작).
const setList = order => '(function(){K8Home.showPage("screenlayout");document.querySelector("[data-sl-tab=split]").click();' +
  'var want=' + JSON.stringify(order) + ',ids=want.map(function(w){return w.replace(/^!/,"")});' +
  'var rows=function(){return [].slice.call(document.querySelectorAll("[data-widget-card]"))};' +
  'var at=function(id){return rows().map(function(r){return r.getAttribute("data-widget-card")}).indexOf(id)};' +
  'ids.forEach(function(id,k){for(var n=0;n<8&&at(id)>k;n++)rows()[at(id)].querySelector("[data-split-up]").click();});' +
  'want.forEach(function(w){var off=w.charAt(0)==="!",row=rows()[at(w.replace(/^!/,""))];' +
  'if(row&&(row.getAttribute("aria-checked")==="true")===off)row.querySelector("[data-split-toggle]").click();});' +
  'return rows().map(function(r){return (r.getAttribute("aria-checked")==="true"?"":"!")+r.getAttribute("data-widget-card")}).join(",")})()';
function weather(type, temp) {
  const e = 'com.hkmc.extras.weather.navi_';
  sh('am broadcast -a com.hkmc.intent.action.response_weather_to_navi --ez ' + e + 'result true --ef ' + e + 'temp ' + temp +
    ' --ei ' + e + 'weathertype ' + type);
}

(async () => {
  await ensureEmulator();
  if (apk) {
    adb('push', apk, '/data/local/tmp/k8home.apk');
    console.log('설치: ' + sh('pm install -r /data/local/tmp/k8home.apk').split('\n').pop());
  }
  sh('am force-stop io.github.k8home');
  sh('am start -n io.github.k8home/.HomeActivity');
  let pid = '';
  for (let i = 0; i < 30 && !pid; i++) {
    await sleep(1000);
    const m = /webview_devtools_remote_(\d+)/.exec(sh('cat /proc/net/unix'));
    if (m) pid = m[1];
  }
  if (!pid) throw new Error('테마 WebView 디버그 소켓 없음');
  cp.spawnSync(ADB, ['-s', SERIAL, 'forward', 'tcp:' + CDP_PORT, 'localabstract:webview_devtools_remote_' + pid]);
  if (!await waitFor(HOME, 'typeof K8Home==="object"', 15000)) throw new Error('홈 페이지 준비 안 됨');
  const report = [];
  const note = s => { report.push(s); console.log(s); };

  await evaluate(HOME, setList(['album', 'lyrics', 'hybrid', 'weather']));   // 시작은 기본 목록
  await evaluate(HOME, 'K8Home.openHome()');
  sh('am startservice -n io.github.k8home/.NavBarService -a io.github.k8home.action.EMU_SPLIT --es op open');
  if (!await waitFor(PANEL, 'typeof K8Split==="object"&&document.querySelectorAll(".dots i").length>0', 15000)) {
    note('분할 칸이 안 떴음: ' + adb('logcat', '-d', '-s', 'K8HomeNavBar').split('\n').slice(-8).join(' / '));
    process.exitCode = 1; return;
  }
  await sleep(1500);
  note('1) 기본: ' + await evaluate(PANEL, panelState));
  shot('1-default');

  // 2) 설정에서 바꾸기(분할 칸이 열린 채로) → 저장값 리스너가 바로 넘기는지
  await evaluate(PANEL, 'K8Split.page(0),1');
  note('2) 설정 목록: ' + await evaluate(HOME, setList(['weather', 'album', '!lyrics', 'hybrid'])));
  await sleep(1500);
  const after = await evaluate(PANEL, panelState);
  note('   분할 칸: ' + after + (/^weather,album \| 점 2개/.test(after) ? '  → 연동 OK' : '  → 연동 안 됨'));
  shot('2-settings-changed');

  // 3) 순정 날씨 방송 흉내(내비 코드 0 맑음 · 1 흐림 · 2 비)
  for (const [type, temp, name] of [[0, 4.5, '맑음'], [1, 3, '흐림'], [2, 1.5, '비']]) {
    weather(type, temp);
    await sleep(1200);
    await evaluate(PANEL, 'K8Split.wantPage("weather"),1');
    await sleep(600);
    const txt = await evaluate(PANEL, 'document.getElementById("wx-in").innerText.replace(/\\s+/g," ")');
    note('3) 날씨 코드 ' + type + ': ' + txt + (txt.indexOf(name) >= 0 ? '  → OK' : '  → 문구 다름(' + name + ' 기대)'));
    shot('3-weather-' + type);
  }

  // 4) 원래대로
  await evaluate(HOME, setList(['album', 'lyrics', 'hybrid', 'weather']));
  await sleep(1200);
  note('4) 되돌림: ' + await evaluate(PANEL, panelState));
  const errs = await evaluate(PANEL, 'window.__splitErr||[]').catch(() => []);
  sh('am startservice -n io.github.k8home/.NavBarService -a io.github.k8home.action.EMU_SPLIT --es op close');
  await evaluate(HOME, 'K8Home.openHome(),1').catch(() => {});
  note('분할 칸 로그: ' + adb('logcat', '-d', '-s', 'K8HomeNavBar').split('\n').filter(l => /split|emu/i.test(l)).slice(-4).join(' / '));
  if (errs && errs.length) note('페이지 오류: ' + errs.join(' / '));
  fs.writeFileSync(path.join(out, '00-report.txt'), report.join('\n') + '\n', 'utf8');
  console.log('사진: ' + out);
})().catch(e => { console.error(String(e && e.stack || e)); process.exitCode = 1; });
