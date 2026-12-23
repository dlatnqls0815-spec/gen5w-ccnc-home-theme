// Phase 3: 실차 6대 핵심 시나리오 자동 반복 검수 통합 하네스 (에뮬레이터 전용).
//
// 검증 범위 (docs/architecture-audit-2026-12-19.md 5절):
//   1) 시동 온/오프 · 화면 슬립/복귀 반복 (BOOT_COMPLETED 서비스 기동 · SCREEN_OFF P1 안전 컷오프 ↔ SCREEN_ON 복구)
//   2) 내비 중 전화 수신 · 복합 경합 (내비+분할+공조시트+음성 → BT 통화 P2 양보 + 후방/카메라 P1 컷오프)
//   3) 분할 화면 연속 반복 토글 (EMU_SPLIT open/close N회 연속 · 잔류 창 0건 · Z-order 검증)
//   4) 주야간 전환 반복 (DAYNIGHT_CHANGED true/false N회 · 하단바+94px 공조바+분할 동시 전환 · 주/야 사진)
//   5) 공조 + 내비 동시 조작 (94px 공조바+하단바 1826+분할 546 공존 · 정상 DISPATCH · 시트 SSOT · MTC/옵션 가드 · 후방 컷오프)
//   6) 장시간 주행 통합 소크 (홈 2D 지도 GPS + 내비 + 분할 + 공조 + 통화 + 주야간 혼합 투입 · PID/PSS/Dalvik/스레드/FD/크래시 감시)
//
// 모든 주요 체크포인트에서 dumpsys window windows 를 저장하고 tools/k8_split/verify.py --zorder --env emulator 로
// 6단계 Z-order 우선순위와 94px 공조바 비겹침을 자동 판정한다.
//
// 사용:
//   node tools/emu_scenario_suite.cjs [--apk build/k8home-1.0.113.apk] [--only 1,2,3,4,5,6]
//     [--ign-cycles 3] [--call-cycles 3] [--split-cycles 15] [--daynight-cycles 10]
//     [--climate-cycles 3] [--soak-sec 60] [--out <폴더>]
'use strict';

const fs = require('fs');
const os = require('os');
const path = require('path');
const cp = require('child_process');

const ROOT = path.resolve(__dirname, '..');
function resolveSdk() {
  if (process.env.ANDROID_SDK_ROOT && fs.existsSync(process.env.ANDROID_SDK_ROOT)) return process.env.ANDROID_SDK_ROOT;
  if (process.env.ANDROID_HOME && fs.existsSync(process.env.ANDROID_HOME)) return process.env.ANDROID_HOME;
  const candidates = [
    path.join(process.env.USERPROFILE || '', '.local', 'share', 'android-sdk'),
    path.join(process.env.HOME || '', '.local', 'share', 'android-sdk'),
    path.join(os.homedir(), '.local', 'share', 'android-sdk'),
  ];
  for (const c of candidates) {
    if (c && fs.existsSync(path.join(c, 'platform-tools'))) return c;
  }
  return candidates[0];
}
const SDK = resolveSdk();
const ADB = path.join(SDK, 'platform-tools', process.platform === 'win32' ? 'adb.exe' : 'adb');
const EMU = path.join(SDK, 'emulator', process.platform === 'win32' ? 'emulator.exe' : 'emulator');
const VERIFY_PY = path.join(ROOT, 'tools', 'k8_split', 'verify.py');
const SERIAL = process.env.K8_EMU_SERIAL || 'emulator-5580';
const PKG = 'io.github.k8home';
const PREFS_XML = '/data/data/io.github.k8home/shared_prefs/theme.xml';
const GIS = 'com.hkmc.telematics.gis.extra.';

const args = process.argv.slice(2);
const opt = (name, def) => {
  const i = args.indexOf(name);
  return i >= 0 && i + 1 < args.length ? args[i + 1] : def;
};
const apk = opt('--apk', '');
const onlySet = new Set(
  String(opt('--only', '1,2,3,4,5,6')).split(',').map(s => Number(s.trim())).filter(n => n >= 1 && n <= 6)
);
const CFG = {
  ignCycles: Math.max(1, Number(opt('--ign-cycles', '3'))),
  callCycles: Math.max(1, Number(opt('--call-cycles', '3'))),
  splitCycles: Math.max(1, Number(opt('--split-cycles', '15'))),
  dayNightCycles: Math.max(1, Number(opt('--daynight-cycles', '10'))),
  climateCycles: Math.max(1, Number(opt('--climate-cycles', '3'))),
  soakSec: Math.max(15, Number(opt('--soak-sec', '60'))),
};

const stamp = new Date().toISOString().replace(/[-:]/g, '').replace('T', '-').slice(0, 15);
const out = opt('--out', path.join(ROOT, 'private', 'emu', 'scenario-' + stamp));
const dumpDir = path.join(out, 'dumps');
fs.mkdirSync(dumpDir, { recursive: true });

const sleep = ms => new Promise(ok => setTimeout(ok, ms));

function adb(...a) {
  const r = cp.spawnSync(ADB, ['-s', SERIAL, ...a], { encoding: 'utf8', timeout: 30000 });
  return ((r.stdout || '') + (r.stderr || '')).replace(/\r/g, '').trim();
}
const sh = cmd => adb('shell', cmd);

async function ensureEmulator() {
  const list = cp.spawnSync(ADB, ['devices'], { encoding: 'utf8' }).stdout || '';
  if (!new RegExp(SERIAL + '\\s+device').test(list)) {
    console.log('[에뮬레이터] 부팅 시작…');
    cp.spawn(EMU, ['-avd', 'k8-ccnc', '-no-window', '-no-audio', '-no-boot-anim', '-no-snapshot',
      '-writable-system', '-gpu', 'swiftshader_indirect', '-port', '5580'], { detached: true, stdio: 'ignore' }).unref();
  }
  const ready = () => sh('getprop sys.boot_completed') === '1' || /^package:/m.test(sh('pm path android'));
  for (let i = 0; i < 120 && !ready(); i++) await sleep(2000);
  if (!ready()) throw new Error('에뮬레이터 부팅 실패');
  adb('root');
  await sleep(1200);
}

function shot(name) {
  const remote = '/data/local/tmp/emu_suite.png';
  const local = path.join(out, name + '.png');
  sh('screencap -p ' + remote);
  adb('pull', remote, local);
  sh('rm -f ' + remote);
  return local;
}

function getWindowsRaw() {
  return sh('dumpsys window windows');
}

function windowVisible(raw, title) {
  const re = new RegExp('Window #\\d+\\s+Window\\{[^}]*\\s' + title.replace(/[.*+?^${}()|[\]\\]/g, '\\$&') + '\\}:[\\s\\S]*?(?=Window #\\d+\\s+Window\\{|$)');
  const m = re.exec(raw);
  if (!m) return false;
  const blk = m[0];
  if (!blk.includes('mHasSurface=true') || !blk.includes('isReadyForDisplay()=true')) return false;
  const vm = /mViewVisibility=0x([0-9a-fA-F]+)/.exec(blk);
  if (vm && parseInt(vm[1], 16) !== 0) return false;
  const am = /alpha=([0-9.]+)/.exec(blk);
  if (am && parseFloat(am[1]) <= 0.01) return false;
  return true;
}

function windowFrame(raw, title) {
  const re = new RegExp('Window #\\d+\\s+Window\\{[^}]*\\s' + title.replace(/[.*+?^${}()|[\]\\]/g, '\\$&') + '\\}:[\\s\\S]*?(?=Window #\\d+\\s+Window\\{|$)');
  const m = re.exec(raw);
  if (!m) return null;
  const fm = /mFrame=\[(\d+),(\d+)\]\[(\d+),(\d+)\]/.exec(m[0]);
  if (!fm) return null;
  return { l: Number(fm[1]), t: Number(fm[2]), r: Number(fm[3]), b: Number(fm[4]), w: Number(fm[3]) - Number(fm[1]) };
}

function checkZOrder(label) {
  const raw = getWindowsRaw();
  const dumpFile = path.join(dumpDir, label + '.txt');
  fs.writeFileSync(dumpFile, raw + '\n', 'utf8');
  const r = cp.spawnSync('python', [VERIFY_PY, '--zorder', dumpFile, '--env', 'emulator', '--json'], {
    encoding: 'utf8',
    env: Object.assign({}, process.env, { PYTHONUTF8: '1' }),
  });
  let parsed;
  try {
    parsed = JSON.parse((r.stdout || '').trim());
  } catch (e) {
    throw new Error(`verify.py --zorder 파싱 실패(${label}): stdout=${r.stdout} stderr=${r.stderr}`);
  }
  if (!parsed.ok) {
    throw new Error(`Z-order 검증 실패(${label}): ${parsed.violations.join('; ')}`);
  }
  return { raw, parsed };
}

function setSideClimateMode(mode) {
  let cur = sh(`su 0 cat ${PREFS_XML} 2>/dev/null || true`);
  let xml;
  if (!cur.includes('<map>')) {
    xml = [
      '<?xml version="1.0" encoding="utf-8" standalone="yes" ?>',
      '<map>',
      `    <string name="side-climate-bar">${mode}</string>`,
      '    <boolean name="stock-nav-bar-preview" value="true" />',
      '    <boolean name="nav-bar-always" value="true" />',
      '</map>',
    ].join('\n');
  } else {
    xml = cur;
    if (/name="side-climate-bar"/.test(xml)) {
      xml = xml.replace(/<string name="side-climate-bar">[^<]*<\/string>/, `<string name="side-climate-bar">${mode}</string>`);
    } else {
      xml = xml.replace('</map>', `    <string name="side-climate-bar">${mode}</string>\n</map>`);
    }
    if (!/name="stock-nav-bar-preview"/.test(xml)) {
      xml = xml.replace('</map>', '    <boolean name="stock-nav-bar-preview" value="true" />\n</map>');
    }
    if (!/name="nav-bar-always"/.test(xml)) {
      xml = xml.replace('</map>', '    <boolean name="nav-bar-always" value="true" />\n</map>');
    }
  }
  const tmpLocal = path.join(out, '_prefs_tmp.xml');
  fs.writeFileSync(tmpLocal, xml.trim() + '\n', 'utf8');
  adb('push', tmpLocal, '/data/local/tmp/_k8_prefs.xml');
  sh(`su 0 sh -c 'mkdir -p /data/data/${PKG}/shared_prefs; cp /data/local/tmp/_k8_prefs.xml ${PREFS_XML}; chmod 660 ${PREFS_XML}; rm -f /data/local/tmp/_k8_prefs.xml'`);
  // Android 4.4 toolbox 에는 stat 이 없다: 앱 폴더 소유 uid 를 ls -ln 으로 읽는다(못 고치면 root 소유라 앱이 설정을 못 읽고 기본값으로 돈다).
  const pkgLine = sh(`ls -ln /data/data`).split('\n').find(l => l.trim().endsWith(' ' + PKG)) || '';
  const uid = (pkgLine.trim().split(/\s+/)[1] || '').trim();
  if (/^\d+$/.test(uid)) sh(`su 0 chown ${uid}:${uid} ${PREFS_XML}`);
  else throw new Error('설정 파일 소유자(uid)를 알 수 없음: ' + pkgLine);
  try { fs.unlinkSync(tmpLocal); } catch (ignored) { }
}

async function waitUntil(pred, timeoutMs, stepMs) {
  const deadline = Date.now() + (timeoutMs || 3500);
  const step = stepMs || 250;
  while (Date.now() < deadline) {
    const val = pred();
    if (val) return val;
    await sleep(step);
  }
  return pred();
}

function getAppPid() {
  const ps = sh('ps');
  for (const line of ps.split('\n')) {
    const cols = line.trim().split(/\s+/);
    if (cols.length >= 9 && cols[cols.length - 1] === PKG) {
      return Number(cols[1]);
    }
  }
  return -1;
}

function sampleHealth() {
  const pid = getAppPid();
  if (pid <= 0) return { pid: -1, totalPssKb: -1, dalvikKb: -1, nativeKb: -1, threads: -1, fds: -1 };
  const mem = sh(`dumpsys meminfo ${PKG}`);
  const pssM = /TOTAL\s+(\d+)/.exec(mem);
  const dalvikM = /Dalvik Heap\s+\d+\s+\d+\s+\d+\s+\d+\s+\d+\s+(\d+)/.exec(mem)
    || /Dalvik Heap\s+(\d+)/.exec(mem);
  const nativeM = /Native Heap\s+\d+\s+\d+\s+\d+\s+\d+\s+\d+\s+(\d+)/.exec(mem)
    || /Native Heap\s+(\d+)/.exec(mem);
  const status = sh(`cat /proc/${pid}/status 2>/dev/null || true`);
  const thM = /Threads:\s+(\d+)/.exec(status);
  const fdOut = sh(`su 0 ls /proc/${pid}/fd 2>/dev/null || true`);
  const fdCount = fdOut ? fdOut.split(/\s+/).filter(s => /^\d+$/.test(s)).length : -1;
  return {
    pid,
    totalPssKb: pssM ? Number(pssM[1]) : -1,
    dalvikKb: dalvikM ? Number(dalvikM[1]) : -1,
    nativeKb: nativeM ? Number(nativeM[1]) : -1,
    threads: thM ? Number(thM[1]) : -1,
    fds: fdCount,
  };
}

function assertNoCrash(stage) {
  const log = sh('logcat -d');
  if (log.includes('FATAL EXCEPTION') || log.includes('ANR in ' + PKG)) {
    const snippet = log.split('\n').filter(l => /FATAL|AndroidRuntime|ANR in/.test(l)).slice(-20).join('\n');
    throw new Error(`[${stage}] 크래시/ANR 감지:\n${snippet}`);
  }
}

function sendBtCall(active, number) {
  if (active) {
    sh(`am broadcast -a com.broadcom.bt.hfdevice.profile.action.CALL_STATE_CHANGED --ei android.bluetooth.profile.extra.STATE 2 --es number ${number || '01012345678'}`);
    sh('am broadcast -a com.broadcom.bt.hfdevice.profile.action.MOBIS_BT_CALL_STATUS --ei STATUS 2');
  } else {
    sh('am broadcast -a com.broadcom.bt.hfdevice.profile.action.CALL_STATE_CHANGED --ei android.bluetooth.profile.extra.STATE 6');
    sh('am broadcast -a com.broadcom.bt.hfdevice.profile.action.MOBIS_BT_CALL_STATUS --ei STATUS 0');
  }
}

function sendDayNight(night) {
  sh(`am broadcast -a com.mnsoft.navi.action.DAYNIGHT_CHANGED --ez daynight_status ${night ? 'true' : 'false'}`);
}

function sendCameraVis(visible) {
  sh(`am broadcast -a dev.blackr.ccnc.shortcuts.CAMERA_VISIBILITY --ez visible ${visible ? 'true' : 'false'}`);
}

async function openNaviWithBar(waitMs) {
  sh(`am start -n ${PKG}/.EmuNaviActivity`);
  await sleep(800);
  sh(`am startservice -n ${PKG}/.NavBarService -a io.github.k8home.action.OPENED_MAP`);
  await sleep(waitMs || 2200);
}

const reportLines = [];
const results = {};
const shots = [];
function log(msg) {
  reportLines.push(msg);
  console.log(msg);
}

// ── Scenario 1: 시동 온/오프 · 화면 슬립/복귀 반복 ──
async function runScenario1() {
  log(`\n[S1] 시동 온/오프 · 화면 슬립/복귀 반복 (${CFG.ignCycles}회)`);
  sh(`am force-stop ${PKG}`);
  sh('logcat -c');
  await sleep(600);

  // Cold-start BOOT_COMPLETED -> PopupGuardService 기동 확인
  sh(`am broadcast -a android.intent.action.BOOT_COMPLETED -n ${PKG}/.BootReceiver`);
  await sleep(1800);
  const svc = sh(`dumpsys activity services ${PKG}`);
  if (!svc.includes('PopupGuardService')) {
    throw new Error('S1: BOOT_COMPLETED 후 PopupGuardService 미기동');
  }

  let cutoffsOk = 0;
  for (let i = 1; i <= CFG.ignCycles; i++) {
    // 홈 실행 + 공조 시트 열기
    sh(`am start -n ${PKG}/com.android.launcher3.view.Launcher`);
    await sleep(1800);
    sh(`am startservice -n ${PKG}/.ClimateSheetService -a io.github.k8home.action.OPEN_CLIMATE_SHEET`);
    await sleep(1800);
    const beforeRaw = getWindowsRaw();
    if (!windowVisible(beforeRaw, 'K8HomeClimateSheet')) {
      throw new Error(`S1(${i}): SCREEN_OFF 전 공조 시트 미표시`);
    }

    // 시동/화면 끔(SCREEN_OFF) -> P1 안전 컷오프 즉시 닫힘 검증
    sh('am broadcast -a android.intent.action.SCREEN_OFF');
    await waitUntil(() => !windowVisible(getWindowsRaw(), 'K8HomeClimateSheet'), 3500, 250);
    const afterOff = checkZOrder(`s1_cycle${i}_screen_off`);
    if (windowVisible(afterOff.raw, 'K8HomeClimateSheet')) {
      throw new Error(`S1(${i}): SCREEN_OFF 후 K8HomeClimateSheet 잔류`);
    }
    if (i === 1) shots.push(shot('s1-screen-off-cutoff'));
    cutoffsOk++;

    // 화면 켬(SCREEN_ON) -> 내비+하단바 정상 복귀 검증
    sh('am broadcast -a android.intent.action.SCREEN_ON');
    await sleep(600);
    await openNaviWithBar(1500);
    await waitUntil(() => windowVisible(getWindowsRaw(), 'K8HomeNavBar'), 4000, 300);
    const afterOn = checkZOrder(`s1_cycle${i}_screen_on`);
    if (!windowVisible(afterOn.raw, 'K8HomeNavBar')) {
      throw new Error(`S1(${i}): SCREEN_ON 후 K8HomeNavBar 복귀 실패`);
    }
    if (i === 1) shots.push(shot('s1-screen-on-recovered'));
  }
  assertNoCrash('S1');
  results.S1_ignition_sleep = { ok: true, cycles: CFG.ignCycles, cutoffsOk };
  log(`  -> S1 PASS (BOOT_COMPLETED 기동 + SCREEN_OFF 컷오프/복귀 ${cutoffsOk}/${CFG.ignCycles}회, Z-order OK)`);
}

// ── Scenario 2: 내비 중 전화 수신 + 복합 경합 + 후방 컷오프 ──
async function runScenario2() {
  log(`\n[S2] 내비 중 전화 수신 · 복합 경합 (${CFG.callCycles}회)`);
  sh('logcat -c');
  setSideClimateMode('off');
  sh(`am force-stop ${PKG}`);
  await sleep(600);
  sh(`am start -n ${PKG}/com.android.launcher3.view.Launcher`);
  await sleep(2200); // PopupGuardService 기동 대기

  let yieldedCount = 0;
  for (let i = 1; i <= CFG.callCycles; i++) {
    await openNaviWithBar(2000);
    sh(`am startservice -n ${PKG}/.NavBarService -a io.github.k8home.action.EMU_SPLIT --es op open`);
    await sleep(1200);
    sh(`am startservice -n ${PKG}/.ClimateSheetService -a io.github.k8home.action.OPEN_CLIMATE_SHEET`);
    await sleep(1600);
    sh(`am startservice -n ${PKG}/.NavBarService -a io.github.k8home.action.EMU_VOICE --es scene listening --es text test`);
    await sleep(600);

    // BT 통화 수신/발신 -> P2_CALL_CRITICAL: 모달·분할·음성 자동 양보 + 전화 배너 표시
    sendBtCall(true, '0105555000' + i);
    await waitUntil(() => {
      const r = getWindowsRaw();
      return windowVisible(r, 'K8HomeCallBanner') && !windowVisible(r, 'K8HomeClimateSheet') && !windowVisible(r, 'K8HomeSplitPanel');
    }, 4500, 300);
    const zCall = checkZOrder(`s2_cycle${i}_call_active`);
    if (!windowVisible(zCall.raw, 'K8HomeCallBanner')) {
      throw new Error(`S2(${i}): 통화 중 K8HomeCallBanner 미표시`);
    }
    if (windowVisible(zCall.raw, 'K8HomeClimateSheet') || windowVisible(zCall.raw, 'K8HomeSplitPanel')) {
      throw new Error(`S2(${i}): 통화 중 모달/분할 양보 실패`);
    }
    if (i === 1) shots.push(shot('s2-navi-call-yield'));
    yieldedCount++;

    // 후방/카메라(CAMERA_VISIBILITY) P1 컷오프
    sendCameraVis(true);
    await waitUntil(() => {
      const r = getWindowsRaw();
      return !windowVisible(r, 'K8HomeCallBanner') && !windowVisible(r, 'K8HomeNavBar');
    }, 4500, 250);
    const zRear = checkZOrder(`s2_cycle${i}_rearview`);
    if (windowVisible(zRear.raw, 'K8HomeCallBanner') || windowVisible(zRear.raw, 'K8HomeNavBar')) {
      throw new Error(`S2(${i}): CAMERA_VISIBILITY 후 오버레이 잔류`);
    }
    if (i === 1) shots.push(shot('s2-rearview-cutoff'));

    sendCameraVis(false);
    sendBtCall(false);
    await sleep(1400);
  }
  assertNoCrash('S2');
  results.S2_navi_call_contention = { ok: true, cycles: CFG.callCycles, yieldedCount };
  log(`  -> S2 PASS (내비+분할+공조+음성→통화 양보+후방 컷오프 ${yieldedCount}/${CFG.callCycles}회, Z-order OK)`);
}

// ── Scenario 3: 분할 화면 연속 반복 토글 ──
async function runScenario3() {
  log(`\n[S3] 분할 화면 연속 반복 토글 (${CFG.splitCycles}회)`);
  sh('logcat -c');
  await openNaviWithBar(2000);

  let openOk = 0, closeOk = 0;
  for (let i = 1; i <= CFG.splitCycles; i++) {
    sh(`am startservice -n ${PKG}/.NavBarService -a io.github.k8home.action.EMU_SPLIT --es op open`);
    await waitUntil(() => windowVisible(getWindowsRaw(), 'K8HomeSplitPanel'), i === 1 ? 5000 : 2500, 200);
    const rawOpen = getWindowsRaw();
    if (!windowVisible(rawOpen, 'K8HomeSplitPanel')) {
      throw new Error(`S3(${i}): EMU_SPLIT open 후 K8HomeSplitPanel 미표시`);
    }
    if (i === 1 || i === CFG.splitCycles) {
      checkZOrder(`s3_cycle${i}_open`);
      if (i === 1) shots.push(shot('s3-split-open'));
    }
    openOk++;

    // 중간에 날씨 방송 섞어 분할 위젯 갱신 부하 테스트
    if (i % 3 === 0) {
      const wtype = i % 3;
      sh(`am broadcast -a com.hkmc.intent.action.response_weather_to_navi --ez com.hkmc.extras.weather.navi_result true --ef com.hkmc.extras.weather.navi_temp 12.5 --ei com.hkmc.extras.weather.navi_weathertype ${wtype}`);
    }

    sh(`am startservice -n ${PKG}/.NavBarService -a io.github.k8home.action.EMU_SPLIT --es op close`);
    await waitUntil(() => !windowVisible(getWindowsRaw(), 'K8HomeSplitPanel'), 2500, 200);
    const rawClose = getWindowsRaw();
    if (windowVisible(rawClose, 'K8HomeSplitPanel')) {
      throw new Error(`S3(${i}): EMU_SPLIT close 후 K8HomeSplitPanel 잔류`);
    }
    if (i === CFG.splitCycles) {
      checkZOrder(`s3_cycle${i}_closed`);
      shots.push(shot('s3-split-closed'));
    }
    closeOk++;
  }
  assertNoCrash('S3');
  results.S3_split_repeat = { ok: true, cycles: CFG.splitCycles, openOk, closeOk };
  log(`  -> S3 PASS (분할 열기 ${openOk}회 · 닫기 ${closeOk}회 잔류 0건, Z-order OK)`);
}

// ── Scenario 4: 주야간 전환 반복 ──
async function runScenario4() {
  log(`\n[S4] 주야간 전환 반복 (${CFG.dayNightCycles}회 · 하단바+94px 공조바+분할)`);
  sh('logcat -c');
  setSideClimateMode('rail');
  sh(`am force-stop ${PKG}`);
  await sleep(600);
  await openNaviWithBar(2200);
  sh(`am startservice -n ${PKG}/.NavBarService -a io.github.k8home.action.EMU_CLIMATE_RAIL --es dr 22.0 --es ps 21.5 --es outside 15.0 --ei unit 0 --ei fan 3 --ei intake 2 --ei mode 2 --ei ac 1 --ei auto 1 --ei drv_opt 6 --ei ps_opt 6 --ei drv_seat 7 --ei ps_seat 4 --ei sw_opt 1 --ei wheel 1 --ei front_ctrl 1 --ei front_mtc 0 --es climate_mode front`);
  await sleep(900);
  sh(`am startservice -n ${PKG}/.NavBarService -a io.github.k8home.action.EMU_SPLIT --es op open`);
  await sleep(1400);

  let flips = 0;
  for (let i = 1; i <= CFG.dayNightCycles; i++) {
    const night = (i % 2 === 0);
    sendDayNight(night);
    await sleep(450);
    flips++;
    if (i === 1) {
      checkZOrder('s4_day');
      shots.push(shot('s4-day-mode'));
    } else if (i === 2) {
      checkZOrder('s4_night');
      shots.push(shot('s4-night-mode'));
    } else if (i === CFG.dayNightCycles) {
      checkZOrder('s4_final');
    }
  }
  sh(`am startservice -n ${PKG}/.NavBarService -a io.github.k8home.action.EMU_SPLIT --es op close`);
  await waitUntil(() => {
    const r = getWindowsRaw();
    const nb = windowFrame(r, 'K8HomeNavBar');
    return !windowVisible(r, 'K8HomeSplitPanel') && !windowVisible(r, 'K8HomeClimateRail') && nb && nb.w === 1920;
  }, 3500, 200);
  const s4Closed = checkZOrder('s4_closed_fullbar');
  const s4Nav = windowFrame(s4Closed.raw, 'K8HomeNavBar');
  if (windowVisible(s4Closed.raw, 'K8HomeClimateRail') || !s4Nav || s4Nav.w !== 1920) {
    throw new Error(`S4: 분할 닫힘 후 공조바 숨김/전체 하단바(1920px) 복귀 실패 (navW=${s4Nav ? s4Nav.w : -1})`);
  }
  assertNoCrash('S4');
  results.S4_daynight_repeat = { ok: true, cycles: CFG.dayNightCycles, flips };
  log(`  -> S4 PASS (DAYNIGHT_CHANGED ${flips}회 전환 완료, 분할 닫힘 시 공조바 숨김·하단바 1920px 복귀, Z-order OK)`);
}

// ── Scenario 5: 공조 + 내비 동시 조작 (분할 전용 94px 공조바 + 하단바 비율 전환 + 시트 + MTC 가드 + 후방 컷오프) ──
async function runScenario5() {
  log(`\n[S5] 공조 + 내비 동시 조작 (${CFG.climateCycles}회 · 분할 전용 94px 공조바+하단바 비율 전환+시트+MTC 가드)`);
  sh('logcat -c');
  setSideClimateMode('rail');

  let dispatchVerified = 0, mtcBlockedVerified = 0, railToggleVerified = 0;
  for (let i = 1; i <= CFG.climateCycles; i++) {
    await openNaviWithBar(2000);

    // 1.0.117: 분할화면 닫힘 상태에서는 우측 공조바가 표시되지 않고, 하단바는 전체 폭(1920px 예전 비율)이어야 한다.
    const zNoSplit = checkZOrder(`s5_cycle${i}_nosplit_fullbar`);
    const navFull = windowFrame(zNoSplit.raw, 'K8HomeNavBar');
    if (windowVisible(zNoSplit.raw, 'K8HomeClimateRail')) {
      throw new Error(`S5(${i}): 분할화면 닫힘 상태에서 K8HomeClimateRail 이 표시됨`);
    }
    if (!navFull || navFull.w !== 1920) {
      throw new Error(`S5(${i}): 분할화면 닫힘 상태에서 K8HomeNavBar 폭이 1920px 가 아님 (got ${navFull ? navFull.w : -1})`);
    }
    if (i === 1) shots.push(shot('s5-navi-nosplit-fullbar'));

    // 분할화면 열기 -> 94px 공조바 슬라이드인 + 하단바 1826px 비율 전환 완료 대기
    sh(`am startservice -n ${PKG}/.NavBarService -a io.github.k8home.action.EMU_SPLIT --es op open`);
    await waitUntil(() => {
      const r = getWindowsRaw();
      const nb = windowFrame(r, 'K8HomeNavBar');
      return windowVisible(r, 'K8HomeSplitPanel') && windowVisible(r, 'K8HomeClimateRail') && nb && nb.w === 1826;
    }, 4500, 200);
    sh(`am startservice -n ${PKG}/.NavBarService -a io.github.k8home.action.EMU_CLIMATE_RAIL --es dr 22.5 --es ps 21.0 --es outside 14.0 --ei unit 0 --ei fan 4 --ei intake 2 --ei mode 2 --ei ac 1 --ei auto 1 --ei drv_opt 6 --ei ps_opt 6 --ei drv_seat 7 --ei ps_seat 4 --ei sw_opt 1 --ei wheel 1 --ei front_ctrl 1 --ei front_mtc 0 --es climate_mode front`);
    await sleep(900);

    // 94px 공조바 + 하단바(0..1826) + 분할(1280..1826) 공존 및 비겹침 검증
    const zCoexist = checkZOrder(`s5_cycle${i}_coexist`);
    const navShrunk = windowFrame(zCoexist.raw, 'K8HomeNavBar');
    if (!windowVisible(zCoexist.raw, 'K8HomeClimateRail') || !windowVisible(zCoexist.raw, 'K8HomeNavBar') || !windowVisible(zCoexist.raw, 'K8HomeSplitPanel')) {
      throw new Error(`S5(${i}): 공조바+하단바+분할 동시 표시 누락`);
    }
    if (!navShrunk || navShrunk.w !== 1826) {
      throw new Error(`S5(${i}): 분할화면 열림 상태에서 K8HomeNavBar 폭이 1826px 가 아님 (got ${navShrunk ? navShrunk.w : -1})`);
    }
    if (i === 1) shots.push(shot('s5-navi-rail-split-coexist'));

    // 분할 닫기 -> 공조바 슬라이드아웃 제거 + 하단바 1920px 복귀 검증 후 다시 열기
    if (i === 1) {
      sh(`am startservice -n ${PKG}/.NavBarService -a io.github.k8home.action.EMU_SPLIT --es op close`);
      await waitUntil(() => {
        const r = getWindowsRaw();
        const nb = windowFrame(r, 'K8HomeNavBar');
        return !windowVisible(r, 'K8HomeSplitPanel') && !windowVisible(r, 'K8HomeClimateRail') && nb && nb.w === 1920;
      }, 3500, 200);
      const zRestored = checkZOrder(`s5_cycle${i}_split_closed_restored`);
      const navBack = windowFrame(zRestored.raw, 'K8HomeNavBar');
      if (windowVisible(zRestored.raw, 'K8HomeClimateRail') || !navBack || navBack.w !== 1920) {
        throw new Error(`S5(${i}): 분할 닫기 후 공조바 숨김/하단바 1920px 복귀 실패`);
      }
      shots.push(shot('s5-navi-split-closed-restored'));
      sh(`am startservice -n ${PKG}/.NavBarService -a io.github.k8home.action.EMU_SPLIT --es op open`);
      await waitUntil(() => {
        const r = getWindowsRaw();
        const nb = windowFrame(r, 'K8HomeNavBar');
        return windowVisible(r, 'K8HomeSplitPanel') && windowVisible(r, 'K8HomeClimateRail') && nb && nb.w === 1826;
      }, 4000, 200);
      await sleep(500);
    }
    railToggleVerified++;

    // 정상 K8 모드 탭 -> DISPATCH 확인
    sh('logcat -c');
    sh('input tap 1873 314'); // mode zone on 94px rail
    await sleep(700);
    const modeLog = sh('logcat -d');
    if (!modeLog.includes('DISPATCH action=mode')) {
      throw new Error(`S5(${i}): 정상 K8 공조바 탭 시 DISPATCH 미발생`);
    }
    dispatchVerified++;

    // 공조 시트를 내비+공조바+분할 위에 동시에 열어 P3 > P4/P5 > P6 우선순위 확인
    sh(`am startservice -n ${PKG}/.ClimateSheetService -a io.github.k8home.action.OPEN_CLIMATE_SHEET`);
    await sleep(2000);
    const zSheet = checkZOrder(`s5_cycle${i}_sheet_top`);
    if (!windowVisible(zSheet.raw, 'K8HomeClimateSheet')) {
      throw new Error(`S5(${i}): 공조 시트 미표시`);
    }
    if (i === 1) shots.push(shot('s5-navi-rail-sheet-top'));

    // 시트 닫기 후 MTC + 미장착 시트 가드 검증
    sh('input tap 960 50');
    await sleep(700);
    sh('logcat -c');
    sh(`am startservice -n ${PKG}/.NavBarService -a io.github.k8home.action.EMU_CLIMATE_RAIL --es dr 22.5 --es ps 21.0 --ei unit 0 --ei fan 2 --ei intake 0 --ei mode 1 --ei ac 0 --ei auto 0 --ei drv_opt 0 --ei ps_opt 0 --ei sw_opt 0 --ei front_ctrl 0 --ei front_mtc 1 --es climate_mode none`);
    await sleep(900);
    if (i === 1) shots.push(shot('s5-mtc-guard'));
    sh('input tap 1873 50');  // drv temp up
    await sleep(250);
    sh('input tap 1873 150'); // drv seat
    await sleep(250);
    sh('input tap 1873 314'); // mode
    await sleep(600);
    const mtcLog = sh('logcat -d');
    if (mtcLog.includes('K8ClimateCtrl') && mtcLog.includes('DISPATCH')) {
      throw new Error(`S5(${i}): MTC/미장착 가드 실패 (DISPATCH 발생)`);
    }
    mtcBlockedVerified++;

    // 후방/카메라 P1 컷오프 검증
    sendCameraVis(true);
    await waitUntil(() => {
      const r = getWindowsRaw();
      return !windowVisible(r, 'K8HomeClimateRail') && !windowVisible(r, 'K8HomeSplitPanel') && !windowVisible(r, 'K8HomeNavBar');
    }, 4500, 250);
    const zCut = checkZOrder(`s5_cycle${i}_cam_cut`);
    if (windowVisible(zCut.raw, 'K8HomeClimateRail') || windowVisible(zCut.raw, 'K8HomeSplitPanel') || windowVisible(zCut.raw, 'K8HomeNavBar')) {
      throw new Error(`S5(${i}): 후방 컷오프 후 공조바/분할/하단바 잔류`);
    }
    sendCameraVis(false);
    await sleep(600);
  }
  assertNoCrash('S5');
  results.S5_climate_navi_coexist = { ok: true, cycles: CFG.climateCycles, railToggleVerified, dispatchVerified, mtcBlockedVerified };
  log(`  -> S5 PASS (분할 전용 94px 공조바·하단바 1920↔1826px 전환 ${railToggleVerified}회 · 정상 DISPATCH ${dispatchVerified}회 · MTC 가드 ${mtcBlockedVerified}회 · 후방 컷오프, Z-order OK)`);
}

// ── Scenario 6: 장시간 주행 메모리 · 스레드 · FD · 렌더 통합 소크 ──
async function runScenario6() {
  log(`\n[S6] 장시간 주행 통합 소크 (${CFG.soakSec}초 · 2D 지도 GPS + 내비 + 분할 + 공조 + 주야간 + 통화)`);
  sh('logcat -c');
  setSideClimateMode('rail');
  sh(`am force-stop ${PKG}`);
  await sleep(600);

  // 홈 2D 지도 시작 (워밍업 후 기준선 측정)
  sh(`am start -n ${PKG}/com.android.launcher3.view.Launcher --ez emu_stats true`);
  await sleep(3000);
  // 1차 워밍업 사이클: 내비/분할/공조바 1회 경유해 정상 상주 힙/스레드 워밍업
  await openNaviWithBar(1800);
  sh(`am startservice -n ${PKG}/.NavBarService -a io.github.k8home.action.EMU_SPLIT --es op open`);
  await sleep(900);
  sh(`am startservice -n ${PKG}/.NavBarService -a io.github.k8home.action.EMU_SPLIT --es op close`);
  await sleep(600);
  sh(`am start -n ${PKG}/com.android.launcher3.view.Launcher`);
  await sleep(1500);

  const startHealth = sampleHealth();
  if (startHealth.pid <= 0) throw new Error('S6: 앱 PID 미발견');
  log(`  시작 기준: pid=${startHealth.pid} PSS=${(startHealth.totalPssKb / 1024).toFixed(1)}MB Dalvik=${(startHealth.dalvikKb / 1024).toFixed(1)}MB Native=${(startHealth.nativeKb / 1024).toFixed(1)}MB threads=${startHealth.threads} fds=${startHealth.fds}`);

  const spots = [
    [37.56104, 126.97588, 12],
    [37.56493, 126.97721, 5],
    [37.57014, 126.97721, 90],
    [37.57013, 126.98121, 90],
    [37.49790, 127.02760, 0],
    [35.15770, 129.05960, 30],
  ];

  const t0 = Date.now();
  const samples = [Object.assign({ elapsedSec: 0 }, startHealth)];
  let tick = 0;
  while ((Date.now() - t0) < CFG.soakSec * 1000) {
    tick++;
    const sp = spots[tick % spots.length];
    // GPS 갱신 (홈 2D 지도 렌더 + 경로 매칭)
    sh(`am broadcast -a com.hkmc.telematics.gis.action.NAVI_GPS_CHANGED --es ${GIS}LAT ${sp[0].toFixed(6)} --es ${GIS}LON ${sp[1].toFixed(6)} --ei ${GIS}HEADING ${sp[2]}`);
    // 미디어 1Hz 유사 갱신
    sh(`am broadcast -a com.hkmc.dipoaudio.widgetupdate --es title "SoakTrack_${tick}" --es artist "K8Test" --ei play_state 1 --ei duration 240000 --ei position ${(tick * 3000) % 240000}`);

    if (tick % 4 === 1) {
      await openNaviWithBar(1200);
      sh(`am startservice -n ${PKG}/.NavBarService -a io.github.k8home.action.EMU_CLIMATE_RAIL --es dr ${(20 + (tick % 6) * 0.5).toFixed(1)} --es ps 21.0 --ei unit 0 --ei fan ${1 + (tick % 7)} --ei intake ${tick % 2} --ei mode ${1 + (tick % 4)} --ei ac 1 --ei auto 1 --ei drv_opt 6 --ei ps_opt 6 --ei drv_seat 6 --ei ps_seat 3 --ei sw_opt 1 --ei front_ctrl 1 --ei front_mtc 0 --es climate_mode front`);
      sh(`am startservice -n ${PKG}/.NavBarService -a io.github.k8home.action.EMU_SPLIT --es op open`);
      await sleep(900);
      sendDayNight(tick % 2 === 0);
      await sleep(500);
      if (tick === 1 || tick % 8 === 1) checkZOrder(`s6_tick${tick}_navi`);
      sh(`am startservice -n ${PKG}/.NavBarService -a io.github.k8home.action.EMU_SPLIT --es op close`);
      await sleep(500);
    } else if (tick % 4 === 3) {
      // 짧은 통화 + 종료
      sendBtCall(true, '01077771234');
      await sleep(800);
      sendBtCall(false);
      await sleep(500);
      // 홈 복귀 (2D 지도 렌더 지속)
      sh(`am start -n ${PKG}/com.android.launcher3.view.Launcher`);
      await sleep(1000);
    } else {
      await sleep(1000);
    }

    const elapsedSec = Math.round((Date.now() - t0) / 1000);
    if (tick % 4 === 0) {
      const h = sampleHealth();
      samples.push(Object.assign({ elapsedSec }, h));
      if (h.pid !== startHealth.pid) {
        throw new Error(`S6: 소크 중 프로세스 재시작 감지 (${startHealth.pid} -> ${h.pid})`);
      }
    }
  }

  // 종료 전 홈 복귀 및 최종 측정
  sh(`am start -n ${PKG}/com.android.launcher3.view.Launcher`);
  await sleep(1500);
  shots.push(shot('s6-soak-final'));
  const endHealth = sampleHealth();
  samples.push(Object.assign({ elapsedSec: Math.round((Date.now() - t0) / 1000) }, endHealth));
  assertNoCrash('S6');

  if (endHealth.pid !== startHealth.pid) {
    throw new Error(`S6: 종료 시 PID 변경됨 (${startHealth.pid} -> ${endHealth.pid})`);
  }
  const dalvikDeltaMb = (endHealth.dalvikKb - startHealth.dalvikKb) / 1024;
  const pssDeltaMb = (endHealth.totalPssKb - startHealth.totalPssKb) / 1024;
  const threadDelta = endHealth.threads - startHealth.threads;
  const fdDelta = endHealth.fds - startHealth.fds;

  log(`  종료 측정: pid=${endHealth.pid} (동일) PSS=${(endHealth.totalPssKb / 1024).toFixed(1)}MB(${pssDeltaMb >= 0 ? '+' : ''}${pssDeltaMb.toFixed(1)}) Dalvik=${(endHealth.dalvikKb / 1024).toFixed(1)}MB(${dalvikDeltaMb >= 0 ? '+' : ''}${dalvikDeltaMb.toFixed(1)}) threads=${endHealth.threads}(${threadDelta >= 0 ? '+' : ''}${threadDelta}) fds=${endHealth.fds}(${fdDelta >= 0 ? '+' : ''}${fdDelta})`);

  // 2D 지도 렌더 통계 추출(있으면 기록)
  const mapLog = sh('logcat -d').split('\n').filter(l => /K8Map2d/.test(l) && /stats|draw/.test(l)).slice(-4);
  if (mapLog.length) log('  2D 지도 로그: ' + mapLog.join(' | '));

  if (dalvikDeltaMb > 12.0) throw new Error(`S6: Dalvik 힙 과다 증가 (+${dalvikDeltaMb.toFixed(1)}MB > 12MB)`);
  if (threadDelta > 10) throw new Error(`S6: 스레드 누수 의심 (+${threadDelta} > 10)`);
  if (fdDelta > 30) throw new Error(`S6: FD 누수 의심 (+${fdDelta} > 30)`);

  results.S6_integrated_soak = {
    ok: true,
    durationSec: Math.round((Date.now() - t0) / 1000),
    ticks: tick,
    start: startHealth,
    end: endHealth,
    deltas: {
      pssMb: Number(pssDeltaMb.toFixed(2)),
      dalvikMb: Number(dalvikDeltaMb.toFixed(2)),
      threads: threadDelta,
      fds: fdDelta,
    },
    samples,
  };
  log('  -> S6 PASS (동일 PID · 크래시/ANR 0건 · 메모리/스레드/FD 기준 이내)');
}

async function cleanup() {
  try {
    sendCameraVis(false);
    sendBtCall(false);
    sh(`am startservice -n ${PKG}/.NavBarService -a io.github.k8home.action.EMU_CLIMATE_RAIL --ez clear true`);
    sh(`am startservice -n ${PKG}/.NavBarService -a io.github.k8home.action.EMU_SPLIT --es op close`);
    setSideClimateMode('off');
    sh(`am force-stop ${PKG}`);
  } catch (ignored) { }
}

(async () => {
  await ensureEmulator();
  if (apk) {
    adb('push', apk, '/data/local/tmp/k8home-suite.apk');
    const inst = sh('pm install -r /data/local/tmp/k8home-suite.apk');
    if (!inst.includes('Success')) throw new Error('APK 설치 실패: ' + inst);
    sh('rm -f /data/local/tmp/k8home-suite.apk');
  }
  const ver = (/versionName=(\S+)/.exec(sh(`dumpsys package ${PKG}`)) || [, '?'])[1];
  log('=== K8 ccNC 홈 테마 · 6대 시나리오 자동 반복 검수 [에뮬레이터(EMULATOR)] ===');
  log(`버전: ${ver} | 출력: ${out} | 설정: ${JSON.stringify(CFG)}`);

  try {
    if (onlySet.has(1)) await runScenario1();
    if (onlySet.has(2)) await runScenario2();
    if (onlySet.has(3)) await runScenario3();
    if (onlySet.has(4)) await runScenario4();
    if (onlySet.has(5)) await runScenario5();
    if (onlySet.has(6)) await runScenario6();
  } finally {
    await cleanup();
  }

  const summary = {
    ok: true,
    app_version: ver,
    evidence_env: 'emulator',
    evidence_label: '에뮬레이터(EMULATOR)',
    config: CFG,
    results,
    screenshots: shots,
    real_car_unconfirmed: [
      'OEM WindowManager 물리 층(2035 후방카메라 / 2037 음량 / 2045 순정 분할 / 2046 OSD·알림·음성) 실차 겹침',
      'K8 실차 DATC/BCM/VR/USM 바인더 연결·재연결 및 MTC/옵션별 실차 동작',
      'NEMESIS init·HMG Zygote 주입·ACC 전원 슬립/웨이크업 경합',
      '실차 OEM BluetoothHfDevice HFP · CarPlay/AA 실물 프로젝션',
    ],
  };
  fs.writeFileSync(path.join(out, 'summary.json'), JSON.stringify(summary, null, 2), 'utf8');
  fs.writeFileSync(path.join(out, '00-report.txt'), reportLines.join('\n') + '\n', 'utf8');
  log('\nSCENARIO_SUITE_OK (에뮬레이터 전체 통과 · 실차 항목은 별도 미확인 명시)');
  log('결과 폴더: ' + out);
})().catch(async e => {
  console.error('SCENARIO_SUITE_FAIL:', String(e && e.stack || e));
  await cleanup();
  process.exitCode = 1;
});
