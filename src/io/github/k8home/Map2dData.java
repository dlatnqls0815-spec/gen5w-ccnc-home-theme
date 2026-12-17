package io.github.k8home;

import android.util.Log;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.Charset;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

/**
 * 1.0.56 홈 2D 지도 자료(tools/map2d_build.py 가 만든 k8map2d.pack) 읽기.
 * 좌표는 세계를 2^31 로 나눈 메르카토르 정수(한국은 int 범위 안). 타일은 zoom 15(위도 37도에서 약 977 m).
 * 파일 형식은 map2d_build.py 맨 위 설명과 같아야 한다.
 */
final class Map2dData {
    private static final String TAG = "K8Map2d";
    private static final Charset UTF8 = Charset.forName("UTF-8");

    static final int AREA_WATER = 1, AREA_PARK = 2, AREA_FOREST = 3;
    static final int RAIL = 8, WATERLINE = 9;
    static final int F_TUNNEL = 1, F_BRIDGE = 2, F_ONEWAY = 4;

    final File file;
    final int zoom, tileUnits;
    final String meta;
    private final RandomAccessFile raf;
    private final int[] tx, ty, len;
    private final long[] off;

    static final class Tile {
        final int x, y;
        String[] names = new String[0];
        // 면: 종류, 고리 목록(각 고리 = x,y 번갈아)
        byte[] areaKind = new byte[0];
        int[][][] areaRings = new int[0][][];
        // 도로 조각
        int[] roadId = new int[0];
        byte[] roadClass = new byte[0], roadFlags = new byte[0];
        short[] roadName = new short[0];
        int[][] roadPts = new int[0][];
        // 건물
        short[] buildingName = new short[0];
        int[][] buildingPts = new int[0][];
        // 이름표
        byte[] labelKind = new byte[0], labelPrio = new byte[0];
        short[] labelName = new short[0];
        int[] labelX = new int[0], labelY = new int[0];

        /** 1.0.58: 그리는 쪽(Map2dView 작업 스레드)이 이 칸에서 만든 이름표를 다시 쓰려고 붙여 두는 자리(글자 크기 drawKey). */
        Object drawCache;
        float drawKey;

        Tile(int x, int y) { this.x = x; this.y = y; }

        String name(short ix) {
            int i = ix & 0xFFFF;
            return i < names.length ? names[i] : "";
        }
    }

    static Map2dData open(File f) {
        RandomAccessFile r = null;
        try {
            r = new RandomAccessFile(f, "r");
            byte[] magic = new byte[4];
            r.readFully(magic);
            if (magic[0] != 'K' || magic[1] != '8' || magic[2] != 'M' || magic[3] != '2') throw new IOException("magic");
            int version = r.readUnsignedShort();
            int zoom = r.readUnsignedByte();
            int bits = r.readUnsignedByte();
            int count = r.readInt();
            int metaLen = r.readUnsignedShort();
            if (version != 1 || bits != 31 || zoom < 10 || zoom > 18 || count < 0 || count > 2000000) throw new IOException("header");
            byte[] m = new byte[metaLen];
            r.readFully(m);
            byte[] index = new byte[count * 20];
            r.readFully(index);
            DataInputStream in = new DataInputStream(new ByteArrayInputStream(index));
            int[] tx = new int[count], ty = new int[count], len = new int[count];
            long[] off = new long[count];
            for (int i = 0; i < count; i++) {
                tx[i] = in.readInt();
                ty[i] = in.readInt();
                off[i] = in.readLong();
                len[i] = in.readInt();
            }
            return new Map2dData(f, r, zoom, new String(m, UTF8), tx, ty, off, len);
        } catch (IOException | RuntimeException bad) {
            Log.w(TAG, "map pack unreadable: " + f + " (" + bad + ")");
            if (r != null) try { r.close(); } catch (IOException ignored) { }
            return null;
        }
    }

    private Map2dData(File f, RandomAccessFile r, int zoom, String meta, int[] tx, int[] ty, long[] off, int[] len) {
        this.file = f;
        this.raf = r;
        this.zoom = zoom;
        this.tileUnits = 1 << (31 - zoom);
        this.meta = meta;
        this.tx = tx;
        this.ty = ty;
        this.off = off;
        this.len = len;
    }

    int tileCount() { return tx.length; }

    void close() {
        try { raf.close(); } catch (IOException ignored) { }
    }

    private int find(int x, int y) {
        int lo = 0, hi = tx.length - 1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            int c = tx[mid] != x ? (tx[mid] < x ? -1 : 1) : (ty[mid] < y ? -1 : ty[mid] > y ? 1 : 0);
            if (c == 0) return mid;
            if (c < 0) lo = mid + 1; else hi = mid - 1;
        }
        return -1;
    }

    /** 없는 타일(바다·자료 밖)은 빈 타일. 읽기 실패도 빈 타일(로그만). 여러 스레드에서 불러도 된다. */
    Tile load(int x, int y) { return load(x, y, false); }

    /** 화면 밖의 경로 계산용 칸은 도로만 푼다. */
    Tile load(int x, int y, boolean roadsOnly) {
        Tile t = new Tile(x, y);
        int i = find(x, y);
        if (i < 0) return t;
        byte[] packed = new byte[len[i]];
        try {
            synchronized (raf) {
                raf.seek(off[i]);
                raf.readFully(packed);
            }
            decode(t, inflate(packed), x * (long) tileUnits, y * (long) tileUnits, roadsOnly);
        } catch (IOException | DataFormatException | RuntimeException bad) {
            Log.w(TAG, "tile " + x + "," + y + " unreadable: " + bad);
            return new Tile(x, y);
        }
        return t;
    }

    private static byte[] inflate(byte[] packed) throws DataFormatException {
        Inflater inf = new Inflater();
        try {
            inf.setInput(packed);
            byte[] buf = new byte[Math.max(4096, packed.length * 4)];
            int n = 0;
            while (!inf.finished()) {
                if (n == buf.length) {
                    byte[] bigger = new byte[buf.length * 2];
                    System.arraycopy(buf, 0, bigger, 0, n);
                    buf = bigger;
                }
                int got = inf.inflate(buf, n, buf.length - n);
                if (got == 0 && (inf.needsInput() || inf.needsDictionary())) break;
                n += got;
            }
            byte[] out = new byte[n];
            System.arraycopy(buf, 0, out, 0, n);
            return out;
        } finally {
            inf.end();
        }
    }

    /** 빅엔디안 + 지그재그 가변 길이 정수 읽기. */
    private static final class Reader {
        final byte[] b;
        int p;
        Reader(byte[] b) { this.b = b; }
        int u8() { return b[p++] & 0xFF; }
        int u16() { int v = ((b[p] & 0xFF) << 8) | (b[p + 1] & 0xFF); p += 2; return v; }
        int i32() { int v = ((b[p] & 0xFF) << 24) | ((b[p + 1] & 0xFF) << 16) | ((b[p + 2] & 0xFF) << 8) | (b[p + 3] & 0xFF); p += 4; return v; }
        long var() {
            long v = 0;
            int shift = 0;
            while (true) {
                int c = b[p++] & 0xFF;
                v |= (long) (c & 0x7F) << shift;
                if ((c & 0x80) == 0) break;
                shift += 7;
            }
            return (v >>> 1) ^ -(v & 1);
        }
        int[] points(int n, long ox, long oy) {
            int[] out = new int[n * 2];
            long x = ox, y = oy;
            for (int i = 0; i < n; i++) {
                x += var();
                y += var();
                out[i * 2] = (int) x;
                out[i * 2 + 1] = (int) y;
            }
            return out;
        }
    }

    private static void decode(Tile t, byte[] data, long ox, long oy, boolean roadsOnly) {
        Reader r = new Reader(data);
        if (r.u8() != 1) return;
        int ns = r.u16();
        t.names = new String[ns];
        // 문자열은 도로 이름도 들어 있다. 도로 전용일 때 필요한 이름만 뒤에서 읽는다.
        int[] offsets = roadsOnly ? new int[ns] : null;
        for (int i = 0; i < ns; i++) {
            int l = r.u16();
            if (roadsOnly) offsets[i] = r.p - 2;
            else t.names[i] = new String(data, r.p, l, UTF8);
            r.p += l;
        }
        int na = r.i32();
        if (!roadsOnly) {
            t.areaKind = new byte[na];
            t.areaRings = new int[na][][];
        }
        for (int i = 0; i < na; i++) {
            int kind = r.u8(), rings = r.u8();
            if (roadsOnly) {
                for (int k = 0; k < rings; k++) {
                    int coords = r.u16() * 2;
                    for (int j = 0; j < coords; j++) r.var();
                }
                continue;
            }
            t.areaKind[i] = (byte) kind;
            t.areaRings[i] = new int[rings][];
            for (int k = 0; k < rings; k++) t.areaRings[i][k] = r.points(r.u16(), ox, oy);
        }
        int nr = r.i32();
        t.roadId = new int[nr];
        t.roadClass = new byte[nr];
        t.roadFlags = new byte[nr];
        t.roadName = new short[nr];
        t.roadPts = new int[nr][];
        for (int i = 0; i < nr; i++) {
            t.roadId[i] = r.i32();
            t.roadClass[i] = (byte) r.u8();
            t.roadFlags[i] = (byte) r.u8();
            t.roadName[i] = (short) r.u16();
            t.roadPts[i] = r.points(r.u16(), ox, oy);
        }
        if (roadsOnly) {
            for (short ix : t.roadName) {
                int n = ix & 0xFFFF;
                if (n >= ns || t.names[n] != null) continue;
                r.p = offsets[n];
                int len = r.u16();
                t.names[n] = new String(data, r.p, len, UTF8);
            }
            return;
        }
        int nb = r.i32();
        t.buildingName = new short[nb];
        t.buildingPts = new int[nb][];
        for (int i = 0; i < nb; i++) {
            t.buildingName[i] = (short) r.u16();
            t.buildingPts[i] = r.points(r.u16(), ox, oy);
        }
        int nl = r.i32();
        t.labelKind = new byte[nl];
        t.labelPrio = new byte[nl];
        t.labelName = new short[nl];
        t.labelX = new int[nl];
        t.labelY = new int[nl];
        for (int i = 0; i < nl; i++) {
            t.labelKind[i] = (byte) r.u8();
            t.labelPrio[i] = (byte) r.u8();
            t.labelName[i] = (short) r.u16();
            int[] p = r.points(1, ox, oy);
            t.labelX[i] = p[0];
            t.labelY[i] = p[1];
        }
    }

    // ---- 좌표 ----
    static final double WORLD = 2147483648.0;

    static double unitX(double lon) { return (lon + 180.0) / 360.0 * WORLD; }

    static double unitY(double lat) {
        double s = Math.sin(Math.toRadians(Math.max(-85, Math.min(85, lat))));
        return (0.5 - Math.log((1 + s) / (1 - s)) / (4 * Math.PI)) * WORLD;
    }

    /** 그 위도에서 1 단위가 몇 m 인지. */
    static double metersPerUnit(double lat) {
        return 40075016.686 / WORLD * Math.cos(Math.toRadians(lat));
    }

    static double latOf(double unitY) {
        double n = Math.PI - 2 * Math.PI * unitY / WORLD;
        return Math.toDegrees(Math.atan(Math.sinh(n)));
    }
}
