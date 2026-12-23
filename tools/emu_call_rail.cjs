// 전화 수신 때 사이드 공조바(94px)가 꺼지지 않는지 에뮬레이터 시험(1.0.131~).
//
//   node tools/emu_call_rail.cjs --apk <k8home.apk> [--serial emulator-5580] [--fake-hmg <가짜 분할 모듈 폴더>] [--out <폴더>]
//   가짜 모듈 폴더: fake.apk(kr.blackr.customsplit, 빈 SettingsActivity) + state.json + mod.json(widgets-bench.zip 의 mod.json)
//
// 두 가지를 차례로 본다.
//   A) HMG 분할 모듈 있음(가짜 kr.blackr.customsplit + /data/hmgapi 상태 파일로 흉내): 통화 중에도 공조바 유지 · 하단바 1826
//   B) 모듈 없음(우리 분할 칸): 통화 때 분할 칸이 순정 통화 화면에 자리를 내주므로 공조바 숨김 · 하단바 1920 (기존 동작)
// 시험이 끝나면 가짜 모듈·상태 파일을 지운다. 차에서는 쓰지 않는다(에뮬레이터 전용).
'use strict';
const fs = require('fs');
const path = require('path');
const cp = require('child_process');

const ROOT = path.resolve(__dirname, '..');
const SDK = process.env.ANDROID_SDK_ROOT || path.join(process.env.USERPROFILE || process.env.HOME, '.local', 'share', 'android-sdk');
const ADB = path.join(SDK, 'platform-tools', process.platform === 'win32' ? 'adb.exe' : 'adb');
const SERIAL = (() => { const i = process.argv.indexOf('--serial'); return i >= 0 ? process.argv[i + 1] : (process.env.K8_EMU_SERIAL || 'emulator-5580'); })();
const PKG = 'io.github.k8home';
const PREFS_XML = '/data/data/io.github.k8home/shared_prefs/theme.xml';
const args = process.argv.slice(2);
const opt = (n, d) => { const i = args.indexOf(n); return i >= 0 ? args[i + 1] : d; };
const apk = opt('--apk', '');
const fakeDir = opt('--fake-hmg', path.join(ROOT, 'private', 'emu', 'hmgfake'));
const stamp = new Date().toISOString().replace(/[-:]/g, '').replace('T', '-').slice(0, 15);
const out = opt('--out', path.join(ROOT, 'private', 'emu', 'call-rail-' + stamp));
fs.mkdirSync(out, { recursive: true });

const sleep = ms => new Promise(ok => setTimeout(ok, ms));
function adb(...a) {
  const r = cp.spawnSync(ADB, ['-s', SERIAL, ...a], { encoding: 'utf8', timeout: 60000, env: Object.assign({}, process.env, { MSYS_NO_PATHCONV: '1' }) });
  return ((r.stdout || '') + (r.stderr || '')).replace(/\r/g, '').trim();
}
const sh = c => adb('shell', c);

function block(raw, title) {
  const re = new RegExp('Window #\\d+\\s+Window\\{[^}]*\\s' + title + '\\}:[\\s\\S]*?(?=Window #\\d+\\s+Window\\{|$)');
  const m = re.exec(raw);
  return m ? m[0] : null;
}
function visible(raw, title) {
  const b = block(raw, title);
  if (!b || !b.includes('mHasSurface=true') || !b.includes('isReadyForDisplay()=true')) return false;
  const am = /alpha=([0-9.]+)/.exec(b);
  return !(am && parseFloat(am[1]) <= 0.01);
}
function width(raw, title) {
  const b = block(raw, title);
  const f = b && /mFrame=\[(\d+),(\d+)\]\[(\d+),(\d+)\]/.exec(b);
  return f ? Number(f[3]) - Number(f[1]) : -1;
}
const state = () => { const r = sh('dumpsys window windows'); return { rail: visible(r, 'K8HomeClimateRail'), nav: width(r, 'K8HomeNavBar') }; };
async function waitFor(pred, ms) {
  const end = Date.now() + ms;
  let s = state();
  while (!pred(s) && Date.now() < end) { await sleep(200); s = state(); }
  return s;
}
function shot(name) {
  sh('screencap -p /data/local/tmp/k8cr.png');
  adb('pull', '/data/local/tmp/k8cr.png', path.join(out, name + '.png'));
  sh('rm -f /data/local/tmp/k8cr.png');
}
function sendCall(active) {
  if (active) {
    sh('am broadcast -a com.broadcom.bt.hfdevice.profile.action.CALL_STATE_CHANGED --ei android.bluetooth.profile.extra.STATE 2 --es number 01012345678');
    sh('am broadcast -a com.broadcom.bt.hfdevice.profile.action.MOBIS_BT_CALL_STATUS --ei STATUS 2');
  } else {
    sh('am broadcast -a com.broadcom.bt.hfdevice.profile.action.CALL_STATE_CHANGED --ei android.bluetooth.profile.extra.STATE 6');
    sh('am broadcast -a com.broadcom.bt.hfdevice.profile.action.MOBIS_BT_CALL_STATUS --ei STATUS 0');
  }
}
function setRailPref() {
  const cur = sh(`cat ${PREFS_XML} 2>/dev/null`);
  let xml = cur.includes('<map>') ? cur : '<?xml version="1.0" encoding="utf-8" standalone="yes" ?>\n<map>\n</map>';
  const put = (re, line) => { xml = re.test(xml) ? xml.replace(re, line) : xml.replace('</map>', '    ' + line + '\n</map>'); };
  put(/<string name="side-climate-bar">[^<]*<\/string>/, '<string name="side-climate-bar">rail</string>');
  put(/<boolean name="stock-nav-bar-preview"[^>]*\/>/, '<boolean name="stock-nav-bar-preview" value="true" />');
  put(/<boolean name="nav-bar-always"[^>]*\/>/, '<boolean name="nav-bar-always" value="true" />');
  const tmp = path.join(out, '_prefs.xml');
  fs.writeFileSync(tmp, xml.trim() + '\n', 'utf8');
  adb('push', tmp, '/data/local/tmp/_k8_prefs.xml');
  const uid = (/u0_a(\d+)/.exec(sh(`ls -ld /data/data/${PKG}`)) || [])[1] ? String(10000 + Number(/u0_a(\d+)/.exec(sh(`ls -ld /data/data/${PKG}`))[1])) : '';
  sh(`sh -c 'mkdir -p /data/data/${PKG}/shared_prefs; cp /data/local/tmp/_k8_prefs.xml ${PREFS_XML}; chmod 660 ${PREFS_XML};${uid ? ` chown ${uid}:${uid} ${PREFS_XML};` : ''} rm -f /data/local/tmp/_k8_prefs.xml'`);
  fs.unlinkSync(tmp);
}
function fakeHmg(on) {
  if (on) {
    // 경로에 한글이 있으면 adb install 이 원격 파일 이름을 못 만들어 실패하므로, 이름을 정해 올린 뒤 pm install 한다.
    adb('push', path.join(fakeDir, 'fake.apk'), '/data/local/tmp/k8fake.apk');
    const r = sh('pm install -r /data/local/tmp/k8fake.apk; rm -f /data/local/tmp/k8fake.apk');
    if (!/Success/.test(r) || !/kr\.blackr\.customsplit/.test(sh('pm list packages kr.blackr'))) throw new Error('가짜 분할 모듈 설치 실패: ' + r.split('\n').pop());
    sh('mkdir -p /data/hmgapi/public /data/hmgapi/mods/custom-split-main');
    const st = JSON.parse(fs.readFileSync(path.join(fakeDir, 'state.json'), 'utf8'));
    st.emu_hooks = true;   // 1.0.151: 에뮬레이터에는 HMG-API 훅이 없으므로 "켜진 차"로 표시
    const stFile = path.join(fakeDir, '_state-on.json');
    fs.writeFileSync(stFile, JSON.stringify(st));
    adb('push', stFile, '/data/hmgapi/public/state.json');
    fs.unlinkSync(stFile);
    adb('push', path.join(fakeDir, 'mod.json'), '/data/hmgapi/mods/custom-split-main/mod.json');
    sh('chmod 755 /data/hmgapi /data/hmgapi/public /data/hmgapi/mods /data/hmgapi/mods/custom-split-main');
    sh('chmod 644 /data/hmgapi/public/state.json /data/hmgapi/mods/custom-split-main/mod.json');
  } else {
    adb('uninstall', 'kr.blackr.customsplit');
    sh('rm -rf /data/hmgapi');
  }
}

async function scenario(label, hmg, expectRailInCall) {
  console.log(`\n[${label}] HMG 분할 모듈 ${hmg ? '있음(흉내)' : '없음'}`);
  sh(`am force-stop ${PKG}`);
  fakeHmg(hmg);
  setRailPref();
  // 가짜 모듈 설치 방송에 앱이 먼저 켜져 상태 파일 전에 모듈 감지를 끝냈을 수 있어 한 번 더 끈다(K8App 시작 때 감지).
  sh(`am force-stop ${PKG}`);
  sh('logcat -c');
  await sleep(500);
  // 전화 상태는 PopupGuardService 가 받으므로 부팅 방송으로 먼저 띄운다(emu_scenario_suite S1 과 같음).
  sh(`am broadcast -a android.intent.action.BOOT_COMPLETED -n ${PKG}/.BootReceiver`);
  await sleep(1800);
  // 실차처럼 홈 화면을 한 번 띄워 분할 모듈 감지(SplitExtension.refresh)를 확실히 한다.
  sh(`am start -n ${PKG}/.HomeActivity`);
  await sleep(2500);
  // 부팅 방송 뒤 홈 화면이 늦게 올라와 가짜 내비를 덮을 수 있어, 하단바가 붙을 때까지 최대 3번 다시 연다.
  for (let t = 0; t < 3; t++) {
    sh(`am start -n ${PKG}/.EmuNaviActivity`);
    await sleep(900);
    sh(`am startservice -n ${PKG}/.NavBarService -a io.github.k8home.action.OPENED_MAP`);
    if ((await waitFor(s => s.nav > 0, 4000)).nav > 0) break;
  }
  await sleep(600);
  sh(`am startservice -n ${PKG}/.NavBarService -a io.github.k8home.action.EMU_SPLIT --es op open`);
  const before = await waitFor(s => s.rail && s.nav === 1826, 4500);
  shot(`${label}-1-split-open`);
  console.log(`  분할 열림: 공조바=${before.rail} 하단바=${before.nav}`);
  if (!before.rail || before.nav !== 1826) throw new Error(`${label}: 분할 열림인데 공조바/하단바 1826 아님`);

  sendCall(true);
  await sleep(1500);
  const during = await waitFor(s => expectRailInCall ? (s.rail && s.nav === 1826) : (!s.rail && s.nav === 1920), 3000);
  shot(`${label}-2-call`);
  const log = sh('logcat -d -s K8HomeNavBar:I');
  const started = /call started/.test(log);
  console.log(`  통화 중: 공조바=${during.rail} 하단바=${during.nav} (통화 감지=${started})`);
  if (!started) throw new Error(`${label}: 통화 시작을 앱이 감지하지 못함`);
  if (expectRailInCall && (!during.rail || during.nav !== 1826)) throw new Error(`${label}: 통화 중 공조바가 꺼짐`);
  if (!expectRailInCall && (during.rail || during.nav !== 1920)) throw new Error(`${label}: 우리 분할 칸 양보 때 공조바가 남음`);

  sendCall(false);
  // B(우리 분할 칸): 에뮬레이터 가짜 분할(emuSplitPinned)은 통화 양보 때 풀리고, 실차 복원은 순정 분할 상태(postCallResync)에 달려
  // 여기서 흉내 낼 수 없으므로 통화 뒤 복귀는 A 에서만 본다.
  const after = await waitFor(s => !expectRailInCall || (s.rail && s.nav === 1826), 4000);
  shot(`${label}-3-call-ended`);
  console.log(`  통화 끝: 공조바=${after.rail} 하단바=${after.nav}`);
  if (expectRailInCall && (!after.rail || after.nav !== 1826)) throw new Error(`${label}: 통화 끝난 뒤 공조바 복귀 실패`);

  sh(`am startservice -n ${PKG}/.NavBarService -a io.github.k8home.action.EMU_SPLIT --es op close`);
  await sleep(800);
  const crash = sh('logcat -d');
  if (/FATAL EXCEPTION|ANR in io\.github\.k8home/.test(crash)) throw new Error(`${label}: 크래시/ANR`);
  return { before, during, after };
}

(async () => {
  adb('root');
  await sleep(1000);
  if (apk) {
    adb('push', apk, '/data/local/tmp/k8home-test.apk');
    console.log('설치: ' + sh('pm install -r /data/local/tmp/k8home-test.apk; rm -f /data/local/tmp/k8home-test.apk').split('\n').pop());
  }
  const res = {};
  try {
    res.A_hmg = await scenario('A-hmg', true, true);
    res.B_own = await scenario('B-own', false, false);
    console.log('\nCALL_RAIL_OK');
  } finally {
    fakeHmg(false);
    sh(`am force-stop ${PKG}`);
    fs.writeFileSync(path.join(out, 'result.json'), JSON.stringify(res, null, 2));
    console.log('사진: ' + out);
  }
})().catch(e => { console.error('실패: ' + e.message); process.exit(1); });
