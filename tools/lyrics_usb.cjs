#!/usr/bin/env node
// 가사 USB 만들기: 유튜브 뮤직·멜론·지니의 "내 재생목록·좋아요 곡"을 모아 가사를 PC 에서 미리 받고,
// USB 의 K8Home/lyrics 에 홈 앱(StockLyrics)과 같은 형식으로 쓴다. 차에 USB 를 꽂으면 홈 앱이 가져간다.
//
//   node tools/lyrics_usb.cjs            # 한 번에: 목록 모으기 → 가사 받기 → USB 쓰기 (처음이면 로그인 창부터)
//   node tools/lyrics_usb.cjs login      # 로그인 창만 다시 열기(로그인이 풀렸을 때)
//   옵션: --out <폴더>   USB 대신 이 폴더에(시험용)     --songs <파일>  "제목 - 가수" 줄 목록 추가
//         --only ytm,melon,genie   일부만             --no-probe     읽은 페이지를 PC 에 남기지 않기
//
// 저장 형식(StockLyrics.java 와 같아야 함):
//   <hex(JavaHash("제목\n가수"))>.json   = "제목\n가수" + \0 + {"synced","plain","album"}
//   t<hex(JavaHash("\u0001"+정규화 제목))>.json = 그 키 + \0 + [{"a":[정규화 가수…],"d":초,"l":{가사}}]  (제목·가수 표기가 다를 때)
//   ../lyrics-usb.json = {"id":만든 시각 ms,"count":곡 수,…}  (차는 id 가 바뀌었을 때만 가져온다)
//
// 로그인 정보는 %LOCALAPPDATA%\k8-tools\lyrics-usb\profile (이 프로그램 전용 Edge 프로필)에만 남는다. 저장소에 넣지 말 것.
'use strict';
const fs = require('fs');
const path = require('path');
const crypto = require('crypto');
const { spawn, execFileSync } = require('child_process');

const HOME = path.join(process.env.LOCALAPPDATA || '.', 'k8-tools', 'lyrics-usb');
const PROFILE = path.join(HOME, 'profile');
const CACHE = path.join(HOME, 'cache');
const PROBE = path.join(HOME, 'probe');
const LOGIN_MARK = path.join(HOME, 'login-done');
// playwright-core: 환경변수 → 배포 묶음(이 파일 옆 node_modules) → 개발 PC(k8-tools\pw) 순
const PW = process.env.K8_PLAYWRIGHT || [
  path.join(__dirname, 'node_modules', 'playwright-core'),
  path.join(process.env.LOCALAPPDATA || '.', 'k8-tools', 'pw', 'node_modules', 'playwright-core'),
].find((p) => fs.existsSync(p)) || 'playwright-core';
const VERSION = '1.1.1';
const UA = 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36 Edg/131.0.0.0';
const NONE_RETRY_MS = 7 * 24 * 3600 * 1000;
const MAX_SONGS = 6000;

const args = process.argv.slice(2);
const opt = (name) => { const i = args.indexOf(name); return i >= 0 ? args[i + 1] : null; };
const flag = (name) => args.includes(name);
const ONLY = (opt('--only') || 'ytm,melon,genie').split(',').map((s) => s.trim());
// 화면 프로그램(lyrics_usb_app.cjs)이 setHooks 로 바꿔 끼운다.
const hooks = {
  log: (...m) => console.log(...m),
  progress: (n, total, ok, miss) => process.stdout.write(`\r  ${n}/${total}  (가사 ${ok}, 없음 ${miss})   `),
  cancelled: () => false,
  // Edge 가 바로 손을 놓았을 때(이미 열린 같은 프로필 등) 로그인이 끝났다는 신호를 기다린다
  waitLoginDone: () => { console.log('로그인을 마치고 Edge 창을 닫은 뒤 여기서 Enter 를 누르세요.'); return new Promise((r) => process.stdin.once('data', r)); },
};
const log = (...m) => hooks.log(...m);
const checkCancel = () => { if (hooks.cancelled()) throw new Error('취소했습니다'); };
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

// ───────────── 키·정규화 (StockLyrics.java 의 javaHash·norm 과 똑같아야 한다) ─────────────
function javaHash(s) {
  let h = 0;
  for (let i = 0; i < s.length; i++) h = (Math.imul(h, 31) + s.charCodeAt(i)) | 0;
  return (h >>> 0).toString(16);
}
function norm(s) {
  const base = String(s || '').normalize('NFKC').toLowerCase();
  const cut = base
    .replace(/\([^)]*\)|\[[^\]]*\]|【[^】]*】|〈[^〉]*〉/g, ' ')
    .replace(/\s(feat\.?|ft\.?|featuring)\s.*$/, '')
    .replace(/\s-\s.*$/, '');
  const out = cut.replace(/[^\p{L}\p{N}]/gu, '');
  return out || base.replace(/[^\p{L}\p{N}]/gu, '');
}
function splitArtists(a) {
  return String(a || '').split(/\s*(?:,|&|\/|·|\sx\s|\sand\s|\s?feat\.?\s|\s?ft\.?\s)\s*/i).map((x) => x.trim()).filter(Boolean);
}

// ───────────── 로그인 프로필 ─────────────
function edgePath() {
  for (const p of [
    path.join(process.env['ProgramFiles(x86)'] || '', 'Microsoft', 'Edge', 'Application', 'msedge.exe'),
    path.join(process.env.ProgramFiles || '', 'Microsoft', 'Edge', 'Application', 'msedge.exe'),
  ]) if (fs.existsSync(p)) return p;
  return 'msedge.exe';
}

/** 자동화 없이 평범한 Edge 창(전용 프로필)을 띄운다 — 구글 로그인이 자동화 브라우저를 막기 때문. 창을 닫으면 돌아온다. */
async function loginWindow(which) {
  fs.mkdirSync(PROFILE, { recursive: true });
  const urls = [];
  if (which.includes('ytm')) urls.push('https://music.youtube.com/');
  if (which.includes('melon')) urls.push('https://member.melon.com/muid/web/login/login_inform.htm');
  if (which.includes('genie')) urls.push('https://www.genie.co.kr/member/popLogin');
  log('\n[로그인] Edge 창이 열립니다. 쓰는 서비스에 로그인한 뒤 Edge 창을 모두 닫아 주세요.');
  log('        (안 쓰는 서비스 탭은 그냥 닫아도 됩니다)\n');
  const started = Date.now();
  await new Promise((resolve) => {
    const p = spawn(edgePath(), ['--user-data-dir=' + PROFILE, '--no-first-run', '--new-window', ...urls], { stdio: 'ignore' });
    p.on('exit', resolve);
    p.on('error', resolve);
  });
  if (Date.now() - started < 5000) await hooks.waitLoginDone();   // Edge 가 바로 손을 놓은 경우
  await sleep(1500);
  fs.writeFileSync(LOGIN_MARK, new Date().toISOString());
}

async function openContext() {
  let chromium;
  try { ({ chromium } = require(PW)); } catch (e) {
    throw new Error('playwright-core 를 찾지 못했습니다: ' + PW);
  }
  fs.mkdirSync(PROFILE, { recursive: true });
  return chromium.launchPersistentContext(PROFILE, { channel: 'msedge', headless: true, userAgent: UA, locale: 'ko-KR' });
}

// ───────────── 유튜브 뮤직 (InnerTube, 로그인 쿠키) ─────────────
/** 유튜브 뮤직 InnerTube 호출기. pageId 를 주면 그 브랜드 계정(채널)으로 부른다(context.user.onBehalfOfUser). */
async function ytmClient(context, anonymous) {
  const cookies = anonymous ? [] : await context.cookies('https://music.youtube.com');
  const jar = cookies.map((c) => c.name + '=' + c.value).join('; ');
  const sapisid = (cookies.find((c) => c.name === 'SAPISID') || cookies.find((c) => c.name === '__Secure-3PAPISID') || {}).value;
  const origin = 'https://music.youtube.com';
  const d = new Date(Date.now() - 3 * 86400000);
  const clientVersion = '1.' + d.toISOString().slice(0, 10).replace(/-/g, '') + '.01.00';
  let pageId = '';
  async function call(endpoint, body, legacyToken) {
    const ts = Math.floor(Date.now() / 1000);
    const headers = { 'Content-Type': 'application/json', 'User-Agent': UA, Origin: origin, 'X-Origin': origin };
    if (sapisid) {
      const hash = crypto.createHash('sha1').update(ts + ' ' + sapisid + ' ' + origin).digest('hex');
      Object.assign(headers, { Cookie: jar, 'X-Goog-AuthUser': '0', Authorization: 'SAPISIDHASH ' + ts + '_' + hash });
    }
    const ctx = { client: { clientName: 'WEB_REMIX', clientVersion, hl: 'ko', gl: 'KR' } };
    if (pageId) ctx.user = { onBehalfOfUser: pageId };
    const url = new URL(origin + '/youtubei/v1/' + endpoint + '?prettyPrint=false');
    if (legacyToken) {
      url.searchParams.set('ctoken', legacyToken);
      url.searchParams.set('continuation', legacyToken);
    }
    const r = await fetch(url.href, {
      method: 'POST', headers, body: JSON.stringify(Object.assign({ context: ctx }, body)),
      signal: AbortSignal.timeout(20000),
    });
    if (!r.ok) throw new Error('YTM HTTP ' + r.status);
    return r.json();
  }
  return { loggedIn: !!sapisid, call, setPage: (p) => { pageId = p || ''; } };
}

/** 이 Google 로그인에 딸린 채널들(기본 계정 + 브랜드 계정): [{name, handle, selected, pageId}] */
async function ytmAccounts(context) {
  const api = await ytmClient(context);
  if (!api.loggedIn) return [];
  const j = await api.call('account/accounts_list', {});
  const out = [];
  const walk = (o, fn) => { if (!o || typeof o !== 'object') return; fn(o); for (const k in o) walk(o[k], fn); };
  const text = (t) => (t && (t.simpleText || (t.runs || []).map((r) => r.text).join(''))) || '';
  walk(j, (x) => {
    if (!x.accountItem) return;
    const a = x.accountItem;
    let pageId = '';
    walk(a, (y) => { if (y.pageIdToken && y.pageIdToken.pageId) pageId = y.pageIdToken.pageId; });
    out.push({ name: text(a.accountName), handle: text(a.channelHandle), selected: !!a.isSelected, pageId });
  });
  return out;
}

/**
 * pub(시험용): [[browseId, 이름]…] 를 주면 로그인 없이 그 공개 재생목록만 읽는다(구문 분석 시험).
 * channel: 쓸 채널의 핸들 또는 이름. 비우면 저장한 곡이 가장 많은 채널을 고른다.
 */
async function ytmSongs(context, pub, channel) {
  const api = await ytmClient(context, !!pub);
  if (!api.loggedIn && !pub) return { login: false, songs: [] };
  if (pub) return ytmCollect(api, pub);
  let accs = [];
  try { accs = await ytmAccounts(context); } catch (e) { log('  채널 목록 실패: ' + e.message); }
  const want = String(channel || '').trim();
  const found = want ? accs.find((a) => a.handle === want || a.name === want) : null;
  if (want && !found) log(`  고른 채널 "${want}" 을 못 찾아 기본 채널로 읽음`);
  const first = found || accs.find((a) => a.selected) || accs[0] || null;
  const label = (a) => `${a.name}${a.handle ? ' (' + a.handle + ')' : ''}${a.pageId ? ' — 브랜드 계정' : ''}`;
  if (first) { api.setPage(first.pageId); log('  채널: ' + label(first)); }
  let r = await ytmCollect(api);
  let used = first;
  const savedCount = (result) => new Set(result.songs.filter((s) => !s.history)
    .map((s) => norm(s.title) + '\n' + norm(s.artists[0] || ''))).size;
  // 최근 기록은 자동 선택의 저장 곡 수에 넣지 않는다.
  if (!found && accs.length > 1) {
    let count = savedCount(r);
    const checkedPages = new Set([first.pageId]);
    for (const a of accs) {
      if (checkedPages.has(a.pageId)) continue;
      checkedPages.add(a.pageId);
      checkCancel();
      api.setPage(a.pageId);
      log('  다른 채널 확인: ' + label(a));
      const t = await ytmCollect(api);
      const saved = savedCount(t);
      if (t.login && (!r.login || saved > count || (!r.songs.length && t.songs.length))) {
        r = t;
        used = a;
        count = saved;
      }
    }
  }
  r.channel = used && r.songs.length ? (used.handle || used.name) : '';
  if (r.channel) log('  사용한 채널: ' + label(used));
  return r;
}

async function ytmCollect(api, pub) {
  const browse = (body, legacyToken) => api.call('browse', body, legacyToken);
  const warnings = [];
  const warn = (message) => { warnings.push(message); log('  ⚠ ' + message); };
  const walk = (o, fn) => {
    if (!o || typeof o !== 'object') return;
    if (fn(o) === false) return;
    for (const k in o) walk(o[k], fn);
  };
  const tokensIn = (o) => {
    const out = [];
    walk(o, (x) => {
      if (x.musicResponsiveListItemRenderer || x.musicTwoRowItemRenderer) return false;
      const command = x.continuationCommand;
      const legacy = x.nextContinuationData;
      if (command && command.token && (!command.request || command.request === 'CONTINUATION_REQUEST_TYPE_BROWSE')) out.push({ token: command.token });
      if (legacy && legacy.continuation) out.push({ token: legacy.continuation, legacy: true });
    });
    return out;
  };

  async function nextPage(id, next, label) {
    for (let attempt = 0; ; attempt++) {
      checkCancel();
      try {
        const page = await (next.legacy ? browse({ browseId: id }, next.token) : browse({ continuation: next.token }));
        if (page.continuationContents || page.onResponseReceivedActions || page.onResponseReceivedEndpoints) return page;
        warn(`${label} 다음 페이지의 형식을 확인할 수 없습니다.`);
        return null;
      } catch (e) {
        checkCancel();
        if (attempt === 2 || !(/HTTP (408|429|5\d\d)\b/.test(e.message) || e.name === 'TimeoutError' || e instanceof TypeError)) {
          warn(`${label} 다음 페이지를 읽지 못했습니다 (${e.message}).`);
          return null;
        }
        await sleep(600 * (attempt + 1));
      }
    }
  }

  const librarySongs = 'FEmusic_liked_videos';
  const libraryPlaylists = 'FEmusic_liked_playlists';
  const history = 'FEmusic_history';
  const lists = new Map(pub || [[librarySongs, '보관함 노래'], ['VLLM', '좋아요 표시한 곡']]);
  let res = null;
  if (!pub) try { res = await browse({ browseId: libraryPlaylists }); } catch (e) {
    if (/HTTP 40[13]/.test(e.message)) return { login: false, songs: [] };
    warn(`보관함 재생목록을 열지 못했습니다 (${e.message}).`);
  }
  const seenTok = new Set();
  for (let guard = 0; res && guard < 30; guard++) {
    walk(res, (x) => {
      const r = x.musicTwoRowItemRenderer;
      if (!r) return;
      const id = r.navigationEndpoint && r.navigationEndpoint.browseEndpoint && r.navigationEndpoint.browseEndpoint.browseId;
      const name = ((r.title || {}).runs || []).map((t) => t.text).join('');
      if (id && /^VL/.test(id) && !lists.has(id)) lists.set(id, name);
      return false;
    });
    const next = tokensIn(res)[0];
    if (!next) break;
    if (seenTok.has(next.token) || guard === 29) {
      warn('보관함 재생목록의 다음 페이지를 더 읽을 수 없습니다.');
      break;
    }
    seenTok.add(next.token);
    res = await nextPage(libraryPlaylists, next, '보관함 재생목록');
  }
  if (!pub) lists.set(history, '최근 들은 곡');
  log(`  유튜브 뮤직 목록 ${lists.size}개`);

  const songs = [];
  const parseItem = (r, id, listName) => {
    const col = (i) => ((((r.flexColumns || [])[i] || {}).musicResponsiveListItemFlexColumnRenderer || {}).text || {}).runs || [];
    const title = col(0).map((t) => t.text).join('').trim();
    if (!title) return;
    if (id === librarySongs && [r.navigationEndpoint, ...col(0).map((t) => t.navigationEndpoint)]
      .some((endpoint) => endpoint && endpoint.watchPlaylistEndpoint)) return;
    const runs = col(1);
    let artists = runs.filter((t) => {
      const be = t.navigationEndpoint && t.navigationEndpoint.browseEndpoint;
      const type = be && be.browseEndpointContextSupportedConfigs && be.browseEndpointContextSupportedConfigs.browseEndpointContextMusicConfig
        && be.browseEndpointContextSupportedConfigs.browseEndpointContextMusicConfig.pageType;
      return type === 'MUSIC_PAGE_TYPE_ARTIST' || type === 'MUSIC_PAGE_TYPE_USER_CHANNEL';
    }).map((t) => t.text.trim());
    if (!artists.length && runs.length) artists = [String(runs[0].text).split(' • ')[0].trim()];
    let sec = 0;
    const fixed = (((((r.fixedColumns || [])[0] || {}).musicResponsiveListItemFixedColumnRenderer || {}).text || {}).runs || [])[0];
    if (fixed && /^\d+(:\d+)+$/.test(fixed.text)) sec = fixed.text.split(':').reduce((a, b) => a * 60 + Number(b), 0);
    songs.push({ src: 'ytm', list: listName, title, artists, sec, history: id === history });
  };
  for (const [id, name] of lists) {
    checkCancel();
    let page;
    try { page = await browse({ browseId: id }); } catch (e) {
      checkCancel();
      warn(`${name}을(를) 열지 못했습니다 (${e.message}).`);
      continue;
    }
    // 첫 화면: 재생목록 칸(musicPlaylistShelfRenderer)만 — 아래쪽 "추천 곡" 칸은 넣지 않는다
    let shelf = null;
    if (id === history) shelf = { contents: page };   // 기록은 날짜별 칸을 모두 읽는다
    else {
      walk(page, (x) => { if (!shelf && x.musicPlaylistShelfRenderer) shelf = x.musicPlaylistShelfRenderer; return !shelf; });
      if (!shelf) walk(page, (x) => { if (!shelf && x.musicShelfRenderer) shelf = x.musicShelfRenderer; return !shelf; });
    }
    if (!shelf) continue;
    const before = songs.length;
    const readRows = (items) => walk(items, (x) => {
      if (x.musicResponsiveListItemRenderer) { parseItem(x.musicResponsiveListItemRenderer, id, name); return false; }
    });
    readRows(shelf.contents);
    let next = tokensIn(shelf)[0];
    const used = new Set();
    while (next) {
      if (used.has(next.token) || songs.length - before >= MAX_SONGS) {
        warn(`${name}의 다음 페이지를 더 읽을 수 없습니다.`);
        break;
      }
      checkCancel();
      used.add(next.token);
      await sleep(300);
      const more = await nextPage(id, next, name);
      if (!more) break;
      readRows(more);
      next = tokensIn(more)[0];
    }
    log(`    ${name}: ${songs.length - before}곡`);
  }
  return { login: true, songs, warnings };
}

// ───────────── 멜론·지니 (로그인된 페이지를 읽는다) ─────────────
const ROW_EXTRACT = {
  melon: () => {
    const out = [];
    for (const tr of document.querySelectorAll('tr')) {
      const t = tr.querySelector('.rank01 a, .rank01 span[title], a.fc_gray');
      if (!t) continue;
      const title = (t.textContent || '').trim();
      let artists = [...tr.querySelectorAll('.rank02 > a, .rank02 > span > a, #artistName > a, a.fc_mgray')].map((a) => a.textContent.trim()).filter(Boolean);
      artists = [...new Set(artists)];
      if (title) out.push({ title, artists });
    }
    return out;
  },
  genie: () => {
    const out = [];
    for (const tr of document.querySelectorAll('tr')) {
      const t = tr.querySelector('a.title');
      if (!t) continue;
      const nodes = [...t.childNodes].filter((n) => n.nodeType === 3).map((n) => n.textContent.trim()).filter(Boolean);
      const title = (nodes.length ? nodes[nodes.length - 1] : t.textContent).trim();
      const artists = [...tr.querySelectorAll('a.artist')].map((a) => a.textContent.trim()).filter(Boolean);
      if (title) out.push({ title, artists });
    }
    return out;
  },
};

/** 다음 쪽 번호 단추를 눌러 넘긴다(멜론·지니 공통: 'pag' 가 들어간 칸 안의 숫자 링크). */
async function nextPage(page, n) {
  return page.evaluate((n) => {
    const boxes = [...document.querySelectorAll('[class*="pag"], [id*="pag"], [id*="Pag"]')];
    for (const box of boxes) {
      for (const a of box.querySelectorAll('a, button')) {
        if (a.textContent.trim() === String(n)) { a.click(); return true; }
      }
    }
    return false;
  }, n);
}

// 읽은 페이지를 PC 안(%LOCALAPPDATA%\k8-tools\lyrics-usb\probe)에만 남긴다 — 사이트 구조가 바뀌어 곡을 못 찾을 때 고치는 용도.
async function probeSave(site, idx, url, html) {
  if (flag('--no-probe')) return;
  const dir = path.join(PROBE, site);
  fs.mkdirSync(dir, { recursive: true });
  fs.writeFileSync(path.join(dir, String(idx).padStart(2, '0') + '.html'), '<!-- ' + url + ' -->\n' + html);
}

async function readListPage(page, site, url, label, songs, visitIdx) {
  try {
    await page.goto(url, { waitUntil: 'domcontentloaded', timeout: 30000 });
    await page.waitForLoadState('networkidle', { timeout: 8000 }).catch(() => {});
  } catch (e) { log('    열기 실패', url, e.message); return 0; }
  let count = 0;
  const seen = new Set();
  for (let n = 2; n < 200; n++) {
    checkCancel();
    const rows = await page.evaluate(ROW_EXTRACT[site]);
    let fresh = 0;
    for (const r of rows) {
      const k = r.title + '\n' + r.artists.join(',');
      if (seen.has(k)) continue;
      seen.add(k);
      fresh++;
      songs.push({ src: site, list: label, title: r.title, artists: r.artists, sec: 0 });
    }
    count += fresh;
    if (n === 2) await probeSave(site, visitIdx, url, await page.content());
    if (!rows.length || !fresh) break;
    if (!(await nextPage(page, n))) break;
    await sleep(1500);
    await page.waitForLoadState('networkidle', { timeout: 8000 }).catch(() => {});
  }
  return count;
}

async function melonSongs(context) {
  const page = await context.newPage();
  const songs = [];
  try {
    const cookies = await context.cookies('https://www.melon.com');
    let key = (cookies.find((c) => c.name === 'keyCookie') || {}).value || '';
    if (!/^\d+$/.test(key)) {
      await page.goto('https://www.melon.com/mymusic/main/mymusicmain_list.htm', { waitUntil: 'domcontentloaded' }).catch(() => {});
      const m = (page.url() + (await page.content())).match(/memberKey=(\d+)/);
      key = m ? m[1] : '';
    }
    if (!key) return { login: false, songs };
    let idx = 0;
    const listUrl = 'https://www.melon.com/mymusic/playlist/mymusicplaylist_list.htm?memberKey=' + key;
    await page.goto(listUrl, { waitUntil: 'domcontentloaded' }).catch(() => {});
    await page.waitForLoadState('networkidle', { timeout: 8000 }).catch(() => {});
    const html = await page.content();
    await probeSave('melon', idx++, listUrl, html);
    const seqs = new Map();
    const names = await page.evaluate(() => [...document.querySelectorAll('a')].map((a) => [a.getAttribute('href') || '', a.getAttribute('onclick') || '', a.textContent.trim()]));
    for (const [href, onclick, text] of names) {
      const m = (href + ' ' + onclick).match(/plylstSeq=(\d+)|PlaylistView\w*\(\s*'?(\d+)|goMyMusicPlaylist\w*\(\s*'?(\d+)/i);
      const id = m && (m[1] || m[2] || m[3]);
      if (id && !seqs.has(id) || (id && text && !seqs.get(id))) seqs.set(id, text);
    }
    for (const m of html.matchAll(/plylstSeq[=:'"\s]+(\d{4,})/g)) if (!seqs.has(m[1])) seqs.set(m[1], '');
    log(`  멜론 재생목록 ${seqs.size}개`);
    for (const [seq, name] of seqs) {
      const n = await readListPage(page, 'melon', 'https://www.melon.com/mymusic/playlist/mymusicplaylistview_inform.htm?plylstSeq=' + seq, name || seq, songs, idx++);
      log(`    ${name || seq}: ${n}곡`);
    }
    const n = await readListPage(page, 'melon', 'https://www.melon.com/mymusic/like/mymusiclikesong_list.htm?memberKey=' + key, '좋아요', songs, idx++);
    log(`    좋아요: ${n}곡`);
    return { login: true, songs };
  } finally { await page.close(); }
}

async function genieSongs(context) {
  const page = await context.newPage();
  const songs = [];
  try {
    let idx = 0;
    const start = 'https://www.genie.co.kr/myMusic/main';
    await page.goto(start, { waitUntil: 'domcontentloaded' }).catch(() => {});
    await page.waitForLoadState('networkidle', { timeout: 8000 }).catch(() => {});
    const html = await page.content();
    await probeSave('genie', idx++, page.url(), html);
    if (/popLogin|login\.genie|로그인이 필요/.test(page.url()) || (!/로그아웃|logout/i.test(html))) return { login: false, songs };
    // 내 음악 안쪽 링크(재생목록·좋아요)만 따라간다 — 차트 등은 넣지 않는다
    const links = await page.evaluate(() => [...document.querySelectorAll('a')].map((a) => [a.href || '', a.getAttribute('onclick') || '', a.textContent.trim()]));
    const urls = new Map();
    for (const [href, , text] of links) {
      if (/genie\.co\.kr\/myMusic\//i.test(href) && !/#|javascript/i.test(href)) urls.set(href.split('#')[0], text);
    }
    for (const u of ['https://www.genie.co.kr/myMusic/likeSong', 'https://www.genie.co.kr/myMusic/myMusicPlayList']) if (!urls.has(u)) urls.set(u, '');
    // 재생목록 상세가 onclick 으로만 열리면(fnXxx('번호')) 번호를 모아 둔다 — probe 로 확인 후 주소를 맞춘다
    const albumIds = new Set();
    for (const [, onclick] of links) { const m = onclick.match(/(?:MyAlbum|PlayList|Playlist)\w*\(\s*'?(\d+)/); if (m) albumIds.add(m[1]); }
    let visited = 0;
    const queue = [...urls.entries()];
    const done = new Set();
    while (queue.length && visited < 40) {
      const [u, text] = queue.shift();
      if (done.has(u)) continue;
      done.add(u);
      visited++;
      const n = await readListPage(page, 'genie', u, text || u.replace(/^.*myMusic\//, ''), songs, idx++);
      if (n) log(`    ${text || u.replace(/^.*myMusic\//, '')}: ${n}곡`);
      // 재생목록 화면 안의 상세 링크도 한 단계 더
      const more = await page.evaluate(() => [...document.querySelectorAll('a')].map((a) => [a.href || '', a.getAttribute('onclick') || '', a.textContent.trim()]));
      for (const [href, onclick, t] of more) {
        if (/genie\.co\.kr\/myMusic\/\w*(PlayList|Playlist|Album)\w*\?/i.test(href) && !done.has(href)) queue.push([href, t]);
        const m = onclick.match(/(?:MyAlbum|PlayList|Playlist)\w*\(\s*'?(\d+)/);
        if (m) albumIds.add(m[1]);
      }
    }
    if (albumIds.size) log(`  (지니 재생목록 번호 ${albumIds.size}개 발견 — 상세 주소 미확인, --probe 결과로 맞출 예정)`);
    return { login: true, songs };
  } finally { await page.close(); }
}

// ───────────── 가사 받기 (StockLyrics.fetch 와 같은 순서: LRCLIB → NetEase) ─────────────
async function get(url) {
  for (let attempt = 0; attempt < 3; attempt++) {
    try {
      const r = await fetch(url, { headers: { 'User-Agent': 'K8ccNCHome-USB/1.0', Referer: url.includes('163.com') ? 'https://music.163.com/' : undefined }, signal: AbortSignal.timeout(12000) });
      if (r.status === 404) return null;
      if (r.status === 429) { await sleep(3000 * (attempt + 1)); continue; }
      if (!r.ok) throw new Error('HTTP ' + r.status);
      return await r.text();
    } catch (e) {
      if (attempt === 2) throw e;
      await sleep(1000 * (attempt + 1));
    }
  }
  return null;
}
const hasLyrics = (o) => o && ((o.syncedLyrics || '') !== '' || (o.plainLyrics || '') !== '');
/** 표기 별칭: "비비 (BIBI)" → 비비·BIBI, "Bam Yang Gang (밤양갱)" → Bam Yang Gang·밤양갱. 정규화한 값들. */
function variants(s) {
  const out = new Set([norm(s)]);
  const bare = String(s || '').replace(/\([^)]*\)|\[[^\]]*\]/g, ' ').trim();
  if (bare) out.add(norm(bare));
  for (const m of String(s || '').matchAll(/\(([^)]*)\)|\[([^\]]*)\]/g)) {
    const inner = (m[1] || m[2] || '').trim();
    if (inner && !/^(feat|ft|prod|with|from|inst|live|remaster|ver|version|official|audio|mv)\b/i.test(inner)) out.add(norm(inner));
  }
  out.delete('');
  return [...out];
}
const overlaps = (a, b) => a.some((x) => b.includes(x));
/** LRCLIB 결과 중: 제목 별칭이 겹치고, (길이 있으면 3초 안 | 없으면 가수 별칭이 겹치는) 것. 싱크 가사 우선. */
function best(results, sec, titles, artists) {
  let any = null;
  for (const o of results || []) {
    if (!hasLyrics(o)) continue;
    if (titles && !overlaps(variants(o.trackName || o.name), titles)) continue;
    const close = sec > 0 ? Math.abs((o.duration || 0) - sec) <= 3
      : !artists || overlaps(splitArtists(o.artistName).flatMap(variants), artists);
    if (close && o.syncedLyrics) return o;
    if (!any && close) any = o;
  }
  return any;
}
const CREDIT = /^\[[^\]]*\][ \t]*(作词|作曲|编曲|制作人|制作|混音|母带|监制|和声|吉他|贝斯|鼓|录音|出品|发行|词|曲)[^:：\n]{0,8}[:：].*(\n|$)/gm;
/** 검색용 제목: 유튜브 뮤직의 "(Official Audio)" 같은 꼬리는 뗀다. */
function searchTitle(t) {
  return t.replace(/\s*[([][^)\]]*(official|audio|video|lyric|visuali[sz]er|m\/?v|live clip|music)[^)\]]*[)\]]/gi, '')
    // 검색어가 길면 결과가 안 나온다: (feat. …)·(prod. …)·(From …) 같은 괄호는 검색에서 뺀다(제목 비교는 별칭으로 따로)
    .replace(/\s*[([]\s*(feat|ft|prod|with|from)\b[^)\]]*[)\]]/gi, '')
    .trim() || t;
}

async function lookup(song) {
  const title = searchTitle(song.title);
  const titles = variants(title);
  const artistNames = [...new Set(song.artists.flatMap((a) => [a, String(a).replace(/\([^)]*\)/g, '').trim(),
    ...[...String(a).matchAll(/\(([^)]*)\)/g)].map((m) => m[1].trim())]).filter(Boolean))];
  const artists = [...new Set(song.artists.flatMap(variants))];
  const artist = artistNames[0] || '';
  const sec = song.sec || 0;
  const API = 'https://lrclib.net/api/';
  const e = encodeURIComponent;
  const done = (hit) => ({ json: { synced: hit.syncedLyrics || '', plain: hit.plainLyrics || '', album: hit.albumName || '' },
    altArtist: hit.artistName || '', sec: Math.round(hit.duration || 0) });
  if (artist && sec > 0) {
    const b = await get(`${API}get?track_name=${e(title)}&artist_name=${e(artist)}&duration=${sec}`);
    if (b) { const o = JSON.parse(b); if (hasLyrics(o)) return done(o); }
  }
  for (const a of artistNames.slice(0, 3)) {   // 가수 표기를 바꿔 가며(비비 (BIBI) → 비비 → BIBI)
    const b = await get(`${API}search?track_name=${e(title)}&artist_name=${e(a)}`);
    const hit = b ? best(JSON.parse(b), sec) : null;
    if (hit) return done(hit);
  }
  {   // 제목만 찾고: 길이(있으면) 또는 가수 별칭으로 고른다 — "Bam Yang Gang (밤양갱)" 같은 영문 표기도 잡힘
    const b = await get(`${API}search?q=${e(title)}`);
    const hit = b ? best(JSON.parse(b), sec, titles, artists.length ? artists : null) : null;
    if (hit) return done(hit);
  }
  // NetEase
  const nb = await get(`https://music.163.com/api/search/get?type=1&limit=10&s=${e(artist ? title + ' ' + artist : title)}`);
  const list = nb ? ((JSON.parse(nb).result || {}).songs || []) : [];
  let pick = null, firstTitle = null;
  for (const o of list) {
    if (!overlaps(variants(o.name), titles) || /inst\.?\)|instrumental|karaoke|\bmr\b/i.test(o.name)) continue;
    if (!firstTitle) firstTitle = o;
    const artistOk = overlaps((o.artists || []).flatMap((x) => variants(x.name)), artists);
    if (sec > 0 ? Math.abs(o.duration / 1000 - sec) <= 3 : artistOk) { pick = o; break; }
  }
  // 가수 표기가 다를 때(아이유/IU, 노을/Noel, 박효신/朴孝信): "제목 가수"로 찾은 첫 번째 같은 제목을 믿는다.
  // 유튜브 곡 길이는 뮤직비디오·다른 판이라 몇 초 다를 수 있어 15초까지 봐준다.
  if (!pick && artist && firstTitle && (sec <= 0 || Math.abs(firstTitle.duration / 1000 - sec) <= 15)) pick = firstTitle;
  if (!pick) return { json: null };
  const lb = await get(`https://music.163.com/api/song/lyric?lv=1&id=${pick.id}`);
  const text = lb ? (((JSON.parse(lb).lrc || {}).lyric) || '').replace(CREDIT, '').trim() : '';
  if (!text) return { json: null };
  const synced = /^\s*\[\d+:\d+/.test(text);
  return { json: { synced: synced ? text : '', plain: synced ? '' : text, album: (pick.album || {}).name || '' },
    altArtist: ((pick.artists || [])[0] || {}).name || '', sec: Math.round((pick.duration || 0) / 1000) };
}

async function lyricsFor(song) {
  fs.mkdirSync(CACHE, { recursive: true });
  const file = path.join(CACHE, javaHash(song.title + '\n' + song.artists.join(', ') + '\n' + song.sec) + '.json');
  try {
    const c = JSON.parse(fs.readFileSync(file, 'utf8'));
    if (c.json || Date.now() - c.t < NONE_RETRY_MS) return c;
  } catch (_) { /* 없음 */ }
  const got = await lookup(song);
  const c = { t: Date.now(), json: got.json, altArtist: got.altArtist || '', sec: got.sec || 0 };
  fs.writeFileSync(file, JSON.stringify(c));
  return c;
}

// ───────────── USB 쓰기 ─────────────

function writeOut(root, results) {
  const dir = path.join(root, 'K8Home', 'lyrics');
  fs.mkdirSync(dir, { recursive: true });
  const files = new Map();   // 이름 → 내용
  const alias = new Map();   // 정규화 제목 → [{a,d,l}]
  const put = (key, lyr) => files.set(javaHash(key) + '.json', key + '\u0000' + JSON.stringify(lyr));
  for (const { song, json, altArtist, foundSec } of results) {
    // 차가 보내는 표기에 맞춰 몇 가지 키로 쓴다: 첫 가수 / 가수 모두(", ") / 가수 모두(" & ")
    const keys = new Set([song.title + '\n' + (song.artists[0] || '')]);
    if (song.artists.length > 1) { keys.add(song.title + '\n' + song.artists.join(', ')); keys.add(song.title + '\n' + song.artists.join(' & ')); }
    for (const k of keys) put(k, json);
    // 표기가 다를 때를 위한 제목 색인: 제목 별칭마다(괄호 안·밖), 가수 별칭과 곡 길이를 붙여서
    const a = [...new Set([...song.artists, ...splitArtists(altArtist)].flatMap(variants))];
    const d = song.sec || foundSec || 0;
    for (const nt of variants(searchTitle(song.title))) {
      if (nt.length < 2) continue;
      const list = alias.get(nt) || [];
      const same = list.find((x) => overlaps(x.a, a) || (x.d && d && Math.abs(x.d - d) <= 2));
      if (same) { same.a = [...new Set([...same.a, ...a])]; if (!same.d) same.d = d; }
      else list.push({ a, d, l: json });
      alias.set(nt, list);
    }
  }
  for (const [nt, list] of alias) {
    const key = '\u0001' + nt;
    files.set('t' + javaHash(key) + '.json', key + '\u0000' + JSON.stringify(list));
  }
  // 지난번에 이 프로그램이 쓴 것 중 이번에 없는 파일은 지운다(같은 폴더의 .json 만)
  for (const old of fs.readdirSync(dir)) if (/^t?[0-9a-f]+\.json$/.test(old) && !files.has(old)) fs.unlinkSync(path.join(dir, old));
  for (const [name, body] of files) fs.writeFileSync(path.join(dir, name), body, 'utf8');
  const manifest = { id: Date.now(), made: new Date().toISOString(), count: results.length, files: files.size, tool: 'lyrics_usb.cjs/1' };
  fs.writeFileSync(path.join(root, 'K8Home', 'lyrics-usb.json'), JSON.stringify(manifest, null, 1));
  return files.size;
}


// ───────────── 본체 ─────────────
const SITES = [['ytm', ytmSongs, '유튜브 뮤직'], ['melon', melonSongs, '멜론'], ['genie', genieSongs, '지니']];

/** 로그인 상태: 쿠키만 본다(유튜브 뮤직·멜론), 지니는 내 음악 페이지를 한 번 연다. */
async function loginStatus() {
  const out = { ytm: false, melon: false, genie: false };
  if (!fs.existsSync(PROFILE)) return out;
  const context = await openContext();
  try {
    const yc = await context.cookies('https://music.youtube.com');
    out.ytm = yc.some((c) => c.name === 'SAPISID' || c.name === '__Secure-3PAPISID');
    if (out.ytm) {
      try { out.ytmChannels = (await ytmAccounts(context)).map((a) => ({ name: a.name, handle: a.handle, selected: a.selected, brand: !!a.pageId })); } catch (_) { out.ytmChannels = []; }
    }
    const mc = await context.cookies('https://www.melon.com');
    out.melon = mc.some((c) => c.name === 'keyCookie' && /^\d+$/.test(c.value));
    const page = await context.newPage();
    try {
      await page.goto('https://www.genie.co.kr/myMusic/main', { waitUntil: 'domcontentloaded', timeout: 20000 });
      const html = await page.content();
      out.genie = !/popLogin|login\.genie/.test(page.url()) && /로그아웃|logout/i.test(html);
    } catch (_) { /* 네트워크 문제면 false */ } finally { await page.close(); }
  } finally { await context.close(); }
  return out;
}

/** 이동식 드라이브 목록 [{root,label,sizeGB,freeGB,hasK8}] */
function listDrives() {
  try {
    const out = execFileSync('powershell.exe', ['-NoProfile', '-Command',
      "Get-CimInstance Win32_LogicalDisk -Filter 'DriveType=2' | ForEach-Object { '{0}|{1}|{2}|{3}' -f $_.DeviceID, $_.VolumeName, $_.Size, $_.FreeSpace }"],
    { encoding: 'utf8', windowsHide: true });
    return out.split(/\r?\n/).map((l) => l.trim()).filter(Boolean).map((l) => {
      const [id, label, size, free] = l.split('|');
      const root = id + '\\';
      return { root, label: label || 'USB', sizeGB: +(Number(size || 0) / 1e9).toFixed(1), freeGB: +(Number(free || 0) / 1e9).toFixed(1),
        hasK8: fs.existsSync(path.join(root, 'K8Home')) };
    }).filter((d) => d.sizeGB > 0);
  } catch (_) { return []; }
}
function findUsb() {
  const d = listDrives();
  return (d.find((x) => x.hasK8) || d[0] || {}).root || null;
}

/** 곡 목록 줄: "제목 - 가수" 또는 "제목<TAB>가수" */
function parseSongLines(text, label) {
  return String(text || '').split(/\r?\n/).map((l) => l.trim()).filter((l) => l && !l.startsWith('#')).map((l) => {
    const tab = l.split('\t');
    const [title, artist] = tab.length > 1 ? tab : l.split(/\s+-\s+/);
    return { src: 'file', list: label, title: (title || '').trim(), artists: splitArtists(artist), sec: 0 };
  }).filter((x) => x.title);
}
function readSongFile(file) { return parseSongLines(fs.readFileSync(file, 'utf8'), path.basename(file)); }

/**
 * 전체 작업. opts = { sites:[…], outRoot, extraSongs:[…], ytmChannel:'@핸들'(비우면 자동 선택) }
 * 돌려줌: { total, ok, miss, files, needLogin:[…], perSite:{site:n}, missFile, lyricsDir }
 */
async function build(opts) {
  const sites = (opts.sites || []).filter((x) => SITES.some(([k]) => k === x));
  const outRoot = opts.outRoot;
  if (!outRoot) throw new Error('USB 를 찾지 못했습니다. USB 를 꽂아 주세요.');
  log('저장할 곳: ' + outRoot);
  let all = [];
  const needLogin = [];
  const perSite = {};
  const warnings = [];
  let ytmChannelUsed = '';
  const context = sites.length ? await openContext() : null;
  if (context) try {
    for (const [site, fn, label] of SITES) {
      if (!sites.includes(site)) continue;
      checkCancel();
      hooks.stage && hooks.stage('collect', site);
      log(`[${label}] 목록 모으는 중…`);
      fs.rmSync(path.join(PROBE, site), { recursive: true, force: true });
      try {
        const r = site === 'ytm' ? await fn(context, null, opts.ytmChannel) : await fn(context);
        if (!r.login) { needLogin.push(site); log('  로그인 안 됨 — 건너뜀'); continue; }
        perSite[site] = r.songs.length;
        if (site === 'ytm' && r.channel) ytmChannelUsed = r.channel;
        if (r.warnings) warnings.push(...r.warnings);
        if (!r.songs.length) log(`  곡을 못 찾음 (읽은 페이지: ${path.join(PROBE, site)})`);
        all = all.concat(r.songs);
      } catch (e) {
        if (hooks.cancelled()) throw e;
        if (site === 'ytm') warnings.push(`${label} 수집에 실패했습니다 (${e.message}).`);
        log('  실패: ' + e.message);
      }
    }
  } finally { await context.close(); }
  if (opts.extraSongs && opts.extraSongs.length) { perSite.file = opts.extraSongs.length; all = all.concat(opts.extraSongs); }
  if (!all.length) return { total: 0, ok: 0, miss: 0, files: 0, needLogin, perSite, ytmChannelUsed, warnings };

  // 같은 곡 하나로(제목·첫 가수 정규화)
  const uniq = new Map();
  for (const x of all) {
    const k = norm(x.title) + '\n' + norm(x.artists[0] || '');
    const prev = uniq.get(k);
    if (!prev) uniq.set(k, x);
    else if (!prev.sec && x.sec) prev.sec = x.sec;
  }
  const songs = [...uniq.values()].slice(0, MAX_SONGS);
  if (uniq.size > MAX_SONGS) {
    const message = `한 번에 ${MAX_SONGS.toLocaleString()}곡까지 처리할 수 있어 ${(uniq.size - MAX_SONGS).toLocaleString()}곡을 남겼습니다.`;
    warnings.push(message);
    log(message);
  }
  try { fs.mkdirSync(HOME, { recursive: true }); fs.writeFileSync(path.join(HOME, 'last-songs.json'), JSON.stringify(songs)); } catch (_) { /* 무시 */ }
  hooks.stage && hooks.stage('lyrics', '');
  log(`곡 ${all.length}개 → 겹친 것 빼고 ${songs.length}곡. 가사 받는 중…`);

  const results = [];
  let i = 0, ok = 0, miss = 0;
  const missed = [];
  async function worker() {
    while (i < songs.length && !hooks.cancelled()) {
      const x = songs[i++];
      try {
        const c = await lyricsFor(x);
        if (c.json) { ok++; results.push({ song: x, json: c.json, altArtist: c.altArtist, foundSec: c.sec || 0 }); }
        else { miss++; missed.push(x); }
      } catch (e) { miss++; missed.push(x); }
      hooks.progress(ok + miss, songs.length, ok, miss);
      await sleep(250);
    }
  }
  await Promise.all([worker(), worker(), worker()]);
  log('');
  checkCancel();
  hooks.stage && hooks.stage('write', '');
  const files = writeOut(outRoot, results);
  fs.mkdirSync(HOME, { recursive: true });
  const missFile = path.join(HOME, '가사없는곡.txt');
  fs.writeFileSync(missFile, missed.map((x) => `${x.title} - ${x.artists.join(', ')}  [${x.src}]`).join('\r\n'), 'utf8');
  const lyricsDir = path.join(outRoot, 'K8Home', 'lyrics');
  log(`완료: ${songs.length}곡 중 ${ok}곡 가사 저장 (파일 ${files}개) → ${lyricsDir}`);
  return { total: songs.length, ok, miss, files, needLogin, perSite, missFile, lyricsDir, ytmChannelUsed, warnings,
    missed: missed.slice(0, 500).map((x) => `${x.title} - ${x.artists.join(', ')}`) };
}

async function main() {
  if (args[0] === 'login') { await loginWindow(ONLY); log('로그인 저장됨. 이제 그냥 실행하면 됩니다.'); return; }
  const outRoot = opt('--out') || findUsb();
  const web = ONLY.filter((x) => SITES.some(([k]) => k === x));
  if (web.length && !fs.existsSync(LOGIN_MARK)) await loginWindow(web);
  const extra = opt('--songs') ? readSongFile(opt('--songs')) : [];
  const r = await build({ sites: web, outRoot, extraSongs: extra });
  if (r.needLogin.length && !r.total) {
    log('\n로그인이 안 된 서비스가 있어 로그인 창을 엽니다: ' + r.needLogin.join(', '));
    await loginWindow(r.needLogin);
    log('다시 실행해 주세요.');
    return;
  }
  if (r.miss) log(`가사를 못 찾은 ${r.miss}곡 목록: ${r.missFile}`);
  if (r.needLogin.length) log(`로그인이 필요한 서비스: ${r.needLogin.join(', ')}  →  "로그인" 으로 다시 실행`);
  log('USB 를 차에 꽂으면 홈 앱이 가사를 가져갑니다.');
}

if (require.main === module) {
  main().catch((e) => { console.error('\n오류:', e.message); process.exitCode = 1; });
}
module.exports = { VERSION, ytmAccounts, hooks, build, loginStatus, loginWindow, listDrives, parseSongLines, HOME, PROFILE, LOGIN_MARK, openContext, ytmSongs, melonSongs, genieSongs, javaHash, norm, variants, splitArtists, writeOut, lookup, searchTitle };
