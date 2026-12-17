package io.github.k8home;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/**
 * 홈 2D 지도 경로선 어림(Map2dRoute) PC 시험. 차 없이 실제 지도 자료(k8map2d.pack) 위에서
 * 가상 경로를 만들고(교차로에서 무작위로 꺾음), 순정 내비처럼 회전 목록(종류·거리·도로 이름·진입 방위)을 흉내 내
 * 경로선이 실제 경로를 얼마나 따라가는지 잰다.
 *
 *  - 맞음: 실제 경로(보여 줄 범위) 중 그린 선에서 10 m 안인 비율
 *  - 틀림: 그린 선 중 실제 경로에서 15 m 넘게 벗어난 길이(엉뚱한 길) — 0 이어야 좋다
 *
 * 순정과 OSM 의 차이를 흉내: GPS 위치 ±6 m·방향 ±6°, 회전 거리 ±10 m, 도로 이름 30% 빠짐.
 * 쓰는 법: tools/map2d_route_sim/run.py (옛 방식 = git HEAD 의 Map2dRoute 를 Map2dRouteOld 로 함께 컴파일)
 */
public final class RouteSim {
    static final int TILE = 1 << 16;

    static final class Walk {
        final List<double[]> pts = new ArrayList<double[]>();   // 단위 좌표
        final List<Map2dRoute.Turn> turns = new ArrayList<Map2dRoute.Turn>();
        final List<Double> turnAt = new ArrayList<Double>();    // 출발점에서 m
        double length;
    }

    public static void main(String[] args) throws Exception {
        String pack = args[0];
        int trials = Integer.parseInt(args[1]);
        long seed = Long.parseLong(args[2]);
        boolean verbose = args.length > 3 && "-v".equals(args[3]);
        Map2dData data = Map2dData.open(new File(pack));
        if (data == null) throw new IllegalStateException("pack unreadable");
        String[][] places = {
            {"서울 시청", "37.5665", "126.9780"}, {"강남역", "37.4979", "127.0276"}, {"분당 정자", "37.3595", "127.1052"},
            {"포항 시내", "36.0190", "129.3435"}, {"부산 서면", "35.1577", "129.0596"}, {"대전 둔산", "36.3510", "127.3850"},
        };
        double[] sumOld = new double[4], sumNew = new double[4];
        int total = 0;
        for (String[] place : places) {
            double lat = Double.parseDouble(place[1]), lon = Double.parseDouble(place[2]);
            List<Map2dData.Tile> tiles = new ArrayList<Map2dData.Tile>();
            int cx = (int) (Map2dData.unitX(lon) / TILE), cy = (int) (Map2dData.unitY(lat) / TILE);
            for (int x = cx - 2; x <= cx + 2; x++) for (int y = cy - 2; y <= cy + 2; y++) tiles.add(data.load(x, y));
            Map2dRoute.Graph g = Map2dRoute.build(tiles);
            Map2dRouteOld.Graph og = Map2dRouteOld.build(tiles);
            double mpu = Map2dData.metersPerUnit(lat);
            Random rnd = new Random(seed ^ place[0].hashCode());
            double[] po = new double[4], pn = new double[4];
            int n = 0, guard = 0;
            while (n < trials && guard++ < trials * 50) {
                Walk w = walk(g, rnd, mpu, cx, cy);
                if (w == null || w.turns.size() < 2) continue;
                double nx = rnd.nextGaussian() * 6 / mpu, ny = rnd.nextGaussian() * 6 / mpu;
                double sx = w.pts.get(0)[0] + nx, sy = w.pts.get(0)[1] + ny;
                float h = (float) (bearingAt(w, 0) + rnd.nextGaussian() * 6);
                // 순정 회전 목록 흉내: 첫 회전은 차에서 m, 나머지는 앞 회전에서 m(±10 m), 이름 30% 빠짐
                Map2dRoute.Turn[] list = new Map2dRoute.Turn[Math.min(5, w.turns.size())];
                double prev = 0;
                for (int i = 0; i < list.length; i++) {
                    Map2dRoute.Turn t = w.turns.get(i);
                    double at = w.turnAt.get(i);
                    int m = (int) Math.max(0, Math.round(at - prev + rnd.nextGaussian() * 10));
                    prev = at;
                    double drop = System.getenv("SIM_NAME_DROP") != null ? Double.parseDouble(System.getenv("SIM_NAME_DROP")) : 0.3;
                    String name = rnd.nextDouble() < drop ? "" : t.name;
                    list[i] = new Map2dRoute.Turn(t.kind, m, name, t.inAngle);
                }
                int[] oldTurns = list.length >= 2 ? new int[] {list[0].kind, list[0].meters, list[1].kind, list[1].meters}
                    : new int[] {list[0].kind, list[0].meters};
                Map2dRouteOld.Result ro = Map2dRouteOld.trace(og, sx, sy, h, mpu, oldTurns);
                Map2dRoute.Result rn = Map2dRoute.trace(g, sx, sy, h, mpu, list);
                // 보여 줄 범위: 지도 칸 밖은 안 보이므로 1200 m 까지, 그리고 실제 경로 끝(5번째 회전 + 200 m)까지
                double horizon = Math.min(1200, w.length);
                double[] so = score(w, ro == null ? null : ro.pts, sx, sy, mpu, horizon);
                double[] sn = score(w, rn == null ? null : rn.pts, sx, sy, mpu, horizon);
                for (int k = 0; k < 4; k++) { po[k] += so[k]; pn[k] += sn[k]; }
                String why = rn == null ? "없음" : rn.stop.replaceAll("^[0-9]+/[0-9]+ ", "");
                STOPS.put(why, STOPS.getOrDefault(why, 0) + 1);
                if (verbose && (sn[1] > 30 || sn[0] < so[0] - 0.2)) {
                    double div = rn == null ? -1 : divergeAt(w, rn.pts, sx, sy, mpu);
                    StringBuilder at = new StringBuilder();
                    for (double ta : w.turnAt) at.append(Math.round(ta)).append(' ');
                    System.out.printf(Locale.ROOT, "  %s #%d old %.2f/%.0fm new %.2f/%.0fm 갈라짐 %.0fm 끝=%s turns=%s 실제자리=%s%n", place[0], n, so[0], so[1], sn[0], sn[1], div, rn == null ? "-" : rn.stop, describe(list), at.toString().trim());
                }
                n++;
            }
            System.out.printf(Locale.ROOT, "%-8s %3d회 | 옛: 맞음 %4.1f%% 틀림 %5.1fm (틀린 판 %4.1f%%) 그린 %5.0fm | 새: 맞음 %4.1f%% 틀림 %5.1fm (틀린 판 %4.1f%%) 그린 %5.0fm%n",
                place[0], n, 100 * po[0] / n, po[1] / n, 100 * po[2] / n, po[3] / n, 100 * pn[0] / n, pn[1] / n, 100 * pn[2] / n, pn[3] / n);
            for (int k = 0; k < 4; k++) { sumOld[k] += po[k]; sumNew[k] += pn[k]; }
            total += n;
        }
        System.out.printf(Locale.ROOT, "전체     %3d회 | 옛: 맞음 %4.1f%% 틀림 %5.1fm (틀린 판 %4.1f%%) 그린 %5.0fm | 새: 맞음 %4.1f%% 틀림 %5.1fm (틀린 판 %4.1f%%) 그린 %5.0fm%n",
            total, 100 * sumOld[0] / total, sumOld[1] / total, 100 * sumOld[2] / total, sumOld[3] / total,
            100 * sumNew[0] / total, sumNew[1] / total, 100 * sumNew[2] / total, sumNew[3] / total);
        data.close();
        if (!STOPS.isEmpty()) System.out.println("끝난 이유: " + STOPS);
    }

    static final java.util.TreeMap<String, Integer> STOPS = new java.util.TreeMap<String, Integer>();
    static String describe(Map2dRoute.Turn[] list) {
        StringBuilder b = new StringBuilder();
        for (Map2dRoute.Turn t : list) b.append(t.kind).append('/').append(t.meters).append('/').append(t.name).append('/').append(t.inAngle).append(' ');
        return b.toString().trim();
    }

    /** 차가 달릴 만한 도로(등급 0~5)에서 출발해 교차로마다 35% 로 꺾는 가상 경로. */
    static Walk walk(Map2dRoute.Graph g, Random rnd, double mpu, int tcx, int tcy) {
        if (g.pts.isEmpty()) return null;
        int c = rnd.nextInt(g.pts.size());
        if (g.cls.get(c) > 5) return null;
        int[] p = g.pts.get(c);
        int n = p.length / 2;
        if (n < 2) return null;
        // 가운데 타일(약 1 km) 안에서 출발
        double ox = (tcx + 0.5) * TILE, oy = (tcy + 0.5) * TILE;
        if (Math.abs(p[0] - ox) > TILE * 0.6 || Math.abs(p[1] - oy) > TILE * 0.6) return null;
        int dir = g.oneway.get(c) || rnd.nextBoolean() ? 1 : -1;
        int i = dir > 0 ? 0 : n - 1;
        Walk w = new Walk();
        w.pts.add(new double[] {p[i * 2], p[i * 2 + 1]});
        int ni = i + dir;
        double px = p[i * 2], py = p[i * 2 + 1];
        int steps = 0;
        while (steps++ < 2000) {
            int[] q = g.pts.get(c);
            double vx = q[ni * 2], vy = q[ni * 2 + 1];
            double seg = Math.hypot(vx - px, vy - py) * mpu;
            float inH = Map2dRoute.bearing(px, py, vx, vy);
            w.length += seg;
            w.pts.add(new double[] {vx, vy});
            px = vx;
            py = vy;
            if (w.length > 2600 || (w.turns.size() >= 5 && w.length > w.turnAt.get(w.turns.size() - 1) + 250)) break;
            // 다음 갈 곳 후보
            long key = ((long) q[ni * 2] << 32) ^ (q[ni * 2 + 1] & 0xFFFFFFFFL);
            int[] refs = g.nodes.get(key);
            List<int[]> opts = new ArrayList<int[]>();
            List<Float> angs = new ArrayList<Float>();
            if (refs != null) {
                for (int r = 0; r < refs.length; r += 2) {
                    int oc = refs[r], oi = refs[r + 1];
                    if (g.cls.get(oc) > 5) continue;
                    int[] o = g.pts.get(oc);
                    for (int od = 1; od >= -1; od -= 2) {
                        int nj = oi + od;
                        if (nj < 0 || nj >= o.length / 2) continue;
                        if (od < 0 && g.oneway.get(oc)) continue;
                        if (oc == c && nj == ni - dir) continue;   // 온 길
                        float outH = Map2dRoute.bearing(vx, vy, o[nj * 2], o[nj * 2 + 1]);
                        float a = Map2dRoute.angleDiff(outH, inH);
                        if (Math.abs(a) > 150) continue;   // 되돌아가기·U턴 없음
                        opts.add(new int[] {oc, nj, od});
                        angs.add(a);
                    }
                }
            }
            if (opts.isEmpty()) break;
            int straight = 0;
            for (int k = 1; k < opts.size(); k++) if (Math.abs(angs.get(k)) < Math.abs(angs.get(straight))) straight = k;
            int pick = straight;
            if (opts.size() >= 2 && rnd.nextDouble() < 0.35 && w.length > 60) {
                List<Integer> turnable = new ArrayList<Integer>();
                for (int k = 0; k < opts.size(); k++) if (k != straight && Math.abs(angs.get(k)) >= 12) turnable.add(k);
                if (!turnable.isEmpty()) pick = turnable.get(rnd.nextInt(turnable.size()));
            }
            float a = angs.get(pick);
            // 순정은 진짜 교차로(도로 끝 3개 이상)에서 방향이 바뀌면 안내한다(갈 수 있는 길이 하나뿐인 T자도)
            int ends = 0;
            if (refs != null) for (int r = 0; r < refs.length; r += 2) {
                int[] o = g.pts.get(refs[r]);
                ends += (refs[r + 1] > 0 ? 1 : 0) + (refs[r + 1] < o.length / 2 - 1 ? 1 : 0);
            }
            boolean junction = opts.size() >= 2 || ends >= 3;
            if (junction && (pick != straight || Math.abs(a) > 35)) {
                int kind;
                if (a < -35) kind = MapMotionView.TURN_LEFT;
                else if (a > 35) kind = MapMotionView.TURN_RIGHT;
                else if (a < 0) kind = MapMotionView.TURN_KEEP_LEFT;
                else kind = MapMotionView.TURN_KEEP_RIGHT;
                int[] chosen = opts.get(pick);
                // 순정 angle 추정 = 회전 지점에 들어올 때 방위(북 0 시계방향)
                int inAngle = Math.round(((inH % 360) + 360) % 360);
                w.turns.add(new Map2dRoute.Turn(kind, 0, g.name.get(chosen[0]), inAngle));
                w.turnAt.add(w.length);
            } else if (pick != straight) {
                break;
            }
            int[] chosen = opts.get(pick);
            c = chosen[0];
            ni = chosen[1];
            dir = chosen[2];
        }
        return w.length > 150 ? w : null;
    }

    static double bearingAt(Walk w, int i) {
        double[] a = w.pts.get(i), b = w.pts.get(Math.min(w.pts.size() - 1, i + 1));
        return Map2dRoute.bearing(a[0], a[1], b[0], b[1]);
    }

    /** {맞음 비율, 틀린 m, 틀린 판(0/1), 그린 m}. pts 는 (sx,sy) 기준 상대 좌표. */
    static double[] score(Walk w, float[] pts, double sx, double sy, double mpu, double horizon) {
        if (pts == null || pts.length < 4) return new double[] {0, 0, 0, 0};
        // 실제 경로를 5 m 마다 찍어 그린 선과의 거리
        List<double[]> truth = sample(w.pts, 5 / mpu, horizon / mpu);
        List<double[]> drawn = new ArrayList<double[]>();
        for (int i = 0; i < pts.length; i += 2) drawn.add(new double[] {pts[i] + sx, pts[i + 1] + sy});
        List<double[]> dSample = sample(drawn, 5 / mpu, 1e18);
        int hit = 0;
        for (double[] t : truth) if (distToLine(t, drawn) * mpu <= 10) hit++;
        double wrong = 0, drawnLen = dSample.size() * 5;
        // 실제 경로 전체(보여 줄 범위 + 여유)와 비교
        // 실제 경로 길이까지만(가상 경로가 끝난 뒤를 그린 건 셈하지 않음)
        for (int i = 0; i < dSample.size() && i * 5 <= w.length; i++) if (distToLine(dSample.get(i), w.pts) * mpu > 15) wrong += 5;
        return new double[] {truth.isEmpty() ? 0 : hit / (double) truth.size(), wrong, wrong > 30 ? 1 : 0, drawnLen};
    }

    /** 그린 선을 따라 처음으로 실제 경로에서 15 m 넘게 벗어난 자리(m). */
    static double divergeAt(Walk w, float[] pts, double sx, double sy, double mpu) {
        List<double[]> drawn = new ArrayList<double[]>();
        for (int i = 0; i < pts.length; i += 2) drawn.add(new double[] {pts[i] + sx, pts[i + 1] + sy});
        List<double[]> ds = sample(drawn, 5 / mpu, 1e18);
        for (int i = 0; i < ds.size(); i++) if (distToLine(ds.get(i), w.pts) * mpu > 15) return i * 5;
        return -1;
    }

    static List<double[]> sample(List<double[]> line, double step, double maxLen) {
        List<double[]> out = new ArrayList<double[]>();
        double carry = 0, walked = 0;
        for (int i = 0; i + 1 < line.size(); i++) {
            double[] a = line.get(i), b = line.get(i + 1);
            double len = Math.hypot(b[0] - a[0], b[1] - a[1]);
            double t = carry;
            while (t <= len) {
                if (walked + t > maxLen) return out;
                double f = len == 0 ? 0 : t / len;
                out.add(new double[] {a[0] + (b[0] - a[0]) * f, a[1] + (b[1] - a[1]) * f});
                t += step;
            }
            carry = t - len;
            walked += len;
        }
        return out;
    }

    static double distToLine(double[] p, List<double[]> line) {
        double best = Double.MAX_VALUE;
        for (int i = 0; i + 1 < line.size(); i++) {
            double[] a = line.get(i), b = line.get(i + 1);
            double dx = b[0] - a[0], dy = b[1] - a[1], dd = dx * dx + dy * dy;
            double t = dd <= 0 ? 0 : ((p[0] - a[0]) * dx + (p[1] - a[1]) * dy) / dd;
            t = t < 0 ? 0 : t > 1 ? 1 : t;
            double qx = a[0] + t * dx - p[0], qy = a[1] + t * dy - p[1];
            best = Math.min(best, qx * qx + qy * qy);
        }
        return Math.sqrt(best);
    }
}
