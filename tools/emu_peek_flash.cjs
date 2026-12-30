// 뒤에서 다음 쪽을 미리 그리던 중에 멈추면(손 댐·시간 초과) 찍던 쪽이 번쩍 보이는지 본다(에뮬레이터 전용, 1.0.231~).
// 웹이 바쁜 차를 흉내 내 원래 쪽으로 되돌리는 일을 늦춘다. 사용: node tools/emu_peek_flash.cjs emulator-5584 9344 [늦춤 ms=900] [횟수=3] [theme]
// theme: 찍던 중에 낮밤이 또 바뀐 경우(덮개를 바로 걷던 길)
'use strict';
const cp = require('child_process'), os = require('os'), path = require('path');
const [, , S, P, D = '900', N = '3', MODE = ''] = process.argv;
if (!/^emulator-/.test(S || '')) { console.error('에뮬레이터에서만 돌린다'); process.exit(2); }
process.env.K8_CDP_PORT = P;
if (!process.env.K8_PLAYWRIGHT && process.env.LOCALAPPDATA) process.env.K8_PLAYWRIGHT = path.join(process.env.LOCALAPPDATA, 'k8-tools', 'pw', 'node_modules', 'playwright-core');
const { evaluate } = require('./car_cdp.cjs');
const ADB = path.join(process.env.ANDROID_SDK_ROOT || path.join(os.homedir(), '.local/share/android-sdk'), 'platform-tools', process.platform === 'win32' ? 'adb.exe' : 'adb');
const run = a => cp.spawnSync(ADB, ['-s', S, ...a], { maxBuffer: 1 << 26, timeout: 60000 }).stdout;
const sh = c => run(['shell', c]).toString();
const sleep = m => new Promise(o => setTimeout(o, m));
(async () => {
  const pid = /webview_devtools_remote_(\d+)/.exec(sh('cat /proc/net/unix'))[1];
  run(['forward', 'tcp:' + P, 'localabstract:webview_devtools_remote_' + pid]);
  // 홈을 찍을 때 '다 그렸다'는 소식을 버려 멈춘 채로 두고(시간 초과로 끝남), 되돌리기는 늦춘다.
  await evaluate('(function(){if(!window.__pk){window.__pk=K8Home.peekDeckPage;K8Home.peekDeckPage=function(p,s,q){if(s){if(p==="home")window.__pkHome=1;window.__pk.call(K8Home,p,s,p==="home"?-1:q);}'
    + 'else setTimeout(function(){window.__pk.call(K8Home,p,s,q);},' + Number(D) + ');};}return 1;})()');
  let bad = 0;
  for (let i = 0; i < Number(N); i++) {
    await evaluate('K8Home.showPage("standby"),1'); await sleep(2500);
    sh('logcat -c; rm -f /data/local/tmp/pf_*');
    const before = []; const keep = () => { sh('screencap /data/local/tmp/pf_b'); before.push(pull('/data/local/tmp/pf_b')); }; keep();   // 바뀌기 전 모습이 잠깐 더 있는 것은 괜찮다
    await evaluate("(K8Home.setSeasonTheme('citypop'),K8Home.setThemeLightMode('" + (i % 2 ? 'day' : 'night') + "'),1)");
    // 시간 초과(중단) 소식이 뜰 때까지 기다렸다가 2.2초를 이어 찍는다
    if (MODE === 'theme') {
      await evaluate('window.__pkHome=0,1');
      for (let k = 0; k < 60 && !(await evaluate('window.__pkHome||0')); k++) await sleep(50);
      keep();
      await evaluate("(K8Home.setThemeLightMode('" + (i % 2 ? 'night' : 'day') + "'),1)");
    }
    sh('i=0; while [ $i -lt 80 ]; do i=$((i+1)); case "$(logcat -d -s K8Perf:I)" in *abortPeek*) break;; esac; sleep 0.1; done; i=10; while [ $i -lt 40 ]; do screencap /data/local/tmp/pf_$i; i=$((i+1)); done');
    // 카드 자리(가운데 아래)가 마지막 모습과 크게 다르면 찍던 홈이 비친 것이다
    const shots = []; for (let k = 10; k < 40; k++) shots.push(pull('/data/local/tmp/pf_' + k));
    const last = shots[shots.length - 1], v = shots.map(s => Math.min(diff(s, last), ...before.map(b => diff(s, b))));
    const flash = v.filter(x => x > 15).length; if (flash) bad++;
    console.log((flash ? '실패 ' : '통과 ') + (i + 1) + '번째: 다른 화면이 비친 장 ' + flash + '/30', v.join(' '), (sh('logcat -d -s K8Perf:I').match(/abortPeek.*/) || [''])[0].trim());
  }
  await evaluate('(K8Home.peekDeckPage=window.__pk,window.__pk=null,K8Home.setSeasonTheme("none"),K8Home.setThemeLightMode("auto"),K8Home.showPage("home"),1)');
  sh('rm -f /data/local/tmp/pf_*');
  console.log(bad ? 'PEEK_FLASH_FAIL ' + bad : 'PEEK_FLASH_OK'); process.exit(bad ? 1 : 0);
})().catch(e => { console.error(e); process.exit(3); });
const fs = require('fs'), TMP = fs.mkdtempSync(path.join(os.tmpdir(), 'k8pf-'));
function pull(r) { const f = path.join(TMP, 'x'); run(['pull', r, f]); return fs.readFileSync(f); }
function diff(a, b) { let s = 0, n = 0; for (let y = 100; y < 640; y += 8) for (let x = 40; x < 1880; x += 8) { const o = 12 + (y * 1920 + x) * 4; if (Math.max(Math.abs(a[o] - b[o]), Math.abs(a[o + 1] - b[o + 1]), Math.abs(a[o + 2] - b[o + 2])) > 24) s++; n++; } return Math.round(s / n * 100); }
