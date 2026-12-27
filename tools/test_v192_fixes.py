#!/usr/bin/env python3
"""v1.0.192 회귀 테스트:
- 분할화면 차량 상태·마이 드라이브·하이브리드 세로 공조바 ON/8인치 위 쏠림 해결(fitExtraSplitPages)
- 분할화면 위·아래 스와이프 최적화(0.26s 완만 감속, flushDragTransform, transitionend, 스와이프 중 쉬머·하이브리드·데이터 갱신 보류, wrapPrep 드래그 제거)
- 홈 좌우 스와이프 뚝뚝 끊김 해결(240~330ms 완만 감속 커브 .22,.61,.36,1, transitionend + ms+150 폴백, .deck.is-sliding 복구)
"""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]


def read(rel: str) -> str:
    return (ROOT / rel).read_text(encoding="utf-8")


def main():
    manifest = read("AndroidManifest.xml")
    split_html = read("assets/split_panel.html")
    index_html = read("assets/index.html")
    marquee_js = read("assets/marquee.js")

    # 1. 버전
    assert 'android:versionCode="421"' in manifest, "versionCode 421 누락"
    assert 'android:versionName="1.0.192"' in manifest, "versionName 1.0.192 누락"

    # 2. 분할화면 차량 상태·마이 드라이브·하이브리드 상단 쏠림 해결
    assert "function fitExtraSplitPages(cardW, cardH)" in split_html, "fitExtraSplitPages 누락"
    assert "fitExtraSplitPages(card.clientWidth || 616, cardHeight);" in split_html, "fit() 내 fitExtraSplitPages 호출 누락"
    assert "body:not(.widget) #page-vehicle .vs-dock{margin-top:" in split_html, "차량 상태 하단 도크 여백 배분 누락"
    assert "body:not(.widget) #page-mydrive .md-foot{margin-top:" in split_html, "마이 드라이브 하단 여백 배분 누락"
    assert "body:not(.widget) #page-hybrid .hy-line,body:not(.widget) #page-hybrid .hy-stats{margin-top:" in split_html, "하이브리드 하단 여백 배분 누락"

    # 3. 분할화면 위·아래 스와이프 랙 최적화
    assert "0.26s cubic-bezier(0.25, 0.58, 0.32, 1)" in split_html, "분할 스와이프 완만 감속 커브 누락"
    assert ".art-skel:after, .skel-line:after {" in split_html, "분할 쉬머 정적화 누락"
    assert "body.is-swiping .hy-p, body.is-swiping .hy-parts *" in split_html, "분할 스와이프 중 하이브리드 애니메이션 정지 누락"
    assert "function flushDragTransform()" in split_html, "분할 마지막 드래그 좌표 누락 방지 누락"
    assert "pagesEl.addEventListener('webkitTransitionEnd', pageSettleEndFn, false);" in split_html, "분할 transitionend 완료 감지 누락"
    assert "currentPageName() !== 'vehicle' && !document.body.classList.contains('widget')) || splitSwipeBusy()" in split_html, "분할 스와이프 중 차량 상태 갱신 보류 누락"
    assert "document.body.classList.contains('is-swiping')" in marquee_js, "marquee.js 분할 스와이프 정지 연동 누락"

    # 4. 홈 좌우 스와이프 뚝뚝 끊김 해결
    assert "cubic-bezier(0.22, 0.61, 0.36, 1)" in index_html, "홈 스와이프 완만 감속 커브 누락"
    assert "pending.current.addEventListener('webkitTransitionEnd', pending.endHandler, false);" in index_html, "홈 transitionend 완료 감지 누락"
    assert "pending.timer = window.setTimeout(finish, ms + 150);" in index_html, "홈 여유 폴백 타이머 누락"
    assert ".deck.is-sliding .eq-bars i, .deck.is-sliding .k8-shimmer:after" in index_html, ".deck.is-sliding 정지 규칙 복구 누락"

    print("ALL_V192_TESTS_PASSED")


if __name__ == "__main__":
    main()
