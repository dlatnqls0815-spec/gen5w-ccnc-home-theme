"""시험용 R.java: 소스가 쓰는 R.종류.이름 만 아무 번호로 만든다(aapt2 없이 PC 에서 컴파일하려고)."""
import re
from pathlib import Path


def write(root, out):
    names = {}
    for p in (Path(root) / "src").rglob("*.java"):
        for kind, name in re.findall(r"(?<![\w.])R\.(\w+)\.(\w+)", p.read_text(encoding="utf-8")):
            names.setdefault(kind, set()).add(name)
    f = Path(out) / "io/github/k8home/R.java"
    f.parent.mkdir(parents=True, exist_ok=True)
    n, body = 0, []
    for kind in sorted(names):
        fields = []
        for name in sorted(names[kind]):
            n += 1
            fields.append(f"public static final int {name} = {n};")
        body.append(f"  public static final class {kind} {{ {' '.join(fields)} }}")
    f.write_text("package io.github.k8home;\npublic final class R {\n" + "\n".join(body) + "\n}\n", encoding="utf-8")
    return f
