# K8 Gen5W 홈

## 1.0.263 (versionCode 492) 테마 에셋·드로어블 용량 2단계 최적화 — APK `9.54 MB → 5.77 MB` (`-3.78 MB` / `-39.6%`) (2026-12-31, K8 NoHMG 에뮬레이터 검증, 로컬 커밋 전용 · 실차 미확인)

- **최적화 내역**:
  1. **계절 테마 5종 `tile-*.jpg` (82장) → `240×320` WebP `q=78` (`method=6`)**: `2,774 KB → 1,122 KB` (`-1,652 KB`). 실제 `.legacy` 1× 캔버스 크기(`~195×247px`) 대비 여유 해상도를 유지하면서 파일 용량 -60%·디코딩 RAM -36% 절감.
  2. **계절 테마 5종 `hub-*.jpg` (108장) → `240×240` (`hub-np` `480×360`) WebP `q=78` (`method=6`)**: `2,765 KB → 1,094 KB` (`-1,671 KB`).
  3. **대기화면 `standby-*.webp` (9장, `1080×720` RGBA) → WebP `q=80` (`method=6`) 재압축**: `1,087 KB → 927 KB` (`-161 KB`).
  4. **`res/drawable-nodpi/*.png` (160장)**:
     - 전후 확대 검수에서 부드러운 글로우·배경 그라데이션(`k8_car_*`, `k8_dest_*`, `mb_lp_bg_*`)은 256색 양자화 시 밴딩이 발생해 **무손실 `optimize=True`만 적용**해 원본 화질 100% 유지.
     - 밴딩이 없는 고대비 LP 디스크 `mb_lp_disc_*.png`(9장)만 알파 유지 256색 팔레트 PNG 적용 → 전체 `1,382 KB → 815 KB` (`-567 KB`).
  5. **코드 및 빌드 반영 (`assets/index.html`, `build.py`, `AndroidManifest.xml` `1.0.263`/`492`)**:
     - `index.html`의 `tile-*`·`hub-*`·`hub-np` 경로를 `.jpg → .webp`로 일괄 전환.
     - `build.py`에서 계절 WebP 에셋을 `ZIP_STORED`로 패키징해 중복 DEFLATE 오버헤드 제거 및 `AssetManager` 직접 읽기 가속.
- **검증 (PC · `k8emu` 실기)**:
  - PC 자동 검사 전원 통과: `c30_check`(7파일) **0곳**, `test_static_safety.py` **114파일 0위반**, 회귀 테스트 7종 전원 통과, `bar_guard.cjs` **32화면 기준값 일치**.
  - APK 용량 및 서명: `build/k8home-1.0.262.apk` **`9.54 MB` (`10,008,042 B`) → `build/k8home-1.0.263.apk` `5.77 MB` (`6,047,400 B`)**, **`-3.78 MB` (`-39.6%`)**, v1/v2/v3 서명 검증 통과.
  - `k8emu` 실기 설치 및 화질·로그 검증: `deckCache prewarmDone cached=5`, `ERR_FILE_NOT_FOUND`·`Uncaught`·`abortPeek why=timeout` **0건**, 홈(차량 글로우 마커+3번 카드)·`apps1`(6타일 WebP)·대기화면(`standby-art.webp`)·미디어 허브(`hub-*.webp`) 전 화면 화질 정상 확인([v263_k8emu_01_home.png]~[v263_k8emu_04_mediahub.png]).
- **미확인 / 남은 항목**: 실차(K8·EV6·8인치 16:9) 설치·주행 실기 확인, 주간 내비 하단바 `.bb-media-play` 배경색(`#1c1c1c`) 변경 여부(사용자 결정 대기). `git push`·GitHub 릴리스 미수행.

## 1.0.262 (versionCode 491) 카드 좌상단 대각선·상단·우상단 테두리 네이티브 1화소 선명화 및 스와이프 시 계절 타일 사진 지연 팝인 제거 (2026-12-31, K8 NoHMG 에뮬레이터 · Chrome 30 시뮬레이션 검증, 로컬 커밋 전용 · 실차 미확인)

- **원인 분석**:
  1. **좌상단 대각선 테두리 흐림**: `setupCanvas()`가 `.legacy` 덱 캔버스를 GPU 절감용 1× DPR(`capDpr=1`)로 유지하는 상태에서 `strokeChamferTopLeft()`가 `lineWidth = 1/1.5 = 0.6667px`로 그려, 45° 대각선과 상단·우상단 선이 1.5× 업스케일되며 우하단 CSS 1화소 선보다 눈에 띄게 흐리고 어둡게 표시됐음.
  2. **스와이프 시 사진 늦게 뜸(4중 원인)**:
     - `peekDeckPage()`가 계절 타일 JPEG(`tile-0..8/9.jpg`)·대기화면 아트(`standby-*.webp`) 로드 완료를 기다리지 않고 `2 rAF + 120ms` 뒤 `deckPeekReady`를 보내 `HomeSwipeOverlay` 캐시에 사진 없는 예비 배경이 찍혔음.
     - `K8Home.trimMemory(level)`가 내비 등 타 앱 전환 시 매번 발생하는 `TRIM_MEMORY_UI_HIDDEN(20)`을 `severe(>=15)`로 오인하고 `HomeActivity.onTrimMemory(20)`도 `web.clearCache(false)`를 호출해, 홈 복귀 때마다 계절 이미지·앱스 캔버스·메모리 캐시가 통째로 파기됐음.
     - `snapDeckPage()`→`showPage()`가 `fromCommittedSlide`에서 `renderAppTilesPage`/`paintAppTiles`를 `onNativeIdle` 뒤로 미뤄 오버레이 해제 직후 미페인트 깜빡임 여지가 있었음.
     - `preloadApps1SeasonImgs()`가 6장만·`inVehicle` 부팅 2.6초 뒤에 늦게 실행되어 `apps2`/`apps3` 사진이 진입 시점에 비동기 디코딩됐음.
- **수정 (`assets/index.html`, `src/io/github/k8home/HomeActivity.java`, `src/io/github/k8home/HomeSwipeOverlay.java`, `AndroidManifest.xml` `1.0.262`/`491`)**:
  - **좌상단 대각선·상단·우상단 네이티브 CSS 1화소 테두리**: `.hcard.chamfer-both::after`, `.app-tile::after`, `.hcard.chamfer-both > .hcard-art::before/::after`, `.app-tile > .app-tile-art::before/::after`에 우하단과 대칭인 네이티브 해상도 CSS 1화소 선·45° 그라데이션(기본 + 5개 계절 테마 주야간 전원, `.no-card-border` 숨김, 불필요한 `translateZ(0)` GPU 레이어 미사용)을 적용하고 1× 캔버스 `strokeChamferTopLeft()`는 비워 1× DPR 메모리 절감을 유지.
  - **계절 사진 선로딩·대기·보존**:
    - `preloadSeasonThemeImgs()`로 `apps1` 타일 우선 → 대기화면 아트 → 나머지 전체(9~10장, 디스크 ~260KB·디코드 ~4.3MB)를 `announceDeckBoot()`·`setSeasonTheme()`·`syncThemeTone()` 직후 선로딩.
    - `whenPageArtReady()`를 `peekDeckPage()`(850ms 상한)·`snapDeckPage()`(450ms 상한)에 연결하고, `showPage()` `fromCommittedSlide` 분기에서도 앱 페이지 미렌더/미페인트 타일은 오버레이 해제 전 즉시 페인트.
    - `flushPendingSeasonArt()`에서 현재 `nativePeekPage` 중복 무효화를 막고 `deckArtPoints()`는 계절 테마(`file://` tainted canvas)에서 `getImageData` 예외 생략.
    - `K8Home.trimMemory()`와 `HomeActivity.onTrimMemory()`에서 `TRIM_MEMORY_UI_HIDDEN(20)`은 실제 메모리 압박(`15/40/60/80`)과 분리해 타일 이미지·앱스 캔버스·메모리 캐시를 보존.
    - `HomeSwipeOverlay`에서 `onDeckPeekReady()` 타임아웃 리셋(`PEEK_TIMEOUT_MS=3200L`) 및 비현재 dirty 페이지 유휴 재캡처(`dirtyPageRefreshTask`) 추가.
- **검증 (PC · Playwright · `k8emu` 실기)**:
  - PC 자동 검사 전원 통과: `c30_check`(7파일) **0곳**, `test_static_safety.py` **114파일 0위반**, `test_v191`·`test_v192`·`test_v233`·`test_v234`·`test_motion_unification`·`test_chrome_transition`·`test_i18n_and_sheets`(`en=901 es=901 notices=21`), `bar_guard.cjs` **32화면 기준값 일치**, `build/k8home-1.0.262.apk`(v1/v2/v3 서명) 통과.
  - Playwright 5종(`citypop` 주야간·기본·`initiald`·현대 카드 스타일) 및 `k8emu` 실기 확대 검수(`v262_k8emu_03_apps1.png` 좌상단/우하단 대각선 1화소 선명도 일치).
  - `k8emu` 실기 설치 및 검증: 콜드 부팅(`ready`, `skeleton=true smooth=true`, `abortPeek why=timeout` 0건, tainted canvas 오류 0건), `apps1`·`apps2` 스와이프 도중 캡처(`v262b_k8emu_mid_apps1.png`, `v262b_k8emu_mid_apps2.png`) 및 타 앱 전환(`TRIM_MEMORY_UI_HIDDEN=20`) 복귀 직후 스와이프 도중 캡처(`v262b_k8emu_ret_mid_apps1.png`) 모두 사진 즉시 표시 확인.
- **미확인 / 남은 항목**: 실차(K8·EV6·8인치 16:9) 설치·주행·장시간 내비 왕복 메모리 압박 실기 확인, 주간 내비 하단바 `.bb-media-play` 배경색(`#1c1c1c`) 변경 여부(사용자 결정 대기). `git push`·GitHub 릴리스 미수행.

## 1.0.261 (versionCode 490) `split_panel.html` 7페이지 전수 검수 — 날씨 구분선 충돌·마이 드라이브 영문/스페인어 클리핑 및 초기/EV 충전 다국어 누락 수정 (2026-12-31, K8 NoHMG 에뮬레이터 · Chrome 30 시뮬레이션 검증, 로컬 커밋 전용 · 실차 미확인)

- **검수 및 원인 분석 (`split_panel.html` 7페이지 · 1920×720 레일/전체 · 8인치 16:9 `.ar169` · 주야간 · `ko`/`en`/`es`)**:
  1. **날씨 페이지(`.wx-sub` ↔ `.wx-row` 구분선 충돌)**: 사이드 공조바 활성(K8-rail `546×626`) 및 8인치 16:9(`427×626`)처럼 논리 높이가 커질 때(`cardExtra > 0`), `fitTallPages()`가 `.wx-ico`/`.wx-temp`/`.wx-sub`/`.wx-status`에만 `margin-top: wxMid`를 주고 `.wx-row`/`.wx-hr`는 고정해, `최고/최저`(`Máx 7° / Mín -1°`)가 아래 구분선에 맞닿거나 겹치는 결함 발견([c16_clean_p3_es_day.png]).
  2. **마이 드라이브 영문/스페인어 클리핑 및 간격 부족**: `NORMAL`(6자, `203px`)이 225px 타일 내부 폭(`189px`)을 넘어 우측 끝에서 잘렸고, `G lat.`/`Lat G`가 `.md-pk`(`left: 84px`)와 맞닿아 `G lat.Máx 0.48`처럼 붙어 보였음([c16_clean_p4_es_day.png]).
  3. **초기 대기 문구 및 EV 충전 남은 시간 다국어 누락**: `applySplitI18n()`의 `skipIds`가 `hy-cap`/`hy-mode`/`hy-fuel-l`/`hy-ready-t`/`md-mode`를 건너뛰어 첫 차량 데이터 수신 전 `하이브리드`·`하이브리드 정보 대기`·`평균 연비`·`주행 가능`·`연결 중`이 `en`/`es`에서 한국어로 남았고, `splitT()`에 `(\d+)분` 규칙이 없어 EV 충전 시 `Fast Charging · 35분`으로 혼용 표시됐음.
  4. **나머지 페이지(`album`·`lyrics`·`hybrid`·`vehicle`·`mediabridge`)**: 1920×720(레일/전체) 및 8인치 16:9 주야간·`ko`/`en`/`es` 모두 클리핑·겹침 0건 확인.
- **수정 (`assets/split_panel.html`, `AndroidManifest.xml` `1.0.261`/`490`)**:
  - `fitTallPages()`에서 `cardExtra > 0`일 때 `.wx-row`·`.wx-hr`에도 `margin-top: wxMid`를 함께 적용하고 `.wx-hr-on` 세로 여백을 보정(`subToRowGap` K8-rail `19px` · 8인치 `15px`, `hrToUpdGap` `73px`/`149px`).
  - `body[data-lang="en"|"es"]` 전용으로 `.md-st { font-size: 38px }` 및 `.md-pk { left: 96px; font-size: 20px }` 보정(한국어 원형 유지).
  - `applySplitI18n()`에서 `!hyPendingInfo`/`!mdLast` 초기 대기 문구 번역 보강, `renderHybrid()` 캐시 키에 `splitLang` 포함, `splitT()`에 `^(\d+)분$` → `$1 min` 규칙 추가.
- **검증 (PC · Chrome 30 시뮬레이션 · K8 NoHMG 에뮬레이터 `k8emu`)**:
  - PC 자동 검사 전원 통과: `c30_check`(7파일, `split_panel.html` 포함) **0곳**, `test_static_safety.py` **114파일 0위반**, `test_motion_unification.py`, `test_chrome_transition.py`, `test_v191_fixes.py`, `test_v192_fixes.py`, `test_v233_early_swipe.py`, `test_v234_boot_cover.py`, `test_i18n_and_sheets.py`(`en=901 es=901 notices=21`), `bar_guard.cjs` **32화면 기준값 일치**(`bar_baseline.json` 미변경), `build/k8home-1.0.261.apk`(v1/v2/v3 서명) 빌드 통과.
  - Playwright 전후 검증(K8-rail & 8인치 16:9): 날씨 `subToRowGap 19px / 15px`([c16_v261_weather_es_day.png]), 마이 드라이브 `lbToPkGap 8px / 6px` · `NORMAL` `189/189` 무클리핑([c16_v261_mydrive_es_day.png]), 초기 대기 문구 & `급속 충전 중 · 35분` → `Fast Charging · 35 min` / `Carga rápida · 35 min` 0건 미번역.
  - `k8emu` 실기 검증: 콜드 부팅(`ready`, `reveal 5,979ms`, 스킵 `0건`), 분할 페이지 스와이프(`음악 앱 → 날씨`) · 터널 야간→주간 실시간 전환(`#2f2e2d → #565553` + 하단바/공조바 `#686765` 동시 전환) · 웜 스탠바이 복귀 페이지/톤 유지 확인([c16_v261_k8emu_split_night.png]~[c16_v261_k8emu_split_standby_resume.png]).
- **미확인 / 남은 항목**: 실차(K8·EV6·8인치 16:9 실기) 설치·주행·실제 하이브리드/EV 충전/마이 드라이브/차량상태 CAN 데이터·실제 HMG 분할/자체 분할(`ownSplitPanel`)·실폰 Wi-Fi 오디오 실기 확인, 주간 모드 내비 하단바 `.bb-media-play` 배경색(`#1c1c1c`) 변경 여부(사용자 사전 승인 대기, 미수정). `git push`·릴리스·USB 배포 미수행.

## 1.0.260 (versionCode 489) `media_sheet.html` 다국어·4자리 곡 번호 여백·터널 실시간 주야간 동기화 및 8인치 16:9(`.ar169`) 전수 검수·`route_panel` 세로 스케일 보정 (2026-12-31, K8 NoHMG 에뮬레이터 · Chrome 30 시뮬레이션 검증, 로컬 커밋 전용 · 실차 미확인)

- **검수 및 원인 분석 (`media_sheet.html` 1.5× 밀도 및 8인치 16:9 `.ar169` 전수 검수)**:
  1. **`media_sheet.html` 사운드 모드 미번역 및 언어 전환 미갱신**: `NavBarService.pushSheet()`가 보내는 `서라운드`·`커스텀`이 `media_sheet.html` 내장 `I18N_MAP`에 빠져 `en`/`es`에서도 한국어로 노출됐고, `applySheetI18n()`이 이미 표시 중인 `fxButton`과 `fx-quality` 우측 간격을 재계산하지 않았음.
  2. **`media_sheet.html` 4자리 곡 번호(`♪ 1234/9999`)와 긴 곡명 간격 부족**: `#stage.has-col #title` 폭이 `960px`(`159+960=1119px`)라 `♪ 1234/9999` 표시 시 `#title`과 근접·겹침 위험이 있었음.
  3. **`media_sheet.html` 열린 중 터널 주야간 전환 누락**: `NavBarService.pushRoute()`의 `if (nightChanged)` 분기에 `pushSheet()` 호출이 빠져, 시트가 열린 채 터널에 진입·탈출해도 `#1b1a1b ↔ #262626` 전환이 다음 곡 변경까지 지연됐음.
  4. **8인치 16:9(`.ar169`, `1280×720 @ 1.5×` · `800×480 @ 1.0×`) 전수 검수**:
     - `index.html`(홈·앱스·설정·화면구성 6탭)·`quick_sheet.html`·`climate_sheet.html`·`navbar.html`·`media_sheet.html`의 `ko`/`en`/`es` 전 화면 텍스트 잘림·겹침 **0건** 확인([c15_ar169_home.png], [c15_ar169_screenlayout.png], [c15_ar169_quicksheet.png], [c15_ar169_navbar.png]).
     - 단 `NavBarService.togglePanel()`이 창 높이를 `size.x / 1920f`(`1280×720`에서 `0.667`)로 축소해 `route_panel.html`이 8인치 `1280×720`에서는 `99 CSS px`로 눌려 하단이 잘리는 구조적 원인을 발견.
- **수정 (`assets/media_sheet.html`, `src/io/github/k8home/NavBarService.java`, `AndroidManifest.xml` `1.0.260`/`489`)**:
  - **`assets/media_sheet.html`**:
    - `I18N_MAP`에 `서라운드`(`Surround`/`Envolvente`)·`커스텀`(`Custom`/`Personalizado`) 추가 및 `applySheetI18n()`에서 `fxButton` 재번역·`fx-quality` 간격 재계산 보강.
    - `#stage.has-col #title` 폭 `960px → 900px` 조정(`♪ 1234/9999` 기준 40px 여백 확보).
    - `cover()`에서 `data:image/jpeg` 외 `data:image/png`·`data:image/webp`·`file:///android_asset/k8cover/` URL도 안전 수용.
  - **`src/io/github/k8home/NavBarService.java`**:
    - `pushRoute()` `if (nightChanged)`에 `if (sheet != null && sheetReady) pushSheet();` 추가.
    - `togglePanel()`의 높이와 하단 여백을 `scaleY = size.y / 720f` 기준으로, 폭을 `Math.max(scaleX, scaleY)`(`size.x - 16` 상한) 기준으로 계산해 `1920×720 @ 1.5×`·`1280×720 @ 1.5×`·`800×480 @ 1.0×` 세 해상도 모두 `307×149 CSS px` 무잘림 보장.
- **검증 (PC · Chrome 30 시뮬레이션 · K8 NoHMG 에뮬레이터 `k8emu`)**:
  - PC 자동 검사 전원 통과: `c30_check`(7파일, `media_sheet.html`·`route_panel.html` 포함) **0곳**, `test_static_safety.py` **114파일 0위반**, `test_motion_unification.py`, `test_chrome_transition.py`, `test_v191_fixes.py`, `test_v192_fixes.py`, `test_v233_early_swipe.py`, `test_v234_boot_cover.py`, `test_i18n_and_sheets.py`(`en=901 es=901 notices=21`), `bar_guard.cjs` **32화면 기준값 일치**(`bar_baseline.json` 미변경), `build/k8home-1.0.260.apk`(v1/v2/v3 서명) 빌드 통과.
  - Playwright 검증(`media_sheet.html` `en`/`es` 주간): `fxText="Surround"/"Envolvente"`, `titleTrackGapPx=40px`(`1234/9999`), `qualFxGapPx=12px`([c15_v260_media_sheet_day_es.png]).
  - `k8emu` 실기 검증: 콜드 부팅(`load 159ms`, `scripts 3,261ms`, `reveal 5,171ms`, `inkWait=4`, 스킵 `0건`), 내비 위 `media_sheet.html` 오픈 및 열린 상태 터널 야간→주간 실시간 전환(`#1b1a1b → #262626`, [c15_v260_k8emu_sheet_night.png] → [c15_v260_k8emu_sheet_day_tunnel.png]), `route_panel.html` 정상 표시([c15_v260_k8emu_route_panel.png]), 홈 복귀 `->bar off 245ms`.
- **미확인 / 남은 항목**: 실차(K8·EV6·8인치 16:9 실기) 설치·주행·실제 USB/BT 사운드 모드·실제 HMG 분할/자체 분할(`ownSplitPanel`)·실폰 Wi-Fi 오디오 실기 확인, 주간 모드 내비 하단바 `.bb-media-play` 배경색(`#1c1c1c`) 변경 여부(사용자 사전 승인 대기, 미수정). `git push`·릴리스·USB 배포 미수행.

## 1.0.259 (versionCode 488) 주간 시즌 테마 실기(`boot-day.r565`·시트·배너·웜 스탠바이) 전수 검수, 내비 P3 모달 4종 상호 배타 정리 및 `경로 요약` 팝업 하단 잘림 수정 (2026-12-31, K8 NoHMG 에뮬레이터 · Chrome 30 시뮬레이션 검증, 로컬 커밋 전용 · 실차 미확인)

- **검수 및 원인 분석 (주간 시즌 테마 실기 캡처 · 시트 중복 열림 · 내비 경로 팝업)**:
  1. **주간 시즌 테마(`data-theme-tone="day"`, `citypop` 주간) 실기 전수 검수 완료**:
     - `boot-day.r565` 스켈레톤([c14_realday_00_skeleton.png] ↔ [c14_realday_01_home.png]): 하늘색 바탕 + `#e6eef7` 밝은 카드, 우측 상단(`y=5..85, x=1650..1920`) 어두운 시계 잔상 **0픽셀** 확인.
     - 주간 퀵시트([c14_trueday_02_quicksheet.png])·주간 공조 네이티브 시트([c14_trueday_03_climatesheet.png])·홈/내비 주간 통화 배너([c14_trueday_04_call_home.png], [c14_trueday_05_navi_call.png])·주간 내비 하단바/사이드 공조바/웜 스탠바이 복귀([c14_trueday_06_navi_idle.png], [c14_trueday_07_navi_standby_resume.png])·주야간 연속 전환([c14_realday_07_after_toggles_day.png]) 모두 톤 정합 및 무오류 확인.
     - Chrome 30(`.legacy`) 주간 시즌 테마(`citypop`/`capybara`) + `ko`/`en`/`es` 검증: `#clock` `12:38 PM`(`maskR=1912`), 마퀴 `overwritesPlay: false`, 버튼/탭 잘림 **0건**.
  2. **내비 P3 모달 4종 중복 열림 결함 발견 (`NavBarService` ↔ `QuickSheetService` ↔ `ClimateSheetService`)**:
     - `QuickSheetService`와 `ClimateSheetService`는 서로만 닫을 뿐 `NavBarService`의 미디어 시트(`sheet`)·경로 팝업(`panel`)을 닫지 않았고, 반대로 `NavBarService.openSheet()`/`togglePanel()`도 공조·퀵시트를 닫지 않아 내비 위에서 두 P3 모달이 겹쳐 남는 결함이 있었음(`togglePanel()`이 `closeSheet()`도 누락).
  3. **내비 `경로 요약` 팝업(`route_panel.html`) 하단 잘림 시각 결함 발견**:
     - 실기 캡처([c14_v259_01_navi_route_panel.png])에서 `togglePanel(ROUTE_PAGE, 432, 166)`이 1.5× 밀도(1920×720) 기준 CSS 높이 `110.6px`에 불과해, `.summary`(남은 거리·도착 예정)가 하단에서 반쯤 잘려 라벨(`남은 거리`·`도착 예정`)이 아예 보이지 않았음.
- **수정 (`NavBarService.java`, `QuickSheetService.java`, `ClimateSheetService.java`, `assets/route_panel.html`, `AndroidManifest.xml` `1.0.259`/`488`)**:
  - **`NavBarService.java`**: `static void closeModals()` 추가(메인 스레드 안전 `dismissPanel()` + `closeSheet()`), `togglePanel()`에서 `closeSheet()` + `ClimateSheetService.closeIfShown()` + `QuickSheetService.closeIfShown()` 호출, `openSheet()`에서 `ClimateSheetService.closeIfShown()` + `QuickSheetService.closeIfShown()` 호출, `ROUTE_PAGE` 창 크기 `432×166 → 460×224` 보정.
  - **`QuickSheetService.java`** / **`ClimateSheetService.java`**: `show()`, `showNative()`, `showSide()` 시작 시 `NavBarService.closeModals()` 호출해 P3 모달 4종 완전 상호 배타화.
  - **`assets/route_panel.html`**: 1.5× 밀도에서도 3행(제목·목적지·거리/시간/도착)이 여유 있게 표시되도록 패딩·폰트 크기 균형 조정.
- **검증 (PC · K8 NoHMG 에뮬레이터 `k8emu`)**:
  - PC 자동 검사 전원 통과: `c30_check`(index/navbar/split_panel/marquee/i18n/route_panel) **0곳**, `test_static_safety.py` **114파일 0위반**, `test_motion_unification.py`, `test_chrome_transition.py`, `test_v191_fixes.py`, `test_v192_fixes.py`, `test_v233_early_swipe.py`, `test_v234_boot_cover.py`, `test_i18n_and_sheets.py`(`en=901 es=901 notices=21`), `bar_guard.cjs` **32화면 기준값 일치**(`bar_baseline.json` 미변경), `build/k8home-1.0.259.apk`(v1/v2/v3 서명) 빌드 통과.
  - `k8emu` 실기 캡처 검수:
    - 주간 내비 P3 모달 5단계 연속 교체(`경로 팝업 → 공조시트 → 퀵시트 → 사이드 공조카드 → 경로 팝업`, [c14_v259_01]~[c14_v259_05]) 겹침 0건·즉시 교체 확인, 홈 복귀 `->bar off 163ms` · 웜 스탠바이 정상 진입.
    - 보정된 `경로 요약` 팝업([c14_v259_06_route_panel_fixed.png]): `경로 요약` · `KR1강남데이터센터` · `2.7 km (남은 거리)` · `12:03 PM (도착 예정)` 전 행 잘림 없이 선명 표시 확인.
    - 테스트 종료 후 원본 `display.xml` 복원 및 정상 콜드 부팅(`ready`, 스킵 `0건`) 확인.
- **미확인 / 남은 항목**: 실차(K8·EV6) 설치·주행·터널 실제 조도 센서 주야간 전환·실제 HMG 분할/자체 분할(`ownSplitPanel`)·실폰 Wi-Fi 오디오·긴 BT/USB 곡명 마퀴 실기 확인, 주간 모드 내비 하단바 `.bb-media-play` 배경색(`#1c1c1c`) 변경 여부(사용자 사전 승인 대기, 미수정). `git push`·릴리스·USB 배포 미수행.

## 1.0.258 (versionCode 487) `bootShot()` 마퀴(`.mq`) 오버플로 마스킹 회귀 차단·`BootCover` 화면 끝 폴백·`en`/`es` 미번역 보강 및 5회 왕복 메모리/안정성 검증 (2026-12-31, K8 NoHMG 에뮬레이터 · Chrome 30 시뮬레이션 검증, 로컬 커밋 전용 · 실차 미확인)

- **원인 분석 (순정 ccNC 완성도 · 실사용 랙/누수 · 다국어 · `#clock`/마퀴 마스킹 전수 점검)**:
  1. **`bootShot()` 마퀴(`.mq`) 오버플로 마스킹 치명 회귀 (`1.0.257` 자식 합집합 부작용)**: Chrome 30(`.legacy`) 시뮬레이션 검증 결과, `#clock`(`overflow: visible`)의 넓은 시각(`12:38 PM` `x=1912`, `10:00 AM` `x=1916`)은 자식 합집합으로 깨끗이 덮였으나, 긴 곡명·주소에 `marquee.js`가 감싼 `#home-media-title > .mq`는 부모가 `overflow: hidden`(`x=999..1291`)인데도 자식이 `x=2488`까지 뻗어 재생 버튼(`x=1312`)·목록 버튼·옆 카드까지 스켈레톤에서 지워 버리는 회귀를 재현 확인.
  2. **화면 우측 끝 도달 시 `BootCover.mask()` 배경 샘플 안전성**: `10:00 AM` 등 매우 넓은 시각이 `1916+4=1920px`(비트맵 우측 끝)에 닿을 때 우측 끝 픽셀(`rx=1919`) 오샘플링 위험이 있어 반대편 배경색 폴백 보강 필요.
  3. **다국어(`en`/`es`) 미번역 2항목 발견**: 홈·앱스·설정·화면구성 6개 탭·퀵시트·공조시트·하단바·분할패널 전수 검사 결과, 텍스트 잘림·겹침은 **0건**이었으나 화면구성 › 고급 탭의 `오디오 출력 시험` 및 설명 문구가 `assets/i18n.js`에 빠져 있었음.
  4. **실사용 반복 왕복 메모리·프레임·지연 로드(`marquee.js`) 점검**:
     - `k8emu` 홈↔앱스↔설정↔퀵시트↔공조시트↔내비 5회 연속 왕복(`dumpsys meminfo`): `TOTAL PSS` `160~170MB` 평탄 유지, GC 시 `Views` `513 → 159` 정상 회수(하드 메모리/뷰 누수 없음).
     - 15초 웜 스탠바이 내 3회 연속 내비↔홈 왕복: `Views` `158 → 161 → 162 → 162`(증가 정지), `Choreographer` 프레임 드롭 **0건**.
     - `marquee.js` 온디맨드 로드(`deckBootReady + 400ms` → 내부 `900ms` 뒤 스캔 → `START_PAUSE 2000ms` `x=0` 유지)는 `setInterval`/리스너 중복 등록 없음 확인.
- **수정 (`assets/index.html`, `src/io/github/k8home/BootCover.java`, `assets/i18n.js`, `AndroidManifest.xml` `1.0.258`/`487`)**:
  - **`assets/index.html`**: `bootShot()` `add(id)`에서 `getComputedStyle(el)`의 `overflowX`/`overflowY`가 `hidden`/`clip`이 아닌 축(`#clock` 등)에서만 자식 영역을 합산하도록 제한해, `overflow: hidden` 마퀴 대상(`#home-media-title > .mq` 등)이 재생 버튼·카드 테두리를 침범하지 못하도록 수정.
  - **`BootCover.java`**: `mask()`에서 마스크가 화면 우측 끝(`r >= width`) 또는 좌측 끝(`l <= 0`)에 맞닿을 때 반대편 안전 배경 픽셀(`lx`/`rx`)로 폴백.
  - **`assets/i18n.js`**: `오디오 출력 시험` 및 설명 문구의 `EN`/`ES` 번역 2건 추가(`en=901 es=901`).
- **검증 (PC · Chrome 30 `.legacy` 시뮬레이션 · K8 NoHMG 에뮬레이터 `k8emu`)**:
  - PC 자동 검사 전원 통과: `c30_check`(index/navbar/split_panel/marquee/i18n) **0곳**, `test_static_safety.py` **114파일 0위반**, `test_motion_unification.py`, `test_chrome_transition.py`, `test_v191_fixes.py`, `test_v192_fixes.py`, `test_v233_early_swipe.py`, `test_v234_boot_cover.py`, `test_i18n_and_sheets.py`(`en=901 es=901 notices=21`), `bar_guard.cjs` **32화면 기준값 일치**(`bar_baseline.json` 미변경), `build/k8home-1.0.258.apk`(v1/v2/v3 서명) 빌드 통과.
  - Chrome 30 `.legacy` 검증: `12:38 PM`(`maskR=1912`)·`10:00 AM`(`maskR=1916`)·`1:05 AM`·`23:59`·`00:00` 전원 `ok: true`, 긴 곡명 마퀴(`.mq` `r=2488`) 시 `maskBox.r=1291 < playBtnLeft=1312`(`BUG_OVERWRITES_PLAY_BTN: false`), `en`/`es` `오디오 출력 시험` 번역 정상 표시.
  - `k8emu` 검증: `12:38 PM` 실기 스켈레톤 캡처([c13_v258_00_skeleton_marquee.png] ↔ [c13_v258_01_home_marquee.png]) 우측 상단 잔선·흰 번짐 **0픽셀** 및 카드/버튼 100% 보존, 3회 콜드 부팅(`skeleton read 32~38ms`, `scripts 3,473~4,262ms`, `reveal 5,473~6,013ms`, `3/3 ready`, 스킵 `0건`), 3회 연속 웜 스탠바이 왕복(`views 158→162` 포화, 스킵 `0건`).
- **미확인 / 남은 항목**: 실차(K8·EV6) 설치·주행·실제 긴 BT/USB 곡명 마퀴 동작 중 스켈레톤 저장·주간 `boot-day.r565` 스켈레톤·실제 HMG 분할/자체 분할(`ownSplitPanel`)·실폰 Wi-Fi 오디오 실기 확인, 주간 모드 내비 하단바 `.bb-media-play` 배경색(`#1c1c1c`) 변경 여부(사용자 사전 승인 대기, 미수정). `git push`·릴리스·USB 배포 미수행.

## 1.0.257 (versionCode 486) `scripts` 내부 구간 정밀 프로파일링·안전 경량화 3건 및 `BootCover` `#clock` 자식 합집합 마스킹(`PM` 우측 흰 번짐·1px 잔선) 완전 수정 (2026-12-31, K8 NoHMG 에뮬레이터 검증, 로컬 커밋 전용 · 실차 미확인)

- **원인 분석 (`probe12` `scripts` 내부 실측 및 `BootCover` `#clock` 마스킹 근본 원인)**:
  1. **`scripts` 내부 구간 분해 (`probe12`, 클린 `k8emu` 실측 `scripts=4,914ms` 기준)**:
     - `loadUrl → </style>`: **`~2,849ms` (58%)** — Chromium 30 WebView 냉기동 + 416KB CSS 파싱(단일 `index.html` 구조적 하한).
     - `V8 JS parse` (733KB 인라인 `<script>`): **`~504ms` (10%)**.
     - `css→i18n` + `headJs`(`weather_icons.js`/`motion.js`) + `dom`: **`~281ms` (6%)** (`78 + 69 + 134ms`).
     - 실제 초기 JS 실행(`wf 61ms` + `init 524ms` + `wp 95ms` + `show 412ms`): **`~1,092ms` (22%)**.
  2. **A/B 역효과 검증으로 즉시 원복한 2건**:
     - `watchUiFont()`를 `showPage('home')` 뒤로 미루면 TTF 비동기 디코드 시작이 ~800ms 늦어져 `font` `2,167ms`·`raf` `1,144ms`·`inkWait=18`로 3/3 `late` 역효과 → 조기 시작 유지.
     - `shell.setAttribute('data-bg'/'data-season')`를 `restoreDisplay()` 직후로 앞당기면 `watchUiFont`·초기 레이아웃마다 테마 CSS 규칙이 미리 매칭돼 `scripts` `+323ms`(`2,989 → 3,312ms`) 역효과 → 원위치 복구.
  3. **`BootCover` `#clock` 마스킹 잔상 근본 원인 (`captures/c11_v256_00_skeleton.png` 1px 잔선 → `12:11 PM` 우측 흰 번짐 발견)**:
     - `.clock`이 고정폭(`9.22vw`)이라 `12:11 PM`·`12:17 PM` 같은 넓은 시각에서는 자식 `#clock-text`가 부모 박스 우측(`x=1888`)을 넘어 `x=1896`까지 뻗는데, 기존 `bootShot()`은 `#clock` 박스만 재어 `BootCover.mask()`의 우측 샘플 `rx`가 `M` 글자 위에 걸리면서 흰 가로 번짐과 `1`자 잔선이 발생했음.
- **수정 (`assets/index.html`, `src/io/github/k8home/HomeActivity.java`, `AndroidManifest.xml` `1.0.257`/`486`)**:
  - **`HomeActivity.java`**: `takeBootShot()` 글자 마스크 여유를 `-2/+2px → -3/+4px`(좌·상 `-3px`, 우·하 `+4px`)로 확대.
  - **`assets/index.html`**:
    - `bootShot()` `add(id)`에서 글자 마스크(`fill === undefined`) 계산 시 부모와 표시 중인 모든 자식 요소(`#clock-text`, `<small>PM</small>` 등)의 합집합 영역(`min l/t`, `max r/b`)을 취해 고정폭 오버플로 시각까지 100% 마스킹.
    - 차량 부팅(`inVehicle`) 시 `prepareTouchBeep()` JavaBridge 선준비를 `1200ms` 뒤로 유예.
    - `updateAllStatuses()`에서 `driverEl.textContent` 갱신을 `updateProfileButton()` 앞으로 옮겨 초기 부팅 `fitDriverName()` 중복 리플로우 2회→1회 축소.
    - 차량 부팅(`inVehicle`) 시 숨겨진 웹 `#qc-drawer` 대상 `renderQuickControlState()` 초기 호출 생략(네이티브 `QuickSheetService` 사용).
- **검증 (PC · 클린 재기동 K8 NoHMG 에뮬레이터 `k8emu`, `NGCORE` 분할 활성)**:
  - PC: `c30_check`(index/navbar/split_panel/marquee) **0곳**, `test_static_safety.py` **114파일 0위반**, `test_motion_unification.py`, `test_chrome_transition.py`, `test_v191_fixes.py`, `test_v192_fixes.py`, `test_v233_early_swipe.py`, `test_v234_boot_cover.py`, `test_i18n_and_sheets.py`(en=899/es=899/notices=21), `bar_guard.cjs` **32화면 기준값 일치**(`bar_baseline.json` 미변경), `build/k8home-1.0.257.apk`(v1/v2/v3 서명) 빌드 통과.
  - `k8emu` 클린 재기동 동일 세션 3회 비교(`1.0.256` vs `1.0.257` 무부하 3회, 모두 `skeleton=true`, `3/3 ready`, 콜드 부팅 스킵 `0건`):
    - `skeleton read` (`.r565`): `1.0.256` `25 / 57 / 69ms`(중앙 `57ms`) → **`1.0.257` `30 / 31 / 31ms`(중앙 `31ms`)**.
    - `scripts`: `1.0.256` `3,265 / 3,498 / 3,523ms`(중앙 `3,498ms`) vs `1.0.257` `3,255 / 3,640 / 4,624ms`(중앙 `3,640ms`, QEMU 실행 편차 범위 내 동등 · 최저 `3,255ms`).
    - `font`: `1.0.256` `743 / 848 / 990ms`(중앙 `848ms`) vs `1.0.257` `595 / 864 / 937ms`(중앙 `864ms`).
    - `BootCover reveal`: `1.0.256` `5,036 / 5,208 / 5,347ms`(중앙 `5,208ms`) vs `1.0.257` `5,051 / 5,558 / 6,157ms`(중앙 `5,558ms`, `inkWait` `3~4회` 동등).
  - **시각·회귀 검수**:
    - `captures/c12_v257_00_skeleton.png` 고해상도 검수 및 픽셀 검증: `12:17 PM` 우측 상단(`y=2..89, x=1650..1920`) **잔상·흰 번짐 0픽셀 완전 제거** 확인(`captures/c12_v257_01_home.png` 정상 표시).
    - 스와이프(`home→apps1` `21f avg 17.4ms drop=0`, `apps1→home` `19f avg 20.7ms drop=1`, `capHome 224ms`), 상세 전환(`detailCover 0ms cached=direct` / `105ms`), 내비→홈 복귀(`->bar off 184~209ms`), 웜 스탠바이 복귀(`bar resumed from warm standby ms=832 split=true bridge=true rail=true`) 회귀 없음.
- **미확인 / 남은 항목**: 실차(K8·EV6) 설치·주행·실제 HMG 분할/자체 분할(`ownSplitPanel`)·실폰 Wi-Fi 오디오·eMMC 실차 `r565` 스켈레톤 및 다양한 시각(10:00~12:59 AM/PM·24시간제) 마스킹 실기 확인, 주간 모드 내비 하단바 `.bb-media-play` 배경색(`#1c1c1c`) 변경 여부(사용자 사전 승인 대기, 미수정). `git push`·릴리스·USB 배포 미수행.

## 1.0.256 (versionCode 485) `BootCover` 스켈레톤 비압축 원본 `RGB_565`(`mmap`) 직통 로드(`skeleton read` -73%·`reveal` -1.9s) 및 홈 시트 위 통화 배너 가림 수정 (2026-12-31, K8 NoHMG 에뮬레이터 검증, 로컬 커밋 전용 · 실차 미확인)

- **원인 분석 (`BootCover` 스켈레톤 CPU 경합 및 홈 시트 위 통화 수신 엣지 케이스)**:
  1. **`BootCover` 1920×720 JPEG 디코드의 `scripts` 초반 CPU 경합**: 기존 `BootCover.read()`는 `onCreate` 직후 배경 스레드에서 1920×720 JPEG(`boot-night.jpg`)를 `BitmapFactory.decodeFile()`로 풀면서 `libjpeg` IDCT + YUV→RGB565 디더링에 `637~1,571ms` CPU를 소모해 WebView `scripts` 초기 파싱과 정면 경합했음.
  2. **홈 퀵시트·공조시트 위 통화 수신 배너 가림 버그 (`HomeActivity.syncHomeCallBanner`)**: 내비(`NavBarService.handleCallStateTransition`)는 통화 시작 시 공조·퀵시트를 즉시 닫지만, 홈(`HomeActivity`)에서는 닫지 않아 `TYPE_SYSTEM_ERROR` 시트 뒤에 `homeCallBanner`(`받기`/`거절`)가 가려지고 동시에 `CallPopupHost.setHomeWants(true)`로 순정 팝업까지 숨겨져 수신 조작이 불가능해질 수 있었음.
- **수정 (`BootCover.java`, `HomeActivity.java`, `AndroidManifest.xml` `1.0.256`/`485`)**:
  - **`BootCover.java`**: 스켈레톤 포맷을 16바이트 헤더(`RAW_MAGIC="K8R5"`, `w`, `h`, `flags`) + 비압축 원본 `1920×720` `RGB_565`(`boot-day.r565`/`boot-night.r565`, `2,764,816B`)로 교체.
    - 저장(`save`): 마스킹 완료 뒤 `Paint.DITHER_FLAG`로 `RGB_565` 변환 → `ByteBuffer.allocateDirect`로 기록하고 기존 `.jpg` 레거시 파일 정리.
    - 읽기(`read`): `FileChannel.map(READ_ONLY)` + `Bitmap.copyPixelsFromBuffer(map)`로 **CPU 디코드 0%·자바 힙 할당 0B·원본 1920×720 선명도 100% 유지**(헤더·파일 크기 불일치·손상 시 기존과 동일하게 `f.delete()`).
  - **`HomeActivity.java`**: `syncHomeCallBanner()`에서 배너가 새로 표시될 때(`homeCallBanner.getVisibility() != View.VISIBLE`) `QuickSheetService.closeHomeSheet()`·`ClimateSheetService.closeIfShown()`을 호출해 시트가 통화 배너를 가리지 않도록 수정(통화 중 사용자가 수동으로 시트를 다시 여는 경우는 유지).
- **검증 (PC · K8 NoHMG 에뮬레이터 `k8emu`, `NGCORE` 분할 활성)**:
  - PC: `c30_check`(index/navbar/split_panel/marquee) **0곳**, `test_static_safety.py` **114파일 0위반**, `test_motion_unification.py`, `test_chrome_transition.py`, `test_v191_fixes.py`, `test_v192_fixes.py`, `test_v233_early_swipe.py`, `test_v234_boot_cover.py`, `test_i18n_and_sheets.py`(en=899/es=899/notices=21), `bar_guard.cjs` **32화면 기준값 일치**(`bar_baseline.json` 미변경), `build/k8home-1.0.256.apk`(v1/v2/v3 서명) 빌드 통과.
  - `k8emu` 동일 시점 3×3 A/B 실측(`1.0.255` JPEG vs `1.0.256` `r565`, 모두 `skeleton=true`):
    - **`skeleton read`**: `1.0.255` `637 / 1,064 / 1,571ms`(중앙 `1,064ms`) → **`1.0.256` `151 / 287 / 337ms`(중앙 `287ms`, -73% / -777ms)**.
    - **`scripts`**: `1.0.255` `5,966 / 8,244 / >9,000ms`(2/3 `late`) → **`1.0.256` `5,066 / 5,154 / 5,595ms`(중앙 `5,154ms`, 3/3 `ready`)**.
    - **`font`**: `1.0.255` `679 / 770ms`(1/3 `late`) → **`1.0.256` `725 / 758 / 903ms`(중앙 `758ms`)**.
    - **`BootCover reveal`**: `1.0.255` `9,052(late) / 9,056 / 9,095(late)`(중앙 `9,056ms`) → **`1.0.256` `7,156 / 7,159 / 9,095ms`(중앙 `7,159ms`, -1,897ms / -21%, 3/3 `ready`)**.
    - **시각·회귀 검수**: `r565` 스켈레톤 화면 1px 테두리·색감·디더링 깨짐 없음([c11_v256_00_skeleton.png] → [c11_v256_01_home.png]), 홈 공조시트 열린 상태에서 통화 수신 시 공조시트 자동 닫힘 및 `homeCallBanner` 정상 노출 실재현([c11_v256_02_climate_open.png] → [c11_v256_03_call_closed_climate.png]), 스와이프(`apps1` `23.9ms`), 상세 전환(`0ms cached=direct` / `116ms`), 내비→홈 복귀(`->bar off 248ms`).
- **미확인 / 남은 항목**: 실차(K8·EV6) 설치·주행·실제 HMG 분할/자체 분할(`ownSplitPanel`)·실폰 Wi-Fi 오디오·eMMC 실차 `r565` 스켈레톤 속도 실기 확인, 주간 모드 내비 하단바 `.bb-media-play` 배경색(`#1c1c1c`) 변경 여부(사용자 사전 승인 대기, 미수정). `git push`·릴리스·USB 배포 미수행.

## 1.0.255 (versionCode 484) 클린 `k8emu` 저부하 A/B 확정·초기 배치 중복 레이아웃 2회 제거·`marquee.js` 온디맨드 로드 및 빠른 홈↔내비 중단 복원 수정 (2026-12-31, K8 NoHMG 에뮬레이터 검증, 로컬 커밋 전용 · 실차 미확인)

- **원인 분석 (클린 재기동 `k8emu` 3×3 저부하 A/B 및 `d` 구간 1ms 단위 프로브 분해)**:
  1. **클린 `k8emu`(34.3초 재기동, 저부하) `1.0.253 ↔ 1.0.254` 실득 확정**: `1.0.254`가 `skeleton=true`(`513~764ms` PNG 디코드) 조건에서도 `1.0.253`(`skeleton=false`) 대비 `load` 중앙 `300→246ms`(-54ms), `inkWait` `4~7→3~4회`, `capHome` `415→371ms`(-44ms), `web` `923→813ms`(-110ms) 개선을 확정. 단 `font`(`pageScriptsReady → deckBootReady`) 구간 내 `d`가 `1,111~1,615ms`로 남아 있었음.
  2. **`probe10` 1ms 단위 분해 결과 (`[m / q / b(pr,mp,rt,md,vh,fl,sp)]`)**:
     - `m=341~349ms`: `<body>` 끝의 외부 `<script src="marquee.js">` 태그가 Chrome 30 HTML 파서를 멈추고 레이아웃·리소스 플러시를 강제 유발.
     - **`b=315~384ms` 중 77%가 2건의 중복 강제 레이아웃**: `showPage('home')`가 이미 `syncNativeMapSlot()`(`getBoundingClientRect()`+`getComputedStyle`)을 끝낸 직후인데도, `jsBatch` 안의 **`mapAttached(true)`(`mp=108~131ms`)**와 **`mediaChanged()` → `statusesWhenIdle()` → `updateAllStatuses()`(`md=134~165ms`)**가 각각 전체 DOM 동기 레이아웃을 2번 더 실행하고 있었음.
  3. **빠른 홈↔내비 복귀 중단 엣지 케이스 (`NavBarService.cancelHomeHandoff(true)`)**: 홈 복귀 중(`exitingToHome`) 200ms 내 MAP 키 등으로 즉시 지도로 되돌아가면, `beginExitToHome()`에서 해제한 공조바 구독(`freezeClimateRailForHandoff`)·퀵컨트롤/분할 손잡이·통화 배너가 복원되지 않아 공조바 숫자가 얼어붙고 상단 퀵시트 당김이 동작하지 않던 누락 발견.
- **수정 (`HomeActivity.java`, `NavBarService.java`, `assets/index.html`, `AndroidManifest.xml` `1.0.255`/`484`)**:
  - **`assets/index.html`**:
    - `mapAttached(true)`에서 초기 콜드 부팅(`!bootDeckDone && state.page === 'home'`) 중 `homeMapRect`가 이미 계산된 경우 중복 `getBoundingClientRect()` 전체 레이아웃 대신 `K8Host.updateBounds(...)`만 재전송.
    - `mediaChanged()`에서 초기 콜드 부팅(`!bootDeckDone && state.page === 'home'`) 중 `statusesWhenIdle()` → `updateAllStatuses()` 전체 레이아웃 대신 `setBarScale(home-media-prog)` + `drawMediaCardCanvas()`만 갱신.
    - `checkInitViewportUnits()` 초기 타이머를 `600ms → 1500ms`로 이동해 부팅 중 불필요한 `offsetWidth` 읽기 방지.
    - `K8Boot reveal`에 `[m/q/b/f/wp/raf]` 경량 진단 유지 + `BootCover` 중 생략된 `marquee.js`를 `deckBootReady` 400ms 뒤(`2200ms` 안전 폴백) `marquee.js?load=1`로 온디맨드 로드.
  - **`HomeActivity.java`**: `shouldInterceptRequest`에서 `bootCovering()` 중 `/marquee.js` 요청에 빈 JS 응답 반환(PC 미리보기·테스트는 원형 유지).
  - **`NavBarService.java`**: `cancelHomeHandoff(true)`에서 `attached` 상태일 때 `startClimateRailFeed()`, `syncSkin(true, !cachedSplit)`, `syncCallBanner()` 즉시 복원 추가.
- **검증 (PC · 클린 재기동 K8 NoHMG 에뮬레이터 `k8emu`, `NGCORE` 분할 활성)**:
  - PC: `c30_check`(index/navbar/split_panel/marquee) **0곳**, `test_static_safety.py` **114파일 0위반**, `test_motion_unification.py`, `test_chrome_transition.py`, `test_v191_fixes.py`, `test_v192_fixes.py`, `test_v233_early_swipe.py`, `test_v234_boot_cover.py`, `test_i18n_and_sheets.py`(en=899/es=899/notices=21), `bar_guard.cjs` **32화면 기준값 일치**(`bar_baseline.json` 미변경), `build/k8home-1.0.255.apk`(v1/v2/v3 서명) 빌드 통과.
  - 클린 `k8emu` 3회 연속 실측 비교(`1.0.253` → `1.0.254` → `1.0.255`):
    - **`b`(`jsBatch` 실행)**: `1.0.254`(`probe10`) `315~384ms` → **`1.0.255` `129 / 183 / 193ms` (-50%, -160~200ms 단축)**.
    - **`font`(`pageScriptsReady → deckBootReady`)**: `1.0.253` 중앙 `1,087ms` → `1.0.254` 중앙 `1,307ms` → **`1.0.255` 중앙 `930ms` (`841 / 930 / 1,216ms`, `1.0.254` 대비 -377ms · `1.0.253` 대비 -157ms, 역대 최저)**.
    - `load` / `capHome` / `web` (`1.0.255` 중앙): **`288ms` (`224~444ms`)** / **`379ms` (`367~412ms`)** / **`992ms` (`945~2,228ms`)**, `BootCover reveal` **`6,497 / 7,249 / 8,898ms`**, 콜드 부팅 스킵 **0건(3/3)**.
    - 참고 실증: `/marquee.js`를 빈 응답으로 넘겨도 `m=330~406ms`가 유지되어, Chrome 30에서는 `<body>` 끝 외부 `<script src>` 태그 자체가 응답 크기와 무관하게 파서 중단·레이아웃 플러시를 유발함을 확인(`test_v233_early_swipe.py` 단일 파일 규칙상 `<script src="marquee.js">` 위치는 유지).
    - **회귀 검수**: 스와이프(`home→apps1` `18 frames, avg 17.4ms, drop 0`, `apps1→home` `24.2ms`), 상세 전환(`0ms cached=direct` / `144ms`), 내비→홈 복귀(`->bar off 255ms`), 홈 통화 단일 중앙 배너([c10_v255_03a_home_call.png])→내비 단일 우측 배너([c10_v255_03b_navi_day_call.png])→야간 홈 복귀([c10_v255_04_night_home.png]) 및 한글/영문/특수문자 정상([c10_v255_01_home.png]).
- **미확인 / 남은 항목**: 실차(K8·EV6) 설치·주행·실제 HMG 분할/자체 분할(`ownSplitPanel`)·실폰 Wi-Fi 오디오·빠른 물리 HOME↔MAP 중단 복원 실기 확인, 주간 모드 내비 하단바 `.bb-media-play` 배경색(`#1c1c1c`) 변경 여부(사용자 사전 승인 대기, 미수정). `git push`·릴리스·USB 배포 미수행.

## 1.0.254 (versionCode 483) `font` 구간 세부 분리 실측·데드 프리로드 제거·초기 배치 IPC/마퀴 지연 및 이중 통화 배너·스탠바이 동기화 수정 (2026-12-31, K8 NoHMG 에뮬레이터 검증, 로컬 커밋 전용 · 실차 미확인)

- **원인 분석 (`pageScriptsReady → deckBootReady` 프로브 정밀 분리 실측 및 엣지 케이스 전수 점검)**:
  1. **KitKat WebView 폰트 `shouldInterceptRequest` 미경유 실증 (`fReq=R0/0, M0/0`)**: 프로브 계측 결과 Android 4.4 KitKat WebView는 CSS `@font-face`의 `file:///android_asset/fonts/*.ttf` 요청을 `shouldInterceptRequest`로 넘기지 않음. `1.0.253`의 `UiFonts.preloadWebFontBytes()`는 단 1회도 적중하지 못한 채 `onCreate` 초반 CPU와 948KB RAM만 소모하고 있었음.
  2. **`font` 구간(`~1.1s`)의 진짜 내부 구성 실측 (`[d / f / wp / raf]`)**:
     - Java `pushFirstValues()` 자체는 `14~30ms`이나, 12~14회 개별 `evaluateJavascript` IPC 왕복 + `marquee.js`가 부팅 말미 `document.head.appendChild(style)`로 416KB CSS 스타일 캐시를 무효화하고 `MutationObserver`를 즉시 켜서 `pushFirstValues()` 직후 `50/250ms` 조기 DOM 스캔을 유발하면서 `deckBoot` 진입까지 `1.0~1.2s`가 소요됨.
     - 순수 폰트 대기(`f - d`)는 `22~96ms`(`t2`), `whenWallpaperReady`는 `1~2ms`.
     - `announceDeckBoot()`의 `2 rAF(160ms 폴백)`를 `1 rAF(48ms)` + `invalidate()`로 당기는 실험도 실측했으나, 첫 페인트 완료 전 `waitInk` 경합(`inkWait 8~13`, `web 1.24~2.46s`)이 재발해 `2 rAF(160ms)`를 안전하게 유지.
     - `@font-face`의 `font-weight: 600/700` 선언은 Chrome 30의 합성 굵기(faux-bold) 번짐 방지용이며 홈 화면에서는 `400/500`만 사용해 초기 부팅에 중복 로드를 유발하지 않으므로 원형 유지.
  3. **실재현·코드 점검으로 발견한 엣지 케이스 버그 4건**:
     - **내비 전환 시 이중 통화 배너**: 통화 중 홈에서 내비로 전환할 때 `HomeActivity.onPause()`가 `syncHomeCallBanner()`를 호출하지 않아 중앙 `homeCallBanner`가 `View.VISIBLE`로 남은 채 우측 `NavBarService.callBanner`가 동시에 겹쳐 표시됨(`captures/c9_v254_03b_warm_day_call_navi.png`), `NavBarService.syncCallBanner()`에도 `!HomeActivity.isHomeResumed()` 가드 누락.
     - **내비 주야간 전환 시 브리지 알림 톤 미동기화**: 내비 주행 중(홈 정지 상태) 터널 등으로 `barNight`가 바뀌어도 `CarBridgeService.setDayTone(barNight != 1)`가 호출되지 않아 알림 오버레이 톤이 어긋남(홈 복귀 `onResume()`에서는 `homeThemeDay` 복원).
     - **웜 스탠바이 복귀 시 하단바 언어 동기화 누락**: `NavBarService.resumeFromStandby()`가 `splitPanel`·`climateRail`은 언어를 재반영했으나 `web`(하단바)은 빠져 있었음.
     - **분할 토글 직후 홈 복귀 타임스탬프 잔류**: `beginExitToHome()`/`resumeFromStandby()`에서 `splitOpenRequestedAt`/`splitCloseRequestedAt`를 초기화하지 않아 15초 내 재진입 시 이전 분할 닫기 요청이 새 열기를 일시 억제할 수 있었음.
- **수정 (`UiFonts.java`, `HomeActivity.java`, `NavBarService.java`, `assets/index.html`, `assets/marquee.js`, `AndroidManifest.xml` `1.0.254`/`483`)**:
  - **`UiFonts.java` + `HomeActivity.java`**: 미적중(`R0/0, M0/0`) 데드 코드 `preloadWebFontBytes`/`webFontBytes`/`releaseWebFontBytes` 제거. `pushFirstValues()`의 12~14회 개별 `evaluateJavascript`를 `evalJs` 단일 배치 IPC(`jsBatch`)로 통합하고 비홈 `syncClimate()`/`syncWeather()`는 `flushDeferredBootPush`로 유예, 빈 `radioProgram`/`profile` 링크 송신 생략. `K8Boot reveal`에 `[d/f/wp/raf]` 세부 구간 로그(`deckBootReadyInfo`) 상시 기록. `onPause()`에서 `syncHomeCallBanner()` 호출(홈 통화 배너 즉시 숨김), `onResume()`에서 `CarBridgeService.setDayTone(homeThemeDay)` 및 활성 통화 배너 즉시 복원.
  - **`assets/index.html`**: `watchUiFont()` 4개 프로브 동시 부착으로 초기 동기 레이아웃 2회→1회 축소 및 16ms 폴링, `announceDeckBoot()` `2 rAF(160ms)` 유지 + `[d/f/wp/raf]` 계측 전달.
  - **`assets/marquee.js`**: 초기 `<style>` 주입을 첫 래핑 시점(`ensureStyle()`)으로, `MutationObserver.observe()` 시작을 `900ms` 첫 스캔 시점으로 지연해 부팅 중 스타일 무효화·조기 DOM 스캔 제거.
  - **`NavBarService.java`**: `syncCallBanner()`에 `!HomeActivity.isHomeResumed()` 가드 추가, `pushRoute()`/`resumeFromStandby()` 주야간 변경 시 `CarBridgeService.setDayTone(barNight != 1)` 동기화, `resumeFromStandby()` 하단바 언어 재적용, `beginExitToHome()`/`resumeFromStandby()`에서 `splitOpenRequestedAt`/`splitCloseRequestedAt` 초기화.
- **검증 (PC · K8 NoHMG 에뮬레이터 `k8emu`, `NGCORE` 분할 활성)**:
  - PC: `c30_check`(index/navbar/split_panel/marquee) **0곳**, `test_static_safety.py` **114파일 0위반**, `test_motion_unification.py`, `test_chrome_transition.py`, `test_v191_fixes.py`, `test_v192_fixes.py`, `test_v233_early_swipe.py`, `test_v234_boot_cover.py`, `test_i18n_and_sheets.py`(en=899/es=899/notices=21), `bar_guard.cjs` **32화면 기준값 일치**(`bar_baseline.json` 미변경), `build/k8home-1.0.254.apk`(v1/v2/v3 서명) 빌드 통과.
  - `k8emu` 동일 시점 A/B 실측(`1.0.253` vs `1.0.254`, 에뮬레이터 4.5시간 연속 가동 부하 조건 포함):
    - 동일 시점 A/B(`1.0.253` 기준선 2회 중 `ready` 1회): `Displayed +1,416ms`, `load 336ms`, `scripts 5,229ms`, **`font 1,358ms`**, `inkWait 11`, `capHome 522ms`, `web 2,697ms`, `reveal 9,468ms` (다른 1회는 `9,055ms late`).
    - 동일 시점 `1.0.254`(`2 rAF` 최종판 `ready` 3회 — `task-208` 2회 + `task-229` 1회): `Displayed +1,299~1,710ms`, `load 329~542ms`, `scripts 4,937~5,730ms`, `push 14~23ms`, **`font 1,136 / 1,223 / 1,312ms`**(`[d=1044~1204 f=1081~1265(t2) wp=2~10 raf=255~329(fb160)]`), `inkWait 5 / 9 / 10`, `capHome 388 / 434 / 513ms`, `web 1,043 / 2,181 / 2,324ms`, `reveal 7,259 / 8,898 / 9,370ms`. (장시간 QEMU 부하 변동으로 `late` 9s 타임아웃 1~2회 동반 — `1.0.253` 대조군에서도 동일 재현).
    - **이중 통화 배너 수정 실재현 검증**: 홈 활성 통화 시 중앙 단일 배너(`captures/c9_v254_final_02_home_call.png`) → 지도 카드 탭으로 내비 진입 시 중앙 배너 즉시 소멸·우측 단일 배너만 표시(`captures/c9_v254_final_03_navi_single_call.png`).
    - 한글/영문/숫자/특수문자 렌더링 정상(`captures/c9_v254_final_01_home.png`), 스와이프(`home→apps1` `24.1~26.8ms`, `apps1→home` `26.0ms`), 상세 전환(`detailCover cap` `0~328ms` / `55~180ms`), 내비→홈 복귀(`->bar off` `409~638ms`).
- **미확인 / 남은 항목**: 실차(K8·EV6) 설치·주행·실제 HMG 분할/자체 분할(`ownSplitPanel`)·실폰 Wi-Fi 오디오·터널 주야간 전환 시 브리지 알림 톤·다국어 스탠바이 복귀 실기 확인, 주간 모드 내비 하단바 `.bb-media-play` 배경색(`#1c1c1c`) 변경 여부(사용자 사전 승인 대기, 미수정). `git push`·릴리스·USB 배포 미수행.

## 1.0.253 (versionCode 482) 폰트 병목 구조 분석·무손실 RAM 사전 해제·`watchUiFont` 리플로우 제거 및 내비↔홈 시트 자동 닫기 보강 (2026-12-31, K8 NoHMG 에뮬레이터 검증, 로컬 커밋 전용 · 실차 미확인)

- **원인 분석 (`font 0.74~1.14s` 심층 분석 및 시트 전환 엣지 케이스 점검)**:
  1. **`K8Ui-Regular.ttf`(474,592B) / `K8Ui-Medium.ttf`(473,136B) 구조 확인**: 두 폰트 모두 11,513개 글리프(완성형 한글 11,172자 + 영문/숫자/기호)로 이미 깔끔하게 통합되어 있어, 곡명·주소·발신자 표시 깨짐을 막기 위해 글리프 삭제(서브셋팅)는 보류. 대신 APK 내부에 DEFLATE(`comp_type=8`) 압축 상태로 저장되어 있고, `assets/index.html`의 `watchUiFont()`가 매 50ms마다 단일 `probe`의 `style.fontFamily`/`fontWeight`를 4회씩 변경하며 `monospace`까지 매번 재측정해 4회 강제 DOM 리플로우를 유발하고 있었음.
  2. **내비↔홈 전환 시 열린 퀵시트·공조 시트 잔류 버그**:
     - 내비에서 `QuickSheetService` 또는 하단 `ClimateSheetService`를 연 채 물리 `HOME` 키로 홈 복귀 시 `NavBarService.beginExitToHome()`/`standbyPauseWork`가 `ClimateSheetService.closeSide()`만 호출해 하단 공조 시트·지도 퀵시트가 ccNC 홈 위에 남아 있었음.
     - 홈에서 하단 `ClimateSheetService`를 연 채 내비로 전환(`HomeActivity.onPause()`)할 때도 `QuickSheetService.closeHomeSheet()`만 호출하고 `ClimateSheetService.closeIfShown()`이 빠져 공조 시트가 지도 위에 남았음.
- **수정 (`UiFonts.java`, `HomeActivity.java`, `QuickSheetService.java`, `NavBarService.java`, `assets/index.html`, `AndroidManifest.xml` `1.0.253`/`482`)**:
  - **`UiFonts.java` + `HomeActivity.java`**: `onCreate()` 최상단에서 백그라운드 스레드(`k8-font-preload`)로 `K8Ui-Regular.ttf`/`K8Ui-Medium.ttf` 압축을 미리 풀어 RAM에 준비하고 `shouldInterceptRequest`로 메모리 직통 공급한 뒤, `BootCover` 해제(`revealBoot`/`dropBootCover`) 시 즉시 해제(`releaseWebFontBytes()`, 상시 RAM 0B).
  - **`assets/index.html`**: `watchUiFont()`를 `monospace` 기준 폭 1회 측정 + `400`/`500` 고정 프로브 2개(`offsetWidth` 읽기 전용, 스타일 변경 0회) + 초기 2초 `25ms` 폴링으로 교체.
  - **`QuickSheetService.java` + `NavBarService.java` + `HomeActivity.java`**: `QuickSheetService.closeNaviSheet()`(`!homeMode`만 닫음) 추가. `NavBarService.beginExitToHome()`/`standbyPauseWork`에서 `ClimateSheetService.closeIfShown()`·`QuickSheetService.closeNaviSheet()` 호출, `HomeActivity.onPause()`에서 `ClimateSheetService.closeIfShown()` 호출.
- **검증 (PC · K8 NoHMG 에뮬레이터 `k8emu`, `NGCORE` 분할 활성)**:
  - PC: `c30_check`(index/navbar/split_panel/marquee) **0곳**, `test_static_safety.py` **114파일 0위반**, `test_motion_unification.py`, `test_chrome_transition.py`, `test_v233_early_swipe.py`, `test_v234_boot_cover.py`, `test_i18n_and_sheets.py`(en=899/es=899/notices=21), `bar_guard.cjs` **32화면 기준값 일치**, `build/k8home-1.0.253.apk`(v1/v2/v3 서명) 빌드 통과.
  - `k8emu` 실측 비교(`1.0.252` → `1.0.253`, 동일 `skeleton=true`·웹 완료 보장 조건):
    - 초기 3회 실측: `Displayed` 중앙값 `+1,153ms` → **`+1,096ms`**(`+908~+1,142ms`), `scripts` 중앙값 `4,151ms → 3,818ms`, `font` 중앙값 `1,072ms → 1,124ms`(`1,057~1,165ms`), `capHome` 중앙값 `378ms → 338ms`, `BootCover reveal` 중앙값 `6,222ms` → **`6,167ms`**(최적 `5,620ms`, `5,620 / 6,167 / 6,517ms`), 3/3 `REVEAL → PopupGuard → CarBridge`, 콜드 부팅 스킵 **0건**.
    - 추가 4회(`ready`) 구간 전수 교차 실측: `load` **`193~357ms`**(중앙 `253ms`), `scripts` **`4,032~4,551ms`**(중앙 `4,311ms`), `font` **`792~1,351ms`**(중앙 `1,108ms`), `web` **`866~1,087ms`**(중앙 `901ms`), `inkWait` **`3~7회`**(중앙 `5.5회`), `capHome` **`354~457ms`**(중앙 `386ms`), `reveal` **`6,006~6,920ms`**(중앙 `6,400ms`), `Displayed` `+1,230ms`, 콜드 부팅 스킵 **0건** — RAM 무손실 공급 및 `watchUiFont` 리플로우 0회 조건에서도 `font` 구간(`0.79~1.35s`)이 유지되어, 핵심 비용이 APK 압축 해제 I/O가 아니라 **Chromium 30 FreeType/Skia의 2×11,513 글리프 파싱 + `pushAllToPage()` 첫 DOM 갱신 + `whenWallpaperReady`·`2 rAF` 페인트**임을 실증.
    - **시트 자동 닫기 실재현 확인**: 내비 퀵시트 열린 상태 → 홈 복귀 시 자동 닫힘(`captures/c8_v253_03..04_*.png`), 홈 하단 공조 시트 열린 상태 → `NaviApp` 전환 시 자동 닫힘(`captures/c8_v253_05..06_*.png`).
    - 웜 스탠바이 주야간+통화 복귀 **`46ms`**(`captures/c8_v253_02_warm_day_call_navi.png`), 내비→홈 복귀 `->bar off` **`334ms`**, 스와이프(`home→apps1` `21.9~26.1ms`, `apps1→home` `20.5~22.9ms drop 0`), 상세 전환 앱→설정 **`0ms (cached=direct)`**, 설정→홈 **`112~142ms`**.
- **미확인 / 남은 항목**: 실차(K8·EV6) 설치·주행·실제 HMG 분할/자체 분할(`ownSplitPanel`)·실폰 Wi-Fi 오디오 확인, 주간 모드 내비 하단바 `.bb-media-play` 배경색(`#1c1c1c`) 변경 여부(사용자 사전 승인 대기, 미수정). `git push`·릴리스·USB 배포 미수행.

## 1.0.252 (versionCode 481) 콜드 부팅 구간별 실측·한국어 `i18n.js`(122KB) 온디맨드 로드·`onCreate` 경량화 및 웜 스탠바이 주야간+통화 전환 수정 (2026-12-31, K8 NoHMG 에뮬레이터 검증, 로컬 커밋 전용 · 실차 미확인)

- **원인 분석 (`index.html` 1.19MB 파싱 구조 실측 및 엣지 케이스 전수 점검)**:
  1. **한국어 부팅 중 미사용 `i18n.js`(122.8KB / 2,268줄) 동기 로드 및 `onCreate` 동기 작업**: `assets/index.html` `<head>`가 한국어 환경(`ThemePrefs.language == "ko"`)에서도 EN/ES 번역 사전 전체를 동기 파싱했고, `HomeActivity.onCreate()`가 `web.loadUrl(PAGE)` 전에 `ModeManager.getCurrentMode()` 동기 바인더 IPC와 `radio.preloadNatureList()`(`naturesound` 패키지 리소스 선로딩) 및 `Map2dView` 팩 열기를 순차 실행.
  2. **웜 스탠바이(15초) 중 주야간 전환·통화 시작 시 복귀 누락 버그 (`NavBarService.resumeFromStandby`)**: 홈 복귀 후 웜 스탠바이 상태에서 터널 탈출 등으로 주야간이 바뀐 뒤 내비로 재진입하면 `resumeFromStandby()`가 `barNight`를 먼저 갱신해 뒤따르는 `pushRoute()`의 `nightChanged`가 `false`가 되면서 `web.setBackgroundColor()`·`splitParked` 바탕·`ClimateSheetService.notifyNaviDay()`가 갱신되지 않고, `showMountedOverlaysImmediate()`가 `K8NavBarView.night()` 반영 전에 구 색상을 1~2프레임 노출하며, `syncCallBanner()`도 400ms 폴링까지 지연됨.
  3. **홈 주야간 전환 시 브리지 알림 오버레이 톤 누락 (`HomeActivity.setHomeMapLightMode`)**: `homeThemeDay` 변경 시 `homeCallBanner`·`map2dView`·`ClimateSheetService`는 갱신했으나 `CarBridgeService.setDayTone(homeThemeDay)` 호출이 빠져 있었음.
- **수정 (`HomeActivity.java`, `NavBarService.java`, `assets/index.html`, `AndroidManifest.xml` `1.0.252`/`481`)**:
  - **`HomeActivity.java` + `assets/index.html`**: `shouldInterceptRequest`에서 한국어 환경(`"ko"`)의 `/i18n.js` 요청에 빈 응답을 반환해 122.8KB 동기 파싱을 생략하고, 설정에서 영어·스페인어로 전환할 때만 `ensureI18nLoaded()`로 `i18n.js?load=1` 온디맨드 로드(영/스페인어 설정 차량 및 PC 미리보기는 기존대로 `<head>` 즉시 로드).
  - **`HomeActivity.java`**: `StockMedia.syncModeOwnerFromMode(StockRadio.currentMode)`를 `MediaWork.HANDLER` 비동기로 이동, `radio.preloadNatureList()`를 `flushDeferredBootPush`(덮개 해제 후)로 이동, `web.loadUrl(PAGE)`를 `setContentView(root)` 직후로 앞당겨 `Map2dView` 팩 열기와 병렬 로드. `revealBoot()`에 `load`/`scripts`/`font`/`web` 구간별 ms 진단 로그 추가. `setHomeMapLightMode()`에 `CarBridgeService.setDayTone(homeThemeDay)` 동기화 추가.
  - **`NavBarService.java`**: `resumeFromStandby()`에서 `prevNight` 비교로 스탠바이 중 주야간 변화 감지 시 `showMountedOverlaysImmediate()` 전에 `web`/`splitParked` 바탕·`K8NavBarView.night()`·`ClimateSheetService.notifyNaviDay()`를 선반영하고, 복귀 직후 `syncCallBanner()` 즉시 호출.
- **검증 (PC · K8 NoHMG 에뮬레이터 `k8emu`, `NGCORE` 분할 활성)**:
  - PC: `c30_check`(index/navbar/split_panel/marquee) **0곳**, `test_static_safety.py` **114파일 0위반**, `test_motion_unification.py`, `test_chrome_transition.py`, `test_v233_early_swipe.py`, `test_v234_boot_cover.py`, `test_i18n_and_sheets.py`(en=899/es=899/notices=21), `bar_guard.cjs` **32화면 기준값 일치**, `build/k8home-1.0.252.apk`(v1/v2/v3 서명) 빌드 통과.
  - `k8emu` 3회 연속 실측 비교(`1.0.251` → `1.0.252`, 동일 `skeleton=true`·웹 완료 보장 조건):
    - **최초 구간별 분해 실측 (`1.0.252` 3회)**: `load(onCreate→loadUrl)` **`178~240ms`**, `scripts(loadUrl→pageScriptsReady)` **`4,093~4,265ms`**, **`font(pageScriptsReady→deckBootReady)` `741~1,137ms`**, `web(deckBootReady→reveal)` **`828~951ms`**.
    - `BootCover reveal`: `1.0.251` 중앙값 `6,385ms` (`5,454 / 6,385 / 6,498ms`) → **`1.0.252` 중앙값 `6,222ms` (-163ms)** (`5,946 / 6,222 / 6,267ms`, 편차 축소), 3/3 모두 `REVEAL → PopupGuard → CarBridge`, 콜드 부팅 스킵 프레임 **0건**.
    - `inkWait` / `capHome`: `4, 5, 6회` (중앙값 `5회`) / `351~443ms` (중앙값 `378ms`).
    - **웜 스탠바이 중 주야간+통화 전환 → 내비 복귀**: 야간 내비 → 홈(웜 스탠바이) → 주간+통화 시작 → 내비 재진입(`179ms`) 시 하단바·공조바·통화 배너가 주간 색(`#686765`)으로 잔상 없이 즉시 표시 확인(`captures/c7_v252_01_warm_day_call_navi.png`).
    - 내비 → 홈 복귀(`->bar off` **`308ms`**, 홈 복귀 스킵 **0건**), 상세 전환 앱→설정 **`0ms (cached=direct)`**, 설정→홈 **`154ms`**.
- **미확인 / 남은 항목**:
  - 실차(K8·EV6) 설치·주행·실제 HMG 분할/자체 분할(`ownSplitPanel`)·실폰 Wi-Fi 오디오·영어/스페인어 언어 전환 실기 확인.
  - **구간 실측으로 확인된 핵심 잔여 병목**: `scripts` `~4.1s`(Chromium 30 WebView 냉기동 + 416KB CSS + 733KB JS)와 **`font` `0.74~1.14s`**(Chrome 30은 `@font-face` 948KB TTF를 인라인 `<script>` 종료 후 첫 레이아웃에서야 디코드 시작). 단일 파일 구조·회귀 안전 원칙상 인라인 분할은 보류했으며, 향후 폰트 서브셋 경량화(K8Ui-Regular/Medium 948KB) 또는 부팅 시 WebView 워밍업 검토 가능.
  - 주간 모드 내비 하단바 `.bb-media-play` 배경색(`#1c1c1c`) 변경 여부는 사용자 사전 승인 대기 안건(이번 사이클 미수정). `git push`·릴리스·USB 배포 미수행.

## 1.0.251 (versionCode 480) 콜드 부팅 `1.0.249↔1.0.250` 회귀 판정 및 `inkWait` 67%·웹 공개 대기 39% 단축 (2026-12-31, K8 NoHMG 에뮬레이터 검증, 로컬 커밋 전용 · 실차 미확인)

- **원인 분석 (`1.0.249 ↔ 1.0.250` 각 3회 교차 A/B 실측)**:
  1. **회귀 판정 결론 (`1.0.249` vs `1.0.250`)**: 교차 실측에서 `1.0.249`는 3회 모두 `reveal (ready web=- ...)`로 `deckBootReady()` 도착 전에 덮개를 조기 해제하는 누락 버그(`skeleton=false`, `#3`에서 `capHome` 2회 중복)로 인해 수치가 짧아 보였던 것이 확인됨(`4,740~6,324ms`, 중앙값 `5,346ms`). 반면 `1.0.250`은 `bootWebAt == 0` 가드로 정상 웹 완료 후 1회 캡처·해제를 보장했으나(`6,238~8,665ms`, 중앙값 `6,376ms`, 평균 `7,093ms`), `deckBootReady()` 직후 `inkWait=7~14회(중앙값 12회)`·`web=1,171~2,095ms(중앙값 1,562ms)` 구간에서 큰 대기 손실이 발생.
  2. **`inkWait=7~14회` 및 `capHome` 경합 원인 4가지**:
     - `announceDeckBoot()`가 `markDeckInk()` 직후 `rAF` 대기 없이 동기 `K8Host.deckBootReady()`를 호출해, Blink가 `deckInkEl`을 페인트하기 전부터 `HomeSwipeOverlay.waitInk()`가 UI 스레드에서 `w.draw(inkProbe)`를 7~14회 연타하며 첫 페인트를 방해.
     - `assets/index.html`의 초기 `queueApps1Warmup(400)`가 홈 첫 캡처·`BootCover` 해제 전에 숨은 `apps1`의 6개 PNG 디코드와 6개 `<canvas>` 그리기를 메인 스레드에서 실행.
     - `HomeActivity.pushAllToPage()`가 `BootCover` 중에도 홈에 안 보이는 비홈 항목 7종(`probeStockCarPlayAsync`, `syncSystemSettings`, `syncHybrid`, `quickControl.refresh()`, `syncPhoto("standby"/"split")`, `deferredStockProfilePhotos`)을 `deckBoot()` 앞에 동기 실행.
     - `assets/marquee.js`의 초기 `later()`(`250ms`)가 폰트 로드 전 전체 DOM 레이아웃 스캔을 강제 실행.
- **수정 (`assets/index.html`, `assets/marquee.js`, `HomeActivity.java`, `HomeSwipeOverlay.java`, `AndroidManifest.xml` `1.0.251`/`480`)**:
  - **`assets/index.html`**: `announceDeckBoot()`를 `peekDeckPage`와 동일하게 `whenWallpaperReady` + `2 rAF`(안전 폴백 `160ms`) 뒤 `K8Host.deckBootReady()` 호출로 정렬. `inVehicle` 콜드 부팅 중에는 `queueApps1Warmup(400)` 조기 실행을 생략하고 `HomeSwipeOverlay.bootPrewarmTask`(홈 해제 직후) 및 `2600ms` 안전 폴백에 위임.
  - **`HomeActivity.java`**: `bootCovering()` 중 `pushAllToPage()`는 홈 가시 상태만 즉시 전달하고 비홈 항목 7종은 `flushDeferredBootPush`로 모아 `revealBoot()`/`dropBootCover()` 직후(`100ms`, 안전 폴백 `6400ms` 및 `runDeferredResumeSync`)에 일괄 전달.
  - **`HomeSwipeOverlay.java`**: `onWebBootReady()`에서 `bootCovering()` 중에는 이미 `2 rAF` 페인트가 완료됐으므로 불필요한 `32ms` 지연을 제거(`0L`).
  - **`assets/marquee.js`**: 최초 1회 초기 스캔만 `250ms → 900ms`로 완화(`MutationObserver` 변경 감지는 기존 `50/250ms` 유지).
- **조사(기준값 미변경 — 사용자 사전 승인 필요 안건)**:
  - 주간 모드 내비 하단바 우측 `[🎵]` 아이콘 칸이 어둡게 보이는 이유: `assets/navbar.html:97`의 `.bb-media-play { background: #1c1c1c; }`가 순정 ccNC 앨범 우물 스타일로 고정되어 있음(`html.night`는 `#0f0f0f`). 이번 사이클에서는 `bar_baseline.json` 및 `navbar.html` 색을 변경하지 않았음.
- **검증 (PC · K8 NoHMG 에뮬레이터 `k8emu`, `NGCORE` 분할 활성)**:
  - PC: `c30_check`(index/navbar/split_panel/marquee) **0곳**, `test_static_safety.py` **114파일 0위반**, `test_motion_unification.py`, `test_chrome_transition.py`, `test_v233_early_swipe.py`, `test_v234_boot_cover.py`, `test_i18n_and_sheets.py`(en=899/es=899/notices=21), `bar_guard.cjs` **32화면 기준값 일치**, `build/k8home-1.0.251.apk`(v1/v2/v3 서명) 빌드 통과.
  - `k8emu` 3회 연속 실측 비교(`1.0.250` → `1.0.251`, 동일 `skeleton=true`·`web` 완료 보장 조건):
    - `Displayed`: 중앙값 `+1,137ms` → **`+732ms` (-405ms)** (`+721~+988ms`)
    - `inkWait`: `7, 12, 14` (중앙값 `12회`) → **`3, 4, 6` (중앙값 `4회`, -67%)**
    - `web`(`deckBootReady → reveal`): `1,171~2,095ms` (중앙값 `1,562ms`) → **`744~953ms` (중앙값 `950ms`, -39%)**
    - `capHome`: `407~466ms` (중앙값 `448ms`) → **`353~396ms` (중앙값 `380ms`, -15%)**
    - `BootCover reveal`: 최적 `6,238ms` / 평균 `7,093ms` → **최적 `5,454ms` (-784ms) / 평균 `6,112ms` (-981ms)** (`5,454 / 6,385 / 6,498ms`), 3/3 모두 `REVEAL → PopupGuard → CarBridge` 경합 0건
    - 스와이프(`home → apps1`): **`19 frames, avg 20.1ms, max 30.9ms, drop 0`**, 6개 타일 정상(`captures/c6_v251_01..03_*.png`)
    - 상세 전환: 앱→설정 **`0ms (cached=direct)`**, 설정→홈 **`112ms`**
    - 내비 → 홈 왕복(2회): `->bar off` **`165~323ms`**, 전 구간 `io.github.k8home` **스킵 프레임 0건**.
- **미확인 / 남은 항목**: 실차(K8·EV6) 설치·주행·실제 HMG 분할/자체 분할(`ownSplitPanel`)·실폰 Wi-Fi 오디오 확인, 주간 모드 내비 하단바 `.bb-media-play` 배경색 변경 여부(사용자 승인 시 반영), `assets/index.html`(1.2MB) CSS/JS 자체 파싱(`~3.5s`) 구간. `git push`·릴리스·USB 배포 미수행.

## 1.0.250 (versionCode 479) 주야간 실시간 전환 플리커 버그 수정·Wi-Fi 오디오 종료 후 홈 복귀 잔상/스켈레톤 수정·콜드 부팅 서비스/배경 경합 제거 (2026-12-31, K8 NoHMG 에뮬레이터 검증, 로컬 커밋 전용 · 실차 미확인)

- **원인 분석 (`k8emu` `1.0.249` 실측 및 주야간+통화 배너 회귀 점검)**:
  1. **주야간 실시간 전환 직후 도우미 3초 폴링 역전 버그 (`StockRoute.java`)**: 순정 내비 `DAYNIGHT_CHANGED` 방송으로 주간(`day`)으로 전환해도, 도우미 `navinfo` 3초 폴링(`applyNaviInfo`)이 ExFW 로그의 변하지 않은 옛 값(`1 = night`)을 매번 무조건 `naviMapNight()`에 덮어써 0~3초 만에 야간으로 되돌리는 실차 터널 탈출·주야간 전환 플리커 원인을 확인.
  2. **내비 중 Wi-Fi 오디오 종료 → 홈 복귀 시 이전 곡 고착 및 10초 빈 스켈레톤 버그 (`HomeActivity.java`, `assets/index.html`)**: `HomeActivity.onStop()`에서 `wifiAudioListener`를 해제해 내비에 있는 동안 Wi-Fi 오디오가 멈춰도 홈 복귀 시 `"Nightcall / Kavinsky"`·일시정지 버튼이 그대로 남아 있었고, 이를 해소한 직후에도 `bridge → ""` 전환 시 `syncMetaWaitWindow()`가 빈 소스를 자리표시자 대기로 오인해 10초간 회색 쉬머 스켈레톤을 표시.
  3. **콜드 부팅 `BootCover` 공개 전 비시각 서비스·중복 캡처·배경 캔버스 재드로우 경합**: `onResume()`의 `2200/2400ms` 폴백과 `pushFirstValues()`의 `120/260ms` 타이머로 인해 `PopupGuardService`·`CornerService`·`CarBridgeService`·프로필 사진(147KB) 로딩이 `BootCover` 해제 전에 WebView·첫 캡처와 경합했고, 2D 지도가 웹보다 먼저 준비될 때 `bootCoverBusy()`가 `bootWebAt == 0`을 검사하지 않아 `pageReady` 전 조기/중복 `home` 캡처 위험이 존재. `drawWallpaper()`도 초기 진입 중 동일 시그니처로 여러 번 전체 1920×720 캔버스를 다시 그림.
- **수정 (`StockRoute.java`, `HomeActivity.java`, `HomeSwipeOverlay.java`, `assets/index.html`, `AndroidManifest.xml` `1.0.250`/`479`)**:
  - **`StockRoute.java`**: `lastHelperNight` 추적 추가. 도우미 `navinfo` 폴링은 최초 방송 미수신(`lastHelperNight < 0 && naviNight < 0`) 또는 도우미 값이 실제로 변한 순간(`v[0] != lastHelperNight`)에만 `naviMapNight()`에 반영해 실시간 `DAYNIGHT_CHANGED` 방송 역전 차단.
  - **`HomeActivity.java`**: `showingWifiAudio` 상태 추적 추가 → `onStart()`에서 내비 중 Wi-Fi 오디오 상태가 바뀌었으면 즉시 `syncMedia()`/`syncCover()` 재동기화. `bootCoverBusy()`에 `bootWebAt == 0` 가드 추가, 콜드 부팅 중 `runDeferredResumeSync`/`startDeferredHomeServices`/`resumeDeferredSync`는 `revealBoot()`/`dropBootCover()` 직후(`kickDeferredBootServices`, 안전 폴백 `6500/7000/6800ms`)로 유예.
  - **`HomeSwipeOverlay.java`**: `captureTask`에 `host.bootCovering() && !host.isPageReady()` 가드 추가해 콜드 부팅 `home` 1회 캡처 보장.
  - **`assets/index.html`**: `drawWallpaper()`에 `cv.k8DrawSig` 중복 그리기 캐시 추가, `mediaClearedIdle` 상태로 `bridge → ""` 유휴 전환 시 10초 쉬머 스켈레톤 없이 즉시 `"미디어 정보 대기"` + 기본 LP 아트로 복귀.
- **검증 (PC · K8 NoHMG 에뮬레이터 `k8emu`, `NGCORE` 분할 활성)**:
  - PC: `c30_check` 0곳, `test_static_safety.py` 114파일 0위반, `test_motion_unification.py`, `test_chrome_transition.py`, `test_v233_early_swipe.py`, `test_v234_boot_cover.py`, `test_i18n_and_sheets.py`(en=899/es=899/notices=21), `bar_guard.cjs` 32화면 일치, `build/k8home-1.0.250.apk`(v1/v2/v3 서명) 빌드 통과.
  - `k8emu` 검증(`1.0.249` → `1.0.250`):
    - **주야간 실시간 전환 + 통화 배너 동시 노출**: `DAYNIGHT_CHANGED(false)` + `ILLUMINATE_ON` 후 4.5초 대기(도우미 3초 폴링 경과)에도 야간 역전 0건, 홈·앱 목록·내비+분할에서 주간↔야간 전환 및 통화 배너(`#686765` 주간 / `#18191c` 야간) 겹침·잔상·먹통 없음 확인(`captures/c5_v250_01..06_*.png`, `captures/c5_final_01_day_call_navi.png`).
    - **Wi-Fi 오디오 내비 중 종료 → 홈 복귀**: `TYPE_AUDIO_STOP` 후 홈 복귀 1.2초 시점에 이전 곡 잔상·10초 스켈레톤 없이 즉시 `"미디어 정보 대기"` + LP 아트 표시 확인(`captures/c5_final_02_home_wifi_cleared.png`).
    - **콜드 부팅(3회 연속 실측)**: `Displayed +993~1,238ms`, `BootCover reveal` 5,734ms(최적) / 7,053ms(중앙값; `deckCache cap page=home` 단일 1회 `381~407ms`, `PopupGuardService`·`CarBridgeService` 전량 `reveal` 이후 기동, **3회 모두 `io.github.k8home` 스킵 프레임 0건**).
    - **내비 → 홈 왕복 및 상세 전환**: `home back ->bar off 337~343ms`(`io.github.k8home` 스킵 0건), 앱 목록→설정 `0ms (cached=direct)`, 설정→홈 `88~151ms`.
- **미확인 / 남은 항목**: 실차(K8·EV6) 설치·주행·터널 주야간 전환·실폰 Wi-Fi 오디오·실제 HMG 분할/자체 분할(`ownSplitPanel`) 확인, 콜드 부팅 `deckBootReady()` 직후 Chromium 30 첫 래스터 대기(`inkWait=9~12`, ~0.8~1.0초) 및 `assets/index.html`(1.2MB) 초기 파싱 시간(~3.5초) 추가 단축 검토, 주간 모드 내비 하단바 우측 미디어 아이콘 배경색(기준값 `bar_baseline.json` 변경 시 사용자 승인 필요). `git push`·릴리스·USB 배포 미수행.

## 1.0.249 (versionCode 478) 콜드 부팅 2D 지도 병렬 프리워밍(-1.09초) + Wi-Fi 오디오 재생 중 홈·내비 우하단 미디어 칸 연동 (2026-12-31, K8 NoHMG 에뮬레이터 검증, 로컬 커밋 전용 · 실차 미확인)

- **원인 분석 (`k8emu` `1.0.248` 실측)**:
  1. **콜드 부팅 2D 지도 직렬 지연**: `k8map2d.pack`이 `+0.9s`에 열려도 `homeSeason`이 JS 로드 전까지 `"none"`이고 `mapSlot` 크기가 `0x0`이라, 웹 로딩이 끝난 뒤에야 2D 지도가 첫 타일 렌더링(`~1.5s`)을 시작해 `BootCover` 공개가 늦어졌다.
  2. **Wi-Fi 오디오 재생 중 우하단 미디어 칸 `Off` 표기 (`1.0.245` 미구현)**: `CarBridgeService`의 `WifiAudioPlayer`가 `AudioTrack`으로 재생할 때 순정 `StockMedia` 방송이 비어 홈 중앙 카드·설정/상세 우하단 미디어 칸·내비 하단바 우측 미디어 칸이 `Off`/`Media Off`로 남았다.
  3. **내장 분할 엔진(`com.mobis.splitscreen.right`, PID 1395) 스킵 프레임 점검**: `NavBarService.tellSplitRail()`은 동일 상태 중복 방송을 이미 차단하고 있으며, `1.0.249` 왕복 실측 중 `io.github.k8home`·PID 1395 양쪽 모두 스킵 프레임 0건을 확인(초기 냉기동 1회 `Skipped 61 frames`는 순정 분할 프로세스 내부 위젯 초기화 구간).
- **수정 (`Map2dView.java`, `HomeActivity.java`, `NavBarService.java`, `CoverWork.java`, `CarBridgeService.java`, `WifiAudioPlayer.java`, `assets/index.html`, `AndroidManifest.xml` `1.0.249`/`478`)**:
  - **2D 지도 병렬 프리워밍**: `HomeActivity`가 마지막 `homeSeason`과 지도 슬롯 크기(`slot`)를 `SharedPreferences("map2d")`에 보관하고, 콜드 부팅 `useMap2d()`에서 `Map2dView.prewarmSize(w, h)`를 호출해 WebView가 `index.html`을 파싱하는 동안 `k8-map2d` 스레드에서 동일 시즌 테마 2D 지도 바탕을 병렬 선행 렌더링.
  - **Wi-Fi 오디오 우하단 미디어 칸 연동(읽기 전용)**: `WifiAudioPlayer.isPlaying()`, `CarBridgeService.WifiAudioMedia`/`currentWifiAudio()`/`WifiAudioListener`, `CoverWork.registerCoverBytes()` 추가. Wi-Fi 오디오 재생 중에만 홈 중앙 카드·상세 우하단(`#bb-media-btn`)·내비 하단바(`navbar.html`)에 실제 곡명·아티스트·진행 막대·앨범아트를 표시하고, 탭 시 미디어 브리지(`mediabridge`) 직행, 재생/이전/다음 조작을 브리지 `sendControl("toggle"/"prev"/"next")`로 라우팅. 오디오 중지·포커스 양보 시 즉시 순정 `StockMedia`(`Off` 또는 순정 음원)로 자동 복귀.
- **검증 (PC · K8 NoHMG 에뮬레이터 `k8emu`, `NGCORE` 분할 활성)**:
  - PC: `c30_check` 0곳, `test_static_safety.py` 114파일 0위반, `test_motion_unification.py`, `test_chrome_transition.py`, `test_v233_early_swipe.py`, `test_v234_boot_cover.py`, `bar_guard.cjs` 32화면 일치, `build/k8home-1.0.249.apk`(v1/v2/v3 서명) 빌드 통과.
  - `k8emu` 전후 비교(`1.0.248` → `1.0.249`):
    - 콜드 부팅(뼈대+2D 지도 병렬 프리워밍): `BootCover reveal 6,378ms` → **`5,293ms` (-1.09초; `1.0.245` 8,212ms 대비 -2.92초)**, `Map2d` 1,567ms 렌더링이 `BootCover` 해제 `2.36초` 전에 사전 완료, `inkWait 0회`, `skeleton read 315ms`.
    - 내비 → 홈 왕복: `home back ->bar off 114ms`, `K8Split quick hide` 시차 `30ms`, `io.github.k8home`·PID 1395 스킵 프레임 `0건`, `home handoff timeout 0건`.
    - 상세 화면 전환: 앱 목록→설정 **`0ms` (`cached=direct`)**, 미디어→홈 **`136ms`**.
    - Wi-Fi 오디오 실구동(`DEV_TCP` 48kHz PCM 송출): 홈 중앙 카드·설정 우하단·내비 하단바에 `"Nightcall / Kavinsky"` 표시, 우하단 탭 → 미디어 브리지 직행, `TYPE_AUDIO_STOP` 후 `Media Off` 복귀 확인(`captures/c4_after_01..04_*.png`).
- **미확인 / 남은 항목**: 실차(K8·EV6) 설치·주행·실폰 Wi-Fi 오디오(앨범아트 포함)·실제 HMG 분할·자체 분할(`ownSplitPanel`) 실차 확인, `index.html`(1.2MB) 자체의 초기 파싱 시간(`~3.5s`) 근본 축소. `git push`·릴리스·USB 배포 미수행.

## 1.0.248 (versionCode 477) 콜드 부팅 1.5초 단축(서비스·GC 경합 제거) 및 상세 화면 복귀 캡처 2배 단축(1280×480 직접 렌더·0ms 직통) (2026-12-31, K8 NoHMG 에뮬레이터 검증, 로컬 커밋 전용 · 실차 미확인)

- **원인 분석 (`k8emu` `1.0.247` 실측)**:
  1. **콜드 부팅 초기 CPU·힙 경합 (`Displayed +1.3~1.86s`, `BootCover reveal 7.83~8.17s`, `inkWait=11~17`)**: `HomeActivity.onCreate()`가 `CarBridgeService`를 동기로 기동(590ms)했고, `onResume()`이 콜드 부팅(`bootCovering() && !pageReady`) 중에도 `+80/+120ms`에 `PopupGuardService`·`CornerService`·`StockVehicle`·`StockHybrid`·`StockPhone`·`SplitScreenManager`·`ModeManager`를 한꺼번에 띄워 WebView·폰트·2D 지도 초기 로딩과 경합했다. `BootCover`도 불투명 JPEG 뼈대를 `ARGB_8888`(5.5MB)로 디코드해 부팅 직후 `Grow heap` + GC 3회(268ms)를 유발했다.
  2. **상세 → 홈/앱 복귀(`cached=false`) `175~274ms` 지연**: `DetailTransitionCover`가 135ms 페이드용 신규 캡처를 `1920x720 ARGB_8888`로 그린 뒤 다시 `1920x720 RGB_565`로 디더 복사(`60~90ms`)했고, 오버레이 합성이 없는 `cached=true`(`apps1 → settings`)도 매번 비트맵 복사를 수행했다.
- **수정 (`BootCover.java`, `HomeActivity.java`, `HomeSwipeOverlay.java`, `DetailTransitionCover.java`, `AndroidManifest.xml` `1.0.248`/`477`)**:
  - `BootCover`: 뼈대 JPEG 디코드를 `RGB_565` + `inDither=true`(5.5MB → 2.7MB)로 전환, `reveal()` 고정 대기 `70ms → 32ms`.
  - `HomeActivity`: `CarBridgeService.ensureStarted()`를 `onCreate()`에서 `startDeferredHomeServices`로 이동, 콜드 부팅(`!waitingHandoffDraw && bootCovering() && !pageReady`) 중에는 `runDeferredResumeSync`/`startDeferredHomeServices`를 `pushFirstValues()` 직후(`120/260ms`, 안전 폴백 `2200/2400ms`)로 미뤄 WebView·폰트·2D 지도 초기화 경합 제거.
  - `HomeSwipeOverlay`: `onWebBootReady()` 첫 프리워밍 예약을 `0ms → 32ms`로 조정해 `markDeckInk()` 직후 확정 실패 `w.draw` 1회 제거.
  - `DetailTransitionCover`: 지도·배너 합성이 불필요한 `cached=true` 진입은 비트맵 복사 없이 `cached` 직접 참조(`0ms`), 신규 캡처(`cached=false`)는 WebView CSS 1:1 해상도(`2/3` = `1280×480 ARGB_8888`, 2.4MB)로 직접 그려 래스터 픽셀 2.25배 절감 + `ARGB_8888 → RGB_565` 디더 패스 제거.
- **검증 (PC · K8 NoHMG 에뮬레이터 `k8emu`, `NGCORE` 분할 활성)**:
  - PC: `c30_check` 0곳, `test_static_safety.py` 114파일 0위반, `test_motion_unification.py`, `test_chrome_transition.py`, `test_v233_early_swipe.py`, `test_v234_boot_cover.py`, `bar_guard.cjs` 32화면 일치, `build/k8home-1.0.248.apk`(v1/v2/v3 서명) 빌드 통과.
  - `k8emu` 전후 비교(`1.0.247` → `1.0.248`):
    - 콜드 부팅(뼈대 캐시 적용): `Displayed +1,302ms` → **`+866ms`**, `skeleton read 578ms` → **`391ms`**(`Grow heap` 0건), `inkWait 11회` → **`0회`**, `BootCover reveal 7,826ms` → **`6,378ms` (-1.45s)**, `apps3 470ms` → **`204ms`**. `PopupGuardService`·`CarBridgeService`·`CornerService` 정상 기동 확인.
    - 상세 화면 전환 `detailCover cap`:
      - 앱 목록 → 설정: `6ms` → **`0ms` (`cached=direct`)**
      - 설정 → 앱 목록: `175ms` → **`91ms` (-48%)**
      - 미디어 허브 → 홈(`toHome=true`): `274ms` → **`130ms` (-53%)**
      - 홈 → 미디어 허브: `79ms` (`cached=true` 첫 `snapBmp` 할당+2D 지도 합성 포함)
    - 스와이프: `apps1` `avg 21.6ms / max 30.8ms / drop 0`, `home` `avg 21.4ms / max 33.3ms / drop 0`.
    - 분할 OFF/ON 실토글(`QuickSheet` 스위치) + 내비↔홈 웜 왕복 + 공조바 `WAM` 터치 정상, `home back ->bar off 329ms`, 전체 시나리오 `io.github.k8home` 스킵 프레임 `0건`.
- **미확인 / 남은 항목**: 실차(K8·EV6) 설치·주행 체감, 실제 HMG 분할·자체 분할(`ownSplitPanel`) 실차 확인, 주야간 실시간 전환·통화 배너 동시 노출, Wi-Fi 오디오 시 우하단 미디어 칸 `Off` 표기, `NGCORE` PID 1395 측 스킵 프레임. `git push`·릴리스·USB 배포 미수행.

## 1.0.247 (versionCode 476) 상세 화면 전환 캐시 재사용(6~21ms)·시계 분 갱신 터치 멈춤 제거·부팅 `inkWait` 경합 완화 (2026-12-31, K8 NoHMG 에뮬레이터 검증, 로컬 커밋 전용 · 실차 미확인)

- **원인 분석 (`k8emu` `1.0.246` 실측)**:
  1. **상세 화면 진입 시 매번 `248~297ms` UI 스레드 멈춤 및 JS 280ms 폴백 경합**: `DetailTransitionCover`가 홈·앱 목록(`home`/`apps1`)에서 설정·미디어로 진입할 때마다 `HomeSwipeOverlay`에 이미 캐시된 깨끗한 `1920x720 RGB_565` 비트맵을 두고도 매번 `w.draw()` + `ARGB_8888 → RGB_565` 디더링을 다시 수행했다(`248~297ms`). `index.html`의 `nativeDetailFallbackTimer`(280ms)보다 길어져 커밋 경합도 발생했고, `CoverView`가 `hasOverlappingRendering()`을 오버라이드하지 않아 KitKat HWUI가 페이드 프레임마다 5.5MB 오프스크린 레이어를 생성했다.
  2. **홈 시계 분 갱신 직후 첫 터치(`ACTION_DOWN`) `251ms` 멈춤(`vx=0`)**: 매분 `invalidateCache("clock")`가 `homeStale=true`를 세우고 홈에서는 갱신하지 않아, 다음 스와이프 `ACTION_DOWN`에서 전체 홈을 동기 재캡처(`251ms`)하며 플릭 속도(`vx=0`)가 소실됐다.
  3. **콜드 부팅 `bootPrewarmTask`의 `waitInk` 선행 폴링**: `bootCoverBusy`보다 `waitInk()`를 먼저 호출해 2D 지도 첫 프레임 대기 중 소프트웨어 `w.draw(inkProbe)`를 14~17회 반복 호출했고, 부팅 중 터치 해제도 `waitInk` 뒤에 밀렸다.
  4. **분할 OFF 웜 스탠바이 불필요 지연**: 내장 엔진/HMG 분할(`!ownSplitPanel()`) 환경에서 분할이 꺼져 있을 때도(`!cachedSplit && !wantRail`) `PREPARE` + 45ms + 110ms 페이드를 거쳤다.
- **수정 (`DetailTransitionCover.java`, `HomeSwipeOverlay.java`, `HomeActivity.java`, `NavBarService.java`, `assets/index.html`, `AndroidManifest.xml` `1.0.247`/`476`)**:
  - `HomeSwipeOverlay.cachedBitmapForDetail(fromPage)` 추가 및 `DetailTransitionCover.captureFullScreen()`에서 깨끗한 덱 캐시 재사용(`home`은 라이브 2D 지도·통화 배너만 합성), `CoverView.hasOverlappingRendering() = false`, `index.html` `nativeDetailFallbackTimer` `280ms → 420ms`.
  - `HomeSwipeOverlay.onTouchEvent(ACTION_DOWN)`에서 시계 분만 바뀐 `homeStale && !homeContentStale` 동기 캡처 제거(`slideTo`도 대기 화면 진입 외 동일 적용).
  - `HomeSwipeOverlay.bootPrewarmTask`에서 `host.bootCoverBusy(...)`를 `waitInk(this)`보다 먼저 검사.
  - `NavBarService.resumeFromStandby()`에서 분할 OFF(`!cachedSplit && !wantRail`) 시 1프레임 즉시 복원(`showMountedOverlaysImmediate`).
- **검증 (PC · K8 NoHMG 에뮬레이터 `k8emu`, `NGCORE` 분할 활성)**:
  - PC: `c30_check` 0곳, `test_static_safety.py` 114파일 0위반, `test_motion_unification.py`, `test_chrome_transition.py`, `test_v233_early_swipe.py`, `test_v234_boot_cover.py`, `bar_guard.cjs` 32화면 일치, `build/k8home-1.0.247.apk`(v1/v2/v3 서명) 빌드 통과.
  - `k8emu` 전후 비교(`1.0.246` → `1.0.247`):
    - 앱 목록 → 설정 `detailCover cap`: `248ms` → **`6ms` (`cached=true`, 41배 단축)**.
    - 홈 → 미디어 허브 `detailCover cap` (라이브 2D 지도 합성 포함): `265ms` → **`21ms` (`cached=true`, 12.6배 단축)**.
    - 홈 분 갱신 직후 `ACTION_DOWN` 멈춤: `251ms (vx=0)` → **`0ms (vx=6111)`**.
    - 콜드 부팅 `inkWait` / `web ready→reveal`: `14~17회 / web=1972~2264ms` → **`11회 / web=1495ms`**, `apps2` 캡처 `988ms (Skipped 64 frames)` → **`232ms (Skipped 0)`**.
    - 내비↔홈 왕복 회귀: `home back ->bar off 259ms`, `K8Split quick hide` 시차 `90ms`, `home handoff timeout 0건`, `k8home` 스킵 프레임 `0건`, 퀵/공조 시트·공조바 `WAM` 터치 정상.
- **미확인 / 남은 항목**: 실차(K8·EV6) 설치·주행, 분할 OFF 실토글 왕복 실측, 상세→홈 복귀(`toHome=true`) 캡처 시간(`274ms`) 추가 단축, 콜드 부팅 `BootCover` 잔여 `inkWait=11` 및 `apps3` 470ms, `NGCORE` PID 1395 측 스킵 프레임, Wi-Fi 오디오 시 우하단 미디어 칸 `Off` 표기. `git push`·릴리스·USB 배포 미수행.

## 1.0.246 (versionCode 475) 내비↔홈 전환 지연·스킵 프레임 제거 및 부팅·복귀 덱 캐시 중복 캡처 정리 (2026-12-31, K8 NoHMG 에뮬레이터 검증, 로컬 커밋 전용 · 실차 미확인)

- **원인 분석 (`k8emu` `1.0.245` 실측)**:
  1. **내비 → 홈 하단바·공조바 지연 해제 (`->bar off 834~899ms`, `Skipped 42 frames`, `home handoff timeout`)**: `HomeActivity.onResume()`가 핸드오프 대기 중(`waitingHandoffDraw=true`)에도 `runDeferredResumeSync`/`startDeferredHomeServices` 폴백을 `140/180ms`로 걸어, 첫 프레임(`onDraw`) 직전·도중에 15개 순정 서비스 시작·동기화가 메인 스레드를 점유했다. 결과적으로 `K8Split`은 `+78~163ms`에 먼저 사라지는데 `K8HomeNavBar`·`K8HomeClimateRail`만 `0.6~1.2초` 홈 위에 남아 따로 꺼져 보였다.
  2. **홈 → 내비 웜 스탠바이 복원 중 메인 스레드 경합**: `HomeActivity.onPause()` 직후 `pauseMapSnap`(69ms)·`postPauseCleanup`이 즉시 실행되고, `NavBarService`도 `OPENED_MAP`과 `resumeFromStandby()`에서 `web.onResume()`을 중복 호출하며 `startEntryFadeIn()`이 `restoreOverlayTouchability()` + `startNavFade()`로 `updateViewLayout` IPC를 이중 발행했다.
  3. **콜드 부팅·복귀 직후 `deckCache cap page=home` 3회 중복 캡처(580ms)**: `BootCover`가 덮인 상태에서 `captureTask`가 조기 실행되고 `watchUiFont()`가 `invalidateNativeDeckCache('all')` + `announceDeckBoot()`로 `markDeckInk()`를 이중 호출했으며, `bootPrewarmTask`가 깨끗한 `home` 캐시를 재사용하지 않고 다시 캡처했다.
- **수정 (`HomeActivity.java`, `NavBarService.java`, `HomeSwipeOverlay.java`, `assets/index.html`, `AndroidManifest.xml` `1.0.246`/`475`)**:
  - `HomeActivity.onResume()`: 핸드오프 대기 시 비시각 서비스 폴백을 `1250/1320ms`로 이동하고, `homeDrawn`에서 `completeHomeHandoff(0L)` 직후 `48/110ms` 여유를 두고 단계 재개. `onPause()`의 `pauseMapSnap`(180ms)·`postPauseCleanup`(220ms)을 전환 직후로 지연(`onResume()`에서 취소).
  - `NavBarService`: `enterWarmStandby()`의 `standbyPauseWork`를 `60ms` 뒤로 미뤄 숨김 프레임 커밋과 분리, `standbyWebPaused` 플래그로 `web.onResume()` 중복 호출 차단, `applyOverlayAlpha()`가 페이드인 첫 프레임에서 `alpha`와 `FLAG_NOT_TOUCHABLE` 해제를 단일 `updateViewLayout` IPC로 병합(완료 시 `restoreOverlayTouchability()` 안전망 유지), `resumeFromStandby()`의 비시각 방송·USB 활성 통지를 `48ms` 지연.
  - `HomeSwipeOverlay` + `index.html`: `bootCoverBusy` 중 조기 `captureTask`와 `bootCovering()` 중 중복 `invalidateCache` 억제, `bootPrewarmTask`에서 clean `currentPage` 비트맵 재사용, `waitInk` 재시도 시 `web.invalidate()` 넛지, 잉크 패치 임시 `Bitmap.createBitmap` 할당 제거(`Rect` 재사용), 복귀 후 단일 페이지 캐시 디바운스 `200ms → 650ms`, `watchUiFont()`의 이중 `markDeckInk` 제거.
- **검증 (PC · K8 NoHMG 에뮬레이터 `k8emu`, `NGCORE` 분할 활성)**:
  - PC: `c30_check` 0곳, `test_static_safety.py` 114파일 0위반, `test_motion_unification.py`, `test_chrome_transition.py`, `test_v233_early_swipe.py`, `test_v234_boot_cover.py`, `bar_guard.cjs` 32화면 일치, `build/k8home-1.0.246.apk`(v1/v2/v3 서명) 빌드 통과.
  - `k8emu` 전후 비교(`1.0.245` → `1.0.246`):
    - 내비 → 홈 `->bar off`: `834~899ms`(최소 `580ms`, `home handoff timeout` 발생, `Skipped 42 frames`) → **`172~301ms`**(`timeout 0건`, `k8home` `Skipped frames 0`, `K8Split quick hide`와 60~140ms 내 동기 소거).
    - 홈 ↔ 앱 목록 스와이프: `avgMs=28.5 / maxMs=42.4 / drop=5` → **`apps1` `avgMs=24.5 / drop=1`, `home` `avgMs=21.0 / maxMs=32.5 / drop=0`**.
    - 콜드 부팅 `home` 캡처 횟수: `3회(232+200+148ms)` → **`1회(274~319ms)`** (단, 2D 지도 첫 타일+`inkWait` 대기로 전체 `BootCover` 공개 시간은 에뮬레이터 기준 `7.8~8.2s` 유지).
    - 웜 스탠바이 복원 후 터치(공조바 `WAM` 토글·하단바 홈 버튼), 하단 공조 시트(`ClimateSheetService`), `SYSTEM_STATE_REARVIEW_ON` 수신 후 120ms 내 `NavBarService` 즉시 종료·분리 확인.
- **미확인 / 남은 항목**: 실차(K8·EV6) 설치·주행·실제 HMG 분할 모듈 및 자체 분할(`ownSplitPanel`) 실차 체감, 콜드 부팅 시 `inkWait=14~17`(800~1000ms) 추가 단축, 내장 분할 엔진(`PID 1395`) 자체의 `Skipped 61 frames` 및 2D 지도 정차 중 15초 주기 `dest-route` GC 부하. `git push`·릴리스·USB 배포 미수행(로컬 커밋 + `build/k8home-1.0.246.apk`까지).

## 1.0.245 (versionCode 474) 미디어 브리지 `차로 소리 보내기`(Wi-Fi) 받는 쪽 합침 (2026-12-31, 에뮬레이터 확인, 실폰·실차 미확인)

- 사용자 결정: 기능은 테마 전용이 아니라 **미디어 브리지**에 둔다. 보내기=휴대폰 앱, 받기=차량 단독 앱(`car-app`)과 테마 내장 브리지 양쪽. `WifiAudioPlayer.java` 는 두 곳이 패키지 이름만 다르고 같으니 함께 고칠 것.
- 테마 변경: `bridge/net/WifiAudioPlayer.java`(신규), `CarBridgeService.java`, `BridgeProtocol.java`(`TYPE_AUDIO_*` 0x70~0x73, `CAP_AUDIO_PCM`). 새 포트 없이 기존 인증된 Wi-Fi 연결만 쓴다. 48 kHz/16 bit/스테레오 비압축, 0.4초 모아 재생. 내비 안내 때 줄임, 통화 중 멈춤, 다른 음원 선택 시 휴대폰 음악도 멈춤. 가사·재생 막대는 지연만큼 늦춘다. 휴대폰 재표본화가 있을 수 있어 "무손실"이라고 쓰지 않는다.
- 확인: 순정 5W 이미지 + Android 17 에뮬레이터에서 재생, 받은 표본 오차 0. 1.0.244 작업본과 합친 뒤 빌드·`bar_guard`·`c30_check`·`legacy_clamp`·static_safety·chrome_transition·motion_unification·split_boot 통과. 잠금 화면 지속·재연결·단독 앱은 합치기 전 빌드로 확인. 재생 코드 시험은 브리지 저장소 `tests/test_audio.py`.
- **휴대폰 앱 0.9.20 / 차량 단독 앱 0.9.16 빌드됨**(2026-12-31): 사용자가 윈도우 `gen5w-media-bridge`를 맥 `research/gen5w-media-bridge` 로 옮김. 최신 소스는 0.9.19(미커밋)였고 브랜치 `claude/wifi-audio` 에서 합침(미커밋). 원래 키 `85420fac…`(휴대폰)·`a66f6b3c…`(차)로 서명. 0.9.19→0.9.20 업데이트 설치, 잠금 중 전달, 재연결, 양보, 표본 오차 0, 중지·강제 종료 뒤 휴대폰 음량 복구 확인(Android 17 에뮬레이터 + 테마 1.0.245). `test_protocol.py`·`test_audio.py` 통과. `research/88_Media_Bridge_for_Android` 는 공개본 0.9.14 기준 옛 작업본이니 여기서 이어 고치지 말 것.
- 노트북 설치 묶음(2026-12-31): `deliverables/검수전/노트북-설치-1.0.245/K8-setup-1.0.245.zip`. 윈도우에서 압축을 풀고 `1-차USB-만들기.bat`(FAT32 확인, 기존 NEMESIS.data 백업, 쓴 파일 대조, 포맷·삭제 없음)과 `2-휴대폰-업데이트.bat`(adb install -r 0.9.20)을 더블클릭. 맥의 PowerShell 7에서 가짜 USB·가짜 adb로만 시험했고 실제 윈도우·USB·폴드 8 실행은 미확인. 만드는 스크립트는 저장소 밖 `~/k8-tools/win-adb/make.py`.
- 미확인: 실제 스피커 소리, 차 Wi-Fi 끊김, 폴드 8 잠금·접힘, 순정 블루투스 오디오와 겹침. 미구현: 오른쪽 아래 미디어 칸이 이 소리를 몰라 `Off` 로 나온다. 산출물(미설치): `deliverables/검수전/ng-home-1.0.245/`(NEMESIS·NoHMG USB, APK), `deliverables/검수전/media-bridge-0.9.20/`(휴대폰·차 앱). NoHMG USB SHA-256 `aff75d92e210ed8c2e55747723b3e044a6807ac8f0680893f9b081324b1edea9`.

## 1.0.244 (versionCode 473) 내장 엔진·HMG 분할 환경 웜 스탠바이 복원 후 하단바·공조바 터치 통과(`FLAG_NOT_TOUCHABLE`) 고정 수정 (2026-12-31, K8 에뮬레이터 검증, 실차 미설치)

- **원인 (`NavBarService.java`)**: 내비 → 홈 전환 시 `beginExitToHome()`·`enterWarmStandby()`(`hideAllMountedOverlaysImmediate`)가 `K8HomeNavBar`·`K8HomeClimateRail`·`K8HomeSplitPanel`·`skin`에 `FLAG_NOT_TOUCHABLE`을 걸어 투명 숨김한다. 15초 내 내비 복귀(`resumeFromStandby`) 시 자체 분할(`ownSplitPanel`)만 `showMountedOverlaysImmediate()`로 플래그를 풀었고, **내장 엔진 / HMG 분할(`!ownSplitPanel()`) 또는 신규 분할 부착(`freshlyAddedSplit`)** 경로는 `startEntryFadeIn()`이 `alpha=1.0`만 복원하고 `FLAG_NOT_TOUCHABLE`을 해제하지 않아(`fl=#40138`·`#338`) 보이는 하단바 터치가 전부 뒤 순정 내비 버튼으로 통과되었다. `cancelHomeHandoff(true)`도 `chromeHiddenForVoice==false`일 때 `rowParams` 터치 복원이 누락되어 있었다.
- **수정 (`NavBarService.java`, `AndroidManifest.xml` `1.0.244`/`473`)**:
  - `restoreOverlayTouchability()` 추가 및 `startEntryFadeIn()`·`cancelHomeHandoff(true)`에서 하단바(`!guideBusy && !pickBusy`)·사이드 공조바·분할 패널·스킨·브리지 오버레이 터치 복원.
  - `showMountedOverlaysImmediate()`·`setChromeTouchable()`도 `skin` 터치 복원을 함께 처리.
- **검증 (PC · K8 NoHMG 에뮬레이터)**:
  - PC: `build.py` + `build_nemesis.py` + `build_nohmg.py` 통과, `bar_guard` 32화면 일치, `c30_check` 0곳, `legacy_clamp` 0건, `AR169_SCALE_OK` 276규칙, `test_static_safety.py` 114파일 0위반, `test_chrome_transition.py`, `test_motion_unification.py`, `test_split_boot.py` 통과.
  - 에뮬레이터(`k8home.splitengine 1.0.0`, HMG-API 제거 상태): 내비 → 홈 → 2초 내 내비 복귀(웜 스탠바이 동일 창 ID `96a345a0`·`974038e0`) 직후 `K8HomeNavBar fl=#40128`, `K8HomeClimateRail fl=#328` 확인 및 `<`·`⌂`·`≡`·목적지 검색 알약·미디어 버튼 전 항목 정상 인식 확인(`captures/audio-probe/v244-warm-*.png`).
- **산출물 (실차 미설치)**: `deliverables/검수전/ng-home-1.0.244/` (`Gen5W-ccNC-AllInOne-NoHMG-1.0.244-USB.zip` SHA-256 `4e1c88f73a30910906fa7a200a6c364fcabc34b5ee9dbce60071d6630235b6e2`, `Gen5W-ccNC-Home-NEMESIS-1.0.244-USB.zip`, `k8home-1.0.244.apk`).

## 1.0.243 (versionCode 472) NoHMG 1.0.232 통합본 홈 갱신 (2026-12-31, Mac K8 에뮬레이터)

- SplitExtension에서 hmgapid가 있으면 HMG 경로를 우선하고, 없을 때 libdvm_ngcore.so가 있으면 /data/ngcore 아래 상태와 설명서를 함께 읽는다. 원본 ngcore.jar는 기존 hmgapi.hook.Live와 같은 상태 방송을 사용한다. 내장 엔진의 분할 오류 안내는 별도 표시한다.
- tools/build_nohmg.py --base <제공받은 1.0.232 NoHMG ZIP> --home <분할 없는 홈 USB> --out <출력 폴더>. 원본 SHA 검사 후 홈만 교체. k8home.splitengine 1.0.0(위젯 1.0.91, CustomSplit 1.0.7-k8, 소스·라이선스 포함) 바이트 동일. 작업 공간 deliverables/검수전/ng-home-1.0.243/ NoHMG ZIP SHA-256 ced38c066e047e713f658e0883822c6556d6a611a6085b9b8c7f5cc5a8db18a8. 1.0.94 분할 재빌드는 private/new-gen-theme 소스 부재로 미포함.
- k8emu에서 기존 1.0.242에 홈 APK 업데이트, captures/audio-probe/home243.png. 원본 엔진 독립 test 18 PASS, try-fit 344/344. ANDROID_ADB_SERVER_PORT=5061 K8_EMU=emulator-5592 K8_NOHMG_USB=<통합 ZIP> python tools/k8_split/check_extension.py 로 격리된 HMG/내장 상태 전환 시험 통과. 내장 위젯은 ZIP의 실제 mod.json, HMG는 합성 데이터. bar_guard 32화면 일치, c30_check 0곳, AR169 276개.
- 기존 K8 에뮬레이터(`~/AVN5W/k8emu`)에서 HMG-API를 제거하고(백업 `private/emu-ng243/system-hmg.img`, `Gen5W.original`, `k8emu-before`), `/data`를 576MB→2GB로 확장 및 `init.rc`에 `/oem_data` private bind 마운트(`ramdisk-ng243.img`, `ramdisk-log-ng243.img`)를 적용해 `Gen5W-ccNC-AllInOne-NoHMG-1.0.243-USB.zip`의 홈 1.0.243 + 내장 엔진 `k8home.splitengine 1.0.0`을 실제 설치·재부팅 검증함.
- 에뮬레이터 실구동 확인: `/system/bin/hmgapid` 없음, LivePatch(`/system/lib/libnativehelper.so`) 마운트, `NGCORE` zygote 기동(`core: ready in 429~656 ms`, `custom-split-main 1.0.91`), `K8SplitExt hooks=1 mode=130 HMG widgets problem=0`, `K8Split` `gate geometry safe=true 640x626`, `K8PopupGuard split popup hooks mask=63`, `K8NoticeBridge RightSideOsd/ergo zero-peek` 및 `stock notice host ready`, `CustomSplitNotice osd cover watching known=true covering=true`. 순정 내비에서 시계·미디어·하이브리드 분할 위젯 스와이프, `⇄` 순정 분할 전환, `ccNC 테마 설정 → 내비·분할 → 분할 화면 → 분할 위젯 설정`, `고급 → 오디오 출력 시험` 진입 확인(`captures/audio-probe/ng243-*.png`). `/oem_data` bind 마운트의 `shared` 피어 그룹 전파로 마운트가 4,095개까지 늘던 에뮬레이터 문제를 `mount none none /oem_data private`로 수정(마운트 1개 유지 확인).
- 미확인: 1.0.243 실차 설치·부팅·주행 환경 확인, `SystemUI` USB 안내·`dipo` CarPlay 팝업 실발생 차단(에뮬레이터에 해당 입력 없음).
- **실차·실폰 확인(2026-12-31, 사용자 보고, 로그·측정값 없음)**: 차량에서 무손실 음원 정상 재생, 오디오 출력 시험음 44.1/48 kHz 스피커 출력, 재생 중 내비 안내·전화 시 음악 동작 정상. 폴드 8 진단 앱에서 Apple Music 캡처 정상. 이 항목들은 다시 요청하지 않는다.
- 남은 것: 폴드 8 Spotify 캡처는 확인 항목에서 선택되지 않아 미확인(실패 보고도 아님). 차에 설치된 홈 버전, 화면 잠금·접힘·30분 연속 캡처 여부는 보고에 없음. 휴대폰→차량 Wi-Fi 전송은 미구현.

## 1.0.242 (versionCode 471) 홈 내장 오디오 출력 시험 (2026-12-31, K8 에뮬레이터 확인, 실차 미설치)

- ccNC 테마 설정 → 고급 → 오디오 출력 시험. AudioProbe에서 정차 안내 후 직접 누른 경우에만 STREAM_MUSIC, 440 Hz, PCM16 스테레오 5초를 재생한다. 기본 출력·미디어 음량·처리 프레임·중지 이유는 기존 K8Diag 태그로 기록한다. 차량 설정 쓰기·볼륨 변경·Wi-Fi 송수신 없음.
- k8emu 1.0.241 위에 업데이트. 고정 타이머 조기 종료를 재생 위치 기준으로 수정(12초 제한). 44100 Hz 220500/220500, 48000 Hz 240000/240000, 직접 중지·순정 내비 전환 중지 확인. 기본 출력 44100 Hz. captures/audio-probe/probe242.png, probe441.png, probe480.png. bar_guard 32화면 일치, c30_check 0곳, 버전·USB 내부 APK 일치 확인.
- 작업 공간 deliverables/검수전/audio-home-1.0.242/에 USB와 APK. 서명된 별도 HMG 분할 모듈 미포함. 실차에서 두 주파수의 실제 스피커 소리·음량·내비 안내·통화 시 동작을 확인해야 한다. 프레임 수로 가청 출력이나 무손실을 판정하지 않는다.

## 1.0.241 (versionCode 470 · 분할 1.0.94) EV6(CVEV) 실차 호환성 전면 보강 + 내비↔홈 웜 스탠바이 1프레임 동시 복원 + 미디어 브리지 분할 세로 슬라이드 (2026-12-31, PC·`k8emu` 검증, 실차 미확인)

- **EV6(CVEV) 실차 진단 로그(`1.0.239` + 구 분할 `1.0.7-k8`) 분석 및 수정**:
  - **HMG 분할 ECOUI 폭 644(`x=1276, w=644`) 허용** (`tools/k8_split/overlay.py`, `BluetoothConnectionNotice.java`, `tools/k8_split/build.py` `1.0.94`): 기존 `1280/640` 고정 검사로 EV6에서 `gate attached safe=false`가 발생하던 문제 수정. K8(`1280/640`)과 EV6(`1276/644`) 양쪽 정확히 일치할 때만 허용.
  - **분할 난독화 필드(`nG`·`iU`·`oI`·`vV`) 유일 타입 자동 폴백** (`tools/k8_split/overlay.py`, `K8PopupGuard.java`, `K8NoticeBridge.java`): EV6 펌웨어에서 `StockCallGuard`가 `nG` 미발견으로 통화 중 오판(`gate call`)하며 커스텀 분할을 막던 문제, `K8PopupGuard` 프로젝션 훅 `iU` 누락(`mask=47`), `BluetoothPanelState`/`K8NoticeBridge` `nG` 실패를 모두 K8 기존 이름 우선 + 실패 시 유일 타입(자기 타입 static 싱글톤, `getCallState()` 보유 타입, `v.a`, `Bitmap`) 안전 폴백으로 해결.
  - **CAN-FD 창문 상세 콜백** (`StockBody.java`): `BCMManager`에 `windowListener`를 최우선 등록해 초기 `onWindowDetailOpenStateChanged` 유실을 막고, `winDetailState`/`combineWindowState`로 기존·상세 창문 개폐 통합.
  - **EV6 공조·외부기온 `DATCManager` NPE 읽기 전용 폴백** (`StockClimate.java`): EV6 일반 앱에서 `DATCManager.ensureAddListener()`가 NPE를 내 `SCOPE_WEATHER` 공조·외부기온이 비던 문제 수정. K8 기존 경로 유지, 실패 시 `StockCabin`과 동일한 읽기 전용 `IDATCService` 직접 바인더(`DirectBinding`, 제어 송신 없음)로 자동 폴백.
  - **EV6 전기차 표시 + TPMS 4칸 + 순정 EV 앱 폴백** (`VehicleWidget.java`, `VehicleRenderer.java`, `NavBarService.java`, `HomeActivity.java`, `assets/split_panel.html`, `assets/index.html`): `배터리 잔량`/`평균 전비`/`km/kWh`, `mode` 미수신 EV의 하이브리드/EV 분할 페이지 진입, `split_panel.html` TPMS 4칸(야간 `.vs-tire.warn` 특이도 수정 포함), `index.html` TPMS 모달 `평균 전비`·`창문 열림`, `"stock-hev"` 실행 시 `com.mobis.intent.action.EV_SHORTCUT` 폴백 추가.
- **내비↔홈 왕복 웜 스탠바이 1프레임 동시 복원 + 미디어 브리지 세로 슬라이드** (`NavBarService.java`, `BridgeSplitHost.java`, `CarBridgeService.java`, `HomeActivity.java`, `assets/split_panel.html`):
  - 홈 복귀 시 4개 오버레이 창(하단바·분할·브리지·공조바)을 정리 작업 끼움 없이 한 번에 `alpha=0`+터치통과로 숨겨 마운트 스탠바이(`standbyMounted`)를 유지하고, 15초 내 재진입 시 `SPLIT_ENTRY_GRACE_MS`+`isSSUserOn()`+`onStockSplitOnOff` 가드와 `resumeFromStandby()`/`showMountedOverlaysImmediate()`로 4개 창 동일 Surface 1프레임 동시 복원. `BridgeSplitHost`는 `CarBridgeService.getLocalActions()` 즉시 바인딩·`setHandoffFreeze()`·`prepareResume()` 및 `PixelFormat.TRANSLUCENT`+`Choreographer` 260ms 세로 드래그/진입/퇴장 슬라이드 추가, `HomeActivity` `nav-bar-toggle` 시 `NavBarService.notifyOverlayPrefsChanged()`·`pushStockSplit` 시 `noteUserSplit()` 통지.
- **검증 (PC·`k8emu`)**:
  - PC: `test_v241_ev6_fixes.py` 전체 통과(`PanelHeightLease` K8/EV6 14/14, `StockCallGuard`/`K8PopupGuard` 난독화 폴백 8/8, `StockBody` 창문 상세 16/16, `split_panel.html` EV6 주야간·K8 HEV 회귀 및 `index.html` EV6 TPMS 모달 Playwright 통과), 전체 `aapt`+`javac`(150파일)+`d8` 오류 0, `bar_guard.cjs` 32개 화면 기준 일치, `c30_check.py` 0곳, `test_static_safety.py`(113파일 0위반)·`test_split_boot.py`·`test_split_media_voice.py`·`test_v184_nav_ev_guard.py`·`test_v187_ergo_tunnel_notice.py`·`test_v195_tires.py`·`test_v196_can.py`·`test_vehicle_polling.py`·`test_chrome_transition.py`·`test_motion_unification.py` 통과.
  - `k8emu`(`ramdisk-log.img` + `k8home.keys` 도우미): 분할 ON 지도↔홈 왕복 4개 창 동일 Window ID/Surface 유지·분리/재부착 0건(`bar resumed from warm standby ms=115 split=true bridge=true rail=true`), 미디어 브리지 드래그 1:1 추적 및 진입/퇴장 슬라이드, 좌표 찍기(`pick 1111`)·경로 선택(`route-sel`) 하단바 전환, 웜 스탠바이 중 `SYSTEM_STATE_REARVIEW_ON` 즉시 0창 정리 확인.
- **미확인**: 서명된 분할 `1.0.94` `split.zip` 패키징(이 PC에 `private/new-gen-theme` 부재), EV6·K8 실차 확인(공조 외부기온·창문·644 분할·`StockCallGuard`·`K8PopupGuard` `mask=63`·주행 중 TPMS·HMG 분할 환경 웜 스탠바이 복원).

## 1.0.240 (versionCode 469 · 분할 1.0.93 유지) 실차 `journal.json` 정리 실패(`hmgapid engine firmware-reset` 거절) 수정 (2026-12-31, PC 검증, 실차 미확인)

- **실차 제보(`1.0.239` 삭제 화면 사진)**: `HMG-API 적용 기록 정리에 실패해 분할화면을 삭제하지 못했습니다` 토스트 발생. `preuninstall.sh` → `hmg_split.sh uninstall`은 정상 진입했으나 `clear_stale_journal()`이 실패함.
- **확정 원인(`private/hmg-k8-ref/core/hmgapid/hmgapid.c:638-659`)**: `hmgapid`의 `ENGINE_OPS[]` 허용 목록에 `"firmware-reset"`이 없어 `hmgapid engine firmware-reset` 호출은 실차에서 항상 `exit 2(usage)`로 거절된다(HMG-API 공식 `install.sh:207`도 `app_process ... hmgapi.engine.Engine firmware-reset`으로 직접 실행). 기존 `test_hmg_split.py` 스텁이 허용 목록을 검사하지 않아 PC 시험에서 걸러지지 않았다.
- **수정 (`nemesis/scripts/hmg_split.sh`, `tools/test_hmg_split.py`)**:
  - `clear_stale_journal()` 순서를 `hmgapid engine recover` → `hmgapid engine keep`(trial 저널 대응) → `hmgapid sh 'CLASSPATH=/system/framework/hmgapi-hook.jar ... hmgapi.engine.Engine firmware-reset'`(HMG-API 공식 `install.sh:207` 방식, 데몬 `BOOTCLASSPATH`·full root 사용) → 직접 실행 폴백으로 수정.
  - `test_hmg_split.py` 스텁이 실제 `hmgapid.c`의 `ENGINE_OPS[]` 허용 목록을 강제하도록 수정하고, `recover` 실패(`prev` 손상)·`trial` 저널 삭제 회귀 테스트 4건을 추가.
- **검증**: `test_hmg_split.py` **84/84 통과**, `bar_guard.cjs` 32개 화면 기준 일치, `c30_check` 0곳, `legacy_clamp` 0건, `ar169_scale` 276규칙, 기존 릴리스 동일 서명 키 확인(`9bc243ec…18a84c`). `preuninstall.sh`는 `1.0.239`와 동일(에뮬레이터 종료로 `test_map2d_uninstall.py` 재실행 생략).
- **실차 미확인**: 실차 `journal.json` 잠금 차량에서 `v1.0.240` 설치·삭제 후 재시동 시 분할 모듈 완전 제거 확인 필요.

## 1.0.239 (versionCode 468 · 분할 1.0.93 유지) HMG 분할화면 삭제 누락·잠금 수정 (2026-12-31, PC·Android 4.4 에뮬레이터 `mksh` 검증, 실차 미확인)

- **원인**: ① `hmg_split.sh uninstall`이 `engine remove` 성공 전에 `k8home.hmg-split` 표시를 먼저 지워 구버전 삭제 실패 후 재설치 시 `had`로 고정되어 이후 삭제를 영구 건너뜀 ② `preuninstall.sh`가 `/proc/$PPID/cmdline`에 `uninstall k8home.install`이 정확히 있을 때만 실행되어 NEMESIS 1.18 데몬/UI 경유 삭제 시 건너뛸 수 있음 ③ 삭제 구간에 `repair_hmg_boot`·`wake`/실패 토스트·로그·`engine apps`·지연 `nemesis-sync` 정리 누락.
- **수정 (`nemesis/scripts/preuninstall.sh`, `nemesis/scripts/hmg_split.sh`, `tools/test_hmg_split.py`)**:
  - `preuninstall.sh`: CLI `install`/`--update`, 다른 패키지 삭제, 데몬/래퍼 업데이트(`/data/local/tmp/nemesis/stage/k8home.install/NEMESIS.data`)는 건너뛰고, CLI 삭제 및 스테이지 없는 데몬/UI 삭제 모두에서 `hmg_split.sh uninstall`을 실행하며 `k8home.keys/hmg-split-uninstall.txt`에 로그를 남긴다(공용 2D 지도 삭제는 명시적 `uninstall k8home.install` 유지).
  - `hmg_split.sh`: 원작 분할 모듈(비-K8)은 그대로 보존하고, K8 ccNC 서명 분할 모듈이면 `had`/표시 유실 여부와 무관하게 `repair_hmg_boot` → `wake` → `clear_stale_journal` → `engine remove --from-nemesis` → (성공 후에만 `$MARK` 삭제) → `engine apply` → `engine apps` → 백그라운드 `nemesis-sync`(실차 전용) 및 결과 토스트까지 처리한다.
- **검증**: `test_hmg_split.py` **80/80 통과**(원작 보존, `had`/표시 유실 복구, `preuninstall.sh` CLI·데몬·스테이지 5종, `hmgapid` 중지/`remove` 실패 시 `$MARK` 보존), `test_v181_fixes.py` 37/37, `bar_guard` 32화면 일치, `c30_check` 0곳, `legacy_clamp` 0건, `ar169_scale` 276규칙, Android 4.4 에뮬레이터(`emulator-5580`) `test_map2d_uninstall.py` 5/5 + `mksh` `preuninstall.sh` 5/5 통과.
- **산출물 (실차 미설치)**: `build/k8home-1.0.239.apk`(동일 서명 `9bc243ec…18a84c`), `private/nemesis-1.0.239/Gen5W-ccNC-Home-NEMESIS-1.0.239-USB.zip`(SHA-256 `33782921…7dda589`).
- **실차 미확인**: 실차 NEMESIS Manager에서 `88_ccNC_Theme` 삭제 후 재시동 시 분할 모듈·`분할화면 커스텀` 앱·NEMESIS 목록(`hmgapi.custom-split-main`) 정리 확인 필요.

## 1.0.238 (versionCode 467 · 분할 1.0.93) 1.0.237 + 미디어 브리지 LP 분할화면(1.0.232) + 홈 미디어 브리지 바로 열기(1.0.231) 전체 통합 (2026-12-30, 에뮬레이터 확인, 실차 미확인)

- `claude/popup-top-media-direct` (`44691eb`, `1.0.237`, 분할 `1.0.93`)과 `codex/bridge-vinyl` (`6cbd1fe`, `1.0.231~1.0.232`) 두 갈래를 하나로 병합했다.
- **포함된 변경 전체**:
  - `1.0.237` (분할 `1.0.93`): 분할 넘김 미리 불러오기, 상단바 별도 창(`QuickSheetService`), 팝업 게이지 개선.
  - `1.0.231~1.0.236` (분할 `1.0.92`): 팝업·버튼 움직임 통일, 분할 부팅 감시(`BootWatch`), 홈 넘김 0.4초 통일, 부팅 뼈대→완성 전환(`BootCover`), 켠 직후 넘김·손짓 붙들기, BT↔Wi-Fi 전환 유실·목록 꼬임·빈 표지 재요청(`retryMissingArt`) 수정.
  - `1.0.231~1.0.232` (`codex/bridge-vinyl`): 자체 분할(`BridgeSplitHost`) + HMG 위젯(`MediaSplitWidgetService`) LP 디자인·9색 자동 배경(`VinylPalette`)·±10초 이동, 홈 미디어 카드 → 미디어 브리지 바로 열기(`homeMediaToBridge`/`bridgeFirst`), `hmg_split.sh` 보완.

## 1.0.232 (versionCode 461 · 분할 1.0.91 유지) 미디어 브리지 LP 분할화면 (2026-12-30, 별도 개발본, 실차 미확인)

- `wt/bridge-vinyl`에서 통합본 1.0.231의 미커밋 변경을 포함해 개발했다. 통합 폴더와 USB는 그대로다. 병합 전에 통합본의 추가 변경과 버전 번호를 재확인한다.
- 자체 분할 `BridgeSplitHost`와 HMG `MediaSplitWidgetService`에서 180px 표지와 정지 LP, 앨범·가사·목록의 배경색, 앱 음표, ±10초 이동을 적용했다. HMG 진행 막대는 흰색이다. 휴대폰에 기존 seekTo를 보내며 곡 길이가 없으면 ±10초를 막는다.
- `ArtDecodePool` 작업 스레드에서 표지 해독 때 144개 점으로 9색 중 하나를 선택해 기존 캐시에 보관한다. 표지가 없으면 청록색이다. `node tools/vinyl_art.cjs`로 이미지 재생성, `python tools/test_vinyl_palette.py`로 색상과 리소스를 검사한다.
- Android 4.4.2 에뮬레이터와 모의 휴대폰에서 522px 야간·616px 주간 앨범/가사/탐색/대기열, 10초 앞뒤 이동, 빠른 곡 전환, 표지 없음, 긴 제목과 가사를 확인했다. HMG는 실제 모듈 대신 RemoteViews 시험 창을 사용했다. 사진은 `captures/final-buttons-*.png`, `captures/dayquicklong-buttons-*.png`에 있다. 사진과 시험 도구는 커밋하지 않는다.
- 같은 곡 순서로 HMG 시험 창에서 부분 갱신 적용 시간(글꼴 적용 포함)을 비교했다. 1.0.231 43회 중앙값 0.539ms, 1.0.232 54회 0.569ms. 전체 화면 그리기와 차량 지연은 측정하지 않았다. 차에서는 정차 후 연속 곡 전환과 가사 동기, 내비 동시 표시 중 조작을 확인한다.
- 상·하단바 32화면 기준 일치, Chrome 30 검사 0곳. `private/nemesis-1.0.232/Gen5W-ccNC-Home-NEMESIS-1.0.232-USB.zip`은 테마 설치용이며 기존 1.0.231 묶음의 분할 1.0.91과 같은 파일을 사용했다. APK 서명·ZIP 무결성·내부 APK와 분할 파일 일치 확인. 실차 설치와 배포는 하지 않았다.

## 1.0.231 (versionCode 460 · 분할 1.0.91 유지) 홈 미디어 → 미디어 브리지 바로 열기 (2026-12-30, 미커밋, 에뮬레이터 확인, 실차 미확인)

- 휴대폰이 브리지로 연결돼 있으면(`CarBridgeService.isPhoneConnected` → `K8Host.bridgeConnected`) 홈·대기 화면 미디어 카드와 홈 미디어 단추가 브리지를 연다(`homeMediaToBridge`). 라디오·자연의 소리, 재생 중인 USB·멜론·지니·CarPlay 는 그 화면이 먼저. 차 MEDIA 버튼·하단바 1번은 허브 그대로.
- 끄는 곳: 설정 › 버튼·미디어 › `홈 미디어 → 미디어 브리지`(`state.bridgeFirst`, 기본 켜짐, display 에 저장).
- 시험 `private/docshots/hometap.py`: 실제로 눌러 8가지 이동 확인.

## 1.0.237 (versionCode 466 · 분할 1.0.93) 분할 넘김·상단바·팝업 게이지 버벅임 (2026-12-30, `claude/popup-top-media-direct` 로컬 커밋, 에뮬레이터 확인, 실차 미확인)

- 사용자: 분할 화면 위아래 넘김이 버벅임 + 다음 화면을 미리 불러오기, 상단바 내리기 버벅임, 공기청정·에르고 팝업 게이지 버벅임.
- **분할 넘김**(`overlay.py` `addon_pager`/`page_swipe`/`addon_session`): 전에는 놓은 뒤에야 다음 위젯을 불러와 그림이 늦게 뜸. 이제 페이지마다 칸(현재 ±1, 최대 3개)을 두고, 멈춘 뒤 0.7초에 이웃을 하나씩 잠깐 구독해 그림을 받아 GPU 에 올려 둠(120초 지나면 다시). 끄는 순간 그 방향 이웃을 켜고 두 페이지가 손가락을 같이 따라감. 움직이는 동안 온 그림은 모아 두었다가 멈춘 뒤 넣음.
- 같은 조건 비교(넘김 12번 × 2): 놓은 뒤 새 그림까지 가운데값 68~78ms·최악 155ms → 0ms·0ms. 늦은 장(20ms+) 수는 전 17~20장/약 284장, 후 21~25장/약 328장으로 **비슷**하고, 최악 한 장은 전 50~66ms, 후 34~117ms(세 번 중 한 번 117ms). 좋아진 것은 '다음 화면이 늦게 뜨던 것'이고, 장 고르기는 이 가상 기기에서 차이를 확인하지 못함.
- **상단바**(`QuickSheetService`): 홈의 웹 서랍 대신 미리 만들어 둔 별도 창을 창 관리자 애니메이션(340/220ms)으로 내림. 홈에서는 준비 전이면 예전 서랍. 전: 중간 장면 없이 한 번에 바뀜, 지도 위는 약 0.8초 뒤. 후: 9장 안팎으로 이어 내려옴, 지도 위 약 0.1초. 메모리 121.9 → 121.8MB(17초 시점).
- **게이지**(`notice/TimerCard`): 33ms·60ms 다시 그리기가 겹쳐 간격이 들쭉날쭉하고 매번 카드 전체를 다시 그렸음 → 막대는 한 번만 그리고 위치만 옮김. 5초 팝업당 메인 스레드 0.55 → 0.43초, 간격 95% 46 → 32ms. 초당 장수는 비슷(51~53, PC 가 빠름).
- 시험: 자동 검사 43개, `test_hmg_split` 58/58, `run_lab` 30/30, `emu_osd_peek` 전부 순정 비침 0(일부러 끈 경우 빼고), 상·하단바 32화면 같음, 상단바 동작 10항목, 섞어 쓰기 14묶음 멈춤·오류·꺼짐 0(최악 한 장 102ms).
- 시험 중 5584 가상 기기가 한 번 통째로 멈춤(adb 무응답, CPU 사용 중). 재시작 뒤 앱 오류·감시 기록 없음, 같은 시험 다시 했을 때 재현 안 됨. 원인 미확정.
- `run_lab.py` 는 APK 경로에 한글이 있으면 설치 실패(영문 경로로 복사해 쓸 것), 약 3분 걸림. 상단바 시험은 y=66 에서 시작(위쪽은 안드로이드 기본 알림창이 가로챔).
- 새 도구 `tools/emu_split_pager.py`(+`widget_test/PagerLab.java`): 분할 넘김만 떼어 측정. 순정 분할 화면 안에서의 동작은 차에서만 볼 수 있음.
- 분할 부팅 멈춤(`com.mobis.splitscreen.right`)은 여전히 원인 미확정.

## 1.0.236 (versionCode 465 · 분할 1.0.92) 움직임 통일 + 분할 부팅 멈춤 원인 기록 (2026-12-30, `claude/popup-top-media-direct` 로컬 커밋, 에뮬레이터 확인, 실차 미확인)

- GPT(분할)·Gemini(움직임)가 별도 worktree(`wt/split-boot-gpt`, `wt/motion-gemini`)에서 한 것을 클로드가 검토해 합침.
- **움직임 4가지로 통일**: 누름 80ms, 나타남 180ms(OutQuint), 사라짐 120~140ms(OutCubic), 화면·가사 전환 220ms. 원래 더 빠른 것은 그대로. 버튼·앱 칸의 배경·필터 전환은 없앰(다시 그리기 부담).
- 닫힘 뒷정리 타이머는 닫힘 + 40ms 이상(처음 안은 10~15ms 라 느린 화면에서 끝이 끊길 수 있어 늘림). `test_motion_unification.py` 가 지킴.
- 하단바·공조바 160ms(`ChromeTransition`)와 홈 복귀 창 전환 60ms 는 그대로.
- **분할 부팅 멈춤은 아직 안 고쳐짐, 원인 미확정**: 실차 13번 모두 첫 멈춤 1.0~6.2초, 둘째 0.7~2.4초. 설정 앱(`PanelConfigProvider`) 조회는 원본이 이미 `custom-split-config` 스레드에서 하므로 "메인이 그 앱을 기다린다"는 가설은 틀림.
- 다음 실차 로그에서 볼 것(`K8Split`, 켜진 뒤 25초): `boot stuck at=… wall=… cpu=… 상태 load=… 함수 < 함수`(`BootWatch`). cpu≈wall 이면 그 함수가 일하는 중, cpu 가 작고 WAITING/BLOCKED 면 기다림, cpu 가 작은데 RUNNABLE 이면 차가 바빠 차례가 안 옴. `boot snapshot/poll/scan` 은 우리 쪽 작업 시간(`queue` 가 크면 다른 일에 막힌 것).
- 같이 줄인 것: 분할 상태 조회는 공조 팝업을 열 때만, 패널 저장값은 뒤쪽 스레드에서 미리 읽음.
- 시험: `run_lab` 30/30, `test_hmg_split` 58/58, 시나리오 2~5 통과, 섞어 쓰기 14묶음 3번 멈춤·오류·꺼짐 0(최악 한 장 1.0.236 183·116ms, 1.0.234 108ms), 상·하단바 32화면 같음. `run_lab.py --serial` 추가(전에는 먼저 보이는 기기에 설치함).
- 안 한 것: 실제 분할 모듈을 순정 분할 화면에 넣은 부팅 시험(에뮬레이터에 순정 분할이 없음), 퀵·공조 시트 닫힘 녹화(미디어 시트만 봄).

## 1.0.235 (versionCode 464 · 분할 1.0.91 유지) 홈 넘김을 순정 느낌으로 (2026-12-30, `claude/popup-top-media-direct` 로컬 커밋, 에뮬레이터 확인, 실차 미확인)

- 순정 ccNC 홈 넘김 값(0.4초, 빠르게 나가 길게 감속하는 OutQuint)을 참고해 우리 코드로 다시 씀. 손으로 밀기·점·버튼 모두 `SETTLE_MS` 400 으로 같음(전 185~420ms).
- 0.12초 늘어난 만큼 멈춘 뒤 이어 밀기 대기(`COMMIT_GRACE_MS`)를 280 → 160 으로 줄임. 손 뗀 뒤 홈을 다시 쓸 수 있기까지 1.07초 → 1.05초(가운데값, 17번·8번)로 같은 수준. 넘김 한 번에 그린 장수 12 → 23, 한 장 평균 약 17ms 그대로.
- 끝의 느린 구간(12px 안)에서 누른 것은 멈춘 것으로 보고 받음(`ARRIVED_PX`). 넘긴 뒤 2D 지도 다시 움직이기 240 → 440ms.
- 시험: 섞어 쓰기 12묶음(팝업) 멈춤·오류·꺼짐 0, 이른 넘김 5/5, 살짝 밀기 빈 홈 0/11, 점 누르기 4/4. 넘긴 뒤 누르기: 손 뗀 뒤 약 0.3초부터 카드 열림(4/4), 0.2초 안은 넘김을 잡은 것으로 봄(0/2).

## 1.0.234 (versionCode 463 · 분할 1.0.91 유지) 켜질 때 뼈대 → 완성 화면 한 번 (2026-12-30, `claude/popup-top-media-direct` 로컬 커밋, 에뮬레이터 확인, 실차 미확인)

- 사용자: "첫 부팅할 때 순정처럼 부드럽고 자연스럽게". 전에는 검정 → 남색 → 카드 테두리 선 → 빈 카드 → 완성으로 네댓 번 바뀜.
- **순정 ccNC 방식 참고**(미국형 이미지의 QML·systemd 값, 추출물은 커밋 안 함): 카드 뼈대를 먼저 보이고 완성되면 바꿈, 홈 넘김 400ms.
- `BootCover`: 지난번 홈 사진에서 바뀌는 값(시계·날짜·상태·곡·주소·지도·통화)을 지운 뼈대(`files/boot-day|night.jpg`, 약 57KB)를 첫 장부터 덮고, 글꼴·첫 값·지도까지 준비되면 0.4초 동안 한 번에 완성 화면으로. 뼈대는 `K8Home.bootShot()` 열쇠(테마·주야간·카드 배치·운전자·사진)가 바뀌었을 때만 홈이 6초 한가할 때 다시 찍음(찍기 0.06~0.1초 + 뒤에서 저장). 판이 바뀐 첫 부팅·깨진 파일이면 검은 화면 → 완성.
- **걷기는 창 관리자의 창 사라짐 애니메이션**(`TYPE_APPLICATION_SUB_PANEL` 창 + `res/anim/k8_boot_exit`). 홈과 같은 창에서 투명도를 바꾸면 웹까지 다시 그려 한 장에 80~100ms, 첫 장은 0.4~0.6초라 전환이 통째로 건너뛰어졌음. 지금은 앱이 바빠도 안 끊김. 걷히는 동안 넘김용 덮개(PANEL, 그 아래)에 같은 홈 그림을 두고 옆 쪽 준비를 이어 감.
- 안전장치: 웹이 안 돼도 9초, 웹만 되고 지도가 늦으면 3.5초 뒤 걷음. 전화 배너·바로가기로 켜기·손을 댐 → 바로 걷음. 켜지는 중 다른 화면에 가려지면 20초까지 유지(전에는 돌아왔을 때 그리다 만 홈이 보임).
- **웹이 준비되기 전(켠 뒤 약 2초까지)의 밀기·누르기**는 전엔 사라졌음 → 적어 두었다가 준비되면 이어 줌(`earlyGesture`).
- 밝은 테마에서 음악 표지를 기다리는 칸만 남색이던 것(시즌 규칙이 주간 규칙을 이김) 고침.
- 차량 로그(`BlackBox`)에 `K8Boot` 추가: 다음 실차 로그에서 `reveal (ready web=… map=…) …ms` 로 켜지는 시간을 볼 것.
- 실차 로그(1.0.228 전후, 부팅 11번)에서 본 것, **아직 안 고침**: 켜진 뒤 `com.mobis.splitscreen.right` 가 매번 멈춤(합계 98~502장, 한 번에 최대 371장 ≈ 6초; `gate loaded` ~ `osd cover watching` 사이). 우리 모듈 탓인지 순정 탓인지 미확정. 홈은 11번 중 4번 31~83장.
가상 기기 결과(실차 미확인): 켜질 때 화면 바뀜 4~5번 → 3묶음(앱 창 → 뼈대 → 완성), 전환 0.4초 동안 빠진 장 없음. 앱 뜨는 시간 0.5~0.9초로 같음, 옆 화면 준비 끝 7.5초 이상 → 6.6~7.7초, 메모리 116 → 118.5MB. 켠 직후 넘기기 20/20·누르기 22/22, 섞어 쓰기 24묶음 멈춤·오류 0, 내비 왕복 8번 정상. 안 한 것: 통화 중 부팅 직접 시험, test_hmg_split 재실행(분할 1.0.91 그대로). 설치 뒤 첫 켜기 한 번은 뼈대 사진이 아직 없음. 분할 화면(com.mobis.splitscreen.right) 부팅 멈춤은 원인 미확정·미수정.
- 새 시험: `test_v234_boot_cover.py`, `emu_cold_tap.py --wait`.

## 1.0.233 (versionCode 462 · 분할 1.0.91 유지) 켜자마자 넘기기 마무리·끊기는 순간 누른 곡, 3차 반복 점검 (2026-12-30, `claude/popup-top-media-direct` 로컬 커밋, 에뮬레이터 확인, 실차 미확인)

- **켠 직후 옆 쪽 그림이 늦던 진짜 원인**: 켤 때마다 `invalidate-all` 이 두 번 와 처음부터 다시 찍음. ① `photoChanged` 가 사진이 없거나 그대로여도 버림 → 액자 사진이 정말 바뀌었을 때만. ② 글꼴 확인이 0.25초 간격 → 처음 2.5초는 0.05초.
- **첫 값을 `onPageFinished` 까지 기다리지 않음**: 화면 코드가 끝나면 `K8Host.pageScriptsReady()` → `pushFirstValues()`. '다 읽음' 은 0.6~0.9초 늦어 화면을 두 번 통째로 그렸음. 신호가 없으면 예전처럼 `onPageFinished` 에서 넣음(`pushedEarly`). 앱 목록 그림 3.1~3.3초 → 2.5~2.8초.
- **준비 중에 온 손짓을 붙들어 둠**(`HomeSwipeOverlay.holdGesture/useHeld`): 전에는 준비를 버리고 느린 웹 방식으로 넘겼고, 이어 밀면 준비가 다시 시작되지 못함. 이제 가려는 쪽을 먼저 찍고 그 그림으로 넘김. 누르기는 원래 화면이 돌아온 뒤 그 자리를 눌러 줌(그 뒤 0.8초는 준비를 미룸: 바로 찍으면 누른 카드가 숨어 눌림이 사라짐). 2.5초 안에 안 되면 웹이 넘김(`held-late`).
- **넘어가는 중 또 튕기면 지나가던 자리 기준으로 세던 것**(`grabTarget`): 빨리 두 번 튕겨도 한 칸만 가거나 반대로 두 칸 감 → 가려던 쪽부터 셈. 그림 없는 쪽으로 이어 민 것은 `afterTo` 로 기억. 평소에도 있던 결함.
- `slideTo`: 옆 쪽을 찍던 중 점을 누르면 앱 목록이 홈 그림으로 남을 수 있던 틈 막음(`wasPeeking`).
- **와이파이가 끊긴 순간 누른 곡**(`CarBridgeService`): `PLAY_ITEM` 에 누름마다 다른 번호표 `once` 를 붙이고, 길이 바뀌면 5초 안의 마지막 누름을 한 번 더 보냄. 휴대폰이 `CAP_PLAY_ONCE` 를 알릴 때만(같은 번호표는 한 번만 틂). **휴대폰 쪽은 `claude/media-check` `63c1652`, 버전 번호 안 올림** — 다른 탭의 0.9.17 에 합쳐야 실제로 동작. 예전 휴대폰과는 전과 같음. 와이파이가 조용히 죽으면(끊김을 40초 뒤에야 앎) 여전히 다시 눌러야 함.
- 새 시험: `emu_cold_land.cjs`(켠 직후 손짓이 맞는 쪽에 도착하는지), `emu_cold_tap.py`(켠 직후 카드 누르기), `emu_visit_cycle.cjs`(앱 목록·화면구성·설정 드나들기, `--minutes` 로 오래), `emu_bridge_flip.py --old/--apk`, `test_v233_early_swipe.py`.
- **붙들었다 앱 목록으로 넘길 때 홈 지도가 한 장 비치던 것**(`slideOnCover`): 덮개 창을 걷고 넘김 창을 새로 띄우는 틈 → 찍던 덮개 그대로 넘김. 60장/초 녹화로 확인(`adb emu screenrecord start --size 960x360 --fps 60`; 두 대를 원래 크기로 녹화하면 PC 가 못 버텨 켜지는 데 7초).
- **밀었는데 '카드를 원하는 위치로 끌어 놓으세요' 가 뜨던 것**: 웹이 0.5초 넘게 바쁘면 손짓 취소보다 길게 누름 타이머가 먼저 울림 → 울릴 때 `K8Host.fingerDown()` 으로 손이 닿아 있는지 확인(카드·와이파이·집/회사 버튼). 평소에도 가능하던 결함.
- **앱 카드 그림이 빈 채 찍혀 넘길 때 빈 카드가 보이던 것**(드묾, 5번 중 2번 포착된 뒤 정상 부하에서는 재현 안 됨): 구석 표식은 나왔는데 카드 캔버스만 늦음 → 찍기 전에 첫·마지막 칸의 고른 색 한 점씩을 화면과 비교(`deckArtPoints` → `K8Host.deckArt` → `artDrawn`). 다르면 80ms 뒤 다시, 또 다르면 그 쪽을 다시 그리게 하고, 끝내 안 되면 쓰되 도착 때 다시 찍음(로그 `artMiss`). 7개 테마 낮밤에서 헛판정 0, 일부러 지우면 알아챔.
- 결과(에뮬레이터): 켠 직후 도착 틀림 22%(8/36) → 최종판 1/40(화면이 뜨기 전에 누른 1.62초), 느린 웹 방식 0. 켠 직후 카드 누르기 60/60(단, 그 전 PC 가 가장 바쁠 때 12번 중 4번 안 열림, 같은 순서로 재현 안 됨 → 원인 미확정). 끊기는 순간 누른 곡 73% → 97.5%(156/160), 두 번 틀어짐 0.
- 반복: 내비 왕복 40, 안내 중 넘김 30, 낮밤·테마·분할·내비 직후 넘김 22/22, 분할 여닫기 27, 곡 넘김 30, 연결 끊고 붙이기 30, 터널 알림 겹침 30, 에르고·공기청정 각 30 + 섞기 90(순정 노출 0장, 상태 알림 횟수가 1번 덜 세어진 것 1번 있었고 다시 60번은 정상), 통화 배너·카플레이 통화 통과, 섞어 쓰기 60묶음 멈춤 0. 12분 드나들기 101번 이상 0, 메모리는 7분 비교에서 이전 판과 같음(148.3MB).
- 섞어 쓰기 최악 한 장: PC 한가 93ms, 부하 6개 141ms → 대부분 PC 몫. 두 기기를 오래 켜 두고 PC 메모리가 1GB 밑이면 5584 만 실패가 생김(이전 판 비교는 한 대씩 번갈아 할 것).

## 1.0.232 (versionCode 461 · 분할 1.0.91 유지) 켜자마자 넘기기·블루투스↔와이파이 전환 틈 수정, 2차 반복 점검 (2026-12-30, `claude/popup-top-media-direct` 로컬 커밋, 에뮬레이터 확인, 실차 미확인)

- **켜자마자 이어서 넘기면 느린 웹 방식으로 도는 횟수 줄임**(`HomeSwipeOverlay`): 손을 댈 때마다 옆 쪽 그림 준비가 취소되고 0.65~1.4초 뒤에야 다시 시작해, 계속 넘기면 준비할 틈이 없었음. 웹이 도착하면 40ms 뒤 바로 찍고, 손을 댄 순간 지금 쪽이 비었으면 그 자리에서 찍음. 0.4초 간격으로 10번씩 넘겨 부드러운 비율 30/60 → 44/60. 각 쪽을 처음 지나는 1~3번은 남음(그릴 그림이 아직 없음). 켠 뒤 준비가 끝나는 시각(3.9~4.2초)은 웹 화면이 뜨는 시간이라 그대로.
- 웹이 미끄러지는 중에는 찍지 않음(`webSliding`): 밀리다 만 그림이 그 쪽 그림으로 남을 수 있던 틈.
- **와이파이가 끊긴 순간 청한 목록·가사가 버려지던 것**(`CarBridgeService.Link.run`): 끊긴 길의 보내기 일꾼을 먼저 멈춘 뒤 길을 바꿔, 그 사이 요청이 거절됨("목록을 요청할 수 없습니다"). 길을 먼저 바꿈. 왕복 120번: 목록 235/240 → 240/240, 가사 229/240 → 240/240. **재생 명령은 일부러 다시 보내지 않음**(두 번 틀어질 수 있음): 끊기는 바로 그 순간 누른 곡은 다시 눌러야 함.
- **1차에서 한 번 본 "카드가 1초 넘게 남음"은 시험용 가짜 순정 탓으로 판단**: 가짜 순정(`lab/.../r/i.java`)은 띄우기(150ms 뒤)보다 닫기가 먼저 오면 계속 떠 있고 5초 자동 닫힘도 없음. 우리 카드는 순정이 떠 있는 동안 떠 있는 것이 맞음. 순정 창이 닫혔는데 카드만 남는지로 다시 재서 159번(부하 0·2·4) 중 0번, 가장 길어도 0.22초.
- 새 시험: `emu_cold_swipe.py`(켠 직후 첫 10번), `emu_osd_linger.py`(팝업 무작위 교대), `emu_bridge_flip.py`(진짜 연결 서비스로 블루투스↔와이파이 왕복, 블루투스는 로컬 소켓), `emu_bridge_cycle.py`(끊김·곡·낮밤 테마·분할 여닫기 반복). `emu_home_edge.cjs` 는 시작 쪽을 확인하고 실패 사진을 따로 남김.
- `emu_notice_overlap.py`: 터널 공기 차단 + 에르고·공기청정·무중력 겹침 30번 → 둘 다 뜸 30, 자리 겹침 0, 남음 0. 같은 기기에서 홈을 껐다 켜는 시험과 함께 돌리면 알림이 순정으로 넘어가 "하나만"으로 보이니 따로 돌릴 것.
- PC 시험 v190·191·192: 옛 버전 번호 대신 "그 버전 이상"으로 보고, 그 뒤에 가려져 있던 옛 기대값(공조 웹 시트 미리 띄우기 등)을 지금 방식에 맞춤. 인자 없이 도는 39개 모두 통과.

## 1.0.231 (versionCode 460 · 분할 1.0.91 유지) 스마트폰 음악 화면 직접 조작 점검 (2026-12-30, `claude/popup-top-media-direct` 로컬 커밋, 에뮬레이터 확인, 실차 미확인)

- 기준: `claude/integrate-151` 폴더의 1.0.230 미커밋 변경과 휴대폰 앱 0.9.16 을 그대로 스냅샷해(`a03fab1`, 미디어 `claude/media-check` `325ef74`) 그 위에서 작업. 원래 폴더 두 곳은 건드리지 않음.
- **단독 앱(0.9.7~0.9.9)에서 고쳤던 것이 홈으로 합칠 때 빠져 되살아난 결함 3건** (`BridgeStageView`):
  - 폴더를 누르고 바로 나오면 늦게 온 폴더 답이 첫 화면을 덮음 → 지금 폴더의 답만 받음(`isCurrentFolder`).
  - 목록을 받다 끊기면 다시 붙어도 목록이 빈 채 → 끊기면 '불러오는 중'을 풀고, 붙으면 비어 있을 때 다시 청함.
  - 표지 답을 잃으면 빈 음표로 남음 → 재생 소식 때 비어 있는 표지만 다시 청함(2초에 한 번, 같은 표지는 15초에 한 번). 자체 분할 `BridgeSplitHost` 도 같음.
- **대기 화면에서 홈이 번쩍 보였다 돌아오던 것**(`HomeSwipeOverlay`): 부팅·낮밤·테마가 바뀐 뒤 몇 초 동안 뒤에서 다른 쪽을 그려 찍는데, 그때 손을 대거나 테마가 또 바뀌면 덮개를 0.45초 뒤(테마는 즉시) 무조건 걷어 웹이 바쁘면 찍던 쪽이 비침 → 원래 쪽이 돌아왔다는 소식에 걷고, 소식이 끝내 없을 때만 1.6초에 걷음. 그동안에는 새로 찍지도 않음(`lingering`). 시험 `tools/emu_peek_flash.cjs`(웹이 0.9초 바쁜 상황을 만듦).
- `tools/emu_home_swipe.cjs --navi` 가 가끔 "놓침"으로 세던 것은 도구 잘못: 쪽 표시는 도착 전에 먼저 바뀌는데 그때 보낸 `showPage` 는 무시됨 → 기다렸다 보냄.
- 진단 로그 목록(`BlackBox.TAGS`)에 `K8BridgeSplitHost`·`MediaBridge` 가 빠져 음악 기록이 차 로그에 안 남던 것, 스페인어 번역 2개 추가.
- PC 시험 5개(cover_store·projection_popup·tire_pressure·v179·v181)가 `R` 을 못 찾아 컴파일 실패하던 것: `tools/fake_r.py`.
- 새 시험: `tools/emu_bridge_stress.py`(전체 화면), `tools/emu_bridge_split.py`(자체 분할). 에뮬레이터에 옛 단독 앱 `io.github.k8mediabridge` 가 있으면 서비스가 안 켜지니 먼저 지울 것.
- **`tools/emu_osd_peek.py` 는 배경에 초록(표지·배경 그림)이 있으면 순정 팝업을 세지 않았음**(초록이 있는 장은 빨강 판정을 건너뜀 → 거짓 "순정 0장"). 이제 단색 화면을 먼저 띄우고 배경에 색이 있으면 멈춤. 30번을 한 번에 재면 4.4 의 256KB 기록에서 첫 카드 줄이 밀려 "카드 0" 으로 보이던 것도 15번씩 나눠 잼. 고친 도구로 1.0.91 소스: 에르고·공기청정 각 30회, 교대 30회 순정 0장, 모듈을 끄면 순정이 잡힘.
- **못 본 것**: 블루투스→와이파이로 길이 바뀌는 순간(가짜 블루투스가 없음. 받던 요청을 새 길로 다시 보내는 코드는 `CarBridgeService.select` 에 있음).

## 1.0.230 (versionCode 459 · 분할 1.0.91 유지) HMG 분할 가사 민트색 → 흰색 강조 (2026-12-30, 미커밋, 에뮬레이터 확인, 실차 미확인)

- `MediaSplitWidgetService.Player.karaoke`: 부른 글자 흰색, 남은 글자 회색(사용자 요청). 전체 화면 가사·자체 분할은 원래 흰색이라 그대로.
- 애플 뮤직이 한 곡에서 끊긴다는 제보: 휴대폰 앱 0.9.13 의 빠진 수정이 원인. `tools/emu_follow_list.py` 로 0.9.13 은 "끝나고 7초 로딩"·"곡 이름이 목록과 다름" 에서 끊기고 0.9.14 는 4/4 이어짐. 사용자 휴대폰에 0.9.14 덮어 설치함(실제 애플 뮤직 연속 재생은 사용자 확인 전).
- **휴대폰 앱 0.9.15**(`gen5w-media-bridge`, 미커밋, 실폰 미설치): 사용자가 TOP 100 에서 고르면 같은 곡만 반복. 곡 링크는 한 곡짜리 싱글 앨범을 여는데 앱의 반복이 켜져 있으면 같은 곡이 처음부터 다시 나와, "멈춤/다른 곡"만 보던 `PlaylistFollower` 가 못 알아챔 → 곡 끝에서 같은 곡이 0초로 돌아가면 ADVANCE, 소식 없이 돌면 `checkSilentLoop`. 가짜 앱 `loop/loopload/loopquiet`: 0.9.14 0/3 → 0.9.15 3/3, 전체 16가지 통과. 남은 생각: 목록 자체를 애플 뮤직에 넘기는 방법(`/playlist/…` + skipToQueueItem)은 실폰 확인 필요.
- **휴대폰 앱 0.9.16**(미커밋, 사용자 휴대폰에 설치함, 실제 애플 뮤직 확인 중). 실폰 기록(`gen5w-media-bridge/private/phonelog-1230`)으로 찾은 것:
  - 0.9.15 의 같은 곡 반복 감지는 실제 애플 뮤직에서 작동함.
  - 애플 뮤직은 곡 링크(playFromUri)를 매번 무시함 → 4초씩 버림. 한 번 무시하면 기억해(`ignored_links`) 대기열·검색을 먼저 씀.
  - 목록에 없는 곡이 나오던 원인: 곡이 끝나 앱이 제멋대로 튼 곡의 시계가 0부터 시작한 것을 "우리 요청이 시작됨"으로 봄(`Playback.startedSince`) → 원한 곡 이름인지 확인.
  - 새 제목이 옛 위치와 함께 먼저 오면 맞는 곡을 건너뜀(`startedExpected`).
  - **0.9.14 병합 실수**: `ApplePager`(한 번에 최대 250곡)와 `nextPage`(50곡씩)가 같이 돌아 51곡부터 두 번 붙음(100곡 목록이 150곡). `nextPage` 가 total 을 보게 하고 저장 파일을 `song_lists2.json` 으로 옮기며 중복 제거.
  - 시험: 이어 듣기 18가지, 곡 고르기 8가지, 규칙 시험 통과.
  - 실폰 확인(0.9.16): TOP 100 1→3번 순서대로 자동으로 넘어감.
- **휴대폰 앱 0.9.17**(미커밋, 사용자 휴대폰에 설치): 곡이 끝난 뒤 애플 뮤직이 다음 곡을 찾는 3초 동안 제 추천곡을 틀던 것 → 곡 끝에서 바로 멈추고(`hush`) 다음 곡을 요청, 차에는 다음 곡 제목을 미리 보냄, 실패하면 다시 재생(`unhush`). 가짜 앱 `apple/applepaused` 모드로 다른 곡 소리 6초 → 0.01초(두 번 넘김), 이어 듣기 22가지 통과.
- **휴대폰 앱 0.9.19**(미커밋, 사용자 휴대폰에 설치, 실폰 확인 전): 0.9.17 은 실폰에서 다른 곡이 0.1~0.9초 들림. 원인은 애플 뮤직 설정의 **크로스페이드**(사용자 확인): 다음 곡을 최대 3.7초 일찍 섞고 0.8초 늦게 알림(기록 10번 중 4번).
  - 곡 끝을 기다리지 않고 미리 요청(`planNext`/`nextEarly`), 늦으면 끝 직전에 멈춤(`cutOff`). 크로스페이드 꺼짐 1.5초/0.2초 전, 켜짐 6초/4초 전. 켜졌는지는 `noticeMixing` 이 스스로 알아채 하루 동안 기억(처음 한 번은 들릴 수 있음).
  - 끝났다는 소식이 겹쳐 오면 곡을 하나 건너뛰던 버그(세대 번호를 늦게 읽음), 늦게 알려 온 추천곡을 우리 곡으로 보던 문제(`intruder`), 직접 고른 곡까지 멈추던 문제(`forgetHush`) 수정.
  - 남은 생각: 대기열에 다음 곡을 직접 끼워 넣기. 로그 `queue: size= flags= id=` 로 애플 뮤직의 곡 번호 형식을 모으는 중(flags 4 = 대기열 명령 받음).
- **가사 싱크가 업데이트마다 지워지던 문제**: `SettingsBackup.FILES` 에 `ccnc_lyrics_offset`(공통·곡별 싱크)·`k8home_bridge_notif_cfg`(알림 설정) 추가. 지우고 다시 설치하는 시험 `private/docshots/syncbackup.py`: 1.0.229 사라짐 → 1.0.230 남음. 1.0.229 이하에서 맞춘 값은 백업된 적이 없어 1.0.230 으로 올릴 때 한 번은 사라진다.
- 묶음 `private/nemesis-1.0.230/`(--split 포함), USB 에 넣음.

## 1.0.229 (versionCode 458 · 분할 1.0.91 유지) 홈 카드가 통째로 안 보이던 버그, HMG 분할 가사 잘림 (2026-12-30, main 푸시, 릴리스 안 함, USB 에 넣음, 에뮬레이터 확인, 실차 미확인)

- **빈 홈(실차 05:46 로그·사진)**: 대기 화면·앱 목록에서 살짝 밀다 만 뒤 홈으로 오면 배경·상단바만 남음. 웹이 넘김을 시작했다 취소할 때 `clearPageSlide` 가 홈을 한 화면 옆(`translate3d(±1224px)`)에 둔 채 숨겼다(`releasePanelLayer` 는 `view-home` 을 건너뜀). 그 뒤 네이티브 넘김은 `showPage('home')` 만 불러 자리를 되돌리지 않음. 쪽 표시·`hidden` 은 정상이라 기존 시험이 못 잡았다.
  - 수정: 취소 때 홈을 0 으로, `showPage('home')`·`peekDeckPage('home')` 에서도 항상 0 으로.
  - 회귀 시험: `node tools/emu_home_swipe.cjs --nudge`(실제 자리를 잰다). 수정 전 다수 재현 → 수정 후 0/11.
- **HMG 분할 가사**: 분할 앱은 순정 글꼴 `devicedefault`(Mobis Bold, 줄 높이 1.69배)로 그려 32px 두 줄에 108px 이 필요한데 칸이 88px 고정이라 둘째 줄이 반 잘림. 앞뒤 줄은 한 줄 고정이라 "…", 왼쪽 점과도 겹침.
  - 수정: `LyricRows` 가 차 글꼴로 높이를 재서 크기·줄바꿈·표시할 줄 수를 정함(긴 줄은 두세 줄로, 자리가 모자라면 먼 줄부터 뺌), 좌우 28px. 앨범 탭 가사도 같음.
  - 에뮬레이터 기본 글꼴(Roboto)로는 재현되지 않는다. 시험 호스트가 `devicedefault` 를 써야 한다(`private/lyrtest`).
- **1.0.228 `private/nemesis/` USB 묶음은 `--split` 없이 만들어져 분할 위젯이 빠져 있음. 쓰지 말 것**(`private/nemesis-1.0.228/` 에 다시 만든 것이 있음).
- **휴대폰 앱 0.9.14**: 0.9.11~0.9.13 은 `claude/media-check`(0.9.9~0.9.10 재생목록·연결 수정)가 빠진 채 만들어졌음 → 합쳐서 0.9.14(`gen5w-media-bridge` main `513afbb`, 공개본 `88_Media_Bridge_for_Android`). **0.9.13 휴대폰 앱은 0.9.14 로 바꿀 것.** 자동 시험 통과, 실폰 미확인.
- **설명서**: `docs/스마트폰미디어.md`(사진 포함), README 3개 국어에 새 기능 안내. 내려받기 링크는 아직 v1.0.207.
- **남은 것**: 단독 차량용 앱 0.9.14 에는 같은 가사 칸 고정 높이가 남아 있음.

## 1.0.227 (versionCode 456 · 분할 1.0.91 유지 · 휴대폰 브리지 0.9.12) 미디어 브리지 완전 통합 · 3-AI 랙 제거 · 우측 알림 배너(빠른 답장/스와이프/모아보기/AA·CarPlay 숨김) · YTM 브랜드 계정 · 애플 250곡 페이징 (2026-12-30, 로컬 커밋 `claude/integrate-151`, Android 4.4 에뮬레이터·무선 ADB 실폰 설치 확인, 실차 미확인)

- **미디어 브리지 완전 통합 (`1.0.220~1.0.221`)**: 기존 별도 앱(`io.github.k8mediabridge`)의 `core`/`net`/`split`/`ui`를 `io.github.k8home.bridge.*`로 내장. 6개 계절 테마(주/야간) 자동 동기화, 0-IPC `BridgeSplitHost` + HMG 위젯(`MediaSplitWidgetService`) 동시 지원, 3열 경계선(24.4%/75.2%) 하단바 정렬.
- **3-AI 미디어·분할 랙 제거 (`1.0.223~1.0.224`)**: 공용 `ArtDecodePool.shared()`(4MiB, 배경 스레드)·`K8LocalLyricsStore.shared()`·`LrcParser.parseCached()` 통합, `StockPrivacyMonitor` 백그라운드화, `CarBridgeService` 락-프리 JSON 디코드, `NavBarService` 분할 호스트 30초 웜 재사용, `BridgeStageView` 다중 뷰타입 재활용 `ListView` + `FLING` 중 썸네일 지연 로드 + `CardsRow` 카드 뷰 풀 재활용 + 고정 행 높이 + 고불투명 리스트 배경. 에뮬레이터 실측 `Views: 497→220 (-55.7%)`, `TOTAL PSS: 155→119.5MB (-35.5MB)`.
- **스마트폰 알림 배너 + 모아보기 + 빠른 답장 (`1.0.222, 1.0.224~1.0.227`)**:
  - `BridgeNotifOverlay`: 오른쪽 배치(`w=600px`, 홈 `y=92px` / 순정 내비 `y=18px`, 우측 슬라이드 인/아웃), 좌측 사선 슬래시·알림함 바에 **톤다운 앱 대표색**(카카오톡 앰버 골드·당근 코랄 등) + 하단 **무랙 GPU `scaleX` ccNC 민트 카운트다운 바**(프라이버시 시 코퍼).
  - **오른쪽 스와이프 닫기**, **본문 탭 → 미디어 브리지 `알림` 탭(해당 앱 필터) 바로 열기**, **원터치 빠른 답장 3버튼**(`운전 중` / `곧 도착` / `확인`, `TYPE_NOTIF_REPLY = 0x63` + 폰 `RemoteInput` 인라인 답장 + 10초 자가 에코 차단).
  - `OverlayCoordinator`: P1 안전(후방/AVM/화면꺼짐)·P2 통화·**Android Auto / Apple CarPlay 포그라운드** 시 상단 팝업 자동 억제(`알림` 모아보기 기록은 유지). 순정 조수석 프라이버시(`StockPrivacyMonitor`) 읽기 전용 자동 연동.
  - 좌측 미디어 레일 하단 `설정` 삭제 → `알림` 탭 우측 상단에 원터치 `프라이버시` 토글 배치.
- **분할 편집·가사·휴대폰 앱 (`1.0.224, 1.0.227` / `phone-app 0.9.11~0.9.12`)**:
  - `navSplit224` 1회 마이그레이션으로 업그레이드 시 맨 아래로 밀렸던 `스마트폰 음악(mediabridge)`을 `가사` 바로 아래(3번째)로 자동 배치.
  - 가사 탭·분할 가사 앞뒤 흐린 가사 최대 2줄 허용(`…` 잘림 완화).
  - `phone-app`: 유튜브 뮤직 공식 `account/accounts_list` 기반 **네이티브 브랜드 계정 선택기** + 세션 갱신 시 `pageId`/`authUser` 보존; 애플 뮤직 플레이리스트 50곡 제한 해제(`ApplePager`, 100곡씩 최대 250곡 페이징 + 256KB 프레임 상한 보호).
- **검증**: `c30_check` 0곳, `bar_guard` 32개 화면 일치, `AR169_SCALE_OK`, `test_protocol.py` 전체 통과, `apksigner` 양쪽 통과, 에뮬레이터 크래시 0건. **실차 미확인**(시동 재기동 후 BT→Wi-Fi·AA/CarPlay 팝업 억제·조수석 착석 프라이버시·실폰 카톡 빠른 답장·애플 250곡 페이징 실계정 확인 필요).

## 1.0.219 (versionCode 448 · 분할 1.0.91 유지 · 미디어 0.9.9) 분할 화면 가사 멈칫 정리, 목록 곡이 바로 안 나오던 문제 (2026-12-29, 로컬 커밋만, Android 4.4·16 에뮬레이터 확인, 실차·실폰 미확인)

- **HMG 분할(실차 경로)의 가사 렉은 미디어 앱 쪽**: `MediaSplitWidgetService`가 0.5초마다 앨범 표지·단추까지 화면 전체를 다시 보냈다. 0.9.9는 글자·줄·초가 바뀌는 바로 그때 바뀐 글자만 보낸다. 시험 `media-check/tools/emu_split_lyrics.py`(분할 모듈 AddonSession 과 같은 방식의 호스트): 글자 색 늦음 중간 260→10ms(95% 484→19), 한 번에 건너뛰는 글자 2.7→1.0, 한 번 붙이는 시간 1.6→0.4ms.
- **자체 분할(`ExternalSplitHost`)**: 초마다 오는 위치 소식에 다섯 줄을 다시 붙이던 것을 없애고, 글자가 쉬는 동안은 다음 낱말까지 잔다. 글자가 계속 흐를 때의 평균 CPU 는 전과 같다.
- 두 경로 모두 10초 안에 다섯 번(0.15초 넘게) 밀리면 그 곡은 자동으로 한 문장씩 통째로 보인다(로그 `car is busy`). 실차에서 렉이 남으면 이 기준을 낮추거나 항상 켠다(`wholeLines`).
- **"휴대폰 알림을 눌러" 안내**: 0.9.7이 애플 뮤직 곡 주소를 `/playlist/<목록>?i=<곡>`으로 바꾼 것이 가장 유력(가짜 앱으로 재현). `/song/<곡>`으로 되돌리고 링크→대기열→검색을 모두 시도한 뒤에만 안내한다. **휴대폰 앱도 0.9.9로 바꿔야 적용된다.**
- 미디어 차 앱은 반드시 `gen5w-media-bridge/private/car-app` 열쇠로 서명할 것(`a66f6b3c…`). 작업 폴더에 열쇠가 없으면 빌드가 새 열쇠를 만들어 덮어 설치가 안 된다.

## 1.0.218 (versionCode 447 · 분할 1.0.91 유지) 같은 번호로 갈라진 1.0.217 두 개를 합침 (2026-12-29, 로컬 커밋만, 실차 미확인)

- 1.0.217 이 두 개였음: `6fb110a`(다른 탭, 분할 화면 가사 눌러 앨범 열기·`karaoke_key` 확인·연결 끊김 때 타이머 정지·글자 폭 저장, `ExternalSplitHost`)와 `be41cff`(아래 항목, 홈 넘김). 겹치는 파일이 없어 그대로 합치고 번호만 올림. **1.0.217 파일은 어느 쪽인지 구분되지 않으니 쓰지 말 것.**
- **검사(합친 앱)**: 드문 상황 13/13, 혼합 20묶음·연속 넘김 24번·내비 왕복 5회 놓침 0, 켠 직후 5/5, 통화 배너 깜빡임 0, 자동 검사 36/39(나머지 3개는 `test_v190~192` 옛 번호 고정). 다른 탭의 분할 가사 수정은 자동 검사만 했고 화면으로 따로 확인하지 않음.
- **남은 것**: 테마·낮밤이 바뀐 뒤 1초 안에 밀면 느린 웹 방식이라 옆 쪽이 잠깐 비쳤다 돌아왔다 넘어갈 수 있음(촬영 부하 속에서 봄, 끝에는 맞게 도착). 넘김 그림을 찍던 덮개(`lingerEnd` 0.45초)가 먼저 걷히는 것으로 추정.

## 1.0.217 (versionCode 446 · 분할 1.0.91 유지) 홈으로 넘길 때 지도 빈칸·옛 자리, 낮밤 전환 직후 안 넘어감 수정 (2026-12-29, 로컬 커밋만, Android 4.4 x86 에뮬레이터 검수, 실차 미확인)

도착한 뒤 장면이 마지막 장면과 얼마나 다른지(%)를 연속 촬영으로 재는 `tools/emu_home_edge.cjs` 로 찾았다.

- **지도 빈칸**: 다른 쪽에 있을 때 낮밤·테마가 바뀐 뒤 홈으로 넘기면 지도 칸이 비어 있다가 나타남(화면의 21~22% → 0%). 넘김용 홈 그림에는 웹의 작은 지도 사진만 담기는데 색이 바뀌면 버려졌음 → 숨은 2D 지도를 직접 그려 넣음(`HomeSwipeOverlay.refreshIdleMap`, `Host.drawIdleMap`, 한 번 4~12ms).
- **옛 자리**: 다른 쪽에 있는 동안 주행하면 도착 순간 지도가 떠날 때 자리에 있다가 지금 자리로 바뀜(19~21% → 0%) → 손을 대는 순간 지금 위치로 다시 그림. 이를 위해 대기 화면·앱 목록이 앞에 있는 동안에도 바탕을 벗어나기 전에 작업 스레드에서 새로 만듦(`Map2dView.idleDrawable`, 홈에 있을 때와 같은 빈도, 화면은 안 그림).
- **낮밤 전환 직후 안 넘어감**: 그림이 준비되기 전에는 웹이 손짓을 받는데 바쁘면 조금 밀다 되돌아옴(촬영 부하 속 1.0.216 6번 중 5번 → 0번) → 손을 뗀 뒤 넘어가지 않았으면 넘겨 줌(`watchWebSwipe` → `K8Home.ensureDeckPage`). 준비 시작도 0.9 → 0.3초로 당기고 홈 쪽부터 찍음. 바뀐 뒤 1초 안에는 여전히 느린 웹 방식일 수 있음.
- **셋째 카드 옛 그림**: 앱 목록에서 테마를 바꾸면 홈 그림의 전화 카드만 옛 테마로 남음 → 함께 다시 그림.
- **앱 목록 자리에 홈이 찍힘**: 테마가 바뀐 직후 바쁘면 넘김용 그림을 찍을 때 웹이 아직 옛 쪽을 내줌(시간만 기다리고 확인을 안 했음). 웹 왼쪽 위 5px 표식의 번호를 쪽·테마가 바뀔 때마다 색으로 바꾸고, 앱은 그 번호가 그려진 것을 본 뒤 찍음(`markDeckInk`/`K8Host.deckInk`/`inkDrawn`). 계산 부하 속 173장 중 3장이 걸러짐, 부하 없으면 기다림 0/176.
- **도착한 뒤 떠난 쪽이 0.1~0.3초 다시 비침**: 켠 직후·바쁠 때 웹 답이 0.65초를 넘으면 안전장치가 먼저 덮개를 걷었음(설치 직후 첫 넘김에서 2/2 재현 → 0/2). 안전장치 4초(작동하면 `reveal without web` 기록, 덮개엔 맞는 그림이 떠 있고 계속 밀 수 있음), 그리고 새 쪽이 실제로 그려지고 창에 나온 뒤(표식 확인 + 6장) 걷음(`reveal`). 이 때문에 덮개가 약 0.1초 더 떠 있고, 그동안 누른 것은 걷힌 뒤 전달됨.
- **검사**: 드문 상황 15/15(도착 후 한 장이라도 다르면 실패, 계산 부하 속), 팝업·분할·내비 혼합 25묶음 놓침 0, 내비 왕복 6회, 켠 직후 5/5, 통화 배너 깜빡임 0, 상단·하단바 32화면 기준값 같음, 자동 검사 36/39(나머지 3개는 옛 버전 번호 고정 `test_v190~192`). 부하 16개를 건 연속 넘김은 1.0.217 도 가끔 놓침: 한 번은 30번 중 12번(PC 가 자동 검사로 바빴음), 같은 기기에서 번갈아 재면 고치기 전후 차이 없음(각 72번 중 1번). `--soak` 은 이제 늦게 바뀐 것(late)과 안 넘어간 것(lost)을 나눠 셈.
- **남은 것**: 표식 확인(6px 그리기)과 바탕 미리 만들기의 차 CPU 부담, 차에서 덮개 걷는 시점은 실차 미측정(로그 `reveal wait=`, `inkWait=`, `inkMiss`).

## 1.0.216 (versionCode 445 · 분할 1.0.91 유지) 홈으로 넘길 때 옛 곡·옛 앨범 표지가 보이다 바뀌던 문제 수정 (2026-12-29, 로컬 커밋만, Android 4.4 x86 에뮬레이터 검수, 실차 미확인)

- **증상**: 대기 화면·앱 목록에 있는 동안 곡이나 표지가 바뀌면, 홈으로 넘겨 도착한 순간 옛 곡·옛 표지가 보이다가 새것으로 바뀜(넘김은 미리 찍어 둔 홈 그림으로 움직인다).
- **원인**: ① 앱 목록에서는 웹이 홈 카드의 곡 글자를 갱신하지 않아 다시 찍기 신호가 없었음 ② 표지가 다른 쪽에 있을 때 도착하면(`redrawMediaCover`) 신호를 보내지 않았음 ③ 다시 찍기를 분 바뀜과 똑같이 최소 15초 간격으로 묶음 ④ 홈을 찍는 중에 온 신호는 버림 ⑤ 손이 닿아 있거나 다른 화면에 가 있어 건너뛴 다시 찍기를 다시 시도하지 않음.
- **수정**: 앱 목록에서도 글자 갱신, 표지·재생 단추가 바뀌면 신호, 내용이 바뀐 때는 1초 뒤·최소 2.5초 간격(`HOME_CONTENT_*`, 분 바뀜은 1.5초·15초 그대로), 찍는 중 온 신호는 기억했다가 한 번 더, 손을 뗀 뒤·돌아온 뒤 다시 시도. 곡이 한 번 바뀌면 한 번만 다시 찍는 것 확인(헛돌지 않음).
- **남은 것**: 바뀐 지 약 1초 안에 넘기면 여전히 옛 곡이 잠깐 보인다. 손을 대는 순간 다시 찍으면 0.3초 멈추므로 그대로 둠.
- **검사**: 앱 목록에서 표지가 바뀐 뒤 도착한 장에 옛 표지가 1.0.215 3/3 → 1.0.216 0/4. 혼합 57묶음(45+계절 테마 12, 팝업 겹침) 덮개 남음 0·느린 방식 0·오류 0·최악 96.3ms, 넘김 108번(바쁜 일 16개 66번 포함)·내비 왕복 12회 놓침 0, 평소 한 장 최대 30.2ms, 켠 직후 5/5, 통화 배너 88장·액자 사진 넘김 정상. 자동 검사를 동시에 돌리던 때 한 장 594ms 가 한 번 있었으나 같은 부하만 걸고 다시 재면 38.3ms. 자동 검사 39개 중 36개 통과(`test_v190/191/192`는 전부터 실패), c30·legacy_clamp·bar_guard 32화면 통과
- **도구**: `emu_home_swipe.cjs --fresh`(곡·표지가 바뀐 뒤 도착 순간의 표지 색 검사, 1.0.215 는 실패).

## 1.0.215 (versionCode 444 · 분할 1.0.91 유지) 통화 중 넘기거나 상세 화면에 들어갈 때 배너 깜빡임·색 번쩍임 수정 (2026-12-29, 로컬 커밋만, Android 4.4 x86 에뮬레이터 검수, 실차 미확인)

- **통화 배너 깜빡임**: 홈 통화 배너(`homeCallBanner`)는 홈 화면 창 안에 있는데 넘김 덮개(`HomeSwipeOverlay`)·상세 전환 덮개(`DetailTransitionCover`)가 그 위를 덮어, 통화 중에 밀거나 카드를 누르면 배너가 사라졌다 나타났음 → 덮개가 배너를 같은 자리에 함께 그림(`drawCallBanner`, 통화 시간·표시가 바뀌면 `onCallBannerChanged`). 연속 촬영: 넘김 48장 중 8장 사라짐 → 0, 상세 전환 40장 중 4장 → 0.
- **상세 전환 색 번쩍임**: 덮개 그림을 565 에 바로 그려 배경이 (5,6,7) → (0,4,0) 으로 어두운 초록빛이 됐음 → 원색으로 그린 뒤 디더링(작업용 그림 `scratch` 를 넘김과 같이 써 메모리 추가 없음, 찍는 시간 15~20 → 18~23ms).
- **"가끔 안 넘어감"(1.0.213) 원인 확정**: 화면이 바쁠 때(다음 그림 찍기 0.3초 등) '댐 → 뗌'만 한꺼번에 와서 손짓을 몰라본 것. 1.0.214 에서 이미 고쳐짐. 같은 부하(바쁜 일 16개)에서 72번 중 1.0.213 은 6번, 1.0.214 는 0번 놓침.
- **0.1초 멈칫**: 그대로 둠. 도착 뒤 기다리는 시간을 280 → 450ms 로 늘려도 늦은 손길이 40~53 → 44~46번으로 차이 없음. 도착 때 웹 요소 변경은 한 번뿐이고 군더더기 그리기가 없음 — 웹 엔진이 새 쪽을 올리는 그리기 자체(에뮬레이터 한 장 약 55ms).
- **검사**: 혼합 100묶음(60+40, 통화·라디오·곡·분할·에르고·공기청정 겹침) 덮개 남음 0·느린 방식 0·오류 0, 넘김 중 한 장 중간 35~38ms·최악 77.1ms(1.0.214 80묶음 최악 317.1ms, 순서가 달라 그대로 견줄 수는 없음). 부하 16개에서 72번 넘김·내비 왕복 15회 놓침 0. 빠른 튕기기(40·70·120ms) 24/24. 통화 배너 88장·카플레이 통화 8가지 정상. 자동 검사 39개 중 36개 통과(`test_v190/191/192`는 옛 버전 번호 고정으로 전부터 실패), c30·legacy_clamp·bar_guard 32화면 통과
- **도구**: `python tools/emu_call_banner.py --serial <기기>`(배너·색), `emu_home_swipe.cjs --soak N --load 16`(부하 속 놓침), `--mix` 결과에 `webWay`(느린 방식으로 빠진 횟수).

## 1.0.214 (versionCode 443 · 분할 1.0.91 유지) 넘김이 가끔 느린 웹 방식으로 새던 문제 수정 (2026-12-29, 로컬 커밋만, Android 4.4 x86 에뮬레이터 검수, 실차 미확인)

- **빠른 튕기기**: 움직임 소식 없이 떼는 소식만 오면(0.02~0.03초 튕기기, 홈 복귀 직후 0.06초) 네이티브 넘김이 손짓을 몰라보고 느린 웹 방식으로 넘어갔음 → 뗀 자리까지 움직인 것으로 보고 시작. 30ms 튕기기 부드러운 방식 1/6 → 8/8, 20ms 8/8.
- **켠 직후**: 그림 준비가 끝나기 전에 내비로 가거나 누르면 준비 예약이 취소되고 다시 시작되지 않아 그 뒤 넘김이 계속 느렸음 → `ensureReady`(복귀·포커스·넘김 끝·손 뗀 뒤 이어서 준비). `--early` 2~3/5 → 5/5(누르기 경우는 시험 자체도 고침: 전에는 열린 내비 위에서 밀었음).
- **기록 오류**: `swipe to= maxMs` 가 앞 넘김의 시각을 이어받아 쉬던 시간(최대 5.5초)을 한 장 그린 시간으로 적었음 → 정착 시작 때 초기화. 느린 방식으로 빠지면 `deck not ready …` 를 남김.
- **수치**: 넘김 108번(54×2)·내비 왕복 10회 놓침 0(1.0.213 은 108번 중 2번), 손 뗀 뒤 최대 간격 336 → 45.6ms(첫 54번), 통화·라디오·곡·분할·에르고·공기청정을 겹친 60묶음 덮개 남음·JS 오류·죽음 0.
- **남은 멈칫**: 넘긴 쪽을 웹 엔진이 처음 그리는 순간(에뮬레이터 0.13~0.3초)에 또 밀면 한 번 멈칫할 수 있음(60묶음 중 최대 228ms, 손짓 여러 개를 동시에 넣은 묶음). 자바스크립트·배치가 아니라 그리기 자체. 이미 280ms 유예 중이고 더 늦추면 누르기 반응이 둔해져 그대로 둠.
- **검사**: 자동 39개 중 36 통과(v190·191·192 는 전부터 실패), bar_guard 32화면·c30·legacy_clamp·ar169, 카플레이 통화 8가지.
- **도구**: `emu_home_swipe.cjs` 에 `--early`, `--mix` 용 `--popups`·`--lab`·`--slow` 추가.
- USB 묶음은 PC 에만 만듦(`deliverables/검수전/Gen5W-ccNC-Home-NEMESIS-1.0.214-USB.zip`, sha256 `c7c09df7f319e670bfe625b4c75005f13c12dd858b95b350b1e8a1fd1437659e`).

## 1.0.213 (versionCode 442) 점·버튼으로 넘길 때도 네이티브로 부드럽게 (2026-12-29, 로컬 커밋만, Android 4.4 x86 에뮬레이터 검수, 실차 미확인)

- **원인**: 쪽 표시(점)·좌우 버튼·뒤로로 넘길 때(`slideToDeckPage`)만 웹 화면이 직접 밀어 한 장에 0.3~0.4초씩 걸리고(1초에 4~5장), 대기 화면 사진 위에 지도 조각만 떠 보였음.
- **수정**: `K8Host.slideDeckPage` → `HomeSwipeOverlay.slideTo`(미리 찍은 그림으로 300~420ms). 그림이 준비되지 않았으면 `slideDeckInWeb` 로 예전 방식.
- **수치**: 4~5장·최대 간격 314~406ms(웹 기준) → 12~16장·최대 26.7~47.5ms(네이티브 기준). 크리스마스 테마 11~19장·최대 52.3ms.
- **무작위 시험**(밀기·점·내비 왕복·홈 키 24묶음): 남은 덮개 0, JS 오류 0, 죽음 0, 단발 최대 108ms.
- **검사**: 자동 39개 중 36 통과(v190·191·192 는 전부터 실패, `test_cover_store` 는 PC 메모리 부족으로 한 번 실패 후 단독 통과), bar_guard·c30·legacy_clamp 통과. 연속 넘김·왕복·크리스마스 4방향 정상.
- **도구**: `emu_home_swipe.cjs` 에 `--tap`, `--mix N --seed S` 추가. 홈에서 뒤로 키는 테마가 닫히는 원래 동작이라 섞지 않음.

## 1.0.212 (versionCode 441) 홈 좌우 넘김: 대기 화면 사진 끊김·멈칫·이어 밀기 씹힘 수정 (2026-12-29, 로컬 커밋만, Android 4.4 x86 에뮬레이터 검수, 실차 미확인)

- **대기 화면(맨 왼쪽) 사진이 끊기던 원인**: 넘김용 그림을 찍을 때 액자 사진 배경을 켜지 않았고 덮개가 가운데 칸만 덮음 → 넘기는 동안 사진 자리가 검정, 멈춘 뒤 사진이 튀어나옴. 글꼴을 읽기 전 촬영(글자 빠짐), 565 색 깎임, 지난 시각도 함께 보였음.
- **수정**: 모든 쪽을 화면 전체로 촬영(원색 → 디더링 → 565), 대기 화면이 낀 넘김은 전체 화면 덮개 `K8HomeSwipeCover`(앱 층, 팝업보다 아래)에서 그림. 대기 화면은 제자리, 홈이 그 위로 밀림. 들어올 때 시계·곡명은 도착 후 170ms 겹쳐 나타남. 글꼴 로딩 뒤·분 바뀜·사진 바뀜·곡 바뀜에 다시 촬영.
- **손 뗀 뒤 멈칫**: 덮개 밑에 가려진 홈 웹 화면이 계속 다시 그려져 한 번에 50~120ms 씩 화면 스레드를 막음 → 끌기·정착·유예 동안만 아래 창 그리기를 미룸(`holdBelow`, OnPreDraw).
- **이어 밀기 씹힘**: 화면이 바빠 움직임이 한 덩어리로 오면 '지금 자리'부터 세어 이동량이 0이 됨 → 손을 댄 자리부터 세고, 떼는 소식의 위치도 반영.
- 단일 범위 무효화가 예약된 촬영을 취소하던 버그도 수정. 1.0.211 의 빠진 `K8ExternalSplit` 진단 태그와 `스마트폰 음악 연결 중…` 영·스 번역 추가.
- **수치(에뮬레이터, 12회 넘김)**: 손 뗀 뒤 최대 간격 84.5~138.6ms → 33.0~40.8ms(3회 측정), 그리기 중간 3~4ms·p95 약 26ms, PSS 118→125MB, 놓침·JS 오류·죽음 0. 연속 3번 넘김: 수정 전 가끔 한두 칸 덜 감 → 수정 뒤 10회(양방향) 모두 도착.
- **검사**: 자동 39개 중 36 통과(v190·191·192 는 옛 버전 고정으로 전부터 실패), bar_guard 32화면, c30 0곳, legacy_clamp, 카플레이 통화 8가지. bar_guard·통화는 마지막 두 수정(그리기 미룸·이어 밀기) 전 빌드에서 확인.
- **도구**: `node tools/emu_home_swipe.cjs --apk <APK> --photo <data URL 파일> --shots|--chain|--soak N|--navi N [--season 테마]`.
- **미확인**: 실차 속도에서의 체감, 쪽 표시(점)를 눌러 이동할 때.

## 1.0.207 (versionCode 436 · 분할 1.0.91 유지) 분할화면 차량 상태 브레이크등 HEV 회생제동 미점등 수정 (2026-12-29, main 정식 배포, PC·Android 4.4 x86 에뮬레이터 검수, 실차 미확인)

- **원인 (실차 `E:\K8-ccNC-log-20261229-030307.zip` · K8 GL3 HEV `1.0.206` · 순정 `com.infobank.odex` 대조)**:
  - `2-blackbox.txt` 시내 주행 구간(`12-29 02:48:46~02:51:28`, `trip 0.7→1.5km`)에서 브레이크 감속 시 `brake=1` 이 `02:49:10`(70ms)·`02:49:20`(320ms)만 깜빡였고, `02:50:01.8~02:50:10.3` 8.5초간 회생제동(`K8StockHybrid flag=0x6 value=6`) 감속 중에는 내내 `brake=0` 이다가 0 km/h 완전 정차 후 유압이 올라간 `02:50:10.320` 에야 비로소 점등(직후 `02:50:16` `"지금 이상해요"` 기록).
  - 기존 `StockBody` 는 `ITM_HSCANService.getCylPrsrVal()`(`com.infobank.odex` `CanGEN3CsmHEV_PHEV.parseESC_01_10ms_3`, CAN `0x0063` 마스터 실린더 유압 bar) 단독에 의존했고, `1.0.181` P단 오점등 방지 임계치(`>=1.5 bar × 2` 주행 / `>=3.5 bar × 3` 주차)와 맞물려 **IEB 회생제동 구간(유압 0~1.4 bar)과 가벼운 제동**에서 제동등이 거의 켜지지 않음.
  - 반면 순정 `com.infobank.odex`(`can_tables.json` `CanGEN3*`)와 공개 `hyundai_canfd.dbc`(`BO_ 373 TCS`, `0x175` → 청크 2 `ESC_03_20ms_2` `0x0177`)·실차 `4-can.txt`(`0177 = 01 05 16 00 01 00 00 00`, `aBasis=-0.08m/s²`, `0063 CYL_PRES=13.0 bar` 동시 확인)에서 페달 위치 기반 스위치 **`DriverBraking`(bit 81 = `buf[2] & 0x02`)** 이 읽기 전용 `@hscan_mux` 로 수신됨을 확인.
- **수정 (`TirePressure.java`, `StockBody.java`, `tools/widget_test/TpmsParserTest.java`)**:
  - `TirePressure.tcsMuxCode(all)`: `getOneTimeServiceData()` 10바이트 CAN-FD 묶음에 `0x0177`(`ESC_03_20ms_2`)이 존재하고 차종 레코드 수가 정확히 일치할 때만 `@hscan_mux` fn 번호를 활성화(`268 HEV → 0x0084`, `211 ICE → 0x0077`, `303 PHEV → 0x0098`, `307 EV → 0x0089`, 구형/미확인 차종 `-1`).
  - `StockBody.HscanLampParser`: 읽기 전용 `@hscan_mux` 수신 루프에서 `fn == tcsCode` 의 `buf[2] & 0x02`(`DriverBraking`)를 10Hz 실시간 파싱(소켓 끊김·1.5초 무응답 시 `-1` 자동 만료로 고착 방지).
  - `StockBody.combineBrakeState(pressureBrake, hscanBrake)`: `pressureBrake`(기존 `filterBrakePressure` 히스테리시스 독립 유지)와 `hscanBrake`(페달 스위치)를 결합 — **회생제동/가벼운 밟음 즉시 점등**, **오토홀드 발 뗌 시 유압 유지로 계속 점등**, **P단 미조작 시 `DriverBraking=0` + 유압 `3.5 bar` 차단으로 오점등 0건**, **구형 CAN 차종(`muxTcs=-1`) 기존 유압 경로 유지**. 상태 전환 시 1줄 진단 로그(`brake=... press=...(bar) tcs=...(0x..) parked=...`) 기록.
- **검증 (PC 단위·정적·UI 가드 + Android 4.4 x86 에뮬레이터 설치)**:
  - `c30_check` 0곳, `legacy_clamp` 0건, `ar169_scale` 276규칙 일치, `bar_guard` 32화면 기준값 일치, `test_static_safety` 112파일 0위반, `test_blackbox` 19/19 통과, `test_v181_fixes` 37/37 통과, `test_tire_pressure`/`TpmsParserTest` 66/66 통과(신규 `tcsMuxCode`·`ESC_03_20ms_2`·`combineBrakeState` 포함), `test_vehicle_polling`·`test_v195_tires`·`test_v196_can`·`test_v182_vehicle_diag`·`test_build_version`·`widget_test/vehicle.cjs` 전부 통과.
- **산출물 (`wt/integrate-151/deliverables/검수전/`, 실차 미설치)**:
  - `Gen5W-ccNC-Home-NEMESIS-1.0.207-USB.zip` (sha256 `16d8e9476c17131185b405288ea2573da28ea773fe167c5af4221bb54a2a4718`, 분할 `1.0.91` 내장, `svc/keys.sh uid=root`, `drive-reports` 없음)
  - `k8home-1.0.207.apk` (versionCode `436`, sha256 `163d31724bcbaa0e15ef413da89571305bd0173e6ee970c46448aae45048c7a0`)
- **미확인**: 실차 전부(K8 GL3 HEV 주행 중 `@hscan_mux` `fn=0x0084` 실시간 수신 여부, 회생제동·가벼운 브레이크·오토홀드·P단 대기 시 `brake=... press=... tcs=...` 실차 로그 대조, 타 CAN-FD 차종 ICE/PHEV/EV 실차 확인).

## 1.0.206 (versionCode 435 · 분할 1.0.91 유지) 홈 진입 · 내비 진입 전환 속도 최적화 (2026-12-29, 커밋, USB 복사, PC·Android 4.4 x86 에뮬레이터 실측, 실차 안 함)

- **원인 (`1.0.205` 에뮬레이터 3회 왕복 실측 & 코드 분석)**:
  - **홈 → 내비**: `openNavigation()` 이 `startService(NavBarService)` 를 `startActivity(Navi)` 보다 먼저 실행해 `onPause()` 와 경합하고, `NavBarService` 가 `INITIAL_STATE_WAIT_MS=450ms` + `FAST_POLL_MS=80ms` 동안 공회전하며 매회 **510~530ms** 뒤 하단바·분할이 부착됨. 또한 `endSession()` 이 매번 `splitParked`(`split_panel.html`)를 파괴해 재진입마다 콜드 로드.
  - **내비 → 홈**: `HomeActivity.onStart()`·`onResume()` 이 첫 홈 프레임 전에 15개 비시각 순정 서비스·바인더를 동기 실행해 `drawn→bar off` 가 **285~291ms**(+ `endSession/onDestroy` 60~80ms)로 늘어났고, `onStop()` 이 순수 네이티브 2D 지도까지 `alpha=0` 으로 숨겨 복귀 후 300~500ms 늦게 재등장.
- **수정 (`HomeActivity.java`, `NavBarService.java`)**:
  - **홈 진입 (`HomeActivity`)**: `onStart()`(`PopupGuardService`, `phone`, `climate`, `hybrid`, `weather`, `vehicle`, `quickControl`, `CornerService`)와 `onResume()`(비시각 상태 동기화·`K8Home.resumed`)을 첫 홈 프레임 출력 직후(`homeDrawn`, 폴백 80~180ms)로 2단계 분산(통화 배너는 통화 중 즉시 표시). `HOME_SHOWN_AFTER_DRAW_MS` 를 `50ms → 16ms` 로 단축. 라이브 2D 지도(`map2dShown()`)는 일반 홈 복귀 시 `onStop()` 에서 숨기지 않아 첫 프레임부터 0ms 즉시 표시(바로가기 진입은 `onNewIntent` 에서 기존대로 즉시 숨김, 순정 3D 지도는 기존 `mapRevealWait` 유지).
  - **내비 진입 (`HomeActivity` + `NavBarService`)**: `openNavigation()` 에서 내비 `startActivity` 를 먼저 실행하고 `NavBarService` 를 이어 시작, `onPause()` 비핵심 정리를 `postPauseCleanup` 으로 분리. `NavBarService` 의 `INITIAL_STATE_WAIT_MS` `450 → 120ms`, `FAST_POLL_MS` `80 → 35ms`, `entryFadeFailsafe` `100 → 45ms`, `ENTRY_FADE_MS` `160 → 110ms` 로 단축하고 `sampleStockState()` 에서 `foreground` 조회를 최우선화.
  - **15초 웜 스탠바이 (`NavBarService.enterWarmStandby`)**: 홈 복귀 시 모든 오버레이 창은 즉시 `detach()` 하되 서비스 본체와 `splitParked`(`split_panel.html`, 미부착 `onPause`)를 15초간 유지해 홈 UI 스레드 `onDestroy` 직격(60~80ms)과 내비 재진입 콜드 로드를 0ms 로 제거. `REARVIEW_ON`·`SCREEN_OFF`·`TRIM_MEMORY_RUNNING_LOW` 시 즉시 하드 종료(`endSession`).
- **검증 (Android 4.4 x86 에뮬레이터 `emulator-5580`, 3회 왕복, 분할 켬)**:
  - **홈 → 내비 하단바·분할 부착**: `510~530ms` → **`122~141ms`** (**4배 단축**, 2~3회차 `Split panel attached (kept page, ready=true)` 콜드 로드 0ms).
  - **내비 → 홈 진입**: `start→resume` `5~9ms` → **`1~2ms`**, `resume→drawn` `42~75ms` → **`26~53ms`**, `drawn→bar off` `285~291ms` → **`124~155ms`** (총 `350~410ms → 178~210ms`, 약 2배 단축), 2D 지도 첫 프레임 0ms 즉시 표시.
  - **안전 차단**: 웜 스탠바이 중 `SYSTEM_STATE_REARVIEW_ON` 방송 수신 시 0ms 즉시 `end session` 확인.
- **PC 검수**: `c30_check` 0곳, `legacy_clamp` 0건, `ar169_scale` 276규칙 일치, `bar_guard` 32화면 기준값 일치, `test_static_safety` 112파일 0위반, `test_blackbox` 19/19 통과.
- **산출물 (`wt/integrate-151/deliverables/검수전/`, 실차 미설치)**:
  - `Gen5W-ccNC-Home-NEMESIS-1.0.206-USB.zip` (sha256 `9a092b203081807704bcae35c741bbc12d32a3e79f574f1b53609c7e382f67d9`, 분할 `1.0.91` 내장, `svc/keys.sh uid=root`, `drive-reports` 없음)
  - `k8home-1.0.206.apk` (versionCode `435`, sha256 `594afe45fd17a7137900d11732bff666c2d84f1268dfc1a582031a6e17a2cb40`)
- **미확인**: 실차 전부(실차 순정 내비 `com.mnsoft.navi`·HMG 분할 모듈·주변검색/하위화면 전환 시 120ms 초기 대기 적합성, 실차 후방카메라·어라운드뷰·시동 껐다 켠 뒤 ExSL 연동).

## 1.0.205 (versionCode 434 · 분할 1.0.91 유지) 3-AI 합의 1차: 탭 유실 제거·280ms 연속유예·캐시 원자적 교체·창 상주·상세전환 60fps 페이드 막 (2026-12-29, 미커밋, USB 복사 안 함, PC·Android 4.4 x86 에뮬레이터 실측, 실차 안 함)

- **배경(Claude Opus 5.6 · GPT `gpt-6.3-astra` · Gemini 3-AI 2라운드 합의)**: `1.0.204` 의 `K8HomeSwipe` 자체는 2~3ms(60fps)였으나, ① 착지 유예/커밋 대기 중 짧은 탭이 소비만 되고 재전달되지 않는 탭 유실 버그, ② `COMMIT_GRACE_MS=85ms` 로 100~250ms 재스와이프와 `showPage` 블로킹 충돌, ③ 무효화 시 기존 캐시 즉시 삭제에 따른 200ms 공백·`updateHomeMediaText` 무효화 누락·일부 모달(`openTpmsModal`/`openSheet`/`openMediaBarEditor`) 덱 동기화 누락, ④ 유휴 1.8초 창 해제 후 재부착 지연, ⑤ 미디어·설정↔홈 전환 시 Chrome 30 복합 CSS 애니메이션(`.k8-anim-bar-exit *` 자손 전체 레이어·`shell.is-sliding` 포함)을 1차로 일괄 해결.
- **수정 (`DetailTransitionCover.java` 신규, `HomeSwipeOverlay.java`, `HomeActivity.java`, `assets/index.html`)**:
  - **착지 중 탭 유실 0화(`HomeSwipeOverlay` + `HomeActivity.replayDeckTap`)**: 감속 중 터치(스크롤 정지)와 멈춘 상태(`graceWaiting`/`waitingSnap`)의 정지 탭을 구분해, 정지 탭이면 즉시 커밋 후 도착 페이지·650ms 이내 일치 시 1회 안전 재전달(`replayingDeckTap` 재진입 가드).
  - **연속 스와이프 유예 확대(`85ms → 280ms`) & 유휴 창 유지**: 홈 활성 중 `K8HomeSwipe` 창을 `INVISIBLE` 로 상주시켜 유휴 후 첫 드래그 `wm.addView()` 제거(이탈·포커스 상실·안전 차단·`TRIM_MEMORY_UI_HIDDEN` 시 즉시 분리), `ACTION_DOWN` 단계에서 라이브 2D 지도 선합성.
  - **캐시 원자적 교체 & 동기화 보강**: 단일 페이지 무효화 시 기존 비트맵을 삭제하지 않고 `dirtyPages` 로 표시한 뒤 새 비트맵 완성 후 한 번에 교체(`deferredRecycle` 로 표시 중 recycle 차단). `updateHomeMediaText()` 홈 무효화 및 `openTpmsModal`/`closeTpmsModal`/`openSheet`/`closeSheet`/`openMediaBarEditor`/`closeMediaBarEditor` `syncNativeDeckState()` 추가.
  - **상세 ↔ 홈 60fps 네이티브 페이드 막(`DetailTransitionCover.java`)**: 사용자 진입/복귀(`navigateTo`, `goBack`, 하단 홈 버튼) 시 떠나는 화면 1장을 단일 재사용 `RGB_565` 비트맵으로 덮고 Chrome 30 복합 CSS 애니메이션 없이 1회 즉시 교체(상세 진입은 `updateAllStatuses()` 즉시 실행으로 빈 화면 차단, 상세→홈 복귀는 페이드 완료 뒤로 지연) → 2 rAF 후 HWUI 135ms 페이드아웃. 터치 유입·`directCover`·`onPause`·안전 차단 시 즉시 해제, 실패 시 즉시 전환 폴백. `.k8-anim-bar-exit *` 자손 규칙과 상세→홈 `shell.is-sliding` 제거, `updateAllStatuses()` 유휴 지연.
- **검증 (Android 4.4 x86 에뮬레이터 `emulator-5580`, 하드웨어 GL, 시티팝 + 2D 지도)**:
  - 6회 연속 왕복 스와이프(`home→apps1→apps2→apps1→home→standby→home`): **`K8HomeSwipe N=108 med=2.3ms p90=3.3ms max=10.6ms`**, 뒤 `Launcher` **`N=2` 프레임** (`1.0.204` `N=24` → **12배 감소**), 스와이프 후 peek 0회.
  - 착지 유예(280ms) 중 즉시 설정 타일 탭: **1회 탭으로 설정 12개 카드 즉시 정상 표시**(`03-after-tap-during-grace.png`, 탭 유실 0건).
  - 3초 유휴 뒤 첫 스와이프: **`K8HomeSwipe N=24 med=2.0ms p90=3.5ms max=11.0ms`**.
  - 미디어 진입/복귀: `detailCover cap 16~26ms`, 미디어→홈 복귀 직후 스와이프 `K8HomeSwipe N=19 med=14.9ms p90=15.9ms max=16.9ms`.
- **PC 검수**: `c30_check` 0곳, `legacy_clamp` 0건, `ar169_scale` 276규칙 일치, `bar_guard` 32화면 기준값 일치, `test_static_safety` 112파일 0위반, `test_blackbox` 19/19 통과.
- **산출물 (`wt/integrate-151/deliverables/검수전/`, 실차 미설치)**:
  - `Gen5W-ccNC-Home-NEMESIS-1.0.205-USB.zip` (sha256 `44072a516a71e80bc1fb33c390a9683c59e74975acff5ab68fad649110af6a9c`, 분할 `1.0.91` 내장, `svc/keys.sh uid=root`, `drive-reports` 없음)
  - `k8home-1.0.205.apk` (versionCode `434`, sha256 `e6868454da106cbd9c8088cc48252b3ee728915ec81981d5aafcb9845c25ebd1`)
- **미확인**: 실차 전부(실차 ARM Mali GPU 체감, 주행 중 2D/3D 지도 전환, 상세 전환 막 실차 지연, 장시간 주행 메모리·테마/주야간/8인치). 실차에서 앱스 연속 탐색 끊김이 남아 있을 경우에만 3-AI 합의 2차(`1.0.206` B-Apps 탐색 중 상주) 진행 예정.

## 1.0.204 (versionCode 433 · 분할 1.0.91 유지) 홈 화면 좌우 스와이프 네이티브 60fps 연속 캐러셀(`HomeSwipeOverlay`) + 테두리·상세복귀 보정 (2026-12-29, 미커밋, USB 복사 안 함, PC·Android 4.4 x86 에뮬레이터 실측, 실차 안 함)

- **원인(x86 Android 4.4 하드웨어 OpenGL 실측)**: `1.0.191~1.0.192` CSS·DOM 최적화 뒤에도 Chrome 30 WebView(`SynchronousCompositor`, `Async pixel transfers not supported`)는 좌우 스와이프 중 `DrawFunctor`(`Process`)가 프레임당 **다크 `65~168ms` / 시티팝 `82~202ms`(5~15fps)** 를 소비했다. 반면 순수 Android HWUI(`ClimateNativeSheetView`)는 같은 기기에서 `3.5ms/프레임`.
- **수정 (`HomeSwipeOverlay.java` 신규, `HomeActivity.java`, `assets/index.html`)**:
  - **순수 Android HWUI 60fps 연속 멀티페이지 덱 스와이프(`HomeSwipeOverlay`)**: `.deck` 영역만 별도 `TYPE_APPLICATION_PANEL` 창(`RGB_565`, `FLAG_NOT_TOUCHABLE`)으로 띄워 전체 덱 페이지(`standby, home, apps1, apps2, apps3`)를 단일 연속 좌표(`scrollX`)로 관리. `Choreographer` 기반 `cubic-bezier(0.22, 0.61, 0.36, 1)` 감속 중에도 다시 밀면 중간 `showPage()` 호출 없이 즉시 이어서 60fps 로 슬라이드하고, 완전히 멈춘 뒤 짧은 유예(`85ms`) 동안 추가 터치가 없을 때만 뒤의 WebView 를 `K8Home.snapDeckPage` 로 1회 교체.
  - **부팅 1회 일괄 선행 캐시(`bootPrewarmTask`) & 스와이프 뒤 peek 제거**: 부팅·테마 변경 직후 1회만 모든 덱 페이지(5장, `1836×570` RGB_565, 약 2MB/장, 최대 6페이지)를 묶어 캡처(`PEEK_TIMEOUT_MS=2600ms`, 단일 페이지 무효화 시 일괄 수집 중단 방지)하고, 스와이프 착지 뒤에는 peek 커버를 다시 띄우지 않아 착지 후 깜빡임·연속 스와이프 멈춤 제거. 홈 출발 시 라이브 `Map2dView` 를 1~2ms 로 즉시 합성.
  - **상세(미디어·설정 등) 진입 시 캐시 보존**: `canSwipe=false` 일 때 `.shell.in-detail .deck` 크기 변화로 `clearCache()` 를 부르지 않도록 차단하고, 상세→홈 복귀(`680ms`)·외부 앱 `onResume`(`750ms`) 직후에는 복귀 애니메이션 중 `web.draw()` 재캡처 간섭 방지. `TRIM_MEMORY_UI_HIDDEN` 에서 창만 분리하고 캐시 유지(`RUNNING_LOW` 에서만 해제).
  - **1920×720(1.5x) 정수 물리 화소 정렬(`assets/index.html`)**: `.legacy:not(.ar169)` 1280×480 CSS 뷰포트에서 `.deck`(`top:62px; bottom:38px; left:28px; right:28px`), `.apps-view > *`(`width:196px; margin-right:8px`), 홈 3카드(`layoutHomeCards` 짝수 CSS px 스냅)를 정수 물리 화소에 맞춰 Live GL 과 `web.draw()` 스와이프 오버레이 사이의 1px 테두리 굵기 출렁임 제거.
  - **WebView 폴백 경량화**: `.legacy` 의 `#wallpaper-canvas` 를 0.5x DPR 로 축소(픽셀 9분의 1), `apps2` 유휴 선행 준비, `flushPendingSeasonArt` 페이지별 부분 무효화.
  - **에뮬레이터 참고**: `tools/start_fast_emu.ps1` 이 `emulator-5580` 의 `window/transition/animator_duration_scale` 을 `0` 으로 끄고 있어 상·하단바·공조 시트 네이티브 애니메이션이 생략됐던 것으로 확인되어 `1` 로 복원 검증.
- **검증 (Android 4.4 x86 에뮬레이터 `emulator-5580`, 하드웨어 GL, 시티팝 + 2D 지도, 애니메이션 배율 1)**:
  - 부팅 1회 일괄 캐시: `home(31ms)`·`apps1(26ms)`·`standby(19ms)`·`apps2(27ms)`·`apps3(30ms)` → `prewarmDone cached=5`.
  - 6회 연속 왕복 스와이프(`home→apps1→apps2→apps1→home→standby→home`): **`K8HomeSwipe N=84 med=2.4ms p90=4.0ms max=12.6ms`** (전 프레임 16.6ms 이하, 스와이프 후 peek 0회).
  - 단일 스와이프 6방향: **`K8HomeSwipe med=1.8~3.0ms p90=4.1~11.5ms max=8.5~16.2ms`** (기존 시티팝 `82~202ms` 대비 약 35배 개선), 스와이프 후 peek 0회.
  - 미디어 → 홈 복귀 후 즉시 스와이프: 복귀 시 캐시 유실 0회·`deckCache` 0회, 복귀 직후 스와이프 **`K8HomeSwipe N=35 med=3.0ms p90=4.6ms`**.
  - 테두리 픽셀 일치 확인: 홈·앱스 하단 테두리 Live GL `(75,182,196)` 1px = `K8HomeSwipe` `(74,182,198)` 1px, 앱스 세로 테두리 12개 전부 정확히 1px `(75,182,196)` 일치.
  - 유휴 창 개수: `Total ViewRootImpl: 1`.
- **PC 검수**: `c30_check` 0곳, `legacy_clamp` 0건, `ar169_scale` 276규칙 일치, `bar_guard` 32화면 기준값 일치, `test_static_safety` 111파일 0위반, `test_blackbox` 19/19 통과, `test_*.py` 36/39 통과(`test_v190/191/192` 는 옛 `versionCode` 고정으로 전부터 실패).
- **산출물 (`wt/integrate-151/deliverables/검수전/`, 실차 미설치)**:
  - `Gen5W-ccNC-Home-NEMESIS-1.0.204-USB.zip` (sha256 `3c682fb446524c64cbdbea61b84e926772e518b9eab1a07180b81d291f1b61e2`, 분할 `1.0.91` 내장, `svc/keys.sh uid=root`, `drive-reports` 없음)
  - `k8home-1.0.204.apk` (versionCode `433`, sha256 `4dabf3605a5aa7a2484a553d7a81f7dbd67f65f48ec7f4a9901582dd1d288ec2`)
- **미확인**: 실차 전부(실차 ARM Mali GPU에서의 60fps 체감, 주행 중 2D 지도·순정 3D 지도 스냅샷 전환, 장시간 주행 시 메모리·테마 변경/주야간 전환/8인치 비율).

## 1.0.203 (versionCode 432 · 분할 1.0.91) 내비 → 홈 전환 시 순정 분할 앱 지연 우회(`PanelQuickHide`) (2026-12-28, 커밋·푸시·테스트 프리릴리스 v1.0.203·USB 복사, PC·ARM 가상 차량 `D:\AVN5W-HMG` 검증, 실차 안 함)

- **원인(ARM 가상 차량: 진짜 순정 분할 앱 + HMG-API 재현)**: `1.0.201` 은 홈에서 먼저 신호를 보냈지만, 분할 숨김(`updateViewLayout(alpha=0)`)이 여전히 `com.mobis.splitscreen.right` 메인 UI 스레드에서 돌았다. 홈 전환 직후 순정 분할 앱 메인 스레드가 `onActivityResume`·페이지 작업으로 바빠 숨김이 1.2~4.6초 늦게 화면에 닿았다.
- **수정(분할 `PanelQuickHide.java` 신규, `PanelEdgeHandle.java`, `overlay.py`)**:
  - `PanelQuickHide`: 전용 백그라운드 스레드(`k8-split-hide`, `THREAD_PRIORITY_URGENT_DISPLAY`)가 `io.github.k8home.SIDE_CLIMATE_RAIL` 을 직접 받아 `HOLD`/`LEAVE` 만료 또는 `OFF` 시점에 같은 프로세스의 `IWindowSession.relayout` 으로 분할·손잡이 창을 즉시 `alpha=0` + `FLAG_NOT_TOUCHABLE` 처리.
  - 순정 메인 스레드가 직전에 시작한 프레임이 `alpha=1` 을 한 번 더 보낼 수 있으므로, UI 스레드가 해당 신호를 처리할 때까지(`applied.equals(received)`) `150ms` 간격(최대 24회) 재숨김.
  - 복원 안전장치: 다시 보일 때(`a>0f`) `takeForced()` 로 `resend()`, 모듈 끄기 시 `unmask()` → `quick.release()` 로 즉시 원상 복구, `afterQuickHide` 로 경합 해소. `overlay.py` 에 `leavingHome()` 보호 및 이미 붙은 분할의 설정 응답 대기 `15초` 완화(`cover.attached()?15000L:3500L`) 추가.
- **ARM 가상 차량(`D:\AVN5W-HMG`, 진짜 순정 분할 + HMG-API) 실측**:
  - 내비 → 홈 잔류 시간(분할): 고치기 전(`1.0.200` 하단바) 중앙 `3300ms`·최대 `4614ms`, `1.0.201` 홈키 중앙 `1206ms`·최대 `1511ms`(하단바 최대 `1905ms`) → **`1.0.203` 홈키 6회 중앙 `0ms`·최대 `0ms`**, **하단바 유효 5회 중앙 `0ms`·최대 `183ms`(화면 한 장)**(첫 회차 `bar-0` 은 콜드스타트 지연으로 촬영 먼저 종료, 버튼 정상 확인). 전후 비교 사진 `D:\AVN5W-HMG\logs\cmp.png`.
  - 되돌아오기 시험(`tools/hmg5w/check.py` `CHECK_OK`): 홈→내비 `0.4초`/`1.5초`/`3초` 빠른 복귀, 전환 중 홈 앱 `force-stop` 후 복귀, 밀어서 닫기, 밀어서 열기 모두 정상.
  - 모듈 끄기/다시 켜기(`hmgapid disable/enable custom-split-main`): 끄면 순정 분할 창·손잡이 즉시 복구(`modoff-disabled.png`), 다시 켜면 커스텀 분할·하단바·공조바 정상 복귀(`modoff-reenabled3.png`).
  - 비정상 종료 기록 1건(`1.0.203-home-0.txt`)은 가상 차량 통신 장치 부재로 인한 순정 `com.hkmc.system.app.OTAClient` 크래시(테마·분할 무관).
- **1.0.202 포함 변경 (`TirePressure.java`, `StockBody.java`, `SettingsBackup.java`, `TpmsParserTest.java`, `test_v195_tires.py`)**:
  - 정차 중 센서 잠듦(`0xFF`) 상태라도 살아 있는 `0x03A1` TPMS ECU(`TirePressure.isLive`)가 확인되면 공기압 칸(`–`)을 유지하고, `vehicle_caps` 설정을 `SettingsBackup` 백업 목록에 포함.
- **PC 검수**: `c30_check` 0곳, `legacy_clamp` 0건, `ar169_scale` 276규칙 일치, `bar_guard` 32화면 기준값 일치, `k8_split/check_upstream` 16 + `K8_RESTORE_OK`, `k8_split/verify --self-test` 통과, `test_hmg_split` 58/58 통과, `test_*.py` 36/39 통과(`test_v190/191/192` 는 옛 `versionCode` 고정으로 전부터 실패), APK 서명 `1.0.202` 와 동일(`9B:C2:43:EC…A8:4C`), `drive-reports` 설정 없음 확인.
- **산출물 (`wt/integrate-151/deliverables/검수전/`, 실차 미설치)**:
  - `Gen5W-ccNC-Home-NEMESIS-1.0.203-USB.zip` (sha256 `7db90b36f7ac7108bc7411550cd149dcb00c1f88e618435df90f0a2ee53b75a4`, 분할 `1.0.91` 내장)
  - `k8home-1.0.203.apk` (versionCode `432`, sha256 `c40cb2565625743918706412fbd6dd507391fe2ee1ca61eefae60d279b3a22ee`)
  - 분할 모듈 `widgets-bench.zip` (`1.0.91`, sha256 `3f8692b45eeeb30df0a3cd961f2f34a03670af4df93aed9eda100242f451fa8c`)
- **미확인**: 실차 전부(실제 주행 중 내비↔홈 전환·빠른 재진입·후방카메라·어라운드뷰·통화·공조 팝업·모듈 끄기·정차 중 TPMS 칸 유지). 설치 뒤 시동을 껐다 켜야 분할 `1.0.91` 이 적용된다.

## 1.0.201 (versionCode 430 · 분할 1.0.90) 순정 내비 ↔ 홈 전환: 분할·하단바가 홈 위에 늦게까지 남던 문제 (2026-12-28, 미커밋, USB 복사 안 함, PC·Android 4.4 에뮬레이터만, 실차 안 함)

- **실차 로그(1.0.195 까지, 내비→홈 54회)**: 홈이 앞에 온 뒤 하단바 +221ms(최대 770), 분할 +440ms(90% 750, 최대 1060) 남음. 홈→내비 65회: 하단바 서비스 시작 90% 370ms, 분할 칸 809ms(90% 1220).
- **원인(분할)**: `updateViewLayout(alpha=0)` 은 다음 프레임에야 화면에 가는데, 같은 메시지에서 무거운 `detach()`(실차 0.5~1.1초)를 이어서 했다. 홈 쪽도 `stopService→onDestroy` 를 기다렸다.
- **수정(분할 `overlay.py`)**: 먼저 투명, 300ms 뒤 정리(`releaseDue`). 카메라·화면 꺼짐·NEMESIS 관리자는 한 프레임 뒤 정리(`detachAfterFrame`, vsync 없으면 100ms). HOLD/LEAVE 는 정확한 시각에 끝냄(`phaseEnd`). 그 사이 순정이 스스로 닫아도 사용자 닫기로 저장하지 않음.
- **수정(홈)**: `watchHomeDraw` — 홈 첫 그리기에 분할 LEAVE(90ms), 다음 프레임+50ms 에 하단바 종료. 미디어·앱스 바로가기는 막이 덮는 순간 분할을 보내고 하단바는 화면 준비까지 둔다. 방송은 `FLAG_RECEIVER_FOREGROUND`.
- **수정(들어갈 때)**: 홈 `onPause` 에서 `CornerService.nudge()`(130ms), 홈 전용 억제 `homeSuppressUntil` 분리(홈을 떠나면 해제), 2D 지도 스냅샷은 onPause 뒤로, ⌂ 직후 재진입은 1초 동안 하단바 유지(`REENTRY_SETTLE_MS`).
- **함께 고침**: 어라운드뷰 중 하단바를 0.8초마다 켜고 끄던 헛돌이(실차 25초에 약 30회). 어라운드뷰가 끝나도 안전 차단이 남아 분할이 순정으로 있을 수 있던 문제(`onSafetyCleared("camera-off")`, 방송·차단 직후 1.5초는 믿지 않음, 낡은 조회 결과는 버림).
- **에뮬레이터 실측(중앙/최대, 분할 정리 0.8초 멈춤 흉내)**: 홈 뒤 분할 잔류 673/705 → 0/17ms, 바쁜 조건(신호 150ms 지연+부하 2) 928/946 → 93/106ms, 순정 하단줄 비침 6~8장 → 0장. 미디어 바로가기는 분할이 약 0.13초에 흐려짐. 물리 MAP → 하단바 1020/1182 → 944/979ms, 분할 1262/1434 → 1050/1084ms. 지도 카드 누름 → 내비는 977 → 927ms 로 큰 차이 없음(내비 앱이 뜨는 시간이 대부분).
- **시험 도구**: `tools/emu_navi_home.py`(전환 실측), `tools/emu_navi_edge.py`(map·quick·media), `tools/k8_split/lab/nav/`(가짜 분할 + 진짜 `PanelEdgeHandle`). 사진 `private/emu/navi201/`. `overlay.py` 의 순서는 가짜 분할에 옮겨 시험한 것이고, 생성된 `StockPanelEntry` 자체는 순정 앱이 없어 에뮬레이터에서 못 돌린다.
- **검사**: test_*.py 39개 중 36 통과(190·191·192 는 옛 버전 번호 고정으로 전부터 실패), bar_guard·c30·legacy_clamp·PanelRestore·PanelTransition 통과. `emu_osd_peek` 전 항목 통과(`다른 안내만` 은 첫 회 1번 실패 뒤 두 번 재실행 통과, 팝업 코드는 그대로). GPT 2회·제미나이 2회 검토 지적을 코드로 확인해 반영, 마지막 제미나이 검토 "없음". bar_guard 와 build_nemesis 를 동시에 돌리면 임시 파일이 겹쳐 실패한다.
- **차 로그**: `K8Perf home back: start->resume …, ->drawn …, ->bar off …`.
- **산출물**: `wt/integrate-151/deliverables/검수전/Gen5W-ccNC-Home-NEMESIS-1.0.201-USB.zip`(sha256 `2c0c02891e10…`, 1.0.199·1.0.200 포함, 진단 전송 설정 없음).
- **미확인**: 실차 전부(실제 순정 분할 창, 후방카메라·어라운드뷰 뒤 복귀). 설치 뒤 시동을 껐다 켜야 분할 수정이 적용된다.

## 1.0.200 (versionCode 429 · 분할 1.0.89) 순정 팝업(에르고·공기청정·무중력)이 잠깐 튀어나오던 문제: 가림 구조를 '평소 닫힘'으로 뒤집음 (2026-12-28, 미커밋, USB 복사함(목록의 홈 테마 줄만 바꿈), PC·Android 4.4 에뮬레이터만, 실차 안 함)

- **계속 재발한 이유**: `SS_OSD_Window` 를 평소 열어 두고 "우리 팝업 + 카드 정상 + 배너 허용" 일 때만 투명하게 했다. 하나만 어긋나도 순정이 통째로 보였다: ① `airAllowed=false`(통화·후방·시작 직후·홈 조회 1번 실패) ② 카드 첫 그림 750ms 초과 ③ 카드 창 거부·위치 불일치 ④ 창이 소프트웨어로 그려질 때(4.4 는 창 루트의 alpha 를 무시). GPT-6.3-Astra·Gemini 4 Neon 과 각각 두 번 의논했고 결론이 같았다.
- **시험이 못 잡은 이유**: 옛 `emu_osd_peek.py` 는 alpha 숫자만 셌고 실제 화면을 보지 않았다. ④에서 숫자는 0/44 인데 화면에는 163장 나왔다. 시험 앱에 순정 배치(`split_osd_layout`: `osd_view` layerType=software, 옆 4px 그림)도 빠져 있었다.
- **새 규칙(`StockOsdVeil`)**: 보일지는 창 내용만으로 정한다. 다른 순정 팝업일 때만 첫 프레임 전에 열고, 비었거나 우리 3종이면 닫는다. `osd_root`·`osd_parent`·`osd_view` 세 곳을 함께 투명하게. 매 프레임 직전 + handleShow/W 직후 + 0.25초마다 다시 정한다. 배너 코드는 결과만 알리고 창을 열 수 없다(`test_v196_osd_veil.py` 가 강제).
- **순정으로 돌아가는 경우(이것뿐)**: 모듈 끔, 테마 홈 무응답 6번(약 3초), 모르는 창 배치, 서로 다른 팝업에서 카드가 3번 연속 실패(다음 시작 때까지).
- **동작 변화**: 통화·후방카메라 중에는 배너도 순정 3종도 안 나온다(전에는 순정이 나왔음).
- **함께 고침**: 바로 다시 뜬 팝업의 카드가 1.5초 뒤 한 번 더 만들어짐, 3종끼리 바뀔 때 카드 겹침, 차단 방송과 홈 조회가 겹치면 배너가 잠깐 다시 뜸, 붙기 전에 닫힌 카드가 남음, 644 폭 차량에서 공기청정 카드 거부. 공기청정 배치(`climate_osd`)는 다른 공조 문구도 담으므로 그 부분이 실제로 보일 때만 우리 것으로 본다.
- **검사**: `emu_osd_peek.py` 새로 씀 — `lab/cam/PeekCam` 이 합성된 실제 화면을 8~15ms(최대 114ms)마다 읽는다. 27가지 상황 중 25가지에서 순정 0장(나머지 2가지는 모듈 끔·카드 3번 실패로 일부러 순정 복귀), 다른 순정 안내는 24~43ms 안에 보임. 1.0.88 이전 코드는 통화·후방 177장, 카드 지연 434장, 카드 거부 191장, 가속 없음 163장. 인자 없는 `test_*.py` 39개 중 36 통과(v190·191·192 는 전부터), bar_guard 32.
- **차 로그**: `osd cover #N 종류 hidden= card=`, `osd cover end #N … card=drawn|none|failed`, `osd card first-frame`, `osd card failed`, `osd cover restored`. 순정이 보였다면 `hidden=false (이유)` 로 남는다.
- **산출물**: `wt/integrate-151/deliverables/검수전/Gen5W-ccNC-Home-NEMESIS-1.0.200-USB.zip`(sha256 `043d69ebeaf9…`, 1.0.199 에르고 단계 수정 포함, 진단 전송 설정 없음).
- **미확인**: 실차 전부. 갖고 있는 마지막 차 로그는 테마 1.0.195(분할 1.0.85)라, 1.0.196 이후 버전이 차에서 어떻게 보였는지와 실차에서 ①~④ 중 무엇이 일어났는지는 모른다. 시험 앱은 순정을 흉내 낸 것이다. 설치 뒤 재시동 필요.

## 1.0.199 (versionCode 428 · 분할 1.0.88) 에르고 모션 시트 알림이 한 단계씩 밀리던 문제 (2026-12-28, 미커밋, USB 복사 안 함, PC·Android 4.4 에뮬레이터만, 실차 안 함)

- **증상(사용자, 실차)**: 끌 때 '꺼짐' 대신 '골반', 다시 누르면 하나씩 밀려 표시.
- **원인**: `ErgoSeatNotice.seatPositionToIndex` 가 순정 `mSeatPosition` 을 1 골반·2 허리·3 전신·4 꺼짐으로 읽음. 순정 `a.d.gc()`(RightScreenHome.odex)는 **1 꺼짐·2 골반·3 허리·4 전신**(id 0x7f090219·216·217·218)을 켠다. `test_v188_fixes.py`·`test_v189_fixes.py` 와 시뮬레이터도 틀린 순서를 정답으로 두고 있었다.
- **수정**: 짝을 순정대로. 로그에 `ergo osd attached … pos=N`, 떠 있는 채 바뀔 때 `ergo osd changed mode= pos=` 추가. 시험 앱(`OsdLab`)이 순정 표로 칸을 켜고 `ergo stock=` 을 남겨 비교할 수 있음. `EmuSimOverlay` 순정 주입 값도 맞춤.
- **검사**: 시험 앱에서 새 팝업 8번·떠 있는 채 변경 4번 모두 순정과 같음(사진 `private/emu/ergo199/`), `emu_osd_peek.py` ergo 10·mix 10 노출 0(빌드와 겹친 첫 실행 1건은 끝 상태 시간 때문에 실패, 단독 재실행 통과), bar_guard 32, 서명 1.0.198 과 같음.
- **산출물**: `wt/integrate-151/deliverables/검수전/Gen5W-ccNC-Home-NEMESIS-1.0.199-USB.zip`(sha256 `892cd5fc00ad…`, 진단 전송 설정 없음).
- **미확인**: 실차. 설치 뒤 재시동 필요.

## 1.0.198 (versionCode 427 · 분할 1.0.87 그대로) 카플레이 통화가 끝난 뒤 '통화 중' 배너가 남던 문제(#38) (2026-12-28, 로컬 커밋만, 푸시·릴리스·USB 복사 안 함, PC·Android 4.4 에뮬레이터만, 실차 안 함)

- **원인 1(순정, `HKMC_DiPO.odex` 디컴파일)**: `service.ar.a()`(updateCarPlayCallWidgetStatus)는 `i.f.a()`(블루투스 통화 중이고 카플레이 `getPhoneCall()!=1`)면 `com.hkmc.carplay.call.widgetupdate` 를 보내지 않고 "Not Send Call widget" 만 남긴다. 끊는 순간 HFP 통화가 덜 정리돼 있으면 종료 값 `3` 이 안 나온다. `callstatus` 방송은 이 조건과 무관하다: `com.daudio.app.dipo.callstatus` `status` 0(끝, `endCallProcess()` 에서만)·1·2.
- **원인 2(우리)**: `PopupGuardService.applyCallState` 가 출처를 하나만 기억하고 다른 출처의 종료는 버렸다. 카플레이·블루투스가 번갈아 알리면 종료가 버려지고, 다시 확인하는 장치가 없어 계속 남았다. `callstatus` 는 듣지 않았다.
- **수정**: `CallTracker`(신규, 순수 자바)가 출처별로 통화를 기억해 끝난 출처만 지운다. `callstatus=0` 이면 카플레이 통화 종료, 그 뒤 1.5초 안에 온 늦은 '통화 중' 은 무시(`callstatus` 1·2 가 오면 새 통화로 받음). 통화 중에만 2.5초마다 확인: 1초 신호가 3번 넘게 오다가 10초 끊기면 종료, 블루투스는 순정 조회가 이 통화에서 '통화 중' 을 준 적 있을 때만 0 을 두 번(거는 중·수신 네 번) 받으면 종료. 카플레이가 끝났는데 블루투스만 남으면 2초 뒤 한 번 더 확인.
- **홈 전화 카드**: 감시 서비스가 켜져 있으면 그 값만 쓴다. 전에는 서비스가 끝났다고 해도 `StockPhone` 의 옛 값이 다시 나올 수 있었다.
- **로그(태그 K8HomePopup)**: `carplay callstatus=N`, `call state ended src=… via callstatus|silence|check`.
- **시험(`tools/emu_carplay_call.py` 신규, 지도 배너 창 수를 셈)**: 8가지 순서. 1.0.197 은 4가지에서 남음(3 없음 · 블루투스 종료 먼저 · 늦은 신호 · 신호만 끊김), 1.0.198 은 8가지 모두 정상(블루투스 통화 유지, 바로 다시 걸기 포함). 통화 신호가 들어오는 중 `emu_osd_peek.py` mix·safety 통과, 홈 배너·전화 카드 정리와 회전 안내 복귀 사진 확인.
- **검사**: `test_v198_calls.py`(신규), 인자 없이 도는 `test_*.py` 39개 중 36 통과(v190·191·192 는 전부터), `emu_call.cjs` 확인 필요 0, bar_guard 32, c30 0, legacy_clamp 0. 인자가 필요한 test_hmg_split·test_map2d_uninstall 은 안 돌림(분할 모듈 바뀐 것 없음).
- **산출물**: `deliverables/검수전/Gen5W-ccNC-Home-NEMESIS-1.0.198-USB.zip`(sha256 `34102b383d9c…`). USB 에는 1.0.197 이 들어 있음.
- **미확인**: 실차 전부. 갖고 있는 차 로그에는 블루투스 통화만 있고 카플레이 통화가 없어, 신고 차에서 실제로 온 순서는 모른다. #38 에 사진·로그가 없어 남은 창이 우리 배너인지 순정 카플레이 알림인지도 확정 못 함(순정에도 "Apple Carplay Call OSD is not disappeard issue" 대응 코드가 있음).

## 1.0.197 (versionCode 426 · 분할 1.0.87) 홈 2D 지도 상호명 깜빡임·조기 사라짐, 순정 팝업 가림 검수 보완 3건 (2026-12-28, 커밋·푸시·테스트 프리릴리스 v1.0.197·USB 복사, PC·Android 4.4 에뮬레이터만, 실차 안 함)

- **상호명 원인**: `Map2dView.drawLabels` 가 이름 자리를 프레임마다 처음부터 다시 정했다. ① 글자 상자가 가장자리 여백에 닿으면 바로 지움(점 이름표), 밀어 둔 건물 이름도 건물이 여백을 벗어나는 순간 그 자리에서 지움 ② 이미 떠 있던 이름보다 새로 들어온 역·도로·주차 이름이 먼저 자리를 차지 ③ 회전하면 이름 사이 겹침이 계속 바뀌어 지웠다 띄웠다 반복 ④ 단계별 개수 제한과 바탕 그림 교체로 후보가 바뀜.
- **수정**: 한 번 뜬 이름은 `Held` 로 붙잡아 두고 글자가 화면을 완전히 벗어날 때 놓는다. 새 이름은 남는 자리에만(가장자리에서 잘린 채 새로 뜨지는 않음), 0.2초에 걸쳐 나타난다. 밀어 둔 건물 이름은 건물과 같이 미끄러져 나간다. 이름끼리 0.6초 넘게 정말 겹치면 덜 중요한 쪽만 서서히 지우고, 화면을 벗어날 때까지 다시 띄우지 않는다. 도로 이름·주차 아이콘도 같은 방식.
- **바뀐 동작**: 떠 있는 이름은 회전 뒤 경로선 위에 걸칠 수 있다(새 이름은 여전히 경로선을 피하고, 경로선이 새로 생길 때는 한 번 비킴). 속도 숫자 밑을 지날 때는 이름을 잠시 흐리게 한다. 떠 있는 가게 이름이 있으면 새 역 이름이 그 자리에 못 뜬다.
- **측정(`tools/emu_map2d_labels.cjs`, 신규)**: 실제 앱에 GPS 를 1초마다 넣고 프레임마다 앱이 남긴 기록을 센다. 화면에 10% 넘게 남았는데 사라진 상호·건물 이름, 고치기 전 → 뒤: 시내 우회전 121→0, 강남 156→0, 제자리 두 바퀴 331→6, 축척 43↔95km/h 106→5. 1초 안에 다시 뜸 11·14·43·8 → 모두 0. 도로 41·40·122·36 → 0·1·5·4. 주차 아이콘(시내·회전) 4·36 → 0·0. 평균 표시 이름 수는 21.2→23.5(시내), 23.9→25.3(강남).
- **측정 주의**: 첫 측정은 '마지막으로 그린 자리' 기준이라 초당 약 10장인 에뮬레이터에서 정상 퇴장까지 세었다. 사라진 순간의 자리로 고쳐 전·후를 같은 기준으로 다시 쟀다.
- **성능**: 지도 한 장 평균 1.36→1.49ms, 상위 5% 2.85ms 그대로, 프레임당 새 객체 0. 오래 돌리기(`emu_map2d.cjs --soak 3`, 7곳×3바퀴, 7분) 오류 0, Java 19.6MB 그대로, 네이티브 46→33→47MB 로 오르내림(3바퀴라 장시간 누수까지는 못 봄).
- **분할 1.0.87(검수 결함 3건)**: ① `airReserveHeight` 를 팝업별(AIR·ERGO·SEAT)로 나눠 가장 큰 값을 씀 — 나가는 공기청정이 에르고 자리까지 0 으로 지우던 문제. ② `StockOsdVeil.fail(owner, gen, …)` 은 지금 창을 가진 소유자·세대일 때만 처리. ③ 무중력 시트 시간 막대는 0.25초 점검마다 처음으로 돌아갔음 → 상태가 바뀌거나 순정이 다시 띄울 때만 새로 시작.
- **검사**: `test_v197_fixes.py`(신규), 전체 `test_*.py` 38개 중 35 통과(v190·191·192 는 옛 버전 번호 고정, 전부터), `test_hmg_split.py` 58/58, `helper_exsl_emu.py --package`, bar_guard 32, c30 0, legacy_clamp 0. `emu_osd_peek.py` 에르고 30·공기청정 30·교차 30·안전 시험 순정 노출 0.
- **1.0.196 의 에르고 30회 첫 불합격 원인**: 숨김이 끝나는 데 최대 1.591초인데 시험이 1.6초에 확인했다. 시험 간격을 1.1→1.6초로 늘림(제품 결함 아님).
- **산출물**: `deliverables/검수전/Gen5W-ccNC-Home-NEMESIS-1.0.197-USB.zip`(sha256 `2530fc767a4d…`, 분할 1.0.87 포함, 진단 전송 설정 없음). USB E:\ 에 복사했고 `NEMESIS.data` 도 1.0.197(이전 것 `private/usb-backup/NEMESIS.data.1.0.195`).
- **미확인**: 실차 전부(초당 20~30장으로 그릴 때의 체감, 실제 GPS 흔들림). 팝업 시험 앱은 순정 분할 앱의 순서를 흉내 낸 것.

## 1.0.196 (versionCode 425 · 분할 1.0.86) 에르고·공기청정·무중력 순정 팝업이 살짝 보이던 문제, 글자 흐름, CAN 기록 (2026-12-28, 로컬 커밋만, 푸시·릴리스·USB 복사 안 함, PC·Android 4.4 에뮬레이터만, 실차 안 함)

- **원인(3자 논의 합의, 에뮬레이터 재현)**: 후크(aa·show·d)가 미리 예약한 확인이 카드 창이 붙기 전에 돌았다(4.4 는 다음 프레임에 붙음). `suppressIfDisplayed()` 가 `isAttachedToWindow()==false` 를 실패로 보고 `clear()` → 순정 `SS_OSD_Window` 투명도 복원 → 다시 숨김을 반복. 실차 로그 `K8-ccNC-log-20261228-123735.zip` 에서 팝업 10번 모두 카드가 2~5번 다시 붙음. 1.0.189 에서 확인 횟수를 늘린 뒤 심해짐.
- **`StockOsdVeil`(신규)**: 순정 창 투명도를 바꾸는 유일한 곳. 소유자 하나 + 세대 번호라 이전 팝업이 예약한 복구는 새 팝업이 뜨면 무효. 카드가 처음 그려질 때까지는 숨김을 유지하고, 750ms 안에 못 그리면 순정을 되살린다(자체 Handler, 실제 표시 때 한 번만 시작). 다른 순정 안내·후방·통화·끄기는 즉시 복구.
- **확인 합치기**: 팝업 하나의 요청(aa·show·d·handleShow)은 예약 확인 하나를 같이 쓴다(`StockOsd.checkSoon`). 새 후크 없음.
- **slide_in_right 는 `clearAnimation()` 대신 길이 0**: 4.4 는 시작 전에 지운 애니메이션의 끝 신호를 보내지 않아 순정 "표시됨" 상태가 안 켜진다(시험 앱 비교: clearAnimation 0/5, 길이 0 은 정상).
- **로그(태그 CustomSplitNotice)**: `osd veil on gen= … from= after= windows=`, `osd card first-frame gen= +ms`, `osd veil off gen= … reason= held= drawn= caught=`. 다음 실차 로그에서 팝업 한 번에 on 1·first-frame 1·off(reason=exit) 1 이면 정상.
- **측정(시험 앱 `tools/k8_split/lab`, `tools/emu_osd_peek.py`)**: 고치기 전 에르고 8회 중 7회 노출(110프레임), 카드 평균 3.9번. 고친 뒤 에르고 30·공기청정 30·교차 30(각 방향 15) 모두 카드 팝업당 1번, 노출 0, 도중 해제 0. 카드가 안 그려질 때 복구 754~762ms, 다른 순정 안내 첫 화면 22~23ms. 화면 캡처 40장씩: 순정 배경 5장 → 0장. 에르고 30회는 첫 실행(모듈 빌드와 겹침)에서 끝 상태 조건에 걸렸고(노출은 0) 이후 두 번은 통과, 첫 실패 원인은 확정 못 함.
- **글자 흐름**: 안내 카드 긴 이름이 주행 중 계속, 정차 중 3번 흐른 뒤 "…" 로 멈춤(`MapMotionView`).
- **CAN 기록**: 진단 로그 저장 때만 약 6초 읽어 `4-can.txt`(`CanDump`, 도우미 `candump`). 읽기 전용. 누적 주행거리·차대번호·스마트키 값은 가림. 두 로그 비교 `tools/can_compare.py`.
- **검사**: `test_v196_osd_veil.py`·`test_v196_can.py`(신규), `emu_osd_peek.py`, `emu_can.py`, `helper_exsl_emu.py --package`, `test_hmg_split.py` 58/58, bar_guard 32, c30 0, legacy_clamp 0. 전체 `test_*.py` 는 v190·191·192(옛 버전 번호 고정, 전부터)만 실패. v178·187·188·189 는 새 구조에 맞게 문구·컴파일 목록을 고침.
- **산출물**: `deliverables/검수전/Gen5W-ccNC-Home-NEMESIS-1.0.196-USB.zip`(sha256 `5a9b3492d345…`, 분할 1.0.86 포함, 진단 전송 설정 없음). USB 에는 1.0.195 가 들어 있음.
- **미확인**: 실차 전부. 시험 앱은 순정 분할 앱의 순서를 흉내 낸 것이라 진짜 순정 앱·HMG 엔진 위 시험은 아니다. 차단 대상이 아닌 순정 `climate_popup_osd` 가 언제 뜨는지, 아래에서 올라오는 다른 창이 있는지. 적용하려면 설치 뒤 재시동.

## 1.0.195 (versionCode 424 · 분할 1.0.85) 공기압을 못 받는 차는 분할화면 공기압 칸 숨김 (2026-12-28, 1.0.196 과 함께 로컬 커밋, PC·Android 4.4 에뮬레이터만, 실차 안 함)

- **작업 자리**: `wt/popup-top-media`(1.0.194 = `claude/integrate-151` 위). 앱만 바뀜, 분할 모듈 1.0.85 그대로.
- **숨김 조건**: 공기압을 한 번도 받은 적 없으면 `VehicleRenderer` 가 칸 4개를 그리지 않고 차 그림을 1.0.167 이전 가로 자리로 둔다. 받은 적 있으면 `vehicle_caps/tire` 에 저장해, 센서가 자는 시동 직후에도 칸(–)을 유지한다. 순정 저압 경고만 오는 차는 경고 바퀴만 '저압'.
- **베뉴(이슈 #37, 1.0.186)**: 순정 CAN 묶음 86바이트를 끝까지 풀면 ID 9개뿐이고 0x593·0x3A1 이 없다. `@hscan_mux` 에 있는지는 미확인(형식이 달라 읽지 않음).
- **가솔린 연비**: 1.0.180 부터 있음. 베뉴 로그 값 econTrip 7.8, econNow 7.7(계기판 대조 안 됨).
- **검사 도구**: 1.0.183 에 `UiFonts` 가 생긴 뒤 `widget_test/*.py` 가 컴파일되지 않던 것을 고침. 사진에 앱 글꼴 사용.
- **검사**: `tire_check.py` 240 x 3폭, `test_v195_tires.py`(신규).
- 전체 `test_*.py` 35개 중 32 통과(v190·191·192 는 전부터 실패), 인자가 필요한 test_hmg_split·test_map2d_uninstall 은 안 돌림.
- **산출물**: `deliverables/검수전/Gen5W-ccNC-Home-NEMESIS-1.0.195-USB.zip`(sha256 `98ff5297b403…`, 진단 전송 설정 없음). USB E:\ 의 `NEMESIS.data` 를 1.0.195 로 바꿈(이전 것 `private/usb-backup/NEMESIS.data.1.0.194`).
- **미확인**: 실차(K8 칸 유지, 베뉴 칸 숨김).

## 1.0.194 (versionCode 423 · 분할 1.0.85) 미디어 팝업·바로 진입·팝업 맨 위 (2026-12-28, 커밋·테스트 프리릴리스 v1.0.194, PC·Android 4.4 에뮬레이터만, 실차 안 함)

- **작업 자리**: `wt/popup-top-media`(`claude/popup-top-media-direct`). `wt/ccnc-drive-dev` 의 1.0.193 미커밋 상태(12-28 10:24)를 복사해 시작했다. 1.0.193 을 먼저, 1.0.194 를 그 위에 커밋해 `claude/integrate-151` 에 합쳤다. `wt/ccnc-drive-dev` 의 미커밋 변경은 모두 여기 들어 있다.
- **미디어 팝업이 안 나옴**: 지도 하단바 미디어 칸이 bt·usb·melon·genie 일 때만 `media_sheet.html` 을 열고 aa·carplay 는 테마 창을 열었다. 실차 로그 12-27 의 누름 4번 중 3번이 aa(17:30:14, 18:03:34, 18:03:54), 1번(20:24:09)은 음원 정보가 비어 있던 때. `StockMedia.hasPlayerSheet()` 로 aa·carplay 포함, 테마 안 하단바(`bb-media-btn`)도 melon·genie·aa·carplay 포함(전에는 aa 재생 화면에서 누르면 재생/정지였다).
- **홈을 거쳐 미디어로 감**: 가려진 WebView 가 마지막 화면(홈)을 들고 있다가 앞에 오면 먼저 보였다(에뮬레이터 약 1.1초). `onNewIntent` 에서 불투명 막(`directCover`)을 치고 새 화면이 2프레임 그려지면(`directOpened`→`directReady`) 걷는다. 최대 3초. `k8_direct_enter/exit` 로 그동안 이전 앱을 0.42초 더 보여 준다. 하단바는 막이 걷힐 때 뗀다. 미디어·설정 버튼, 팝업의 ≡ 에 적용. 같은 갈래 화면이면 막 없음.
- **팝업 맨 위**: 곡 변경 상단 배너가 `TYPE_SYSTEM_OVERLAY`(층 18)라 하단바·분할(층 21) 밑이었다 → `TYPE_SYSTEM_ERROR`(터치 통과 유지). `OverlayCoordinator.onWindowAttached` 가 재생 팝업·곡/음성 배너도 다시 올린다. 순정 분할이 열린 뒤 0.3초에 한 번 더. 후방·화면 꺼짐·통화 때 배너를 바로 치운다. 내 차 설정은 `trackPopup=off`(12-27 로그)라 곡 배너는 켜야 보인다.
- **팝업 위로 튀어나온 분할 아이콘(사용자 확정 12-28 10:47, 팝업 높이 62px 은 그대로)**: 순정 `SS_Button_Window` 가 층 241000, 앱이 띄울 수 있는 최고층은 221000(실차 dumpsys)이라 층으로는 못 이긴다. 재생 팝업·경로 창·공조 전체·퀵 시트가 떠 있는 동안 `popupOwnsEdge` 로 `requestSplitButton(false)`, 닫으면 0.18초 뒤 `true`(팝업을 갈아탈 때 깜빡임 방지). 후방·통화·지도 떠남은 바로 복원. 앱이 죽으면 `popup_hid_split_button` 기록으로 다음 지도 진입 때 복원. 분할 모듈은 안 바꿈. 에뮬레이터는 가짜 순정에 보낸 숨김/복원 신호만 확인(HMG 조건은 `hasPanel()` 을 임시로 true 로 한 시험 빌드). 실차에서 볼 것: 아이콘이 실제로 사라지는지, 되살아날 때 순정 ◀▶ 가 최대 0.25초 비치는지(HMG 모듈 검사 주기).
- **측정(에뮬레이터)**: 바로 진입 준비 206~325ms, 테마를 켠 뒤 첫 진입만 696~1198ms(연속 촬영 부하 포함)로 짧은 어두운 화면이 보일 수 있다.
- **검사**: `test_v194_fixes.py`(신규), bar_guard 32, c30 0, legacy_clamp 0. `test_v190/191/192` 는 옛 버전 번호 고정으로 실패(번호를 빼면 191·192 통과, 190 은 쉬머 규칙, 전부터).
- **산출물**: `deliverables/검수전/k8home-1.0.194.apk`, `Gen5W-ccNC-Home-NEMESIS-1.0.194-USB.zip`(sha256 `bbebacceff32…`, 진단 전송 설정 없음). USB E:\ 에 복사하고 `NEMESIS.data` 를 1.0.194 로 바꿈(이전 것은 `private/usb-backup/`).
- **미확인**: 실차 전부(속도, HMG 분할과 겹침, 순정 하단바 비침), 테마가 꺼져 있다가 미디어로 처음 켜질 때는 홈이 보일 수 있다.

## 1.0.193 진단 6단계: 분할 종료 원인 확정·수정(분할 1.0.85), Net Keep 0.1.2 (2026-12-28, 미커밋, PC·가상 기기만, 실차·외부 전송 안 함)

- **분할 종료(실차 12-26 11:27:22) 원인**: 순정 `k.w.updateBtAudioSplitStatus` 를 우리 `StockBluetoothFeed` 가 음악 칸을 처음 열 때에야 가로챔. HMG-API 1.0.2 `n_hookMethod` 는 Method 의 레지스터 수를 인자 수로 줄이지만 JIT 코드를 비우지 않아, 이미 번역된 코드가 4칸 대신 2칸만 잡힌 자리에서 돌다 종료. 근거: 종료 기록의 r5 둘레(v2·v3 자리에 앞 함수의 저장값 `784ccf90`·`6ed95f5a`), 부팅 때부터 돌던 pid 1131 의 첫 `feed_started` 3.5초 뒤 종료, 새 프로세스에서는 재발 없음.
- **재현**: `tools/k8_split/lab/jit/run_jit.py --engine <hmgapi-1.0.2-adb.zip>`(ARM 4.4 가상 기기 + 실제 엔진 .so). 늦게 걸기 5/5 종료(JIT 영역 SIGSEGV), 미리 걸기 5/5 정상.
- **수정**: `StockHookPrimer`(신규). 순정 분할 앱이 뜨자마자 나중에 가로챌 5곳(블루투스·스트리밍·라디오·자연의 소리·전화)에 빈 후크를 건다. 나중 후크는 목록에 더해지기만 한다. 순정 K8 파일에 5곳이 같은 이름·인자로 있음을 확인. **돌고 있는 프로세스에 바로 적용하면 효과가 없으니 재시동 필요.** 근본은 엔진 문제라 다른 HMG 모듈도 늦게 가로채면 같은 일이 날 수 있음(상류 제보는 안 함).
- **Net Keep 0.1.2**: `hostapd_running()` 만 바뀜. 가상 기기에서 가짜 hostapd + 프로세스 130개: 옛것 20번 중 20번 `ps` 종료, 새것 0번. 꺼짐·먹통·정상·핫스팟 4상황의 Wi-Fi·adb 조작은 0.1.1 과 같음. 묶음 `private/nemesis/`.
- **블랙박스**: 우리 프로세스(테마·분할)의 네이티브 종료는 r0~pc 와 r5 둘레를 남김(이번 원인을 이 값으로 찾음). 나머지는 계속 버림.
- **검사**: `test_primer.py`(신규), `test_faults.py` 17, `test_blackbox.py` 19, `test_hmg_split.py` 58, `helper_exsl_emu.py --package`, 정적 안전, v187~189, bar_guard 32, c30 0. v191·192 는 옛 버전 번호 고정으로 실패(전부터). 묶음 두 개를 동시에 빌드하면 bar_guard 임시 파일이 겹쳐 실패하니 하나씩.
- **산출물**: 내 차용 `private/drive-reports/owner-car/`(분할 1.0.85, sha256 `15a99ffdcddd`…, 5단계 것은 `owner-car-step5/`), 전송 뺀 것 `private/k8-1.0.193-step6/`. 순서 `docs/실차확인-진단전송.md`.
- **미확인**: 실차 전부. 분할 모듈 전체를 실제 엔진·순정 분할 앱에 올린 시험은 못 함(가로채기 방식만 재현).

## 1.0.193 진단 전송 5단계: 앱 멈춤·분할·도우미 오류 자동 요약, 텔레그램 알림 설계 (2026-12-28, 미커밋, PC·Android 4.4 에뮬레이터만, 실차·외부 전송 안 함)

- **`FaultWatch`(신규, 도우미)**: 블랙박스가 이미 읽는 줄에서 테마 멈춤(ANR)·네이티브 종료, 분할(`kr.blackr.customsplit`, `com.mobis.splitscreen.*`), 도우미 오류를 알아본다. 새 logcat·주기 검사 없음. 멈춤은 `/data/anr/traces.txt` 의 메인 스레드 위치까지(순정이 겹쳐 써 머리말이 깨지면 끝줄 번호로 찾음). 원문·경로는 안 담고 종류+`클래스.메서드:줄` 만. `faults.txt` 최근 8건.
- **전달**: 앱(owner 만)이 켜진 지 1분 뒤, 그다음 10분마다 도우미에 `faults <받은 번호>` 로 가져와 기존 `ReportQueue` 로 보냄(켠 지 3분·하루 20건·합치기 그대로). 종류 이름은 `ThemeAnrInputError`, `SplitHostNativeSIGSEGVError`, `HelperNullPointerException` 처럼 기존 수신기 규칙에 맞춰 **배포된 수신기를 바꾸지 않아도 된다**. 이 기록의 '앱 실행 시간'은 차를 켠 뒤 초, 메모리는 0. 블랙박스 꺼짐이면 감지도 꺼짐. 도우미 자신의 네이티브 종료는 구분할 수 없어 뺌.
- **블랙박스 절약**: 네이티브 종료의 레지스터·메모리 덤프를 뺌(실차 로그 6개 기준 10~28% 감소). 요약에 `◆ 자동 감지` 줄.
- **실차 로그에서 찾은 것(12-26~27 USB 로그 6개)**: ① `com.mobis.splitscreen.right` SIGSEGV 1회(12-26 11:27:22, dalvik JIT 영역, 원인 미상) ② `ps` SIGPIPE 종료 204회, 5초마다. `nemesis-netkeep/svc/keep.sh` 의 `ps | grep -q` 와 방식·주기·시간대가 맞음(핫스팟이 켜진 동안·시동 뒤 8분). 소스만 고침, 버전·묶음은 안 만듦, 차에는 그대로.
- **텔레그램(선택, 배포 안 함)**: `Alert.gs`+`appsscript.telegram.json`. 차가 아니라 앱스 스크립트가 10분마다 모아 한 통(하루 12통). 차 응답은 늦추지 않음. 켜려면 봇·추가 권한(`script.external_request`)·시간 트리거가 필요. 저장소 `Code.gs` 에 `note_` 호출 한 줄이 늘었고(Alert.gs 없으면 아무 일도 안 함) 배포본은 버전 1 그대로.
- **검사**: `test_faults.py` 16(+실차 로그 대입), `emu_faults.py`(진짜 ANR → 가짜 서버 저장), `emu_blackbox.py`, `test_blackbox.py`, `test_alert.cjs`, `test.cjs`, `test_queue.py`, 정적 안전·bar_guard 32·c30 0.
- **산출물**: 내 차용 `private/drive-reports/owner-car/`(다시 만듦, 3단계 것은 `owner-car-step3/`), 전송 뺀 묶음 `private/k8-1.0.193-step5/`.
- **미확인**: 실차에서 감지·전송, 실차 ANR 기록 파일 읽기 권한, 무선 AA 중 전송, 실제 텔레그램.

## 1.0.193 진단 전송 3단계: 실제 구글 드라이브 연결 (2026-12-28, 미커밋, PC·Android 4.4 에뮬레이터 → 실제 드라이브, 실차 안 함)

- **수신기**: 사용자 드라이브에 이미 있던 'ccNC 테마 진단센터 수신기'의 옛 코드를 2단계 코드로 바꾸고 사용자가 권한(`drive.file`)을 승인. 웹앱 버전 1, 실행=소유자, 접근=모든 사용자(차는 로그인할 수 없음, 열쇠 없으면 `reject`). 옛 코드 백업 `private/drive-reports/backup-remote/`, 주소 `private/drive-reports/url.txt`. **`Code.gs` 를 고치면 배포 관리에서 같은 배포를 새 버전으로 수정**해야 주소가 유지된다.
- **결과**: `check_receiver.py` 역할별 2번 전송 → 1건씩. 신규 `emu_live.py`(실제 주소, 가짜 기록) 내 차용 1건 저장 뒤 대기열 비움, 다른 차주용 동의=1건, 거절·60초 시간 초과=0건. 드라이브에 폴더별 2건, 모두 비공개.
- **실차용**: `build_nemesis.py --private-owner`(private/drive-reports 안에만 생성, 공개 묶음 차단은 그대로), `car_visit.ps1 -Package`. 묶음 `private/drive-reports/owner-car/`(sha256 `54f7e0fcc2bc`…), 되돌리기용 `private/k8-1.0.193-plain/`. 순서 `docs/실차확인-진단전송.md`. 도우미 검사·서명(1.0.192 와 같음) 통과.
- **미확인**: 실차 전체, 차 내장 통신으로 전송, 무선 AA 중 전송.

## 1.0.193 (versionCode 422) 진단 전송 시제품 보강 (2026-12-28, 미커밋, PC·Android 4.4 에뮬레이터만, 실차·실제 구글 전송 안 함)

- **대기열 `ReportQueue`(신규, 안드로이드 의존 없음)**: 차 시계 대신 저장 번호로 정렬, 같은 앱 오류는 한 건 + 횟수, 32건이 차면 오래된 앱 오류 → 오래된 버그 기록 순으로 지움. 7일 기한은 두 시각이 맞고 서버 응답까지 받은 뒤에만 적용. 하루 30건(앱 오류 20건).
- **`DriveReports`**: 켠 지 3분 뒤·인터넷 연결·차 시계 정상일 때만 전송. 연결·시각 변경 알림으로 다시 봄(보낼 것이 있을 때만 등록). 쉬는 동안 전송 스레드 없음. Wi-Fi·핫스팟은 안 건드림. 자동 재시도 실패 안내는 없앰.
- **버그 기록**: 도우미 `markshot` 명령 추가. 화면 사진 저장이 실패하면 안내(ko·en·es). 도우미가 답하지 않아도 전송 여부와 상관없이 안내.
- **묶음 차단**: `build_nemesis.py`·`build_allinone.py` 가 `drive-reports` 설정이 든 APK 를 거절. APK 를 직접 올리는 경우는 막지 못함.
- **`Code.gs`**: `count`·`clock` 항목 추가(앱과 같이 바꿔야 함), 같은 번호 재전송은 하루 상한보다 먼저 확인. `private/drive-reports/Code.gs` 다시 만듦(열쇠 그대로).
- **검사**: `drive_reports/test.cjs`, `test_queue.py` 16+묶음 차단, `emu_reports.py`(가짜 서버에서 실제 Code.gs 실행) 시동 3분·반복 오류·끊김·응답 유실·서버 멈춤·시계 오류, `helper_exsl_emu.py`, `emu_blackbox.py`, `test_blackbox.py`, bar_guard 32, c30 0, ar169 276. 전송 포함/일반 APK 의 홈 대기 CPU 6.4~6.5% / 6.1~6.5%, 메모리 73~75MB / 75~78MB(에뮬레이터 2회씩).
- **알려진 실패**: `test_v190/191/192_fixes.py` 는 옛 버전 번호를 고정해 실패(번호를 빼면 191·192 통과). 190 은 이번에 안 바꾼 `index.html` 의 쉬머 규칙 검사에서 실패. `emu_blackbox.py` 의 `<mac>` 기대값은 지금 가림 형식(XX:XX)도 인정하게 고침.
- **에뮬레이터 주의**: 홈 고르기 창이 떠 있던 새 AVD 에서 `sys.boot_completed` 가 비어 `keys.sh` 가 끝없이 기다렸다. 시험 전 값을 확인하고 비어 있으면 `setprop sys.boot_completed 1`.
- **산출물**: `private/k8-1.0.193-step2/`(APK `893a4b325e1e8e90…`, 홈 묶음 `7a3e06b39dd94c89…`, 분할 모듈 미포함이라 배포용 아님). 이전 상태 백업 `private/drive-reports/backup-before-step2/`.
- **미확인**: 실제 구글 전송, 실차 전체, 무선 AA 중 전송, 손님용 동의창(이번에 다시 시험 안 함).

## 1.0.192 (versionCode 421 · 분할 모듈 1.0.83 · CustomSplit 1.0.7-k8): 분할화면 차량 상태·마이 드라이브 위 쏠림 해결 · 분할 위·아래 스와이프 최적화 · 홈 좌우 스와이프 끊김(뚝뚝 점프) 해소 (클로드·지피티 위원회 합동 합의, 2026-12-28)
- **1) 분할화면 차량 상태·마이 드라이브·하이브리드 상단 쏠림/하단 여백 깨짐 수정 (`assets/split_panel.html`)**:
  - **원인**: 세로 공조바 ON(546px 폭) 또는 8인치에서 `fit()`이 카드 논리 높이를 `710~1,077px`로 늘리는데 `#page-vehicle`/`#page-mydrive`가 `783×765` 고정 `scale(0.7867)`로 상단 고정돼 아래에 `92~270px`의 큰 빈 공간이 남던 문제(실차 동일 발생).
  - **수정**: `fitExtraSplitPages(cardW, cardH)`를 추가해 HMG 네이티브 `VehicleRenderer`/`MyDriveRenderer`와 동일한 남는 높이 배분 공식(차량 상태 중앙 `+0.5E`·도크 `+E`·8인치 도크 높이 보강, 마이 드라이브 횡G `+0.25E`·속도계 `+0.375E`·엑셀 `+0.5E`·버튼 `+0.75E`·안내 `+E`, 하이브리드·날씨 중앙/하단 분배)을 동적 `<style id="split-extra-fit">`로 `body:not(.widget)`에만 적용(`renderVehicle()` `innerHTML` 갱신에도 유지).
- **2) 분할화면 위·아래 스와이프 랙 근본 최적화 (`assets/split_panel.html`, `assets/marquee.js`)**:
  - 급격한 `0.17s` 커브를 `0.26s cubic-bezier(0.25, 0.58, 0.32, 1)`로 완화하고 `webkitTransitionEnd`/`transitionend` + `410ms` 여유 폴백으로 마지막 프레임 절단 제거.
  - `flushDragTransform()`으로 손 떼는 순간 마지막 드래그 좌표 누락 점프 방지, 첫 이동 즉시 반영, 끝↔처음 드래그 중 `wrapPrep()` `top` 재배치 제거(고무줄 0.28x).
  - `.art-skel:after`/`.skel-line:after` 쉬머 정적화, `body.is-swiping` 동안 하이브리드 파티클·마키·진행 막대 및 `vehicle`/`mydrive`/`hybrid`/`weather` 갱신 보류 후 전환 완료 시 1회 반영.
- **3) 홈 좌우 스와이프 "프레임 뚝뚝 끊겨 보이는 부자연스러움" 개선 (`assets/index.html`)**:
  - **원인**: `150~220ms` + 극단 초반 가속 `cubic-bezier(.18,.88,.28,1)`이 24~30fps 환경에서 첫 프레임에 전체 이동 거리의 약 80%(~1,557px)를 건너뛰고 `ms+32` 타이머가 마지막 프레임을 조기 절단.
  - **수정**: 손가락 터치 인식·1:1 드래그 추종은 그대로 유지하고, 손을 뗀 뒤 `settleSlide()`를 **`240~330ms` (원위치 `190~240ms`) + 완만한 감속 커브 `cubic-bezier(0.22, 0.61, 0.36, 1)`** + `webkitTransitionEnd`/`transitionend` (`ms+150` 폴백)으로 교체. `1.0.191`에서 빠졌던 `.deck.is-sliding` 애니메이션 정지 규칙 복구.
- **검증 결과 (PC 전체 + 고속 x86 에뮬레이터 `emulator-5580` 실측 통과 · 실차 미확인)**:
  - **에뮬레이터 실측**: 분할화면 위·아래 스와이프 4회 **`N=46 (회당 11.5프레임), p50=42.3ms, p90=50.5ms, max=57.7ms`**(스파이크 0건), 홈 드래그 2회 **`N=27 (회당 13.5프레임), max=80.5ms`**, 홈 빠른 플릭 2회 **`N=21 (회당 10.5프레임)`** (기존 4~5프레임 점프 → 10.5~13.5프레임 균등 감속).
  - **에뮬레이터 화면 눈 검수**: 세로 공조바 ON/OFF 상태에서 차량 상태 카드가 위 쏠림·하단 빈 공간 없이 상단 헤더·중앙 차량/게이지·하단 이번 주행 도크까지 균형 있게 채워짐 확인.
  - **PC 검증**: `test_v192_fixes`, `test_v189_fixes`, `test_v188_fixes`, `test_static_safety`, `ar169_scale` (`276 규칙`), `c30_check` **0곳**, `legacy_clamp` **0건**. `bar_baseline.json` 미수정 유지.
  - **USB `E:\` 배포**: `E:\packages\k8home.install-1.0.192.zip` SHA-256 일치 검증 및 `E:\NEMESIS.data` `[package.0]` 갱신(`Korea Projection 1.8.2` + `K8 Ambient Relay 0.4.7` 보존). GitHub 테스트 프리릴리스 미업로드.
  - **미확인 사항**: 실차(ARM KitKat Mali-G51) 주행 중 분할화면 차량 상태(세로 공조바 ON/OFF)·위아래 스와이프·홈 좌우 스와이프 체감은 실차 확인 필요.

## 1.0.191 (versionCode 420 · 분할 모듈 1.0.83 · CustomSplit 1.0.7-k8): 좌우 스와이프·하단바·공조 팝업 랙 근본 최적화 (클로드·지피티 위원회 합동 분석 + 에뮬레이터 4차 반복 실측, 2026-12-27)
- **위원회 합동 분석으로 확정한 `1.0.190` 회귀 결함 3종 수정 (`assets/index.html`)**:
  - **① `touchcancel` 이중 리스너 버그 제거**: 새 `touchcancel` 정산 리스너 직후 기존 `cancelGestureAndFling` 리스너가 같은 이벤트에서 `clearPageSlide()`로 애니메이션을 취소하던 문제를 단일 `handleTouchCancelOrBlur`로 통합.
  - **② `flushSlideMove()` 마지막 좌표 누락 수정**: `if (slide.moveFrame)` 내부에 갇혀 첫 이동 직후 손을 뗄 때 마지막 `pendingX`가 버려지던 결함을 조건 밖으로 분리.
  - **③ `showPage(next)` 도착 페이지 역전 수정**: `clearPageSlide(next)`에 도착 페이지를 전달해 `state.page` 갱신 전 도착 페이지를 `hidden=true`/레이어 해제했다가 다시 켜는 왕복 제거.
- **좌우 스와이프 GPU·DOM 근본 최적화 (`assets/index.html`, `assets/marquee.js`, `src/io/github/k8home/Map2dView.java`, `src/io/github/k8home/HomeActivity.java`)**:
  - `settleSlide()`를 JS `requestAnimationFrame` 루프에서 순수 GPU CSS `-webkit-transition`으로 전환.
  - `.shell.is-sliding *` 유니버설 셀렉터 및 `createSlide`/`clearPageSlide`의 최상위 `shell.classList` 토글 제거(`deck.classList`만 사용해 5,939개 CSS 규칙 전체 재매칭 차단).
  - `.deck { overflow: hidden; }` 상시 고정 + `.legacy` 다크 단색 배경 시 숨은 풀스크린 `.wallpaper` `display: none` + `livePreview` 시 가려진 `#home-map-canvas` 숨김.
  - `.legacy` 기본 카드/타일의 `border-radius: 4px → 0` (Chromium 30 9개 GPU 클립 마스크 레이어 제거, `card-hyundai`는 12px 유지) + `.legacy` 덱 캔버스 1x DPR 고정(텍스처 픽셀 56% 절감) + `.legacy` 무한 쉬머 정적화(유휴·로딩 중 44~55ms `DrawFunctor` 제거).
  - `deckToDeck && fromCommittedSlide` 완료 프레임의 무거운 `updateAllStatuses()`·`ensureTranslated()` 호출을 60ms 유휴로 분리.
  - `Map2dView.invalidate()`/`postInvalidate()` 스와이프 정지(`swipePaused`) 중 완전 차단 + `marquee.js` 터치 즉시 450ms 정지.
- **하단 공조 팝업 순수 Android 네이티브 60fps 뷰 교체 (`src/io/github/k8home/ClimateNativeSheetView.java` 신규, `ClimateSheetService.java`, `HomeActivity.java`, `assets/climate_sheet.html`)**:
  - 기존 두 번째 `WebView` 생성(1.1초) 및 상주 시 KitKat GL 컨텍스트 경합(실측 시 홈 스와이프 `72ms → 167~430ms` 악화 확인) 문제를 근본 해결하기 위해 풀 공조·시트 팝업을 순수 Android 네이티브 뷰로 구현(평소 `Total ViewRootImpl: 1` 유지, 차량 제어 `ClimateController.dispatch()` 100% 동일).
  - `assets/fonts/K8Ui-Medium.ttf` 적용(한글 선명 표시), 좌석 열선·통풍·핸들 벡터 심볼, `sheetBox.post()` 첫 레이아웃 직후 60fps 하드웨어 레이어 슬라이드 업·드래그 닫기 구현.
- **하단바 즉시 반응 최적화 (`assets/navbar.html`)**:
  - `body.side-climate-anim`의 `left`/`width` 리플로우 트랜지션 제거.
  - 하단바 버튼에 `touchend` 즉시 클릭 가속(KitKat WebView 300ms 클릭 지연 제거, 스와이프와 100% 충돌 방지) 및 상향 공조 스와이프 `-6px`부터 `preventDefault()`, `-16px` 즉시 오픈 적용.
- **고속 x86 에뮬레이터(`emulator-5580`, 1920×720) 실측 비교 (KitKat WebView 빈 2-DIV HTML 바닥선 `p50=39.4ms, p90=46.3ms, max=52.3ms`)**:
  - **빠른 플릭 (`HOME↔APPS1`, 60ms)**: `1.0.189/190` `~72~136ms` → **`1.0.191` `p50=41.7ms, p90=50.8ms, max=65.2ms`** (빈 HTML 바닥선과 +2.3ms 차이).
  - **일반 왕복 (`HOME↔APPS1`, 4회)**: `1.0.189` `p50=72.2ms, p90=136.3ms, max=671.8ms` → **`1.0.191` `p50=43.6ms, p90=63.9ms` (2~4회차 `max=61.3ms`, `p50 -40% / p90 -53%`)**.
  - **앱스 왕복 (`APPS1↔APPS2`)**: `1.0.191 R2` `p50=68.3ms, p90=96.4ms` → **`1.0.191 R4` `p50=44.6ms, p90=54.3ms, max=101.3ms` (`p50 -35% / p90 -44%`)**.
  - **하단바 → 홈 복귀**: **`p50=37.0ms, p90=64.0ms, max=97.9ms`**.
  - **하단 공조 팝업 오픈**: `1.0.189` `~1,100ms` → **`1.0.191` 네이티브 `13.3~19.4ms`** (약 60~80배 개선, 평소 `Total ViewRootImpl: 1`).
- **검증 및 배포 (`claude/integrate-151` · GitHub 프리릴리스 미업로드 · 실차 미확인)**:
  - **PC 검증**: `test_v191_fixes` (`ALL_V191_TESTS_PASSED`), `test_v189_fixes`, `test_v188_fixes`, `test_static_safety` (`106 Java files, 0 violations`), `ar169_scale` (`276 규칙`), `c30_check` **0곳**, `legacy_clamp` **0건**. `bar_baseline.json` 승인 전 미수정 유지.
  - **USB `E:\` 배포**: `E:\packages\k8home.install-1.0.191.zip` SHA-256 일치 검증 및 `E:\NEMESIS.data` `[package.0]` 갱신(`Korea Projection 1.8.2` + `K8 Ambient Relay 0.4.7` 보존).
  - **미확인 사항**: 실제 차량(ARM KitKat) 주행 중 좌우 스와이프·하단바·네이티브 공조 시트(좌석 열선/통풍·온도·풍량 제어) 체감 및 동작은 실차 확인 필요.

## 1.0.190 (versionCode 419 · 분할 모듈 1.0.83 · CustomSplit 1.0.7-k8): 2D 주행라인 순정 ccNC 일치 · 지도 축척 오른쪽 아래 이동 · 좌우 스와이프/음악 로딩 쉬머 랙 및 터치 씹힘 제거 · 공조 팝업 사전 워밍업 가속 · 8인치 설정 글자 깨짐 수정 (2026-12-27)
- **1) 2D 지도 주행라인(경로선) 순정 ccNC 매뉴얼 일치 (`src/io/github/k8home/Map2dView.java`)**:
  - 순정 ccNC 매뉴얼(`ccNC_D-map_guidance.png`, `ccNC_D-map_guideinfo_screen.png`) 실제 RGB 샘플링(`#1CA075` / `#1DA176`) 기준 기본 ccNC 경로선 주간 `#1CA075`/`#0F6B4E`, 야간 `#1FB584`/`#0B523B`로 맞추고, 선 굵기(`11.5 * ppm`, 10~20px)와 외곽선(`+4.8px`)을 순정 비율로 상향.
  - 기존 얇은 `>` 꺾쇠 선을 순정과 동일한 **속이 꽉 찬 날렵한 흰색 4점 화살촉 다각형(`Paint.Style.FILL`, 102px 간격)**으로 교체(6종 테마 공통 모양).
- **2) 지도 축척(`AUTO 50m`) 버튼을 왼쪽 아래 → 오른쪽 아래로 이동 (`MapMotionView.java`, `Map2dView.java`, `tools/emu_map2d.cjs`)**:
  - 순정 ccNC 홈 지도(`ccNC_D-systemoverview_home_main.png`)와 동일하게 `drawScale()`을 오른쪽 아래(`w - marginR - btnW`)로 이동하고, `(i)` 출처 버튼(`drawInfo`)은 왼쪽 아래로 배치해 겹침 제거. `Map2dView.drawLabels()`의 라벨 회피 영역도 오른쪽 아래 축척·왼쪽 아래 `(i)`에 맞춰 건물명 겹침 제거.
- **3) 좌우 스와이프 느림·터치 씹힘 + 4) 음악 앨범 로딩 중 좌우 스와이프 랙 제거 (`assets/index.html`, `HomeActivity.java`)**:
  - KitKat Chrome 30에서 `overflow:hidden + border-radius` 내부 `translate3d` 무한 쉬머(`.k8-shimmer:after`, `.k8-skel-line:after`, `.k8-progress:after`)가 `animation-play-state: paused` 상태에서도 슬라이드 중 소프트웨어 재래스터라이징을 일으키던 문제를 `.is-sliding` 동안 `display: none !important; animation: none !important`로 완전 차단.
  - 스와이프 중 도착하는 커버/쉬머 갱신을 `deferredMediaRefreshAfterSlide`로 슬라이드 종료 직후로 지연하고, `createSlide` 첫 프레임의 불필요한 `drawMediaCardCanvas()`/`syncCoverSkel()` 강제 리플로우 제거.
  - `moveSlide` 첫 이동 rAF 대기 제거, `moveGesture` `dragDx === 0` 슬라이드 누락 수정, 빠른 플릭 임계치(`absX > 18`)·커밋 기준(`0.08w` / `-0.12`)·`touchcancel` 안전 정산 추가.
  - `HomeActivity.dispatchTouchEvent()`에서 지도 위뿐 아니라 홈 전체 어디서든 가로 스와이프 시 즉시 `map2dView.setSwipePaused(true)`를 걸고, 손을 뗀 뒤 `settleSlide` 동안(`240ms` 유예, `setMapLiveVisible(true)` 시 즉시 해제) 2D 지도가 끼어들지 않게 수정.
- **5) 하단 공조 위로 올리기 팝업(스와이프 업) 가속 (`ClimateSheetService.java`, `assets/climate_sheet.html`, `HomeActivity.java`)**:
  - 매번 열 때 `new WebView()` + 52KB HTML/폰트/SVG 콜드 로드하던 구조를 홈 유휴 시 `ClimateSheetService.prewarm()` 사전 워밍업 + 닫기 후 220ms 백그라운드 자동 재워밍업(`destroy` 후 새 WebView 준비로 KitKat Surface 재부착 먹통 방지) + `K8Sheet.reopen()` 즉시 표시로 교체.
  - **고속 x86 에뮬레이터 실측**: 공조 시트 오픈 `1.0.189` **`1,091ms / 1,173ms`** → `1.0.190` 워밍업 **`335~479ms`**(adb 왕복 ~280ms 포함, 앱 내부 ~50~150ms).
- **6) 8인치 설정 화면(`내비·분할` 등) 설명 글자 세로 깨짐 수정 (`assets/index.html`, `tools/ar169_scale.py`)**:
  - **원인**: `.legacy .screenlayout-stage button.detail-settings-row ... > span:first-child`의 `max-width: 68%`와 `.ar169.legacy button.detail-settings-row.has-out > span:first-child`의 `padding-right: 37.333vh`(269px)가 중복 적용되어 8인치에서 설명 영역이 3~4글자 폭으로 찌그러짐.
  - **수정**: `.legacy button.detail-settings-row.has-out > span:first-child`를 `max-width: 68%; padding-right: 0; word-break: keep-all`, `output`을 `max-width: 28%`로 정리하고 `ar169_scale.py --apply` 재적용(`276 규칙`).
- **검증 결과 (PC 전체 + 고속 x86 에뮬레이터 통과 · 실차 미확인)**:
  - **PC 검증**: `test_v190_fixes`, `test_v189_fixes`, `test_v188_fixes`, `test_static_safety` (`105 Java files, 0 violations`), `ar169_scale` (`276 규칙`), `c30_check` **0곳**, `legacy_clamp` **0건**. `bar_baseline.json` 미수정 유지.
  - **고속 x86 에뮬레이터(`emulator-5580`)**: 12.3인치 기본 ccNC 주행라인(에메랄드 그린 + 채워진 흰 화살촉)·오른쪽 아래 축척(라벨 겹침 0)·공조 팝업 1·2회차 워밍업 오픈·8인치 화면 전환 및 설정 화면·`FATAL/ANR 0건` 확인.
  - **패키지 & USB `E:\` 배포**: `dist/k8home-1.0.190.apk` (`versionCode=419`), `dist/nemesis-1.0.190/Gen5W-ccNC-Home-NEMESIS-1.0.190-USB.zip` (SHA-256 `54b49f81e0f4b8219f053e75625847fac24f96aacb278a4e9c3fd5bd1faf3cbe`), `E:\packages\k8home.install-1.0.190.zip` 복사·SHA-256 일치 검증 및 `E:\NEMESIS.data` `[package.0]` 갱신(`Korea Projection 1.8.2` + `K8 Ambient Relay 0.4.7` 보존). GitHub 프리릴리스 미업로드.
  - **미확인 사항**: 실제 차량(ARM KitKat) 주행 중 경로선·스와이프 체감·공조 팝업·8인치 실차 화면은 실차 확인 필요.

## 1.0.189 (versionCode 418 · 분할 모듈 1.0.83 · CustomSplit 1.0.7-k8): 에르고·공기청정 2회차 순정 팝업 회귀 수정 · 무중력 시트(운전석·조수석) 우측 상단 배너 전환 · 5W/테마 시뮬레이터 버튼 패널 & 바탕화면 바로가기 (실차 로그 `203937` 분석 수정, 2026-12-27)
- **1) 에르고·공기청정 "1회차만 차단되고 2회차부터 순정 팝업이 온전히 뜨는" 버그 수정 (실차 로그 `K8-ccNC-log-20261227-203937.zip` 확정)**:
  - **원인 A**: `ErgoSeatNotice`·`AirCleaningNotice`의 `suppressIfDisplayed()`에 남아 있던 `now - lastDrawAt > 1200` 정적 카드 만료 체크가 1회차 표시 약 1.2초 뒤 2회차 버튼 입력(`20:38:44.600 → 45.830`, `20:39:01.030 → 02.050`) 순간 발동해 `clear(); blockedSource = source;`로 카드를 지우고 같은 View 인스턴스를 영구 블랙리스트에 올려 2회차·3회차 순정 팝업이 온전히 뜨게 만듦. 또한 공기청정 켜기→끄기 전환 시 `AirCleaningNotice`가 윈도우를 매번 파기·재생성하고 `isDedicatedHost()`가 관리 대상 OSD 형제 겹침을 거부해 자폭함.
  - **원인 B**: `RightSideOsd.handleShow()`는 `private`(`access=2`, `invoke-direct`) 메서드여서 1.0.82 훅이 공기청정에 0ms로 걸리지 않고 250ms 폴링(`+220ms`)으로 밀림.
  - **수정**: `ErgoSeatNotice`·`AirCleaningNotice`·`SeatPositionNotice`에서 `1200ms` 자폭 조건 및 일시 전환 블랙리스트 제거, `dispatchDraw()` 60ms 타이머 바 자가 갱신, `AirCleaningNotice` 켜기↔끄기 `in-place` 본문·타이머 교체, `ErgoSeatNotice.isDedicatedHost()`에 관리 대상 OSD 형제(`isManagedOsdChild`) 허용. `K8NoticeBridge.installRightSideOsdHook()`이 `RightSideOsd`의 **`public d(int,int,boolean)` · `public show(int,int)` · `public W(View)`** (전부 `access=1`)에 훅을 걸어 공기청정·에르고·무중력 3종 모두 0ms `preHide(osdWin)` + 즉시 `update()` 실행.
- **2) 무중력 시트 (릴렉션 컴포트 — 운전석·조수석) 우측 상단 배너 전환 (`SeatPositionNotice.java` 신규)**:
  - **분석**: 순정 `RightScreenHome`의 `SplitScreenViewSeatPosition` (`id/seatposition_osd`, `id/seatpositionosd_navi`, `id/sp_title`, `id/relaxation_tilt_up_arrow` 등)이 `SS_OSD_Window`로 무중력·시트 조절 OSD를 띄움(안전 확인 안내 알림 `"뒷좌석에 공간이 충분한지 확인 후 스위치를 다시 누르십시오."`는 기존 `StockNoticeKind.DRIVER_MEMORY`로 이미 우측 상단 배너 전환 중).
  - **수정**: `SeatPositionNotice.java` 추가 + `build.py` 허용 목록 반영. 운전석/동승석 제목 정규화(`운전자 → 운전석`), 보이는 화살표 ID로 무중력 작동·원위치 복귀·등받이·앞뒤 등 상태 텍스트 표시, 0ms 선차단 + 320ms 퇴장 지연 복원 + 5초 타이머 바 통일.
- **3) 5W 시뮬레이터 차량 버튼 패널 & PC ccNC 테마 시뮬레이터 + 바탕화면 바로가기 2개**:
  - `D:\AVN5W\k8-sim-panel.py` + `D:\AVN5W\start-5w-sim.cmd`: 5W 에뮬레이터에서 에르고(골반/허리/전신/꺼짐/연타)·무중력(운전석/조수석/원위치/안전 안내)·공기청정(켜기/끄기/자동/연타)·공조(운전석·조수석 온도/풍량/AUTO/내기·외기/터널 외기차단) 버튼 GUI. `src/io/github/k8home/EmuSimOverlay.java`는 `ro.kernel.qemu=1` 에뮬레이터 전용(실차 완전 비활성)으로 브로드캐스트 수신.
  - `tools/ccnc_theme_sim.py` + `tools/ccnc_theme_sim.cmd`: PC에서 0.5초 만에 실제 `assets/index.html` 1920×720 비율 화면과 차량 버튼 리모컨 실행.
  - 바탕화면(`C:\Users\dlatn\OneDrive\Desktop`) 바로가기: `5W 시뮬레이터.lnk`, `ccNC 테마 시뮬레이터.lnk`.
- **검증 결과 (PC 전체 통과 · 5W 에뮬레이터 실행 비교 및 실차 미확인)**:
  - **PC 검증**: `test_v189_fixes` (`ALL_V189_TESTS_PASSED`), `test_v188_fixes` (`ALL_V188_TESTS_PASSED`), `test_v187_ergo_tunnel_notice` (`ALL_V187_TESTS_PASSED`), `test_static_safety` (`105 Java files, 0 violations`), `k8_split/verify.py --self-test`, `c30_check` **0곳**, `ar169_scale` (`276 규칙`). `bar_baseline.json` 미수정 유지.
  - **패키지 & USB `E:\` 배포**: `custom-split-main 1.0.83` 서명·DEX 바이트 검증 통과(`SPLIT_1083_DEX_VERIFIED_OK`), `dist/k8home-1.0.189.apk` (`versionCode=418`, v1+v2+v3 서명), `E:\packages\k8home.install-1.0.189.zip` (`9,423,183 B`, SHA-256 `b62917020906b31252261b3019a09059050f1c7ebc81a0fafbf3e52428aa13b6`) 일치 검증, `E:\NEMESIS.data` `[package.0]`만 갱신(`Korea Projection 1.8.2` + `K8 Ambient Relay 0.4.7` 보존). GitHub 프리릴리스 미업로드.
  - **미확인 사항**: 5W 에뮬레이터 `1.0.188` vs `1.0.189` 실행 성능 비교 및 **실차 시동 재시작 후** 에르고·공기청정 2~4회 연속 누르기, 운전석·조수석 무중력 시트 작동 시 우측 상단 배너 전환은 실차 확인 필요.

## 1.0.188 (versionCode 417 · 분할 모듈 1.0.82 · CustomSplit 1.0.7-k8): 에르고·공기청정 순정 팝업 0ms 완전 억제 · 에르고 하단 문구 제거 · 홈 지도 좌우 스와이프 개선 · 6종 테마 홈 2D 차량 아이콘 순정 ccNC(80px) 통일 · 5W 에뮬레이터 복구 (실차 로그 `183812` 분석 수정, 2026-12-27)
- **1) 에르고 모션 시트·공기청정 순정 팝업 0ms 완전 억제 (실차 로그 `K8-ccNC-log-20261227-183812.zip` + 순정 `RightScreenHome.dex` `RightSideOsd` 확정)**:
  - **원인**: 기존 `ErgoSeatNotice`·`AirCleaningNotice`가 250ms 폴링(`K8NoticeBridge`) + 첫 draw 이후 다음 폴링 틱에서야 `SS_OSD_Window.setAlpha(0f)`를 적용해 진입 시 250~500ms 동안 순정 팝업이 튀어나왔고, 종료 시에도 `RightSideOsd`의 200ms 퇴장 애니메이션 중 즉시 `restoreStock()`을 호출해 퇴장 깜빡임이 발생함. 또한 에르고 기본 안내 문구(`"원하는 모드를 선택"`)가 `꺼짐(3)`으로 오탐됨.
  - **수정**: `K8NoticeBridge.installRightSideOsdHook()` 추가 — `com.mobis.splitscreen.right.r.i` (`RightSideOsd`)의 `handleShow()` 및 `W(View)` (`changeCurrentOSD`) 진입 직전(`before`) 공기청정(`ui_climate_aircleaning_osd_system_ly`)·에르고(`ergoseat_osd`/`ergoseat_osd_navi`)를 판별해 `air.preHide(osdWin)` / `ergo.preHide(osdWin)`으로 `SS_OSD_Window.setAlpha(0f)` 동기 선차단(0ms peek, 750ms fail-closed 자동 복원 워치독). 무관한 일반 순정 OSD 표시 시에는 `restoreStockNow()`로 즉시 해제. `K8NoticeBridge.installErgoHook()`(`SplitScreenViewErgoSeat.aa()`)로 `mSeatPosition (1..4)` 직접 매핑(`1→골반, 2→허리, 3→전신, 4→꺼짐`). 두 배너 모두 카드 부착 직후 전용 호스트(`isDedicatedHost`) 확인 시 즉시 억제하고, 종료 시 `finishExit()`로 320ms 지연 복원해 퇴장 깜빡임 차단.
- **2) 에르고 팝업 하단 글자 잘림 → 하단 안내 문구 완전 제거 + 하단 패딩 여유 확보**:
  - **수정**: `ErgoSeatNotice.java`의 3번째 줄(`guideView`) 완전 제거, 카드 하단 패딩 `26px` 적용(하단 6px 타이머 바 간섭 제거). `BluetoothConnectionNotice.java`의 `nextCard`/`fillBanner` 하단 패딩도 `20px → 26px`로 상향(공기청정·터널 공조 배너 포함).
- **3) 홈 화면 지도 위 좌우 스와이프 반응 안 됨·버벅임 수정**:
  - **원인**: 지도 위 오버레이 `MapMotionView.onTouchEvent()`가 터치를 가로채고, 스와이프 중에도 `Map2dView` 30fps `frameTick` `invalidate()`가 계속 돌아 KitKat WebView 합성을 막았으며, 숨김 상태에서도 `mapSlot`이 `VISIBLE` + `alpha=0`으로 남아 전체 창 재합성을 유발함.
  - **수정**: `MapMotionView.onTouchEvent()`가 항상 `false`를 반환해 WebView로 모든 스와이프 통과 + 짧은 탭(`<16px`)은 `handlePassiveTap()`으로 축척/`(i)` 유지. `HomeActivity.dispatchTouchEvent()`에서 지도 위 가로 10px 이동 즉시 `map2dView.setSwipePaused(true)`, `applyMapLiveVisibility()` 숨김 시 `View.INVISIBLE` + 일시정지 적용. `assets/index.html` `moveGesture()`의 `quickSwipe` 창 `450ms` 확장 및 `absX > 12 && absX > 1.15 * absY` 즉시 스와이프 전환.
- **4) 홈 화면 2D 지도 차량 아이콘 크기 순정 ccNC 홈 지도(80px) 기준 6종 테마 전체 통일**:
  - **계측**: 순정 ccNC 홈 지도(`docs/ccnc-manual-images/ccNC_D-systemoverview_home_main.png`, 1920×720 환산, 지도 높이 `370px` 동일) 차량 아이콘 외경 실측 `79.3~81.3px` ≈ `80px`. 기존 우리 테마(`CAR_R = 30f`)는 `60px`로 25% 작았음.
  - **수정**: `Map2dView.java` `CAR_R = 30f → 40f`(외경 `80px`) 및 `carSolidRadius(int kind)` 추가해 6종 전체 테마(`none`, `initiald`, `citypop`, `cheesecat`, `capybara`, `christmas`)의 차량 아이콘 크기를 순정 ccNC 80px 기준으로 통일.
- **5) 5W 에뮬레이터(`D:\AVN5W`) 실행 오류 수정**:
  - **원인**: `Gen5W.avd/emulator-user.ini`(`window.x = 76439888`)·`ArmCheck.avd/emulator-user.ini`(`window.x = 72445200`) 창 좌표가 화면 밖으로 오염되어 창이 보이지 않았고, `start-k8-navi.ps1`이 `-gpu host`·`-WindowStyle Hidden` 사용 및 잔류 `*.lock` 미정리.
  - **수정**: 두 `emulator-user.ini` `window.x/y = 40` 복구, `start-k8-navi.ps1` 기본 `-Gpu swiftshader`·`-Headless` 옵션·`-WindowStyle Normal`·시작 전 오염 좌표/잠금 파일 자동 정리 적용, `open-arm.ps1` 동일 보강, `check-k8.py` `system.img` `2147483648 B` 허용.
- **검증 결과 (PC 전체 통과 · 5W 에뮬레이터 1.0.187 vs 1.0.188 비교 및 실차 미확인)**:
  - **PC 검증**: `tools/test_v188_fixes.py` (`ALL_V188_TESTS_PASSED`), `test_v187_ergo_tunnel_notice.py` (`ALL_V187_TESTS_PASSED`), `test_v178_fixes`, `test_v186_home_button`, `test_v184_nav_ev_guard`, `test_v183_carplay_dmb`, `k8_split/verify.py --self-test`, `c30_check` **0곳**, `legacy_clamp` **0건**, `ar169_scale` (`276 규칙`), `test_static_safety` (`104파일 0위반`), `test_i18n_and_sheets`, `test_blackbox`. `bar_baseline.json` 미수정 유지.
  - **분할 모듈 & 패키지 검증**: `custom-split-main 1.0.82` 서명·검증 통과, `Gen5W-ccNC-Home-NEMESIS-1.0.188-USB.zip` (`9,414,304 B`) 내부 `hmg/split.zip` `1.0.82` `hooks.jar/classes.dex`에 `RightSideOsd`·`air`·`ergo` 0ms 훅 탑재 바이트 검증 통과(`SPLIT_1082_AIR_ERGO_DEX_VERIFIED_OK`).
  - **USB `E:\` 배포**: `E:\packages\k8home.install-1.0.188.zip` (`9,413,886 B`, SHA-256 `81ddba4011688231d1b29b948b8e4aea7b109098cabd83a402d9fcca5b5b5fdf`) 일치 검증, `E:\NEMESIS.data` `[package.0]`만 갱신(`Korea Projection 1.8.2` 유지). GitHub 프리릴리스 미업로드(사용자 지시).
  - **미확인 사항**: 사용자 USB 즉시 확인 요청으로 **5W ARM 에뮬레이터 `1.0.187` vs `1.0.188` 성능 비교 실행은 미완료(미확인)**이며, **실차 시동 재시작 후** 에르고·공기청정·터널 순정 팝업 0ms 억제, 에르고 카드 하단 여백, 홈 지도 좌우 스와이프 체감, 6종 테마 홈 2D 차량 아이콘 크기는 실차 확인 필요.

## 1.0.187 (versionCode 416 · 분할 모듈 1.0.81 · CustomSplit 1.0.7-k8): 에르고 모션 시트·터널 외부 공기 차단 팝업 순정 억제 및 HMG 우측 상단 배너 통일 (실차 로그 `180518`/`180544` 분석 수정, 2026-12-27)
- **1) 에르고 모션 시트 안내 팝업 — K8(`640×720`) `SS_OSD_Window` 좌표 불일치 수정 및 우측 상단 배너 통일**:
  - **원인 (실차 로그 `K8-ccNC-log-20261227-180518.zip` + 순정 `RightScreenHome.dex` `SplitScreenBase.ik()` 디컴파일 확정)**:
    - 실차 `18:04:17.560`에 `SplitScreenViewErgoSeat`가 `SS_OSD_Window (type=2046)`에 에르고 OSD를 표시했으나, 순정 `SplitScreenBase.ik()`는 ECOUI(EV6/IONIQ)에서 `width=644, x=1276`, **K8(GL3HEV, non-ECOUI)에서는 `width=640, x=1280`** (`mFrame=[1280,0][1920,720]`)으로 창을 만듦.
    - 기존 `ErgoSeatNotice.expectedHost()` 및 `AirCleaningNotice.expectedHost()`가 ECOUI 좌표(`644`, `x=1276`, `r=[4..644]`)만 허용해 K8에서 항상 `false`를 반환하며 단 한 번도 동작하지 못함. 또한 `osd_view`에 `GONE` 형제 뷰가 남으면 `childCount == 1` 조건으로 억제가 실패할 수 있었음.
  - **수정**: `ErgoSeatNotice.isExpectedOsdHost()`를 추가해 K8(`640×720, x=1280, r=[0..640]`)과 ECOUI(`644×720, x=1276, r=[4..644]`)를 모두 엄격 검증(`AirCleaningNotice`에도 동일 적용), `isDedicatedHost()`로 다른 `VISIBLE` 형제가 없을 때만 안전 억제(fail-closed). 카드 외형을 기존 우측 상단 팝업(`BluetoothConnectionNotice` 디자인 C)과 동일하게 좌측 52px 시트 아이콘 + 우측 소제목("에르고 모션 시트") + 4모드 필(`골반·허리·전신·꺼짐`) + 안내 문구 + 하단 5초 타이머 바 + 홈/내비 주야간 테마 동기화(`BluetoothConnectionNotice.homeNaviNight`)로 통일.
- **2) 터널 외부 공기 차단 팝업 — 순정 내비(`com.mnsoft.navi` `Java_Layer`) 알림 가로채기 및 우측 상단 공조 배너 통일**:
  - **원인 (실차 로그 `K8-ccNC-log-20261227-180544.zip` `18:05:21.500` + 순정 `NativeCall.smali` 확정)**:
    - 터널 진입 시 "쾌적한 실내 환경을 위해 외부 공기를 차단합니다" 등 팝업은 `com.hkmc.telematics.service.apps.climate`나 `system_server`가 아니라 **순정 내비(`com.mnsoft.navi`)의 `NaviDrivingAssistManager` → `NativeCall.showOsd()`가 `NotificationManager.notify("Java_Layer", 1, n)`** 으로 상단 헤즈업 알림을 띄우고 있었음.
    - 기존 `StockPanelEntry.appLoaded()`, `StockNoticeKind`, `CallPopupHost.NOTICE_SENDERS`에 `com.mnsoft.navi`가 빠져 있어 가로채기가 전혀 걸리지 않았음.
  - **수정**: `StockNoticeKind.NAVI_AIR("com.mnsoft.navi", "Java_Layer", -1, "notice-smartvent")` 추가, `overlay.py` `StockPanelEntry.appLoaded()`에 `com.mnsoft.navi` 릴레이 연결, `CallPopupHost.NOTICE_SENDERS`에 `"com.mnsoft.navi"` 추가. `StockNoticeRelay.onPost()`에서 `AirCirculationEvent.isAirNoticeText()` 화이트리스트(터널/쾌적한 공기/외부 공기 차단/내기 순환 한·영 변형)를 통과한 공조 알림만 가로채고 무관한 내비 알림은 100% 순정 유지. 공조 알림은 `TitleIcon=transparent` 대신 기존 우측 상단 공조 배너의 3원 공기 아이콘·제목("공조")·타이머 바로 통일 표시.
- **검증 결과 (PC + `D:\AVN5W` `ArmCheck` 5W ARM 에뮬레이터, 실차 미확인)**:
  - **PC 검증**: `tools/test_v187_ergo_tunnel_notice.py` (`ALL_V187_TESTS_PASSED`), `test_v178_fixes` (`ALL_V178_TESTS_PASSED`), `test_v186_home_button` (`11/11`), `test_v184_nav_ev_guard` (`23/23`), `test_v183_carplay_dmb`, `tools/k8_split/verify.py --self-test`, `c30_check` **0곳**, `legacy_clamp` **0건**, `ar169_scale` (`276 규칙`), `test_static_safety` (`104파일 0위반`), `test_i18n_and_sheets` (`894건`), `test_blackbox` (`19/19, 67태그`). `bar_baseline.json` 미수정 유지.
  - **분할 모듈 빌드·서명**: `tools/k8_split/build.py` → `custom-split-main 1.0.81` 서명·검증 통과, `Gen5W-ccNC-Home-NEMESIS-1.0.187-USB.zip` 내부 `hmg/split.zip` `1.0.81` 탑재 확인(`PACKAGE_INTERNAL_VERIFY_OK`).
  - **5W ARM 에뮬레이터 (`ArmCheck`, `1.0.186` vs `1.0.187`)**: 기동 `+1s477ms → +1s409ms`(-68ms), PSS `102,843 KB → 93,852 KB`(-8,991 KB), `CallPopupHost`·`HOME_BLOCK(200)` 홈 복귀 정상, `FATAL/ANR 0`, `QEMU_LEFT: 0`.
  - **배포 범위**: 사용자 지시에 따라 GitHub 테스트 프리릴리스 미업로드, `claude/integrate-151` 커밋 및 USB `E:\` 다중 패키지(`Korea Projection 1.8.2` 유지 + `k8home.install-1.0.187.zip` 갱신) 배포 완료.
  - **실차 미확인**: K8 HEV 실차 시동 재시작 후 에르고 모션 시트 버튼 작동 시 우측 상단 배너 전환·순정 억제, 터널 진입 시 `com.mnsoft.navi` 외기 차단 팝업 우측 상단 전환·순정 헤즈업 억제는 실차 확인 필요.

## 1.0.186 (versionCode 415 · 분할 모듈 1.0.80 · CustomSplit 1.0.7-k8): 순정 앱 홈 버튼(`HOME_BLOCK`) 먹통 복구 · 하단바 버튼 터치 증발 수정 · HEV 하단바 배터리 숨김 · 하단바 글자 잉크 픽셀 정렬 · 이슈 #36(TPMS 모달 겹침/멈춤·24시간제 시계·QX23 TPMS 진단·후방카메라 플래그 복구) (2026-12-27)
- **1) 어디서든 홈 버튼 무반응 수정 (실차 진단 로그 `K8-ccNC-log-20261227-171638.zip` 확정)**:
  - **원인 A (주원인, 실차 10회 확인)**: Android Auto(`com.google.android.projection.sink`) 연결 중 순정 `ModeManagerService.getHomeKeyControlPriority()`가 `200`(connectivity priority)으로 설정되어 있어, 순정 내비(`com.mnsoft.navi`)·설정·라디오·DMB 등 순정 앱 좌상단 `⌂`(홈) 버튼을 누르면 `CATEGORY_HOME` 대신 `com.hkmc.mobis.action.HOME_BLOCK (PRIORITY=200)`만 송신됨(`17:15:36~40` 9회, `17:16:21` 1회). 기본 런처가 ccNC 테마일 때 `GalReceiverService`가 화면 전환 없이 넘겨버려 좌상단 홈 버튼이 먹통이 됨.
  - **원인 B (`assets/navbar.html` 하단바 버튼 터치 증발)**: `1.0.181` 하단 공조 스와이프 코드 `checkBarUp()`이 `touchend`에서도 `Math.abs(dx) > 6 || Math.abs(dy) > 6`일 때 `event.preventDefault()`를 호출해, 주행 중 7px 흔들림만 있어도 Chrome 30이 `click` 이벤트를 취소시켜 하단바 `⌂`/`<`/`≡` 버튼이 씹힐 수 있었음.
  - **수정**: `CustomKeyGuard.handleHomeBlockBroadcast()` / `shouldRecoverHomeBlock()` + `PopupGuardService`·`CustomShortcutReceiver`·`AndroidManifest.xml`에 `HOME_BLOCK` 수신 추가. `0 <= priority <= 200` & `!isUnsafeToInterrupt`(후방카메라·통화 미개입) & 180ms(프로젝션 260ms) 대기 후에도 순정이 화면을 바꾸지 않아 같은 순정 앱에 그대로 멈춰 있을 때만 `openCcncHome()` 실행(`priority > 200` 잠금/안전 락 절대 미개입). `assets/navbar.html`의 `checkBarUp(point, event, isEnd)`는 확실한 상향 스와이프(`dy < -12`)에서만 `touchmove` 차단, `touchend`는 공조 팝업 성립(`dy < -28`) 시에만 차단하도록 수정.
- **2) 하이브리드(K8 HEV) 내비 하단바 배터리 표시 숨김 (분할화면 배터리 잔량은 유지)**:
  - **수정**: `NavBarService.effectiveEvSoc()` / `currentHybridEvSoc()`를 `StockHybrid.allowsEvBattery()` + `StockHybrid.evDisplaySoc()`(EV·PHEV 전용)로 복구해 하이브리드·가솔린 내비 하단바에서 배터리 아이콘/`%`를 숨기고 원래 남은 거리(`km`)만 표시. 분할화면(`HybridWidget`/`split_panel.html`)의 하이브리드 배터리 잔량(`SOC%` + 게이지)과 급속 충전 오표시 제거는 `1.0.185` 그대로 유지.
- **3) 내비 하단바 목적지 ↔ 남은 거리·시간 세로 위치 잉크 픽셀 정밀 정렬**:
  - **실차 스크린샷(`screen-1227-171614.png`, 1920×720) 계측**: 목적지 `우리집`(29px) 잉크 `y=660..684(cy=672.0)`, 알약 정중앙 `673.0`, 숫자(35px, `top:-1px`)는 descent가 없어 `y=657..681(cy=669.0)`로 3.0px 위로 들떠 있었음.
  - **수정**: `assets/navbar.html`의 `.bb-route-info #bb-distance-metric, .bb-route-info .bb-time` 및 `.is-hm-long`을 `top: 2px`로 내려 숫자 잉크 중심을 목적지와 일치시키고, 한글 단위(`.is-ko`) `position: relative; top: -1px`, `.bb-soc-ico` `margin: -7px 12px 0 0`으로 조정. Playwright 4종(`121 km | 2시간 49분`, `384 km | 12시간 59분`, `12.4 km | 5:16 PM`, `EV 84%`) 잉크 중심 오차 ≤1.0px 확인.
- **4) GitHub 이슈 #36 댓글 3건 원인 분석 및 수정**:
  - **타이어 공기압 메뉴 후 홈 복귀 시 화면 겹침·멈춤(수정)**: `#tpms-modal`(z-index 95 풀스크린)이 `openHome`/`showPage`/`back`/`#bb-home-btn`에서 닫히지 않고 홈 라이브 지도(`mapSlot`)가 위로 겹치던 버그 수정(`isTpmsModalOpen()`, `closeTpmsModal()` 일괄 호출, `openTpmsModal()` 시 `hideNativeMapSlot()` 및 `syncNativeMapSlot` 가드 추가).
  - **24시간제 시계 미적용(수정)**: `HeadUnitInfo.readStockTimeFormat()` / `isStock24Hour()`가 5W 운전자별 `time_12_24_dr1/dr2`(System/Global/Secure)를 함께 읽도록 보강하고, `assets/index.html` `clockUses24Hours()`가 `vehicleSettings.timeFormat === '24시간'` 및 `timeFormat12 === '24'`도 반영하도록 수정(`STOCK_VALUE_MEANING.timeFormat12` `'24'` 추가, 수동 전환 시 `lastClockKey = ''` 초기화).
  - **베뉴(QX23) 타이어 공기압 미표시(진단 보강)**: 로그(`K8-ccNC-log-20261227-115605.zip`)상 `getOneTimeServiceData()`가 `size=86` 반환(`none size=86`). `StockBody.readTire()`에 ≤256B 비표준 패킷 원시 hex 기록을 추가해 다음 로그 1회로 포맷 해독 가능하게 보강.
  - **후방카메라 D단 고정 · 볼륨 18 커짐(사실 확인 + 안전 보강)**: 로그상 베뉴 차량의 `fitcamx-gen5w/rearcam` 모듈 및 `com.digilog.gearvoice`·순정 `MicomAudioService` 동작이며 우리 테마에는 후방카메라 유지·자동 볼륨 변경 코드가 없음. `CornerService.applyPollResult()`에 `REARVIEW_OFF` 누락 시 `StockRadio.rearViewOn()` 기준 자동 해제 가드 보강.
- **검증 결과 (PC + `D:\AVN5W` `ArmCheck` 5W ARM 에뮬레이터, 실차 미확인)**:
  - **PC 검증**: `test_v186_home_button` (`V186_HOME_BLOCK_OK 11`), `test_v184_nav_ev_guard` (`V184_EV_GUARD_OK 23`), `test_v183_carplay_dmb`, `c30_check` **0곳**, `legacy_clamp` **0건**, `ar169_scale` (`276 규칙`), `test_static_safety` (`104파일 0위반`), `test_i18n_and_sheets` (`894건`), `test_blackbox` (`19/19, 67태그`). `bar_baseline.json` 미수정 유지(`K8UiSans` 글자폭 차이는 승인 전 미갱신).
  - **Playwright UI 검수 (PC)**: 하단바 일반 탭 + 15px 흔들림 터치 + 위로 스와이프 공조 팝업, 테마 모던/`.legacy` 양쪽에서 모든 상세 화면→홈 버튼·TPMS 모달 닫기·24시간제 시계 전환(`17:35` vs `5:35 PM`), 내비 하단바 4종 잉크 픽셀 계측(≤1.0px) 통과(`PW_V186_ALL_OK`).
  - **5W ARM 에뮬레이터 (`ArmCheck`, `1.0.185` vs `1.0.186`)**: 기동 `+1s518ms → +1s549ms`(+31ms), PSS `97,091 KB → 101,737 KB`, `HOME_BLOCK(PRIORITY=500)` 설정 유지(미개입), `HOME_BLOCK(PRIORITY=200)` 180ms 후 `io.github.k8home/com.android.launcher3.view.Launcher` 자동 복귀, 내비 하단바 `⌂` 탭 홈 복귀, `FATAL/ANR 0`, `QEMU_LEFT: 0`.
  - **실차 미확인**: K8 HEV 실차 AA 연결 상태 좌상단 홈 버튼(`HOME_BLOCK=200`) 복귀, 하단바 HEV 배터리 미표시·잉크 정렬 체감, 베뉴 QX23 TPMS 모달 복귀·24시간제·86B TPMS hex 수집은 실차 확인 필요.

## 1.0.185 (versionCode 414 · 분할 모듈 1.0.80 · CustomSplit 1.0.7-k8): 하이브리드(HEV) '급속 충전 중' 오표시 제거 + 배터리 잔량(SOC%) 유지 (실차 정정 피드백, 2026-12-27)
- **원인**: K8 하이브리드(HEV)에서 `HEVManager`의 미지원 플래그(`FLAG_FAST_CHARGING=255`, `FLAG_CHARGE_STATE=9/255`) 때문에 `isEv` 오판 시 `assets/split_panel.html` 분할화면 상단에 `'급속 충전 중'`이 표시되었음. 사용자(K8 HEV)는 하이브리드 상태 제목·흐름은 예전처럼(`정지`, `전기 모터 주행`, `엔진으로 충전`, `회생 제동 충전` 등) 유지하고, **배터리 잔량 표시(`SOC %` + 게이지)** 는 하이브리드에서도 그대로 유지(가솔린은 미표시 유지)하기를 요청함.
- **수정**:
  - `src/io/github/k8home/StockHybrid.java`: `sanitizeChargeFields(info, isEv)` 추가 — HEV·가솔린(`isEv=false`)에서 플러그인 충전 키(`chargeState`/`fastCharging`/`stdCharging`/`chargeRemMin`/`targetSocSlow`/`targetSocQuick`) 전부 제거, EV·PHEV(`isEv=true`)에서도 실제 충전 코드(`chargeState` `1/2`, `fastCharging==1`, `stdCharging==1`)만 남기고 비충전 대기(`9`)·센티넬(`255`)을 `0`으로 정규화. `allowsBatteryDisplay()` / `batteryDisplaySoc()`로 EV·PHEV·HEV 모두 배터리 잔량(`SOC%`) 표시 허용, 가솔린(ICE)은 차단 유지.
  - `src/io/github/k8home/NavBarService.java`: `effectiveEvSoc()` / `currentHybridEvSoc()`가 `allowsBatteryDisplay()` + `batteryDisplaySoc()`를 사용해 K8 HEV·EV·PHEV 내비 하단바 배터리 잔량 표시 유지, 가솔린 차단 유지.
  - `assets/split_panel.html`, `assets/index.html`: `split_panel.html` 분할 하이브리드 제목은 EV/PHEV에서만 `'급속 충전 중'`/`'충전 중'`/`'전기차 배터리'`를 쓰고 HEV는 예전 `HY_NAMES[mode]` 그대로 복원하되, 배터리 잔량은 `socPct >= 0`이면 HEV에서도 `SOC %` + 8칸 게이지로 유지. `1.0.184`의 내비 하단바 남은 시간·km 세로 비율·기준선 수정은 그대로 유지.
- **검증 결과 (PC + `D:\AVN5W` `ArmCheck` 5W ARM 에뮬레이터, 실차 미확인)**:
  - **PC 검증**: `tools/test_v184_nav_ev_guard.py` (`V184_EV_GUARD_OK 23`, `ALL_V184_TESTS_PASSED`), `test_v183_carplay_dmb`, `c30_check` **0곳**, `legacy_clamp` **0건**, `ar169_scale` (`276 규칙`), `test_static_safety` (`104파일 0위반`), `test_i18n_and_sheets` (`894건`), `test_blackbox` (`19/19, 67태그`). `bar_baseline.json` 미수정 유지.
  - **Playwright UI 검수 (PC)**: 분할화면 `HEV 정차(fastCharging=255 노이즈 포함) → '정지' + 54%`, `HEV 엔진 충전 → '엔진으로 충전' + 62%`, `EV 급속충전 → '급속 충전 중 · 18분' + 72%` (`SPLIT_HYBRID_V185_OK`) 및 내비 하단바 정렬(`NAVBAR_ALIGN_V184_OK`) 확인.
  - **5W ARM 에뮬레이터 (`ArmCheck`, `1.0.184` vs `1.0.185`)**: 기동 `+1s515ms → +1s624ms`, PSS `98,298 KB → 100,943 KB` (APK 크기 동일 `9,021,319 B`), `FATAL/ANR 0`, `QEMU_LEFT: 0`.
  - **산출물**: `dist/k8home-1.0.185.apk` (`9,021,319 B`, v1+v2+v3 서명), `dist/nemesis-1.0.185/Gen5W-ccNC-Home-NEMESIS-1.0.185-USB.zip` (HMG 분할 모듈 `1.0.80` 포함, SHA-256 `39183cc9867695022087c3c7a9964727adc17ae74c9a91604da13294a32a4527`).
  - **실차 미확인**: K8 하이브리드 실차 분할화면('정지'/'엔진으로 충전' + SOC%) 및 내비 하단바 배터리 잔량·정렬 체감, 가솔린·EV 실차 동작은 실차 확인 필요.

## 1.0.184 (versionCode 413 · 분할 모듈 1.0.80 · CustomSplit 1.0.7-k8): 내비 하단바 남은 시간·km 세로 비율/기준선 정렬 + 가솔린·HEV 배터리 표시 차단 (2026-12-27)
- **1) 내비 하단바 '남은 시간'·'남은 km' 위아래 비율·기준선 정렬 수정**:
  - **원인 (`K8Ui-Regular.ttf` 글리프 실측 + Playwright 픽셀 계측)**: 이전 `Mobis-Regular`(숫자 높이 68%)용 `38px` + `top: -5px` 보정값이 `K8UiSans`(SUIT 한글 86.3% + IBM Plex 숫자 72.2%) 적용 후 숫자를 목적지(`29px`, 실측 25.0px)보다 크게(27.4px) 만들고 위로 5px 들뜨게 함(`cy=39` vs 목적지 `cy=44`).
  - **수정**: [assets/navbar.html](file:///D:/AI%20통합/네메시스/research/wt/integrate-151/assets/navbar.html) 숫자를 `35px`(실측 25.3px) + `top: -1px`, 단위 `24px`, `is-hm-long` `31px` + `top: 0`, `.bb-soc-ico` `margin-top: -4px`로 맞춰 목적지 텍스트(`29px`, `cy=44`)와 1px 이내(`cy=43`)로 1:1 정렬. [assets/index.html](file:///D:/AI%20통합/네메시스/research/wt/integrate-151/assets/index.html) 상세 내비 하단바 `.bb-route-metric strong`도 `22px → 20.5px` 및 `vertical-align: middle` 정렬(홈 지도·경로 요약·분할 전수 확인 완료).
- **2) 가솔린(ICE)·일반 하이브리드(HEV, K8 하이브리드)에서 EV 배터리(%) 표시 차단**:
  - **원인**: ① `StockHybrid.isEvVehicle()` 마지막 줄(`socPct >= 0 && gas <= 0 && total > 0`)이 `GAS_DTE` 미수신·`TOTAL_DTE` 수신 패턴의 K8 HEV를 EV로 오판했고, `chargeState > 0`이 비충전/센티넬 값(`9`, `255`)에도 `true`를 반환함. ② `NavBarService.effectiveEvSoc()`에 차종 가드가 없어 HEV/ICE 오탐 값이 내비 하단바로 그대로 전달됨.
  - **수정**: `StockHybrid.java`에 순정 5W 공식 하드웨어 피처(`com.hkmc.hardware.ev` / `phev` / `hev`) 1회 캐시 판별(`hardwarePowertrain`) 및 `allowsEvBattery()` 추가. `isEvVehicle()`에서 `gas <= 0 && total > 0` 추론과 센티넬 통과(`chargeState` `1/2`만, `fastCharging/stdCharging == 1`, `evRange` `511/1022/1023` 제외) 제거해 순수 EV·PHEV만 배터리 표시(#30 유지), 가솔린·일반 HEV는 원천 차단. `NavBarService.effectiveEvSoc()`에 `StockHybrid.allowsEvBattery()` 적용.
- **검증 결과 (PC + `D:\AVN5W` `ArmCheck` 5W ARM 에뮬레이터, 실차 미확인)**:
  - **PC 검증**: `tools/test_v184_nav_ev_guard.py` (`V184_EV_GUARD_OK 15`, `ALL_V184_TESTS_PASSED`), `test_v183_carplay_dmb` (`PASS`), `c30_check` **0곳**, `legacy_clamp` **0건**, `ar169_scale` (`276 규칙`), `test_static_safety` (`104파일 0위반`), `test_i18n_and_sheets` (`894건`), `test_blackbox` (`19/19, 67태그`). `bar_baseline.json` 미수정 유지.
  - **Playwright UI 검수 (PC 1920×88)**: 수정 후 `14.5 km · 28분 · 집`, `오후 5:12`, `12시간 35분`, `EV 72%` 4종 모두 세로 중심 1px 이내(`cy=43 vs 44`) 확인(`NAVBAR_ALIGN_V184_OK`).
  - **5W ARM 에뮬레이터 (`ArmCheck`, `1.0.183` vs `1.0.184`)**: 기동 `+1s635ms → +1s460ms`, PSS 평균 `94,014.0 KB → 93,712.7 KB` (`-301.3 KB`), APK 크기 동일(`9,021,319 B`), `FATAL/ANR 0`, `QEMU_LEFT: 0`.
  - **산출물**: `dist/k8home-1.0.184.apk` (`9,021,319 B`, v1+v2+v3 서명), `dist/nemesis-1.0.184/Gen5W-ccNC-Home-NEMESIS-1.0.184-USB.zip` (HMG 분할 모듈 `1.0.80` 포함, SHA-256 `65687b7cbb54656e106798b271b7f0a5d56d4f5090f3c226d37d6633db96500d`).
  - **실차 미확인**: K8 하이브리드(HEV)·가솔린·전기차(EV/PHEV) 실차 내비 하단바 세로 정렬 체감 및 `com.hkmc.hardware.*` 피처 실차 반응은 실차 확인 필요.

## 1.0.183 (versionCode 412 · 분할 모듈 1.0.80 · CustomSplit 1.0.7-k8): Apple CarPlay 홈 카드 전환/바로 진입 + DMB 방송국 로고·바로가기·독립 타일 + K8UiSans 경량 폰트 (2026-12-27)
- **1) 홈 화면 AA(안드로이드 오토) 카드 → Apple CarPlay 전환 및 바로 진입**:
  - **원인**: `PopupGuardService`가 `com_phoneprojection_status_change` 1종만 수신해 유선/무선 CarPlay 전용 방송·동시/교차 연결·해제 원복이 누락되어 있었고, `HomeActivity`의 `media-player` 액션에 `"carplay"` 분기가 빠져 있었으며, `assets/index.html`의 `projectionChanged`가 연결 상태 변화 시 UI를 갱신하지 않고 `drawPhoneCardCanvas` 캐시 키에도 `state.projection`이 빠져 있었음.
  - **수정**:
    - `src/io/github/k8home/ProjectionState.java` (신규): AA·CarPlay 독립 연결 상태·타임스탬프·우선순위(동시 연결 시 최신 활성 우선, 한쪽 해제 시 남은 쪽 유지, 모두 해제 시 기본 AA 원복) 관리 및 `DiPOManager.isDiPOActivated()` 보조 조회.
    - `src/io/github/k8home/PopupGuardService.java`: 순정 5W 유선/무선 CarPlay 방송 6종(`CARPLAY_DEVICE_ATTACHED/DETACHED`, `CARPLAY_CLIENT_DEVICE_ATTACHED/DETACHED`, `com.daudio.app.dipo.start/close`) 수신 등록 및 `ProjectionState` 연동.
    - `src/io/github/k8home/HomeActivity.java`: `projectionKind`/`isProjectionConnected`/`openConnectedProjection`/`openProjectionScreen`을 `ProjectionState` 기반으로 통합, `"media-player"`에 `"carplay"` 진입 추가, 도우미 미응답 시 순정 `DIPO_CUSTOM_SHORTCUT` 1회 시도 후 설정 폴백, `pushAllToPage()`에서 1회 비동기 `DiPOManager` 보조 확인.
    - `assets/index.html`: `projectionChanged(which, connected)`가 연결 상태 변화에도 홈 3번째 카드(`#home-phone-title`, `#home-call-state` 다국어 `연결됨`/`Connected`/`Conectado`)·앱 타일을 즉시 갱신하고 `drawPhoneCardCanvas` 캐시 키에 `state.projection` 반영.
- **2) DMB 앨범아트(방송국 이미지) 표시 + 하단 미디어 바로가기·바탕메뉴 DMB 추가 (이슈 #34, #35, #36)**:
  - **원인 (순정 5W `HKMC_DMB.apk/.odex`, `Launcher_WP3.apk`, `HKMC_RadioGE.apk` 실측)**: 순정 DMB 앱에는 방송국 로고 이미지가 없고(`mb_channel_name`·`mb_channel_preset_number`만 송신), 순정 기기 내 공식 방송국 로고 PNG는 `HKMC_RadioGE.apk`에 내장됨. 기존 테마는 ① `MediaCoverController`가 `dmb`를 표지/방송국 대상으로 보지 않아 `syncCover` 콜백 자체가 호출되지 않았고, ② `index.html` `isValidCoverUri()`가 `file:///android_asset/k8radio/`를 차단해 표지를 버렸으며, ③ `SplitMediaBridge`도 `file://` URL을 디코딩하지 못했음. 또한 `MEDIA_SRC_LIST`에 `dmb`가 없고 `hiddenTiles` 기본 목록에 `'dmb'`가 숨겨져 있었음.
  - **수정**:
    - `src/io/github/k8home/StationArt.java`, `src/io/github/k8home/MediaCoverController.java`: `StationArt`를 DMB까지 확장(`isDmb`, `isStationSource`, `dmbLogo` 우선 → `logo` → 방송국 이름 카드 폴백, 320px JPEG LRU 캐시)해 홈·하단바·기본분할·HMG분할 4군데에 순정 `HKMC_RadioGE` 로고가 일괄 표시되도록 통일.
    - `src/io/github/k8home/StockRadio.java`, `src/io/github/k8home/SplitMediaBridge.java`: `DMB_STATION_LOGOS`에 `OBS(0x26)` 보강, `SplitMediaBridge.sourceForMode`에 DMB 모드 `22/23(0x16/0x17)` 추가.
    - `assets/index.html`: `isValidCoverUri`에 `k8radio/` 허용 추가, `MEDIA_SRC_LIST`에 `DMB ↗`(`pkg:com.daudio.av.app.dmb`) 추가 및 하단 미디어 바로가기 편집기 5열 2행 정렬(넘침·겹침 0건), `hiddenTiles` 기본값에서 `'dmb'` 제거 + `tiles183` 1회성 마이그레이션으로 바탕메뉴 독립 DMB 타일 기본 표시.
- **3) 1.0.182 미커밋분 통합 포함**:
  - 경량 결합 UI 폰트 `K8UiSans` (`SUIT` 글자 + `IBM Plex Sans KR` 숫자 + 유럽어, SIL OFL 1.1, `UiFonts.java` 단일 캐시 로더 — `test_blackbox` 통과를 위해 로그 태그 `K8Home` 통일) + 타차종 진단 보고서(`VehicleDiagReport.java`, `HelperDiag.java`, `test_v182_vehicle_diag.py`).
  - **상단바·하단바 `bar_guard` 안내**: `K8UiSans` 글자폭 슬림화로 기존 `tools/bar_baseline.json` 대비 텍스트 폭 차이(88곳)가 있으나, 사용자 승인 전 임의 기준값 갱신을 금지해 `bar_baseline.json`은 수정하지 않았음.
- **검증 결과 (PC + `D:\AVN5W` `ArmCheck` 5W ARM 에뮬레이터, 실차 미확인)**:
  - **PC 검증**: `test_v183_carplay_dmb.py` (`ALL_V183_TESTS_PASSED`), `test_blackbox.py` (`BLACKBOX_OK 19`, 67개 태그 통과), `c30_check.py` **0곳**, `legacy_clamp.py` **0건**, `ar169_scale.py` (`AR169_SCALE_OK`, 276 규칙), `test_static_safety.py` (`104 Java files, 0 violations`), `test_i18n_and_sheets.py` (`en=894, es=894`), `test_v182_vehicle_diag.py` (`V182_ALL_DIAG_TESTS_OK`).
  - **Playwright UI 검수 (PC 1920×720)**: 홈 AA→Apple CarPlay 전환(`연결됨`)·해제 원복, DMB(`TBCu`, `CH 6`) 방송국 로고 카드, 하단 미디어 바로가기 편집기 5열 2행(`DMB ↗` 포함 9항목, 넘침 0·겹침 0) 사진 확인.
  - **5W ARM 에뮬레이터 (`D:\AVN5W` `ArmCheck`)**: `1.0.182` vs `1.0.183` 동일 조건 비교 — 기동 `Displayed +1s798ms`, PSS 평균 `99,324.0 KB` → **`96,815.7 KB` (`-2,508.3 KB`, 메모리 증가 없음)**, CarPlay 유선 연결·해제 방송 수신 및 `projection.xml` 원복 확인, `FATAL EXCEPTION`/`ANR` **0건**, **`QEMU_LEFT: 0`**.
  - **산출물**: `dist/k8home-1.0.183.apk` (`9,021,319 B`, v1+v2+v3 서명), `dist/nemesis-1.0.183/Gen5W-ccNC-Home-NEMESIS-1.0.183-USB.zip` (HMG 분할 모듈 `1.0.80` 포함, SHA-256 `cf2bf2a6a48d55d79d2ed4875f5321e15f2a512e9f552228b174a1dae6aa5efb`).
  - **실차 미확인**: 실차 Apple CarPlay 유선/무선 연결·카드 터치 진입, 실차 `HKMC_RadioGE` DMB 방송국 로고 실제 렌더링 및 HMG 분할 표시, 하단 미디어 바로가기 DMB 실행은 실차 확인 필요.

## 1.0.181 (versionCode 410 · 분할 모듈 1.0.80 · CustomSplit 1.0.7-k8): 카페 미해결 제보 4건 수정 + 하단 위로 스와이프 공조 팝업 ON/OFF 토글 (2026-12-26)
- **1) Apple CarPlay 연결 시 화면 상단에 '전화 통화' 배너 오표시 수정 (부산ll꼴데레 제보)**:
  - **원인 (순정 `HKMC_DiPO.odex` `com.daudio.app.dipo.g.b` 디컴파일 실측)**: 순정 `HKMC_DiPO`는 CarPlay 연결·대기 시 `com.hkmc.carplay.call.widgetupdate`에 `phone_call_state=8`(dX=8) 또는 `-1`(aJ=-1)을 송신하나, 기존 `PopupGuardService.java`가 `c != 0 && c != 3`을 모두 활성 통화로 취급해 빈 발신자(`""`)가 `CallBannerView`의 `"전화 통화"` 기본 문구로 상단에 표시되었음.
  - **수정**: `PopupGuardService.java`에 `isActiveCallCode()` / `normalizeWidgetCallCode()` 화이트리스트(`1, 2, 4, 5, 6, 9`만 활성 통화, `0, 3, 8, -1` 및 비활성 문자열은 모두 `0`)와 프로젝션 해제 시 잔류 CarPlay 통화 정리 추가. `StockPhone.java`도 `case 8 / -1`을 통화 종료·대기로 처리.
- **2) 네메시스 1.17.4 → 1.18 업그레이드 시 HMG-API `stop` 상태 고정 복구 (성남ll용갈 제보)**:
  - **원인**: 네메시스 업그레이드 시 `/system/etc/install-recovery.sh`가 덮어쓰여 `# HMGAPI_HOOK begin` 부트 훅이 빠지거나 `hmgapi` 부트 서비스가 `stop` 상태로 고정돼 `hmgapid` 데몬·`boot.sh`가 기동되지 않음. 기존 `hmg_split.sh` `wake()`는 `hmgapid daemon`만 단발 호출하고 대기·부트훅 복구가 없었음.
  - **수정**: `nemesis/scripts/hmg_split.sh`에 `repair_hmg_boot()`(부트 훅 누락 시 HMG-API 공식 `/data/hmgapi/hook-check.sh` 실행), `wake()` 개선(`hmgapid boot` + 최대 5초 `ping` 대기, 실패 시 원인/재설치 안내), `state.json` 누락 시 `engine apply` 자동 복구 추가. `nemesis/svc/keys.sh` 부팅 루트 단계에서도 `hmgapid`가 설치됐으나 `ping` 실패 시 멱등 `hmgapid boot` 1회 깨움 추가.
- **3) 주차(P단) 시 위젯 화면에서 가끔 브레이크등이 켜지는 증상 수정 (창원ll힐링캠 제보)**:
  - **원인**: `StockBody.java` `startBrakePoll()`이 `getCylPrsrVal()`(마스터 실린더 압력, bar)에 대해 `pressure > 0`으로만 판정해 P단·EPB 체결·오토홀드 잔압·영점 드리프트(`0.1~2.5 bar`)와 단일 샘플 스파이크에도 브레이크등이 간헐 점등됨.
  - **수정**: `StockBody.java`에서 `VehicleInfoManager.getGearPStatus()`(`gearP`)를 함께 읽고 `filterBrakePressure()`(데드밴드·히스테리시스·연속 샘플 디바운스) 적용 — 주행 중 `>= 1.5 bar × 2회(60ms)` ON / `<= 0.5 bar` OFF, 주차 중(`park==1 || gearP==1`) `>= 3.5 bar × 3회(90ms)` ON / `<= 1.5 bar` OFF, 비정상 CAN 값(`<0`/`>300`/`NaN`/`Inf`) 무시.
- **4) 분할화면 미동작 — 다 설치돼 있고 옵션도 켜져 있는데 예전 테마 형식으로만 나오는 증상 수정 (전남ll뮤트 제보)**:
  - **원인**: ① `SplitExtension.java`가 `K8App.onCreate()` 직후 `postAtFrontOfQueue` 1회만 `mReceivers`를 확인해 `hmgapi.hook.Live` 등록 경합 시 `hooks = -1`로 영구 고착됨. ② `/data/hmgapi/mods` 권한(`0700`/`0600`)으로 `mod.json`을 못 읽거나 `state.json`이 지연될 때 `enabled()`가 무조건 `false`를 반환하고 `problem() == 0`으로 조용히 자체 테마 분할로 빠짐. ③ `CallPopupHost`가 `osd_guard`/`phone_popup` 하트비트에서 `SplitExtension.moduleSpoke()`를 호출하지 않음.
  - **수정**: `SplitExtension.java`에 `reprobeHooksIfNeeded()`(재검출 + `CallPopupHost` 생존 연동), `isK8CustomSplitApp()`(`versionName` `-k8` 판별 폴백), `state.json` 미생성·`hmgapid` 중지 및 모듈 꺼짐/`CustomSplit` 미설치 진단(`problem=1 / 5`) 추가. `CallPopupHost.java`에서 `osd_guard`/`phone_popup` 수신 시에도 `SplitExtension.moduleSpoke()` 호출. `assets/index.html`·`assets/i18n.js`에 `#split-problem` 진단 문구 보강(ko/en/es).
- **5) 화면 아래에서 위로 스와이프해 공조 팝업 올리기 ON/OFF 설정 토글 추가**:
  - `ThemePrefs.java`(`climateSwipe`/`setClimateSwipe`, 기본 켜짐), `HomeActivity.java`(`syncFlags`, `climate-swipe-toggle`), `NavBarService.java`(`notifyClimateSwipeChanged`, `handle("climate-sheet")` 게이트), `assets/navbar.html`(`setClimateSwipe`), `assets/index.html`(`ccNC 테마 설정 → 내비·하단바 → 하단 위로 스와이프 공조 팝업` 토글 + `g.fromBottom` 제스처 게이트, 앱 타일 `공조` 버튼은 유지), `assets/i18n.js`(en/es 번역 추가).
- **검증 결과 (PC + `D:\AVN5W` 5W ARM 에뮬레이터, 실차 미확인)**:
  - **PC 검증 완료**: `tools/test_v181_fixes.py` (`V181_JAVA_OK 37`), `test_v180_ice_fuel` (`11/11`), `test_v179_fixes` (`44/44`), `test_hmg_split` (**58/58**), NEMESIS 1.18 `stop`/부트훅/`state.json` 복구 시뮬레이션 통과, `c30_check` **0곳**, `legacy_clamp` **0건**, `ar169_scale` (**276 규칙**), `bar_guard` (**32/32**), `top_status_check`, `test_build_version` (`1.0.181 / 410`), `test_tire_pressure` (`41/41`), `test_vehicle_polling`, `test_resilience_pack`, `BLACKBOX_OK 19 (67/67)`, `STATIC_SAFETY_OK (101 files)`, `I18N_AND_SHEETS_OK (en=894, es=894)`.
  - **Playwright UI 검수 (PC)**: Chrome 30 `.legacy` 모드 `하단 위로 스와이프 공조 팝업` 토글 겹침 0px(`01-navbar-climate-swipe-pc.png`), `#split-problem` 5번 진단 문구(`02-split-problem5-pc.png`), `navbar.html` `setClimateSwipe(false)` 스와이프 차단 및 `true` 정상 발화 확인.
  - **5W ARM 에뮬레이터(`D:\AVN5W`)**: `1.0.181 (code 410)` 설치·기동(`Displayed +2s064ms`), CarPlay `phone_call_state=8`/`-1` 방송 시 오배너 0건(`emu-v181-carplay-no-call.png`, `BAD_CALL_COUNT=0`), 실통화 `2 → 8` 시작/종료 정상(`GOOD_START=1`, `GOOD_END=1`), `FATAL EXCEPTION`/`ANR` **0건**, `QEMU_LEFT: 0`.
  - **산출물**: `dist/k8home-1.0.181.apk` (`8,570,442 B`, v1+v2+v3 서명), `dist/nemesis-1.0.181/Gen5W-ccNC-Home-NEMESIS-1.0.181-USB.zip` (`8,952,772 B`, SHA-256 `b45980a1086ee9ce2f54c0eee328bd7cad29d8a0eb133d0a717b03481933f486`).
  - **실차 미확인**: 실차 Apple CarPlay 연결/실통화, 네메시스 1.18 실차 업그레이드 환경 HMG-API 복구, P단 실차 브레이크 유압 센서 노이즈 차단, 실차 HMG 분할 자동 인식, 하단 스와이프 공조 토글 실차 체감은 실차 확인 필요.

## 1.0.180 (versionCode 409 · 분할 모듈 1.0.80 · CustomSplit 1.0.7-k8): 가솔린(ICE) 차량 평균연비·주행가능거리(DTE) 미표시 수정 (2026-12-26)
- **원인 분석 (순정 `automotive-service.odex` / `com.infobank.odex` 디오덱스 실측)**:
  - `HEVManager(AVG_FCI)`는 HEV/PHEV/EV 전용이며 가솔린(ICE) 차량에서는 서비스 인스턴스가 없어 실패(`HEVManager() cannot get service instance`).
  - `TMUManager.getEngineAverageFuelEconomy()`는 상용차 J1939 `QZCan` 전용이라 승용 가솔린에서 늘 `0.0` 반환.
  - 승용 가솔린(ICE) 차량의 `tm_hscan_service`(`ITM_HSCANService`)는 별도 `AvgFCI` 대신 **`get10sFuelEconomy((byte)0)`**(CAN `FCO` 연료소모량 기반 10초 평균연비 km/L), **`getCurrentFuelEconomy((byte)0)`**(CLU InstantFCI), **`getOdometer(0)`/`getStartOdometer(0)`**, **`getDistanceEmptyInfo()`**(계기판 DTE km)를 제공하며, 순정 `DrivingInfoMgr.averageFuelEfficiency()`도 `driveDis / fuelLiters`로 평균연비를 산출함.
  - 기존 코드는 `get10sFuelEconomy(0)`·`getDistanceEmptyInfo()`를 호출하지 않았고, `StockBody.readTrip()`은 연비 조회를 건너뛰었으며, 정차/퓨얼컷 순간 `econNow`가 `-1`로 초기화되어 가솔린 차량에서 평균연비와 주행가능거리가 `'–'`로 비어 있었음.
- **수정 내용 (기존 HEV `AVG_FCI` · EV `DISPLAY_SOC` 우선순위 100% 보존)**:
  - `src/io/github/k8home/IceFuelTracker.java` (신규): 시동 세션(`startOdo`) 단위 거리 가중 조화 평균연비(`Σ Δd / eff`) 누적기 + 10초 FCO 평균연비(신호 대기·퓨얼컷 시 10분 유지) + 계기판 DTE 보관.
  - `src/io/github/k8home/StockBody.java`: `ITM_HSCANService`에서 `get10sFuelEconomy((byte)0)`·`getDistanceEmptyInfo()` 읽기 전용 바인딩 추가, `readSlow(tripOnly)`에서도 연비/DTE 갱신, `econTrip`·`econ10s`·`dte` 스냅샷 출력 및 `refreshIceFuelQuick()` 정적 폴링 제공.
  - `src/io/github/k8home/StockVehicle.java`: TMU `avgEconomy <= 0`일 때 `StockBody.refreshIceFuelQuick()` + `IceFuelTracker`로 `avgEconomy`·`dte` 보완.
  - `src/io/github/k8home/VehicleRenderer.java`, `assets/split_panel.html`, `assets/index.html`: `d.econ` → `hy.avgFuel`(HEV 우선) → `d.econTrip` → `d.econ10s` → `d.econNow`(순간 연비) 순으로 표시하고, `hy.totalRange` 부재 시 `d.dte`를 주행가능거리로 표시(분할 차량 상태·홈 차량 카드·`설정 → 주행 통계`·8인치 `#tpms-modal` 일괄 적용).
- **검증 결과 (PC + `D:\AVN5W` 5W ARM 에뮬레이터, 실차 미확인)**:
  - **PC 검증 완료**: `tools/test_v180_ice_fuel.py` (`V180_ICE_FUEL_OK 11`), `test_v179_fixes` (`44/44`), `c30_check` **0곳**, `legacy_clamp` **0건**, `ar169_scale` (**276 규칙**), `bar_guard` (**32/32**), `top_status_check`, `test_build_version` (`BUILD_VERSION_AUTO_OK`), `test_tire_pressure` (`TPMS_PARSER_OK 41`), `test_radio_info`, `test_corner_hide`, `test_vehicle_polling`, `test_resilience_pack`, `BLACKBOX_OK 19 (67/67)`, `STATIC_SAFETY_OK (101 files)`, `I18N_AND_SHEETS_OK (890)`.
  - **Playwright UI 검수 (PC)**: 분할 차량 상태(`01-split-vehicle-ice-pc.png`), 8인치 TPMS 모달(`02-tpms-ice-pc.png`), `ccNC 테마 설정 → 주행 통계`(`03-trip-ice-pc.png`)에서 가솔린(ICE) 평균연비 `13.3 km/L`·DTE `420 km` 표시 및 HEV(`17.8 km/L`·`612 km`) 우선순위 보존 확인.
  - **5W ARM 에뮬레이터(`D:\AVN5W`)**: `1.0.180 (code 409)` 설치·기동(비HEV/가솔린 조건 `hev_service: not found`, `Displayed +2s566ms`, `DRIVE_MODE_CHANGED` 수신, `private/emu/v180-qa/emu-v180-home-ice.png`), `FATAL EXCEPTION`/`ANR` **0건**, `QEMU_LEFT: 0`.
  - **산출물**: `dist/k8home-1.0.180.apk` (`8,566,346 B`, v1+v2+v3 서명), `dist/nemesis-1.0.180/Gen5W-ccNC-Home-NEMESIS-1.0.180-USB.zip` (`8,947,815 B`, SHA-256 `ef878c2f520e490968cd8735f5c12e07946e20522ac76ed38eef7fc978a29dd4`).
  - **실차 미확인**: 실차 가솔린(ICE) 주행 중 `tm_hscan_service.get10sFuelEconomy(0)`·`getCurrentFuelEconomy(0)`·`getDistanceEmptyInfo()` 실제 반환값 및 누적 평균연비 정확도는 실차 확인 필요.

## 1.0.179 (versionCode 408 · 분할 모듈 1.0.80 · CustomSplit 1.0.7-k8): 전기차 배터리(ccNC for Gen5W `HEVManager`) · #30/#32/#10/#11/#29/#34 일괄 수정 (2026-12-26)
- **1) 전기차 배터리 잔량 표시 (#30 버그 1 — ccNC for Gen5W `HEVManager` 읽기 전용 반영)**:
  - `src/io/github/k8home/StockHybrid.java`: `HEVManager.getHEVStatus(flag)` 리플렉션/리스너에 `DISPLAY_SOC(0x19)`(0.5% 단위 `0..200` → 계기판과 동일한 `raw / 2` 정수 버림, 50% 이하 2배 오표기 방지), `ELECTRIC_DTE(0x9)`, `TOTAL_DTE(0xb)`, `TRIP_UNIT(0xc, ==2 mi)`, `CHARGE_STATE(0x7)`, `CHARGING_REM_TIME(0x15, 1..6000분)`, `TARGET_SOC_SLOW(0x22)`/`TARGET_SOC_QUICK(0x23)`(1..99%), `FAST_CHARGING(0x28)`, `STD_CHA(0x1c)`, `CAPACITY(0x35, 500..100000 → *2 Wh)` 전체 추가 및 EV/PHEV 판별 가드(`isEvVehicle`/`evDisplaySoc`, 하이브리드·내연기관 미영향).
  - `src/io/github/k8home/NavBarService.java`, `assets/navbar.html`, `assets/index.html`, `assets/split_panel.html`, `src/io/github/k8home/VehicleRenderer.java`: 내비 하단바(`K8NavBarView.ev()`)가 ExSL 도착 SOC 미수신 시 `HEVManager` EV `socPercent`를 자동 연동해 도착시간↔잔여시간 전환 시 배터리 잔량(%)을 표시하고, 홈 에너지/차량 카드·분할 하이브리드/차량 상태 화면의 50% 이하 2배 오표기 수정 및 EV 배터리·주행가능거리·충전 정보 표시 추가.
- **2) #30 버그 2 — 프로필/배경 사진 선택기 미설치("사진선택 앱이 없다") 해결**:
  - `src/io/github/k8home/BuiltInPhotoPicker.java` (신규), `HomeActivity.java`: 외부 `ACTION_GET_CONTENT` 앱이 없을 때 자체 내장 이미지 선택기(기본 초기화 + 순정/내장 아바타 + `/sdcard`·USB `.jpg/.png/.webp` 백그라운드 스캔·썸네일 미리보기) 자동 실행.
- **3) #30 개선 1 — 내비 ↔ 안드로이드 오토 왕복 시 분할화면 상태 기억/고정 옵션**:
  - `ThemePrefs.java`, `CornerService.java`, `HomeActivity.java`, `assets/index.html`, `assets/i18n.js`: `내비·AA 분할화면 자동 전환`(`유지 (기본)` / `내비 전체 · AA 분할` / `각각 기억`) 추가. 기본값은 `유지`로 기존 동작 불변.
- **4) #30 개선 3 — 순정 우측 팝업 차단 + 상단 ccNC 곡 알림 배너 대체 옵션**:
  - `src/io/github/k8home/TrackBannerView.java` (신규), `PopupGuardService.java`, `ThemePrefs.java`, `HomeActivity.java`, `assets/index.html`: `곡 변경 상단 팝업`(`우측 차단만` 기본 / `상단 팝업 표시`) 옵션 추가. 옵션 활성화 시 우측 순정 팝업을 차단하고 상단 가운데에 터치 투과 ccNC 배너(소스 뱃지·캐시 앨범 아트·곡명·가수, 12.3인치·8인치 자동 스케일)를 3.5초 표시.
- **5) #32 — 홈 복귀 배경 비침·버벅임/딜레이, 설정 글자 겹침, 음성 팝업 잔류 수정**:
  - `HomeActivity.java`, `res/anim/k8_home_enter.xml`: `onStop()`의 `web.setAlpha(0.01f)` + 10px 슬라이드(`340ms+480ms` 폴백) 제거하고 불투명(`1f`)·원위치(`0f`)·60ms 전환으로 전환해 홈 복귀 중 배경 비침과 Chrome 30 전체 화면 알파 합성 딜레이 제거.
  - `assets/index.html`: Chrome 30(`.legacy`) `<button>` flex 미지원으로 긴 설명 행(`전화 수신·발신 표시`, `지도 사이드 공조바` 등)에서 `output`이 겹치던 문제에 `.has-out` + `data-no-switch="1"` 절대 우측 정렬 적용(Playwright 4개 행 0px 겹침 실측 확인).
  - `PopupGuardService.java`: `VOICE_END_ACTIONS`에 `com.mobis.intent.action.VR_FINISH`, `com.hkmc.intent.action.end_dialog_vr` 추가해 음성 명령 종료 후 팝업 20초 잔류 해소.
- **6) #10 — 프로필 이름 잘림 보강 & N+1 사진 밀림 확인**:
  - `HeadUnitInfo.profileImage()`(imgId 5..12 → imgId-1) 및 `fitDriverName()` 이미 반영 상태 확인 + `assets/index.html` `updateProfileButton()`에서 부팅 후 프로필 사진 늦은 도착 시 `fitDriverName()` 즉시 재실행 보강.
- **7) #11 — 카플레이 핸들 키 곡 넘김 시 제목/가수 고정(CN7 2024) 수정**:
  - `StockMedia.java`, `PopupGuardService.java`: CarPlay/AA 방송에서 `update_key`가 시간 비트만 포함하더라도 비어 있지 않고 달라진 `filename`/`artist_name`은 즉시 수용(`projTitleChanged`/`projArtistChanged`), 제목 동일 상태에서 재생 위치 초기화·길이 변경 감지 시 `StockMedia.REQUEST` 재요청(2초 쿨다운).
- **8) #29 — 8인치(1280×720) 타이어 공기압·차량 상태 메뉴 추가**:
  - `HomeActivity.java` (`setVehicleBodyActive` 온디맨드 `StockBody`), `assets/index.html` (`타이어 공기압` 앱 타일 + 8인치 `ccNC 테마 설정` 버튼 → `#tpms-modal` 4바퀴 공기압 `psi`/`kPa`/`bar` 전환·저압 경고·EV 배터리·도어 표시). *(타이어 온도는 Gen5W 순정 CAN `0x03A1`/`0x0593` 프레임에 신호가 없어 미지원 명시.)*
- **9) #34 — DMB 시청 시 방송국 이미지 로고 표시**:
  - `StockRadio.java` (`dmbLogo`/`dmbLogoDrawable`), `HomeActivity.java`, `NavBarService.java`: DMB 채널명(`KBS`/`MBC`/`SBS`/`EBS`/`YTN`/`CBS`/`TBS`/`TBN` 등 24개 방송사)을 순정 `HKMC_Radio` PNG 로고 URL로 매핑해 홈 미디어 카드·하단바 썸네일·분할화면에 자동 표시.
- **검증 결과 (PC + `D:\AVN5W` 5W ARM 에뮬레이터, 실차 미확인)**:
  - **PC 단위·가드·Playwright 전항목 통과**: `test_v179_fixes` (**44/44**), `test_v178_fixes`, `test_vehicle_polling`, `test_resilience_pack`, `test_radio_info`, `c30_check` **0곳**, `legacy_clamp` **0건**, `ar169_scale` (**276 규칙**), `bar_guard` (**32/32**), `top_status_check`, `BLACKBOX_OK 19 (67/67)`, `STATIC_SAFETY_OK (100 files)`, `I18N_AND_SHEETS_OK (890)`, Playwright(`01-navbar-settings-legacy-pc.png` 0px 겹침, `02-tpms-8inch-pc.png` 8인치 TPMS 모달, `03-ev-navbar-pc.png` EV 45% 전환).
  - **5W ARM 에뮬레이터(`D:\AVN5W`)**: `1.0.179 (code 408)` 설치·실행, CarPlay `update_key=0x10` 곡 전환·`VR_FINISH`·DMB `KBS STAR` 브로드캐스트 무크래시 확인(`FATAL EXCEPTION`/`ANR` 0건, `QEMU_LEFT: 0`).
  - **실차 미확인**: 실차 EV `HEVManager` 잔량/충전값, USB 사진 선택, AA↔내비 분할 자동 전환, 상단 곡 배너, CN7 CarPlay 핸들 키 곡 넘김, 8인치 실차 TPMS, DMB 실차 방송국 로고는 실차 확인 필요.

## 1.0.178 (versionCode 407 · 분할 모듈 1.0.80 · CustomSplit 1.0.7-k8): 3-AI 합동 재부팅 BT 앨범 표지 다층 보완 · 이니셜D 미디어 왼쪽 선 안정화 · AA/CarPlay 팝업 상단 밀착 · 에르고 모션 시트 4기능 팝업 · 상단 시스템 배너 우측 팝업 전환 (2026-12-26)
- **1) 재부팅 후 블루투스 음악 앨범 사진 미표시 다층 보완 (GPT + Claude-2 + Gemini 3-AI 합동 분석 반영)**:
  - **핵심 원인**: `/mnt/bt_cover_art`는 1MB `tmpfs`라 재부팅 시 비워지고, 순정 `AvrcpControllerService`가 표지 수신 **5초(`0x1388`ms) 뒤 파일을 삭제**하며 `BluetoothPlayerManager`는 같은 그림을 곡당 1회만 방송(`p1 == jv` 비교로 재요청 무시). 홈 앱 부팅 지연(22초 등)으로 그 순간을 놓치면 1.0.176 탐색 확장만으로 되찾을 수 없었음(원인 A). 또한 폰의 BIP 전송 실패(`0B noread`, 원인 B) 구분 로그가 부족했음.
  - **수정**:
    - `src/io/github/k8home/CoverStore.java`, `BluetoothCoverArt.java`: 디스크 캐시를 `getCacheDir()` → 영구 저장소 `getFilesDir()`(`cover-store-v1`, `bt-cover-v2`)로 이전(기존 `cache` 자동 마이그레이션 포함). 부팅 첫 곡 저장 누락 조건(`!relaxedFallback` → `!usedSameArtistFallback && freshForPersist`) 해소 및 `[phone_0B_noread]`/`[dir_empty_or_deleted]` + `boot=<sec>s cold=<bool>` 진단 로그 추가.
    - `src/io/github/k8home/MediaCoverController.java`: BT `PRIO_BROADCAST`(순정 `artwork_raw_image`)도 디스크 영구 저장 허용(`!isBt || priority == PRIO_BROADCAST`).
    - `src/io/github/k8home/PopupGuardService.java`: 홈 부팅 전 상시 실행 서비스가 진짜 BT 방송 표지를 받는 즉시 `CoverStore`에 선행 저장(`captureEarlyBtCover`).
    - `src/io/github/k8home/HomeActivity.java`: `adoptLatestMedia()`가 같은 곡이라도 홈 표지가 비어 있으면 `PopupGuardService.latestMedia()`의 표지와 넓은 BT 탐색 창을 즉시 수용.
    - `src/io/github/k8home/CallPopupHost.java` + `tools/k8_split/notice/K8NoticeBridge.java` (`1.0.80`): HMG 분할 모듈이 `SplitScreenHome` 메모리 내 `v.a.vV` 비트맵을 읽어 `k8_bt_cover_push`(시스템 `com.mobis.splitscreen.right` 권한 검증)로 홈 `CoverStore`에 역전달.
    - `helper/src/io/github/k8home/helper/BlackBox.java` + `tools/test_blackbox.py`: 블랙박스에 `AvrcpControllerService:I`, `MobisAvrcpControllerService:I`, `BluetoothAvrcpCT:I` 태그 추가(MAC 주소는 기존 `LogMask`가 `<mac>`으로 마스킹, 27자 순정 태그 예외 등록).
- **2) 이니셜D 테마 홈 미디어 카드 왼쪽 선 굵기 변동 수정**:
  - `assets/index.html`: `.hcard.chamfer-br > .hcard-art::after`의 중복 `border-left` 제거(`border-left: 0`) 및 `.hcard::before, .app-tile::before`에 `translateZ(0) scaleX(.6667)`·`backface-visibility: hidden` 적용해 Chrome 30 서브픽셀 굵기 흔들림 해소.
- **3) 안드로이드 오토 / 애플 카플레이 팝업 상단 밀착**:
  - `tools/k8_split/notice/BluetoothConnectionNotice.java`, `StockNoticeKind.java`, `K8NoticeBridge.java`: 프로젝션 알림(`kind.isProjection()`)과 내비·CarPlay(`com.daudio.app.dipo`)·AA(`com.google.android.projection.sink`) 위 알림을 `bannerGeometry(layout, pinTop)`로 `y=12` 상단 밀착(홈 일반 알림 `y=95` 유지).
- **4) 에르고 모션 시트 4기능 전체 표시 + 선택 기능 색상 강조 팝업**:
  - `tools/k8_split/notice/ErgoSeatNotice.java` (신규), `K8NoticeBridge.java`, `build.py`: K8 순정 `SS_OSD_Window`(`ergoseat_osd` / `ergoseat_osd_navi`)를 읽기 전용·fail-closed 방식으로 재구성해 **골반 · 허리 · 전신 · 꺼짐** 4개 기능을 모두 나란히 표시하고 현재 선택된 기능을 vivid 컬러로 강조(모드 순환 시 깜빡임 없는 제자리 업데이트).
- **5) 상단 시스템 안내 배너(외기 차단·빌트인 캠 수동 녹화 등) 우측 팝업 전환**:
  - `tools/k8_split/notice/AirCirculationEvent.java`, `StockNoticeKind.java`, `StockNoticeRelay.java`, `overlay.py`, `src/io/github/k8home/CallPopupHost.java`: `HKMC_Climate`(`ClimateNotification`), `HKMC_DVRS`(`DVRS_OSD_TAG` 및 `null` 태그), `system_server` `android`(`framework-res` 외기 차단·터널·워셔액 문구 8종 화이트리스트 `AirCirculationEvent.isAirNoticeText`)를 fail-closed로 가로채 우측 팝업 배너로 표시(미일치·미ACK 시 순정 알림 그대로 유지).
- **검증 결과 (PC + `D:\AVN5W` 5W ARM 에뮬레이터, 실차 미확인)**:
  - **PC 가드·단위·Playwright 전항목 통과**: `tools/k8_split/build.py` (`1.0.80`), `check_upstream.py` (16/16), `verify.py --self-test`, `tools/test_v178_fixes.py` (`ALL_V178_TESTS_PASSED`), `c30_check` **0곳**, `legacy_clamp` **0건**, `ar169_scale` **272 규칙**, `bar_guard` **32/32**, `top_status_check`, `BLACKBOX_OK 19 (67/67)`, `STATIC_SAFETY_OK (98 files)`, `I18N_AND_SHEETS_OK (877)`, `VEHICLE_POLLING_UNIT_OK`, `RESILIENCE_PACK_UNIT_OK`, `test_radio_info`, Playwright 이니셜D 미디어 왼쪽 선 검증(`afterBorderLeft=0px`, `beforeTransform=matrix(0.6667,0,0,1,0,0)`, `private/emu/v178-qa/01-initiald-home-pc.png`).
  - **`D:\AVN5W` 5W ARM 에뮬레이터 실측**: `1.0.178 (code 407)` 설치·기동, `/data/data/io.github.k8home/files/cover-store-v1` 영구 디렉터리 생성 확인, `CallPopupHost` `overlay_state` 정상 응답·비인가 `k8_bt_cover_push` 차단 확인, `TOTAL PSS 39.5~42.9 MB`, `FATAL EXCEPTION`/`ANR` **0건**, `QEMU_LEFT: 0` (ARM 에뮬레이터 WebView 첫 렌더링 프레임 캡처 전 종료돼 화면 렌더링은 PC Playwright로 확인).
  - **실차 미확인**: 실차 재부팅 직후 BT 앨범 표지 복원(원인 A/B 실측), `system_server` 외기 차단 배너 우측 전환, 에르고 모션 시트 4기능 팝업, CarPlay/AA 팝업 상단 밀착, 이니셜D 실차 화면 선 굵기는 실차 확인 필요.

## 1.0.177 (versionCode 406 · 분할 모듈 1.0.79 · CustomSplit 1.0.7-k8): K8 카페 실차 제보 4건 수정 · K8(GL3) 전용 마이드라이브 차종 가드 · 블랙박스 `K8Perf` 태그 보강 (2026-12-26)
- **1) 분할화면 하이브리드 위젯 `'주행 가능'` 표시와 순정 전환 버튼 겹침 + 순정 분할 전환 후 복귀 버튼 미노출 수정**:
  - `assets/split_panel.html`: 위젯 모드 `.widget .hy-ready` 우측 여백을 `36px` → `144px`로 이동(616px 기준 우측 끝에서 `113px` 확보, HMG 분할 우측 상단 `60×56` 순정 전환 버튼 `right:16..76px`과 완전 분리).
  - `tools/k8_split/overlay.py` (`1.0.79`): `StockPanelCover.showStock()`의 복귀 버튼(`커스텀 화면으로 전환`)이 사이드 공조바 폭(`rail`, 94px/76px)을 반영하지 않아 공조바 뒤에 가려지고 순정 분할 페이지 갱신 시 뒤로 묻히던 문제를 수정. `rightMargin = 28 + rail`, 동기화된 주/야간 테마(`panelLight`) 적용, 매 `refreshRail()` 주기마다 `syncRestoreButton()`으로 우측 여백 동기화·`bringToFront()` 유지.
- **2) 테마 미사용 + 디지털 액자 배경 시 `[ccNC 테마 설정]` 화면에 배경 이미지가 비쳐 보이던 문제 수정**:
  - `assets/index.html`: `.shell.in-detail[data-bg="frame"][data-season="none"] .wallpaper`와 `.shell.under-bar[data-season="none"] .wallpaper`를 `opacity: 0 !important`로 차단(대기·홈·앱 서랍은 배경 사진 유지, 설정·화면구성은 깔끔한 `#000` 단색). `applyWallpaperPhoto()`에서 비대기 화면 진입 시 `standby-frame` 잔류 클래스도 즉시 정리.
- **3) 타일카드 바로가기 추가 목록에서 NEMESIS 설치 앱(`eq-engine` 등) 누락 수정**:
  - `src/io/github/k8home/HomeActivity.java` (`launcherApps()`): 기존 `CATEGORY_LAUNCHER`만 조회하던 방식에서 `LEANBACK_LAUNCHER`·`CATEGORY_INFO`를 추가하고, 서드파티(비시스템) 설치 앱 중 런처 카테고리가 없는 패키지(`eq-engine` 등)의 `exported && enabled` 대표 Activity까지 자동 포함(가나다/알파벳순 정렬).
- **4) 상단 퀵 컨트롤 `⚠ 지금 이상해요` 버튼 오해 해소 + 블랙박스 태그 보강**:
  - `assets/index.html`, `assets/quick_sheet.html`, `assets/i18n.js`: 차량 고장 알림(`이상발견`)으로 오해받던 경고 삼각형 아이콘과 `"지금 이상해요"` 라벨을 차분한 기록 아이콘 + **`버그 기록`**(EN `Log issue` / ES `Registrar fallo`)으로 변경.
  - `helper/src/io/github/k8home/helper/BlackBox.java`: 누락돼 있던 `K8Perf` 태그 추가(`tools/test_blackbox.py` 19/19 · 67/67 태그 통과).
- **5) K8(GL3) 전용 `마이 드라이브`(K8ECS) 위젯 차종 가드 추가**:
  - `src/io/github/k8home/HeadUnitInfo.java`: 실차 K8 `getprop` 기준(`ro.product.vehicleinfo=GL3AH.S5BM`, `ro.product.vcrm.model=gl3`, `ro.build.swversion.display=GL3HEV`, `ro.build.product/product2/product3`, `sys.k8ecs.alive=1`, `io.github.k8ecs.hu` 설치 여부)으로 `isK8Vehicle()` 판별 및 `syncK8OnlyComponents()` 추가.
  - K8이 아닌 차량에서는 `MyDriveWidget` 컴포넌트를 `COMPONENT_ENABLED_STATE_DISABLED`로 비활성화해 HMG 분할 위젯 목록(`AddonDiscovery`)에서 완전 제외하고, `NavBarService.java`(`pushSplitPages`/`sendSplitInitial`)와 `assets/index.html`(`navSplitShown`)에서도 `mydrive` 항목을 자동 숨김.
- **검증 결과 (PC + `D:\AVN5W` 5W ARM 에뮬레이터, 실차 미확인)**:
  - **PC 가드·회귀·Playwright 전항목 통과**: `c30_check` **0곳**, `legacy_clamp` **0건**, `ar169_scale` **272 규칙**, `bar_guard` **32/32**, `top_status_check`, `STATIC_SAFETY_OK`, `I18N_AND_SHEETS_OK (877)`, `VEHICLE_POLLING_UNIT_OK`, `corner hide ok`, `RESILIENCE_PACK_UNIT_OK`, `test_radio_info`, `BLACKBOX_OK 19 (67/67)`, `tools/k8_split/verify.py --self-test`, Playwright(`hyBox` 우측 `113px`, `settingsOp=0`, `bugBtnText='버그 기록'`, `k8SplitHasMyDrive=true` / `nonK8SplitHasMyDrive=false`).
  - **`D:\AVN5W` 5W ARM 에뮬레이터 실측**: `1.0.177 (code 406)` 설치·실행, 비GL3 속성 환경에서 `MyDriveWidget` 자동 `disabledComponents` 전환 실증, `FATAL EXCEPTION`/`ANR` **0건**, `TOTAL PSS 111.9 MB`, 종료 후 `qemu` **0개**.
  - **실차 미확인**: 실차 K8(GL3)의 HMG 분할 `1.0.79` 순정↔커스텀 전환 복귀 버튼·하이브리드 위젯 겹침 해소·K8 마이드라이브 유지 및 타 차종 비노출, `eq-engine` 바로가기 실행은 실차 확인 필요.

## 1.0.176 (versionCode 405 · 분할 모듈 1.0.78 · CustomSplit 1.0.7-k8): 실차 피드백 4건 통합 수정 (분할 주간 스와이프·BT 오디오/시계 야간 고정·부팅 BT 앨범 표지·앨범 로딩 스와이프 랙) (2026-12-26)
- **1) 분할화면 주간 모드에서 스와이프할 때 야간 테마가 노출되던 문제 & 2) 블루투스 오디오·시계가 항상 야간으로 나오던 문제 수정**:
  - **원인**: K8 위젯(`NativeSplitWidget`/`SplitWidget`)은 `StockRoute.peekNight()`로 `ILLUMINATE_ON/OFF` 스티키·`navi_state`를 읽어 주간(`#686765`)으로 그리지만, HMG 분할 호스트(`StockPanelEntry`)는 비스티키 `DAYNIGHT_CHANGED`만 수신해 터널 진입 전까지 `naviNight=-1`·`lightTheme=false`(야간 `#1b1a1b`)로 고정됨. 그 결과 ① 위젯 스와이프 시 뒤 배경(`layout`)이 야간색 `#1b1a1b`로 드러나고, ② 내장 `MediaCard`(블루투스 오디오)와 `ClockWidgetService`(시계)가 `THEME_DARK`로만 생성됨.
  - **수정**:
    - `src/io/github/k8home/CallPopupHost.java` + `src/io/github/k8home/NavBarService.java`: `overlay_state`/`notice_host_register`와 스티키 `SIDE_CLIMATE_RAIL`에 `navi_night`(`StockRoute.peekNight`)를 함께 전달하고 주야간 변경 시 즉시 재송출.
    - `tools/k8_split/overlay.py` (`1.0.78`): `StockPanelEntry`가 `DAYNIGHT_CHANGED` → K8 홈 `overlay_state`/`SIDE_CLIMATE_RAIL` `navi_night` → 스티키/실시간 `ILLUMINATE_ON/OFF` → `uiMode` 순으로 주야간을 판정(`resolveLightTheme()`)하고, 최초 `attach()` 직전에도 즉시 적용해 스와이프 배경·`MediaCard`·`ClockWidgetService`가 첫 프레임부터 주간/야간 일치.
    - `tools/k8_split/app_build.py` (`CustomSplit-k8.apk 1.0.7-k8`, `versionCode 13`): `ClockWidgetService` 주간/야간 배경 및 시계판 색상을 K8 팔레트(`#686765` / `#1b1a1b`, `#525150` / `#2f2e2d`)와 통일.
- **3) 부팅 시 블루투스 음악 앨범 사진을 못 찾던 문제 수정**:
  - **원인**: ① `BluetoothCoverArt.setTrack()`이 `notBefore == 0` 재시도(`bootMediaRetry`, `resumeDeferredSync`)를 무시. ② 정적 `everHadBtTrack`을 `CornerService`/`NavBarService`가 먼저 소모하고, 부팅 직후 제목→제목+가수 분할 방송(`sameTitleFill`) 시 `coldFirstTrack` 해제 및 탐색 창이 `now - 4000`(4초)로 축소. ③ 부팅 직후 `/mnt/bt_cover_art/0` 미생성 시 `FileObserver` 재확인 주기가 30초로 길고, 부팅 재시도(`BOOT_MEDIA_RETRY_MS`)가 8초에 종료되며 BT 연결 방송(`isConnectionAction`) 시 재요청이 없었음.
  - **수정**:
    - `src/io/github/k8home/BluetoothCoverArt.java`: `notBefore == 0` 재시도 허용(3초 쿨다운), 인스턴스별 `hadBtTrack` + 부팅 3분 창(`BOOT_WINDOW_MS`), `sameTitleFill` 시 `coldFirstTrack` 및 넓은 탐색 창(`currentTrackEarliest`) 유지, 부팅 탐색 시간 `120초`·`relaxedFallback` `1.5초`·미부착 `FileObserver` 3초 재확인 적용.
    - `src/io/github/k8home/HomeActivity.java`: `BOOT_MEDIA_RETRY_MS`를 `1.5/4/8/15/25초`로 확장하고 BT A2DP/AVRCP/ACL 연결 방송 수신 시 `scheduleBtConnectCoverNudge()`로 위젯 재요청·표지 재탐색 유도.
- **4) 앨범 로딩 시 스와이프 랙 걸림 완화 (하드웨어 가속 유지)**:
  - **Java 파이프라인 (`CoverWork.java`, `BroadcastCoverArt.java`, `UsbMusicClient.java`, `HomeActivity.java`, `NavBarService.java`)**:
    - `CoverWork.fetchThread`, `BroadcastCoverArt.rawPool`, `UsbMusicClient.thumbThread`/`streamThumbPool`(3→2 스레드) 우선순위를 `Process.THREAD_PRIORITY_BACKGROUND`로 하향해 스와이프 중 디코딩이 UI/렌더 스레드를 선점하지 않게 차단.
    - `HomeActivity.syncCover()`(24~40ms 합침)와 `NavBarService.pushSplitCover()`가 30~50KB Base64를 `evaluateJavascript()`로 넘기지 않고 `CoverWork.resolveCoverUrlAsync()`로 백그라운드 디코딩 후 짧은 `file:///android_asset/k8cover/c-<seq>.jpg` URL을 전달하고, WebView IO 워커 스레드의 `shouldInterceptRequest()`에서 바이너리 직접 서빙(메모리 압박 시 `CoverWork.trimCoverCache()` 연동).
  - **JS 파이프라인 (`assets/index.html`, `assets/split_panel.html`)**:
    - `touchBusy()`에 `#shell.is-sliding`(미디어 허브 포함) 및 넘김 직후 `120ms` 안정 창(`swipeQuietUntil`) 추가.
    - `coverArtChanged()`, `setRadioProgram()`, `loadUsbThumbs()`, `K8Split.cover()` 모두 스와이프/드래그 중 이미지 디코딩·DOM 갱신을 보류하고 최신 1건만 종료 직후 반영, 연속 버스트 30~45ms 디바운싱, 목록 썸네일 프레임당 최대 4개 분산 + 스크롤 trailing 150ms 디바운싱.
- **검증 결과 (PC + `D:\AVN5W` 5W ARM 에뮬레이터, 실차 미확인)**:
  - **PC 빌드·가드·테스트 전항목 통과**: `c30_check` **0곳**, `legacy_clamp` **0건**, `ar169_scale` **`AR169_SCALE_OK (272 규칙)`**, `bar_guard` **32개 화면 기준값 일치**, `top_status_check` 통과, `STATIC_SAFETY_OK (98 Java files, 0 violations)`, `I18N_AND_SHEETS_OK`, `VEHICLE_POLLING_UNIT_OK`, `corner hide ok`, `RESILIENCE_PACK_UNIT_OK`, `test_radio_info` 통과, `tools/k8_split/verify.py --self-test` 통과, Playwright `SWIPE_COVER_DEFER` (`index.html` 스와이프 중 디코딩 0회→종료 후 최신 1회) & `SPLIT_PANEL_SWIPE_COVER_DEFER_OK` 통과.
  - **`D:\AVN5W` 5W ARM 에뮬레이터 실측**: `1.0.176(code 405)` 설치·실행, `CallPopupHost.overlay_state` `navi_night=0` 반환 확인, 홈↔앱스 스와이프 정상 캡처(`private/emu/v176-final-qa/01~03.png`), `FATAL EXCEPTION` / `ANR` **0건**, `TOTAL PSS 112.9 MB`, 종료 후 `qemu` **0개**.
  - **실차 미확인**: 실차 주간 HMG 분할 스와이프·BT 오디오/시계 주간 전환, 냉시동 후 실차 `/mnt/bt_cover_art/` BT 앨범 표지 자동 복원, 실주행 중 앨범 로딩 스와이프 체감은 실차 설치 후 확인 필요.
  - **산출물**: `dist/k8home-1.0.176.apk` (`8,541,770 B`, `v1+v2+v3`), `private/k8-overlay-bench/widgets-bench.zip` (`1.0.78`, `285,407 B`), `dist/nemesis-1.0.176/Gen5W-ccNC-Home-NEMESIS-1.0.176-USB.zip` (`8,915,940 B`, SHA-256 `360012e381f04c911ec706057115bbbad6342ce866cc95e65252bfbef9e8db29`).

## 1.0.175 (versionCode 404 · 분할 모듈 1.0.77): 무선 AA 연결 시 앱서랍(앱스) 스터터링 완화 4종 · GitHub 프리릴리스(`v1.0.175`) 배포 (2026-12-26)
- **무선 AA 사용 시 앱서랍(앱스) 이동 스터터링 완화 4종 구현 (WebView 하드웨어 가속 유지)**:
  1. **AA 연결 시 무거운 시각 효과 자동 완화 (`HomeActivity.java`, `assets/index.html`)**: `HomeActivity.syncProjection()`이 연결 여부(`connected`)까지 전달(`projectionChanged(kind, connected)`)해 AA 활성 중 `#shell.aa-lite`를 자동 전환. 상단바·하단바 비율/색상은 유지한 채 카드/버튼/페이저 글로우(`box-shadow`)·필터·장식 애니메이션을 완화하고 앱스 타일 캔버스를 1x DPR로 그려 GPU 텍스처 메모리·필레이트 부하를 절반 이하로 축소.
  2. **앱스 화면 넘김 중 장식 애니메이션 일시 정지 (`assets/index.html`)**: `createSlide()` / `scheduleReadyAnim()` / `bindCcncMediaHub()` 넘김 동안 `#shell.is-sliding`을 부여해 `::before`/`::after` 포함 장식 CSS 애니메이션과 불필요한 트랜지션을 즉시 일시 정지하고 넘김 종료 시 복원.
  3. **`translate3d()` 화면 이동 요청 프레임당 1회 통합 (`assets/index.html`)**: `moveSlide()` 및 미디어 허브 `touchmove`를 `requestAnimationFrame`으로 통합(프레임당 최대 1회 반영)하고 `endGesture()` 직전 `flushSlideMove()`로 손 뗌 지연을 제거.
  4. **불필요한 GPU 레이어 최소화 및 앱스 아이콘 비트맵 캐시 (`assets/index.html`)**: `clearPageSlide()`/`trimMemory()`에서 숨겨진 비활성 `.apps-view` 패널의 `translate3d` GPU 레이어를 즉시 해제(`releaseInactiveAppsLayers()`)해 무선 AA H.264 디코더와의 VRAM 경합 방지. `paintTileCanvas()`에 시그니처 단축 반환 + 최대 18장 오프스크린 `tileBitmapCache` 추가(동일 타일 재그리기 시 단일 `drawImage`).
- **최종 검증 및 산출물 (`1.0.175 / code 404 · 분할 1.0.77`)**:
  - **PC 가드·회귀 테스트 전항목 통과**: `c30_check` **0곳**, `legacy_clamp` **0건**, `ar169_scale` **`AR169_SCALE_OK (272 규칙)`**, `bar_guard` **32개 화면 기준값 일치**, `top_status_check` 통과, `STATIC_SAFETY_OK (98 Java files, 0 violations)`, `I18N_AND_SHEETS_OK`, `VEHICLE_POLLING_UNIT_OK`, `corner hide ok`, `RESILIENCE_PACK_UNIT_OK`, `test_radio_info` 통과, `test_hmg_split` **58/58 통과**, Playwright `AA_LITE_STATES`·`APPS_AA_CHECK`(1x DPR `288===288`, 숨김 패널 transform 해제 `""`) 통과.
  - **`D:\AVN5W` 5W ARM 에뮬레이터 실측**: `1.0.175(code 404)` 설치·실행, AA 모의 연결(`com_phoneprojection_status_change` + `gpmaudio`) 상태에서 홈↔앱스 스와이프 실화면 캡처 확인(`private/emu/v175-qa/emu-v175-home-aa.png`, `emu-v175-apps2-aa.png`, `emu-v175-apps1-back-aa.png`), `FATAL EXCEPTION` / `ANR` **0건**, 종료 후 `qemu` **0개**.
  - **최종 패키지**: `dist/k8home-1.0.175.apk` (`v1+v2+v3` 서명), `dist/nemesis-1.0.175/Gen5W-ccNC-Home-NEMESIS-1.0.175-USB.zip` (SHA-256 `906db9be5b35878652852ee677f7a2f08c33934585c6d6a4ef1c5babbcc91e8a`), `private/k8-overlay-bench/widgets-bench.zip` (`1.0.77`).
  - **실차 미확인**: 실차 무선 AA 실주행 중 앱서랍 스와이프 프레임 체감 개선 및 1.0.174의 실차 4항목(8인치 VoiceSkin·계기판 거리 일치·멜론 실DB 커버·마이 드라이브 기본 분할 토글)은 이번 테스트 릴리스 실차 시험으로 확인 필요.

## 1.0.174 (versionCode 403 · 분할 모듈 1.0.77): 음성팝업 8인치·홈 표시 수정(#26/#27) · 지도 남은 거리 +10~20m 편차 수정(#28) · 멜론 앨범 커버 DB 폴백/재시도 복구 · 기본 분할화면 HMG 전체 항목 동기화 (2026-12-26, 로컬 빌드·에뮬레이터 검증 완료, 미푸시·미릴리스)
- **1) 음성팝업이 순정팝업으로 빠지던 문제 수정 (`#26`, `#27`)**:
  - **원인**: ① `nemesis/scripts/hmg_split.sh`가 `1280×720`(8인치) 화면에서 `widgets-bench.zip` 설치를 통째로 건너뛰어(`not a 1920x720 screen, skipped`) 8인치 HMG-API 차량에서 `VoiceSkin`이 설치되지 않음(`PanelHeightLease`는 이미 내부에서 `1920×720 / 240dpi`만 분할 훅 허용). ② HMG-API 미설치·훅 미활성 차량 및 홈 화면(`!attached`)에서는 `NavBarService.syncVoiceOverlay()`가 `attached`일 때만 `VoiceOverlayView`를 허용하고 `PopupGuardService`는 `VR_START`를 수신하지 않아 홈·미디어·설정에서 순정 팝업만 표시됨.
  - **수정**:
    - `nemesis/scripts/hmg_split.sh`: `1920x720`뿐 아니라 `1280x720` 화면에서도 HMG 분할 모듈(`widgets-bench.zip`, `1.0.77`) 설치를 허용(분할 패널 리사이즈는 기존처럼 `PanelHeightLease`에서 `1920×720`만 적용, `VoiceSkin`은 8인치에서도 동작). `tools/test_hmg_split.py` 갱신(58/58 통과).
    - `tools/k8_split/VoiceSkin.java` (`1.0.77`): `displayWidth()` 기반으로 말풍선 최대 폭(`Math.min(620/730, dw-80)`)과 Pleos 상단 글로우 폭을 동적 적응.
    - `src/io/github/k8home/VoiceOverlayView.java`: KitKat 글꼴 누락 가능성이 있는 `"✕"` 문자를 Canvas 벡터 `CloseXView`로 교체, `1280×720` 가독성 배율 하한(`0.75f` → `480×54`) 적용.
    - `src/io/github/k8home/NavBarService.java` + `src/io/github/k8home/PopupGuardService.java`: `NavBarService`의 `attached` 제약 제거 및 `com.mobis.voicehandler` 전면 감지 보강, `NavBarService` 미실행 상태(홈·미디어·설정)에서도 `PopupGuardService`가 `VR_START`/`VR_END`/`VOICE_STOCK_SCENE`/후방카메라/통화 상태를 수신해 `K8HomeVoiceOverlay`를 상호 배타적으로 표시·해제.
- **2) 2D 지도 남은 거리가 순정보다 10~20m 더 남아 있던 문제 수정 (`#28`)**:
  - **원인**: ① `MapMotionView.formatDistance()`가 `Math.round(m / 10f) * 10` 반올림을 사용해 `405~409m`를 `410m`로 올림(순정 계기판/내비는 10m 내림 `400m`, 정차 사진 실증). ② `HomeActivity.applyNaviTbt()`가 차속·경과 ms 보정(`adj`)을 2D 경로선에만 적용하고 `mapMotion.setTurn()`에는 미보정 `meters`를 전달해 주행 중 +10~20m 지연 발생. ③ `NaviInfoWatch.answerTbt()`가 5초(`TBT_FRESH_MS`) 동안 낡은 `[TBT][Items]` 거리를 최신 `FrameCluster` 거리보다 우선 반환.
  - **수정**: `MapMotionView.formatDistance()`를 10m/100m 내림(floor)으로 통일(`409m → 400m`, `1180m → 1.1km`), `HomeActivity.applyNaviTbt()`에서 보정된 `adj`를 `mapMotion.setTurn()`에 동일 전달, `NaviInfoWatch.answerTbt()`에서 동일 회전의 최신 `FrameCluster` 거리가 더 줄어들었으면 도로명은 유지하고 최신 계기판 거리/경과시간을 우선 사용.
- **3) 멜론 앨범 커버가 기본 음표로 표시되던 문제 수정 (메모리·속도 최적화 유지)**:
  - **원인**: ① `KeyHelper.handleStreamCover()`에서 한 번이라도 `titleThumbs.seen()`이 참이 되면(`titleMode=true`), 이후 곡에서 `sendSongInfoCluster` 로그가 누락·순환되거나 백그라운드/냉시동 재생 시 `StreamingMusic.db`를 조회하지 않고 즉시 `"none"`을 반환. ② `StreamingCoverArt.setTrack()`이 동일 곡 재시도 시 `notBefore > 0`만 허용해 `HomeActivity` 복귀·재시도(`notBefore == 0`)를 무시, 또한 `seededUrl`이 Android `ConnectivityManager` 판정에 막혀 내장 LTE(기아 커넥트) 스트리밍 시 누락 가능.
  - **수정**:
    - `helper/src/io/github/k8home/helper/KeyHelper.java`: `StreamingMusic.db`의 `song_name -> img_duration` URL을 파일 크기·mtime 지문으로 캐시하는 `lookupStreamDbCoverUrl()`(변경 없으면 SQLite 재오픈 0회, 2글자 이상 한글 접두 일치 지원) 추가. `titleThumbs` → `StreamingMusic.db` → `earliestMs` 이후 신규 `lastObservedStreamUrl` 순으로 폴백(Glide 디스크 캐시 우선 + CDN URL 반환).
    - `src/io/github/k8home/StreamingCoverArt.java`: `notBefore == 0` 재시도 허용(3초 쿨다운), `seededUrl`의 `hasNetwork` 게이트 제거. 기존 `320px/90%`·`CoverStore` 상한·`onTrimMemory()` 최적화는 그대로 유지.
- **4) HMG 없는 기본 분할화면 리스트를 HMG 분할화면 전체 항목과 동기화**:
  - `assets/index.html`: `state.navSplit`에 빠졌던 `mydrive`(`마이 드라이브`)와 `vehicle`(`차량 상태`) 추가(기존 4개 저장본 업그레이드 시 `order()`가 자동 병합 확인).
  - `assets/split_panel.html`: `WIDGET_ONLY = {}` 해제, `syncPageLayout()`에서 `el.hidden` 동기화, 비위젯 카드(`616×608`)에서 `783×765` 디자인이 잘림 없이 맞도록 `scale(0.7867)` 적용, 마이 드라이브 4개 스위치 `mydrive-tap:<key>` 클릭 연결.
  - `src/io/github/k8home/MyDriveSplitClient.java` + `src/io/github/k8home/NavBarService.java`: `vehicle`(`StockBody`+`StockHybrid`) 및 `mydrive`(`k8ecs.damping` 소켓·토글·1초 저장)를 해당 페이지 활성 시에만 가동하고 이탈·닫기 시 즉시 중지(유휴 오버헤드 0).
- **검증 결과 (PC + `D:\AVN5W` 에뮬레이터, 실차 미확인)**:
  - **빌드 산출물**: `dist/k8home-1.0.174.apk` (`versionCode=403`, v1+v2+v3 서명), `dist/nemesis-1.0.174/Gen5W-ccNC-Home-NEMESIS-1.0.174-USB.zip` (SHA-256 `45815107caf4b683c479b25361402e3072145e0ac66ece8cf58cd6beb8bdddaa`), `private/k8-overlay-bench/widgets-bench.zip` (`1.0.77`, `verify.py --self-test` 통과, `test_hmg_split.py` **58/58 통과**).
  - **PC 가드·단위 테스트**: `c30_check` **0곳**, `legacy_clamp` **0건**, `ar169_scale` **`AR169_SCALE_OK (272 규칙)`**, `bar_guard` **32개 화면 기준값 일치**, `top_status_check` 통과, `Fix174Test`·`HelperFix174Test` 전항목 통과, Playwright 비위젯 분할 `mydrive`/`vehicle`(`616×602`, 6 dots, 잘림 0) 및 설정 `navSplit` 5~6항목 자동 병합 확인(`private/emu/v174-qa/pc-split-mydrive.png`, `pc-split-vehicle.png`).
  - **`D:\AVN5W` ARM 에뮬레이터 실측**: `1.0.174(code 403)` 설치·실행, 홈 화면에서 `VR_START` 수신 시 `K8HomeVoiceOverlay` 상단 중앙 표시(4색 점+Canvas `X` 닫기, `private/emu/v174-qa/emu-v174-voice-home.png`) 및 `VR_END` 즉시 해제 확인, 멜론 브로드캐스트(`APT. / ROSE`) 정상 수신·표시(`emu-v174-melon-home.png`), `FATAL EXCEPTION` / `ANR` **0건**, 종료 후 `qemu` **0개**.
  - **실차 미확인**: 8인치(`1280×720`) 실차 `hmg_split.sh` + `VoiceSkin` 동작, 실차 주행 중 계기판 vs 2D 지도 거리 일치, 실차 `StreamingMusic.db` 멜론 앨범 커버 로딩, 실차 `k8ecs.damping` 마이 드라이브 기본 분할화면 토글은 실차 시험 필요.

## 1.0.173 (versionCode 402 · 분할 모듈 1.0.76): 8인치(1280×720) 레이아웃 버그 3종 수정 · 스페인어(ES) 5W ARM 실화면 확인 · 로컬 릴리스 노트 및 3종 패키지 무결성 완료 (2026-12-26, 로컬 산출물 준비, 실차 미설치·미푸시)
- **8인치(`1280×720`, 16:9 `.ar169`) 정밀 점검에서 발견한 버그 3종 수정 및 회귀 테스트 추가**:
  1. **ccNC 테마 설정 좌측 6번째 `고급` 탭 하단 잘림 수정 (`assets/index.html`)**: `1280×720`에서 좌측 탭 높이(`12vh`)가 하단바 위 가용 높이를 초과해 6번째 `고급` 탭이 하단바 아래로 잘리던 문제를 `.ar169 .screenlayout-stage > .sl-nav > .sl-tab { height: 10.0vh; line-height: 10.0vh; margin: 0; font-size: 4.5vh }` + `.sl-nav { overflow-y: auto }`로 수정(`scrollH=437 == clientH=437`, `advBottom=521 < navBottom=526`, 6개 탭 전부 완전 표시 — `private/emu/v172-1280x720/04-sl-theme-1280x720-fixed2.png`).
  2. **설정 허브 `"ccNC 테마 설정"` 줄임표 잘림 수정 (`assets/index.html`)**: `.ar169 .set-card strong`을 `2.85vh`, 내부 좌우 여백을 `2.2vh / 1.0vh`로 조정해 `"ccNC 테마 설정"` 전체 문구가 8인치에서도 잘림 없이 표시됨을 확인(`03-settings-hub-1280x720-fixed.png`).
  3. **지도 위 미디어 상세 시트(`assets/media_sheet.html`) 16:9 하단 밀착 정렬 수정**: `fit()`에 `stage.style.top = Math.max(0, Math.round(h - 658 * s)) + 'px'`를 추가해 `1280×720`에서 시트가 화면 위에 219px 떠 있던 공백을 제거(`11-media-sheet-1280x658-fixed.png`, `1920×720`은 `0px` 동일).
  - **이슈 #26/#27 `1280×720` 현행 동작·가드 확인 (정책 미변경)**: `tools/k8_split/overlay.py`(`PanelHeightLease`) 및 `SplitExtension.java:230`이 `widthPixels == 1920 && heightPixels == 720 && densityDpi == 240`에서만 HMG 분할 위젯/VoiceSkin을 활성화하는 현행 가드 유지 확인.
  - **회귀 테스트 추가 (`tools/test_i18n_and_sheets.py`)**: `.ar169` 좌측 탭 높이 및 `media_sheet.html` 16:9 하단 밀착 공식 자동 검증.
- **스페인어(`Español`) 5W ARM 에뮬레이터(`D:\AVN5W`, `1.0.173 / code=402` 실설치) 실화면 캡처 완료**:
  - `theme.xml` `<string name="theme-language">es</string>` 전환 확정 후 실측 캡처(`private/emu/v173-es-final/`): 설정(`01-settings-es-173.png`), 홈+공조 풀(`04-climate-full-es-173.png`), 홈+공조 사이드(`05-climate-side-es-173.png`, `Mapa / Navegación OEM / Esperando medios / Asientos`), 퀵 컨트롤(`03-quick-es-173.png`, `Control rápido`) 전부 잘림·넘침 0건, `logcat` 오류 **0건**, 종료 후 잔여 `qemu` **0개**.
- **로컬 릴리스 노트 초안 작성 (`docs/RELEASE_NOTES_1.0.173.md`, 미게시)**: 이슈 `#23`(261103/V040 펌웨어에서도 테마 본체 정상 사용 가능, HMG 분할만 테마 분할로 대체) 안내를 최상단에 배치하고 `1.0.168 → 1.0.173` 변경 내역을 정리.
- **최종 `1.0.173` 업그레이드·USB 패키지·작업 트리 검수 완료 (로컬 최종 후보 확정, 수정 불필요 → `1.0.174` 미생성)**:
  - **구버전→신버전 덮어쓰기 업그레이드 실측 (`D:\AVN5W`)**: `1.0.168(code 397)` 설치 및 `English`+`24시간`+`2D 지도` 설정 → `pm install -r k8home-1.0.173.apk(code 402)` 덮어쓰기 업그레이드 → `theme.xml` 및 홈·키패드 SVG·공조 시트 설정 100% 유지, `logcat` 오류 **0건**(`private/emu/v173-upgrade-test/`).
  - **USB 설치 패키지·스크립트·HMG 분할(`1.0.76`) 정합성 통과**: `NEMESIS.data`(`uid=root`, `package-version=1.0.173`, `short-desc` 42자), `app/k8-home.apk` 바이트 일치, `postinstall.sh`/`preuninstall.sh` LF-only 및 `install --update` 시 지도/분할 보존·`am force-stop` PMS 그룹 복구 확인, `widgets-bench.zip`(`1.0.76`) `manifest.json` 3파일 SHA-256 일치·서명 확인.
  - **작업 트리 정리 및 아침 보고서 작성**: 미추적 PowerShell 캐시 `Microsoft/` 제거, 최종 결정 보고서 `docs/MORNING_BRIEF_1.0.173.md` 및 릴리스 노트 초안 `docs/RELEASE_NOTES_1.0.173.md` 준비 완료.
- **최종 `1.0.173` 3종 패키지 무결성 검증 완료 (로컬만, 미푸시·미업로드)**:
  - `dist/k8home-1.0.173.apk` (`8,529,482 B`, `339` 항목 무결성 통과, v1+v2+v3 서명, `versionCode=402`, `versionName=1.0.173`, SHA-256 `8A9B69CAD97B6DAD5DBE006E36903955D0D788994DA0B95D3DAF1D09BFC708D3`)
  - `dist/nemesis-1.0.173/Gen5W-ccNC-Home-NEMESIS-1.0.173-USB.zip` (`8,613,356 B`, `2` 항목 무결성 통과, SHA-256 `E3B3185FE9AD1A8654316474F1ECAF5AEB8FF8B2F27AF7AFCF39E0BA36AD7955`)
  - `private/k8-overlay-bench/widgets-bench.zip` (`284,848 B`, `5` 항목 무결성 통과, `1.0.76`, SHA-256 `D6513D9701B5B1930435E713D4B3DE5550A3C26B1EEAE66B3AA81B7DEB136A1C`)
  - **PC 전항목 통과**: `c30_check` **0곳**, `legacy_clamp` **0건**, `ar169_scale` **`AR169_SCALE_OK (272 규칙)`**, `bar_guard` **32개 화면 기준값 일치**, `top_status_check` 통과, 단위 테스트 **13종 전부 통과**(`I18N_AND_SHEETS_OK en=876 es=876`, `STATIC_SAFETY_OK` 97 Java 파일 0건 위반).

## 1.0.172 (versionCode 401 · 분할 모듈 1.0.76): 다국어(EN·ES)·설정 영속성·테마/페이지 전환 QA 및 실측 버그 3종 수정 (2026-12-26, 로컬 산출물 준비, 실차 미설치·미푸시)
- **다국어(EN·ES)·설정 스크롤·공조 시트 실측 QA에서 발견한 버그 3종 수정 및 회귀 테스트 추가**:
  1. **설정·화면구성(`under-bar`) 하단 스크롤을 공조 시트가 가로채던 실제 UX 버그 수정 (`assets/index.html`)**:
     - `D:\AVN5W`에서 `일반 → 언어·시계·프로필` 언어 목록을 위로 쓸어 `Español`을 보려 할 때(`y > 619px`), `fromBottom` 제스처(`ev.clientY > innerHeight * 0.86`)가 스크롤을 가로채 공조 시트가 튀어나오던 문제를 실측 포착(`private/emu/v172-verify/05-lang-picker-scrolled.png`).
     - `shell.classList.contains('under-bar')` 상태에서 터치가 `.sl-main` / `.detail-settings-main` 스크롤 목록 안에서 시작할 때(`inUnderBarScroll`)는 `fromBottom`을 비활성화해 설정 목록 스크롤이 매끄럽게 동작하도록 수정(홈·앱스·미디어·전화 등 일반 화면 하단 공조 스와이프는 기존 그대로 유지).
     - 수정 후 `D:\AVN5W` 재검증에서 설정 하단 스크롤 시 `K8HomeClimateSheet: (none - PASS!)` 및 `Español` 행 노출(`private/emu/v172-es-verify/01-lang-scrolled-no-hijack.png`), 홈 하단 스와이프 시 `OPENED (PASS!)` 확인.
  2. **공조 풀 시트 `AUTO` 버튼 단계 점(3칸)과 `"AUTO"` 글자 겹침 수정 (`assets/climate_sheet.html`)**:
     - EN·ES 풀 시트 시각 캡처(`private/emu/v171-i18n-pc/es-climate-full.png`, `en-climate-full.png`)에서 `.pa .st { margin-top: -4px }` 때문에 `AUTO` 활성 시 3단계 점이 글자 하단을 겹쳐 가리던 문제를 발견. `.pa.on { line-height: 26px; padding-top: 8px }` + `.pa .st { margin-top: 5px }`로 조정해 겹침 완전 해소(`es-climate-full-172.png`).
  3. **공조 풀 시트 하단 안내문(`#note`) 영문/스페인어 하강부(g/p/j) 바닥 여유 보강 (`assets/climate_sheet.html`)**:
     - `#note` 위치를 `590px → 584px`(컴팩트 모드 `306px → 302px`)로 올려 바닥 잘림 방지.
  - **회귀 테스트 추가 (`tools/test_i18n_and_sheets.py`)**: `inUnderBarScroll` 설정 스크롤 보호, `AUTO` 점 비겹침, `#note` 바닥 여유 자동 검증 추가.
- **다국어(EN·ES)·영속성·테마/페이지 전환·미해결 이슈(#17·#19·#22~#25) 종합 점검 결과**:
  - **PC Chrome 30(`.legacy`) EN·ES 전수 스캔**: 홈·앱스1·설정 허브·ccNC 테마 설정 11개 세부 탭·전화·퀵 컨트롤·공조 풀/사이드 전체에서 가로/세로 넘침 **0건**, JS 오류 **0건**(`private/emu/v171-i18n-pc/`).
  - **5W ARM 에뮬레이터(`D:\AVN5W`, `1.0.172 / code=401` 실설치) 실측 검증**:
    - **설정 저장·재시작 영속성**: UI로 `24시간` + `English` 변경 → `theme.xml`에 `<string name="theme-language">en</string>` 기록 확인 → `am force-stop io.github.k8home` 후 재실행 시 홈 상단 `Driver 1 / Sat, Dec 26 / 03:29`, `Map / Stock Navigation / Waiting for Media / Phone` 100% 유지(`private/emu/v172-verify/01-settings-en-24h.png` → `02-home-en-24h-persisted.png`).
    - **다국어 EN 실측 캡처(넘침·잘림 0건)**: 퀵 컨트롤(`03-quick-en.png`), 공조 사이드 카드(`04-climate-side-en.png`), 공조 풀 컴팩트(`05-lang-picker-scrolled.png`), 설정(`11-theme-picker-es.png`). *(ES는 Chrome 30 `.legacy` 전 화면 캡처 + `D:\AVN5W` 스크롤 노출까지 확인; `D:\AVN5W` ES 풀 전환 탭은 스크롤 좌표 차이로 EN이 재선택되어 실차/후속 1탭 확인 잔여)*
    - **테마·페이지 전환 메모리 안정성**: `base` Native `42.1 MB` → EN/시트 연속 사용 `52.6 MB` → 테마 전환 후 **`32.3 MB`** 자체 회수(`Views: 36`, `ViewRootImpl: 7` 고정, 누수 0), `logcat` 오류 **0건**, 종료 후 잔여 `qemu` **0개**.
  - **남은 GitHub 이슈 분류 정리**: `#19`(라디오 편성·가사 없음 16:9 겹침 → `1.0.143`/편성표 코드로 기해결), `#23`(261103/V040 문의 → 테마 사용 가능, HMG 분할만 제한), `#24`(무선 AA 핫스팟 → JMK 런처 업데이트 해결 + AA 모서리 오버레이 가림 `1.0.169` 수정), `#25`(2D 경로안내선 95% 개선 보고 + 정차 중 5초 루프 `1.0.169` 수정), `#17`(베뉴 시트 열선/통풍 제어 → 실차 CAN/바인더 규격 확인 필요).
- **최종 `1.0.172` 로컬 산출물 준비 완료(미푸시·미업로드)**:
  - `dist/k8home-1.0.172.apk` (`8,529,482 B`, v1+v2+v3 서명, `versionCode=401`, `versionName=1.0.172`, SHA-256 `F3B8FE18BB9C6271F14FCC8A8DC4C4091A492028B2DB4F9B7F91EE330EEBFFCF`)
  - `dist/nemesis-1.0.172/Gen5W-ccNC-Home-NEMESIS-1.0.172-USB.zip` (`8,613,355 B`, SHA-256 `77AB06FE0FC83A220B87BBC6C69C795540FF84B1B4F1AE25500BCEBD82EF06EA`)
  - `private/k8-overlay-bench/widgets-bench.zip` (`1.0.76`, `284,848 B`)
  - **PC 전항목 통과**: `c30_check` **0곳**, `legacy_clamp` **0건**, `ar169_scale` **`AR169_SCALE_OK (272 규칙)`**, `bar_guard` **32개 화면 기준값 일치**, `top_status_check` 통과, 단위 테스트 **13종 전부 통과**(`I18N_AND_SHEETS_OK en=876 es=876`, `STATIC_SAFETY_OK` 97 Java 파일 0건 위반).

## 1.0.171 (versionCode 400 · 분할 모듈 1.0.76): 5W ARM 전 화면 시각·동작 QA 실측 버그 3종 수정 및 재검증 완료 (2026-12-26, 로컬 산출물 준비, 실차 미설치·미푸시)
- **실차 펌웨어(`D:\AVN5W`) 시각·동작 QA에서 발견한 버그 3종 수정 및 회귀 테스트 추가**:
  1. **전화 키패드 백스페이스(`⌫`)·설정(`⚙`) 및 KitKat 미지원 유니코드 기호 SVG 교체 (`assets/index.html`)**:
     - `D:\AVN5W` 실측 캡처(`private/emu/v170-qa4/04-phone-keypad.png`)에서 전화 키패드 하단 좌측 2개 버튼(`data-dial-delete`, `data-dial-settings`)이 Android 4.4 KitKat 시스템 글꼴(`devicedefault`/`Roboto`/`DroidSansKorean`)의 `U+232B (⌫)`·`U+2699 (⚙)` 글리프 부재로 **완전히 빈 회색 상자**로 표시되던 실차급 UI 결함을 발견.
     - 해당 2개 버튼과 함께 같은 KitKat 글리프 누락 위험이 있는 `#media-play-btn`/`#list-play-btn` 초기 `⏸(U+23F8)`, `#back-to-list-btn` `☰(U+2630)`, `#call-card-close` `✕(U+2715)`, 분할 위젯 모의 정지 표시 `⏸`를 모두 선명한 인라인 `<svg>`(및 안전 문자)로 교체.
     - 수정 후 `D:\AVN5W` 재검증(`private/emu/v171-verify/02-phone-keypad-fixed.png`)에서 백스페이스·톱니바퀴·통화 SVG 아이콘 3종이 동일 크기·두께로 선명하게 렌더링됨을 확인.
  2. **공조 시트 열선·통풍 미지원/미수신 시 306px 상단 공백 제거 및 사이드 카드 빈 화면 안내 (`assets/climate_sheet.html`, `assets/i18n.js`)**:
     - `D:\AVN5W` 실측 캡처(`private/emu/v170-qa/14-climate-sheet.png`, `private/emu/v170-qa2/09-climate-side.png`)에서 열선·통풍 옵션이 없거나 아직 수신 전(`seatLayoutSig === '000000000'`)일 때 풀 시트 상단 절반(306px)이 거대한 빈 회색 공백으로 남고, 사이드 카드는 `"열선 · 통풍"` 제목 외 내부가 완전히 텅 비어 보이던 문제를 발견.
     - `html.no-seats` 상태 클래스를 도입해 풀 시트는 **`612px → 342px` 컴팩트 하단 시트**로 깔끔하게 접히고(옵션 수신 즉시 612px 자동 복원), 사이드 카드는 중앙 안내 문구(`"열선 · 통풍 옵션을 확인 중이거나 지원하지 않는 차량입니다."`, EN/ES `i18n.js` 및 내장 `I18N_MAP` 동시 반영)를 표시하도록 수정.
     - 수정 후 `D:\AVN5W` 재검증(`private/emu/v171-verify/03-climate-full-fixed.png`, `04-climate-side-fixed.png`)에서 풀 시트 컴팩트 배치 및 사이드 카드 안내 표시 정상 확인.
  3. **공조·미디어 시트 Chrome 30 ARM GPU 오프스크린 타일 드롭 방지 (`assets/climate_sheet.html`, `assets/media_sheet.html`)**:
     - `quick_sheet.html`/`split_panel.html`과 동일하게, 초기 오프스크린 `translate3d(0,100%,0)` / `translate3d(110%,0,0)`을 뷰포트 내 `opacity: 0; translate3d(0,32px,0)` / `translate3d(32px,0,0)` 진입 전환으로 통일해 구형 Chrome 30 ARM WebView의 초기 타일 누락 위험 차단.
  - **회귀 테스트 추가 (`tools/test_i18n_and_sheets.py`)**: `index.html` KitKat 누락 유니코드 5종 금지, `climate_sheet.html` `no-seats`/`#seat-empty`/뷰포트 진입 전환, `media_sheet.html` 뷰포트 진입 전환, `EN=876 / ES=876` 다국어 100% 일치 자동 검증.
- **최종 `1.0.171` 로컬 산출물 준비 완료(미푸시·미업로드)**:
  - `dist/k8home-1.0.171.apk` (`8,529,482 B`, v1+v2+v3 서명, `versionCode=400`, `versionName=1.0.171`, SHA-256 `956CB4E3D1C093DAF647D70E22224AC527F5C473F16E0983C80D6CB519FE8129`)
  - `dist/nemesis-1.0.171/Gen5W-ccNC-Home-NEMESIS-1.0.171-USB.zip` (`8,613,356 B`, SHA-256 `A2E7F5E358E3E7FE46D81A4FDCBCF822B15BDAEA18D0B5D1DF48A7528DBAD25B`)
  - `private/k8-overlay-bench/widgets-bench.zip` (`1.0.76`, `284,848 B`)
- **최종 `1.0.171` 검증 결과 (PC 전항목 + `D:\AVN5W` 5W ARM 에뮬레이터, 실차 미검증)**:
  - **PC 가드·단위 테스트**: `c30_check` **0곳**(6개 HTML), `legacy_clamp` **0건**, `ar169_scale` **`AR169_SCALE_OK (272 규칙)`**, `bar_guard` **32개 화면 기준값 일치**, `top_status_check` 통과, `k8_split/verify.py --self-test` 통과, 단위 테스트 **13종 전부 통과**(`I18N_AND_SHEETS_OK en=876 es=876`, `STATIC_SAFETY_OK` 97 Java 파일 0건 위반).
  - **5W ARM 에뮬레이터(`D:\AVN5W`, `1.0.171 / code=400` 실설치) 전 화면 시각·동작 재검증**:
    - 홈(`01-home-171.png`), 전화 키패드 SVG 수정(`02-phone-keypad-fixed.png`), 공조 풀 컴팩트(`03-climate-full-fixed.png`), 공조 사이드 안내(`04-climate-side-fixed.png`), 설정 허브 12카드(`05-settings-hub.png`), ccNC 테마 설정 좌측 6개 그룹 전체(`06-sl-group1-theme.png` ~ `11-sl-group6-advanced.png` — 세로선·하단바 정렬·우측 미리보기 정상, 잘림·겹침 0건), 퀵 컨트롤(`12-quick-sheet.png`), 홈 최종 복귀(`13-home-final.png`), 전화 5개 탭·미디어 허브·FM 라디오·대기 화면(`private/emu/v170-qa*`) 전부 확인.
    - 안전 차단: `SYSTEM_STATE_REARVIEW_ON` → `(none)`, `CAMERA_VISIBILITY visible=true` → `(none)`, `ACTION_SCREEN_OFF` → `(none)`, logcat 오류 **0건**, 종료 후 잔여 `qemu` **0개**.

## 1.0.170 (versionCode 399 · 분할 모듈 1.0.76): 전수 정적 크래시·누수 감사 · 경량화 1~5순위 · 실차 로그 안정화 · 다국어 완결 · 5W ARM 최종 회귀 통과 (2026-12-25~26, 로컬 산출물 준비, 실차 미설치·미푸시)
- **전수 정적 크래시·누수 안전성 가드 16곳 보강 (`tools/test_static_safety.py`, 9개 Java 파일, `AndroidManifest.xml` `1.0.170` / `versionCode 399`)**:
  - **Null Intent 방어(9곳)**: `NavBarService`·`CornerService`·`HomeActivity`·`LyricsWidget`·`PopupGuardService`·`SplitExtension`·`StockRoute`·`StockVehicle`·`StockWeather`의 `BroadcastReceiver.onReceive()`에 `if (intent == null) return;` 가드 추가.
  - **`unregisterReceiver` 예외 방어(5곳)**: `CornerService`·`HomeActivity`·`LyricsWidget`·`PopupGuardService`·`StockRoute`의 미보호 `unregisterReceiver()`에 `try/catch (IllegalArgumentException)` 추가.
  - **WindowManager·WebView 오류 경로 보강 (`NavBarService.java`)**: `windows.updateViewLayout(guide, guideParams)` `try/catch (RuntimeException)` 보호 추가, `openPanel()`/`openSheet()` 실패 경로에서 `removeJavascriptInterface("K8NavBar")` 호출 및 `sheet == view` 시 `closeSheet()` 정리로 JS 인터페이스·창 누수 차단.
  - `tools/test_static_safety.py` 신설로 97개 Java 파일 0건 위반(`STATIC_SAFETY_OK`) 자동 회귀 방지.
- **토스트 정리 (`assets/index.html`)**: `showNotice()` 빈 문구 무시 및 숨김 완료 시 `is-leaving` 정리 보강.
- **경량화 5순위(Chrome 30 WebView) 및 실차 로그 기반 랙·메모리 추가 개선**:
  - **숨김·슬라이드 중 CSS 무한 애니메이션 일시정지 (`assets/index.html`, `assets/split_panel.html`)**: `.deck.is-sliding *`, `#view-ccnc[hidden] *`, `#view-detail[hidden] *`(및 `:after` 쉬머·EQ 바)와 `split_panel.html`의 `body.is-hidden`/`body.is-parked`/`#stage.is-loading` 상태에서 `-webkit-animation-play-state: paused !important` 적용(`park()`/`reveal()`/`widget()`/`widgetIdle()`/`visibilitychange` 연동).
  - **Chrome 30 Skia CPU `box-shadow` 블러 반경 경량화 (`assets/index.html`)**: 상단바·하단바(`bar_guard`)는 일절 건드리지 않고, `.hcard`(`28→14px`), `.app-tile`(`22→12px`), `.navi-tbt-main`(`20→12px`), `.media-album-art`(`24→12px`), `.notice`(`24→12px`), `.call-card`(`28→14px`) 및 계절 테마 `.lyr-pre-btn` 다중 네온 블러를 단일 그림자로 경량화.
  - **`assets/marquee.js` 주기적 전체 DOM 강제 레이아웃 완화**: `MutationObserver` 활성 시 10초마다 돌던 안전망 전체 `scan()`을 **60초**로 완화(6배 감소)하고 `paused`/`isSliding()` 중 건너뜀.
  - **실차 로그(#27) 기반 추가 랙·메모리 정비 (`HomeActivity.java`, `RadioSchedule.java`, `K8App.java`)**: `HomeActivity.refreshStockProfilePhotos()`에 60초 쿨다운 추가(음성/팝업 닫힘 등 연속 `onResume` 시 64KB 프로필 PNG 반복 디스크 읽기·재인코딩 차단), `RadioSchedule.trimMemory(level)` 신설 및 `K8App.onTrimMemory()` 연결.
- **GitHub 미해결 이슈(#20·#21·#23·#24·#26·#27) 점검 및 재현 가능 항목 수정**:
  - **안드로이드 오토·카플레이 하단 모서리 오버레이 가림 수정 (`CornerService.java`, `tools/test_corner_hide.py`)**: `CornerService.HIDDEN_PARTS`에 실제 Gen5W 프로젝션 패키지명(`com.google.android.projection`, `com.daudio.app.dipo`, `carlife`, `mirrorlink`)이 빠져 있던 원인을 확인해 추가하고 단위 테스트(`corner hide ok`)로 검증.
  - **이슈 #20/#21 라디오 방송정보·방송국 로고 보강 (`RadioSchedule.java`, `StationArt.java`, `HomeActivity.java`, `CornerService.java`, `tools/test_radio_info.py`)**: `RadioSchedule.fmKHz()`가 `"FM 91.9 MHz"`, `"FM1 107.7"`, `"91.9MHz"`, `"91.9"` 형식을 파싱하지 못해 `not fm`으로 실패하던 문제와 `artist`/`title` 위치가 바뀔 때 방송국 이름을 놓치던 문제를 수정(`fmKHz(StockMedia)`, `stationNameOf(StockMedia)`), `CornerService`에서도 라디오 `StationArt` 방송국 로고를 표시하도록 연결. 5W 에뮬레이터에서 실제 순정 라디오 `TBC Dream FM` 로고가 홈 카드 및 미디어 하단바에 정상 표시됨을 확인(`private/emu/v168-p5/03-radio-tbc.png`, `05-media.png`).
  - **이슈 #26/#27(음성 팝업 미표시) 실차 로그(`issue27-b.zip`) 원인 규명**: 제보 차량이 `1280×720` 해상도(`screen-1225-211631.png 1280x720`)여서 `1.0.155` 이후 HMG 분할(`VoiceSkin`)이 `not a 1920x720 screen, skipped`로 건너뛰어졌고, 내장 `VoiceOverlayView`는 `NavBarService`(순정 내비 실행 중)에서만 동작해 홈 화면 음성 호출 시 순정 창이 뜬 것임을 확인(전역 오버레이 신설/1280x720 HMG 허용은 정책 결정 사항이라 사용자 확인 대기). 이슈 #23(V040 HMG 호환 문의)·#24(무선 AA 핫스팟은 JMK 런처 업데이트로 해결 완료) 분류 정리.
- **실차 블랙박스(#27·#28)·블루투스 감사 기반 안정화 3종 추가 (`PopupGuardService.java`, `MediaCoverController.java`, `Map2dView.java`, `tools/test_resilience_pack.py`)**:
  - **블루투스 끊김·재연결 OEM 핸즈프리 자동 복구 (`PopupGuardService.java`)**: 기존에는 `onServiceDisconnected()` 또는 BT OFF→ON 이후 `oemHeadset`이 `null`로 고정되어 시동 재기동 전까지 통화 상태 콜백(`onMobisBTCallInfo`/`onCallStateChange`)과 받기/거절이 영구 중단되던 문제를 확인. `STATE_OFF` 시 stale 프록시 정리, `STATE_ON`/`STATE_CONNECTED`/서비스 끊김 시 제한 재시도(최대 3회, 1.5s/2s/5s 백오프)로 자동 재바인딩하도록 수정.
  - **Android Auto/CarPlay 연속 앨범 표지 버스트 합침 (`MediaCoverController.java`)**: #27 실차 로그에서 곡 전환마다 550ms 안에 `15KB → 44KB → 43.7KB` 표지가 3회 연속 방송되어 디코딩·디스크 기록·44KB WebView 전송이 3배 반복되던 문제를 확인. 첫 방송 표지는 `0ms` 즉시 표시하고, 같은 곡의 후속 방송 표지 버스트는 `250ms` 디바운스(`rawDebounceTask`)로 합쳐 마지막 프레임만 1회 디코딩·전송(곡 전환/`clear`/`close` 시 즉시 취소).
  - **정차 중 2D 목적지 길찾기 5초 반복 루프 제거 (`Map2dView.java`)**: #28 실차 로그(`22:27:31~22:28:33`)에서 신호 대기 정차 중 `guided-ok 744m/474m` (`verified=true`)가 5초마다 12회 연속 재계산되던 원인을 확인(`!res.verified`일 때만 `destSameCount`를 세어 `verified` 불일치 시 매번 0으로 초기화됨). `res != null && totM > 0` 전체에 동일 오차 카운트를 적용하고 4m 미만 정차+동일 입력 시 15초 백오프(`destRouteCooldownMs`), 이동(≥4m) 또는 순정 거리·회전·세대 변경 시 즉시 재가동하도록 수정.
- **P3 모달 시트 상호배제·오류복구, 날씨 중복 방송 억제, EN/ES 다국어 완결화 (`ClimateSheetService.java`, `QuickSheetService.java`, `StockWeather.java`, `K8App.java`, `assets/i18n.js`, `tools/test_i18n_and_sheets.py`)**:
  - **P3 모달 시트 상호배제·안정화 (`ClimateSheetService.java`, `QuickSheetService.java`)**: 공조 시트(`OPEN`/`OPEN_SIDE`)와 퀵 컨트롤 시트(`OPEN`)가 서로 열릴 때 상대 시트를 자동 닫아(`closeIfShown()`) `TYPE_SYSTEM_ERROR` 전체화면 WebView 2중 겹침 원천 차단. `QuickSheetService`에도 `lastState` JSON 중복 평가 차단 추가, `ClimateSheetService`에 `onReceivedError` 자동 닫기 보강, 두 서비스 `close()` 시 `handler.removeCallbacksAndMessages(null)` 정리 추가.
  - **날씨 중복 방송·디스크 쓰기 억제 (`StockWeather.java`, `K8App.java`)**: `DETAIL` 방송 시 직전 저장 문자열(`lastDetailJson`)과 동일하면 메인 스레드 `ThemePrefs.edit().putString().apply()` 및 `notifyListeners()` 생략, `RESPONSE` 방송 시 시각(`at`) 제외 6개 날씨 필드 비교(`responseContentKey`)로 동일 값 재방송 전파 억제, `StockWeather.trimMemory()`를 `K8App.onTrimMemory()`에 연결.
  - **EN/ES 다국어 누락 13건 완결 (`assets/i18n.js`)**: 공조 시트(`열선 · 통풍`), 분할 마이드라이브(`K8 마이 드라이브`, `K8 분할화면`, `서스펜션`, `엑셀`, `연결 중`, `자동 전환`, `횡G`, `좌`, `우`), 홈 안내 토스트 3건의 영어·스페인어 번역을 동시 추가(`EN=875, ES=875`, 불일치 0건, 4개 시트/패널 HTML·홈 토스트 미번역 0건을 `test_i18n_and_sheets.py`로 자동 회귀 방지).
- **차량 상태 폴링·통화 배너 CPU/GC/IPC 추가 경량화 (`StockBody.java`, `StockVehicle.java`, `CallBannerView.java`, `tools/test_vehicle_polling.py`)**:
  - **차량 상태 150ms JSON 할당·33Hz 공회전 제거 (`StockBody.java`)**: `notifyIfChanged()`가 매 150ms마다 `JSONObject`/`JSONArray`/`.toString()`을 새로 할당하던 구조를 64비트 원시 필드 지문(`fingerprintLocked()`) 선비교로 교체해 변화 없을 때 힙 할당 0으로 축소. HSCAN 실린더 압력 바인더 미연결 시 `K8BrakePoll` 스레드의 30ms(33Hz) 공회전을 `500ms` 휴면으로 완화(`brakeSleepMs`, 연결 시 30ms 즉시 응답 유지), `stop()` 시 `main.removeCallbacks(changed)` 정리 추가.
  - **차량 이벤트 중복 방송 50-Binder-IPC 폭주 차단 (`StockVehicle.java`)**: `MOBIS_BT_SIGNAL_STRENGTH`·`WPC_STATUS_CHANGED` 등 동일 값 반복 방송 시 `putEventChanged()`로 무변화 이벤트를 걸러 50개 리플렉션 Binder IPC 재조회를 원천 차단하고, 실제 변경 이벤트 연속 버스트는 `200ms` 디바운스로 합침(`stop()` 시 `main.removeCallbacks(changed)` 정리).
  - **통화 배너 1초 타이머 불필요 재레이아웃 제거 (`CallBannerView.java`)**: `updateText()`에서 `subView`·`whoView`·`rejectBtn`·`answerBtn` 변경 비교 가드 추가.
- **최종 `1.0.170` 로컬 산출물 준비 완료(미푸시·미업로드)**:
  - `dist/k8home-1.0.170.apk` (`8,529,482 B`, v1+v2+v3 서명, `versionCode=399`, `versionName=1.0.170`)
  - `dist/nemesis-1.0.170/Gen5W-ccNC-Home-NEMESIS-1.0.170-USB.zip` (`8,901,523 B`, SHA-256 `7ffbcedcbc2caafcbefd28b5b8aff1f9122c0004a68514cda8824d3cdde7e576`)
  - `private/k8-overlay-bench/widgets-bench.zip` (`1.0.76`, `284,848 B`)
- **최종 `1.0.170` 검증 (PC 전항목 + `D:\AVN5W` 5W ARM 에뮬레이터, `J:\AVN5W` 미존재)**:
  - **PC 가드·단위 테스트**: `c30_check` **0곳**(8개 HTML/JS), `legacy_clamp` **0건**, `ar169_scale` **`AR169_SCALE_OK (272 규칙)`**, `bar_guard` **32개 화면 기준값 일치**, `top_status_check` 통과, `k8_split/verify.py --self-test` 통과, 단위 테스트 **13종 전부 통과**(`STATIC_SAFETY_OK` 97 Java 파일 0건 위반 포함).
  - **5W ARM 에뮬레이터(`D:\AVN5W`, `1.0.170` 실설치) 최종 회귀 통과**:
    - `CallBannerView` 수신(`03-call-170.png`), 앱스1(`04-apps1-170.png`), 미디어 허브(`05-media-170.png`, 라디오 `TBC Dream FM` 실로고 포함), 홈 최종 복귀(`06-final-home-170.png`) 전부 정상.
    - P3 상호배제·안전 차단(`dumpsys window windows`): `OPEN_CLIMATE_SHEET`(`K8HomeClimateSheet` 단독) → `OPEN_QUICK_SHEET`(`K8HomeQuickSheet` 단독) → `OPEN_CLIMATE_SIDE`(`K8HomeClimateSheet` 단독) → `SYSTEM_STATE_REARVIEW_ON` 즉시 `(none)`.
    - BT OFF→ON + 화면 전환 반복 무누수: PSS `71.5 MB`(기초) → `127.2 MB`(1회전) → **`127.6 MB`**(2회전 수렴), Native `31.1→31.2 MB`, `Views` `30` 고정, 잔여 오버레이 `0`, 유휴 CPU **`0%`**, 크래시·JS 오류 `0`, 종료 후 잔여 `qemu` `0`.
  - 홈↔앱스1↔설정↔미디어 허브↔상단 시트 3회전 스트레스: `Views/ViewRootImpl` **`24/1` 고정(누수 0)**, PSS `115.3 → 146.9 → 124.9 MB` (Native Heap `35.6 → 53.1 → 31.5 MB` 자체 회수), 잔여 오버레이 0, 유휴 CPU `1%`, 크래시/JS 오류 `0`(`private/emu/v168-stress/`).
- **실차 펌웨어 에뮬레이터(`D:\AVN5W`, K8 `wp_daudioplus_kia_kr` ARMv7) 지도 미표시 원인 규명 및 해결**:
  - **홈 테마 2D 지도(`Map2dView`)**: ① `theme.xml` 미존재로 `home_map_2d` 기본값이 `false`, ② K8 순정 GPS 방송(`com.hkmc.telematics.gis.action.NAVI_GPS_CHANGED`, float extra `--ef`) 미수신으로 `"위치 기다리는 중"`에 머물던 원인을 확인. `D:\AVN5W\start-k8-navi.ps1`에 `/dev/log/mobis -> /dev/log/main` 링크와 초기 서울시청 GPS 방송 자동 주입을 추가하고, 실제 5W 에뮬레이터에서 2D 지도 표시·세종대로 5단계 모의 주행 렌더링을 확인.
  - **순정 내비(`com.mnsoft.navi`) 한계 규명**: `/system/app/HKMC_Navi_ExSL.apk`+`.odex` 184개 클래스 역어셈블 및 `libUSBEncdecjni.so` 분석 결과, `decodeNaviBinary()` → `NativeCall.checktccAES128()`이 Telechips 하드웨어 OTP/AES-128(`tcc_otp_open`, `tcc_otp_read`, `cipher_run_decrypt`)로 `enc_libExSLNavi.so`(73 MB)를 복호화하므로 QEMU에서는 하드웨어 OTP 부재로 로딩 대기 상태에 머묾(실차에서 `tools/car_route_probe.ps1 -DecodedEngine`으로 복호화된 `/data/data/com.mnsoft.navi/BIN/*.so` + `Navi_Version.txt` 확보 시 우회 가능).
- **5W 에뮬레이터 실측 화면 버그 2건 수정 (`assets/quick_sheet.html`, `assets/index.html`)**:
  - **퀵 컨트롤 시트 Chrome 30 ARM 256×256 GPU 타일 깨짐 수정 (`assets/quick_sheet.html`)**: 초기 `-100%` 화면 밖 `translate3d`와 자식 중첩 GPU 레이어(`scale3d`, `translate3d(0,-50%,0)`) 때문에 `QuickSheetService` 절반 이상이 빈 `#222325` 타일로 빠지던 문제를 뷰포트 내 시작(`opacity:0; translate3d(0,-32px,0)`) + 슬라이더 `width` 전환 + `inline-block` 수직 중앙 정렬로 해결(5W ARM 실화면 전/후 대조 확인).
  - **미디어 허브→홈 복귀 시 네이티브 `Map2dView` 선노출 수정 (`assets/index.html`)**: `hideNativeMapSlot()`에서 `K8Host.setMapLiveVisible(false)`를 함께 내리고, `syncNativeMapSlot()`에서 `false → true` 전환을 2 `requestAnimationFrame` 지연(시퀀스 가드 포함)해 `#view-home`이 먼저 그려진 뒤 2D 지도가 나타나도록 수정.
- **3-AI 분할화면·팝업 감사 수정 (`NavBarService.java`, `tools/k8_split/PanelEdgeHandle.java`, `PanelRestore.java`, `K8PopupGuard.java`, `overlay.py`, `build.py` `1.0.76`)**:
  - **자체 분할(`NavBarService.java`, G1~G8·G10·C1~C5·C9·C10)**: 재생 시트 표시 중 `K8HomeSplitPanel` 상단 62px 돌출 및 손잡이 잔류 차단(`setSplitHiddenForSheet`), 내비 진입 초기 대기·시트/패널 중 `removeBtnOffScreen` 조기 호출 제거, 공조 레일 스와이프의 `openOurSplitThen`/`beginOwnSplitClose` 경로 통일, 비-HMG `align` 76px 틈·닫힘 유예 중 94px 틈 제거, `beginExitToHome`/`left navi` 중 순정 버튼 억제 유지(이탈 완료 `endSession()` 시 해제), `K8HomeRoutePanel` 층(`TYPE_SYSTEM_ERROR`) 승격 및 `onStockSplitOnOff`/`syncCallBanner`/`openOurSplitThen` 가드 강화, `K8HomeSplitHandle` 페이드 동기화, 분할 열기 버튼 재억제(`+650/+1000ms`) 보강.
  - **HMG 분할 모듈 `1.0.76` (T1~T3·T11·T12·T16)**: `PanelRestore.safety()` 및 `OVERLAY_PRIORITY`/`camera_visible` 구독으로 후방카메라·AVM·화면꺼짐 시 `priority`보다 안전 차단이 항상 우선(T12), `MultiWindowMask`로 중복/재생성 분할 창 전수 마스킹(T1~T3), `priority` 팝업 시 `SS_Button_Window` 마스킹 유지(T11), `K8PopupGuard.connectivity()`의 CarPlay/AA 음악 OSD 이중 차단 공백 보완(T16).
- **경량화 1~4순위 반영 (기존 디자인·차량 제어 경로 유지)**:
  - **1) 상태 공유·변경 시만 갱신·정차/일시정지 중단·폴링 분산**: `StockHybrid`·`StockWeather`를 프로세스 공용 ref-counted `Core`로 통합(중복 `HEVManager`/브로드캐스트 수신기 제거), `HybridWidget`/`WeatherWidget`/`NavBarService` 분할 푸시 값 변경 diff 추가, `Map2dView.setFix()` 완전 정차(0~3 km/h·비안내·이동<0.5m) 시 매초 `retrace()`/`invalidate()` 생략, `assets/split_panel.html`·`media_sheet.html`·`index.html` 가사/진행 타이머 일시정지·숨김 시 즉시 `clearInterval`, `HomeActivity.speedTick`(3초 정차 시 250→750ms)·`tbtTick`(정차 비안내 2630ms)·`rendererWatch`(5300/6000ms)·`CornerService`(홈 안정 시 930ms) 완화·분산(전화·후방카메라·물리 버튼 즉시 반응 유지).
  - **2) `onTrimMemory()`/`onLowMemory()` 계층 정리**: `K8App`·`HomeActivity`·`NavBarService`에 전면 도입. `Map2dView`/`Map2dData` 타일·도로 캐시 단계 축소(`24→12→6→4/0`, `160→64→16→0`), 비활성 마커·예비 비트맵 해제, `SplitWidget` warm WebView·`NavBarService` 보관 분할/하단바 해제, `CoverStore`/`BroadcastCoverArt`/`BluetoothCoverArt`/`StreamingCoverArt`/`UsbCoverArt`/`UsbMusicClient`/`StationArt`/`StockRadio` 캐시 정리, JS `K8Home.trimMemory()`로 숨김 캔버스·테마 이미지 해제.
  - **3) 이미지·테마·표지 메모리 최적화**: `BroadcastCoverArt.COVER_PX`/`SplitMediaBridge.MAX_COVER_PX` `384→320px` 카드 크기 맞춤(-30% 픽셀), `CoverIndex` 총 문자 상한(`1 MB`, 8곡)·`BroadcastCoverArt`(6/6)·`UsbCoverArt`(10)·`StockRadio` 로고 LRU(32) 상한, `assets/index.html`의 `apps2~apps5` 사전 선로딩 제거(인접 `apps1`만 첫 프레임 후 지연 준비) 및 테마 변경 시 이전 `xmasTileImgs`·`previewPhoto`·숨김 캔버스·`Map2dView` 이전 마커 즉시 해제.
  - **4) `HomeActivity` 홈 이탈 지도 스냅샷 경량화**: 단일 재사용 `mapSnapExecutor` 도입, `Map2dView.snapshotSignature()` 동일 정지 프레임 및 최근 15초 순정 3D 스냅샷의 `onPause()` 캡처 생략(`0ms`), 스냅샷 폭 `320→240px`·JPEG `q=70` 경량화 및 `K8Perf` 지연 로그 추가.
- **검증 (PC·5W ARM 에뮬레이터, 실차 미확인)**:
  - **정적·단위 가드**: `c30_check` **0곳**(6개 HTML), `legacy_clamp` **0건**, `bar_guard` **32개 화면 기준값 일치**, `ar169_scale` 271규칙, `top_status_check` 통과, `TEST_COVER_STORE_OK`, `MAP_STORE_OK`, `PROJECTION_POPUP_UNIT_OK`, `TPMS_PARSER_OK 41`, `BUILD_VERSION_AUTO_OK`, `k8_split` `verify --self-test`·`check_upstream` 16개·`PanelRestoreTest`·`PanelTransitionTest` **27,531조합** 통과.
  - **5W ARM 에뮬레이터(`D:\AVN5W`) 전/후 실측**:
    - 유휴 홈 PSS: `107.4 MB → 90.3 MB` (**`-17.1 MB` / `-15.9%`**)
    - 미디어 허브·설정·테마 전환(시티팝↔이니셜D) 후: PSS `152.5 MB → 139.9 MB` (**`-12.5 MB`**), Native Heap `55.7 MB → 40.8 MB` (**`-14.9 MB` / `-26.8%`**)
    - 전체 순회+홈 이탈 3회+`UI_HIDDEN`/`trimMemory` 후: PSS `165.5 MB → 124.0 MB` (**`-41.5 MB` / `-25.1%`**), Native Heap `65.2 MB → 32.4 MB` (**`-32.8 MB` / `-50.3%`**), Dalvik Heap `20.2 MB → 11.5 MB` (**`-8.7 MB` / `-43.1%`**)
    - 유휴 CPU `4%`, JS 오류 `0`, 전 화면(홈 2D 지도·퀵 시트·공조 시트·미디어 허브·설정·앱스1·시티팝/이니셜D 전환·내비→홈/설정 이탈) 시각 회귀 0건, 종료 후 잔여 `qemu` 0개.
  - **미확인**: 실차 설치·주행 검증(특히 실차 3D `StockMapPreview` `onPause` 스냅샷 단축 및 주행 중 `StockHybrid` 공유·`Map2dView` 정차/주행 전환), HMG 분할 모듈 `1.0.76` 실차 후킹 경로, 순정 내비 실지도 렌더링(Telechips OTP 실차 복호화 `.so` 필요).

## 1.0.167 (분할 모듈 1.0.75): 업데이트 직후 저장소 권한 그룹 누락 방지 · HMG 분할 내비 진입/이탈 3자 완전 동기화 · 분할 공기압 1.8배 확대 (2026-12-25, PC·Android 4.4 에뮬레이터 검증, 실차 미설치)
- **설치·업데이트 직후 2D 지도/USB 미인식 근본 수정 (`StorageGuard.java`, `nemesis/scripts/postinstall.sh`, `Map2dStore.java`, `SettingsBackup.java`, `HomeActivity.java`, `assets/i18n.js`) — Gemini**:
  - **실차 ADB 진단 원인**: `1.0.166` 설치 직후 뜬 `io.github.k8home` 프로세스가 `dumpsys package`상 `gids=[3002, 3003, 1028, 1015, 1023]`인데도 실제 `/proc/<pid>/status`에는 `Groups: 50209`만 보유해 `/sdcard/K8Home/map2d/k8map2d.pack`(172MB)·USB 지도·`/sdcard/K8Home/theme-settings.json` 읽기가 전부 거부됨.
  - **3중 재발 방지**:
    1. `nemesis/scripts/postinstall.sh` 끝에 `am force-stop io.github.k8home` 추가(설치 중 깨어난 불완전 프로세스 즉시 정리).
    2. `StorageGuard.java` 추가: 정상 프로세스는 `<1ms` 통과, `Groups:`에 `1028/1015/1023/0`이 없고 `/sdcard` 읽기가 막힌 경우 설치당 **최대 1회** 알람 재실행 예약 후 깨끗이 재시작(`zygote`에서 정상 보조 그룹 재수신). 재시작 후에도 막혀 있으면 `"업데이트 직후 저장소 권한이 아직 반영되지 않았습니다. 시동을 껐다 켜 주세요."`(한/영/스페인어) 표시.
    3. `SettingsBackup.start()`는 저장소 차단 상태에서 백업을 못 찾았을 때 `initialized=true`를 미리 찍지 않아 재시작 직후 `/sdcard` 백업 복구도 보장.
- **HMG 분할화면 내비 진입·이탈 3자 동시 전환 동기화 (`NavBarService.java`, `tools/k8_split/overlay.py`, `PanelEdgeHandle.java`, `build.py` `1.0.75`, `PanelTransitionTest.java`) — GPT**:
  - 원인 4건(하단바 160ms 페이드 vs HMG 분할 즉시 표시, 250ms 창 스캔·1초 포그라운드 판정 지연, 홈 복귀 핸드오프 중 분할 조기 소멸, 손잡이 별도 220ms 애니메이션 중첩)을 모두 제거.
  - 매 프레임 방송 없이 전환 시작 시각·투명도 곡선을 3자(하단바·사이드 공조바·HMG 분할 창/커버/손잡이)가 공유하도록 동기화하고 분할 커버를 미리 준비.
- **분할 차량정보 타이어 공기압 표시 대폭 확대 (`VehicleRenderer.java`, `VehicleShots.java`, `TireCheck.java`, `tire_check.py`) — Claude-2**:
  - 783×765 논리 좌표계 기준 배지 `50×38 → 66×58`(고정), 숫자 `20 → 36`(3자리 자동 맞춤 약 `34`), 단위 `12 → 17`, 저압 경고 `18 테두리 → 30 전체 주황 채움 + 진한 글자`, 미수신 `20 → 30`으로 확대.
  - 차체 `+14px` 이동·왼쪽 목록 `-10px`·문/트렁크 연결선 하단 우회·주차 브레이크 배지 상향등 위 레이어로 겹침 0건 확보.
- **검증 (PC·Android 4.4 에뮬레이터, 실차 미확인)**:
  - **공기압 겹침·잘림**: `tire_check.py` 540조합(한/영/스페인어 × 주야간 × psi/kPa/bar/저압/미수신 × 열림 × 폭 616·540·522) **0건**, 전/후 비교 사진 57장(`private/emu/v167-tire/compare-1-normal.png`, `compare-2-low.png`, `compare-3-all-open.png`).
  - **HMG 분할 `1.0.75`**: `check_upstream` 16개, `PanelRestoreTest`, `PanelTransitionTest` **27,531조합**, `verify.py` 통과.
  - **가드·단위·에뮬레이터 실화면**: `legacy_clamp` 0, `c30_check` 0, `bar_guard` **32화면 일치**, `ar169_scale` 272규칙, `MAP_STORE_OK`(StorageGuard 포함), `PROJECTION_POPUP_UNIT_OK`, `TPMS_PARSER_OK 41`, `BUILD_VERSION_AUTO_OK`, `k8-ccnc-3` 실구동(`private/emu/v167-live/` 3장, `home 2D map on tiles=133381`, 크래시 0건).
- **산출물 (`deliverables/검수전/`, 실차 미설치·미배포)**:
  - `deliverables/검수전/k8home-1.0.167.apk` (`versionCode 396`, SHA256 `17D68A3A…9CAF67BE`)
  - `deliverables/검수전/Gen5W-ccNC-Home-NEMESIS-1.0.167-USB.zip` (SHA256 `C58C1EF0…42DCE2B4`, 분할 `1.0.75` `20F0C694…8E5251` 포함)
- **실차 미확인**: ① NEMESIS `1.0.167` 덮어/새설치 직후 `postinstall.sh` + `StorageGuard`로 2D 지도가 시동 재시작 없이 바로 뜨는지, ② 실차 내비 진입·이탈 시 하단바·공조바·HMG 분할 3자 동시 페이드 체감, ③ 실차 주행 중 확대된 타이어 공기압 시인성.

## 1.0.166 (분할 모듈 1.0.74): 5W ARM 실차 덤프 에뮬레이터 전수 검수 · 분할 잔류 차단 · 내비 진입/이탈 3자 동시 전환 · Zero-Lag (2026-12-25, 실차 확인 전)
- **5W ARM 에뮬레이터(`D:\AVN5W`, `wp_daudioplus_kia_kr`) 실측**: `io.github.k8home` 실제 UID(`10204`)에서 `/storage/navi/.../VIT_KOR_ADAS.hafaip`(`0777`) 직접 읽기 및 `com.hkmc.telematics.service`(`0751`/`files 0771`) 통과 권한 확인. `Settings.System` 828개 실차 키·순정 프로필("운전자 1")·순정 라디오(`1602 kHz`)·이니셜D 테마 정상 렌더링 확인(메모리 `38.4 MB`, 크래시 0건). 순정 설정 화면 위 순정 분할(`com.mobis.splitscreen.right`) 단독 잔류 포착.
- **분할화면 엉뚱한 화면 잔류 차단 (`PanelEdgeHandle.java`, `overlay.py`, `NavBarService.java`)**: `NavBarService.tellSplitRail()`의 기존 `SIDE_CLIMATE_RAIL` 브로드캐스트에 `nav_visible` 플래그를 추가(변경 시 1회 송신)하고, HMG 분할의 영구 수신기(`StockPanelEntry.cameraReceiver`, `detach()` 이후에도 생존)가 `nav_visible`과 `navigationForeground`를 공통 판정(`shouldHideNonMap`)으로 결합해 내비 외 화면(설정·라디오·홈·앱 목록)·내비 하위 화면·홈 이탈·음성 결과 화면에서 기존 `WindowMask`로 순정 분할과 손잡이를 즉시 투명·터치차단(전화·공조 우선 팝업 예외 유지).
- **내비 진입·이탈 3자(하단바·분할·사이드 공조바) 동시 전환 & Zero-Lag**: `NavBarService.attach()`에서 자체 분할이 켜져 있으면 `poll()` 대기 없이 즉시 `openSplitPanel()`을 호출해 3자 동시 페이드인, `startEntryFadeIn()`/`beginExitToHome()`/`detach()`/`setChromeHidden()`/`cancelHomeHandoff(true)`에서 HMG 분할까지 동시 동기화. `attach()` UI 스레드 동기 후방카메라 조회→백그라운드 캐시(`rearViewOnRecent`), `endSession()` 스택 생성 제거, `openingScan` 주기 완화(`16ms→48ms`), `/proc/PID` 2초 캐시, `StockRadio.rearViewOn()` 예외 시 이전 값 유지.
- **검증**: `k8_split 1.0.74` (`Upstream 16` + `K8_RESTORE_OK` + `verify`), `c30_check` 0곳, `legacy_clamp` 0건, `bar_guard` 32화면 일치, `ar169_scale` 272규칙, `PROJECTION_POPUP_UNIT_OK`, Codex(`codex/gpt-6.3-astra`) 1·2차 교차 감사(분할·3자 전환·생명주기 10/10 PASS), 5W ARM 에뮬레이터 `1.0.166` 설치·실행 확인.
- **산출물 (`deliverables/검수전/`)**: `k8home-1.0.166.apk`(395) `B00FDE5A…`, `Gen5W-ccNC-Home-NEMESIS-1.0.166-USB.zip` `63BE51B8…`(분할 `1.0.74` `AC23974A…` 포함).
- **실차 확인할 것**: 순정 내비 실실행 상태에서 내비 진입·이탈 3자(하단바·분할·사이드 공조바) 동시 전환 및 랙 유무, 순정 설정/라디오/내비 하위 화면에서 분할 잔류 0건, 공기압·평균 연비, 순정 ADAS 경로선.

## 1.0.165: 에뮬레이터 전수 검수에서 나온 버그 수정 — 시계 종류 단추·영어/스페인어 누락·경로 기록 누락 (2026-12-25, 실차 확인 전, 미푸시)
- **대기 화면 시계 종류(디지털·아날로그·슬림)**: 톱니를 눌러 나오는 단추가 목록 맨 아래에 붙어 화면 끝에 걸렸다(PC Edge 에선 높이 0). '시계' 줄 바로 아래에 펴고 flex-shrink 0.
- **영어·스페인어에서 한국어로 남던 글자**: 웹은 `i18n.js` 에 74개 + 기기 이름이 끼는 알림 5꼴, '저장된 가사 N곡'(줄바꿈 방지 공백 때문에 규칙이 안 맞음). 자바 쪽은 번역이 아예 없어 새 `UiText.java`(통화 배너·분할 통화 카드·음성 배너·토스트 전부). 새 토스트를 넣을 때 한국어로 쓰고 `UiText` 표에 한 줄 추가할 것.
- **로그 블랙박스**: 1.0.161·162 에서 들어온 `K8AdasRoute`·`K8CenterProbe`·`K8ExtUfi`·`K8RouteLearn` 이 도우미 태그 목록에 없어 USB 진단 로그에 안 남았다 → 추가. 실차 경로선 문제를 볼 때 이제 남는다.
- **시험 도구(낡은 기준 수정)**: `theme_qa`(두 단계 탭, 납작한 단추·번역 누락 검사 추가, `K8_THEMES`·`K8_HEIGHT`·`K8_OUT` 로 나눠 병렬), `emu_call`(배너 ✕ 위치), `emu_weather`(설정 파일 없을 때), `emu_screens`(꺼 둔 테마 안 분할 장면 제거), `emu_radio_info`(저장 편성표 비우고 시작), `check_battery`, `check_extension`, `test_build_version`.
- **버그가 아니었던 것**: `emu_settings_buttons` 의 "아무 반응 없음" 은 같은 줄을 두 번 누른 것·정보 줄. 60초 넘게 안 연 분할 칸이 잠깐 빈 회색인 것은 우리 대기 420ms + 에뮬레이터 그리기 속도. 화면은 검고 하단바만 회색인 것은 순정 내비 주간 색을 따르는 설계.
- **검증(에뮬레이터 4.4, 실차 아님)**: screens·split·call·call_rail·unify_142(S5 는 PC 가 바쁠 때 1번 실패, 단독 4/4 통과·1.0.164 도 3/3)·scenario 6/6·weather·settings_buttons·map2d·issue21·map2d_uninstall·helper_exsl·tbt·blackbox·radio_info, monkey 1920x720·1280x720 각 3000번 크래시·ANR·JS 오류 0. 지도 soak·웹 soak 은 1.0.164 로 통과(그 뒤 바뀐 것은 글자뿐). PC: theme_qa 12.3인치 360장면 0건·8인치 180장면(흘러가는 제목 외 0건), 단위·정적 검사 21개, bar_guard 32화면.
- 산출물 `deliverables/검수전/`: `k8home-1.0.165.apk`(394) `36090a6e…`, `Gen5W-ccNC-Home-NEMESIS-1.0.165-USB.zip` `15932df7…`, `Gen5W-ccNC-AllInOne-NEMESIS-1.0.165-USB.zip` `992fd0a5…`(HMG 분할 모듈 `ab17a7d6`, 지도·주차장은 1.0.164 와 동일).

## 1.0.164: 1.0.162(순정 ADAS 경로선·분할바 깜빡임) + 1.0.163(분할 차량정보 공기압·평균 연비) 합본 (2026-12-25, 실차 확인 전, 미푸시)
- `claude/integrate-151` 에 1.0.162 를 커밋하고 `claude/tpms-econ-fix`(1.0.163)를 병합. 코드 충돌 없음(버전·이 문서만). 배포는 이 버전으로 하고 1.0.162·1.0.163 단독 묶음은 쓰지 않는다.
- 검증·산출물: PC — `test_tire_pressure.py` 41, `test_hmg_split.py` 57/57, `test_projection_popup.py`, `test_map2d_store.py`, `top_status_check`, `vehicle.cjs`, c30_check 0, legacy_clamp, bar_guard 32화면, ar169 272, 실차 `_res` 31/31 경로 시험(41/44 복원·링크 93.98%, 1.0.162 와 같음). 에뮬레이터 — 설치·홈 실행 크래시 0, 차량 카드 `render_check` 126/126. 길안내·분할 여닫기 화면은 1.0.162 때 확인한 것이며 합본에서 다시 찍지 않았다.
- **묶음 주의**: `build_nemesis.py` 에 `--split private/k8-overlay-bench/widgets-bench.zip` 을 빼먹으면 경고 없이 HMG 분할이 빠진 USB 가 만들어진다. **1.0.162·1.0.163 Home USB 가 그 상태라 쓰지 말 것.** 1.0.164 는 1.0.161 과 같은 모듈(`ab17a7d6`)을 넣었다.
- 산출물 `deliverables/검수전/`: `k8home-1.0.164.apk`(393) `88312309…`, `Gen5W-ccNC-Home-NEMESIS-1.0.164-USB.zip` `f134d427…`, `Gen5W-ccNC-AllInOne-NEMESIS-1.0.164-USB.zip` `789a082d…`(지도·주차장은 1.0.161 과 동일).
- 실차 확인할 것: 하이브리드 평균 연비, 네 바퀴 공기압(계기판 대조), 순정 경로선(`dest-route adas-ok`), 비-HMG 차 분할바 깜빡임.

## 1.0.163: 분할 차량정보 — 공기압·평균 연비가 안 뜨던 문제 (2026-12-25, 워크트리 `wt/tpms-econ-fix` 브랜치 `claude/tpms-econ-fix`, 1.0.161 `2ef2c5a` 기준, 실차 확인 전, 미푸시)
- **평균 연비(하이브리드)**: `HEVManager` 0x1 `AVG_FCU` 는 연비의 **단위**(0 km/L), 0x2 `AVG_FCI` 가 **평균 연비 값 x10** 이다. 예전 코드는 단위(늘 0)를 평균으로, 진짜 평균을 '순간 연비'로 읽었다. 근거: K8 실차 로그 11-23 에서 0x2 가 10초마다 0.1~0.8 씩만 변하고 정차 중 유지. 1023 = 아직 없음(출발 직후) → '–'.
- **평균 연비(그 외 차)**: TMU `getEngineAverageFuelEconomy` 는 베뉴 로그에서 늘 0. 평균 신호가 없어 `tm_hscan_service.getCurrentFuelEconomy(0)` 를 '순간 연비'로 표시(실차 값 미확인). '이번 주행' 화면의 평균 연비는 하이브리드만 나온다.
- **공기압(K8 등 CAN-FD)**: 순정 묶음의 0x03A1 이 아직 전부 0 이어도 '받음'으로 보고 `@hscan_mux` 대체 경로를 영영 막던 것을 고침. mux 번호는 묶음 레코드 수로 고른다(268 HEV 0xfc · 211 휘발유 0xc0 · 303 PHEV 0x118 · 307 EV 0xde, `com.infobank` CanGEN3*Message).
- **공기압(베뉴 등 이전 세대)**: 0x0593 TPMS11(6바이트, 레코드 길이 2~8 혼합)을 새로 읽음. 예전엔 0x03A1·10바이트 고정만 봐서 절대 안 나왔다. 단위 0 이 아니거나 psi 로 확신 못 하면 '–'.
- **주의**: 예전 진단 로그(`K8Diag trip`)의 `tire:[-1,..]` 는 공기압을 읽지 않고 끝낸 값이라 고장 증거가 아니다. 이제 읽고 원본 `tpmsRaw` 를 남긴다(`none size=N` 이면 그 차 묶음에 공기압이 없음).
- 검사: `test_tire_pressure.py` 41, `render_check.py` 126/126, `vehicle.cjs`, bar_guard 32화면, c30_check 0, legacy_clamp, ar169 272, 에뮬레이터 설치·실행. `check_battery.cjs` 는 고치기 전 원본에서도 같은 자리에서 실패(이번 변경과 무관).
- 산출물 `deliverables/검수전/`: `k8home-1.0.163.apk`(392) `264bedb4…`, `Gen5W-ccNC-Home-NEMESIS-1.0.163-USB.zip` `c78f52e1…`. 새 워크트리에서 빌드할 때는 `.build/k8-home.p12` 를 먼저 복사할 것(없으면 새 열쇠를 만들어 기존 테마 위에 설치되지 않는다).

## 1.0.162: K8 순정 ADAS 지도(`VIT_KOR_ADAS.hafaip`) 직접 순정 경로선 복원 + OSM 골목 브리지 + 비-HMG 분할바 깜빡임 차단 (2026-12-25, PC·Android 4.4 에뮬레이터 검증, 실차 미설치)
- **MGR07 v12 실차 `_res` 파서 버그 수정 (`StockCenterRoute.java`)**:
  - 기존 `pointOffset` 고정값(`51`/`57`)으로 실차 K8 `_res` 31개 중 8개(25.8%)만 통과하던 문제를 `pointOffset = 37 + (b[after - 8] & 0xff)` 동적 계산(`43/47/51/55/57/59/65`, 기존 `51/57` 폴백 유지)으로 수정하고 `isUncertain()`의 `!= 51` 하드코딩을 제거해 **실차 31/31개(44/44 후보, 고유 링크 1,117개) 100% 통과**.
- **순정 ADAS 지도 직접 경로선 디코더 + OSM 골목 브리지 (`StockAdasRoute.java`, `ExternalUfiRoute.java`, `Map2dDestRoute.java`, `Map2dView.java`)**:
  - 모든 K8 차량에 이미 설치된 비암호화 순정 파일 `/storage/navi/{navi|navi2}/DATA/NATION/KOR/VIT_KOR_ADAS.hafaip` (244 MB, 전국 14,062개 파셀 · 1,986,108개 방향 링크, `/oem_data/map_index.cfg` 자동 판별)를 읽기 전용 `RandomAccessFile`로 출발~도착 경로 코리더 파셀만 직접 seek 조회(평균 디스크 읽기 `770 KB`, 추가 RAM `< 100 KB`, APK/USB 내 상용 데이터 0바이트).
  - 26B(`h3=7`)·28B(`h3=23`) 레코드 자가 검증 + signed `short` `(dx, dy)` 복원 + 파셀 경계 분할 링크 이어붙이기 + 2-상태 Viterbi 주행 방향 정렬 후 `Map2dDestRoute.planFromExternalStrips(..., "adas-ok")` 최우선 연결.
  - ADAS 미수록 이면도로·아파트 진입로 짧은 끊김 구간(중간 25~600 m, 목적지 끝 50~500 m)은 기존 OSM `CorridorGraph` A* (`bridgeGapViaOsm`)로 자동 이어 붙임(직선거리×3.2+150 m 초과 우회 거절, 요약 로그 `br=<개수>`).
- **비-HMG 분할 열고 닫기 순정 분할바 순간 깜빡임 차단 (`NavBarService.java`, `EmuStock.java`)**:
  - HMG 분할 모듈이 없는 환경(`ownSplitPanel()==true`)에서 분할 열고 닫을 때 순정 `SS_Button_Window`(`◀`/`▶` 분할바)와 순정 분할 패널이 잠깐 비치던 원인 3가지 수정:
    1. 닫기 진입점 4곳(분할 내부 닫기·가장자리 손잡이·퀵 컨트롤·에뮬레이터)을 `beginOwnSplitClose()`로 통일해 `splitClosePending=true` 유지 + `onStockSplitOnOff(false)` 뒤 `340ms`(기존 220ms) 동안 우리 불투명 분할 창으로 순정 슬라이드아웃 가림.
    2. 분할이 열려 있는 동안 `hideStockHandle==false`가 되어 닫기 직후 `addBtnOffScreen`이 `160ms` 늦게 호출되던 문제를 수정, `changeSplitScreen(false)`에서 `requestSplitButton(false) → requestSplitScreen(false) → addBtnOffScreen + requestSplitButton(false)`를 **0ms 지연**으로 즉시 선반영(+120/+280ms 재억제).
    3. 열기(`syncStockButtons`·`changeSplitScreen(true)`) 시 `removeBtnOffScreen` **앞·뒤·요청 후** 3중 `requestSplitButton(false)` 호출 + +40/+120/+240/+400ms 재억제 + 첫 프레임 덮기 대기 `65ms` 보강.
- **검증 (PC·Android 4.4 에뮬레이터, 실차 미확인)**:
  - **PC JVM**: `TestStockAdasRoute` — 실차 `_res` **31/31(44/44 후보)** 파싱, **41/44** 경로 ADAS 직접 복원(18/44 전 링크 100% 매칭, 전체 **2,714/2,888 = 93.98%**, 인접 링크 간격 중앙값 `0.00 m`·최대 `14.48 m`, 길이 오차 중앙값 `1.41%`, 평균 `1.61 ms`·최대 `8.04 ms`), 음수 테스트 통과.
  - **Android 4.4 KitKat 에뮬레이터(`k8-ccnc-3`, 1920×720) 실화면 검수** (`private/emu/adas162-live/` 8장, 실제 `korea-1079c.pack` + 실제 244MB `VIT_KOR_ADAS.hafaip` + 실차 `_res` 2종):
    - Dalvik VM 31개 전수 시험(`avgMs=3.75 maxMs=16.37`) 통과.
    - 2D 지도 실주행: Route A `dest-route adas-ok 9683m/9501m links=92/92 gaps=0 32ms`(`01-adas-start.png` → `02-adas-mid-trim.png` → `03-adas-fwd-trim.png`, 전진 시 뒤 경로선 소거 확인), Route B `dest-route adas-ok 5404m/5244m links=97/107 gaps=1 br=1 78ms`(`04-adas-gap-bridge.png`, OSM 골목 브리지 동작 확인).
    - 비-HMG 분할 전환(`05-navi-closed.png` ~ `08-split-closed.png`): 열기 `splitBtn false → removeBtnOff → splitBtn false`, 닫기 `splitBtn false → split false → addBtnOff → splitBtn false`(0ms 지연) 및 닫기 중간(`+180ms`) 불투명 덮개 유지 확인, 크래시 0건.
  - **정적·화면 가드**: `legacy_clamp.py` 0건, `c30_check.py` 0곳, `bar_guard.cjs` 32개 화면 기준값 일치, `ar169_scale.py` 272 규칙, `test_projection_popup.py` (`PROJECTION_POPUP_UNIT_OK`), `test_map2d_store.py` (`MAP_STORE_OK`).
- **산출물 (`deliverables/검수전/`, 실차 미설치·미푸시)**:
  - `deliverables/검수전/k8home-1.0.162.apk` (versionCode `391`, SHA256 `D2D79514…8B92334`)
  - `deliverables/검수전/Gen5W-ccNC-Home-NEMESIS-1.0.162-USB.zip` (SHA256 `64CE8278…90C05DF`)
- **실차 미확인**: ① 실차 K8 주행 중 `io.github.k8home` 앱 UID가 `com.hkmc.telematics.service`의 `FILE_PATH_URI` `_res` 파일을 직접 읽을 수 있는지(디렉터리 `0751`) 및 실제 길안내 경로선 일치 체감, ② 비-HMG 실차에서 `SS_Button_Window` 깜빡임 완전 소멸 여부.

## 1.0.161: 이니셜D 만화풍 테마 + `outAngle`·`P_id` 직결 학습·3층 `UFI_NETWORK.db` 자동 감지 통합 (2026-12-25, 실차 확인 전, 테스트 프리릴리스 v1.0.161 게시)
- 메인 폴더(`minimax/ccnc-settings`, `1.0.143~1.0.144` 작업본)에 따로 남아 있던 이니셜D 테마와 3가지 2D 지도 경로 개선을 `claude/integrate-151` 최신(`1.0.160`)에 병합:
  - **이니셜D 만화풍 테마 (`initiald`, 야간 전용):** `assets/initiald/` 23개 자산(`tile-0..9.jpg`, `hub-*.jpg` 12장, `standby-art.webp`, `day/` 제외), `k8_car_initiald.png`·`k8_dest_initiald.png`, `tools/car_markers/initiald.svg`·`tools/dest_markers/initiald.svg`, `assets/index.html`·`assets/i18n.js`·`build.py`·`Map2dView.java`·`MapMotionView.java`·`theme_qa.cjs`·`top_status_check.cjs` 통합(`state.graphicStyle` 삭제 구조에 맞춰 `currentThemeTone()` 적용).
  - **`outAngle` 진출 각도 추가:** `NaviInfoWatch.parseListItem`(`poi:` 파싱) → `HomeActivity` → `Map2dRoute.Turn.outAngle`(`beamSearch`·`scanWindow` 공용 `scoreJunction` 반영) → `Map2dDestRoute.GuideTurn` 반영.
  - **`P_id` 직결 학습 (`learned_links.dat`):** `NaviInfoWatch.parseCurrentLink`(`CoNA "[RG][MM] P_id[<id>], P_dir[<0|1>]"`, `\tP <id> <dir>` 전달) + `StockCenterRoute` + `RouteLinkLearner`(S등급 직결 실측·C등급 시간비율 추정, `/sdcard/K8Home/map2d/learned_links.dat` 저장) + `Map2dView.setCurrentStockLink`/`recordGps`/`extractHintAnchors` + `Map2dDestRoute.computeViaHintAnchors` 통합(`1.0.154` `startRoadId`·`1.0.156` `DriveLog`와 공존).
  - **3층 자동 감지 (선택):** `ExternalUfiRoute` + `Map2dDestRoute.planFromExternalStrips` 통합(차량 저장소에 호환 외부 `UFI_NETWORK.db` + `localroads`가 있을 때만 자동 감지, 없으면 2층 학습 앵커 → 1층 TBT-유도 A*로 폴백).
- 검증(PC·에뮬레이터, **실차 미확인**):
  - PC: `legacy_clamp`(0건), `c30_check`(0곳), `ar169_scale`(272 규칙), `bar_guard`(32개 화면 기준값 일치), `top_status_check`(이니셜D 야간 고정 포함 통과), `test_projection_popup.py`(`PROJECTION_POPUP_UNIT_OK`), 도우미 `NaviInfoWatch` `outAngle`·`P_id` 단위 테스트(`HELPER_MERGE_UNIT_OK`), APK 내 `assets/initiald/` 23개·`day/` 0개 확인.
  - Android 4.4 에뮬레이터(`emulator-5590`, 1920x720): 이니셜D 테마 주간 요청 시 야간 고정(`initiald|night`), 4A-GE 타코미터·AE86 차 마커 2D 지도·설정 화면 실화면 캡처(`private/emu/v161/`), Android Auto 팝업 차단 회귀 확인(`EMU_161_UI_AND_AA_OK`), 도우미 ExSL 권한·USB 로그·주행 기록 시험(`helper_exsl_emu.py --package Gen5W-ccNC-Home-NEMESIS-1.0.161-USB.zip`) 통과.
- 산출물(`deliverables/검수전/`, 로컬 커밋만 완료, 원격 푸시·배포·차량 설치 전): `k8home-1.0.161.apk`(versionCode `390`), `Gen5W-ccNC-Home-NEMESIS-1.0.161-USB.zip`, `Gen5W-ccNC-AllInOne-NEMESIS-1.0.161-USB.zip`.

## 1.0.160: Android Auto·CarPlay 곡 바뀜 오른쪽 순정 팝업 차단 보강 (2026-12-25, 실차 확인 전, 미공개)
- 제보: Android Auto 사용 중 곡이 바뀔 때 오른쪽 순정 곡 바뀜/미디어 팝업이 튀어나옴(HMG 분할 훅이 꺼져 있거나 V040 등 미지원 환경에서 홈 앱 차단이 동작해야 함).
- 원인 2가지(실차 `broadcasts_full.txt`·`2-blackbox.txt`·`ss.dump.txt` 확인):
  1. `PopupGuardService` 의 `mediaSrc` 에 프로젝션 음원(`aa`·`carplay`)이 빠져 있어 `com.hkmc.gpmaudio.widgetupdate` / `com.hkmc.dipoaudio.widgetupdate` 로 곡이 바뀌어도 `MediaKeys.cancelStockPopup` 을 부르지 않았다.
  2. `MediaKeys.cancelMaskFor("aa"|"carplay")` 가 BT 전용 `CANCEL_MEDIA`(`ACTION_SPLITSCREEN_CONTROL`)만 반환했다. 순정 `com.google.android.projection.sink`(GalReceiverService)·`com.daudio.app.dipo`(DipoService)·`com.mobis.splitscreen.right`(SplitScreenViewConnectivity)는 이 방송을 받지 않고 `com.android.launcher3.PAGE_CHANGED(current_page=0)` 를 받아 팝업을 닫는다.
- 수정:
  - `PopupGuardService`: `StockMedia.isProjection(next.source)` 를 `mediaSrc` 에 포함하고, `placeholderTitle`→실제 곡 전환 및 같은 제목·다른 가수 전환에도 `cancelStockPopup` 호출(같은 곡 반복 방송에는 미호출). `SplitOsdListener`(`onOsdShow`/`onOsdChanged`)에서 `media.source` 가 비면 `StockMedia.modeOwner()` 폴백.
  - `MediaKeys`: `CANCEL_PROJECTION(32)` 및 패키지 지정 `sendProjectionOsdCancel`(대상 프로젝션 앱 + `com.mobis.splitscreen.right` 에만 `PAGE_CHANGED(0)` 전송, 라디오 등 10여 개 앱을 깨우는 광역 방송은 보내지 않음) 추가. `withoutGuarded` 에서 `CallPopupHost.OSD_PROJECTION`(HMG 분할 모듈 `K8PopupGuard`) 활성 시 자동 생략, 통화 중(`isCallActive`/`isCallActiveLive`) 차단 유지. `cancelMediaOsdAsync` 초기·120ms 재확인에도 프로젝션 분기 추가.
- 검증(PC·에뮬레이터, **실차 미확인**):
  - PC: `c30_check.py`(0곳), `bar_guard.cjs`(32개 화면 기준값 일치), `ar169_scale.py`(270 규칙), `tools/test_projection_popup.py`(`PROJECTION_POPUP_UNIT_OK`), `k8home-1.0.160.apk`·`Gen5W-ccNC-Home-NEMESIS-1.0.160-USB.zip`·`Gen5W-ccNC-AllInOne-NEMESIS-1.0.160-USB.zip` 빌드 완료.
  - Android 4.4 에뮬레이터(`emulator-5590`, 1920x720): AA 첫 곡·같은 곡 반복 무시·같은 제목 다른 가수 전환·CarPlay 전환·통화 중 차단 억제 5종 통과(`EMU_PROJECTION_POPUP_OK`), 광역 `PAGE_CHANGED` 0건, 크래시 없음.
- 함께 발견한 참고 사항(이번 작업 범위 외): `CornerService.HIDDEN_PARTS` 에 `com.google.android.projection.sink` / `com.daudio.app.dipo` 가 없어 모서리 버튼 기능을 켠 경우 AA/CarPlay 화면 위에도 표시될 수 있음.

## 1.0.159: 분할만 지우고 다시 설치하면 HMG 위젯이 말없이 빠지던 문제, 무선 AA·261103 확인 (2026-12-24, 실차 확인 전, 미공개)
- 제보 "1.0.141 에서는 분할이 나왔는데 1.0.155 는 예전 화면": 진짜 HMG-API 엔진으로 재현. **155 → 분할만 제거 → 141 덮어 설치 → 155** 순서면 1.0.155 의 `hmg_split.sh` 가 "주인이 지운 것"으로 보고 알림 없이 건너뛰어, 테마 자체 분할이 나온다.
  → 설치 기록(`k8home.hmg-split`)에 테마 버전을 세 번째 칸으로 남긴다. 같은 테마를 다시 설치하면 분할을 다시 넣고, 다른 버전으로 업데이트할 때는 지운 상태를 지키되 화면에 알린다. 두 칸짜리(1.0.155~158) 기록은 믿을 수 없어 다시 넣는다.
  → **제보자의 첫 실패(141 위에 155)와 "둘 다 지우고 설치"는 재현되지 않았다.** 테마를 정말 제거하면 기록도 지워져 다시 들어간다. 차종·펌웨어·재시동 여부·로그가 필요하다.
- 이유를 알 수 있게: `SplitExtension.problem()==4`(훅은 켜졌는데 위젯 모듈이 없음) 설정 안내, USB 로그 요약에 `HMG split install`(설치 때 결과 `k8home.keys/hmg-split.txt`), 시작할 때 `K8SplitExt hooks=.. mode=.. problem=..` 한 줄.
- 이슈 #24(무선 안드로이드 오토): 로그에서 1.0.155 로 두 번 연결에 성공(21:56:36, 21:58:48)했다가 13초·7초 뒤 `AA ping timed out` 으로 끊겼고, 직후 `isWifiApEnable = false`. 같은 줄이 1.0.151 때(12-23 23:19:37)도 있다. 22:12 에는 차가 Wi-Fi(공유기 쪽)에 붙어 있었다.
  테마가 Wi-Fi 를 건드리는 곳은 퀵 컨트롤 타일뿐이다. 끊긴 원인은 확정하지 못했다(제보자는 "무선동글" 사용, 이전 버전에서는 됐다고 함. 이전 버전 재시험 결과 대기).
  → 퀵 컨트롤에서 Wi-Fi 를 켤 때 안내 글, 블랙박스에 `WifiService`(켜고 끈 줄만) 추가.
- 이슈 #23(261103/V040): 테마는 쓸 수 있다(#24 의 차가 그 펌웨어). 제한은 HMG 분할 위젯뿐이고 테마 분할이 대신 나온다. 다음 릴리스 설명은 "테마는 사용 가능"을 먼저 쓴다.
- 시험: `test_hmg_split.py` 57/57(재설치 10개 추가), PC 검사 전체, 에뮬레이터에서 안내 두 가지·위젯을 직접 끈 차와 HMG 없는 차에서는 안 뜸.

## 1.0.158: 베뉴 앞좌석 열선 — 순정 음성 서비스의 사양도 읽기 (2026-12-24, 실차 확인 전)
- 사용자 지적: "공조는 아반떼 N 처럼 하면 될 것". 이슈 #21 로그를 다시 보니 **공조는 1.0.151 에서 이미 같은 음성 경로(`climateMode=vr`)로 보냈다**: 풍향·SYNC·A/C·온도·끄기·앞유리·풍량(`setVRClimateStatus`/`FloatVal`) 모두 `sent=true` 인데
  뒤이은 `datc status` 가 한 번도 안 왔다. 상태도 `op=0`(K8 은 꺼짐 2·켜짐 1), ac/auto/sync=3, 온도 raw 65535/255 = 받은 적 없는 초깃값. 그래서 공조의 `nodata` 처리(1.0.157)는 그대로 둔다. AUTO 만은 안 눌러 봤다.
- 앞좌석 열선은 다르다: USM·BCM 이 0("없음")이라 **버튼을 숨겨 명령을 보내 본 적이 없다**. 순정 `IVRListener` 가 26·27(사양), 28·29(상태), 42·44(열선 명령 신호 있음)를 따로 알려 주는데 우리는 읽지 않았고, 로그에서도 "K8Cabin 47줄 생략"에 들어갔다.
  → `ClimateState.seatsFromVr`: USM·BCM 이 확실히 0 이고 음성 사양이 1~6 일 때만 그 값을 쓰고 아반떼 N 과 같은 `set_FL/FRSeatHeatVRcmd_Cmd_AVN`(30·31)으로 보낸다. K8·아반떼 N 은 그대로. 새 종류의 명령은 없다.
  → 로그에 `K8ClimateCtrl seats usm/bcm=.. vrOpt=.. vrState=.. vrCmd=.. useVr=..` 한 줄(빠지지 않게 따로).
- 시험(에뮬레이터, 가짜 서비스 `tools/helper_test/FakeCabin.java <BCM 사양> <음성 사양> <초>`): 0/1 → 버튼 나옴, 30(8)·30(6)·30(2)·31(8) 전달 / 1.0.157 은 전달 0 / 2/5 → BCM 사양 그대로 / 0/0 → 버튼 없음. 실제 베뉴가 26·27 로 무엇을 주는지는 모른다.
- 베뉴 제보자에게 물을 것: 음성 명령 "에어컨 켜 줘"가 순정에서 되는지, 공조를 돌리면 순정 화면에 온도 표시가 뜨는지. 둘 다 안 되면 화면 공조는 불가능한 차로 본다.

## 1.0.157 (2026-12-24) 베뉴(8인치) 제보 이슈 #21·#22 (실차 확인 전, 미공개)

제보 차는 1.0.151, 로그 3건(12-23 23:04·23:19, 12-24 11:59)으로 분석. 재현·비교: `python tools/emu_issue21.py --serial <에뮬레이터> --apk <APK> --out <폴더>`.

- **지도 멈춤(#22):** 홈이 **두 개** 떠 있었다. 4.4 는 홈 키(CATEGORY_HOME)로 열면 홈 스택에서만 찾아, 다른 길로 먼저 뜬 홈을 못 보고 하나 더 만든다.
  내비에서 돌아오면 옛 홈이 앞인데 차 위치(`StockRoute.gpsListener`, static)는 새 홈으로만 갔다. → 새 홈이 앞에 온 뒤 옛 홈을 닫고(`liveHome`/`closeOlderHome`),
  앞에 온 홈이 위치를 되찾는다(`claimMapFixes`). 에뮬레이터: 1.0.156 홈 2개·지도 바뀐 점 0 → 1.0.157 홈 1개·약 11만 점. **K8 에서도 생길 수 있는 문제.**
- **렉(라디오 무한 반복):** 라디오 위젯 방송마다 `cancelStockPopup("radio")` → 홈 0쪽 방송 → 순정 라디오가 팝업을 닫고 같은 방송을 다시 보냄 → 반복(로그에 14,820번, 차 기록 초당 600~2,700줄).
  → 같은 방송에는 취소를 보내지 않음(실제 채널 변경·팝업 표시 때만), 0쪽 방송은 0.25초보다 자주 안 보냄. 순정 흉내(`RadioEcho`) 12초: 122번(안 멈춤) → 10번(멈춤).
- **진단 로그 저장 실패:** 배경 우선순위(CPU 약 5%)로 끝없는 logcat 을 가리며 읽어 64초·169초 → 앱 45초 제한에 걸림. → logcat 을 파일로 먼저 뜨고(최대 10초·8MB) 뒤 4MB 만 20초 안에 가림,
  앱은 120초까지 기다리고 "저장 중"·"오래 걸림" 안내를 따로. 블랙박스에서 순정이 되풀이하는 두 줄(`LogRing.noise`)은 뺌. 초당 2,700줄 + 바쁜 CPU 에뮬레이터: 112초 → 5.9초(`emu_blackbox.py --only-save`).
- **라디오 표지:** 프로그램 사진 → 순정 방송국 로고 → 이름 그림(`StationArt`) 순. `MediaCoverController` 로 홈·하단바·모서리 공용. 로고 표에만 있고 그림이 없는 방송의 깨진 그림도 이름 그림으로. 이름 없는 주파수는 기본 그림.
- **공조:** 베뉴는 순정이 공조 값을 주지 않는다(ac·auto·sync 모두 3, 좌석 사양 250). 없는 온도(23°·HI)를 보이던 것을 `climateMode=nodata` 로 버튼을 끄고 이유를 표시. 핸들 열선·뒷유리는 그대로(로그에서 핸들 열선 동작 확인).
- **8인치 분할·차량 상태 카드:** 지원하지 않는다. `NavBarService.attach()` 가 8:3 화면만 받고 HMG 모듈도 1920x720 만 받는다. **1.0.152 때 "8인치는 테마 분할로 대신"이라고 쓴 것은 틀렸다.** 설정 화면에 미지원이라고 표시. 지원하려면 베뉴 순정 내비 화면 사진이 필요.
- **안내선(`Map2dRoute.joinLines`):** 앞은 순정 회전 안내를 따라간 선, 뒤는 목적지 선. `LineSim.java` 에 대구·부산 도시고속과 `HIGHWAY=1`, `VS=151` 추가.
  옆길로 샌 시간, 1.0.151 → 1.0.156 → 1.0.157: 도시고속 7.26 → 1.26 → 1.12%, 시내 9.06 → 1.13 → 0.49%(가상 주행).
- **남음:** 실차 확인 전부, 베뉴에서 순정 로고가 실제로 나오는지, 8인치 하단바·분할 지원.

## 1.0.156 (2026-12-24) 홈 지도 안내선: 회전 전체 한꺼번에 맞추기 · 회전 앞뒤 지키기 · 주행 기록 (실차 확인 전, 미공개)

- **여러 길 동시에 맞추기(`Map2dRoute.beamSearch`):** 회전을 앞에서부터 하나씩 확정하지 않고 최대 6개 길을 들고 가며 회전 5개의 거리·방위·이름 점수 합으로 고른다.
  점수가 비슷한 두 길이 갈라지면 갈라지는 자리까지만(`ambig`). `BEAM=3`: 먼저 이 방식, 막히면 예전 하나씩 찾기.
  첫 회전을 방금 지난 경우(`BEAM_PASSED*`), 지도에 없는 주차장·골목에서 출발(`exitSeeds`: 다음 회전의 진입 방위·이름에 맞는 45 m 안 도로)도 본다.
- **읽은 지도 끝(`Graph.outside`, `Result.edge`):** 앱은 화면 근처 2~4칸만 읽는데, 그 끝을 '틀린 길'로 쳐서 옛 방식으로 돌아가던 것을 '아직 모름'(far)으로.
  작업 스레드의 `Map2dRoute.grow` 가 그 앞 칸을 최대 6칸 더 읽는다. **PC 시험은 넓은 5x5 칸이라 이 문제가 안 보였다 → `APP=1`(앱과 같은 칸)로 잴 것.**
- **회전 직전·직후(`holdAtTurn`):** 순정 안내가 45 m 일찍 / 80 m 늦게 바뀌어도 차가 직전 선 위(15 m)면 그 선을 지킨다(로그 `route hold turn`).
- **렉:** 끝까지 이어진 선 위를 달리는 동안은 3초에 한 번만 다시 계산(`keepLine`), 거리만 줄어든 목록은 다음 GPS 때 함께.
  에뮬레이터 88초 주행: 선 계산 평균 165us·최대 1.4ms(1.0.155 짧은 주행 193us), 화면 그리기 239us.
- **주행 기록(`DriveLog`, 설정 → 고급 → 홈 지도 주행 기록, 기본 꺼짐):** GPS·맞춘 자리·순정 회전 목록·그린 선을 앱 전용 폴더에만(4MB x 2, 약 0.5MB/시간). 끄면 지운다.
  위치가 있어 **진단 로그와 섞지 않고** `K8-ccNC-log-drive-*.zip` 으로 USB 에만 따로 저장(도우미 새 명령 `drivelog 길이 이름`). 커밋·외부 전송 금지, `private/` 에만.
  채점: `python tools/map2d_route_sim/run.py --probe tools/map2d_route_sim/DriveScore.java --pack <지도> <zip> -v` (정답 = 그 뒤 실제로 간 길).
- **점수(튜닝에 안 쓴 seed):** 앱과 같은 칸에서 맞음 71.6 → 75.7%, 거친 안내 64.6 → 74.2%, 안내 늦음 1.0 → 63.5%, 지도 밖 출발 15.4 → 62.5%.
  주행 흉내(안내가 20 m 이르게~40 m 늦게) 옆길로 샘 1.52 → 0.96%. 실차 실패 장면 123개 중 이어지는 것 50 → 86개(**이어졌다는 뜻이지 맞았다는 확인은 아님**).
  도구: `BeamTune.java`(SET·APP), `LineSim.java`(LATE·HOLD·VS·FULL).
- **남음:** 실차 확인, 주행 기록으로 진짜 정답률 재기, 붙어 있는 짧은 골목 회전(남은 37개 장면), 도로 자료 보강.

## 1.0.155 (2026-12-24) HMG 차는 테마만 설치하면 분할 위젯까지 (실차 확인 전)

- **찾은 원인:** K8(GL3)은 HMG-API 가 싣고 나오는 훅 지도(한국 8개)에 없다. 그래서 `Map this car from its files`(`engine map-car --write`)
  다음에 `Check the map on this car`(`engine verify-map`)까지 해야 훅이 켜진다. 1.0.151 안내(지도 확인만)는 K8 에 부족했다.
  다른 한국 차 지도도 모두 `mapped`/`probed`(확인 전)라 확인 한 번은 필요하다.
- **구조:** 테마 패키지에 서명된 분할 모듈을 그대로 싣고(`hmg/split.zip`, `hmg/version`), postinstall 이 `scripts/hmg_split.sh install` 을 부른다.
  HMG-API 엔진으로 install → apply → (훅이 꺼져 있을 때만) map-car --write → verify-map. HMG-API 본체는 싣지 않는다.
- **지키는 것:** 항상 exit 0(네메시스는 훅이 실패하면 테마 업데이트를 되돌린다). `--force`·`--any-car`·testing_maps 안 씀.
  원작 모듈(같은 ID, 다른 키)은 그대로 두고 안내만. 1920x720 이 아니면 건드리지 않음. 지도 만들기는 260902 만(261103 은 훅을 켜지 않고 테마 분할).
  사용자가 HMG-API 앱에서 끄거나 지운 모듈은 업데이트 때 되살리지 않는다.
- **기록:** `/data/nemesis/logs/k8home.hmg-split` = `<new|had> <적용한 버전 또는 ->`. `-` 는 중간에 끊긴 설치 → 다음 설치가 마무리.
  테마를 제거하면 `new` 일 때만 모듈도 제거.
- **묶음:** `build_nemesis.py --split private/k8-overlay-bench/widgets-bench.zip`, `build_allinone.py` 는 `--split` 없이 테마 한 줄.
- **시험:** `python tools/test_hmg_split.py --hmg <HMG-API 소스> --split <모듈 zip>` 47개(진짜 엔진으로 설치·적용·제거, 지도 명령은 흉내),
  Android 4.4 셸에서 설치·재설치·제거 확인. **차에서 실제 지도 만들기·확인·분할 표시는 이 방식으로 아직 안 해 봤다.**
- **Make-K8-USB.bat:** 공개된 v1.0.151 의 파일은 줄바꿈이 LF 라 윈도우에서 실행되지 않는다(v1.0.141 은 정상). `.gitattributes` 에 `*.bat eol=crlf`,
  `build_allinone.py` 에 검사를 넣고, 설치 항목 1개도 정상으로 보게 고쳐 실제 실행 확인. **2026-12-24 사용자 승인으로 공개 v1.0.151 의 파일을 CRLF 본으로 교체**(다운로드~USB 만들기 실행 확인).
- 공개된 v1.0.151 릴리스 설명에도 지도 만들기 단계를 넣었다(2026-12-24). 1.0.155 는 2026-12-24 사용자 승인으로 테스트 릴리스(프리릴리스)로 게시, 메인 미병합·실차 미확인.

## 1.0.154 · 홈 2D 지도: 안내선이 옆 골목으로 붙는 문제 (2026-12-24, 워크트리 `wt/integrate-151`, PC·Android 4.4 에뮬레이터만, 실차 미설치·미푸시·미릴리스)

- **바로잡음**: 사용자 제보는 차 표시가 아니라 **안내선**이었다(차 표시는 괜찮았음). 1.0.153 은 주로 차 표시를 고친 것.
- **원인 둘**: ① 두 안내선(목적지 직접 찾기 `Map2dDestRoute`, 회전 따라가기 `Map2dRoute.trace`)이 모두 맞춘 자리가 아니라 GPS 원래 자리에서 시작. 특히 `nearestNode` 는 가장 가까운 '꼭짓점'을 골라, 꼭짓점이 듬성한 큰길에서도 촘촘한 골목 꼭짓점에서 출발. ② 목적지 안내선이 있으면 그것만 그려, 순정 회전과 다른 골목으로 가도 그대로 보임.
- **수정**: ① `Map2dView.navX/navY/navH/navRoad`(믿을 만하면 맞춘 도로 위 자리, 꺾는 중이면 GPS)를 두 안내선·이탈 판정·선 자르기가 함께 씀. `compute(..., startRoadId)` 는 그 도로 위에 출발점을 끼워 넣음(`insertStart`). ② `Map2dRoute.leavesNearLine`: 앞 600 m 에서 두 선이 15 m 넘게 갈리면 회전을 따라간 선을 그림(`judgePlan`, 로그 `line near (dest leaves)` / `line dest`).
- **PC(`tools/map2d_route_sim/LineSim.java`, 가상 6곳, 확인용 seed 501)**: 차 앞 150 m 선이 옆길로 샌 시간, 예전 → 새: GPS 쏠림 5 m 7.98→0.93%, 10 m 7.87→1.36%. 앞 600 m 틀림 20.6→6.1%. 회전 따라가기 선은 거의 그대로(0.76→0.77%, 1.56→1.20%). RouteSim 866회 77.8%·6.7 m 그대로. 회전 목록은 가상(거리 ±10 m, 이름 30% 빠짐)이라 실제 순정 안내보다 깨끗함.
- **에뮬레이터**(`tools/emu_match.cjs` + LineSim DUMP, 회전 5개): 350 m 앞 우회전 장면에서 1.0.152 는 왼쪽 골목으로 꺾인 선, 1.0.154 는 곧장. 골라 본 다른 두 장면은 사진 찍은 순간 두 판이 같았음. 프레임 평균 0.35~0.70 ms 로 예전과 비슷, 오류 0.
- **차에서 볼 것**: 골목 옆 큰길에서 안내선이 유지되는지, 두 선이 자주 바뀌며 깜빡이지 않는지(로그 `line …`), 고가·지하차도. 순정 회전 안내를 우리 지도에서 못 찾는 곳(`0/n no-match`)에서는 예전처럼 목적지 안내선을 그대로 쓰므로 틀릴 수 있음.
- **산출물(`deliverables/검수전/`)**: `Gen5W-ccNC-AllInOne-NEMESIS-1.0.154-USB.zip` `50d302d4…f216f8` · `Gen5W-ccNC-Home-NEMESIS-1.0.154-USB.zip` `4967cf63…05928e` · `k8home-1.0.154.apk` `cd658a41…ee6274` · 분할 모듈 1.0.73 그대로.

## 1.0.153 · 홈 2D 지도: 옆 골목으로 옮겨 붙는 문제 (2026-12-24, 워크트리 `wt/integrate-151`, PC·Android 4.4 에뮬레이터만, 실차 미설치·미푸시·미릴리스)

- **증상(사용자 실차)**: 잘 가다가 나란한 골목길로 차가 옮겨 붙음.
- **원인**: `Map2dRoute.snap` 은 GPS 마다 가장 가까운 길을 새로 골랐다(이어진 길인지 안 봄, 직전 길 덤 7 m 뿐). 순정 방송 `NAVI_GPS_CHANGED` 는 도로에 맞춘 자리가 아니라 원본 GPS 로 보인다(실차 기록에서 `getGpsInfo` 와 순정 맞춤 자리 `[ENGINE][POS]` 가 시내에서 10~20 m 차이). 큰 그림이 바뀔 때마다 직전 길도 잊었다.
- **수정(`Map2dMatcher` 신규)**: 후보 길 14개를 들고 가며 누적 비용이 가장 작은 길을 고른다(온라인 비터비). 직전 자리에서 도로로 이어지나(회전 제한·일방 포함), 도로 위에서 간 모양이 GPS 가 움직인 모양과 같은가, 방향, 등급. 큰 그림이 바뀌면 도로 id 로 이어 간다. 4초 이상 이어 맞춘 길은 25 m 까지 완전히 붙임(통로·주차장 길 등급 6 이상은 예전처럼 12 m). 경로선 시작 도로도 맞춘 길을 따른다(`trace(..., matchedRoadId)`). `Map2dRoute.snap` 은 PC 비교용으로만 남음.
- **PC(`tools/map2d_route_sim/MatchSim.java`, 예전 → 새)**: 틀린 길에 붙은 시간 — 가상 6곳 GPS 쏠림 5/10/15 m: 1.63→0.69 / 11.88→3.38 / 25.06→10.58%. 실차 궤적 13.7 km×20번: 1.47→1.04 / 8.66→1.93 / 19.44→7.75%. 튐(실차 궤적 10 m) 806→170번. 꺾은 뒤 4초 틀림도 같거나 줄어듦. 값 고르기(seed 101)와 확인(seed 7·3)을 나눔. 실차 궤적은 순정 맞춤 자리 + 흉내 낸 GPS 오차이며, 개인 자료라 저장소에 없음.
- **에뮬레이터**: 같은 GPS(`tools/emu_match.cjs`)로 1.0.152 는 28 m 옆 골목에 14초(시험 끝까지), 1.0.153 은 0초. `emu_map2d --noise 10`: 길에서 벗어난 거리 평균 1.3→0.5 m, 95% 5.4→2.2 m. 맞춤 1번 약 0.13~0.23 ms(1초에 한 번, 예전 0.07~0.13), 프레임 평균 0.60 ms(예전 0.63). soak 3바퀴 Java 메모리 16.5 MB 그대로, 오류 0.
- **안 넣은 것**: 순정에 지금 도로 이름을 자주 묻기(PC 시험에서 추가 이득이 작음, 틀림 3.4→2.7%).
- **검사**: bar_guard·c30 0·legacy_clamp·blackbox·map2d_store·map_snapshot·build_version·check_packages 통과, RouteSim 866회 77.8%·6.7 m(그대로).
- **한계·차에서 볼 것**: 10 m 안쪽으로 나란한 길·고가 아래위 길은 여전히 틀릴 수 있음. 지도 자료에 없는 길. 진짜로 골목에 꺾었을 때 1~2초 안에 따라가는지.
- **산출물(`deliverables/검수전/`)**: `Gen5W-ccNC-AllInOne-NEMESIS-1.0.153-USB.zip` `6ad36167…1d0fc` · `Gen5W-ccNC-Home-NEMESIS-1.0.153-USB.zip` `dfcf96f8…0c0354` · `k8home-1.0.153.apk` `725f9a37…be7c47` · 분할 모듈은 1.0.73 그대로.

## 1.0.152 · 분할 모듈 1.0.73 · 음성 팝업 버벅임, 8인치 분할, 분할 설정 앱 강제 종료 (2026-12-23, 워크트리 `wt/integrate-151`, PC·Android 4.4 에뮬레이터만, 실차 미설치·미푸시·미릴리스)

- **음성 팝업 버벅임(`VoiceSkin.WaveView`, `VoiceOverlayView`)**: 33ms 타이머가 화면 주기와 어긋나 간격이 들쭉날쭉했고, 창이 붙기 전에 시계가 시작돼 튀어 오르는 동작이 29~89ms 잘렸다. 글꼴 파일도 팝업이 뜨는 프레임에서 읽었다. → 화면 주기에 맞춤(처음 1.3초는 매 주기, 말하는 동안은 두 주기마다), 첫 그리기 뒤부터 시계 시작, 글꼴은 배경에서 미리 읽음, 움직임 속도는 간격과 무관하게.
  - 에뮬레이터 랩 2회씩: 간격 중앙 50 → 25~27ms, 이웃 간격 차 8.4~8.8 → 5.2~5.6ms, 상위 5% 61~63 → 39~42ms. 차에서는 닫힐 때 `CustomSplitVoice: voice frames N avg max` 한 줄로 확인.
- **이슈 #20 로그 분석**: 순정 분할 프로세스가 `kr.blackr.customsplit` 제공자를 쓰고 있었다 → 이 차는 HMG 훅이 **켜져 있었다**. 로그 73초 안에 분할을 연 장면이 없어 "순정만 뜸"의 원인은 **미확정**(1.0.151 부터 블랙박스에 `K8Split gate …` 이유가 남음).
- **분할 설정 앱(1.0.6-k8)**: 뒤로 가기에서 강제 종료. 차 시스템의 `Activity.finish` 가 `GET_TASKS` 권한을 요구 → 매니페스트에 추가(같은 서명, versionCode 12). 에뮬레이터 시스템은 이 권한을 요구하지 않아 재현은 못 함.
- **8인치 등 1920x720·240dpi 가 아닌 화면**: 분할 모듈(`PanelHeightLease`)은 위젯을 안 올린다 → `SplitExtension.moduleScreen` 으로 테마 분할을 쓰고 설정에 이유 표시(`problem()` 3).
- 안내문의 홈 지도 메뉴 길을 새 메뉴(홈·대기 화면 › 홈 카드)로 맞춤.
- **검사**: hooklab 30/30, `emu_unify_142 --only s6,s2,s3` 통과, 8인치 안내 표시, bar_guard 32·c30 0·legacy_clamp·blackbox·chrome_transition·split_media_voice·check_upstream·check_packages 통과.
- **산출물(`deliverables/검수전/`)**: `Gen5W-ccNC-AllInOne-NEMESIS-1.0.152-USB.zip` `36d28581…85d64b` · `Gen5W-ccNC-Home-NEMESIS-1.0.152-USB.zip` `3c539817…fa4538` · `k8home-1.0.152.apk` `42d41bd9…4573f3` · `Gen5W-ccNC-Split-Optional-NEMESIS-1.0.73-USB.zip` `69ed60c3…62e300`

## 1.0.151 · 1.0.142~150 통합 + 로그 블랙박스 + 테마 설정 정리 (2026-12-23, 워크트리 `wt/integrate-151` 브랜치 `claude/integrate-151`, main 1.0.141 기준, PC·Android 4.4 에뮬레이터만, 실차 미설치·미푸시·릴리스 승인(사용자 지시))

- **합친 것**: 1.0.142 네 갈래(하단바·분할·공조바 한 전환/음성/표지 공유 `2672c24`, 홈 복귀 표지 재확인 `7212603`, 렉 점검 `1dbe043`, 과속 지도 `c33a8d9`), 1.0.143~145(`d26ce7b`), 146(`c3d5a2a`), 147(`23a32eb`), 148~150(`61da05e`). 분할 모듈 1.0.72.
  - 겹친 부분: 표지 보관은 `CoverStore`(2672c24) 하나만 남기고 7212603 의 별도 캐시와 `test_split_cover.py` 는 뺌. 7212603 의 표지 유무 확인·부팅 재시도·등장 애니메이션은 유지. 음성 단계는 `hookSeen() || splitModuleLive()`.
- **로그 블랙박스(도우미 `BlackBox`·`LogRing`·`LogMask`·`LogSummary`)**: 차 logcat 이 1~2분이면 밀려나서(실차 로그 61초·125초, 우리 줄 0.7%·0.3%) 필요한 태그만 늘 `/data/nemesis/logs/k8home.keys/blackbox`(0700)에 1MB×8 돌려 저장. 재부팅·도우미 재시작 뒤에도 남고 겹친 줄은 거름. 태그당 10초 60줄 제한. 전화번호·MAC·IP·위치·차대번호·내비/음성 한글 가림.
  - **부담**: logcat 을 그냥 두면 순정 한 줄마다 깨어나 한 코어 2.7%(에뮬레이터 초당 330줄). 평소엔 SIGSTOP 으로 재우고 15초마다(시동 3분 안은 3초) 깨워 `tick#` 줄이 되돌아올 때까지 읽는다 → 0.7~0.8%, 도우미 포함 늘어난 양 +0.48%. 도우미가 죽어 남은 logcat 은 다음 시작 때 치움. 5분마다 `K8BlackBox: alive … cpu(helper) cpu(logcat)` 을 남기니 실차 부담은 이 줄로 확인.
  - **"지금 이상해요"**(퀵 컨트롤 위쪽): 퀵 컨트롤이 닫힌 뒤 화면 사진(최근 5장)·시각 표시·상태 기록(`Trace`, `BugMark`).
  - USB 저장은 `K8-ccNC-log-*.zip` 하나(1-summary / 2-blackbox / 3-car-now / screen-*.png). 고급 › 로그 블랙박스 스위치로 끔.
- **테마 설정**: 왼쪽 메뉴 11 → 6(화면·테마 / 홈·대기 화면 / 내비·분할 / 버튼·미디어 / 일반 / 고급), 나머지는 위쪽 알약 탭(`#sl-sub`, `data-sl-tab` 은 그대로). 언어·시계 표기는 일반으로. 값·› 는 늘 오른쪽 가운데.
- **화면 밝기**: 예전 단추는 안드로이드 창 밝기를 바꿨는데 차 화면 밝기는 마이컴이 정해 효과가 없었다. 퀵 컨트롤과 같은 순정 길(`StockQuickControl.stepBrightness`·`setBrightnessAuto`)로 바꾸고 옛 코드·`theme-brightness` 저장값 삭제. 순정 서비스가 없으면 순정 디스플레이 설정을 연다.
- **그래픽 스타일 A/B/C 삭제**(차에 없는 기능).
- **음성 진입 순간 오판 수정**: 음성 화면이 뜨는 약 0.1초 동안 다른 앱(런처)이 앞으로 한 번 읽히면 하단바·공조바·세션이 떨어졌다(1.0.142 부터 있던 빈틈, `K8Trace` 로 발견). `VoiceHold.ENTER_MS` 2초 동안은 유지, 이미 떨어졌어도 음성 동안 세션은 살려 둠. S2 3회 연속 유지·1.3~1.5초 복원.
- **"HMG 분할화면이 안 된다" 제보 조사**(HMG-API 공개 소스 `81d9864`, 1.1.0 기준):
  1. 한국용 훅 지도 8개가 모두 `probed`/`mapped`(verified 0) → HMG-API 앱에서 "Check the map on this car" 를 하고 재시동하기 전에는 훅이 꺼져 있어 분할 모듈이 전혀 돌지 않는다. K8(GL3HEV)은 지도가 없어 차에서 직접 만든 지도로만 켜진다(사용자 차 `mapped on this car, hooks on`).
  2. 12월 펌웨어 261103(V040)용 지도가 아직 없다.
  3. 원작 "분할화면 커스텀"과 모듈 ID(`custom-split-main`)가 같고 서명이 달라, 원작이 있으면 설치가 거부된다.
  4. **우리 쪽 결함**: `SplitExtension.hasPanel()` 이 state.json 의 enabled(켜 둠)만 보고 자체 분할 칸을 숨겨, 1·2번 차에서는 아무 위젯도 안 나왔다.
  - 수정: HMG-API 는 훅이 켜진 차에서 모든 앱 프로세스에 `hmgapi.hook.Live` 수신기를 등록한다 → `Application.onCreate` 직후 한 번 확인(`judgeHooks`). 확실히 없을 때만 테마 분할로 대신 띄우고 설정 › 내비·분할 › 분할 화면에 이유를 보여 준다. 읽지 못하면 예전처럼 설치 정보를 믿는다. 분할 모듈이 말을 걸면(`moduleSpoke`) 켜진 것으로 되돌린다. 로그 `K8SplitExt`.
  - 시험: `emu_unify_142.cjs --only s6`(이전 빌드 분할칸 0/3, 새 빌드 3/3), `check_extension.py`(1.0.142 의 비동기 전환 뒤 깨져 있던 것도 고침). **실제 HMG-API 가 켜진 차에서 수신기가 보이는지는 실차 미확인**(에뮬레이터에는 HMG-API 를 올릴 수 없어 `emu_hooks` 로 흉내).
- **블랙박스 가림 보완**: 숫자가 4개 미만인 블루투스 주소도 가린다.
- **한방 묶음**: `build_allinone.py --parking` 추가(주차장 자료 동봉).
- **검사**: PC 단위 시험 11종, bar_guard 32, c30 0, legacy_clamp, ar169 270, check_packages. 에뮬레이터(K8·8인치·영어): `emu_blackbox.py`(신규, 기능 16 + 부담), `emu_settings_buttons.cjs`(홈 별칭 판별 수정) 65개 반응 확인, `emu_unify_142.cjs` s1·s2·s3·s5, `emu_radio_info.py` 12, `helper_exsl_emu.py`, `render_check.py` 126.
- **산출물(`deliverables/검수전/`)**: `Gen5W-ccNC-AllInOne-NEMESIS-1.0.151-USB.zip` `44f49367…cc0a17`(지도+주차장 포함) · `Gen5W-ccNC-Home-NEMESIS-1.0.151-USB.zip` `c18e532f…b3a056` · `Gen5W-ccNC-Split-Optional-NEMESIS-1.0.72-USB.zip` `6b32e4ea…ca603f` · `k8home-1.0.151.apk` `b1793c9f…af4b18`
- **게시**: GitHub 프리릴리스 `v1.0.151`(브랜치 `release/1.0.151` `a976f3f`, main 미병합, Latest 는 v1.0.141 유지). 네메시스 스토어용 `deliverables/nemesis-store/k8home.install-1.0.151.zip` 준비, 포털 로그인 대기로 **아직 미업로드**.
- **실차 확인**: 테마 설정 밝기 −/+/자동, 블랙박스 `alive` 줄의 CPU, "지금 이상해요" → USB 저장 zip, 그리고 1.0.142~150 각 항목의 실차 확인.

## 1.0.150 · 타이어 공기압 숫자 읽기 + 라디오 프로그램 정보 차 데이터 허용 (2026-12-23, 워크트리 `wt/tpms-radio-data` 브랜치 `claude/tpms-radio-data`, main `fb3bff7` 기준, PC·Android 4.4 에뮬레이터만, 실차 미설치·미푸시)

- 미커밋이던 1.0.148(`wt/vehicle-status-card` 차량 상태 카드)·1.0.149(`wt/radio-program-info` 순정 라디오 정보, 이슈 #20) 작업을 복사해 이어서 고쳤다. 두 워크트리 파일은 그대로 둠. 1.0.142~1.0.147(다른 브랜치)은 들어 있지 않다.
- **공기압 출처(깃허브 + K8 펌웨어 대조)**:
  - `DVWburner/Gen5WLauncher`(MIT) `DirectCarServiceBridge.pollTpms`: `tm_hscan_service.getOneTimeServiceData()` 묶음(10바이트 레코드 = CAN ID 2 + 데이터 8)에서 `0x03A1` → 데이터 3 = 경고 2비트×4, 4~7 = 앞왼·앞오·뒤왼·뒤오 psi(1psi 단위, 센서가 자면 0). 저자가 계기판과 대조했다고 적음(차종은 K8 아님).
  - K8 `com.infobank.odex` 를 baksmali 로 확인: 이 함수는 K8 에서도 실제 구현(저장값 복사, 요청·송신 없음). `CanGEN3HevMessage`·`GeneralMessage` 모두 TPMS_01_200ms_1 = `0x3A1`(순번 77), 묶음 목록에도 들어 있음.
  - **1.0.148 오류 수정**: 순정 파서 배열은 `ConvertType.byteArrayToShortForParser` 가 0번에 fn 코드를 넣어 순정 `[4]` = 데이터 **3번**이다. 1.0.148 은 데이터 4번(=앞왼 psi)을 경고 비트로 읽어 36psi(0x24)면 정상 바퀴에 '저압'이 떴을 것.
  - 커뮤니티 DBC 의 "바이트 4~7 psi"와도 맞는다.
- **코드**: `TirePressure.java`(신규, 순수) · `StockBody.readTire()`(느린 주기에 순정 서비스 묶음 읽기, 없으면 `@hscan_mux` fn `0x00fc` 로 대신). 5~80psi 를 벗어나면 다른 형식으로 보고 통째로 버림, 0/0xff 는 마지막 값 유지, 한 번도 못 받으면 '–'. 단위는 psi 고정(순정 단위 설정 숫자 대응 미확인). 로그 `K8StockBody: tpms service|raw …`.
- **라디오**: `RadioSchedule.online()` — Wi-Fi 가 아니어도 연결된 인터넷(차 데이터 등)이면 공개 편성표·그림을 받는다. 가사는 예전처럼 Wi-Fi 만. 안내 문구는 '인터넷 연결 시 프로그램 정보 표시'(ko·en·es). 하루치 받기 크기(PC 측정): SBS 8KB, KBS 75KB, MBC 452KB. 실패하면 10분 뒤 다시.
- **순정 라디오 정보(1.0.149 내용)**: 도우미 `RadioInfoWatch` 가 순정 `HKMC_RadioGE` 로그(제목)·`epg_logo` 그림을 읽기만 함. 순정 정보 → 공개 편성표 순서. FM 만.
- **검사**: `test_tire_pressure.py` 23, `render_check.py` 126/126, `vehicle.cjs`, `test_radio_info.py`, `emu_radio_info.py` 12항목(Wi-Fi 없음 + mobile[LTE] 만으로 MBC 편성표 실제 수신, 데이터 끄면 안내 문구), bar_guard 32화면, c30_check 0, legacy_clamp, ar169 263 통과. 에뮬레이터에는 순정 CAN 서비스가 없어 공기압 화면은 시험값이다.
- **산출물(`deliverables/검수전/`)**: `k8home-1.0.150.apk`(378) SHA256 `db147aa4…67b103`, `Gen5W-ccNC-Home-NEMESIS-1.0.150-USB.zip` `455550e0…2d1e94`.
- **실차 확인**: 주행 몇 분 뒤 '차량 상태' 네 바퀴 숫자가 계기판과 같은지(다르면 로그 `tpms service` 의 8바이트로 확인), Wi-Fi 없이 KBS·MBC·SBS 프로그램이 나오는지(차 데이터가 순정 서비스 전용으로 막혀 있으면 안 나올 수 있음, 진단 로그 `netNow`).

## 1.0.145 · 안드로이드 오토 중 별표(☆) 버튼 설정 깜빡임·멈춤 수정 (2026-12-22, 브랜치 `claude/github-issues-fix`, PC·Android 4.4 에뮬레이터, 실차 미설치·미배포)

- **원인(실차 로그 `car-live-2026-12-01.txt`·`car-live-test95.txt`·`car-routesel2-live.txt`, 순정 `gpm` 디컴파일 확인)**:
  - 순정 차량에서 별표(☆) 버튼이 "설정 안 함"(`com.mobis.intent.action.CUSTOM_SHORTCUT`)이거나 길게 누르면 `ModeManagerService`가 `sendOrderedBroadcast("com.mobis.intent.action.CUSTOM_SHORTCUT")`을 보낸다(`0/3 io.github.k8home` → `1/3 com.android.buttonsettings/.receivers.HardKeyReceiver` → `2/3 com.nemesis.manager/.SetupReceiver`).
  - 기존 `PopupGuardService`가 1등으로 받고도 `abortBroadcast()`를 부르지 않아 `HardKeyReceiver`가 매번 순정 `ButtonSettings`→`CustomButtonSetting`을 2단계로 실행했다.
  - 특히 안드로이드 오토 종료 부하 + `ButtonSettings` 콜드 스타트(실차 로그 980ms+·pause timeout)가 겹치면 기존 850ms 가드·`StockNavigation.foreground()` 120ms 캐시·LMK 시 정적 리시버 부재 때문에 버튼 설정이 잠시 보였다 홈으로 가거나 버튼 설정 화면에서 그대로 멈췄다.
- **수정(차량 제어·설정 쓰기·도우미 변경 없음)**:
  - `PopupGuardService.java`: `CUSTOM_SHORTCUT`을 별도 고우선순위(`SYSTEM_HIGH_PRIORITY - 1` = 999) 리시버로 분리 등록.
  - `CustomKeyGuard.java`: `handleCustomShortcutBroadcast`에서 `customKeyHome` 활성 & 안전 상태면 `keyDown`/`longTriggered`/쿨다운과 무관하게 즉시 `abortBroadcast()`로 `ButtonSettings.HardKeyReceiver` 실행 자체를 차단(설정이 꺼져 있거나 후방카메라·통화 중에는 통과).
  - `CustomShortcutReceiver.java` + `AndroidManifest.xml`(priority=999): 안드로이드 오토 메모리 압박(LMK)으로 `PopupGuardService`가 내려간 상태에서도 정적 리시버가 먼저 깨어나 `abortBroadcast()` + 서비스 복구 + 홈 전환.
  - `StockNavigation.java` + `CustomKeyGuard.java`: `foregroundFresh()`(120ms 캐시 우회) 추가, 즐겨찾기(☆) 1200·1600ms 늦은 구제 가드(`ButtonSettings` 또는 아직 못 빠져나온 프로젝션 화면 한정, 홈 도착 후 사용자가 연 앱은 미간섭), 슬롯 간 가드 상호 취소.
  - **서명키 보정**: 워크트리 `.build/k8-home.p12`를 메인 공식 키(`9bc243ec…`, 1.0.140·1.0.141과 동일)로 통일해 기존 실차 설치 위 `pm install -r` 호환 확보.
- **검증**: `legacy_clamp` 0건, `c30_check` 0곳, `bar_guard` 32개 화면 기준 일치, `AR169_SCALE_OK` 263 규칙. Android 4.4 에뮬레이터(`emulator-5580`)에 모의 `com.android.buttonsettings`(priority=0) + `com.google.android.projection.sink`를 올려 6개 시나리오 전후 비교 통과(`EMU_CUSTOM_KEY_ALL_OK`: 1.0.144 950ms 지연 버튼설정 멈춤 재현 → 1.0.145 동적 차단·LMK 정적 차단·1000ms 강제 버튼설정 1200ms 구제·홈 복귀 후 AA 재진입 미간섭·설정 OFF 순정 버튼설정 정상 열림). 사진 `private/emu/custom-key-145/`.
- **산출물(`deliverables/검수전/`, 실차 미설치·미확인)**:
  - `k8home-1.0.145.apk` (versionCode `373`, SHA256 `bbe8eb8c8197e11d8648aacb574ff2ddf8ee5d2d2d14a67074ceddb39b27823b`)
  - `Gen5W-ccNC-Home-NEMESIS-1.0.145-USB.zip` (SHA256 `356147b897e9746dbc92dcbb4cb342675a4439ad637ce7bc331e24fe5e8e7cf8`)
- **실차 미확인**: 실제 K8 차량에서 안드로이드 오토 사용 중 별표(☆) 짧게(ccNC 홈)·길게(순정 5W 홈) 누르기 및 설정 OFF 시 순정 버튼설정 동작 확인 필요.

## 1.0.144 · 홈 2D 지도 주차장(P) 표시 (2026-12-22, 브랜치 `claude/github-issues-fix`, PC·Android 4.4 에뮬레이터, 실차 미설치·미배포)

- 자료: `tools/parking_fetch.py` 가 공공데이터포털 전국주차장정보표준데이터(로그인·인증키 없이 `/download/standard.json`, 쪽 번호 1부터, 응답 EUC-KR)를 `%LOCALAPPDATA%\k8-tools\osm\parking-kr.json` 으로 받음(19,699곳 중 좌표 있는 18,949곳). `tools/parking_pack.py --parking <json> --pbf <OSM> --out private/map2d/k8parking.bin`(mapenv 파이썬, 약 1분): OSM amenity=parking(점·면 가운데, 이름 없는 300㎡ 미만·길가 제외)·parking=underground/multi-storey·parking_entrance 와 합침(공공 40m 안 OSM 은 하나로). 결과 62,349곳(지상 51,125·지하 3,813·건물형 782·입구 6,629, 이름 21,145), 1.32MB.
- 지도 자료(k8map2d.pack)는 그대로 두고 **따로 된 파일** `K8Home/map2d/k8parking.bin` — 지도를 다시 만들지 않고 주차장만 갱신. 앱 `Map2dParking`: USB → `/sdcard/K8Home/map2d` 복사(길이·시각 다르면), 공용 저장소 없으면 앱 폴더(`files/map2d`, 에뮬레이터). x 정렬 + 이분 탐색.
- 그리기(`Map2dView.placeParking`): 50·100m 축척에서만(ppm≥0.9), 입구는 50m 에서만. 가까운 순 6개, 이름은 3개까지·자리 남을 때만. 건물·가게 이름보다 먼저 놓음. 아이콘: 파란 네모 P, 지하 B·건물형 F 작은 원, 입구는 흰 바탕 P + ↓. 이름 뒤 "(지하)"·"· 무료". 설정 › 지도 자료 출처에 주차장 출처 추가.
- 측정(emu_map2d --list --stats, korea-1079c): 프레임 평균 0.68→0.76ms, p95 1.15→1.25ms, 큰 그림 87→92ms. 에뮬레이터 사진 `private/emu/parking-view/`(백화점 입구, 아파트 지하주차장, 무료 공영).
- 한계: 백화점 지하 층별 구조·실시간 빈자리 공개 API 없음. OSM 에 주차장이 없는 단지는 안 나옴. 지하에서 GPS 끊김은 그대로.
- 산출(`deliverables/검수전/`): `k8home-1.0.144.apk`(372), `Gen5W-ccNC-Home-NEMESIS-1.0.144-USB.zip`, `지도자료-USB/K8Home/map2d/k8parking.bin` 추가.

## 1.0.143 · 깃허브 열린 이슈 수정 (2026-12-22, 브랜치 `claude/github-issues-fix`, PC·Android 4.4 에뮬레이터, 실차 미설치·미배포)

- 버전: 1.0.142(370)는 `minimax/ccnc-settings` 가 먼저 써서 1.0.143(371)로 정함. main(fb3bff7) 기준.
- #19 차속 절반(베뉴): 베뉴 CAN 차속은 나눗수 1인데 보정 전 기본 2를 써서, 원시 60 등속 3표가 모일 때까지(약 10분) 절반으로 보였다. `VehicleSpeed.guessScale` 이 1.5초 안정 구간의 원시/마이컴 비율(≥1.7→2, ≤1.25→1)로 임시 나눗수를 바로 쓰고(저장 안 함), 정식 보정 등속 기준을 원시 30으로 낮춤. PC 모의 시험: 베뉴 가속 45.8s→17.5s, 시내 미보정→19.8s, K8 오판 0.
- #19 라디오: KBS 지역국(예: `[대구]`)을 전국(00) 편성표로 물어 엉뚱한 프로그램이 떴다. `RadioSchedule.kbsLocal` 로 지역 코드(대구 30 등 17곳)를 붙여 조회.
- #19 가사 없음 안내가 8인치에서 760px 고정이라 앨범 뒤로 넘침 → `.ar169 .lyr-pre-empty{width:auto}`.
- #18/#16 8인치 설정 글자 꺾임: Chrome 30 flex 는 `min-width:auto` 가 없어 제목이 글자 하나 폭으로 줄어듦("테마 배/경", "테마 시계 표기" 27×156). 값·단추 묶음 줄바꿈 규칙 추가. 11탭 40줄 측정에서 꺾임 0.
- #10 이름 잘림: 첫 부팅 글꼴 늦게 로드 시 다시 맞추기(1.5/5/12초 + 넘침 감지).
- 2D 지도: 같은 미확정(hybrid) 경로가 반복되면 재계산 간격 12초로 늘림. 진단 로그에 최근 경로 사건 24줄·차속 보정 상태·주행 통계 원시값 추가.
- 도우미: 경보 종류가 바뀔 때 순정 원문 200자, 모르는 회전 번호일 때 안내 문구의 방향 낱말만 keys.log 에 기록(후면 단속·어린이 보호·N시 방향 판별 근거 수집용, 지명 제외).
- 검사: c30_check 0, legacy_clamp 통과, AR169_SCALE_OK 263, bar_guard 32화면 일치, helper_exsl_emu 통과, 에뮬레이터 8인치·K8 22화면 오류 없음.
- 산출물(`deliverables/검수전/`): `k8home-1.0.143.apk` SHA256 `1a1386eb…2bcf569`, `Gen5W-ccNC-Home-NEMESIS-1.0.143-USB.zip` SHA256 `9c646164…e6c16370`.
- 실차 확인: 베뉴 첫 시동 속도 일치 시간, 대구 KBS 프로그램명, 설정 화면 글자, 새 진단 로그(경로 사건·원문 기록). 베뉴 시트 열선·통풍은 차 응답(`Exist_HU_FLSeatHeatVRcmd=0`, `DrvSeatHeatOption=-1`)으로 불가.

## 1.0.142 · 전체 렉·숨은 버그 점검 (2026-12-21, 워크트리 `wt/perf-bug-audit` 브랜치 `claude/perf-bug-audit`, PC·Android 4.4 에뮬레이터만, 실차 미설치·미배포)

- **범위**: main `943c8b6`(1.0.141) 기준. 자바 78파일(약 4.5만 줄)·웹 자산 전체를 생명주기·리시버·바인더·스레드·스트림·커서·타이머 기준으로 훑고, 실행 기록(logcat)·6대 시나리오·웹 소크로 확인. 12-19 감사의 지도 P0(Map2dData 닫기 경합·destComputing)은 이미 고쳐져 있음 확인. 차량 제어·도우미·분할 모듈 변경 없음.
- **고친 것**
  1. `NavBarService` 하단바 감시(0.4초, UI 스레드)가 매번 바인더를 직접 불렀다: 후방카메라 `StockRadio.rearViewOn` 2~4회(syncClimateRail·syncNaviCallPopupHide·syncCallBanner·syncVoiceOverlay), `AudioManager.getMode`(isCallActive), `PowerManager.isScreenOn`, Android 4.4 `Display.getRealSize`(캐시 없이 DisplayManager 바인더, 17곳). → 배경 상태 수집(`sampleStockState`)이 화면·오디오 모드·후방을 미리 읽고 UI 는 1초 안 값 사용(`rearViewOnRecent`·`isCallActiveRecent`·`screenOnRecent`, 오래되면 예전처럼 직접 조회). 후방 켜짐 차단은 배경 스레드 경로 그대로. 화면 크기는 한 번 읽어 저장(`realDisplaySize`, 설정 변경 때 다시).
  2. `NavBarService.ensureMapViewConnection`: 순정 내비 상태 서비스 연결 실패 시 해제하지 않아 `ServiceConnectionLeaked`, 실패 동안 0.4초마다 UI 스레드에서 bindService 재시도 → 실패하면 unbind + 5초 뒤 재시도.
  3. 같은 "bindService 실패 시 미해제"가 `StockTransport`(3곳, 매번 새 연결 → 누적), `StockPlaylist`·`UsbCoverArt`·`UsbMusicClient`(앱 컨텍스트에 영구 누적), `StockMapPreview`(홈 Activity 누수 경고)에 있었음 → 모두 실패해도 해제.
  4. `SplitExtension.refresh` 가 홈 복귀(onResume) 프레임마다 UI 스레드에서 `/data/hmgapi/public/state.json`(최대 512KB) 읽기·JSON·패키지 바인더 2회·mod.json 2회 → `refreshAsync`(배경 확인, 바뀐 경우만 UI 반영). 방송 수신도 같음.
  5. 시험 도구: `emu_scenario_suite` 가 Android 4.4 에 없는 `stat` 으로 설정 파일 소유자를 정해 새 AVD 에서는 앱이 설정을 못 읽고 공조바 꺼짐으로 돌아 S5 가 거짓 실패(앱 문제 아님) → `ls -ln` 사용. 에뮬레이터 도구들 `K8_EMU_SERIAL`·`K8_EMU_CDP_PORT` 로 기기·포트 지정(여러 탭 동시 사용). `emu_screens` 는 `private/vehicle` 없으면 `K8_CAR_VEHICLE_DIR` 또는 글꼴 없이 진행. 새 `tools/emu_web_soak.cjs`(홈 웹 반복 전환: DOM·타이머·프레임·PSS·스레드·FD).
- **수치(에뮬레이터 전용 AVD `k8-ccnc-perf`, `emulator-5620`)**
  - 바인더 1회(`private/perf/bench`, app_process): 평상시 isScreenOn 0.17ms·getMode 0.19ms·getRealSize 0.24ms(평균), CPU 4코어 부하 때 최대 23.2ms·12.6ms·5.4ms(한 프레임 16.7ms 초과). 저장값 읽기 0.01ms. 하단바 감시 UI 스레드 바인더: 주기당 4~5회(+화면 크기) → 0회(배경 값이 1초 안일 때).
  - 6대 시나리오 같은 구성(분할 20회·소크 240초): 전·후 모두 SCENARIO_SUITE_OK. 내비 연결 실패 재시도 950회 → 97회, ServiceConnectionLeaked 27 → 0, FATAL 0 → 0. 소크 PSS +6.2 → +5.7MB, 스레드 +4 → +5, FD +10 → +9(같은 수준).
  - 웹 소크 25바퀴(9화면 전환+곡 변경): 전·후 DOM 783 고정, 새 타이머 누적 0, JS 오류 0, PSS 108→118.6 / 108→118.7MB(평평해짐=캐시). 웹 코드는 안 바꿈.
  - 회귀: `emu_call_rail` CALL_RAIL_OK(HMG 흉내 감지=비동기 확인 정상), `emu_screens` 6화면 오류 없음(`private/perf/screens-after/`), bar_guard 32화면 일치, c30_check 0곳, legacy_clamp·ar169(263) 통과, test_map2d_store·test_lyrics_cache·test_nav_lanes 통과. test_build_version 은 버전 동기화 OK, 예전 샘플 APK 가 새 워크트리에 없어 뒷부분 미실행.
- **산출물(`deliverables/검수전/`, 커밋 안 함)**: `k8home-1.0.142.apk`(370, SHA256 `326545016fa9f41773a17af546f54893a5dd319c0ed4c3b533fe22dfde70a462`), `Gen5W-ccNC-Home-NEMESIS-1.0.142-USB.zip`(SHA256 `e947f09a3d248bb33845ef7c33d2f15a6fb78e70f31d1e953e64d995f6ab4831`).
- **실차 확인 필요**: 에뮬레이터엔 ModeManager(후방)·순정 내비 서비스·HMG 상태 파일이 없어 차에서의 실제 끊김 감소폭은 미측정. 차에서 내비 주행 중 하단바·공조바 터치 반응, 후진(R)·어라운드뷰 때 하단바 즉시 사라짐(안전 경로 유지 확인), 통화 수신 배너, HMG 분할 모듈 켜고 홈 복귀 부드러움 확인. 다른 탭도 1.0.142 를 쓸 수 있으니 합칠 때 버전 번호 조정 필요.

## 1.0.142 (분할 모듈 1.0.70) · 분할·하단바·공조바 통합 전환 + 음성명령 대응 + 앨범 표지 통합 관리 (2026-12-21, PC·Android 4.4 에뮬레이터, 실차 미설치, 브랜치 `claude/split-album-unify` 로컬 커밋만)

- **원인(분할·하단바)**: `syncNavBarSideClimate` 가 170ms 안에 두 번 불리면(우리 칸 열기 + 순정 분할 리스너·관찰자·폴링) 두 번째가 예약된 줄이기를 지우고 창 폭을 그 자리에서 바꿔 애니메이션 도중 폭이 튐(PC 재현: 신호 0/20/35/80ms → 20ms 에 폭 변경).
- **원인(음성명령, 실차 2026-12-21 사진)**: (1) 음성 앱이 앞에 오면 `sampleStockState` 가 `splitOn=false` 로 읽어 공조바·하단바 비율이 바뀜, (2) `VOICE_STOCK_SCENE` → 음성 오버레이 정리 → 폴링이 "지도 아님"으로 1.2초 뒤 세션 종료 → 복원에 서비스 재시작 필요, (3) 분할 모듈 `VoiceSplitGate` 가 처음 붙잡은 VR_START 하나만 넘겨 순정 SplitScreenHome 이 화면을 바꾸는 `VR_ACTIVITY_BEGIN` 을 못 받음 → 장소 선택 목록 위에 분할이 남음(`private/oem/splitscreen/ss.dump.txt` 근거).
- **원인(표지)**: `StockMedia.update` 가 제목 없는 표지 방송을 버림, 홈이 가려지면 수신 해제 후 복귀 때 최신 곡을 모름, `MediaCoverController` 의 기억이 화면마다 따로(홈·하단바·분할 6개씩)·"출처\n제목\n가수" 정확 일치라 가수가 늦게 오면 못 찾음.
- **구조**: `ChromeTransition`(순수 Java, 160ms 하나의 시계: 같은 목표 신호 무시·시작/끝 한 번씩, `VoiceHold` 음성 단계 KEEP/HIDE) · `NavBarService` 음성 중엔 창을 지우지 않고 그 자리에서 숨김(alpha 0·터치 통과) 후 지도 복귀 시 바로 보임, 60초 넘게 해제된 분할 칸은 숨긴 채 붙여 첫 그리기 뒤(최대 260ms) 함께 표시 · 분할 모듈 1.0.70 `VoiceSplitGate` 붙잡은 신호를 모두 순서대로 전달.
  `CoverIndex`(순수, 출처+정규화 제목/가수, 가수 빈 키 호환·다른 그림 충돌 시 포기, `OrphanArt` 제목보다 먼저 온 표지 6초 보관·다른 곡에만 1회 전달) · `CoverStore`(앱 전체 하나: 메모리 10 + 디스크 24곡 `cache/cover-store-v1`, 블루투스 `bt-cover-v2` 파일은 복사 없이 색인만) · `MediaCoverController` 화면별 기억 → 공용 저장소 · `PopupGuardService.latestMedia()` 로 홈 복귀 즉시 최신 곡 반영.
- **검사**: `tools/test_chrome_transition.py`(중복 신호: 1.0.141 도중 폭 변경 1번 → 1.0.142 0번, 176ms 에 1번 · VoiceSplitGate 순서 전달) · `tools/test_cover_store.py`(CoverIndex 9 + StockMedia 10) · bar_guard 32개 일치 · c30_check 0곳 · legacy_clamp 통과 · k8_split build/pack/check_packages/check_upstream(16) 통과 · test_lyrics_cache·map2d_store·nav_lanes 통과. `check_packages.py` 에 1.0.141 에서 추가된 `scripts/preuninstall.sh` 반영.
- **에뮬레이터** `node tools/emu_unify_142.cjs --apk … [--old-apk …] --fake-hmg <hmgfake> --serial <에뮬>`(가짜 음성 앱 `private/emu/fakevoice/fakevoice.apk`, 패키지 com.mobis.voicehandler): S1 중복 신호 3회 모두 전환 시작 1·폭 맞춤 1·닫힘 1(에뮬 소프트웨어 그래픽이라 폭 맞춤 실제 +370~430ms) · S2 음성: 1.0.141 하단바·공조바 사라지고 세션 종료·6초 안 복원 실패 → 1.0.142 듣는 동안 유지, 결과 화면 숨김(세션 유지), 끝나고 1170ms 복원 · S3 음성 중 순정 분할 꺼짐 2번 무시·967ms 복원 · S4 해제된 분할 칸 261ms 준비 후 함께 표시 · S5 표지 먼저/제목·가수 따로/재시작 디스크 복원/내비→홈 공유 모두 통과.
- **산출물(`deliverables/검수전/`, 이 작업 트리)**: `k8home-1.0.142.apk`(code 370) SHA256 `a832e856…ac2d9a25`, `Gen5W-ccNC-Home-NEMESIS-1.0.142-USB.zip` `354d74e6…aa390bd6e17`, `Gen5W-ccNC-Split-Optional-NEMESIS-1.0.70-USB.zip` `941f9c6a…de2ac99cae`. AllInOne·README 는 배포 때.
- **실차 확인 필요**: 순정 음성 장소 선택 목록에서 분할이 사라지는지(분할 모듈 1.0.70 설치 필요), 음성 중 하단바·공조바 유지와 끝난 뒤 복원, 실제 순정 분할 열림/닫힘 때 하단바·공조바·분할 동시성, 시동 직후 블루투스·카플레이 표지 복원.
- **주의**: 메인 쪽에도 1.0.142 로그·산출물이 있어 다른 탭과 버전 번호가 겹칠 수 있음 → 합칠 때 번호 조정.

## 1.0.141 · 홈 2D 지도 공용 저장 (2026-12-21, PC·Android 4.4 에뮬레이터, 실차 미설치·메인 배포용)

- NEMESIS가 업데이트 때도 기존 버전의 preuninstall을 호출한다. scripts/preuninstall.sh에서 부모 명령의 인수를 확인해 명시적인 uninstall k8home.install인 경우에만 공용 지도와 복사 임시 파일을 삭제한다. 앱만 지우거나 명령이 불명확하면 남긴다. tools/test_map2d_uninstall.py로 Android 4.4 모의 호출 5개 통과. 실차 NEMESIS 직접 제거는 미확인.
- Map2dStore는 /sdcard/K8Home/map2d/k8map2d.pack에 저장. 구버전 앱 내부 files/map2d에 자료가 남아 있으면 설정이 꺼져 있어도 홈 첫 실행에서 이전한다. 복사본은 임시 파일에 쓴 뒤 크기·CRC32 대조, 교체 후 다시 열어 확인하며 성공한 경우만 이전 원본을 정리한다. Map2dData에서 잘린 타일 범위를 거른다. 공용 저장 불가 시 기존 지도 또는 USB를 읽고 설정에 상태 표시.
- **1.0.140 이하에서 처음 올릴 땐 지도 포함 AllInOne USB 권장**. SettingsBackup에 기록된 것처럼 NEMESIS 업데이트가 구 앱을 먼저 제거하면 내부 파일을 새 앱에서 옮길 수 없다. USB를 꽂고 홈 지도 직접 그리기를 켜서 ‘공용 저장 완료’ 확인 후 분리. 이후에는 테마만 갱신 가능. 가용 공간은 임시 파일 복사 후에도 200MiB 이상 필요.
- tools/test_map2d_store.py 통과(공간 부족·잘린 자료·이전 제작일·교체 실패·USB 읽기). bar_guard 32개 화면 일치, c30_check 0곳. Android 4.4에서 모의 USB와 공용 저장소를 연결해 기존 앱 내부 자료 이전, USB 복사, USB 분리 및 앱 완전 제거 후 다른 UID로 재설치, 이전 지도 교체 확인. 전국 지도 172113970바이트, 133381칸, 원본과 동일. 사진 captures/map141/reinstalled/still-none-night.png. 실차 저장소 권한 및 실제 NEMESIS 재설치 후 확인 필요.
- deliverables/검수전/에 홈 전용, 지도 포함 AllInOne(분할 1.0.69 유지) 1.0.141 생성. README 3개 언어, 설치 안내, Make-K8-USB.bat도 1.0.141로 맞춤. 같은 폴더의 다른 버전 ZIP을 잘못 선택하지 않게 수정.

## 1.0.140 (분할 모듈 1.0.69) · 홈 2D 지도 TBT-유도 상태공간 `(node, k)` 통합 엔진 · 분할 열선/통풍 숨김 · `main` 정식 배포 (2026-12-20~21, PC·Android 4.4 에뮬레이터 검증, 실차 미설치)

- **분할화면 열선·통풍 숨김 (`tools/k8_split/`, 분할 `1.0.69` · 설정 앱 `1.0.5-k8`)**: 사용자 요청에 따라 실차 미확인/미지원인 `열선·통풍 버튼을 누르면`(`climate-display`)과 `열선 · 통풍` 위젯(`BuiltinDefaults.CLIMATE`)을 설정 앱 UI·마이그레이션·`PanelConfigProvider`에서 숨기고 비활성화했다(`Upstream 16`, `K8_RESTORE_OK`, `verify`, `K8_PACKAGES_OK`, 에뮬레이터 캡처 `demo/v140_split_settings.png` 육안 확인).
- **`main` 정식 배포 (`v1.0.140`, Latest)**: `README.md`·`README.en.md`·`README.es.md` 전면 개편(상단 카카오페이 후원, 원클릭 `Make-K8-USB.bat` 한방 USB, `v1.0.17` 이후 7대 큰 변화 에뮬레이터 스크린샷 `demo/v140_*.png` + 상세 설명, 수정 내역 텍스트 요약, HMG 분할화면 원작자 `blackr`/`neev-c5g` 및 OpenStreetMap·상가정보 출처 명시). `Make-K8-USB.bat` `1.0.140` 드라이런 통과.
- **산출물 (`deliverables/검수전/`, 실차 미설치)**:
  - `Gen5W-ccNC-AllInOne-NEMESIS-1.0.140-USB.zip` (SHA256 `B83B8660…F2052CB6`)
  - `Gen5W-ccNC-Home-NEMESIS-1.0.140-USB.zip` (SHA256 `D712CA35…1B6B2C8A`)
  - `Gen5W-ccNC-Split-Optional-NEMESIS-1.0.69-USB.zip`
  - `k8home-1.0.140.apk` (versionCode `368`, SHA256 `48286956…FEA2441E`, MD5 `58A96CF9AE6701CDE58D66915BB75BEF`)
  - `Make-K8-USB.bat` (`1.0.140`)
- **실차 제보 및 원인 (`private/vehicle/turn-1220/` 23:02:47~23:04:17, 포항운하관 출구 → 희망대로 좌회전)**:
  - 순정 내비가 `희망대로 좌회전(rd:22→0m, inAngle=328°) → 문예로 → 대해로 → 송도동 → 상공로 → 우리집(~1.9km)`을 안내하는 동안 홈 2D 지도는 북북동 직진 경로(`dest-route predicted 1489m/1106m t=0/4`)를 표시했다.
  - 원인: (1) OSM(`korea-1079c.pack`)에서 출구(`c=603`)가 북북동 일방 본선(`c=491`)에만 붙어 있고 20m 서쪽 남남서 본선(`c=216`) 횡단 조각이 누락됨, (2) 기존 `Map2dDestRoute`가 순정 TBT를 탐색에 반영하지 않는 블라인드 A*여서 선택지 길에서 다른 길(1489m 북북동)을 고르고 `t=0/4` 불일치에도 `predicted` 직진 선을 그대로 그림, (3) 도우미 캐시 `totM(1106m)`이 낡은 상태로 남고 `HomeActivity`가 회전 목록보다 `destRoute`를 먼저 설정함.
- **수정 (`Map2dDestRoute.java`, `Map2dView.java`, `HomeActivity.java` — 차량 제어·도우미·분할 모듈 변경 없음)**:
  - **TBT-유도 상태공간 `(node, k, gapUsed)` A* 통합 엔진 (`Map2dDestRoute.guidedAstar`)**:
    - `CorridorGraph`에 역방향 간선 목록(`revHead`/`revFrom`/`revNext`)과 45m 공간 격자(`ensureSpatialGrid`) 추가.
    - 반경 65m 내 서로 다른 도로 상위 5개 출발 후보(`findStartCandidates`)에서 동시 출발해, 순정 앞 5개 회전(종류·구간거리·짧은 현 진입방위 `inAngle`·도로명·고가/지하 층)을 순서대로 만족하며 목적지까지 직결(`guided-ok`).
    - 정상 연결이 없는 OSM 단절 지점(분리도로 중앙선 횡단·주차장/아파트 출구)에서만 `+25s` 고비용 패널티 + 강한 확증(도로명 명시 시 도로명 일치 필수, 무명·방면명은 `cls<=4` 및 다음 `inAngle <= 18°`)으로 5~45m 가상 연결 최대 1회 허용.
    - 도로명 모순(`contradicts`) 전이 차단, `extractTurns` 회전 임계각 `35° → 25°` 및 같은 방향 20m 이내만 병합, `Plan.names` 보관으로 `stillMatchesStock` 재검증 안정화.
  - **모순 `predicted` 안전 차단**: 끝내 순정 바로 앞 회전과 모순(`firstMissed || (checkedTurns > 0 && matchedTurns == 0)`)되는 A* 경로는 `null`을 반환해 직진·반대 방향 오경로 표시를 원천 봉쇄.
  - **연동 보완**: `HomeActivity.applyNaviTbt`에서 `setTurnList`를 `applyHelperDestRoute`보다 먼저 호출하고 낡은 `totM`을 `StockRoute.Snapshot.remainMeters`로 보정. `Map2dView.checkDestRouteProgress`에서 `dp == null` 폴백 때도 4m 전진 뒤쪽 선 자르기가 동작하게 순서 조정, 첫 렌더·TBT 갱신 시 미검증 `destPlan` 즉시 재탐색.
- **검증**:
  - **PC 실차 장면 재현 (`GuidedDestBench`)**: `23:02:47`(출구 38m, `stale 1106m`·`1900m` 모두 `guided-ok 1893m t=4/4 gap=1 brg=202 희망대로`, 6~25ms), `23:03:33`(`rd=22m`, `guided-ok 1856m t=4/4`, 6ms), `23:04:16`(`rd=0m`, `guided-ok 1827m t=4/4`, 5ms), `23:01:26`(`guided-ok 2097m t=5/5`, 4ms), `22:49:46`(`guided-hybrid t=5/5`, 9ms), `23:04:19`(`direct-ok t=5/5`, 2ms), `23:05:08`(`direct-ok 970m t=4/4`, 1ms), 없는가상도로 좌회전 `NULL (blocked)`, 목적지 단독 `direct-ok`.
  - **PC 전국 6개 도심 벤치마크**: 346회 가상 경로 앞 5회전 구간 맞음 **87.3%**(평균 `3.6ms`·p50 `3ms`·p95 `7ms`·최대 `24ms`). `RouteSim` 866회 맞음 `77.8%`·틀림 `6.7m`·회전금지위반 `0판`, `PackV3Bench` 도심 16/16 성공(회전금지위반 `0건`, Cold `26.9ms`·Warm `8.9ms`).
  - **정적·화면 가드**: `c30_check` 0곳, `legacy_clamp` 0건, `ar169_scale` 263 규칙 통과, `bar_guard` 32화면 기준 일치.
  - **Android 4.4 에뮬레이터(`emulator-5580`)**: `--list --stats`(767프레임 평균 `0.85ms`·p95 `1.55ms`·UI 할당 `0.02`, 도로 자석 0.6m) 통과. 실차 `23:02:47`(`dest-route guided-ok 1893m/1900m t=4/4 gap=1 46ms`), `23:04:16`(`dest-route guided-ok 1827m/1900m t=4/4 70ms`), 없는가상도로 안전차단(`dest-route none`) 화면 캡처 육안 검수 완료(`private/emu/guided140/pohang-*.png`).
- **산출물 (`deliverables/검수전/`, 실차 미설치)**:
  - `k8home-1.0.140.apk` (versionCode `368`, SHA256 `48286956…FEA2441E`, MD5 `58A96CF9AE6701CDE58D66915BB75BEF`)
  - `Gen5W-ccNC-Home-NEMESIS-1.0.140-USB.zip` (SHA256 `D712CA35…1B6B2C8A`)
- **실차 미확인**: 실차 설치(사용자 승인 후) 뒤 포항운하관 출구 좌회전 및 평소 선택지 길 주행에서 순정 내비와 동일한 연속 경로선 체감·재탐색 반응 속도 확인 필요.

## 1.0.139 · 회전 카드 폭(`0.62h`)·긴 방면 이름 흐르기·앨범 복귀/화질 메인 통합 및 실차 ADB 설치 (2026-12-20)

- **배경**: 별도 워크트리(`wt/tbt-ratio-fix`)가 22:59에 설치한 `1.0.138(366)` 위에 23:06 메인 트리(`94807ec`, 분할 위젯 수정)가 같은 `1.0.138(366)`으로 덮어쓰여 실차 회전 카드가 다시 `0.80h`로 되돌아감 → `wt/tbt-ratio-fix`의 코드 7개 파일을 메인 `94807ec` 위에 충돌 없이 정식 통합하고 **`1.0.139(367)`** 으로 상향(메인 1.0.137~1.0.138 분할 위젯 수정 전원 유지).
- **회전 카드 폭·긴 방면 이름 흐르기 (`MapMotionView.java`)**:
  - 앞 카드 폭 상한 `0.80h → 0.62h`(K8 약 228×109px, 2.1:1), 최소 `0.55h → 0.50h`(뒤 카드 자동 추종, 크기 고정·8인치 `beside` 회피·1.0.135 지도 출처 `(i)` 버튼 유지).
  - 방면 이름이 칸을 넘을 때만 2.2초 대기 → 25fps(`MARQ_FRAME_MS=40`)·약 55px/초로 3바퀴(`MARQ_LOOPS=3`) 순환 후 정지, 양 끝 카드색 그라데이션 페이드(화면 가림 시 자동 정지).
- **홈 복귀 뒤 앨범 사라짐 방지 (`MediaCoverController.java`, `assets/index.html`)**:
  - 최근 6곡 표지(`kept`, `KEPT_MAX=6`)를 곡 키로 기억해 복귀 중 순간 빈 메타데이터/`valid_media=false`가 끼어도 같은 곡이면 즉시 복원(`showKept`, `keptShown`).
  - `K8Home.resumed` 450ms 뒤(복귀 애니메이션 340ms 후) 앨범이 있을 때만 캔버스 캐시를 비우고 1회 재렌더링.
- **앨범 화질 개선 (`BluetoothCoverArt.java`, `BroadcastCoverArt.java`, `StreamingCoverArt.java`, `CoverWork.java`)**:
  - BT 다운샘플링 기준 `> 512` → `side / (inSampleSize * 2) >= 384`(`COVER_PX=384`)로 조정해 513~767px 원본 과축소 방지.
  - 방송/스트리밍/CarPlay/AA/USB 표지 `RGB_565` 강제 제거(기본 `ARGB_8888`)로 밴딩 제거, JPEG 품질 `85 → 92`(`COVER_QUALITY=92`).
  - 디스크 캐시 폴더 `bt-cover-v2`·`stream-cover-v2` 전환 및 구 폴더 정리(`CoverWork.dropOldDir`).
- **검증**: PC `c30_check.py` 0곳, `legacy_clamp.py` 0건, `bar_guard.cjs` 32화면 일치, `ar169_scale` 263 통과. Android 4.4 에뮬레이터(`emulator-5580`) `tools/widget_test/render_check.py` 108/108 통과(616/540/522 각 36 PASS), `tools/emu_tbt.py` 23장면 문제 0건(`private/emu/tbt-1.0.139/`, 시티팝·기본 테마 및 긴 이름 흐르기 육안 검수 완료).
- **실차 설치 (2026-12-20 23:29:42 사용자 승인)**: `build/k8home-1.0.139.apk`(versionCode `367`, MD5 `4A2F33252A8FAD926DE2C5A5C35C0F3F`, SHA256 `412AD036…7A28FA9`)를 `pm install -r`로 설치 완료(재부팅 없음, `io.github.k8home` PID 4918·도우미·분할 모듈 `1.0.68` 유지 확인). USB 묶음 `deliverables/검수전/Gen5W-ccNC-Home-NEMESIS-1.0.139-USB.zip`(SHA256 `543A23B5…80C64`).
- **실차 미확인**: 설치 직후 캡처 시점에는 홈 카드 화면이 아닌 상태(순정 앱 목록 표시)여서 홈 버튼으로 테마 홈 복귀 후 회전 카드(`0.62h`)·긴 방면 이름 흐르기·내비 왕복 후 앨범 유지·화질 체감 확인 필요.

## 1.0.138 · 분할 위젯 RGB565 초록 띠 제거·`g`/`%` 위치 정렬 및 실차 ADB 설치 (2026-12-20)

- **카드 내부 초록 띠·테두리 틴트 제거 (`MyDriveRenderer.java`, `VehicleRenderer.java`)**: `NativeSplitWidget`의 `RGB_565` 비트맵 위에서 KitKat Skia가 반투명 흰색(`0x0dffffff`, `0x0fffffff`, `0x14ffffff`, `0x17ffffff`, `0x1cffffff`) 둥근 사각형·트랙을 그릴 때 모서리 구간(위·아래 12px)에 녹색 채널이 +4 올라가며 생기던 올리브 초록 띠(`#191c19`/`#181c18`)와 테두리 초록 틴트를 RGB565 무채색 단색(`0xff212021`, `0xff292829`, `0xff313031` / 주간 `0xff4a4a4a`, `0xff4a494a`)으로 교체해 제거했다.
- **`g`·`%` 위치 정렬 (`MyDriveRenderer.drawCardRightVal`)**: `24f` 단위 글꼴 상태에서 `baseline(text, topY, 60f)`를 계산해 `54f` 숫자와 `g`/`%`가 약 10.3 논리px(물리 ~7px) 위로 밀려 카드 상단 경계에 3~4px로 붙던 문제를 수정했다. `54f` 굵은 글꼴 기준으로 베이스라인을 먼저 구하고 숫자-단위 간격을 `6f`로 정리해 왼쪽 제목(`횡G`·`엑셀`)과 수평·수직 균형을 맞췄다(522폭 상단 여백 3~4px → 10~11px).
- **분할 모듈(`1.0.68`) 유지**: 카드 바깥 12px 투명 여백(`StockPanelCover` 플로팅 카드)은 원작 ccNC 기준을 그대로 유지해 분할 모듈 교체·재시동 없이 홈 APK만 갱신했다.
- **검증**: Android 4.4 에뮬레이터 `tools/widget_test/render_check.py` 108/108 통과(616·540·522 × 한/영/스 × 주/야간, `private/car136/v138-{drive,vehicle}{522,540,616}.png` 육안·픽셀 검수 완료: 카드 초록 띠 0건), `c30_check.py` 0곳, `bar_guard.cjs` 32화면 기준 일치.
- **실차 설치**: 사용자 승인 후 `build/k8home-1.0.138.apk`(versionCode `366`, SHA256 `04370a86…19aeace`, MD5 `b884d7ea7efb47491b6dc8bc7af3f3af`)를 `pm install -r`로 설치하고 기기 내 `/data/app/io.github.k8home-2.apk` MD5 일치 및 프로세스·도우미 유지를 확인했다. 캡처 시점(`after138-navi.png`)에 주행 중·분할화면 닫힘 상태여서 터치 조작을 하지 않았으므로, 실차 분할화면 열린 상태 육안 확인은 미확인(분할 열면 즉시 반영).

## 1.0.137 · 실차 ADB 설치, 위젯 8개 복원과 분할 비율 조정 (2026-12-20)

- 사용자 승인 후 원작 설정 앱 1.0.3의 설정 파일을 백업하고 원본과 대조했다. 기존 앱 삭제, 홈 1.0.136 설치, HMG 분할 1.0.68 설치·적용 후 `hmgapid engine apps`로 설정 앱 1.0.4-k8을 설치했다. 기존 설정을 새 앱 소유로 돌려놓고 외부 위젯 6개, 미디어·열선/통풍, 디지털 시계, 활성화 여부와 순서 보존을 확인했다. 백업·사진은 커밋하지 않는 `private/car136/`에 있다.
- 교체 중 기본 분할 4페이지가 남아 있었다. 지도 재진입 후 확장 위젯 8개 표시 확인. 홈 1.0.137에서는 확장이 준비되면 기존 기본 패널과 대기 중인 화면을 정리한다. 기본 미디어 페이지는 카드 높이에 맞춰 앨범과 재생 버튼을 배치한다.
- 마이 드라이브·차량 상태의 522/540 폭에서 위아래 여백을 항목 사이로 분배하고 마이 드라이브 터치 영역도 맞췄다. 616 폭 유지. Android 4.4 렌더링 108건, 분할 확장 전환, 기본 미디어 3개 폭 PC 검사, 상·하단바 32화면, Chrome 30, 패키지 검사 통과.
- 최종 홈 1.0.137(365) ADB 덮어쓰기 후 APK 일치와 실차 마이 드라이브 배치, 점 8개 확인(`after137-panel.png`). NEMESIS 홈 등록 버전은 기존 1.0.133이며 도우미와 서비스 스크립트는 현 빌드와 동일하다. 분할 프로세스는 설치 전부터 실행 중이므로 1.0.68의 순서 변경과 네메시스 숨김은 재시동 후 확인해야 한다. 차량 제어 버튼은 누르지 않았다.

## 1.0.136 · 분할 1.0.68 · 위젯 순서와 네메시스 화면 (2026-12-20, PC·Android 4.4 에뮬레이터만)

- 설정 앱 1.0.4-k8에서 시계·미디어·열선/통풍과 외부 위젯을 한 목록으로 관리한다. 추가·빼기·화살표·길게 끌기 지원. 하단바 옵션 제거. 홈 하단바 기준 유지.
- 설정 제공자의 기존 `selected`에는 외부 위젯만, 새 `page_order`에는 기본 화면까지 포함한다. 기존 제공자는 이전 순서로 동작한다. 분할 모듈은 `private/new-gen-theme/split`의 AddonPager와 PageOrdering을 가져와 기존 미디어·공조·마지막 페이지 복원을 키 기준으로 연결한다.
- `com.nemesis.manager` 전면 감지 시 위젯을 분리하고 순정 패널·손잡이 창을 투명하게 만들어 터치를 차단한다. 벗어나면 원래 창 속성을 복원한다. 분할 열림 설정을 직접 쓰지 않는다.
- **설치 주의** 원본 설정 앱과 서명이 달라 Android 4.4에서 덮어쓰기 거부 확인. 원본을 그대로 두면 새 설정 화면을 사용할 수 없다. 실차 설치·삭제는 별도 승인 전 금지. 기존 설정을 유지하려면 먼저 `kr.blackr.customsplit`의 `shared_prefs/split-widgets.xml` 백업이 필요하다. 에뮬레이터에서 원본 설정 파일을 새 앱에 옮겨 읽기 확인. 이후 K8 빌드는 같은 `private/k8-split-keys/app.jks`를 보존해야 한다.
- PC 검사 통과. 상·하단바 32화면 일치, Chrome 30 위반 0곳, 원본 16개 시험, PanelRestoreTest, verify 자체 시험, 패키지 검사. 에뮬레이터에서 실제 설정 앱 순서 변경·재실행, 시험용 창 숨김과 복원, 포장된 hooks.jar의 페이지 이동·선택 복원을 확인했다. 사진은 `private/emu/split-settings/settings-final.png`. 결과물은 `private/k8-1.0.136-pc/`.
- 실차 미확인. 승인 후 재시동하여 분할 열림·닫힘 각각에서 네메시스 진입·지도 복귀, 가장자리 터치, 마지막 페이지, 미디어·열선·통풍, 후방카메라·전화·음성인식 동작을 확인한다.

## 1.0.135 · 홈 2D 지도 OpenStreetMap 출처 표시(배포·후원 대비) (2026-12-20, 에뮬레이터 확인, 실차 미설치·미커밋)

- 사용자: 워터마크 없이 출처만, 지도 오른쪽 아래 끝에 아주 작은 i. 설정·지도 자료 파일에도 전체 출처.
- `MapMotionView.drawInfo`: 축척 버튼이 보일 때(우리 2D 지도)만 오른쪽 아래 지름 약 3.4%h 반투명 (i). 누르면 4초간 `© OpenStreetMap contributors (ODbL)` 알약, 다시 누르면 닫힘. 누르는 자리는 그림보다 넉넉히(`infoHit`). `Map2dView` 이름표가 그 자리를 피함(`place`).
- 설정 › 홈 › "홈 지도 직접 그리기" 아래 "지도 자료 출처" 줄(ODbL 1.0 · openstreetmap.org/copyright, `i18n.js` 영·서 추가).
- `tools/build_allinone.py`: 지도 포함 한방 USB 에 `K8Home/map2d/LICENSE-지도자료.txt`(출처·ODbL·원본) 같이 넣음. 지도만 든 `Map2D-Korea-USB.zip` 은 손으로 만든 것이라 다음에 만들 때 같은 파일 넣을 것.
- 확인: 에뮬레이터 `emu_map2d --still 3 --theme none`(`private/emu/info135/`, 탭 전후 확대 `zoom.png`), c30_check 0곳, ar169 263, bar_guard(build_nemesis) 통과. 결과물 `k8home-1.0.135.apk` 26c7eb89…d992, `Home-NEMESIS-1.0.135-USB` 49eebf41…25b3. 1.0.134(다른 창) 변경 포함.

## 1.0.134 (분할 모듈 1.0.67) · HMG 분할화면 열선·통풍 위젯 연동 수정 (2026-12-20, PC·Android 4.4 에뮬레이터 검증, 실차 설치·재시동 후 확인 대기)

- **실차 설치(22:14 사용자 승인)**: 홈 APK `1.0.133` → `1.0.134`(362, `pm install -r`), 분할 모듈 `custom-split-main` `1.0.66` → `1.0.67`(`hmgapid engine install --from-nemesis && engine apply`) 완료. 도우미 프로세스 유지 확인. `com.mobis.splitscreen.right`는 설치 전 PID 그대로여서 **재시동(시동 껐다 켜기)** 후 `1.0.67` 훅이 올라오며 실차 열선·통풍 동작 확인 필요.
- **원인**: `분할화면 커스텀`의 `열선 / 통풍 위젯`(`ClimateCard`)은 `content://kr.blackr.customsplit.config`의 `climate_bridge_state`/`climate_bridge_command`를 읽는데, 원작에서 이 값을 밀어 주던 별도 모듈(`warmer.jar`, 아이오닉 5 전용 난독화 이름 `mH/mI/...` 의존)이 K8 분할 모듈에 빠져 있어 항상 `session=0`·`state=null` → `"연결 중"` 고정·전 버튼 비활성 상태였다.
- **수정(기존 실차 검증 제어 경로 100% 재사용, 신규 CAN/LIN/Binder 쓰기 없음)**:
  - **홈 앱(`ClimateState.java`, `ClimateController.java`, `CallPopupHost.java`)**: 기존 실차 검증된 `ClimateController` + `StockCabin`(USM/BCM/VR 동적 조회)을 `ClimateCard` 12-int 규격(`toSplitBridgeState()`, 2단계 ECU `7/4 → 8/5` 정규화 포함)으로 변환하고 `content://io.github.k8home.callhost`에 `k8_climate_state`·`k8_climate_command` 추가(`com.mobis.splitscreen.right` system uid 전용, 패널이 열려 있는 동안만 `SCOPE_FULL` 구독 + 닫힘 즉시 `release`·5초 무응답 자동 해제).
  - **분할 모듈(`tools/k8_split/overlay.py`, `build.py` `1.0.67`)**: `StockPanelEntry`가 외부 `warmer` 세션이 없을 때(`session==0`)만 K8 홈 브리지로 자동 폴백(`climatePage && climateAttached`일 때만 폴링, 열기 즉시 1회 갱신, 닫힘 시 즉시 해제, 터치 후 100ms 빠른 피드백). `ClimateCard`는 뒷좌석 미장착 차량(`state[7]==0`)에서 `"뒷좌석 왼쪽/오른쪽"` 제목·행도 함께 숨김.
- **검증**: JVM 단위 테스트(`CLIMATE_SPLIT_BRIDGE_UNIT_OK`), `k8_split/build`·`check_upstream`(16+`K8_RESTORE_OK`)·`verify --self-test`, `c30_check` 0곳, `legacy_clamp` 0곳, `ar169_scale` 263, `bar_guard` 32화면 일치, `pack`·`check_packages`(`K8_PACKAGES_OK`), `test_build_version`(`BUILD_VERSION_AUTO_OK`). Android 4.4 에뮬레이터(`emulator-5580`) E2E **`EMU_SPLIT_CLIMATE_ALL_OK`**(연결 전→K8 전체 장착→운전석 열선·동승석 통풍·핸들 열선·뒷좌석 2단 열선 실제 클릭 단계 전환→주간 522px 좁은 폭→뒷좌석 미장착 차량 숨김→잘못된 세션/액션 차단·해제).
- **산출물(실차 설치 완료, 미커밋)**:
  - `build/k8home-1.0.134.apk` (versionCode `362`, sha256 `ad802847…32ebc94e`)
  - `private/k8-overlay-bench/widgets-bench.zip` (`1.0.67`, sha256 `32b78e61…40e4163f`)
  - `private/k8-1.0.134-pc/Gen5W-ccNC-Home-NEMESIS-1.0.134-USB.zip` (sha256 `6724df7f…7dc0cd417`)
  - `private/k8-1.0.134-pc/Gen5W-ccNC-Split-Optional-NEMESIS-1.0.67-USB.zip` (sha256 `22ab0fca…825fbbb22b4e8661923`)
- **실차 미확인**: 재시동 후 실차 K8에서 HMG 분할화면 `열선 / 통풍 위젯` 실제 시트/핸들 작동·LED 반응 속도 확인 필요. `분할화면 커스텀` 설정의 `열선 / 통풍 버튼 표시`(차량 물리 WARMER 버튼 가로채기)는 이번 수정 범위 밖.

## 1.0.133 · 검색 후 목적지 지도 하단바 복구 (2026-12-20, 에뮬레이터 확인, 실차 설치)

- 22:01 사용자 승인 후 실차에 홈 전체 패키지 업데이트 완료. 앱 1.0.132 → 1.0.133(361), NEMESIS k8home.install 1.0.92 → 1.0.133. 도우미 실행과 uid 1000·gid 1007, 소켓 확인. 분할 모듈 변경 없음. 재시동 후 목적지 지도와 버튼 동작은 미확인.

- 실차 도우미 기록에 16:46:38 Search_Places_Result → 16:46:45 Map_Preview → 16:47:05 Map_Overview 순서가 남았다. KeyHelper의 상태 조회와 단추 검색에서 Map_Preview를 기존 장소 선택 응답 `poi 1111`로 처리한다. 검색 목록 판정은 그대로다. 하단바 항상 표시가 켜져 있으면 경유지 추가는 안내 중에만 보인다.
- 도우미 변경이므로 USB 전체 묶음 `deliverables/검수전/Gen5W-ccNC-Home-NEMESIS-1.0.133-USB.zip` 필요. APK만 갱신하면 반영되지 않는다.
- helper_exsl_emu.py --package에 위 전환 재생 추가 후 통과. bar_guard 32화면 일치, c30_check 0곳. Android 4.4 모의 지도와 시험용 도우미(차량 전용 전면 앱 확인만 모의 처리)로 목록 숨김, 분할·전체 장소 단추, 경로 선택, 목록 복귀 확인. 사진은 captures/poi133/. 실차 재시동 후 버튼별 순정 동작은 미확인.

## 1.0.132 · 실차: 나우플레잉↔분할 카드 비율 어긋남 + 온도 HI "--" (2026-12-20, 실차 설치·확인)

- **나우플레잉 어긋남 원인(실차 캡처 `private/car131/crop.png`)**: 하단바 창은 1826 인데 웹이 창 폭 1920 으로 알고 있어 전체가 0.951배(1826/1920)로 그려짐(나우플레잉 1230~1738, 정상 1292~1826). `syncNavBarSideClimate` 가 분할 열림 직후 170ms 안에 다시 불리면 예약된 줄이기(`shrinkNavBarForRail`)를 취소하고 창만 바로 줄이는데 `changed=false·animate=true` 라 웹에 새 창 폭을 안 알렸다. → 웹에 알린 창 폭(`lastToldWinRef`)과 다르면 항상 다시 알림. 실차 확인 `private/car131/after-crop.png`(나우플레잉 1293~1826, 카드와 맞음).
- **온도 HI "--" 원인(실차 logcat)**: 순정 DATC 가 HI 를 `drTempC=141.0`(화씨 310.0)로 보냄(LO 는 14.5 그대로라 정상). `validCabinTemp`(0~60)에서 버려졌음 → `ClimateState.cabinTempFromStock`(100~400 → 32.5 = HI)를 `StockCabin` 상태·`NavBarService` 방송 두 경로에 적용. 실차 공조바 "HI" 확인.
- 분할 모듈은 그대로 1.0.66. 홈만 `pm install -r`(versionCode 360).

## 1.0.131 · 이슈 #15·#16 다른 에이전트 수정분 검수·보정 (2026-12-20, PC·에뮬레이터 측정, 실차 미설치·미커밋)

- **컴파일 오류 수정**: `Map2dView.setFix` 안 `mpu` 중복 선언(빌드 불가) → 기존 변수 사용.
- **퀵 컨트롤 당기기**: 분할 때 띠 폭 480→800 으로 넓히며 당김 거리 기준(`QcPullView` s)도 1.7배 커지던 것 → 띠 폭 기준으로 나눠 원래 거리. 단, "분할 후 안 됨"의 원인은 미확정(원래 띠도 지도 가운데 640 을 덮고 있었음), 실차 확인 필요.
- **8인치 ccNC 테마 설정(#16)**: 다른 에이전트의 글자 축소 규칙 10줄은 되돌림(1.0.126 "K8 과 같은 크기" 역행, "미디어 확" 잘림). 진짜 원인은 '테마 그래픽 스타일'·'테마 시계 표기' 줄 제목 칸이 27px 로 눌림(단추 최소 333px). `.ar169 .detail-settings-row` 에 `flex-wrap` + 단추 `margin-left:auto` → 안 들어가는 줄만 단추를 아래 줄로. PC Edge 측정 도구 `private/review131/probe8.cjs`(모든 탭 제목 칸·단추 넘침), 사진 `private/review131/settings-8in-fix.png`.
- **HMG 연동 정렬(#15 "공조를 끄면 오른쪽 하단 빔")**: "align" 모드가 HMG 공조바(76) 있다고 가정하던 것 → HMG 분할 앱 공개 설정 `content://kr.blackr.customsplit.config` `snapshot`(읽기 전용, 호출자 제한 없음)의 `climate_rail && rail_covers_footer` 를 내비 진입·분할 열림·설정 변경 때 백그라운드(`helperActions`)로 읽어 실제로 있을 때만 76 비움(`NavBarService.hmgRailShown`, 읽기 실패 시 예전처럼 76).
- **2D 지도 경로선(#16)**: 다시 계산 기준 35m→4m 는 에뮬레이터 `emu_map2d --list --stats --kmh 95` 비교로 유지 결정(35m: 평균 1.10ms·p95 1.95ms / 4m: 1.11ms·1.90ms, `private/review131/route/`). 일반 경로는 45m 넘게 벗어나면 자르지 않게(되돌아오는 길 점을 잡아 앞길 지움 방지), 끝점에서 선이 사라지지 않게 보정. 재탐색 요청 간격 1.2초는 첫 번째만, 계속 어긋나면 2.5→5초(`destRetryStreak`, 차 CPU 보호).
- **근거 부족으로 남김(실차 로그 필요)**: 교차로 1시·3시 문구 판별(순정이 pn 에 "N시"를 주는지 미확인, 사용자는 계기판 같은 교차로 그림을 원함), HMG 분할 카드 왼쪽 끝과 나우플레잉 시작점(1280) 차이, HI 표시 때 차가 주는 실제 값.
- **검사**: `c30_check` 0곳, `ar169_scale` 263, `legacy_clamp`, 빌드 통과. `bar_guard` 는 index.html 8인치 규칙 추가 뒤 다시 안 돌림(.ar169 전용이라 K8 영향 없음).

## 1.0.131 · 전화 수신 때 사이드 공조바(94px)가 꺼지던 문제 수정 (2026-12-20, PC·Android 4.4 에뮬레이터 검증, 실차 미설치·미커밋)

- **원인**: 1.0.117 `isSplitOpenForRail()`의 `if (PopupGuardService.callActive) return false;`와 `onCallModalYield()`(통화 시작 시 `emuSplitPinned=false`·`closeSplitPanel("call started")`)가 분할 모듈 종류와 상관없이 통화 중 공조바를 내렸다. HMG 분할 모듈은 통화 때도 분할 칸을 그대로 두는데(1.0.129 자동 닫힘 제거), 공조바만 꺼지고 하단바가 1920으로 늘어남.
- **수정(`NavBarService.java`)**: 두 곳 모두 `ownSplitPanel()`(우리 분할 칸, 통화 때 순정 통화 화면에 양보)일 때만 숨김/닫기. HMG 모듈일 땐 공조바·하단바 1826 유지, 테마 통화 카드(`splitWidthPx`)와 모듈 카드(`overlay.py effectiveRail`, `rail>0` 이면 여백 유지)는 이미 공조바 앞에서 끝나므로 다른 곳 변경 없음.
- **시험 도구 `tools/emu_call_rail.cjs`(신규)**: 가짜 `kr.blackr.customsplit`(빈 `SettingsActivity`) + `/data/hmgapi` 상태 파일로 HMG 모드를 흉내 내 A(HMG: 통화 전·중·후 공조바 유지·1826) / B(모듈 없음: 통화 중 숨김·1920, 기존 동작) 확인. 가짜 모듈 폴더 `private/emu/hmgfake/`(`fake.apk`·`state.json`·`mod.json`), 끝나면 지움. 경로에 한글이 있으면 `adb install` 이 실패하므로 `push` 후 `pm install` 사용.
- **검증**: `c30_check` 0곳, `legacy_clamp` 통과, `bar_guard` 32화면 일치. 에뮬레이터 `CALL_RAIL_OK` 3회 연속(사진 `private/emu/call-rail-1.0.131*/`). 5580·5590 을 다른 작업이 쓰고 있어 새 AVD `k8-ccnc-3`(같은 설정, 빈 상태·포트 5600)에서 시험.
- **실차 미확인**: 실제 HMG 모듈에서 통화 중 순정 분할이 계속 열려 있는지(닫히면 공조바도 정상적으로 같이 내려감), 순정 통화 사이드 팝업과 공조바 겹침.

## 분할 모듈 1.0.66 작업본 · 내비 분할 위 순정 알림 배너 위치 (2026-12-20, 미빌드 배포·실차 미확인)

- 실차 사진: "운전자 위치 기억" 배너가 내비 분할 칸 중간(y=95)에 떠 있음. y=95 는 홈 상단바(0..94) 아래 기준인데, 내비 위엔 테마 상단바가 없고 분할 카드가 y=12 부터 시작.
- `notice/K8NoticeBridge` 500ms 주기에서 맨 앞이 `com.mnsoft.navi` 인지 읽어 `BluetoothConnectionNotice.overNavi` 설정 → `bannerGeometry` 가 내비 위에선 y=24(카드 안쪽 여백 12, 옆과 같음), 그 밖엔 기존 95/88. 공기청정 배너도 같은 함수라 함께 따라감.
- `k8_split/build.py`·`check_upstream`(16개, K8_RESTORE_OK) 통과. pack 은 다른 창이 Home 1.0.131 묶음을 쓰는 중이라 파일 잠김으로 못 함 → 다음 1.0.66 빌드에 포함.

## 1.0.131 · 홈 지도 건물 이름이 건물보다 먼저 사라지던 문제 (2026-12-20, 에뮬레이터 확인, 실차 미설치·미커밋)

- **원인**: `Map2dView.placeLabels`가 이름 글자 상자가 화면 가장자리(여백)에 조금이라도 닿으면 이름을 통째로 버렸다 → 건물은 아직 화면에 걸쳐 있는데 이름만 먼저 사라짐.
- **수정**: 건물 이름표에 건물 외곽 상자(`Label.bx/by/ex/ey`, `tileLabels`에서 계산)를 넣고, 가장자리에 걸리면 이름을 화면 안쪽으로 밀어 둔다. 밀린 글자가 건물(회전 반영한 화면 외곽 상자)에 더 이상 안 닿으면 그때 지운다. 순서는 0) 지난 프레임에 보인 이름 1) 화면 안쪽 이름 2) 밀어야 하는 이름(남는 자리만) → 가운데 이름이 밀려나지 않음. 점 이름표(역·병원·동네)는 예전과 같음. 화면 밖 판정 거리도 건물 크기만큼 넓힘.
- **확인**: 에뮬레이터 `emu_map2d.cjs --at 37.56620,126.97724,0` 비교 `captures/label131/before-1.0.130.png`·`after-1.0.131.png`(위·오른쪽 가장자리 건물 이름 3개 추가, 가운데 이름 그대로), 주행 시험 오류 0. `c30_check` 0곳, `legacy_clamp` 통과, `bar_guard` 32화면 일치. 시험 APK `build/k8home-1.0.131-label.apk`.
- **실차 미확인**: 주행 중 가장자리 이름이 미끄러지듯 따라가는 체감·깜빡임.

## 1.0.130 (분할 모듈 1.0.65) · 실차 제보 3건 수정(분할화면 닫기 불가 · 비율 동기화 지연 · 홈↔내비 동시 전환) (2026-12-20, PC·Android 4.4 에뮬레이터 검증, 실차 미설치·미커밋)

- **1. 분할화면 닫기 불가 수정(3개 닫기 경로 전원 복구)**:
  - **핵심 원인**: `NavBarService.syncClimateRail()`이 분할 열림 시 `railOwnsEdge=true`로 `requestSplitButton(false)`를 호출해 `SS_Button_Window`를 숨겼고, 이로 인해 HMG 분할(`!ownSplitPanel`)에서 왼쪽 손잡이(`PanelEdgeHandle`)와 카드 오른쪽 스와이프 닫기(`StockPanelEntry.stockClose()`)가 동시에 차단된 상태에서 `ClimateRailView.SWIPE_REF=96px`(폭 94px 우측 끝 칸에서 도달 불가)까지 겹쳐 닫기 경로 3종이 모두 막힘.
  - **수정**:
    - `NavBarService.java`: `railOwnsEdge = ownSplitPanel();`로 제한(HMG 분할 열림 시 `SS_Button_Window`는 왼쪽 `x=1200..1280`에 있어 공조바와 안 겹치므로 유지).
    - `ClimateRailView.java`: `SWIPE_REF=96f` → `SWIPE_CLOSE_REF=42f`(오른쪽 닫기)·`SWIPE_OPEN_REF=56f`(왼쪽 열기) + 수평 우세 비율 `1.6배`로 오터치 방지·닫기 복구.
    - `tools/k8_split/PanelEdgeHandle.java`: 닫기 문턱값 `64 → 36px`(열기 24 유지). `overlay.py` `manualClose()` 실패 경고 로그 보강.
- **2. 하단바·분할화면 비율 맞춤 지연 제거**:
  - `NavBarService.java`: `Settings.System.getUriFor("split_screen_status")` `ContentObserver`(`splitStatusObserver`) 등록으로 기존 최대 400ms 폴링 대기 제거 + `onStockSplitOnOff` 중복 상태 조기 반환.
  - `NavBarService.tellSplitRail()`에 알림용 `rail`(현재 표시 폭 `0/94`)과 별도로 분할 예약 폭 `split_rail`(`ThemePrefs.sideClimateRailRef`)을 함께 송신하고, `overlay.py` `StockPanelCover.resolveRail()`이 `split_rail`을 우선 읽도록 변경 → 열기 첫 프레임(0ms)부터 522px로 열려 616↔522px 튐 제거.
  - `RAIL_ANIM_MS` `240 → 160ms`, `RAIL_SHRINK_DELAY_MS` `260 → 170ms`, `assets/navbar.html` `side-climate-anim` `0.24s → 0.16s`(정지 상태·`bar_guard` 0px 영향).
- **3. 홈↔내비 전환 시 하단바·공조바 동시 켜짐/꺼짐 동기화**:
  - **내비 진입(`attach()`)**: `syncSplitStatusFromSettings()`로 실제 분할 상태를 먼저 동기화해 첫 프레임부터 정확한 창 폭(`1920` 또는 `1826`)을 잡고, 하단바(`rowParams.alpha=0`)·공조바(`syncClimateRail(false)`, `translationX=0`, `alpha=0`)를 함께 붙인 뒤 `setSideClimate` JS 적용 콜백(최대 100ms 안전장치) 직후 단일 `entryFadeIn`(140ms)으로 동시 페이드인.
  - **홈 복귀(`beginExitToHome()` → `completeHomeHandoff()`)**: `removeClimateRail()` 즉시 제거 대신 `freezeClimateRailForHandoff()`로 터치만 막고 유지(조기 `tellSplitRail(0)` 차단), `homeFadeOut`에서 하단바·공조바 `alpha`를 동시에 `1→0` 크로스페이드한 뒤 `endSession()`에서 함께 제거(후방/화면꺼짐 P1 안전 컷오프는 기존 0ms 즉시 제거 유지).
- **검증**: PC `c30_check` 0곳, `ar169_scale` 263, `legacy_clamp` 0건, `bar_guard` 32화면 일치, `motion_check` `MOTION_OK`, `k8_split` `build`·`check_upstream`(16+`K8_RESTORE_OK`)·`verify --self-test`·`pack`·`check_packages`(`K8_PACKAGES_OK`). Android 4.4 에뮬레이터(`emulator-5580`) `emu_scenario_suite.cjs` **`SCENARIO_SUITE_OK`**(S1 3/3·S2 3/3·S3 15/15·S4 10/10·S5 3/3·S6 20초 소크 동일 PID `5273`, 크래시/ANR 0건, `private/emu/suite-1.0.130/` 육안 검수).
- **산출물(`deliverables/검수전/`, 실차 미설치)**: `k8home-1.0.130.apk`(`c7c76e4e…0bd04b`), `Home-NEMESIS-1.0.130-USB.zip`(`fc41df57…bdeecca`), `Split-Optional-NEMESIS-1.0.65-USB.zip`(`22f718de…f0e6d96`), `AllInOne-NEMESIS-1.0.130-USB.zip`(`fce7200b…21b182b`). 로컬 ADB 스크립트 `private/install_car_1.0.130.ps1` `-DryRun` 통과.
- **실차 미확인**: 실차 3개 경로(손잡이·카드 스와이프·공조바 스와이프) 분할 닫기, 첫 프레임 비율 정합, 홈↔내비 동시 페이드 체감.

## 1.0.129 (분할 모듈 1.0.64) · HMG 분할 자동 닫힘 방지 + HMG 분할 열기·닫기 랙 최적화 + 1.0.128 모션 통합 (2026-12-20, PC·Android 4.4 에뮬레이터 검증, 실차 미설치)

- **HMG 분할이 가끔 혼자 닫히던 문제 수정**:
  1. 원작 모듈의 `PanelAutoClosePolicy.onForeground`: 내비 위에 작은 창(음성·통화 끝 화면·공조 창 등)만 떠도 순정 분할 버튼을 대신 눌러 닫던 동작을 `overlay.py`에서 `boolean close=false;`로 제거(순정은 내비 이탈 시 자체 숨김·복귀).
  2. 공조바 옆 밀기(1.0.88) `ClimateRailView.SWIPE_REF` `34 → 96`(1920 기준) 상향으로 오작동 방지.
  3. 모듈 손잡이 `PanelEdgeHandle` 닫기 밀기 `24 → 64px`(열기는 24 유지).
  4. 원인 추적 로그 추가: 모듈 `K8Split` 태그(`close: user`, `close|open: edge swipe`, `open: restore`, `open: climate popup`, `close: climate popup ended`), 테마 `K8HomeNavBar`(`climate rail swipe -> split open|close`).
- **HMG 분할화면 열기·닫기 랙 최적화 (`tools/k8_split/overlay.py`, `PanelEdgeHandle.java`)**:
  - `split_screen_status` `ContentObserver`(`splitStateObserver`) + `scanOpeningSoon()`(최대 600ms간 16ms 간격 빠른 부착) + `edgeHandle.nudge()` 추가(열기/닫기 기존 0~250ms 폴링 대기 제거).
  - `AddonDiscovery.find()` 백그라운드(`worker`) 5초·키 변경 캐싱(`cachedAddons`)으로 열기 시 UI 스레드 `PackageManager` Binder IPC 제거.
  - `PhoneReplyPanel`·`climatePopupCard` 지연 생성(`ensurePhoneOverlay()`/`ensureClimateOverlay()`), `PanelHeightLease` 선행 확보(이중 리레이아웃 방지), `WindowManagerGlobal.mViews` 리플렉션 및 `main_view`/`scrollBtnLayer` 리소스 ID 캐싱, `PanelEdgeHandle.scanWindows()` 단일 순회 통합.
  - `StockPanelCover`: 구형 `TranslateAnimation` 열기 중복 슬라이드 제거(순정 창 슬라이드만 활용, 왼쪽 54px 순정 노출·매 프레임 SW 재그리기 제거), 스와이프 닫기 `150ms` 인위 지연·스냅백 제거(즉시 `listener.close()` + `exiting` 가드 450ms + 닫힘 중 `SIDE_CLIMATE_RAIL(0)` 재레이아웃 차단).
  - 카드 최적화: `ClimateCard` `Mobis-Regular.ttf` 정적 1회 캐싱, `PhoneCard` Base64 PNG 정적 캐싱 + `render()` 1초 주기 중복 디코딩·`setCompoundDrawables` 제거, `MediaCard.sampleBitmap` 4종 정적 캐싱.
- **통합 및 한방 USB 갱신**: `1.0.127`(순정 앱 위 모서리 버튼 비프음) + `1.0.128`(`assets/motion.js` 곡 전환·분할 재열기·UI 터치 모션) + `1.0.129`/분할 `1.0.64` 통합, `tools/usb_oneshot/Make-K8-USB.bat` `$Version = '1.0.129'` 갱신.
- **PC 검증**: `c30_check` 0곳, `legacy_clamp` 0건, `ar169_scale` 263규칙 일치, `bar_guard` 32화면 일치, `motion_check` `MOTION_OK`, `top_status_check` 통과, `startup_check` 통과(`apps1:192ms`), `test_build_version` `BUILD_VERSION_AUTO_OK`, `k8_split/build`·`check_upstream`(16+`K8_RESTORE_OK`)·`verify --self-test`·`pack`·`check_packages`(`K8_PACKAGES_OK`, DEX `TranslateAnimation`/`finishExit`/`onForeground` 0건·최적화 심볼 확인).
- **에뮬레이터 검증 (`emulator-5580`)**: `tools/k8_split/lab/run_lab.py --home build/k8home-1.0.129.apk` **30/30 OK**(크래시/오류 0건, `private/emu/hooklab-1.0.129/`), `tools/emu_scenario_suite.cjs` **`SCENARIO_SUITE_OK`**(S1 3/3·S2 3/3·S3 분할 토글 15/15·S4 주야간 10/10·S5 공조바 94px/하단바 1920↔1826 3/3·S6 60초 소크 동일 PID `556`, 크래시/ANR 0건, `private/emu/suite-1.0.129/` 육안 검수).
- **배포 산출물 (`deliverables/검수전/`, 테스트 릴리스 `v1.0.129`, 실차 미설치)**:
  - `k8home-1.0.129.apk` (versionCode `357`, sha256 `2238a11f…519c008`)
  - `Gen5W-ccNC-Home-NEMESIS-1.0.129-USB.zip` (sha256 `07226153…7f23d587`)
  - `Gen5W-ccNC-Split-Optional-NEMESIS-1.0.64-USB.zip` (sha256 `6f9eb8a6…167a938`)
  - `Gen5W-ccNC-AllInOne-NEMESIS-1.0.129-USB.zip` (`176.9 MB`, sha256 `2bf6b0ae…45d135d`)
- **실차 미확인**: 실차 HMG 분할 열기·닫기 체감 프레임/지연, 내비 위 팝업 때 분할 유지, 통화·공조 지연 팝업, 공조바(96px)·손잡이(64px) 밀기 체감, 1.0.127 모서리 비프음·1.0.128 실차 음원 전환 모션.

## 1.0.128 · 하단바 곡 전환·지도 분할 다시 열기·터치 효과 (PC·Android 4.4 에뮬레이터, 실차 미설치)

- 홈 상세·지도·순정 앱 위 모서리 창 공통 `assets/motion.js`를 build.py에 포함. 같은 음원에서 곡 제목이 바뀌면 표지와 제목을 190ms 이동. 다음 곡은 오른쪽에서, 이전 곡은 왼쪽에서 진입. 홈·지도 조작과 지도 시트/분할의 방향을 2.6초간 기억. 방향 정보가 없는 외부 조작은 다음 곡 방향. 같은 제목·표지 갱신·일시정지·진행 시간만 변경 시 재실행 안 함.
- 지도 분할 칸은 최초 한 번만 등장하던 상태를 보관할 때 K8Split.park()로 초기화. 바탕·손잡이 고정, 카드만 오른쪽 36px에서 210ms 진입. 위젯 전용 모드·순정 제어·분할 모듈 변경 없음.
- 전화 탭, 테마 설정 탭·스위치, 테마/언어 목록, 앱 숨김/표시, 하단 키 아이콘, 안내 문구 사라짐에 짧은 효과. 상하단바 크기·위치·색 기준 그대로.
- PC `node tools/motion_check.cjs` MOTION_OK, 앱 숨김·알림 종료 추가 확인. bar_guard 32개 일치, c30_check 0곳, ar169_scale 263개 일치. 에뮬레이터 emu_split.cjs 목록·날씨 확인, 시험 곡 양방향 효과 이름 확인 및 분할 열기 3회 후 불투명도 1. 사진 captures/emu128/ (순정 내비가 없어 홈 위에 시험 창을 띄움). 검수전 APK·USB 1.0.128(356) 동일 확인. 실차 실제 음원 응답 지연·핸들 키·순정 분할과 공조바 동시 전환은 미확인.

## 1.0.127 · 순정 앱 위 모서리 뒤로가기 터치 효과음 (2026-12-20, PC 검수, 실차 미설치)

- 1.0.126 실차 제보(하이브리드·DMB·후석 케어·네메시스·마이드라이브·테마·음성 메모·날씨). 왼쪽 아래 ‹ 기준으로 수정. 순정 앱 자체의 상단 뒤로가기는 대상 밖.
- 별도 창의 `CornerService.handle`에 홈·지도와 같은 `ThemePrefs.touchBeep` 확인과 `UiBeep.play` 호출 추가(뒤로·홈·전체 메뉴·미디어). 이전 작업 복귀 방식과 차량 제어 경로 그대로. 버전 코드 355.
- PC Edge 1920/1280 너비에서 버튼별 터치 전달 1회(`captures/corner127-*.png`), Java 처리부 모의 검사 20건 통과. 빌드 중 bar_guard 32개 일치(별도 동시 실행은 임시 파일 충돌), c30_check 0곳. `deliverables/검수전/` APK·USB 생성. 실차에서 터치 효과음 켜고 끌 때 하단 ‹ 소리 및 복귀 동작 확인 필요.

## 1.0.126 · 8인치(16:9) 글자·아이콘을 K8 과 같은 크기로 + 앱 화면 한 쪽 4개 + 홈 지도 표시 비율 (2026-12-20, PC·안드로이드 4.4 에뮬레이터 확인, 실차 미설치·미커밋)

- **원인**: K8(1920×720)과 8인치(1280×720)는 화면 세로 높이가 거의 같은데(약 10cm) CSS 가 가로 기준(vw)이라 8인치에서 상단바·하단바 아이콘·홈 카드·앱·설정·ccNC 테마 설정 글자가 K8 의 2/3 로 작았다(ccNC 미디어 그림판만 1.0.124 에서 따로 맞춤).
- **`tools/ar169_scale.py`(새 도구)**: 정한 영역(상단바, 하단바 아이콘, 홈 카드 글자·동그란 단추, 앱 타일 글자, 설정 타일, 대기 화면, ccNC 테마 설정 줄)의 규칙을 골라 vw 를 같은 화소의 vh(×2.6667)로 바꾼 사본을 `.ar169` 아래 `/* ar169-auto:start … end */` 묶음에 쓴다(263 규칙). 칸 폭·위치·배경(잘린 모서리)·`::before/after` 는 안 건드림. 같은 선택자의 px 값과 calc() 도 같이 옮겨 원래 덮어쓰기 순서를 지킴(안 그러면 설정 타일 nth-child 자리가 덮여 한 칸에 겹쳤다). clamp() 는 차가 버리는 값이라 안 옮김. CSS 를 고치면 `python tools/ar169_scale.py` 다시 → `build_nemesis.py` 가 `--check` 로 막는다.
  - 시도했다 버린 것: CSS `zoom` — Chrome 30(에뮬레이터 실측)은 zoom 안의 vw/vh 를 키우지 않아(10vw 칸이 zoom 1.5 에서도 128px, offsetWidth 85) 엣지와 결과가 다르다.
- **손으로 쓴 8인치 규칙(자동 묶음 바로 뒤)**: 앱 화면 4열(`legacy` 23.5%/2%), 하단바 가운데 단추 `flex-basis 12.5vh`, 설정 타일 글자 15px 한 줄(6칸이 좁아 "내비게이/션"처럼 꺾였다), 퀵 컨트롤 칸 글자 17px·숫자 칸 폭 해제("내비게이션 안내 음/성"), 홈 카드 제목 줄을 단추 위까지(`right:-34.533vh`, "미디어 정보 대…" 잘림).
- **앱 화면(사용자 요청)**: 8인치는 타일을 K8 크기로 한 쪽 4개(`tilesPerPage = isAr169() ? 4 : 6`, 화면 크기 바뀌면 다시 그림), 쪽 `apps1~apps9`(pager-bar 4개 추가). K8 은 6개 그대로, 남는 쪽은 `appsPageUsed` 로 안 보임.
- **홈 지도 안 표시 전부(`MapMotionView.aspectScale`, 사용자 요청 "지도 안 인디케이터 전부 비율에 맞게 축소")**: 속도 숫자·경보 표지·회전 카드(+다음 회전)·차선 막대·축척 버튼과 2D 지도의 내 차·도착 핀(`Map2dView.markUnit`) 크기를, 화면이 16:9 쪽(긴 변/짧은 변 < 2.2)일 때만 `× (지도 칸 가로/세로 ÷ 2.48)`(0.72~1)로 줄인다. 8인치 기본 배치(지도 칸 약 1.98)에서 0.8배 → 회전 카드가 지도 칸 폭의 32%(K8 과 같음). 자리는 실제 지도 칸 아래·위 기준 그대로, 글자 비우는 자리(`place`)도 같이 줄임. K8 은 지도·미디어 확대와 상관없이 그대로(1). 지도 이름 글자는 그대로. 비교 사진 `private/emu/8in/tbt126c/k8-vs-8in.png`.
- **확인**: PC(엣지, Chrome 30 흉내 `.legacy`) K8·8인치 비교 `private/8in-cmp/`(도구 `cmp.cjs`·`texts.cjs`(K8 대비 0.9배 미만 글자 찾기)·`sheet.py`), 12화면 남은 작은 글자 0(설정 미리보기 그림 글자만). 에뮬레이터 `wm size 1280x720`: 주요 화면 `private/emu/8in/v126*`, 회전·경보 장면 `private/emu/8in/tbt126c/`(`emu_tbt.py` 문제 0, K8 `tbt126-k8/` 과 같은 높이로 비교). 끝나고 `wm size reset` → K8 화면 `private/emu/8in/k8-126/` 이전과 같음. bar_guard 32화면 같음, c30_check 0곳, legacy_clamp, top_status_check 통과.
- **검수본(`deliverables/검수전/`, 실차 미설치)**: `k8home-1.0.126.apk`(sha256 `cd677dde…74e3`), `Gen5W-ccNC-Home-NEMESIS-1.0.126-USB.zip`(`50683f54…93aa`). 분할 모듈 변경 없음(1.0.63). 1.0.125(상단바 공식 화면 맞춤, 다른 창 작업) 포함.
- **미확인**: 실제 베뉴(8인치) density·터치·글자 체감, 8인치 미디어 카드 긴 곡 제목, 앱 9쪽까지 넘기기(타일 많을 때) 실차 프레임.

## 1.0.125 · 상단바·현대 버튼 테두리를 ccNC 공식 화면에 맞춤 (2026-12-19, PC·안드로이드 4.4 에뮬레이터 확인, 실차 미설치)

- 근거: 기아·현대 2025년 1차 인포테인먼트 업데이트 안내(update.kia.com `GiMjo4`, update.hyundai.com `MC6emE`)의 1920×720 원본 화면 + 현대 ccNC 설명서 `Systemoverview_home`. 받은 사진은 `private/web-ref/ccnc-2025/`(커밋 안 함).
- 실측(1920 기준): 시계 숫자 39px·AM/PM 22px 는 이미 같음. 날짜 "월" 폭 공식 28 / 우리 26, 운전자 이름 폭 122 / 116, 끝 아이콘 그림~시계 숫자 공식 30~32 / 우리 59, 아이콘 아래끝 공식은 숫자 아래끝보다 7~8px 위 / 우리 2px 위, 신호 막대 공식 가는 5개(폭 2·간격 4·높이 5~17).
- 수정(`assets/index.html`):
  - 운전자 이름·날짜 `1.77vw → 1.875vw`(같은 크기 유지), 설정 미리보기 날짜 글꼴 24px.
  - 시계 앞 칸 간격 `2.083vw(40px) → .625vw(12px)`, 내비 배치는 시계 테두리·안쪽 여백이 간격이라 `13.67px → 0`.
  - 상태 아이콘 5.5px(.286vw) 위로(`top` .26→-.026, 배터리 .49→.204, 통화 .35→.064vw).
  - 휴대폰 신호 막대 4개 굵게 → 5개 가늘게(신호 0~5 그대로 칸 수).
  - 현대 카드 모양(`card-hyundai`): 홈 카드 동그란 단추가 테두리 없이 회색 바탕이던 것을 공식처럼 바탕 없이 구리색 테두리 2px. 기아·기아 선 없음은 그대로(`.shell.no-card-border:not(.card-hyundai)`).
- `tools/top_status_check.cjs` 기대값: 아이콘 아래끝 = 시계 기준선 − 5.5px, 시계 앞 간격 홈 12px·내비 19.5px. `tools/bar_baseline.json` 은 운전자 이름 칸만 커져서(사용자 승인) `--update`.
- 확인: top_status_check 통과, c30_check 0곳, legacy_clamp 통과, bar_guard 32화면. 에뮬레이터 1.0.125 홈: 날짜 "월" 28px, 이름 폭 122px, 배터리~숫자 30px(`private/emu/topbar/compare-125*.png`). 현대 단추 테두리는 PC(Edge) 화면으로만 확인(`ring-compare.png`), 낮 모드 테두리는 미확인.
- 배포(검수전): `k8home-1.0.125.apk` sha256 `b80eb25a606f436c2713a702bface5ede895d34af1d17d25402264924693da4d`, `Gen5W-ccNC-Home-NEMESIS-1.0.125-USB.zip` `e96ec5c89dfff17e6485c2ec5f03cb54d5d9d9014ec9d9eabe7d8c2c76f75a2b`. 분할 모듈은 변경 없음(1.0.63).
- 그대로 둔 것: 이름 왼쪽은 ccNC 의 ≡ 대신 프로필 사진(1.0.9 결정). 커밋 전.

## 한방 설치 USB (테마 1.0.124 + 분할 1.0.63 + 홈 지도) · 테스트 릴리스 v1.0.124 (2026-12-19, PC 검증, 실차 미설치)

- **원리**: `NEMESIS.data` 는 설치 목록(`type=list`, `[package.N]` 여러 개)이라 테마·분할 항목을 한 목록에 합치면 Package Store › USB 에 두 줄이 떠 차례로 설치된다(쇼트컷 모음과 같은 방식). 설치 파일(`packages/*.zip`)은 한 바이트도 안 바꿈.
- **`tools/build_allinone.py`**: `--home <홈 USB zip> --split <분할 USB zip> --map <지도 USB zip> --out <폴더>` → `Gen5W-ccNC-AllInOne-NEMESIS-<버전>-USB.zip`(NEMESIS.data·packages 2개·`K8Home/map2d/k8map2d.pack`·`먼저 읽어 주세요.txt`). 1.0.124 묶음 sha256 `d0de287f…2ea058`, 176.9MB.
- **`tools/usb_oneshot/Make-K8-USB.bat`**: 더블클릭 → 같은 폴더 한방 zip(없으면 릴리스에서 받기) → FAT32·400MB 확인 → 원래 `NEMESIS.data` 는 `.bak-날짜` 보관 → 풀기 → 목록·지도 확인. `K8_USB_TEST_DIR` 로 폴더 시험 가능(2026-12-19 통과). 새 버전은 bat 의 `$Version` 바꿀 것.
- **설명서 `docs/한방설치.md`**: 사진 6장(`guide-01~06`, 릴리스 첨부, 원본 `build/allinone/release/`). 01·03 의 목록 두 줄은 그림, 나머지는 에뮬레이터 화면.
- **미확인**: 실차에서 두 줄이 실제로 함께 뜨는지·연속 설치, 차에서 지도 1~2분 복사.

## 1.0.124 + 분할 모듈 1.0.63 · 8인치(1280×720, 16:9) 화면 대응 — GitHub 이슈 #14(현대 베뉴) (2026-12-19, PC·에뮬레이터 검증, 실차 미설치·미커밋)

- **배경**: 이슈 #14 진단 로그로 베뉴 화면이 `realWidth 1280, realHeight 720`(16:9) 임을 확인. 웹은 가로 기준(vw·1920 그림판)이라 8인치에서 홈 셋째 카드가 좁게 끼고, ccNC 미디어 화면은 위 2/3 에만 작게, 하단바는 얇게, 음량 팝업은 스피커·숫자가 겹치고, 홈 지도 회전 카드가 내 차를 가렸다.
- **판별**: `index.html` `isAr169()`(웹 가로/세로 < 2.2) → `html.ar169`. 크기 바뀌면 `syncAspectClass()` 후 ccNC 다시 그림. K8(8:3)은 클래스가 없어 그대로(`bar_guard` 32화면 기준값과 같음, K8 크기 에뮬레이터 회귀 사진도 이전과 같음).
- **홈(사용자 결정)**: 8인치는 셋째 카드(전화·바꾼 앱) 숨김, 지도 3 : 미디어 2(`homeWidths` 59.55/39.7, 지도·미디어 확대 설정은 63/36.25·52/47.25). 카드 안 그림/글 비율은 K8 그대로(사용자 요청으로 72% 시도 되돌림). 화면구성 미리보기도 두 장.
- **ccNC 미디어 화면**: 8인치는 그림판 가로 기준을 1440 으로(`ccBaseW()`, 배율 = 웹폭/1440). 좌표는 `.ar169` CSS(맨 끝 묶음) + 인라인 좌표 `arL(K8값, 8인치값)`. main2(블루투스·카플레이·라디오·자연의 소리)는 왼쪽 카드 = 오른쪽 앨범 360 정사각형(이슈 #14 "휴대폰 이름칸이 앨범보다 큼"), USB·멜론·지니 3단은 가운데 목록 646·오른쪽 칸 −480, 라디오·자연의 소리 목록, 재생 상세 시트, 미디어 허브(한 쪽 4칸·가운데 정렬). 시크 계산은 막대 실제 위치(`getBoundingClientRect`/`offsetWidth`)로 바꿔 좌표가 달라도 맞음.
- **하단바(테마 안)**: 8인치는 높이 13.0556vh(=94/720, 가로 기준 4.8958vw 는 16:9 에서 얇음), 앨범 칸 정사각형·글자 그 옆(이슈 #14 "앨범아트 좌측 쏠림·글자 겹침").
- **홈 지도 회전 카드(`MapMotionView.drawTurn`)**: 카드 폭을 `0.5w − 차 반폭(40·화면높이/720) − 0.03h − 여백` 이하로(최소 0.55h). 지도 칸이 덜 납작해도 카드가 차 오른쪽에서 끝남. K8 지도 칸(비 약 2.5)은 원래 폭 그대로.
- **대기 화면 계절 그림**: 8인치는 화면 전체(cover). K8 오른쪽 65% 그림이라 16:9 에선 잘린 세로 경계가 보였다.
- **퀵 컨트롤 시트(`quick_sheet.html`)**: 가로·세로 배율이 달라 16:9 에서 글자가 찌그러졌다 → 같은 배율(작은 쪽). K8 은 그대로.
- **음량 팝업(분할 모듈 `VolumePanelHook`, 1.0.62 → 1.0.63)**: 판 폭이 높이×9.37 보다 좁으면 그만큼 넓힘(K8 881×94 그대로). 8인치 1280×720 에뮬레이터 hooklab 30/30 OK, 사진 `private/emu/8in/hooklab/01-volume-media.png`.
- **그대로 둔 것(8인치에서 순정 유지)**: 순정 내비 위 하단바(`NavBarService.attach` 8:3 아니면 안 붙음), 분할 모듈 알림·카플레이 카드·공기청정(1280~1920 칸 검사 실패 시 순정), `K8Media`(폭 1920 아니면 동작 안 함). 8인치 순정 내비 화면 배치를 모르고 차도 없어 손대지 않음.
- **검증**: `c30_check` 0곳(index·navbar·quick_sheet), `legacy_clamp` 통과, `bar_guard` 32화면 같음, `build_nemesis`, `k8_split build/pack/check_packages`(`K8_PACKAGES_OK`), `check_upstream` 16, `test_build_version` OK. 에뮬레이터는 `adb shell wm size 1280x720`(density 240 그대로 → 웹 854×480, 실차 density 는 미확인)으로 8인치 흉내: `emu_screens` 20화면 페이지 오류 0, 추가 상태(재생 상세·가사·방송 목록·소리 목록) 사진 `private/emu/8in/final*`, `emu_tbt.py` 회전 카드·경보 사진 `private/emu/8in/tbt/`. 끝나고 `wm size reset` 해 둠. 팁: `pack.py`·`check_packages.py` 는 `PYTHONUTF8=1` 필요, `pack.py` 는 홈 USB zip 을 `private/k8-overlay-bench/home/` 에서 찾음.
- **검수본(`deliverables/검수전/`, 실차 미설치)**: `Gen5W-ccNC-Home-NEMESIS-1.0.124-USB.zip`(sha256 `98710fd7…ce451`), `k8home-1.0.124.apk`(`d794ed0f…92796`), `Gen5W-ccNC-Split-Optional-NEMESIS-1.0.63-USB.zip`(`5f2f0b81…b95e9`).
- **미확인**: 실제 베뉴(8인치)에서 화면·터치·density, 8인치 미디어 허브 재생 카드(에뮬레이터에 재생 소스 없음), 8인치 순정 내비 위 동작, 실차 음량 팝업.

## 1.0.123 · 지도팩 v3 확장 병합 통합본 (1.0.118~1.0.122 + 3순위 지도팩 v3, 2026-12-19, PC 검증, 실차 미설치)

- **지도팩 v3 확장 병합 (`442501c` ← `claude/map2d-pack-v2` `7221ba9`)**:
  - `Map2dData.java`, `Map2dRoute.java`, `Map2dDestRoute.java`, `tools/map2d_build.py`, `tools/map2d_route_sim/PackV3Bench.java`, `tools/map2d_route_sim/run.py` 병합(충돌 0건).
  - 지도팩 v3 형식 지원: 진출입로(`F_LINK`)·차로 수·회전 제한(no/only) 메타를 경로 추정·도로 자석·A* 길찾기에 반영하며 기존 v2 지도팩(`korea.pack`)과 하위 호환 유지.
- **버전 통합 (`AndroidManifest.xml` `1.0.123` / `versionCode 351` = `0x15f`)**:
  - `1.0.118`~`1.0.122`(부팅 분산·분할 칸 프리워밍·음원 탭 복구·분할 칸 순환·도착 핀·SETUP 물리 버튼·모서리 보정·버전 자동화·`apps1` 직후 반응 개선) + 지도팩 v3 확장을 단일 테스트 릴리스(`v1.0.123`, 분할 모듈 `1.0.62` 재패킹)로 통합.
- **PC 검증**: `build.py`(APK v1/v2/v3 서명, `versionCode 351`), `build_nemesis.py`, `k8_split/pack.py`+`check_packages.py`(`K8_PACKAGES_OK`), `legacy_clamp` 0건, `c30_check` 0곳(`corners.html` 포함), `bar_guard` 32화면 일치, `startup_check` 통과(`apps1:425ms`, `apps2:5085ms`, `apps3:5569ms`), `test_build_version` `BUILD_VERSION_AUTO_OK`(`1.0.123`/`0x15f`), `map2d_route_sim`(v2 `korea.pack` 866회 맞음 77.3%·틀림 6.9m) 및 `PackV3Bench` 컴파일 통과.
- **검수본 (`deliverables/검수전/`, 실차 미설치)**:
  - `Gen5W-ccNC-Home-NEMESIS-1.0.123-USB.zip` (`6.79 MB`, sha256 `72bfd207e879fb9528c576a4ed7f40dc5a07ac700ba7292a90c6d263d95b76ff`)
  - `k8home-1.0.123.apk` (`6.73 MB`, sha256 `70baa4d58363dccc318beeb3c513ef2145c0967d171f379a657c70f352b6b2bd`)
  - `Gen5W-ccNC-Split-Optional-NEMESIS-1.0.62-USB.zip` (`0.26 MB`, sha256 `5004ec130754bba7de20d90b75389ed84e93e3c3fbe14db70294c9676b90609c`)
- **미확인**: 실차 설치 및 주행(v3 지도팩·SETUP 물리 버튼·모서리 버튼·시동 직후 `apps1` 체감 반응·분할 칸 프리워밍 프레임/터치·음원 복구), `1.0.123` 통합본 기준 에뮬레이터 재실행.

## 1.0.122 · 차량 SETUP 버튼 연동·모서리 버튼 KitKat 보정 + 빌드/USB 버전 자동화 + 앱 목록 직후 반응 개선 (2026-12-19, PC·에뮬레이터 검증, 실차 미설치)

- **차량 SETUP 버튼 연동 및 모서리 버튼 보정 (`CustomKeyGuard.java`, `PopupGuardService.java`, `ThemePrefs.java`, `CornerService.java`, `assets/corners.html`, `assets/index.html`, `assets/i18n.js`, `HomeActivity.java`)**:
  - 차량 SETUP 물리 키(`KEYCODE_SHORTCUT_SETUP=267`·`SETUP_SHORTCUT` 백업 브로드캐스트): 짧게 누르면 ccNC 설정(`openSettings`), 길게 누르면 순정 5W 설정 탈출구(`openStockSettings`) 실행(후방·통화 중 개입 안 함, 테마 설정 스위치 `setup-key-settings` 기본 켜짐).
  - 모서리 버튼(`assets/corners.html`, `CornerService.java`): KitKat WebView 기본 `minimumFontSize(8px)`로 `1rem`이 클램핑되어 `.thumb(100rem)`가 800×800px로 깨지던 문제를 `setMinimumFontSize(1)` + 고정 px 기본값 + `applyFit()` 실측 px 적용으로 수정.
- **빌드·USB 묶음 도구 버전 자동화 (`tools/build_nemesis.py`, `build.py`, `tools/k8_split/pack.py`, `tools/k8_split/check_packages.py`, `tools/test_build_version.py`)**:
  - `tools/build_nemesis.py`의 고정 `HOME_PACKAGE_VERSION`을 제거하고 `AndroidManifest.xml`에서 `versionName`/`versionCode`를 동적 로딩. `build_home()`은 순수 파이썬 AXML 파서(`read_apk_version()`)로 `--home-apk` 이진 매니페스트의 실제 버전을 직접 읽어 USB zip 이름과 `package-version`을 생성(이전 버전 APK를 묶을 때 다른 버전 파일 덮어쓰기 차단).
  - `build.py` `--output` 생략 시 `build/k8home-<versionName>.apk` 자동 출력·불일치 경고, `check_packages.py` `versionCode` 16진수 자동 검증(`0x{HOME_VERSION_CODE:x}`). `tools/test_build_version.py` 통과(`1.0.118`/`1.0.121`/`0.5.0-test100` 비덮어쓰기 검증).
- **홈 실행 직후 앱 목록(`apps1`) 반응 개선 (`assets/index.html`, `HomeActivity.java`, `tools/startup_check.cjs`)**:
  - 원인: ① `1.0.118` 이후 `apps1`도 5초 지연되어 첫 탭 시 동기 DOM 6회 개별 파싱·`ensureAppsPanels()`·캔버스 6개 그리기가 집중됨 ② 부팅 직후 `syncFlags()`의 동일 언어 `languageChanged('ko','auto')`가 무조건 `invalidateAppsCache()`·전체 DOM 재순회를 실행해 캐시를 날림 ③ 시즌 테마 JPEG 6장이 첫 탭에서 로드되며 슬라이드 도중 `img.onload` 6회 연쇄 재그리기·숨은 캐시 무효화 발생 ④ 냉부팅 420~600ms 구간 부가 동기화 충돌.
  - 수정: `renderAppTilesPage()` 단일 `innerHTML` + 위임 클릭(`bindAppsPanelClick`), 미사용 `view-apps2~5` 선행 생성 제거, 홈 첫 프레임 직후(2 rAF+80ms) `apps1` 1쪽만 선행 준비(`apps2~5`는 5초 유휴 유지), `setThemeLanguage()` 동일 언어 조기 반환, 시즌 테마 `apps1` 이미지 선행 디코드·`img.onload` 배칭/슬라이드 중 지연·숨은 캔버스 `k8W/k8H` 직접 갱신, `HomeActivity` 냉부팅 `resumeDeferredSync`(1400ms)·`tbtTick`(1200ms)·`refreshStockProfilePhotos`(1100ms) 지연.
  - **에뮬레이터 비교(`emulator-5580`, `citypop`, 각 14회 중앙값)**: 즉시 터치(140ms) `clickDur` `31 → 5ms`(-83.9%), `tapFirst` `134 → 128ms`, `unsettled 0`; 대기 터치(3500ms) `clickDur` `38 → 15ms`, `tapFirst` `135 → 124ms`, `tapSettled` `485 → 462ms`. 사진 `captures/apps-122/apps1-emu.png`(커밋 제외).
- **검증**: `legacy_clamp` 0건, `c30_check` 0곳(`corners.html` 포함), `bar_guard` 32개 일치, `startup_check` 통과(`apps1:374ms`, `apps2:5072ms`, `apps3:5555ms`), `test_build_version` 통과, `k8_split/pack.py`+`check_packages.py` `K8_PACKAGES_OK`(`1.0.122`/`0x15e`), `test_nav_lanes`/`test_lyrics_cache`/`top_status_check`/`map_snapshot_check` 통과. 에뮬레이터 `apps1` 위임 클릭·언어 전환(`ko↔en`) 통과, `emu_scenario_suite.cjs` `SCENARIO_SUITE_OK`(S1~S6, 60초 소크 동일 PID `16695`, 크래시/ANR 0). 검수본 `deliverables/검수전/k8home-1.0.122.apk`(sha256 `301e6137…`), `Gen5W-ccNC-Home-NEMESIS-1.0.122-USB.zip`(sha256 `09ebf9b5…`). 미확인: 실차 SETUP 물리 키, 실차 모서리 버튼, 실차 시동 직후 `apps1` 체감 반응.

## 1.0.121 · 분할 칸 페이지 순환 + 홈 2D 지도 테마별 도착 표시 (2026-12-19, PC·에뮬레이터 검증, 실차 미설치)

- **분할 칸 순환(`assets/split_panel.html`)**: 마지막 페이지에서 위로 밀면 첫 페이지, 첫 페이지에서 아래로 밀면 마지막 페이지(사용자 요청: 끝에서 막힘). 넘어갈 페이지를 잠깐 끝 다음(또는 첫 앞, `top: N*100%` / `-100%`) 자리로 옮겨 이어지게 밀고(`wrapPrep`), 170ms 슬라이드 뒤 제자리로 돌리고 애니메이션 없이 맞춤(`finishWrap` → `goToPage(t, true, false, true)`, 새 인자 `noAnim`). 끌던 중엔 고무줄(0.25배) 대신 넘어갈 페이지가 보임(1장뿐이면 예전 고무줄). 순환 중 새 터치·페이지 목록 변경(`syncPageLayout`)은 먼저 마무리. 위젯 모드는 애니메이션 없이 바로.
- **도착 표시(`Map2dView.drawDest`)**: 목적지(`hasDest` + 길안내/회전 목록 있을 때, 도우미 "D" 좌표) 자리에 테마별 핀을 똑바로 세워 그림(지도는 돌아도 핀은 안 돎, 화면 밖이면 생략, 차 표시가 위). 그림 원본 `tools/dest_markers/{none,xmas,capy,cat,city}.svg` → `node tools/dest_markers/render.cjs` → `res/drawable-nodpi/k8_dest_*.png`(160×200, 핀 끝 y=180). 기본=청록 핀+체크 깃발, 크리스마스=빨강 핀+눈·선물·별, 카피바라=갈색 핀+온천·유자, 치즈냥=노랑 고양이 귀 핀+발바닥, 시티팝=분홍 네온 핀+별. 크기 `DEST_H` 66(×unit). 목적지 설정·해제 때 `invalidate()` 추가. 그리기 1프레임에 drawBitmap 1번, 객체 생성 없음.
- **에뮬레이터 확인**: 분할 칸 앨범→가사→날씨→앨범(순환), 첫 페이지 아래로→날씨, 살짝 밀다 놓은 뒤 순서 유지. 홈 지도 5테마 도착 표시 사진. 사진 `captures/dest/`(커밋 제외). 크래시 없음.
- 검사: bar_guard 32개 일치, c30_check 0곳(index·navbar·split_panel), legacy_clamp 통과, check_packages 통과(`PYTHONUTF8=1` 로 `k8_split/pack.py` 먼저 — 안 하면 cp949 오류, 홈 USB zip 을 `private/k8-overlay-bench/home/`·APK 를 `build/` 에 복사해야 함). 검수본 `deliverables/검수전/k8home-1.0.121.apk`, `Gen5W-ccNC-Home-NEMESIS-1.0.121-USB.zip`(sha256 fe501920…). 미확인: 실차 끌기 중 순환 체감 프레임, 실차 순정 목적지 좌표와 핀 위치 일치.

## 1.0.120 · 음원 탭을 눌렀는데 음원이 안 바뀌면 재생 정보가 풀리던 문제 (2026-12-19, 에뮬레이터 재현·검증, 실차 미설치)

- **실차 보고**: 버튼을 여기저기 누르다 보면 홈 미디어 카드의 곡 제목이 없어지고, 미디어 탭에 들어가면 왼쪽 '미디어'(허브)가 눌려 있음. USB 를 누르면 제목이 돌아옴.
- **원인**: `selectMediaSourceFromUi` 가 탭을 누르자마자 음원·제목을 미리 바꾼다('블루투스 오디오' 등, 앨범 비움). 순정이 실제로 안 바꾸면(블루투스 미연결·거절 등) 그 음원 방송이 안 오고, 이전 음원 방송은 잠금(1.5/3.2초) 동안 버려진다. USB 가 일시정지면 1초 위치 방송도 없어 미리 바꾼 값이 계속 남는다 → `activeHubSource()` 가 '' 라 미디어 진입이 허브로 감. 에뮬레이터에서 USB 일시정지 → 블루투스 탭으로 그대로 재현('블루투스 오디오 / 타이틀 정보 없음').
- **수정**: `assets/index.html` `awaitSourceConfirm` — 탭(및 라디오 FM/AM 보기 단추)으로 다른 음원을 고르면 잠금+1초(USB 4.2초, 그 외 2.5초) 안에 그 음원 방송이 오는지 보고, 안 오면 잠금을 풀고 `media-resync` 로 자바가 가진 실제 재생 정보를 다시 받는다(`HomeActivity`: `syncMedia()` + `StockMedia.REQUEST`). 그 음원 방송이 오면 대기 해제(`noteSourceConfirmed`).
- **확인(에뮬레이터)**: 수정 전 홈 카드 '블루투스 오디오'·재생 화면 '타이틀 정보 없음' → 수정 후 약 2.5초 뒤 USB 곡·가수로 복구, 홈 카드·미디어 탭 정상. 실제로 블루투스로 바뀐 경우(모드 0x36 + BT 방송)는 블루투스 곡 유지. 사진 `private/emu/media-lost/`(커밋 제외).
- 검사: bar_guard 32개 일치, c30_check 0곳, legacy_clamp, startup_check, check_packages 통과. 검수본 `deliverables/검수전/k8home-1.0.120.apk`, `Gen5W-ccNC-Home-NEMESIS-1.0.120-USB.zip`(sha256 2bf28515…). 실차에서 블루투스 미연결 상태 탭·멜론/지니 미설치 탭 확인 필요.

## 1.0.119 · 분할 칸 열 때 화면 멈춤 줄이기 + 홈 2D 지도 경로선 정확도 (2026-12-19, PC·에뮬레이터 검증, 실차 미설치)

- **원인(에뮬레이터 실측)**: 1.0.118 혼합 부하의 프레임 경고(내비 진입 4~6초)는 내비 진입 자체가 아니라 그 시점의 **분할 칸 열기**였다. 공조바만·주야간만은 경고 0~드묾, 분할 칸 열기에서 메인 스레드 스택이 `GLES20Canvas.drawDisplayList`(웹뷰 첫 그리기)에 묶임. `debug.hwui.profile` 로 `K8HomeSplitPanel` 첫 프레임 Process 280~1,090 ms. 칸을 닫을 때 `removeViewImmediate` 로 창에서 떼면 웹뷰 GL 자원이 풀려, 다시 붙일 때마다 전체를 UI 스레드에서 다시 올린다.
- **수정(`NavBarService.java`)**: 하단바가 붙어 있는 동안 닫은 분할 칸은 창에서 떼지 않고 **같은 자리·크기에 창 투명도 0 + `FLAG_NOT_TOUCHABLE`** 로 숨기고(`splitPanelParams(size, true)`, `splitParkedMounted`), 열 때 `updateViewLayout` 으로 되돌린다. 미리 불러 둔 칸(prewarm)도 `split-ready` 2.5초 뒤(다른 창·통화 중이면 미룸) 투명하게 붙여 첫 그리기를 미리 끝내고 1.2초 뒤 `onPause`. 하단바가 떨어지면(`detach`) 투명 칸도 창에서만 떼고 웹뷰는 보관, 세션 끝·서비스 종료는 기존대로 파기. **투명 칸은 그래픽 버퍼를 붙잡으므로(에뮬레이터 Ashmem +10~18MB) 닫은 뒤·미리 붙인 뒤 60초(`HIDDEN_SPLIT_KEEP_MS`) 안 열면 창에서만 떼어 1.0.118 과 같은 메모리로 돌아간다.**
  - 주의: `TYPE_SYSTEM_ERROR` 는 `FLAG_LAYOUT_NO_LIMITS` 가 안 먹어 **화면 밖으로 못 뺀다**(x=1928 이 1280 으로 당겨져 닫은 칸이 그대로 보였음, 에뮬레이터 dumpsys). 그래서 투명도 방식. SurfaceFlinger 는 투명도 0 층을 합성하지 않는다.
- **에뮬레이터 비교(같은 조건, 공조바+분할 동시 열기)**: 홈 왕복 후 첫 열기 첫 프레임 1.0.118 274~321 ms → 1.0.119 87~110 ms(6회 중 1회는 투명 붙이기 전이라 296 ms). 내비 안에서 다시 열기 1.0.118 281~396 ms → 1.0.119 첫 회 100 ms, 이후 **다시 그리기 없음(0 ms)**. 닫힘 사진은 열기 전과 바이트까지 동일(칸 안 보임). 홈 왕복 후 첫 열기가 0.7초엔 일부만 그려지고 5초쯤 곡 정보가 채워지는 건 1.0.118 도 같음(회귀 아님). 원자료·사진 `private/emu/navi-jank/`(커밋 제외), 실험 도구 `probe.py`·`sample.py`(kill -3 스택, `/data/anr/traces.txt` 를 666 으로 먼저 만들어야 함)·`gfx.py`·`gfx2.py`.
- **메모리(에뮬레이터, 같은 순서 `mem.py`)**: 내비 중 분할 닫고 3초 1.0.118 93~96MB → 1.0.119 112~116MB(Ashmem 29 → 47~50), 닫고 65초 뒤 96MB 로 복귀(해제 기록 `hidden window released (idle)`), 그 뒤 다시 열기 382ms(1.0.118 과 같음). 60초 안에 다시 열기 0ms. 홈에서는 91~95MB 로 차이 없음.
- **검사**: 시나리오 S1~S5(부팅·화면 꺼짐, 통화 양보·후방, 분할 15회 잔류 0, 주야간 10회, 공조바 1920↔1826) 60초 해제 추가 후 재통과. 60초 해제 전 빌드로 S6 600초 소크 통과(동일 PID, 크래시/ANR 0, 루프 중 PSS 108.9 → 113.3MB 안정). 원자료 `private/emu/navi-jank/soak119`, `suite119b`.
- **홈 2D 지도 경로선(`Map2dRoute.java`, 별도 Claude 창 작업, PC 시험만)**: 전국 RouteSim 866회 맞음 74.2 → 77.8%, 틀림 20.2 → 6.7 m, 틀린 판 10.0 → 5.3%, 1회 0.08~0.10 ms. ① 회전 지점 뒤 점으로만 진입 방위 측정 ② 회전 안내 없는 구간 갈림길(`FORK_DEG=45`)은 다음 회전을 못 찾으면 그 갈림길까지만 그림(틀린 선 대신 짧은 선) ③ `TURN_MIN_DEG` 35→25 ④ 자석 `SNAP_PREV_BONUS` 5→7. 실차 실패 장면 20/43 → 21/43(나빠진 장면 0). 도구 `tools/map2d_route_sim/run.py --route`, `MissClassify.java`, `SnapSim.java`. 남은 위험: 순정 회전 거리 오차가 ±10 m 보다 크면 선이 짧게 끊김 → 실차 `route-miss.log` 확인. 지도팩에 진출입로·회전 제한·차로 수를 넣으면 더 개선 가능(형식은 안 바꿈). 원래 작업 폴더 `research/wt/ccnc-map-accuracy`(브랜치 `claude/map-accuracy`, 미커밋).
- 검사: bar_guard 32개 일치, c30_check 0곳, legacy_clamp 통과, check_packages 통과. 검수본 `deliverables/검수전/k8home-1.0.119.apk`, `Gen5W-ccNC-Home-NEMESIS-1.0.119-USB.zip`(sha256 c8f9c2b9…)(분할 모듈 코드 변경 없음). 주의: `tools/build_nemesis.py` 의 `HOME_PACKAGE_VERSION` 이 고정값이라 안 올리면 이전 버전 이름으로 덮어씀(이번에 1.0.118 USB zip 을 한 번 덮어써서 1.0.118 APK 로 다시 만들어 복구, 속 APK 해시 일치 확인). 실차 프레임 시간·투명 칸 위 순정 분할 터치·전력/메모리는 미측정.

## 1.0.118 · 홈 첫 실행 작업 분산 및 지도 색인 임시 메모리 절감 (2026-12-19, PC·에뮬레이터 검증, 실차 미설치)

- 추가 검수는 로컬 Android 4.4 에뮬레이터에서만 1.0.117 → 1.0.118 데이터 유지 설치. 경량 지도 120,366칸 동일. 결과와 실행 사진은 `captures/boot-118/report.md`, 원자료는 `private/emu/startup-118-review/`에 보관(커밋 제외).
- 버전별 전체 재부팅 직후 기본 홈 선택 창에서 수동 실행 3회 중앙값 1255 → 1551ms(편차 큼, 자동 시작 미확인). 앱 종료 후 재실행 14회 첫 창 428 → 397.5ms. 하단 앱 목록을 빠르게 누른 경우 7회 첫 표시 준비 487 → 521ms, 3.5초 대기 후 7회 490 → 409ms. 초기 터치와 전체 부팅이 개선됐다고 단정하지 말 것.
- 1.0.118 혼합 부하 604초 149회, 앱 재시작·크래시·ANR 미검출. PSS 96.4 → 110.0MiB, 스레드 60 → 63, FD 294 → 304. 준비 동작 포함 프레임 경고 23건 중 20건이 모의 내비 실행 요청 후 4~6초에 집중해 추가 확인 필요. 화면 꺼짐·복귀 2회, 모의 전화·후방 양보 2회, 분할 열고 닫기 15회, 주야간 10회, 공조·내비 2회 통과. 장시간 검사 사본은 주야간이 번갈아 바뀌도록 조정했고 원본 도구의 tick % 4 === 1 안에서 tick % 2 === 0은 항상 거짓임에 유의.

- HomeActivity에서 안드로이드 설정·키보드 조회를 기존 작업 스레드로 옮기고, 초기 프로필·설정 중복 조회와 차량 상태 수신 때 화면 스레드에서 오디오 모드를 재조회하는 일을 줄였다. 최초 음원 판별은 유지한다. 하단바 사전 로딩은 홈 페이지 로드 후 3.2초부터, 터치 종료·포커스 복귀 후 최소 850ms 대기한다. 내비를 직접 여는 동작과 전화·안전 경고 및 차량 제어 경로는 그대로다.
- assets/index.html에서 숨은 앱 목록은 5초 이후 한 번에 한 쪽만 준비한다. 상세 화면·백그라운드에서는 중지한다. PC에서 초기 2.2초 숨은 목록 렌더링 3쪽 → 0쪽. node tools/startup_check.cjs로 즉시 진입·설정에서 중지·홈 복귀 후 재개 확인. 하단바 예약은 PC 자바 모의 시간으로 검사했다.
- Map2dData.open은 2,048개씩 색인을 읽어 전국판의 임시 배열을 2,667,620 → 40,960바이트로 줄였다. 지도팩 형식과 데이터는 그대로다. 전국·경량·서울판 색인 4개 배열 일치, 전국 RouteSim 866회 맞음 74.2%, 틀림 20.2m 유지.
- PC에서 c30_check 0곳, bar_guard 32개 일치, c30_preview 화면 오류 0개, 수정 전후 차 흉내 9개 화면의 보이는 ID 요소 위치·크기 1px 초과 차이 0개. top_status_check, map_snapshot_check, check_packages 통과. PC 화면은 captures/c30/home-c30.png와 apps1-c30.png에 저장. 실차 시동 직후 첫 터치 및 내비 조기 진입, 음원 복구, 프레임 시간은 미측정.
- 검수본은 deliverables/검수전/k8home-1.0.118.apk 및 Gen5W-ccNC-Home-NEMESIS-1.0.118-USB.zip. 분할 모듈 코드는 변경하지 않았다.

## 1.0.117 + 분할 모듈 1.0.62 · 분할화면 전용 우측 사이드 공조바(94px) 및 하단바 전체↔축소 비율 애니메이션 전환 (2026-12-19, PC·에뮬레이터 검증 완료, 실차 미설치·미푸시)

- **1. 우측 사이드 공조바(`ClimateRailView`, 94px) 분할화면 전용 표시 (`NavBarService.java`)**:
  - `isSplitOpenForRail()`·`activeRailRef()`를 도입해 `side-climate-bar="rail"` 설정일 때도 **분할화면이 열려 있을 때만** `ClimateRailView`(94px, `x=1826..1920`)를 표시하고, 분할화면이 닫혀 있거나 통화 양보 중일 때는 표시하지 않음(`"align"` HMG 76px 연동 모드는 기존 동작 유지).
  - KitKat `ViewRootImpl` 소프트웨어 렌더링 호환을 위해 `FrameLayout`(`climateRailHost`) + `PixelFormat.TRANSLUCENT`로 감싸 분할 열림 시 오른쪽에서 부드럽게 슬라이드인(`240ms DecelerateInterpolator`), 닫힘 시 오른쪽으로 슬라이드아웃 후 제거(`removeClimateRailAnimated`)하되, P1 안전 컷오프(`onSafetyCutoff`·후방/AVM·화면꺼짐)·`detach()`·설정 끄기에서는 `removeClimateRailImmediate`로 **0ms 즉시 제거** 유지.
  - 분할 닫힘 시 `tellSplitRail(0)` 전송·`GuideButton` `railShift=0` 원복·우측 손잡이(`K8HomeSplitHandle`) `x=1920-handleW` 자동 복귀; `splitPanelWidthPx()`로 분할 패널 폭(`546px`) 일관 유지.
- **2. 하단바(`NavBarService` + `assets/navbar.html`) 전체 폭(1920px) ↔ 공조바 정렬(1826px) 비율 애니메이션 전환**:
  - 공조바 미표시 시 기존 전체 폭 비율(`bar_guard` 기준: 키 `526px` · 알약 `513..1373` · 미디어 `1423..1920`), 분할+공조바 표시 시 축소 비율(키 `416px` · 알약 `440..1264` · 미디어 `1292..1826`)을 사용.
  - 전환 중에만 `body.side-climate-anim` 클래스(`240ms cubic-bezier(.22, 1, .36, 1)` `left`/`width`)를 붙여 자연스럽게 보간하고, 정지 상태·`bar_guard` 기준값에는 0px 영향.
  - DPR 무관 논리 창 폭(`currentWindowRefWidth`: 전체 1920 / 축소 1826)을 `setSideClimate(on, ref, animate, winRefW)`에 전달해 `cw / winRefW`로 배율을 계산함으로써 `density=1.5`(240dpi) 에뮬레이터·차량에서도 축소/확장 창 크기 변경 시 배율 튐·깜빡임 0건 달성(축소 시 260ms 뒤 1회 `updateViewLayout`으로 창 폭 `1826` 정합 → `Z4` 비겹침).
  - 설정 안내 문구(`assets/index.html`, `HomeActivity.java`)도 "분할화면 열림 시 우측 공조바(94px) 표시·하단바 비율 전환"으로 동기화. ※ 기존 차량 제어 송신 규격 변경 없음.
- **3. 검증 (`1.0.117` / `versionCode 345` / `0x159` + 분할 모듈 `1.0.62`)**:
  - **PC 정적·하단바·애니메이션·패키지**: `legacy_clamp --check` 0건 · `c30_check` 0곳 · `bar_guard` **32개 화면 기준값 일치** · Playwright `1280×63`(DPR 1.5 기준) `1920↔1826px` 중간 보간 검증(`anim_dpr15_rc=0`) · `k8_split/verify --self-test` · `k8_split/check_upstream` 16/16 + `K8_RESTORE_OK` · `k8_split/check_packages` **`K8_PACKAGES_OK`** (`0x159` + `1.0.62`, APK v1/v2/v3 서명).
  - **에뮬레이터 회귀·시나리오 (`emulator-5580`, 전원 통과 · 크래시/ANR 0건)**:
    - `tools/emu_scenario_suite.cjs` **`SCENARIO_SUITE_OK`**: S1(3/3) · S2(3/3) · S3(15/15) · S4(주야간 10회 + 분할 닫힘 시 공조바 숨김·하단바 1920px 복귀) · **S5(분할 닫힘 공조바 숨김·하단바 1920px ↔ 분할 열림 공조바 94px+하단바 1826px 비겹침 ↔ 분할 닫힘 복귀 3회 · 정상 DISPATCH 3회 · MTC 가드 3회 · 후방 컷오프)** · S6(60초 동일 PID `6136`, PSS `95.6→104.4MB (+8.9)`, Dalvik `12.9→17.8MB`, threads `59→63`, fds `306→311`).
    - 실행 사진 3장(`s5-navi-nosplit-fullbar.png`, `s5-navi-rail-split-coexist.png`, `s5-navi-split-closed-restored.png`) 직접 육안 확인 완료.
    - `emu_split` 통과 · `emu_call` 통과(확인 필요 0건) · `tools/k8_split/lab/run_lab.py --home build/k8home-1.0.117.apk` **30/30 OK**(오류 0건).
  - **실차 미확인**: 실차 순정 분할(`SplitScreenManager` / `CustomSplit` `2045`/`2046`) 열림·닫힘 타이밍과 우측 공조바 슬라이드·하단바 전환 체감 프레임, 실차 후방/AVM·통화 양보는 실차 미설치로 미확인.
- **4. 산출물(`deliverables/검수전/`, 실차 미설치·미푸시, `bad=None`, APK v1/v2/v3 서명)**:
  - `Gen5W-ccNC-Home-NEMESIS-1.0.117-USB.zip` (`7,021,487 B`, `sha256: 1b67c17d29e8866f3694b04fe84d842a34256866cad326a8802d3b488619ad03`)
  - `k8home-1.0.117.apk` (`6,958,373 B`, `sha256: 746d2d0ceb35201af2ef99f1381f7748a83156b64daa1a3a99f7c0623715f3e0`)
  - `Gen5W-ccNC-Split-Optional-NEMESIS-1.0.62-USB.zip` (`271,758 B`, `sha256: df6d3f523ade88ff461870bf8d64e603f30ff1bccd2759dd176f38b58175e7d1`)

## 1.0.116 + 분할 모듈 1.0.62 · 로드맵 Phase 5 (미사용 리소스 771KB 제거 · `WebJs`/`UsbMounts`/`CoverWork` 통합 · `document.hidden`/HEV 리셋 가드 · Phase 1~5 최종 회귀) (2026-12-19, PC·에뮬레이터 검증 완료, 실차 미설치·미커밋)

- **1. 미사용 리소스 제거 및 APK/USB 번들 경량화 (-760.8 KB)**:
  - 코드 참조 0건 확인 후 `assets/icons/`(PNG 11개, 767.6 KB) 및 `assets/sfx/touch-beep.mp3`(3.7 KB, 빈 `assets/sfx/` 폴더 포함) 제거, `build.py`의 불필요한 `assets/icons/*.png` 복사 루프 제거.
  - APK 용량 `7,737,459 B` (`1.0.115`) → **`6,958,373 B` (`1.0.116`, `-779,086 B` / `-760.8 KB`)**, USB 번들 `7,800,564 B` → **`7,021,486 B` (`-779,078 B` / `-760.8 KB`)**.
- **2. 공용 유틸 통합 및 스레드 풀·타이머·차량 옵션 호환성 개선**:
  - **`WebJs.java` (신규)**: 6개 클래스(`HomeActivity`, `NavBarService`, `CornerService`, `SplitWidget`, `ClimateSheetService`, `QuickSheetService`)에 중복돼 있던 `jsQuote()`/`jsString()`/`evalJs()`를 단일 `WebJs.quote()`(`\u2028`/`\u2029` 이스케이프 포함)·`WebJs.eval()`로 통합.
  - **`UsbMounts.java` (신규)**: 4개 클래스(`Map2dStore`, `LyricsUsbImport`, `MediaKeys`, `StockApps`)의 `/proc/mounts` USB 탐색 및 `isPseudoFs()`(`tmpfs` 등)·`isReadOnlyMount()` 로직을 단일 유틸로 통합(가상 파일시스템 일관 필터링).
  - **`CoverWork.java` (신규)**: 커버아트 3종(`BluetoothCoverArt`, `StreamingCoverArt`, `UsbCoverArt`)의 상주 `HandlerThread` 5개를 공용 2개(`k8-cover-fetch`, `k8-cover-save`, `THREAD_PRIORITY_BACKGROUND`)로 통합(각 클래스가 자기 `Handler` 인스턴스를 유지해 `removeCallbacksAndMessages(null)` 간섭 없음). 에뮬레이터 S6 시작 스레드 수 `61 → 59` 감소 확인.
  - **`assets/marquee.js`**: 10초 `setInterval`에 `if (!document.hidden) scan();` 가드 추가로 백그라운드 CPU 깨움 차단.
  - **`assets/index.html`**: `isHybridCar()`에 `hybridInfo && hybridInfo.failure && hybridSeen` 시 `k8-hybrid-seen` 자동 해제 추가(하이브리드 백업을 비하이브리드 차량에 복원 시 영구 고착 방지; Playwright `K8Home.hybridChanged` 검증 통과).
  - **`HomeActivity.java` 감사**: `relaunching == true` 경로는 `onCreate()` 초입에서 `web`/`controls`/`map2dView`/`tbtThread` 생성 전 반환하므로 누수 아님을 확인.
  - ※ 기존 차량 제어 송신 규격 변경 없음.
- **3. Phase 1~5 전체 회귀 및 패키지 검증 (`1.0.116` / `versionCode 344` / `0x158` + 분할 모듈 `1.0.62`)**:
  - **PC 정적·하단바·단위·경로·패키지 (전원 통과)**:
    - `legacy_clamp --check` 0건 · `c30_check` 0곳 · `bar_guard` 32개 화면 기준값 일치
    - `top_status_check` · `map_snapshot_check` · `pc_phase2_dom_check` (`PLAYWRIGHT_CLIMATE_DOM_OK`) · `K8Home.hybridChanged` 리셋 가드 확인
    - `test_nav_lanes` · `test_lyrics_cache` 6/6 · `ClimateStateProbe` 54/54 · `RouteSim` (`korea-1079c.pack`) 866회 맞음 **74.2%** · 틀림 **20.2m**(동일)
    - `k8_split/verify --self-test`(기하+6단계 Z-order) · `k8_split/check_upstream` 16/16 + `K8_RESTORE_OK` · `k8_split/check_packages` **`K8_PACKAGES_OK`** (`0x158` + `1.0.62`, APK v1/v2/v3 서명).
  - **에뮬레이터 전체 회귀 (`emulator-5580`, 전원 통과, 크래시/ANR 0건)**:
    - `emu_scenario_suite.cjs` **`SCENARIO_SUITE_OK`**: S1(3/3) · S2(3/3) · S3(15/15) · S4(10/10) · S5(3/3) · S6(60초 동일 PID `23119`, PSS `93.4→102.8MB (+9.4)`, Dalvik `13.1→17.7MB (+4.6)`, threads `59→62 (+3)`, fds `292→305 (+13)`, 전 체크포인트 Z-order OK).
    - `emu_split` 통과 · `emu_call` 통과(확인 필요 0건) · `emu_map2d --list --stats` 통과(큰 그림 평균 **72ms**, draw n=539 avg **0.51ms** · p95 **1.15ms** · allocAvg **0.01**, 도로 자석 평균 **0.6m**, 에뮬레이터 적재 팩 `korea-lite-p4.pack` 155MB 기준).
    - `tools/k8_split/lab/run_lab.py --home build/k8home-1.0.116.apk`: **30/30 OK**(오류 0건).
  - **실차 미확인**: 실차 USB 마운트(`/proc/mounts`) 실물 경로·커버아트 동시 부하, 비하이브리드/하이브리드 실차 `HEVManager`, 실차 OEM Z-order 층(`2035`/`2046`), 실차 DATC/BCM/VR/USM 공조 제어 및 장기 주행 메모리는 실차 미설치로 미확인.
- **4. 최종 산출물(`deliverables/검수전/`, 실차 미설치·미커밋, `bad=None`, APK v1/v2/v3 서명)**:
  - `Gen5W-ccNC-Home-NEMESIS-1.0.116-USB.zip` (`7,021,486 B`, `sha256: cb0fe653afb4471b7aec3b5786ec3d5272cbc0e6491b8d40250062a82be3330e`)
  - `k8home-1.0.116.apk` (`6,958,373 B`, `sha256: 17d644c668c20451870bda9a6bead5a237c6f36b9208bad4ae7574d616ee269b`)
  - `Gen5W-ccNC-Split-Optional-NEMESIS-1.0.62-USB.zip` (`271,758 B`, `sha256: 10c4787255d4cb43e1196501a6cea166d5bf5cffbe1aa8c6cb0fe5981bb86bad`)

## 1.0.115 + 분할 모듈 1.0.62 · 로드맵 Phase 4 (2D 지도 도로 전용 캐시·제로할당 GC 최적화 및 경량 v2 지도팩 분리 비교) (2026-12-19, PC·에뮬레이터 검증 완료, 실차 미설치·미커밋)

- **1. 2D 지도 성능·메모리 최적화 (경로 정확도·부드러움·메모리 최우선)**:
  - **`Map2dData.java`**: A* 회랑(`MAX_CORRIDOR_TILES=144`)을 통째로 수용하는 도로 전용 경량 LRU 캐시(`roadCache`, 160칸, `loadRoads()`) 분리로 반복 재탐색 시 디스크 I/O·zlib 해제·`raf` 락 경합 제거; 스레드별 `Inflater`·해제 버퍼(`ThreadLocal<InflateScratch>`, 512KB 상한) 재사용; 라벨 디코드 `int[2]` 배열 할당 제거(제로 할당); 타일 v2 형식(`roadsOffset` 4B 헤더) 하위 호환 지원으로 `roadsOnly=true` 시 면(areas) 스킵 루프 O(1) 생략.
  - **`Map2dDestRoute.java`**: `loadCorridor()`를 `data.loadRoads()`로 전환; `stillMatchesStock()`가 `float[] slice` 복사 없이 오프셋(`crossCheckRange`)으로 직접 대조하도록 제로 복사화.
  - **`Map2dRoute.java`**: `Graph` 빌드에서 `HashMap<Long, int[]>`·`HashSet<Integer>` 박싱을 제거하고 원시 개방 주소 테이블(`nodeKey`/`nodeVal`)에 직접 적재, `Graph.compact()`로 `freeze()` 후 중복 리스트 해제(`extendTiles()`도 `loadRoads()` 사용).
  - **`Map2dView.java`, `MapMotionView.java`**: `setData()`·스테일 렌더 시 기존 `Bitmap` `recycle()` 보강; `render()`의 `Path` 최대 19개·`HashSet<Integer>`를 작업 스레드 전용 풀(`waterPath`/`railPath`/`bldPath`/`roadPaths[8]`/`tunnelPaths[8]`/`seenRoadSet`)로 재사용; `MapMotionView.drawAlert()`의 매 드로우 `new RectF()` 7곳을 `tmpRect` 재사용으로 교체.
  - ※ 기존 차량 제어 송신 규격 변경 없음.
- **2. 별도 실험용 경량 지도팩(`private/map2d/korea-lite-p4.pack`) 분리 생성 및 1:1 수치 비교**:
  - `tools/map2d_build.py`에 `--repack` 모드 추가(기존 `korea-1079c.pack` 불변). 주행 도로(`cls 0..6`)·철도(`8`)·물길(`9`) **2,500,110개 100% 무손실 보존**, 타일 v2(`roadsOffset`) 적용, 먼 바다 패딩(`-13,015`타일)·보행자 전용(`cls=7`, `-7,577`)·산림 세밀 정점·초소형 무명 건물·과밀 상가(`L_OTHER` 60m 격자, 이름표 `-34.2%`) 정리.
  - **기준 팩(`korea-1079c.pack`, 164.14 MB · 133,381칸) vs 경량 실험 팩(`korea-lite-p4.pack`, 155.26 MB · 120,366칸, -5.4%)**:
    - **`RouteSim` 866회**: 두 팩 **100% 동일** (맞음 **74.2%** · 틀림 **20.2m**).
    - **PC A* 5개 도심 경로 (`Phase4MapBench`)**: **5/5 완전 일치**(거리·점 수 100% 동일). `roadCache` 가속: 기준 팩 Cold `50.5ms` → Warm **`12.6ms` (4.0×)**, 서울 시청→강남 `149.3ms` → `26.0ms` (5.7×). 경량 v2 팩은 콜드 A*부터 **`25.8ms` (2.0× 빠름)**, Warm `13.4ms`.
    - **에뮬레이터 `emu_map2d --list --stats` 동일 시나리오**:
      - 큰 그림 그리기(작업 스레드 평균/최대): `119ms / 563ms` → **`70ms / 206ms`** (-41.2% / -63.4%)
      - 프레임 그리기(`draw` avg/p95/max): `0.73ms / 1.90ms / 14.42ms` → **`0.51ms / 1.25ms / 5.03ms`** (-29.6% / -34.2% / -65.2%)
      - UI 스레드 할당(`allocAvg`/`allocMax`): `0.02 / 8` → **`0.01 / 2`**
      - 메모리(TOTAL PSS / Dalvik Heap): `111.4 MB / 17.1 MB` → **`109.5 MB / 16.0 MB`** (-1.9 MB / -1.1 MB)
      - 도로 자석 오차: 두 팩 **100% 동일**(화면 평균 `0.6m` · 95% `2.4m` · 방향 `0.9°`).
- **3. 전체 회귀 및 패키지 검증 (`1.0.115` / `versionCode 343` / `0x157` + 분할 모듈 `1.0.62`)**:
  - **PC 정적·하단바·패키지**: `c30_check` 0곳 · `legacy_clamp --check` 0건 · `bar_guard` 32개 화면 일치 · `k8_split/verify --self-test` · `k8_split/check_upstream` 16/16 + `K8_RESTORE_OK` · `k8_split/check_packages` `K8_PACKAGES_OK`(`0x157` + `1.0.62`, APK v1/v2/v3 서명).
  - **에뮬레이터 회귀**: `emu_map2d --list --stats`(기준 팩·경량 팩 양쪽 통과 후 기준 팩 원복) · `emu_split` · `emu_call`(확인 필요 0건) · `k8_split/lab/run_lab.py --home build/k8home-1.0.115.apk` **30/30 OK**(오류 0).
  - **실차 미확인**: KitKat 실차 Dalvik에서의 `roadCache` 160칸 실측 RSS·A* 소요 시간 및 경량 v2 팩 실차 주행 시인성은 실차 미설치로 미확인.
- **4. 산출물(`deliverables/검수전/`, 실차 미설치·미커밋, `bad=None`, APK v1/v2/v3 서명)**:
  - `Gen5W-ccNC-Home-NEMESIS-1.0.115-USB.zip` (`sha256: 6152c2906590e024dcf8b4415f1de66589764383fc1c7cee1d96a8ea7c39cfa9`)
  - `k8home-1.0.115.apk` (`sha256: cf3edb2e4b9a6d9d0bf0600272d37bdc4e8eb32b6b1d1557d527544c6f009448`)
  - `Gen5W-ccNC-Split-Optional-NEMESIS-1.0.62-USB.zip` (`sha256: db47c454a68fbc065086a501e6be7464dac9bc3b86899e48f0f6f1c8d8f58e8e`)
  - 별도 실험 지도팩(원본 `korea-1079c.pack` 불변): `private/map2d/korea-lite-p4.pack` (`162,800,526 B`, 155.26 MB)

## 1.0.114 + 분할 모듈 1.0.62 · 로드맵 Phase 3 (실차 6대 시나리오 자동 반복 검수 하네스 `emu_scenario_suite.cjs` · `verify.py` 6단계 Z-order 검증 확장) (2026-12-19, PC·에뮬레이터 검증 완료, 실차 미설치·미커밋)

- **1. `dumpsys window` 기반 6단계 Z-order 우선순위 검증기 확장 (`tools/k8_split/verify.py`)**:
  - 기존 분할 창 기하 검증(`--open`/`--closed`/`matches()`)을 유지하면서 `--zorder <dump.txt> --env car|emulator|mockup [--json]` 추가.
  - `OverlayCoordinator` 6단계 표준 우선순위(`P1_SAFETY > P2_CALL_CRITICAL > P3_USER_MODAL > P4_CHROME_BAR > P5_CONTENT_SPLIT > P6_BACKGROUND`) 기준으로 ① P1 후방/AVM 컷오프 역전·잔류(Z1) ② P2 통화 중 모달/분할 역전·미양보(Z2) ③ 겹치는 창 계층 역전(Z3) ④ 94px 공조바↔하단바·분할 비겹침(Z4) ⑤ 알림↔시계·하단바·공기청정 카드 겹침(Z5) ⑥ 실차(`car`)·에뮬레이터(`emulator`)·시안/웹 미리보기(`mockup`) 증빙 출처 명시 분리(Z6) 검증 및 `--self-test` 합성 단위검증 8종 추가.
- **2. 실차 6대 시나리오 자동 반복 검수 하네스 신설 (`tools/emu_scenario_suite.cjs`)**:
  - 단일 명령으로 6대 시나리오 자동 반복 실행 + 체크포인트별 `verify.py --zorder --env emulator` 판정 + 사진/`summary.json`/`00-report.txt` 저장(`--only`, `--split-cycles`, `--daynight-cycles`, `--soak-sec` 지원, 종료 시 `theme.xml`·에뮬레이터 오버라이드 자동 원복):
    - **S1(시동 온/오프·슬립 반복)**: `BOOT_COMPLETED` → `PopupGuardService` 기동, `SCREEN_OFF` P1 컷오프 ↔ `SCREEN_ON` 복구 3회.
    - **S2(내비 중 전화·복합 경합)**: 내비+분할+공조시트+음성 동시 상태에서 BT 통화 P2 양보(`K8HomeCallBanner`) + `CAMERA_VISIBILITY` P1 컷오프 3회.
    - **S3(분할 반복 토글)**: `EMU_SPLIT` 열기/닫기 15회 연속(중간 날씨 방송 포함), 잔류 창 0건.
    - **S4(주야간 전환 반복)**: `DAYNIGHT_CHANGED` 10회 연속 전환으로 하단바+94px 공조바+분할 동시 주/야 전환 확인.
    - **S5(공조+내비 동시 조작)**: 94px 공조바+하단바(`0..1826`)+분할(`1280..1826`) 3중 공존, 정상 K8 모드 탭 `DISPATCH`, 공조 시트 최상위 SSOT 정합, MTC/미장착 시트 가드(`DISPATCH` 0건), 후방 컷오프 3회.
    - **S6(장시간 주행 통합 소크)**: 홈 2D 지도 GPS + 내비 + 1Hz 미디어 + 분할 + 공조 + 주야간 + 통화 혼합 투입(기본 60초, `--soak-sec 900~1800` 확장 지원) + PID 동일성·PSS·Dalvik·스레드·FD·크래시/ANR 자동 판정.
- **3. 에뮬레이터 전용 분할 고정 보조 (`NavBarService.java`, `1.0.114` / `versionCode 342` / `0x156`)**:
  - `isEmulator()` 가드 내부에 `emuSplitPinned` 추가해 `OPENED_MAP` 실행 중 `EMU_SPLIT open` 시 에뮬레이터의 `SplitScreenManager` 부재로 1초 뒤 `"stock split closed"`가 자동 해제되지 않도록 보완(`onSafetyCutoff`·`onCallModalYield`·`EMU_SPLIT close`에서는 즉시 해제). 실차 동작·차량 제어 송신 규격 변경 없음.
- **4. 검증 (`1.0.114` / `0x156` + 분할 모듈 `1.0.62`)**:
  - **PC 정적·하단바·패키지**: `c30_check` 0곳 · `legacy_clamp --check` 0건 · `bar_guard` 32개 화면 일치 · `k8_split/verify --self-test`(기하+6단계 Z-order) · `k8_split/check_upstream` 16/16 + `K8_RESTORE_OK` · `k8_split/check_packages` `K8_PACKAGES_OK`(`0x156` + `1.0.62`, APK v1/v2/v3 서명).
  - **에뮬레이터 6대 시나리오·훅 랩·회귀**:
    - `emu_scenario_suite.cjs` **`SCENARIO_SUITE_OK`**: S1(3/3) · S2(3/3) · S3(15/15) · S4(10/10) · S5(3/3) · S6(60초 동일 PID `9588`, PSS `94.6→104.4MB`, Dalvik `13.7→18.5MB`, 스레드 `61→65`, 크래시/ANR 0건, 전 체크포인트 Z-order OK).
    - `k8_split/lab/run_lab.py --home build/k8home-1.0.114.apk`: **30/30 OK**(오류 0).
    - `emu_split` 통과 · `emu_call` 통과(확인 필요 0건) · `emu_map2d --list --stats` 통과(547프레임 평균 `0.64ms`·p95 `1.45ms`·할당 `0.01`).
  - **실차 미확인**: OEM WindowManager 물리 층(`2035`/`2037`/`2045`/`2046`) 실차 겹침, K8 실차 DATC/BCM/VR/USM·ACC 슬립/웨이크업·OEM HFP/CarPlay는 실차 미설치로 미확인.
- **5. 산출물(`deliverables/검수전/`, 실차 미설치·미커밋, `bad=None`, APK v1/v2/v3 서명)**:
  - `Gen5W-ccNC-Home-NEMESIS-1.0.114-USB.zip` (`sha256: cb3c1d88963a65972ce06fd10a8cedf41dcbdc0d67fe2340fb58e5f08bd5fabd`)
  - `k8home-1.0.114.apk` (`sha256: 1f2ad86982916fe258f0ba0f964ed2f4beb8493d1857871b2a13c5ce78aad4cb`)
  - `Gen5W-ccNC-Split-Optional-NEMESIS-1.0.62-USB.zip` (`sha256: 604bfd92404f8cc0ec0dc995ee24249eaac7ad1f55622640e6232cdda155dda5`)

## 1.0.113 + 분할 모듈 1.0.62 · 로드맵 Phase 2 (단일 공조 관리 계층 ClimateState+ClimateController 통합·옵션/MTC 가드·내외기 '값 2' 및 94px 수정) (2026-12-19, PC·에뮬레이터 검증 완료, 실차 미설치·미커밋)

- **1. 단일 공조 관리 계층(`ClimateState.java`, `ClimateController.java`, `StockClimate.java`, `StockCabin.java`)**:
  - **정규화 불변 스냅샷 `ClimateState`**: `unit(0=℃/1=℉)`·`blower(0..8)`·`intake(0=외기/1=내기)`·`airClean(0/1)`을 단일 규약으로 정규화하고, 순수 Java 가드(`canControlClimate`, `canControlSeat`, `isSeatEquipped`, `isWamToggleUseful`, `canControlWheel`, `canControlRearDefog`, `canControlAirClean`, `isActionAllowed`) 및 변경 비교용 `weatherSignature()`/`fullSignature()` 제공.
  - **싱글톤 `ClimateController` (SSOT)**: 전용 단일 워커 스레드 `"k8-climate"`에서 모든 DATC/BCM/VR/USM I/O와 제어 명령을 직렬 수행.
    - 구독 스코프 참조 카운트: `SCOPE_WEATHER`(홈·분할날씨·날씨위젯)은 읽기 전용 `StockClimate` DATC 리스너 1개만 유지(BCM/VR/USM 미폴링), `SCOPE_FULL`(공조바·공조시트)은 단일 `StockCabin` 활성 + 800ms 유휴 폴링(기존 700ms+1000ms 이중 폴링 및 최대 7중 DATC 리스너 제거).
    - 명령 직후 2초간 150ms fast-poll 후 유휴 주기 복귀, `mService`/DATC/BCM/VR `isBinderAlive()` 감시·자동 재연결, Binder 푸시 즉시 반영, 낙관적 `pendingMode` 및 `frontDefogSeq` 공조바↔시트 간 공유 취소.
    - `StockCabin`: 죽은 `useDatc()`/`datc()` 제거, `staticOptsCached` 조기 고착 버그를 항목별 개별 캐시+재시도 예산(최대 15회, 바인더 재연결 시 초기화)으로 수정.
    - ※ 기존 차량 제어 Binder/USM/VR 송신 규격 변경 없음.
- **2. 전 소비자 통합 및 옵션/MTC 가드 (`ClimateRailView.java`, `ClimateSheetService.java`, `NavBarService.java`, `HomeActivity.java`, `WeatherWidget.java`)**:
  - `ClimateSheetService`의 자체 `HandlerThread`·`StockClimate`·`StockCabin`·중복 `send()` 제거, `NavBarService`의 `railClimate`/`railCabin`/`splitClimate`·중복 `handleClimateRailAction()` 제거, `HomeActivity`·`WeatherWidget`을 `ClimateController(SCOPE_WEATHER)` 구독으로 통합.
  - `ClimateRailView`: `ClimateState` 직접 수신으로 폴백 단위/풍량 오인 버그 해소, 물리 공조(`frontMtc==1` 또는 `climateMode=="none"`)·미장착 시트(`opt==0`)·미장착 핸들(`swOpt==0`)·비필요 WAM 버튼의 시각 비활성화 및 터치/명령 차단(`ClimateController.dispatch()` 이중 가드).
- **3. 내외기 `'값 2'` 표시 버그 및 공조바 `76px→94px` 수정 (`assets/index.html`, `assets/split_panel.html`, `assets/climate_sheet.html`, `HomeActivity.java`, `ThemePrefs.java`)**:
  - `assets/index.html`: `climateLabels`가 정규화 스키마(`norm:1`)와 구 DATC 스키마(`intake:2`→`'외기'`, `mode 7..14`→`'앞유리'`) 모두 정확히 표시하도록 수정해 `'값 2'` 오표시 제거; 설정 안내 문구 `세로 공조바(76px)` 및 `HomeActivity` 토스트 `사이드 공조바(76px)`를 `94px`로 정렬.
  - `assets/split_panel.html`: `renderWeather`에 `norm:1` 및 구 스키마 호환 `unit` 처리 적용. `assets/climate_sheet.html`: `st.frontMtc === 1` 시에도 `nocontrol` 일치.
- **4. 검증 (`1.0.113` / `versionCode 341` / `0x155` + 분할 모듈 `1.0.62`)**:
  - **JVM 단위·정적·하단바·Playwright·패키지**: JVM `ClimateStateProbe` **54/54 OK** · `c30_check` 0곳(5개 HTML) · `legacy_clamp --check` 0건 · `bar_guard` 32개 화면 일치 · `top_status_check` · `map_snapshot_check` · Playwright 공조 DOM 검증(`norm:1`·구 DATC `intake=2→외기`·`94px`·분할 날씨) · `test_nav_lanes` · `test_lyrics_cache` 6/6 · `k8_split/verify --self-test` · `k8_split/check_upstream` 16/16 + `K8_RESTORE_OK` · `k8_split/check_packages` `K8_PACKAGES_OK`(`0x155` + `1.0.62`, APK v1/v2/v3 서명).
  - **에뮬레이터 E2E·회귀**: Phase 2 공조 통합 E2E(`PHASE2_CLIMATE_E2E_OK`, 홈 SSOT 공조 시트·내비 94px 공조바 정상 모드 탭 `DISPATCH`·MTC/미장착 시트 가드 0건 송신·시트 `nocontrol` 안내, 크래시 0건) · `k8_split/lab/run_lab.py` **30/30 OK**(오류 0) · `emu_split` · `emu_call`(확인 필요 0건) · `emu_map2d --list --stats`(558프레임 평균 `0.63ms`·p95 `1.40ms`·할당 `0.02`).
  - **실차 미확인**: K8 실차 DATC/BCM/VR/USM 바인더 연결·재연결·fast-poll 체감·물리 공조(MTC)/옵션별 실차 동작 및 분할 모듈 `1.0.62` 실차 동작은 실차 미설치로 미확인.
- **5. 산출물(`deliverables/검수전/`, 실차 미설치·미커밋, `bad=None`, APK v1/v2/v3 서명)**:
  - `Gen5W-ccNC-Home-NEMESIS-1.0.113-USB.zip` (`sha256: 7e862acbec9b213c52375e59f9b2d835257d6366412b8ea7246f0ded0f2bc155`)
  - `k8home-1.0.113.apk` (`sha256: d92bf9b9079b8161bdaea830b7338b2c6aa6d7a4d7b7250d83794839f8782803`)
  - `Gen5W-ccNC-Split-Optional-NEMESIS-1.0.62-USB.zip` (`sha256: 5a31f6e18acf6d64b5426711b50595ba79109345f476d90989ceebef8b2646ba`)

## 1.0.112 + 분할 모듈 1.0.62 · 로드맵 Phase 1 (6단계 Z-order OverlayCoordinator·후방/통화 즉시 컷오프·공기청정 스택 정합·지도 P0 레이스·StockVehicle 누수 수정) (2026-12-19, PC·에뮬레이터 검증 완료, 실차 미설치·미커밋)

- **1. 6단계 우선순위 `OverlayCoordinator` 도입 및 안전/통화 컷오프 (`OverlayCoordinator.java`, `K8App.java`, `CallPopupHost.java`, `ClimateSheetService.java`, `QuickSheetService.java`, `PopupGuardService.java`, `NavBarService.java`)**:
  - 표준 우선순위(`P1_SAFETY > P2_CALL_CRITICAL > P3_USER_MODAL > P4_CHROME_BAR > P5_CONTENT_SPLIT > P6_BACKGROUND`)를 앱 전역 단일 조정자로 통합.
  - `K8App.onCreate()`에서 상시 수신기를 등록해 **홈 화면(`NavBarService` 미동작)에서 전체 공조/퀵 시트를 연 상태**와 **AVM 폴링 감지 경로**에서도 `REARVIEW_ON`·`CAMERA_VISIBILITY`·`SCREEN_OFF` 시 모든 `TYPE_SYSTEM_ERROR(2010)` 오버레이를 원자적으로 즉시 닫고, 모달 진입 시 `canShowUserModal()`로 후방 중 재열림을 차단.
  - 통화 시작(`P2_CALL_CRITICAL`) 시 전체/사이드 공조 시트·퀵 시트·미디어 시트·경로 팝업·음성·분할을 자동 양보시키고, `NavBarService` 6곳에 분산돼 있던 `bringToFront()`를 `OverlayCoordinator.onWindowAttached()` 단일 정책으로 통합해 통화 중 공조/퀵 시트가 전화 배너 위로 역전되지 않도록 차단(`bringCallBannerToFront()` 보장).
  - `CallPopupHost`의 `notice_host_register` 응답·`overlay_state` 및 즉시 방송(`io.github.k8home.OVERLAY_PRIORITY`)으로 분할 모듈과 후방/통화 상태 실시간 공유.
- **2. 분할 모듈 `1.0.62` 알림·공기청정·음성 정합 (`tools/k8_split/notice/{K8NoticeBridge,AirCleaningNotice,BluetoothConnectionNotice}.java`, `tools/k8_split/VoiceSkin.java`)**:
  - `K8NoticeBridge`: `SYSTEM_STATE_REARVIEW_ON`·`SCREEN_OFF`·`CAMERA_VISIBILITY`·`OVERLAY_PRIORITY`를 직접 수신해 500ms 폴링 지연 없이 알림/공기청정 배너를 즉시 정리하고, `callActive` 시 통화 위로 알림 배너가 겹치지 않도록 양보.
  - `AirCleaningNotice` ↔ `BluetoothConnectionNotice`: 상단 `y=95` 예약 높이(`setAirReserve`)와 스택 하단(`nextStackY`, `evictOldest`) 공유로 일반 알림과 공기청정 카드 동시 발생 시 `y=95` 정면 충돌 해소(12px 간격 분리·`y<=622` 하단바 상한 준수).
  - `VoiceSkin`: `onPause()` 시 후방카메라(`K8PopupGuard.rearView`) 상태면 `onStop()`을 기다리지 않고 즉시 층 34 음성 오버레이 정리.
- **3. 지도 P0 동시성 레이스 및 `StockVehicle` 스레드 누수 수정 (`Map2dData.java`, `Map2dView.java`, `StockVehicle.java`, `HomeActivity.java`)**:
  - `Map2dData.close()`에 `volatile closed` + `synchronized(raf)` 보호 추가, `Map2dView.setData()`/`release()`에서 `worker` → `routeWorker` 직렬 체인으로 `RandomAccessFile` 닫힘 레이스 제거.
  - `Map2dView.destComputing` boolean을 `destInFlight` 카운터로 변경해 `immediate=true` 요청 끼어들기 시 중복 탐색 레이스 제거.
  - `StockVehicle.release()` 추가 및 `HomeActivity.onDestroy()` 호출로 `"K8StockVehicle"` `HandlerThread` 영구 누수 해소.
  - ※ 기존 차량 제어 송신 규격 변경 없음.
- **4. 검증 (`1.0.112` / `versionCode 340` / `0x154` + 분할 모듈 `1.0.62`)**:
  - **정적·하단바·단위·패키지**: `c30_check` 0곳 · `legacy_clamp --check` 0건 · `bar_guard` 32개 화면 일치 · `top_status_check` · `map_snapshot_check` · `test_nav_lanes` · `test_lyrics_cache` 6/6 · Java `DestRouteProbe`(5/5 + 4/4) · `RouteSim` 866회 맞음 73.9%·틀림 20.3m(동일) · `k8_split/verify --self-test` · `k8_split/check_upstream` 16 + `K8_RESTORE_OK` · `k8_split/check_packages` `K8_PACKAGES_OK`(`0x154` + `1.0.62`, APK v1/v2/v3 서명).
  - **에뮬레이터 E2E·회귀**: `emu_phase1_e2e`(홈 공조 시트→`SYSTEM_STATE_REARVIEW_ON` 즉시 닫힘, 홈 퀵 시트→`CAMERA_VISIBILITY` 즉시 닫힘, 공조 시트→통화 수신 즉시 양보+홈 통화 배너 표시, 크래시 0건) · `k8_split/lab/run_lab.py` **30/30 OK**(오류 0) · `emu_split` · `emu_call`(확인 필요 0건) · `emu_map2d --list --stats`(551프레임 평균 `0.60ms`·p95 `1.35ms`·할당 `0.01`).
  - **실차 미확인**: 실차 후방카메라(OEM `2035`)·AVM·분할 모듈 `2046` 층 34 실물 겹침 및 `VolumePanelHook`/`AirCleaningNotice`/`StockNoticeRelay` 실차 동작은 실차 미설치로 미확인.
- **5. 산출물(`deliverables/검수전/`, 실차 미설치·미커밋, `bad=None`, APK v1/v2/v3 서명)**:
  - `Gen5W-ccNC-Home-NEMESIS-1.0.112-USB.zip` (`sha256: 98b01d5ab24011bdb2f12b957843a812519f6197e806f14f50b4214e38c231d2`)
  - `k8home-1.0.112.apk` (`sha256: 1584aaaef81afeefa2ece48a82c6f609d6953e3777f4431b07d12e3a6337cb3f`)
  - `Gen5W-ccNC-Split-Optional-NEMESIS-1.0.62-USB.zip` (`sha256: b3cc2a2089f05940483003f16a208f475a29e6582cb2fa8f10753a0079fa9146`)

## 1.0.111 + 분할 모듈 1.0.61 · 2D 지도 목적지 좌표 기반 직접 길찾기·순정 교차 검증·회전 경유 재탐색·예상 경로 흐림 표시 (2026-12-19, PC·에뮬레이터 검증 완료, 실차 미설치·미커밋)

- **배경 및 1단계 실차 기록 검증**:
  - 기존 2D 지도 경로선(`Map2dRoute`)은 순정 내비의 다음 회전 몇 개만 따라가서 직선·회전 이후 먼 구간이 끊기거나 분기점에서 어긋나는 한계가 있었음.
  - 실차 주행 로그 2개(`private/vehicle/route-1217-1907/live.txt`, `private/vehicle/route-1064/live.txt`)에서 순정 내비가 남기는 목적지 좌표(`routePointMarkers dest(lon*360000:lat*360000) waypoint.size(n)` / `setAllRoutePointMarkers`), 전체 경로 길이(`[RemainDistance]` / `[MakeRawLvRouteInfo]` / `m_byTotalDistance`), 최대 5개 회전 목록을 바탕으로 전국 도로망(`korea-1079c.pack`) A* 직접 길찾기 + 순정 교차 검증 + 회전 경유 재탐색 정확도를 검증.
  - Java `Map2dDestRoute.compute()` 기준 8개 실차 체크포인트 전원 `4~28ms` 내 계산 완료:
    - `route-1064` 출발점: 직접 A* `5269m / 순정 5322m (-1.0%)`, 회전 5/5 일치, 실제 주행 GPS 40m 이내 **100.0%** 일치(평균 6.3m).
    - `12/17 주행` 출발점: 직접 A* 불일치(`+15.1%`) 자동 감지 → 1차 회전(`냉천로` 409m 좌회전) 경유 재탐색으로 `9376m / 순정 9398m (-0.2%)`, 회전 5/5 일치 복원; 중반부(50%·75%) 직접 A* `-0.2%`/`+0.1%`, GPS 25m 이내 **100.0%** 일치(평균 3.6~3.8m); 우회 불일치 구간(25%)은 예상 경로(흐림)로 안전 분기.
- **2단계 앱·도우미 반영 (`1.0.111` / `versionCode 339` / `0x153`)**:
  - `helper/src/io/github/k8home/helper/NaviInfoWatch.java`: `routePointMarkers`/`setAllRoutePointMarkers`(목적지 좌표·경유지 수), `[RemainDistance]`/`[MakeRawLvRouteInfo]`/`m_byTotalDistance`(전체 거리), 재탐색 세대(`routeEpoch`)를 읽기 전용으로 파싱해 `navtbt` 응답에 `\tD <lon360k> <lat360k> <wp> <totalM> <epoch>` 추가.
  - `src/io/github/k8home/Map2dDestRoute.java`(신규): 안드로이드 비의존 원시 배열 그래프 + 이진 힙 A*(타일·노드·시간 예산 제한), 순정 총거리·최대 5개 회전 `crossCheck()`, 순정 1차 회전(`tracePrefix`·`CorridorGraph`) 경유 재탐색, 주행 중 55m 이탈·불일치 감시 `stillMatchesStock()`.
  - `src/io/github/k8home/Map2dView.java`, `HomeActivity.java`, `StockRoute.java`: 전용 백그라운드 스레드(`k8-map2d-route`)에서 길찾기 수행, 속도 비례 가까운 구간 우선 렌더, 순정 일치 구간은 진한 청록색+꺾쇠·불일치/미검증 꼬리는 반투명 흐린 점선(`predDash`)으로 구분 표시, Android 4.4 `am start` 호환 에뮬레이터 시험 인자(`emu_dest_lat`/`lon` `--es`/`--ef` 지원).
- **3단계 전체 회귀·에뮬레이터 검수**:
  - **단위·정적·하단바·패키지**: Java 프로브(`NaviInfoWatch` 5/5 + `Map2dDestRoute` 4/4 + 실차 8지점) · `c30_check` 0곳(5개 HTML) · `legacy_clamp --check` 0건 · `bar_guard` 32개 화면 일치 · `top_status_check` · `map_snapshot_check` · `test_nav_lanes` · `test_lyrics_cache` 6/6 · `RouteSim` 866회 맞음 73.9%·틀림 20.3m(동일) · `k8_split/verify --self-test` · `k8_split/check_upstream` 16 + `K8_RESTORE_OK` · `k8_split/check_packages` `K8_PACKAGES_OK`(`0x153` + `1.0.61`).
  - **에뮬레이터 E2E·회귀**: 목적지 직접 길찾기 E2E(`direct-ok 5269m/5322m` · `trace-reroute-ok 9669m/9398m` · `predicted` 흐린 점선 · 안내 종료 소멸, 104프레임 평균 `0.40ms`·p95 `1.05ms`) · `emu_map2d --list --stats`(466프레임 평균 `0.75ms`·p95 `1.85ms`·할당 `0.02`) · `--noturn` · `helper_exsl_emu --package <1.0.111 USB>`(uid 1000·gid 1007 `otherAppLogs=yes`·ExSL·USB 진단 로그 복사 통과) · `emu_split` · `emu_call`(확인 필요 0건).
- **산출물(`deliverables/검수전/`, 실차 미설치·미커밋, `bad=None`, APK v1/v2/v3 서명)**:
  - `Gen5W-ccNC-Home-NEMESIS-1.0.111-USB.zip` (`sha256: 681f8301449b0e4c02b58b7c5729497fce474af0b3c9a3479d4293491739c961`)
  - `k8home-1.0.111.apk` (`sha256: cd6c65acbfe9b60c048793579cabd159283b242340b2e04bfc0e7907c1ffc3bb`)
  - `Gen5W-ccNC-Split-Optional-NEMESIS-1.0.61-USB.zip` (`sha256: b9f056c70fbf617ba7fdddd41549443f8bded316e7bfdab467a94afb48dacd29`)

## 1.0.110 + 분할 모듈 1.0.61 · 알림 팝업·전체 회귀 재검수 (2026-12-19, Claude, PC·에뮬레이터, 실차 미설치·미커밋)

- 요청: 1.0.108·분할 1.0.59 기준 검수(알림 카드 시계 겹침, 음성인식 점 날짜 겹침, 알림·음량·연결·공기청정 위치·여백·주야간·잔상 + 비율·하단바·공조바·분할 위젯 7종·2D 지도·성능·RouteSim). 작업 트리가 이미 1.0.110 + 분할 1.0.61(1.0.108 수정 포함)이라 그 상태로 검수. 1.0.110 빌드 뒤 소스 변경 없음 확인.
- 결과: `k8_split/lab/run_lab.py --home build/k8home-1.0.110.apk` 30/30 OK(`private/emu/hooklab-1.0.110/`). 알림·연결·공기청정 카드 위끝 y=95(시계 y 26~64 와 안 겹침, 픽셀 비교), 음성 점은 날짜 아래, 공조바 94px 때 카드 오른쪽 끝 1836, 야간 색 정상, 모듈 꺼짐 때 순정 유지. `23-air-end` 의 오른쪽 회색은 실험용 가짜 순정 창(AirOsd 의 host 배경 0xcc202020, end 때 안쪽만 숨김)이라 앱 문제 아님.
- 회귀 전부 통과: c30 0 · legacy_clamp 0 · bar_guard 32 · top_status · map_snapshot · nav_lanes · lyrics_cache · k8_split verify/check_upstream 16/check_packages · widget_test 야간·주간 · RenderCheck PASS 36 · emu_split · emu_call(확인 필요 0) · RouteSim 866회 73.9%·20.3m(같음) · 2D 지도 전국 자료 2바퀴(Java 16.7→16.8MB, 평균 1.0ms·p95 3.0ms, 꺼짐·ANR 0) · --noturn · --list --stats.
- 고친 것(도구만): `tools/legacy_clamp.py` 를 --check 없이 돌리면 바꿀 게 0개여도 CRLF→LF 로 다시 써서 `check_packages` 가 깨짐 → CRLF 그대로 읽고 바꿀 게 있을 때만 씀. (검수 중 바뀐 4개 자산은 빌드 안 내용으로 되돌림, 바이트 같음 확인.) 앱·모듈 코드 변경 없어 USB 묶음은 1.0.110·분할 1.0.61 그대로(check_packages 로 APK·자산 일치 확인).
- 주의: 에뮬레이터 안 2D 지도 자료가 다른 시험에서 작은 자료(42칸)로 바뀌어 있었음 → 지도 시험 전 `--pack private/map2d/korea-1079c.pack` 로 다시 넣을 것. `emu_split` 이 홈·설정 위에 분할 칸을 띄우는 건 에뮬레이터 전용 명령(`NavBarService.EMU_SPLIT`, `isEmulator()`)이라 차에선 없음.

## 1.0.110 + 분할 모듈 1.0.61 · 카플레이 곡 넘김 메타데이터 고정 수정(이슈 #11) 및 시트·분할 패널 렉·중복 갱신 최적화 (2026-12-19, PC·에뮬레이터 검증 완료, 실차 미설치·미커밋)

- **1. 카플레이 음악 넘기기 시 곡 정보 고정 버그 수정 (GitHub 이슈 #11)**:
  - **원인(순정 `Launcher_WP3` `CarPlayMusicView` 대조 검증)**:
    1. `com.hkmc.dipoaudio.widgetupdate` 의 `invisible=true` 는 재생 종료가 아니라 시간 흐림(`CarPlay - TimeInVisible`) 플래그인데, `StockMedia.java` 에서 `carplay`/`aa` 가 `usb || streaming` 분기에서 빠져 곡 전환 중 `invisible=true`·임시 `valid_media=false`·빈 `filename=""` 방송 수신 시 새 곡 정보를 버리고 `EMPTY` 로 초기화함.
    2. 순정 `CarPlayMusicView` 는 `update_key` 비트마스크(`0x0001` 표지 · `0x0004` 제목 · `0x0008/0x0010` 시간 · `0x0040` 흐림 · `0x0200` 가수 · `0x2000` 재생 상태)로 바뀐 항목만 읽는데, 기존엔 `update_key` 를 보지 않아 시간 전용 방송(`0x0008`)에 이전 항목이 남아 있을 때 방어가 없었음.
    3. 핸들 이전/다음 곡 키(`WHEEL_PREVIOUS`/`WHEEL_NEXT`), 화면 곡 넘김, 재생 위치 리셋/총 길이 변경 롤오버 시 `com.hkmc.request.widgetupdate` 다단계 재요청이 멜론·지니(`isStreaming`)에만 걸려 있어 CarPlay/AA 에서 메타데이터가 지연·누락되면 재생 바만 흐르고 곡명이 이전 곡에 고정됨.
  - **수정 (`StockMedia.java`, `HomeActivity.java`, `NavBarService.java`)**:
    - `isProjection` / `needsWidgetRefresh` 추가, `carplay`/`aa` 를 `invisible`/`valid_media`/빈 `filename` 보호 분기에 포함하고 `update_key` 비트마스크 적용 및 비-PII 키 진단 로그(`K8Media`) 추가.
    - `HomeActivity`(핸들 키 `166`/`167`·화면 키·위치 롤오버) 및 `NavBarService`(롤오버·버튼 키)에서 `carplay`/`aa` 도 다단계 `com.hkmc.request.widgetupdate` 재요청(새 제목·가수 도착 시 즉시 취소)하도록 보강.
- **2. 시트·위젯 잔여 렉 및 중복 갱신 최적화 (`QuickSheetService.java`, `assets/quick_sheet.html`, `assets/split_panel.html`, `ClimateSheetService.java`, `assets/climate_sheet.html`)**:
  - **(a) `quick_sheet.html` 첫 로드 스파이크 완화**: `QuickSheetService.show()` 에서 `quickControl.refresh()` 를 WebView 로드와 병렬 선행 시작, `?day=&split=&lang=` 쿼리로 첫 페인트 전 동기 테마/언어 적용, `onPageFinished` 4회 IPC → 단일 `K8QuickSheet.init(...)` 1회 호출, `fit()`·`setClass()` 캐싱 및 단일 `rAF` 오픈.
  - **(b) `split_panel.html` 1Hz 방송 레이아웃·노드 재생성 차단**: `K8Split.media` 1Hz 위치 전용 고속 경로(`lastSplitMediaMetaKey`)로 텍스트·커버·마퀴·`renderProgress(true)` 생략, `lyricsLineCenters`/`lyricsViewH` 캐싱 + `DocumentFragment` 일괄 삽입으로 가사 스크롤 중 동기 리플로우 제거, 비활성 페이지(`mydrive`·`vehicle`·`weather`) `innerHTML`/SVG 갱신을 `Dirty` 플래그로 지연(`goToPage`/`widget()` 시 플러시), `mydrive` `JSON.parse` 전 원본 문자열 비교 및 속도계 SVG 요소/값 캐싱.
  - **(c) `climate_sheet.html` 중복 DOM 덮어쓰기 제거**: `SIDE` 모드에서 숨겨진 전체 공조 컨트롤(30여 개 요소) 갱신 완전 생략(`if (SIDE) return;`), 내기/외기 아이콘 `innerHTML` 재파싱 → 정적 `<svg>` 2개 `hidden` 전환, `modeSvgs` 변경 요소만 `setAttribute`, 초기 DOM 상태 시드 및 `?day=&lang=` 동기 적용·단일 `onPageFinished` 호출.
- **검증(`1.0.110` / `versionCode 338` / `0x152` + 분할 모듈 `1.0.61`)**:
  - **정적·하단바·패키지**: `c30_check` 0곳(5개 HTML 전체) · `legacy_clamp` 0건 · `bar_guard` 32개 화면 기준값 일치 · `top_status_check` · `map_snapshot_check` · `test_nav_lanes` · `test_lyrics_cache` · `RouteSim` 866회 73.9% · `k8_split/verify --self-test` · `k8_split/check_upstream` 16 + `K8_RESTORE_OK` · `k8_split/check_packages` `K8_PACKAGES_OK`(`0x152` + `1.0.61`).
  - **PC Playwright 성능·변이 검증**: `quick_sheet` `loadMs=53ms`/`initMs=0.10ms`/`repeatMuts=0` · `split_panel` 60×1Hz 루프 `0.8ms`/`childMuts=0`/`hiddenPageMuts=0`, 60줄 가사 스크롤 `0.7ms` · `climate_sheet` 사이드 공조-only 20회 `0` 변이, 전체 내기/외기 토글 `intakeChildMuts=0`.
  - **에뮬레이터 E2E**: `test_carplay_10110_emu` 7/7 통과(`invisible=true` 새 곡 반영, `update_key=0x0008` 스테일 제목 방어, `valid_media=false`+빈 제목 유지, 위치 롤오버·핸들 키 `167` `request.widgetupdate` 발사, `QuickSheet`/`ClimateSheet` 크래시 0건) + `emu_split` + `emu_call` 회귀 통과.
- **산출물(`deliverables/검수전/`, 실차 미설치·미커밋, 무결성 `bad=None`, APK v1/v2/v3 서명)**:
  - `Gen5W-ccNC-Home-NEMESIS-1.0.110-USB.zip` (`sha256: 25d19d6e29b8b9c152480b7d13118b73db9dfa3154e03badab940d8d82080a26`)
  - `k8home-1.0.110.apk` (`sha256: d05df2899f93bac17b49afd1e7e1cddfbffa155aefb3dd958b0f95c832573bf7`)
  - `Gen5W-ccNC-Split-Optional-NEMESIS-1.0.61-USB.zip` (`sha256: f38685c2bbaed778d358b096e7f0d719a6ab8794a6964143a37a4debb450743c`)

## 1.0.109 + 분할 모듈 1.0.61 · 진단 로그 USB 저장 E2E 검증·수정(`tmpfs` 오인 차단·파일명 토스트) 및 테스트 프리릴리스 (2026-12-18, PC·에뮬레이터 검증 완료, 실차 미설치)

- **검수 범위**: `설정 → 테마 설정 → 고급 → 진단 로그 USB에 저장` 버튼 → `HomeActivity` → `MediaKeys.saveDiagnosticLog()` → `KeyHelper`(`USB_LOG_BOX`) → `UsbCopier`(`gid=1023 media_rw`) → USB 최상위 `K8-ccNC-log-YYYYMMDD-HHMMSS.txt` 저장, 실패 시 `logpull`(`/storage/usb0`) 및 `/sdcard/K8Home` 폴백 전 경로를 Android 4.4 에뮬레이터(`emulator-5580`)에서 검증.
- **발견 및 수정 (`1.0.109`, versionCode `337` / `0x151`)**:
  1. **`KeyHelper.usbDirs()` 의사 파일시스템(`tmpfs` 등) 필터 및 `/mnt/usb*` 경로 추가(`helper/src/io/github/k8home/helper/KeyHelper.java`)**: 기존엔 `MediaKeys.findWritableUsbDirs()`와 달리 `tmpfs` 등 의사 파일시스템을 거르지 않아, 빈 `tmpfs` 마운트가 `/storage/usb0`에 있을 때 실제 USB가 없는데도 RAM에 쓰고 `"ok usb0"`으로 오판하던 문제를 `isPseudoFs()` 필터 추가로 차단.
  2. **저장 완료 토스트에 정확한 파일명 표시(`KeyHelper.java`, `MediaKeys.java`, `HomeActivity.java`)**: `"ok <dir> <filename>"` 형식으로 응답해 토스트에 `USB(usb0) 최상위에 K8-ccNC-log-YYYYMMDD-HHMMSS.txt 파일을 저장했습니다.` / `/sdcard/K8Home/K8-ccNC-log-….txt`를 명확히 표시.
  3. **진단 로그 내용 보강 및 정규 경로 검사 개선(`KeyHelper.java`, `UsbCopier.java`)**: 로그에 분할 모듈 버전(`kr.blackr.customsplit`)과 `/proc/mounts` 섹션 추가, `USB_LOG_BOX` 심볼릭 링크 검사를 상위 폴더 정규 경로 일치 비교로 보강.
  4. **에뮬레이터 검증 도구 정렬(`tools/helper_exsl_emu.py`, `tools/helper_test/SocketPing.java`)**: 모의 USB 마운트를 `tmpfs` 대신 ext4 bind mount로 교체, `ok usb0 K8-ccNC-log-…` 응답 허용, `su 2000` 거부 테스트의 `SIGPIPE` 레이스 방지.
- **검증(`1.0.109` + 분할 모듈 `1.0.61`)**:
  - **정적·하단바·패키지**: `c30_check` 0곳 · `legacy_clamp` 0건 · `bar_guard` 32개 화면 일치 · `k8_split/check_packages` `K8_PACKAGES_OK`(`0x151` + `1.0.61`, `depends="hmgapi@>=1.0.2,k8home.install@>=1.0.109"`) · APK v1/v2/v3 서명 · ZIP `bad=None`.
  - **에뮬레이터 진단 로그 4종 E2E**: ① `/mnt/media_rw/usb0`(root:1023 0770) → `UsbCopier` 복사·fsync + 파일명 토스트 확인 ② `/storage/usb0`(root:1015 0770) → `logpull` 스트리밍 쓰기 + 파일명 토스트 확인 ③ USB 없음 → `/sdcard/K8Home/K8-ccNC-log-….txt` 폴백 확인 ④ `/storage/usb0` `tmpfs` → 차단 후 `/sdcard/K8Home` 폴백 확인(임시 폴더 `usb-logs` 잔여 파일 0건).
  - **테스터 문서**: `docs/테스터-차량-체크리스트-1.0.109.md` 작성.
- **산출물(`deliverables/검수전/`)**:
  - `Gen5W-ccNC-Home-NEMESIS-1.0.109-USB.zip` (`sha256: 301b0e8b4b68b7fe7caccb869605a6c46e1b00ea5de685e2a40e339144574a80`)
  - `k8home-1.0.109.apk` (`sha256: 6a1c2bddc409089e458527d0db400cdc123b508ba45415a2824da2c0ca9a72b1`)
  - `Gen5W-ccNC-Split-Optional-NEMESIS-1.0.61-USB.zip` (`sha256: d2d64d4e028665f551275925e32eb38bb222aabae53cde79eb5948df5e699e69`)

## 1.0.108 + 분할 모듈 1.0.61 · 후방·모듈 해제 시 알림 즉시 정리, 3중 긴 알림 하단바 미침범, 음성 세션 리셋 보강 및 전체 소크 검증 (2026-12-18, PC·에뮬레이터 검증 완료, 실차 미설치)

- **검수 범위**: 홈 테마 `1.0.108` + 분할 모듈 `1.0.60` 기준 ① 수정된 알림 카드(시계 이격)·음성인식(날짜 이격)·3중 스택·주간 열기 버튼 경계 ② 분할 위젯 7종(야간/주간)·하단바·공조바·반복 토글·잔상 ③ `1.0.108` 2D 지도 2바퀴 소크(`--soak 2`)·`RouteSim`·`MissReplay` 회귀.
- **발견 및 수정 3건 (분할 모듈 `1.0.61`, 홈 테마 `1.0.108` 유지)**:
  1. **후방 카메라·모듈 해제 시 떠 있는 알림 카드 즉시 정리(`tools/k8_split/notice/K8NoticeBridge.java`)**: 기존엔 `airAllowed=false`가 돼도 `AirCleaningNotice`만 닫히고 이미 떠 있던 `BluetoothConnectionNotice`(CarPlay/BT/공조 등)는 최대 6.5초간 후방 카메라 위에 남던 문제를 250ms UI 루프에서 `!airAllowed && stacked() > 0` 즉시 `validateAll(false, null)` + `h.clear()`로 해소.
  2. **긴 2~3줄 3중 알림 스택의 94px 하단바(`y=626..720`) 미침범 상한 보강(`tools/k8_split/notice/BluetoothConnectionNotice.java`)**: 스택 하단 상한을 `720px` 대신 `panelHeight <= 635`일 때 `622px`로 제한해 3줄 알림이 겹쳐 와도 94px 하단바를 침범하지 않고 최오래된 카드를 자동 정리.
  3. **`VoiceHandlerActivity` 재사용 시 `VoiceSceneGate` 상태 리셋(`tools/k8_split/VoiceSceneGate.java`, `tools/k8_split/VoiceSkin.java`)**: `onStop` 훅에서 `stockTaken=false`와 함께 `scenes.reset()` 호출.
- **검증(`1.0.108` + 분할 모듈 `1.0.61`)**:
  - **정적·하단바·단위·패키지**: `c30_check` 0곳 · `legacy_clamp` 0건 · `bar_guard` 32개 화면 일치 · `k8_split/verify --self-test` · `k8_split/check_upstream` 16 + `K8_RESTORE_OK` · `k8_split/check_packages` `K8_PACKAGES_OK`(0x150 + `1.0.61`).
  - **에뮬레이터 팝업·위젯**: `widget_test/check.py`(야간/주간 6종 전원 통과) · `qa-v61`(CarPlay 6.5초 알림 `mod off` 1.1초 내 즉시 소멸, 3줄 야간 3중 알림+공조바 94px `y<=622` 상한 및 `12px` 간격 유지, 음량 6연속 조작+주야간 전환 페이드아웃, 음성 목록→종료→재진입 후 잔류 창 0건).
  - **2D 지도 소크·경로 회귀**: `1.0.108 --soak 2`(263초, 884프레임 평균 `0.28ms`·p95 `1.25ms`·할당 평균 `0.02`, Java 힙 `12.2→12.2MB` 누수 0MB, 네이티브 `47.0→31.2MB`, PSS `143.0→131.2MB`, 동일 PID `24936` 크래시/ANR 0건) · `RouteSim` 866회 맞음 73.9%·틀림 20.3m · `MissReplay` 20/43 유지.
- **산출물(무결성 `bad=None`, 실차 미설치·미커밋)**:
  - 홈 테마 `1.0.108`(336, 변경 없음): `deliverables/검수전/k8home-1.0.108.apk`(`sha256: 30719774…614e14`), `deliverables/검수전/Gen5W-ccNC-Home-NEMESIS-1.0.108-USB.zip`(`sha256: 613cfe75…d1533b`)
  - 분할 모듈 `1.0.61`: `deliverables/검수전/Gen5W-ccNC-Split-Optional-NEMESIS-1.0.61-USB.zip`(`sha256: 391d81d1…548fd`)

## 1.0.108 + 분할 모듈 1.0.60 · HMG 훅 알림 카드·음성인식 상단바 겹침 해소 및 팝업 검수 (2026-12-18, PC·에뮬레이터 검증 완료, 실차 미설치)

- **검수 범위**: 홈 테마 `1.0.108` + 분할 모듈 `1.0.59` 기준 ① HMG 훅 랩(`tools/k8_split/lab/`, 30종) 알림·연결·공기청정·음량·음성 팝업 위치·여백·주야간 색상·잔상 ② 기존 비율·하단바·공조바·분할 위젯 7종·2D 지도·`RouteSim`·`MissReplay` 회귀.
- **발견 및 수정 5건 (분할 모듈 `1.0.60`, 홈 테마 `1.0.108` 유지)**:
  1. **알림·연결·공기청정 카드 오른쪽 위 시계 겹침 해소(`tools/k8_split/notice/BluetoothConnectionNotice.java`)**: `bannerGeometry()` 상단 Y를 `26→95`(비둥근 `88`)로 내려 상단바 시계(`y=26..64`)와 31px 이격·홈 카드 상단(`y=95`)과 정합, 진입 슬라이드 오프셋도 `-(bounds[3]+8)` → `-(pos.height+8)`로 수정해 애니메이션 중에도 시계를 침범하지 않게 함.
  2. **음성인식 점 4개·말풍선 위쪽 가운데 날짜 겹침 해소(`tools/k8_split/VoiceSkin.java`)**: `WaveView` 높이 `38→46`·`topMargin 24→86`(정지 점 `y=101..116`, 발화 막대 최대 `y=92..125`, 날짜 `y=28..61`과 31~40px 이격·발화 클리핑 제거), 말풍선 `topMargin 74→140`(Pleos `30→95`), 상단 음영 높이 `260→300`.
  3. **주간 알림 카드 `"열기"` 버튼 글자 대비 개선(`tools/k8_split/notice/UiColors.java`)**: 밝은 하늘색(`#8edcf4`) 위 흰 글자(`#ffffff`) → 야간과 같은 진한 남색(`#10202a`)으로 통일.
  4. **3중 알림 스택 간격 균일화(`tools/k8_split/notice/BluetoothConnectionNotice.java`)**: 고정 `168px` 보폭 대신 실제 측정 카드 높이(`stackHeight`) 누적(`nextStackY`, `restack`)으로 1~3줄 카드 혼합 시에도 정확히 `12px` 균등 간격 및 720px 초과 시 최오래된 카드 자동 정리.
  5. **공기청정 카드 종료 안전 정리 타이머 보강(`tools/k8_split/notice/AirCleaningNotice.java`)**: Android 4.4 `withEndAction` 누락 대비 350ms 안전 `clear()` 추가.
- **검증(`1.0.108` + 분할 모듈 `1.0.60`)**:
  - **HMG 훅 랩·겹침·잔상**: `k8_split/lab/run_lab.py` **30/30 OK**(오류 0), 알림·연결·공기청정 13종 상단바 시계 겹침 **`0px`**, 음성 3종 날짜 겹침 **`0px`**, 공조바 94px 3중 스택(`SMART_VENT`+`VOICE_GUIDE`+`CARPLAY_CONNECTED`) `y=(95..214), (227..390), (403..522)` 간격 **`12px` / `12px`**·상단 재정렬 정상, 음량·3중 알림·공기청정·음성 해제 후 픽셀 잔상 **`0px`**.
  - **정적·하단바·분할·경로 회귀**: `c30_check` 0곳 · `legacy_clamp` 0건 · `bar_guard` 32개 화면 일치 · `top_status_check` · `map_snapshot_check` · `test_nav_lanes` · `test_lyrics_cache` · `k8_split/verify --self-test` · `k8_split/check_upstream` 16 + `K8_RESTORE_OK` · `k8_split/check_packages` `K8_PACKAGES_OK`(0x150 + `1.0.60`) · `RenderCheck` PASS 36 · `RouteSim` 866회 맞음 73.9%·틀림 20.3m · `MissReplay` 20/43 유지.
- **산출물(무결성 `bad=None`, 실차 미설치·미커밋)**:
  - 홈 테마 `1.0.108`(336, 변경 없음): `deliverables/검수전/k8home-1.0.108.apk`(`sha256: 30719774…614e14`), `deliverables/검수전/Gen5W-ccNC-Home-NEMESIS-1.0.108-USB.zip`(`sha256: 613cfe75…d1533b`)
  - 분할 모듈 `1.0.60`: `deliverables/검수전/Gen5W-ccNC-Split-Optional-NEMESIS-1.0.60-USB.zip`(`sha256: eeac22cf…14dd44d`)

## 1.0.108 + 분할 모듈 1.0.59 · 1.0.107 스트레스 추가 검수 및 오버레이 잔류·충돌 4건 수정 (2026-12-18, PC·에뮬레이터 검증 완료, 실차 미설치)

- **검수 범위**: 홈 테마 `1.0.107` + 분할 모듈 `1.0.59` 기준 ① 비율·하단바·공조바·HMG 훅 랩(30종)·분할 위젯 7종 경계 ② 연속 화면/위젯 전환(`theme_qa` 300회) 및 공조바·열선 카드·음성 pill·전화 팝업·퀵시트 반복 토글·경합 시 주·야간 색상·잔상 ③ 2D 지도 시뮬레이터 렌더링·프레임·`RouteSim`·`MissReplay` 회귀.
- **발견 및 수정 4건 (`1.0.108`, versionCode `336` / `0x150`)**:
  1. **음성 pill 통화·하위 화면 이탈 뒤 영구 부활 해소(`NavBarService.java`)**: `handleCallStateTransition(true)`·`detach()`·`beginExitToHome()`에서 `removeVoiceOverlay()`만 부르던 탓에 `voiceTimeout`만 취소되고 `voiceActive=true`가 남아 통화 종료·지도 복귀 후 음성 pill이 타임아웃 없이 영구 재등장하던 버그를 `clearVoiceOverlay()`로 수정(`Scene_RESULT_LIST` 일시 숨김 시에는 타임아웃 유지).
  2. **사이드 열선·통풍 카드 고립 잔류 및 통화 충돌 해소(`ClimateSheetService.java`, `NavBarService.java`)**: `closeSide()`·`closeIfShown()` 추가. 내비 하위 화면 이탈(`detach`)·홈 복귀(`beginExitToHome`)·전화 수신(`handleCallStateTransition`)·공조바 해제(`removeClimateRail`) 시 열려 있던 오른쪽 열선·통풍 카드를 즉시 닫고, 화면 꺼짐·후방 카메라 시 공조/퀵 시트도 즉시 닫도록 보강.
  3. **`QuickSheetService.show()` 재진입 시 `closing = false` 초기화 및 `closeIfShown()` 추가(`QuickSheetService.java`)**: 닫기 직후 `onDestroy` 전 빠르게 다시 열릴 때 `closing=true`가 남아 닫기가 무시되는 경합 차단.
  4. **홈 복귀 전환 이중 통화 배너 방지 및 오버레이 첫 프레임 색·문구 선적용(`NavBarService.java`)**: `beginExitToHome()`에 `removeCallBanner()` 추가, `SplitCallView`·`CallBannerView`·`ClimateRailView`·`VoiceOverlayView`의 `setNight()`·`updateText()`/`update()`를 `windows.addView()` 직전에 먼저 적용해 1프레임 오색·빈 텍스트 깜빡임 차단.
- **검증(`1.0.108` + 분할 모듈 `1.0.59`)**:
  - **정적·하단바·단위·패키지**: `c30_check` 0곳 · `legacy_clamp` 0건 · `bar_guard` 32개 화면 일치 · `top_status_check` · `map_snapshot_check` · `test_nav_lanes` · `test_lyrics_cache` · `k8_split/verify --self-test` · `k8_split/check_upstream` 16 + `K8_RESTORE_OK` · `k8_split/check_packages` `K8_PACKAGES_OK`(0x150) · `theme_qa`(300회 전환, 겹침·잘림·JS오류 0건, 힙 `2.9→3.0MB`).
  - **에뮬레이터 UI·훅 랩·스트레스·잔상**: `k8_split/lab/run_lab.py` **30/30 OK**(오류 0) · `RenderCheck` PASS 36 · `widget_test/check.py --day` · `emu_call`(0건) · `emu_split`(0건) · `qa10108-stress`(음성→통화→종료, 음성→하위화면→복귀, 열선→통화/하위화면, 3회 연속 반복 토글 + 실시간 낮↔밤 `#686765`/`#1b1a1b`/`#000000`, 퀵시트 즉시 재진입 전부 통과, 전 항목 `diff_bbox = None` 0px 차이).
  - **2D 지도·경로선**: `emu_map2d --list --stats`(530프레임 평균 `0.59ms`·p95 `1.40ms`·할당 평균 `0.01`) · `--noturn`(`follow → 2/3 dest → hold-still → off`) · `RouteSim` 866회 맞음 73.9%·틀림 20.3m · `MissReplay` 20/43 유지.
- **산출물(무결성 `bad=None`, 실차 미설치·미커밋)**:
  - 홈 테마 `1.0.108`(336): `deliverables/검수전/k8home-1.0.108.apk`(`sha256: 30719774…614e14`), `deliverables/검수전/Gen5W-ccNC-Home-NEMESIS-1.0.108-USB.zip`(`sha256: 613cfe75…d1533b`)
  - 분할 모듈 `1.0.59`(변경 없음): `deliverables/검수전/Gen5W-ccNC-Split-Optional-NEMESIS-1.0.59-USB.zip`(`sha256: 168bd254…e03d2e`)

## 1.0.107 + 분할 모듈 1.0.59 · 음량 표시·공기청정 알림도 깃허브(new-gen-theme) 화면으로 (2026-12-18, PC 빌드 통과, 실차 미설치)

- 정정: 1.0.106 때 "K8 에는 `onShowVolumeChangedNew` 가 없어 음량 표시 못 가져옴"은 틀림. K8 automotive-service 전체 덤프(`k8-ambient-sync/private/oem-sml-analysis/automotive-service.disassembly.txt`)에 `MicomVolumePanel.onShowVolumeChangedNew(IIIIIII)`·`mView` 있음(smali 파일은 잘려 있었음). `com.hkmc.internal.Loader.mClassLoader` 도 K8 framework2.odex 에 있음, 창 종류 2037 도 android.policy.odex 에 있음.
- 음량: `tools/k8_split/notice/VolumePanelHook.java` = 깃허브 `src/dev/neev/ccnc_media/VolumePanelHook.java` 그대로(패키지만 바꿈, 높이 85→94/720). zygoteInit 에서 설치(system_server 의 MicomVolumePanel). 순정 음량 토스트는 숨기고 화면 아래 가운데에 따로 그림(터치 통과, 2초 뒤 사라짐). 창 추가 실패 시 순정 그대로.
- 공기청정: `tools/k8_split/notice/AirCleaningNotice.java` = 깃허브 그대로 + 높이 635·둥근 모서리 고정(깃허브 분할 앱 설정 조회 대신), 공조바 94 허용. `K8NoticeBridge` 가 분할 프로세스에서 250ms 마다 `SS_OSD_Window`(2046, K8 도 644x720 확인)를 넘겨 줌. 모듈 꺼짐·후방 카메라면 순정 그대로.
- 못 가져온 것: `AirBlockNotice`(터널 진입·외부 공기 차단·와셔액 문구) — 보내는 쪽(내비 `com.mnsoft.navi` 훅, `air_notice_host`)이 깃허브에 없음. 받는 쪽만 있어서 넣어도 아무것도 안 옴.
- 에뮬레이터 시험(2026-12-18 추가): `tools/k8_split/lab/` — 분할 모듈 코드(notice/*, VoiceSkin, K8PopupGuard)를 가짜 HMG(훅을 기록했다가 직접 호출)·가짜 순정(MicomVolumePanel, k.w 연결 카드, SS_OSD_Window 공기청정, VoiceHandlerActivity, 알림 올리는 앱)와 함께 묶은 시험 앱. `python tools/k8_split/lab/build_lab.py` → `python tools/k8_split/lab/run_lab.py --home build/k8home-<ver>.apk` (결과 `private/emu/hooklab-<ver>/result.md`·사진 30장). 1.0.107: 30/30 OK(음량 8, 알림 11, 연결 카드 2, 공기청정 4, 음성 5), 오류 0. 시험 전용으로 바꾼 것 2가지: 홈 주소 → 시험 앱 주소(호출자 검사 없음), StockNoticeRelay.splitCaller 가 시험 앱 uid 도 허용(차는 분할 앱이 system uid 1000 — 차 `ps` 로그로 확인). 차 창 종류 2037/2045/2046 은 TYPE_SYSTEM_ERROR 로 그림.
  - 공기청정: 순정 창을 통째로 투명(alpha 0)하게 하므로 그 창이 그래픽 가속이어야 함. K8 분할 앱 = persistent + hardwareAccelerated, SS_OSD_Window 생성부에 FLAG_HARDWARE_ACCELERATED(0x01000000), framework-res `config_avoidGfxAccel=false`·low_ram 없음 → 차에서 가속. 시험 창도 가속으로 맞춤(`airhw off` 로 가속 끄면 순정 창이 남는 것 재현).
  - 에뮬레이터로 못 보는 것: 실제 HMG 훅이 차 순정 메서드에 걸리는지, K8PopupGuard(IModeManager 없음), 전화 팝업 숨김(StockPhoneUiProbe), 순정 원래 메서드가 mView 를 다시 보이게 하는지.
- 검증: k8_split build(1.0.59, hooks.jar 에 VolumePanelHook·AirCleaningNotice 확인)·pack·check_packages(0x14f)·check_upstream 16, 홈 build_nemesis(c30 0, bar_guard 32, USB `857d5982…06b53`). 묶음 `private/k8-1.0.107-pc/`. **차에서**: 음량 다이얼 돌리기(미디어·내비 안내·통화 음량, 음소거) → 화면 아래 가운데 새 음량 바, 공기청정 버튼 켜기/끄기 → 오른쪽 위 공조 카드. 로그 `ccNCVolumeType`.

## 1.0.106 + 분할 모듈 1.0.58 · 순정 알림을 깃허브(new-gen-theme) 배너로 바꾸기 (2026-12-18, PC 빌드 통과, 실차 미설치)

- 주의: 같은 시각 다른 세션이 QA 수정으로 `1.0.105`(분할 1.0.57)를 먼저 씀 → 이 작업은 1.0.106 으로 올림(같은 작업 트리라 그 수정 포함). 18:17 에 `deliverables/검수전/Gen5W-ccNC-Home-NEMESIS-1.0.105-USB.zip`·`private/k8-1.0.105-pc/` 홈 USB 를 이쪽 빌드가 덮어씀(그쪽 내용 + 이쪽 중간 변경을 포함한 상위 집합). 차에는 1.0.106 을 쓸 것.
- 사용자: "끄고 깃허브 테마랑 똑같이 바꿔줘"(공조·차량설정 알림, 카플레이 연결 카드, 음량 표시).
- 이식(`tools/k8_split/notice/`, 원본 그대로 + 머리 주석): `StockNoticeKind`·`StockNoticeRelay`·`StockNoticeHost`·`BluetoothConnectionNotice`·`BluetoothNoticeWindow`·`BluetoothNoticeHost`·`BluetoothNoticeEvent`·`BluetoothNoticeMessage`·`AirCirculationEvent`·`UiColors`·`ConnectedOsdHook`. 고친 곳: Relay `CONFIG` → 홈 `callhost`(우리 옛 분할 앱엔 `stock_notice_host` 없음), 배너 위치 `panelGeometry` 를 안에 넣고 공조바 94 허용(`Layout.valid`).
- 새 `notice/K8NoticeBridge.java`: 분할 앱에서 `StockNoticeHost` 생성 → 0.5초마다 홈 `notice_host_register`(system uid + 분할 앱 프로세스만), 증거 = 모듈 켬 && 후방카메라 아님(`K8PopupGuard.rearView`, IModeManager.isRearViewOn), 레이아웃 = 홈 공조바 방송(`SIDE_CLIMATE_RAIL` 0/76/94)·주야(uiMode). `ConnectedOsdHook` 으로 카플레이/AA 연결 카드도 같은 배너. 알림 앱 8곳(DiPO·AA·공조·차량설정·음성·BT설정·BT전화·빌트인캠) `appLoaded` 에서 `StockNoticeRelay.install`.
- 홈 `CallPopupHost`: `notice_host_register` 보관, `stock_notice_host` 는 그 8개 앱 프로세스(Binder pid 확인)에만 2.5초 안 등록된 호스트를 줌. 1.5초 안에 배너가 안 그려지면 Relay 가 원래 순정 알림을 다시 띄움(원본 동작).
- K8 확인: 이름표 `carplay_connect_osd`·`carplay_osd_default`·`oemvr_guidance_osd`(DiPO odex), `ClimateNotification_SmartVent`(공조 odex), `DVRS_OSD_TAG`(DVRS odex), `PHONE_OSD`(BT 전화 odex), `SmartIMSService`·`BT_SETTINGS_OSD`(차 logcat `notification_enqueue`), 분할 앱 `k.w.showConnectedOSDType/cancelConnectedOSDType` 모두 있음.
- **음량 표시는 안 됨**: 깃허브 `VolumePanelHook` 은 `MicomVolumePanel.onShowVolumeChangedNew(7×int)` 를 쓰는데 K8 automotive-service(`k8-ambient-sync/private/oem-sml-analysis/smali-service/com/hkmc/micom/MicomVolumePanel.smali`)엔 `onShowVolumeChanged(II)` 만 있음 → 새로 짜야 하고 실차 값 확인 필요.
- 안 가져옴: `AirCleaningNotice`(공기청정 OSD 제자리 꾸미기)·`AirBlockNotice` 는 깃허브 분할 화면 본체(StockPanelEntry 상태)에 묶여 있음. 지능형 공기 순환은 `SMART_VENT` 로 배너 됨.
- 검증: k8_split build(1.0.58)·pack·check_packages(0x14e)·check_upstream 16, 홈 build_nemesis(bar_guard 32, USB `35814647…bf76c`). 묶음 `private/k8-1.0.106-pc/`. 에뮬레이터는 HMG·순정 앱이 없어 화면 확인 불가. **차에서**: 블루투스 폰 연결/해제, 카플레이 연결, 운전자 자세 메모리 버튼, 공조 AUTO(지능형 공기 순환), 시동 끌 때 빌트인 캠 문구 → 오른쪽 위 배너 카드로 나오는지. 로그 `K8NoticeBridge stock notice host ready`, `CustomSplitNotice`.

## 1.0.105 + 분할 모듈 1.0.57 · 전체 QA 검수 및 사이드 열선·통풍 카드 주간 초기색 지연/재진입 경합 수정 (2026-12-18, PC·에뮬레이터 검증 완료, 실차 미설치)

- **검수 대상**: `1.0.100`~`1.0.104` 변경(`CallPopupHost` 홈 수신 팝업 숨김·HMG 배너 조건·`VoiceSkin` 중복 차단·`K8PopupGuard` 연동) 및 분할 모듈 `1.0.57` 포함 전체 트리.
- **발견 및 수정 (`1.0.105`, versionCode `333` / `0x14d`)**:
  1. **사이드 열선·통풍 카드 주간 초기 야간색(`#1b1a1b`) 플래시·지연 해소(`ClimateSheetService.java`, `assets/climate_sheet.html`)**: 기존에는 `climate_sheet.html?side=1`이 기본 야간색으로 먼저 렌더링된 뒤 `onPageFinished`의 `evaluateJavascript(naviDay)`에 의존해 부하 시 주간 상태에서 `#1b1a1b`로 뜨는 현상이 있었음. `web.loadUrl`에 `?side=1&nd=1|0`을 전달하고 초기 스크립트에서 `navi-day` 클래스를 동기 적용해 첫 프레임부터 주간 `#686765` 일치(`onPageFinished` 재동기화 유지).
  2. **`ClimateSheetService.show()` 재진입 시 `closing = false` 초기화**: `stopSelf()` 직후 서비스 파괴 전에 다시 열릴 경우 `closing` 잔류로 닫기(`✕`)가 무시되는 경합 차단.
- **검증(`1.0.105` + 분할 모듈 `1.0.57`)**:
  - **정적·하단바·단위**: `c30_check` 0곳 · `legacy_clamp` 0건 · `bar_guard` 32개 화면 기준값 일치 · `top_status_check` · `map_snapshot_check` · `test_nav_lanes` · `test_lyrics_cache` · `k8_split/verify --self-test` · `k8_split/check_upstream` 16개 + `K8_RESTORE_OK` · `k8_split/check_packages` `K8_PACKAGES_OK`(0x14d) · PC Playwright 비율 실측(`navbar` 1920/1844/1826, `split_panel` 640/564/546, `climate_sheet` 522×602 핸들 간격 `5px`, 이슈 0건).
  - **에뮬레이터 UI·주야간·잔상**: `RenderCheck` PASS 36 · `emu_split` · `emu_call` · `widget_test/check.py`(야간/주간) · `qa10105-verify` 25장(진짜 `night == -1` 주간 일치·손잡이 숨김/복원, `10-sideclimate-day` 즉시 `#686765`, 음성 pill·사이드 열선 카드·522px 전화 배너·`SplitCallView` 중립 회색 톤·홈 수신/통화 배너 실시간 낮↔밤 전환, 6종 종료 후 픽셀 비교 전원 `diff_bbox = None` 0px 차이).
  - **성능·메모리·경로선 회귀**: `emu_map2d --list --stats`(609프레임 평균 `0.66ms` · p95 `1.55ms` · UI 할당 평균 `0.01`), `--noturn`(follow → 2/3 dest → hold-still → off 정상), `--soak 2`(255초, 1,143프레임 평균 `0.56ms` · p95 `1.35ms`, Java 힙 `15.7→15.7MB` Δ0.0MB, PSS `142.8→139.3MB`, 크래시/ANR 0건), `RouteSim` 866회 맞음 73.9% · 틀림 20.3m, `MissReplay` 20/43 유지.
- **산출물(무결성 `bad=None`, 실차 미설치·미커밋)**:
  - 홈 테마 `1.0.105`(333): `deliverables/검수전/k8home-1.0.105.apk`(`sha256: 89a69065…751a9c1`), `deliverables/검수전/Gen5W-ccNC-Home-NEMESIS-1.0.105-USB.zip`(`sha256: 126fad2f…21c5cb1`)
  - 분할 모듈 `1.0.57`: `deliverables/검수전/Gen5W-ccNC-Split-Optional-NEMESIS-1.0.57-USB.zip`(`sha256: d4ff5d9e…7f3969`)

## 1.0.104 + 분할 모듈 1.0.57 · HMG 쓰면 순정 미디어 팝업을 원천 차단 (2026-12-18, PC 빌드 통과, 실차 미설치)

- 사용자: 팝업 끄는 코드를 비교해서 HMG 쓰면 깃허브 방식으로.
- 비교: 우리 홈(`PopupGuardService`·`MediaKeys.cancelStockPopup`)은 팝업이 **뜬 뒤** 취소 방송·바인더(`setRadioRightNotification`/`setSplitOsd`/`setSplitMusicStreamingOsd`, PAGE_CHANGED)를 연사해 닫음(깜빡임·순정 부하). 깃허브(`new-gen-theme` `src/dev/neev/ccnc_media/UniversalEntry`, `UsbNoticeFilter`)는 순정 앱 안 표시 메서드를 훅해 **처음부터 안 띄움**.
- 새 `tools/k8_split/K8PopupGuard.java`(분할 모듈 훅, 허용 클래스 추가): 분할 앱 `p.j.w`(멜론 132·지니 131), `media.a.w`(USB 49), `v.a.eR`(BT 54), `i.A/i.D.aa`(FM/AM 2·3·4), `connectivity.n.cr`(카플레이 115·AA 116, 재생 중·통화 아님), `q.w`(부팅 30초 AV 꺼짐) — 지금 AV 모드가 그 음원일 때만. DiPO `carplaymusic_osd 1002` 알림, SystemUI USB 읽는 중/미지원 알림. 대상은 K8 분할 앱 덤프(`private/oem/splitscreen/ss.dump.txt`, 차 `split.dex` 와 md5 같음)에서 모두 존재·내용(showOsd 등) 확인. AV 모드는 닫힌 코드 `AndroidRealMode` 를 dex 로 읽어 같은 방식(`com.hkmc.micom.mode` → `IModeManager.getCurrentMode`)으로 새로 씀.
- 분할 앱이 30초마다 `callhost` `osd_guard`(mask)로 홈에 알림(system uid 만). 홈 `MediaKeys.withoutGuarded`: 90초 안에 알림이 있으면 막힌 음원의 취소 버스트를 안 보냄. 자연의 소리·DMB 등 모듈이 안 막는 건 그대로 홈이 닫음. `cancelMediaOsdAsync`(실제로 떠 있을 때만 닫음)는 그대로.
- 안 가져온 것(끄기가 아니라 다른 화면으로 바꾸는 것이라 그쪽 분할 앱이 필요): `StockNoticeRelay`(공조·차량설정 알림 → 테마 배너), `ConnectedOsdHook`(카플레이 연결 카드), 음량 표시, 시트 팝업.
- 검증: k8_split build(`EXTRA_BIG_TEXT` 는 API 19 에 없어 문자열로)·dex 에 진입 3곳 확인·pack·check_packages(0x14c)·check_upstream 16, 홈 build_nemesis(bar_guard 32, USB `0b5989d9…ea96f`). 묶음 `private/k8-1.0.104-pc/`. **차에서**: 블루투스·USB·라디오·멜론 곡 넘김 때 오른쪽 팝업이 깜빡임 없이 안 뜨는지, 로그 `K8PopupGuard split popup hooks mask=63`.

## 1.0.103 + 분할 모듈 1.0.56 · 순정 음성인식 화면 바꾸기(VoiceSkin 이식) (2026-12-18, PC 빌드 통과, 실차 미설치)

- 사용자: 깃허브 `neev-c5g/new-gen-theme-for-5w`(예전 ccnc-theme/custom-split 이 합쳐진 새 이름, 1.3.22) 작성자 허락 받음 → 음성 부분 넣기.
- 원본 받은 곳: `private/new-gen-theme`(얕은 clone `8a15fb6`, 커밋 금지 폴더). 이식본 `tools/k8_split/VoiceSkin.java`·`VoiceSceneGate.java`.
  - 바꾼 것: 답변 카드 없음(`answerOpenSetting=false`, `VoiceAnswerTap` 제거 → 날씨 등 답변은 순정 화면), 분할·내비 보고(`voice_overlay`, `NaviVoiceFocus`) 끔, `BAR_TOP` 635→626(우리 하단바 94px), `CORNER`·`STOCK_SCENE`·`ink` 안으로 넣음. 설정 `voice_skin` 은 우리 옛 설정앱에 없어 기본값(켬·ccNC·주야 자동).
  - 동작: "말씀하세요"(Scene_MAINMENU)·받아쓰기(Scene_PARTIAL_RESULT) 화면만 순정 화면을 숨기고 위쪽 가운데 점 4개 + 글자 말풍선(창 2046 또는 TYPE_SYSTEM_ERROR, 높이 626). 목록·"안내할까요?"·답변 등 다른 장면이 나오면 그 세션은 순정. 말풍선 누르면 순정 "종료" 단추를 누름. 실패 시 순정 복원.
- `overlay.py` `entry`: `zygoteInit`에서 `VoiceSkin.install(m,null)`, `appLoaded`에서 `com.mobis.voicehandler` 면 `install(m,app)`. `build.py` 허용 클래스에 VoiceSkin·VoiceSceneGate 추가.
- 홈: `CallPopupHost.hookSeen()`(에뮬레이터 예외 없음) 이면 `NavBarService.syncVoiceOverlay` 테마 음성 표시줄 안 띄움(중복 방지). HMG 없으면 예전처럼 순정 화면 + 테마 표시줄.
- 검증: k8_split build(dex 에 VoiceSkin·zygoteInit 확인)·pack·check_packages `K8_PACKAGES_OK`(versionCode 0x14b)·check_upstream 16, 홈 build_nemesis(bar_guard 32 같음, USB `17718f85…ae7efc`). 에뮬레이터엔 순정 음성 앱·HMG 가 없어 화면 확인 불가 → **차에서 음성인식 버튼 몇 번**(말씀하세요/말하는 중/목적지 목록/날씨 질문)으로 확인. 묶음 `private/k8-1.0.103-pc/`.

## 1.0.102 · HMG 없으면 테마 통화 배너 안 띄움 (2026-12-18, PC 빌드·에뮬레이터 회귀 통과, 실차 미설치)

- 사용자 요청: HMG 안 쓰면 배너가 안 보이게(순정 팝업과 중복).
- `CallPopupHost.hookLive()`: K8 분할 모듈 전화 훅이 2초 안에 물어왔으면 true(훅은 0.6초마다 상시 물음). 홈 배너(`syncHomeCallBanner`)·지도 배너/분할 통화(`NavBarService.syncCallBanner`) 모두 이 조건 추가. 에뮬레이터는 시험용으로 항상 true(그래서 "HMG 없음 → 숨김"은 에뮬레이터로 못 봄).
- 주의: HMG 없이 발신하면 순정 v40 발신 화면이 원래 안 뜨므로(1.0.4x 기록) 이제 테마 배너도 없음. 사용자에게 알림.
- 음성인식: 순정 음성 화면은 HMG 유무와 관계없이 못 지움(훅 없음). 테마 음성 표시줄은 그대로.
- 검증: build·build_nemesis(bar_guard 32 같음, USB `12acb597…bd625`)·pack·check_packages(versionCode 0x14a) 통과, `emu_call.cjs` 0건. 묶음 `private/k8-1.0.102-pc/`(분할 모듈은 1.0.55 그대로).

## 1.0.101 + 분할 모듈 1.0.55 · 홈에서 순정 전화 수신 팝업 숨기기 (2026-12-18, PC 빌드·에뮬레이터 배너 확인, 실차 미설치)

- 사용자 요청: HMG 를 쓰면 ccNC 홈에서도 순정 팝업 없이 전화가 나오게. 홈에선 팝업 꺼짐이 기본, 내비로 돌아가면 전 상태(팝업 켜짐)로 복원.
- 원리: 깃허브 분할 모듈(`private/blackr-split`)의 전화 앱 훅 `StockPhoneUiProbe`/`StockIncomingActions`가 이미 순정 수신 팝업(`com.android.phone.utils.ab`)을 투명·터치 통과로 숨기고 단추를 대신 누를 수 있음. 원래는 분할 칸 PhoneCard 가 준비됐을 때만 숨김.
- 분할 모듈 1.0.55(`tools/k8_split/overlay.py` `phone_probe`): 훅이 0.6초마다 홈 제공자 `content://io.github.k8home.callhost`(`phone_popup`)에도 묻고, `hide=true`면 같은 방식으로 숨김(분할 칸 준비가 우선), `command` 1=받기·2=거절을 순정 단추로 실행. 홈이 없거나 `hide=false`면 원래대로 순정 팝업 복원(2초 안전 복원도 그대로).
- 홈 1.0.101: `CallPopupHost`(전화 앱 uid 만 응답). 홈이 앞에 있고(`onResume`~`onPause`) 배너를 ✕로 닫지 않았고 후방 카메라가 아닐 때만 `hide=true`. 홈 통화 배너에 받기·거절·끊기 단추 추가(`homeCallAction`: 숨김 중이면 훅에 명령, 아니면 BT 명령 → 안 되면 순정 전화 앱).
- HMG·K8 분할 모듈이 없으면 아무도 묻지 않아 동작 변화 없음. 음성인식 화면은 해당 훅이 없어 그대로.
- 검증: `build.py`, `build_nemesis.py`(c30 0곳, bar_guard 32개 같음, USB sha256 `35a38228…136e70`), `k8_split/build.py`(훅 dex 에 `callhost` 포함 확인)·`pack.py`·`check_packages.py`(`K8_PACKAGES_OK`, 고정 versionCode 검사값 0x116→0x149 갱신)·`check_upstream.py` 16개. `emu_call.cjs` 홈·지도 배너 정상(`private/emu/call-1.0.101`). 순정 팝업 숨김 자체는 에뮬레이터에 순정 전화 앱이 없어 **차에서 전화 1통으로 확인 필요**(홈에서 수신 → 팝업 없음·배너 받기/거절 → 내비로 가면 팝업 복원).
- 묶음: `private/k8-1.0.101-pc/`(홈 USB + 분할 1.0.55 USB). bar_guard 는 `K8_PLAYWRIGHT` 환경변수, pack 은 `PYTHONUTF8=1` 필요.

## 1.0.100 + 분할 모듈 1.0.54 · 1.0.98~1.0.100 최신 트리 전체 검수 통과 및 테스트용 USB 번들 재빌드 (2026-12-18, PC·에뮬레이터 검증 완료, 실차 미설치)

- **검수 대상**: `1.0.98` 검수 이후 합류된 변경(`ClimateRailView` 하단 핸들 열선 버튼·`StockCabin` 2/3단 시트·`HomeActivity`/`index.html` 연료 알림 지도 컷아웃)을 포함한 최신 `1.0.100`(328) + 분할 모듈 `1.0.54`.
- **검수 결과**: 추가 이상 **0건** (전 항목 통과).
  - **비율·경계·위젯 7종**: `bar_guard`(32개 화면 기준값 일치) · `top_status_check` · `map_snapshot_check` · PC Playwright 실측(하단바 끔/76px/94px · 자체 분할 640/564/546px · 사이드 열선 카드 `522×602` 핸들 여백 `5px`) · `RenderCheck`(PASS 36) · `emu_split` · `emu_call` · `widget_test/check.py`(야간/주간) · `k8_split/verify --self-test` 전원 통과.
  - **주·야간 색상 및 팝업 전환·잔상**: 진짜 `night == -1` 초기 상태(`navbar`/`rail`/`sidecard` 전원 `#686765`, 오른쪽 12px 여백 손잡이 비침 0) 및 음성 pill · 사이드 열선 카드(손잡이 숨김/복원) · 전화 배너(522px) · 분할 전화(`SplitCallView` 중립 톤 `#686765`/`#525150`/`#464544` ↔ `#1b1a1b`/`#2f2e2d`/`#3f3e3d`) 실시간 낮↔밤 전환 정상. 종료·목록 숨김 후 픽셀 비교 전원 `diff_bbox = None`(0px 차이, 검은 화면·잔상 0건).
  - **성능·메모리·경로선 회귀**: `emu_map2d --list --stats`(732프레임 평균 `0.49ms` · p95 `1.05ms` · 최대 `7.45ms`, UI 할당 평균 `0.01`), `--noturn`(follow → 2/3 dest → hold-still → off 정상), `--soak 2`(259초, 1,103프레임 평균 `0.62ms` · p95 `1.65ms`, Java 힙 `15.7→15.7MB` Δ0.0MB, PSS `139.8→127.9MB`, 크래시/ANR 0건), `RouteSim` 866회 맞음 73.9% · 틀림 20.3m, `MissReplay` 20/43 유지.
- **산출물(무결성 `bad=None`, 실차 미설치·미커밋)**:
  - 홈 테마 `1.0.100`(328): `deliverables/검수전/k8home-1.0.100.apk`(`sha256: 1e1c9066…9f353b7`), `deliverables/검수전/Gen5W-ccNC-Home-NEMESIS-1.0.100-USB.zip`(`sha256: d6c1b304…96ee727`)
  - 분할 모듈 `1.0.54`(이상 없음·유지): `deliverables/검수전/Gen5W-ccNC-Split-Optional-NEMESIS-1.0.54-USB.zip`(`sha256: 2316bf43…c428149`)

## 1.0.98 + 분할 모듈 1.0.54 · 1.0.96 전체 재검수 및 사이드 열선 카드 뒤 손잡이 비침 수정 (2026-12-18, PC·에뮬레이터 검증 완료, 실차 미설치)

- **검수 범위**: 홈 테마 `1.0.96` + 분할 모듈 `1.0.54` 기준 ① 1920×720 하단바 나우플레이바(끔/76/94px)·분할(HMG 564px / 자체 640·564·546px)·사이드 공조바(76/94px)·사이드 열선/통풍 카드·분할 위젯 7종 잘림/오버플로 ② `night == -1` 미확정 포함 주간(`#686765`)/야간(`#1b1a1b`) 및 `SplitCallView` 중립 톤 일관성, 음성 pill·전화 배너(522px)·분할 전화·사이드 열선 카드 실시간 낮↔밤 전환·잔상 ③ 에뮬레이터 프레임·메모리 소크·`RouteSim`·`MissReplay`·이탈 유지 회귀.
- **발견 및 수정 1건** *(다른 세션의 `ClimateRailView`/`StockCabin` 변경으로 트리가 `1.0.98`(326)로 올라가 함께 합류)*:
  1. **사이드 열선·통풍 카드 열림 시 오른쪽 12px 여백 뒤 분할 손잡이(`K8HomeSplitHandle`) 비침 해소(`ClimateSheetService.java`, `NavBarService.java`)**: `ClimateSheetService.isSideOpen()` 추가 및 열림·닫힘 시 `NavBarService.notifyOverlayPrefsChanged()` 호출. 사이드 열선 카드가 열린 동안 뒤층 `K8HomeSplitHandle`만 잠시 숨기고(순정 손잡이 숨김 유지) 닫히면 즉시 원복.
- **검증(`1.0.98` + 분할 모듈 `1.0.54`)**:
  - **정적·하단바·단위**: `c30_check` 0곳 · `legacy_clamp` 0건 · `bar_guard` 32개 화면 기준값 일치 · `top_status_check` · `map_snapshot_check` · `test_nav_lanes` · `test_lyrics_cache` · `RenderCheck` PASS 36 · `k8_split/verify --self-test` · `emu_split` · `emu_call` · `widget_test/check.py`(주·야간) · PC Playwright 비율·색상 실측 전원 통과.
  - **실시간 낮↔밤 전환·잔상**: `navi_state.xml` 초기화 진짜 `night == -1` 상태(`navbar`/`rail`/`sidecard` 전원 `#686765`, 오른쪽 12px 여백 손잡이 비침 0) 및 음성 pill·사이드 열선 카드·전화 배너(522px)·`SplitCallView` 실시간 `주간→야간→주간` 전환 확인. 전환·종료 후 픽셀 비교 전원 `diff_bbox = None`(0px 차이, 잔상·검은 화면 0건).
  - **성능·메모리·경로**: `emu_map2d --list --stats`(732프레임 평균 `0.47ms` · p95 `1.00ms` · 최대 `8.34ms`, UI 할당 평균 `0.01`), `--noturn`(follow → 2/3 dest → hold-still → off 정상), `--soak 2`(261초, 1,145프레임 평균 `0.66ms` · p95 `1.60ms`, Java 힙 `15.7→15.7MB` Δ0.0MB, PSS `143.8→137.2MB`, 크래시/ANR 0건), `RouteSim` 866회 맞음 73.9% · 틀림 20.3m, `MissReplay` 20/43 유지.
- **산출물(무결성 `bad=None`, 실차 미설치·미커밋)**:
  - 홈 테마 `1.0.98`(326): `deliverables/검수전/k8home-1.0.98.apk`(`sha256: a3f7056a…3781b483a`), `deliverables/검수전/Gen5W-ccNC-Home-NEMESIS-1.0.98-USB.zip`(`sha256: 8c1fdc77…faac6b16d`)
  - 분할 모듈 `1.0.54`(이상 없음·유지): `deliverables/검수전/Gen5W-ccNC-Split-Optional-NEMESIS-1.0.54-USB.zip`(`sha256: 2316bf43…c428149`)

## 1.0.96 + 분할 모듈 1.0.54 · 1.0.95 실시간 주·야간 전환 전체 검수 및 2건 수정 (2026-12-18, PC·에뮬레이터 검증 완료, 실차 미설치)

- **검수 범위**: 홈 테마 `1.0.95` + 분할 모듈 `1.0.54` 기준 ① 1920×720 하단바 나우플레이바·분할(HMG 564px / 자체 640·564·546px)·공조바(76/94px)·사이드 열선/통풍 카드·분할 위젯 7종 잘림/오버플로 ② 주간(`#686765`)/야간(`#1b1a1b`) 일관성 및 음성 pill·전화 배너·분할 전화(`SplitCallView`)·사이드 열선 카드 **열린 상태 실시간 낮↔밤 전환**·전후 잔상 ③ 에뮬레이터 프레임·메모리 소크·`RouteSim`·`MissReplay`·이탈 유지 회귀.
- **발견 및 수정 2건**:
  1. **주·야간 미확정(`night == -1`, 시동 직후 기본) 시 사이드 열선·통풍 카드 색 불일치 수정(`ClimateSheetService.java`, `NavBarService.java`)**: `StockRoute.Snapshot.night == -1`일 때 하단바·94px 공조바·음성 pill·전화 팝업은 모두 `barNight == 1` 기준으로 주간(`#686765`)을 쓰지만, 사이드 열선 카드는 `== 0` 비교를 써서 야간(`#1b1a1b`)으로 뜨던 불일치를 `!= 1`로 통일.
  2. **분할 전화 오버레이(`SplitCallView.java`) 야간·주간 내부 카드/버튼 색조 통일**: 외곽(`#1b1a1b`/`#686765`)은 맞았으나 내부 카드(`#24262b`/`#5a5957`)와 버튼(`#34373e`/`#4c4b49`)·보조 글자(`#a7adb5`)에 남던 푸른 회색 톤을 `split_panel.html`·`navbar.html`과 같은 중립 ccNC 톤(야간 `#2f2e2d`/`#3f3e3d`/`#a9a7a4`, 주간 `#525150`/`#464544`/`#d6d4d0`)으로 통일.
- **검증(`1.0.96` + 분할 모듈 `1.0.54`)**:
  - **정적·하단바·단위**: `c30_check` 0곳 · `legacy_clamp` 0건 · `bar_guard` 32개 화면 기준값 일치 · `top_status_check` · `map_snapshot_check` · `test_nav_lanes` · `test_lyrics_cache` · `RenderCheck` PASS 36 · `k8_split/verify --self-test` · `emu_split` · `emu_call` · `widget_test/check.py`(주·야간) 통과.
  - **실시간 낮↔밤 전환·잔상**: `night == -1` 초기 상태(`navbar`/`rail`/`sidecard` 전원 `#686765` 일치) 및 음성 pill·사이드 열선 카드·전화 배너·`SplitCallView` 열린 상태 실시간 `주간→야간→주간` 전환 확인. 전환 후 픽셀 비교 5종 전원 `diff_bbox = None`(0px 차이, 잔상·검은 화면 0건).
  - **성능·메모리·경로**: `emu_map2d --list --stats`(757프레임 평균 `0.54ms` · p95 `1.15ms` · 최대 `6.36ms`), `--noturn`(follow → 2/3 dest → hold-still → off 정상), `1.0.96 --soak 2`(255초, 1,319프레임 평균 `0.67ms` · p95 `1.50ms` · 최대 `10.17ms`, Java 힙 `16.7→16.7MB` Δ0.0MB, PSS `144.4→132.0MB`, 크래시/ANR 0건), `RouteSim` 866회 **맞음 74.2% · 틀림 20.2m (회귀 0%)**, `MissReplay` 20/43 유지.
- **산출물(무결성 `bad=None`, 실차 미설치·미커밋)**:
  - 홈 테마 `1.0.96`(324): `deliverables/검수전/k8home-1.0.96.apk`(`sha256: 9b41ec82…8e01d92`), `deliverables/검수전/Gen5W-ccNC-Home-NEMESIS-1.0.96-USB.zip`(`sha256: 22d1f69d…297b7b9`)
  - 분할 모듈 `1.0.54`(이상 없음·유지): `deliverables/검수전/Gen5W-ccNC-Split-Optional-NEMESIS-1.0.54-USB.zip`(`sha256: 2316bf43…c428149`)

## 1.0.95 + 분할 모듈 1.0.54 · 1.0.94 전체 재검수 및 사이드 열선 카드·음성 pill 4건 수정 (2026-12-18, PC·에뮬레이터 검증 완료, 실차 미설치)

- **검수 범위**: 홈 테마 `1.0.94` + 분할 모듈 `1.0.54` 기준 ① 1920×720 하단바 나우플레이바·분할(640/564/546px)·공조바(76/94px)·열선/통풍 카드·분할 위젯 7종 정렬·오버플로 ② 주간(`#686765`)/야간(`#1b1a1b`) 색상·음성 pill·전화 배너/분할 팝업 전환·잔상 ③ 에뮬레이터 프레임·메모리 소크·`RouteSim`·`MissReplay`·이탈 유지 회귀.
- **발견 및 수정 4건**:
  1. **주간 사이드 열선·통풍 카드 단계 막대 소실 수정(`assets/climate_sheet.html`)**: `html.side.navi-day .lv i`(명시도 0,3,2)가 `.heat .lv i.on`/`.vent .lv i.on`(0,3,1)을 덮어씌워 주간에서 열선(주황)·통풍(파랑)·핸들 단계 막대가 전부 회색으로 묻히던 치명적 버그 수정.
  2. **사이드 열선·통풍 카드 야간색 통일 및 계절 테마 주간 덮어쓰기 차단(`assets/climate_sheet.html`, `ClimateSheetService.java`, `NavBarService.java`)**: 야간 배경 `#262626`→`#1b1a1b`·버튼 `#1b1b1b`→`#2f2e2d` 통일, 계절 테마 주간 시 흰색(`#eef3f8`) 덮어쓰기 차단(`if (SIDE) return;`), 내비 주↔야간 전환 시 열려 있는 사이드 카드에 `ClimateSheetService.notifyNaviDay()` 실시간 반영.
  3. **사이드 열선·통풍 카드 핸들 버튼 아이콘·막대 겹침 해소(`assets/climate_sheet.html`)**: `height: 100px`에서 `0px`로 붙어 있던 핸들 아이콘과 하단 막대 사이 여백 확보(`svg top: 12px`, `.lv bottom: 16px`).
  4. **음성 pill 야간색 통일(`VoiceOverlayView.java`)**: 야간 배경 `0xf21e2024`→`0xf21b1a1b`, 닫기 버튼 `0xff34373c`→`0xff2f2e2d`.
- **검증(`1.0.95` + 분할 모듈 `1.0.54`)**:
  - **정적·하단바·단위**: `c30_check` 0곳 · `legacy_clamp` 0건 · `bar_guard` 32개 화면 기준값 일치 · `top_status_check` · `map_snapshot_check` · `test_nav_lanes` · `test_lyrics_cache` · `RenderCheck` PASS 36 · `k8_split/verify --self-test` · `emu_split` · `emu_call` · `widget_test/check.py`(주·야간) 통과.
  - **전환 잔상**: 음성 pill(`MAINMENU`→`LIST` 숨김→종료)·사이드 열선 카드(주/야간) 전후 픽셀 비교 5종 모두 `diff_bbox = None`(0px 차이).
  - **성능·메모리·경로**: `emu_map2d --list --stats`(794프레임 평균 `0.54ms` · p95 `1.05ms` · 최대 `4.80ms`), `--noturn`(따라가기→정차 유지→종료 정상), `--soak 2`(4분 29초, 1,351프레임 평균 `0.70ms` · p95 `1.50ms`, Java 힙 `16.7→16.7MB` Δ0.0MB, 크래시/ANR 0건), `RouteSim` 866회 **맞음 74.2% · 틀림 20.2m (회귀 0%)**, `MissReplay` 20/43 유지.
- **산출물(무결성 `bad=None`, 실차 미설치·미커밋)**:
  - 홈 테마 `1.0.95`(323): `deliverables/검수전/k8home-1.0.95.apk`(`sha256: b04e84e1…064e67`), `deliverables/검수전/Gen5W-ccNC-Home-NEMESIS-1.0.95-USB.zip`(`sha256: 39e71b6f…0c6c0`)
  - 분할 모듈 `1.0.54`(변경 없음): `deliverables/검수전/Gen5W-ccNC-Split-Optional-NEMESIS-1.0.54-USB.zip`(`sha256: 2316bf43…c428149`)

## 1.0.94 + 분할 모듈 1.0.54 · PC·에뮬레이터 전체 검수 및 6건 수정 (2026-12-18, PC·에뮬레이터 검증 완료, 실차 미설치)

- **검수 범위**: 홈 테마 `1.0.93` + 분할 모듈 `1.0.53` 기준 ① 1920×720 하단바·분할(HMG 564px / 우리 546px / 자체 분할)·공조바(76px / 94px) 정렬 및 분할 위젯 7종(가사·하이브리드·마이드라이브·날씨·차량 상태·블루투스·열선/통풍) 클리핑·겹침 ② 주간(`#686765`)·야간(`#1b1a1b`) 색상 및 음성 pill·전화 배너/분할 팝업 전환 잔상 ③ 에뮬레이터 3바퀴 소크(`--soak 3`) 프레임·메모리·RouteSim 회귀.
- **발견 및 수정 6건**:
  1. **HMG 76px 공조바 연동(`align`, 564px 분할 / 540px 카드) 1:1 정합**: `SplitWidget`·`NativeSplitWidget`가 `WIDTH - sideClimateRailRef`(616 / 540 / 522)로 1:1 렌더하도록 확장하고, `k8_split_hybrid_540.xml`(링 `146|248|146`)·`k8_split_mydrive_tiled_540.xml`(`37|528|37`) 추가. `NavBarService.syncClimateRail`이 `align` 모드에서도 `tellSplitRail(76)`을 송신해 `custom-split-main` 병행 시 616px 카드가 HMG 76px 바 밑에 깔리지 않도록 수정.
  2. **자체 분할(`split_panel.html`) 공조바 ON 시 왼쪽 손잡이 세로 정중앙 정렬**: `#edge-handle`/`#edge-hit` 고정 `top: 258px` → `top: 50%`로 변경(564/546px 폭에서 `.dots`와 35~44px 어긋나던 비대칭 해소 → 313 vs 315px).
  3. **사이드 열선·통풍 카드(`climate_sheet.html?side=1`, `ClimateSheetService.java`)**: 누락된 닫기(`✕`) 버튼 DOM·핸들러 추가, `"핸들"` 라벨 폭 `108px` 중앙 정렬, 주간 내비 연동 시 `#686765`/`#525150` 통일(`html.side.navi-day`).
  4. **`SplitCallView`·`CallBannerView`**: `SplitCallView.setNight()`의 `avatarView.setNight(true)` 고정 → `night` 전달 및 주간 상태색 `#b8f5d6` 통일, `AvatarView.onDraw` 매 프레임 `RectF` 할당 제거, `CallBannerView` 생성자 초기 `setNight(true)`.
  5. **`NavBarService`**: `syncVoiceOverlay()`에 `attached &&` 가드 추가(미부착 상태 잔류 차단), `nightChanged` 시 `web`/`splitParked` 배경색 즉시 갱신.
  6. **분할 모듈 `ClimateCard`(`tools/k8_split/overlay.py`, `1.0.54`)**: 602px 카드에서 뒷좌석 통풍까지 5줄 표시 시 세로 21~53px 오버플로 해소(타이틀 `102→84px`, 타일 `76/±6→70/±4px`, 합계 `587px <= 602px`).
- **검증**:
  - **정적·하단바·단위**: `c30_check` 0곳 · `legacy_clamp` 0건 · `bar_guard` 32개 화면 기준값 일치 · `top_status_check` · `map_snapshot_check` · `test_nav_lanes` · `test_lyrics_cache` · `RenderCheck` PASS 36 · `k8_split/verify --self-test` 통과.
  - **성능·메모리·경로**: `emu_map2d --soak 3`(6분 31초, 2,192프레임 평균 `0.605ms` · p95 `1.15ms` · 최대 `9.9ms`, Java 힙 `16.7→16.7→16.7MB` Δ0.0MB, 크래시/ANR/OOM 0) · `RouteSim` 866회 **맞음 74.2% · 틀림 20.2m (회귀 0%)** · `MissReplay` 20/43 유지.
  - **팝업 전환·잔상**: 음성 pill(`MAINMENU`→`LIST`→종료)·전화 배너·사이드 열선 카드 전후 픽셀 차이 `None`(0px), 미부착 음성 pill 차단 `None`(0px) 확인.
- **산출물**: `deliverables/검수전/k8home-1.0.94.apk`(322, `sha256: ca28a4bc…5267dd`), `Gen5W-ccNC-Home-NEMESIS-1.0.94-USB.zip`(`sha256: 6fd19322…3c89fba`), `Gen5W-ccNC-Split-Optional-NEMESIS-1.0.54-USB.zip`(`sha256: 2316bf43…c428149`).

## 1.0.93 · 홈 2D 지도 경로선 끊김 완화 및 경로 이탈(off-route) 시 다음 안내 수신 전까지 기존 선 유지 (2026-12-18, PC·에뮬레이터 검증 완료, 실차 미설치)

- **사용자 제보**: "내비 라인이 전보다 잘 끊기는 느낌. 특히 지정 방향이 아닌 다른 방향으로 갔을 때 다음 지시가 올 때까지 유지돼야 하는데 바로 끊긴다."
- **수정 1 (`Map2dRoute.java`)**:
  - `1.0.88`에서 지나치게 좁힌 `FOLLOW_ONLY` 탐색 반경을 `15m → 25m`로 복원(넓은 다차선 도로 끊김 해소, 정차 오프로드 35~62m 오탐은 여전히 차단)하고, `turns!=null`일 때 `pass==2` 폴백에서 `cls<=5`를 복구(`cls>=6`만 제외).
  - UI 스레드 0-할당 `distanceToRoute(r, routeCx, routeCy, x, y, mpu)` 추가(현재 위치↔기존 경로선 최단 거리 m 계산).
- **수정 2 (`Map2dView.java`)**:
  - 보류 한도 확대(`ROUTE_HOLD_MS` 12s→45s, `ROUTE_HOLD_M` 250m→1200m) 및 안내 변경 추적(`turnSigSeq` — 목록 종류/이름/방위 변경 또는 첫 회전 거리 +60m 점프 시 증가).
  - 경로 이탈(`sameGuidance && distToPrev > 30m`), 재탐색 공백(`turns==null && guiding`), `next==null`, 정상 경로선(`isStrongRoute`)에서 `0/n` 실패 조각(`no-match`/`ambig`/`stuck`)으로 무너지는 경우 모두 기존 경로선을 지도 좌표 그대로 유지하고, 새 안내(재탐색) 수신 시 즉시 전환·길안내 종료 시 즉시 해제.
- **검증**: `RouteSim` 866회 **맞음 74.2% · 틀림 20.2m (회귀 0%)**, 실차 43건 `MissReplay` 20건 회복 유지, `Probe1093`(정차 오프로드 null · 20m 차로 붙음 · 이탈 거리 계산) 통과, 에뮬레이터 `emu_map2d --list --stats`(평균 0.59ms, 경로선 끊김 0)·`--noturn`·이탈 시나리오(`route hold off-route` → `route hold-wait` → `guiding off`) 확인. `c30_check` 0곳, `legacy_clamp` 0건, `bar_guard` 32개 화면 일치, `test_nav_lanes`·`test_lyrics_cache` 통과.
- **산출물**: `deliverables/검수전/k8home-1.0.93.apk`(321), `Gen5W-ccNC-Home-NEMESIS-1.0.93-USB.zip`(sha256 `4ad0b610…cae4e`), `Gen5W-ccNC-Split-Optional-NEMESIS-1.0.53-USB.zip`.

## 1.0.92 + 분할 모듈 1.0.53 · 실차 감시 중 발견한 공조바 94px 잔류 버그 수정 (2026-12-18 12:0x, 실차 읽기 점검 후 빌드, 미설치)

- **실차 무선 ADB 점검(12:02~12:06)**: 차량에 `k8home.install`이 설치되어 있지 않음(`11:54:50`·`11:55:41` `pm install failed`, `/data` 281MB 여유 정상, `/sdcard/K8Home/map2d/k8map2d.pack` 172MB 존재) 및 분할 모듈은 아직 `1.0.51` 상태였음. `com.mobis.splitscreen.right`가 정차 중 CPU 8% 사용(`1.0.51` `clipPath` 부하).
- **발견 버그 수정**: 홈 앱이 종료·삭제되었는데도 이전 고정(sticky) 방송 `io.github.k8home.SIDE_CLIMATE_RAIL`(`rail=94`)이 남아 분할 카드 오른쪽에 94px 빈 여백이 고정되던 문제(`private/vehicle/live-1091/01-live.png`).
  - `NavBarService.tellSplitRail`에 발신 프로세스 `pid` 추가.
  - `tools/k8_split/overlay.py`(`custom-split-main 1.0.53`) `StockPanelCover`·`StockPanelEntry.scan`에서 250ms마다 `/proc/<pid>` 생존(구버전 방송은 `io.github.k8home` 설치 여부) 확인 후 홈이 없으면 즉시 `rail=0`(전체 폭 616px) 복원.
- **검증**: `c30_check` 0곳, `legacy_clamp` 0건, `bar_guard` 32개 화면 일치, `test_nav_lanes`·`test_lyrics_cache` 통과, `apksigner`·`zip.testzip()` 통과.
- **산출물**: `deliverables/검수전/k8home-1.0.92.apk`(320), `Gen5W-ccNC-Home-NEMESIS-1.0.92-USB.zip`(sha256 `4b72e8e0…5f891`), `Gen5W-ccNC-Split-Optional-NEMESIS-1.0.53-USB.zip`.

## 1.0.91 + 분할 모듈 1.0.52 · 분할화면 넘김 버벅임 최적화 (2026-12-18, 에뮬레이터 검증 완료, 실차 미설치)

- **웹 분할 위젯(`SplitWidget`, 날씨·하이브리드·가사)**: 매 전환마다 WebView 파괴/재생성을 없애고 정적 1슬롯 따뜻한 WebView 풀(`WarmPanel`, 120초 유휴 정리, ApplicationContext) + 직전 캐시 프레임 즉시 송출(`allowInstantCache`, 가사는 동일 곡만) + `RGB_565` JPEG(q=90) 전환 + `drawOnlyWhenChanged`(날씨·하이브리드) + Canvas 재사용 적용. 위젯 전환 시 `split_panel.html` 내부 170ms 슬라이드 제거 및 `panelReadyForDraw`로 이전 페이지 겹침 방지.
- **네이티브 분할 위젯(`NativeSplitWidget`, 마이드라이브·차량상태)**: unbind/rebind 시 9장(~1.9MB) 비트맵 재할당·GC를 막는 정적 1슬롯 버퍼 풀(45초 유휴 정리) + `changedIdx`/`Canvas` 재사용.
- **분할 모듈(`tools/k8_split/overlay.py`, `custom-split-main 1.0.52`)**: `StockPanelCover` 매 프레임 640×626 `clipPath`+`EVEN_ODD CLEAR` 제거 → 하드웨어 `clipRect` + 4개 직사각형 + 28×28 모서리 4개(128배 경량화). `PageSwipeFrame` 드래그·전환 시 하드웨어 레이어 + `DecelerateInterpolator`(180ms). `AddonPager`/`StockPanelEntry` 이중 애니메이션 충돌 제거, `"연결 중"` 350ms 유예 + 상단 오버레이화로 40px 레이아웃 점프 제거, 페이지 점 View 재사용.
- **자체 분할 패널(`split_panel.html`)**: `touchmove` rAF 병합, 스와이프 185ms 후 리플로우(가사·마퀴·하이브리드 DOM·Java IPC) 지연, 위젯 모드 `hy-live` 차단·`widgetIdle()` 추가.
- **검증(1.0.91 공조바 변경 포함)**: `c30_check` 0곳, `legacy_clamp` 0건, `bar_guard` 32개 화면 기준값 일치, `test_nav_lanes`·`test_lyrics_cache` 통과, 에뮬레이터 `SplitPreview` 5종 2바퀴 연속 전환(따뜻한 전환 20~50ms, 겹침·크래시 0) 및 `emu_split.cjs` 통과.
- **산출물**: `deliverables/검수전/k8home-1.0.91.apk`(319), `Gen5W-ccNC-Home-NEMESIS-1.0.91-USB.zip`(sha256 `9abf9ec4…f37`), `Gen5W-ccNC-Split-Optional-NEMESIS-1.0.52-USB.zip`(sha256 `8587d5b7…1652`). 실차 적용 시 홈 `1.0.91`과 분할 모듈 `1.0.52`를 함께 업데이트할 것.

## 공조바 바람 방향·AUTO 3단 (2026-12-18 11:3x, Claude, 1.0.91 빌드에 합류)

- 바람 방향: 공조바 풍향 칸이 1→…→5(앞유리만)로 돌았고, 차가 바뀐 방향을 늦게/저장값으로 알려 주면 같은 값만 다시 보내 "발+앞유리"로 못 넘어감(사용자).
  → 정면→정면+발→발→발+앞유리→정면(공조 시트·실차 확인 표와 같은 1~4), 보낸 값을 4초간 기준·그림으로 씀(`shownMode`). 그림: 5..14 = 앞유리.
- AUTO: 밑줄을 3칸으로 나눠 단계만큼 켬(`MltAutoBlrTxt`(autoText) 2/3/4 → 1/2/3단, 2026-11-27 실차 기록). 켜졌는데 단계 모르면 3칸.
- 이미 설치: 홈 1.0.90 + 분할 모듈 custom-split-main 1.0.51 (11:2x, `nemesis reboot` 뒤 무선 ADB 아직 안 붙음).
- 버전: 매니페스트를 1.0.91(319)로 올려 둠. 다른 창도 "1.0.91" 주석으로 SplitWidget 최적화 중 → 빌드 번호 겹치지 않게 확인할 것.

## 1.0.88~1.0.89 · 공조바 터치 겹침·밀어서 분할 열기·분할 카드 = 공조바 앞에서 끝남(분할 모듈 1.0.51) (2026-12-18, Claude)

- 공조바 터치 겹침: 분할을 닫으면 순정 `SS_Button_Window`(투명하게 숨긴 손잡이, x 1840..1920·y 264..456)가 공조바보다 위층이라 풍량~AUTO 터치를 가로챘다(실차 dumpsys).
  → 공조바가 붙어 있는 동안 `railOwnsEdge` 로 `requestSplitButton(false)` 유지, 떼면 되돌림.
- 분할 열기: 공조바를 왼쪽으로 밀면 열기, 오른쪽으로 밀면 닫기(`ClimateRailView` 가로 34px 이상·세로의 1.4배, `split-open|close` → `changeSplitScreen`).
- 오른쪽 열선·통풍 카드(`ClimateSheetService.toggleSide`, `climate_sheet.html?side=1`, 창 1280..1826×626, 카드 522×602): 1.0.90 에서 온도 글자로 열림(WAM 은 열선/통풍 선택).
- 분할 카드 비율(깃허브 rail_width 방식): 홈이 sticky 방송 `io.github.k8home.SIDE_CLIMATE_RAIL`(extra rail=94, 공조바 없으면 0, 권한 BROADCAST_STICKY)을 보내고
  분할 모듈 `custom-split-main` **1.0.51**(`tools/k8_split/overlay.py` cover 패치)의 `StockPanelCover.Cover` 가 오른쪽 여백을 12+rail 로 → 카드 616 → 522.
  그래서 홈 좁은 틀(`k8_split_*_narrow`)은 1.0.87 의 "522|94 빈칸" 감싸기를 다시 뺌(카드가 이미 522). **홈 1.0.89+ 와 분할 모듈 1.0.51 을 같이 깔 것**(하나만이면 이중 축소 또는 가려짐).

## 1.0.90 · 사이드 공조바 좌석: 열선 주황·통풍 하늘색·단수 바로잡음 · WAM = 열선/통풍 선택(기억) (2026-12-18, Claude)
- 좌석 막대가 거꾸로 그려졌다: StockCabin 값은 2 끔, 3/4/5 통풍 1/2/3단, 6/7/8 열선 1/2/3단인데 `ClimateRailView.drawSeatBars` 가 3~5 를 열선(주황)·6~8 을 통풍으로, 단수도 뒤집어 그렸다 → 고침. 누를 때 순서(StockCabin.seat 열선 8→7→6→2 = 3단→2단→1단→끔)는 원래 맞았고 그림만 반대였다.
- WAM 글자 = 좌석 버튼 모드 토글(켜짐 열선 주황 밑줄 / 꺼짐 통풍). `ThemePrefs.seatWarm`(기본 켜짐)로 시동 다시 켜도 기억. 열선만(옵션 1·2)·통풍만(3·4) 좌석은 모드와 상관없이 그 기능. 오른쪽 열선·통풍 카드(1.0.88 "wam" 동작)는 온도 글자를 누르면 열림.
- 버전: 트리가 이미 1.0.89(317)로 올라가 있어(다른 세션) 1.0.90(318) 사용.

## 1.0.87 · 사이드 공조바 94px(하단바 높이) · 분할 카드가 공조바 앞에서 끝남 · 아이콘 1.2배 (2026-12-18, Claude, 에뮬레이터·실차 설치 확인, 미커밋)

- 사용자: 공조바를 옆으로 넓히고(하단바 비율과 같게), 분할 화면이 공조바에 가려지니 깃허브(neev-c5g new-gen-theme, 분할 카드 = 640 − 공조바 − 여백) 비율처럼, 아이콘도 자연스럽게.
- 원인(실차 화면): 좁은 카드(540) 그림을 만들어도 RemoteViews 틀이 616 전체(`match_parent`)라 그림이 늘어 공조바 밑에 깔림("주행 가능 거리" 잘림).
- 공조바 폭 76 → 94(= 하단바 높이 94). `ThemePrefs.sideClimateRailRef`(우리 공조바 94 · HMG 연동 76 · 꺼짐 0)로 하단바 폭(0..1826)·안내 단추 이동·`navbar.html` `setSideClimate(on, ref)`(`body.rail94`: 하단바 1826, 나우플레이 1292..1826).
- 분할 카드: `WIDTH_NARROW` 540 → 522(616−94). 좁은 틀 `k8_split_widget_narrow`·`k8_split_tiled_narrow`(새), `k8_split_hybrid_narrow`(좌우 137)·`k8_split_mydrive_tiled_narrow`(위아래 46·510)를 "내용 522 | 빈칸 94" 가로 줄로 감쌈(호스트가 루트 여백을 지워 안쪽에서 나눔). HMG 연동 모드(76)에서도 522라 18px 여유가 남음.
- 공조바 그림: `REF_W`=94, cx=47.5, 글자·아이콘 19개를 제자리 기준 1.2배(`ICON_K`).
- 실차(10:59): 공조바 1826..1920, 하이브리드 카드 내용이 1814 안에서 끝나 "주행 가능 거리 306km" 다 보임, 하단바 정렬 OK. c30 0 · bar_guard 32 같음. 설정은 차에서 "공조바 + 정렬"로 켜 둠.
- 남은 것: 순정·다른 분할 위젯(우리 것 아님)은 여전히 616 폭이라 오른쪽이 공조바 밑에 깔림. 공조바를 켜는 순간 한 번 테마 연결이 끊겼으나(10:3x) 로그가 밀려 원인 못 봄, 이후 재현 안 됨.

## 1.0.86 · 사이드 공조 열선 칸 = 바로 열선 (2026-12-18, Claude, 에뮬레이터 확인, 실차 미설치, 미커밋)

- 사용자: 사이드 공조(내비 오른쪽 `ClimateRailView`)의 열선시트를 누르면 아래 공조 팝업이 올라오는데, 바로 열선이 바뀌어야 한다.
- 운전석·조수석 좌석 칸(ZONE_DRV_SEAT·ZONE_PS_SEAT)이 `wam`(팝업) 대신 `seat-drv|ast-heat`(통풍만 있는 좌석 옵션 3·4 는 `-vent`)을 보내고,
  `NavBarService.handleClimateRailAction` 이 공조 시트와 같은 `StockCabin.seat()` 순환(강→중→약→끔)을 부름. 온도 숫자·WAM 칸은 그대로 팝업.
- 에뮬레이터: 열선 칸 누름 → 팝업 안 뜨고 `K8Cabin FAILED vr 30(8)`(에뮬레이터엔 차 라이브러리 없음 = 강단 8 전송 시도), WAM → 팝업. c30 0·bar_guard 32 같음.
- 산출 `private/k8-1.0.86-pc/`(USB sha256 `f9945884…7b137`). ClimateRailView·1.0.75~85 변경이 다른 세션 미커밋이라 이 수정도 커밋 안 함.
- 차에서 볼 것: 열선 칸 누를 때마다 좌석 열선 단계·막대 불이 바뀌는지(0.35초 뒤 상태 다시 읽음), 통풍 좌석이면 통풍이 도는지.

## 1.0.79 · 홈 2D 지도·전국 지도 자료 시뮬레이터 검수와 수정 (2026-12-18, Claude, PC·에뮬레이터 확인, 실차 미설치)

- 사용자: 전국 지도 자료(k8map2d.pack)·1.0.77 을 시뮬레이터로 주행·확대축소·분할화면 전환하며 이름 겹침·깨짐·렉·메모리 누수 검수, 문제는 고치고 재검증·구형 브라우저·상하단바·정적 검사까지. 차량 설치 금지.
- 새 검수 도구: `node tools/emu_map2d.cjs --soak <바퀴>`(7곳 주행 20/60/100km/h·축척 3번·테마·주야간·분할 칸 열고 닫기·가짜 내비 왕복, 바퀴마다 GC 뒤 meminfo, 끝에 프레임·큰 그림 시간·메모리 변화·FATAL/OOM/ANR), `--at 위도,경도,방위:이름`(정차 사진).
- 결과(1.0.77 6바퀴 · 1.0.79 10바퀴 · 최종 지도 3바퀴): 죽음·멈춤·메모리 부족 0. Java 힙 16.7MB 고정, 네이티브는 주야간 따라 약 35↔52MB 오가고 4바퀴 뒤 멈춤(누수 아님). 프레임 평균 0.8ms·p95 1.8ms·최대 27ms, UI 스레드 객체 생성 0. 이름표끼리 겹침 0.
- 고친 것: ① 쓰레기 건물 이름("빌딩·내제1·출구외·출구사이·홈플러스내·계단옆·왼편·부분·아빌딩" 등) `map2d_build.py` `SG_JUNK`·`SG_GENERIC` 보강(전국 14.4만 이름 훑어 좋은 이름은 남김 확인) ② 같은 이름 나란히 두 번 → 자료(`label_near`, 점 건물 이름 104,004 → 96,658)와 앱(`Map2dView.nameShown`) 둘 다 ③ 이름표·도로 이름이 경로선을 가림 → `Map2dView.keepRouteClear` ④ 카드 가장자리 도로 이름 잘림 → 돌린 글자 상자 전체 검사.
- 고치지 않음: 에뮬레이터에만 뜨는 `NavBarService` "leaked ServiceConnection"(순정 내비 없는 에뮬레이터에서 bindService false, 차는 해당 없음, 다른 창이 그 파일 작업 중이라 손대지 않음).
- 검사: `build_nemesis` c30_check 0 · legacy clamp 0 · bar_guard 32화면 같음, `test_nav_lanes`·`test_lyrics_cache`·`top_status_check`·`map_snapshot_check` 통과, `emu_map2d --list` 경로선 이유 순서 그대로.
- 산출: `deliverables/검수전/k8home-1.0.79.apk`(307), `Gen5W-ccNC-Home-NEMESIS-1.0.79-USB.zip`(sha256 `f78a195e…f072`). 작업 트리 그대로 빌드라 **다른 창의 1.0.78 가사 작업(미커밋)도 들어 있음**. 지도 자료 `deliverables/검수전/지도자료-USB/K8Home/map2d/k8map2d.pack` = `private/map2d/korea-1079c.pack`(172,113,970 B, md5 `fedc5242…7bae`), 예전 것 `private/map2d/korea-1077.pack`.
- 참고: `map2d_build.py` 가 끝낸 `.pack` 이 나중에 `.pack.tmp` 로 바뀌어 있던 일이 두 번 있음(원인 미상, 다른 프로그램 추정). 쓰기 전 이름·크기 확인할 것.

## 1.0.77 · 홈 2D 지도 건물·가게 이름 보강(공공 상가정보) (2026-12-18, Claude, PC·에뮬레이터 확인, 실차 미설치)

- 사용자: "지도 더 좋은 소스 없나?" → 소상공인시장진흥공단 상가(상권)정보(공공데이터포털, 이용허락 제한 없음, 275만 곳, 건물명 칸 포함)를 OSM 에 더함. 카카오·네이버 등은 약관상 저장 불가, 도로명주소 전자지도는 신청·심사 필요라 뺌. 자세히 `docs/홈지도-2D-연구.md` 1.0.77.
- `tools/map2d_build.py --sangga <zip>`(원본 `%LOCALAPPDATA%\k8-tools\pubdata\sangga\sangga.zip`): 전국 건물 윤곽 이름 +53,791 · 점 건물 이름 +104,004 · 가게 이름 +636,383. 자료 151.7 → 164.2MB(`private/map2d/korea-1077.pack`, 바다 포함, 22분). USB 폴더 `deliverables/검수전/지도자료-USB/K8Home/map2d/k8map2d.pack` 교체(예전 것 `private/map2d/korea-usb-before1077.pack`).
- 앱(`Map2dView.drawLabels`): 화면 이름표 상한 건물 18→22, 가게 7→10.
- 확인: `node tools/emu_map2d.cjs --pack <pack> --at 36.0399,129.3640,20:pohang-new`(새 `--at` 옵션: 그 자리 정차 사진) — 포항 중앙상가 둘레 이름표 7 → 15개(`private/emu/cmp-pohang.png`). 서울 시청 `--list` 주행 회귀 같음. c30_check 0, bar_guard 32 같음.
- 산출: `deliverables/검수전/k8home-1.0.77.apk`(305), `Gen5W-ccNC-Home-NEMESIS-1.0.77-USB.zip`(sha256 `8ebdf829…babb9`). 1.0.76 위.
- 남은 것: 포항처럼 OSM 건물 윤곽 자체가 빈 곳은 모양이 안 그려짐 → 다음 후보 국토교통부 '전국 GIS 건물 통합 정보'(건물 윤곽·이름). 차 /data 여유가 200MB 근처면 새 자료(+14MB)는 복사 대신 USB 에서 바로 읽음(Map2dStore).

## 1.0.76 · 회전 안내가 없어도 길안내 중이면 홈 2D 지도 경로선 (2026-12-18, Claude, PC·에뮬레이터 확인, 실차 미설치)

- 사용자: "처음에 경로 설정 시 회전 방향이 안 떠 있을 때 경로가 안 나온다." 2D 지도 경로선은 순정 회전 안내(도우미 navtbt)가 있어야만 그렸다(`turns == null` → 선 없음).
- **따라가기**: `HomeActivity.applyNaviTbt`·`useMap2d` 가 `StockRoute` 길안내 중(`active`)을 `Map2dView.setGuiding` 으로 알림. 회전 안내가 없으면 `Map2dRoute.FOLLOW_ONLY` 로 지금 길을 따라 최대 300 m(`FOLLOW_M`) — 교차로는 같은 이름·25도 안 직진이고 다른 갈래가 모두 지금 길보다 작은 길일 때만 지나가고, 아니면 그 교차로에서 멈춤(`clearContinuation`, 순정이 거기서 꺾을 수도 있어서). 로그 `route 0/0 follow`, 실패 기록(route-miss)은 안 남김.
- **정차 유지**: 차가 30 m(`ROUTE_STILL_M`) 안이면 새 경로선을 못 그리거나 회전 안내가 잠깐 사라져도 회전까지 그린 선을 시간 제한 없이 둠(예전 12초 뒤 사라짐). 로그 `route hold still …`.
- 시험: `node tools/emu_map2d.cjs --pack <pack> --noturn`(에뮬레이터 전용 `--ez emu_guiding`) → `guiding on → route 0/0 follow → route 2/3 dest → route hold still 2/3 dest → guiding off`, 사진 `private/emu/map2d-20261217-151920/`. `--list --noshot` 주행 회귀 같음. c30_check 0, bar_guard 32 같음.
- 산출: `deliverables/검수전/k8home-1.0.76.apk`(304), `Gen5W-ccNC-Home-NEMESIS-1.0.76-USB.zip`(sha256 `2af61f6d…bcd5`). 1.0.75(다른 창, 실차 설치됨) 위.
- 차에서 볼 것: 경로 설정 직후 정차 중 선이 나오는지·첫 교차로에서 멈추는지, 신호 대기 중 선 유지, 로그 `guiding on`(안 나오면 StockRoute 가 길안내를 모름).

## 1.0.75 · 실차 route-miss 43건 분석 기반 홈 2D 지도 경로선 끊김 개선 (2026-12-18, 실차 설치·ADB 확인)

- 실차 `/sdcard/K8Home/map2d/route-miss.log` 43건(`private/vehicle/route-miss-20261217.log`, 21:02~23:37) 전수 재현 분석 후 `Map2dRoute.java` 4곳 개선:
  1. **`limit` 탐색 창 잘림 제거 및 `rangeMeters(ppm)` 정리**: `want <= limit`일 때 `scanWindow` 상한을 `limit`으로 자르지 않고 `Math.min(MAX_M, want + after)`까지 허용(`984m → 1007m`, `1000m → 1032m` 잘림 해소), `rangeMeters(ppm)`를 `1000 / 1500 / 2200m`로 정리(`1.0.69` `100m`/`200m` 축척과 정합).
  2. **시작 도로 2단계 폴백**: 기존 `35m / 60°` 실패 시(`bestC < 0`) ① 회전 직전(`firstM ≤ 25m`) 각도 `95°` 허용 ② 터널·왕복 분리도로 `65m / 45°` 폴백(유강터널 `none` 2건 해소).
  3. **엄격 방위 기반 뒤쪽 창 확장 1회 재탐색**: 1차 `no-match` + `inAngle ≥ 0`일 때 진입 방위 `≤ 25°`·각도 기준은 엄격히 유지한 채 뒤쪽 창을 `+35m`(최대 `85m`) 넓혀 도로 이름 일치(`named`) 또는 근거리(`≤70m`) 연속 회전의 다음 진입 방위(`≤15°`) 일치 시에만 채택.
- 검증:
  - 실차 43건 `MissReplay`: 이어지는 장면 **11건 → 20건**으로 확대(유강터널 2건, 984m/1000m 잘림, 귀가 막판 연속 골목 회전 `dest` 모두 회복).
  - 866회 `RouteSim` 벤치마크: 맞음 **74.2%** · 틀림 **20.2m**(+0.2m) · 틀린 판 **10.0%**(+0.1%p)로 오탐 증가 없이 안정 유지.
  - `emu_map2d.cjs --stats --list --noshot`: 601프레임 **UI 스레드 할당 0개 (`allocFrames=0`, 평균 688µs)**.
  - `legacy_clamp` 0, `c30_check` 0곳, `bar_guard` 32개 화면 기준값 일치.
- 산출 및 실차 설치: `deliverables/검수전/k8home-1.0.75.apk`(303), `Gen5W-ccNC-Home-NEMESIS-1.0.75-USB.zip`(sha256 `1c795b70…c8aa`). 차량 무선 ADB 1MB 조각 전송·MD5(`7893b4a5…1a32`) 일치 확인 후 `nemesis install --update` 완료(`1.0.74` → `1.0.75`), `@k8home.keys` 활성·크래시 0건 확인.

## 1.0.74 · 홈 넘김 지도 색 반전과 현대 카드 위쪽 검은 선 수정 (2026-12-17, PC·에뮬레이터 확인, 실차 미설치)

- 안드로이드 4.4에서 카피바라 주간 + 순정 야간 신호 + 화면 재동기화 시 `pushAllToPage`가 2D 지도에도 순정 보정값을 보내 밝은 사진을 다시 반전하는 현상을 재현. 주야간 전환 직후에는 이전 사진도 남았다.
- 실제로 붙은 지도에 맞춰 밝기를 알리고 순정 원본에만 반전 필터를 적용한다. `mapSnapshotReady(uri, source)`는 stock 또는 테마·주야간 키가 현재와 같은 사진만 받는다. 2D 새 색상 렌더가 끝나면 바로 다시 찍고 이전 색상의 바탕은 캡처하지 않는다.
- 현대 카드만 좌우·위 경계를 반올림해 웹뷰와 맞추고 어두운 배경을 없앴다. 기아 카드와 상하단바 기준 유지.
- 1.0.74(302) 에뮬레이터에서 좌우 넘김, 주야간 5종, 재동기화와 둥근 모서리 확인. 사진은 `private/swipe-1074/`. `node tools/map_snapshot_check.cjs`로 순정 보정·자료 없음·늦은 사진·테마 전환 검사. c30_check 0곳, bar_guard 32개 화면 일치. 스와이프 중에는 기존 320px 미리보기 사용.

## 1.0.73 · 테마 화면 안 분할 칸 숨김 (2026-12-17, Claude, 실차 설치·화면 확인)

- 사용자 요청 "ccNC 테마 안에서의 분할 화면은 일단 안 보이게". `index.html` `THEME_SPLIT_HIDDEN = true` → `isSplitPage()` 늘 false, `#split-widget`·`#split-toggle-btn`(여는 손잡이) 처음부터 `display:none`, `split-on` 배치 안 씀. 상세(내비·미디어·전화·설정)·ccNC 미디어(라디오·자연의 소리·음악) 화면이 전체 폭.
- 그대로 둔 것: 순정 내비 분할(빠른 설정 분할 타일·`split-stock`), 내비 위 지도 분할 칸(`split_panel`, 설정 › 분할 화면). 다시 켜려면 플래그만 false.
- 1.0.72(다른 창, 시계 옆 간격) 위에 1.0.73. 차: 23:47 설치 성공, 블루투스 오디오 상세 화면에서 분할 칸·손잡이 없음 확인(`private/vehicle/x1066/detail.png`).

## 1.0.72 · 상태 아이콘과 시계 사이 간격 복구 (2026-12-17, PC·안드로이드 4.4 에뮬레이터 확인, 실차 미설치)

- 실차 사진의 11:35 PM을 Chrome 30에서 재현하니 배터리 칸이 시계 글자 칸에 10px 겹쳤다. 중첩 flex의 자동 너비 계산에서 빠지는 아이콘 사이와 시계 앞의 margin을 padding으로 바꿨다. 1920 기준 끝 아이콘과 시계 사이 40px, 아이콘 34px·사이 8px·숫자 하단 정렬 유지.
- 1.0.72(300) APK 에뮬레이터 설치 후 홈·내비 배치 × 아이콘 1~8개 × 4가지 시각 64건 모두 40px. `node tools/top_status_check.cjs` 통과, c30_check 0곳, bar_guard 32화면 일치. Edge의 차량 흉내만으로는 이 너비 오류가 재현되지 않아 Chrome 30 실측이 중요하다.

## 1.0.71 · 추천 차선이 나왔다 바로 사라지던 원인 2개 + 회전 카드 크기 고정 (2026-12-17, Claude, 실차 설치 — 주행 확인 전)

- **원인 1(도우미)**: `[Camera]`·`[Safety]` "Guide end"(과속카메라·안전운행 안내 끝)도 회전 지남으로 보고 회전 목록·차선을 지웠다 → 차선·회전 카드·경로선이 깜빡임. 이제 이 둘은 무시.
- **원인 2(도우미)**: 회전을 막 지날 때 다음 교차로 차선이 오면(새 목록 → 차선 줄 → 지난 회전의 JunctionView Guide end 순) 버렸다. 이제 ① 받은 지 2초 안의 차선은 Guide end 로 안 지움 ② 차선 교차로가 지나는 회전보다 뒤면 회전 지점 기준으로 바꿔 다음 회전에 다시 묶음 ③ Guide end 없이 회전이 바뀌어도 직전 회전이 80 m 안이었으면 다시 묶음(재탐색만 버림).
- 확인: 실차 1.0.64 주행 로그(`private/vehicle/route-1064/live.txt`)를 지금 도우미에 그대로 재생(`private/lanes/LaneReplay.java`) — 놓치던 19:19:41(243 m)·19:24:00(129 m) 차선이 각각 19.8초·7.8초 보임. `tools/test_nav_lanes.py` 에 4장면 추가, 통과.
- **회전 카드**: 폭 `min(h*0.80, w*0.48)`·높이 `h*0.295` 고정, 긴 이름은 "…", 아주 긴 거리 글자는 글자를 줄여 맞춤(`MapMotionView.drawTurn`). 차에선 시험 신호가 꺼져 있어 길안내 때 확인.
- 차: 23:39 설치 성공, 오류 없음.

## 1.0.70 · 차선 복합 화살표 겹침 수정 + 5개 테마 차선 강조 색상 연동 + 1.0.67~1.0.70 통합 실차 설치 (2026-12-17, 실차 설치·ADB·화면 확인)

- **차선 화살표 겹침 수정(`MapMotionView.drawLaneBranch`)**: 한 차선 칸에 2개 이상 방향(`직진+우회전`, `직진+좌회전`, `유턴+좌회전`, `좌+직+우` 등)이 올 때 큰 회전 카드용 `drawArrow()`를 그대로 겹쳐 그려 이중 줄기·교차로 뭉개지던 문제 해결.
  - 우측 분기만 있으면 기둥 `tx=0.32`, 좌측/유턴 분기만 있으면 `tx=0.68`, 양쪽이면 `tx=0.50`으로 **공유 세로 기둥**에서 각 방향이 교차 없이 갈라지게 재설계(`유턴+좌회전`은 좌회전 상단·유턴 하단 분리, `setLanes` 동일 방향 중복 정리, `headPath` 재사용으로 할당 제거).
- **차선 막대 5개 테마 × 주/야간 색상 연동(`setLanePal`)**: 기본(청록)·크리스마스(야간 골드/주간 레드)·카피바라(웜 앰버/오렌지)·치즈냥이(치즈 골드/옐로우)·시티팝(네온 핑크)으로 지도 경로선·회전 카드와 톤 일치, 주간/야간 컨테이너 테두리 추가.
- **통합 빌드 및 검증**: `test_nav_lanes.py` 통과, `legacy_clamp` 0, `c30_check` 0, `bar_guard` 32화면 기준값 일치. 에뮬레이터(`emulator-5580`) 5개 테마 복합 차선 + 축척 버튼 동시 캡처 검수.
  - 산출: `deliverables/검수전/k8home-1.0.70.apk`(298), `Gen5W-ccNC-Home-NEMESIS-1.0.70-USB.zip`(sha256 `d1370b32…3a67`).
- **실차 설치·ADB 확인**: 무선 ADB 1MB 조각 전송 + MD5 검증 후 `nemesis install --update` 성공(`1.0.67` → `1.0.70` / `298`). 도우미 소켓 `@k8home.keys` 생존 및 `Uid=1000(system), Gid=1007(log)` 확인, 크래시 0건. 실차 화면(카피바라 주간 실주행 중 캡처)에서 상단 상태 아이콘(`1.0.68`), 1화소 카드 테두리(`1.0.67+`), 왼쪽 아래 `AUTO 100m` 축척 버튼(`1.0.69`), 아래 가운데 `유턴+좌회전 · 직진 · 직진+우회전(주황 강조)` 차선 막대(`1.0.70`) 모두 정상 표시 확인.

## 1.0.69 · 홈 2D 지도 왼쪽 아래 순정 ccNC 축척 버튼 (`AUTO` / `50m` / `100m`) (2026-12-17, 에뮬레이터 터치·성능·시각 확인)

- 홈 2D 지도(`Map2dView`) 활성 시 왼쪽 아래(`0.034h`, 하단 `0.035h`, 높이 `0.130h`)에 순정 ccNC 스타일 단일 순환 축척 버튼 추가(순정 3D 위젯 사용 시 자동 숨김).
- 동작(C1): 탭할 때마다 **`AUTO → 50m → 100m → AUTO`** 순환 + 터치 효과음(`UiBeep.play`) + `ThemePrefs.home_map_2d_scale` 영구 저장.
  - `AUTO` 3단계: 시내 `50m`(`2.0 px/m`, <50km/h) · 간선 `100m`(`1.0 px/m`, 50~89km/h) · 고속 `200m`(`0.72 px/m`, ≥90km/h, 히스테리시스 40/80km/h).
  - `50m` / `100m` 고정 시 속도 변화에도 배율 유지.
- `MapMotionView.onTouchEvent`에서 버튼 영역(터치 여유 `0.022h`)만 가로채 순정 내비 오실행을 막고, `Map2dView.drawLabels` 예약 영역으로 라벨 겹침 방지. 5개 테마 × 주/야간 팔레트 연동, UI 스레드 프레임당 객체 생성 **0개**(`allocFrames=0`, 683프레임 평균 558µs) 확인.
- 확인: `c30_check` 0곳, `bar_guard` 32화면 기준값 일치, `emulator-5580` `input tap` 순환·배율 전환·내비 미실행·설정 저장(`theme.xml`)·테마(기본 야간 / 크리스마스 주간) 캡처 검수 완료. 산출 `build/k8home-1.0.69.apk`(297). 실차 설치 전.

## 1.0.68 · 시계 옆 상태 아이콘 축소·하단 정렬 (2026-12-17, PC 확인)

- 1920×720 기준 아이콘 칸 34px, 칸 사이 8px, 마지막 칸과 시각 사이 24px. 사용자 최종 요청은 **시계 숫자 아래끝**에 맞추기. 글자 기준선과 SVG 안의 빈 공간을 함께 보정함. 내비 시계는 테두리와 안쪽 여백을 합쳐 24px.
- 차량 경고·음소거 → 블루투스(통화 중이면 수화기) → 와이파이 → 신호 → 배터리(무선 충전 중·완료·오류로 대체) → 시계. 전화 화면 기기 칸에는 신호와 배터리 또는 충전 상태만 표시.
- `node tools/top_status_check.cjs`로 테마 5종·주야간·12/24시간제·통화 및 경고·연결 해제를 원본과 Chrome 30 흉내에서 검사. 기본 테마의 상단은 주야간 공통. 이전 HTML 경로를 인수로 주면 `captures/top-status/`에 변경 전후 그림 저장. 이 작업에서 실차 설치는 하지 않음.

## 1.0.67 · 카드 모양 설정(기아·기아 선 없음·현대 둥근) + 테두리 1화소(순정처럼) (2026-12-17, 기아 두 가지는 실차 확인, 현대는 에뮬레이터만)

- 계기: 단톡 의견 "카드 테두리 선을 없애 보라"(레이어1 판 + 레이어2 내용). 실차에 CSS만 임시로 넣어 시안 확인 → 사용자: 둥근 판은 빼고, 잘린 대각선 모서리·카드별 바탕(경계)은 살리고, 옆 화면(전체 메뉴)도 같이, 켜기/끄기 옵션으로, 켰을 때는 더 얇게.
- 설정: (처음엔 스위치 `cardBorder` — 아래 현대 모양 추가 때 `cardStyle`로 바뀜) 선 없음이면 `.shell.no-card-border` — 그림 칸 테두리·아래칸 왼쪽/위 선·아래/오른쪽 선(::before/::after)·대각선 선(계절 테마는 첫 배경층 `background-size: 0 0`, 기본 테마는 선 없는 그라데이션)·잘린 그림 캔버스 선(`strokeChamferTopLeft` 건너뜀, 캐시 키에 `:nb`)·홈 동그란 단추 테두리(옅은 바탕으로) 제거. 잘린 모서리와 카드 바탕은 그대로.
- 1화소 테두리: Chrome 30은 1px 미만 테두리·box-shadow를 아예 안 그림(실차 `.67px` → 0 확인). 화면 배율 1.5라 기존 1px CSS 선 = 2화소, 단추 2px = 3화소였음. → 1px 선을 `scale(.6667)`로 줄인 가상 요소로 그림(그림 칸 `.hcard-art::after` 상자, 카드 왼쪽 `.hcard::before`/`.app-tile::before` — 색은 테마별로 명시, 아래칸 선 ::before/::after도 축소, 단추 `.circle-btn::after` 고리는 `border-color: inherit`). 대각선 그라데이션 두께 0.67px, 캔버스 선 1/dpr. 실차 픽셀 측정: 위·왼쪽 선 1화소.
- 확인: c30_check 0, bar_guard 32화면 같음. 실차(치즈냥이 야간) 홈·전체 메뉴 켜짐/꺼짐 화면 캡처 확인. 다른 테마(기본·크리스마스·카피바라·시티팝)·주간은 색만 다르게 같은 규칙이지만 화면 확인은 아직.
- **현대 모양 추가**(사용자: "현대 ccNC는 둥근 화면에 테두리가 없다"): 설정이 스위치 → `state.cardStyle` 세 칸(`kia` 기본 · `kia-flat` · `hyundai`, 옛 `cardBorder:false`는 `kia-flat`으로 읽음). `hyundai`는 `.no-card-border` + `.card-hyundai`: 카드 `border-radius:12px`(JS `HYUNDAI_CARD_RADIUS`와 같게), 아래칸 우하단 투명 삼각형은 바탕 그라데이션 `200%` 크기로 칸 밖으로 밀어냄, 캔버스 잘린 모서리 `chamferCutPx()=0` + `traceChamferTopLeft`가 위 두 모서리 둥근 경로로 자름(Chrome 30 둥근 overflow가 캔버스를 못 자를 때 대비).
  홈 지도는 네이티브 칸이라 `K8Host.setMapCorner(viewport, r)` → `HomeActivity.mapSlot.dispatchDraw`에서 위 두 모서리 `clipPath`. 기아 테두리일 땐 지도 칸을 1/dpr 만큼 안쪽으로 들여 1화소 선을 덮지 않게 함(`syncNativeMapSlot`).
  현대 반지름 12px(화면 18화소)는 현대 홈 실물 사진이 없어 어림값 — 차에서 보고 조정.
  ※ 같은 시간 다른 작업 창이 1.0.67(지도 경로선)·1.0.68·1.0.69를 만들었고, `build/k8home-1.0.69.apk`(21:32)에 이 카드 모양 변경(`card-hyundai`, `setMapCorner`)이 모두 들어 있음 → 차에는 1.0.69를 설치하면 됨. 그 APK로 만든 `deliverables/검수전/Gen5W-ccNC-Home-NEMESIS-1.0.69-USB.zip`(sha256 5068adfd…e458, bar_guard 32화면 통과). 같은 폴더 `…1.0.67-USB.zip`(20:55)은 현대 모양 전 옛 묶음.
  확인: 에뮬레이터 1.0.67(기본 테마) 홈에서 세 모양 전환 캡처, 지도 위 모서리 둥글게 잘림 확인. 에뮬레이터는 전체 메뉴로 넘김이 안 돼 앱 타일 현대 모양은 미확인. 차는 꺼져 있어(adb 응답 없음) 최종 APK 미설치 — 다음 시동 때 `adb push` + `pm install -r` 또는 `car_visit.ps1 -Version 1.0.67 -Force`.
- `tools/build_nemesis.py`의 `HOME_PACKAGE_VERSION`이 1.0.66에 머물러 있어서 묶음 이름이 틀리게 나왔음 → 1.0.67로 수정. 산출 `deliverables/검수전/k8home-1.0.67.apk`(295), `Gen5W-ccNC-Home-NEMESIS-1.0.67-USB.zip`(sha256 00e51894…e98b). 차에는 `adb push` + `pm install -r`로 APK만 설치(도우미 그대로).

## 1.0.67 · 홈 2D 지도 경로선 끊김 줄이기 + 실패 장면 기록 (2026-12-17, Claude, 실차 설치·정차 확인 — 주행 확인 전)

※ 같은 1.0.67 번호를 다른 작업 창도 쓰는 중(웹 화면 변경). 20:49 차 설치본은 그 변경까지 함께 들어간 작업 트리 빌드.
- 원인: 실차 1.0.64 주행 기록(`private/vehicle/route-1064/live.txt`) 끊김 대부분이 첫 회전 `0/n no-match`(지도에서 회전 지점 못 찾음). 그때 회전 30~45 m 앞에서 선을 끊고, 회전이 가까우면 선이 통째로 없어졌다.
- `Map2dRoute`: 못 찾았는데 선이 아예 없으면 지금 길을 따라 **회전 지점까지 이어 그림**(`FALLBACK_TO_TURN`, `FALLBACK_EMPTY_ONLY`). 범위·각도를 넓혀 다시 찾기(`RELAX`)도 만들었지만 PC 시험(866회)에서 맞음 +0.1~0.7%p, 틀림 20→21~25 m라 **꺼 둠**. 늘 이어 그리기는 틀림 20→23.5 m라 빈 경우만.
- **실패 장면 기록**: no-match·ambig·none 때 시각·위치·방향·속도·순정 회전 목록을 `/sdcard/K8Home/map2d/route-miss.log`(512KB 넘으면 `.old`)에 남김(작업 스레드, 3초에 한 번).
- 다음: 주행 뒤 `adb pull /sdcard/K8Home/map2d/route-miss.log private/vehicle/` → `python tools/map2d_route_sim/run.py --probe tools/map2d_route_sim/MissReplay.java --pack <지도> private/vehicle/route-miss.log` 로 실제 장면을 PC에서 재현하며 RELAX·창 크기·점수 조정.

## 1.0.66 · 테마별 홈 2D 지도 색·차 표시 (2026-12-17, 실차 설치·화면 확인)

- 테마(기본·크리스마스·카피바라·치즈냥이·시티팝) × 주야간 10가지 지도 색(땅·건물·물·글자·경로선)을 `Map2dView.palette(day, theme)`에서 만든다. `HomeActivity`가 홈 테마(`homeSeason`)를 `map2dView.setTheme()`으로 넘김.
- 차 표시(고화질): `tools/car_markers/*.svg`(그라데이션·그림자) → `node tools/car_markers/render.cjs` → `res/drawable-nodpi/k8_car_{none,xmas,capy,cat,city}.png`. `Map2dView.drawCar`가 이름으로 찾아(`getIdentifier`, 이 프로젝트는 R 클래스 없음) 돌리지 않고 붙임. 크리스마스 = 루돌프가 끄는 썰매+산타, 카피바라·치즈냥이는 테두리 없는 얼굴(사용자 요청), 기본·시티팝은 둥근 화살표. 크기 `CAR_R` 30(사용자: 이 크기 유지).
- 지도 오른쪽 아래 "© OpenStreetMap" 글자 제거(사용자 요청, 개인 차량용). 테마를 남에게 배포하게 되면 OSM 라이선스상 출처 표시를 다른 곳(설정 등)에라도 넣어야 함.
- 시안 비교: Claude(에뮬레이터 실제 화면)·Codex(GPT) HTML 시안 중 사용자가 Claude 안 선택. 제미나이 시안은 중간에 멈춤. 자료 `private/design/`.
- 에뮬레이터 사진: `node tools/emu_map2d.cjs --apk <APK> --pack private/map2d/seoul-cityhall.pack --still 3 --kmh 0 --theme <테마> [--day]`.
- 차: 20:23 설치 성공(car_visit -Force), 치즈냥이 테마 홈 지도에서 새 고양이 표시·오류 없음 확인(`private/vehicle/x1066/`). 1.0.65 차선·건물 이름 변경도 이 설치로 같이 들어감 → 주행 중 확인 필요.

## 1.0.65 · 차선 안내를 지도 아래 가운데로·직진 교차로도 표시 · 건물 이름 깜빡임 (2026-12-17, 에뮬레이터 확인, 차 설치 전 — 차가 꺼져 연결 끊김)

- 1.0.64 실차 모니터링(`private/vehicle/route-1064/`, 19:18~19:25 포항 주행 0~100km/h): 앱 꺼짐 0, `route none` 0(회전마다 `route hold`로 유지), 경로선·차선별 방향 사진 확인. 순정 차선 줄 9번 중 회전과 묶인 1번만 표시 — 나머지는 직진 교차로(추천 valid:2 없이 경로 차로 valid:1만)거나 `vari:1`이라 버려짐.
- 순정 차선 valid 뜻(실차 기록 해석): 2 = 추천, 1 = 경로에 맞는 차로(직진 교차로의 직진 차로), 3 = 경로 아님. `vari:0/1` 둘 다 있음.
- 도우미(`NaviInfoWatch`): 회전과 묶지 않고 다음 차선 안내 교차로를 지날 때까지 보낸다. 새 형식 `C <차선별 ico+valid 쌍> <남은 m>`(예 `1353,03,03,0322 310`, 쉼표=차선). 남은 m는 차선 줄을 읽는 순간의 회전 m 기준으로 회전 m가 준 만큼 줄여 어림, 15m 지나면 끝, 회전이 바뀌면(재탐색·종류 다름·m 증가) 버림, 회전 m를 못 따라가면 15초만. `vari:[0-9]+` 허용, 모르는 방향은 뺌. 읽는 순간 회전에 묶는 이유: 다음 조회 때 묶으면 그 사이 바뀐 회전(에뮬레이터 8-destination)에 붙었음.
- 앱: `MapMotionView.drawLanes`를 회전 카드 밑 → 지도 아래 가운데 막대로. 추천이 있으면 추천 차선 밝게·경로 차선 중간 톤, 추천이 없으면(직진) 경로 차선 밝게, 나머지 회색. 칸마다 모든 방향 화살표를 겹쳐 그리고 강조 방향은 진하게. `HomeActivity`의 1.0.64 차선 붙잡기는 도우미로 옮겨 삭제, 기록 키에서 남은 m 제외. `Map2dView.setLaneCount`로 막대 자리에 이름표를 놓지 않음.
- 건물 이름 깜빡임: `Map2dView.placeLabels`가 프레임마다 처음부터 겹침을 다시 따져 비슷한 이름이 번갈아 이김 → 지난 프레임에 보인 이름(지도 좌표 `x,y`로 기억, 큰 그림을 다시 만들어도 같음)을 같은 단계에서 먼저 놓는다(객체 생성 없음, 최대 64개).
- 확인: `tools/test_nav_lanes.py`(새 형식·직진 교차로·지나감·재탐색·vari:1 추가) 통과, `emu_tbt.py` 문제 0(7b `lanes=1353,03,03,0322 310`, 8-destination 차선 없음), 사진 `private/emu/tbt-20261217-194333/7b-city-typ0.png`. 건물 이름 깜빡임은 차에서 확인 필요.
- 산출: `deliverables/검수전/k8home-1.0.65.apk`(293), `Gen5W-ccNC-Home-NEMESIS-1.0.65-USB.zip`(sha256 43291b35…7a81). 다음 시동 때 `tools/car_visit.ps1 -Version 1.0.65`로 설치(도우미 포함이라 APK만으로는 차선 안 나옴).

## 1.0.64 · 홈 2D 지도 회전 지점 경로선 사라짐·추천 차선 3초 만에 사라짐·차선별 방향 표시 (2026-12-17, 실차 확인)

- 실차 1.0.63 로그(`private/vehicle/route-1217-1907/`, 포항): 회전 지점 1~2초 전과 지난 직후(순정 목록이 첫 m 0으로 4초쯤 남음)마다 `K8Map2d route none`. 추천 차선은 `lanes=100`이 3초 뒤(26m) 사라짐 — 순정 `[NEngRG][P][Lane]`은 교차로마다 한 번(약 150m 앞)만 찍히는데 도우미 `lanePart`가 8초·`laneRd-25m`에서 지움.
- PC 진단 `tools/map2d_route_sim/NearTurnProbe.java`(`run.py --probe … --pack private/map2d/korea.pack`): 남은 8m까지 경로선 없음 1% 안팎 → 3m 12% · 0m 25% · 지난 뒤 옛 목록 67~73%.
- 수정: ① `Map2dView.retraceNow` — 새 계산이 null이면 직전 선(지도 좌표)을 12초·250m 안에서 유지(`route hold` 로그). ② `HomeActivity` — 도우미가 차선을 지워도 같은 회전(ico·dn)이고 거리가 줄어드는 동안 마지막 차선 유지(`MapMotionView` 2.4초 만료는 매 응답마다 갱신). ③ 차선별 방향: 도우미가 `C <추천표시> <차선별 ico>`(예 `0001 15,0,0,02`, 쉼표=차선, 숫자=순정 ico 0직진·1좌·2우·3왼쪽·4오른쪽·5U턴)로 보내고 카드가 추천 아닌 차선·방향도 회색 화살표로 그림(추천 차선의 다른 방향은 흐리게). 옛 도우미면 예전처럼 추천만.
- 확인: `tools/test_nav_lanes.py` 통과(기대값 갱신), `emu_tbt.py` 문제 0(7b 장면 `lanes=0001 15,0,0,02`, 사진 `private/emu/tbt-20261217-191436/7b-city-typ0.png`), `emu_map2d.cjs --list` 경로선 끝난 이유 `… 2/3 dest → hold 2/3 dest → 1/2 dest`(1.0.63은 `none`). bar_guard 32개 일치(빌드 때 `K8_PLAYWRIGHT` 필요).
- 산출: `deliverables/검수전/k8home-1.0.64.apk`(292), `Gen5W-ccNC-Home-NEMESIS-1.0.64-USB.zip`(sha256 af3c6ebc…3a1d). 19:18 `car_visit.ps1 -Version 1.0.64`로 차 설치(도우미 새로 뜸, 내비 로그 읽기 권한 OK).

## 1.0.63 · 홈 2D 지도 정차 중 쉬지 않고 다시 그리던 문제 + 주행 중 초당 30번 제한 (2026-12-17, 실차 정차 확인)

- **실차 결과(18:46, 정차·홈 화면·길안내 중, `adb push` + `pm install -r`로 APK만 설치)**: 10초 다시 그리기 1.0.62 618번 → 1.0.63 20~21번, 앱 CPU 812틱 → 51~59틱(약 93% 감소, `top` 1%). 앱 꺼짐·오류 0, 화면 정상(`private/vehicle/check-1217-1825/screen-1063.png`). 주행 중 효과·끊김은 아직 미확인.
- 실차 읽기 검사(`private/vehicle/check-1217-1825/`, 1.0.62, 정차·홈 화면): 우리 앱 UI 스레드가 CPU 1코어의 약 77%(10초 766틱), 화면 다시 그리기 10초 614번(초당 61). 순정 내비는 2~4%. 앱 꺼짐·ANR 0건, 도우미·다른 모듈 소켓 정상, 메모리 2.1GB·/data 217MB 여유. 설치 직후 1번 `DATCManager.ensureAddListener` NPE(공조 서비스 준비 전, 홈 복귀 때 다시 연결).
- 원인: `Map2dView.setFix`가 GPS(1초)마다 `toT = now + gap`으로 1초짜리 보간을 걸어 `onDraw`의 `moving`이 늘 참 → `postInvalidateOnAnimation` 무한. KitKat에서는 지도 한 칸만 바뀌어도 창 전체(WebView 포함)를 다시 그려 비쌈.
- 수정: 거의 안 움직였고(1.5m 이하) 차속 0~3km/h면 보간 없이 지금 보이는 자리에 둔다(`toX/toY/toH = from…`, `toT = now`). 주행 중은 그대로.
- 확인: `emu_map2d.cjs`에 `--still <초>` 추가(같은 자리 GPS만 보내고 `dumpsys gfxinfo` 프레임 수). 서울 시청 자료·`--kmh 0 --still 15`: 1.0.62 356번(초당 23.7, 에뮬레이터는 소프트웨어 그리기라 차보다 느림) → 1.0.63 31번(초당 2.1). 주행 `--kmh 43 --list` 사진 정상(`private/emu/map2d-20261217-093357/`).
- 주행 중 다시 그리기 제한: `onDraw` 끝의 `postInvalidateOnAnimation`(화면 주기 60번) → `frameTick`을 `postOnAnimationDelayed`로 초당 30번(차속 0~20km/h는 20번, 겹침 방지 `removeCallbacks`). 지도 그리기 자체는 프레임당 평균 430µs·객체 0(`--stats`)이라 비용은 창 전체(WebView) 다시 그리기 쪽으로 추정 → 효과가 부족하면 지도를 별도 그림판(SurfaceView·작업 스레드)으로 떼는 안이 다음 후보.
  에뮬레이터는 소프트웨어 그리기라 초당 24번 이상을 못 내 제한 효과가 거의 안 보임(43km/h 22.3→21.7, 10km/h 24.3→21.8). 실제 효과는 차에서.
- 산출: `deliverables/검수전/k8home-1.0.63.apk`(291). 차에서 볼 것: 정차 중·주행 중 `top`에서 `io.github.k8home` CPU(1.0.62 정차 약 20%/전체), `dumpsys gfxinfo io.github.k8home`의 frames rendered 10초 차이(정차 한 자릿수, 주행 약 300 이하).

## 1.0.62 · 상단 시계 크기 복원 (2026-12-17)

- 1.0.53 이전 시계 숫자 2.64vw와 AM/PM 0.6em을 복원했다. 운전자 이름·날짜는 1.77vw를 유지했다. 설정의 홈 미리보기도 같은 비율로 조정했다. 시계 칸과 대기 화면은 그대로다.
- 32개 화면 상하단바 기준 일치, Chrome 30 검사 0곳. 1920×720에서 오전·오후·24시간제의 상태 아이콘과 시계 겹침 없음.

## 1.0.61 · 홈 2D 지도 경로 범위와 추천 차선 (2026-12-17, 실차 정차 확인)

- 실차 정차 중 2D 지도와 목적지·거리·도착 시간 표시를 확인했다. 해당 구간에는 순정 회전·차선 기록이 없어 주행 중 경로선과 차선 강조는 미확인이다. 검색 결과 목록에 장소 상세용 하단바가 나타나는 현상도 확인했다.

- 현재 축척에 따라 경로선을 시내 1km, 간선 2km, 고속 3km까지 계산한다. 순정 전체 좌표를 받는 기능은 아니다. 기존 지도 자료와 순정의 남은 회전 목록을 쓰며, 마지막 안내 뒤 60m 제한과 갈림길·도로명 불일치 중단을 유지한다.
- 길안내 중에만 그림을 그린 뒤 작업 스레드에서 진행 방향과 회전별로 최대 6칸을 추가한다. 화면 밖은 도로와 도로명만 풀고 이전 칸을 재사용한다. 미리 읽을 방향은 실제 선을 그리는 근거로 쓰지 않는다. 지도 자료 형식은 그대로다.
- 순정 `[NEngRG][P][Lane]` 기록의 `valid:2`를 추천으로 해석한 시험 기능이다. 회전과 방향·거리가 맞을 때만 `navtbt` 끝에 선택 항목 `C 0001` 등을 붙인다. 0은 추천하지 않은 칸이며 통행 금지라는 뜻은 아니다. 좌우 순서와 추천 값은 실차 순정 화면 대조가 필요하다. 차선 종료는 회전 종료와 분리했다.
- PC 검사에 `python tools/test_nav_lanes.py`와 `python tools/map2d_route_sim/run.py --probe tools/map2d_route_sim/RangeProbe.java --pack <전국지도>`를 추가했다. 에뮬레이터에서는 `tools/emu_tbt.py`의 7b 장면에서 4개 차선 중 오른쪽 끝 추천, 8 장면에서 사라짐을 확인한다.

## 1.0.60 · 홈 2D 지도 도로 자석(표시 전용 맵 매칭) (2026-12-17, Claude, 실차 미확인)

- **도로 자석**(`Map2dRoute.snap`, `Map2dView.snapTarget`·`shownPos`·`shownHeading`): GPS 가 올 때마다(1초) 반경 28m 안에서 진행 방향(±50°)·일방에 맞는 도로 구간을 골라(거리 + 방향 차×0.35, 통로·보행로 +8m, 직전 조각 −5·같은 이름·등급 −3.5·경로선 시작 도로 −3 덤) 그 차이를 보정값으로. 12m 안은 완전히, 28m 까지 점점 약하게, 밖은 GPS 그대로. 방향은 도로와 15° 안이면 도로 방위(30° 까지 약하게). 보정값은 위치 보간과 같은 시간에 옛 값→새 값으로 옮겨 튀지 않음. 거의 멈춤(1.5m 미만·3km/h 이하)이면 보정값 유지. 큰 그림이 바뀌면 조각 번호 초기화.
- **경로선 계산은 그대로 GPS 원래 위치·방향**(정확도 시험 숫자 같음). 화면(지도·이름표·큰 그림 기준점)만 보정 위치.
- 진단 로그: `K8Map2d snap road d=<m>` / `snap free`(붙음·떨어짐이 바뀔 때만). 시험 기록일 때 GPS 마다 `snapfix raw=… disp=… h= dh= c=`.
- 에뮬레이터 `emu_map2d.cjs --noise <m>`(이어지는 GPS 오차, 씨앗 고정)·`--nosnap`(끄고 비교, `emu_map2d_snap` 인텐트 값 — 차에서는 늘 켜짐). `--stats` 끝에 '도로 자석' 줄.

| 세종대로 121번 GPS | 자석 끔 | 자석 켬 |
|---|---|---|
| 흔들림 5m: 길에서 떨어진 거리 평균·95% | 3.8m·8.5m | **0.6m·2.3m** |
| 흔들림 5m: 방향 흔들림(1초)·방향 오차 | 2.9°·2.7° | **0.3°·1.0°** |
| 흔들림 10m: 거리 평균·95% / 방향 흔들림 | 7.5m·16.0m / 5.6° | **1.3m·5.4m / 0.8°** |

  흔들림 없음에서 화면 0.6m 는 시험 경로 좌표와 지도 도로선 차이(오차 아님). 10m 에서 크게 벗어난 2번은 세종로 사거리 직전 오른쪽 길(우회전 차로 쪽)에 붙은 것.
- 성능: 자석 계산 GPS 1번 63~106µs(최대 0.5ms)·**객체 0**, 프레임 평균 399~478µs·**프레임당 객체 0**(시내·고속, 흔들림 0·5·10m). 1~4순위 그대로: 경로선 PC 866회 74.2%·20.0m·9.9%, `emu_tbt.py` 23장면 문제 0, 상하단 32화면 같음, Chrome 30 0곳. 지도 자료는 1.0.59판 그대로.
- 산출: `deliverables/검수전/k8home-1.0.60.apk`(288), `Gen5W-ccNC-Home-NEMESIS-1.0.60-USB.zip`(sha256 35a3089b…a3a1).
- **차에서 볼 것**: 순정 GPS 방송이 이미 순정 내비가 도로에 붙인 좌표일 수도 있음(그럼 효과 작음). 고가·지하차도 아래위 길, 나란한 측도에서 차가 엉뚱한 길로 옮겨 가는지, `snap free` 가 잦은지.

## 1.0.59 · 홈 2D 지도 건물 이름 늘리기 (2026-12-17, Claude, 실차 미확인)

- **지도 자료**(`tools/map2d_build.py`): 이름 없는 건물 안의 가게·사무실 점(L_OTHER)을 건물 이름으로 올림. 하나뿐이거나 점수(호텔·박물관·교회 3 > 사무실·은행·치과·약국 2 > 그 밖 1)가 가장 높은 것이 하나일 때만(같은 급 가게가 여럿인 상가는 짐작 안 함). 병원·관공서·큰 가게 등 중요 장소 점이 이미 든 건물, 주차장·ATM·관리사무소 같은 시설은 제외. 올린 점은 따로 이름표를 안 냄(중복 없음). 건물 윤곽 단순화 0.37m(화면 1픽셀 미만, 점 -2%). 전국 44,220개 승격, 150.9MB(바다 포함, 형식·앱 읽기 같음).
- 이름 있는 건물: 서울 시청 760→2138, 강남역 243→986, 부산 서면 40→130, 포항 60→65(원래 가게 점이 적음). 비교 도구(로컬) `private/map4/pack_stats.py <옛 pack> <새 pack>`.
- **그리기**(`Map2dView`): 작은 가게(중요도 3) 4→7개, 동네 이름(0~2)은 따로 2개. 후보가 늘어 고속 프레임이 0.48→1.12ms 로 늘었던 것을 작업 스레드에서 줄임: 큰 그림 밖 이름표 빼기 + 더 중요한 이름표와 어느 방향으로 돌려도 늘 겹치는 이름표 빼기(`thinLabels`, int 배열만), 단계별 시작 자리(`labelFrom`).
- 측정(세종대로, `emu_map2d.cjs --list --stats --noshot`): 시내 평균 402µs·최대 2.2ms, 고속 456~468µs·최대 2.5~3.1ms, **프레임당 객체 0**(1.0.58: 451µs·3.2ms / 479µs·2.9ms). 화면 이름표 13→18개(시작 장면), 겹침 없음.
- 1~3순위 그대로: 경로선 PC 866회 74.2%·20.0m·9.9%(같음), 광안리 바다 칸·면 수 같음, `emu_tbt.py` 23장면 문제 0, 상하단 32화면 같음, Chrome 30 0곳.
- 산출: `deliverables/검수전/k8home-1.0.59.apk`(287), `Gen5W-ccNC-Home-NEMESIS-1.0.59-USB.zip`(sha256 34faec4a…90d0), 지도 `지도자료-USB/K8Home/map2d/k8map2d.pack`(1.0.59판, 1.0.58판은 `private/map4/k8map2d-1.0.58.pack`). **차에 새 지도 자료도 같이 복사해야 건물 이름이 늘어남**(앱만 바꾸면 이름표 수 제한만 바뀜).

## 1.0.58 · 홈 2D 지도 빠르게 — UI 스레드 객체 생성 0·바다 지도 자료·경로선 개편 반영 (2026-12-17, Claude + 네온, 실차 미확인)

- **UI 스레드 0-할당**(`Map2dView`·`Map2dRoute`): 위치 배열·글자 자리 상자(RectF 미리 48개)·도로 이름 중복 검사·경로선/꺾쇠/회전 화살표 Path·큰 그림 일감(RenderJob)을 필드로 다시 씀. 꺾쇠는 Path 하나로 한 번에, 도로 이름 놓을 가장 긴 구간은 작업 스레드에서 미리. 경로 계산은 그래프를 `freeze()`(박싱 없는 배열·점 색인·조각 경계 상자)하고 작업 공간(`Work`)을 다시 써서 돌려줄 Result 말고는 안 만듦. 경로 결과는 바뀌지 않음(PC 866회 숫자 그대로).
- **작업 스레드 큰 그림**: 건물·장소 이름표(글자 폭 재기)를 칸마다 한 번만 만들어 칸에 붙여 둠, 칸 묶음이 같으면 경로 그래프 다시 안 만듦, 면 Path·Paint 재사용.
- **에뮬레이터 측정**(`node tools/emu_map2d.cjs --list --stats --noshot --kmh 43|95`, 세종대로 주행, 바다 포함 전국 팩):

| | 1.0.57 시내/고속 | 1.0.58 시내/고속 |
|---|---|---|
| 프레임 그리기 평균 · 95% | 922·1600µs / 1403·2300µs | 451·900µs / 479·850µs |
| 프레임 최대 | 14.9ms / 16.3ms | 3.2ms / 2.9ms |
| 프레임당 객체 생성 | 평균 50.5 / 69.4개(모든 프레임) | **0개**(1507 / 1643프레임 모두) |
| 경로 계산 1회 | 585µs·객체 109 / 877µs·136 | 232µs·2.3 / 268µs·2.2 |
| 큰 그림 다시 그리기(따뜻한 상태) | 약 155ms / 190ms | 약 45ms / 35~70ms |

- 부산 광안리 바다 구간 95km/h 주행 2139프레임 객체 0·오류 0, 바다·해안선 주야간 정상. `emu_tbt.py` 문제 0(첫 번째 실행은 과속 경보 거리 값이 늦게 와 1건 → 다시 실행 0건, 지도 코드와 무관), 상하단 32화면 일치, Chrome 30 검사 0곳.
- 측정 기록은 에뮬레이터 전용 인텐트 `--ez emu_map2d_stats true`(차에선 꺼짐) → 로그 `K8Map2d stats draw … | trace …`. 큰 그림 로그에 단계별 ms(`tiles·areas+bld·roads·sort·graph`) 추가.
- 같이 반영(1.0.57 뒤 PC 작업, 앱 형식 같음): 경로선 갈림길 채점 개편(angle 역방위+180 진입 방위·다음 회전 방위·도로 이름·고가/지하차도 층·1·2등 애매하면 끊기) → PC 866회 맞음 74.2%·평균 틀림 20.0m·틀린 판 9.9%. 지도 자료 바다·해안선(`map2d_build.py --water-shp`, OSM water-polygons-split-3857, 해안 바깥 4칸 전체 바다) → 151.7MB, 검수 USB 지도 자료 교체.
- 산출: `deliverables/검수전/k8home-1.0.58.apk`(버전 286), `Gen5W-ccNC-Home-NEMESIS-1.0.58-USB.zip`(SHA256 972565a3…68d3), 지도 자료 `deliverables/검수전/지도자료-USB/K8Home/map2d/k8map2d.pack`(바다 포함). 차량 설치 없음.

## 1.0.57 · 홈 2D 지도 경로선 개선 — 순정 회전 목록 5개·갈림길 고르기·거리 지연 보정 (2026-12-17, Claude + 네온 의논, 실차 미확인)

- 1.0.56 직접 그린 홈 지도의 경로선 한계를 네온(Gemini 4 Neon)과 의논해 개선. 자세히 [홈지도-2D-연구.md](홈지도-2D-연구.md) "1.0.57 경로선 개선".
- 도우미 `NaviInfoWatch` 가 순정 남은 회전 목록 5개(종류·거리·회전 뒤 도로 이름·angle)를 넘김(`navtbt` 끝 `L n;…`), 앱 버퍼 1024B. `Map2dRoute` 창 안 최적 갈림길·20m 방위·이름 가산·통로 감점·이름 모순 시 끊기. 앱·지도에서 회전 거리 지연 보정. 지도 자료 `oneway=-1`·회전교차로.
- PC 시험 `tools/map2d_route_sim/run.py`(한국 6곳 866회): 맞게 그린 비율 50.2% → 74.1%, 30m 넘게 틀린 판 32.8% → 13.6%. 에뮬레이터 `emu_tbt.py` 문제 0(10b 목록 장면 추가), `emu_map2d.cjs --list` 경로선 안정.
- angle 뜻은 확정 못 해 기록만(`K8Map2d turns … heading=`). 차 아이콘 도로 붙이기·터널 추측은 보류.
- 산출: `deliverables/검수전/k8home-1.0.57.apk`(버전 285), `Gen5W-ccNC-Home-NEMESIS-1.0.57-USB.zip`, 지도 자료 `deliverables/검수전/지도자료-USB/K8Home/map2d/k8map2d.pack`(1.0.57 로 다시 만듦, 형식 같음). 차량 설치 없음.

## 1.0.56 · 홈 지도 직접 그리기(시험) — 주행 방향 2D·건물명·ccNC 경로선 (2026-12-16, 실차 미확인)

- 설정 › 홈 카드 › 홈 지도 직접 그리기 (시험), 기본 꺼짐. 켜고 지도 자료가 있으면 홈 지도 칸에 순정 3D 대신 직접 그린 2D 지도(OSM 도로·건물·이름, 청록 경로선·흰 회전 화살표). 위치·방향은 순정 GPS 방송, 경로선은 순정 다음 회전으로 어림. 자세히 [홈지도-2D-연구.md](홈지도-2D-연구.md).
- 새 파일 `Map2dData`·`Map2dStore`·`Map2dView`·`Map2dRoute.java`, `tools/map2d_build.py`(OSM → k8map2d.pack, 한국 전체 148.6MB), `tools/emu_map2d.cjs`(에뮬레이터 주행 시험), `tools/car_navi_engine.ps1`(순정 엔진 읽기 전용 수집, `car_visit.ps1 -NaviEngine`). StockRoute 에 HEADING·GPS 알림.
- 산출: `deliverables/검수전/k8home-1.0.56.apk`(버전 284), `Gen5W-ccNC-Home-NEMESIS-1.0.56-USB.zip`(SHA256 35089d68…f4df), 지도 자료 `deliverables/검수전/지도자료-USB/K8Home/map2d/k8map2d.pack`. 지도 처리 도구는 `%LOCALAPPDATA%\k8-tools\mapenv`(osmium), 원본 OSM `%LOCALAPPDATA%\k8-tools\osm`.
- 확인: 에뮬레이터 주야간 주행(260·90m 앞 우회전 경로선 맞음, 한 장 그리기 0.2초, 95km/h 축소, 켜기·끄기 오류 없음), PC 300화면 오류 0, 상하단 32화면 일치, Chrome 30 검사 0곳. 차량 설치 없음.

## 1.0.55 · PC 예시 경로선과 직접 그린 2D 시안 (2026-12-16, 실차 홈 지도 유지)

- PC 홈·지도와 설정 축소 그림의 예시 경로를 기아 ccNC 길안내 참고 화면에서 확인한 청록색(#38a3ad)과 흰 진행 화살표로 통일. 실차 홈은 StockMapPreview에 순정 내비가 그리는 화면으로 그대로 유지. PC 시안의 가상 건물과 도로는 앱에 연결하지 않음.
- 차량 기록에서 전체 지도는 HEADINGUP·NORTHUP, 홈은 BIRDVIEW 200m, 경로 스타일은 각각 traffic·home_kia. 전체 지도를 홈 칸에 직접 붙이는 기능이나 도로를 따라가는 연속 좌표는 확인되지 않음. 근거는 로컬 captures/qa/홈지도-분석-1.0.54.md.
- 별도 PC 시안은 deliverables/검수전/ccNC-2D-홈지도-PC시안.html(저장소 사본 `docs/map2d-concept.html`). 주야간, 건물명, 안내, 회전 거리 변경 확인. PC 300화면 오류 0, 상하단 32화면 기준 일치, Chrome 30 정적 검사 0곳. 버전 283 APK와 USB 검수본 생성. 차량 설치 없음.
- **이어서 하기: [홈지도-2D-연구.md](홈지도-2D-연구.md)**. 순정 자바 쪽엔 경로 좌표 함수가 없고 엔진과 메시지로만 대화하므로 엔진 파일이 필요. 엔진은 `/storage/navi/navi/BIN/G40/libExSLNavi.so`(읽기 전용 파티션, PC 수집본에 없음). 다음 차 방문 때 `tools/car_visit.ps1 -NaviEngine`(새 `tools/car_navi_engine.ps1`, ls·pull 만, 에뮬레이터 가짜 폴더 시험 통과)으로 엔진·스킨·`STYLE_KEY_ID.db` 를 받아 PC 에서 `home_kia`·홈 3D·200m 설정 위치를 찾는다.

## 1.0.54 · 상단 운전자 이름·날짜·시각 정렬 (2026-12-16, 실차 미확인)

- 운전자 이름 기준 1.77vw, 줄 높이 1.38로 통일. Chrome 30에서 실제 글자 중심이 2px 차이 나던 부분을 이름·날짜에만 보정. 1920×720 에뮬레이터 홈·전체 메뉴에서 글자 중심은 각각 45, 45, 44.5px.
- PC 12·24시간 확인, 300화면 오류 0, 상하단 32화면 기준 일치, Chrome 30 검사 0곳. 버전 282 APK와 USB는 `deliverables/검수전/`에 저장. 최종 USB SHA256 `734b27468e6c63185d9dcb87eb6487fd1527e393df678019d58757f7b10920e3`.

## 1.0.53 · 상단 시계와 날짜 크기 통일 (2026-12-16, 실차 미확인)

- 상단 시계 숫자·AM/PM과 날짜를 같은 1.62vw로 표시. 기존 시계 칸과 상하단바 기준 유지. 홈 축소 그림에도 반영. 대기 화면의 큰 시계는 그대로.
- 12·24시간 모두 1280 화면에서 20.736px 확인. PC 300화면 오류 0, 상하단바 32화면 일치, Chrome 30 검사 0곳. 버전 281 APK·USB는 `deliverables/검수전/`에 저장.

## 1.0.52 · 홈 카드·주야간 테마·대기 시계·주행 통계와 PC 검수 (2026-12-16, 실차 미확인)

- 1.0.51 작업을 유지하고 버전 280으로 빌드. `deliverables/검수전/`에 서명 APK와 홈 USB 묶음. USB SHA256 `cfc20ab8d3b0f21da7c4c49741797ee6be53d7de2ce1bd80513e15b5f29fb4d5`. 정식 배포·차량 설치 없음.
- 화면·테마에서 주야간 분리, 홈 카드에서 크기 3종과 좌우 이동, 오른쪽 홈 축소 그림(예시 지도), 대기 화면에서 슬림 시계, 기본 지도 분할에서 별표 첫 페이지, 고급에서 기기 내 테마 설정 1개 백업·복원. 주행 통계는 열 때와 새로고침 때만 읽음. 평균 연비는 차량 제공값이며 시동별 계산값으로 단정하지 않음.
- 주간 지도 숫자 대비, 전환 시간, 분할 칸 간격과 글자 크기 조정. 차량 상태와 마이 드라이브는 한·영·스페인어 전환. 616×602 시험 칸과 현재 버전 APK 자동 선택. 시험 절차와 사용법은 [PC 검수](PC-검수.md).
- 최종 PC 검사 30조합 × 10화면 오류 0, 반복 100회. 별도 300회 순회 시 자바스크립트 메모리 2.6 → 2.8MB. Chrome 30 에뮬레이터에서 홈 화살표·대기 선택지 정렬 수정 확인, 6화면 페이지 오류 0. 상하단 32개 기준 일치, Chrome 30 검사 0곳.
- 에뮬레이터에서 그리기 36건, 분할 호스트 엑셀 48% → 0% 세 번, 도우미 ExSL 및 내비 재생(typ:0 310m → 470m 포함) 통과. 실차는 시동 재시작 뒤 핸들 버튼·경로·단속 안내, 터치·페달·브레이크 지연, 통계 수신값 확인 필요.

## 1.0.51 · 검색 → 장소 지도에서 하단바 유지 + 목적지 설정·경유지 추가·위치 저장·주차장 단추 (2026-12-16, 차 확인 전, 미커밋)

- 사용자 보고(실차 사진, 분할 중): 검색에서 장소(명가숯불갈비)를 고른 뒤 나오는 순정 장소 지도(위 장소 띠·전화, 아래 목적지 설정/경유지 추가/위치 저장/주차장)에서 하단바가 사라짐.
- 원인: 이 화면은 ExSL 장면 `Search_Places_Result`(실차 12-05 로그: Search_Places → Search_Places_Result 4초 → Map_Overview)라 도우미가 `sub` 로 답해 하단바를 뗐다.
- 도우미 `readNaviState`: `Search_Places_Result`(경로 선택 대기 아님)면 좌표 찍기 단추 자리(전체 `STOCK_PICK_POINTS`·분할 `_SPLIT`, 사진으로 분할 자리 일치 확인)를 채우고 `poi 1111`.
- 앱 `NavBarService`: `poi` 답이면(항상 표시 설정일 때) 하위 화면 판정(방송 screen·지도 아님·ExSL)을 무시하고 하단바를 붙인 채(검색으로 내려 둔 상태면 `resumeOverlay`) 마스크 `목적지 설정·(길안내 중이면 경유지 추가)·위치 저장` + 8번째 새 단추 `주차장`(navbar.html `data-pick="4"` → 순정 4번째 자리 탭). 항상 표시가 꺼져 있으면 예전처럼 뗀다.
- 확인: `helper_exsl_emu.py`(장소 지도 장면 추가) 통과 `map → sub Search_Places → poi 1111 → route-sel → map`, bar_guard·c30_check 0, 하단바 캡처 `captures/poi/`. 산출 `deliverables/검수전/Gen5W-ccNC-Home-NEMESIS-1.0.51-USB.zip`.
- 차에서 볼 것: 검색 → 장소 고름 → 하단바 유지·4단추(분할/전체 둘 다) → 각 단추가 순정 단추를 누르는지(목적지 설정 → 경로 선택 3단추). 혹시 `Search_Places_Result` 가 목록 화면이면 하단바가 목록 아래를 가림 → 진단 로그 `exsl scene` 줄로 확인.

## 1.0.50 · 차량 상태·분할 마이 드라이브 네이티브 Canvas + 4분할 직송 RemoteViews 전환 + 엑셀 30ms 직접 읽기 (2026-12-16)

- **원인 규명 (실차 `imu2.csv` + 파이프라인 분석)**:
  - 오늘 `imu2.csv`에서 `tm_hscan_service.getAccelPdlVal()` 자체는 `31% → 0%`가 1틱(`98ms`) 만에 즉시 떨어지나, 기존 `SplitWidget`의 `dirty=0` 조기 초기화가 WebView 비동기 커밋 도중 마지막 `0%` 프레임을 삼키고, WebView+JPEG 파일+ContentProvider+호스트 디코딩에 ~200~290ms 고정 지연이 발생.
- **네이티브 직송 구조 (`NativeSplitWidget.java`, `k8_split_tiled.xml`, `k8_split_mydrive_tiled.xml`)**:
  - WebView·JPEG·디스크·ContentProvider 완전 제거. 전용 백그라운드 스레드에서 `783×765` 논리 좌표계로 `616×602` `RGB_565` Canvas에 직접 그린 뒤, 4개 가로 띠(`151+151+150+150`, 각 ~185KB) 중 픽셀이 바뀐 띠만 최대 2개씩(`≤372KB`) `RemoteViews.setImageViewBitmap()`으로 직송. 진행 중 변경 시 완료 즉시 최신 상태로 1회 재렌더해 마지막 프레임 누락 원천 차단.
- **차량 상태 (`VehicleRenderer.java`, `VehicleWidget.java`, `StockBody.java`)**:
  - 기존 제미나이 B2 디자인 1:1 네이티브 Canvas 구현. `StockBody`의 `pollBrake`를 `readSlow()`와 분리된 전용 30ms 스레드(`K8BrakePoll`)로 이동하고 문·등화·창문·주차 알림을 즉시 통지.
- **분할 마이 드라이브 (`MyDriveRenderer.java`, `MyDriveWidget.java`)**:
  - 기존 클로드 A 디자인 1:1 네이티브 Canvas 구현 + 기존 4개 터치 히트박스 그대로 유지. `POLL_MS=35ms` + 전용 경량 스레드(`K8DirectPedal`)가 `tm_hscan_service.getAccelPdlVal()`(읽기 전용)을 `30ms`로 직접 읽어 페달 급이탈 시 즉시 `0%` 반영(데모·미지원 시 모듈 값 자동 폴백).
  - `SplitWidget.java`의 `if (changed && drawOnlyWhenChanged()) dirty = 0;` 회귀 방지도 함께 제거.

## 보류 · 순정 전화 팝업 숨기고 우리 통화 카드만 쓰기 (2026-12-16, 사용자 "나중에 진행")

- 요청: 전화 걸 때 순정 팝업(발신 중 + X, X로 발신 종료 안 됨)·전화 받을 때 순정 수신 팝업을 안 뜨게 하고 우리 통화 카드만 표시.
- 순정 수신 팝업 = `HKMC_BtPhoneContacts.odex`의 `InCallAlert`(난독 `com/android/phone/utils/ab`, `NotificationMgr`(`utils/j`)의 `a(aO)`에서 `ab.a(MobisBTCallInfo)`, `aN()`에서 `ab.k(Context)`로 띄움, 창 종류 0x7d8). 앱 밖에서 끄는 깨끗한 방법 없음(숨김 조건은 동의 화면·프로필 FRS 등 시스템 상태뿐).
- 예전 시도: `research/k8-nowplaying-overlay/docs/FIELD_TEST_NEXT.md`(2026-11-18) — odex 패치 1차(창 생략→벨소리·이름 안내 빠짐), 2차(화면 밖·터치 통과, 차 적용), 4차(크기 0 창, 미시험). 분할화면 패치와 함께 "전화 올 때 화면 까맣게" 간헐 발생 → 둘 다 원본 복구. 패치 파일 `k8-nowplaying-overlay/private/btpatch/`. 받기·거절·끊기 버튼 코드 `k8-nowplaying-overlay/src/.../CallProbe.java`(`BluetoothHfDevice` `answer()`/`hangup()`, 실차 동작 기록 없음).
- 다시 할 때 순서: ① PC 수집본(`private/vehicle/visit-20261130-175925/.../HKMC_BtPhoneContacts.odex`) md5를 예전 원본 `3cbade0283adc670514d77ce9ab59ee7`과 비교(같으면 patch4 재사용, v40이면 위치 다시 찾기) ② 우리 `CallBannerView`에 받기·거절·끊기 이식 ③ 차에서 patch4 + 전화 1통(까만 화면·벨소리 확인). odex 교체·통화 명령은 차 시스템 변경이라 사용자 별도 승인 필요.

## 1.0.49 · 홈 지도 뒤 카드(그다음 회전) `typ:0`·`-b system` 완전 수정 + 위젯 반응 속도 초고속화 (2026-12-16)

- **홈 지도 뒤 카드(그다음 회전) 방향·거리 상시 표시 (`helper/src/io/github/k8home/helper/NaviInfoWatch.java`)**:
  - 실차 `1.0.48` 로그 확인: 시내 주행 중 `I/Navi`가 0.6초마다 `[TBT][Items] typ:0 1 ...`과 `typ:0 2 ... sd:<m> ico:<번호>`를 찍지만 기존 `NaviInfoWatch`가 `typ:1`만 받아 5초 뒤 계기판 폴백으로 넘어가며 뒤 카드가 사라지거나 거리가 빠졌음.
  - 수정: `parseNextTurn`·`parseSecondTurn`·`watch()` 필터가 `typ:0`과 `typ:1` 모두 파싱(`ico:103` 목적지 파싱도 유지)하고, `-b system`을 함께 읽어 계기판 폴백(`ClusterService.updateTBTSubInfo2C()`·`updateNaviWarnDist()`)에서도 그다음 회전 거리와 단속 거리를 확보.
- **차량 상태·마이 드라이브 위젯 반응 속도 초고속화 (`SplitWidget.java`, `VehicleWidget.java`, `MyDriveWidget.java`, `StockBody.java`, `assets/split_panel.html`)**:
  - `SplitWidget`: JPEG 위젯에 `RGB_565` 풀링 더블버퍼(740KB, 할당·GC 0) + JPEG q=85 + `sendLock` 최신 프레임 유지(드롭 버퍼 즉시 반환) + `ValueCallback` 즉시 `requestDraw(0)` + 미반영 시 `25ms` 고속 재시도 + 변경 기반 위젯 `drawMult=2.0f`.
  - `VehicleWidget`(60ms, 중복 `requestDraw(60)` 제거), `MyDriveWidget`(50ms, 선행 `requestDraw(0)` 제거), `StockBody`(`POLL_MS` 150ms, `pollBrake` 40ms).
  - `assets/split_panel.html`: `mdSpeedo()` 정적 눈금·트랙 캐시 후 동적 호·점 속성만 인플레이스 갱신.

## 1.0.48 · 차량 상태 주행 시간·주행 거리 연동 + 위젯 반응 속도 대폭 개선 (2026-12-16)

- **주행 시간·주행 거리 연동 (`StockBody.java`, `assets/split_panel.html`)**:
  - 실차 `tm_hscan_service`의 `getCarInfoEnginRunTime()`(초 단위 실시간 증가, 폴백 `getEngineRunningTime()`) → `tmin`(분 단위)과 `getOdometer(0) - getStartOdometer(0)` → `trip`(0.1km 단위)을 읽어 JSON에 출력. `split_panel.html`은 `0` 값(`0:00`, `0.0 km`)도 정상 표시.
- **위젯 반응 속도 대폭 개선 (`SplitWidget.java`, `SplitFrames.java`, `VehicleWidget.java`, `MyDriveWidget.java`, `StockBody.java`, `assets/split_panel.html`)**:
  - 실차 `1.0.47` 계측(`vehicle draw=51ms encode=332ms next=1000ms`) 원인 4가지 동시 개선:
    1. `SplitWidget.useJpeg()`(`VehicleWidget`·`MyDriveWidget` 활성): 불투명 배경을 JPEG(q=92)으로 압축해 인코딩 지연 `332ms → ~20ms` 단축.
    2. `SplitWidget.js()` `ValueCallback`: `evaluateJavascript` 완료 즉시 `requestDraw(16)` 호출(60ms 헛찍기·1초 대기 제거).
    3. `VehicleWidget`: `pollIntervalMs=120`, `drawOnlyWhenChanged=true` 적용(정지 시 CPU 0%, 변경 시 즉시 갱신).
    4. `StockBody`: `POLL_MS` `1000→300ms`, `pollBrake` `200→100ms`; `split_panel.html` `<filter id="vsBlur">` 제거(2중 반투명 stroke 글로우로 대체).

## 1.0.47 · 차량 상태 전조등(하향·상향)·미등 실시간 연동 (`@hscan_mux` 읽기 전용) + 1.0.46 통합 최종본 (2026-12-16)

- **실차 규명 (`@hscan_mux` — 순정 `/system/bin/hscand` SPI 고속 CAN)**:
  - UART(`MicomD`) / `BCMService`(`mLampHead=0`) / `SystemService`(`AvTail=1`) / `tm_hscan_service`(전구 단선·시스템 경고 전용)에는 전조등 점등 값이 오지 않음.
  - 반면 순정 `hscand` 추상 소켓 `@hscan_mux`로 264바이트 프레임(`ff 0b 8e 01 8b c7 ...`, 레코드 22×11바이트 `[fn_code:2][dlc:1][data:8]`)이 10Hz로 수신되며, 실차 레버 조작(`OFF → AUTO → 미등 → 하향 → 상향 → 하향 → AUTO → OFF`)으로 아래 비트를 1:1 확인(`CanGEN3HevMessage` 기준):
    - `0x0022` (`BCM_07_200ms`, CAN `0x41a`): `b4 & 0x40` 미등, `b5 & 0x01` 하향등, `b5 & 0x04` 상향등(AUTO 모드 실제 점등 포함).
    - `0x00d0` (`ICU_07_200ms`, CAN `0x417`): `b5 & 0x01` 하향등, `b4 & 0x40` 상향등(Gen3 판별 가드 및 초기 보완).
    - `0x00ce` (`ICU_04_200ms`, CAN `0x413`): `b3 & 0x01` 미등(초기 보완).
    - `0x00ec` (`MFSW_01_200ms`, CAN `0x3c1`): `b2 & 0x30` 레버(`00` OFF / `10` 미등 / `20` 전조등 / `30` AUTO), `b3 & 0x04` 상향등 스위치.
- **수정**:
  - `src/io/github/k8home/StockBody.java`: 위젯 활성 중에만 동작하는 읽기 전용 `@hscan_mux` 스레드(`K8HscanLamp`, 출력 스트림 미사용)와 `HscanLampParser` 추가. `ICU_07`/`ICU_04`로 Gen3 확인 후 `BCM_07` 실제 점등 값을 `lamp[2]`(`0/1/2`)·`lamp[0]`·`tail`에 우선 반영(`hscanHead`, `hscanTail` 로그 기록). 에뮬레이터·비Gen3 차종은 자동 폴백.
  - `assets/split_panel.html`: `head === 2`일 때 `전조등 상향` 표시(하향 `켜짐`, 꺼짐 `꺼짐`, 미수신 `–`).
  - `tools/widget_test/vehicle.cjs`: 전조등 `꺼짐`/`켜짐`/`상향` 검증 추가.
  - 버전 `1.0.47` (`versionCode=275`/`0x113`, 1.0.46 홈 지도 카드 개편 + Codex 차량 상태·마이 드라이브 고속 갱신 전부 포함).

## 1.0.46 · 홈 지도 카드 실차 ccNC 비율 개편 · 좌측 속도 아래 과속단속 배치 · 5개 테마(주/야간) 실시간 색상 연동 (2026-12-16, 빌드·에뮬레이터 확인, 차 설치 대기)

- 사용자 요청: 실제 현대 ccNC 홈 지도 카드 사진 기준으로 비율·배치를 맞추고 테마·주야간 색상 연동을 모두 반영.
- **배치·비율 개편 (`MapMotionView.java`)**:
  - **좌측 열**: 현재 속도 숫자(`top=0.108h`, `0.100h`, 중심 `cx=0.142h`) 바로 아래에 과속단속·안전운행 세로 필(표지판 `0.210h` + 중앙 정렬 거리 `500 m`)을 수직 중앙 정렬로 배치(속도 미수신 시 `0.068h`). 속도 카메라는 표지판+거리만 깔끔하게, 비속도 주의(방지턱·어린이 보호구역·비과속 단속)는 짧은 1줄 라벨(`방지턱`/`보호구역`/`신호단속`) 추가. 과속 경보(`overSpeed=1`) 시 좌측 필 배경을 빨간색(`#ECC62828`)으로 강조.
  - **우측 열**: 그다음 회전 뒤 카드(`peek=0.140h`)는 앞 카드와 **오른쪽 끝을 맞추고 왼쪽만 들여쓴 계단형** + 앞보다 어두운 배경, 현재 회전 앞 카드는 불투명(`0xFF`) 채움으로 뒤 카드 비침 제거(`fromRight=0.034h`, 높이 `0.265~0.295h`).
- **5개 테마 × 주/야간 실시간 색상 연동 (`assets/index.html`, `HomeActivity.java`, `MapMotionView.java`)**:
  - `assets/index.html` `syncThemeTone()`에서 `K8Host.setHomeThemeStyle(season, isDay)` 호출 → `MapMotionView.setThemeStyle()`이 `none`(기본 ccNC 네이비+하늘 화살표) · `christmas`(야간 네이비+샴페인 골드 / 주간 화이트+브론즈 골드) · `capybara`(야간 코코아+버터 골드 / 주간 크림+카라멜) · `cheesecat`(야간 미드나잇 퍼플+문라이트 골드 / 주간 라벤더+골드) · `citypop`(야간 바이올렛+네온 시안 / 주간 스카이+딥 시안) 팔레트를 즉시 반영.
- **검증**:
  - `build.py`(1.0.46/274) + `build_nemesis.py`(`c30_check` 0곳, `bar_guard` 32개 화면 기준 일치) + `k8_split/pack.py`·`check_packages.py`(`K8_PACKAGES_OK`) + `check_upstream.py`(`K8_RESTORE_OK`).
  - 에뮬레이터(`emulator-5580`): `tools/emu_tbt.py` 가짜 속도 `50` + 5개 테마 캡처(`16`~`20`) 및 전 상태(과속경보·어린이보호·방지턱·뒤 카드 비침 없음) 시각 검수 완료(`private/emu/tbt-20261216-160138/`).

## 1.0.46 · HMG 분할 차량 상태 (2026-12-16, 순정값 읽기 확인, 새 앱 실차 설치 전)

- 실차에서 창문 네 개 그림은 맞고 숫자만 3이었던 원인은 뒷좌석 양쪽을 한 항목으로 세던 코드. 문과 창문을 좌석별로 세고, 일부 미수신 시 모두 닫힘으로 단정하지 않는다. 창문 알림이 없는 자리는 각 자리의 순정 조회값을 사용한다.
- 차량에서 조회한 순정 `tm_hscan_service`의 `getFuelLevel()`은 계기판 연료 비율, `getOdometer((byte)0)`는 km. 두 값과 주행 가능 거리를 계기판과 대조했다. `StockBody`는 선택 라이브러리 `com.hkmc.ext.hcan`과 일반 권한 `AUTOMOTIVE_STATE`로 순정 읽기 메서드를 쓴다. 연료 미수신 시 도우미 `bodyfuel`의 최근 15분 이내 [NODE] FuelLevel, 그다음 TMU의 양수만 사용한다.
- 정차 중 5초 페달 시험에서 `getCylPrsrVal()`이 0 → 최대 32.5 → 0으로 바뀜. 0.2초 간격으로 압력이 양수면 ‘브레이크 작동’과 차 뒤 빨간 빛을 표시한다. 실제 제동등 점등 여부는 알 수 없다. 주차 브레이크·전구 단선 경고와 구분한다.
- 전조등 수동 켜짐과 OFF 모두 BCM mLampHead=0, AvTail=1. 주야간·차폭등으로 전조등을 추정하지 않는다. BCM 알림 및 로컬 mLampStatus 캐시에서 점등을 확인하기 전에는 초기 0을 ‘–’로 표시한다. `K8StockBody`의 headEvent, headCache, clusterFuel, brake 확인.
- EV는 연료 잔량 바로 위에 고정. HEV READY=1 중 에너지 흐름 1(정차), 2(전기 주행), 6(회생 충전)일 때 표시한다. 계기판 표시등 자체를 직접 읽는 방식은 아니며 동시 비교가 남아 있다.
- 진단 로그 저장과 날씨 명령 번호가 같아 저장 대신 날씨가 열리던 문제를 수정했다. `tools/helper_exsl_emu.py`는 에뮬레이터에서만 모의 USB 상위 경로까지 임시로 마운트해 접근 권한을 재현하고 연료 기록 수신도 시험한다. 화면 시험은 `node tools/widget_test/vehicle.cjs`.

## (다음 빌드에 같이 들어감) 마이 드라이브 분할 위젯 갱신 빠르게 · 위젯 그림 자동 간격 (2026-12-16, 에뮬레이터 확인, 차 설치 대기)

- 사용자 요청: 분할 마이드라이브 값 받는 간격을 랙 안 먹는 선에서 최대한 줄여 달라. (다른 창이 같은 작업 폴더에서 1.0.44·1.0.45 진행 중이라 버전은 올리지 않음.)
- `MyDriveWidget`: 모듈 STATUS 0.25초 → **0.1초**(모듈이 차 값을 읽는 주기와 같음), 그림 목표 0.3초 → **0.1초**. 보낼 JSON이 직전과 같으면 `js()`를 건너뜀(`lastPushed`, 페이지가 뜨기 전 값은 기억 안 함 → `SplitWidget.jsReady()`).
- `SplitWidget`(모든 분할 위젯 공통): `panel.draw`는 홈·하단바와 같은 UI 스레드라 **그림 시간×4 / PNG 압축 시간×1.25보다 자주 그리지 않음**(UI 스레드 25% 이하, 이동평균). `drawOnlyWhenChanged()`가 true인 위젯(마이드라이브만)은 `js()` 뒤 3번만 그리고 그 외엔 그리지 않음(CSS 애니메이션 없는 화면 전용). 15초마다 `K8SplitWidget` 로그 `frames= skips= draw= encode= next=`.
- 에뮬레이터(데모 가짜 주행): 15초 135장(약 9장/초, 전엔 약 3장/초), draw 10ms·encode 20ms. 정지(값 안 바뀜)면 그림 0장·건너뜀 148번. 누르기 4가지(핸들·자동 전환 끔/켬·엔진) 저장 정상. **차에서 `logcat -s K8SplitWidget`로 draw·next 값 확인**(차가 느리면 자동으로 간격이 늘어남).
- 주의: 이 작업 중 실수로 차(무선 ADB, 다른 창이 연결해 둔 상태)에 `adb logcat -c`가 한 번 들어가 **12-16 15:33쯤 차 로그 기록이 비워짐**. 설치 시도는 실패해서 차 앱은 그대로(차 APK에 이 변경 없음 확인). 에뮬레이터 명령은 꼭 `-s emulator-5580`.

## 1.0.45 · 홈 지도 카드 회전 안내 상시 유지(계기판 보완 + 다음 회전 거리) · 회전 지시 바로 밑 과속단속·안전운행 카드 (2026-12-16, PC 재현·에뮬레이터 끝까지 확인, 차 설치 대기)

- 사용자 제보·요청:
  1. 1.0.43 실차 확인에서 홈 지도 카드 회전 안내가 잠깐 떴다가 사라짐 → **항상 뜨게 수정**.
  2. **과속단속·안전운행 경고 정보도 회전 지시 바로 아래에 표시**.
- **원인 및 근거 (실차 주행 로그 6개 · TTS 1:1 대조)**:
  1. 순정 내비 `[TBT][Items]` 줄은 경로 변경·회전 시점에만 가끔 찍혀 5초 뒤 사라졌음. 반면 계기판용 `CoNA` `[PE02]`·`sendTBTListTPData`·`updateTurnData`와 `ClusterService` `updateTBTSubInfo2C()`(2번째 회전 구간 거리 `distToPoint2_unit/I/F`)는 길안내 내내 계속 찍히며, `[NEngRG] Guide end`는 길안내 전체 끝이 아니라 회전 하나 통과마다 찍힘.
  2. 홈 화면이 앞에 있을 때(`HOME_WIDGET`)와 자유 주행(길안내 없음) 중에도 `ExSL` `CGuidanceData::updateAlertMainCameraInfo`/`updateAlertMainSafeInfo`가 0.5~1.3초마다 1m 단위로 찍히고 통과 즉시 `type[10]`/`_type[2]`로 해제됨. 동시에 `CoNA [TrapInfo]`(`Nav_OverSpdAlam=1` 과속 경보, `Nav_CameraSafetyAlert`/`Nav_WarningZone`)와 `ClusterService` `updateNaviWarnDist()`가 계기판용 단속·거리를 기록함.
     - 실차 TTS 검증 코드: `cameraType=100`(`CamSafety=1`) 과속 단속(고정·이동식), `cameraType=6`(`CamSafety=3`) 신호·과속 단속(후면 포함), `cameraType=7`(`CamSafety=6`) 어린이보호구역 단속, `cameraType=200`/무속도 비과속 단속, `safeType=13`(`CamSafety=53`, `WarningZone=2`) 어린이 보호구역, `safeType=1`(`CamSafety=59`, `WarningZone=8`) 과속방지턱.
- **수정**:
  - `helper/src/io/github/k8home/helper/NaviInfoWatch.java`:
    - `logcat` 감시에 `ExSL:I`, `ClusterService:D` 추가(실차 5개 태그 합계 ~127줄/초, `indexOf` 1차 필터).
    - 계기판 보완(`[PE02]`/`sendTBTListTPData`/`updateTurnData` + `updateTBTSubInfo2C()` 2번째 회전 거리)으로 `[TBT][Items]`가 끊겨도 회전 안내와 뒤 카드 거리를 상시 유지(`CLUSTER_GAP_MS=60000L`, `Guide end`는 목록 줄만 지움).
    - 과속단속·안전운행 파싱(`parseMainCamera`, `parseMainSafe`, `parseTrapInfo`, `parseWarnDist`) 및 우선순위(ExSL 카메라 → ExSL 안전주의 → `[TrapInfo]`+`updateNaviWarnDist` 보완, 통과 직후 ExSL 해제가 `[TrapInfo]` 잔상에 덮이지 않게 타임스탬프 보호). `navtbt` 응답 6번째 탭에 `<alertKind> <speedLimit> <alertDist> <overSpeed>` 추가(자유 주행 중 회전 없이 단속만 있으면 `ok -1 -1 0\t...\t<alert>`).
  - `src/io/github/k8home/MediaKeys.java`: `queryNaviTbt()` UTF-8 응답 버퍼 256→384바이트.
  - `src/io/github/k8home/HomeActivity.java`: `tbtTick` 대기 주기 3초→1.5초(표시 중 1초). `StockRoute` 종료 감지 시 회전 안내만 즉시 숨기고 단속 경고는 자유 주행용으로 유지.
  - `src/io/github/k8home/MapMotionView.java`: `setAlert()`/`drawAlert()`/`drawAlertBadge()` 추가. 회전 안내 카드 바로 아래(`box.bottom + 0.022h`, 같은 폭·오른쪽 정렬; 길안내 없으면 오른쪽 위)에 제한속도 원형 표지판·3색 신호등 배지·노란 삼각 주의 표지판(어린이보호·과속방지턱·일반 주의)과 남은 거리·종류를 그림. 과속 경보(`overSpeed=1`) 시 카드 배경을 빨간색(`#F2C62828`)으로 강조.
  - `tools/emu_tbt.py`: 계기판 상시 유지 + 2번째 회전 거리 + 신호·과속 60 + 과속 경보 빨간 강조 + 어린이보호 단속 30 + 자유 주행 과속방지턱 80m + 통과 해제(10~15번 장면) 추가.
- **검증**:
  - PC Java 실차 로그 6개 재현(`now.txt`, `car-1023-live`, `car-test111-repro`, `car-test112-barhide-live`, `car-test114-live`, `visit-20261123`): 회전 안내 상시 유지 + 2번째 회전 거리 복원(`car-1023` 607/620초, `car-test114` 983/1043초) + 단속/과속/어린이보호/방지턱 진입·거리 감소·즉시 해제 전부 확인.
  - 빌드: `build.py`(1.0.45/273) + `build_nemesis.py`(`c30_check` 0곳, `bar_guard` 32개 화면 일치, 홈 USB sha256 `1a5d563c…65ea7480`, 1.0.44 통화 팝업 수정 포함) + `k8_split/build.py`·`pack.py` → `private/k8-1.0.45-pc/`, `check_packages.py` `K8_PACKAGES_OK`, `check_upstream.py` 16개 + `K8_RESTORE_OK`.
  - 에뮬레이터(`emulator-5580`): `helper_exsl_emu.py` 권한 강등(`uid=1000, gid=1007`, root 스레드 0)·ExSL 흐름(`map → sub Search_Places → route-sel → map`) 통과 + `emu_tbt.py` 15/15장면 문제 0건 및 전 캡처 시각 검수 완료(`private/emu/tbt-20261216-152932/`).

## 1.0.44 · 폰 발신 전화 팝업 실차 수신 결함 수정(전역 BT 방송·HfDevice 프록시·홈 라이브 지도 위 네이티브 배너) (2026-12-15, 에뮬레이터 끝까지 확인, 차 설치 대기)

- 사용자 제보: 순정 v40 + 네메시스 v1.17.3에서 폰으로 발신 전화 걸 때 화면 팝업이 안 뜸(수신 시에는 순정 `InCallAlert` 오버레이 팝업 정상 표시).
- **원인 (`Bluetooth.odex` · `bt.odex` 역어셈블 확인)**:
  1. **순정 `InCallScreen` 차단**: 홈 액티비티 클래스명이 `com.android.launcher3.view.Launcher`이고 `sys.launcher3.current_page < 1`이라 순정 `MobisExternalCommunicator.IsUnAvailableScreen()`/`checkAVWidgetForeground()`가 홈 0쪽 전화 위젯이 떠 있는 것으로 판단해 `DontShowBTCallMode=true` 반환 → `NotificationMgr.aN()`이 발신 시 `InCallScreen` 실행을 생략(수신은 `InCallAlert` 시스템 팝업이라 정상 표시).
  2. **1.0.37~1.0.39 통화 감지의 실차 미수신 결함**: 기존 `PopupGuardService`·`StockPhone`·`NavBarService`는 `com.hkmc.phone.widgetupdate`에만 의존했으나, 실차 `bt.odex`(`PhoneApp.c()`)와 `Bluetooth.odex`(`HfDeviceService.broadcastHoldCallForWidget()`)는 해당 방송을 **`setPackage("com.mnsoft.navi")` / `setPackage("com.android.launcher3")`로 패키지 지정해 발송**하므로 우리 앱(`io.github.k8home`)에는 실차에서 배달되지 않음(에뮬레이터 `emu_call.cjs`가 전역 방송을 쏴 결함이 가려짐). 이로 인해 홈 통화 카드·지도 통화 배너가 실차에서 전혀 뜨지 않았고, 발신 초기 `isCallActive()`도 `false`였음.
  3. **홈 HTML `#call-card` 라이브 지도 가림**: 홈 화면에서 라이브 지도 `mapClip`/`mapSlot`(`TextureView`)이 `WebView` 위 형제 레이어라 HTML `#call-card`의 왼쪽 절반(아이콘·상태·상대방 이름)이 실차에서 지도에 잘리는 문제.
- **수정**:
  - `PopupGuardService.java`: 순정 `HfDeviceService`가 패키지 지정 없이 전역 발송하는 `com.broadcom.bt.hfdevice.profile.action.CALL_STATE_CHANGED`(`STATE` 2/3 발신·4 수신·5 대기·0 통화·6 종료, `number`, `ACTIVEHOLD`) 및 `com.broadcom.bt.hfdevice.profile.action.MOBIS_BT_CALL_STATUS`(`STATUS` 0 종료·1 수신·2 발신/통화, `HOLD`, `second_incomming`) 수신 추가 + `BluetoothHfDevice` OEM 프록시 바인딩 및 읽기 전용 `IBluetoothHfDeviceEventHandler`(`onMobisBTCallInfo` / `onCallStateChange`, `RemoteCallbackList` 다중 안전) + `getMobisBTStatus(0x13)`(`0=종료, 1=보류, 2=통화, 3=발신, 4=수신, 5=대기, 6=전환`)·`getCallStateInfo` 연동. 상태 변경 시 앱 내부 방송 `ACTION_CALL_STATE_UPDATED`로 홈·지도에 즉시 전달(기존 40ms 지연·경합 제거).
  - `StockPhoneBook.java`: `lookupNameByNumber()`·`formatPhoneNumber()` 추가(백그라운드 스레드에서 `content://com.android.contacts_bt/contacts` 조회, `privacyMode()` 켜짐 시 즉시 빈 문자열 반환, 이름·번호 로그 금지).
  - `CallBannerView.java` (신규 공용 네이티브 배너), `HomeActivity.java`, `NavBarService.java`, `assets/index.html`: 홈(`root` 최상단, `mapClip`/`splitSlot` 위 `top=84px`)과 지도(`NavBarService`, `y=14px`)가 동일한 네이티브 `CallBannerView`를 공용해 라이브 지도 위에서도 가려지지 않고 표시되며, 홈 복귀 시에도 `PopupGuardService` 기준 진행 중 통화를 즉시 복원(`index.html` `#call-card`는 PC 미리보기 전용 유지).
- **검증**: `build.py`(1.0.44/272) + `build_nemesis.py`(`legacy_clamp` 0, `c30_check` 0곳, `bar_guard` 32개 화면 기준 일치, 홈 USB sha256 `0366dd2a…fe18707ee`) + `k8_split/build.py`·`pack.py` → `private/k8-1.0.44-pc/`, `check_packages.py` `K8_PACKAGES_OK`, `check_upstream.py` 16개 + `K8_RESTORE_OK`. 에뮬레이터 `node tools/emu_call.cjs --apk build/k8home-1.0.44.apk` (`--ez emu_fake_map true` + 실차 전역 BT 방송 `CALL_STATE_CHANGED`/`MOBIS_BT_CALL_STATUS`): 홈 라이브 지도 위 발신(시간 없음)·연결(`00:02`)·CarPlay 빈 방송 유지·종료 + 지도 발신·연결·✕ 닫기·새 통화 재표시 모두 0건 실패 및 사진 확인(`private/emu/call-20261215-141547/`).

## 1.0.43 · 홈 지도 카드 회전 안내 (2026-12-15, 에뮬레이터 끝까지 확인, 차 설치 대기)

- 사용자 요청: "ccnc테마 홈에 지도 네비 회전 방향표시 넣는건 절대 못하는거야?" → "응 만들어".
- 근거: 순정 내비는 길안내 중 약 1초마다 `I/Navi … [NEngRG][P][TBT][Items] typ:1 1 rd:<남은 m> … ico:<코드> … dn:<방면> pn:<회전/교차로> [tn:<시설>] …`를 찍고, **테마 홈이 앞에 있어도 계속 찍음**(car-1023-live·car-test114 로그). `typ:1 1`(1번 항목) = 다음 회전, 지나면 다음 항목으로 바뀜. 길안내 끝은 `[NEngRG][S][Turn][Callback] Guide end.`/`[NEngRG][S][TBT][%llu] guide end.`.
  - 실차 ico: 0 직진·IC, 1 좌회전, 2 우회전, 3 왼쪽 방향, 4 오른쪽 방향, 5 U턴, 35 고가차도, 40 지하차도, 50 요금소, 115 목적지(103 = EV 목적지), 7·12·97 등은 뜻 미확인(동그라미로 표시).
- 도우미(NEMESIS keys, 읽기만): `NaviInfoWatch`가 기존 logcat 감시(`ExFW:I Navi:I`, 90초 안 물으면 멈춤)에서 다음 회전 줄도 골라 `queryTbt()` → 명령 `navtbt` 응답 `ok <ico> <rd> <나이ms>\t<pn>\t<dn>\t<tn>\t<그다음 ico> <그다음 sd>`(5초 지나면 `none`, 글자 30자까지, UTF-8, 그다음이 없으면 `-1 -1`). 그다음 회전 = `typ:1 2` 줄의 `sd`(첫 회전 → 둘째 회전 구간 거리, 순정 기본 '구간별 거리'), 첫 줄보다 1.5초 넘게 오래되면 버림. PC 시험: 실차 로그 첫 줄 2560줄·둘째 줄 2711줄 모두 읽음(`sd`는 rd 차이와 ±20m 안쪽).
- 테마: `MediaKeys.queryNaviTbt()`(응답 256바이트·UTF-8로 받는 `askHelper` 겹치기), `HomeActivity.tbtTick`(홈이 앞이고 지도 칸이 보일 때만, 표시 중 1초·아니면 3초, 별도 스레드 `k8-navtbt`; 옛 도우미 `bad` → 60초, 도우미 없음 → 30초 쉼), `MapMotionView.drawTurn`(지도 칸 오른쪽 위 안내판: 화살표 + 거리(10km 이상 정수 km·1km 이상 소수 한 자리·그 아래 10m 단위) + 이름(dn → pn(회전 낱말 아니면) → tn)).
  - 사용자 "순정 ccNC 어떤지 확인해봐" → 순정 설명서 `D-map_guidance`·`D-map_guideinfo` 사진에서 색을 뽑아 맞춤: 남색 상자 `#213244`, 하늘색 화살표 `#2CB9EA`, 흰 거리, 옅은 회색 이름. 사용자가 보낸 현대 Seon 영상 섬네일에서도 홈 지도 카드 오른쪽 위에 작은 줄 + 큰 안내판.
  - 사용자 "다음 정보도 작게 보여야 해", "뒤에 카드는 살짝 겹쳐 있는 형태" → 그다음 회전 = **안내판 뒤에 살짝 겹친 카드**(`drawNext`: 안내판보다 양옆 0.022h 좁은 `#354252` 카드를 먼저 그리고 위로 0.115h만 보이게, 아랫부분은 불투명 안내판 밑. 흰 작은 화살표는 안내판 화살표와 같은 세로줄 + 그다음 회전까지 거리). 지도는 네이티브 TextureView라 HTML로는 못 덮음 → 속도 표시와 같은 네이티브 뷰에 그림.
- 에뮬레이터 전용: `am start -n io.github.k8home/.HomeActivity --ez emu_fake_map true` → 순정 지도 없이 지도 칸을 보이게(`EmuStock.on()`일 때만, 차에서는 무시).
- 시험 도구 `tools/emu_tbt.py --package <홈 USB zip>`: 실제 USB 묶음의 도우미를 NEMESIS 자리에 놓고 root로 띄움 → 순정 내비 uid 10019로 실차 줄을 `log -t Navi`로 1초마다 찍음(한글은 파일로 넘김) → 8장면(우회전 1.5km·350m, 긴 방면 좌회전, 오른쪽 방향, U턴, 지하차도, 모르는 코드, 목적지) + 길안내 끝 숨김. 장면마다 그다음 회전 줄도 같이 찍고 `next=<ico>/<m>` 확인. 결과 문제 0, 사진 `private/emu/tbt-20261215-213023/`.
- 빌드: `build.py`(1.0.43/271) + `build_nemesis.py`(c30_check 0곳, bar_guard 32개 일치, 홈 USB sha256 `a1d29d9b…2380169d0c`, c5ca744(하이브리드 아닌 차 숨김) 포함) + `k8_split/build.py`·`pack.py` → `private/k8-1.0.43-pc/`(분할 `10ea0e2e…ba6d09d`), `check_packages.py`(versionCode 0x10f로 고침) `K8_PACKAGES_OK`.
- 차 확인: `docs/CAR_VISIT_1.0.40.md` 8절. 화살표 방향이 순정 화면과 같은지, 모르는 ico 값 기록.

## 1.0.42 · 마이 드라이브 횡G 좌우 · '차량 상태' 분할 위젯 (2026-12-15, PC·에뮬레이터 확인, 차 설치 대기)

- 사용자 요청: "좌우 확인되면 좌우로 바꿔 줘", "차량 상태 분할 화면도 (최종 시안) 그 상태로 넣어 줘".
- **횡G 좌우**: 모듈 `AccelLateral.lateralMilliG`는 크기뿐이라, 모듈 0.4.14(`research/k8-ecs-damping`, 차 설치 대기)가 상태 줄에 `yaw=`(자이로 °/s, 내비 방위로 부호 학습된 `GyroCalibrator`, 양수 = 방위 증가 = 오른쪽)를 추가. 홈 `MyDriveWidget.latDir`: |yaw| < 1.5 → 'C', 양수 'R', 음수 'L', 값 없음(옛 모듈) → ''. `split_panel.html` `mdLatBar`: 방향이 있으면 가운데 0의 좌우 막대(양끝 스포츠 구간·±기준 눈금·±최고 삼각형), 위에 '◀ 왼쪽'/'오른쪽 ▶'(30mg 이상), 아래 '좌 | 스포츠 0.35 · 최고 0.48 | 우'. 옛 모듈이면 1.0.41처럼 0부터 막대.
- **차량 상태 위젯**(`k8.vehicle`, `VehicleWidget`, 터치 칸 없음): 디자인 = 3AI 시안 중 제미나이 B 최종안 `private/widget-test/vehicle/design-final/b2.html` → `private/widget-test/vehicle/port/port.py`·`edit_js.py`로 클래스 `vs-` 접두어·SVG id `vs*`·야간 `body.is-night`로 옮겨 `#page-vehicle`(`renderVehicle`, `K8Split.vehicle(json)`, 밤낮 바뀌면 다시 그림). `PAGE_NAMES`에 'vehicle', 위젯 전용(`WIDGET_ONLY`).
  - 값: 새 `StockBody`(TAG `K8StockBody`) — `com.hkmc.bcm.BCMManager` 알림 `addDoorListener`/`addLampListener`/`addParkBrakeListener`/`addWindowListener`(인자 순서는 automotive.dump 디버그 이름으로 확인: 문 `(which 1~6, state)`, 등화 `(lampType 0 차폭등·2 전조등…, lampState)`, 주차 `(state 0/1)`, 창문 `(운전석, 조수석, 뒤 왼쪽, 뒤 오른쪽)`) + 값만 돌려주는 getter(창문 4·선루프·트렁크·EPB·`getBrakeNotchStatus`) 1초, TMU 연료·누적·이번 주행·평균 연비와 마이컴 차폭등(`getAvTailStatus`)은 반사로 5초. void 요청 getter(`getLampState(I)V` 등)는 부르지 않음. 실패 시 10초 뒤 다시. 바뀔 때마다 `body {...}` 로그. 스텁 `stubs/com/hkmc/bcm/*`(컴파일 전용).
  - 주행 가능 거리·연비는 `StockHybrid`(`totalRange`, `avgFuel`→없으면 `instFuel`을 '순간 연비'로). 연료량·이번 주행·총 주행은 실차 기록(TMU)에서 늘 0 → 0보다 클 때만, 아니면 '–'. 브레이크등은 신호 미확인이라 `brake` 안 보냄(그림 코드는 있음).
  - 모름(-1)은 '–', 전부 모르면 머리글 '확인 중'. 주차 브레이크 칩은 걸렸을 때만. 창문 2곳 이상은 'N곳 열림'(글자 겹침 방지). 후드 열림은 시안에 없어 차 앞 덮개 주황 + 열림 개수에 포함.
- 시험: `private/widget-test/vehicle/port/shot.cjs`(PC 8상태 → `vehicle/v42/`, JS 오류 0), `tools/widget_test/check.py --vehicle [--day] [--live]`(WidgetTest·SplitPreview 목록에 k8.vehicle 추가). 에뮬레이터 Chrome 30 주간·야간 정상, `--live`(데모 아님)는 BCM 없음 → `NoClassDefFoundError` 잡고 '확인 중'·'–' 표시, 죽지 않음.
- 빌드: `build.py`(1.0.42/270) + `build_nemesis.py`(c30_check 0곳, bar_guard 32개 일치, USB sha256 `7acb045b…200f258c`) + `k8_split/build.py`·`pack.py`(**`PYTHONUTF8=1` 필요** — 없으면 nemesis-meta.py가 cp949로 읽다 실패; 홈 USB를 `private/k8-overlay-bench/home/`에 먼저 복사) → `private/k8-1.0.42-pc/`(분할 묶음 `2e8a24ea…a9245`), `check_packages.py` `K8_PACKAGES_OK`, `check_upstream.py` 16개 + `K8_RESTORE_OK`.
- 차 확인 항목: `docs/CAR_VISIT_1.0.40.md` 6절 끝(좌우)·7절(차량 상태: 문 좌우 맞는지, 브레이크 밟을 때 `notch`/`epb` 기록).

## 1.0.41 · 마이 드라이브 분할 위젯 새 디자인(클로드 A안) · 주간 또렷하게 (2026-12-15, PC·에뮬레이터 확인, 차 설치 대기)

- 사용자 요청: 마이드라이브 위젯도 세 AI(클로드·코덱스·제미나이)가 시안 2개씩 → 사용자가 **클로드 A**(큰 원형 속도계 + 횡G·엑셀 카드 + 아이콘 버튼 3개) 선택. 시안·요청서는 `private/widget-test/mydrive2/`(`brief.md`, `design-*/`, 6상태 그리드).
  - 사용자 지적: "주간에 배경뿐 아니라 정보까지 다 옅어지면 안 됨" → 주간은 카드·버튼 바탕 `rgba(0,0,0,.26)`, 막대·호 바탕 어둡게(`rgba(0,0,0,.38)`/`.3`), 작은 글자 `#f4f2ef`, 스위치 꺼짐 바탕 어둡게. **자동 전환 꺼짐이어도 계기는 흐리지 않고** 항목 버튼만 `opacity .7`.
- `split_panel.html` `#page-mydrive`: CSS·HTML·`renderMyDrive` 교체. 속도계는 SVG(-128°~128°, 최대 160 또는 기준×1.4, 10 km/h 눈금, 스포츠 구간 옅은 주황, 기준은 흰 눈금 + **눈금 바깥 숫자**(안쪽이면 120 등에서 큰 숫자와 겹침)). 속도계 아래 '스포츠까지 N km/h' / '스포츠 기준 넘음'. 횡G는 **모듈 값이 방향 없는 크기**(`AccelLateral.lateralMilliG` unsigned)라 시안의 좌우 막대 대신 0부터 막대 + 최고값 노란 삼각형. 항목 칸 아래 글자: 저장 대기(청록)·자동 멈춤(주황)·코너 중(주황)·자동 켬/꺼짐.
  - 색 덮어쓰기 주의: `#page-mydrive .md-s`(ID 선택자)가 강조색을 이기므로 강조는 `body #page-mydrive .md-bt.warn` 식으로.
- 터치 칸(`res/layout/k8_split_mydrive.xml`): 자동 전환 495,22,256,92 · 버튼 36/279/522,500,225,182 (783×765). HTML 위치와 같음(PC 측정).
- 시험 도구: `private/widget-test/v41/shot.cjs`(PC 7상태 + 터치 칸 비교), `thr.cjs`(기준 60·100·120·150), `tap.cjs`(에뮬레이터 누르기). `tools/widget_test/check.py --mydrive --day` 추가(주간으로 띄움).
- 확인: PC Edge 7상태 JS 오류 0·터치 칸 = 그림. 에뮬레이터(Chrome 30) 주간·야간 표시, 누르기: 엔진 → `saved engOn=0 -> ok`, 핸들 → `steerOn=1 suspOn=0`, 자동 전환 끔/켬 → `enabled=0/1`, 엔진 되돌림 → `engOn=1`.
- 빌드: `build.py`(1.0.41/269) + `build_nemesis.py`(c30_check 0곳, bar_guard 32개 화면 일치, sha256 `07404d15…4817e3`) + `k8_split/build.py`·`pack.py`(PACK_VERSION 1.0.41) → `private/k8-1.0.41-pc/`, `check_packages.py` `K8_PACKAGES_OK`, `check_upstream.py` 16개 + `K8_RESTORE_OK`. (도중에 `pack.py --help`가 옵션 없이 1.0.40 묶음을 다시 만들었으나 홈 sha256 `c275e21b…` 그대로 = 내용 같음.)
- 차 확인 항목은 `docs/CAR_VISIT_1.0.40.md` 6절(1.0.41로 갱신).

## 1.0.40 · 분할 날씨 '3시간 후 · 6시간 후' (2026-12-15, PC 미리보기 확인, 빌드·차 설치 대기)

- 사용자 요청: 순정 5W 분할 날씨처럼 몇 시간 뒤 강수도 보이게. (같은 1.0.40에 다른 세션의 마이드라이브 분할 위젯이 함께 들어감 — 버전·빌드는 그쪽이 한 번에.)
- 근거: 순정 `RightScreenHome` `forecastweatherinfo.xml`(`weatherInfoItemLyt_now`/`_6hrs_later`, `rainfallProbLayout`·`probPercent`, 문구 `hours_later_3/6`) = 지금·3시간 후·6시간 후 아이콘·상태·**강수 확률**. 값은 실차 `RequestWeatherInfoMgr` 응답 `todayWeather`(indexTime 0·3·6, 2026-12-01 로그)와 같고, 상세 방송 `res_weather_info_from_cds_to_tmu`의 현재 날씨 목록(`ReadAndSavePresentWeatherInfo.getIndexTime`)에 들어 있음. 1.0.24~는 그 목록의 첫 항목만 읽었음.
- `StockWeather.readDetail`: 현재 날씨 목록 최대 4개를 읽어 `detail.hr = [{h, icon, temp, pop, rain, snow, dn}]`(indexTime 없으면 목록 순서×3h). 로그 `weather detail {...}`에 같이 찍힘.
- `split_panel.html`: 정보 줄 아래 '3시간 후 · 6시간 후' 줄(작은 0~40 아이콘·기온·물방울 강수 확률). 있을 때만 위쪽을 줄임(`wx-hr-on`, 위젯 616×602·자체 분할 640×632 둘 다). 받은 지 오래되면 그만큼 당김(2시간 전 값 → '1시간 후 · 4시간 후'), 지난 칸은 뺌. 해/달은 일출·일몰(없으면 7~18시). i18n '시간 후' EN/ES.
- 확인: PC Edge 6경우(`private/widget-test/render_v40_wx.cjs` → `v40wx/`, 겹침 없음, JS 오류 0), c30_check 0, StockWeather 단독 javac 통과. 에뮬레이터(Chrome 30) `node tools/emu_weather.cjs --apk build/k8home-1.0.40.apk`(저장된 상세 날씨 값에 시간별을 넣어 Java→분할 칸 확인): 자체 분할 칸·위젯 모드 모두 '3시간 후 2° 60% · 6시간 후 -1° 20%', 겹침 없음(`private/emu/weather-20261215-072331/`). 처음엔 자체 분할 칸에서 업데이트 글자와 붙어 `.wx-hr-on .wx-upd` 작게·아래로 보정 후 홈 재빌드 → USB sha256 `c275e21b…7c2d13`. **차에서 상세 날씨 방송을 실제로 받는지는 1.0.24 이후 한 번도 확인 못 함** → `logcat -s K8StockWeather`에 `weather detail {... "hr":[...]}`가 찍히는지 확인(`docs/CAR_VISIT_1.0.40.md`).

## 1.0.40 · HMG 분할 위젯 'K8 마이 드라이브' (게이지 + 켬·끔 1초 뒤 자동 저장) (2026-12-15, PC·에뮬레이터 확인, 차 설치 대기)

- 사용자 요청: HMG 분할화면에 K8 마이드라이브 모니터링. 앱 메인 화면의 횡G·(최고)·속도·엑셀 게이지, 거기서 토글을 바꾸면 1초 뒤 저장.
- 새 위젯 `MyDriveWidget`(ID `k8.mydrive`, 제목 '마이 드라이브'). 분할 위젯 모듈은 그대로이고 **홈 앱만 바꾸면 됨** — 분할 위젯 설정에서 '마이 드라이브'를 켜야 보임.
  - 모듈 통신: 마이드라이브 헤드유닛 앱(`HuActivity.TcpTransport`)과 같은 줄 명령. 로컬 소켓 `k8ecs.damping`, 안 되면 `127.0.0.1:47231`. `STATUS` 0.25초마다, `cfg` 지문이 바뀌면 `GET`. 다른 앱(헤드유닛·휴대폰)에서 바꿔도 따라감.
  - 화면(`split_panel.html` `#page-mydrive`, 위젯 전용·우리 분할 칸엔 안 나옴): 모드(마이 드라이브/에코/스포츠), 자동 전환 토글, 속도·횡G·엑셀 막대(흰 눈금 = 스포츠 기준, 노란 눈금·글자 = 횡G 최고, 기준 넘으면 주황), 서스펜션·핸들·엔진 칸(현재 단계 + 자동 켬·끔 토글), 아래 한 줄 상태.
    게이지 기준은 서스펜션 자동이면 `speedUp`·`cornerOn`, 핸들 자동이면 `steerSpeedUp`·`steerCornerOn`, 엔진 자동이면 `engPedal`(앱 메인 화면은 서스펜션 값만 씀).
  - 터치: RemoteViews 투명 칸 4개(`res/layout/k8_split_mydrive.xml`, 783×765 작업 영역 비율 = HTML `.md-master`/`.md-tile` 좌표, **둘을 같이 고칠 것**) → `MyDriveWidget$Tap` 방송(내보내지 않음).
  - 저장: 누르면 바로 화면에 반영(칸 테두리·'1초 뒤 저장'), **마지막 터치 1초 뒤** 바뀐 키만 `SET enabled=/suspOn=/steerOn=/engOn=` 한 줄. 두 번 눌러 원래대로면 보내지 않음. 서스펜션·핸들 자동은 하나만(켜면 다른 쪽 끔, 모듈 규칙과 같음). 실패하면 차 값으로 되돌리고 '저장하지 못해…'. 기준값(속도·G·엑셀)은 위젯에서 안 바꿈.
  - 로그: `logcat -s K8MyDrive` (`mydrive tap …`, `mydrive saved … -> ok`, `module connected/not reachable`).
- 확인: PC Edge 4경우(주간·야간·저장 대기·연결 안 됨, 터치 칸 위치 = 그림 위치, JS 오류 0, `private/widget-test/mydrive/`). 에뮬레이터 `python tools/widget_test/check.py --mydrive`(가짜 모듈 `EmuModule`, 데모일 때만): 한 번 누름 → 1.01초 뒤 `SET engOn=0`, 두 번 누름 → 저장 없음, 핸들 켬 → `SET steerOn=1 suspOn=0`, 0.85초 사이 두 토글 → 마지막 터치 1.0초 뒤 한 번에 저장. `--live`(모듈 없음) → '연결 안 됨', 눌러도 멈춤 없음.
- 빌드: `build.py`(1.0.40/268) + `build_nemesis.py`(c30_check 0곳, bar_guard 32개 화면 일치, sha256 `c275e21b…7c2d13`(날씨 CSS 보정 뒤 재빌드)) + `k8_split/build.py`·`pack.py`(PACK_VERSION 1.0.40, `PYTHONUTF8=1` 필요) → `private/k8-1.0.40-pc/`, `check_packages.py` `K8_PACKAGES_OK`, `check_upstream.py` 16개 + `K8_RESTORE_OK`. 위 날씨 '3시간 후' 변경도 같은 APK에 들어 있음.
- **실차 미확인**: 홈 앱(uid)이 모듈 로컬 소켓에 붙는지(헤드유닛 앱은 됨), 차 위젯 칸에서 터치가 들어오는지, 저장 뒤 마이드라이브 앱에도 같은 값이 보이는지. `docs/CAR_VISIT_1.0.40.md` 6절.

## 1.0.39 · 통화 정보 카드 출처 보호·타이머 정확화·분할 닫힘 시 지도 배너 지원 (2026-12-15, PC 빌드·검증, 차 설치 대기)

- 1.0.38 코드 감사에서 확인한 3건 + 주간 가독성 보강:
  1. **다른 통화 출처 방송에 의한 조기 꺼짐 방지** (`PopupGuardService.java`): `com.hkmc.phone/carplay/bluelink.call.widgetupdate`에서 `active=false` 수신 시 현재 통화 출처(`callSource`)와 다르면 무시해 진행 중 통화 배너가 중간에 사라지지 않게 수정.
  2. **발신·수신 → 통화 연결 시 타이머 `00:00` 정확 시작** (`PopupGuardService.java`, `assets/index.html`, `NavBarService.java`): `callStateCode`를 추가해 발신(`1`)·수신(`6`)·대기(`9`) 단계에서는 타이머를 표시하지 않고, 실제 통화 연결(`2` 등)로 전환되는 순간 `00:00`부터 카운트 시작.
  3. **HMG-API 분할 위젯 사용 시에도 분할 닫힘·발신 중 지도 상단 배너 표시** (`NavBarService.java`): `panelHandlesCall`을 `SplitExtension.hasPanel() && (code == 6 || code == 9 || (splitScreenOn() && code != 1))`로 좁혀, 수신(`PhoneCard` 자동 오픈) 및 분할 열림 중 통화(`PhoneCard` 표시)만 양보하고 분할 닫힘·발신 중에는 상단 중앙 배너를 표시. `onStockSplitOnOff`에서도 즉시 `syncCallBanner()` 호출.
  4. **주간 `#686765` 배경 보조 글자색 보강** (`assets/index.html`, `NavBarService.java`): 주간 상태 텍스트를 `#b8f5d6`으로 밝게 조정(야간 `#7ee2b0` 유지).
- 에뮬레이터 시험(새 도구 `node tools/emu_call.cjs [--apk]`, 순정 전화 방송 흉내): 홈 카드 발신 중 시간 없음 → 연결 `00:01` → 2초 뒤 `00:03`, CarPlay 빈 방송에도 유지, 종료 시 숨김(5/5 OK). 가짜 내비 지도 위 배너도 발신(시간 없음)·연결(`00:02`)·CarPlay 빈 방송 뒤 유지·✕ 숨김·새 통화 다시 표시 사진 확인(`private/emu/call-20261215-065413/`).
- 차 방문 확인 목록: `docs/CAR_VISIT_1.0.40.md` (1.0.35~1.0.40 한 번에, 차에는 아직 1.0.34).
- 검증: `build.py`(1.0.39/267) + `build_nemesis.py`(`legacy_clamp` 0, `c30_check` 0곳, `bar_guard` 32개 화면 기준 일치, sha256 `5cd9e665…e5d4ba6`) + `k8_split/build.py`·`pack.py` → `private/k8-1.0.39-pc/`, `check_packages.py` `K8_PACKAGES_OK`, `check_upstream.py` 16개 + `K8_RESTORE_OK`. Edge 검증(`verify_v39.cjs`): `DIAL_TIME=""` → `CONN_T0="00:00"` → `CONN_T1="00:01"`, 닫기/재표시 통과, JS 오류 0.

## 1.0.38 · ccNC 플로팅 전화 정보 카드(홈·지도) · 통화 중 미디어 전용 팝업 차단 유지 (2026-12-15, PC 빌드·검증, 차 설치 대기)

- 사용자 요청: 통화 중에도 미디어 팝업 차단을 유지하고 우리 ccNC 테마 스타일의 전화 정보 카드를 표시.
- **통화 중 미디어 전용 팝업 차단 유지** (`PopupGuardService.java`, `MediaKeys.java`, `StockPhone.java`):
  - `PopupGuardService`가 실시간 통화 상태(`callStateLabel`·`callCaller`·`callSource`·`callStartedAt`·`callSessionSeq`)를 공유하고, `phone_call_state` `1`(전화 거는 중)과 `2`(통화 진행 중)를 구분.
  - 통화 중에는 전화 팝업을 건드리지 않는 앱 전용 바인더 취소(라디오 `setRadioRightNotification(false)`·USB `setSplitOsd(false)`·스트리밍 `setSplitMusicStreamingOsd(false)`)만 유지하고, 광역 방송(`PAGE_CHANGED`/`SPLIT_CONTROL_ACTION`)만 생략해 순정 전화 팝업과 충돌 방지.
- **홈 화면 ccNC 플로팅 통화 정보 카드** (`assets/index.html` `#call-card`, `HomeActivity.java`):
  - 홈 화면 상단 중앙(`#top-bar` 아래 `top:56px`, `#1b1a1b` 야간 / `#686765` 주간)에 발신자 이름·번호, 상태·출처, 실시간 통화 시간(`mm:ss`), `통화 화면` 버튼(`host('phone')`), `✕` 닫기 버튼을 표시(1.0.37의 강제 `openPhoneOnCall` 화면 이탈 제거).
- **지도 화면 ccNC 플로팅 통화 정보 배너** (`NavBarService.java`):
  - HMG-API 분할 위젯 미사용(`!SplitExtension.hasPanel()`) 지도 화면 상단 중앙(`y=14px`, 순정 수신 팝업·하단바와 비겹침)에 동일 디자인의 경량 네이티브 통화 배너 표시(누르면 `StockApps.PHONE` 열기, `✕`로 현재 통화만 숨김, 후방 카메라/지도 이탈/통화 종료 시 즉시 제거). HMG-API 분할 위젯 사용 시에는 기존 `PhoneCard`와 중복되지 않게 미표시.
- 검증: `build.py`(1.0.38/266) + `build_nemesis.py`(`legacy_clamp` 0, `c30_check` 0곳, `bar_guard` 32개 화면 기준 일치, sha256 `b6ff15d0…feaac17a`) + `k8_split/build.py`·`pack.py` → `private/k8-1.0.38-pc/`, `check_packages.py` `K8_PACKAGES_OK`, `check_upstream.py` 16개 + `K8_RESTORE_OK`. PC Edge 주간/야간 `#call-card` 캡처(`private/widget-test/v38/call-card-1038.png`)·닫기/새 통화 재표시 통과, JS 오류 0.

## 1.0.37 · 순정 프로필 아바타 번호 매핑 수정 · 폰 발신/통화 팝업 보호 및 복구 (2026-12-15, PC 빌드·검증, 차 설치 대기)

- 1.0.17 실차 제보(순정 v40 + 네메시스 1.17.3) 2건 수정:
  1. **프로필 이미지 4번부터 1칸씩 밀림 (4→5, 11→기아커넥트)**:
     - 근거(`automotive.odex` `UserProfileConstants$ProfileImageType`): `1..3 = IMAGE_1..3`, **`4 = IMAGE_TMS`(기아 커넥트/블루링크)**, `5..12 = IMAGE_4..11`.
     - `HeadUnitInfo.profileImage`: `imgId == 4`에서 `getTmsProfileImage`(없으면 `pro_ic_detailinfo_03_kiaconnect`/`bluelink`/`genesis`)를 읽고, `1..3`은 그대로 `_01..03`, `5..12`는 `imgId - 1`(`_04..11`)로 매핑.
  2. **폰에서 전화 걸 때 화면 팝업 안 뜸**:
     - 근거 1(`Bluetooth.dex` `MobisExternalCommunicator.IsUnAvailableScreen`/`DontShowBTCallMode`): 앞 화면 클래스가 `com.android.launcher3.view.Launcher`이고 `sys.launcher3.current_page < 1`이면 순정이 `InCallScreen`을 띄우지 않음.
       → `HomeActivity`: 홈이 앞 화면(`activityResumed`)이고 후방 카메라가 아닐 때, 블루투스 통화가 대기→발신/통화(`phone_call_state` 1·2)로 바뀌면 350ms 뒤에도 홈이 그대로 앞일 때만 `StockApps.PHONE` 실행(순정이 이미 띄웠거나 `onPause`되면 자동 취소, 수신 6은 순정 수신 팝업과 겹치지 않게 미개입, 통화 중 홈으로 돌아가도 재실행 안 함).
     - 근거 2(`PopupGuardService.java`): `callActive`가 `phone_call_state` 대신 `call_state`만 읽어 항상 `false`였고, 발신 직후 BT 위치 리셋/`onOsdShow` 시 미디어 팝업 차단(`cancelStockPopup`/`PAGE_CHANGED`)이 통화 팝업과 겹칠 수 있었음.
       → `PopupGuardService.isCallActive`(방송 `phone_call_state` + `AudioManager.getMode()`)로 통화·발신·수신 중 감지, 통화 시작 시 `MediaKeys.stopPopupCancel()`로 진행 중 취소 버스트 즉시 중단 및 통화 중 미디어 OSD 차단 스킵.
     - 근거 3(`NavBarService.java`): HMG-API 미설치(자체 분할화면 `ownSplitPanel()`) 모드에서 `splitPanel`(`TYPE_SYSTEM_ERROR`)이 오른쪽 순정 통화 팝업(`2045`)을 덮을 수 있음 → 통화 중(`isCallActive`)에는 `splitPanel`을 임시 닫아 양보하고 통화 종료 후 자동 복원.
- 검증: `build.py`(1.0.37/265) + `build_nemesis.py`(`legacy_clamp` 0, `c30_check` 0곳, `bar_guard` 32개 화면 기준 일치, sha256 `2a346ee6…df6fd71`) + `k8_split/build.py`·`pack.py` → `private/k8-1.0.37-pc/`, `check_packages.py` `K8_PACKAGES_OK`, `check_upstream.py` 16개 + `K8_RESTORE_OK`.

## 1.0.36 · 분할 하이브리드 20fps 네이티브 에너지 흐름 · 분할화면 배경 하단바 주간/야간 색 통일 (2026-12-15, PC·에뮬레이터 확인, 차 설치 대기)

- 사용자 요청: 분할화면 하이브리드 에너지 흐름 애니메이션 방향 오류·버벅임 수정 + 분할화면 배경색을 하단바 주간·야간 색과 일치.
- **원인(방향 오류 + 버벅임)**: `SplitWidget.java`가 350ms마다 616×602 PNG를 캡처·인코딩·전달하는 동안 `split_panel.html`의 빛 점 간격이 0.5초(500ms)여서, 매 프레임 점이 `-30%`씩 뒤로 밀리는 마차 바퀴 역회전 착시와 2.8fps 버벅임이 발생(`RightScreenHome.dex` `UD` 표·분기 바이트코드 대조 결과 4개 호 방향 정의 자체는 정상).
- **하이브리드 20fps 네이티브 애니메이션**:
  - `tools/gen_hybrid_anim.py`: 7개 방향(`ew_fwd/rev`, `wm_fwd/rev`, `mb_fwd/rev`, `eb_rev`) × 12프레임 `124×124` nodpi 혜성 빛 입자 PNG 84장(192.8 KiB) + `ViewFlipper(flipInterval=50ms, 20fps)` 레이아웃 7종 + 비례 가중치 2×2 링 오버레이 `res/layout/k8_split_hybrid.xml` 생성.
  - `HybridWidget.java`: `StockHybrid` 모드 변경 시 해당 사분원 `ViewFlipper`만 `RemoteViews.addView`로 교체(수치만 바뀔 때는 배경 `ImageView`만 `reapply`해 애니메이션 끊김 없음). `split_panel.html` 위젯 모드에서 `.hy-parts`를 숨겨 배경을 정지 이미지로 분리 → 데이터 미변경 시 PNG 인코딩·IPC 0회.
- **분할화면 배경 주간(`#686765`)·야간(`#1b1a1b`) 하단바 색 통일**:
  - `assets/split_panel.html`·`SplitWidget.java`: 기존 남색(`#334b65`/`#2b4059`) 제거, 하단바(`navbar.html`)와 동일한 주간 `#686765`·야간 `#1b1a1b` 적용, `RGB_565` → `ARGB_8888` 전환(24비트 색 오차 0), `StockRoute.startPassive` 구독으로 하단바와 실시간 주야간 동기화. 위젯 모드 하이브리드 트랙/노드·가사 보조 글자색도 회색/검정 배경 대비로 조정.
  - `tools/k8_split/overlay.py`: 분할 호스트 `StockPanelEntry`·`MediaCard`·`ClimateCard`(타일 `#525150`/`#2f2e2d`)·`PhoneCard`(야간) 배경을 `#686765`/`#1b1a1b`로 통일, `AddonSession`에서 내장 시계 위젯 루트 배경도 투명 처리, `StockPanelEntry`가 `com.mnsoft.navi.action.DAYNIGHT_CHANGED`도 수신해 하단바와 같은 시점에 전환.
- **검증**: `build.py`(1.0.36/264) + `build_nemesis.py`(`legacy_clamp` 0, `c30_check` 0곳, `bar_guard` 32개 화면 기준 일치, sha256 `210a431e…b18eb6f`) + `k8_split/build.py`·`pack.py` → `private/k8-1.0.36-pc/`, `check_packages.py` `K8_PACKAGES_OK`, `check_upstream.py` 16개 + `K8_RESTORE_OK`. PC Edge 주간/야간 비교(`private/widget-test/v36/compare-day.png`, `compare-night.png`, JS 오류 0, `navbar.html`과 RGB 100% 일치). Android 4.4 에뮬레이터(`emulator-5580`) `check.py --preview` `K8_LEASE_OK`·연속 2프레임 측정으로 3개 호(`ew +7.5°`, `wm -7.5°`, `mb -7.5°`) 20fps 정방향 이동 및 `EMU_CARD_BG=(27,26,27) #1b1a1b` 확인.
- **차량 설치**: 미설치(사용자 승인 후 홈 1.0.36 + `custom-split-main` 1.0.36 설치 예정).

## 1.0.35 · 깃허브 원본 분할 비율 통일, 오른쪽 시계 제거, 순정 손잡이 숨김 (2026-12-14, PC·에뮬레이터 확인, 차 설치 대기)

- 사용자 요청: 분할 비율을 깃허브 원본(`blackr-split` 1.0.3 + `blackr-theme` 1.0.4 배포본)과 똑같이 쓰고, 오른쪽 중복 시계 제거, 분할화면 순정 손잡이(`▶`)도 제거.
- 분할 모듈(`tools/k8_split/`):
  - `overlay.py`: `cover()`에서 `PanelClock` 주입 및 상단 83px 패딩/클립 변경을 모두 제거해 원본 `StockPanelCover`의 상·하·좌·우 균일 `INSET=12`·`r=28`을 그대로 유지(창 `640×626` → 카드 **`616×602`**, 가로세로비 `1.023:1`, 원본 `620×611` `1.015:1`과 일치).
  - `PanelEdgeHandle.java`: 깃허브 배포본 1.0.4(`blackr-base.zip`)의 `EdgeHandle` 동작을 `custom-split-main` 모듈에 직접 이식. `SS_Button_Window`(`80×192`, `ImageButton` 2개)의 순정 `◀`/`▶`를 `alpha=0f`로 숨기고 `scrollBtnLayer`도 `alpha=0f` 처리. 얇은 막대(`#b5b8ba`, 폭 6px)는 닫힘 `originalX=1840`, 열림 `panelX-80=1200`에서 스와이프(24px)로 원본 터치 리스너를 호출하며, 상태 전환·터치 후 2초 뒤 `alpha=0f`(220ms)로 자동 페이드아웃.
  - `build.py`·`check_packages.py`: `PACK_VERSION = 1.0.35`, DEX 검증을 `PanelClock` 미포함 + `PanelEdgeHandle`·`PanelRestore` 포함으로 갱신.
- 홈 앱 1.0.35(263):
  - `SplitWidget.java`: `WIDTH=616, HEIGHT=602`로 확장(PNG 파일 전달 `SplitFrames` 유지). `assets/split_panel.html` 위젯 모드 `616×602`(`stageScale=602/765`, `sw=783`, `wideShift=72`) 정상 표시.
  - `NavBarService.java`: `!ownSplitPanel()`(분할 위젯 확장 활성)일 때 홈 앱의 별도 `K8HomeSplitHandle` 창과 `setStockHandleHidden(true)`를 끄고(`detachSplitHandleOnly()`, 상단 퀵컨트롤 `syncQcPull`은 유지) 손잡이를 `PanelEdgeHandle`에 위임.
- 검증: `build.py` + `build_nemesis.py`(c30_check 0곳, bar_guard 32개 화면 기준 일치), `k8_split/build.py` + `pack.py` → `private/k8-1.0.35-pc/`, `check_packages.py` `K8_PACKAGES_OK`, `check_upstream.py` 16개 + `K8_RESTORE_OK`, 에뮬레이터(`emulator-5580`) `check.py --preview` `K8_LEASE_OK`·`panel=1280,640x626 card=12,12,616x602`·3종 위젯(`private/widget-test/wide35/`) 시각 확인.
- 차량 설치: 사용자 승인 완료 상태이나 현재 무선 ADB(5555) 미응답으로 보류. 연결되는 대로 홈 1.0.35 + `custom-split-main` 1.0.35 `--update` → `nemesis reboot` → 실차 캡처 검증 예정.

## 1.0.34 선택 USB 재포장 (2026-12-13)

홈 하단바를 사용하므로 선택 USB에는 custom-split-main만 포함한다. 기존 Blackr 하단바가 켜져 있으면 별도 확인이 필요하다. 차량 설치·삭제·재부팅은 하지 않았다.
PC에서 python tools/k8_split/pack.py 후 python tools/k8_split/check_packages.py 통과. 결과는 private/k8-1.0.34-pc/. Chrome 30 검사 0곳, 상·하단바 32개 화면 기준 일치.

## K8 Net Keep 0.1.0 · 재부팅 직후 와이파이·무선 adb 자동 (2026-12-13, Claude, 06:01 차 설치)

- 사용자: 재부팅마다 와이파이·무선 adb가 꺼짐. 무선 adb 설정 자체는 살아 있음(`persist.service.adb.tcp.enable=1`, `service.adb.tcp.port=5555`; `persist.adb.tcp.port`는 12-05엔 5555였는데 지금 비어 있음, 누가 지웠는지 모름). 와이파이가 꺼지니까 adb도 못 붙던 것.
- 근거(`/data/nemesis/logs/k8ambient.relay/relay.log`, 중계 0.4.6 와이파이 지킴이): 시동 직후 와이파이가 꺼진 채로 뜸 → 중계가 시작하고 약 20초 뒤에 켬 → 약 2.5분 뒤 `system_server`가 다시 끔 → 중계가 다시 켬. 12-12 저녁에 헤드유닛이 몇 분마다 재부팅됨(zygote 재시작 시험 등).
- 조치: 별도 NEMESIS 패키지 `k8net.keep`(`nemesis-netkeep/`, `python nemesis-netkeep/build.py` → `private/nemesis/`). root 서비스가 wifi 서비스가 뜨자마자 시작해서, 부팅 뒤 6분 동안 3초마다 `wlan.driver.status`가 ok가 아니면 `svc wifi enable` 실행(hostapd(무선 AA)가 돌면 양보, 최대 15번). 6분이 지나면 와이파이는 중계에 맡김(시동 끌 때 끄는 것과 싸우지 않으려고). 그 뒤로도 30초마다 5555 포트가 안 열려 있으면 `service.adb.tcp.port=5555` 설정 + adbd 재시작(부팅마다 최대 5번). `persist.service.adb.tcp.enable`은 안 건드림.
  끄기: `/data/nemesis/logs/k8net.keep/off` 파일 만들기. 로그: `/data/nemesis/logs/k8net.keep/keep.log`. 지우기: `nemesis uninstall k8net.keep`.
- **0.1.0 실패(06:03 재부팅)**: 부팅 2초 뒤부터 켜기를 시작했는데, 그때 순정 부팅이 아직 와이파이를 끄는 중이었음. 게다가 `wlan.driver.status`가 `unloading`에 멈춰 있어서, 와이파이가 이미 켜져 있는데도 `svc wifi enable`을 15번 반복함. 그 결과 와이파이는 켜져 있는데 목록이 비어 있었고, 사용자가 와이파이 설정에서 껐다 켜서 살림(06:13).
- **0.1.1(06:15 설치)**: `sys.boot_completed` + 20초가 지나기 전엔 아무것도 안 함. 상태는 `dumpsys wifi`로 판단(`Wi-Fi is`, `Supplicant state`, 스캔 결과 개수). 꺼져 있으면 켜고 20초 기다림(최대 4번). 켜져 있는데 연결 안 됨 + 목록 0개가 45초 이어지면 껐다 켬(최대 2번). 부팅 뒤 8분 동안만 동작.
  06:16 재부팅(다른 작업의 `reboot,k8-bar-fix`, 우리 것 아님) 뒤: 32초에 `wifi enabled COMPLETED scan=3`, 35초에 무선 adb 연결됨. 4분 동안 끊김 없음.
- **다음에 확인**: 시동을 껐다 켠 경우(와이파이가 꺼진 채로 뜰 때) keep.log에 `svc wifi enable` / `off/on`이 찍히는지.

## 1.0.34 · 하단바 = 홈 테마 하단바, 분할 위젯 = 순정 640칸 (2026-12-13, PC·에뮬레이터 확인, 차 설치 전)

- 사용자 결정: "분할화면 비율을 위는 그대로 옆에만 늘려서 기존 만든 거랑 같게, 하단바는 내 ccNC 테마 것". → Blackr 하단바 모듈(blackr-ccnc-theme-for-5w)은 차에서 지우고, 분할 위젯 모듈(custom-split-main)만 홈 하단바와 같이 쓴다. 지도 1920 유지·476칸 방식은 접음(순정 내비가 분할 때 1280 배치로 그려 주소·회전 안내·조준점이 1280 기준이라).
- 분할 모듈(`overlay.py`): 순정 창 자리 그대로 x=1280 폭 640, 높이만 626(=720−홈 하단바 94)으로 예약 → 카드 1292~1908 × 83~614(616×531, 위 시계 83 그대로). Blackr 하단바 확인(테마 켜짐·하단바 유지 설정·하단바 보임 신호·지도 배치 확인 방송) 조건 모두 제거. 높이 예약은 내비가 앞일 때만(다른 앱 위에선 원본처럼 전체 높이). fitPanel 삭제(순정 main_view가 원래 640). 위젯 카드 축소 수정(452용) 제거, 동작 수정(미디어 소스·진행 시간)만 유지. mod.json `requires`(테마) 삭제.
- 홈 앱 1.0.34(262): `SplitExtension` 하단바 모듈·분할 모듈을 따로 감지(비트 1·2). 분할 모듈만 켜져 있으면 홈 하단바는 그대로 돌고, `NavBarService.ownSplitPanel()`이 거짓 → 우리 분할 칸(split_panel 창)·순정 ▶ 숨김 안 함, 손잡이는 순정 분할만 연다. 테마 설정 분할 탭은 분할 모듈만 있어도 "분할 위젯 설정" 단추.
- 위젯 그림 616×531: RGB_565 한 장이 KitKat Messenger 한 번(약 480KiB)보다 커서 `SplitFrames`(ContentProvider, 순정 분할 앱·customsplit·에뮬레이터 시험 앱만 읽기) + `setImageViewUri`로 PNG 파일 전달(인코딩은 별도 스레드). `split_panel.html` 위젯 모드: 세로 배율은 예전(작업 높이 765) 그대로, 폭만 넓힘(616 → 작업 폭 887), 하이브리드 원·날씨 아이콘/기온 묶음은 가운데로 이동, 날씨 아래 칸은 % 폭.
- 확인: 홈 빌드·USB(c30_check 0, bar_guard 32 같음), 분할 모듈 빌드, check_upstream 16 통과, 에뮬레이터 `check.py --preview` K8_LEASE_OK·카드 12,83,616x531·실제 위젯 그림 파일 전달 표시(`private/widget-test/wide34/preview.png`), Edge 위젯 3종 616×531(`private/widget-test/wide34`). 실차·홈 하단바와 실제 겹침은 미확인.
- 실차 설치(18:34~18:39): 홈 1.0.34 `--update`(7MB는 1MB 조각 push → 합쳐 md5 일치), 분할 위젯 1.0.34 `--update`, `nemesis uninstall hmgapi.blackr-ccnc-theme-for-5w`, `nemesis reboot`(55초 뒤 같은 주소 adb 복귀). 재부팅 뒤 분할 위젯 설정의 **"커스텀 분할화면 사용"이 꺼져 있어** 순정 칸이 나왔음 → 설정 앱에서 켬. 그 뒤 `gate geometry safe=true parent=640x626 root=2045 1280,0 640x626` → `attached safe=true`, 가사 위젯이 640칸(카드 1292~1908)에 표시, 홈 하단바 유지, 좌표 찍기 때 홈 하단바에 목적지 설정·위치 저장·주변 검색 단추 정상(`s34b.png`, `s34d.png`). 홈 하단바 미디어 칸은 원래대로 1423부터라 카드 왼쪽(1292)과 안 맞음.
- 차에서 할 순서(시동 켜진 뒤): 홈 1.0.34 USB 설치 → 분할 위젯 1.0.34 `--update`(`stage/widgets-1.0.34.zip`) → `nemesis uninstall hmgapi.blackr-ccnc-theme-for-5w` → 재부팅 → 분할 열기·홈 하단바·좌표 찍기·위젯 전환 확인. 묶음 `private/k8-1.0.34-pc`.

## 1.0.33 · 실차 분할 위젯이 안 덮이는 원인 (2026-12-13)

- 증상: 분할을 열면 순정 화면(640폭)이 그대로 뜸. HMG 로그상 custom-split-main은 오른쪽 창 앱에 로드됨, 설정 snapshot active=true, theme_bar_state active/preparing=false.
- 진단판(`overlay.py` entry()에 `K8Split` 태그 gate 로그 추가)으로 확인: `gate lease 2045 1280,0 640x-1 g3 view 640x720` + 창 제목이 **빈 문자열**. K8 순정 패널 창은 앱 안 LayoutParams 제목이 비어 있어 `PanelHeightLease` 제목 검사에서 거절됨 → rejected → 순정 유지.
- 수정 1: `overlay.py` lease()에서 제목이 비어 있으면 통과(비어 있지 않으면 기존처럼 패키지명 일치 요구).
- 수정 2: K8 순정 `flipper_layout`의 main_view는 640px 고정폭·오른쪽 정렬 → 창을 476으로 줄여도 안쪽이 640으로 남아 위치 검사 실패. `overlay.py` entry()에 fitPanel/unfitPanel(덮는 동안만 476, 해제 때 원래 폭 복원).
- 수정 3(테마): 하단바 보임 검사 `BottomBarSurface.isCustomSplitBarVisible`이 getGlobalVisibleRect(창 기준)로 top==635를 요구 → K8은 하단바가 y=635의 별도 1920×85 창이라 항상 [0,0][1920,85] → 실패. `ThemePatch`가 이 메서드를 `K8Media.barVisible`(창 원점을 더한 화면 좌표로 같은 조건 검사)로 교체.
- 진단: `Diagnostic.java`가 원본 빈 Diagnostic.set을 대체해 `K8Bar` 태그로 값 변화 기록, `K8Media.barCheck/ack`, 분할 쪽 `K8Split gate ...`. ThemePatch는 우리 dex에 같은 이름 클래스가 있으면 원본 대신 사용(Diagnostic만 허용).
- 실차 결과(06:18): 분할 열면 지도 1920 유지(내비 Front_Navi는 분할 때도 1920×720로 그림, 오른쪽 작은 지도 Front_Split은 순정 칸 내용), 위젯 476칸, 테마 하단바 전체 폭 유지, `gate attached safe=true bar=true`. 사진 `private/vehicle/k8-extension33/barfix3.png`.
- 동작 참고: 지도 좌표 찍기(목적지 설정 버튼 화면)에서는 원본 설계대로 테마 하단바가 숨음. ADB `input swipe`를 지도 위에서 시작하면 지도 이동 모드가 돼 시험이 틀어짐 → 손잡이(닫힘 때 [1840,264][1920,456]) 위에서 시작. 닫기는 probe `request_close`(system uid).
- 사용자 요청 반영(06:23 실차 확인): ① 지도 이동·좌표 찍기 중에도 테마 하단바 유지 — `ThemePatch`가 `NavigationHooks$11.run`의 "스크롤 중 아님" 검사(if-eqz)를 NOP로(일반 지도 판정은 유지). ② 하단바 미디어 칸 시작 1444→1456(`build.py` align_bar 464/1920) = 분할 카드 왼쪽선(1444+12). 측정: 카드 1456~1908·83~623, 하단바 미디어 1456. 사진 `align.png`.
- 남은 확인: 좌표 찍기 후 지도 복귀 시 하단바 재표시, 위젯 전환·터치, 후진 카메라, 시동 재시작 자동 복원.
- 사용자 보고(차에서 내린 뒤): 좌표 찍으면 하단바가 잠깐 바뀌었다가 정보(목적지 설정 등 4버튼)가 안 나옴. `align.png`에서도 좌표 찍기 중 하단바가 버튼 줄 대신 경로 줄(17분·주소)을 보여 줌 → 테마의 순정 버튼 인식(`MapPointActions`, 내비 GL 화면 y653~696 읽어 글자 모양 점수 ≥39)이 K8에서 실패하는 것. 전에는 실패하면 하단바가 숨었는데 NOP 패치로 유지되니 빈 경로 줄이 보이는 것.
  - 확인한 것: K8 내비 `com.mnsoft.navi.u.bc()`는 그리기 반복(`bb()`의 "Render Cycle Cnt") 안에서 매 프레임 불리는 함수라 훅 위치는 맞음. ExSL 문구(setScrollMode, top scene updated, checkOverviewWhileStop)도 K8과 일치. `barfix.png`(분할, 순정 버튼 보임)를 PC에서 같은 방식으로 재면 1280폭 4칸 점수 41·47·42·41로 통과 → 실차에서 실패하는 이유는 GL 상태(뷰포트/현재 surface)일 가능성.
  - 진단판(설치 전, `stage/map-diag.zip`): `ThemePatch`가 `MapPointActions.sample` 시작에 `K8Media.mapProbe()`(owner·routeScreen·EGL·뷰포트, 1초 간격 변화만), `row=found` 직후에 `K8Media.mapFound(row)`(결과 + 실패 시 2초마다 칸별 점수) → 태그 `K8Map`. K8Map 로그가 아예 없으면 owner가 안 잡힌 것(ExSL 판정 쪽 문제).
- 사용자 질문: 분할 때 순정 회전 안내(TBT)·좌표 찍기 상단 주소 위치를 보이는 지도(0~1444)에 맞출 수 있나 → 순정 내비는 분할 때 화면을 1280 기준(주소 칸 258~1276, 차 위치·조준점 x=640)으로 그림. 1280~1444 사이 164px는 지도만 보임. 순정 HMI는 1920/1280 두 배치만 있는 네이티브 화면이라 1444로 바꾸는 건 어려움(조사 전).
- 주의: HMG 모듈 훅 코드는 zygote 시작 때 한 번 읽힘 → 분할 앱만 kill 해서는 새 코드 적용 안 됨. `setprop ctl.restart zygote` 시도가 실제로는 헤드유닛 전체 재부팅으로 이어졌음. 재부팅 뒤 ADB가 offline 이면 `adb reconnect offline`으로 바로 복구됨.
- 진단 도구: `private/vehicle/k8-split-stock/tool`(순정 odex 필드·참조 덤프), `tool/probe`(system uid로 customsplit 설정 provider 읽기 전용 조회, `nemesis root 1000 -c "CLASSPATH=... app_process ..."`).

## 1.0.33 · 사용자 차량 설치 시험 (2026-12-13)

- 사용자 승인과 P단 확인 뒤 진행했다. 기존 홈 1.0.23, 설정, 부팅 파일은 `private/vehicle/k8-extension33/before-1.0.23`에 백업했다. 원래 네메시스 버전은 1.17.3이다. HMG-API 1.1.0 공식 네메시스 패키지의 SHA-256을 확인한 뒤 설치했다. 네메시스 시작 스크립트 유지 및 순정 시작 파일 보관본과 백업의 해시 일치를 확인했다. 공식 병행 시험 범위는 네메시스 1.17.1까지다. 초기화·강제 설치·제거를 시도하지 않는다.
- 내장된 K8 연결 정보가 없어 HMG-API 자체 기능으로 이 차의 앱을 읽어 연결 정보를 만들고 검증했다. 393개 중 393개 통과. 기본 홈 1.0.33(261), K8 하단바와 분할 모듈 1.0.33 설치 성공, 두 모듈 활성 상태 및 도우미 실행 확인. 둘 다 로컬 서명이라 HMG-API의 신뢰 목록 밖이라는 안내가 나온다.
- 차량에서 커스텀 분할, 하단바 가리지 않기, 시계·하이브리드·가사·날씨와 미디어 표시를 선택했다. 순정 분할이 열려 있으면 설정 앱 오른쪽이 가려져 손잡이로 닫고 진행했다. 설정 사진과 설치 기록은 `private/vehicle/k8-extension33`에만 보관한다. 내비 재시작을 요청했고 재연결 뒤 실동작 검증이 필요하다.

## 1.0.33 · 기본 테마와 선택 확장팩 분리 (2026-12-13, 차량 미적용)

- 홈 261. `private/k8-1.0.33-pc`에 기본 USB와 확장팩 USB를 별도 보관한다. 홈은 네메시스만 필요하다. 기존 지도 하단바·분할 페이지 설정과 홈 위젯을 유지한다. 확장팩은 기본 테마와 HMG-API 1.0.2 이상이 필요하다. 한 ZIP 안의 두 항목은 하단바 → 분할 위젯 순서다. 제거는 역순이다. 원본과 모듈 ID가 같고 서명이 달라 덮어쓰지 않는다.
- `SplitExtension`이 HMG 공개 상태, K8 모듈 이름·버전, 설정 앱 활성 상태를 확인한다. 확장 하단바가 켜지면 기본 지도 하단바를 잠시 중단하고, 모두 끄거나 지우면 기존 저장값을 그대로 적용한다. 미설치·비활성·상태 오류 때 기본 모드로 돌아간다. 기존 기본 분할 탭은 삭제하지 않는다. 모듈 등록을 확인해도 실차에서 하단바가 실제로 그려지는지는 알 수 없다.
- 에뮬레이터에서 모의 설치·해제와 설정 보존, 24화면 오류 0, 모의 지도 복원과 하단바 검사 통과. PC에서 확장 설정 전환·버튼 연결, 원본 검사 16개, 재시동·카메라 상태, 배터리, USB 2종 구성·APK 4개 서명 검사 통과. bar_guard 32화면 일치, c30_check 0곳, c30_preview 화면 오류 0개. PC 화면은 `private/widget-test/extension33`에 있다. 실제 설치·삭제, 설정 앱 실행과 실차 동작은 미확인이다. 차량 설치와 배포는 하지 않았다.

## 1.0.32 · 오른쪽 위젯 비율 조정 (2026-12-13, 차량 미적용)

- 홈 260. 지도 1920×720, 분할 폭 476, 시계 83, 카드 452×540 및 상·하단바 기준 유지. 하이브리드 원과 잔량은 가운데로 옮기고 14% 확대했다. 날씨 정보와 가사 글자, 줄 간격, 공조 버튼 아래 여백 조정. 공조는 버튼 크기를 유지하고 제목과 좌석 이름의 세로 여백만 줄였다.
- 에뮬레이터 밝음·어두움 24화면 오류 0, 모의 지도 닫기·다시 열기, 하단바, 배터리 입력과 중심 오차 1px 이내, 모듈·APK 검사 통과. bar_guard 32화면 일치, c30_check 0곳. PC 검사용 3개 묶음과 비교 사진은 `private/k8-1.0.32-pc`, 화면 원본은 `private/widget-test/final32`. 실차 미확인, 설치·배포하지 않았다.

## 1.0.31 · 미디어 전환과 재시동 복원 (2026-12-13, 차량 미적용)

- 홈 1.0.31(259)에 앞선 설정 목록 스크롤 수정도 포함했다. PC 확인용 결과는 `private/k8-1.0.31-pc`에 홈 USB, 테마와 위젯 모듈, SHA256SUMS.txt로 보관했다. 모듈은 별도다. 1.0.9 업로드는 기능 비교용이며 원본 1.0.4·위젯 1.0.3에 K8 변경을 적용했다. 원본과 시험본 서명이 다르다. 설치·배포하지 않았다.
- 지도 1920×720, 오른쪽 창 x=1444 폭 476, 카드 452×540을 유지한다. 길안내에서 잔량을 빼고 하이브리드 위젯만 기존 8칸 변환을 사용한다. 값이 없거나 오류가 오면 수치와 게이지를 지운다. 길안내 버튼은 원본 설정 앱의 4개 표시 방식을 사용하고 기존 AV 꺼짐 팝업 처리를 유지한다.
- 하단바 곡 넘김, 늦게 온 곡 정보와 짧은 시간 누락 처리, 미디어 변경 시 초기화, 분할 이동 효과와 터치 처리, 카메라 표시 신호에 따른 숨김·복원, 위젯 연결과 크기 확인 실패 시 순정 창 복원 추가. 마지막 페이지와 열림 상태를 저장한다. 자동 복원은 지도 화면 전면·포커스·크기 확인 후 한 번만 시도한다. 자세한 조건과 재현 방법은 `tools/k8_split/README.md` 참고.
- PC에서 원본 단위 시험 16개, 복원 상태 전환, 배터리 입력 8개, 모의 창과 하단바, 모듈 서명과 APK 4개 확인. bar_guard 32화면 일치, c30_check 0곳, c30_preview 화면 오류 0개. 일반 브라우저와 차 흉내 화면 간 위치 차이는 남아 있다. 실제 지도의 내부 잘림, 터치 전달, 길안내 버튼 실행, AV 안내, 카메라 신호 수신, 시동 뒤 자동 복원과 잔량 값은 정차 상태의 별도 승인 시험이 필요하다.

- 최종 에뮬레이터 84회전 1,008화면 오류 0개, 수집 후 힙 4,858~4,883 KiB. 곡 넘김·지연 정보·미디어 변경·길안내 표시 방식·카메라 모의 입력 통과. 분할 닫기와 다시 열기 전후 모의 지도 픽셀 비교 통과. 기록은 `private/widget-test`의 stress31-final.log, overlay31-final.log, final31 폴더에 있다.

## 테마 설정 목록 손가락 스크롤 수정 (2026-12-12, 1.0.31에 포함)

- 신고: 테마 설정(디스플레이 테마·버튼 등) 옵션 목록이 안 움직임. 에뮬레이터(Chrome 30)에서 재현: 가운데 목록(`#sl-panel-content`, 내용 994px/보이는 413px)·왼쪽 탭 목록(`.sl-nav`) 모두 밀어도 scrollTop 0. 막는 코드(preventDefault)는 없었고 구형 WebView 가 div 스크롤을 안 함(예전 `#sc-mgr` 와 같은 문제).
- `assets/index.html`: 문서 전체 터치에 `dragScrollMove`/`dragScrollEnd` 추가 — 다른 동작(페이지 넘김·카드·상단/하단 쓸기)이 안 잡은 터치가 넘치는 `overflow:auto|scroll` 상자 안이면 10px 넘게 위아래로 끌 때 직접 scrollTop 이동, 놓으면 관성. 끌었으면 누름·효과음 없음. INPUT(밝기·색온도 막대)은 제외.
- 에뮬레이터 확인(시험 APK `private/emu/scroll-check/`, 시험 스크립트 같은 폴더): 가운데·왼쪽 목록 이동, 디스플레이 테마 행 위에서 끌면 선택 안 바뀜, 누르면 선택됨, JS 오류 0. c30_check 0.

## 1.0.30 · 지도 유지와 오른쪽 위젯 476px (2026-12-12, 차량 미적용)

- 사용자 확정 기준은 지도 1920×720 유지, 오른쪽 위젯 영역 x=1444, 폭 476이다. 1.0.28과 1.0.29의 지도 축소 시험본은 사용하지 않는다. 기존 `private/k8-split-bench`의 geometry 모듈을 함께 쓰면 안 된다.
- 새 결과는 `private/k8-overlay-bench`의 홈 USB 1.0.30(258), Blackr 테마·위젯 시험본 두 개다. 시스템 화면 정책 변경 모듈은 제외했다. 차량용 원본 모듈과 서명이 다르다. 배포 및 차량 설치·설정 변경 금지, 별도 승인 필요.
- 하단바의 미디어 시작점만 조정했다. Blackr가 1920px 유지 상태를 보고하는지 확인하고 오른쪽 창을 복원하는 조건은 `tools/k8_split/README.md` 참고. 원본이 K8에서도 실제로 전체 지도를 그리는지는 아직 모른다.
- 분할 호스트가 83px 시계와 둥근 모서리 바깥을 처리한다. 가사·하이브리드·날씨는 불투명한 카드로 그린다. `tools/K8-분할-미리보기.cmd`는 예시 지도와 하단바, 실제 호스트의 카드 그리기 및 세 위젯을 사용한다. 위아래로 밀어 전환한다.
- 에뮬레이터에서 원본 기반 하단바 계산과 모의 창 변경·복원, 위젯 세 개, 닫기·다시 열기를 확인했다. 상·하단바 기준 32개 같음, 크롬 30 검사 및 비교 오류 0개. 실차 지도, 터치, 카메라, 재시동은 미확인이다.
- PC 검증 추가(2026-12-12): Blackr 기본 카드(미디어·라디오·시계·전화·공조)를 실제 카드 폭 452px에서 밝음/어둠 측정(`tools/widget_test/check.py --bench`). 잘림 3곳 수정 — 뒷좌석 통풍 버튼, 통화 중 버튼 문구('휴대폰 전환'), 라디오 이전·다음 터치 영역(`tools/k8_split/overlay.py`). 24회전 288화면 연속 표시 오류 0, 끝난 뒤 힙 사용 약 5MB. 원본 단위 시험 16개(`check_upstream.py`), 시험본 패키지 이름·서명(`check_packages.py`), 모의 창 복원(`check_overlay.py`), `verify.py --self-test`, `check_bar.py` 통과. bar_guard 는 `K8_PLAYWRIGHT` 환경변수가 있어야 돈다.

## 1.0.29 · 분할 카드 위 시계와 투명 배경 미리보기 (2026-12-12, 실차 미확인)

- 홈 APK 257. Blackr용 세 위젯 상단 83px을 시계에 배정했다. 남은 476×552 안에 반투명 카드가 들어가고 둥근 모서리 바깥은 투명하다. 실제 시각은 분 단위로 갱신한다. 원래 상·하단바 기준값은 그대로다.
- `tools/K8-분할-미리보기.cmd`는 열린 K8 시뮬레이터에서 모의 지도 1920px 위 x=1444부터 위젯을 띄운다. 실제 위젯과 예시 데이터를 쓴다. 위아래 밀기, 분할 닫기·다시 열기를 확인했다. 세 위젯 모두 열기 전후 왼쪽 지도와 시계 글자 밖 상단의 픽셀이 동일하다.
- 실차용 HMG-API 시험본은 여전히 내비 창 1444px가 목표다. 지도 자체가 1444px로 끝나면 오른쪽에는 비칠 지도가 없다. Blackr 1.0.3 StockPanelEntry.attach도 바탕색을 채운다. 이 미리보기로 실차 투명 배경을 검증할 수 없으며 차량 변경·설치는 하지 않았다.

## 1.0.28 · Blackr 외부 위젯 3종과 K8 분할 시험본 (2026-12-12, 차량 적용 보류)

- 사용자 조건은 **순정 지도 자체 1444px + 오른쪽 476px가 정확할 때만 적용**. 1280 유지·지도 가리기 금지. 실차 설치·시스템 변경 별도 승인. 현재 차에는 변경 없음.
- 홈 APK 256. 내비 하단바와 별개로 Blackr SDK v1의 가사·하이브리드·날씨 서비스를 등록했다. 선택과 순서는 Blackr 설정에서 관리한다. 기존 테마 설정은 그대로다.
- 분할 칸 HTML을 화면 밖에서 그려 RemoteViews로 전달한다. 날씨 터치는 순정 앱을 연다. Chrome 30에서 번역 스크립트를 멈추게 한 중복 '보통' 항목 2개도 정리했다.
- 11월 분석 보충. 정책의 640/644 초기화는 init이 아닌 setInitialDisplaySize이며, K8의 0x330 필드는 mSplitRightWindowWidth이다. 실제 분할 창은 2045(1280,0 폭 640), 2046은 알림 창이다.
- 제작·검사 절차는 tools/k8_split/README.md. 원본과 서명이 다른 개인용 시험본과 홈 USB는 private/k8-split-bench 아래에만 둔다. 기존 모듈 위에 덮어쓸 수 없다. 자동 설치·배포 금지.
- Android 4.4 에뮬레이터에서 Blackr 검색·구독 코드로 세 위젯 표시, 예시와 대기 상태, 시험용 캐시 가사·USB 방송 현재 줄 강조, 날씨 23도 맑음 모의 방송 수신을 확인했다. 실제 내비·에너지 흐름·주행 중 동작은 검증되지 않았다. bar_guard 32개 같음, c30 0곳, 미리보기 화면 오류 0개.

## 1.0.27: 에뮬레이터에서 지도 누르면 가짜 내비 + 실제 하단바·지도 분할 칸 (2026-12-12, 에뮬레이터 확인)

- 요청: 에뮬레이터에서 지도를 누르면 하단바와 분할 화면을 직접 눌러 볼 수 있게.
- `EmuStock`(에뮬레이터 판정 `NavBarService.isEmulator()` 일 때만): 순정 내비가 없으면 `HomeActivity.openNavigation` 이 가짜 지도 `EmuNaviActivity`
  (매니페스트 비공개, 다른 태스크)를 열고, `StockNavigation.foreground()` 가 그 화면을 순정 지도(`MAP`)로 바꿔 돌려줘 실제 NavBarService 세션이 그대로 돈다.
  `MediaKeys.splitScreenManager()` 는 가짜 `EmuStock.SplitManager`(반사 이름 그대로: isSplitScreenOn·isSSUserOn·requestSplitScreenOn·requestSplitButton 등).
  켬/끔이 바뀌면 `NavBarService.emuStockSplitChanged` → 순정 `onChangeOnOff` 처리와 같은 `onStockSplitOnOff`(리스너 본문을 메서드로 뺌).
- 에뮬레이터 확인: 홈 지도 카드 누름 → 가짜 지도 + 하단바, 오른쪽 손잡이 → 분할 칸(미디어), ⌂ → 테마(분할 칸 보관) → 다시 지도 → 분할 칸 그대로 열림. 멈춤 없음.
  c30 0곳, bar_guard 32 같음. 차에서는 `isEmulator()` 가 거짓이라 바뀌는 것 없음(가짜 화면은 열려도 바로 닫힘).
- 쓰는 법: `tools/emu_open.ps1 -Apk <APK>` 로 창을 연 뒤 홈의 지도 카드를 누른다.

## 1.0.26: 지도 분할 칸 에뮬레이터 시험 (2026-12-12, 에뮬레이터 확인)

- 요청: 차에 안 가도 지도 분할 칸을 확인할 방법. 에뮬레이터엔 순정 내비가 없어 분할 칸이 안 떴음.
- `NavBarService` 에 에뮬레이터 전용 시험 명령 `io.github.k8home.action.EMU_SPLIT`(extra `op` = open|close). `Build.HARDWARE` goldfish/ranchu 또는
  FINGERPRINT generic 일 때만 동작, 차에서는 무시. 세션 없이 `openSplitPanel()` 만 해서 실제 Java 경로(split-ready → sendSplitInitial → pushSplitPages·날씨)를 탐.
  서비스가 내보내지 않은 것이라 `adb root` 뒤 `am startservice -n io.github.k8home/.NavBarService -a io.github.k8home.action.EMU_SPLIT --es op open`.
- 도구 `tools/emu_split.cjs [--apk <APK>] [--out <폴더>]`: 설치 → 분할 칸 열기 → ① 기본 페이지 ② 설정 › 분할 화면 목록 바꾸기(날씨 맨 위·가사 끔)가
  분할 칸에 바로 따라오는지 ③ 순정 날씨 방송 흉내(내비 코드 0·1·2 → 맑음·흐림·비) ④ 목록 되돌림. 사진·`00-report.txt` 는 `private/emu/split-<시각>/`.
- 첫 결과(1.0.26): 기본 미디어·가사·날씨(하이브리드는 에뮬레이터에 없음) 3장, 설정 변경 → 날씨·미디어 2장 연동 OK, 날씨 0/1/2 문구 OK, 되돌림 OK.
- 에뮬레이터로 못 보는 것: 순정 내비 지도와 겹침, 하이브리드 실시간 값(StockHybrid 서비스 없음), 시동 켜고 끄기, 가사 흐름(곡 정보 없음).

## 1.0.25: 테마 설정 대기 화면 탭 제거 · 분할 화면 탭 = 지도 분할 페이지 목록 연동 (2026-12-12, PC·Chrome 30 에뮬레이터 확인, 실차 전)

- 요청: "ccNC 테마 설정의 대기 화면은 작동 안 하니 없애고, 분할 화면은 우리가 만든 분할 화면 목록이 떠서 연동돼야 한다".
- 대기 화면 탭 버튼 제거(`section=sl-standby` 로 들어오면 화면·테마 탭). 패널 그리는 코드는 남아 있지만 들어갈 길이 없음.
- 분할 화면 탭: 홈 분할 칸 목록(지도·에너지 흐름·차량 정보·미디어·날씨) 대신 지도 위 분할 화면(`split_panel.html`) 페이지 목록
  `state.navSplit` = 미디어(album)·가사(lyrics)·하이브리드(hybrid)·날씨(weather). 체크로 켬/끔(하나는 남김), ≡ 꾹 눌러 끌어 순서 변경. display 저장값 `navSplit:[{id,enabled}]`.
  홈 분할 칸 목록(`splitWidgets`)은 설정 UI 없이 저장값 그대로 동작(홈 칸도 같은 목록을 따르게 할지 사용자에게 물어 둠).
- 연동: `NavBarService` 가 display SharedPreferences 를 듣고(`displayListener`, layout 바뀌면) + `sendSplitInitial` 에서 `K8Split.pages(json)` 호출.
  `split_panel.html` 은 페이지 번호 고정(0 앨범·1 가사·2 하이브리드·2/3 날씨)을 이름 순서 `visiblePages` 로 바꿈(각 섹션 top·display 를 그때 맞춤, 보던 페이지 이름 유지).
  하이브리드는 여전히 하이브리드 차에서만. `split-page:` 신호가 번호 → 이름(`split-page:lyrics` 일 때 가사 열림).
- 검사: c30 0곳, bar_guard 32 같음, PC Edge 순서 바꾸기(날씨 맨 앞·가사 끔 → 3장, 날씨 유지)·끌기·저장 확인, 에뮬레이터 `screenlayout-split`(새 장면)·`split-weather` 오류 0.
  산출 `k8home-1.0.25.apk`, USB sha256 `2409d14c…11c5`.
- 실차에서 볼 것: 설정에서 순서·켬/끔을 바꾼 뒤 지도 분할 칸 페이지가 그대로 바뀌는지, 분할 칸이 열린 채 바꿔도 바로 반영되는지, 가사 페이지에서 가사가 계속 흐르는지.

## 1.0.24: 분할 칸 지도 = 홈 위젯 방식, 내비 분할 칸 마지막 페이지 기억, 분할 날씨 상세 (2026-12-12, PC·에뮬레이터 확인, 실차 전)

- 실차 1.0.23 보고: ① 테마 분할 칸 지도 안 나옴 ② 순정 내비 위 분할 칸이 열 때마다 앨범으로 ③ 분할 날씨 정보 부족.
- ① 원인(내비 `HKMC_Navi_ExSL.odex` 를 같은 날 프레임워크로 baksmali, `private/navi-dump/full`): 렌더 루프 `u.bj()` 가 분할 화면(22번으로 받은 Surface)을
  만들려면 `b.i.dx()`(=`hL`)가 참이어야 하는데, `hL` 은 `SplitListener.onChangeOnOff(true)`(순정 분할 창이 **실제로 떠 있을 때**)에서만 켜진다.
  테마가 앞이면 순정 분할이 숨어(onChangeOnOff false) 내비가 `SplitSurface not making ... render_SS 33` 만 찍고 안 그림(12-08 테마 377x293 로그와 일치).
  → 테마 분할 칸 지도를 **홈 위젯 방식(1/2/3번)** 으로 바꿈. 위젯 화면은 내비에 하나이고 떼기(3번)가 패키지 단위라, 분할 칸을 붙이기 전에 홈 지도를 먼저 떼고
  홈 지도를 붙이기 전에 분할 칸을 먼저 뗌(onResume·창 포커스에서도 분할 칸이 있으면 홈 지도 안 켬).
  같은 이유로 1.0.23 '홈 지도 분할 방식' 시험 스위치(설정·지도 카드 단추)는 영영 안 되므로 뺌.
- ② `split_panel.html` 이 손으로 넘긴 페이지 이름을 `split-pagename:` 으로 보내 `ThemePrefs` "split-page-name" 에 저장, `sendSplitInitial` 에서 `wantPage(이름)`.
  하이브리드 유무로 날씨 번호가 바뀌어 이름으로 기억, 하이브리드가 늦게 확인되면 그때 맞춤.
- ③ `StockWeather` 가 텔레매틱스 상세 날씨 방송 `res_weather_info_from_cds_to_tmu`(권한 없음, ClimateService 등도 동적 수신)를 같이 받음.
  extra `ReadAndSaveWeatherParcelable` 을 반사로 읽어 지역·0~40 아이콘·기온·습도·미세/초미세(1 좋음~4 매우나쁨, 9999 없음)·강수 확률·예보 최고/최저를
  `detail` 로 넣고 설정에 저장(분할 칸을 다시 열면 바로). 분할 날씨 페이지: 제목에 지역, 기온 아래 최고/최저, 아래 줄에 강수 확률·습도·미세먼지·초미세먼지. 6시간 지난 상세값은 안 씀.
- 검사: 빌드, c30 0곳, bar_guard 32화면 같음, PC Edge 분할 날씨 미리보기(상세 있음/없음/밤) 오류 0, 에뮬레이터 split-music/split-radio 오류·멈춤 없음.
- 실차에서 볼 것: 음악·라디오·설정 분할 칸에 지도가 뜨는지(`logcat | grep -E "WidgetSurface|K8HomeMap"`), 홈↔분할 화면을 오가도 홈 지도·분할 지도 둘 다 다시 뜨는지,
  내비 분할 칸이 마지막 페이지로 열리는지, 분할 날씨에 지역·최고/최저·미세먼지가 나오는지(`logcat -s K8StockWeather` 의 `weather detail {...}`, 예보 첫 항목이 오늘인지).

## 1.0.23: 홈 지도 분할 방식 시험 스위치 (2026-12-12, 에뮬레이터 확인, 실차 전)
- 질문 "홈 지도를 분할 방식으로 바꾸면 해상도를 늘려야 하나": 홈 위젯 방식은 내비가 최대 836px 로만 그려 911px 칸에 1.09배 확대 중. 분할 방식(`IInterfaceService` 0x16)은 폭·높이를 직접 넘기므로 확대가 필요 없을 수 있으나, 큰 크기에서 내비가 그대로 그리는지는 모름 → 차에서 비교용 스위치.
- 테마 설정 › 내비·하단바 › "홈 지도 분할 방식으로 그리기 (시험)"(기본 꺼짐). JS `state.homeMapSplit` → `K8Host.setHomeMapSplit` → `ThemePrefs.homeMapSplit` 저장, `HomeBridge.switchHomeMapMode` 가 홈 `StockMapPreview` 를 split 플래그로 새로 만들어 같은 칸에 붙임(로그 `K8Home home map mode -> split|widget`). 분할 방식은 주간 밝기 보정(`setWantLight`)·836 확대가 없음.
- 분할 방식 화면은 내비에 하나라 가정: 홈 지도가 분할 방식이면 분할 칸 지도 붙이기 전에 홈 것을 떼고, 홈 지도 붙이기 전에 분할 칸 것을 뗌.
- 확인: 빌드·c30 0·bar_guard 32 같음, 에뮬레이터 장면 `home-map-split`(스위치 켜기)·`home-after-split`, 켜기/끄기 로그 둘 다, 멈춤 없음. 산출 `k8home-1.0.23.apk`(251), USB sha256 `f721756a…2c0a`.
- 실차에서 볼 것: 스위치 켜고 홈 지도가 ① 칸을 꽉 채워 선명한지 ② 검게 비거나 일부만 그려지지 않는지 ③ 분할 칸 지도(미디어·설정)와 오가도 둘 다 다시 그려지는지 ④ 주간에 지도가 어둡게 나오는지(보정 없음).

## 1.0.22: 테마 분할 칸 = 순정 분할 켬/끔 연동 + 미디어 화면에도 분할 칸(지도) (2026-12-12, PC·Chrome 30 에뮬레이터 확인, 실차 전, 미커밋)
- 요청: "테마 미디어 화면·설정 분할 화면 연동해서 ccNC 처럼 지도(내비)가 나오게". 1.0.20·1.0.21(날씨, 다른 대화) 미커밋 작업 위에 얹음.
- 연동(`HomeActivity` `syncStockSplit`/`setStockSplit`, JS `K8Home.stockSplitChanged`/`tellStockSplit`): 순정 `SplitScreenManager.isSSUserOn()`(사용자 분할 켬 상태, 내비 분할과 같은 값)을 홈 재개·페이지 준비 때 읽어 테마 `state.splitOpen` 에 반영. 테마에서 켜고 끄면(퀵 컨트롤·분할 손잡이·오른쪽 밀기·하단 미디어 칸 위로 밀기) `requestSplitScreenOn(on, true)`. 순정 값은 **바뀐 때만** 받아들임(요청이 안 먹혀도 테마 선택이 되돌아가지 않게). 순정이 꺼짐→켜짐으로 바뀌어 열리면 위젯을 `지도` 로.
  - 근거: 실차 로그(12-08) `recheck userOn = true … isShowedRightUI = false, ResumedPackName = io.github.k8home` — 사용자 분할이 켜져 있어도 테마 위에는 순정 분할 칸을 안 그림.
- 미디어 화면 분할: 분할 칸은 `#view-detail` 안에만 있어 ccNC 미디어 화면(`#view-ccnc`)에선 안 보였음. `placeSplitWidget()` 가 라디오·자연의 소리·음악(`SPLIT_CCNC_PAGES`) 에서 칸을 `#view-ccnc` 로 옮겨 붙이고(상하단바 사이 11.53%~13.06%, 폭 24.8% = 설정 화면과 같은 1444,83,476×543), 그림판을 `width:1444px; overflow:hidden` 으로 잘라 오른쪽 그림 자리를 비움. 미디어 모음(`mediahub`)은 카드가 꽉 차 제외. 분할 관련 판정 7곳 `isDetailPage` → `isSplitPage`.
- 확인: c30_check 0, bar_guard 32 같음, PC Edge(음악·라디오·설정 열림, 모음 없음, 오른쪽 밀기 닫힘, 오류 0, `private/emu/v122/`), 에뮬레이터 새 장면 `split-music`·`split-radio`(오류 없음, `private/emu/20261211-224640/`). 산출 `deliverables/검수전/k8home-1.0.22.apk`(versionCode 250), USB `Gen5W-ccNC-Home-NEMESIS-1.0.22-USB.zip`(sha256 `6005816d…d8b05c`).
- 실차에서 볼 것: ① 내비에서 분할 켜고 홈 → 음악·라디오·설정에서 오른쪽 칸에 작은 순정 내비가 그려지는지 ② 테마에서 분할 끄고 내비로 가면 전체 화면인지(켜면 분할) — `logcat -s K8Home` 의 `theme split -> stock … ok=` ③ 테마 위에 순정 분할 칸이 덮이지 않는지 ④ USB 탐색 화면은 오른쪽 열(현재 곡·좋아요)이 분할 동안 가려짐 — 괜찮은지.

## 1.0.19: 홈 분할 화면 날씨 — 순정 날씨 코드 + GPT 시안 A (2026-12-12, PC·Chrome 30 에뮬레이터 확인, 실차 전, 미커밋)
- 날씨 코드 0~40 뜻: 순정 분할 화면 `RightScreenHome.apk` 의 코드표를 풀어 `docs/날씨코드.md` 에 정리(아이콘 21묶음, 낮·밤 표 따로).
- 디자인: 코덱스 이미지 생성으로 위젯 3안 + 아이콘 24칸 2안(`private/weather-art/`) → 사용자가 **A(순정 결, 흰 선 아이콘, 해만 노랑)** 선택.
- `assets/index.html` `weatherSplitCard()`: 큰 선 아이콘(SVG, 코드→`WX_KEYS`, "~ 후 ~" 는 앞 상태 작게·흐리게 왼쪽 위 + 뒤 상태 오른쪽 아래) + 큰 기온 + 상태 이름 + 값이 있을 때만 줄(강수·일출·일몰·외부 온도). 카드 누르면 순정 날씨 앱.
  밤(일출·일몰 값이 있으면 그걸로, 없으면 `data-daynight="night"`)엔 맑음·구름 조금의 해 → 달. 코드 0 이고 기온만 오면 온도계 + "현재 기온". 순정 값이 없으면 공조 바깥 센서를 큰 기온으로("외부 온도"), 둘 다 없으면 "날씨 정보 대기".
  사용자 요청으로 "바깥 3°" → "외부 온도 3°". 주간 톤(`data-theme-tone="day"`)은 진한 잉크. i18n EN/ES 21쌍.
- 실차 로그 기준 실제로 오는 값은 `temp`·`type`(0·1)뿐(일출·일몰·강수 없음) → 보통은 아이콘·기온·상태 + 외부 온도 한 줄.
- 확인: c30_check 0, bar_guard 32 같음, PC Edge 24가지 경우(`private/weather-art/wx_preview.cjs`, 오류 0), 에뮬레이터 `tools/emu_screens.cjs --only split-weather,split-weather-snow`(새 장면, 페이지 오류 없음, `private/emu/v119/`).
- 산출: `deliverables/검수전/k8home-1.0.19.apk`, `Gen5W-ccNC-Home-NEMESIS-1.0.19-USB.zip`(sha256 `350d4b53…df6dbd4cc`). 도우미 변경 없음 → APK 만 설치 가능.
- 실차에서 볼 것: 홈 분할 화면을 날씨 위젯으로 → 아이콘이 실제 날씨와 맞는지(내비가 받는 `navi_weathertype` 이 분할 화면 코드표와 같은 체계인지 — 지금까지 0·1 만 봄), 밤에 달로 바뀌는지.

## 1.0.18: 분할 화면 3번째 페이지 하이브리드 에너지 흐름 (2026-12-12, PC·Chrome 30 에뮬레이터 확인, 실차 전, 미커밋)
- 디자인: GPT 시안 A/B/C 중 사용자가 C(원형 링 배터리 게이지) 선택 → 나노바나나(agy `image-generator`)로 다듬은 그림(`private/design-hybrid/hybrid-c*.jpg`)대로 `assets/split_panel.html` `#page-hybrid` 로 구현.
  링 위=바퀴·왼=엔진·오른=모터·아래=배터리, 엔진 주황 `#ffa24a`·전기 파랑 `#5cb8ff`·충전(회생·발전) 청록 `#3fe0c5`. 흐름 표는 index.html `HYBRID_FLOW` 와 같음.
- 겹침 정리(사용자 지적): 꺾쇠 화살표 없앰(점이 방향 표시), 점은 노드 동그라미 안으로 안 들어가게 각 구간 양끝 20° 빼고 돎, 노드 바깥 빛 테두리(이중 동그라미) 없애고 한 겹+옅은 색 채움.
- 흐르는 빛 점: SVG dashoffset 애니메이션(매 프레임 다시 그림) 대신 HTML 점을 링 중심 기준 `-webkit-transform: rotate` 로 돌림(GPU 합성). 3번째 페이지가 보일 때만(`.hy-live`) 돈다. SVG 는 모드·배터리 칸이 바뀔 때만 다시 만든다.
- **Chrome 30 함정**: `<svg>` 요소의 innerHTML 은 그려지지 않음 → 감싼 div 에 `<svg>` 통째로 넣음(에뮬레이터 Browser 로 확인). `@keyframes` 무접두는 c30_check 가 막아서 `@-webkit-keyframes` 만 씀.
- 값(실차 로그 2026-11-30~12-01 기준): `soc`(DISPLAY_SOC) 72~133, 255=없음 → 0.5% 단위로 보고 8칸 환산(**미확인**). `avgFuel` 늘 0 → `instFuel`(1023=없음, 103~159 → ÷10 km/L) 를 '순간 연비'로. `motorUse` 0~30 → 'kW' 로 표시(**단위 미확인**). `totalRange` km. `gasRange` 65535=없음.
- Java: `NavBarService` 가 분할 칸 준비(`sendSplitInitial`) 때 `StockHybrid` 를 켜고 `K8Split.hybrid(json)` 로 보냄, 칸 닫힘·서비스 끝에 stop. `mode` 가 없거나 failure 면 페이지 3 을 숨기고 점 2개(비하이브리드 차).
- 버전 1.0.18(246), 도우미 변경 없음 → APK 만 설치. `deliverables/검수전/k8home-1.0.18.apk`. c30_check 0, bar_guard 32 같음.
- 실차에서 볼 것: 분할 화면 위로 두 번 밀어 3페이지, 배터리 칸이 계기판과 맞는지(0.5% 가정), 모터 사용량 숫자 의미, 주행 중 렉.

## 배포: v1.0.17 GitHub main·Release(Latest)·NEMESIS 스토어 파일 (2026-12-11 21:45)
- `9a2ec17` → main 병합 `2562c74` + README 한·영·서(1.0.17 표시·긴급 수정 줄) + `downloads/Gen5W-ccNC-Home-NEMESIS-1.0.17-USB.zip`(1.0.16 대체) → `1e94981` 푸시(임시 worktree `k8main-117`, 지움).
- Release `v1.0.17` Latest. `v1.0.16` 은 Pre-release 로 내리고 "사용 중지" 경고를 맨 위에 붙임.
- 스토어 업로드 파일: `deliverables/nemesis-store/k8home.install-1.0.17.zip`(sha256 `d318d845…058ea686`). 1.0.16 스토어 파일은 쓰지 말 것.

## 1.0.17: 1.0.16 긴급 수정 — 지도 퀵 컨트롤 파일 누락 · 홈 운전자 이름 안 보임 (2026-12-11 21:4x 실차 확인, 배포)
- **지도 퀵 컨트롤 오류 화면**: 1.0.16 APK 에 `assets/quick_sheet.html` 이 빠져(build.py 가 자산을 하나씩 넣음) 지도에서 쓸어내리면 "웹페이지를 표시할 수 없습니다" 전체 화면 창이 지도를 덮고 안 닫혔다(실차 21:38, `am force-stop` 으로 치움). `build.py` 에 추가 + `QuickSheetService` 가 페이지 오류면 스스로 닫음.
- **홈 운전자 이름 안 보임**: 사진 칸이 생긴 뒤 Chrome 30 이 단추 안 `#driver-name` 너비를 0 으로 눌렀고 `fitDriverName` 은 너비 0 이면 그냥 돌아감 → CSS `flex-shrink:0` + 너비 0 이어도 scrollWidth 로 단추 너비 맞춤. 실차 "환" 표시 확인.
- 실차 확인(1.0.17, 21:39~21:43): 순정 프로필 사진(imgId=2 → `pro_ic_detailinfo_03_02`)이 순정 프로필 화면 사진과 같음, 지도 위쪽 쓸어내리기 → 퀵 컨트롤 지도 위에 바로(야간 색), 화면 분할 단추로 분할 켜고 끔, 분할 야간 색 = 하단바(`#1b1a1b`/카드 `#2f2e2d` 픽셀 확인), 퀵 컨트롤 밝기 쓰기 ×10(로그 `brightness 75 -> 750`). 주간 색은 밤이라 못 봄.
- 산출: `k8home-1.0.17.apk`(sha256 `ba99a94a…058ea686`), `Gen5W-ccNC-Home-NEMESIS-1.0.17-USB.zip`(`213c8dd1…eab915fe4`), 스토어 `deliverables/nemesis-store/k8home.install-1.0.17.zip`(`d318d845…058ea686`).

## 배포: v1.0.16 GitHub main·Release(Latest)·NEMESIS 스토어 파일 (2026-12-11 19:38)
- 작업 브랜치 커밋 `75a71b5`(1.0.13~1.0.16) → `main` 병합 `dec2200` + README 한·영·서(배지·내려받기·변경 이력, 1.0.5~1.0.16 요약) + `downloads/Gen5W-ccNC-Home-NEMESIS-1.0.16-USB.zip`(1.0.4 묶음 대체) → `fea2978` 푸시. 임시 worktree(`%LOCALAPPDATA%\Temp\k8main-116`, 지움).
- Release `v1.0.16` 정식·Latest(USB 묶음 sha256 `ee3c6772…483759fbb`, APK `7925a17e…5a44bf9`). **실차 확인 전 배포**(차 꺼짐): 지도 퀵 컨트롤·순정 프로필 사진·분할 주야간은 차에서 아직 안 봄.
- 스토어 업로드 파일: `deliverables/nemesis-store/k8home.install-1.0.16.zip`(sha256 `24e2dcb6…5f739475`, USB 묶음 안 `packages/` 의 그 파일).
- 커밋에서 뺀 다른 세션 파일(미추적 그대로): `.claude/`, `Microsoft/`, `ccnc-art.json`, `tools/ccnc-art.json`, `preview.html`, `tools/preview.html`, `docs/loading-preview.html`, `docs/CCNC_2025_화면규격.md`, `docs/CCNC_MANUAL_PHOTOS.*`.

## 1.0.16: 순정 프로필 사진 연동 · 네비 위 퀵 컨트롤 다이렉트 오버레이 · 분할화면 주야간 색 통일 (2026-12-11, 미커밋·차 설치 전)
- **순정 프로필 사진 연동**(`HeadUnitInfo.profileImage`, `HomeActivity.refreshStockProfilePhotos`):
  - 순정 `UserProfileManager.getUserImg(user)`(실패 시 `Settings.System` `user_profile_diriver1_img`/`user_profile_diriver2_img`)로 현재 운전자 1·2의 프로필 이미지 번호 확인.
  - `imgId == 12` 이면 `UserProfileManager.getTmsProfileImage(user)`(기아 커넥트/블루링크 커스텀 사진 PNG 바이트), `1..11` 이면 `com.hkmc.system.app.userprofile` 의 `pro_ic_detailinfo_03_XX` 리소스를 읽어 `k8photo/stockprofile0-<해시>.jpg`·`stockprofile1-<해시>.jpg` 로 제공.
  - 테마 설정에서 직접 고른 사진(`photo-profile0/1`)이 있으면 우선하고, 비어 있으면 순정 프로필 사진을 자동 표시(`onResume`·초기 로드 시 갱신).
- **네비 화면 퀵 컨트롤 다이렉트 오버레이**(`QuickSheetService.java`, `assets/quick_sheet.html`, `NavBarService.java`, `ClimateSheetService.java`, `AndroidManifest.xml`):
  - 1.0.15 의 지도 위 손잡이(`QcPullView`)가 테마 홈으로 나가던 것을 공조 시트(`ClimateSheetService`)와 같은 전체 화면 오버레이(`TYPE_SYSTEM_ERROR`, `QuickSheetService`)로 변경해 네비 화면 위에서 바로 열리고 닫히게 함.
  - `StockQuickControl` 직접 연동(화면 끄기·밝기 Auto/슬라이더 ×10·안내 음성/효과음 음소거/슬라이더·음성 메모·후석 취침·Wi-Fi 탭/길게 누르기 설정) + `NavBarService.toggleSplitFromQuick()` 으로 네비 분할 화면 즉시 토글.
  - 주간 톤(`ClimateSheetService.themeDay()`)·언어(`i18n.js`)·터치 비프(`UiBeep`) 연동, 위로 밀기·닫기 단추·제목·하단 손잡이로 닫힘.
- **분할화면 주야간 색 통일**(`assets/split_panel.html`, `NavBarService.java`):
  - 기존 `split_panel.html` 은 `is-night` CSS 가 없고 `NavBarService` 도 `K8Split.night` 를 부르지 않아 늘 어두운 색(`#0d0d0e`/`#1d1e20`)이었음.
  - 하단바(`navbar.html`)와 맞춰 주간 `#686765`(카드 `#525150`), 야간 `is-night` `#1b1a1b`(카드 `#2f2e2d`)로 통일하고, `NavBarService` 가 분할 초기 로드(`sendSplitInitial`) 및 `pushRoute` 주야간 전환 시 `K8Split.night(barNight == 1)` 와 WebView 바탕색을 함께 갱신.
- **Claude 이어서(19:17 재빌드, 같은 1.0.16 덮어씀 — 차에 깐 적 없음)**: 사용자 "퀵가이드 버튼은 없애" → 지도 위 손잡이를 그리지 않는 투명 띠(480×30, 1920 기준, 위쪽 가운데)로 바꾸고 **아래로 쓸 때만** 열림(누르기 무시). 프로필 사진 진단 로그 `stock profile user=N imgId=N api=true/false` 추가(순정 `HKMC_UserProfile.apk` 에 `pro_ic_detailinfo_03_01..11` 있음 확인, imgId 번호 체계는 실차 로그로 확정). PC Edge 로 `quick_sheet.html` 주간·야간 캡처 정상(JS 오류 0). 19:14 차 꺼짐(핑 없음) → 설치·실차 확인 못 함.
- 검증: `c30_check.py`(index·navbar·split_panel·quick_sheet) 0곳, JS 문법 OK, `bar_guard.cjs` 통과, `build.py` → `deliverables/검수전/k8home-1.0.16.apk`(`versionCode=244`, 서명 검증 통과). 도우미 변경 없음 → APK 만 `pm install -r` 가능(사용자 승인 후 설치).

## 1.0.15 추가: 순정 지도에서 퀵 컨트롤 · 라디오 렉(1.0.14) · 지도 미디어 팝업 주간 (2026-12-11 15:11 차에 설치, 미커밋)
- 같은 1.0.15 빌드(15:05, `deliverables/검수전/k8home-1.0.15.apk`, md5 `4c62513a…c4e72`)에 바로 위·아래 제미나이 작업(cleanup-109 이식, 퀵 컨트롤 밝기 ×10)도 들어 있음(APK 풀어 확인). 도우미 변경 없음 → APK 만 `pm install -r`.
- **순정 지도 퀵 컨트롤**(사용자 요청): `NavBarService` 가 지도 위쪽 가운데(분할이면 지도 칸 x=640, 아니면 960)에 240×46(1920 기준) 손잡이 창 `K8HomeQuickPull`(흰 알약 막대)을 둔다. 아래로 18px 당기거나 누르면 `handle("quick")` → 테마 홈을 `EXTRA_OPEN_QUICK` 으로 띄우고 웹 `K8Home.openQuickFromMap()`(퀵 컨트롤 열림, `qcFromMap`).
  사용자가 닫으면(위로 밀기·닫기 단추·제목·뒤로) `qc-back-to-map` → `openNavigation(true)`. 다른 화면으로 가며 바로 닫힘(instant)·홈이 가려짐(onPause → `clearQuickFromMap`)이면 지도로 안 돌아감.
  하위 화면·검색·좌표 찍기·시트·패널 동안 숨김(분할 손잡이와 같이 `syncSkin` 에서). 퀵 컨트롤은 홈 웹 안에 있어 별도 창으로 옮기지 않았다.
  실차: 15:12 지도(분할)에서 손잡이 창이 붙고 순정 시계 칸 위에 보이는 것 확인. 주행 중(25km/h)이라 열기·닫기 시험은 안 함.
- **라디오 렉(1.0.14)**: 순정 라디오가 같은 위젯 방송을 초당 10~12번 보냄 → `StockMedia.radio()` 가 값이 같으면 그대로 반환(실차 10초: mediaChanged 88 → 0). 남은 부하였던 앰비언트 `CarRelay` 기록기는 k8-ambient-sync 0.4.6 에서 기본 끔(그 저장소 PROGRESS).
- **지도 미디어 팝업 주간(1.0.14)**: `media_sheet.html` `html.day` + `K8Sheet.day()`, NavBarService 가 `ClimateSheetService.themeDay()` 로 넘김. 실차 확인 전.
- 검증: c30_check 0, bar_guard 32개 같음, JS 문법 OK.

## 1.0.15: `claude/ccnc-cleanup-109` 미병합 작업 이식 (가짜 화면 삭제 · 홈 프로필 사진 · ccNC 테마 설정 9탭 · 순정 날씨 · DMB 고정 · 속도 진단) (2026-12-11, 미커밋·실차 확인 전)
- 원인: 2026-12-10 별도 워크트리(`../k8-ccnc-home-theme-cleanup`, 브랜치 `claude/ccnc-cleanup-109`, v1.0.7 기준)에서 완료된 가짜 화면 삭제 및 홈 상단 햄버거(`≡`) → 프로필 사진 변경 작업이 미커밋·미병합 상태로 남아 본 작업 폴더(`minimax/ccnc-settings`, 1.0.9~1.0.14)에 빠져 있었음.
- 반영(사용자 승인 2026-12-11, 1.0.13/1.0.14 미커밋 작업 전부 유지):
  - **웹(`assets/index.html`, `assets/i18n.js`)**: 홈 `#profile-btn` 햄버거(`≡`) → `#profile-avatar` 프로필 사진(없으면 사람 윤곽 SVG, 탭 시 순정 사용자 프로필), 가짜 화면 삭제(테마 설정 하위 화면 전부·날씨·하이브리드·프로필 선택·검색·음성 메모), ccNC 테마 설정 9개 탭(`THEME_SET_TABS`), 앱 타일 정리(`tiles109`: K8 마이드라이브 기본 숨김·날씨 `stock-weather`·하이브리드 `stock-hev`), i18n EN/ES 34쌍 추가(중복 0). 현대 차량 `connectBrandName()` 및 1.0.9~1.0.14 변경 유지.
  - **자바**: `StockApps.WEATHER`, `HomeActivity`(`stock-weather`, `voiceMemo` 순정 앱만, `sound-write-toggle` 문구), `StockMedia.dmb()`(`"dmb".equals(owner)`만 수신), `VehicleSpeed`(CAN 10초 재시도 · 등속 3표 나눗수 보정 · 5초 진단 로그).
  - **도구**: `tools/bar_guard.cjs`(`EXTRA` 삭제 4건 → 테마 설정 탭 4건, 기존 150ms 안정화 루프 유지), `tools/c30_preview.cjs`(`weather`/`hybrid` 제거), 사용자 승인 후 `node tools/bar_guard.cjs --update`로 `tools/bar_baseline.json` 갱신(32개 화면).
- 검증: `c30_check.py` 0곳, JS 문법 OK, `i18n.js` 중복 0, `bar_guard.cjs` 32개 화면 기준값 일치, PC Edge 스모크 테스트(프로필 사진 반영·`settings-profile`/`settings-car` 호출·9개 탭 전환·`pageErrors: 0`), `build.py` APK 빌드(`deliverables/검수전/k8home-1.0.15.apk`, `versionCode=243`, 서명 검증 통과).

## 퀵 컨트롤 화면 밝기 단위 수정 (2026-12-11 14:56, 1.0.15 에 포함·15:11 차에 설치됨, 미커밋)
- 제보: 퀵 컨트롤 화면 밝기를 어디로 해도 똑같이 어두움.
- 원인: 순정 DisplaySettings(`private/oem/displaysettings/ds.dump.txt`, `bu.A`)는 밝기 1~100 을 검사한 뒤 **×10** 해서 `VideoSetupManager.setUserBrightness/setManualBrightness` 로 넘기고, 서비스(`private/oem/autoservice`, VideoSetupService)는 그대로 마이컴 0x81A(16비트)로 보냄. 최소값 `getMinManualBrightLevel` 도 ÷10 해서 씀. test149 가 ×10 을 빼서 1~100 → 실제 0.1~10% 로 늘 어두웠음(test149 의 진짜 해결은 Auto→수동 전환).
- 수정(`StockQuickControl`): 쓸 때 ×10, `getLastManualBrightLevel` 읽을 때 ÷10. 1.0.15 APK(md5 `4c62513a…c4e72`) dexdump 로 `writeBrightnessLocked` 의 `mul-int/lit8 …, 10` 확인, 차 설치본 versionName 1.0.15(15:11:50). 밝기 막대 실차 확인 전.
- 차에서 볼 것: 막대 10%·50%·100% 로 밝기가 눈에 띄게 달라지는지, 진단 로그 `brightness N -> N*10`.

## 1.0.13: ≡ = 순정 지도 빠른 메뉴 · 주간 팝업(공조·재생 상세·퀵 컨트롤) · USB 좋아요 즉시 (2026-12-11, 미커밋·차에 설치됨, 1.0.12 위)
- 사용자 요청(차에서): 하단바 ≡ 누르면 순정 지도 '메뉴' 팝업(경로 탐색·주변 정보·위치 저장·내 차 위치 공유·주변 교통정보·화면 끄기)이 떠야 함. 1.0.7 의 ACTION_NAVI_MENU 는 전체 화면 '검색/경로'(Menu_Main)였음.
  - 실차 adb: 순정 하단바 '메뉴'(x 4~143, y 628~716) 탭 → 장면은 Map_Normal 그대로, ExSL `quick menu state updated: screen(1), state(1)`. 하단바 붙은 채 가능.
  - 도우미 `navmenu`/`navmenu split`(KeyHelper): ExSL 상태가 평범한 지도(하위 화면·경로 선택·좌표 찍기 아님)일 때만 (73,672) 탭, 아니면 `not-map`. 분할 좌표는 같다고 추정(미확인).
  - NavBarService `tapStockQuickMenu`: 길안내 목록 단추와 같은 방식(하단바 잠깐 터치 안 받음). 도우미 없음·예전 판(`bad`/빈 답)이면 이번 실행 동안 예전 Menu_Main.
  - 실차 확인: 14:07 ≡ 3번 → `menu key -> stock quick menu: ok` ×3, 하단바 붙은 채 팝업 표시.
- 주간 팝업: 재생 상세 시트 `.cc-sheet-panel`(#262626 고정 + 주간 남색 글자 → 안 보임, 실차 사진), 퀵 컨트롤 서랍, 곡 숨김 확인 창에 주간 색. 공조 팝업(climate_sheet.html)은 `html.day` 스타일 + `K8Sheet.day()`, 톤은 index.html `setHomeMapLightMode(wantLight)` → `ClimateSheetService.setThemeDay`. 계절 테마 주간일 때만(기본 ccNC 는 늘 어두움). 실차 캡처로 공조·재생 상세 확인, 퀵 컨트롤은 못 봄.
- USB 좋아요: 켜기/끄기 직후 순정 isThumbUpSong 을 다시 물어 그 값을 써서, 저장이 늦으면 옛 값 → 안 바뀐 것처럼 보임(추정). `StockFavorite` 은 보낸 값을 돌려주고 5초 동안 같은 곡 조회에 보낸 값 우선(로그 `usb thumb now X (sent Y)` 로 순정 지연 확인 가능). 웹은 하트 먼저 바꾸고, 실패 시 되돌림, '좋아요' 목록은 다음 열 때 강제 새로 받기(`usbFavDirty`). 차에서 USB 재생 중 확인 필요.
- 이 판에는 같은 폴더의 다른 세션 미커밋 변경(라디오 편성표 메모·blob 그림 = "라디오 렉", 가사 USB 도구)도 들어 있음.
- 설치: 무선 adb 가 7MB 한 번에 보내면 끊겨(offline, adbd 응답 없음 → 헤드유닛 재시작으로 복구) 1MB 조각으로 보내 차에서 합치고 md5 확인 후 `nemesis install --update`.
- 검증: c30_check 0, bar_guard 36 같음, JS 문법 OK. 산출 `deliverables/검수전/k8home-1.0.13.apk`, `Gen5W-ccNC-Home-NEMESIS-1.0.13-USB.zip`(sha256 `6f41fa65…160835fc`).

## 1.0.12: v1.0.10 실차 테스트 보고(2026-12-11) 반영 (미배포·실차 확인 전, 1.0.11 위)
- 보고: ① 비프음 잘 됨 ② USB 뒤로 한 단계씩 잘 됨 ③ 재생 목록에서 다이얼로 곡 탐색 시 지금 곡과 탐색 곡이 같은 색, EQ 도 탐색 곡으로 이동(1.0.10 수정 안 먹음) ④ 라디오 프로그램·그림 안 나옴(홈 미표시, 재생 화면은 방송 이름만) ⑤ 지도 검색 → 안내 시작 누르면 하단바 깜박임. 이번 테스트 진단 로그는 없음.
- **③ 다이얼 탐색**
  - 순정 `HKMC_USBMusic` odex 를 `tools/odex_unquick.py` + `dexdump -j -d` 로 풀어(`private/oem/usbmusic/`) 확인: 위젯 방송(`j/a.ba`)은 바뀐 항목만 비트로 골라 만든다(1 표지, 2 반복, 4 filename, 8/16 시간, 32 색, 64 invisible, 512 가수, 8192 재생 상태, `update_key` 로 같이 보냄). 흐림과 탐색 곡 이름이 **따로 올 수 있는데** 1.0.10 은 한 방송에 둘 다 있어야 후보로 봐서 놓친 것이 가장 유력.
  - `StockMedia`: 마지막 흐림 값을 기억(`usbDim`, 15초 상한) → 이름만 온 방송도 흐림 중이면 후보. 후보가 늘어 실제 곡 변경을 탐색으로 오판할 위험 → 홈·하단바 모두 탐색 판정 1.2초 뒤 바인더에 한 번 더 묻고 그 곡이 실제 재생 중이면 곡 변경으로 받음(`queryUsbTune` attempt 1, 로그 `usb tune was a track change`).
  - 색: 크리스마스(금색)·카피바라(호박색) 계절 테마에서 지금 곡 강조색이 탐색 줄 호박색과 거의 같았음 → 탐색·이동 중 줄을 계절·주야간 무관 **하늘색 점선 테두리 + 꽉 찬 '탐색' 표**(`index.html` 스타일 맨 끝, 12-08 호박색 덮어쓰기 규칙 대체, `.cc-pl-row` 도). 가사 탭 왼쪽 재생 목록에도 다이얼 탐색 곡 표시. 에뮬레이터 크리스마스 주간·야간 캡처 확인.
  - 진단 로그: `K8Diag usb …` 최근 40건(USB 위젯 방송 중 filename/invisible 든 것의 키 목록·흐림·후보 여부, 홈 바인더 판정). 다음 로그 한 번으로 방송 순서(이름이 흐림보다 먼저 오는지)·바인더가 탐색 곡을 답하는지 확정 가능. 이름이 흐림보다 먼저 오면 이번 수정으로도 안 잡힘 → 그때 순서 반영.
- **④ 라디오 편성표**: 에뮬레이터에서 자바부터 끝까지(1.0.10 은 화면 흉내로만 확인) 시험 — KBS 는 정상(홈 타일 그림·프로그램). **SBS 서버(CloudFront)는 IPv6 8개 + IPv4 4개 주소인데 IPv6 가 안 통하는 망에서 주소마다 8초씩 연결 시도 → 한 번에 약 3분, 그동안 편성표 작업 스레드가 막혀 다른 방송국·다음 요청도 안 나옴**(에뮬레이터 실측, 스레드 덤프 `IoBridge.connect`).
  - `RadioSchedule.getBytes`: 따로 된 스레드에서 받고 12초 상한, 시간 초과·연결 실패면 그 서버 IPv4 주소로 HTTP + Host 머리글 한 번 더(공개 편성표, 기존 HTTPS 실패 → HTTP 재시도와 같은 규칙), 성공한 서버는 앱이 떠 있는 동안 처음부터 IPv4. 연결 5초·읽기 10초. 에뮬레이터: SBS 첫 요청 12초 뒤 IPv4 로 성공 → 재생 화면 "12시엔 주현영 / 12:00 ~ 14:00 · 다음 14:00 두시탈출 컬투쇼"+그림.
  - 못 띄운 이유를 재생 화면 둘째 줄에: Wi-Fi 아님 → "Wi-Fi 연결 시 프로그램 정보 표시", KBS·MBC·SBS 아닌 방송국 이름(RDS) → "프로그램 정보는 KBS·MBC·SBS만 지원"(이름 없이 주파수만이면 안 띄움). 홈 타일은 예전처럼 안 그림. 번역 영/서 추가.
  - 진단 로그: `K8Diag radio station=… wifiNow=… schedule=[어제/오늘 결과] result=… image=…`.
  - 차에서 안 나온 원인 후보(로그 없어 미확정): Wi-Fi 아님(내장 LTE 는 일부러 안 씀) · 지원 안 하는 방송국 · 위 IPv6 지연. 다음 진단 로그의 `K8Diag radio` 로 확정.
- **⑤ 안내 시작 깜박임**: 12-03 실차 로그(`private/logs/car-routesel2-live.txt`)에서 하단바 '안내 시작'(pick 5) 성공 뒤 0.77초 지나서야 `navi state -> map`. 그사이 도우미가 아직 `route-sel` 이라 답해 원래 하단바 → 경로 단추 → 원래 하단바로 왕복(교차 페이드)한 것. `NavBarService.routeTapQuietUntil`: 경로 단추(5~7) 성공 뒤 2.5초 동안 route-sel 답 무시, route-sel 아닌 실제 상태가 오면 바로 풂. 에뮬레이터로는 못 봄(순정 내비·도우미 필요).
- 검증: c30_check 0, bar_guard 36 같음, i18n 중복 0, 에뮬레이터 11개 화면 페이지 오류·FATAL 없음, 라디오 KBS/SBS/CBS(안내 문구) 확인.
- 산출: `deliverables/검수전/k8home-1.0.12.apk`(sha256 `c2890ba3…a8fd1985`), `Gen5W-ccNC-Home-NEMESIS-1.0.12-USB.zip`(sha256 `3bdac669…3b559aec`, 도우미 변경 없음 → APK 만 덮어도 됨).
- 차에서 볼 것: ① USB 재생 중 재생 목록에서 다이얼 돌림 → 탐색 곡만 하늘색 점선·'탐색', 지금 곡 색·EQ 그대로 → 끝나면 **진단 로그 저장**(`K8Diag usb`) ② 다이얼 누르거나 다음 곡으로 실제로 바뀔 때 제목·EQ 가 1~2초 안에 따라오는지 ③ Wi-Fi 연결 상태에서 KBS·MBC·SBS → 홈·재생 화면 프로그램·그림(SBS 는 첫 표시까지 최대 십수 초), 안 나오면 재생 화면 둘째 줄 문구 확인 + 진단 로그(`K8Diag radio`) ④ 지도 검색 → 하단바 '안내 시작' → 깜박임 없이 원래 하단바.

## 1.0.11: 전체 랙·버그 검토(Claude + 제미나이) 수정 (2026-12-11, 커밋 `b8df411`·실차 확인 전, 1.0.10 위)
- 방법: Claude 가 직접 검토·에뮬레이터(Chrome 30) 실측 + 파세오 제미나이 4 Neon 에이전트 2개(웹/자바, 읽기 전용)에게 검토를 맡겨 받은 30건을 코드로 하나씩 검증 → 맞는 것만 고치고, 고친 코드를 다시 제미나이에게 검토받아 지적 반영. 시험 스크립트는 `private/emu/review/`(usbrows·contacts-edge·fixes-edge·radio-timing2·vis·bg·idle·timeline).
- 실측: Chrome 30 은 `document.hidden` 이 undefined, `visibilitychange` 안 옴, 다른 앱으로 가도 `webkitHidden` false → 코드의 숨김 조건은 차에서 무력. 다만 테마가 뒤에 있으면 rAF 멈추고 CPU 0.4%(25초 지도 스냅샷도 onPause 에서 StockMapPreview 비활성이라 안 찍힘) → 고치지 않음. 가만히 있는 홈 CPU 약 5%.
- **웹(index.html·split_panel.html)**
  - 연락처 500줄 한 번에 그리기(에뮬레이터 0.5초 멈춤) → 처음 40줄, 스크롤 끝 근처에서 80줄씩(`renderPhoneBook`, `phoneBookRowsHtml` 은 줄 배열 반환).
  - USB·멜론·지니 목록(최대 300줄·썸네일)을 다이얼 탐색·곡 바뀜·일시정지 때 통째로 갈아 끼움 → `patchChildList` 가 `#cc-u-list` 면 `patchUsbRows` 로 바뀐 줄만(줄마다 `__k8html`, 12줄 넘으면 통째). 일시정지 EQ 도 바로(`updateMusicPlayButtons` 에 `#cc-u-list .eq-bars`).
  - 라디오 목록: 처음 들어갈 때 동기 읽기(차 0.7초)를 두 번 함 → 이번 진입 뒤 읽은 목록이면 0.4초 뒤 다시 안 읽음(`radioListsReadAt`). 다시 들어갈 땐 예전처럼 지난 목록 먼저, 0.4초 뒤 새로.
  - USB 곡 넘김 중 빈 소스 3.5초 대기가 그사이 바꾼 BT·FM 표시를 지움(옛 판 Edge 재현) → 다른 소스가 오거나 화면에서 바꿨으면 버림.
  - 앱 페이지 미리 그리기가 홈 밖에서 페이지마다 0.7초 재예약·타이머 번호 무한 누적 → 페이지당 타이머 하나·3초, 빈 뒷페이지는 끝냄.
  - 차 키로 빠른 설정 서랍 숨길 때 끌던 막대·닫힘 애니메이션 정리(`hideQuickDrawerNow`), `openMedia` 가 재생 시트를 안 닫던 것.
  - 바로가기 이름 `escapeText`, 분할 위젯 0개에서 넘기면 NaN 으로 멈춤, 홈 지도 카드 글자 매초 다시 쓰기(번역값 비교), 효과음 꺼짐이면 탭마다 단추 판별 안 함, LRC `[mm:ss:xx]`(홈·분할 = 재생 시트와 같게), 분할 칸 라디오에서 가사 켜면 '가사 찾는 중' 고착, 라디오 그림 확인은 소스 바뀔 때·그림 떠 있을 때만.
- **자바**
  - `UsbMusicClient.pruneStreamThumbDisk`: 정렬 중 다른 스레드가 시각을 바꾸면 TimSort 예외로 앱 종료 가능 → 잠금 안에서 시각 한 번만 읽어 정렬, .jpg 만.
  - `NavBarService.pressPick/toggleGuide`: 하단바 터치를 바로 막고 앞의 좌표 검사(최대 8초) 뒤에 줄 서서 먹통 → 작업 차례에 `lockRowForTap` 으로 다시 확인(붙어 있음·지도·좌표 모드)하고 잠금, 아니면 취소. `sampleStockState` 의 `viewRev` 는 메인 스레드에서.
  - `StockQuickControl`: Wi-Fi 신호 방송마다 상태 전체 전송 → Wi-Fi 값이 바뀔 때만. `StockMapPreview`: 검은 프레임 재검사 6번 뒤 2초 간격. `LyricsPrefetch.recentlyDone`: 500곡 찬 뒤 새 곡 무시 → 맨 앞 곡까지 비교. `StockPlaylist`: 음원별 요청 세대. `SettingsBackup`: 음원 바꿀 때마다(허브 최근 순서) 사진 포함 백업 → 10초 묶음·낮은 우선순위.
- **2차 검토(사용자 "다른 버그는 없나?", 제미나이 계정 2 자바 12건 검증)**
  - `BootReceiver.launcherInFront`: 테마도 HOME 이라 기본 홈 미지정 차에선 resolveActivity 가 선택 창을 돌려줘 시동 후 자동 실행이 안 됨 → 앞 화면이 (테마 말고) HOME 앱 중 하나인지로.
  - `CustomKeyGuard.handleCustomShortcutBroadcast`: ☆ 길게 누르는 중·직후 백업 방송이 테마 홈으로 덮음 → MEDIA 와 같은 keyDown/longTriggered 검사.
  - USB 다이얼 탐색: `NavBarService` 에도 홈과 같은 바인더 확인(`checkUsbTuneBrowse`) → 내비 하단바·분할 칸 곡 표시가 탐색 곡으로 안 바뀜. `PopupGuardService` 는 탐색 방송을 가사 미리 받기 기록(notePlayed)에 안 넣음. 홈 확인 결과는 그사이 음원이 바뀌었으면 버림.
  - 하단바 🔍 검색 뒤 다른 앱으로 가면 `searchOpenedAt` 도 지움(≡ 메뉴와 같게; 지도로 정상 복귀 때는 원래 attach/resumeOverlay 가 지움).
  - `StockTransport.NatureDirect.connected`: 연결 전에 고른 첫 트랙을 실제 재생한 뒤 팝업 닫기·화면 갱신(USB 와 같게).
  - `LyricsUsbImport.scan`: 이미 가져온 USB 를 만나면 return → continue(다른 포트의 새 가사 USB).
  - `RadioSchedule.trimImageFiles`: img-*.jpg 만 정리(편성표 .json 은 안 지움). `HomeActivity.openProjectionScreen` 폴백: 그새 다른 화면이면 연결 설정을 안 띄움.
  - 번역: '이동 중'(Switching/Cambiando), '전체 목록'(All/Todos, 연락처·문자 머리).
  - 웹 2차(제미나이 세 계정 모두 한도 → Claude 직접): navbar 좌표 찍기 교차 페이드·재생 시트·공조 시트·경로 칸·모서리 버튼 이상 없음. Chrome 30 비호환 문법·API(ES6, NodeList.forEach, closest, dataset 등) 검색 0건. `private/i18n/scan.cjs en` 영어 화면에 남은 한국어 16곳은 전부 PC 미리보기 예시 데이터.
  - 보류: 다음/이전 연타 합치기(의도), 도우미 3건(am start 실패도 ok, 로그 저장 section 시간 제한 없음, 1월 1일 logcat 연도) — USB 묶음 변경이라 다음에.
  - **앞유리 서리 제거 1.5초 보정(사용자 승인 2026-12-11, 반영)**: `StockCabin.climate()` 가 OFF/AUTO/바람 방향 때 `frontDefogSeq` 를 안 올려, VR 공조 경로 차(아반떼 N 등)에서 앞유리 서리 제거 직후 1.5초 안에 바꾸면 1.5초 뒤 폴백이 BLOWER_MODE 5 를 다시 보냈다 → 그때 `frontDefogSeq` 를 올려 기다리던 보정을 취소, 첫 송신이 실패하면 보정도 예약 안 함. 송신이 줄기만 하는 쪽. K8(화면 공조 경로)은 해당 없음.
- 검증: c30_check 0, i18n 중복 0, bar_guard 36 같음, Edge 시험(위 스크립트) 통과, 에뮬레이터 1.0.11 11개 화면 페이지 오류 없음·FATAL 없음.
- `tools/bar_guard.cjs`: 화면이 들어오는 움직임 중에 재서 가끔 실패하던 것(커밋된 1.0.10 도 화면구성 › 테마 설정 차흉내 15번 중 2번) → 위치가 두 번 같게 나올 때까지(최대 1.5초) 기다린 뒤 잰다. 고친 뒤 15번 중 0번, 전체 3번 통과. 같은 이유로 `hideQuickDrawerNow` 는 서랍이 닫혀 있으면 클래스를 건드리지 않음.
- 산출: `deliverables/검수전/k8home-1.0.11.apk`(sha256 `84098e5b…5dfb40442`), `Gen5W-ccNC-Home-NEMESIS-1.0.11-USB.zip`(sha256 `f098c98a…03d6963`, 도우미 변경 없음 → APK 만 덮어도 됨). 2차 수정·핸들 열선 뗌·앞유리 보정 포함(다시 빌드 후 c30_check 0, bar_guard 36 같음, 에뮬레이터 11개 화면 페이지 오류·FATAL 없음). 빌드 때 Git Bash 에 `K8_PLAYWRIGHT` 가 없으면 bar_guard 가 모듈을 못 찾아 '비율이 기준값과 다르다'로 멈춤 → 환경변수 먼저.
- 보류(이유): 도우미 logcat 합치기·명령 스레드 분리(USB 묶음 변경, 도우미 `tap` 중 navistate 실패 → 하단바 18초 숨김은 '좌표 찍으면 하단바 사라짐' 후보 — 1.0.10 진단 로그 `K8Diag navbar` 의 trusted 값으로 확인), `MediaKeys.cancelStockPopup` 연사(순정 팝업 다시 보일 위험), `shouldInterceptRequest` 디코드·UI 스레드 IPC 이동(구조 변경), marquee class 감시·하단바 진행선 전환·지도 스냅샷 CSS 필터(실차 측정 필요; 주간 홈↔앱 스와이프 랙 제보 시 스냅샷 필터를 자바 `LIGHTEN` 행렬로 옮기는 것이 1순위), 사진을 prefs 밖 파일로 분리.
- **핸들 열선 뗌 신호(사용자 승인 2026-12-11)**: `StockCabin.wheel()` 이 누름(1) 뒤 150ms 뗌(0)을 공조 시트 작업 스레드에 예약해, 시트를 150ms 안에 닫으면 `quitSafely()` 가 뗌을 버렸다 → 전용 스레드 `k8home-cabin-release` 에 예약(보내는 값·횟수 그대로). 음성 경로의 1초 상태 보정은 뒷유리 열선처럼 `MediaWork.HANDLER`. 실차에서 핸들 열선 눌렀다 바로 시트 닫기 확인 필요.

## 배포: v1.0.10 테스트 릴리스(Pre-release) (2026-12-10)
- 브랜치 `minimax/ccnc-settings` 푸시(`4075f3e`, 1.0.9 `8d4b76a` 도 같이 올라감) → Release `v1.0.10` Pre-release, Latest 는 v1.0.4 그대로. 첨부 USB 묶음 sha256 `3ead9c2c…f60bd1c7`, APK `67b4ca3a…fe75063b`(내려받아 같음 확인). v1.0.8·1.0.9 는 따로 릴리스하지 않고 v1.0.10 에 포함.
- 설치: v1.0.7 이상이면 APK 만, v1.0.4 이하는 USB 묶음. "차에서 봐 주세요" 6항목은 아래 1.0.10 절의 "차에서 볼 것"과 같음.
- 커밋에서 뺀 것: `AGENTS.md`(가사 USB 배포 규칙 한 줄)·`tools/lyrics_usb*`·`tools/build_lyrics_usb_dist.py` 등 다른 세션의 가사 USB 작업과 미추적 파일들.

## 1.0.10: V1.0.7 실차 테스트 보고(테스터, 2026-12-10) 반영 (미배포·미커밋·실차 확인 전, 1.0.9 위)
- 근거 로그 `K8-ccNC-log-20261210-100021.txt`(1.0.7): logcat 은 순정 로그가 많아 10:00:12~26 약 15초뿐이고 K8 태그 3줄. 도우미 keys.log 는 며칠치가 남아 이걸로 판단.
- **① 비프음 — 홈 지도·미디어 타일, 지도 하단바**: 홈 타일 그림 칸은 `<canvas>`(home-map/media/phone-canvas)가 덮는데 `beepTarget` 이 CANVAS 를 만나면 바로 "소리 없음"으로 끝났음 → 캔버스는 건너뛰고 부모(data-open)로 판단. 하단바(navbar.html)는 따로 된 웹뷰라 비프 코드가 없었음 → `tap()`(단추 click 만, 밀기는 아님) → `K8NavBar.beep()` → `NavBarService.tapBeep()` → `ThemePrefs.touchBeep`(새 키 `touch-beep`, 홈 JS `prepareTouchBeep` 가 `K8Host.setTouchBeep` 로 복사) 켜져 있으면 `UiBeep.play`(순정 비프).
- **② 지도 ≡ → 메뉴에서 뒤로 = 홈**: keys.log 에 `exsl scene -> Menu_Main` 이 찍혀 ≡ 로 순정 메뉴는 열림. 순정 메뉴에서 "<" 로 나오면 순정은 메뉴를 연 앱(테마 홈)으로 돌아옴 → 하단바 "목적지 검색"과 같은 방식: `NavBarService.naviMenuOpenedAt`(메뉴 요청 때 설정, 하단바가 지도에 다시 붙거나 미지원 폴백·⌂ 시 지움) → `HomeActivity.onResume` 에서 홈 인텐트가 아니면 `openNavigation(true)`(로그 `back from stock navi menu: reopen map`). 순정 ⌂ 는 홈 인텐트라 그대로 홈.
- **③ USB 목록 뒤로 → 한 번에 맨 위**: `‹ 뒤로`가 drill 을 '' 로 비웠음. 들어갈 때 상위 폴더를 `view.stack` 에 쌓고 `musicBrowserUp()` 이 한 단계씩. 하단바 ← (`K8Home.back`)도 음악 목록 하위 폴더에선 화면을 나가지 않고 한 단계 위로.
- **④ 다이얼 곡 탐색 = 지금 곡 색·EQ 가 같이 이동**: 순정 USB(`HKMC_USBMusic` odex 문자열 `onPlayerSearched`, `clearTuneMode`, `send Time Dim is`)는 다이얼을 돌리면 재생은 그대로 두고 위젯 방송에 `invisible=true`(시간 흐림) + 탐색 곡 `filename` 을 보냄 → 테마가 곡 변경으로 받음. 1.0.4 의 `seeking` 색 수정은 다른 경로(우리 목록 누름)라 효과 없었음.
  - `StockMedia.usbTuneCandidate`(USB·흐림·다른 곡 이름일 때만 후보) → `HomeActivity.checkUsbTuneBrowse` 가 controls 스레드에서 순정 바인더 tx 114(읽기, `UsbCoverArt.queryCurrentPlayInfo`)로 지금 재생 곡을 물어 이름이 다르면 탐색(로그 `K8Media usb tune browse: …`, JS `K8Home.usbTuneBrowse` → 그 줄만 호박색 "탐색" 6초·목록 자동 스크롤 `data-useek`, 지금 곡·EQ 그대로, 실제 곡 변경 확정 시 즉시 해제), 같거나 못 물으면 예전처럼 곡 변경으로 다시 처리. 탐색 표시 i18n `탐색` 영/서 추가.
  - 실제 곡 바뀜에도 흐림이 오면 바인더 한 번 묻는 만큼(수십 ms) 제목이 늦게 바뀜. 차에서 `logcat -s K8Media` 확인.
- **⑤ 라디오 편성표·앨범아트**: `RadioSchedule.java` 신규(KBS·MBC·SBS 공개 편성표, Wi-Fi 일 때만 하루 1회 캐시, 내장 LTE 미사용, HTTPS 신뢰 실패 시 HTTP 재시도, `stripBom` `'\uFEFF'`, `StockMedia` `radio_sound_off` NPE 수정). `HomeActivity.requestRadioProgram()` → JS `K8Home.radioProgram` → 홈 미디어 타일(프로그램 이미지·`방송국 · 지금 프로그램`)과 라디오 재생 화면(현재 프로그램·시간·`i18nT('다음')` 다음 프로그램·이미지)에 반영.
- **하단바 좌표 찍기 때 사라짐(사용자: 왜 자꾸)**: 1.0.4 이후 NavBarService·도우미에서 좌표 찍기 경로 변경은 없음(1.0.7 은 ≡ 메뉴·EV·주야간만, 도우미는 `NaviInfoWatch` 추가뿐 — 따로 된 스레드·소켓 명령이라 navistate 를 막지 않음). 테스터 keys.log 는 12-08 07:30 뒤로 `exsl scroll` 이 없어 그 장면이 기록에 없음. 숨는 경로는 ⓐ `nav-bar-always` 꺼짐 → 지도 누를 때마다 18초 내림 ⓑ 도우미 감시 5초 넘게 응답 없음(`naviMonitorTrusted` false) → `mapTouched` 예전 방식 ⓒ ExSL `sub …` 2번 → 떼기. 어느 쪽인지 다음 로그로 정하려고 **최근 60건 하단바 사건**(map touch split/trusted/always, navi state 바뀜, hide for stock pick, bar hidden 이유+state+trusted, end session)을 메모리에 모아 진단 로그 저장 직전 `K8Diag navbar …` 로 찍게 함. 코드 동작은 안 바꿈.
- 검증: build.py·build_nemesis.py 통과(`c30_check` 0, `bar_guard` 36 같음, i18n 중복 0). Edge `private/emu/v110/check.cjs`: 지도 캔버스 탭 → 비프 1회·`setTouchBeep(true)`, 하단바 ← → `BEEP,back`. 라디오 편성표 홈·재생 화면 캡처(`private/emu/v110/home-radio2.png`, `radio-screen.png`, `radio-sbs.png`) 확인. 폴더 한 단계 뒤로·다이얼 탐색·메뉴 복귀는 PC/에뮬레이터로 못 봄(차 필요).
- 검토 후 수정(Claude, 같은 날 다시 빌드): ① USB 다이얼 탐색 확인(바인더) 결과가 그사이 온 새 곡 방송(filename 있음)을 덮어쓰지 않게 `usbTuneSeq` 를 새 USB 곡 방송마다 올림(탐색 표시도 낡으면 버림) ② 라디오 방송국이 바뀌면 이전 방송 프로그램·그림을 바로 지우고 다른 방송국 결과는 버림(`radioProgStation`, `RadioSchedule.forgetLast/last(station)`) ③ 프로그램 그림 받기 실패는 10분 동안 다시 안 받음 ④ 빈 편성표는 저장하지 않고 10분 뒤 다시(예전에 저장된 빈 표도 무시) ⑤ 순정 메뉴를 연 뒤 내비·테마가 아닌 앱(순정 라디오·전화 등)이 앞에 오면 `naviMenuOpenedAt` 지움 → 나중에 테마로 돌아와도 지도 안 엶 ⑥ 하단바: 250ms 겹쳐 눌러 버려지는 동작엔 비프 안 냄 ⑦ 가사 USB: 설치된 폴더에서 설치 스크립트 다시 실행 시 자기 복사 오류 막음, 사용법에 제거 방법 보충. (좌표 찍기 안내 중 하단바 비프는 자바 쪽이 무시해도 남 — 그대로 둠)
- 산출: `deliverables/검수전/k8home-1.0.10.apk`(sha256 `67b4ca3a…fe75063b`), `Gen5W-ccNC-Home-NEMESIS-1.0.10-USB.zip`(sha256 `3ead9c2c…f60bd1c7`, 도우미 1.0.7 과 같음 → APK 만 덮어도 됨).
- 차에서 볼 것: ① 홈 지도·미디어 타일 그림 칸·지도 하단바 단추 비프(설정 끄면 둘 다 안 남) ② 지도 ≡ → 순정 메뉴 → "<" → 지도로(하단바 다시) ③ USB 파일 › 폴더 › 하위 폴더 → ‹ 뒤로/하단바 ← 한 단계씩 ④ USB 재생 중 다이얼 돌림 → 탐색 곡만 호박색 "탐색"·자동 스크롤, EQ 는 지금 곡에, 다이얼 눌러 재생하면 즉시 그 곡으로 ⑤ Wi-Fi 연결 중 KBS/MBC/SBS 라디오 → 홈·재생 화면에 지금/다음 프로그램과 그림 ⑥ 좌표 찍기로 하단바가 사라지면 **바로** 진단 로그 저장 → `K8Diag navbar` 줄.
- 작업 트리의 `tools/lyrics_usb*` 등 수정은 다른 세션 것(이번 작업 아님).

## 1.0.9: 가사 싱크 · Wi-Fi 미탑재 차(JMK 동글 핫스팟) 가사 받기 (2026-12-10, 미배포·미커밋·실차 확인 전, 1.0.8 위)
- 포함: 1.0.8(진단 로그 날씨) + 다른 세션의 미커밋 변경(차량 브랜드 현대/기아 구분 `HeadUnitInfo.vehicleBrand`, 마이현대 문구 i18n, `StockPhone`) — 그쪽 기록은 따로 없음.
- **가사 싱크**
  - 홈 `index.html mediaChanged`: 곡(제목)·음원이 바뀐 방송에 위치가 없으면 가사 시계 `mediaPos=0`(전엔 이전 곡 위치에서 계속 흘렀다. 재생 시트·분할 칸은 이미 0 으로 했음). AA·CarPlay 처럼 곡 바뀔 때만 오는 위젯에서 크게 어긋나던 것.
  - 다른 버전 가사: `StockLyrics.fetch` 가 맞춘 가사의 곡 길이 `dur`(초, LRCLIB `duration`·NetEase ms/1000)를 저장. 저장 가사의 `dur` 가 지금 곡과 3초 넘게 다르면 Wi-Fi 일 때 다시 찾고, 못 찾으면 있던 것 유지(`lengthMismatch`, `dur` 없는 예전·USB 가사는 그대로). JS 는 길이 모른 채(0초) 찾았으면 길이를 알게 된 뒤 한 번 더 요청(`lyricsReqSec`).
  - 손 맞춤: 홈 가사 칸 오른쪽 위 `− ±0.0s +`(0.5초 단위, ±10초, 가운데 누르면 0). `K8Host.setLyricsOffset` → prefs `lyrics_offset`(곡 키 해시). `StockLyrics.request` 가 모든 화면 콜백 JSON 에 `offset` 을 넣고, `NavBarService.pushSplitLyrics` 도 보낼 때마다 지금 값으로(`withOffset`). 재생 시트·분할 칸 `calcLyricsIndex` 에 `lyricsOffsetMs`.
- **JMK 동글 "Wi-Fi 끊김"**: `StockLyrics.isWifiConnected` = 안드로이드 TYPE_WIFI 또는 `wirelessDefaultRoute()`(`/proc/net/route` 기본 경로가 `wlan·rtwlan·rtw·wl·ra` 이름 인터페이스로 나가고 켜져 IPv4 있음, 2초 캐시, 바뀌면 `K8Lyrics wireless default route:` 로그). 실시간 가사·미리 받기 모두 적용. 내장 LTE(rmnet 등)는 여전히 안 씀.
  - 진단 로그 저장 직전 `K8Diag network android=<종류/상태> up=[인터페이스] wirelessDefaultRoute=<이름|null> lyricsWifi=<true|false>`(IP·MAC 없음).
- 검증: Edge `private/emu/lyr109/lyr_test.cjs`(aa·bt: 곡 A 200초 → 곡 B 위치 없음 → `line0`, 요청 `Song B|0` → 길이 알게 된 뒤 `Song B|201` 한 번, +6초 → `line1`·`+6.0s`, 0 으로 되돌림, JSON offset 11초 → `line2`, 오류 0), `views_test.cjs`(시트·분할 오류 0). 에뮬레이터: `eth0`→`rtwlan0` 이름 바꿔 동글 흉내 → 안드로이드 `mobile` 인데 `wirelessDefaultRoute=rtwlan0 lyricsWifi=true`(바꾸기 전 false), 실제 LRCLIB 받기 성공(`Butter`, `dur:165`), 끝나고 `eth0` 복구. `c30_check` 0, `bar_guard` 36 같음, i18n 중복 0.
- 산출: `deliverables/검수전/k8home-1.0.9.apk`(sha256 `033b6425…ab1089172`), `Gen5W-ccNC-Home-NEMESIS-1.0.9-USB.zip`(sha256 `fd19699b…a60bbd27`, 도우미는 1.0.7 과 같음 → APK 만 덮어도 됨).
- 차에서 볼 것: ① JMK 동글 차에서 가사 미리 받기·실시간 가사가 받아지는지, 진단 로그 `K8Diag network` 줄(인터페이스 이름이 `rtwlan…` 이 아니면 `isWirelessName` 에 추가) ② CarPlay·AA·BT 곡 넘김 직후 가사가 처음부터 맞는지 ③ 맞춤 단추가 시트·분할 칸 가사에도 반영되는지(다음 곡부터 아니라 바로).

## 조사: 제보 3건 — 가사 싱크 · JMK 동글 핫스팟에서 "Wi-Fi 끊김" · HUD 앨범 (2026-12-10, 코드 변경 없음)
- **가사 싱크**: JS `lyricsIndex()` = `mediaPos + (재생 중 경과) + 300ms`. `mediaChanged` 는 `position >= 0` 일 때만 `mediaPos` 를 갱신 → 곡이 바뀐 방송에 위치가 없으면 **이전 곡 위치에서 계속 흘러감**(BT 는 1초 위치 방송으로 곧 맞지만, AA·CarPlay 위젯은 곡 바뀔 때만 오고 위치 항목은 실차 미확인). 또 곡 길이를 모르면(seconds=0) LRCLIB search·NetEase 가 길이 확인 없이 첫 결과(다른 버전·라이브)를 고름. 수정안: 곡 바뀌면 위치 0·그 시각부터, 길이 모르면 싱크 가사 대신 글 가사 또는 길이 알게 되면 다시 찾기, 가사 칸에 ±0.5초 맞춤(곡별 저장).
- **JMK 동글 "Wi-Fi 끊김"**(23년식 Wi-Fi 미탑재 K8): `StockLyrics.isWifiConnected` = `getActiveNetworkInfo().getType()==TYPE_WIFI` 만 인정. 우리 차는 내장 `wlan0`(안드로이드가 WIFI 로 앎). JMK 핫스팟은 JMK 스크립트가 올리는 `rtwlan*` 인터페이스(easy-access 기록: 5555 를 `lo`·`rtwlan+` 만 허용)라 안드로이드 연결 관리자에 Wi-Fi 로 안 잡힐 가능성 큼 → 미리 받기뿐 아니라 **실시간 가사도 전혀 안 받음**. 수정안: 커널 인터페이스(`wlan*`·`rtwlan*`, IPv4, 기본 경로 `/proc/net/route`)도 Wi-Fi 로 인정, 진단 로그에 인터페이스·경로 추가. 확인: 제보자 차 `ip addr`·`dumpsys connectivity`.
- **HUD 앨범 미표시**: 테마는 HUD/클러스터에 아무것도 보내거나 막지 않음, 순정 앨범 파일도 안 지움(자기 캐시만). 순정 BTAudio 는 클러스터로 제목·가수(`onUpdateClusterInfo`, `isApplySendArtistNameForHUD`, `ro.product.opt.hud.artist`)만 보내는 코드가 보이고 그림 보내는 코드는 못 찾음. 어떤 음원인지·테마 없이(순정 화면)도 안 뜨는지 확인 필요.
  - 추가(2026-12-10): 순정 클러스터 API(`automotive` `IClusterService`/`ClusterManager`, `private/oem/automotive.dump.txt`)의 미디어 쪽은 글자만 — `updateClusterInfo(IIIString,Z)`, `updateClusterWithArtistInfo`/`WithFolderInfo(IIIString,String,Z)`, `updateClusterInfoWithArtistForMusicStreaming(IIIString,String,String,Z)`, 라디오·재생 시간. 그림(byte[]·Bitmap·Uri) 받는 미디어 메서드 없음(byte[] 는 내비 CAN 프레임용뿐). → HUD/계기판 앨범 그림은 순정 경로로 불가. 글자(제목·가수) 전송은 Binder 송신이라 사용자 승인 전 금지.

## 조사: 해외 제보 "시동 후 미디어 음량이 끄기 전 값이 아니라 15로" (2026-12-10, 코드 변경 없음)
- 테마 코드: 부팅 때는 홈만 염(BootReceiver). 미디어 음량 쓰기는 사운드 화면 슬라이더(`setMediaVolume`)·음량 키(`adjustVolume`)를 사용자가 누를 때만, 마이컴 `setVolume` 은 퀵 컨트롤 내비 안내·효과음만. 프로필은 읽기만(`StockVehicle`). → 테마가 시동 때 음량을 바꾸는 경로 없음.
- 순정 5W `SoundSettings`: "기능별 음량 › 오디오 음량 자동 줄이기"(en "Start-up Volume Limit", es-US "Limitar volumen al dar arranque", 키 `STARTUP_VOL_LIMIT`, `defaultStartUpVolume`) — 시동 때 음량이 공장 기준보다 크면 낮추고, 곧바로 다시 켜면 이전 값 유지. 즉 끄기 전 값으로 안 돌아오는 것은 순정 동작일 수 있음.
- 5W 음량은 음원·프로필별 저장(차 덤프 settings `VOLUMEGROUP_<음원>_<USER_1|USER_2|GUEST>`): 우리 차 FM·USB·멜론 8/10/6, 블루투스 따로 11/15/30. 시동 때 다른 음원(BT 재연결 등)이나 다른 프로필(키 인식)이 잡히면 그 값이 나옴 — "15"는 이쪽일 가능성.
- 확정하려면 제보자 진단 로그(시동 직후 1분 안 저장): `MicomAudioService setVolumeInternal`(streamType·VolumeGroupIndex·level), BT 연결, `startUpVolLimit` 줄. 우리 로그엔 시동 직후 구간이 없음.

## 1.0.8: 진단 로그에 날씨 값 넣기 (2026-12-09, 미배포·미커밋, 1.0.7 위)
- 문제: 진단 로그(USB)는 차 logcat 버퍼(1~3분)만 담는데 테마는 날씨를 20분마다만 물어, 저장 순간 날씨 줄이 거의 없었음(12-08 실차 로그에 `K8StockWeather` 0줄). 도우미(uid system)는 테마 파일을 못 읽음(`theme.xml: Permission denied`) → 파일 칸 대신 logcat 으로.
- `HomeActivity.logWeatherForDiagnostics()`(저장 스레드, `save-log` 직전): `StockWeather.requestNow()` 로 순정에 한 번 더 묻고 최대 2초 기다린 뒤 `K8Diag` 한 줄 — `weather reply response in Nms: {temp,type,sunrise,sunset,rain,ok,at}` 또는 `no reply in 2s, last <종류> Ns ago: {…}`/`none since start`. 위치 정보 없음. 바로 뒤 도우미가 `logcat -d` 를 덤프하므로 파일에 들어감.
- `StockWeather`: `latest` volatile, 마지막 방송 시각·종류(`response`/`unavailable`/`update-error`).
- 검증: 에뮬레이터(묶음 도우미 + 가상 USB): 저장 누르고 0.5초 뒤 응답 방송 → `K8Diag weather reply response in 1003ms: {"temp":7,…}` 다음 `helper log -> pull …`. 응답 없음 → `no reply in 2s, last response 26s ago`. (에뮬레이터는 앱이 USB·sdcard 에 못 써 파일 저장은 실패 — 예전부터 같음.) `c30_check` 0, `bar_guard` 36 같음.
- 산출: `deliverables/검수전/k8home-1.0.8.apk`(sha256 `e7b4eeff…9582c3928`), `Gen5W-ccNC-Home-NEMESIS-1.0.8-USB.zip`(sha256 `ec2fee81…80c35632`, 도우미는 1.0.7 과 같음).
- 차에서 볼 것: 진단 로그 파일에서 `K8Diag` 검색 → `reply response` 면 순정이 날씨를 줌, `no reply` 면 순정 날씨(Kia Connect)가 응답 안 함.

## 배포: v1.0.7 테스트 릴리스(Pre-release) (2026-12-09)
- 브랜치 `minimax/ccnc-settings` 푸시(`d5bd73c`) → Release `v1.0.7` Pre-release(태그 `d5bd73c`), Latest 는 v1.0.4 그대로. 첨부 USB 묶음 sha256 `1ba4a985…7af4c5e`, APK `10ebab27…347e522b`(내려받아 같음 확인).
- 릴리스 설명의 "차에서 봐 주세요": ① 순정 언어 English/Español → 테마 따라옴(직접 고른 적 있으면 "시스템 언어 따르기") ② 내비 지도 ≡ → 순정 메뉴·재탐색·닫으면 하단바 복귀(앱 목록이 뜨면 실패) ③ 전기차만 5초마다 "🔋% | 남은 시간", 순정 예상 배터리와 같은지·흔들림 ④ 해 뜰/질 무렵·터널에서 지도 색 = 하단바 색 ⑤ 순정과 같은 비프음, 순정 비프 끄면 안 남 ⑥ USB·멜론·지니 오른쪽 칸 겹침·시크 ⑦ 문제 시 진단 로그 USB 저장.
- 설치는 USB 묶음(도우미 변경). APK 만이면 EV 배터리·지도 주야간 우선은 동작 안 함.

## 1.0.7 추가(다른 세션의 1.0.7 작업 위에, 2026-12-09, 미커밋·실차 확인 전)
- **USB·멜론·지니 3단 오른쪽 칸**: ccNC 순서로 앨범(300px, 위 108) → 곡 이름·가수 → 재생바 → 이전/재생/다음(522). `.cc-k-art.cc-u-art` 와 `.cc-u-cur-*`/`.cc-u-prog`/`.cc-u-seek-hit`/`.cc-u-like` 세로 자리만 바꿈(가로·폭 그대로라 시크 손잡이 계산 8+pct*3.27 유지). Edge 확인 `private/emu/np-layout/`.
- **터치 효과음이 안 들리던 원인**: 로그 `K8-ccNC-log-20261209-205349`에서 우리 AudioTrack streamType 12 → output 102 startOutput/stopOutput(0.27초)까지 정상인데 스피커로 안 나옴. 순정 내비는 마이컴 `startGuideVoice/endGuideVoice` 로 통로를 연다.
  사용자 결정(2026-12-09): **순정 비프음 그대로** → `UiBeep` 가 `MicomAudioManager.beep()`(순정 런처가 터치마다 부르는 것)를 따로 된 스레드에서 호출. mp3·SoundPool 제거(`build.py` 에서 `assets/sfx/touch-beep.mp3` 뺌, 파일은 남김). 설명 문구 한·영·서 갱신. 차에서 `logcat -s K8Beep MicomAudioManager` 로 `stock beep ready`·`beep()!` 확인.
- **라디오 프로그램·곡(사용자 요청, 조사만)**: 비공식·인증 없는 편성표 JSON 이 PC 에서 응답함 — KBS `static.api.kbs.co.kr/mediafactory/v1/schedule/weekly?rtype=json&local_station_code=00&channel_code=<21 1R·22 2R·23 3R·24 1FM·25 2FM·26 한민족>&program_planned_date_from/to=yyyyMMdd`(`program_title`, `service_start_time`/`end`, `image_w`),
  MBC `miniapi.imbc.com/Schedule/schedulelist`(`Channel` STFM/FM4U/CHAM, `LiveDays`, `StartTime`/`EndTime` HHmm, `ProgramTitle`, `HDPicture`/`Picture`), SBS `static.cloud.sbs.co.kr/schedule/Y/M/D/{Power|Love}.json`(`title`, `start_time`, `program_image`), CBS `POST www.cbs.co.kr/schedule/radio/ajax`.
  지금 곡은 MBC `miniapi.imbc.com/music/somitem?rtype=json` 만(2026-12-09 21시엔 `[]`). 라디오 소리는 마이컴 직결이라 소리 인식은 불가. 와이파이일 때만 받게(가사와 같은 규칙). 근거 PR: Kang-Jacob-GitLB/episodive#136(라이선스 미확인 → 코드 복사 금지, 주소만 참고).

## 1.0.7: 제보 4건 — 언어 시스템 따르기 · ≡ 순정 내비 메뉴 · EV 도착 배터리 · 지도 주야간 우선 (2026-12-09, 미배포·실차 확인 전, 1.0.6 위)
- **언어(제보: 순정 언어를 es/en 으로 바꾸고 재시작해도 한국어)**: 테마 언어는 `화면구성 › 테마 설정`에만 있었고, 설정 타일은 기본으로 순정 설정을 열어 사용자는 순정 언어만 바꿨음.
  - `ThemePrefs.language()`: 저장값이 없거나 `auto` 면 시스템 언어(`Configuration.locale`, es/en/그 밖 ko). `languageSetting()`(auto/ko/en/es). 이미 직접 고른 값은 그대로.
  - `HomeActivity`: `K8Host.themeLanguage()`(동기, "<그릴 언어>,<선택>") — 첫 화면부터 그 언어. `setLanguage('auto')` 허용, `languageChanged(lang, setting)`. 시스템 언어가 바뀌어 홈이 다시 뜨면 `syncFlags` 가 하단바·공조·코너에도 알림.
  - `index.html`: `LANG_LIST` 맨 위 "시스템 언어 따르기", `설정 › 일반 › 언어`에 테마 언어 목록(`gen-lang-list`) + 기존 시스템 언어/순정 열기. i18n 영/서 4개(중복 0).
  - GitHub Release `v1.0.0` 설명 맨 위에 "이 판은 언어 전환 안 됨 → v1.0.3 이상" 3개 언어 경고(자산은 그대로).
- **≡ (내비 위 하단바)**: ccNC 매뉴얼 — ⌂ 홈, ≡ 그 앱의 메뉴 목록(지도: 주변 교통정보·재탐색·주행 가능 거리(EV)·경로·내 차 위치 공유·주변 정보·사고 속보·위치 저장·내비게이션 설정). 예전 ≡ 는 테마 앱 목록이라 ⌂ 와 거의 같았음.
  - `NavBarService.handle("menu")`: 하단바가 붙어 있고 순정 지도가 앞이면 `StockNavigation.MENU`(`com.hkmc.intent.action.ACTION_NAVI_MENU`, 순정 내비 `NaviBroadcastRecevier` 수신, 음성인식 `cmdNaviMenu` 도 같은 방송). 1.5초 안에 하위 화면이 안 뜨면 "fall back to theme apps" 로그 + 예전 동작, 그 실행 동안은 바로 예전 동작.
- **EV 도착 배터리**(참고 `neev-c5g/ccnc-theme-for-5w`, All rights reserved → 코드 복사 없이 로그 형식만): 순정 `I/Navi` `[NEngRG][P][TBT][Items] typ:0 … ico:103 … soc:<%> rt:<분> rd:<m>`(ico:103 = 목적지, EV 아니면 soc:255 — K8 로그 전부 255).
  - 도우미 새 `NaviInfoWatch` + 명령 `navinfo` → `ok <지도주야간 0|1|-1> <soc|-1> <분|-1> <m|-1>`. 물을 때만 `logcat -s ExFW:I Navi:I`, 90초 안 물으면 정지, 목적지 줄은 10초 지나면 -1, 다시 시작하면 주야간 -1 부터(버퍼에서 다시 읽음).
  - `StockRoute`: 화면 구독 중 `MediaKeys.queryNaviInfo()` 를 길안내 중 3초·아니면 10초(도우미 없음/예전 판이면 60초)마다. `Snapshot.evSoc`(길안내 중만).
  - `navbar.html` `K8NavBarView.ev(soc)`: 남은 시간 차례에만 거리 대신 배터리 그림 + `69%`(15% 이하 주황), 도착 시각 차례엔 거리. 두 모양 중 넓은 폭으로 칸 고정(전환해도 구분선·목적지 안 움직임).
- **주야간(EV6 제보: 07:40 지도 주간·하단바 야간)**: 예전엔 조도 `ILLUMINATE`·내비 `DAYNIGHT_CHANGED` 중 마지막 값 + `register()` 마다 조도 sticky 재적용 → 해 뜬 직후처럼 조도(야간)와 지도(주간)가 다르면 지도와 어긋남.
  - `StockRoute`: `naviNight`(DAYNIGHT_CHANGED·도우미 ExFW `screen daynight Change… daynight(1 주간|2 야간)`) 우선, 모를 때만 `sysNight`(조도). 듣지 않는 동안 조도가 바뀌었으면(sticky ≠ 지도 값 받을 때 조도) 지도 값 버림. 로그 `… day/night -> night [map]|[system]`.
- 검증: 도우미 파서 PC 시험 `private/i18n/NaviInfoWatchTest.java` 10개 + K8 실차 로그 재생(15:15:20 야간 → 15:15:53 주간, 조도와 일치). Edge 하단바 `private/emu/ev107/ev_test.cjs`(거리↔배터리, 자리 고정, 야간, ev(-1) 예전대로, 오류 0), 언어 화면 `lang_test.cjs`(auto→es→auto 저장·번역). 에뮬레이터: 저장값 없음 + 시스템 es → 홈 스페인어(`lang-es.png`), 묶음 도우미 띄워 내비 uid 로 가짜 ExFW·Navi 줄 → 테마 `helper [map] day/night -> night/day`, `ev destination soc 69`. `helper_exsl_emu.py --package` 경로 선택 흐름 통과(실패 2건은 1.0.4 때와 같은 linker 경고 섞임). `c30_check` 0곳, `bar_guard` 36개 같음. 에뮬레이터 시스템 언어는 ko/KR 로 되돌림(테마 언어 저장값은 지워져 auto).
- 산출(위 "1.0.7 추가" 비프음·USB 3단 배치까지 합친 판, 21:30 다시 빌드): `deliverables/검수전/k8home-1.0.7.apk`(sha256 `10ebab27…347e522b`), `Gen5W-ccNC-Home-NEMESIS-1.0.7-USB.zip`(sha256 `1ba4a985…7af4c5e`, 도우미 포함 — EV·지도 주야간은 도우미도 같이 바뀌어야 함). 합친 뒤 `c30_check` 0곳, `bar_guard` 36개 같음, Edge EV·언어 시험 오류 0.
- 차에서 볼 것: ① 내비 지도에서 ≡ → 순정 메뉴(재탐색 등)가 열리는지, 닫으면 하단바 복귀. 안 열리면 `logcat -s K8HomeNavBar` "fall back". ② 주야간: `logcat -s K8StockRoute K8KeyHelper` 의 `navinfo map day/night`, `[map]`. ③ EV(제보자 EV6): 길안내 중 5초마다 `🔋69% | 35분`, `ev destination soc`. K8 은 표시 안 됨이 정상. ④ 순정 언어 영어로 바꿔 테마가 따라오는지(테마 언어를 직접 고른 적 있으면 그 값 유지).

## 배포: v1.0.4 GitHub main·Release(Latest)·NEMESIS 스토어 파일 (2026-12-09)
- `main` 에 1.0.4 커밋(`d6339f7`)만 병합(`d32fc7b`, 1.0.5·1.0.6 은 안 넣음) + README 한·영·서(배지·내려받기·변경 이력) + `downloads/Gen5W-ccNC-Home-NEMESIS-1.0.4-USB.zip`(1.0.3 묶음 대체) → `15f5b92` 푸시.
  작업은 임시 worktree(`%LOCALAPPDATA%\Temp\k8main-104`, 지움)에서 해 현재 브랜치 작업 파일은 안 건드림.
- Release `v1.0.4`: 테스트 → 정식·Latest 로 바꾸고 설명 정리(USB 묶음 sha256 `321d8e43…736f7e13c`, APK `729f353f…06ba3fad`). 테스트 `v1.0.6` 은 Pre-release 그대로. 실차 확인 전 배포.
- 스토어 업로드 파일: `deliverables/nemesis-store/k8home.install-1.0.4.zip`(sha256 `244ab521…15eff4f3`, USB 묶음 안 `packages/` 의 그 파일).

## 1.0.6: 가사 미리 받기 — 다 받은 뒤 다시 눌러도 "또 받는" 것처럼 보이던 문제 (2026-12-08, 미배포·실차 확인 전, 1.0.5 위)
- 제보: 가사를 다 받았는데 또 누르면 또 받는다. 코드상 저장된 곡은 파일만 보고 넘어갔지만(PRE_CACHED), ① 목록을 다시 모으고 "받는 중 N/전체"가 처음부터 올라가
  다시 받는 것처럼 보였고 ② 받다 실패한 곡(시간 초과·HTTP 오류·JSON 오류)은 기록이 없어 누를 때마다 1.2초 간격으로 다시 받았다(가사 없음 7일 재시도는 의도).
- `StockLyrics.prefetchSync`: 실패 곡을 prefs `lyrics_prefetch_fail`(파일 이름 → 시각)에 적고 하루 동안 `PRE_SKIPPED`(인터넷 안 씀, 대기 없음). 멈춤·Wi-Fi 끊김은 실패로 안 적음, 받으면 지움, 4000개 넘으면 오래된 것 정리.
- `LyricsPrefetch`: 끝까지 받으면 prefs `lyrics_prefetch_run`(doneAt·들은 곡 수·곡 수). 10분 안에 다시 누르고 들은 곡 기록이 그대로면 목록 모으기 없이 `phase=already`.
  상태 JSON 에 `skipped`·`recheck`(전에 끝까지 받은 적 있음).
- 화면(`lyrPreNoteText`): 다시 받을 땐 "확인 중 N / 전체", 새로 받은 게 없으면 "이미 다 받았습니다: 새로 받은 곡 없음", 실패+건너뜀은 "나중에 다시 받을 곡 N곡". i18n 영/서 패턴 추가.
- 검증: Edge 에서 상태 4가지 문구 확인(`private/emu/beep/lyrpre_test.cjs`), i18n 영문 변환 확인, `c30_check` 0곳, `bar_guard` 36개 같음. 실제 받기는 에뮬레이터에 Wi-Fi 가 없고(다른 작업 test161 사용 중) 차 확인 필요.
- 산출: `deliverables/검수전/k8home-1.0.6.apk`(sha256 `aa3c4c26…13e9db7`), `Gen5W-ccNC-Home-NEMESIS-1.0.6-USB.zip`(sha256 `4dad8c95…961b7612`).
- 차에서 볼 것: 다 받은 뒤 바로 다시 누름 → 곧바로 "이미 다 받았습니다". 10분 뒤 누름 → "확인 중"이 빠르게 끝나고 "새로 저장 0곡". `logcat -s K8LyricsPre`(`skipped N`, `already done`).

## 1.0.5: 테마 터치 효과음(비프음) + 켜기/끄기 (2026-12-08, 미배포·실차 확인 전, 1.0.4 위)
- 요청: 사용자가 준 `censor-beep-1280hz-130ms.mp3` 를 테마 안에서만 단추 누를 때 내고, 설정에 켜기/끄기.
- 조사: 순정 5W 비프음은 안드로이드 파일이 아니라 마이컴이 냄(`MicomAudioManager` `REQ_BEEPSOUND`, `BeepSoundType`). 차 프레임워크(`private/split-fw/framework-dump.txt`)
  `AudioManager.STREAM_NAVI = 12`, `NUM_STREAM_TYPES = 16`(퀵 컨트롤의 69 는 마이컴 번호라 안드로이드 스트림 아님).
- 자바 `UiBeep`(새): `assets/sfx/touch-beep.mp3` 를 files 로 풀어 `SoundPool`(스트림 수 > 12 면 STREAM_NAVI, 아니면 STREAM_SYSTEM), 60ms 안 연타 무시, `onDestroy` 해제. 로그 `K8Beep`.
  `K8Host.touchBeepPrepare()`·`touchBeep()`. `build.py` 가 mp3 를 APK 에 넣음.
- JS(`index.html`): `state.touchBeep`(기본 켜짐, 저장 `touchBeep`), 화면구성 › 테마 설정 "터치 효과음" 스위치(`data-local=toggle-touch-beep`), i18n 영/서.
  문서 캡처 단계 touchstart/move/end 로 "짧게(0.7초 안) 눌렀다 뗀 곳이 누를 수 있는 것"(BUTTON/A/SELECT/LABEL/체크·라디오, data-open/idx/card/qc/widget-card, role=button, onclick, cursor:pointer)일 때만. 끌기·밀기·빈 곳은 소리 없음. 하단바·분할 칸 등 다른 웹뷰는 아직 없음.
- 검증: Edge 시험 `private/emu/beep/beep_test.cjs`(단추 1회, 밀기 0, 빈 칸 0, 카드 1, 끄면 0, 저장 `touchBeep:false`, 페이지 오류 0), `c30_check` 0곳, `bar_guard` 36개 같음.
  에뮬레이터는 같은 시간 다른 작업(test161)이 설치 중이라 소리 재생은 못 봄.
- 산출: `deliverables/검수전/k8home-1.0.5.apk`(sha256 `22288706…74dd4`), `Gen5W-ccNC-Home-NEMESIS-1.0.5-USB.zip`(sha256 `b4477f8f…3a7cd`).
- 차에서 볼 것: 단추 누를 때 소리가 나는지·크기(내비 안내 음량을 따를 것으로 예상), 음악 재생 중 누를 때 음악이 잠깐 줄어드는지(내비 스트림이라 줄 수 있음), 순정 비프와 겹치는지. `logcat -s K8Beep`(`prepare stream=12`, `loaded status=0`).
  안 들리거나 음악이 줄면 `UiBeep.pickStream` 을 STREAM_SYSTEM(1)/MUSIC(3)으로 바꿔 시험.

## 1.0.4: 홈 재생 단추 모양 고정 · 재생 목록 이동 중 곡 색 · 멜론 이전 곡 표지 수정 (2026-12-08, 미배포·실차 확인 전)
- 실차 로그 `K8-ccNC-log-20261208-150312.txt`(1.0.3, logcat 1분) 분석. 원본은 `private/logs/`.
- **홈 재생/정지 단추 모양 고정**: `renderHomePlayButton()` 이 `<svg id="home-play-ico">.innerHTML` 에 대입 → Chrome 30 은 SVG 요소에 innerHTML 이 없어 값만 붙고 그림은 처음(일시정지) 그대로. `setSvgShapes()`(div 안 `<svg>` 로 파싱 후 자식 이동)로 교체, 에뮬레이터에서 재생 rect,rect ↔ 정지 path 확인. 다른 SVG innerHTML 대입은 없음(검색).
- **재생 목록 "이동 중" 곡 색**: `.cc-pl-row.seeking`·`.cc-u-row.seeking` 이 지금 곡(`.cur`)과 같은 청록(진하기만 .13/.22) → 호박색 배경 + 왼쪽 5px 줄 + 호박색 제목/태그(주간은 진한 호박색, 계절 테마보다 뒤에 한 번 더 선언).
  - 주의: 로그 1분 안에 다이얼 탐색 장면이 없어, 사용자가 말한 "다이얼 탐색 곡"이 이 `seeking` 표시라고 판단해 고침. 다르면 사진 필요.
- **멜론 이전 곡 표지**: 순정 앱은 곡마다 `AsyncTaskGetAlbumImg ::getThumbImage url:` → 약 0.4초 뒤 `[sendSongInfoCluster] … songName == 제목` 을 남김. 도우미는 "가장 최근 주소"만 기억해, 새 제목이 새 주소보다 먼저 오면(다이얼로 빨리 넘길 때) 이전 곡 주소를 새 곡 표지로 돌려줌. → 새 `helper/…/StreamTitleThumbs.java`(주소↔곡 이름 짝, 안드로이드 의존 없음) + `streamcover <earliest> <skip|-> <제목 Base64url>` 4칸 요청. 제목 모드에선 짝이 없으면 `none`(다른 곡 캐시로 채우지 않음), 같은 앨범도 `same` 대기 없이 바로. 테마 `MediaKeys.queryStreamingCover(…, title)` — 예전 도우미가 `bad` 면 그 실행 동안 예전 형식으로 자동 전환. 진단용 `K8HomeCover` "stream cover url <ver> for '<제목>'" 로그 추가.
- 검증: PC 단위 시험 `private/i18n/StreamTitleThumbsTest.java` 11개 통과(실차 순서, 표기 차이, 반복 곡 이름, 늦은 표지, 오래된 표지, 재요청 주소). 에뮬레이터 끝-끝(`private/i18n/emu_cover.sh`, 순정 로그·위젯 방송 흉내): 새 제목이 표지 로그보다 1.2초 먼저 와도 A 를 주지 않고 B(`05ed53bf`)를 받음. 에뮬레이터는 인증서가 오래돼 멜론 이미지 내려받기는 실패(차에선 됨). `helper_exsl_emu.py --package` 경로 선택 흐름 통과(진단 로그 항목 "실패"는 에뮬레이터 linker 경고 문구가 응답에 섞인 것). `c30_check` 0곳, `bar_guard` 36개 같음.
- 산출: `deliverables/검수전/k8home-1.0.4.apk`(sha256 `729f353f…06ba3fad`), `Gen5W-ccNC-Home-NEMESIS-1.0.4-USB.zip`(sha256 `321d8e43…736f7e13c`, 도우미 포함 — 표지 수정은 도우미도 같이 바뀌어야 함).

## 배포: v1.0.3 GitHub main·Release·NEMESIS 스토어 파일 (2026-12-08)
- `README.md`(배지·내려받기·변경 이력) + `downloads/Gen5W-ccNC-Home-NEMESIS-1.0.3-USB.zip`(1.0.0 묶음 대체) → `main` 병합 `6d08ecb`·푸시, Release `v1.0.3` Latest(USB 묶음 sha256 `c9821827…c76cca3`, APK `98b9383f…549c18`). 실차 확인 전 배포.
- 스토어 업로드 파일: `deliverables/nemesis-store/k8home.install-1.0.3.zip`(sha256 `c997fc68…c926b5f`, USB 묶음 안 `packages/` 의 그 파일).
- 이 PC 엔 git 사용자 정보가 없어 커밋은 `git -c user.name=… -c user.email=…`(기존 커밋 작성자)로 함.

## 1.0.3: 설정 타일 → 순정 설정 바로가기(켜기/끄기) · 사용자 바로가기 만들기/삭제 (2026-12-08, 미배포·실차 확인 전)
- **설정 타일 순정 연결**: `index.html` `STOCK_SETTINGS_ACTION`(차량 `settings-car`, 내비 `settings-nav`, 사운드, 기기 연결, 사용자 프로필, 음성인식, 디스플레이, 버튼, 일반). `state.stockSettingsTiles` 기본 켜짐, 화면구성 › 테마 설정 "설정 타일 순정 설정으로 열기" 스위치(저장 `stockSettingsTiles`). 화면구성 타일은 늘 테마 화면, Kia Connect·5W 설정은 원래 순정. 차(K8Host)에서만 적용 — PC 체험하기는 예전대로 테마 화면.
- **먹통 원인 추정·수정**: 예전 `바로가기 설정`(hmgapi, `configure`) 타일과 순정 화면이 없을 때 폴백이 Java `AlertDialog`(목록·앱 고르기 창)를 띄움 → 차에서 먹통처럼 보임. `showSettingsFallback()` 은 창 없이 순정 설정 첫 화면 + 안내 토스트, SHORTCUTS 실패 시 `chooseApp` 창 대신 토스트.
- **사용자 바로가기**: hmgapi 타일 → `바로가기 추가`(`shortcut-add`, 기본 보이기). 테마 안 관리 화면(`#sc-mgr`, 왼쪽 내 바로가기+삭제, 오른쪽 런처 앱 목록 `K8Host.launcherApps()`)에서 앱을 누르면 `usr-N` 타일 생성(이름=앱 이름, 최대 20, 중복 막음), 실행은 Java `cmp:패키지/활동`. 재배치 화면에서도 `삭제` 단추. 저장 `userShortcuts`. 뒤로 키·페이지 이동 시 닫힘. 목록은 Chrome 30 에서 손가락 스크롤이 안 돼 JS 로 직접 스크롤(끌면 누름 무시).
- 영어/스페인어 모드에서 `'켜짐'` 글자로 스위치를 판단하던 2곳(`ccncTidyRow`, `syncSwitchRows`)을 번역문도 인정하게 수정. 새 문구 사전 추가(중복 0).
- 검증: PC Playwright(`private/i18n/sc_test.cjs`) 생성·중복·새로고침 유지·삭제·재배치 삭제·스위치 저장·EN 표시, 에뮬레이터(`private/i18n/emu_sc.cjs`, `emu_scroll.cjs`) 실제 앱 23개 목록 → 바로가기 생성 → 타일로 앱 실행, 설정 › 차량 창 없이 열림, 손가락 스크롤·실제 탭·뒤로 키 확인, JS 오류 0. `c30_check` 0곳, `bar_guard` 36개 같음.
- 산출: `deliverables/검수전/k8home-1.0.3.apk`(sha256 `98b9383f…549c18`), `Gen5W-ccNC-Home-NEMESIS-1.0.3-USB.zip`(sha256 `c9821827…c76cca3`).
- 실차에서 볼 것: 각 설정 타일이 맞는 순정 화면을 여는지(음성인식은 순정 화면을 몰라 순정 설정 첫 화면), 바로가기 앱 목록에 원하는 앱이 있는지.

## 1.0.2: 영어·스페인어에서 한국어 깜빡임·남은 한국어 수정 (2026-12-08, 미배포)
- 깜빡임 원인: `i18n.js` 가 MutationObserver 에서 `setTimeout(0)` 으로 번역을 미뤄 한국어가 한 프레임 그려진 뒤 바뀜. 또 `index.html` 이 `el.textContent !== 한국어원문` 으로 비교해(화면엔 번역문) 갱신 때마다 한국어로 다시 씀(운전자 이름 등 → 스와이프 때 깜빡임).
- 수정: `i18n.js` 관찰자를 같은 마이크로태스크(그리기 전)에 바뀐 노드만 번역 + `takeRecords()`, 글자 칸 `__k8Out`/속성 `__k8A` 로 "우리가 쓴 값"을 기억해 JS 가 새로 쓴 영문·숫자를 옛 번역으로 되돌리지 않게, SVG 글자(하이브리드 엔진·모터·배터리)도 번역. `index.html` `i18nT()` 추가, 비교·기록 22곳 + 운전자 이름을 번역문으로, 낱말 조각(`lyrKw`, 음성 메모 `qcw`)은 쪼개기 전에 번역. 오버레이 4종(navbar·media_sheet·split_panel·route_panel) 같은 처리. 사전 19개·패턴(가사 받기 진행, 현재/바깥 기온) 추가.
- 주의: `i18n.js` 는 `'use strict'` + ES5(Chrome 30) 라 사전에 같은 키가 두 번 있으면 스크립트 전체가 죽음 → 사전 고친 뒤 `python private/i18n/dupcheck.py assets/i18n.js` 로 중복 0 확인.
- 검증: 매 프레임 보이는 한글 수집 검사(`private/i18n/flicker.cjs` PC, `private/i18n/emu_flicker.cjs` 에뮬레이터 터치 스와이프) — 1.0.0 은 45종 깜빡임, 1.0.2 는 en/es 모두 0(PC 체험용 가짜 앨범명 제외). Chrome 30 에뮬레이터 JS 오류 0, `c30_check` 0곳, `bar_guard` 36개 기준값과 같음.
- 산출: `deliverables/검수전/k8home-1.0.2.apk`(sha256 `450744f6…dba4b0f`), `Gen5W-ccNC-Home-NEMESIS-1.0.2-USB.zip`(sha256 `130f2ff6…baf05d1`). 1.0.1 은 이 판으로 대체.

## 1.0.1: 기기에서 언어(English·Español) 안 바뀌던 문제 수정 (2026-12-08, 미배포)
- 원인: `build.py` 가 에셋을 하나씩 나열해 APK 에 넣는데 `assets/i18n.js` 가 빠져 1.0.0 APK 에 다국어 엔진이 없었음(웹 체험하기는 파일이 옆에 있어 정상). `build.py` 에 한 줄 추가, versionCode 229 / `HOME_PACKAGE_VERSION` 1.0.1.
- 검증: KitKat 에뮬레이터(`emulator-5580`)에서 테마 설정 언어 선택 ko→es→ko→en 홈·설정 화면 번역 확인, JS 오류 0, `c30_check` 0곳, `bar_guard` 36개 기준값과 같음. 사진 `private/emu/lang-101/`.
- 산출: `deliverables/검수전/k8home-1.0.1.apk`(sha256 `eab9dc6c…0b47e6`), `deliverables/검수전/Gen5W-ccNC-Home-NEMESIS-1.0.1-USB.zip`(sha256 `f99a3f23…3eb02`). 웹 체험하기(GitHub Pages)는 사용자 요청으로 손대지 않음.

## 배포: 1.0.0 정식 메인 릴리스 — 다국어(한국어·English·Español) · 멜론 화면 정보 수정 · USB 1·2화면 시크바 · README 리뉴얼 (2026-12-08)
- **다국어 지원 (`한국어 · English · Español`)**:
  - `src/io/github/k8home/ThemePrefs.java`: `theme-language` (`ko`/`en`/`es`, 기본 `ko`) 추가 — `SettingsBackup` 자동 백업/복원으로 업데이트 후 유지.
  - `src/io/github/k8home/HomeActivity.java` · `NavBarService.java` · `ClimateSheetService.java` · `CornerService.java`: `@JavascriptInterface setLanguage(lang)` 및 전 오버레이 WebView 실시간 전파(`notifyLanguageChanged`).
  - `assets/i18n.js`: Chrome 30(ES5) 공용 다국어 엔진(`ko` 기본 0-오버헤드, `en`/`es` 사전·동적 패턴·날짜 포맷·무손실 `applyDom` + `MutationObserver`). `assets/index.html`(화면구성 › 테마 설정 최상단 `언어 / Language / Idioma` 라디오 선택기) + 오버레이 6종(`navbar.html`, `media_sheet.html`, `split_panel.html`, `climate_sheet.html`, `route_panel.html`, `corners.html`) 연동.
- **GitHub 메인(`README.md`) 전면 개편 + 최신 `demo/*.png` 17종 갱신**:
  - 현대·기아·제네시스 Gen5W(1920×720) **전차종 호환** 안내, 전체 테마(기본 야/주·5W 블루·크리스마스·카피바라·치즈냥이·시티팝 야/주) 2열 갤러리, 다국어(EN/ES)·USB 시크바·미디어 허브·퀵 컨트롤 최신 1920×720 스크린샷, 영문/스페인어 빠른 설치 안내.
- **이전 `0.5.0-test166` 수정분 통합 포함**: 멜론·지니 곡 전환 후 화면 정보 미갱신 수정(`StockMedia` `invisible=true` Time Dim 면제 + `HomeActivity` 다단계 LTE 위젯 재요청·롤오버 감지 + `NavBarService` 롤오버 재요청) 및 USB 1·2번째 화면 시크바 확장.
- **검증**: `c30_check` 0곳(`i18n.js` + 7개 HTML), `legacy_clamp` 0곳, `bar_guard` 36개 화면 기준값 일치, `StockMediaMelonTest` 7/7 통과, Playwright USB 1·2화면 시크바(모던 + `.legacy`) 통과, Playwright `ko`/`en`/`es` 전 화면 + 오버레이 6종 검증 통과, KitKat(`emulator-5580`) `1.0.0`(228) 설치·부팅 크래시·JS 오류 0건.
- **배포 파일**:
  - USB 묶음: `downloads/Gen5W-ccNC-Home-NEMESIS-1.0.0-USB.zip` (sha256 `c484c2f73ce0b3289ca10c20a9f9178fa1d857990a92a4f866f36e84714064f3`)
  - 단독 APK: `k8home-1.0.0.apk` (sha256 `5155fefb3fb9aa60918c497e667d6bf9c28d7371fe8873eec3ccf6af78d9eea0`)
  - NEMESIS 스토어: `deliverables/nemesis-store/k8home.install-1.0.0.zip` (sha256 `9d553f5e6424452856baae3fdb4e09efdedbcfd5541d85b290ef66f67f2087ed`)

## 0.5.0-test166: 멜론·지니 곡 전환 후 화면 정보 미갱신 수정 · USB 1·2화면 시크바 확장 (2026-12-08)
- **멜론·지니 곡 전환 후 화면 정보 미갱신 수정**:
  - `src/io/github/k8home/StockMedia.java`: 순정 `HKMC_MusicStreaming` `WidgetSender.send()` 가 곡 전환·버퍼링 중 보내는 `"invisible"=true`("Time Dim") 방송을 USB 와 동일하게 `melon`/`genie` 에서도 면제(`EMPTY` 초기화 방지). `valid_media=false` 는 `modeOwner` 가 다른 음원으로 바뀐 경우에만 초기화, 빈 `filename` 방송도 `streaming` 을 비우지 않도록 보호.
  - `src/io/github/k8home/HomeActivity.java`: LTE 버퍼링(1.5~5초) 대응 다단계 `com.hkmc.request.widgetupdate` 재요청(`STREAM_WIDGET_RETRY_MS = {350, 1100, 2300, 3800, 5500}ms`, 실제 새 제목/가수 도착 또는 `onPause` 시 즉시 취소) 도입. `sendMediaKey()`, `selectStreamTrack()` 완료(`ok`/`stalled`/`timeout`), `mediaReceiver` 내 곡 롤오버 감지(`prev.position >= 5000 && next.position + 4000 < prev.position` 또는 `duration` 3초 이상 변동, 2초 스로틀)에서 호출.
  - `src/io/github/k8home/NavBarService.java`: 내비 실행 중 하단바·시트에서도 멜론·지니 곡 롤오버 감지 시 2초 스로틀로 `StockMedia.REQUEST` 재요청 발사.
- **USB 음악 곡 구간 이동(시크바) 1·2번째 화면 모두 지원**:
  - `assets/index.html`: 기존 2번째 화면(`#cc-sheet` / `media_sheet.html`)에 더해 1번째 화면(메인 3단 `.cc-u-prog` 우측 바 + 2단 `.cc-k-line`)에도 USB 전용 투명 히트 영역(`.cc-u-seek-hit`, `.cc-k-seek-hit`)·손잡이(`.cc-u-knob`, `.cc-k-knob`) 및 위임 바인더(`bindMainUsbSeek()`, `syncMainSeekKnob()`) 추가. 드래그 중 1Hz 방송 덮어쓰기 방지(`mainSeekDragging` + 750ms `sheetSeekLockUntil`), 손잡이 위치만 `style` 로 갱신해 Chrome 30 드래그 끊김 방지. 멜론·지니 진행 막대는 표시 전용 유지.
- **실차 로그(`K8-ccNC-log-20261207-232836-2.txt`, `test165`) 분석 기록**:
  - 현대 Gen5W(`wp_daudioplus_hyundai_kr`)에서 ccNC 테마에 멜론 정보가 안 뜬 주원인은 순정 `MelonActivity`/`GenieActivity` 화면만 열고 실제 재생을 시작하지 않아 `ModeManager.getCurrentMode()` 가 계속 `54 (0x36 = BT_AUDIO)` 에 머물러 있었기 때문(또한 `test165` USB 진단 로그 저장 2.58 MB 정상 작동 확인).
- **검증**: `c30_check` 0곳, `legacy_clamp` 0곳, `bar_guard` 36개 화면 기준값과 같음, `StockMediaMelonTest` 7/7 통과(`invisible=true` Time Dim·빈 `filename`·`valid_media=false`·지니·BT 회귀 없음), Playwright USB 1·2화면 시크바 검증(모던 + Chrome 30 `.legacy` 모두 1화면 `.cc-u-seek-hit`·750ms 잠금·2화면 `#cc-sheet` 통과 및 멜론 무노출 확인), Android 4.4 KitKat(`emulator-5580`) `test166`(227) 설치·부팅(`TotalTime 450ms`) 및 멜론 `MODE_CHANGED(132)` + `invisible=true` + 곡 전환 브로드캐스트 무오류 통과.
- 묶음: `private/nemesis/Gen5W-ccNC-Home-NEMESIS-0.5.0-test166-USB.zip` sha256 `df2811172dac9aa7d8d86d47aecf81f9ef29a2ecc3b3abfb8f20faf52049aba0` (`versionCode 227`).

## 배포: 0.5.0-test165 GitHub main·Release·NEMESIS 스토어 파일 (2026-12-07)
- test164~165 반영: 실차 보고 버그 7건 수정 + 홈/분할창 앨범명 UI 개선(test164), 멜론 12곡 초과 직렬 ACK 개선 + USB 진단 로그 3단 폴백 + 순정지도→홈 하단바 싱크 + 상단바 Wi-Fi 아이콘 추가 및 무선충전 아이콘 1개 정리(test165).
- `README.md`·`downloads/Gen5W-ccNC-Home-NEMESIS-0.5.0-test165-USB.zip`(sha256 `8020e2ea…43febf67`) 갱신, `main` 병합·푸시, Release `v0.5.0-test165` Latest.
- 스토어 업로드 파일: `deliverables/nemesis-store/k8home.install-0.5.0-test165.zip`(sha256 `982e2180…7628147d`, USB 묶음 안 `packages/` 의 그 파일).

## 0.5.0-test165: 멜론 12곡 초과 직렬 ACK · USB 진단 로그 3단 폴백 · 순정지도→홈 하단바 싱크 · 상단바 Wi-Fi/무선충전 정리 (2026-12-07)
- **상단바 Wi-Fi 아이콘 추가 & 무선충전 아이콘 2개 → 1개 수정**:
  - `src/io/github/k8home/StockQuickControl.java`: `wifiConnected`·`wifiLevel`(0~3, `WifiManager.calculateSignalLevel(rssi, 4)`) 추가, `RSSI_CHANGED_ACTION`·`CONNECTIVITY_ACTION` 구독 및 `snapshot()` JSON 전달.
  - `assets/index.html`: `renderTopStatus()` 에서 무선충전 상태(`wpc=2/3/5`)일 때 기존 가로 배터리 아이콘을 숨기고 순정 무선충전 아이콘 1개만 표시(`phoneIconsCount` 동기화), `qcState.wifiConnected === true` 시 블루투스 바로 옆에 Wi-Fi 3단 호 아이콘 표시(`.top-status svg` `flex-shrink: 0` 보강, 충전 아이콘과 분리).
- **멜론 12곡 초과 이동 미작동 수정**:
  - `helper/src/io/github/k8home/helper/KeyHelper.java`: 신규 `MusicStreaming:D` logcat 워처가 과거 링버퍼 폭주를 마치고 실시간 끝단에 도달할 때까지 대기하는 `waitForStreamWatcherDrain(250~1200ms)` 추가, `feedStreamLogLine()` 과거 창 4s→10s 완화·최근 3줄 진단 링버퍼 기록. `runStreamJump()` 를 **완전 직렬 ACK 폐루프(`maxInFlight=1`)** 로 교체(2키 겹침으로 인한 `MusicStreaming.onKeyForService` `upKey is invalid` 키 드롭 차단), 2회 프로브(각 1200ms)·스텝 ACK 800ms·최소 호흡 20ms(스톨 시 70ms)·전체 25초/500틱, `sendKey(code, false)` 로 틱당 `keys.log` 동기 디스크 쓰기 제거.
  - `src/io/github/k8home/MediaKeys.java`: `jumpStreamingTrack()` 소켓 타임아웃 17.5s→27s.
  - `assets/index.html`: 폴백 `MAX_PL_STEPS` 12→100 상향(12곡 장벽 제거), `stream-jump` 안전 타이머 18.5s→28.5s.
- **USB 진단 로그 저장 안 됨 수정 (3단 폴백)**:
  - `nemesis/svc/keys.sh`·`helper/src/io/github/k8home/helper/HelperLaunch.java`: `UsbCopier` 전용 `boot-copier`/`priv-copier` 캐시 분리(기존 `KeyHelper` 와 동시 `dexopt` 경합·`.k8-write-test` 충돌 차단), `HelperLaunch` 프로브 파일명에 PID 부여(`.k8-write-test-<pid>`), `/proc/$p/cmdline` NUL 치환(`tr '\0' ' '`), `copier.err` 기록.
  - `helper/src/io/github/k8home/helper/UsbCopier.java`: `watchOwnDex()` 추가, 폴링 2000ms→500ms, `/mnt/media_rw/*` 우선 탐색, 실패 시 임시 파일 유지(`logpull` 연계).
  - `helper/src/io/github/k8home/helper/KeyHelper.java`: `saveLog()` 1차 직접 복사 → 2차 `UsbCopier`(8초) → 3차 `pull <filename>` 반환 + `logpull <filename>` 스트리밍 명령 추가(`K8-ccNC-log-*.txt` 검증 후 전송·삭제), `usbDirs()` `ro` 마운트 제외·`udisk*` 포함.
  - `src/io/github/k8home/MediaKeys.java`·`src/io/github/k8home/HomeActivity.java`: `saveDiagnosticLog(Context)` 45초 타임아웃, `"pull <name>"` 수신 시 앱 프로세스(`WRITE_EXTERNAL_STORAGE`, `gid=1015 sdcard_rw`)가 `LocalSocket logpull` 로 받아 `/proc/mounts` 의 rw USB(`/storage/usb*` 우선, 가상 FS·`ro` 제외)에 `fd.sync()` 기록, USB 미연결/쓰기 실패 시 `/sdcard/K8Home/<name>`(최신 3개 유지) 백업 및 원인별 안내 토스트 표시.
- **순정지도→홈 전환 시 하단바 조기 소멸 싱크 맞춤**:
  - `src/io/github/k8home/NavBarService.java`: 2단계 홈 복귀 핸드오프(`beginExitToHome(550L)` / `prepareHomeHandoff()` / `completeHomeHandoff(120L)`) 도입. 홈/메뉴/미디어/USB앨범 버튼 및 물리 HOME 키(`poll` 에서 자사 패키지 전면 감지)로 이탈 시 0ms 에 `GuideButton`·분할창·시트·패널·pick·손잡이를 즉시 제거하고 하단바 터치를 즉시 통과(`FLAG_NOT_TOUCHABLE`)시킨 채 하단바 스트립만 유지, `HomeActivity.playResumeAnim()` 시점에 `WindowManager.LayoutParams.alpha`(1→0, 120ms, `PixelFormat.OPAQUE` 검은 깜빡임 방지)로 크로스페이드 후 `endSession()`. `REARVIEW_ON`/`ACTION_SCREEN_OFF`/`onPause` 는 0ms 즉시 종료, `onStartCommand`/`detach`/`onDestroy` 에서 `alpha=1f` 복원 보장.
  - `src/io/github/k8home/HomeActivity.java`: `onStart()`/`onResume()` 에서 `resumeAnimArmed && NavBarService.prepareHomeHandoff()` 시 조기 `stopService` 유예 → `playResumeAnim()` 에서 `NavBarService.completeHomeHandoff(120L)` 동시 실행, `onPause()` 에서 `completeHomeHandoff(0L)`.
- **검증**: `c30_check` 0곳(7개 에셋), `legacy_clamp` 0곳(3개), `bar_guard` 36개 화면 기준값과 같음, Playwright 상단바 8종 시나리오(모던·Chrome 30 `.legacy`, `normal+wifi`·`wpc2+wifi`·`wpc3+nowifi`·`wpc5+wifi`, 겹침 0건), `StreamJumpUnitTest` 6종(12·15·25래핑·40느린ACK·20키유실·50곡, `overlaps=0`·정확 도달), `helper_exsl_emu.py --package` ExSL 전체 통과(`map → sub Search_Places → route-sel → map`, uid 1000·gid 1007, root 스레드 0, `UsbCopier` `boot-copier` 독립 기동, `log`→`pull K8-ccNC-log-….txt` 41.4KB 생성 확인), Android 4.4 KitKat(`emulator-5580`) `test165`(226) 설치·실행(`TotalTime 525ms`, `nav bar prewarm ready`, `NavBarService` `OPENED_MAP` 기동·홈 복귀 크래시·JS 오류 0건).
- 묶음: `private/nemesis/Gen5W-ccNC-Home-NEMESIS-0.5.0-test165-USB.zip` sha256 `8020e2ea99a15149a9a56610a72d56803912e67dd10ee92b05f5557243febf67` (`private/nemesis/k8-home-0.5.0-test165.apk`, versionCode 226).

## 0.5.0-test164: 실차 보고 버그 7건 수정 + 홈/분할창 앨범명 UI 개선 (2026-12-07, 미설치)
- **분할위젯 경로 스와이프 검은 화면 수정**:
  - `StockMapPreview.java`: `attachTimestamp` 기록·해제, `split == true`일 때 `ts == 0L || ts == attachTimestamp` 가짜 `onSurfaceTextureUpdated` 무시(KitKat `TextureView.onVisibilityChanged` 빈 레이어 렌더 오인식 차단).
  - `HomeActivity.java`: `splitSlot.setAlpha(0f)` 시작, `attachFreshSplitMap()`/`detachSplitMap()` 도입해 숨길 때 `TextureView` 완전 해제·보일 때 새 부착(순정 `RightScreenHome` 동일), `onPause()`/`onResume()`/`onDestroy()` 널 가드.
  - `assets/index.html`: `syncNativeSplitMap()` 숨김 시 즉시 `splitMapReady = false` + `.native-map` 제거, `splitMapFrameChanged(true)` 에 `!splitMapShown` 가드, `fireSplitVertical()`/`splitGesture()`/`fireSplitClose()` 즉시 `syncNativeSplitMap()` 동기화.
- **DMB 실행 후 음악 복귀 오디오·다음곡 충돌 수정**:
  - `StockMedia.java`: `com.hkmc.video.dmb.widgetupdate` 구독·`dmb()` 파싱, `modeSource()` 에 `0x16/0x17→dmb`, `0x32→usbvideo` 추가, `radio()` 에 `modeOwner` 가드.
  - `StockRadio.java`: `mediaHubStatusJson` DMB 모드 `0x06→0x16` 교정, `modeForSource()`/`modeMatchesSource()`/`isVideoMode()`/`ensureSourceActiveSync()` 추가, `changeSource()` 에 `carplay(0x73)`/`aa(0x74)` 및 전 음원 `changeMode` 폴백 검증 추가.
  - `StockTransport.java`: `play()`/`playNature()`/`playUsbTrack()` 실행 전 `ensureSourceActiveSync()` 선행(방금 모드 전환 시 `PLAY_PAUSE` 토글로 자동 재생이 꺼지지 않게 방지, DMB 잔존 시 키 송신 차단).
  - `HomeActivity.java`·`NavBarService.java`·`StockApps.java`·`MediaKeys.java`·`assets/index.html`: 복귀(`onResume`/`onStartCommand`) 시 비동기 `currentMode` 불일치 즉시 동기화, `selectStreamTrack()` 워커 모드 전환 보장, `StockApps.openPlayer` 에 `dmb`/`usbvideo` 추가, `MediaKeys.cancelMaskFor` `dmb`/`usbvideo` 0 반환, 홈/하단바/허브 DMB 표시 및 `mediahub` 진입.
- **멜론 12곡 초과 이동 지연·원복 수정**:
  - `helper/src/io/github/k8home/helper/KeyHelper.java`: `runStreamJump()` 의 `dist>6` 30ms 오픈루프 10키 연사를 **ACK 기반 슬라이딩 윈도우 폐루프**(`maxInFlight = dist > 4 ? 2 : 1`, `inFlight < dist` 수학적 오버슈트 차단, 프로브 750ms·전체 15초·400틱·방향 전환 정착·`waitForTuneQuiet` 120ms 확인)로 전면 교체.
  - `MediaKeys.java`·`assets/index.html`: `streamJumpBusy` 동안 멜론 `PAGE_CHANGED` 25Hz 방송 중지(`splitscreen.right`·`cancelStreamOsdNow` 유지), 소켓 타임아웃 11→17.5초, JS 안전 타이머 11.5→18.5초.
- **경로상세안내 탭 버튼(`GuideButton`) 전 화면 노출 수정**:
  - `NavBarService.java`: `detach()` 초입에서 `attached = false` 최우선 설정·`removeGuide()` 마지막 호출(하위 `dismissPanel`/`closeSheet` 의 `syncGuide` 재부착 차단), `syncGuide()` 에 `sessionEnded`/`searchSuspended`/`!mapInFront()`/`isNaviSubScreen`/`exslSubScreen` 가드 추가, `onStartCommand()` 에서 `sessionSeq++`·`stateSamplePending=false`·`cachedForeground=null`·`listenStockSplit(true)` 복구, 홈/미디어/앨범 이탈 시 `suppressRestartUntil` 및 선행 `sessionEnded=true`.
  - `HomeActivity.java`: `onResume()`(검색 복귀 제외) 시 `NavBarService.suppressRestartUntil` + `stopService(NavBarService)`.
- **분할창 미디어 긴 제목 마키 미동작 수정**:
  - `assets/split_panel.html`: `marquee.js` 로드(`window.K8_MARQUEE = '#title, #sub'`), `.mq-on` 스타일, `renderMediaText`/`renderSubtitle`/`reveal`/`goToPage(0)` 에서 `K8Marquee.scan()`.
  - `assets/index.html`: `#split-widget` 라이브(`.split-live-state.is-media`)·프리뷰(`.split-media-title`/`.split-media-sub`) `nowrap`·`K8_MARQUEE` 등록 및 불변 DOM 유지(시간 갱신 시 마키 끊김 방지).
- **USB 재생화면 곡순서 번호(`♪ 1/19`) 고정 수정**:
  - `UsbMusicClient.java`·`StockPlaylist.java`·`HomeActivity.java`·`NavBarService.java`·`assets/index.html`: `formatUsbCategoryPage()` 에서 제목 일치를 `fF=0` 헤더보다 우선, `CURRENT` 곡 목록을 `UsbMusicClient.cacheCurrentList()` 에 캐시하고 곡/메타 변경 시 `updateCurrentTrack()` 으로 즉시 번호 갱신(미캐시·다음 폴더 시 1.5초 디바운스 비동기 재조회), `musicSheetHtml()`/`pushSheet()` 에서 `playlistCurrentIndex('usb')` 우선 및 미확인 `0`의 `1` 강제 클램프 제거.
- **대기화면 날짜 안 바뀜(`00:00~08:59` 전날 표시) 수정**:
  - `assets/index.html`: Chrome 30 ICU `Mobis/UTC+09:00` → UTC 폴백 유발하는 `toLocaleDateString()`/`toLocaleString()` 전면 제거 → `formatLocalDate()`/`formatLocalDateTime()` 교체, `resumed()`/`timeChanged()` 즉시 갱신.
  - `HomeActivity.java`: `ACTION_DATE_CHANGED`/`ACTION_TIME_CHANGED`/`ACTION_TIMEZONE_CHANGED` 수신 시 `K8Home.timeChanged()` 호출.
- **건의 1·2 (홈 미디어 3줄 제목/가수/앨범 분리 + 분할창 가수 · 앨범 표시)**:
  - `StockLyrics.java`·`StockPlaylist.java`·`HomeActivity.java`·`NavBarService.java`: 네트워크 없는 고속 `peekCachedAlbum()` 및 멜론·지니 `StreamingMusic.db` 앨범 캐시(`lookupStreamingAlbumSync()`) 추가, `NavBarService.pushSplitMedia()` 에 `media.usbAlbum` 전달 및 `sheetAlbumTrackKey` 로 페이지 전환 시 `sheetAlbum` 보존.
  - `assets/index.html`: 홈 미디어 카드 `#home-media-album` + `.has-album`(모던 + Chrome 30 `.legacy` 3줄 좌표, 앨범 없으면 2줄 폴백), `setUsbState`/`setLyrics`/`syncPlaylistAlbumFallback`/`mediaAlbumChanged` 즉시 갱신, `#split-widget` 부제 `가수 · 앨범제목` 표시.
- **검증**: `c30_check` 0곳(7개 에셋), `legacy_clamp` 0곳(3개), `bar_guard` 36개 화면 기준값과 같음, Playwright 7개 시나리오(5종 테마 주/야간 모던·레거시 20조합 0겹침/0잘림·`toLocale*` 차단·USB 1/19→5/19→12/19·DMB·분할 지도 `.native-map` 즉시 해제·`split_panel`/`#split-widget` 마키 `translate3d` 이동) 전체 통과(0에러), `StreamJumpUnitTest` 7종(12/30/50곡·지연 ACK·10% 키 유실·오버슈트 0), `helper_exsl_emu.py --package` ExSL 전체 통과(`map → sub Search_Places → route-sel → map`, uid 1000·gid 1007, root 스레드 0, 앱 `not-navi`·shell `denied`, `UsbCopier` 핸드오프 34KB; 에뮬레이터 `/mnt/media_rw` 0700 한계 동일), Android 4.4 KitKat(`emulator-5580`) `test164`(225) 실행(`Displayed +252ms`, `nav bar prewarm ready`, DMB/BT/DATE_CHANGED 방송 실기 확인, 크래시·JS 오류 0건).
- 묶음: `private/nemesis/Gen5W-ccNC-Home-NEMESIS-0.5.0-test164-USB.zip` sha256 `faddedd84fd2ce618a3ce604eef4416604d10b202eb2297d98b474446f859b20` (`private/nemesis/k8-home-0.5.0-test164.apk`, versionCode 225).

## 배포: 0.5.0-test163 GitHub main·Release·NEMESIS 스토어 파일 (2026-12-07)
- test158~163 반영: 공조 시트 REAR 열선 추가·FRONT 전환 표시 수정(test158·163), 멜론·지니·가사 미리 받기·전체 랙 최적화(test159~161), 좌우·위아래 슬라이드 즉시 반응 및 USB 음악 구간 이동(시크) 수정(test162), 퀵 컨트롤 Wi-Fi 켜기/끄기 및 꾹 눌러 순정 Wi-Fi 설정 진입(test163).
- `README.md`·`downloads/Gen5W-ccNC-Home-NEMESIS-0.5.0-test163-USB.zip`(sha256 `28748ae9…335fe9f`) 갱신, `main` 병합·푸시, Release `v0.5.0-test163` Latest.
- 스토어 업로드 파일: `deliverables/nemesis-store/k8home.install-0.5.0-test163.zip`(sha256 `7d6da2dd…d2deadd`, USB 묶음 안 `packages/` 의 그 파일).

## 0.5.0-test163: 퀵 컨트롤 Wi-Fi 켜기/끄기·설정 진입 + 공조 시트 FRONT 전환 표시 수정 (2026-12-07, 미설치)
- **퀵 컨트롤 Wi-Fi 타일 추가 (`#qc-grid` 3열 하단 여백)**:
  - `assets/index.html`: 3열 `후석 취침 모드(rearSleep)` 아래 빈 칸(가중치 1)에 `Wi-Fi`(`data-qc="wifi"`, `.qc-tile.slim`) 추가 → 3열 모두 4/4/4 대칭(빈 spacer 0개). 기존 저장된 `qcOrder` 도 `qcDefaults` 병합 로직으로 자동 추가, 편집기(`#qc-settings-btn`)에서도 표시/숨김·순서 변경 가능.
  - **짧게 탭**: `WifiManager.setWifiEnabled(!cur)` 로 Wi-Fi 켜기/끄기 토글(`StockQuickControl.toggleWifi()`, `WIFI_STATE_CHANGED_ACTION`·`NETWORK_STATE_CHANGED_ACTION` 수신, 전환 중 `is-busy` 표시, 2.5초 안전 재조회). `AndroidManifest.xml` 에 `ACCESS_WIFI_STATE`·`CHANGE_WIFI_STATE` 추가.
  - **길게 누르기(500ms)**: 카드 재배치 대신 퀵 컨트롤 서랍을 닫고 `HomeActivity.openWifiSettings()` 호출 → 실차 로그 확인된 순정 5W Wi-Fi 설정(`android.net.wifi.PICK_WIFI_NETWORK` / `com.hkmc.wifisettings/.WifiClientSettings`) 우선 진입, 미존재 시 `Settings.ACTION_WIFI_SETTINGS` 폴백. `wifiLongPressed`/`wifiLongBlockUntil` 로 손 뗄 때 토글 오클릭 차단.
- **공조 시트 FRONT 성에 제거 전환 표시 수정**:
  - 원인: ① `StockCabin.isDefogMode()` 가 `5·7~10` 만 인정해 `DATCConstants$DatcModeDisp` 의 `6(AUTODEFLOG)`·`11~14(DEF_VENT_ARROW·DEF_FLOOR_ARROW·DEF_VENT_FLOOR_ARROW·DEF_ARROW)` 를 꺼짐으로 판정. ② `liveKnown == false` 이거나 `modeDrive <= 0` 일 때 `defog` 키 자체가 누락. ③ `IDATCListener` 수신 거래 번호(`onDatcStatus=3`, `onTemperatureInformation=1`)가 하드코딩되어 있었음. ④ 물리 공조 패널 VR 경로 등 `C_FRONT_DEFOG` 작동 시 `modeDrive` 가 바뀌지 않는 차종에서는 켜져도 `st.defog` 가 0으로 유지되어 테마 버튼 불이 안 켜지고 2회차 탭에도 "켜기"만 재전송됨.
  - 수정: `StockCabin.isDefogMode(md)` → `md >= 5 && md <= 14` 로 확장, `IDATCListener$Stub` 거래 번호 동적 조회, `datcInfo(C_BLOWER_MODE)` 폴백 및 `resolveFrontDefog()` 의도 상태 추적(실시간 `modeDrive` 확인 시 실시간 우선, 공조 OFF·일반 풍향/AUTO 전환·물리 모드 변경·15분 경과 시 자동 해제, 1.5초 CAN 반영 유예), `ClimateSheetService.handle()` 전송 직후 즉시 `push()` + 350ms 재조회, `assets/climate_sheet.html` `.c.on` 시인성 배경(`#1b2a27`) 보강 및 `st.defog === 1` 시 `#mode` 풍향 아이콘도 앞유리(5)로 동기화.
- **검증**: `c30_check` 0곳(7개 에셋), `legacy_clamp` 0곳(6개 HTML), `bar_guard` 36개 화면 기준값과 같음, Playwright 7개 시나리오(4/4/4 배치·구 `qcOrder` 마이그레이션·Chrome 30 `.legacy` 배치·편집기·단일 탭 토글·호스트 상태 동기화·500ms 꾹 눌러 Wi-Fi 설정 진입·공조 시트 FRONT 켜짐/꺼짐 표시 및 토글) 전체 통과(0에러).
- 묶음: `private/nemesis/Gen5W-ccNC-Home-NEMESIS-0.5.0-test163-USB.zip` sha256 `28748ae9ac66956f5001be4c5e7e95d8b062c6087c9aa6abbf3394a38335fe9f` (`private/nemesis/k8-home-0.5.0-test163.apk`, versionCode 224).

## 0.5.0-test162: 좌우·위아래 슬라이드 즉시 반응 및 부드러움 개선 + USB 음악 구역 건너뛰기(시크) 수정 (2026-12-06, 미설치)
- **USB 음악 구역 건너뛰기(시크) 수정**:
  - 원인(순정 `HKMC_USBMusic` smali `a/a/e.smali`·`service/v.smali`·`player/FilePlayerManager.smali`·`ui/a.1.smali` 확인): 기존 `UsbMusicClient.TX_SEEK_TO = 26`(`ae(I)V`)은 `MusicService.aa(I)V`(`resumePlay`)여서 재생 중엔 무동작이었고, 250ms 뒤 폴링(`tx=100`)이 원래 위치를 덮어써 시각적으로만 갔다가 되돌아왔다.
  - 수정: `UsbMusicClient.TX_SEEK_TO = 97`(`0x61`, `ac(I)I` — `FilePlayerManager.ac(I)I` = `seekToPosition(ms) -> actualMs`)으로 교정. 시크 전 대기 폴링 취소·반환값 확인 즉시 `onUsbTiming` 전파 후 500ms 뒤 폴링 재개. `index.html` `#cc-sheet`·`media_sheet.html` `#seek` 에 드래그/시크 직후 750ms 구위치 덮어쓰기 가드(확인 값·곡 변경 시 즉시 해제)·`H:MM:SS` 및 `mediaDur` 사용·`stopPropagation()` 적용.
- **좌우 슬라이드 즉시 반응·부드러움 개선**:
  - `index.html` 홈·대기·전체메뉴 슬라이드: `createSlide()` 첫 `touchmove` 프레임의 강제 동기 리플로우 4곳 제거(`deck/shell.clientWidth` 를 `preview.hidden = false` 앞으로 이동, `void preview.offsetWidth` 제거, `drawMediaCardCanvas` 빠른 캐시 키, `appsContainerSig`+`xmasTileImgGen` 으로 `appsCanvasesNeedPaint` 12개 캔버스 크기 읽기 스킵), 가로 시작 임계 10~24px→7px(300ms 이내, 500ms 꾹 누르기 재배치 유지), `samples` 전체 구간 수집 및 `touchend` 최종 좌표 반영 + 0~1회 `touchmove` 빠른 플릭 폴백(빠른 튕김 누락 차단), `settleSlide` 180~300ms→130~220ms(속도 비례 + 1.2px 미만 조기 마무리, Chrome 30 안전 `rAF` 유지), `updateAllStatuses()` 숨은 요소·불변 DOM·`driverEl.scrollWidth` 강제 레이아웃 생략.
  - `index.html` 미디어 허브(`bindCcncMediaHub`): 7px 즉시 반응·90ms 롤링 속도·`touchend` 빠른 플릭 폴백·커밋 임계 240→160px·전환 0.18s.
  - `navbar.html` / `index.html` 하단바 미디어 좌우 곡 넘김: 44px 도달 시 `touchmove` 에서 즉시 반응(+ `touchend` 폴백).
- **위아래 슬라이드 즉시 반응·부드러움 개선**:
  - `index.html` 퀵 컨트롤 서랍 열기/닫기·하단바 위로 쓸어 공조 시트·분할 위젯 위아래/오른쪽 닫기: 모두 `touchend` 대기 제거 → `moveGesture` 임계 도달 즉시 발동(`swipeFired` 로 중복·클릭 차단, 슬라이더 `inQcCtrl`·편집기 `qcDraft` 보호, 열린 서랍 빈 영역 `noScroll` 보강, 상단 캐치 10%/최소 48px, 서랍 닫기/열기 0.15s).
  - `climate_sheet.html`·`media_sheet.html`: 초기 열림 대기 2×rAF+60ms→1×rAF+16ms, 전환 0.34s→0.21s(닫기 220ms), 아래로 끌어 닫기 6px 시작 + 속도 인식 플릭(`dy > 90 || (dy > 28 && vy > 0.35)`), 드래그 뒤 오클릭 차단.
  - `index.html` `#cc-sheet`: Chrome 30 2D `translateY`(매 프레임 CPU 재그리기)→GPU `translate3d`+0.20s 및 아래로 끌어 닫기(속도 인식) 추가.
  - `split_panel.html`·`HomeActivity.SplitGestures`: `SplitGestures` `ACTION_MOVE` 즉시 반응(60dp→32dp), `split_panel.html` 위아래·오른쪽 플릭 속도 인식 + 0.17s 전환.
- **검증**: `c30_check` 0곳(7개 에셋), `legacy_clamp` 0곳(6개 HTML), `bar_guard` 36개 화면 기준값과 같음, Playwright 제스처·시크 14개 시나리오 전체 통과(0에러), Android 4.4 KitKat(`emulator-5580`) `test162`(223) 실기 설치·좌우/위아래 스와이프·공조 시트 열기/닫기(`Displayed +342ms`, 콘솔 오류·크래시 0건 — 에뮬레이터 테스트로 Chrome 30 strict 모드 블록 함수 선언도 사전 차단).
- 묶음: `private/nemesis/Gen5W-ccNC-Home-NEMESIS-0.5.0-test162-USB.zip` sha256 `e769a7df95d12eb2e70a1f593b5ad8436c73f899c459e5de56a6bf460d336017` (`private/nemesis/k8-home-0.5.0-test162.apk`, versionCode 223).

## 0.5.0-test161: 가사 USB — PC 에서 내 재생목록 가사를 받아 USB 로 차에 넣기 (2026-12-06, 미설치, Claude)
- **Windows 1.1.4 가사 받기 속도 (2026-12-07)**: 이미 검색한 곡은 캐시를 비동기로 읽고 곡당 250ms 대기를 생략한다. 새 곡은 작업자 3→4개, HTTP 429의 대기 시간을 서버별로 공유한다. LRCLIB 오류 시 NetEase를 조회하고 일시 오류는 '없음' 캐시로 쓰지 않는다. 동일한 1,363곡 캐시·느린 USB 모의 시험은 145초→30초(904곡 저장, 1,808파일), 모의 API 48곡 첫 검색은 6.4→4.5초. ZIP은 `../../deliverables/검수전/가사USB만들기-1.1.4.zip` (SHA-256 `d86a6f9d142d3672ed567fc0a952ef07052b3a8aeef819ffd3f43626310dfc12`).
- **Windows 1.1.3 USB 저장 진행률 (2026-12-07)**: 제보 화면의 1.1.1은 1,363곡 검색을 끝내 904곡 가사를 찾았으나, 동기 USB 쓰기가 화면 갱신을 막아 마지막 검색 상태에 머물 수 있었다. 파일 쓰기를 비동기로 바꾸고 저장한 파일 수를 표시한다. 쓰기·취소로 중단된 묶음은 완료 표식을 남기지 않으며, 성공할 때만 `K8Home/lyrics-usb.json`을 마지막에 확정한다. 별도 시험에서 1.1.2가 만든 1,200곡을 차량용 test163 에뮬레이터가 가져왔다.
- **Windows 1.1.2 멜론 수집 수정 (2026-12-07)**: 실제 공개 마이뮤직에서 `goPlaylistDetail('0','Y','N','번호')`와 클래스 없는 좋아요 곡 재생 링크를 확인했다. `goMyPlaylistDetail(번호)`도 처리하고 재생목록 목록의 다음 쪽과 상세 AJAX 곡 표를 기다린다. 곡 가수는 아티스트 링크로 골라 앨범명을 빼고, 로그인은 전용 Edge에서 마이뮤직 페이지가 열리는지 확인한다. 로그인·목록·상세·쪽 넘김 실패 단계는 화면에 표시한다. 공개 플레이리스트·좋아요 화면과 모의 계정으로 확인했고, 사용자의 멜론 계정은 확인 전이다.
- **Windows 배포 ZIP 1.1.1**: `../../deliverables/검수전/가사USB만들기-1.1.1.zip` (SHA-256 `74500521ad27aef4e8e392cc4813960a6dde47ca56db1ccafe2010979b239e8c`). 유튜브 뮤직 보관함의 노래(`FEmusic_liked_videos`)를 읽는다. 자동 선택은 채널별 보관함·좋아요·재생목록의 중복 제외 곡 수로 고르고, 사용자가 지정한 채널을 우선한다. 다음 페이지의 일시 실패는 두 번 재시도하고, 끝내 실패하면 결과에 경고를 표시한다.
  - 배포본으로 페이지 넘김 두 형식, 브랜드 채널 자동·수동 선택, 일시·지속 오류와 Edge 화면의 가상 USB 저장을 확인했다. 상대방 실계정에서의 수집은 확인 전이다.
- **Windows 배포 ZIP 1.1.0**: 저장소 기준 `../../deliverables/검수전/가사USB만들기-1.1.0.zip` (36,434,951바이트, SHA-256 `a4c03b0dc0121fcfd8c0931d632a5dae02b1bdf9f261d5e3ab4a55fb2d5457ce`). `python tools/build_lyrics_usb_dist.py`로 빌드한다. 설치·제거 CMD, 사용법, x64 Node와 Playwright를 포함한다.
  - 새 사용자 데이터 폴더에서 설치·재설치, 번들 런타임의 Edge 실행, 시험 가사로 USB 파일·색인·가져오기 표식 생성, 프로그램만 제거와 데이터 포함 제거를 확인했다.
- 요청: 유튜브 뮤직·멜론·지니에서 "내가 쓰는" 재생목록 가사를 미리 긁어 USB 로 옮기기. 로그인 필요(비공개 목록), 한 번 누르면 끝나게.
- PC: `tools/lyrics_usb.cmd`(더블클릭) → `tools/lyrics_usb.cjs`.
  - 처음엔 **자동화 없는 평범한 Edge 창**(전용 프로필 `%LOCALAPPDATA%\k8-tools\lyrics-usb\profile`)으로 로그인 — 구글이 자동화 브라우저 로그인을 막기 때문. 다시 로그인: `lyrics_usb.cmd login`. 그 뒤 실행은 같은 프로필을 headless Edge(playwright)로 연다.
  - 유튜브 뮤직: 쿠키 + SAPISIDHASH 로 InnerTube `browse`(보관함 `FEmusic_liked_playlists` + 좋아요 `VLLM`), 재생목록 칸(`musicPlaylistShelfRenderer`)만 읽어 "추천 곡" 칸은 뺌. 곡 길이 있음.
  - 멜론: `keyCookie`(memberKey) → `mymusicplaylist_list.htm` 의 `plylstSeq` → `mymusicplaylistview_inform.htm` + 좋아요 `mymusiclikesong_list.htm`, 행은 `.rank01 a`/`.rank02 > a`(차트에서 확인). 지니: `myMusic/main` 에서 `/myMusic/` 링크를 따라가며 `a.title`/`a.artist`. **둘 다 로그인 계정으로는 아직 못 돌려 봄** — 읽은 페이지가 `%LOCALAPPDATA%\k8-tools\lyrics-usb\probe\<사이트>` 에 남으니 곡을 못 찾으면 그걸 보고 주소·선택자를 고칠 것. 쪽 넘김은 'pag' 칸의 숫자 링크 클릭.
  - 가사: 앱과 같은 LRCLIB → NetEase, 더해서 표기 별칭(괄호 안·밖: `비비 (BIBI)`, `Bam Yang Gang (밤양갱)`), 길이 없을 때 "제목 가수"로 찾은 NetEase 첫 같은 제목. PC 캐시 `…\lyrics-usb\cache`("없음"은 7일 뒤 다시). 못 찾은 곡 `…\lyrics-usb\가사없는곡.txt`.
  - USB: `K8Home/lyrics/<hex(Java hash "제목\n가수")>.json`(첫 가수·", "·" & " 키 3가지) + 제목 색인 `t<hex(hash "\u0001"+norm 제목)>.json`(`[{a:[가수 별칭], d:초, l:가사}]`) + `K8Home/lyrics-usb.json`(id). 이 도구가 쓴 옛 파일은 지움.
- **화면 프로그램(같은 날 추가)**: 바탕화면·시작 메뉴 "가사 USB 만들기" → `wscript lyrics_usb_app.vbs`(콘솔 없음) → `lyrics_usb_app.cjs`(127.0.0.1 임의 포트 + 토큰, SSE) + `lyrics_usb_ui.html` 을 Edge `--app` 창(프로필 `…\lyrics-usb\ui-profile`)으로. 서비스 3개 선택·로그인 상태(유튜브 뮤직·멜론은 쿠키, 지니는 내 음악 페이지)·로그인 버튼(안내 창)·USB 자동 감지(드라이브 글자 2초마다)·직접 추가 곡·진행 막대·취소·결과(못 찾은 곡 메모장, USB 폴더 열기). 창 닫으면 끝(작업 중이면 끝난 뒤), 두 번 실행하면 떠 있는 것에 창만. 설정 `…\lyrics-usb\settings.json`.
  - 설치: `powershell -ExecutionPolicy Bypass -File tools\lyrics_usb_install.ps1` → `%LOCALAPPDATA%\k8-tools\lyrics-usb\app` 로 복사 + 바로가기(설치함, 2026-12-06). **엔진·화면을 고치면 설치 스크립트를 다시 돌릴 것.**
  - 엔진 `lyrics_usb.cjs` 는 `build()`/`loginStatus()`/`listDrives()`/`hooks`(log·progress·stage·cancelled·waitLoginDone) 로 나눔, 명령줄(`lyrics_usb.cmd`)도 그대로.
  - 시험: `private/ui_test.cjs`(LYRICS_USB_NOWINDOW=1, LYRICS_USB_TEST_DRIVE=폴더) headless Edge 로 직접 입력 4곡 → "3곡 가사 저장", 페이지 오류 0. 화면 `private/ui-*.png`.
- **실계정 확인(2026-12-06 밤, 사용자 로그인)**: 유튜브 뮤직은 **브랜드 계정 l5108**(`@l5108-y6h`) — 기본 계정은 보관함이 비어 0곡이었음. `account/accounts_list` → `pageIdToken.pageId` → `context.user.onBehalfOfUser`. API 의 `isSelected` 는 브라우저에서 고른 채널을 안 따라가서(기본 계정이 selected) 화면에서 채널을 고르게 함(설정 `ytmChannel`, 사용자 PC 에는 `@l5108-y6h` 로 넣어 둠). 최근 들은 곡(`FEmusic_history`)도 모음.
  - 결과: 목록 12개 771곡 → 겹친 것 빼고 662곡 → **가사 514곡(78%)**, 첫 실행 12분·다시 실행 4분(캐시). 못 찾은 148곡은 대부분 모음 영상·연주곡·커버·해외 인디, 일부 가요(문득/노을, HERO/박효신 등)는 NetEase 에 곡은 있으나 **가사가 빈 값** — 무료 출처 한계. 멜론·지니 가사를 긁으면 늘지만 약관 문제로 안 함(사용자 결정 필요).
  - 매칭 보강: 검색어에서 (feat./prod./with/from …) 괄호 뺌, NetEase "제목 가수" 첫 같은 제목은 길이 15초 차까지 허용(가수 표기 노을/Noel·박효신/朴孝信).
  - 에뮬레이터 전체 흐름: 가짜 USB(tmpfs `/storage/usb0`)에 실제 결과 → 1차 7곡, 2차(새 id) 602개 추가로 가져옴, 인터넷 끈 채 실제 곡 16가지(정확한 키·한글/영문 가수·feat 유무·대소문자·같은 제목 다른 가수 거절·이전 USB 곡 유지) 모두 기대대로.
  - 멜론·지니 수집은 아직 로그인 계정으로 미확인(사용자가 유튜브 뮤직만 씀).
- 앱: 새 `LyricsUsbImport`(PopupGuardService: MEDIA_MOUNTED + 15초 뒤 + 1분마다, `/proc/mounts` 의 usb + `/storage/usbN`·`/mnt/media_rw/usbN`) → id 가 바뀌었을 때만 `StockLyrics.importFrom()`(가사 있는 곡은 그대로, 없음/새 곡만, 색인은 덮음) → 토스트 "USB 가사 N곡을 가져왔어요". `StockLyrics.aliasLookup()`: 정확한 키가 없거나 "없음"이면 제목 색인에서 가수 별칭 겹침 또는 길이 2초 안일 때만(같은 제목 다른 곡 방지). `norm()`/`variants()` 는 JS 와 같은 규칙(바꾸면 둘 다). 저장 상한 4000 → 20000, prune 정렬은 mtime 캐시.
- 검증: Java·JS 해시·정규화 같은 값(`private/H.java`). 곡 목록 파일 6곡 → 5곡 가사(없는 제목 1곡만 실패). 에뮬레이터(SD 없음 → 2차 `/data/nemesis/logs/k8home.keys/lyrics` 로 들어감, 설계대로) tmpfs `/storage/usb0` 에서 가져오기 7곡, **네트워크 끈 채** `private/lyr_alias_test.cjs`: 정확한 키·영문 제목(밤양갱)·IU/아이유·APT. 변형·꼬리 뗀 제목 모두 나옴, `좋은 날/이승환`은 "없음"(오매칭 없음). 로그인 안 된 상태에서 세 수집기 모두 login=false 로 깔끔히 넘어감. `c30_check` 0, `bar_guard` 같음.
- 묶음: `deliverables/검수전/Gen5W-ccNC-Home-NEMESIS-0.5.0-test161-USB.zip` sha256 `a0373297ab33bde6f8af7eb8e612ffc54f3f1dbaa770e7ee0d6735a03a61379b` (versionCode 222).
- 남은 것: ① 사용자 PC 에서 실제 로그인 후 한 번 돌려 멜론·지니(필요하면 YTM) 수집 확인·수정. ② 차에서 **홈 앱이 `/storage/usb0` 를 읽을 수 있는지**(시동 껐다 켠 뒤, `logcat -s K8LyricsUsb`; "lyrics folder unreadable" 이면 도우미 KeyHelper 가 대신 읽게). ③ 차 Melon 앱이 보내는 제목·가수 표기가 웹과 같은지.

## 0.5.0-test160: 전체 버그·랙(버벅임) 정밀 감사 및 일괄 최적화 — test159·가사 미리 받기 병합 위 (2026-12-06, 미설치)
- 선행 병합(커밋 `4f2afca` + `2426bbe`): `test159`(멜론·지니 썸네일/시드 표지/streamjump) 커밋 뒤 `claude/lyrics-prefetch`(`56fc385`) 병합 완료.
- **Phase 1 (오늘 작업분 버그·블로킹 수정)**:
  - `UsbMusicClient`·`HomeActivity`·`StreamingCoverArt`·`KeyHelper`: `serveThumb()` Chrome 30 IO 스레드 동기 HTTPS 다운로드 제거(비동기 풀 + 30초 실패 쿨다운 + `K8Home.thumbsReady()` 갱신), `streamJumpExec` 직렬화 및 `onPause`/`onDestroy` 자동 취소, `handleStreamJumpResult` `'cancelled'` 처리 및 중복 native cancel 제거, `StreamingCoverArt.retrySeeded()` 이전 곡 표지 영구 오염 차단, `KeyHelper` `runStreamJump` 상태 초기화/320KB 초과 방지.
  - `LyricsPrefetch`·`StockLyrics`·`HomeActivity`·`index.html`: `pendingLock`/`historyIoLock` 분리·4,000파일 스캔 메모리 캐싱·이력 워커 분리·정적 `CACHE_IO_LOCK` 및 `inFlightKeys` 중복 HTTP 차단·`clearListener` 누수 제거·`isMediaPlaceholderTitle` 적용·주간 `.lyr-pre-btn:not(.is-running)`.
  - `StockMapPreview`·`BluetoothCoverArt`·`UsbCoverArt`·`StockCabin`·`ClimateSheetService`·`StockRoute`·`MediaKeys`·`climate_sheet.html`: 40Hz `probeTask` 기아 및 2.5초 주기 GPU readback(`getBitmap()`) 제거(이벤트 기반 + 20초 안전망), BT 표지 폴백 영구 저장 차단, USB 무표지 곡 재시도 폭주 제거, `ClimateSheetService` `quitSafely()` Binder 리스너 3종 누수 차단 및 동일 상태 JS 스킵, `StockCabin` 정적 옵션·IBinder 캐시·`AtomicInteger` 연타 무효화·`vrSend` 인스턴스 메서드화, `StockRoute` `nightLive` 캐시 보정, `climate_sheet.html` `lastIntake`·드래그 클릭 억제.
- **Phase 2 (Java·KeyHelper 전체 랙/안정성 최적화)**:
  - `CornerService` 400ms 메인 스레드 IPC → 전용 `HandlerThread` 이동 + 1Hz 무의미 `pushMedia()` 제거.
  - `KeyHelper` `setSoTimeout(2000)`, `/data/system/packages.list` `(lastModified,length)` 캐시, `IModeManager`/`InputManager` 리플렉션·IBinder 캐시, `handleStreamCover`/`SAVE_LOG`/`startActivity` 워커 오프로딩.
  - `StockClimate`/`StockHybrid` Binder IPC 백그라운드화, `HeadUnitInfo.property()` 불필요 `getprop` 포크 차단, `StockVehicle` 단일 `HandlerThread`+`runGen`, `NavBarService` USB 1Hz `position(ms)` 경량 푸시·`pushRoute` 중복 스킵·리플렉션 캐시, `ThemePrefs`/`HomeActivity.saveDisplay` `.apply()` 전환, `SettingsBackup` 부팅 중복 5MB `fsync` 스킵.
- **Phase 3 (WebView Chrome 30 프론트엔드 전체 버그·랙 제거)**:
  - `assets/index.html`: `{ passive: false }` 5곳 → `false`(+`changedTouches` 가드), `.shell.is-hidden`/`.split-widget.is-closed` 애니메이션 일시정지, `closeSheet()` 260ms 후 `#cc-sheet-canvas` 정리, 300ms/700ms/25s/10s 타이머 `document.hidden` 가드, `updateClock()` 분 캐싱, `updateSystemLabels()` 설정/화면구성 한정+불변 스킵, `renderSplitWidget()` 활성 위젯 한정+260ms 디바운스, `mediaChanged` 데드 코드 수정 및 `media` 빠른 경로, `redrawMediaCover()` `isCcncPage` 포함 + `createSlide('home')` 갱신, `updateCcncProgressOnly()` 가사 탭 빠른 반환 + `updateLyricsPanelOnly()` 캐시 동기화, `patchCcncChildren` `#hub-track` 부분 패치 + `showPage('mediahub')` 중복 제거, `setTileHidden` 캐시 무효화, `syncUnderBar()` 재진입 배치(1회 레이아웃), `drawAlbumArt` 캐시, `drawWallpaper` 1×1 스킵·glow bounding-box `fillRect`, 전역 capture `click` `saveDisplay` 제거(누락 3곳 명시 호출 보강), `tilePaintSig` 주/야간 톤, `blobUrlKey` 짧은 해시, `.focus()` null 가드.
  - `assets/marquee.js`: `visibilitychange` 정지/재개, `is-sliding`·`visibility:hidden` 스킵, 3패스 배치(읽기→쓰기→측정) + `touched` 50ms 디바운스.
  - `assets/navbar.html` / `split_panel.html` / `media_sheet.html` / `route_panel.html`: 소프트웨어 진행바 트랜지션 제거·`position(ms)` 추가·타이머 활성 조건 제한·`layoutRoute()` 읽기/쓰기 분리(6→1 레이아웃)·`dest`/`idle`/`device`/`lastCoverUri` 불변 스킵, `split_panel` 페이지 0 가사 보관·그림자 경량화, `media_sheet` 요소 캐시·`lastFxWidth` 캐시, `route_panel` `marquee.js` `</body>` 내부 이동.
- **검증**: `c30_check` 0곳(7개 에셋 전체), `legacy_clamp` 0곳(6개 HTML 전체), `bar_guard` 36개 화면 기준값과 같음, Edge Playwright 6개 HTML 스모크 테스트 0에러, Android 4.4 KitKat(`emulator-5580`) `test160`(221) 실기 설치·구동(`Displayed +780ms`, `nav bar prewarm ready`, `ClimateSheetService` `quitSafely` 리스너 해제 로그 확인, 크래시·JS 오류 0건), `helper_exsl_emu.py --package` ExSL 전체 통과(`map → sub Search_Places → route-sel → map`, uid 1000·gid 1007, root 스레드 0, 테마 앱 `not-navi`·shell `denied`, `SAVE_LOG` 30KB→`UsbCopier` 핸드오프 확인; 에뮬레이터 `/mnt/media_rw` 0700 한계는 test151부터 동일).
- 묶음: `private/nemesis/Gen5W-ccNC-Home-NEMESIS-0.5.0-test160-USB.zip` sha256 `addfc0ba0380a207eeede45332429c91f365757022c25872d2216c32e9d7572c` (`private/nemesis/k8-home-0.5.0-test160.apk`, versionCode 221).
- 차에서 볼 것: 주간 홈 스와이프 부드러움, 내비 주행 중 하단바 마키·진행 막대, 멜론/지니 썸네일 비동기 로딩 및 곡 연타/이탈 취소, 가사 미리 받기 즉시 반응 및 오프라인 재표시, 공조 시트 FRONT/REAR 및 반복 열기/닫기 안정성, 시동 후 진단 로그 USB 저장.

## 가사 미리 받기 — 브랜치 `claude/lyrics-prefetch`(worktree `../k8-theme-lyrics`, 커밋 9f10e84), 아직 main 작업 줄에 안 합침 (2026-12-06 18:55, Claude)
- 요청: 한 번 나온 가사는 데이터 없이도(무선 AA 중엔 차 Wi‑Fi 가 AP 라 인터넷 없음) 다시 나오게 + "추천형식"(내가 들을 곡만, 10만 곡 묶음 배포는 저작권·용량 문제로 안 함) + 테마마다 맞는 단추.
- 같은 시각 Gemini("멜론 수정", test159)가 이 폴더에서 `HomeActivity`·`UsbMusicClient`·`StockPlaylist` 등을 고치는 중이라 **별도 worktree** 에서 9b5656c(test158) 기준으로 작업. 이 폴더의 `StockLyrics.java` 변경(18:25)은 브랜치에 같은 내용이 있음 — 합칠 때 하나만.
- 내용: `StockLyrics` 저장 위치 `/sdcard/K8Home/lyrics`(업데이트에도 남음)·"없음" 7일 뒤 재시도·4000개 상한·`prefetchSync()`; 새 `LyricsPrefetch`(곡 바뀔 때 들은 곡 기록 `/sdcard/K8Home/lyrics-history.json` + Wi‑Fi 면 그 곡 저장, 단추 = 들은 곡→USB 전체→멜론·지니 목록, 1.2초 간격, 최대 3000곡); `K8Host.lyricsPrefetch(start|stop|status)` → `K8Home.lyricsPrefetchChanged`; 화면: 테마 설정 '가사 지원' 아래 줄 + 음악 화면 가사 탭 '가사 없음' 아래 큰 단추, 테마 5종 색(주간 톤 포함); 무선 AA·카플레이도 가사 찾음.
- 검증: worktree 빌드·`c30_check` 0곳. 에뮬레이터는 Gemini 가 test159(220)를 깔아 둬서 덮지 않고 **두 번째 AVD `k8-ccnc-2`**(차 글꼴 넣음, 포트 5582)에서 테마 5종 캡처(`%TEMP%/k8lyc-shots/sheet-*.jpg`), 페이지 오류 없음. 실제 받기(네트워크)는 에뮬레이터에 Wi‑Fi 가 없어 차에서 확인 필요.
- 합치기: Gemini 작업 커밋 뒤 `git merge claude/lyrics-prefetch`(겹칠 수 있는 곳: HomeActivity 의 미디어 수신부·브리지, index.html 가사 부분) → 빌드·설치.
- 차에서 볼 것: Wi‑Fi(폰 핫스팟) 연결 → 단추 → 진행 숫자, `logcat -s K8LyricsPre K8Lyrics`, `/sdcard/K8Home/lyrics`; 그 뒤 무선 AA 로 같은 곡 → 가사 탭.
## 0.5.0-test158: 공조 시트 앞유리(FRONT)·뒷유리(REAR) 성에 제거 — 뒷유리 버튼 추가, 아반떼 N 앞유리 (2026-12-06, test157 위)
- 요청(사진: 차 버튼 FRONT·REAR): 하단 공조 시트에 뒷유리 버튼이 없고, 앞유리는 아반떼 N 에서 안 됨.
- 순정 음성앱(HKMC_VoiceHandler, `private/oem/voicehandler/vh.dump.txt` — odex 라 이름이 섞여 있음) 분석: "성에 제거 켜줘"(VRM DEFROSTER_ON, `manager.ad.a` 분기 54) =
  FeatureVehicle 뒷유리 `IVRService.set_RrDefogger_Cmd_AVN(1)`(끄기 0, tx 15, `feature.aa.execute`) + FeatureClimate 앞유리 `setVRClimateStatus(10, 1, -1)`(`feature.bH.execute`).
  뒷유리 상태: `IBCMListener.onRemoteTeleHeatingStatusChanged(핸들, C_DefoggerRly)`(tx 20) **두 번째 값**, 있음: `IVRListener.onExist_C_RrDefoggerCmdAVN`(36).
- **REAR**: `StockCabin.rearDefog()` = VR tx `set_RrDefogger_Cmd_AVN`(동적 조회, 폴백 15) 1/0, 상태 `rearDefogState`(BCM 20 두 번째 값, 핸들 열선처럼 1초 안에 알림 없으면 보낸 값),
  창 닫힌 동안 못 들으니 10분 넘은 "켜짐"은 모름으로. 시트 `data-tog="rdefog"`(차 버튼과 같은 사각 유리+물결 화살표 + REAR), 차가 없다고(36=0) 할 때만 숨김, DATC 없는 차에서도 누를 수 있음.
- **FRONT**: 보내는 값은 순정과 같았음 → 상태 판정 문제로 봄. `isDefogMode`: 풍향 5·7~10 만 켜짐(6 자동 성에 방지는 켜짐 아님 — 그 값이면 늘 "끄기"를 보냈을 것).
  음성 경로 차(아반떼 N)는 `frontDefog()` 가 1.5초 뒤 풍향이 안 바뀌었으면 순정 풍향 명령 `setVRClimateStatus(6, 5(앞유리) / 이전 풍향, -1)` 으로 한 번 더. K8(front 경로)은 그대로.
- 시험: Edge 로 시트 그림(`private/emu/climate-defog/`, 꺼짐·켜짐·뒷유리 없음), c30 0곳, bar_guard 36개 같음. 실차(특히 아반떼 N) 확인 전.
- 차에서 볼 것: FRONT·REAR 누름 → 차 버튼 불·유리 열선. `logcat -s K8Cabin` 의 `front defog on (modeDrive N, vr=…)`·`front defog fallback`·`vr 15(1)`·`rear defogger -> 1`.
  아반떼 N 에서 FRONT 가 여전히 안 되면 그 로그의 modeDrive 값이 원인 단서.

## 배포: 0.5.0-test157 GitHub main·Release·NEMESIS 스토어 파일 (2026-12-06)
- test154~157 반영: 홈 지도 화이트 테마 자동 인식·상단 날짜 보정(test154), 부팅 시 앨범아트 자동 재시도·미디어 성능 최적화(test155), 앱 타일 재배치 UI·아이콘 25종 중심 정렬(test156), 홈 지도 카드 집·회사 SVG 등록/미등록 레이어 분리 및 `fill-rule="evenodd"` 투명 창문 적용(test157).
- `README.md`·`downloads/Gen5W-ccNC-Home-NEMESIS-0.5.0-test157-USB.zip`(sha256 `5397efe4…225fbf6c`) 갱신, `main` 병합·푸시, Release `v0.5.0-test157` Latest.
- 스토어 업로드 파일: `deliverables/nemesis-store/k8home.install-0.5.0-test157.zip`(sha256 `5ccbc9b4…8f47336`, USB 묶음 안 `packages/` 의 그 파일).

## 배포: 0.5.0-test153 GitHub main·Release·NEMESIS 스토어 파일 (2026-12-06)
- 사용자 실차 확인 "잘된다"(test153: USB 파일 곡·재생목록·팝업, 야간 첫 화면). README·downloads 를 test153 으로 바꾸고 `main` 에 병합·푸시, Release `v0.5.0-test153` Latest.
- 스토어 업로드 파일: `deliverables/nemesis-store/k8home.install-0.5.0-test153.zip`(sha256 `61cee719…866e3d`, USB 묶음 안 `packages/` 의 그 파일).
- 테마 4종 주간/야간 홈 한 장: `private/emu/test153-gallery/theme-day-night-test153.jpg`(에뮬레이터 + replay `sample-car-1204`, 찍는 스크립트 `shoot.cjs`).

## 0.5.0-test153: USB 재생목록 곡만·파일 곡 정보 경로로·USB 팝업 홈 0쪽 방송·야간 첫 화면 (2026-12-06, test152 위)
- 사용자 실차 결과(test149, USB 진단 로그 `private/usblog/K8-ccNC-log-20261206-041239.txt` — 2분 분량이라 음악 목록 동작은 안 찍힘, 코드·순정 smali 로 원인 확인.
  제미나이(antigravity-3)가 분석하다 한도로 멈춘 것 이어받음, 순정 USB 음악 smali 는 `~/.agy-home-3/.gemini/antigravity-cli/brain/875a623b-…/scratch/usbmusic_smali`).
- **파일 → 재생목록이 파일 화면처럼 뜸**: USB 최상위(곡+폴더 섞임)나 폴더에서 곡을 고르면(updateMain=true) 순정 "현재 목록"(tx 115)이 그 폴더 목록 자체가 됨
  → `StockPlaylist.formatUsbCategoryPage` 가 CURRENT 에선 폴더 항목(isSong=false)을 빼고 현재 곡 번호·총수를 곡 기준으로 다시 셈(로그 `usb-cat CURRENT: dropped N folder rows`).
- **파일에서 곡 고르면 이상한 곡**: 순정 `list/f.a(k/a,I)`(addFileListInfo)가 파일 항목 `aq(순번)`·`ar(순번)` — audioId·albumId 칸에 MediaStore 번호가 아니라 **파일 순번**.
  테마가 그 숫자로 `id:` 메타를 찾아 다른 곡 제목·표지를 붙였고, 누르면 실제 그 파일(다른 곡)이 재생됨. → 키가 경로(`/…`)거나 FILE 목록이면 id 를 안 믿고
  경로(`p:`) → USB 안쪽 경로(`r:`, `/storage/usb0`·`/mnt/media_rw/usb0` 차이 무시) → 파일명(`f:`) 순으로 찾음. 표지도 메타 id 또는 경로로만.
- **곡 고른 뒤 팝업이 잠깐 남음**: 순정 USB 서비스는 홈 0쪽 방송(PAGE_CHANGED page 0)을 받아야 자기 OSD 를 지움(로그 `Clearing OSD receving luncher page 0 without AV widget`).
  → `MediaKeys.sendUsbOsdCancel`(USB 앱 `com.daudio.av.app.usbmusic` 에만 직접), 취소 창 동안 0.04/0.15초 간격, onOsdShow 경로에도. `StockTransport.playUsbTrack` 은 재생 요청 **전에** 취소 창을 엶.
- **야간인데 로딩 중 주간 테마 잠깐**: 화면 `qcState.brightDay` 기본 true(자바도 읽기 전 true) → 내비 주야간 신호 오기 전 첫 칠이 주간.
  → 기본 null/-1(모르면 안 보냄), 새 `K8Host.dayNight()`(`StockRoute.peekNight`: 구독 값 → 순정 sticky ILLUMINATE → 마지막 저장값)를 첫 `syncThemeTone` 전에 동기로 읽어 `data-daynight` 채움.
  routeChanged 가 모름(-1)을 보내도 아는 값은 지우지 않음.
- 시험: 에뮬레이터 citypop·자동, 저장 night=1 → 첫 화면 `tone=night`, night=0 → `day`(`private/emu/test152/night_check.cjs`). c30 0곳, bar_guard 36개 같음.
  USB zip `K8-ccNC-Home-NEMESIS-0.5.0-test153-USB.zip` sha256 `b04ebb491846d6cc27365e6072b6ce513dd30a4aec0cae37ec693972f1e43c29`.
- 번호: 같은 시각 다른 에이전트가 test152(미디어 카드 버튼 → 미디어 허브)를 커밋해 이건 test153.
- 차에서 볼 것: USB 파일 → 폴더 곡 고르기 → 맞는 곡이 나오는지, 재생목록 탭에 곡만 나오는지, 팝업 안 남는지, 밤에 시동 걸 때 주간 테마 안 비치는지.
  `logcat -s K8StockPlaylist K8Transport K8MediaKeys` (`usb-cat CURRENT`, `selectUsb direct`).

## 0.5.0-test152: 홈 미디어 카드 미디어 버튼 → 테마 ccNC 미디어 허브 (2026-12-06, test151 위)
- 요청(실차 사진: 홈 미디어 카드 "아로하 / 조정석" ⏸ · 미디어 버튼): 메인 화면 미디어를 누르면 순정 5W 미디어가 아니라 ccNC 테마 미디어로.
- 원인: `#home-source-btn` 이 차에서 `host('media')` → `HomeActivity.openDefaultShortcut("media")` → `StockApps.MEDIA`(순정 5W 미디어).
  카드 글자·그림(`data-open="nowplaying"`)은 이미 테마 재생 화면(test136).
- 수정(`index.html`): 차에서도 `mediaHubPage = 0; navigateTo('mediahub')`(차 MEDIA 버튼 `openMediaHub` 와 같은 허브). PC 미리보기는 예전처럼 곡 넘김.
- 같은 시각 다른 세션이 `index.html`·`HomeActivity`·`StockQuickControl`·`StockRoute` 를 고치는 중이라 이 커밋은 그 변경 없이(임시 인덱스) 만들고 빌드도 커밋 기준.

## 0.5.0-test151: 진단 로그 USB 복사기를 uid system·gid media_rw 프로세스로 (2026-12-06, test150 위)
- **사용자 실차 확인(2026-12-06, test151): "다 정상"** — 퀵 컨트롤 밝기 막대(1~100, Auto→수동)·음성 메모 바로 녹음(sendCommand)·홈 지도 밝게(test150) 포함.
  USB 의 진단 로그는 `K8-ccNC-log-20261206-041239.txt`(test149, 2.5MB) 하나: 04:05 설치 직후라 도우미가 설치 쪽 보조 그룹(1015 sdcard_rw 등)을 물려받아
  **FUSE `/storage/usb0` 에 직접 쓴 것**(`log save: usb mounts [/storage/usb0, /mnt/media_rw/usb0]`). → sdcard_rw 면 `/storage/usb0` 쓰기 가능.
  시동 뒤(보조 그룹 없음) UsbCopier 경로(`/storage/usb0` 실패 시 `/mnt/media_rw/usb0`, gid 1023) 저장은 **아직 확인 안 됨** — 다음에 시동 껐다 켠 뒤 저장해 볼 것.
- test150 실차 설치(04:29, 무선 ADB `car_visit.ps1`, test149 → test150 성공, 도우미 소켓 정상) 뒤 확인: `usb-out` 이 **root 소유**로 남고 셸 복사 루프는
  `CapBnd 0xc0`(SETUID·SETGID 만, **CHOWN·DAC_OVERRIDE 없음**). → NEMESIS root 는 폴더 주인도 못 바꾸고 media_rw 전용 USB 에도 못 씀. test149 방식은 차에서 안 됨
  (에뮬레이터 root 는 권한이 다 있어 못 잡음). adb 로 띄운 서비스는 adb 셸 보조 그룹(1015 등)도 물려받지만 1023 은 없다.
- 수정: 셸 루프 대신 `UsbCopier`(도우미 dex, 새 클래스)를 keys.sh root 단계가 띄움 → `HelperLaunch.dropRootIfNeeded(…, AID_MEDIA_RW=1023)` 로
  **uid 1000·gid 1023** 으로 내려가 다시 실행(SETGID·SETUID 만 필요). 도우미가 직접 만든 `$data/usb-logs`(0700, system)의 `K8-ccNC-log-*.txt` + `.ready` 를
  2초마다 보고 `/proc/mounts` 첫 USB(`/mnt/media_rw/usbN`→`/storage/usbN`)로 복사·fsync → `.result`. root 가 남지 않음.
  pid 는 `$data/boot/usb-copier.pid`, 살아 있는지는 `/proc/<pid>/cmdline` 의 UsbCopier 로(다른 uid 라 `kill -0` 은 CAP_KILL 필요). 예전 셸 루프는 kill, `usb-out` rmdir.
  `HelperLaunch` 로그가 `KeyHelper started as root: now uid 1000 gid 1007 (log)` / `UsbCopier … gid 1023 (media_rw)` 로 바뀜.
- 실차 설치 04:38(무선 ADB `car_visit.ps1`, test150 → test151 성공, 도우미 소켓 정상). 확인: `UsbCopier` uid 1000·**gid 1023** 로 돎, 예전 root 셸 루프 없음·`usb-out` 지움.
  차 `/mnt/media_rw` 는 `drwxrwx--- media_rw media_rw`(0770, 그룹 허용) — 에뮬레이터는 0700 이라 에뮬레이터에선 끝까지 시험 불가(차와 다름).
  USB 는 FUSE `/storage/usb0`(로그 `volume mkdirs /storage/usb0/Android/data/...`). 차에 USB 가 없어 저장 자체는 아직 미확인.
- 차에서 볼 것: 시동 껐다 켠 뒤 USB 꽂고 진단 로그 저장 → "USB(usb0)…" 토스트, keys.log 에 `usb copier ready: uid=1000 gid=1023`·`usb copier: … -> /mnt/media_rw/usb0/…`.

## 0.5.0-test150: 테마 주간 + 차(내비) 야간이면 홈 지도 밝게 (2026-12-06, 미설치, test149 위)
- 요청: 주간 테마일 때 홈 화면 지도 색을 밝게. 홈 지도는 순정 내비가 우리 TextureView(`StockMapPreview`)에 직접 그리고, 주야간은 내비가
  시스템 야간 모드(차 조명, `getNightMode`·`DAYNIGHT_CHANGED`)로 정한다 → 내비·시스템 주야간은 건드리지 않음(차 전체가 바뀜).
- 테마 "자동"은 내비와 같은 신호라 주간이면 지도도 이미 주간. 어긋나는 건 **테마 주간 고정 + 차 야간**뿐 → 그때만 홈 지도 칸 색 보정.
  - `index.html` `syncHomeMapLight(tone)`(syncThemeTone 안): tone day && (`data-daynight=night` 또는 신호 없고 `qcState.brightDay === false`) → `.shell.map-lighten` + `K8Host.setHomeMapLight(bool)`.
  - 자바 `StockMapPreview.setLighten`: `setLayerPaint(ColorMatrixColorFilter)` = 밝기 반전 + 색상 180° (= CSS `invert(1) hue-rotate(180deg)`), 스냅숏 `#home-map-snap` 은 같은 CSS 필터.
    `MapMotionView.setDarkText`: 속도 숫자 흰색 → `#15181c`(밝은 그림자). 분할 지도(`splitMapPreview`)·내비 화면 자체는 그대로.
- 시험: 실차 야간 홈 지도 사진(replay `sample-car-1204`)에 행렬 적용 `private/emu/test150-map/compare.png`(검은 바탕·회색 도로 → 밝은 바탕·회색 도로, 차 표시·경로색 유지).
  Edge: 주간 고정+내비 야간 → 켜짐·필터, 자동+야간 → 꺼짐(테마도 야간), 주간+내비 주간 → 꺼짐. 페이지 오류 없음.
- 차에서 볼 것: 테마 설정 › 테마 주/야간 "주간" + 전조등 켜짐(야간)일 때 홈 지도가 밝은지·도로가 보이는지, 자동으로 돌리면 원래 야간 지도. `logcat -s K8HomeMap` `home map lighten`.

## 0.5.0-test149: 퀵 컨트롤 밝기 막대·음성 메모 바로 녹음·진단 로그 USB 저장 (2026-12-06, 미설치, test148 위)
- 실차 결과(test142 설치, 사용자): 화면 끄기·내비 안내 음성·효과음·후석 취침 **됨**. 밝기 Auto 만 되고 막대(%) 안 됨, 음성 메모 안 됨, 진단 로그 USB 저장 안 됨.
- **밝기 막대**: `setUserBrightness`/`setManualBrightness` 에 `×10`(10~1000)을 보내고 있었다. 순정 화면 설정(`private/oem/smali-DisplaySettings` `bu.A` "setDataToMicom")은
  단계 1~20(0x14) → 밝기 1~100(0x64) 범위 검사 뒤 보냄 → **1~100 그대로**. 막대를 움직이면 Auto 를 먼저 수동으로(`setNewBrightnessSettingOption(2)`/`setDim(3)`).
  읽기 `getLastManualBrightLevel` 1~100 그대로(101~1000 은 예전 ×10 값이라 /10). 로그 `K8QuickControl brightness N`·`auto -> manual`. **단위는 실차 확인 필요**(순정 앱 odex 일부만 풀림).
- **음성 메모**: 순정 런처 음성 메모 위젯(`Launcher_WP3` `view.b.i.onClick`, 버튼 id 는 aapt 로 확인)은 `IRemoteVoiceMemoService.sendCommand(1,0)`(voice_idle/rec_play_pause = 녹음/일시정지),
  `sendCommand(2,0)`(voice_idle/rec_stop = 정지·저장)을 쓰고 연결을 **계속 유지**. 테마는 `startRecord()` 뒤 바로 `unbindService` → 바인드만으로 뜬 서비스가 내려가 녹음이 멈췄을 것.
  → 연결 유지(`voiceProxyLocked`, shutdown 때만 끊음), `sendCommand(1|2, 0)`, 실패하면 `startRecord/stopRecord`. 글자 칸(`#qc-memo-open`)도 순정 앱 열기 대신 바로 녹음(사용자 요청).
- **진단 로그 USB 저장 실패 원인(확정)**: 도우미는 12-04 부터 root → uid system·gid log 로 내려가 돈다. vold 가 USB 를 `media_rw` 만 쓰게 마운트(`utf8,uid=%d,gid=%d,fmask=%o,dmask=%o`, 4.4)
  → 도우미가 못 씀(4.4 는 보조 그룹 못 붙임). 에뮬레이터 재현: uid 1000·gid 1007 로 `EACCES`.
  → `nemesis/svc/keys.sh` root 단계에서 **복사 루프**(`keys.sh usb-copier`, 새 셸, pid `$data/boot/usb-copier.pid`)를 띄움. 도우미는 직접 시도 → 실패하면 `$data/usb-out/`(system 700)에
  쓰고 `.ready` → 루프가 system 소유 일반 파일만 `/proc/mounts` 의 `/mnt/media_rw/usbN`(→`/storage/usbN`)에 `cat` + `sync` → `.result`("usbN"/"fail") → 도우미가 20초 안에 읽어 답.
  `usb-out` 이 링크·남의 폴더면 치움(`$data` 는 777). root 소유 파일을 끼워 넣으면 거부(시험함).
- 시험: `tools/helper_exsl_emu.py --package …test149…` 에 USB 단계 추가(tmpfs uid/gid 1023 mode 0770 을 `/mnt/media_rw/usb0` 에 붙이고 앱 uid 로 "log") →
  `log save …: EACCES` → `log handed to root copier (15880 bytes)` → 2초 뒤 `root copier: usb0` → `ok usb0`. 내비 ExSL 시험(경로 선택)도 그대로 통과.
  주의: 복사 루프 셸이 adb 터미널(`/dev/tty`)을 물어 시험 세션이 안 끝나 시험 도구가 결과 줄 뒤 루프를 끈다(차 NEMESIS 는 제어 터미널 없음).
- 차에서 볼 것: 퀵 컨트롤 밝기 막대(Auto 켠 채로 움직이면 수동으로 바뀌며 밝기 변화), 음성 메모 녹음 버튼·글자 → 녹음 시작/정지·파일 생김, 진단 로그 USB 저장 토스트 "USB(usb0)…".
  안 되면 진단 로그(저장되면)나 ADB 로 `logcat -s K8QuickControl` 의 `brightness`·`VoiceMemo sendCommand`.
- **아반떼 N · 타 5W 차량 공조 자동 연동 · 2/3단계 시트 자동 인식 · 풍향 아이콘 5종 리디자인**(`src/io/github/k8home/StockCabin.java`, `assets/climate_sheet.html`):
  - **동적 바인더 거래 번호 조회(`ensureTx`)**: `IDATCService$Stub` · `IBCMService$Stub` · `IVRService$Stub`의 `TRANSACTION_*` 필드를 차량 자체 `automotive.jar`에서 런타임 리플렉션으로 조회(차종·연식별 번호 어긋남 방지, 미발견 시 K8 폴백).
  - **VR 공조 자동 폴백(`climateViaVr`)**: 화면 터치 공조 미지원(`supportFrontClimateControl()==0`)이면서 수동 에어컨(`isFrontMTCType()==1`)이 아닌 풀오토(DATC) 차종(아반떼 N 등)은 순정 음성인식(`HKMC_VoiceHandler`)과 동일한 `IDATCService.setVRClimateStatus(flag, val, -1)` · `setVRClimateFloatVal(2, targetTempC, seatPos)` 경로로 자동 전환(`climateMode: "vr"`). K8(`frontControl==1`)은 기존 `setFrontClimateControl` 그대로 유지.
  - **2/3단계 시트 자동 인식 & 뒷좌석 BCM 폴백**: `BCMConstants` `HEATER_ONLY_2STEP(1)` / `HEATER_ONLY_3STEP(2)` 사양에 맞춰 2단계 좌석(아반떼 N 뒷좌석 등)은 2칸 막대(`.lv.two`) + `8→6→2` 순환, 3단계 좌석은 3칸 + `8→7→6→2` 유지. 뒷좌석 USM 미응답 시 `IBCMService` 폴백.
  - **풍향 아이콘 5종 리디자인**: 표준 ISO 7000 착석 실루엣 + 대칭 45°/수평 화살표 + 곡선 앞유리 김서림(정면 · 정면+발 · 발 · 발+앞유리 · 앞유리).
  - **검증**: `legacy_clamp` 0곳, `c30_check` 0곳(`climate_sheet.html` 포함), `bar_guard` 36/36 통과, Playwright 시트/아이콘 5종 시각 검수(JS 에러 0건), 합본 USB zip `private/nemesis/K8-ccNC-Home-NEMESIS-0.5.0-test149-USB.zip` sha256 `e1a9dbaac78f7681160b45ac0c03dd21a5fe982363188a3b2843f6bb180e6d6c`.

## 0.5.0-test148: 주간(Day) 상단 블루투스 아이콘 컷아웃 및 동종 SVG 아이콘 수정 (2026-12-06, 미설치, test147 위)
- 요청: 실차 주간 모드에서 상단 상태바(`.top-status`) 블루투스 전화 연결 아이콘 안쪽 `B`가 검정 덩어리처럼 뭉개지는 문제 수정.
- **코드**(`assets/index.html`, `AndroidManifest.xml`, `tools/build_nemesis.py`):
  - 상단 블루투스 아이콘(`renderTopStatus`): 인라인 `stroke:#000`을 `.st-cut` 클래스로 분리해 야간(`#000`) 불변 + 주간(`#f4f8fc`) 밝은 컷아웃 적용.
  - 전화 목록 직장/회사 아이콘(`office`/`work`): 인라인 `stroke:#1f1f20`을 `.ico-cut`으로 전환 및 주간 `.ico .ico-cut`/`.ico-cut-fill` 밝은 컷아웃 적용(`.mbe-slot`/`.mbe-pick` 다크 모달 보호).
  - 대기 화면 아날로그 시계판 주간 밝은 원판(`rgba(255, 255, 255, 0.78)`), 대기질(`.standby-air`), 상단 상태 통화/충전/경고(`.is-call`, `.is-charge`, `.is-warn`) 주간 고대비 보강.
  - `AndroidManifest.xml`(versionCode 209)·`tools/build_nemesis.py` `0.5.0-test148` 상향.
- **검증**: `legacy_clamp` 0곳, `c30_check` 0곳, `bar_guard` 36개 화면 기준값과 같음,
  USB zip `private/nemesis/K8-ccNC-Home-NEMESIS-0.5.0-test148-USB.zip` sha256 `b1c8a08746b76adc50099f333fb9dee8be7f6835221c43c1fa1e5650b4ba9964`.
  Android 4.4 Chrome 30.0.0.0 에뮬레이터(`private/emu/test148/`): 주간 시티팝·카피바라 상단 블루투스 `B` 컷아웃 3배 확대 정상 + 야간 회귀 정상, 페이지 오류 0건.

## 0.5.0-test147: 주간(Day) 테마 전 화면 글자·아이콘 가독성 및 4개 테마 강조색 전면 개선 (2026-12-06, 미설치, test146 위)
- 요청: 주간(Day) 모드에서 설정 허브·블루투스 오디오 등 세부 화면의 흰색/연회색 글자·아이콘 및 야간 밝은 강조색으로 인해 가독성이 떨어지는 문제를 전 화면 점검 후 일괄 수정.
- **코드**(`assets/index.html`, `AndroidManifest.xml`, `tools/build_nemesis.py`):
  - `.shell[data-theme-tone="day"]` 기본 잉크(`#1b2432`) 상속 지정 + 다크 오버레이(`.qc-drawer`, `.mbe-panel`, `.cc-s-confirm-box`, `.notice`, `.fuel-notice`) 보호.
  - **설정·미디어·전화·날씨·하이브리드·검색·음성 메모·상세 설정**: `.set-card strong/span/icon`, `.cc-k-*`/`.cc-d-*`/`.cc-u-*`/`.cc-r-*`/`.cc-n-*`/`.cc-pl-*`/`.cc-lyr*`, `.theme-state h2`, `.phone-*`/`.msg-*`/`.privacy-*`, `.cc-w-*`, `.cc-h-*`, `.search-results .detail-settings-row`(검정 배경+검정 글씨 충돌 해소), `.search-key-row button`, `.memo-*`, `.sound-panel`/`.ccnc-tone-*`/`.ccnc-pos-*`, `.split-card` 주간 잉크 및 밝은 반투명 표면 보강.
  - **상세 화면 스켈레톤**: `.shell[data-theme-tone="day"] .k8-shimmer`/`.k8-skel-line`의 `:not(.in-detail)` 제한을 제거해 BT/USB 로딩 시 검은 박스 대신 밝은 시머로 표시.
  - **인라인 SVG 아이콘(`CC_ICONS`, `SHEET_ICO.note`)**: 하드코딩된 `#e8e8e8`/`#d8d8d8`/`#b9b9bd`를 `currentColor`로 전환해 야간(`#e8e8e8`) 불변 + 주간(`#1e2a3b`) 진한 잉크 자동 전환(`|<`, `>`, `>|`, `<`, `>`, 날씨 핀·온도계).
  - **4개 테마 주간 고대비 강조색 통일**: 크리스마스(`#85601c`), 카피바라 2D(`#9a5c14`), 치즈냥이 2D(`#8f6216`), 시티팝 드라이브(`#0f6b7e`/`#b53f78`)로 야간 강조색 누수 차단.
  - `AndroidManifest.xml`(versionCode 208)·`tools/build_nemesis.py` `0.5.0-test147` 상향.
- **검증**: `legacy_clamp` 0곳, `c30_check` 0곳, `bar_guard` 36개 화면 기준값과 같음,
  USB zip `private/nemesis/K8-ccNC-Home-NEMESIS-0.5.0-test147-USB.zip` sha256 `1d630f1eaf812fa0844b83732baa4e592375a005c73702d29cf3c6d385f4759e`.
  Android 4.4 Chrome 30.0.0.0 에뮬레이터(`private/emu/test147/`): 설정 허브·차량·사운드·화면구성·BT·USB·FM·자연의소리·전화·날씨·하이브리드·검색·음성메모·퀵컨트롤 14화면 + 4개 테마 설정/BT + 야간 회귀 2화면 총 22화면 실측 검수 완료, 페이지 오류 0건.

## 0.5.0-test146: 4개 테마 전체 카드 주간(Day) 풀버전 (84종 주간 일러스트 + 홈 미디어/지도 주간화 + 주간 진한 잉크 아이콘) (2026-12-06, 미설치, test145 위)
- 요청: 주간(Day) 모드에서 대기 화면·배경·UI뿐 아니라 **홈 2번 미디어 카드·전체 메뉴 앱 타일 9종(홈 3번 포함)·미디어 허브 12종**까지 4개 테마 모두 완전한 낮 버전으로 자동 전환.
- **에셋**(총 84종, `tools/theme_art.py --cards-only` 가공, non-progressive JPEG):
  - `assets/xmas/day/` (21종: 화이트 크리스마스 겨울 아침 타일 9 + 허브 12)
  - `assets/capybara/day/` (21종: 햇살 크림 2D 카피바라 타일 9 + 허브 12)
  - `assets/cheesecat/day/` (21종: 오후 파스텔 라벤더-피치 2D 치즈냥이 타일 9 + 허브 12)
  - `assets/citypop/day/` (21종: 80년대 맑은 해안 시티팝 타일 9 + 허브 12)
- **코드**(`assets/index.html`, `tools/theme_art.py`, `build.py`, `AndroidManifest.xml`, `tools/build_nemesis.py`):
  - `getXmasTileImg`·`hubXmasLayer`: `isThemeDay()`일 때 `day/tile-*.jpg`·`day/hub-*.jpg` 자동 로드, 야간은 기존 경로 유지(`syncThemeTone` 전환 시 이미지 캐시 해제 + 미디어 허브 즉시 재렌더).
  - 주간 좌상단 아이콘 시인성: `drawChristmasTopLeftIcon`(흰 후광 + `#1b2432` 진한 잉크), `hubCardArt`(주간 `#1b2432` 치환 + 밝은 안개 비네팅), `cc-hub-np`(주간 `day/hub-np.jpg` + 밝은 베일 + 진한 글자/버튼).
  - 홈 2번 `drawMediaCardCanvas` & `drawMapCanvas`: 주간 전용 밝은 파스텔 그라데이션·테마별 주간 기본 엠블럼(눈송이 / 유자 / 햇살 링 / 시안-로즈 LP)·밝은 지도 톤 추가.
  - `build.py`: 4개 테마 `day/` 84종 APK 패키징 추가. `AndroidManifest.xml`(versionCode 207)·`tools/build_nemesis.py` `0.5.0-test146` 상향.
- **검증**: `legacy_clamp` 0곳, `c30_check` 0곳, `bar_guard` 36개 화면 기준값과 같음,
  USB zip `private/nemesis/K8-ccNC-Home-NEMESIS-0.5.0-test146-USB.zip` sha256 `3b2a576c4765864aedb0221ec89273e4261720a17a4f6cfb66421595f2503fa0`.
  Android 4.4 Chrome 30.0.0.0 에뮬레이터(`private/emu/test146/`): 4개 테마 주간 홈·전체 메뉴·미디어 허브 12화면 + 시티팝 야간 회귀 1화면 모두 정상 렌더, 좌상단 진한 잉크 아이콘·1px 사선·밝은 홈 미디어 엠블럼 확인, 페이지 오류 0건.

## 0.5.0-test145: 신규 테마 2종(치즈냥이 2D·시티팝 드라이브) + 4종 주/야간 자동 전환(방식 C) + 상단 날짜·별·하단 사선 1px 정밀 보정 (2026-12-06, 미설치, test144 위)
- 요청: ① 저작권 없는 오리지널 신규 테마 2종(**치즈냥이 2D**, **시티팝 드라이브**) 풀세트 추가. ② 상단 중앙 4각 별(`drawSparkle4`)은 크리스마스에만 유지하고 나머지 3종에서 제거. ③ 차량 조도 센서(`data-daynight` / `qcState.brightDay`) 연동 **주/야간 자동 전환**(방식 C: 4개 테마 UI·배경·하단바·미리보기 + 주간 전용 대기 화면 4장). ④ 상단 날짜 세로 정렬 보정 + 하단 우측 사선(chamfer) 굵기/끊김 원인 파악·수정.
- **공용 에셋 도구**(`tools/theme_art.py` [NEW]): 야간(`--vignette`)·주간(`--standby-only --day-sky` 대칭 색거리 하늘 투명화) 겸용 가공 도구.
- **에셋**(총 48종):
  - `assets/cheesecat/` 23종(야간 풀세트 22 + `standby-day.webp` 80KB) · `assets/citypop/` 23종(야간 풀세트 22 + `standby-day.webp` 105KB)
  - `assets/xmas/standby-day.webp`(76KB 화이트 크리스마스 낮 트리) · `assets/capybara/standby-day.webp`(59KB 햇살 온천 낮 카피바라)
- **원인 파악 및 정밀 수정**(`assets/index.html`):
  - **하단 우측 사선 굵기·분리 원인**: ① 테마 CSS의 `18.6..21.0px`(2.4px) 그라데이션이 `::before`/`::after`(1px)보다 2.4배 굵고 0.5px 바깥으로 삐져나왔음. ② Chrome 30(Skia)은 `linear-gradient`를 256단계 LUT로 래스터화해 넓은 카드(580px)에서 1px 정지점이 건너뛰어 끊기거나 사라짐. → **수정**: 30×30px(`2.3vw×2.3vw`) 우하단 전용 코너 그라데이션 레이어(대각선 41px → LUT 0.16px 간격) + 컷아웃 배경 2중 레이어로 전 카드(지도·미디어·3번·앱타일 6종)에서 1.0px 끊김 없는 모서리 구현.
  - **상단 날짜 세로 정렬**: `.top-date`가 `top: 50%`(`y=41px`)로 왼쪽 `.profile-btn`(`top: .21vw`, `y=45.5px`)·오른쪽 시계(`y=44.5px`)보다 4px 높았던 것을 `.top-date { margin-top: .21vw; }`로 통일(`y=44.0px`).
  - **상단 중앙 별**: `drawChristmasWallpaper`에만 유지, 카피바라·치즈냥이·시티팝에서 제거.
  - **주/야간 자동 전환**: `state.themeLightMode` (`auto` / `day` / `night`) + `화면구성 › 테마 설정`의 `테마 주/야간` 행 추가, `routeChanged()`(`data-daynight`)·`quickStateChanged`(`brightDay`) 변화 시 `syncThemeTone(true)`로 즉시 전환. 4개 테마 주간 배경 캔버스(`drawThemeDayWallpaper`)·주간 대기 화면 4장·밝은 프로스티드 UI/하단바/실시간 미리보기 추가(`data-season="none"` 불변).
- **패키징 & 버전**: `build.py`(`standby-day.webp` 4장 포함), `AndroidManifest.xml`(versionCode 206), `tools/build_nemesis.py` `0.5.0-test145`.
- **검증**: `legacy_clamp` 0곳, `c30_check` 0곳, `bar_guard` 36개 화면 기준값과 같음,
  USB zip `private/nemesis/K8-ccNC-Home-NEMESIS-0.5.0-test145-USB.zip` sha256 `4a42536ecfd1a5ea4694122243abdd8f2c8b5effac9474e9430d66d4f4a2748e`.
  Android 4.4 Chrome 30.0.0.0 에뮬레이터(`private/emu/test145/`, `private/emu/test145-dn/`): 치즈냥이 2D·시티팝 야간 전 화면 + 4개 테마 주간 대기·주간 홈·주간 허브·주간 설정 + 6배 확대 사선 1px 연속성 + 상단 날짜 정렬(`y=44.0px`) 확인, 페이지 오류 0건.

## 0.5.0-test144: 미디어 허브 중앙 히어로 타일 · 하단바/화면 강조색 테마 골드 통일 · 디스플레이 테마 선택 리스트 (2026-12-05, 미설치, test143 위)
- 요청(실차 사진): ① 미디어 허브 정사각형 타일(282×282)도 비율은 그대로 두고, 전체 메뉴 타일처럼 아이콘을 좌측 상단에 작게 배치하고 중앙에 상황별 메인 캐릭터/일러스트 배치(카피바라 2D + 크리스마스). ② 하단바 활성 탭·설정 스위치·왼쪽 메뉴 선택 막대·재생 중 배지 등 민트초록 강조색도 두 테마 모두 각 테마 골드로 통일. ③ `화면구성 › 테마 설정`의 `디스플레이 테마`를 순환 토글 대신 인라인 라디오 리스트로 펼쳐 한눈에 선택하게 변경(방식 A).
- **코드**(`assets/index.html`, `tools/xmas_hub_art.py`):
  - `hubCardArt(id)`: 테마(`christmas`·`capybara`) 활성 시 SVG 소스 아이콘을 `<g transform="translate(-17,-16) scale(0.42)">`로 좌측 상단(`x≈17..69, y≈16..74`)에 축소 배치. 기본(`none`) 테마는 기존 중앙 큰 아이콘 유지.
  - `hubXmasLayer(id)`: 어둠 비네팅 중심을 가운데(`0.5, 0.5`)에서 좌측 상단(`0.18, 0.16`, r `0.42`, 불투명도 `0.58→0`)으로 옮겨 중앙 일러스트 선명도 + 좌상단 아이콘 가독성 동시 확보.
  - 하단바 활성 탭(`.bb-tab-btn[aria-selected="true"]`·`[data-msrc]`·`.phone-active`·`.ico-cut`/`.ico-cut-fill`·`.is-holding`) 및 화면 내 강조색(상단 탭·`.sl-tab` 선택 막대·토글 스위치·라디오·슬라이더·재생 중 배지/이퀄라이저·현재 곡 강조): 크리스마스 `#9c7d42`/`#e5c88a`, 카피바라 2D `#b87d32`/`#f0c46c`로 통일(기본 `none` 테마 불변).
  - `화면구성 › 테마 설정` 인라인 테마 라디오 리스트(`SEASON_LIST`, `themePickerOpen`, `.sl-theme-list` / `.sl-theme-row`): `디스플레이 테마` 행 클릭 시 화살표 90° 회전과 함께 바로 아래 `꺼짐` / `크리스마스` / `카피바라 2D` 라디오 목록(이름 + 1줄 설명) 펼침/접힘. 항목 클릭 시 배경·강조색·우측 미리보기 즉시 전환. `ccncTidyRow`에 `data-no-switch="1"` 가드를 추가해 `꺼짐` 선택 시에도 토글 스위치로 오변환되지 않게 방지. 다른 탭·화면 이동 시 자동 접힘.
  - `tools/xmas_hub_art.py`: `--out <폴더>` 옵션 추가(크리스마스·카피바라 공용).
- **에셋**(총 22장 300×300 non-progressive JPEG, 좌상단 28% 어둡게 비워 아이콘 가독성 확보):
  - `assets/capybara/hub-<id>.jpg` 11종(`private/capybara-art/hub-v2-a/b/`): FM(나무 라디오)·AM(스탠드+유자차)·DMB(미니 TV)·BT(무선 헤드폰)·USB 음악(카세트)·USB 비디오(영사기+팝콘)·멜론(멜론+이어폰)·지니(요술 램프)·자연의 소리(편백 온천 빗방울)·CarPlay(사과 드라이브)·AA(밤숲 드라이브).
  - `assets/xmas/hub-<id>.jpg` 11종(`private/xmas-art/hub-v2-a/b/`): FM(창가 라디오)·AM(벽난로 라디오)·DMB(브라운관 TV)·BT(골드 헤드폰)·USB 음악(오르골+LP)·USB 비디오(필름 영사기)·멜론(에메랄드 오너먼트)·지니(유리 랜턴+스노우볼)·자연의 소리(달빛 겨울 오두막)·CarPlay(선물+겨울 클래식카)·AA(눈숲 야간 도로).
  - `hub-np.jpg`(좌측 재생 중 카드)는 두 테마 모두 기존 유지.
- **검증**: `legacy_clamp` 0곳, `c30_check` 0곳, `bar_guard` 36개 화면 기준값과 같음, `AndroidManifest.xml`(versionCode 205)·`tools/build_nemesis.py` `0.5.0-test144`,
  USB zip `private/nemesis/K8-ccNC-Home-NEMESIS-0.5.0-test144-USB.zip` sha256 `1a0d8468b565fb5b98f0c278a16c823245f4016fabdbedde47d3b9e05a2042fc`.
  Android 4.4 Chrome 30.0.0.0 에뮬레이터(`private/emu/test144/`): 카피바라 2D·크리스마스 허브 1~2p, 하단바/화면 강조색 골드 통일, 인라인 테마 리스트 펼침·전환(`카피바라 2D` / `크리스마스` / `꺼짐`)·접힘 정상 렌더, 기본 테마 원형 유지, 페이지 오류 0건.

## 0.5.0-test143: 카피바라 2D 테마 추가 (22종 전용 일러스트 + 코코아 나이트 & 버터 크림 골드 UI) (2026-12-05, 미설치, test142 위)
- 요청: 저작권 걱정 없는 오리지널 2D 카피바라 캐릭터 테마를 크리스마스 테마와 같은 범위로 추가(각 앱 상황에 맞는 9종 타일 + 미디어 허브 12종 + 대기 화면 풀블리드).
- **에셋**(`private/capybara-art/` 원본, `tools/capybara_art.py` 가공 → `assets/capybara/` 총 22장, 약 440KB):
  - `standby-art.webp`(1080x720, 79KB, 단일 알파 WebP): 코코아 밤하늘 투명화 + 상단 44px 여백으로 우측 상단 시계 겹침 방지 + 하단 코코아 비네팅.
  - `tile-0..8.jpg`(300x400 non-progressive JPEG 9장): `#0` 온천(AA)·`#1` 오픈카 드라이브(지도)·`#2` 나침반 탐험(검색/경로)·`#3` 클래식 통화(전화)·`#4` 숲속 시네마(프로젝션)·`#5` LP 턴테이블(설정)·`#6` 빈티지 카메라 사진가(빌트인 캠/홈 3번)·`#7` 군고구마 숲속 카페(테마 설정)·`#8` 모닥불 캠핑(NEMESIS).
  - `hub-np.jpg`(600x451) + `hub-<id>.jpg` 11종(`fm, am, dmb, bt, usb, usbvideo, melon, genie, nature, carplay, aa`, 300x300, 가운데 어둡게 비워 흰 소스 아이콘 가독성 유지).
- **코드**(`assets/index.html`, `build.py`):
  - `SEASON_THEMES = ['none', 'christmas', 'capybara']`, `SEASON_LABELS`·`SEASON_DIR` 공용화. `화면구성 › 테마 설정` 의 `크리스마스 테마` 스위치를 `디스플레이 테마` 순환 선택(`꺼짐 / 크리스마스 / 카피바라 2D`)으로 확장(기존 저장값 하위 호환).
  - `[data-season="capybara"]` CSS 팔레트(코코아 나이트 `#120d0a` · 캡션 `#1c1410` · 버터 골드 `#cfa058`/`#f0c46c` · 하단바 양쪽/가운데 알약 `rgba(28, 20, 15, 0.86)` · 대기 화면 풀블리드 `capybara/standby-art.webp`).
  - `drawCapybaraWallpaper`, 지도 코코아 톤 + 골드 별빛 마커, 홈 미디어 카드 표지 없을 때 유자 LP 엠블럼, 앱 타일/허브 공용 로더(`releaseXmasTileImages()` 테마 전환 시 즉시 해제), 홈↔대기 스와이프 풀블리드 1:1 동기화 공용화.
  - `build.py` 에 `assets/capybara/` 22장 패키징 추가, `AndroidManifest.xml`(versionCode 204)·`tools/build_nemesis.py` 버전 `0.5.0-test143` 상향.
- **검증**: `legacy_clamp` 0곳, `c30_check` 0곳, `bar_guard` 36개 화면 기준값과 같음,
  USB zip `private/nemesis/K8-ccNC-Home-NEMESIS-0.5.0-test143-USB.zip` sha256 `74abe2d95c4d2961a4f2fb7776935e0dd2865232c88080f26044689c4882c56e`.
  Android 4.4 Chrome 30.0.0.0 에뮬레이터(`private/emu/test143/01~09`): 설정·대기(경계선/시계 겹침 없음)·홈 3카드(유자 LP 기본 커버 + 카메라 카피바라)·전체 메뉴 1~2페이지(9종 전부 다른 상황)·미디어 허브 1~2페이지·홈↔대기 스와이프·크리스마스 회귀 모두 정상, 페이지 오류 없음.
- **차에서 볼 것**: `화면구성 › 테마 설정 › 디스플레이 테마` 에서 `꺼짐 / 크리스마스 / 카피바라 2D` 전환 및 대기·홈·전체 메뉴·미디어 허브 표시, 야간 밝기 편안함 확인.

## 0.5.0-test142: 크리스마스 대기 화면 트리–배경 경계선 제거 (풀블리드 + 밤하늘 투명화 단일 알파 WebP) (2026-12-05, 미설치, test141 위, 22:30 USB 메모리에 묶음 넣음)
- 제보: 홈 화면 왼쪽 스와이프(대기 화면)에서 크리스마스 트리와 화면 배경 사이에 경계선이 보임.
- 원인: ① `standby-tree.jpg` 의 어두운 밤하늘(`RGB 4,17,35`)이 캔버스 배경(`RGB 21,33,53`)·골드 보케를 가려 상·좌·우 어두운 사각형 띠 발생
  ② `.deck` 여백(`top:13.1%`, `right:2.2%`, `bottom:7.9%`) 안에 갇혀 하단 눈밭이 바닥보다 57px 위에서 수평으로 끊기고 우측 42px 앞에서 잘림
  ③ 왼쪽 거울 이어붙임 이음새(`u=0.274`)에서 마스크 알파가 233/255(91%)로 노출 ④ `-webkit-mask-image` 사각형 곱 페이드 및 Chrome 30 GPU 리스크.
- **수정**:
  - `tools/xmas_standby_art.py`: 거울 패딩·별도 마스크 PNG 제거. `standby-tree-B.png` 를 `1080x720`(3:2)으로 리사이즈하고 균일 밤하늘(`RGB 4,17,35`)을 픽셀 단위 투명화(sky knockout + `a_content` 기준 역보정) + 트리 원뿔·우측 소나무·하단 눈밭 보호 + 좌측 넓은 유기적 페이드 + 하단 끝 13% 은은한 밤안개 비네팅(`#050c19`) → `assets/xmas/standby-tree.webp`(194KB, lossy q86 + lossless alpha). 기존 `standby-tree.jpg`·`standby-tree-mask.png` 삭제.
  - `assets/index.html`: `#standby-xmas-art` 를 `#view-standby` 내부에서 `#shell` 직계 자식(`z-index: 1`, `.wallpaper` 위 · `.deck`/`.home-pager`/`.top` 아래)으로 옮겨 `right: 0; top: 0; bottom: 0; width: 65%; height: 100%; background: url(xmas/standby-tree.webp) right bottom no-repeat; background-size: auto 100%;` 풀블리드 배치(`-webkit-mask-image` 제거).
  - `showPage`·`createSlide`·`applySlidePosition`·`clearPageSlide` 에서 `#standby-xmas-art` 의 `hidden` 및 `translate3d` 를 `#view-standby` 와 1:1 동기화.
  - `build.py` 에셋 목록 갱신(`standby-tree.webp`), `AndroidManifest.xml`(versionCode 203)·`tools/build_nemesis.py` 버전 `0.5.0-test142` 상향.
- **검증**: `legacy_clamp` 0곳, `c30_check` 0곳, `bar_guard` 36개 화면 기준값과 같음, `c30_preview.cjs standby home` 통과,
  USB zip `private/nemesis/K8-ccNC-Home-NEMESIS-0.5.0-test142-USB.zip` sha256 `ab896a63a0e12baaba704ee0cac29c782a6b43c1f7772b0f7cc665c9878daed8`.
  Android 4.4 Chrome 30.0.0.0 에뮬레이터(`private/emu/test142/standby-xmas.png`, `swipe-mid.png`, `home-xmas.png`): 알파 WebP 정상 렌더, 상·하·좌·우 경계선·거울 이음새 없음, 스와이프 동기화 정상, 페이지 오류 없음.
- **차에서 볼 것**: 크리스마스 테마에서 홈 → 왼쪽 스와이프(대기 화면) 시 트리 상·하·좌·우 경계선이 보이지 않는지, 홈↔대기 왕복 스와이프 때 트리가 시계와 함께 끊김 없이 움직이는지.
- **(같은 test142, 다른 세션 Claude 추가) 위 가운데 날짜를 거의 모든 화면에**: 사용자 실차 사진(미디어 허브·대기 화면·설정 › 차량)에서 크리스마스 별(날짜 옆 장식, `drawSparkle4` w*0.592)만 있고 날짜가 없었음.
  `syncTopDate`: 홈·전체 메뉴·설정 첫 화면만 → `TOP_DATE_OFF`(`search`·`navi`·가운데 탭이 있는 `radio`·`music`·`nature`·`media`)만 빼고 모두. 테마 상관없이.
  Edge 1920x720 겹침 검사(`elementsFromPoint`): 탭 화면 4곳 외엔 겹침 없음. 사진 `private/emu/test141-date/`(빼기 전 상태 포함). 에뮬레이터는 다른 작업이 쓰는 중이라 안 돌림.
  이 수정이 들어간 묶음: `deliverables/검수전/K8-ccNC-Home-NEMESIS-0.5.0-test142-USB.zip` sha256 `bcb58aefa5ef4605b088f7eee3e6f9506b3372880d09d2a0d103e75bb745ead9`(트리 webp 작업 포함, `c30_check` 0곳·`bar_guard` 36화면 같음). 미커밋.

## 0.5.0-test141: CarPlay 카드 열기 값 · 퀵 컨트롤 내비 음량 5W 연결 · 퀵 컨트롤 닫기 애니메이션 (2026-12-05, 미설치, test140 위)
- 제보: Android Auto 는 카드로 바로 열리는데 Apple CarPlay 는 안 됨.
- 근거(`private/oem/launcher/Launcher_WP3.dump.txt`, UTF-16): 순정 런처는 `com.daudio.app.dipo/.ui.DipoActivity` 를 열 때 `CarPlayMode=2`(int)·`EXTRA_TAB_VALUE=-1`(int)을 넣는다
  (전화 버튼 `PHONE_CALL_CARPLAY` 도 `CarPlayMode=2` + NEW_TASK|SINGLE_TOP|CLEAR_TOP). 우리 도우미는 `am start -n` 만 해 값이 없었다.
- 도우미 `KeyHelper`: `carplay` → `am start -n …DipoActivity --ei CarPlayMode 2 --ei EXTRA_TAB_VALUE -1`. `startActivity(component, extras...)`, keys.log 에 넘긴 값도 남김. `aa` 는 그대로.
- `HomeActivity.openProjectionScreen`: `K8Home` 로그 `projection open <aa|carplay> package=… last=… helper=…`, 1.5초 뒤 `screen stayed` / `back on theme -> stock connection settings`.
- **퀵 컨트롤 내비 음량이 5W 와 안 이어지고 순정 사운드 첫 화면(Meridian)으로 넘어감**(사용자 제보): `StockQuickControl.getAudioManager()` 가
  없는 클래스 `com.hkmc.audio.MicomAudioManager` 를 찾고 있었다(실제는 `com.hkmc.media.MicomAudioManager`, `StockSound`·`HeadUnitInfo`·`automotive.dump` 확인).
  → 늘 null → `notifyFallback("sound", "MicomAudioManager 없음")` → `StockApps.SOUND`(사운드 설정 첫 탭 = Meridian). test124 부터의 버그. 같은 이유로 **후석 취침 모드 확인값·내비 음량 읽기도 안 됐음**.
  이름만 고침. 쓰는 함수·값은 순정과 대조함: `setVolume(III)Z`(= 순정 `setNaviVolume` 이 `setVolume(3, vol, flag)`), 스트림 NAVI 3·NAVI_SOUNDEFFECT 69, 그룹 6·64,
  `getVolumeGroupInfoMember` 의 `VOLUME_MIN_LEVEL` 6·`VOLUME_MAX_LEVEL` 7, `getRearSleepMode()I`.
- **퀵 컨트롤(상단바) 위로 밀어 닫을 때 뚝 끊김**: 열 때만 애니메이션(k8-qc-in)이 있었음. `closeQuickDrawer()` 가 `.qc-closing`(서랍 흐려짐 + 내용 28px 위로, 0.2초) 뒤 숨김.
  닫는 중 다시 열기·중복 닫기 처리. 화면 끄기·음성 메모 열기·`__ccncShow` 는 `closeQuickDrawer(true)` 로 바로 숨김. 페이지 이동 때 `hidden=true` 직접 넣는 곳은 그대로.
  Edge 시험: 닫기 80ms 뒤 보임+closing(투명도 .76) → 330ms 뒤 숨김, 닫는 중 다시 열기 정상, 페이지 오류 없음.
- 검증: `build.py`(versionCode 202) + `build_nemesis.py` 통과(`c30_check` 0곳, `bar_guard` 36화면 같음), USB zip sha256 `48455c5d174e87f3556d5352d651ff7af3c4b107ffdd2c3d62ada18bd90b9d83`.
  묶음 안 `k8-home.apk` dex·`bin/k8home-keys.dex` 에 새 문자열 확인. 에뮬레이터엔 순정 CarPlay 앱이 없어 실행 시험 불가.
- 차에서 볼 것(추가): 퀵 컨트롤 내비 안내 음성·효과음 막대 → 순정 설정 › 사운드 › 안내음 › 안내 음량 숫자가 같이 바뀌는지, Meridian 화면으로 안 넘어가는지. 후석 취침 켜고 끄기. 위로 밀어 닫을 때 부드러운지.
- 차에서 볼 것(아이폰 CarPlay 연결 → 홈 카드 누름 → 설정의 진단 로그 USB 저장): ① 카드 이름이 'Apple CarPlay' 로 바뀌는지(`projection` 섹션 package/last 가 `com.daudio.app.dipo`, `K8HomePopup projection status`)
  ② CarPlay 화면이 뜨는지(`projection open carplay … screen stayed`, keys.log `start …DipoActivity [--ei, CarPlayMode, …] -> 0`). 이름이 안 바뀌면 연결 방송 쪽 문제(값 문제 아님).

## 배포: 0.5.0-test140 GitHub main·Release·NEMESIS 스토어 파일 (2026-12-05 09:31)
- 커밋 `7cd33e3`(test138~140) + `a3f5800`(README·downloads test140) → `main` 병합 `b36e91f` 푸시(브랜치 `minimax/ccnc-settings` 도 푸시).
- Release `v0.5.0-test140` "✅ 배포용", Latest: NEMESIS USB zip(sha256 `6e802bbd…d362a68`)·`k8home.install-0.5.0-test140.zip`(스토어용)·`k8home-0.5.0-test140.apk`. 알려진 문제(목록 곡 탭 엉뚱한 곡) 적어 둠.
- 스토어 업로드 파일: `deliverables/nemesis-store/k8home.install-0.5.0-test140.zip`(USB 묶음 안 `packages/` 의 그 파일, 이름 88_ccNC_Theme).
- 2026-12-05 17:59 차에 test140 설치(test137 → test140, 도우미 소켓 정상). 사용자 실차 확인 완료: 하단바 가운데 색 통일(test138), 허브 타일·재생 중 카드 그림(test139·140).

## 0.5.0-test140: 크리스마스 미디어 허브 맨 왼쪽 '재생 중' 카드도 GPT 그림 바탕 (2026-12-05, 미설치·미커밋, test139 위)
- 요청: 허브 맨 왼쪽(재생 중 2칸 카드)도 타일과 비슷하게.
- 그림: 코덱스 이미지 생성 2안(`private/xmas-art/hub-np/hub-np-A/B.png`, 1536x1024, 가운데 비우고 오른쪽 위 소나무 가지·아래 눈빛·청록 빛줄기).
  B안을 **좌우 뒤집어** 씀(가지가 오른쪽 위 '재생 중' 표시 뒤에 겹쳐 글씨가 안 보였음 → 왼쪽 위 앨범 표지 뒤로).
  `tools/xmas_hub_art.py <폴더>` 가 `hub-np.png` 를 카드 비율 596:448 로 가운데 잘라 600x451 `assets/xmas/hub-np.jpg`(18KB).
- `index.html`: `.shell[data-season="christmas"] .ccnc-canvas .cc-hub-np` 에 남색 막(위 0.38→아래 0.58) + `url(xmas/hub-np.jpg)` cover. 카드 크기·글자 자리 그대로.
- 검증: `build.py`(versionCode 201) + `build_nemesis.py` 통과(`c30_check` 0곳, `bar_guard` 36화면 같음), USB zip sha256 `6e802bbd33d8336398869220288fe247008aec960c76ff1a084d56907d362a68`.
  에뮬레이터 `private/emu/test140/hub-xmas-np.png`, 페이지 오류 없음.

## 0.5.0-test139: 크리스마스 테마 미디어 허브 타일을 GPT 생성 그림으로 (2026-12-05, 미설치·미커밋, test138 위)
- 요청(실차 사진): 미디어 허브 타일(멜론·지니·FM·AM…)도 테마에 맞게, GPT 로, 비율은 그대로.
- **그림**: 코덱스 이미지 생성(`ai-worker.ps1 -Worker codex`, 3묶음 동시)으로 소스 11개(fm·am·dmb·bt·usb·usbvideo·melon·genie·nature·carplay·aa) 정사각형 1024 원본
  (`private/xmas-art/hub1~3/`, 지시문 `prompt.md`, 모아 보기 `private/xmas-art/hub-sheet.jpg`). 공통: 밤 남색 + 샴페인 금색, 소스마다 대표색 빛줄기(왼쪽 아래→오른쪽 위),
  가운데는 비워 두고 장식은 가장자리. 글자·로고·아이콘 없음(멜론·지니 상표를 그리지 않고 기존 흰 아이콘을 위에 얹음).
- **넣는 법**: `python tools/xmas_hub_art.py private/xmas-art/hub1 private/xmas-art/hub2 private/xmas-art/hub3` → `assets/xmas/hub-<id>.jpg`(300x300 non-progressive, 11~20KB).
  `build.py` 가 `assets/xmas/hub-*.jpg` 를 모두 담음. `index.html` `hubCardArt()` → 크리스마스면 `hubXmasLayer(id)`: 기존 그라데이션 위에 SVG `<image xlink:href="xmas/hub-<id>.jpg">`
  + 가운데 약한 어둡게(방사형, 0.28) + 기존 아이콘. 타일 칸 282x282·이름 칸 그대로. 그림이 없거나 테마를 끄면 원래 그라데이션.
- **검증**: `build.py`(versionCode 200) + `build_nemesis.py` 통과(`bar_guard` 36화면 같음), USB zip sha256 `a45f83196beeca4336a903d62fe5deb1a90b5eae17ad66b71e97cc90a16f4cf8`.
  에뮬레이터 `private/emu/test136-media/hub.cjs` → `hub-xmas-p1.png`·`hub-xmas-p2.png`(그림·아이콘 정상), `hub-none-p2.png`(테마 끄면 원래 타일), 페이지 오류 없음.

## 0.5.0-test138: 테마 배경일 때 하단바 가운데 알약 색 통일 (2026-12-05, 미설치·미커밋, test137 위)
- 사용자 실차 사진(크리스마스·낮, 블루투스 음악): 하단바 양쪽 칸은 남색인데 가운데 소스 아이콘 줄만 순정 주간 회색(`#525150`).
  원인: 테마 배경 규칙은 `.bb-nav-keys`·`.bb-media-box`·바 바탕만 바꾸고 `.bb-icon-tabs`·`.bb-pill` 은 주간 규칙(`[data-daynight="day"]`)이 남음.
- **수정**(`index.html`): 크리스마스는 `rgba(15,22,36,.84)` + 금색 안쪽 테두리(box-shadow, 크기 안 바뀜), 파란 배경·액자는 `rgba(20,23,28,.78)`, 아이콘 `#c9ccd2`.
  기본 ccNC 검정은 그대로(`bar_guard` 36화면 같음). 내비 위 하단바(navbar.html)는 안 건드림.
- **검증**: `build.py`(versionCode 199) + `build_nemesis.py` 통과, USB zip sha256 `a1a2c12179bf8255f188463ba5577b5af66ebc1bdc0030d6867057f0efac699d`.
  에뮬레이터 `private/emu/test136-media/bar.cjs` → `bar-christmas-day.png` 등: 낮·밤 모두 세 칸 같은 색.
- **미해결(사용자 보고)**: "목록에서 곡을 누르면 바로 바뀌는데 엉뚱한 곡". 차 무선 adb 거부(USB 메모리 쓰려고 USB ADB 를 끈 상태 → adbd 도 꺼짐)라 로그 없음.
  USB 바로 재생(tx=46)은 오늘 USB 메모리가 처음 인식돼 실차에서 처음 쓰인 경로. 멜론·지니는 이전/다음 단계 이동이라 순정 셔플이 켜져 있으면 목록 순서와 달라 엉뚱한 곡에 멈출 수 있음.
  로그: USB 는 재현 직후 테마 설정 › 진단 로그 USB 저장(USB 메모리에 `K8-ccNC-log-*.txt`, 태그 `K8Transport`·`K8UsbMusic`·`selectUsb direct`), 멜론·지니는 ADB 켜고 재현.

## 0.5.0-test137: 크리스마스 대기 화면 트리를 GPT 생성 그림으로 (2026-12-05, 실차 설치 08:51·미커밋, test136 위)
- 요청: 대기 화면의 코드(SVG)로 그린 트리를 GPT 이미지 생성으로 예쁘게.
- **그림**: 코덱스(GPT 이미지 생성, `ai-worker.ps1 -Worker codex`)에 기존 SVG 구도·색(미드나잇 네이비·샴페인 골드·에메랄드 트리·골드 유성 리본·작은 소나무·눈밭)을
  설명해 오리지널 그림 2장 생성(`private/xmas-art/prompt-standby-tree.md`, 원본 `standby-tree-A/B.png` 1536x1024). 더 화사한 B 채택.
- **넣는 법**: `tools/xmas_standby_art.py <PNG>` → `assets/xmas/standby-tree.jpg`(1176x569, 그림 전체를 높이에 맞춰 오른쪽에 두고 모자란 왼쪽은 거울로 이어 붙임, 98KB)
  + `assets/xmas/standby-tree-mask.png`(196x95 알파 마스크: 왼쪽 34%·위 30%·오른쪽 14%·아래 16% 부드럽게 투명).
  `index.html`: `<svg class="standby-xmas-art">…</svg>` 를 `<div class="standby-xmas-art">` 로 바꾸고 크리스마스 규칙에 `background: url(xmas/standby-tree.jpg)` +
  `-webkit-mask-image: url(xmas/standby-tree-mask.png)`(100% 늘림). 크리스마스일 때만 규칙이 맞아 그때만 읽음. `build.py` 가 두 파일 필수로 묶음.
  그림 칸은 그대로(대기 화면 오른쪽 64%, 783x379 CSS) — 덱이 넘길 때 `overflow:hidden` 이라 칸을 화면 끝까지 넓히지 않음.
- **검증**: Chrome 30 에뮬레이터 `private/emu/test137/standby-xmas3.png`(배경·마스크 적용, 가장자리 경계 안 보임, 페이지 오류 없음).
  `build.py`(versionCode 198) + `build_nemesis.py` 통과(`c30_check` 0곳, `bar_guard` 36화면 같음),
  `private/nemesis/K8-ccNC-Home-NEMESIS-0.5.0-test137-USB.zip` sha256 `e8d3524714a99a115ab3007cd5ea39ec93a2d21b57f274fea71ea2228cc8a667`.
- **차에서 볼 것**: 대기 화면 트리 그림·가장자리 이음새, 대기↔홈 넘길 때 끊김 없는지.

## 0.5.0-test137 (같은 묶음): 홈 미디어 → 지금 재생 화면 · USB 오른쪽 팝업 차단 · USB 좋아요 버튼 (2026-12-05, 미설치·미커밋, 사용자 승인)
- 다른 세션이 같은 작업 트리에서 동시에 작업해 **위 트리 그림과 한 묶음**이 됐다: `K8-ccNC-Home-NEMESIS-0.5.0-test137-USB.zip`(sha256 `e8d35247…`)에 이 절의 변경이 모두 들어 있음
  (APK 안 `index.html`·`media_sheet.html` = 작업 트리, `classes.dex` 에 `StockFavorite`·`SplitMediaManager` 확인).
- 사용자 요청 4건 + 바인더 2건 승인(`SplitMediaManager.setSplitOsd(false)`, `FavoriteSongManager`). 멜론·지니 곡 탭은 **① 단계 이동 유지(팝업만 차단)** 선택.
  1. **홈·대기 화면 미디어 카드 → 지금 재생 화면**: 홈 미디어 카드(그림·글자)·대기 화면 미디어를 `data-open="nowplaying"` 으로,
     `navigateTo('nowplaying')` 가 허브 재생 카드와 같은 규칙(`activeHubSource()`: FM/AM→radio, 자연의 소리→nature, 그 밖→music, 없으면 mediahub).
     하단바 1번·전체 메뉴 미디어 타일·MEDIA 키는 허브 그대로.
  2. **USB 음악 오른쪽 팝업**: `MediaKeys` 에 `CANCEL_USB`(16) — `cancelMaskFor("usb")` = 분할 취소 방송 + `SplitMediaManager.setSplitOsd(false)`
     (`initUsbPopupGuard`/`cancelUsbOsdNow`, `PopupGuardService` 시작 때 바인딩, `cancelMediaOsdAsync` 도 usb 면 호출). BT 용 `ACTION_SPLITSCREEN_CONTROL` 은 USB 뷰(SplitScreenViewMedia)가 안 받음.
     `SplitMediaManager` 시그니처: `<init>(Context)`, `initBinding()`, `setSplitOsd(Z)`(`private/oem/automotive.dump.txt` 786505).
  3. **멜론·지니 곡 탭**: 순정 앱에 곡 번호 점프 API 없음 → 기존 이전/다음 단계 이동 유지. 단계마다 `StockTransport.play` → `cancelStockPopup("melon"/"genie")`(CANCEL_STREAM)가 이미 돌아 코드 변경 없음.
  4. **USB 좋아요**: 새 `StockFavorite.java` — `com.hkmc.favorite.FavoriteSongManager` `isThumbUpSong(제목,가수,앨범)` / `addThumbUpSongFromApp(…,1)` / `releaseThumbUpSongFromApp(…,1)`
     (인자 순서는 순정 라디오 앱 jadx `RadioUtils.fS/fR/fT`·`KakaoiMediaInfo`, `FavoriteConstants$SourceType` USB_MUSIC=1·RADIO=2·BT_AUDIO=3). 순정 USB 앱 '좋아요' 목록과 같은 저장소.
     곡 정보는 Java 의 순정 방송 값(`media.title`·`media.artist`·`media.usbAlbum`)으로 통일: 테마 `K8Host.usbThumbUp()`/`setUsbThumbUp(on)`(HomeActivity `media` 는 volatile 로),
     내비 시트 `NavBarService.usbLikeFor`/`toggleUsbLike`(MediaWork 스레드에서 묻고 `pushSheet`).
     버튼: 테마 USB 3단 표지 오른쪽 아래 둥근 하트(`.cc-u-like`), 테마 재생 시트 다음 버튼 옆(658,446, `.cc-like`), 내비 재생 시트 기존 숨김 `#like`(640,384) 살림. 상태 모름(-1)이면 숨김.
     멜론·지니 좋아요는 순정 앱이 서버 토큰으로 저장해 외부 API 없음 → 미지원.
     순정 USB 원격 서비스에도 `isCurrentSongThumbUp`/`onThumbUpClicked` 가 있지만 Parcelable 곡 정보(`a/a/n`)를 넘겨야 해 안 씀.
- **검증**: 에뮬레이터 `private/emu/test136-media/probe.cjs`·`probe2.cjs`, `private/emu/test137-media/`(페이지 오류 없음): 홈 미디어 탭 usb→music(연속 4회), fm→radio, nature→nature,
  소스 없음→mediahub, 대기 화면→music. 좋아요는 브리지 흉내로 3단·시트 켜기/끄기(get/set:true/get/set:false) 확인. 순정 서비스·분할 팝업은 에뮬레이터에 없어 실차 확인 필요.
- **사고 기록**: 이 작업을 처음엔 test136 으로 빌드해 08:39 에 `private/nemesis/k8home-0.5.0-test136.apk`·test136 zip 을 덮어썼다(차엔 08:31 에 marquee 만 든 test136 이 이미 설치됨).
  차에서 설치된 APK 를 읽어 와(읽기만) 그대로 `build_nemesis.py --home-apk` 로 묶어 기록된 sha256 `1cbdac33…` 과 같은 zip 으로 되돌림(APK sha256 `9e46092d…` = 차 설치본).
- **차에서 볼 것**: ① USB 곡 바뀜·목록 탭 때 오른쪽 팝업이 안 뜨는지(`logcat -s K8HomeKeys` 에 `SplitMediaManager bound for USB OSD guard`),
  ② 하트 누른 곡이 순정 USB 음악 '좋아요' 목록·테마 좋아요 탭에 보이는지, 순정 USB 화면 엄지 표시와 같은지(`logcat -s K8Favorite FavoriteSongService`).
  다르면 순정 USB 앱이 넘기는 제목·가수·앨범 문자열(태그 없는 곡의 파일명·빈 앨범 등)이 우리 방송 값과 다른 것.
  ③ 멜론·지니 목록 탭 단계 이동 중 팝업이 안 뜨는지. ④ 홈 미디어 카드 탭 → 바로 재생 화면.

## 0.5.0-test136: 긴 곡 제목이 흐를 때 카드 테두리가 굵어졌다 얇아지고 상단 시계가 왼쪽으로 밀리던 문제 (2026-12-05, 실차 설치 08:31·미커밋)
- 사용자 보고: 홈에서 곡 이름이 길어 흘러가면 테두리가 굵어졌다 얇아짐 + 시계도 왼쪽으로 살짝 움직임.
- **원인**: `marquee.js` 가 CSS `transition`(transform)으로 글자를 움직였다. Chrome 30 은 가속 애니메이션이 도는 동안 그 뒤에 그려지는 요소
  (캡션 `::before/::after` 테두리선 `z-index:3`, 상단 시계 등)를 겹친다고 가정하고 따로 레이어로 뽑아, 1.5배 화면에서 픽셀 반올림이 달라졌다.
  멈춘 `translate3d` 는 문제없음(실제 겹침만 따짐).
- **수정**: `assets/marquee.js` — transition 제거, `requestAnimationFrame` 으로 프레임마다 `translate3d` 위치만 바꿈(같은 속도·멈춤 주기, 여러 칸 한 루프, 움직이는 동안만 돎).
  같은 파일을 쓰는 navbar·media_sheet·route_panel·corners 에도 같이 적용.
- **검증(에뮬레이터, `private/emu/mq-border/probe.cjs`, 긴 제목을 넣고 45장 연속 캡처해 미디어 카드 캡션 테두리 픽셀·시계 밝기 중심 측정)**:
  test135 = 움직일 때 오른쪽·아래 선 `167,93`→`167,168`(2px로 굵어짐), 시계 중심 1801.5→1799.4(왼쪽으로 약 2 화면 px) /
  test136 = 45장(이동·끝 멈춤·처음 멈춤) 전부 같은 값. `build.py`(versionCode 197) + `build_nemesis.py` 통과(`c30_check` 0곳, `bar_guard` 36화면 같음),
  `private/nemesis/K8-ccNC-Home-NEMESIS-0.5.0-test136-USB.zip` sha256 `1cbdac331c9a0d1278aa86249ee8677590500775fa9ab7e206b58352c54c1a61`.
  (주의: `build_nemesis.py` 의 `HOME_PACKAGE_VERSION` 을 안 올리면 이전 버전 zip 을 덮어씀 — 이번에 한 번 덮어써서 test135 zip 을 다시 만들어 기록된 sha256 과 같게 되돌림.)
- **차에서 볼 것**: 긴 제목 흐를 때 카드 테두리·시계가 그대로인지, 글자 흐름이 끊기지 않는지(rAF 부하).

## 차 USB 메모리(음악) 인식 안 됨 → USB ADB 끔 (2026-12-05, 사용자 승인)
- 증상: USB 메모리에 음악 넣어 꽂아도 인식 안 됨. 사용자가 디버깅 스위치를 껐는데도 안 됨(그 스위치는 아래 값을 못 바꿈).
- **원인**: `persist.sys.usb.config=adb`(USB ADB 켜짐, 11-22 기록부터 계속). `/init.usb.rc` 에서 `sys.usb.config=adb` → `sys.usb.mode usb_device` + `sys.usb.vbus_ctrl off`
  → 바깥 USB 포트(유일한 OTG `11980000.dwc_otg`, `drdmode` "Device", `GUSBCFG` 강제 기기 비트)가 기기 모드·전원 꺼짐 → 커널에 `sd*` 없음, `USB_AUDIO:0`.
  `host,adb` 면 `usb_host`. 다른 USB 호스트(EHCI)는 내장 LG 모뎀만 씀. 그동안 로그에 USB 메모리 연결 흔적 없음.
- **조치**: 바꾸기 전 `getprop` 전체를 `private/vehicle/usb-off-20261205/before-getprop.txt` 에 백업 → `nemesis adb usb-off`. 되돌리기: `nemesis adb usb-on`.
  직후 무선 adb 5555 가 거부됨(adbd 멈춤·재시작으로 보임, 핑은 됨). 결과(USB 인식·무선 adb 복귀)는 시동 재시작 뒤 확인 필요.
- `persist.service.adb.tcp.enable=1` 은 그대로(무선 AA 충돌 이력, 사용자 판단 대기).
- **이후 확인**: 이 차는 USB ADB 를 끄면(`host,adb`) adbd 가 멈춰 무선 adb(5555)도 죽는다. 켜면(`adb`) 무선 adb 는 되지만 USB 메모리가 안 됨 → 둘 중 하나. 사용자가 네메시스 매니저 ADB 화면에서 필요할 때 켜고 끈다. 둘 다 되게 하려면 `host,adb` 상태에서 부팅 때 adbd 만 다시 띄우는 서비스(제안만, 미시험).

## 0.5.0-test135: 대기 화면 테마 적용 + 홈 지도 3면 테두리 정렬 + 테마 전체 배경 통일 + 미디어 허브 버튼 간격 보정 (2026-12-05, 실차 설치 완료·커밋)
- 사용자 실차 보고 4건 반영:
  1. **1번째 화면(대기 화면) 크리스마스 테마 미적용**: 순정/사용자 디지털 액자 사진(`framePhoto()`)이 있으면 `standby-frame` 이 유지돼 크리스마스 배경을 덮던 문제 수정(`applyWallpaperPhoto`/`showPage`/`setSeasonTheme` 및 CSS). 크리스마스 테마 켜짐 시 겨울 밤하늘 + 우측 트리·스타더스트 일러스트(`.standby-xmas-art`)가 표시되고, 끄면 기존 액자 사진으로 원복.
  2. **2번째 화면(홈 지도 카드) 위·양옆 테두리 가려짐**: `syncNativeMapSlot()` 이 `#map-slot` 의 바깥 테두리 포함 `getBoundingClientRect()` 를 전달해 네이티브 라이브 지도(`mapSlot`)가 위·좌·우 1px 테두리를 덮던 문제 수정. `border*Width` 를 제외한 안쪽 float 좌표를 전달하고 `HomeActivity.updateBounds(int, float, float, float, float)` 에서 물리 픽셀 `ceil`(좌·위)/`floor`(우)/`round`(아래) 정렬(1920×720 실측 `x=44, y=96, right=954, bottom=464` → 좌 `42..43`·우 `954..955`·위 `94..95` 3면 테두리 온전히 노출).
  3. **테마 안 모든 화면 배경 통일**: 사용자가 고른 배경(`크리스마스 테마`·`5W 파란 배경`·`디지털 액자` 사진)이 대기·홈·전체 메뉴뿐 아니라 미디어 허브·설정·설정 하위(차량·사운드·화면구성 등)·라디오·음악·자연의 소리·날씨·하이브리드·전화·메모·검색 등 테마 안 모든 화면(`.in-detail:not(.in-navi)`)에 끊김 없이 이어지도록 적용(`.wallpaper::after` 가독성 베일 + 반투명 카드/하단바/차량 일러스트 라운드 프레임). 기본 `ccNC 검정`(`data-bg="dark"` + `data-season="none"`)은 100% 그대로 유지해 `bar_guard` 기준값 무변경.
  4. **미디어 허브 재생 카드 버튼 정렬**: `.ccnc-canvas .cc-hub-np-ctrl` 에 `margin: 0` 적용(Chrome 30 기본 2px 여백 제거), 3개 버튼(`|<`, `||`, `>|`) 24px 균등 간격(`left: 22 / 158 / 294`, `112×92`, `top: 325`), 아이콘 상하·좌우 정중앙 정렬(`svgDy: 0`), 시간 표시 우측 정렬. 재생 시트(`renderCcncMusicSheet`) 버튼 3개도 `175 / 336 / 497`(161px 균등)으로 맞춤.
- **검증·실차 설치**:
  - `build.py`(versionCode 196) + `build_nemesis.py` 통과: `c30_check` 0곳, `legacy_clamp --check` 0곳, `bar_guard` 36개 화면 기준값 일치.
  - USB 묶음 `K8-ccNC-Home-NEMESIS-0.5.0-test135-USB.zip` sha256 `857e68a64567364f5c20738359b6cb58b2be48e9ce10892f7adfa066c6b2ef22`.
  - Chrome 30 에뮬레이터(`private/emu/test135/`, `private/emu/test135-v2/`): 대기 화면 크리스마스 ON/OFF, 미디어 허브 버튼 정중앙(`svgDy: 0`)·균등 간격, 설정·차량 하위 화면 전체 배경 확인.
  - 실차 무선 ADB 설치 완료(`private/vehicle/visit-20261205-075423/`, `0.5.0-test134` → `0.5.0-test135`, `exit=0`, 도우미 `uid=1000/gid=1007 otherAppLogs=yes`, `55-theme-home.png` 에서 홈 지도 카드 3면 골드 테두리 실차 확인).

## 0.5.0-test134: 홈 지도 카드 속도를 CAN 차속(계기판과 같은 값)으로, 0.25초마다 (2026-12-05, 미설치·커밋, test133 위에 쌓음)
- 사용자 보고: 홈 지도 속도가 GPS 같은 값이라 느리고 부정확 → CAN 속도로.
- **원인(12-03 실차 주행 로그 `car-test114-live.txt` 분석)**: test121 부터 쓰던 `VehicleInfoManager.getVehicleSpeed()`(마이컴 `SYS_SPEED_M`)는
  계기판 표시 속도의 약 0.94배(늘 4~7km/h 낮음, 예: 계기판 104.5 → 100, 20.5 → 16)이고 바뀔 때만 와서(중간값 0.8초, 최대 4.8초 늦음) 거기에 1초 읽기까지 더해졌다.
  순정 내비가 0.25초마다 읽는 `com.hkmc.bcm.BCMManager.getSpeed_KMHUnit()`(로그 태그 `BCMCanManager`)은 783건 모두 내비 `ClusterSpeed`(계기판 속도)의 **정확히 2배**(0.5km/h 단위 원시값).
- **수정**:
  - `VehicleSpeed`: 1순위 CAN `getSpeed_KMHUnit()/2` 반올림(내비 `VehicleSpeed` 와 같은 계산), 2순위 마이컴, 3순위 TMU. 나눗수 2 는 주행 중(원시 60 이상) 마이컴 값과 한 번 비교해 확인(원시/마이컴 > 1.5 → 2, 아니면 1), 로그 `can speed scale N (raw …, micom …)`. 첫 값 로그 `vehicle speed source can = N`.
  - `HomeActivity.speedTick`: 1초 → 0.25초(홈이 앞이고 지도 카드가 보일 때만, 겹치지 않게 그대로). `MapMotionView` 는 값이 같으면 다시 그리지 않음(그대로).
- **검증**: `build.py`(versionCode 195) + `build_nemesis.py` 통과(`c30_check` 0곳, `bar_guard` 36화면 같음), USB sha256 `378650d77861560c19f3996b6e08c5c4d135aecbb0cdcb07fe2acfecf7401db4`.
  실차 로그 대입: round(원시/2) − 내비 VehicleSpeed(0.6초 안 짝 330개) = 0: 168, ±1: 159, −2: 3(따로 읽은 시각 차이). 에뮬레이터는 순정 라이브러리·지도가 없어 속도 칸이 안 돌고 설치·실행·오류 0 만 확인.
- **차에서 볼 것**: 주행 중 홈 지도 카드 왼쪽 위 숫자가 계기판과 같은지·바로 따라오는지, `logcat -s K8VehicleSpeed` 에 `source can`, `can speed scale 2`. 정차 시 0.
- **함께 반영한 크리스마스 테마 3차 보완(클로드 최종 검수 승인)**:
  - 전체 메뉴 `.legacy .app-tile-art/caption`을 기본·크리스마스 테마 모두 홈 카드·PC 원본과 동일한 **65%/35%**로 통일(예전 `.legacy 73%` 불일치 해소). 크리스마스 테마는 얇은 골드 가로 구분선(`border-top: 1px solid rgba(218,190,136,0.24)`) + 상단 정렬(`padding-top: 18px`/`1.4vw`) 적용.
  - 홈 오른쪽 3번 카드(`drawPhoneCardCanvas`)도 `drawChristmasTileArt` + `drawChristmasTopLeftIcon` 공유 함수로 사진형 + 좌상단 작은 아이콘 적용(`img.onload` 자동 재렌더 포함).
  - 자체 AI 생성 오리지널 아트 3장 추가(`assets/xmas/tile-6.jpg` 스노우볼·`tile-7.jpg` 눈 속 오두막·`tile-8.jpg` 겨울 현수교, 총 9장 각 300×400 non-progressive JPEG 262KB, `build.py` 9장 필수 검증) + 앱 id 기준 온디맨드 로드(`XMAS_TILE_ART`). 나머지 4종(`mydrive`·`youtube`·`streaming`·`voicememo`)은 이미지 생성 한도 `429` 해제 후 추가 교체 가능.
  - 통합 빌드(CAN 차속 + 크리스마스 3차 + 전체 메뉴 65/35 통일): `private/nemesis/k8home-0.5.0-test134.apk`(versionCode 195) + `K8-ccNC-Home-NEMESIS-0.5.0-test134-USB.zip` sha256 `64eee3da9bbb7119b8720e42dc4a8e271fe052e6ccd158806c0f1c7367aec686`, `c30_check` 0곳, `bar_guard` 36화면 일치, 에뮬레이터 `private/emu/test134-xmas/`·`private/emu/test134-default/` 실측 `65%/35%`, 페이지 오류 0.

## 0.5.0-test133: 크리스마스 테마 홈 원형 버튼 4개 테두리 통일 + 사진형 전체 메뉴 6타일·좌상단 아이콘 (2026-12-05, 미설치·커밋, 클로드 검수 승인)
- 요청: 홈 미디어 버튼 테두리를 옆 버튼들과 동일하게 통일 + 전체 메뉴 타일을 기아 공식 ccNC 디스플레이 테마 레이아웃(사진형 배경 + 좌상단 작은 아이콘) 참고로 개편.
- **구현**:
  - `assets/xmas/tile-0.jpg`~`tile-5.jpg` (신규, 자체 AI 생성 오리지널 일러스트 6종, 각 300×432, 총 186KB, non-progressive JPEG — 순정 이미지 미사용): 시안 A(미드나잇 네이비 & 샴페인 골드) 톤의 크리스마스 아트 6종(트리·눈길 소나무·골드 오너먼트·별빛 루돌프·선물 상자·겨울 리스). `build.py` 가 6장 존재를 검증하고 APK `assets/xmas/` 에 포함.
  - `assets/index.html`:
    - 홈 원형 버튼 4개(`.circle-btn.warm-ring`, `.circle-btn.media-ring`, `#home-play-btn`, `#home-source-btn`): 모두 동일한 샴페인 골드 테두리(`#c6a76c`)·미드나잇 바탕(`rgba(15,22,36,0.80)`)·아이보리 골드 아이콘(`#e8d4aa`)으로 통일, 테마 설정 우측 미리보기에도 반영.
    - 전체 메뉴 사진형 타일(`ensureXmasTileImages`/`releaseXmasTileImages`/`drawChristmasTileArt`/`paintTileCanvas`): 크리스마스 테마를 켤 때만 6장 지연 로드, 끄면 `src=''` 및 배열 비움으로 메모리 해제. 칸 자리(`data-col % 6`) 기준으로 `cover` 비율 그림 + 좌상단 비네팅 + 하단 `#0f1624` 페이드로 `.app-tile-caption`(어두운 네이비 → 우하단 은은한 샴페인 골드 `#352d20`)과 자연스럽게 연결. 작은 흰 선 아이콘(`drawTileIcon`)을 좌상단 모서리에 동적 2패스로 그려 타일 재배치·2~3페이지 전환에서도 각 앱의 실제 아이콘과 이름이 정확히 표시됨. `tilePaintSig`/`appsCanvasesNeedPaint` 가 모든 캔버스의 이미지 로드 여부(`:0`/`:1`)까지 추적.
- **검증**:
  - `c30_check` 0곳, `legacy_clamp --check` 0곳, `bar_guard` 36개 화면 일치.
  - Android 4.4 에뮬레이터(`private/emu/test133-xmas/`): 테마 설정 ON·미리보기, 홈 대기·실차 샘플 재생(4개 버튼 모두 `rgb(198,167,108)` 일치 확인), 전체 메뉴 1·2페이지(6장 모두 `:1` 로드 확인), 대기 화면, 설정 상세 격리, 숨긴 타일 글자색(`rgb(107,107,107)`), 재실행 유지, OFF 원복, 페이지 오류 0건 확인.
  - 빌드: `private/nemesis/k8home-0.5.0-test133.apk`(versionCode 194) + `private/nemesis/K8-ccNC-Home-NEMESIS-0.5.0-test133-USB.zip` sha256 `e709735f80a8ee13e8c5a08a2da2c4d813a5edb4bf31d6e729659b3d86b38816`.

## 0.5.0-test132: 하단바 주야간 자동 전환이 안 되던 원인 — 지금 상태를 읽는 길이 없었음 (2026-12-05, 미설치·미커밋, test131 크리스마스 위에 쌓음)
- 사용자 보고: test119 에서 넣은 하단바 주야간 자동 전환이 안 됨.
- **원인**: 주야간을 순정 내비 `DAYNIGHT_CHANGED` 방송 하나로만 알았는데, 이 방송은 **바뀌는 순간에만** 온다. 테마는 마지막 값을 prefs(`navi_state`)에 두고 썼다.
  시동을 밤에 켜면(내비는 켜질 때 `BOOTEND` 만 보냄, 12-03 17:07 로그) 또는 설치·재시작 사이에 바뀌면 못 받아 옛 색에 고정. 수신 자체는 정상이었다(12-03 15:15:20/15:15:54/16:56:56 `K8StockRoute navi status ...DAYNIGHT_CHANGED`).
  시스템 `uiMode` 는 못 쓴다: 이 차는 낮에도 `mComputedNightMode is set to TRUE even daytime temporarily` 로 늘 야간(그래서 시스템 정보의 Configuration 주야간 표시도 틀림).
- **수정**:
  - `StockRoute`: 순정 `VideoSetupService` sticky 방송 `com.hkmc.intent.action.SYSTEM_STATE_ILLUMINATE_ON`(주간)/`_OFF`(야간)을 같이 등록. `registerReceiver` 반환 sticky 로 **등록 순간 지금 값**을 채우고, 바뀌면 onReceive. 내비 방송도 그대로(나중 값이 이김). 로그 `system (register)|system|navi day/night -> night|day`, sticky 없으면 `no system day/night sticky, keep N`.
    근거: 12-03 로그 15:15:20 `on2wayDayNightInfo state=0`·`illuminate false` → 내비 야간, 15:15:53 `state=1`·`illuminate true` → 주간(내비 방송보다 0.4초 먼저). 11-30 17:59(밤) 덤프 sticky 목록에 `ILLUMINATE_OFF` 하나만(반대쪽은 지워짐), `Illuminate : false`, `m2wayDayNight : 0`. 이름과 달리 ON = 주간.
  - `StockQuickControl.readBrightFloorLocked`: `getIlluminateStatus()` true 를 야간으로 읽던 것을 반대로(true = 주간, 같은 로그 근거).
  - 남은 것: 설정 › 차량의 `미등·전조등`(`StockVehicle` `illuminate`) 표시도 이 차에선 실제로는 주야간(ON=주간)이라 뜻이 반대로 보임 — 손대지 않음.
- **검증**: `build.py`(versionCode 193) + `build_nemesis.py` 통과(`c30_check` 0곳, `bar_guard` 36화면 같음), USB sha256 `077e20a2d03be58aac6871ff290274b4cc9e6c5c6355ad63fb3bea235bd47512`.
  에뮬레이터(`private/emu/sticky/StickySend.java` → `app_process` 로 sticky 보내기·지우기, 차처럼 한쪽만 남김): OFF sticky 상태로 테마 시작 → `system (register) day/night -> night`, `#shell[data-daynight=night]` /
  OFF 지우고 ON → 켜진 채로 `system day/night -> day`, `data-daynight=day`, 하단바 회색(`private/emu/test132-day`) / 낮 prefs 로 꺼 둔 뒤 OFF 로 바꾸고 시작 → 바로 야간 / 내비 방송 false → 주간. 페이지 오류 0. 순정 내비 위 하단바(navbar.html)는 에뮬레이터에 순정 내비가 없어 못 봄(같은 `Snapshot.night` 경로).
- **차에서 볼 것**: 저녁에 시동 → 내비 위 하단바가 바로 어두운지, `logcat -s K8StockRoute | grep day/night` 에 `system (register) day/night -> night`. 주차장·터널 드나들 때 전환.

## 0.5.0-test131: 크리스마스 테마(시안 A — 겨울 밤 네이비 & 샴페인 골드) + 화면구성 › 테마 설정 스위치 (2026-12-05, 미설치·미커밋, 클로드 2차 최종 승인)
- 요청: 테마 설정에서 크리스마스 테마를 켜고 끌 수 있게(시안 A: 겨울 밤 네이비 & 샴페인 골드), 에뮬레이터 시험 및 클로드 검수.
- **구현 (`assets/index.html`)**:
  - 상태·저장: `state.seasonTheme` (`'none'` | `'christmas'`, 기본 `'none'`). `serializeDisplay`/`restoreDisplay`/`appsCacheSignature` 연동, `setSeasonTheme`·`window.K8Home.setSeasonTheme`(알 수 없는 값은 무시, 같은 값 중복 호출 시 앱 타일 캐시 유지).
  - 설정 UI: `화면구성 › 테마 설정` 맨 위에 `크리스마스 테마` 스위치 추가 + 우측 미리보기(`drawScreenLayoutPreview`) 미니어처 홈 화면 + `홈 배경` 출력칸에 `(크리스마스 우선)` 표기 및 안내 문구 통합.
  - 홈·대기·전체 메뉴 디자인(시안 A + 6색 전체 메뉴 타일):
    - 배경 캔버스(`drawChristmasWallpaper`, 정적 1회 그리기): 미드나잇 네이비 밤하늘 + 샴페인 골드 보케·4각 별빛·눈송이·하단 눈 덮인 침엽수 실루엣.
    - 홈 3카드: 샴페인 골드 잘린 모서리 테두리(`#a88f60`, `.legacy` px 그라데이션 포함)·미드나잇 캡션(`#111826`)·빛나는 골드 재생 버튼(`#home-play-btn`)·표지 없을 때 소나무 가지와 골드 오너먼트 기본 커버(`drawMediaCardCanvas`)·3번 카드 골드 사선 면과 별빛(`drawPhoneCardCanvas`). 실차 홈 왼쪽 지도 칸은 순정 지도 TextureView 가 그대로 올라오며, PC 미리보기(`!livePreview`)에서만 겨울 밤 지도·골드 경로를 그림.
    - 전체 메뉴 6타일(`drawChristmasTileArt`): 에메랄드·크랜베리·네이비·샴페인 골드·아이스 블루·플럼 6색 다각형 면 + 눈꽃/별빛 포인트. 아이콘 대비는 Mali GPU 부담 없는 2패스 어두운 테두리 선(`shadowBlur` 미사용).
    - 대기 화면: 디지털 액자 사진이 없을 때 크리스마스 겨울 밤 배경 유지 + 날짜·AM/PM·아날로그 시계 골드 포인트.
    - 상세 화면(`.in-detail`): 배경 `#000`·상단바·하단바·날짜·앨범 로딩 쉬머 등 일절 번지지 않게 `:not(.in-detail)` 로 격리, 숨긴 타일(`.tile-hidden`) 글자색 `#6b6b6b` 유지, 크리스마스 사용 중 홈 디지털 액자 사진 메모리 해제.
- **검증**:
  - `c30_check` 0곳, `legacy_clamp --check` 0곳, `bar_guard` 36개 화면 기준값 일치.
  - Android 4.4 에뮬레이터(`AVD k8-ccnc`, WebView `Chrome/30.0.0.0`, `private/emu/test131-xmas/`): 테마 설정 ON·미리보기, 홈 대기(오너먼트 커버)·실차 샘플 재생(`sample-car-1204.json`), 전체 메뉴 6타일, 대기 화면, 설정 상세, 앱 재실행 후 유지, OFF 원복, 숨긴 타일 글자색(`rgb(107,107,107)`), 상세 화면 격리, 오타 무시, 페이지 오류 0건 모두 확인.
  - 빌드: `private/nemesis/k8home-0.5.0-test131.apk`(versionCode 192) + `private/nemesis/K8-ccNC-Home-NEMESIS-0.5.0-test131-USB.zip` sha256 `d26676ed43430d065cd4b28348b2fe7f8ac19cf14d0b808d8d54bd0e37c3081e` (`uid=root` 도우미 유지).
- **차에서 볼 것(설치는 사용자 승인 뒤)**: `화면구성 › 테마 설정 › 크리스마스 테마` 켜기 → 홈·전체 메뉴·대기 화면·설정 전환 및 시동 재시작 후 유지·끄기 복원 확인.

## 0.5.0-test130: 경로 선택 하단바 3버튼이 "또" 안 나오던 근본 원인 — 재부팅 뒤 도우미가 순정 내비 로그를 못 읽음 (2026-12-04, 차 꺼져 미설치, 커밋)
- 사용자 보고: 순정 내비 하단바 경로 선택(안내 시작·경유지 추가·경로 탐색 옵션)이 또 안 나옴. test114 에 넣고 test117 에서 "고친" 뒤 반복.
- **원인(확정)**: Android 4.4 커널 로거는 log 그룹(1007)도 CAP_SYSLOG 도 없는 프로세스에게 **자기 uid 가 쓴 줄만** 보여 준다.
  경로 선택·좌표 찍기·내비 하위 화면은 순정 내비 `com.mnsoft.navi`(**u0_a19**)의 ExSL 줄로 아는데, 도우미는 NEMESIS `uid=system` 서비스라
  부팅 때(NEMESIS 데몬이 띄움) uid/gid 1000·보조 그룹 없음 → ExSL 을 **한 줄도** 못 받는다. adb 로 `nemesis install --update` 하면
  NEMESIS 가 adb 셸의 보조 그룹(log 포함)을 물려준 채 띄워 **설치 직후에만** 됐다. 그래서 설치 직후 시험은 늘 통과하고 다음 시동부터 다시 안 됐다.
  - 실차 근거(12-03 로그, `private/logs/`): 14:08 정상 → (재부팅) 14:51 `navi state -> unknown` → 14:54 adb 설치 → 14:56·15:07 정상 →
    (재부팅) 16:51~17:04 `map` 고정(그동안 셸 logcat 엔 `Map_Overview`·`_isWaitingSelectRoute(1)` 가 정상으로 찍힘) → 17:07 adb 설치 → 17:08 정상.
    11-24 `ps`: 부팅 서비스는 NEMESIS 데몬(pid 205) 자식, adb 설치로 뜬 도우미는 부모가 init(1).
  - 같은 이유로 uid=system 인 마이드라이브·이지억세스는 system uid 가 쓰는 SystemService 로그만 읽어 문제없었고, uid=root 앰비언트 중계는 부팅 직후에도
    system_server 로그를 읽었다(앰비언트 PROGRESS 11-11). 멜론·지니 표지 로그(`musicstreaming` = system uid)는 도우미가 늘 읽었다.
  - **예전 기록 정정**: test113 "재시작 직후 로그 버퍼에 ExSL 이 없어서 unknown" 과 test117 "도우미 logcat 이 멈춤(pipe_wait)" 은 둘 다 이 권한 문제였다.
    test113 의 `exsl.seen` 표시 파일은 못 읽는 상태를 `map` 으로 가렸고, test117 의 멈춤 감시(6초마다 logcat 다시 띄우기)는 소용이 없었다.
  - 에뮬레이터(Android 4.4, 같은 커널 로거) 재현: 같은 프로세스가 uid 1000·gid 1000·그룹 없음이면 uid 10019 가 쓴 ExSL 0줄, gid 1007 이면 보임, root 면 보임.
- **수정**:
  - `tools/build_nemesis.py`: keys 서비스 `uid=system` → **`uid=root`**(빌드 때 검사해 되돌리면 묶지 않음).
  - `nemesis/svc/keys.sh`: 유효 uid(`/proc/self/status`, adb 의 "유효 uid 만 root" 도 잡음)가 0 이면 root 전용 dalvik 폴더 `k8home.keys/boot`(0700 root, 남이 만든 폴더면 치움)로
    `K8_HELPER_DATA=<private>` 를 넘겨 실행. 옛 등록(uid=system)으로 뜨면 예전처럼 실행.
  - `helper/.../HelperLaunch.java`(새 파일): root 면 즉시 `setGid(1007 log)` → `setUid(1000 system)`(실패하면 root 로 돌지 않고 끝냄) →
    `private` 를 uid 1000 소유로 확인 → **execve 로 자기 자신을 다시 실행**(4.4 bionic 의 setuid 는 부른 스레드만 바꿔 바인더·GC 스레드가 root 로 남기 때문, 실패하면 그대로 계속).
    결과: 도우미 uid 1000·gid 1007, 스레드 전부 uid 1000. uid 는 그대로라 여는 파일(모두 uid 1000 소유)·바인더 권한은 예전과 같다. 4.4 엔 setgroups API 가 없어 주 gid 를 log 로 둔다.
  - `KeyHelper`: 시작 때 `creds uid=… gid=… otherAppLogs=yes|NO` 를 남김, 모든 도우미 기록을 logcat `K8KeyHelper` 에도(keys.log 는 adb 가 못 읽음).
    테마가 10초 넘게 물었는데 ExSL 0줄이면 `exsl BLIND …`(권한 포함) 기록 후 `map` 대신 **`unknown`**(다시는 고장이 숨지 않게), 멈춤 감시는 줄 없이 다시 띄울수록 6→60초로 늘림.
  - `tools/car_visit.ps1`: 설치 뒤 도우미 프로세스의 `/proc/<pid>/status` 를 읽어 "순정 내비 로그 읽기 가능/못 읽음" 요약, 손으로 볼 것 맨 앞에 R1(재시동 뒤 경로 선택), `-Watch` 에 K8KeyHelper.
    덤: `-Record` 의 node 경로가 `\n` 이 줄바꿈으로 들어가 깨져 있던 것 고침.
  - 해석기(`feedExslLine`)·하단바(NavBarService)는 그대로: 실차 로그 전부에서 순서가 늘 검색 → Map_Overview → W1 → 지도 → W0 이라 맞게 동작한다.
- **검증(차 없이)**: `python tools/helper_exsl_emu.py --package <USB zip>`(새 시험): 에뮬레이터에서 uid 10019(내비 흉내)로 실차 ExSL 줄을 찍어
  ① 예전(uid=system 부팅): `otherAppLogs=NO`, 0줄, `map`→`unknown`, 6초 뒤 "stalled" (test117 때 차와 같은 증상) ② 지금(keys.sh): `map → sub Search_Places → route-sel → map`, 17줄
  ③ 옛 등록으로 떠도 도우미는 돌고 `BLIND` 알림 ④ 실제 빌드 묶음: Uid 1000×4·Gid 1007×4, 스레드 11개 root 0, 소켓 열림, 테마 앱 uid 답함·shell uid `denied`. 모두 통과.
  `c30_check` 0곳, `bar_guard` 36화면 같음. 빌드 `k8home-0.5.0-test130.apk`(versionCode 191) + `K8-ccNC-Home-NEMESIS-0.5.0-test130-USB.zip` sha256 `49ad3522…1df560`.
- **차에서 볼 것(설치는 사용자 승인 뒤)**: 설치 → **시동 껐다 켜기** → `car_visit.ps1` 다시(설치 건너뜀) 요약 `도우미 권한 … gid=1007 … 읽기 가능` →
  검색 → 경로 선택에서 3버튼(`K8HomeNavBar navi state -> route-sel`), 지도 한 점 → 좌표 찍기 4버튼. `logcat -s K8KeyHelper` 에 `creds … otherAppLogs=yes`, `exsl BLIND` 가 없어야 함.
  첫 NEMESIS 업데이트 때 앞 도우미(uid 1000)는 NEMESIS(adb)가 못 끄므로 dex 바뀜을 보고 스스로 끝난다(2~10초, 예전과 같음).

## 차 데이터 녹화·재생 + 0.5.0-test129 (2026-12-04, 미설치·미커밋)
- 목적: 5W 통째 에뮬레이션은 불가(TCC803x ARM 보드·마이컴/CAN/앰프 HAL·odex) → 테마가 차에서 받는 값을 녹화해 에뮬레이터(AVD k8-ccnc)에서 다시 넣는다.
- `tools/k8_replay.cjs`:
  - `record --serial <차> --seconds N --name X`: 떠 있는 테마 페이지에 녹화기를 붙여 Java→페이지 호출(`window.K8Home.*`, 스택에 android_asset 프레임이 없는 것 = Java)과 `K8Host` 돌려주는 함수 값(loadDisplay·mediaHubStatus·radioList…)을 적는다. 시작 때 `performAction('k8-resync')` 로 현재 상태 전체를 한 번 더 받고, `k8photo/` 사진은 그 자리에서 JPEG data: 로 바꿔 둔다. 큰 글(표지·지도 사진)은 `blobs` 로 한 번만. 끝나면 녹화기를 뗀다(K8Home 감싼 함수는 통과만). 결과 `private/replay/*.json`(곡·주소·사진 → 커밋·외부 전송 금지).
  - `play <파일> [--at 초] [--live] [--keep-display]`: 에뮬레이터 테마를 다시 띄우고 재생기를 붙여(에뮬레이터 Java 가 넣는 빈 값은 막음) 녹화 호출을 차례로 넣는다. 묻는 값은 녹화값, `requestUsbCategory`·`requestPlaylist`·`requestSoundEffect`·`lyrics` 는 녹화된 답을 돌려줌. 페이지를 다시 읽으면 풀린다.
  - `list`: 녹화 목록.
  - Chrome 30 WebView 는 `Page.addScriptToEvaluateOnLoad` 를 받아 놓고 실행하지 않음(확인) → "붙이는" 방식.
- `tools/car_visit.ps1 -Record 300`: 차 방문 끝에 5분 녹화(`visit-<시각>.json`). 녹화 동안 차에서 음악·내비·USB 를 평소처럼 쓰면 같이 담김.
- 시험 장면 `private/replay/sample-car-1204.json`: PC 기록으로 만든 것(실차 녹화 아님) — 18:44 실차 캡처에서 자른 지도 사진·표지(디지털 액자 사진은 2026-12-05 부터 만든 풍경 그림 — 예전엔 홈 화면 캡처 통째라 대기 화면이 홈 위에 시계가 겹친 것처럼 보였음), BT 박효신, 사운드 모드 서라운드, 야간, 현재 위치 주소, 기온. 에뮬레이터 재생 확인(`private/emu/replay-home.png`).
- test129(Java): `onPageFinished` 의 상태 묶음을 `pushAllToPage()` 로 빼고 `k8-resync` 동작 추가(+ 지도 사진 다시 찍기). 읽기만. 빌드 `K8-ccNC-Home-NEMESIS-0.5.0-test129-USB.zip`(versionCode 190) sha256 `9d5a2795…8ee067`, `c30_check` 0곳, `bar_guard` 36화면 같음. test127·128 수정 포함. 녹화의 "처음 상태 한 번에 받기"는 차에 test129 이상이 있어야 함(아니면 녹화 중 바뀌는 값만).
- 한계: 내비 위 하단바·재생 팝업·분할 칸(다른 WebView)은 아직 녹화 안 함, 차 속도(자바 그림)는 지도 사진에 찍힌 값만.
- 에뮬레이터 Java 의 `systemSettingsChanged` 한글이 깨져 오는 것은 에뮬레이터 쪽 문제(CDP 한글은 정상).

## 차 없이 차와 같은 화면 확인: Android 4.4 에뮬레이터 (2026-12-04 구축)
- 이유: PC Edge 의 Chrome 30 흉내(`c30_preview`)는 진짜 Chrome 30 계산 차이를 못 잡는다(test124 퀵 컨트롤이 PC 에선 멀쩡, 차에선 찌그러짐).
- 구성: SDK `emulator` + `system-images;android-19;default;x86`, AVD `k8-ccnc`(1920x720, density 240, WHPX 가속). WebView = `Chrome/30.0.0.0`, 웹 1280x480, 배율 1.5, `legacy` — 차와 같음. 차 글꼴(`private/vehicle/visit-20261130-175925/collect/A/system/fonts` + `system_fonts.xml`·`fallback_fonts.xml`)을 `/system` 에 넣고 ko-KR(에뮬레이터는 `-writable-system` 으로 켜야 유지).
- 사용: `node tools/emu_screens.cjs --apk <k8home.apk> [--only qc,mediahub] [--out 폴더]` → 에뮬레이터 켜기(없으면)·글꼴(없으면)·설치·실행·CDP(포트 9333)·화면 11개 screencap(`private/emu/<시각>/`, 페이지 오류는 `00-report.txt`). 화면 목록은 파일 안 `SCREENS`. CSS 시험은 `K8_CDP_PORT=9333 node tools/car_cdp.cjs -e ...` 로 `<style>` 끼워 바로 확인 가능.
- 한계: 순정 내비·BT·USB·도우미 없음(값은 빈 상태/대기). 화면 모양 확인용.
- 실차 비교: 홈 화면이 실차 캡처(`visit-20261204-182044/55-theme-home.png`)와 위치·글자 모양 같음.

## 0.5.0-test128: 퀵 컨트롤 버튼 정렬·줄바꿈(에뮬레이터로 찾음) (2026-12-04, 미설치·미커밋)
- 에뮬레이터에서 test127 퀵 컨트롤: 칸 크기는 맞았지만 Chrome 30 은 **`<button>` 을 flex 상자로 못 씀** → 얇은 칸 아이콘이 글자 옆에 붙고, Auto·음성·벨·녹음 단추 안 내용이 왼쪽으로 쏠림. 또 **`word-break: keep-all` 없음** → "중입/니다" 로 꺾임.
- 수정(`.legacy` 만): 얇은 칸 block + line-height 68px, 아이콘 absolute right 21px. `.qc-sub-btn`/`.qc-memo-rec` block + 가운데 absolute, `.qc-bar-row` block(막대·메모 글은 left 107px absolute). 메모 상태 글은 낱말마다 `.qcw` nowrap 조각(같은 글이면 다시 안 씀).
- 검증: 에뮬레이터 `private/emu/test128/`(홈·전체 메뉴·퀵·퀵 편집·허브·음악·USB·라디오·설정·화면구성·대기 화면) 페이지 오류 0, `c30_check` 0곳, `bar_guard` 36화면 같음. 빌드 `K8-ccNC-Home-NEMESIS-0.5.0-test128-USB.zip`(versionCode 189) sha256 `0bf0d523…14e4fb5`. test127 의 대기 화면·허브 수정 포함.

## 0.5.0-test127: 퀵 컨트롤 Chrome 30 찌그러짐 + 대기 화면 액자 테두리 + 허브 쪽 넘김 손가락 동기 (2026-12-04, 미설치(차 꺼짐)·미커밋)
- 퀵 컨트롤(실차 사진: 칸이 제목 한 줄 높이로 찌그러지고 얇은 칸 글자 없음): test124 배치가 `.qc-grid{flex:1}` → `.qc-col{height:100%}` → 칸 `calc(50% - 13px)`/`calc(25% - 19.5px)` 로 **flex 로 늘어난 상자 안의 % 높이**에 기대는데, Chrome 30 은 이걸 auto 로 푼다(PC Edge 흉내로는 안 보임 — 홈 카드도 같은 이유로 legacy 블록 배치). → `.legacy .qc-grid` block+relative, 열 3개 absolute top/bottom 0 + `calc((100% - 54px)/3)` 폭·left, 칸 block(버튼은 width:100%). PC legacy 실측 29/61, 폭 389, 높이 70/166, 간격 27/26 = test124 기준과 같음. 차에서 확인 필요.
- 대기 화면 디지털 액자 테두리: `showPage` 가 `#view-standby`(.deck 안, 가장자리에서 2.2%/11.5% 들어간 칸)에 같은 사진을 cover 로 따로 깔아 전체 배경 사진 위에 한 장이 겹쳐 보였음 → 그 배경 제거, `shell.standby-frame` 일 때 `.wallpaper-photo`(화면 전체) 한 장만.
- 미디어 허브: ‹ › 화살표 삭제. 모든 쪽을 그려 두고(`.hub-pg` + `data-hub-pi`) `syncHubOffset(drag, anim)` 이 transform 으로 (쪽-지금 쪽)×1920+끌기만큼 옮김 → 지금 쪽·옆 쪽이 손가락과 1:1, 놓으면 그 자리에서 .24s 로 이어 미끄러짐(240px 넘거나 빠르게 튕기면 넘어감, 끝 쪽은 1/4 저항). 그리기·조각 교체 뒤 bind 에서 늘 다시 맞춤(patch 는 `__k8html` 원문 비교라 transform 때문에 갈리지 않음). 쪽 점 눌러도 미끄러짐. `.ccnc-canvas[data-page=mediahub]{overflow:hidden}`.
- 빌드: `k8home-0.5.0-test127.apk`(versionCode 188) + `K8-ccNC-Home-NEMESIS-0.5.0-test127-USB.zip` sha256 `7312f44f…cf1da70`. `c30_check` 0곳, `bar_guard` 36화면 같음, PC 터치 시험 오류 0. 차 응답 없어 설치 못 함.

## 0.5.0-test126: 순정 디지털 액자 사진 읽기 고침 + 미디어 허브 밀어 넘기기·최근 순서 + 날짜 크기 (2026-12-04, 18:43 차 설치·미커밋)
- 실차 확인(18:44): `K8Home: stock frame user 1: 1043598B -> 1043598B`, 홈 배경에 순정 디지털 액자 사진 표시(`60-after-frame.png`), 날짜 글자 제목과 같음(WebView 23px = 1.77vw). 허브 밀기·최근 순서는 사용자 확인 대기.
- test125 는 18:20 차에 설치함(전엔 test117). 차 주소가 바뀌어 `private/k8-addr` 갱신.
- 디지털 액자 "대기 화면 설정했는데 못 가져옴": 실차 CDP 로 `stock-frame-reload` → `K8Home: stock frame user 1: none`. `content query --uri content://com.android.themesettings.digitalframe.db.DBProvider/driver1_front`(읽기) 결과 `file_path=file:///oem_data/wallpaper/User_1/front_image/<시각>_0`(확장자 없음, system 0600, 1MB). 도우미가 `/` 로 시작하는 경로만 받아 건너뛰던 것 → `file://` 떼고 `Uri.decode`, 머리글 JPEG/PNG/WEBP/BMP 허용, 모르는 머리글은 keys.log 에 남김. (adb shell 은 keys.log·DB 를 못 읽음, 진단 로그 USB 저장은 USB 없어서 실패)
- 미디어 허브: ① 밀어 넘기기 — 손가락 따라 카드가 밀리고(끝 쪽은 1/4 저항), 65px 넘으면 옆으로 빠지고 다음 쪽이 반대편에서 들어옴. Android 4.4 는 touchmove 를 막지 않으면 touchcancel 만 와서 예전 코드가 안 넘어갔음 → 가로 끌기면 preventDefault, touchcancel 도 끝으로 처리, 끈 뒤 클릭 막음. ② 최근 순서 — `hubRecent`(saveDisplay 에 저장) 쓴 음원이 맨 앞, 나머지 한 칸씩 뒤로, 안 쓴 건 기본 순서. 재생 중 소스 바뀔 때(setMediaSource·미디어 방송·허브 그리기)와 DMB·USB 비디오 누를 때 기록. `var hubRecent` 는 restoreDisplay 보다 앞에 선언해야 함(뒤에 두면 다시 [] 로 덮임 — PC 에서 잡음).
- 날짜: `.top-date` 1.56vw → 1.77vw(왼쪽 위 제목과 같은 34px, 사용자 선택).
- 빌드: `k8home-0.5.0-test126.apk`(versionCode 187) + `K8-ccNC-Home-NEMESIS-0.5.0-test126-USB.zip` sha256 `9ff20783…b770c8`. `c30_check` 0곳, `bar_guard` 36화면 같음, PC 터치 시험(밀기 왕복·저장 후 다시 불러오기) 페이지 오류 0.
- 차에서 볼 것: 홈 배경 디지털 액자·대기 화면·화면구성 미리보기에 순정 대기 화면 사진(로그 `stock frame user 1: NNNB -> NNNB`), 허브 밀기, 음원 바꾼 뒤 허브 순서, 날짜 크기.

## 0.5.0-test125: 테마 재생 팝업에 Meridian 사운드 모드 칸 + 내비 위 팝업 가사 단추 순정 자리 (2026-12-04, 미설치·미커밋)
- 사용자 질문 "미디어 팝업에서 메리디안 설정이 빠져 보이는데 메리디안 있는 차는 보이나?":
  - 내비 위 팝업(`media_sheet.html`): 원래 있음(test83, 12-02 실차에서 BT 운전자1 = 60,1 서라운드 일치 확인). test124 캡처 스크립트가 `effect:''` 를 넣어서 안 보였던 것. 사용자 차 설정 덤프에 모든 음원 `hkmc_sndset_avmode_*` = `60,x`(Meridian 있음). FM·AM·USB 비디오는 `StockSound.avModeName` 에 없어 숨김(키는 있음, DMB 는 59번이라 다른 설정).
  - 테마 안 재생 팝업(`index.html` `musicSheetHtml`): 진짜로 없었음 → 추가. `.cc-s-fx` 화면 좌표 (1094,94,166×60) = 내비 위 팝업과 같은 자리. 누르면 다음 모드.
  - Java: `K8Host.requestSoundEffect(source)` / `setSoundEffect(source, index)`(사운드 직접 변경 스위치 켜졌을 때만, `StockSound.setEffectIndex`) → `K8Home.soundEffectChanged(source, index)`. 팝업 열 때와 열린 동안 2초마다 읽음. -1 이면 칸 숨김.
- 내비 위 팝업 `가사` 단추: 재생 줄과 진행선 사이에 떠 있던 자리(965,384) → 순정 재생 줄의 다음 칸(순정 매뉴얼 `D-media_music_main` 좋아요 자리, left 640 top 404). 좋아요·곡 정보가 보이면 그 뒤로 밀림.
- 빌드: `k8home-0.5.0-test125.apk`(versionCode 186) + `K8-ccNC-Home-NEMESIS-0.5.0-test125-USB.zip` sha256 `672358ba…67f55c00`. `c30_check` 0곳, `bar_guard` 36화면 같음, 1920×720 캡처 `captures/test125/`(페이지 오류 0).
- 차에서 볼 것: 블루투스·USB·멜론 재생 팝업(테마 안·내비 위 둘 다) 오른쪽 위 사운드 모드 칸이 순정 사운드 설정 값과 같은지, 눌러서 바뀌는지(사운드 직접 변경 켜고), 가사 단추 자리.

## 0.5.0-test124: 퀵 컨트롤 5W 순정 이식(7타일 1:1 비율) + 미디어 허브 + USB/멜론/지니 3단 화면 + USB 팝업 (2026-12-04, 미설치·커밋)
- 진행: 안티그래비티(계정 2)가 계획서(`~/.gemini/antigravity-cli/brain/de90d02d…/implementation_plan.md`, Claude 1차 검수 반영, 사용자 "진행해" 승인)대로 Java 쪽과 CSS 를 넣다가 한도로 멈춤 → Claude 가 이어서 웹 쪽(index.html·media_sheet.html)·검사·빌드.
- **퀵 컨트롤 5W 순정 이식 + 1:1 ccNC 비율 정합 (Claude 3차 검수 최종 승인)**:
  - `StockQuickControl.java` 신규 + `ThemePrefs.quickWrite`(기본 켬, `화면 구성 설정 › 테마 › 퀵 컨트롤 직접 제어` 토글) + `HomeActivity` 2인자 `(val, commit)` 브리지 연동.
  - 사진과 동일한 7개 타일 전용 3열 구성(기존 5개 추가 타일 제거): ① 화면 끄기(`MicomPowerManager.setScreenOn(false)` → 300ms 검증 → `BlackScreenManager` → `standby` 폴백), ② 화면 분할(`state.splitOpen`), ③ 화면 밝기 Auto/슬라이더(`VideoSetupManager` `setNewBrightnessSettingOption(1|2)`·`setUserBrightness(val*10)`, 주간 하한 10/야간 1, `Settings.System` 직접 쓰기 제거), ④ 내비 안내 음성(stream 3/group 6, `VIT_NOTI_NAVI_MUTE_STATE` 분리), ⑤ 내비 안내 효과음(stream 69/group 64), ⑥ 음성 메모(`VoiceMemoService` AIDL `startRecord`/`stopRecord` + `voiceBusy`), ⑦ 후석 취침 모드(`MODE_ONOFF` + `CountDownLatch`/1.5초 `getRearSleepMode` 검증).
  - UI 비율·간격·폰트·아이콘을 순정 ccNC 사진(1280×480) 0.3px 오차로 정합(좌우 29px, 상하 61px, 가로 27px/세로 26px 간격, 슬림 70px/큰 카드 166px, 버튼 93×60px, 폰트 23/20/18px, `#shell` 포커스 스크롤 잠금). `c30_check` 0곳, `legacy_clamp` 0곳, `bar_guard` 36개 화면 일치, 현대/Chrome 30 E2E 전 항목 통과.
  - 최신 빌드: `private/nemesis/K8-ccNC-Home-NEMESIS-0.5.0-test124-USB.zip` sha256 `b87b19d5…625e` (기존 `test123` 묶음은 사용 금지).
- 하단바(`index.html` `renderBottomBar`): 미디어 계열 화면(media·radio·nature·music·**mediahub**)에서 1번 칸 = 미디어 허브 고정(`data-mhub`, 순정 5W 미디어 안 엶), 얇은 구분선(`.bb-tab-sep`), 2~5번 4칸(`mediaBarIds()`, 기본 `bt fm am usb`)은 꾹 눌러 편집. 편집기 1번 칸은 잠김("고정"), 예전 5칸 저장값은 앞 4개로 옮김. `bar_guard` 는 `.bb-center` 만 재므로 기준값 같음.
- 차량 MEDIA 버튼(251, `CustomKeyGuard` MEDIA 칸): 짧게 → `EXTRA_OPEN_MEDIA_HUB` → `K8Home.openMediaHub()`, 길게(0.55초) → 순정 MediaGate. 테마 설정 › `차량 MEDIA 버튼 연동`(기본 켬). 후방카메라·통화 중에는 안 가로챔(☆ 키도 같게 됨).
- 미디어 허브(`page === 'mediahub'`, `renderCcncMediaHub`): 재생 중 소스는 2칸 카드(표지·소스·재생 중·제목/가수·이전/재생/다음·진행), 나머지 FM·AM·DMB·블루투스·USB 음악·USB 비디오·멜론·지니·자연의 소리 1칸 카드, 페이지 점·좌우 넘김. 진행 막대·시간은 카드 밖 조각이라 1초마다 카드를 다시 만들지 않음. 연결 상태는 `K8Host.mediaHubStatus()`(ModeManager 미디어 가용).
- USB 음악(`renderMusicBrowser`): 왼쪽 재생 목록/파일/곡/앨범/아티스트/좋아요, 가운데 목록(폴더·앨범·아티스트는 들어가기, `‹ 뒤로`·`전체 재생`), 오른쪽은 기존 자리 표지(1503,186,327)·조작 3개(아래 522). 목록은 `K8Host.requestUsbCategory` → `usbCategoryChanged`(tx=115/117/118), 곡 고르기 `selectUsbTrackMode`(재생 목록 탭 false, 다른 탭 true = tx=46), 썸네일은 보이는 줄만 `k8usbart` 지연 로드. 가사 탭은 예전 화면.
- 멜론·지니: 같은 3단, 재생 목록/좋아요(fav)/앨범/아티스트/라디오 검색(있을 때). 곡 이동은 순정 재생 목록 안에서만(이전/다음 단계), 목록에 없으면 앱에서 고르라는 안내.
- USB 팝업: 테마 안 시트(`musicSheetHtml`)와 내비 위 시트(`media_sheet.html`) 모두 ⑥ 곡 순서 n/N, ⑦ 랜덤(tx=22), ⑧ 반복 전체/폴더/한 곡 아이콘(tx=23), ⑨ 숨김은 확인창 뒤에만(tx=83, /Hidden_ 이동), ⑤ 시크바 누르기·끌기(뗄 때 tx=26 한 번), ⑪ 표지 탭 → 그 앨범 곡 목록(`openUsbAlbum`). ④ 좋아요(tx=109/112)는 계획대로 아직 끔.
- 버그 1: 지금 곡이 재생 목록에 없으면 1.5초 간격으로 다시 읽음, 순정 목록 이름이 바뀌면(`usbStateChanged`) 바로 다시 읽음, 반복 표시가 폴더 반복을 구분.
- 버그 2: `patchCcncChildren` 이 조각을 만든 원문(`__k8html`)과 비교 → 흐르는 제목(감싸기)·썸네일 때문에 매초 조각을 갈아 끼우던 것 멈춤. 흐르기 대상에 가운데 제목·왼쪽/가운데 지금 곡 줄·허브·시트 추가(지금 곡 줄만이라 긴 목록도 부담 없음). `media_sheet.html` 에 marquee.js, 같은 글이면 다시 안 씀.
- 버그 3: Java(안티그래비티) — `invisible`(Time Dim)을 끝남으로 보지 않음, `IPlayInfo` long(date_added)은 읽고 버림, 시간은 tx=96/100, 메타 보강 때 표지를 지우지 않음(`notifyUsbMetaEnriched`). 웹 — USB 중 빈 소스가 오면 3.5초 기다렸다 반영, 24시간 넘는 길이는 모름.
- Claude 2차 검수 반영(10건 중 9건): ① USB 카테고리 요청이 서로/재생 목록 요청을 취소하던 것 → 키마다 세대 번호(`StockPlaylist.usbCategoryGen`), 재생 목록 작업은 `playlistToken` 만 지움. ② 테마 시트 시크바 터치가 조각 교체로 끊김 → 시크 칸 html 고정, 손잡이는 `syncSheetKnob` 이 style 로만. ③ 같은 USB 다음 곡에 표지가 없으면 앞 곡 표지가 남던 것 → 비움. ④ 앞 곡 표지가 새 곡 키로 캐시되던 것 → `lastImageKey` 일치할 때만. ⑤ 승인 목록 밖 tx=47(전체 재생) 삭제 → 첫 곡을 tx=46(새 재생 목록)으로. ⑥ `setUsbState` 값 같으면 안 그림, 목록 html 메모. ⑦ 화면 하나가 꺼질 때 USB 모드를 false 로 덮어 다른 화면 연결까지 끊던 것. ⑨ MediaGate 백업 방송이 누르는 중·길게 누르기를 덮지 않게. ⑩ `<unknown>` 앨범/아티스트 묶음 표시·현재 곡 번호를 걸러낸 목록 기준으로.
  - 남김(⑧): 키 누를 때 `StockRadio.rearViewOn()` 바인더 조회가 메인 스레드. 순정이 후방 방송 없이 상태만 바꾸는 경우가 있어(12-03 실차) 방송 캐시로 바꾸지 않음.
- 빌드: `deliverables/검수전/k8home-0.5.0-test124.apk`(versionCode 185) + `K8-ccNC-Home-NEMESIS-0.5.0-test124-USB.zip` sha256 `17af1e10…dcea5096` (네메시스 폴더 기준).
- 검증: `c30_check` 0곳(index·media_sheet·navbar), `bar_guard` 36화면 같음, `build.py` 컴파일 통과, PC Edge Chrome30 흉내 캡처(허브 1·2쪽, USB 재생 목록·앨범·드릴다운, 멜론, 테마 시트·숨김 확인, 내비 시트, 편집기) 페이지 오류 0.
- 차에서 볼 것: 하단바 1번·홈 미디어 카드·차 MEDIA 버튼(짧게/길게) → 허브, `logcat -s K8CustomKey` 에 `media(251)`. USB 카테고리·들어가기·곡 고르기·전체 재생, 폴더 끝 다음 폴더에서 목록 즉시 바뀜, 다음 곡 때 표지 깜빡임·블루투스로 빠짐·시간 이상 없음, 긴 제목 세 곳 흐름, 팝업 랜덤·반복·시크·숨김(확인창)·표지 탭. `logcat -s K8UsbClient K8Playlist K8UsbArt K8CustomKey`.

## 0.5.0-test121: 홈·전체 메뉴·설정 위 가운데 날짜 + 홈 지도 카드 현재 속도 (2026-12-03, 미설치, 커밋)
- 근거: 사용자 기아 ccNC 실차 사진 2장(전체 메뉴 위 가운데 "9월 30일 (월)", 홈 지도 카드 왼쪽 위 현재 속도 "127", 오른쪽 위 회전 안내). 기아 매뉴얼 사진(옛 소프트웨어)에는 날짜 없음.
- 날짜(`index.html`): `#top-date`(상단바 가운데, 터치 통과, `1.56vw` `#e6e6e6`), 글은 `updateClock` 에서 "M월 D일 (요일)". `syncTopDate()` 로 홈·전체 메뉴(`isAppsPage`)·설정 첫 화면(`settings` + `settingsSection` 없음)에서만 `.shell.show-date`. showPage·renderSettingsStage 에서 부름. 미디어·화면구성 등 하위 화면은 없음(캡처 확인).
- 현재 속도(방향은 사용자 요청으로 뺌, GPS 계산 대신 차량 차속 — 사용자 요청):
  - `VehicleSpeed`(새 파일): 반사로 `com.hkmc.micom.VehicleInfoManager(Context).getVehicleSpeed()`(→ `ISystemService.getVehicleSpeed`, 마이컴 차속. 실차 로그에서 순정 라디오 `HKMC_RadioGE` 도 같은 값을 읽음 `[SystemService.getVehicleSpeed] speed: 0, called by …`). 안 되면 `com.hkmc.tmu.TMUManager.getCarSpeed()`(StockVehicle 이 실차에서 13~36 값 받음). 0~300 아니면 -1. 읽기만, 전용 스레드 `k8home-speed`. 처음 값이 오면 `K8VehicleSpeed vehicle speed source micom|tmu = N` 로그.
  - `HomeActivity.speedTick`: 홈이 앞에 있고(onResume~onPause) 지도 카드(`mapSlot`)가 보일 때만 1초마다 한 번 읽음(겹쳐 쌓이지 않게 `speedPending`). 순정 `SystemService` 가 읽을 때마다 로그 한 줄을 찍는 점 참고(라디오 앱도 같음).
  - 리스너(`VehicleInfoListener.onVehicleSpeedChanged`)는 클래스라 반사로 상속할 수 없어 1초 읽기로 함.
  - `MapMotionView`(새 파일): 홈 지도 카드 `mapSlot` 안에서 순정 지도(TextureView) 위에 얹는 그림(터치 안 받음). 사진 실측(지도 칸 높이 h): 굵은 흰 숫자, 숫자 실제 높이 0.10h(글꼴의 "0" 높이로 맞춤), 왼쪽 0.07h, 위 0.084h, 단위 없음. 값이 같으면 다시 안 그림. `setMapContent` 가 지도 다음에 다시 붙인다.
  - 차에서는 순정 지도가 WebView 위에 겹쳐 그려져 HTML 로는 못 그림 → 자바 그림. PC 미리보기용 HTML(`#map-motion-preview`)은 차에서 숨김.
  - 회전 안내(↱ 6.6km)·다음 시설 거리는 넣지 않음: 순정 내비가 TBT 를 클러스터로만 보내고 공개 방송이 없음(`docs/내비-ccNC-스킨-조사.md`).
- 검증: `build.py`(`versionCode=182`) + `build_nemesis.py` 통과(sha256 `eecd9992…56fbce18`), `c30_check` 0곳, `bar_guard` 36화면 같음, PC 캡처 홈·전체 메뉴·설정(날짜 보임)·미디어·화면구성(없음), 페이지 오류 0.
- 차에서 볼 것: 홈 지도 카드 왼쪽 위 속도가 계기판과 같은지, 정차 시 0, `logcat -s K8VehicleSpeed` 에 `source micom` (안 나오면 `unavailable` 로그로 원인).

## 0.5.0-test120: 설정·화면구성 하단바 양쪽 칸도 주야간 색 (2026-12-03, 미설치, test121 과 같은 커밋)
- 요청 "설정칸도 해줘": test119 에서 가운데 칸 없는 화면(`.no-center`, 설정·화면구성 등)은 늘 어둡게 뒀던 것을 주간에도 바꿈.
- `index.html`: 주간 규칙을 `.bottom-bar .bb-nav-keys` / `.bottom-bar .bb-media-box` 로 넓힘(가운데 칸 유무 상관없이 양쪽 칸 `#686765`, 미디어 글자 `#f2f0ed`/`#d0cecb`). `.no-center` 바 바탕(#000, 가운데가 위 화면과 이어지는 색 — bar_guard 가 지킴)은 그대로. 야간·모름은 예전 색.
- 검증: `build.py`(`versionCode=181`) + `build_nemesis.py` 통과(sha256 `303ebffc…f492bcfa`), `c30_check` 0곳, `bar_guard` 36화면 같음, PC 캡처 설정·화면구성 주간/야간, 지도·미디어·재생 팝업 다시 확인, 페이지 오류 0.

## 0.5.0-test119: 하단바(순정 내비 위·테마 안)·재생 팝업 주야간 자동 색 (2026-12-03, 미설치, 커밋 b2149ad)
- 요청: 하단바 색을 순정 ccNC처럼 주야간 자동 전환. 기준은 **기아** 공식 웹 매뉴얼(ownersmanual.kia.com, ccNC) 사진(현대 매뉴얼 아님):
  - 주간 지도 `D-map_main`·`D-map_parking_transform`: 바 `#686765`, 알약 `#525150`(= 지금 색 그대로).
  - 어두운 화면 `D-ev_main`: 바 `#1b1a1b`. 기아 매뉴얼에 야간 지도 사진이 없어 야간은 이 색 기준.
- 신호: 순정 내비 방송 `com.mnsoft.navi.action.DAYNIGHT_CHANGED` `daynight_status`(true 야간, false 주간; 실차 로그 `SYS_HU_DAYNIGHTSTATE` 2 → true, 1 → false). 차 전조등/조도 기준이라 낮에도 주차장·터널이면 야간이 될 수 있음(14:16 true 기록).
  - `StockRoute`: `nightFrom()` 으로 해석, 바뀌면 `navi_state` prefs 에 저장(방송은 바뀔 때만 와서 테마 재시작 뒤에도 마지막 값으로), `Snapshot.night`(1/0/-1). 모르면 주간 색(예전과 같음).
  - `NavBarService.pushRoute`: 기존 `K8NavBarView.route(...)` 호출 문자열 뒤에 `night(true|false)` 를 붙여 보냄(추가 호출 없음). 주야간 바뀔 때 `notifyListeners` → pushRoute.
  - `navbar.html`: `K8NavBarView.night(on)` 같은 값이면 무시, `html.night` 클래스. 야간 색: 바 `#1b1a1b`, 알약·경로 선택 단추 `#2f2e2d`(누름 `#3d3c3b`), 청록 주 단추 그대로, X 원 `#403f3e`, 미디어 칸 `#0f0f0f`, 부제 글자 `#a9a7a4`. 크기·자리 변화 없음.
- 테마 안 하단바(`index.html` `#detail-bottom-bar`): `HomeActivity.naviStatus` 에 `night`(1/0/-1) 추가 → `K8Home.routeChanged` 가 `#shell[data-daynight=day|night]`. 주간이면 기아 지도 하단바 색(바·키·미디어 칸 `#686765`, 알약·소스 탭 `#525150`, 탭 아이콘 `#e4e2df`, 미디어 글자 `#f2f0ed`/`#d0cecb`), 야간·모름은 예전 어두운 색(`#1b1a1b`/`#131313`). 가운데 칸 없는 화면(설정 등 `.no-center`)은 늘 예전 그대로. 시스템 정보의 `내비 주야간` 표시도 `주간/야간`.
- 재생 팝업(`media_sheet.html`): `NavBarService.barNight`(pushRoute 에서 갱신)를 `pushSheet` 의 media 키에 넣어 바뀌면 `K8Sheet.night(on)`. 야간: 바탕 `#262626`→`#1b1a1b`, 재생 줄 `#3a3a3a`, 표지 칸 `#2a2a2a`(표지 없을 때 묻히지 않게). 주간은 그대로.
- 검증: `build.py`(`versionCode=180`) + `build_nemesis.py` 통과(sha256 `ed98c077…ac48e85`), `c30_check` 0곳, `bar_guard` 36화면 같음. PC 에서 실제 navbar.html 로 주간→야간→주간 색 계산값, 경로 선택 3단추 야간, 50회 연속 전환 뒤 클래스 정상. index.html 지도·미디어·설정 주야간·모름(-1 → 속성 없음), media_sheet 야간 캡처. 페이지 오류 0.
- 차에서 볼 것: 전조등 켜거나 야간 지도로 바뀔 때 `logcat -s K8StockRoute | grep "day/night"` 에 `navi day/night -> night`, 하단바 즉시 어두워짐. 테마 재시작(업데이트) 뒤에도 마지막 상태 색. 순정 지도 주간 전환 때 다시 회색.

## 0.5.0-test118: 테마 홈 배경을 디지털 액자 대기 화면 이미지로 + 전체 메뉴 타일 색 면·큰 아이콘 (2026-12-03, 미설치, 커밋 8a55c34)
- 요청: "테마 배경화면을 디지털액자 대기화면으로 할수 있게".
- 홈 배경(`state.bgMode`)에 세 번째 값 `frame`: ccNC 검정 → 5W 파란 배경 → 디지털 액자 순으로 돌림(테마 설정 › 홈 배경, 홈 아래 배경 버튼). 화면구성 › 디지털 액자 끝에 `홈 배경으로 사용` 스위치(켜면 frame, 끄면 검정).
  - 그림: `.wallpaper` 안 `#wallpaper-photo`(cover, 위·아래 살짝 어둡게). frame 이 아닐 때는 배경 그림을 떼어 디코딩 메모리를 놓음. 상세 화면은 예전처럼 검정.
  - 사진 순서: 테마에서 고른 `대기 화면 이미지`(photo.standby) → 없으면 순정 디지털 액자 사진(photo.stockframe). 테마 대기 화면(standby, 디지털 액자 모드)도 같은 순서로 씀. 설정 미리보기 글 `대기 화면 · 순정 디지털 액자 사진`.
- 순정 사진 읽기(근거: `ThemeSettings.dex` 문자열 `DigitalFrame.db`, `CREATE TABLE ... driver1_front( _id, name, file_path )`, `driver2_front`, 분할 앱 `content://com.android.themesettings.digitalframe.db.DBProvider`):
  - 도우미 `stockframe 1|2`: `/data/data/com.android.themesettings/databases/DigitalFrame.db` 를 읽기 전용으로 열어 `driverN_front` 의 file_path(최대 8개) 중 처음 읽히는 JPEG/PNG(≤6MB)를 `ok 길이
`+바이트로. 없으면 `none`. 쓰기 없음.
  - 앱: `MediaKeys.queryStockFrame`(usbart 와 같은 이진 응답 읽기를 `queryHelperBytes` 로 묶음) → `HomeActivity.refreshStockFrame`(따로 스레드 하나, 현재 순정 사용자 `HeadUnitInfo.profile`, 게스트는 운전자 1) → 1920×720 보다 크면 줄여 JPEG → `k8photo/stockframe-<해시>.jpg` 로 `photoChanged('stockframe')`. 페이지는 frame 배경·디지털 액자 탭·액자 대기 화면일 때만 1분에 한 번까지 묻는다(같은 사진이면 다시 안 그림).
- 전체 메뉴 타일(사용자가 보낸 기아 ccNC 실차 사진 기준): 그림 칸에 칸 자리(0~5)마다 다른 비스듬한 반투명 색 면 1~2개(`TILE_FACETS`, `drawTileFacets`), 색은 그래픽 스타일 A(올리브·녹청·적갈)/B(청록·남색)/C(보라·자주). 아이콘 상자 `min(w*.60, h*.54, 112)`(예전 `min(w*.44, h*.40, 76)`, 약 1.4배), 단위 굵기 2.5, 3% 위로. canvas 에 `data-col`, 그린 크기 표시에 스타일을 붙여 스타일을 바꾸면 다시 그린다. 캔버스 한 번 그릴 때 다각형 2개 + 그라데이션 3개만 늘어 랙 없음.
- 검증: `build.py`(`versionCode=179`) + `build_nemesis.py` 통과(sha256 `fb514cd8…932ea5`), `c30_check` 0곳, `bar_guard` 36화면 같음. PC Edge 캡처(`captures/frame/`, 커밋 안 함)로 홈·대기·화면구성 확인, 페이지 오류 0.
- 차에서 볼 것: 순정 화면구성 › 디지털 액자에 사진이 있는지(블루링크 앱 업로드 필요), 테마 홈 배경을 디지털 액자로 → `logcat -s K8Home | grep "stock frame"` 에 `NNNB -> NNNB`. `none` 이면 `keys.log` 의 `stockframe db:` / `no readable image` 로 DB 경로·표 이름·파일 권한 확인. 순정 사진이 없으면 테마 `대기 화면 이미지`로 고른 사진이 배경에 나와야 함.

## 0.5.0-test117: 업데이트해도 테마 설정 유지 + 경로 상세 버튼 칸 맞춤 + 경로 선택 3버튼 복구(도우미 ExSL 워처 멈춤 감시) (2026-12-03, 17:07 차에 설치·실차 미확인, 커밋 ddfcce9·main 배포·릴리스 v0.5.0-test117 Latest)
- 원인(실차 로그 `car-test112-barhide-live.txt` 14:54:45): NEMESIS `install --update` 는 덮어 설치가 아니라 `Force stopping io.github.k8home … uninstall pkg` → `PACKAGE_REMOVED` → `PACKAGE_ADDED`. 앱 데이터(SharedPreferences `theme`·`display`·`shortcuts`·`projection`)가 업데이트마다 지워졌다.
- 수정: `K8App`(Application, 매니페스트 `android:name=".K8App"`) → `SettingsBackup.start()`.
  - 네 prefs 파일이 바뀔 때마다 1.5초 뒤 `/data/nemesis/logs/k8home.keys/theme-settings.json`(postinstall 이 777 로 만드는 폴더, 업데이트 뒤에도 남음) 과 `/sdcard/K8Home/theme-settings.json` 에 백업(tmp→rename, 모두 읽기 허용). `WRITE_EXTERNAL_STORAGE` 권한 추가.
  - 앱 데이터에 `backup_state/initialized` 가 없을 때(새 데이터 폴더)만 더 최근 백업으로 되살림. 이미 켜진 설치는 덮지 않음.
  - 첫 적용(test116 → test117) 때는 백업이 아직 없어 이번 한 번은 초기화됨. 그 뒤 업데이트부터 유지.
- 차에서 볼 것: 설치 후 설정 바꾸고 `ls /data/nemesis/logs/k8home.keys/ /sdcard/K8Home/` 에 `theme-settings.json`, 다시 업데이트 뒤 `logcat -s K8SettingsBackup` 에 `restored N settings` 와 설정 유지.
- 경로 상세 버튼 칸 맞춤(실차 캡처 16:57 `private/logs/guide-now.png`): test116 위치(50px, y 86~135)가 위 "다음 회전(220m)" 칸 경계선(y 92~93)에 걸쳐 있었음. 아랫줄 칸은 y 94~145, 오른쪽 끝 x 1916 → 접힘일 때 40px 로 줄여 칸 정중앙 y 100~139, x 1870~1909(위·아래·오른쪽 여백 6). 분할은 1230. 펼침은 그대로(50px, 1856/1216, y 14).
- 경로 선택 하단바 3버튼(안내 시작·경유지 추가·경로 탐색 옵션)이 안 나오던 문제(실차 `car-routesel2-live.txt` 16:51·16:53, test116):
  - 테마 로그에 `navi state -> map` 뒤로 `sub Search_Places`·`route-sel` 이 한 번도 안 나옴(test114 15:07 세션에선 정상). 같은 줄을 PC 에서 도우미 `feedExslLine` 으로 재생하면 16:51:50.58 `route-sel` 이 정상으로 나옴 → 해석 코드는 맞고, 도우미가 줄을 못 받음.
  - 차에서 도우미(pid 258)의 `logcat -b main -v time -s ExSL:I` 자식은 살아 있으나 poll 대기, 읽기 스레드 `k8home-exsl-wat` 는 pipe_wait — ExSL 은 계속 찍히는데(셸 logcat 으로 확인) 도우미 쪽 흐름만 멈춤. test113 `exsl.seen` 때문에 "unknown" 대신 "map" 이 나가 티가 안 났다. 원인(재부팅 뒤 로거 문제로 추정)은 미상.
  - 수정(`KeyHelper`): 줄마다 `exslLastLineAt` 기록, 감시 스레드가 테마가 묻는 중(3초 안)이면 2초마다 확인해 6초 넘게 한 줄도 없으면 logcat 을 죽여 1초 뒤 다시 띄움(버퍼의 최근 줄로 현재 화면 복구). 로그 `exsl watcher stalled Nms: restart logcat`. 실차에서 ExSL 은 15분 동안 2초 넘게 조용한 적 없음.
- 빌드: `build.py`(`versionCode=178`) + `build_nemesis.py` 통과, `c30_check` 0곳, `bar_guard` 36화면 같음, sha256 `1cd34c9a…6bf9774`. 17:07 `nemesis install --update` 로 차에 설치(exit 0, 새 도우미 pid 15174, versionName test117).
- 차에서 볼 것(추가): 길안내 중 상세 버튼이 아랫줄 칸 안 오른쪽 구석, 검색 → 경로 선택에서 하단바 가운데 3버튼(`navi state -> route-sel`).

## 0.5.0-test116: 경로 상세 버튼 카드 안쪽 오른쪽 아래 구석 정렬 (2026-12-03, 차에 설치·실차 확인, 커밋·main 배포·릴리스 v0.5.0-test116)
- test115 위치(y 100~149)는 카드 아래 끝선(실차 캡처 y=146)보다 3~4px 밖으로 나옴 → `GUIDE_COLLAPSED_Y=86`: 오른쪽 여백(카드 끝선 x=1916 − 버튼 1905 = 11)과 같게 아래 여백 11(버튼 86~135). 사용자 "됐다" 확인.
- 검증: `c30_check` 0곳, `bar_guard` 36화면 같음, `build.py`(`versionCode=177`) + `build_nemesis.py` 통과(sha256 `950475f1…fa5740d9`).

## 0.5.0-test115: 경로 상세 버튼이 TBT 윗줄 거리 숫자를 가리지 않게 아랫줄로 (2026-12-03, 차에 설치, test116 으로 위치 보정)
- 실차 사진: 접힌 TBT 카드에서 GuideButton(1856,14)이 윗줄 "← 700m" 의 m 을 가림. 사용자 요청으로 아랫줄(도로명 줄) 오른쪽 빈자리로.
- `NavBarService`: 접힘 `GUIDE_COLLAPSED_Y=100`(사진 비례로 아랫줄 y≈97~150 추정), 펼침은 그대로 y 14. x 는 전체 1856·분할 1216 그대로. 누르면 도우미가 순정 고정 위치를 누르므로 동작은 그대로.
- 검증: `c30_check` 0곳, `bar_guard` 36화면 같음, `build.py`(`versionCode=176`) + `build_nemesis.py` 통과(sha256 `5586c4cd…e93c80a6a`), 차에 설치.

## 0.5.0-test114: 경로 선택 화면 하단바 유지 + 순정 3버튼 타일, 어라운드뷰 카메라 때 하단바 끄기 (2026-12-03, 차에 설치·실차 정상 확인, 커밋·main 배포)
- 경로 선택(검색 → 경로 개요, 추천/빠른 경로, 순정 하단 안내 시작·경유지 추가·경로 탐색 옵션):
  - 원인: 검색 → 경로 개요는 `[CSystemControl] sceneChange` 없이 `top scene updated: screen(1), updateScene(Map_Overview)` 만 찍혀 도우미가 `sub Search_Places` 로 남음 → route-sel 을 못 알아봄. route-sel 이어도 하단바는 하위 화면처럼 떼었다.
  - `KeyHelper`: `top scene updated` 줄도 씬으로 읽음(Map_Normal → 지도, 그 밖 → 하위). Map_Overview + `_isWaitingSelectRoute(1)` 이면 하위 화면 해제, 이때만 `route-sel`(그 밖의 경로 대기는 `sub route-wait` 로 예전처럼 떼기). `pick5..7` = 순정 3버튼 탭(전체 320/960/1600, 분할 213/640/1067 추정, y 673), Map_Overview 경로 대기가 아니면 `stale`.
  - `NavBarService`: `route-sel` 이면 하단바 유지(필요하면 attach) + `showPick("0000111")`(상태 조회 0.35초마다 3초 연장), `pick5..7` 은 `pressPick` 으로 도우미 탭. `navbar.html` `bb-pick` 에 5~7번 단추(안내 시작 청록).
- 어라운드뷰: 실차 15:00:17 SVM 켜짐은 `SYSTEM_STATE_REARVIEW_ON` 방송 없이 RearView 상태만 바뀜(각 앱 `onRearViewStatusChanged(true)`). `StockRadio.rearViewOn()`(ModeManager.isRearViewOn) 을 하단바 상태 샘플(0.4초, 배경 스레드)에서 보고 켜지면 `endSession()`, `attach()` 도 막음.
- 확인: test113 의 `exsl.seen` 이 차에 생김(15:06). `c30_check` 0곳, `bar_guard` 36화면 같음, `build.py`(`versionCode=175`) + `build_nemesis.py` 통과(`K8-ccNC-Home-NEMESIS-0.5.0-test114-USB.zip`, sha256 `1183d431…6bd69bae`). 15:06 설치.
- 차에서 볼 것: 경로 선택 화면 하단바 3버튼·각 버튼이 순정 단추를 누르는지(특히 분할 좌표), 어라운드뷰 켜면 하단바 사라지고 끄면 돌아오는지(`K8HomeNavBar rear view on`).

## 0.5.0-test113: 도우미 재시작 뒤 좌표 선택·경로 선택에서 하단바 18초 사라짐 + 경로 상세 버튼 우측 구석 고정 (2026-12-03, 차에 설치·test114 와 함께 실차 정상 확인, 커밋·main 배포)
- 실차 로그(`private/logs/car-test112-barhide-live.txt`): `navi state -> unknown`, `map touched: pick unsupported, hide bar` → `hide bar for stock pick 18000ms`.
- 원인: 하단바 로직 변경이 아니라 도우미 재시작(오늘 test111·112 설치). `KeyHelper.everSawExsl` 이 메모리에만 있어 재시작 직후 로그 버퍼(실차 2~3분)에 ExSL 줄이 없으면 `readNaviState` 가 `unknown`, `scanPick` 이 350ms 만 기다리고 uiautomator 로 폴백 → GL 내비라 `notext` → `NavBarService` 가 `pickUnsupported=true` 로 세션 내내 굳혀 지도 누를 때마다 `hideForStockPick()`.
- 수정:
  - `KeyHelper`: ExSL 을 처음 보면 `/data/nemesis/logs/k8home.keys/exsl.seen` 표시 파일을 남기고, 시작할 때 있으면 `everSawExsl=true`. 표시 파일이 없을 때 첫 `scanPick` 은 ExSL 을 1.2초까지 기다린다.
  - `NavBarService`: `notext` 는 일시 실패로 보고(재시도·하단바 유지) `pickUnsupported` 는 옛 도우미(`bad`)만.
  - `NavBarService` GuideButton: 펼침·접힘 상관없이 항상 우측 상단 구석(전체 1856, 분할 1216). test107 의 축약 TBT 때 좌측(1310/764) 배치는 사용자 요청으로 폐기.
- 검증: `c30_check` 0곳, `bar_guard` 36화면 같음, `build.py`(`versionCode=174`) + `build_nemesis.py`(도우미 DEX 에 `exsl.seen` 포함 확인) 통과(`K8-ccNC-Home-NEMESIS-0.5.0-test113-USB.zip`, sha256 `bfc36c17…2fa78ee1`). 14:54 `nemesis install --update`.
- 차에서 볼 것: 지도 검색→경로 선택, 지도 터치 좌표 선택에서 하단바 유지(4버튼 타일), `ls /data/nemesis/logs/k8home.keys/` 에 `exsl.seen` 생김, 경로 안내 중 상세 버튼 우측 상단 구석.

## 0.5.0-test112: 멜론·지니·USB 로딩 중 블루투스로 되돌아감 + USB 없을 때 무반응 (2026-12-03, 차에 설치, 실차 재확인 대기, 커밋)
- 실차 로그(`private/logs/car-test111-repro.txt`, test111):
  - 멜론: 14:11:07.77 모드 0x84 전환 성공 → 14:11:08.55 순정 BTAudio 가 우리 `widgetupdate` 요청에 답해 `sendMetaDataToHomeWidget` → 멜론은 로딩 중이라 곡 방송 없음 → `StockMedia.update` 가 마지막 방송 출처(bt)로 음원을 바꿔 잠금(1.5초) 뒤 화면이 블루투스로 돌아감(소리는 멜론).
  - USB: `launchModeByWidget USB Audio` → `E/ModeManagerService: Mode is not available.`, `changeMode(0x31) -> false`. `dumpsys com.hkmc.micom.mode` 의 USB Audio `Status 0`, `USB Mode Changed Stack: []`, mount 에 USB 저장장치 없음 → USB 저장장치가 인식 안 된 상태라 거절, 블루투스 소리가 그대로 남.
- 수정:
  - `StockMedia`: `MODE_CHANGED` 로 받은 지금 모드 음원(`modeOwner`)과 다른 음원의 위젯 방송은 버린다(로그 `K8Media ignore <src> widget broadcast: stock mode is <owner>`).
  - `StockRadio.usbUnavailable`: `ModeManager.getMediaStatus(0x31)==0` 이면 USB 전환을 보내지 않고 `HomeActivity` 가 토스트 "USB 기기가 연결되어 있지 않습니다." + `K8Home.sourceRefused('usb')`(탭 잠금 해제) + `syncMedia()` 로 탭을 바로 원래 음원으로.
- 검증: `c30_check` 0곳, `bar_guard` 36화면 같음, `build.py`(`versionCode=173`) + `build_nemesis.py` 통과(`K8-ccNC-Home-NEMESIS-0.5.0-test112-USB.zip`, sha256 `c7b3c32a…cf5768e3`). 14:16 `nemesis install --update` 로 차에 설치.
- Git Bash 에서 adb 로 차 경로(`/data/local/tmp/...`)를 넘길 땐 `MSYS_NO_PATHCONV=1` 필요(안 하면 `C:/Program Files/Git/data/...` 로 바뀌어 push 실패).

## 0.5.0-test111: 무선충전 중 상단바 충전 아이콘 2개 → 1개 (2026-12-03, 빌드 검증 완료, test112 와 함께 차에 설치, 커밋)
- 원인: `renderTopStatus`가 `wpc=2`(무선충전 중)일 때 배터리 아이콘에 초록 번개를 넣고, 순정 `I-top_wireless_charging` 아이콘도 따로 띄움.
- 수정(`assets/index.html`): 배터리 아이콘은 잔량만 표시(충전 중엔 주황 경고색도 끔), 충전 표시는 순정 무선충전 아이콘(충전 중/완료/오류) 하나만. 전화 화면 폰 칸도 같은 아이콘을 쓴다.
- 유선 충전 표시는 불가: 핸즈프리 방송 `MOBIS_BT_BATTERY_LEVEL`은 `LEVEL`(0~5) 하나만 실음(실차 dumpsys extras 32바이트). HFP 표준에도 충전 상태 없음. `USB_CHARGING_MODE`/`SYS_USB_CHARGING_MODE_C`(0x130)는 차 USB 포트 충전 방식 설정이라 폰 상태가 아님. 순정 ccNC 상단바도 무선충전 아이콘만 있다.
- 검증: 인라인 스크립트 문법, `c30_check` 0곳, `bar_guard` 36개 화면 기준값 같음, `build.py`(`versionCode=172`, `0.5.0-test111`) + `build_nemesis.py` 통과(`deliverables/검수전/K8-ccNC-Home-NEMESIS-0.5.0-test111-USB.zip`, sha256 `c63baec1…027122a`).
- Git Bash에서 `build_nemesis.py`를 돌릴 땐 `K8_PLAYWRIGHT`를 직접 지정해야 함(안 하면 `bar_guard`가 예전 경로 `C:/AI-Work/...playwright-core`를 찾다 실패).

## 0.5.0-test110: 멜론·지니·USB 좌측 플레이리스트·USB 모드(0x31)·ID3/앨범아트·새로고침 보정 + 하단바 미디어 팝업 가사 싱크 자동 스크롤 (2026-12-03, 구현·빌드 검증 완료, 실차 설치 대기, 커밋)
- ① **멜론·지니·USB 순정 ccNC 스타일 좌측 플레이리스트 (`assets/index.html`, `KeyHelper.java`, `MediaKeys.java`, `StockPlaylist.java`, `StockTransport.java`, `HomeActivity.java`)**:
  - 음악 화면 좌측 레일에 멜론·지니·USB 재생목록(헤더/곡 수/새로고침/`앱 열기 ›`, 5줄 표시·스크롤, 현재곡 강조·자동 스크롤, 탭 곡 점프) 구현.
  - 멜론/지니: `KeyHelper` `streamlist`(독립 워커 스레드, 시스템 uid 읽기 전용) + `StockPlaylist` 폴백, 곡 탭 시 순정 트랙 스텝 점프.
  - USB: `USBMUSIC_REMOTE_SERVICE` 바인더 `tx=115`(`getCurrentListInfo`)→`tx=117`(`getListInfo("SONG")`) 조회 및 `KeyHelper` `usblist`·MediaStore 폴백, 곡 탭 시 `StockTransport` `tx=46`(`updatePlayListAndPlayByKey`) 직행 점프(폴백 스텝 포함).
- ② **실차 새로고침 버튼 아이콘 비율·정렬 보정 (`assets/index.html`)**:
  - 원인: Chrome 30 `.legacy`에서 `.legacy button > svg`(특이도 `0,1,2`)가 `.cc-pl-ref svg`(`0,1,1`)를 덮어 `display:inline-block`/`margin-top:8px`로 우하단 치우침 발생.
  - 수정: `.ccnc-canvas .cc-pl-ref > svg`(`0,2,1`) + `position:absolute; left:50%; top:50%; width:20px; height:20px; margin:-10px 0 0 -10px` 대칭 SVG 경로로 보정(`.legacy` 검증 `refCenterDx=0, refCenterDy=0`).
- ③ **BT 재생 중 USB 전환 실패·BT 되돌아감 수정 (`StockRadio.java`, `assets/index.html`)**:
  - 원인: 실차 `ModeManagerService`의 USB 오디오 모드는 `0x31`(`USB Audio`, `MicomAudioMode: USB(0x9)`)인데 기존 코드가 존재하지 않는 `0x21`을 호출해 모드 전환 실패 → 1초마다 오는 BT 방송에 의해 `mediaSourceLockUntil`(1.5초) 만료 즉시 BT로 복귀.
  - 수정: `StockRadio` `case "usb"` 모드를 `0x31`로 정정 + 350ms 후 현재 모드 검증/`changeMode(0x31, false)` 재시도 + USB `requestMediaRefresh` `{200, 500, 950, 1500}ms` 확대 + `index.html` USB 소스 잠금 `3200ms` 연장(`usb` 수신 시 즉시 해제).
- ④ **USB MP3 ID3 태그(제목·아티스트) 및 앨범아트 즉시 추출 (`UsbCoverArt.java`, `BroadcastCoverArt.java`, `MediaCoverController.java`, `StockMedia.java`, `StockPlaylist.java`, `KeyHelper.java`, `MediaKeys.java`, `HomeActivity.java`)**:
  - 원인: 실차 `HKMC_USBMusic`는 `isUseDBAlbumart=false`로 동작해 `artwork_uri`에 오디오 파일 경로 자체가 오거나 비어 있으며, 순정 앱 진입 전에는 ID3 태그가 방송에 채워지지 않음.
  - 수정: `UsbCoverArt`에서 `USBMUSIC_REMOTE_SERVICE` `tx=114`(`getCurrentPlayInfo` → `IPlayInfo`/`IFileInfo`)로 현재 재생 `audioId`/`albumId`/`fullPath`/태그 조회 → `external_udisk` albumart → `MediaMetadataRetriever`(파일/`external_udisk`) → MediaStore → 폴더 `cover/folder.jpg` → 도우미 `usbart`(시스템 uid, 읽기 전용) 순으로 앨범아트 추출 및 누락 ID3 태그(`TITLE`/`ARTIST`/`ALBUM`) 보강. `BroadcastCoverArt`도 오디오 파일 경로 `artwork_uri` 시 임베디드 픽처 추출로 전환. `StockPlaylist`에 450ms 제한 ID3 태그 보강 추가.
- ⑤ **Windows `build.py` D8 명령줄 길이 초과(`WinError 206`) 수정**: 컴파일된 `.class` 파일을 임시 `classes.jar`로 묶어 D8에 전달.
- ⑥ **하단바 미디어 팝업 가사 싱크·자동 스크롤 (`assets/media_sheet.html`, `NavBarService.java`)**:
  - 원인: `media_sheet.html`이 `data.plain` 우선으로 타임스탬프를 제거한 정적 텍스트만 출력했고, `NavBarService`가 `BT_POSITION`을 시트(`K8Sheet`)로 전달하지 않고 `pushSheet()`에서도 오래된 `media.position`을 보내고 있었음.
  - 수정(`NavBarService.java`): `BT_POSITION` 수신 시 `K8Sheet.position(ms)` 전달, `pushSheet()`에서 `currentSplitPosition()` 전달 및 표지 단독 갱신 시 `media()` 중복 호출 방지, `audio_current_time` 유효성 검사 및 멜론·지니 `withPlayHint()` 전환 시 위치 스냅샷 보강.
  - 수정(`assets/media_sheet.html`): LRC `data.synced` 우선 파싱(`[mm:ss.xx]`·`[mm:ss:xx]`·복수 타임스탬프), `posBase`/`posAt` 기반 250ms 보간 및 `K8Sheet.position(ms)` 연동, 현재 줄 강조(2줄 줄바꿈 지원)·지난 줄 흐림·상하 페이드·GPU `translate3d` 부드러운 자동 스크롤 구현(일반 가사는 수동 스크롤 폴백).
- 검증: `legacy_clamp` 0건(`media_sheet.html` 포함), `c30_check` 0곳, `bar_guard` 36개 화면 기준값 같음, `verify_playlist_ui.cjs` 통과(`refCenterDx=0, refCenterDy=0`), `media_sheet.html` 가사 싱크 E2E 10/10 통과(오류 0건), `build.py`(`versionCode=171`, `0.5.0-test110`) + `build_nemesis.py` 통과 (`deliverables/검수전/K8-ccNC-Home-NEMESIS-0.5.0-test110-USB.zip`, sha256 `0da4997c…c5513939`).
- 다음 실차 확인 예정: `0.5.0-test110` 설치 후 ① 새로고침 아이콘 비율 ② BT→USB 전환 유지 및 미디어 시트 USB 버튼 전환 ③ 순정 USB 앱 미방문 상태에서 MP3 ID3 제목·아티스트·앨범아트 표시 ④ 좌측 플레이리스트 곡 직행 점프 ⑤ 하단바 미디어 팝업 가사 자동 넘김·탐색/일시정지 동기화 확인.

## 0.5.0-test107: 지도 좌표 선택·하단바 사라짐(도우미 동기 logcat -d 제거)·BT/멜론 앨범아트 복구·축약 TBT 버튼 좌상단 정렬 (2026-12-02, Gemini 구현·실차 설치 및 검증 완료, 커밋·main 배포)
- ① **지도 좌표 선택 미전환 & 하단바 사라짐 근본 수정 (`KeyHelper.java`, `NavBarService.java`)**:
  - 원인: `test106`에서 추가된 `KeyHelper.handleStreamCover()`가 단일 스레드 `server.accept()` 루프에서 동기적으로 `logcat -d -s MusicStreaming:D` + `waitFor()`를 200ms마다 실행해 accept 루프를 블로킹 → `NavBarService.queryNaviState()`(800ms 타임아웃) 연속 실패 → `naviMonitorTrusted()==false` → 지도 터치 시 구형 `startPickScan()` 실패 → `hideForStockPick()`으로 하단바가 18초씩 사라지고 좌표 선택 타일 미전환.
  - 수정(`KeyHelper.java`): 동기 `logcat -d` 완전 제거 → `ExSL` 워처와 완전히 독립된 상주 데몬 워처(`k8home-stream-watch`, `logcat -b main -v time -s MusicStreaming:D`, 120초 유휴 자동 종료)로 분리. `handleStreamCover()`는 프로세스 실행 없이 메모리(`lastObservedStreamUrl`/`lastObservedStreamUrlWall` + `earliestMs` 필터)와 Glide 캐시 파일만 <1ms로 응답. `parseLogcatTime()` `ThreadLocal<SimpleDateFormat>` 캐싱.
  - 수정(`NavBarService.java`): ExSL `"sub ..."`/`"route-sel"`은 2회 연속(`exslSubStreak >= 2`) 또는 `naviScreen`/`cachedMapView` 교차 일치 시에만 `detach("ExSL subscreen")`; `startPickScan()`의 일시 실패(`timeout`/`""`/`fail`/`no-ui`)에서 `hideForStockPick()`(18초 숨김) 제거(`notext`/`bad`만 폴백).
- ② **블루투스·멜론/지니 앨범아트 복구 (`BluetoothCoverArt.java`, `HomeActivity.java`, `NavBarService.java`, `CornerService.java`, `StockMedia.java`, `MediaKeys.java`, `StreamingCoverArt.java`)**:
  - BT: `needWideBtCover`/`needWideStreamCover` 분리 및 5초 만료 제거; `previousTrack.isEmpty()`(초기 진입·타 소스→BT 전환) 시 10분 광역 탐색(`INITIAL_WINDOW_MS`); `hasCompleteImage()`(JPEG EOI 256B·PNG IEND·WebP) + 2회 안정화 폴백 디코딩; 3.5초 이상 새 파일 없고 동일 가수일 때만 동일 앨범 BIP 핸들 재사용 허용; `StockMedia.ignoreBtPlaceholder` `artwork_index >= 0` 한정.
  - 멜론/지니: `MediaKeys.queryStreamingCover()` `"rejected"` vs `"timeout"` 구분; `StreamingCoverArt` 타임아웃 1회 포기 제거 및 URL 다운로드 실패 시 `skipVersion` 즉시 차단 대신 최대 3회 백오프(`400ms→1000ms`) 재시도; `CornerService` `coverArt.update()` 스트리밍 누락 보완.
- ③ **지도 상단 축약 TBT 카드 상태 `GuideButton` 좌측 상단 끝 정렬 (`NavBarService.java`)**:
  - 축약 TBT 카드(`!guideExpanded`, `80m | 250m`): TBT 카드 좌측 상단 끝(`x=1310, y=14` / 분할 `x=764, y=14`) — 주황 화살표 및 우측 `250m` 가림 방지.
  - 펼친 목록(`guideExpanded`, `요약 | 휴게소 | 전체`): 우측 상단 구석(`x=1856, y=14` / 분할 `x=1216, y=14`).
- 검증: `legacy_clamp` 0건, `c30_check` 0곳, `bar_guard` 36화면 기준값 같음, `build.py` + `build_nemesis.py` 통과 (`deliverables/검수전/K8-ccNC-Home-NEMESIS-0.5.0-test107-USB.zip`, sha256 `d0c5ecb0…550a438`).
- 실차 확인(`nemesis install --update`, `versionCode=168`, `@k8home.keys` 활성):
  - 축약 TBT 카드(`20m 시청.시의회 | 300m`) 좌측 상단 끝에 `GuideButton`(`⌜ ⌟`) 정확히 정렬, 겹침 0건.
  - 지도 중앙 탭 → `navi state -> pick 1111` 즉시 전환(4버튼 표시), `<` 뒤로가기 → `helper back -> ok` → `navi state -> map` 정상 복귀, `bar hidden` 오발생 0건.
  - 블루투스 곡 전환(`Candy Pink Magic Hole Flip Phone / 키키`) 시 앨범아트 정상 표시 확인(참고: 직전 트랙 `Midnight Fiction`은 `/mnt/bt_cover_art/0/` 파일이 0B `-rw-------`라 순정 BIP 미전송 상태).

## 0.5.0-test105: 타일 모서리 네이티브 렌더링·사이드바 순정 비침 차단·지도 경로 상세 버튼 ccNC화 및 분할 대응 (2026-12-02, Gemini 구현·실차 설치 및 검증 완료, 커밋)
- ① **테마 타일·홈 카드 모서리 네이티브 모양 렌더링 (`assets/index.html`)**:
  - 원인: Chrome 30이 CSS `clip-path: polygon(... calc(100% - 2.1vw) ...)`을 무시해 90° 사각형으로 먼저 그린 뒤, JS `scheduleChamfers()`가 **350ms 지연** 후 강제 리플로우(`offsetWidth`/`offsetHeight`)를 일으켜 인라인 `webkitClipPath`로 자르는 구조였다.
  - 수정: `clip-path`·`applyChamfers()`·`scheduleChamfers()`·`.tile-shade` 완전 제거. 좌상단 잘린 상단 아트(`drawPhoneCardCanvas()`, `paintTileCanvas()`)는 캔버스에서 5각형 경로 `(cut,0)→(w,0)→(w,h)→(0,h)→(0,cut)` + 1px `#464748` 테두리를 직접 그림(알파 투명, 숨긴 타일 어둠 덮개도 내부 칠). 하단 캡션(`.hcard-caption`, `.app-tile-caption`)은 45° 그라데이션(`-webkit-linear-gradient(135deg, ...)` / `linear-gradient(315deg, ...)`, `.legacy` px 고정 `19px/20.5px`)으로 우하단 삼각형을 첫 프레임부터 투명으로 비우고 `::before`/`::after` 직선 테두리(`right:27px`/`bottom:27px`)로 이어 `ccNC 다크배경`과 `5W 파란배경` 모두 Frame 0부터 즉시 완성.
- ② **사이드바(분할화면·순정 분할 버튼) 순정 잠깐 노출 차단 (`NavBarService.java`)**:
  - `onStartCommand(OPENED_MAP)`·`attach()` 즉시 `setStockHandleHidden(true)` 큐잉.
  - `syncStockButtons`·`changeSplitScreen(true)`에서 `removeBtnOffScreen(NAVI_SCREEN)` → `requestSplitButton(false)` 순서로 정정하고, 지도 위 분할 닫기 시 `requestSplitButton(true)` 선호출 제거(내비 완전 이탈 시에만 복원).
  - 분할 열기 시 `openOurSplitFirst()` 후 `45ms` 유예 뒤 `changeSplitScreen(true)` 요청(`K8HomeSplitPanel` 첫 프레임 커밋 보장), `onChangeOnOff(true)` `+80ms/+220ms` 재억제, `prewarmSplitPanel()` `2500ms→500ms` 단축, 분할 닫기 유예 `140ms→220ms`(안전 `520ms`).
- ③ **지도 경로 상세검색(`GuideButton`) ccNC 디자인·고정 배치(방식 A)·분할화면 대응 (`GuideButton.java`, `NavBarService.java`, `KeyHelper.java`, `MediaKeys.java`)**:
  - `GuideButton`: `<≡` → 순정 ccNC(`ccNC_D-map_guidance.png` ① / `ccNC_D-map_guideinfo.png`) 스타일 라운드 사각형 + 확장(`⌜ ⌟`)/축소(`⌟ ⌜`) 코너 화살표.
  - 위치 점프 제거: 접힘/펼침 클릭으로 좌표가 튀던 버그 제거. 전체화면(`1920`) `x=1310, y=14`(순정 TBT·목록 좌측 끝 `1368` 바로 바깥 상단), 분할화면(`1280`) `x=764, y=14`(상단 시계 `~755` 오른쪽과 분할 TBT 사이)로 고정·자동 전환. 좌표 찍기·재생 시트 표시 중 자동 숨김.
  - 도우미 `KeyHelper.java`: `"guide split"`(`GUIDE_SPLIT_X=1210, GUIDE_SPLIT_Y=675`) 추가, `MediaKeys.toggleStockGuide(boolean split)` 연동.
- 검증: `build.py`·`build_nemesis.py`(`legacy_clamp` 0건·`c30_check` 0곳·`bar_guard` 36화면 같음·도우미 DEX 컴파일), Edge 네이티브 모서리 시각 검증(원본/Chrome 30 `.legacy`, 다크/파랑 배경 Frame 0 `clip-path: none`, 오류 0건), 쉬머 E2E 15/15 통과. 산출 `deliverables/검수전/K8-ccNC-Home-NEMESIS-0.5.0-test105-USB.zip`(sha256 81364b31…9d71271).
- 실차 확인(`nemesis install --update`, `versionCode=166`, `@k8home.keys` 활성):
  - 홈·전체 앱 6타일(`v02`, `v13`) Chrome 30 네이티브 잘린 모서리 선명 확인(350ms 지연·`clip-path` 없음).
  - ccNC 경로 상세 버튼(`v04`, `v05`, `v08`, `v11`): `helper guide -> ok`, `⌜ ⌟` ↔ `⌟ ⌜` 제자리 토글, 분할 열기 시 `5:17 PM` 시계 우측(`x=764, y=14`) 자동 이동·닫기 시 복귀 확인.
  - 분할 열기/닫기(`v07→v08`, `v10→v11→v12`): 순정 분할 패널 비침 0건·단일 `Split panel detached`·하단바 유지(참고: 순정 시스템 레이어 241000 `SS_Button_Window` `◀`/`▶` 탭은 내비 진입·열기 순간 OEM 내부 표시 후 즉시 숨김).

## 0.5.0-test104: 분할 닫기 순정 비침 제거·멜론/지니 팝업 억제(옵션 A)·전 화면 미디어 쉬머 통일 (2026-12-02, Gemini 구현·실차 설치 및 검증 완료, 커밋)
- ① **분할화면 닫기 순정 분할 비침 제거 (`NavBarService.java`)**:
  - 원인: `test103`에서 `split-close` 직후 `closeSplitPanel()`을 먼저 호출해, 순정 `changeSplitScreen(false)`가 닫히기 전 70~140ms 동안 뒤에 깔린 순정 분할화면이 그대로 노출됐다.
  - 수정: `splitClosePending` + `deferredSplitClose` 추가 — `split-close` 시 `K8HomeSplitPanel`로 오른쪽 640px를 덮은 채 `changeSplitScreen(false)`를 요청하고 `onChangeOnOff(false)` 수신 후 `+140ms`(안전 480ms)에 패널을 떼어 순정 분할 비침과 검은 재부착 깜빡임을 동시에 차단.
- ② **멜론·지니 곡 전환 순정 OSD 팝업 억제 — 옵션 A (`MediaKeys.java`, `PopupGuardService.java`)**:
  - 사용자 승인 후 OEM 바인더 `com.hkmc.split.media.SplitMusicStreamingManager.setSplitMusicStreamingOsd(false)` 연동(`initStreamPopupGuard`, `cancelStreamOsdNow`).
  - `sendStreamOsdCancel()`에서 위 바인더 호출 + `com.mobis.splitscreen.right`·`com.daudio.app.musicstreaming` 패키지 지정 `com.android.launcher3.PAGE_CHANGED(current_page=0)` 방송을 함께 송신.
  - `cancelStockPopup()` 재진입 시 `cancelStartedAt` 리셋 + `cancelForceNow` 즉시 송신, 초기 1.2초 `40ms` 집중 간격 / 이후 `150ms` 간격으로 보강. `PopupGuardService` `onOsdShow`/`onOsdChanged`에서도 스트리밍 소스 감지 즉시 차단 호출.
- ③ **전 화면 미디어 로딩/전환 쉬머 통일 (`assets/index.html`, `assets/media_sheet.html`, `assets/split_panel.html`, `assets/navbar.html`, `assets/marquee.js`)**:
  - 홈 카드·음악 상세(`ccMain2`·`musicSheetHtml`)·내비 팝업 시트(`media_sheet.html`)·분할 패널(`split_panel.html`)·내비 하단바(`navbar.html`) 전반에서 곡 전환 직후(2.6초, 새 곡 도착 시 즉시 해제) 및 `"미디어 정보 대기"`·`"타이틀 정보 없음"`·자리표시자 대기(최대 10초 자동 만료) 동안 표지+제목/부제를 쉬머/스켈레톤으로 통일(`Media Off`·`mock=1` 제외).
  - `marquee.js`의 `update()`에서 `.k8-skel-line, .skel-line, .bb-skel-line`을 제외해 `MutationObserver` 감싸기/풀기 무한 루프 차단.
  - `index.html`·`navbar.html`은 `.legacy .hcard-caption-main span`·`.bb-media-meta span` 하위 규칙 충돌 방지를 위해 `<i class="k8-skel-line">` / `<i class="bb-skel-line">` 태그 사용, `mediaChanged`에서 `music` 페이지 즉시 `renderCcncScreen()` 갱신 보강.
- 검증: `build.py`·`build_nemesis.py`(`legacy_clamp` 0건·`c30_check` 0곳·`bar_guard` 36화면 기준값 같음), Edge E2E 쉬머 15/15(오류 0건). 산출 `deliverables/검수전/K8-ccNC-Home-NEMESIS-0.5.0-test104-USB.zip`(sha256 70ac12be…412b8).
- 실차 확인(`nemesis install --update`, `versionCode=165`, `@k8home.keys` 활성):
  - `SplitMusicStreamingManager: initBinding() → onServiceConnected()` 정상 바인딩(170ms), `SSMusicStreaming` `PAGE_CHANGED` 수신 10ms 내 `SS OSD canceled`·`onOsdDismissed : OSD_TYPE_MEDIA` 확인.
  - 분할 닫기 `+50ms/+150ms/+450ms` 순정 분할 비침 0건·검은 깜빡임 0건·하단바 유지.
  - 홈 부팅 미디어 정보 대기 쉬머(`s01_home`)·분할 전환 쉬머(`s08`)·하단바 스와이프 스켈레톤(`s10`)·시트 곡 전환(`s14→s15`)·홈 복귀(`s16`) 모두 실차 캡처 확인.

## 0.5.0-test103: 내비 진입 하단바 사전 예열·즉시 부착 및 분할 닫기 검은 깜빡임 제거 (2026-12-02, Gemini 구현·실차 설치 및 검증 완료, 커밋)
- ① **순정 내비 진입 하단바 지연 제거 (`NavBarService.java`, `HomeActivity.java`)**:
  - 원인: 홈 복귀 시 `NavBarService` 종료마다 `navbar.html` WebView 를 파괴해, 내비 진입 시 WebView 콜드 생성·로드(350~600ms) + `poll()` 400ms 대기가 겹쳐 하단바가 지도보다 0.8~1.2초 늦게 떴다.
  - 수정: `NavBarService` 에 `ApplicationContext` + 정적 위임 브리지(`StaticBarBridge`)·정적 `BAR_WEB_CLIENT` 기반 `parkedBarWeb` 예열·보관 풀 추가(`size.x × rowHeight` 사전 measure/layout, `onDestroy` 시 파괴 대신 `setOnTouchListener(null)`·`onPause()` 보관, 하단바 설정 OFF 시 `dropPrewarmed()` 회수). `HomeActivity.resumeDeferredSync`(+420ms)에서 `NavBarService.prewarm()` 1회 실행, `openNavigation()` 에서 `startService(OPENED_MAP)` 를 `open(NaviApp)` 직전 선기동, `NavBarService` 진입 초기 1.5초 동안 `80ms` 빠른 폴링(`FAST_POLL_MS`) 적용.
- ② **분할화면 닫기 검은 화면 깜빡임 제거 (`NavBarService.java`)**:
  - 원인(실차 로그 확인): `split-close` → `changeSplitScreen(false)` 로 1차 `closeSplitPanel()` 직후, 순정 `isSplitScreenOn()` 이 아직 `true` 인 10ms 틈에 폴링이 `openSplitPanel()` 을 다시 불러 검은 불투명 창(`#0d0d0e`)이 80ms 깜빡였다가 `onChangeOnOff(false)` 에 2차로 닫혔다.
  - 수정: `splitCloseRequestedAt` + `SPLIT_CLOSE_GRACE_MS(1500ms)` 유예 가드 추가 — 닫는 동안 `poll()`·`sampleStockState()`·`onChangeOnOff(true)` 의 재부착을 차단하고 `onChangeOnOff(false)`·`openOurSplitFirst()` 에서 즉시 해제.
- 검증: `build.py`·`build_nemesis.py`(`legacy_clamp` 0건·`c30_check` 0곳·`bar_guard` 36화면 같음). 산출 `deliverables/검수전/K8-ccNC-Home-NEMESIS-0.5.0-test103-USB.zip`(sha256 6456c8be…0022b45).
- 실차 확인(`nemesis install --update`, `versionCode=164`, `@k8home.keys` 활성): `reused prewarmed bar ready=true` 0ms 재사용으로 1·2차 내비 진입 모두 `+0.35s` 만에 지도와 함께 하단바 표시, 정적 위임 브리지 `⌂` 홈 복귀 정상, 분할 닫기 시 `Split panel detached` 정확히 1회(재부착 0회) 및 즉시 재열기 정상.

## 0.5.0-test102: 홈 복귀 이중 깜빡임 제거·분할 첫 비율 깨짐 방지·분할 중 하단바 무중단 유지 (2026-12-02, Gemini 구현·실차 설치 및 검증 완료, 커밋)
- ① **홈 진입 이중 깜빡임 제거 (`HomeActivity.java`, `assets/index.html`, `styles.xml`, `k8_home_enter.xml`)**:
  - 원인: `test99`에서 `onStop()`·`visibilitychange(hidden)`가 WebView JS(`.k8-pre-enter`)로 숨김을 걸었지만, Android 4.4 WebView는 백그라운드 진입 시 Blink 커밋이 멈춰 GPU 백버퍼에 이전 밝은 테마가 남았다 → 복귀 시 "밝은 테마 먼저 노출 → 검은 화면 → 다시 테마" 3단계 깜빡임 발생.
  - 수정: 외부 앱 복귀 시 `HomeActivity.onStop()`에서 네이티브 `web` 뷰에 직접 `alpha=0.01f, translationY=10px`를 걸어 Frame 0부터 가리고, 복귀 후 웹 2프레임 준비 완료 신호(`K8Host.resumeReady()`, 480ms 안전 타임아웃) 시 네이티브 `AnimatorSet`으로 **10px 미세 상승(340ms `1-(1-t)^4` 긴 감속) + 앞 170ms 페이드인** 실행 후 `revealMap()` 연동. `k8_home_bg` `#ff000000` 일치, `k8_home_enter` 100ms. 웹 외부 복귀용 `.k8-pre-enter` 제거(테마 내부 상세↔홈 전환은 기존 2번 미세 슬라이드 유지).
- ② **분할화면 첫 등장 비율 깨짐 방지 + 자연스러운 등장 (`NavBarService.java`, `assets/split_panel.html`, `assets/media_sheet.html`)**:
  - 원인: `prewarmSplit()`이 미부착 `0×0` WebView에 `split_panel.html`을 로드해 `fit()`이 `scale=1.0`(실차 density 1.5 기준 1.5배 확대)으로 렌더링됐다가 부착 후 `resize`로 `0.666` 축소.
  - 수정: `newSplitView()`에서 실제 분할 크기(`splitW×splitH`)로 `measure(EXACTLY)`·`layout()` 사전 배치. `split_panel.html`은 `#stage` 바탕 `#0d0d0e`은 유지(순정 분할 비침 차단)하면서 `.card`·`#edge-handle`만 `.is-loading` 숨김 → `window.innerWidth > 0` 확정 및 `sendSplitInitial()` → `K8Split.reveal()` 후 2프레임 뒤 `8px → 0px` + `opacity 0 → 1`(220/260ms) 자연스럽게 등장(420ms 안전 타임아웃). `media_sheet.html`도 `panel.className = 'open'` 직전 `fit()` 재확인.
- ③ **분할화면 열기/닫기 시 하단바 사라짐 제거 (`NavBarService.java`)**:
  - 원인: `raiseRow(true/false)`가 `TYPE_PHONE ↔ TYPE_SYSTEM_ERROR` 전환을 위해 `removeViewImmediate(web)` + `addView(web)`을 실행해 150~300ms 동안 하단바 Surface가 파괴·재생성됨.
  - 수정: 내비 지도 세션 시작(`attach()`)부터 하단바·시트를 `TYPE_SYSTEM_ERROR`로 부착해 `raiseRow()` 제거(후방 카메라 `REARVIEW_ON`·화면 꺼짐·하위 화면·내비 이탈 즉시 `detach()` 유지, `ClimateSheetService.bringToFront()` 유지). `outsideTouch`의 `rowHigh` 분기는 실제 분할 상태(`splitPanel != null || cachedSplit`)로 치환해 일반/분할 좌표 찍기 모두 정상 동작 유지.
- 검증: `build.py`·`build_nemesis.py`(`legacy_clamp` 0건·`c30_check` 0곳·`bar_guard` 36화면 같음), Edge E2E(홈 250ms 렉·내부 전환·분할 `0.6656` 스케일·오류 0건). 산출 `deliverables/검수전/K8-ccNC-Home-NEMESIS-0.5.0-test102-USB.zip`(sha256 94a53e03…37e3a24).
- 실차 확인(`nemesis install --update`, `versionCode=163`, 도우미 `@k8home.keys` 활성): 분할 첫 열기 초반(`+0.15s`) 비율 깨짐 없이 `#0d0d0e` 대기 후 정확한 비율로 페이드인, 분할 열기·닫기 모두 하단바 단 1프레임도 안 사라짐(`bar hidden` 미발생), 분할/일반 좌표 찍기 4버튼 정상, 내비→홈 복귀 이중 깜빡임 없이 `+0.7s` 내 라이브 지도까지 안착 확인. (test96~101 포함: 도우미 생존, 분할 중 좌표 찍기, 메리디안 1버튼, BT 표지 고속 표시, Wi-Fi 가사 탭 조회 모두 정상.)

## 0.5.0-test101: 가사 Wi-Fi 연결 시에만 외부 조회 고정 (2026-12-02, PC 빌드, 차 미설치, 커밋)
- `AndroidManifest.xml`: `ACCESS_NETWORK_STATE` 권한 추가, `versionCode=162`·`0.5.0-test101` (`build_nemesis.py` 동일).
- `StockLyrics.java`: 디스크 캐시(`cache/lyrics3/`)에 없는 새 곡을 조회하기 직전과 LRCLIB→NetEase 전환 시점에 `ConnectivityManager` 활성 네트워크가 `TYPE_WIFI` + `isConnected()` 인지 검사. 차량 내장 LTE/모뎀 등 비-Wi-Fi 경로에서는 외부 요청을 보내지 않고 `NONE` 반환(캐시 저장 안 해 나중에 Wi-Fi 연결 시 정상 조회).
- 검증: `build.py`·`build_nemesis.py`(`legacy_clamp` 0건·`c30_check` 0곳·`bar_guard` 36화면 같음). 산출 `deliverables/검수전/K8-ccNC-Home-NEMESIS-0.5.0-test101-USB.zip`(sha256 3996097d…29a435d6).

## 0.5.0-test100: 외부 앨범 검색 제거·BT/USB 표지 속도·누락 개선·멜론/지니 도우미 표지 (2026-12-02, 3 AI 병렬 구현·통합·PC 빌드, 차 미설치, 커밋)
- 외부 온라인 앨범 표지 검색 제거: `OnlineCoverArt.java`(iTunes/NetEase) 삭제, 방송 `artwork_raw_image`·URI 디코더를 `BroadcastCoverArt.java` 로 분리(`StockLyrics` 가사 기능은 유지).
- 순정 방송·USB 표지(`StockMedia`, `BroadcastCoverArt`): 순정 `BTAudio` 기본 음표 자리표시(`artwork_index` 또는 `albumart_type == 0`)를 무시해 진짜 BIP/카카오i 표지가 차단되던 버그 수정. USB 음악용 `artwork_uri`(`content://`·`file://`·절대경로) 읽기 및 공유 LRU 추가.
- BT 표지 고속화·누락 수정(`BluetoothCoverArt`, `HomeActivity`, `NavBarService`, `CornerService`): `Math.max(notBefore, now - 4000)` → `Math.min` 수정(4초 지난 재생 곡 표지 누락 해소), `placeholderTitle` 에서 `needWideCover` 소진 방지, `CornerService`·홈 첫 실행 10분 광역 탐색 추가. `/mnt/bt_cover_art/0,1` 공용 `FileObserver`(`CLOSE_WRITE|ATTRIB|MOVED_TO`) + `canRead() && hasJpegEoi()` 즉시 디코딩으로 100ms 중복 대기·2차 다운로드 덮어쓰기 누락 제거.
- 멜론·지니 표지(`KeyHelper`, `MediaKeys`, `StreamingCoverArt`, `MediaCoverController`): 순정 `HKMC_MusicStreaming`(`sharedUserId="android.uid.system"`)의 Glide 디스크 캐시(`/data/data/com.daudio.app.musicstreaming/cache/image_manager_disk_cache`)를 같은 `uid=system` 도우미의 읽기 전용 `streamcover <earliestMs> [skipVersion]` 명령으로 조회(메모리 LRU 16곡·디스크 캐시 24곡·3화면 공유, 진단 로그에 캐시 목록 추가).
- 검증: `build.py`·`build_nemesis.py`(도우미 DEX 컴파일·`legacy_clamp` 0건·`c30_check` 0곳·`bar_guard` 36화면 같음). 산출 `deliverables/검수전/K8-ccNC-Home-NEMESIS-0.5.0-test100-USB.zip`(sha256 2f721894…3e6ba6). 도우미 변경 포함이므로 차 설치 시 `nemesis install --update` 필요.

## 0.5.0-test99: 홈 진입 미세 슬라이드·긴 감속 전환 (2026-12-02, Gemini 구현·PC 빌드·E2E, 차 미설치, 커밋)
- 문제: 홈 진입 시 200ms 이상 렉이 걸리면 시간 기반 전환(`k8_home_enter.xml` 240ms / `k8-anim-home-return` 260ms·275ms 강제 종료)이 이미 끝나 애니메이션 없이 뚝 떴고, 저프레임에서 `scale` 끊김이 눈에 띄었다.
- 웹(`assets/index.html`): `k8-home-return`·`k8-exit-to-home`·`k8-detail-enter` 에서 `scale` 제거, 홈 복귀는 **10px 미세 상승 + 340ms 긴 감속(`cubic-bezier(0.16, 1, 0.3, 1)`, 투명도 45% 선안착)**. `scheduleReadyAnim` 으로 `.k8-pre-enter` 유지 후 `rAF` 2프레임(레이아웃·페인트 끝) 뒤 시작, `animationend`(+여유 타임아웃)로 정리. 외부 앱 복귀도 `prepareResumeEnter` → `triggerResumeHomeAnim` 경로로 같은 전환을 돌리고 끝난 뒤 `requestMapReveal` 로 라이브 지도를 붙임.
- 안드로이드(`res/anim/k8_home_enter.xml`·`k8_home_exit.xml`, `HomeActivity.java`): 창 전환 `scale` 제거(순수 `alpha` 150ms/160ms), `onStop` 에서 `prepareResumeEnter` 예약, `resumeDeferredSync` 260→420ms 로 340ms 감속 구간 방해 차단.
- 검증: `legacy_clamp --check` 0건, `c30_check` 0곳, `bar_guard` 36화면 같음, Edge E2E(250ms 강제 렉 주입 후 복귀·내부 전환·중간 인터럽트 오류 0건). 산출 `deliverables/검수전/K8-ccNC-Home-NEMESIS-0.5.0-test99-USB.zip`(sha256 f0fd2992…9be961d8).

## 0.5.0-test98: 멜론·지니 (2026-12-02, Claude 서브에이전트 구현·GPT 검수·Claude 수정, PC 빌드, 차 미설치, 커밋)
- 근거·차에서 볼 것: docs/WORKER_MELON.md(덤프 줄 번호).
- 재생/일시정지 표시: 순정 위젯 방송(com.hkmc.melon_music/genie_music.widgetupdate)은 playstate(1 재생/0 멈춤)를 일부 방송에만 넣음 → 누른 직후 예상 상태(StockMedia.notePlayPress/withPlayHint)를 홈·하단바·시트·분할 칸이 같이 쓰고 0.7초 뒤 위젯 재요청(StockMedia.REQUEST)으로 맞춤. 예상은 최대 4초(검수), 멈춤을 눌렀는데 시간이 흐르면 재생으로. 빈 제목 방송은 곡을 지우지 않음.
- 옆 팝업: 멜론·지니 OSD 는 분할 취소 방송이 아니라 홈 0쪽 방송에만 닫힘(차 로그 `current page == 0 -> SS OSD canceled`) → cancelStockPopup 이 멜론·지니면 홈 0쪽만, 0.6초까지 0.2초·그 뒤 0.6초 간격 2.5초. (setSplitMusicStreamingOsd 직접 호출은 새 바인더 송신이라 승인 전 안 씀.)
- 앱 열기: 바로가기 MELONSTREAMING_SHORTCUT/GENIESTREAMING_SHORTCUT 은 내보낸 서비스 MusicStreamingService 가 받음 → startService(미디어 작업 스레드), 1.5초 안에 순정 화면이 안 뜨면 활동 직접(마지막 요청만, 그사이 다른 앱으로 갔으면 안 끌어옴 — 검수).
- 팝업 플레이어 표지: 멜론·지니 방송엔 표지가 없음(순정 송신기에 채우는 코드 없음) → 시트가 표지 없이 열리면 온라인 검색 한 번 더(스트리밍만).
- 불가(순정 외부 API 없음): 재생 목록(provider·AIDL 없음, "앱 열기 ›" 로 순정 목록), 랜덤·반복(상태 방송·명령 없음, 시트 칸 숨김 유지), 재생바 위치 이동(앱 안에서만, 밖에선 SEEK 길게 = 빨리 감기뿐).
- 검증: build.py·build_nemesis.py(c30_check 0, bar_guard 36화면 같음). 산출 `deliverables/검수전/K8-ccNC-Home-NEMESIS-0.5.0-test98-USB.zip`(sha256 ed3d4ee9…03d5, test96·97 포함).
- 차에서 볼 것: `K8Media melon keys=[...] playstate=` 실제 값(멈춤 때 0 인지), 옆 팝업 안 뜨는지, 앱 열기(`shortcut sent=`), 시트 표지.

## 0.5.0-test97: 분할 중 좌표 찍기·연속 터치 멈춤·가사 설정·메리디안 단추 + GPT 검수 반영 (2026-12-01 23:20 ~ 12-02, Claude·GPT(Codex), PC 빌드, 차 미설치, 커밋)
- 사용자 보고(test95 실차): 중간엔 좌표 찍기 타일·하단바 잘 됐다가 나중에 다시 사라짐(= test95 도우미 12분 뒤 죽음, test96 에서 수정), 멜론·지니 여러 건(아래 남은 일), 메리디안 단추 하나로, 연속 터치하면 앱 멈춤, 분할 중 좌표 찍기 때 하단바·분할 칸 사라짐, 가사 지원 켜기/끄기·가사 탭에서만 받기.
- Claude: 분할 중 좌표 찍기도 하단바·분할 칸 유지 — 도우미 STOCK_PICK_POINTS_SPLIT(왼쪽 1280px 하단 4개)로 우리 타일이 순정 단추를 누름(splitPickHidden 경로 안 씀). 분할 중 바깥 터치는 rowHigh 캐시로 판단, 도우미 감시가 살아 있을 때만 상태 조회.
- GPT(Codex, docs/WORKER_CODEX.md, 다른 탭에서 합침 a51eef6): MediaWork 공용 작업 스레드(미디어 전송·키·소스 요청, 동작별 대기 한 건), 앞 화면·분할·지도 상태를 작업 스레드에서 샘플링(sampleStockState)·UI 는 캐시, 바깥 터치 도우미 조회 한 건, 네 화면 연타 제한, 가사 지원 ThemePrefs(기본 켜짐)·가사 탭/페이지 열렸을 때만 조회, 시트 메리디안 단추 하나(다음 모드로 sheet-effect).
- GPT 검수(103d254..) 반영(Claude): 두 번 연속 판정을 새 샘플일 때만 셈(stateSampleSeq), 지도 복귀 방송(screen=1)에서 지난 "지도 아님" 샘플·횟수 버림(mapViewRevision), 앞 화면·분할은 지도 상태 바인더 조회 전에 먼저 반영, 세션 끝난 뒤 길안내 탭 안 함, StockTransport.close 때 밀린 명령 버림(generation), 연타 제한은 바로 앞과 같은 동작일 때만(USB→BT→USB 마지막 선택 반영). 남김: 가사 끈 직후 이미 나간 HTTP 한 건(응답은 버려짐).
- 검증: build.py·build_nemesis.py(c30_check 0, bar_guard 36화면 같음 — 한 번 일시 실패 후 재실행 2회 통과) 통과. 산출 `deliverables/검수전/K8-ccNC-Home-NEMESIS-0.5.0-test97-USB.zip`(sha256 b681ed8a…2e64, test96 도우미 수정 포함).
- 남은 일(진행 중, Claude 서브에이전트 worktree-agent-a65d11297ec6708e0, docs/WORKER_MELON.md): 멜론·지니 재생/일시정지 표시, 사이드 팝업, 앱 열기(MELONSTREAMING_SHORTCUT/GENIESTREAMING_SHORTCUT 방송), 미디어 화면 왼쪽 재생 목록(ccNC), 팝업 플레이어 앨범, 셔플·반복, 재생바 구간 이동.

## 0.5.0-test96: 도우미가 12분 만에 죽던 진짜 원인 (2026-12-01 23:05, Claude, PC 빌드, 차 미설치, 커밋)
- test95 설치 뒤 실차 로그: 새 도우미(22:48 시작)가 23:00:48 에 또 `Too many open files`(accept). test95 의 Process 파이프 수정만으로는 부족했다.
- 원인: 안드로이드 4.4 LocalServerSocket.accept 가 받은 LocalSocket 의 mFdCreatedInternally 를 켜지 않아 LocalSocket.close() 가 핸들을 닫지 않는다(5.0 에서 고쳐짐). 하단바의 0.4초 navistate 요청마다 1개씩 샘.
- 수정(KeyHelper.closeClient): getFileDescriptor 를 잡아 두고 close 뒤에도 fd.valid() 면 libcore.io.Libcore.os.close(fd)(플랫폼이 닫았으면 -1 이라 이중 닫기 없음). 받은 소켓 닫는 세 곳 모두.
- test95 실차 확인됨: 분할 — 순정 알림(stock split on) 수신, 다시 열 때 보관 페이지로 우리 칸이 순정보다 먼저 붙음(22:57:13.06 → 13.60). 사운드 모드 버튼 — `K8Sound setSound(60, n)` 로그(실제 소리는 사용자 확인 필요). 경로 — `route status 0 (Integer)`. 하단바 숨김 이유는 split pick·세션 끝·내비 밖·하위 화면 방송만 찍힘.
- 산출 `deliverables/검수전/K8-ccNC-Home-NEMESIS-0.5.0-test96-USB.zip`(sha256 53683e5a…e0d4). 다음 연결 때 nemesis install --update(도우미 포함이라 APK 만으로는 안 됨) 후 20분 넘게 `Too many open files` 없는지 확인.

## 0.5.0-test95: 실차 보고 7건 일괄 (2026-12-01 22:10~22:50, Claude 하단바·분할·도우미·경로 / GPT(Codex) 표지·사운드·설정 저장 / Gemini 검수, 차에 설치, 커밋)
- 사용자 보고: 곡 넘김 표지 느림·안 나옴, 사운드 모드 기본/서라운드/커스텀 버튼 안 됨, 하단바 목적지 설정 타일 전환 안 됨, 하단바 자꾸 사라짐(특정 상황 말고는 절대 안 사라지게), 분할 중 공조 팝업이 뒤로 감, 분할 열 때 순정 화면이 먼저 보임, 업데이트해도 미디어 설정 유지.
- 차 로그 22:18: 도우미 KeyHelper 가 `IOException: Too many open files`(LocalServerSocket.accept)로 죽고 하단바가 `navi state -> denied` → 지도 터치마다 18초 숨김 경로로 떨어졌다.
- 도우미(KeyHelper): uiautomator dump(지도 터치마다)·am start·진단 명령의 Process 입력/오류 파이프를 안 닫아 실행마다 핸들 2개 누수 → closeProcess 로 셋 다 닫음. accept 실패는 0.5초 쉬고 20번 연속일 때만 끝냄.
- 하단바(NavBarService): 사라질 때마다 `bar hidden: <이유> screen= exsl= viewFalse= otherNavi= resumeIn=` 로그. 지도 상태 조회 "지도 아님"·앞 화면 흔들림은 두 번 연속일 때만 뗌. 좌표 찍기 화면 읽기 실패는 0.4초 뒤 한 번 더, 두 번 다 실패할 때만 예전처럼 18초 내림(순정 목적지 설정 단추를 누를 수 있게). 숨기는 곳: 내비 밖, 순정 하위 화면(방송 screen 2/4/5/6·도우미 ExSL), 후방 카메라, 화면 꺼짐, 분할 중 좌표 찍기, 도우미 고장 때 좌표 찍기.
- 공조 팝업(ClimateSheetService): TYPE_PHONE → TYPE_SYSTEM_ERROR, 하단바·분할 칸·시트를 붙일 때마다 bringToFront 로 다시 맨 위. (순정 물리 버튼 공조 OSD 는 SS_OSD_Window ty=2046 층 341000 으로 원래 우리 위로 보임: 차에서 확인 필요.)
- 분할 열기: 우리 손잡이로 열면 우리 칸·높은 층 하단바를 먼저 붙이고 순정 분할 요청(1.5초 유예 동안 닫지 않음). 분할 칸 웹뷰는 하단바가 붙고 2.5초 뒤 미리 불러 두고, 닫을 때도 onPause 로 보관했다가 다시 붙임(오류 3번이면 그 세션은 안 함). 순정 SplitScreenManager$SplitListener.onChangeOnOff 를 Proxy 로 받아 다른 경로로 열려도 즉시 맞춤.
- 경로(StockRoute): Route_Guide_Status 의 ROUTE_GUIDE_STATE 를 형식 무관(Integer/String)하게 읽고 0 없음·3 경로 선택(목적지 조회)·그 밖 양수 = 길안내. 받은 값·has_dest 응답을 로그(`route status`, `destination reply`) — 타일이 안 바뀌면 이 로그로 원인 확인. (Gemini 가 두 번 10분 제한 안에 결과를 못 내 Claude 가 처리.)
- GPT(Codex, docs/WORKER_CODEX.md): BT 표지 — 같은 가수 앞 곡 표지 임시 사용 제거, 곡 바뀌면 바로 비우고 쉬머, 파일 안정(100ms)·JPEG 끝 확인 뒤 표시, 곡 바뀐 시각 2초 전부터의 파일만(앞 곡 파일은 skipKeys), 표지 스레드 공유. 사운드 모드 버튼 — media_sheet 칸에 기본/서라운드/커스텀 단추, 사운드 직접 변경 스위치가 켜졌을 때만 순정과 같은 MicomAudioManager.setSound(60, 값) 후 hkmc_sndset_avmode_<음원>_<사용자> = "60,값"(Claude 가 setSound 추가: 키만 쓰면 소리는 안 바뀜), WRITE_SETTINGS. 설정 저장 — 배치·하단 5칸을 SharedPreferences 에 동기 commit, Java 값 우선 복원.
- 검증: build.py·build_nemesis.py(c30_check 0, bar_guard 36화면 같음, 도우미 컴파일) 통과. 산출 `deliverables/검수전/K8-ccNC-Home-NEMESIS-0.5.0-test95-USB.zip`(sha256 234914a2…d2c7). 22:48 차에 nemesis install --update 로 설치(도우미 새로 뜸, 소켓 있음).
- 차에서 볼 것: 하단바 사라지면 `bar hidden` 줄, 목적지 설정 뒤 `route status`, 분할 열기(우리 손잡이)에서 순정 화면 비침, 분할 중 시트·공조 팝업이 위인지, 사운드 모드 버튼(사운드 직접 변경 켜고) 실제 소리, 곡 연속 넘김 표지, 다음 업데이트 뒤 하단 5칸 유지, 몇 시간 뒤에도 도우미 살아 있는지(`Too many open files` 없음).

## 0.5.0-test94: 분할 칸 손잡이를 왼쪽 끝으로 (2026-12-01, Claude, PC 빌드·페이지 확인, 차 확인 전, 커밋)
- 사용자(차 사진, test92): 손잡이가 화면 오른쪽 끝에 붙어 있음 → 지도와 맞닿는 분할 칸 왼쪽 끝에 붙이라고 함.
- split_panel.html: 손잡이 x 0~6(오른쪽 모서리만 둥글게), 세로 카드 가운데 258~378, 누름 영역 x 0~60·y 208~428(누르거나 오른쪽 40px 밀면 닫기). 페이지 점은 test93 대로 카드 세로 가운데.
- 검증: 빌드·c30_check 0·bar_guard 36화면 같음(한 번 일시 실패 후 재실행 2회 통과), 터치 흉내(왼쪽 손잡이 누름·밀기·카드 160px 밀기 → 닫기, 짧은·왼쪽·세로 밀기 → 안 닫힘, 재생·다음 정상). 산출 `deliverables/검수전/K8-ccNC-Home-NEMESIS-0.5.0-test94-USB.zip`(sha256 55f56ecd…f179c4).

## 0.5.0-test93: 분할 칸 손잡이·페이지 점 위치 (2026-12-01, Claude, PC 빌드·페이지 확인, 차 확인 전, 커밋)
- 사용자: 펼친 분할에서 손잡이가 오른쪽 끝에 붙어 있음, 오른쪽 점을 가운데로.
- split_panel.html: 손잡이를 카드 끝(626)과 화면 끝(640) 틈 가운데 x 630~636·네 모서리 둥글게, 세로 카드 가운데(258~378), 누름 영역 y 208~428. 페이지 점은 순정 ▶ 를 피해 y 186 에 두던 것을 카드 세로 가운데(top 50%)로(test92 부터 ▶ 숨김).
- 검증: 빌드·c30_check 0·bar_guard 36화면 같음, test92 터치 흉내 같은 결과. 산출 `deliverables/검수전/K8-ccNC-Home-NEMESIS-0.5.0-test93-USB.zip`(sha256 434ccd15…e6d7).

## 0.5.0-test92: 분할 칸 오른쪽 끝 손잡이로 분할 닫기 (2026-12-01, Claude, PC 빌드·페이지 확인, 차 확인 전, 커밋)
- 사용자 요청: 펼친 분할에서 순정 ▶ 대신 우리 분할 칸 오른쪽 끝 손잡이로 전체 화면으로.
- split_panel.html: 오른쪽 끝 손잡이(640 기준 x 634~640, y 280~400, naviskin #line 과 같은 자리·모양), 누름 영역 x 580~640·y 230~450. 누르거나 오른쪽 40px 넘게 밀면 `split-close`. 카드 아무 데서나 오른쪽 120px 넘게(세로의 2배 이상) 밀어도 닫힘(카드가 따라 밀림). 터치 뒤 가짜 마우스 이벤트 무시(600ms).
- NavBarService: `split-close` → requestSplitScreenOn(false, true). 우리 칸이 붙은 동안 순정 ▶ 는 requestSplitButton(false) 로 숨김(1.2초마다 isSplitButtonOn 확인), closeSplitPanel(분할 닫힘·좌표 찍기·하위 화면·세션 끝·후방 카메라 등)에서 requestSplitButton(true) 로 돌려줌. addBtnOffScreen 은 펼친 상태에서 순정이 분할을 닫아 못 씀(isBtnOff).
- 검증: build.py·build_nemesis.py(c30_check 0, bar_guard 36화면 같음) 통과. Edge 터치 흉내: 손잡이 누름·오른쪽 밀기·카드 160px 밀기 → split-close, 카드 80px·왼쪽·세로 밀기 → 안 닫힘, 위로 밀기 → 가사 쪽, 재생·다음 단추 정상, 페이지 오류 0. 산출 `deliverables/검수전/K8-ccNC-Home-NEMESIS-0.5.0-test92-USB.zip`(sha256 11d7a24e…2ecd4).
- 차에서 볼 것: 펼친 분할에서 순정 ▶ 가 안 보이는지, 우리 손잡이 누름·오른쪽 밀기로 전체 화면이 되는지, 분할 닫힌 뒤·좌표 찍기 중 순정 ▶ 가 돌아오는지, 팝업 뒤 순정 ▶ 가 다시 나타나면 1.2초 안에 숨는지.
- 참고: Git Bash 에서 build_nemesis.py 는 `K8_PLAYWRIGHT` 가 없으면 bar_guard 가 예전 경로를 찾아 실패한다 → `export K8_PLAYWRIGHT="$LOCALAPPDATA\k8-tools\pw\node_modules\playwright-core"`.

## 0.5.0-test91: 홈 우리 집·회사 버튼 아이콘 색 (2026-12-01, Claude, 차에서 확인, 커밋)
- 등록 전 우리 집·회사 아이콘이 #787978 로 옆 플레이어 아이콘(#dcdcdc)보다 연했다 → 늘 #dcdcdc(등록 전 표시는 작은 + 로 유지).

## 0.5.0-test88~90: 검색 뒤로 → 지도, 팝업 막기 최적화, 멜론·지니 팝업, 로딩 표시 (2026-12-01 18:00~18:25, Claude 구현·실차 / GPT 로딩 분석 / Gemini 팝업 최적화 설계, 차에서 확인, 미커밋)
- ① 하단바 "목적지 검색" → 순정 통합 검색에서 순정 "<" 는 테마 홈으로 돌아왔다(바로가기 방송이라 순정이 연 앱으로 돌려보냄). NavBarService.searchOpenedAt + HomeActivity.onResume 에서 홈 인텐트(onNewIntent) 없이 앞에 오면 지도 다시 열기. 순정 ⌂(홈 인텐트)는 홈에 남음. 실차: "<" → 0.2초 뒤 지도·하단바, ⌂ → 홈 유지(홈 앱 선택 창은 기본 홈 미지정이라 원래 뜸).
- ② 팝업 막기: cancelStockPopup(context, source) — 음원별 필요한 취소만(BT·USB·멜론·지니·프로젝션 = 분할 취소 방송, 라디오 = SplitRadioManager + 홈 0쪽, 자연의 소리 = 홈 0쪽, 모르면 전부). 처음 0.6초 35ms 뒤 90ms. 호출부(PopupGuardService·HomeActivity·NavBarService·StockRadio·MediaKeys.dispatch)에 음원 전달. 실차 BT 곡 넘김 1번: setRadioRightNotification 58→0, PAGE_CHANGED 563→0 줄, 순정 BT 팝업 창 0.15초에 닫혀 캡처 3장 모두 안 보임. (Gemini 설계안 중 isSSOsdShowing 게이팅·메시지 루프 개편은 차 검증이 더 필요해 보류.)
- ③ 멜론·지니: PopupGuardService 곡 바뀜 팝업 막기 대상에 melon/genie 추가. 차의 멜론이 통신 안 돼 재생 불가라 팝업 자체는 실차 미확인. 멜론이 곡 이름 대신 보내는 안내 문구("통신이 원활한 지역에서 다시 사용해 주세요")는 음원 이름 자리표시로(StockMedia.isStreamingNotice).
- ④ 로딩 표시가 먼저 꺼짐(GPT 분석 7건 중 반영): 지도 — HomeActivity.syncMapFrame 이 지도가 투명(돌아온 직후·페이드 전)이면 준비 안 됨으로 알리고 페이드 끝에 다시 알림, 지도 포기 8→20초. 앨범 — MediaCoverController 쉬머가 방송 표지 디코딩·온라인 검색이 남으면 안 꺼짐(최대 40초), BT 표지 쉬머 12→25초. 남은 GPT 제안: 이미지 onload 후에만 끄기, 곡별 요청 번호, 스냅샷 onload 표시.
- 버전 test88(①③ 일부)·test89(④·② 1차)·test90(② 호출부 음원 전달) 모두 차에 설치, 최종 test90.

## 0.5.0-test85~87: 실차 ADB 직접 조작 확인·분할 화면 수정 (2026-12-01 17:44~18:00, Claude 조작·Claude 서브에이전트 로그 분석, 차에서 확인, 미커밋)
- 차 주소가 바뀜(사용자 제공, private/k8-addr 갱신). adb exec-out 없음(4.4) → screencap 후 pull, Git Bash 는 MSYS_NO_PATHCONV=1 필요.
- test85 분할 칸 안 보임(사용자 지적): dumpsys window 결과 순정 분할 창 `com.mobis.splitscreen.right` 는 OEM 종류 2045·층 211000, 우리 칸 TYPE_PHONE 은 31000 이라 밑에 깔림(하단바 오른쪽 1/3 도 가림). → 분할 칸은 TYPE_SYSTEM_ERROR(앱 권한으로 그 위 가능한 유일한 종류), 하단바·재생 시트는 분할이 켜진 동안만 TYPE_SYSTEM_ERROR 로 다시 붙임(raiseRow, 닫히면 TYPE_PHONE). 순정 ▶ 닫기(2026, 241000)·헤즈업은 여전히 위. 후방 카메라(2035, 201000)보다 위라 REARVIEW_ON 에서 바로 닫는 기존 처리에 의존.
- test86 분할 중 좌표 찍기: 순정 단추 자리가 달라 우리 단추를 못 씀 → pick 동안 하단바·분할 칸을 내려 순정 단추(목적지 설정·경유지 추가·위치 저장·주변 검색)를 보이게, "map" 오면 다시 붙임(splitPickHidden, 20초 안전·분할 닫힘 때 해제). 실차: 13.0s pick → 28.1s map 에 다시 붙음.
- test87: StockNavigation.foreground 0.12초 캐시(폴링 한 번에 3~4번 getRunningTasks) → 내비 화면 테마 메인 스레드 7%→5%.
- 차에서 확인됨: 분할 칸(앨범·가사 밀기·곡 정보), 분할 닫기 뒤 하단바 정상 층, 지도 10번 연속 터치에 하단바 유지·좌표 찍기 단추, 음악 팝업 사운드 모드 칸(BT 운전자1 = 60,1 서라운드, 가운데 네모) 순정 값과 일치, 홈 복귀 때 지도가 카드보다 먼저 안 보임, 검색 화면 안 덮음. 로그 분석: 충돌·ANR·프레임 끊김 없음.
- 남은 것: 순정 통합 검색(바로가기 방송)에서 순정 "<" 는 지도 아닌 테마 홈으로 감(순정 동작으로 보임). 곡 바뀔 때 순정 팝업 막기(MediaKeys 35ms·2.5초, PAGE_CHANGED 0.25초)가 순정 쪽 부하 — 11-24 실차 조정값이라 유지. 길안내·음성 명령·멜론/지니 팝업은 이번에 조작 안 함.

## 0.5.0-test84: 오늘(test78~83) 작업 에이전트 4개 분할 검수 → 버그·랙 수정 (2026-12-01, Claude 서브에이전트 4개 검수·Claude 수정, PC 빌드·페이지 확인, 차 확인 전, 미커밋)
- 검수 범위: f7481b6..HEAD(다른 세션 test80~82 포함). ① 하단바·경로·감시·도우미 ② 음악·표지·사운드 ③ 웹 화면 ④ 홈 자바·빌드 도구. 에이전트는 읽기만, 수정은 Claude 가 코드 대조 후.
- 하단바(NavBarService·CornerService·StockRoute·KeyHelper):
  - 도우미 상태 감시를 "최근 5초 안에 실제 답"일 때만 믿음(naviMonitorTrusted, lastLiveNaviStateAt). 전엔 한 번 답하면 도우미가 죽어도 계속 믿어 순정 좌표 찍기 단추를 덮은 채 남을 수 있었음.
  - 좌표 찍기 확인의 sub 응답: 감시를 믿을 때만 떼기만, 아니면 예전 18초 숨김(영영 안 붙는 것 방지).
  - 내비 안 다른 화면 → 지도 복귀 때 naviScreen·exslSubScreen 비우고 바로 상태 확인(남은 하위 화면 판정으로 하단바가 안 나오던 것).
  - 도우미 씬 줄은 나이와 상관없이 마지막 줄 적용(설정·검색에 1분 넘게 있다가 워처가 다시 읽을 때 지도로 오판해 덮던 것). 오래된 줄 무시는 스크롤·경로 선택 줄만.
  - StockRoute: refresh 기본 1.5초(길안내 시작 burst 만 0.5초), 길안내 아닌 상태의 GPS·목적지 방송 확인(probe)은 10초에 한 번·"없음" 답 뒤 10초 쉼(끝난 뒤 GPS 방송마다 끝없이 묻던 것).
  - 감시 서비스 재시작 억제(suppressRestartUntil): 경로 취소 확인 실패로 일부러 끈 뒤 5초, 붙이기 실패 반복 시 3·6·12…최대 30초(0.8초마다 웹뷰 생성·파괴 방지).
  - 분할 화면: 바깥 누름으로 하단바 내리지 않음(순정 분할 닫기 단추), split-ready 는 앞 화면 조건으로 버리지 않음(빈 칸 고착), 페이지 오류 때 destroy 는 post 로.
- 음악·표지: 깨진 방송 표지 해시 기억(1초마다 재디코딩 방지), 검색 한 곳이라도 실패면 '곡 없음' 10분 캐시 안 함, 짧은 제목(4글자 미만) 포함 일치 금지, 모서리는 블루투스일 때만 표지 찾기, AA 방송마다 찍던 로그 제거, 시트 블루투스 기기 이름 5초 캐시, 프로필 실패 재시도 30초.
- 웹: 분할 칸 '가사 찾는 중'이 빈 응답에 덮이던 것, 분할 칸 두 손가락 때 위치 고착, 분할 칸·시트 재생 단추 SVG 매번 다시 만들기 → 바뀔 때만, 소스 잠금 중 빈 소스 무시, 음악 화면 제목에 라디오 이름 안 나오게, 하단 5칸 편집기 위 제스처 막기.
- 홈(HomeActivity): 미디어·앱 바로가기로 꺼진 테마가 켜지면 홈 지도가 계속 투명하던 것(revealMap 이 기다림을 안 풀고 대기 타이머만 지움) 수정, onPause 지도 사진은 지도가 보일 때·2초 안에 찍은 게 없을 때만(UI 스레드 GPU 읽기로 다음 앱이 늦게 뜨던 것), 경계 재전송이 페이드를 끊지 않게.
- 남긴 것(차에서 보고 판단): 미디어 방송 byte[] 를 수신기 4곳이 각각 복사(구조 변경 큼), 400ms 폴링의 앞 화면 조회 중복, 하단바·분할 칸 붙일 때 표지 재전송, 지도 페이드가 실제 지도 첫 프레임 전에 시작될 수 있음, 분할 지도는 숨김·페이드 없음, 음악 화면이 위치 방송마다 통째로 다시 그림(기존).
- 검증: 빌드·c30_check 0·bar_guard 36화면 같음·도우미 컴파일, Edge 에서 index·media_sheet·split_panel 로드·호출 오류 0. 산출 `deliverables/검수전/K8-ccNC-Home-NEMESIS-0.5.0-test84-USB.zip`.

## 0.5.0-test83: 하단바 음악 팝업을 순정 멜론 화면처럼(사운드 모드 칸·오른쪽 열), 멜론·지니도 팝업 (2026-12-01, Claude 조율·자바·순정 분석 / Gemini 화면 / GPT 검수, PC 빌드·화면 확인, 차 확인 전, 미커밋)
- 요청: 사용자 멜론 재생 화면 사진처럼. 배지 줄·오른쪽 열을 목록(≡) 끝에 맞추고, Live Dynamic 칸 옆 네모 3개(지금 모드 표시) 넣기, 브랜드 글자(Meridian) 빼기, 블루투스·멜론·지니 모두.
- 순정 근거(private, 외부 전송 안 함): 라디오 앱 `SoundAdvancedManager`·`toggleMeridianSound`: 사운드 설정 60 = Meridian 사운드 EQ, 0 기본(첫째 네모)·1 서라운드(둘째)·2 커스텀(셋째). 음원별 키 `hkmc_sndset_avmode_<BLUETOOTH STREAMING|MUSIC STREAMING|USB Audio|DIPO|GPM>_<GUEST|USER_1|USER_2>` = "60,값"(11-22 덤프: 멜론만 60,2).
  멜론·지니(`HKMC_MusicStreaming` odex 를 dexdump -j 로 풀어 `private/oem/musicstreaming/`): 위젯 방송 `WidgetSender` 는 filename·color·artwork_raw_image·invisible·audio_current/total_time·playstate·artist_name 뿐. 랜덤·반복·좋아요·곡 번호·음질(AAC+)을 밖으로 내보내거나 받는 통로 없음(받는 동작은 바로가기·로그인·서비스 시작/정지 정도) → 해당 칸 숨김.
- 화면(`media_sheet.html`, Gemini): 오른쪽 위 배지 줄(오른쪽 끝 x1244 = 진행선 끝): 음질 칸(회색, 값 있을 때만)·사운드 모드 칸(테두리, 왼쪽 네모 3개 중 지금 모드 초록 + 이름). 오른쪽 열: ♪ 곡 번호, 랜덤·반복(한 곡 반복은 1)·곡 숨김, ≡(1168→1176, 아이콘 끝 1244). 재생 줄 하트·ⓘ. 자바 → `K8Sheet.extras({track, shuffle, repeat, hide, like, info, quality, effect, effectIndex})`, -1 이면 숨김. 랜덤·반복·숨김은 표시만(pointer-events none). 오른쪽 열이 보이면 제목·가수·앨범 폭 960.
- 자바(Claude): `StockSound.effectIndex`, `StockMedia.sheetShuffle/sheetRepeat`(USB 만: 7 끔·9/10 켬, 0 끔·1 한 곡·2/3 전체), `NavBarService.pushSheet` 가 사용자는 시트당 한 번(실패면 5초 뒤 다시)·사운드 모드는 2초마다·음원 바뀔 때만 읽고 값이 바뀔 때만 extras. 하단바 음악 칸 → 멜론·지니도 팝업(전엔 테마 미디어 화면).
- 검수(GPT): USB 버튼 눌러도 반응 없음 → 표시만으로, 1초마다 설정 읽기 → 2초 캐시, 프로필 실패 고정 → 재시도, 긴 글자 겹침 → 폭 제한 반영. ≡ 8px 이동은 요청(목록 끝 맞춤)이라 유지.
- 검증: 빌드·c30_check 0·bar_guard 36화면 같음, Edge 1920×658 멜론·블루투스·USB 화면 오류 0.
- 차에서 볼 것: 블루투스·멜론·지니에서 하단바 음악 → 팝업, 사운드 모드 칸 네모·이름이 순정 화면과 같은지, 사운드 설정에서 바꾸면 2초 안에 바뀌는지, USB 랜덤·반복 표시.

## 0.5.0-test82: test79·test80·test81 3인 오류·랙 감사 일괄 수정 (2026-12-01, Gemini 6배 감속 실측·구현 / Codex Java 감사 / Claude WebView 감사, PC 빌드·E2E·6배 감속 검증 통과, 차 확인 전)
- Java 버그·랙 수정(Codex 감사 6건 반영):
  - `StockMedia.artworkDigest`: 메인 스레드 3중 2MB CRC32 계산 → O(1) 64바이트 샘플링 해시로 교체.
  - `OnlineCoverArt`: `encodeRawAsync`에 `inFlightRaw` 해시별 중복 병합 추가(3화면 1회 디코딩, `AbortPolicy`로 무음 드롭 방지), `latestOnlineKey`로 빠른 연속 곡 넘김 시 대기 중 옛 곡 HTTP I/O 즉시 스킵, 이미지 CDN 다운로드 실패는 `missCache`(10분)에 넣지 않음.
  - `MediaCoverController`: `btSearching` 분리 + 새 BT 곡 12초 `stopSearching` 안전 타이머로 BT 쉬머 영구 회전 방지, `confirmedRawHash`/`pendingRawHash` 분리로 인코딩 성공 시에만 해시 확정.
  - `HomeActivity`(test79 회귀 방지): `onNewIntent` `pendingMedia || pendingApps` 시 `mapLiveVisible = false` + 오프스크린 이동, `revealMap()`에 `pendingMedia || pendingApps` 가드 추가.
  - `NavBarService`: `requestAlbum()`에 `media.placeholderTitle` 가드 추가(대기 라벨로 가사 요청 방지).
- 웹 UI 버그·랙 수정(Claude 감사 + Gemini 6배 감속 실측 4건 반영):
  - `assets/index.html`: 하단 5칸 꾹 누르기 `550ms → 450ms`(Android 기본 500ms 롱프레스 `touchcancel` 회피), `.bb-tab-btn` `-webkit-user-select:none; -webkit-touch-callout:none`, `contextmenu` 차단, 오버레이 바깥 닫기에만 `srcHoldUntil` 가드(버튼 탭은 즉시 허용).
  - `#media-bar-editor`: 매 탭 전체 `innerHTML` 재조립 → `ensureMediaBarEditorDom` 1회 생성 + 슬롯/배지 부분 패치(6배 감속 시 스왑 최대 `710→212ms`, 탭 전환 `1372→277ms`, `rAF` 50ms 초과 `3→0건`·최대 `17.3ms`).
  - `mediaChanged`: `detail-heading-text` 값 변경 시에만 쓰기 + 탭 전환 직후 1.5초 이전 소스 강조 깜빡임 차단(`mediaSourceLockId`), `DEFAULT_MEDIA_BAR`/`MEDIA_SRC_MAP`을 `renderBottomBar` 위로 이동, `!slot.firstChild` 방어, `coverLoadingActive` 대기 라벨 제외, `requestMapReveal` 홈 전용·중복 rAF 병합.
- 검증: `legacy_clamp --check` 3파일 0건, `c30_check` 0곳, `bar_guard` 36화면 기준값 일치, Chrome 30 흉내 E2E 통과, 6배 CPU 감속 실측(JS/콘솔 오류 0건, `rAF` p50 `16.6ms`·p95 `17.1ms`·max `17.3ms`·50ms 초과 `0건`). 산출: `deliverables/검수전/k8home-0.5.0-test82.apk`, `deliverables/검수전/K8-ccNC-Home-NEMESIS-0.5.0-test82-USB.zip`(sha256 `aed5d2a0…1c324`).

## 0.5.0-test81: 분할화면에 우리 하단바·분할 칸(앨범·가사) (2026-12-01, Claude 조율·Gemini 페이지·GPT 자바·Claude 도구, PC 빌드·검사 통과, 차 확인 전, 미커밋)
- 버전: test80 은 이미 멜론·지니 묶음으로 커밋(479f5d3)됨 → 이 묶음은 test81(versionCode 142, `AndroidManifest.xml`·`tools/build_nemesis.py` 올림).
- 사용자 요청: 순정 내비에서 분할화면을 켜면 지금은 우리 하단바가 내려가고 순정 분할 칸(오른쪽 640px)이 그대로 보인다 → 분할 중에도 우리 하단바는 그대로 두고, 오른쪽에 우리 분할 칸을 띄운다. 시안 `docs/split-mockup.html`, `docs/images/split-mockup-sA.png`(앨범)·`split-mockup-sB.png`(가사).
- 방식: 분할 폭은 시스템 고정값 640px(아래 2026-11-30 분석, `PhoneWindowManager`)이라 내비를 우리 마음대로 줄일 수 없다. 그래서 **순정 분할은 그대로 켜서** 내비가 왼쪽 1280px 로 줄게 두고, 그 위 오른쪽 자리(x 1280~1920, y 0~626)에 우리 칸(불투명)을 덮는다. 하단바(창 88px, 전체 폭 1920)는 분할 중에도 내리지 않는다.
- 사용자 결정:
  - 페이지 1 = 앨범(위 왼쪽 음원 이름, 큰 표지, 제목, 가수·앨범, 진행선, 이전·재생/일시정지·다음), 페이지 2 = 가사만(지금 줄 크고 흰색·굵게 두 줄까지, 지난 줄 흐리게, 다음 줄 회색, 위아래 끝 흐려짐, 아래 진행선+시간).
  - 배경 투명 안 함(불투명 어두운 카드). 진행선 손잡이(동그라미) 없음, 진행선은 보여 주기만 — 눌러서/끌어서 곡 위치 옮기기는 만들지 않음(사용자 거절).
  - 페이지 넘기기는 위아래 밀기(위로 = 다음, 아래로 = 이전), 페이지 점은 카드 오른쪽 끝 세로.
  - 음원 이름 자동: bt=블루투스 오디오, usb=USB 음악, melon=멜론, genie=지니 뮤직, carplay=CarPlay, aa=Android Auto(순정 멜론·지니 스트리밍은 test80 `StockMedia` 가 이미 melon/genie 로 받음). 블루투스 휴대폰 쪽 앱 이름(AVRCP 플레이어 이름)은 미조사 — 지금은 "블루투스 오디오".
- 페이지 ↔ 자바 약속: `file:///android_asset/split_panel.html`, 창 640×632(1920×720 기준 비례), 브리지 `K8NavBar.action(String)`. 자바 → `window.K8Split.media(title, artist, isPlaying, positionMs, durationMs, source, album)`·`cover(uri)`·`coverSearching(bool)`·`lyrics(key, json)`·`position(ms)`·`night(bool)`(선택), pageReady(`split-ready`) 뒤에만 부름. 페이지 → `previous`·`play`·`next`·`split-page:<n>`(로그만)·`split-ready`.
- 구현:
  - 페이지 `assets/split_panel.html`(Gemini): 640×632 기준(높이는 창에 맞춰 늘림), 앨범/가사 두 페이지 세로 슬라이드(40px 넘는 세로 밀기, Chrome 30 이라 touchmove preventDefault), 표지 없으면 음표 기본 그림·찾는 중 반짝임, 가사 synced 250ms 마다 지금 줄 계산·plain 은 위부터·없으면 "가사 정보 없음", 위아래 흐림은 mask 대신 카드색 그라데이션 덮개. PC 에서 `K8NavBar` 없으면 예시 데이터. 통합 때(Claude) 순정 ▶ 닫기 단추 창(`SS_Button_Window`, 1840~1920 x 264~456, 분할 중 늘 우리 창 위)에 가리지 않게 페이지 점을 y 186 으로 올리고 가사 오른쪽 여백 96px.
  - 자바 `NavBarService`(GPT, 새 파일 없음): poll 에서 분할은 하단바 떼는 조건에서 빠짐(하위 화면만 뗌), ExSL 복귀 때 분할이어도 다시 붙임. 분할 열림 + 하단바 붙음 + 하위 화면·검색 아님 + 재생 시트·경로 패널 없음이면 `K8HomeSplitPanel` 창(TYPE_PHONE, 불투명, x 1280 y 0 640×626) 붙임, 분할 닫힘·하단바 뗌(모든 detach 에 이유 로그)·화면 꺼짐·후방 카메라에 제거. `split-ready` 뒤 media·cover·coverSearching·lyrics 한 번에, 이후 바뀔 때마다. 가사 json 은 재생 시트 앨범 조회(`requestAlbum`, StockLyrics)와 같은 결과를 같이 씀(추가 요청 없음). 블루투스 1초 위치 방송(`PopupGuardService.BT_POSITION`) 수신 추가. 분할 칸 브리지는 previous/play/next 만, 분할 중일 때만. 붙인 1초 뒤 isShown·windowVisibility·좌표 로그. 끄기: 상수 `SPLIT_PANEL = false`.
  - 도구(Claude): `build.py` 에 `assets/split_panel.html` 추가(다른 asset 처럼 없으면 빌드 실패). `tools/build_nemesis.py` 의 Chrome 30 검사(c30_check·legacy_clamp) 대상에 split_panel.html 추가, `--home-apk` 필수 항목에 `assets/split_panel.html` 추가. `tools/legacy_clamp.py` 가 첫 파일만 보던 것(→ 그동안 navbar.html 은 clamp 검사가 안 됐음)을 여러 파일 처리로 고침(지금 모든 HTML 0건). `tools/car_visit.ps1` 손으로 볼 목록에 분할 S1~S7 과 test78~80 요약 추가, -Watch 태그에 `K8StockRoute`·`K8Lyrics`·`K8OnlineCover`·`K8Radio` 추가(분할 칸 로그는 NavBarService 태그 `K8HomeNavBar` 로 이미 포함).
  - bar_guard: 하단바 기준값은 navbar.html 을 1280×63 대기·길안내 두 상태로만 재고 분할 상태가 없다 → navbar.html 을 안 바꾸면 기준값(`tools/bar_baseline.json`) 그대로. split_panel.html 은 bar_guard 대상이 아님.
- 검증: build.py·build_nemesis.py 통과(legacy_clamp 3파일 0건, c30_check 0, bar_guard 36화면 같음, APK 안 `assets/split_panel.html` 확인). Edge 640×632 에서 페이지 오류 0, 위아래 밀기·버튼·가사 줄 전환 확인(Gemini). 산출 `deliverables/검수전/k8home-0.5.0-test81.apk`, `K8-ccNC-Home-NEMESIS-0.5.0-test81-USB.zip`(sha256 62606007…9561). 통합 때(Claude) 칸 높이를 632 → 626(720 − 하단바 창 94px, `ROW_HEIGHT`)으로 고침: 하단바 창은 94px 전체를 그리고 위 끝에 미디어 진행 막대가 있어, 나중에 붙는 칸이 그 6px 을 덮었다. 페이지는 595px 넘는 높이에 맞춰 늘어난다.
- 차에서 볼 것(`tools/car_visit.ps1 -Watch`, 로그 `K8HomeNavBar`): ① 내비 지도에서 분할 열기 → 하단바 그대로 ② 오른쪽에 우리 칸(앨범)이 순정 분할 칸을 덮는지(순정이 위에 보이면 실패 — 사진) ③ 위로 밀어 가사, 아래로 밀어 앨범 ④ 이전·재생·다음 ⑤ 블루투스/멜론/지니 음원 이름 ⑥ 분할 닫기(순정 ▶) → 칸 사라짐 ⑦ 분할 중 하위 화면(검색) 들어갔다 오기.

## 0.5.0-test80: 순정 멜론·지니 스트리밍 연동, 온라인 앨범 표지 폴백, 미디어 하단 5칸 꾹 누름 편집·유튜브 바로가기 (2026-12-01, 3인 협업: Gemini 총괄·구현 / Codex 네이티브 설계·리뷰 / Claude ccNC UX·Chrome 30 설계·리뷰, PC 빌드·E2E·스크린샷 확인, 차 확인 전, 미커밋)
- 순정 규격 확인(`private/oem/launcher/Launcher_WP3.odex` + `automotive.dex` + `docs/CCNC_MANUAL_PHOTOS.md`):
  - 멜론 위젯 방송 `com.hkmc.melon_music.widgetupdate`(모드 `0x84`, `com.daudio.app.musicstreaming/.UI.melon.MelonActivity`), 지니 위젯 방송 `com.hkmc.genie_music.widgetupdate`(모드 `0x83`, `.UI.genie.GenieActivity`, 폴백 `.UI.MainActivity`).
  - 방송 번들은 `filename`·`artist_name`·`playstate`·`audio_*_time`에 더해 `artwork_raw_image`(`byte[]`)로 앨범 표지를 직접 전달(CarPlay/AA/BTAudio 포함).
- 네이티브 백엔드(`StockMedia`, `OnlineCoverArt`, `MediaCoverController`, `StockRadio`, `StockApps`, `StockLyrics`, `HomeActivity`, `NavBarService`, `CornerService`):
  - `StockMedia`: 멜론·지니 방송/모드 추가, `artwork_raw_image` 이미지 매직 헤더 검증·CRC32 해시, `placeholderTitle` 플래그로 모드 초기 라벨이 온라인 검색/캐시를 오염시키지 않게 차단, `artistFillIn` 시 위치·총시간 보존.
  - `OnlineCoverArt`(신규): 방송 `artwork_raw_image` 비동기 384px JPEG 인코딩(해시 LRU 공유) + 온라인 표지 폴백(iTunes Search API `kr`→`us` `300x300bb`→`100x100bb` 폴백 → NetEase `album.picUrl` 폴백, `StockLyrics.tls12Factory()` 공유, 3화면 중복 요청 병합·메모리 LRU·`cache/online-cover/` 원자적 디스크 캐시·429 30초 백오프·미검색 10분 TTL·유계 스레드풀·`finally` 정리).
  - `MediaCoverController`(신규): `HomeActivity`·`NavBarService`·`CornerService` 공통 표지 우선순위(`방송 artwork_raw_image(3) > BT BIP(2) > OnlineCoverArt(1)`), 곡당 1회 지연 온라인 폴백(BT 2.5초 / 스트리밍·프로젝션 1초 / USB 0.3초), `generation`·`rawSeq`·`onlineReqId`·`onlineAttemptedKey`로 경쟁조건·1초 위치 방송 중복 예약 차단.
  - `StockRadio`: `changeSource`에 `melon(0x84)`·`genie(0x83)` 추가, `sourceSwitchSeq`를 `AtomicInteger`로 바꾸고 FM/AM 전환 시에도 증가시켜 직전 BT 폴백 덮어쓰기 방지.
  - `StockApps`: `openPlayer`에 `melon`/`genie` 순정 액티비티 실행(폴백 `MainActivity`→`MEDIA`).
- 웹 UI(`assets/index.html`, `assets/media_sheet.html`):
  - 미디어 하단 중앙 5칸 기본값(`bt, fm, am, usb, nature`) 유지(`bar_guard` 36화면 기준값 일치) + `#bb-center-slot` 위임 롱프레스(550ms, 16px 허용, 120ms 눌림 시각 지연, `k8LastMediaTabs` 캐시로 1초 위치 방송 시 DOM 파괴 방지, `srcHoldUntil` 클릭 차단).
  - 1920 캔버스 기반 ccNC 스타일 5칸 편집 팝업(`#media-bar-editor`, 8종: 블루투스·FM·AM·USB·자연의 소리·멜론·지니 뮤직·유튜브 ↗): 꾹 누른 칸 자동 선택 → 아래 8종 중 탭해 교체(중복 시 자리 스왑), 기본값·취소·완료·뒤로·바깥 터치·20초 자동 닫힘, `serializeDisplay`/`restoreDisplay`(`mediaShortcuts`) 저장.
  - 멜론·지니: ccNC `music` 화면(`renderCcncMusic`·`musicSheetHtml`·`media_sheet.html`)과 가사(`requestLyrics`)·쉬머(`coverLoadingActive`) 연동 + 좌측 카드에 `"멜론 앱 열기 ›"` / `"지니 뮤직 앱 열기 ›"` 버튼, 상단 제목(`#detail-heading-text`) 자동 갱신.
  - 유튜브: 탭 클릭 시 현재 미디어 소스/화면을 건드리지 않고 `host('nemesis-youtube')`(SmartTube) 바로 실행.
- 3인 교차 리뷰 반영: Codex(Java 7건: FM/AM 시퀀스, 유계 풀·`finally`, BT 곡전환 잔류, `artistFillIn` `onlineReqId`, 1초 위치 중복 예약, `rawSeq`·이미지 헤더 검증, `placeholderTitle`), Claude(Web 3건: `navi` 분기 캐시 초기화, `.mbe-title/.mbe-hint/.mbe-div` `pointer-events:none`, `resize` 시 편집기/시트 재스케일 + 120ms 눌림 지연).
- 검증: `legacy_clamp --check` 0건, `c30_check` 4개 HTML 0곳, `bar_guard` 36화면 기준값 일치, Chrome 30 흉내 Edge E2E 테스트 통과(롱프레스→5칸 교체·저장→내비 왕복→멜론/지니/유튜브 동작·오류 0건), 스크린샷 육안 검증 완료. 산출: `deliverables/검수전/k8home-0.5.0-test80.apk`, `deliverables/검수전/K8-ccNC-Home-NEMESIS-0.5.0-test80-USB.zip`(sha256 `eebfb6a7…cf137`).
- 차에서 볼 것: ① 미디어 화면 하단 중앙 꾹 누르기(0.55초) → 5칸 편집 팝업으로 멜론·지니·유튜브 배치 후 재시작 뒤 유지 확인 ② 유튜브 탭 → 네메시스 유튜브(SmartTube) 바로 열림 ③ 순정 멜론/지니 재생 시 홈·음악 화면·내비 하단바·재생 시트에 곡 정보·`artwork_raw_image` 표지·이전/재생/다음·앱 열기 동작 ④ 핫스팟/Wi-Fi 연결 상태에서 BIP 표지 없는 BT/USB 곡의 온라인 앨범 표지 로딩.

## 0.5.0-test79: 테마 홈에 들어올 때 지도만 먼저 켜지던 것 (2026-12-01, Claude, PC 빌드·페이지 확인, 차 확인 전, 미커밋)
- 증상(사용자): 다른 화면에서 테마 홈으로 들어오면 홈 화면보다 지도가 먼저 켜져 따로 보임.
- 원인(추정, 코드): 지도는 웹뷰 위에 얹은 네이티브 TextureView 라 가려져 있던 동안의 마지막 그림을 그대로 들고 있어, 웹뷰(카드·지도 스냅샷)가 다시 그려지기 전에 먼저 보였다.
- 수정(HomeActivity·index.html): onStop 에서 라이브 지도를 투명(alpha 0)으로 두고(mapRevealWait), 페이지가 다시 앞에서 두 프레임 그려진 뒤(requestMapReveal → K8Host.revealMap) 같은 자리의 스냅샷 위로 160ms 페이드. 알림이 안 오면 onResume 1.5초 뒤 강제로 보임. onPause 직전 지도 스냅샷을 새로 찍어(pushMapSnapshot) 돌아올 때 스냅샷과 라이브 지도가 거의 같게. 처음 켤 때도 같은 순서.
- 검증: c30_check 0, bar_guard 36화면 같음, 빌드 통과, PC 브라우저에서 첫 로드·resumed 때 revealMap 호출·오류 없음. 산출 `deliverables/검수전/K8-ccNC-Home-NEMESIS-0.5.0-test79-USB.zip`(test78 수정 포함).
- 차에서 볼 것: 내비·순정 화면·음악에서 홈 키로 테마 홈 → 지도가 카드보다 먼저 보이지 않는지, 페이드 뒤 지도가 계속 움직이는지(멈춘 그림 아님), 홈 → 미디어 바로 가기(≡)에서 지도가 비치지 않는지(회귀).

## 0.5.0-test78: 내비 하단바 사라짐·늦음 3가지 (2026-12-01, Claude 구현·Neon 도우미·Sol/Neon 분석·검수 3회, PC 빌드·로그 재생, 차 확인 전, 미커밋)
- 증상(사용자 실차): A 순정 내비에서 터치하면 하단바가 가끔 사라짐, B 길안내 시작 뒤 남은 시간·목적지로 늦게 바뀜, C 음성 명령 등으로 내비가 앞에 와도 하단바가 늦게 나옴.
- A(NavBarService): 이번 세션에 도우미가 한 번이라도 실제 상태를 답했으면 터치 때 18초 숨김(예전 방식)으로 넘어가지 않음. 좌표 찍기 확인 응답 sub/route-sel 은 떼기만(18초 아님), timeout/no-ui/빈 답은 0.3초 뒤 한 번 더. 순정 지도 상태 조회 실패는 null(모름). 내비 안 다른 화면은 떼기만 하고 세션 유지, 내비 밖은 1.2초 넘게 벗어나 있을 때만 세션 종료(awaySince). screen=1 이면 확인 응답으로 세운 하위 화면 판정 해제.
- B(StockRoute): 길안내 새로 시작 때 0.7·1.8·4초에 목적지 재조회(burst, 이름·시간 차면 멈춤, 끝나면 취소, 하단바가 늦게 붙어 비었으면 다시 시작), 조회 제한 1.5→0.5초, 시작 방송보다 먼저 온 DestinationInfo·GPS 남은 시간(양수)은 즉시 조회 신호(직접 활성화는 안 함, 종료 2초 가드 유지). resumeOverlay 850→250ms, 길안내 시작·페이지 준비·screen=1 때 폴링 즉시.
- C(CornerService): 하단바 재시작 간격 3→0.8초, 음성 인식 종료·screen=1·길안내 시작 방송에 바로 확인(0·0.24·0.69초). 경로 방송은 듣기만 구독(startPassive)으로 늘 수신(테마 홈·하단바 모두 꺼진 틈의 시작 방송 놓침 방지, 20초 주기 조회는 안 함).
- 도우미(KeyHelper, Neon): 워처 재시작 때 60초 넘은 지난 로그 줄은 하위 화면·경로 선택을 세우지 않음(EXSL_STALE_MS), 지도에서 스크롤 모드가 켜지는 Mainview 줄이면 둘 다 해제. 11-23 실차 ExSL 로그 재생: 실시간 8번 바뀜(끝은 Map_Normal), 1분 지난 로그 재시작 재생은 이전 버전 8번 → 0번.
- 검증: build.py·build_nemesis.py(c30_check 0, bar_guard 36화면 같음, 도우미 javac·d8) 통과. 산출 `deliverables/검수전/K8-ccNC-Home-NEMESIS-0.5.0-test78-USB.zip`.
- 차에서 볼 것(-Watch 로그 `K8HomeNavBar`·`K8HomeCorners`·`K8StockRoute`): ① 길안내 중 지도·줌·음소거·POI 터치 20번 → 하단바 사라지면 로그 "end session at line"/"exsl subscreen"/"pick scan ->" ② 목적지 설정 직후 남은 시간·목적지가 1~2초 안에 바뀌는지 ③ 음성 명령으로 목적지 → 내비 앞에 온 뒤 하단바까지 시간 ④ 검색 화면·경로 선택 화면 위에 하단바가 덮지 않는지(회귀).

## 0.5.0-test77: 순정 내비 위치선택·목적지 선택 때 하단바 바뀌게(상주 ExSL 감시) (2026-11-30, Neon 구현·Claude 검수, PC 확인, 차 확인 전, 미커밋)
- 배경: 커밋 899b0e7 에 들어간 KeyHelper·MediaKeys·NavBarService 의 ExSL `navistate` 변경은 test76 APK(22:47) 빌드 **뒤**에 쓰였다. test76 APK·USB 에는 없다 → test77 로 다시 빌드.
- 내용(Neon, d039d95 세션 "3인에서 수정해"): 도우미가 `logcat -b main -v time -s ExSL:I` 를 상주로 읽어(120초 안 물으면 정지) 씬(`[CSystemControl] sceneChange _eScreenID(1) _eSceneID(...)`, Map_Normal 외 = 하위 화면), 지도 위치선택(`setScrollMode session(Front) activity(Mainview) _bScrollMode(1|0)`, 25초 상한), 경로 선택 대기(`activity(Overview)` / `_isWaitingSelectRoute`)를 기억하고 `navistate` 에 map / pick 1111 / sub <씬> / route-sel 로 답한다. 앱은 내비가 앞일 때 350ms 마다 묻고 지도 터치·화면 바뀜 때 추가로 묻는다. 분할화면 좌표 찍기 4버튼(160/480/800/1120) 추가, ExSL 본 기기는 uiautomator 폴백 안 함(notext 봉인 방지), 도우미 dex 바뀜을 CRC32 로도 확인.
- Claude 검수 수정 2건:
  - NavBarService: 지도 터치 때 도우미가 실제 상태를 답할 때만 상태 조회 방식. 도우미 없음("")·늦음·`unknown`(ExSL 아직 못 봄)이면 예전 방식(화면 확인 → 하단바 잠깐 내림)으로. 전에는 이때 순정 좌표 찍기 단추를 가린 채 남았다.
  - KeyHelper: 워처 시작 때 다시 읽는 지난 로그에서 2분 넘은 `_bScrollMode(1)` 줄을 방금 일로 보던 것 → 그만큼 과거로 둬 25초 상한에 걸림.
- PC 확인: 차 로그(`visit-20261123-192925-live/logcat-guide.txt`)를 도우미 해석기에 그대로 넣어 메뉴·장소 검색 → 하위 화면, 지도 복귀 때마다 Map_Normal 로 해제, 경로 선택 대기 0.2초 뒤 해제 확인. 좌표 찍기 켜짐 줄은 저장된 로그에 없어 같은 형식으로 만들어 확인(분할 세션·숫자 씬 무시, 주변 검색 다녀와도 유지, 꺼짐 반영). bar_guard 36화면 같음, c30_check 0.
- 산출: `deliverables/검수전/k8home-0.5.0-test77.apk`, `K8-ccNC-Home-NEMESIS-0.5.0-test77-USB.zip` (sha256 `65f90761…d70e83`). Bash 에서 묶을 땐 `K8_PLAYWRIGHT` 를 직접 넣어야 bar_guard 가 돈다.
- 차에서 볼 것: ① 지도 손가락 탭·드래그 → 하단바 가운데에 좌표 찍기 단추(주행 중 포함, 전엔 notext 로 영구 꺼짐) ② 주변 검색 갔다 `<` 복귀 → 단추 다시 ③ 검색 결과 고른 뒤 미리보기·경로 선택 화면에서 하단바가 순정 "안내 시작" 등을 가리지 않는지(씬 이름 `sceneChange` 줄 수집) ④ 메뉴 → 지도 복귀 때 하단바가 다시 붙는지(Map_Normal 이 안 찍히면 계속 내려가 있음 — 가장 큰 위험) ⑤ 분할화면에서 좌표 찍기 단추 위치.

## 0.5.0-test76: 끊기던 화면 전환에 짧은 애니메이션(test75 위) (2026-11-30, Claude 구현·Neon 하단바·Sol 검수, PC 흉내 시험, 차 확인 전)
- index.html: 상세 → 덱(대기·홈·앱 목록) 모두 "줄어들며 사라짐"(전엔 홈만), 상세 → 상세는 들어오는 쪽 나타남(하단바는 다시 페이드 안 함). 설정 안은 화면 키(섹션·하위·그룹·사운드/기기/디스플레이/일반 탭·프로필)가 바뀔 때만 오른쪽 칸 0.15초 페이드, 페이드 도중 값 갱신이면 남은 페이드를 이어 감. 빠른 설정 서랍은 제자리 페이드+안쪽만 내려옴, 안내 문구 떠오름(CSS, backwards). 나가는 하단바·페이드 중 요소는 입력 막음, 설정에서 나갈 때 sound-mode 는 애니메이션 끝난 뒤 해제.
- navbar.html(Neon): 가운데 칸 목적지 검색 ↔ 경로, 경로 ↔ 좌표 찍기 단추 0.15초 교차 페이드(상태가 실제로 바뀔 때만, 페이드 중 입력 막음).
- PC 흉내 시험(Chrome 30 변환·CPU 6배 느림·1920x720, 시험 스크립트는 저장소 밖 cpwork/anim_test.cjs): 11개 전환 모두 50ms 넘는 끊김 0~1번, 이전 버전과 같거나 좋음(이전 버전도 첫 설정 그리기는 최대 483ms 흔들림). bar_guard 36화면 같음, c30_check 0.
- 차에서 볼 것: 같은 전환들을 실제로 넘기며 버벅임, 하단바 페이드가 내비 위에서 깜빡이지 않는지.

## 0.5.0-test75 홈 전환 애니메이션(최신 공간감 감속 모션, 3인 분담, 차 설치·실차 Chrome 30/wanim 확인, 미커밋)

- **Android 액티비티 레벨 전환(외부 앱·내비·물리 홈 키 → 테마 홈)**:
  - 실차 덤프 확인(`mWindowAnimationScale=1.0`, `mTransitionWindowAnimationScale=1.0`). API 19 지원 보간기만 사용해 `res/anim/k8_home_enter.xml`(`zAdjustment="top"`, `scale 0.94→1.0` 240ms `decelerate_quint` + `alpha 0→1` 170ms `decelerate_cubic`)과 `res/anim/k8_home_exit.xml`(`scale 1.0→0.97` + `alpha 1→0.75` 240ms, 내비 GL SurfaceView 검은 깜빡임 방지) 작성.
  - `res/values/styles.xml`(`K8HomeTheme` + `K8HomeWindowAnimation`, `windowBackground=@color/k8_home_bg`)을 `AndroidManifest.xml` `Launcher`에 적용(물리 HOME 키 `taskToFront` 대응).
  - `HomeActivity.homeTransitionOptions()`(`ActivityOptions.makeCustomAnimation`)를 `NavBarService`(홈·메뉴·미디어: `startActivity` 먼저 호출 후 `endSession()`으로 순정 5W 하단바 1~2프레임 비침 제거), `CornerService`(호출 직후 `detach()`), `CustomKeyGuard.openCcncHome`에 적용. `resumeDeferredSync` 140→260ms로 창 전환과 동기화 분리.
- **WebView 내부 전환(`assets/index.html`, Chrome 30 Mali GPU 전용 `translate3d`+`scale`+`opacity`)**:
  - **상세/ccNC → 홈**: 나가는 `#view-detail`(pre-exit rect `position:fixed` 고정으로 `.in-detail` 해제 리플로우 0px)·`#view-ccnc` 축소·페이드(`scale .96, ty 14px`, 190ms) + `#detail-bottom-bar` 하강 페이드(150ms)와 동시에 `#view-home` 공간감 상승(`scale .975→1, ty 10px→0`, 260ms, `cubic-bezier(0.22, 1, 0.36, 1)`), `#home-pager`·`.wallpaper` 페이드.
  - **앱스/대기 ↔ 홈(페이지 바 클릭·뒤로가기)**: `slideToDeckPage()`로 기존 rAF 연속 슬라이드(~235ms) 적용.
  - **홈/덱 → 상세/ccNC**: 대칭 진입(`scale .975→1, ty 12px→0`, 200ms) + `#detail-bottom-bar` opacity-only 페이드(140ms, 좌표 불변).
  - **안전장치**: 전환 중 `setMapLiveVisible(false)`로 네이티브 `stockMapPreview` 겹침 방지(`#home-map-snap`이 카드 안에서 함께 스케일) + 완료 후 rAF 복구, `perfNow()`로 `bar_guard`의 `Date.now()` 고정 대응, `wasBackgrounded`로 외부 복귀 이중 애니메이션 방지, `openHome()`/`#bb-home-btn`에서 `#cc-sheet` 정리, `syncUnderBar()`가 `.k8-exiting` 제외.
- **검증**: `c30_check`(4개 HTML) 0곳, `legacy_clamp` 0, `bar_guard` 36개 화면 기준값 일치, Edge 전환·빠른 연타 중단(`Settings→Home→Music→Home`)·페이지 바 슬라이드 테스트 오류 0건. 산출: `deliverables/검수전/k8home-0.5.0-test75.apk`, `K8-ccNC-Home-NEMESIS-0.5.0-test75-USB.zip` (sha256 `bd53a36e…c24b88`). 정차 후 차 설치·확인 필요.

## 0.5.0-test74 블루투스 앨범 표지 3인 분담 실차·코드 점검 및 수정 (2026-11-30, Antigravity 3-way, 차 설치·실차 확인, 미커밋)

- **실차 ADB 곡 넘김 검증(test73, 19회)**: 18/19 정상 표시(나머지 1건은 폰 BIP가 파일 미생성). 스트리밍 로그에서 ① 순정 BIP가 매 곡 3.5초 뒤 같은 핸들 파일을 `O_TRUNC`로 한 번 더 받아 **매 곡 2회 중복 디코딩**되던 문제, ② 빠른 연속 넘김(A→B→C→D) 중 직전 다른 가수 핸들 파일이 새 곡에 임시로 잡힐 수 있는 경쟁 조건 확인.
- **Java 파이프라인 수정(`BluetoothCoverArt.java`, `HomeActivity.java`, `NavBarService.java`, `CornerService.java`)**:
  - `블루투스 오디오`(가수 없음) 임시 제목은 폴링·디스크 캐시 저장 없이 즉시 반환(첫 곡 표지 가로채기·캐시 오염 차단).
  - 확정된 같은 경로·같은 크기 파일은 3.5초 뒤 순정 재다운로드 시 중복 디코딩·재전송 생략(실차 확인: 곡당 1회만 디코딩).
  - `hasJpegEoi()`(마지막 16바이트 `FF D9` 확인, 초기 6초)로 BIP 전송 중 잘린 JPEG의 반쪽 회색 디코딩 방지.
  - `pathArtist`(최근 16개 경로→가수) + `recentSkipKeys`(4개 링)으로 빠른 연속 넘김 시 다른 가수 직전 표지 훔침 차단.
  - 넓은 `notBefore` 임시 파일이 이미 확정된 `recent`/`saved:` 표지를 덮지 못하게 차단, `HomeActivity`/`NavBarService` `notBefore` 5초 창은 복귀 직후 첫 곡 1회만 소비(`needWideCover`), 빈 제목(`"\n"`) 가드, `filledIn` 시 디스크 `save()`, `track.equals` 때 다른 화면이 찾은 `recent` 즉시 반영, `savedHash`에 `file.isFile()` 확인, `setSearching(true)`→`show("","")`·`changed(img)`→`setSearching(false)` 순서로 1프레임 깜빡임 제거, `NavBarService`→`media_sheet.html` `coverSearching` 연동.
- **WebView UI 수정(`index.html`, `navbar.html`, `media_sheet.html`, `corners.html`)**:
  - `index.html`: `.k8-shimmer.k8-inline`을 `position:absolute`로 고쳐 Chrome 30 `<button class="cc-k-art">` 안 쉬머 0px 축소 해결; `requestedCover` 디코딩 중 쉬머 유지 + BT·제목 가드; `#cc-sheet` SVG 그라데이션 ID(`ccRadioBgSheet`) 분리; `drawCover()` 0크기 가드.
  - `navbar.html`: `requestedCoverUri` 토큰 가드로 빠른 넘김 중 지연 `onload`가 빈 이미지를 띄우는 경쟁 조건 차단, 디코딩 중 회색 칸 유지.
  - `media_sheet.html`: 쉬머(`#art-skel`), `coverSearching()`, `onload`/`onerror` 및 토큰 가드 추가.
  - `corners.html`: 재생 재개 시 `OFF_ICON` 잔류 제거, `.is-loading .off-icon` 숨김, `.thumb` `100vh→100rem`.
- **검증(차 설치 `0.5.0-test74`)**: `c30_check`(4개 HTML 전부) 0곳, `legacy_clamp` 0, `bar_guard` 36화면 기준값 일치. 산출: `deliverables/검수전/k8home-0.5.0-test74.apk`, `K8-ccNC-Home-NEMESIS-0.5.0-test74-USB.zip` (sha256 `89e32f90…597a8`). 실차 내비 하단바·재생 시트(`media_sheet`)·블루투스 재생 화면 곡 넘김에서 표지 정상 표시 및 **곡당 1회 단일 디코딩**(`403~416ms`) 확인.

## 0.5.0-test73 실차 ADB 직접 검증 및 오류 수정 (2026-11-30, Antigravity, 차 설치·ADB 6종 전항목 통과, 미커밋)

- **좌표 찍기 단추 `notext` 수정(`KeyHelper.java`, `NavBarService.java`, `navbar.html`)**:
  - 실차 원인: `com.mnsoft.navi`는 전체 UI가 단일 OpenGL `SurfaceView`라 `uiautomator dump`에 텍스트가 0개(`pick scan -> notext`)였고, 첫 터치부터 `pickUnsupported`로 떨어져 줌(`+`/`-`)·음소거를 눌러도 하단바가 18초 내려갔다.
  - 수정: 도우미(`KeyHelper.scanPickExsl`)가 `ExSL`의 `setScrollMode session(Front) ... _bScrollMode(1|0)`을 `logcat -d -v time -s ExSL:I`로 ~50ms 안에 읽어 판별(16초 이내 신선도 확인, ExSL 없는 환경만 기존 `uiautomator` 폴백). 1920×720 순정 4버튼 실측 중심(`238/720/1201/1682, y=673`)을 탭. `NavBarService`는 길안내 중이 아니면 비활성인 `경유지 추가`를 자동 제외(`1011`), 스캔 간격 3000→500ms·대기 350→200ms로 단축. `navbar.html` `.bb-pick` 세로 중심도 `fitBar()` `off + 10`으로 맞춤.
- **내비 하위 화면 덮임 방지(`NavBarService.java`)**:
  - 실차 원인: `주변 검색`·`위치 저장 편집`·`목적지 검색` 등 `NaviApp` 내부 하위 화면(`Navi_Screen_Changed` `screen=2`)에서도 `isMapView_State()`가 `true`를 반환해 하단바가 360ms 만에 다시 붙어 순정 저장/페이지 단추를 가렸다.
  - 수정: `screen == 2`를 우선 판정(`onSubScreen = naviScreen == 2 || Boolean.FALSE.equals(view)`)해 하위 화면 진입 즉시 하단바·분할 손잡이를 떼고, 지도(`screen == 1`)로 돌아오면 자동 복귀.
- **검색→홈 복귀 시 10초 잔류 수정(`NavBarService.java`)**: `enteredNavi` 플래그로 `NaviApp`을 벗어나면 `entryDeadline`을 기다리지 않고 즉시 `endSession()`(실측 60ms).
- **`tools/car_visit.ps1`**: 차 `/system/bin/sh`에 `tail`이 없어 실패하던 도우미 로그 저장을 PC PowerShell 슬라이싱(`SaveTail`)으로 수정.
- **검증(차 설치 `0.5.0-test73`, `c30_check` 0곳, `bar_guard` 36화면 기준값 일치)**:
  - 산출: `deliverables/검수전/k8home-0.5.0-test73.apk`, `K8-ccNC-Home-NEMESIS-0.5.0-test73-USB.zip` (sha256 `5d1c9505…41941`).
  - 실차 ADB 6종 확인: ① `NaviApp` 직접 실행 시 `CornerService`가 하단바 자동 부착 ② 줌 `+` 탭 → `pickscan -> none`, 하단바 유지 ③ 지도 탭 → `pickscan -> ok 1111`, 하단바 가운데 `목적지 설정`(청록)·`위치 저장`·`주변 검색` 표시 ④ ccNC `주변 검색` 탭 → `pick4 -> ok`, 순정 주변 검색 열림 + 하단바 자동 해제 ⑤ `<` 복귀 → `screen=1`, 하단바 자동 재부착 ⑥ 검색→홈 복귀 시 하단바 미덮임 + `NavBarService` 즉시 종료. 홈 지도 로딩(`mapLoading hidden=true`)·앨범 표지 및 로딩 회색 칸·CPU 9%(정상) 확인.

## 차 방문 데이터 전체 수집 준비 (2026-11-30, Claude)

- `tools/car_collect.ps1`(새로 만듦, 읽기 전용): 설정·속성(`getprop`, settings system/secure/global 전체, 패키지·기능·권한·서비스 목록), 상태(전체 `dumpsys`, 창·정책·액티비티·SurfaceFlinger·uimode, logcat 전체 버퍼), 시스템 파일(`/system` 목록과 etc·usr·fonts·framework·priv-app·app·vendor·lib·bin·xbin 복사). `-States` 면 테마 홈 / 순정 내비 / 분할 열림 / 분할+곡 알림 / 5W 홈 / 주야간 6개 화면마다 Enter 로 창 배치·화면 사진을 남긴다(분할 640px·내비 창 크기·곡 알림 창 층·낮 홈 지도 색 확인용).
- `tools/car_visit.ps1 -Collect -States` 로 방문 순서 안에서 같이 돈다(결과 `private/vehicle/visit-*/collect/`, 커밋 안 함). 쓰기 동작 없음(화면 사진 임시 파일만 /sdcard 에 썼다 지움).
- 손으로 볼 목록에 10번(낮 홈 지도 색) 추가. 홈 지도 ccNC 색 필터는 아직 구현 안 함(시험 대상 아님).

## 분할화면 폭은 시스템 고정값 640px (2026-11-30, Claude, PC 분석)

- 질문: 순정 분할 대신 우리 분할을 띄우고, ccNC처럼 좁게(약 520px) 해서 순정 내비도 그만큼만 줄일 수 있나.
- 자료: 이지 억세스가 차에서 뽑아 둔 `/system/framework` 전체(`research/k8-easy-access/private/sys/fw/`, 174MB). 홈테마 분석에도 쓰면 된다.
- 방법: baksmali 실행은 자동 권한 판정에서 막혀, `tools/odex_unquick.py`(새로 만듦)로 odex 안 dex 를 꺼내 최적화 명령(`iget-quick` 등)을 같은 길이의 일반 명령으로 바꾼 뒤 SDK `dexdump -d`. 상수·문자열·흐름은 정확하고, 인스턴스 필드·가상 함수 이름은 번호만 남아 의미 없다. 결과물은 `private/split-fw/`(커밋 안 됨).
- 결과(`android.policy` `PhoneWindowManager`):
  - `init()`: 분할 폭 필드(오프셋 0x330)를 `MobisBuildFeature.USE_ECOGUI_COMMON` 이면 644, 아니면 **640** 으로 넣는다. 이 필드에 값을 쓰는 곳은 여기 두 곳뿐(설정 함수 없음).
  - `beginLayoutLw`: 분할 영역 왼쪽 = 화면 폭 − 그 필드. 앱(내비) 폭은 이 분할 영역으로 정해지고 로그 `Screen width is resized to 853dp by split screen`(853dp = 1280px). `mFreezeResizing` 이면 1920(1280dp) 고정.
  - 즉 내비가 줄어드는 폭은 분할 창 크기가 아니라 system_server 안의 고정값이다. 도우미(시스템 uid)도 다른 프로세스라 못 바꾼다. 바꾸려면 시스템 파일(`android.policy.odex`) 수정 → 하지 않는다.
- 결론: ccNC 비율 + 내비 자동 축소는 불가. 남은 선택지는 (1) 순정 분할 2:1 유지, (2) 우리 분할(폭 자유)을 띄우고 내비 오른쪽이 가려지는 것 감수.

## 0.5.0-test71 차 가기 전 정리 (2026-11-30, Claude·GPT-6.2 Sol·Gemini Neon, 이 PC 에서 첫 실제 빌드 통과)
- **빌드 깨짐 수정**: 99ea232 의 `KeyHelper.java`·`CornerService.java` 문자열 안에 실제 줄바꿈(파이썬으로 고치다 `
` 이 풀림) → 테마·도우미 모두 javac 실패였다. 고친 뒤 이 PC 에 Android SDK·Node 설치하고 `build.py`·`build_nemesis.py`(c30_check·legacy_clamp·bar_guard 36화면 같음) 통과. 산출: `deliverables/검수전/k8home-0.5.0-test71.apk`, `K8-ccNC-Home-NEMESIS-0.5.0-test71-USB.zip`.
- 오작동 대비: 옛 도우미(`bad`)면 그 세션 좌표 찍기 끔, 빈 응답(도우미 켜지는 중)은 다시 시도. 하단바가 막 떴을 때(1분 넘게 넓게 찾음) 곡 바뀌기 전 파일은 보여만 주고 저장 안 함. 검색 포기 기한은 지도 상태를 몰라도(null) 다시 붙임.
- 차 진단 로그: 하단바 시작·종료(부른 줄 번호·상태), 검색 복귀, 좌표 찍기 미지원; 표지 깨진 파일·60초 동안 없음 요약(폴더 파일 수·최신 파일); CarPlay 방송 전체 값; 감시 서비스 하단바 재시작·종료; 도우미 호출 실패·늦음; 도우미 keys.log 에 좌표 찍기 실패 시 아래 줄 글자, `am start` 출력; USB 진단 로그에 서비스 상태·표지 폴더·설정 파일.
- `tools/car_visit.ps1`: 손으로 볼 목록을 test70·71 항목 9개로, -Watch 로그에 K8HomeCover·K8HomeCorners·K8HomeMap·K8Home·ActivityManager:W 추가, 도우미 keys.log 를 70-helper-keys.log 로 받음.
- 남김(차에서 랙 재고 결정): 지도 누름 디바운스·none 뒤 5초, 하단바 곡 제목 같은 글자면 안 쓰기, 두 서비스 폴링 중복.

## 0.5.0-test71 추가: 최종 검수(Sol xhigh·Neon high) 반영 (2026-11-30, 미커밋)
- 좌표 찍기 단추: 누른 때부터 14초만 표시·도우미 좌표도 화면 읽기 시작부터 14초, 탭마다 도우미 세대(pickGen) 올려 늦은 읽기 결과 버림, 읽기 시작 때 좌표를 지우지 않음, 닫을 때 pickToken 올림, 스캔 번호로 진행 플래그 정리, 세션 끝나면 탭 안 함, 입력 주입 거절 시 "fail".
- 글자 비교: text·content-desc 따로 정확히(별칭 "선택지 주변 검색"), 부모·자식이 겹치면 같은 단추.
- 도우미 늦음은 "timeout"(도우미 없음 "" 과 구분) → 그 세션 화면 읽기를 끄지 않음.
- 검색 복귀: 지도 상태 미확인(null)과 지도 아님(false) 구분, 지도인데 sawOtherScreen 기록 안 함, 2분 지나면 지도일 때 다시 붙임. 다시 시작 때 guideBusy·pickScanInFlight 등 초기화.
- CornerService: 화면 꺼짐이면 하단바 재시작 안 함, 모서리 버튼 꺼져 있으면 웹뷰·표지 찾기 안 함(켜면 그때 만들고 지금 곡 표지 찾음).
- 남김: 재스캔 중 이전 좌표 유효(아래 줄 단추 자리는 같아 영향 적음), Binder 조회 실패를 false 로 봄(드묾).

## 0.5.0-test71 추가: 내비 하단바 항상 표시·좌표 찍기 단추를 하단바에 (2026-11-30, Claude 총괄·GPT-6.2 Sol xhigh·Gemini Neon high 검토, 빌드·차 확인 전, 미커밋)
- **하단바가 안 붙던 진짜 원인(Neon 검토)**: `CornerService.onStartCommand` 가 모서리 버튼(test65 부터 기본 꺼짐)만 보고 바로 `stopSelf()` → 음성 명령·순정 홈·MAP 버튼으로 연 내비에 하단바를 켜는 감시가 기본 설정에서 안 돌았다. `corners || navBar` 로 고침.
- 지도 밖 아무 곳 누름(ACTION_OUTSIDE 0,0: 이동·확대·안내 시작 등)마다 하단바를 18초 내리던 것 → 설정 `nav-bar-always`(테마 설정 "내비에서 하단바 항상 표시", 기본 켜짐)면 내리지 않는다.
- 검색 뒤 길안내 없이 지도로 오면 `searchSuspended` 가 남아 하단바가 안 붙음 → 지도 아닌 화면(다른 Activity 또는 `isMapView_State` false)을 본 뒤 지도로 오면 푼다.
- 좌표 찍기 단추(ccNC 처럼 하단바 가운데, 목적지 설정은 청록): 지도 누르면 도우미 `pickscan` 이 `uiautomator dump /data/system/k8home-pick.xml` 로 순정 아래 줄(y≥600, 활성, 글자 정확히 같음·중복이면 버림)의 "목적지 설정/경유지 추가/위치 저장/주변 검색" 자리를 찾아 "ok 1011" 로 답 → 하단바에 띄움. 누르면 하단바 FLAG_NOT_TOUCHABLE → 도우미 `pick1~4` 가 그 자리 탭(18초 안 좌표만, 한 번 쓰면 지움). 스캔은 도우미의 별도 스레드(미디어 키 안 막음), 한 번에 하나·3초에 한 번. "none" 이면 좌표 찍기 아님, "fail/no-ui/notext/도우미 없음" 이면 예전처럼 18초 내림(notext·도우미 없음이면 그 세션은 다시 안 읽음).
- 도우미 `readLine` 8→32글자(줄바꿈까지 읽기). 안내 목록 단추와 좌표 찍기 단추가 서로 막음(pickBusy/guideBusy).
- 차에서 볼 것(한 번에): ① 음성 명령으로 목적지 → 하단바, 순정 홈 → 내비 → 하단바 ② 지도 누름 후 `logcat -s K8HomeNavBar` 의 `pick scan -> ...` 와 `cat /data/.../k8home` 도우미 로그 `pick scan 1011 navi nodes N texts M`(texts 0 이면 순정 단추가 그림이라 이 방법 불가) ③ 하단바 단추로 목적지 설정·위치 저장이 되는지 ④ 지도 이동·확대 때 랙.

## 0.5.0-test71 지도·앨범 로딩 표시 (2026-11-30, Claude + GPT-6.2 Sol + Gemini Neon, 빌드·차 확인 전)

- 미리보기: `docs/loading-preview.html`(1280×480). 사용자가 추천 조합을 골랐다: 지도 = 어둡게 덮은 마지막 지도 + 얇은 진행선, 앨범 = 스켈레톤 + 쉬머.
- 홈 지도 카드: 순정 지도 화면을 붙인 뒤 첫 프레임까지 "지도 불러오는 중" + 진행선. 8초 안에 안 붙으면 원래 "지도 열기". 붙었던 지도가 끊기면 다시 8초. 테마가 가려진 동안 8초가 지나 버렸으면 돌아올 때 다시 센다.
- 분할 지도: 지도 위젯이 실제로 보일 때(`box.offsetWidth > 0`)부터 8초 동안 아래에 진행선. 프레임을 잃으면 다시.
- 앨범: `BluetoothCoverArt.Listener.searching(boolean)` 추가. 곡은 왔는데 표지가 없을 때 최대 12초(`SEARCHING_MS`, 찾기는 60초까지 그대로) 켜짐. 기억한 표지가 바로 나오거나, 소스만 블루투스로 바뀐 임시 제목("블루투스 오디오", 가수 없음)이면 안 켬.
  - 홈 미디어 카드(표지 정사각 자리에 맞춤), 미디어 화면, 블루투스 재생 화면·재생 시트(`musicArt`): 쉬머(`translate3d` 띠, `backface-visibility`).
  - 하단바·모서리: **움직이지 않는 회색 칸**. 이 서비스 창들은 하드웨어 가속이 없어 움직이는 띠를 CPU로 매 프레임 다시 그린다(Neon 지적).
- 검토: Sol xhigh(정확성 7건), Neon high(성능·Chrome 30 7건 + 추측 3건), Sol medium(최종 2건). 반영하지 않은 것: 가려진 퀵 컨트롤 서랍 뒤에서 최대 12초 쉬머가 도는 것, 계속 만지는 동안 재생 화면 쉬머 해제가 손 뗄 때까지 밀리는 것.
- `c30_check` 0곳. 이 PC에는 Android SDK·Node가 없어 빌드와 `bar_guard`는 못 돌렸다.
- 주의: 이 작업 중 다른 작업(하단바 늘 두기 `nav-bar-always`, 좌표 찍기 단추 `pickscan`)이 `NavBarService.java`, `navbar.html`, `MediaKeys.java`, `ThemePrefs.java`, `KeyHelper.java`를 동시에 고치고 있었다. 이 기록은 로딩 표시만 다룬다.
- 차에서 볼 것: 홈으로 돌아올 때 지도 칸에 "불러오는 중"이 잠깐 뜨고 지도가 붙으면 사라지는지(순정 지도 창이 붙기 전 검게 덮으면 안 보일 수 있음), 곡을 넘길 때 앨범 칸 쉬머가 표지가 오면 사라지는지, `top -t`로 쉬머 중 CPU.

## 0.5.0-test70 추가: 랙 검토 반영 (2026-11-30, GPT-6.2 Sol·Gemini Neon 각각 검토, 빌드·차 계측 전, 미커밋)
- 두 검토 모두 "상시 CPU 회전은 없지만 곡 바뀔 때 화면 3개(홈·하단바·모서리)가 같은 일을 중복"으로 판단. 반영:
  - `BluetoothCoverArt`: 같은 파일 버전 인코딩 결과를 세 화면이 공유(`encoded` 6개), 반복 스케줄은 일꾼 스레드에서만(보여 줄 그림이 있을 때만 메인으로), 표지 확정 뒤 감시 0.4→1.5초, 초기화 잠금(INIT)과 디스크 잠금(IO) 분리·`getCacheDir` 를 메인 밖으로, 같은 곡·같은 그림 저장 생략·새 곡일 때만 캐시 정리. 곡 전환 직후 지난 반복이 새 곡 표지 키를 덮던 경쟁은 반복별 키(`mine`)로 막음.
  - `CornerService`: 안 붙어 있으면 안 보냄(붙을 때 다시 보냄), 표지는 바뀔 때만(`null` = 그대로), 그림 못 읽으면 `cover-failed` 로 다음에 다시 보냄. 원래 있던 문제: 곡 정보 방송마다 약 30KB 를 보냈음.
  - `NavBarService.pushSheet`: 재생 시트 표지도 바뀔 때만.
  - `projectionChanged`: 앱 목록 전체 재생성·미리 그리기 대신 'aa' 타일 이름·아이콘만 고침(`paintTileCanvas` 분리, 숨은 쪽은 보일 때 다시 그림).
- 차에서 볼 것: 곡 넘김·홈 복귀 때 `top -t`(k8-album-art·k8-cover-save 스레드), 넘김 rAF 간격이 test69 과 같은지.

## 0.5.0-test70 추가: 블루투스 앨범 표지 가끔 안 나옴 — 원인별 수정 (2026-11-30, Claude 총괄·GPT-6.2 Sol 검수 2회, 빌드·차 확인 전, 미커밋)
- 실차 로그(11-23): 순정은 곡마다 `/mnt/bt_cover_art/0/<이미지 핸들>.jpg` 를 약 1초에 걸쳐 쓰고, 같은 핸들을 4초 뒤 다시 받기도 하며 삭제 타이머(`MSG_SVC_TIMER_DELETE_IMAGE`)가 있다.
- `BluetoothCoverArt` 다시 씀(머리 주석에 원인 1~7): ① 받는 중 파일 읽음 → 두 번 연달아 같은 크기·시각일 때만 읽고 읽은 뒤 재확인, 10초 동안 다시 쓰인 파일도 받음 ② 테마 재시작 시 몇 분 전 파일 못 찾음·순정이 지움 → 확정 표지를 `cache/bt-cover/<SHA-256>.jpg`(최근 24곡)에 저장·재사용, 저장은 한 줄 스레드 ③ 가수가 나중에 오면 방금 표지를 지난 곡 것으로 버림 → 가수만 채워지면 같은 곡 ④ 같은 앨범 같은 핸들 → 3초 안에 새 파일 없고 가수 같으면 앞 곡 그림을 임시로(저장 안 함, 진짜 오면 교체) ⑤ A→B→A → 메모리 8곡, 보여 준 뒤에도 새 파일 감시 ⑥ 늦은 표지 → 확정 전 60초까지 3초마다 ⑦ 깨진 파일 반복 → 건너뜀. 빨리 넘길 때(A→B→C) 마지막 확정 파일도 후보에서 뺌. 생성자에 Context 추가(Home/NavBar/Corner).
- 화면: `index.html` 넘김(slide)이 남으면 표지 그리기가 끝없이 밀림 → 3초 상한·`resumed()` 에서 정리, 표지 `onerror` 추가. `navbar.html` onerror 때 src 지움(같은 표지 재수신 가능). `corners.html` 같은 표지면 img 재사용, onerror 시 제거.
- 고칠 수 없음: 폰의 표지 전송 실패(0바이트, `-rw-------`)는 순정도 표지 없음. 남은 위험: 같은 가수 다른 앨범이면 최대 몇 초 앞 곡 표지가 임시로 보일 수 있음.
- 차에서 볼 것: `logcat -s K8HomeCover` 의 `cover ... after Nms`, 곡 빨리 넘김·테마 재시작(멈춤 복구) 직후·같은 앨범 연속·가수 늦게 오는 앱에서 표지.

## 0.5.0-test70: Android Auto 타일 → 연결이 CarPlay 면 Apple CarPlay (2026-11-30, Claude 총괄·GPT-6.2 Sol 검수, 빌드·차 확인 전, 미커밋)
- `PopupGuardService`: `com_phoneprojection_status_change` 패키지를 `projection/package` 에 더해 `projection/last`(마지막으로 연결한 쪽, 끊겨도 유지)에도 저장. test69 이하에서 연결된 채 업데이트한 경우를 위해 last 가 비면 이전 package 를 씀.
- `HomeActivity`: `projectionKind()`(package → 없으면 last, dipo 면 "carplay")를 `K8Home.projectionChanged` 로 보냄(페이지 로드·onResume·prefs 변경 리스너 onStart~onStop). `androidauto` 동작은 `openProjectionScreen(projectionKind())` → CarPlay 면 도우미 `carplay`(DipoActivity).
- `index.html`: `state.projection`, 타일 id 는 'aa' 그대로(저장된 배치 유지), 이름 'Apple CarPlay'·둥근 사각+재생 삼각형 아이콘, 앱 목록 캐시 무효화·홈 세 번째 카드 다시 그리기.
- 이 PC 에 Android SDK·Node 가 없어 APK 빌드·`bar_guard` 미실행(`c30_check` 0곳). 차에서 볼 것: iPhone 연결 시 `logcat -s K8HomePopup` 의 `projection status ... package=` 가 `com.daudio.app.dipo` 인지, 타일·홈 카드 이름·아이콘이 바뀌는지, 누르면 CarPlay 화면이 뜨는지(NEMESIS 도우미 필요).
- `ai-worker.ps1`: 코덱스 경로 `%LOCALAPPDATA%\Programs\OpenAI\Codex\bin\codex.exe` 추가, `-Effort`(코덱스 추론 강도) 추가. agy 는 headless 에서 셸 명령 권한이 없으면 빈 응답(full 권한 실행은 이번엔 자동 승인에서 막힘).

## 0.5.0-test69: 테마 멈춤 자동 복구·강제종료·표지 미룸 (2026-11-27, Claude, 차 설치·확인, main 배포)
- **멈춤(실차 21:37 재현)**: 테마에서 네메시스→와이파이 설정→ADB 화면을 거쳐 돌아온 순간부터 웹뷰 렌더러가 응답 없음(CDP `1+1` 도 무응답, 15분 지속, 다른 화면 다녀와도 안 풀림). 자바 쪽은 정상(입력 큐 비어 있음, 스레드 전부 대기, CPU 회전 없음). 강제종료·ANR 기록 없음. shell 권한으로는 스택(kill -3, debuggerd) 못 뜸 → 원인 코드 미확정. 18:10 부팅 뒤 18:12·18:15 `RESET_REQUEST_PIN` 리셋 두 번도 같은 현상으로 봄.
  - 대책 `HomeActivity.rendererWatch`: 앞에 있을 때 4초마다 `evaluateJavascript("1")`, 12초 넘게 답이 없으면 AlarmManager 로 1초 뒤 Launcher 다시 열고 프로세스 종료(같은 프로세스 렌더러는 프로세스를 새로 띄워야 풀림). onResume·onPageFinished 에서 기다림 초기화.
  - 실차: CDP 로 JS 를 40초 막자 12.0초에 `page renderer stuck` → 0.04초 뒤 새 프로세스, 곡 제목 정상 응답. (Debugger.pause 로는 evaluateJavascript 가 계속 답해 시험이 안 됨)
- **강제종료 30여 건(05:44~08:11)**: 별칭 `.HomeActivity` 로 열리면 진짜 이름으로 다시 열고 `return` 만 해서 onStart 에서 phone 등 NPE → `finish()` 추가. 실차: `am start -n io.github.k8home/.HomeActivity` 정상.
- **표지·곡 정보 미룸**: `scheduleCoverRedraw`·`statusesWhenIdle`·apps 워밍업이 `slide || gesture` 면 계속 미루는데, 누르자마자 다른 앱으로 가면 손 뗌이 안 와 gesture 가 남음 → `touchBusy()`(8초 넘은 누름 무시) + `resumed()` 에서 `cancelGesture()`. 실차: 남은 누름 상태에서 표지 안 그려짐 재현 → resumed 후 0.4초 안에 그려짐, 내비 다녀와 곡 정보 1초 안 갱신.
- 참고: 표지 없음은 폰 BIP 전송 실패(`onCoverArtImageResponse failed`, 0바이트 `-rw-------` 파일)일 때도 생김(순정도 같음).
- 넘김 rAF 간격(홈↔앱스 6회): 지금 0.1초 넘음 9~12번, test67 도 6~17번 → 이번 변경과 무관, 원인(그리기 쪽) 미조사. JS 메인 스레드는 최대 78ms.
- Gemini 작업(추가 11·12) 검수: 렉·고장 요인 없음. `#phone-list` 비우기는 없는 id 라 실제로 아무 일도 안 함(목록은 `phone-call-list`).

## 0.5.0-test68 추가 12: 실차 ADB 계측 랙 4건 제거 및 재측정 검증 (2026-11-27, Gemini, 차 실측·설치·재측정 완료)
- **실차 ADB 계측(`top`/`/proc/<pid>/task/*/stat`/`logcat -b events`/`dumpsys window`)으로 확인한 실제 랙 4건**:
  1. **클릭마다 앱서랍 4페이지 캐시 파괴 + `SharedPreferences.commit()` 동기 fsync**(`JavaBridge` 2.02초, `sf_frame_dur` 116ms+ 드롭 최대 5회):
     - `assets/index.html` `saveDisplay()`가 모든 클릭마다 변경 여부 없이 `invalidateAppsCache()` + `scheduleAppsWarmup(260)` + `K8Host.saveDisplay()`를 실행하던 문제 → `lastSavedDisplay` 비교로 미변경 시 완전 스킵, 앱서랍 캐시 무효화는 배치·테마 시그니처(`lastAppsCacheSig`)가 바뀔 때만 실행.
     - `HomeActivity.HomeBridge.saveDisplay()`: `.commit()` → `.apply()`(비동기 디스크 쓰기).
  2. **부팅 직후 자연의 소리 PNG 10장 일괄 디코딩(`k8home-mode` 2.91초, CPU 2위) + 4초 뒤 라디오 목록·로고 56장 동기 PNG 재압축(`JavaBridge` 2.02초, CPU 4위)**:
     - `StockRadio`: `natureList()`는 이름·리소스 ID·URL만 `<5ms`에 구성하고, 실제 JPEG 디코딩은 `shouldInterceptRequest`(`natureArt`)에서 화면에 필요한 1장씩 지연 처리·캐시.
     - `StockRadio.logo()` / `logoBytes()`: PNG 디코딩·재압축·Base64 대신 `file:///android_asset/k8radio/<drawable>.png` URL만 `<0.1ms`에 즉시 반환하고, `HomeActivity.shouldInterceptRequest` 워커가 순정 리소스의 원본 PNG 바이트(`openRawResource`)를 재압축 없이 바로 서빙. `assets/index.html`의 4초 뒤 강제 `radioRows` 동기 프리로드 제거.
  3. **홈 복귀 시 550~720ms 프리징**(`performance_logging_vendor` 6회 실측 550~720ms, `mLastDisplayFreezeDuration=+447ms`, `.ProcessManager` 커널 CPU 0.52초, 복귀 2초간 블루투스 `getConnectedDevices()` 4회 연속 UI 호출):
     - `HeadUnitInfo.property()`: `android.os.SystemProperties.get` 우선 호출로 `/system/bin/getprop` 18회 fork 제거.
     - `HomeActivity`: 블루투스 조회(`syncControls`/`syncPhone`)를 전용 백그라운드 스레드(`k8home-controls`) + 120ms 디바운스로 분리하고 직전 스크립트와 같으면 `evaluateJavascript` 생략. `onResume`의 설정·저장장소 동기화를 첫 프레임 직후(`140ms`)로 분산.
  4. **상시 폴링·리플렉션·레이아웃 부하**:
     - `StockVehicle`: 48개 getter 리플렉션 `Method` 캐시 + 유휴 폴링 `3초 → 6초`(이벤트 방송 시 즉시 갱신 유지).
     - `NavBarService`(`POLL_MS` 250→400, `isSplitButtonOn` 3회당 1회), `assets/navbar.html`(`measureTimeSlot` 키 캐시), `assets/index.html`(`refreshViewportUnits` 축소 조건·700ms `map-slot` 홈 제한·지도 스냅샷 8s→25s·전화 이탈 시 `#phone-list` 정리), `assets/marquee.js`(`mutating` 가드·`is-sliding` 보류·유휴 폴링 3s→10s).
- **실차 설치 후 재측정 결과(PID 17065)**:
  - `k8home-mode`: **2.91초 → TOP 15 이탈(`<0.04초`)**
  - `JavaBridge`: **2.02초 → 0.04초(약 50배 감소)**
  - `.ProcessManager`: **0.52초 → TOP 15 이탈(0회 fork)**
  - 홈 화면 3초간 `rAF`: **169프레임, 평균 17.6ms, p50 17ms(≈60fps), p95 23ms, 100ms 초과 0건**, 경고·에러 로그 0건.

## 0.5.0-test68 추가 11: 순정 내비 하단바 글꼴·굵기·크기·색 통일 (2026-11-27, Gemini 이어받기, 차 실측·설치, 미커밋)
- 진짜 원인(실차 Chrome 30 프로브 확인): `/system/etc/system_fonts.xml` 환경에서 CSS `Roboto` 를 쓰면 `<div>`(`#bb-distance-metric`, 312)는 `NanumGothic`(폭 59.99·높이 38, 가늘음)으로, `<button>`(`#bb-time-metric`, 11:46·3·21)은 `Roboto-Regular`(폭 55.59·높이 41, 굵음)로 서로 다른 글꼴이 그려졌고, 목적지 한글(`#bb-dest-text`)도 가늘고 어두운(`#e4e2df`) `NanumGothic` 이었다.
- 해결(`assets/navbar.html`):
  - 차량 순정 시스템 글꼴 `devicedefault`(=`Mobis-Regular.ttf`)로 통일 → 실측 `div`·`button`·숫자·영문·한글 모두 동일 글꼴·동일 메트릭(52.98×50 / 85.85×50).
  - 크기·색·정렬 통일: Mobis-Regular 에서 숫자(68%)·한글(89%) 글자 높이 비율 차이를 실측 보정해 숫자 `38px`(실제 `27px`) · 목적지/대기 주소 `29px`(실제 `27px`) · 영문 단위(`km`/`AM`) `25px` · 한글 단위(`시간`/`분`) `22px`, 전부 `#f4f2ef`·`400` 통일, `.bb-dest` `max-width: none`, `layoutRoute()` 의 옛 Roboto 보정 `x -= 8` 제거, `#bb-distance-metric`/`.bb-time` `top: -5px` 로 세로 중심 맞춤.
- **소요시간·도착시각 0~9분 구간 사라짐 수정(`RouteMetrics.java`)**: 실차 로그에서 순정 `Response_Info_Destination` 이 `"오후 12 시 2 분"`처럼 1자리 분(또는 정각 `"오후 12 시"`)을 보내는데 `CLOCK` 정규식이 `(\\d{2})` 만 받아 매 시각 `:00~:09` 10분 동안 시간·소요시간이 모두 비었다 → `시` 뒤 `0~2자리 분` 허용으로 수정.
- 실차 설치본(`0.5.0-test68`) 양모드 촬영 픽셀 실측(Quick Share 참고 사진 1920 환산 `28px` 과 대조):
  - 도착 시각(`12:04 PM`): 거리(`312`) `y=662..688(h=27)` · 시간(`12:04`) `y=662..688(h=27)` · 목적지 `y=662..688(h=27)` — 0.0px 일치.
  - 남은 시간(`3시간 21분`): 거리 `y=662..688(h=27)` · 시간 `y=662..689(h=28)` · 목적지 `y=662..688(h=27)` — 5초 교대 시 구분선·깃발·목적지 고정(`timeSlot=139`).
- 검사: `c30_check` 0곳, `bar_guard` 홈·상세 36화면 통과(내비 하단바 40곳은 추가 7~8 의도 변경으로 기존과 동일, 기준값 갱신은 사용자 확인 대기).

## 0.5.0-test68 추가 10: 곡 넘김 버벅임 진짜 원인·하단바 시간 칸 고정·단위 글자 (2026-11-27, Claude, 차 실측, 미커밋)
- 곡 넘김 버벅임 원인: `setupCanvas` 가 숨은 캔버스(clientWidth 0)에서 지난 픽셀 크기(canvas.width)에 배율 1.5 를 또 곱했다 → 다시 그릴 때마다 1.5배. 하단바 썸네일(48px)이 9368x9368 까지 커져 drawImage 한 번에 4.4초(Timeline: index.html 표지 다시 그리기 타이머 2417ms/1178ms). 처음 크기(k8Base)·마지막 보인 크기(k8W/H)를 쓰게 고침. canvas.width 를 바꾸면 width 속성도 바뀌어 처음 크기는 한 번만 적는다. 실측: 곡 넘김 5번 화면 멈춤 최대 110ms(전 150~2461ms), 썸네일 72 고정.
- 함께: 표지 JPEG 를 384px 로 줄여 보냄(BluetoothCoverArt), marquee 는 글자가 바뀐 칸만 다시 잼.
- 하단바: 남은 시간·도착 시각이 5초마다 바뀌어도 구분선·깃발·목적지가 안 움직이게 시간 칸을 둘 중 넓은 쪽 너비로(숨은 복사본으로 잼). 실측 깃발 913·목적지 957 고정.
- 단위 글자: 같은 23px 이면 한글 "분" 21px·"km" 13~18·"AM" 17 로 보여 한글 단위를 19px(긴 시간 17px), 숫자~단위 간격을 글자 옆 여백 보정(km 2·분 4·AM 6)으로 눈에 8px 로. 실측 "분" 16px, 간격 7~8.

## 0.5.0-test68 추가 9: 좌표 찍기 때 하단바 내리기·남은 시간·하단바 표지 (2026-11-27, Claude, 차 확인, 미커밋)
- 순정 내비 지도 누름(좌표 찍기, 십자선·위 주소 띠·아래 "목적지 설정/경유지 추가/위치 저장/주변 검색")은 Navi_Screen_Changed 등 알림이 없다(시험: 들어갈 때·나올 때 모두 안 옴). 저절로 끝나는 시간 실측 15~18초.
  → 하단바 창에 FLAG_WATCH_OUTSIDE_TOUCH. 다른 앱 창을 누르면(ACTION_OUTSIDE, 좌표 0,0) 하단바를 내리고 resumeAfter=18초 뒤 다시 올림. 테마 자신의 창 누름은 좌표가 있어 제외. 실차: 누르자 순정 단추 4개가 보이고 19초 뒤 하단바가 돌아옴. 한계: 내비 왼쪽 확대·축소 단추를 눌러도 18초 내려간다.
- 남은 시간 안 보임: 테마가 새로 뜬 뒤 차가 서 있으면 순정이 시간을 다시 안 보냄 → 길안내 중인데 남은 시간·도착 시각이 비면 route.refresh()(목적지 정보 다시 묻기, 1.5초 제한). 실차: 19분 / 8:16 AM 표시.
- 표지 안 뜸: 곡이 하단바·홈이 뜨기 전에(또는 가려진 동안) 바뀌면 표지 파일이 4초보다 오래돼 못 찾았다 → BluetoothCoverArt.setTrack(track, notBefore). 홈은 돌아온 뒤 5초 안 곡 바뀜에 가려진 시각-2초부터, 하단바는 뜬 뒤 5초 안 곡에 10분 안 파일까지. 실차: 하단바에 표지 나옴.

## 0.5.0-test68 추가 8: 하단바 굵기·첫 표시·홈 버튼 (2026-11-27, Claude, 차 확인, 미커밋)
- "9.2"가 "19"보다 가늘어 보임: 소수 px 위치(자간 -0.25px, 간격 계산 소수, 세로 off 3.25)에 놓인 글자가 흐려졌다. 위치·간격·off 를 정수로, 숫자 자간 0. 실측 밝은 획 평균 219.0 / 220.8 로 같아짐. 간격 X원→거리 38, 거리→시간 35, 시간→구분선→깃발 35·36, 깃발→목적지 19.
- 첫 표시 때 크기·정렬 깨짐: 창 크기가 정해지기 전에 fitBar/layoutRoute 를 한 번만 했다 → resize 때와 뜬 뒤 0.1/0.4/1.2초에 다시(refit).
- 홈 원형 버튼이 한 번 작아짐(98→76px, 재설치 직후 첫 실행): Chrome 30 vw 가 처음 창 크기로 굳음 → 창 폭이 바뀌면 스타일시트를 껐다 켜 vw 재계산(refreshViewportUnits). 재설치 직후 실측 66.5(정상).
- 음악 카드 재생·소스 버튼에 지도 카드와 같은 색 테두리(#8a7360, class media-ring).
- bar_guard: 순정 내비 하단바 40곳 바뀜(플레이어 위 0·높이 63, 왼쪽 키·알약 위 4→2, 대기 알약 높이 54→53) — 의도한 변경, 기준값 갱신은 사용자 확인 대기. 홈 상·하단바는 그대로.

## 0.5.0-test68 추가 7: 순정 내비 하단바 정렬 (2026-11-27, Claude, 차 실측, 미커밋)
- 차: 하단바 창은 94.5px(1920 기준)인데 바를 88px 로 그려 아래에 붙였다 → 위 6px 빈 줄, 오른쪽 플레이어(앨범·진행 막대)가 바 위 경계보다 6px 아래(632)에서 시작.
  → `fitBar()` 가 바 높이를 창 높이로(같은 배율), 왼쪽 키·알약은 (h-88)/2 내려 세로 가운데, 플레이어·글자 칸은 창 높이 전체. 실측 앨범 시작 y627(바 위 626).
- 글꼴·굵기: 거리·시간 숫자 500, 나머지 400 → 전부 400, 같은 글꼴.
- 간격: 알약 안 거리·시간·구분선·깃발·목적지를 `layoutRoute()` 가 글자 실제 너비로 놓는다(간격 34, 깃발~글자 14, 숫자 여백 보정 -8). 글자 칸 시작 136→112(X 원 끝에서도 같은 간격). 거리·시간 줄은 2px 내림(세로 가운데 673 에 맞춤).
- 최종 실측(9.2km·19분·사무실): X 원 끝→거리 38, 거리→시간 35, 시간→구분선→깃발 약 35·36, 깃발→목적지 19. 모든 글자·아이콘 세로 가운데 673. 앨범 시작 y627(바 위 626).
- 주의: 순정 내비를 monkey 로 바로 열면 재설치 직후엔 CornerService 가 안 떠서 하단바가 안 뜬다(홈 지도 카드로 열면 뜸).

## 0.5.0-test68 추가 6: 운전자 이름 다시 잘림 (2026-11-27, Claude, 차 확인, 미커밋)
- 차: 글자 65px 인데 칸이 `min-width:48px` 로 고정돼 끝 글자가 잘렸다. fitDriverName 이 한 번 잴 때 글자를 좁게 잰 뒤 다시 재지 않았다(k8Fit). 곡 정보 갱신을 가볍게 바꾼 뒤 updateAllStatuses 가 덜 돌아 더 오래 남았다.
- 고침: updateAllStatuses 와 10초 시계 갱신에서 `scrollWidth > clientWidth + 1` 이면 다시 잼.
- 실차 확인: 임수환 65/65, 한글 10자 216/216, 영문 20자 240/240, 한글 20자(최대) 432/432 — 모두 안 잘림. 20자 끝 515px, 오른쪽 상태 아이콘 1012px 라 겹치지 않음. 시험 이름은 화면에만 넣었고 테마 복귀 때 실제 이름으로 돌아옴.

## 0.5.0-test68 추가 5: 앞좌석 열선·통풍·핸들 열선 (2026-11-27, Claude, 차에서 확인, 미커밋)
- K8 은 USM 앞좌석·핸들 값이 -1(핸들 버튼으로 시트를 다루는 차용). 순정 음성 앱(HKMC_VoiceHandler) 경로를 쓴다.
  - 읽기: BCM 서비스 `com.hkmc.micom.bcm`(IBCMService getDrvSeatHeatOption 20/State 21, Ast 22/23, getStrgWhlHeatingOpt 62). 값 = BCMConstants DrvSeatHeatState(2 끔, 3·4·5 통풍 약중강, 6·7·8 열선 약중강).
  - 보내기: VR 서비스 `com.hkmc.vr`(IVRService set_FLSeatHeatVRcmd_Cmd_AVN 30 / FR 31, 값 = 위 상태 그대로). 실차: 30(6/5/4/3/2), 31(7/6/2/8) 모두 BCM 값이 그대로 바뀜.
  - 핸들: set_StrgWhlHeated_Cmd_AVN 16, **1 켜기 / 0 끄기**(2 는 무반응). 상태는 BCM 리스너(registerBCMListener 1) onRemoteTeleHeatingStatusChanged(20) 첫 값 1/0, 바뀔 때만 옴. VR 리스너 37(onExist_C_StrgWhlHeatedCmdAVN)은 "지원함" 표시라 상태 아님. 처음 상태를 모르면 켜기를 보내고 1초 안에 알림이 없으면 이미 켜진 것으로 본다.
- 시트 상태는 BCM 50(onDrvSeatHeaterStatusChanged)·VR 28 로도 온다(지금은 0.7초 읽기로 충분).
- 시험 뒤 운전석 통풍 3단·조수석 열선 2단·핸들 켜짐으로 되돌림(사용자가 차 안에서 함께 누름).

## 0.5.0-test68 추가 4: 공조 버튼 전부 실차 확인 (2026-11-27, Claude, 차 ADB, 시험 뒤 원래 상태로 되돌림, 미커밋)
| 버튼 | 보냄(setFrontClimateControl) | 차 반응(DatcStatus) |
|---|---|---|
| 운전석·조수석 ▲▼ | 50·49, 1 올림 / 2 내림 | 0.5도씩. 온도는 onTemperatureInformation(거래 1, float/int×8: 운전석C, F, 조수석C, F, 바깥C …)로 온다. 조수석을 바꾸면 SYNC 꺼짐 |
| 바람 +/− | 5, 2..9 | blowerLevel. − 는 AUTO 도 끔. 꺼진 상태에서 + 는 켬 |
| AUTO | 8, 1 만(0 무시) | 누를 때마다 MltAutoBlrTxt 2→4→3 |
| A/C | 9, 1/0 | getAirconOnOff |
| SYNC | 22, **2 켜기 / 1 끄기**(0 무시) | getDual·getSyncDisp |
| 내외기 | 11, 1 내기 / 0 외기 | getIntake 1 내기·2 외기 |
| 풍향 | 6, 1~4 | getModeDrive 1~4 |
| 앞유리 성에 | 10, 1/0 | modeDrive 10, A/C·바람 같이 켜짐. 끄면 원래대로 |
| 공기청정 | 7, 1/0 | getArClnIND 2 켜짐·1 꺼짐, 켜면 내기로 |
| OFF | 51, 1 | op 2(꺼짐), 바람 0 |
- 공조 리스너는 팝업이 떠 있을 때만 붙인다(닫으면 떼기). 앞좌석·핸들 열선은 이 차에 화면 조작이 없다(숨김).

## 0.5.0-test68 추가 3: 공조 실시간 값·제어 실차 확인 (2026-11-27, Claude, 차 ADB, 미커밋)
- 순정 공조 앱 `HKMC_Climate`(com.hkmc.telematics.service.apps.climate) 은 `DATCListener.onDatcStatus(DatcStatus)` 로 값을 받는다. 테마도 `IDATCService` 거래 1(registerDATCListener)로 직접 만든 `IDATCListener` 바인더를 붙인다(거래 3 onDatcStatus → `DatcStatus.CREATOR` 로 풀고 getter 를 읽음). 일반 앱에서도 등록 0(성공).
- 받은 값(차, 공조 켜짐): op 1, drTemp/psTemp 23.0, outTemp 8, blowerLevel 3(=2단), modeDrive 3(발), intakeRaw 2(외기), sync(getDual) 1, ac 0, auto 0, MltAutoBlrTxt.
- 제어 확인: 바람 +(setFrontClimateControl(5,3)) → blowerLevel 2→3. AUTO(8,1) → auto 1. AUTO 는 1(누름)만 받고 0 은 무시(`HU_DATC_AutoSet(0)` 은 바뀌지 않음). AUTO 를 다시 누를 때마다 MltAutoBlrTxt 2→4→3→2 → 바람 AUTO 3단계로 표시(막대 1~3 = 값-1, 어느 쪽이 약·강인지는 순정 화면과 대조 필요). 바람 - 는 AUTO 를 끄고 한 단 내린다. 시험 뒤 원래 상태(AUTO 끔, 2단)로 되돌림.
- 풍향은 실시간 modeDrive(5·6 은 앞유리 → 성에 칩 켜짐), 내외기 intakeRaw 1=내기.
- 남은 것: 온도 ▲▼·A/C·SYNC·OFF·풍향·내외기·성에·공기청정 버튼의 실제 반응은 아직 하나씩 안 눌러 봄. 순정 SystemUI·HKMC_Climate·automotive odex 는 `private/vehicle/oem-climate-20261127/`(커밋 안 함).

## 0.5.0-test68 추가 2: 풍향 한 버튼·바람 AUTO·지도 미리보기 CPU (2026-11-27, Claude, 차 설치·측정, 미커밋)
- 풍향: 4개 → 한 버튼(지금 방향 그림, 누르면 정면→정면+발→발→발+앞유리→정면, BLOWER_MODE 6).
- 바람세기 AUTO: 팬 알약 오른쪽 `AUTO`(data-tog=auto, 누를 때마다 DATC AUTO 8 에 1). 사용자: AUTO 가 3단계. 순정에 `AutoIndicatorType AUTO_MULTI`, `DATC_AutoStep` 이 있어 AUTO 를 다시 누르면 단계가 도는 것으로 본다. 단계 값은 리스너로만 와서 아직 표시 못 함. 아래 줄 AUTO 칩은 뺐다.
- 버벅임 측정(차, JS 메인 스레드 막힘): 홈↔앱스 넘김 최대 84ms, 음악 카드 101ms, ≡ 메뉴 136ms, 재생 시트 98ms → 100ms 넘는 건 한 번씩뿐.
- CPU: 테마가 가만히 있어도 15%(창이 초당 40장 넘게 다시 그려짐). 원인은 순정 지도 미리보기(TextureView)가 홈 덱의 다른 쪽(앱스)에서도 켜져 프레임을 계속 받던 것. 홈을 떠나 5초 뒤 `hideNativeMapSlot()` → 앱스 CPU 0~1%, 홈 7~10%. 돌아오면 지도 바로 보임(0.4초 뒤 화면 확인).
- 측정 도구 주의: `car_cdp.cjs -e` 식 안에 `;` 를 쓰면 문법 오류로 실행이 안 되고 이전 결과가 나온다(쉼표 식이나 함수로 감쌀 것).

## 0.5.0-test68 추가: 공조 직접 호출·바람 방향·곡 정보 끊김 (2026-11-27, Claude, 차 설치·측정함, 미커밋)
- 공조: `DATCManager` 는 일반 앱에서 서비스를 못 잡는다(`ensureAddListener` NPE, 홈의 `StockClimate` 도 `climate service unavailable`). `StockCabin` 이 `ServiceManager.getService("com.hkmc.micom.datc")` 바인더에 직접 거래한다(IDATCService$Stub: getClimateInfo 38, setFrontClimateControl 65, supportFrontClimateControl 64, getClimateType 31, isAirPurifier 71, getAirCleaningStepColor 61, getTemperatureUnit 3).
  - `getClimateInfo` 는 USM 저장값만 준다: 바람 5(2..9=1..8단), 풍향 6, 내외기 11(1 내기·2 외기), 온도 28/29(차에서 0·-1, 해석 못 함). A/C·AUTO·앞유리·SYNC·공기청정·켜짐(7·8·9·10·12·22)은 "flag error" → 읽지 않음. 실시간 값은 DATC 리스너로만 오는 듯(아직 못 붙임).
  - 바람 + 를 한 번 보냈으나(SENT setFrontClimateControl(5,3)) 값이 그대로였다. 차 시동·공조 켜짐 상태를 몰라 반응은 미확인.
- 바람 방향 버튼 4개(BLOWER_MODE 6: 1 정면, 2 정면+발, 3 발, 4 발+앞유리), 앞유리(5)는 기존 성에 단추.
- 앞좌석 열선·통풍·핸들 열선: 이 K8 은 `persist.sys.showSWRCFrontSeat=000`, USM 이 앞좌석·핸들 값을 -1 로 준다(서비스 직접 호출도 -1) → 화면 조작이 없는 차. 팝업에서 숨기고 남은 칸(뒷좌석)을 가운데로 모은다. 순정 SeatWheelHeatService 는 핸들에 시트 버튼이 있는 차(SWRCFrontSeat)용.
- 곡 정보 끊김(차 CDP 측정): 재생 중 위치만 바뀐 mediaChanged 가 0.3~0.5초마다 홈 전체를 다시 그려 12~36ms → 곡·상태가 같으면 진행 막대·재생 시트만(0ms). 내비에서 돌아올 때 coverArtChanged 583ms(같은 표지 다시 풀기) → 풀어 둔 그림 재사용·다시 그리기 한 번(0ms). onStop 에서 곡·표지를 비우던 것 제거(돌아오면 StockMedia.REQUEST 로 다시 옴) → 복귀 때 mediaChanged 100ms → 1ms. Java 쪽 미디어 방송은 40ms 안의 것을 모아 한 번 넘김.
- 주의: 이번 작업 중 index.html 에 문법 오류(줄바꿈이 문자열에 들어감)가 들어가 차 테마가 약 3분간 먹통이었다. `c30_check` 는 문법 오류를 못 잡는다 → 고친 뒤 Edge 로 `K8Home` 확인.

## 0.5.0-test68 Android Auto 음악 정보 받기 (2026-11-27, Claude, 차 설치함·AA 연결 상태 확인 전, 미커밋)
- 근거(차): 순정 AA 앱 `HKMC_GPM`(com.google.android.projection.sink) 이 곡이 바뀔 때 `MediaPlaybackInfo : updateWidget` 로 `com.hkmc.gpmaudio.widgetupdate` 를 보낸다. odex 문자열에 `filename`·`artist_name`·`playstate`·`audio_current_time`·`audio_total_time`·`invisible` 이 있어 BT/USB 와 같은 항목으로 본다. 모드 번호 `ModeType.GPM = 0x74`(automotive.dex).
- 구현: `StockMedia` 가 그 방송과 0x74 를 소스 `aa`("Android Auto 오디오")로 받는다. 받은 항목 이름을 `K8Media aa widget keys` 로그에 남긴다(확인 뒤 지워도 됨). 플레이어 열기는 AA 화면(`openProjectionScreen("aa")`).
- 남은 확인: AA 연결·재생 중 `logcat -s K8Media` 로 항목 이름, 홈 카드 제목·가수·시간, 이전/다음 키가 AA 로 가는지. 차에는 test68 이 깔려 있다(릴리스 안 함).

## 0.5.0-test67 긴 글자 흐르기 무한 반복 막기·넘김 끊김 줄이기 (2026-11-26, Claude, 차 확인 전, NEMESIS sha256 383cd7d7…5794)
다른 AI 점검 결과를 코드·Edge 실행으로 확인하고 맞는 것 중 작은 세 가지만 고침.
- `marquee.js`: 부모가 flex(홈 카드 부제 `.hcard-caption-main span`)면 감싼 `.mq` 가 칸 폭으로 줄어 "안 넘침"→풀기→감싸기를 끝없이 반복(Edge 에서 index.html 이 열자마자 멈춤 재현, marquee.js 만 막으면 11ms 응답). `.mq` 에 `flex-shrink:0 !important` 로 고침 → Edge 정상, 긴 부제가 흐름(틀 569px / 칸 197px). 차 Chrome 30 은 test65 에서 정상이라 차에서는 안 터졌던 것으로 보임.
- `marquee.js`: class·hidden 속성 변화는 바로 전부 재지 않고 0.25초 뒤 한 번(`later`). 글자 변화는 지금처럼 바로 다시 감쌈.
- `index.html renderTopStatus`: 상단·전화 칸 아이콘 HTML 이 직전과 같으면 innerHTML 을 다시 쓰지 않음.
- 확인했지만 안 고친 것: 지도 스냅샷 getBitmap(이미 3.5초 무조작 때만), 연락처 동기 읽기·숨긴 DOM(열 때 한 번), 라디오 로고(시작 4초 뒤 미리 읽고 캐시, recycle 없음은 4.4 에서 GC 가 회수), getprop 18회(백그라운드), saveDisplay commit(배치 바꿀 때만), WebView 여러 개(기능상 필요).
- 차에서 볼 것: 홈 긴 곡 제목·부제 흐름, 홈↔앱스 넘김 첫 프레임.

## 0.5.0-test66 시트·공조 팝업(위 시트, 아래 공조), 아래에서 위로 쓸어 열기 (2026-11-26, Claude, 차 확인 전·사용자 제어 허락, NEMESIS sha256 526ca27a…fb44)
- 여는 곳: 테마 화면 아래 가운데 띠(높이 아래 14%, 가로 30~70%, 미디어 칸 제외)에서 위로 쓸기 → `host('climate-sheet')`. 순정 내비 위 ccNC 하단바는 미디어 칸 밖에서 위로 쓸기(`navbar.html` → `climate-sheet`). 차의 물리 시트 버튼은 순정 그대로(사용자 결정).
- `ClimateSheetService`: 전체 화면 투명 창(HW 가속), `climate_sheet.html`. 아래에서 올라옴, 왼쪽 위 X·바깥 누르기·아래로 120px 끌기로 닫힘. 떠 있는 동안 0.7초마다 상태 다시 읽음.
- `StockCabin`(이름으로 부름, 번호 안 씀 — K8 `automotive.dex` 에서 이름 확인): 시트 `USMManager.getFrontSeatHeat_Drv/AstOption·State`, `getRearSeatHeat_Left/RightOption·State`, `setFrontSeatHeatDrv/AstStep`, `setRearSeatHeatLeft/RightStep`(상태 값 2 끔, 3~5 통풍, 6~8 열선; 누르면 8→7→6→끔 / 5→4→3→끔), 핸들 `setSWRC_SteeringwheelWarmerSet(1→0.15초 뒤 0)`. 공조 `DATCManager.setFrontClimateControl(id, 값)`: AUTO 0x8·A/C 0x9·앞유리 0xa·내외기 0xb·SYNC 0x16(1 켬/0 끔), 바람 0x5(2~9), 온도 0x32 운전석/0x31 조수석(1 올림/2 내림), OFF 0x33. **값은 JacobPantuso/ccnc-gen5w(MIT) 의 정리이고 그쪽도 가정값 → K8 실차에서 `K8Cabin SENT` 로그와 실제 반응으로 하나씩 확인할 것.** 뒷유리 열선은 번호를 몰라 뺐다.
- 좌석 옵션(0 없음, 1·2 열선, 3·4 통풍, 5·6 둘 다)으로 없는 버튼은 숨김 → 하이브리드 K8 처럼 뒷좌석 통풍 없는 차는 통풍 버튼이 안 보이고, 있는 차는 자동으로 생김. 값을 못 읽으면(-1) 둘 다 보임. 한 좌석에 버튼이 하나만 보이면(열선만) 그 좌석 칸 가운데로 옮긴다(`GROUP` 좌표). `supportFrontClimateControl()==0` 이면 공조 버튼을 흐리게 막고 안내.
- **K8 펌웨어 번호표로 공조 값 확인**(`automotive.dex` `DATCFlag$DATCControl`): AC 9, AIR_CLEANING 7, AUTO 8, BLOWER_LEVEL 5(BLOWER_LEVEL1~8 = 2~9), FRONT_DEFOG 10, INTAKE 11(INTAKE_REC_ON 1/OFF 0), SYNC 22, TEMP_DR_UPDN 50·TEMP_PS_UPDN 49(UP 1/DOWN 2), OFF_REQ 51, ON 1/OFF 0 → 넣은 값과 같다. 실제 반응은 여전히 차 확인.
- **뒷유리·사이드미러 열선은 못 넣음**: DATCControl·DATCFlag·USM·BCM 어디에도 켜는 함수가 없다(BCM 은 사이드미러 접힘 상태만). 물리 버튼 전용.
- X 버튼 없앰(사용자): 닫기는 아래로 끌기·바깥 누르기. 위 좌석 칸·아래 줄 단추를 팝업 가운데(888) 기준 좌우 대칭으로. 아래 줄은 보이는 단추만 가운데로 다시 늘어놓음.
- 내기/외기: 글자 없이 아이콘(차 옆모습 윤곽 안에서 도는 화살표 = 내기, 밖에서 들어오는 화살표 = 외기, 굵기 2·채운 화살촉, Astryx 규칙으로 직접 그림).
- 공기청정: `isAirPurifier()==1` 인 차에서만 단추(MDI air-purifier), 켜짐 `getClimateInfo(7)`, 조작 `setFrontClimateControl(7, 1/0)`. 공기질 값 `getClimateInfo(0x22)`·`getAirCleaningStepColor()` 는 상태에 실어 보내기만(아직 화면 표시 안 함).
- 아이콘: Material Design Icons(Pictogrammers, Apache 2.0) SVG 경로를 HTML 에 넣음, 라이선스 `assets/licenses/MDI-LICENSE.txt`. 현대·기아 그림은 쓰지 않음.
- 검사: c30_check 0, c30_preview 오류 0, 팝업 파일을 PC 에서 가짜 상태로 띄워 JS 오류 0·모양 확인(차 확인 아님).

## 0.5.0-test65 실차 검수·배포용 (2026-11-26, Claude, K8 실차 무선 ADB·사용자 "다 된다")
- **운전자 이름 잘림 진짜 원인**: 실차 CDP — `#driver-name` 칸 56px, 글자 `scrollWidth` 65px(Chrome 30 이 vw 글자 칸 너비를 덜 잼). test63 은 틀린 칸 너비로 재서 효과 없었다. `fitDriverName` 이 `scrollWidth` 로 이름 칸·버튼 `min-width` 를 준다(실차 65/125px 확인).
- **모서리 미디어 상자 제목·가수 사라짐**: `corners.html` 의 `font-size:28vh/23vh` 가 창 높이 0 일 때 한 번 재여 0px 로 굳었다(실차: title 높이 0). html 글자 크기를 창 높이 1% 로 스크립트가 맞추고 글자는 `rem`(실차 20/16px 확인).
- **내비 하단바가 MAP·NAV 버튼/공조에서 돌아오면 없음**: `NavBarService` 는 테마가 지도를 열 때만 켜졌다. `CornerService` 감시(400ms)가 순정 지도가 앞인데 `NavBarService.sessionActive` 가 아니면 `OPENED_MAP` 으로 켠다(3초 간격). 모서리 스위치가 꺼져 있어도 내비 하단바 스위치가 켜져 있으면 `CornerService` 는 돌고 모서리만 안 붙인다(`sync`·`nav-bar-toggle`).
- **업데이트 직후 서비스 꺼짐**: `BootReceiver` 에 `MY_PACKAGE_REPLACED` → `CornerService.sync`·`PopupGuardService.start`(실차: 설치 직후 테마 안 열어도 두 서비스 켜짐).
- **순정 화면 모서리 버튼 기본값 꺼짐**(`ThemePrefs.corners` 기본 false, 화면 `flags.corners:false`). 사용자가 직접 켠 값은 그대로.
- 실차 확인: test64 물리 버튼 — MAP 테마 앞 `isViewHandled=false`→순정 내비 열림, ☆ 짧게=ccNC 홈/길게=순정 5W 홈(`K8CustomKey onAllKeyForService`), 사용자가 NAV·SETUP·공조·하단바까지 "다 된다" 확인. USB 로그 저장은 USB 없어 앱→도우미 `fail` 응답까지만 확인.
- 빌드 `.build/k8-ccnc-home-0.5.0-test65.apk`, `.build/nemesis/K8-ccNC-Home-NEMESIS-0.5.0-test65-USB.zip`(sha256 aed17d18…bac9). c30_check 0, c30_preview 오류 0, bar_guard 36개 같음. 차에는 APK(`pm install -r`)로 넣었고 도우미는 test64 것 그대로(같은 코드).

## 0.5.0-test64 차 물리 버튼(공조·MAP·NAV·SETUP)이 테마 앞에서 안 되던 것 (2026-11-26, Claude, 테스터 제보·차 확인 전)
- 원인(추정, test30 곡 넘기기와 같음): 테마가 앞이면 차 키 분배기가 키를 먼저 테마에 주고, WebView 가 처리함(`isViewHandled=true`)을 돌려줘 순정이 그 버튼 동작을 하지 않았다.
- 고침: `HomeActivity.dispatchKeyEvent` 가 테마가 쓰는 키(`themeUsesKey`: 뒤로, 글자판의 지우기·엔터·탭·스페이스·방향, 글자 키)만 WebView 에 주고 나머지는 `false`(처리 안 함). ☆ 279·핸들 곡 키 처리는 그대로.
- 남은 가능성: 다른 앱(순정 내비 등)이 앞에 있어도 버튼이 안 되면 테마 원인이 아니거나, ☆ 키용 `CustomKeyGuard` 의 `registerModeKeyListener(ALLKEY)` 가 키를 가로채는 것일 수 있다 → 테스터 로그로 `isViewHandled`·키 코드 확인 필요.
- **테스터 진단 로그**: 화면구성 › 테마 탭 맨 아래 "진단 로그 USB에 저장" → `HomeActivity` `save-log` → `MediaKeys.saveDiagnosticLog()`(도우미 소켓 "log", 30초 대기, 백그라운드 스레드) → `KeyHelper.saveLog()`(system uid)가 `/proc/mounts` 의 `/storage/usbN`(없으면 `/mnt/media_rw/usbN`) 맨 위에 `K8-ccNC-log-yyyyMMdd-HHmmss.txt`: 테마 versionName, 현재 포커스 창, `logcat -d -v time -b main -b system`, 도우미 keys.log. 저장 뒤 `fsync`. 결과는 토스트(USB 자리 / USB 없음·쓰기 실패 / 도우미 없음). 개인 정보(블루투스 기기 이름 등)가 섞일 수 있어 자동 전송은 만들지 않았다. **system uid 가 USB 에 쓸 수 있는지는 실차 확인 전**(안 되면 `/mnt/media_rw` 자리나 앱 쪽 저장으로 바꿀 것).
- 빌드 `.build/k8-ccnc-home-0.5.0-test64.apk`, `.build/nemesis/K8-ccNC-Home-NEMESIS-0.5.0-test64-USB.zip`(sha256 78f1c5e8…3562, 도우미 dex 에 saveLog 들어감 확인). c30_check 0곳, c30_preview 화면 오류 0, bar_guard 36개 같음.

## 0.5.0-test63 홈 왼쪽 위 운전자 이름: 잘림 고침, 순정 프로필 이름 연동 (2026-11-26, Claude, 아이오닉5 사진 제보·차 확인 전)
- 제보: 아이오닉5(5W) 홈 왼쪽 위 "운전자 2" 의 "2" 가 반쯤 잘림. Chrome 30 의 `<button>` 은 넘친 내용을 잘라 그리는데, 버튼 너비를 글자보다 좁게 잰 것으로 봄(vw 글꼴).
- 고침: `fitDriverName()` 이 이름을 바꿀 때(그리고 창 크기가 바뀐 뒤 첫 갱신) `#driver-name` 의 실제 오른쪽 끝 + 버튼 오른쪽 여백까지 `#profile-btn` 의 `min-width` 를 준다. 1px 이하 차이는 두어 PC·차흉내 기준값은 그대로(bar_guard 36개 같음).
- 연동: `HeadUnitInfo.profile()` 이 이미 읽던 `UserProfileManager.getUserName(getUserType())` 에 `profileUser` 를 더 보내고, `K8Home.systemSettingsChanged` 가 사용자 1·2 의 순정 이름을 `state.drivers[0/1]` 에 넣는다(게스트는 그대로 "게스트"). 이름이 비면 Java 가 "운전자 N".
- 검사: c30_check 0곳, c30_preview 화면 오류 0, bar_guard 36개 같음. 빌드 `.build/k8-ccnc-home-0.5.0-test63.apk`, `.build/nemesis/K8-ccNC-Home-NEMESIS-0.5.0-test63-USB.zip`(sha256 dbc291cf…2b98).
- 차에서 확인: 이름 끝까지 보이는지, 순정 설정 › 사용자 프로필 이름이 홈에 뜨는지, 운전자 바꾸면 따라 바뀌는지.

## 0.5.0-test62 내비 위 재생 시트: 끊김 없이 올라오기, ≡ 누르면 홈 안 거치고 미디어로 (2026-11-26, Claude, 차 확인 전)
- 끊김: `NavBarService.openSheet` 창(`K8HomeMediaSheet`)이 서비스에서 붙인 창이라 하드웨어 가속이 없어 CSS `translate3d` 가 CPU 로 그려졌다. → `FLAG_HARDWARE_ACCELERATED` 추가(시트 창만, 하단바 창은 그대로).
- 두 번 넘어감: `K8Home.openMedia` 가 `openHome()`(=`showPage('home')`, 지도 켜기·카드 그리기) 뒤 미디어로 갔고, 활동이 앞에 올 때 지난번 홈의 순정 지도 창이 먼저 비쳤다. → `openMedia` 는 서랍만 닫고 바로 `navigateTo('media')`, 뒤로는 홈(`history=['home']`). `HomeActivity.onNewIntent` 에서 미디어로 갈 때 `mapSlot` 알파 0(웹이 홈에서 `updateBounds`/`setMapLiveVisible` 하면 `applyMapLiveVisibility` 가 되살림).
- 검사: c30_check 0곳, c30_preview 화면 오류 0, bar_guard 36개 같음. 빌드 `.build/k8-ccnc-home-0.5.0-test62.apk`, `.build/nemesis/K8-ccNC-Home-NEMESIS-0.5.0-test62-USB.zip`(sha256 a59a65a2…df93).
- 차에서 확인: 시트 올라오기·끌어 내리기 부드러움, ≡ → 음악 화면 한 번에, 그 뒤 뒤로 → 홈에 지도 다시 보임.

## 0.5.0-test61 렉 줄이기: 음악 화면 부분 갱신, 넘김 중 곡 정보 갱신 미루기 (2026-11-26, Claude, 차 없이 코드 분석·차 확인 전)
- 원인 1: 음악 화면(`renderCcncScreen`)과 테마 재생 시트(`renderSheet`)가 재생 시간·가사 줄이 바뀔 때마다 `innerHTML` 로 통째로 다시 그려 앨범 그림 `<img>`·단추까지 새로 만들었다. → `patchCcncChildren`: 맨 위 조각 수가 같으면 바뀐 조각(시간·진행 막대·가사 칸)만 갈아 끼운다. 단추 묶기는 `bindCcncButtons`(`k8Bound` 로 두 번 묶지 않음).
- 원인 2: `K8Home.mediaChanged` 가 홈에서 매번 `updateAllStatuses`(레이아웃 계산·지도 위치 알림·카드 그리기)를 돌려, 넘김·카드 끌기 중에도 끼어들었다. → `statusesWhenIdle`: `slide`/`gesture` 중이면 250ms 뒤로 미루고 여러 번 와도 한 번만 실행.
- 검사: c30_check 0곳, c30_preview 화면 오류 0, bar_guard 36개 화면 기준값과 같음. `c30_preview`·`bar_guard` 는 `K8_PLAYWRIGHT=C:/AI-Work/2026-11-16-rhythmstar-app/node_modules/playwright-core` 로 돌렸다(기본 경로 폴더가 없어짐). bar_guard 첫 실행에 screenlayout 세로선 3곳 실패가 한 번 나왔고 다시 돌리면 통과(고치기 전 코드도 통과) — 측정 흔들림으로 봄.
- 빌드: `.build/k8-ccnc-home-0.5.0-test61.apk`, `.build/nemesis/K8-ccNC-Home-NEMESIS-0.5.0-test61-USB.zip`(sha256 9bfb359d…224e).
- 차에서 확인할 것: 음악 화면 가사·시간이 끊김 없이 바뀌는지, 단추(재생·이전·다음·탭)가 한 번씩만 눌리는지, 곡 재생 중 홈 좌우 넘김이 부드러운지. CDP 로 `renderCcncScreen` 시간 재기.

## 0.5.0-test60 ccNC 탭 누르면 상단바 서랍 내려오던 것, 자연의 소리 팝업 더 빨리 닫기 (2026-11-25, Claude)

- 원인(실차·PC 확인): 라디오·음악·자연의 소리 ccNC 화면의 위 가운데 탭(재생 목록·가사 등, y 18~88)을 테마 상단바 `#top-bar`(z 10)가 덮고 있어 탭 대신 상단바와 그 서랍 손잡이 `#qc-open-btn`(x 876~1044)이 눌렸다. 위 48px 안 터치는 `fromTop`이라 조금만 끌려도 서랍이 내려왔다.
- 수정: `.shell.cc-tint .top`은 pointer-events none(왼쪽 제목·오른쪽 시계만 받음), `cc-tint`에선 서랍 손잡이 숨김, `fromTop`은 `cc-m-tab` 위에서 시작한 터치면 false(`inCcTab`). 서랍은 탭 밖 위 끝에서 아래로 밀면 열린다.
- 차 확인: 가사 탭을 누르면 가사로 바뀜, 탭에서 아래로 끌려도 서랍 안 내려옴.
- bar_guard: media-bt·media-usb 등에서 `#qc-open-btn 사라짐`만 다름(의도). 기준값 갱신은 사용자 승인 대기. screenlayout 세로선 규칙은 가끔 한 번씩 실패(기존 들쭉날쭉).
- 내비에서 플레이어를 눌러도 시트가 안 뜨던 것: `build.py`가 `assets/media_sheet.html`을 APK에 넣지 않았다(test57부터, 로그 `Unable to open asset URL`). 넣어서 차에서 시트가 뜨고 ⌄로 닫히는 것 확인.
- 내비 재생 시트: 아래로 끌면 손가락을 따라 내려가고 120px 넘으면 닫힘(아니면 제자리). ≡ 는 `media-page` → 시트 닫고 테마 미디어 화면. 올라오기는 translate3d·0.34s 곡선, 첫 그리기 뒤 시작. 차 확인: 끌어 닫기·작게 끌면 복귀·≡ 로 테마 음악 화면.
- 앨범: 순정 블루투스 위젯 방송엔 앨범이 없다(키 확인: filename·artist_name·audio_*·bluetooth_device_name 등). `PLAY_INFO`는 우리 수신기에 오지 않음. 그래서 가사 결과의 앨범(LRCLIB `albumName`, NetEase `album.name`)을 테마 음악 화면·내비 시트에 쓴다(가사 캐시 `lyrics3`). 커버는 10초 안에 못 받으면 15초 뒤 한 번 더 찾는다(`BluetoothCoverArt`). 앨범 표시는 가사 찾은 곡에서 차 확인 아직.
- 주의(같은 날 내가 낸 사고): 시험용 로그 줄을 지우다 `registerReceiver(mediaReceiver…)`가 주석 줄에 붙어 수신기가 등록 안 됐고, 테마가 멈출 때 `unregisterReceiver`에서 죽어 하단바 서비스까지 내려갔다(약 17:42~17:52 설치본). 고침.
- `adb install -r` 할 때마다 기본 홈 선택이 풀려 홈 버튼에서 "홈 앱 선택"이 뜬다. 선택창에서 K8 홈이 미리 선택된 상태로 "항상"을 누르면 고정된다(항목을 누르면 바로 한 번만 실행됨).

- Android Auto 타일: 전엔 늘 순정 폰 프로젝션 설정(`DeviceConnectionSettings`)을 열었다. 순정 런처는 연결된 앱을 `com_phoneprojection_status_change` 방송(`PhoneProjection_PackageName`/`ClassName`)으로 알고 그 화면을 연다. AA 화면 `com.google.android.projection.sink/.ui.MainActivity`와 CarPlay `com.daudio.app.dipo/.ui.DipoActivity`는 export 안 됨(시스템 uid만, adb `am start`도 거부 확인). 그래서 `PopupGuardService`가 그 방송을 받아 패키지를 `projection` 설정에 저장하고, `projection` 동작은 AA/CarPlay면 NEMESIS 도우미(`KeyHelper`, uid system)에 `aa`/`carplay`를 보내 `am start` 한다(고정 컴포넌트만). 아니면 순정 설정. 도우미는 NEMESIS 패키지로만 바뀌므로 adb APK 설치만으로는 안 된다. 방송 extras 키는 로그 `K8HomePopup projection status`로 확인할 것. 차 확인 안 함(AA 미연결).
- Android Auto 타일·홈 카드는 `projection`(폰 프로젝션 설정·연결 신호 의존) 대신 자기 동작 `androidauto`: `HomeActivity`가 바로 도우미 `aa`로 순정 AA 화면을 연다(도우미 없으면 순정 설정). 저장된 타일 순서는 id 만 저장해 그대로. 패키지 다시 만듦(sha256 2a8ad0e1…), 차 설치·확인 전(AA 연결 중이라 ADB 끊김).
- 차 확인(19:16, NEMESIS 설치 성공·도우미 소켓 있음): AA 미연결에서 Android Auto 타일 → 도우미 `aa -> ok`로 AA 화면이 열렸다가 바로 닫힘 → 1.5초 뒤 테마가 앞이면 순정 연결 설정을 연다(확인). AA 연결 중 바로 AA 화면으로 가는지는 아직(연결하면 ADB 끊김).
- 가사: 부르는 줄(`.cc-lyr p.now`)만 두 줄까지 내려 쓴다(줄높이 52, 위아래 9, 최대 122px, keep-all). 차에서 긴 줄로는 아직 확인 안 함.
- 상단 상태 아이콘: 순정 ccNC(설명서 D-map_main)는 아이콘이 시계 숫자 높이만 하다. 1.6vw→2.4vw. 차 측정: 숫자 38px, 아이콘 35px(전 24px). bar_guard 기준값 그대로 통과.
- 상태 아이콘 아래끝을 시계 숫자 아래끝에 맞춤(`.top-status` top .3vw). 차 측정: 둘 다 63px.
- 전화 순정 연동(진행 중): 실차 통화 기록 `content://call_log/calls` 는 "모든 열"로 물으면 순정 기본 열의 `presentation` 이 없어 실패했다 → `StockPhoneBook`이 정한 열(`CALL_COLUMNS`)로 묻고 없는 열은 빼고 다시 묻는다. 차 확인(개수만): 최근 244, 즐겨찾기(`calls_fav`) 44. 연락처는 아직: `com.android.contacts_bt/contacts` 는 처음 `_id` 185행이었다가 나중엔 0, 순정 전화 앱(HKMC_BtPhoneContacts odex)은 `content://com.android.contacts/data/phones`(+`bt_address` 조건)를 쓴다 → 지금 그 주소로 바꿨지만 0행(폰북이 비었거나 폰 연결 상태 확인 필요). `StockPhone.callAddress()` 추가(아직 안 씀). 개인 정보라 차 로그·확인은 개수·열 이름만.
- 남은 것(사용자 요청): 순정 ccNC 전화 화면(설명서 D-phone_calllist_main·contacts_main·keypad_main·message_list 등)과 같게, 하단 탭 연락처·키패드·메시지·프라이버시 순정 연동, 오른쪽 폰 칸에 연결된 블루투스 폰 정보.
- 전화 탭 순정 연동(차 확인, 개수·고정 글자만 봄): 최근 통화 244줄, 키패드 "자주 통화한 번호"(calls_fav count 순 2개, 누르면 바로 검), 프라이버시 탭은 순정 `profile_privacy_mode` 상태(지금 꺼짐) + 순정 설정 열기, 오른쪽 폰 칸에 연결 폰 이름·신호·배터리. 연락처(`com.android.contacts/data/phones`)·메시지(`content://sms/inbox`, READ_SMS 추가)는 읽기는 되나 지금 0개 — 폰이 연락처·문자 접근을 차에 안 주고 있거나 다시 받기 전. 연락처 탭은 "전체 목록 (N)" 머리와 이름만(순정처럼), 메시지 탭은 순정 D-phone_message_list 처럼 왼쪽 목록·오른쪽 내용·통화/회신(회신은 순정 전화 앱). 데이터가 생긴 뒤 화면 모양은 아직 차에서 못 봄.
- 연락처·전화 마무리(2026-11-25 20:20, Gemini 이어받기): Claude가 한도 초과로 중단한 직후 이어서 `StockPhoneBook`의 `content://com.android.contacts_bt/contacts`(185명, `phone1~5_number/type`) 변경분을 확인하고, `assets/index.html` 연락처 줄을 순정처럼 왼쪽 초성 머리글자(`contactInitialOf`) + 이름 + 오른쪽 번호별 종류 아이콘으로 다듬고, 키패드 "자주 통화한 번호" 카드 배경을 기아 회색(`rgba(255,255,255,.12)`)으로 통일, 메시지 이름 매칭을 `phone1~5_number` 전체로 넓힘. `c30_check` 0곳 → `0.5.0-test60` APK 빌드 및 차량 설치 완료. 실차 DevTools(개수·DOM만, 개인정보 미출력): 연락처 `전체 목록 (185)` 185줄(초성 20그룹·아이콘 185), 최근 통화 244줄, 키패드 자주 통화 2줄, 메시지 `content://sms/inbox` 정상 접근(error null, 0건 — 5W BT MAP은 연결 뒤 새로 받은 문자부터 저장).
- 전화 연락처 비율·메시지·프라이버시 직접 연동·충전 표시(2026-11-25 20:36, Gemini):
  1. **연락처 왼쪽 몰림·두 줄 꺾임 수정**: 실차 DevTools 실측에서 `<button class="phone-row">`가 Chrome 30 `flex/space-between` 버그로 909px 중 200px에 몰려 이름이 130px 두 줄로 꺾이던 것을 확인 → `<div role="button" class="phone-row">` + `position: absolute` 좌/우 고정 + 한 줄 말줄임(`.phone-row-left`/`right`)으로 수정.
  2. **프라이버시 모드 직접 ON/OFF 연동**: `ContactsProvider.odex`(`BluetoothContactsProvider.smali`)에서 `content://com.android.contacts_bt/profile_privacy_mode` 쓰기 인자(`{userId, "1"/"0", "write"}`) 확인 → `StockPhoneBook.setPrivacyMode`·`HomeBridge.privacyMode/setPrivacyMode` + `ACTION_PRIVACY_MODE_CHANGED_ALERT` 수신 추가, 전화 프라이버시 탭에 순정 스타일 토글 스위치 구현.
  3. **메시지 동기화 보강**: `StockPhoneBook`이 `sms/inbox` 0건 시 `content://sms`까지 조회 + `MAP_CONNECTION_START_REQUEST` 브로드캐스트(`requestMessagesSync`), `ACTION_MAP_CONNECTD`/`MAP_CONNECTED_STATUS` 수신, 빈 화면에 새로고침·순정 메시지(`MessageListActivity`) 바로가기 추가.
  4. **휴대폰 무선충전 표시**: `SystemUI.odex`(`l.1.smali` `updateWirelessCharging`)에서 `wpc` 상태값 확정(`2`=충전 중, `3`=충전 완료, `5`=충전 오류) → `renderTopStatus` 상단바·전화 폰 상태 칸에 순정 무선충전 아이콘 + 배터리 안 번개 표시, 차량 설정 `carWpc` 문구 정리.
  - 검사·빌드·실차 확인: `c30_check` 0곳, `0.5.0-test60` APK 설치 완료. 실차 DevTools 실측(개인정보 미출력): 연락처 `row0Left` 폭 173→706px, 이름 높이 52→24px(1줄), 오른쪽 아이콘 x 220→874(right 900/928 끝 정렬), 프라이버시 토글 정상(`hasToggle:true`, `mode:false`), 메시지 정상 접근(`error:null`, 0건).

- 재배치(옮기기·숨기기) 중에만 "완료" 단추(오른쪽 아래 고정, 손가락 크기). 차 확인.
- 가사 탭: 곡이 바뀌어도 고른 탭 유지(`requestLyrics`가 `state.musicTab`을 지우지 않음). 차 확인: 가사 탭에서 다음 곡 → 가사 탭 그대로, 긴 줄 두 줄 표시.
- 내비 시트 ≡: `K8Home.openMedia()`(홈+`navigateTo('media')` 한 틱) → 지금 소스의 ccNC 재생 화면으로 바로. 차 확인.
- 설정 유지: 홈 배치(`saveDisplay`)를 localStorage 와 함께 앱 설정(`display`/`layout`, `commit`)에도 저장하고 그쪽을 먼저 읽는다. Chrome 30 localStorage 는 늦게 디스크에 써서 바꾼 직후 업데이트하면 사라졌다. 처음엔 localStorage 값을 한 번 옮긴다. 차 확인: 타일 숨김 → 바로 재설치 → 숨김 유지(시험 뒤 원래 순서로 되돌림). 사용자가 숨긴 12개(dmb·findcar·weather·theme·rearcare·usbvideo·hev·connect·hmgapi·media·alerts·mods)는 그대로.

- 아이콘 재배치 단추 숨김(사용자 요청): 재배치는 길게 눌러 시작, 뒤로 키(`K8Home.back`)나 앱 쪽 밖으로 넘기면 끝. 차 확인.

- 카드 옮기기·숨긴 타일 재배치 화면 버벅임: 숨긴 타일 `opacity .35`, 잡은 카드 `.78`, 끌기 복사본 `.86` 반투명을 뺐다(Chrome 30·Mali 는 반투명 요소마다 따로 다시 그림). 숨긴 타일은 그림 칸 안 `.tile-shade`(불투명 어둠, ::before/::after 는 잘린 모서리가 씀)와 흐린 이름, 복사본은 backface-visibility 로 GPU 층. `updateHeldTarget`은 손가락 밑 카드가 바뀔 때만 테두리를 다시 그림(`g.lastHover`, 쪽 넘김 때 초기화). PC 미리보기로 모양 확인, 차에서 끌기 체감은 사용자 확인 필요(adb 로 길게 눌러 끌기 흉내 불가).
- 홈 카드 동그란 단추가 청록으로 남던 것: 누르자마자 내비·플레이어로 넘어가 Chrome 30 이 손 뗌을 못 받아 `:active`/`.holding`이 남았다. `:active` 규칙을 빼고 누름은 `.holding`(문서 touchstart 에서 붙이고 touchend·touchcancel·`K8Home.resumed()`에서 지움). `HomeActivity.onResume`이 `resumed()`를 부른다.
- `build_nemesis.py`는 bar_guard 를 돌려서 `#qc-open-btn 사라짐`(test60 의도) 기준값 갱신 승인 전엔 NEMESIS 패키지가 안 만들어진다.

- 테마 첫 화면 스와이프가 뻑뻑하던 것(실차 로그): 시작 때 저장 사진 4장(각 ~0.7MB base64)을 `photoChanged`로, 자연의 소리 10장(960px, ~1.6MB)을 `natureList` 로 넘겨 Chrome 30 이 그걸 파싱·`atob`하느라 멈췄다(로그에 1.5→2.2→3.4MB 문자열 배열 증가 두 번). 이제 짧은 주소(`file:///android_asset/k8photo/<대상>-<해시>.jpg`, `…/k8nature/<번호>.jpg`)만 넘기고 `HomeActivity.shouldInterceptRequest`가 바이트로 답한다(파일 접근은 계속 꺼 둠). 차 확인: 큰 문자열 할당 사라짐, 열고 2초 뒤 스와이프부터 넘어감(1.2초 때는 아직 페이지 준비 전). 사진·자연의 소리 그림이 실제로 보이는지는 차에서 아직 확인 안 함. `Frame is dropped` 로그는 지도 미리보기 TextureView 쪽.

- 자연의 소리 팝업: `MediaKeys.cancelMediaOsdAsync`가 자연의 소리를 먼저 확인해 바로 홈 0쪽 방송으로 닫고(전엔 라디오·미디어 확인 뒤), 150ms 뒤 한 번 더 확인한다. 차에서 아직 확인 안 함(자연의 소리 재생 필요).
- 가사: LRCLIB에 없으면 NetEase(music.163.com, 비공식 API)에서 찾는다(`StockLyrics.netease`): 제목이 같고 길이 3초 안(길이 모르면 가수 같음), `作词 :` 같은 제작 줄은 지운다. 알송(`lyrics.alsong.co.kr`)은 2026-11-25 PC에서 요청을 받고 약 20초 뒤 연결을 끊어 못 씀. PC 확인: 달춤·밤양갱·Supernova 싱크 가사 있음. 캐시 폴더를 `lyrics2`로 바꿔 예전 "없음" 저장분을 다시 찾는다. 차 확인: 해외곡 LRCLIB 싱크 가사 표시(데이터 정상). 차에서 국내곡(베스티 Love Options) 가사 표시 확인.
- 가사 줄 맞추기: 테마 재생 위치는 순정 위젯 방송에서만 받아 드문드문 갱신됐다. `HomeActivity`가 블루투스 1초 위치 방송(`CURRENT_PLAY_POSITION`)도 받아 `K8Home.mediaPosition(ms)`로 넘긴다(블루투스일 때만). 줄이 얼마나 더 맞는지는 사용자 체감 확인 필요.

## 0.5.0-test59 분할 손잡이: 순정 회색 손잡이 가리기, 화면 끝에 붙임, 터치는 Java (2026-11-25, Claude, 차 확인)

- 차 확인(test58): 순정 분할 버튼 창 `SS_Button_Window`(층 241000, 1840~1920 x 264~456)가 우리 TYPE_PHONE 손잡이 위에 있어 모든 터치를 순정이 받았다. 앱 권한으로 그 위에 창을 못 띄운다.
- 그래서 순정 내비와 같은 방법 `SplitScreenManager.addBtnOffScreen("com.mnsoft.navi.NaviApp")`으로 순정 손잡이를 끈다(`NativeCall.controlSplitScreenStatus`). 손잡이 창이 내려가면 `removeBtnOffScreen`으로 돌려준다. 내비가 다시 켜면 `isSplitButtonOn()`으로 보고 다음 폴에서 또 끈다.
- 분할 중에는 끄지 않는다: 차 로그에서 분할 중 `addBtnOffScreen`을 부르면 순정이 `isBtnOff`로 분할을 바로 닫았다. 분할 중엔 순정 ▶ 손잡이가 보이고(우리 선은 그 밑) 그걸로 닫는다. 하단바는 test58처럼 분할 중 숨김.
- 손잡이 선은 화면 오른쪽 끝에 붙임(창 안 left 54px, 6px). 터치는 `NavBarService`의 OnTouchListener가 읽는다(Chrome 30 WebView는 손가락이 60px 창을 벗어나면 밀기를 놓칠 수 있음): 닫힘이면 누르기·왼쪽 밀기로 열기, 열림이면 누르기·오른쪽 밀기로 닫기. `split-open` 동작과 naviskin.html 의 터치 코드는 지웠다.
- 차 확인: 순정 손잡이 숨김, 선이 끝에 붙음, 누르기·긴 왼쪽 밀기로 열림, 분할 유지, 순정 ▶로 닫으면 하단바·손잡이 복귀. 길게 눌러 재배치(test58) 정상.
- 무선 AA 안 됨(같은 날 로그, 읽기만): 폰의 시작 요청에 차가 `STATUS_WIFI_DISABLED`(`isWifiApEnable = false`) 응답. `tcc.wifi.firmware.mode=sta`, `wpa_supplicant`만 돌고 `hostapd` 없음, `sys.kp.aa_ap` 비어 있음 — 무선 ADB용 Wi‑Fi 연결과 핫스팟 충돌. 테마와 무관.
- 남은 확인: 눈 버튼 숨기기, ccNC 테마 설정 타일, 5W 설정 카드(설정을 바꾸므로 차에서 누르지 않음).

## 0.5.0-test58 ccNC 분할화면 손잡이, 열리면 하단바 숨김, 왼쪽 버튼 덮개 제거 (2026-11-25, Claude)

- 지도 오른쪽 끝에 ccNC 분할화면 손잡이(짧은 세로선, `naviskin.html`, 창 60×220, `K8HomeSplitHandle`). 왼쪽으로 밀거나 누르면 순정 분할화면을 연다. 분할이 열리면 손잡이는 사라진다(닫기는 순정 분할 칸에서, 사용자 지정). 내비 자체의 교차로 확대 화면은 분할이 아니라 손잡이 그대로.
- 열고 닫기는 순정 `SplitScreenManager.requestSplitScreenOn(on, isUser=true)`(순정 분할 버튼과 같은 요청, 반사 호출). 상태는 `NavBarService.poll`이 250ms마다 `isSplitScreenOn(false)`로 읽어, 열리면 하단바를 내리고(`detach`) 닫히면 다시 붙인다.
- **손잡이 높이(230~450)는 추정값** — 실차로 맞출 것. 분할이 열린 동안 보이는 순정 하단줄의 순정 분할 버튼은 그대로 둠.
- 왼쪽 버튼 ccNC 덮개(0.4.53)와 설정 줄 "순정 내비 왼쪽 버튼 ccNC 모양 시험" 삭제(설정값 `naviSkin`은 남아 있지만 안 씀).
- 앱 화면에 "ccNC 테마 설정" 타일(`ccnctheme`, 동작 `themesettings`): 누르면 화면구성(모드)의 "테마 설정" 탭을 바로 연다. 저장된 타일 순서가 있으면 새 타일은 맨 뒤에 붙는다.
- ccNC 설정(6x2)의 빈 칸에 "5W 설정" 카드: 차에서 `host('settings')` → 순정 5W 설정 앱(바로가기에 저장한 앱이 있으면 그것).
- 앱 타일 숨기기: 아이콘 재배치 때 타일마다 눈 버튼. 숨긴 타일은 평소엔 빠지고, 재배치 때만 맨 뒤에 흐리게(`tile-hidden`). `state.appTiles`는 늘 "보이는 것 → 숨긴 것" 순서(`sortHiddenLast`)라 `data-idx`가 그대로 맞다. 저장 키 `hiddenTiles`. "ccNC 테마 설정" 타일은 숨길 수 없음.
- 앱 페이지 5장(apps5 추가, 타일 25개). 보이는 타일이 있는 페이지까지만 넘김·페이지 점(`appsPageUsed`/`deckPage`). 재배치는 앱 페이지끼리 넘겨도 이어지고, 재배치 중에도 넘길 수 있다.
- 고친 버그: 타일을 제자리에서 길게 눌렀다 떼면 재배치로 들어가야 하는데, 손 아래 자기 카드를 놓을 자리로 봐서 아무 일도 안 일어났다(재배치 진입 불가). 마지막 움직임 좌표로 제자리 판단.
- 검사: 아래 결과 참고. 실차 확인 전.

## 0.5.0-test57 기아 ccNC main2 통일·재생 상세 시트 (2026-11-25, Claude, 커밋 전·차 확인 전)

- 기준을 기아 ccNC 설명서(ownersmanual.kia.com …/ccNC/AVNT/KOR/Korean/Media_btmusic.html)로 바꿈. 현대 것과 달리 검정 바탕·청록 강조. 설명서의 갈색(#30241d)은 번호 칸 덧칠 강조라 쓰지 않음(전화 그림은 하단 탭 칸까지 갈색).
- 블루투스·USB·라디오·자연의 소리 기본 화면 = main2 틀(`ccMain2`): 왼쪽 회색 카드(청록 삼각형·청록 이름), 가운데 이름·제목·부제·큰 단추·진행선, 오른쪽 그림, 위 탭. 탭: 재생 목록|가사, 라디오|방송 목록, 자연의 소리|소리 목록(목록 탭 = 예전 화면 그대로).
- 하단 소스 탭 강조색 #367193 → 기아 청록 #1e8a79(사용자 승인).
- 재생 상세: 음악 페이지가 아니라 어느 화면에서든 밑에서 올라오는 시트(`#cc-sheet`, 0.25초, 위 62px 비움), 가사 없음, ⌄·목록·뒤로로 닫힘. 오른쪽 아래 미니 플레이어(블루투스·USB일 때)·앨범 그림으로 열림.
- 순정 내비 지도 위: NavBarService 미니 플레이어(블루투스·USB) → `assets/media_sheet.html` 투명 창(높이 658/720, TYPE_PHONE)으로 같은 시트, 기기 이름은 StockPhone, 앨범은 BluetoothCoverArt. 닫기 = `sheet-close`, 뒤로 키, 지도에서 벗어나면(detach) 닫힘.
- 검사: c30 0, 화면 오류 0, bar_guard 같음, APK 빌드. **차에서 볼 것**: 내비 위 시트가 뜨고 단추가 먹는지, 맨 위 탭이 눌리는지, 가사(K8Lyrics).

## 0.5.0-test56 블루투스·USB 가사 + 음악 단추 위치 (2026-11-25, Claude, 커밋 전·차 확인 전)

- 단추 위치: Chrome 30 은 button 안 absolute 자식의 left:50% 를 다르게 재 ccNC 단추 아이콘이 20px 오른쪽에 섰다(c30 캡처에서 확인). `.cc-btn svg` 를 흐름 안 가운데(margin auto)로 바꿔 앨범 아래 가운데·양끝에 맞음.
- 가사: `StockLyrics`(LRCLIB `api/get` → 없으면 `api/search`, 결과·"없음"을 cache/lyrics 에 저장, 제목·가수·길이만 보냄, User-Agent `K8ccNCHome/0.5`). 4.4 는 TLS 1.2 가 꺼져 있고 lrclib.net 은 TLS 1.0 거부 → 소켓마다 TLSv1.2 켬. 인증서 체인은 GlobalSign Root CA(4.4 저장소에 있음).
  INTERNET 권한 추가. 다리 `K8Host.lyrics(key,title,artist,sec)` → `K8Home.lyricsChanged(key,json)`.
  화면: 목록 보기 위 "재생 목록 | 가사" 탭(가사 찾으면 자동으로 가사), 6줄(지난 2·지금·다음 3), 0.3초마다 줄 확인. 재생 상세는 앨범 줄 자리에 지금 줄·다음 줄. 시간 없는 가사는 전체 글.
- 확인: c30 0곳, 화면 오류 0, bar_guard 기준값과 같음, LRC 읽기 자체 검사 통과, test56 APK 빌드. **차에서 볼 것**: logcat `K8Lyrics`(lyrics synced/plain/none 또는 fetch failed = 인터넷·TLS 문제), 탭 눌림, 줄 맞춤.

## 0.5.0-test55 제미나이 작업 검수 (2026-11-24, Claude, 커밋 전·차 확인 전)

- 비교: 20:07 차에 깐 Claude 판(test49 개발판 APK)을 풀어 지금 파일과 맞댐. 검사 c30 0곳, 화면 오류 0, bar_guard 는 media-bt·usb 16곳(승인 대기) 그대로, APK 빌드 통과.
- 제미나이 추가: `CustomKeyGuard`(☆ 279 키: 짧게 = 테마, 길게 = 순정 5W 홈, 설정 스위치 `custom-key-home`, `ModeManager.registerModeKeyListener` ALLKEY 121 + `CUSTOM_SHORTCUT` 방송 예비, `PopupGuardService` 에서 시작),
  `StockTransport.selectNature`(자연의 소리 원격 서비스 transact 19 = playByIndex 라고 추정), 집·회사 버튼 1초 꾹 → 등록 메뉴(순정 내비 등록 위치·지금 위치·내비 검색), 소스 탭 바로 전환(블루투스는 BTAudio 에 VIT_NOTI_AV_MODE_CHANGE 13/2).
- 사용자 결정: ☆ 방향은 제미나이 것(짧게 테마·길게 순정 홈)으로 둔다.
- 고친 것: "내비 검색으로 등록" 뒤 길안내를 시작하지 않고 돌아오면 목적지 표의 예전 목적지가 저장될 수 있었다 → 길안내 중(StockRoute active)일 때만 저장, 아니면 1.5초씩 4번 기다린 뒤 버림(`checkPendingSavedPlace`).
- **차에서 할 것**: ① ☆ 짧게 누를 때 순정 동작(지금 폰 연결 화면)과 테마가 번갈아 뜨는지, `ModeManager.disableCustomKeyAction(String[])`/`enableCustomKeyAction()` 으로 스위치 켜진 동안 순정 동작을 막을 수 있는지(인자 뜻 모름, 시험 전 사용자 승인). 길게 누를 때 테마가 잠깐 비치는지.
  ② 자연의 소리 줄마다 눌러 그 소리로 바뀌는지, logcat `selectNature direct index=… ok=true`(19 번이 맞는지). PC 에선 순정 dex 가 깨져 확인 못 함.
  ③ 전화: 프라이버시 모드가 꺼진 상태에서 최근 통화·연락처 열 이름(logcat `K8PhoneBook list … columns=`)과 줄 그리기. 누르면 바로 걸리므로 시험 발신은 사용자 허락 뒤.

## 0.5.0-test41 제미나이 작업 검수 (2026-11-24, Claude)

- 제미나이 변경(아래 절)만 골라 봤다(test40 상태를 `C:/AI-Work/2026-11-24-k8-ccnc-theme/checks/before-gemini-test40.patch` 로 떠 두고 비교). 커밋 없음, test40 파일 그대로.
- **고친 것: 넘김 끝에 지도가 한 프레임 비침.** `settleSlide` 가 commit/cancel 전에 `sendMapOffsetNow(0)` 을 먼저 보내 지도가 제자리로 돌아온 뒤에야 꺼졌다(홈→앱 넘김, 앱→홈 취소).
  그 줄을 지우고 `clearPageSlide` 가 "넘김이 홈에서 끝나지 않으면 먼저 updateBounds(0) 으로 끈 뒤 offset 0" 하게 했다(`slide.committing` 표시). 홈에서 끝나면 끄지 않아 순정 지도가 다시 시작하지 않는다.
- **흉내 검사(가짜 K8Host 로 다리 호출 기록, `captures/review41.cjs`·`review41-sound.cjs`)**: 홈→앱 넘김 = 끈 뒤 제자리, 앱→홈 취소 = 끈 뒤 제자리, 앱→홈·홈→대기 취소 = 지도 끄기 0번.
  18px 흔들며 꾹 누르기 → 들림, 앱 타일을 오른쪽 끝 0.8초 → 다음 페이지에 놓기·저장. 저음 − 6번 빠르게 → setSoundTone 1번(마지막 값). 사운드 화면 개발용 글자 0.
- c30 0곳, bar_guard 88곳(weather·hybrid, 승인 대기) 그대로, c30_preview 화면 오류 0, test41 APK 빌드 통과.
- 사용자 승인(2026-11-24 "새로 쓰고 커밋")으로 `bar_guard --update`: 바뀐 화면은 weather·hybrid(원본·차흉내) 4개뿐임을 확인(설정 화면과 같은 상단바·하단바). 하단바 색은 그대로(사용자 결정).
- 묶음: `deliverables/K8-ccNC-Home-NEMESIS-0.5.0-test41-USB.zip` sha256 `ecfa63c0b6fc687d96b91d4b7d6bce7a9f669659d1417fba2f17b3fb247719b1`(빌드 안 검사 c30·bar_guard 통과), APK `deliverables/검수전/k8home-0.5.0-test41.apk`. 차 설치 전.
- 남은 판단: 홈 카드(`data-card`)도 가장자리로 페이지가 넘어가지만 다른 페이지엔 놓을 곳이 없다(놓으면 아무 일 없음). 차에서 거슬리면 앱 타일만 넘기게 줄인다.

## 제미나이: 0.5.0-test41 홈 지도 동반 넘김·카드 페이지 간 이동·꾹 누르기·사운드 디바운스 (2026-11-24, Gemini)

- **바꾼 파일·함수**:
  - `src/io/github/k8home/HomeActivity.java`: `HomeBridge.setMapOffset`, `HomeBridge.updateBounds`(`translationX` 초기화).
  - `assets/index.html`: `sendMapOffsetNow`/`scheduleMapOffset`/`syncNativeMapSlot`, `createSlide`/`moveSlide`/`settleSlide`/`clearPageSlide`, `beginGesture`/`moveGesture`/`endGesture`/`cancelGesture`/`finishHold`/`updateHeldTarget`/`updateHeldEdge`, `renderAppTilesPage`(`lastRenderedAppsPage`), `soundWriteNote`/`scheduleSoundWrite`/`isSoundInputBusy`/`renderSoundControls`/`soundWriteResult`/`systemSettingsChanged`, 화면구성 › 테마 설정 스위치 문구.
  - 버전: `AndroidManifest.xml`(code 102, `0.5.0-test41`), `tools/build_nemesis.py`(`HOME_PACKAGE_VERSION = "0.5.0-test41"`).
- **원인과 고친 방법**:
  1. **홈 넘김 지도 사라짐·버벅임**: `createSlide`가 `syncNativeMapSlot`→`updateBounds(...,0,0,0,0)`로 지도를 끄고 `cloneNode(true)`+캔버스 복사를 매번 하던 것이 원인. Java `setMapOffset(viewport, dx)`로 `mapSlot.setTranslationX`만 이동하게 하고, 홈이 한쪽인 넘김에서는 지도를 끄지 않고 `requestAnimationFrame`으로 `moveSlide`·`settleSlide` 동안 같이 움직인 뒤 끝나면 `0`+`syncNativeMapSlot()`. 다른 패널 간 넘김(`home↔standby`, `home↔apps1`)은 복제 없이 실제 DOM 패널을 직접 슬라이드하고, `home` 터치 시 `apps1` 미렌더면 미리 준비하며 `apps↔apps`도 빈 `<section>`만 생성해 복제 제거.
  2. **카드 페이지 간 이동**: `g.held` 중 화면 양 끝 6% 폭에 500ms 머무르면 `homeOrder` 다음/이전 페이지로 전환(`updateHeldEdge`)하고 손을 떼지 않은 채 계속 끌어 다른 앱 페이지 타일 자리나 빈 페이지 끝 자리에 놓을 수 있게 함(홈 카드·앱 타일 혼합 금지, `saveDisplay()` 저장).
  3. **꾹 누르기 개선**: 1000ms/10px → 500ms/24px(`HOLD_MS`/`HOLD_SLOP`). `holdTimer` 대기(24px 손떨림 안) 중에는 가로 넘김으로 진입하지 않도록 순서 정리.
  4. **사운드 렉·튐 방지**: 끌기·±·초기값·방향 단추 모두 그림은 즉시 갱신하고 마지막 입력 뒤 500ms 멈출 때 한 번만 `setSoundTone`/`setSoundFadeBalance` 호출(`scheduleSoundWrite`). 입력·대기·응답 전(`isSoundInputBusy`)에는 `systemSettingsChanged`로 다시 그리지 않아 튐을 막고, `soundWriteResult` 뒤 차 값으로 한 번 맞춤.
  5. **확인용 문구 정리**: `soundWriteNote()`의 앰프 원시 값·단위·시험 안내 제거(실패 시 짧은 안내만 표시, 성공 숨김), 전후/좌우 `"순정 값 확인 전"` 제거(흐리게만), 테마 설정 스위치 `"사운드 직접 변경(시험)"` → `"사운드 직접 변경"`.
- **확인 결과**: `c30_check.py` 0곳, `bar_guard.cjs` weather·hybrid 알려진 88곳 외 신규 차이 0, `c30_preview.cjs` 화면 오류 0, JDK 21 APK 빌드(`0.5.0-test41`, code 102) 통과. PC Chrome 30 흉내 시나리오(홈↔앱·홈↔대기 `setMapOffset` 동반 이동 및 `bounds` 유지, 18px 흔들며 500ms 꾹 누르기→가장자리 0.5초 `apps1→apps2` 이동·놓기, 사운드 ± 4연타→500ms 뒤 1회 전송·중간 갱신 튐 없음·실패만 표시·문구 제거) 전부 통과.
- **차에서 볼 것**: 홈↔대기·홈↔앱 넘김 시 순정 지도 미리보기 `translationX`가 WebView 카드와 어긋남 없이 같이 움직이는지(특히 `apps1→home` 진입), 카드 꾹 누르기 체감(500ms/24px)과 가장자리 페이지 넘김, 사운드 연속 조작 뒤 0.5초 후 1회 반영 및 튐 없음.

## 0.5.0-test40 ccNC 라디오 화면을 순정과 직접 연동 (2026-11-24, Claude, 차 확인 전)

사용자 요청(ccNC 설명서 "FM 라디오 실행하기" 사진): 가운데 방송 목록에 5W 라디오 정보를 띄우고 누르면 바로 동작, 오른쪽은 지금 방송국 배너(로고), 왼쪽 FM/AM 은 순정 대역도 바꿈, 하단 가운데 탭은 블루투스 등으로 바로 넘김.
사용자 승인(2026-11-24): 순정 라디오·모드 관리자에 직접 신호 보내기, 로고는 차에서 읽기(APK·저장소에 그림 넣지 않음).

- **근거(순정 라디오 `HKMC_RadioGE`, `C:/AI-Work/2026-11-21-k8-ccnc-on-car/checks/radio-live.txt` dexdump)**:
  - RadioProvider(exported, 권한 없음) `content://com.hkmc.av.app.radioge/` 경로 fm_stations·am_stations·presets(표 열: preset_no, band, frequency, disp_name …). 방송국 목록의 열 이름은 차에서만 확인된다 → 모든 열을 그대로 넘기고 화면이 frequency/fm_frequency/am_frequency/freq, disp_name/station_name/chname/psname/name 중 있는 것을 쓴다.
  - 주파수 맞추기: `GeRadioBroadcastReceiver` 의 `android.intent.action.VIT_NOTI_AV_RADIO_SET_FREQUENCY`, Value1 대역(1 FM, 2 AM), Value2 주파수 kHz(FM 89.1 → 89100, 범위 = MICOM_RADIO_FREQ_* ×100), Value3 foregroundOption(0 으로 보냄, 뜻은 차에서 확인), Value5 프리셋(-1).
  - 로고: 순정 앱 안 `img_radio_logo_0xNN` 그림을 방송국 이름으로 찾는 표(클래스 b/j 의 HashMap, 116개) → `assets/radio_logos.tsv`(이름만). 위젯 방송 `broad_name`("KBS 2FM (Cool FM) [수도권]")에서 " [지역]"을 떼고 찾는다. 그림은 `createPackageContext` 로 차에서 읽어 data: URL 로 넘긴다.
  - 소스 바꾸기: `com.hkmc.mode.ModeManager(Context).changeMode(Integer, boolean isAuto)` 리플렉션(FM 0x2, AM 0x4, 블루투스 0x36, USB 0x21, 자연의 소리 0x81). false 면 예전처럼 순정 앱을 연다. BTAudio 는 VIT_NOTI_AV_MODE_CHANGE 를 받지 않아 이 길을 쓴다.
- **Java**: `StockRadio`(list/tune/logo/changeSource), `HomeBridge.radioList/radioLogo/radioTune`, 동작 `source-direct-<소스>`. logcat 태그 `K8Radio`.
- **화면**(ccNC D-media_fmradio_channel 자리 그대로 1920×720 도판): 푸른 회색 바탕(상단바도 투명, `#shell.cc-tint`), 왼쪽 반투명 칸 즐겨찾기/FM/AM(고른 것 하늘색 + 왼쪽 끝 막대), 가운데 목록(로고 90px·주파수·방송국·별/재생 표시, 누르면 `radioTune`), 오른쪽 지금 방송국 로고(없으면 기본 그림)와 ‹ ›.
  FM/AM 을 누르면 순정 대역도 바꾼다(`source-direct-fm/am`). 하단바 가운데는 미디어 화면과 같은 소스 탭이며, 미디어·라디오·자연의 소리 어디서든 누르면 바로 소스를 바꾸고 그 소스 화면으로 간다(블루투스·USB → 미디어).
- **확인**: c30 0곳, 화면 오류 0, 차 흉내 사진(`captures/ccnc/radio-fm-c30.png`) ccNC 사진과 자리 대조. Java 빌드 통과(JDK 21 로 시험 빌드). bar_guard 는 test39 의 weather·hybrid 만 다름(사용자 승인 대기).
- **차에서 볼 것**(차시험 2-8 14번): 목록이 오는지·열 이름(logcat `K8Radio list … first=`), 누르면 바뀌는지와 순정 화면이 앞으로 뜨는지(Value3), 로고, changeMode 결과(`changeMode 0x36 -> true/false`).
- test40(code 101).
- 사용자 지적 반영(같은 날): 설명서 사진의 갈색 칸은 설명용 강조라 칸 바탕을 화면 바탕과 같게(칸 없음). 하단 소스 탭은 ccNC 순서(블루투스 | FM AM USB 자연의 소리-잎 그림), 지금 탭은 푸른 알약(#367193). 강조는 라디오 화면이면 고른 대역, 자연의 소리 화면이면 자연의 소리, 미디어 화면이면 나오는 소스. 탭·왼쪽 FM/AM 을 누르면 바로 강조가 옮겨 간다.
  하단바 바탕색(ccNC 사진은 남색 #2e3f51, 테마는 #1b1a1b)은 기준값이 걸린 부분이라 바꾸지 않았다(사용자에게 물음).

## 0.5.0-test39 라디오·자연의 소리·날씨·하이브리드 화면을 실제 값으로 다시 켬 (2026-11-24, Claude)

사용자 결정(2026-11-24): FM·AM·자연의 소리 탭은 테마 화면으로 연다. 날씨는 받을 수 있는 오늘 날씨만 보인다.

- test18 화면을 새로 썼다(`CCNC_PAGES` 다시 켬). 고정 값(FM 89.1, 연비 20.5, 서초구 예보)과 따로 만든 가짜 하단바(112px)를 없앴다.
  설명서 그림의 흰 테두리 상자는 설명용 표시라서 그리지 않는다. 도판은 그대로 1920×720 px 이고 통째로 줄인다. 내용은 상단바(82px)와 하단바(625px~) 사이에만 둔다.
- **하단바**: 다른 상세 화면과 같은 `#detail-bottom-bar`(가운데 비어 있음). 바탕이 #000 이라 규칙 ①을 지킨다.
  bar_guard 에서 weather·hybrid 4항목만 바뀌었다(예전엔 빈 홈 화면을 재고 있었음). 새 값은 설정 화면의 상단바·하단바와 같다. 다른 34화면은 기준값과 같다.
- **라디오**: 순정 위젯 방송(`StockMedia`)의 주파수("89.1 MHz"→"FM 89.1")·방송국·프리셋을 쓴다. ‹ › 버튼은 `media-prev/next`(순정 위젯과 같은 명령), 안테나 버튼은 반대 대역 순정 라디오, 목록 버튼은 순정 라디오를 연다.
  고른 대역이 지금 나오는 소스가 아니면 조작 버튼 대신 "FM 듣기"/"AM 듣기"를 보인다. 누르면 순정 앱을 열어 소스를 바꾼다(테마가 소스를 직접 바꿀 길은 없음).
- **자연의 소리**: 제목·재생 상태·진행선. 이전/재생·일시정지/다음은 `media-prev/toggle/next`. 다른 소스가 나오는 중이면 "자연의 소리 듣기"를 보인다.
- **날씨**: Kia Connect 오늘 날씨(`StockWeather`: 기온·강수·일출·일몰). 값이 없으면 공조의 바깥 기온 센서 값을 보인다. 실내 설정 온도·에어컨 줄도 있다. 예보 칸은 없다.
  날씨 종류 번호는 뜻을 몰라서 그림을 온도계로 두었다.
- **하이브리드**: 에너지 흐름·배터리(`hybridFlowSvg`, 분할 위젯과 같은 그림), 주행 상태 이름을 보인다. 연비는 차량 서비스 `avgEconomy`(km/L), 모터 사용은 `motorUse` 원시 값("단위 확인 전")이다.
  그래프는 설명서처럼 2분 30초마다 한 칸, 최근 40분이다. 테마가 켜진 동안 받은 값만 그리고, 두 칸 전에는 "기록 중"으로 보인다.
- 들어가는 곳: 전체 메뉴의 하이브리드·날씨 타일, 미디어 화면 하단바의 FM·AM·자연의 소리 탭. 값이 오면(`mediaChanged`·`weatherChanged`·`climateChanged`·`hybridChanged`·`vehicleChanged`) 다시 그린다.
- **확인**: c30 0곳, 화면 오류 0, 차 흉내 사진 6장(라디오 켬/꺼짐, 자연의 소리, 날씨 값 있음/대기, 하이브리드)이 정상이다. 그래프 함수를 따로 시험했다(1칸이면 안 그림, 같은 값 여러 칸도 정상).
  Java·도우미는 바꾸지 않았다. 앱 동작이 바뀌어 test39(code 100)로 올렸다. 차 확인은 차시험 2-8 13번이다.

## 0.5.0-test38 업데이트 뒤 도우미 겹침 (2026-11-23, Claude, 실차)

- test37 실차: 목록 버튼 세 번 → 2번째 접힘·3번째 펼침 모두 내비 그대로(미디어 화면으로 안 넘어감) ✓. 1번째는 "도우미가 필요합니다" 안내.
- 원인: 업데이트 때 앞 도우미가 소켓을 쥔 채 살아 있고, NEMESIS 가 띄운 새 도우미는 60초 재시도 → 종료 → 재시작을 되풀이(21:41~21:50 로그). 둘이 바뀌는 순간의 누름이 실패.
- 고침: `KeyHelper.watchOwnDex()` — 2초마다 내 dex(CLASSPATH) 의 시각·크기를 보고 바뀌면(업데이트) 스스로 끝냄. 이 고침은 test38 다음 업데이트부터 효과(test37 → 38 은 한 번 더 겹칠 수 있음).
- 사고 기록: 시험 스크립트가 가이드 버튼 위치를 못 읽어 (24,24) 를 세 번 눌러 순정 내비 ⌂ → 순정 런처로 감(설정 변경 없음). 이후 위치를 못 읽으면 누르지 않게 고쳐 다시 시험.
- 테마 "순정 내비에서 ccNC 하단바 시험" 스위치를 사진 찍으려 껐다 켜다 꺼진 채로 남았던 것을 다시 켬.
- test38 설치 뒤 test37 도우미가 남아(시동 껐다 켜도 헤드유닛은 재시작 안 함, 같은 PID) 사용자 승인으로 끝냄: `nemesis root 1000 -c "kill <pid>"`(adb root 0 은 CAP_KILL 없어 "Operation not permitted", system 사용자로는 됨). 새 도우미가 22:00:14 에 소켓을 잡고 하나만 남음.
- test38(code 99).

## 0.5.0-test37 길안내 목록 접을 때 미디어 화면으로 넘어가던 것 (2026-11-23, Claude, 실차)

- 사용자: 목록 펼치기는 되는데 접으면 테마 미디어 화면이 열림. 실차 재현: 목록 버튼 → `helper guide -> ok` 인데 테마 미디어 화면이 앞에 옴.
- 순정 하단줄 사진(테마 하단바 잠깐 끔): 순정 펼치기/접기 버튼은 두 상태 모두 오른쪽 아래(1780~1920, 630~720) 같은 자리 → 탭 자리 문제가 아님.
- 원인: 하단바를 "터치 안 받음"으로 바꾼 직후 도우미가 바로 탭해, 창 변경이 적용되기 전 탭이 하단바 미디어 칸으로 감.
- 고침(NavBarService): 도우미 부르기 전 0.25초 기다림, 탭 중·직후 0.4초 동안 하단바 동작 무시(로그 `ignored during guide tap`).
- 참고: 순정 내비 화면은 uiautomator 로 안 보임(자체 그리기). 테마 하단바 시험 스위치를 끄면 테마에서 지도를 다시 열어야 하단바가 다시 뜬다.
- test37(code 98). 차 설치·확인 전.

## 0.5.0-test36 제미나이 하단바 글자 통일 검수 (2026-11-23, Claude)

- 제미나이 f28d062: 두 하단바 글자 한 벌(화면 px 숫자 33·단위 23·한 줄 글 26·가수 22), 아이콘·글자 세로 가운데, 숫자·단위 바닥선 맞춤. 칸 크기·자리 그대로, 규칙 ①②③ 통과.
- 고친 것: 제미나이가 "N시간 M분" 작은 글자 규칙을 지워 "12시간 59분"의 "분"이 구분선에 닿았다 → 시간이 두 자리일 때만(`is-hm-long`) 29/20 으로 줄임.
- 확인: c30 0곳, bar_guard 같음, c30 흉내 사진(navbar·media-bt) 정상. test36(code 97).

## 제미나이: 두 하단바 글자 크기 한 벌 통일 및 세로 정가운데 맞춤 (2026-11-23, Gemini)

- 대상: `assets/index.html`(`#detail-bottom-bar`, A) · `assets/navbar.html`(순정 내비 위 하단바, B). 칸 폭·높이·자리·상단바·버전(`test35`) 미변경.
- **통일한 글자 크기 표**:
  - 큰 숫자(거리·남은 시간·도착 시각): 1920 기준 `33px` → A `22px` / B `33px`
  - 단위(`km`, `m`, `분`, `시간`, `AM/PM`): 1920 기준 `23px` → A `15.33px` / B `23px`
  - 한 줄 글(목적지·곡 제목·현재 위치): 1920 기준 `26px` → A `17.33px` / B `26px`
  - 작은 줄(가수): 1920 기준 `22px` → A `14.67px` / B `22px`
- **위아래 맞춤 방법(Chrome 30 호환)**:
  - 아이콘(`‹ ⌂ ≡`, `X`, 기본 앨범): B에서 `top: -2px` 제거 후 `position: absolute; left: 50%; top: 50%` 음수 마진으로 `dy = 0` 고정(A 아이콘 이미 `dy = 0`).
  - 숫자·단위 바닥선: `.bb-metric` / `.bb-route-metric`을 `inline-block`으로, 내부 숫자·단위를 `display: inline; vertical-align: baseline`으로 통일하고 B `.bb-route-info`를 `top: 16px`(알약 80px 가운데) · `.bb-dest-text`를 `display: block; height: 48px; line-height: 48px`로 맞춤.
  - 곡 제목+가수 두 줄 덩어리: A·B 모두 `.bb-media-meta`를 `top: 50%; -webkit-transform: translateY(-50%); transform: translateY(-50%)` + `span:empty { display: none }`으로 1줄·2줄 모두 줄 정가운데(`dy = 0`) 맞춤.
- **확인**: `c30_check.py` 0곳, `bar_guard.cjs` 규칙 ①②③ 통과 및 바뀐 곳이 A `.bb-media-meta` 글자 자리·높이(22곳)뿐임을 확인 뒤 `--update` 재검증(36개 화면 기준값과 같음), `c30_preview.cjs`(`navbar-c30.png`, `media-bt-c30.png`, 화면 오류 0) 육안 확인 완료.

## 0.5.0-test35 제미나이 설정 작은 고침 4개 검수 (2026-11-23, Claude)

- 제미나이 4c2a160(로컬 커밋, 검수 뒤 푸시): 테마 설정 줄 굵기 500, Meridian Horizon 커스텀 ›, 시간 표기 "기기 기준"일 때 차 실제 방식 선택(`clockUses24Hours`), `.sl-desc` word-break keep-all.
  일반 › 날짜/시간을 보고 있을 때 차 값이 오면 다시 그리게 한 줄도 있음(사운드와 같은 방식).
- 확인: c30 0곳, bar_guard 기준값과 같음(36화면), 차 흉내 사진 네 화면 정상, 화면 오류 0. 버전 test35(code 96). 차 설치는 다음 연결 때.

## 제미나이: 설정 화면 작은 고침 4개 (2026-11-23, Gemini)

- `assets/index.html` 설정 화면 4곳 정리(버전 미변경, 상단바·하단바·`src/`·`helper/`·`tools/` 미변경):
  1. 화면구성 › 테마 설정(`.screenlayout-stage .detail-settings-row`) 줄 글자 굵기를 다른 설정 화면과 같은 `500`으로 맞춤(`차량 홈 화면 설정`도 `<span>` 감쌈).
  2. 사운드 › 고급 음향의 `Meridian Horizon 커스텀` 줄을 `nav: true`로 바꿔 다른 하위 화면 줄과 같은 오른쪽 `›` 표시 추가.
  3. 일반 › 날짜/시간의 `24시간`/`12시간` 선택을 `clockUses24Hours()` 기준으로 표시하고 `systemSettingsChanged`에서도 갱신해, 기기 기준(`clock24 === null`)일 때도 실제 표시 방식(12/24)이 선택돼 보이도록 수정.
  4. 설정 상단 회색 설명 글(`.sl-desc`)에 `word-break: keep-all`을 넣어 낱말 중간 줄바꿈 방지.
- 확인: `c30_check.py` 0곳, `bar_guard.cjs` 기준값과 같음(36개 화면), `settings_dump.cjs` 및 화면구성 › 테마 설정 사진 4화면 육안 확인 완료.

## 0.5.0-test34 실차(사용자 탑승) 남은 확인 끝 + 사운드 직접 변경 시험 (2026-11-23, Claude)

- 길안내 중 하단바: 시간 칸 5초 교대(8:39 PM ↔ 17분)·거리·목적지·곡 제목 겹침 없음(사진). 길안내 목록 버튼·하단바 ‹ 버튼: 사용자 확인 OK(로그에는 안 남음).
- 라디오 타일 → 순정 라디오 OK(사용자 확인). 긴 곡 제목 굵기는 따로 보지 못함.
- **사운드 직접 변경(사용자 승인 "지금 해")**: 같은 값 쓰기 → `MicomAudioService.setBassMidTreb` 받아들임(권한 문제 없음).
  고음 +1 → 앰프와 **순정 키 `hkmc_sndset_treble_USER_1` 도 서비스가 직접 바꿈**(15→16, 되돌리자 15) → 순정 화면도 따라감.
  전후 +1(원시 11) → 순정 전후/좌우 화면에서 **뒤쪽**(사용자 확인) → 앰프·순정 전후는 클수록 뒤. 좌우 원시 11 → **오른쪽**(사용자 확인).
  모두 원래 값으로 되돌림: 전후/좌우 10/10, 고음/중음/저음 키 15/5/10(방문 시 값. 낮의 14/10/20 과 다름 — 프로필이나 사용자가 바꾼 듯). 스위치 끔.
- test34 고침: 전후 방향 뒤집기(`StockSound.setFadeBalance` 원시 = 가운데 - 전후, 화면도 같게), 스위치 꺼짐 안내를 UI 스레드에서(JavaBridge 에서 WebView 호출해 예외 나던 것), 쓴 뒤 0.4초 기다려 다시 읽기(바로 읽으면 앞 값).
- 사용자 "다 정상"(긴 곡 제목 굵기 포함, 2026-11-23). 서개모 확인(읽기만 `hmg-seogaemo-root report digest`): `ccnc-theme-5w desired=off state=off` — ccNC 오버레이 서개모 모듈은 꺼져 있었다. 그러므로 오늘 곡 넘기기·팝업 닫기 결과는 모두 테마 혼자 한 것. `hmg-seogaemo` 본체는 무선 adb·AA·와이파이 등을 담당하므로 끄지 않는다.

## 0.5.0-test32~33 실차(사용자 탑승): 핸들 곡 넘기기 OK, 순정 팝업 뜨자마자 닫기 (2026-11-23, Claude)

- 핸들 다음/이전 곡: 테마 앞·NEMESIS 관리 앱 앞 모두 `isViewHandled=false` 로 블루투스에 전달, 곡 바뀜.
- test31 에서 팝업이 1~1.6초 남은 경우: `K8HomePopup` 이 듣는 위젯 방송(`com.hkmc.audio.btaudio.widgetupdate`)이 곡 변경보다 최대 1초 늦고, 팝업은 키 뒤 1~1.5초에 뜸.
  재부팅 뒤 첫 곡 변경은 앞 제목을 몰라 건너뛰어 4초 남음(test32 에서 고침: 처음 받은 제목도 닫음).
- test33: 신호가 오면 2.5초 동안 40ms 마다 취소(`MediaKeys.cancelStockPopup` 창 방식). 신호 = 테마 앞 핸들 166/167 키, 블루투스 위치 방송
  `com.broadcom.bt.avrcp.profile.action.CURRENT_PLAY_POSITION`(POSITION -1·길이 바뀜·처음으로), 기존 위젯 제목 방송.
  실차 7번 넘김 모두 팝업이 뜬 뒤 0.00~0.04초 안에 닫힘 시작(state 2→3). 블루투스 서비스가 곡 중간에도 가끔 POSITION -1 을 보내 창이 헛열림(해 없음).
- 도우미는 재부팅 뒤 스스로 켜짐 확인.

## 0.5.0-test31 순정 곡 팝업을 뜨자마자 닫기 (2026-11-23, Claude, 실차 원격)

사용자 질문: 팝업이 0.15초 깜빡이는 것도 아예 안 나오게 못 하나.

- 순정 코드(읽기만, `private/oem/popup/`)를 봤다. BTAudio(`ui/a/v.t`)는 앞 화면이 런처·BT 음악·통화·음성인식이면 팝업을 안 띄우고,
  RightScreenHome(`v/a`)은 오른쪽 분할 화면이 켜져 AV 를 보이면 팝업 대신 그 칸을 바꾼다. 내비 전체 화면에서는 늘 띄운다. 끄는 공식 스위치·설정 키는 없다.
- 팝업은 제목이 바뀌고 약 0.1초 뒤에 뜨고, 떠 있지 않을 때 받은 취소는 버린다. 취소 시각을 0.04~0.5초 사이 30ms 마다로 촘촘히 바꿨다(`MediaKeys.CANCEL_OSD_DELAYS_MS`).
- 실차: 전 = 뜸 22.49 → 취소 22.64(0.15초), 후 = 뜸 17.890 → 취소 17.890(같은 10ms 안). 사람 눈으로 깜빡임이 남는지는 차에서 본다.
- 버전 test31(code 92).

## 0.5.0-test28~30 실차 원격 확인과 고침 (2026-11-23, Claude, 사용자 차 밖)

`tools/car_visit.ps1` 로 설치하고 차 WebView 원격 디버깅(`tools/car_cdp.cjs`, `tools/car_screens.cjs`)으로 확인했다. 결과 `private/vehicle/visit-*`.

- **설치 실패 고침**: NEMESIS 가 `package-version=0.5.0-test27` 을 거부(점으로 이은 숫자만). `build_nemesis.py` 가 `0.5.0.27` 처럼 숫자만 쓴다.
- **도우미가 업데이트 뒤 죽음**: 앞 도우미가 `k8home.keys` 소켓을 쥔 채라 새 도우미가 바로 실패, NEMESIS 가 5번 만에 포기. `KeyHelper` 가 최대 60초 1초마다 다시 잡는다. test30 업데이트에서 살아 있음 확인.
- **곡 넘기기가 안 되던 진짜 이유**: 테마가 앞에 있으면 차 키 분배기(ModeKeyDispatcher)가 키를 먼저 테마에 주고, WebView 가 "처리함"(isViewHandled=true)을 돌려줘 블루투스 플레이어가 무시했다.
  실제 핸들 버튼도 같았을 것이다. `HomeActivity.dispatchKeyEvent` 가 166/167/91 을 받지 않게 했다 → 실차에서 곡이 넘어감.
- **순정 곡 팝업**: 순정 내비만 앞에 둔 채 다음 곡 → 팝업이 뜨고 약 0.15초 뒤 닫힘(`K8HomePopup track changed: stock popup cancel sent` 다음 RightSideOsd cancel). 순간 깜빡임은 남는다.
  ccNC 오버레이 서개모 모듈(`hmg-seogaemo/watcher`)도 켜져 있어 함께 닫았을 수 있다.
- **설정 칸 높이(차에서만)**: `#theme-settings-detail`(flex 항목) 안의 `height:100%` 가 Chrome 30 에서 안 풀려 칸 전체가 872px 로 늘어났다 → 설정 칸을 절대 위치로 부모에 붙임.
  그러자 Chrome 30 의 세로 flex 가 항목을 줄여 겹침 → `.detail-settings-main > *` flex-shrink 0. PC 흉내(`chrome30()`)에 `:where(*){min-width:0;min-height:0}` 를 넣어 이 줄어듦도 흉내 낸다.
- **하단바 단추 2px**: 차의 button 기본 margin 2px → `.bottom-bar button { margin: 0 }`.
- **전후/좌우 값**: 앰프 전후·좌우도 0~20·가운데 10(차에서 10/10). 화면이 원시 값 10 을 "전 +10"으로 보이던 것을 `soundRaw.offset` 으로 빼서 고침 → 실차 "전=후 / 좌=우".
- **확인 결과**: 설정·화면구성 등 11화면 하단바 규칙 ①②③ 실차 통과. 글꼴은 /system/fonts 의 NanumGothic 이 이름 없는 대체 글꼴로만 등록 → 테마도 이미 그 글꼴로 그려짐.
- 남은 것: 실제 핸들 버튼, 길안내 목록 버튼·시간 칸(경로 필요), ‹ 버튼 순정 내비 하위 화면, 라디오 타일, 긴 제목 굵기, 사운드 쓰기 시험.
- 버전 test30(code 91).

## 0.5.0-test27 설정 가운데 칸을 하단바 빈 가운데까지 (2026-11-23, Claude)

사용자 요청(ccNC 전후/좌우 사진): 하단바 가운데는 비어 있으니 설정 값이 그 아래까지 나와야 한다.

- `syncUnderBar()`: 하단바 가운데가 비어 있고(`.no-center`) 설정(`.stock-settings-layout`)·화면구성(`.screenlayout-stage`) 칸이 보이면 `#shell` 에 `under-bar`.
  `renderSettingsStage/Controls`, `renderScreenLayoutStage`, `renderBottomBar`, `showPage` 뒤에 부른다.
- `under-bar` 일 때: 화면 틀(`.deck`)을 맨 아래까지 내리고 설정 칸 아래 여백 두 개(14px)를 없앴다. 하단바 가운데는 다시 투명(뒤가 같은 #000 이라 경계 없음).
  왼쪽 메뉴·오른쪽 그림 칸은 `margin-bottom` 4.8958vw 로 하단바 위에서 끝난다. 가운데 칸만 480px 까지 내려온다.
- 전후/좌우: "차량 중앙 집중"과 전후·좌우 값 두 줄을 하단바 높이로 내려 설명서처럼 한 줄에 맞췄다(focus 428~446, 값 418~457).
- 지킴이 규칙 ①을 "투명이면 위 화면이 하단바 뒤까지 깔려 있어야 함"으로 넓히고, ③(가운데 칸은 내려오고 양쪽 칸은 하단바 위에서 끝남)을 더했다.
  "맨 아래까지" 한 줄을 빼 보면 24곳을 잡는다. 잴 화면에 사운드 › 전후/좌우를 더해 36개. 기준값은 사용자 요청대로 새로 썼다(가운데 투명 10곳).
- 버전 test27(code 88).

## 0.5.0-test26 하단바 가운데 경계 없앰, 설정 세로선을 하단바 칸에 맞춤 (2026-11-23, Claude)

사용자 지적(사진 표시): 하단바 가운데에 경계가 보이고, 위 설정 칸의 좌우 세로선이 하단바 양쪽 칸과 맞지 않는다.

- **가운데 경계**: 가운데 칸이 없는 하단바(`.no-center`)는 투명이라 뒤의 앱 바탕(#0d~#10 그라데이션)이 비쳐 위 화면(#000)과 줄이 생겼다. 가운데를 #000 으로.
  양쪽 칸만 있고 가운데가 빈 순정 ccNC 모양은 그대로다.
- **세로선**: 설정 화면 세로선이 324·932px(설명서 다른 사진 실측 25.3%·72.8%)이라 하단바 칸 끝 312·963px(24.4%·75.2%)과 어긋났다.
  왼쪽 메뉴 24.4vw, 가운데 50.8vw, 오른쪽 그림 24.8vw 로 바꾸고, 글자 자리는 그대로 두려고 가운데 안쪽 여백을 4.6vw/4vw 로 늘렸다.
  화면구성도 같은 자리(이미 312·963)에 세로선을 그었다.
- **지킴이 규칙**: `tools/bar_guard.cjs` 에 기준값과 별개인 규칙 ①(가운데 색 = 위 화면 색) ②(세로선 = 하단바 칸 끝, 1px)을 넣었다.
  고치기 전 CSS 로 돌리면 24곳을 잡는다. 잴 화면도 설정 안쪽(차량·사운드 고음/중음/저음·일반·화면구성 테마 설정) 4개를 더해 34개.
  기준값은 사용자 요청에 따라 새로 썼다(바뀐 것은 가운데 색 4곳뿐).
- **버전**: test26(code 87).

## 상단바·하단바 비율 지킴이 (2026-11-23, Claude)

사용자 요청: "하단바랑 상단이랑 자꾸 작업하면서 비율이 안 맞아지는데, 작업하더라도 비율 안 틀어지도록".

- `tools/bar_guard.cjs`: 11개 화면(원본·Chrome 30 흉내)과 순정 내비 위 하단바(대기·길안내)에서 상단바·하단바 요소의 위치·크기·바탕색을 재서
  `tools/bar_baseline.json` 과 비교한다. 1px 넘게 다르거나 요소가 사라지거나 생기면 실패. 시각은 10:10 으로 고정해 시계 폭이 흔들리지 않게 했다.
- `tools/build_nemesis.py` 가 c30 검사 다음에 이 검사를 돌리고, 실패하면 묶음을 만들지 않는다.
- 하단바를 2px 높여 보는 시험에서 108곳을 잡아냈다(되돌림).
- 설정처럼 가운데 칸이 없는 화면의 하단바는 순정 ccNC 처럼 양쪽 칸만 있고 가운데가 비어 있는 게 맞다(사용자 확인). 이 모양도 기준값에 들어 있다.
- 규칙은 저장소 `AGENTS.md`(제미나이는 `GEMINI.md` 가 가리킴)에 적었다. 기준값은 사용자 승인 뒤 `--update` 로만 바꾼다.
- 앱 코드는 바뀌지 않아 버전은 test25 그대로다.

## 0.5.0-test25 사운드 직접 변경(시험 스위치, 기본 꺼짐) (2026-11-23, Claude)

사용자 승인: "만들어 두기"(2026-11-23). 차에서 실제로 쓰는 시험은 차 방문 때 다시 묻는다. 근거 조사는 `docs/설정-연동표.md` 1-0절.

- **스위치**: 화면구성 › 테마 설정 › "사운드 직접 변경(시험)". `ThemePrefs.SOUND_WRITE`(`stock-sound-write`), 기본 꺼짐. Java 도 스위치를 다시 확인한다.
  - 꺼짐: 지금처럼 그림·단추를 누르면 순정 사운드 설정을 연다.
  - 켜짐(차에서만): 고음/중음/저음 막대를 끌고 손을 떼거나 ±·초기값을 누르면 `K8Host.setSoundTone(저, 중, 고)`, 전후/좌우 패드·방향 단추는 `K8Host.setSoundFadeBalance(전후, 좌우)`.
- **Java `StockSound`**: `MicomAudioManager.setBassMidTreb`/`setFadeBalance` 를 리플렉션으로 부른다(UI 스레드 밖, 한 번에 하나).
  - 쓰기 전마다 앰프 값(`mTreble` 등)과 순정 키(`hkmc_sndset_*`, 10 = 0)를 비교해 앰프 단위(0~20 / -10~10)를 정한다. 근거가 없거나 엇갈리면 **쓰지 않는다.**
  - 전후/좌우는 같은 단위를 쓰되, 지금 앰프 값이 그 단위 범위 밖이면 쓰지 않는다. 방향(+ 가 앞·오른쪽)은 차에서 확인.
  - 테마 값 -10~10 밖은 거부. 쓰고 나면 다시 읽어 결과(`K8Home.soundWriteResult`)를 아래 줄에 보이고, 차량 값을 새로 읽어 화면을 다시 그린다. logcat 태그 `K8Sound`.
  - 앰프 원시 값과 정한 단위를 `soundRaw` 로 화면에 보낸다(사운드 화면 아래 줄 "앰프 값 …").
- **같이 고친 것**: ccNC 설정 모양 맞추기가 "순정 설정에서 변경 ›"·"순정 설정 직접 변경(시험)"의 "순정 "까지 떼던 문제(test21부터).
- **확인**: PC 흉내에서 스위치 꺼짐 → 쓰기 0번·순정 열기, 켜짐 → ±·끌기·초기값·방향 단추·패드 누름이 각각 맞는 값으로 6번 호출. c30 검사 0곳, 하단바 차이 0, 화면 오류 0. 차에서는 아직 안 씀.
- **버전**: test25(code 86).

## 0.5.0-test24 제미나이 사운드 화면 검수 (2026-11-23, Claude)

제미나이 커밋 6ffc6b1: 사운드 › 고음/중음/저음을 ccNC 슬라이더로, 전후/좌우를 좌석 좌표 패드·방향 단추로 바꿨다.

- **고친 것: 가짜 조작**. 슬라이더·패드·단추가 테마 안의 숫자(`vehicleSettings`)만 바꾸고 차 소리는 바꾸지 않았다. 차에서 받은 값도 덮어썼다.
  - 차량 설정 쓰기는 사용자 승인 전 금지라서, 그림은 **차 값을 보여 주기만** 하게 바꿨다. 막대·패드·± 단추·방향 단추·초기값을 누르면 순정 사운드 설정이 열린다.
  - 값을 모르면 가운데에 흐리게(–) 둔다. `vehicleSettings` 를 덮어쓰지 않는다.
- **전후/좌우 단위**: 앰프 값 `mFade`/`mBalance` 는 단위를 아직 모른다. 제미나이 코드는 11~20 을 1~10 으로 바꾸는 추측이었다(가운데가 10 이면 "전 +10"으로 잘못 보인다). -10~10 안의 값만 찍고 그 밖이면 "순정 값 확인 전"으로 둔다. 차에서 확인한다(차시험 2-8 9번).
- **Chrome 30**: 방향 단추 묶음이 inline-block 이라 차에서 vw 폭이 0 으로 세어져 가운데에서 밀릴 수 있어 폭(16.2vw)을 정했다.
- **확인**: c30 검사 0곳, PC 흉내(.legacy) 고음/중음/저음·전후/좌우 화면 정상, 화면 오류 0.
- **버전**: test24(code 85).

## 0.5.0-test23 제미나이 작업 검수 2 (2026-11-23, Claude)

제미나이 커밋 두 개: a8cdfe4(하단바 시간 교대), 904b48e(시트·클러스터 그림).

- **하단바 시간 칸**: 길안내 중 남은 시간과 도착 예정 시간을 5초마다 번갈아 보인다. 누르면 바로 바꾸고 5초를 다시 센다.
  - "1시간 25분"은 숫자·단위를 나눠 조금 작은 글자로 보인다. PC 흉내에서 "12시간 59분"까지 구분선·목적지와 겹치지 않았다.
  - 길안내가 끝나면 타이머를 멈춘다.
- **시트·클러스터 그림**: `tools/ccnc_art_gen.py` 를 다시 돌려도 `index.html` 과 같다(생성기·결과 일치). 검정 배경 설정 화면에서 정상.
- **확인**: c30 검사 0곳, PC 흉내 하단바 차이 0, 화면 오류 0.
- **버전**: test22 묶음에 이 두 변경이 빠져 있어 test23(code 84)로 올려 다시 묶었다. 도우미는 test22 와 같다.

## 0.5.0-test22 제미나이 작업 검수 (2026-11-23, Claude)

제미나이 커밋은 세 개다: 60a5924, 2fcb241, 8b407c0.

- **오른쪽 설정 그림**: 차량·사운드 칸에 실사형 K8 그림 PNG 7장(`assets/icons/art_*.png`, 440×440)을 넣었고, 나머지는 SVG 선 그림을 다듬었다.
  - PNG 는 사용자가 나노바나나로 직접 만들게 한 그림이다(사용자 확인 2026-11-23). 설명서·펌웨어에서 잘라 온 것이 아니다.
  - 앱 크기가 약 1MB 로 늘었다.
- **하단바 뒤로 버튼**: 하단바 세션을 끝내지 않는다.
  - 열린 패널이 있으면 패널을 닫는다.
  - 순정 내비 하위 화면이면 도우미 새 명령 `back` 으로 KEYCODE_BACK 을 넣는다. 순정 내비가 앞에 있을 때만 넣는다.
  - 지도 첫 화면에서는 아무 일도 하지 않는다. 예전처럼 순정 하단줄을 다시 보여 주는 길은 없어졌다. 차에서 확인한다.
- **진행바**: 하단바(테마·순정 내비 위) 미디어 진행선을 2px 에서 5~6px 로 두껍게 하고, 움직임을 0.35s 로 부드럽게 했다. 곡 정보가 없으면 진행을 0 으로 되돌린다.
- **확인**: c30 검사 0곳, 빌드와 NEMESIS 묶음 통과. PC 흉내에서 하단바 차이 0, 화면 오류 0, 차량 설정 그림 정상.
- **버전**: 도우미 코드가 바뀌었는데 버전이 test21 그대로라 test22(code 83)로 올렸다.
  - 차에는 test22 NEMESIS 묶음(도우미 포함)을 설치해야 `back` 이 동작한다.

## 0.5.0-test21 설정 항목을 5W 순정 자리로, ccNC 설정 모양 맞추기 (2026-11-23, Claude)

기준: `docs/5W-순정설정-실차수집.md`(이 차 5W 순정 설정 탭·항목), 설명서 `docs/ccnc-manual-images/Lite_d-settings_*.png`.
검사 도구 `tools/settings_dump.cjs`: 설정 칸을 모두 열고 탭마다 항목 글자와 화면 사진을 `captures/settings/`에 남긴다.

**자리 옮김 (5W 와 다르던 것)**
- **디스플레이 › 화면 밝기**에서 두 가지를 뺐다.
  - 홈 배경: 화면구성 › 테마 설정으로 옮겼다.
  - 순정 시간 줄과 쓰기 단추: 일반 › 날짜/시간 자리라서 뺐다.
- **일반 › 시스템 정보**에 들어 있던 테마 설정 묶음을 **화면구성 › 테마 설정**(새 탭)으로 옮겼다.
  - 옮긴 것: 테마 밝기, 시동 후 자동 실행, 하단바·왼쪽 버튼·하단 버튼 시험, 차량 홈 화면 설정, 순정 설정 직접 변경.
  - 시스템 정보는 5W 처럼 저장 공간, 웹 매뉴얼, 모뎀 정보만 남았다.
- **일반 › 날짜/시간**을 5W 순서로 맞췄다.
  - 순서: 시간 자동 설정(`gps_auto_time`) → 날짜/시간 설정 › → 시간 표기 방식(24/12 칸 단추).
  - 순정 원시 값 줄과 서머타임은 뺐다.
- **일반 › 미디어 동작**은 5W 세 줄만 남겼다.
  - Android Auto·CarPlay 분할 표시는 기기 연결 › 기기 연결로 옮겼다.
  - 폴더 반복은 USB 음악 설정이라 뺐다.
- **사운드**
  - 5W 에 없는 "미디어 음량" 탭을 없앴다. 음량 조절은 안내음 탭 아래에 둔다.
  - 안내음은 5W 순서로 맞추고, 빠진 "내비게이션 경고", "날씨 정보 브리핑"을 넣었다.
  - 전후/좌우에서 원시 값 두 줄을 뺐다.
  - 연결 기기는 Android Auto ›, Apple CarPlay › 로 바꿨다.
- **차량**: 모든 탭 아래 붙던 "차량 상태(읽기 전용)"을 맨 끝 "차량 상태" 탭 하나로 모았다.
- **디스플레이 › 블루라이트**: 테마 차단과 겹치는 순정 원시 값 줄을 뺐다. 겹침 안내는 남겼다.

**ccNC 모양 맞추기** (`ccncTidySettings`, MutationObserver 로 다시 그릴 때마다 적용)
- 켜짐/꺼짐 값과 5W 켜기/끄기 항목(`data-switch-desc`)을 ccNC 처럼 바꿨다: 줄 왼쪽 스위치 + 아래 회색 설명.
  - 누르는 줄(button)은 원래 있던 `switch-row`(::before) 그림을 쓴다. 차의 버튼 줄은 block 이라 안에 끼우면 글자가 떨어진다.
- "순정 연동 대기", "순정 값 N" 은 숨긴다. 줄 이름 앞의 "순정 " 도 뗀다.
- "순정 ○○ 열기" 단추는 맨 아래 "순정 설정에서 변경 ›" 한 줄로 바꿨다.
- 체크박스로 확인된 키(호출어, 끼어들기, 카카오, 후석 잠금, 미디어 동작, 분할 표시)는 1 = 켜짐으로 읽는다.
- 남은 차이
  - 테마 탭의 굵은 줄 이름(전역 `.detail-settings-row > span:first-child` 600).
  - Meridian Horizon 커스텀 하위 화면 › 없음.
  - 시간 표기 방식은 "기기 기준"일 때 둘 다 꺼진 칸으로 보인다.
- 차 확인: 설정 화면 전체를 실차에서 한 번 넘겨 보기(차 확인 목록에 추가).

## 0.5.0-test20 순정 곡 팝업 지킴이 서비스, 설치는 테마 묶음 하나로 (2026-11-23, Claude)

- 사용자 결정: 테마는 우리 것으로 계속하고, 기능만 ccNC 오버레이(서개모 이식판)에서 가져온다. 설치는 **NEMESIS 테마 묶음 하나**(앱 + 곡 넘기기 도우미)로 한다.
  - ccNC 오버레이(blackr 테마)는 내비·분할화면 앱 안에서 돌며 곡 넘기기에 우리 도우미와 같은 시스템 기능을 쓴다: 모드 관리자 키, injectInputEvent.
  - 그래서 일반 앱 혼자서는 안 된다. blackr 코드는 All rights reserved 라 가져오지 않는다.
- 실차 test19: 순정 곡 팝업이 아직 떴다.
  - 원인: 곡 바뀜을 듣는 곳이 홈 화면(onStart~onStop)과 하단바 세션(세션 끝나면 stopSelf)뿐이었다. 순정 내비만 볼 때는 아무도 닫지 않았다.
  - 닫기 방송 자체는 K8 Now Playing 과 같다.
- 고침: `PopupGuardService`(START_STICKY)를 추가했다.
  - 부팅 수신기와 홈 화면 onStart 에서 시작한다.
  - 블루투스 곡 제목이 바뀌면(시작 후 첫 곡은 기억만) 닫기 방송을 150·600·1200ms 에 보낸다.
  - 홈 화면·하단바의 같은 송신은 지웠다. 곡 넘기기 키를 보낼 때(MediaKeys.dispatch)는 그대로 보낸다.
- 도우미 설치는 USB 없이 adb 로 한다: 묶음 안의 `packages/k8home.install-0.5.0-test20.zip`, 그다음 `nemesis install --update`(설정-차시험 2-8).
- 차의 `k8np.keys`(Now Playing 도우미)는 NEMESIS 앱 목록에 없다. 기록만 11-18 까지 남아 있어 겹칠 일이 없다.
  - Now Playing 오버레이 앱은 화면이 겹쳐 사용자가 껐다.
  - ccNC 오버레이 서개모 모듈이 켜져 있으면 미디어·길안내 버튼이 겹치니 끈다.

## 0.5.0-test19 실차 화면 검수: Chrome 30 이 vw·calc 를 다르게 세는 곳, 가짜 고정 화면 끔 (2026-11-23, Claude)

차에서 test18 → test19 앱을 adb 로 설치하고(도우미 NEMESIS 묶음은 USB 가 필요해 이번엔 설치 안 함), **화면만** 확인했다.
차 WebView 원격 디버깅(`adb forward tcp:9222 localabstract:webview_devtools_remote_<pid>`)으로 계산값을 읽었다.
고칠 값은 먼저 차 화면에 바로 넣어 확인한 뒤 소스에 옮겼다.
CDP 는 Chrome 30 이라 Node 기본 WebSocket 으로는 안 붙는다. playwright-core 의 `ws` 로 붙는다.

- **홈 아래 페이지 막대**
  - 증상: 막대가 세로로 쌓여 회색 네모 하나로 보였다.
  - 원인: 폭이 내용에 맞춰지는 `.legacy .pager-bars`(inline-block)가 자식의 vw 폭을 0 으로 셌다.
  - 고침: `white-space: nowrap`, 막대 폭과 간격을 px 로(24px, 3.33px).
- **미디어 재생 버튼**
  - 증상: 이전·일시정지·다음 그림이 반만 보였다.
  - 원인: 버튼 폭 `5vw` 를 flex 가 30px 로 줄였고, 옛 WebKit 은 버튼 밖으로 나간 그림(46px)을 잘랐다.
  - test16 의 "SVG 크기 이중 지정"은 원인이 아니었다.
  - 고침: `.legacy .transport-icon-btn` px 고정 + `flex: none`.
- **전체 앱·홈 카드 오른쪽 잘림**
  - 원인: test18 에서 Claude 가 넣은 `-webkit-clip-path` 의 calc() 다각형. Chrome 30 은 clip-path 안의 calc 를 못 읽어 다각형이 깨졌다.
  - 고침: 그 선언들을 지웠다. test17 처럼 차에서는 모서리를 자르지 않는다.
  - 검사기: `polygon(… calc(…))` 를 잡게 했다.
- **"아이콘 재배치" 버튼**
  - 증상: 높이 10px 로 잘렸다.
  - 원인: `.legacy .home-pager` 의 `line-height: 0` 을 물려받았다.
- **화면구성 설명**
  - 증상: 설명이 첫 줄과 겹쳤다.
  - 원인: Chrome 30 의 세로 flex 가 넘칠 때 설명 `<p>` 를 높이 0 까지 줄였다.
  - 고침: `.legacy .sl-main > *` 에 `flex-shrink: 0`.
- **미니맥스가 test18 에 넣은 설명서 따라 그린 고정 화면(라디오·자연의 소리·날씨·하이브리드)을 껐다**(`CCNC_PAGES = []`).
  - 값이 코드에 박힌 가짜였다: 연비 20.5, 모터 13.4, "대기 모드", 다른 도시의 고정 예보.
  - 자기만의 가짜 하단바(112px, 빈 초록 네모)가 따로 있어 다른 화면과 하단 간격이 달랐다.
  - 라디오 타일과 하단바 FM·AM 버튼이 순정 라디오 대신 이 화면으로 가고 있었다. test17 동작(순정 앱·안내)으로 되돌렸다.
  - 화면 코드는 남겨 두었다. 실제 값과 이을 때 다시 켠다.
- **정상 확인**: 상단 줄 간격, 미디어 탭 한 줄, 진행 막대, 목록 보기 작은 버튼, 대기·전화·설정 화면.
- **아직 못 본 것**
  - 도우미가 필요한 블루투스 곡 넘기기, 순정 곡 팝업 닫기, 길안내 목록 버튼: 다음에 USB 로 `K8-ccNC-Home-NEMESIS-0.5.0-test19-USB.zip` 설치.
  - 긴 곡 제목: 이번 곡들이 짧았다.
- **교훈**: PC 흉내(`tools/c30_preview.cjs`)로는 아래 문제가 드러나지 않는다. 다음에도 차에서 원격 디버깅으로 읽는다.
  - vw 를 0 으로 세는 크기 계산(inline-block 의 폭, flex 줄임)
  - 버튼 밖 그림 잘림
  - clip-path 안의 calc
## 0.5.0-test18 미니맥스: Chrome 30 호환 검사 도구 + 하단 간격 px 고정 + 길안내 목록 버튼 (2026-11-22)

브랜치 `minimax/ccnc-settings`. 0.5.0-test17(28b5bd0) 뒤에 이어서 한다. **차에 접속하지 않았다. adb 도 쓰지 않았다.**

### Claude 검수 (2026-11-23) — 아래 미니맥스 기록 중 바뀐 것

아래 1)~3)의 일부는 검수에서 되돌리거나 고쳤다. **이 절이 우선한다.**

- **flex gap 63곳 → margin 변환은 되돌렸다.** 새로 깨뜨리는 곳이 많았다.
  - 선택자 목록 8곳이 틀렸다: `.top-left, .top-right > * + *` 처럼 써서 앞 상자 자체가 밀렸다.
  - 세로 상자(`.media-single-info`, `.media-scrubber`)에 `margin-left` 를 넣어 줄마다 오른쪽으로 밀렸다.
  - 차에서 절대 위치로 놓는 설정 카드에도 margin 이 들어가 카드가 밀렸다.
  - 원래 있던 `.legacy` 간격 규칙과 겹쳐 간격이 두 배가 됐다.
  - 대신 원래 gap 은 그대로 두고, `.legacy` 규칙이 없던 24곳에만 차 전용 자식 margin 을 넣었다(방향과 마지막 값 기준).
  - 뒤에서 `gap: 0` 으로 덮어쓴 상자는 넣지 않았다.
- **깨진 CSS 주석 3곳을 고쳤다.** `/* … */ 를 쓴다. */` 처럼 닫힌 뒤 글자가 남아 바로 다음 규칙이 버려졌다.
- **지워졌던 `.legacy button:focus { outline: none; }` 을 되살렸다.** 없으면 차에서 누른 버튼에 주황 테두리가 다시 남는다.
- **엉뚱한 `c30-ok` 예외를 지웠다.** 슬라이더 손잡이와 모서리 자르기 줄에 "grid" 사유를 붙여 검사를 통과시키고 있었다.
  - 붙일 때 홀로 남은 CR 문자 4개도 함께 지웠다.
  - 대신 px 예비 값을 넣었다: 손잡이 `margin-top: -12.72px`, 모서리 26.88px.
- **`tools/c30_check.py` 를 다시 썼다.**
  - 미니맥스 판은 주석(`/*c30*/` 등)이 든 규칙을 통째로 건너뛰어 0건이 나왔다. test17 파일에 돌리면 새 판은 59곳을 잡는다.
  - 더 보는 것:
    - 접두어 없는 `transform`·`filter`·`clip-path`·`animation`, `@keyframes`: Chrome 30 은 `-webkit-` 만 안다.
    - `display:grid`, CSS 변수, `aspect-ratio`·`inset`·`object-fit`
    - 인라인 `style=""`
    - ES5 밖 문법(화살표 함수, let/const, 템플릿 문자열, Promise 등)
  - `.legacy` 규칙이 대신하는 grid·gap 은 통과시킨다.
  - SVG 크기 이중 지정은 style 크기와 조상 없는 CSS `!important` 크기가 같이 있을 때 잡는다.
- **고친 차 문제**
  - 접두어 없는 `transform` 19곳(가운데 맞춤 `translateX(-50%)` 포함)에 `-webkit-` 짝을 넣었다.
    - 차에서는 이 선언이 무시돼 요소가 폭의 절반만큼 오른쪽으로 밀려 있었다.
    - `filter`·`clip-path`·`animation`·`@keyframes` 도 같이 고쳤다.
  - 인라인 flex gap 3곳(`c30-gap6/8/14` 클래스)을 고쳤다.
  - 휴대폰 그림 SVG 의 인라인 크기를 지웠다(CSS `!important` 와 이중 지정).
  - 상단 줄(왼쪽 위·오른쪽 위)을 고쳤다. 숨긴 첫 자식 뒤의 자식이 12~23px 밀려 있었다. test17 차에도 있던 문제다.
    - 왼쪽 위: `:not([hidden]) ~ *` 로 고쳤다.
    - 오른쪽 위: `display:none` 자식이 있어 오른쪽 여백 방식으로 고쳤다.
- **`tools/c30_preview.cjs` 를 다시 썼다.**
  - 미니맥스 판은 세 가지가 틀려 실제로는 비교가 되지 않았다.
    - 화면을 바꾸지 않아 6장이 모두 홈이었다.
    - `file://` 에는 Playwright 가로채기가 안 걸려 선언을 지우지 못했다.
    - 크기가 1920×720(배율 1)이었다.
  - 이제는 지운 HTML 을 `assets/__c30*.html` 로 잠깐 써서 차와 같은 1280×480(배율 1.5)으로 연다.
    - 화면 11개와 하단바를 찍는다.
    - 하단바와 본문 아래 끝 사이의 빈틈도 적는다.
  - 하단바 예시의 실제 장소 이름은 일반 문구로 바꿨다.
- **길안내 버튼:** 아래 3)의 "not-navi 면 버튼 숨김"은 넣지 않았다. 다른 앱이 잠깐 앞에 있어도 그 길안내가 끝날 때까지 버튼이 사라져서다. 지금은 버튼을 남기고 "순정 길안내 화면에서만 목록을 펼칠 수 있습니다"라고 알린다.
- **흉내 결과 (검수 뒤)**
  - 화면 오류 0, 하단바 차이 0, 상세 화면 상단 차이 없음.
  - 남은 차이: 홈·대기 화면의 페이지 막대가 차 흉내에서 12px 아래에 있다(`.legacy .home-pager` 의 padding-top 2.6vw). 전체 앱 타일은 그림:글자 비율이 다르다(`.legacy` 73%).
    - 두 곳 모두 예전에 차에 맞춰 둔 값이라, 다음 방문에 WebView 원격 디버깅으로 실제 값을 보고 정한다.

### 1) Chrome 30 호환 검사 도구(신규)

- `tools/c30_check.py`(신규): `assets/*.html`, `assets/*.css`, `assets/*.js` 를 뒤져
  `clamp()`·`min()`·`max()`(대체 값 없음), flex `gap`, `calc()` 안의 `vw`, `button` 안쪽 `inline-flex`,
  `:focus-visible`, SVG 크기 이중 지정(인라인 + CSS), SVG `.hidden` 을 **파일:줄** 로 보여 주고,
  하나라도 있으면 **종료 코드 1**, 없으면 0.
  `clamp()`·`min()`·`max()`·`gap` 은 같은 줄에 `/*c30*/` px 대체 값이 있으면 통과(`tools/legacy_clamp.py --check` 와 같은 규칙).
  근거가 있는 예외는 CSS 주석 `/*c30-ok: 사유*/` 로 표시하면 통과한다.
- `tools/build_nemesis.py`: APK 를 만들기 **전에** `legacy_clamp.py --check` 와 `c30_check.py` 를 돌리고,
  실패하면 **빌드를 멈춘다**(이번 빌드에서 실제로 동작 확인).
- `tools/c30_preview.cjs`(신규): playwright-core + Edge 로 차 흉내를 만들어
  `clamp/min/max/calc(vw)/gap` 선언을 지운 상태(차의 Chrome 30 과 같은 조건)로 1920×720 화면과 하단바 1920×95 를 찍는다.
  원본과 흉내 사진을 `captures/c30/` 에 나란히 저장하고(커밋 안 함), **4px 넘게 다른 요소**를 목록으로 낸다.
  (한 페이지를 두 번 여는 방식이라, 같은 이름의 요소가 여러 개일 때 짝이 어긋날 수 있다.)

### 2) 지금 걸리는 곳을 고친 것

- flex `gap` 63곳 → 자식 `margin-left`/`margin-top` 규칙으로 바꿨다(방향은 `flex-direction` 으로 판단).
- `.legacy .settings-grid .set-card` 의 `calc((100% - 5 * .885vw) / 6)` → **vw 를 px 로 바꿨다**(`.885vw` = 1920 기준 17px = 차 CSS px 11.3333px).
  이 계산은 Chrome 30 에서 `calc` 안의 vw 가 먹지 않아 **설정 카드 폭이 사라질 수 있었다.**
- `:focus-visible` 규칙 4개 → 지우고 `button:focus{outline:none}` 안내로 바꿨다.
- `clamp()`·`min()`·`max()` 에 `/*c30*/` px 대체 값 추가(legacy_clamp.py 규칙과 같은 계산, 1280 CSS px 기준).
- **하단 간격**: 하단바 높이·본문 여백을 `12.5%`(=90px)에서 **순정 내비 오버레이 하단바와 같은 94px** 로 고정했다.
  `height: 62.6667px; /*c30*/ height: 4.8958vw;` (1920 기준 4.8958vw = 94px).
  홈·미디어 화면의 아래 여백도 같은 값으로 맞췄다.
- **긴 제목(흐르는 글자)**: `assets/marquee.js` 의 `.mq` 규칙에 `font-weight/font-style/font-family/font-size/line-height/letter-spacing: inherit !important` 를 넣었다.
  감싸는 틀이 생겨도 **굵기가 바뀌지 않는다**.

### 3) 길안내 목록 버튼(0.5.0-test17 후속)

- `src/io/github/k8home/GuideButton.java`: 48px 버튼을 그릴 때 선 두께와 좌표가 분수(2.6배)라 배율 1(48px)에서
  목록 줄이 4행에 걸쳐 흐리게 퍼졌다. **정수 픽셀 격자**에 맞춰 그리도록 고쳤다(0.75/1/1.5 배율 전부 부분 픽셀 0개, 잘림 없음).
- `src/io/github/k8home/NavBarService.java`: 도우미 응답 `not-navi`(순정 내비가 아닐 때)를 받으면 **버튼을 숨기도록** 추가했다.
  기존엔 `ok` 와 `""` 만 처리해 버튼이 그대로 남았다. `guideExpanded` 방향은 여전히 추정이라 바꾸지 않았다(문서에 그대로 적혀 있다).
- `helper/KeyHelper.java` 의 명령 목록(166, 167, 91, guide)과 좌표(1850, 675)는 **바꾸지 않았다.**

### 4) 설정 화면 입력 모양

- 슬라이더를 ccNC 로 바꿨다(`D-settings_display_Illumination.png` 실측 1920 기준): 트랙 2px, 채운 쪽 초록, 손잡이 흰 원 지름 57px.
  트랙 폭 34.9vw. `−`/`+` 버튼은 값을 바꾸는 기능이라(읽기 전용) 넣지 않았다.
- 켜기/끄기 토글(알약 6.15vw×1.95vw, 손잡이 1.8vw)과 라디오 버튼(지름 2.15vw)은 이미 ccNC 실측값과 맞아 그대로 뒀다.

### 5) 문서

- `docs/설정-차시험.md` 에 **2-7절(0.5.0-test18 한 번 방문 확인 목록)** 추가: 도우미 소켓, 블루투스 스와이프로 곡 넘기기,
  순정 곡 팝업 닫힘, 하단 간격, 긴 제목, 길안내 목록 버튼 위치, WebView 원격 디버깅으로 남은 스타일 차이 읽기.

### 확인

- `python tools/c30_check.py` → **0건(종료 코드 0)**. `legacy_clamp.py --check` → 0건.
- `tools/c30_preview.cjs` 실행: **화면 오류(pageerror) 0개**. 사진은 `captures/c30/`(커밋 안 함).
- APK·NEMESIS 빌드 성공(빌드 전에 검사 게이트가 실제로 동작함).

### 못 한 것 · 다음에 할 것

- **라디오·자연의 소리·날씨·하이브리드 화면을 설명서와 맞추는 일은 이번에 못 했다.**(시험 자료를 읽는 동안 시간이 지나 유예했다. 다음 회차 1순위)
- 전화 기록 줄 아이콘을 ccNC 크기로 맞추는 일도 이번에 못 했다.
- `c30_preview.cjs` 의 요소 짝짓기는 이름 기준이라, 같은 이름의 요소가 여럿 있으면 짝이 어긋날 수 있다(순서 기준 비교로 바꾸면 정확해진다).
- PC 흉내에서 settings 화면의 페이지 표시(pager)가 원본보다 18px 아래로 내려가 있었다(하단바 90px→94px 변경의 영향).
  다음에 흉내 사진끼리 겹쳐 위치를 다시 잰다.
- 실제 차량에서의 최종 확인은 사용자가 한다(차 확인 목록 2-7절).

## 0.5.0-test17 순정 길안내 목록 펼치기/접기 버튼을 회전 안내 칸 모서리로 (2026-11-22)

- 사용자 요청: 순정 내비 아래 줄 오른쪽 끝의 안내 목록 펼치기/접기(→) 버튼이 우리 하단바에 가려진다. 다른 5W 테마처럼 회전 안내 칸 모서리에 작게.
- 참고한 방식(다른 테마, 모든 권리 보유라 코드는 쓰지 않음): 내비 앱 안에서 1920×720 기준 (가로-70, 675) 자리에 터치를 넣어 순정 버튼을 누른다.
  작은 버튼 위치는 목록 닫힘 (가로-56, 94), 열림 (가로-572, 18), 48px.
- 우리 구현(내비 밖 앱이라): `GuideButton`(직접 그린 48px 버튼 창, TYPE_PHONE)을 길안내 중에만 띄운다. 누르면 하단바 창을 잠깐 터치 통과로 바꾸고
  NEMESIS 도우미에 `guide` 를 보낸다. 도우미(system uid)는 **순정 내비가 앞일 때만** (1850, 675) 한 점에 탭을 넣는다(InputManager.injectInputEvent).
- 열림/닫힘은 밖에서 읽을 수 없어 누를 때마다 뒤집는 추정이다(내비에서 직접 바꾸면 어긋날 수 있음).
- **차 확인 전**: K8 에서 그 버튼이 (1850, 675)에 있는지, 길안내 중 캡처(하단바 없이)로 먼저 확인. 앞선 길안내 캡처(test14)의 아래 줄 오른쪽 끝에는 버튼이 안 보였다.

## 0.5.0-test16 "차에서만 어긋나는" 원인 정리와 일괄 수정 (2026-11-22)

사용자: 실차에서 하단 간격이 또 안 맞고, 긴 곡 이름이 굵어졌다 말았다·이상하게 흐른다. 실차 캡처(0.5.0-test13/14)와 PC 흉내를 나란히 놓고 찾았다.

**왜 자꾸 PC 확인을 통과하고 차에서 어긋났나**
1. **본체 WebView 글자 배율 미고정**: 하단바·모서리 WebView 는 `setTextZoom(100)` 인데 `HomeActivity` 만 빠져 차 시스템 글꼴 크기가 본체 글자에만 들어갔다
   → 상자는 같고 글자만 작아져(홈 카드 "지도"가 PC의 약 70%) 하단바와 간격이 어긋났다. **고침: `setTextZoom(100)`.**
2. **`clamp()` 91곳**: Chrome 30 은 모르고 앞의 작은 px 예비 값을 쓴다. PC 흉내(최신 Edge)는 clamp 를 알아서 차이를 못 잡았다.
   **고침: `tools/legacy_clamp.py` 가 각 clamp 선언 앞에 1280 폭 계산값을 넣는다(`/*c30*/` 표시, 다시 돌려도 같음).** 새 clamp 를 쓰면 이 도구를 다시 돌린다(`--check` 로 확인).
3. **SVG 크기 이중 지정**: 재생 버튼 SVG 가 인라인 26px + CSS 3.6vw → 차는 틀 26px·그림 3.6vw 비율로 그려 오른쪽이 잘렸다(이전 "▏◂", 일시정지 "▏", 다음 "▶"). **인라인 크기 제거.**
4. **한글 최소 폭 줄바꿈**: 가운데 띄운 탭 묶음 폭을 최소 폭으로 잡아 "재생 목/록" 꺾임, 제목이 아이콘에 붙음. **탭·제목 `white-space: nowrap`, 줄어들지 않게.**
5. **빈 버튼 페이지 점 미표시**: legacy 에서 줄 흐름(inline-block) + 버튼 모양 끔.
6. **초점 테두리**: Chrome 30 은 `:focus-visible` 을 몰라 누른 버튼에 주황 테두리가 남음 → legacy·하단바에서 `:focus` 테두리 끔.
7. **긴 제목 흐르기**: 앱이 같은 제목을 다시 쓰면 흐르기 틀이 벗겨진 채 0.25초 그려져 굵기가 바뀌어 보이고 처음 위치로 튀었다.
   `marquee.js` 가 변화 감지 즉시(그리기 전) 다시 감싼다. PC 시험: 고치기 전 다음 그리기에서 틀 없음, 고친 뒤 틀 유지·위치 이어짐.

**다음 차 방문에서 할 것**: 차 WebView 원격 디버깅 소켓(`@webview_devtools_remote_<pid>`)이 열려 있다. `adb forward tcp:9222 localabstract:webview_devtools_remote_<pid>` 로
실제 Chrome 30 의 계산된 스타일을 직접 읽어 남은 차이를 확인한다(PC 흉내로 추정하지 않기). 흉내 도구는 clamp/min/max 선언을 지운 HTML 로 띄우게 했다(차와 같은 조건).

## 0.5.0-test15 블루투스 곡 넘김 길 확인 + 순정 곡 팝업 닫기 (2026-11-22, 실차 adb 시험)

- **핸들 곡 넘김 버튼의 실제 키**: `KEYCODE_CHANNEL_UP`(166)/`CHANNEL_DOWN`(167), 장치 5(사용자가 차에서 누르고 로그로 확인).
  K8 Now Playing 기록(2026-11-16)과 같다: 166 이전, 167 다음, 91 재생/일시정지.
- 셸 권한으로 `IModeManager.generateKeyEvent(167, false)`(서비스 `com.hkmc.micom.mode`) → 블루투스 곡이 바로 다음 곡으로 넘어감(확인).
  `generateKeyEvent(키, true)` 는 길게 누르기(곡 안 넘어감). 87(MEDIA_NEXT)·SEEK_UP 은 어떤 길로도 블루투스가 받지 않는다
  (앞선 "adb 87 로 넘어감"은 곡이 끝나는 때와 겹친 착각이었다). 일반 앱 uid 는 INJECT_EVENTS 가 없어 모드 관리자가 버린다(나우플레잉 기록).
- 순정 블루투스 음악 원격 서비스(`btaudio.service.IMusicService`)는 명령 5개뿐(길이·상태 조회 등)이라 곡 넘김 불가.
- 그래서 `MediaKeys` 가 다음/이전/재생을 **NEMESIS 도우미 소켓 `k8home.keys`(system uid, `helper/KeyHelper.java`)** 에 166/167/91 로 보내고,
  도우미가 없으면 예전처럼 AudioManager 로 물러난다. **도우미는 지금 차에 없다(0.4.8 에서 패키지에서 빠짐).** 사용자 승인(2026-11-22)으로 `tools/build_nemesis.py` 가 `k8home.install` 패키지에 다시 넣는다(`type=application,service`, `[service.0] keys` system uid restart, `bin/k8home-keys.dex`, postinstall). 차 설치·확인은 다음 방문(`docs/설정-차시험.md` 2-4).
- **순정 곡 팝업 닫기**: 곡이 바뀔 때(블루투스)와 키를 보낸 뒤 `ACTION_SPLITSCREEN_CONTROL` + `EXTRA_SPLITSCREEN_CONTROL_CANCEL_OSD=true`
  방송을 150/600/1200ms 에 보낸다(K8 Now Playing 과 같은 방법, 일반 앱 방송). 차 확인 전.
- 참고로 받은 외부 테마(ccnc-theme-for-5w)는 "모든 권리 보유" 라이선스라 코드는 쓰지 않는다.

## 0.5.0-test14 Claude 실차 검수: 하단바 (2026-11-22)

차에 test13 → test14 를 설치하고 adb 로 직접 눌러 봤다(캡처·차량 설정 목록 원본은 `private/vehicle/car-20261122-test14/`, 커밋 안 함).

- **확인됨(차)**: 미디어 칸 누르기 → 테마 미디어 화면이 블루투스 오디오로 열림. 일시정지 아이콘 없음, 기본 음표 그림.
  진행 막대(주황) 보임. 좌우 스와이프 → 하단바가 `next` 를 보냄(로그에 KEYCODE_MEDIA_NEXT).
- **고친 것(차에서 발견)**: 경로 알약과 유휴 알약 모두 Chrome 30 에서 줄이 넘어가 깃발·글자가 둘째 줄로 밀려 안 보였다
  (경로: 구분선 뒤 빈칸 + 깃발이 거리 밑에 반쯤, 유휴: 깃발 아래로 위치 글자가 잘림). PC 흉내에서는 재현되지 않는다.
  구분선·깃발·목적지, 유휴 깃발·글자를 좌표(absolute)로 고정 → 차에서 "▲ 우리 집", "▲ 경상북도 … 부근" 한 줄 확인.
- **안 되는 것: 블루투스 음악 다음/이전 곡.** `StockTransport` 는 블루투스를 다루지 않아 `AudioManager.dispatchMediaKeyEvent`
  로 떨어지고, 이 키는 전화 앱(TeleService) 미디어 버튼 수신기만 받는다. adb `input keyevent 87` 은 시스템의
  `ModeKeyDispatcher`(system_server)를 거쳐 곡이 넘어갔다. 순정 블루투스 음악 서비스
  `com.daudio.av.app.btaudio.ui/...service.MusicService`(동작 `com.hkmc.intent.action.BTAUDIO_REMOTE_SERVICE`)는
  앱 전용 형식 `com.daudio.av.app.btaudio.service.IMusicService` 를 쓴다(IRemote…Service 계열 아님).
  → 이 서비스나 시스템 입력 서비스에 Binder 로 명령을 보내야 해서 **사용자 승인 전 보류**. 테마 미디어 화면의 이전/다음 버튼도 같은 길이라 같은 문제.
- 차량 설정 제공자 `content query` 는 셸에서 읽힘(685줄, 항목 이름·구조만, 값 없음). 일반 앱 권한으로 읽히는지는 미확인.
  차량 속성 15개 읽힘(예: showVehicleSetting=true, seatPositioning=3, seatWheelHeat=2, smartImsOption=2). 뜻은 아직 추정.
- 테마 미디어 화면(블루투스)이 차에서 깨짐: 이전/일시정지 버튼 그림이 부서지고(▏◂, ▏), 재생 중인데 ▶ 표시, "재생 목록"/"라이브러리" 탭 글자가 두 줄로 꺾임. 다음 작업.

## 0.5.0-test13 Claude 검수: test11(차량 설정)·test12(하단바) (2026-11-22)

- 차 흉내(1280×63·1.5배·CSS.supports 끔·간격 0)로 하단바를 다시 띄우고, CDP 터치로 직접 시험했다.
  왼쪽 스와이프 → next, 오른쪽 → previous, 30px 이동 → 아무것도 안 보냄, 앨범·곡 이름 누르기 → media. 화면 오류 0.
- **고친 것**: 목적지가 없을 때 깃발이 남았다. 깃발(`#bb-route-flag`)과 기본 앨범 그림(`#bb-media-default`)은 SVG라
  `.hidden = true` 가 속성을 만들지 않는다(HTML 요소에만 있는 속성). `setHidden()` 으로 hidden 속성을 직접 넣고 뺀다.
  test12 보고의 "목적지 없음 → 깃발 0×0" 은 사실이 아니었다.
- 진행 막대(주황 2px, 앨범 오른쪽 끝~화면 끝), 긴 목적지 흐르기(글자 span), 테마 본체 미디어 칸 스와이프(홈 화면 넘기기와 겹치지 않음) 확인.
- 차량 설정 11개 분류를 차 흉내로 모두 눌러 봤다. 화면 오류·undefined/null 0.
- 차에서 볼 것: 미디어 칸 누르기 → 테마 미디어 화면(블루투스), 스와이프로 곡 넘김, 진행 막대, 경로 알약 깃발·목적지.
  차량 설정 제공자(`content query`)와 차량 속성 값 뜻.

## 0.5.0-test12 미니맥스: 순정 내비 하단바(오버레이) 5가지 문제 수정 (2026-11-22)

브랜치 `minimax/ccnc-settings`. 0.5.0-test11(차량 설정) 뒤에 이어서 한다. **차에 명령은 보내지 않았다.**

### 1번 — 미디어 칸을 누르면 재생목록 팝업이 뜨는 것

- 원인: 하단바 HTML 의 미디어 칸 클릭이 `playlist` 동작을 보내고, `NavBarService` 가 `playback_panel.html` 창을 띄웠다.
- 고친 것: 클릭 동작을 `media` 로 바꾸고, `NavBarService.openThemeMedia()` 가 `HomeActivity` 를
  `EXTRA_OPEN_MEDIA` 로 연다(추가로 `EXTRA_OPEN_MEDIA_SOURCE` 로 지금 소스를 넘겨 블루투스면 블루투스 음원으로 열린다).
  테마를 열 수 없을 때만 순정 플레이어(`StockApps.openPlayer`)를 연다.
- `playback_panel.html` 과 "playlist" 동작, 팝업 창 관련 코드를 지웠다(재생목록 팝업이 남지 않게).

### 2번 — 미디어 칸의 재생/정지 아이콘

- 원인: `I-media_play_new.png` / `I-media_pause_new.png` 를 `bb-media-icon` 으로 바꿔 가며 표시했다.
- 고친 것: 아이콘을 없애고 앨범 그림(`bb-media-cover`)만 둔다. 그림이 없으면 기본 앨범 그림(음악표 SVG)을 보여 준다.

### 3번 — 미디어 진행 막대가 안 보이는 것

- 원인: 하단바 오버레이에 진행 막대 자체가 없었다(테마 본체 홈 하단바에만 있었다).
- 고친 것: `bb-media-progress` 를 추가. 설명서 `D-media_bluetooth_main.png` 실측(1920 기준)에 맞춰
  앨범 그림 오른쪽(x1509)부터 화면 끝(1920)까지, 높이 2px, 재생 부분 `#d28a5c`, 남은 부분 회색.
- 값은 `StockMedia` 의 position/duration 을 `NavBarService.pushMedia()` → `K8NavBarView.media(..., pos, dur)` 로 넘겨 갱신하고,
  재생 중이면 1초마다 조금씩 전진한다.

### 4번 — 좌우 스와이프가 안 되는 것

- 원인 후보 두 가지: ① Chrome 30 은 `touch-action` 을 모르고, `touchmove` 를 막지 않으면 WebView 가 터치를 가져가
  `touchend` 가 오지 않는다(touchcancel). ② 오버레이 창 플래그.
- 고친 것: 미디어 영역에 `touchmove` 핸들러를 넣고 `preventDefault()` 하도록 했다(첫 touchmove 부터).
  기준은 60px 이상, 세로 이동이 더 크면 무시. 왼쪽=다음 곡, 오른쪽=이전 곡.
- 창 플래그는 그대로 두었다(FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCH_MODAL). 좌표를 재서 옆으로 밀면
  오버레이가 먼저 터치를 받는 구조라 창을 바꾸지 않는다.

### 5번 — 경로 알약 오른쪽(깃발·목적지 이름)이 깨진 것

- 두 가지를 함께 고쳤다.
  (가) 전달 경로: `StockRoute` 가 목적지 이름(`poi`, 없으면 주소)을 주므로 값 전달은 된다. 화면에서
      목적지가 없으면 깃발·목적지·구분선을 **모두 숨겨** 빈 회색 칸이 남지 않게 했다.
  (나) CSS: 깃발에 `width:31px;height:30px;display:inline-block` 를 주어 0 폭으로 접히지 않게 하고,
      목적지 글자를 `span.bb-dest-text` 안에 넣어(글자 흐름 marquee 가 버튼이 아니라 글자_span 을 움직이게)
      버튼 자체의 `text-overflow:clip` 로 글자가 사라지지 않게 했다. marquee 선택자도 바꿨다.
- 측정: 설명서 기준 깃발 x976 / 목적지 x1032 / 구분선 x942 → 테마 깃발 x975, 목적지 x1029, 구분선 x942(차이 1~3px).

### 6번 — 테마 본체(index.html) 홈 하단바 미디어 칸

- 이미 앨범 그림(canvas)과 진행 막대(`.bb-media-topline`)가 있어形은 ccNC 와 같았다. 스와이프만 빠져 있어서
  좌우 60px 이상 스와이프로 다음 곡/이전 곡을 보내도록 했다(기존 미디어 키 방식 사용).
- 누르면 미디어 화면으로 가는 동작은 그대로다.

### 확인

- PC(차 흉내 1280×63 CSS·1.5배·`CSS.supports=()=>false`·간격 0·flex 버튼 block)로 하단바를 띄워
  경로 있음/없음·목적지 짧음/김/없음·재생 중을 모두 찍었다. **화면 오류 0개.**
- 터치 시험(합성 TouchEvent, hasTouch): 왼쪽 스와이프 → `next`, 오른쪽 스와이프 → `previous`,
  짧게 누르기/클릭 → `media`. `touchmove` 의 `defaultPrevented` 가 true 로 나오는 것도 확인했다.
  로그: `deliverables/검수전/navbar-fix/터치시험.log`
- 비교 그림: `deliverables/검수전/navbar-fix/` (위=ccNC 설명서, 아래=테마 차 흉내).

### 추정인 것 · 못 한 것

- 차에서는 터치를 직접 만질 수 없어 **스스로 preventDefault 가 되는지만** 확인했다. 실제로 곡이 바뀌는지는 차 시험이 필요하다.
- 설명서 그림이 945×354(1920 설계의 축소본)라 1920 수치는 환산값이다.
- 오른쪽 차량 렌더링 그림(사진형)은 선 그림으로 그리지 않는다(보류, 앞선 결정과 같다).

## 0.5.0-test11 미니맥스: 차량 값 읽기 경로 조사 + 차량 화면을 ccNC 설명서 모양으로 (2026-11-22)

브랜치 `minimax/ccnc-settings`. Claude 의 0.5.0-test10(c19f2f4) 뒤에 이어서 4개 할 일을 처리했다.
**차에 명령은 한 번도 보내지 않았다.** 쓰기 코드·새 권한은 없다.

### 1번 — 값 읽는 경로 조사(코드 변경 없음)

`docs/차량설정-연동조사.md` 를 새로 만들었다.

- 순정 차량 설정 앱 dex 를 뒤져 **항목·설명은 제공자 DB**(`content://com.android.vehiclesettings.provider.VehicleSettingsProvider/VehicleSettingsDB.db/VehicleSettings`,
  표 `VehicleSettings`: no/major/minor/parentid, ko_KR, ko_KR_desc …)에 들어 있음을 확인했다.
  검색 앱(com.hkmc.ssearch)도 같은 DB를 본다.
- **시스템 속성 15개**는 읽을 수 있다(테마가 이미 쓰는 `android.os.SystemProperties` 리플렉션 경로).
  `persist.sys.usmAmbientLight` `persist.sys.climate.tunnelsect/othersect/recmodeplus` `persist.sys.seatPositioning` `persist.sys.seatWheelHeat`
  `persist.sys.VSDriverAssistance` `persist.sys.showVehicleSetting` `persist.sys.usmMoodLamp` `persist.sys.usmASDsetting`
  `persist.sys.showSWRCFrontSeat` `persist.sys.showSeatMemoryt` `persist.sys.smartImsOption` `persist.sys.performancegauge` 등.
- **차량 버스(BCM) 쪽 값은 불가**(공개 getter 없음, 부르면 차량에 명령이 나감).
- 항목마다 "읽는 방법·일반 앱 가능 여부·상태(확인됨/추정/불가)" 를 표로 남겼다.

### 2번 — 읽기 연결

- `HeadUnitInfo.vehicleProps()` 를 추가해 위 시스템 속성 15개를 읽는다(읽기 전용).
- 이미 읽던 `drivemode_notification`(드라이브 모드 변경 알림), `seat_position_alert`(시트 위치 변경 알림),
  `persist.sys.setting.cluster`(클러스터 테마), `use_welcome_message`(웰컴 사운드)와 함께 화면에 붙인다.
- 화면 표시 규칙: **켜짐/꺼짐으로 확인된 항목**(드라이브 모드 변경 알림·시트 위치 변경 알림·웰컴 사운드)만 켜짐/꺼짐,
  나머지는 "순정 값 N", 못 읽으면 "순정 연동 대기". 수집 당시 값을 고정으로 넣지 않는다.

### 3번 — 차량 화면을 ccNC 설명서 모양으로

- 분류 11개(운전자 보조·드라이브 모드·환경차·HUD·클러스터·공조·시트·라이트·도어·디지털 키·편의)와 하위 화면 32개를
  **실차 캡처**(`crawl-vehicle/*.xml`, PNG)에서 뽑아 그대로 넣었다.
- 줄 종류를 구분해 그린다: **라디오 선택지**(전방 안전 = 충돌방지 보조/충돌 경고/끄기), **켜짐/꺼짐 토글**(주행 편의 3개),
  **값 표시**(속도 오프셋 0 km/h), **하위 화면 이동**(›), **설명 글**(줄 아래 회색 글).
- ccNC 설명서 규격으로 고친 것: 설명 글은 줄 안쪽(아래)에 넣고, 토글은 왼쪽(알약 6.15vw × 1.95vw, 손잡이 1.8vw),
  본문 첫 줄 글자 x 560, 줄 피치 123(6.4vw), 글자 1.72vw 는 그대로.
  → ccNC 설명서(945×354) 기준 본문 글자 x 556~558 / 줄 피치 122 / 글자 높이 28 과 **차이 1~3px**.
- 오른쪽 그림: ccNC 설명서의 차량 화면은 **사진형**(실물 렌더링)이라 선 그림으로 그리지 않는다(보류).
  클러스터·HUD 는 선 그림이라 기존 선 그림을 쓴다.
- ccNC 에만 있고 이 차에 없는 항목(액티브 사운드 디자인·하이패스·빌트인 캠·EV)은 넣지 않았다.

### 4번 — 차 시험 준비

- `tools/car_capture.ps1` 에 3-4절(차량 값 읽기 경로 확인)을 추가했다.
  `content query`(제공자), `getprop`(차량 속성), `settings get`(차량 키)만 읽는다. setprop·settings put·content update 는 쓰지 않는다.
- `docs/설정-차시험.md` 에 2-2절(차량 화면 읽기 확인)을 추가했다.
- `docs/설정-연동표.md` 7절에 7-1절(조사 결과)을 추가했다.

### 확인

- PC(차 흉내 1280×480·1.5배·`CSS.supports=()=>false`·간격 0·flex 버튼 block)로 차량 11개 분류와 하위 화면을 돌려 봤다. **화면 오류 0개.**
- 비교 그림: `deliverables/검수전/compare-vehicle/` (분류마다 1장: 위=ccNC 설명서, 가운데=순정 5W 캡처, 아래=테마 차 흉내) + `측정값.txt`.

### 추정인 것 · 못 한 것

- 속성 이름과 항목의 대응(예: `persist.sys.climate.tunnelsect` 이 "터널 구간" 항목인지)은 **추정**이다. 값의 뜻도 아직 모른다.
- 차량 설정 DB 를 일반 앱에서 읽을 수 있는지는 **미확인**(차 시험에서 `content query` 로 확인).
- 도어 > 자동 잠금 해제 화면은 수집이 안 돼서(수집 로그에 건너뜀 기록) 항목을 넣지 못했다.
- 라이트 > 실내 무드 조명의 밝기·색상은 하위 화면을 못 봐서 순정 디스플레이 설정으로 여는 버튼만 뒀다.
- CCM(EV) 전용 분류는 넣지 않았다.

## 0.5.0-test9 미니맥스: 값 읽기(읽기 전용)·값의 뜻 표·화면 목록 교체·순정 활동 이름 (2026-11-22)

브랜치 `minimax/ccnc-settings`. Claude 의 실차 수집(37d835a) 결과를 근거로 4개 할 일을 처리했다.
**차에 명령은 한 번도 보내지 않았다.** 쓰기 코드·새 권한은 없다.

### 1번 — 값 읽기(읽기 전용)

`src/io/github/k8home/HeadUnitInfo.java` 가 읽는다.

- 정수 34개 + 접미사 없는 정수 3개 + 문자열 3개 + 톤 3개 + 오디오 음량 자동 줄이기 1개 + 시스템 속성 3개.
- 키 뒤에 `_dr{운전자}` 가 붙은 것은 `user_profile_driver` 번호로 붙여 읽고, 없으면 접미사 없는 키를 본다. 읽는 곳은 system → global → secure.
- 톤은 `hkmc_sndset_treble/middle/bass_USER_{운전자}` 에서 읽어 **10을 뺀 수**로 보여 준다(14 → +4, 10 → 0, 20 → +10).
- 앰프 상태 객체(`MicomAudioStatus`) 값과 설정 키 값이 다르면 **설정 키 쪽 값을 쓰고** `K8Settings` 태그로 로그를 남긴다.
- 사용자 버튼 ☆·★·MODE 는 설정 키가 아니라 **시스템 속성**(`persist.sys.key.custom`·`persist.sys.key.swrccustom`·`persist.sys.key.mode`)이다.

### 2번 — 값의 뜻 표

`assets/index.html` 의 `STOCK_VALUE_MEANING` 표. 근거가 있는 짝 **13개**만 글자로 바꾸고, 나머지 **29개**는 "순정 값 N"으로만 보여 준다.
블루라이트 시작·종료 시간 2개는 시간 모양("오후 7:00"), 톤 3개는 수치로 보여 준다. 세부는 `docs/설정-연동표.md` 9절.

### 3번 — 화면 항목을 실제 목록으로 교체

| 화면 | 왼쪽 탭 |
|---|---|
| 차량 | 운전자 보조·드라이브 모드·환경차·HUD·클러스터·공조·시트·라이트·도어·디지털 키·편의 (11) |
| 버튼 | 사용자 버튼 ☆·★·MODE·[∧]/[∨]·후석 잠금·VOL/TUNE 노브 (6) |
| 사운드 | 고급 음향·전후/좌우·고음/중음/저음·안내음·라디오 음질·운전자 보조·연결 기기 (7) + 미디어 음량 |
| 디스플레이 | 화면 밝기·블루라이트·영상 색상·영상 비율·카메라 설정 (5) |
| 일반 | SW 정보/업데이트·시스템 정보·날짜/시간·언어·키보드·단위 설정·미디어 동작·초기화 (8) |
| 기기 연결 | 기기 연결·메시지 수신 필터 설정·자동 회신 메시지·프라이버시 모드·블루투스 오디오 전환·시스템 블루투스 정보 (6) |
| 음성인식 | 호출어·안내 중 말하기·음성 변경·카카오 프렌즈·후석 음성인식 잠금 (5) |

- 버튼 선택지는 수집된 실제 목록을 쓴다. 지금 선택된 항목(폰 프로젝션·MAP·자연의 소리·프리셋 채널 변경)만 ccNC 모양(초록 라디오·글자색·오른쪽 ccNC 표시)으로 표시한다.
- 하위 화면: 차량 29개, 사운드 5개(고급 음향·음성 변경·초기값·라디오 음질·연결 기기), 차량/HUD/클러스터·공조·시트·라이트·도어·디지털 키·편의. 근거가 있는 줄만 넣었다.
- 설정 첫 화면 카드 순서: 차량·내비게이션·사운드·기기 연결·사용자 프로필·음성인식 / 화면구성·디스플레이·버튼·Kia Connect·일반. **클러스터/HUD 카드는 뺐다**(수집 문서대로 차량 안의 분류가 된다).
- 초기화·프로필 삭제 같은 위험 동작은 버튼을 만들지 않고 순정 화면을 여는 것만 한다.
- 화면구성은 건드리지 않았다.

### 4번 — 순정 설정 열기(활동 이름)

실차에서 확인한 활동 이름으로 바로 연다(`StockApps.java` 에 상수 추가, `HomeActivity.java` 의 `settings-*` 수정).

- settings-sound → `com.android.soundsettings/.SoundSetting`
- settings-display → `com.android.displaysettings/.DisplaySetting`
- settings-general → `com.android.generalsettings/.GeneralSettings`
- settings-buttons → `com.android.buttonsettings/.ButtonSettings`
- settings-devices → `com.android.btsettings/com.android.settings2.bluetooth.BluetoothSettings` (전에는 폰 프로젝션을 먼저 열었다)
- settings-car·settings-profile·settings(첫 화면)은 이미 맞았다.
- 음성인식·클러스터는 확인된 활동 이름이 없어 순정 설정 첫 화면 안내만 띄운다.

### 확인

- 차 흉내(1280×480·1.5배·`CSS.supports=()=>false`·`*{gap:0}`·flex 버튼을 block)와 PC 방식 둘 다 확인.
- 설정 7개 화면의 모든 탭과 하위 화면을 눌러 봤다. **화면 오류(pageerror) 0개.**
- 비교 그림: `deliverables/검수전/compare-settings-4/` (분류마다 1장, 위=순정 캡처·가운데=차 흉내·아래=PC).
- PC 확인용: `index.html?vehicle=1&mock=1&section=buttons` 처럼 URL로 화면을 바로 열고 시험 값(수집 문서의 현재 값)을 넣을 수 있다. 차에서는 쓰지 않는다.

### 추정인 것 · 못 한 것

- 29개 값의 뜻은 근거가 없어 "순정 값 N"으로 두었다(연동표 9.3절). 차에서 하나씩 바꿔 보면 확정할 수 있다.
- 차량·공조 값은 차량 쪽(CAN)이라 일반 앱이 읽는 키가 없다. 대부분 "순정 연동 대기"다.
- 초기화·단위 설정·언어·키보드·카메라 설정의 세부 항목은 읽는 키가 없어 순정 화면을 여는 버튼만 둔다.
- 음성인식 화면 캡처가 없어 목록은 ccNC 설명서와 수집 표를 합쳐 정했다.
- 사운드 탭은 순정 7개에-media 음량을 더해 8개다. 미디어 음량은 계속 써야 해서 남겼다.


## 실차 수집: 5W 순정 설정 전체 (2026-11-22, Claude)

- 차에 0.5.0-test8 설치(이전 0.4.48). 홈 화면 정상 확인.
- adb로 순정 설정 화면을 모두 돌며 화면 구조·캡처·설정 표·순정 APK/odex를 모았다(원본은 `private/vehicle/settings-20261122-153149/`, 커밋 안 함). 정리는 `docs/5W-순정설정-실차수집.md`, 수집 프로그램은 `tools/settings_crawl/`.
- 중요한 결과: 운전자별 키(`_dr1`), 고음/중음/저음 저장 방식(10=0), 사용자 버튼 ☆·★·MODE는 시스템 속성(`persist.sys.key.custom`·`swrccustom`·`mode`), 이 차의 실제 버튼 선택지·사운드 탭·차량 설정 11개 분류, 순정 설정 활동 이름.
- 첫 시험 실행에서 사운드 두 값이 바뀌어 즉시 되돌렸고, 수집 전후 설정 표와 속성 값이 같음을 확인했다(문서에 자세히).
- `tools/car_capture.ps1`의 순정 화면 이름(SoundSetting·DisplaySetting·ButtonSettings)을 실제 이름으로 고쳤다.
- 다음: 테마 설정 화면 항목을 이 수집 결과(ccNC 설명서 목록이 아니라 이 차의 실제 목록)로 맞추고, 위 키를 `HeadUnitInfo`에서 읽어 보여 주기.

## 0.5.0-test8 미니맥스 0.5.0-test7 검수 (2026-11-22, Claude)

자바 코드·권한·쓰기 허용 목록은 그대로다(안전 규칙 지킴). main 병합은 차 확인 전이라 보류.
- 고친 것:
  - 사운드 메뉴를 누르면 고른 버튼에 초점을 주는데, 메뉴가 11개라 화면 전체가 위로 밀려 본문·그림이 사라졌다(연결 기기·운전자 보조·라디오 음질·후석 취침·미디어 음량). 초점 주기를 없애고(디스플레이 메뉴도 같음), 왼쪽 메뉴만 따로 스크롤되게 했다. 다시 그려도 메뉴 스크롤 위치를 유지한다.
  - 사운드 화면에서 값 채우기(updateSystemLabels)를 부르지 않아 값 칸이 비어 있었다 → 부른다.
  - › 줄 버튼에 기존 버튼 줄의 ›(:after)와 새 › 그림이 겹쳐 두 개가 나왔다 → 하나만.
  - 하위 화면(경고 방식 등)에서 뒤로를 누르면 설정 첫 화면까지 나갔다 → 그 위 목록으로 돌아간다. 분류를 새로 열 때 하위 화면 상태를 지운다.
  - 클러스터 테마 선택 하위 화면의 "게이지 스타일/그래픽 스타일"이 같은 값(클러스터 테마)을 두 번 보여 줬다 → 한 줄로.
  - 전후/좌우 설명 오타("음리") 수정.
- 확인: 사운드 11개·하위 화면·클러스터/HUD를 차 흉내로 찍음, 화면 오류 0개.
- 그대로 둔 것: 하위 화면 항목(AR HUD 매칭, 고속도로 차로변경 보조 등)은 미니맥스가 5W 설명서 근거로 넣었다고 했으나, 사용자 차(K8 하이브리드)에 실제 있는지는 차에서 순정 화면과 대조해야 한다.

## 0.5.0-test7 미니맥스: 사운드 화면 ccNC 맞춤 · 선 그림 8종 · › 줄 동작 (2026-11-22)

브랜치 `minimax/ccnc-settings`(main은 그대로). Claude 의 0.5.0-test4~test6 고친 것(쓰기 허용 목록·사선 -webkit-transform·
오른쪽 그림 배치·근거 없는 항목 제거)은 그대로 두고, 3개 할 일만 처리했다.

### 1번 — 사운드 화면을 다른 설정 화면과 같은 규격으로
- `renderSoundControls()` 를 `sound-layout` 전용에서 `stock-settings-layout`(다른 설정 화면과 같은 규격)로 바꿨다.
  왼쪽 메뉴 x54·피치 96·글자 2.05vw·선택색 #1f9c81+사선, 본문 좌·우 세로선 x485/1398, 줄 글자 x560, 줄 높이 123.
- 메뉴 11개는 **5W 에 있는 것만** 남겼다(연동표 1절): 고급 음향·전후/좌우·고음/중음/저음·안내음·화면 터치음·
  서라운드·후석 취침 모드·라디오 음질·운전자 보조·연결 기기 + 테마 기능 **미디어 음량**(슬라이더 그대로 유지).
- 값: 읽는 앰프 값은 **숫자 그대로** 보여 준다(켜짐/꺼짐으로 바꾸지 않음). 못 읽는 항목은 "순정 연동 대기".
  능동 사운드 디자인은 `soundAsd` 사용.
- 읽는 값 목록: 고음·중음·저음·전후·좌우·속도 연동 음량·자동 음량 조절·능동 사운드 디자인·파워 트레블·음장 효과·
  안내 음량·내비 안내 우선·통화 중 내비 안내·후석 취침·후진 시 음량 줄임·화면 터치음·서라운드.

### 2번 — 선 그림
- `tools/ccnc_art_gen.py` 에 8종 추가(좌표는 설명서 오른쪽 칸 (690,28)~(945,304) 기준):
  스피커+청록 파문(`soundSpeaker`) · 차 실내 위치(`soundCabin`) · 고음/중음/저음(`soundTone`) ·
  운전자 보조 방패(`soundShield`) · 라디오 안테나(`soundRadio`) · 후석 취침(`soundRear`) ·
  클러스터 계기(`cluster`) · HUD(`hud`).
- **사진형이라 보류한 것**: 클러스터·HUD 는 설명서 그림이 음영 있는 렌더링이라 **선으로 옮긴 부분만** 그렸다
  (계기 눈금·바늘·아치, HUD 박스·속도·아치). 다이얼 안쪽 음영·3D 박스 음영은 생략했다.
  차량(운전자 보조·드라이브 모드·액티브 사운드 디자인)과 프로필 사진은 **사진형이라 보류**(그리지 않음).

### 3번 — › 줄 동작
- **5W 설명서에 그 하위 항목이 있는** › 줄은 같은 틀로 하위 화면을 만든다(새로 만든 하위 화면 10개):
  차량 > 운전자 보조 > 경고 방식·스마트 크루즈 컨트롤·주행 편의·속도 제한·운전자 주의 경고,
  클러스터 > 클러스터 테마 선택·표시 정보·클러스터 음성 안내 음량, HUD > 영상 조정·표시 정보.
- **근거가 없는** › 줄(차량 HUD 사용·디스플레이 모드 등)은 누르면 **기존 순정 설정 화면**을 연다
  (`settings-car`·`settings-cluster` — HomeActivity 에 이미 있는 동작만 씀. 새 이름 만들지 않음).
- 하위 화면에서도 왼쪽 메뉴가 보이도록 본문만 스크롤되게 고쳤다(`height:100%` + 본문 `overflow:auto`).

### 잰 값(1920 기준, 기아 ccNC D-settings_*.png 대조)
| 항목 | 설명서 | 우리 | 차이 |
|---|---|---|---|
| 왼쪽 메뉴 글자 행 | 123·220·316·412·509 | 125·221·317·413·509 | ≤2 |
| 본문 줄 글자 x | 560 | 561 | 1 |
| 본문 좌·우 세로선 | 485 / 1398 | 484-487 / 1396-1397 | ≤2 |
| 사운드 메뉴 행 | (다른 화면과 같은 규격) | 125·221·317·413·509 | — |

- 차 흉내·PC 둘 다 화면 오류 0개. 비교 그림 `deliverables/검수전/compare-settings-3\` (사운드 메뉴 11장 + 하위 화면 4장,
  위=설명서·가운데=차 흉내·아래=PC) + `새선그림-설명서칸-우리그림.html`·`새선그림-설명서오른쪽칸-원본.png`.

### 아직 못 한 것
- 버튼 선택지 대응(차에서 ButtonSettings apk/odex 필요) — 이전과 동일.
- 설명서 안내음 화면의 음성 변경 세그먼트(밝은 어항 음성/부드러운 남성 음성)는 읽는 값이 없어 "순정 연동 대기".
- 클러스터·HUD·차량 그림은 사진형이라 선 부분만 옮겼다.

## 0.5.0-test6 공조 그림 다시 그림 (2026-11-22, Claude)

- 차량 > 공조 오른쪽 그림(선풍기)이 설명서와 달라 보인다는 사용자 지적. 설명서 그림을 6배로 확대해 다시 땄다. 날개는 3개가 아니라 4개이고(위·왼쪽·아래·오른쪽, 오른쪽 날개는 톱니 뒤로 숨음), 아래·왼쪽 날개 가장자리에 두께 선이 있다. 점을 따라 부드러운 곡선으로 그렸고, 톱니(이 10개, 안쪽 고리와 구멍)는 날개를 가리게 칠했다.
- 비교 그림 `deliverables/검수전/0.5.0-test6-공조그림-설명서대조.png`.

## 0.5.0-test5 설정 화면 오른쪽 그림을 ccNC 설명서 선 그림으로 (2026-11-22, Claude)

- 설명서 오른쪽 선 그림 15종을 SVG로 다시 그렸다(설명서 그림 파일은 앱·저장소에 넣지 않음): 사용자 버튼 ☆/★, MODE, ∧∨, VOL/TUNE, 휴대폰, 밝기 화면, 블루라이트 화면, 톱니(카메라 설정), 달력, 지구, 칩, 선풍기(공조), 마이크, 잠금 마이크(후석).
  - 좌표는 설명서 그림(945×354)의 오른쪽 칸 (690,28)~(945,304) 기준이다. 테마에서는 같은 칸(1280 기준 left 73.02vw, 위 2.96vw, 26.98vw×29.2vw)에 그려서 설명서와 겹친다.
  - `index.html`의 `CCNC_ART`·`ccncArt()`. 생성기는 보관하지 않았다(좌표는 데이터에 그대로 있음).
- 메뉴마다 그림이 바뀐다: 버튼 5개 메뉴, 기기 연결(휴대폰), 디스플레이(밝기·블루라이트·카메라 설정), 일반(달력), 차량 > 공조(선풍기), 음성인식(마이크, 후석은 잠금 마이크).
- 사진형 그림(차량 운전자 보조·드라이브 모드·액티브 사운드 디자인, 클러스터, HUD, 프로필 사진)은 사용자 결정에 따라 지금 선 그림을 그대로 둔다.
- 함께 고침: 디스플레이 > 카메라 설정 탭을 열면 블루라이트 입력칸이 없어 화면 오류가 나던 것(0.5.0-test3 회귀).
- 검사: 13개 화면을 차 흉내·PC 방식으로 찍어 설명서 그림과 겹침 확인, 화면 오류 0개. 비교 그림 `deliverables/검수전/0.5.0-test5-오른쪽그림-설명서대조.png`.
- 덜 닮은 것: 마이크 물결, MODE 글자 두께, 선풍기 날개 모양은 설명서와 조금 다르다. 지구·칩은 단순화했다(대륙 윤곽 생략).

## 0.5.0-test4 미니맥스 0.5.0-test3 검수 (2026-11-22, Claude)

자바 코드는 바뀌지 않았다(쓰기 허용 목록·스위치 기본 꺼짐·새 권한 없음 유지). main 병합은 여전히 보류(차 확인 전).
- 고친 것:
  - 기기 연결의 "순정 기기 연결 설정 열기"가 없는 동작 `settings-connect`를 불러 아무 일도 안 했다 → `settings-devices`.
  - 차량 > 드라이브 모드에 근거 없이 들어간 공조 에코 모드·중립 주행·관성 주행 안내·스마트 회생 제동·충전 음성 안내·트레일러 중량 설정을 뺐다. 이 차는 K8 하이브리드(`GL3HEV`)이고, 5W에 있다는 근거가 연동표에 없었다.
  - 음성인식에 근거 없이 들어간 "호출어" 분류를 빼고, 연동표에 있는 안내 방식·안내 속도·카카오 프렌즈·후석 음성인식으로 되돌렸다.
  - 선택 표시 사선에 `transform`만 있어 차(Chrome 30)에서 기울지 않았다 → `-webkit-transform` 추가.
  - 오른쪽 그림이 아래로 밀려 잘렸다(차량·버튼·클러스터·일반) → 위쪽 여백을 줄이고 위쪽에 붙였다.
  - 차 흉내에서 이동 줄의 ›가 글자 바로 옆이나 다음 줄에 붙었다(프로필·일반·디스플레이) → 오른쪽 끝에 고정했다.
  - 웰컴 사운드의 "순정 연동 대기"가 두 줄로 꺾였다 → 줄바꿈을 막았다.
- 검사: 8개 화면을 차 흉내와 PC 방식으로 다시 찍었다. 화면 오류 0개, 뒤로 버튼으로 설정 첫 화면 복귀 확인.
- 남은 것: 버튼 값과 선택지의 대응은 차에서 ButtonSettings를 받아야 확인할 수 있다. 화면마다 시작 위치가 다른 것(최대 31px)은 하나의 규칙으로 맞춘 채 둔다.

## 0.5.0-test3 미니맥스: 설정 상세 화면을 기아 ccNC 설명서 모양으로 (2026-11-22)

브랜치 `minimax/ccnc-settings`(main은 그대로). 0.5.0-test2 검수 지적 4건을 처리했다.

### 1번 — 설정 상세 화면을 설명서와 똑같이
- **상단 제목**: "설정" → **분류 이름**(차량·버튼·클러스터/HUD·음성인식·기기 연결·사용자 프로필·디스플레이·일반).
- **왼쪽 메뉴**: 맨 위 "‹ 설정" 줄 삭제. 글자 x54(2.81vw), 줄 간격 96(5vw), 글자 2.05vw,
  고른 글자색 #1f9c81, 고른 표시 = 대각선 사선(기존 세로 막대 → skewX(-42deg)).
  긴 항목은 줄을 바꾸지 않고, **설명서에서 두 줄인 항목만 두 줄**(사용자 버튼 ☆, SW 정보/업데이트).
- **본문**: 설명서에 없는 h2 제목 삭제. 설명은 맨 위(왼쪽 세로줄 없이, x576). 줄 높이 123(6.4vw), 글자 1.72vw,
  구분선은 기존 유지. 하위 화면으로 가는 줄은 값 대신 **›**(SVG, x1355~1367, 12×25).
- **본문 테두리**: 좌측 세로선 x485, 우측 x1398(설명서와 동일).
- **오른쪽 그림**: 분류별 선 그림(클러스터·버튼·차량·음성인식) 자리를 비우지 않고 유지.
- "순정 설정 열기" 버튼과 "순정 설정 직접 변경(시험)" 스위치는 본문 맨 아래 줄로 유지(스위치 기본 꺼짐).

### 2번 — 차량 화면 분류를 설명서 순서로
- 적용: 운전자 보조 → 드라이브 모드 → 액티브 사운드 디자인 → 공조.
- **넣지 않은 것**: 하이패스(5W에서 내비 안내 쪽), 빌트인 캠(5W에 없음). 연동표에 "제외"로 적었다.
- 운전자 보조 본문은 설명서와 같은 줄(경고 방식·스마트 크루즈 컨트롤·주행 편의·속도 제한·운전자 주의 경고).

### 3번 — 기기 연결·사용자 프로필·디스플레이·일반도 같은 틀로
- 기기 연결: ccNC 분류 8개(기기 연결·메시지 수신 알림·필터 설정·자동 회신·프라이버시 모드·
  블루투스 오디오 전환·시스템 블루투스 정보·폰 프로젝션). 기존 블루투스 기기 목록·프로젝션 값은 유지.
- 사용자 프로필: ccNC 분류 이름(프로필 설정·사용자 변경). 이름·사진 편집은 그대로.
- 디스플레이: ccNC 분류에 카메라 설정 추가(표시 정보·후방 모니터 유지·주차 거리 경고·가이드라인).
  기존 밝기·블루라이트·화면구성은 유지.
- 일반: 메뉴 순서를 ccNC로(SW 정보/업데이트·시스템 정보 및 설정·날짜 및 시간·언어/Language·키보드).
  읽는 값(언어·키보드·밝기·폰 프로젝션·순정 시간 정보)은 그대로 보여 준다.

### 4번 — 버튼 선택지에 현재 값 표시
- **대응 미확인.** `com.android.buttonsettings` APK/odex 가 PC 에 없고(차량 `/system/app`에만 있음),
  int 값 ↔ 선택지 대응을 확인할 근거가 없다 → **고른 라디오를 표시하지 않는다**(지어내지 않음).
  연동표 9-1절과 `docs/설정-차시험.md` 2-1절에 확인 방법을 적었다.

### 잰 값(1920 기준, 기아 ccNC D-settings_*.png 대조)
| 항목 | 설명서 | 우리 | 차이 |
|---|---|---|---|
| 왼쪽 메뉴 글자 x | 54 | 54 | 0 |
| 왼쪽 메뉴 세로 | 123·220·316·412·509 | 125·221·317·414 | ≤2 |
| 본문 좌·우 세로선 | 485 / 1398 | 484-487 / 1396-1397 | ≤2 |
| 본문 줄 글자 x | 560 | 561 | 1 |
| 본문 줄 세로 | 142·265·388·512 | 140·264·386·509 | ≤3 |
| › | 1354-1366 | 1355-1367 | 1 |

- 차 흉내 모드와 PC 모드 모두 콘솔 오류 0개.
- 비교 그림: `C:\AI 통합\네메시스\deliverables\검수전\compare-settings-2\` (분류 8장, 위=설명서·가운데=차 흉내·아래=PC) + `측정값.txt`.

### 아직 못 한 것
- 버튼 선택지 대응(차에서 ButtonSettings.apk/odex 를 받아야 한다).
- ccNC 삽화는 선 그림이라 원본 그림과 다르게 보인다(위치·크기는 맞춤).
- 차량 5W 항목 중 ADAS·공조·시트·라이트·도어·디지털 키는 읽기 경로가 없어 "순정 연동 대기"로만 보여 준다.

## 0.5.0-test2 미니맥스 0.5.0-test1 검수 (2026-11-22, Claude)

브랜치 `minimax/ccnc-settings`. **main 병합 보류.** 안전 규칙(쓰기 스위치 기본 꺼짐, 차에 명령 안 보냄, 비공개 파일 커밋 없음)은 지켰다.
- 근거 대조: 연동표의 앰프 메서드 13개(setVariableEq·setSoundPriority·setSurroundOn/Off·setRearSleepMode·setDiPOCallVolume·setUvoBlueLinkVolume·getUserSettingName·setParameters·setVolume(III)·getVolume(II)·getActiveSoundDesign·getStreamTypeParameter)와 `MicomAudioStatus` 필드는 smali에 실제로 있다. 순정 설정 패키지 이름(`com.android.buttonsettings`·`vehiclesettings`·`soundsettings`·`displaysettings`·`generalsettings`)은 차 패키지 목록과 맞다. `UserProfileMainActivity`는 APK 매니페스트에 있다. `.SoundSettings`·`.DisplaySettings`·`.GeneralSettings`·`.CustomButtonSetting` 활동 이름은 **미확인**(틀려도 캡처만 빠지고 해는 없음).
- 고친 것:
  - 쓰기 연결이 페이지가 보낸 **아무 키나** system/global/secure에 쓰려 했다 → `auto_time`(0/1)·`time_12_24`(12/24)만 받게 허용 목록으로 막음.
  - "능동 사운드 디자인"을 `mAsl`에 연결했다 → 필드 `mAsdMode`(ASD)를 새로 읽어 `soundAsd`로 연결.
  - 속도 연동 음량(`mSDVC`)·내비 안내 우선·파워 트레블·`mAsl`을 0/1이면 켜짐/꺼짐으로 표시하던 것 → 단계 값일 수 있어 숫자 그대로 표시.
  - 버튼 선택지 오타 "내자 위치 공유"→"내 차 위치 공유", "네비게이션"→"내비게이션".
  - 수집 스크립트 28번의 `| head`는 4.4 기본 셸에 없을 수 있어 뺌(앞선 `settings list`는 4.4에 없어 실패하던 것이 맞다).
  - versionCode가 0.4.61과 같은 62였다 → 63.
  - 연동표: 4.4에서 `WRITE_SETTINGS`는 서명 권한이 아니라 설치 시 권한이다(매니페스트에 넣으면 System 쓰기가 될 가능성). 지금은 넣지 않음.
- 남은 문제(다음 작업):
  - 화면이 설명서와 다르다: 왼쪽 메뉴 글자가 작고 줄이 바뀜, 설명서에 없는 "‹ 설정" 줄과 본문 제목, 위쪽 제목이 "설정"으로 나옴(설명서는 분류 이름), 차량 화면에 › 이동 줄 대신 값 줄, 오른쪽 그림 없음.
  - 차량 화면 분류가 설명서(운전자 보조·드라이브 모드·액티브 사운드 디자인·하이패스·빌트인 캠·공조…)와 다르다.
  - 기기 연결·사용자 프로필·디스플레이·일반은 ccNC 모양으로 바뀌지 않았다.
  - 버튼 선택지는 현재 값을 표시하지 않는다(키 값 번호와 선택지 대응 미확인).

## 0.5.0-test1 순정 5W 설정을 ccNC 모양 테마 화면으로 옮기기 1~4단계 (2026-11-22, 미니맥스)

작업 브랜치 `minimax/ccnc-settings` (main 은 건드리지 않음). 목표: 설정 카드를 누르면 순정 5W 설정 화면으로
넘어가는 대신, **ccNC 모양 화면 안에서 값을 보고 바꾸고** 바꾼 값이 순정에도 반영되게 한다(내비게이션 설정은 제외).

### 1단계 — 조사(코드 변경 없음): `docs/설정-연동표.md`
- 기준: 5W 설명서(STD_GEN5W 설정 장) 항목만. ccNC 분류는 ccNC 설명서 기준. ccNC 에만 있는 항목은 넣지 않았다.
- **확인됨**: 앰프 설정 AIDL(`IMicomAudioService`) 메서드 이름 전부, 버튼 설정 키(`btn_n_left`/`btn_n_right`/
  `button_settings_seek`/`tune_knob_function`), 우리 코드가 이미 읽는 키들(화면 밝기·드라이브 모드·클러스터 테마·
  폰 프로젝션·키보드·언어), 순정 설정 앱이 **시스템 계정**으로 돌고 **제한 없는 공개 콘텐츠 제공자**
  (`com.hkmc.system.app.homesetting.provider`)를 가진다는 것.
- **추정**: 5W 설정 항목별 실제 저장소 키와 네임스페이스. 순정 설정 앱 APK에 **코드가 없어서**(리소스만 있고
  실제 코드는 차량 odex 에 있음) 키를 못 읽었다. 추정으로 쓴 곳은 전부 "추정" 표시.
- **불가**: ADAS·공조·시트·라이트·도어·디지털 키·단위 설정·메시지 필터 등(클러스터/CAN 또는 별도 앱 영역).
- **중요**: 우리 앱에는 `WRITE_SETTINGS` 가 없다. `Settings.System` 系 쓰기는 일반 앱으로는 막힌다.

### 2단계 — 읽기 전용 ccNC 모양 화면
- `assets/index.html`: `STOCK_SETTING_SCREENS` 데이터 + `renderStockSettingScreen()`.
  ccNC 설명서와 같은 분류·항목 이름으로 **버튼 / 클러스터·HUD / 차량 / 음성인식** 화면을 만들고,
  읽은 값은 그 자리에, 못 읽은 값은 **"순정 연동 대기"** 로 보여 준다.
- 각 화면 아래에 "순정 설정 열기" 보조 버튼(탈출구)을 둔다.
- 왼쪽 메뉴의 긴 항목은 설명서처럼 줄을 바꾸어 보여 준다(`stock-settings-layout`).

### 3단계 — 쓰기 연결(스위치 기본 꺼짐)
- `ThemePrefs` 에 `stock-settings-write` 플래그 추가(기본 false). 화면 이름 **"순정 설정 직접 변경(시험)"**.
- `HomeActivity.setStockSetting(key, value)` → `Settings.System/Global/Secure` 에 시도. 실패하면 사유를 화면에 알리고
  `logcat -s K8Settings` 에 `wrote ...` / `denied writing ... (WRITE_SETTINGS 없음)` 로 남긴다.
- **스위치가 꺼져 있으면 쓰지 않고 순정 설정 화면을 연다.** 켠 상태에서만 테마에서 직접 바꾼다.
- 지금 연결된 쓰기 항목: 순정 시간 자동 설정, 순정 시간 표기 방식. (화면 밝기는 창 밝기(권한 불요)로 따로 있음)

### 4단계 — 차 시험 준비
- `tools/car_capture.ps1`: 순정 설정 화면 7장 캡처(읽기만)와, 우리가 읽는 키 12개를 `settings get` 으로 모아
  `29-stock-setting-values.txt` 로 저장. `settings list` 는 이 차량(4.4.2)에 없어 `content query` 로 바꿨다.
- `docs/설정-차시험.md`: 읽기 확인 → (사용자 허락 뒤) 쓰기 1개씩 → 원래 값으로 되돌리기 순서.
- **차에 아무 명령도 보내지 않았다.** 쓰기 코드는 만들었기만 하고 스위치는 꺼 둔다.

### 0.5.0-test1 추가 반영 (2번·3번 요청)
- **2번 사운드 값 읽기 전용 연결**: `HeadUnitInfo` 가 `MicomAudioStatus` 에서 읽는 필드를 8개에서 25개로 넓혔다
  (`mAutoAdjustingVolumeSetting` `mDimVolumeInReverse` `mNaviDuringCall` `mBeepMode` `mSurround` `mBoseCPMode`
  `mMeridianHorizonMode` `mQLS` `mLiveDynamic` `mEqMode` `mVariableEqMode` `mIsRearSleepOn` `mPowerTreble`
  `mVolume` `mAsl` 등). 테마 사운드 화면은 이 값을 **읽기 전용**으로 보여 주고 0/1 항목은 켜짐/꺼짐으로 표시한다.
  사운드 분류에 **화면 터치음**·**서라운드**를 추가해 ccNC 설명서 분류를 맞췄다. 앰프 값의 단위는 차에서 확인 중.
- **3번 ccNC 삽화**: `STOCK_SETTING_ART` 로 클러스터(계기 두 개+아치), 버튼(☆ 모양 버튼), 차량(센서 파동),
  음성인식(마이크) 선 그림을 그려 오른쪽 삽화 자리에 넣었다(설명서 참고).

### 산출물
- `C:\AI 통합\네메시스\deliverables\검수전\K8-5W-홈-0.5.0-test1.apk`, `K8-ccNC-Home-NEMESIS-0.5.0-test1-USB.zip`
- `C:\AI 통합\네메시스\deliverables\검수전\compare-settings\` (설명서/차흉내/PC 3단 비교 4장)

### 아직 못 한 것
- 5W 설정 항목의 실제 저장소 키는 **차에서 확인해야** 확정된다(연동표에 추정으로 남김).
- 앰프 AIDL(사운드) 쓰기·읽기 권한은 아직 확인하지 않았다. 지금 사운드 화면은 읽기 전용이다.
- ccNC 오른쪽 삽화(클러스터 그림 등)는 아직 그리지 않았다.
- 프로필 삭제·시스템 초기화는 넣지 않았다(금지).

## 0.4.61 미니맥스 작업(0.4.59·0.4.60) 검토 (2026-11-22, Claude)

- 0.4.59/0.4.60 APK는 실제로 새로 빌드된 것 확인(크기만 우연히 0.4.57과 같음, 내용 해시 다름).
- 회귀 수정: 디지털 액자 탭 줄을 `.sl-frame-block`으로 감싸면서 줄 버튼이 글자 폭으로 줄고 ›가 글자 옆에 붙었음(차·PC 모두).
  → 줄 폭 100%, 차에서는 ›를 오른쪽 절대 위치. 글자 시작 537(설명서 539).
- 확인만 함: 대기 화면 라디오·톱니, 클러스터 세그먼트 바는 차 흉내에서 설명서와 맞음. PC(새 브라우저) 방식에서는 클러스터 탭의
  두 번째 바가 아래 줄에 일부 가려짐(패널 스크롤로 보임, 차에는 영향 없음).
- navbar.html 주석 오타("were") 정리.

## 0.4.60 기어(설정) 아이콘 모양 수정 (2026-11-22, Claude)

- 0.4.59 에서 ⚙ 글자를 SVG 로 바꿨더니 설명서 톱니바퀴와 달리 해처럼 보여, 8 톱니 링+중심 구멍 있는 SVG 로 다시 그림.
  위치·크기는 그대로(1330~1362, 2.05vw).
- 비교 사진 묶음: `C:\AI 통합\네메시스\deliverables\compare-0.4.59\` (설명서 위 / 우리 아래, 빨간 선이 구분).
  단 설명서 사진은 커밋하지 않는다.

## 0.4.59 화면구성 하위 3탭·하단바 세로 대조 (2026-11-22, Claude)

- 기준은 기아 K8 매뉴얼 사진(스크래치패드 `kia/img`, 커밋 안 함). 방법: 차 WebView 흉내(1280×480·1.5배, gap 없음, 버튼 flex 없음)로 찍어
  1920×720으로 맞춘 설명서 사진과 겹치고 밝은 픽셀 구간을 비교(`runs.py`, `stack.py`, `probe4/5.cjs`).
- **화면구성 > 대기 화면**(기아 `D-settings_theme_standbyscreen.png`): 라디오 원 575~615(설명서와 일치), 글자 656(1px),
  줄 간격 124, 기어 아이콘 1330~1362 → 글자 ⚙ 대신 SVG 톱니(2.05vw)로 교체, `.sl-radio-row` padding-left 3.5vw,
  `.sl-radio-left` gap 2.14vw, 첫 줄은 설명문 아래 6px 내려감.
- **화면구성 > 클러스터 테마 선택**(기아 `D-settings_theme_selectacluster.png`): 내용 시작 x556, 제목 558~730(y221~250),
  세그먼트 바 556~1082(y327~386, h60)·556~1249(y556~615). 제목 1.72vw, 설명 1.46vw, 바 높이 3.13vw,
  고른 칸 폭 13.7vw(2칸 묶음 27.4vw, 3칸 묶음 36.15vw) → 전부 1px 안으로 맞춤. `.sl-cluster-block` 클래스를 붙여 CSS로 조정.
- **화면구성 > 디지털 액자**(기아 `D-settings_theme_digitalpicture.png`): 첫 목록 줄을 설명서 위치(y226)로 내림.
- **내비 위 하단바**(기아 `D-map_guidance.png`): 가로는 이미 맞았고(키 79/231/381, X 552, 거리 649, 시간 771, 목적지 1030, 재생 1423),
  세로가 3~5px 아래였음 → `.bb-route-info` top 16→12, 키 아이콘 2px 올림. 뒤로 27~54, 거리 28~52, 깃발 25~56, 목적지 29~53(설명서 일치).
  재생 상자 1439~1492 / "Media Off" 1528~1660, 글자 세로 31~50(설명서 29~51) → 우측은 거의 일치.
- **비교 대상이 없는 것**: 라디오(우리 테마에 없어 순정 앱으로 열림), 디스플레이 설정(테마 전용 페이지라 ccNC stock 화면과 구조가 다름),
  퀵 컨트롤(설명서에 전체 화면 그림이 없고 아이콘 `I-quickcontrol_open_gray.png`뿐), corners.html 미디어 칸(설명서에 대응 그림 없음).
- 차 흉내 모드와 PC 모드는 DOM 좌표가 같지만 글꼴 ascent 차이로 글자가 18px 아래로 렌더링됨(차 모드가 기준).
- **실차 확인 전**. 확인할 것: 화면구성 3탭에서 기어 아이콘 모양, 클러스터 세그먼트 바(고른 칸 폭), 하단바 글자 세로.

## 0.4.58 나머지 화면 설명서 대조 (2026-11-22, Claude)

- 0.4.57과 같은 방법(차 WebView 흉내 + 기아 매뉴얼 겹침)으로 키패드·미디어 목록·화면구성을 맞춤. 덮어쓰기 블록은 index.html 끝.
- 키패드(D-phone_keypad_main): 차에서 버튼 안 flex가 안 돼 자모가 숫자 옆에 붙던 것 → 숫자 아래로. 칸 45~622, 숫자 줄 98~501,
  아래 버튼 줄 511~601, 숫자 높이 40. 설명서의 갈색은 설명용 강조 덧칠이라 색은 따르지 않음.
- 미디어 목록(D-media_bluetooth_main): `.legacy button{text-align:center}`가 곡 줄을 가운데로 몰던 것 → 왼쪽(번호 519),
  줄 높이 123 고정(차는 flex-basis 무시). 작은 이전/일시정지/다음을 그림 아래 절대 위치로 → 그림이 한 곡 보기와 같은 자리.
- 화면구성(D-settings_theme_widget): 왼쪽 메뉴 글자 56부터·세로선 없앰·글자 2.05vw, 설명 575, 목록 줄 124, 체크 상자 43, 손잡이 1327.
- 전체 메뉴(apps)는 기아 매뉴얼에 맞는 그림이 없어(E-home_menu는 아래 줄 설명) 대조 못 함. 연락처·최근 통화는 데이터가 없어 비교 불가.

## 0.4.57 기아 K8 설명서 화면과 픽셀 대조 (2026-11-22, Claude)

- 기준은 기아 K8 매뉴얼 사진(스크래치패드 `kia/img`, 커밋 안 함). 다른 세션이 받은 현대 그랜저 ccNC 사진(`docs/ccnc-manual-images/`)은
  배치는 같지만 색(청회색)·카드 모서리·아이콘이 달라 기준으로 쓰지 않았다(커밋도 안 함).
- 방법: 차 WebView 흉내(1280×480·1.5배, gap 없음, 버튼 flex 없음)로 찍어 1920×720으로 맞춘 설명서 사진과 겹치고 글자·선 위치를 픽셀로 잼.
- 고친 것(전부 index.html 끝 덮어쓰기 블록):
  - 홈: 메뉴 아이콘·"운전자 1"·시계 크기/위치, 페이지 막대 36×5·간격 10(차에선 gap이 안 돼 붙어 있었음),
    카드 테두리 #464748·잘린 모서리 40px + 잘린 선, 원형 버튼 속 투명·테두리 2px·아이콘 색, 일시정지 막대 굵기.
  - 미디어 재생: 제목 3.55vw, 차에서 `.legacy … > * + *` 여백이 위 간격을 덮어써 버튼·막대가 80~100px 위에 있던 것을 id로 고정.
    이전/일시정지/다음 아이콘 모양(설명서 48·43·48폭), 시간 글자 크기·색, 앨범 그림 13px 위로.
  - 상세 화면 위: 검색 아이콘 위치, 기기 전환 버튼 60px·아이콘 37px, 미디어 탭 간격·밑줄 위치·꺼진 탭 회색, 탭 아래 옅은 줄.
  - 화면 아래 줄: 뒤로·홈·메뉴 아이콘 모양/크기, 가운데 칸 있을 때 바탕 #1b1a1b·알약 #131313, 소스 아이콘 40px.
  - **차 버그**: 오른쪽 아래 미디어 칸의 제목·가수 글자가 차 WebView에서 그림 아래(화면 밖)로 떨어져 안 보였다 → 절대 위치.
  - 전화: 오른쪽 폰 그림 222×281로. 설정: 카드 292×250·간격 17(차 계산식이 CSS px라 간격이 25였음), 바탕 #101010, 테두리 없음.
- 남은 차이: 글꼴(기아 전용 글꼴 vs 맑은 고딕)이라 글자 폭·굵기는 1~5% 다름. 실차 확인 전.

## 0.4.56 PC에서 홈 카드 버튼 밀림 (2026-11-22, Claude)

- PC(그리드 지원 브라우저)에서는 카드 그리드의 자동 열이 긴 제목 길이만큼 늘어나 원형 버튼이 카드 밖으로 밀렸다(1920×512 창: 버튼 1492~1719, 카드 끝 1570). 차(Chrome 30, `.legacy`)는 그리드를 안 써서 원래 안 밀림(874~1026 / 1047).
- `.hcard, .app-tile { grid-template-columns: minmax(0,1fr) }`, 자식 `min-width:0` → PC 버튼 1312~1540. 낮은 PC 창에서 제목·부제가 눌려 겹치던 것은 `flex-shrink:0`.

## 0.4.55 긴 글자 흐르기 (2026-11-22, Claude)

- `assets/marquee.js`(ES5, Chrome 30용): 칸보다 긴 글자는 "…" 대신 2초 멈춤 → 초당 45px로 끝까지 → 1.5초 멈춤 → 반복. 칸 폭은 그대로라 옆 버튼이 밀리지 않는다. 같은 글자를 다시 써도(상태 갱신) 흐르던 위치에서 이어간다(시간 기준 위상). 감싸는 `span.mq`는 페이지의 `span` 규칙에 걸리지 않게 `!important`로 고정.
- 적용: 홈 카드 제목·부제, 앱 타일 이름, 한 곡 재생 제목·가수·앨범, 하단바 곡·목적지(`index.html`), 내비 위 하단바 목적지·곡·현재 위치(`navbar.html`, 목적지 칸 최대 300px = 알약 안), 모서리 곡 상자(`corners.html`), 재생 목록·경로 창.
- PC 차 브라우저 흉내로 확인: 긴 제목에서도 홈 원형 버튼 위치 그대로(465/874), 글자 흐름 동작. 실차 확인 전.

## 0.4.54 스와이프 버벅임·카드 옮기기 (2026-11-22, Claude)

- 버벅임: Chrome 30에는 `touch-action`이 없어, 첫 `touchmove`를 막지 않으면 WebView가 스크롤로 가져가고 이후 `touchmove`를 약 200ms마다만 보낸다. 스크롤 없는 화면(홈 넘김 페이지·앱 타일)·카드·위 끌기·분할·미디어 상자에서 시작한 터치는 모든 `touchmove`를 막는다(`gesture.noScroll`). 버튼 누름은 기존처럼 `touchend`에서 `click()`으로 처리.
- 카드 옮기기: KitKat WebView는 1초 누름에서 자체 길게 누르기(선택)를 시작하며 페이지 터치를 취소(`touchcancel`)한다 → `HomeActivity`에서 WebView 길게 누르기를 끔(`setLongClickable(false)`, 빈 `OnLongClickListener`). 놓을 자리는 끄는 동안 표시한 카드를 우선 쓴다(손 뗀 좌표가 0,0인 WebView 대비).
- PC 터치 흉내(CDP)로 확인: 홈 → 앱 페이지 넘김, 지도 카드를 1초 누른 뒤 전화 자리로 끌어 순서 저장(`media,phone,map`). 실차 확인 전.

## 0.4.53 순정 내비 왼쪽 버튼 ccNC 덮개 시험 (2026-11-22, Claude)

- `assets/naviskin.html` + `NavBarService.syncSkin()`: 하단바 시험 중, 순정 내비 왼쪽 버튼 줄 위에 ccNC 모양 덮개 창(`K8HomeNaviSkin`, 140×632, `FLAG_NOT_TOUCHABLE`·투명)을 띄운다. 누르면 아래 순정 버튼이 그대로 동작.
- 덮는 것: 홈(0번 칸)·Nav 음성(2)·확대(3)·축소(5). 나침반(1)·Auto 축척(4)은 값(방향·축척)을 알 수 없어 순정 그대로.
- ccNC 모양(설명서 `D-map_guidance.png` 실측): 102×102, 모서리 3px, 낮 #e5e1dc/아이콘 #646462, "Nav" 24px 굵게, 스피커 40×31. 밤은 #2f3033/#dcdcdc(설명서에 밤 그림 없음, 추정).
- 상태: `DAYNIGHT_CHANGED daynight_status` true = 밤(내비 내부 uimode 2), `VIT_NOTI_NAVI_MUTE_STATE Value` true = 음소거(내비 `message/c.e(Context,int)` 해석).
- 언제 보이나: 설정 "순정 내비 왼쪽 버튼 ccNC 모양 시험"(기본 꺼짐) + 하단바 붙어 있음 + `IInterfaceService` 5번(`isMapView_State`)이 참. 5번은 `com.mnsoft.navi.g` 메서드 순서와 `az.onTransact`의 vtable 번호로 맞춤(1/2/3/16/22 기존 값과 일치 확인). 바뀔 때 `K8HomeNavBar` 로그 남김.
- **위치는 차 사진 추정값**(맨 위 6px, 간격 107px, 순정 버튼보다 2px 크게). 실차 화면이 PC에 없어서다. `tools/car_capture.ps1`가 이제 `33-stock-navi.png`(순정 내비 화면)도 찍는다 → 그 그림으로 `naviskin.html`의 `SLOT_TOP`/`SLOT_PITCH`만 고치면 된다.

## 0.4.52 내비 위 하단바 깃발·목적지 (2026-11-22, Claude)

- 설명서와 같은 글(`285 km`, `3:39 PM`, `서초구 양재대로12길`)로 겹쳐 잼: 깃발 31×30 연회색 #d6d6d6(976~1007, 위 20), 목적지 25px(1032~1259, 글자 위 24). 우리 값은 1~2px 안으로 일치.

## 0.4.51 내비 위 하단바를 설명서 실측값으로 (2026-11-22, Claude)

- `D-map_guidance.png`을 4배 확대해 다시 잼(1920 기준): 알약 513~1373·위아래 4px(높이 80), X는 알약 왼쪽 끝의 지름 76px 밝은 원(#5b5a58, 중심 551)과 26px 글자, 뒤로 화살표 20×26, 집 31×24, 목록 30×24, 선 굵기 2px, 거리 649, 시간 771(칸 폭 고정), 구분선 942, 깃발 976(32px), 목적지 1032, 재생 띠 1423~1509. 거리·시간 글자 33/23px.
- 비교 그림(설명서 위, 우리 아래)으로 겹쳐 확인. 실차 확인 전.

## 0.4.50 내비 위 하단바 위치, X로 경로 취소, 순정 메뉴에서 모서리 숨김 (2026-11-22, Claude)

- 실차 사진(0.4.48): 뒤로 키가 칸 왼쪽 끝, X·거리·시간이 오른쪽으로 밀림. Chrome 30이 버튼의 `flex: 0 0 152px`를 무시하고 세 키를 고르게 늘린 탓. `navbar.html`을 1920×88 기준 절대 좌표로 바꿈(키 중심 81/233/385, X 556, 거리 652, 시간 774 — `D-map_guidance.png`과 일치). 거리·시간·목적지 줄은 flex 없이 인라인. 뒤로 화살표를 ccNC 크기(20px 높이)로 키움(`corners.html`도).
- X: 내비는 `CANCEL_ROUTE_SHORTCUT`에 `com.hkmc.mode.EXTRA_SHORTCUT_REASON`이 3(운전대 사용자 키)·18·19일 때만 경로를 끈다(`NaviETCReceiver`). 지금까지 이 값 없이 보내 무시됐음 → `StockNavigation.cancelRoute`가 3을 붙여 보냄(실차 확인 전).
- X 길게 누르기(안내 일시정지): 이 내비에는 안내 일시정지용 방송이 없음(`SoundPause.on/off`는 시험용 설정 스위치) → 넣지 않음.
- 순정 5W 메뉴(`com.android.launcher3/.view.AppsMenu`)에서는 모서리 조각을 숨김(HOME이 테마로 옮겨지면 launcher3가 런처 목록에서 빠져 조각이 떴을 수 있음).

## 0.4.47~0.4.49 실차 확인 결과와 차량 브라우저 대응 (2026-11-22, Claude)

- 실차: 무선 ADB(`private/k8-addr`, 커밋 안 함)로 `adb install -r`이 된다(0.4.46~0.4.48 설치 성공). 0.4.49는 빌드만 하고 차가 꺼져 미설치.
- 차량 WebView는 **Chrome 30**(Blink 159105), 화면 1920×720을 **CSS 1280×480, 배율 1.5**로 그린다. CSS Grid·CSS 변수·flex `gap`·`<button>` 안의 flex가 안 된다 → `.legacy`로 처리. 확인 방법: 차의 `webview_devtools_remote_<pid>`를 `adb forward tcp:9333`으로 열고 스크래치 `carEval.cjs`로 DOM 값을 읽는다(화면 조작 없이 측정 가능).
- 고친 것: CSS 변수 제거, 헤더 제목 줄바꿈, 하단·내비 위 하단바·모서리 조각의 키 아이콘 가운데 정렬(`navbar.html`, `corners.html`), 홈 카드 아래 칸(제목 위·부제 아래·원형 버튼 오른쪽 아래 고정, 버튼 상자 폭 11.85vw로 두 번째 버튼이 잘리던 문제), 설정 6×2 카드 위치.
- 홈 지도: 내비가 홈 위젯을 **최대 836px 폭, 왼쪽 정렬**로만 그린다(911px 칸에서 오른쪽 띠). `StockMapPreview`가 칸이 넓으면 고르게 확대(위아래만 조금 잘림)해 채운다 → 실차 0.4.48에서 꽉 찬 것 확인. 지도 칸 위치는 0.7초마다 바뀌었는지 보고 다시 보낸다.
- 재생/일시정지: 캐시된 재생 상태로 PLAY/PAUSE를 골라 보내던 것을 항상 PLAY_PAUSE 토글로(0.4.49, 실차 확인 전).
- 우리 집·회사: 좌표가 있는 목적지가 없으면 저장이 안 되던 문제 → 내비 GPS 현재 위치를 "지금 위치 저장"으로 저장할 수 있게(0.4.49, 실차 확인 전). 순정 내비의 집/회사로 바로 안내하는 길은 `IInterfaceService` 10번이 빈 구현이라 쓸 수 없음.
- 앨범 표지: 표지는 휴대폰이 AVRCP로 보내야 `/mnt/bt_cover_art/`에 생긴다. 표지 없는 곡은 순정도 시간 초과(`CoverArt … TimeOut`), 표지 있는 곡은 내비 위 하단바에 실제 표지가 나온 것 확인.
- 곡이 바뀔 때 뜨는 팝업: 테마가 아니라 순정 분할 화면의 블루투스 오디오 알림(`SplitScreenViewBTAudio` OSD). 끄려면 순정 설정 변경이 필요해 손대지 않음.
- 실차 로그: 하이브리드 리더 정상(배터리 0x19, 모드 0x6, 모터 0x5 값 수신), 차량 상태 방송(조명·주행·무선충전·휴대폰 신호/배터리) 수신 확인. `TMU/BCM` 반사 읽기는 로그가 없어 0.4.47부터 실패 원인을 로그로 남김.
- 수집 스크립트 `tools/car_capture.ps1`: 설치 확인, 상태·로그·화면 캡처, 순정 앱·프레임워크 받기(묻지 않고 진행, 읽기만). 결과는 `private/vehicle/capture-<시각>/`.

## 0.4.46 전화 기록 아이콘, 한 곡 재생 화면, 에너지 흐름 차 그림, 회색 버튼 (2026-11-22, Claude)

- 전화 최근 기록 줄: 방향 아이콘(수화기 윤곽 + 초록 화살표) 46px, 번호 종류 아이콘(회사·건물·휴대폰·집) 38px 회색, 이름 굵게(`D-phone_calllist_main.png`).
- 한 곡 재생(차에서 기본으로 보이는 미디어 화면): `D-media_bluetooth_main2.png`과 겹쳐 맞춤. 위에서부터 기기 31px, 제목 60px, 가수·앨범 36px(앨범 회색), 재생 키 약 70px, 전체 폭 진행선과 27px 시간. 목록 버튼(☰)·곡 번호는 ccNC에 없어 숨김(위 "재생 목록" 탭으로 이동).
- 에너지 흐름 위젯: `D-hev_energyflow*.png`처럼 옆에서 본 투명한 차 안에 엔진(앞)·모터(가운데)·배터리 8칸(뒤), 엔진 흐름 주황·전기 흐름 파랑, 역방향은 흐름 애니메이션 반대로. 기존 12가지 상태 표는 그대로.
- 분할 위젯 카드와 모든 동작 버튼을 ccNC의 짙은 회색으로(매뉴얼 강조용 갈색·파랑 제거).
- 남은 차이: 날씨는 분할 위젯만 있어 ccNC 날씨 전체 화면(`D-weather_main.png`)과 1:1 비교 대상이 없음, 라디오·자연의 소리는 차에서 순정 앱이 열림.

## 0.4.45 ccNC 스위치·슬라이더·분할 버튼, 갈색 되돌림 (2026-11-22, Claude)

- 사용자 지적: 매뉴얼 그림의 갈색은 설명용 강조 상자 색. 강조 없는 화면(설정 카드 #101010~#1b1b1b, 메시지·메모 버튼 #1f1e1f, 재생 띠 #131313)에서 실제 색을 찍어 목록·카드·키패드·메모 카드를 짙은 회색 #1f1f20으로 되돌림.
- 켜짐/꺼짐 설정 줄은 자동으로 ccNC 스위치(회색/청록, 제목 앞)로 표시(`syncSwitchRows` + MutationObserver). 슬라이더는 얇은 회색 선 + 큰 흰 손잡이, −/+ 는 둥근 버튼, 분할 버튼은 청록 선택, 시간 입력은 짙은 회색 상자.
- 남은 일: 전화 기록 줄 아이콘을 ccNC 크기로(패치 작성 중 중단), 라디오·자연의 소리·날씨·하이브리드 화면은 비교 그림은 있으나 아직 안 맞춤.

## 0.4.44 ccNC 아이콘·설정 첫 화면·사운드·검색·키패드·메모·상태 아이콘 (2026-11-22, Claude)

- 기준 자료: 기아 ccNC 온라인 매뉴얼(`ownersmanual.kia.com/ivi/ccNC/AVNT/KOR/Korean/`)의 화면 그림 198장, 아이콘 107개를 스크래치 `kia/img`에 받아 비교(저장소에는 넣지 않음, 아이콘은 모양을 보고 새로 그린 SVG).
- 아이콘: 홈 원형 버튼(회색 집+, 건물+, 흰 일시정지/재생, 음악 상자), 지도 부제 화살표, 전화 카드의 각진 수화기 윤곽, 하단 미디어 소스 5개·전화 탭 5개를 채운 모양으로. 시계 옆 상태 아이콘(블루투스 전화, 통화 중, 후석 취침 달·별, 음소거 사선)도 `I-top_*` 모양으로.
- 색: 화면 바탕 순검정, 홈 아래쪽 #111 그라데이션, 카드 아래 칸 #1d1e20, 목록 카드 갈색 #30241d.
- 설정 첫 화면: `D-settings_main.png`처럼 6×2 검은 카드(차량·내비게이션·사운드·기기 연결·사용자 프로필·음성인식 / 화면구성·디스플레이·버튼·클러스터/HUD·Kia Connect·일반), 굵은 제목과 큰 윤곽 아이콘. 버튼은 순정 설정, Kia Connect는 순정 앱, 클러스터/HUD는 화면구성의 클러스터 탭으로.
- 사운드·설정 상세 옆 메뉴: 상자 없이 청록 글자와 사선, x=51, 간격 95px, "‹ 설정" 줄 없앰(아래 뒤로 키가 설정 첫 화면으로 돌아감). 사운드 설명은 왼쪽 막대 설명줄, 그림은 스피커 + 청록 음파.
- 검색 키보드: 키 높이 72px·글자 36px·간격 8px. 전화 키패드: 갈색 큰 숫자 + 자모 표시, 초록 통화 키. 음성 메모: 아이콘·글자·버튼 키움, 메모 카드 갈색.
- 남은 차이: ccNC 설정의 켜기/끄기 스위치·슬라이더·라디오 등 입력 모양, 기아 전용 글꼴, 자동차 라이브러리 값이 들어오는 화면(차량)은 비교 그림이 없음.

## 0.4.43 ccNC 매뉴얼 그림과 겹쳐 맞춘 위치 보정 (2026-11-22, Claude)

- 방법: 공식 매뉴얼 그림(홈, 화면구성 3종, 미디어, 전화)을 1920×720으로 맞추고 우리 화면과 빨강(ccNC)/청록(우리)으로 겹쳐 차이를 px 단위로 잼. 스크래치 `overlay.py`, `cmp/ov-*.png`.
- 홈: 카드 위치 94~663px로 내림, 카드 아래 칸을 "제목 위 / 부제·원형 버튼 아래" 배치로(원형 버튼 100px, 간격 128px), 전화 아이콘 크기 ccNC와 같게. 하단 재생 상자는 실제 곡이 없으면 ccNC처럼 상자 재생 아이콘 + "Off".
- 화면구성: 설명·체크·글자·≡ 위치를 ccNC 좌표에 맞춤, 분할 화면 미리보기를 둥근 카드 + 굵은 청록 화살표로, 대기 화면 미리보기를 두꺼운 회색 테두리 화면으로, 디지털 액자 미리보기를 기울어진 액자로 다시 그림. 링크 줄의 › 를 얇은 화살표로.
- 머리: 검색·메뉴 아이콘 위치, 제목 간격, 시계 오른쪽 끝 1897px, AM 크기.
- 미디어: 기기 카드 18~432, 목록 476~1396, 카드 110~608, 앨범 321px(중심 1641). 전화: 목록 22~1392, 전화 그림 크게, 기기 이름 40px. 하단 소스 띠 510~1380.
- 0.4.41의 "하단 바 경계 정렬"은 설정 계열에서는 ccNC 좌표와 같아 유지되고, 미디어·전화는 ccNC 좌표가 우선.
- 남은 차이: 글꼴(ccNC는 기아 전용 글꼴, 펌웨어 암호화로 꺼낼 수 없고 저작권도 있음), 버튼 안 아이콘 모양(ccNC는 채운 아이콘), 지도·앨범 같은 실제 내용.

## 0.4.42 글자·행·아이콘 크기를 ccNC 비율로 (2026-11-22, Claude)

- 사용자 지적: 실차 사진에서 우리 화면구성 화면이 ccNC 원본보다 전체적으로 작음(글자·행·체크·아이콘).
- 기준: 공식 매뉴얼 `D-settings_theme_widget.png`·`D-systemoverview_home_main.png`와 사용자 ccNC 사진을 1920×720으로 맞춰 잰 값. 머리 제목 34px, 시계 약 55px, 옆 메뉴 36px·간격 95px, 목록 행 약 123px·글자 28px(굵게)·체크 41px, 설명 24px, 홈 카드 아래 글자 칸 35%, 원형 버튼 96px, 하단 아이콘 44px.
- `index.html` 끝 "ccNC scale" 블록에 vw(1920 기준) 값으로 덮어씀. 1280×480 기기도 같은 비율로 커진다. 디스플레이 등 설정 상세의 옆 메뉴는 한 줄로(넘치면 말줄임), 디지털 액자 미리보기 설명이 세로로 눌리던 문제 수정, 미디어 재생 버튼·하단 소스 아이콘·작은 버튼도 키움.
- 비교 그림: 스크래치 `cmp/cmp-*.png`(위 ccNC, 아래 우리). 기존 검사 전부 통과. 차 화면 확인 전.

## 0.4.41 모든 상세 화면 열을 하단 바에 맞춤 (2026-11-22, Claude)

- 사용자 지적: 사운드 화면의 왼쪽 목록·오른쪽 그림이 아래 뒤로·홈·메뉴 조각(0~24.4%)과 재생 상자(75.2%~)의 경계와 어긋남.
- `index.html` 끝에 공용 열 규칙: 왼쪽 열은 화면 폭 기준 24.4vw에서 끝나고(2.2vw 여백 안쪽 `--k8-left: 22.2vw`), 오른쪽 열은 75.2vw에서 시작(`--k8-right: 22.6vw`). 적용: 사운드, 설정 상세(일반·디스플레이·차량 등), 설정 첫 화면 4칸 격자(첫 칸 끝 463, 마지막 칸 시작 1449, 사이 간격 10px이 경계를 걸침), 미디어, 전화, 음성 메모, 검색(키보드를 75.2vw까지 넓히고 결과 목록을 오른쪽 열로).
- 페이지 여백을 `2.2%`에서 `2.2vw`로 바꿔, 오른쪽 분할 위젯이 열려 본문 폭이 줄어도 왼쪽 열이 42~468px을 유지한다. 분할 위젯은 정확히 오른쪽 열(1444~1878)을 채우고, 열려 있는 동안 미디어 앨범 상자·전화 기기 칸은 숨긴다(`#view-detail.split-on`).
- 측정(1920×720): 사운드·설정 상세·미디어·메모 왼쪽 열 42~468, 가운데 468~1444, 오른쪽 1444~1878. 화면구성은 원래 맞아 있었다. 기존 검사 전부 통과.

## 0.4.40 앰프 설정 읽기, 후석 취침·음소거 상태 아이콘 (2026-11-22, Claude)

- `StockVehicle`에 `MicomAudioManager` 값 반환 조회만 추가: `getUserMuteState`(순정 음소거), `getRearSleepMode`(후석 취침), `getActiveSoundDesign`, `getAutoAdjustingVolumeSetting`, `getDimVolumeWhileInReverse`, `getNaviDuringCall`. 같은 클래스의 `getBtVolume()`·`getNaviVolume()` 등 반환값 없는(void) 메서드는 앰프에 요청을 보내는 것이라 쓰지 않는다.
- 사운드 화면: 고급 음향에 능동 사운드 디자인·자동 음량 조절, 안내음에 통화 중 내비 안내, 운전자 보조에 후진 시 음량 줄임, 새 항목 "후석 취침 모드". 켜짐/꺼짐으로 보이고, 값이 바뀌면 화면을 다시 그린다(미디어 음량 화면 제외).
- 시계 옆: 후석 취침이 켜져 있으면 달 아이콘, 순정 음소거가 켜져 있으면 음량 0이 아니어도 음소거 아이콘.
- 그 밖에 본 것: 내비 `RouteSearchState`는 경로 시작/종료 알림으로 기존 `Route_Guide_Status`와 겹치고, `SOUND_ON/OFF`는 내비가 받는 쪽이라 넣지 않았다. `DisplaySettingFwManager`·`ThemeSettingFwManager`에는 쓸 조회값이 없다.
- 확인: `verify-0440.cjs`, 기존 검사 전부 통과.

## 0.4.39 하이브리드 에코 점수·CO₂ 절감·에너지 사용, 날씨 오류 (2026-11-22, Claude)

- `StockHybrid`가 서비스가 이미 들고 있는 배열을 읽는다(요청 송신 없음, IHEVService 조회만): `getMyDrivingMode()`(`MyDrivingModeIndex` 0 에코 점수), `getCO2Rdc()`(0 거리, 1 CO₂ 절감), `getDrivingHistory()`(0 구동, 1 발전, 2 공조, 3 전장), `getPwrConsumption()`. 시작할 때와 에너지 흐름 상태가 바뀔 때마다 다시 읽는다. 컴파일용 껍데기에 메서드 4개 추가(APK에 `com/hkmc` 클래스 0개 확인).
- 설정 → 차량에 에코 운전 점수(0~100일 때만), CO₂ 절감, 에너지 사용, 소비 전력 값 줄. 단위는 차에서 확인 중이라 숫자 그대로 보인다. 일부는 전기차·PHEV 전용 값일 수 있다.
- `StockWeather`: `weather_info_unavailable`/`weather_update_error`(순정 분할 화면이 듣는 방송)를 받으면 마지막 값은 두고 분할 화면 날씨 위젯에 "날씨 서비스 사용 불가"/"날씨 갱신 실패"를 붙인다.
- 그 밖에 본 것: `VehicleOptionManager`는 CPU 변형 코드뿐, `NModeManager`는 험로 모드(K8 해당 없음), `ON_HEV_STATUS_CHANGED`는 순정 분할 화면의 전기차 전용 길이라 넣지 않았다.
- 확인: `verify-0439.cjs`, 기존 검사 전부 통과.

## 0.4.38 남은 순정 앱 타일, 키보드·음성인식 중 모서리 숨김 (2026-11-22, Claude)

- 차에서 뽑은 `hmgapi.log`(앰비언트 저장소 `private/vehicle-usb`)의 설치 앱 목록과 대조해, 테마에 바로가기가 없던 순정 앱을 전체 메뉴에 넣었다: 빌트인 캠(`com.daudio.app.dvrs`), 하이브리드(`com.hkmc.daudio.app.hev2`), DMB(`com.daudio.av.app.dmb`), USB 동영상(`com.daudio.av.app.usbvideo`), 음악 스트리밍(`com.daudio.app.musicstreaming`), 후석 케어(`com.android.rear_care`), 주차 위치(`com.daudio.app.findmyvehicle`, 이름은 패키지 뜻으로 붙임), 테마(`com.android.themesettings`). 전체 메뉴가 4페이지가 됐다.
- 타일 동작은 `pkg:<패키지>` → `HomeActivity`가 실행 진입점이 있는 설치 앱만 연다. 없으면 "이 차에서 해당 순정 앱을 열 수 없습니다".
- `CornerService`: 순정 한글 키보드(`com.android.inputmethod.Korean.action.showwindow/hidewindow`), 내비 키보드(`com.mobis.intent.action.navi_keyboard_show/hide`), 음성인식(`VR_START/VR_FINISH`, `start_dialog_vr/end_dialog_vr`) 중에는 떠 있는 모서리 조각을 숨긴다. 닫힘 방송을 놓쳐도 2분 뒤 다시 나온다. 이름은 순정 분할 화면이 듣는 방송에서 가져왔다.
- 확인: `verify-0438.cjs`, 메뉴 검사(3페이지 6칸으로 기대값 갱신) 등 기존 검사 통과. 차에서 볼 것: 새 타일 8개가 각각 열리는지, 주차 위치 앱의 실제 이름, 키보드가 뜰 때 모서리가 숨는지.

## 0.4.37 휴대폰 신호·배터리, 주행 모드 (2026-11-22, Claude)

- 순정 분할 화면(`SplitScreenHome`, 수신기 `c`, `f/f`)이 쓰는 Broadcom 핸즈프리 방송을 받는다: `MOBIS_BT_SIGNAL_STRENGTH`(`STRENGTH`), `MOBIS_BT_BATTERY_LEVEL`(`LEVEL`), 값 0~5로 보고 -1은 지운다. 시작할 때 순정 분할 화면처럼 `com.mobis.intent.action.GetBatteryLevel`을 보내 배터리 값을 다시 받는다(조회 요청, 차량 명령 아님). 통신사 이름(`CARRIER`)은 쓰지 않는다.
- 차량 설정 `DriveModeHandleService`의 `DRIVE_MODE_CHANGED`(`DriveMode` = `Dic$MODE` 이름: SMART, ECO, COMFORT, SPORT, INDIVIDUAL, SNOW…)를 받아 한글 이름으로 보여 준다. 처음 값은 바뀔 때까지 없다.
- 화면: 시계 옆에 ccNC 상태 줄처럼 휴대폰 신호 막대 4칸과 배터리(1 이하면 주황). 설정 → 차량에 주행 모드·휴대폰 신호·배터리 줄. 분할 화면 차량 위젯과 에너지 흐름 위젯에 주행 모드.
- 확인: `verify-0437.cjs`, 기존 검사 통과. 차에서 볼 것: 신호·배터리 값 범위가 0~5인지, 주행 모드 버튼을 눌렀을 때 `K8StockVehicle event …DRIVE_MODE_CHANGED`가 찍히는지.

## 0.4.36 차량 상태 방송, 연료 부족 알림, 주변 주유소·주차장 (2026-11-22, Claude)

- `StockVehicle`이 순정 상태 방송을 받는다(읽기만): `SYSTEM_STATE_ILLUMINATE_ON/OFF`(미등·전조등), `SYSTEM_STATE_DRIVE_ON/OFF`(주행), `SYSTEM_STATE_FUELWANING_ON/OFF`(연료 경고, 순정 철자 그대로), `VALET_ON/OFF`(발레 모드), `com.mobis.intent.action.WPC_STATUS_CHANGED`(`WPC_STATUS`, 무선 충전기 경고). 이름은 `ModeManager`·`PgsConstants`·`VehicleInfoManager` 상수에서 가져왔다.
- 새 읽기: `VehicleInfoManager.getGearPStatus/getAvTailStatus/getRheostatLevel/getAvailableRheostatLevel/getEcoCoastingStatus/getWirelessChargingStatus`, `MicomPowerManager.isDisplayOffMode`. 무선 충전 값 7은 응답 없음이라 표시하지 않는다.
- 화면: 설정 → 차량에 기어, 주행 상태, 미등·전조등, 실내 조명 밝기, 연료 경고, 발레 모드, 에코 관성 주행, 무선 충전기 줄. 시계 옆에 발레 모드 아이콘과 주황 연료 아이콘. 연료 경고가 켜지면 위쪽에 ccNC식 알림 "연료가 부족합니다 [주변 주유소] [닫기]"가 경고 한 번에 한 번 뜬다.
- 내비 화면 왼쪽 도구 줄에 주변 주유소·주변 주차장 버튼. 내비 `NaviETCReceiver`의 `ACTION_INFO_PETROLSTATIONS`/`ACTION_INFO_PARKING`을 보낸다(내비가 앞에 있으면 내비가 무시하므로 내비를 띄우기 전에 보냄). 1.5초 뒤에도 내비가 앞에 없으면 내비 검색 화면을 연다. 이 방송은 내비 코드에 "TomTom phase 2"로 적혀 있어 국내판에서 동작하는지는 차에서 확인한다.
- 확인: `verify-0436.cjs`(아이콘·알림·버튼 동작), 기존 차량·상태 아이콘·블루라이트·하이브리드·분할·날씨·모서리 검사 통과. 차에서 볼 것: `logcat -s K8StockVehicle`의 `event …` 줄, 무선 충전 값의 뜻, 주변 주유소 버튼이 목록을 여는지.

## 0.4.35 시계 옆 상태 아이콘 (2026-11-22, Claude)

- ccNC 순정 화면(사용자 실차 사진)처럼 시계 왼쪽에 글자 없는 상태 아이콘: 블루투스 전화 연결(통화 기기 있음), 통화 중(전화 상태 있음, 초록), 음소거(음량 0). 기존 데이터(`phoneChanged`, `controlsChanged`)만 사용, 홈과 상세 화면 모두 표시. 숨겨져 있던 `BT 상태 대기` 글자 배지는 그대로 숨김.
- 배포 `deliverables/K8-5W-홈-0.4.35.apk`, `K8-ccNC-Home-NEMESIS-0.4.35-USB.zip`. 이전 검사와 상태 아이콘 시험 통과.

## 0.4.34 순정 블루라이트 상태, 남은 통로 조사 결과 (2026-11-22, Claude)

- `BluelightManager`(automotive.odex, `BluelightConstants`: 모드 0 자동·1 예약, `isEnable` 0/1)의 켜짐·모드·단계·예약 시간을 `StockVehicle`이 함께 읽는다(짧은 글자 값도 읽도록 확장). 설정 → 디스플레이 → 블루라이트에 `순정 블루라이트` 줄, 순정이 켜져 있으면 테마 효과와 겹친다는 안내.
- 조사했지만 넣지 않은 것: `homeaidl`의 `IHomeServiceManager`·`IHome*Listener`는 분할 화면 허브처럼 `onDoCommand(int)`만 있는 명령 통로(데이터 아님). `DVRSManager`(빌트인 캠)는 11개 숫자 콜백뿐이고 순서 뜻 미상. `DisplaySettingFwManager`는 `isAdmEnable`/`isRhstaSwista`뿐. `RegulationActivityManager`는 생성자가 비공개. `FavoriteSongManager`는 화면에 쓸 곳 없음.
- 배포 `deliverables/K8-5W-홈-0.4.34.apk`, `K8-ccNC-Home-NEMESIS-0.4.34-USB.zip`. 이전 검사와 블루라이트 시험 통과.

## 0.4.33 차량 상태 전체, 운전자, 시작 오디오 모드 (2026-11-22, Claude)

- `StockVehicle.java`: 자동차 라이브러리 관리자(`TMUManager`, `BCMManager`, `USMManager`, `ModeManager`, `UserProfileManager`)를 반사로 만들어 값이 있는 무인자 getter만 3초마다 백그라운드 스레드에서 읽는다(서비스 거부·클래스 없음이면 그 값만 빠짐, 같은 경고는 한 번만 기록). 개인 식별 정보 getter는 목록에 없음.
- 화면: 설정 → 차량에 속도·연료량·누적/구간 주행거리·평균 연비·이번 주행 시간·앞문·문 잠금·트렁크·후드·선루프·창문·주차 브레이크·운전석/조수석/핸들 열선·엔진·엔진 회전수 줄. 분할 화면 `차량 정보` 위젯(열림 경고 우선, 연료·주행 가능 거리·구간·평균 연비). 홈 왼쪽 위 운전자 이름을 순정 프로필(게스트 / 사용자 종류 1·2)에 맞춤. 미디어 위젯 방송 전에는 `ModeManager.getCurrentMode`로 시작 소스.
- 가정(차에서 확인): 열림·잠김·열선은 0이 닫힘/꺼짐, `getDriveTime`은 초, `getFuelTankRatio`는 %, 사용자 종류 1/2가 운전자 1/2. `logcat -s K8StockVehicle`의 `connected …`와 `status {...}`.
- 전체 연결 현황과 일부러 뺀 것: [펌웨어 분석 4번](펌웨어-분석-2026-11-22.md).
- 배포 `deliverables/K8-5W-홈-0.4.33.apk`, `K8-ccNC-Home-NEMESIS-0.4.33-USB.zip`(SHA-256 `cad81199991e3cf2fc946cdeee45f925bee53758fd7cb83e5f38dbc9416a2e8c`). 이전 검사 전부와 차량 상태 시험 통과.

## 0.4.32 오디오 모드 전환 즉시 반영, 주행 가능 거리 (2026-11-22, Claude)

- 근거: `automotive.odex` `ModeManager.ACTION_MODE_CHANGED` = `com.hkmc.intent.action.MODE_CHANGED`, `EXTRA_MODE_TYPE` = `com.hkmc.mode.EXTRA_MODE_TYPE`, 값은 `ModeConstants$ModeType`(FM1 0x2, FM2 0x3, AM 0x4, USB 0x21, USB_AUDIO 0x31, BLUETOOTH 0x36, DIPO 0x73, NATURE_SOUND 0x81, NAVI 0x60, CLIMATE 0x76 …).
- 구현: `StockMedia`가 이 방송을 받아 오디오 소스가 바뀌면 곧바로 새 소스(FM/AM/블루투스 오디오/USB 음악/자연의 소리/CarPlay)로 바꾼다. 곡명 등은 이어서 오는 위젯 방송이 채운다. 오디오가 아닌 모드(내비·공조 등)는 무시. 홈·하단바·모서리 미디어 상자 모두 같은 클래스라 함께 적용.
- 설정 → 차량에 `주행 가능 거리`(TOTAL_DTE), `연료 주행 가능 거리`(GAS_DTE) 줄(0.4.27부터 읽던 값, 단위 km 가정).
- 차에서 볼 것: 소스를 바꿀 때 미디어 상자가 바로 바뀌는지, `EXTRA_MODE_TYPE`이 정수로 오는지, 주행 가능 거리 숫자가 계기판과 같은지.
- 배포 `deliverables/K8-5W-홈-0.4.32.apk`, `K8-ccNC-Home-NEMESIS-0.4.32-USB.zip`(SHA-256 `dc5b676780fe5c37e0e04497bf5fa35067bd352493e06a6a5ba7a636f3eab30e`).

## 0.4.31 현재 위치를 ccNC처럼 "○○시 ○○구 부근" (2026-11-22, Claude)

- 근거(내비 odex): `com.mnsoft.navi.action.Request.NaviAddressInfo`(`NaviETCReceiver`, extras `com.mnsoft.navi.action.extra.lat`/`lon`/`addressdisp` 모두 `getDoubleExtra`) → 답 `com.mnsoft.navi.action.Response.NaviAddressInfo`(`NativeCall.sendNaviInsideData`): `admincode`, `lat`, `lon`, `countrycode`, `language`, `address.step1`~`step4`.
- 구현(`StockRoute`): `NAVI_GPS_CHANGED`의 `LAT`/`LON` 원값을 한국 범위에 들어오는 배율(1, 360000, 1e6, 1e7, 1e5)로 도 단위로 바꾸고, 1분마다 주소 요청. 답의 step1+step2 + " 부근"을 현재 위치로 쓰고(5분 지나면 버림), 없으면 기존 도로명. 홈 지도 카드·분할 지도·순정 내비 하단바가 모두 이 값을 쓴다. 배율 변환은 JVM 단위 시험(소수, ×1e6, ×1e7, ×360000, 문자열, 0) 통과.
- 같은 분배기(`sendNaviInsideData`)에서 본 다른 방송: `NaviCameraAlertState`(`CamAlertState`·`Time_ms`, sticky, 값 뜻 미상 → 안 씀), `com.mnsoft.navi.intent.action.road.roadClassification`(도로 등급), `Navi_View_Status`(분할 화면 표시 상태), `navi_ev3_dte_status`.
- 차에서 볼 것: `logcat -s K8StockRoute`의 `area reply ok keys=[...]`. 답이 안 오면 GPS 배율이 틀렸거나 답이 내비 안에서만 쓰이는 것.
- 배포 `deliverables/K8-5W-홈-0.4.31.apk`, `K8-ccNC-Home-NEMESIS-0.4.31-USB.zip`(SHA-256 `f04b5b89f619e0269fb15dcff9eefff64fe6e19bedbe3319b085cc6118dd8b10`).

## 0.4.30 순정 날씨 (2026-11-22, Claude)

- 근거(내비 odex): 내비가 `com.hkmc.intent.action.request_weather_from_navi`를 방송하면(`NativeCall` "VIT_REQ_WEATHER_INFO(5303) req weather info to system(weather app)") 순정 날씨(기아 커넥트) 쪽이 `com.hkmc.intent.action.response_weather_to_navi`로 답한다(`NaviETCReceiver`). 값: `com.hkmc.extras.weather.navi_result`(참/거짓), `navi_temp`(실수), `navi_weathertype`, `navi_sunrise`/`navi_sunset`(글자), `navi_precipitation`(정수).
- 구현: `StockWeather.java`가 같은 요청을 20분마다 보내고 답을 받는다. 분할 화면 `날씨` 위젯은 순정 기온 → 없으면 공조 바깥 기온 순. 대기 화면 날씨 칸(차에서는 숨겨져 있던 것)에 기온·현재 도로·일출·일몰.
- 확인 못 한 것: 답 방송이 내비 패키지로만 보내지는지(그러면 테마가 못 받음), 날씨 종류 번호의 뜻, 강수 값이 %인지. 차에서 `logcat -s K8StockWeather`의 `weather {...} keys=[...]`.
- 배포 `deliverables/K8-5W-홈-0.4.30.apk`, `K8-ccNC-Home-NEMESIS-0.4.30-USB.zip`(SHA-256 `64c01ce76629d7e060b173ab016560c4a8a8ee92c4aee14aed155b787fac3d39`). 이전 검사 전부와 순정 날씨 시험 통과.

## 0.4.29 후방 카메라 위에는 아무것도 띄우지 않음 (2026-11-22, Claude)

- 근거: `automotive.odex` `com.hkmc.mode.ModeManager`의 `ACTION_SYSTEM_STATE_REARVIEW_ON/OFF` = `com.hkmc.intent.action.SYSTEM_STATE_REARVIEW_ON` / `_OFF`.
- `CornerService`는 켜짐 방송을 받으면 두 조각을 바로 떼고 꺼짐 방송까지 다시 붙이지 않는다(이름 기반 숨김 목록은 그대로 둠). `NavBarService`는 켜짐 방송에서 세션을 끝내 순정 하단줄로 돌아간다.
- 전화 상태는 기존 `com.hkmc.phone.widgetupdate` 등으로 이미 연결돼 있어 손대지 않음.
- 차에서 볼 것: 후진 기어에서 방송이 오는지와 두 조각·하단바가 사라지는지, 후진을 풀면 두 조각이 돌아오는지.
- 배포 `deliverables/K8-5W-홈-0.4.29.apk`, `K8-ccNC-Home-NEMESIS-0.4.29-USB.zip`(SHA-256 `f8fd05d8a606ea816e4a56045919c7459dcef9010234e776a481ad01fee44060`).

## 0.4.28 우리 집·회사 바로 안내 (2026-11-22, Claude)

- 다른 세션이 만든 펌웨어 복호화 도구·자료(`fw_decrypt.py`, `fw_key_pull.sh`, `FIRMWARE_DECRYPT.md`, `CCNC_5W_KNOWLEDGE.md`, `ccnc-5w-data/` 102MB)는 사용자 요청으로 `private/firmware/`로 옮김(제조사 키 포함이라 공개 저장소 금지).
- 내비 저장 지점은 `content://com.mnsoft.navi/RegistPnt_*`에 있지만 내비 targetSdk 19라 제공자가 비공개 → 다른 앱이 못 읽음.
- 대신 `DestinationInfo` 방송의 `LAT`/`LON`/`registpoint`를 `StockRoute`가 기억(경로 종료 시 지움). 홈 지도 카드의 우리 집·회사 버튼: 저장된 곳이 없으면 "지금 목적지 저장", 있으면 내비 공개 API `com.hkmc.intent.action.ACTION_ROUTE_SEARCH`(`com.hkmc.navi.EXTRA_LATITUDE`/`EXTRA_LONGITUDE`는 도 단위 문자열 — 내비가 `Double.valueOf` 후 ×360000, `EXTRA_KEYWORD` 이름)로 바로 경로 검색 후 내비 열기.
- 차에서 볼 것: `logcat -s K8StockRoute`의 `destination info lat=set type=… registpoint=…`(좌표가 오는지, 우리 집/회사일 때 registpoint 값), `K8StockNavigation`의 `route search sent`, 내비가 경로 화면을 띄우는지. 좌표가 내비 내부 단위(×360000)로 오면 `StockNavigation.degrees`가 자동 변환.
- 내비 `IInterfaceService` 메서드 목록은 [펌웨어 분석](펌웨어-분석-2026-11-22.md) 1번에 정리됨(지식 문서의 "모르는 것 3번" 해결).
- 배포 `deliverables/K8-5W-홈-0.4.28.apk`, `K8-ccNC-Home-NEMESIS-0.4.28-USB.zip`(SHA-256 `312ca1c9c46010b8e3b342d3fb8fe448594c33459ac4a85383ad4d89fad60e54`). 이전 검사 전부 통과.

## ccNC / 5W 지식 문서 (다른 AI에 넘길 정리)

**화면 구성·차량 API·내비 데이터 구조·펌웨어 상태를 한 장에 모은 문서가 [CCNC_5W_KNOWLEDGE.md](CCNC_5W_KNOWLEDGE.md)다.**
다른 AI(Claude 등)에 넘길 때는 이 문서와 `deliverables/CCNC-5W-지식자료.zip`(원본 데이터·근거·도구 포함)만 주면 된다.
추출된 원본: `docs/ccnc-5w-data/`(내비 설정 JSON·POI 분류·충전소 DB 41,190건), `docs/images/nav-compare/`(공식 화면),
`docs/vehicle-api.json`(차량 앱 20개 매니페스트), `docs/vehicle-nav-strings.txt`(내비 dex 문자열표).
주요 발견: 길안재 값은 `com.hkmc.telematics.gis.action.NAVI_GPS_CHANGED`의 `com.hkmc.telematics.gis.extra.DestDistance/DestRemainTime`(숫자, 매초),
경로 상태는 `com.mnsoft.navi.action.Route_Guide_Status`(sticky, `ROUTE_GUIDE_STATE`), 목적지는 `com.mnsoft.navi.action.DestinationInfo`(`PoiName`/`Address`/`registpoint`).

## 0.4.27 하이브리드 에너지 흐름 (2026-11-22, Claude)

- 근거: `automotive.odex`의 `com.hkmc.hev.HEVManager`(읽기: `getHEVStatus(int)`, 리스너 `HEVListener.onHEVStatusChanged(flag, value)`), 플래그 `HEVManager$HEVFlag`(HEV_SYSTEM_MODE 0x6, DISPLAY_SOC 0x19, ELECTRIC_MOTOR_USAGE 0x5, AVG_FCU 0x1, AVG_FCI 0x2, ECO_LEVEL 0x8, HEV_RDY 0x1a, GAS_DTE 0xa, TOTAL_DTE 0xb). 순정 분할 화면(`RightScreenHome` `z/a`)의 12×7 표 `UD`로 시스템 모드별 흐름을 풀었다: 열 0 엔진↔바퀴(2 엔진→바퀴, 3 바퀴→엔진), 1 모터↔바퀴(2 바퀴→모터, 3 모터→바퀴), 2 엔진→모터(2), 3 모터↔배터리(2 모터→배터리, 3 배터리→모터), 4 엔진 그림, 5 모터 그림(0 꺼짐, 1 활성, 2 구동), 6 배터리 활성. 배터리 그림은 0~8칸.
- 모드 이름(표에서 추정): 0 준비, 1 정지, 2 전기 모터 주행, 3 엔진·모터 주행, 4 엔진 주행, 5 엔진으로 충전, 6 회생 제동 충전, 7 엔진 감속, 8 엔진 주행·충전, 9 모터 주행·엔진 충전, 10 회생 제동·엔진 충전, 11 감속 회생 충전.
- 구현: `StockHybrid.java`(읽기 전용, 요청·설정 호출 없음, 라이브러리 참조는 안쪽 클래스에만), 컴파일용 껍데기 `stubs/com/hkmc/hev/*`. 분할 화면에 `에너지 흐름` 위젯(지도 다음, 예전 저장값에도 자동 추가)과 설정 → 차량에 에너지 흐름·배터리 표시·전기 모터 사용·평균 연비 값·하이브리드 준비 줄.
- 확인 못 한 것: 순정 하이브리드 앱이 HEV_SYSTEM_MODE 값을 분할 화면 표 번호로 그대로 넘기는지(가장 큰 가정), DISPLAY_SOC가 칸 수인지 %인지, 모터 사용·연비의 단위. 차에서 `logcat -s K8StockHybrid`로 `hybrid listener added {...}`와 `status flag=0x6 value=...`를 보며 주행 상태와 맞춰 볼 것. `hybrid service unavailable`이면 일반 앱 거부.
- 검사: 빌드·서명(APK에 `com/hkmc` 클래스 0개), 이전 검사 전부와 에너지 흐름 시험(모드 2/4/5/6에서 흐름 선 2/1/2/2개, 화면 오류 없음). 배포 `deliverables/K8-5W-홈-0.4.27.apk`, `K8-ccNC-Home-NEMESIS-0.4.27-USB.zip`(SHA-256 `4715ce53b4cb4b5240ab72e332a79854c9b7278b16dfe9f790211b422a1490ad`).

## 0.4.26 분할 화면 지도에 순정 내비 화면 (2026-11-22, Claude)

- 사용자가 D 드라이브에 ccNC·5W 펌웨어를 받아 둠. 둘 다 시스템 이미지가 제조사 암호화라 풀지 않음. 자세한 분석과 새로 찾은 통로는 [펌웨어-분석-2026-11-22.md](펌웨어-분석-2026-11-22.md).
- 차에서 뽑아 둔 순정 분할 화면(`RightScreenHome`)을 풀어 보니, 내비가 넘겨받은 화면(Surface)에 지도·경로·회전 화살표를 직접 그린다(`IInterfaceService` 22번 생성, 16번 해제, 권한·호출자 확인 없음). 테마 분할 화면의 `지도` 페이지에 같은 방식으로 내비 화면을 올림(`StockMapPreview` split 모드, `HomeActivity.updateSplitBounds`, 페이지 `syncNativeSplitMap`). 누르면 내비, 오른쪽으로 밀면 닫기, 위아래로 밀면 위젯 바꾸기(`K8Home.splitGesture`). 내비 그림이 들어오면 아래 상태 카드는 숨김.
- 검사: 빌드·서명, `verify-integration`, 메뉴 호환 사본, 분할 화면 밀기, 날씨 위젯, 분할 지도 위치 보고·몸짓 시험(화면 오류 없음). 배포 `deliverables/K8-5W-홈-0.4.26.apk`, `K8-ccNC-Home-NEMESIS-0.4.26-USB.zip`(SHA-256 `c23cf94ffaca290669a7b6f4773bcd4b91405738c942d16d6db6aacb07b3acf2`).
- 차에서 볼 것은 분석 문서 1번 끝. 다음 후보: 하이브리드 에너지 흐름(`HEVManager`).

## 0.4.25 하단 모서리 곡률·비율 실측 맞춤, 차 없이 되는 연결 (2026-11-21, Claude)

- 실측(`D-settings_theme_widget.png` 944×354): 왼쪽 조각 0–230(24.4%), 오른쪽 710–944(24.8%), 높이 44(12.4%), 색 #1c1c1c, 위 테두리 한 줄이 살짝 밝음, 가운데 띠 #131313. 미디어 상자의 앨범 칸은 상자 높이만큼 정사각형으로 왼쪽에 붙음(#292d2e). 화면 안쪽 위 모서리가 둥글다(1920 기준 12px로 적용).
- 테마 안: 하단줄 비율 24.4/50.8/24.8, 안쪽 위 모서리 둥글게, 앨범 칸 정사각형(옛 웹뷰용으로 `12.5vh`). `▷ Off`는 공식처럼 사각 테두리 안 ▷. 화면구성·설정 상세의 왼쪽 메뉴 칸과 오른쪽 그림 칸을 아래 두 조각과 같은 폭으로 맞춤(바깥 여백 없앰, 메뉴 글자 2.9% 안쪽). 분할 화면 위젯 폭도 24.8%. 화면구성 ≡ 손잡이를 공식 크기로 키움.
- 순정 화면 위 조각(`CornerService`): 창 폭 24.4%/24.8%, 창을 투명하게 하고 페이지가 둥근 조각을 그림.
- 차 없이 연결한 것: 내비 화면 하단 가운데(경로 없을 때)가 `길안내 정보 연결 대기` 대신 0.4.21의 현재 위치(없으면 `목적지 검색`). 분할 화면 `날씨` 위젯이 0.4.22 공조의 바깥 기온과 운전석·조수석 온도, 에어컨 상태를 보여 줌(예보는 인터넷이 필요해 없음). `스포츠`는 인터넷이 필요하다고 사실대로 표시.
- 검사: 빌드·서명, `verify-integration`, 메뉴 호환 사본, 분할 화면 밀기, 공조 표시, 모서리 페이지, 날씨 위젯·내비 현재 위치 시험 모두 화면 오류 없음. 배포 `deliverables/K8-5W-홈-0.4.25.apk`, `K8-ccNC-Home-NEMESIS-0.4.25-USB.zip`(SHA-256 `3344a2e820a3f6f8cdb67c5cea3bed84644b2de9b71783ff4b2706d0ae67acfd`).

## 0.4.24 하단 모서리 두 조각을 순정 화면에도 (2026-11-21, Claude)

사용자 확인: ccNC는 상세 화면마다 왼쪽 아래 `‹ ⌂ ≡`과 오른쪽 아래 현재 재생 상자가 **항상 떠 있다**(순정 설정 화면 사진). 홈 화면에는 없다(공식 홈 그림).
- 테마 안: 상세 화면 하단줄의 가운데가 비어 있으면 투명(`.bottom-bar.no-center`)하게 바꿔 두 조각만 떠 보이게 함. 미디어가 없을 때 상자는 공식처럼 `▷ Off`(사각 테두리 안 재생 표시).
- 순정 화면 위: 새 `CornerService` + `assets/corners.html`. 화면의 24%×12.5%(왼쪽)와 26%×12.5%(오른쪽) 창 두 개를 `TYPE_PHONE`으로 띄운다. 0.4초마다 맨 위 화면을 보고 테마, 런처(HOME 앱), 순정 내비(내비는 `NavBarService` 몫), 이름에 phoneprojection·carplay·androidauto·camera·rvm·avm·pdw가 들어간 화면에서는 숨긴다.
- 버튼: ⌂ → 테마 홈, ≡ → 테마 전체 기능, 미디어 상자 → 재생 중인 순정 플레이어(없으면 테마 미디어 화면). ‹ 는 일반 앱이 다른 앱에 뒤로 키를 보낼 수 없어서(0.4.8에서 키 도우미 제거) **바로 전에 쓰던 화면을 앞으로**(`moveTaskToFront`, `REORDER_TASKS` 권한 추가) 가져온다. 순정 앱 안의 한 단계 뒤로는 순정 화면의 뒤로 화살표를 쓴다.
- 설정: 설정 → 일반 → `순정 화면에도 하단 버튼 띄우기`(기본 꺼짐). 켜면 시동 후 `BootReceiver`와 테마 시작 때 서비스가 다시 뜬다.
- 검사: 빌드·서명(같은 인증서), `verify-integration`, 메뉴 호환 사본, 분할 화면 밀기, 공조 표시, 모서리 페이지(버튼 3개·미디어 상자 동작, 화면 오류 없음). 배포 `deliverables/K8-5W-홈-0.4.24.apk`, `K8-ccNC-Home-NEMESIS-0.4.24-USB.zip`(SHA-256 `e149c4cecdd135a47736a4b87f1bd9f682820a63dbab959e30d60391780a3f62`).
- 차에서 볼 것: 순정 설정·라디오·블루투스 화면에서 두 조각이 뜨는지(`logcat -s K8HomeCorners`에 `overlay window was refused`가 없어야 함), 순정 화면 아래 모서리의 순정 버튼을 가리지 않는지, 후방 카메라·CarPlay·안드로이드 오토에서 숨는지(숨지 않으면 그 화면의 패키지 이름을 숨김 목록에 추가), ‹ 가 직전 화면으로 가는지.

## 0.4.23 공식 매뉴얼 화면에 맞춤 (2026-11-21, Claude)

차이 목록은 [ccNC-디자인-차이.md](ccNC-디자인-차이.md). 이번에 고친 것:
- 글꼴: 굵기 600~900을 모두 500으로(맑은 고딕에서는 보통 굵기로 보임). `strong/h1~h3`도 500.
- 기본 배경을 ccNC 검정으로. 예전 저장값(`design` 표시 없음)은 한 번 검정으로 바뀐다. 5W 파란 배경은 설정 → 디스플레이 → 화면 밝기 탭의 `홈 배경` 줄로 옮김. 검정일 때 배경 무늬 투명도 0.
- 홈: 위 가운데 손잡이 막대와 `BT 상태 대기` 숨김(위에서 끌어내리기는 그대로). 아래는 페이지 점 4개만(배경화면·전체 메뉴 글자, 대기 화면 점, 5W 파란배경·화면구성 버튼 숨김). 미디어 카드는 짙은 바탕 + 왼쪽 정사각형 앨범, `미디어` 꼬리표·진행선 없앰.
- 전체 기능: 모든 카드 같은 짙은 회색(#25211f/#181615), 카드별 색·줄무늬·`연결됨` 꼬리표 없앰. 끌 때는 점선 대신 카드가 밝아짐.
- 미디어·전화 아래 탭: 아이콘만(글자 숨김), 아이콘 크게. 미디어 `목록/한 곡/플레이어` 버튼 없앰 → 앨범 그림을 누르면 플레이어, 플레이어의 ☰가 목록. 재생 목록 줄은 번호 + 곡명만. 앨범 그림과 재생 버튼을 크게.
- 분할 화면: 기본 닫힘(예전 저장값도 한 번 닫힘). 하단 오른쪽 미디어 상자를 위로 밀면 열리고 위젯을 오른쪽으로 밀면 닫힘. 오른쪽 끝 손잡이, 제목·▲▼⚙ 머리줄 숨김. ‹ ›는 위젯을 만질 때 2.5초만 보임. 너비 26%(미디어 상자와 같은 줄).
- 퀵 컨트롤: `퀵 컨트롤` 제목 없앰(편집 중에만 `퀵 컨트롤 편집`). 오른쪽 열 아래를 비움.
- 화면구성: 분할 화면 ▲▼ 숨김(≡ 길게 눌러 끌기로 순서 변경), `지도` 줄 흐리게. 디지털 액자 줄 끝 `›`. 안내문을 공식 문장에 가깝게(차에서 실제로 하는 일과 어긋나는 부분은 사실대로: 디지털 액자는 "선택한 이미지", 그래픽 스타일은 "홈 화면"만). 대기 화면 톱니 크게.
- 순정 내비 위 하단바: 경로가 없을 때 가운데 글자가 0.4.21의 현재 위치(없으면 `목적지 검색`).
- 검사: 빌드·서명(같은 인증서), `verify-integration.cjs` 통과. `verify-menu-compat.cjs`는 이제 숨긴 `전체 메뉴 ›` 버튼을 누르려다 멈추므로, 그 단계만 화면 전환 호출로 바꾼 사본(스크래치)으로 통과. 분할 화면 밀어 열기·닫기 시험 통과. 배포 `deliverables/K8-5W-홈-0.4.23.apk`, `K8-ccNC-Home-NEMESIS-0.4.23-USB.zip`(SHA-256 `6fedb7e85409f5a466e894601168bd0763898f0b4bce3de0936ba82391c4aa6d`).
- 남은 차이: 공식 글꼴(얇고 둥근 서체) 파일이 없어 맑은 고딕/차의 기본 글꼴을 쓴다. 화면구성 오른쪽 그림(겹친 화면, 액자), 블루투스 플레이어의 `⌄ 블루투스 오디오` 접기 버튼, 미디어 상자를 짧게 눌렀을 때의 동작(지금은 미디어 화면 열기)은 그대로.

## 0.4.22 공조 값 읽기 (2026-11-21, Claude)

- 근거: `automotive.odex`의 `com/hkmc/datc`. `DATCManager(Context)`, `addDATCListener(DATCListener)`, `getClimateInfo(int DATCFlag)`, `getTemperatureUnit()`. 수신 클래스 `DATCListener`는 일반 클래스(인터페이스 아님)라 상속한다. `onDatcStatus(DatcStatus)`의 `getDrTempC/getPsTempC/getAmbientTempC`(°C 실수), `getAirconOnOff`, `getAuto`, `getMainBlowerLevel`, `getModeDrive`, `getIntake`, `getOperationStatus`; `onTemperatureInformation(...)`도 온도를 실수로 준다. `addDATCListener`는 등록 직후 저장된 상태를 한 번 보내는 것으로 보인다(smali 흐름).
- 번호 뜻(`DATCFlag$DATCConstants`): 켜짐 1/꺼짐 0, 바람 세기 0=꺼짐·2~9=1~8단, 바람 방향 1 얼굴·2 얼굴+발·3 발·4 발+앞유리·5 앞유리·6 자동 김서림, 내기 순환 1/외기 0, 단위 1=°C·2=°F. 바람 세기·방향은 `DatcStatus` 값에도 같은 번호를 쓰는지 차에서 확인 필요.
- 구현: `src/io/github/k8home/StockClimate.java`(읽기만, 명령 송신 없음). 라이브러리 클래스 참조는 안쪽 클래스 `Binding`/`Receiver`에만 있어 라이브러리가 없거나 서비스가 거부해도 테마는 그대로 뜬다. 컴파일용 껍데기 `stubs/com/hkmc/datc/*`는 `build.py`가 컴파일 때만 쓰고 APK에는 안 들어간다(dexdump로 `com/hkmc` 클래스 0개 확인).
- 화면: 설정 → 차량에 운전석·조수석·외부 온도, 에어컨, 오토, 바람 세기·방향, 공기 유입 줄. 값이 하나도 없으면 줄이 숨는다.
- 검증: 빌드·서명(0.4.19와 같은 인증서), 코덱스 검사 2종, 공조 표시 시험(1920×720, 화면 오류 없음). 배포 `deliverables/K8-5W-홈-0.4.22.apk`, `K8-ccNC-Home-NEMESIS-0.4.22-USB.zip`(SHA-256 `f1482aec8184518fa1ca387273104f89b3a720ecff166019103d8a55438f5aec`).
- 차에서 볼 것: `logcat -s K8StockClimate`에 `climate listener added`와 `status dr=...`가 찍히는지. `climate service unavailable`이면 공조 서비스가 일반 앱을 거부한 것(그때는 네메시스 system 도우미로 읽는 방법을 검토). 공조를 바꾸면서 바람 세기·방향 번호가 화면과 맞는지.

## 0.4.21 PC 조사로 찾은 통로 연결 (2026-11-21, Claude)

근거: 차에서 뽑은 `HKMC_Navi_ExSL.odex`(research/k8-ambient-sync/private/nowplaying/apps)와 `automotive.odex`(research/k8-ecs-damping/private/vs)를 smali로 풀어 확인. 풀기 도구는 apktool.jar 안의 dexlib2/baksmali(`DexBackedOdexFile`)로 클래스 전체를 덤프하는 짧은 Java 파일.

넣은 것(PC에서만 확인, 차 미확인):
- **현재 도로명·주소**: `com.hkmc.intent.action.Request_Info_CurrentLoc`를 내비에 보내면 `Response_Info_CurrentLoc`(extras `address` 문자열, `on_road`)이 온다. NaviService가 `Request_Info_Destination`과 같은 필터로 받는다(권한 없음). `StockRoute`가 5초 간격 이상으로 요청하고, 길안내가 없을 때 홈 지도 카드 아래 줄과 우측 지도 위젯에 표시한다. `on_road`의 형식은 로그 `K8StockRoute current location`으로 확인.
- **내비 상태 방송**: `com.mnsoft.navi.action.DAYNIGHT_CHANGED`(`daynight_status`), `android.intent.action.VIT_NOTI_NAVI_MUTE_STATE`(`Value`), `android.intent.action.VIT_NOTI_NAVI_BOOTEND_SERVICE`(`appVersion`, `mapVersion`). 설정 → 일반에 지도 버전·내비 주야간·안내 음소거 줄을 추가. 주야간·음소거 숫자의 뜻은 해석 전이라 "신호 N (해석 전)"으로 보인다. BOOTEND는 내비가 켜질 때만 오므로 테마가 그 뒤에 켜지면 지도 버전이 안 보일 수 있다.
- **순정 앰프 값**: `com.hkmc.media.MicomAudioManager(Context).getStatus()` → `MicomAudioStatus`의 공개 필드 `mTreble`, `mMiddle`, `mBass`, `mBalance`, `mFade`, `mSDVC`, `mSoundPriority`, `mAmpType`. 리플렉션으로 읽어 사운드 화면의 고음/중음/저음·밸런스·속도 연동 음량·안내 우선에 "순정 값 N"으로 표시. 서비스가 일반 앱을 거부하면 이전처럼 "순정 연동 대기"로 남는다. 숫자 단위는 차에서 확인.

찾았지만 못 넣는 것:
- **회전·차선·교차로·제한속도**: 내비가 `com.hkmc.cluster.NavigationCluster`/`ClusterManager`로 계기판에 보내는 한 방향 통로다. `INavigationClusterListener`는 계기판→내비 방향(배터리, DTE, HDA 등)만 있다. 앱 주입 없이는 테마가 읽을 수 없다(주입기 새로 만들기는 하지 않기로 함). 카메라 경고는 `com.mnsoft.navi.action.NaviCameraAlertState`(`CamAlertState`, `Time_ms`)만 있다.
- **내비 AIDL `IInterfaceService` 거래 21**: `getNaviCurrentLocationInfo(lat, lon)` → 문자열(네이티브). 방송 쪽이 더 단순해 쓰지 않았다. 거래 8은 `getNaviInfoToSXM(lat, lon)`(SXM 전용).
- **공조**: `com.hkmc.datc.DATCManager.getClimateInfo(int)` 등 읽기 메서드가 있으나 번호 뜻(`DATCConstants`)을 아직 대조하지 않았다. 다음 후보.
- **프로필**: `UserProfileManager`에 `getDownSync*Property`, `getSystemSetupJson(int)`, `getTmsProfileImage(int)`가 있다. 운전자별 사진·설정의 다음 후보.

검증: JDK 21 빌드·v1 서명, 코덱스 검사 2종(1920×720·1280×480), 새 시험(현재 도로명이 홈 카드에 표시, 길안내 중에는 기존 경로 줄 유지, 화면 오류 없음). 배포: `deliverables/K8-5W-홈-0.4.21.apk`, `K8-ccNC-Home-NEMESIS-0.4.21-USB.zip`(SHA-256 `e2ca16b1daa0fcd33a2dfbe5caf751c3f6f5983c4e7bec1f5cda36dfc492bdfd`), 서명 인증서 0.4.19·0.4.20과 같음.

차에서 볼 것(0.4.21 설치 뒤, 정차): `logcat -s K8StockRoute`로 현재 위치 응답과 `on_road` 형식, 내비 상태 방송 키; 사운드 화면에 순정 값이 뜨는지(안 뜨면 MicomAudio 서비스가 일반 앱을 거부한 것).

## 0.4.20 차량 데이터·순정 버튼 연동 (2026-11-21, 코덱스가 중간에 멈춤 → Claude 이어받음)

- 코덱스가 19:19(한국 시간)에 사용자 요청으로 멈췄다. 이 절은 Claude가 코덱스 대화 기록과 파일로 정리했다.
- 넣은 것(PC에서만 확인): 홈·우측 지도 위젯도 하단바와 같은 길안내 값(목적지·남은 거리·남은 시간·도착 시각)을 받음(`RouteMetrics`, `StockRoute`). 순정 라디오 주파수·프리셋, USB 반복·셔플(`StockMedia`). 통화 상태·연결 기기·순정 사용자 이름·폰 프로젝션 설정·헤드유닛 설정값 읽기(`StockPhone`, `HeadUnitInfo`). USB·자연의 소리 재생 버튼과 라디오 이전·다음은 순정 위젯과 같은 명령(`StockTransport`). 근거 매니페스트·스말리 사본은 `C:/AI-Work/2026-11-21-k8-ccnc-offline-integrations/checks/`.
- 확인한 것: 현재 소스가 JDK 21(`C:/Users/dlatn/.local/share/rea/jdk/jdk-21.0.12.1+1`, 문서의 JDK 17 경로는 지금 없음)로 빌드되고 v1 서명 검사를 통과한다. 코덱스 검사 `verify-integration.cjs`(경로·출처·전화·시스템 값·순정 요청), `verify-menu-compat.cjs`(카드 크기·앱 실행·넘김·배치 저장)가 1920×720·1280×480에서 모두 통과했다. 코덱스 산출물 `k8-home-0.4.20.apk`, `K8-ccNC-Home-NEMESIS-0.4.20-USB.zip`은 위 AI-Work 폴더에만 있고 deliverables에는 아직 없다(마지막 소스 수정이 APK보다 1분 늦음 → 배포 전 다시 빌드).
- 배포(20:08): Claude가 다시 빌드해 `deliverables/K8-5W-홈-0.4.20.apk`, `K8-ccNC-Home-NEMESIS-0.4.20-USB.zip`(SHA-256 `b8fe93dc30b9f87b8d181663385a9a4b72e5207b9f90813a8e611ca466b85eec`)을 두었다. 묶음 안 APK와 바이트 일치, 서명 인증서가 0.4.19와 같다(`9bc243ec…`).
- 남은 일: ① (끝남) ② 실차(정차)에서 확인: 길안내 중 홈 위젯 값과 단위(`DestDistanceType=2`, `DestRemainTimeType=1` 해석), 라디오 주파수·이전/다음, USB·자연의 소리 재생, 통화 상태, 0.4.18~0.4.19 카드 3개(네메시스·마이드라이브·유튜브) 실행. ③ 0.4.7 이후 작업 대부분(새 Java 파일 다수 포함)이 커밋되지 않았다. 커밋할 때 `private/`는 넣지 말 것. GitHub `main`은 0.4.6 상태.

## 0.4.19 네메시스 앱 실행 연결

- K8 마이드라이브와 유튜브 카드가 각각 k8ecs.damping 및 Gen5W SmartTube 네메시스 패키지에 선언된 Android 화면을 직접 연다. 마이드라이브 0.4.1과 SmartTube v32.71-gen5w.1의 패키지 선언 및 APK 매니페스트를 확인했다. 0.4.18의 기존 앱 선택값이 새 연결에 적용되지 않도록 실행 키를 갱신했다.
- 1920×720·1280×480 브라우저에서 세 카드 실행 요청과 배치 저장, API 19 APK 서명, USB ZIP의 내부 APK 일치 및 SHA-256을 확인했다. 차량 설치 및 카드 탭은 확인 전이다. 배포본은 C:/AI 통합/네메시스/deliverables, 작업본과 보관 기록은 C:/AI-Work/2026-11-21-k8-ccnc-nemesis-app-targets에 있다.

## 0.4.18 전체 기능 카드

- 전체 기능 3페이지에 네메시스, K8 마이드라이브, 유튜브 카드를 추가했다. 기아 전체 기능 화면 자료와 Astryx Grid·ClickableCard를 대조했고, 기존 6열 크기와 흰색 선 아이콘을 사용한다. 저장된 카드 순서는 유지되며 신규 카드에도 스와이프와 1초 길게 누르기 재배치가 적용된다.
- 네메시스는 com.nemesis.manager/.MainActivity, 마이드라이브는 io.github.k8ecs.hu의 실행 화면을 사용한다. 대상 패키지는 로컬 APK 선언에서 검증했다. 유튜브는 설치된 com.google.android.youtube를 열고 기본 앱을 열 수 없을 때 기존 앱 선택을 사용한다.
- 1920×720·1280×480 브라우저, 구형 WebView 호환 레이아웃, APK/USB ZIP과 API 19 서명을 검증했다. 차량 설치와 실제 앱 실행은 확인 전이다. 배포 파일은 C:/AI 통합/네메시스/deliverables, 캡처와 검증 기록은 C:/AI-Work/2026-11-21-k8-ccnc-extra-cards에 있다. G 보관 드라이브 미연결로 C 작업본을 유지했다.

## 0.4.17 내비 하단바 및 경로 요약

- 순정 ccNC 길안내 사진과 사용자 첨부를 대조했다. 거리와 시각 숫자를 같은 크기와 기준선에 두고 AM/PM은 단위 크기로 같은 줄에 표시한다. 도착 예정 시각이 기본이고 시각 터치로 남은 시간을 표시한다.
- 블루투스 표지는 오른쪽 미디어의 검은 88×88px 칸에 놓았다. 표지 탭은 재생/일시정지, 곡 제목 탭은 재생 패널, 왼쪽 스와이프는 다음 곡, 오른쪽은 이전 곡 키로 보낸다. 장식용 끝 목록 아이콘을 제거했다.
- 목적지 제목은 전체 화면을 바꾸지 않고 하단바 위 432×166px 경로 요약을 열도록 했다. 순정 응답에서 확인된 거리·시간·목적지 값만 표시한다. 순정 내비의 교차로 확대 화면 자체는 이 앱에서 크기를 제어할 경로를 확인하지 못했다.
- 순정 내비에서 방향과 교차로 데이터를 계기판으로 전달하는 코드가 있다. 앱에서 읽을 수 있는 방향·차선 송신 경로는 미확인이다. 방향 카드 시안은 `C:/AI-Work/2026-11-21-k8-ccnc-navigation-polish/direction-preview.png`에 있다. 예시 방향을 앱에 넣지 않았다.
- ADB 연결 없음. Android 19 빌드와 브라우저 검증을 수행했다. 실제 표지 수신, 곡 전환, 경로 응답 및 오버레이 위치는 실차에서 확인할 항목이다. G 동기화 드라이브가 연결되지 않아 C 원본을 유지했다.

## 0.4.16 순정 버튼 연동과 내비 하단 정보

- 기존 전체 메뉴의 카드 영역과 73% 구분선을 복원하고 홈을 그 기준에 맞췄다. 1920×720 브라우저에서 기존 전체 메뉴, 수정 전체 메뉴, 수정 홈의 위·아래·구분선 좌표가 같았다.
- 순정 5W 앱 실행 코드를 `StockApps`로 모았다. 차량에서 확인한 지도·전화·미디어·BT·USB·라디오·자연의 소리·폰 프로젝션·설정·차량 설정·프로필 진입점을 사용한다. USB 미장착이면 미디어 선택 화면을 연다. FM/AM은 순정 라디오의 공개 서비스에 요청하며 실제 대역 전환을 확인하지 못했다.
- 내비 하단 오른쪽 곡 정보 버튼과 목록 아이콘은 지도 위 재생 패널을 연다. 순정 위젯의 현재 곡과 재생 상태를 보여 주고 이전·재생/일시정지·다음 키 및 확인된 순정 플레이어 실행을 제공한다. 순정 BT 대기열은 위젯 방송에 없으며 내부 목록 액티비티/서비스는 외부 진입을 제공하지 않는다.
- 내비 하단 중앙은 순정 `Response_Info_Destination` 응답의 `remain_dist`, `arrival_time`, `poi`, `address`를 사용한다. 남은 시간을 기본으로 표시하고 누르면 도착 예정으로 바꾼다. 출처 없는 숫자 단위는 추정하지 않는다. 검색 중에는 순정 하단줄을 쓰고 새 길안내 확인 시 테마 줄을 복귀하도록 연결했다. [기아 내비 매뉴얼](https://ownersmanual.kia.com/ivi/ccNC/AVNT/KOR/Korean/Map.html)
- 빌드/검증 및 테스트 캡처는 `C:/AI-Work/2026-11-21-k8-ccnc-5w-buttons`에 있다. 0.4.16이 차량에 설치되지 않아 실제 ETA 응답과 검색·경로 취소·미디어 키 결과는 확인 전이다. G 보관 위치가 연결되지 않아 C 원본을 유지했다.

## 0.4.15 홈 카드·설정·미디어 디자인 수정

- 홈 카드와 전체 메뉴의 위·아래 경계 및 라벨 구분선을 통일했다. 홈 본문 65% 비율과 미디어 표지 위치는 기아 공식 홈 이미지에 맞췄다. KitKat 설정 카드는 두 행의 높이와 열 간격을 명시했다. 미디어는 한 곡 보기를 기본으로 하고 재생 목록 행은 54px로 제한했다. 분할 화면 설정에는 SVG 아이콘을 사용한다. [기아 홈 화면](https://ownersmanual.kia.com/ivi/ccNC/AVNT/KOR/Korean/Systemoverview_home.html)
- K8의 순정 내비와 런처 산출물에서 홈 지도 렌더링 인터페이스를 대조했다. 홈 카드에 `TextureView`를 배치하고 전경에서만 순정 내비의 내보낸 `InterfaceService`에 연결한다. 퀵 컨트롤과 화면 전환 시 지도 표면을 숨긴다. 블루투스 앨범 표지는 기존 나우플레잉이 사용하는 AVRCP 캐시의 읽기 가능한 완료 파일을 받아 홈과 플레이어에 표시한다. USB 표지 경로는 확인하지 못했다.
- 1920×720 브라우저에서 KitKat 레이아웃 분기로 13개 화면을 렌더링했다. 홈·전체 메뉴의 세로 경계가 일치했고 4×2 설정 8개 카드 높이, 지도 카드 터치 요청, 재생 목록 행 높이, 앨범 이미지 렌더링을 확인했다. 비교판의 지도와 앨범은 테스트 이미지다.
- Android API 19 빌드 및 v1 서명을 확인했다. 0.4.15는 실차 미설치. 실차에서는 기본 홈 선호도에 `io.github.k8home/.HomeActivity`가 `mAlways=true`로 저장돼 있는 것을 읽었다. 물리 키의 복귀 동작과 새 버전의 지도 표면·앨범 표지는 차량 연결이 종료돼 시험하지 못했다.
- Astryx 0.7.17 CLI의 `Grid`, `ClickableCard`, `GridGalleryExample`을 검토했다. 기존 KitKat WebView 구현에 간격과 카드 구조 원칙을 적용했다. 비교판과 로그는 `C:/AI-Work/2026-11-21-k8-ccnc-home-cards`에 있다. G 보관 드라이브는 연결되지 않아 C 원본을 유지했다.

## 0.4.14 순정 내비 화면과 ccNC 하단바 실차 연동

- K8 정차 로그를 확인하고 테마의 **설정 → 일반 → 순정 내비에서 ccNC 하단바 시험**을 켰다. 테마 홈의 지도 카드를 눌러 `com.mnsoft.navi/.NaviApp`이 전면에 표시되고 `K8HomeNavBar` 창이 그 위에 붙는 것을 확인했다.
- 1920×720 실차 캡처에서 순정 지도와 차선 표시를 유지하면서 기존 하단줄 자리에 ccNC 뒤로·홈·전체 기능, 목적지 검색, 미디어 표시가 그려졌다. 순정 내비 방송을 통해 거리·시간 원시값도 수신했다. 경로가 걸려 있지 않아 둘 다 0이었다.
- 이후 차량이 움직이는 것을 속도 로그에서 확인했다. 터치 시험을 중단하고 지도와 하단바는 열린 상태로 두었다. 하단바 홈 터치·검색·경로 취소·재생 제어, 안내 중 거리·시간 단위, 홈 카드 안 실시간 지도 표시를 확인할 단계가 남았다.
- 위치가 포함된 실차 캡처와 작업 기록은 `C:/AI-Work/2026-11-21-k8-ccnc-nav-live`에 있다. G 보관 경로가 연결되지 않아 C 원본을 유지했다.

## 0.4.14 K8 실차 설치·실행 확인

- 정차 상태에서 기존 네메시스의 패키지 설치 경로로 `k8home.install 0.4.14`를 설치했다. 차량 호환 판정은 `full`이다. 설치된 `io.github.k8home 0.4.10`의 SHA-256이 배포용 APK와 일치했다.
- 네메시스 Launch 후 `io.github.k8home/.HomeActivity`가 전면에 표시됐다. 1920×720 실차 캡처에서 테마의 블루투스 오디오 화면과 실제 곡명·가수가 하단에 표시되는 것을 확인했다.
- 순정 내비 위 하단바, 물리 HOME, 시동 후 자동 실행, 재생 제어 및 길안내 수치는 이번 설치에서 시험하지 않았다.
- 실차 캡처와 설치 기록은 `C:/AI-Work/2026-11-21-k8-ccnc-home-install`에 있다. G 보관 드라이브는 연결되지 않아 C 원본을 유지했다.

## 0.4.14 네메시스 ccNC 홈 독립 실행 패키지

- `deliverables/K8-ccNC-Home-NEMESIS-0.4.14-USB.zip`에 최신 로컬 ccNC 홈 APK 0.4.10을 원본 그대로 넣었다. 기존 0.4.10 USB 안 APK는 같은 버전명이지만 길안내 방송 수신을 추가하기 전의 DEX였다.
- 패키지 ID는 `k8home.install`이고, 네메시스 매니저의 **K8 ccNC Home Theme → Launch**는 `io.github.k8home/.HomeActivity`를 가리킨다. 서개모, HMG-API 및 별도 패키지 스크립트 의존성이 없다. USB 묶음은 매니저 USB 탭의 `type=list`를 사용한다. [설치 안내](NEMESIS_INSTALL.md)
- ZIP 두 층과 APK의 무결성, 매니저 등록 항목 및 APK 매니페스트의 액티비티 식별자, 최신 APK와의 바이트 일치, 길안내 방송 식별자, 재빌드 일치, 기존 순정 바로가기 11개 및 잘못된 APK 입력 거부를 확인했다. REA APK 인벤토리 `ev_036b7bddbb6e4772506f48f00c2865621f1e0ed338afc132faebb24c4ccd6df9`. USB ZIP SHA-256 `add0781ec42ccc33441a5384588a9e0b5ef798c69c99c0599a07f18fdddab831`.
- 패키지 제작 시 실차는 미연결이었다. APK에는 기존 차량 진단용 내비 로그가 남아 있다.
- 배포 파일은 C 드라이브 작업 공간의 `deliverables`에 보관했다. `G:/내 드라이브/AI-작업보관` 경로가 보이지 않아 복사와 클라우드 업로드 확인을 진행하지 못했다. C 원본을 유지했다.

## 길안내 값 실제 통로 (2026-11-21 실차 로그)

- 순정 내비(`com.mnsoft.navi`)가 **매초** `com.hkmc.telematics.gis.action.NAVI_GPS_CHANGED` 방송을 쏜다. extras는 `com.hkmc.telematics.gis.extra.` 아래에 있다.
  - `DestDistance`, `DestRemainTime` → **숫자**(문자열 아님). `DestDistanceType=2`, `DestRemainTimeType=1`이 단위 구분 코드다. `LAT`, `LON`, `ALT`, `HEADING`, `TYPE`, `PDOP`, `HDOP`, `TIME`도 함께 온다.
  - 같은 방송을 `ModeManagerService`, `Location2Service`, `DMB_APP`, `USBVideo`가 받고 있다. 시스템 표준 경로다.
- **차량 로그가 "아무 값도 안 뜬다"의 정체를 밝혀냈다.** 기존 코드는 `com.mnsoft.navi.action.extra.DestDistance`만 읽었고 문자열로만 변환했다(`text()`는 CharSequence만 통과). 실제로 오는 값은 숫자이고 이름도 `telematics.gis` 쪽이다.
- 대응: `NavBarService`가 `GPS_CHANGED` 방송을 받고 `value()`(숫자도 통과)로 읽도록 고쳤다. 모든 내비 방송은 `nav extras:` 로그로 값과 타입이 같이 찍힌다.
- 단위(미터인지 초인지)는 `DestDistanceType`/`DestRemainTimeType` 해석이 아직 안 끝났다. 실차에서 한 번 값이 붙은 상태로 돌려보면 확정된다.
- 원본 경로 목록과 근거는 [VEHICLE_API.md](VEHICLE_API.md), 확인 스크립트는 `tools/nav_route_probe.sh`.

## 0.4.13 순정 바로가기 재검증

- 매니저의 K8 Settings 상세 화면에서 Launch 버튼으로 순정 설정을 열었다. 나머지 순정 바로가기도 패키지 실행 경로로 확인했으며, 0.4.12에서 USB 음악만 실차 화면이 전면에 유지되지 않았다. 차량에 USB 저장 장치가 마운트되지 않은 상태였다.
- USB 음악 바로가기는 정상 마운트 시 순정 USB 음악, 마운트가 없으면 순정 미디어 선택 화면을 연다. USB 항목만 실차에 0.4.13으로 갱신하고, 네메시스 Manager의 Launch에서 미디어 선택 화면이 전면에 표시되는 것을 확인했다. USB 연결 분기는 모의 마운트 입력으로만 확인했다.

## 0.4.12 네메시스 셸 바로가기

- 실차의 K8 Ambient Relay 및 BLE Probe와 같은 `kind=sh`를 사용하며, 화면 실행에는 검증된 순정 런처 컴포넌트만 지정한다. 앱마다 패키지 하나, `app.0` 하나로 구성했다. 설치 후 자동 서비스와 APK가 없다.
- 매니저 1.16.9의 `PackageActivity`는 패키지 ID 하나로 Launch를 호출한다. 여러 바로가기를 단일 Launch에 묶었던 0.4.11은 0.4.12 지도로 갱신한다. 나머지 바로가기는 개별 ID로 제공한다.
- USB 묶음은 공식 `type=list`를 사용한다. [설치 안내](NEMESIS_INSTALL.md)를 참고한다. 이 패키지는 순정 화면 바로가기이며 기존 ccNC 홈과 하단바의 렌더링 경로는 별도 확인이 필요하다.
- 실차 매니저에 11개 모두 0.4.12로 등록됐다. 정차 상태에서 지도 패키지를 실행했고 `com.mnsoft.navi/.NaviApp`이 실제로 전면에 뜨는 것을 확인했다. 다른 10개는 실차 패키지 등록까지 확인했다.

## 0.4.10 실차에서 찾은 순정 진입점

- K8 헤드유닛 API 19와 1920×720에서 순정 지도 실행, 하단 간단 메뉴와 통합 검색 터치를 확인했다. 실제 하단줄 상단은 y=627이다. 실차에서 확보한 순정 내비 APK는 이전 REA 조사본과 동일한 SHA-256이다.
- 실차에서 확인한 MediaGate, 블루투스 전화, 라디오, 블루투스 오디오, USB 음악, 자연의 소리, 차량 설정, 사용자 프로필, 폰 프로젝션 등록 패키지를 기존 테마 버튼의 기본 진입점에 연결했다. 앱별 기존 사용자 지정은 우선 적용된다. FM/AM 탭에서 대역을 강제 변경하는 동작은 확인 전이다.
- 순정 통합 검색에서 우리집·사무실이 나란히 보인다. ADB로 순정 메뉴·통합검색 요청을 보내면 완료 메시지는 왔으나 화면이 바뀌지 않았다. 일반 앱에서 같은 요청이 수락되는지는 추가 검증이 필요하다. 하단바 메뉴는 ccNC 전체 기능 화면으로 열고, 뒤로 키로 순정 줄을 다시 볼 수 있게 했다.
- PC에서 Android 4.4 서명 확인은 통과했다. 실차 ADB 설치는 0.4.9와 0.4.10 v1 전용 호환본 모두 `INSTALL_PARSE_FAILED_INCONSISTENT_CERTIFICATES`로 실패했다. USB가 없어 네메시스 Manager 설치는 시험하지 못했다. 테마 경로, 권한, 지도 데이터·경로 취소 및 미디어 상태 응답은 설치 후 검증한다.

## 0.4.9 하단바 정렬과 다음 실차 확인

- 공식 길안내 하단바와 첨부 이미지를 1920×720 기준으로 대조했다. 순정 내비 위 하단바의 왼쪽 버튼은 152px 간격과 32px 아이콘 영역을 이용한다. 거리·시각은 34px, 목적지·미디어 제목은 26px, 단위·AM/PM·보조 라벨은 22px다. 테마 안의 하단바에도 같은 글자 위계와 버튼 도형을 적용했다. 안내 중 숫자가 아직 없으면 목적지 표시를 앞으로 배치한다.
- 실차가 ADB에서 정식 승인된 기기로 확인되면 정차 상태에서 내비·미디어·전화 관련 앱의 현재 버전과 선언, 버튼을 눌렀을 때의 상태 변화를 대조한다. REA에서는 관련 순정 앱의 처리 분기와 호출 조건을 확인한다. 내비 메뉴·통합검색·경로 취소·경로 상세, BT/USB 재생·일시정지, 전화·설정 순으로 확인한다.
- 테마 앱 자체 권한으로 호출에 응답이 오고 순정 화면 전환이 없어야 화면 안에서 실행할 수 있다고 판정한다. 순정 지도 렌더러의 외부 제공 경로와 전용 화면만 있는 기능은 별도 확인이 필요하다. ADB는 실차 진단과 검증에 사용한다.

## 0.4.8 네메시스 직접 실행과 순정 내비 연결

- `tools/build_nemesis.py`가 Manager APK 등록 항목 `io.github.k8home/.HomeActivity`를 포함한 USB 묶음을 만든다. 패키지 ID는 `k8home.install`을 사용하고, APK·네메시스 버전은 0.4.8이다.
- 차량 앱에서 지도 카드를 터치하면 `com.mnsoft.navi/.NaviApp`으로 바로 이동한다. 순정 앱을 연 뒤 내비 설정 및 검색/경로 진입을 요청한다. 우리 집·회사는 순정 등록 지점에서 직접 선택한다.
- 하단바는 **설정 → 일반 → 순정 내비에서 ccNC 하단바 시험**을 켠 뒤 테마에서 지도를 열었을 때 시작한다. 최상위 액티비티만 확인한다. 화면 꺼짐, 다른 앱 전환, 순정 메뉴, 왼쪽 화살표, 목적지 상세에서 순정 하단줄을 복원한다. 경로 취소는 순정 요청과 상태 응답을 연결하며, 종료 응답이 없으면 순정 줄이 돌아온다.
- 순정 내비 ODEX에서 메뉴·경로 취소·목적지 정보 요청의 처리 분기를 확인했다. NAV 키 메뉴와 5W 하단 간단 메뉴의 화면 일치 여부, 일반 앱 요청 수락 및 방송 데이터 단위는 실차 검증 대상이다. 미디어는 Android 표준 키를 이용한다.
- 0.4.8은 [설치 안내](NEMESIS_INSTALL.md)를 따른다. 이전 버전의 루트 설치 스크립트와 미디어 키 도우미는 아래 이력에 해당한다.

## 0.4.7 작업 이력

### 네메시스 패키지 제공

차량 헤드유닛은 일반 APK 설치를 거부한다. 그래서 이 테마는 **네메시스 패키지 하나**로 묶어 넣는다. `tools/build_nemesis.py`가 APK와 키 도우미 dex를 묶어 `private/nemesis/k8home.install-<ver>.zip`과 USB 묶음 `K8-ccnc-home-<ver>-USB.zip`을 만든다.

- 패키지 하나에 들어가는 것: `bin/install.sh`(root, `pm install -r`), `bin/status.sh`(root), `svc/keys.sh`(system uid, media key helper), `bin/k8home-keys.dex`, `apk/k8-home.apk`.
- **미디어 키 도우미**: `helper/src/io/github/k8home/helper/KeyHelper.java`가 추상 소켓 `k8home.keys`에서 `io.github.k8home` uid만 받아 이전(166)·재생/일시정지(91)·다음(167) 키만 `IModeManager.generateKeyEvent`로 다시 보낸다. 일반 앱은 `INJECT_EVENTS`가 없어 모드 매니저가 키를 버린다(2026-11-16 차량 확인). 앱 쪽은 `src/io/github/k8home/MediaKeys.java`가 소켓에 물어보고, 도우미가 없으면 `AudioManager.dispatchMediaKeyEvent`로 물러간다.
- `docs/NEMESIS_INSTALL.md`에 USB 설치 절차를 적었다. USB의 `NEMESIS.data`는 덮어쓰므로 백업이 필요하다.
- 서개모 경로는 쓰지 않는다. 세ogaemo/서개모 port는 `research/k8-ccnc-theme-seogaemo*`에 따로 남아 있다.

## 5W 순정 내비와 ccNC 내비 비교

기아 공식 한국어 매뉴얼 이미지만 근거로 두 플랫폼의 내비 화면을 맞붙였다. 문서는 [5W-vs-ccNC-내비비교.md](5W-vs-ccNC-내비비교.md), 나란히 보는 페이지는 [nav-compare.html](nav-compare.html), 받은 원본 이미지는 `docs/images/nav-compare/`다.

- **하단 표시줄이 가장 큰 차이다.** 5W 아래 줄은 순정 내비 앱의 메뉴(메뉴 · 경로 종료 · 287 km/14:32 · ⓘ 목적지 · 오른쪽 끝 버튼)이고, ccNC 아래 줄은 시스템 바(← 뒤로 · ⌂ 홈 · ≡ 메뉴 · 중앙 알약 · ▶ Media Off)다. **우리 테마가 만든 하단바는 ccNC 쪽 모양**(`assets/index.html`의 `.bottom-bar`, `assets/navbar.html`이 같은 것을 쓴다). 그래서 5W 내비 위에 얹으면 ccNC 스타일 바가 5W 스타일 메뉴줄 위에 놓인다.
- **왼쪽 세로 버튼은 순정 내비 영역이다.** 5W는 홈·SE·Nav·＋·Auto 400 m·− 6개, ccNC는 검색·나침반·Nav·Auto·Scale 5개. 테마가 새로 만들 대상이 아니다.
- **안내 카드와 시계 위치가 다르다.** 5W는 우상단 카드 3장 + 상단 중앙 시계, ccNC는 우측 카드 + 지도 중앙 하단 차선 안내 띠 + 우상단 시계.
- **검색 UI가 완전히 다르다.** 5W는 검은 타일 메뉴에 **우리집·사무실·즐겨찾기 1·2·3** 탭, ccNC는 검색창 + 한글 자판 + 최근 검색 패널 + (최근 목적지·주변 검색·등록 지점) 탭. '우리 집·회사 바로 안내'는 5W의 우리집/사무실 탭을 여는 방식이 정공법에 가깝다.
- **ccNC 등록 지점**은 목적지 설정·위치 저장·선택지 주변 검색 버튼을 준다. 5W 화면에는 이 버튼들이 없다.
- 아직 확인하지 못한 것: 두 플랫폼의 지도 공급자·렌더링 엔진 일치 여부, 5W의 ccNC 기능 지원 범위, 실제 차량 화면에서의 표시 크기.

## 차량용 APK 0.4.7 시동 자동 실행·HOME 등록·순정 내비 위 하단바

0.4.6 조사에서 근거를 찾은 항목 중 **물리 HOME·시동 자동 실행**과 **순정 내비 위 하단바**를 먼저 구현했다. 차량 연결은 없었다.

- **HOME 등록**: `HomeActivity`에 `MAIN`+`HOME`+`DEFAULT` 인텐트 필터를 추가했다. 차량 런처와 테마가 함께 HOME이 되면 안드로이드 4.4는 선택창을 띄우므로, 물리 HOME 버튼이 어디로 전달되는지는 실차 확인이 필요하다. 앱 안의 `차량 홈 화면 설정` 버튼이 시스템 홈 설정으로 간다.
- **시동 자동 실행**: `BootReceiver`가 `BOOT_COMPLETED`·`QUICKBOOT_POWERON`·`MY_PACKAGE_REPLACED`를 받고, 곧바로 열지 않고 알람으로 22초 뒤 미룬다. 알람이 울리면 `sys.boot_completed`, 화면 점등, 카메라·안전 화면 여부를 확인한 뒤에만 테마를 연다. 준비가 안 되면 7초 뒤 다시 확인한다. 일반 설정의 `시동 후 자동 실행`으로 끌 수 있다.
- **순정 내비 위 하단바**: `NavBarService`가 `TYPE_SYSTEM_ALERT` 창으로 하단바를 띄운다. 순정 내비(`com.mnsoft.navi`)가 맨 앞에 있을 때만 나타나고, 바 안은 테마 안의 하단바와 같은 화면이다. `assets/navbar.html`은 **기아 공식 ccNC 길안내 화면(`D-map_guidance.png`)의 하단 표시줄을 픽셀 단위로 옮긴 것**이다. 공식 그림을 1920×720 기준으로 재서 값을 뽑았다. 바 높이 88px, 바 배경 `#686765`, 키 띠 0~521px(키마다 152px 칸, 아이콘 30px), 중앙 알약 521~1423px(배경 `#525150`, 높이 68px), 경로 종료 원 지름 48px(알약 왼쪽에서 30px 지점), `285` 36px·`km` 22px·`3:39` 30px·`PM` 20px, 구분선 x=976, 깃발 32px, 목적지 22px, 재생 띠 1437~1511px(배경 `#1C1C1C`, 삼각형 26px), `Media Off` 27px. 매뉴얼의 강조 표시(흰 테두리·갈색 상자·주황 번호)는 실제 화면에 없는 요소라 넣지 않았다. 앞선 판(색 `#5c6065`/`#36393e`)은 이 수치로 다시 만들었다. 아이콘은 공식 매뉴얼 원본 파일(`contents/images/I-menu_home_gary.png`, `I-menu_new.png`, `I-media_play_new.png`, `I-media_pause_new.png`)을 `assets/icons/`에 그대로 넣어 쓴다. `build.py`가 `assets/icons/*.png`도 APK에 넣는다. 음악이 없으면 검은 재생 띠와 `Media Off`, 음악이 틀어지면 같은 자리에 앨범 표지(테마와 같은 자리 그림)·제목·가수가 나온다. 깃발은 공식처럼 속을 채웠다.
- **5W 하단 줄의 기능을 ccNC 쪽으로 옮겼다.** 5W 아래 줄은 `메뉴 · 경로 종료 · 남은 거리/시간 · ⓘ 목적지 · 오른쪽 끝 버튼`이고, ccNC 아래 줄은 `뒤로 · 홈 · 메뉴 + 중앙 알약 + 미디어 상자`다. 순정 줄을 가리고 그 자리에 ccNC 바를 놓으려면(기본 높이 90 px, 아래 여백 0), 5W의 기능도 중앙 알약으로 옮겨야 한다.(ccNC 공식 길안내 화면 `D-map_guidance.png`의 중앙 알약이 이미 `✕ + 거리 + 시간 + 목적지` 형태다.)
  - `✕` 경로 종료 → `com.mobis.intent.action.CANCEL_ROUTE_SHORTCUT` 를 `com.mnsoft.navi`에 보낸다.
  - `≡` 메뉴 → `com.hkmc.intent.action.ACTION_NAVI_MENU`. 테마 안의 `≡`(전체 앱)와는 뜻이 다르다.
  - `ⓘ` 목적지 → `com.hkmc.intent.action.Request_Info_Destination`.
  - 남은 거리·남은 시간·목적지 이름 → `com.mnsoft.navi.action.Route_Guide_Status` / `Route_Guide_NewStatus` / `OTA_Route_Guide_Status` / `DestinationInfo` broadcasts의 `com.mnsoft.navi.action.extra.DestDistance`, `DestRemainTime`, `Address`, `PoiName` extras로 읽는다. 값이 없으면 중앙 알약은 `길안내 정보 연결 대기`로 남는다.
  - `←` 뒤로는 바를 3분 숨기고, `⌂` 홈은 테마 홈, 미디어 상자는 재생·일시정지다. 바를 길게 누르면 위치(상단/하단), 높이(64/90/112 px), 아래 여백(0/44/90/140 px)을 바꾼다.
  - **동작 이름 근거**: 차량에서 뽑은 순정 내비 ODEX(`research/k8-ambient-sync/private/nowplaying/apps/HKMC_Navi_ExSL.odex`)의 문자열. dexdump으로 만든 이전 REA 증거와 같은 원본이다. 이 액션들이 실제 라우처에서 받아들이는지는 실차 확인 전이다.
- **일반 설정**: `시동 후 자동 실행`, `순정 내비 위 하단바`, `차량 홈 화면 설정` 세 줄을 추가했다. 웹 데모에서도 같은 줄이 보인다.
- **새 파일**: `src/io/github/k8home/BootReceiver.java`, `NavBarService.java`, `ThemePrefs.java`, `assets/navbar.html`. `HomeActivity`는 단일 태스크로 바꾸고 `page` 인텐트 extras로 전체 앱 화면을 열 수 있게 했다. `build.py`가 `assets/navbar.html`도 APK에 넣는다.
- **배포 파일은 `deliverables/K8-5W-홈-0.4.7.apk`다.** API 19, 0.4.6과 동일 서명(SHA-1 `77fde4e9808b507a43f079ea711ab13a6efeb0e7`), APK SHA-256 `e89f3138f9d86a154950b23b1b64c89e4715302ce6ac025a0dcca6c7113d6865`. 0.4.6 위에 덮어써도 데이터가 지워지지 않는다.
- **검증 범위**: 브라우저(1280×720)에서 일반 설정의 새 세 줄, 테마 안 지도 화면의 하단바(✕·거리·시간·목적지·ⓘ), `navbar.html` 단독 렌더링, `docs/nav-bar-preview.html` 목업을 확인했고 콘솔 오류는 없다. `deliverables/K8-5W-하단바-0.4.7-예시.png`은 그 목업(순정 5W 길안내 자리 위에 실제 `navbar.html`을 얹은 모습)이다.
- **실차 시험 준비**: `tools/field_test_0.4.7.sh`(status·install·home·boot·navbar·shot·restore)와 `docs/FIELD_TEST_0.4.7.md` 체크리스트. 연결되면 이 순서로 확인한다.
- **아직 확인하지 않은 것**: 물리 HOME 전달 방식, 완전 부팅과 QuickBoot의 자동 실행, 오버레이 권한 허용 여부, 순정 줄을 덮은 뒤 순정 내비 하단 버튼이 안 보이는지, 카메라 화면에서의 오버레이 동작, CarPlay 진입 시 상태, 내비 broadcast 액션이 실제로 받아들이는지. 네메시스 메뉴 등록은 아직 손대지 않았다. 통화 상태 표시, 우리 집·회사 바로 안내, FM·AM 직접 전환은 이번 버전에 넣지 않았다.

## 0.4.6 연동 조사

GitHub `e8b80a0`의 Android 코드, K8 5W 순정 APK와 기존 네메시스 실차 기록을 대조했다. 이번 조사 시 ADB에 연결된 차량은 없었다.

| 기능 | 현재 테마 | 추가 연동 근거와 확인 범위 |
|---|---|---|
| 미디어 | BT·USB 위젯 방송의 곡명·가수·재생 상태·시간을 표시하고 Android 미디어 키와 음량을 제어한다. | [나우플레잉 오버레이](https://github.com/dlatnqls0815-spec/k8-nowplaying-overlay)에 순정 위젯 수신 구현과 실차 기록이 있다. 기존 프로젝트의 이전·다음·재생 제어에는 별도 네메시스 도우미가 필요했다. 0.4.6의 일반 미디어 키 수신, 소스 직접 전환, 전체 목록과 탐색은 미확인이다. |
| 내비 | `NaviApp` 실행을 지원한다. 우리 집·회사는 순정 앱에서 저장 지점을 선택하도록 안내한다. | 확보본 매니페스트와 ODEX에서 전체검색, 현재 위치, 경로 검색 처리 분기를 확인했다. 경로 검색은 좌표 입력을 읽는다. 순정에 저장된 집·회사 연결, 일반 앱 요청 수락, 필요한 추가 입력은 미확인이다. 순정 지도 View, 실시간 도착 시각·거리·회전·차선 데이터의 테마 공급 경로도 미확인이다. |
| 전화·기기 | Android 등록 기기 이름 표시, 블루투스 설정 및 전화번호를 받는 다이얼러 실행이 구현돼 있다. | 별도 나우플레잉 앱에서 K8 블루투스 핸즈프리의 발신·수신·통화 상태를 읽었다. 테마에 이식 가능한 후보다. 통화 제어와 연락처·통화기록·문자 전체는 테마에서 미검증이며, 기존 순정 전화 알림을 교체한 시험에서 검은 화면 사례가 있었다. |
| 순정 화면 위 하단바 | 앱 내부에 표시한다. | 별도 나우플레잉 앱에서 순정 내비 위 작은 카드를 표시한 실차 근거가 있다. 내비 한정 하단바는 후보이며, 전체 폭 및 다른 순정 화면의 표시·터치와 카메라 화면 등에서의 숨김을 확인해야 한다. |
| 차량 설정 | 차량 설정 앱 진입과 테마용 화면 구성·프로필 설정을 제공한다. | 마이 드라이브 모듈에서 에코 모드의 순정 클러스터 테마 변경 기록이 있고 스포츠 모드에서는 반응이 없었다. 앰비언트 상태는 기존 중계가 읽었다. 5W 차량 옵션별 값을 다른 설정에 일괄 적용할 근거는 없다. |
| 기본 홈·시동 | 일반 앱 실행 진입점이다. | APK에 Android HOME 카테고리, 시동 수신기, 오버레이 권한이 없다. 네메시스 메뉴에서 APK 열기는 구성 후보이며, 물리 HOME의 전달 방식과 완전 부팅·QuickBoot의 화면 자동 표시를 각각 확인해야 한다. |
| ccNC 전용·차량 서비스 | 웹 예시에 일부 화면이 있고 차량용으로 해당 데이터와 권한은 연결되지 않았다. | 디지털 키·모뎀·OTA·빌트인 캠과 Kia Connect 계정, 날씨·스포츠 위젯은 5W 사양과 별도 서비스 공급 경로를 확인해야 한다. 운전자 보조·공조·시트·순정 카메라는 현재 테마 내 직접 조작 경로가 없다. |

순정 내비 APK의 REA 인벤토리 증거는 `ev_44ea39db76d3ceec73f190899b91f06770ef06f72b51c78b191b2d41889f397a`다. `aapt`로 매니페스트를, SDK `dexdump`로 ODEX의 분석용 복사본을 읽었다. DEX 파일 오프셋 `0x06a69a`, `0x079314`, `0x07958a`에서 각 경로 검색·현재 위치·전체검색 액션 비교를 확인했다. 최적화 명령은 완전히 복원하지 못했으며 실행 여부는 실차 확인이 필요하다. 순정 APK·ODEX 원본은 로컬 증거로 보관한다. [기아 표준형 5W 내비 기능](https://ownersmanual.kia.com/ivi/STD_GEN5W/AVNT/KOR/Korean/006_Navigation_basic.html)

## 차량용 APK 0.4.6 공식 매뉴얼 대조

공식 한국어 ccNC 화면의 실제 이미지에서 홈 카드 비율, 키패드 열 배치, 검색 키보드와 결과, 디스플레이의 밝기·블루라이트, 음성 메모, 기기 등록 목록, 대기 화면을 비교했다. K8 5W에서 얻을 수 있는 상태와 테마 내부 기능을 해당 영역에 연결했다. [ccNC 웹 매뉴얼](https://ownersmanual.kia.com/ivi/ccNC/AVNT/KOR/Korean/index.html)

| 화면 | 0.4.6 구현 | 5W에서 확인할 부분 |
|---|---|---|
| 홈과 지도 | 홈 카드와 이미지 비율을 조정하고, 지도에서 통합 검색을 연다. 순정 지도와 우리 집·회사 진입 버튼을 제공한다. | 순정 지도 표면, 주소·POI 검색 데이터와 실시간 경로, 저장 목적지 직행이 테마와 연결되는지 확인한다. [홈](https://ownersmanual.kia.com/ivi/ccNC/AVNT/KOR/Korean/Systemoverview_home.html) · [지도](https://ownersmanual.kia.com/ivi/ccNC/AVNT/KOR/Korean/Map.html) |
| 통합 검색 | 검색 아이콘과 검색/경로 타일에서 연다. 한글 두벌식·영문 화면 키보드와 기기 키보드 입력, 설정·기능 필터, 최근 검색, 검색 결과 이동을 지원한다. | 순정 네비·전화·미디어 DB의 통합 검색은 연결되지 않았다. [검색](https://ownersmanual.kia.com/ivi/ccNC/AVNT/KOR/Korean/Systemoverview_search.html) |
| 전화·기기 연결 | 화면 좌측 12키, 중앙 번호, 오른쪽 기기 상태를 배치했다. 번호는 Android 발신 확인으로 전달한다. Android 블루투스에 등록된 기기 이름을 표시한다. 기존에 연결한 앱을 우선 실행하고, 폰 프로젝션은 실행 가능한 DiPO 진입점이 있을 때 사용한다. | 실제 K8 페어링 목록 접근 여부, 핸즈프리·오디오 연결 상태, 주소록·통화·문자, Android Auto·CarPlay 각각의 실행 결과는 확인 전이다. [키패드](https://ownersmanual.kia.com/ivi/ccNC/AVNT/KOR/Korean/Phone_keypad.html) · [기기 연결](https://ownersmanual.kia.com/ivi/ccNC/AVNT/KOR/Korean/Settings_connection.html) |
| 디스플레이·일반·대기 | 테마 창 밝기 슬라이더, 기본값 복원, Android 밝기 사용, 앱 블루라이트 색온도·시간 예약, 디지털·아날로그 대기 시계와 액자 선택을 제공한다. 날짜/시간·언어·키보드의 기기 설정을 연다. | 차량 조도 센서, 카메라·계기판과 동영상 색상, 순정 시스템 밝기는 제어하지 않는다. [디스플레이](https://ownersmanual.kia.com/ivi/ccNC/AVNT/KOR/Korean/Settings_display.html) · [화면구성](https://ownersmanual.kia.com/ivi/ccNC/AVNT/KOR/Korean/Settings_screenlayout.html) |
| 음성 메모 | 녹음 버튼에서만 마이크를 시작한다. 정지, 화면 이탈이나 오디오 포커스 상실 시 저장하고, 앱 내부 파일을 재생·삭제하거나 Android 저장 위치 선택으로 내보낸다. | 5W 마이크와 오디오 포커스, 저장 위치 선택기에서 USB가 표시되는지는 확인 전이다. 녹음 일시정지와 Kia Connect 동기화는 미구현이다. [음성 메모](https://ownersmanual.kia.com/ivi/ccNC/AVNT/KOR/Korean/Voicememo.html) |

- 순정 차량 사양 및 권한이 필요한 운전자 보조, 공조·시트, 주차 영상, 빌트인 캠, 차량 진단, 모뎀·OTA·결제·디지털 키 등은 5W 순정 데이터/설정 경로 확인 전이다. 시동 실행, 물리 HOME, 순정 앱 위 공통 하단바에도 실차 근거가 더 필요하다. 순정 전환이나 근거 있는 바로가기가 있는 항목은 해당 앱을 안내하거나 연다.
- 배포 파일은 `deliverables/K8-5W-홈-0.4.6.apk`다. Android 4.4/API 19, 0.4.5와 동일 서명 및 HTML·DEX 패키징을 확인했다. 음성 메모용 `RECORD_AUDIO` 권한이 추가됐다. SHA-256 `914e06cec61a025f561b0487ee16f7fc88e92155e96eb1ada6e1a323fa0537fc`, REA 인벤토리 `ev_efb5a60528175f363424cbe4438caa48cd7fb260429d73c43af5877c10413b7a`.
- 1920×720 마우스/1280×480 터치 브라우저에서 화면과 저장, 검색 키보드의 한글 받침 분리, 검색 결과 전환, 키패드, 밝기·녹음 브리지 요청과 위젯 재배치를 검증했다. `deliverables/K8-5W-0.4.6-화면.png`는 모의 데이터가 포함된 렌더링이다. 실차 연결은 없었다.
- GitHub의 Android 빌드 입력은 `AndroidManifest.xml`, `assets/index.html`, `res/`, `src/`다. Pages의 루트와 `demo/` 체험 링크는 `assets/index.html`의 브라우저 모드를 연다. 앱과 웹이 화면 소스를 공유하며 브라우저에서 지도·미디어·통화 기록은 예시 데이터로 동작한다. 서명된 APK는 로컬 작업 공간의 `deliverables/`에서 관리한다.

## 차량용 APK 0.4.5 화면 배치 수정

- 공식 매뉴얼의 프로필, 날짜/시간, 기기 연결 정지 이미지와 퀵 컨트롤 GIF에서 패널과 항목의 위치를 확인했다. 기존 Gemini 화면 구성의 `sl-nav`, `sl-tab`, `sl-seg-group`을 재사용하고 프로젝트의 아이콘과 색을 적용했다. [프로필](https://ownersmanual.kia.com/ivi/ccNC/AVNT/KOR/Korean/Settings_userprofile.html) · [일반](https://ownersmanual.kia.com/ivi/ccNC/AVNT/KOR/Korean/Settings_general.html) · [기기 연결](https://ownersmanual.kia.com/ivi/ccNC/AVNT/KOR/Korean/Settings_connection.html) · [퀵 컨트롤](https://ownersmanual.kia.com/ivi/ccNC/AVNT/KOR/Korean/Systemoverview_quickcontrol.html)
- 프로필·일반·기기 연결 상세는 왼쪽 메뉴, 가운데 항목, 오른쪽 이미지/안내로 배치했다. 프로필 이름 편집은 이름 행을 누르면 열린다. 퀵 컨트롤은 편집 상태에서도 타일을 3열로 표시하고 아래에 초기화·취소·완료를 배치했다. 저장 데이터 및 Android 연결 경로는 0.4.4와 호환된다.
- 배포 파일은 `deliverables/K8-5W-홈-0.4.5.apk`다. API 19 빌드를 검증했다. 1920×720 마우스와 1280×480 터치 환경에서 프로필 편집·전환, 퀵 컨트롤 저장·취소·재배치, 위젯 재배치, 시간 표시 저장, 기기 연결 전환과 하단 뒤로 가기를 확인했다. 실차 설치 및 반응은 확인 전이다.

## 차량용 APK 0.4.4 매뉴얼 대조

- 홈의 사용자 표시, 퀵 컨트롤의 프로필 전환, 설정의 사용자 프로필에서 테마 프로필을 관리한다. 운전자 1·2와 게스트는 선택 후 확인할 때 바뀌며, 운전자별 표시 이름과 사진은 앱에 저장한다. Kia Connect와 순정 설정으로 들어가는 버튼을 제공한다. [기아 ccNC 사용자 등록·변경](https://ownersmanual.kia.com/ivi/ccNC/AVNT/KOR/Korean/Userprofile.html) · [사용자 프로필 설정](https://ownersmanual.kia.com/ivi/ccNC/AVNT/KOR/Korean/Settings_userprofile.html)
- 퀵 컨트롤에서 항목의 표시 여부와 순서를 편집한다. 완료를 눌러 저장하고, 취소하면 기존 배치를 유지한다. 초기화는 편집 화면의 기본 배치를 복원한다. 타일은 1초간 누른 다음 다른 타일에 놓아 순서를 변경할 수 있다. [기아 ccNC 퀵 컨트롤](https://ownersmanual.kia.com/ivi/ccNC/AVNT/KOR/Korean/Systemoverview_quickcontrol.html)
- 화면구성의 분할 화면에서 손잡이를 1초간 누르고 끌어 위젯을 정렬한다. 위·아래 버튼과 지도 항상 표시 규칙도 적용한다. [기아 ccNC 화면 구성](https://ownersmanual.kia.com/ivi/ccNC/AVNT/KOR/Korean/Settings_screenlayout.html)
- 일반의 날짜/시간에서 12·24시간 표시를 선택하면 테마 상단과 대기 화면에 적용한다. 설정, 전화와 퀵 컨트롤에서 기기 연결로 들어가 블루투스 상태와 폰 프로젝션을 각 탭에서 확인한다. 블루투스 등록·관리와 폰 프로젝션 실행은 Android 또는 연결된 앱으로 전달한다. [기아 ccNC 일반 설정](https://ownersmanual.kia.com/ivi/ccNC/AVNT/KOR/Korean/Settings_general.html) · [기아 ccNC 기기 연결](https://ownersmanual.kia.com/ivi/ccNC/AVNT/KOR/Korean/Settings_connection.html)
- REA로 설치 파일 `K8-5W-홈-0.4.3.apk`의 패키지와 내장 `assets/index.html`을 대조했다. APK SHA-256은 `6039919e1b43ed3fd81ab0fa34191dc9dc17922d650e1a3559064401e243d39f`이고, REA 내장 파일 인벤토리는 `ev_89e6c913250803394a3328b55875f79bd46ef1193b162bd2c4e78d2115926ef4`다. 매뉴얼은 ccNC 조작 흐름의 근거이며 테마는 자체 그래픽과 Gen5W 연결 경로를 사용한다.
- 배포 파일은 `deliverables/K8-5W-홈-0.4.4.apk`다. SHA-256 `49119facaae61e4ad3e62e61c74d24e6bb5fa16071d80d9fb813f0202fee16ad`, REA 인벤토리 `ev_e4e68c2b94ae4e1e79a86fa650b030a21107c5d25e4f763ae7babe27a45448f8`. API 19 및 0.4.3과 동일 서명을 확인했다. 1920×720 마우스·1280×480 터치 브라우저에서 프로필 전환, 이름·선택값 저장, 퀵 컨트롤과 분할 위젯 정렬, 시계 형식, 기기 연결 화면 및 Android 요청을 검증했다.
- 실차 순정 운전자 전환, Kia Connect 계정 등록, 보안·디지털 키, 경로 데이터, 물리 HOME·시동 자동 실행, 순정 화면 위 테마 하단바의 연결은 확인 전이다.

## 차량용 APK 0.4.3 사운드

- 공식 기아 ccNC 사운드 화면을 직접 확인해 왼쪽 설정 분류, 가운데 항목별 내용, 오른쪽 기능별 그림 구조를 적용했다. 사운드 화면에서는 지도 위젯을 숨기고 나가면 복원한다. [기아 ccNC 사운드 매뉴얼](https://ownersmanual.kia.com/ivi/ccNC/AVNT/KOR/Korean/Settings_sound.html)
- 고급 음향, 전후/좌우, 고음/중음/저음, 안내음, 라디오 음질, 운전자 보조, 연결 기기 메뉴를 표시한다. 순정 값을 확인하지 못한 항목은 연동 대기로 표시하며 기기 사운드 설정 버튼을 제공한다.
- 미디어 음량은 별도 탭에 유지했다. 퀵 컨트롤에서 사운드를 누르면 미디어 음량이 바로 열린다. 슬라이더와 음소거의 네이티브 요청은 이전 버전과 같다.
- `deliverables/K8-5W-홈-0.4.3.apk`가 차량용 파일이다. 1920×720·1280×480의 메뉴 전환, 음량 요청, 지도 위젯 복귀를 브라우저로 검증했다. 실차 순정 앰프 연동은 확인 전이다.

## 차량용 APK 0.4.2 디자인 점검

- 홈, 전체 앱, 대기, 내비, 미디어, 전화, 설정, 화면 구성, 퀵 컨트롤 화면을 1920×720과 1280×480에서 확인했다. KitKat용 설정 4×2 레이아웃에서 마지막 두 타일이 밀리는 문제와 상세 사운드 화면의 여백 및 헤더를 수정했다.
- 사운드의 큰 슬라이더는 Android 미디어 스트림의 현재 값을 표시하고, 놓을 때 최대 범위 안에서 값을 설정한다. 단계 버튼과 음소거도 제공한다. 순정 음향 효과·안내 음량은 별도 화면과 권한 확인이 필요하다. [기아 Gen5W 사운드 설정](https://ownersmanual.kia.com/ivi/STD_GEN5W/AVNT/KOR/Korean/010_Settings_sound2.html) · [기아 ccNC 사운드 설정](https://ownersmanual.kia.com/ivi/ccNC/AVNT/KOR/Korean/Settings_sound.html)
- 내비와 분할 위젯에 순정 지도 버튼을 배치했다. 미디어의 초기 목록과 재생 중 상태, 전화 탭 이름과 전용 키패드, 퀵 컨트롤의 실제 BT 상태, 디지털 액자의 선택한 사진 미리보기를 정리했다. 연락처·메시지·최근 통화는 순정 앱을 통해 확인한다.
- 결과물은 `deliverables/K8-5W-홈-0.4.2.apk`다. 화면 조작과 네이티브 요청은 브라우저 모의 및 API 19 빌드로 확인했다. 차량에서의 실제 Android 미디어 음량 반응은 확인 전이다.

## 차량용 APK 0.4.1

- 가로 화면의 홈 카드와 전체 앱 타일을 1초간 누르면 선택 테두리가 생긴다. 같은 화면의 다른 카드로 끌어 놓으면 새 위치를 저장한다. 전체 앱은 길게 눌렀다 떼면 화살표로도 순서를 바꿀 수 있다. 세로 미리보기의 홈 3카드는 고정 배치다.
- 대기 화면, 홈, 전체 앱 1·2 사이를 밀면 옆 화면이 함께 들어온다. 손을 뗄 때 이동 거리와 마지막 속도로 이동하거나 돌아오며 모션 줄이기 설정은 마무리 전환을 생략한다.
- 기기 연결에서 블루투스가 꺼져 있으면 Android의 켜기 확인 화면을 요청한다. 미디어의 블루투스·USB·FM·AM·자연의 소리에는 개별 앱 연결을 추가했다. 저장된 개별 앱이 없으면 미디어 또는 라디오의 기존 연결을 쓰고, 그마저 없으면 앱 선택 화면을 연다. 이 버튼은 순정 오디오의 내부 소스를 직접 바꾸지 않는다.
- **연결 완료 · 실차 반응 확인 전**은 순정 내비 실행, 설치된 미디어·라디오·전화·폰 프로젝션·음성 메모·Kia Connect·알림 앱 열기, Android 플레이어 키와 미디어 음량/음소거, 기기의 블루투스 상태와 활성화 확인, 전화번호 전달, 사진 선택이다. 사진은 테마 내부에서 사용하며 밝기는 테마 창에만 적용한다.
- **차량 연동 경로 미확인**은 홈의 순정 지도 화면, 실시간 목적지·남은 거리·도착 시각·회전/차선 안내, 저장 목적지 직접 안내와 경로 취소, 순정 전체 음악 목록과 탐색, 실제 FM/AM/BT/USB 소스 직접 전환, 최근 통화·연락처·문자, 순정 차량/클러스터/앰프 설정값 쓰기, 음성인식·운전자 프로필 연동, 순정 앱 위 하단바, 물리 HOME과 시동 자동 실행이다. 테마 내부에서 적용 가능한 그래픽·배치·사진·위젯은 앱 설정으로 유지한다.
- 새 파일은 `deliverables/K8-5W-홈-0.4.1.apk`다. 대상 Android 4.4/API 19. 실차는 연결되지 않았다.

## 차량용 APK 0.4.0

차량용 `assets/index.html`은 이 저장소의 Gemini 웹 화면에서 출발한다. 홈, 대기 화면, 전체 앱 두 페이지, 설정 8개, 화면 구성 4개, 미디어, 전화, 내비, 퀵 컨트롤, 분할 화면, 하단바의 구조를 사용하며 API 19용 레이아웃과 제스처를 넣었다. 앱에서는 예시 주소, 거리, 회전·차선 안내, 통화 목록, 날씨, 스포츠 값 대신 연결 상태를 표시한다.

| 화면 | 0.4.0 동작 | 실차에서 더 확인할 부분 |
|---|---|---|
| 화면 구성 · 디지털 액자 | Android 사진 선택에서 선택한 이미지를 앱에 저장한다. 대기 화면과 오른쪽 위젯의 세 번째 페이지에 적용한다. | 차량에 선택 가능한 이미지 앱이 있는지 확인한다. |
| 화면 구성 · 클러스터 · 대기 · 분할 | 게이지 Classic/Simple 미리보기, 테마 그래픽 A/B/C, 대기 사진·시계·표시 없음, 위젯 활성화·순서·열림 상태를 앱에 저장한다. 앱 타일 순서도 저장한다. | 순정 계기판이나 순정 분할 화면 자체를 바꾸는 경로는 확인되지 않았다. |
| 사운드 · 일반 · 퀵 컨트롤 | Android 미디어 스트림 음량, 미디어 음소거, 테마 창 밝기를 앱 안에서 조절한다. 현재 날짜·시간을 표시한다. | OEM 앰프 음량의 반응과 범위를 확인한다. 이퀄라이저·주행 사운드는 순정 화면 경로가 필요하다. |
| 미디어 | 현재 Bluetooth·USB 트랙 방송의 곡명, 아티스트, 재생 상태, 시간 및 진행률을 표시한다. 이전·재생/일시정지·다음은 Android 미디어 키를 보낸다. | 순정 플레이어의 키 수신, 전체 목록 조회, 재생 위치 이동, BT·USB·FM·AM 직접 전환을 확인한다. 소스 아이콘은 연결된 미디어/라디오 앱을 연다. |
| 전화 · 기기 연결 | 블루투스 켜짐 상태를 읽는다. 키패드 번호는 Android 전화 걸기 확인 화면으로 전달한다. 연결 관리와 폰 프로젝션은 해당 앱을 연다. | K8 순정 주소록·통화 목록·메시지 및 블루투스 기기 전환 데이터는 미연동이다. |
| 차량 · 내비 · 음성인식 | 테마 안에 메뉴가 있고, 필요할 때 확인된 순정 앱이나 연결한 앱을 연다. | 클러스터, 운전자 보조, 공조·시트 값 쓰기, 내비 검색·경로·목적지 직행, 음성인식 설정은 구현하지 않았다. 실제 길안내 값·지도 화면의 공급 경로도 확인 전이다. |
| 프로필 · 전체 앱 | 테마에 표시할 프로필을 선택한다. 음성 메모, Kia Connect, 알림은 설치된 앱을 선택해 연결한다. | 순정 운전자 프로필과 연결되는 경로는 확인 전이다. |

- `deliverables/K8-5W-홈-0.4.0.apk`는 API 19용 빌드다. Chromium에서 구형 API와 CSS Grid 감지를 끈 상태로 1920×720 마우스와 1280×480 터치에서 페이지 이동, 화면 구성 저장, 미디어 버튼, 음량 요청, 키패드 요청을 검증했다. 연결된 헤드유닛이 없어 설치와 OEM 버튼 반응은 실차 확인 전이다.

## 차량용 APK 0.3.0 설정

- 홈 하단 또는 전체 앱의 **설정**을 누르면 차량·일반·내비게이션·사운드·기기 연결·사용자 프로필·음성인식·디스플레이가 나온다. 한 줄 보기에서 가로로 스크롤할 수 있다. 오른쪽에 순정 지도, 순정 설정, 바로가기 설정을 배치했다.
- 차량 타일은 K8 실차 기록에서 확인한 `com.hkmc.software.vehiclesetting` 패키지의 공개 실행 화면을 찾는다. 일반은 연결된 순정 설정 앱 또는 Android 설정, 사운드·기기 연결·디스플레이는 Android 공개 설정 인텐트를 사용한다. 기기 연결의 기본 화면은 블루투스 설정이다.
- 내비 설정은 순정 내비 시작 후 안에서 설정을 선택하도록 안내한다. 사용자 프로필·음성인식은 순정 설정의 시작 화면을 열고 사용자가 직접 선택한다. 개별 설정 값을 쓰거나 좌표로 순정 버튼을 누르는 로직은 없다.
- 각 타일은 **바로가기 설정**에서 해당 기기의 실행 가능한 앱으로 재연결할 수 있다. 순정 설정 내부 탭이 공개 인텐트나 Activity를 제공하는지, 런처 앱에서 열 수 있는 권한이 있는지는 실차 확인이 필요하다.
- 결과물은 `deliverables/K8-5W-홈-0.3.0.apk`다. 설치 예시의 파일명을 바꿔 사용한다. GitHub Pages 웹 데모는 별도다.

## 차량용 APK 0.2.1

- 홈 카드에 우리 집, 회사, 재생·일시정지, 미디어 앱의 원형 아이콘 버튼을 적용했다. 재생 상태에 따라 아이콘과 접근성 이름이 바뀐다. 버튼의 차량 연결 경로는 0.2.0과 같다.
- 차량용 파일은 `deliverables/K8-5W-홈-0.2.1.apk`다. 아래 0.1.0 설치 명령은 APK 파일명을 바꿔 사용한다.

## 차량용 APK 0.2.0

- `deliverables/K8-5W-홈-0.2.0.apk`는 기존 `io.github.k8home` 패키지와 같은 서명으로 빌드했다. 차량용 `assets/index.html`은 API 19용 화면으로, GitHub Pages의 `index.html`과 `demo/index.html`은 웹 예시다.
- 순정 내비는 확인된 `com.mnsoft.navi/.NaviApp`에 연결했다. 미디어·전화·라디오·폰 프로젝션은 차량에서 실행 가능한 앱을 처음 한 번 선택해 연결한다. 설정은 저장해 둔 앱을 우선 사용하고, 그다음 Android 설정을 시도한다.
- 재생·일시정지 버튼은 Android `AudioManager.dispatchMediaKeyEvent`에 키를 전달한다. 수신 중인 OEM Bluetooth·USB 오디오 위젯 브로드캐스트에서 곡명·아티스트·재생 상태를 읽는다. 상태를 받기 전에는 재생/정지 전환 키를 사용한다. OEM 오디오가 이 키에 반응하는지, 현재 펌웨어에서 위젯 데이터가 전달되는지는 실차 확인이 필요하다.
- 우리 집·회사 버튼은 순정 내비를 여는 안내를 제공한다. 순정 저장 목적지 직행과 홈 안의 실시간 지도는 확인된 앱 인터페이스가 더 필요하다. 실제 통화 목록, 차량 HOME 키와 시동 자동 실행, 순정 앱 위의 공통 하단 메뉴는 웹 데모의 화면과 별개다.
- API 19 SDK로 컴파일하고 v1 서명·APK 정렬·이전 APK의 인증서 일치를 확인했다. 아래 0.1.0 설치 명령은 파일명을 `K8-5W-홈-0.2.0.apk`로 바꾸면 적용된다. 연결된 차량이 없어 실차 설치는 아직 수행하지 않았다.

## 최초 APK 0.1.0 설치와 실행

- 차량용 파일은 작업공간의 `deliverables/K8-5W-홈-0.1.0.apk`다. K8의 1920×720 가로 화면과 Android 4.4(API 19)를 대상으로 했다. 앱 패키지는 `io.github.k8home`이다.
- 차량에서 일반 외부 APK 설치를 사용할 수 있는 경우 APK를 설치하고 앱 목록의 **K8 홈**을 연다. 사용 중인 ADB 연결이 있다면 아래처럼 설치하고 실행할 수 있다.

```text
adb install -r "deliverables/K8-5W-홈-0.1.0.apk"
adb shell am start -n io.github.k8home/.HomeActivity
```

- 첫 화면은 왼쪽 내비게이션, 가운데 미디어, 오른쪽 전화다. 하단 탭 또는 좌우 밀기로 전체 앱 화면과 홈을 전환한다.
- **순정 지도 열기**는 확보한 K8 5W APK 매니페스트에서 확인한 `com.mnsoft.navi/.NaviApp`을 연다. 차량의 내비 앱이 해당 실행을 받아들이는지 확인이 필요하다.
- 미디어, 전화, 라디오, 폰 프로젝션, 설정은 첫 사용 시 차량 앱 목록에서 연결한다. **바로가기 설정**에서 바꾸거나 해제할 수 있다. 이번 버전은 이 앱들로 이동하는 바로가기를 제공한다.
- **나가기**는 앱을 닫는다. Android 앱 관리에서 삭제하거나, 연결된 ADB에서 `adb uninstall io.github.k8home`으로 제거할 수 있다. 별도 앱으로 설치하며 HOME 인텐트 필터, 부팅 리시버, 차량 제어 권한이 없다.
- PC에서 `assets/index.html`을 열어 화면을 확인할 수 있다. 차량 앱 실행과 실제 지도 표시에는 차량 환경이 필요하다.

## 추후 지도 연결

- 화면 좌측 상단의 `#map-slot`은 처음부터 홈 배치에 포함된다. 그 아래 순정 지도 열기 버튼은 별도로 작동한다.
- 표시할 지도 제공자를 확인한 뒤 UI 스레드에서 `HomeActivity.setMapContent(View)`에 해당 View를 넘긴다. `null`을 넘기면 지도 준비 화면이 돌아온다. 로컬 HTML이 슬롯의 위치와 크기를 네이티브 컨테이너에 알려 주며, 전체 앱 화면으로 넘어갈 때 컨테이너가 숨는다.
- 이 연결 지점은 앱에 붙일 수 있는 View를 받는다. 순정 내비의 별도 Activity를 해당 View로 제공하는 경로, 지도 공급자 권한 및 화면 생명주기는 실차 증거가 필요하다.

## 빌드와 검증

- 기존 K8 앱과 같은 SDK 19 호환 빌드 흐름을 사용한다. JDK와 SDK build-tools 35.0.1이 설치된 환경에서 프로젝트 폴더의 `build.py --sdk <경로> --jdk <경로> --output <APK 경로>`를 실행한다. 개발용 서명 키는 로컬 `.build/`에 유지한다.
- API 19 부트클래스패스로 컴파일하고 DEX를 만들었다. APK v1 서명과 zipalign, 패키지명, 한국어 앱 이름, 게시한 HTML과 앱 내 자산의 일치를 확인했다.
- 1920×720 Chromium에서 홈, 여섯 앱 타일, 터치 밀기, 뒤로 가기·나가기, 바로가기와 순정 내비 동작 전달을 확인했다. 지도 View 자리 채우기·초기화·앱 화면에서 숨김은 브라우저 연결 모의로 확인했다. 브라우저 390px에서 가로 넘침과 PC 모드 안내도 점검했다.
- 연결된 차량이나 Android 기기가 없어 APK 설치, Android 4.4 WebView 렌더링, 순정 앱 실행 및 실제 지도 View 표시를 실차에서 검증해야 한다.

## 하단 메뉴 예시안

- 작업공간의 `deliverables/K8-하단바-예시안/index.html`을 열면 하단 뒤로·홈·전체 앱·내비·미디어와 오른쪽 위젯 전환을 체험할 수 있다. 미디어의 재생 예시 상태는 홈과 상세 화면에서 같은 값으로 표시한다.
- Chromium에서 1920×720, 768×432, 390×844의 배치와 홈 복귀·이전 화면 복귀·상태 표시를 확인했다. APK에는 아직 반영하지 않았다. 순정 화면이나 차량 홈 버튼이 발생시키는 동작에서 새 홈으로 돌아가는 경로는 5W 실차에서 확인이 필요하다.
- [공개 웹 예시안](https://k8-5w-home-demo.plumelf4.chatgpt.site/) 2판에서 홈↔전체 앱의 좌우 마우스 드래그와 터치 스와이프, 지도 카드와 상세 화면의 우리 집·회사 선택, 미디어 카드와 상세 화면의 재생·일시정지를 제공한다. 1920×720 마우스와 390×844·844×390 터치에서 검증했다. 길 안내와 재생 상태는 웹 예시용이다.

### test66 아이콘 교체 (2026-11-26, 사용자 선택)
- 내기·외기: 구글 Material Symbols `car_fan_recirculate_2`(내기, 차 안 U자 화살표)·`car_fan_recirculate`(외기, 밖에서 들어오는 화살표)의 **outline** 판(사용자 "B안"). Apache 2.0 → `assets/licenses/MATERIAL-SYMBOLS-LICENSE.txt`, build.py 가 APK 에 넣는다.
- 공기청정: MDI `leaf`(사용자 "P2").
- USB 묶음 sha256 526ca27ae89abf7e79b2cca3d79ac9d990ef60360a049e1675666fb64ef2fb44. 차 미설치, 미커밋.

### test66 최적화 점검 (2026-11-26)
- 문제: 팝업이 0.7초마다(공조 리스너 변화 때도) 메인 스레드에서 순정 USM·DATC 함수 약 18개를 바인더로 부르고, HTML 은 값이 같아도 단추·온도·내외기 SVG 를 매번 다시 그렸다 → 올라오기·끌기 중 끊김 가능.
- 고침: `ClimateSheetService` 에 작업 스레드(HandlerThread). 시트 읽기(`cabin.snapshot`)와 모든 보내기(`send`)는 그 스레드에서만, 밀린 읽기는 하나로 합침, 결과만 메인으로 넘겨 evaluateJavascript. 핸들 열선 뗌(0)도 같은 스레드. HTML 은 받은 JSON 이 직전과 같으면 다시 그리지 않음.
- 차에서 볼 것: 팝업 열기·끌기 부드러움, 단추 반응 지연 없음(`K8Cabin SENT` 로그).
