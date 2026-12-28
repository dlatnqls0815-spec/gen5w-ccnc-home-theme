import android.graphics.Bitmap;
import android.os.SystemClock;
import java.lang.reflect.Method;

/**
 * Emulator lab only. CLASSPATH=navcam.jar app_process / NavCam <seconds>
 * One line per captured frame: "F <wall ms> navi=<0-100> split=<0-100> bare=<0-100> low=<hash> all=<hash>"
 *  navi  = fake map visible on the left, split = magenta split window (opacity-ish), bare = fake map visible where the bottom bar belongs,
 *  low/all = coarse hash of the bottom strip / of the whole screen.
 */
public final class NavCam {
    private static final int W = 480, H = 180;
    private static int near(int p, int r, int g, int b) { return Math.abs((p >> 16 & 255) - r) < 7 && Math.abs((p >> 8 & 255) - g) < 7 && Math.abs((p & 255) - b) < 7 ? 1 : 0; }
    private static int hash(int[] px, int y0, int y1, int x1) { int h = 7; for (int y = y0; y < y1; y += 3) for (int x = 2; x < x1; x += 5) { int p = px[y * W + x]; h = h * 31 + ((p >> 20 & 15) << 8 | (p >> 12 & 15) << 4 | (p >> 4 & 15)); } return h; }
    public static void main(String[] a) throws Exception {
        long end = SystemClock.uptimeMillis() + Long.parseLong(a[0]) * 1000L;
        Method shot = Class.forName("android.view.SurfaceControl").getMethod("screenshot", int.class, int.class);
        int[] px = new int[W * H]; StringBuilder out = new StringBuilder();
        while (SystemClock.uptimeMillis() < end) {
            Bitmap b = (Bitmap) shot.invoke(null, W, H);
            long wall = System.currentTimeMillis();
            if (b == null) { System.out.println("CAM no bitmap"); return; }
            Bitmap s = b.getConfig() == Bitmap.Config.ARGB_8888 ? b : b.copy(Bitmap.Config.ARGB_8888, false);
            s.getPixels(px, 0, W, 0, 0, W, H); if (s != b) s.recycle(); b.recycle();
            int navi = 0, nn = 0, split = 0, sn = 0, bare = 0, bn = 0;
            for (int y = 25; y < 60; y += 2) for (int x = 45; x < 140; x += 2) { nn++; navi += near(px[y * W + x], 44, 58, 50); }
            for (int y = 20; y < 150; y += 3) for (int x = 330; x < 450; x += 3) { int p = px[y * W + x]; sn++; int m = Math.min(p >> 16 & 255, p & 255) - (p >> 8 & 255); split += Math.max(0, m); }
            for (int y = 162; y < 179; y += 2) for (int x = 20; x < 440; x += 3) { bn++; bare += near(px[y * W + x], 36, 41, 48); }
            out.append("F ").append(wall).append(" navi=").append(navi * 100 / nn).append(" split=").append(split * 100 / (sn * 255)).append(" bare=").append(bare * 100 / bn)
               .append(" low=").append(hash(px, 160, 180, W)).append(" all=").append(hash(px, 0, 180, W)).append('\n');
        }
        System.out.print(out); System.out.println("CAM done");
    }
}
