// 1.0.56 홈 2D 지도(직접 그리기) 에뮬레이터 시험. 차 없이 실제 앱으로 "주행"을 흉내 낸다.
//  1) APK 설치(--apk), 지도 자료(--pack, tools/map2d_build.py 결과)를 /sdcard/K8Home/map2d/k8map2d.pack 으로 넣기
//  2) 설정 '홈 지도 직접 그리기'를 켜고(K8Host.performAction('map2d-toggle'))
//  3) 순정 GPS 방송(NAVI_GPS_CHANGED: LAT·LON·HEADING)을 1초마다 보내 세종대로 북쪽 → 세종로 사거리 우회전 → 종로를 달린다.
//     회전 안내는 에뮬레이터 전용 인텐트(emu_turn_ico 2 = 우회전, emu_turn_m 남은 m)로 흉내(차에서는 순정 내비 로그).
//  4) 장면마다 화면 사진(private/emu/map2d-<시각>/) + 로그(K8Map2d render …)
// 사용: node tools/emu_map2d.cjs --apk build/k8home-1.0.56.apk --pack private/map2d/seoul-cityhall.pack [--day] [--list]
//       [--stats] [--kmh 43] [--noshot]
// 1.0.58 --stats: 주행 동안 프레임 그리기 시간(µs)·UI 스레드 객체 생성 수·경로 계산 시간을 앱이 모아(K8Map2d stats) 끝에 보여 준다.
// 1.0.60 --noise <m>: GPS 에 흔들림(시간에 따라 이어지는 오차, 표준편차 m · 방향 ±m/2°, 같은 씨앗이라 매번 같음)을 섞는다.
//   --nosnap: 도로 자석 끄고 비교. --stats 와 같이 쓰면 끝에 '도로 자석' 줄(실제 길에서 떨어진 거리·방향 오차, GPS 원래 vs 화면)을 보여 준다.
//   --kmh: 가짜 차속(축척: 43 → 2.0 px/m 시내, 60 → 1.4, 95 → 0.95 고속). --noshot: 사진 없이(측정만).
// 에뮬레이터는 emu_screens.cjs 와 같은 AVD(k8-ccnc, emulator-5580)를 쓴다(먼저 켜 둘 것: tools/emu_open.ps1).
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
const opt = name => { const i = args.indexOf(name); return i >= 0 ? args[i + 1] : ''; };
const apk = opt('--apk'), pack = opt('--pack');
const day = args.indexOf('--day') >= 0;
// 1.0.57 --list: 순정 남은 회전 목록 흉내(세종로 사거리 우회전 → 종로 507 m 뒤 우정국로 좌회전 → 150 m 뒤 목적지).
// 경로선이 회전 여러 개를 따라 이어지는지 본다(도우미 답과 같은 꼴 "L n;ico,sd,angle,dn;…").
const useList = args.indexOf('--list') >= 0;
const useStats = args.indexOf('--stats') >= 0, noShot = args.indexOf('--noshot') >= 0;
// 1.0.63 --still <초>: 주행 대신 같은 자리 GPS 만 1초마다 보내고(정차) 그동안 화면을 몇 번 다시 그렸는지 센다. --kmh 0 과 같이.
const stillSec = Number(opt('--still') || 0);
// 1.0.66 --theme <none|christmas|capybara|cheesecat|citypop>: 테마별 지도 색·차 표시. --still 과 같이 쓰면 회전 목록을 넣고 사진 1장(still-<테마>-<낮밤>).
const themeOpt = opt('--theme');
// 1.0.76 --noturn: 경로 설정 직후처럼 '길안내 중인데 회전 안내 없음' + 정차. ① 회전 안내 없이 경로선(지금 길 따라 첫 교차로까지)
//   ② 회전 목록을 넣었다가 정차 중에 빼도 회전까지 그린 선이 남는지(정차 유지) 사진 2장(noturn-1-follow, noturn-2-hold).
const noTurn = args.indexOf('--noturn') >= 0;
// 1.0.77 --at <위도,경도,방향>[:이름]: 그 자리에 정차한 화면 사진 1장(at-<이름>). 지도 자료 비교용(예: 상가정보 전후).
const atOpt = opt('--at');
// 1.0.77 --soak <바퀴>: 오래 돌리기 검수. 바퀴마다 도시 7곳(서울 강남·명동·홍대·부산 서면·포항·대전 둔산·인천 구월)에서
//   잠깐 주행(속도 20/60/100 → 자동 축척) → 축척 단추 3번 누르기(AUTO→50→100→AUTO) → 주야간 바꾸기 → 분할 칸 열고 닫기 →
//   홈 지도 카드 눌러 가짜 내비(분할 화면) 갔다 오기. 바퀴마다 GC 뒤 메모리(PSS·Java·네이티브)와 그리기 성능을 적고,
//   첫 바퀴에 곳마다·축척마다 사진(soak-<곳>-<축척>). 끝에 메모리 늘어남·오류·성능 요약.
const soakRounds = Number(opt('--soak') || 0);
const SOAK_SPOTS = [
  ['gangnam', 37.4979, 127.0276, 0], ['myeongdong', 37.5636, 126.9834, 90], ['hongdae', 37.5563, 126.9220, 200],
  ['seomyeon', 35.1577, 129.0596, 30], ['pohang', 36.0399, 129.3640, 20], ['dunsan', 36.3504, 127.3845, 300],
  ['guwol', 37.4486, 126.7031, 120]];
const kmh = Number(opt('--kmh') || 43);
const noiseM = Number(opt('--noise') || 0), noSnap = args.indexOf('--nosnap') >= 0;
// 씨앗 고정 난수(mulberry32) → 정규분포
let seed = 20261217;
function rnd() { seed |= 0; seed = seed + 0x6D2B79F5 | 0; let t = Math.imul(seed ^ seed >>> 15, 1 | seed); t = t + Math.imul(t ^ t >>> 7, 61 | t) ^ t; return ((t ^ t >>> 14) >>> 0) / 4294967296; }
function gauss() { return Math.sqrt(-2 * Math.log(1 - rnd())) * Math.cos(2 * Math.PI * rnd()); }
let nE = 0, nN = 0;
function noisy(p) {
  if (!noiseM) return p;
  // AR(1): 이웃한 초의 오차가 이어짐(실제 GPS 처럼). 정상 상태 표준편차 = noiseM
  nE = 0.8 * nE + 0.6 * noiseM * gauss();
  nN = 0.8 * nN + 0.6 * noiseM * gauss();
  const k = 180 / Math.PI / 6371000;
  return { lat: p.lat + nN * k, lon: p.lon + nE * k / Math.cos(p.lat * Math.PI / 180),
    hd: Math.round(((p.hd + gauss() * noiseM / 2) % 360 + 360) % 360) };
}
const LEFT_AFTER = 507;
const stamp = new Date().toISOString().replace(/[-:]/g, '').replace('T', '-').slice(0, 15);
const out = opt('--out') || path.join(ROOT, 'private', 'emu', 'map2d-' + stamp);
fs.mkdirSync(out, { recursive: true });

const sleep = ms => new Promise(ok => setTimeout(ok, ms));
function adb(...a) {
  const r = cp.spawnSync(ADB, ['-s', SERIAL, ...a], { encoding: 'utf8' });
  return ((r.stdout || '') + (r.stderr || '')).replace(/\r/g, '').trim();
}
const sh = cmd => adb('shell', cmd);
const GIS = 'com.hkmc.telematics.gis.extra.';

// 세종대로(북쪽, 일방 차로) → 세종로 사거리(37.57014,126.97721) 우회전 → 종로(동쪽). OSM 좌표.
const PATH = [[37.56104, 126.97588], [37.56376, 126.97690], [37.56398, 126.97698], [37.56493, 126.97721],
  [37.56725, 126.97724], [37.56961, 126.97721], [37.56982, 126.97721], [37.57014, 126.97721],
  [37.57014, 126.97755], [37.57013, 126.98121], [37.57013, 126.98224]];
const TURN_AT = 7;
function meters(a, b) {
  const k = Math.PI / 180, x = (b[1] - a[1]) * k * Math.cos((a[0] + b[0]) / 2 * k), y = (b[0] - a[0]) * k;
  return Math.sqrt(x * x + y * y) * 6371000;
}
function bearing(a, b) {
  const k = Math.PI / 180, x = (b[1] - a[1]) * Math.cos((a[0] + b[0]) / 2 * k), y = b[0] - a[0];
  return (Math.atan2(x, y) / k + 360) % 360;
}
const cum = [0];
for (let i = 1; i < PATH.length; i++) cum.push(cum[i - 1] + meters(PATH[i - 1], PATH[i]));
function at(d) {
  for (let i = 1; i < PATH.length; i++) {
    if (d <= cum[i]) {
      const t = (d - cum[i - 1]) / (cum[i] - cum[i - 1]);
      const a = PATH[i - 1], b = PATH[i];
      return { lat: a[0] + (b[0] - a[0]) * t, lon: a[1] + (b[1] - a[1]) * t, hd: Math.round(bearing(a, b)) % 360 };
    }
  }
  const n = PATH.length;
  return { lat: PATH[n - 1][0], lon: PATH[n - 1][1], hd: Math.round(bearing(PATH[n - 2], PATH[n - 1])) };
}
function gps(p) {
  sh(`am broadcast -a com.hkmc.telematics.gis.action.NAVI_GPS_CHANGED --es ${GIS}LAT ${p.lat.toFixed(6)} --es ${GIS}LON ${p.lon.toFixed(6)} --ei ${GIS}HEADING ${p.hd}`);
}
function home(extra) { sh('am start -n io.github.k8home/.HomeActivity ' + extra); }
function shot(name) {
  sh('screencap -p /data/local/tmp/emu.png');
  adb('pull', '/data/local/tmp/emu.png', path.join(out, name + '.png'));
  console.log('사진 ' + name);
}

(async () => {
  if (!/device/.test(cp.spawnSync(ADB, ['devices'], { encoding: 'utf8' }).stdout.split('\n').filter(l => l.indexOf(SERIAL) === 0).join(''))) {
    throw new Error('에뮬레이터(' + SERIAL + ') 없음: tools/emu_open.ps1 로 먼저 켜기');
  }
  adb('root');
  await sleep(1200);
  if (apk) {
    adb('push', apk, '/data/local/tmp/k8home.apk');
    console.log('설치: ' + sh('pm install -r -d /data/local/tmp/k8home.apk').split('\n').pop());
  }
  if (pack) {
    // 에뮬레이터엔 SD 카드가 없어 앱 폴더(차에서 USB 자료를 복사해 두는 곳)에 바로 넣는다(root)
    adb('push', pack, '/data/local/tmp/k8map2d.pack');
    const uid = (/userId=(\d+)/.exec(sh('dumpsys package io.github.k8home')) || [])[1];
    const dir = '/data/data/io.github.k8home/files/map2d';
    sh(`mkdir -p ${dir} && cp /data/local/tmp/k8map2d.pack ${dir}/k8map2d.pack && chown -R ${uid}:${uid} /data/data/io.github.k8home/files && chmod 700 ${dir} && chmod 600 ${dir}/k8map2d.pack`);
    console.log('지도 자료: ' + sh(`ls -l ${dir}/k8map2d.pack`));
  }
  sh('logcat -c');
  sh('am force-stop io.github.k8home');
  home('');
  let pid = '';
  for (let i = 0; i < 30 && !pid; i++) {
    await sleep(1000);
    const m = /webview_devtools_remote_(\d+)/.exec(sh('cat /proc/net/unix'));
    if (m) pid = m[1];
  }
  if (!pid) throw new Error('테마 WebView 디버그 소켓 없음');
  cp.spawnSync(ADB, ['-s', SERIAL, 'forward', '--remove', 'tcp:' + CDP_PORT]);
  cp.spawnSync(ADB, ['-s', SERIAL, 'forward', 'tcp:' + CDP_PORT, 'localabstract:webview_devtools_remote_' + pid]);
  // WebView 소켓은 홈 스크립트보다 먼저 열린다. 느린 PC의 첫 로딩을 기다린다.
  const readyUntil = Date.now() + 180000;
  for (;;) {
    await sleep(2000);
    try {
      if (await evaluate('typeof K8Home !== "undefined" && typeof K8Home.openHome === "function"', 60000)) break;
    } catch (err) {
      if (Date.now() >= readyUntil) throw err;
    }
    if (Date.now() >= readyUntil) throw new Error('홈 화면 준비 시간 초과');
  }
  await evaluate('K8Home.openHome(), 1', 60000);
  let info = JSON.parse(await evaluate('K8Home.map2dInfo()'));
  if (!info.on) {
    await evaluate('K8Host.performAction("map2d-toggle"), 1');
    await sleep(2500);
    info = JSON.parse(await evaluate('K8Home.map2dInfo()'));
  }
  console.log('설정: ' + JSON.stringify(info));
  home(`--es emu_theme ${themeOpt || (day ? "citypop" : "none")} --ez emu_day ${day} --ei emu_fake_speed ${kmh}`);
  await sleep(1500);
  home('--ez emu_map2d_snap ' + (noSnap ? 'false' : 'true'));
  if (useStats) home('--ez emu_map2d_stats true');

  if (soakRounds > 0) {
    const pidOf = () => (sh('ps') .split('\n').find(l => / io\.github\.k8home$/.test(l.trim())) || '').trim().split(/\s+/)[1] || '';
    const mem = () => {
      const p = pidOf();
      if (p) sh('kill -10 ' + p);   // Dalvik: SIGUSR1 = GC
      const t = sh('dumpsys meminfo io.github.k8home');
      const row = name => { const l = t.split('\n').find(x => x.trim().indexOf(name) === 0); if (!l) return [];
        return l.trim().slice(name.length).trim().split(/\s+/).map(Number); };
      const nat = row('Native Heap'), dal = row('Dalvik Heap'), tot = row('TOTAL');
      return { pss: tot[0] || 0, native: nat[nat.length - 2] || 0, java: dal[dal.length - 2] || 0, pid: p };
    };
    const tap = (x, y) => sh(`input tap ${x} ${y}`);
    const SCALE_BTN = [100, 426], MAP_CARD = [420, 250];
    const rows = [];
    const t0 = Date.now();
    home('--ez emu_map2d_stats true');
    for (let r = 0; r < soakRounds; r++) {
      for (const [name, lat0, lon0, hd0] of SOAK_SPOTS) {
        const k = Math.PI / 180;
        let lat = lat0, lon = lon0;
        const speeds = [20, 60, 100];
        for (let st = 0; st < 9; st++) {
          const kmh2 = speeds[Math.floor(st / 3)];
          if (st % 3 === 0) home('--ei emu_fake_speed ' + kmh2);
          const hd = (hd0 + st * 7) % 360, d = kmh2 / 3.6;
          lat += d * Math.cos(hd * k) / 111320;
          lon += d * Math.sin(hd * k) / (111320 * Math.cos(lat * k));
          gps({ lat, lon, hd });
          await sleep(700);
        }
        home('--ei emu_fake_speed 0');
        for (let sc = 0; sc < 3; sc++) {
          tap(...SCALE_BTN);
          await sleep(1300);
          if (r === 0 && !noShot) shot(`soak-${name}-${['50m', '100m', 'auto'][sc]}`);
        }
      }
      home(`--es emu_theme ${r % 2 ? 'none' : 'citypop'} --ez emu_day ${r % 2 === 0}`);
      await sleep(1500);
      if (r === 0 && !noShot) shot('soak-day-citypop');
      sh('am startservice -n io.github.k8home/.NavBarService -a io.github.k8home.action.EMU_SPLIT --es op open');
      await sleep(2500);
      if (r === 0 && !noShot) shot('soak-split-open');
      sh('am startservice -n io.github.k8home/.NavBarService -a io.github.k8home.action.EMU_SPLIT --es op close');
      await sleep(1500);
      tap(...MAP_CARD);   // 가짜 내비(분할 화면) → 홈
      await sleep(3000);
      if (r === 0 && !noShot) shot('soak-fake-navi');
      home('');
      await sleep(2500);
      const m = mem();
      rows.push(m);
      console.log(`바퀴 ${r + 1}/${soakRounds} (${Math.round((Date.now() - t0) / 1000)}초): PSS ${(m.pss / 1024).toFixed(1)}MB · Java ${(m.java / 1024).toFixed(1)}MB · 네이티브 ${(m.native / 1024).toFixed(1)}MB · pid ${m.pid}`);
    }
    home('--ez emu_map2d_stats false');
    await sleep(1000);
    const log = sh('logcat -d -v time -s K8Map2d:* K8Home:I AndroidRuntime:E art:E dalvikvm:E');
    fs.writeFileSync(path.join(out, 'logcat.txt'), log);
    const pids = new Set(rows.map(x => x.pid));
    if (pids.size > 1) console.log('주의: 앱 프로세스가 바뀜(재시작) ' + [...pids].join(','));
    if (/FATAL EXCEPTION|OutOfMemory|ANR in/.test(log)) { console.log('앱 오류 있음: logcat.txt'); process.exitCode = 1; }
    const st = log.split('\n').filter(l => / stats draw /.test(l)).pop();
    console.log('프레임 성능: ' + (st ? st.replace(/.*stats draw /, 'draw ') : '(기록 없음)'));
    const rs = log.split('\n').map(l => / in (\d+)ms/.exec(l)).filter(Boolean).map(x => Number(x[1]));
    if (rs.length) console.log('큰 그림 ' + rs.length + '번 평균 ' + Math.round(rs.reduce((a, b) => a + b, 0) / rs.length) + 'ms 최대 ' + Math.max(...rs) + 'ms');
    if (rows.length >= 3) {
      const a = rows[1], z = rows[rows.length - 1], n = rows.length - 2;
      console.log(`메모리 변화(2번째 → 마지막 바퀴, ${n}바퀴): PSS ${((z.pss - a.pss) / 1024).toFixed(1)}MB · Java ${((z.java - a.java) / 1024).toFixed(1)}MB · 네이티브 ${((z.native - a.native) / 1024).toFixed(1)}MB`);
    }
    fs.writeFileSync(path.join(out, 'mem.json'), JSON.stringify(rows, null, 1));
    console.log('결과: ' + out);
    process.exit(process.exitCode || 0);
  }
  if (atOpt) {
    const [pos, label] = atOpt.split(':');
    const [lat, lon, hd] = pos.split(',').map(Number);
    home('--ei emu_fake_speed 0');
    home('--ei emu_turn_ico -1');
    for (let i = 0; i < 5; i++) { gps({ lat, lon, hd: Math.round(hd || 0) }); await sleep(1000); }
    await sleep(1500);
    shot('at-' + (label || 'spot') + (day ? '-day' : '-night'));
    console.log('결과: ' + out);
    process.exit(0);
  }
  if (noTurn) {
    home('--ei emu_fake_speed 0');
    const p = at(Math.round(cum[TURN_AT] - 150));
    home('--ei emu_turn_ico -1');
    home('--ez emu_guiding true');
    for (let i = 0; i < 4; i++) { gps(p); await sleep(1000); }
    shot('noturn-1-follow' + (day ? '-day' : '-night'));
    home(`--ei emu_turn_ico 2 --ei emu_turn_m 150 --es emu_turn_list 'L 3;2,150,180,종로;1,${LEFT_AFTER},270,우정국로;115,150,-1,'`);
    for (let i = 0; i < 3; i++) { gps(p); await sleep(1000); }
    home('--ei emu_turn_ico -1');
    for (let i = 0; i < 15; i++) { gps(p); await sleep(1000); }   // 정차 15초(예전 유지 12초보다 길게)
    shot('noturn-2-hold' + (day ? '-day' : '-night'));
    home('--ez emu_guiding false');
    for (let i = 0; i < 2; i++) { gps(p); await sleep(1000); }
    shot('noturn-3-off' + (day ? '-day' : '-night'));
    const log = sh('logcat -d -v time -s K8Map2d:* AndroidRuntime:E');
    fs.writeFileSync(path.join(out, 'logcat.txt'), log);
    console.log('경로선: ' + log.split('\n').filter(l => / route | guiding /.test(l)).map(l => l.replace(/.*K8Map2d[^:]*: /, '')).join(' → '));
    if (/FATAL EXCEPTION/.test(log)) { console.log('앱 오류 있음'); process.exitCode = 1; }
    console.log('결과: ' + out);
    process.exit(process.exitCode || 0);
  }
  if (stillSec > 0) {
    const p = at(Math.round(cum[TURN_AT] - 150));
    for (let i = 0; i < 3; i++) { gps(p); await sleep(1000); }
    if (themeOpt) {
      home(`--ei emu_turn_ico 2 --ei emu_turn_m 150 --es emu_turn_list 'L 3;2,150,180,종로;1,${LEFT_AFTER},270,우정국로;115,150,-1,'`);
      for (let i = 0; i < 3; i++) { gps(p); await sleep(1000); }
      shot(`still-${themeOpt}-${day ? 'day' : 'night'}`);
    }
    const frames = () => Number((/(\d+) frames rendered/.exec(sh('dumpsys gfxinfo io.github.k8home')) || [])[1] || 0);
    const f0 = frames();
    for (let i = 0; i < stillSec; i++) { gps(p); await sleep(1000); }
    const n = frames() - f0;
    console.log(`정차 ${stillSec}초: 화면 다시 그리기 ${n}번 (초당 ${(n / stillSec).toFixed(1)})`);
    process.exit(0);
  }
  // 주행: 12 m/s, 1초마다 GPS. 회전 안내는 남은 m 로.
  const total = cum[cum.length - 1], turnD = cum[TURN_AT];
  const shots = { 120: '1-start', [Math.round(turnD - 260)]: '2-turn-260m', [Math.round(turnD - 90)]: '3-turn-90m',
    [Math.round(turnD + 60)]: '4-after-turn' };
  const keys = Object.keys(shots).map(Number).sort((a, b) => a - b);
  let next = 0, step = 0;
  for (let d = 0; d <= total - 20; d += 12, step++) {
    gps(noisy(at(d)));
    const left = Math.round(turnD - d);
    const shotNow = next < keys.length && d >= keys[next];
    // am start 는 홈 다시 열기도 하므로 4번에 한 번·사진 직전에만 회전 안내를 고친다
    if (useList) {
      // 회전 목록: 첫 항목 m 는 남은 m, 나머지는 앞 회전에서의 m, angle 은 실차와 같은 역방위(북향 진입=180, 동향 진입=270)
      const list = left > 0 ? `L 3;2,0,180,종로;1,${LEFT_AFTER},270,우정국로;115,150,-1,` : 'L 2;1,0,270,우정국로;115,150,-1,';
      const m = left > 0 ? left : LEFT_AFTER + left;
      if (step % 4 === 0 || shotNow || (left <= 0 && left > -13)) home(`--ei emu_turn_ico ${left > 0 ? 2 : 1} --ei emu_turn_m ${m} --es emu_turn_list '${list}'`);
    } else if (left > 0 && (step % 4 === 0 || shotNow)) home(`--ei emu_turn_ico 2 --ei emu_turn_m ${left}`);
    else if (left <= 0 && left > -13) home('--ei emu_turn_ico -1');
    if (shotNow) {
      await sleep(1300);
      if (!noShot) shot(shots[keys[next]] + (day ? '-day' : '-night'));
      next++;
    } else {
      await sleep(250);
    }
  }
  if (useStats) { home('--ez emu_map2d_stats false'); await sleep(800); }
  const log = sh('logcat -d -v time -s K8Map2d:* K8Home:I AndroidRuntime:E');
  fs.writeFileSync(path.join(out, 'logcat.txt'), log);
  const renders = log.split('\n').filter(l => / render /.test(l));
  console.log('그리기 ' + renders.length + '번' + (renders.length ? ' · 마지막: ' + renders[renders.length - 1].replace(/.*render /, '') : ''));
  if (/FATAL EXCEPTION|AndroidRuntime/.test(log)) { console.log('앱 오류 있음: logcat.txt'); process.exitCode = 1; }
  const routes = log.split('\n').filter(l => / route /.test(l)).map(l => l.replace(/.*route /, ''));
  console.log('경로선 끝난 이유: ' + (routes.join(' → ') || '(없음)'));
  const ms = renders.map(l => Number((/ in (\d+)ms/.exec(l) || [])[1])).filter(x => x >= 0);
  if (ms.length) console.log('큰 그림 그리기(작업 스레드) ' + ms.length + '번 평균 ' + Math.round(ms.reduce((a, b) => a + b, 0) / ms.length) + 'ms 최대 ' + Math.max(...ms) + 'ms');
  if (useStats) {
    const st = log.split('\n').filter(l => / stats draw /.test(l)).pop();
    console.log('프레임 성능: ' + (st ? st.replace(/.*stats draw /, 'draw ') : '(기록 없음)'));
    // 도로 자석: 실제 길(PATH)에서 떨어진 거리·방향 오차. GPS 원래(raw) vs 화면 목표(disp)
    const fixes = log.split('\n').map(l => /snapfix raw=([\d.]+),([\d.]+) disp=([\d.]+),([\d.]+) h=(\d+) dh=(\d+)/.exec(l)).filter(Boolean);
    if (fixes.length) {
      const near = (lat, lon) => {
        let best = 1e9, bh = 0;
        for (let i = 1; i < PATH.length; i++) {
          const a = PATH[i - 1], b = PATH[i], k = Math.PI / 180, c = Math.cos(a[0] * k) * 6371000 * k, m = 6371000 * k;
          const bx = (b[1] - a[1]) * c, by = (b[0] - a[0]) * m, px = (lon - a[1]) * c, py = (lat - a[0]) * m;
          const dd = bx * bx + by * by; let t = dd ? (px * bx + py * by) / dd : 0; t = Math.max(0, Math.min(1, t));
          const d = Math.hypot(px - bx * t, py - by * t);
          if (d < best) { best = d; bh = bearing(a, b); }
        }
        return [best, bh];
      };
      const adiff = (a, b) => { let d = ((a - b) % 360 + 540) % 360 - 180; return Math.abs(d); };
      const sum = { raw: [], disp: [], rh: [], dh: [] };
      for (const f of fixes) {
        const r = near(+f[1], +f[2]), q = near(+f[3], +f[4]);
        sum.raw.push(r[0]); sum.disp.push(q[0]); sum.rh.push(adiff(+f[5], r[1])); sum.dh.push(adiff(+f[6], q[1]));
      }
      const avg = a => (a.reduce((x, y) => x + y, 0) / a.length).toFixed(1);
      const p95 = a => a.slice().sort((x, y) => x - y)[Math.floor(a.length * 0.95)].toFixed(1);
      // 방향 흔들림: 이웃한 GPS 사이 화면 방향 바뀜(회전 구간 빼고, 실제 길 방향이 같은 곳만)
      const jit = key => { const v = []; for (let i = 1; i < fixes.length; i++) { const a = +fixes[i - 1][key], b = +fixes[i][key]; const d = adiff(a, b); if (d < 45) v.push(d); } return v; };
      console.log(`도로 자석${noSnap ? '(끔)' : ''}: GPS ${fixes.length}번 · 길에서 떨어진 거리 원래 평균 ${avg(sum.raw)}m·95% ${p95(sum.raw)}m → 화면 평균 ${avg(sum.disp)}m·95% ${p95(sum.disp)}m`
        + ` · 방향 오차 원래 ${avg(sum.rh)}° → 화면 ${avg(sum.dh)}° · 방향 흔들림(1초) 원래 ${avg(jit(5))}° → 화면 ${avg(jit(6))}°`);
    }
  }
  console.log('결과: ' + out);
})().catch(e => { console.error(e.message || e); process.exit(1); });
