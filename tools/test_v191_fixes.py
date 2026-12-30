#!/usr/bin/env python3
"""v1.0.191 회귀 테스트:
- 클로드·지피티 합동 분석 확정 결함 3종(touchcancel 이중 리스너, flushSlideMove 마지막 좌표 누락, showPage 도착 페이지 숨김 역전) 제거
- 좌우 스와이프 GPU 최적화(CSS transition, .deck overflow:hidden 상시화, .shell is-sliding 제거, 둥근 모서리 마스크 제거, .legacy 1x DPR 캔버스, 스와이프 끝 updateAllStatuses 지연)
- 순수 Android 네이티브 60fps 공조·시트 팝업(ClimateNativeSheetView, K8Ui-Medium 폰트, post() 60fps 애니메이션, 두 번째 WebView 제거)
- 하단바(navbar.html) 300ms 클릭 지연 제거 및 상향 공조 스와이프 즉시 반응
- v1.0.190 핵심 회귀(순정 주행라인, 오른쪽 아래 축척, 8인치 설정 깨짐 방지) 유지
"""
import re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]


def read(rel: str) -> str:
    return (ROOT / rel).read_text(encoding="utf-8")


def main():
    manifest = read("AndroidManifest.xml")
    index_html = read("assets/index.html")
    navbar_html = read("assets/navbar.html")
    climate_html = read("assets/climate_sheet.html")
    marquee_js = read("assets/marquee.js")
    home = read("src/io/github/k8home/HomeActivity.java")
    map2d = read("src/io/github/k8home/Map2dView.java")
    motion = read("src/io/github/k8home/MapMotionView.java")
    climate_svc = read("src/io/github/k8home/ClimateSheetService.java")
    native_sheet = read("src/io/github/k8home/ClimateNativeSheetView.java")

    # 1. 버전 확인
    code = int(re.search(r'android:versionCode="(\d+)"', manifest).group(1))
    assert code >= 420, "versionCode %d < 420(1.0.191)" % code

    # 2. v1.0.190 확정 결함 3종 제거 검증
    assert index_html.count("document.addEventListener('touchcancel'") == 2, "중복 document touchcancel 리스너 잔존"
    assert "document.addEventListener('touchcancel', handleTouchCancelOrBlur, false);" in index_html, "단일 touchcancel 통합 핸들러 누락"
    assert "if (typeof slide.pendingX === 'number' && slide.pendingX !== slide.offset)" in index_html, "flushSlideMove 마지막 좌표 반영 누락"
    assert "clearPageSlide(next);" in index_html, "showPage 도착 페이지 보존 clearPageSlide(next) 누락"

    # 3. 좌우 스와이프 GPU·DOM 병목 제거 검증
    assert "top: 11.5%; left: 2.2%; right: 2.2%; bottom: 9.5%;" in index_html
    assert "position: absolute; z-index: 5; overflow: hidden;" in index_html, ".deck 상시 overflow:hidden 누락"
    assert ".legacy .hcard, .legacy .set-card, .legacy .app-tile { border-radius: 0; box-shadow: none; }" in index_html, ".legacy 카드 둥근 모서리 마스크 제거 누락"
    assert ".legacy .hcard, .legacy .app-tile, .legacy .circle-btn { -webkit-transition: none; transition: none; }" in index_html, ".legacy 카드 불필요 트랜지션 제거 누락"
    assert ".legacy .k8-shimmer:after, .legacy .k8-skel-line:after {" in index_html, ".legacy 무한 쉬머 정적화 누락"
    assert ".legacy .shell[data-bg=\"dark\"][data-season=\"none\"]:not(.standby-frame) .wallpaper { display: none !important; }" in index_html, "다크 배경 숨김 캔버스 display:none 누락"
    assert "var isLegacyDeckCanvas" in index_html, ".legacy 덱 캔버스 1x DPR 고정 누락"
    assert "if ((deckToDeck && fromCommittedSlide) || (suppressDetailCssAnim" in index_html and "pendingDeferredStatuses = true;" in index_html, "스와이프 완료 프레임 updateAllStatuses 지연 누락"
    assert "pending.current.style.webkitTransition = trW;" in index_html, "settleSlide CSS GPU transition 전환 누락"
    assert "touchQuietUntil" in marquee_js, "marquee.js 터치 즉시 정지 누락"

    # 4. 순수 Android 네이티브 공조·시트 팝업(ClimateNativeSheetView) 검증
    assert "class ClimateNativeSheetView extends FrameLayout" in native_sheet, "ClimateNativeSheetView 누락"
    assert 'Typeface.createFromAsset(ctx.getAssets(), "fonts/K8Ui-Medium.ttf")' in native_sheet, "네이티브 공조 K8Ui-Medium 폰트 누락"
    assert "sheetBox.post(new Runnable()" in native_sheet, "네이티브 공조 첫 레이아웃 직후 60fps 애니메이션 누락"
    assert "ClimateNativeSheetView nativeSheet;" in climate_svc, "ClimateSheetService 네이티브 시트 연동 누락"
    assert "ClimateSheetService.prewarm(" not in home, "HomeActivity 불필요 WebView prewarm 잔존"
    assert "if (swipePaused) {" in map2d, "Map2dView 스와이프 중 invalidate 차단 누락"

    # 5. 하단바(navbar.html) 0ms 즉시 탭 & 공조 스와이프 가속 검증
    assert "function findBarButton(node)" in navbar_html, "하단바 touchend 즉시 버튼 클릭 가속 누락"
    assert "if (dy < -16 && Math.abs(dy) > Math.abs(dx) * 1.25)" in navbar_html, "하단바 공조 스와이프 -16px 즉시 오픈 누락"
    assert "transition: left" not in navbar_html and "transition: width" not in navbar_html, "하단바 left/width 리플로우 트랜지션 잔존"
    assert "translate3d(0,104%,0)" in climate_html, "climate_sheet translate3d 전용 이동 누락"

    # 6. v1.0.190 핵심 회귀(순정 주행라인, 오른쪽 아래 축척, 8인치 설정) 유지 확인
    assert "routeCase = 0xFF0F6B4E, routeFill = 0xFF1CA075" in map2d, "순정 경로선 주간 색 회귀"
    assert "canvas.drawPath(chevronPath, fill);" in map2d, "채워진 화살촉 회귀"
    assert "float left = Math.max(marginR, w - marginR - btnW)" in motion, "축척 오른쪽 아래 회귀"
    assert "padding-right: 37.333vh" not in index_html, "8인치 설정 깨짐 회귀"

    print("ALL_V191_TESTS_PASSED")


if __name__ == "__main__":
    main()
