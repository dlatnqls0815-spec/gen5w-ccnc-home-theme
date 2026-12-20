// PC에서 홈 첫 로딩과 앱 목록 사전 렌더링 검사. 실제 차량의 부팅 시간은 측정하지 않는다.
// node tools/startup_check.cjs
'use strict';
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const { pathToFileURL } = require('node:url');
const { ASSETS, PW, VIEW, chrome30 } = require('./c30_preview.cjs');
const { chromium } = require(PW);

async function main() {
  const file = path.join(ASSETS, 'index.html');
  const src = chrome30(fs.readFileSync(file, 'utf8'));
  const entry = 'function renderAppTilesPage(page) {';
  assert(src.includes(entry));
  // 응답 사본에만 계측을 붙인다.
  const body = src.replace(entry, entry + ' window.firstPaints.push([page, performance.now()]);');
  const browser = await chromium.launch({ channel: 'msedge' });
  const errors = [];
  try {
    const page = await browser.newPage({ viewport: VIEW, deviceScaleFactor: 1.5 });
    page.on('pageerror', err => errors.push(err.message));
    await page.addInitScript(() => {
      CSS.supports = () => false;
      window.firstPaints = [];
    });
    await page.route('**/index.html', route => route.fulfill({ body, contentType: 'text/html; charset=utf-8' }));
    await page.goto(pathToFileURL(file).href);
    const paints = () => page.evaluate(() => window.firstPaints);
    await page.waitForTimeout(2200);
    // 인접 apps1 1쪽만 첫 프레임 직후 선행 준비하고, 뒷페이지(apps2~apps3)는 5초 유휴까지 그리지 않는다.
    assert.deepEqual((await paints()).map(p => p[0]), ['apps1'], '첫 홈 화면에서 apps1 외 숨은 앱 목록을 그림');
    await page.waitForFunction(() => window.firstPaints.length >= 3, null, { timeout: 9000 });
    const idle = await paints();
    assert.deepEqual(idle.map(p => p[0]), ['apps1', 'apps2', 'apps3']);
    assert(idle[0][1] >= 100 && idle[0][1] < 2200, 'apps1 선행 준비 시점 범위 초과: ' + idle[0][1]);
    assert(idle[1][1] >= 4900 && idle[2][1] - idle[1][1] >= 440, '뒷페이지 유휴 준비 간격 오류: ' + JSON.stringify(idle));
    console.log('대기 중 앱 목록 표시 준비 시점(ms)', idle.map(p => `${p[0]}:${Math.round(p[1])}`));

    await page.reload();
    await page.evaluate(() => window.K8Home.showPage('apps1'));
    await page.waitForSelector('#view-apps .app-tile', { timeout: 1600 });
    assert.equal((await paints())[0][0], 'apps1');
    await page.evaluate(() => window.K8Home.showPage('settings'));
    await page.waitForTimeout(5400);
    assert((await paints()).every(p => p[0] === 'apps1'), '설정에서 다른 앱 목록을 그림');
    await page.evaluate(() => window.K8Home.openHome());
    await page.waitForFunction(() => window.firstPaints.some(p => p[0] === 'apps2'), null, { timeout: 4200 });
    assert.deepEqual(errors, []);
    console.log('첫 앱 목록 즉시 열기, 설정에서 중단, 홈 복귀 후 재개 통과');
  } finally {
    await browser.close();
  }
}
main().catch(error => { console.error(error); process.exitCode = 1; });
