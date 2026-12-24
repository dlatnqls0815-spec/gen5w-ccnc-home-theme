package io.github.k8home;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipInputStream;

/**
 * 1.0.156: 차에서 남긴 주행 기록(DriveLog, K8-ccNC-log-drive-*.zip)을 자동 채점한다. 정답 = 그 뒤에 실제로 지나간 자리.
 *  그때 = 차 화면에 그려졌던 선, 지금 = 같은 순간을 지금 코드(Map2dRoute.trace)로 다시 그린 선.
 *  샘 = 차 앞 150 m 안에서 실제로 간 길과 15 m 넘게 떨어져 20 m 이상 그린 초. 경로를 벗어나 달린 때도 섞이니 전후 비교로 본다.
 * 쓰는 법: python tools/map2d_route_sim/run.py --probe tools/map2d_route_sim/DriveScore.java --pack <지도> <기록 zip/txt> [-v]
 * 기록에는 위치가 그대로 있다: private/ 에만 두고 커밋·외부 전송하지 않는다.
 */
public final class DriveScore {
    static final class P { long t; double x, y, nx, ny; float h; int kmh, road, firstM; Map2dRoute.Turn[] list; float[] line; double lx, ly; String why; }

    public static void main(String[] args) throws Exception {
        BeamTune.set(System.getenv("SET"));
        Map2dData data = Map2dData.open(new File(args[0]));
        boolean verbose = args.length > 2 && "-v".equals(args[2]);
        List<List<P>> drives = read(args[1]);
        int[] then = new int[3], now = new int[3];
        int moments = 0;
        for (List<P> d : drives) {
            Map2dRoute.Graph g = null;
            int gx = 0, gy = 0, lastStart = -1, lastTurn = -1;
            Map2dRoute.Result kept = null;
            Map2dRoute.Turn[] keptList = null;
            double kx = 0, ky = 0;
            for (int i = 0; i < d.size(); i++) {
                P p = d.get(i);
                if (p.list == null) { kept = null; continue; }
                double mpu = Map2dData.metersPerUnit(Map2dData.latOf(p.y));
                List<double[]> truth = new ArrayList<double[]>();
                double len = 0;
                for (int j = Math.max(0, i - 3); j < d.size() && len < 800; j++) {
                    P q = d.get(j);
                    if (j > i) {
                        double s = Math.hypot(q.nx - d.get(j - 1).nx, q.ny - d.get(j - 1).ny) * mpu;
                        if (s > 200 || q.t - d.get(j - 1).t > 100) break;   // 기록이 끊긴 곳
                        len += s;
                    }
                    truth.add(new double[] {q.nx, q.ny});
                }
                if (len < 170) continue;
                int cx = (int) (p.x / RouteSim.TILE), cy = (int) (p.y / RouteSim.TILE);
                if (g == null || cx != gx || cy != gy) { g = BeamTune.graph(data, cx, cy); gx = cx; gy = cy; }
                boolean hold = Map2dRoute.holdAtTurn(kept, kx, ky, keptList, p.list, p.nx, p.ny, p.h, mpu);
                if (!hold) {
                    kept = Map2dRoute.trace(g, p.nx, p.ny, p.h, mpu, p.list, 1000, lastStart, lastTurn, p.firstM, p.road);
                    keptList = p.list;
                    kx = p.nx;
                    ky = p.ny;
                    lastStart = kept == null ? -1 : kept.startRoadId;
                    lastTurn = kept == null ? -1 : kept.firstTurnRoadId;
                }
                moments++;
                int a = judge(p.line, p.lx, p.ly, p, truth, mpu), b = judge(kept == null ? null : kept.pts, kx, ky, p, truth, mpu);
                then[a]++;
                now[b]++;
                if (verbose && (a == 1 || b == 1)) System.out.println(String.format(Locale.ROOT, "  %7.1f초 %3dkm/h 첫회전 %dm %.5f,%.5f 그때 %s(%s) 지금 %s(%s)", p.t / 10.0, p.kmh, p.firstM,
                    Map2dData.latOf(p.y), p.x / Map2dData.WORLD * 360 - 180, NAME[a], p.why, NAME[b], kept == null ? "none" : kept.stop));
            }
        }
        System.out.println(String.format(Locale.ROOT, "주행 %d번, 채점한 순간 %d초", drives.size(), moments));
        if (moments > 0) for (int k = 0; k < 2; k++) {
            int[] v = k == 0 ? then : now;
            System.out.println(String.format(Locale.ROOT, " %s: 맞음 %.1f%% | 옆길로 샘 %.1f%% | 선 없음 %.1f%%", k == 0 ? "그때 화면" : "지금 코드", 100.0 * v[0] / moments, 100.0 * v[1] / moments, 100.0 * v[2] / moments));
        }
        data.close();
    }

    static final String[] NAME = {"맞음", "샘", "없음"};

    static int judge(float[] pts, double ox, double oy, P p, List<double[]> truth, double mpu) {
        if (pts == null || pts.length < 4) return 2;
        int n = pts.length / 2, near = 0;
        double best = Double.MAX_VALUE;
        for (int i = 0; i < n; i++) {
            double d = Math.hypot(pts[i * 2] + ox - p.nx, pts[i * 2 + 1] + oy - p.ny);
            if (d < best) { best = d; near = i; }
        }
        List<double[]> ahead = new ArrayList<double[]>();
        if (near + 1 < n) {   // 차 자리에서부터(가까운 점이 뒤에 있을 수 있다)
            double ax = pts[near * 2] + ox, ay = pts[near * 2 + 1] + oy, dx = pts[near * 2 + 2] + ox - ax, dy = pts[near * 2 + 3] + oy - ay;
            double t = Math.max(0, Math.min(1, ((p.nx - ax) * dx + (p.ny - ay) * dy) / (dx * dx + dy * dy + 1e-9)));
            ahead.add(new double[] {ax + t * dx, ay + t * dy});
            near++;
        }
        for (int i = near; i < n; i++) ahead.add(new double[] {pts[i * 2] + ox, pts[i * 2 + 1] + oy});
        int bad = 0;
        for (double[] q : RouteSim.sample(ahead, 5 / mpu, 150 / mpu)) if (RouteSim.distToLine(q, truth) * mpu > 15) bad++;
        return bad >= 4 ? 1 : 0;
    }

    static List<List<P>> read(String file) throws Exception {
        InputStream in = new FileInputStream(file);
        if (file.endsWith(".zip")) {
            ZipInputStream z = new ZipInputStream(in);
            z.getNextEntry();
            in = z;
        }
        List<List<P>> out = new ArrayList<List<P>>();
        List<P> cur = null;
        Map2dRoute.Turn[] list = null;
        float[] line = null;
        double lx = 0, ly = 0;
        String why = "";
        BufferedReader r = new BufferedReader(new InputStreamReader(in, "UTF-8"));
        for (String s; (s = r.readLine()) != null; ) {
            try {
                String[] f = s.split(" ");
                if (s.startsWith("S ") || cur == null) { out.add(cur = new ArrayList<P>()); list = null; line = null; }
                if (s.startsWith("P ") && f.length == 10) {
                    P p = new P();
                    p.t = Long.parseLong(f[1]); p.x = Long.parseLong(f[2]); p.y = Long.parseLong(f[3]); p.h = Float.parseFloat(f[4]); p.kmh = Integer.parseInt(f[5]);
                    p.nx = Long.parseLong(f[6]); p.ny = Long.parseLong(f[7]); p.road = Integer.parseInt(f[8]); p.firstM = Integer.parseInt(f[9]);
                    p.list = list; p.line = line; p.lx = lx; p.ly = ly; p.why = why;
                    cur.add(p);
                } else if (s.startsWith("L ")) {
                    String rest = s.substring(s.indexOf(' ', 2) + 1);
                    if ("-".equals(rest)) { list = null; continue; }
                    List<Map2dRoute.Turn> t = new ArrayList<Map2dRoute.Turn>();
                    for (String one : rest.split("\\|")) {
                        String[] q = one.split(":", 5);
                        t.add(new Map2dRoute.Turn(Integer.parseInt(q[0]), Integer.parseInt(q[1]), q[4], Integer.parseInt(q[2]), Integer.parseInt(q[3])));
                    }
                    list = t.toArray(new Map2dRoute.Turn[0]);
                } else if (s.startsWith("R ")) {
                    line = null;
                    why = f.length > 3 ? f[2] + ":" + f[3] : "none";
                    if (f.length < 7) continue;
                    long x = Long.parseLong(f[4]), y = Long.parseLong(f[5]);
                    lx = x * 16.0; ly = y * 16.0;
                    float[] v = new float[(f.length - 5) * 2];
                    long ax = 0, ay = 0;
                    for (int i = 6; i < f.length; i++) {
                        int c = f[i].indexOf(',');
                        ax += Long.parseLong(f[i].substring(0, c)); ay += Long.parseLong(f[i].substring(c + 1));
                        v[(i - 5) * 2] = ax * 16f; v[(i - 5) * 2 + 1] = ay * 16f;
                    }
                    line = v;
                }
            } catch (RuntimeException cut) { /* 시동이 꺼져 잘린 줄 */ }
        }
        r.close();
        return out;
    }
}
