"""크리스마스 대기 화면 트리 그림을 배경에 경계 없이 이어지는 단일 알파 에셋으로 만든다.

    python tools/xmas_standby_art.py <생성 PNG> [--png]

- 원본 그림(1536x1024, 3:2)을 화면 전체 높이(720px, 1080x720)로 리사이즈한다(1920x720 화면의 우측 56.25%, 비율 왜곡·거울 패딩 없음).
- 균일한 어두운 밤하늘(RGB 4,17,35)은 픽셀 단위 투명화(sky knockout)해 배경 캔버스의 밤하늘·골드 보케·별빛이 그대로 투과되게 한다.
- 트리 내부 원뿔·우측 소나무·하단 눈밭은 보호해 짙은 솔잎이 비치지 않게 하고, 왼쪽 가장자리만 넓은 유기적 페이드로 녹인다.
- 우측·하단은 화면 베젤까지 풀블리드로 잇고, 하단 끝 13%에는 배경 하단 안개(#050c19) 톤의 은은한 비네팅을 더해 페이지 바 시인성을 유지한다.
- 기본 출력은 `assets/xmas/standby-tree.webp`(lossy q86 + lossless alpha). `--png` 옵션을 주면 `assets/xmas/standby-tree.png`도 함께 쓴다.
"""
import argparse
from pathlib import Path

from PIL import Image

ROOT = Path(__file__).resolve().parent.parent
OUT = ROOT / "assets" / "xmas"
W, H = 1080, 720
# standby-tree-B.png 배경 밤하늘 측정 기준값
BR, BG, BB = 4.0, 17.0, 35.0


def smooth(t):
    t = 0.0 if t < 0.0 else (1.0 if t > 1.0 else t)
    return t * t * (3.0 - 2.0 * t)


def build_rgba(src_img):
    art = src_img.convert("RGB").resize((W, H), Image.LANCZOS)
    px = art.load()
    out = Image.new("RGBA", (W, H))
    opx = out.load()

    for y in range(H):
        v = (y + 0.5) / H
        for x in range(W):
            u = (x + 0.5) / W
            r, g, b = px[x, y]

            dr = max(0.0, r - BR)
            dg = max(0.0, g - BG)
            db = max(0.0, b - BB)
            d = max(dr * 1.25, dg * 1.08, db * 0.96)
            a_sky = smooth((d - 2.5) / 34.0)

            # 트리 본체 원뿔 내부(별 아래~밑동)는 불투명 보호
            if 0.21 <= v <= 0.865:
                tc = (v - 0.21) / (0.865 - 0.21)
                hw = 0.012 + 0.215 * (tc ** 0.92)
                dc = abs(u - 0.648)
                a_tree = 1.0 - smooth((dc - hw * 0.72) / max(0.01, hw * 0.34))
            else:
                a_tree = 0.0

            # 우측 배경 소나무 실루엣 보호
            a_rpine = smooth((u - 0.78) / 0.14) * smooth((v - 0.45) / 0.18) * smooth((d - 1.5) / 14.0)
            # 하단 눈밭 영역 보호
            a_ground = smooth((v - 0.74) / 0.12) * smooth((u - 0.08) / 0.36)

            a_content = max(a_sky, a_tree, a_rpine, a_ground)

            # 왼쪽 가장자리 유기적 페이드(눈밭 높이일수록 더 넓고 부드럽게)
            left_span = 0.36 + 0.18 * smooth((v - 0.60) / 0.30)
            fade_l = smooth(u / left_span) ** 1.15
            fade_t = smooth(v / 0.07)
            a = a_content * fade_l * fade_t

            if a <= 0.004:
                opx[x, y] = (0, 0, 0, 0)
            else:
                # 하늘 투명화(a_content)에 대해서만 배경색 역보정(공간 페이드에 적용하면 눈밭이 녹색으로 틀어짐)
                k = (1.0 - a_content) * 0.82
                denom = max(0.28, 1.0 - k)
                nr = min(255, max(0, round((r - BR * k) / denom)))
                ng = min(255, max(0, round((g - BG * k) / denom)))
                nb = min(255, max(0, round((b - BB * k) / denom)))

                # 하단 끝 13%에 배경 하단 안개(#050c19)와 어우러지는 은은한 비네팅
                if v > 0.87:
                    m = smooth((v - 0.87) / 0.13) * 0.48
                    nr = round(nr * (1.0 - m) + 5.0 * m)
                    ng = round(ng * (1.0 - m) + 12.0 * m)
                    nb = round(nb * (1.0 - m) + 25.0 * m)

                opx[x, y] = (nr, ng, nb, round(255 * a))
    return out


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("src")
    ap.add_argument("--png", action="store_true", help="RGBA PNG 도 함께 저장")
    a = ap.parse_args()

    OUT.mkdir(parents=True, exist_ok=True)
    rgba = build_rgba(Image.open(a.src))
    webp_path = OUT / "standby-tree.webp"
    rgba.save(webp_path, "WEBP", quality=86, method=6)
    print(webp_path.name, webp_path.stat().st_size)
    if a.png:
        png_path = OUT / "standby-tree.png"
        rgba.save(png_path, "PNG", optimize=True)
        print(png_path.name, png_path.stat().st_size)


if __name__ == "__main__":
    main()
