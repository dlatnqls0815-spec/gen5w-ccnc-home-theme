// Run the real read-only widget bridge with valid, absent and interrupted data.
const assert = require('node:assert/strict');
const path = require('node:path');
const {pathToFileURL} = require('node:url');
const {chromium} = require(process.env.K8_PLAYWRIGHT || 'playwright-core');
(async () => {
  const browser=await chromium.launch({channel:'msedge',headless:true});
  try {
    // Test the actual bitmap area below the clock, excluding the host's 12px inset.
    const page=await browser.newPage({viewport:{width:452,height:540}});
    const failures=[];
    page.on('pageerror',e=>failures.push(e.message));
    await page.goto(pathToFileURL(path.resolve(__dirname,'../../assets/split_panel.html')).href+'?widget=1');
    await page.evaluate(()=>window.K8Split.widget('hybrid',true));
    for (const [data,expected] of [[{mode:1,soc:126},'5'],[{mode:1},null],[{mode:1,soc:0},'0'],
          [{mode:1,soc:255},null],[{mode:1,soc:200},'8'],[{failure:'offline'},null],
          [{mode:1,soc:6},'6'],[null,null]]) {
      const result=await page.evaluate(info=>{
        window.K8Split.hybrid(JSON.stringify(info));
        const n=document.getElementById('hy-soc-n');
        return [n.parentNode.style.display==='none'?null:n.textContent,
          document.getElementById('hy-soc-label').style.display!=='none',
          document.getElementById('hy-batt-g').style.display!=='none'];
      },data);
      assert.deepEqual(result,[expected,expected!==null,expected!==null]);
    }
    await page.evaluate(()=>window.K8Split.hybrid(JSON.stringify({
      mode:3,soc:126,avgFuel:178,motorUse:12,totalRange:612,ready:1
    })));
    const bounds=await page.evaluate(()=>{
      const rect=selector=>document.querySelector(selector).getBoundingClientRect();
      const circle=rect('.hy-track'), number=rect('.hy-soc'), stats=rect('.hy-stats');
      return [circle,number,stats].map(r=>[r.left+r.width/2,r.top,r.bottom]);
    });
    for(const [x,top,bottom] of bounds){
      assert.ok(Math.abs(x-226)<=1 && top>=0 && bottom<=540,JSON.stringify(bounds));
    }
    assert.ok(bounds[0][2]<bounds[2][1]);
    assert.deepEqual(failures,[]);
    console.log('K8_BATTERY_OK');
  } finally {await browser.close();}
})().catch(e=>{console.error(e);process.exitCode=1;});
