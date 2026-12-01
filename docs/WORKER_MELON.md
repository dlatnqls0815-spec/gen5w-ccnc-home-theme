# 멜론·지니 실차 보고 7건 (Claude 작업 기록, 2026-12-02)

기준 커밋 a51eef6(test97). 버전(versionCode/versionName, build_nemesis.py)은 건드리지 않음.
근거는 private/ 의 순정 덤프(커밋 안 함): `oem/musicstreaming/MusicStreaming.dump.txt`(HKMC_MusicStreaming, odex 라 빠른 호출은
이름이 안 보임), `oem/launcher/Launcher_WP3.dump.txt`(UTF-16), `oem/splitscreen/ss.dump.txt`, `oem/automotive.dump.txt`,
`vehicle/capture-20261122-061237/apps/com.daudio.app.musicstreaming/HKMC_MusicStreaming.apk`(aapt 로 매니페스트·리소스).

## 찾은 근거

### 1. 재생/일시정지 아이콘
- 순정 위젯 송신기 `com.daudio.app.musicstreaming.c.b`(WidgetSender.java): `send(int flags)` → `aF(flags)` 가 깃발이 선 항목만 넣는다
  (덤프 451174~451280). 깃발: 1 artwork_raw_image, 4 filename, 0x20 color, 0x40 invisible, 8 audio_current_time, 0x10 audio_total_time,
  0x2000 playstate, 0x200 artist_name(`c.a` A~H, 450900~451040).
- 값을 넣는 메서드는 `aD(String)`=가수(0x200), `aE(int)`=playstate(0x2000), `d(String,boolean)`=곡·색(0x24), `r(int,int)`=시간(0x18) 뿐.
  **artwork(nj)·invisible(nl) 을 채우는 메서드가 없다** → 멜론·지니 방송의 artwork_raw_image 는 늘 비어 있고 invisible 은 늘 false.
- 재생 중 1초마다 오는 시간 방송(깃발 0x18)에는 playstate 가 없다. 전체 값은 `widgetUpdate`(서비스 `ed()`, 139634) 에서만 함께 간다
  (곡 이름이 있을 때 `aE(플레이어 상태)` 포함). `com.hkmc.request.widgetupdate` 를 받으면 이것을 다시 보낸다(430757).
- 순정 런처 MelonMusicView(`com.android.launcher3.view.b.bm`, launcher 덤프 150300~150500, 150674~150770): `getIntExtra("playstate", 1)`,
  1 이면 `split_ic_pause_nor`(=재생 중), 2·3 이면 표시 지움(clearState), 그 밖(0)이면 `split_ic_play_nor1`(=일시정지).
  (리소스 이름은 Launcher_WP3.apk aapt: 0x7f0205d7 split_ic_pause_nor, 0x7f0205d8 split_ic_play_nor1.)
- 결론: playstate 는 정수, 1=재생, 0=일시정지. 누른 뒤 순정이 playstate 를 바로 다시 보내지 않으면 우리 화면은 시간 방송마다
  이전 값(Java StockMedia.playing)을 다시 받아 HTML 의 낙관적 전환이 되돌아간다 → 아이콘이 안 바뀌는 것처럼 보인다.

### 2. 멜론·지니 조작 때 잠깐 뜨는 순정 옆 팝업
- 순정 분할 앱 SplitScreenViewMusicStreaming(`com.mobis.splitscreen.right.p.j`, ss 덤프 343253~351815, 태그 SSMusicStreaming)이 띄우는
  RightSideOsd(OSD_TYPE_MEDIA). 이 뷰가 받는 방송은 Driver_Talk, BT 통화 상태, `com.android.launcher3.PAGE_CHANGED`, VR_START, VOICE_MEMO 뿐.
- `ACTION_SPLITSCREEN_CONTROL`(+EXTRA_SPLITSCREEN_CONTROL_CANCEL_OSD) 은 SplitScreenViewBTAudio(`v.a`, 454575) 만 받는다 →
  지금 멜론·지니에 보내던 취소 방송은 효과가 없었다.
- 실차 로그(private/logs/car-live-2026-12-01.txt 22:20): `SSMusicStreaming: [onReceiver] current page == 0 -> SS OSD canceled`,
  순정 멜론 서비스도 같은 방송에 `clearSplitOsd`. → 홈 0쪽 방송(MediaKeys.homePageZero)이 멜론·지니 팝업을 닫는 길.
- (참고) 프레임워크 `com.hkmc.split.media.SplitMusicStreamingManager.setSplitMusicStreamingOsd(boolean)` 도 있으나 새 바인더 송신이라 쓰지 않음.

### 3. 앱 열기
- HKMC_MusicStreaming 매니페스트(aapt): `MELONSTREAMING_SHORTCUT`·`GENIESTREAMING_SHORTCUT`·`MUSICSTREAMING_SHORTCUT` 은
  리시버가 아니라 **서비스 `.MusicStreamingService`(exported, 권한 없음)의 intent-filter** 다. 리시버(MusicStreamingReceiver)는 BOOT·VIT_* 만.
- 서비스 `b(Intent)` = `[receiveShortcutFromModeManager]`(135880~136120): EXTRA_SHORTCUT_REASON·RUNNING_STATE·RESTOREMODE_REASON·
  EXTRA_SAME_MODE 를 읽고 계정 연결·활성 확인 뒤 모드 0x83/0x84 로 바꾼다. 순정 ModeManager 상수 ACTION_SHORTCUT_MELON_STREAMING 등
  (automotive 덤프 655582~655750). → startService(바로가기 액션, 컴포넌트 지정)으로 연다(라디오 FM1_SHORTCUT 과 같은 방식).

### 4. 재생 목록
- 매니페스트에 provider 없음, 서비스 onBind 는 같은 프로세스용 Binder(`aL`, 433046) 뿐(AIDL 없음).
- `VIT_NOTI_AV_PLAY_LIST_VIEW`·`VIT_NOTI_AV_PLAY_TRACK_NUMBER`·`RANDOM_CONTROL`·`REPEAT_CONTROL`·`PLAY_CONTROL` 은 매니페스트에만 있고
  dex 안에 그 문자열을 비교하는 코드가 없다(리시버는 바로가기 3개와 VIT_NOTI_AV_MODE_CHANGE 만 처리, 118342~118830).
- 위젯 방송에도 목록 항목이 없다. 재생 목록은 앱 내부 DB(getPlayListFromDB)·멜론/지니 서버(/mss/myplaylist/req)에만 있다.
- 분할 화면 상태(MusicStreamingSplitStatus: 곡·가수·시간·재생·표지·가사)에도 목록은 없다.
- **결론: 밖에서 지금 재생 목록을 읽거나 항목을 골라 틀 API 가 없다.** (가짜로 만들지 않음)

### 5. 하단바 재생 팝업 표지
- 위 1 대로 멜론·지니 위젯 방송에는 표지 바이트가 없다(송신기에 표지 값을 넣는 곳이 없음). 순정 표지는 분할 화면용
  MusicStreamingSplitStatus.mAlbumArt 로만 가고, 그 값을 읽을 getter 는 ISplitServiceManager 에 없다.
- 그래서 멜론·지니 표지는 온라인 검색(OnlineCoverArt)뿐. 시트가 열릴 때 표지가 비어 있으면 다시 찾게 한다.

### 6·7. 랜덤·반복, 진행 위치 이동(seek)
- 순정 앱 안에서만(MainBtn Repeat / MainBtn mShuffle, setSeekTo·startSeeking). 밖에서 받는 길: 바로가기 서비스, 위젯 요청,
  ModeManager 키(onKeyForService: SEEK_UP/DOWN=곡 넘김·길게 누르면 빨리 감기, TUNE 노브) 뿐. 랜덤·반복 키·절대 위치 이동 API 없음.
- 위젯 방송에도 랜덤·반복 값이 없다(런처는 repeat/shuffle 을 읽지만 멜론 송신기는 안 보냄).
- **결론: 랜덤·반복 읽기/바꾸기, 진행 막대로 위치 이동은 밖에서 할 수 없다.**

## 바꾼 것

### StockMedia.java
- 멜론·지니 playstate 를 정수로 읽음(1 재생, 0 일시정지, 2·3 등은 앞 상태 유지) — `streamPlayState`.
- 누른 순간의 예상 상태를 프로세스 전체가 공유(`notePlayPress`, `withPlayHint`, `reconcileStreamPlaying`):
  순정 playstate 가 오면 그 값으로 맞추고 예상을 지움, 곡이 바뀌면 지움, 예상이 "멈춤"인데 1.5초 뒤에도 재생 시간이 0.4초 이상
  앞으로 가면 재생 중으로 바로잡음, 예상이 없을 때도 시간이 앞으로 가면 재생 중.
- 멜론·지니가 빈 filename 을 보내면 지금 곡을 지우지 않음(지우면 뒤 방송이 모두 버려져 상태·표지가 다음 곡까지 사라짐).
- 차 확인용 로그 `K8Media melon keys=[...] playstate=..`: 항목 조합·playstate 값이 바뀔 때만 한 줄(표지 바이트는 안 찍음).

### StockTransport.java / HomeActivity.java / NavBarService.java
- `play()` 에서 `StockMedia.notePlayPress`. 홈(sendMediaKey)·하단바/시트/분할(action "play")은 누르자마자 `withPlayHint()` 로
  Java 상태를 바꿔 화면에 바로 보냄. 홈은 멜론·지니일 때 0.7초 뒤 `com.hkmc.request.widgetupdate` 한 번(하단바는 원래 0.7초 refreshMedia).
  순정 widgetUpdate 는 곡이 있으면 playstate 를 함께 보내므로 실제 상태로 맞춰짐.

### MediaKeys.java
- 멜론·지니 팝업 취소를 `CANCEL_STREAM`(홈 0쪽 방송만)으로: 창 처음 0.6초는 0.2초마다, 그 뒤 0.6초마다(2.5초 창에서 약 7번).
  분할 취소 방송(블루투스 뷰 전용)은 멜론·지니에 더는 보내지 않음. 블루투스·USB·프로젝션·라디오·자연의 소리는 그대로.

### StockApps.java
- `openPlayer("melon"/"genie")` → `openStreaming`: 미디어 작업 스레드(MediaWork.HANDLER)에서
  `startService(MELONSTREAMING_SHORTCUT / GENIESTREAMING_SHORTCUT, 컴포넌트 com.daudio.app.musicstreaming/.MusicStreamingService)`.
  1.5초 뒤 앞 화면이 com.daudio.app.musicstreaming 이 아니면 예전처럼 MelonActivity/GenieActivity → MainActivity → 미디어 순으로 직접 엶.
  startService 가 거절되면 바로 직접 엶. 로그 `K8StockApps melon shortcut sent=..`, `streaming shortcut did not open the player`.

### MediaCoverController.java / NavBarService.java
- `retryIfMissing(media)`: 재생 시트가 표지 없이 열리면 지금 곡의 온라인 표지 검색을 한 번 더(검색 중 쉬머 표시).
  (멜론·지니 위젯 방송엔 표지가 없어 온라인 검색만 가능 — 위 근거 1·5.) 머리 주석의 "멜론·지니 방송 표지"도 바로잡음.

### 하지 않은 것 (못 하는 것)
- 4 재생 목록: 밖으로 내보내는 API 가 없어 화면에 만들지 않음(가짜 목록 없음). 왼쪽 "재생 목록" 탭은 지금처럼 지금 곡 카드, "앱 열기 ›" 로 순정 목록.
- 6 랜덤·반복: 읽을 값(방송)도, 바꿀 명령도 없음 → 시트의 랜덤·반복 칸은 멜론·지니에서 계속 숨김(-1).
- 7 진행 막대 위치 이동: 순정 setSeekTo 는 앱 안에서만. 밖에서는 SEEK 키 길게 누르기(빨리 감기)뿐이라 절대 위치 이동 불가 →
  멜론·지니 진행 막대는 표시만. 블루투스·USB 는 원래 동작 그대로(바꾸지 않음).
- `SplitMusicStreamingManager.setSplitMusicStreamingOsd(false)` 는 새 바인더 송신이라 승인 없이 쓰지 않음(홈 0쪽 방송으로 충분한지 먼저 차에서 확인).
- 버전(AndroidManifest·build_nemesis.py)은 지시대로 그대로. 도우미 변경 없음. HTML 변경 없음.
- 알려진 한계: MediaWork 는 같은 키 명령을 하나로 합치므로 아주 빠른 두 번 누름이 키 한 번으로 갈 수 있다(HTML 은 250ms 연타 제한).
  이때 예상 상태가 틀려도 0.7초 뒤 위젯 다시 받기에서 순정 playstate 로 맞춰진다.

## 검증
- `python build.py --sdk ... --jdk ... --output %TEMP%\k8m\melon-test.apk` 통과(컴파일·dex·서명).
- `python tools/c30_check.py assets/index.html assets/navbar.html assets/media_sheet.html assets/split_panel.html` 0곳.

## 차에서 볼 것 (멜론·지니가 통신되는 곳에서 한 번에)
1. 재생 중 홈 미디어 화면·하단바 시트·분할 칸에서 ▶/⏸ 를 몇 번 눌러 아이콘이 바로 바뀌고 1~2초 뒤에도 그대로인지.
   `adb logcat -s K8Media K8StockApps K8HomeKeys K8HomePopup` 의 `melon keys=[...] playstate=` 줄로 순정이 보내는 값 확인
   (일시정지 때 0 이 오는지, 2·3 이 오는지). 다른 값이면 streamPlayState 를 그 값에 맞출 것.
2. 멜론·지니 곡 넘김·재생/일시정지 때 순정 오른쪽 팝업이 안 보이는지(또는 0.2초 안에 닫히는지). 순정 로그 `SSMusicStreaming ... SS OSD canceled`.
3. 미디어 화면·시트의 "멜론 앱 열기"/"지니 뮤직 앱 열기" → 순정 앱이 열리는지, 로그 `shortcut sent=true` 뒤 `did not open` 이 찍히는지.
4. 하단바 → 재생 팝업을 열었을 때 표지가 나오는지(온라인 검색이라 통신 필요, 로그 `online cover hit`).
5. (확인만) 랜덤·반복 칸이 멜론·지니에서 안 보이는지, 진행 막대가 시간만 따라가는지.
