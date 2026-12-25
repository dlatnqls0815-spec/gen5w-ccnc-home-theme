package io.github.k8home;

import android.util.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 1.0.162 순정 경로선 직접 해석기:
 * 차량에 이미 설치된 순정 내비 ADAS 지도 파일(VIT_KOR_ADAS.hafaip)을 읽기 전용 RandomAccessFile 로
 * 필요한 경로 코리더 파셀만 직접 조회해 MGR07 v12 영구 도로 링크 ID 배열을 실제 순정 위도·경도 좌표열로 조립한다.
 *
 * - APK/USB 배포본에 상용 지도 데이터를 단 1바이트도 포함하지 않는다.
 * - 전체 244MB 파일을 메모리에 올리지 않고 출발~도착 경로 파셀(~0.5~2MB)만 seek 조회한다(저메모리 KitKat 대응).
 * - 파일이 없거나 읽을 수 없는 환경에서는 즉시 null 을 반환해 기존 폴백 경로(UFI/학습/OSM A*)로 이어진다.
 */
final class StockAdasRoute {
    private static final String TAG = "K8AdasRoute";
    private static final String MAP_INDEX_CFG = "/oem_data/map_index.cfg";
    private static final String REL_ADAS = "DATA/NATION/KOR/VIT_KOR_ADAS.hafaip";
    private static final long PROBE_CACHE_MS = 60_000L;

    private static final int L0_OFFSET = 0x100;
    private static final int GRID_N = 32;
    private static final int GRID_CELLS = GRID_N * GRID_N; // 1024
    private static final int MAX_PARCELS = 256;
    private static final long MAX_READ_BYTES = 24L * 1024L * 1024L;
    private static final int MAX_PARCEL_BYTES = 4 * 1024 * 1024;
    private static final int MAX_POINTS = 50000;
    private static final double MIN_MATCH_RATIO = 0.5;

    private static volatile File cachedFile;
    private static volatile long lastProbeAt;

    private StockAdasRoute() {}

    /** 활성 순정 내비 파티션의 VIT_KOR_ADAS.hafaip 파일을 탐지한다(60초 캐시). */
    static File detectFile() {
        long now = System.currentTimeMillis();
        if (lastProbeAt != 0 && now - lastProbeAt < PROBE_CACHE_MS) {
            return cachedFile;
        }
        lastProbeAt = now;
        boolean preferNavi2 = prefersNavi2();
        File[] candidates = preferNavi2
            ? new File[] {
                new File("/storage/navi/navi2/" + REL_ADAS),
                new File("/storage/navi/navi/" + REL_ADAS),
                new File("/sdcard/K8Home/map2d/VIT_KOR_ADAS.hafaip")
            }
            : new File[] {
                new File("/storage/navi/navi/" + REL_ADAS),
                new File("/storage/navi/navi2/" + REL_ADAS),
                new File("/sdcard/K8Home/map2d/VIT_KOR_ADAS.hafaip")
            };
        File found = null;
        for (File f : candidates) {
            if (f != null && f.isFile() && f.canRead() && f.length() >= 0x1100L) {
                found = f;
                break;
            }
        }
        cachedFile = found;
        if (found != null) {
            Log.i(TAG, "stock ADAS map detected (" + (found.length() / (1024 * 1024)) + "MB)");
        }
        return found;
    }

    private static boolean prefersNavi2() {
        File cfg = new File(MAP_INDEX_CFG);
        if (!cfg.isFile() || !cfg.canRead() || cfg.length() > 4096) return false;
        FileInputStream in = null;
        try {
            in = new FileInputStream(cfg);
            byte[] buf = new byte[(int) Math.min(256, cfg.length())];
            int n = in.read(buf);
            if (n <= 0) return false;
            String s = new String(buf, 0, n, "US-ASCII");
            return s.contains("navi2");
        } catch (Throwable ignored) {
            return false;
        } finally {
            if (in != null) {
                try { in.close(); } catch (IOException ignored) {}
            }
        }
    }

    /** 차량 내 순정 VIT_KOR_ADAS.hafaip 로 커넥티드 후보 경로를 직접 조립한다(백그라운드 스레드 전용). */
    static ExternalUfiRoute.Resolved resolve(StockCenterRoute.Candidate cand) {
        if (cand == null || cand.ids == null || cand.ids.length < 2) return null;
        File f = detectFile();
        if (f == null) return null;
        return resolveWithFile(cand, f);
    }

    /** PC JVM 단위·회귀 테스트에서도 직접 호출 가능한 순수 파일 기반 해석 진입점. */
    static ExternalUfiRoute.Resolved resolveWithFile(StockCenterRoute.Candidate cand, File adasFile) {
        if (cand == null || cand.ids == null || cand.ids.length < 2 || adasFile == null) return null;
        if (!adasFile.isFile() || !adasFile.canRead()) return null;
        RandomAccessFile raf = null;
        try {
            raf = new RandomAccessFile(adasFile, "r");
            long fileLen = raf.length();
            if (fileLen < L0_OFFSET + GRID_CELLS * 4L) return null;

            byte[] hdr = new byte[0xB0];
            raf.seek(0L);
            raf.readFully(hdr);
            if (!hasFormatMagic(hdr)) return null;

            long minLon = u32LE(hdr, 0x94);
            long minLat = u32LE(hdr, 0x98);
            long maxLon = u32LE(hdr, 0x9C);
            long maxLat = u32LE(hdr, 0xA0);
            int g0x = u16LE(hdr, 0xA4);
            int g0y = u16LE(hdr, 0xA6);
            int g1x = u16LE(hdr, 0xA8);
            int g1y = u16LE(hdr, 0xAA);
            if (g0x != GRID_N || g0y != GRID_N || g1x != GRID_N || g1y != GRID_N) return null;
            if (maxLon <= minLon || maxLat <= minLat) return null;
            long spanLon = maxLon - minLon;
            long spanLat = maxLat - minLat;
            int totalCellsX = g0x * g1x;
            int totalCellsY = g0y * g1y;
            if (spanLon % totalCellsX != 0 || spanLat % totalCellsY != 0) return null;
            long c1Lon = spanLon / totalCellsX;
            long c1Lat = spanLat / totalCellsY;

            byte[] l0Bytes = new byte[GRID_CELLS * 4];
            raf.seek(L0_OFFSET);
            raf.readFully(l0Bytes);

            Set<Integer> wanted = new HashSet<Integer>(cand.ids.length * 2);
            for (int id : cand.ids) {
                if (id > 0) wanted.add(id);
            }
            if (wanted.isEmpty()) return null;

            int gx0 = coordToGrid(cand.fromLon, minLon, c1Lon);
            int gy0 = coordToGrid(cand.fromLat, minLat, c1Lat);
            int gx1 = coordToGrid(cand.toLon, minLon, c1Lon);
            int gy1 = coordToGrid(cand.toLat, minLat, c1Lat);

            Map<Integer, byte[]> l1Cache = new HashMap<Integer, byte[]>();
            Map<Integer, List<double[][]>> fragsByLink = new HashMap<Integer, List<double[][]>>();
            Set<Integer> visited = new HashSet<Integer>();
            Set<Integer> matchedParcels = new HashSet<Integer>();
            byte[][] scratchBuf = new byte[][] { new byte[128 * 1024] };
            long[] bytesRead = new long[] { 0L };

            // 1단계: 출발~도착 코리더 파셀 시드 결정
            int loX = Math.max(0, Math.min(gx0, gx1) - 1);
            int hiX = Math.min(totalCellsX - 1, Math.max(gx0, gx1) + 1);
            int loY = Math.max(0, Math.min(gy0, gy1) - 1);
            int hiY = Math.min(totalCellsY - 1, Math.max(gy0, gy1) + 1);
            int boxArea = (hiX - loX + 1) * (hiY - loY + 1);

            if (boxArea <= 49) {
                for (int gy = loY; gy <= hiY; gy++) {
                    for (int gx = loX; gx <= hiX; gx++) {
                        if (Thread.currentThread().isInterrupted()) return null;
                        scanCell(raf, fileLen, l0Bytes, l1Cache, gx, gy, wanted,
                            fragsByLink, visited, matchedParcels, scratchBuf, bytesRead);
                    }
                }
            } else {
                // 장거리 경로: 출발/도착 주변 3x3 + 직선 코리더(폭 +-1 파셀) 시드
                int steps = Math.max(Math.abs(gx1 - gx0), Math.abs(gy1 - gy0));
                int nStep = Math.max(1, steps);
                for (int s = 0; s <= nStep && visited.size() < MAX_PARCELS && bytesRead[0] < MAX_READ_BYTES; s++) {
                    int cx = gx0 + (gx1 - gx0) * s / nStep;
                    int cy = gy0 + (gy1 - gy0) * s / nStep;
                    for (int dy = -1; dy <= 1; dy++) {
                        for (int dx = -1; dx <= 1; dx++) {
                            if (Thread.currentThread().isInterrupted()) return null;
                            if (visited.size() >= MAX_PARCELS || bytesRead[0] >= MAX_READ_BYTES) break;
                            scanCell(raf, fileLen, l0Bytes, l1Cache, cx + dx, cy + dy, wanted,
                                fragsByLink, visited, matchedParcels, scratchBuf, bytesRead);
                        }
                    }
                }
            }

            // 2단계: 미매칭 링크가 남았으면 매칭 파셀 인접 1링씩 최대 3회 확장(우회 고속도로/국도 대응)
            for (int ring = 0; ring < 3; ring++) {
                if (fragsByLink.size() >= wanted.size()) break;
                if (visited.size() >= MAX_PARCELS || bytesRead[0] >= MAX_READ_BYTES) break;
                List<Integer> frontier = new ArrayList<Integer>();
                for (Integer pKey : matchedParcels) {
                    int px = pKey >>> 16;
                    int py = pKey & 0xFFFF;
                    for (int dy = -1; dy <= 1; dy++) {
                        for (int dx = -1; dx <= 1; dx++) {
                            int nx = px + dx, ny = py + dy;
                            if (nx < 0 || ny < 0 || nx >= totalCellsX || ny >= totalCellsY) continue;
                            int nKey = (nx << 16) | ny;
                            if (!visited.contains(nKey)) frontier.add(nKey);
                        }
                    }
                }
                if (frontier.isEmpty()) break;
                int beforeLinks = fragsByLink.size();
                for (int i = 0; i < frontier.size(); i++) {
                    if (Thread.currentThread().isInterrupted()) return null;
                    if (visited.size() >= MAX_PARCELS || bytesRead[0] >= MAX_READ_BYTES) break;
                    int fk = frontier.get(i);
                    scanCell(raf, fileLen, l0Bytes, l1Cache, fk >>> 16, fk & 0xFFFF, wanted,
                        fragsByLink, visited, matchedParcels, scratchBuf, bytesRead);
                }
                if (fragsByLink.size() == beforeLinks) break;
            }

            if (fragsByLink.isEmpty()) return null;

            // 3단계: 파셀 경계 분할 링크 조각 이어붙이기 + 2-상태 Viterbi 주행 방향 정렬
            Map<Integer, double[][]> mergedByLink = new HashMap<Integer, double[][]>(fragsByLink.size() * 2);
            for (Map.Entry<Integer, List<double[][]>> e : fragsByLink.entrySet()) {
                double[][] poly = chainFragments(e.getValue());
                if (poly != null && poly.length >= 2) {
                    mergedByLink.put(e.getKey(), poly);
                }
            }
            return assembleStrips(cand, mergedByLink);
        } catch (Throwable ignored) {
            return null;
        } finally {
            if (raf != null) {
                try { raf.close(); } catch (IOException ignored) {}
            }
        }
    }

    private static boolean hasFormatMagic(byte[] hdr) {
        final String magic = "FORMAT_VERSION_";
        if (hdr.length < magic.length()) return false;
        for (int i = 0; i < magic.length(); i++) {
            if ((hdr[i] & 0xFF) != magic.charAt(i)) return false;
        }
        return true;
    }

    private static int coordToGrid(double deg, long minU, long cellU) {
        long u = Math.round(deg * 360000.0);
        if (u < minU) return 0;
        long g = (u - minU) / cellU;
        if (g >= GRID_CELLS) return GRID_CELLS - 1;
        return (int) g;
    }

    private static void scanCell(RandomAccessFile raf, long fileLen, byte[] l0Bytes,
            Map<Integer, byte[]> l1Cache, int gx, int gy, Set<Integer> wanted,
            Map<Integer, List<double[][]>> fragsByLink, Set<Integer> visited,
            Set<Integer> matchedParcels, byte[][] scratchBuf, long[] bytesRead) throws IOException {
        if (gx < 0 || gy < 0 || gx >= GRID_CELLS || gy >= GRID_CELLS) return;
        int cellKey = (gx << 16) | gy;
        if (!visited.add(cellKey)) return;

        int x0 = gx / GRID_N, x1 = gx % GRID_N;
        int y0 = gy / GRID_N, y1 = gy % GRID_N;
        int l0Idx = y0 * GRID_N + x0;
        long l0OffW = u32LE(l0Bytes, l0Idx * 4);
        if (l0OffW == 0xFFFFFFFFL) return;

        byte[] l1Buf = l1Cache.get(l0Idx);
        if (l1Buf == null) {
            long l1Off = l0OffW * 4L;
            if (l1Off < 0 || l1Off + GRID_CELLS * 8L > fileLen) return;
            l1Buf = new byte[GRID_CELLS * 8];
            raf.seek(l1Off);
            raf.readFully(l1Buf);
            l1Cache.put(l0Idx, l1Buf);
        }

        int l1Idx = y1 * GRID_N + x1;
        long poffW = u32LE(l1Buf, l1Idx * 8);
        long pszW = u32LE(l1Buf, l1Idx * 8 + 4);
        if (poffW == 0xFFFFFFFFL || pszW == 0L) return;

        long boff = poffW * 4L;
        long bszL = pszW * 2L;
        if (boff < 0 || bszL < 18L || bszL > MAX_PARCEL_BYTES || boff + bszL > fileLen) return;
        int bsz = (int) bszL;

        if (scratchBuf[0].length < bsz) {
            scratchBuf[0] = new byte[bsz];
        }
        byte[] buf = scratchBuf[0];
        raf.seek(boff);
        raf.readFully(buf, 0, bsz);
        bytesRead[0] += bsz;

        int h0 = (int) u32LE(buf, 0);
        long olon = u32LE(buf, 4);
        long olat = u32LE(buf, 8);
        int h3 = u16LE(buf, 12);
        int h4 = u16LE(buf, 14);
        int nLinks = h0 >>> 14;
        if (nLinks <= 0 || h4 < 18 || h4 >= bsz) return;

        int stride = (h3 == 23) ? 28 : 26;
        if ((long) h4 + (long) nLinks * stride > bsz) return;

        // 첫 링크 shape_word_off 자가 검증 (26B=nLinks*13, 28B=nLinks*14)
        long a0 = u32LE(buf, h4 + 10);
        if (a0 == (long) nLinks * 13L) {
            stride = 26;
        } else if (a0 == (long) nLinks * 14L) {
            stride = 28;
        } else {
            return;
        }
        if ((long) h4 + (long) nLinks * stride > bsz) return;

        long bStartWord = -1L;
        boolean foundAny = false;
        for (int i = 0; i < nLinks; i++) {
            int ro = h4 + i * stride;
            int lid = (int) u32LE(buf, ro);
            if (!wanted.contains(lid)) continue;

            long aCur = u32LE(buf, ro + 10);
            long aNxt;
            if (i + 1 < nLinks) {
                aNxt = u32LE(buf, ro + stride + 10);
            } else {
                if (bStartWord < 0L) {
                    bStartWord = (bsz - h4) / 2L;
                    for (int j = 0; j < nLinks; j++) {
                        long bj = u32LE(buf, h4 + j * stride + 14);
                        if (bj != 0xFFFFFFFFL && bj >= aCur) {
                            bStartWord = bj;
                            break;
                        }
                    }
                }
                aNxt = bStartWord;
            }
            if (aNxt <= aCur) continue;
            long ptBaseL = h4 + aCur * 2L;
            long remBytesL = (aNxt - aCur) * 2L;
            if (ptBaseL < 0 || remBytesL < 20L || ptBaseL + remBytesL > bsz) continue;

            int nPts = (int) (remBytesL / 10L);
            if (nPts < 2 || nPts > 4096) continue;
            int ptBase = (int) ptBaseL;
            double[][] pts = new double[nPts][2];
            for (int k = 0; k < nPts; k++) {
                int po = ptBase + k * 10;
                short dx = (short) u16LE(buf, po);
                short dy = (short) u16LE(buf, po + 2);
                pts[k][0] = (olon + dx) / 360000.0;
                pts[k][1] = (olat + dy) / 360000.0;
            }
            List<double[][]> list = fragsByLink.get(lid);
            if (list == null) {
                list = new ArrayList<double[][]>(2);
                fragsByLink.put(lid, list);
            }
            list.add(pts);
            foundAny = true;
        }
        if (foundAny) {
            matchedParcels.add(cellKey);
        }
    }

    /** 같은 link_id 의 다중 파셀 분할 조각을 끝점 거리 기준으로 하나의 연속 폴리라인으로 병합한다. */
    private static double[][] chainFragments(List<double[][]> rawFrags) {
        if (rawFrags == null || rawFrags.isEmpty()) return null;
        if (rawFrags.size() == 1) return rawFrags.get(0);

        List<double[][]> uniq = new ArrayList<double[][]>(rawFrags.size());
        for (int i = 0; i < rawFrags.size(); i++) {
            double[][] f = rawFrags.get(i);
            if (f == null || f.length < 2) continue;
            boolean dup = false;
            for (int j = 0; j < uniq.size(); j++) {
                if (sameEndpoints(f, uniq.get(j))) { dup = true; break; }
            }
            if (!dup) uniq.add(f);
        }
        if (uniq.isEmpty()) return null;
        while (uniq.size() > 1) {
            double bestD = Double.MAX_VALUE;
            int bi = 0, bj = 1, bMode = 0;
            for (int i = 0; i < uniq.size(); i++) {
                double[][] a = uniq.get(i);
                for (int j = i + 1; j < uniq.size(); j++) {
                    double[][] b = uniq.get(j);
                    double d0 = distM(a[a.length - 1], b[0]);
                    double d1 = distM(a[a.length - 1], b[b.length - 1]);
                    double d2 = distM(a[0], b[b.length - 1]);
                    double d3 = distM(a[0], b[0]);
                    double d = d0; int mode = 0;
                    if (d1 < d) { d = d1; mode = 1; }
                    if (d2 < d) { d = d2; mode = 2; }
                    if (d3 < d) { d = d3; mode = 3; }
                    if (d < bestD) { bestD = d; bi = i; bj = j; bMode = mode; }
                }
            }
            double[][] a = uniq.get(bi);
            double[][] b = uniq.get(bj);
            boolean dedupJoin = bestD < 1.0;
            double[][] merged;
            if (bMode == 0) {
                merged = concat(a, b, dedupJoin);
            } else if (bMode == 1) {
                merged = concat(a, reverse(b), dedupJoin);
            } else if (bMode == 2) {
                merged = concat(b, a, dedupJoin);
            } else {
                merged = concat(reverse(a), b, dedupJoin);
            }
            uniq.set(bi, merged);
            uniq.remove(bj);
        }
        return uniq.get(0);
    }

    private static boolean sameEndpoints(double[][] a, double[][] b) {
        if (a.length != b.length) return false;
        double dFwd = distM(a[0], b[0]) + distM(a[a.length - 1], b[b.length - 1]);
        double dRev = distM(a[0], b[b.length - 1]) + distM(a[a.length - 1], b[0]);
        return Math.min(dFwd, dRev) < 0.5;
    }

    private static double[][] reverse(double[][] pts) {
        double[][] out = new double[pts.length][2];
        for (int i = 0; i < pts.length; i++) {
            out[i] = pts[pts.length - 1 - i];
        }
        return out;
    }

    private static double[][] concat(double[][] a, double[][] b, boolean skipFirstB) {
        int skip = (skipFirstB && b.length > 1) ? 1 : 0;
        int n = Math.min(MAX_POINTS, a.length + b.length - skip);
        double[][] out = new double[n][2];
        int copyA = Math.min(a.length, n);
        System.arraycopy(a, 0, out, 0, copyA);
        int rem = n - copyA;
        if (rem > 0) {
            System.arraycopy(b, skip, out, copyA, rem);
        }
        return out;
    }

    /** 연속 매칭 링크 구간별 2-상태 Viterbi 방향 정렬 후 ExternalUfiRoute.Resolved 로 조립한다. */
    private static ExternalUfiRoute.Resolved assembleStrips(
            StockCenterRoute.Candidate cand, Map<Integer, double[][]> byLink) {
        int[] ids = cand.ids;
        int matched = 0;
        for (int id : ids) {
            if (byLink.containsKey(id)) matched++;
        }
        if (matched < 2 || matched < Math.ceil(ids.length * MIN_MATCH_RATIO)) return null;

        List<List<double[][]>> runs = new ArrayList<List<double[][]>>();
        List<double[][]> cur = null;
        for (int id : ids) {
            double[][] poly = byLink.get(id);
            if (poly != null) {
                if (cur == null) {
                    cur = new ArrayList<double[][]>();
                    runs.add(cur);
                }
                cur.add(poly);
            } else {
                cur = null;
            }
        }
        if (runs.isEmpty()) return null;

        List<double[][]> strips = new ArrayList<double[][]>(runs.size());
        int totalVtx = 0;
        double totalLenM = 0.0;
        int gaps = Math.max(0, runs.size() - 1);

        for (int r = 0; r < runs.size(); r++) {
            List<double[][]> run = runs.get(r);
            int m = run.size();
            int[] orient = new int[m]; // 0=fwd, 1=rev
            if (m == 1) {
                double[][] p = run.get(0);
                double dFwd = StockCenterRoute.haversineMeters(cand.fromLat, cand.fromLon, p[0][1], p[0][0])
                    + StockCenterRoute.haversineMeters(cand.toLat, cand.toLon, p[p.length - 1][1], p[p.length - 1][0]);
                double dRev = StockCenterRoute.haversineMeters(cand.fromLat, cand.fromLon, p[p.length - 1][1], p[p.length - 1][0])
                    + StockCenterRoute.haversineMeters(cand.toLat, cand.toLon, p[0][1], p[0][0]);
                orient[0] = (dFwd <= dRev) ? 0 : 1;
            } else {
                double[][] dp = new double[m][2];
                int[][] prev = new int[m][2];
                for (int i = 1; i < m; i++) {
                    double[][] pp = run.get(i - 1);
                    double[][] pc = run.get(i);
                    for (int stC = 0; stC < 2; stC++) {
                        double[] cStart = (stC == 0) ? pc[0] : pc[pc.length - 1];
                        double bestCost = Double.MAX_VALUE;
                        int bestP = 0;
                        for (int stP = 0; stP < 2; stP++) {
                            double[] pEnd = (stP == 0) ? pp[pp.length - 1] : pp[0];
                            double cost = dp[i - 1][stP] + distM(pEnd, cStart);
                            if (cost < bestCost) {
                                bestCost = cost;
                                bestP = stP;
                            }
                        }
                        dp[i][stC] = bestCost;
                        prev[i][stC] = bestP;
                    }
                }
                orient[m - 1] = (dp[m - 1][0] <= dp[m - 1][1]) ? 0 : 1;
                for (int i = m - 1; i > 0; i--) {
                    orient[i - 1] = prev[i][orient[i]];
                }
            }

            List<double[]> acc = new ArrayList<double[]>(m * 4);
            for (int i = 0; i < m; i++) {
                double[][] pts = (orient[i] == 0) ? run.get(i) : reverse(run.get(i));
                int startK = 0;
                if (!acc.isEmpty()) {
                    double g = distM(acc.get(acc.size() - 1), pts[0]);
                    if (g < 1.0 && pts.length > 1) startK = 1;
                    else if (g > 35.0) gaps++;
                }
                for (int k = startK; k < pts.length; k++) {
                    if (totalVtx + acc.size() >= MAX_POINTS) break;
                    acc.add(pts[k]);
                }
            }
            if (acc.size() >= 2) {
                double[][] xy = acc.toArray(new double[acc.size()][]);
                for (int k = 1; k < xy.length; k++) {
                    totalLenM += distM(xy[k - 1], xy[k]);
                }
                strips.add(xy);
                totalVtx += xy.length;
            }
        }
        if (strips.isEmpty()) return null;
        return new ExternalUfiRoute.Resolved(strips, matched, ids.length, gaps, totalLenM, "adas-ok");
    }

    private static double distM(double[] a, double[] b) {
        return StockCenterRoute.haversineMeters(a[1], a[0], b[1], b[0]);
    }

    private static int u16LE(byte[] b, int o) {
        return (b[o] & 0xFF) | ((b[o + 1] & 0xFF) << 8);
    }

    private static long u32LE(byte[] b, int o) {
        return ((long) (b[o] & 0xFF))
            | (((long) (b[o + 1] & 0xFF)) << 8)
            | (((long) (b[o + 2] & 0xFF)) << 16)
            | (((long) (b[o + 3] & 0xFF)) << 24);
    }
}
