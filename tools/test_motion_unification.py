#!/usr/bin/env python3
"""모션 프리셋 통일 및 짝 타이머 정합성 회귀 테스트."""
from pathlib import Path
import re

ROOT = Path(__file__).resolve().parents[1]
OUT_QUINT = "cubic-bezier(0.22, 1, 0.36, 1)"
OUT_QUINT_COMPACT = "cubic-bezier(0.22,1,0.36,1)"
OUT_CUBIC = "cubic-bezier(0.22, 0.61, 0.36, 1)"
OUT_CUBIC_COMPACT = "cubic-bezier(0.22,0.61,0.36,1)"


def read(rel):
    return (ROOT / rel).read_text(encoding="utf-8")


def main():
    index_html = read("assets/index.html")
    navbar_html = read("assets/navbar.html")
    climate_html = read("assets/climate_sheet.html")
    media_html = read("assets/media_sheet.html")
    quick_html = read("assets/quick_sheet.html")
    split_html = read("assets/split_panel.html")
    motion_js = read("assets/motion.js")
    climate_java = read("src/io/github/k8home/ClimateNativeSheetView.java")
    home_enter = read("res/anim/k8_home_enter.xml")
    home_exit = read("res/anim/k8_home_exit.xml")
    direct_enter = read("res/anim/k8_direct_enter.xml")
    direct_exit = read("res/anim/k8_direct_exit.xml")

    # 1. 누름 반응 80ms OutCubic 통일 + 무거운 속성 전환 제거
    assert ".08s " + OUT_CUBIC_COMPACT in motion_js, "motion.js 키 눌림 80ms OutCubic 누락"
    assert ".08s " + OUT_CUBIC in index_html, "index.html 80ms 누름 프리셋 누락"
    assert ".08s " + OUT_CUBIC in quick_html, "quick_sheet.html .qc-val 80ms 누락"
    assert "transition: background .15s, border-color .15s" not in index_html, ".circle-btn 무거운 전환 잔존"
    assert "transition: transform .15s, filter .15s" not in index_html, ".app-tile filter 전환 잔존"
    assert "transition: background .2s, width .2s" not in index_html, ".pager-bar width/background 전환 잔존"
    assert "transition: background .15s, color .15s" not in index_html, ".lyr-pre-btn background 전환 잔존"
    assert "transition: transform .25s ease, opacity .25s ease" not in index_html, ".qc-drawer 미사용 전환 잔존"

    # 뒷정리는 닫힘 시간 + 40ms 이상: 차는 시작이 한두 장(33~66ms) 늦어 여유가 짧으면 마지막에 툭 끊긴다.
    # 2. 진입(OutQuint) > 퇴장(OutCubic) 시간·곡선 원칙 & 짝 타이머 동기화
    # 2-1. index.html 홈 복귀 / 상세 진입 / 페이저
    assert f"k8-home-return .22s {OUT_QUINT}" in index_html
    assert f"k8-detail-enter .22s {OUT_QUINT}" in index_html
    assert f"k8-fade-in .18s {OUT_QUINT} .04s" in index_html
    assert f"k8-exit-to-home .14s {OUT_CUBIC}" in index_html
    assert f"k8-bar-exit .14s {OUT_CUBIC}" in index_html
    assert "scheduleReadyAnim(viewAnim, 'k8-anim-home-return', 220, pagerEl, null);" in index_html
    assert "scheduleReadyAnim(viewAnim, 'k8-anim-detail-enter', 220, null, inBar);" in index_html

    # 2-2. index.html 퀵 서랍 / 알림 / 재생 시트 / 허브
    assert f"k8-qc-in .15s {OUT_QUINT}" in index_html
    assert f"k8-qc-out .12s {OUT_CUBIC}" in index_html
    qc_ms = int(re.search(r"qcDrawer\.classList\.remove\('qc-closing'\);\s*finishQuickDrawerClose\(\);\s*\}, (\d+)\);", index_html).group(1))
    assert 160 <= qc_ms <= 180, f"qcCloseTimer mismatch: {qc_ms}"

    assert f".notice {{ -webkit-transition: opacity .12s {OUT_CUBIC};" in index_html
    notice_ms = int(re.search(r"notice\.classList\.remove\('is-leaving'\);\s*\}, (\d+)\);", index_html).group(1))
    assert 160 <= notice_ms <= 180, f"notice leave timer mismatch: {notice_ms}"

    assert f"transform .18s {OUT_QUINT};" in index_html
    assert f"transform .14s {OUT_CUBIC}, visibility 0s .14s;" in index_html
    sheet_ms = int(re.search(r"lastSheetHtml = '';\s*\}, (\d+)\);", index_html).group(1))
    assert 180 <= sheet_ms <= 200, f"cc-sheet clear timer mismatch: {sheet_ms}"

    assert f"transform .18s {OUT_QUINT_COMPACT}" in index_html

    # 2-3. motion.js 곡 넘김
    assert OUT_QUINT_COMPACT in motion_js
    assert ", 180);" in motion_js

    # 2-4. navbar.html (교차 페이드 OutCubic, 공조바 160ms 짝 180ms 불변)
    assert f"opacity .15s {OUT_CUBIC}, transform .15s {OUT_CUBIC}" in navbar_html
    assert "var XFADE_MS = 180;" in navbar_html
    assert "sideClimateAnimTimer = setTimeout(" in navbar_html and "}, 180);" in navbar_html

    # 2-5. climate_sheet.html
    assert f"transform .18s {OUT_QUINT_COMPACT}" in climate_html
    assert f"transform .14s {OUT_CUBIC_COMPACT}" in climate_html
    climate_close_ms = int(re.search(r"send\('close'\);\s*\}, (\d+)\);", climate_html).group(1))
    assert 180 <= climate_close_ms <= 200, f"climate_sheet close timer mismatch: {climate_close_ms}"

    # 2-6. media_sheet.html
    assert f"transform .18s {OUT_QUINT}" in media_html
    assert f"transform .14s {OUT_CUBIC}" in media_html
    assert f"transform .22s {OUT_QUINT}" in media_html
    assert "panel.style.webkitTransition = panel.style.transition = '';" in media_html
    media_close_ms = int(re.search(r"send\('sheet-close'\);\s*\}, (\d+)\);", media_html).group(1))
    assert 180 <= media_close_ms <= 200, f"media_sheet close timer mismatch: {media_close_ms}"

    # 2-7. quick_sheet.html
    # 1.0.237: 창째로 움직인다(res/anim). 페이지 안에는 여닫는 움직임도 닫기 대기도 없다.
    assert "translate3d(0, -32px" not in quick_html and "setTimeout(function () {\n      if (window.K8Quick" not in quick_html
    enter = (ROOT / "res/anim/k8_quick_enter.xml").read_text(encoding="utf-8")
    leave = (ROOT / "res/anim/k8_quick_exit.xml").read_text(encoding="utf-8")
    qms = [int(re.search(r'duration="(\d+)"', x).group(1)) for x in (enter, leave)]
    assert 280 <= qms[0] <= 400 and 160 <= qms[1] <= 260, qms
    slide = int(re.search(r"SLIDE_MS = (\d+)L", (ROOT / "src/io/github/k8home/QuickSheetService.java").read_text(encoding="utf-8")).group(1))
    assert slide >= qms[0] + 20, "순정 값 갱신이 내려오는 도중에 들어간다"

    # 2-8. split_panel.html
    assert f"transform 0.25s {OUT_CUBIC}" in split_html
    assert f"transform 0.22s {OUT_QUINT}" in split_html
    assert "revealCleanTimer = setTimeout(" in split_html and "}, 220);" in split_html

    # 3. ClimateNativeSheetView.java
    assert "OPEN_MS = 180L" in climate_java
    assert "CLOSE_MS = 140L" in climate_java
    assert "SNAP_MS = 160L" in climate_java
    assert "new DecelerateInterpolator(2.5f)" in climate_java
    assert "new DecelerateInterpolator(1.5f)" in climate_java

    # 4. res/anim/*.xml
    num = lambda t, k: int(re.search(k + r'="(\d+)"', t).group(1))
    assert num(home_enter, "duration") == 60
    assert num(home_exit, "duration") == 140
    assert "decelerate_cubic" in direct_enter
    assert num(direct_exit, "duration") >= num(direct_enter, "startOffset") + num(direct_enter, "duration")

    print("MOTION_UNIFICATION_OK")


if __name__ == "__main__":
    main()
