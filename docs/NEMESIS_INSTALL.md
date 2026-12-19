# Gen5W 네메시스 패키지

> **처음 설치라면 [한방 설치 설명서](한방설치.md)** 를 보세요. 테마 + 분할 + 홈 지도를 USB 하나(`NEMESIS.data` 설치 목록 하나)로 한 번에 설치합니다.

## ccNC 홈 테마

- `Gen5W-ccNC-Home-NEMESIS-<버전>-USB.zip`에 독립형 ccNC 홈 APK가 들어 있다. 서개모나 HMG-API 의존성이 없다.
- ZIP을 풀어 `NEMESIS.data`와 `packages`를 USB 최상위에 둔다. 정차 상태에서 **Package Store → USB → 88_ccNC_Theme**을 설치하고 **My Packages → 88_ccNC_Theme → Launch**를 누른다. [NEMESIS 패키지 문서](https://github.com/xwtk/hmg_nemesis/blob/main/05-Packages.md#3-applications--appn)
- 0.4.14 패키지부터 Gen5W 실차 설치·Launch와 블루투스 곡 정보 표시를 확인했다.
- 홈의 지도 카드는 순정 내비를 연다. 내비 위 ccNC 하단바는 **테마 설정**에서 켤 수 있으며, 최신 배포판에서는 설치 즉시 기본으로 켜진다.
- 패키지를 다시 만들려면 서명한 ccNC Home APK를 `python tools/build_nemesis.py --home-apk "<APK 경로>" --out "<출력 폴더>"`에 넘긴다. APK를 재빌드하거나 재서명하지 않는다.

## 순정 바로가기 0.4.13

네메시스 `kind=sh` 등록 방식을 사용한다. 네메시스 Manager가 순정 앱을 여는 명령만 실행한다. 각 바로가기는 순정 화면 하나를 연다.

## 차량에서 사용

- 매니저 왼쪽 **My Packages**에서 **Gen5W Navigation**을 선택하고, 상세 화면 하단의 **Launch**를 누르면 순정 지도가 열린다.
- **Gen5W Media**, **Gen5W Bluetooth Phone**, **Gen5W Radio**, **Gen5W Bluetooth Audio**, **Gen5W USB Music**, **Gen5W Sounds of Nature**, **Gen5W Phone Projection**, **Gen5W Settings**, **Gen5W Vehicle Settings**, **Gen5W Driver Profile**도 각각 같은 방식으로 연다.
- USB로 설치할 때는 ZIP을 풀고 `NEMESIS.data`와 `packages`를 USB 최상위에 둔다. 기존 `NEMESIS.data`가 있으면 백업한다. **Package Store → USB**에서 필요한 항목을 선택해 설치한다. [NEMESIS 공식 패키지 문서](https://github.com/xwtk/hmg_nemesis/blob/main/05-Packages.md)
- 제거는 해당 항목의 **Uninstall**을 사용한다.
- USB 저장 장치가 연결되지 않으면 **Gen5W USB Music → Launch**가 순정 미디어 선택 화면을 연다.

## 빌드

```powershell
python tools/build_nemesis.py --out "<출력 폴더>"
```
