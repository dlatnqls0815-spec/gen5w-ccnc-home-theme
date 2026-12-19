# K8 ccNC 홈 테마 · 프로젝트 전체 정밀 검수 및 6대 영역 개선 로드맵 (2026-12-19)

> **기준 버전**: 홈 테마 `1.0.111` (versionCode `339`) + 선택 분할 모듈 `1.0.61`  
> **조사 범위**: 저장소 전체 소스(`src/` 72파일 40,642줄 · `helper/` 5파일 5,120줄 · `assets/` 203파일 28,817줄 · `res/` 114파일 · `tools/k8_split/` 58파일 6,400줄) 및 로컬 참고 원본(`private/new-gen-theme` v1.3.22 · `private/blackr-split` v1.0.3 · `private/blackr-theme` v1.0.4 · `private/hmg-k8-ref` v1.1.0)  
> **작성 원칙**: 실제 코드·파일·라인·실측치 기반. 직접 확인하지 못한 실차 동작·펌웨어 매핑은 **미확인**으로 명시. 차량 제어 방식 변경 및 실차 설치는 사용자 사전 승인 후 진행.

---

## 핵심 요약 (한눈에 보기)

| 영역 | 핵심 진단 | 최우선 조치(Next Step) |
|---|---|---|
| **① 깃허브 원본 대비** | `new-gen-theme` v1.3.22의 알림·음량·공기청정·음성은 선별 이식됐으나, `StockClimateFeed`(Binder 생존 감시·fast-poll)·`RearDefogFeed`(BCM 초기값)·커스텀 공조바·패널 우선순위 정책 코어는 미재사용 | `StockClimateFeed`의 Binder 재연결/안전 로직을 통합 공조 계층에 차용 (차량 제어 방식 변경은 사전 승인) |
| **② 공조 제어 통합** | 상태 읽기 **8개 경로(최대 7중 DATC 리스너)**·제어 쓰기 2곳 중복. `unit`/`blower`/`intake` 단위 불일치로 실제 표시 오류(`index.html:12839` `'값 2'`, `ClimateRailView` 폴백 오차) 및 공조바↔시트 간 타이머 취소 누락 확인 | 단일 `ClimateState` + `ClimateController`(SSOT)로 `StockClimate`·`StockCabin` 통합, `ClimateRailView`·`ClimateSheetService`·`NavBarService` 단순화 |
| **③ 지도 성능/메모리** | **P0** `Map2dData.close()` vs `routeWorker` 레이스, `destComputing` 덮어쓰기. **P1** `loadCorridor()` 무캐시 144타일 재로딩(~20~30MB GC churn + `raf` 락 경합), `decode()` 라벨당 배열 할당. `korea-1079c.pack`(164.1 MiB) 중 도로 46.8%·건물 18.1%·면 17.0% | P0 레이스 즉시 수정 → 도로 전용 소규모 타일 캐시·`decode()` 제로할당 → 경량 지도팩은 **기존 팩과 분리 비교** 원칙으로 실험 |
| **④ 화면 겹침/Z-order** | **치명적 안전 역전**: 홈에서 연 전체 `ClimateSheet`(`2010`)와 AVM 폴링 시 전체 시트/퀵시트가 후방카메라(`2035`, 층 20) 위를 덮을 수 있음. 앱 9개 창이 `2010` 한 층에 몰려 `bringToFront()` 6곳 분산, 통화 중 시트/모듈 알림(`2046`) 역전, 공기청정·일반 알림 `y=95` 충돌 | 단일 `OverlayCoordinator`(6단계 우선순위·원자적 후방/통화/화면꺼짐 컷오프) + `CallPopupHost` 크로스프로세스 상태 공유 |
| **⑤ 자동 반복 검수** | 정적·단위·단일 기능 에뮬레이터 도구는 우수하나, **공조+내비 동시 자동 스크립트 0개**, 시동/재부팅·분할 연속 토글·실시간 주야간·복합 경합·장시간 멀티서비스 통합 소크 부재 | `tools/emu_scenario_suite.cjs` 통합 시나리오 자동 반복 검수기 신설 (공조+내비·분할 반복·통화·주야간·후방 컷오프·통합 소크) |
| **⑥ 전체 코드 정리** | `assets/icons/` 11개(767.6 KB) + `touch-beep.mp3`(3.7 KB) **완전 미사용**, `StockVehicle` `HandlerThread` **영구 누수**, `HandlerThread` 28개 난립, 3대 거대 파일(`index.html` 18,308줄·`HomeActivity` 4,513줄·`NavBarService` 4,356줄) 동시 수정 충돌 빈발, `ClimateRailView` 차량 옵션 미가드 | P0 누수/미사용 파일 정리 → 공용 유틸(`WebViewBridge`, `UsbMounts`, `ThemePalettes`) 추출 → 거대 파일 책임 분리 |

---

## ① 깃허브 원본 대비 차이 및 재사용 가능 항목

### 1.1 참고 원본 현황 및 구조 차이
| 원본 저장소 | 로컬 기준 | K8 저장소 활용 현황 |
|---|---|---|
| `neev-c5g/new-gen-theme-for-5w` | `private/new-gen-theme` (`8a15fb6`, v1.3.22) | `K8PopupGuard`, `VoiceSkin`/`VoiceSceneGate`, `notice/*`(알림·연결·음량·공기청정) 선별 이식 |
| `neev-c5g/custom-split-widgets-5w` | `private/blackr-split` (`dc00544`, v1.0.3) | `tools/k8_split/build.py` + `overlay.py` 선택 분할 모듈(`1.0.61`)의 베이스 |
| `b-lack-kr/ccnc-theme-for-5w` | `private/blackr-theme` (`2a012d1`, v1.0.4) | 하단바 참고용(K8은 자체 `NavBarService` 사용, 선택 USB에서 제외) |
| `Open-HMG/HMG-API` | `private/hmg-k8-ref` (`81d9864`, v1.1.0) | 선택 확장팩 런타임·차량 명령 카탈로그 참고 |

- **구조 차이**: 깃허브 원본은 순정 런처를 유지한 채 모든 UI를 HMG-API 훅으로 주입하는 방식이고, K8 프로젝트는 **HMG-API 없이 동작하는 독자 홈 런처 + 하단바 + 공조 시트/레일**을 기본 제공하며 분할 위젯·순정 팝업 교체만 선택 확장팩으로 분리합니다.

### 1.2 아직 미반영·재사용 가치가 높은 항목
| 구분 | 원본 위치 (`private/new-gen-theme`, `private/hmg-k8-ref`) | K8 현황 및 차이 | 재사용 방안 / 제약 |
|---|---|---|---|
| **공조 피드 안정화 패턴** | `split/app/.../climate/StockClimateFeed.java`, `RearDefogFeed.java` | K8 `StockCabin`에 Binder 생존 체크(`isBinderAlive`) 재연결·100ms fast-poll·`pendingOutlet`·`OFF_REQ(51)` 변환·BCM `mDefoggerState` 초기값 읽기 부재 | **즉시 재사용 추천**: II영역 통합 `ClimateController` 설계에 내부 패턴 흡수(기존 차량 제어 경로 변경 시 사용자 승인 선행) |
| **사이드 공조바 확장 항목** | `split/app/.../climate/ClimateRail.java`, `RailApps.java` | K8 `ClimateRailView`는 고정 항목(온도·시트·풍량·풍향·AUTO·A/C·WAM·핸들). 사용자 선택 배치(`selectedIds`), `HEAT`/`SYNC`/`FRONT`/`REAR`/`INTAKE`/`AIR`/미디어/Apps 미지원 | **높음**: 통합 `ClimateController` 구축 후 공조바 항목 커스터마이징·미지원 옵션 숨김 적용 |
| **열선·통풍 사이드 카드 연결** | `split/app/.../climate/ClimateCard.java`, `src/.../WarmerBar.java` | K8 `ClimateSheetService.toggleSide()`(`climate_sheet.html?side=1`) 구현돼 있으나 `ClimateRailView.java:213` 호출부가 끊겨 **고아 상태** | **높음**: `WAM` 버튼/온도 탭과 재연결하거나 불필요 시 정리 결정 |
| **패널 소유권·리스 정책 코어** | `split/src/kr/blackr/split/core/` (`ClimatePanelOwnership`, `ClimateRailRestore`, `PanelLeaseCoordinator`) | K8은 `NavBarService`·`ClimateSheetService`·`K8NoticeBridge`에 흩어진 boolean 플래그로 관리 | **높음**: IV영역 `OverlayCoordinator` 설계 시 순수 Java 상태머신+JVM 단위테스트 패턴 재사용 |
| **분할 위젯 추가 종** | `split/app/.../compass/CompassWidgetService.java`, `stock/Stock*WidgetService.java` | 나침반·순정 위젯 래퍼(달력·스포츠·디지털 액자 등) 미이식 | **중간**: 표준 `WidgetProtocol` 구조라 선택 확장팩에 추후 추가 가능 |
| **음성 답변 카드 / CarPlay 오버레이** | `VoiceAnswerWindow.java`, `ProjectionOverlay.java`, `CarPlayControlBridge.java` | K8 `VoiceSkin`에서 답변 카드 의도적 제외, CarPlay 위 분할 미지원 | **제약(미확인)**: `CarPlayControlBridge`는 아이오닉5 DiPO odex MD5에 고정돼 있어 K8 펌웨어 검증 필요(**미확인**) |
| **외기차단 알림(`AirBlockNotice`)** | `split/hook/.../AirBlockNotice.java` | `SMART_VENT`만 동작, 터널/와셔액 미이식 | **제약(미확인)**: 내비 송신 훅(`air_notice_host`)이 깃허브 공개 소스에 없음 |
| **차량제어 확장 후보** | `hmg-k8-ref/docs/vehicle-commands.md`, `catalog/*` | 앰비언트(`setSMLRGB`), 외기온 기반 시동 자동 열선/통풍, 소스별 음량 기억, 12V 배터리 감시 미보유 | **승인·실차 확인 필수**: K8(`GL3`) 펌웨어 매핑 **미확인**, 차량 제어 쓰기이므로 반드시 사용자 승인 후 별도 단계 진행 |

> **미확인 항목**: `1.0.106~1.0.108`에 이식된 `VolumePanelHook`, `AirCleaningNotice`, `StockNoticeRelay/Host`, `ConnectedOsdHook`은 PC·에뮬레이터 훅랩(30/30)만 통과했으며 **K8 실차 동작은 미확인** 상태입니다.

---

## ② 공조 제어 통합 설계 (Single Source of Truth)

### 2.1 현재 분산 구조 진단
현재 공조 상태 읽기는 **8개 독립 경로**로 흩어져 있으며, 지도·분할날씨·공조바·공조시트·날씨위젯이 겹치면 한 앱 프로세스에서 **DATC 리스너가 최대 7개까지 중복 등록**됩니다.

| 소비자 | 사용 클래스 | 스레드 / 갱신 주기 | 스키마(단위) |
|---|---|---|---|
| `HomeActivity` | `StockClimate` #1 | `MediaWork` 푸시 | `unit 1=℃/2=℉`, `blower 2..9`, `intake 1=내기/2=외기` |
| `NavBarService` (분할 날씨) | `StockClimate` #2 | `MediaWork` 푸시 | 위와 동일 |
| `WeatherWidget` (HMG 위젯) | `StockClimate` #5 | `MediaWork` 푸시 | 위와 동일 |
| `NavBarService` (사이드 공조바) | `StockClimate` #3 + `StockCabin` #1 | `stockStateHandler` **1000ms 폴링** + 명령 후 350ms | `StockCabin`: `unit 0=℃/1=℉`, `blower 0..8`, `intake 1=내기/0=외기` |
| `ClimateSheetService` (시트/카드) | `StockClimate` #4 + `StockCabin` #2 | `K8ClimateSheet` **700ms 폴링** + 명령 후 350ms | `StockCabin` 스키마 |
| `StockVehicle` (진단/설정) | `TMUManager`/`BCMManager` | `K8StockVehicle` **6000ms 폴링** | 좌석·핸들 원본 int |

### 2.2 코드에서 확인된 실제 결함 4건
1. **내외기 표시 버그 (`assets/index.html:12839`)**: 설정 화면이 `StockClimate` 원본(`1=내기, 2=외기`)을 받는데 `{0:'외기', 1:'내기 순환'}`으로 해석해 외기 모드에서 `'값 2'`로 오표시됩니다.
2. **공조바 폴백 단위 오인 (`ClimateRailView.java:167, 643`)**: `cabin` 누락 시 `StockClimate`로 폴백하는데, `StockClimate`의 `unit=1`(섭씨)을 화씨로 오인하고 `blower 2..9`를 `0..8`로 오인해 1단 어긋납니다.
3. **공조바↔시트 간 비동기 취소 누락 (`StockCabin.java:27-35, 706`)**: `frontDefogSeq`/`rearDefogSeq`/`wheelState`가 인스턴스 필드여서, 시트에서 `frontDefog`를 누른 직후 공조바에서 `OFF`/`AUTO`를 눌러도 시트 인스턴스가 예약한 1.5초 뒤 VR 풍향 보정이 취소되지 않고 재전송될 위험이 있습니다.
4. **죽은 코드 및 고아 UI**: `StockCabin.useDatc(climate.manager())`는 비동기 바인딩 전 `null`이 넘어가고 내부에서 쓰이지도 않으며, `ClimateSheetService.toggleSide()`는 호출부가 0곳입니다. `HomeActivity.java:3661`과 `assets/index.html:13223`에는 구 공조바 폭 `76px` 문구가 잔존합니다(실제 `94px`).

### 2.3 통합 공조 관리 계층 목표 설계
```
[단일 차량 드라이버 · 전용 HandlerThread "k8-climate"]
  ClimateController (프로세스 싱글톤 · Single Source of Truth)
   ├─ 구독 스코프(Scope)별 참조 카운트(refCount):
   │   · WEATHER_ONLY (홈/분할날씨/날씨위젯) → DATC 리스너 1개만 유지 (BCM/VR/USM 폴링 안 함)
   │   · RAIL / FULL_SHEET (공조바/공조시트) → DATC + BCM + VR + USM 활성
   ├─ 단일 정규화 불변 스냅샷 ClimateState:
   │   · unit: 0=℃ / 1=℉ 통일, blower: 0..8 통일, intake: 0=외기 / 1=내기 통일
   │   · 낙관적 캐시(pendingMode, frontDefogIntent) 및 시퀀스 카운터 중앙 관리
   ├─ 단일 제어 진입점 dispatch(action, value):
   │   · ClimateSheetService.send() + NavBarService.handleClimateRailAction() 중복 제거
   │   · 명령 직후 2초간 150ms fast-poll 후 유휴 주기 복귀 + isBinderAlive() 자동 재연결
   └─ 상태 해시 변경 시에만 메인 스레드 구독자(ClimateRailView, ClimateSheetService, HomeActivity, WeatherWidget)에 푸시
```
- **승인 원칙**: 기존 `StockCabin`이 실차에서 검증 완료한 Binder/USM/VR 송신 규격 자체는 **임의 변경하지 않고** 내부 구조만 통합합니다. `RearDefogFeed` 등 신규 API 경로 도입이 필요할 경우 별도 사용자 승인을 받습니다.

---

## ③ 지도 성능 / 메모리 우선순위 진단

### 3.1 코드·구조 병목 진단 (우선순위 순)
| 등급 | 항목 | 코드 근거 | 증상 / 영향 |
|---|---|---|---|
| **P0** | **`Map2dData.close()` vs `routeWorker` 레이스** | `Map2dView.java:525-549, 715-732`, `Map2dData.java:111-113` | `setData()`/`release()` 시 `worker`가 `d.close()`를 실행하는 동안 `routeWorker`가 `Map2dDestRoute.compute()`로 `d.load()`를 호출하면 `RandomAccessFile` 닫힘으로 최대 144회 `IOException`·경고 폭주 (`close()`도 `synchronized(raf)` 미보호) |
| **P0** | **`destComputing` 플래그 덮어쓰기 레이스** | `Map2dView.java:1601-1645` | `immediate=true` 요청이 끼어들 때 이전 요청의 UI 콜백이 `seq != destReqSeq` 검사 전 `destComputing = false`를 실행해 후속 탐색이 중복 큐잉될 수 있음 |
| **P1** | **`loadCorridor()` 무캐시 144타일 재로딩 + GC** | `Map2dDestRoute.java:253-294`, `Map2dData.java:129-165` | 재탐색마다 최대 144타일(서울 `12×12` 실측: 압축 3.59MB→해제 4.95MB, 도로 32,065조각)을 매번 `new Inflater()` + 배열 확장으로 전부 풀고 `areas` 스킵. 단일 재탐색당 ~20~30MB GC churn + `synchronized(raf)`가 렌더 스레드 `k8-map2d`를 블로킹 |
| **P1** | **라벨 디코드·그래프 빌드 과다 객체 할당** | `Map2dData.java:253-255`, `Map2dRoute.java:111-133`, `Map2dView.java:1774-1970` | `Map2dData.decode()`가 모든 라벨마다 `int[2]` 배열 할당(서울 9타일 기준 8,497개 garbage). `Map2dRoute.build()`가 정점마다 `Long` 박싱 + `graphCache` 내부 `ArrayList` 미정리. `render()`가 매번 `Path` 최대 19개·`HashSet<Integer>` 재생성 |
| **P1** | **Base Bitmap·색인 상주 메모리** | `Map2dView.java:70, 1691, 1753`, `Map2dData.java:80-93` | Base `RGB_565` 최대 `2048×2048 × 2 = 16MB`(일반 홈 카드 ~9MB), `setData()` 시 기존 비트맵 `recycle()` 누락. 전국 133,381타일 색인 `2.67MB` 상시 상주 + `MAX_TILES=24` 캐시 |
| **P2** | **UI 스레드 프레임·주기 할당** | `Map2dView.java:1410-1443`, `Map2dDestRoute.java:588-615`, `MapMotionView.java:433, 881-930` | `keepRouteClear()` 최대 160개 `RectF`를 매 프레임 선형 스캔, `stillMatchesStock()`이 2초마다 UI 스레드에서 배열 할당, `MapMotionView`가 매 드로우 `new TextPaint`/`new RectF` 할당 |

### 3.2 지도팩(`korea-1079c.pack`) 실측 구조 및 용량 경량화 분리 비교 원칙
현재 전국 지도팩 `private/map2d/korea-1079c.pack` 실측: **164.14 MiB** (172,113,970 B · 133,381타일 · zoom 15 · 색인 2.54 MiB · 페이로드 161.60 MiB · raw 추정 192.2 MiB).
- 기존 팩 대비 증가분: 기본 도로/건물(`148.64 MiB`) → +수계/바다(`+3.03 MiB`) → +상가정보(`+12.47 MiB`).
- 섹션별 비압축 비중(25% 균등 샘플 실측): **도로 46.8%** · **건물 18.1%**(-29.6 MiB) · **면(숲·공원·물) 17.0%**(-30.5 MiB, 중 숲 `AREA_FOREST` 단독 -20.4 MiB) · **문자열표 12.8%** · **라벨 5.3%**(`L_OTHER` 가게 점이 전체 라벨의 79.1%).

> **분리 비교 필수 원칙**: 용량 경량화 실험은 기존 `korea-1079c.pack`을 덮어쓰지 않고 **별도 팩 파일(예: `korea-lite-*.pack`)로 분리 빌드**하여 ① 용량(MiB) ② `RouteSim`(866회) 및 실차 2로그(`eval_java_reallog`) 경로 정확도 ③ 에뮬레이터 렌더 시간·메모리(PSS/Dalvik) ④ 주요 도심(서울·포항·부산) 육안 시인성을 1:1 비교한 뒤 채택 여부를 결정합니다.

**경량화 비교 우선순위**:
1. **도로 단순화(교차점 보존 필수) + 좌표 양자화(v2 포맷 검토)**: 현재 `map2d_build.py`에서 건물·면은 단순화하지만 도로는 미적용 + 1.49cm 정밀도 varint(zlib-6과 zlib-9 차이 0.0 MiB 확인).
2. **비주요 도로 필터링**: `cls=6(service)` + `cls=7(pedestrian)`가 도로 조각의 25.4%(-18.7 MiB). 시종점 A* 연결률과 분리 비교.
3. **산림(`AREA_FOREST`, -20.4 MiB) 단순화 및 전체 바다 타일(~37,436개, 전체 타일의 28%, 색인 RAM ~750 KB) 정리**.
4. **타일 내부 섹션 오프셋 헤더(포맷 v2)**: `roadsOnly=true` 시 건물·면·라벨 압축 해제/스킵 자체를 생략해 A* I/O·GC 대폭 절감.
5. **무명 극소형 건물 컷오프 / 상가 라벨 격자 확대(`SG_CELL` 30m→60m)** 비교.

> **미확인 항목**: 실차(KitKat Dalvik)에서의 24타일 캐시 실측 RSS/힙 덤프 및 `Map2dDestRoute.compute()` 실차 소요 시간은 미확인(에뮬레이터 1.0.111 E2E에서는 53~241ms 측정).

---

## ④ 화면 겹침 / Z-order 공통 우선순위 관리 현황

### 4.1 6단계 표준 우선순위 vs 현재 실제 WindowManager 층 매핑
표준 목표: **① 안전/차량경고 > ② 전화/중요알림 > ③ 사용자 조작 팝업 > ④ 상하단/사이드바 > ⑤ 지도/미디어/분할 > ⑥ 배경**

실차 K8(`android.policy.odex`·`dumpsys window` 기반) 물리 층 순서:
`TYPE_PHONE(2002, 층 3)` < `OEM 후방카메라(2035, 층 20)` < `OEM 순정 분할(2045, 층 21)` < `TYPE_SYSTEM_ERROR(2010, 층 21~24)` < `OEM 분할 손잡이(2026, 층 24)` < `OEM 음량(2037)` < `OEM OSD/알림/음성(2046, 층 34)`

### 4.2 코드 전수 조사로 확인된 치명적 역전·충돌 5건
1. **[안전 역전 · 최우선] 홈에서 연 전체 공조 시트(`ClimateSheetService`)의 후방카메라 전면 차단 위험**:
   - `HomeActivity.java:3709`에서 `ClimateSheetService.open()`을 열 때 `NavBarService`는 정지 상태입니다. 그런데 `ClimateSheetService`와 `HomeActivity` 모두 `REARVIEW_ON`/`ACTION_SCREEN_OFF` 리시버가 없어, 홈에서 공조 팝업을 연 채 후진(R)/AVM 진입 시 `1920×720` `TYPE_SYSTEM_ERROR(2010)` 창이 후방카메라(`2035`, 층 20)를 완전히 가릴 수 있습니다.
2. **[안전 역전 · 최우선] AVM 폴링 감지 경로에서 전체 공조 시트·퀵 시트 미정리**:
   - `NavBarService.java:1345-1356`에서 `StockRadio.rearViewOn()` 감지 시 `detach()`(`L3675`)를 호출하지만, `detach()`는 `ClimateSheetService.closeSide()`만 부르고 전체 `ClimateSheetService.closeIfShown()` 및 `QuickSheetService.closeIfShown()`을 호출하지 않습니다(`REARVIEW_ON` 브로드캐스트 경로 `L387-388`에만 존재).
3. **[안전 지연] 모듈 알림(`2046`, 층 34) 500~750ms 잔류 및 `VoiceSkin`(`2046`) `onPause` 잔류 위험**:
   - `K8NoticeBridge.java:74-87, 110-120`은 방송이 아닌 500ms 워커 폴링 + 250ms UI 루프로 후방카메라를 감지해 최대 0.75초간 층 34 배너가 카메라 위에 남습니다. `VoiceSkin.java:200-212`는 `onPause()`에서 오버레이를 내리지 않고 `onStop()`까지 유지합니다.
4. **[전화 역전] 앱 9개 창 `TYPE_SYSTEM_ERROR(2010)` 과밀 및 통화 중 시트/모듈 알림 역전**:
   - ② 전화(`CallBanner`/`SplitCall`), ③ 팝업(`ClimateSheet`/`QuickSheet`/`MediaSheet`/`VoiceOverlay`), ④ 바(`NavBar`/`ClimateRail`), ⑤ 분할(`SplitPanel`) **전부 같은 `2010` 층**이라 `bringToFront()`(제거 후 재부착)가 `NavBarService` 6곳(`L2090, 2141, 2203, 2219, 3198, 4068`)에 흩어져 있습니다.
   - `handleCallStateTransition(true)`(`L3860`)는 전체 `ClimateSheet`·`QuickSheet`·`MediaSheet`를 닫지 않아, 통화 중 `bringToFront()` 실행 시 ③ 사용자 팝업이 ② 전화 배너 위를 덮습니다.
   - 모듈 알림(`K8NoticeBridge.evidence()`) 역시 통화 상태를 검사하지 않아 통화 중 층 34 배너가 전화 카드 위를 덮습니다.
5. **[동일 좌표 충돌] 공기청정 배너(`CustomSplitAirNotice`) vs 일반 알림 배너(`BluetoothConnectionNotice`)**:
   - 두 창 모두 `x=1304, y=95` (`2046`, 층 34)에 독립 부착되며 스택(`STACK`)을 공유하지 않아 동시 발생 시 정면 겹칩니다.

### 4.3 공통 우선순위 관리 계층 목표 설계 (`OverlayCoordinator`)
- **앱 내 단일 `OverlayCoordinator`**: 모든 오버레이를 6단계 `Priority` 열거형(`SAFETY=1`, `CALL_CRITICAL=2`, `USER_MODAL=3`, `CHROME_BAR=4`, `CONTENT_SPLIT=5`, `BACKGROUND=6`)으로 등록 관리.
  - `SAFETY(후방/AVM/화면꺼짐)` 진입 시 **홈/내비 구분 없이** `ClimateSheetService`·`QuickSheetService`·`NavBarService`·`CornerService`의 모든 `2010`/`2002` 창을 **원자적으로 즉시 제거**(독립 `SafetyGuardReceiver`를 `K8App` 레벨에서 상시 운영).
  - `CALL_CRITICAL(통화)` 진입 시 `USER_MODAL`(전체/사이드 공조·퀵·미디어 시트·음성) 및 `CONTENT_SPLIT`(분할) 자동 양보, 통화 중 `bringToFront()` 금지.
  - 동일 `2010` 층 내 `bringToFront()` 수동 6곳을 `OverlayCoordinator.syncOrder()` 단일 정책으로 대체.
- **크로스프로세스 공유(`CallPopupHost`)**: 기존 `content://io.github.k8home.callhost`에 `overlay_state`(후방/통화/활성 모달 레벨) 단일 조회·즉시 방송(`REARVIEW_ON` 직접 수신)을 추가해 `K8NoticeBridge`·`AirCleaningNotice`·`VoiceSkin`의 500ms 지연을 제거하고, 공기청정 카드도 알림 스택 높이를 공유하도록 조정.

---

## ⑤ 실차 시나리오 자동 반복 검수 현황

### 5.1 6대 핵심 실차 시나리오별 자동화 매트릭스
| # | 시나리오 | 현재 커버리지 | 기존 도구 | 확인된 자동화 공백 | 에뮬레이터 한계 (실차 필수 확인) |
|---|---|---|---|---|---|
| 1 | **시동 온오프 / 재부팅** | **부분(낮음)** | `helper_exsl_emu.py`, `PanelRestoreTest.java` | `BOOT_COMPLETED`·`SCREEN_OFF`↔`ON` 반복, cold-start 서비스 복구, 부팅 30초 AV-off 억제 E2E **없음** | NEMESIS init·HMG Zygote 주입·ACC 전원 슬립/웨이크업 경합 |
| 2 | **내비 중 전화** | **부분** | `emu_call.cjs`, `Bench.java` | 지도 배너 자동 픽셀/상태 판정 없음, `SplitCallView` 미검증, 내비+분할+공조+음성+알림+후방 동시 경합 반복 **없음** | OEM `BluetoothHfDevice` HFP, 순정 전화 팝업 창(`CallPopupHost.hookLive()` 에뮬레이터 우회) |
| 3 | **분할 반복** | **부분** | `emu_split.cjs`(1회), `Bench --cycles` | 실제 `NavBarService.EMU_SPLIT` 수십 회 연속 토글(`parkedBarWeb`·`splitClosePending` 경합·잔상) **없음** | OEM `2045` 분할·`2026` 손잡이·`ISplitServiceManager` 애니메이션 타이밍 |
| 4 | **주야간 전환** | **부분** | `theme_qa.cjs`, `top_status_check`, `run_lab.py` | 내비 실행 중 `DAYNIGHT_CHANGED` 방송 반복으로 하단바·분할·공조바·시트·통화배너 동시 전환 E2E **없음** | 순정 조도센서 동시 전환 및 실차 GPU 1프레임 플래시 |
| 5 | **공조 + 내비 동시** | **없음** | `run_lab.py`(`rail 94` 알림 위치 1건만) | **`EMU_CLIMATE_RAIL`·`ClimateSheet`·`QuickSheet` 자동 스크립트 0개**. 94px 공조바+하단바(1826)+분할(546)+시트+후방/통화 충돌 반복 **전무** | OEM DATC/BCM/VR 바인더, `MappedWM`의 OEM 층(`2035`/`2045`/`2046`) `2010` 치환 한계 |
| 6 | **장시간 주행 소크** | **부분(2D 지도 한정)** | `emu_map2d --soak N`(약 4.4분), `theme_qa` | `NavBarService` 체류 + 1Hz 미디어/가사 + TBT/ExSL + 분할 + 통화 + 공조 + 주야간 + 후방 복합 투입 시 4개 서비스 메모리·스레드·FD 감시 **없음** | 저전력 ARM/하드웨어 GPU/메모리 압박·CAN/Binder 실부하 |

### 5.2 보강 계획
- **`tools/emu_scenario_suite.cjs` 신설**: 위 6대 시나리오 중 에뮬레이터로 재현 가능한 전 항목(① `SCREEN_OFF/ON`·서비스 재기동 ② 내비+분할+공조+통화 복합 경합 ③ `EMU_SPLIT` 30회 연속 토글 ④ `DAYNIGHT_CHANGED` 20회 반복 ⑤ 공조바 94px+공조시트+퀵시트+후방 컷오프 검증 ⑥ 15~30분 통합 멀티서비스 소크 + `dumpsys meminfo`/스레드 수/`logcat` 크래시·ANR 자동 판정 + 장면별 사진 저장)을 단일 명령으로 자동 실행.
- **실차 검증 보완**: 에뮬레이터 `MappedWM` 한계로 못 보는 OEM 창 Z-order(`2035`/`2037`/`2045`/`2046`)는 실차 `dumpsys window` 수집 결과를 `tools/k8_split/verify.py`로 자동 판정하도록 규칙 확장.

---

## ⑥ 전체 코드 정리 대상 (중복·미사용·누수·호환성·충돌)

### 6.1 거대 파일 및 동시 수정 충돌 핫스팟 (최근 60커밋 기준)
| 순위 | 파일 | 라인 수 | 최근 60커밋 수정 | 비대화 / 충돌 원인 |
|---|---|---:|---:|---|
| 1 | `assets/index.html` | **18,308** | 35회 | CSS·HTML·전 화면 JS(홈/설정/미디어/지도/테마/공조/브리지) 단일 파일 집중 |
| 2 | `src/io/github/k8home/HomeActivity.java` | **4,513** | 28회 | JS 브리지·2D지도·미디어·가사·TBT·설정·통화배너 집중 |
| 3 | `src/io/github/k8home/NavBarService.java` | **4,356** | 25회 | 하단바·분할·좌표찍기·공조바·통화·음성·스킨 7역할 집중 |
| 4 | `assets/split_panel.html` | **3,666** | 22회 | 분할 패널 전체 위젯 단일 파일 |
| 5 | `helper/src/io/github/k8home/helper/KeyHelper.java` | **3,456** | 11회 | 키 주입·소켓·ExSL·USB 복사·커버·가사 혼재 |
| 6 | `src/io/github/k8home/Map2dView.java` | **2,093** | — | 렌더·캐시·라벨·맵매칭·경로추적·목적지 A* 혼재 |
| 7 | `assets/i18n.js` | **1,974** | 20회 | 전 화면 다국어 단일 사전 |

### 6.2 즉시 정리 가능한 미사용 리소스 (총 771.3 KB, 코드 참조 0건 확인)
- **`assets/icons/` 전체 11개 파일 (767.6 KB)**: `art_sound_premium.png`(209.5KB), `art_car_drivemode.png`(130.3KB), `art_car_eco.png`(110.2KB), `art_car_adas.png`(109.4KB), `art_car_lights.png`(87.8KB), `art_car_door.png`(85.2KB), `art_car_hud.png`(34.3KB), `I-media_pause_new.png`, `I-media_play_new.png`, `I-menu_home_gary.png`, `I-menu_new.png`.
- **`assets/sfx/touch-beep.mp3` (3.7 KB)**: `MicomAudioManager.beep()` 전환 후 미사용(`UiBeep.java:16`).
- (`res/drawable*` 114파일은 미참조 0건 확인. 시즌 테마 이미지 160개 5.42 MB는 동적 경로로 사용 중.)

### 6.3 실제 확인된 메모리/스레드 누수 및 CPU 폴링 개선 대상
1. **[실제 누수 확인] `StockVehicle.java:114, 190, 211-222`**: 비정적 `HandlerThread("K8StockVehicle")`에 `thread.quit()` 및 `release()`가 없어 `HomeActivity` 재생성마다 스레드가 영구 누수됩니다.
2. **[스레드 과다] 단일 프로세스 내 `HandlerThread` 28개 정의**: 커버아트 3개 클래스만 스레드 5개를 별도 생성(`k8-album-art`, `k8-cover-save`, `k8-stream-cover`, `k8-stream-cover-save`, `k8home-usb-art`). 공용 I/O·IPC 워커 풀로 통합 시 KitKat 메모리·컨텍스트 스위칭 절감.
3. **[잠재 누수] `HomeActivity.onDestroy()` (`L4481-4484`)**: `relaunching == true` 분기 시 `web.destroy()`·`map2dView.release()`·`tbtThread.quit()`·`controlsThread.quit()`를 건너뜀(프로세스 재시작이 아닌 Activity 재생성 시 자원 누수 — `relaunching` 전체 호출 경로 추가 확인 필요).
4. **[백그라운드 타이머]** `assets/marquee.js:334`의 10초 `setInterval(scan)`에 `document.hidden` 가드 없음.
5. **[고빈도 폴링 통합]**: 공조 폴링(`ClimateSheetService` 700ms + `NavBarService` 1000ms)은 II영역 통합으로 1개로 축소. `HomeActivity` `speedTick`(250ms)·`StockVehicle`(6000ms 48개 getter)은 화면 비가시/변경 없음 시 휴면 강화.

### 6.4 중복 코드 정리 대상
- **WebView JS 이스케이프(`quote`) & `evaluateJavascript` 래퍼**: 9개 Java 파일 중복 → 공용 `WebJs.java` 1곳으로 통합.
- **`/proc/mounts` USB 마운트 탐색**: 6곳(`Map2dStore`, `LyricsUsbImport`, `MediaKeys`, `StockApps`, `KeyHelper`×3, `UsbCopier`) 중복 → 공통 유틸화(의사 파일시스템 `tmpfs` 필터 규칙 통일).
- **커버아트 파이프라인 3종(`UsbCoverArt`, `BluetoothCoverArt`, `StreamingCoverArt`, 총 2,120줄)**: LRU·디스크 캐시·타임아웃 공통 베이스 추출.
- **5테마 × 주야간 팔레트**: `Map2dView`, `MapMotionView`, `assets/index.html` 3중 하드코딩 정리.

### 6.5 차량별 옵션 호환성 취약점
| 옵션/차종 | 코드 근거 | 확인된 취약점 |
|---|---|---|
| **열선/통풍 미장착 · 물리 공조(MTC)** | `ClimateRailView.java:189-212` | `optDrvSeat==0`/`optPsSeat==0` 및 `frontMtc==1`/`climateMode=="none"` 확인 없이 버튼 노출·명령 전송 |
| **부팅 직후 공조 옵션 조기 고정** | `StockCabin.java:203` | `staticOptsCached`가 항목 1개만 성공해도 `true` 고정 → 지연 준비된 뒷좌석/공기청정 옵션이 `-1`로 고착 위험 |
| **3존 / 뒷좌석 공조** | `StockCabin.java:212` | `climateType`만 읽고 미활용, 후석 온도·풍량·잠금 미지원 |
| **EV / ICE 파워트레인** | `assets/index.html:13680`, `VehicleRenderer.java:97-111` | `localStorage('k8-hybrid-seen')` 1회성 영구 고정(비-HEV 해제 불가), 순수 EV 전비/현재 배터리 SOC UI 미지원 |
| **HMG-API 변형 · 분할 미지원 기기** | `SplitExtension.java:16-20, 89`, `HeadUnitInfo.java:242` | 모듈명/버전 완전 일치 하드코딩, `split_screen_on` 미연동 |

---

## 단계별 리팩토링 실행 로드맵 (다음 턴부터 순차 착수)

위험도와 효과(안전 > 안정성/메모리 > 구조 통합 > 자동 검수 > 경량화/코드 분리)를 기준으로 5단계로 나눴습니다. **각 단계마다 에뮬레이터 전체 검수 + 사진 증빙 + `bar_guard`/`c30_check`/`RouteSim` 통과 후 다음 단계로 이동**합니다.

### Phase 1 · [최우선 · 안전/안정성 P0] 후방카메라 안전 컷오프 · 스레드 누수 · 지도 동시성 수정
- **목표**: 실차 안전 위협(후방카메라 위 시트 잔류)과 확정된 P0 버그/누수 즉시 제거.
- **대상 파일**:
  - `src/io/github/k8home/OverlayCoordinator.java` (**신규** — 6단계 우선순위·`K8App` 레벨 상시 `REARVIEW_ON`/`SCREEN_OFF` 컷오프·통화 시 모달 양보)
  - `src/io/github/k8home/ClimateSheetService.java`, `QuickSheetService.java`, `NavBarService.java`, `HomeActivity.java`, `CornerService.java`, `CallPopupHost.java`
  - `tools/k8_split/notice/K8NoticeBridge.java`, `AirCleaningNotice.java`, `BluetoothConnectionNotice.java`, `tools/k8_split/VoiceSkin.java` (후방 즉시 정리·통화 중 배너 양보·공기청정 스택 좌표 정합)
  - `src/io/github/k8home/Map2dView.java`, `Map2dData.java` (`close()` `synchronized(raf)` 보호 + `routeWorker` 종료 순서 보장 + `destComputing` 시퀀스 가드)
  - `src/io/github/k8home/StockVehicle.java` (`HandlerThread` `quit()` 누수 수정)
- **검수**: `bar_guard` + `k8_split/lab/run_lab.py` 30/30 + 에뮬레이터 후방/통화/공조시트 컷오프 사진 검수 + `emu_map2d` + `emu_call`.

### Phase 2 · [핵심 구조] 공조 제어 단일 통합 계층(`ClimateController`) + 옵션 가드 + 표시 버그 수정
- **목표**: 8개 읽기 경로·최대 7중 DATC 리스너·2곳 중복 쓰기를 단일 SSOT로 통합하고, 확인된 단위 버그·옵션 미가드 해소. (※ 기존 실차 검증된 Binder 송신 규격은 유지; 신규 차량 제어 경로 추가 시 사전 승인 요청)
- **대상 파일**:
  - `src/io/github/k8home/ClimateState.java` (**신규**), `src/io/github/k8home/ClimateController.java` (**신규**)
  - `src/io/github/k8home/StockClimate.java`, `StockCabin.java` (단순 어댑터화 또는 통합)
  - `src/io/github/k8home/ClimateSheetService.java`, `ClimateRailView.java`, `NavBarService.java`, `HomeActivity.java`, `WeatherWidget.java`
  - `assets/index.html` (`intake` `'값 2'` 버그·`76px→94px` 문구 수정), `assets/split_panel.html`, `assets/climate_sheet.html`
- **검수**: JVM 공조 상태/단위/취소 단위테스트 + `bar_guard` + `c30_check` + 에뮬레이터 공조바/시트/분할날씨 사진 검수.

### Phase 3 · [자동 검수 인프라] 실차 6대 시나리오 자동 반복 검수 하네스 구축
- **목표**: 리팩토링·신규 기능마다 회귀를 기계적으로 잡아내는 통합 자동 검수기 완성.
- **대상 파일**:
  - `tools/emu_scenario_suite.cjs` (**신규** — 공조+내비 94px·분할 30회 반복·내비 중 통화·실시간 주야간 20회·`SCREEN_OFF/ON`·후방 컷오프·통합 소크 + 메모리/스레드/크래시 판정 + 사진 자동 저장)
  - `tools/k8_split/verify.py` (실차 `dumpsys window` Z-order 6단계 우선순위 검증 규칙 추가)

### Phase 4 · [성능/메모리] 2D 지도 I/O·GC 최적화 및 지도팩 분리 비교 경량화
- **목표**: KitKat 저사양 환경에서 목적지 A* 재탐색 GC churn 제거 및 UI 프레임 할당 최소화. 지도팩 경량화는 **기존 `korea-1079c.pack`과 별도 파일 1:1 분리 비교** 후 채택.
- **대상 파일**:
  - `src/io/github/k8home/Map2dData.java`, `Map2dDestRoute.java`, `Map2dRoute.java`, `Map2dView.java`, `MapMotionView.java` (도로 전용 소규모 타일 캐시·`decode()` 제로할당·`render()` Path/Set 재사용·UI 스레드 `stillMatchesStock()` 워커 이동)
  - `tools/map2d_build.py` (분리 비교용 옵션: 교차점 보존 도로 단순화·섹션 오프셋 헤더·산림/바다/상가 비교 빌드)
- **검수**: `RouteSim`(866회) + 실차 2로그 Java 정확도 + `emu_map2d --list --stats --soak 2` (기존 vs 개선 수치·사진 비교).

### Phase 5 · [유지보수/정리] 미사용 리소스 제거 · 공용 유틸 통합 · 거대 파일 점진적 분리
- **목표**: APK 불필요 용량 771 KB 즉시 감량, 중복 코드·스레드 수 축소, 거대 파일 동시 수정 충돌 완화.
- **대상 파일**:
  - 삭제: `assets/icons/*` (11개, 767.6 KB), `assets/sfx/touch-beep.mp3` (3.7 KB)
  - 신규 공용 유틸: `src/io/github/k8home/WebJs.java` (quote/evaluateJavascript 9곳 통합), `src/io/github/k8home/UsbMounts.java` (`/proc/mounts` 탐색 통일)
  - 수정: `assets/marquee.js` (`document.hidden` 가드), `assets/index.html` (`k8-hybrid-seen` 해제 경로·섹션별 JS 모듈 분리 검토), `NavBarService.java`·`HomeActivity.java` (오버레이/공조 분리 후 추가 책임 분할), 커버아트 3클래스 공통 스레드 풀 통합.
