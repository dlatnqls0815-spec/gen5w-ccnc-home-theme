<div align="center">

[![한국어](https://img.shields.io/badge/KR-%ED%95%9C%EA%B5%AD%EC%96%B4-2fae9c?style=for-the-badge)](README.md)
[![English](https://img.shields.io/badge/EN-English-2d333b?style=for-the-badge)](README.en.md)
[![Español](https://img.shields.io/badge/ES-Espa%C3%B1ol-2d333b?style=for-the-badge)](README.es.md)

# 🚘 Gen5W ccNC Home Theme (`88_ccNC_Theme`)

**현대 · 기아 Gen5W(1920×720 · 8인치 1280×720) 전차종을 위한 차세대 ccNC 홈 테마**  
*Next-gen ccNC Home Theme for Hyundai · Kia Gen5W — All Models Supported*

[![카카오페이 후원하기](https://img.shields.io/badge/%E2%98%95_%EC%B9%B4%EC%B9%B4%EC%98%A4%ED%8E%98%EC%9D%B4_%ED%9B%84%EC%9B%90%ED%95%98%EA%B8%B0-KakaoPay-FFCD00?style=for-the-badge&logoColor=191919)](https://qr.kakaopay.com/FMm9YAeVZ)
[![Latest Release](https://img.shields.io/badge/Release-v1.0.141-2fae9c?style=for-the-badge)](https://github.com/dlatnqls0815-spec/gen5w-ccnc-home-theme/releases/latest)
[![한방 USB 받기](https://img.shields.io/badge/%F0%9F%8E%81_%ED%95%9C%EB%B0%A9_USB_%EB%B0%94%EB%A1%9C_%EB%B0%9B%EA%B8%B0-Make--K8--USB.bat-1f6feb?style=for-the-badge)](https://github.com/dlatnqls0815-spec/gen5w-ccnc-home-theme/releases/download/v1.0.141/Make-K8-USB.bat)
[![사진 설치 설명서](https://img.shields.io/badge/%F0%9F%93%B8_%EC%82%AC%EC%A7%84_%EC%84%A4%EC%B9%98_%EC%84%A4%EB%AA%85%EC%84%9C-%ED%95%9C%EB%B0%A9%EC%84%A4%EC%B9%98.md-0969da?style=for-the-badge)](docs/한방설치.md)

</div>

> [!TIP]
> ### ☕ 개발 응원 · 후원 안내
> 이 프로젝트는 **무료 오픈소스**로 개발·배포됩니다. 테마가 마음에 드셨거나 지속적인 업데이트·실차 테스트를 응원해 주시고 싶으시다면 커피 한 잔으로 힘을 보태 주세요!  
> 👉 **[카카오페이로 응원하기 (`qr.kakaopay.com/FMm9YAeVZ`)](https://qr.kakaopay.com/FMm9YAeVZ)** *(스마트폰은 앱 바로 열기 · PC는 QR 화면 표시)*  
> 🙏 **카페에서 후원해 주신 분들**: 성남ll용갈 · 진해ll돌삐 · 평택ll쪼사코난컴돌 · 서산ll민 · 아산ll꼬뭉 · 경기광주ll해커 · 서울ll안성  
> 📝 **카페 최신글**: [Gen5W ccNC 홈 테마 정식판(v1.0.140) 공유합니다 (2D 홈지도 / 분할위젯 / 사이드 공조바)](https://cafe.naver.com/ite/1747682)  
> <sub>※ 후원은 홈 테마 개발에 대한 자발적 응원이며, 아래 HMG 분할화면 선택 모듈은 원작자 `blackr`(`neev-c5g`)의 비상업적 배포 조건을 준수해 무료로 제공됩니다.</sub>

<div align="center">

![홈 2D 지도와 TBT-유도 경로선](demo/v140_tbt_alert.png)

</div>

---

## ⬇️ 제일 쉬운 내려받기 & 한방 설치 (`v1.0.141` · 분할 모듈 `1.0.69`)

테마 + HMG 분할 위젯 + 전국 2D 홈 지도팩을 **USB 1개로 한 번에** 설치할 수 있습니다.

> **1.0.141 홈 지도 보관과 삭제**
>
> 1.0.140 이하에서 홈 2D 지도를 쓰던 분은 처음 한 번 **지도 포함 한방 USB**로 업데이트하세요. 홈 지도 설정에 **공용 저장 완료**가 나타날 때까지 USB를 꽂아 두세요. 이후에는 테마만 업데이트해도 지도가 유지됩니다.
>
> NEMESIS에서 `88_ccNC_Theme`을 제거하면 차량에 복사한 홈 지도도 삭제됩니다. APK만 삭제하면 공용 지도는 남습니다. 순정 내비 지도와 USB 원본은 그대로입니다.

### 👍 방법 1. 한방 도구로 자동 만들기 (초보자 추천 · 제일 쉬움)
1. 👉 [**`Make-K8-USB.bat` 바로 내려받기**](https://github.com/dlatnqls0815-spec/gen5w-ccnc-home-theme/releases/download/v1.0.141/Make-K8-USB.bat)
2. 빈 공간 **400MB 이상 FAT32 USB**를 PC에 꽂고 `Make-K8-USB.bat` **더블클릭** → **`Y`** 입력 *(약 170MB 자동 다운로드 후 USB 구성, 기존 `NEMESIS.data` 자동 백업)*
   - *"Windows의 PC 보호" 파란 창이 뜨면 **추가 정보 → 실행***
3. 차를 **P단**에 두고 USB 연결 → **NEMESIS → `Package Store` → `USB`** 에서 뜬 항목 차례로 설치 → **시동 껐다 켜기**!
   - `88_ccNC_Theme` (**필수**) / `1. K8 ccNC 분할 위젯` (**선택**, HMG-API 1.0.2+ 설치 차량만)
   - 홈 2D 지도는 `설정 › ccNC 테마 설정 › 홈 카드 › 홈 지도 직접 그리기`를 한 번 켜면 1~2분 복사 후 완료!

> 📖 **처음 설치하신다면 사진 설명서를 보세요**: [**📸 한방 설치 사진 설명서 (`docs/한방설치.md`)**](docs/한방설치.md)

### 📦 방법 2. 파일 직접 내려받기

| 파일 | 추천 대상 | 바로 받기 |
|---|---|---|
| **`Make-K8-USB.bat`** | **초보자 원클릭** (더블클릭으로 한방 USB 자동 생성) | [**다운로드**](https://github.com/dlatnqls0815-spec/gen5w-ccnc-home-theme/releases/download/v1.0.141/Make-K8-USB.bat) |
| **`Gen5W-ccNC-AllInOne-NEMESIS-1.0.141-USB.zip`** | **한방 묶음** (테마 + 분할 위젯 `1.0.69` + 전국 2D 지도, 약 169MB — USB 맨 바깥에 풀기) | [**다운로드**](https://github.com/dlatnqls0815-spec/gen5w-ccnc-home-theme/releases/download/v1.0.141/Gen5W-ccNC-AllInOne-NEMESIS-1.0.141-USB.zip) |
| **`Gen5W-ccNC-Home-NEMESIS-1.0.141-USB.zip`** | **테마만 업데이트** (공용 저장 완료 후 또는 홈 2D 지도를 쓰지 않는 경우) | [**다운로드**](https://github.com/dlatnqls0815-spec/gen5w-ccnc-home-theme/releases/download/v1.0.141/Gen5W-ccNC-Home-NEMESIS-1.0.141-USB.zip) |
| **`Gen5W-ccNC-Split-Optional-NEMESIS-1.0.69-USB.zip`** | **HMG 분할 위젯만** (선택 확장팩, HMG-API 1.0.2 이상 필요) | [**다운로드**](https://github.com/dlatnqls0815-spec/gen5w-ccnc-home-theme/releases/download/v1.0.141/Gen5W-ccNC-Split-Optional-NEMESIS-1.0.69-USB.zip) |
| **`k8home-1.0.141.apk`** | 테마 앱 단독 APK (도우미 없이 앱만 덮어쓸 때) | [**다운로드**](https://github.com/dlatnqls0815-spec/gen5w-ccnc-home-theme/releases/download/v1.0.141/k8home-1.0.141.apk) |
| **최신 정식 릴리스 페이지** | 공유용 주소 (항상 최신 정식 버전으로 연결) | [**Releases · Latest**](https://github.com/dlatnqls0815-spec/gen5w-ccnc-home-theme/releases/latest) |

> **업데이트해도 설정 유지**: 홈 배치·선택한 테마·주/야간·언어·옵션 스위치 등은 앱 외부에 자동 백업되어 NEMESIS 업데이트 후에도 그대로 복원됩니다.

---

## 🌟 이전 메인(`v1.0.17`)에서 크게 바뀐 점 (`v1.0.141` · 사진 상세 안내)

`v1.0.17` 이후 **홈 2D 지도 · HMG 분할 위젯 · 사이드 공조바 · ccNC 오버레이 스킨 · 8인치 화면 대응 · 한방 설치**까지 전면 업그레이드되었습니다. *(사진은 Android 4.4 차량 에뮬레이터 캡처입니다.)*

### 1. 🗺️ 자체 2D 홈 지도 · 전국 오프라인 지도팩 · 순정 TBT-유도 경로선
순정 홈 위젯의 3D 조감도 대신 **ccNC 스타일 주행 방향 2D 지도**를 홈 카드에 직접 그립니다.
- **전국 오프라인 2D 지도 (`k8map2d.pack`)**: OpenStreetMap 전국 도로·건물·해안선(바다) 데이터에 공공데이터포털 소상공인 상가정보 건물·가게명을 보강해, 인터넷 없이도 건물명·도로명이 또렷하게 표시됩니다. 지도 우측 하단 작은 `ⓘ` 버튼으로 출처를 확인할 수 있습니다.
- **TBT-유도 상태공간 `(node, k)` 통합 경로선 (`1.0.140`)**: 순정 내비의 목적지 좌표 + 앞 5개 회전 목록(종류·거리·진입 방위 `inAngle`·도로명)을 결합해 선택지 길·분리도로 중앙선 횡단·주차장 출구에서도 순정과 동일한 경로를 실선·흰 진행 꺾쇠·회전 화살표로 끊김 없이 이어 줍니다. 순정과 모순되는 A* 예상 경로는 자동 차단합니다.
- **회전 안내(`0.62h`) · 긴 방면 이름 흐르기 · 단속 경고 · 축척 버튼**: 앞 회전 카드 폭을 컴팩트하게 정리하고 긴 방면 이름은 자동 마키로 흐릅니다. 좌측에 CAN 차속·과속/신호/어린이보호구역/방지턱 경고 카드, 좌측 하단에 `AUTO / 50m / 100m` 축척 버튼, 하단 중앙에 추천 차선 안내를 표시합니다.

| 2D 홈 지도 + TBT-유도 좌회전 실선 (포항운하관 출구 재현) | 광화문 2D 지도 + 건물·상가명 + 단속 경고 + `0.62h` 회전 카드 |
| :---: | :---: |
| ![2D 지도 좌회전 실선](demo/v140_map2d_route.png) | ![2D 지도 단속·회전 카드](demo/v140_tbt_alert.png) |

---

### 2. 🎨 테마별 2D 지도 색상 · 전용 차 마커 · 도착 핀
선택한 디스플레이 테마(기본 ccNC · 크리스마스 · 카피바라 2D · 치즈냥이 2D · 시티팝 드라이브)와 주/야간 모드에 맞춰 **2D 지도 팔레트·경로선 색상·내 차 아이콘(산타 썰매 등)·목적지 도착 핀**까지 일체감 있게 바뀝니다.

| 크리스마스 주간 2D 지도 (산타 썰매 · 레드 경로선) | 시티팝 야간 2D 지도 (네온 마젠타 경로선 · 전용 마커) |
| :---: | :---: |
| ![크리스마스 2D 지도](demo/v140_map2d_theme_xmas.png) | ![시티팝 2D 지도](demo/v140_map2d_theme_citypop.png) |

---

### 3. 🧩 HMG 분할화면 위젯 통합 & 전용 `분할화면 위젯` 설정 앱 (`1.0.69`)
> **원본 출처**: 본 HMG 분할화면 확장 모듈은 **`blackr` (`neev-c5g`)** 님의 [New Generation Theme for 5W](https://github.com/neev-c5g/new-gen-theme-for-5w) 및 [분할화면 커스텀 (`custom-split-widgets-5w`)](https://github.com/neev-c5g/custom-split-widgets-5w)을 기반으로, K8/Gen5W 홈 테마와 호환되도록 비상업적으로 수정·통합한 **선택 설치 모듈**입니다.

- **순정 내비 오른쪽 분할화면 커스텀 위젯**: **마이 드라이브**(속도계·횡G·엑셀·서스펜션/핸들/엔진 상태), **차량 상태**(문·창문·선루프·트렁크·연료·주행 계기), **미디어**(앨범/가사), **시계**(아날로그/디지털), **하이브리드** 및 외부 위젯 SDK 앱(택시미터기 등)을 분할화면에 띄우고 끝없이 순환할 수 있습니다.
- **전용 `분할화면 위젯` 설정 앱 (`1.0.5-k8`)**: 위젯 켜기/끄기, 둥근 모서리, 순정 화면 버튼, 시계 모양(아날로그/디지털) 설정은 물론, `추가`/`빼기`·화살표·길게 끌기로 위젯 표시 순서를 직관적으로 바꿀 수 있습니다. *(실차 미확인/미지원인 분할화면 열선·통풍 항목은 이번 정식 배포에서 깔끔히 숨겼으며, 열선·통풍은 테마 자체 하단 스와이프 공조 팝업과 사이드 공조바에서 그대로 사용 가능합니다.)*
- **네메시스 화면 자동 숨김**: NEMESIS 매니저 진입 시 분할 패널·손잡이를 자동 투명 처리해 터치 간섭 없이 조작하고, 벗어나면 원래 상태로 복원합니다.

| 마이 드라이브 & 차량 상태 분할 위젯 | 전용 `분할화면 위젯` 설정 앱 (`1.0.5-k8`) |
| :---: | :---: |
| ![마이 드라이브·차량 상태 위젯](demo/v140_split_widgets.png) | ![분할화면 위젯 설정 앱](demo/v140_split_settings.png) |

---

### 4. ❄️ 분할화면 전용 우측 사이드 공조바 (`94px`) & 하단바 비율 동기화
순정 내비에서 **분할화면이 열릴 때만** 화면 맨 오른쪽 끝에 **94px 세로 사이드 공조바**가 나타납니다.
- 운전석·조수석 온도, 바람 세기/방향, `AUTO`(3단), `A/C`, 운전석·조수석 열선/통풍 시트(열선 주황·통풍 하늘색), 핸들 열선을 지도 화면을 가리지 않고 바로 조작할 수 있습니다.
- 분할화면이 열리고 닫힐 때 하단바 폭(`1920px ↔ 1826px`)과 분할 카드 폭(`522px` 등)이 첫 프레임부터 어긋남 없이 동시에 맞춰지며, 사이드 공조바 옆 밀기로도 분할화면을 열고 닫을 수 있습니다. 전화 수신 중에도 공조바가 꺼지지 않고 유지됩니다.

![분할화면 전용 우측 사이드 공조바 및 하단바 정렬](demo/v140_side_climate.png)

---

### 5. 🔔 순정 알림 · 음량 · 음성인식 · 연결 배너 ccNC 스킨 통합
HMG 분할 모듈 설치 시 순정 시스템의 이질적인 구형 팝업을 **ccNC 디자인(주/야간 자동 전환)**으로 통일합니다.
- **상단 알림 배너**: 운전자 위치 기억, CarPlay / Android Auto 연결, 블루투스, 스마트 환기, 빌트인 캠, 공기청정 배너를 시계와 겹치지 않는 위치에 깔끔하게 표시합니다.
- **하단 음량 슬라이더 · 음성인식 오버레이 · 전화 수신 배너**: 미디어/내비/통화 음량 바, 음성인식 안내, 전화 수신 팝업을 ccNC 스타일로 통합하고 순정 미디어 중복 팝업을 차단합니다.

![ccNC 알림 배너 · 음량 · 음성인식 · CarPlay 연결 스킨](demo/v140_ccnc_overlays.png)

---

### 6. 📐 8인치(`1280×720`, 16:9) 차량 대응 & 카드 모양 선택
- **8인치 16:9 Gen5W 지원** *(현대 베뉴 등)*: 8인치 화면에서는 홈 2카드(지도 3 : 미디어 2), 전체 앱 4칸, K8과 동일한 글자·아이콘 크기가 자동 적용되고 ccNC 미디어·하단바·음량·퀵 컨트롤 비율이 16:9에 맞게 조정됩니다. *(기존 1920×720 와이드 차량은 변경 없음)*
- **카드 모양 선택 (`화면구성 › 테마 설정`)**: 홈·전체 메뉴 카드 테두리를 **기아(잘린 모서리) / 기아·선 없음 / 현대(둥근 모서리)** 중 취향대로 고를 수 있습니다.

![8인치 16:9 홈 2카드 & 미디어 허브](demo/v140_8inch.png)

---

### 7. 🎁 한방 설치 USB (`Make-K8-USB.bat`)
테마 + HMG 분할 위젯 + 전국 2D 지도팩을 하나의 `NEMESIS.data` 목록으로 합쳐, PC에서 `Make-K8-USB.bat` 더블클릭 한 번으로 설치 USB를 만들 수 있습니다. 자세한 화면별 절차는 [**📸 한방 설치 사진 설명서**](docs/한방설치.md)에서 확인하세요.

---

## 🔧 수정 · 최적화 내역 (`v1.0.17` → `v1.0.141`, 요약)

- **홈 2D 지도 & 경로선**
  - 지도팩 v3 확장(진출입로 `F_LINK` · 차로 수 · 회전 금지 메타) 반영 및 도로 전용 LRU 캐시·제로할당 렌더링으로 KitKat CPU·GC 부담 최소화
  - TBT-유도 상태공간 `(node, k)` 통합 탐색 도입으로 선택지 길·분리도로 중앙선 횡단·주차장 출구 끊김 해결 및 모순 예상 경로 차단
  - 경로 이탈 시 기존 경로선 유지, 4m 전진 시 지나간 뒤쪽 선 즉시 자르기, 건물 이름 가장자리 조기 소멸·중복·경로선 겹침 수정, 도로 자석(표시 전용 맵 매칭) 안정화
  - 낡은 남은 거리 캐시 보정 및 TBT 목록 우선 반영
- **HMG 분할화면 · 하단바 · 공조바**
  - 분할화면 닫기 3경로(손잡이·카드 스와이프·공조바 스와이프) 복구 및 자동 닫힘 방지
  - 분할 열림·닫힘 랙 최적화, 첫 프레임 폭(`522/540/616px`) 동기화, 홈↔내비 전환 시 하단바·공조바 동시 페이드 동기화
  - 마이 드라이브·차량 상태 위젯 RGB565 초록 띠·테두리 틴트 제거, `g`/`%` 단위 수직 정렬, 522/540 폭 여백·터치 영역 보정
  - 나우플레잉↔분할 카드 0.951배 비율 어긋남 수정, 검색 후 목적지 지도(`Map_Preview`) 하단바 복구, 전화 수신 중 사이드 공조바 유지, 내비 분할 위 알림 배너 위치(`y=24`) 보정
  - 실차 미확인/미지원인 분할화면 열선·통풍 항목(`열선·통풍 버튼을 누르면` + `열선 · 통풍` 위젯)을 설정 앱 `1.0.5-k8` 및 모듈 `1.0.69`에서 숨김 처리
- **미디어 · 앨범 표지 · 차량 연동**
  - 홈 복귀 후 앨범 표지 사라짐 방지(최근 6곡 캐시 복원) 및 BT/스트리밍/CarPlay/AA/USB 앨범 화질 상향(`ARGB_8888`, JPEG 92, 과축소 방지)
  - CarPlay 곡 넘김 정보 고정 수정, 음원 탭 전환 실패 시 정보 풀림 수정, 하단바 곡 전환·터치 피드백 보강
  - 공조 온도 `HI`가 `"--"`로 표시되던 문제 수정(`drTempC=141.0` 정규화), 차량 물리 `SETUP` 버튼 연동, 순정 앱 위 모서리 뒤로가기 비프음 복구
  - 부팅 시 홈 첫 실행 작업 분산, 도우미 `root → uid system / gid log(1007)` 권한 강등으로 시동 재부팅 후 순정 내비 ExSL 로그 안정 수신, 진단 로그 USB 저장 보강

---

## 🚘 지원 차종 — 전차종 호환 (Compatible Vehicles)

> **현대 · 기아 표준형 5W세대(Gen5W, 1920×720 와이드 및 8인치 1280×720, Android 4.4 / API 19) 전차종에서 사용할 수 있습니다.**

- **전차종 지원**: K8 · 그랜저 · 쏘렌토 · 카니발 · 스포티지 · 투싼 · 아반떼(N 포함) · 쏘나타 · 싼타페 · 베뉴(8인치) · 아이오닉 5 · EV6 등 **NEMESIS 매니저를 설치할 수 있는 현대 · 기아 Gen5W 차량**이라면 차종 무관하게 동작합니다.
- **파워트레인 무관**: 가솔린 · 디젤 · 하이브리드(HEV) · 전기차(EV) 모두 지원합니다.
- **차량 옵션 자동 적응**: 통풍/열선 시트, 핸들 열선, 공조, 하이브리드 에너지 흐름 등 **차량에 없는 옵션 버튼은 자동으로 숨겨집니다.**

---

## 📖 사용설명서 (User Guide)

> [!TIP]
> **처음 쓰실 때 가장 많이 놓치는 핵심 기능 3가지**
> 1. **앱 타일 꾹 누르기** → 타일 드래그 이동 · 안 쓰는 타일 **숨기기** · 기본 숨김 타일 **꺼내기**
> 2. **`바로가기 추가` 타일** → 차량에 설치된 **원하는 네메시스(NEMESIS) 앱**을 홈 메뉴에 바로 추가 *(최대 20개)*
> 3. **밑에서 위로 쓸어 올리기** → 홈 · 내비 어느 화면에서나 **공조 · 시트 팝업** 즉시 열기

### 1. 👆 제스처 & 물리 버튼 요약

| 조작 방법 | 실행 동작 |
|---|---|
| **위에서 아래로 쓸어 내리기** (홈 · 순정 지도 상단) | **⚡ 퀵 컨트롤** 열기 (`Wi-Fi` 길게 누르면 순정 Wi-Fi 설정 · 밝기 · 내비 음량 · 음성 메모) |
| **밑에서 위로 쓸어 올리기** (홈 · 내비 하단바) | **❄️ 공조 · 시트 팝업** 열기 (온도 · 바람 · `AUTO/A/C/SYNC` · `FRONT/REAR` · 통풍/열선 시트 · 핸들 열선) |
| **전체 메뉴 타일 꾹 누르기 (1초)** | **타일 편집 모드** (드래그 이동 · 숨기기 · 기본 숨김 타일 보이기) |
| **즐겨찾기(`☆`) 버튼** | 짧게: `ccNC 홈 테마` / 길게: `순정 5W 홈` *(기본 켜짐)* |
| **`MEDIA` 버튼** | 짧게: `ccNC 미디어 허브` / 길게: `순정 5W 미디어` *(기본 켜짐)* |
| **`SETUP` 버튼** | ccNC 설정 홈 / 순정 5W 설정 연동 |
| **순정 내비 하단바 `≡`** | 순정 지도 '메뉴'(경로 탐색 · 주변 정보 · 위치 저장 · 내 차 위치 공유 · 교통정보 · 화면 끄기) |
| **진단 로그 USB 저장** | 문제 발생 직후 USB 연결 → `설정 › ccNC 테마 설정 › 고급 › 진단 로그 USB에 저장` |

---

## 🎨 작업한 테마 갤러리 (Theme Gallery)

`화면구성 › 테마 설정`에서 **기본 ccNC 다크/주간 · 5W 파란 배경 · 디지털 액자**와 자체 제작 일러스트 **4종의 전용 테마(주간·야간 지원)**를 자유롭게 바꿀 수 있습니다.

### 1. 기본 ccNC 다크 & 5W 순정 파란 배경
| ccNC 기본 다크 | 5W 순정 파란 배경 |
| :---: | :---: |
| ![ccNC 다크](demo/home_dark.png) | ![5W 파란 배경](demo/home_blue.png) |

### 2. 크리스마스 테마 (겨울 밤 네이비 · 샴페인 골드 / 화이트 크리스마스 주간)
| 야간 (Night) | 주간 (Day) |
| :---: | :---: |
| ![크리스마스 야간](demo/theme_christmas_night.png) | ![크리스마스 주간](demo/theme_christmas_day.png) |

### 3. 카피바라 2D 테마 (코코아 나이트 · 버터 크림 골드)
| 야간 (Night) | 주간 (Day) |
| :---: | :---: |
| ![카피바라 야간](demo/theme_capybara_night.png) | ![카피바라 주간](demo/theme_capybara_day.png) |

### 4. 치즈냥이 2D 테마 (달빛 미드나잇 퍼플 · 문라이트 골드)
| 야간 (Night) | 주간 (Day) |
| :---: | :---: |
| ![치즈냥이 야간](demo/theme_cheesecat_night.png) | ![치즈냥이 주간](demo/theme_cheesecat_day.png) |

### 5. 시티팝 드라이브 테마 (미드나잇 바이올렛 · 로즈 마젠타 & 시안)
| 야간 (Night) | 주간 (Day) |
| :---: | :---: |
| ![시티팝 야간](demo/theme_citypop_night.png) | ![시티팝 주간](demo/theme_citypop_day.png) |

---

## 🌐 다국어 지원 (한국어 · English · Español)

`화면구성 › 테마 설정 › 언어`에서 **한국어 · English · Español**을 즉시 전환할 수 있으며, 메인 화면뿐 아니라 내비 하단바·재생 시트·분할창·공조 시트까지 한 번에 바뀝니다.

| English | Español |
| :---: | :---: |
| ![English Home](demo/home_en.png) | ![Español Home](demo/home_es.png) |

---

## 📜 출처 및 라이선스 (Credits & Licenses)

- **HMG 분할화면 위젯 모듈 (`1.0.69` · 선택 설치)**
  - 원작자: **`blackr` (`neev-c5g`)**
  - 원본 프로젝트:
    - [New Generation Theme for 5W (`https://github.com/neev-c5g/new-gen-theme-for-5w`)](https://github.com/neev-c5g/new-gen-theme-for-5w)
    - [분할화면 커스텀 (`https://github.com/neev-c5g/custom-split-widgets-5w`)](https://github.com/neev-c5g/custom-split-widgets-5w)
  - 본 저장소의 `tools/k8_split/` 및 선택 분할 위젯 패키지는 원작의 **비상업적 수정·2차 가공 및 원본 프로젝트 링크 명시** 조건에 따라 Gen5W ccNC 홈 테마와 호환되도록 수정·통합해 무료로 배포합니다.
  - HMG 후킹 런타임: [HMG-API (`https://github.com/Open-HMG/HMG-API`)](https://github.com/Open-HMG/HMG-API)
- **홈 2D 지도 자료 (`k8map2d.pack`)**
  - 도로·건물·지명: **© OpenStreetMap contributors** ([openstreetmap.org/copyright](https://www.openstreetmap.org/copyright)), [Open Database License (ODbL) 1.0](https://opendatacommons.org/licenses/odbl/1-0/)
  - 해안선(바다): OSM water polygons ([osmdata.openstreetmap.de](https://osmdata.openstreetmap.de))
  - 건물·상가명 보강: 공공데이터포털 소상공인시장진흥공단 상가(상권)정보(이용허락 제한 없음)

---

## 🛠 빌드 방법 & 안내

```bash
python build.py --sdk "<Android_SDK_경로>" --jdk "<JDK_경로>" --output "build/k8home-1.0.141.apk"
python tools/build_nemesis.py --home-apk "build/k8home-1.0.141.apk" --jdk "<JDK_경로>" --out "deliverables/검수전"
```

- **알려진 사항**: 처음 덮어 설치한 뒤 홈 버튼을 누르면 "홈 앱 선택"이 뜰 수 있으며 `88_ccNC_Theme → 항상`을 선택하면 고정됩니다. 분할 위젯 설정 앱(`1.0.5-k8`)은 원본 `kr.blackr.customsplit`과 서명이 달라 기존 원본이 설치된 경우 백업·제거 후 설치해야 합니다.
- **주의**: 개인이 제작한 프로젝트로 차량 순정 시스템 위에서 동작하는 NEMESIS 모듈입니다. 설치 및 사용은 본인 책임이며, 문제가 생기면 NEMESIS 매니저에서 제거하면 순정 상태로 복귀합니다.
- **문서**: [한방 설치 사진 설명서](docs/한방설치.md) · [네메시스 설치 가이드](docs/NEMESIS_INSTALL.md) · [개발 인수인계](docs/AI_HANDOFF.md) · [실차 확인 목록](docs/설정-차시험.md)
