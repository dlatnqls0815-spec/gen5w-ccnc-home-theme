"""Stock popup peek (split 1.0.89): the stock popup window is closed by default. What it shows depends only on its content;
no banner, permission or error path may open it.

  python tools/test_v196_osd_veil.py
The screen itself is measured on the emulator: tools/emu_osd_peek.py.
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
        body = method(src, "void suppressIfDisplayed(")
        assert body.index("if (!rendered) return;") < body.index("isAttachedToWindow()"), name + ": must wait for the first frame"
        used = set(re.findall(r"veil\.(\w+)\(", src))
        assert used <= {"cardWanted", "attached", "drawn", "failed"}, name + ": banners may only report, not open the window: " + str(used)
        assert not re.search(r"window\w*\.setAlpha\(|stock\w*\.setAlpha\(|(source|host)\.setAlpha\(", src, re.I), name
    # one decision, from the content of the window; permission to show a banner is not part of it
    apply = method(veil, "void apply(")
    assert "hide = kind != OTHER && !gaveUp && guard.covering() && known(w);" in apply
    assert "cardAllowed" not in apply and "drawn" not in apply and "blocked" not in apply
    assert "kind = OTHER; hide = false;" in apply, "unreadable window: never hide"
    assert all(x in apply for x in ("set(w, hide);", "set(slide, hide);", "set(host, hide);")), "root alpha is ignored by software drawing"
    assert veil.count(".setAlpha(") == 1, "one place changes the stock window"
    assert "if (!(host instanceof ViewGroup)) return OTHER;" in method(veil, "static int shown("), "unknown layout: never hide"
    assert 'apply("frame")' in veil and "addOnPreDrawListener(preDraw)" in veil, "decided again before every frame"
    # covering: module and theme home only, and one failed call changes nothing
    assert re.findall(r"covering = ([^;]+);", bridge) == ["true", "mod.enabled()", "true", "false", "on", "false"], "who may open the window"
    assert "if (++misses >= MAX_MISSES) { readyAt = 0; airAllowed = false; covering = false; }" in bridge
    refresh = method(bridge, "void refresh() throws")
    assert refresh.index('cover("poll")') < refresh.index("if (!airAllowed)"), "covered before banners are considered"
    assert "ui.removeCallbacks(check); ui.post(check);" in bridge
    for hook in ('OsdHook("d", false)', 'OsdHook("show", false)', 'OsdHook("W", true)', 'OsdHook("handleShow", true)'):
        assert bridge.count(hook) == 1, hook
    for log in ("osd cover #", "osd cover end #", "osd card first-frame #", "osd card failed #", "osd cover restored #"):
        assert log in veil, "car log line missing: " + log
    assert "StockOsdVeil" in (ROOT / "tools/k8_split/build.py").read_text(encoding="utf-8"), "pack allow list"
    print("V196_OSD_VEIL_OK")


if __name__ == "__main__":
    main()
