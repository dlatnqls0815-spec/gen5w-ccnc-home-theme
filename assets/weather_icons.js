/* 1.0.19: 순정 날씨 코드(0~40) → 선 아이콘·이름. 홈(index.html)과 지도 분할 화면(split_panel.html)이 같이 쓴다.
   코드표 출처: 순정 분할 화면 RightScreenHome(docs/날씨코드.md). Chrome 30(ES5). */
(function (root) {
  'use strict';
  // 1.0.19: 순정 날씨 코드 → 그림·문구. 출처: 순정 분할 화면 RightScreenHome 의 코드표(docs/날씨코드.md).
  var WX_KEYS = ['none', 'clear', 'few', 'broken', 'overcast', 'cloudyClear', 'clearCloudy',
    'showers', 'showers', 'showers', 'cloudyRain', 'cloudyRain', 'cloudyRain', 'gettingRain', 'gettingRain',
    'rainClear', 'rainClear', 'rainClear', 'cloudySnow', 'cloudySnow', 'cloudySnow', 'gettingSnow', 'gettingSnow',
    'snowClear', 'snowClear', 'snowClear', 'rainSnow', 'rainSnow', 'rainSnow', 'gettingRainSnow', 'gettingRainSnow',
    'snowRain', 'snowRain', 'snowRain', 'gettingSnowRain', 'gettingSnowRain', 'sleetClear', 'sleetClear', 'sleetClear',
    'thunder', 'fog'];
  var WX_NAMES = {
    clear: '맑음', few: '구름 조금', broken: '구름 많음', overcast: '흐림', cloudyClear: '흐린 후 갬',
    clearCloudy: '맑은 후 흐림', showers: '소나기', cloudyRain: '흐린 후 비', gettingRain: '차차 흐려져 비',
    rainClear: '비 온 후 갬', cloudySnow: '흐린 후 눈', gettingSnow: '차차 흐려져 눈', snowClear: '눈 온 후 갬',
    rainSnow: '비 또는 눈', gettingRainSnow: '차차 흐려져 비·눈', snowRain: '눈 또는 비',
    gettingSnowRain: '차차 흐려져 눈·비', sleetClear: '비·눈 온 후 갬', thunder: '천둥 번개', fog: '안개',
    rain: '비', snow: '눈'
  };
  // 1.0.22: 내비 응답(response_weather_to_navi)의 navi_weathertype 은 위 0~40 표가 아니라 계기판용 간단 코드다.
  // 내비는 이 값을 계기판 신호 HU_CLU_P_03 weatherType 으로 그대로 넘긴다. 실차 로그에서 같은 시각 순정 날씨 문구와 맞대 본 값:
  //   0 = 맑음, 1 = 구름 많음·흐림, 2 = 비·비 온 후 갬 (2026-12-01·12-03).
  // 3 눈, 4 비 또는 눈은 아직 실차에서 못 봄(계기판 날씨 순서로 추정). 그 밖의 번호는 기온만 보인다.
  var NAVI_KEYS = ['clear', 'overcast', 'rain', 'snow', 'rainSnow'];
  var WX_CLOUD = 'M9 24H31a8 8 0 0 0 0-16a11 11 0 0 0-20.5-1.5A9 9 0 0 0 9 24z';   // 40x24 칸
  var wxMaskSeq = 0;
  // CSS 의 stroke-width 가 속성보다 우선이라, 확대·축소한 구름은 style 로 굵기를 되돌린다.
  function wxCloud(x, y, w, cls, strokeWidth, dash) {
    var s = w / 40;
    return '<path d="' + WX_CLOUD + '" transform="translate(' + x + ' ' + y + ') scale(' + s + ')"' +
      (cls ? ' class="' + cls + '"' : '') + ' style="stroke-width:' + ((strokeWidth || 2.6) / s).toFixed(2) +
      (dash ? ';stroke-dasharray:' + dash : '') + '"/>';
  }
  function wxSun(cx, cy, r) {
    var out = '<g class="wx-sun"><circle cx="' + cx + '" cy="' + cy + '" r="' + r + '"/>';
    for (var i = 0; i < 8; i++) {
      var a = i * Math.PI / 4, c = Math.cos(a), s = Math.sin(a);
      out += '<line x1="' + (cx + c * r * 1.45).toFixed(1) + '" y1="' + (cy + s * r * 1.45).toFixed(1) +
        '" x2="' + (cx + c * r * 1.95).toFixed(1) + '" y2="' + (cy + s * r * 1.95).toFixed(1) + '"/>';
    }
    return out + '</g>';
  }
  function wxMoon(cx, cy, r) {
    return '<path d="M' + (cx + r * 0.25) + ' ' + (cy - r) + 'A' + r + ' ' + r + ' 0 1 0 ' + (cx + r) + ' ' + (cy + r * 0.3) +
      'A' + (r * 0.8) + ' ' + (r * 0.8) + ' 0 0 1 ' + (cx + r * 0.25) + ' ' + (cy - r) + 'z"/>';
  }
  function wxRain(x, y, n) {
    var out = '<g class="wx-rain">';
    for (var i = 0; i < n; i++) out += '<line x1="' + (x + i * 9 + 3) + '" y1="' + y + '" x2="' + (x + i * 9) + '" y2="' + (y + 10) + '"/>';
    return out + '</g>';
  }
  function wxFlake(cx, cy) {
    return '<g class="wx-snow"><line x1="' + cx + '" y1="' + (cy - 4.5) + '" x2="' + cx + '" y2="' + (cy + 4.5) + '"/>' +
      '<line x1="' + (cx - 3.9) + '" y1="' + (cy - 2.25) + '" x2="' + (cx + 3.9) + '" y2="' + (cy + 2.25) + '"/>' +
      '<line x1="' + (cx - 3.9) + '" y1="' + (cy + 2.25) + '" x2="' + (cx + 3.9) + '" y2="' + (cy - 2.25) + '"/></g>';
  }
  // 비·눈 섞임: 'r' 비, 's' 눈 순서대로 구름 아래 한 줄.
  function wxPrecip(kinds, y) {
    var out = '', x0 = 32 - (kinds.length - 1) * 5.5;
    for (var i = 0; i < kinds.length; i++) {
      var x = x0 + i * 11;
      out += kinds.charAt(i) === 's' ? wxFlake(x, y + 5) : wxRain(x - 2, y, 1);
    }
    return out;
  }
  function wxCloudWith(kinds) {   // 위쪽 구름 + 아래 비/눈
    return wxCloud(8, 6, 48) + wxPrecip(kinds, 42);
  }
  function wxSmall(svg) { return '<g class="wx-dim" transform="scale(.5)">' + svg + '</g>'; }
  function wxBig(svg) { return '<g transform="translate(18 18) scale(.72)">' + svg + '</g>'; }
  function wxGlyph(key, night) {
    var id = 'wxm' + (++wxMaskSeq);
    var sun = night ? wxMoon(32, 32, 15) : wxSun(32, 32, 11);
    var peek = night ? wxMoon(24, 22, 11) : wxSun(23, 22, 8);
    switch (key) {
      case 'clear': return sun;
      case 'few': case 'broken':
        var front = key === 'few' ? [17, 26, 42] : [16, 24, 44];
        return '<defs><mask id="' + id + '"><rect width="64" height="64" fill="#fff"/>' +
          wxCloud(front[0], front[1], front[2], 'wx-mask', 8) + '</mask></defs>' +
          '<g mask="url(#' + id + ')"' + (key === 'broken' ? ' class="wx-dim"' : '') + '>' +
          (key === 'few' ? peek : wxCloud(4, 12, 34)) + '</g>' + wxCloud(front[0], front[1], front[2]);
      case 'overcast': return wxCloud(8, 16, 48);
      case 'cloudyClear': return wxSmall(wxCloud(8, 16, 48)) + wxBig(sun);
      case 'clearCloudy': return wxSmall(sun) + wxBig(wxCloud(8, 16, 48));
      case 'showers': return wxCloudWith('rrrr');
      case 'rain': return wxCloudWith('rrr');
      case 'snow': return wxCloudWith('sss');
      case 'cloudyRain': return wxSmall(wxCloud(8, 16, 48)) + wxBig(wxCloudWith('rrr'));
      case 'gettingRain': return wxSmall(sun) + wxBig(wxCloudWith('rrr'));
      case 'rainClear': return wxSmall(wxCloudWith('rrr')) + wxBig(sun);
      case 'cloudySnow': return wxSmall(wxCloud(8, 16, 48)) + wxBig(wxCloudWith('sss'));
      case 'gettingSnow': return wxSmall(sun) + wxBig(wxCloudWith('sss'));
      case 'snowClear': return wxSmall(wxCloudWith('sss')) + wxBig(sun);
      case 'rainSnow': return wxCloudWith('rsr');
      case 'gettingRainSnow': return wxSmall(sun) + wxBig(wxCloudWith('rsr'));
      case 'snowRain': return wxCloudWith('srs');
      case 'gettingSnowRain': return wxSmall(sun) + wxBig(wxCloudWith('srs'));
      case 'sleetClear': return wxSmall(wxCloudWith('rsr')) + wxBig(sun);
      case 'thunder': return wxCloud(8, 6, 48) + wxRain(15, 42, 1) + wxRain(42, 42, 1) +
        '<polyline class="wx-bolt" points="33,36 27,47 33,47 29,58"/>';
      case 'fog': return wxCloud(8, 6, 48) + '<line x1="10" y1="44" x2="54" y2="44"/><line x1="14" y1="51" x2="50" y2="51"/><line x1="18" y1="58" x2="46" y2="58"/>';
      case 'temp': return '<path d="M28 12a4 4 0 0 1 8 0v24.5a9 9 0 1 1-8 0z"/><circle class="wx-sun" cx="32" cy="44" r="3.5"/>' +
        '<line class="wx-sun" x1="32" y1="40" x2="32" y2="22"/>';
      default: return wxCloud(8, 16, 48, '', 2.6, '0.1 ' + (5.2 / (48 / 40)).toFixed(2));   // 정보 없음
    }
  }
  function wxSvg(key, night, cls) {
    return '<svg class="' + (cls || 'wx-ico') + '" viewBox="0 0 64 64" aria-hidden="true">' + wxGlyph(key, night) + '</svg>';
  }
  var WX_ROW_ICONS = {
    rain: '<path d="M12 3.5c3 4 5.5 7 5.5 10.5a5.5 5.5 0 0 1-11 0c0-3.5 2.5-6.5 5.5-10.5z"/>',
    sunrise: '<path d="M3 19h18M7.5 19a4.5 4.5 0 0 1 9 0M12 8v3M5.5 11.5l1.8 1.8M18.5 11.5l-1.8 1.8M2.5 16h2M19.5 16h2"/>',
    sunset: '<path d="M3 19h18M7.5 19a4.5 4.5 0 0 1 9 0M5.5 11.5l1.8 1.8M18.5 11.5l-1.8 1.8M2.5 16h2M19.5 16h2M12 7v4m-2-2 2 2 2-2"/>',
    outside: '<path d="M10 4.5a2 2 0 0 1 4 0v9.3a4 4 0 1 1-4 0z"/>'
  };

  root.K8Weather = {
    KEYS: WX_KEYS, NAMES: WX_NAMES, ROW_ICONS: WX_ROW_ICONS,
    keyFor: function (code) { return NAVI_KEYS[code] || 'none'; },   // 내비 응답 코드(실차)
    keyForSplit: function (code) { return WX_KEYS[code] || 'none'; }, // 순정 분할 화면 0~40 코드(미리보기용)
    svg: wxSvg
  };
})(window);
