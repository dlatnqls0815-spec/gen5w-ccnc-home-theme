// 텔레그램 알림 모의 시험. 바깥으로 보내지 않고 진짜 봇 열쇠도 쓰지 않는다.
const vm=require('node:vm'),fs=require('node:fs'),assert=require('node:assert/strict'),crypto=require('node:crypto');
const sha=s=>crypto.createHash('sha256').update(s).digest(), owner='1'.repeat(64), guest='2'.repeat(64);
const props=new Map,files=[],calls=[];let day='20261228',net=200,free=true,held=false,n=0;
const ctx=vm.createContext({
  Utilities:{DigestAlgorithm:{SHA_256:1},computeDigest:(_,v)=>Array.from(sha(v)),formatDate:()=>day,newBlob:v=>v},
  ContentService:{createTextOutput:v=>v},LockService:{getScriptLock:()=>({tryLock:()=>free&&(held=true),waitLock(){},releaseLock(){held=false;}})},
  PropertiesService:{getScriptProperties:()=>({getProperty:k=>props.get(k)??null,setProperty:(k,v)=>props.set(k,v),deleteProperty:k=>props.delete(k)})},
  UrlFetchApp:{fetch:(u,o)=>{assert(!held,'잠근 채로 보내지 않음');calls.push({u,...JSON.parse(o.payload)});if(net===0)throw new Error('fail '+u);return {getResponseCode:()=>net};}},
  Drive:{Files:{create:(m,b)=>{const f={...m,id:String(files.length+1),blob:b};files.push(f);return f;},list:({q})=>({files:files.filter(f=>q.includes("'"+f.name+"'"))})}}});
const code=fs.readFileSync(__dirname+'/Code.gs','utf8').replace('OWNER_DIGEST',sha(owner).toString('hex')).replace('GUEST_DIGEST',sha(guest).toString('hex'));
vm.runInContext(code+'\n'+fs.readFileSync(__dirname+'/Alert.gs','utf8'),ctx);ctx.setup();
const send=(c={})=>{const d={key:owner,time:Date.now(),id:(++n).toString(16).padStart(32,'0'),error:'none',version:'1.0.193',event:'home',frames:[],actions:[],heap:1,uptime:1,count:1,clock:'ok',...c};
  const s=JSON.stringify(d);return ctx.doPost({contentLength:s.length,postData:{contents:s}});};
const anr={event:'crash',error:'ThemeAnrInputError',frames:['NavBarService$12.run:777']};
assert(send(anr).startsWith('saved:'));assert.equal(ctx.notify(),'off');assert(!props.has('alert'));   // 열쇠가 없으면 꺼짐
props.set('tg_token','123456:'+'x'.repeat(35));props.set('tg_chat','987654');
assert.equal(ctx.notify(),'none');
const id='f'.repeat(32);send({...anr,id,count:3});send({...anr,id,count:3});send({...anr,count:2});send({key:guest});send({event:'test'});
assert.equal(calls.length,0);   // 차의 요청 중에는 텔레그램에 접속하지 않음
assert.equal(ctx.notify(),'sent');assert.equal(calls.length,1);
assert(calls[0].text.includes('내 차 ThemeAnrInputError (1.0.193) 5번')&&calls[0].text.includes('다른 차주 버그 기록 (1.0.193) 1번')&&!calls[0].text.includes('NavBarService'));
assert.equal(ctx.notify(),'none');
net=0;send(anr);assert.equal(ctx.notify(),'retry');send(anr);net=500;assert.equal(ctx.notify(),'retry');net=200;assert.equal(ctx.notify(),'sent');
assert(calls.at(-1).text.includes('2번'));   // 실패한 것도 잃지 않고 합쳐서 한 통
for(let i=0;i<30;i++)send({...anr,error:'Kind'+String.fromCharCode(65+i%26)+'Error'});
assert(Object.keys(JSON.parse(props.get('alert'))).length<=13);
for(let i=0;i<20;i++){send(anr);ctx.notify();}
assert.equal(JSON.parse(props.get('alert_day')).sent,12);assert.equal(ctx.notify(),'limit');
day='20261229';assert.equal(ctx.notify(),'sent');
free=false;assert.equal(ctx.notify(),'busy');free=true;
props.set('alert','망가짐');assert(send(anr).startsWith('saved:'));   // 알림이 고장 나도 저장은 됨
assert(!files.some(f=>String(f.blob).includes('xxxxx')));
console.log('ALERT_OK');
