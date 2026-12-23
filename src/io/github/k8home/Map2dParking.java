package io.github.k8home;

import android.util.Log;

import java.io.DataInputStream;
import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.Charset;

/**
 * 1.0.144: 홈 2D 지도 주차장 자료(tools/parking_pack.py 가 만든 k8parking.bin).
 * 공공데이터포털 전국주차장정보표준데이터 + OpenStreetMap 주차장·지하주차장·입구.
 * 지도 자료(k8map2d.pack)와 따로 두어 지도를 다시 만들지 않고 주차장만 갱신할 수 있다.
 * 좌표는 지도 자료와 같은 단위(2^31 세계), x 오름차순 정렬 → 화면 근처만 이분 탐색으로 찾는다.
 */
final class Map2dParking {
    private static final String TAG = "K8Map2d";
    static final String NAME = "k8parking.bin";
    static final int LOT = 1, UNDER = 2, MULTI = 3, ENTR = 4;
    static final int F_PUBLIC = 0x08, F_FREE = 0x10, F_STREET = 0x20;
    private static final File SHARED = new File("/sdcard/K8Home/map2d", NAME);
    private static final String[] USB = {
        "/storage/usb0", "/storage/usb1", "/storage/usb2",
        "/mnt/media_rw/usb0", "/mnt/media_rw/usb1", "/mnt/media_rw/usb2",
    };
    private static final Charset UTF8 = Charset.forName("UTF-8");
    private static final int MAX_BYTES = 16 * 1024 * 1024;

    final int n;
    final int[] x, y;
    final byte[] kind;
    private final int[] nameOff;
    private final byte[] blob;
    private final String[] labels;   // 처음 그릴 때 한 번만 만든다(그리기 중 할당 최소화)
    final String meta;

    private Map2dParking(int n, int[] x, int[] y, byte[] kind, int[] nameOff, byte[] blob, String meta) {
        this.n = n;
        this.x = x;
        this.y = y;
        this.kind = kind;
        this.nameOff = nameOff;
        this.blob = blob;
        this.meta = meta;
        this.labels = new String[n];
    }

    int type(int i) { return kind[i] & 7; }

    /** 화면에 쓸 이름(없으면 ""). 무료면 " · 무료", 지하면 " (지하)"를 붙인다. */
    String label(int i) {
        String s = labels[i];
        if (s != null) return s;
        int o = nameOff[i];
        String name = "";
        if (o >= 0 && o < blob.length) {
            int len = blob[o] & 0xFF;
            if (o + 1 + len <= blob.length) name = new String(blob, o + 1, len, UTF8);
        }
        int t = type(i);
        if (t == ENTR) name = name.isEmpty() ? "주차장 입구" : name + " 입구";
        else if (!name.isEmpty()) {
            if (t == UNDER && !name.contains("지하")) name += " (지하)";
            if ((kind[i] & F_FREE) != 0) name += " · 무료";
        }
        labels[i] = name;
        return name;
    }

    /** x 가 lo 이상인 첫 자리. */
    int lowerBound(int lo) {
        int a = 0, b = n;
        while (a < b) {
            int m = (a + b) >>> 1;
            if (x[m] < lo) a = m + 1; else b = m;
        }
        return a;
    }

    /** 공용 저장소(/sdcard/K8Home/map2d)에 있는 것을 읽고, USB 에 다른 판이 있으면 먼저 옮긴다. 작업 스레드 전용. */
    static synchronized Map2dParking open(android.content.Context context) {
        File usb = null;
        for (String root : UsbMounts.readRoots(USB)) {
            File f = new File(root, "K8Home/map2d/" + NAME);
            if (f.isFile() && f.length() > 16) { usb = f; break; }
        }
        if (usb != null && (!SHARED.isFile() || SHARED.length() != usb.length()
                || usb.lastModified() > SHARED.lastModified())) {
            Map2dParking incoming = read(usb);
            if (incoming != null) {
                if (!copy(usb, SHARED)) return incoming;
            }
        }
        if (SHARED.isFile()) {
            Map2dParking p = read(SHARED);
            if (p != null) return p;
        }
        // 공용 저장소가 없는 기기(에뮬레이터 등): 앱 폴더(지도 자료 예전 자리)
        File local = new File(new File(context.getFilesDir(), "map2d"), NAME);
        return local.isFile() ? read(local) : null;
    }

    private static boolean copy(File src, File dst) {
        File dir = dst.getParentFile();
        File tmp = new File(dir, NAME + ".tmp");
        try {
            if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("shared directory unavailable");
            byte[] buf = new byte[64 * 1024];
            try (FileInputStream in = new FileInputStream(src); FileOutputStream out = new FileOutputStream(tmp)) {
                for (int k; (k = in.read(buf)) > 0; ) out.write(buf, 0, k);
                out.getFD().sync();
            }
            if (tmp.length() != src.length()) throw new IOException("copy incomplete");
            tmp.setReadable(true, false);
            tmp.setLastModified(src.lastModified());
            if (dst.exists() && !dst.delete()) throw new IOException("cannot replace");
            if (!tmp.renameTo(dst)) throw new IOException("cannot publish");
            Log.i(TAG, "parking saved " + dst.length());
            return true;
        } catch (IOException | RuntimeException e) {
            Log.w(TAG, "parking copy failed: " + e);
            tmp.delete();
            return false;
        }
    }

    static Map2dParking read(File f) {
        if (f == null || !f.isFile() || f.length() > MAX_BYTES) return null;
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(f), 64 * 1024))) {
            byte[] magic = new byte[4];
            in.readFully(magic);
            if (magic[0] != 'K' || magic[1] != '8' || magic[2] != 'P' || magic[3] != 'K') return null;
            int ver = in.readUnsignedShort();
            if (ver != 1) return null;
            int n = in.readInt();
            int metaLen = in.readUnsignedShort();
            if (n < 0 || n > 1000000) return null;
            byte[] mb = new byte[metaLen];
            in.readFully(mb);
            int[] x = new int[n], y = new int[n], off = new int[n];
            for (int i = 0; i < n; i++) x[i] = in.readInt();
            for (int i = 0; i < n; i++) y[i] = in.readInt();
            byte[] kind = new byte[n];
            in.readFully(kind);
            for (int i = 0; i < n; i++) off[i] = in.readInt();
            int blobLen = in.readInt();
            if (blobLen < 0 || blobLen > MAX_BYTES) return null;
            byte[] blob = new byte[blobLen];
            in.readFully(blob);
            for (int i = 1; i < n; i++) if (x[i] < x[i - 1]) return null;   // 정렬 깨진 파일은 안 씀
            Log.i(TAG, "parking " + n + " from " + f);
            return new Map2dParking(n, x, y, kind, off, blob, new String(mb, UTF8));
        } catch (IOException | RuntimeException e) {
            Log.w(TAG, "parking read failed " + f + ": " + e);
            return null;
        }
    }
}
