'use strict';
// K8_PLAYWRIGHT 선택 가능. 캡처와 보고서는 captures/qa에만 저장한다.
const fs = require('fs'), path = require('path'), {pathToFileURL} = require('url');
const assert = require('assert');
const {chromium} = require(process.env.K8_PLAYWRIGHT || path.join(process.env.LOCALAPPDATA,'k8-tools/pw/node_modules/playwright-core'));
const root = path.resolve(__dirname,'..'), out = path.join(root,'captures/qa',process.env.K8_OUT || '');
const url = pathToFileURL(path.join(root,'assets/index.html')).href;
const cycles = Number(process.env.K8_CYCLES || 100);
const errors = [], heap = [];
let count = 0;
fs.mkdirSync(out,{recursive:true});
function inspect(view) {
  const problems = [], rect = el => el.getBoundingClientRect();
  const list = selector => Array.from(document.querySelectorAll(selector)).filter(el => rect(el).width && rect(el).height);
  const name = el => el.id || (el.className + ' ' + el.textContent.trim().slice(0,25));
  // 상단바 글자 크기·높이는 1.0.125 순정 맞춤 값이 기준이다 → tools/bar_guard.cjs 가 따로 지킨다.
  const clock = document.getElementById('clock');
  if (clock.scrollWidth > clock.clientWidth + 1) problems.push('시계 잘림');
  if (view === 'home') {
    // 기본 모의 목적지로 안내 중인 홈 카드에서 테마별로 경로색이 바뀌지 않아야 한다.
    const map = document.getElementById('home-map-canvas');
    const row = map.getContext('2d').getImageData(Math.round(map.width * .7), Math.round(map.height * .24),
      Math.round(map.width * .15), 1).data;
    let teal = 0;
    for (let i = 0; i < row.length; i += 4)
      if (row[i] === 56 && row[i + 1] === 163 && row[i + 2] === 173) teal++;
    if (teal < row.length / 8) problems.push('홈 예시 경로선 청록색 확인 필요');
  }
  const cards = view === 'home' ? '#view-home .hcard' : view === 'apps1' ? '.apps-view:not([hidden]) .app-tile' :
      '#sl-panel-content > .detail-settings-row, #sl-panel-content > .sl-check-row, #sl-panel-content > .standby-option';
  const detail = {media:'.cc-k-title,.cc-k-sub',phone:'#phone-call-list .phone-row',settings:'#stage-settings .set-card'};
  const rows = list(detail[view] || cards);
  if (!rows.length) problems.push('표시 항목 없음');
  rows.forEach((el,i) => {
    const a = rect(el);
    if (a.left < -1 || a.right > 1281 || a.height < 20) problems.push('범위 ' + name(el));
    rows.slice(i+1).forEach(other => {
      const b = rect(other);
      if (Math.min(a.right,b.right)-Math.max(a.left,b.left)>1 && Math.min(a.bottom,b.bottom)-Math.max(a.top,b.top)>1)
        problems.push('겹침 ' + name(el) + '/' + name(other));
    });
  });
  const labels = list('.cc-k-title, .cc-k-sub, .cc-m-tab, .hcard-caption-main strong, .app-tile-caption strong, .sl-tab, .sl-seg-btn, .sl-theme-row-name, .detail-settings-row > output, .detail-settings-row > span, .sl-radio-left, .sl-check-left');
  labels.forEach(el => {
    if (el.querySelector('.mq') || (window.K8_MARQUEE && el.matches(window.K8_MARQUEE))) return;   // 넘치면 흘러가는 제목
    if (el.clientWidth && (el.scrollWidth>el.clientWidth+2 || el.scrollHeight>el.clientHeight+3))
      problems.push('잘림 ' + name(el));
  });
  // 영어·스페인어인데 한국어로 남은 글자(곡·연락처 예시와 언어 이름은 제외)
  if (window.K8I18N.getLang() !== 'ko') {
    const walk = document.createTreeWalker(document.getElementById('shell'), NodeFilter.SHOW_TEXT);
    const seen = {};
    for (let n; (n = walk.nextNode());) {
      const s = n.nodeValue.trim(), el = n.parentElement;
      if (!/[가-힣]/.test(s) || seen[s] || /언어 \/ Language/.test(s) || /^한국어/.test(s)) continue;
      if (/^(SCRIPT|STYLE)$/.test(el.tagName) || el.closest('[hidden]') || !el.offsetParent || !el.offsetWidth) continue;
      if (/^차량 APK에서 동작|스마트폰 추천/.test(s)) continue;   // PC 예시 전용
      if (view === 'phone' || el.closest('.cc-k-list,.hcard,[data-user-text]')) continue;
      seen[s] = 1; problems.push('번역 안 됨 ' + s.slice(0,60));
    }
  }
  // 칸이 모자라 납작하게 눌린 버튼(보이는 줄 아는데 누를 수 없음)
  for (const b of document.querySelectorAll('#sl-panel-content button')) {
    if (b.closest('[hidden]') || getComputedStyle(b).display === 'none' || !b.offsetParent) continue;
    if (b.offsetHeight < 12 || b.parentElement.offsetHeight < 12) problems.push('납작한 버튼 ' + name(b));
  }
  for (const c of list('#sl-preview-canvas,#view-home canvas,.app-tile canvas')) {
    if (c.width < 2 || c.height < 2) problems.push('빈 그림 ' + name(c));
  }
  return problems;
}
async function main() {
  const browser = await chromium.launch({channel:'msedge'});
  try {
    const p = await browser.newPage({viewport:{width:1280,height:Number(process.env.K8_HEIGHT || 480)},reducedMotion:'reduce'});
    p.setDefaultTimeout(6000);
    p.on('pageerror',e => errors.push(String(e)));
    p.on('requestfailed',r => { if (!r.failure().errorText.includes('ABORTED')) errors.push(r.url()); });
    await p.goto(url);
    const click = selector => p.locator(selector).first().click();
    // 1.0.150~ 대분류(왼쪽) → 소분류(위) 두 단계. 소분류가 하나뿐이면 위쪽 버튼은 숨는다.
    const tab = async name => {
      const group = await p.evaluate(n => { const b=document.querySelector('[data-sl-tab="'+n+'"]'); return b && b.getAttribute('data-in'); },name);
      if (group) await click('[data-sl-group="'+group+'"]');
      const sub = p.locator('[data-sl-tab="'+name+'"]').first();
      if (await sub.isVisible()) await sub.click();
    };
    const page = name => p.evaluate(n => { K8Home.openHome(); if(n!=='home') K8Home.showPage(n); },name);
    const saved = () => p.evaluate(() => JSON.parse(localStorage.getItem('k8-theme-ui-v1')));
    await page('screenlayout');
    await click('[data-local=separate-themes]');
    await click('[data-local=season-day]');
    await p.evaluate(() => K8Home.setThemeLightMode('day'));
    assert.equal((await saved()).seasonTheme,'christmas');
    await p.evaluate(() => K8Home.setThemeLightMode('night'));
    assert.equal((await saved()).seasonTheme,'none');
    await tab('home');
    await click('[data-size=media]');
    await click('[data-move="0"][data-step="1"]');
    await tab('split');
    await click('[data-fav="1"]');
    assert.equal((await saved()).navSplit[0].id,'lyrics');
    await tab('standby');
    await click('[data-standby-options=clock]');
    await click('[data-clock-face=slim]');
    await page('standby');
    assert(await p.locator('#standby-clock.slim-clock').isVisible());
    await page('screenlayout');
    await tab('advanced');
    await click('[data-local=backup]');
    await tab('home');
    await click('[data-size=map]');
    assert.equal((await saved()).homeSize,'map');
    await tab('advanced');
    await click('[data-local=restore]');
    await Promise.all([p.waitForEvent('load'), click('[data-local=restore]')]);
    const restored=await saved();
    assert.equal(restored.homeSize,'media');
    assert.equal(restored.homeCards[0],'media');
    assert.equal(restored.favoriteSplit,'lyrics');
    assert.equal(restored.standbyClock,'slim');
    await page('standby');
    assert(await p.locator('#standby-clock.slim-clock').isVisible());
    await page('screenlayout'); await tab('trip');
    await p.evaluate(() => K8Home.tripChanged(1,{trip:0,tmin:0}));
    assert.equal(await p.locator('#trip-1').textContent(),'0.0 km');
    await p.evaluate(() => K8Home.tripChanged(1,{}));
    assert.equal(await p.locator('#trip-1').textContent(),'–');
    await p.evaluate(() => localStorage.clear());
    await p.reload();
    for (const theme of (process.env.K8_THEMES || 'none,christmas,capybara,cheesecat,citypop,initiald').split(','))
    for (const tone of ['day','night']) for (const lang of ['ko','en','es']) {
      const key = [theme,tone,lang].join('-');
      await p.evaluate(([theme,tone,lang]) => {
        K8Home.openHome(); K8Home.languageChanged(lang); K8Home.setSeasonTheme(theme); K8Home.setThemeLightMode(tone);
      },[theme,tone,lang]);
      for (const view of ['home','apps1','theme','homeCards','split','standby','trip','media','phone','settings']) {
        if (view==='media') await p.evaluate(()=>K8Home.setMediaSource('bt'));
        const other = ['apps1','media','phone','settings'].includes(view);
        if (other) await page(view);
        if (view==='theme') await page('screenlayout');
        if (view!=='home' && !other)
          await p.evaluate(t=>document.querySelector('[data-sl-tab="'+t+'"]').click(),view==='homeCards'?'home':view);
        await p.waitForTimeout(other||view==='home'||view==='theme'?170:50);
        const problems=await p.evaluate(inspect,view);
        if(problems.length) errors.push([key,view,...problems]);
        if(problems.length || view==='home' || view==='theme' || process.env.K8_SHOTS)
          await p.screenshot({path:path.join(out,key+'-'+view+'.png')});
        count++;
      }
    }
    const session=await p.context().newCDPSession(p);
    for(let i=0;i<=cycles;i++) {
      if(i%10===0) {
        await session.send('HeapProfiler.collectGarbage');
        const stats=await session.send('Runtime.getHeapUsage');
        heap.push({cycle:i,mb:Math.round(stats.usedSize/1048576*10)/10});
      }
      if(i===cycles) break;
      for(const view of ['screenlayout','apps1','home']) {
        await page(view);
        await p.waitForTimeout(90);
        if(!(await p.evaluate(v=>{
          const el=document.querySelector(v==='home'?'#view-home':v==='apps1'?'.apps-view:not([hidden])':'#sl-panel-content');
          return !!el && el.getBoundingClientRect().width>0;
        },view))) throw Error('화면 멈춤');
      }
    }
    if(heap.length>2 && heap[heap.length-1].mb>heap[1].mb+12) errors.push('메모리 증가 확인 필요');
    fs.writeFileSync(path.join(out,'report.json'),JSON.stringify({count,heap,errors},null,2));
    console.log({count,heap,issues:errors.length,examples:errors.slice(0,4)});
    if(errors.length) process.exitCode=1;
  } finally { await browser.close(); }
}
main().catch(e=>{console.error(e);process.exitCode=1;});
