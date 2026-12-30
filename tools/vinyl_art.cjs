// Offline artwork for the KitKat split hosts. No shaders or blur pass at runtime.
// Run node tools/vinyl_art.cjs with K8_PLAYWRIGHT as for bar_guard.cjs.
const {chromium}=require(process.env.K8_PLAYWRIGHT || 'playwright-core');
const fs=require('fs'), path=require('path');
const out=path.join(__dirname,'../res/drawable-nodpi');
const colors=[
  ['mint',170,'65e4d4','84f5e4'],['rose',352,'ff97a4','ffb3bb'],
  ['sunset',18,'ffae88','ffc29e'],['gold',42,'f7ce78','ffe195'],
  ['leaf',126,'94e1ac','abf7bc'],['sky',200,'75d5fa','95dfff'],
  ['blue',225,'96b5ff','b0caff'],['iris',270,'c3a1ff','d6b8ff'],['berry',318,'f39dda','ffb6e5']
];
(async()=>{
 const browser=await chromium.launch({channel:'msedge'});
 try {
  const page=await browser.newPage();
  // Draw the same 48-unit glyphs as BridgeSplitHost for the RemoteViews host.
  const icons=await page.evaluate(()=>{
    const out={};
    for(const name of ['back10','fwd10','badge','note','empty']){
      const el=document.createElement('canvas');
      el.width=el.height=name==='empty'?180:name==='badge'||name==='note'?32:44;
      const c=el.getContext('2d');
      c.scale(el.width/48,el.width/48);
      c.strokeStyle=c.fillStyle='#fff';
      if(name==='badge'){
        c.beginPath();c.roundRect(0,0,48,48,11);c.fill();
      }else if(name==='note'||name==='empty'){
        if(name==='empty'){
          c.fillStyle='#1b2027';c.fillRect(0,0,48,48);
          c.strokeStyle=c.fillStyle='#65e4d4';
        }
        c.lineWidth=3.6;
        for(const [x,y] of [[15.5,33.5],[30.5,30.5]]){
          c.beginPath();c.arc(x,y,4.6,0,2*Math.PI);c.fill();
        }
        c.beginPath();c.moveTo(19,33);c.lineTo(19,15);c.lineTo(34,12);c.lineTo(34,30);c.stroke();
      }else{
        const dir=name==='back10'?1:-1;
        c.lineWidth=2.8;c.beginPath();
        c.arc(24,27,17,-Math.PI/2,-Math.PI/2+dir*305*Math.PI/180,dir<0);
        c.moveTo(24+dir*5.5,4);c.lineTo(24-dir*.5,10);c.lineTo(24+dir*5.5,16);c.stroke();
        c.font='17px Arial';c.textAlign='center';c.fillText('10',24,33);
      }
      out[name]=el.toDataURL().split(',')[1];
    }
    return out;
  });
  for(const [name,b64] of Object.entries(icons))fs.writeFileSync(path.join(out,'mb_lp_'+name+'.png'),Buffer.from(b64,'base64'));
  for(const [name,hue,muted,light] of colors) {
   const files=await page.evaluate(({hue,muted,light})=>{
    const files={};
    function art(name,w,h,paint) {
      const el=document.createElement('canvas'); el.width=w;el.height=h;
      const c=el.getContext('2d'); paint(c,w,h);
      files[name]=el.toDataURL().split(',')[1];
    }
    for(const day of [false,true]){
      const suffix=day?'day':'night';
      art('bg_'+suffix,96,112,(c,w,h)=>{
        const grad=c.createLinearGradient(0,0,0,h);
        grad.addColorStop(0,day?'#322f39':'#1a1924');
        grad.addColorStop(.7,day?'#1c1d27':'#10111a');
        grad.addColorStop(1,day?'#0e151e':'#080c13');
        c.fillStyle=grad;c.fillRect(0,0,w,h);
        function glow(x,y,r,angle,sat,l,opacity) {
          const g=c.createRadialGradient(x,y,0,x,y,r);
          g.addColorStop(0,'hsla('+angle+','+sat+'%,'+l+'%,'+opacity+')');
          g.addColorStop(1,'hsla('+angle+','+sat+'%,'+l+'%,0)');
          c.fillStyle=g;c.fillRect(0,0,w,h);
        }
        glow(11,36,59,hue-14,56,45,day?.57:.42);
        glow(83,32,54,hue+7,61,46,day?.56:.43);
        glow(52,20,50,hue,49,55,.22);
      });
      art('play_'+suffix,86,86,c=>{
        c.fillStyle='#'+(day?light:muted);c.beginPath();c.arc(43,43,42,0,2*Math.PI);c.fill();
      });
    }
    art('disc',184,184,c=>{
       c.translate(92,92);
       function circle(r,fill) {c.beginPath();c.arc(0,0,r,0,2*Math.PI);c.fillStyle=fill;c.fill()}
       function ring(r,width,stroke) {c.beginPath();c.arc(0,0,r,0,2*Math.PI);c.lineWidth=width;c.strokeStyle=stroke;c.stroke()}
       circle(92,'#7f8a99');circle(91,'#080b10');
       const shine=c.createConicGradient(.12,0,0);
       ['#101720','#344252','#101820','#06070d','#202935','#08090e','#121825','#3b4656','#101826','#040509','#202935','#060910','#101720'].forEach((v,i)=>shine.addColorStop(i/12,v));
       circle(88,shine);for(let i=34;i<88;i+=2.25)ring(i,.95,'#0007');
       [39,58,75,87].forEach(r=>ring(r,.72,'#cfdeef46'));
       circle(32,'#030709');circle(30,'hsl('+hue+',52%,43%)');ring(26,1,'#'+light);
       circle(13,'#'+muted);circle(10,'#141b24');circle(5,'#'+light);circle(4,'#111721');
    });
    return files;
   },{hue,muted,light});
   for(const [part,b64] of Object.entries(files))fs.writeFileSync(path.join(out,'mb_lp_'+part+'_'+name+'.png'),Buffer.from(b64,'base64'));
  }
 } finally {await browser.close()}
})().catch(e=>{console.error(e);process.exitCode=1});

