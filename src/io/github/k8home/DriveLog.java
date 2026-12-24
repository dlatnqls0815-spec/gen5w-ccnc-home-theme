package io.github.k8home;

import android.content.Context;
import android.os.Handler;
import android.os.SystemClock;
import android.util.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * 1.0.156: 홈 지도 안내선을 고치기 위한 주행 기록. 순정 안내·우리가 그린 선·실제로 지나간 자리를 함께 남겨,
 * PC 에서 "실제로 간 길"을 정답으로 자동 채점한다(tools/map2d_route_sim/DriveScore.java).
 *
 * 위치가 그대로 들어가므로: 기본 꺼짐, 앱 전용 폴더에만 저장(다른 앱이 못 읽음), 진단 로그에는 절대 섞지 않고
 * 사용자가 "주행 기록 USB에 저장"을 누를 때만 따로 된 파일로 나간다. 끄면 지운다.
 *
 * 줄 꼴(좌표는 Map2dData 단위, t 는 켜진 뒤 0.1초):
 *  S 판 시각ms | P t x y 방위 km/h 맞춘x 맞춘y 도로id 첫회전m | L t 종류:m:진입방위:층:이름|... (없으면 -) | D t x y 경유 남은m (없으면 -)
 *  R t n|d 끝난이유 x0 y0 dx,dy ... (화면에 그린 선, 차 앞 약 700 m, 간격은 16단위)
 * UI 스레드에서는 글자만 모으고(숫자는 그대로 붙여 객체를 안 만듦) 파일은 작업 스레드가 쓴다.
 */
final class DriveLog {
    private DriveLog() {}

    private static final String TAG = "K8Map2d";
    static final long PART_LIMIT = 4L * 1024 * 1024;
    private static final int FLUSH_CHARS = 12000;
    private static final long FLUSH_MS = 30000L, LINE_MS = 3000L;
    private static final Object FILE_LOCK = new Object();

    private static boolean on;   // UI 스레드 전용
    private static File dir;
    private static StringBuilder buf = new StringBuilder(FLUSH_CHARS + 2048);
    private static long flushedAt, lineAt;
    private static Object lineObj;

    static void init(Context context) {
        dir = new File(context.getApplicationContext().getFilesDir(), "drive");
        setOn(ThemePrefs.driveLog(context));
    }

    static boolean on() { return on; }

    static void setOn(boolean value) {
        if (value == on) return;
        on = value;
        buf.setLength(0);
        lineObj = null;
        if (value) buf.append("S 1 ").append(System.currentTimeMillis()).append('\n');
        flushedAt = SystemClock.uptimeMillis();
    }

    /** 끄기: 지금까지 남긴 기록도 지운다(배경 스레드에서). */
    static void clear() {
        synchronized (FILE_LOCK) {
            if (dir == null) return;
            new File(dir, "drive.log").delete();
            new File(dir, "drive.old").delete();
        }
    }

    private static StringBuilder head(char kind) {
        return buf.append(kind).append(' ').append(SystemClock.uptimeMillis() / 100);
    }

    static void fix(double x, double y, float h, int kmh, double nx, double ny, int road, int firstM) {
        if (!on) return;
        head('P').append(' ').append((int) x).append(' ').append((int) y).append(' ').append(Math.round(h)).append(' ').append(kmh)
            .append(' ').append((int) nx).append(' ').append((int) ny).append(' ').append(road).append(' ').append(firstM).append('\n');
    }

    static void turns(Map2dRoute.Turn[] list) {
        if (!on) return;
        StringBuilder b = head('L').append(' ');
        if (list == null) b.append('-');
        else for (int i = 0; i < list.length; i++) {
            Map2dRoute.Turn t = list[i];
            if (i > 0) b.append('|');
            b.append(t.kind).append(':').append(t.meters).append(':').append(t.inAngle).append(':').append(t.layerHint).append(':');
            for (int k = 0; k < t.name.length(); k++) {
                char c = t.name.charAt(k);
                b.append(c == '|' || c < ' ' ? '/' : c);
            }
        }
        b.append('\n');
    }

    static void dest(boolean has, double x, double y, int waypoints, int total) {
        if (!on) return;
        head('D');
        if (has) buf.append(' ').append((int) x).append(' ').append((int) y).append(' ').append(waypoints).append(' ').append(total);
        else buf.append(" -");
        buf.append('\n');
    }

    /** 화면에 그리는 선이 바뀌었을 때만(3초에 한 번까지). owner = 선 객체(같으면 안 적음). */
    static void line(Object owner, boolean dest, String why, float[] p, double ox, double oy, double x, double y, double mpu) {
        if (!on || owner == lineObj) return;
        long now = SystemClock.uptimeMillis();
        if (now - lineAt < LINE_MS) return;
        lineAt = now;
        lineObj = owner;
        StringBuilder b = head('R').append(dest ? " d " : " n ");
        if (owner == null || p == null || p.length < 4) { b.append("none\n"); return; }
        for (int i = 0; i < why.length(); i++) b.append(why.charAt(i) == ' ' ? '_' : why.charAt(i));
        int near = 0, n = p.length / 2;
        double best = Double.MAX_VALUE;
        for (int i = 0; i < n; i++) {
            double dx = p[i * 2] + ox - x, dy = p[i * 2 + 1] + oy - y, d = dx * dx + dy * dy;
            if (d < best) { best = d; near = i; }
        }
        if (near > 0) near--;
        int px = (int) ((p[near * 2] + ox) / 16), py = (int) ((p[near * 2 + 1] + oy) / 16);
        b.append(' ').append(px).append(' ').append(py);
        double left = 700 / mpu;
        for (int i = near + 1; i < n && left > 0 && i < near + 140; i++) {
            left -= Map2dRoute.hyp(p[i * 2] - p[i * 2 - 2], p[i * 2 + 1] - p[i * 2 - 1]);
            int qx = (int) ((p[i * 2] + ox) / 16), qy = (int) ((p[i * 2 + 1] + oy) / 16);
            b.append(' ').append(qx - px).append(',').append(qy - py);
            px = qx;
            py = qy;
        }
        b.append('\n');
    }

    /** 모인 글이 많거나 30초가 지났으면 작업 스레드로 넘긴다. force = 화면을 떠날 때. */
    static void flush(Handler worker, boolean force) {
        if (!on || dir == null || buf.length() == 0) return;
        long now = SystemClock.uptimeMillis();
        if (!force && buf.length() < FLUSH_CHARS && now - flushedAt < FLUSH_MS) return;
        flushedAt = now;
        final StringBuilder part = buf;
        buf = new StringBuilder(FLUSH_CHARS + 2048);
        Runnable save = new Runnable() {
            @Override public void run() { append(part.toString()); }
        };
        if (worker == null || !worker.post(save)) new Thread(save, "k8-drive-log").start();
    }

    private static void append(String text) {
        synchronized (FILE_LOCK) {
            try {
                if (!dir.isDirectory() && !dir.mkdirs()) return;
                File f = new File(dir, "drive.log");
                if (f.length() > PART_LIMIT) {
                    File old = new File(dir, "drive.old");
                    old.delete();
                    f.renameTo(old);
                }
                FileOutputStream o = new FileOutputStream(f, true);
                try { o.write(text.getBytes("UTF-8")); } finally { o.close(); }
            } catch (IOException e) {
                Log.w(TAG, "append: " + e);
            }
        }
    }

    /** 배경 스레드에서: 기록을 zip 하나로 묶는다. 기록이 없으면 null. */
    static File pack(Context context, String name) throws IOException {
        synchronized (FILE_LOCK) {
            File now = new File(dir, "drive.log"), old = new File(dir, "drive.old");
            if (now.length() == 0 && old.length() == 0) return null;
            File out = new File(context.getCacheDir(), name);
            ZipOutputStream zip = new ZipOutputStream(new FileOutputStream(out));
            try {
                zip.putNextEntry(new ZipEntry("drive.txt"));
                byte[] b = new byte[32768];
                for (File f : new File[] {old, now}) {
                    if (f.length() == 0) continue;
                    FileInputStream in = new FileInputStream(f);
                    try { for (int n; (n = in.read(b)) > 0; ) zip.write(b, 0, n); } finally { in.close(); }
                }
                zip.closeEntry();
            } finally {
                zip.close();
            }
            return out;
        }
    }
}
