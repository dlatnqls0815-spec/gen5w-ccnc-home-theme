// PC 안에서만 도는 가짜 접수 서버. 실제 Code.gs 를 모의 드라이브로 실행한다. 사용: node fake_server.cjs <포트> <offline-only 폴더>
const vm=require('node:vm'),fs=require('node:fs'),path=require('node:path'),http=require('node:http');
const sha=s=>require('node:crypto').createHash('sha256').update(s).digest();
const [,,port,dir]=process.argv, key=r=>JSON.parse(fs.readFileSync(path.join(dir,r+'.json'),'utf8')).key;
const files=[],props=new Map;let mode='ok',requests=0,peak=0,open=0;
const ctx=vm.createContext({
  Utilities:{DigestAlgorithm:{SHA_256:1},computeDigest:(_,v)=>Array.from(sha(v)),formatDate:d=>new Date(+d+9*3600e3).toISOString(),newBlob:v=>v},
  ContentService:{createTextOutput:v=>v},LockService:{getScriptLock:()=>({tryLock:()=>true,waitLock(){},releaseLock(){}})},
  PropertiesService:{getScriptProperties:()=>({getProperty:k=>props.get(k),setProperty:(k,v)=>props.set(k,v)})},
  Drive:{Files:{create:(meta,blob)=>{const f={...meta,id:String(files.length+1),blob};files.push(f);return f;},
    list:({q})=>({files:files.filter(f=>q.includes("'"+f.name+"'")&&q.includes("'"+f.parents[0]+"'"))})}}});
vm.runInContext(fs.readFileSync(__dirname+'/Code.gs','utf8').replace('OWNER_DIGEST',sha(key('owner')).toString('hex')).replace('GUEST_DIGEST',sha(key('guest')).toString('hex')),ctx);
ctx.setup();
http.createServer((q,s)=>{
  const u=new URL(q.url,'http://x');
  if(u.pathname==='/mode'){mode=u.searchParams.get('m');return s.end(mode);}
  if(u.pathname==='/stats')return s.end(JSON.stringify({mode,requests,peak,files:files.filter(f=>f.blob).map(f=>({name:f.name,box:f.parents[0],text:f.blob}))}));
  requests++;open++;peak=Math.max(peak,open);let b='';
  q.on('data',c=>b+=c).on('end',()=>{
    open--;
    if(mode==='down')return q.socket.destroy();
    if(mode==='error'){s.statusCode=500;return s.end();}
    const r=ctx.doPost({contentLength:Buffer.byteLength(b),postData:{contents:b}});
    if(mode==='lost'){mode='ok';return q.socket.destroy();}   // 저장은 됐는데 응답만 사라짐
    s.end(r);
  });
}).listen(+port,'127.0.0.1',()=>console.log('ready'));
