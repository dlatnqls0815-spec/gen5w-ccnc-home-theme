// node tools/top_status_check.cjs [이전 index.html 경로]
// 상하단바 기준 검사는 연결 기기가 없는 상태다. 여기서는 실제 상태 이벤트를 재생한다.
'use strict';
const fs = require('fs');
const path = require('path');
const { pathToFileURL } = require('url');
const assert = require('node:assert/strict');
const { chrome30, PW, ASSETS, VIEW } = require('./c30_preview.cjs');
const { chromium } = require(PW);
const out = path.resolve(__dirname, '../captures/top-status');
const base = path.join(ASSETS, 'index.html');
const tmp = path.join(ASSETS, '__status-' + process.pid + '.html');

async function check(browser, source, legacy, before) {
  if (legacy) fs.writeFileSync(tmp, chrome30(fs.readFileSync(source, 'utf8')));
  const page = await browser.newPage({ viewport: VIEW, deviceScaleFactor: 1.5 });
  const errors = [];
  page.on('pageerror', e => errors.push(e.message));
  await page.addInitScript(old => {
    if (old) CSS.supports = () => false;
    const Real = Date;
    window.testHour = 20;
    window.Date = class extends Real {
      constructor(...args) { super(...(args.length ? args : [2026, 11, 17, window.testHour, 50])); }
    };
  }, legacy);
  await page.goto(pathToFileURL(legacy ? tmp : source).href + '?vehicle=1');
  await page.evaluate(() => {
    const k = K8Home;
    k.openHome();
    k.controlsChanged(10, 45, true);
    k.phoneChanged('["test"]', '[]', 0, '', '');
    k.quickControlChanged('{"wifiConnected":true,"wifiLevel":3}');
    k.vehicleChanged('{"phoneSignal":4,"phoneBattery":2}');
    k.setSeasonTheme('cheesecat');
    k.setThemeLightMode('night');
  });
  await page.waitForTimeout(450);
  if (legacy) await page.screenshot({
    path: path.join(out, before ? 'before.png' : 'after.png'),
    clip: { x: 896, y: 0, width: 384, height: 62 }
  });
  if (!before) await page.evaluate(() => {
    const k = K8Home, shell = document.getElementById('shell');
    const rect = sel => document.querySelector(sel).getBoundingClientRect();
    const labels = sel => Array.from(document.querySelectorAll(sel + ' svg'), el => el.getAttribute('aria-label')).join('/');
    const normal = '블루투스 전화 연결/Wi-Fi 연결됨/휴대폰 신호 4/휴대폰 배터리 2';
    function measure(expected) {
      const drawings = Array.from(document.querySelectorAll('#top-status svg'));
      const icons = drawings.map(el => {
        const r = el.getBoundingClientRect();
        const pad = parseFloat(getComputedStyle(el).paddingLeft);
        return {left:r.left + pad, right:r.right, top:r.top, width:r.width - pad, height:r.height};
      });
      const clock = rect('#clock-text');
      const marker = document.createElement('span');
      marker.style.cssText = 'display:inline-block;width:0;height:0;vertical-align:baseline';
      document.getElementById('clock-text').appendChild(marker);
      const baseline = marker.getBoundingClientRect().bottom;
      marker.remove();
      if (labels('#top-status') !== expected) throw Error(labels('#top-status') + ' / 기대값 ' + expected);
      function near(value, target) {
        if (Math.abs(value * devicePixelRatio - target) > 1) throw Error(value * devicePixelRatio + 'px, 기대값 ' + target);
      }
      icons.forEach((r, i) => {
        near(r.width, 34);
        near(r.height, 34);
        const svg = drawings[i];
        const box = svg.getBBox();
        const stroke = svg.classList.contains('st-fill') || svg.querySelector('rect[rx=".6"]') ? 0 : .9;
        const bottom = r.top + (box.y + box.height + stroke) * r.height / 24;
        // 1.0.125: 공식 화면처럼 아이콘 아래끝은 시계 기준선보다 5.5px(1920 기준) 위.
        if (Math.abs((baseline - bottom) * devicePixelRatio - 5.5) > 2) {
          throw Error(svg.getAttribute('aria-label') + ' 아래끝 ' + bottom + ', 시계 기준선 ' + baseline);
        }
        if (i) near(r.left - icons[i-1].right, 8);
      });
      if (icons.length) {
        near(clock.left - icons[icons.length-1].right, shell.classList.contains('in-navi') ? 19.5 : 12);
        if (icons[0].left <= rect('#top-date').right) throw Error('날짜와 겹침');
      }
      near(clock.right, shell.classList.contains('in-navi') ? 1878 : 1898);
    }
    for (const season of ['none','christmas','capybara','cheesecat','citypop','initiald']) {
      k.setSeasonTheme(season);
      for (const mode of ['day','night']) {
        k.setThemeLightMode(mode);
        const expectTone = season === 'initiald' ? 'night' : mode;
        if (shell.dataset.season !== season || (season !== 'none' && shell.dataset.themeTone !== expectTone)) throw Error(season + mode + ' got ' + shell.dataset.themeTone);
        for (const clock24 of [true, false]) {
          k.systemSettingsChanged(JSON.stringify({clock24}), '{}');
          if (document.getElementById('clock-text').textContent !== (clock24 ? '20:50' : '8:50PM')) throw Error('시간 형식');
          measure(normal);
        }
      }
    }
    for (const hour of [0, 12]) {
      window.testHour = hour;
      k.systemSettingsChanged('{"clock24":false}', '{}');
      for (const screen of ['phone', 'media', 'screenlayout', 'navi', 'home']) {
        k.showPage(screen);
        measure(normal);
      }
    }
    k.phoneChanged('["test"]', '[]', 1, '', '');
    for (const [wpc, status] of [[2,'중'],[3,'완료'],[5,'오류']]) {
      k.vehicleChanged(JSON.stringify({phoneSignal:4, phoneBattery:2, wpc, valet:true, fuelLow:true, rearSleep:1, userMute:true}));
      const phone = '휴대폰 신호 4/무선 충전 ' + status;
      measure('발레 모드/연료 부족/후석 취침 모드/음소거/통화 중/Wi-Fi 연결됨/' + phone);
      if (labels('#phone-device-status') !== phone) throw Error('전화 화면 상태 표시 오류');
    }
    k.phoneChanged('[]', '[]', 0, '', '');
    k.quickControlChanged('{"wifiConnected":false}');
    k.vehicleChanged('{}');
    measure('');
  });
  assert.deepEqual(errors, []);
  await page.close();
}

(async () => {
  fs.mkdirSync(out, { recursive: true });
  const browser = await chromium.launch({channel:'msedge'});
  try {
    if (process.argv[2]) await check(browser, process.argv[2], true, true);
    for (const legacy of [true, false]) await check(browser, base, legacy, false);
    console.log('상태 아이콘 검사 통과 (원본·차량 흉내 × 테마 5종 × 주야간 × 12/24시간제, 충전·경고·연결 해제)');
  } finally {
    await browser.close();
    fs.rmSync(tmp, {force:true});
  }
})().catch(e => { console.error(e); process.exitCode = 1; });
