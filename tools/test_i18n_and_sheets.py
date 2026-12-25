"""i18n EN/ES 완결성 + P3 모달 상호배제/오류복구 + StockWeather 중복 억제 단위 검증."""
from pathlib import Path
import re

ROOT = Path(__file__).resolve().parents[1]

# 1. i18n EN/ES parity & DOM/Notice completeness
i18n = (ROOT / "assets/i18n.js").read_text(encoding="utf-8")
idx_en = i18n.index("var EN = {")
idx_es = i18n.index("var ES = {")
idx_end = i18n.index("var WEEKDAYS_EN")
pat = re.compile(r"""^\s*(?:"((?:[^"\\]|\\.)*)"|'((?:[^'\\]|\\.)*)')\s*:""", re.M)
en_keys = set(a or b for a, b in pat.findall(i18n[idx_en:idx_es]))
es_keys = set(a or b for a, b in pat.findall(i18n[idx_es:idx_end]))
assert en_keys == es_keys, f"EN/ES mismatch: EN-ES={en_keys - es_keys}, ES-EN={es_keys - en_keys}"

idx_html = (ROOT / "assets/index.html").read_text(encoding="utf-8")
notices = sorted(set(re.findall(r"""showNotice\(\s*['"]([^'"]+[가-힣][^'"]*)['"]\s*\)""", idx_html)))
miss_notices = [s for s in notices if s not in en_keys]
assert not miss_notices, f"Untranslated showNotice strings: {miss_notices}"

for fn in ("quick_sheet.html", "climate_sheet.html", "media_sheet.html", "split_panel.html"):
    t = (ROOT / "assets" / fn).read_text(encoding="utf-8")
    body = re.sub(r"<(script|style)[^>]*>.*?</\1>", "", t, flags=re.S | re.I)
    body = re.sub(r"<!--.*?-->", "", body, flags=re.S)
    texts = sorted(set(s.strip() for s in re.findall(r">([^<]*[가-힣][^<]*)<", body)))
    miss = [s for s in texts if s not in en_keys]
    assert not miss, f"Untranslated DOM text in {fn}: {miss}"

# 2. P3 modal sheets mutual exclusion, dedup, error recovery, handler cleanup
climate_java = (ROOT / "src/io/github/k8home/ClimateSheetService.java").read_text(encoding="utf-8")
quick_java = (ROOT / "src/io/github/k8home/QuickSheetService.java").read_text(encoding="utf-8")
weather_java = (ROOT / "src/io/github/k8home/StockWeather.java").read_text(encoding="utf-8")

assert "QuickSheetService.closeIfShown();" in climate_java, "ClimateSheetService must close QuickSheetService"
assert "onReceivedError" in climate_java, "ClimateSheetService must handle onReceivedError"
assert "handler.removeCallbacksAndMessages(null);" in climate_java, "ClimateSheetService must clear handler"
assert "ClimateSheetService.closeIfShown();" in quick_java, "QuickSheetService must close ClimateSheetService"
assert "if (json.equals(lastState)) return;" in quick_java, "QuickSheetService must dedup state JSON"
assert "handler.removeCallbacksAndMessages(null);" in quick_java, "QuickSheetService must clear handler"
assert "responseContentKey" in weather_java and "lastDetailJson" in weather_java, "StockWeather must dedup detail/response"

# 3. 1.0.171 KitKat missing-glyph & Chrome 30 ARM sheet transition/empty-state regression guards
for bad_glyph, label in (("\u232b", "dial backspace"), ("\u2699", "dial settings"), ("\u23f8", "pause emoji"), ("\u2630", "trigram menu"), ("\u2715", "close X")):
    assert bad_glyph not in idx_html, f"KitKat missing glyph {label} ({repr(bad_glyph)}) found in assets/index.html"

climate_html = (ROOT / "assets/climate_sheet.html").read_text(encoding="utf-8")
assert "html.no-seats #sheet" in climate_html, "climate_sheet.html must collapse cleanly when no seat options exist"
assert 'id="seat-empty"' in climate_html, "climate_sheet.html side mode must show empty-state notice"
assert "translate3d(0,100%,0)" not in climate_html and "translate3d(110%,0,0)" not in climate_html, \
    "climate_sheet.html must use Chrome 30 ARM in-viewport opening transition"
assert "margin-top: -4px" not in climate_html and "padding-top: 8px" in climate_html, \
    "climate_sheet.html AUTO button dots must not overlap AUTO text"
assert "top: 584px;" in climate_html, "climate_sheet.html #note must keep bottom descender clearance"
assert "inUnderBarScroll" in idx_html and "!inMediaBox && !inUnderBarScroll" in idx_html, \
    "index.html fromBottom climate swipe must not hijack scrolling inside under-bar Settings lists"
assert ".ar169 .screenlayout-stage > .sl-nav > .sl-tab { height:" in idx_html, \
    "index.html .ar169 must fit all 6 left-nav settings tabs above bottom bar at 1280x720"

media_html = (ROOT / "assets/media_sheet.html").read_text(encoding="utf-8")
assert "translate3d(0, 100%, 0)" not in media_html, \
    "media_sheet.html must use Chrome 30 ARM in-viewport opening transition"
assert "Math.round(h - 658 * s)" in media_html, \
    "media_sheet.html must bottom-anchor scaled stage on 16:9 (1280x720) displays"

print(f"I18N_AND_SHEETS_OK en={len(en_keys)} es={len(es_keys)} notices={len(notices)}")
