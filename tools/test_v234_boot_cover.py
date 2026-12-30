"""1.0.234: 켜질 때 뼈대 한 장 → 완성 화면 한 번(BootCover)이 빠지지 않았는지 본다(소스 확인)."""
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
read = lambda p: (ROOT / p).read_text(encoding='utf-8')
html, act = read('assets/index.html'), read('src/io/github/k8home/HomeActivity.java')
swipe, cover = read('src/io/github/k8home/HomeSwipeOverlay.java'), read('src/io/github/k8home/BootCover.java')
pause = act.split('protected void onPause()')[1].split('super.onPause();')[0]
prewarm = swipe.split('private final Runnable bootPrewarmTask')[1].split('private void fillPeekQueue')[0]
checks = {
    '바로가기로 켤 때는 덮지 않음': 'if (!(pendingApps || pendingQuick || pendingMedia' in act and 'if (direct) dropBootCover("direct");' in act,
    '웹이 멈춰도 덮개는 걷힘': 'uiHandler.postDelayed(bootGiveUp, BOOT_COVER_MAX_MS);' in act and 'BOOT_COVER_MAX_MS = 9000L' in act,
    '걷히는 길이가 애니메이션과 같음': 'FADE_MS = 400L' in cover and 'android:duration="400"' in read('res/anim/k8_boot_exit.xml'),
    '걷기는 창 관리자에 맡김(홈을 다시 그리지 않음)': 'R.style.K8BootCover' in cover and 'panel.setVisibility(GONE)' in cover and 'setAlpha(' not in cover,
    '넘김용 덮개 창보다 위': 'TYPE_APPLICATION_SUB_PANEL' in cover and 'TYPE_APPLICATION_SUB_PANEL' not in swipe,
    '홈을 찍어 올린 다음 걷음': prewarm.index('beginPeek(c);') < prewarm.rindex('host.bootCaptured();'),
    '손을 대면 바로 걷음': 'host.bootCoverBusy(held || heldTo >= 0)' in prewarm and 'dropBootCover("touch")' in act,
    '켜지는 중 전화는 가리지 않음': act.index('dropBootCover("call")') < act.index('homeCallBanner.setVisibility(View.VISIBLE);'),
    '켜지는 중 가려져도 뼈대 유지, 오래면 버림': 'bootAwayOnce = true' in pause and 'BOOT_AWAY_MAX_MS = 20000L' in act,
    '뼈대에 바뀌는 값을 남기지 않음': all("'%s'" % x in html.split('bootShot: function')[1][:2600] for x in ('clock', 'top-date', 'home-media-title', 'home-map-addr', 'home-call-state')),
    '판이 바뀌거나 깨진 사진은 쓰지 않음': 'version(c).equals(' in cover and 'if (b == null) f.delete();' in cover,
    '같으면 다시 찍지 않음': 'if (BootCover.fresh(this, day, key)) return;' in act,
}
bad = [k for k, ok in checks.items() if not ok]
for k in bad: print('X', k)
print('V234_OK' if not bad else 'V234_FAIL'); raise SystemExit(bool(bad))
