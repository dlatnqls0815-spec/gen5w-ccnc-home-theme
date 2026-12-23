// ccNC 테마 설정(화면구성) 화면의 모든 버튼을 에뮬레이터에서 실제 손가락(adb input tap)으로 하나씩 눌러,
// 눌렀을 때 무엇이라도 바뀌는지(화면 내용·저장값·알림·자바 동작 요청·다른 화면 열림) 확인한다.
// "누르는 모양인데 아무 일도 안 일어나는 단추(가짜 버튼)"를 찾는 용도. 차(순정 화면)가 없어 열리는 순정 화면 자체는 확인 못 한다.
// 사용: node tools/emu_settings_buttons.cjs [--apk <APK>] [--tabs theme,buttons,...]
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
const apk = opt('--apk');
const stamp = new Date().toISOString().replace(/[-:]/g, '').replace('T', '-').slice(0, 15);
const out = path.join(ROOT, 'private', 'emu', 'slbtn-' + stamp);
fs.mkdirSync(out, { recursive: true });
const TABS = (opt('--tabs') || 'theme,frame,split,buttons,navbar,media,profile,advanced,home,standby,trip').split(',');

const sleep = ms => new Promise(ok => setTimeout(ok, ms));
function adb(...a) {
  const r = cp.spawnSync(ADB, ['-s', SERIAL, ...a], { encoding: 'utf8' });
  return ((r.stdout || '') + (r.stderr || '')).replace(/\r/g, '').trim();
}
const sh = c => adb('shell', c);
const topActivity = () => (/mFocusedActivity.*? ([\w.]+\/[\w.$]+)/.exec(sh('dumpsys activity activities | grep mFocusedActivity')) || [])[1] || '';

async function connect() {
  let pid = '';
  for (let i = 0; i < 30 && !pid; i++) {
    const m = /webview_devtools_remote_(\d+)/.exec(sh('cat /proc/net/unix'));
    if (m) pid = m[1]; else await sleep(1000);
  }
  if (!pid) throw new Error('WebView 디버그 소켓 없음');
  cp.spawnSync(ADB, ['-s', SERIAL, 'forward', '--remove', 'tcp:' + CDP_PORT]);
  cp.spawnSync(ADB, ['-s', SERIAL, 'forward', 'tcp:' + CDP_PORT, 'localabstract:webview_devtools_remote_' + pid]);
  await sleep(1500);
  // 자바로 가는 동작 요청을 기록한다(원래 동작은 그대로). 자바 연결 객체는 for-in 으로 이름이 안 나와서
  // index.html 이 쓰는 함수 이름을 직접 모아 감싼다.
  const html = fs.readFileSync(path.join(ROOT, 'assets', 'index.html'), 'utf8');
  const names = Array.from(new Set((html.match(/K8Host\.[A-Za-z0-9_]+/g) || []).map(s => s.slice(7))));
  await evaluate('(function(names){var r=window.K8Host;if(!r||r.__wrapped)return 0;window.__acts=[];var w={__wrapped:1};' +
    'names.forEach(function(k){var f=r[k];if(typeof f!=="function")return;w[k]=function(){if(!/^(saveDisplay|dayNight|touchBeep|requestTrip|updateBounds|updateSplitBounds|setMap|captureMap|revealMap|mediaHubStatus|refreshQuick)/.test(k))window.__acts.push(k+(arguments.length?":"+arguments[0]:""));return f.apply(r,arguments);};});' +
    'window.K8Host=w;return 1})(' + JSON.stringify(names) + ')');
}

async function launch() {
  if (apk) {
    adb('push', apk, '/data/local/tmp/k8home.apk');
    console.log('설치: ' + sh('pm install -r /data/local/tmp/k8home.apk').split('\n').pop());
  }
  sh('am force-stop io.github.k8home');
  sh('am start -n io.github.k8home/.HomeActivity');
  await sleep(5000);
  await connect();
}

// 홈은 HomeActivity 또는 런처 별칭(com.android.launcher3.view.Launcher) 이름으로 보인다.
const THEME = /io\.github\.k8home\/(\.HomeActivity|io\.github\.k8home\.HomeActivity|com\.android\.launcher3\.view\.Launcher)/;
async function backToTheme() {
  if (!THEME.test(topActivity())) {
    sh('input keyevent 4'); await sleep(1500);
    if (!THEME.test(topActivity())) { sh('am start -n io.github.k8home/.HomeActivity'); await sleep(2500); }
  }
  try { await evaluate('1', 3000); } catch (e) { await connect(); }
  try { if (!(await evaluate('window.__acts?1:0', 3000))) await connect(); } catch (e) { await connect(); }
}

const openTab = tab => evaluate('(function(){K8Home.showPage("screenlayout");var t=document.querySelector("[data-sl-tab=' + tab + ']");t.click();return 1})()');

// 눌러 볼 후보: 패널 안 버튼·입력·눌리는 것처럼 보이는 줄(div.detail-settings-row 등)과 오른쪽 미리보기.
const LIST_JS = `(function(){
  var p=document.getElementById('sl-panel-content'), out=[], seen=[];
  var nodes=p.querySelectorAll('button,input,select,[role],.detail-settings-row,.sl-row-link,.sl-check-row,.standby-option,output');
  var extra=[document.getElementById('sl-preview-canvas')];
  var all=Array.prototype.slice.call(nodes).concat(extra);
  for(var i=0;i<all.length;i++){var n=all[i];if(!n)continue;var r=n.getBoundingClientRect();
    if(r.width<4||r.height<4)continue;var cs=getComputedStyle(n);if(cs.visibility==='hidden'||cs.display==='none')continue;
    var x=r.left+r.width/2,y=r.top+r.height/2;
    if(n.tagName==='DIV'&&n.querySelector('button,input')){ // 줄 안에 진짜 단추가 있으면 단추가 없는 왼쪽 글자 쪽을 누른다
      var s=n.querySelector('span'); if(!s)continue; var sr=s.getBoundingClientRect(); x=sr.left+Math.min(sr.width/2,40); y=sr.top+sr.height/2; }
    if(n.tagName==='OUTPUT'&&n.parentNode.tagName==='BUTTON')continue;
    var hit=document.elementFromPoint(x,y);
    var label=(n.getAttribute('aria-label')||n.textContent||n.id||n.className||n.tagName).replace(/\\s+/g,' ').trim().slice(0,40);
    var key=n.tagName+'|'+label+'|'+Math.round(x)+','+Math.round(y); if(seen.indexOf(key)>=0)continue; seen.push(key);
    out.push({i:i,tag:n.tagName.toLowerCase(),cls:String(n.className||''),label:label,x:x,y:y,covered:hit&&hit!==n&&!n.contains(hit)?(hit.tagName+'.'+hit.className):''});
  }
  return out;})()`;

const SNAP_JS = `(function(){var p=document.getElementById('sl-panel-content');var n=document.querySelector('.notice,#notice,.toast');
  var c=document.getElementById('sl-preview-canvas');var ci='';try{ci=c.toDataURL().length+':'+c.toDataURL().slice(-60)}catch(e){}
  return {html:p.innerHTML.length+':'+p.innerHTML.replace(/\\s+/g,'').split('').reduce(function(h,ch){return (h*31+ch.charCodeAt(0))|0},0),
  page:document.body.getAttribute('data-page')||'', acts:(window.__acts||[]).length, actList:(window.__acts||[]).slice(-3),
  notice:Array.prototype.map.call(document.querySelectorAll('[class*=notice],[id*=notice],[class*=toast]'),function(e){return e.offsetHeight?e.textContent.trim().slice(0,40):''}).join('|'),
  canvas:ci, focus:document.activeElement&&document.activeElement.tagName, ss:document.getElementById('sl-panel-content').scrollTop}})()`;

(async () => {
  await launch();
  const dpr = await evaluate('window.devicePixelRatio||1.5');
  const report = [];
  for (const tab of TABS) {
    await backToTheme();
    await openTab(tab); await sleep(700);
    sh('screencap -p /data/local/tmp/s.png'); adb('pull', '/data/local/tmp/s.png', path.join(out, tab + '.png'));
    const list = await evaluate(LIST_JS);
    report.push('## ' + tab + ' (' + list.length + '개)');
    for (let k = 0; k < list.length; k++) {
      await backToTheme();
      await openTab(tab); await sleep(400);
      // 목록 밖(아래)에 있으면 가운데로 굴려 보이게 한 뒤 다시 위치를 잰다.
      await evaluate('(function(want){var p=document.getElementById("sl-panel-content");var all=p.querySelectorAll("button,input,select,[role],.detail-settings-row,.sl-row-link,.sl-check-row,.standby-option,output");' +
        'for(var i=0;i<all.length;i++){var n=all[i];var l=(n.getAttribute("aria-label")||n.textContent||n.id||n.className||n.tagName).replace(/\\s+/g," ").trim().slice(0,40);' +
        'if(l===want){var r=n.getBoundingClientRect(),pr=p.getBoundingClientRect();var mid=pr.top+Math.min(pr.height,410-pr.top)/2;if(r.top<pr.top||r.bottom>Math.min(pr.bottom,410))p.scrollTop+=r.top+r.height/2-mid;return p.scrollTop}}return -1})(' + JSON.stringify(list[k].label) + ')');
      await sleep(300);
      const now = await evaluate(LIST_JS);
      const c = now.find(e => e.label === list[k].label && e.tag === list[k].tag) || list[k];
      const st = await evaluate('(function(x,y){var n=document.elementFromPoint(x,y);while(n&&n.tagName!=="BUTTON"&&n.tagName!=="INPUT")n=n.parentNode;return n?(n.disabled?"disabled":(n.getAttribute("aria-pressed")==="true"||n.getAttribute("aria-checked")==="true"&&n.getAttribute("role")==="radio"?"selected":"")):""})(' + c.x + ',' + c.y + ')');
      const before = await evaluate(SNAP_JS);
      const act0 = topActivity();
      sh('input tap ' + Math.round(c.x * dpr) + ' ' + Math.round(c.y * dpr));
      await sleep(900);
      const act1 = topActivity();
      let after = null;
      try { after = await evaluate(SNAP_JS, 4000); } catch (e) { after = null; }
      const changes = [];
      if (act1 !== act0) changes.push('다른 화면 열림 ' + act1);
      if (after) {
        if (after.html !== before.html) changes.push('목록 바뀜');
        if (after.acts > before.acts) changes.push('자바 요청 ' + after.actList.slice(-(after.acts - before.acts)).join(','));
        if (after.notice && after.notice !== before.notice) changes.push('알림 "' + after.notice + '"');
        if (after.canvas !== before.canvas) changes.push('미리보기 바뀜');
        if (after.focus === 'INPUT' && before.focus !== 'INPUT') changes.push('입력칸 선택');
      }
      if (!changes.length && st) changes.push(st === 'disabled' ? '(꺼진 단추: 끝 칸)' : '(이미 선택됨)');
      const line = (changes.length ? 'OK  ' : '??  ') + c.tag + (c.cls ? '.' + c.cls.split(' ')[0] : '') + ' "' + c.label + '"' +
        (c.covered ? ' [가려짐: ' + c.covered + ']' : '') + ' → ' + (changes.join(' / ') || '아무 반응 없음');
      console.log(tab + ': ' + line);
      report.push(line);
      if (changes.length && after && after.html !== before.html) {   // 켜고 끄는 단추는 한 번 더 눌러 원래대로(목록만 바뀐 경우)
        // 일부러 되돌리지 않는다: 다음 후보 찾기는 위치가 아니라 이름으로 하므로 상관없다.
      }
    }
  }
  await backToTheme();
  fs.writeFileSync(path.join(out, '00-report.txt'), report.join('\n') + '\n', 'utf8');
  console.log('결과: ' + path.join(out, '00-report.txt'));
})().catch(e => { console.error(String(e && e.stack || e)); process.exitCode = 1; });
