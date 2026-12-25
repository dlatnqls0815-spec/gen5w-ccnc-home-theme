package io.github.k8home;

import java.util.Arrays;

/**
 * 1.0.111: 순정 내비 목적지 좌표(routePointMarkers dest)·경유지 수·전체 길이·최대 5개 회전 목록을 바탕으로
 * 전국 도로망(Map2dData) 위에서 현재 위치 → 목적지 직접 길찾기(A*)·순정 교차 검증·회전 지점 경유 재탐색·
 * 예상 경로(흐림) 판정을 수행한다.
 *
 * - 안드로이드 의존 없음(PC 시뮬레이터·실차 로그 회귀 검증 가능).
 * - Map2dView 의 별도 백그라운드 스레드(k8-map2d-route)에서만 호출하므로 UI/지도 렌더를 막지 않는다.
 * - 원시 배열 그래프·이진 힙으로 Dalvik(Android 4.4) GC 부담을 최소화한다.
 */
final class Map2dDestRoute {
    // 도로 등급별 주행 속도(m/s): 0 고속도로 ~ 6 진입로/이면도로 (한국 도심·간선도로 우선)
    private static final float[] CLASS_SPEED_MPS = {26.0f, 21.0f, 17.5f, 14.0f, 10.5f, 5.5f, 3.0f};
    // 진출입로(IC/JC 램프, F_LINK) 속도(m/s): 본선보다 낮춰 불필요한 램프 우회·지름길 오탐 차단
    private static final float[] LINK_SPEED_MPS = {14.0f, 12.0f, 10.0f, 8.5f, 7.0f, 5.0f, 3.0f};
    private static final float MAX_SPEED_MPS = 29.5f;
    private static final float TURN_PENALTY_S = 2.5f;
    private static final float LINK_ENTER_PENALTY_S = 2.0f;
    private static final float UTURN_PENALTY_S = 25.0f;
    private static final float WRONG_START_HDG_PENALTY_S = 45.0f;

    /** 진출입로(F_LINK)·차로 수(dirLanes)를 반영한 간선 주행 속도(m/s). 항상 <= MAX_SPEED_MPS(A* 허용성 보장). */
    static float edgeSpeed(int cls, int flags) {
        boolean link = Map2dData.isLink(flags);
        float base = link
            ? (cls < LINK_SPEED_MPS.length ? LINK_SPEED_MPS[cls] : 5.0f)
            : (cls < CLASS_SPEED_MPS.length ? CLASS_SPEED_MPS[cls] : 5.5f);
        int dl = Map2dData.dirLanes(flags);
        if (!link && dl > 0) {
            if (dl == 1 && cls <= 4) base *= 0.85f;
            else if (dl >= 4) base *= 1.12f;
            else if (dl == 3) base *= 1.06f;
        }
        return base > MAX_SPEED_MPS ? MAX_SPEED_MPS : base;
    }

    /** 단일 탐색 예산(KitKat 저사양 대응): 최대 타일·노드·시간 상한. */
    static final int MAX_CORRIDOR_TILES = 144;
    static final int MAX_EXPANDED = 36000;
    static final long MAX_ASTAR_MS = 180L;
    static final double MAX_STRAIGHT_M = 35000.0;

    static final class Plan {
        final double originX, originY;
        final double destX, destY;
        /** origin 기준 상대 좌표 [x0, y0, x1, y1, ...]. */
        final float[] pts;
        /** pts[i] 로 진입한 도로 이름(재검증 stillMatchesStock 용, null 가능). */
        final String[] names;
        /** pts 중 순정과 검증된 앞쪽 점 개수(0..pts.length/2). 이 뒤는 예상 경로(흐리게)로 그린다. */
        final int confirmedPts;
        final double totalMeters;
        /** 첫 회전 위치 점 번호(없으면 -1). */
        final int turnPt;
        final boolean verified;
        final boolean reroutedViaTurn;
        final int waypointCount;
        final int routeEpoch;
        final String summary;
        final long computeMs;

        Plan(double originX, double originY, double destX, double destY, float[] pts, int confirmedPts,
                double totalMeters, int turnPt, boolean verified, boolean reroutedViaTurn,
                int waypointCount, int routeEpoch, String summary, long computeMs) {
            this(originX, originY, destX, destY, pts, null, confirmedPts, totalMeters, turnPt,
                verified, reroutedViaTurn, waypointCount, routeEpoch, summary, computeMs);
        }

        Plan(double originX, double originY, double destX, double destY, float[] pts, String[] names,
                int confirmedPts, double totalMeters, int turnPt, boolean verified, boolean reroutedViaTurn,
                int waypointCount, int routeEpoch, String summary, long computeMs) {
            this.originX = originX;
            this.originY = originY;
            this.destX = destX;
            this.destY = destY;
            this.pts = pts;
            this.names = names;
            this.confirmedPts = confirmedPts;
            this.totalMeters = totalMeters;
            this.turnPt = turnPt;
            this.verified = verified;
            this.reroutedViaTurn = reroutedViaTurn;
            this.waypointCount = waypointCount;
            this.routeEpoch = routeEpoch;
            this.summary = summary;
            this.computeMs = computeMs;
        }

        int pointCount() { return pts == null ? 0 : pts.length / 2; }
    }

    static final class CheckResult {
        boolean ok, distOk, turnsOk, firstMissed;
        int matchedTurns, checkedTurns;
        int firstTurnPt = -1;
        double distErrPct;
    }

    /** 원시 배열 도로망 그래프(open-addressing node map + linked edge list). */
    static final class CorridorGraph {
        int nodeCount;
        int[] nodeX, nodeY, head, revHead;
        // open addressing hash table: key = ((long) x << 32) | (y & 0xFFFFFFFFL)
        long[] tabKey;
        int[] tabVal;
        int tabMask;

        int edgeCount;
        int[] eTo, eNext, eRoadId, revFrom, revNext;
        float[] eDistU;
        byte[] eCls, eFlags;
        String[] eName;

        // 1.0.139: 45m 공간 격자(다중 출발 후보·단절 브리지 O(1) 탐색용, 필요 시 1회 구축)
        int gridCellU;
        long[] gridKey;
        int[] gridHead, gridNext;
        int gridMask;

        // v3 회전 제한 인덱스 (제한 없는 v1/v2 팩에서는 할당 0)
        private int[] rFrom, rTo, rNext;
        private long[] rVia;
        private byte[] rKind;
        private int rCount;
        private int[] rTabKey, rTabHead;
        private int rTabMask, rTabSize;
        private long[] rViaSet;
        private boolean[] rViaUsed;
        private int rViaMask, rViaSize;

        // Seen road IDs open-addressing set
        int[] seenId;
        int seenMask, seenCount;

        CorridorGraph(int initNodes, int initEdges) {
            int cap = 1;
            while (cap < initNodes * 2) cap <<= 1;
            tabKey = new long[cap];
            tabVal = new int[cap];
            Arrays.fill(tabVal, -1);
            tabMask = cap - 1;
            nodeX = new int[initNodes];
            nodeY = new int[initNodes];
            head = new int[initNodes];
            revHead = new int[initNodes];
            Arrays.fill(head, -1);
            Arrays.fill(revHead, -1);

            eTo = new int[initEdges];
            eNext = new int[initEdges];
            eRoadId = new int[initEdges];
            revFrom = new int[initEdges];
            revNext = new int[initEdges];
            eDistU = new float[initEdges];
            eCls = new byte[initEdges];
            eFlags = new byte[initEdges];
            eName = new String[initEdges];

            int sc = 4096;
            seenId = new int[sc];
            seenMask = sc - 1;
        }

        boolean markRoadSeen(int roadId) {
            int key = roadId == 0 ? Integer.MIN_VALUE : roadId;
            if ((seenCount + 1) * 2 >= seenId.length) {
                int[] old = seenId;
                int nc = old.length * 2;
                seenId = new int[nc];
                seenMask = nc - 1;
                for (int v : old) {
                    if (v == 0) continue;
                    int s = (v * 0x9E3779B9) & seenMask;
                    while (seenId[s] != 0) s = (s + 1) & seenMask;
                    seenId[s] = v;
                }
            }
            int s = (key * 0x9E3779B9) & seenMask;
            while (true) {
                int cur = seenId[s];
                if (cur == 0) {
                    seenId[s] = key;
                    seenCount++;
                    return true;
                }
                if (cur == key) return false;
                s = (s + 1) & seenMask;
            }
        }

        int internNode(int x, int y) {
            long k = ((long) x << 32) | (y & 0xFFFFFFFFL);
            if ((nodeCount + 1) * 2 >= tabKey.length) rehashNodes();
            int s = mix64(k) & tabMask;
            while (true) {
                int v = tabVal[s];
                if (v < 0) {
                    int id = nodeCount++;
                    if (id >= nodeX.length) growNodes();
                    nodeX[id] = x;
                    nodeY[id] = y;
                    head[id] = -1;
                    revHead[id] = -1;
                    tabKey[s] = k;
                    tabVal[s] = id;
                    return id;
                }
                if (tabKey[s] == k) return v;
                s = (s + 1) & tabMask;
            }
        }

        private void growNodes() {
            int n = nodeX.length * 2;
            nodeX = Arrays.copyOf(nodeX, n);
            nodeY = Arrays.copyOf(nodeY, n);
            int oldLen = head.length;
            head = Arrays.copyOf(head, n);
            revHead = Arrays.copyOf(revHead, n);
            Arrays.fill(head, oldLen, n, -1);
            Arrays.fill(revHead, oldLen, n, -1);
        }

        private void rehashNodes() {
            long[] ok = tabKey;
            int[] ov = tabVal;
            int nc = ok.length * 2;
            tabKey = new long[nc];
            tabVal = new int[nc];
            Arrays.fill(tabVal, -1);
            tabMask = nc - 1;
            for (int i = 0; i < ok.length; i++) {
                int v = ov[i];
                if (v < 0) continue;
                int s = mix64(ok[i]) & tabMask;
                while (tabVal[s] >= 0) s = (s + 1) & tabMask;
                tabKey[s] = ok[i];
                tabVal[s] = v;
            }
        }

        void addEdge(int from, int to, float distU, byte cls, byte flags, int roadId, String name) {
            if (edgeCount >= eTo.length) {
                int n = eTo.length * 2;
                eTo = Arrays.copyOf(eTo, n);
                eNext = Arrays.copyOf(eNext, n);
                eRoadId = Arrays.copyOf(eRoadId, n);
                revFrom = Arrays.copyOf(revFrom, n);
                revNext = Arrays.copyOf(revNext, n);
                eDistU = Arrays.copyOf(eDistU, n);
                eCls = Arrays.copyOf(eCls, n);
                eFlags = Arrays.copyOf(eFlags, n);
                eName = Arrays.copyOf(eName, n);
            }
            int e = edgeCount++;
            eTo[e] = to;
            eRoadId[e] = roadId;
            eDistU[e] = distU;
            eCls[e] = cls;
            eFlags[e] = flags;
            eName[e] = name;
            eNext[e] = head[from];
            head[from] = e;
            revFrom[e] = from;
            revNext[e] = revHead[to];
            revHead[to] = e;
        }

        /** 45m 공간 격자(다중 출발 후보·단절 브리지 O(1) 조회용)를 1회 구축한다. */
        void ensureSpatialGrid(double mpu) {
            if (gridHead != null || nodeCount == 0 || mpu <= 0) return;
            int cell = Math.max(1, (int) Math.round(45.0 / mpu));
            gridCellU = cell;
            int cap = 1;
            while (cap < nodeCount * 2) cap <<= 1;
            gridKey = new long[cap];
            gridHead = new int[cap];
            Arrays.fill(gridHead, -1);
            gridMask = cap - 1;
            gridNext = new int[nodeCount];
            for (int i = 0; i < nodeCount; i++) {
                int gx = floorDiv(nodeX[i], cell), gy = floorDiv(nodeY[i], cell);
                long k = ((long) gx << 32) | (gy & 0xFFFFFFFFL);
                int s = mix64(k) & gridMask;
                while (gridHead[s] != -1 && gridKey[s] != k) s = (s + 1) & gridMask;
                if (gridHead[s] == -1) gridKey[s] = k;
                gridNext[i] = gridHead[s];
                gridHead[s] = i;
            }
        }

        int gridCellHead(int gx, int gy) {
            if (gridHead == null) return -1;
            long k = ((long) gx << 32) | (gy & 0xFFFFFFFFL);
            int s = mix64(k) & gridMask;
            while (gridHead[s] != -1) {
                if (gridKey[s] == k) return gridHead[s];
                s = (s + 1) & gridMask;
            }
            return -1;
        }

        static int floorDiv(int a, int b) {
            int q = a / b;
            return (a < 0 && a % b != 0) ? q - 1 : q;
        }

        void addRestriction(int fromRoadId, int toRoadId, int viaX, int viaY, int kind) {
            long viaKey = ((long) viaX << 32) | (viaY & 0xFFFFFFFFL);
            if (rTabHead == null) {
                rFrom = new int[128];
                rTo = new int[128];
                rVia = new long[128];
                rKind = new byte[128];
                rNext = new int[128];
                rTabKey = new int[256];
                rTabHead = new int[256];
                Arrays.fill(rTabHead, -1);
                rTabMask = 255;
                rViaSet = new long[256];
                rViaUsed = new boolean[256];
                rViaMask = 255;
            }
            int key = fromRoadId == 0 ? Integer.MIN_VALUE : fromRoadId;
            if ((rTabSize + 1) * 2 >= rTabHead.length) rehashRestrictions();
            int slot = (key * 0x9E3779B9) & rTabMask;
            while (rTabHead[slot] != -1 && rTabKey[slot] != key) slot = (slot + 1) & rTabMask;
            int h = rTabHead[slot];
            for (int e = h; e >= 0; e = rNext[e]) {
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
            rNext[idx] = h;
            if (h == -1) {
                rTabKey[slot] = key;
                rTabSize++;
            }
            rTabHead[slot] = idx;
            addViaKey(viaKey);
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

        private void addViaKey(long viaKey) {
            if ((rViaSize + 1) * 2 >= rViaSet.length) {
                long[] oldK = rViaSet;
                boolean[] oldU = rViaUsed;
                int nc = oldK.length * 2;
                rViaSet = new long[nc];
                rViaUsed = new boolean[nc];
                rViaMask = nc - 1;
                for (int i = 0; i < oldK.length; i++) {
                    if (!oldU[i]) continue;
                    int s = mix64(oldK[i]) & rViaMask;
                    while (rViaUsed[s]) s = (s + 1) & rViaMask;
                    rViaSet[s] = oldK[i];
                    rViaUsed[s] = true;
                }
            }
            int s = mix64(viaKey) & rViaMask;
            while (rViaUsed[s]) {
                if (rViaSet[s] == viaKey) return;
                s = (s + 1) & rViaMask;
            }
            rViaSet[s] = viaKey;
            rViaUsed[s] = true;
            rViaSize++;
        }

        boolean hasRestrictionAtNode(int node) {
            if (rCount == 0) return false;
            long viaKey = ((long) nodeX[node] << 32) | (nodeY[node] & 0xFFFFFFFFL);
            int s = mix64(viaKey) & rViaMask;
            while (rViaUsed[s]) {
                if (rViaSet[s] == viaKey) return true;
                s = (s + 1) & rViaMask;
            }
            return false;
        }

        boolean isTurnRestricted(int fromRoadId, int viaNode, int toRoadId) {
            if (rCount == 0) return false;
            long viaKey = ((long) nodeX[viaNode] << 32) | (nodeY[viaNode] & 0xFFFFFFFFL);
            int key = fromRoadId == 0 ? Integer.MIN_VALUE : fromRoadId;
            int slot = (key * 0x9E3779B9) & rTabMask;
            int h;
            while ((h = rTabHead[slot]) != -1) {
                if (rTabKey[slot] == key) {
                    boolean sawOnly = false, matchedOnly = false, forbidden = false;
                    for (int e = h; e >= 0; e = rNext[e]) {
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

        int restrictionCount() { return rCount; }

        void addTile(Map2dData.Tile t) {
            if (t == null || t.roadId == null) return;
            for (int i = 0; i < t.roadId.length; i++) {
                int cls = t.roadClass[i];
                if (cls > 6) continue;
                int[] pts = t.roadPts[i];
                if (pts == null || pts.length < 4) continue;
                int rid = t.roadId[i];
                if (!markRoadSeen(rid)) continue;
                byte fl = t.roadFlags[i];
                boolean ow = (fl & Map2dData.F_ONEWAY) != 0;
                String nm = t.name(t.roadName[i]);
                byte bc = (byte) cls;
                int prev = internNode(pts[0], pts[1]);
                for (int k = 2; k < pts.length; k += 2) {
                    int x = pts[k], y = pts[k + 1];
                    if (x == nodeX[prev] && y == nodeY[prev]) continue;
                    int cur = internNode(x, y);
                    double dx = x - (double) nodeX[prev], dy = y - (double) nodeY[prev];
                    float du = (float) Math.sqrt(dx * dx + dy * dy);
                    addEdge(prev, cur, du, bc, fl, rid, nm);
                    if (!ow) addEdge(cur, prev, du, bc, fl, rid, nm);
                    prev = cur;
                }
            }
            for (int i = 0; i < t.restFrom.length; i++) {
                addRestriction(t.restFrom[i], t.restTo[i], t.restX[i], t.restY[i], t.restKind[i] & 0xFF);
            }
        }

        private static int mix64(long z) {
            z = (z ^ (z >>> 33)) * 0xff51afd7ed558ccdL;
            z = (z ^ (z >>> 33)) * 0xc4ceb9fe1a85ec53L;
            return (int) (z ^ (z >>> 33));
        }
    }

    /** (cx, cy) → (destX, destY) 회랑 타일을 읽어 도로망 그래프를 만든다. 예산 초과 시 좁은 회랑으로 제한. */
    static CorridorGraph loadCorridor(Map2dData data, double cx, double cy, double destX, double destY) {
        if (data == null) return null;
        int tu = data.tileUnits;
        int x0 = (int) Math.floor(Math.min(cx, destX) / tu);
        int x1 = (int) Math.floor(Math.max(cx, destX) / tu);
        int y0 = (int) Math.floor(Math.min(cy, destY) / tu);
        int y1 = (int) Math.floor(Math.max(cy, destY) / tu);
        int pad = 2;
        int w = (x1 - x0 + 1) + pad * 2, h = (y1 - y0 + 1) + pad * 2;
        if (w * h > MAX_CORRIDOR_TILES) {
            pad = 1;
            w = (x1 - x0 + 1) + 2;
            h = (y1 - y0 + 1) + 2;
        }
        CorridorGraph g = new CorridorGraph(4096, 12288);
        if (w * h <= MAX_CORRIDOR_TILES) {
            for (int tx = x0 - pad; tx <= x1 + pad; tx++) {
                for (int ty = y0 - pad; ty <= y1 + pad; ty++) {
                    g.addTile(data.loadRoads(tx, ty));
                }
            }
        } else {
            // 대각선 장거리: 직선 회랑(양옆 1타일)만 읽어 MAX_CORRIDOR_TILES 안에 맞춘다
            double dx = destX - cx, dy = destY - cy;
            double len = Math.sqrt(dx * dx + dy * dy);
            int steps = Math.max(1, (int) Math.ceil(len / (tu * 0.7)));
            long[] loaded = new long[MAX_CORRIDOR_TILES];
            int ln = 0;
            for (int s = 0; s <= steps && ln < MAX_CORRIDOR_TILES; s++) {
                double f = s / (double) steps;
                int tx = (int) Math.floor((cx + dx * f) / tu);
                int ty = (int) Math.floor((cy + dy * f) / tu);
                for (int ox = -1; ox <= 1 && ln < MAX_CORRIDOR_TILES; ox++) {
                    for (int oy = -1; oy <= 1 && ln < MAX_CORRIDOR_TILES; oy++) {
                        long k = ((long) (tx + ox) << 32) | ((ty + oy) & 0xFFFFFFFFL);
                        boolean dup = false;
                        for (int q = 0; q < ln; q++) if (loaded[q] == k) { dup = true; break; }
                        if (!dup) {
                            loaded[ln++] = k;
                            g.addTile(data.loadRoads(tx + ox, ty + oy));
                        }
                    }
                }
            }
        }
        return g;
    }

    private static int nearestNode(CorridorGraph g, double ux, double uy, double maxU, float headingDeg, boolean useHeading) {
        int best = -1;
        double bestScore = Double.MAX_VALUE;
        for (int i = 0; i < g.nodeCount; i++) {
            double dx = g.nodeX[i] - ux, dy = g.nodeY[i] - uy;
            if (Math.abs(dx) > maxU || Math.abs(dy) > maxU) continue;
            double d = Math.sqrt(dx * dx + dy * dy);
            if (d > maxU) continue;
            double score = d;
            int e = g.head[i];
            if (e < 0) continue;
            int minCls = 7;
            int maxLanes = 0;
            boolean allLink = true;
            float minAng = 180f;
            for (; e >= 0; e = g.eNext[e]) {
                if (g.eCls[e] < minCls) minCls = g.eCls[e];
                int fl = g.eFlags[e] & 0xFF;
                if (!Map2dData.isLink(fl)) allLink = false;
                int dl = Map2dData.dirLanes(fl);
                if (dl > maxLanes) maxLanes = dl;
                if (useHeading) {
                    int v = g.eTo[e];
                    float b = Map2dRoute.bearing(g.nodeX[i], g.nodeY[i], g.nodeX[v], g.nodeY[v]);
                    float diff = Math.abs(Map2dRoute.angleDiff(b, headingDeg));
                    if (diff < minAng) minAng = diff;
                }
            }
            if (minCls >= 6) score += maxU * 0.25;
            if (useHeading) {
                if (allLink) score += maxU * 0.12;
                else if (maxLanes >= 3 && minAng <= 45f) score -= maxU * 0.05;
            }
            if (useHeading && minAng > 100f) score += maxU * 0.7;
            if (score < bestScore) {
                bestScore = score;
                best = i;
            }
        }
        return best;
    }

    /** 1.0.154: 맞춘 도로가 아닌 곳에서 출발하는 길에 얹는 비용(초). */
    static float OFF_ROAD_START_S = 6f;

    /** 1.0.154: startRoadId 도로에서 (cx,cy) 에 가장 가깝고 방향이 맞는 구간 위에 출발점을 끼워 넣는다. 없으면 -1. */
    private static int insertStart(CorridorGraph g, double cx, double cy, float headingDeg, double mpu, int roadId) {
        int bestE = -1;
        double bestD = 12.0 / mpu, bx = 0, by = 0;
        final int nodes = g.nodeCount;
        for (int u = 0; u < nodes; u++) {
            for (int e = g.head[u]; e >= 0; e = g.eNext[e]) {
                if (g.eRoadId[e] != roadId) continue;
                int v = g.eTo[e];
                double ax = g.nodeX[u], ay = g.nodeY[u], dx = g.nodeX[v] - ax, dy = g.nodeY[v] - ay, dd = dx * dx + dy * dy;
                if (dd <= 0) continue;
                double t = ((cx - ax) * dx + (cy - ay) * dy) / dd;
                t = t < 0 ? 0 : t > 1 ? 1 : t;
                double qx = ax + t * dx, qy = ay + t * dy, d = Map2dRoute.hyp(qx - cx, qy - cy);
                if (d >= bestD) continue;
                if (Math.abs(Map2dRoute.angleDiff(Map2dRoute.bearing(ax, ay, ax + dx, ay + dy), headingDeg)) > 60) continue;
                bestD = d;
                bestE = e;
                bx = qx;
                by = qy;
            }
        }
        if (bestE < 0) return -1;
        int to = g.eTo[bestE];
        int id = g.internNode((int) Math.round(bx), (int) Math.round(by));
        if (id == to || g.head[id] >= 0) return id;   // 마침 꼭짓점 위
        float du = (float) Map2dRoute.hyp(g.nodeX[to] - bx, g.nodeY[to] - by);
        g.addEdge(id, to, du, g.eCls[bestE], g.eFlags[bestE], roadId, g.eName[bestE]);
        return id;
    }

    /** A* 탐색 결과(노드 열·총 길이 m). */
    static final class PathNodes {
        final int[] nodes;
        final String[] names;   // edge name arriving at nodes[i]
        final double totalMeters;
        final int expanded;

        PathNodes(int[] nodes, String[] names, double totalMeters, int expanded) {
            this.nodes = nodes;
            this.names = names;
            this.totalMeters = totalMeters;
            this.expanded = expanded;
        }
    }

    /** 원시 이진 힙 기반 A* (start → goal). 회전 제한이 걸린 교차로만 진입 도로별 상태를 분리해 최적해·저메모리를 동시에 보장한다. */
    static PathNodes astar(CorridorGraph g, int start, int goal, double mpu, float initHeading, boolean useInitHeading) {
        if (start < 0 || goal < 0) return null;
        if (start == goal) return new PathNodes(new int[] {start}, new String[] {""}, 0, 0);
        final int n = g.nodeCount;
        final boolean hasRest = g.restrictionCount() > 0;
        int sCap = n + (hasRest ? 256 : 0);
        float[] gScore = new float[sCap];
        Arrays.fill(gScore, Float.POSITIVE_INFINITY);
        int[] parent = new int[sCap];
        Arrays.fill(parent, -1);
        int[] parentEdge = new int[sCap];
        Arrays.fill(parentEdge, -1);
        float[] inBrg = new float[sCap];
        boolean[] hasBrg = new boolean[sCap];
        // 회전 제한 교차로(via)의 (node, inRoadId) → 확장 stateId(>= n) 매핑
        int[] extraNode = hasRest ? new int[256] : null;
        int extraCount = 0;
        long[] exKey = hasRest ? new long[512] : null;
        int[] exVal = hasRest ? new int[512] : null;
        int exMask = 511;
        if (hasRest) Arrays.fill(exVal, -1);

        gScore[start] = 0f;
        if (useInitHeading) {
            inBrg[start] = initHeading;
            hasBrg[start] = true;
        }

        int cap = 1024;
        int[] hState = new int[cap];
        float[] hF = new float[cap];
        float[] hG = new float[cap];
        int hSize = 0;

        int gx = g.nodeX[goal], gy = g.nodeY[goal];
        float h0 = (float) (Map2dRoute.hyp(gx - g.nodeX[start], gy - g.nodeY[start]) * mpu / MAX_SPEED_MPS);
        hState[0] = start;
        hF[0] = h0;
        hG[0] = 0f;
        hSize = 1;

        long deadline = System.currentTimeMillis() + MAX_ASTAR_MS;
        int expanded = 0;
        while (hSize > 0) {
            int us = hState[0];
            float ug = hG[0];
            hSize--;
            if (hSize > 0) {
                int ln = hState[hSize];
                float lf = hF[hSize];
                float lg = hG[hSize];
                int idx = 0;
                while (true) {
                    int l = idx * 2 + 1, r = l + 1;
                    if (l >= hSize) break;
                    int sm = (r < hSize && hF[r] < hF[l]) ? r : l;
                    if (lf <= hF[sm]) break;
                    hState[idx] = hState[sm];
                    hF[idx] = hF[sm];
                    hG[idx] = hG[sm];
                    idx = sm;
                }
                hState[idx] = ln;
                hF[idx] = lf;
                hG[idx] = lg;
            }
            if (ug > gScore[us] + 1e-4f) continue;
            expanded++;
            int u = us < n ? us : extraNode[us - n];
            if (u == goal) {
                // Reconstruct
                int len = 0;
                for (int c = us; c >= 0; c = parent[c]) len++;
                int[] nodes = new int[len];
                String[] names = new String[len];
                double totM = 0.0;
                int c = us;
                for (int k = len - 1; k >= 0; k--) {
                    nodes[k] = c < n ? c : extraNode[c - n];
                    int pe = parentEdge[c];
                    if (pe >= 0) {
                        totM += g.eDistU[pe] * mpu;
                        names[k] = g.eName[pe];
                    } else {
                        names[k] = "";
                    }
                    c = parent[c];
                }
                return new PathNodes(nodes, names, totM, expanded);
            }
            if (expanded >= MAX_EXPANDED || ((expanded & 511) == 0 && System.currentTimeMillis() > deadline)) {
                return null;
            }
            boolean uHasB = hasBrg[us];
            float uBrg = inBrg[us];
            int uPe = parentEdge[us];
            int uRoadId = uPe >= 0 ? g.eRoadId[uPe] : -1;
            boolean uIsLink = uPe >= 0 && Map2dData.isLink(g.eFlags[uPe] & 0xFF);
            boolean uHasRest = hasRest && uPe >= 0 && g.hasRestrictionAtNode(u);
            int ux = g.nodeX[u], uy = g.nodeY[u];
            for (int e = g.head[u]; e >= 0; e = g.eNext[e]) {
                int eRoad = g.eRoadId[e];
                if (uHasRest && g.isTurnRestricted(uRoadId, u, eRoad)) continue;
                int v = g.eTo[e];
                float dm = (float) (g.eDistU[e] * mpu);
                int cls = g.eCls[e] & 0xFF;
                int fl = g.eFlags[e] & 0xFF;
                float spd = edgeSpeed(cls, fl);
                float b = Map2dRoute.bearing(ux, uy, g.nodeX[v], g.nodeY[v]);
                float pen = 0f;
                if (uHasB) {
                    float diff = Math.abs(Map2dRoute.angleDiff(b, uBrg));
                    if (u == start && diff > 100f) pen = WRONG_START_HDG_PENALTY_S;
                    else if (diff > 45f) pen = TURN_PENALTY_S;
                    if (diff > 150f && pen < UTURN_PENALTY_S) pen = UTURN_PENALTY_S;
                }
                if (uPe >= 0 && !uIsLink && Map2dData.isLink(fl)) pen += LINK_ENTER_PENALTY_S;
                float ng = ug + dm / spd + pen;

                int vs = v;
                if (hasRest && v != goal && g.hasRestrictionAtNode(v)) {
                    long rk = ((long) v << 32) | (eRoad & 0xFFFFFFFFL);
                    if ((extraCount + 1) * 2 >= exKey.length) {
                        long[] ok = exKey;
                        int[] ov = exVal;
                        int nc = ok.length * 2;
                        exKey = new long[nc];
                        exVal = new int[nc];
                        Arrays.fill(exVal, -1);
                        exMask = nc - 1;
                        for (int i = 0; i < ok.length; i++) {
                            if (ov[i] < 0) continue;
                            int s = CorridorGraph.mix64(ok[i]) & exMask;
                            while (exVal[s] >= 0) s = (s + 1) & exMask;
                            exKey[s] = ok[i];
                            exVal[s] = ov[i];
                        }
                    }
                    int s = CorridorGraph.mix64(rk) & exMask;
                    while (exVal[s] >= 0 && exKey[s] != rk) s = (s + 1) & exMask;
                    if (exVal[s] >= 0) {
                        vs = exVal[s];
                    } else {
                        vs = n + extraCount;
                        if (extraCount >= extraNode.length) extraNode = Arrays.copyOf(extraNode, extraNode.length * 2);
                        extraNode[extraCount++] = v;
                        if (vs >= gScore.length) {
                            int oldL = gScore.length;
                            int nc = oldL * 2;
                            gScore = Arrays.copyOf(gScore, nc);
                            Arrays.fill(gScore, oldL, nc, Float.POSITIVE_INFINITY);
                            parent = Arrays.copyOf(parent, nc);
                            Arrays.fill(parent, oldL, nc, -1);
                            parentEdge = Arrays.copyOf(parentEdge, nc);
                            Arrays.fill(parentEdge, oldL, nc, -1);
                            inBrg = Arrays.copyOf(inBrg, nc);
                            hasBrg = Arrays.copyOf(hasBrg, nc);
                        }
                        exKey[s] = rk;
                        exVal[s] = vs;
                    }
                }

                if (ng < gScore[vs]) {
                    gScore[vs] = ng;
                    parent[vs] = us;
                    parentEdge[vs] = e;
                    inBrg[vs] = b;
                    hasBrg[vs] = true;
                    float hv = (float) (Map2dRoute.hyp(gx - g.nodeX[v], gy - g.nodeY[v]) * mpu / MAX_SPEED_MPS);
                    float nf = ng + hv;
                    if (hSize >= hState.length) {
                        int nc = hState.length * 2;
                        hState = Arrays.copyOf(hState, nc);
                        hF = Arrays.copyOf(hF, nc);
                        hG = Arrays.copyOf(hG, nc);
                    }
                    int idx = hSize++;
                    while (idx > 0) {
                        int p = (idx - 1) >>> 1;
                        if (hF[p] <= nf) break;
                        hState[idx] = hState[p];
                        hF[idx] = hF[p];
                        hG[idx] = hG[p];
                        idx = p;
                    }
                    hState[idx] = vs;
                    hF[idx] = nf;
                    hG[idx] = ng;
                }
            }
        }
        return null;
    }

    /** 경로 점 열에서 추출한 주요 회전. */
    private static final class PathTurn {
        double atMeters;
        int kind;       // MapMotionView.TURN_LEFT / RIGHT / UTURN
        String nameNorm;
        int ptIdx;
    }

    private static PathTurn[] extractTurns(float[] pts, int startPt, String[] names, double mpu) {
        int n = pts.length / 2;
        if (n - startPt < 3) return new PathTurn[0];
        PathTurn[] buf = new PathTurn[32];
        int tn = 0;
        double cum = 0.0;
        boolean hasPrev = false;
        float prevB = 0f;
        for (int i = startPt; i < n - 1; i++) {
            float ax = pts[i * 2], ay = pts[i * 2 + 1], bx = pts[i * 2 + 2], by = pts[i * 2 + 3];
            double dm = Map2dRoute.hyp(bx - ax, by - ay) * mpu;
            if (dm > 3.0) {
                float brg = Map2dRoute.bearing(ax, ay, bx, by);
                if (hasPrev) {
                    float diff = Map2dRoute.angleDiff(brg, prevB);
                    float ad = Math.abs(diff);
                    if (ad >= 25f) {
                        int kind = ad >= 145f ? MapMotionView.TURN_UTURN
                            : (diff > 0 ? MapMotionView.TURN_RIGHT : MapMotionView.TURN_LEFT);
                        String nm = (names != null && i + 1 < names.length) ? Map2dRoute.norm(names[i + 1]) : "";
                        if (tn > 0 && buf[tn - 1].kind == kind && cum - buf[tn - 1].atMeters < 20.0) {
                            buf[tn - 1].kind = kind;
                            if (!nm.isEmpty()) buf[tn - 1].nameNorm = nm;
                            buf[tn - 1].ptIdx = i - startPt;
                        } else {
                            if (tn >= buf.length) buf = Arrays.copyOf(buf, buf.length * 2);
                            PathTurn pt = new PathTurn();
                            pt.atMeters = cum;
                            pt.kind = kind;
                            pt.nameNorm = nm;
                            pt.ptIdx = i - startPt;
                            buf[tn++] = pt;
                        }
                    }
                }
                prevB = brg;
                hasPrev = true;
            }
            cum += dm;
        }
        return Arrays.copyOf(buf, tn);
    }

    /**
     * 계산된 경로를 순정 전체 길이(stockTotalMeters) 및 최대 5개 회전(turns)과 대조한다.
     * waypointCount > 0 이면 더 엄격하게(길이 오차 ≤ 8%, 모든 검사 회전 일치) 확인한다.
     */
    static CheckResult crossCheck(float[] pts, String[] names, double routeMeters, int stockTotalMeters,
            Map2dRoute.Turn[] turns, int firstMetersOverride, int waypointCount, double mpu) {
        return crossCheckRange(pts, 0, names, routeMeters, stockTotalMeters, turns, firstMetersOverride, waypointCount, mpu);
    }

    private static CheckResult crossCheckRange(float[] pts, int startPt, String[] names, double routeMeters, int stockTotalMeters,
            Map2dRoute.Turn[] turns, int firstMetersOverride, int waypointCount, double mpu) {
        CheckResult cr = new CheckResult();
        cr.distOk = true;
        if (stockTotalMeters > 0) {
            cr.distErrPct = (routeMeters - stockTotalMeters) / stockTotalMeters * 100.0;
            double frac = waypointCount > 0 ? 0.08 : 0.12;
            double tol = Math.max(waypointCount > 0 ? 180.0 : 250.0, stockTotalMeters * frac);
            if (Math.abs(routeMeters - stockTotalMeters) > tol) cr.distOk = false;
        } else if (waypointCount > 0) {
            // 경유지가 있는데 순정 전체 거리를 모르면 직접 길찾기를 확신할 수 없다
            cr.distOk = false;
        }

        PathTurn[] ours = extractTurns(pts, startPt, names, mpu);
        int matched = 0, checked = 0;
        boolean firstMissed = false;
        double cumStock = 0.0;
        if (turns != null) {
            int limit = Math.min(5, turns.length);
            for (int i = 0; i < limit; i++) {
                Map2dRoute.Turn t = turns[i];
                int k = t.kind;
                int m = (i == 0 && firstMetersOverride >= 0) ? firstMetersOverride : t.meters;
                double wantM = (i == 0) ? m : cumStock + m;
                cumStock = wantM;
                if (k == MapMotionView.TURN_DEST || k == MapMotionView.TURN_STRAIGHT
                        || k == MapMotionView.TURN_OTHER || k == MapMotionView.TURN_NONE) continue;
                checked++;
                double tolM = Math.max(120.0, wantM * 0.15);
                boolean hit = false;
                int hitPt = -1;
                for (PathTurn o : ours) {
                    if (Math.abs(o.atMeters - wantM) <= tolM) {
                        boolean dirOk = (o.kind == k)
                            || (k == MapMotionView.TURN_KEEP_LEFT && o.kind == MapMotionView.TURN_LEFT)
                            || (k == MapMotionView.TURN_KEEP_RIGHT && o.kind == MapMotionView.TURN_RIGHT);
                        boolean nameOk = !t.nameNorm.isEmpty() && !o.nameNorm.isEmpty()
                            && Map2dRoute.nameMatchNorm(t.nameNorm, o.nameNorm);
                        if (dirOk || nameOk) {
                            hit = true;
                            hitPt = o.ptIdx;
                            break;
                        }
                    }
                }
                if (hit) {
                    matched++;
                    if (i == 0 && cr.firstTurnPt < 0) cr.firstTurnPt = hitPt;
                } else if (i == 0 && wantM >= 25.0) {
                    firstMissed = true;
                }
            }
        }
        cr.matchedTurns = matched;
        cr.checkedTurns = checked;
        cr.firstMissed = firstMissed;
        if (checked == 0) {
            cr.turnsOk = true;
        } else if (waypointCount > 0) {
            cr.turnsOk = !firstMissed && matched == checked;
        } else {
            cr.turnsOk = !firstMissed && matched >= Math.max(1, (checked + 1) / 2);
        }
        cr.ok = cr.distOk && cr.turnsOk;
        return cr;
    }

    /**
     * 이미 들고 있는 Plan 의 남은 구간이 최신 순정 거리·최대 5개 회전과 여전히 맞는지 빠르게 재검증(UI/워커 공용).
     * 현재 차 위치(cx, cy)에서 가장 가까운 점 이후의 남은 경로로 대조한다.
     */
    static boolean stillMatchesStock(Plan plan, double cx, double cy, int stockTotalMeters,
            Map2dRoute.Turn[] turns, int firstMetersOverride, double mpu) {
        if (plan == null || plan.pts == null || plan.pts.length < 4) return false;
        int n = plan.pts.length / 2;
        double px = cx - plan.originX, py = cy - plan.originY;
        int bestIdx = 0;
        double bestD2 = Double.MAX_VALUE;
        for (int i = 0; i < n; i++) {
            double dx = plan.pts[i * 2] - px, dy = plan.pts[i * 2 + 1] - py;
            double d2 = dx * dx + dy * dy;
            if (d2 < bestD2) { bestD2 = d2; bestIdx = i; }
        }
        if (Math.sqrt(bestD2) * mpu > 55.0) return false;   // 경로에서 55m 넘게 이탈
        int remN = n - bestIdx;
        if (remN < 2) return false;
        // 1.0.115/1.0.139: 오프셋으로 직접 대조하며 Plan.names(도로명)도 함께 확인해 불필요한 재탐색을 줄인다.
        double remM = 0.0;
        for (int j = bestIdx + 1; j < n; j++) {
            remM += Map2dRoute.hyp(plan.pts[j * 2] - plan.pts[(j - 1) * 2],
                plan.pts[j * 2 + 1] - plan.pts[(j - 1) * 2 + 1]) * mpu;
        }
        CheckResult cr = crossCheckRange(plan.pts, bestIdx, plan.names, remM, stockTotalMeters, turns, firstMetersOverride, plan.waypointCount, mpu);
        return cr.ok;
    }

    // ---- 1.0.139: TBT-유도 상태공간 (node, k) 통합 탐색 엔진 ----

    private static final float STAGE_BASE_S = 16.0f;
    private static final float GAP_BRIDGE_PENALTY_S = 25.0f;
    private static final double MAX_GAP_BRIDGE_M = 45.0;
    private static final double MIN_GAP_BRIDGE_M = 5.0;
    private static final int MAX_GUIDED_EXPANDED = 32000;

    private static final class GuideTurn {
        final int kind, inAngle, outAngle, layerHint;
        final double legM;
        final String nameNorm;
        final boolean roadName;
        final boolean isStraightLayer;

        GuideTurn(int kind, double legM, int inAngle, int outAngle, int layerHint, String nameNorm, boolean roadName, boolean isStraightLayer) {
            this.kind = kind;
            this.legM = legM;
            this.inAngle = inAngle;
            this.outAngle = outAngle;
            this.layerHint = layerHint;
            this.nameNorm = nameNorm;
            this.roadName = roadName;
            this.isStraightLayer = isStraightLayer;
        }
    }

    private static final class GuidedResult {
        final int[] nodes;
        final String[] names;
        final double totalMeters;
        final int matchedStages, totalStages;
        final int firstTurnPt;
        final int lastMatchedPt;
        final int gapsUsed;
        final int expanded;

        GuidedResult(int[] nodes, String[] names, double totalMeters, int matchedStages, int totalStages,
                int firstTurnPt, int lastMatchedPt, int gapsUsed, int expanded) {
            this.nodes = nodes;
            this.names = names;
            this.totalMeters = totalMeters;
            this.matchedStages = matchedStages;
            this.totalStages = totalStages;
            this.firstTurnPt = firstTurnPt;
            this.lastMatchedPt = lastMatchedPt;
            this.gapsUsed = gapsUsed;
            this.expanded = expanded;
        }
    }

    private static GuideTurn[] buildGuideTurns(Map2dRoute.Turn[] turns, int firstMetersOverride, double straightM) {
        if (turns == null || turns.length == 0) return new GuideTurn[0];
        GuideTurn[] buf = new GuideTurn[5];
        int gn = 0;
        double carryM = 0.0, cumM = 0.0;
        int limit = Math.min(5, turns.length);
        for (int i = 0; i < limit && gn < 5; i++) {
            Map2dRoute.Turn t = turns[i];
            int m = (i == 0 && firstMetersOverride >= 0) ? firstMetersOverride : Math.max(0, t.meters);
            int k = t.kind;
            if (k == MapMotionView.TURN_DEST || k == MapMotionView.TURN_NONE || k == MapMotionView.TURN_OTHER) {
                if (k == MapMotionView.TURN_DEST) break;
                carryM += m;
                continue;
            }
            if (k == MapMotionView.TURN_STRAIGHT && t.layerHint == Map2dRoute.LAYER_NONE) {
                carryM += m;
                continue;
            }
            double leg = carryM + m;
            carryM = 0.0;
            if (leg > 15000.0) break;
            cumM += leg;
            if (cumM > Math.max(3000.0, straightM * 3.0 + 1800.0)) break;
            buf[gn++] = new GuideTurn(k, leg, t.inAngle, t.outAngle, t.layerHint, t.nameNorm, t.roadName,
                k == MapMotionView.TURN_STRAIGHT);
        }
        return gn == buf.length ? buf : Arrays.copyOf(buf, gn);
    }

    /** 반경 65m 내 서로 다른 roadId(또는 12m 이상 떨어진 위치)의 상위 출발 후보 최대 5개를 고른다. */
    private static int[] findStartCandidates(CorridorGraph g, double cx, double cy, double mpu,
            float headingDeg, boolean useHeading, GuideTurn firstTurn, float[] outCosts) {
        g.ensureSpatialGrid(mpu);
        double maxU = 65.0 / mpu;
        int cell = g.gridCellU;
        int cgx = CorridorGraph.floorDiv((int) Math.round(cx), cell);
        int cgy = CorridorGraph.floorDiv((int) Math.round(cy), cell);
        int span = (int) Math.ceil(maxU / cell);
        int maxCand = outCosts.length;
        int[] bestN = new int[maxCand];
        int[] bestRid = new int[maxCand];
        float[] bestS = new float[maxCand];
        int cnt = 0;
        for (int gx = cgx - span; gx <= cgx + span; gx++) {
            for (int gy = cgy - span; gy <= cgy + span; gy++) {
                for (int u = g.gridCellHead(gx, gy); u >= 0; u = g.gridNext[u]) {
                    if (g.head[u] < 0) continue;
                    double dx = g.nodeX[u] - cx, dy = g.nodeY[u] - cy;
                    if (Math.abs(dx) > maxU || Math.abs(dy) > maxU) continue;
                    double dU = Math.sqrt(dx * dx + dy * dy);
                    if (dU > maxU) continue;
                    double dM = dU * mpu;
                    int minCls = 7;
                    int primRid = -1;
                    float minAng = 180f;
                    for (int e = g.head[u]; e >= 0; e = g.eNext[e]) {
                        int c = g.eCls[e] & 0xFF;
                        if (c < minCls) { minCls = c; primRid = g.eRoadId[e]; }
                        if (useHeading) {
                            int v = g.eTo[e];
                            float b = Map2dRoute.bearing(g.nodeX[u], g.nodeY[u], g.nodeX[v], g.nodeY[v]);
                            float diff = Math.abs(Map2dRoute.angleDiff(b, headingDeg));
                            if (diff < minAng) minAng = diff;
                        }
                    }
                    float cost = (float) (dM / 6.0)
                        + (minCls >= 6 ? 2.5f : 0f)
                        + (useHeading && minAng > 100f ? 14.0f : (useHeading ? minAng * 0.04f : 0f));
                    // 같은 roadId 가 이미 있으면 더 가까운 노드만 유지
                    int replace = -1;
                    for (int i = 0; i < cnt; i++) {
                        if (bestRid[i] == primRid
                                && Map2dRoute.hyp(g.nodeX[bestN[i]] - g.nodeX[u], g.nodeY[bestN[i]] - g.nodeY[u]) * mpu < 14.0) {
                            replace = i;
                            break;
                        }
                    }
                    if (replace >= 0) {
                        if (cost < bestS[replace]) { bestN[replace] = u; bestS[replace] = cost; }
                    } else if (cnt < maxCand) {
                        bestN[cnt] = u; bestRid[cnt] = primRid; bestS[cnt] = cost; cnt++;
                    } else {
                        int worst = 0;
                        for (int i = 1; i < cnt; i++) if (bestS[i] > bestS[worst]) worst = i;
                        if (cost < bestS[worst]) {
                            bestN[worst] = u; bestRid[worst] = primRid; bestS[worst] = cost;
                        }
                    }
                }
            }
        }
        // 비용 오름차순 정렬
        for (int i = 1; i < cnt; i++) {
            int kn = bestN[i], kr = bestRid[i];
            float ks = bestS[i];
            int j = i - 1;
            while (j >= 0 && bestS[j] > ks) {
                bestN[j + 1] = bestN[j]; bestRid[j + 1] = bestRid[j]; bestS[j + 1] = bestS[j];
                j--;
            }
            bestN[j + 1] = kn; bestRid[j + 1] = kr; bestS[j + 1] = ks;
        }
        for (int i = 0; i < cnt; i++) outCosts[i] = bestS[i];
        return cnt == maxCand ? bestN : Arrays.copyOf(bestN, cnt);
    }

    /** 교차로 모따기(짧은 3~6m 조각) 왜곡을 막기 위해 u → e 방향으로 12~18m 앞까지의 현 방위를 잰다. */
    private static float outChordBearing(CorridorGraph g, int u, int e, double mpu) {
        int ux = g.nodeX[u], uy = g.nodeY[u];
        int cur = g.eTo[e];
        int prev = u;
        int rid = g.eRoadId[e];
        double cum = g.eDistU[e] * mpu;
        float baseB = Map2dRoute.bearing(ux, uy, g.nodeX[cur], g.nodeY[cur]);
        for (int hop = 0; hop < 3 && cum < 14.0; hop++) {
            int bestNext = -1;
            float bestDiff = 45f;
            float nextDist = 0f;
            for (int ne = g.head[cur]; ne >= 0; ne = g.eNext[ne]) {
                int w = g.eTo[ne];
                if (w == prev) continue;
                float nb = Map2dRoute.bearing(g.nodeX[cur], g.nodeY[cur], g.nodeX[w], g.nodeY[w]);
                float d = Math.abs(Map2dRoute.angleDiff(nb, baseB));
                if (g.eRoadId[ne] == rid) d *= 0.5f;
                if (d < bestDiff) {
                    bestDiff = d;
                    bestNext = w;
                    nextDist = (float) (g.eDistU[ne] * mpu);
                }
            }
            if (bestNext < 0) break;
            prev = cur;
            cur = bestNext;
            cum += nextDist;
        }
        return Map2dRoute.bearing(ux, uy, g.nodeX[cur], g.nodeY[cur]);
    }

    /** 역방향 간선(일방 진입 측도 포함) 중 u 로 들어오는 짧은 현(≤14m) 방위가 wantInAngle 과 maxErr 이내인 가지의 방위를 반환, 없으면 NaN. */
    private static float matchIncomingBranchAngle(CorridorGraph g, int u, int wantInAngle, float maxErr, double mpu) {
        if (wantInAngle < 0) return Float.NaN;
        int ux = g.nodeX[u], uy = g.nodeY[u];
        float bestB = Float.NaN;
        float bestErr = maxErr + 1f;
        for (int re = g.revHead[u]; re >= 0; re = g.revNext[re]) {
            int p = g.revFrom[re];
            int rid = g.eRoadId[re];
            float b1 = Map2dRoute.bearing(g.nodeX[p], g.nodeY[p], ux, uy);
            float err1 = Math.abs(Map2dRoute.angleDiff(b1, wantInAngle));
            if (err1 < bestErr) { bestErr = err1; bestB = b1; }
            double cum = g.eDistU[re] * mpu;
            int cur = p, child = u;
            for (int hop = 0; hop < 3 && cum < 12.0; hop++) {
                int bestPrev = -1;
                float nextD = 0f;
                for (int pe = g.revHead[cur]; pe >= 0; pe = g.revNext[pe]) {
                    int pp = g.revFrom[pe];
                    if (pp == child) continue;
                    if (g.eRoadId[pe] == rid || bestPrev < 0) {
                        bestPrev = pp;
                        nextD = (float) (g.eDistU[pe] * mpu);
                        if (g.eRoadId[pe] == rid) break;
                    }
                }
                if (bestPrev < 0) break;
                child = cur;
                cur = bestPrev;
                cum += nextD;
                float bk = Map2dRoute.bearing(g.nodeX[cur], g.nodeY[cur], ux, uy);
                float errk = Math.abs(Map2dRoute.angleDiff(bk, wantInAngle));
                if (errk < bestErr) { bestErr = errk; bestB = bk; }
            }
        }
        return bestErr <= maxErr ? bestB : Float.NaN;
    }

    private static boolean turnAngleMatches(int kind, float diff, boolean named) {
        if (kind == MapMotionView.TURN_UTURN) return Math.abs(diff) > 120f;
        if (kind == MapMotionView.TURN_KEEP_LEFT) return diff < -4f && diff > -80f;
        if (kind == MapMotionView.TURN_KEEP_RIGHT) return diff > 4f && diff < 80f;
        float minDeg = named ? 15f : 22f;
        if (kind == MapMotionView.TURN_LEFT) return diff < -minDeg && diff > -155f;
        if (kind == MapMotionView.TURN_RIGHT) return diff > minDeg && diff < 155f;
        return false;
    }

    private static float wantTurnAngleDeg(int kind) {
        return kind == MapMotionView.TURN_LEFT ? -90f
            : kind == MapMotionView.TURN_RIGHT ? 90f
            : kind == MapMotionView.TURN_KEEP_LEFT ? -25f
            : kind == MapMotionView.TURN_KEEP_RIGHT ? 25f
            : kind == MapMotionView.TURN_UTURN ? 180f : 0f;
    }

    /**
     * 1.0.139: TBT-유도 상태공간 (node, k, gapUsed) A* 통합 탐색.
     * - 다중 출발 후보(최대 5개 도로)에서 동시 출발
     * - 순정 회전 1..K 를 순서대로 만족하며 k→k+1 상태 전이
     * - OSM 단절(분리도로 중앙선 횡단·주차장/아파트 출구) 시 +25s 고비용 패널티와 강한 확증(도로명 또는 다음 inAngle)으로 45m 이내 가상 연결 1회 허용
     * - 모든 회전을 맞춘 뒤(k == K) 목적지까지 직결 A* 완성
     */
    static GuidedResult guidedAstar(CorridorGraph g, double cx, double cy, float initHeading, boolean useInitHeading,
            double mpu, int goalNode, Map2dRoute.Turn[] turns, int firstMetersOverride, double straightM, int onRoad) {
        if (g == null || goalNode < 0 || turns == null || turns.length == 0) return null;
        GuideTurn[] gt = buildGuideTurns(turns, firstMetersOverride, straightM);
        final int K = gt.length;
        if (K == 0) return null;

        float[] startCosts = new float[5];
        int[] starts = findStartCandidates(g, cx, cy, mpu, initHeading, useInitHeading, gt[0], startCosts);
        if (onRoad >= 0) {
            // 맞춘 도로 위 자리가 첫째 후보. 나머지는 맞춤이 틀렸을 때를 위해 덤을 얹어 남긴다
            int keep = Math.min(starts.length, startCosts.length - 1);
            int[] ns = new int[keep + 1];
            float[] nc = new float[startCosts.length];
            ns[0] = onRoad;
            for (int i = 0, k = 1; i < keep; i++) {
                if (starts[i] == onRoad) { ns = Arrays.copyOf(ns, ns.length - 1); continue; }
                ns[k] = starts[i];
                nc[k++] = startCosts[i] + OFF_ROAD_START_S;
            }
            starts = ns;
            startCosts = nc;
        }
        if (starts.length == 0) return null;

        // 각 단계 k 에서 남은 최소 예상 거리 합(허용 휴리스틱용) 및 거리 창 미리 계산
        double[] remLegSum = new double[K + 1];
        double[] winLo = new double[K], winHi = new double[K];
        for (int k = K - 1; k >= 0; k--) {
            remLegSum[k] = remLegSum[k + 1] + gt[k].legM;
            double w = gt[k].legM;
            double bef = Math.min(120.0, Math.max(45.0, w * 0.18));
            double aft = Math.min(150.0, Math.max(60.0, w * 0.20));
            winLo[k] = Math.max(0.0, w - bef);
            winHi[k] = w + aft;
        }

        final boolean hasRest = g.restrictionCount() > 0;
        int sCap = 2048;
        int[] sNode = new int[sCap];
        byte[] sStage = new byte[sCap];
        byte[] sGap = new byte[sCap];
        float[] sG = new float[sCap];
        float[] sLegM = new float[sCap];
        int[] sParent = new int[sCap];
        int[] sParentEdge = new int[sCap];
        int[] sJumpNode = new int[sCap];
        byte[] sStageStep = new byte[sCap];
        float[] sBrg = new float[sCap];
        boolean[] sHasBrg = new boolean[sCap];
        int sCount = 0;

        int tCap = 4096;
        long[] tKey = new long[tCap];
        int[] tVal = new int[tCap];
        Arrays.fill(tVal, -1);
        int tMask = tCap - 1;

        int hCap = 2048;
        int[] hState = new int[hCap];
        float[] hF = new float[hCap];
        float[] hG = new float[hCap];
        int hSize = 0;

        int gx = g.nodeX[goalNode], gy = g.nodeY[goalNode];

        // 다중 출발 후보 시드
        for (int i = 0; i < starts.length; i++) {
            int sn = starts[i];
            long sk = ((long) sn & 0xFFFFFFL);
            int slot = CorridorGraph.mix64(sk) & tMask;
            while (tVal[slot] >= 0 && tKey[slot] != sk) slot = (slot + 1) & tMask;
            if (tVal[slot] >= 0) continue;
            int sid = sCount++;
            tKey[slot] = sk;
            tVal[slot] = sid;
            sNode[sid] = sn;
            sStage[sid] = 0;
            sGap[sid] = 0;
            sG[sid] = startCosts[i];
            sLegM[sid] = 0f;
            sParent[sid] = -1;
            sParentEdge[sid] = -1;
            sJumpNode[sid] = -1;
            sStageStep[sid] = 0;
            sBrg[sid] = initHeading;
            sHasBrg[sid] = useInitHeading;
            double dGoal = Map2dRoute.hyp(gx - g.nodeX[sn], gy - g.nodeY[sn]) * mpu;
            float h0 = (float) (Math.max(dGoal, remLegSum[0] * 0.65) / MAX_SPEED_MPS) + K * 0.5f;
            int idx = hSize++;
            float nf = startCosts[i] + h0;
            while (idx > 0) {
                int p = (idx - 1) >>> 1;
                if (hF[p] <= nf) break;
                hState[idx] = hState[p]; hF[idx] = hF[p]; hG[idx] = hG[p];
                idx = p;
            }
            hState[idx] = sid; hF[idx] = nf; hG[idx] = startCosts[i];
        }

        long deadline = System.currentTimeMillis() + MAX_ASTAR_MS;
        int expanded = 0;
        int bestGoalState = -1;
        int bestGoalK = -1;
        float bestGoalG = Float.POSITIVE_INFINITY;

        while (hSize > 0) {
            int us = hState[0];
            float ug = hG[0];
            hSize--;
            if (hSize > 0) {
                int ln = hState[hSize];
                float lf = hF[hSize];
                float lg = hG[hSize];
                int idx = 0;
                while (true) {
                    int l = idx * 2 + 1, r = l + 1;
                    if (l >= hSize) break;
                    int sm = (r < hSize && hF[r] < hF[l]) ? r : l;
                    if (lf <= hF[sm]) break;
                    hState[idx] = hState[sm]; hF[idx] = hF[sm]; hG[idx] = hG[sm];
                    idx = sm;
                }
                hState[idx] = ln; hF[idx] = lf; hG[idx] = lg;
            }
            if (ug > sG[us] + 1e-4f) continue;
            expanded++;

            int u = sNode[us];
            int k = sStage[us] & 0xFF;
            int gap = sGap[us] & 0xFF;
            float legM = sLegM[us];

            if (u == goalNode) {
                if (k == K) {
                    bestGoalState = us;
                    bestGoalK = k;
                    break;
                }
                if (k > bestGoalK || (k == bestGoalK && ug < bestGoalG)) {
                    bestGoalState = us;
                    bestGoalK = k;
                    bestGoalG = ug;
                }
            }
            if (expanded >= MAX_GUIDED_EXPANDED || ((expanded & 511) == 0 && System.currentTimeMillis() > deadline)) {
                break;
            }

            // 짧은 현 진입 방위 계산(10~20m, 현재 단계 안에서 최대 5홉 역추적)
            float uBrg = sBrg[us];
            boolean uHasB = sHasBrg[us];
            int ux = g.nodeX[u], uy = g.nodeY[u];
            if (sParent[us] >= 0) {
                int curS = us;
                int backN = u;
                double backM = 0.0;
                for (int hop = 0; hop < 5; hop++) {
                    int ps = sParent[curS];
                    if (ps < 0) break;
                    int pn = sJumpNode[curS] >= 0 ? sJumpNode[curS] : sNode[ps];
                    double segM = Map2dRoute.hyp(g.nodeX[backN] - g.nodeX[pn], g.nodeY[backN] - g.nodeY[pn]) * mpu;
                    backN = pn;
                    backM += segM;
                    if (backM >= 10.0 || sStageStep[curS] != 0) break;
                    curS = ps;
                }
                if (backN != u && backM >= 2.0) {
                    uBrg = Map2dRoute.bearing(g.nodeX[backN], g.nodeY[backN], ux, uy);
                    uHasB = true;
                }
            }

            int uPe = sParentEdge[us];
            int uRoadId = uPe >= 0 ? g.eRoadId[uPe] : -1;
            int uPrevNode = sParent[us] >= 0 ? (sJumpNode[us] >= 0 ? sJumpNode[us] : sNode[sParent[us]]) : -1;
            boolean uIsLink = uPe >= 0 && Map2dData.isLink(g.eFlags[uPe] & 0xFF);
            boolean uHasRest = hasRest && uPe >= 0 && g.hasRestrictionAtNode(u);

            GuideTurn curT = k < K ? gt[k] : null;
            GuideTurn nextT = (k + 1 < K) ? gt[k + 1] : null;
            boolean inWindow = curT != null && legM >= winLo[k] && legM <= winHi[k];

            // 1) 정상 OSM 간선 확장
            for (int e = g.head[u]; e >= 0; e = g.eNext[e]) {
                int eRoad = g.eRoadId[e];
                if (uHasRest && g.isTurnRestricted(uRoadId, u, eRoad)) continue;
                int v = g.eTo[e];
                if (v == uPrevNode && (curT == null || curT.kind != MapMotionView.TURN_UTURN)) continue;
                float dm = (float) (g.eDistU[e] * mpu);
                int cls = g.eCls[e] & 0xFF;
                int fl = g.eFlags[e] & 0xFF;
                float spd = edgeSpeed(cls, fl);
                float segB = Map2dRoute.bearing(ux, uy, g.nodeX[v], g.nodeY[v]);
                float pen = 0f;
                if (uHasB) {
                    float diff = Math.abs(Map2dRoute.angleDiff(segB, uBrg));
                    if (sParent[us] < 0 && diff > 100f) pen = WRONG_START_HDG_PENALTY_S;
                    else if (diff > 45f) pen = TURN_PENALTY_S;
                    if (diff > 150f && pen < UTURN_PENALTY_S) pen = UTURN_PENALTY_S;
                }
                if (uPe >= 0 && !uIsLink && Map2dData.isLink(fl)) pen += LINK_ENTER_PENALTY_S;
                float edgeTime = dm / spd;

                // 1-A) 현재 단계 k 유지 (목표 회전 창을 너무 크게 지나쳤으면 가지치기)
                float nextLeg = legM + dm;
                boolean canStay = (k == K) || (nextLeg <= winHi[k] + 45.0);
                if (canStay) {
                    float ng = ug + edgeTime + pen;
                    int nk = k;
                    float nLeg = nextLeg;
                    byte stepMark = 0;
                    // 고가/지하 직진 회전은 창 통과 시 자동 전이
                    if (curT != null && curT.isStraightLayer && nextLeg >= curT.legM - 35.0) {
                        int oLayer = (fl & Map2dData.F_BRIDGE) != 0 ? Map2dRoute.LAYER_BRIDGE
                            : (fl & Map2dData.F_TUNNEL) != 0 ? Map2dRoute.LAYER_TUNNEL : Map2dRoute.LAYER_NONE;
                        float lCost = oLayer == curT.layerHint ? 1.0f : (oLayer != Map2dRoute.LAYER_NONE ? 14.0f : 6.0f);
                        ng = ug + edgeTime + lCost;
                        nk = k + 1;
                        nLeg = 0f;
                        stepMark = 1;
                    }
                    int vKeyRoad = (hasRest && g.hasRestrictionAtNode(v)) ? eRoad : 0;
                    long vk = (((long) vKeyRoad) << 28) | ((long) gap << 27) | ((long) nk << 24) | (v & 0xFFFFFFL);
                    if ((sCount + 1) * 2 >= tKey.length) {
                        long[] ok = tKey; int[] ov = tVal; int nc = ok.length * 2;
                        tKey = new long[nc]; tVal = new int[nc]; Arrays.fill(tVal, -1); tMask = nc - 1;
                        for (int q = 0; q < ok.length; q++) {
                            if (ov[q] < 0) continue;
                            int sl = CorridorGraph.mix64(ok[q]) & tMask;
                            while (tVal[sl] >= 0) sl = (sl + 1) & tMask;
                            tKey[sl] = ok[q]; tVal[sl] = ov[q];
                        }
                    }
                    int sl = CorridorGraph.mix64(vk) & tMask;
                    while (tVal[sl] >= 0 && tKey[sl] != vk) sl = (sl + 1) & tMask;
                    int vs = tVal[sl];
                    if (vs < 0) {
                        vs = sCount++;
                        if (vs >= sNode.length) {
                            int nc = sNode.length * 2;
                            sNode = Arrays.copyOf(sNode, nc); sStage = Arrays.copyOf(sStage, nc);
                            sGap = Arrays.copyOf(sGap, nc); sG = Arrays.copyOf(sG, nc);
                            sLegM = Arrays.copyOf(sLegM, nc); sParent = Arrays.copyOf(sParent, nc);
                            sParentEdge = Arrays.copyOf(sParentEdge, nc); sJumpNode = Arrays.copyOf(sJumpNode, nc);
                            sStageStep = Arrays.copyOf(sStageStep, nc); sBrg = Arrays.copyOf(sBrg, nc);
                            sHasBrg = Arrays.copyOf(sHasBrg, nc);
                        }
                        sG[vs] = Float.POSITIVE_INFINITY;
                        tKey[sl] = vk; tVal[sl] = vs;
                    }
                    if (ng < sG[vs]) {
                        sNode[vs] = v; sStage[vs] = (byte) nk; sGap[vs] = (byte) gap;
                        sG[vs] = ng; sLegM[vs] = nLeg; sParent[vs] = us; sParentEdge[vs] = e;
                        sJumpNode[vs] = -1; sStageStep[vs] = stepMark; sBrg[vs] = segB; sHasBrg[vs] = true;
                        double dG = Map2dRoute.hyp(gx - g.nodeX[v], gy - g.nodeY[v]) * mpu;
                        float hv = (float) (Math.max(dG, remLegSum[nk] * 0.65) / MAX_SPEED_MPS) + (K - nk) * 0.5f;
                        float nf = ng + hv;
                        if (hSize >= hState.length) {
                            int nc = hState.length * 2;
                            hState = Arrays.copyOf(hState, nc); hF = Arrays.copyOf(hF, nc); hG = Arrays.copyOf(hG, nc);
                        }
                        int idx = hSize++;
                        while (idx > 0) {
                            int p = (idx - 1) >>> 1;
                            if (hF[p] <= nf) break;
                            hState[idx] = hState[p]; hF[idx] = hF[p]; hG[idx] = hG[p];
                            idx = p;
                        }
                        hState[idx] = vs; hF[idx] = nf; hG[idx] = ng;
                    }
                }

                // 1-B) 회전 조건 만족 시 다음 단계 k → k+1 전이
                if (inWindow && !curT.isStraightLayer) {
                    float refIn = uHasB ? uBrg : (curT.inAngle >= 0 ? curT.inAngle : segB);
                    float inErr = curT.inAngle >= 0 ? Math.abs(Map2dRoute.angleDiff(refIn, curT.inAngle)) : -1f;
                    if (inErr > 68f && curT.inAngle >= 0) {
                        float brIn = matchIncomingBranchAngle(g, u, curT.inAngle, 45f, mpu);
                        if (!Float.isNaN(brIn)) {
                            refIn = brIn;
                            inErr = Math.abs(Map2dRoute.angleDiff(brIn, curT.inAngle));
                        }
                    }
                    if (inErr < 0f || inErr <= 68f || (sParent[us] < 0 && legM < 8f && !useInitHeading)) {
                        float outB = outChordBearing(g, u, e, mpu);
                        float turnDiff = Map2dRoute.angleDiff(outB, refIn);
                        String eNm = g.eName[e];
                        String eNmN = Map2dRoute.norm(eNm);
                        boolean named = !curT.nameNorm.isEmpty() && Map2dRoute.nameMatchNorm(curT.nameNorm, eNmN);
                        if (turnAngleMatches(curT.kind, turnDiff, named)) {
                            boolean contradicts = curT.roadName && Map2dRoute.isRoadNameNorm(eNmN) && !named;
                            // 순정·OSM 둘 다 도로명(…로·…길)인데 서로 다른 도로면 오매칭 차단
                            if (contradicts) continue;
                            float outErr = curT.outAngle >= 0 ? Math.abs(Map2dRoute.angleDiff(outB, curT.outAngle)) : -1f;
                            // 1.0.144/1.0.161: 순정 진출 방위(outAngle)와 크게 어긋나는 갈래(다지 교차로·Y자 분기 오탐) 차단
                            if (outErr >= 0f && !named && curT.kind != MapMotionView.TURN_UTURN && outErr > 58f) continue;
                            // 순정이 명확한 도로명을 요구하는데 무명 주차장/통로(cls>=6)로 빠지는 오매칭 억제
                            if (curT.roadName && !named && cls >= 6) {
                                boolean nextAlign = (outErr >= 0f && outErr <= 22f)
                                    || (nextT != null && nextT.inAngle >= 0 && nextT.legM <= 450.0
                                        && Math.abs(Map2dRoute.angleDiff(outB, nextT.inAngle)) <= 20f);
                                if (!nextAlign) continue;
                            }
                            float distErr = (float) Math.abs(legM - curT.legM);
                            float angErr = Math.abs(Map2dRoute.angleDiff(turnDiff, wantTurnAngleDeg(curT.kind)));
                            float nextPen = 0f;
                            if (nextT != null && nextT.inAngle >= 0 && nextT.legM <= 550.0) {
                                float ne = Math.abs(Map2dRoute.angleDiff(outB, nextT.inAngle));
                                nextPen = ne * (float) Math.max(0.02, 0.14 * (1.0 - nextT.legM / 600.0));
                                if (nextT.legM <= 180.0 && ne > 110f) nextPen += 18f;
                            }
                            float stageCost = STAGE_BASE_S
                                + distErr * 0.08f
                                + angErr * 0.04f
                                + (inErr >= 0f ? inErr * 0.06f : 0f)
                                + (outErr >= 0f ? outErr * 0.14f : 0f)
                                + (named ? -11.0f : (curT.roadName ? 6.0f : 0f))
                                + (cls >= 6 ? 8.0f : 0f)
                                + nextPen;
                            if (stageCost < 0.5f) stageCost = 0.5f;
                            int nk = k + 1;
                            float ng = ug + edgeTime + stageCost;
                            int vKeyRoad = (hasRest && g.hasRestrictionAtNode(v)) ? eRoad : 0;
                            long vk = (((long) vKeyRoad) << 28) | ((long) gap << 27) | ((long) nk << 24) | (v & 0xFFFFFFL);
                            if ((sCount + 1) * 2 >= tKey.length) {
                                long[] ok = tKey; int[] ov = tVal; int nc = ok.length * 2;
                                tKey = new long[nc]; tVal = new int[nc]; Arrays.fill(tVal, -1); tMask = nc - 1;
                                for (int q = 0; q < ok.length; q++) {
                                    if (ov[q] < 0) continue;
                                    int sl = CorridorGraph.mix64(ok[q]) & tMask;
                                    while (tVal[sl] >= 0) sl = (sl + 1) & tMask;
                                    tKey[sl] = ok[q]; tVal[sl] = ov[q];
                                }
                            }
                            int sl = CorridorGraph.mix64(vk) & tMask;
                            while (tVal[sl] >= 0 && tKey[sl] != vk) sl = (sl + 1) & tMask;
                            int vs = tVal[sl];
                            if (vs < 0) {
                                vs = sCount++;
                                if (vs >= sNode.length) {
                                    int nc = sNode.length * 2;
                                    sNode = Arrays.copyOf(sNode, nc); sStage = Arrays.copyOf(sStage, nc);
                                    sGap = Arrays.copyOf(sGap, nc); sG = Arrays.copyOf(sG, nc);
                                    sLegM = Arrays.copyOf(sLegM, nc); sParent = Arrays.copyOf(sParent, nc);
                                    sParentEdge = Arrays.copyOf(sParentEdge, nc); sJumpNode = Arrays.copyOf(sJumpNode, nc);
                                    sStageStep = Arrays.copyOf(sStageStep, nc); sBrg = Arrays.copyOf(sBrg, nc);
                                    sHasBrg = Arrays.copyOf(sHasBrg, nc);
                                }
                                sG[vs] = Float.POSITIVE_INFINITY;
                                tKey[sl] = vk; tVal[sl] = vs;
                            }
                            if (ng < sG[vs]) {
                                sNode[vs] = v; sStage[vs] = (byte) nk; sGap[vs] = (byte) gap;
                                sG[vs] = ng; sLegM[vs] = dm; sParent[vs] = us; sParentEdge[vs] = e;
                                sJumpNode[vs] = -1; sStageStep[vs] = 1; sBrg[vs] = segB; sHasBrg[vs] = true;
                                double dG = Map2dRoute.hyp(gx - g.nodeX[v], gy - g.nodeY[v]) * mpu;
                                float hv = (float) (Math.max(dG, remLegSum[nk] * 0.65) / MAX_SPEED_MPS) + (K - nk) * 0.5f;
                                float nf = ng + hv;
                                if (hSize >= hState.length) {
                                    int nc = hState.length * 2;
                                    hState = Arrays.copyOf(hState, nc); hF = Arrays.copyOf(hF, nc); hG = Arrays.copyOf(hG, nc);
                                }
                                int idx = hSize++;
                                while (idx > 0) {
                                    int p = (idx - 1) >>> 1;
                                    if (hF[p] <= nf) break;
                                    hState[idx] = hState[p]; hF[idx] = hF[p]; hG[idx] = hG[p];
                                    idx = p;
                                }
                                hState[idx] = vs; hF[idx] = nf; hG[idx] = ng;
                            }
                        }
                    }
                }
            }

            // 2) 범용 단절 브리지 (OSM 중앙선 횡단·주차장/아파트 출구 누락 대응):
            //    gap == 0, 조밀한 회전 창([-55m, +65m]), 강한 확증(도로명 또는 다음 회전 inAngle ≤22°) 필수, +25s 고비용 패널티.
            if (curT != null && !curT.isStraightLayer && gap == 0
                    && (curT.kind == MapMotionView.TURN_LEFT || curT.kind == MapMotionView.TURN_RIGHT || curT.kind == MapMotionView.TURN_UTURN)
                    && legM >= Math.max(0.0, curT.legM - 55.0) && legM <= curT.legM + 65.0) {
                float refIn = Float.NaN;
                float inErr = -1f;
                if (curT.inAngle >= 0) {
                    if (uHasB && Math.abs(Map2dRoute.angleDiff(uBrg, curT.inAngle)) <= 45f) {
                        refIn = uBrg;
                        inErr = Math.abs(Map2dRoute.angleDiff(uBrg, curT.inAngle));
                    } else {
                        float brIn = matchIncomingBranchAngle(g, u, curT.inAngle, 45f, mpu);
                        if (!Float.isNaN(brIn)) {
                            refIn = brIn;
                            inErr = Math.abs(Map2dRoute.angleDiff(brIn, curT.inAngle));
                        }
                    }
                } else if (uHasB) {
                    refIn = uBrg;
                }
                if (!Float.isNaN(refIn)) {
                    int cell = g.gridCellU;
                    int ugx = CorridorGraph.floorDiv(ux, cell), ugy = CorridorGraph.floorDiv(uy, cell);
                    for (int ngx = ugx - 1; ngx <= ugx + 1; ngx++) {
                        for (int ngy = ugy - 1; ngy <= ugy + 1; ngy++) {
                            for (int bv = g.gridCellHead(ngx, ngy); bv >= 0; bv = g.gridNext[bv]) {
                                if (bv == u || g.head[bv] < 0) continue;
                                double jdm = Map2dRoute.hyp(g.nodeX[bv] - ux, g.nodeY[bv] - uy) * mpu;
                                if (jdm < MIN_GAP_BRIDGE_M || jdm > MAX_GAP_BRIDGE_M) continue;
                                float jumpB = Map2dRoute.bearing(ux, uy, g.nodeX[bv], g.nodeY[bv]);
                                // 뒤쪽으로 되돌아 뛰어넘는 오탐 방지
                                if (curT.kind != MapMotionView.TURN_UTURN && Math.abs(Map2dRoute.angleDiff(jumpB, refIn)) > 140f) continue;
                                for (int e2 = g.head[bv]; e2 >= 0; e2 = g.eNext[e2]) {
                                    int cls2 = g.eCls[e2] & 0xFF;
                                    if (cls2 > 5) continue;
                                    int rid2 = g.eRoadId[e2];
                                    if (rid2 == uRoadId) continue;
                                    float outB = outChordBearing(g, bv, e2, mpu);
                                    float turnDiff = Map2dRoute.angleDiff(outB, refIn);
                                    String nm2 = g.eName[e2];
                                    String nm2N = Map2dRoute.norm(nm2);
                                    boolean named = !curT.nameNorm.isEmpty() && Map2dRoute.nameMatchNorm(curT.nameNorm, nm2N);
                                    if (!turnAngleMatches(curT.kind, turnDiff, named)) continue;
                                    // 순정이 명확한 도로명(…로·…길)을 요구하는 단절 브리지는 도로명 일치를 필수 조건으로 둔다.
                                    if (curT.roadName && !named) continue;
                                    boolean hasNextIn = nextT != null && nextT.inAngle >= 0 && nextT.legM <= 600.0;
                                    float nextErr = hasNextIn ? Math.abs(Map2dRoute.angleDiff(outB, nextT.inAngle)) : -1f;
                                    float outErr2 = curT.outAngle >= 0 ? Math.abs(Map2dRoute.angleDiff(outB, curT.outAngle)) : -1f;
                                    if (outErr2 >= 0f && !named && curT.kind != MapMotionView.TURN_UTURN && outErr2 > 55f) continue;
                                    boolean nextOk = !curT.roadName && cls2 <= 4
                                        && ((hasNextIn && nextErr <= 18f) || (outErr2 >= 0f && outErr2 <= 18f));
                                    if (!named && !nextOk) continue;
                                    if (named && hasNextIn && nextErr > 65f) continue;

                                    int w = g.eTo[e2];
                                    float dm2 = (float) (g.eDistU[e2] * mpu);
                                    float spd2 = edgeSpeed(cls2, g.eFlags[e2] & 0xFF);
                                    float distErr = (float) Math.abs(legM - curT.legM);
                                    float angErr = Math.abs(Map2dRoute.angleDiff(turnDiff, wantTurnAngleDeg(curT.kind)));
                                    float stageCost = STAGE_BASE_S
                                        + distErr * 0.08f
                                        + angErr * 0.04f
                                        + (inErr >= 0f ? inErr * 0.06f : 0f)
                                        + (outErr2 >= 0f ? outErr2 * 0.14f : 0f)
                                        + (named ? -11.0f : 0f)
                                        + (hasNextIn ? nextErr * 0.08f : 0f);
                                    if (stageCost < 0.5f) stageCost = 0.5f;
                                    int nk = k + 1;
                                    float ng = ug + (float) (jdm / 4.0) + GAP_BRIDGE_PENALTY_S + dm2 / spd2 + stageCost;
                                    int wKeyRoad = (hasRest && g.hasRestrictionAtNode(w)) ? rid2 : 0;
                                    long wk = (((long) wKeyRoad) << 28) | (1L << 27) | ((long) nk << 24) | (w & 0xFFFFFFL);
                                    if ((sCount + 1) * 2 >= tKey.length) {
                                        long[] ok = tKey; int[] ov = tVal; int nc = ok.length * 2;
                                        tKey = new long[nc]; tVal = new int[nc]; Arrays.fill(tVal, -1); tMask = nc - 1;
                                        for (int q = 0; q < ok.length; q++) {
                                            if (ov[q] < 0) continue;
                                            int sl = CorridorGraph.mix64(ok[q]) & tMask;
                                            while (tVal[sl] >= 0) sl = (sl + 1) & tMask;
                                            tKey[sl] = ok[q]; tVal[sl] = ov[q];
                                        }
                                    }
                                    int sl = CorridorGraph.mix64(wk) & tMask;
                                    while (tVal[sl] >= 0 && tKey[sl] != wk) sl = (sl + 1) & tMask;
                                    int ws = tVal[sl];
                                    if (ws < 0) {
                                        ws = sCount++;
                                        if (ws >= sNode.length) {
                                            int nc = sNode.length * 2;
                                            sNode = Arrays.copyOf(sNode, nc); sStage = Arrays.copyOf(sStage, nc);
                                            sGap = Arrays.copyOf(sGap, nc); sG = Arrays.copyOf(sG, nc);
                                            sLegM = Arrays.copyOf(sLegM, nc); sParent = Arrays.copyOf(sParent, nc);
                                            sParentEdge = Arrays.copyOf(sParentEdge, nc); sJumpNode = Arrays.copyOf(sJumpNode, nc);
                                            sStageStep = Arrays.copyOf(sStageStep, nc); sBrg = Arrays.copyOf(sBrg, nc);
                                            sHasBrg = Arrays.copyOf(sHasBrg, nc);
                                        }
                                        sG[ws] = Float.POSITIVE_INFINITY;
                                        tKey[sl] = wk; tVal[sl] = ws;
                                    }
                                    if (ng < sG[ws]) {
                                        sNode[ws] = w; sStage[ws] = (byte) nk; sGap[ws] = 1;
                                        sG[ws] = ng; sLegM[ws] = dm2; sParent[ws] = us; sParentEdge[ws] = e2;
                                        sJumpNode[ws] = bv; sStageStep[ws] = 1;
                                        sBrg[ws] = Map2dRoute.bearing(g.nodeX[bv], g.nodeY[bv], g.nodeX[w], g.nodeY[w]);
                                        sHasBrg[ws] = true;
                                        double dG = Map2dRoute.hyp(gx - g.nodeX[w], gy - g.nodeY[w]) * mpu;
                                        float hv = (float) (Math.max(dG, remLegSum[nk] * 0.65) / MAX_SPEED_MPS) + (K - nk) * 0.5f;
                                        float nf = ng + hv;
                                        if (hSize >= hState.length) {
                                            int nc = hState.length * 2;
                                            hState = Arrays.copyOf(hState, nc); hF = Arrays.copyOf(hF, nc); hG = Arrays.copyOf(hG, nc);
                                        }
                                        int idx = hSize++;
                                        while (idx > 0) {
                                            int p = (idx - 1) >>> 1;
                                            if (hF[p] <= nf) break;
                                            hState[idx] = hState[p]; hF[idx] = hF[p]; hG[idx] = hG[p];
                                            idx = p;
                                        }
                                        hState[idx] = ws; hF[idx] = nf; hG[idx] = ng;
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        if (bestGoalState < 0 || bestGoalK < 1) return null;

        // 경로 복원(가상 브리지 경유 노드 bv 포함)
        int ptLen = 0;
        for (int c = bestGoalState; c >= 0; c = sParent[c]) {
            ptLen++;
            if (sJumpNode[c] >= 0) ptLen++;
        }
        int[] nodes = new int[ptLen];
        String[] names = new String[ptLen];
        double totM = 0.0;
        int firstTurnPt = -1;
        int lastMatchedPt = -1;
        int pos = ptLen - 1;
        int c = bestGoalState;
        while (c >= 0) {
            int pe = sParentEdge[c];
            nodes[pos] = sNode[c];
            names[pos] = pe >= 0 ? g.eName[pe] : "";
            if (sStageStep[c] != 0) {
                if (lastMatchedPt < 0) lastMatchedPt = pos;
                if ((sStage[c] & 0xFF) == 1) firstTurnPt = sJumpNode[c] >= 0 ? pos - 1 : Math.max(0, pos - 1);
            }
            if (pe >= 0) totM += g.eDistU[pe] * mpu;
            pos--;
            if (sJumpNode[c] >= 0) {
                int jn = sJumpNode[c];
                nodes[pos] = jn;
                names[pos] = pe >= 0 ? g.eName[pe] : "";
                int pn = sNode[sParent[c]];
                totM += Map2dRoute.hyp(g.nodeX[jn] - g.nodeX[pn], g.nodeY[jn] - g.nodeY[pn]) * mpu;
                pos--;
            }
            c = sParent[c];
        }
        if (lastMatchedPt < 0) lastMatchedPt = ptLen - 1;
        return new GuidedResult(nodes, names, totM, bestGoalK, K, firstTurnPt, lastMatchedPt + 1,
            sGap[bestGoalState] & 0xFF, expanded);
    }

    /**
     * 직진하며 순정 첫 회전 지점(거리·방향·도로명·진입방위 일치)을 찾아 꺾어 들어간 노드를 경유지로 잡는다.
     * (Phase 1b 에서 12/17 주행 '냉천로' 좌회전을 찾아 -0.3%, 5/5 회전 일치를 복원한 방식).
     */
    private static final class AnchorResult {
        int[] prefixNodes;
        String[] prefixNames;
        int anchorNode;
        float anchorHeading;
        double prefixMeters;
        int turnPtIdx;
    }

    private static AnchorResult findStockTurnAnchor(CorridorGraph g, int startNode, float headingDeg, double mpu,
            Map2dRoute.Turn[] turns, int firstMetersOverride) {
        if (turns == null || turns.length == 0) return null;
        Map2dRoute.Turn t = turns[0];
        int wantK = t.kind;
        if (wantK != MapMotionView.TURN_LEFT && wantK != MapMotionView.TURN_RIGHT
                && wantK != MapMotionView.TURN_KEEP_LEFT && wantK != MapMotionView.TURN_KEEP_RIGHT
                && wantK != MapMotionView.TURN_UTURN) return null;
        int rd = firstMetersOverride >= 0 ? firstMetersOverride : t.meters;
        if (rd < 15 || rd > 3000) return null;

        int[] pNodes = new int[256];
        String[] pNames = new String[256];
        int pn = 0;
        pNodes[pn] = startNode;
        pNames[pn] = "";
        pn++;

        int cur = startNode, prev = -1, prevRoadId = -1;
        boolean prevLink = false;
        float prevB = headingDeg;
        double walked = 0.0;
        // 방문 체크(소규모 선형 검색: 최대 256)
        AnchorResult best = null;
        double bestScore = Double.MAX_VALUE;
        double winLo = Math.max(0.0, rd - 90.0), winHi = rd + 110.0;

        for (int step = 0; step < 250; step++) {
            int ux = g.nodeX[cur], uy = g.nodeY[cur];
            if (walked >= winLo && walked <= winHi) {
                float inErr = t.inAngle >= 0 ? Math.abs(Map2dRoute.angleDiff(prevB, t.inAngle)) : -1f;
                if (inErr < 0 || inErr <= 75f) {
                    for (int e = g.head[cur]; e >= 0; e = g.eNext[e]) {
                        int nb = g.eTo[e];
                        if (nb == prev) continue;
                        if (prevRoadId >= 0 && g.isTurnRestricted(prevRoadId, cur, g.eRoadId[e])) continue;
                        float outB = Map2dRoute.bearing(ux, uy, g.nodeX[nb], g.nodeY[nb]);
                        float diff = Map2dRoute.angleDiff(outB, prevB);
                        boolean match;
                        if (wantK == MapMotionView.TURN_LEFT || wantK == MapMotionView.TURN_KEEP_LEFT) {
                            match = diff < -20f && diff > -155f;
                        } else if (wantK == MapMotionView.TURN_RIGHT || wantK == MapMotionView.TURN_KEEP_RIGHT) {
                            match = diff > 20f && diff < 155f;
                        } else {
                            match = Math.abs(diff) > 120f;
                        }
                        if (!match) continue;
                        String nm = g.eName[e];
                        boolean nmHit = !t.nameNorm.isEmpty() && Map2dRoute.nameMatch(t.nameNorm, nm);
                        boolean oLink = Map2dData.isLink(g.eFlags[e] & 0xFF);
                        double wantAng = (wantK == MapMotionView.TURN_KEEP_LEFT || wantK == MapMotionView.TURN_KEEP_RIGHT) ? 35.0 : 90.0;
                        double linkBonus = ((wantK == MapMotionView.TURN_KEEP_LEFT || wantK == MapMotionView.TURN_KEEP_RIGHT) && !prevLink && oLink) ? -10.0 : 0.0;
                        double sc = Math.abs(walked - rd) * 0.8
                            + Math.abs(Math.abs(diff) - wantAng) * 0.3
                            + (nmHit ? -80.0 : 0.0)
                            + linkBonus
                            + (g.eCls[e] & 0xFF) * 4.0
                            + (inErr >= 0 ? inErr * 0.3 : 0.0);
                        if (sc < bestScore) {
                            bestScore = sc;
                            AnchorResult ar = new AnchorResult();
                            ar.prefixNodes = Arrays.copyOf(pNodes, pn + 1);
                            ar.prefixNames = Arrays.copyOf(pNames, pn + 1);
                            ar.prefixNodes[pn] = nb;
                            ar.prefixNames[pn] = nm;
                            ar.anchorNode = nb;
                            ar.anchorHeading = outB;
                            ar.prefixMeters = walked + g.eDistU[e] * mpu;
                            ar.turnPtIdx = pn - 1;
                            best = ar;
                        }
                    }
                }
            }
            if (walked > winHi) break;
            // 가장 곧게 이어지는 다음 간선
            int bestE = -1;
            double bestS = Double.MAX_VALUE;
            float bestOutB = prevB;
            for (int e = g.head[cur]; e >= 0; e = g.eNext[e]) {
                int nb = g.eTo[e];
                if (nb == prev) continue;
                if (prevRoadId >= 0 && g.isTurnRestricted(prevRoadId, cur, g.eRoadId[e])) continue;
                boolean seen = false;
                for (int q = 0; q < pn; q++) if (pNodes[q] == nb) { seen = true; break; }
                if (seen) continue;
                float outB = Map2dRoute.bearing(ux, uy, g.nodeX[nb], g.nodeY[nb]);
                float diff = Math.abs(Map2dRoute.angleDiff(outB, prevB));
                if (diff > 60f) continue;
                boolean oLink = Map2dData.isLink(g.eFlags[e] & 0xFF);
                double s = diff + (g.eCls[e] & 0xFF) * 2.0 + (!prevLink && oLink ? 20.0 : 0.0);
                if (s < bestS) {
                    bestS = s;
                    bestE = e;
                    bestOutB = outB;
                }
            }
            if (bestE < 0) break;
            int nb = g.eTo[bestE];
            walked += g.eDistU[bestE] * mpu;
            prev = cur;
            cur = nb;
            prevRoadId = g.eRoadId[bestE];
            prevLink = Map2dData.isLink(g.eFlags[bestE] & 0xFF);
            prevB = bestOutB;
            if (pn >= pNodes.length) {
                pNodes = Arrays.copyOf(pNodes, pNodes.length * 2);
                pNames = Arrays.copyOf(pNames, pNames.length * 2);
            }
            pNodes[pn] = cur;
            pNames[pn] = g.eName[bestE];
            pn++;
        }
        return best;
    }

    private static float[] toRelativePts(CorridorGraph g, int[] nodes, double originX, double originY) {
        float[] pts = new float[nodes.length * 2];
        for (int i = 0; i < nodes.length; i++) {
            int id = nodes[i];
            pts[i * 2] = (float) (g.nodeX[id] - originX);
            pts[i * 2 + 1] = (float) (g.nodeY[id] - originY);
        }
        return pts;
    }

    /**
     * 메인 진입점(백그라운드 스레드 전용):
     * 1) 현재 위치 → 목적지 직접 A* (빠른 경로: 모든 검사 회전+거리 일치 시 즉시 확정)
     * 2) 불일치·부분일치 시 TBT-유도 상태공간 (node, k) 통합 탐색(다중 출발 후보 + 범용 45m 단절 브리지)
     * 3) 보조: tracePrefix / CorridorGraph 1차 회전 경유 재탐색
     * 4) 끝내 순정 바로 앞 회전과 모순(firstMissed 또는 t=0/N)이면 오경로를 그리지 않고 null 반환(Map2dRoute 안전 폴백).
     */
    static Plan compute(Map2dData data, double cx, double cy, float headingDeg, boolean useHeading, double mpu,
            double destX, double destY, int waypointCount, int stockTotalMeters,
            Map2dRoute.Turn[] turns, int firstMetersOverride,
            Map2dRoute.Result tracePrefix, double traceCx, double traceCy, int routeEpoch) {
        return compute(data, cx, cy, headingDeg, useHeading, mpu, destX, destY, waypointCount, stockTotalMeters,
            turns, firstMetersOverride, tracePrefix, traceCx, traceCy, routeEpoch, -1, null);
    }

    /**
     * 1.0.154: startRoadId = 도로 맞춤(Map2dMatcher)이 믿는 지금 도로 id(모르면 -1). 이때 (cx,cy)·headingDeg 는 그 도로 위 자리·방위여야 한다.
     * 예전엔 GPS 에서 가장 가까운 '꼭짓점'에서 출발해, 꼭짓점이 듬성듬성한 큰길을 달려도 촘촘한 옆 골목 꼭짓점에서 안내선이 시작됐다.
     */
    static Plan compute(Map2dData data, double cx, double cy, float headingDeg, boolean useHeading, double mpu,
            double destX, double destY, int waypointCount, int stockTotalMeters,
            Map2dRoute.Turn[] turns, int firstMetersOverride,
            Map2dRoute.Result tracePrefix, double traceCx, double traceCy, int routeEpoch, int startRoadId) {
        return compute(data, cx, cy, headingDeg, useHeading, mpu, destX, destY, waypointCount, stockTotalMeters,
            turns, firstMetersOverride, tracePrefix, traceCx, traceCy, routeEpoch, startRoadId, null);
    }

    /**
     * 1.0.161: startRoadId(1.0.154) + 학습된 영구 도로 앵커(hintAnchors: [wx0, wy0, hdg0, ...]) 통합 진입점.
     * - 학습 앵커를 통과한 경로가 순정 바로 앞 회전과 모순되지 않으면 learned-ok 로 채택한다.
     * - 앵커가 없거나 모순되면 기존 1.0.140/1.0.154 엔진(direct → guidedAstar → trace/turn)으로 안전 폴백한다.
     */
    static Plan compute(Map2dData data, double cx, double cy, float headingDeg, boolean useHeading, double mpu,
            double destX, double destY, int waypointCount, int stockTotalMeters,
            Map2dRoute.Turn[] turns, int firstMetersOverride,
            Map2dRoute.Result tracePrefix, double traceCx, double traceCy, int routeEpoch, int startRoadId,
            double[] hintAnchors) {
        long t0 = System.currentTimeMillis();
        if (data == null || mpu <= 0) return null;
        double straightM = Map2dRoute.hyp(destX - cx, destY - cy) * mpu;
        if (straightM < 25.0 || straightM > MAX_STRAIGHT_M) return null;

        CorridorGraph g = loadCorridor(data, cx, cy, destX, destY);
        if (g == null || g.nodeCount < 2) return null;

        int onRoad = startRoadId >= 0 ? insertStart(g, cx, cy, headingDeg, mpu, startRoadId) : -1;
        int startNode = onRoad >= 0 ? onRoad : nearestNode(g, cx, cy, 120.0 / mpu, headingDeg, useHeading);
        int goalNode = nearestNode(g, destX, destY, 150.0 / mpu, 0f, false);
        if (startNode < 0 || goalNode < 0) return null;

        // 0) 2층 안전망: 주행 자동 학습으로 확보된 경유 앵커가 있으면 순정 도로 순서를 우선 복원한다.
        if (hintAnchors != null && hintAnchors.length >= 3) {
            Plan learned = computeViaHintAnchors(g, startNode, goalNode, cx, cy, destX, destY, headingDeg, useHeading,
                mpu, waypointCount, stockTotalMeters, turns, firstMetersOverride, routeEpoch, hintAnchors, t0);
            if (learned != null) return learned;
        }

        // 1) 현재 위치 → 목적지 직접 길찾기
        PathNodes direct = astar(g, startNode, goalNode, mpu, headingDeg, useHeading);
        if (direct == null || direct.nodes.length < 2) return null;

        float[] directPts = toRelativePts(g, direct.nodes, cx, cy);
        CheckResult c1 = crossCheck(directPts, direct.names, direct.totalMeters, stockTotalMeters,
            turns, firstMetersOverride, waypointCount, mpu);
        long elapsed = System.currentTimeMillis() - t0;

        if (c1.ok && (c1.checkedTurns == 0 || c1.matchedTurns == c1.checkedTurns)) {
            String sum = "direct-ok " + Math.round(direct.totalMeters) + "m/" + stockTotalMeters
                + "m t=" + c1.matchedTurns + "/" + c1.checkedTurns + " " + elapsed + "ms";
            return new Plan(cx, cy, destX, destY, directPts, direct.names, direct.nodes.length, direct.totalMeters,
                c1.firstTurnPt, true, false, waypointCount, routeEpoch, sum, elapsed);
        }

        // 2) TBT-유도 상태공간 (node, k) 통합 탐색: 선택지 길·골목 모호성·OSM 단절(45m)을 한 번에 해결
        Plan bestReroute = null;
        CheckResult bestCheck = null;
        int bestMatched = -1;

        if (turns != null && turns.length > 0) {
            GuidedResult gr = guidedAstar(g, cx, cy, headingDeg, useHeading, mpu, goalNode, turns, firstMetersOverride, straightM, onRoad);
            if (gr != null && gr.nodes.length >= 2) {
                float[] gPts = toRelativePts(g, gr.nodes, cx, cy);
                CheckResult cG = crossCheck(gPts, gr.names, gr.totalMeters, stockTotalMeters,
                    turns, firstMetersOverride, waypointCount, mpu);
                long elG = System.currentTimeMillis() - t0;
                double turnSum = 0.0;
                for (int ti = 0; ti < Math.min(5, turns.length); ti++) {
                    int tm = (ti == 0 && firstMetersOverride >= 0) ? firstMetersOverride : Math.max(0, turns[ti].meters);
                    turnSum += tm;
                }
                double refMaxM = Math.max(stockTotalMeters > 0 ? stockTotalMeters : 0, turnSum);
                boolean lenSane = refMaxM <= 0 || gr.totalMeters <= Math.max(refMaxM * 1.38 + 250.0, refMaxM + 400.0);
                // 모든 순정 회전을 상태공간에서 순서대로 통과(gr.matchedStages == gr.totalStages)했고
                // 경유지가 없으면 낡은 stockTotalMeters 편차가 있어도 TBT 합계 기준 합리적 거리일 때 순정 일치 경로로 확정한다.
                boolean allStagesOk = gr.matchedStages == gr.totalStages && lenSane
                    && (cG.distOk || (waypointCount == 0 && gr.totalStages >= 2 && cG.turnsOk));
                boolean verified = (cG.ok || allStagesOk) && lenSane;
                int conf = verified ? gr.nodes.length : Math.max(2, Math.min(gr.nodes.length, gr.lastMatchedPt));
                int tPt = gr.firstTurnPt > 0 ? gr.firstTurnPt : cG.firstTurnPt;
                String tag = verified ? "guided-ok " : "guided-hybrid ";
                String gapTag = gr.gapsUsed > 0 ? " gap=" + gr.gapsUsed : "";
                String sumG = tag + Math.round(gr.totalMeters) + "m/" + stockTotalMeters
                    + "m t=" + gr.matchedStages + "/" + gr.totalStages + gapTag
                    + " wp=" + waypointCount + " " + elG + "ms";
                bestReroute = new Plan(cx, cy, destX, destY, gPts, gr.names, conf, gr.totalMeters,
                    tPt, verified, true, waypointCount, routeEpoch, sumG, elG);
                bestCheck = cG;
                bestMatched = Math.max(gr.matchedStages, cG.matchedTurns);
                if (verified) return bestReroute;
            }
        }

        // direct 가 부분 일치로 통과했던 경우(예: 2/4 일치) guided 가 더 낫지 않으면 direct 유지
        if (c1.ok && (bestReroute == null || c1.matchedTurns >= bestMatched)) {
            String sum = "direct-ok " + Math.round(direct.totalMeters) + "m/" + stockTotalMeters
                + "m t=" + c1.matchedTurns + "/" + c1.checkedTurns + " " + elapsed + "ms";
            return new Plan(cx, cy, destX, destY, directPts, direct.names, direct.nodes.length, direct.totalMeters,
                c1.firstTurnPt, true, false, waypointCount, routeEpoch, sum, elapsed);
        }

        // 2-A) 이미 순정 회전을 1개 이상 정확히 추적한 tracePrefix 가 있으면 그 끝점을 경유지로 A*
        if (tracePrefix != null && tracePrefix.stopK > 0 && tracePrefix.pts != null && tracePrefix.pts.length >= 4) {
            int pn = tracePrefix.pts.length / 2;
            double ax = traceCx + tracePrefix.pts[(pn - 1) * 2];
            double ay = traceCy + tracePrefix.pts[(pn - 1) * 2 + 1];
            double bx = traceCx + tracePrefix.pts[(pn - 2) * 2];
            double by = traceCy + tracePrefix.pts[(pn - 2) * 2 + 1];
            float ancH = Map2dRoute.bearing(bx, by, ax, ay);
            int ancNode = nearestNode(g, ax, ay, 80.0 / mpu, ancH, true);
            if (ancNode >= 0 && ancNode != goalNode) {
                PathNodes tail = astar(g, ancNode, goalNode, mpu, ancH, true);
                if (tail != null && tail.nodes.length >= 2) {
                    int totalN = pn + tail.nodes.length - 1;
                    float[] merged = new float[totalN * 2];
                    String[] mNames = new String[totalN];
                    double prefM = 0.0;
                    for (int i = 0; i < pn; i++) {
                        merged[i * 2] = (float) (traceCx + tracePrefix.pts[i * 2] - cx);
                        merged[i * 2 + 1] = (float) (traceCy + tracePrefix.pts[i * 2 + 1] - cy);
                        mNames[i] = "";
                        if (i > 0) prefM += Map2dRoute.hyp(merged[i * 2] - merged[i * 2 - 2], merged[i * 2 + 1] - merged[i * 2 - 1]) * mpu;
                    }
                    for (int i = 1; i < tail.nodes.length; i++) {
                        int k = pn + i - 1;
                        int id = tail.nodes[i];
                        merged[k * 2] = (float) (g.nodeX[id] - cx);
                        merged[k * 2 + 1] = (float) (g.nodeY[id] - cy);
                        mNames[k] = tail.names[i];
                    }
                    double totM = prefM + tail.totalMeters;
                    CheckResult cA = crossCheck(merged, mNames, totM, stockTotalMeters,
                        turns, firstMetersOverride, waypointCount, mpu);
                    long elA = System.currentTimeMillis() - t0;
                    boolean takeA = bestReroute == null || cA.ok || cA.matchedTurns > bestMatched;
                    if (takeA) {
                        int conf = cA.ok ? totalN : pn;
                        int tPt = tracePrefix.turnPt > 0 ? tracePrefix.turnPt : cA.firstTurnPt;
                        String sumA = (cA.ok ? "trace-reroute-ok " : "trace-hybrid ") + Math.round(totM) + "m/" + stockTotalMeters
                            + "m t=" + cA.matchedTurns + "/" + cA.checkedTurns + " wp=" + waypointCount + " " + elA + "ms";
                        bestReroute = new Plan(cx, cy, destX, destY, merged, mNames, conf, totM,
                            tPt, cA.ok, true, waypointCount, routeEpoch, sumA, elA);
                        bestCheck = cA;
                        bestMatched = cA.matchedTurns;
                    }
                }
            }
        }

        // 2-B) 여전히 불일치면 CorridorGraph 에서 직접 순정 1차 회전 경유지 탐색
        if (bestReroute == null || !bestReroute.verified) {
            AnchorResult ar = findStockTurnAnchor(g, startNode, headingDeg, mpu, turns, firstMetersOverride);
            if (ar != null && ar.anchorNode != goalNode) {
                PathNodes tail = astar(g, ar.anchorNode, goalNode, mpu, ar.anchorHeading, true);
                if (tail != null && tail.nodes.length >= 2) {
                    int pn = ar.prefixNodes.length;
                    int totalN = pn + tail.nodes.length - 1;
                    int[] mergedNodes = new int[totalN];
                    String[] mergedNames = new String[totalN];
                    System.arraycopy(ar.prefixNodes, 0, mergedNodes, 0, pn);
                    System.arraycopy(ar.prefixNames, 0, mergedNames, 0, pn);
                    System.arraycopy(tail.nodes, 1, mergedNodes, pn, tail.nodes.length - 1);
                    System.arraycopy(tail.names, 1, mergedNames, pn, tail.names.length - 1);
                    float[] mergedPts = toRelativePts(g, mergedNodes, cx, cy);
                    double totM = ar.prefixMeters + tail.totalMeters;
                    CheckResult cB = crossCheck(mergedPts, mergedNames, totM, stockTotalMeters,
                        turns, firstMetersOverride, waypointCount, mpu);
                    long elB = System.currentTimeMillis() - t0;
                    boolean takeB = bestReroute == null || cB.ok
                        || (cB.matchedTurns > (bestCheck != null ? bestCheck.matchedTurns : bestMatched));
                    if (takeB) {
                        int conf = cB.ok ? totalN : pn;
                        int tPt = ar.turnPtIdx > 0 ? ar.turnPtIdx : cB.firstTurnPt;
                        String sumB = (cB.ok ? "turn-reroute-ok " : "turn-hybrid ") + Math.round(totM) + "m/" + stockTotalMeters
                            + "m t=" + cB.matchedTurns + "/" + cB.checkedTurns + " wp=" + waypointCount + " " + elB + "ms";
                        bestReroute = new Plan(cx, cy, destX, destY, mergedPts, mergedNames, conf, totM,
                            tPt, cB.ok, true, waypointCount, routeEpoch, sumB, elB);
                    }
                }
            }
        }

        if (bestReroute != null) return bestReroute;

        // 3) 끝내 순정과 안 맞음:
        // 순정이 바로 앞 회전을 안내 중인데 A* 예상 경로가 첫 회전을 놓쳤거나(firstMissed)
        // 검사한 회전과 단 하나도 맞지 않으면(matchedTurns == 0), 운전자 앞에 반대/직진 오경로를
        // 그리지 않도록 null 을 반환한다(Map2dView 가 Map2dRoute 안전 폴백).
        if (c1.checkedTurns > 0 && (c1.firstMissed || c1.matchedTurns == 0)) {
            return null;
        }
        elapsed = System.currentTimeMillis() - t0;
        String sumPred = "predicted " + Math.round(direct.totalMeters) + "m/" + stockTotalMeters
            + "m t=" + c1.matchedTurns + "/" + c1.checkedTurns + " wp=" + waypointCount + " " + elapsed + "ms";
        return new Plan(cx, cy, destX, destY, directPts, direct.names, 0, direct.totalMeters,
            c1.firstTurnPt, false, false, waypointCount, routeEpoch, sumPred, elapsed);
    }

    /** 2층: 학습된 경유 앵커(worldX, worldY, heading)를 순서대로 연결해 순정 도로망을 복원한다. */
    private static Plan computeViaHintAnchors(CorridorGraph g, int startNode, int goalNode,
            double cx, double cy, double destX, double destY, float headingDeg, boolean useHeading,
            double mpu, int waypointCount, int stockTotalMeters,
            Map2dRoute.Turn[] turns, int firstMetersOverride, int routeEpoch,
            double[] hintAnchors, long t0) {
        int anchorCount = hintAnchors.length / 3;
        int[] viaNodes = new int[anchorCount + 2];
        float[] viaHdg = new float[anchorCount + 2];
        boolean[] viaUseH = new boolean[anchorCount + 2];
        int vn = 0;
        viaNodes[vn] = startNode;
        viaHdg[vn] = headingDeg;
        viaUseH[vn] = useHeading;
        vn++;
        for (int i = 0; i < anchorCount; i++) {
            double ax = hintAnchors[i * 3];
            double ay = hintAnchors[i * 3 + 1];
            float ah = (float) hintAnchors[i * 3 + 2];
            int node = nearestNode(g, ax, ay, 95.0 / mpu, ah, true);
            if (node < 0 || node == viaNodes[vn - 1] || node == goalNode) continue;
            viaNodes[vn] = node;
            viaHdg[vn] = ah;
            viaUseH[vn] = true;
            vn++;
        }
        if (vn < 2) return null; // 유효한 경유 앵커 없음 → 기본 엔진으로
        viaNodes[vn] = goalNode;
        viaHdg[vn] = 0f;
        viaUseH[vn] = false;
        vn++;

        int[] allNodes = new int[128];
        String[] allNames = new String[128];
        int totalN = 0;
        double totalM = 0.0;
        int usedAnchors = 0;

        int curNode = viaNodes[0];
        float curHdg = viaHdg[0];
        boolean curUseH = viaUseH[0];
        int prevNode = curNode;
        float prevHdg = curHdg;
        boolean prevUseH = curUseH;
        int prevTotalN = 0;
        double prevTotalM = 0.0;
        int prevUsedAnchors = 0;

        for (int seg = 1; seg < vn; seg++) {
            if (System.currentTimeMillis() - t0 > 120L) return null; // 저사양 차량 CPU 보호
            int nextNode = viaNodes[seg];
            if (nextNode == curNode) continue;
            boolean isFinal = (seg == vn - 1);
            PathNodes part = astar(g, curNode, nextNode, mpu, curHdg, curUseH);
            boolean finalBad = false;
            if (isFinal && part != null && part.nodes.length >= 2) {
                double finStraightM = Map2dRoute.hyp(g.nodeX[nextNode] - g.nodeX[curNode], g.nodeY[nextNode] - g.nodeY[curNode]) * mpu;
                if (part.totalMeters > Math.max(finStraightM * 2.2 + 220.0, 450.0)) finalBad = true;
            }
            if (part == null || part.nodes.length < 2 || finalBad) {
                if (!isFinal) continue;
                // 최종 목적지 연결 실패 또는 과도한 유턴 시 방금 붙인 마지막 앵커 1개를 롤백하고 직전 정상 앵커에서 목적지로 연결
                if (prevNode == curNode || prevUsedAnchors <= 0) return null;
                curNode = prevNode;
                curHdg = prevHdg;
                curUseH = prevUseH;
                totalN = prevTotalN;
                totalM = prevTotalM;
                usedAnchors = prevUsedAnchors;
                part = astar(g, curNode, nextNode, mpu, curHdg, curUseH);
                if (part == null || part.nodes.length < 2) return null;
            }
            // 중간 앵커가 반대편 일방차선·막다른 길에 찍혀 크게 유턴·우회하면 그 앵커만 버린다.
            if (!isFinal) {
                double segStraightM = Map2dRoute.hyp(g.nodeX[nextNode] - g.nodeX[curNode], g.nodeY[nextNode] - g.nodeY[curNode]) * mpu;
                if (part.totalMeters > Math.max(segStraightM * 2.2 + 220.0, 450.0)) continue;
                double curToGoalM = Map2dRoute.hyp(g.nodeX[goalNode] - g.nodeX[curNode], g.nodeY[goalNode] - g.nodeY[curNode]) * mpu;
                double nextToGoalM = Map2dRoute.hyp(g.nodeX[goalNode] - g.nodeX[nextNode], g.nodeY[goalNode] - g.nodeY[nextNode]) * mpu;
                if (nextToGoalM > curToGoalM + 200.0) continue;
                // 정상 앵커 확정 전 직전 상태 저장 (최종 구간 실패 시 1단계 롤백용)
                prevNode = curNode;
                prevHdg = curHdg;
                prevUseH = curUseH;
                prevTotalN = totalN;
                prevTotalM = totalM;
                prevUsedAnchors = usedAnchors;
            }
            int fromIdx = (totalN == 0) ? 0 : 1;
            int add = part.nodes.length - fromIdx;
            if (totalN + add > allNodes.length) {
                int nc = Math.max(totalN + add, allNodes.length * 2);
                allNodes = Arrays.copyOf(allNodes, nc);
                allNames = Arrays.copyOf(allNames, nc);
            }
            System.arraycopy(part.nodes, fromIdx, allNodes, totalN, add);
            System.arraycopy(part.names, fromIdx, allNames, totalN, add);
            totalN += add;
            totalM += part.totalMeters;
            curNode = nextNode;
            int pn = part.nodes.length;
            curHdg = Map2dRoute.bearing(
                g.nodeX[part.nodes[pn - 2]], g.nodeY[part.nodes[pn - 2]],
                g.nodeX[part.nodes[pn - 1]], g.nodeY[part.nodes[pn - 1]]);
            curUseH = true;
            if (!isFinal) usedAnchors++;
        }
        if (totalN < 2 || usedAnchors <= 0) return null;
        // 낡은 학습 앵커로 인해 경로가 비정상적으로 우회하면 거절
        if (stockTotalMeters > 0 && totalM > Math.max(stockTotalMeters * 1.30 + 300.0, stockTotalMeters + 500.0)) {
            return null;
        }
        int[] nodesTrim = Arrays.copyOf(allNodes, totalN);
        String[] namesTrim = Arrays.copyOf(allNames, totalN);
        float[] pts = toRelativePts(g, nodesTrim, cx, cy);
        CheckResult chk = crossCheck(pts, namesTrim, totalM, stockTotalMeters,
            turns, firstMetersOverride, waypointCount, mpu);
        // 순정 바로 앞 회전과 정면 모순이면 안전 폴백
        if (chk.checkedTurns > 0 && (chk.firstMissed || chk.matchedTurns == 0)) return null;
        long elapsed = System.currentTimeMillis() - t0;
        String sum = "learned-ok " + Math.round(totalM) + "m/" + stockTotalMeters
            + "m a=" + usedAnchors + " t=" + chk.matchedTurns + "/" + chk.checkedTurns + " " + elapsed + "ms";
        return new Plan(cx, cy, destX, destY, pts, namesTrim, totalN, totalM,
            chk.firstTurnPt, true, true, waypointCount, routeEpoch, sum, elapsed);
    }

    /** 3층: 순정 ADAS 지도(VIT_KOR_ADAS.hafaip) 또는 외부 UFI DB에서 조립한 순정 좌표열(strips)을 Plan 으로 변환한다. */
    static Plan planFromExternalStrips(java.util.List<double[][]> strips, int matched, int total,
            int gaps, double lengthMeters, double cx, double cy,
            double destX, double destY, double mpu, int waypointCount, int stockTotalMeters,
            Map2dRoute.Turn[] turns, int firstMetersOverride, int routeEpoch, long computeMs) {
        return planFromExternalStrips(strips, matched, total, gaps, lengthMeters, cx, cy,
            destX, destY, mpu, waypointCount, stockTotalMeters, turns, firstMetersOverride, routeEpoch, computeMs, "ufi-ok");
    }

    static Plan planFromExternalStrips(java.util.List<double[][]> strips, int matched, int total,
            int gaps, double lengthMeters, double cx, double cy,
            double destX, double destY, double mpu, int waypointCount, int stockTotalMeters,
            Map2dRoute.Turn[] turns, int firstMetersOverride, int routeEpoch, long computeMs, String sourceTag) {
        return planFromExternalStrips(null, strips, matched, total, gaps, lengthMeters, cx, cy,
            destX, destY, mpu, waypointCount, stockTotalMeters, turns, firstMetersOverride, routeEpoch, computeMs, sourceTag);
    }

    static Plan planFromExternalStrips(Map2dData data, java.util.List<double[][]> strips, int matched, int total,
            int gaps, double lengthMeters, double cx, double cy,
            double destX, double destY, double mpu, int waypointCount, int stockTotalMeters,
            Map2dRoute.Turn[] turns, int firstMetersOverride, int routeEpoch, long computeMs, String sourceTag) {
        if (strips == null || strips.isEmpty() || mpu <= 0) return null;
        // 현재 차 위치에 가장 가까운 strip 부터 순서대로 하나의 연속 표시선으로 정리
        int bestStrip = 0;
        double bestDist = Double.MAX_VALUE;
        for (int s = 0; s < strips.size(); s++) {
            double[][] st = strips.get(s);
            if (st == null || st.length < 2) continue;
            for (int i = 0; i < st.length; i++) {
                double wx = Map2dData.unitX(st[i][0]);
                double wy = Map2dData.unitY(st[i][1]);
                double d = Map2dRoute.hyp(wx - cx, wy - cy) * mpu;
                if (d < bestDist) { bestDist = d; bestStrip = s; }
            }
        }
        // 차 위치와 250m 이상 떨어진 엉뚱한 경로면 사용하지 않음
        if (bestDist > 250.0) return null;

        float[] pts = new float[256];
        int k = 0;
        double prevWx = 0, prevWy = 0;
        double measuredM = 0.0;
        int bridgedGaps = 0;

        for (int s = bestStrip; s < strips.size(); s++) {
            double[][] st = strips.get(s);
            if (st == null || st.length < 2) continue;
            if (k > 0) {
                double firstWx = Map2dData.unitX(st[0][0]);
                double firstWy = Map2dData.unitY(st[0][1]);
                double gapM = Map2dRoute.hyp(firstWx - prevWx, firstWy - prevWy) * mpu;
                if (gapM > 25.0 && gapM <= 600.0 && data != null) {
                    // 1.0.162: ADAS 미수록 이면도로 중간 단절 구간은 기존 OSM 도로망으로 자연스럽게 연결
                    double[] bridge = bridgeGapViaOsm(data, prevWx, prevWy, firstWx, firstWy, mpu);
                    if (bridge != null && bridge.length >= 4) {
                        bridgedGaps++;
                        for (int bi = 0; bi < bridge.length; bi += 2) {
                            double bwx = bridge[bi], bwy = bridge[bi + 1];
                            double stepM = Map2dRoute.hyp(bwx - prevWx, bwy - prevWy) * mpu;
                            if (stepM < 0.2) continue;
                            if (k * 2 + 2 > pts.length) pts = Arrays.copyOf(pts, pts.length * 2);
                            pts[k * 2] = (float) (bwx - cx);
                            pts[k * 2 + 1] = (float) (bwy - cy);
                            measuredM += stepM;
                            prevWx = bwx;
                            prevWy = bwy;
                            k++;
                        }
                        gapM = Map2dRoute.hyp(firstWx - prevWx, firstWy - prevWy) * mpu;
                    }
                }
                if (gapM > 80.0) break; // 연결 불가한 큰 단절은 임의 직선 연결 금지
            }
            for (int i = 0; i < st.length; i++) {
                double wx = Map2dData.unitX(st[i][0]);
                double wy = Map2dData.unitY(st[i][1]);
                if (k > 0) {
                    double stepM = Map2dRoute.hyp(wx - prevWx, wy - prevWy) * mpu;
                    if (stepM < 0.2) continue;
                    measuredM += stepM;
                }
                if (k * 2 + 2 > pts.length) pts = Arrays.copyOf(pts, pts.length * 2);
                pts[k * 2] = (float) (wx - cx);
                pts[k * 2 + 1] = (float) (wy - cy);
                prevWx = wx;
                prevWy = wy;
                k++;
            }
        }
        // 1.0.162: ADAS 끝점과 목적지 사이에 이면도로/아파트 진입로(50~500m)가 남으면 OSM으로 끝까지 연장
        if (k >= 2 && data != null) {
            double tailGapM = Map2dRoute.hyp(destX - prevWx, destY - prevWy) * mpu;
            if (tailGapM >= 50.0 && tailGapM <= 500.0) {
                double[] tail = bridgeGapViaOsm(data, prevWx, prevWy, destX, destY, mpu);
                if (tail != null && tail.length >= 4) {
                    bridgedGaps++;
                    for (int bi = 0; bi < tail.length; bi += 2) {
                        double bwx = tail[bi], bwy = tail[bi + 1];
                        double stepM = Map2dRoute.hyp(bwx - prevWx, bwy - prevWy) * mpu;
                        if (stepM < 0.2) continue;
                        if (k * 2 + 2 > pts.length) pts = Arrays.copyOf(pts, pts.length * 2);
                        pts[k * 2] = (float) (bwx - cx);
                        pts[k * 2 + 1] = (float) (bwy - cy);
                        measuredM += stepM;
                        prevWx = bwx;
                        prevWy = bwy;
                        k++;
                    }
                }
            }
        }
        if (k < 2) return null;
        float[] trimmed = (k * 2 == pts.length) ? pts : Arrays.copyOf(pts, k * 2);
        double finalLen = Math.max(measuredM, lengthMeters);
        CheckResult chk = crossCheck(trimmed, null, finalLen, stockTotalMeters,
            turns, firstMetersOverride, waypointCount, mpu);
        String tag = (sourceTag == null || sourceTag.isEmpty()) ? "ufi-ok" : sourceTag;
        String sum = tag + " " + Math.round(finalLen) + "m/" + stockTotalMeters
            + "m links=" + matched + "/" + total + " gaps=" + gaps
            + (bridgedGaps > 0 ? " br=" + bridgedGaps : "") + " " + computeMs + "ms";
        return new Plan(cx, cy, destX, destY, trimmed, null, k, finalLen,
            chk.firstTurnPt, true, false, waypointCount, routeEpoch, sum, computeMs);
    }

    /** 짧은 ADAS 미수록 골목 구간(25~600m)을 OSM 도로망 A* 로 연결해 [wx0, wy0, ...] 반환(실패 시 null). */
    private static double[] bridgeGapViaOsm(Map2dData data, double fromWx, double fromWy,
            double toWx, double toWy, double mpu) {
        try {
            double straightM = Map2dRoute.hyp(toWx - fromWx, toWy - fromWy) * mpu;
            if (straightM < 15.0 || straightM > 650.0) return null;
            CorridorGraph g = loadCorridor(data, fromWx, fromWy, toWx, toWy);
            if (g == null || g.nodeCount < 2) return null;
            int sNode = nearestNode(g, fromWx, fromWy, 65.0 / mpu, 0f, false);
            int gNode = nearestNode(g, toWx, toWy, 80.0 / mpu, 0f, false);
            if (sNode < 0 || gNode < 0 || sNode == gNode) return null;
            PathNodes pn = astar(g, sNode, gNode, mpu, 0f, false);
            if (pn == null || pn.nodes == null || pn.nodes.length < 2) return null;
            // 우회가 지나치게 길면(직선거리의 3.2배 + 150m 초과) 엉뚱한 연결로 보고 거절
            if (pn.totalMeters > straightM * 3.2 + 150.0) return null;
            double[] out = new double[pn.nodes.length * 2];
            for (int i = 0; i < pn.nodes.length; i++) {
                int u = pn.nodes[i];
                out[i * 2] = g.nodeX[u];
                out[i * 2 + 1] = g.nodeY[u];
            }
            return out;
        } catch (Throwable ignored) {
            return null;
        }
    }
}
