package io.github.k8home;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

/**
 * 1.0.56 홈 2D 지도 경로선 어림잡기. 순정 내비는 경로 좌표를 밖으로 주지 않는다(docs/홈지도-2D-연구.md).
 * 대신 순정 다음 회전(종류·남은 m)과 그다음 회전을 받아, 지도 자료의 도로 연결을 따라 차 앞에서부터 걸어가며
 * 그 거리 근처 교차로에서 같은 방향으로 꺾은 길을 고른다. 확실하지 않으면(맞는 갈림길 없음) 그 자리에서 선을 끊는다.
 * 좌표는 Map2dData 단위(세계 2^31 메르카토르 정수). UI 스레드에서 부른다(가벼움: 교차로 수백 개 이하).
 */
final class Map2dRoute {
    /** 연결 그래프: 같은 좌표(=OSM 같은 점)를 공유하는 도로 조각끼리 이어진다. */
    static final class Graph {
        final List<int[]> pts = new ArrayList<int[]>();
        final List<Integer> cls = new ArrayList<Integer>();
        final List<Boolean> oneway = new ArrayList<Boolean>();
        final List<String> name = new ArrayList<String>();
        final HashMap<Long, int[]> nodes = new HashMap<Long, int[]>();   // 좌표 → (조각, 점번호) 쌍들

        void add(int[] p, int c, boolean ow, String n) {
            int id = pts.size();
            pts.add(p);
            cls.add(c);
            oneway.add(ow);
            name.add(n);
            for (int i = 0; i < p.length / 2; i++) {
                long key = ((long) p[i * 2] << 32) ^ (p[i * 2 + 1] & 0xFFFFFFFFL);
                int[] old = nodes.get(key);
                int[] next;
                if (old == null) next = new int[] {id, i};
                else {
                    next = new int[old.length + 2];
                    System.arraycopy(old, 0, next, 0, old.length);
                    next[old.length] = id;
                    next[old.length + 1] = i;
                }
                nodes.put(key, next);
            }
        }
    }

    static Graph build(Iterable<Map2dData.Tile> tiles) {
        Graph g = new Graph();
        java.util.HashSet<Integer> seen = new java.util.HashSet<Integer>();
        for (Map2dData.Tile t : tiles) {
            for (int i = 0; i < t.roadId.length; i++) {
                int c = t.roadClass[i];
                if (c > 6 || !seen.add(t.roadId[i])) continue;
                g.add(t.roadPts[i], c, (t.roadFlags[i] & Map2dData.F_ONEWAY) != 0, t.name(t.roadName[i]));
            }
        }
        return g;
    }

    static final class Result {
        /** (cx,cy) 기준 단위 좌표 x,y 번갈아. */
        final float[] pts;
        /** 첫 회전 자리의 점 번호(pts 안 순번), 없으면 -1. */
        final int turnPt;
        Result(float[] pts, int turnPt) { this.pts = pts; this.turnPt = turnPt; }
    }

    /** turns: {종류, m} 쌍(MapMotionView.TURN_*). 두 번째 회전 m 는 첫 회전 뒤로부터의 거리. 없으면 null. */
    static Result trace(Graph g, double cx, double cy, float headingDeg, double mpu, int[] turns) {
        if (g == null || g.pts.isEmpty()) return null;
        // 1) 차 근처(35 m)에서 진행 방향과 맞는 도로 구간 찾기
        double maxD = 35 / mpu;
        int bestC = -1, bestI = -1, bestDir = 0;
        double bestScore = Double.MAX_VALUE, bestT = 0;
        for (int c = 0; c < g.pts.size(); c++) {
            int[] p = g.pts.get(c);
            for (int i = 0; i + 1 < p.length / 2; i++) {
                double ax = p[i * 2], ay = p[i * 2 + 1], bx = p[i * 2 + 2], by = p[i * 2 + 3];
                double dx = bx - ax, dy = by - ay, dd = dx * dx + dy * dy;
                if (dd <= 0) continue;
                double t = ((cx - ax) * dx + (cy - ay) * dy) / dd;
                t = t < 0 ? 0 : t > 1 ? 1 : t;
                double qx = ax + t * dx - cx, qy = ay + t * dy - cy;
                double d = Math.sqrt(qx * qx + qy * qy);
                if (d > maxD) continue;
                float segH = bearing(ax, ay, bx, by);
                for (int dir = 1; dir >= -1; dir -= 2) {
                    if (dir < 0 && g.oneway.get(c)) continue;
                    float diff = Math.abs(angleDiff(dir > 0 ? segH : segH + 180, headingDeg));
                    if (diff > 60) continue;
                    double score = d * mpu + diff * 0.5;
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
        if (bestC < 0) return null;
        int[] p0 = g.pts.get(bestC);
        float[] out = new float[256];
        int n = 0;
        double sx = p0[bestI * 2] + bestT * (p0[bestI * 2 + 2] - p0[bestI * 2]);
        double sy = p0[bestI * 2 + 1] + bestT * (p0[bestI * 2 + 3] - p0[bestI * 2 + 1]);
        out[n++] = (float) (sx - cx);
        out[n++] = (float) (sy - cy);
        // 2) 걸어가기. 다음 점 = (조각, 점번호, 방향)
        int c = bestC, i = bestDir > 0 ? bestI + 1 : bestI, dir = bestDir;
        double px = sx, py = sy, walked = 0;
        int turnIx = 0, firstTurnPt = -1;
        double target = turns != null && turns.length >= 2 && turns[1] >= 0 ? turns[1] : -1;
        double turnBase = 0;
        double limit = 650;   // 화면 밖까지 충분히
        int steps = 0;
        while (steps++ < 400) {
            int[] p = g.pts.get(c);
            double vx = p[i * 2], vy = p[i * 2 + 1];
            double seg = Math.hypot(vx - px, vy - py) * mpu;
            float inH = bearing(px, py, vx, vy);
            walked += seg;
            if (n + 2 > out.length) out = grow(out);
            out[n++] = (float) (vx - cx);
            out[n++] = (float) (vy - cy);
            px = vx;
            py = vy;
            if (walked > limit) break;
            int kind = target >= 0 && turnIx * 2 < turns.length ? turns[turnIx * 2] : MapMotionView.TURN_NONE;
            double want = target >= 0 ? turnBase + target : -1;
            if (want >= 0 && (kind == MapMotionView.TURN_DEST || kind == MapMotionView.TURN_OTHER) && walked >= want) break;
            // 다음 갈 곳 후보
            long key = ((long) p[i * 2] << 32) ^ (p[i * 2 + 1] & 0xFFFFFFFFL);
            int[] refs = g.nodes.get(key);
            int bc = -1, bi = -1, bd = 0;
            float bestAbs = 999;
            boolean turnedHere = false;
            boolean atTurn = want >= 0 && walked >= want - 30 && kind != MapMotionView.TURN_STRAIGHT;
            String curName = g.name.get(c);
            int curCls = g.cls.get(c);
            float wantAngle = kind == MapMotionView.TURN_LEFT ? -90 : kind == MapMotionView.TURN_RIGHT ? 90
                : kind == MapMotionView.TURN_KEEP_LEFT ? -30 : kind == MapMotionView.TURN_KEEP_RIGHT ? 30
                : kind == MapMotionView.TURN_UTURN ? 180 : 0;
            float bestTurnScore = 999;
            int tc = -1, ti = -1, td = 0;
            if (refs != null) {
                for (int r = 0; r < refs.length; r += 2) {
                    int oc = refs[r], oi = refs[r + 1];
                    int[] q = g.pts.get(oc);
                    for (int od = 1; od >= -1; od -= 2) {
                        int ni = oi + od;
                        if (ni < 0 || ni >= q.length / 2) continue;
                        if (od < 0 && g.oneway.get(oc)) continue;
                        if (oc == c && ni == i - dir) continue;   // 온 길로 되돌아가기
                        float outH = bearing(vx, vy, q[ni * 2], q[ni * 2 + 1]);
                        float a = angleDiff(outH, inH);
                        float abs = Math.abs(a)
                            + (curName.length() > 0 && curName.equals(g.name.get(oc)) ? 0 : 12)
                            + Math.abs(curCls - g.cls.get(oc)) * 4;
                        if (abs < bestAbs) { bestAbs = abs; bc = oc; bi = ni; bd = od; }
                        if (atTurn) {
                            boolean match;
                            if (kind == MapMotionView.TURN_UTURN) match = Math.abs(a) > 120;
                            else if (kind == MapMotionView.TURN_KEEP_LEFT) match = a < -4 && a > -75;
                            else if (kind == MapMotionView.TURN_KEEP_RIGHT) match = a > 4 && a < 75;
                            else if (kind == MapMotionView.TURN_LEFT) match = a < -35 && a > -150;
                            else if (kind == MapMotionView.TURN_RIGHT) match = a > 35 && a < 150;
                            else match = false;
                            float ts = Math.abs(angleDiff(a, wantAngle));
                            if (match && ts < bestTurnScore) { bestTurnScore = ts; tc = oc; ti = ni; td = od; }
                        }
                    }
                }
            }
            if (tc >= 0) {
                c = tc; i = ti; dir = td;
                turnedHere = true;
            } else if (bc >= 0 && Math.abs(angleDiff(
                    bearing(vx, vy, g.pts.get(bc)[bi * 2], g.pts.get(bc)[bi * 2 + 1]), inH)) < 70) {
                c = bc; i = bi; dir = bd;
            } else {
                break;   // 막다른 길·갈림길이 애매
            }
            if (turnedHere) {
                if (firstTurnPt < 0) firstTurnPt = n / 2 - 1;
                turnBase = walked;
                turnIx++;
                target = turns.length >= turnIx * 2 + 2 && turns[turnIx * 2 + 1] >= 0 ? turns[turnIx * 2 + 1] : -1;
                limit = walked + (target >= 0 ? target + 120 : 220);
            } else if (want >= 0 && kind != MapMotionView.TURN_STRAIGHT && walked > want + 45) {
                break;   // 회전 자리를 지나쳤는데 맞는 갈림길이 없음 → 틀린 길을 그리지 않게 끊기
            } else if (want >= 0 && kind == MapMotionView.TURN_STRAIGHT && walked >= want) {
                turnBase = walked;
                turnIx++;
                target = turns.length >= turnIx * 2 + 2 && turns[turnIx * 2 + 1] >= 0 ? turns[turnIx * 2 + 1] : -1;
                limit = walked + (target >= 0 ? target + 120 : 220);
            }
        }
        if (n < 4) return null;
        float[] res = new float[n];
        System.arraycopy(out, 0, res, 0, n);
        return new Result(res, firstTurnPt);
    }

    private static float[] grow(float[] a) {
        float[] b = new float[a.length * 2];
        System.arraycopy(a, 0, b, 0, a.length);
        return b;
    }

    /** 단위 좌표(아래로 y 증가)에서 북쪽 0도·시계방향 방위각. */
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
