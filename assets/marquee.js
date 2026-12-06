/* 긴 글자 흐르기. 칸보다 긴 글자는 "…"로 자르지 않고 천천히 왼쪽으로 흘려 끝까지 보여 준다.
   칸 크기는 그대로라 옆 버튼이 밀리지 않는다. 차량 WebView(Chrome 30)에 맞춰 ES5와 -webkit- 전환만 쓴다.
   사용: <script>window.K8_MARQUEE = '선택자, 선택자';</script><script src="marquee.js"></script>
   흐름: 2초 멈춤 → 초당 45px로 끝까지 → 1.5초 멈춤 → 처음으로 → 반복. */
(function () {
  var selector = window.K8_MARQUEE || '';
  if (!selector) return;
  var SPEED = 45, START_PAUSE = 2000, END_PAUSE = 1500;
  var style = document.createElement('style');
  style.textContent =
    '.mq-on { text-overflow: clip !important; }' +
    // !important: page rules such as ".caption span { display:block; position:absolute }" also hit the wrapper.
    '.mq-on > .mq { display: inline-block !important; position: static !important; float: none !important; ' +
    'width: auto !important; max-width: none !important; min-width: 0 !important; margin: 0 !important; ' +
    // 부모가 flex(홈 카드 부제)면 틀이 칸 폭으로 줄어 '안 넘친다'로 보고 풀었다 감쌌다를 끝없이 반복한다(화면 멈춤).
    '-webkit-flex-shrink: 0 !important; flex-shrink: 0 !important; ' +
    'padding: 0 !important; overflow: visible !important; white-space: nowrap !important; vertical-align: top; ' +
    // 글자 모양은 원래 글자와 똑같이(굵기 하나). 감싸는 틀이 생겼다고 굵기가 바뀌면 안 된다.
    'font-weight: inherit !important; font-style: inherit !important; font-family: inherit !important; ' +
    'font-size: inherit !important; line-height: inherit !important; letter-spacing: inherit !important; ' +
    '-webkit-transform: translate3d(0,0,0); transform: translate3d(0,0,0); }';
  document.head.appendChild(style);

  function setX(inner, x) {
    inner.style.webkitTransform = inner.style.transform = 'translate3d(' + x + 'px,0,0)';
  }

  // 0.5.0-test136: 움직임은 CSS transition 대신 프레임마다 위치를 직접 준다.
  // Chrome 30 은 transform 'transition'(가속 애니메이션)이 도는 동안 그 뒤에 그려지는 요소를 모두 겹친다고 보고 따로 레이어로
  // 뽑는다(assumed overlap). 1.5배 화면에서 그 레이어들이 픽셀 반올림이 달라져 카드 테두리 1px 선이 굵어졌다 얇아지고
  // 상단 시계가 왼쪽으로 살짝 밀렸다(에뮬레이터 실측: 움직일 때만 선 픽셀이 바뀜, 멈춘 translate3d 는 정상).
  // 멈춘 translate3d 는 실제 겹침만 따지므로 위치만 바꿔 주면 다른 요소는 그대로다.
  var moving = [], frame = 0, paused = false;
  var raf = window.requestAnimationFrame || window.webkitRequestAnimationFrame ||
    function (fn) { return window.setTimeout(function () { fn(Date.now()); }, 16); };
  var caf = window.cancelAnimationFrame || window.webkitCancelAnimationFrame || window.clearTimeout;
  function tick() {
    frame = 0;
    if (paused || document.hidden) return;
    var now = Date.now();
    for (var i = moving.length - 1; i >= 0; i--) {
      var st = moving[i], a = st.anim;
      if (!a) { moving.splice(i, 1); continue; }
      var p = (now - a.t0) / a.dur;
      if (p >= 1) { p = 1; st.anim = null; moving.splice(i, 1); }
      setX(st.inner, Math.round((a.x0 + (a.x1 - a.x0) * p) * 100) / 100);
    }
    if (moving.length) frame = raf(tick);
  }
  function animate(state, x0, x1, ms) {
    state.anim = { x0: x0, x1: x1, t0: Date.now(), dur: Math.max(ms, 1) };
    if (moving.indexOf(state) < 0) moving.push(state);
    setX(state.inner, x0);
    if (!frame && !paused && !document.hidden) frame = raf(tick);
  }
  function halt(state) {
    state.anim = null;
    var i = moving.indexOf(state);
    if (i >= 0) moving.splice(i, 1);
  }

  function stop(el) {
    var state = el.__mq;
    if (!state) return;
    window.clearTimeout(state.timer);
    halt(state);
    el.__mq = null;
    el.classList.remove('mq-on');
    var inner = el.firstChild;
    if (inner && inner.nodeType === 1 && inner.className === 'mq' && el.childNodes.length === 1) {
      while (inner.firstChild) el.insertBefore(inner.firstChild, inner);
      el.removeChild(inner);
    }
  }

  // Each cycle: START_PAUSE at 0, move to -distance at SPEED, END_PAUSE, again. The phase is kept by time
  // so that the app rewriting the same text (status refresh) continues the scroll instead of restarting it.
  function place(el) {
    var state = el.__mq;
    if (!state || !document.documentElement.contains(el)) return;
    window.clearTimeout(state.timer);
    state.timer = 0;
    halt(state);
    if (paused || document.hidden) return;
    var inner = state.inner;
    var distance = inner.offsetWidth - el.clientWidth;
    if (distance <= 1) { stop(el); return; }
    var move = distance / SPEED * 1000;
    var cycle = START_PAUSE + move + END_PAUSE;
    var t = (Date.now() - state.since) % cycle;
    if (t < START_PAUSE) {
      setX(inner, 0);
      state.timer = window.setTimeout(function () { place(el); }, START_PAUSE - t + 5);
    } else if (t < START_PAUSE + move) {
      var done = (t - START_PAUSE) / move;
      animate(state, -distance * done, -distance, move - (t - START_PAUSE));
      state.timer = window.setTimeout(function () { place(el); }, START_PAUSE + move - t + 5);
    } else {
      setX(inner, -distance);
      state.timer = window.setTimeout(function () { state.since = Date.now(); place(el); }, cycle - t);
    }
  }

  function isHiddenByVisibility(el) {
    if (!window.getComputedStyle) return false;
    var cs = window.getComputedStyle(el);
    return cs && cs.visibility === 'hidden';
  }

  function update(el) {
    if (paused || document.hidden) return;
    if (el.querySelector && el.querySelector('.k8-skel-line, .skel-line, .bb-skel-line')) {
      if (el.__mq) stop(el);
      return;
    }
    var width = el.clientWidth;
    if (!width || isHiddenByVisibility(el)) {
      if (el.__mq) stop(el);
      return;
    }
    var key = el.textContent + '|' + width;
    var state = el.__mq;
    var wrapped = el.firstChild && el.firstChild.nodeType === 1 && el.firstChild.className === 'mq' &&
      el.childNodes.length === 1;
    if (state && wrapped && state.key === key) return;
    var since = state && state.key === key ? state.since : Date.now();
    if (state) stop(el);
    else if (wrapped) { el.__mq = { timer: 0 }; stop(el); }
    if (el.scrollWidth <= width + 1) return;
    var inner = document.createElement('span');
    inner.className = 'mq';
    while (el.firstChild) inner.appendChild(el.firstChild);
    el.appendChild(inner);
    el.classList.add('mq-on');
    el.__mq = { key: key, inner: inner, timer: 0, since: since };
    place(el);
  }

  var pending = 0, touchPending = 0, touchQueue = [], mutating = false;
  function pauseAll() {
    paused = true;
    if (frame) { caf(frame); frame = 0; }
    moving.length = 0;
    if (pending) { window.clearTimeout(pending); pending = 0; }
    if (touchPending) { window.clearTimeout(touchPending); touchPending = 0; touchQueue.length = 0; }
    var active = document.querySelectorAll('.mq-on');
    for (var i = 0; i < active.length; i++) {
      var st = active[i].__mq;
      if (st) { window.clearTimeout(st.timer); st.timer = 0; st.anim = null; }
    }
  }
  function resumeAll() {
    paused = false;
    var active = document.querySelectorAll('.mq-on');
    for (var i = 0; i < active.length; i++) {
      if (active[i].__mq) place(active[i]);
    }
    later();
  }
  document.addEventListener('visibilitychange', function () {
    if (document.hidden) pauseAll();
    else resumeAll();
  });

  function flushBatch(elements) {
    if (paused || document.hidden || !elements.length) return;
    var dk = document.getElementById('deck');
    if (dk && dk.classList.contains('is-sliding')) { later(); return; }
    mutating = true;
    try {
      // 1패스(읽기 전용): 레이아웃 읽기를 한 번에 모아 강제 동기 레이아웃 스래싱을 막는다.
      var infos = [];
      for (var i = 0; i < elements.length; i++) {
        var el = elements[i];
        if (!el || !document.documentElement.contains(el)) continue;
        var hasSkel = !!(el.querySelector && el.querySelector('.k8-skel-line, .skel-line, .bb-skel-line'));
        if (hasSkel) { infos.push({ el: el, action: 'stop' }); continue; }
        var width = el.clientWidth;
        if (!width || isHiddenByVisibility(el)) {
          if (el.__mq) infos.push({ el: el, action: 'stop' });
          continue;
        }
        var key = el.textContent + '|' + width;
        var state = el.__mq;
        var wrapped = el.firstChild && el.firstChild.nodeType === 1 && el.firstChild.className === 'mq' &&
          el.childNodes.length === 1;
        if (state && wrapped && state.key === key) continue;
        var overflow = wrapped ? (el.firstChild.offsetWidth > width + 1) : (el.scrollWidth > width + 1);
        infos.push({ el: el, action: overflow ? 'wrap' : 'stop', key: key,
          since: state && state.key === key ? state.since : Date.now(), wrapped: wrapped });
      }
      // 2패스(쓰기 전용): 래핑·언래핑 DOM 변경을 한꺼번에 처리한다.
      var toPlace = [];
      for (var j = 0; j < infos.length; j++) {
        var it = infos[j];
        var target = it.el;
        if (target.__mq) stop(target);
        else if (it.wrapped) { target.__mq = { timer: 0 }; stop(target); }
        if (it.action !== 'wrap') continue;
        var inner = document.createElement('span');
        inner.className = 'mq';
        while (target.firstChild) inner.appendChild(target.firstChild);
        target.appendChild(inner);
        target.classList.add('mq-on');
        target.__mq = { key: it.key, inner: inner, timer: 0, since: it.since };
        toPlace.push(target);
      }
      // 3패스: 래핑 끝난 요소만 한 번에 측정·예약한다.
      for (var k = 0; k < toPlace.length; k++) place(toPlace[k]);
    } finally {
      mutating = false;
    }
  }
  function scan() {
    pending = 0;
    if (paused || document.hidden) return;
    var dk = document.getElementById('deck');
    if (dk && dk.classList.contains('is-sliding')) { later(); return; }
    var list = document.querySelectorAll(selector);
    if (list.length) flushBatch(list);
  }
  function later() {
    if (!pending && !paused && !document.hidden) pending = window.setTimeout(scan, 250);
  }
  function scheduleTouched(els) {
    for (var i = 0; i < els.length; i++) {
      if (touchQueue.indexOf(els[i]) < 0) touchQueue.push(els[i]);
    }
    if (!touchPending && touchQueue.length && !paused && !document.hidden) {
      touchPending = window.setTimeout(function () {
        touchPending = 0;
        var batch = touchQueue.slice();
        touchQueue.length = 0;
        flushBatch(batch);
      }, 50);
    }
  }
  if (window.MutationObserver) {
    // 글자가 바뀐 곳의 흐르기 칸만 다시 잰다(중복 노드는 1번만 검사, 자체 감싸기 중 재진입 차단).
    var matchesFn = Element.prototype.matches || Element.prototype.webkitMatchesSelector;
    var touched = function (records) {
      var found = [], seen = [];
      var add = function (el) { if (found.indexOf(el) < 0) found.push(el); };
      for (var i = 0; i < records.length; i++) {
        if (records[i].type === 'attributes') continue;
        var node = records[i].target;
        if (node.nodeType !== 1) node = node.parentNode;
        if (!node || seen.indexOf(node) >= 0) continue;
        seen.push(node);
        for (var up = node; up && up !== document.body; up = up.parentNode) {
          if (up.nodeType === 1 && matchesFn.call(up, selector)) { add(up); break; }
        }
        if (node !== document.body && node.querySelectorAll) {
          var inner = node.querySelectorAll(selector);
          for (var k = 0; k < inner.length; k++) add(inner[k]);
        }
      }
      return found;
    };
    new MutationObserver(function (records) {
      if (mutating || paused || document.hidden) return;
      var dk = document.getElementById('deck');
      if (dk && dk.classList.contains('is-sliding')) { later(); return; }
      for (var i = 0; i < records.length; i++) {
        var target = records[i].target;
        // class·숨김 변화(넘김 중 is-sliding 등)는 글자가 바뀐 게 아니다: 그때마다 전부 재면 넘김 첫 프레임이 끊긴다.
        if (records[i].type === 'attributes') { later(); continue; }
        // Our own wrap/unwrap is not a text change.
        if (target.nodeType === 1 && (target.className === 'mq' || /(^|\s)mq-on(\s|$)/.test(target.className))) {
          if (records[i].type === 'childList' && records[i].addedNodes.length === 1 &&
              records[i].addedNodes[0].className === 'mq') continue;
        }
        scheduleTouched(touched(records));
        return;
      }
    }).observe(document.body, { childList: true, subtree: true, characterData: true, attributes: true,
      attributeFilter: ['hidden', 'class'] });
  }
  window.addEventListener('resize', later);
  window.setInterval(scan, 10000);
  later();
  window.K8Marquee = { scan: scan };
})();
