package io.github.k8home.bridge.core;

import android.graphics.Bitmap;
import io.github.k8home.R;

/** Shared LP artwork. Each value is an index into a fixed, contrast-controlled set. */
public final class VinylPalette {
    private VinylPalette() {}
    public static final int DEFAULT = 0;
    private static final int[] NIGHT = {0xff65e4d4,0xffff97a4,0xffffae88,0xfff7ce78,0xff94e1ac,0xff75d5fa,0xff96b5ff,0xffc3a1ff,0xfff39dda};
    private static final int[] DAY = {0xff84f5e4,0xffffb3bb,0xffffc29e,0xffffe195,0xffabf7bc,0xff95dfff,0xffb0caff,0xffd6b8ff,0xffffb6e5};
    private static final int[] DISC = {
        R.drawable.mb_lp_disc_mint, R.drawable.mb_lp_disc_rose, R.drawable.mb_lp_disc_sunset,
        R.drawable.mb_lp_disc_gold, R.drawable.mb_lp_disc_leaf, R.drawable.mb_lp_disc_sky,
        R.drawable.mb_lp_disc_blue, R.drawable.mb_lp_disc_iris, R.drawable.mb_lp_disc_berry
    };
    private static final int[] BG_NIGHT = {
        R.drawable.mb_lp_bg_night_mint, R.drawable.mb_lp_bg_night_rose, R.drawable.mb_lp_bg_night_sunset,
        R.drawable.mb_lp_bg_night_gold, R.drawable.mb_lp_bg_night_leaf, R.drawable.mb_lp_bg_night_sky,
        R.drawable.mb_lp_bg_night_blue, R.drawable.mb_lp_bg_night_iris, R.drawable.mb_lp_bg_night_berry
    };
    private static final int[] BG_DAY = {
        R.drawable.mb_lp_bg_day_mint, R.drawable.mb_lp_bg_day_rose, R.drawable.mb_lp_bg_day_sunset,
        R.drawable.mb_lp_bg_day_gold, R.drawable.mb_lp_bg_day_leaf, R.drawable.mb_lp_bg_day_sky,
        R.drawable.mb_lp_bg_day_blue, R.drawable.mb_lp_bg_day_iris, R.drawable.mb_lp_bg_day_berry
    };
    private static final int[] PLAY_NIGHT = {
        R.drawable.mb_lp_play_night_mint, R.drawable.mb_lp_play_night_rose, R.drawable.mb_lp_play_night_sunset,
        R.drawable.mb_lp_play_night_gold, R.drawable.mb_lp_play_night_leaf, R.drawable.mb_lp_play_night_sky,
        R.drawable.mb_lp_play_night_blue, R.drawable.mb_lp_play_night_iris, R.drawable.mb_lp_play_night_berry
    };
    private static final int[] PLAY_DAY = {
        R.drawable.mb_lp_play_day_mint, R.drawable.mb_lp_play_day_rose, R.drawable.mb_lp_play_day_sunset,
        R.drawable.mb_lp_play_day_gold, R.drawable.mb_lp_play_day_leaf, R.drawable.mb_lp_play_day_sky,
        R.drawable.mb_lp_play_day_blue, R.drawable.mb_lp_play_day_iris, R.drawable.mb_lp_play_day_berry
    };
    public static int background(int p, boolean dark) { return (dark ? BG_NIGHT : BG_DAY)[p]; }
    public static int accent(int p, boolean dark) { return (dark ? NIGHT : DAY)[p]; }
    public static int disc(int p) { return DISC[p]; }
    public static int play(int p, boolean dark) { return (dark ? PLAY_NIGHT : PLAY_DAY)[p]; }

    public static int badgeColor(String pkg) {
        if (BridgeModels.PKG_APPLE_MUSIC.equals(pkg)) return 0xFFFA4B63;
        if (BridgeModels.PKG_YT_MUSIC.equals(pkg) || BridgeModels.PKG_YOUTUBE.equals(pkg)) return 0xFFF03A32;
        if (BridgeModels.PKG_MELON.equals(pkg)) return 0xFF0BB83F;
        if (BridgeModels.PKG_SPOTIFY.equals(pkg)) return 0xFF1DB954;
        if (BridgeModels.PKG_GENIE.equals(pkg)) return 0xFF1E96D6;
        if (BridgeModels.PKG_FLO.equals(pkg)) return 0xFF4A45F0;
        if (BridgeModels.PKG_BUGS.equals(pkg)) return 0xFFF0502D;
        if (BridgeModels.PKG_VIBE.equals(pkg)) return 0xFFE0285F;
        return 0xFF5B6774;
    }

    // Work stays on ArtDecodePool's single decoder. Never allocate or read a full RGBA copy.
    static int sample(Bitmap bitmap) {
        if (bitmap == null || bitmap.isRecycled()) return DEFAULT;
        int w = bitmap.getWidth(), h = bitmap.getHeight();
        if (w < 1 || h < 1) return DEFAULT;
        int[] scores = new int[NIGHT.length];
        for (int y = 0; y < 12; y++) {
            for (int x = 0; x < 12; x++) {
                int rgb = bitmap.getPixel((2*x+1)*w/24, (2*y+1)*h/24);
                int r = (rgb >> 16) & 255, g = (rgb >> 8) & 255, b = rgb & 255;
                int hi = Math.max(r, Math.max(g,b)), lo = Math.min(r,Math.min(g,b));
                int spread = hi - lo;
                if ((rgb >>> 24) < 128 || hi < 78 || lo > 222 || spread < 33) continue;
                int hue = hi == r ? 60*(g-b)/spread : hi == g ? 120 + 60*(b-r)/spread : 240 + 60*(r-g)/spread;
                if (hue < 0) hue += 360;
                int bin = hue < 7 || hue >= 338 ? 1 : hue < 33 ? 2 : hue < 70 ? 3 :
                        hue < 152 ? 4 : hue < 186 ? 0 : hue < 213 ? 5 : hue < 250 ? 6 : hue < 293 ? 7 : 8;
                scores[bin] += spread * hi;
            }
        }
        int best = DEFAULT;
        for (int i=1; i<scores.length; i++) if (scores[i] > scores[best]) best = i;
        return scores[best] < 75000 ? DEFAULT : best;
    }
}
