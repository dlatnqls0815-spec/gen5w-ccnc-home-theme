#!/usr/bin/env node
// 가사 USB 만들기 — 화면 프로그램. 이 PC 안에서만 열리는 작은 서버 + Edge 앱 창(주소창 없음).
// 엔진은 lyrics_usb.cjs. 창을 닫으면 프로그램도 끝난다.
'use strict';
const fs = require('fs');
const path = require('path');
const http = require('http');
const crypto = require('crypto');
const { spawn } = require('child_process');
const E = require('./lyrics_usb.cjs');

const UI = path.join(__dirname, 'lyrics_usb_ui.html');
const SETTINGS = path.join(E.HOME, 'settings.json');
const LOCK = path.join(E.HOME, 'app.json');
const UI_PROFILE = path.join(E.HOME, 'ui-profile');
fs.mkdirSync(E.HOME, { recursive: true });

const token = crypto.randomBytes(16).toString('hex');
// 시험용: LYRICS_USB_NOWINDOW=1 이면 창을 안 열고 주소만 찍는다, LYRICS_USB_TEST_DRIVE=<폴더> 는 가짜 USB 로 보인다.
const TEST_DRIVE = process.env.LYRICS_USB_TEST_DRIVE || '';
if (TEST_DRIVE) {
  const real = E.listDrives;
  E.listDrives = () => real().concat([{ root: TEST_DRIVE, label: '시험 USB', sizeGB: 8, freeGB: 7.5, hasK8: fs.existsSync(path.join(TEST_DRIVE, 'K8Home')) }]);
}
const settings = Object.assign({ sites: ['ytm', 'melon', 'genie'], songs: '', drive: '', ytmChannel: '' }, readJson(SETTINGS));
const state = {
  busy: '',                 // '' | 'status' | 'login' | 'run'
  firstTime: !fs.existsSync(E.LOGIN_MARK),
  login: { ytm: null, melon: null, genie: null },   // null = 모름
  melonIssue: '',
  ytmChannels: [],   // 유튜브 뮤직 채널(기본 + 브랜드 계정)
  drives: [],
  settings,
  version: E.VERSION,
  stage: '', stageSite: '',
  progress: { n: 0, total: 0, ok: 0, miss: 0 },
  usbProgress: { n: 0, total: 0 },
  result: null, error: '',
  log: [],
};
let cancel = false;
let loginDone = null;

function readJson(f) { try { return JSON.parse(fs.readFileSync(f, 'utf8')); } catch (_) { return {}; } }
function saveSettings() { try { fs.writeFileSync(SETTINGS, JSON.stringify(settings, null, 1)); } catch (_) { /* 무시 */ } }

// ───────── 상태 보내기(SSE) ─────────
const clients = new Set();
let pushTimer = null;
function push() {
  if (pushTimer) return;
  pushTimer = setTimeout(() => {
    pushTimer = null;
    const msg = 'data: ' + JSON.stringify(state) + '\n\n';
    for (const res of clients) res.write(msg);
  }, 120);
}
function addLog(line) {
  const text = String(line).replace(/^\n+/, '');
  if (!text.trim()) return;
  state.log.push(text);
  if (state.log.length > 400) state.log.splice(0, state.log.length - 400);
  push();
}

E.hooks.log = (...m) => addLog(m.join(' '));
E.hooks.progress = (n, total, ok, miss) => { state.progress = { n, total, ok, miss }; push(); };
E.hooks.writeProgress = (n, total) => { state.usbProgress = { n, total }; push(); };
E.hooks.cancelled = () => cancel;
E.hooks.stage = (stage, site) => { state.stage = stage; state.stageSite = site || ''; push(); };
E.hooks.waitLoginDone = () => new Promise((r) => { loginDone = r; state.waitLoginButton = true; push(); });

// ───────── 작업 ─────────
async function refreshStatus() {
  if (state.busy) return;
  state.busy = 'status';
  state.login = { ytm: null, melon: null, genie: null };
  state.melonIssue = '';
  push();
  try {
    const st = fs.existsSync(E.LOGIN_MARK) ? await E.loginStatus() : { ytm: false, melon: false, genie: false };
    state.ytmChannels = st.ytmChannels || [];
    state.melonIssue = st.melonIssue || '';
    delete st.ytmChannels;
    delete st.melonIssue;
    state.login = st;
  } catch (e) {
    addLog('로그인 확인 실패: ' + e.message);
    state.login = { ytm: false, melon: false, genie: false };
  } finally { state.busy = ''; push(); }
}

async function doLogin(sites) {
  if (state.busy) return;
  state.busy = 'login';
  state.waitLoginButton = false;
  push();
  try {
    await E.loginWindow(sites && sites.length ? sites : ['ytm', 'melon', 'genie']);
    state.firstTime = false;
  } catch (e) { addLog('로그인 창 오류: ' + e.message); } finally {
    state.busy = ''; state.waitLoginButton = false; loginDone = null; push();
  }
  await refreshStatus();
}

async function doRun(body) {
  if (state.busy) return;
  settings.sites = (body.sites || []).filter((s) => ['ytm', 'melon', 'genie'].includes(s));
  settings.songs = String(body.songs || '');
  settings.drive = String(body.drive || '');
  if (body.ytmChannel !== undefined) settings.ytmChannel = String(body.ytmChannel || '');
  saveSettings();
  cancel = false;
  state.busy = 'run';
  state.result = null; state.error = ''; state.log = [];
  state.stage = 'start'; state.progress = { n: 0, total: 0, ok: 0, miss: 0 };
  state.usbProgress = { n: 0, total: 0 };
  push();
  try {
    const drives = E.listDrives();
    const outRoot = (drives.find((d) => d.root === settings.drive) || {}).root || (drives.length === 1 ? drives[0].root : '');
    if (!outRoot) throw new Error(drives.length ? 'USB 를 골라 주세요.' : 'USB 가 안 보여요. USB 를 꽂아 주세요.');
    const sites = settings.sites.filter((s) => state.login[s] !== false);
    const extra = E.parseSongLines(settings.songs, '직접 입력');
    if (!sites.length && !extra.length) throw new Error('로그인된 서비스가 없어요. 먼저 로그인해 주세요.');
    const r = await E.build({ sites, outRoot, extraSongs: extra, ytmChannel: settings.ytmChannel });
    for (const s of r.needLogin) state.login[s] = false;
    if (!r.total) throw new Error(r.warnings[0] || (r.needLogin.length ? '로그인이 풀린 서비스가 있어요. 다시 로그인해 주세요.' : '모은 곡이 없어요.'));
    state.result = r;
  } catch (e) {
    state.error = e.message;
  } finally {
    state.busy = ''; state.stage = ''; push();
  }
}

// USB 꽂기·빼기를 알아챈다(드라이브 글자만 가볍게 보고, 바뀌었을 때만 자세히)
let letters = '';
function driveLetters() {
  let out = '';
  for (let c = 68; c <= 90; c++) { try { if (fs.existsSync(String.fromCharCode(c) + ':\\')) out += String.fromCharCode(c); } catch (_) { /* 무시 */ } }
  return out;
}
function refreshDrives(force) {
  const now = driveLetters();
  if (!force && now === letters) return;
  letters = now;
  state.drives = E.listDrives();
  push();
}

// ───────── 서버 ─────────
function send(res, code, type, body) {
  res.writeHead(code, { 'Content-Type': type, 'Cache-Control': 'no-store' });
  res.end(body);
}
function readBody(req) {
  return new Promise((r) => { let b = ''; req.on('data', (c) => { b += c; if (b.length > 2e6) req.destroy(); }); req.on('end', () => { try { r(JSON.parse(b || '{}')); } catch (_) { r({}); } }); });
}
function openPath(p) { spawn('explorer.exe', [p], { detached: true, stdio: 'ignore' }).unref(); }

const server = http.createServer(async (req, res) => {
  const url = new URL(req.url, 'http://x');
  const host = req.headers.host || '';
  if (!/^127\.0\.0\.1:\d+$/.test(host)) return send(res, 403, 'text/plain', 'no');
  if (url.pathname === '/favicon.ico') {
    try { return send(res, 200, 'image/x-icon', fs.readFileSync(path.join(__dirname, 'lyrics_usb.ico'))); } catch (_) { return send(res, 404, 'text/plain', ''); }
  }
  if (url.pathname === '/ping') return send(res, 200, 'text/plain', url.searchParams.get('t') === token ? 'ok' : 'no');
  if (url.searchParams.get('t') !== token && req.headers['x-token'] !== token) return send(res, 403, 'text/plain', 'no');
  if (url.pathname === '/') return send(res, 200, 'text/html; charset=utf-8', fs.readFileSync(UI, 'utf8'));
  if (url.pathname === '/events') {
    res.writeHead(200, { 'Content-Type': 'text/event-stream', 'Cache-Control': 'no-store', Connection: 'keep-alive' });
    res.write('data: ' + JSON.stringify(state) + '\n\n');
    clients.add(res);
    seenClient = true;
    req.on('close', () => { clients.delete(res); lastClientGone = Date.now(); });
    return;
  }
  if (req.method !== 'POST') return send(res, 404, 'text/plain', '');
  const body = await readBody(req);
  switch (url.pathname) {
    case '/api/status': refreshStatus(); break;
    case '/api/login': doLogin(body.sites); break;
    case '/api/login-done': if (loginDone) loginDone(); break;
    case '/api/run': doRun(body); break;
    case '/api/cancel': cancel = true; addLog('취소하는 중…'); break;
    case '/api/drives': refreshDrives(true); break;
    case '/api/settings': Object.assign(settings, body); saveSettings(); break;
    case '/api/open-miss': if (state.result && state.result.missFile) spawn('notepad.exe', [state.result.missFile], { detached: true, stdio: 'ignore' }).unref(); break;
    case '/api/open-usb': if (state.result && state.result.lyricsDir) openPath(state.result.lyricsDir); break;
    case '/api/quit': send(res, 200, 'application/json', '{}'); return quit();
    default: return send(res, 404, 'text/plain', '');
  }
  send(res, 200, 'application/json', '{}');
});

let seenClient = false, lastClientGone = 0, windowProc = null;
function quit() {
  try { fs.unlinkSync(LOCK); } catch (_) { /* 무시 */ }
  setTimeout(() => process.exit(0), 200);
}

function edgePath() {
  for (const p of [
    path.join(process.env['ProgramFiles(x86)'] || '', 'Microsoft', 'Edge', 'Application', 'msedge.exe'),
    path.join(process.env.ProgramFiles || '', 'Microsoft', 'Edge', 'Application', 'msedge.exe'),
  ]) if (fs.existsSync(p)) return p;
  return 'msedge.exe';
}
function openWindow(url) {
  const started = Date.now();
  windowProc = spawn(edgePath(), ['--app=' + url, '--user-data-dir=' + UI_PROFILE, '--no-first-run',
    '--window-size=760,860', '--disable-features=Translate', '--lang=ko'], { stdio: 'ignore' });
  windowProc.on('exit', () => {
    // 창 프로세스가 오래 살아 있었으면 = 사용자가 창을 닫음. 금방 끝났으면(다른 창에 넘김) 연결 기준으로 판단.
    if (Date.now() - started > 4000 && !state.busy) quit();
  });
}

async function main() {
  // 이미 떠 있으면 그 창만 다시 연다
  const lock = readJson(LOCK);
  if (lock.port && lock.token) {
    const alive = await new Promise((r) => {
      http.get({ host: '127.0.0.1', port: lock.port, path: '/ping?t=' + lock.token, timeout: 1500 }, (res) => {
        let b = ''; res.on('data', (c) => { b += c; }); res.on('end', () => r(b === 'ok'));
      }).on('error', () => r(false)).on('timeout', function () { this.destroy(); r(false); });
    });
    if (alive && !process.env.LYRICS_USB_NOWINDOW) { openWindow(`http://127.0.0.1:${lock.port}/?t=${lock.token}`); return; }
  }
  server.listen(0, '127.0.0.1', () => {
    const port = server.address().port;
    fs.writeFileSync(LOCK, JSON.stringify({ port, token, pid: process.pid }));
    const url = `http://127.0.0.1:${port}/?t=${token}`;
    if (process.env.LYRICS_USB_NOWINDOW) console.log('URL ' + url); else openWindow(url);
  });
  refreshDrives(true);
  setInterval(() => refreshDrives(false), 2000);
  // 창이 닫혀 연결이 끊긴 채 20초면 끝(작업 중엔 기다린다)
  setInterval(() => {
    if (seenClient && !clients.size && !state.busy && Date.now() - lastClientGone > 20000) quit();
  }, 5000);
  if (!state.firstTime) refreshStatus();
  else state.login = { ytm: false, melon: false, genie: false };
}
main();
