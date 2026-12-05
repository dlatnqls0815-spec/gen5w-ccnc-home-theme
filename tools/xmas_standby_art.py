"""크리스마스 대기 화면 트리 그림을 테마에 넣을 크기로 만든다.

    python tools/xmas_standby_art.py <생성 PNG> [--shift 0.0]

- 대기 화면 그림 칸은 783x379 CSS px(차 1.5배 → 1175x569). 생성 그림(보통 1536x1024)을 높이에 맞춰 오른쪽에 두고 왼쪽은 거울로 이어
  1176x569 non-progressive JPEG(`assets/xmas/standby-tree.jpg`)로 저장한다. --crop 이면 대신 2.066:1 로 잘라 채운다(--shift 위-/아래+).
- 가장자리를 배경(캔버스 밤하늘·눈·소나무)에 녹이는 마스크 `assets/xmas/standby-tree-mask.png`(작은 회색조, CSS 에서 늘려 씀)도 만든다.
  왼쪽 34%·위 30%·오른쪽 14%·아래 16% 를 부드럽게(smoothstep) 투명으로.
"""
import argparse
from pathlib import Path

from PIL import Image

ROOT = Path(__file__).resolve().parent.parent
OUT = ROOT / "assets" / "xmas"
W, H = 1176, 569
MW, MH = 196, 95


def smooth(t):
    t = max(0.0, min(1.0, t))
    return t * t * (3 - 2 * t)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("src")
    ap.add_argument("--shift", type=float, default=0.0)
    ap.add_argument("--crop", action="store_true", help="높이 맞춤 대신 잘라서 채우기")
    a = ap.parse_args()
    im = Image.open(a.src).convert("RGB")
    sw, sh = im.size
    ratio = W / H
    if a.crop or sw / sh > ratio:
        # 예전 방식: 가운데 기준으로 2.066:1 로 자른다(--shift 로 위/아래).
        if sw / sh > ratio:
            cw, ch = round(sh * ratio), sh
        else:
            cw, ch = sw, round(sw / ratio)
        x0 = (sw - cw) // 2
        room = sh - ch
        y0 = round(room / 2 + a.shift * room / 2)
        art = im.crop((x0, y0, x0 + cw, y0 + ch)).resize((W, H), Image.LANCZOS)
    else:
        # 기본: 그림 전체를 높이에 맞춰 오른쪽에 두고(별·밑동 안 잘림), 모자란 왼쪽은 그림 왼쪽을 거울로 이어 붙인다
        # (눈밭·소나무가 끊기지 않게). 이어 붙인 곳은 마스크 왼쪽 페이드가 덮는다.
        fw = round(sw * H / sh)
        fit = im.resize((fw, H), Image.LANCZOS)
        art = Image.new("RGB", (W, H))
        art.paste(fit, (W - fw, 0))
        pad = W - fw
        x = pad
        while x > 0:
            n = min(x, fw)
            art.paste(fit.crop((0, 0, n, H)).transpose(Image.FLIP_LEFT_RIGHT), (x - n, 0))
            x -= n
    OUT.mkdir(parents=True, exist_ok=True)
    art.save(OUT / "standby-tree.jpg", "JPEG", quality=86, optimize=True, progressive=False)

    mask = Image.new("RGBA", (MW, MH))  # CSS 마스크는 알파만 본다
    px = mask.load()
    for y in range(MH):
        v = (y + 0.5) / MH
        fy = smooth(v / 0.30) * smooth((1 - v) / 0.16)
        for x in range(MW):
            u = (x + 0.5) / MW
            fx = smooth(u / 0.34) * smooth((1 - u) / 0.14)
            px[x, y] = (0, 0, 0, round(255 * fx * fy))
    mask.save(OUT / "standby-tree-mask.png", optimize=True)
    for p in ("standby-tree.jpg", "standby-tree-mask.png"):
        print(p, (OUT / p).stat().st_size)


if __name__ == "__main__":
    main()
