# ccNC 테마 PC 검수

## 1.0.52 화면 사용법

| ccNC 테마 설정 | 조작 |
|---|---|
| 화면·테마 | 주야간 테마 분리를 켜고 주간 테마와 야간 테마를 각각 눌러 변경한다. 자동 모드는 차량에서 받은 주야간 신호를 따른다. 기본 ccNC는 검정 배경을 유지한다. |
| 홈 카드 | 기본·지도 확대·미디어 확대 중 하나를 고르고 화살표로 순서를 바꾼다. 홈에서 길게 눌러 끌어도 된다. 오른쪽 축소 그림은 선택된 카드 순서와 테마를 보여 주며 지도는 예시 화면이다. |
| 분할 화면 | 별표를 누르면 기본 지도 분할 칸의 첫 페이지로 이동한다. 별표를 끄면 마지막으로 본 페이지를 다시 연다. 다른 항목을 맨 앞으로 옮겨도 별표가 풀린다. 외부 확장팩은 자체 위젯 설정을 사용한다. |
| 대기 화면 | 시계 오른쪽 톱니바퀴에서 디지털·아날로그·슬림 중 하나를 고른다. |
| 주행 통계 | 진입할 때와 새로고침을 누를 때 이번 주행 시간·거리와 차량의 평균 연비를 읽는다. 연비 집계 구간은 차량 기준이다. 수신되지 않은 값은 – 로 표시한다. PC 브라우저는 예시 값을 쓴다. |
| 고급 | 테마 설정 백업은 이 기기에 1개만 보관하며 다시 누르면 덮어쓴다. 복원은 4초 안에 두 번 누른다. 적용 시 테마 화면이 다시 열린다. |

백업에는 테마·배경 선택, 홈 구성, 대기 시계, 화면 색온도, 앱 타일 배치, 분할 페이지와 일부 바로가기 순서가 들어간다. 사진 파일, 사용자 이름, 검색 기록, 앱 설치 정보, 시스템 언어와 차량 설정은 제외한다. 앱 데이터 삭제나 기기 교체 후 복구할 수 없다.

## PC 검사

프로젝트 폴더에서 PowerShell로 실행한다. 이 PC의 Node와 Playwright가 있는 경로를 사용한다.

```powershell
$env:Path = "$env:LOCALAPPDATA\k8-tools\node;$env:Path"
$env:K8_PLAYWRIGHT = "$env:LOCALAPPDATA\k8-tools\pw\node_modules\playwright-core"
python -X utf8 tools/c30_check.py assets/index.html assets/navbar.html assets/split_panel.html
node tools/bar_guard.cjs
node tools/theme_qa.cjs
```

- 5개 테마 × 주야간 2가지 × 3개 언어로 홈, 전체 메뉴, 화면·테마, 홈 카드, 분할 화면, 대기 설정, 주행 통계, 미디어, 전화, 설정을 확인한다.
- `captures/qa/report.json`에 요소 범위·겹침·글자 넘침, 오류와 자바스크립트 메모리를 기록한다. 홈과 테마 설정은 항상 캡처하며, 나머지는 문제가 감지되면 저장한다. 모든 화면은 환경 변수 `K8_SHOTS=1`로 저장한다.
- 반복 횟수는 `K8_CYCLES`로 지정한다. 기본 100회이며, 한 번에 설정·앱 목록·홈을 순회한다. 메모리는 가비지 수집 직후의 브라우저 자바스크립트 사용량이다. 차량 앱의 전체 메모리와 실제 반응 속도는 따로 확인한다.

## Android 4.4 에뮬레이터 검사

PC의 `emulator-5580`에서만 실행한다. 같은 에뮬레이터를 쓰는 시험은 순서대로 실행한다. 앱과 USB 묶음은 동일한 버전으로 맞춘다.

```powershell
$apk = "build/k8home-1.0.52.apk"
$zip = "private/k8-1.0.52-pc/Gen5W-ccNC-Home-NEMESIS-1.0.52-USB.zip"
node tools/emu_screens.cjs --apk $apk --only home,screenlayout,screenlayout-home,screenlayout-clock,screenlayout-split,screenlayout-trip
python tools/widget_test/render_check.py
python tools/widget_test/check.py --mydrive --pulse
python tools/widget_test/check.py --vehicle
python tools/helper_exsl_emu.py --package $zip
python tools/emu_tbt.py --package $zip
```

- 렌더러 검사는 실제 그리기 코드에 문·창문·하향등·상향등·브레이크·엑셀 변화를 넣고 원래 값으로 복귀한 뒤 전체 픽셀을 비교한다.
- 분할 호스트 검사는 데모 엑셀 48% → 0%가 최소 두 차례 실제 화면에 표시되는지 본다. 네이티브 그리기와 4개 띠 전송을 함께 확인한다.
- 실차 확인은 `설정-차시험.md` 2-8절을 따른다. 시동 재시작 뒤 내비와 핸들 버튼, 실제 위젯 터치와 반응 시간, 경로 안내를 확인한다. 운전 중 화면 조작은 하지 않는다.
- 정식 배포 시 해당 릴리스의 버전·파일명·설치 링크를 한국어·영어·스페인어 안내와 일치시킨다. PC 검수본을 정식 배포로 표시하지 않는다.
