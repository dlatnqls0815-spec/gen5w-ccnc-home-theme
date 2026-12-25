// Switch modules while settings are open. Use the same bridge as the Android activity.
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const {pathToFileURL} = require('node:url');
const {chromium} = require(process.env.K8_PLAYWRIGHT || 'playwright-core');
const root = path.resolve(__dirname, '../..');
const out = path.join(root,'private/widget-test/extension33');

(async () => {
  const browser = await chromium.launch({channel:'msedge',headless:true});
  try {
    fs.mkdirSync(out, {recursive:true});
    const p = await browser.newPage({viewport:{width:1280,height:480}, deviceScaleFactor:1.5});
    const errors = [];
    p.on('pageerror', e => errors.push(e.message));
    await p.addInitScript(() => {
      window.actions = [];
      window.K8Host = {performAction: action => window.actions.push(action), updateBounds() {}};
    });
    await p.goto(pathToFileURL(path.join(root,'assets/index.html')).href + '?vehicle=1');
    await p.evaluate(() => { K8Home.openHome(); K8Home.showPage('screenlayout'); });
    const tab = name => p.locator('[data-sl-tab="'+name+'"]').evaluate(button=>button.click());
    const buttons = () => p.locator('#sl-panel-content [data-host]').evaluateAll(
      items => items.map(n=>n.getAttribute('data-host')));
    const mode = (bar, panel, pref=true) => p.evaluate(([bar,panel,pref]) => {
      K8Home.systemFlagsChanged(true,!bar && pref,false,false,false,true,true,true,true,true,true,bar,panel);
    }, [bar,panel,pref]);
    const capture = async name => {
      await p.waitForTimeout(450);
      await p.screenshot({path:path.join(out,name+'.png')});
    };
    const base = ['nav-bar-toggle','nav-bar-always-toggle','side-climate-toggle','call-popup-mode-toggle','voice-overlay-toggle','corners-toggle'];
    const full = ['extension-bar','extension-widgets','corners-toggle'];
    await tab('navbar');
    assert.deepEqual(await buttons(), base);
    await mode(false,false);
    await capture('base');
    await mode(false,true);
    assert.deepEqual(await buttons(),base);
    await mode(true,false);
    assert.deepEqual(await buttons(),['extension-bar','corners-toggle']);
    await mode(true,true);
    assert.deepEqual(await buttons(),full);
    await capture('extension');
    for (const a of full.slice(0,2)) await p.locator('[data-host="'+a+'"]').click();
    await tab('split');
    assert.deepEqual(await buttons(),['extension-widgets']);
    await capture('widgets');
    await p.locator('[data-host="extension-widgets"]').click();
    assert.deepEqual(await p.evaluate(()=>actions.filter(a=>a.indexOf('extension-')===0)),
                     ['extension-bar','extension-widgets','extension-widgets']);
    await mode(true,false);
    assert.deepEqual(await buttons(),[]);
    await mode(false,false,false);
    const rows = () => p.locator('[data-split-toggle]').allTextContents();
    const saved = await rows();
    assert.ok(saved.length >= 2);
    await mode(true,true);
    assert.deepEqual(await rows(),[]);
    await mode(false,false,false);
    assert.deepEqual(await rows(),saved);
    await tab('navbar');
    assert.deepEqual(await buttons(),base);
    assert.equal(await p.locator('#theme-nav-bar').textContent(),'꺼짐');
    assert.deepEqual(errors,[]);
    console.log('K8_EXTENSION_UI_OK');
  } finally { await browser.close(); }
})().catch(error=>{ console.error(error); process.exitCode=1; });
