package io.github.k8home;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/**
 * 1.0.118: 도로 자석(Map2dRoute.snap) PC 시험. RouteSim 과 같은 가상 경로를 1초마다 GPS 로 흉내 내 달리며
 * Map2dView.snapTarget 과 같은 방식(12 m 안 완전, 28 m 까지 점점 약하게)으로 표시 위치를 만든다.
 *  - 맞는 도로: 붙었을 때 표시 위치가 실제 경로(앞뒤 80 m)에서 3 m 안
 *  - 틀린 도로: 붙었는데 6 m 넘게 떨어짐(평행 도로·측도·반대 차로 등) — 0 이어야 좋다
 *  - 위치 오차: 표시 위치와 실제 위치 거리(GPS 원래 값과 비교)
 * GPS 흉내: 천천히 변하는 쏠림(표준편차 BIAS m, 약 10초 상관) + 잔떨림 1.5 m, 방향 ±4°.
 * 쓰는 법: python tools/map2d_route_sim/run.py --probe tools/map2d_route_sim/SnapSim.java --pack <지도> [경로수 seed 쏠림m]
 *          (환경 변수 SET="이름=값,..." 로 Map2dRoute static 설정 바꿔 비교)
 */
public final class SnapSim {
    static final double SNAP_FULL_M = 12;

    public static void main(String[] args) throws Exception {
        Map2dData data = Map2dData.open(new File(args[0]));
        int trials = args.length > 1 ? Integer.parseInt(args[1]) : 60;
        long seed = args.length > 2 ? Long.parseLong(args[2]) : 7;
        double bias = args.length > 3 ? Double.parseDouble(args[3]) : 5;
        applySet();
        String[][] places = {
            {"서울 시청", "37.5665", "126.9780"}, {"강남역", "37.4979", "127.0276"}, {"분당 정자", "37.3595", "127.1052"},
            {"포항 시내", "36.0190", "129.3435"}, {"부산 서면", "35.1577", "129.0596"}, {"대전 둔산", "36.3510", "127.3850"},
        };
        long fixes = 0, snappedN = 0, right = 0, wrong = 0, wrongEnter = 0;
        double rawErr = 0, dispErr = 0, dispCross = 0, rawCross = 0;
        long nanos = 0;
        for (String[] place : places) {
            double lat = Double.parseDouble(place[1]), lon = Double.parseDouble(place[2]);
            List<Map2dData.Tile> tiles = new ArrayList<Map2dData.Tile>();
            int cx = (int) (Map2dData.unitX(lon) / RouteSim.TILE), cy = (int) (Map2dData.unitY(lat) / RouteSim.TILE);
            for (int x = cx - 2; x <= cx + 2; x++) for (int y = cy - 2; y <= cy + 2; y++) tiles.add(data.load(x, y));
            Map2dRoute.Graph g = Map2dRoute.build(tiles);
            double mpu = Map2dData.metersPerUnit(lat);
            Random rnd = new Random(seed ^ place[0].hashCode() ^ 0x5A5A);
            int n = 0, guard = 0;
            double[] buf = new double[4];
            while (n < trials && guard++ < trials * 50) {
                RouteSim.Walk w = RouteSim.walk(g, rnd, mpu, cx, cy);
                if (w == null || w.length < 400) continue;
                n++;
                List<double[]> fine = RouteSim.sample(w.pts, 2 / mpu, 1e18);
                double v = 8 + rnd.nextDouble() * 12;   // 29~72 km/h
                double bx = 0, by = 0;
                double rho = 0.9, sd = bias * Math.sqrt(1 - rho * rho);
                bx = rnd.nextGaussian() * bias;
                by = rnd.nextGaussian() * bias;
                int prevC = -1;
                double prevSx = Double.NaN, prevSy = Double.NaN, prevRx = 0, prevRy = 0;
                boolean wasWrong = false;
                for (double s = 0; s < w.length - 5; s += v) {
                    bx = rho * bx + rnd.nextGaussian() * sd;
                    by = rho * by + rnd.nextGaussian() * sd;
                    int fi = Math.min(fine.size() - 1, (int) (s / 2));
                    double[] tp = fine.get(fi);
                    double[] tn = fine.get(Math.min(fine.size() - 1, fi + 3));
                    double[] tb = fine.get(Math.max(0, fi - 3));
                    float th = Map2dRoute.bearing(tb[0], tb[1], tn[0], tn[1]);
                    double rx = tp[0] + (bx + rnd.nextGaussian() * 1.5) / mpu, ry = tp[1] + (by + rnd.nextGaussian() * 1.5) / mpu;
                    float h = (float) (th + rnd.nextGaussian() * 4);
                    long t0 = System.nanoTime();
                    // 예상 위치 = 직전 자석 자리 + 이번 GPS 이동량(쏠림은 1초 사이 거의 같아 이동량은 정확)
                    double px = prevSx == prevSx ? prevSx + (rx - prevRx) : Double.NaN, py = prevSx == prevSx ? prevSy + (ry - prevRy) : Double.NaN;
                    int c = PRED == null ? Map2dRoute.snap(g, rx, ry, h, true, mpu, prevC, -1, buf)
                        : (Integer) PRED.invoke(null, g, rx, ry, h, true, mpu, prevC, -1, px, py, buf);
                    nanos += System.nanoTime() - t0;
                    prevRx = rx;
                    prevRy = ry;
                    if (c >= 0) { prevSx = buf[0]; prevSy = buf[1]; } else prevSx = prevSy = Double.NaN;
                    prevC = c;
                    double wgt = 0;
                    if (c >= 0) wgt = buf[3] <= SNAP_FULL_M ? 1 : Math.max(0, (Map2dRoute.SNAP_M - buf[3]) / (Map2dRoute.SNAP_M - SNAP_FULL_M));
                    double dx = rx + (c >= 0 ? (buf[0] - rx) * wgt : 0), dy = ry + (c >= 0 ? (buf[1] - ry) * wgt : 0);
                    fixes++;
                    rawErr += Math.hypot(rx - tp[0], ry - tp[1]) * mpu;
                    dispErr += Math.hypot(dx - tp[0], dy - tp[1]) * mpu;
                    double cross = localDist(fine, fi, dx, dy) * mpu;
                    dispCross += cross;
                    rawCross += localDist(fine, fi, rx, ry) * mpu;
                    boolean isWrong = false;
                    if (wgt > 0) {
                        snappedN++;
                        if (cross <= 3) right++;
                        else if (cross > 6) {
                            wrong++;
                            isWrong = true;
                            double nearTurn = 1e9;
                            for (double ta : w.turnAt) nearTurn = Math.min(nearTurn, Math.abs(ta - s));
                            boolean rawCloser = localDist(fine, fi, rx, ry) * mpu > Math.hypot(buf[0] - rx, buf[1] - ry) * mpu;
                            String k = (nearTurn <= 30 ? "회전 30m 안" : "직선·완만") + (rawCloser ? " / GPS가 틀린 도로에 더 가까움" : " / 맞는 도로가 더 가까운데 틀림");
                            Integer old = WHY.get(k);
                            WHY.put(k, old == null ? 1 : old + 1);
                        }
                    }
                    if (isWrong && !wasWrong) wrongEnter++;
                    wasWrong = isWrong;
                }
            }
        }
        System.out.printf(Locale.ROOT, "자석 %d번(쏠림 %.0fm): 붙음 %.1f%% | 맞는 도로 %.1f%% 틀린 도로 %.2f%% (튐 %d번) | 도로에서 벗어난 거리 GPS %.1fm → 표시 %.1fm | 위치 오차 GPS %.1fm → 표시 %.1fm | snap 평균 %.3f ms%n",
            fixes, bias, 100.0 * snappedN / fixes, 100.0 * right / fixes, 100.0 * wrong / fixes, wrongEnter,
            rawCross / fixes, dispCross / fixes, rawErr / fixes, dispErr / fixes, nanos / 1e6 / fixes);
        if (System.getenv("WHY") != null) System.out.println("틀린 도로 원인: " + WHY);
        data.close();
    }

    /** 실제 경로 2 m 점들 중 fi 앞뒤 80 m 안에서 가장 가까운 거리(단위). */
    static double localDist(List<double[]> fine, int fi, double x, double y) {
        double best = Double.MAX_VALUE;
        for (int i = Math.max(0, fi - 40); i < Math.min(fine.size(), fi + 40); i++) {
            double[] p = fine.get(i);
            double d = (p[0] - x) * (p[0] - x) + (p[1] - y) * (p[1] - y);
            if (d < best) best = d;
        }
        return Math.sqrt(best);
    }

    static final java.util.TreeMap<String, Integer> WHY = new java.util.TreeMap<String, Integer>();
    static java.lang.reflect.Method PRED;
    static {
        try {
            PRED = Map2dRoute.class.getDeclaredMethod("snap", Map2dRoute.Graph.class, double.class, double.class, float.class, boolean.class,
                double.class, int.class, int.class, double.class, double.class, double[].class);
            PRED.setAccessible(true);
        } catch (Exception e) { PRED = null; }
    }

    static void applySet() {
        String set = System.getenv("SET");
        if (set == null) return;
        for (String kv : set.split(",")) {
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
            } catch (Exception e) { System.out.println("설정 무시 " + kv + ": " + e); }
        }
    }
}
