package io.github.k8home;

import android.util.Log;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.Charset;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

/**
 * 1.0.56 홈 2D 지도 자료(tools/map2d_build.py 가 만든 k8map2d.pack) 읽기.
 * 1.0.115 (Phase 4):
 * - 도로 전용 타일 LRU 캐시(roadCache, 160칸)를 분리해 A* 경로 탐색(loadCorridor)·extendTiles 의
 *   반복 디스크 I/O·zlib 해제·raf 락 경합을 제거했다.
 * - 스레드별 Inflater 와 해제 버퍼를 재사용하고, 이름표 디코드의 int[2] 배열 할당을 제거했다.
 * - 타일 v2 형식(roadsOffset 헤더)을 하위 호환 지원해 roadsOnly=true 시 면(areas) 스킵 루프 자체를 생략한다.
 */
final class Map2dData {
    private static final String TAG = "K8Map2d";
    private static final Charset UTF8 = Charset.forName("UTF-8");

    static final int AREA_WATER = 1, AREA_PARK = 2, AREA_FOREST = 3;
    static final int RAIL = 8, WATERLINE = 9;
    static final int F_TUNNEL = 1, F_BRIDGE = 2, F_ONEWAY = 4, F_LINK = 8;
    /** 회전 제한 종류 bit0: 0=금지(no_*), 1=유일허용(only_*). bit1..3: 1=좌, 2=우, 3=직, 4=U턴, 5=기타. */
    static final int REST_ONLY = 1;
    private static final int[] EMPTY_INT = new int[0];
    private static final byte[] EMPTY_BYTE = new byte[0];

    static boolean isLink(int flags) { return (flags & F_LINK) != 0; }
    /** OSM 전체 차로 수(0=미지정, 1..15). */
    static int roadLanes(int flags) { return (flags >>> 4) & 0x0F; }
    /** 진행 방향 편도 차로 수(0=미지정). 일방통행은 lanes 그대로, 양방은 올림 절반. */
    static int dirLanes(int flags) {
        int ln = (flags >>> 4) & 0x0F;
        if (ln <= 0) return 0;
        return (flags & F_ONEWAY) != 0 ? ln : ((ln + 1) >>> 1);
    }

    /** A* 회랑(MAX_CORRIDOR_TILES=144)이 통째로 들어가는 도로 전용 경량 LRU 캐시 상한. */
    static final int MAX_ROAD_CACHE_TILES = 160;
    private static final int MAX_RETAINED_INFLATE_BUF = 512 * 1024;

    final File file;
    final int zoom, tileUnits;
    final String meta;
    /** 1.0.144: 주차장 자료(k8parking.bin, 없으면 null). 여는 스레드에서 한 번 넣는다. */
    volatile Map2dParking parking;
    private final RandomAccessFile raf;
    private volatile boolean closed;
    private final int[] tx, ty, len;
    private final long[] off;

    // 도로 전용 타일 LRU 캐시 (A* routeWorker 와 render worker 공용, 동기화 보호)
    private final LinkedHashMap<Long, Tile> roadCache = new LinkedHashMap<Long, Tile>(MAX_ROAD_CACHE_TILES + 16, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<Long, Tile> eldest) {
            return size() > MAX_ROAD_CACHE_TILES;
        }
    };

    void trimRoadCache(int maxKeep) {
        int limit = Math.max(0, maxKeep);
        synchronized (roadCache) {
            if (limit == 0) {
                roadCache.clear();
            } else {
                java.util.Iterator<Map.Entry<Long, Tile>> it = roadCache.entrySet().iterator();
                while (roadCache.size() > limit && it.hasNext()) { it.next(); it.remove(); }
            }
        }
    }
    private volatile int roadCacheHits, roadCacheMisses;

    private static final class InflateScratch {
        final Inflater inflater = new Inflater();
        byte[] buf = new byte[65536];
        int lastLen;

        byte[] inflate(byte[] packed) throws DataFormatException {
            inflater.reset();
            inflater.setInput(packed);
            int want = Math.max(8192, packed.length * 4);
            if (buf.length < want) {
                buf = new byte[want];
            }
            int n = 0;
            while (!inflater.finished()) {
                if (n == buf.length) {
                    byte[] bigger = new byte[buf.length * 2];
                    System.arraycopy(buf, 0, bigger, 0, n);
                    buf = bigger;
                }
                int got = inflater.inflate(buf, n, buf.length - n);
                if (got == 0 && (inflater.needsInput() || inflater.needsDictionary())) break;
                n += got;
            }
            lastLen = n;
            return buf;
        }

        void trimIfHuge() {
            if (buf.length > MAX_RETAINED_INFLATE_BUF) {
                buf = new byte[65536];
            }
        }
    }

    private static final ThreadLocal<InflateScratch> SCRATCH = new ThreadLocal<InflateScratch>() {
        @Override protected InflateScratch initialValue() {
            return new InflateScratch();
        }
    };

    static final class Tile {
        final int x, y;
        String[] names = new String[0];
        // 면: 종류, 고리 목록(각 고리 = x,y 번갈아)
        byte[] areaKind = new byte[0];
        int[][][] areaRings = new int[0][][];
        // 도로 조각
        int[] roadId = EMPTY_INT;
        byte[] roadClass = EMPTY_BYTE, roadFlags = EMPTY_BYTE;
        short[] roadName = new short[0];
        int[][] roadPts = new int[0][];
        // 회전 제한 (타일 v3+): fromRoadId -> (restX, restY) -> toRoadId
        int[] restFrom = EMPTY_INT, restTo = EMPTY_INT, restX = EMPTY_INT, restY = EMPTY_INT;
        byte[] restKind = EMPTY_BYTE;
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
            if ((version < 1 || version > 3) || bits != 31 || zoom < 10 || zoom > 18 || count <= 0 || count > 2000000) {
                throw new IOException("header");
            }
            byte[] m = new byte[metaLen];
            r.readFully(m);
            // 전국 색인 전체를 임시 복제하지 않고 항목 경계에 맞춰 최대 40 KiB씩 읽는다.
            final int entryBytes = 20, chunkEntries = 2048;
            final long fileSize = r.length(), dataStart = r.getFilePointer() + (long) count * entryBytes;
            if (fileSize < dataStart) throw new IOException("short index");
            Reader index = new Reader(new byte[Math.min(count, chunkEntries) * entryBytes]);
            int[] tx = new int[count], ty = new int[count], len = new int[count];
            long[] off = new long[count];
            for (int start = 0; start < count; start += chunkEntries) {
                int end = Math.min(start + chunkEntries, count);
                r.readFully(index.b, 0, (end - start) * entryBytes);
                index.p = 0;
                for (int i = start; i < end; i++) {
                    tx[i] = index.i32();
                    ty[i] = index.i32();
                    off[i] = ((long) index.i32() << 32) | (index.i32() & 0xffffffffL);
                    len[i] = index.i32();
                    if (len[i] <= 0 || off[i] < dataStart || off[i] > fileSize - len[i])
                        throw new IOException("incomplete map tile");
                }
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

    int roadCacheHits() { return roadCacheHits; }
    int roadCacheMisses() { return roadCacheMisses; }
    int roadCacheSize() { synchronized (roadCache) { return roadCache.size(); } }

    void close() {
        closed = true;
        synchronized (roadCache) {
            roadCache.clear();
        }
        synchronized (raf) {
            try { raf.close(); } catch (IOException ignored) { }
        }
    }

    boolean isClosed() { return closed; }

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

    /**
     * 1.0.115 (Phase 4): A* 경로 탐색(loadCorridor)·extendTiles 전용 도로 타일 캐시 조회.
     * 도로 데이터만 담아 메모리 부담을 최소화하면서 반복 재탐색 시 디스크 I/O·zlib 해제·raf 경합을 제거한다.
     */
    Tile loadRoads(int x, int y) {
        if (closed) return new Tile(x, y);
        int idx = find(x, y);
        if (idx < 0) return new Tile(x, y);
        long key = ((long) x << 32) | (y & 0xFFFFFFFFL);
        synchronized (roadCache) {
            Tile cached = roadCache.get(key);
            if (cached != null) {
                roadCacheHits++;
                return cached;
            }
        }
        roadCacheMisses++;
        Tile loaded = loadByIndex(idx, x, y, true);
        if (!closed) {
            synchronized (roadCache) {
                if (!closed) roadCache.put(key, loaded);
            }
        }
        return loaded;
    }

    /** 화면 밖의 경로 계산용 칸은 도로만 푼다. */
    Tile load(int x, int y, boolean roadsOnly) {
        if (roadsOnly) return loadRoads(x, y);
        if (closed) return new Tile(x, y);
        int idx = find(x, y);
        if (idx < 0) return new Tile(x, y);
        return loadByIndex(idx, x, y, false);
    }

    private Tile loadByIndex(int i, int x, int y, boolean roadsOnly) {
        Tile t = new Tile(x, y);
        if (closed) return t;
        byte[] packed = new byte[len[i]];
        try {
            synchronized (raf) {
                if (closed) return t;
                raf.seek(off[i]);
                raf.readFully(packed);
            }
            InflateScratch sc = SCRATCH.get();
            byte[] raw = sc.inflate(packed);
            decode(t, raw, sc.lastLen, x * (long) tileUnits, y * (long) tileUnits, roadsOnly);
            sc.trimIfHuge();
        } catch (IOException | DataFormatException | RuntimeException bad) {
            Log.w(TAG, "tile " + x + "," + y + " unreadable: " + bad);
            return new Tile(x, y);
        }
        return t;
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

    private static void decode(Tile t, byte[] data, int dataLen, long ox, long oy, boolean roadsOnly) {
        if (dataLen < 3) return;
        Reader r = new Reader(data);
        int tileVer = r.u8();
        if (tileVer < 1 || tileVer > 3) return;
        int roadsOffset = tileVer >= 2 ? r.i32() : -1;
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
        if (roadsOnly && roadsOffset > 0 && roadsOffset <= dataLen) {
            // 타일 v2 고속 경로: 면(areas) varint 스킵 없이 도로 섹션으로 바로 점프한다.
            r.p = roadsOffset;
        } else {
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
        if (tileVer >= 3) {
            int nRest = r.u16();
            if (nRest > 0) {
                t.restFrom = new int[nRest];
                t.restTo = new int[nRest];
                t.restKind = new byte[nRest];
                t.restX = new int[nRest];
                t.restY = new int[nRest];
                for (int i = 0; i < nRest; i++) {
                    t.restFrom[i] = r.i32();
                    t.restTo[i] = r.i32();
                    t.restKind[i] = (byte) r.u8();
                    t.restX[i] = (int) (ox + r.var());
                    t.restY[i] = (int) (oy + r.var());
                }
            }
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
            // 1.0.115: 라벨당 int[2] 배열 할당 제거(제로 할당 디코드)
            t.labelX[i] = (int) (ox + r.var());
            t.labelY[i] = (int) (oy + r.var());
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
