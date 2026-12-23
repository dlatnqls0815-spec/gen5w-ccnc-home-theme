// 1.0.142 분할·하단바·공조바 통합 전환 + 음성명령 + 앨범 표지 통합 관리 에뮬레이터 시나리오(차에서는 쓰지 않음).
//
//   node tools/emu_unify_142.cjs --apk <새 APK> [--old-apk <비교용 이전 APK>] [--serial emulator-5590]
//        [--fake-hmg <가짜 분할 모듈 폴더>] [--fake-voice <가짜 순정 음성 앱 APK>] [--out <폴더>] [--only s1,s2,...] [--skip-idle]
//
//  S1 분할 열림 신호 중복(리스너·관찰자·폴링 흉내 3번 + 우리 손잡이): 전환 시작·창 폭 맞춤이 한 번씩인지, 끝 모양(분할·공조바·하단바 1826)
//  S2 음성명령(HMG 분할 모듈 흉내): 듣는 동안 하단바·공조바 유지 → 순정 결과 화면 신호 → 숨김(세션 유지) → 끝 → 복원 시간  [이전 APK 와 비교]
//  S3 음성 중 순정 분할 "꺼짐" 신호(HMG 가 VR 신호를 순정에 넘긴 뒤): 공조바·하단바 폭 유지, 끝나면 그대로
//  S4 60초 넘게 안 연 분할 칸: 미리 붙여 첫 그리기 뒤 함께 표시(준비 시간)
//  S5 앨범 표지: ③ 제목보다 표지 먼저 ④ 제목·가수 따로 + 앱 다시 시작(디스크 복원) ⑤ 내비에서 받은 표지를 홈이 바로 씀
// 가짜 음성 앱(com.mobis.voicehandler, 코드 없음)·가짜 분할 모듈은 끝나면 지운다.
'use strict';
const fs = require('fs');
const path = require('path');
const cp = require('child_process');

const ROOT = path.resolve(__dirname, '..');
const SDK = process.env.ANDROID_SDK_ROOT || path.join(process.env.USERPROFILE || process.env.HOME, '.local', 'share', 'android-sdk');
const ADB = path.join(SDK, 'platform-tools', process.platform === 'win32' ? 'adb.exe' : 'adb');
const args = process.argv.slice(2);
const opt = (n, d) => { const i = args.indexOf(n); return i >= 0 ? args[i + 1] : d; };
const has = n => args.indexOf(n) >= 0;
const SERIAL = opt('--serial', 'emulator-5590');
const PKG = 'io.github.k8home';
const PREFS_XML = `/data/data/${PKG}/shared_prefs/theme.xml`;
const apk = opt('--apk', '');
const oldApk = opt('--old-apk', '');
const fakeDir = opt('--fake-hmg', path.join(ROOT, 'private', 'emu', 'hmgfake'));
const fakeVoice = opt('--fake-voice', path.join(ROOT, 'private', 'emu', 'fakevoice', 'fakevoice.apk'));
const only = (opt('--only', '') || '').split(',').filter(Boolean);
const want = s => !only.length || only.includes(s);
const stamp = new Date().toISOString().replace(/[-:]/g, '').replace('T', '-').slice(0, 15);
const out = opt('--out', path.join(ROOT, 'private', 'emu', 'unify142-' + stamp));
fs.mkdirSync(out, { recursive: true });
const report = [];
const log = s => { console.log(s); report.push(s); };

const sleep = ms => new Promise(ok => setTimeout(ok, ms));
function adb(...a) {
  const r = cp.spawnSync(ADB, ['-s', SERIAL, ...a], { encoding: 'utf8', timeout: 90000, env: Object.assign({}, process.env, { MSYS_NO_PATHCONV: '1' }) });
  return ((r.stdout || '') + (r.stderr || '')).replace(/\r/g, '').trim();
}
const sh = c => adb('shell', c);
const svc = (action, extra = '') => sh(`am startservice -n ${PKG}/.NavBarService -a ${action} ${extra}`);
const bcast = (action, extra = '') => sh(`am broadcast -a ${action} ${extra}`);

function block(raw, title) {
  const re = new RegExp('Window #\\d+\\s+Window\\{[^}]*\\s' + title + '\\}:[\\s\\S]*?(?=Window #\\d+\\s+Window\\{|$)');
  const m = re.exec(raw);
  return m ? m[0] : null;
}
function win(raw, title) {
  const b = block(raw, title);
  if (!b) return { exists: false, visible: false, width: -1, alpha: -1 };
  const am = /alpha=([0-9.]+)/.exec(b);
  const alpha = am ? parseFloat(am[1]) : 1;
  const f = /mFrame=\[(\d+),(\d+)\]\[(\d+),(\d+)\]/.exec(b);
  const surface = b.includes('mHasSurface=true') && b.includes('isReadyForDisplay()=true');
  return { exists: true, visible: surface && alpha > 0.01, width: f ? Number(f[3]) - Number(f[1]) : -1, alpha };
}
function state() {
  const r = sh('dumpsys window windows');
  const nav = win(r, 'K8HomeNavBar'), rail = win(r, 'K8HomeClimateRail'), split = win(r, 'K8HomeSplitPanel');
  const focus = (/mCurrentFocus=Window\{[^ ]+ [^ ]+ ([^}]+)\}/.exec(sh('dumpsys window | grep mCurrentFocus')) || [])[1] || '';
  return { nav, rail, split, focus };
}
const fmt = s => `하단바 ${s.nav.exists ? (s.nav.visible ? 'O' : '숨김') : '없음'}(${s.nav.width}) · 공조바 ${s.rail.exists ? (s.rail.visible ? 'O' : '숨김') : '없음'} · 분할칸 ${s.split.exists ? (s.split.visible ? 'O' : '숨김') : '없음'}`;
async function waitFor(pred, ms) {
  const t0 = Date.now();
  let s = state();
  while (!pred(s) && Date.now() - t0 < ms) { await sleep(120); s = state(); }
  s.ms = Date.now() - t0;
  s.ok = pred(s);
  return s;
}
function shot(name) {
  sh('screencap -p /data/local/tmp/k8u.png');
  adb('pull', '/data/local/tmp/k8u.png', path.join(out, name + '.png'));
  sh('rm -f /data/local/tmp/k8u.png');
}
function logs(tags = 'K8HomeNavBar:I K8HomeCover:I K8Home:I K8Media:I') { return sh(`logcat -v threadtime -d -s ${tags}`); }
function ms(line) { const m = /\d\d-\d\d (\d\d):(\d\d):(\d\d)\.(\d\d\d)/.exec(line); return m ? ((+m[1] * 60 + +m[2]) * 60 + +m[3]) * 1000 + +m[4] : 0; }

function setPrefs() {
  const cur = sh(`cat ${PREFS_XML} 2>/dev/null`);
  let xml = cur.includes('<map>') ? cur : '<?xml version="1.0" encoding="utf-8" standalone="yes" ?>\n<map>\n</map>';
  const put = (re, line) => { xml = re.test(xml) ? xml.replace(re, line) : xml.replace('</map>', '    ' + line + '\n</map>'); };
  put(/<string name="side-climate-bar">[^<]*<\/string>/, '<string name="side-climate-bar">rail</string>');
  put(/<boolean name="stock-nav-bar-preview"[^>]*\/>/, '<boolean name="stock-nav-bar-preview" value="true" />');
  put(/<boolean name="nav-bar-always"[^>]*\/>/, '<boolean name="nav-bar-always" value="true" />');
  const tmp = path.join(out, '_prefs.xml');
  fs.writeFileSync(tmp, xml.trim() + '\n', 'utf8');
  adb('push', tmp, '/data/local/tmp/_k8_prefs.xml');
  const m = /u0_a(\d+)/.exec(sh(`ls -ld /data/data/${PKG}`));
  const uid = m ? String(10000 + Number(m[1])) : '';
  sh(`sh -c 'mkdir -p /data/data/${PKG}/shared_prefs; cp /data/local/tmp/_k8_prefs.xml ${PREFS_XML}; chmod 660 ${PREFS_XML};${uid ? ` chown ${uid}:${uid} ${PREFS_XML};` : ''} rm -f /data/local/tmp/_k8_prefs.xml'`);
  fs.unlinkSync(tmp);
}
// 1.0.151: on === 'nohooks' = 모듈은 켜져 있지만 HMG-API 훅이 안 도는 차(에뮬레이터는 원래 훅이 없다)
function fakeHmg(on) {
  if (on) {
    adb('push', path.join(fakeDir, 'fake.apk'), '/data/local/tmp/k8fake.apk');
    const r = sh('pm install -r /data/local/tmp/k8fake.apk; rm -f /data/local/tmp/k8fake.apk');
    if (!/Success/.test(r)) throw new Error('가짜 분할 모듈 설치 실패: ' + r.split('\n').pop());
    sh('mkdir -p /data/hmgapi/public /data/hmgapi/mods/custom-split-main');
    const st = JSON.parse(fs.readFileSync(path.join(fakeDir, 'state.json'), 'utf8'));
    st.emu_hooks = on !== 'nohooks';
    const stFile = path.join(out, '_state.json');
    fs.writeFileSync(stFile, JSON.stringify(st));
    adb('push', stFile, '/data/hmgapi/public/state.json');
    fs.unlinkSync(stFile);
    adb('push', path.join(fakeDir, 'mod.json'), '/data/hmgapi/mods/custom-split-main/mod.json');
    sh('chmod 755 /data/hmgapi /data/hmgapi/public /data/hmgapi/mods /data/hmgapi/mods/custom-split-main');
    sh('chmod 644 /data/hmgapi/public/state.json /data/hmgapi/mods/custom-split-main/mod.json');
  } else {
    sh('pm uninstall kr.blackr.customsplit');
    sh('rm -rf /data/hmgapi');
  }
}
function install(file) {
  adb('push', file, '/data/local/tmp/k8home-test.apk');
  const r = sh('pm install -r -d /data/local/tmp/k8home-test.apk; rm -f /data/local/tmp/k8home-test.apk').split('\n').pop();
  if (!/Success/.test(r)) throw new Error('설치 실패: ' + r);
  return r;
}
async function startMap(hmg) {
  sh(`am force-stop ${PKG}`);
  fakeHmg(hmg);
  setPrefs();
  sh(`am force-stop ${PKG}`);
  sh('logcat -c');
  await sleep(400);
  sh(`am broadcast -a android.intent.action.BOOT_COMPLETED -n ${PKG}/.BootReceiver`);
  await sleep(1500);
  sh(`am start -n ${PKG}/.HomeActivity`);
  await sleep(2500);
  for (let t = 0; t < 3; t++) {
    sh(`am start -n ${PKG}/.EmuNaviActivity`);
    await sleep(900);
    svc('io.github.k8home.action.OPENED_MAP');
    if ((await waitFor(s => s.nav.visible, 4000)).nav.visible) break;
  }
  await sleep(700);
}
const voiceStart = () => { bcast('com.mobis.intent.action.VR_START'); sh('am start -n com.mobis.voicehandler/android.app.Activity'); };
const voiceStock = () => bcast('kr.blackr.split.action.VOICE_STOCK_SCENE');
const voiceEnd = () => { bcast('com.mobis.intent.action.VR_FINISH'); sh(`am start -n ${PKG}/.EmuNaviActivity`); };

// ── S1 ──
async function s1(hmg, title) {
  log('\n## ' + (title || 'S1 분할 열림 신호 중복(우리 칸, HMG 없음)'));
  await startMap(hmg || false);
  const rounds = [];
  for (let i = 0; i < 3; i++) {
    sh('logcat -c');
    svc('io.github.k8home.action.EMU_SPLIT', '--es op user');
    svc('io.github.k8home.action.EMU_SPLIT', '--es op stock --ez on true --ei repeat 3 --ei gap 15');
    const open = await waitFor(s => s.split.visible && s.rail.visible && s.nav.width === 1826, 4000);
    await sleep(500);
    const L = logs().split('\n');
    const starts = L.filter(l => /chrome transition: rail in/.test(l));
    const settles = L.filter(l => /chrome settle/.test(l));
    const dt = starts.length && settles.length ? ms(settles[0]) - ms(starts[0]) : -1;
    if (i === 0) shot('s1-open');
    sh('logcat -c');
    svc('io.github.k8home.action.EMU_SPLIT', '--es op user');
    svc('io.github.k8home.action.EMU_SPLIT', '--es op stock --ez on false --ei repeat 3 --ei gap 15');
    const closed = await waitFor(s => !s.split.visible && !s.rail.exists && s.nav.width === 1920, 4000);
    await sleep(400);
    const C = logs().split('\n');
    const outs = C.filter(l => /chrome transition: rail out/.test(l));
    rounds.push({ open: open.ok, openMs: open.ms, starts: starts.length, settles: settles.length, settleAfter: dt, closed: closed.ok, outs: outs.length });
    log(`  ${i + 1}회: 열림 ${open.ok ? 'OK' : '실패'}(${fmt(open)}) 전환 시작 ${starts.length}번 · 창 폭 맞춤 ${settles.length}번(시작 +${dt}ms) / 닫힘 ${closed.ok ? 'OK' : '실패'}(${fmt(closed)}) 전환 ${outs.length}번`);
  }
  if (rounds.some(r => !r.open || !r.closed || r.starts !== 1 || r.settles !== 1 || r.outs !== 1)) throw new Error('S1 실패');
  shot('s1-closed');
  return rounds;
}

// ── S2 ──
async function s2(label) {
  log(`\n## S2 음성명령 (${label}, HMG 분할 모듈 흉내)`);
  await startMap(true);
  svc('io.github.k8home.action.EMU_SPLIT', '--es op open');
  const open = await waitFor(s => s.rail.visible && s.nav.width === 1826, 4000);
  log(`  분할 열림: ${fmt(open)}`);
  sh('logcat -c');
  voiceStart();
  await sleep(1500);
  const listen = state();
  shot(`s2-${label}-1-listening`);
  log(`  듣는 화면(음성 앱 앞): ${fmt(listen)} [앞 화면 ${listen.focus}]`);
  voiceStock();
  await sleep(2600);   // 예전: 1.2초 뒤 세션 끝
  const stock = state();
  shot(`s2-${label}-2-stock-list`);
  const ended = /end session/.test(logs());
  log(`  순정 결과 화면 2.6초 뒤: ${fmt(stock)} · 세션 ${ended ? '끝남' : '유지'}`);
  const t0 = Date.now();
  voiceEnd();
  const back = await waitFor(s => s.nav.visible && s.rail.visible && s.nav.width === 1826, 6000);
  const restoreMs = Date.now() - t0;
  shot(`s2-${label}-3-after-voice`);
  log(`  음성 끝 → 지도: ${back.ok ? `${restoreMs}ms 에 복원` : '6초 안에 복원 안 됨'} (${fmt(back)})`);
  svc('io.github.k8home.action.EMU_SPLIT', '--es op close');
  await sleep(500);
  return { listen: fmt(listen), stock: fmt(stock), sessionEnded: ended, restored: back.ok, restoreMs: back.ok ? restoreMs : null };
}

// ── S3 ──
async function s3() {
  log('\n## S3 음성 중 순정 분할 "꺼짐" 신호(HMG 흉내, 실제 분할 경로)');
  await startMap(true);
  svc('io.github.k8home.action.EMU_SPLIT', '--es op user');
  const open = await waitFor(s => s.rail.visible && s.nav.width === 1826, 4000);
  log(`  손잡이로 분할 열기: ${fmt(open)}`);
  if (!open.ok) throw new Error('S3 분할 열림 실패');
  sh('logcat -c');
  voiceStart();
  await sleep(1200);
  svc('io.github.k8home.action.EMU_SPLIT', '--es op stock --ez on false --ei repeat 2 --ei gap 20');
  await sleep(1200);
  const during = state();
  const kept = /stock split off during voice: keep split state/.test(logs());
  log(`  음성 중 순정 분할 꺼짐 신호 2번 뒤: ${fmt(during)} · 유지 로그 ${kept ? '있음' : '없음'}`);
  voiceStock();
  await sleep(800);
  const hidden = state();
  log(`  순정 결과 화면: ${fmt(hidden)}`);
  const t0 = Date.now();
  voiceEnd();
  svc('io.github.k8home.action.EMU_SPLIT', '--es op stock --ez on true --ei repeat 2 --ei gap 20');
  const back = await waitFor(s => s.nav.visible && s.rail.visible && s.nav.width === 1826, 5000);
  log(`  끝 → ${back.ok ? `${Date.now() - t0}ms 에 복원` : '복원 실패'} (${fmt(back)})`);
  shot('s3-after-voice');
  const ok = during.rail.visible && during.nav.width === 1826 && kept && hidden.nav.exists && !hidden.nav.visible && back.ok;
  if (!ok) throw new Error('S3 실패');
  return { during: fmt(during), hidden: fmt(hidden), restoreMs: Date.now() - t0 };
}

// ── S4 ──
async function s4() {
  log('\n## S4 60초 넘게 안 연 분할 칸: 미리 붙여 첫 그리기 뒤 함께 표시');
  await startMap(false);
  svc('io.github.k8home.action.EMU_SPLIT', '--es op user');
  await waitFor(s => s.split.visible, 4000);
  svc('io.github.k8home.action.EMU_SPLIT', '--es op user');
  await waitFor(s => !s.split.visible, 4000);
  log('  닫은 뒤 62초 대기(보관 칸 창 해제)...');
  await sleep(62000);
  const parked = state();
  sh('logcat -c');
  svc('io.github.k8home.action.EMU_SPLIT', '--es op user');
  const open = await waitFor(s => s.split.visible && s.rail.visible && s.nav.width === 1826, 4000);
  const L = logs();
  const prep = /split prepared in (\d+)ms/.exec(L);
  log(`  열기 전 분할 칸 창: ${parked.split.exists ? '있음' : '없음(해제됨)'} → 준비 ${prep ? prep[1] + 'ms' : '로그 없음'} 뒤 함께 표시: ${fmt(open)}`);
  shot('s4-open-after-idle');
  if (!open.ok || !prep) throw new Error('S4 실패');
  return { parkedReleased: !parked.split.exists, prepareMs: +prep[1] };
}

// ── S5 ──
function makeCovers() {
  const py = `
from PIL import Image, ImageDraw, ImageFont
import sys
for name, color in (('A', (200, 60, 60)), ('B', (60, 140, 220)), ('C', (60, 180, 90))):
    im = Image.new('RGB', (300, 300), color)
    d = ImageDraw.Draw(im)
    try:
        f = ImageFont.truetype('arialbd.ttf', 200)
    except Exception:
        f = ImageFont.load_default()
    d.text((80, 30), name, fill=(255, 255, 255), font=f)
    im.save(sys.argv[1] + '/cover' + name + '.jpg', quality=88)
`;
  cp.spawnSync('python', ['-c', py, out]);
  for (const n of ['A', 'B', 'C']) adb('push', path.join(out, `cover${n}.jpg`), `/data/local/tmp/cover${n}.jpg`);
  sh('chmod 644 /data/local/tmp/cover*.jpg');
}
const CARPLAY = 'com.hkmc.dipoaudio.widgetupdate';
function media(title, artist, art) {
  let e = `--es stock ${CARPLAY}`;
  if (title !== null) e += ` --es title '${title}'`;
  if (artist !== null) e += ` --es artist '${artist}'`;
  if (art) e += ` --es art /data/local/tmp/cover${art}.jpg`;
  svc('io.github.k8home.action.EMU_MEDIA', e);
}
const HOME = /(HomeActivity|Launcher) show/;
const shows = (L, owner, title) => L.split('\n').filter(l => (owner === 'HomeActivity' ? HOME.test(l) : l.includes(owner + ' show')) && l.includes('/' + title + '/'));
async function s5() {
  log('\n## S5 앨범 표지 통합 관리');
  makeCovers();
  sh(`am force-stop ${PKG}`);
  sh(`run-as ${PKG} rm -rf /data/data/${PKG}/cache/cover-store-v1 2>/dev/null; rm -rf /data/data/${PKG}/cache/cover-store-v1`);
  sh('logcat -c');
  sh(`am broadcast -a android.intent.action.BOOT_COMPLETED -n ${PKG}/.BootReceiver`);
  await sleep(1200);
  sh(`am start -n ${PKG}/.HomeActivity`);
  await sleep(3500);
  // ③ 시동 직후 제목보다 표지 먼저
  media(null, null, 'A');
  await sleep(900);
  media('Supernova', 'aespa', null);
  await sleep(2000);
  let L = logs();
  const r3 = shows(L, 'HomeActivity', 'Supernova');
  const given = /cover arrived before title: given to carplay 'Supernova'/.test(L);
  log(`  ③ 제목보다 표지 먼저(0.9초 차): 홈 표지 ${r3.length ? '표시(prio ' + /prio=(\d)/.exec(r3[0])[1] + ')' : '없음'} · 맡긴 표지 전달 로그 ${given ? '있음' : '없음'}`);
  shot('s5-3-cover-before-title');
  // ④ 제목·가수 따로
  media('Hype Boy', 'NewJeans', 'B');
  await sleep(1500);
  sh('logcat -c');
  media('Supernova', null, null);   // 제목만
  await sleep(1200);
  L = logs();
  const r4a = shows(L, 'HomeActivity', 'Supernova');
  media('Supernova', 'aespa', null);  // 가수 나중에
  await sleep(1000);
  const L4b = logs();
  const flick = L4b.split('\n').filter(l => /(HomeActivity|Launcher) show prio=0/.test(l)).length;
  log(`  ④ 제목만 먼저 온 곡: ${r4a.length && /\(store\)/.test(r4a[0]) ? '저장 표지 바로 표시(store)' : '표시 안 됨'} · 가수 도착 뒤 지워짐 ${flick}번`);
  shot('s5-4-title-only');
  // ④-2 앱 다시 시작(시동 직후처럼): 디스크에서 복원
  await sleep(1500);   // 디스크 저장
  sh(`am force-stop ${PKG}`);
  sh('logcat -c');
  sh(`am broadcast -a android.intent.action.BOOT_COMPLETED -n ${PKG}/.BootReceiver`);
  await sleep(1200);
  sh(`am start -n ${PKG}/.HomeActivity`);
  await sleep(3500);
  media('Hype Boy', 'NewJeans', null);
  await sleep(2000);
  L = logs();
  const restored = /cover store: restored carplay 'Hype Boy'/.test(L);
  const r42 = shows(L, 'HomeActivity', 'Hype Boy');
  const savedCount = (/cover store: (\d+) saved covers/.exec(L) || [])[1];
  log(`  ④-2 앱 다시 시작 뒤 표지 없는 곡 방송: 디스크 목록 ${savedCount}곡 · 복원 ${restored ? '됨' : '안 됨'} · 홈 표시 ${r42.length ? '됨' : '안 됨'}`);
  shot('s5-4b-restored-after-restart');
  // ⑤ 내비에서 받은 표지를 홈이 바로
  sh(`am start -n ${PKG}/.EmuNaviActivity`);
  await sleep(900);
  svc('io.github.k8home.action.OPENED_MAP');
  await waitFor(s => s.nav.visible, 4000);
  sh('logcat -c');
  media('Whiplash', 'aespa', 'C');
  await sleep(1500);
  L = logs();
  const navShow = shows(L, 'NavBarService', 'Whiplash').length > 0;
  const homeWhileHidden = shows(L, 'HomeActivity', 'Whiplash').length > 0;
  shot('s5-5-navbar-cover');
  sh('logcat -c');
  sh(`am start -n ${PKG}/.HomeActivity`);
  await sleep(2500);
  L = logs();
  const adopt = L.split('\n').find(l => /home back: latest track from guard carplay 'Whiplash'/.test(l));
  const hs = shows(L, 'HomeActivity', 'Whiplash');
  const lag = adopt && hs.length ? ms(hs[0]) - ms(adopt) : null;
  log(`  ⑤ 내비에서 새 곡(표지 C): 하단바 표시 ${navShow ? '됨' : '안 됨'} · 가려진 홈 수신 ${homeWhileHidden ? '있음' : '없음(정상: 가려지면 해제)'} → 홈 복귀: 최신 곡 즉시 반영 ${adopt ? '됨' : '안 됨'} · 표지 ${hs.length ? (/\(store\)/.test(hs[0]) ? '공유 저장 표지(store)' : '최신 곡 표지 prio ' + /prio=(\d)/.exec(hs[0])[1]) : '없음'}${lag !== null ? ` (반영 뒤 ${lag}ms)` : ''}`);
  shot('s5-5-home-back');
  const ok = r3.length && given && r4a.length && flick === 0 && restored && r42.length && navShow && adopt && hs.length;
  if (!ok) throw new Error('S5 실패');
  return { r3: true, r4: true, restored, savedCount: +savedCount, navShow, homeLagMs: lag };
}

(async () => {
  adb('root');
  await sleep(1500);
  if (fs.existsSync(fakeVoice)) {
    adb('push', fakeVoice, '/data/local/tmp/fv.apk');
    log('가짜 음성 앱: ' + sh('pm install -r /data/local/tmp/fv.apk; rm -f /data/local/tmp/fv.apk').split('\n').pop());
  }
  const res = {};
  try {
    if (oldApk && want('s2')) {
      log('이전 APK 설치: ' + install(oldApk) + ' (' + path.basename(oldApk) + ')');
      res.s2_old = await s2('old');
    }
    log('새 APK 설치: ' + install(apk) + ' (' + path.basename(apk) + ')');
    if (want('s1')) res.s1 = await s1();
    if (want('s6')) res.s6 = await s1('nohooks', 'S6 분할 모듈은 켜져 있지만 HMG-API 훅이 꺼진 차 → 우리 칸이 대신 열리는지');
    if (want('s2')) res.s2_new = await s2('new');
    if (want('s3')) res.s3 = await s3();
    if (want('s4') && !has('--skip-idle')) res.s4 = await s4();
    if (want('s5')) res.s5 = await s5();
    const crash = sh('logcat -d -b crash 2>/dev/null; logcat -d | grep -E "FATAL EXCEPTION|ANR in io.github.k8home"');
    if (/FATAL EXCEPTION|ANR in io\.github\.k8home/.test(crash)) throw new Error('크래시/ANR: ' + crash.slice(0, 400));
    log('\nUNIFY142_OK');
  } finally {
    fakeHmg(false);
    sh('pm uninstall com.mobis.voicehandler');
    sh(`am force-stop ${PKG}`);
    fs.writeFileSync(path.join(out, 'result.json'), JSON.stringify(res, null, 2));
    fs.writeFileSync(path.join(out, 'result.md'), report.join('\n') + '\n');
    console.log('결과: ' + out);
  }
})().catch(e => { console.error('실패: ' + e.message); process.exit(1); });
