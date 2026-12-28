// 선택 기능: 텔레그램 알림. 차는 텔레그램에 접속하지 않는다. 차가 보낸 기록이 드라이브에 저장된 뒤 여기서 모아 알린다.
// 봇 열쇠(tg_token)와 받는 사람(tg_chat)은 스크립트 속성에 소유자가 직접 넣는다. 코드·앱·저장소에 적지 않는다.
// 10분마다 notify 를 부르는 시간 트리거가 필요하다. 하루 12통까지, 실패하면 다음 번에 다시 보낸다.
const ALERT_DAY=12, ALERT_TRY=40, ALERT_KINDS=12;
function merge_(to,from) {
  Object.keys(from).forEach(k=>{
    const key=(k in to)||Object.keys(to).length<ALERT_KINDS?k:'그 밖의 기록';
    to[key]=Math.min(99999,(to[key]||0)+from[k]);
  });
  return to;
}
/** doPost 가 새 파일을 만든 뒤 잠금 안에서 부른다. 보낼 말만 쌓고 바로 끝난다(차의 응답을 늦추지 않음). */
function note_(props,box,d) {
  if (d.event==='test' || !props.getProperty('tg_token')) return;
  const label=(box===0?'내 차':'다른 차주')+' '+(d.event==='crash'?d.error:'버그 기록')+' ('+d.version+')';
  props.setProperty('alert',JSON.stringify(merge_(JSON.parse(props.getProperty('alert')||'{}'),{[label]:d.count})));
}
function notify() {
  const props=PropertiesService.getScriptProperties(), lock=LockService.getScriptLock();
  const token=props.getProperty('tg_token')||'', chat=props.getProperty('tg_chat')||'';
  if (!/^\d{5,20}:[A-Za-z0-9_-]{30,64}$/.test(token) || !/^-?\d{3,20}$/.test(chat)) return 'off';
  const day=Utilities.formatDate(new Date(),'Asia/Seoul','yyyyMMdd');
  let sending, used;
  if (!lock.tryLock(5000)) return 'busy';
  try {
    sending=merge_(JSON.parse(props.getProperty('alert_sending')||'{}'),JSON.parse(props.getProperty('alert')||'{}'));
    if (!Object.keys(sending).length) return 'none';
    used=JSON.parse(props.getProperty('alert_day')||'{}');
    if (used.day!==day) used={day,sent:0,tried:0};
    if (used.sent>=ALERT_DAY || used.tried>=ALERT_TRY) return 'limit';
    used.tried++;
    props.setProperty('alert_sending',JSON.stringify(sending));
    props.deleteProperty('alert');
    props.setProperty('alert_day',JSON.stringify(used));
  } finally { lock.releaseLock(); }
  const text=['ccNC 테마 진단 기록이 도착했습니다.',...Object.keys(sending).map(k=>'- '+k+' '+sending[k]+'번'),
    '자세한 내용은 드라이브의 ccNC 테마 진단센터에 있습니다.'].join('\n');
  let done=false;
  try {
    done=UrlFetchApp.fetch('https://api.telegram.org/bot'+token+'/sendMessage',{method:'post',contentType:'application/json',
      payload:JSON.stringify({chat_id:chat,text}),muteHttpExceptions:true,followRedirects:false}).getResponseCode()===200;
  } catch (_) { /* 오류 글에 봇 열쇠가 든 주소가 있을 수 있어 남기지 않는다 */ }
  if (!done) return 'retry';   // alert_sending 에 남아 다음 번에 함께 보낸다
  props.deleteProperty('alert_sending');
  used.sent++;
  props.setProperty('alert_day',JSON.stringify(used));
  return 'sent';
}
