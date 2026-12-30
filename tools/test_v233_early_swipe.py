"""1.0.233: 켠 직후 넘김 준비와 곡 고르기 번호표가 빠지지 않았는지 본다(소스 확인)."""
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
read = lambda p: (ROOT / p).read_text(encoding='utf-8')
html, swipe, act = read('assets/index.html'), read('src/io/github/k8home/HomeSwipeOverlay.java'), read('src/io/github/k8home/HomeActivity.java')
link = read('src/io/github/k8home/bridge/net/CarBridgeService.java')
checks = {
    '사진이 그대로면 넘김 그림을 버리지 않음': 'framePhoto() !== oldFrame' in html,
    '화면 코드가 준비되면 바로 첫 값을 넣음': 'K8Host.pageScriptsReady()' in html and 'void pageScriptsReady()' in act and act.count('pushFirstValues();') == 2,
    '첫 값 신호는 맨 마지막 스크립트': html.index('K8Host.pageScriptsReady()') > html.index('src="marquee.js"'),
    '웹이 준비되기 전에는 옆 쪽을 부탁하지 않음': 'if (!host.isPageReady()) { ui.postDelayed(this, 40L); return; }' in swipe,
    '준비 중 손짓을 붙들어 둠': 'holdGesture(ev, action)' in swipe and 'keepHeld' in swipe,
    '멈추면 손짓을 놓음': 'clearHeld();' in swipe.split('private void cancelAll(String reason)')[1][:200],
    '넘어가는 중 튕기면 가려던 쪽부터 셈': 'grabTarget = pages.indexOf(currentPage);' in swipe,
    '옆 쪽을 찍던 덮개 그대로 넘김(창을 갈아 끼우면 지도가 한 장 비침)': swipe.count('if (slideOnCover || inCoverZone()') == 2,
    '길게 누름은 손이 닿아 있을 때만': html.count('!fingerStillDown()') == 3 and 'boolean fingerDown()' in act and 'volatile boolean touchingHome' in act,
    '카드 그림이 나온 뒤에 찍음': 'K8Host.deckArt(isAppsPage(page)' in html and 'void deckArt(' in act and swipe.index('if (!artDrawn())') < swipe.index('if (artTries > 2) dirtyPages.add(page)'),
    '곡 고르기는 번호표를 아는 휴대폰에만 다시 보냄': '(phoneCaps & CAP_PLAY_ONCE) != 0' in link and 'TICKETS + n' in link,
}
bad = [k for k, ok in checks.items() if not ok]
for k in bad: print('X', k)
print('V233_OK' if not bad else 'V233_FAIL'); raise SystemExit(bool(bad))
