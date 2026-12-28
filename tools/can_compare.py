#!/usr/bin/env python3
"""1.0.196: 진단 로그 두 개의 4-can.txt 를 견줘 다른 점을 표로 뽑는다.

사용: python tools/can_compare.py 내차.zip 다른차.zip [--tables 표.json] [--all]
      python tools/can_compare.py 전.zip 후.zip --all     # 같은 차에서 문을 열기 전후처럼 조작 비교
표(차종별 번호·이름)는 순정 com.infobank 에서 뽑은 것이라 저장소에 넣지 않는다: private/can/can_tables.json
"""
import argparse
import json
import re
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
FAMILY = {211: "CanGEN3General", 268: "CanGEN3Hev", 303: "CanGEN3Phev", 307: "CanGEN3Ev"}


def split_old(text, tables):
    """이전 세대 묶음(번호 2 + 길이가 제각각인 값)을 차종 표의 길이로 끝까지 맞게 나눈다. 못 맞추면 None."""
    data = [text[i:i + 2] for i in range(0, len(text), 2)]
    sizes = {}
    for name, rows in tables.items():
        if "GEN" not in name:
            for ident, _, size, _ in rows:
                sizes.setdefault(ident, set()).add(size)
    seen = {}

    def walk(at):
        if at == len(data):
            return []
        if at in seen or at + 2 > len(data) or "xx" in data[at:at + 2]:
            return None
        seen[at] = True
        ident = int(data[at] + data[at + 1], 16)
        for size in sorted(sizes.get(ident, range(2, 9)), reverse=True):
            rest = walk(at + 2 + size) if at + 2 + size <= len(data) else None
            if rest is not None:
                return [(ident, "".join(data[at + 2:at + 2 + size]))] + rest
        return None

    return walk(0)


def parse(text, tables):
    car = {"once": {}, "live": {}, "count": 0, "raw": ""}
    part = ""
    for line in text.splitlines():
        head = re.match(r"\[(once|once-later|live)\] ?(.*)", line)
        if head:
            part = head.group(1)
            count = re.search(r"count=(\d+)", head.group(2))
            if part == "once":
                car["count"] = int(count.group(1)) if count else -1
            continue
        words = line.split()
        if part == "once" and len(words) == 2:
            car["once"][int(words[0], 16)] = words[1]
        elif part == "once" and len(words) == 1:
            car["raw"] = words[0]
            car["once"].update(split_old(words[0], tables) or [])
        elif part == "live" and len(words) == 5:
            car["live"][int(words[0], 16)] = (int(words[1]), words[2], words[3], words[4])
    return car


def names(car, tables):
    rows = tables.get(FAMILY.get(car["count"], ""), [])
    by_id = {i: n for i, n, _, _ in rows}
    if not rows:
        for name, part in tables.items():
            if "GEN" not in name:
                for i, n, _, _ in part:
                    by_id.setdefault(i, n)
    return by_id, {f: (i, n) for i, n, _, f in rows}


def merged(car, tables):
    """CAN 번호 → (이름, 값, 움직인 비트). 실시간 값이 있으면 그것을 쓴다."""
    by_id, by_fn = names(car, tables)
    out = {i: (by_id.get(i, "?"), v, "") for i, v in car["once"].items()}
    for fn, (_, _, last, flip) in car["live"].items():
        ident, name = by_fn.get(fn, (0x10000 + fn, "fn %03x" % fn))
        out[ident] = (name, last, flip)
    return out


def load(path, tables):
    with zipfile.ZipFile(path) as z:
        name = next((n for n in z.namelist() if n.endswith("4-can.txt")), None)
        if name is None:
            raise SystemExit("%s: 4-can.txt 가 없습니다(1.0.196 부터 들어갑니다)" % path)
        return parse(z.read(name).decode("utf-8", "replace"), tables)


def compare(a, b, tables, show_all=False):
    left, right = merged(a, tables), merged(b, tables)
    rows = []
    for ident in sorted(set(left) | set(right)):
        x, y = left.get(ident), right.get(ident)
        name = (x or y)[0]
        what = "두번째만" if x is None else "첫번째만" if y is None else "값다름" if x[1] != y[1] else "같음"
        if what == "같음" or what == "값다름" and not show_all:
            continue
        rows.append((ident, name, what, x[1] if x else "-", y[1] if y else "-"))
    return left, right, rows


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("first")
    ap.add_argument("second")
    ap.add_argument("--tables")
    ap.add_argument("--all", action="store_true", help="값만 다른 메시지도 보여 준다")
    args = ap.parse_args()
    spots = [Path(args.tables)] if args.tables else [
        ROOT / "private/can/can_tables.json", ROOT.parents[1] / "k8-ccnc-home-theme/private/can/can_tables.json"]
    spot = next((p for p in spots if p.is_file()), None)
    tables = json.loads(spot.read_text(encoding="utf-8")) if spot else {}
    if not tables:
        print("이름표 없음 — 번호만 표시합니다")
    a, b = load(args.first, tables), load(args.second, tables)
    left, right, rows = compare(a, b, tables, args.all)
    for label, car, got in (("첫번째", a, left), ("두번째", b, right)):
        print("%s: 순정 묶음 %d개, 실시간 %d개, 합쳐서 %d개%s" % (label, len(car["once"]), len(car["live"]), len(got),
              " (묶음을 나누지 못함)" if car["raw"] and not car["once"] else ""))
        tire = got.get(0x3a1) or got.get(0x593)
        print("   공기압 메시지: %s" % (tire[1] if tire else "없음"))
    for ident, name, what, x, y in rows:
        print("%5s  %-26s %-6s %-18s %s" % ("-" if ident >= 0x10000 else "%03X" % ident, name, what, x, y))


if __name__ == "__main__":
    main()
