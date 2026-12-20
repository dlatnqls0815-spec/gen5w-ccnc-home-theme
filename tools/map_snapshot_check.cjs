// node tools/map_snapshot_check.cjs
// 홈 넘김 중 보이는 사진에 순정 지도 필터가 섞이거나 지난 주야간 사진이 다시 붙는지 확인한다.
'use strict';
const path = require('path');
const { pathToFileURL } = require('url');
const { ASSETS, PW, VIEW } = require('./c30_preview.cjs');
const { chromium } = require(PW);

(async () => {
  const browser = await chromium.launch({channel:'msedge'});
  try {
    const page = await browser.newPage({viewport:VIEW, deviceScaleFactor:1.5});
    const errors = [];
    page.on('pageerror', e => errors.push(e.message));
    await page.addInitScript(() => {
      window.K8Host = {
        updateBounds() {}, setHomeThemeStyle() {}, setHomeMapLightMode() {},
        performAction() {}, saveDisplay() {}
      };
    });
    await page.goto(pathToFileURL(path.join(ASSETS, 'index.html')).href);
    await page.evaluate(() => {
      const k = window.K8Home;
      const img = document.getElementById('home-map-snap');
      const uri = document.createElement('canvas').toDataURL();
      function check(source, invert = false) {
        if (img.hidden !== !source || img.getAttribute('data-map-source') !== source ||
            getComputedStyle(img).webkitFilter.includes('invert') !== invert) {
          throw Error('지도 사진 또는 밝기 불일치 ' + source + ' / ' + getComputedStyle(img).webkitFilter);
        }
      }
      k.openHome();
      k.setSeasonTheme('capybara');
      k.setThemeLightMode('day');
      // 2D를 켜도 지도 자료가 아직 없으면 실제 화면은 순정이다.
      k.map2dChanged(true, false, '');
      k.homeMapLightChanged(true, true);
      k.mapSnapshotReady(uri, 'stock');
      check('stock', true);
      k.map2dChanged(true, true, '');
      check(null);
      k.mapSnapshotReady(uri, 'capybara:1');
      k.homeMapLightChanged(true, true);
      check('capybara:1');
      k.mapSnapshotReady(uri, 'stock');
      check('capybara:1');
      k.setThemeLightMode('night');
      k.mapSnapshotReady(uri, 'capybara:1');
      check(null);
      k.mapSnapshotReady(uri, 'capybara:0');
      check('capybara:0');
      k.setSeasonTheme('citypop');
      check(null);
      k.mapSnapshotReady(uri, 'citypop:0');
      check('citypop:0');
      k.map2dChanged(false, false, '');
      k.homeMapLightChanged(false, false);
      k.mapSnapshotReady(uri, 'stock');
      check('stock');
    });
    if (errors.length) throw Error(errors.join('\n'));
    console.log('홈 지도 사진 검사 통과 (순정 밝기 보정·2D·자료 없음·늦게 온 사진·주야간·테마 변경)');
  } finally {
    await browser.close();
  }
})().catch(e => { console.error(e); process.exitCode = 1; });
