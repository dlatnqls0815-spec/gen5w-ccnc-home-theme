// Offline contract tests. No customer data, network or real tokens.
const vm=require('node:vm'),fs=require('node:fs'),assert=require('node:assert/strict');
const sha=s=>require('node:crypto').createHash('sha256').update(s).digest();
const owner='1'.repeat(64), guest='2'.repeat(64), files=[], props=new Map;
const ctx=vm.createContext({
  Utilities:{DigestAlgorithm:{SHA_256:1},computeDigest:(_,v)=>Array.from(sha(v)),formatDate:()=> '20261228',newBlob:v=>v},
  ContentService:{createTextOutput:v=>v}, LockService:{getScriptLock:()=>({tryLock:()=>true,waitLock(){},releaseLock(){}})},
  PropertiesService:{getScriptProperties:()=>({getProperty:k=>props.get(k),setProperty:(k,v)=>props.set(k,v)})},
  Drive:{Files:{create:(meta,blob)=>{const f={...meta,id:String(files.length+1),blob};files.push(f);return f;},
  list:({q})=>({files:files.filter(f=>q.includes("'"+f.name+"'")&&q.includes("'"+f.parents[0]+"'"))})}}
});
vm.runInContext(fs.readFileSync(__dirname+'/Code.gs','utf8').replace('OWNER_DIGEST',sha(owner).toString('hex')).replace('GUEST_DIGEST',sha(guest).toString('hex')),ctx);
ctx.setup();ctx.setup();assert.equal(files.length,3);
function send(change={}) {
 const contents=JSON.stringify({key:owner,time:Date.now(),id:'a'.repeat(32),error:'none',version:'1.0.193',
    event:'home',frames:[],actions:['media','bug-mark'],heap:10,uptime:4,count:1,clock:'ok',...change});
 return ctx.doPost({contentLength:Buffer.byteLength(contents),postData:{contents}});
}
const ok='saved:'+'a'.repeat(32);
assert.equal(send(),ok);assert.equal(send(),ok);assert.equal(files.length,4);
assert.equal(send({key:guest}),ok);
assert.deepEqual(files.slice(3).map(f=>f.parents[0]),['2','3']);
assert.equal(send({event:'crash',frames:['HomeActivity.onResume:32'],error:'NullPointerException'}),ok);
for(const bad of [{event:'crash',key:guest},{key:'0'.repeat(64)},{location:'forbidden'},{frames:['010-1234-5678']},{actions:['music title']},{id:'../'},{error:'raw data'},{image:'a'.repeat(9000)},{count:0},{count:'2'},{clock:'x'}])assert.equal(send(bad),'reject');
assert.equal(send({id:'b'.repeat(32),count:7,clock:'unset',time:1767260000000}),'saved:'+'b'.repeat(32));
assert(files.at(-1).blob.includes('반복 횟수  7')&&files.at(-1).blob.includes('차 시계가 맞기 전'));
props.set('count0',JSON.stringify({day:'20261228',n:100}));
assert.equal(send({id:'b'.repeat(32)}),'saved:'+'b'.repeat(32));   // 응답을 잃고 다시 보낸 것은 상한과 무관
assert.equal(send({id:'c'.repeat(32)}),'retry');
assert(!files.some(f=>f.blob&&(f.blob.includes(owner)||f.blob.includes(guest))));
console.log('PASS: folders, routing, deduplication, crash frames, guest consent boundary, invalid input and credential exclusion');
