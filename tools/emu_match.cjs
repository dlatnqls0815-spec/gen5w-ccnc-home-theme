// 1.0.153 도로 맞춤 에뮬레이터 비교: 같은 GPS 기록(tools/map2d_route_sim/MatchSim.java 의 DUMP)을 APK 하나에서 재생하며
// 화면의 차가 진짜 길에서 몇 m 벗어났는지 초마다 적고, 가장 크게 벗어난(또는 --shot N 번째) 초에 사진을 찍는다.
// 사용: node tools/emu_match.cjs --apk <APK> --gps <DUMP 파일> --shot <초> --name <이름> [--out 폴더]   (emu_map2d.cjs 로 지도 자료를 먼저 넣어 둘 것)
'use strict';
const fs = require('fs'), path = require('path'), cp = require('child_process');
const SDK = process.env.ANDROID_SDK_ROOT || path.join(process.env.USERPROFILE || process.env.HOME, '.local', 'share', 'android-sdk');
const ADB = path.join(SDK, 'platform-tools', process.platform === 'win32' ? 'adb.exe' : 'adb');
const SERIAL = process.env.K8_EMU_SERIAL || 'emulator-5580';
const args = process.argv.slice(2), opt = n => { const i = args.indexOf(n); return i >= 0 ? args[i + 1] : ''; };
const out = opt('--out') || path.join(__dirname, '..', 'private', 'emu', 'match');
fs.mkdirSync(out, { recursive: true });
const adb = (...a) => { const r = cp.spawnSync(ADB, ['-s', SERIAL, ...a], { encoding: 'utf8' }); return ((r.stdout || '') + (r.stderr || '')).replace(/\r/g, '').trim(); };
const sh = c => adb('shell', c), sleep = ms => new Promise(ok => setTimeout(ok, ms));
const GIS = 'com.hkmc.telematics.gis.extra.';
const lines = fs.readFileSync(opt('--gps'), 'utf8').split(/\r?\n/);
const kmh = Number((/속도 (\d+)/.exec(lines[0]) || [])[1] || 40);
const fixes = lines.filter(l => /^\d/.test(l)).map(l => { const p = l.split(' '), f = p.slice(0, 8).map(Number); f.list = p.slice(8).join(' ').replace(/;$/, ''); return f; });
const dest = (/목적지 ([\d.]+) ([\d.]+)/.exec(lines[0]) || []).slice(1);   // LineSim DUMP 이면 회전 목록·목적지도 있다(안내선 시험)
const shotAt = Number(opt('--shot') || 10);
const M = 6371000 * Math.PI / 180;
function off(lat, lon) {   // 진짜 길(이어진 점들)까지 m
  let best = 1e9;
  for (let i = 1; i < fixes.length; i++) {
    const c = Math.cos(lat * Math.PI / 180) * M;
    const ax = (fixes[i - 1][4] - lon) * c, ay = (fixes[i - 1][3] - lat) * M, bx = (fixes[i][4] - lon) * c, by = (fixes[i][3] - lat) * M;
    const dx = bx - ax, dy = by - ay, t = Math.max(0, Math.min(1, -(ax * dx + ay * dy) / (dx * dx + dy * dy || 1)));
    best = Math.min(best, Math.hypot(ax + t * dx, ay + t * dy));
  }
  return best;
}
(async () => {
  if (opt('--apk')) { adb('push', opt('--apk'), '/data/local/tmp/k8home.apk'); console.log('설치: ' + sh('pm install -r -d /data/local/tmp/k8home.apk').split('\n').pop()); }
  sh('am force-stop io.github.k8home'); sh('logcat -c');
  const home = e => sh('am start -n io.github.k8home/.HomeActivity ' + e);
  const gps = f => sh(`am broadcast -a com.hkmc.telematics.gis.action.NAVI_GPS_CHANGED --es ${GIS}LAT ${f[0]} --es ${GIS}LON ${f[1]} --ei ${GIS}HEADING ${f[2]}`);
  home('');
  for (let i = 0; i < 40 && !/home 2D map on/.test(sh('logcat -d -s K8Map2d:I')); i++) await sleep(1000);
  await sleep(4000);
  const guide = f => dest.length && home(`--ei emu_turn_ico ${f[5]} --ei emu_turn_m ${f[6]} --es emu_turn_list '${f.list}' --es emu_dest_lat ${dest[0]} --es emu_dest_lon ${dest[1]} --ei emu_dest_total_m ${f[7]} --ei emu_dest_epoch 1`);
  if (dest.length) home('--ez emu_guiding true');
  home(`--es emu_theme none --ez emu_day false --ei emu_fake_speed ${kmh}`);
  for (let i = 0; i < 3; i++) { gps(fixes[0]); await sleep(900); }
  await sleep(3000);
  sh('logcat -c');
  home('--ez emu_map2d_stats true');
  await sleep(500);
  for (let i = 0; i < fixes.length; i++) {
    const t = Date.now();
    gps(fixes[i]);
    guide(fixes[i]);
    if (i === shotAt) { await sleep(900); sh('screencap -p /data/local/tmp/m.png'); adb('pull', '/data/local/tmp/m.png', path.join(out, opt('--name') + '.png')); }
    await sleep(Math.max(0, 1000 - (Date.now() - t)));
  }
  home('--ez emu_map2d_stats false');
  await sleep(800);
  const log = sh('logcat -d -v time -s K8Map2d:* AndroidRuntime:E');
  fs.writeFileSync(path.join(out, opt('--name') + '.txt'), log);
  const d = log.split('\n').map(l => /disp=([\d.]+),([\d.]+)/.exec(l)).filter(Boolean).map(m => off(+m[1], +m[2]));
  console.log(opt('--name') + ' 진짜 길에서 벗어남(m): ' + d.map(x => x.toFixed(0)).join(' ') + ' | 6m 넘게 ' + d.filter(x => x > 6).length + '/' + d.length + '초');
  const s = log.split('\n').filter(l => / stats draw /.test(l)).pop();
  if (s) console.log(s.replace(/.*stats draw /, 'draw '));
  if (dest.length) console.log(log.split('\n').filter(l => / (line|dest-route) /.test(l)).map(l => l.replace(/^\S+ (\S+) .*?: /, '$1 ')).join('\n'));
  if (/FATAL EXCEPTION/.test(log)) { console.log('앱 오류 있음'); process.exitCode = 1; }
})().catch(e => { console.error(e); process.exit(1); });
