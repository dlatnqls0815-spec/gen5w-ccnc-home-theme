#!/usr/bin/env node
'use strict';
/* 덜 보던 화면을 오래 드나든다(에뮬레이터 전용, 1.0.233~).
 *   K8_EMU_SERIAL=emulator-5584 K8_EMU_CDP_PORT=9344 node tools/emu_visit_cycle.cjs [--rounds 30 | --minutes 10] [--only apps,theme,settings]
 * apps    : 앱 목록 세 쪽을 끝까지 넘겼다 홈으로(손가락 넘김).
 * theme   : 화면구성의 탭을 하나 열고(돌아가며) 뒤로 → 바로 밀기.
 * settings: ccNC 설정을 열고 뒤로 → 바로 밀기.
 * 매번: 도착 쪽, 돌아온 홈이 비어 있지 않은지(처음 찍은 홈과 밝기 비교), 덮개 남음. 처음·끝 메모리와 반응 시간, 오류. */
const fs = require('fs'), cp = require('child_process'), path = require('path'), os = require('os');
const opt = (k, d) => { const i = process.argv.indexOf(k); return i < 0 ? d : process.argv[i + 1]; };
const SERIAL = process.env.K8_EMU_SERIAL || 'emulator-5584', PKG = 'io.github.k8home', PORT = process.env.K8_EMU_CDP_PORT || '9344';
if (!/^emulator-/.test(SERIAL)) { console.error('에뮬레이터에서만 실행합니다'); process.exit(2); }
process.env.K8_CDP_PORT = PORT; const { evaluate } = require('./car_cdp.cjs');
const ADB = path.join(os.homedir(), '.local/share/android-sdk/platform-tools/adb.exe');
const run = (a, enc) => cp.spawnSync(ADB, ['-s', SERIAL, ...a], { encoding: enc === undefined ? 'utf8' : enc, timeout: 60000, maxBuffer: 1 << 26 }).stdout;
const sh = c => run(['shell', c]).replace(/\r/g, '');
const TMP = path.join(os.tmpdir(), 'k8visit-' + SERIAL + '.raw');
const sleep = ms => new Promise(ok => setTimeout(ok, ms));
const page = () => evaluate('(function(){var p=document.querySelector(".home-pager [aria-current=\\"true\\"]");var s=[].slice.call(document.querySelectorAll("[id^=view-]")).filter(function(e){return !e.hidden}).map(function(e){return e.id.slice(5)}).join("+");return s+"|"+(p?p.getAttribute("data-page"):"")})()');
const L = '1500 400 500 400 120', R = '500 400 1500 400 120';
// 지도 아래 카드 줄(글자·단추)의 밝은 화소 수: 빈 홈이면 0 에 가깝다
function bright() {
  sh('screencap /data/local/tmp/visit.raw'); run(['pull', '/data/local/tmp/visit.raw', TMP]); const b = fs.readFileSync(TMP), at = b.indexOf(Buffer.from([0x80, 7, 0, 0, 0xd0, 2, 0, 0])); if (at < 0) return -1;
  let n = 0; for (let y = 470; y < 640; y += 3) for (let x = 60; x < 1860; x += 3) { const p = at + 12 + (y * 1920 + x) * 4; if (b[p] + b[p + 1] + b[p + 2] > 450) n++; } return n;
}
const pss = () => +(/TOTAL\s+(\d+)/.exec(sh('dumpsys meminfo ' + PKG)) || [])[1];
const cpu = () => { const pid = sh('ps').split('\n').filter(l => l.trim().endsWith(PKG)).map(l => l.trim().split(/\s+/)[1])[0]; const f = sh(`cat /proc/${pid}/stat`).split(') ')[1].split(' '); return { pid, t: +f[11] + +f[12] }; };
(async () => {
  sh(`am force-stop ${PKG}; logcat -c; am start -n ${PKG}/com.android.launcher3.view.Launcher`); await sleep(7000);
  const pid0 = /webview_devtools_remote_(\d+)/.exec(sh('cat /proc/net/unix'))[1]; run(['forward', 'tcp:' + PORT, 'localabstract:webview_devtools_remote_' + pid0]);
  await evaluate('(window.__e=[],window.addEventListener("error",function(e){__e.push(String(e.message))}),1)');
  const base = bright(), mem = [pss()], c0 = cpu(); await sleep(10000); const idle0 = cpu().t - c0.t;
  const only = opt('--only', 'apps,theme,settings').split(','), rounds = +opt('--rounds', 0), end = Date.now() + (+opt('--minutes', rounds ? 9999 : 10)) * 60000;
  const tabs = ['theme', 'home', 'frame', 'standby', 'buttons', 'navbar', 'media', 'profile', 'split', 'cluster', 'trip'], open = [], cnt = {}; let bad = 0, n = 0, web = 0, worst = [];
  const fail = m => { bad++; console.log('X #' + n + ' ' + m); };
  for (; Date.now() < end && (!rounds || n < rounds * only.length); n++) {
    const k = only[n % only.length]; cnt[k] = (cnt[k] || 0) + 1;
    if (k === 'apps') {
      sh(`input swipe ${L}; sleep .3; input swipe ${L}; sleep .3; input swipe ${L}; sleep .9`); let p = await page(); if (p !== 'apps|apps3' && !/apps3$/.test(p)) fail('앱 목록 끝이 아님 ' + p);
      sh(`input swipe ${R}; sleep .3; input swipe ${R}; sleep .3; input swipe ${R}; sleep 1.1`);
    } else {
      const t0 = Date.now(), tab = tabs[(cnt[k] - 1) % tabs.length];
      await evaluate(k === 'theme' ? 'K8Home.showPage("screenlayout"),1' : 'K8Home.openSettings(),1');
      if (k === 'theme') await evaluate(`(function(){var b=document.querySelector('[data-sl-tab="${tab}"],[data-tab="${tab}"],[data-sltab="${tab}"]');if(b)b.click();return !!b})()`);
      open.push(Date.now() - t0); await sleep(700);
      const p = await page(); if (/^home/.test(p)) fail(k + ' 화면이 안 열림 ' + p);
      await evaluate('K8Home.back(),1'); await sleep(350);
      sh(`input swipe ${n % 2 ? L : R}; sleep .7`); const q = await page(); if (!new RegExp((n % 2 ? 'apps1' : 'standby') + '$').test(q)) fail(k + '(' + tab + ') 뒤 밀기가 안 먹음 ' + q);
      sh(`input swipe ${n % 2 ? R : L}; sleep 1.1`);
    }
    const p = await page(); if (p !== 'home|home') { fail(k + ' 뒤 홈이 아님 ' + p); await evaluate('K8Home.showPage("home"),1'); await sleep(900); }
    let b = bright(); if (b < base * .6) { await sleep(700); b = bright(); if (b < base * .6) fail(k + ' 뒤 홈이 비어 보임 ' + b + '/' + base); }
    if (n % 5 === 4) { const g = sh('logcat -d -s K8Perf:I AndroidRuntime:E; logcat -c'); web += (g.match(/deck not ready/g) || []).length; for (const m of g.match(/swipe to=.*?maxMs=[\d.]+/g) || []) worst.push(+m.split('maxMs=')[1]); if (/FATAL/.test(g)) fail('앱이 꺼짐'); }
    if (n % 30 === 29) mem.push(pss());
  }
  await sleep(4000); mem.push(pss()); const c1 = cpu(); await sleep(10000); const idle1 = cpu().t - c1.t; open.sort((a, b) => a - b); worst.sort((a, b) => a - b);
  console.log('VISIT ' + JSON.stringify({ cnt, bad, web, openMs: [open[0], open[open.length >> 1], open[open.length - 1]], maxFrame: [worst[worst.length >> 1], worst[worst.length - 1]], memKB: mem, idleCpuTicks10s: [idle0, idle1], samePid: c0.pid === c1.pid, jsErr: await evaluate('window.__e') }));
  process.exit(bad ? 1 : 0);
})().catch(e => { console.error(e); process.exit(2); });
