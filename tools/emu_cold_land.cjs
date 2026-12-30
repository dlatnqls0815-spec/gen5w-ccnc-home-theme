#!/usr/bin/env node
'use strict';
/* 홈을 켜자마자(그림 준비 전·준비 중) 민 손짓이 사라지지 않고 맞는 쪽에 도착하는지 본다(1.0.233~).
 *   K8_EMU_SERIAL=emulator-5584 K8_EMU_CDP_PORT=9344 node tools/emu_cold_land.cjs [--n 12] [--seed 1] [--from 1.2] [--to 3.4] [--load 0]
 * 손짓 1~4번을 아무 간격·빠르기로 하고, 넘김이 멎은 뒤 쪽 표시와 화면을 확인한다. 셋 중 하나는 쪽 표시 점을 누른다. */
const cp = require('child_process'), fs = require('fs'), path = require('path'), os = require('os');
const opt = (k, d) => { const i = process.argv.indexOf(k); return i < 0 ? d : process.argv[i + 1]; };
const SERIAL = process.env.K8_EMU_SERIAL || 'emulator-5584', PORT = +(process.env.K8_EMU_CDP_PORT || 9344), PKG = 'io.github.k8home';
if (!/^emulator-/.test(SERIAL)) { console.error('에뮬레이터에서만 실행합니다'); process.exit(2); }
const ADB = process.env.K8_ADB || path.join(os.homedir(), '.local/share/android-sdk/platform-tools/adb.exe');
const N = +opt('--n', 12), T0 = +opt('--from', 1.2), T1 = +opt('--to', 3.4), LOAD = +opt('--load', 0);
process.env.K8_CDP_PORT = String(PORT);
const cdp = require('./car_cdp.cjs');
let seed = +opt('--seed', 1); const rnd = () => (seed = (seed * 1103515245 + 12345) & 0x7fffffff) / 0x7fffffff;
const adb = a => cp.spawnSync(ADB, ['-s', SERIAL, ...a], { encoding: 'utf8', timeout: 60000 }).stdout.replace(/\r/g, '');
const sleep = ms => new Promise(ok => setTimeout(ok, ms));
async function evaluate(expr) {
  const pid = /webview_devtools_remote_(\d+)/.exec(adb(['shell', 'cat /proc/net/unix']))[1];
  adb(['forward', 'tcp:' + PORT, 'localabstract:webview_devtools_remote_' + pid]);
  return cdp.evaluate(expr);
}
const STATE = `(function(){var a=[].slice.call(document.querySelectorAll('.home-pager [data-page]')).map(function(b){var r=b.getBoundingClientRect(),k=screen.width/ (document.documentElement.clientWidth||1280);
 return {p:b.getAttribute('data-page'),on:b.getAttribute('aria-current')==='true',x:Math.round((r.left+r.width/2)*1920/document.documentElement.clientWidth),y:Math.round((r.top+r.height/2)*1920/document.documentElement.clientWidth)}});
 var vis=[].slice.call(document.querySelectorAll('[data-deck-page],.home-panel,.apps-panel,.standby-panel')).filter(function(e){return !e.hidden&&e.offsetWidth}).map(function(e){return e.id});return JSON.stringify({a:a,vis:vis})})()`;
(async () => {
  adb(['shell', `am start -n ${PKG}/com.android.launcher3.view.Launcher`]); await sleep(5000);
  const dots = JSON.parse(await evaluate(STATE)).a.filter(d => d.x > 0), order = ['standby'].concat(dots.map(d => d.p));
  const only = opt('--only', ''); let bad = 0; console.log('쪽: ' + dots.map(d => d.p + '@' + d.x + ',' + d.y).join(' '));
  for (let k = 0; k < N; k++) {
    const t = T0 + rnd() * (T1 - T0), cnt = 1 + Math.floor(rnd() * 4), tap = only ? only === 'tap' : k % 3 === 2;
    let at = order.indexOf('home'), cmd = '', say = [];
    if (tap) { const d = dots[Math.floor(rnd() * dots.length)]; cmd = `input tap ${d.x} ${d.y}; `; at = order.indexOf(d.p); say.push('점 ' + d.p); }
    else for (let i = 0; i < cnt; i++) {
      const dir = at === 0 ? 1 : at === order.length - 1 ? -1 : rnd() < .5 ? 1 : -1, ms = [60, 120, 250][Math.floor(rnd() * 3)], gap = (.15 + rnd() * .5).toFixed(2);
      cmd += `log -t K8Perf FLICK${dir > 0 ? '+' : '-'}${ms}; input swipe ${dir > 0 ? '1500 400 500' : '500 400 1500'} 400 ${ms}; sleep ${gap}; `; at += dir; say.push((dir > 0 ? '→' : '←') + ms);
    }
    const fix = opt('--case', '');   // 예: 1.78:-120,+120,+250,-250
    if (fix) { cmd = ''; say = []; at = order.indexOf('home'); fix.split(':')[1].split(',').forEach(v => { const d = +v > 0 ? 1 : -1; cmd += `log -t K8Perf FLICK${v}; input swipe ${d > 0 ? '1500 400 500' : '500 400 1500'} 400 ${Math.abs(+v)}; sleep .35; `; at = Math.max(0, Math.min(order.length - 1, at + d)); say.push(v); }); }
    const load = '(while :; do :; done) & '.repeat(LOAD);
    const log = adb(['shell', `am force-stop ${PKG}; sleep .5; logcat -c; ${load} am start -n ${PKG}/com.android.launcher3.view.Launcher >/dev/null 2>&1; sleep ${fix ? fix.split(':')[0] : t.toFixed(2)}; ${cmd} sleep ${LOAD ? 5 : 3}; kill $(jobs -p) 2>/dev/null; logcat -d -v time -s K8Perf:I AndroidRuntime:E`]);
    const now = JSON.parse(await evaluate(STATE)), got = (now.a.find(d => d.on) || {}).p, ok = got === order[at] && !/FATAL/.test(log);
    if (!ok) bad++;
    if (!ok || /deck not ready/.test(log)) { fs.mkdirSync('private/emu/coldland', { recursive: true }); fs.writeFileSync(`private/emu/coldland/${SERIAL}-${opt('--seed', 1)}-${k}.log`, log); }
    console.log(`${ok ? 'O' : 'X'} ${t.toFixed(2)}초 ${say.join(' ')} → ${got}${ok ? '' : ' (기대 ' + order[at] + ')'} 붙듦 ${(log.match(/held (slide|drag)/g) || []).length} 늦음 ${(log.match(/held-late/g) || []).length} 웹 ${(log.match(/deck not ready/g) || []).length}`);
  }
  console.log(`COLDLAND 틀림 ${bad}/${N}`); process.exit(bad ? 1 : 0);
})().catch(e => { console.error(e); process.exit(2); });
