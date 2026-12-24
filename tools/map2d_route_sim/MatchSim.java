package io.github.k8home;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/**
 * 1.0.153: 도로 맞춤 비교 — 예전 방식(Map2dRoute.snap, 매번 가장 가까운 길)과 새 방식(Map2dMatcher, 이어진 길)을 같은 GPS 로 잰다.
 * 길 두 가지: 전국 6곳 가상 주행(RouteSim.walk), 실차 주행 궤적(환경 변수 TRACK=파일: 한 줄 '궤적번호 초 위도 경도', 순정 내비가
 * 도로에 맞춘 자리라 진짜 길로 본다. 개인 자료이므로 저장소에 넣지 않는다).
 * GPS 흉내는 SnapSim 과 같다(천천히 변하는 쏠림 + 잔떨림 1.5 m, 방향 ±4°).
 * 틀린 도로 = 표시 자리가 진짜 길에서 WRONG_M(가상 6, 실차 9: 순정 지도와 OSM 이 몇 m 어긋남) 넘게 벗어남. 튐 = 틀린 도로로 새로 옮겨 붙은 횟수.
 * DUMP=<파일>: 예전 방식이 가장 오래 틀린 길에 붙고 새 방식은 내내 맞은 구간의 GPS 를 적는다(가상 주행만, tools/emu_match.cjs 로 재생).
 * 쓰는 법: python tools/map2d_route_sim/run.py --probe tools/map2d_route_sim/MatchSim.java --pack <지도> 경로수 seed 쏠림m
 */
public final class MatchSim {
    static final class Score {
        long fixes, on, wrong, enter, long3, nanos, max, late, turned;
        double cross;
        String line(String name) {
            return String.format(Locale.ROOT, "  %-6s 틀린 도로 %5.2f%% | 튐 %4d번(3초 넘게 %3d번) | 진짜 길과 %.1fm | 붙음 %.1f%% | 꺾은 뒤 4초 틀림 %.1f%% | %.1fµs(최대 %.0f)",
                name, 100.0 * wrong / fixes, enter, long3, cross / fixes, 100.0 * on / fixes, 100.0 * late / Math.max(1, turned), nanos / 1e3 / fixes, max / 1e3);
        }
    }

    public static void main(String[] args) throws Exception {
        Map2dData data = Map2dData.open(new File(args[0]));
        int trials = args.length > 1 ? Integer.parseInt(args[1]) : 60;
        long seed = args.length > 2 ? Long.parseLong(args[2]) : 7;
        double bias = args.length > 3 ? Double.parseDouble(args[3]) : 10;
        set();
        String[][] places = {
            {"서울 시청", "37.5665", "126.9780"}, {"강남역", "37.4979", "127.0276"}, {"분당 정자", "37.3595", "127.1052"},
            {"포항 시내", "36.0190", "129.3435"}, {"부산 서면", "35.1577", "129.0596"}, {"대전 둔산", "36.3510", "127.3850"},
        };
        Score a = new Score(), b = new Score();
        for (String[] place : places) {
            double lat = Double.parseDouble(place[1]), lon = Double.parseDouble(place[2]);
            int cx = (int) (Map2dData.unitX(lon) / RouteSim.TILE), cy = (int) (Map2dData.unitY(lat) / RouteSim.TILE);
            Map2dRoute.Graph g = graph(data, cx, cy, 2);
            double mpu = Map2dData.metersPerUnit(lat);
            Random rnd = new Random(seed ^ place[0].hashCode() ^ 0x5A5A);
            int n = 0, guard = 0;
            while (n < trials && guard++ < trials * 50) {
                RouteSim.Walk w = RouteSim.walk(g, rnd, mpu, cx, cy);
                if (w == null || w.length < 400) continue;
                n++;
                drive(g, w.pts, mpu, 8 + rnd.nextDouble() * 12, bias, rnd, 6, a, b);
            }
        }
        System.out.println("가상 주행 " + a.fixes + "초, GPS 쏠림 " + (int) bias + "m\n" + a.line("예전") + "\n" + b.line("새 방식"));
        if (DUMP != null) {
            java.nio.file.Files.write(new File(DUMP).toPath(), best.getBytes("UTF-8"));
            System.out.println("장면 저장: 예전 방식이 " + bestRun + "초 틀림");
        }
        String track = System.getenv("TRACK");
        if (track != null) {
            a = new Score();
            b = new Score();
            List<List<double[]>> all = new ArrayList<List<double[]>>();
            String id = "";
            BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(track), "UTF-8"));
            for (String l; (l = r.readLine()) != null; ) {
                String[] p = l.split("\\s+");
                if (!p[0].equals(id)) all.add(new ArrayList<double[]>());
                id = p[0];
                double la = Double.parseDouble(p[2]), lo = Double.parseDouble(p[3]);
                List<double[]> t = all.get(all.size() - 1);
                double[] q = {Map2dData.unitX(lo), Map2dData.unitY(la)};
                if (t.isEmpty() || Math.hypot(q[0] - t.get(t.size() - 1)[0], q[1] - t.get(t.size() - 1)[1]) > 1e-9) t.add(q);
            }
            r.close();
            for (int k = 0; k < 20; k++) for (int ti = 0; ti < all.size(); ti++) {
                List<double[]> t = all.get(ti);
                double mpu = Map2dData.metersPerUnit(Map2dData.latOf(t.get(0)[1]));
                int cx = (int) (t.get(0)[0] / RouteSim.TILE), cy = (int) (t.get(0)[1] / RouteSim.TILE);
                Map2dRoute.Graph g = cached(data, ti, cx, cy);
                drive(g, t, mpu, 9 + k % 5 * 2, bias, new Random(seed + k * 31 + ti), 9, a, b);
            }
            System.out.println("실차 주행 궤적 " + all.size() + "개×20번 " + a.fixes + "초, GPS 쏠림 " + (int) bias + "m\n" + a.line("예전") + "\n" + b.line("새 방식"));
        }
        data.close();
    }

    static final java.util.HashMap<Integer, Map2dRoute.Graph> GRAPHS = new java.util.HashMap<Integer, Map2dRoute.Graph>();
    static Map2dRoute.Graph cached(Map2dData data, int ti, int cx, int cy) throws Exception {
        Map2dRoute.Graph g = GRAPHS.get(ti);
        if (g == null) GRAPHS.put(ti, g = graph(data, cx, cy, 5));
        return g;
    }

    static Map2dRoute.Graph graph(Map2dData data, int cx, int cy, int r) throws Exception {
        List<Map2dData.Tile> tiles = new ArrayList<Map2dData.Tile>();
        for (int x = cx - r; x <= cx + r; x++) for (int y = cy - r; y <= cy + r; y++) {
            Map2dData.Tile t = data.load(x, y);
            if (t != null) tiles.add(t);
        }
        return Map2dRoute.build(tiles);
    }

    static void drive(Map2dRoute.Graph g, List<double[]> pts, double mpu, double v, double bias, Random rnd, double wrongM, Score a, Score b) {
        List<double[]> fine = RouteSim.sample(pts, 2 / mpu, 1e18);
        double rho = 0.9, sd = bias * Math.sqrt(1 - rho * rho);
        double bx = rnd.nextGaussian() * bias, by = rnd.nextGaussian() * bias;
        int prevC = -1;
        Map2dMatcher m = new Map2dMatcher();
        double[] buf = new double[4];
        int runA = 0, runB = 0;
        // NAMED=1: 순정에 도로 이름을 물었을 때(헷갈릴 때 5초에 한 번, 6초만 믿음) — 이름 답은 GPS 오차 없는 맞춤으로 흉내
        boolean named = System.getenv("NAMED") != null;
        Map2dMatcher truth = new Map2dMatcher();
        double[] tbuf = new double[4];
        String name = null;
        int nameAt = -99, sec = 0;
        StringBuilder log = DUMP == null ? null : new StringBuilder();
        int farRun = 0;
        List<int[]> state = new ArrayList<int[]>();
        for (double s = 0; s < fine.size() * 2 - 5; s += v) {
            bx = rho * bx + rnd.nextGaussian() * sd;
            by = rho * by + rnd.nextGaussian() * sd;
            int fi = Math.min(fine.size() - 1, (int) (s / 2));
            double[] tp = fine.get(fi), tn = fine.get(Math.min(fine.size() - 1, fi + 3)), tb = fine.get(Math.max(0, fi - 3));
            float h = (float) (Map2dRoute.bearing(tb[0], tb[1], tn[0], tn[1]) + rnd.nextGaussian() * 4);
            double rx = tp[0] + (bx + rnd.nextGaussian() * 1.5) / mpu, ry = tp[1] + (by + rnd.nextGaussian() * 1.5) / mpu;
            long t0 = System.nanoTime();
            prevC = Map2dRoute.snap(g, rx, ry, h, true, mpu, prevC, -1, buf);
            runA = count(a, System.nanoTime() - t0, fine, fi, rx, ry, prevC, buf, prevC < 0 ? 0 : weight(buf[3], 12, Map2dRoute.SNAP_M), mpu, wrongM, runA);
            double oldX = buf[0], oldY = buf[1];
            t0 = System.nanoTime();
            int c = m.update(g, rx, ry, h, true, (int) (v * 3.6), mpu, -1, sec - nameAt <= 6 ? name : null, buf);
            long dt = System.nanoTime() - t0;
            if (named) {
                int tc = truth.update(g, tp[0], tp[1], Map2dRoute.bearing(tb[0], tb[1], tn[0], tn[1]), true, (int) (v * 3.6), mpu, -1, null, tbuf);
                if (tc >= 0 && m.unsure() && sec - nameAt >= 5) {
                    name = g.NMN[tc];
                    nameAt = sec;
                }
            }
            sec++;
            // 방금(4초 안) 45도 넘게 꺾었나: 진짜 회전을 늦게 따라가지 않는지
            int back = Math.max(0, fi - (int) (v * 4 / 2));
            double[] q0 = fine.get(Math.max(0, back - 4)), q1 = fine.get(back);
            boolean turn = back > 4 && Math.abs(Map2dRoute.angleDiff(Map2dRoute.bearing(q0[0], q0[1], q1[0], q1[1]), Map2dRoute.bearing(tb[0], tb[1], tn[0], tn[1]))) > 45;
            if (turn) { a.turned++; b.turned++; if (runA > 0) a.late++; }
            boolean sure = m.steps() >= 4 && c >= 0 && g.CLS[c] < 6;
            runB = count(b, dt, fine, fi, rx, ry, c, buf, c < 0 ? 0 : weight(buf[3], sure ? 25 : 12, sure ? Map2dMatcher.RANGE_M : Map2dRoute.SNAP_M), mpu, wrongM, runB);
            if (turn && runB > 0) {
                b.late++;
                if (System.getenv("LATE") != null && wrongM > 6) System.out.printf(Locale.ROOT, "LATE %.4f %.4f 붙은길=%d/%s/%d 거리=%.0f 방향차=%.0f 이어짐=%d%n", Map2dData.latOf(tp[1]), tp[0] / Map2dData.WORLD * 360 - 180, c, g.NMN[c], g.CLS[c], buf[3], Map2dRoute.angleDiff((float) buf[2], h), m.steps());
            }
            if (log != null) {
                log.append(String.format(Locale.ROOT, "%.6f %.6f %d %.6f %.6f%n", Map2dData.latOf(ry), rx / Map2dData.WORLD * 360 - 180,
                    Math.round(((h % 360) + 360) % 360) % 360, Map2dData.latOf(tp[1]), tp[0] / Map2dData.WORLD * 360 - 180));
                boolean far = prevC >= 0 && g.CLS[prevC] >= 5 && SnapLocal.dist(fine, fi, oldX, oldY) * mpu >= 13;
                farRun = far && runA > 0 ? farRun + 1 : 0;
                state.add(new int[] {farRun, runB});
            }
        }
        if (log == null || wrongM > 6 || v > 11) return;
        int n = state.size();
        for (int e = 0; e < n; e++) {
            int run = state.get(e)[0];
            if (run <= bestRun || e < run + 8 || e + 6 >= n) continue;
            boolean clean = true;
            for (int k = e - run - 7; k <= e + 5; k++) if (state.get(k)[1] > 0) clean = false;
            if (!clean) continue;
            bestRun = run;
            String[] l = log.toString().split("\\R");
            StringBuilder o = new StringBuilder("# 속도 " + Math.round(v * 3.6) + "km/h, 예전 방식이 틀린 구간 " + 8 + "~" + (7 + run) + "번째 초 (위도 경도 방향 진짜위도 진짜경도)\n");
            for (int k = e - run - 7; k <= e + 5; k++) o.append(l[k]).append('\n');
            best = o.toString();
        }
    }

    static final String DUMP = System.getenv("DUMP");
    static int bestRun = 0;
    static String best = "";

    static double weight(double d, double full, double max) {
        return d <= full ? 1 : Math.max(0, (max - d) / (max - full));
    }

    static int count(Score s, long nanos, List<double[]> fine, int fi, double rx, double ry, int c, double[] buf, double w, double mpu, double wrongM, int run) {
        s.nanos += nanos;
        if (nanos > s.max && s.fixes > 3000) s.max = nanos;
        s.fixes++;
        double dx = rx + (c >= 0 ? (buf[0] - rx) * w : 0), dy = ry + (c >= 0 ? (buf[1] - ry) * w : 0);
        double cross = SnapLocal.dist(fine, fi, dx, dy) * mpu;
        s.cross += cross;
        if (w <= 0) return 0;
        s.on++;
        if (cross <= wrongM) return 0;
        s.wrong++;
        if (run == 0) s.enter++;
        if (run == 3) s.long3++;
        return run + 1;
    }

    static void set() {
        String set = System.getenv("SET");
        if (set == null) return;
        for (String kv : set.split(",")) {
            String[] p = kv.split("=");
            try {
                java.lang.reflect.Field f = Map2dMatcher.class.getDeclaredField(p[0].trim());
                f.setAccessible(true);
                f.setDouble(null, Double.parseDouble(p[1]));
            } catch (Exception e) { System.out.println("설정 무시 " + kv + ": " + e); }
        }
    }

    static final class SnapLocal {
        static double dist(List<double[]> fine, int fi, double x, double y) {
            return dist(fine, Math.max(0, fi - 40), Math.min(fine.size(), fi + 40), x, y);
        }
        static double dist(List<double[]> fine, int from, int to, double x, double y) {
            double best = Double.MAX_VALUE;
            for (int i = from; i < to; i++) {
                double[] p = fine.get(i);
                double d = (p[0] - x) * (p[0] - x) + (p[1] - y) * (p[1] - y);
                if (d < best) best = d;
            }
            return Math.sqrt(best);
        }
    }
}
