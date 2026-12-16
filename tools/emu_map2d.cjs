// 1.0.56 홈 2D 지도(직접 그리기) 에뮬레이터 시험. 차 없이 실제 앱으로 "주행"을 흉내 낸다.
//  1) APK 설치(--apk), 지도 자료(--pack, tools/map2d_build.py 결과)를 /sdcard/K8Home/map2d/k8map2d.pack 으로 넣기
//  2) 설정 '홈 지도 직접 그리기'를 켜고(K8Host.performAction('map2d-toggle'))
//  3) 순정 GPS 방송(NAVI_GPS_CHANGED: LAT·LON·HEADING)을 1초마다 보내 세종대로 북쪽 → 세종로 사거리 우회전 → 종로를 달린다.
//     회전 안내는 에뮬레이터 전용 인텐트(emu_turn_ico 2 = 우회전, emu_turn_m 남은 m)로 흉내(차에서는 순정 내비 로그).
//  4) 장면마다 화면 사진(private/emu/map2d-<시각>/) + 로그(K8Map2d render …)
// 사용: node tools/emu_map2d.cjs --apk build/k8home-1.0.56.apk --pack private/map2d/seoul-cityhall.pack [--day]
// 에뮬레이터는 emu_screens.cjs 와 같은 AVD(k8-ccnc, emulator-5580)를 쓴다(먼저 켜 둘 것: tools/emu_open.ps1).
'use strict';
const fs = require('fs');
const path = require('path');
const cp = require('child_process');

const ROOT = path.resolve(__dirname, '..');
const SDK = process.env.ANDROID_SDK_ROOT || path.join(process.env.USERPROFILE || process.env.HOME, '.local', 'share', 'android-sdk');
const ADB = path.join(SDK, 'platform-tools', process.platform === 'win32' ? 'adb.exe' : 'adb');
const SERIAL = 'emulator-5580';
const CDP_PORT = 9333;
process.env.K8_CDP_PORT = String(CDP_PORT);
if (!process.env.K8_PLAYWRIGHT && process.env.LOCALAPPDATA) {
  process.env.K8_PLAYWRIGHT = path.join(process.env.LOCALAPPDATA, 'k8-tools', 'pw', 'node_modules', 'playwright-core');
}
const { evaluate } = require('./car_cdp.cjs');

const args = process.argv.slice(2);
const opt = name => { const i = args.indexOf(name); return i >= 0 ? args[i + 1] : ''; };
const apk = opt('--apk'), pack = opt('--pack');
const day = args.indexOf('--day') >= 0;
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
    console.log('설치: ' + sh('pm install -r /data/local/tmp/k8home.apk').split('\n').pop());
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
  await sleep(4000);
  await evaluate('K8Home.openHome(), 1');
  let info = JSON.parse(await evaluate('K8Home.map2dInfo()'));
  if (!info.on) {
    await evaluate('K8Host.performAction("map2d-toggle"), 1');
    await sleep(2500);
    info = JSON.parse(await evaluate('K8Home.map2dInfo()'));
  }
  console.log('설정: ' + JSON.stringify(info));
  home(`--es emu_theme ${day ? "citypop" : "none"} --ez emu_day ${day} --ei emu_fake_speed 43`);
  await sleep(1500);

  // 주행: 12 m/s, 1초마다 GPS. 회전 안내는 남은 m 로.
  const total = cum[cum.length - 1], turnD = cum[TURN_AT];
  const shots = { 120: '1-start', [Math.round(turnD - 260)]: '2-turn-260m', [Math.round(turnD - 90)]: '3-turn-90m',
    [Math.round(turnD + 60)]: '4-after-turn' };
  const keys = Object.keys(shots).map(Number).sort((a, b) => a - b);
  let next = 0, step = 0;
  for (let d = 0; d <= total - 20; d += 12, step++) {
    gps(at(d));
    const left = Math.round(turnD - d);
    const shotNow = next < keys.length && d >= keys[next];
    // am start 는 홈 다시 열기도 하므로 4번에 한 번·사진 직전에만 회전 안내를 고친다
    if (left > 0 && (step % 4 === 0 || shotNow)) home(`--ei emu_turn_ico 2 --ei emu_turn_m ${left}`);
    else if (left <= 0 && left > -13) home('--ei emu_turn_ico -1');
    if (shotNow) {
      await sleep(1300);
      shot(shots[keys[next]] + (day ? '-day' : '-night'));
      next++;
    } else {
      await sleep(250);
    }
  }
  const log = sh('logcat -d -v time -s K8Map2d:* K8Home:I AndroidRuntime:E');
  fs.writeFileSync(path.join(out, 'logcat.txt'), log);
  const renders = log.split('\n').filter(l => / render /.test(l));
  console.log('그리기 ' + renders.length + '번' + (renders.length ? ' · 마지막: ' + renders[renders.length - 1].replace(/.*render /, '') : ''));
  if (/FATAL EXCEPTION|AndroidRuntime/.test(log)) { console.log('앱 오류 있음: logcat.txt'); process.exitCode = 1; }
  console.log('결과: ' + out);
})().catch(e => { console.error(e.message || e); process.exit(1); });
