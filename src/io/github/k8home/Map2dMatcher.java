package io.github.k8home;

import java.util.Arrays;

/**
 * 1.0.153 홈 2D 지도 도로 맞춤(표시 전용). 예전(Map2dRoute.snap)은 GPS 가 올 때마다 '지금 가장 가까운 길'을 새로 골라,
 * 원본 GPS 가 10~20 m 밀리는 시내(실차 2026-11-23·12-17 기록)에서 나란한 골목길로 옮겨 붙었다.
 * 여기서는 후보 길 여러 개를 함께 들고 가며(온라인 비터비) 누적 비용이 가장 작은 길을 고른다. 비용은
 *  - 지금 GPS 와의 거리·방향 차(약하게: GPS 쏠림은 몇 초씩 이어져 같은 증거를 되풀이해 믿으면 안 된다)
 *  - 직전 후보에서 도로를 따라 실제로 갈 수 있나(이어지지 않은 길은 JUMP)와, 간 모양이 GPS 가 움직인 모양과 같은가
 *  - 도로 등급(통로·보행로, 빠르게 달리는데 골목), 순정 내비가 알려 준 지금 도로 이름
 * 옆 골목으로 가려면 교차로에서 꺾어야 하므로 나란히 달리는 동안에는 옮겨 붙지 못하고, 진짜로 꺾으면 1~2초 안에 따라간다.
 * UI 스레드에서 1초에 한 번. 배열은 처음에 한 번만 만들고 객체를 만들지 않는다.
 */
final class Map2dMatcher {
    /** 후보로 볼 거리(m). 이어져 온 길은 이만큼 떨어져도 놓치지 않는다. */
    static final double RANGE_M = 45;
    static double SIGMA_M = 17, HEAD_DEG = 13, HEAD_MAX = 60, SHAPE_M = 5, SHAPE_CAP = 6, JUMP = 9, UTURN = 6;
    static double KEEP = 0.92, HOLD = 1.5, SERVICE = 2, FAST = 1.5, NAME = 1.5, ROUTE = 0.5, LINK = 0.3;
    private static final int K = 14, SOURCES = 8, QUEUE = 192, HASH = 512;

    private Map2dRoute.Graph graph;
    private int n;                 // 직전 후보 수(0: 처음)
    private int out = -1;          // 직전에 보여 준 후보
    private double lastX, lastY;   // 직전 GPS
    private int steps;             // 이어서 맞춘 횟수
    private int[] hc = new int[K], hs = new int[K], hd = new int[K], hid = new int[K];
    private double[] hx = new double[K], hy = new double[K], hcost = new double[K], hdist = new double[K];
    private float[] hb = new float[K];
    // 이번 후보
    private int[] cc = new int[K], cs = new int[K], cd = new int[K], cid = new int[K];
    private double[] cx = new double[K], cy = new double[K], ccost = new double[K], cdist = new double[K], emit = new double[K];
    private float[] cb = new float[K];
    private final int[] from = new int[K];
    // 도로 따라가기(너비 우선) 작업 공간
    private final int[] qc = new int[QUEUE], qi = new int[QUEUE], qd = new int[QUEUE];
    private final double[] ql = new double[QUEUE];
    private final int[] mark = new int[HASH], markC = new int[HASH], markI = new int[HASH];
    private int stamp;
    private final boolean[] reach = new boolean[K];

    void reset() {
        n = steps = 0;
        out = -1;
        graph = null;
    }

    /** 이어서 맞춘 횟수. 충분히 이어졌으면 GPS 가 꽤 밀려도 이 길을 믿는다. */
    int steps() { return steps; }

    /** 지금 붙은 도로 id(없으면 -1). */
    int roadId() { return out < 0 ? -1 : hid[out]; }

    /** 1등과 다른 길의 비용 차가 작아 헷갈리는 중인가(순정에 지금 도로 이름을 물을 때). */
    boolean unsure() {
        if (out < 0) return false;
        double best = Double.MAX_VALUE;
        for (int i = 0; i < n; i++) if (hid[i] != hid[out] && hcost[i] < best) best = hcost[i];
        return best - hcost[out] < 4;
    }

    /**
     * GPS (x,y)·방향 h 에서 맞는 도로. o[0],o[1] = 도로 위 자리(단위 좌표), o[2] = 도로 방위, o[3] = GPS 와의 거리(m).
     * 돌려줌: 도로 조각 번호, 없으면 -1. road 는 순정이 알려 준 지금 도로 이름(Map2dRoute.norm 을 거친 값, 모르면 null).
     */
    int update(Map2dRoute.Graph g, double x, double y, float h, boolean useHeading, int kmh, double mpu,
            int routeId, String road, double[] o) {
        if (g == null || !g.frozen || g.P == null) return -1;
        if (g != graph) {
            if (graph != null) remap(g);   // 큰 그림이 바뀌면 조각 번호가 바뀐다: 도로 id 로 이어 간다(예전엔 여기서 처음부터 다시 골랐다)
            graph = g;
        }
        int m = candidates(g, x, y, h, useHeading, kmh, mpu, routeId, road);
        if (m == 0) {
            n = steps = 0;
            out = -1;
            return -1;
        }
        double mx = x - lastX, my = y - lastY;
        double moved = Math.sqrt(mx * mx + my * my) * mpu;
        lastX = x;
        lastY = y;
        if (n == 0) {
            for (int j = 0; j < m; j++) {
                ccost[j] = emit[j] * 2;   // 처음에는 지금 거리·방향만 믿을 수 있다
                from[j] = -1;
            }
        } else {
            double low = Double.MAX_VALUE;
            for (int i = 0; i < n; i++) if (hcost[i] < low) low = hcost[i];
            for (int j = 0; j < m; j++) {
                ccost[j] = JUMP;
                from[j] = -1;
            }
            int used = 0;
            double limit = moved * 1.4 + 25;
            for (int i = 0; i < n && used < SOURCES; i++) {
                double base = (hcost[i] - low) * KEEP;
                if (base >= JUMP) continue;
                used++;
                walk(g, i, m, mx, my, mpu, base, limit);
            }
            for (int j = 0; j < m; j++) ccost[j] += emit[j];
        }
        int best = 0;
        for (int j = 1; j < m; j++) if (ccost[j] < ccost[best]) best = j;
        // 비슷하면 지금 보여 주는 길을 이어 간다
        if (out >= 0) {
            int keep = -1;
            for (int j = 0; j < m; j++) if (from[j] == out && (keep < 0 || ccost[j] < ccost[keep])) keep = j;
            if (keep >= 0 && ccost[keep] <= ccost[best] + HOLD) best = keep;
        }
        steps = from[best] >= 0 ? steps + 1 : 1;
        swap(m);
        out = best;
        o[0] = hx[best];
        o[1] = hy[best];
        o[2] = hb[best];
        o[3] = hdist[best];
        return hc[best];
    }

    private void swap(int m) {
        int[] t = hc; hc = cc; cc = t;
        t = hs; hs = cs; cs = t;
        t = hd; hd = cd; cd = t;
        t = hid; hid = cid; cid = t;
        double[] u = hx; hx = cx; cx = u;
        u = hy; hy = cy; cy = u;
        u = hcost; hcost = ccost; ccost = u;
        u = hdist; hdist = cdist; cdist = u;
        float[] f = hb; hb = cb; cb = f;
        n = m;
    }

    private void remap(Map2dRoute.Graph g) {
        for (int i = 0; i < n; i++) hc[i] = -1;
        int left = n;
        for (int c = 0; c < g.ID.length && left > 0; c++) {
            int id = g.ID[c];
            for (int i = 0; i < n; i++) {
                if (hc[i] < 0 && hid[i] == id && hs[i] + 1 < g.P[c].length / 2) {
                    hc[i] = c;
                    left--;
                }
            }
        }
    }

    /** RANGE_M 안 도로마다(양방향이면 방향마다) 가장 맞는 자리 하나. 비용이 작은 K 개만 남긴다. */
    private int candidates(Map2dRoute.Graph g, double x, double y, float h, boolean useHeading, int kmh, double mpu,
            int routeId, String road) {
        int m = 0;
        double r = RANGE_M / mpu;
        boolean named = road != null && road.length() > 0;
        for (int c = 0; c < g.P.length; c++) {
            if (x < g.minX[c] - r || x > g.maxX[c] + r || y < g.minY[c] - r || y > g.maxY[c] + r) continue;
            int[] p = g.P[c];
            int cls = g.CLS[c];
            double fixed = (cls >= 6 ? SERVICE : 0) + (Map2dData.isLink(g.FL[c]) ? LINK : 0);
            if (cls >= 5 && kmh > 50) fixed += FAST * Math.min(2, (kmh - 50) / 15.0);
            if (routeId >= 0 && g.ID[c] == routeId) fixed -= ROUTE;
            if (named) {
                String nm = g.NMN[c];
                if (nm != null && nm.length() > 0) fixed += nm.equals(road) ? -NAME : NAME * 0.5;
            }
            for (int dir = 1; dir >= -1; dir -= 2) {
                if (dir < 0 && g.OW[c]) continue;
                double bestE = Double.MAX_VALUE, bx = 0, by = 0, bd = 0;
                float bh = 0;
                int bs = -1;
                for (int i = 0; i + 1 < p.length / 2; i++) {
                    double ax = p[i * 2], ay = p[i * 2 + 1], ex = p[i * 2 + 2], ey = p[i * 2 + 3];
                    if (x < (ax < ex ? ax : ex) - r || x > (ax > ex ? ax : ex) + r
                        || y < (ay < ey ? ay : ey) - r || y > (ay > ey ? ay : ey) + r) continue;
                    double dx = ex - ax, dy = ey - ay, dd = dx * dx + dy * dy;
                    if (dd <= 0) continue;
                    double t = ((x - ax) * dx + (y - ay) * dy) / dd;
                    t = t < 0 ? 0 : t > 1 ? 1 : t;
                    double qx = ax + t * dx, qy = ay + t * dy;
                    double d2 = ((qx - x) * (qx - x) + (qy - y) * (qy - y)) * mpu * mpu;
                    if (d2 > RANGE_M * RANGE_M) continue;
                    double e = d2 / (2 * SIGMA_M * SIGMA_M);
                    if (e >= bestE) continue;
                    float b = Map2dRoute.bearing(ax, ay, ex, ey);
                    if (dir < 0) b += 180;
                    if (useHeading) {
                        float diff = Math.abs(Map2dRoute.angleDiff(b, h));
                        if (diff > HEAD_MAX) continue;
                        double a = diff / HEAD_DEG;
                        e += Math.min(4, a * a * 0.5);
                    }
                    if (e < bestE) {
                        bestE = e;
                        bs = i;
                        bx = qx;
                        by = qy;
                        bh = b;
                        bd = d2;
                    }
                }
                if (bs < 0) continue;
                bestE += fixed;
                int j;
                if (m < K) j = m++;
                else {
                    j = 0;
                    for (int k = 1; k < K; k++) if (emit[k] > emit[j]) j = k;
                    if (emit[j] <= bestE) continue;
                }
                cc[j] = c;
                cs[j] = bs;
                cd[j] = dir;
                cid[j] = g.ID[c];
                cx[j] = bx;
                cy[j] = by;
                cdist[j] = Math.sqrt(bd);
                cb[j] = ((bh % 360f) + 360f) % 360f;
                emit[j] = bestE;
            }
        }
        return m;
    }

    /** 직전 후보 i 에서 도로를 따라 limit m 안에 닿는 이번 후보마다 비용을 낮춘다. */
    private void walk(Map2dRoute.Graph g, int i, int m, double mx, double my, double mpu, double base, double limit) {
        for (int j = 0; j < m; j++) reach[j] = false;
        int c = hc[i];
        if (c < 0) return;
        if (++stamp == Integer.MAX_VALUE) {
            Arrays.fill(mark, 0);
            stamp = 1;
        }
        // 같은 길: 앞이든 조금 뒤든(GPS 떨림) 이어진 것으로 본다. 반대 방향이면 유턴
        for (int j = 0; j < m; j++) {
            if (cc[j] != c) continue;
            reach[j] = true;
            relax(i, j, mx, my, mpu, base + (cd[j] == hd[i] ? 0 : UTURN));
        }
        int head = 0, tail = 0;
        int[] p = g.P[c];
        int t = hd[i] > 0 ? hs[i] + 1 : hs[i];
        qc[tail] = c;
        qi[tail] = t;
        qd[tail] = hd[i];
        ql[tail++] = Map2dRoute.hyp(p[t * 2] - hx[i], p[t * 2 + 1] - hy[i]) * mpu;
        while (head < tail) {
            int c0 = qc[head], v = qi[head], d0 = qd[head];
            double len = ql[head++];
            if (len > limit) continue;
            int[] q = g.P[c0];
            int vx = q[v * 2], vy = q[v * 2 + 1];
            int[] refs = g.refsAt(((long) vx << 32) ^ (vy & 0xFFFFFFFFL));
            if (refs == null) continue;
            for (int r = 0; r < refs.length; r += 2) {
                int c1 = refs[r], v1 = refs[r + 1];
                int[] q1 = g.P[c1];
                for (int d1 = 1; d1 >= -1; d1 -= 2) {
                    int w = v1 + d1;
                    if (w < 0 || w >= q1.length / 2 || (d1 < 0 && g.OW[c1])) continue;
                    if (c1 == c0 && d1 != d0) continue;   // 온 길로 되돌아가지 않는다
                    if (c1 != c0 && g.restrictionCount() > 0 && g.isTurnRestricted(g.ID[c0], ((long) vx << 32) ^ (vy & 0xFFFFFFFFL), g.ID[c1])) continue;
                    if (!visit(c1, w * 2 + (d1 > 0 ? 1 : 0))) continue;
                    int seg = d1 > 0 ? v1 : w;
                    for (int j = 0; j < m; j++) {
                        if (reach[j] || cc[j] != c1 || cs[j] != seg || cd[j] != d1) continue;
                        double at = len + Map2dRoute.hyp(cx[j] - vx, cy[j] - vy) * mpu;
                        if (at > limit) continue;
                        reach[j] = true;
                        relax(i, j, mx, my, mpu, base);
                    }
                    if (tail < QUEUE) {
                        qc[tail] = c1;
                        qi[tail] = w;
                        qd[tail] = d1;
                        ql[tail++] = len + Map2dRoute.hyp(q1[w * 2] - vx, q1[w * 2 + 1] - vy) * mpu;
                    }
                }
            }
        }
    }

    /** 도로 위에서 간 벡터와 GPS 가 움직인 벡터의 차이가 작을수록 싸다(쏠림은 1초 사이 거의 같아 움직임은 정확하다). */
    private void relax(int i, int j, double mx, double my, double mpu, double base) {
        double ex = (cx[j] - hx[i] - mx) * mpu, ey = (cy[j] - hy[i] - my) * mpu;
        double cost = base + Math.min(SHAPE_CAP, Math.sqrt(ex * ex + ey * ey) / SHAPE_M);
        if (cost < ccost[j]) {
            ccost[j] = cost;
            from[j] = i;
        }
    }

    private boolean visit(int c, int i) {
        int h = (c * 0x9E3779B9 + i * 0x85EBCA6B) >>> 23;
        for (int k = 0; k < HASH; k++) {
            if (mark[h] != stamp) {
                mark[h] = stamp;
                markC[h] = c;
                markI[h] = i;
                return true;
            }
            if (markC[h] == c && markI[h] == i) return false;
            h = (h + 1) & (HASH - 1);
        }
        return false;
    }
}
