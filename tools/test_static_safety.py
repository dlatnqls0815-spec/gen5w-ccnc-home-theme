"""앱 전체 Java 정적 안전성 가드(onReceive null Intent, unguarded unregisterReceiver/WindowManager, WebView JS 인터페이스 해제)."""
from pathlib import Path
import re

ROOT = Path(__file__).resolve().parents[1]
files = sorted((ROOT / "src/io/github/k8home").glob("*.java"))
errors = []

for p in files:
    txt = p.read_text(encoding="utf-8", errors="replace")
    lines = txt.splitlines()

    for m in re.finditer(r"public void onReceive\s*\([^)]*Intent\s+(\w+)\s*\)\s*\{", txt):
        var = m.group(1)
        body = txt[m.end():m.end() + 350]
        if (f"{var}.getAction()" in body or f"{var}.getExtras()" in body) and f"{var} == null" not in body and f"{var} != null" not in body:
            ln = txt[:m.start()].count("\n") + 1
            errors.append(f"NPE-INTENT {p.name}:{ln}")

    for i, l in enumerate(lines, 1):
        if "unregisterReceiver(" in l:
            ctx = "\n".join(lines[max(0, i - 3):min(len(lines), i + 2)])
            if "try" not in ctx:
                errors.append(f"UNREG-NO-TRY {p.name}:{i}")
        if re.search(r"\b(?:windows|wm|windowManager)\.updateViewLayout\(", l):
            ctx = "\n".join(lines[max(0, i - 5):min(len(lines), i + 3)])
            if "try" not in ctx:
                errors.append(f"WM-NO-TRY {p.name}:{i}")
        if ".destroy()" in l and "WebView" in txt and "addJavascriptInterface" in txt:
            ctx = "\n".join(lines[max(0, i - 5):min(len(lines), i + 2)])
            if "removeJavascriptInterface" not in ctx:
                errors.append(f"WV-JS-LEAK {p.name}:{i}")

assert not errors, "Static safety violations:\n" + "\n".join(errors)
print(f"STATIC_SAFETY_OK ({len(files)} Java files, 0 violations)")
