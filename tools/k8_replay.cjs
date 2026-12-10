// 차 데이터 녹화·재생: 차(Java)가 테마 페이지에 넣는 호출(window.K8Home.*)과 테마가 차에 묻는 값(K8Host 의
// 돌려주는 함수)을 차에서 녹화해 두었다가, 차와 같은 화면의 에뮬레이터(AVD k8-ccnc, Chrome 30)에서 그대로 다시 넣는다.
// → 빈칸 대신 실제 곡·표지·지도 사진·경로·날씨·USB 목록이 채워진 화면을 PC 에서 보고 눌러 볼 수 있다.
//
//   녹화(차, 테마 화면이 한 번 다시 읽힌다): node tools/k8_replay.cjs record [--serial ip:5555] [--seconds 300] [--name 이름]
//   재생(에뮬레이터):                      node tools/k8_replay.cjs play <녹화.json> [--at 초] [--live] [--keep-display]
//   목록:                                  node tools/k8_replay.cjs list
// 녹화 파일은 private/replay/ (곡 제목·주소·표지가 들어 있어 커밋·외부 전송 금지).
// 읽기만 한다: 녹화 중 테마가 차에 보내는 동작(곡 넘김 등)은 평소처럼 차로 가고, 재생 중에는 에뮬레이터 Java 로만 간다.
'use strict';
const fs = require('fs');
const path = require('path');
const cp = require('child_process');
const http = require('http');
const crypto = require('crypto');

const ROOT = path.resolve(__dirname, '..');
const SDK = process.env.ANDROID_SDK_ROOT || path.join(process.env.USERPROFILE || process.env.HOME, '.local', 'share', 'android-sdk');
const ADB = path.join(SDK, 'platform-tools', process.platform === 'win32' ? 'adb.exe' : 'adb');
if (!process.env.K8_PLAYWRIGHT && process.env.LOCALAPPDATA) {
  process.env.K8_PLAYWRIGHT = path.join(process.env.LOCALAPPDATA, 'k8-tools', 'pw', 'node_modules', 'playwright-core');
}
const WS = require(process.env.K8_PLAYWRIGHT + '/lib/utilsBundle').ws;
const DIR = path.join(ROOT, 'private', 'replay');
const args = process.argv.slice(2);
const opt = (n, d) => { const i = args.indexOf(n); return i >= 0 ? args[i + 1] : d; };
const has = n => args.indexOf(n) >= 0;
const sleep = ms => new Promise(ok => setTimeout(ok, ms));

// K8Host 의 함수 이름·돌려주는 형(HomeActivity 의 @JavascriptInterface). Java 연결 객체는 for-in 으로 못 읽어 소스에서 뽑는다.
function hostMethods() {
  const src = fs.readFileSync(path.join(ROOT, 'src', 'io', 'github', 'k8home', 'HomeActivity.java'), 'utf8');
  const out = {}; const re = /@JavascriptInterface\s+public\s+(\w+)\s+(\w+)\s*\(/g; let m;
  while ((m = re.exec(src))) out[m[2]] = m[1];
  return out;
}

function adb(serial, ...a) {
  const r = cp.spawnSync(ADB, ['-s', serial, ...a], { encoding: 'utf8' });
  return ((r.stdout || '') + (r.stderr || '')).replace(/\r/g, '');
}
function forward(serial, port) {
  if (/:\d+$/.test(serial)) cp.spawnSync(ADB, ['connect', serial]);
  // 다른 앱(예: N 퍼포먼스 대시) WebView 도 디버그 소켓을 열 수 있어, 테마 앱 pid 의 소켓을 먼저 고른다(2026-12-08).
  const unix = adb(serial, 'shell', 'cat /proc/net/unix');
  const pidM = /^\S+\s+(\d+)\s+.*io\.github\.k8home\s*$/m.exec(adb(serial, 'shell', 'ps'));
  const m = (pidM && new RegExp('webview_devtools_remote_(' + pidM[1] + ')\\b').exec(unix)) || /webview_devtools_remote_(\d+)/.exec(unix);
  if (!m) throw new Error('테마 WebView 디버그 소켓 없음(' + serial + ')');
  cp.spawnSync(ADB, ['-s', serial, 'forward', '--remove', 'tcp:' + port]);
  cp.spawnSync(ADB, ['-s', serial, 'forward', 'tcp:' + port, 'localabstract:webview_devtools_remote_' + m[1]]);
}
function cdp(port) {
  return new Promise((ok, bad) => {
    http.get({ host: '127.0.0.1', port, path: '/json' }, res => {
      let b = ''; res.on('data', c => { b += c; });
      res.on('end', () => {
        const page = JSON.parse(b).find(p => /index\.html/.test(p.url));
        if (!page) return bad(new Error('테마 페이지 없음'));
        const ws = new WS(page.webSocketDebuggerUrl); let id = 0; const pend = {};
        ws.on('message', d => { const m = JSON.parse(d); if (pend[m.id]) { pend[m.id](m); delete pend[m.id]; } });
        ws.on('error', bad);
        ws.on('open', () => ok({
          call: (method, params) => new Promise(r => { const i = ++id; pend[i] = r; ws.send(JSON.stringify({ id: i, method, params })); }),
          ev: async (e) => { const r = await new Promise(rr => { const i = ++id; pend[i] = rr; ws.send(JSON.stringify({ id: i, method: 'Runtime.evaluate', params: { expression: e, returnByValue: true } })); });
            return r.result && r.result.result ? r.result.result.value : undefined; },
          close: () => ws.close(),
        }));
      });
    }).on('error', bad);
  });
}

// 떠 있는 페이지에 붙는 녹화기(Chrome 30 WebView 는 Page.addScriptToEvaluateOnLoad 를 실행하지 않았다).
// 차(Java)가 부른 것만 적는다: 스택에 android_asset 프레임이 있으면 페이지 자신이 부른 것.
// 차 안의 사진 주소(file:///android_asset/k8photo/…)는 에뮬레이터에 없으니 그 자리에서 JPEG data: 로 바꿔 함께 적는다.
function recorderSource(methods) {
  return '(' + function (METHODS) {
    if (window.__k8rec) return 'already';
    var rec = window.__k8rec = { t0: Date.now(), q: [], pulls: {} };
    function fromJava() { return String(new Error().stack || '').indexOf('android_asset') < 0; }
    function inline(fn, a) {
      var url = a[1];
      if (fn !== 'photoChanged' || typeof url !== 'string' || url.indexOf('file:///android_asset/k8photo/') !== 0) return;
      var img = new Image();
      img.onload = function () {
        try {
          var c = document.createElement('canvas'); c.width = img.naturalWidth; c.height = img.naturalHeight;
          c.getContext('2d').drawImage(img, 0, 0);
          rec.q.push({ t: Date.now() - rec.t0, fn: fn, args: [a[0], c.toDataURL('image/jpeg', 0.9)] });
        } catch (e) {}
      };
      img.src = url;
    }
    var home = window.K8Home;
    Object.keys(home).forEach(function (k) {
      var f = home[k]; if (typeof f !== 'function' || f.__k8rec) return;
      var w = function () {
        if (!rec.stop && fromJava()) {
          var a = Array.prototype.slice.call(arguments);
          try { rec.q.push({ t: Date.now() - rec.t0, fn: k, args: JSON.parse(JSON.stringify(a)) }); } catch (e) {}
          inline(k, a);
        }
        return f.apply(this, arguments);
      };
      w.__k8rec = true; home[k] = w;
    });
    var real = window.K8Host;
    if (real) {
      var w2 = {};
      Object.keys(METHODS).forEach(function (k) {
        w2[k] = function () {
          var r = real[k].apply(real, arguments);
          if (METHODS[k] !== 'void' && k !== 'saveDisplay') { try { rec.pulls[k + '|' + JSON.stringify(Array.prototype.slice.call(arguments))] = r; } catch (e) {} }
          return r;
        };
      });
      window.K8Host = w2;
      rec.real = real;
      // 지금 상태를 한 번 더 보내 달라고(테마 0.5.0-test129+, 읽기만). 묻는 값(K8Host 돌려주는 함수)도 한 번씩 미리 읽어 둔다.
      try { real.performAction('k8-resync'); } catch (e) {}
      ['loadDisplay', 'mediaHubStatus', 'privacyMode', 'natureList', 'phoneBook'].forEach(function (k) { try { if (w2[k]) w2[k](); } catch (e) {} });
      ['fm', 'am'].forEach(function (b) { try { w2.radioList(b); } catch (e) {} });
    }
    return 'ok';
  }.toString() + ')(' + JSON.stringify(methods) + ')';
}

async function record() {
  const serial = opt('--serial', fs.existsSync(path.join(ROOT, 'private', 'k8-addr')) ? fs.readFileSync(path.join(ROOT, 'private', 'k8-addr'), 'utf8').trim() : '');
  if (!serial) throw new Error('--serial ip:5555 필요');
  const seconds = Number(opt('--seconds', '300'));
  const name = opt('--name', new Date().toISOString().replace(/[-:]/g, '').replace('T', '-').slice(0, 13));
  const port = 9444;
  forward(serial, port);
  const c = await cdp(port);
  console.log('녹화기 붙임: ' + await c.ev(recorderSource(hostMethods())) + ' (' + seconds + '초, 그동안 차에서 화면을 평소처럼 쓰면 그대로 담김)');
  const pushes = []; const pulls = {}; const blobs = {};
  const shrink = v => {   // 큰 글(표지·지도 사진 base64)은 한 번만 저장
    if (typeof v === 'string' && v.length > 4096) { const h = crypto.createHash('sha1').update(v).digest('hex').slice(0, 16); blobs[h] = v; return { $blob: h }; }
    if (Array.isArray(v)) return v.map(shrink);
    if (v && typeof v === 'object') { const o = {}; for (const k of Object.keys(v)) o[k] = shrink(v[k]); return o; }
    return v;
  };
  const until = Date.now() + seconds * 1000; let last = 0;
  while (Date.now() < until) {
    const got = await c.ev('(function(){var r=window.__k8rec;if(!r)return null;var q=r.q;r.q=[];return JSON.stringify({q:q,pulls:r.pulls});})()');
    if (got) {
      const d = JSON.parse(got);
      for (const p of d.q) { p.args = shrink(p.args); pushes.push(p); }
      for (const k of Object.keys(d.pulls)) pulls[k] = shrink(d.pulls[k]);
    }
    if (Date.now() - last > 15000) { last = Date.now(); console.log('  ' + Math.round((until - Date.now()) / 1000) + '초 남음 · 호출 ' + pushes.length + '개'); }
    await sleep(2000);
  }
  await c.ev('(function(){var r=window.__k8rec;if(r){r.stop=true;r.q=[];if(r.real)window.K8Host=r.real;}window.__k8rec=null;return 1})()');   // 녹화기 떼기(감싼 K8Home 함수는 그대로 통과만 함)
  c.close();
  fs.mkdirSync(DIR, { recursive: true });
  const file = path.join(DIR, name + '.json');
  const counts = {}; pushes.forEach(p => { counts[p.fn] = (counts[p.fn] || 0) + 1; });
  fs.writeFileSync(file, JSON.stringify({ meta: { date: new Date().toISOString(), seconds, counts }, pushes, pulls, blobs }));
  console.log('저장: ' + file + '\n' + Object.keys(counts).map(k => k + ' ' + counts[k]).join(', '));
}

// 재생 심: 에뮬레이터 Java 가 넣는 빈 값은 막고(재생 중 호출만 통과), 묻는 값은 녹화값으로, 요청형 함수는 녹화된 답을 돌려준다.
function playerSource(rec, methods, keepDisplay) {
  const blob = v => (v && v.$blob) ? rec.blobs[v.$blob] : Array.isArray(v) ? v.map(blob) : v;
  const pulls = {}; for (const k of Object.keys(rec.pulls)) { if (keepDisplay && k.indexOf('loadDisplay|') === 0) continue; pulls[k] = blob(rec.pulls[k]); }
  const lastBy = {};   // 요청형 답: 함수+첫 인자 → 마지막 인자들
  rec.pushes.forEach(p => { const key = p.fn + '|' + JSON.stringify(blob(p.args)[0]) + (p.fn === 'usbCategoryChanged' ? '|' + JSON.stringify(blob(p.args)[1]) : ''); lastBy[key] = blob(p.args); lastBy[p.fn + '|*'] = blob(p.args); });
  return '(' + function (METHODS, PULLS, ANSWERS) {
    var play = window.__k8play = { on: false, blocked: 0 };
    function call(fn, a) { play.on = true; try { var h = window.K8Home; if (h && h[fn]) h[fn].apply(h, a); } finally { play.on = false; } }
    function answer(fn, key) { var a = ANSWERS[fn + '|' + key] || ANSWERS[fn + '|*']; if (a) setTimeout(function () { call(fn, a); }, 120); }
    var v = window.K8Home;
    Object.keys(v).forEach(function (k) {
      var f = v[k]; if (typeof f !== 'function' || f.__k8play) return;
      var w = function () {
        var s = String(new Error().stack || '');
        if (!play.on && s.indexOf('android_asset') < 0) { play.blocked++; return; }   // 에뮬레이터 Java 의 빈 값
        return f.apply(this, arguments);
      };
      w.__k8play = true; v[k] = w;
    });
    var real = window.K8Host && window.K8Host.__k8real ? window.K8Host.__k8real : window.K8Host;
    if (real) {
      var w = {};
      Object.keys(METHODS).forEach(function (k) {
        w[k] = function () {
          var a = Array.prototype.slice.call(arguments), key = k + '|' + JSON.stringify(a);
          if (Object.prototype.hasOwnProperty.call(PULLS, key)) return PULLS[key];
          if (METHODS[k] !== 'void' && k !== 'saveDisplay') {   // 인자가 달라도 같은 함수의 녹화값이 하나뿐이면 그것
            var hit = Object.keys(PULLS).filter(function (x) { return x.indexOf(k + '|') === 0; });
            if (hit.length === 1 && k !== 'radioLogo') return PULLS[hit[0]];
          }
          if (k === 'requestUsbCategory') answer('usbCategoryChanged', JSON.stringify(a[0]) + '|' + JSON.stringify(a[1] || ''));
          if (k === 'requestPlaylist') answer('playlistChanged', JSON.stringify(a[0]));
          if (k === 'requestSoundEffect') answer('soundEffectChanged', JSON.stringify(a[0]));
          if (k === 'lyrics') answer('lyricsChanged', '*');
          return real[k].apply(real, arguments);
        };
      });
      w.__k8real = real;
      window.K8Host = w;
    }
    window.__k8playCall = call;
    return 'ok';
  }.toString() + ')(' + JSON.stringify(methods) + ',' + JSON.stringify(pulls) + ',' + JSON.stringify(lastBy) + ');';
}

async function play() {
  const file = args[1] && !args[1].startsWith('--') ? args[1] : null;
  if (!file) throw new Error('녹화 파일을 주세요(node tools/k8_replay.cjs list)');
  const full = fs.existsSync(file) ? file : path.join(DIR, file.endsWith('.json') ? file : file + '.json');
  const rec = JSON.parse(fs.readFileSync(full, 'utf8'));
  const at = opt('--at', '') === '' ? Infinity : Number(opt('--at')) * 1000;
  const serial = opt('--serial', 'emulator-5580');
  const port = 9333;
  forward(serial, port);
  const c = await cdp(port);
  // 깨끗한 상태에서 시작: 테마를 다시 띄운 뒤 재생기를 붙인다(Chrome 30 은 '읽기 전 스크립트'를 안 돌려 붙이는 방식).
  c.close();
  adb(serial, 'shell', 'am force-stop io.github.k8home');
  adb(serial, 'shell', 'am start -n io.github.k8home/.HomeActivity');
  await sleep(5000);
  forward(serial, port);
  const c2 = await cdp(port);
  Object.assign(c, c2);
  console.log('재생기 붙임: ' + await c.ev(playerSource(rec, hostMethods(), has('--keep-display'))));
  const blob = v => (v && v.$blob) ? rec.blobs[v.$blob] : Array.isArray(v) ? v.map(blob) : (v && typeof v === 'object') ? Object.keys(v).reduce((o, k) => { o[k] = blob(v[k]); return o; }, {}) : v;
  const list = rec.pushes.filter(p => p.t <= at);
  console.log('재생: ' + path.basename(full) + ' · 호출 ' + list.length + '/' + rec.pushes.length + (has('--live') ? ' (실제 시간)' : ''));
  let prevT = 0;
  for (const p of list) {
    if (has('--live')) { await sleep(Math.min(5000, Math.max(0, p.t - prevT))); prevT = p.t; }
    await c.ev('window.__k8playCall(' + JSON.stringify(p.fn) + ',' + JSON.stringify(blob(p.args)) + ')');
  }
  const blocked = await c.ev('window.__k8play && window.__k8play.blocked');
  console.log('끝. 에뮬레이터 Java 의 빈 값 ' + blocked + '개는 막음. 창에서 눌러 보세요(다시 읽으면 재생이 풀림).');
  c.close();
}

function list() {
  if (!fs.existsSync(DIR)) { console.log('녹화 없음'); return; }
  for (const f of fs.readdirSync(DIR).filter(f => f.endsWith('.json'))) {
    const m = JSON.parse(fs.readFileSync(path.join(DIR, f), 'utf8')).meta || {};
    console.log(f + '  ' + (m.date || '') + '  ' + (m.seconds || '?') + '초  ' + JSON.stringify(m.counts || {}));
  }
}

(async () => {
  if (args[0] === 'record') await record();
  else if (args[0] === 'play') await play();
  else list();
})().catch(e => { console.error(String(e && e.stack || e)); process.exitCode = 1; });
