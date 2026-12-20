# 분할 모듈 1.0.68 · 위젯 설정 앱 포함

설정에서 **추가**를 누르면 오른쪽 사용 목록에 들어간다. 위아래 화살표로 순서를 바꾸거나 이름을 길게 눌러 원하는 위치로 끈다. **빼기**는 목록에서만 제거한다. 위젯을 끈 상태에서도 다음에 사용할 순서를 편집할 수 있다.

**기존 원작 설정 앱 사용 차량은 설치 보류.** 같은 패키지 이름에 서명이 달라 새 화면을 덮어쓸 수 없다. 기존 앱 삭제 시 설정도 지워진다. 실차 변경 전 사용자 승인과 별도 설정 백업이 필요하다. K8 버전 간 업데이트에는 같은 로컬 앱 서명 키를 사용한다.

- 빌드할 때 기존 1.0.3 원본 외에 `private/new-gen-theme/split/app/src/kr/blackr/split/addons`의 AddonPager와 PageOrdering이 필요하다. `overlay.py`에서 두 파일의 내용이 예상한 버전과 일치하는지 검사한다.
- `build.py`가 설정 앱을 다시 빌드해 위젯 묶음 안에 넣는다. `check_packages.py`로 새 앱 포함 여부와 서명을 검사한다. 홈과 선택 확장팩은 별도 파일이다.
- 네메시스에서 패널과 손잡이를 숨기는 동안 기존 차량 열림 설정은 유지한다. 실차 확인은 열린 상태와 닫힌 상태에서 각각 네메시스에 들어갔다가 지도에 돌아와 비교한다.

# K8 1.0.35 순정 640px 분할 위젯 (깃허브 원본 비율 · 시계 없음 · 순정 손잡이 숨김)

홈 하단바를 사용하므로 선택 USB에는 `custom-split-main`만 포함한다. 1.0.35부터 오른쪽 중복 시계(`PanelClock`)를 제거해 깃허브 원본과 동일한 `INSET=12`(`616×602`) 카드 비율을 사용하고, 깃허브 1.0.4 배포본의 `EdgeHandle`(`PanelEdgeHandle.java`)을 통합해 순정 분할 손잡이(`▶`, `SS_Button_Window`)와 `scrollBtnLayer`를 숨긴다.
PC에서 `python tools/k8_split/build.py`, `python tools/k8_split/pack.py`, `python tools/k8_split/check_packages.py`, `python tools/k8_split/check_upstream.py` 통과. 결과는 `private/k8-1.0.35-pc/`. Chrome 30 검사 0곳, 상·하단바 32개 화면 기준 일치, 에뮬레이터 `K8_LEASE_OK` 및 `card=12,12,616x602` 3종 위젯 시각 확인 완료.

---

# K8 1.0.34 순정 640px 분할 위젯

홈 하단바를 사용하므로 선택 USB에는 custom-split-main만 포함한다. 기존 Blackr 하단바가 켜져 있으면 별도 확인이 필요하다. 차량 설치·삭제·재부팅은 하지 않았다.
PC에서 python tools/k8_split/pack.py 후 python tools/k8_split/check_packages.py 통과. 결과는 private/k8-1.0.34-pc/. Chrome 30 검사 0곳, 상·하단바 32개 화면 기준 일치.

---

이하는 1.0.33 이전 시험 기록이다.

# K8 전체 지도 위 오른쪽 476px 시험본

**차량 적용 보류.** 실차 창 너비, 지도 잘림, 터치, 카메라, 재시동 검증이 끝나지 않았다.
`private/k8-overlay-bench`는 PC 검수용이다. 자동 설치나 차량 쓰기는 없다. 원본과 모듈 ID가 같아도
로컬 서명 키가 달라 원본 위에 업데이트할 수 없다. 원본 삭제·교체나 실차 시험은 별도 승인을 받는다.
모듈의 실제 로딩과 창 배치 검증은 별개이며, 양쪽 경로 중 하나만 동작할 수도 있다.
정확한 분할이 확인되기 전에는 기존 설정과 설치본을 유지한다.
이전 `private/k8-split-bench`의 지도 축소용 모듈은 사용하지 않는다.

## 1.0.33 기본 테마와 선택 확장팩

기본 USB에는 홈 앱과 도우미가 들어 있다. HMG-API 없이 기존 하단바와 기본 분할 설정을 쓸 수 있다.
가사·날씨·하이브리드 위젯을 제공하는 코드는 데이터를 가진 홈에 남겨 두고, 차량에서는 확장팩이 켜져 있을 때만 연결을 받는다.
확장 USB는 네메시스 목록 형식이다. 기본 테마 1.0.33과 HMG-API 1.0.2 이상을 요구한다.
하단바와 분할 위젯을 순서대로 등록하는 두 항목이며 제거는 역순이다. 두 USB를 같은 위치에 풀면 NEMESIS.data가 겹친다.
분할 위젯 설정에서 하단바 유지와 원하는 위젯 선택이 필요하다.

홈은 설정 앱과 HMG 공개 상태 및 모듈 설명을 함께 확인한다. 원본 모듈을 확장팩으로 간주하지 않는다.
홈이 열릴 때와 앱·모듈 상태가 바뀔 때 갱신한다. 하단바만 켜지면 하단바 설정만 연결하고 위젯 단추는 숨긴다.
모두 끄면 기본 하단바와 페이지 설정을 다시 사용한다. 사용자가 저장한 켬·끔 값과 위젯 순서는 변경하지 않는다.
확장 모듈 활성 상태는 지도에서 실제로 작동하는지까지 보증하지 않는다.

1. 기본 APK와 홈 USB를 기존 도구로 빌드해 `private/k8-overlay-bench/home`에 홈 USB를 둔다.
2. `python tools/k8_split/build.py` 후 `python tools/k8_split/pack.py`로 `private/k8-1.0.33-pc`에 두 USB와 해시·안내를 만든다.
3. `python tools/k8_split/check_packages.py`로 각 묶음의 분리, 설치 의존성, 서명과 버전을 확인한다.
4. `python tools/k8_split/check_extension.py`는 에뮬레이터에서 모의 앱과 실제 모듈 설명을 사용해 상태 전환과 설정 보존을 확인한다.
   `node tools/widget_test/check_extension.cjs`는 PC에서 설정 화면과 단추를 검사한다. 두 검사 모두 모듈을 설치하지 않는다.

## 입력

프로젝트의 `private` 아래에서 다음 원본을 사용했다. 빌드에 인터넷은 필요 없다.

- [Blackr 원본](https://github.com/b-lack-kr/ccnc-theme-for-5w) · [현재 저장소](https://github.com/neev-c5g/ccnc-theme-for-5w) → `blackr-theme` (2a012d1f), [1.0.4 모듈](https://github.com/neev-c5g/ccnc-theme-for-5w/releases/tag/v1.0.4) → `blackr-base.zip`
- [분할화면 커스텀과 위젯 SDK](https://github.com/neev-c5g/custom-split-widgets-5w) → `blackr-split` (dc00544d), 1.0.3 패키지 포함
- [HMG-API](https://github.com/Open-HMG/HMG-API) → `hmg-k8-ref` (81d98643)

## PC 확인

- JDK 17, SDK 19, build-tools 35.0.1에서 `python tools/k8_split/build.py` 실행. 원본 압축 파일 해시,
  메서드별 변경 개수, 출력 DEX와 새 서명을 확인한다. 키는 `private/k8-split-keys` 안에만 둔다.
- 1.0.33도 테마 1.0.4와 위젯 1.0.3을 사용한다. 사용자 제공 1.0.9는 기능 비교에만 사용했다.
  하단바 미디어 폭은 476/1920이고 원본 내비 처리와 길안내 터치 계산은 유지한다.
  공개 소스와 배포본이 달라 SDK cmdline-tools/latest의 dexlib2, Guava로 원본 DEX의 지정한 지점만 연결한다.
  `ThemePatch.java`와 `K8Media.java`가 하단바 곡 전환, 카메라 표시, 지도 창 확인, 길안내 잔량 제거를 담당한다.
  길안내 버튼 선택은 기존 ThemeSettings 앱과 연결하고 기존 시동 AV 꺼짐 처리도 유지한다.
  `python tools/k8_split/check_bar.py`는 에뮬레이터에서 시험본의 하단바 시작점, 길안내 기준, 1920px 유지 조건을 검사한다.
- 위젯 1.0.3의 공개 소스를 검사하고 `overlay.py`로 임시 사본을 만든 뒤 다시 컴파일한다. 전체 지도 위 오른쪽 창 2045만
  x=1280 폭 640에서 x=1444 폭 476 높이 635로 변경한다. 화면 정책, 내비 창, 별도 알림 창과 손잡이는 조절하지 않는다.
  원본의 하단바 유지 설정과 내비 전면 상태가 필요하다. 창과 내부 패널 위치·크기가 맞고 원본 하단바가 전체 폭 유지 신호를 보내야 한다.
  4초간 확인되지 않으면 창 복원을 시도하고 분할을 닫을 때까지 해당 창의 재시도를 중단한다. 이 신호는 지도 픽셀 확인을 대신할 수 없다.
- `build/k8home-1.0.33.apk` 준비 후 `python tools/widget_test/check.py` 실행. **에뮬레이터 5580 전용**으로 홈 앱과 시험 앱을 설치한다.
  Blackr의 실제 검색·구독 코드를 쓰며, 예시 데이터 요청만 추가한다. `--live`는 예시를 끈다.
  `private/widget-test`에 개별 화면과 비교 화면을 남긴다. 세 칸 동시 표시는 비교용이다.
- `python tools/widget_test/check.py --preview`는 1920px 모의 지도와 모의 하단바 위에 같은 StockPanelCover와 시계를 사용한다.
  모의 창에서 위치와 크기 복원도 검사한다. 기본 둥근 설정 기준으로 위쪽은 83px, 좌우와 아래 여백은 12px, 불투명한 카드는 452×540이다.
  `python tools/widget_test/check_overlay.py`로 세 위젯 전환 및 닫기·다시 열기 전후의 지도와 시계 주변을 비교한다.
  실차 HMG 로딩과 순정 내비 동작은 이 시험에 포함되지 않는다.
- `python tools/k8_split/verify.py --self-test`는 모의 창 검사다. 실차 확인을 대신하지 않는다.
- `python tools/k8_split/check_upstream.py`로 원본 검사 16개와 재시동·카메라 복원 조건을 확인한다.
  `node tools/widget_test/check_battery.cjs`는 Edge에서 배터리 값 누락, 오류, 0칸과 8칸을 포함한 8가지 입력을 확인한다.
  `python tools/widget_test/check.py --bench --cycles 84`는 12화면씩 84회 실행한다.
  명령 종료 후에도 검사가 계속된다. 에뮬레이터의 K8Bench 기록에서 마지막 `DONE steps=1008 errors=0`과 메모리 추이를 확인한다.
  `python tools/k8_split/check_packages.py`는 홈 USB 내용, 모듈 파일 해시, 두 모듈의 상태 신호, APK 서명과 버전을 검사한다.

## 재시동과 카메라

- 기존 위젯 선택 키 `last_page`와 같은 앱 전용 저장소에 `k8_open`을 기록한다. 통화·공조 임시 화면을 제외한다.
  처음 사용하거나 사용자가 직접 닫은 상태에서는 자동으로 열지 않는다.
- 재시동이나 후진 화면 종료 후 이전에 열려 있던 경우에만 순정 지도 화면이 앞에 있는지 본다.
  테마가 지도 포커스와 1920×720 창, 표시된 1920px 하단바를 확인하고 위젯 호스트에 응답한다.
  응답이 1.5초간 안정적이면 순정 분할 상태를 다시 읽고 닫혀 있을 때 한 번만 손잡이를 작동한다.
  지도 화면에서 30초 동안 확인되지 않으면 자동 열기를 중단한다.
- 카메라 상태는 기존 테마의 표시 신호를 사용한다. 위젯은 순정 창으로 복원하고 테마 하단바는 숨긴다.
  차량에서 두 모듈이 함께 작동해야 한다. 실제 카메라 신호의 도착 여부와 화면 우선순위는 실차 확인 사항이다.

## 실차 확인 조건

정차 상태에서 별도 승인 뒤에만 시험한다. 기존 테마 하단바와 Blackr 하단바를 동시에 켜지 않는다.
지도 분할을 열고 닫은 두 상태의 창 기록을 로컬에서
`python tools/k8_split/verify.py --open <열림기록> --closed <닫힘기록>`으로 비교한다.
열림과 닫힘 모두 지도 1920×720이어야 한다. 열림 상태의 오른쪽 창은 [1444,0]~[1920,635]이어야 한다.
창 검사만으로 지도 내부가 잘리지 않았는지 알 수 없다. 지도 경계, 길안내 단추, 좌표 선택, 위젯 전환,
후진 카메라 진입·복귀, 시동 재시작 뒤 동작까지 확인한다. 한 항목이라도 실패하면 배포하지 않는다.
