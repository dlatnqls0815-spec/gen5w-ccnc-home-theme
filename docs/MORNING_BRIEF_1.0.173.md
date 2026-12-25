# K8 / 5W ccNC 홈 테마 `1.0.173 (versionCode 402)` 아침 최종 결정 보고서

> **확정 상태**: **로컬 최종 후보 `1.0.173 (versionCode 402)` + HMG 분할 모듈 `1.0.76`** 확정  
> **외부 작업 여부**: GitHub 커밋·푸시 **미실행**, 릴리스·스토어 업로드 **미실행**, 카페 게시 **미실행**, 실차 설치 **미실행**

---

## 1. 밤새 누적 완료 내역 (`1.0.168 → 1.0.173`)

| 영역 | 핵심 수정 내용 | 검증 구분 |
|---|---|---|
| **5W ARM 에뮬레이터 지도·환경** | `D:\AVN5W` 2D 지도 미표시 원인 규명(초기 GPS 방송·`/dev/log/mobis` 링크) 및 5단계 주행 렌더링 확인, 순정 내비 Telechips OTP 한계 규명 | 에뮬레이터 완료 |
| **경량화 1~5순위** | `StockHybrid`/`StockWeather` 단일 코어 공유·중복 억제, `StockBody` 64비트 지문(할당 0)·브레이크 스레드 500ms 휴면, `StockVehicle` 무변화 필터+200ms 디바운스, `onTrimMemory()` 타일·표지·라디오 캐시 회수, `320px` 표지/지연 앱페이지/프로필 60초 쿨다운, Chrome 30 숨김 애니메이션 정지·그림자 경량화·`marquee.js` 60초 스캔 | PC + 에뮬레이터 완료 |
| **실차 로그·이슈 안정화** | 안드로이드 오토·카플레이 모서리 오버레이 가림 수정(`CornerService`), 이슈 `#20/#21` 라디오 주파수 파싱·`StationArt` 로고 보강, 블루투스 끊김 후 OEM 핸즈프리 자동 재바인딩(`PopupGuardService`), AA/CarPlay 앨범 표지 버스트 250ms 합침(`MediaCoverController`), 정차 중 2D 길찾기 5초 루프→15초 백오프(`Map2dView`), 97개 Java 파일 정적 크래시·누수 가드 16곳(`STATIC_SAFETY_OK`), P3 공조↔퀵 시트 상호배제 및 `REARVIEW_ON`/`CAMERA_VISIBILITY`/`SCREEN_OFF` 즉시 차단 | PC + 에뮬레이터 완료 |
| **화면·조작·8인치·다국어 QA** | 전화 키패드(`⌫`/`⚙`) 및 KitKat 누락 기호 SVG 전면 교체, 공조 시트 열선·통풍 미지원 시 `612→342px` 컴팩트 접기 + 사이드 안내 문구 + `AUTO` 3단계 점 비겹침 + `#note` 바닥 여유, 공조·미디어 시트 Chrome 30 오프스크린 타일 드롭 방지, 설정(`under-bar`) 하단 스크롤 공조 가로챔 수정, 8인치(`1280×720`) `고급` 탭 잘림·`"ccNC 테마 설정"` 줄임표·미디어 시트 하단 밀착 수정, 다국어 `EN=876 / ES=876` 100% 완결 | PC + 에뮬레이터 완료 |
| **업그레이드·USB 패키지 안전성** | `1.0.168 → 1.0.173` 덮어쓰기 업그레이드 시 `theme.xml`(언어·24h·2D 지도·테마) 100% 유지·오류 0건 실측 확인, USB 패키지 내 `uid=root`+`HelperLaunch` 불변식·LF 스크립트·`install --update` 시 지도/분할 보존(`preuninstall.sh`)·`postinstall.sh` PMS 그룹 복구·`widgets-bench.zip` SHA-256 일치 확인 | PC + 에뮬레이터 완료 |

---

## 2. 로컬 최종 산출물 (3종 패키지 무결성 통과)

| 파일 | 버전 | 크기 | 무결성 | SHA-256 |
|---|---|---:|---|---|
| `dist/k8home-1.0.173.apk` | `1.0.173 (code 402)` | `8,529,482 B` | v1+v2+v3 서명 · 339 항목 OK | `8A9B69CAD97B6DAD5DBE006E36903955D0D788994DA0B95D3DAF1D09BFC708D3` |
| `dist/nemesis-1.0.173/Gen5W-ccNC-Home-NEMESIS-1.0.173-USB.zip` | `1.0.173` (홈 전용) | `8,613,356 B` | `testzip()` OK · APK 바이트 일치 | `E3B3185FE9AD1A8654316474F1ECAF5AEB8FF8B2F27AF7AFCF39E0BA36AD7955` |
| `private/k8-overlay-bench/widgets-bench.zip` | `1.0.76` (HMG 분할) | `284,848 B` | `manifest.json` 3파일 해시 일치 · 서명 OK | `D6513D9701B5B1930435E713D4B3DE5550A3C26B1EEAE66B3AA81B7DEB136A1C` |

- **릴리스 노트 초안 (이슈 `#23` V040 안내 포함)**: `docs/RELEASE_NOTES_1.0.173.md`
- **참고**: 위 `Gen5W-ccNC-Home-NEMESIS-1.0.173-USB.zip`은 홈 전용 묶음(`--split` 미포함)입니다. HMG 분할 모듈(`1.0.76`)까지 한 USB ZIP에 합치려면 `build_nemesis.py --split private/k8-overlay-bench/widgets-bench.zip`으로 10초 만에 통합본을 생성할 수 있습니다.

---

## 3. 자동 검증 통과 현황 (PC + `D:\AVN5W` ARM 에뮬레이터)

- **PC 가드·단위 테스트**: `c30_check` **0곳**, `legacy_clamp` **0건**, `ar169_scale` **`AR169_SCALE_OK (272 규칙)`**, `bar_guard` **32개 화면 기준값 일치**, `top_status_check` 통과, `k8_split/verify.py --self-test` 통과, 단위 테스트 **13종 전부 통과**(`STATIC_SAFETY_OK` 97 Java 파일 0건 위반, `I18N_AND_SHEETS_OK en=876 es=876`).
- **5W ARM 에뮬레이터(`D:\AVN5W`)**:
  - `1.0.168 → 1.0.173` 덮어쓰기 업그레이드 설정 유지·무크래시 통과 (`private/emu/v173-upgrade-test/`).
  - 한국어·영어(`EN`)·스페인어(`ES`) 전 화면 실측 캡처 완료 (`private/emu/v171-verify/`, `v172-verify/`, `v173-es-final/`).
  - 안전 차단(`SYSTEM_STATE_REARVIEW_ON` / `CAMERA_VISIBILITY` / `SCREEN_OFF`) 즉시 `(none)`, 메모리 무누수(테마 전환 후 `52.6 → 32.3 MB` 회수), `logcat` 오류 **0건**, 잔여 `qemu` **0개**.

---

## 4. 작업 트리 상태 (`wt/integrate-151` · 브랜치 `claude/integrate-151`)

- **수정 추적 파일**: 49개 (`AndroidManifest.xml`, `assets/` 7개, `docs/AI_HANDOFF.md`, `src/io/github/k8home/` 32개, `tools/k8_split/` 7개, `tools/test_radio_info.py`)
- **신규 추가 파일(커밋 대상 후보)**: `tools/test_static_safety.py`, `tools/test_vehicle_polling.py`, `tools/test_i18n_and_sheets.py`, `tools/test_resilience_pack.py`, `tools/test_corner_hide.py`, `docs/RELEASE_NOTES_1.0.173.md`, `docs/MORNING_BRIEF_1.0.173.md`
- **커밋 제외 대상(이미 미추적/무시)**: `dist/`, `deliverables/`, `private/`, `captures/` *(미추적 PowerShell 캐시 `Microsoft/` 폴더는 삭제 정리 완료)*

---

## 5. 실차 미확인 항목 & 아침에 수환 님이 결정하실 3가지

### 실차 미확인 항목 (반드시 시동 OFF→ON 재부팅 후 확인)
1. **시동 재부팅 후 도우미 ExSL 권한**: 경로 선택·좌표 찍기·내비 하단바 동작 (`AGENTS.md` 원칙).
2. **실차 CAN/HMG 연동**: 열선·통풍 옵션 수신 시 공조 시트 `342px → 612px` 복원 및 `AUTO` 3단계 점 실표시, 후방카메라·AVM 실영상 위 차단, 실제 블루투스 통화·AA/CarPlay 모서리 숨김·HMG 분할(`1.0.76`) 동시 전환.
3. **8인치(`1280×720`) 실차 화면**: `고급` 탭, `"ccNC 테마 설정"`, `media_sheet.html` 하단 밀착 실차 확인.

### 수환 님 결정 필요 사항
1. **이슈 `#26/#27` (`1280×720` 8인치 음성 팝업 정책)**: 현행 `1920×720 · 240dpi` 전용 가드 유지 vs `1280×720`에서도 HMG `VoiceSkin` 또는 전역 `VoiceOverlayView` 허용 여부.
2. **실차 테스트 방식**: `1.0.173` 홈 전용 USB ZIP 그대로 테스트할지, 아니면 HMG 분할 `1.0.76` 포함 통합 USB ZIP을 만들어 USB에 올릴지.
3. **Git 커밋·푸시·배포 범위**: `claude/integrate-151` 로컬 커밋 및 `main` 병합 / GitHub 테스트 릴리스 / 스토어 배포 진행 여부.
