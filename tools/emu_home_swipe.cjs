// 홈 좌우 넘김 시험(에뮬레이터 전용, 차 설정 쓰기 없음).
//  --shots : 천천히 밀면서 화면을 연속으로 찍어, 넘기는 동안·멈춘 직후·확정 뒤 그림이 같은지(사진이 갑자기 튀어나오는지) 본다.
//            액자 사진을 시험 사진(--photo 파일의 data URL)으로 바꾸고 끝나면 원래 설정으로 되돌린다.
//  --soak N: 홈↔대기화면↔앱 목록을 여러 속도로 N바퀴 넘기며 프레임 간격·오류·메모리·죽음을 센다.
// --soak 에 --load 16 을 붙이면 화면이 바쁠 때의 놓침을 본다. --mix N --seed S [--popups --lab --slow], --early, --tap, --navi N
//  --nudge : 대기 화면·앱 목록에서 살짝 밀다 만 뒤 홈으로 가면 홈 카드가 화면 안에 있는지 본다(1.0.229~, 빈 홈 버그).
//  --fresh : 대기 화면·앱 목록에 있을 때 곡·표지가 바뀐 뒤 홈으로 넘기면 도착 순간 새 내용이 보이는지 본다(1.0.216~).
// 사용: K8_EMU_SERIAL=emulator-5584 K8_EMU_CDP_PORT=9344 node tools/emu_home_swipe.cjs [--apk <apk>] [--photo <txt>] [--shots] [--soak 5] [--out <폴더>]
'use strict';
const fs = require('fs');
const path = require('path');
const cp = require('child_process');
const ROOT = path.resolve(__dirname, '..');
const SDK = process.env.ANDROID_SDK_ROOT || path.join(process.env.USERPROFILE || process.env.HOME, '.local', 'share', 'android-sdk');
const ADB = path.join(SDK, 'platform-tools', process.platform === 'win32' ? 'adb.exe' : 'adb');
const SERIAL = process.env.K8_EMU_SERIAL || 'emulator-5580';
const PORT = Number(process.env.K8_EMU_CDP_PORT || 9333);
if (!/^emulator-/.test(SERIAL)) { console.error('에뮬레이터에서만 돌린다'); process.exit(2); }
process.env.K8_CDP_PORT = String(PORT);
if (!process.env.K8_PLAYWRIGHT && process.env.LOCALAPPDATA) {
  process.env.K8_PLAYWRIGHT = path.join(process.env.LOCALAPPDATA, 'k8-tools', 'pw', 'node_modules', 'playwright-core');
}
const { evaluate } = require('./car_cdp.cjs');
const args = process.argv.slice(2);
const has = n => args.includes(n);
const opt = (n, d) => { const i = args.indexOf(n); return i >= 0 && i + 1 < args.length ? args[i + 1] : d; };
const PKG = 'io.github.k8home';
const out = path.resolve(ROOT, opt('--out', path.join('private', 'emu', 'swipe-' + Date.now())));
fs.mkdirSync(out, { recursive: true });
const sleep = ms => new Promise(ok => setTimeout(ok, ms));
const adb = (a, enc) => {
  const r = cp.spawnSync(ADB, ['-s', SERIAL, ...a], { encoding: enc === undefined ? 'utf8' : enc, timeout: 60000, maxBuffer: 1 << 28 });
  if (enc === null) return r.stdout;
  return ((r.stdout || '') + (r.stderr || '')).replace(/\r/g, '').split('\n').filter(l => !/libdvm/.test(l)).join('\n').trim();
};
const sh = c => adb(['shell', c]);
const JS_ERR = '(function(){if(!window.__emuErr){window.__emuErr=[];window.addEventListener("error",function(e){window.__emuErr.push(String(e.message)+" @"+e.lineno);});}return 1;})()';

async function start() {
  sh('am force-stop ' + PKG);
  sh('logcat -c; setprop debug.hwui.profile true');
  sh('am start -n ' + PKG + '/.HomeActivity');
  let pid = '';
  for (let i = 0; i < 30 && !pid; i++) {
    await sleep(700);
    const m = /webview_devtools_remote_(\d+)/.exec(sh('cat /proc/net/unix'));
    if (m) pid = m[1];
  }
  if (!pid) throw new Error('테마 WebView 없음');
  adb(['forward', 'tcp:' + PORT, 'localabstract:webview_devtools_remote_' + pid]);
  // 넘김용 그림을 다 찍을 때까지 기다린다.
  for (let i = 0; i < 40; i++) {
    await sleep(500);
    if (/prewarmDone/.test(sh('logcat -d -s K8Perf:I'))) break;
  }
  await evaluate(JS_ERR);
  return pid;
}
const swipe = (dir, ms, y) => `input swipe ${dir > 0 ? '560' : '1360'} ${y || 330} ${dir > 0 ? '1360' : '560'} ${y || 330} ${ms}`;
// 넘기는 중 화면 이름은 쪽 표시로 읽는다
const page = () => evaluate('(function(){var p=document.querySelector(".home-pager [aria-current=\\"true\\"]");return p?p.getAttribute("data-page"):"";})()');

function pull(name) {
  const dirp = path.join(out, name);
  fs.mkdirSync(dirp, { recursive: true });
  // adb pull 은 한글 경로에 못 쓰므로 임시 폴더로 받아 옮긴다.
  const tmp = fs.mkdtempSync(path.join(require('os').tmpdir(), 'k8sw-'));
  for (const f of sh('ls /data/local/tmp').split(/\s+/).filter(v => /^sw_\d+$/.test(v))) {
    adb(['pull', '/data/local/tmp/' + f, path.join(tmp, f)]);
    fs.copyFileSync(path.join(tmp, f), path.join(dirp, f + '.raw'));
    fs.unlinkSync(path.join(tmp, f));
  }
  fs.rmdirSync(tmp);
}

async function shots(name, dir, ms, n) {
  sh('rm -f /data/local/tmp/sw_*');
  sh(`(${swipe(dir, ms)}) & i=10; while [ $i -lt ${10 + n} ]; do screencap /data/local/tmp/sw_$i; i=$((i+1)); done; wait`);
  await sleep(1200);
  sh('screencap /data/local/tmp/sw_99');
  pull(name);
  sh('rm -f /data/local/tmp/sw_*');
  console.log(name + ': 도착=' + await page());
}

// --early : 켠 지 얼마 안 돼(그림 준비 전) 내비로 가거나 화면을 누른 뒤에도 넘김이 부드러운 방식으로 되는지 본다.
async function early() {
  const L = 'am start -n ' + PKG + '/com.android.launcher3.view.Launcher >/dev/null 2>&1';
  const N = 'am start -n ' + PKG + '/.EmuNaviActivity >/dev/null 2>&1';
  let ok = 0, n = 0;
  for (const [name, act] of [['1초 뒤 내비', `sleep 1; ${N}; sleep 2; ${L}`], ['2초 뒤 내비', `sleep 2; ${N}; sleep 2; ${L}`], ['3초 뒤 내비', `sleep 3; ${N}; sleep 2; ${L}`],
    ['4초 뒤 내비', `sleep 4; ${N}; sleep 2; ${L}`], ['2·3초에 누르기', `sleep 2; input tap 960 400; sleep 1; input tap 960 400; sleep 1; ${L}`]]) {
    sh(`am force-stop ${PKG}; logcat -c; ${L}; ${act}; sleep 5; ${swipe(-1, 120)}; sleep 1.6`);
    const m = /swipe to=apps1.*/.exec(sh('logcat -d -s K8Perf:I'));
    n++; if (m) ok++;
    console.log(`  ${name}: ${m ? m[0] : '느린 웹 방식으로 넘어감'}`);
  }
  console.log(`EARLY ${ok}/${n}`);
  return ok === n;
}

(async () => {
  const apk = opt('--apk', '');
  if (apk) {
    adb(['push', apk, '/data/local/tmp/k8home.apk']);
    console.log('설치: ' + sh('pm install -r -d /data/local/tmp/k8home.apk; rm /data/local/tmp/k8home.apk').split('\n').pop());
  }
  if (has('--early')) process.exit(await early() ? 0 : 1);
  const PREF = '/data/data/' + PKG + '/shared_prefs/shortcuts.xml';
  const photo = opt('--photo', '');
  let restore = null;
  if (photo) {
    sh('am force-stop ' + PKG);
    const old = sh(`cat ${PREF} 2>/dev/null`);
    const uid = (/u0_a\d+/.exec(sh('ls -l /data/data/' + PKG + '/shared_prefs/')) || ['root'])[0];
    const put = xml => {
      const f = path.join(out, 'shortcuts.xml');
      fs.writeFileSync(f, xml);
      adb(['push', f, PREF]);
      sh(`chown ${uid}.${uid} ${PREF}; chmod 660 ${PREF}`);
      fs.unlinkSync(f);
    };
    const entry = '<string name="photo-standby">' + fs.readFileSync(photo, 'utf8').trim() + '</string>';
    const base = /<map/.test(old) ? old.replace(/<string name="photo-standby">[\s\S]*?<\/string>/, '').replace(/<map\s*\/>/, '<map></map>')
      : "<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map></map>";
    put(base.replace('</map>', entry + '</map>'));
    restore = () => { sh('am force-stop ' + PKG); if (/<map/.test(old)) put(old + '\n'); else sh('rm ' + PREF); };
  }
  let bad = 0;
  try {
    const pid = await start();
    const season = opt('--season', '');
    if (season) {
      sh('logcat -c');
      await evaluate('K8Home.setSeasonTheme(' + JSON.stringify(season) + '),1');
      for (let i = 0; i < 30 && !/prewarmDone/.test(sh('logcat -d -s K8Perf:I')); i++) await sleep(400);
    }
    if (has('--chain')) {
      // 멈추기 전에 이어서 민다: 앱2 → 앱1 → 홈 → 대기 화면, 다시 끝까지
      await evaluate('K8Home.showPage("apps2"),1'); await sleep(1200);
      for (const [name, dir, want] of [['5-연속-대기화면까지', 1, 'standby'], ['6-연속-앱목록까지', -1, 'apps2']]) {
        const one = swipe(dir, 120);
        sh('rm -f /data/local/tmp/sw_*');
        sh(`(${one}; ${one}; ${one}) & i=10; while [ $i -lt 40 ]; do screencap /data/local/tmp/sw_$i; i=$((i+1)); done; wait`);
        await sleep(1200);
        sh('screencap /data/local/tmp/sw_99');
        pull(name);
        const now = await page();
        if (now !== want) bad = 1;
        console.log(name + ': 기대=' + want + ' 도착=' + now);
      }
    }
    // --navi N : 홈 → 가짜 내비 → 홈을 N번 오가며 내비 안에서 지도를 좌우로 끈다.
    const navi = Number(opt('--navi', '0'));
    if (navi) {
      let lostN = 0;
      const back = [];
      for (let r = 0; r < navi; r++) {
        sh('am startservice -n ' + PKG + '/.NavBarService -a ' + PKG + '.action.OPENED_MAP; am start -n ' + PKG + '/.EmuNaviActivity');
        await sleep(900);
        sh('input swipe 700 300 1300 300 150; input swipe 1300 300 700 300 400; input swipe 1300 300 700 300 80');
        const t0 = Date.now();
        sh('am start -n ' + PKG + '/.HomeActivity');
        let ok = false;
        for (let i = 0; i < 20 && !ok; i++) { ok = /HomeActivity/.test(sh('dumpsys window windows | grep mCurrentFocus')); if (!ok) await sleep(60); }
        back.push(Date.now() - t0);
        // 돌아오자마자 미는 손길이 먹는지
        const dir = r % 2 ? -1 : 1, want = r % 2 ? 'apps1' : 'standby';
        sh(swipe(dir, 150)); await sleep(900);
        const now = await page();
        if (now !== want) {
          const seen = sh('logcat -d -v time -s K8Perf:I').split('\n').slice(-7).map(l => l.slice(6, 170)).join('\n     ');
          await sleep(1500);
          const later = await page();   // 늦게라도 넘어갔으면 놓친 것이 아니라 느린 것이다
          lostN++; console.log(`  내비 #${r} 기대=${want} 실제=${now} 1.5초 뒤=${later}\n     ${seen}`);
        }
        await sleep(700);   // 쪽 표시는 도착 전에 먼저 바뀐다. 그때 보낸 '홈으로'는 무시돼 다음 바퀴 출발이 어긋난다
        await evaluate('K8Home.showPage("home"),1'); await sleep(900);
      }
      back.sort((a, b) => a - b);
      const log = sh('logcat -d -v brief');
      const err = await evaluate('window.__emuErr');
      const crash = (log.match(/FATAL EXCEPTION|ANR in io\.github\.k8home/g) || []).length;
      const alive = sh('ps').split('\n').some(l => l.trim().endsWith(PKG) && l.trim().split(/\s+/)[1] === pid);
      console.log('NAVI ' + JSON.stringify({ rounds: navi, lost: lostN, backMs: [back[0], back[back.length >> 1], back[back.length - 1]], jsErr: err, crash, alive }));
      if (lostN || crash || !alive || err.length) bad = 1;
    }
    // --mix N : 밀기·점 누르기·내비 왕복·홈 키를 쉬지 않고 섞는다(홈에서 뒤로 키는 테마가 닫히는 원래 동작이라 뺀다). 묶음마다 덮개가 남았는지, 화면이 살아 있는지 본다.
    const mix = Number(opt('--mix', '0'));
    if (mix) {
      let seed = Number(opt('--seed', '7'));
      const rnd = n => { seed = (seed * 1103515245 + 12345) & 0x7fffffff; return (seed >> 8) % n; };
      let stuck = 0, dead = 0, crashes = 0, webWay = 0;
      const seen = [], at = {};
      // --popups : 통화 배너·라디오 알림·지도 분할 칸(+ --lab 이면 분할 모듈 시험 앱의 에르고·공기청정)을 밀기와 겹친다.
      const CALL = 'am broadcast -a com.hkmc.carplay.call.widgetupdate --ei phone_call_direction 2 --es phone_call_name Kim --ei phone_call_state ';
      const SPLIT = 'am startservice -n ' + PKG + '/.NavBarService -a ' + PKG + '.action.EMU_SPLIT --es op ';
      const pops = !has('--popups') ? [] : [
        CALL + '2', CALL + '3',
        "am broadcast -a com.hkmc.radio.widgetupdate --es radio_mode FM --ef frq_total 91.9 --es broad_name 'MBC' --ez radio_sound_off false",
        'am startservice -n ' + PKG + '/.NavBarService -a ' + PKG + '.action.EMU_MEDIA --es stock com.hkmc.dipoaudio.widgetupdate --es title T' + '$RANDOM' + ' --es artist A',
        SPLIT + 'open', SPLIT + 'close',
      ].concat(has('--lab') ? ["am broadcast -a io.github.k8lab.CMD -n io.github.k8lab/k8lab.Cmd --es c 'osd ergo 1 900 0'",
        "am broadcast -a io.github.k8lab.CMD -n io.github.k8lab/k8lab.Cmd --es c 'osd air 1 900 0'"] : []);
      for (let r = 0; r < mix; r++) {
        const acts = [];
        for (let k = 0; k < 5; k++) {
          const c = rnd(6);
          if (c < 3) acts.push(swipe(rnd(2) ? 1 : -1, [60, 120, 250, 500][rnd(4)]));
          else if (c === 3) acts.push('am start -n ' + PKG + '/.EmuNaviActivity >/dev/null 2>&1; sleep 0.' + rnd(8) + '; input swipe 1300 300 700 300 120; am start -n ' + PKG + '/com.android.launcher3.view.Launcher >/dev/null 2>&1');
          else if (c === 4) acts.push('input tap ' + [895, 939, 985, 1025][rnd(4)] + ' 708');
          else acts.push('am start -n ' + PKG + '/com.android.launcher3.view.Launcher >/dev/null 2>&1');
          if (rnd(3) === 0) acts.push('sleep 0.' + (1 + rnd(4)));
          if (pops.length && rnd(2)) acts.push(pops[rnd(pops.length)] + ' >/dev/null 2>&1');
        }
        const cmd = acts.map(a => '{ ' + a + '; }').join(rnd(2) ? '; ' : ' & ') + '; wait';
        sh(cmd + '; sleep 1; am start -n ' + PKG + '/com.android.launcher3.view.Launcher >/dev/null 2>&1');
        if (pops.length) sh(CALL + '3 >/dev/null; ' + SPLIT + 'close >/dev/null');
        await sleep(1500);
        const covers = () => sh('dumpsys window windows').split(/(?=  Window #)/).filter(v => /K8HomeSwipe/.test(v.split('\n')[0]) && /mViewVisibility=0x0 /.test(v)).length;
        let shown = covers();
        for (let i = 0; i < 6 && shown; i++) { await sleep(500); shown = covers(); }   // 다음 넘김용 그림을 찍는 동안은 잠깐 켜져 있다
        const perf = sh('logcat -d -s K8Perf:I');
        for (const l of perf.match(/swipe to=.*/g) || []) seen.push(+(/maxMs=([\d.]+)/.exec(l)[1]));
        webWay += (perf.match(/deck not ready/g) || []).length;   // 그림이 없어 느린 웹 방식으로 빠진 손짓
        crashes += (sh('logcat -d -v brief').match(/FATAL EXCEPTION|ANR in io\.github\.k8home/g) || []).length;
        if (has('--slow')) {
          const L = (sh('logcat -d -v time -s K8Perf:I').match(/(SLOW|STACK|deck not ready|swipe to=).*/g) || []);
          fs.appendFileSync(path.join(out, 'slow.txt'), `#${r} ${cmd}\n` + L.join('\n') + '\n');
        }
        sh('logcat -c');
        const p = await page() || await evaluate('(function(){var s=document.querySelector(".shell");return s?"다른 화면:"+(s.getAttribute("data-page")||s.className).slice(0,60):"";})()');
        if (shown) { stuck++; console.log(`  #${r} 덮개가 남음(${p}): ${cmd}`); }
        at[p] = (at[p] || 0) + 1;
        if (!p) dead++;
        if (!/^(home|standby|apps\d)$/.test(p)) { await evaluate('K8Home.showPage("home"),1'); await sleep(500); }
      }
      const err = await evaluate('window.__emuErr') || ['웹 화면이 새로 만들어짐'];
      seen.sort((x, y) => x - y);
      console.log('MIX ' + JSON.stringify({ rounds: mix, stuck, unknown: dead, landed: at, swipes: seen.length, webWay, medianMax: seen[seen.length >> 1], worst: seen[seen.length - 1], jsErr: err, crash: crashes }));
      if (stuck || dead || crashes || err.length) bad = 1;
    }
    // --tap : 쪽 표시(점)를 눌러 넘길 때를 연속으로 찍고, 화면 스레드가 그린 간격을 잰다.
    if (has('--tap')) {
      for (const [name, to] of [['t1-점-대기화면', 'standby'], ['t2-점-홈', 'home'], ['t3-점-앱2', 'apps2'], ['t4-점-홈', 'home']]) {
        sh('rm -f /data/local/tmp/sw_*');
        const cap = cp.spawn(ADB, ['-s', SERIAL, 'shell', 'i=10; while [ $i -lt 26 ]; do screencap /data/local/tmp/sw_$i; i=$((i+1)); done']);
        const done = new Promise(ok => cap.on('close', ok));
        await sleep(150);
        await evaluate(`(function(){var a=window.__gap=[],l=0,e=Date.now()+900;(function f(){var n=Date.now();if(l)a.push(n-l);l=n;if(n<e)requestAnimationFrame(f);})();document.querySelector('.home-pager [data-page="${to}"]').click();return 1;})()`);
        await done; await sleep(900);
        sh('screencap /data/local/tmp/sw_99');
        pull(name);
        const now = await page();
        const gap = await evaluate('window.__gap');
        if (now !== to) bad = 1;
        console.log(`${name}: 도착=${now} 웹 화면 간격 최대 ${Math.max(0, ...gap)}ms, ${gap.length}장`);
      }
      console.log((sh('logcat -d -s K8Perf:I').match(/swipe to=.*/g) || []).slice(-4).join('\n'));
    }
    if (has('--nudge')) {
      // 쪽 표시와 hidden 만 보면 정상인데 홈이 한 화면 옆에 밀려나 있던 적이 있다 → 실제 자리를 잰다.
      const where = () => evaluate('(function(){var h=document.getElementById("view-home"),r=h.getBoundingClientRect(),d=document.querySelector(".home-pager [aria-current=\\"true\\"]");return {dot:d&&d.getAttribute("data-page"),hidden:h.hidden,left:Math.round(r.left),w:Math.round(r.width)};})()');
      let n = 0, blank = 0;
      for (const [from, dxs, dys] of [['standby', [14, 18, 24], [0, 14, 30]], ['apps1', [18, 24], [0]]]) {
        for (const dx of dxs) for (const dy of dys) {
          await evaluate('K8Home.showPage("' + from + '"),1'); await sleep(900);
          const s = from === 'standby' ? -1 : 1;
          sh(`input swipe 960 330 ${960 + s * dx} ${330 + dy} 350`); await sleep(700);
          sh(swipe(s, 150)); await sleep(1900);
          const e = await where();
          n++;
          if (e.dot !== 'home' || e.hidden || Math.abs(e.left) > 80 || !e.w) { blank++; console.log(`  빈 홈: ${from} ${dx},${dy} ${JSON.stringify(e)}`); }
        }
      }
      console.log(`NUDGE 빈 홈 ${blank}/${n}`);
      if (blank) bad = 1;
    }
    if (has('--fresh')) {
      // 표지를 단색으로 바꿔, 도착한 장(지도 카드 아래 글자 자리가 마지막 모습과 같은 장)의 표지 색을 본다.
      const px = (b, x, y) => { const o = 12 + (y * 1920 + x) * 4; return [b[o], b[o + 1], b[o + 2]]; };
      const near = (a, b, d) => a.every((v, i) => Math.abs(v - b[i]) <= d);
      for (const [name, pg, dir, color, rgb] of [['f1-대기화면', 'standby', -1, '#e02020', [224, 32, 32]], ['f2-앱목록', 'apps1', 1, '#2040ff', [32, 64, 255]], ['f3-대기화면', 'standby', -1, '#20c040', [32, 192, 64]]]) {
        await evaluate('K8Home.showPage("' + pg + '"),1'); await sleep(4500);
        sh('am startservice -n ' + PKG + '/.NavBarService -a ' + PKG + '.action.EMU_MEDIA --es stock com.hkmc.dipoaudio.widgetupdate --es title ' + pg + Date.now() % 1000 + ' --es artist A');
        await evaluate('(function(){var c=document.createElement("canvas");c.width=c.height=300;var x=c.getContext("2d");x.fillStyle="' + color + '";x.fillRect(0,0,300,300);K8Home.coverArtChanged(c.toDataURL("image/png"));return 1;})()');
        await sleep(3500);
        await shots(name, dir, 200, 14);
        const read = i => fs.readFileSync(path.join(out, name, 'sw_' + i + '.raw'));
        const end = read(99);
        let land = 0, old = 0;
        for (let i = 10; i < 24; i++) {
          const b = read(i);
          let same = true;
          for (let x = 60; x < 140 && same; x += 3) for (let y = 495; y < 535 && same; y += 4) same = near(px(b, x, y), px(end, x, y), 40);
          if (!same) continue;
          land++;
          if (!near(px(b, 1150, 280), rgb, 30)) old++;
        }
        console.log(`${name}: 도착한 장 ${land}, 옛 표지 ${old}, 마지막 표지 ${px(end, 1150, 280)}`);
        if (!land || old || !near(px(end, 1150, 280), rgb, 30)) bad = 1;
      }
    }
    if (has('--shots')) {
      await shots('1-홈에서-대기화면', 1, 1600, 16);
      await shots('2-대기화면에서-홈', -1, 1600, 16);
      await shots('3-홈에서-앱목록', -1, 1600, 16);
      await shots('4-앱목록에서-홈', 1, 1600, 16);
    }
    const rounds = Number(opt('--soak', '0'));
    if (rounds) {
      const mem = () => Number((/TOTAL\s+(\d+)/.exec(sh('dumpsys meminfo ' + PKG)) || [, 0])[1]);
      const m0 = mem();
      const gaps = [];      // 한 장 그리는 데 든 시간
      let lost = 0, late = 0, moves = 0;
      // --load N : 바쁜 일을 N개 돌려 화면을 느리게 만든다. 손짓이 '댐 → 뗌'만 한꺼번에 오는 상황이 자주 생긴다(1.0.213 은 16개에서 72번 중 6번 놓침).
      const busy = [];
      for (let i = 0; i < Number(opt('--load', '0')); i++) busy.push(cp.spawn(ADB, ['-s', SERIAL, 'shell', 'while true; do :; done']));
      if (busy.length) process.on('exit', () => busy.forEach(b => b.kill()));
      for (let r = 0; r < rounds; r++) {
        for (const [dir, want] of [[1, 'standby'], [-1, 'home'], [-1, 'apps1'], [-1, 'apps2'], [1, 'apps1'], [1, 'home']]) {
          const ms = [80, 160, 300, 600][(moves++) % 4];
          sh('dumpsys gfxinfo ' + PKG + ' >/dev/null');
          sh(swipe(dir, ms, [200, 330, 460][moves % 3]) + '; sleep 1');
          const g = sh('dumpsys gfxinfo ' + PKG);
          let mine = false;
          for (const l of g.split('\n')) {
            const m = /^\s*([\d.]+)\s+([\d.]+)\s+([\d.]+)\s*$/.exec(l);
            if (m) { if (mine) gaps.push(+m[1] + +m[2] + +m[3]); }
            else if (/ViewRootImpl|\/android\.view/.test(l)) mine = /K8HomeSwipe/.test(l);
          }
          let now = await page();
          // 바쁘면 웹이 1초 넘게 뒤따라온다(그동안 덮개엔 이미 새 쪽이 보인다) → 4초까지 기다려 '늦음'과 '안 넘어감'을 가른다.
          for (let k = 0; k < 8 && now !== want; k++) { await sleep(500); now = await page(); if (now === want) late++; }
          if (now !== want) { lost++; console.log(`  #${r} ${ms}ms 기대=${want} 실제=${now}`); await evaluate('K8Home.showPage(' + JSON.stringify(want) + '),1'); await sleep(900); }
        }
      }
      gaps.sort((a, b) => a - b);
      const at = (arr, p) => arr.length ? +arr[Math.min(arr.length - 1, Math.floor(arr.length * p))].toFixed(1) : 0;
      const q = p => at(gaps, p);
      const log = sh('logcat -d -v brief');
      // 앱이 남기는 '손을 뗀 뒤 그린 간격'(1.0.212~)
      const sw = (log.match(/swipe to=\S+ frames=.*/g) || []).map(l => ({ avg: +(/avgMs=([\d.]+)/.exec(l)[1]), max: +(/maxMs=([\d.]+)/.exec(l)[1]), drop: +(/drop=(\d+)/.exec(l)[1]) }));
      const settle = { n: sw.length, avg: at(sw.map(v => v.avg).sort((a, b) => a - b), .5), max: Math.max(0, ...sw.map(v => v.max)), drop: sw.reduce((a, v) => a + v.drop, 0) };
      const err = await evaluate('window.__emuErr');
      const crash = (log.match(/FATAL EXCEPTION|ANR in io\.github\.k8home/g) || []).length;
      const alive = sh('ps').split('\n').some(l => l.trim().endsWith(PKG) && l.trim().split(/\s+/)[1] === pid);
      console.log('SWIPE_SOAK ' + JSON.stringify({ moves, lost, late, drawn: gaps.length, p50: q(.5), p95: q(.95), max: q(1), over16: gaps.filter(v => v > 16.7).length, settle, pssKb: [m0, mem()], jsErr: err, crash, alive }));
      if (lost || crash || !alive || err.length) bad = 1;
    }
  } finally { if (restore) restore(); }
  process.exit(bad);
})().catch(e => { console.error('SWIPE_FAIL', e && e.stack || e); process.exit(1); });
