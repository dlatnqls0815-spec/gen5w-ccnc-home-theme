package io.github.k8home;

import android.content.Context;
import android.os.StatFs;
import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * 1.0.56 홈 2D 지도 자료 파일 찾기·USB 에서 들여오기.
 * PC 의 tools/map2d_build.py 결과를 USB 의 K8Home/map2d/k8map2d.pack 으로 넣으면 차 안(앱 폴더)으로 복사한다.
 * 차 /data 여유가 적으면(복사 뒤 200MB 미만) 복사하지 않고 USB 에서 바로 읽는다.
 * 찾는 순서: 앱 폴더 → /sdcard/K8Home/map2d(에뮬레이터·adb 시험) → USB.
 */
final class Map2dStore {
    private static final String TAG = "K8Map2d";
    static final String NAME = "k8map2d.pack";
    private static final String[] USB = {
        "/storage/usb0", "/storage/usb1", "/storage/usb2",
        "/mnt/media_rw/usb0", "/mnt/media_rw/usb1", "/mnt/media_rw/usb2",
    };
    private static final long KEEP_FREE = 200L * 1024 * 1024;
    private static volatile boolean copying;

    private Map2dStore() { }

    static File internal(Context context) {
        return new File(new File(context.getFilesDir(), "map2d"), NAME);
    }

    static File locate(Context context) {
        File in = internal(context);
        if (in.isFile() && in.length() > 64) return in;
        File sd = new File("/sdcard/K8Home/map2d/" + NAME);
        if (sd.isFile() && sd.length() > 64) return sd;
        File usb = onUsb();
        return usb;
    }

    static File onUsb() {
        for (String root : usbRoots()) {
            File f = new File(root, "K8Home/map2d/" + NAME);
            if (f.isFile() && f.length() > 64) return f;
        }
        return null;
    }

    private static Set<String> usbRoots() {
        Set<String> out = new LinkedHashSet<String>();
        try {
            BufferedReader in = new BufferedReader(new FileReader("/proc/mounts"));
            try {
                for (String line; (line = in.readLine()) != null; ) {
                    String[] f = line.split(" ");
                    if (f.length > 1 && f[1].toLowerCase(java.util.Locale.ROOT).contains("usb")) out.add(f[1]);
                }
            } finally {
                in.close();
            }
        } catch (IOException ignored) { }
        for (String r : USB) out.add(r);
        return out;
    }

    /** USB 에 새 자료가 있고 공간이 되면 앱 폴더로 복사. 끝나면 done 을 부른다(바뀐 게 없으면 안 부름). 작업 스레드에서. */
    static void importFromUsb(Context context, Runnable done) {
        if (copying) return;
        File src = onUsb();
        if (src == null) return;
        File dst = internal(context);
        if (dst.isFile() && dst.length() == src.length() && dst.lastModified() >= src.lastModified()) return;
        File dir = dst.getParentFile();
        if (dir != null && !dir.isDirectory() && !dir.mkdirs()) return;
        long free;
        try {
            StatFs fs = new StatFs(context.getFilesDir().getPath());
            free = fs.getAvailableBytes();
        } catch (RuntimeException e) {
            return;
        }
        long need = src.length() - (dst.isFile() ? dst.length() : 0);
        if (free - need < KEEP_FREE) {
            Log.i(TAG, "usb map not copied (free " + (free >> 20) + "MB, size " + (src.length() >> 20) + "MB) → read from USB");
            return;
        }
        copying = true;
        File tmp = new File(dir, NAME + ".tmp");
        try {
            InputStream in = new FileInputStream(src);
            OutputStream out = new FileOutputStream(tmp);
            try {
                byte[] buf = new byte[256 * 1024];
                for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
            } finally {
                in.close();
                out.close();
            }
            if (tmp.length() != src.length() || !tmp.renameTo(dst)) throw new IOException("copy incomplete");
            dst.setLastModified(src.lastModified());
            Log.i(TAG, "usb map copied " + (dst.length() >> 20) + "MB");
            if (done != null) done.run();
        } catch (IOException e) {
            Log.w(TAG, "usb map copy failed: " + e);
            tmp.delete();
        } finally {
            copying = false;
        }
    }
}
