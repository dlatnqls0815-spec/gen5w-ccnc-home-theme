package io.github.k8home;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteException;
import android.util.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.TreeSet;

/**
 * 3층 안전망(선택 기능): 사용자 차량에 호환 외부 UFI_NETWORK.db + localroads 색인이 이미 설치되어 있을 때만
 * 자동으로 감지해 커넥티드 영구 링크 ID 배열을 실제 위도·경도 좌표열로 조립한다.
 *
 * - 배포본(APK/USB)에는 상용 DB나 색인 파일을 단 1바이트도 포함하지 않는다.
 * - 외부 파일이 없는 일반 차량에서는 즉시 null 을 반환하며 비용·오류·로그 스팸이 전혀 없다.
 */
final class ExternalUfiRoute {
    private static final String TAG = "K8ExtUfi";
    private static final int GRID = 8192;
    private static final double WORLD_Z14 = 16384.0 * GRID;
    private static final int MAX_POINTS = 50000;

    static final class Resolved {
        final List<double[][]> strips; // 각 점은 [lon, lat]
        final int matched, total, gaps;
        final double lengthMeters;
        final String source;

        Resolved(List<double[][]> strips, int matched, int total, int gaps, double lengthMeters) {
            this(strips, matched, total, gaps, lengthMeters, "ufi-ok");
        }

        Resolved(List<double[][]> strips, int matched, int total, int gaps, double lengthMeters, String source) {
            this.strips = strips;
            this.matched = matched;
            this.total = total;
            this.gaps = gaps;
            this.lengthMeters = lengthMeters;
            this.source = (source == null || source.isEmpty()) ? "ufi-ok" : source;
        }
    }

    static final class Storage {
        final File networkDir;
        final File indexDir;

        Storage(File networkDir, File indexDir) {
            this.networkDir = networkDir;
            this.indexDir = indexDir;
        }
    }

    private static volatile Storage cachedStorage;
    private static volatile long lastProbeAt;
    private static final long PROBE_CACHE_MS = 60_000L;

    private ExternalUfiRoute() {}

    /** 차량에 외부 UFI_NETWORK.db + localroads 색인이 둘 다 있으면 Storage 반환, 아니면 null. */
    static Storage detectStorage() {
        long now = System.currentTimeMillis();
        if (lastProbeAt != 0 && now - lastProbeAt < PROBE_CACHE_MS) {
            return cachedStorage;
        }
        lastProbeAt = now;
        Storage found = findStorage(new File[] {
            new File("/sdcard/K8Home/map2d/ufi"),
            new File("/storage/navi/org.gen5w.pleosmap")
        });
        cachedStorage = found;
        if (found != null) {
            Log.i(TAG, "external UFI storage detected");
        }
        return found;
    }

    /** 테스트용으로도 직접 호출 가능한 경로 탐지기. */
    static Storage findStorage(File[] roots) {
        if (roots == null) return null;
        File sharedIndex = new File("/sdcard/K8Home/map2d/ufi/localroads");
        for (File root : roots) {
            if (root == null || !root.isDirectory()) continue;
            Storage direct = checkCandidateDir(root, sharedIndex);
            if (direct != null) return direct;
            File[] subs = root.listFiles();
            if (subs == null) continue;
            for (File sub : subs) {
                if (!sub.isDirectory()) continue;
                Storage nested = checkCandidateDir(sub, sharedIndex);
                if (nested != null) return nested;
            }
        }
        return null;
    }

    private static Storage checkCandidateDir(File base, File fallbackIndex) {
        File net = new File(base, "NETWORK");
        if (!hasNetworkDb(net)) return null;
        File idx = new File(base, "localroads");
        if (!hasIndexBin(idx)) {
            if (hasIndexBin(fallbackIndex)) idx = fallbackIndex;
            else return null;
        }
        return new Storage(net, idx);
    }

    private static boolean hasNetworkDb(File netDir) {
        if (netDir == null || !netDir.isDirectory()) return false;
        File a = new File(netDir, "6_54_24/UFI_NETWORK.db");
        File b = new File(netDir, "6_54_25/UFI_NETWORK.db");
        return (a.isFile() && a.canRead()) || (b.isFile() && b.canRead());
    }

    private static boolean hasIndexBin(File idxDir) {
        if (idxDir == null || !idxDir.isDirectory()) return false;
        File[] bins = idxDir.listFiles();
        if (bins == null) return false;
        for (File f : bins) {
            if (f.isFile() && f.canRead() && f.getName().endsWith(".bin") && f.length() >= 4) return true;
        }
        return false;
    }

    /** 활성 커넥티드 후보를 외부 UFI DB로 조립(백그라운드 스레드 전용). DB 없거나 절반 미만 매칭 시 null. */
    static Resolved resolve(StockCenterRoute.Candidate cand) {
        if (cand == null || cand.ids == null || cand.ids.length < 1) return null;
        Storage st = detectStorage();
        if (st == null) return null;
        return resolveWithStorage(cand, st);
    }

    static Resolved resolveWithStorage(StockCenterRoute.Candidate cand, Storage st) {
        if (cand == null || cand.ids == null || cand.ids.length < 1 || st == null) return null;
        try {
            TreeSet<Integer> tiles = locateTiles(st.indexDir, cand.ids);
            if (tiles.isEmpty()) return null;
            Joiner joiner = new Joiner(cand.ids, 2);
            SQLiteDatabase db = null;
            String currentPath = "";
            try {
                for (int key : tiles) {
                    if (Thread.currentThread().isInterrupted()) return null;
                    int x = 54 * 256 + (key >>> 9);
                    int y = 24 * 256 + (key & 511);
                    File dbFile = new File(st.networkDir, "6_" + (x >> 8) + "_" + (y >> 8) + "/UFI_NETWORK.db");
                    if (!currentPath.equals(dbFile.getAbsolutePath())) {
                        if (db != null) { db.close(); db = null; }
                        if (!dbFile.isFile() || !dbFile.canRead()) { currentPath = ""; continue; }
                        currentPath = dbFile.getAbsolutePath();
                        db = SQLiteDatabase.openDatabase(currentPath, null,
                            SQLiteDatabase.OPEN_READONLY | SQLiteDatabase.NO_LOCALIZED_COLLATORS);
                    }
                    byte[] raw = readTile(db, x, y, 14, 1);
                    if (raw != null) scanTile(x, y, raw, joiner);
                }
            } finally {
                if (db != null) db.close();
            }
            Resolved r = assembleStrips(cand.ids, joiner);
            if (r == null || r.strips.isEmpty() || r.matched * 2 < r.total) return null;
            return r;
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** localroads/<block>.bin 에서 링크 ID들이 속한 z14 타일 키 집합을 찾는다. */
    static TreeSet<Integer> locateTiles(File indexDir, int[] wanted) throws IOException {
        int[] sorted = wanted.clone();
        Arrays.sort(sorted);
        byte[] buf = new byte[128 * 1024];
        int block = -1, n = 0;
        TreeSet<Integer> out = new TreeSet<Integer>();
        for (int id : sorted) {
            if (id <= 0) continue;
            if (block != (id >>> 14)) {
                block = id >>> 14;
                int size = 0;
                File bf = new File(indexDir, block + ".bin");
                if (bf.isFile() && bf.canRead()) {
                    InputStream in = new FileInputStream(bf);
                    try {
                        for (int read; size < buf.length && (read = in.read(buf, size, buf.length - size)) > 0; ) {
                            size += read;
                        }
                    } finally {
                        in.close();
                    }
                }
                if (size >= buf.length || (size & 3) != 0) size = 0;
                n = size / 4;
            }
            if (n == 0) continue;
            int lo = 0, hi = n, key = id & 16383;
            while (lo < hi) {
                int mid = (lo + hi) >>> 1;
                if ((planeVal(buf, n, mid) >>> 18) < key) lo = mid + 1;
                else hi = mid;
            }
            for (int i = lo; i < n; i++) {
                int v = planeVal(buf, n, i);
                if ((v >>> 18) != key) break;
                out.add(v & 262143);
                if (out.size() > 1536) throw new IOException("tile limit");
            }
        }
        return out;
    }

    private static int planeVal(byte[] b, int n, int i) {
        return (b[i] << 24) | ((b[n + i] & 255) << 16) | ((b[2 * n + i] & 255) << 8) | (b[3 * n + i] & 255);
    }

    private static byte[] readTile(SQLiteDatabase db, int x, int y, int z, int type) {
        if (db == null) return null;
        Cursor c = null;
        try {
            c = db.rawQuery("SELECT data FROM network WHERE z=? AND x=? AND y=? AND type=? LIMIT 1",
                new String[] { Integer.toString(z), Integer.toString(x), Integer.toString(y), Integer.toString(type) });
            if (c != null && c.moveToFirst()) return c.getBlob(0);
            return null;
        } catch (SQLiteException e) {
            return null;
        } finally {
            if (c != null) c.close();
        }
    }

    // ---- UFI z14 Protobuf 타일 스캐너 (순수 Java, PC JVM 테스트 가능) ----

    private static final class Wire {
        final byte[] b;
        int p, end, tag, start;
        Wire(byte[] b, int p, int end) { this.b = b; this.p = p; this.end = end; }
        Wire sub() { return new Wire(b, start, p); }
        int value() throws IOException {
            int val = 0;
            for (int shift = 0; shift <= 28; shift += 7) {
                if (p >= end) throw new IOException("short varint");
                int w = b[p++] & 255;
                if (shift == 28 && w > 15) throw new IOException("overflow");
                val |= (w & 127) << shift;
                if (w < 128) return val;
            }
            throw new IOException("large varint");
        }
        boolean next() throws IOException {
            if (p >= end) return false;
            tag = value();
            if ((tag >>> 3) == 0) throw new IOException("bad tag");
            int type = tag & 7;
            if (type == 0) {
                start = p;
                while (p < end && p - start < 10) if (b[p++] >= 0) return true;
                throw new IOException("bad varint");
            }
            int n = type == 2 ? value() : type == 5 ? 4 : type == 1 ? 8 : -1;
            if (n < 0 || n > end - p) throw new IOException("bad field");
            start = p;
            p += n;
            return true;
        }
    }

    static void scanTile(int x, int y, byte[] tile, Joiner sink) throws IOException {
        if (x < 0 || x >= 16384 || y < 0 || y >= 16384 || tile == null || tile.length > 4 * 1024 * 1024) return;
        visit(new Wire(tile, 0, tile.length), 0, x, y, sink);
    }

    private static void visit(Wire w, int depth, int x, int y, Joiner sink) throws IOException {
        int tag = (depth == 0 || depth == 4) ? 18 : 10;
        while (w.next()) {
            if (w.tag == tag) {
                if (depth < 4) visit(w.sub(), depth + 1, x, y, sink);
                else decodeRoad(w.sub(), x, y, sink);
            }
        }
    }

    private static void decodeRoad(Wire w, int x, int y, Joiner sink) throws IOException {
        ArrayList<int[]> segs = new ArrayList<int[]>();
        long[] line = new long[8];
        int n = 0;
        while (w.next()) {
            if (w.tag == 10) {
                if (segs.size() >= 16384) throw new IOException("seg cap");
                Wire info = w.sub();
                int[] vals = new int[5];
                boolean gotIds = false;
                while (info.next()) {
                    if (info.tag == 16) vals[4] = info.sub().value();
                    if (info.tag == 26) {
                        Wire packed = info.sub();
                        for (int i = 0; i < 4; i++) vals[i] = packed.value();
                        if (packed.p != packed.end || gotIds) throw new IOException("bad ids");
                        gotIds = true;
                    }
                }
                segs.add(vals);
            } else if (w.tag == 18) {
                Wire pair = w.sub();
                int dx = 0, dy = 0;
                while (pair.next()) {
                    if (pair.tag == 8) dx = pair.sub().value();
                    if (pair.tag == 16) dy = pair.sub().value();
                }
                if (dx < 0 || dy < 0 || dx > GRID || dy > GRID) throw new IOException("coord");
                long pos = ((long) (x * GRID + dx) << 32) | ((y + 1) * GRID - dy);
                if (n >= 16384) throw new IOException("vtx cap");
                if (n == line.length) line = Arrays.copyOf(line, n * 2);
                line[n++] = pos;
            }
        }
        for (int k = 0; k < segs.size(); k++) {
            int[] seg = segs.get(k);
            int begin = seg[4];
            int end = (k + 1 == segs.size()) ? n - 1 : segs.get(k + 1)[4];
            if (begin < 0 || end >= n || begin >= end) throw new IOException("split");
            long[] piece = new long[end - begin + 1];
            int used = 0;
            for (int i = begin; i <= end; i++) {
                if (used == 0 || piece[used - 1] != line[i]) piece[used++] = line[i];
            }
            if (used >= 2) sink.segment(Arrays.copyOf(seg, 4), Arrays.copyOf(piece, used));
        }
    }

    static final class Joiner {
        private final int slot;
        private final HashMap<Integer, ArrayList<long[]>> parts = new HashMap<Integer, ArrayList<long[]>>();
        private int total;

        Joiner(int[] wanted, int slot) {
            this.slot = slot;
            for (int id : wanted) {
                if (id > 0 && !parts.containsKey(id)) parts.put(id, new ArrayList<long[]>());
            }
        }

        void segment(int[] ids, long[] line) throws IOException {
            if (ids.length != 4 || line.length < 2) return;
            if (ids[slot] == ids[slot + 1]) return;
            for (int dir = 0; dir < 2; dir++) {
                ArrayList<long[]> list = parts.get(ids[slot + dir]);
                if (list == null) continue;
                long[] part = line.clone();
                if (dir == 1) {
                    for (int i = 0, j = part.length - 1; i < j; i++, j--) {
                        long t = part[i]; part[i] = part[j]; part[j] = t;
                    }
                }
                boolean seen = false;
                for (long[] ex : list) {
                    if (Arrays.equals(part, ex)) { seen = true; break; }
                }
                if (seen) continue;
                if (list.size() >= 512 || part.length > MAX_POINTS * 3 - total) throw new IOException("geom cap");
                list.add(part);
                total += part.length;
            }
        }

        long[] resolveOne(int id) throws IOException {
            List<long[]> pieces = parts.get(id);
            if (pieces == null || pieces.isEmpty()) return null;
            HashMap<Long, long[]> start = new HashMap<Long, long[]>();
            HashSet<Long> ends = new HashSet<Long>();
            for (long[] part : pieces) {
                if (start.put(part[0], part) != null || !ends.add(part[part.length - 1])) return null;
            }
            Long head = null;
            for (Long key : start.keySet()) {
                if (!ends.contains(key)) {
                    if (head != null) return null;
                    head = key;
                }
            }
            if (head == null) return null;
            long[] out = new long[64];
            int n = 0;
            long[] piece;
            while ((piece = start.remove(head)) != null) {
                int from = n == 0 ? 0 : 1;
                int need = n + piece.length - from;
                if (need > MAX_POINTS) throw new IOException("route cap");
                if (need > out.length) out = Arrays.copyOf(out, Math.min(MAX_POINTS, Math.max(need, out.length * 2)));
                System.arraycopy(piece, from, out, n, piece.length - from);
                n = need;
                head = out[n - 1];
            }
            if (!start.isEmpty()) return null;
            return Arrays.copyOf(out, n);
        }
    }

    static Resolved assembleStrips(int[] ids, Joiner joiner) throws IOException {
        List<double[][]> strips = new ArrayList<double[][]>();
        int matched = 0, gaps = 0, totalVtx = 0;
        double lengthM = 0.0;
        long[] buf = new long[512];
        int n = 0;

        for (int id : ids) {
            long[] pts = joiner.resolveOne(id);
            if (pts == null || (n > 0 && buf[n - 1] != pts[0])) {
                if (pts != null && n > 0) gaps++;
                if (n >= 2) {
                    double[][] xy = toLonLat(buf, n);
                    lengthM += measureMeters(xy);
                    strips.add(xy);
                    totalVtx += xy.length;
                }
                n = 0;
                if (pts == null) continue;
            }
            int skip = n == 0 ? 0 : 1;
            int need = n + pts.length - skip;
            if (need + totalVtx > MAX_POINTS || strips.size() >= 256) throw new IOException("line limit");
            if (need > buf.length) buf = Arrays.copyOf(buf, Math.max(need, buf.length * 2));
            System.arraycopy(pts, skip, buf, n, pts.length - skip);
            n = need;
            matched++;
        }
        if (n >= 2) {
            double[][] xy = toLonLat(buf, n);
            lengthM += measureMeters(xy);
            strips.add(xy);
        }
        return new Resolved(strips, matched, ids.length, gaps, lengthM);
    }

    private static double[][] toLonLat(long[] path, int n) {
        double[][] out = new double[n][2];
        for (int i = 0; i < n; i++) {
            double x = (path[i] >>> 32) / WORLD_Z14;
            double y = (path[i] & 0xffffffffL) / WORLD_Z14;
            out[i][0] = x * 360.0 - 180.0;
            out[i][1] = Math.toDegrees(Math.atan(Math.sinh(Math.PI * (1.0 - 2.0 * y))));
        }
        return out;
    }

    private static double measureMeters(double[][] xy) {
        double s = 0.0;
        for (int i = 1; i < xy.length; i++) {
            s += StockCenterRoute.haversineMeters(xy[i - 1][1], xy[i - 1][0], xy[i][1], xy[i][0]);
        }
        return s;
    }
}
