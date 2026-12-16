'use strict';
const assert = require('node:assert/strict');
const path = require('node:path');
const {pathToFileURL} = require('node:url');
const {PW} = require('../c30_preview.cjs');
const {chromium} = require(PW);

async function run(browser) {
  const out = path.resolve(__dirname, '../../captures/vehicle');
  const before = process.argv.includes('--before');
  const page = await browser.newPage({viewport: {width: 782, height: 704}});
  const errors = [];
  page.on('pageerror', error => errors.push(error.message));
  await page.goto(pathToFileURL(path.resolve(__dirname, '../../assets/split_panel.html')).href + '?widget=1');
  await page.evaluate(() => K8Split.widget('vehicle', false));
  const closed = [0,0,0,0];
  const base = {win:closed, door:closed, trunk:0, hood:0, sunroof:0, park:1, hy:{totalRange:540}};
  async function render(data) {
    return page.evaluate(value => {
      K8Split.vehicle(JSON.stringify(value));
      const read = sel => document.querySelector(sel)?.textContent;
      return {doors:read('.vs-ws-doors .vs-w-stat'), windows:read('.vs-ws-wins .vs-w-stat'),
        bars:document.querySelectorAll('.vs-wbar.open').length, header:read('.vs-hdr-sum'),
        ev:read('.vs-ev'), fuel:read('.vs-dial-val'), range:read('.vs-rng-val'), lamps:read('.vs-lamps'),
        beams:document.querySelectorAll('path[fill="url(#vsBeam)"]').length,
        brake:!!document.querySelector('path[stroke="#ff6a5e"]'),
        lines:Array.from(document.querySelectorAll('.vs-d-val'), el => el.textContent)};
    }, {...base,...data});
  }
  const shot = name => page.screenshot({path:path.join(out,name+'.png')});
  const full = await render({win:[1,1,1,1]});
  await page.waitForTimeout(550);
  await shot(before ? 'before' : 'after');
  if (before) return console.log(full);
  assert.equal(full.windows,'4곳 열림');
  for (let m=0; m<16; ++m) {
    const bits = closed.map((_,i) => (m>>i)&1);
    const n = bits.reduce((a,b)=>a+b);
    const w = await render({win:bits});
    const d = await render({door:bits});
    assert.equal(w.bars,n);
    assert.equal(d.doors,n ? n+'곳 열림' : '닫힘');
    assert.equal(w.windows,n===1 ? ['운전석','조수석','뒤(좌)','뒤(우)'][bits.indexOf(1)]+' 열림' : d.doors);
    assert.equal(w.header,n ? '열림 ('+n+')' : '모두 닫힘');
    assert.equal(d.header,w.header);
  }
  for (const key of ['door','win','hood','trunk','sunroof']) {
    const r = await render({[key]:Array.isArray(base[key]) ? [0,0,0,-1] : -1});
    assert.equal(r.header,'확인 중');
    if (key==='door') assert.deepEqual(r.lines,['닫힘','닫힘','–']);
    if (key==='win') assert.equal(r.windows,'–');
  }
  assert.equal((await render({door:[0,0,0,1]})).lines[2],'우 열림');
  for (const head of [-1,0,1,2,255]) {
    const r = await render({lamp:[0,0,head],tail:0,brake:0});
    assert.equal(r.beams,head===1||head===2 ? 2 : 0);
    assert.equal(r.brake,false);
    assert.match(r.lamps,/브레이크 해제/);
    if (head===0) assert.match(r.lamps,/전조등 꺼짐/);
    if (head===1) assert.match(r.lamps,/전조등 켜짐/);
    if (head===2) assert.match(r.lamps,/전조등 상향/);
  }
  for (const fuel of [-1,0,1,62,100,101,255]) {
    const r = await render({fuel});
    assert.equal(r.fuel,fuel>=0 && fuel<=100 ? fuel+'%' : '–');
  }
  for (const mode of [-1,0,1,2,3,4,5,6,7,8,9,10,11,255]) {
    const r = await render({hy:{mode,ready:1}});
    assert.equal(r.ev,[1,2,6].includes(mode) ? 'EV' : undefined);
    assert.equal((await render({hy:{mode,ready:0}})).ev,undefined);
  }
  assert.equal((await render({hy:{mode:1}})).ev,undefined);
  for (const mode of [2,6,1,5,1,3,9,2]) {
    assert.equal((await render({hy:{mode,ready:1}})).ev,[1,2,6].includes(mode) ? 'EV' : undefined);
  }
  const layout = () => page.evaluate(() =>
    ['.vs-car-wrap','.vs-pk-chip','.vs-rw-cap','.vs-dial-box','.vs-dock'].map(sel =>
      document.querySelector(sel).getBoundingClientRect().toJSON()));
  await render({});
  const original = await layout();
  await render({hy:{mode:1,ready:1,totalRange:453}});
  assert.deepEqual(await layout(), original);
  assert.ok(await page.evaluate(() => {
    const rect = sel => document.querySelector(sel).getBoundingClientRect();
    const ev = rect('.vs-ev'), cap = rect('.vs-rw-cap');
    return Math.abs(ev.left+ev.width/2-cap.left-cap.width/2)<1 &&
      ev.bottom<cap.top && ev.top>rect('.vs-pk-chip').bottom;
  }));
  await page.evaluate(() => K8Split.night(true));
  const on = await render({lamp:[1,0,1],brake:1,park:0,fuel:58,hy:{mode:6,ready:1,totalRange:453}});
  assert.equal(on.brake,true);
  assert.equal(on.beams,2);
  assert.match(on.lamps,/전조등 켜짐.*브레이크 작동/);
  await shot('signals');
  const car = {win:[1,1,1,1],park:0,brake:0,fuel:67,odo:97990,tmin:75,trip:12.4,hy:{mode:1,ready:1,totalRange:453}};
  const cluster = await render(car);
  assert.equal(cluster.ev,'EV');
  assert.equal(cluster.fuel,'67%');
  assert.equal(cluster.range,'453km');
  assert.match(await page.locator('.vs-dcol0').textContent(),/1:15/);
  assert.match(await page.locator('.vs-dcol1').textContent(),/12\.4/);
  assert.match(await page.locator('.vs-dcol3').textContent(),/97,990/);
  await render({...car,tmin:0,trip:0});
  assert.match(await page.locator('.vs-dcol0').textContent(),/0:00/);
  assert.match(await page.locator('.vs-dcol1').textContent(),/0\.0/);
  await render(car);
  await shot('ev');
  assert.equal((await render({...car,brake:1})).brake,true);
  await shot('braking');
  assert.equal((await render(car)).brake,false);
  const missing = await render({});
  assert.equal(missing.ev,undefined);
  assert.equal(missing.brake,false);
  assert.equal(missing.beams,0);
  assert.equal(missing.range,'540km');
  assert.equal(missing.fuel,'–');
  assert.match(missing.lamps,/전조등 –.*브레이크 –/);
  assert.deepEqual(errors,[]);
  console.log('문 16가지, 창문 16가지, 부분 미수신, 전조등, 브레이크등, 연료, 거리, 하이브리드 EV 통과');
}
chromium.launch({channel:'msedge'}).then(async browser => {
  try { await run(browser); } finally { await browser.close(); }
}).catch(error => {console.error(error); process.exitCode=1;});
