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
            this.originX = originX;
            this.originY = originY;
            this.destX = destX;
            this.destY = destY;
            this.pts = pts;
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
        boolean ok, distOk, turnsOk;
        int matchedTurns, checkedTurns;
        int firstTurnPt = -1;
        double distErrPct;
    }

    /** 원시 배열 도로망 그래프(open-addressing node map + linked edge list). */
    static final class CorridorGraph {
        int nodeCount;
        int[] nodeX, nodeY, head;
        // open addressing hash table: key = ((long) x << 32) | (y & 0xFFFFFFFFL)
        long[] tabKey;
        int[] tabVal;
        int tabMask;

        int edgeCount;
        int[] eTo, eNext, eRoadId;
        float[] eDistU;
        byte[] eCls, eFlags;
        String[] eName;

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
            Arrays.fill(head, -1);

            eTo = new int[initEdges];
            eNext = new int[initEdges];
            eRoadId = new int[initEdges];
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
            Arrays.fill(head, oldLen, n, -1);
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
                    if (ad >= 35f) {
                        int kind = ad >= 145f ? MapMotionView.TURN_UTURN
                            : (diff > 0 ? MapMotionView.TURN_RIGHT : MapMotionView.TURN_LEFT);
                        String nm = (names != null && i + 1 < names.length) ? Map2dRoute.norm(names[i + 1]) : "";
                        if (tn > 0 && cum - buf[tn - 1].atMeters < 40.0) {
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
        // 1.0.115: UI 스레드 2초 주기 재검증에서 float[] slice 복사 할당을 제거하고 원본 배열을 오프셋으로 직접 대조한다.
        double remM = 0.0;
        for (int j = bestIdx + 1; j < n; j++) {
            remM += Map2dRoute.hyp(plan.pts[j * 2] - plan.pts[(j - 1) * 2],
                plan.pts[j * 2 + 1] - plan.pts[(j - 1) * 2 + 1]) * mpu;
        }
        CheckResult cr = crossCheckRange(plan.pts, bestIdx, null, remM, stockTotalMeters, turns, firstMetersOverride, plan.waypointCount, mpu);
        return cr.ok;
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
     * 1) 현재 위치 → 목적지 직접 A*
     * 2) 순정 전체 거리 + 최대 5개 회전 교차 검증
     * 3) 불일치 시 순정 회전 지점(tracePrefix 또는 CorridorGraph 1차 회전 경유지) 거쳐 재탐색
     * 4) 끝내 불일치하면 검증된 앞 구간만 진하게, 나머지 예상 구간은 흐리게(confirmedPts < n) 표시.
     */
    static Plan compute(Map2dData data, double cx, double cy, float headingDeg, boolean useHeading, double mpu,
            double destX, double destY, int waypointCount, int stockTotalMeters,
            Map2dRoute.Turn[] turns, int firstMetersOverride,
            Map2dRoute.Result tracePrefix, double traceCx, double traceCy, int routeEpoch) {
        long t0 = System.currentTimeMillis();
        if (data == null || mpu <= 0) return null;
        double straightM = Map2dRoute.hyp(destX - cx, destY - cy) * mpu;
        if (straightM < 25.0 || straightM > MAX_STRAIGHT_M) return null;

        CorridorGraph g = loadCorridor(data, cx, cy, destX, destY);
        if (g == null || g.nodeCount < 2) return null;

        int startNode = nearestNode(g, cx, cy, 120.0 / mpu, headingDeg, useHeading);
        int goalNode = nearestNode(g, destX, destY, 150.0 / mpu, 0f, false);
        if (startNode < 0 || goalNode < 0) return null;

        // 1) 현재 위치 → 목적지 직접 길찾기
        PathNodes direct = astar(g, startNode, goalNode, mpu, headingDeg, useHeading);
        if (direct == null || direct.nodes.length < 2) return null;

        float[] directPts = toRelativePts(g, direct.nodes, cx, cy);
        CheckResult c1 = crossCheck(directPts, direct.names, direct.totalMeters, stockTotalMeters,
            turns, firstMetersOverride, waypointCount, mpu);
        long elapsed = System.currentTimeMillis() - t0;

        if (c1.ok) {
            String sum = "direct-ok " + Math.round(direct.totalMeters) + "m/" + stockTotalMeters
                + "m t=" + c1.matchedTurns + "/" + c1.checkedTurns + " " + elapsed + "ms";
            return new Plan(cx, cy, destX, destY, directPts, direct.nodes.length, direct.totalMeters,
                c1.firstTurnPt, true, false, waypointCount, routeEpoch, sum, elapsed);
        }

        // 2) 불일치 → 순정 회전 지점 경유 재탐색
        Plan bestReroute = null;
        CheckResult bestCheck = null;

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
                    int conf = cA.ok ? totalN : pn;
                    int tPt = tracePrefix.turnPt > 0 ? tracePrefix.turnPt : cA.firstTurnPt;
                    String sumA = (cA.ok ? "trace-reroute-ok " : "trace-hybrid ") + Math.round(totM) + "m/" + stockTotalMeters
                        + "m t=" + cA.matchedTurns + "/" + cA.checkedTurns + " wp=" + waypointCount + " " + elA + "ms";
                    bestReroute = new Plan(cx, cy, destX, destY, merged, conf, totM,
                        tPt, cA.ok, true, waypointCount, routeEpoch, sumA, elA);
                    bestCheck = cA;
                }
            }
        }

        // 2-B) tracePrefix 재탐색이 없거나 여전히 불일치면 CorridorGraph 에서 직접 순정 1차 회전 경유지 탐색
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
                        || (cB.matchedTurns > bestCheck.matchedTurns);
                    if (takeB) {
                        int conf = cB.ok ? totalN : pn;
                        int tPt = ar.turnPtIdx > 0 ? ar.turnPtIdx : cB.firstTurnPt;
                        String sumB = (cB.ok ? "turn-reroute-ok " : "turn-hybrid ") + Math.round(totM) + "m/" + stockTotalMeters
                            + "m t=" + cB.matchedTurns + "/" + cB.checkedTurns + " wp=" + waypointCount + " " + elB + "ms";
                        bestReroute = new Plan(cx, cy, destX, destY, mergedPts, conf, totM,
                            tPt, cB.ok, true, waypointCount, routeEpoch, sumB, elB);
                    }
                }
            }
        }

        if (bestReroute != null) return bestReroute;

        // 3) 끝내 순정과 안 맞음 → 예상 경로(흐림: confirmedPts = 0)로 표시
        elapsed = System.currentTimeMillis() - t0;
        String sumPred = "predicted " + Math.round(direct.totalMeters) + "m/" + stockTotalMeters
            + "m t=" + c1.matchedTurns + "/" + c1.checkedTurns + " wp=" + waypointCount + " " + elapsed + "ms";
        return new Plan(cx, cy, destX, destY, directPts, 0, direct.totalMeters,
            c1.firstTurnPt, false, false, waypointCount, routeEpoch, sumPred, elapsed);
    }
}
