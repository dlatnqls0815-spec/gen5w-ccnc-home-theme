"""Read saved dumpsys window windows from a parked K8 or emulator. Never contacts a device.

Phase 3 (2026-12-19):
  - Preserves existing split geometry verification (--open / --closed / matches()).
  - Adds 6-tier Z-order priority validation (--zorder) matching OverlayCoordinator:
      P1 SAFETY        (1): OEM rear camera (ty=2035), AVM/SVM/RearView
      P2 CALL_CRITICAL (2): K8HomeCallBanner, K8HomeSplitCall, ccNC media volume (ty=2037)
      P3 USER_MODAL    (3): K8HomeClimateSheet, K8HomeQuickSheet, K8HomeMediaSheet,
                            K8HomeRoutePanel, K8HomeVoiceOverlay, CustomSplit*Notice, VoiceSkin(2046)
      P4 CHROME_BAR    (4): K8HomeNavBar, K8HomeClimateRail, K8HomeCorner*
      P5 CONTENT_SPLIT (5): K8HomeSplitPanel, K8HomeSplitHandle, K8HomeQuickPull,
                            K8HomeGuideButton, com.mobis.splitscreen.right (ty=2045/2026)
      P6 BACKGROUND    (6): Base app windows (ty=1/2/base_app/app: com.mnsoft.navi, EmuNaviActivity, Launcher)
  - Explicitly classifies evidence provenance (--env car|emulator|mockup) so real-car OEM layers,
    emulator MappedWM runs, and static HTML/Playwright mockups are never conflated.
"""
import argparse
import json
from pathlib import Path
import re

NAV = 'com.mnsoft.navi'
RIGHT = 'com.mobis.splitscreen.right'

TIER_NAMES = {
    1: 'P1_SAFETY',
    2: 'P2_CALL_CRITICAL',
    3: 'P3_USER_MODAL',
    4: 'P4_CHROME_BAR',
    5: 'P5_CONTENT_SPLIT',
    6: 'P6_BACKGROUND',
}

EVIDENCE_META = {
    'car': {
        'label': '실차(REAL_CAR)',
        'oem_layers_verified': True,
        'note': '실차 WindowManager 물리 층(2035/2037/2045/2046) 기준 검증',
    },
    'emulator': {
        'label': '에뮬레이터(EMULATOR)',
        'oem_layers_verified': False,
        'note': '에뮬레이터 검증(OEM 2035/2037/2045/2046 물리 층 미존재·MappedWM 한계 → 실차 미확인)',
    },
    'mockup': {
        'label': '시안/웹 미리보기(MOCKUP)',
        'oem_layers_verified': False,
        'note': '정적 HTML/Playwright 시안(WindowManager Z-order 검증 불가 · 레이아웃 참고 전용)',
    },
}


def matches(text, opened):
    expected = {NAV: (0, 0, 1920, 720)}
    if opened:
        expected[RIGHT] = (1444, 0, 1920, 635)
    found = {}
    for block in re.split(r'(?m)^\s*Window #\d+ ', text)[1:]:
        package = re.search(r'\bpackage=([\w.]+)', block)
        if not package or package[1] not in (NAV, RIGHT):
            continue
        app = package[1]
        if app == RIGHT and 'ty=2045 ' not in block:
            continue
        if 'mHasSurface=true' not in block or 'isReadyForDisplay()=true' not in block:
            continue
        if app == NAV and not re.search(r'\bty=(?:1|2|base_app|app)\b', block):
            continue
        frame = re.search(r'mFrame=\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]', block)
        if not frame or app in found:
            return False
        found[app] = tuple(map(int, frame.groups()))
    return found == expected


def _classify_window(title, package, ty):
    t = title or ''
    p = package or ''
    # P1: Safety / Rear camera / AVM
    if ty == 2035 or re.search(r'RearView|AroundView|RearCamera|\bSVM\b|com\.hkmc\.camera', t + ' ' + p, re.I):
        return 1, 'safety'
    # P2: Call critical & OEM volume
    if t in ('K8HomeCallBanner', 'K8HomeSplitCall'):
        return 2, 'call'
    if ty == 2037 or t == 'ccNC media volume':
        return 2, 'volume'
    # P3: User modals & split-module notices / voice overlay
    if t in ('K8HomeClimateSheet', 'K8HomeQuickSheet', 'K8HomeMediaSheet',
             'K8HomeRoutePanel', 'K8HomeVoiceOverlay'):
        return 3, 'modal'
    if t in ('CustomSplitBluetoothNotice', 'CustomSplitStockNotice', 'CustomSplitAirNotice'):
        return 3, 'notice'
    if ty == 2046 and ('voice' in (t + ' ' + p).lower() or 'kr.blackr.customsplit' in p):
        return 3, 'voice_or_osd'
    # P4: Chrome bars (bottom bar, 94px climate rail, corners)
    if t in ('K8HomeNavBar', 'K8HomeClimateRail') or t.startswith('K8HomeCorner'):
        return 4, 'chrome_bar'
    # P5: Split panel / handle / edge pull / guide button / stock split
    if t in ('K8HomeSplitPanel', 'K8HomeSplitHandle', 'K8HomeQuickPull', 'K8HomeGuideButton'):
        return 5, 'split'
    if p == RIGHT or ty in (2045, 2026):
        return 5, 'stock_split'
    # P6: Base application windows (Navi / EmuNavi / Launcher)
    if ty in (1, 2) and (p in (NAV, 'io.github.k8home') or 'EmuNaviActivity' in t or 'Launcher' in t):
        return 6, 'app_base'
    return None, 'other'


def parse_windows(text):
    """Parse dumpsys window windows blocks in top-to-bottom Z-order (0 = topmost)."""
    windows = []
    # Match each Window #N header and its body
    matches_iter = list(re.finditer(r'(?m)^\s*Window #(\d+)\s+Window\{[0-9a-fA-F]+\s+u\d+\s+([^}]+)\}:', text))
    # Fallback for simplified synthetic samples without hash: Window #1 Window{u0 ...}:
    if not matches_iter:
        matches_iter = list(re.finditer(r'(?m)^\s*Window #(\d+)\s+Window\{(?:[0-9a-fA-F]+\s+)?u\d+\s+([^}]+)\}:', text))
    for order, m in enumerate(matches_iter):
        start = m.end()
        end = matches_iter[order + 1].start() if order + 1 < len(matches_iter) else len(text)
        block = text[start:end]
        win_num = int(m.group(1))
        title = m.group(2).strip()
        pkg_m = re.search(r'\bpackage=([\w.]+)', block)
        package = pkg_m.group(1) if pkg_m else ''
        ty_m = re.search(r'\bty=(\d+|base_app|app)\b', block)
        if ty_m:
            raw_ty = ty_m.group(1)
            ty = 1 if raw_ty in ('base_app', 'app') else int(raw_ty)
        else:
            ty = -1
        layer_m = re.search(r'\bmLastLayer=(\d+)', block)
        if not layer_m:
            layer_m = re.search(r'\bmAnimLayer=(\d+)', block)
        layer = int(layer_m.group(1)) if layer_m else None

        has_surface = 'mHasSurface=true' in block
        ready = 'isReadyForDisplay()=true' in block
        vis_m = re.search(r'\bmViewVisibility=0x([0-9a-fA-F]+)', block)
        view_vis_ok = (vis_m is None) or (int(vis_m.group(1), 16) == 0)
        alpha_m = re.search(r'\balpha=([0-9.]+)', block)
        alpha_ok = (alpha_m is None) or (float(alpha_m.group(1)) > 0.01)
        visible = has_surface and ready and view_vis_ok and alpha_ok

        frame_m = re.search(r'mFrame=\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]', block)
        frame = tuple(map(int, frame_m.groups())) if frame_m else None

        tier, role = _classify_window(title, package, ty)
        windows.append({
            'z_index': order,       # 0 = topmost in dumpsys order
            'win_num': win_num,
            'title': title,
            'package': package,
            'ty': ty,
            'layer': layer,
            'visible': visible,
            'frame': frame,
            'tier': tier,
            'tier_name': TIER_NAMES.get(tier, 'UNCLASSIFIED'),
            'role': role,
        })
    return windows


def _rects_overlap(a, b):
    if not a or not b:
        return False
    return a[0] < b[2] and a[2] > b[0] and a[1] < b[3] and a[3] > b[1]


def check_zorder(text, env='car'):
    """Validate 6-tier Z-order priority and key geometry invariants from dumpsys window text."""
    if env not in EVIDENCE_META:
        raise ValueError(f'Unknown env: {env} (expected car|emulator|mockup)')
    meta = dict(EVIDENCE_META[env])
    if env == 'mockup':
        return {
            'ok': False,
            'env': env,
            'evidence': meta,
            'visible_tracked': [],
            'violations': ['MOCKUP_NOT_WM: 시안/Playwright 캡처는 WindowManager Z-order 검증 대상이 아닙니다.'],
        }

    wins = parse_windows(text)
    visible = [w for w in wins if w['visible'] and w['tier'] is not None]
    violations = []

    # Z1: P1_SAFETY active -> NO K8Home/CustomSplit P2..P5 window may appear above (or coexist over) it.
    safety_wins = [w for w in visible if w['tier'] == 1]
    if safety_wins:
        top_safety = min(w['z_index'] for w in safety_wins)
        for w in visible:
            if w['tier'] in (2, 3, 4, 5) and (w['title'].startswith('K8Home') or w['title'].startswith('CustomSplit')):
                if w['z_index'] < top_safety:
                    violations.append(
                        f"Z1_SAFETY_INVERSION: {w['title']}(tier={w['tier_name']}, z={w['z_index']}) "
                        f"is ABOVE safety window (z={top_safety})"
                    )
                else:
                    violations.append(
                        f"Z1_SAFETY_LEFTOVER: {w['title']}(tier={w['tier_name']}) remained visible during P1_SAFETY"
                    )

    # Z2: P2_CALL_CRITICAL (call banner / split call) -> NO P3 modal/notice or P5 split may sit above it,
    # and user modals/split should have yielded.
    call_wins = [w for w in visible if w['role'] == 'call']
    if call_wins:
        top_call = min(w['z_index'] for w in call_wins)
        for w in visible:
            if w['tier'] == 3 and w['z_index'] < top_call:
                violations.append(
                    f"Z2_CALL_INVERSION: {w['title']}({w['tier_name']}, z={w['z_index']}) "
                    f"is ABOVE call window (z={top_call})"
                )
            if w['role'] in ('modal', 'notice') or w['title'] == 'K8HomeSplitPanel':
                violations.append(
                    f"Z2_CALL_UNYIELDED: {w['title']} remained visible while call banner is active"
                )

    # Z3: Strict relative tier ordering for coexisting visible windows:
    # P3 (modal) above P4 (chrome_bar) & P5 (split) & P6 (app_base)
    # P4 (chrome_bar) above P5 (split) & P6 (app_base)
    # P5 (split) above P6 (app_base)
    # Note: K8HomeSplitHandle / K8HomeQuickPull / K8HomeGuideButton are intentionally non-blocking
    # thin edge/corner helpers that sit near chrome bar; check core panels strictly.
    strict_rank = {
        'modal': 3,
        'chrome_bar': 4,
        'split': 5,
        'stock_split': 5,
        'app_base': 6,
    }
    strict_wins = [
        w for w in visible
        if w['role'] in strict_rank
        and w['title'] not in ('K8HomeSplitHandle', 'K8HomeQuickPull', 'K8HomeGuideButton')
    ]
    for i, upper in enumerate(strict_wins):
        for lower in strict_wins[i + 1:]:
            r_up = strict_rank[upper['role']]
            r_lo = strict_rank[lower['role']]
            if r_up > r_lo:
                # Non-overlapping chrome_bar vs split (e.g. SplitPanel y=0..626, NavBar y=626..720)
                # never occlude each other; only flag when frames overlap (or frames are unknown).
                if r_up == 5 and r_lo == 4 and upper['frame'] and lower['frame'] and not _rects_overlap(upper['frame'], lower['frame']):
                    continue
                violations.append(
                    f"Z3_TIER_INVERSION: lower-priority {upper['title']}({upper['tier_name']}, z={upper['z_index']}) "
                    f"is ABOVE higher-priority {lower['title']}({lower['tier_name']}, z={lower['z_index']})"
                )

    # Z4: 94px ClimateRail vs NavBar / SplitPanel non-overlap geometry
    by_title = {w['title']: w for w in visible}
    rail = by_title.get('K8HomeClimateRail')
    navbar = by_title.get('K8HomeNavBar')
    split_panel = by_title.get('K8HomeSplitPanel')
    if rail and rail['frame']:
        rw = rail['frame'][2] - rail['frame'][0]
        if rw < 70 or rw > 110:
            violations.append(f"Z4_RAIL_WIDTH: K8HomeClimateRail width={rw}px outside expected 76..94px range")
        if navbar and navbar['frame'] and _rects_overlap(rail['frame'], navbar['frame']):
            violations.append(
                f"Z4_RAIL_NAVBAR_OVERLAP: rail={rail['frame']} overlaps navbar={navbar['frame']}"
            )
        if split_panel and split_panel['frame'] and _rects_overlap(rail['frame'], split_panel['frame']):
            violations.append(
                f"Z4_RAIL_SPLIT_OVERLAP: rail={rail['frame']} overlaps split={split_panel['frame']}"
            )

    # Z5: Notice cards vs top clock (y=26..64), bottom bar (y>=626), and AirNotice vs BluetoothNotice overlap
    notices = [w for w in visible if w['role'] == 'notice' and w['frame']]
    for n in notices:
        if n['frame'][1] < 80:
            violations.append(f"Z5_NOTICE_TOP_CLOCK: {n['title']} top={n['frame'][1]} intrudes into top-bar clock")
        if navbar and navbar['frame'] and n['frame'][3] > navbar['frame'][1]:
            violations.append(
                f"Z5_NOTICE_BOTTOM_BAR: {n['title']} bottom={n['frame'][3]} intrudes into navbar top={navbar['frame'][1]}"
            )
    air = by_title.get('CustomSplitAirNotice')
    for n in notices:
        if air and air is not n and _rects_overlap(air['frame'], n['frame']):
            violations.append(
                f"Z5_AIR_NOTICE_OVERLAP: CustomSplitAirNotice={air['frame']} overlaps {n['title']}={n['frame']}"
            )

    # Z6: Real-car OEM type sanity note (only flags missing OEM type if env=='car' and stock split has wrong type)
    if env == 'car':
        for w in visible:
            if w['package'] == RIGHT and w['ty'] not in (2045, 2026):
                violations.append(f"Z6_CAR_OEM_TYPE: stock split has unexpected ty={w['ty']}")

    return {
        'ok': len(violations) == 0,
        'env': env,
        'evidence': meta,
        'visible_tracked': [
            {
                'z': w['z_index'],
                'title': w['title'],
                'tier': w['tier_name'],
                'ty': w['ty'],
                'frame': w['frame'],
            }
            for w in visible
        ],
        'violations': violations,
    }


def sample(w, panel):
    def window(name, kind, x, end, bottom):
        return (f'  Window #1 Window{{u0 {name}}}:\n package={name} appop=NONE\n'
                f' mAttrs=WM.LayoutParams{{ty={kind} fl=#0}}\n mHasSurface=true isReadyForDisplay()=true\n'
                f' mFrame=[{x},0][{end},{bottom}]\n')
    return window(NAV, 1, 0, w, 720) + (window(RIGHT, 2045, panel, 1920, 635) if panel else '')


def _synth_win(num, title, pkg, ty, frame, visible=True):
    l, t, r, b = frame
    vis_hex = '0x0' if visible else '0x8'
    surf = 'true' if visible else 'false'
    return (
        f'  Window #{num} Window{{1234abcd u0 {title}}}:\n'
        f'    package={pkg} appop=NONE\n'
        f'    mAttrs=WM.LayoutParams{{ty={ty} fl=#0}}\n'
        f'    mViewVisibility={vis_hex}\n'
        f'    mHasSurface={surf} isReadyForDisplay()={surf}\n'
        f'    mFrame=[{l},{t}][{r},{b}]\n'
    )


def _run_zorder_self_tests():
    # 1. Valid real-car stack: ClimateSheet (P3) > NavBar & ClimateRail (P4) > SplitPanel (P5) > Navi (P6)
    good_car = (
        _synth_win(5, 'K8HomeClimateSheet', 'io.github.k8home', 2010, (0, 0, 1920, 720)) +
        _synth_win(4, 'K8HomeClimateRail', 'io.github.k8home', 2010, (1826, 0, 1920, 720)) +
        _synth_win(3, 'K8HomeNavBar', 'io.github.k8home', 2010, (0, 626, 1826, 720)) +
        _synth_win(2, 'K8HomeSplitPanel', 'io.github.k8home', 2010, (1280, 0, 1826, 626)) +
        _synth_win(1, 'com.mnsoft.navi/com.mnsoft.navi.NaviApp', NAV, 1, (0, 0, 1920, 720))
    )
    r = check_zorder(good_car, env='car')
    assert r['ok'], r

    # 2. P1 Safety inversion: ClimateSheet (2010) above OEM rear camera (2035) MUST FAIL
    bad_rear = (
        _synth_win(3, 'K8HomeClimateSheet', 'io.github.k8home', 2010, (0, 0, 1920, 720)) +
        _synth_win(2, 'RearViewCamera', 'com.hkmc.camera', 2035, (0, 0, 1920, 720)) +
        _synth_win(1, 'com.mnsoft.navi/com.mnsoft.navi.NaviApp', NAV, 1, (0, 0, 1920, 720))
    )
    r = check_zorder(bad_rear, env='car')
    assert not r['ok'] and any('Z1_SAFETY_INVERSION' in v for v in r['violations']), r

    # 3. P2 Call inversion: ClimateSheet above CallBanner MUST FAIL
    bad_call = (
        _synth_win(4, 'K8HomeClimateSheet', 'io.github.k8home', 2010, (0, 0, 1920, 720)) +
        _synth_win(3, 'K8HomeCallBanner', 'io.github.k8home', 2010, (1292, 12, 1814, 140)) +
        _synth_win(2, 'K8HomeNavBar', 'io.github.k8home', 2010, (0, 626, 1920, 720)) +
        _synth_win(1, 'io.github.k8home/io.github.k8home.EmuNaviActivity', 'io.github.k8home', 1, (0, 0, 1920, 720))
    )
    r = check_zorder(bad_call, env='emulator')
    assert not r['ok'] and any('Z2_CALL_INVERSION' in v for v in r['violations']), r
    assert r['evidence']['oem_layers_verified'] is False

    # 4. Valid Call Banner + NavBar (modals yielded) MUST PASS
    good_call = (
        _synth_win(3, 'K8HomeCallBanner', 'io.github.k8home', 2010, (1292, 12, 1814, 140)) +
        _synth_win(2, 'K8HomeNavBar', 'io.github.k8home', 2010, (0, 626, 1920, 720)) +
        _synth_win(1, 'io.github.k8home/io.github.k8home.EmuNaviActivity', 'io.github.k8home', 1, (0, 0, 1920, 720))
    )
    r = check_zorder(good_call, env='emulator')
    assert r['ok'], r

    # 5. Z3 Tier inversion: overlapping SplitPanel above NavBar MUST FAIL; disjoint y=0..626 vs y=626..720 MUST PASS
    bad_tier = (
        _synth_win(3, 'K8HomeSplitPanel', 'io.github.k8home', 2010, (1280, 0, 1920, 720)) +
        _synth_win(2, 'K8HomeNavBar', 'io.github.k8home', 2010, (0, 626, 1920, 720)) +
        _synth_win(1, 'io.github.k8home/io.github.k8home.EmuNaviActivity', 'io.github.k8home', 1, (0, 0, 1920, 720))
    )
    r = check_zorder(bad_tier, env='emulator')
    assert not r['ok'] and any('Z3_TIER_INVERSION' in v for v in r['violations']), r

    good_disjoint = (
        _synth_win(3, 'K8HomeSplitPanel', 'io.github.k8home', 2010, (1280, 0, 1920, 626)) +
        _synth_win(2, 'K8HomeNavBar', 'io.github.k8home', 2010, (0, 626, 1920, 720)) +
        _synth_win(1, 'io.github.k8home/io.github.k8home.EmuNaviActivity', 'io.github.k8home', 1, (0, 0, 1920, 720))
    )
    r = check_zorder(good_disjoint, env='emulator')
    assert r['ok'], r

    # 6. Z4 94px Rail overlap with NavBar MUST FAIL
    bad_rail = (
        _synth_win(3, 'K8HomeClimateRail', 'io.github.k8home', 2010, (1826, 0, 1920, 720)) +
        _synth_win(2, 'K8HomeNavBar', 'io.github.k8home', 2010, (0, 626, 1920, 720)) +
        _synth_win(1, 'io.github.k8home/io.github.k8home.EmuNaviActivity', 'io.github.k8home', 1, (0, 0, 1920, 720))
    )
    r = check_zorder(bad_rail, env='emulator')
    assert not r['ok'] and any('Z4_RAIL_NAVBAR_OVERLAP' in v for v in r['violations']), r

    # 7. Z5 AirNotice vs BluetoothNotice overlap MUST FAIL; separated MUST PASS
    bad_air = (
        _synth_win(4, 'CustomSplitAirNotice', 'kr.blackr.customsplit', 2046, (1304, 95, 1826, 225)) +
        _synth_win(3, 'CustomSplitBluetoothNotice', 'kr.blackr.customsplit', 2046, (1304, 95, 1826, 235)) +
        _synth_win(2, 'K8HomeNavBar', 'io.github.k8home', 2010, (0, 626, 1826, 720))
    )
    r = check_zorder(bad_air, env='car')
    assert not r['ok'] and any('Z5_AIR_NOTICE_OVERLAP' in v for v in r['violations']), r

    good_air = (
        _synth_win(4, 'CustomSplitAirNotice', 'kr.blackr.customsplit', 2046, (1304, 95, 1826, 225)) +
        _synth_win(3, 'CustomSplitBluetoothNotice', 'kr.blackr.customsplit', 2046, (1304, 237, 1826, 377)) +
        _synth_win(2, 'K8HomeNavBar', 'io.github.k8home', 2010, (0, 626, 1826, 720))
    )
    r = check_zorder(good_air, env='car')
    assert r['ok'], r

    # 8. Mockup provenance MUST refuse WM verification
    r_mock = check_zorder(good_car, env='mockup')
    assert not r_mock['ok'] and any('MOCKUP_NOT_WM' in v for v in r_mock['violations']), r_mock


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--self-test', action='store_true')
    parser.add_argument('--open', type=Path)
    parser.add_argument('--closed', type=Path)
    parser.add_argument('--zorder', type=Path, help='Validate 6-tier Z-order from a saved dumpsys window windows file')
    parser.add_argument('--env', choices=('car', 'emulator', 'mockup'), default='car',
                        help='Evidence environment classification (default: car)')
    parser.add_argument('--json', action='store_true', help='Print JSON result for --zorder')
    a = parser.parse_args()
    if a.self_test:
        assert matches(sample(1920, 1444), True)
        assert matches(sample(1920, None), False)
        for w, p in [(1280, 1280), (1280, 1444), (1444, 1444), (1920, 1443), (1920, None)]:
            assert not matches(sample(w, p), True)
        assert not matches(sample(1920, 1444).replace('mHasSurface=true', 'mHasSurface=false'), True)
        assert not matches(sample(1920, 1444), False)
        assert not matches(sample(1444, None), False)
        _run_zorder_self_tests()
        print('Synthetic checks passed (geometry + 6-tier Z-order). No vehicle verification.')
    elif a.zorder:
        res = check_zorder(a.zorder.read_text(encoding='utf8', errors='replace'), env=a.env)
        if a.json:
            print(json.dumps(res, ensure_ascii=False))
        else:
            print(f"[{res['evidence']['label']}] ok={res['ok']} tracked={len(res['visible_tracked'])} violations={len(res['violations'])}")
            print(f"  note: {res['evidence']['note']}")
            for v in res['violations']:
                print(f"  FAIL: {v}")
        if not res['ok']:
            raise SystemExit(1)
    elif not a.open or not a.closed:
        parser.error('either --self-test, --zorder, or both --open and --closed are required')
    elif not (matches(a.open.read_text(encoding='utf8', errors='replace'), True) and
              matches(a.closed.read_text(encoding='utf8', errors='replace'), False)):
        raise SystemExit('HOLD: exact visible window geometry was not confirmed.')
    else:
        print('Window sizes match. Check actual map pixels, touch, camera and restart separately.')
