package io.github.k8home;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 1.0.56 홈 2D 지도 경로선 어림잡기. 순정 내비는 경로 좌표를 밖으로 주지 않는다(docs/홈지도-2D-연구.md).
 * 대신 순정 남은 회전 목록(1.0.57: 최대 5개, 종류·m·회전 뒤 도로 이름)을 받아, 지도 자료의 도로 연결을 따라 차 앞에서부터 걸어가며
 * 그 거리 근처 갈림길 중 같은 방향으로 꺾은 길을 고른다. 확실하지 않으면(맞는 갈림길 없음) 그 자리에서 선을 끊는다.
 * PC 정확도 시험: tools/map2d_route_sim/run.py(옛 방식과 비교).
 * 좌표는 Map2dData 단위(세계 2^31 메르카토르 정수). UI 스레드에서 부른다(가벼움: 교차로 수백 개 이하).
 * 1.0.58: build 끝에 freeze()로 박싱 없는 배열·점 색인을 만들고, trace 는 그래프별 작업 공간(Work)을 다시 써서
 * 돌려줄 Result 말고는 객체를 만들지 않는다.
 */
final class Map2dRoute {
    /** 연결 그래프: 같은 좌표(=OSM 같은 점)를 공유하는 도로 조각끼리 이어진다. */
    static final class Graph {
        final List<int[]> pts = new ArrayList<int[]>();
        final List<Integer> id = new ArrayList<Integer>();
        final List<Integer> cls = new ArrayList<Integer>();
        final List<Integer> flags = new ArrayList<Integer>();
        final List<Boolean> oneway = new ArrayList<Boolean>();
        final List<String> name = new ArrayList<String>();
        // 1.0.115: HashMap<Long, int[]> 박싱을 제거하고 빌드 단계부터 원시 개방 주소 테이블(nodeKey/nodeVal)에 직접 적재한다.
        boolean frozen;
        int[][] P;
        int[] ID, CLS, FL;
        boolean[] OW, NMROAD;
        String[] NM, NMN;
        /** 조각별 경계 상자(단위 좌표): 시작 도로 찾기에서 먼 조각을 통째로 건너뛴다. */
        int[] minX, minY, maxX, maxY;
        private long[] nodeKey = new long[1024];
        private int[][] nodeVal = new int[1024][];
        private int nodeMask = 1023;
        private int nodeSize = 0;
        // v3 회전 제한 인덱스: fromRoadId 기준 개방 주소 해시 테이블 → 연결 리스트(제한 없으면 할당 0)
        private int[] rFrom, rTo, rNext;
        private long[] rVia;
        private byte[] rKind;
        private int rCount;
        private int[] rTabKey, rTabHead;
        private int rTabMask, rTabSize;
        /** 1.0.156: 읽어 둔 칸(tx, ty 번갈아)과 칸 크기. 이 밖은 '길이 없음'이 아니라 '아직 모름'이다. */
        int[] tileXY;
        int tileUnits;

        boolean outside(double x, double y) {
            if (tileXY == null || tileUnits <= 0) return false;
            int tx = (int) (x / tileUnits), ty = (int) (y / tileUnits);
            for (int i = 0; i < tileXY.length; i += 2) if (tileXY[i] == tx && tileXY[i + 1] == ty) return false;
            return true;
        }

        /** trace 작업 공간(같은 그래프는 한 번에 한 스레드만 쓰게 synchronized). */
        final Work work = new Work();

        boolean isEmpty() {
            return frozen ? (P == null || P.length == 0) : pts.isEmpty();
        }

        void freeze() {
            int n = pts.size();
            P = new int[n][];
            ID = new int[n];
            CLS = new int[n];
            FL = new int[n];
            OW = new boolean[n];
            NMROAD = new boolean[n];
            NM = new String[n];
            NMN = new String[n];
            minX = new int[n];
            minY = new int[n];
            maxX = new int[n];
            maxY = new int[n];
            for (int c = 0; c < n; c++) {
                int[] p = pts.get(c);
                P[c] = p;
                ID[c] = id.get(c);
                CLS[c] = cls.get(c);
                FL[c] = flags.get(c);
                OW[c] = oneway.get(c);
                NM[c] = name.get(c);
                NMN[c] = norm(NM[c]);
                NMROAD[c] = isRoadNameNorm(NMN[c]);
                int x0 = Integer.MAX_VALUE, y0 = Integer.MAX_VALUE, x1 = Integer.MIN_VALUE, y1 = Integer.MIN_VALUE;
                for (int i = 0; i + 1 < p.length; i += 2) {
                    if (p[i] < x0) x0 = p[i];
                    if (p[i] > x1) x1 = p[i];
                    if (p[i + 1] < y0) y0 = p[i + 1];
                    if (p[i + 1] > y1) y1 = p[i + 1];
                }
                minX[c] = x0; minY[c] = y0; maxX[c] = x1; maxY[c] = y1;
            }
            frozen = true;
        }

        /** 앱 캐시(Map2dView.graphCache) 보관 전 중복 ArrayList 박싱 객체를 해제한다. */
        void compact() {
            if (!frozen) freeze();
            pts.clear();
            id.clear();
            cls.clear();
            flags.clear();
            oneway.clear();
            name.clear();
        }

        private void putNodeRef(long key, int idx, int ptIdx) {
            if ((nodeSize + 1) * 2 >= nodeKey.length) {
                long[] oldK = nodeKey;
                int[][] oldV = nodeVal;
                int nc = oldK.length * 2;
                nodeKey = new long[nc];
                nodeVal = new int[nc][];
                nodeMask = nc - 1;
                for (int i = 0; i < oldK.length; i++) {
                    int[] v = oldV[i];
                    if (v == null) continue;
                    int h = hash(oldK[i]) & nodeMask;
                    while (nodeVal[h] != null) h = (h + 1) & nodeMask;
                    nodeKey[h] = oldK[i];
                    nodeVal[h] = v;
                }
            }
            int h = hash(key) & nodeMask;
            while (true) {
                int[] old = nodeVal[h];
                if (old == null) {
                    nodeKey[h] = key;
                    nodeVal[h] = new int[] {idx, ptIdx};
                    nodeSize++;
                    return;
                }
                if (nodeKey[h] == key) {
                    int[] next = new int[old.length + 2];
                    System.arraycopy(old, 0, next, 0, old.length);
                    next[old.length] = idx;
                    next[old.length + 1] = ptIdx;
                    nodeVal[h] = next;
                    return;
                }
                h = (h + 1) & nodeMask;
            }
        }

        /** 좌표 키 → (조각, 점번호) 쌍들, 없으면 null. 객체를 만들지 않는다. */
        int[] refsAt(long k) {
            int h = hash(k) & nodeMask;
            int[] v;
            while ((v = nodeVal[h]) != null) {
                if (nodeKey[h] == k) return v;
                h = (h + 1) & nodeMask;
            }
            return null;
        }

        private static int hash(long k) {
            long x = k * 0x9E3779B97F4A7C15L;
            return (int) (x ^ (x >>> 29) ^ (x >>> 47));
        }

        void add(int[] p, int c, boolean ow, String n) {
            add(pts.size(), p, c, ow ? Map2dData.F_ONEWAY : 0, n);
        }

        void add(int roadId, int[] p, int c, int fl, String n) {
            frozen = false;
            int idx = pts.size();
            pts.add(p);
            id.add(roadId);
            cls.add(c);
            flags.add(fl);
            oneway.add((fl & Map2dData.F_ONEWAY) != 0);
            name.add(n == null ? "" : n);
            for (int i = 0; i < p.length / 2; i++) {
                long key = ((long) p[i * 2] << 32) ^ (p[i * 2 + 1] & 0xFFFFFFFFL);
                putNodeRef(key, idx, i);
            }
        }

        /** 도로 조각의 층: 다리 +1, 터널 -1, 지상 0. */
        int layerOf(int c) {
            int fl = frozen ? FL[c] : flags.get(c);
            if ((fl & Map2dData.F_BRIDGE) != 0) return LAYER_BRIDGE;
            if ((fl & Map2dData.F_TUNNEL) != 0) return LAYER_TUNNEL;
            return LAYER_NONE;
        }

        boolean isLink(int c) {
            return Map2dData.isLink(frozen ? FL[c] : flags.get(c));
        }

        int dirLanes(int c) {
            return Map2dData.dirLanes(frozen ? FL[c] : flags.get(c));
        }

        int restrictionCount() { return rCount; }

        void addRestriction(int fromRoadId, int toRoadId, int viaX, int viaY, int kind) {
            long viaKey = ((long) viaX << 32) ^ (viaY & 0xFFFFFFFFL);
            if (rTabHead == null) {
                rFrom = new int[64];
                rTo = new int[64];
                rVia = new long[64];
                rKind = new byte[64];
                rNext = new int[64];
                rTabKey = new int[128];
                rTabHead = new int[128];
                Arrays.fill(rTabHead, -1);
                rTabMask = 127;
            }
            int key = fromRoadId == 0 ? Integer.MIN_VALUE : fromRoadId;
            if ((rTabSize + 1) * 2 >= rTabHead.length) rehashRestrictions();
            int slot = (key * 0x9E3779B9) & rTabMask;
            while (rTabHead[slot] != -1 && rTabKey[slot] != key) slot = (slot + 1) & rTabMask;
            int head = rTabHead[slot];
            for (int e = head; e >= 0; e = rNext[e]) {
                if (rTo[e] == toRoadId && rVia[e] == viaKey && (rKind[e] & 0xFF) == (kind & 0xFF)) return;
            }
            if (rCount >= rFrom.length) {
                int nc = rFrom.length * 2;
                rFrom = Arrays.copyOf(rFrom, nc);
                rTo = Arrays.copyOf(rTo, nc);
                rVia = Arrays.copyOf(rVia, nc);
                rKind = Arrays.copyOf(rKind, nc);
                rNext = Arrays.copyOf(rNext, nc);
            }
            int idx = rCount++;
            rFrom[idx] = fromRoadId;
            rTo[idx] = toRoadId;
            rVia[idx] = viaKey;
            rKind[idx] = (byte) kind;
            rNext[idx] = head;
            if (head == -1) {
                rTabKey[slot] = key;
                rTabSize++;
            }
            rTabHead[slot] = idx;
        }

        private void rehashRestrictions() {
            int[] oldK = rTabKey, oldH = rTabHead;
            int nc = oldH.length * 2;
            rTabKey = new int[nc];
            rTabHead = new int[nc];
            Arrays.fill(rTabHead, -1);
            rTabMask = nc - 1;
            for (int i = 0; i < oldH.length; i++) {
                if (oldH[i] == -1) continue;
                int s = (oldK[i] * 0x9E3779B9) & rTabMask;
                while (rTabHead[s] != -1) s = (s + 1) & rTabMask;
                rTabKey[s] = oldK[i];
                rTabHead[s] = oldH[i];
            }
        }

        /** fromRoadId 조각에서 viaKey 교차점을 거쳐 toRoadId 조각으로 진입하는 것이 금지됐는가. 객체 할당 0. */
        boolean isTurnRestricted(int fromRoadId, long viaKey, int toRoadId) {
            if (rCount == 0) return false;
            int key = fromRoadId == 0 ? Integer.MIN_VALUE : fromRoadId;
            int slot = (key * 0x9E3779B9) & rTabMask;
            int head;
            while ((head = rTabHead[slot]) != -1) {
                if (rTabKey[slot] == key) {
                    boolean sawOnly = false, matchedOnly = false, forbidden = false;
                    for (int e = head; e >= 0; e = rNext[e]) {
                        if (rVia[e] != viaKey) continue;
                        if ((rKind[e] & Map2dData.REST_ONLY) != 0) {
                            sawOnly = true;
                            if (rTo[e] == toRoadId) matchedOnly = true;
                        } else if (rTo[e] == toRoadId) {
                            forbidden = true;
                        }
                    }
                    return forbidden || (sawOnly && !matchedOnly);
                }
                slot = (slot + 1) & rTabMask;
            }
            return false;
        }
    }

    static int rangeMeters(float ppm) { return ppm >= 1.5f ? 1000 : ppm >= 0.85f ? 1500 : 2200; }

    // 미리 읽을 칸만 고른다. 실제 경로선은 trace에서 연결된 도로를 따라가며 따로 판정한다.
    static final int EXTRA_TILES = 6;
    static void extendTiles(Map2dData data, List<Map2dData.Tile> tiles, List<Map2dData.Tile> previous,
            double x, double y, double mpu, float heading, float ppm, Turn[] turns) {
        if (turns == null || turns.length == 0) return;
        int cap = tiles.size() + EXTRA_TILES;
        double left = rangeMeters(ppm), pad = 125 / mpu;
        int tu = data.tileUnits;
        for (int i = 0; i < turns.length && left > 0; i++) {
            Turn t = turns[i];
            double length = Math.min(left, Math.max(0, t.meters));
            double rad = Math.toRadians(heading);
            double dx = Math.sin(rad) / mpu, dy = -Math.cos(rad) / mpu;
            for (double m = 0; m < length; ) {
                m = Math.min(length, m + 100);
                double px = x + dx * m, py = y + dy * m;
                for (int tx = (int) ((px - pad) / tu); tx <= (int) ((px + pad) / tu); tx++) {
                    for (int ty = (int) ((py - pad) / tu); ty <= (int) ((py + pad) / tu); ty++) {
                        if (findTile(tiles, tx, ty) != null) continue;
                        Map2dData.Tile old = findTile(previous, tx, ty);
                        tiles.add(old != null ? old : data.loadRoads(tx, ty));
                        if (tiles.size() >= cap) return;
                    }
                }
            }
            x += dx * length;
            y += dy * length;
            left -= length;
            if (t.kind == MapMotionView.TURN_DEST || t.kind == MapMotionView.TURN_OTHER || t.kind == MapMotionView.TURN_NONE) break;
            if (t.outAngle >= 0) {
                heading = t.outAngle;
            } else {
                if (t.inAngle >= 0) heading = t.inAngle;
                heading += turnDegrees(t.kind);
            }
        }
    }

    /**
     * 1.0.156: 회전 목록을 맞춰 보다 읽어 둔 지도 끝에 닿으면 그 앞 칸을 더 읽어 그래프를 다시 만든다(작업 스레드 전용).
     * tiles 에 더한 칸을 넣어 준다. 두 번, 합쳐 GROW_TILES 칸까지.
     */
    static final int GROW_TILES = 6;
    static Graph grow(Map2dData data, List<Map2dData.Tile> tiles, Graph g, double x, double y, double mpu, float heading, float ppm, Turn[] turns, int cap) {
        if (turns == null || turns.length == 0) return g;
        for (int round = 0; round < 2; round++) {
            Result r = trace(g, x, y, heading, mpu, turns, rangeMeters(ppm), -1, -1);
            if (r == null || !r.edge || r.pts.length < 4) return g;
            int n = r.pts.length;
            double ex = r.pts[n - 2] + x, ey = r.pts[n - 1] + y;
            double rad = Math.toRadians(bearing(r.pts[n - 4], r.pts[n - 3], r.pts[n - 2], r.pts[n - 1])), step = 150 / mpu, pad = 60 / mpu;
            int before = tiles.size();
            for (int k = 0; k < 2; k++) {
                double px = ex + Math.sin(rad) * step * k, py = ey - Math.cos(rad) * step * k;
                for (int c = 0; c < 4; c++) {
                    int tx = (int) ((px + (c % 2 == 0 ? -pad : pad)) / data.tileUnits), ty = (int) ((py + (c < 2 ? -pad : pad)) / data.tileUnits);
                    if (tiles.size() >= cap || findTile(tiles, tx, ty) != null) continue;
                    tiles.add(data.loadRoads(tx, ty));
                }
            }
            if (tiles.size() == before) return g;
            g = build(tiles);
        }
        return g;
    }

    private static Map2dData.Tile findTile(List<Map2dData.Tile> tiles, int x, int y) {
        if (tiles != null) for (Map2dData.Tile tile : tiles) if (tile.x == x && tile.y == y) return tile;
        return null;
    }

    private static float turnDegrees(int kind) {
        return kind == MapMotionView.TURN_LEFT ? -90 : kind == MapMotionView.TURN_RIGHT ? 90
            : kind == MapMotionView.TURN_KEEP_LEFT ? -25 : kind == MapMotionView.TURN_KEEP_RIGHT ? 25
            : kind == MapMotionView.TURN_UTURN ? 180 : 0;
    }

    static Graph build(Iterable<Map2dData.Tile> tiles) {
        Graph g = new Graph();
        int[] seen = new int[1024];
        int mask = seen.length - 1, count = 0;
        for (Map2dData.Tile t : tiles) {
            for (int i = 0; i < t.roadId.length; i++) {
                int c = t.roadClass[i];
                if (c > 6) continue;
                int key = t.roadId[i] == 0 ? Integer.MIN_VALUE : t.roadId[i];
                if ((count + 1) * 2 >= seen.length) {
                    int[] old = seen;
                    seen = new int[old.length * 2];
                    mask = seen.length - 1;
                    for (int v : old) {
                        if (v == 0) continue;
                        int s = (v * 0x9E3779B9) & mask;
                        while (seen[s] != 0) s = (s + 1) & mask;
                        seen[s] = v;
                    }
                }
                int s = (key * 0x9E3779B9) & mask;
                boolean dup = false;
                while (true) {
                    int cur = seen[s];
                    if (cur == 0) { seen[s] = key; count++; break; }
                    if (cur == key) { dup = true; break; }
                    s = (s + 1) & mask;
                }
                if (dup) continue;
                g.add(t.roadId[i], t.roadPts[i], c, t.roadFlags[i] & 0xFF, t.name(t.roadName[i]));
            }
            for (int i = 0; i < t.restFrom.length; i++) {
                g.addRestriction(t.restFrom[i], t.restTo[i], t.restX[i], t.restY[i], t.restKind[i] & 0xFF);
            }
        }
        int nt = 0, at = 0;
        for (Map2dData.Tile t : tiles) nt++;
        g.tileXY = new int[nt * 2];
        for (Map2dData.Tile t : tiles) { g.tileXY[at++] = t.x; g.tileXY[at++] = t.y; g.tileUnits = TILE_UNITS; }
        g.work.beamInit();   // 자리 만들기는 여기(작업 스레드)서 미리: UI 스레드가 처음 계산할 때 멈칫하지 않게
        g.freeze();
        return g;
    }

    static int TILE_UNITS = 1 << 16;   // 지도 자료 칸 크기(Map2dData.tileUnits, zoom 15)
    static final int LAYER_NONE = 0, LAYER_BRIDGE = 1, LAYER_TUNNEL = -1;

    static final class Result {
        /** (cx,cy) 기준 단위 좌표 x,y 번갈아. */
        final float[] pts;
        /** 첫 회전 자리의 점 번호(pts 안 순번), 없으면 -1. */
        final int turnPt;
        /** 1.0.57: 직전 프레임 유지(히스테리시스)용 시작·첫 회전 도로 조각 id. */
        final int startRoadId, firstTurnRoadId;
        /** 1.0.57: 몇 번째 회전까지 따라갔고 왜 끝났나(진단 로그용, 예 "3/5 no-match"). */
        String stop = "";
        /** 1.0.58: stop 의 숫자·이유(문자열을 비교하지 않고 바뀜을 알 수 있게). */
        int stopK, stopN;
        String stopWhy = "";
        /** 1.0.156: 읽어 둔 지도 끝에서 멈췄다(앞쪽 칸을 더 읽으면 이어질 수 있다). */
        boolean edge;
        /** 1.0.67: 넓혀 다시 찾아서 이은 회전 수. */
        int relaxed;
        Result(float[] pts, int turnPt) { this(pts, turnPt, -1, -1); }
        Result(float[] pts, int turnPt, int startRoadId, int firstTurnRoadId) {
            this.pts = pts;
            this.turnPt = turnPt;
            this.startRoadId = startRoadId;
            this.firstTurnRoadId = firstTurnRoadId;
        }
    }

    /**
     * 1.0.57: 순정 남은 회전 목록 한 항목. meters = 첫 항목은 차에서, 나머지는 앞 회전에서의 m(순정 rd / sd).
     * name = 회전 뒤 도로·방면 이름(순정 dn, 없으면 ""), inAngle = 그 회전 지점에 들어올 때의 진행 방위(0..359, 모르면 -1),
     * layerHint = 고가(+1)·지하차도(-1)·일반(0).
     */
    static final class Turn {
        final int kind, meters, inAngle, layerHint, outAngle;
        final String name;
        /** 1.0.58: 공백 뺀 이름·도로 이름 꼴인가(경로 계산 때마다 다시 만들지 않게). */
        final String nameNorm;
        final boolean roadName;
        Turn(int kind, int meters, String name, int inAngle) {
            this(kind, meters, name, inAngle, LAYER_NONE, -1);
        }
        Turn(int kind, int meters, String name, int inAngle, int layerHint) {
            this(kind, meters, name, inAngle, layerHint, -1);
        }
        Turn(int kind, int meters, String name, int inAngle, int layerHint, int outAngle) {
            this.kind = kind;
            this.meters = meters;
            this.name = name == null ? "" : name;
            this.inAngle = inAngle;
            this.layerHint = layerHint;
            this.outAngle = (outAngle >= 0 && outAngle < 360) ? outAngle : -1;
            this.nameNorm = norm(this.name);
            this.roadName = isRoadNameNorm(this.nameNorm);
        }
    }

    /** 옛 호출(1.0.56): {종류, m} 쌍. 두 번째 회전 m 는 첫 회전 뒤로부터의 거리. 없으면 null. */
    static Result trace(Graph g, double cx, double cy, float headingDeg, double mpu, int[] turns) {
        if (turns == null || turns.length < 2) return null;
        Turn[] list = new Turn[turns.length / 2];
        for (int k = 0; k < list.length; k++) list[k] = new Turn(turns[k * 2], turns[k * 2 + 1], "", -1);
        return trace(g, cx, cy, headingDeg, mpu, list);
    }

    /**
     * 1.0.75: 길안내 중인데 순정 회전 안내가 아직 없을 때(경로 설정 직후·정차 중 등) 쓰는 가짜 목록.
     * 이걸 넘기면 회전을 찾지 않고 지금 길만 따라가다가, 갈래를 확신할 수 없는 첫 교차로에서 멈춘다(FOLLOW_M 까지).
     */
    static final Turn[] FOLLOW_ONLY = { new Turn(MapMotionView.TURN_NONE, 1000000, "", -1) };
    static final double FOLLOW_M = 300;

    /** 마지막 회전 뒤(목적지가 아닌데 목록이 끝남)에 더 그리는 길이, 전체 상한(m). */
    static final double TAIL_M = 60, MAX_M = 3000;   // 순정 목록은 5개까지라 그 뒤 회전을 모른다: 짧게(PC 시험에서 180 m 는 6번째 회전을 지나침)
    /** 꺾는 방향을 잴 때 갈림길에서 이만큼(m) 앞 점까지의 방위를 쓴다(곡선·짧은 조각에서 점 하나로 재면 틀림, 네온 검토). */
    static final double CHORD_M = 20;
    /** 1등·2등 별개 갈래의 점수 차가 이보다 작고 1등도 확신이 부족하면 틀린 길을 그리지 않고 끊는다. */
    static final double AMBIG_MARGIN = 10.0, AMBIG_SCORE_FLOOR = 14.0;
    /** 1.0.67: 못 찾으면 넓혀 다시 찾기(RELAX)·회전 지점까지 이어 그리기(FALLBACK). PC 시험(tools/map2d_route_sim, 866회):
     *  다시 찾기는 맞음 +0.1~0.7%p 인데 틀림이 20→21~25 m 로 늘어 꺼 둠(실차 route-miss 기록으로 다시 볼 것).
     *  이어 그리기는 선이 아예 없을 때만(EMPTY_ONLY) 켜면 정확도 그대로, 늘 켜면 틀림 20→23.5 m. */
    /** 1.0.119: 좌·우회전으로 칠 최소 꺾임(도). 35 → 25: 순정은 완만한 좌·우회전도 '좌회전'으로 알려 준다(PC 시험 맞음 +0.4%p, 틀림 -0.1 m). */
    static float TURN_MIN_DEG = 25f;
    /**
     * 1.0.119: 회전 사이를 걷다 지난 갈래(거의 직진 ±FORK_DEG 갈래가 둘 이상)는 다음 회전을 찾아야 맞는 길로 확인된다.
     * 다음 회전을 못 찾으면(no-match·stuck·ambig) 그 첫 갈래까지만 그린다(PC 시험: 틀림 15.4 → 6.8 m, 맞음 -0.4%p).
     */
    static float FORK_DEG = 45f;
    static boolean RELAX = false, FALLBACK_TO_TURN = true;
    static boolean FALLBACK_EMPTY_ONLY = true;
    static double FALLBACK_SHORT = 0;
    static double RELAX_AFTER = 1.0, RELAX_MAX_SCORE = 25;
    /** v3 지도팩(진출입로·회전 제한·차로 수) 활용 가중치(PC 시뮬레이터 SET 환경변수로 조정·비교 가능). */
    static double REST_PENALTY = 55.0;
    static boolean REST_HARD_SKIP = true;
    static float FOLLOW_LINK_PEN = 14f;
    static float FOLLOW_LANE_WEIGHT = 2.0f;
    static double SCAN_LINK_KEEP_BONUS = 8.0;
    static double SCAN_NARROW_PEN = 0.0;
    static double START_LINK_PEN = 0.0;
    static double START_LANE_BONUS = 0.0;
    static double SNAP_LINK_SWITCH_PEN = 3.0;
    static double SNAP_LANE_DIFF_PEN = 1.5;

    /**
     * 1.0.156: 회전을 앞에서부터 하나씩 확정하지 않고, 가능한 길 BEAM_W 개를 들고 가며 회전 전체(최대 5개)에 가장 잘 맞는 길을 고른다.
     * 0 끔, 1 하나씩 찾기가 막혔을 때만, 2 늘, 3 먼저 해 보고 막히면 하나씩 찾기도. 점수가 비슷한 두 길이 갈라지면 갈라지는 자리까지만 그린다.
     */
    static int BEAM = 3;
    static int BEAM_W = 6, BEAM_FORKS = 2;
    static double BEAM_MISS = 100, BEAM_FORK = 12, BEAM_SEED = 0.8, BEAM_SEED_GAP = 30, BEAM_PASSED = 8, BEAM_MARGIN = 8, BEAM_EXT = 35, BEAM_EARLY = 30, BEAM_EDGE = 12;
    /** 첫 회전이 지도에 없는 곳(주차장·골목 안)일 때 나갈 도로에서 시작: 이 거리(m) 안 회전만, 도로는 차에서 BEAM_SKIP_R(m) 안. 0 끔. */
    static int BEAM_SKIP_M = 60;
    static double BEAM_SKIP_R = 45, BEAM_SKIP_GAP = 30;
    static int BEAM_PASSED_M = 40;

    /** 걷는 자리: 다음에 닿을 점 = (c, i), 진행 방향 dir. 지나온 점 몇 개(들어온 방위 재기용). */
    private static final class Cur {
        int c, i, dir;
        double px, py, walked;
        final double[] hx = new double[6], hy = new double[6];
        int hn;
        /**
         * 1.0.119: 진입 방위를 잴 때 이 번호(hx 안)보다 앞 점은 쓰지 않는다(-1: 제한 없음). 회전 지점에서 정한다:
         * 회전이 10~25 m 간격으로 붙으면 20 m 현이 앞 회전 전 길까지 닿아 방위가 70~90° 틀어져 맞는 갈림길을 버렸다
         * (PC 시험 맞음 74.2 → 77.8%, 틀림 20.2 → 15.4 m).
         */
        int floor = -1;
        /** 1.0.119: 마지막 회전 뒤 처음 지난 갈래 자리의 out.n(-1: 없음), follow 가 방금 갈래를 지났나(FORK_DEG). */
        int forkMark = -1;
        boolean forked;
        Cur copy() { return new Cur().set(this); }
        Cur set(Cur o) {
            c = o.c; i = o.i; dir = o.dir; px = o.px; py = o.py; walked = o.walked;
            System.arraycopy(o.hx, 0, hx, 0, hx.length);
            System.arraycopy(o.hy, 0, hy, 0, hy.length);
            hn = o.hn;
            floor = o.floor;
            forkMark = o.forkMark;
            forked = o.forked;
            return this;
        }
        void clear() {
            c = i = dir = hn = 0;
            floor = forkMark = -1;
            forked = false;
            px = py = walked = 0;
        }
        void remember(double x, double y) {
            if (hn == hx.length) {
                System.arraycopy(hx, 1, hx, 0, hx.length - 1);
                System.arraycopy(hy, 1, hy, 0, hy.length - 1);
                hn--;
                if (floor >= 0) floor--;
            }
            hx[hn] = x;
            hy[hn] = y;
            hn++;
        }
    }

    /** 걸어가며 찍는 점(차 기준 상대 좌표). */
    private static final class Out {
        float[] pts = new float[256];
        int n;
        double cx, cy;
        Out() {}
        Out(double cx, double cy) { reset(cx, cy); }
        void reset(double cx, double cy) { this.cx = cx; this.cy = cy; n = 0; }
        void add(double x, double y) {
            if (n + 2 > pts.length) pts = grow(pts);
            pts[n++] = (float) (x - cx);
            pts[n++] = (float) (y - cy);
        }
    }

    static final int SEEDS = 4, BEAM_MAX = 12, WORK_MAX = 14, DEC_MAX = 12;

    /** 1.0.156: 들고 가는 길 하나 = 출발 후보 + 결정(몇 점 걷고 어느 길로) 목록. 점은 마지막에 고른 길만 찍는다. */
    private static final class Hyp {
        final Cur u = new Cur();
        double cost, base;
        /** k = 다음에 찾을 회전 번호, steps = 마지막 결정 뒤 걸은 점 수. */
        int k, forks, steps, seed, n;
        /** 목록이 끝까지 맞았나(false 면 k 번째 회전을 못 찾음). */
        boolean complete;
        /** 읽어 둔 지도 끝에 닿아 더 알 수 없다. */
        boolean edge;
        final int[] dS = new int[DEC_MAX], dC = new int[DEC_MAX], dI = new int[DEC_MAX], dD = new int[DEC_MAX], dK = new int[DEC_MAX];
        final double[] dW = new double[DEC_MAX];
        final float[] dH = new float[DEC_MAX];
        void set(Hyp o) {
            u.set(o.u);
            cost = o.cost; base = o.base; k = o.k; forks = o.forks; steps = o.steps; seed = o.seed; n = o.n; complete = o.complete; edge = o.edge;
            System.arraycopy(o.dS, 0, dS, 0, n); System.arraycopy(o.dC, 0, dC, 0, n); System.arraycopy(o.dI, 0, dI, 0, n);
            System.arraycopy(o.dD, 0, dD, 0, n); System.arraycopy(o.dK, 0, dK, 0, n);
            System.arraycopy(o.dW, 0, dW, 0, n); System.arraycopy(o.dH, 0, dH, 0, n);
        }
        /** 지금 점에서 (c, i, d) 로 간다. turn = 회전 번호, 안내 없는 갈래면 -1. */
        void decide(int c, int i, int d, int turn, float outH) {
            dS[n] = steps; dC[n] = c; dI[n] = i; dD[n] = d; dK[n] = turn; dW[n] = u.walked; dH[n] = outH;
            n++;
            steps = 0;
            u.c = c; u.i = i; u.dir = d;
        }
    }

    /** 1.0.58: trace 작업 공간(그래프마다 하나). 걷는 자리·찍는 점·갈림길 후보를 매번 새로 만들지 않는다. */
    static final class Work {
        final Cur u = new Cur(), v = new Cur();
        final Out out = new Out();
        Choice[] pool = new Choice[32];
        int nc;
        // scanWindow 답
        Choice best;
        boolean ambiguous;
        // 1.0.156: 여러 길 동시에 맞추기(beam)용 자리. 처음 한 번만 만들고 계속 다시 쓴다.
        Hyp[] cur, next, work;
        final Hyp fin = new Hyp(), alt = new Hyp();
        int nCur, nNext, nWork, nSeed;
        boolean hasFin, hasAlt;
        final int[] seedC = new int[SEEDS], seedI = new int[SEEDS], seedD = new int[SEEDS];
        final double[] seedT = new double[SEEDS], seedS = new double[SEEDS];
        void beamInit() {
            if (cur != null) return;
            cur = new Hyp[BEAM_MAX]; next = new Hyp[BEAM_MAX]; work = new Hyp[WORK_MAX];
            for (int i = 0; i < BEAM_MAX; i++) { cur[i] = new Hyp(); next[i] = new Hyp(); }
            for (int i = 0; i < WORK_MAX; i++) work[i] = new Hyp();
        }
        /** 출발 후보(도로·방향마다 하나)를 점수 순으로 SEEDS 개까지. */
        void seed(int c, int i, int d, double t, double score) {
            int at = -1;
            for (int k = 0; k < nSeed; k++) if (seedC[k] == c && seedD[k] == d) { at = k; break; }
            if (at >= 0) { if (score >= seedS[at]) return; }
            else if (nSeed < SEEDS) at = nSeed++;
            else {
                at = 0;
                for (int k = 1; k < SEEDS; k++) if (seedS[k] > seedS[at]) at = k;
                if (score >= seedS[at]) return;
            }
            seedC[at] = c; seedI[at] = i; seedD[at] = d; seedT[at] = t; seedS[at] = score;
        }
        Choice obtain() {
            if (nc == pool.length) pool = Arrays.copyOf(pool, nc * 2);
            Choice c = pool[nc];
            if (c == null) pool[nc] = c = new Choice();
            nc++;
            return c;
        }
    }

    /**
     * 1.0.57: 순정 남은 회전 목록(최대 5개)을 따라 걷는다. 꺾는 회전마다 [거리-앞 여유, 거리+뒤 여유] 안의 갈림길을 모두 모아
     * 각도·거리 차이·도로 이름·도로 등급·진입 방위(angle1/angle2)·층(다리/터널)으로 채점해 가장 맞는 곳을 고른다.
     * 맞는 갈림길이 없거나 1등과 2등이 애매하게 겹치면 그 자리에서 끊는다(엉뚱한 길을 그리지 않게).
     */
    static Result trace(Graph g, double cx, double cy, float headingDeg, double mpu, Turn[] list) {
        return trace(g, cx, cy, headingDeg, mpu, list, MAX_M, -1, -1);
    }

    static Result trace(Graph g, double cx, double cy, float headingDeg, double mpu, Turn[] list,
            double maxMeters, int prevStartRoadId, int prevFirstTurnRoadId) {
        return trace(g, cx, cy, headingDeg, mpu, list, maxMeters, prevStartRoadId, prevFirstTurnRoadId, -1);
    }

    /**
     * 1.0.58: firstMeters ≥ 0 이면 첫 회전 m 를 그 값으로 본다(목록을 복사해 Turn 을 새로 만들지 않게: 1초마다 차가 간 만큼 줄임).
     * UI 스레드에서 불려도 돌려줄 Result(점 배열) 말고는 객체를 만들지 않는다.
     */
    static Result trace(Graph g, double cx, double cy, float headingDeg, double mpu, Turn[] list,
            double maxMeters, int prevStartRoadId, int prevFirstTurnRoadId, int firstMeters) {
        return trace(g, cx, cy, headingDeg, mpu, list, maxMeters, prevStartRoadId, prevFirstTurnRoadId, firstMeters, -1);
    }

    /** 1.0.153: matchedRoadId = 도로 맞춤(Map2dMatcher)이 믿는 지금 도로 id(모르면 -1). GPS 가 옆 골목 쪽으로 밀려도 경로선이 그 도로에서 시작한다. */
    static Result trace(Graph g, double cx, double cy, float headingDeg, double mpu, Turn[] list,
            double maxMeters, int prevStartRoadId, int prevFirstTurnRoadId, int firstMeters, int matchedRoadId) {
        if (g == null || g.isEmpty() || list == null || list.length == 0) return null;
        if (!g.frozen) g.freeze();
        synchronized (g.work) {
            if (list == FOLLOW_ONLY || BEAM == 0)
                return traceLocked(g, g.work, cx, cy, headingDeg, mpu, list, maxMeters, prevStartRoadId, prevFirstTurnRoadId, firstMeters, matchedRoadId, false);
            Result one = null, many = null;
            if (BEAM != 1) {
                many = traceLocked(g, g.work, cx, cy, headingDeg, mpu, list, maxMeters, prevStartRoadId, prevFirstTurnRoadId, firstMeters, matchedRoadId, true);
                if (BEAM == 2 && many != null || linked(many)) return many;
            }
            one = traceLocked(g, g.work, cx, cy, headingDeg, mpu, list, maxMeters, prevStartRoadId, prevFirstTurnRoadId, firstMeters, matchedRoadId, false);
            if (linked(one)) return one;
            if (BEAM == 1) many = traceLocked(g, g.work, cx, cy, headingDeg, mpu, list, maxMeters, prevStartRoadId, prevFirstTurnRoadId, firstMeters, matchedRoadId, true);
            if (many == null) return one;
            if (one == null) return many;
            return linked(many) || many.stopK > one.stopK ? many : one;
        }
    }

    private static Result traceLocked(Graph g, Work w, double cx, double cy, float headingDeg, double mpu, Turn[] list,
            double maxMeters, int prevStartRoadId, int prevFirstTurnRoadId, int firstMeters, int matchedRoadId, boolean beam) {
        double limit = Math.max(200.0, Math.min(MAX_M, maxMeters));
        // 1) 차 근처에서 진행 방향과 맞는 도로 구간 찾기 (바운딩박스 프리체크로 원거리 구간 즉시 건너뜀)
        // 1.0.71: 못 찾으면 회전 직전(≤25 m) 각도 완화(95°) → 터널·분리도로(65 m, 45°, cls≤5) 순으로 폴백.
        // 1.0.86/1.0.93: FOLLOW_ONLY(순정 회전 목록 없음)는 25 m(cls≤5)까지만 탐색해 넓은 다차선 도로 주행 끊김은 막으면서
        //                건물·주차장 안 오프로드(35~62 m) 옆 골목 오탐을 차단한다. pass==2 는 turns!=null 에서만 cls≤5 허용.
        final boolean followOnly = (list == FOLLOW_ONLY);
        int bestC = -1, bestI = -1, bestDir = 0;
        double bestScore = Double.MAX_VALUE, bestT = 0;
        Turn firstTurn = list[0];
        int firstM = firstMeters >= 0 ? firstMeters : firstTurn.meters;
        boolean useFirstIn = firstTurn.inAngle >= 0 && firstM <= 200;
        final int nRoads = g.P.length;
        int maxPass = followOnly ? 1 : 3;
        w.nSeed = 0;
        for (int pass = 0; pass < maxPass && bestC < 0; pass++) {
            if (pass == 1 && firstM > 25) continue;
            double maxD = (followOnly ? 25.0 : (pass == 2 ? 65.0 : 35.0)) / mpu;
            float maxDiff = pass == 1 ? 95f : pass == 2 ? 45f : 60f;
            for (int c = 0; c < nRoads; c++) {
                if ((followOnly || pass == 2) && g.CLS[c] >= 6) continue;
                if (cx < g.minX[c] - maxD || cx > g.maxX[c] + maxD || cy < g.minY[c] - maxD || cy > g.maxY[c] + maxD) continue;
                int[] p = g.P[c];
                int roadId = g.ID[c];
                int fl = g.FL[c];
                boolean isLink = Map2dData.isLink(fl);
                int dLanes = Map2dData.dirLanes(fl);
                double hyst = (prevStartRoadId >= 0 && roadId == prevStartRoadId) ? -3.0 : 0.0;
                if (matchedRoadId >= 0 && roadId == matchedRoadId) hyst = -MATCHED_BONUS;
                double clsPen = g.CLS[c] >= 6 ? 15.0 : (pass == 2 && g.CLS[c] > 3 ? 12.0 : 0.0);
                // 평행 램프(F_LINK)보다 본선 우선, 편도 3차로 이상 다차로 본선 소폭 우선
                boolean nearRampKeep = (firstTurn.kind == MapMotionView.TURN_KEEP_LEFT || firstTurn.kind == MapMotionView.TURN_KEEP_RIGHT) && firstM <= 60;
                double linkPen = (isLink && !nearRampKeep) ? START_LINK_PEN : 0.0;
                double laneAdj = dLanes >= 3 ? -Math.min(2.5, (dLanes - 2) * START_LANE_BONUS) : 0.0;
                for (int i = 0; i + 1 < p.length / 2; i++) {
                    double ax = p[i * 2], ay = p[i * 2 + 1], bx = p[i * 2 + 2], by = p[i * 2 + 3];
                    double minX = ax < bx ? ax : bx, maxX = ax > bx ? ax : bx;
                    if (cx < minX - maxD || cx > maxX + maxD) continue;
                    double minY = ay < by ? ay : by, maxY = ay > by ? ay : by;
                    if (cy < minY - maxD || cy > maxY + maxD) continue;
                    double dx = bx - ax, dy = by - ay, dd = dx * dx + dy * dy;
                    if (dd <= 0) continue;
                    double t = ((cx - ax) * dx + (cy - ay) * dy) / dd;
                    t = t < 0 ? 0 : t > 1 ? 1 : t;
                    double qx = ax + t * dx - cx, qy = ay + t * dy - cy;
                    double d = Math.sqrt(qx * qx + qy * qy);
                    if (d > maxD) continue;
                    float segH = bearing(ax, ay, bx, by);
                    for (int dir = 1; dir >= -1; dir -= 2) {
                        if (dir < 0 && g.OW[c]) continue;
                        float dirH = dir > 0 ? segH : segH + 180;
                        float diff = Math.abs(angleDiff(dirH, headingDeg));
                        if (diff > maxDiff) continue;
                        // 주차장·건물 통로(service)는 큰길 옆에 붙어 있어 GPS 오차로 잘못 붙기 쉽다(PC 시험: 막다른 통로에서 멈춤)
                        double inPen = useFirstIn ? Math.abs(angleDiff(dirH, firstTurn.inAngle)) * 0.12 : 0.0;
                        double score = d * mpu + diff * 0.5 + clsPen + linkPen + laneAdj + hyst + inPen;
                        if (score < bestScore + BEAM_SEED_GAP) w.seed(c, i, dir, t, score);
                        if (score < bestScore) {
                            bestScore = score;
                            bestC = c;
                            bestI = i;
                            bestDir = dir;
                            bestT = t;
                        }
                    }
                }
            }
        }
        if (bestC < 0 && !beam) return null;
        boolean skipped = false;
        if (bestC < 0) { bestC = 0; bestI = 0; bestDir = 1; bestT = 0; bestScore = Double.MAX_VALUE; }
        int startRoadId = g.ID[bestC];
        int[] p0 = g.P[bestC];
        double sx = p0[bestI * 2] + bestT * (p0[bestI * 2 + 2] - p0[bestI * 2]);
        double sy = p0[bestI * 2 + 1] + bestT * (p0[bestI * 2 + 3] - p0[bestI * 2 + 1]);
        Out out = w.out;
        out.reset(cx, cy);
        out.add(sx, sy);
        Cur u = w.u;
        startAt(g, u, bestC, bestI, bestDir, sx, sy);
        if (list == FOLLOW_ONLY) {
            // 1.0.75: 회전 정보 없음 — 확실한 데까지만(지금 길 → 갈래가 갈리는 첫 교차로)
            followUntilJunction(g, u, mpu, Math.min(limit, FOLLOW_M), out);
            if (out.n < 4) return null;
            float[] fres = new float[out.n];
            System.arraycopy(out.pts, 0, fres, 0, out.n);
            Result fr = new Result(fres, -1, startRoadId, -1);
            fr.stopK = 0;
            fr.stopN = 0;
            fr.stopWhy = "follow";
            fr.stop = stopText(0, 0, "follow");
            return fr;
        }
        // 2) 회전 목록 따라 걷기
        int firstTurnPt = -1, firstTurnRoadId = -1, relaxed = 0;
        double base = 0;
        String stop = "end";
        int k = 0;
        String dead = null;   // 여러 길 맞추기가 k 번째 회전에서 멈춘 까닭(다시 찾지 않는다)
        if (beam) {
            boolean any = bestScore < Double.MAX_VALUE && beamSearch(g, w, mpu, headingDeg, list, limit, firstM, bestScore, prevFirstTurnRoadId, false);
            if ((!any || !w.fin.complete || w.hasAlt) && firstM <= BEAM_SKIP_M && list.length > 1 && list[1].inAngle >= 0 && isTurn(list[0].kind)) {
                double top = exitSeeds(g, w, cx, cy, mpu, list[0], list[1]);
                if (top < Double.MAX_VALUE && beamSearch(g, w, mpu, headingDeg, list, limit, firstM, top, -1, true) && w.fin.complete && !w.hasAlt && w.fin.n > 0) {
                    any = true;
                    skipped = true;
                } else return null;
            }
            if (!any) return null;
            Hyp h = w.fin;
            int cut = w.hasAlt ? diverge(h, w.alt) : h.n;
            if (h.seed != w.alt.seed && w.hasAlt && cut == 0) return null;
            int sc = w.seedC[h.seed], si = w.seedI[h.seed];
            int[] sp = g.P[sc];
            sx = sp[si * 2] + w.seedT[h.seed] * (sp[si * 2 + 2] - sp[si * 2]);
            sy = sp[si * 2 + 1] + w.seedT[h.seed] * (sp[si * 2 + 3] - sp[si * 2 + 1]);
            startRoadId = g.ID[sc];
            out.reset(cx, cy);
            out.add(sx, sy);
            startAt(g, u, sc, si, w.seedD[h.seed], sx, sy);
            boolean wrongName = false;
            if (skipped || h.n > 0 && h.dK[0] > 0) firstTurnPt = 0;   // 첫 회전은 이미 지났거나 지도 밖: 선 시작이 그 자리
            for (int d = 0; d < cut && !wrongName; d++) {
                for (int st = 1; st <= h.dS[d]; st++) {
                    arrive(g, u, mpu, out);
                    if (st < h.dS[d]) {
                        if (!follow(g, u, mpu, LAYER_NONE)) return null;
                        if (u.forked && u.forkMark < 0) u.forkMark = out.n;
                    }
                }
                u.c = h.dC[d]; u.i = h.dI[d]; u.dir = h.dD[d];
                int turn = h.dK[d];
                if (turn < 0) {
                    if (u.forkMark < 0) u.forkMark = out.n;
                    continue;
                }
                u.floor = u.hn - 1;
                u.forkMark = -1;
                base = u.walked;
                k = turn + 1;
                if (firstTurnPt < 0) {
                    firstTurnPt = out.n / 2 - 1;
                    firstTurnRoadId = g.ID[u.c];
                }
                Turn t = list[turn];
                wrongName = t.roadName && g.NMROAD[u.c] && !nameMatchNorm(t.nameNorm, g.NMN[u.c]);
            }
            if (wrongName) dead = "name";
            else if (cut < h.n) dead = "ambig";
            else {
                k = h.k;
                base = h.base;
                if (h.edge) dead = "far";
                else if (!h.complete) dead = "no-match";
            }
        }
        for (; ; k++) {
            if (dead == "name") { stop = dead; break; }
            if (dead == "far") {   // 읽어 둔 지도 끝까지만
                stop = dead;
                for (int guard = 0; guard < 3000 && u.walked < limit && !g.outside(u.px, u.py); guard++) {
                    arrive(g, u, mpu, out);
                    if (!follow(g, u, mpu, LAYER_NONE)) break;
                }
                break;
            }
            if (k >= list.length) {
                stop = "end";
                advanceTo(g, u, mpu, Math.min(limit, base + TAIL_M), out, LAYER_NONE);
                break;
            }
            Turn t = list[k];
            double want = base + Math.max(0, k == 0 ? firstM : t.meters);
            if (want > limit) {
                stop = "far";
                advanceTo(g, u, mpu, limit, out, LAYER_NONE);
                break;
            }
            if (t.kind == MapMotionView.TURN_DEST || t.kind == MapMotionView.TURN_OTHER || t.kind == MapMotionView.TURN_NONE) {
                stop = t.kind == MapMotionView.TURN_DEST ? "dest" : "other";
                advanceTo(g, u, mpu, want, out, LAYER_NONE);   // 목적지·모르는 안내(회전교차로 등): 그 거리까지만
                break;
            }
            if (t.kind == MapMotionView.TURN_STRAIGHT) {
                if (t.layerHint != LAYER_NONE) {
                    // 고가(ico 35)·지하차도(ico 40) 진입: 진입 창 안에서 해당 층(F_BRIDGE/F_TUNNEL) 갈래를 우선 선택
                    double winLo = Math.max(u.walked, want - 50);
                    if (!advanceTo(g, u, mpu, winLo, out, LAYER_NONE)) { stop = "stuck"; break; }
                    if (!advanceTo(g, u, mpu, Math.min(limit, want + 40), out, t.layerHint)) { stop = "stuck"; break; }
                } else {
                    if (!advanceTo(g, u, mpu, want, out, LAYER_NONE)) { stop = "stuck"; break; }
                }
                base = u.walked;
                continue;
            }
            int cls = g.CLS[u.c];
            double before = cls <= 2 ? 45 : cls <= 4 ? 35 : 28, after = cls <= 2 ? 60 : cls <= 4 ? 50 : 42;
            if (dead != null) {
                stop = dead;
                if (out.n < 4 && want > u.walked) advanceTo(g, u, mpu, Math.min(limit, want), out, LAYER_NONE);
                else if (want - before > u.walked) advanceTo(g, u, mpu, want - before, out, LAYER_NONE);
                break;
            }
            if (!advanceVertexUntil(g, u, mpu, want - before, out)) { stop = "stuck"; break; }
            Turn nextTurn = (k + 1 < list.length) ? list[k + 1] : null;
            int prefRoad = (firstTurnPt < 0) ? prevFirstTurnRoadId : -1;
            // 1.0.71: want <= limit 이면 창 끝(want+after)을 limit 으로 자르지 않는다(984m → 실제 1007m 교차로 잘림 방지).
            double hi = Math.min(MAX_M, want + after);
            boolean found = scanWindow(g, w, w.v.set(u), mpu, want, hi, t, nextTurn, prefRoad, false, 75f);
            if (!found || w.ambiguous) {
                String why = found ? "ambig" : "no-match";
                // 1.0.71: 실차 TBT 거리 오차(+50~75m) 대응 — 1차 창에서 못 찾았을 때 진입 방위 일치(≤25°) + 도로 이름 일치(named) 또는
                // 다음 회전까지 매우 가까운(≤100m) 연속 골목 회전에서 다음 진입 방위(nextTurn.inAngle)가 정확히 맞을 때만 뒤쪽 창을 +35m 넓혀 1회 재탐색.
                boolean again = false;
                if (!found && t.inAngle >= 0) {
                    double extHi = Math.min(MAX_M, want + Math.min(85.0, after + 35.0));
                    boolean okExt = scanWindow(g, w, w.v.set(u), mpu, want, extHi, t, nextTurn, prefRoad, false, 25f)
                        && !w.ambiguous;
                    if (okExt) {
                        boolean shortNextAligned = (k == 0 || want <= 450)
                            && nextTurn != null && nextTurn.inAngle >= 0
                            && nextTurn.meters > 0 && nextTurn.meters <= 70
                            && Math.abs(angleDiff(w.best.outH, nextTurn.inAngle)) <= 15f;
                        again = w.best.named || shortNextAligned;
                    }
                }
                if (!again && RELAX) {
                    again = scanWindow(g, w, w.v.set(u), mpu, want, Math.min(MAX_M, want + after * RELAX_AFTER),
                            t, nextTurn, prefRoad, true, 120f)
                        && !w.ambiguous && w.best.score <= RELAX_MAX_SCORE;
                }
                if (!again) {
                    // 그래도 없으면 회전 지점까지는 지금 길을 따라 이어 그린다(예전: 회전 30~45 m 앞에서 끊고, 회전이 가까우면 선 없음)
                    double to = FALLBACK_TO_TURN ? Math.min(limit, want - FALLBACK_SHORT) : want - before;
                    if ((FALLBACK_TO_TURN && (!FALLBACK_EMPTY_ONLY || out.n < 4) || out.n < 4) && to > u.walked)
                        advanceTo(g, u, mpu, to, out, LAYER_NONE);
                    stop = why;
                    break;
                }
                relaxed++;
            }
            Choice best = w.best;
            // 순정이 알려 준 회전 뒤 도로 이름과 고른 길의 지도 이름이 둘 다 도로 이름(…로·…길)인데 다르면 틀린 갈림길일 가능성이 크다:
            // 거기까지만 그린다(한 번 틀리면 뒤 회전이 줄줄이 틀림). 방면 이름(…방면·지명)은 이 검사를 하지 않는다.
            boolean contradicts = t.roadName && g.NMROAD[best.oc] && !nameMatchNorm(t.nameNorm, g.NMN[best.oc]);
            for (int s = 1; s <= best.steps; s++) {
                arrive(g, u, mpu, out);
                if (s < best.steps && !follow(g, u, mpu, LAYER_NONE)) break;
            }
            u.c = best.oc;
            u.i = best.ni;
            u.dir = best.od;
            u.floor = u.hn - 1;   // 회전 지점: 다음 회전의 진입 방위는 여기서부터 잰다
            u.forkMark = -1;      // 회전을 찾았으니 여기까지는 확인됨
            if (firstTurnPt < 0) {
                firstTurnPt = out.n / 2 - 1;
                firstTurnRoadId = g.ID[best.oc];
            }
            base = u.walked;
            if (contradicts) {
                stop = "name";
                k++;
                break;
            }
        }
        // 1.0.119: 다음 회전을 못 찾았으면 마지막 회전 뒤 처음 지난 갈래까지만(그 뒤는 다른 갈래였을 수 있다)
        if (u.forkMark >= 4 && u.forkMark < out.n && (stop == "no-match" || stop == "stuck" || stop == "ambig")) out.n = u.forkMark;
        if (out.n < 4) return null;
        float[] res = new float[out.n];
        System.arraycopy(out.pts, 0, res, 0, out.n);
        Result r = new Result(res, firstTurnPt, startRoadId, firstTurnRoadId);
        r.stopK = Math.min(k, list.length);
        r.stopN = list.length;
        r.stopWhy = stop;
        r.stop = stopText(r.stopK, r.stopN, stop);
        r.relaxed = relaxed;
        r.edge = dead == "far";
        return r;
    }

    /** 첫 회전 뒤에 탈 도로 후보(다음 회전의 진입 방위·회전 뒤 이름과 맞는 가까운 도로)를 출발 후보로. 가장 좋은 점수를 돌려준다. */
    private static double exitSeeds(Graph g, Work w, double cx, double cy, double mpu, Turn first, Turn second) {
        w.nSeed = 0;
        double maxD = BEAM_SKIP_R / mpu, best = Double.MAX_VALUE;
        for (int c = 0; c < g.P.length; c++) {
            if (g.CLS[c] >= 6) continue;
            if (cx < g.minX[c] - maxD || cx > g.maxX[c] + maxD || cy < g.minY[c] - maxD || cy > g.maxY[c] + maxD) continue;
            boolean named = first.nameNorm.length() > 0 && nameMatchNorm(first.nameNorm, g.NMN[c]);
            if (first.roadName && g.NMROAD[c] && !named) continue;
            int[] p = g.P[c];
            for (int i = 0; i + 1 < p.length / 2; i++) {
                double ax = p[i * 2], ay = p[i * 2 + 1], dx = p[i * 2 + 2] - ax, dy = p[i * 2 + 3] - ay, dd = dx * dx + dy * dy;
                if (dd <= 0) continue;
                double t = ((cx - ax) * dx + (cy - ay) * dy) / dd;
                t = t < 0 ? 0 : t > 1 ? 1 : t;
                double d = hyp(ax + t * dx - cx, ay + t * dy - cy);
                if (d > maxD) continue;
                float h = bearing(ax, ay, ax + dx, ay + dy);
                for (int dir = 1; dir >= -1; dir -= 2) {
                    if (dir < 0 && g.OW[c]) continue;
                    float diff = Math.abs(angleDiff(dir > 0 ? h : h + 180, second.inAngle));
                    if (diff > 30f) continue;
                    double score = d * mpu * 0.6 + diff * 0.6 + (named ? -25 : 0);
                    if (score < best) best = score;
                    w.seed(c, i, dir, t, score);
                }
            }
        }
        return best;
    }

    /** 회전 목록이 막히지 않고 끝까지(보여 줄 거리까지) 이어졌나. */
    private static boolean linked(Result r) {
        return r != null && r.stopWhy != "no-match" && r.stopWhy != "ambig" && r.stopWhy != "stuck";
    }

    private static void startAt(Graph g, Cur u, int c, int i, int dir, double sx, double sy) {
        int[] p = g.P[c];
        u.clear();
        u.c = c;
        u.dir = dir;
        u.i = dir > 0 ? i + 1 : i;
        u.px = sx;
        u.py = sy;
        int back = dir > 0 ? i : i + 1;   // 차 뒤쪽 점(들어온 방위)
        u.remember(p[back * 2], p[back * 2 + 1]);
        u.remember(sx, sy);
    }

    /** 두 길이 처음으로 뚜렷이(15 m·25도) 갈라지는 결정 번호. 안 갈라지면 h.n. */
    private static int diverge(Hyp h, Hyp o) {
        if (h.seed != o.seed && (h.n == 0 || o.n == 0 || h.dC[0] != o.dC[0] || h.dI[0] != o.dI[0])) return 0;
        for (int i = 0; i < h.n; i++) {
            if (i >= o.n) return i;
            if (h.dC[i] == o.dC[i] && h.dI[i] == o.dI[i] && h.dD[i] == o.dD[i]) continue;
            if (h.dK[i] != o.dK[i] || Math.abs(h.dW[i] - o.dW[i]) > 15.0 || Math.abs(angleDiff(h.dH[i], o.dH[i])) > 25f) return i;
        }
        return h.n;
    }

    private static void finish(Work w, Hyp h, double cost, boolean complete) {
        h.cost = cost;
        h.complete = complete;
        if (!w.hasFin) { w.fin.set(h); w.hasFin = true; return; }
        if (cost < w.fin.cost) {
            if (diverge(h, w.fin) < h.n || h.n < w.fin.n) { w.alt.set(w.fin); w.hasAlt = true; }
            w.fin.set(h);
        } else if ((!w.hasAlt || cost < w.alt.cost) && (diverge(w.fin, h) < w.fin.n)) {
            w.alt.set(h);
            w.hasAlt = true;
        }
    }

    /** 다음 단계로 넘길 길을 넣는다(꽉 차면 가장 나쁜 것과 바꿈, 같은 자리로 온 길은 싼 것만). */
    private static Hyp slot(Work w, double cost, int c, int i, int d) {
        int width = Math.min(BEAM_W, BEAM_MAX), worst = 0;
        for (int k = 0; k < w.nNext; k++) {
            Hyp h = w.next[k];
            if (h.u.c == c && h.u.i == i && h.u.dir == d) return cost < h.cost ? h : null;
            if (h.cost > w.next[worst].cost) worst = k;
        }
        if (w.nNext < width) return w.next[w.nNext++];
        return cost < w.next[worst].cost ? w.next[worst] : null;
    }

    /**
     * 1.0.156: 출발 후보마다 회전 목록을 따라가며 맞는 갈림길을 모두 이어 보고, 점수 합이 가장 좋은 길(w.fin)과
     * 뚜렷이 다른데 점수가 비슷한 길(w.alt, 있으면 hasAlt)을 남긴다.
     */
    private static boolean beamSearch(Graph g, Work w, double mpu, float heading, Turn[] list,
            double limit, int firstM, double bestSeed, int prevFirstTurnRoadId, boolean skip) {
        w.beamInit();
        w.hasFin = w.hasAlt = false;
        w.nCur = 0;
        for (int s = 0; s < w.nSeed && w.nCur < BEAM_MAX - 1; s++) {
            double gap = w.seedS[s] - bestSeed;
            if (gap > (skip ? BEAM_SKIP_GAP : BEAM_SEED_GAP)) continue;
            Hyp h = w.cur[w.nCur++];
            int c = w.seedC[s], i = w.seedI[s];
            int[] p = g.P[c];
            startAt(g, h.u, c, i, w.seedD[s], p[i * 2] + w.seedT[s] * (p[i * 2 + 2] - p[i * 2]), p[i * 2 + 1] + w.seedT[s] * (p[i * 2 + 3] - p[i * 2 + 1]));
            h.cost = gap * BEAM_SEED;
            h.base = 0;
            h.k = skip ? 1 : 0;
            h.forks = h.steps = h.n = 0;
            h.seed = s;
            h.complete = h.edge = false;
            // 방금 첫 회전을 지났는데 순정 안내가 아직 안 바뀐 경우: 첫 회전을 빼고 다음 회전부터 맞춰 본다
            if (!skip && gap <= 0 && firstM <= BEAM_PASSED_M && list.length > 1 && list[1].inAngle >= 0 && isTurn(list[0].kind)
                    && Math.abs(angleDiff(heading, list[1].inAngle)) <= 25f
                    && (list[0].inAngle < 0 || Math.abs(angleDiff(heading, list[0].inAngle)) > 35f)) {
                Hyp q = w.cur[w.nCur++];
                q.set(h);
                q.k = 1;
                q.cost += BEAM_PASSED;
            }
        }
        for (int level = 0; level <= list.length && w.nCur > 0; level++) {
            w.nNext = 0;
            for (int a = 0; a < w.nCur; a++) {
                if (w.cur[a].k > level) {   // 첫 회전을 이미 지난 가설: 다음 단계에서
                    Hyp o = w.cur[a], q = slot(w, o.cost, o.u.c, o.u.i, o.u.dir);
                    if (q != null) q.set(o);
                    continue;
                }
                w.nWork = 1;
                w.work[0].set(w.cur[a]);
                for (int j = 0; j < w.nWork; j++) expand(g, w, w.work[j], mpu, list, limit, firstM, prevFirstTurnRoadId);
            }
            Hyp[] tmp = w.cur;
            w.cur = w.next;
            w.next = tmp;
            w.nCur = w.nNext;
        }
        if (w.hasAlt && w.alt.cost - w.fin.cost >= BEAM_MARGIN) w.hasAlt = false;
        return w.hasFin;
    }

    private static boolean isTurn(int kind) {
        return kind != MapMotionView.TURN_DEST && kind != MapMotionView.TURN_OTHER && kind != MapMotionView.TURN_NONE && kind != MapMotionView.TURN_STRAIGHT;
    }

    /** 길 하나를 다음 회전까지 걷게 한다: 맞는 갈림길마다 다음 단계 길을, 비슷하게 곧은 갈래마다 같은 단계 길을 만든다. */
    private static void expand(Graph g, Work w, Hyp h, double mpu, Turn[] list, double limit, int firstM, int prevFirstTurnRoadId) {
        while (h.k < list.length && list[h.k].kind == MapMotionView.TURN_STRAIGHT) {
            h.base += Math.max(0, h.k == 0 ? firstM : list[h.k].meters);
            h.k++;
        }
        if (h.k >= list.length) { finish(w, h, h.cost, true); return; }
        Turn t = list[h.k];
        double want = h.base + Math.max(0, h.k == 0 ? firstM : t.meters);
        if (want > limit || !isTurn(t.kind)) { finish(w, h, h.cost, true); return; }
        Turn nextTurn = h.k + 1 < list.length ? list[h.k + 1] : null;
        int cls = g.CLS[h.u.c];
        double before = (cls <= 2 ? 45 : cls <= 4 ? 35 : 28) + BEAM_EARLY, after = cls <= 2 ? 60 : cls <= 4 ? 50 : 42;
        double hi = Math.min(MAX_M, want + after), ext = t.inAngle >= 0 ? Math.min(MAX_M, want + Math.min(85, after + BEAM_EXT)) : hi;
        int prefer = h.k == 0 ? prevFirstTurnRoadId : -1;
        boolean found = false;
        Cur v = h.u;
        for (int guard = 0; guard < 3000; guard++) {
            double at = v.walked + distToNext(g, v, mpu);
            if (at > ext) break;
            arrive(g, v, mpu, null);
            h.steps++;
            if (g.outside(v.px, v.py)) {
                if (found || at > want + 15) break;
                h.edge = true;
                int more = 0;
                for (int k = h.k; k < list.length; k++) if (isTurn(list[k].kind)) more++;
                finish(w, h, h.cost + BEAM_EDGE * more, true);
                h.edge = false;
                return;
            }
            if (at >= want - before && h.n < DEC_MAX) {
                w.nc = 0;
                scoreJunction(g, w, v, mpu, want, t, nextTurn, prefer, false, at > hi ? 25f : 75f, h.steps);
                for (int i = 0; i < w.nc; i++) {
                    Choice c = w.pool[i];
                    double cost = h.cost + c.score;
                    found = true;
                    Hyp q = slot(w, cost, c.oc, c.ni, c.od);
                    if (q == null) continue;
                    q.set(h);
                    q.cost = cost;
                    q.decide(c.oc, c.ni, c.od, h.k, c.outH);
                    q.u.floor = q.u.hn - 1;
                    q.k = h.k + 1;
                    q.base = v.walked;
                    q.forks = 0;
                }
            }
            int fc = v.c, fi = v.i, fd = v.dir;
            boolean go = follow(g, v, mpu, LAYER_NONE);
            if (h.forks < BEAM_FORKS && h.n < DEC_MAX - 1 && at < want + after && (!go || v.forked)) forkOff(g, w, h, mpu, fc, fi, fd, go);
            if (!go) break;
        }
        if (!found) finish(w, h, h.cost + BEAM_MISS, false);
    }

    /** follow 가 고르지 않은 다른 곧은 갈래(±FORK_DEG)도 따로 들고 간다. (fc, fi, fd) = follow 전 자리. */
    private static void forkOff(Graph g, Work w, Hyp h, double mpu, int fc, int fi, int fd, boolean went) {
        Cur v = h.u;
        int gc = went ? v.c : -1, gi = v.i;
        int[] p = g.P[fc];
        long key = ((long) p[fi * 2] << 32) ^ (p[fi * 2 + 1] & 0xFFFFFFFFL);
        int[] refs = g.refsAt(key);
        if (refs == null) return;
        float inH = inBearing(v, mpu);
        for (int r = 0; r < refs.length; r += 2) {
            int oc = refs[r], oi = refs[r + 1];
            if (g.CLS[oc] >= 6 || g.isTurnRestricted(g.ID[fc], key, g.ID[oc])) continue;
            for (int od = 1; od >= -1; od -= 2) {
                int ni = oi + od;
                if (ni < 0 || ni >= g.P[oc].length / 2 || od < 0 && g.OW[oc]) continue;
                if (oc == fc && ni == fi - fd || oc == gc && ni == gi) continue;
                float outH = outBearing(g, v.px, v.py, oc, ni, od, mpu);
                float a = Math.abs(angleDiff(outH, inH));
                if (a > (went ? FORK_DEG : 100f)) continue;
                if (w.nWork >= WORK_MAX) return;
                Hyp q = w.work[w.nWork++];
                q.set(h);
                q.cost = h.cost + BEAM_FORK + a * 0.2 + Math.max(0, g.CLS[oc] - g.CLS[fc]) * 4;
                q.decide(oc, ni, od, -1, outH);
                q.forks = h.forks + 1;
            }
        }
    }

    /** "k/n 이유" 문자열: 자주 나오는 꼴(n ≤ 7)은 한 번 만들어 두고 다시 쓴다. */
    private static final String[] WHY = {"end", "far", "dest", "other", "stuck", "no-match", "ambig", "name", "follow"};
    private static final String[][][] STOP_TEXT = new String[8][8][WHY.length];

    static String stopText(int k, int n, String why) {
        int wi = -1;
        for (int i = 0; i < WHY.length; i++) if (WHY[i] == why) { wi = i; break; }
        if (wi < 0 || k < 0 || n < 0 || k >= 8 || n >= 8) return k + "/" + n + " " + why;
        synchronized (STOP_TEXT) {
            String s = STOP_TEXT[k][n][wi];
            if (s == null) STOP_TEXT[k][n][wi] = s = k + "/" + n + " " + why;
            return s;
        }
    }

    private static final class Choice {
        int steps, oc, ni, od;
        double score, walked;
        float outH;
        boolean named;
    }

    /** 다음 점(u.c, u.i)으로 간다(점을 찍고 걸은 거리를 더함). */
    private static void arrive(Graph g, Cur u, double mpu, Out out) {
        int[] p = g.P[u.c];
        double vx = p[u.i * 2], vy = p[u.i * 2 + 1];
        u.walked += hyp(vx - u.px, vy - u.py) * mpu;
        u.px = vx;
        u.py = vy;
        u.remember(vx, vy);
        if (out != null) out.add(vx, vy);
    }

    private static double distToNext(Graph g, Cur u, double mpu) {
        int[] p = g.P[u.c];
        return hyp(p[u.i * 2] - u.px, p[u.i * 2 + 1] - u.py) * mpu;
    }

    /** 지금 점에서 들어온 방위(뒤로 CHORD_M 쯤 떨어진 지난 점 기준). */
    private static float inBearing(Cur u, double mpu) {
        int j = u.hn - 2;
        int lo = u.floor > 0 ? u.floor : 0;
        while (j > lo && hyp(u.px - u.hx[j], u.py - u.hy[j]) * mpu < CHORD_M) j--;
        if (j < 0) return 0;
        return bearing(u.hx[j], u.hy[j], u.px, u.py);
    }

    /** (oc 조각, ni 점) 쪽으로 od 방향으로 CHORD_M 쯤 간 점까지의 방위. */
    private static float outBearing(Graph g, double vx, double vy, int oc, int ni, int od, double mpu) {
        int[] q = g.P[oc];
        int j = ni;
        while (j + od >= 0 && j + od < q.length / 2 && hyp(q[j * 2] - vx, q[j * 2 + 1] - vy) * mpu < CHORD_M) j += od;
        return bearing(vx, vy, q[j * 2], q[j * 2 + 1]);
    }

    /** 갈림길에서 이어지는 길을 고른다(가장 곧고 이름·등급·층·본선/램프·차로 수가 같은 쪽, 회전 금지 회피). */
    private static boolean follow(Graph g, Cur u, double mpu, int preferLayer) {
        int[] p = g.P[u.c];
        long key = ((long) p[u.i * 2] << 32) ^ (p[u.i * 2 + 1] & 0xFFFFFFFFL);
        int[] refs = g.refsAt(key);
        if (refs == null) return false;
        float inH = inBearing(u, mpu);
        String curName = g.NM[u.c];
        int curCls = g.CLS[u.c];
        int curLayer = g.layerOf(u.c);
        int curId = g.ID[u.c];
        boolean curLink = Map2dData.isLink(g.FL[u.c]);
        int curLanes = Map2dData.dirLanes(g.FL[u.c]);
        int bc = -1, bi = -1, bd = 0, options = 0, nearStraight = 0, nearMain = 0;
        float bestAbs = 999, bestA = 999;
        // 회전 금지 안전 폴백(합법 갈래가 아예 없을 때만 사용)
        int rbc = -1, rbi = -1, rbd = 0;
        float rBestAbs = 999, rBestA = 999;
        for (int r = 0; r < refs.length; r += 2) {
            int oc = refs[r], oi = refs[r + 1];
            int[] q = g.P[oc];
            boolean oLink = Map2dData.isLink(g.FL[oc]);
            int oLanes = Map2dData.dirLanes(g.FL[oc]);
            boolean restricted = g.isTurnRestricted(curId, key, g.ID[oc]);
            for (int od = 1; od >= -1; od -= 2) {
                int ni = oi + od;
                if (ni < 0 || ni >= q.length / 2) continue;
                if (od < 0 && g.OW[oc]) continue;
                if (oc == u.c && ni == u.i - u.dir) continue;   // 온 길로 되돌아가기
                float a = angleDiff(outBearing(g, u.px, u.py, oc, ni, od, mpu), inH);
                if (Math.abs(a) > 150) continue;   // 되돌아가는 쪽(분리 도로 반대편 등)은 갈래로 치지 않는다
                int oLayer = g.layerOf(oc);
                float layerCost;
                if (preferLayer != LAYER_NONE) {
                    layerCost = oLayer == preferLayer ? -28f : (oLayer != LAYER_NONE ? 18f : 0f);
                } else {
                    layerCost = oLayer == curLayer ? 0f : 8f;
                }
                // 본선 직진 중 IC 진출로(F_LINK)로 빠지지 않게 비용 부여, 차로 수 급변 시 본선 유지
                float linkCost = (!curLink && oLink) ? FOLLOW_LINK_PEN : 0f;
                float laneCost = (curLanes > 0 && oLanes > 0) ? Math.min(12f, Math.abs(curLanes - oLanes) * FOLLOW_LANE_WEIGHT) : 0f;
                float abs = Math.abs(a)
                    + (curName.length() > 0 && curName.equals(g.NM[oc]) ? 0 : 12)
                    + Math.abs(curCls - g.CLS[oc]) * 4
                    + layerCost + linkCost + laneCost;
                if (restricted) {
                    if (abs < rBestAbs) { rBestAbs = abs; rBestA = a; rbc = oc; rbi = ni; rbd = od; }
                    continue;
                }
                options++;
                if (Math.abs(a) <= FORK_DEG && g.CLS[oc] < 6) {
                    nearStraight++;
                    if (!oLink) nearMain++;
                }
                if (abs < bestAbs) { bestAbs = abs; bestA = a; bc = oc; bi = ni; bd = od; }
            }
        }
        if (bc < 0 && rbc >= 0 && !REST_HARD_SKIP) {
            bc = rbc; bi = rbi; bd = rbd; bestA = rBestA; options = 1;
        }
        // 갈래가 하나뿐이면(갈림길 아님) 급하게 굽어도 따라간다. 갈림길에서 70도 넘게 꺾어야 하면 애매해서 멈춘다.
        if (bc < 0 || Math.abs(bestA) >= (options == 1 ? 160 : 70)) return false;
        u.forked = nearStraight >= 2;
        u.c = bc;
        u.i = bi;
        u.dir = bd;
        return true;
    }

    /**
     * 1.0.75: 회전 정보 없이 지금 길을 따라 limit(m) 까지 걷는다. 교차로에서는 이어지는 길이 확실할 때만 지나간다:
     * 같은 이름·거의 직진(25도 안)이고 다른 갈래가 모두 지금 길보다 작은 길(골목·주차장 통로)일 때. 아니면 그 교차로에서 멈춘다
     * (순정이 회전을 아직 안 알려 줬으니 거기서 꺾을 수도 있다 — 틀린 길을 그리지 않게).
     */
    private static void followUntilJunction(Graph g, Cur u, double mpu, double limit, Out out) {
        for (int guard = 0; guard < 3000; guard++) {
            if (u.walked >= limit) return;
            if (u.walked + distToNext(g, u, mpu) >= limit) {
                advanceTo(g, u, mpu, limit, out, LAYER_NONE);
                return;
            }
            arrive(g, u, mpu, out);
            if (!clearContinuation(g, u, mpu)) return;
            if (!follow(g, u, mpu, LAYER_NONE)) return;
        }
    }

    /** 지금 점에서 이어 갈 길이 하나로 확실한가(갈림길이 아니거나, 같은 이름 직진 + 나머지는 더 작은 길). */
    private static boolean clearContinuation(Graph g, Cur u, double mpu) {
        int[] p = g.P[u.c];
        long key = ((long) p[u.i * 2] << 32) ^ (p[u.i * 2 + 1] & 0xFFFFFFFFL);
        int[] refs = g.refsAt(key);
        if (refs == null) return false;
        float inH = inBearing(u, mpu);
        String curName = g.NM[u.c];
        int curCls = g.CLS[u.c];
        int curId = g.ID[u.c];
        int options = 0, straight = 0;
        boolean sideBig = false;
        for (int r = 0; r < refs.length; r += 2) {
            int oc = refs[r], oi = refs[r + 1];
            if (g.isTurnRestricted(curId, key, g.ID[oc])) continue;
            int[] q = g.P[oc];
            for (int od = 1; od >= -1; od -= 2) {
                int ni = oi + od;
                if (ni < 0 || ni >= q.length / 2) continue;
                if (od < 0 && g.OW[oc]) continue;
                if (oc == u.c && ni == u.i - u.dir) continue;
                float a = angleDiff(outBearing(g, u.px, u.py, oc, ni, od, mpu), inH);
                if (Math.abs(a) > 150) continue;
                options++;
                boolean same = curName.length() > 0 && curName.equals(g.NM[oc]) || oc == u.c;
                if (same && Math.abs(a) <= 25) straight++;
                else if (g.CLS[oc] <= curCls) sideBig = true;   // 같거나 큰 길로 갈라짐 → 순정이 거기서 꺾을 수 있다
            }
        }
        if (options <= 1) return true;
        return straight == 1 && !sideBig;
    }

    /** target(m) 까지 이어진 길로 걷고 끝점을 찍는다. 도중에 길이 끊기면 false. */
    private static boolean advanceTo(Graph g, Cur u, double mpu, double target, Out out, int preferLayer) {
        for (int guard = 0; guard < 3000; guard++) {
            if (u.walked >= target) return true;
            double d = distToNext(g, u, mpu);
            if (u.walked + d >= target) {
                int[] p = g.P[u.c];
                double f = d <= 0 ? 0 : (target - u.walked) / d;
                double x = u.px + (p[u.i * 2] - u.px) * f, y = u.py + (p[u.i * 2 + 1] - u.py) * f;
                u.px = x;
                u.py = y;
                u.walked = target;
                out.add(x, y);
                return true;
            }
            arrive(g, u, mpu, out);
            if (!follow(g, u, mpu, preferLayer)) return false;
            if (u.forked && u.forkMark < 0) u.forkMark = out.n;
        }
        return false;
    }

    /** 다음 점이 lo(m) 이상이 될 때까지 점 단위로 걷는다(회전 창 앞까지). 길이 끊기면 false. */
    private static boolean advanceVertexUntil(Graph g, Cur u, double mpu, double lo, Out out) {
        for (int guard = 0; guard < 3000; guard++) {
            if (u.walked + distToNext(g, u, mpu) >= lo) return true;
            arrive(g, u, mpu, out);
            if (!follow(g, u, mpu, LAYER_NONE)) return false;
            if (u.forked && u.forkMark < 0) u.forkMark = out.n;
        }
        return false;
    }

    /** 지금 점(v)이 갈림길이면 t 에 맞는 꺾는 길을 모두 채점해 w.pool 에 넣는다. */
    private static void scoreJunction(Graph g, Work w, Cur v, double mpu, double want,
            Turn t, Turn nextTurn, int preferRoadId, boolean relax, float maxInErr, int steps) {
        int[] p = g.P[v.c];
        long key = ((long) p[v.i * 2] << 32) ^ (p[v.i * 2 + 1] & 0xFFFFFFFFL);
        int[] refs = g.refsAt(key);
        if (refs == null || refs.length <= 2) return;   // 조각 이음매만 있는 점은 건너뜀
        int kind = t.kind;
        float wantAngle = turnDegrees(kind);
        String wantName = t.nameNorm;
        boolean wantRoadName = t.roadName;
        boolean hasNextAngle = nextTurn != null && nextTurn.inAngle >= 0 && nextTurn.meters > 0 && nextTurn.meters <= 450;
        double nextWeight = hasNextAngle ? Math.max(0.05, 0.35 * (1.0 - nextTurn.meters / 500.0)) : 0.0;
        float inH = inBearing(v, mpu);
        float inErr = t.inAngle >= 0 ? Math.abs(angleDiff(inH, t.inAngle)) : -1f;
        // 진입 방위 자체가 순정 angle1 과 허용치를 넘게 다르면 이미 엉뚱한 방향에서 들어온 교차로
        if (inErr < 0 || inErr <= maxInErr) {
            int curCls = g.CLS[v.c];
            int curLayer = g.layerOf(v.c);
            int curId = g.ID[v.c];
            boolean curLink = Map2dData.isLink(g.FL[v.c]);
            for (int r = 0; r < refs.length; r += 2) {
                int oc = refs[r], oi = refs[r + 1];
                boolean restricted = g.isTurnRestricted(curId, key, g.ID[oc]);
                if (restricted && REST_HARD_SKIP) continue;
                int[] q = g.P[oc];
                boolean oLink = Map2dData.isLink(g.FL[oc]);
                int oLanes = Map2dData.dirLanes(g.FL[oc]);
                for (int od = 1; od >= -1; od -= 2) {
                    int ni = oi + od;
                    if (ni < 0 || ni >= q.length / 2) continue;
                    if (od < 0 && g.OW[oc]) continue;
                    if (oc == v.c && ni == v.i - v.dir) continue;
                    float outH = outBearing(g, v.px, v.py, oc, ni, od, mpu);
                    float a = angleDiff(outH, inH);
                    boolean named = wantName.length() > 0 && nameMatchNorm(wantName, g.NMN[oc]);
                    float slack = named || relax ? 15 : 0;   // 이름이 맞거나 다시 찾을 때는 각도를 조금 더 너그럽게
                    boolean match;
                    if (kind == MapMotionView.TURN_UTURN) match = Math.abs(a) > 120;
                    else if (kind == MapMotionView.TURN_KEEP_LEFT) match = a < -4 && a > -75 - slack;
                    else if (kind == MapMotionView.TURN_KEEP_RIGHT) match = a > 4 && a < 75 + slack;
                    else if (kind == MapMotionView.TURN_LEFT) match = a < -TURN_MIN_DEG + slack && a > -150;
                    else if (kind == MapMotionView.TURN_RIGHT) match = a > TURN_MIN_DEG - slack && a < 150;
                    else match = false;
                    if (!match) continue;
                    int oCls = g.CLS[oc];
                    int oLayer = g.layerOf(oc);
                    double score = Math.abs(angleDiff(a, wantAngle)) * 0.4
                        + Math.abs(v.walked - want) * 0.8
                        + (named ? -40 : 0)                        // 순정 '회전 뒤 도로 이름'과 같음(맞을 때만 가산)
                        + (wantRoadName && g.NMROAD[oc] && !named ? 35 : 0)
                        + (oCls >= 6 ? 30 : 0)                     // 주차장·건물 진입로(service)
                        + Math.max(0, oCls - curCls) * 4;          // 큰 길에서 작은 길로
                    if (restricted) score += REST_PENALTY;         // 회전 금지 교차로·갈래 강패널티
                    // IC/JC 분기(KEEP_LEFT/RIGHT) 시 본선→진출입로(F_LINK) 가산
                    if ((kind == MapMotionView.TURN_KEEP_LEFT || kind == MapMotionView.TURN_KEEP_RIGHT) && !curLink && oLink) {
                        score -= SCAN_LINK_KEEP_BONUS;
                    }
                    // 큰길에서 1차로 보조/측도로 빠지는 오탐 억제(이름 일치 시 제외)
                    if (!named && SCAN_NARROW_PEN > 0 && curCls <= 2 && oCls >= 4 && oLanes == 1) score += SCAN_NARROW_PEN;
                    if (inErr >= 0) score += inErr * 0.35;         // 1번 회전 진입 방위(angle1) 일치도
                            if (t.outAngle >= 0) {
                                float outErr = Math.abs(angleDiff(outH, t.outAngle));
                                score += outErr * 0.55;                    // 1.0.144: 순정 진출 방위(outAngle) 직접 일치도
                                if (!named && kind != MapMotionView.TURN_UTURN && outErr > 55f) score += 50;
                            }
                    if (hasNextAngle) {
                        float nextErr = Math.abs(angleDiff(outH, nextTurn.inAngle));
                        score += nextErr * nextWeight;             // 2번 회전 진입 방위(angle2) 간접 검증
                        if (nextTurn.meters <= 150 && nextErr > 110f) score += 40;
                    }
                    if (t.layerHint != LAYER_NONE) {
                        score += oLayer == t.layerHint ? -25 : (oLayer != LAYER_NONE ? 15 : 6);
                    } else if (oLayer != curLayer) {
                        score += 6;
                    }
                    if (preferRoadId >= 0 && g.ID[oc] == preferRoadId) score -= 6;
                    Choice ch = w.obtain();
                    ch.steps = steps;
                    ch.oc = oc;
                    ch.ni = ni;
                    ch.od = od;
                    ch.score = score;
                    ch.walked = v.walked;
                    ch.outH = outH;
                    ch.named = named;
                }
            }
        }
    }

    /** 회전 창 안 갈림길을 모두 보고 가장 맞는 꺾는 길 + 확신도 마진 판정(답은 w.best·w.ambiguous). 없으면 false. */
    private static boolean scanWindow(Graph g, Work w, Cur v, double mpu, double want, double hi,
            Turn t, Turn nextTurn, int preferRoadId, boolean relax, float maxInErr) {
        w.nc = 0;
        w.best = null;
        w.ambiguous = false;
        for (int steps = 1; steps < 400; steps++) {
            if (v.walked + distToNext(g, v, mpu) > hi) break;
            arrive(g, v, mpu, null);
            scoreJunction(g, w, v, mpu, want, t, nextTurn, preferRoadId, relax, maxInErr, steps);
            if (!follow(g, v, mpu, LAYER_NONE)) break;
        }
        if (w.nc == 0) return false;
        Choice[] cands = w.pool;
        Choice best = cands[0];
        for (int i = 1; i < w.nc; i++) if (cands[i].score < best.score) best = cands[i];
        // 별개 갈래(다른 교차로 15 m 이상 차이 또는 진행 방향 25도 이상 차이) 중 2등과 점수 마진 확인
        Choice second = null;
        for (int i = 0; i < w.nc; i++) {
            Choice c = cands[i];
            if (c == best) continue;
            boolean distinct = Math.abs(c.walked - best.walked) > 15.0
                || Math.abs(angleDiff(c.outH, best.outH)) > 25f;
            if (!distinct) continue;
            if (second == null || c.score < second.score) second = c;
        }
        w.best = best;
        w.ambiguous = !best.named && second != null
            && (second.score - best.score) < AMBIG_MARGIN
            && best.score > AMBIG_SCORE_FLOOR;
        return true;
    }

    /** 한국 도로 이름 꼴(…로, …길, …대로, …번길, 고속도로)인가. */
    static boolean isRoadName(String s) {
        return isRoadNameNorm(norm(s));
    }

    /** isRoadName 의 공백 이미 뺀 판. */
    static boolean isRoadNameNorm(String n) {
        if (n.length() < 2) return false;
        char last = n.charAt(n.length() - 1);
        return last == '로' || last == '길' || n.endsWith("고속도로") || n.endsWith("도로");
    }

    /** 이름 비교용: 공백 없앰. */
    static String norm(String s) {
        if (s == null) return "";
        boolean ws = false;
        for (int i = 0; i < s.length() && !ws; i++) ws = Character.isWhitespace(s.charAt(i));
        if (!ws) return s;   // 공백 없으면 그대로(새 문자열 안 만듦)
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) if (!Character.isWhitespace(s.charAt(i))) b.append(s.charAt(i));
        return b.toString();
    }

    /** 순정 dn(방면·도로 이름)과 OSM 도로 이름이 같은 길인가(공백 무시, 한쪽이 다른 쪽을 품으면 같음, 2글자 이상). */
    static boolean nameMatch(String wantNorm, String osmName) {
        return nameMatchNorm(wantNorm, norm(osmName));
    }

    /** nameMatch 의 OSM 이름도 공백 이미 뺀 판. */
    static boolean nameMatchNorm(String wantNorm, String o) {
        if (o.length() < 2 || wantNorm.length() < 2) return false;
        return o.equals(wantNorm) || (o.length() >= 3 && wantNorm.indexOf(o) >= 0) || (wantNorm.length() >= 3 && o.indexOf(wantNorm) >= 0);
    }

    /**
     * 1.0.156: 회전 직전·직후에는 순정 안내가 실제보다 일찍/늦게 바뀐다. 차가 직전 선 위에 있으면 그 선을 지킨다.
     *  - 늦음(list == prevList): 첫 회전을 막 지나 HOLD_AFTER_M 안인데 안내가 그대로다.
     *  - 이름(안내가 다음 회전으로 넘어감): 아직 첫 회전 앞 HOLD_BEFORE_M 안이다.
     * 객체를 만들지 않는다.
     */
    static double HOLD_AFTER_M = 80, HOLD_BEFORE_M = 45, HOLD_ON_LINE_M = 15;

    static boolean holdAtTurn(Result prev, double pcx, double pcy, Turn[] prevList, Turn[] list, double x, double y, float heading, double mpu) {
        if (prev == null || prev.turnPt < 0 || prevList == null || list == null || prev.pts.length < 4) return false;
        boolean same = sameTurns(prevList, 0, list);
        if (!same && !sameTurns(prevList, 1, list)) return false;
        float[] p = prev.pts;
        double px = x - pcx, py = y - pcy, best = Double.MAX_VALUE, along = 0, at = 0, turnAt = 0;
        float segH = 0;
        for (int i = 0; i + 3 < p.length; i += 2) {
            if (i / 2 == prev.turnPt) turnAt = at;
            double ax = p[i], ay = p[i + 1], dx = p[i + 2] - ax, dy = p[i + 3] - ay, dd = dx * dx + dy * dy;
            double len = Math.sqrt(dd);
            double t = dd <= 0 ? 0 : ((px - ax) * dx + (py - ay) * dy) / dd;
            t = t < 0 ? 0 : t > 1 ? 1 : t;
            double d = hyp(ax + t * dx - px, ay + t * dy - py);
            if (d < best) {
                best = d;
                along = at + t * len;
                if (dd > 0) segH = bearing(ax, ay, ax + dx, ay + dy);
            }
            at += len;
        }
        if (prev.turnPt * 2 + 3 >= p.length) return false;   // 회전 뒤 선이 없으면 지킬 것도 없다
        double past = (along - turnAt) * mpu;
        if (best * mpu > HOLD_ON_LINE_M) return false;
        if (same) return past >= 0 && past <= HOLD_AFTER_M && (at - along) * mpu >= 30 && Math.abs(angleDiff(segH, heading)) <= 50f;
        return past < 0 && past >= -HOLD_BEFORE_M;
    }

    /** 1.0.156: 끝까지 이어진 선 위를 그대로 달리는 중이면 KEEP_MS 동안 다시 계산하지 않는다(여러 길 맞추기는 하나씩 찾기보다 무겁다). */
    static long KEEP_MS = 3000;

    static boolean keepLine(Result prev, double pcx, double pcy, boolean sameList, long ageMs, double x, double y, double mpu) {
        return sameList && ageMs < KEEP_MS && linked(prev) && prev.stopWhy != "follow" && prev.stopWhy != "name"
            && distanceToRoute(prev, pcx, pcy, x, y, mpu) <= 8;
    }

    /** b 가 a 의 from 번째부터와 같은 회전들인가(첫 회전 m 는 줄어드니 보지 않는다). */
    private static boolean sameTurns(Turn[] a, int from, Turn[] b) {
        int n = Math.min(a.length - from, b.length);
        if (n <= 0) return false;
        for (int i = 0; i < n; i++) {
            Turn p = a[from + i], q = b[i];
            if (p.kind != q.kind || p.inAngle != q.inAngle || !p.name.equals(q.name)) return false;
            if (i > 0 && Math.abs(p.meters - q.meters) > 3) return false;
        }
        return true;
    }

    /**
     * 1.0.93: 현재 위치 (x, y)에서 기존 경로선(r.pts, 기준점 routeCx/routeCy)까지의 최단 거리(m).
     * UI 스레드 호출, 객체 생성 0. 경로 이탈(off-route) 판정에 사용한다.
     */
    static double distanceToRoute(Result r, double routeCx, double routeCy, double x, double y, double mpu) {
        if (r == null || r.pts == null || r.pts.length < 4) return Double.MAX_VALUE;
        float[] pts = r.pts;
        double px = x - routeCx, py = y - routeCy;
        double bestD2 = Double.MAX_VALUE;
        for (int i = 0; i + 3 < pts.length; i += 2) {
            double ax = pts[i], ay = pts[i + 1], bx = pts[i + 2], by = pts[i + 3];
            double dx = bx - ax, dy = by - ay, dd = dx * dx + dy * dy;
            double t = dd > 0 ? ((px - ax) * dx + (py - ay) * dy) / dd : 0;
            if (t < 0) t = 0;
            else if (t > 1) t = 1;
            double ex = ax + t * dx - px, ey = ay + t * dy - py;
            double d2 = ex * ex + ey * ey;
            if (d2 < bestD2) bestD2 = d2;
        }
        return bestD2 == Double.MAX_VALUE ? Double.MAX_VALUE : Math.sqrt(bestD2) * mpu;
    }

    /**
     * 1.0.157: 앞쪽은 순정 회전 안내를 따라간 가까운 선, 그 뒤는 목적지까지 찾은 선. 가까운 선이 차 앞쪽에서 더 정확하고
     * 목적지 선은 멀리까지 이어진다. 가까운 선 끝이 목적지 선 위(15 m 안)에 있고 방향이 같을 때만 잇는다. 아니면 null.
     * 결과는 plan 의 원점 기준 좌표. joined[0] = 가까운 선에서 온 점 수, joined[1] = 이어지는 plan 의 첫 점 번호.
     */
    static float[] joinLines(float[] near, double nox, double noy, float[] plan, double pox, double poy, double mpu, int[] joined) {
        if (near == null || plan == null || near.length < 4 || plan.length < 4) return null;
        int n = near.length / 2, m = plan.length / 2;
        double ex = near[n * 2 - 2] + nox - pox, ey = near[n * 2 - 1] + noy - poy;
        int at = nearestSeg(plan, m, ex, ey);
        double ax = plan[at * 2], ay = plan[at * 2 + 1], dx = plan[at * 2 + 2] - ax, dy = plan[at * 2 + 3] - ay, dd = dx * dx + dy * dy;
        double t = dd <= 0 ? 0 : ((ex - ax) * dx + (ey - ay) * dy) / dd;
        t = t < 0 ? 0 : t > 1 ? 1 : t;
        if (hyp(ax + t * dx - ex, ay + t * dy - ey) * mpu > AGREE_OFF_M) return null;
        int back = n - 2;
        while (back > 0 && hyp(near[back * 2] - near[n * 2 - 2], near[back * 2 + 1] - near[n * 2 - 1]) * mpu < 8) back--;
        float inH = bearing(near[back * 2], near[back * 2 + 1], near[n * 2 - 2], near[n * 2 - 1]);
        if (Math.abs(angleDiff(bearing(ax, ay, plan[at * 2 + 2], plan[at * 2 + 3]), inH)) > 45) return null;
        float[] out = new float[(n + m - at - 1) * 2];
        for (int i = 0; i < n; i++) {
            out[i * 2] = (float) (near[i * 2] + nox - pox);
            out[i * 2 + 1] = (float) (near[i * 2 + 1] + noy - poy);
        }
        System.arraycopy(plan, (at + 1) * 2, out, n * 2, (m - at - 1) * 2);
        joined[0] = n;
        joined[1] = at + 1;
        return out;
    }

    /** 1.0.154: 차 바로 앞 이만큼(m)에서 두 안내선을 견준다. / 이만큼 벌어지면 다른 길. */
    static double AGREE_AHEAD_M = 600, AGREE_OFF_M = 15;

    /**
     * 1.0.154: 목적지까지 직접 찾은 선(plan)이 순정 회전 안내를 따라간 선(near)과 차 바로 앞에서 다른 길로 가나.
     * 둘이 갈리면 거의 늘 plan 이 틀렸다(PC LineSim: 옆 골목으로 샌 시간의 약 90% 에서 near 는 맞음). near 를 25 m 간격으로
     * 걸으며 plan 에서 AGREE_OFF_M 넘게 벗어난 자리가 이어서 둘이면 참. 객체를 만들지 않는다. 1초에 한 번.
     */
    static boolean leavesNearLine(float[] near, double nox, double noy, float[] plan, double pox, double poy,
            double x, double y, double mpu) {
        if (near == null || plan == null || near.length < 4 || plan.length < 4) return false;
        int n = near.length / 2, m = plan.length / 2;
        int ni = nearestSeg(near, n, x - nox, y - noy), pi = nearestSeg(plan, m, x - pox, y - poy);
        // plan 은 차 앞 AGREE_AHEAD_M + 여유까지만 본다
        int pe = pi + 1;
        double acc = 0, cap = (AGREE_AHEAD_M + 150) / mpu;
        while (pe < m && acc < cap) {
            acc += hyp(plan[pe * 2] - plan[pe * 2 - 2], plan[pe * 2 + 1] - plan[pe * 2 - 1]);
            pe++;
        }
        double off = AGREE_OFF_M / mpu, off2 = off * off, step = 25 / mpu, left = AGREE_AHEAD_M / mpu, carry = 0;
        int run = 0;
        double ax = near[ni * 2], ay = near[ni * 2 + 1];
        {   // 차 자리부터
            double dx = near[ni * 2 + 2] - ax, dy = near[ni * 2 + 3] - ay, dd = dx * dx + dy * dy;
            double t = dd <= 0 ? 0 : ((x - nox - ax) * dx + (y - noy - ay) * dy) / dd;
            t = t < 0 ? 0 : t > 1 ? 1 : t;
            ax += t * dx;
            ay += t * dy;
        }
        for (int i = ni + 1; i < n && left > 0; i++) {
            double bx = near[i * 2], by = near[i * 2 + 1], len = hyp(bx - ax, by - ay), t = carry;
            for (; t <= len && t <= left; t += step) {
                double f = len <= 0 ? 0 : t / len, qx = ax + (bx - ax) * f + nox - pox, qy = ay + (by - ay) * f + noy - poy;
                boolean far = true;
                for (int j = pi; j + 1 < pe && far; j++) {
                    double cx = plan[j * 2], cy = plan[j * 2 + 1], ex = plan[j * 2 + 2] - cx, ey = plan[j * 2 + 3] - cy, ee = ex * ex + ey * ey;
                    double u = ee <= 0 ? 0 : ((qx - cx) * ex + (qy - cy) * ey) / ee;
                    u = u < 0 ? 0 : u > 1 ? 1 : u;
                    double gx = cx + u * ex - qx, gy = cy + u * ey - qy;
                    if (gx * gx + gy * gy <= off2) far = false;
                }
                run = far ? run + 1 : 0;
                if (run >= 2) return true;
            }
            carry = t - len;
            left -= len;
            ax = bx;
            ay = by;
        }
        return false;
    }

    private static int nearestSeg(float[] p, int n, double x, double y) {
        int best = 0;
        double bd = Double.MAX_VALUE;
        for (int i = 0; i + 1 < n; i++) {
            double ax = p[i * 2], ay = p[i * 2 + 1], dx = p[i * 2 + 2] - ax, dy = p[i * 2 + 3] - ay, dd = dx * dx + dy * dy;
            double t = dd <= 0 ? 0 : ((x - ax) * dx + (y - ay) * dy) / dd;
            t = t < 0 ? 0 : t > 1 ? 1 : t;
            double ex = ax + t * dx - x, ey = ay + t * dy - y, d = ex * ex + ey * ey;
            if (d < bd) { bd = d; best = i; }
        }
        return best;
    }

    /** Math.hypot 보다 빠른 길이(좌표가 작아 넘침 걱정 없음). */
    static double hyp(double dx, double dy) {
        return Math.sqrt(dx * dx + dy * dy);
    }

    private static float[] grow(float[] a) {
        float[] b = new float[a.length * 2];
        System.arraycopy(a, 0, b, 0, a.length);
        return b;
    }

    /** 단위 좌표(아래로 y 증가)에서 북쪽 0도·시계방향 방위각. */
    /** 1.0.60 도로 자석: 이 거리(m) 밖 도로엔 붙이지 않는다. */
    static final double SNAP_M = 28;
    /** 1.0.153: 도로 맞춤이 믿는 도로에서 경로선을 시작하게 하는 덤(m 상당). */
    static final double MATCHED_BONUS = 18;
    /**
     * 1.0.118: 직전에 붙은 조각 덤(m 상당). 5 → 7: 옆 평행 도로로 튀는 일이 줄었다(PC SnapSim 쏠림 5 m: 엉뚱한 도로 1.70 → 1.57%,
     * 튐 298 → 261번, 위치 오차 그대로). 9 는 조금 더 줄지만 진출로에서 큰길에 더 오래 붙어 있을 수 있어 7.
     */
    static final double SNAP_PREV_BONUS = 7.0;

    /**
     * 1.0.60 도로 자석(표시 전용 맵 매칭). (cx,cy) 둘레 SNAP_M 안에서 진행 방향과 맞는 도로 구간을 골라
     * out[0],out[1] = 그 구간 위 가장 가까운 점(단위 좌표), out[2] = 그 방향 도로 방위(0..360), out[3] = 거리(m) 를 넣는다.
     * 돌려줌: 붙은 조각 번호(그래프 안 순번), 없으면 -1. 경로선(trace)과 같은 도로를 고르도록 routeId(경로선 시작 도로 id)와
     * 직전에 붙은 조각(prevC)·같은 이름 도로에 덤을 준다(나란한 측도·고가 아래 길로 왔다 갔다 하지 않게).
     * useHeading=false(거의 멈춤: GPS 방향 믿기 어려움)면 방향은 보지 않는다. UI 스레드에서 1초에 한 번, 객체를 만들지 않는다.
     */
    static int snap(Graph g, double cx, double cy, float headingDeg, boolean useHeading, double mpu,
            int prevC, int routeId, double[] out) {
        if (g == null || !g.frozen || g.P == null) return -1;
        double maxD = SNAP_M / mpu;
        String prevName = prevC >= 0 && prevC < g.NMN.length ? g.NMN[prevC] : null;
        int prevCls = prevC >= 0 && prevC < g.CLS.length ? g.CLS[prevC] : -1;
        boolean hasPrev = prevC >= 0 && prevC < g.FL.length;
        boolean prevLink = hasPrev && Map2dData.isLink(g.FL[prevC]);
        int prevLanes = hasPrev ? Map2dData.dirLanes(g.FL[prevC]) : 0;
        int bestC = -1;
        double bestScore = Double.MAX_VALUE;
        final int nRoads = g.P.length;
        for (int c = 0; c < nRoads; c++) {
            if (cx < g.minX[c] - maxD || cx > g.maxX[c] + maxD || cy < g.minY[c] - maxD || cy > g.maxY[c] + maxD) continue;
            int[] p = g.P[c];
            int fl = g.FL[c];
            boolean curLink = Map2dData.isLink(fl);
            int curLanes = Map2dData.dirLanes(fl);
            double bonus = c == prevC ? SNAP_PREV_BONUS
                : prevName != null && prevName.length() > 0 && g.CLS[c] == prevCls && prevLink == curLink && prevName.equals(g.NMN[c]) ? 3.5 : 0.0;
            if (routeId >= 0 && g.ID[c] == routeId) bonus += 3.0;
            // 주차장·건물 통로(service)·보행로는 큰길 옆에 붙어 있어 GPS 오차로 잘못 붙기 쉽다
            double clsPen = g.CLS[c] >= 6 ? 8.0 : 0.0;
            // 본선↔진출입로(F_LINK) 급전환 및 다차로 본선↔1차로 측도 급전환 튐 억제
            double linkPen = hasPrev ? (prevLink != curLink ? SNAP_LINK_SWITCH_PEN : 0.0) : (curLink ? 2.0 : 0.0);
            double lanePen = 0.0;
            if (hasPrev && prevLanes > 0 && curLanes > 0) {
                int ldiff = Math.abs(prevLanes - curLanes);
                if (ldiff >= 2) lanePen = Math.min(4.0, (ldiff - 1) * SNAP_LANE_DIFF_PEN);
            } else if (!hasPrev && curLanes >= 3) {
                lanePen = -Math.min(1.5, (curLanes - 2) * 0.75);
            }
            for (int i = 0; i + 1 < p.length / 2; i++) {
                double ax = p[i * 2], ay = p[i * 2 + 1], bx = p[i * 2 + 2], by = p[i * 2 + 3];
                double minX = ax < bx ? ax : bx, maxX = ax > bx ? ax : bx;
                if (cx < minX - maxD || cx > maxX + maxD) continue;
                double minY = ay < by ? ay : by, maxY = ay > by ? ay : by;
                if (cy < minY - maxD || cy > maxY + maxD) continue;
                double dx = bx - ax, dy = by - ay, dd = dx * dx + dy * dy;
                if (dd <= 0) continue;
                double t = ((cx - ax) * dx + (cy - ay) * dy) / dd;
                t = t < 0 ? 0 : t > 1 ? 1 : t;
                double qx = ax + t * dx, qy = ay + t * dy;
                double ex = qx - cx, ey = qy - cy;
                double dm = Math.sqrt(ex * ex + ey * ey) * mpu;
                if (dm > SNAP_M) continue;
                float segH = bearing(ax, ay, bx, by);
                for (int dir = 1; dir >= -1; dir -= 2) {
                    if (dir < 0 && g.OW[c] && useHeading) continue;
                    float dirH = dir > 0 ? segH : segH + 180;
                    float diff = useHeading ? Math.abs(angleDiff(dirH, headingDeg)) : 0f;
                    if (diff > 50) continue;
                    double score = dm + diff * 0.35 + clsPen + linkPen + lanePen - bonus;
                    if (score < bestScore) {
                        bestScore = score;
                        bestC = c;
                        out[0] = qx;
                        out[1] = qy;
                        out[2] = ((dirH % 360f) + 360f) % 360f;
                        out[3] = dm;
                    }
                }
            }
        }
        return bestC;
    }

    static float bearing(double ax, double ay, double bx, double by) {
        return (float) Math.toDegrees(Math.atan2(bx - ax, -(by - ay)));
    }

    /** a - b 를 -180..180 으로. */
    static float angleDiff(float a, float b) {
        float d = (a - b) % 360f;
        if (d > 180) d -= 360;
        if (d < -180) d += 360;
        return d;
    }
}
