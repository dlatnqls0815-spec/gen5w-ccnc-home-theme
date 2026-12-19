// 목적지(도착) 표시 SVG → res/drawable-nodpi/k8_dest_<이름>.png (투명 배경). 사용: node tools/dest_markers/render.cjs
const fs = require('fs'), path = require('path');
const pw = require(process.env.K8_PLAYWRIGHT || path.join(process.env.LOCALAPPDATA, 'k8-tools', 'pw', 'node_modules', 'playwright-core'));
const dir = __dirname, res = path.join(dir, '..', '..', 'res', 'drawable-nodpi');
(async () => {
  const b = await pw.chromium.launch({ channel: 'msedge' });
  const p = await b.newPage();
  for (const f of fs.readdirSync(dir).filter(f => f.endsWith('.svg'))) {
    const svg = fs.readFileSync(path.join(dir, f), 'utf8');
    const w = +svg.match(/width="(\d+)"/)[1], h = +svg.match(/height="(\d+)"/)[1];
    await p.setViewportSize({ width: w, height: h });
    await p.setContent(`<html><body style="margin:0;background:transparent">${svg}</body></html>`);
    const out = path.join(res, 'k8_dest_' + f.replace('.svg', '.png'));
    await p.locator('svg').screenshot({ path: out, omitBackground: true });
    console.log(out);
  }
  await b.close();
})();
