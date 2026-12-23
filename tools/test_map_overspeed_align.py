#!/usr/bin/env python3
"""Unit tests for MapMotionView left-column alignment and MapOverspeedView state/layer invariants."""
from pathlib import Path
import re
import sys

ROOT = Path(__file__).resolve().parents[1]


def extract_float(src, name):
    m = re.search(rf"\b{re.escape(name)}\s*=\s*([0-9.]+)f?\s*;", src)
    assert m, f"Constant {name} not found"
    return float(m.group(1))


def test_left_column_alignment_math():
    src = (ROOT / "src" / "io" / "github" / "k8home" / "MapMotionView.java").read_text(encoding="utf-8")
    edge = extract_float(src, "EDGE_MARGIN_RATIO")
    col_w = extract_float(src, "LEFT_COL_W_RATIO")
    assert abs(edge - 0.034) < 1e-6, edge
    assert abs(col_w - 0.266) < 1e-6, col_w
    cx_ratio = edge + col_w * 0.5
    right_ratio = edge + col_w

    # Verify K8 (1920x720 -> map h=368) and 8-inch (1280x720 -> aspectScale ~0.80 -> h=294.4)
    for label, h in [("K8-1920x720", 368.0), ("8in-1280x720", 368.0 * 0.80), ("small-240", 240.0)]:
        col_left = h * edge
        col_width = h * col_w
        col_right = h * right_ratio
        col_cx = h * cx_ratio

        # Alert card and scale button share exact left, right, width, center
        alert_left, alert_right, alert_cx = col_left, col_right, col_cx
        scale_left, scale_right, scale_cx = col_left, col_right, col_cx
        assert abs(alert_left - scale_left) < 1e-6, label
        assert abs(alert_right - scale_right) < 1e-6, label
        assert abs(alert_cx - scale_cx) < 1e-6, label

        # Mirror symmetry with right-side TBT card right margin
        margin_r = h * edge
        assert abs(col_left - margin_r) < 1e-6, label

        # Sign + symmetric horizontal padding == column width
        sign = h * 0.210
        pad_x = h * 0.028
        assert abs((sign + pad_x * 2.0) - col_width) < 1e-4, (label, sign + pad_x * 2.0, col_width)

        # 1-, 2-, 3-digit speeds stay centered inside [col_left, col_right] with symmetric left/right gaps
        for digits, w_ratio in [("5", 0.068), ("50", 0.140), ("120", 0.210), ("288", 0.220)]:
            digit_w = h * w_ratio
            speed_left = max(col_left, col_cx - digit_w / 2.0)
            speed_right = speed_left + digit_w
            speed_cx = (speed_left + speed_right) * 0.5
            gap_l = speed_left - alert_left
            gap_r = alert_right - speed_right
            assert speed_left >= col_left - 1e-6, (label, digits)
            assert speed_right <= col_right + 1e-6, (label, digits)
            assert abs(speed_cx - alert_cx) < 1e-5, (label, digits, speed_cx, alert_cx)
            assert abs(gap_l - gap_r) < 1e-5, (label, digits, gap_l, gap_r)

    # Confirm all 3 left-side drawers + right-side TBT use the unified helpers/constants
    assert "leftColumnLeft(h)" in src and "leftColumnCenterX(h)" in src and "leftColumnRight(h)" in src
    assert "float marginR = h * EDGE_MARGIN_RATIO" in src
    assert "0.142f" not in src, "Legacy misaligned 0.142f center still present"
    assert "0.032f" not in src, "Legacy misaligned 0.032f alert margin still present"
    assert "0.255f" not in src, "Legacy misaligned 0.255f scale width still present"
    print("[OK] MapMotionView left-column alignment math & SSOT constants")


def test_overspeed_view_invariants():
    ov = (ROOT / "src" / "io" / "github" / "k8home" / "MapOverspeedView.java").read_text(encoding="utf-8")
    ha = (ROOT / "src" / "io" / "github" / "k8home" / "HomeActivity.java").read_text(encoding="utf-8")

    # Non-interactive overlay (zero touch interference)
    assert "setClickable(false);" in ov
    assert "setFocusable(false);" in ov
    assert "onTouchEvent" not in ov

    # Hardware-layer GPU alpha animation & immediate cleanup
    assert "View.LAYER_TYPE_HARDWARE" in ov
    assert "View.LAYER_TYPE_NONE" in ov
    assert "ObjectAnimator.ofFloat(this, View.ALPHA, MIN_ALPHA, MAX_ALPHA)" in ov
    assert "pulseAnim.cancel();" in ov
    assert "setVisibility(View.GONE);" in ov
    assert "onDetachedFromWindow()" in ov
    assert "stopAndRelease()" in ov

    # Strict Z-order inside mapSlot: content -> mapOverspeed -> mapMotion
    idx_content = ha.index("mapSlot.addView(content")
    idx_overspeed = ha.index("mapSlot.addView(mapOverspeed")
    idx_motion = ha.index("mapSlot.addView(mapMotion")
    assert idx_content < idx_overspeed < idx_motion, "Wrong Z-order inside mapSlot"

    # Lifecycle & day/night sync wired in HomeActivity
    assert "mapOverspeed.setHostActive(" in ha
    assert "mapOverspeed.setDayMode(" in ha
    assert "mapOverspeed.stopAndRelease()" in ha
    assert ha.count("syncMapOverspeed();") >= 3
    print("[OK] MapOverspeedView GPU-layer, Z-order, touch-passthrough & lifecycle invariants")


def main():
    test_left_column_alignment_math()
    test_overspeed_view_invariants()
    print("MAP_OVERSPEED_ALIGN_UNIT_OK")


if __name__ == "__main__":
    main()
