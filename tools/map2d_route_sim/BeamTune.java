package io.github.k8home;

import java.io.File;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/**
 * 1.0.156: 안내선 설정값 비교. 가상 경로를 세 가지로 잰다.
 *  마당 = 지도에 없는 주차장·골목 안에서 방향도 모른 채 출발.
 *  보통 = 거리 ±10 m·이름 30% 빠짐, 거침 = 거리 ±20 m·진입 방위 ±10°·이름 60% 빠짐, 늦음 = 첫 회전을 5~30 m 지났는데 순정 안내가 그대로.
 * 쓰는 법: SET="BEAM=2,BEAM_W=8" python tools/map2d_route_sim/run.py --probe tools/map2d_route_sim/BeamTune.java --pack <지도> 횟수 seed [route-miss.log ...]
 */
public final class BeamTune {
    static void set(String spec) throws Exception {
        if (spec == null || spec.isEmpty()) return;
        for (String kv : spec.split(",")) {
            String[] p = kv.split("=");
            Field f = Map2dRoute.class.getDeclaredField(p[0].trim());
            f.setAccessible(true);
            if (f.getType() == int.class) f.setInt(null, Integer.parseInt(p[1]));
            else if (f.getType() == long.class) f.setLong(null, Long.parseLong(p[1]));
            else if (f.getType() == double.class) f.setDouble(null, Double.parseDouble(p[1]));
            else if (f.getType() == float.class) f.setFloat(null, Float.parseFloat(p[1]));
            else f.setBoolean(null, Boolean.parseBoolean(p[1]));
        }
    }

    public static void main(String[] args) throws Exception {
        String spec = System.getenv("SET");
        set(spec);
        Map2dData data = Map2dData.open(new File(args[0]));
        int trials = Integer.parseInt(args[1]);
        long seed = Long.parseLong(args[2]);
        String[][] places = {
            {"37.5665", "126.9780"}, {"37.4979", "127.0276"}, {"37.3595", "127.1052"},
            {"36.0190", "129.3435"}, {"35.1577", "129.0596"}, {"36.3510", "127.3850"},
        };
        double[][] sum = new double[4][4];
        int[] cnt = new int[4];
        long ns = 0, calls = 0, worst = 0;
        for (String[] place : places) {
            double lat = Double.parseDouble(place[0]), lon = Double.parseDouble(place[1]);
            int cx = (int) (Map2dData.unitX(lon) / RouteSim.TILE), cy = (int) (Map2dData.unitY(lat) / RouteSim.TILE);
            Map2dRoute.Graph g = graph(data, cx, cy), all = g;
            double mpu = Map2dData.metersPerUnit(lat);
            Random rnd = new Random(seed ^ place[0].hashCode());
            int n = 0, guard = 0;
            while (n < trials && guard++ < trials * 50) {
                RouteSim.Walk w = RouteSim.walk(all, rnd, mpu, cx, cy);
                if (w == null || w.turns.size() < 2) continue;
                n++;
                for (int mode = 0; mode < 4; mode++) {
                    double off = 0;
                    if (mode == 2) off = w.turnAt.get(0) + 5 + rnd.nextDouble() * 25;
                    if (mode == 3) off = w.turnAt.get(0) + 0.5;
                    if (off > w.turnAt.get(1) - 5) continue;
                    RouteSim.Walk z = off > 0 ? cut(w, off / mpu, mpu) : w;
                    double sx = z.pts.get(0)[0] + rnd.nextGaussian() * 6 / mpu, sy = z.pts.get(0)[1] + rnd.nextGaussian() * 6 / mpu;
                    float h = (float) (RouteSim.bearingAt(z, 0) + rnd.nextGaussian() * 6);
                    if (mode == 3) {   // 첫 회전 자리에서 10~30 m 떨어진 지도 밖, 방향은 아무렇게나
                        double q = rnd.nextDouble() * Math.PI * 2, d = (10 + rnd.nextDouble() * 20) / mpu;
                        sx = z.pts.get(0)[0] + Math.sin(q) * d;
                        sy = z.pts.get(0)[1] + Math.cos(q) * d;
                        h = rnd.nextFloat() * 360;
                    }
                    double sd = mode == 1 ? 20 : 10, asd = mode == 1 ? 10 : 0, drop = mode == 1 ? 0.6 : 0.3;
                    Map2dRoute.Turn[] list = new Map2dRoute.Turn[Math.min(5, w.turns.size())];
                    double prev = 0;
                    for (int i = 0; i < list.length; i++) {
                        Map2dRoute.Turn t = w.turns.get(i);
                        double at = w.turnAt.get(i);
                        int m = (int) Math.max(0, Math.round(at - prev + rnd.nextGaussian() * sd));
                        if (mode == 2 && i == 0) m = 0;
                        if (mode == 3 && i == 0) m = 3 + rnd.nextInt(20);
                        prev = at;
                        int in = (int) (((t.inAngle + Math.round(rnd.nextGaussian() * asd)) % 360 + 360) % 360);
                        list[i] = new Map2dRoute.Turn(t.kind, m, rnd.nextDouble() < drop ? "" : t.name, in);
                    }
                    if (APP) g = appGraph(data, sx, sy, mpu, h, list);
                    long t0 = System.nanoTime();
                    Map2dRoute.Result r = Map2dRoute.trace(g, sx, sy, h, mpu, list, APP ? 1000 : 1500, -1, -1);
                    long dt = System.nanoTime() - t0;
                    if (n > 20) { ns += dt; calls++; if (dt > worst) worst = dt; }
                    double[] s = RouteSim.score(z, r == null ? null : r.pts, sx, sy, mpu, Math.min(1200, z.length));
                    for (int k = 0; k < 4; k++) sum[mode][k] += s[k];
                    cnt[mode]++;
                }
            }
        }
        StringBuilder o = new StringBuilder(String.format("%-34s", spec == null ? "(기본)" : spec));
        String[] nm = {"보통", "거침", "늦음", "마당"};
        for (int m = 0; m < 4; m++) o.append(String.format(Locale.ROOT, "| %s 맞음 %4.1f 틀림 %4.1fm(%4.1f%%) ", nm[m], 100 * sum[m][0] / cnt[m], sum[m][1] / cnt[m], 100 * sum[m][2] / cnt[m]));
        o.append(String.format(Locale.ROOT, "| %.0fus", ns / 1000.0 / Math.max(1, calls)));
        for (int a = 3; a < args.length; a++) o.append(" | 실차 ").append(miss(data, args[a]));
        System.out.println(o);
        data.close();
    }

    /** APP=1: 앱처럼 화면 근처 칸 + 진행 쪽 칸만 읽은 그래프(Map2dView 의 작업 스레드와 같은 순서). APP=0 넓게 5x5. */
    static final boolean APP = System.getenv("APP") != null, GROW = !"0".equals(System.getenv("GROW"));

    static Map2dRoute.Graph appGraph(Map2dData data, double x, double y, double mpu, float h, Map2dRoute.Turn[] list) throws Exception {
        List<Map2dData.Tile> tiles = new ArrayList<Map2dData.Tile>();
        double reach = 520 / mpu / 2;   // 50 m 축척 큰 그림(약 520 m)
        for (int tx = (int) ((x - reach) / RouteSim.TILE); tx <= (int) ((x + reach) / RouteSim.TILE); tx++)
            for (int ty = (int) ((y - reach) / RouteSim.TILE); ty <= (int) ((y + reach) / RouteSim.TILE); ty++) tiles.add(data.load(tx, ty));
        int visible = tiles.size();
        Map2dRoute.extendTiles(data, tiles, null, x, y, mpu, h, 2f, list);
        Map2dRoute.Graph g = Map2dRoute.build(tiles);
        return GROW ? Map2dRoute.grow(data, tiles, g, x, y, mpu, h, 2f, list, visible + 12) : g;
    }

    static Map2dRoute.Graph graph(Map2dData data, int cx, int cy) throws Exception {
        List<Map2dData.Tile> tiles = new ArrayList<Map2dData.Tile>();
        for (int x = cx - 2; x <= cx + 2; x++) for (int y = cy - 2; y <= cy + 2; y++) tiles.add(data.load(x, y));
        return Map2dRoute.build(tiles);
    }

    /** 앞 off(단위) 만큼 이미 달린 경로. */
    static RouteSim.Walk cut(RouteSim.Walk w, double off, double mpu) {
        RouteSim.Walk z = new RouteSim.Walk();
        double walked = 0;
        for (int i = 0; i + 1 < w.pts.size(); i++) {
            double[] a = w.pts.get(i), b = w.pts.get(i + 1);
            double len = Math.hypot(b[0] - a[0], b[1] - a[1]);
            if (walked + len > off) {
                if (z.pts.isEmpty()) {
                    double f = Math.max(0, (off - walked) / len);
                    z.pts.add(new double[] {a[0] + (b[0] - a[0]) * f, a[1] + (b[1] - a[1]) * f});
                }
                z.pts.add(b);
            }
            walked += len;
        }
        z.length = w.length - off * mpu;
        return z;
    }

    static String miss(Map2dData data, String file) throws Exception {
        int n = 0, full = 0, turns = 0, got = 0;
        for (String line : Files.readAllLines(new File(file).toPath(), StandardCharsets.UTF_8)) {
            String[] f = line.split("\t", -1);
            if (f.length < 7) continue;
            String[] ll = f[2].split(",");
            double lat = Double.parseDouble(ll[0]), lon = Double.parseDouble(ll[1]);
            List<Map2dRoute.Turn> list = new ArrayList<Map2dRoute.Turn>();
            for (String t : f[6].split("\\|")) {
                String[] p = t.split(":", 5);
                if (p.length == 5) list.add(new Map2dRoute.Turn(Integer.parseInt(p[0]), Integer.parseInt(p[1]), p[4], Integer.parseInt(p[2]), Integer.parseInt(p[3])));
            }
            if (list.isEmpty()) continue;
            Map2dRoute.Turn[] all = list.toArray(new Map2dRoute.Turn[0]);
            Map2dRoute.Graph g = APP ? appGraph(data, Map2dData.unitX(lon), Map2dData.unitY(lat), Map2dData.metersPerUnit(lat), Float.parseFloat(f[3]), all)
                : graph(data, (int) (Map2dData.unitX(lon) / RouteSim.TILE), (int) (Map2dData.unitY(lat) / RouteSim.TILE));
            Map2dRoute.Result r = Map2dRoute.trace(g, Map2dData.unitX(lon), Map2dData.unitY(lat), Float.parseFloat(f[3]), Map2dData.metersPerUnit(lat),
                list.toArray(new Map2dRoute.Turn[0]), 1000, -1, -1, Integer.parseInt(f[5]));
            n++;
            if (r != null && !"no-match".equals(r.stopWhy) && !"ambig".equals(r.stopWhy) && !"stuck".equals(r.stopWhy)) full++;
        }
        return full + "/" + n;
    }
}
