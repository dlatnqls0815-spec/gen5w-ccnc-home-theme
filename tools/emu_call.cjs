// 통화 정보 카드(홈) · 지도 통화 배너(NavBarService) 에뮬레이터 시험. 차 없이 실제 앱 코드로 확인한다(1.0.39~).
//
// 순정 전화 방송(com.hkmc.phone.widgetupdate, phone_call_state 1 발신 · 2 통화 · 0 종료)을 흉내 내서:
//   1) 홈: 발신 중(시간 없음) → 통화 연결(00:00부터) → 다른 출처(CarPlay) 빈 방송에도 유지 → 종료 시 사라짐
//   2) 지도(가짜 내비 EmuNaviActivity + 실제 하단바): 같은 순서로 상단 배너 확인 + ✕ 닫기 후 새 통화엔 다시 뜨는지
// 결과 사진·보고는 --out 폴더(기본 private/emu/call-<시각>/).
//
// 사용: node tools/emu_call.cjs [--apk <k8home.apk>] [--out <폴더>]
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
const CDP_PORT = Number(process.env.K8_EMU_CDP_PORT || 9235);
if (!process.env.K8_PLAYWRIGHT && process.env.LOCALAPPDATA) {
  process.env.K8_PLAYWRIGHT = path.join(process.env.LOCALAPPDATA, 'k8-tools', 'pw', 'node_modules', 'playwright-core');
}
const WS = require(process.env.K8_PLAYWRIGHT + '/lib/utilsBundle').ws;

const args = process.argv.slice(2);
const opt = n => { const i = args.indexOf(n); return i >= 0 ? args[i + 1] : null; };
const apk = opt('--apk');
const stamp = new Date().toISOString().replace(/[-:]/g, '').replace('T', '-').slice(0, 15);
const out = opt('--out') || path.join(ROOT, 'private', 'emu', 'call-' + stamp);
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
  adb('root'); await sleep(1500);   // 내보내지 않은 서비스·화면(NavBarService, EmuNaviActivity)을 shell 에서 부르려면 root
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
const HOME = 'index\\.html';
const card = '(function(){var b=document.getElementById("call-card");if(!b||b.hidden)return "숨김";' +
  'return document.getElementById("call-card-state").textContent+" | 시간 \\""+document.getElementById("call-card-time").textContent+' +
  '"\\" | "+document.getElementById("call-card-who").textContent})()';

// 순정 전화 방송 흉내. name 은 adb 한글 깨짐을 피해 영문/숫자.
function call(state, opts) {
  const o = opts || {};
  const action = o.action || 'com.hkmc.phone.widgetupdate';
  let c = 'am broadcast -a ' + action + ' --ei phone_call_state ' + state;
  if (o.name) c += ' --es phone_call_name ' + o.name;
  if (o.number) c += ' --es phone_call_number ' + o.number;
  sh(c);
}
function btCallSetup(state, number) {
  let c = 'am broadcast -a com.broadcom.bt.hfdevice.profile.action.CALL_STATE_CHANGED --ei android.bluetooth.profile.extra.STATE ' + state;
  if (number) c += ' --es number ' + number;
  sh(c);
}
function btCallStatus(status) {
  sh('am broadcast -a com.broadcom.bt.hfdevice.profile.action.MOBIS_BT_CALL_STATUS --ei STATUS ' + status);
}
const CARPLAY = 'com.hkmc.carplay.call.widgetupdate';
// 지도 배너 / 팝업 감시 로그
function bannerLog() {
  return adb('logcat', '-d', '-s', 'K8HomeNavBar').split('\n').filter(l => /call|banner/i.test(l)).slice(-3).join(' / ');
}
function popupCallLog() {
  return adb('logcat', '-d', '-s', 'K8HomePopup').split('\n').filter(l => /call state/i.test(l)).slice(-6).join('\n');
}

(async () => {
  await ensureEmulator();
  if (apk) {
    adb('push', apk, '/data/local/tmp/k8home.apk');
    console.log('설치: ' + sh('pm install -r /data/local/tmp/k8home.apk').split('\n').pop());
  }
  console.log('앱 버전: ' + (/versionName=(\S+)/.exec(sh('dumpsys package io.github.k8home')) || [, '?'])[1]);
  call(0);
  btCallStatus(0);
  sh('am force-stop io.github.k8home');
  adb('logcat', '-c');
  // 1.0.44: emu_fake_map=true 로 라이브 지도 TextureView(mapSlot)가 켜진 상태에서도 네이티브 통화 배너가 지도에 가리지 않는지 확인
  sh('am start -n io.github.k8home/.HomeActivity --ez emu_fake_map true');
  let pid = '';
  for (let i = 0; i < 30 && !pid; i++) {
    await sleep(1000);
    const m = /webview_devtools_remote_(\d+)/.exec(sh('cat /proc/net/unix'));
    if (m) pid = m[1];
  }
  if (!pid) throw new Error('테마 WebView 디버그 소켓 없음');
  cp.spawnSync(ADB, ['-s', SERIAL, 'forward', 'tcp:' + CDP_PORT, 'localabstract:webview_devtools_remote_' + pid]);
  if (!await waitFor(HOME, 'typeof K8Home==="object"&&typeof K8CallCard==="object"', 15000)) throw new Error('홈 페이지 준비 안 됨');
  await evaluate(HOME, 'K8Home.openHome(),1');
  await sleep(2500);   // 팝업 감시 서비스가 켜질 시간
  const report = [];
  let fails = 0;
  const note = s => { report.push(s); console.log(s); };
  const expect = (label, got, ok) => { if (!ok) fails++; note(label + ': ' + got + (ok ? '  → OK' : '  → 확인 필요')); };
  const cardState = '(function(){return document.getElementById("call-card-state").textContent+" | "+document.getElementById("call-card-who").textContent+" | hidden="+document.getElementById("call-card").hidden})()';

  // ── 1) 홈 화면: 실차 전역 블루투스 방송(CALL_STATE_CHANGED + MOBIS_BT_CALL_STATUS) + 라이브 지도 위 네이티브 배너
  btCallSetup(2, '01012345678');   // DIALING
  btCallStatus(2);
  await sleep(1500);
  let v = await evaluate(HOME, cardState);
  expect('1-1 홈 · BT 전역 발신 중', v, /전화 거는 중/.test(v) && /010-1234-5678/.test(v) && /hidden=true/.test(v));
  shot('1-1-home-bt-dialing');

  await sleep(2500);   // 발신 대기 — 연결 후 00:00 시작 확인
  btCallSetup(6, '01012345678');   // setup IDLE
  btCallStatus(2);                 // ACTIVE
  await sleep(1800);
  v = await evaluate(HOME, cardState);
  expect('1-2 홈 · BT 전역 통화 연결', v, /통화 진행 중/.test(v) && /010-1234-5678/.test(v));
  shot('1-2-home-bt-connected');

  call(0, { action: CARPLAY });    // 다른 출처(CarPlay) 빈 방송
  await sleep(1200);
  v = await evaluate(HOME, cardState);
  expect('1-3 홈 · CarPlay 빈 방송 뒤 유지', v, /통화 진행 중/.test(v));

  btCallStatus(0);
  await sleep(1200);
  const popupEnded = /call state ended src=블루투스/.test(popupCallLog());
  expect('1-4 홈 · BT 전역 통화 종료', popupEnded ? 'ended' : 'still active', popupEnded);
  shot('1-4-home-bt-ended');

  // ── 2) 지도 화면(가짜 내비 + 실제 하단바) 위 통화 배너(실차 전역 BT 방송 기준)
  sh('am startservice -n io.github.k8home/.NavBarService -a io.github.k8home.action.OPENED_MAP');
  sh('am start -n io.github.k8home/.EmuNaviActivity');
  await sleep(5000);
  const attached = /attach/i.test(adb('logcat', '-d', '-s', 'K8HomeNavBar'));
  note('2-0 지도 열림 · 하단바 ' + (attached ? '붙음' : '로그 없음'));
  shot('2-0-map-idle');

  btCallSetup(2, '01012345678');
  btCallStatus(2);
  await sleep(2000);
  shot('2-1-map-bt-dialing');
  await sleep(2000);
  btCallSetup(6, '01012345678');
  btCallStatus(2);
  await sleep(2500);
  shot('2-2-map-bt-connected');
  call(0, { action: CARPLAY });
  await sleep(1500);
  shot('2-3-map-after-carplay-idle');
  note('2-1~3 배너 로그: ' + bannerLog());
  note('팝업 감시 통화 로그:\n' + popupCallLog());

  // ✕ 닫기(배너 오른쪽 끝) → 같은 통화엔 안 뜨고, 새 통화엔 다시 뜸
  sh('input tap 1866 70');   // 배너 x=1292 폭 616 의 오른쪽 끝
  await sleep(1500);
  shot('2-4-map-dismissed');
  btCallStatus(0);
  await sleep(1500);
  shot('2-5-map-ended');
  btCallSetup(2, '01099998888');
  btCallStatus(2);
  await sleep(2000);
  shot('2-6-map-new-call');
  btCallStatus(0);
  await sleep(1500);

  sh('am start -n io.github.k8home/.HomeActivity');
  note('하단바 로그(끝): ' + adb('logcat', '-d', '-s', 'K8HomeNavBar').split('\n').slice(-4).join(' / '));
  note('홈 시험 확인 필요 ' + fails + '건 (지도 배너는 사진으로 확인)');
  fs.writeFileSync(path.join(out, '00-report.txt'), report.join('\n') + '\n', 'utf8');
  console.log('사진: ' + out);
})().catch(e => { console.error(String(e && e.stack || e)); process.exitCode = 1; });
