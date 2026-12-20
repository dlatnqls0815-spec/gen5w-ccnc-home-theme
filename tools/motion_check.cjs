// 홈·지도 하단바, 모서리 창과 지도 분할 칸의 전환 검사. node tools/motion_check.cjs
'use strict';
const assert = require('assert');
const { pathToFileURL } = require('url');
const path = require('path');
const { PW, ASSETS } = require('./c30_preview.cjs');
const { chromium } = require(PW);

(async () => {
  const browser = await chromium.launch({ channel: 'msedge' });
  const errors = [];
  try {
    async function open(file, width, height) {
      const page = await browser.newPage({ viewport: { width, height }, hasTouch: true });
      page.on('pageerror', e => errors.push(e.message));
      await page.addInitScript(() => {
        window.actions = [];
        window.K8NavBar = { action: a => window.actions.push(a) };
      });
      await page.goto(pathToFileURL(path.join(ASSETS, file + '.html')).href + '?vehicle=1');
      return page;
    }
    const nav = await open('navbar', 1920, 94);
    const song = (title, source = 'bt', playing = true) => nav.evaluate(([title, source, playing]) => {
      K8NavBarView.media(title, 'Artist', playing, 30000, 140000, source);
      return document.getElementById('bb-media-meta').style.webkitAnimationName;
    }, [title, source, playing]);
    const swipe = dx => nav.evaluate(dx => {
      const box = document.getElementById('bb-media-zone');
      function send(type, x) {
        const ev = new Event(type, { bubbles: true, cancelable: true });
        ev.changedTouches = [{ clientX: x, clientY: 45 }];
        ev.touches = type === 'touchend' ? [] : ev.changedTouches;
        box.dispatchEvent(ev);
      }
      send('touchstart', 1700);
      send('touchend', 1700 + dx);
    }, dx);
    assert.equal(await song('A'), '');
    await swipe(-110);
    assert.equal(await song('B'), 'bar-meta-next');
    await swipe(110);
    assert.equal(await song('A'), 'bar-meta-prev');
    assert.deepStrictEqual(await nav.evaluate(() => actions), ['next', 'previous']);
    await nav.waitForTimeout(320);
    assert.equal(await song('A', 'bt', false), '');
    assert.equal(await song('C'), 'bar-meta-next');
    await nav.waitForTimeout(320);
    assert.equal(await song('FM 91.9', 'fm'), '');
    assert.equal(await song('FM 93.1', 'fm'), '');

    const home = await open('index', 1280, 480);
    await home.evaluate(() => {
      K8Home.showPage('phone');
      K8Home.mediaChanged('A', 'Artist', true, 0, 90000, 'usb', '');
    });
    await home.waitForTimeout(500);
    assert.equal(await home.evaluate(() => {
      K8Home.mediaChanged('B', 'Artist', true, 0, 90000, 'usb', '');
      return document.querySelector('.bb-media-meta').style.webkitAnimationName;
    }), 'bar-meta-next');
    for (const [tab, effect] of [['contacts','bar-next'], ['history','bar-prev']]) {
      assert.equal(await home.evaluate(tab => {
        document.querySelector('[data-ptab="' + tab + '"]').click();
        return document.getElementById('phone-call-list').style.webkitAnimationName;
      }, tab), effect);
    }
    await home.evaluate(() => K8Home.showPage('screenlayout'));
    await home.waitForTimeout(450);
    assert.equal(await home.evaluate(() => {
      document.querySelector('[data-sl-tab=buttons]').click();
      document.querySelector('[data-local=toggle-touch-beep]').click();
      return document.querySelectorAll('.switch-moved').length;
    }), 1);
    const corner = await open('corners', 476, 90);
    assert.equal(await corner.evaluate(() => {
      K8CornerView.part('media');
      K8CornerView.media('A', '', true, '', false, 'usb');
      K8CornerView.media('B', '', true, '', false, 'usb');
      return document.getElementById('meta').style.webkitAnimationName;
    }), 'bar-next');

    const panel = await open('split_panel', 640, 626);
    for (let i = 0; i < 3; i++) {
      await panel.evaluate(() => {
        window.entered = false;
        if (!window.watching) document.getElementById('card').addEventListener('transitionstart', e => {
          if (e.target.id === 'card' && e.propertyName === 'transform') window.entered = true;
        });
        window.watching = true;
        K8Split.reveal();
      });
      await panel.waitForFunction(() => {
        const card = document.getElementById('card');
        return window.entered && getComputedStyle(card).opacity === '1' && new DOMMatrix(getComputedStyle(card).transform).m41 === 0;
      }, null, {timeout: 2500});
      assert.equal(await panel.evaluate(() => {
        K8Split.park();
        return getComputedStyle(document.getElementById('card')).opacity;
      }), '0');
    }
    assert.deepStrictEqual(errors, []);
    console.log('MOTION_OK');
  } finally { await browser.close(); }
})().catch(error => { console.error(error); process.exitCode = 1; });
