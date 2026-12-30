// 홈 넘김의 드문 상황 시험(에뮬레이터 전용, 1.0.217~): 낮밤·테마가 바뀐 직후, 주행 중 다른 쪽에 있다가, 분할을 닫자마자, 길안내 중, 내비에서 오자마자.
// 밀면서 연속 촬영해 도착한 뒤의 장들이 마지막 장과 같은지(지도 빈칸·옛 자리·옛 색이 튀는지)와 제대로 넘어갔는지 본다.
// 사용: node tools/emu_home_edge.cjs emulator-5584 9344 [낮0.5,주행앱,…]
'use strict';
const cp=require('child_process'),os=require('os'),path=require('path'),fs=require('fs');const [,,S,P,NAMES]=process.argv;
if(!/^emulator-/.test(S||'')){console.error('에뮬레이터에서만 돌린다');process.exit(2);}
process.env.K8_CDP_PORT=P;
if(!process.env.K8_PLAYWRIGHT&&process.env.LOCALAPPDATA)process.env.K8_PLAYWRIGHT=path.join(process.env.LOCALAPPDATA,'k8-tools','pw','node_modules','playwright-core');
const {evaluate}=require('./car_cdp.cjs');
const ADB=path.join(process.env.ANDROID_SDK_ROOT||path.join(os.homedir(),'.local/share/android-sdk'),'platform-tools',process.platform==='win32'?'adb.exe':'adb');
const TMP=fs.mkdtempSync(path.join(os.tmpdir(),'k8edge-'));
const adb=a=>cp.spawnSync(ADB,['-s',S,...a],{encoding:'utf8',timeout:60000}).stdout||'';const sh=c=>adb(['shell',c]);const sleep=m=>new Promise(o=>setTimeout(o,m));
const L='am start -n io.github.k8home/com.android.launcher3.view.Launcher >/dev/null 2>&1';const SV='am startservice -n io.github.k8home/.NavBarService -a io.github.k8home.action.';
const SPLIT=o=>SV+'EMU_SPLIT --es op '+o+' >/dev/null 2>&1';const H='am start -n io.github.k8home/.HomeActivity ';
const left='1360 330 560 330',right='560 330 1360 330';
const GP="com.hkmc.telematics.gis.extra.";const GPS=(i,hd)=>'am broadcast -a com.hkmc.telematics.gis.action.NAVI_GPS_CHANGED --es '+GP+'LAT '+(37.5700+i*0.00036).toFixed(6)+' --es '+GP+'LON 126.976900 --ei '+GP+'HEADING '+hd+' >/dev/null 2>&1';
const DRV=n=>Array.from({length:n},(_,i)=>GPS(i,0)+'; sleep 0.7').join('; ');
const C={
 '주행대기':['standby',"(K8Home.setSeasonTheme('none'),1)",'1',DRV(6),1,left,'home'],
 '주행앱':['apps1',"(K8Home.setSeasonTheme('none'),1)",'1',DRV(12),1,right,'home'], // 이름: [시작 쪽, 준비(js), 바꾸기(js), 바꾸기(sh), 기다림, 밀기]
 '낮0.5':['home',"(K8Home.setSeasonTheme('citypop'),K8Home.setThemeLightMode('night'),1)","(K8Home.setSeasonTheme('citypop'),K8Home.setThemeLightMode('day'),1)",'',0.5,left,'apps1'],
 '낮3':['home',"(K8Home.setSeasonTheme('citypop'),K8Home.setThemeLightMode('night'),1)","(K8Home.setSeasonTheme('citypop'),K8Home.setThemeLightMode('day'),1)",'',3,left,'apps1'],
 '밤대기1':['standby',"(K8Home.setSeasonTheme('citypop'),K8Home.setThemeLightMode('day'),1)","(K8Home.setSeasonTheme('citypop'),K8Home.setThemeLightMode('night'),1)",'',1,left,'home'],
 '밤대기4':['standby',"(K8Home.setSeasonTheme('citypop'),K8Home.setThemeLightMode('day'),1)","(K8Home.setSeasonTheme('citypop'),K8Home.setThemeLightMode('night'),1)",'',4,left,'home'],
 '밤앱4':['apps1',"(K8Home.setSeasonTheme('citypop'),K8Home.setThemeLightMode('day'),1)","(K8Home.setSeasonTheme('citypop'),K8Home.setThemeLightMode('night'),1)",'',4,right,'home'],
 '테마1':['home',"(K8Home.setSeasonTheme('none'),1)","(K8Home.setSeasonTheme('capybara'),1)",'',1,left,'apps1'],
 '테마앱':['apps1',"(K8Home.setSeasonTheme('citypop'),K8Home.setThemeLightMode('day'),1)","(K8Home.setSeasonTheme('none'),1)",'',4,right,'home'],
 '분할닫기':['home','1','1',SPLIT('open')+'; sleep 2; '+SPLIT('close'),0.3,left,'apps1'],
 '안내중':['home','1','1',H+'--ei emu_turn_ico 2 --ei emu_turn_m 300 >/dev/null 2>&1',1,right,'standby'],
 '안내중복귀':['standby','1','1',H+'--ei emu_turn_ico 3 --ei emu_turn_m 120 >/dev/null 2>&1',1,left,'apps1'],
 '내비복귀':['home','1','1','am start -n io.github.k8home/.EmuNaviActivity >/dev/null 2>&1; sleep 1.5; '+L,0.2,left,'apps1'],
};
const px=(b,x,y)=>{const o=12+(y*1920+x)*4;return [b[o],b[o+1],b[o+2]];};
const diff=(a,b,x0,y0,x1,y1)=>{let s=0,n=0;for(let y=y0;y<y1;y+=6)for(let x=x0;x<x1;x+=6){const p=px(a,x,y),q=px(b,x,y);if(Math.max(Math.abs(p[0]-q[0]),Math.abs(p[1]-q[1]),Math.abs(p[2]-q[2]))>24)s++;n++;}return s/n*100;};
const cur=()=>evaluate('(function(){var p=document.querySelector(".home-pager [aria-current=\\"true\\"]");return p?p.getAttribute("data-page"):"";})()');
let bad=0;
(async()=>{const m=/webview_devtools_remote_(\d+)/.exec(sh('cat /proc/net/unix'));adb(['forward','tcp:'+P,'localabstract:webview_devtools_remote_'+m[1]]);
 for(const n of (NAMES?NAMES.split(','):Object.keys(C))){const [pg,pre,js,shc,d0,sw]=C[n];const d=process.env.K8_EDGE_WAIT||d0;   // K8_EDGE_WAIT: 손대는 시점 바꾸기
  await evaluate(pre);
  for(let k=0;k<4;k++){await evaluate('K8Home.showPage("'+pg+'"),1');await sleep(k?1500:5000);if(await cur()===pg)break;}   // 넘어가던 중이면 showPage 가 무시된다
  const from=await cur();sh('logcat -c; rm -f /data/local/tmp/eg_*');await evaluate(js);
  sh((shc?shc+'; ':'')+`sleep ${d}; (input swipe ${sw} 200)& i=10; while [ $i -lt 46 ]; do screencap /data/local/tmp/eg_$i; i=$((i+1)); done; wait; sleep 2.5; screencap /data/local/tmp/eg_99`);
  for(const f of sh('ls /data/local/tmp').split(/\s+/).filter(v=>/^eg_\d+$/.test(v)))adb(['pull','/data/local/tmp/'+f,path.join(TMP,f)]);
  const rd=i=>fs.readFileSync(path.join(TMP,'eg_'+i));const e=rd(99);const v=[];for(let i=10;i<46;i++)v.push(Math.round(diff(rd(i),e,40,70,1880,650)));
  const lg=(sh('logcat -d -s K8Perf:I').match(/deck not ready.*|swipe to=.*|abortPeek.*/g)||[]);
  const now=await cur();
  const slowWay=/not ready/.test(lg.join());const at=v.findIndex(x=>x<=5),still=at<0||v.slice(at).some(x=>x>5);   // 도착한 뒤 한 장이라도 마지막 모습과 다르면 무언가 튄다(느린 방식은 촬영이 먼저 끝날 수 있어 빼고 본다)
  const ok=now===C[n][6]&&(slowWay||!still);if(!ok){bad++;for(let i=10;i<100;i++)if(fs.existsSync(path.join(TMP,'eg_'+i)))fs.copyFileSync(path.join(TMP,'eg_'+i),path.join(TMP,n+'_'+i));}
  console.log((ok?'통과 ':'실패 ')+n,from+'→'+now,'마지막과 다른 %:',v.join(' '),lg.join(' / ').slice(0,160));
  sh(SPLIT('close'));}
 await evaluate("(K8Home.setSeasonTheme('none'),K8Home.setThemeLightMode('auto'),1)");sh('rm -f /data/local/tmp/eg_*');if(!bad){for(const x of fs.readdirSync(TMP))fs.unlinkSync(path.join(TMP,x));fs.rmdirSync(TMP);}else console.log('사진: '+TMP);console.log(bad?'EDGE_FAIL '+bad:'EDGE_OK');process.exit(bad?1:0);})();
