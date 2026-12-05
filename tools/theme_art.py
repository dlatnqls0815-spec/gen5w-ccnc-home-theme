"""공용 시즌/일러스트 테마 에셋 가공 도구 (대기 화면 1 + 앱 타일 9 + 미디어 허브 12 = 22장).

사용 예:
    python tools/theme_art.py --src private/cheesecat-art --out assets/cheesecat --vignette 14,11,28
    python tools/theme_art.py --src private/citypop-art --out assets/citypop --vignette 9,8,22 --fade-left 0.24 --top-pad 36

- standby.png -> <out>/standby-art.webp (1080x720 단일 알파 WebP, 배경 밤하늘 투명화 + 상단 시계 여백 + 하단 비네팅)
- tile-0..8.png -> <out>/tile-0..8.jpg (300x400 3:4 non-progressive JPEG)
- hub-np.png -> <out>/hub-np.jpg (600x451 non-progressive JPEG)
- hub-<id>.png -> <out>/hub-<id>.jpg (300x300 non-progressive JPEG)
"""
import argparse
from pathlib import Path

from PIL import Image

ROOT = Path(__file__).resolve().parent.parent
HUB_IDS = ["fm", "am", "dmb", "bt", "usb", "usbvideo", "melon", "genie", "nature", "carplay", "aa"]


def smooth(t):
    t = 0.0 if t < 0.0 else (1.0 if t > 1.0 else t)
    return t * t * (3.0 - 2.0 * t)


def build_standby_webp(src_path, dst_path, vignette_rgb, top_pad=44, fade_left=0.30, day_sky=False):
    W, H = 1080, 720
    vr, vg, vb = vignette_rgb
    im = Image.open(src_path).convert("RGB")
    sw, sh = im.size
    spx = im.load()
    sr = sg = sb = cnt = 0
    for yy in range(10, min(90, sh), 4):
        for xx in range(10, min(200, sw), 8):
            r, g, b = spx[xx, yy]
            sr += r; sg += g; sb += b; cnt += 1
    BR, BG, BB = sr / cnt, sg / cnt, sb / cnt

    fit_h = H - top_pad
    fit_w = round(sw * fit_h / sh)
    fit = im.resize((fit_w, fit_h), Image.LANCZOS)
    canvas = Image.new("RGB", (W, H), (round(BR), round(BG), round(BB)))
    canvas.paste(fit, (W - fit_w, top_pad))
    px = canvas.load()

    out = Image.new("RGBA", (W, H))
    opx = out.load()

    for y in range(H):
        v = (y + 0.5) / H
        for x in range(W):
            u = (x + 0.5) / W
            r, g, b = px[x, y]
            if day_sky:
                dist_bg = abs(r - BR) + abs(g - BG) + abs(b - BB)
                a_content = smooth((dist_bg - 14.0) / 34.0)
            else:
                dr = max(0.0, r - BR)
                dg = max(0.0, g - BG)
                db = max(0.0, b - BB)
                d = max(dr * 1.15, dg * 1.10, db * 1.05)
                a_sky = smooth((d - 5.0) / 28.0)
                dist_bg = abs(r - BR) + abs(g - BG) + abs(b - BB)
                a_line = smooth((dist_bg - 12.0) / 30.0)
                a_content = max(a_sky, a_line)

            fade_l = smooth(u / max(0.05, fade_left))
            fade_t = smooth((v - 0.06) / 0.09)
            a = a_content * fade_l * fade_t

            if a <= 0.004:
                opx[x, y] = (0, 0, 0, 0)
            else:
                k = (1.0 - a_content) * (0.45 if day_sky else 0.65)
                denom = max(0.38, 1.0 - k)
                nr = min(255, max(0, round((r - BR * k) / denom)))
                ng = min(255, max(0, round((g - BG * k) / denom)))
                nb = min(255, max(0, round((b - BB * k) / denom)))
                if not day_sky and v > 0.90:
                    m = smooth((v - 0.90) / 0.10) * 0.38
                    nr = round(nr * (1.0 - m) + vr * m)
                    ng = round(ng * (1.0 - m) + vg * m)
                    nb = round(nb * (1.0 - m) + vb * m)
                opx[x, y] = (nr, ng, nb, round(255 * a))

    out.save(dst_path, "WEBP", quality=86, method=6)
    print(f"standby: {src_path.name} -> {dst_path.name} ({dst_path.stat().st_size} bytes, bg={BR:.1f},{BG:.1f},{BB:.1f})")


def crop_save_jpg(src_path, dst_path, tw, th):
    im = Image.open(src_path).convert("RGB")
    w, h = im.size
    tr = tw / th
    if w / h > tr:
        cw = round(h * tr)
        ch = h
    else:
        cw = w
        ch = round(w / tr)
    x0 = (w - cw) // 2
    y0 = (h - ch) // 2
    im = im.crop((x0, y0, x0 + cw, y0 + ch)).resize((tw, th), Image.LANCZOS)
    im.save(dst_path, "JPEG", quality=86, optimize=True, progressive=False)
    print(f"{dst_path.name}: {src_path.name} ({w}x{h}) -> {tw}x{th} ({dst_path.stat().st_size} bytes)")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--src", required=True)
    ap.add_argument("--out", required=True)
    ap.add_argument("--vignette", default="14,11,28")
    ap.add_argument("--top-pad", type=int, default=44)
    ap.add_argument("--fade-left", type=float, default=0.30)
    ap.add_argument("--standby-only", action="store_true")
    ap.add_argument("--cards-only", action="store_true")
    ap.add_argument("--day-sky", action="store_true")
    args = ap.parse_args()

    src_root = Path(args.src)
    if not src_root.is_absolute():
        src_root = ROOT / src_root
    out_dir = Path(args.out)
    if not out_dir.is_absolute():
        out_dir = ROOT / out_dir
    vignette_rgb = tuple(int(x.strip()) for x in args.vignette.split(","))

    if args.standby_only:
        out_dir.parent.mkdir(parents=True, exist_ok=True)
        build_standby_webp(src_root, out_dir, vignette_rgb, args.top_pad, args.fade_left, day_sky=args.day_sky)
        return

    out_dir.mkdir(parents=True, exist_ok=True)

    if not args.cards_only:
        standby_files = list(src_root.rglob("standby.png"))
        if standby_files:
            build_standby_webp(standby_files[0], out_dir / "standby-art.webp", vignette_rgb, args.top_pad, args.fade_left, day_sky=args.day_sky)
        else:
            print("MISSING: standby.png")
            raise SystemExit(1)

    missing = []
    for i in range(9):
        matches = list(src_root.rglob(f"tile-{i}.png"))
        if matches:
            crop_save_jpg(matches[0], out_dir / f"tile-{i}.jpg", 300, 400)
        else:
            missing.append(f"tile-{i}.png")

    np_matches = list(src_root.rglob("hub-np.png"))
    if np_matches:
        crop_save_jpg(np_matches[0], out_dir / "hub-np.jpg", 600, 451)
    else:
        missing.append("hub-np.png")

    for hid in HUB_IDS:
        matches = list(src_root.rglob(f"hub-{hid}.png"))
        if matches:
            crop_save_jpg(matches[0], out_dir / f"hub-{hid}.jpg", 300, 300)
        else:
            missing.append(f"hub-{hid}.png")

    if missing:
        print("MISSING:", ", ".join(missing))
        raise SystemExit(1)
    print(f"OK: all 22 assets built in {out_dir}")


if __name__ == "__main__":
    main()
