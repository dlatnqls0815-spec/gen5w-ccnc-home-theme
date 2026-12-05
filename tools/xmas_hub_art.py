"""크리스마스 미디어 허브 타일 그림을 테마에 넣을 크기로 만든다(test139).

    python tools/xmas_hub_art.py <생성 PNG 폴더...>

- 폴더 안 `hub-<id>.png`(GPT 생성 1024x1024 정사각형)를 300x300 non-progressive JPEG `assets/xmas/hub-<id>.jpg` 로 저장한다.
  허브 타일 그림 칸은 282x282(1920 캔버스 = 차 물리 px)라 정사각형 비율 그대로 줄이기만 한다(자르지 않음).
- 정사각형이 아니면 가운데를 정사각형으로 잘라 쓴다.
- `hub-np.png`(재생 중 카드 바탕, test140)는 카드 비율 596:448 로 가운데를 잘라 600x451 `hub-np.jpg` 로 저장한다.
"""
import argparse
from pathlib import Path

from PIL import Image

ROOT = Path(__file__).resolve().parent.parent
OUT = ROOT / "assets" / "xmas"
IDS = ["fm", "am", "dmb", "bt", "usb", "usbvideo", "melon", "genie", "nature", "carplay", "aa"]
SIZE = 300


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--out", type=Path, default=OUT, help="출력 폴더 (기본 assets/xmas)")
    ap.add_argument("dirs", nargs="+")
    args = ap.parse_args()
    out_dir = args.out
    out_dir.mkdir(parents=True, exist_ok=True)
    found = {}
    for d in args.dirs:
        for p in Path(d).glob("hub-*.png"):
            hid = p.stem[4:]
            if hid in IDS or hid == "np":
                found[hid] = p
    for hid, p in sorted(found.items()):
        im = Image.open(p).convert("RGB")
        w, h = im.size
        if hid == "np":
            cw = min(w, round(h * 596 / 448))
            ch = min(h, round(cw * 448 / 596))
            im = im.crop(((w - cw) // 2, (h - ch) // 2, (w - cw) // 2 + cw, (h - ch) // 2 + ch))
            im = im.resize((600, 451), Image.LANCZOS)
        else:
            s = min(w, h)
            im = im.crop(((w - s) // 2, (h - s) // 2, (w - s) // 2 + s, (h - s) // 2 + s))
            im = im.resize((SIZE, SIZE), Image.LANCZOS)
        out = out_dir / f"hub-{hid}.jpg"
        im.save(out, "JPEG", quality=86, optimize=True, progressive=False)
        print(f"{hid}: {p.name} {w}x{h} -> {out.name} {out.stat().st_size} bytes")
    missing = [i for i in IDS if i not in found]
    if missing:
        print("missing:", " ".join(missing))


if __name__ == "__main__":
    main()
