package io.github.k8home;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.TreeMap;

/**
 * 1.0.118: RouteSim 과 같은 가상 경로(같은 seed·횟수)로 경로선이 틀리거나 짧게 끝나는 이유를 유형별로 센다.
 *  - 틀린 판(엉뚱한 길 30 m 넘게): 어디서 갈라졌나(시작 도로 / 회전 지점 / 회전 없는 직진 갈래) × 그 자리 특징(고가·지하, 평행 도로, 급커브)
 *  - 짧게 끝난 판(맞음 90% 미만, 틀림 없음): 끝난 이유(no-match, ambig, stuck, name) × 몇 번째 회전
 * 쓰는 법: python tools/map2d_route_sim/run.py --probe tools/map2d_route_sim/MissClassify.java --pack <지도> [150 7 -v]
 */
public final class MissClassify {
    static final TreeMap<String, double[]> WRONG = new TreeMap<String, double[]>();   // {판 수, 틀린 m 합}
    static final TreeMap<String, double[]> SHORT = new TreeMap<String, double[]>();   // {판 수, 놓친 비율 합}
    static Map2dRoute.Graph CUR_G;
    static float CUR_H;
    static final TreeMap<String, double[]> NOMATCH = new TreeMap<String, double[]>();
    static final TreeMap<String, double[]> FEAT = new TreeMap<String, double[]>();

    static void add(TreeMap<String, double[]> m, String k, double v) {
        double[] a = m.get(k);
        if (a == null) m.put(k, a = new double[2]);
        a[0]++;
        a[1] += v;
    }

    public static void main(String[] args) throws Exception {
        String pack = args[0];
        int trials = args.length > 1 ? Integer.parseInt(args[1]) : 150;
        long seed = args.length > 2 ? Long.parseLong(args[2]) : 7;
        boolean verbose = args.length > 3;   // 넷째 인자 아무거나(run.py 가 -v 를 먼저 가져감)
        Map2dData data = Map2dData.open(new File(pack));
        // 실험 설정: 환경 변수 SET="이름=값,..." → Map2dRoute 의 static 필드(없으면 무시)
        String set = System.getenv("SET");
        if (set != null) for (String kv : set.split(",")) {
            String[] p = kv.split("=");
            if (p.length != 2) continue;
            try {
                java.lang.reflect.Field f = Map2dRoute.class.getDeclaredField(p[0].trim());
                f.setAccessible(true);
                Class<?> ty = f.getType();
                if (ty == boolean.class) f.setBoolean(null, Boolean.parseBoolean(p[1]));
                else if (ty == float.class) f.setFloat(null, Float.parseFloat(p[1]));
                else if (ty == double.class) f.setDouble(null, Double.parseDouble(p[1]));
                else if (ty == int.class) f.setInt(null, Integer.parseInt(p[1]));
                System.out.println("설정 " + p[0] + "=" + p[1]);
            } catch (Exception e) { System.out.println("설정 무시 " + kv + ": " + e); }
        }
        String[][] places = {
            {"서울 시청", "37.5665", "126.9780"}, {"강남역", "37.4979", "127.0276"}, {"분당 정자", "37.3595", "127.1052"},
            {"포항 시내", "36.0190", "129.3435"}, {"부산 서면", "35.1577", "129.0596"}, {"대전 둔산", "36.3510", "127.3850"},
        };
        int total = 0;
        double sumAcc = 0, sumWrong = 0, wrongTrials = 0;
        long nanos = 0;
        for (String[] place : places) {
            double lat = Double.parseDouble(place[1]), lon = Double.parseDouble(place[2]);
            List<Map2dData.Tile> tiles = new ArrayList<Map2dData.Tile>();
            int cx = (int) (Map2dData.unitX(lon) / RouteSim.TILE), cy = (int) (Map2dData.unitY(lat) / RouteSim.TILE);
            for (int x = cx - 2; x <= cx + 2; x++) for (int y = cy - 2; y <= cy + 2; y++) tiles.add(data.load(x, y));
            Map2dRoute.Graph g = Map2dRoute.build(tiles);
            double mpu = Map2dData.metersPerUnit(lat);
            Random rnd = new Random(seed ^ place[0].hashCode());
            int n = 0, guard = 0;
            while (n < trials && guard++ < trials * 50) {
                RouteSim.Walk w = RouteSim.walk(g, rnd, mpu, cx, cy);
                if (w == null || w.turns.size() < 2) continue;
                double nx = rnd.nextGaussian() * 6 / mpu, ny = rnd.nextGaussian() * 6 / mpu;
                double sx = w.pts.get(0)[0] + nx, sy = w.pts.get(0)[1] + ny;
                float h = (float) (RouteSim.bearingAt(w, 0) + rnd.nextGaussian() * 6);
                Map2dRoute.Turn[] list = new Map2dRoute.Turn[Math.min(5, w.turns.size())];
                double prev = 0;
                for (int i = 0; i < list.length; i++) {
                    Map2dRoute.Turn t = w.turns.get(i);
                    double at = w.turnAt.get(i);
                    int m = (int) Math.max(0, Math.round(at - prev + rnd.nextGaussian() * 10));
                    prev = at;
                    String name = rnd.nextDouble() < 0.3 ? "" : t.name;
                    list[i] = new Map2dRoute.Turn(t.kind, m, name, t.inAngle);
                }
                CUR_G = g;
                CUR_H = h;
                long t0 = System.nanoTime();
                Map2dRoute.Result rn = Map2dRoute.trace(g, sx, sy, h, mpu, list);
                nanos += System.nanoTime() - t0;
                double horizon = Math.min(1200, w.length);
                double[] s = RouteSim.score(w, rn == null ? null : rn.pts, sx, sy, mpu, horizon);
                sumAcc += s[0];
                sumWrong += s[1];
                wrongTrials += s[2];
                n++;
                String why = rn == null ? "none" : rn.stopWhy;
                if (rn == null) {
                    add(SHORT, "선 없음", 1 - s[0]);
                    continue;
                }
                if (s[1] > 30) {
                    String cat = classifyWrong(g, w, rn, list, sx, sy, mpu);
                    add(WRONG, cat, s[1]);
                    if (verbose) {
                        System.out.printf(Locale.ROOT, "  틀림 %s #%d %.0fm [%s] 끝=%s turns=%s at=%s%n", place[0], n - 1, s[1], cat, rn.stop, RouteSim.describe(list), w.turnAt);
                        splitDetail(g, w, rn, sx, sy, mpu);
                    }
                } else if (s[0] < 0.9) {
                    int k = rn.stopK;
                    String key = why + (k == 0 ? " (첫 회전)" : k == 1 ? " (2번째)" : " (3번째~)");
                    add(SHORT, key, 1 - s[0]);
                    if ("no-match".equals(why) || "stuck".equals(why)) add(NOMATCH, why + ": " + noMatchCause(w, list, k, rn, sx, sy, mpu), 1 - s[0]);
                }
            }
            total += n;
        }
        System.out.printf(Locale.ROOT, "전체 %d회: 맞음 %.1f%% 틀림 %.1fm 틀린 판 %.1f%%  trace 평균 %.2f ms%n",
            total, 100 * sumAcc / total, sumWrong / total, 100 * wrongTrials / total, nanos / 1e6 / total);
        System.out.println("== 틀린 판(엉뚱한 길 30 m 초과): 유형 → 판 수, 틀린 m 합(전체 평균 기여) ==");
        for (java.util.Map.Entry<String, double[]> e : WRONG.entrySet())
            System.out.printf(Locale.ROOT, "  %-40s %3.0f판  %6.0fm (평균 기여 %.2fm)%n", e.getKey(), e.getValue()[0], e.getValue()[1], e.getValue()[1] / total);
        System.out.println("== 짧게 끝난 판(맞음 90% 미만, 틀림 없음): 끝난 이유 → 판 수, 놓친 비율 합(전체 맞음 % 손실) ==");
        for (java.util.Map.Entry<String, double[]> e : SHORT.entrySet())
            System.out.printf(Locale.ROOT, "  %-40s %3.0f판  맞음 손실 %.1f%%p%n", e.getKey(), e.getValue()[0], 100 * e.getValue()[1] / total);
        System.out.println("== no-match/stuck 원인(실제 회전 지점 기준) ==");
        for (java.util.Map.Entry<String, double[]> e : NOMATCH.entrySet())
            System.out.printf(Locale.ROOT, "  %-40s %3.0f판  맞음 손실 %.1f%%p%n", e.getKey(), e.getValue()[0], 100 * e.getValue()[1] / total);
        System.out.println("== 갈라진 자리 특징(틀린 판, 중복 가능) ==");
        for (java.util.Map.Entry<String, double[]> e : FEAT.entrySet())
            System.out.printf(Locale.ROOT, "  %-40s %3.0f판  %6.0fm%n", e.getKey(), e.getValue()[0], e.getValue()[1]);
        data.close();
    }

    /** 틀린 판 분류: 그린 선이 실제 경로에서 처음 벗어난 자리를 실제 경로 거리로 바꿔 회전 지점과 비교. */
    static String classifyWrong(Map2dRoute.Graph g, RouteSim.Walk w, Map2dRoute.Result rn, Map2dRoute.Turn[] list,
            double sx, double sy, double mpu) {
        List<double[]> drawn = new ArrayList<double[]>();
        for (int i = 0; i < rn.pts.length; i += 2) drawn.add(new double[] {rn.pts[i] + sx, rn.pts[i + 1] + sy});
        List<double[]> ds = RouteSim.sample(drawn, 5 / mpu, 1e18);
        int di = -1;
        for (int i = 0; i < ds.size(); i++) if (RouteSim.distToLine(ds.get(i), w.pts) * mpu > 15) { di = i; break; }
        if (di < 0) return "?";
        double[] lastGood = ds.get(Math.max(0, di - 2));
        double[] bad = ds.get(di);
        double along = alongLine(lastGood, w.pts) * mpu;   // 실제 경로에서 몇 m 자리
        double div = di * 5;
        String where;
        if (div <= 25) where = "시작 도로";
        else {
            int j = -1;
            double bestGap = 1e9;
            for (int i = 0; i < w.turnAt.size(); i++) {
                double gap = Math.abs(w.turnAt.get(i) - along);
                if (gap < bestGap) { bestGap = gap; j = i; }
            }
            if (j >= 0 && bestGap <= 70) {
                double d = along - w.turnAt.get(j);
                String phase = Math.abs(d) <= 15 ? "같은 교차로 다른 갈래" : d < 0 ? "먼저 꺾음" : "지나쳐 꺾음/직진";
                where = (j >= list.length ? "목록 밖 회전(6번째~)" : "회전 " + (j + 1)) + " " + phase;
                if (j >= list.length) where = "목록 밖 회전(6번째~)";
            } else where = "회전 없는 구간 갈래";
        }
        // 특징
        double wrongM = 0;
        for (int i = di; i < ds.size(); i++) if (RouteSim.distToLine(ds.get(i), w.pts) * mpu > 15) wrongM += 5;
        boolean layer = false, parallel = false;
        float hTrue = headingAt(w.pts, along / mpu);
        double r = 40 / mpu;
        for (int c = 0; c < g.P.length; c++) {
            if (bad[0] < g.minX[c] - r || bad[0] > g.maxX[c] + r || bad[1] < g.minY[c] - r || bad[1] > g.maxY[c] + r) continue;
            int[] p = g.P[c];
            for (int i = 0; i + 1 < p.length / 2; i++) {
                double[] a = {p[i * 2], p[i * 2 + 1]}, b = {p[i * 2 + 2], p[i * 2 + 3]};
                List<double[]> seg = new ArrayList<double[]>();
                seg.add(a);
                seg.add(b);
                double d = RouteSim.distToLine(lastGood, seg) * mpu;
                if (d > 40) continue;
                if (g.layerOf(c) != Map2dRoute.LAYER_NONE) layer = true;
                float sh = Map2dRoute.bearing(a[0], a[1], b[0], b[1]);
                float diff = Math.abs(Map2dRoute.angleDiff(sh, hTrue));
                if (d > 8 && d <= 35 && (diff < 20 || diff > 160) && g.CLS[c] <= 5) parallel = true;
            }
        }
        float h0 = headingAt(w.pts, Math.max(0, along - 40) / mpu), h1 = headingAt(w.pts, (along + 40) / mpu);
        boolean curve = Math.abs(Map2dRoute.angleDiff(h1, h0)) > 50;
        if (layer) add(FEAT, "고가·지하(다리/터널 40m 안)", wrongM);
        if (parallel) add(FEAT, "평행 도로(8~35m 옆 같은 방향)", wrongM);
        if (curve) add(FEAT, "급커브·회전(±40m 50도 넘게)", wrongM);
        if (!layer && !parallel && !curve) add(FEAT, "특징 없음", wrongM);
        return where;
    }

    /** 실제 경로와 그린 선이 갈린 꼭짓점에서 갈래 목록. */
    static void splitDetail(Map2dRoute.Graph g, RouteSim.Walk w, Map2dRoute.Result rn, double sx, double sy, double mpu) {
        List<double[]> drawn = new ArrayList<double[]>();
        for (int i = 0; i < rn.pts.length; i += 2) drawn.add(new double[] {rn.pts[i] + sx, rn.pts[i + 1] + sy});
        for (int k = 0; k + 1 < w.pts.size(); k++) {
            double[] v = w.pts.get(k), nx = w.pts.get(k + 1);
            boolean on = RouteSim.distToLine(v, drawn) * mpu < 1.5;
            double[] mid = {(v[0] + nx[0]) / 2, (v[1] + nx[1]) / 2};
            if (!on || RouteSim.distToLine(mid, drawn) * mpu < 3) continue;
            long key = ((long) (int) v[0] << 32) ^ (((int) v[1]) & 0xFFFFFFFFL);
            int[] refs = g.refsAt(key);
            double lat = Math.toDegrees(Math.atan(Math.sinh(Math.PI * (1 - 2 * v[1] / (double) (1L << 31)))));
            double lon = v[0] / (double) (1L << 31) * 360 - 180;
            double[] pv = w.pts.get(Math.max(0, k - 1));
            float inH = Map2dRoute.bearing(pv[0], pv[1], v[0], v[1]);
            float trueH = Map2dRoute.bearing(v[0], v[1], nx[0], nx[1]);
            System.out.printf(Locale.ROOT, "     갈린 점 %.6f,%.6f 실제거리 %.0fm in=%.0f 실제→%.0f%n", lat, lon, alongLine(v, w.pts) * mpu, inH, Map2dRoute.angleDiff(trueH, inH));
            if (refs != null) for (int r = 0; r < refs.length; r += 2) {
                int oc = refs[r], oi = refs[r + 1];
                int[] q = g.P[oc];
                for (int od = 1; od >= -1; od -= 2) {
                    int ni = oi + od;
                    if (ni < 0 || ni >= q.length / 2) continue;
                    float a1 = Map2dRoute.angleDiff(Map2dRoute.bearing(v[0], v[1], q[ni * 2], q[ni * 2 + 1]), inH);
                    double[] nxt = {q[ni * 2], q[ni * 2 + 1]};
                    // 갈래를 따라 8 m 간 점이 실제 경로/그린 선 위에 있나
                    List<double[]> br = new ArrayList<double[]>();
                    br.add(v);
                    for (int j = ni; j >= 0 && j < q.length / 2 && br.size() < 6; j += od) br.add(new double[] {q[j * 2], q[j * 2 + 1]});
                    double[] p8 = pointAt(br, Math.min(8 / mpu, 0.9 * lenOf(br)));
                    boolean isTrue = RouteSim.distToLine(p8, w.pts) * mpu < 1.5;
                    boolean isDrawn = RouteSim.distToLine(p8, drawn) * mpu < 1.5;
                    if (Math.abs(a1) > 170 && isTrue) { isTrue = false; isDrawn = false; }   // 들어온 길
                    double len = Math.hypot(nxt[0] - v[0], nxt[1] - v[1]) * mpu;
                    System.out.printf(Locale.ROOT, "       %s%s c%d cls%d ow=%s L=%d 각%5.0f 첫마디%3.0fm '%s'%n", isTrue ? "T" : " ", isDrawn ? "D" : " ",
                        oc, g.CLS[oc], g.OW[oc] && od < 0 ? "역주행" : g.OW[oc] ? "Y" : "n", g.layerOf(oc), a1, len, g.NM[oc]);
                }
            }
            return;
        }
    }

    /** 끊긴 회전(k번째)의 실제 자리에서 20 m 현(chord) 각도·진입 방위 오차·그린 선 끝과의 거리로 원인 추정. */
    static String noMatchCause(RouteSim.Walk w, Map2dRoute.Turn[] list, int k, Map2dRoute.Result rn, double sx, double sy, double mpu) {
        if (k >= list.length || k >= w.turnAt.size()) return "목록 끝";
        double at = w.turnAt.get(k) / mpu;
        double[] pin = pointAt(w.pts, at - 20 / mpu), pj = pointAt(w.pts, at), pout = pointAt(w.pts, at + 20 / mpu);
        float inH = Map2dRoute.bearing(pin[0], pin[1], pj[0], pj[1]);
        float a = Map2dRoute.angleDiff(Map2dRoute.bearing(pj[0], pj[1], pout[0], pout[1]), inH);
        Map2dRoute.Turn t = list[k];
        boolean match;
        if (t.kind == MapMotionView.TURN_KEEP_LEFT) match = a < -4 && a > -75;
        else if (t.kind == MapMotionView.TURN_KEEP_RIGHT) match = a > 4 && a < 75;
        else if (t.kind == MapMotionView.TURN_LEFT) match = a < -35 && a > -150;
        else if (t.kind == MapMotionView.TURN_RIGHT) match = a > 35 && a < 150;
        else match = true;
        float inErr = t.inAngle >= 0 ? Math.abs(Map2dRoute.angleDiff(inH, t.inAngle)) : 0;
        // 그린 선 끝이 실제 경로에서 몇 m 자리인가
        double[] end = {rn.pts[rn.pts.length - 2] + sx, rn.pts[rn.pts.length - 1] + sy};
        double endAt = alongLine(end, w.pts) * mpu;
        double gap = w.turnAt.get(k) - endAt;
        if (!match) return "꺾임 종류 어긋남(현 각도 " + (Math.abs(a) < 35 ? "<35" : ">=35") + ", 종류 " + t.kind + ")";
        if (inErr > 75) return "진입 방위 어긋남";
        if (gap > 80) return "회전 한참 앞에서 끊김(길 잇기 실패)";
        if (System.getenv("NM_V") != null) {
            System.out.printf(Locale.ROOT, "   NM k=%d kind=%d a=%.0f inErr=%.0f gap=%.0f want=%d name='%s' turns=%s at=%s%n", k, t.kind, a, inErr, gap, t.meters, t.name, RouteSim.describe(list), w.turnAt);
            if (CUR_G != null) try {
                java.lang.reflect.Field f = Map2dRoute.class.getDeclaredField("DBG");
                f.setBoolean(null, true);
                Map2dRoute.trace(CUR_G, sx, sy, CUR_H, mpu, list);
                f.setBoolean(null, false);
            } catch (Exception e) { /* src 판엔 DBG 없음 */ }
        }
        return "각도·방위 맞는데 못 찾음(창·갈래)";
    }

    static double lenOf(List<double[]> l) {
        double s = 0;
        for (int i = 0; i + 1 < l.size(); i++) s += Math.hypot(l.get(i + 1)[0] - l.get(i)[0], l.get(i + 1)[1] - l.get(i)[1]);
        return s;
    }

    static double[] pointAt(List<double[]> line, double at) {
        double walked = 0;
        if (at < 0) at = 0;
        for (int i = 0; i + 1 < line.size(); i++) {
            double[] a = line.get(i), b = line.get(i + 1);
            double len = Math.hypot(b[0] - a[0], b[1] - a[1]);
            if (walked + len >= at) {
                double f = len <= 0 ? 0 : (at - walked) / len;
                return new double[] {a[0] + (b[0] - a[0]) * f, a[1] + (b[1] - a[1]) * f};
            }
            walked += len;
        }
        return line.get(line.size() - 1);
    }

    static double alongLine(double[] p, List<double[]> line) {
        double best = Double.MAX_VALUE, bestAt = 0, walked = 0;
        for (int i = 0; i + 1 < line.size(); i++) {
            double[] a = line.get(i), b = line.get(i + 1);
            double dx = b[0] - a[0], dy = b[1] - a[1], dd = dx * dx + dy * dy;
            double t = dd <= 0 ? 0 : ((p[0] - a[0]) * dx + (p[1] - a[1]) * dy) / dd;
            t = t < 0 ? 0 : t > 1 ? 1 : t;
            double qx = a[0] + t * dx - p[0], qy = a[1] + t * dy - p[1];
            double d = qx * qx + qy * qy;
            double len = Math.sqrt(dd);
            if (d < best) { best = d; bestAt = walked + t * len; }
            walked += len;
        }
        return bestAt;
    }

    static float headingAt(List<double[]> line, double at) {
        double walked = 0;
        for (int i = 0; i + 1 < line.size(); i++) {
            double[] a = line.get(i), b = line.get(i + 1);
            double len = Math.hypot(b[0] - a[0], b[1] - a[1]);
            if (walked + len >= at || i + 2 == line.size()) return Map2dRoute.bearing(a[0], a[1], b[0], b[1]);
            walked += len;
        }
        return 0;
    }
}
