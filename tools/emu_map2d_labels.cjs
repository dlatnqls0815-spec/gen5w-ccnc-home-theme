// 1.0.197 홈 2D 지도 이름표(상가·건물·역·도로)가 화면에 남아 있는데 사라지는지 내비 시뮬레이터로 센다.
// 실제 앱에 순정 GPS 방송을 1초마다 보내 달리게 하고, 앱이 프레임마다 남긴 기록(K8Map2d lt …, 에뮬레이터 전용)을 모은다.
//   조기 사라짐 = 사라진 프레임에 글자 상자가 화면 안에 10% 넘게 남아 있다(마지막 자리 + 그동안 지도가 움직인 만큼).
//   깜빡임      = 조기 사라진 이름이 8초 안에 다시 떴다.
// 사용: node tools/emu_map2d_labels.cjs --serial emulator-5584 [--apk <APK>] [--pack <pack>] [--run city,gangnam,spin,zoom] [--shots] [--speed] [--out <폴더>]
'use strict';
const fs = require('fs'), path = require('path'), cp = require('child_process');
const args = process.argv.slice(2);
const opt = n => { const i = args.indexOf(n); return i >= 0 ? args[i + 1] : ''; };
const SERIAL = opt('--serial') || 'emulator-5580';
if (!/^emulator-/.test(SERIAL)) throw new Error('에뮬레이터 전용');
const PORT = Number(process.env.K8_EMU_CDP_PORT || 9345);
process.env.K8_CDP_PORT = String(PORT);
if (!process.env.K8_PLAYWRIGHT && process.env.LOCALAPPDATA) process.env.K8_PLAYWRIGHT = path.join(process.env.LOCALAPPDATA, 'k8-tools', 'pw', 'node_modules', 'playwright-core');
const { evaluate } = require('./car_cdp.cjs');
const SDK = process.env.ANDROID_SDK_ROOT || path.join(process.env.USERPROFILE || process.env.HOME, '.local', 'share', 'android-sdk');
const ADB = path.join(SDK, 'platform-tools', process.platform === 'win32' ? 'adb.exe' : 'adb');
const out = opt('--out') || path.join(__dirname, '..', 'private', 'emu', 'labels');
fs.mkdirSync(out, { recursive: true });
const sleep = ms => new Promise(ok => setTimeout(ok, ms));
const adb = (...a) => { const r = cp.spawnSync(ADB, ['-s', SERIAL, ...a], { encoding: 'utf8', maxBuffer: 1 << 28 }); return ((r.stdout || '') + (r.stderr || '')).replace(/\r/g, '').trim(); };
const sh = c => adb('shell', c);
const home = x => sh('am start -n io.github.k8home/.HomeActivity ' + x);
const GIS = 'com.hkmc.telematics.gis.extra.';
const K = Math.PI / 180;
const gps = p => sh(`am broadcast -a com.hkmc.telematics.gis.action.NAVI_GPS_CHANGED --es ${GIS}LAT ${p.lat.toFixed(6)} --es ${GIS}LON ${p.lon.toFixed(6)} --ei ${GIS}HEADING ${Math.round((p.hd % 360 + 360) % 360)}`);

/** 길을 따라 1초마다 한 점. 모퉁이는 약 3초에 걸쳐 돈다. */
function drive(pts, kmh, from, secs) {
  const m = (a, b) => Math.hypot((b[1] - a[1]) * K * Math.cos(a[0] * K), (b[0] - a[0]) * K) * 6371000;
  const cum = [0]; for (let i = 1; i < pts.length; i++) cum.push(cum[i - 1] + m(pts[i - 1], pts[i]));
  const at = d => { let i = 1; while (i < pts.length - 1 && d > cum[i]) i++; const t = Math.min(1, (d - cum[i - 1]) / (cum[i] - cum[i - 1])), a = pts[i - 1], b = pts[i]; return [a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t]; };
  const v = kmh / 3.6, r = [];
  for (let s = 0; s < secs; s++) {
    const d = from + v * s; if (d + 10 > cum[cum.length - 1]) break;
    const p = at(d), a = at(Math.max(0, d - v * 0.8)), b = at(d + v * 0.8);
    r.push({ lat: p[0], lon: p[1], hd: Math.atan2((b[1] - a[1]) * Math.cos(p[0] * K), b[0] - a[0]) / K, kmh });
  }
  return r;
}
const JONGNO = [[37.56725, 126.97724], [37.57014, 126.97721], [37.57013, 126.98121], [37.57013, 126.98424]];
const GANGNAM = [[37.4938, 127.0294], [37.49795, 127.02762], [37.5006, 127.0364], [37.5045, 127.0345]];
const LEFT = 507;
const RUNS = {
  city: () => drive(JONGNO, 43, 110, 36).map((p, i) => { // 길안내 켬: 우회전 → 좌회전
    const left = Math.round(321 - 110 - i * 43 / 3.6);
    if (i % 6 === 0) p.cmd = left > 0 ? `--ei emu_turn_ico 2 --ei emu_turn_m ${left} --es emu_turn_list 'L 3;2,0,180,종로;1,${LEFT},270,우정국로;115,150,-1,'`
      : `--ei emu_turn_ico 1 --ei emu_turn_m ${LEFT + left} --es emu_turn_list 'L 2;1,0,270,우정국로;115,150,-1,'`;
    return p; }),
  gangnam: () => drive(GANGNAM, 43, 250, 40),
  spin: () => { const r = []; for (let s = 0; s < 36; s++) { const h = s * 20; r.push({ lat: 37.5636 + 16 * Math.sin(h * K) / 111320, lon: 126.9834 - 16 * Math.cos(h * K) / 111320 / Math.cos(37.56 * K), hd: h, kmh: 20 }); } return r; },
  zoom: () => { const r = drive(GANGNAM, 43, 0, 30); r.forEach((p, i) => { p.kmh = i % 20 < 10 ? 43 : 95; }); return r; },
};

(async () => {
  const names = (opt('--run') || 'city,gangnam,spin,zoom').split(',');
  if (!args.includes('--summary')) {
    adb('root'); await sleep(800);
    if (opt('--apk')) { adb('push', opt('--apk'), '/data/local/tmp/k8.apk'); console.log('설치 ' + sh('pm install -r -d /data/local/tmp/k8.apk').split('\n').pop()); }
    if (opt('--pack')) {
      const uid = (/^\S+\s+(\S+)/.exec(sh('ls -l /data/data').split('\n').find(l => / io\.github\.k8home$/.test(l)) || '') || [])[1], dir = '/data/data/io.github.k8home/files/map2d';
      const want = fs.statSync(opt('--pack')).size;
      if (!sh(`ls -l ${dir}/k8map2d.pack`).includes(String(want))) {
        adb('push', opt('--pack'), '/data/local/tmp/p.pack');
        sh(`mkdir -p ${dir}; cat /data/local/tmp/p.pack > ${dir}/k8map2d.pack; rm /data/local/tmp/p.pack`);
      }
      sh(`chown ${uid}:${uid} ${dir} ${dir}/k8map2d.pack; chmod 700 ${dir}; chmod 600 ${dir}/k8map2d.pack`);
    }
    sh('am force-stop io.github.k8home'); home('');
    let pid = '';
    for (let i = 0; i < 25 && !pid; i++) { await sleep(700); pid = (/webview_devtools_remote_(\d+)/.exec(sh('cat /proc/net/unix')) || [])[1] || ''; }
    adb('forward', 'tcp:' + PORT, 'localabstract:webview_devtools_remote_' + pid);
    for (let i = 0; i < 25; i++) { await sleep(800); try { if (await evaluate('typeof K8Home !== "undefined" && typeof K8Home.openHome === "function"', 20000)) break; } catch (e) { } }
    await evaluate('K8Home.openHome(), 1', 20000);
    if (!JSON.parse(await evaluate('K8Home.map2dInfo()')).on) { await evaluate('K8Host.performAction("map2d-toggle"), 1'); await sleep(1500); }
  }
  let bad = 0;
  const speedOnly = args.includes('--speed');   // 이름표 기록 없이 그리기 시간만
  for (const name of names) {
    const pts = RUNS[name]();
    home(`--ei emu_turn_ico -1 --ei emu_fake_speed ${pts[0].kmh}`);
    for (let i = 0; i < 4; i++) { gps(pts[0]); await sleep(700); }
    sh('logcat -c'); home(`--ez emu_map2d_labels ${!speedOnly} --ez emu_map2d_stats true`);
    if (pts[0].cmd) home(pts[0].cmd);
    let v = pts[0].kmh; const t0 = Date.now();
    for (let i = 0; i < pts.length; i++) {
      const p = pts[i];
      gps(p);
      if (p.kmh !== v) { v = p.kmh; home('--ei emu_fake_speed ' + v); }
      if (p.cmd && i) home(p.cmd);
      if (args.includes('--shots') && i % 6 === 3) { sh('screencap -p /data/local/tmp/s.png'); adb('pull', '/data/local/tmp/s.png', path.join(out, `${name}-${String(i).padStart(2, '0')}.png`)); }
      await sleep(Math.max(0, t0 + (i + 1) * 1000 - Date.now()));
    }
    home('--ez emu_map2d_labels false --ez emu_map2d_stats false'); await sleep(400);
    const log = sh('logcat -d -v time -s K8Map2d:* AndroidRuntime:E');
    fs.writeFileSync(path.join(out, name + '.log'), log);
    if (!speedOnly && !/lt frames=/.test(log)) { console.log('지도가 안 그려짐: 측정 무효 ' + name); bad++; }
    if (/FATAL/.test(log)) { console.log('앱 오류 ' + name); bad++; }
    console.log(speedOnly ? `[${name}] ` + (log.split('\n').filter(l => /stats draw/.test(l)).pop() || '').replace(/.*stats draw /, '').replace(/ \| .*/, '') : summary(name, log));
  }
  process.exit(bad ? 1 : 0);
})().catch(e => { console.error(e); process.exit(1); });

function summary(name, log) {
  const L = log.split('\n'), g = L.map(l => /lt gone vis=(\d+) life=(\d+) at=(-?\d+),(-?\d+) hd=(-?\d+) a=(\d+) (poi|road|park)(\d*)\|(.*)\|/.exec(l)).filter(Boolean);
  const bk = L.map(l => /lt back gap=(\d+) (poi|road|park)(\d*)\|(.*)\|/.exec(l)).filter(Boolean);
  const f = L.map(l => /lt frames=(\d+) drawn=(\d+)/.exec(l)).filter(Boolean).pop();
  const st = (L.filter(l => /stats draw/.test(l)).pop() || '').replace(/.*stats draw /, '').replace(/ \| .*/, '');
  const s = k => { const a = g.filter(x => x[7] === k), early = a.filter(x => +x[1] > 10), b = bk.filter(x => x[2] === k && +x[1] < 8000);
    return `${{ poi: '상호·건물', road: '도로', park: '주차' }[k]} 사라짐 ${a.length}(화면에 남았는데 ${early.length}, 그중 절반 넘게 ${early.filter(x => +x[1] > 50).length}) 다시 뜸 ${b.length}(1초 안 ${b.filter(x => +x[1] < 1000).length})`; };
  return `[${name}] 프레임 ${f ? f[1] : '?'} · ${s('poi')} · ${s('road')} · ${s('park')} · 튐 ${L.filter(l => /lt jump/.test(l)).length}\n    ${st}`;
}
