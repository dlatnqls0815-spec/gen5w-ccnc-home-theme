// 차 없이 차와 같은 화면으로 확인하기: Android 4.4 에뮬레이터(WebView Chrome 30.0.0.0, 1920x720, 배율 1.5 = 웹 1280x480)
// 에 테마 APK 를 깔고 주요 화면을 차례로 띄워 screencap 으로 찍는다. PC Edge 흉내(c30_preview)로는 안 보이는
// Chrome 30 차이(버튼 flex, flex 안 % 높이, keep-all 등)를 잡는 용도. 차 기능(순정 내비·BT·도우미)은 없다.
//
// 준비(한 번): sdkmanager "emulator" "system-images;android-19;default;x86", AVD 이름 k8-ccnc(1920x720, density 240).
// 사용: node tools/emu_screens.cjs [--apk <k8home.apk>] [--out <폴더>] [--only home,qc,...] [--keep]
//   --apk 를 주면 깔고 다시 띄운다. 결과는 기본 private/emu/<시각>/ (커밋 안 함).
//   글꼴: 에뮬레이터에 차 글꼴이 없으면 private/vehicle/*/collect/A/system/fonts 를 /system 에 넣는다(-writable-system).
'use strict';
const fs = require('fs');
const path = require('path');
const cp = require('child_process');

const ROOT = path.resolve(__dirname, '..');
const SDK = process.env.ANDROID_SDK_ROOT || path.join(process.env.USERPROFILE || process.env.HOME, '.local', 'share', 'android-sdk');
const ADB = path.join(SDK, 'platform-tools', process.platform === 'win32' ? 'adb.exe' : 'adb');
const EMU = path.join(SDK, 'emulator', process.platform === 'win32' ? 'emulator.exe' : 'emulator');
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
const only = opt('--only') ? opt('--only').split(',') : null;
const stamp = new Date().toISOString().replace(/[-:]/g, '').replace('T', '-').slice(0, 15);
const out = opt('--out') || path.join(ROOT, 'private', 'emu', stamp);
fs.mkdirSync(out, { recursive: true });

const sleep = ms => new Promise(ok => setTimeout(ok, ms));
function adb(...a) {
  const r = cp.spawnSync(ADB, ['-s', SERIAL, ...a], { encoding: 'utf8' });
  return ((r.stdout || '') + (r.stderr || '')).replace(/\r/g, '').split('\n')
    .filter(l => !/text relocations/.test(l)).join('\n').trim();
}
function sh(cmd) { return adb('shell', cmd); }

async function ensureEmulator() {
  const list = cp.spawnSync(ADB, ['devices'], { encoding: 'utf8' }).stdout || '';
  if (!new RegExp(SERIAL + '\\s+device').test(list)) {
    console.log('에뮬레이터 켜는 중…');
    const child = cp.spawn(EMU, ['-avd', 'k8-ccnc', '-no-window', '-no-audio', '-no-boot-anim', '-no-snapshot',
      '-writable-system', '-gpu', 'swiftshader_indirect', '-port', '5580'], { detached: true, stdio: 'ignore' });
    child.unref();
  }
  // 글꼴을 넣느라 화면 시스템만 다시 켜면(stop/start) sys.boot_completed 가 비므로 패키지 관리자 응답도 본다.
  const ready = () => sh('getprop sys.boot_completed') === '1' || /^package:/m.test(sh('pm path android'));
  for (let i = 0; i < 120 && !ready(); i++) await sleep(2000);
  if (!ready()) throw new Error('에뮬레이터 부팅 안 됨');
  adb('root'); await sleep(1500);
  if (!/NanumGothic/.test(sh('ls /system/fonts'))) await installCarFonts();
}

async function installCarFonts() {
  // 1.0.142: 새 작업 폴더(워크트리)엔 private/vehicle 이 없다. 그때는 K8_CAR_VEHICLE_DIR 또는 글꼴 없이 진행한다.
  const base = process.env.K8_CAR_VEHICLE_DIR || path.join(ROOT, 'private', 'vehicle');
  if (!fs.existsSync(base)) { console.log('차 글꼴 사본 폴더가 없어 글꼴 없이 진행: ' + base); return; }
  const found = fs.readdirSync(base).map(d => path.join(base, d, 'collect', 'A', 'system'))
    .find(d => fs.existsSync(path.join(d, 'fonts', 'NanumGothic.ttf')));
  if (!found) { console.log('차 글꼴 사본이 없어 한글이 네모로 나올 수 있음(car_collect 로 받아 둘 것)'); return; }
  console.log('차 글꼴 넣는 중: ' + found);
  adb('remount');
  adb('push', path.join(found, 'fonts') + path.sep + '.', '/system/fonts/');
  for (const f of ['system_fonts.xml', 'fallback_fonts.xml']) adb('push', path.join(found, 'etc', f), '/system/etc/' + f);
  sh('chmod 644 /system/fonts/* /system/etc/system_fonts.xml /system/etc/fallback_fonts.xml');
  sh('setprop persist.sys.language ko; setprop persist.sys.country KR; setprop persist.sys.timezone Asia/Seoul; stop; start');
  for (let i = 0; i < 60; i++) { await sleep(2000); if (/package:/.test(sh('pm path android'))) break; }
  await sleep(8000);
}

async function launch() {
  if (apk) {
    adb('push', apk, '/data/local/tmp/k8home.apk');
    console.log('설치: ' + sh('pm install -r /data/local/tmp/k8home.apk').split('\n').pop());
  }
  sh('am force-stop io.github.k8home');
  sh('am start -n io.github.k8home/.HomeActivity');
  let pid = '';
  for (let i = 0; i < 30 && !pid; i++) {
    await sleep(1000);
    const m = /webview_devtools_remote_(\d+)/.exec(sh('cat /proc/net/unix'));
    if (m) pid = m[1];
  }
  if (!pid) throw new Error('테마 WebView 디버그 소켓 없음');
  cp.spawnSync(ADB, ['-s', SERIAL, 'forward', '--remove', 'tcp:' + CDP_PORT]);
  cp.spawnSync(ADB, ['-s', SERIAL, 'forward', 'tcp:' + CDP_PORT, 'localabstract:webview_devtools_remote_' + pid]);
  await sleep(4000);   // 첫 그리기·카드 준비
  await evaluate('(function(){window.__emuErr=[];window.addEventListener("error",function(e){window.__emuErr.push(String(e.message)+" @"+e.lineno);});return 1;})()');
  const info = await evaluate('({ua:navigator.userAgent.replace(/.*Chrome\\//,"Chrome/").split(" ")[0],w:innerWidth,h:innerHeight,legacy:document.documentElement.className})');
  console.log('WebView ' + JSON.stringify(info));
}

// 화면 이름 → 띄우는 JS(K8Home 공개 함수 위주). 값은 차처럼 비어 있을 수 있다(차 기능 없음).
const SPLIT_WEATHER = 'K8Home.showPage("settings");var sw=document.getElementById("split-widget");' +
  'if(sw.className.indexOf("is-closed")>=0)document.getElementById("split-toggle-btn").click();' +
  'for(var si=0;si<12&&document.getElementById("split-widget-title").textContent!=="날씨";si++)document.getElementById("split-next-widget").click();' +
  'K8Home.climateChanged(JSON.stringify({outside:3,unit:1}));';
const SCREENS = [
  ['home', 'K8Home.openHome()'],
  ['apps', 'K8Home.openHome(), K8Home.showPage("apps1")'],
  ['qc', 'K8Home.openHome(), document.getElementById("qc-settings-btn") && (document.getElementById("qc-drawer").hidden = false)', 900],
  ['qc-editor', 'document.getElementById("qc-drawer").hidden = false, document.getElementById("qc-settings-btn").click()', 900],
  ['mediahub', 'document.getElementById("qc-drawer").hidden = true, K8Home.openHome(), K8Home.setMediaSource("bt"), K8Home.openMediaHub()'],
  ['music-bt', 'K8Home.setMediaSource("bt"), K8Home.showPage("music")'],
  ['music-usb', 'K8Home.setMediaSource("usb"), K8Home.showPage("music")'],
  ['radio', 'K8Home.setMediaSource("fm"), K8Home.showPage("radio")'],
  ['settings', 'K8Home.showPage("settings")'],
  ['screenlayout', 'K8Home.showPage("screenlayout")'],
  ['screenlayout-home', 'K8Home.showPage("screenlayout");document.querySelector("[data-sl-tab=home]").click();'],
  ['screenlayout-trip', 'K8Home.showPage("screenlayout");document.querySelector("[data-sl-tab=trip]").click();'],
  ['screenlayout-clock', 'K8Home.showPage("screenlayout");document.querySelector("[data-sl-tab=standby]").click();document.querySelector("[data-standby-options=clock]").click();'],
  // 1.0.151: 메뉴를 6개로 묶은 뒤의 나머지 화면
  ['screenlayout-frame', 'K8Home.showPage("screenlayout");document.querySelector("[data-sl-tab=frame]").click();'],
  ['screenlayout-navbar', 'K8Home.showPage("screenlayout");document.querySelector("[data-sl-tab=navbar]").click();'],
  ['screenlayout-buttons', 'K8Home.showPage("screenlayout");document.querySelector("[data-sl-tab=buttons]").click();'],
  ['screenlayout-media', 'K8Home.showPage("screenlayout");document.querySelector("[data-sl-tab=media]").click();'],
  ['screenlayout-general', 'K8Home.showPage("screenlayout");document.querySelector("[data-sl-tab=profile]").click();'],
  ['screenlayout-advanced', 'K8Home.showPage("screenlayout");document.querySelector("[data-sl-tab=advanced]").click();document.getElementById("sl-panel-content").scrollTop=9999;'],
  ['screenlayout-split', 'K8Home.showPage("screenlayout");document.querySelector("[data-sl-tab=split]").click();', 900],
  ['standby', 'K8Home.showPage("standby")'],
  // 1.0.19: 분할 화면 날씨(시안 A). 분할 칸을 열고 날씨 위젯까지 넘긴 뒤 순정 날씨 값(코드 5 흐린 후 갬, 18 흐린 후 눈)을 흉내 낸다.
  ['split-weather', SPLIT_WEATHER + 'K8Home.weatherChanged(JSON.stringify({ok:true,temp:4.2,type:1,rain:30,sunrise:"07:38",sunset:"17:16"}))', 900],
  ['split-weather-snow', SPLIT_WEATHER + 'K8Home.weatherChanged(JSON.stringify({ok:true,temp:-2,type:3}))', 900],
  // 1.0.22: 순정 분할 켜짐을 받은 미디어 화면(분할 칸 = 지도, 그림판 오른쪽 1/4 잘림). 순정 꺼짐 → 켜짐 순서로 흉내.
  ['split-music', 'K8Home.setMediaSource("bt"), K8Home.showPage("music"), K8Home.stockSplitChanged(false), K8Home.stockSplitChanged(true)', 900],
  ['split-radio', 'K8Home.setMediaSource("fm"), K8Home.showPage("radio"), K8Home.stockSplitChanged(false), K8Home.stockSplitChanged(true)', 900],
];

(async () => {
  await ensureEmulator();
  await launch();
  const report = [];
  for (const [name, js, wait] of SCREENS) {
    if (only && only.indexOf(name) < 0) continue;
    const r = await evaluate('(function(){try{' + js + ';return "ok"}catch(e){return "오류 "+e.message}})()');
    await sleep(wait || 700);
    sh('screencap -p /data/local/tmp/emu.png');
    adb('pull', '/data/local/tmp/emu.png', path.join(out, name + '.png'));
    report.push(name + ': ' + r);
    if (r !== 'ok') process.exitCode = 1;
    if (name === 'screenlayout-home' || name === 'screenlayout-clock') {
      const aligned = await evaluate(name === 'screenlayout-home'
        ? 'Array.prototype.every.call(document.querySelectorAll(".card-order"),function(row){var b=row.querySelectorAll("button");return b.length===2 && Math.abs(b[0].getBoundingClientRect().top-b[1].getBoundingClientRect().top)<2;})'
        : 'Array.prototype.every.call(document.querySelectorAll(".standby-option .radio-circle"),function(c){var r=c.getBoundingClientRect();return r.width>0 && Math.abs(r.width-r.height)<2;})');
      if (!aligned) { report.push(name + ' 정렬 오류'); process.exitCode = 1; }
    }
  }
  const errs = await evaluate('window.__emuErr||[]');
  if (errs.length) process.exitCode = 1;
  report.push('페이지 오류: ' + (errs.length ? errs.join(' / ') : '없음'));
  // 마지막 화면(대기 화면 등)에 그대로 두면 창으로 열었을 때 첫 화면이 그 화면이라 홈이 깨진 것처럼 보인다(2026-12-05): 홈으로 돌려 둔다.
  await evaluate('(function(){try{var d=document.getElementById("qc-drawer");if(d)d.hidden=true;if(window.__k8playCall)__k8playCall("openHome",[]);else K8Home.openHome()}catch(e){}return 1})()');   // k8_replay 재생 중엔 밖에서 부른 K8Home 이 막힌다
  fs.writeFileSync(path.join(out, '00-report.txt'), report.join('\n') + '\n', 'utf8');
  console.log(report.join('\n'));
  console.log('사진: ' + out);
})().catch(e => { console.error(String(e && e.stack || e)); process.exitCode = 1; });
