"""Stock popup peek (split 1.0.86): only StockOsdVeil may change the stock window's alpha, and a card that is still
being attached must never give the window back.

  python tools/test_v196_osd_veil.py
The timing itself is measured on the emulator: tools/emu_osd_peek.py.
"""
import re
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
NOTICE = ROOT / "tools/k8_split/notice"


def read(name):
    return (NOTICE / (name + ".java")).read_text(encoding="utf-8").replace("\r\n", "\n")


def method(src, head):
    i = src.index(head)
    j = src.index("{", i)
    depth = 0
    for k in range(j, len(src)):
        depth += {"{": 1, "}": -1}.get(src[k], 0)
        if depth == 0:
            return src[j:k + 1]
    raise AssertionError("unbalanced " + head)


def main():
    veil, bridge = read("StockOsdVeil"), read("K8NoticeBridge")
    for name in ("ErgoSeatNotice", "AirCleaningNotice", "SeatPositionNotice"):
        src = read(name)
        assert "implements StockOsdVeil.Owner" in src, name
        # the peek itself: "not attached yet" was treated as a failure and restored the stock window
        body = method(src, "void suppressIfDisplayed(")
        assert "if (!rendered) { veil.keep(veilGen); return; }" in body, name + ": must wait for the first frame"
        assert body.index("if (!rendered)") < body.index("isAttachedToWindow()"), name + ": attach check before the first frame"
        assert not re.search(r"window\w*\.setAlpha\(|stock\w*\.setAlpha\(", src, re.I), name + ": alpha belongs to StockOsdVeil"
        assert "veil.leave(" in src and "veil.fail(" in src and "veil.release(" in src, name
    assert "DEADLINE_MS = 750" in veil, "fail-closed deadline"
    for log in ("osd veil on gen=", "osd card first-frame gen=", "osd veil off gen=", "reason="):
        assert log in veil, "car log line missing: " + log
    skip = method(veil, "void skipSlide(")
    assert "setDuration(0L)" in skip and "clearAnimation(" not in skip, "a cleared animation never reports its end"
    # one queued check per popup, hand-over only on the call that shows the view, no new hook targets
    assert "ui.removeCallbacks(check); ui.post(check);" in bridge
    assert 'restoreStock("other-osd")' in bridge and 'restoreStock("priority")' in bridge and 'restoreStock("off")' in bridge
    for hook in ('OsdHook("d", false)', 'OsdHook("show", false)', 'OsdHook("W", true)', 'OsdHook("handleShow", true)'):
        assert bridge.count(hook) == 1, hook
    assert "StockOsdVeil" in (ROOT / "tools/k8_split/build.py").read_text(encoding="utf-8"), "pack allow list"
    print("V196_OSD_VEIL_OK")


if __name__ == "__main__":
    main()
