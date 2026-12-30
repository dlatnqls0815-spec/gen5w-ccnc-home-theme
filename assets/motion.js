/* 하단바 공통. 위치·재생 상태·표지 갱신은 건너뛰고 곡이 바뀔 때만 한 번 움직인다. */
(function () {
  'use strict';
  var reduced = window.matchMedia && window.matchMedia('(prefers-reduced-motion: reduce)').matches;
  var css = document.createElement('style');
  function frames(name, from, to) {
    var rule = ' ' + name + '{from{opacity:.12;transform:' + from + '}to{opacity:1;transform:' + to + '}}';
    return '@-webkit-keyframes' + rule.replace(/transform:/g, '-webkit-transform:') + '@keyframes' + rule;
  }
  var rules = '';
  for (var d = -1; d <= 1; d += 2) {
    var suffix = d < 0 ? 'prev' : 'next';
    rules += frames('bar-' + suffix, 'translate3d(' + (d * 40) + 'px,0,0)', 'translate3d(0,0,0)');
    // 홈·지도 제목은 세로 가운데 정렬을 유지한다.
    rules += frames('bar-meta-' + suffix, 'translate3d(' + (d * 40) + 'px,-50%,0)', 'translate3d(0,-50%,0)');
  }
  css.textContent = rules +
    '.bb-key > svg, .key > svg { -webkit-transition:-webkit-transform .08s cubic-bezier(0.22,0.61,0.36,1); transition:transform .08s cubic-bezier(0.22,0.61,0.36,1) }' +
    '.bb-key:active > svg, .key:active > svg { -webkit-transform:scale(.86); transform:scale(.86) }';
  if (!reduced) document.head.appendChild(css);

  function enter(el, name, duration) {
    if (!el || reduced || document.hidden) return;
    var style = el.style;
    if (el.k8MotionTimer) {
      clearTimeout(el.k8MotionTimer);
      style.webkitAnimation = style.animation = '';
      void el.offsetWidth;
    }
    style.webkitAnimation = style.animation = name + ' ' + duration + 'ms cubic-bezier(0.22,1,0.36,1) backwards';
    el.k8MotionTimer = setTimeout(function () {
      style.webkitAnimation = style.animation = '';
      el.k8MotionTimer = 0;
    }, duration + 50);
  }

  var title = '', source = '', direction = '', until = 0;
  window.K8Motion = {
    enter: enter,
    hint: function (previous) {
      direction = previous ? 'prev' : 'next';
      until = Date.now() + 2600;
    },
    track: function (name, src, loading) {
      if (loading || reduced) return;
      // 순정 앱 위의 모서리 창에도 곡 대신 음원 이름이 먼저 올 수 있다.
      if (src && !/^(bt|usb|melon|genie|carplay|aa)$/.test(src)) name = '';
      if (name === '미디어 정보 대기' || name === '타이틀 정보 없음' || name === '재생 중인 미디어 없음') return;
      src = src || '';
      if (name === title && src === source) return;
      // 넘기는 도중 일시적으로 빈 제목이 오더라도 방향을 잃지 않는다.
      if (!name && Date.now() < until && (!src || src === source)) return;
      var move = title && name && source === src;
      title = name;
      source = src;
      var dir = Date.now() < until ? direction : 'next';
      until = 0;
      if (!move || document.hidden) return;
      var meta = document.querySelector('.bb-media-meta, #box .meta');
      if (!meta || !meta.offsetWidth) return;
      enter(meta, (meta.classList.contains('bb-media-meta') ? 'bar-meta-' : 'bar-') + dir, 180);
      enter(document.querySelector('.bb-media-thumb, #thumb, #bb-media-cover:not([hidden]), #bb-media-default:not([hidden])'), 'bar-' + dir, 180);
    }
  };
})();
