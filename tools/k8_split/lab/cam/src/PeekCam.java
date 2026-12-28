import android.graphics.Bitmap;
import android.os.IBinder;
import android.os.SystemClock;
import java.lang.reflect.Method;

/**
 * Emulator lab only: looks at the real composed screen, not at view properties.
 * CLASSPATH=peekcam.jar app_process / PeekCam <seconds>
 * Lab colours right of x=1280: stock popup background and edge 0xffcc2030 (red), "another stock popup" 0xff20a040 (green).
 * Red without green = one of our popups leaked; those captures are printed. Captures are 8-15ms apart.
 */
public final class PeekCam {
    private static final int W = 480, H = 180;   // 1920x720 / 4
    public static void main(String[] a) throws Exception {
        long end = SystemClock.uptimeMillis() + Long.parseLong(a[0]) * 1000L;
        Class<?> sc = Class.forName("android.view.SurfaceControl");
        Method shot = sc.getMethod("screenshot", int.class, int.class);
        int[] px = new int[W * H];
        int frames = 0, red = 0, green = 0; long worst = 0, last = SystemClock.uptimeMillis();
        while (SystemClock.uptimeMillis() < end) {
            Bitmap b = (Bitmap) shot.invoke(null, W, H);
            long now = SystemClock.uptimeMillis();
            if (b == null) { System.out.println("CAM no bitmap"); return; }
            Bitmap s = b.getConfig() == Bitmap.Config.ARGB_8888 ? b : b.copy(Bitmap.Config.ARGB_8888, false);
            s.getPixels(px, 0, W, 0, 0, W, H);
            int n = 0, other = 0, minX = W, maxX = 0;
            for (int y = 0; y < H; y++) for (int x = W * 2 / 3; x < W; x++) {
                int p = px[y * W + x], r = p >> 16 & 255, g = p >> 8 & 255, bl = p & 255;
                if (r > 150 && g < 80 && bl < 100 && r - g > 100) { n++; if (x < minX) minX = x; if (x > maxX) maxX = x; }
                else if (g > 120 && r < 80 && bl < 110) other++;
            }
            if (s != b) s.recycle();
            b.recycle();
            frames++; worst = Math.max(worst, now - last); last = now;
            if (other > 60) green++;
            else if (n > 60) { red++; System.out.println("CAM RED t=" + now + " px=" + n + " x=" + minX * 4 + ".." + maxX * 4); }
        }
        System.out.println("CAM done frames=" + frames + " red=" + red + " green=" + green + " worstGapMs=" + worst);
    }
}
