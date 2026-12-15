"""Generate 20fps native RemoteViews ViewFlipper frames and layouts for HybridWidget."""
import math
from pathlib import Path
from PIL import Image

ROOT = Path(__file__).resolve().parents[1]
DRAWABLE = ROOT / "res" / "drawable-nodpi"
LAYOUT = ROOT / "res" / "layout"

# Exact geometry of split_panel.html in 616x602 widget mode:
# stageScale = 602 / 765, sw = round(616 / stageScale) = 783, wideShift = round((783 - 640) / 2) = 72
# hy-flow left = 12 + 72 = 84, top = 66, origin = (308, 294), scale = 1.14
SCALE = 602.0 / 765.0
CX = (84.0 + 308.0) * SCALE   # 308.4758...
CY = (66.0 + 294.0) * SCALE   # 283.2941...
R = 120.0 * 1.14 * SCALE      # 107.6517...

# Ring bounding box in 616x602: x in [184, 432], y in [159, 407] (248x248), split into 4 x (124x124)
QSIZE = 124
QUADRANTS = {
    "ew": (184.0, 159.0),  # Top-Left: 180..270 (engine <-> wheel)
    "wm": (308.0, 159.0),  # Top-Right: 270..360 (wheel <-> motor)
    "eb": (184.0, 283.0),  # Bottom-Left: 90..180 (battery <-> engine)
    "mb": (308.0, 283.0),  # Bottom-Right: 0..90 (motor <-> battery)
}

COLORS = {
    "o": (255, 162, 74),   # #ffa24a orange (engine)
    "b": (92, 184, 255),   # #5cb8ff blue (electric drive)
    "t": (63, 224, 197),   # #3fe0c5 teal (regen / charge)
}

# (name, quadrant, start_deg, end_deg, color_key)
ARCS = [
    ("ew_fwd", "ew", 198.0, 252.0, "o"),  # engine(180) -> wheel(270)
    ("ew_rev", "ew", 252.0, 198.0, "o"),  # wheel(270) -> engine(180)
    ("wm_fwd", "wm", 288.0, 342.0, "t"),  # wheel(270) -> motor(360) regen
    ("wm_rev", "wm", 342.0, 288.0, "b"),  # motor(360) -> wheel(270) drive
    ("mb_fwd", "mb",  18.0,  72.0, "t"),  # motor(0) -> battery(90) charge
    ("mb_rev", "mb",  72.0,  18.0, "b"),  # battery(90) -> motor(0) drive
    ("eb_rev", "eb", 162.0, 108.0, "o"),  # engine(180) -> battery(90) gen
]

FRAMES = 12
DOTS = 3
FLIP_MS = 50  # 20 FPS, 12 * 50ms = 600ms per dot spacing (1.8s full arc)


def envelope(u):
    """Smooth fade in/out at arc ends u in [0, 1]."""
    if u <= 0.0 or u >= 1.0:
        return 0.0
    if u < 0.16:
        t = u / 0.16
        return t * t * (3.0 - 2.0 * t)
    if u > 0.84:
        t = (1.0 - u) / 0.16
        return t * t * (3.0 - 2.0 * t)
    return 1.0


def render_frame(quad, a0, a1, rgb, frame_idx):
    qx, qy = QUADRANTS[quad]
    lcx = CX - qx
    lcy = CY - qy
    cr, cg, cb = rgb
    direction = 1.0 if a1 > a0 else -1.0
    span = abs(a1 - a0)

    # Precompute particle head + comet tail samples along the arc
    samples = []
    for k in range(DOTS):
        u_head = (k + frame_idx / float(FRAMES)) / float(DOTS)
        # Head + 5 trailing comet steps behind head (total tail ~8.5 degrees)
        for s in range(6):
            du = s * (1.7 / span)  # 1.7 deg per tail step
            u = u_head - du
            env = envelope(u)
            if env <= 0.01:
                continue
            deg = a0 + direction * (u * span)
            rad = math.radians(deg)
            px = lcx + R * math.cos(rad)
            py = lcy + R * math.sin(rad)
            if s == 0:
                # Bright white core + vivid color halo
                samples.append((px, py, 4.3, 12.5, env, 1.0))
            else:
                decay = (1.0 - s / 6.0) ** 1.6
                samples.append((px, py, 3.0 * (1.0 - s * 0.1), 9.0 * (1.0 - s * 0.08), env * decay * 0.72, 0.35 * decay))

    img = Image.new("RGBA", (QSIZE, QSIZE), (0, 0, 0, 0))
    pix = img.load()

    # Accumulate additive glow into float buffer
    buf_r = [[0.0] * QSIZE for _ in range(QSIZE)]
    buf_g = [[0.0] * QSIZE for _ in range(QSIZE)]
    buf_b = [[0.0] * QSIZE for _ in range(QSIZE)]
    buf_a = [[0.0] * QSIZE for _ in range(QSIZE)]

    for px, py, r_core, r_glow, weight, white_mix in samples:
        x0 = max(0, int(px - r_glow - 1))
        x1 = min(QSIZE - 1, int(px + r_glow + 1))
        y0 = max(0, int(py - r_glow - 1))
        y1 = min(QSIZE - 1, int(py + r_glow + 1))
        for y in range(y0, y1 + 1):
            dy = y + 0.5 - py
            dy2 = dy * dy
            for x in range(x0, x1 + 1):
                dx = x + 0.5 - px
                d = math.sqrt(dx * dx + dy2)
                if d >= r_glow:
                    continue
                # Soft halo
                t_glow = 1.0 - d / r_glow
                g_a = (t_glow * t_glow * 0.65) * weight
                # Crisp white-tinted core
                c_a = 0.0
                if d < r_core:
                    tc = 1.0 - d / r_core
                    c_a = min(1.0, tc * 2.1) * weight
                # Combine halo (colored) + core (white-mixed)
                a = min(1.0, g_a + c_a * (1.0 - g_a))
                wm = white_mix * (c_a / max(a, 1e-6))
                rr = cr * (1.0 - wm) + 255.0 * wm
                gg = cg * (1.0 - wm) + 255.0 * wm
                bb = cb * (1.0 - wm) + 255.0 * wm
                # Screen-like blend for overlapping tail segments
                oa = buf_a[y][x]
                na = oa + a * (1.0 - oa)
                if na > 1e-6:
                    buf_r[y][x] = (buf_r[y][x] * oa + rr * a * (1.0 - oa)) / na
                    buf_g[y][x] = (buf_g[y][x] * oa + gg * a * (1.0 - oa)) / na
                    buf_b[y][x] = (buf_b[y][x] * oa + bb * a * (1.0 - oa)) / na
                    buf_a[y][x] = na

    for y in range(QSIZE):
        for x in range(QSIZE):
            a = buf_a[y][x]
            if a > 0.004:
                pix[x, y] = (
                    int(min(255, round(buf_r[y][x]))),
                    int(min(255, round(buf_g[y][x]))),
                    int(min(255, round(buf_b[y][x]))),
                    int(min(255, round(a * 255.0))),
                )
    return img


def main():
    DRAWABLE.mkdir(parents=True, exist_ok=True)
    LAYOUT.mkdir(parents=True, exist_ok=True)
    total_bytes = 0
    for name, quad, a0, a1, ckey in ARCS:
        rgb = COLORS[ckey]
        children = []
        for f in range(FRAMES):
            res_name = f"hy_p_{name}_{f:02d}"
            out_path = DRAWABLE / f"{res_name}.png"
            im = render_frame(quad, a0, a1, rgb, f)
            im.save(out_path, optimize=True)
            total_bytes += out_path.stat().st_size
            children.append(
                f'    <ImageView android:layout_width="match_parent" android:layout_height="match_parent" '
                f'android:scaleType="fitXY" android:src="@drawable/{res_name}" />'
            )
        xml = (
            '<?xml version="1.0" encoding="utf-8"?>\n'
            '<ViewFlipper xmlns:android="http://schemas.android.com/apk/res/android"\n'
            '    android:layout_width="match_parent"\n'
            '    android:layout_height="match_parent"\n'
            '    android:autoStart="true"\n'
            f'    android:flipInterval="{FLIP_MS}">\n'
            + "\n".join(children)
            + "\n</ViewFlipper>\n"
        )
        (LAYOUT / f"hy_anim_{name}.xml").write_text(xml, encoding="utf-8")

    # Main hybrid widget layout: static background ImageView + proportionally weighted 2x2 ring overlay
    hybrid_xml = '''<?xml version="1.0" encoding="utf-8"?>
<FrameLayout xmlns:android="http://schemas.android.com/apk/res/android"
    android:layout_width="match_parent"
    android:layout_height="match_parent">
    <ImageView
        android:id="@+id/k8_split_image"
        android:layout_width="match_parent"
        android:layout_height="match_parent"
        android:scaleType="fitXY" />
    <LinearLayout
        android:layout_width="match_parent"
        android:layout_height="match_parent"
        android:orientation="vertical"
        android:weightSum="602">
        <FrameLayout
            android:layout_width="match_parent"
            android:layout_height="0px"
            android:layout_weight="159" />
        <LinearLayout
            android:layout_width="match_parent"
            android:layout_height="0px"
            android:layout_weight="248"
            android:orientation="horizontal"
            android:weightSum="616">
            <FrameLayout
                android:layout_width="0px"
                android:layout_height="match_parent"
                android:layout_weight="184" />
            <LinearLayout
                android:layout_width="0px"
                android:layout_height="match_parent"
                android:layout_weight="248"
                android:orientation="vertical"
                android:weightSum="2">
                <LinearLayout
                    android:layout_width="match_parent"
                    android:layout_height="0px"
                    android:layout_weight="1"
                    android:orientation="horizontal"
                    android:weightSum="2">
                    <FrameLayout
                        android:id="@+id/hy_q_ew"
                        android:layout_width="0px"
                        android:layout_height="match_parent"
                        android:layout_weight="1" />
                    <FrameLayout
                        android:id="@+id/hy_q_wm"
                        android:layout_width="0px"
                        android:layout_height="match_parent"
                        android:layout_weight="1" />
                </LinearLayout>
                <LinearLayout
                    android:layout_width="match_parent"
                    android:layout_height="0px"
                    android:layout_weight="1"
                    android:orientation="horizontal"
                    android:weightSum="2">
                    <FrameLayout
                        android:id="@+id/hy_q_eb"
                        android:layout_width="0px"
                        android:layout_height="match_parent"
                        android:layout_weight="1" />
                    <FrameLayout
                        android:id="@+id/hy_q_mb"
                        android:layout_width="0px"
                        android:layout_height="match_parent"
                        android:layout_weight="1" />
                </LinearLayout>
            </LinearLayout>
            <FrameLayout
                android:layout_width="0px"
                android:layout_height="match_parent"
                android:layout_weight="184" />
        </LinearLayout>
        <FrameLayout
            android:layout_width="match_parent"
            android:layout_height="0px"
            android:layout_weight="195" />
    </LinearLayout>
</FrameLayout>
'''
    (LAYOUT / "k8_split_hybrid.xml").write_text(hybrid_xml, encoding="utf-8")
    print(f"Generated {len(ARCS) * FRAMES} PNGs ({total_bytes / 1024:.1f} KiB) + {len(ARCS) + 1} layouts.")


if __name__ == "__main__":
    main()
