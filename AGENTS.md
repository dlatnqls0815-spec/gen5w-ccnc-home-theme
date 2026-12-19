# K8 ccNC 홈 테마 — 작업 규칙 (모든 AI 공통)

먼저 `docs/AI_HANDOFF.md` 맨 위(최신)를 읽는다. 차 확인 순서는 `docs/설정-차시험.md` 2-8절.

## 공통 개발·검수 원칙 (모든 AI 세션 필수)

1. **선(先) 전체 분석**: 단순히 요청한 기능만 구현하지 말고, 전체 프로젝트 구조와 기존 기능·의존 관계를 먼저 분석한다.
2. **원본 확인 및 최대 재사용**: 깃허브 참고 자료(`private/new-gen-theme`, `private/blackr-split`, `private/blackr-theme`, `private/hmg-k8-ref`, `tools/k8_split/` 등)가 있다면 원본 소스와 동작 방식을 먼저 확인하고, 기존에 구현된 기능을 최대한 재사용한다.
3. **선제적 개선 제안**: 요청한 방식보다 더 효율적이고 안정적인 방법이 있다면 먼저 제안하고, 작업 중 발견한 놓친 문제나 개선점도 적극 찾는다.
4. **차량 환경 종합 고려**: 차량(Android 4.4 KitKat·Chrome 30·저사양 CPU/메모리) 성능, 메모리, 차량별 옵션 호환성, 유지보수, 기존 기능에 미치는 영향까지 함께 고려한다.
5. **전체 검수 및 사실 기반 보고**: 수정 후에는 관련 화면 전체를 검수하고, 실제 실행 화면을 사진(에뮬레이터/실차 구분 명시)으로 남긴다. 직접 확인하지 못한 부분은 확인했다고 말하지 않는다(미확인으로 명시).
6. **사용자 사전 승인 필수**: 기존 차량 제어 방식 변경(차량 설정 쓰기, CAN/LIN/Binder 제어 경로 변경 등)과 실차 설치·모듈 설치는 반드시 사용자 승인을 받은 뒤 진행한다.

## 상단바·하단바 비율을 틀지 않는다

- 위쪽 줄(`#top-bar`)과 아래쪽 줄(`#detail-bottom-bar`, `assets/navbar.html`)의 크기·자리·바탕색은
  `tools/bar_baseline.json` 에 기준값으로 묶여 있다. 다른 화면을 고치다가 이 값이 바뀌면 안 된다.
- 고친 뒤 반드시 `node tools/bar_guard.cjs` 를 돌린다. "기준값과 같음"이 나와야 한다.
  `tools/build_nemesis.py` 도 빌드 전에 이 검사를 돌리고, 다르면 묶음을 만들지 않는다.
- 설정처럼 가운데 칸이 없는 화면의 하단바는 **순정 ccNC 와 같이 양쪽 칸만 있고 가운데가 비어 있는 것이 맞다.**
  한 줄로 이어 붙이지 않는다.
- 기준값과 별개로 **늘 지켜야 하는 규칙**(기준값을 새로 써도 통과하지 않는다):
  ① 가운데 칸이 없는 하단바의 가운데는 위 화면과 같은 #000 이라 경계가 보이지 않는다.
  ② 설정(`.stock-settings-layout .detail-settings-main`)·화면구성(`.screenlayout-stage > .sl-main`)의 세로선은
     하단바 왼쪽 칸 끝(24.4%)·오른쪽 칸 시작(75.2%)과 1px 안에서 맞는다. 하단바를 옮기지 말고 화면 칸을 맞춘다.
  ③ 설정·화면구성은 순정 ccNC 처럼 가운데 칸만 하단바의 빈 가운데까지 내려 쓰고(`#shell.under-bar`, `syncUnderBar`),
     왼쪽 메뉴·오른쪽 그림 칸은 하단바 위에서 끝난다.
- 두 줄을 일부러 바꿔야 하면 사용자에게 먼저 묻고, 승인 뒤에만 `node tools/bar_guard.cjs --update` 로 기준값을 새로 쓴다.
  기준값 파일을 손으로 고치거나 검사를 끄지 않는다(`K8_SKIP_BAR_GUARD=1` 은 Edge 가 없는 PC 에서만).

## 차 화면(Chrome 30)

- `python tools/c30_check.py assets/index.html assets/navbar.html` 이 0곳이어야 한다.
- 차 흉내 비교: `node tools/c30_preview.cjs` (사진은 `captures/c30/`, 커밋하지 않음).

## 도우미는 root 로 띄워 log 그룹으로 내려간다 (0.5.0-test130)

- NEMESIS keys 서비스는 `uid=root` 이고, 도우미(`HelperLaunch`)가 곧바로 uid system·gid log(1007)로 내려가 자신을 다시 실행한다.
  `uid=system` 으로 되돌리면 부팅 뒤 도우미가 순정 내비(u0_a19)의 ExSL 로그를 못 읽어 경로 선택·좌표 찍기·내비 하위 화면이
  조용히 안 된다(Android 4.4 커널 로거는 log 그룹이 없으면 자기 uid 로그만 보여 줌). `build_nemesis.py` 가 되돌린 묶음을 막는다.
- 도우미·`keys.sh` 를 바꾸면 `python tools/helper_exsl_emu.py --package <USB zip>`(에뮬레이터)를 돌린다.
- 경로 선택·좌표 찍기 실차 확인은 adb 설치 직후가 아니라 **시동을 껐다 켠 뒤** 한다. 설치 직후엔 adb 셸 권한을 물려받아 늘 되므로 고장이 숨는다.

## 지켜야 할 것

- Windows용 `가사 USB 만들기`는 차량 테마 배포와 별개다. 사용자가 가사 USB의 GitHub 배포를 별도로 요청한 경우에만 `lyrics-usb-v<버전>` 태그의 릴리스에 Windows ZIP을 올린다. 차량 테마 `main` 배포에 ZIP을 포함하지 않고 가사 USB 릴리스를 Latest로 지정하지 않는다.
- 차량 설정 쓰기, CAN/LIN/Binder 송신, 모듈 설치는 사용자 승인 전 금지.
- 도우미(helper) 코드나 앱 동작을 바꾸면 `AndroidManifest.xml` 버전과 `tools/build_nemesis.py` 의 `HOME_PACKAGE_VERSION` 을 올린다.
- `captures/`, `private/`, 설명서 사진, 차 IP·기기 식별 정보는 커밋하지 않는다.
