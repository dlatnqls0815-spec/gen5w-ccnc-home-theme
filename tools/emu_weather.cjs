// 분할 날씨 '3시간 후 · 6시간 후'(1.0.40~) 에뮬레이터 시험. 차 없이 실제 앱(NavBarService → split_panel, Chrome 30)으로 확인한다.
//
// 순정 상세 날씨 방송(res_weather_info_from_cds_to_tmu)은 차 전용 꾸러미(automotive.jar)라 에뮬레이터에서 못 보낸다.
// 대신 StockWeather 가 마지막 상세 날씨를 저장해 두는 설정 값(theme.xml "stock-weather-detail")에 시간별 값을 넣고 앱을 켠다
// → StockWeather 가 읽어 분할 칸에 보내는 길(Java → JS)과 Chrome 30 화면을 확인. 꾸러미 읽기(readDetail)는 차에서만.
// 결과 사진·보고는 --out 폴더(기본 private/emu/weather-<시각>/).
//
// 사용: node tools/emu_weather.cjs [--apk <k8home.apk>] [--out <폴더>]
'use strict';
const fs = require('fs');
const path = require('path');
const cp = require('child_process');
const http = require('http');
const os = require('os');

const ROOT = path.resolve(__dirname, '..');
const SDK = process.env.ANDROID_SDK_ROOT || path.join(process.env.USERPROFILE || process.env.HOME, '.local', 'share', 'android-sdk');
const ADB = path.join(SDK, 'platform-tools', process.platform === 'win32' ? 'adb.exe' : 'adb');
const EMU = path.join(SDK, 'emulator', process.platform === 'win32' ? 'emulator.exe' : 'emulator');
const SERIAL = process.env.K8_EMU_SERIAL || 'emulator-5580';
const CDP_PORT = Number(process.env.K8_EMU_CDP_PORT || 9236);
const PKG = 'io.github.k8home';
const PREFS = '/data/data/' + PKG + '/shared_prefs/theme.xml';
if (!process.env.K8_PLAYWRIGHT && process.env.LOCALAPPDATA) {
  process.env.K8_PLAYWRIGHT = path.join(process.env.LOCALAPPDATA, 'k8-tools', 'pw', 'node_modules', 'playwright-core');
}
const WS = require(process.env.K8_PLAYWRIGHT + '/lib/utilsBundle').ws;

const args = process.argv.slice(2);
const opt = n => { const i = args.indexOf(n); return i >= 0 ? args[i + 1] : null; };
const apk = opt('--apk');
const stamp = new Date().toISOString().replace(/[-:]/g, '').replace('T', '-').slice(0, 15);
const out = opt('--out') || path.join(ROOT, 'private', 'emu', 'weather-' + stamp);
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
  adb('root'); await sleep(1500);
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
const xmlEsc = s => s.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;');

// 저장된 상세 날씨에 시간별 값 넣기(앱을 멈춘 뒤). 다른 설정 값은 그대로 둔다.
function injectDetail(detail) {
  const tmp = path.join(os.tmpdir(), 'k8-theme-prefs.xml');
  const had = !/No such file/.test(sh('ls ' + PREFS));   // 없을 때 오류 글에도 theme.xml 이 들어 있다
  let xml = '';
  if (had) {
    adb('pull', PREFS, tmp);
    xml = fs.readFileSync(tmp, 'utf8');
  }
  if (!/<map>/.test(xml)) xml = "<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map>\n</map>\n";
  xml = xml.replace(/\s*<string name="stock-weather-detail">[\s\S]*?<\/string>/, '');
  xml = xml.replace('</map>', '    <string name="stock-weather-detail">' + xmlEsc(JSON.stringify(detail)) + '</string>\n</map>');
  fs.writeFileSync(tmp, xml, 'utf8');
  const uid = (/userId=(\d+)/.exec(sh('dumpsys package ' + PKG)) || [])[1];
  sh('mkdir -p /data/data/' + PKG + '/shared_prefs');
  adb('push', tmp, PREFS);
  if (uid) sh('chown ' + uid + ':' + uid + ' /data/data/' + PKG + '/shared_prefs ' + PREFS);
  sh('chmod 660 ' + PREFS);
  fs.unlinkSync(tmp);
}

const PANEL = 'split_panel';
const HOME = 'index\\.html';
const hrState = '(function(){var b=document.getElementById("wx-in"),r=b&&b.querySelector(".wx-hr");' +
  'return (b?b.className||"-":"없음")+" | "+(r?r.innerText.replace(/\\s+/g," "):"시간별 없음")})()';

(async () => {
  await ensureEmulator();
  if (apk) {
    adb('push', apk, '/data/local/tmp/k8home.apk');
    console.log('설치: ' + sh('pm install -r /data/local/tmp/k8home.apk').split('\n').pop());
  }
  console.log('앱 버전: ' + (/versionName=(\S+)/.exec(sh('dumpsys package ' + PKG)) || [, '?'])[1]);
  sh('am force-stop ' + PKG);
  injectDetail({ loc: '역삼1동', icon: 13, temp: 4, hum: 55, dust: 1, ufp: 2, pop: 30, at: Date.now(),
    fc: [{ hi: 7, lo: -1, time: '' }],
    hr: [{ h: 3, icon: 13, temp: 2, pop: 60, rain: 0 }, { h: 6, icon: 2, temp: -1, pop: 20, rain: 0 }] });
  adb('logcat', '-c');
  sh('am start -n ' + PKG + '/.HomeActivity');
  let pid = '';
  for (let i = 0; i < 30 && !pid; i++) {
    await sleep(1000);
    const m = /webview_devtools_remote_(\d+)/.exec(sh('cat /proc/net/unix'));
    if (m) pid = m[1];
  }
  if (!pid) throw new Error('테마 WebView 디버그 소켓 없음');
  cp.spawnSync(ADB, ['-s', SERIAL, 'forward', 'tcp:' + CDP_PORT, 'localabstract:webview_devtools_remote_' + pid]);
  if (!await waitFor(HOME, 'typeof K8Home==="object"', 15000)) throw new Error('홈 페이지 준비 안 됨');
  await evaluate(HOME, 'K8Home.openHome(),1');
  const report = [];
  let fails = 0;
  const note = s => { report.push(s); console.log(s); };
  const expect = (label, got, ok) => { if (!ok) fails++; note(label + ': ' + got + (ok ? '  → OK' : '  → 확인 필요')); };

  sh('am startservice -n ' + PKG + '/.NavBarService -a ' + PKG + '.action.EMU_SPLIT --es op open');
  if (!await waitFor(PANEL, 'typeof K8Split==="object"&&document.querySelectorAll(".dots i").length>0', 15000)) {
    note('분할 칸이 안 떴음: ' + adb('logcat', '-d', '-s', 'K8HomeNavBar').split('\n').slice(-6).join(' / '));
    process.exitCode = 1; return;
  }
  await evaluate(PANEL, 'K8Split.wantPage("weather"),1');
  await sleep(1500);
  let v = await evaluate(PANEL, hrState);
  expect('1) 낮 · 저장된 상세 날씨 → 분할 칸', v, /wx-hr-on/.test(v) && /3시간 후/.test(v) && /60%/.test(v) && /6시간 후/.test(v));
  shot('1-day');

  await evaluate(PANEL, 'K8Split.night(true),1');
  await sleep(800);
  shot('2-night');
  await evaluate(PANEL, 'K8Split.night(false),1');

  // 겹침(Chrome 30 실제 배치)
  const overlapExpr = '(function(){var q=function(s){var e=document.querySelector("#wx-in "+s);return e?e.getBoundingClientRect():null};' +
    'var hr=q(".wx-hr"),row=q(".wx-row"),upd=q(".wx-upd"),bad=[];' +
    'if(hr&&row&&row.bottom>hr.top+1)bad.push("정보줄-시간별");if(hr&&upd&&hr.bottom>upd.top+1)bad.push("시간별-업데이트");' +
    'var ico=document.querySelectorAll("#wx-in .wx-hico");for(var i=0;i<ico.length;i++){var r=ico[i].getBoundingClientRect();if(r.width<16)bad.push("아이콘 크기 "+r.width)}' +
    'return bad.join(", ")||"겹침 없음"})()';
  let overlap = await evaluate(PANEL, overlapExpr);
  expect('3) Chrome 30 배치 · 자체 분할 칸', overlap, overlap === '겹침 없음');

  // 4) HMG-API 분할 위젯 배치(차가 실제로 쓰는 616x602 위젯 모드)를 같은 Chrome 30 에서
  await evaluate(PANEL, 'K8Split.widget("weather",false),1');
  await sleep(1200);
  v = await evaluate(PANEL, hrState);
  overlap = await evaluate(PANEL, overlapExpr);
  expect('4) 위젯 모드', v + ' | ' + overlap, /wx-hr-on/.test(v) && overlap === '겹침 없음');
  shot('4-widget-mode');

  const errs = await evaluate(PANEL, 'window.__splitErr||[]').catch(() => []);
  if (errs && errs.length) { fails++; note('페이지 오류: ' + errs.join(' / ')); }
  sh('am startservice -n ' + PKG + '/.NavBarService -a ' + PKG + '.action.EMU_SPLIT --es op close');
  note('확인 필요 ' + fails + '건');
  fs.writeFileSync(path.join(out, '00-report.txt'), report.join('\n') + '\n', 'utf8');
  console.log('사진: ' + out);
})().catch(e => { console.error(String(e && e.stack || e)); process.exitCode = 1; });
