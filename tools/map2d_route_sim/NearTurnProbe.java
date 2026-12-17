package io.github.k8home;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.TreeMap;

/**
 * 1.0.64 진단: 첫 회전에 가까워질수록(남은 m 200 → 0, 그리고 순정이 아직 안 바꾼 지난 회전 -m) 경로선이 사라지는지(trace=null) 잰다.
 * 실차 2026-12-17 포항: 회전 직전·직후 "route none". 쓰는 법: run.py --probe tools/map2d_route_sim/NearTurnProbe.java --pack <지도>
 */
public final class NearTurnProbe {
    static final int[] REMAIN = {200, 120, 80, 60, 45, 35, 25, 15, 8, 3, 0, -5, -15, -30};

    public static void main(String[] args) throws Exception {
        Map2dData data = Map2dData.open(new File(args[0]));
        int trials = args.length > 1 ? Integer.parseInt(args[1]) : 120;
        String[][] places = {{"포항 시내", "36.0190", "129.3435"}, {"서울 시청", "37.5665", "126.9780"}, {"강남역", "37.4979", "127.0276"}};
        int[] none = new int[REMAIN.length], tot = new int[REMAIN.length];
        TreeMap<String, Integer>[] why = new TreeMap[REMAIN.length];
        for (int i = 0; i < why.length; i++) why[i] = new TreeMap<String, Integer>();
        for (String[] place : places) {
            double lat = Double.parseDouble(place[1]), lon = Double.parseDouble(place[2]);
            List<Map2dData.Tile> tiles = new ArrayList<Map2dData.Tile>();
            int cx = (int) (Map2dData.unitX(lon) / RouteSim.TILE), cy = (int) (Map2dData.unitY(lat) / RouteSim.TILE);
            for (int x = cx - 2; x <= cx + 2; x++) for (int y = cy - 2; y <= cy + 2; y++) tiles.add(data.load(x, y));
            Map2dRoute.Graph g = Map2dRoute.build(tiles);
            double mpu = Map2dData.metersPerUnit(lat);
            Random rnd = new Random(11 ^ place[0].hashCode());
            int n = 0, guard = 0;
            while (n < trials && guard++ < trials * 50) {
                RouteSim.Walk w = RouteSim.walk(g, rnd, mpu, cx, cy);
                if (w == null || w.turns.size() < 2 || w.turnAt.get(0) < 230) continue;
                double t0 = w.turnAt.get(0);
                for (int ri = 0; ri < REMAIN.length; ri++) {
                    double d = t0 - REMAIN[ri];
                    double[] ph = at(w, d, mpu);
                    double sx = ph[0] + rnd.nextGaussian() * 4 / mpu, sy = ph[1] + rnd.nextGaussian() * 4 / mpu;
                    float h = (float) (ph[2] + rnd.nextGaussian() * 4);
                    Map2dRoute.Turn[] list;
                    if (REMAIN[ri] >= 0) {
                        list = new Map2dRoute.Turn[Math.min(5, w.turns.size())];
                        double prev = 0;
                        for (int i = 0; i < list.length; i++) {
                            Map2dRoute.Turn t = w.turns.get(i);
                            double a = w.turnAt.get(i);
                            int m = i == 0 ? REMAIN[ri] : (int) Math.round(a - prev);
                            prev = a;
                            list[i] = new Map2dRoute.Turn(t.kind, Math.max(0, m), t.name, t.inAngle);
                        }
                    } else {   // 회전 지난 뒤 순정 목록이 아직 옛것(첫 m=0)
                        Map2dRoute.Turn t = w.turns.get(0);
                        list = new Map2dRoute.Turn[] {new Map2dRoute.Turn(t.kind, 0, t.name, -1)};
                    }
                    Map2dRoute.Result r = Map2dRoute.trace(g, sx, sy, h, mpu, list, 1000, -1, -1, -1);
                    tot[ri]++;
                    String k = r == null ? "none" : r.stopWhy;
                    if (r == null) none[ri]++;
                    why[ri].put(k, why[ri].getOrDefault(k, 0) + 1);
                }
                n++;
            }
        }
        for (int ri = 0; ri < REMAIN.length; ri++) {
            System.out.printf(Locale.ROOT, "남은 %4dm: 경로선 없음 %5.1f%%  %s%n", REMAIN[ri], 100.0 * none[ri] / tot[ri], why[ri]);
        }
        data.close();
    }

    /** 걸음 위 d m 지점(단위 좌표)과 진행 방위. */
    static double[] at(RouteSim.Walk w, double d, double mpu) {
        double acc = 0;
        for (int i = 0; i + 1 < w.pts.size(); i++) {
            double[] a = w.pts.get(i), b = w.pts.get(i + 1);
            double len = Math.hypot(b[0] - a[0], b[1] - a[1]) * mpu;
            if (acc + len >= d || i + 2 == w.pts.size()) {
                double f = len <= 0 ? 0 : Math.max(0, Math.min(1, (d - acc) / len));
                double hd = Math.toDegrees(Math.atan2(b[0] - a[0], -(b[1] - a[1])));
                return new double[] {a[0] + (b[0] - a[0]) * f, a[1] + (b[1] - a[1]) * f, (hd + 360) % 360};
            }
            acc += len;
        }
        double[] p = w.pts.get(0);
        return new double[] {p[0], p[1], 0};
    }
}
