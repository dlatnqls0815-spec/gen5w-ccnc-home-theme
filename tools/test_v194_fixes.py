#!/usr/bin/env python3
"""v1.0.194 회귀 테스트:
- 안드로이드 오토·카플레이에서도 하단바 미디어 칸이 재생 팝업을 연다
- 다른 앱에서 미디어·설정 바로가기로 들어올 때 옛 홈 화면을 보이지 않는다
- 떠 있는 팝업·배너는 같은 층에 나중에 붙은 창보다 위로 다시 올라온다
"""
from pathlib import Path
import re

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / "src/io/github/k8home"


def java(name):
    return (SRC / f"{name}.java").read_text(encoding="utf-8")


def body(text, head):
    start = text.index(head)
    depth, i = 0, text.index("{", start)
    for j in range(i, len(text)):
        depth += {"{": 1, "}": -1}.get(text[j], 0)
        if depth == 0:
            return text[i:j + 1]
    raise AssertionError(head)


def main():
    media, nav, home = java("StockMedia"), java("NavBarService"), java("HomeActivity")
    guard, order, keys = java("PopupGuardService"), java("OverlayCoordinator"), java("CustomKeyGuard")
    page = (ROOT / "assets/index.html").read_text(encoding="utf-8")

    # 1. 재생 팝업 음원
    sheet = body(media, "static boolean hasPlayerSheet(")
    assert all(x in sheet for x in ('"bt"', '"usb"', "isStreaming(source)", "isProjection(source)"))
    assert "if (StockMedia.hasPlayerSheet(media.source)) openSheet();" in nav
    click = page[page.index("getElementById('bb-media-btn').addEventListener"):][:300]
    assert "/^(bt|usb|melon|genie|carplay|aa)$/" in click and "openSheet()" in click

    # 2. 바로 진입: 막은 가려졌던 테마에서만 뜨고, 준비·시간 초과·나가기 어느 쪽이든 걷힌다
    intent = body(home, "protected void onNewIntent(")
    assert "wasStopped && !directTargetShown()" in intent
    assert intent.index("showDirectCover()") < intent.index("openPendingHome()")
    assert 'hideDirectCover("paused")' in body(home, "protected void onPause()")
    assert "postDelayed(directFallback" in body(home, "private void showDirectCover()")
    assert "seq == directSeq" in body(home, "public void directReady(")
    assert "directReady(seq)" in page and "K8Host.pageShown(next)" in page
    for text, head in ((nav, "private void openThemeMedia()"), (nav, "private void openThemeUsbAlbum()"),
                       (keys, "static void openCcncMediaHub("), (keys, "static void openCcncSettings(")):
        assert "directTransitionOptions(" in body(text, head), head
    for name in ("k8_direct_enter", "k8_direct_exit"):
        assert (ROOT / f"res/anim/{name}.xml").is_file()
    # 이전 화면을 붙잡아 두는 시간이 새 창이 나타나는 시간보다 짧으면 사이에 검은 화면이 보인다
    enter = (ROOT / "res/anim/k8_direct_enter.xml").read_text(encoding="utf-8")
    leave = (ROOT / "res/anim/k8_direct_exit.xml").read_text(encoding="utf-8")
    num = lambda t, k: int(re.search(k + r'="(\d+)"', t).group(1))
    assert num(leave, "duration") >= num(enter, "startOffset") + num(enter, "duration")

    # 2-1. 분할 여는 아이콘은 앱보다 높은 층이라, 팝업이 떠 있는 동안 숨기고 닫으면(지도를 떠나도) 되돌린다
    edge = body(nav, "private void updatePopupEdge()")
    assert all(x in edge for x in ("!sessionEnded", "attached", "callActive", "sheet != null", "panel != null",
                                   "ClimateSheetService.coversSplitButton()", "QuickSheetService.isShown()"))
    stock = nav[nav.index("private final Runnable syncStockButtons"):][:3600]
    assert "(popupOwnsEdge && !closedHidden)" in stock
    for head in ("private void openSheet()", "private void closeSheet()", "private void togglePanel(",
                 "private void dismissPanel()", "private void detach(String reason)"):
        assert "updatePopupEdge();" in body(nav, head), head
    assert "recoverPopupEdge();" in body(nav, "public int onStartCommand(")
    climate, quick = java("ClimateSheetService"), java("QuickSheetService")
    assert "!s.side" in body(climate, "static boolean coversSplitButton()")
    for text, heads in ((climate, ("private void showNative()", "private void close()")),
                        (quick, ("private void attachWindow()", "private void close()"))):
        for head in heads:
            assert "NavBarService.syncPopupEdge();" in body(text, head), head

    # 3. 창 순서: 재생 팝업 → 공조·퀵 → 곡/음성 배너 → 통화 배너 순으로 다시 올린다
    raise_ = body(order, "static void onWindowAttached(")
    calls = ["bringSheetToFront", "ClimateSheetService.bringToFront", "QuickSheetService.bringToFront",
             "bringBannersToFront", "bringVoiceToFront", "bringCallBannerToFront"]
    at = [raise_.index(c) for c in calls]
    assert at == sorted(at)
    assert "TYPE_SYSTEM_OVERLAY," not in guard
    banner = body(guard, "private void showTrackTopBannerIfEnabled(")
    assert "TYPE_SYSTEM_ERROR" in banner and "FLAG_NOT_TOUCHABLE" in banner
    assert order.count("PopupGuardService.dismissBanners()") == 2   # 후방·화면 꺼짐, 통화
    print("v1.0.194 fixes OK")


if __name__ == "__main__":
    main()
