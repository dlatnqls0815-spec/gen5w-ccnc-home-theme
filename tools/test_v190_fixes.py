#!/usr/bin/env python3
"""v1.0.190 회귀 테스트: 주행라인 순정 일치, 축척 오른쪽 이동, 스와이프/로딩 랙 제거, 공조 사전 워밍업, 8인치 설정 깨짐 방지."""
from pathlib import Path
import re
import sys

ROOT = Path(__file__).resolve().parents[1]


def read(rel):
    return (ROOT / rel).read_text(encoding="utf-8")


def main():
    map2d = read("src/io/github/k8home/Map2dView.java")
    motion = read("src/io/github/k8home/MapMotionView.java")
    home = read("src/io/github/k8home/HomeActivity.java")
    climate_svc = read("src/io/github/k8home/ClimateSheetService.java")
    climate_html = read("assets/climate_sheet.html")
    index_html = read("assets/index.html")
    manifest = read("AndroidManifest.xml")

    # 1. 버전 확인
    assert 'android:versionCode="419"' in manifest, "versionCode 419 누락"
    assert 'android:versionName="1.0.190"' in manifest, "versionName 1.0.190 누락"

    # 2. 주행라인 순정 ccNC 일치 (에메랄드 그린 + 채워진 화살촉 + 굵기)
    assert "routeCase = 0xFF0F6B4E, routeFill = 0xFF1CA075" in map2d, "기본 ccNC 순정 경로선 주간 색 누락"
    assert "p.routeCase = 0xFF0B523B; p.routeFill = 0xFF1FB584;" in map2d, "기본 ccNC 순정 경로선 야간 색 누락"
    assert "canvas.drawPath(chevronPath, fill);" in map2d, "순정 채워진 화살촉(FILL) 렌더링 누락"
    assert "ch.close();" in map2d, "닫힌 4점 화살촉 다각형 누락"
    assert "Math.max(10f, Math.min(20f, 11.5f * b.ppm))" in map2d, "순정 경로선 굵기 누락"

    # 3. 지도 축척 버튼 오른쪽 아래 + (i) 왼쪽 아래 + 라벨 회피
    assert "float left = Math.max(marginR, w - marginR - btnW)" in motion, "축척 버튼 오른쪽 아래 배치 누락"
    assert "float cx = margin + r, cy = hh - margin - r;" in motion, "(i) 버튼 왼쪽 아래 이동 누락"
    assert "place(w - h * mk * 0.315f, h - h * mk * 0.175f, w, h);" in map2d, "오른쪽 아래 축척 라벨 회피 누락"
    assert "place(0, h - h * mk * 0.06f, h * mk * 0.06f, h);" in map2d, "왼쪽 아래 (i) 라벨 회피 누락"

    # 4. 좌우 스와이프 + 음악 앨범 로딩 쉬머 랙 제거 + 터치 씹힘 방지
    assert ".shell.is-sliding .k8-shimmer:after" in index_html, "슬라이드 중 쉬머 숨김 규칙 누락"
    assert "display: none !important; -webkit-animation: none !important; animation: none !important;" in index_html, "쉬머 완전 정지 누락"
    assert "deferredMediaRefreshAfterSlide" in index_html, "스와이프 중 미디어/커버 리페인트 지연 누락"
    assert "if (!slide.hasMoved)" in index_html, "첫 스와이프 이동 즉시 반영 누락"
    assert "document.addEventListener('touchcancel', function ()" in index_html, "touchcancel 안전 정산 누락"
    assert "resumeMapAfterSwipe" in home, "HomeActivity 스와이프 끝 2D 지도 재개 유예 누락"
    assert "if (dx >= dy && map2dView != null)" in home, "홈 전영역 가로 스와이프 시 2D 지도 즉시 정지 누락"

    # 5. 공조 팝업 사전 워밍업 및 재워밍업
    assert "ClimateSheetService.prewarm(getApplicationContext());" in home, "HomeActivity 공조 시트 사전 워밍업 누락"
    assert 'PREWARM = "io.github.k8home.action.PREWARM_CLIMATE_SHEET"' in climate_svc, "ClimateSheetService PREWARM 액션 누락"
    assert "boolean rewarmAfter = !destroying && !side && web != null;" in climate_svc, "닫기 후 자동 재워밍업 누락"
    assert "reopen: function (day, lang, json)" in climate_html, "climate_sheet.html reopen 함수 누락"
    assert "if (!w || !h || w < 200 || h < 200) return;" in climate_html, "climate_sheet.html 비정상 크기 가드 누락"

    # 6. 8인치 설정 화면 설명 글자 세로 깨짐 방지
    assert ".legacy button.detail-settings-row.has-out > span:first-child { display: block; max-width: 68%; padding-right: 0; word-break: keep-all; }" in index_html, "has-out 중복 padding-right 제거 누락"
    assert "padding-right: 37.333vh" not in index_html, "8인치 찌그러짐 원인(padding-right: 37.333vh)이 남아있음"

    print("TEST_V190_FIXES_OK")


if __name__ == "__main__":
    main()
