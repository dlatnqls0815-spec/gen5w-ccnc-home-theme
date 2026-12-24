package io.github.k8home;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/**
 * 1.0.154: 안내선이 옆 골목으로 붙는지(차 표시 말고 선). 가상 경로를 달리며 1초마다 GPS 오차를 섞고, 앱과 같은 순서로
 * ① 목적지 안내선(Map2dDestRoute: 어긋나면 다시 계산) ② 가까운 회전 안내선(Map2dRoute.trace) 을 구해
 * 화면에서 차 바로 앞 150 m 의 선이 진짜 갈 길에서 15 m 넘게 벗어나 20 m 이상 그려진 초를 센다.
 *  예전 = GPS 원래 자리에서 시작(1.0.152), 새 방식 = 맞춘 도로 위 자리에서 시작.
 * 쓰는 법: python tools/map2d_route_sim/run.py --probe tools/map2d_route_sim/LineSim.java --pack <지도> 경로수 seed 쏠림m [곳 번호]
 */
public final class LineSim {
    static final class Score {
        int sec, wrong, enter, none, recompute, far;
        long ms;
        String line(String n) {
            return String.format(Locale.ROOT, "  %-10s 옆길로 샌 시간 %5.2f%% (%4d번) | 선 없음 %4.1f%% | 앞 600m 틀림 %5.2f%% | 다시 계산 %d번 평균 %.1fms",
                n, 100.0 * wrong / Math.max(1, sec), enter, 100.0 * none / Math.max(1, sec), 100.0 * far / Math.max(1, sec), recompute, ms / (double) Math.max(1, recompute));
        }
    }

    /** 방식 하나의 상태. */
    static final class Mode {
        final boolean matched, judge;
        int judged;
        final Score dest = new Score(), near = new Score();
        Map2dDestRoute.Plan plan;
        int since, streak;
        boolean wasD, wasN;
        int lastStart = -1, lastTurn = -1;
        Map2dRoute.Result kept;
        Map2dRoute.Turn[] keptList;
        int age, traces;
        double keptX, keptY;
        Mode(boolean m, boolean j) { matched = m; judge = j; }
        void begin() { plan = null; since = 99; streak = 0; wasD = wasN = false; lastStart = lastTurn = -1; kept = null; }
    }

    public static void main(String[] args) throws Exception {
        BeamTune.set(System.getenv("SET"));
        Map2dData data = Map2dData.open(new File(args[0]));
        int trials = args.length > 1 ? Integer.parseInt(args[1]) : 20;
        long seed = args.length > 2 ? Long.parseLong(args[2]) : 7;
        double bias = args.length > 3 ? Double.parseDouble(args[3]) : 10;
        String[][] places = {
            {"서울 시청", "37.5665", "126.9780"}, {"강남역", "37.4979", "127.0276"}, {"분당 정자", "37.3595", "127.1052"},
            {"포항 시내", "36.0190", "129.3435"}, {"부산 서면", "35.1577", "129.0596"}, {"대전 둔산", "36.3510", "127.3850"},
            {"대구 신천대로", "35.8790", "128.6060"}, {"대구 성서IC", "35.8560", "128.5130"}, {"부산 도시고속", "35.1830", "129.0750"},
        };
        if (System.getenv("AHEAD") != null) Map2dRoute.AGREE_AHEAD_M = Double.parseDouble(System.getenv("AHEAD"));
        Mode a = "151".equals(System.getenv("VS")) ? new Mode(false, false) : VS ? new Mode(true, true) : new Mode(false, false), b = new Mode(true, false), d2 = new Mode(true, true);
        for (int pi = 0; pi < places.length; pi++) {
            if (args.length > 4 && Integer.parseInt(args[4]) != pi) continue;
            String[] place = places[pi];
            double lat = Double.parseDouble(place[1]), lon = Double.parseDouble(place[2]);
            int cx = (int) (Map2dData.unitX(lon) / RouteSim.TILE), cy = (int) (Map2dData.unitY(lat) / RouteSim.TILE);
            Map2dRoute.Graph g = MatchSim.graph(data, cx, cy, 2);
            long started = System.nanoTime();
            double mpu = Map2dData.metersPerUnit(lat);
            Random rnd = new Random(seed ^ place[0].hashCode() ^ 0x77);
            int n = 0, guard = 0;
            while (n < trials && System.nanoTime() - started < 28e9 && guard++ < trials * (HIGHWAY ? 20000 : 50)) {
                RouteSim.Walk w = RouteSim.walk(g, rnd, mpu, cx, cy);
                if (w == null || w.length < 700 || w.turns.size() < 2) continue;
                if (HIGHWAY && !mostlyFast(g, w)) continue;
                n++;
                a.begin();
                b.begin();
                d2.begin();
                drive(data, g, w, mpu, HIGHWAY ? 16 + rnd.nextDouble() * 8 : 8 + rnd.nextDouble() * 8, bias, rnd, a, b, d2);
            }
        }
        System.out.println("GPS 쏠림 " + (int) bias + "m, " + a.dest.sec + "초\n 목적지 안내선\n" + a.dest.line("예전") + "\n" + b.dest.line("출발점만") + "\n" + d2.dest.line("새 방식") + " | 가까운 선으로 바꾼 " + d2.judged + "초"
            + "\n 가까운 회전 안내선\n" + a.near.line("예전") + "\n" + b.near.line("새 방식"));
        System.out.println(JOIN.line("이어 붙임") + " (이은 " + joinedSec + "초)");
        System.out.println("선 계산 " + a.traces + " / " + b.traces + "번");
        if (System.getenv("WHY") != null) for (java.util.Map.Entry<String, Integer> e : WHY.entrySet()) if (e.getValue() >= 5) System.out.println("   " + e.getValue() + "초 " + e.getKey());
        if (DUMP != null) java.nio.file.Files.write(new File(DUMP).toPath(), best.getBytes("UTF-8"));
        data.close();
    }

    static final float TURNING = System.getenv("TURNING") == null ? 25 : Float.parseFloat(System.getenv("TURNING"));
    static final java.util.TreeMap<String, Integer> WHY = new java.util.TreeMap<String, Integer>();

    static void drive(Map2dData data, Map2dRoute.Graph g, RouteSim.Walk w, double mpu, double v, double bias, Random rnd, Mode... modes) {
        List<double[]> fine = RouteSim.sample(w.pts, 2 / mpu, 1e18);
        double[] dest = fine.get(fine.size() - 1);
        double rho = 0.9, sd = bias * Math.sqrt(1 - rho * rho);
        double bx = rnd.nextGaussian() * bias, by = rnd.nextGaussian() * bias;
        Map2dMatcher m = new Map2dMatcher();
        List<String> log = new ArrayList<String>();
        List<boolean[]> st = new ArrayList<boolean[]>();
        double[] buf = new double[4];
        for (double s = 0; s < w.length - 250; s += v) {
            bx = rho * bx + rnd.nextGaussian() * sd;
            by = rho * by + rnd.nextGaussian() * sd;
            int fi = Math.min(fine.size() - 1, (int) (s / 2));
            double[] tp = fine.get(fi), tn = fine.get(Math.min(fine.size() - 1, fi + 3)), tb = fine.get(Math.max(0, fi - 3));
            float h = (float) (Map2dRoute.bearing(tb[0], tb[1], tn[0], tn[1]) + rnd.nextGaussian() * 4);
            double rx = tp[0] + (bx + rnd.nextGaussian() * 1.5) / mpu, ry = tp[1] + (by + rnd.nextGaussian() * 1.5) / mpu;
            int c = m.update(g, rx, ry, h, true, (int) (v * 3.6), mpu, -1, null, buf);
            boolean sure = c >= 0 && m.steps() >= 4 && g.CLS[c] < 6;
            // 순정 남은 회전 목록(첫 회전은 차에서 m, 이름 30% 빠짐은 회전마다 고정)
            List<Map2dRoute.Turn> tl = new ArrayList<Map2dRoute.Turn>();
            double prev = s;
            for (int i = 0; i < w.turns.size() && tl.size() < 5; i++) {
                double at = w.turnAt.get(i);
                // LATE: 순정이 회전마다 20 m 이르게 ~ LATE m 늦게 다음 안내로 넘어간다
                if (at + (LATE > 0 ? -20 + (i * 17 + (int) (w.length * 3)) % (int) (LATE + 20) : 0) < s) continue;
                Map2dRoute.Turn t = w.turns.get(i);
                tl.add(new Map2dRoute.Turn(t.kind, (int) Math.max(0, Math.round(at - prev + ((i * 13 + (int) (w.length * 7)) % 21 - 10))), (i * 7 + (int) w.length) % 10 < 3 ? "" : t.name, t.inAngle));
                prev = at;
            }
            if (tl.isEmpty()) break;
            tl.add(new Map2dRoute.Turn(MapMotionView.TURN_DEST, (int) Math.round(w.length - prev), "", -1));
            Map2dRoute.Turn[] list = tl.subList(0, Math.min(5, tl.size())).toArray(new Map2dRoute.Turn[0]);
            int total = (int) Math.round(w.length - s);
            StringBuilder ls = new StringBuilder("L " + list.length + ";");
            for (int i = 0; i < list.length; i++) ls.append(ico(list[i].kind)).append(',').append(i == 0 ? 0 : list[i].meters).append(',')
                .append(list[i].inAngle < 0 ? -1 : (list[i].inAngle + 180) % 360).append(',').append(list[i].name).append(';');
            log.add(String.format(Locale.ROOT, "%.6f %.6f %d %.6f %.6f %d %d %d %s", Map2dData.latOf(ry), rx / Map2dData.WORLD * 360 - 180,
                Math.round(((h % 360) + 360) % 360) % 360, Map2dData.latOf(tp[1]), tp[0] / Map2dData.WORLD * 360 - 180, ico(list[0].kind), list[0].meters, total, ls));
            for (Mode k : modes) {
                boolean on = k.matched && sure && Math.abs(Map2dRoute.angleDiff((float) buf[2], h)) < TURNING;
                double x = on ? buf[0] : rx, y = on ? buf[1] : ry;
                float hh = on ? (float) buf[2] : h;
                int id = on ? m.roadId() : -1;
                boolean old = VS && k == modes[0];   // VS: 첫 방식 = 1.0.155(하나씩 찾기, 회전 앞뒤 지키기 없음)
                if (VS) Map2dRoute.BEAM = old ? 0 : 3;
                boolean hold = HOLD && !old && Map2dRoute.holdAtTurn(k.kept, k.keptX, k.keptY, k.keptList, list, x, y, hh, mpu);
                k.age = hold ? k.age : k.age + 1;
                boolean keep = !hold && HOLD && !old && k.keptList != null && Map2dRoute.keepLine(k.kept, k.keptX, k.keptY, sameSig(k.keptList, list), k.age * 1000L, x, y, mpu);
                hold |= keep;
                if (!hold) { k.age = 0; k.traces++; }
                Map2dRoute.Result r = hold ? k.kept : Map2dRoute.trace(g, x, y, hh, mpu, list, 1000, k.lastStart, k.lastTurn, -1, id);
                k.lastStart = r == null ? -1 : r.startRoadId;
                k.lastTurn = r == null ? -1 : r.firstTurnRoadId;
                if (!hold) { k.kept = r; k.keptList = list; k.keptX = x; k.keptY = y; }
                double ox = k.keptX, oy = k.keptY;
                k.wasN = score(k.near, k.wasN, r == null ? null : r.pts, ox, oy, x, y, fine, fi, mpu);
                k.since++;
                boolean bad = k.plan == null || !Map2dDestRoute.stillMatchesStock(k.plan, x, y, total, list, -1, mpu);
                if (!bad) k.streak = 0;
                else if (k.since >= (k.streak == 0 ? 1 : k.streak == 1 ? 3 : 5)) {
                    long t0 = System.nanoTime();
                    k.plan = Map2dDestRoute.compute(data, x, y, hh, true, mpu, dest[0], dest[1], 0, total, list, -1,
                        r != null && r.stopK > 0 ? r : null, ox, oy, 0, id);
                    k.dest.ms += (System.nanoTime() - t0) / 1000000;
                    k.dest.recompute++;
                    k.since = 0;
                    k.streak++;
                }
                // 화면은 목적지 안내선이 있으면 그것을, 없으면 가까운 회전 안내선을 그린다
                boolean strong = r != null && (r.stopK > 0 || "far".equals(r.stopWhy) || "dest".equals(r.stopWhy) || "end".equals(r.stopWhy));
                boolean near = k.judge && k.plan != null && strong && Map2dRoute.leavesNearLine(r.pts, ox, oy, k.plan.pts, k.plan.originX, k.plan.originY, x, y, mpu);
                if (near) k.judged++;
                if (k.plan != null && !near) {
                    k.wasD = score(k.dest, k.wasD, k.plan.pts, k.plan.originX, k.plan.originY, x, y, fine, fi, mpu);
                    if (k.wasD && k.judge) {   // 왜 샜나: 선 종류 / 바로 앞 회전 거리 / 가까운 회전 안내선은 맞나
                        String why = k.plan.summary.split(" ")[0] + (list[0].meters < 60 ? " 회전 60m 안" : " 회전 멂") + (sure ? "" : " 맞춤 전") + (k.wasN ? " (가까운 선도 틀림)" : " (가까운 선은 맞음)") + (bad ? " 어긋남 감지됨" : " 감지 못 함");
                        WHY.put(why, WHY.containsKey(why) ? WHY.get(why) + 1 : 1);
                    }
                }
                else k.wasD = score(k.dest, k.wasD, r == null ? null : r.pts, ox, oy, x, y, fine, fi, mpu);
                if (k == modes[modes.length - 1]) {   // 1.0.157: 앞은 가까운 선, 뒤는 목적지 선
                    float[] j = !near && k.plan != null && strong ? Map2dRoute.joinLines(r.pts, ox, oy, k.plan.pts, k.plan.originX, k.plan.originY, mpu, JOINED) : null;
                    if (j != null) { joinedSec++; wasJ = score(JOIN, wasJ, j, k.plan.originX, k.plan.originY, x, y, fine, fi, mpu); }
                    else if (k.plan != null && !near) wasJ = score(JOIN, wasJ, k.plan.pts, k.plan.originX, k.plan.originY, x, y, fine, fi, mpu);
                    else wasJ = score(JOIN, wasJ, r == null ? null : r.pts, ox, oy, x, y, fine, fi, mpu);
                }
            }
            st.add(new boolean[] {modes[BASE].wasD, modes[modes.length - 1].wasD});
        }
        if (FULL != null && log.size() >= 70 && log.size() < 100) {   // 한 주행 통째로(주행 기록·채점 시험)
            try { java.nio.file.Files.write(new File(FULL).toPath(), ("# 속도 " + Math.round(v * 3.6) + "km/h, 목적지 " + String.format(Locale.ROOT, "%.6f %.6f", Map2dData.latOf(dest[1]), dest[0] / Map2dData.WORLD * 360 - 180) + "\n" + String.join("\n", log) + "\n").getBytes("UTF-8")); } catch (java.io.IOException e) { throw new RuntimeException(e); }
        }
        // DUMP: 예전은 오래 옆길로 새고 새 방식은 내내 맞은 구간(tools/emu_match.cjs 로 재생)
        if (DUMP == null || v > 11) return;
        for (int e = 0, run = 0; e < st.size(); e++) {
            run = st.get(e)[0] ? run + 1 : 0;
            if (run <= bestRun || run > 25 || e - run < 6) continue;
            boolean clean = true;
            for (int k = e - run - 5; k <= e; k++) if (st.get(k)[1]) clean = false;
            if (!clean) continue;
            bestRun = run;
            StringBuilder o = new StringBuilder("# 속도 " + Math.round(v * 3.6) + "km/h, 예전 안내선이 틀린 구간 6~" + (5 + run) + "번째 초, 목적지 "
                + String.format(Locale.ROOT, "%.6f %.6f", Map2dData.latOf(dest[1]), dest[0] / Map2dData.WORLD * 360 - 180) + "\n");
            for (int k = e - run - 5; k <= e; k++) o.append(log.get(k)).append('\n');
            best = o.toString();
        }
    }

    static final boolean HIGHWAY = System.getenv("HIGHWAY") != null;   // 도시고속·간선이 절반 넘는 경로만, 58~86km/h
    static final Score JOIN = new Score();
    static final int[] JOINED = new int[2];
    static int joinedSec;
    static boolean wasJ;

    /** 경로 점의 절반 넘게가 고속·도시고속·국도급(CLS 0~2) 도로 위인가. */
    static boolean mostlyFast(Map2dRoute.Graph g, RouteSim.Walk w) {
        java.util.HashSet<Long> fast = new java.util.HashSet<Long>();
        for (int c = 0; c < g.CLS.length; c++) {
            if (g.CLS[c] > 2) continue;
            int[] p = g.pts.get(c);
            for (int i = 0; i + 1 < p.length; i += 2) fast.add(((long) p[i] << 32) ^ (p[i + 1] & 0xFFFFFFFFL));
        }
        double on = 0;
        for (int i = 1; i < w.pts.size(); i++) {
            double[] a = w.pts.get(i - 1), b = w.pts.get(i);
            if (fast.contains(((long) a[0] << 32) ^ ((int) a[1] & 0xFFFFFFFFL)) && fast.contains(((long) b[0] << 32) ^ ((int) b[1] & 0xFFFFFFFFL)))
                on += Math.hypot(a[0] - b[0], a[1] - b[1]);
        }
        return on * Map2dData.metersPerUnit(Map2dData.latOf(w.pts.get(0)[1])) > w.length * 0.5;
    }

    static final int BASE = System.getenv("BASE") == null ? 0 : Integer.parseInt(System.getenv("BASE"));   // 견줄 방식(0 예전, 1 출발점만)
    static final int LATE = System.getenv("LATE") == null ? 0 : Integer.parseInt(System.getenv("LATE"));
    static boolean sameSig(Map2dRoute.Turn[] a, Map2dRoute.Turn[] b) {
        if (a.length != b.length) return false;
        for (int i = 0; i < a.length; i++) if (a[i].kind != b[i].kind || a[i].inAngle != b[i].inAngle || !a[i].name.equals(b[i].name)) return false;
        return true;
    }

    static final String FULL = System.getenv("FULL");
    static final boolean VS = System.getenv("VS") != null;
    static final boolean HOLD = System.getenv("HOLD") != null;
    static final String DUMP = System.getenv("DUMP");
    static int bestRun;
    static String best = "";
    static int ico(int kind) {
        return kind == MapMotionView.TURN_LEFT ? 1 : kind == MapMotionView.TURN_RIGHT ? 2 : kind == MapMotionView.TURN_KEEP_LEFT ? 3
            : kind == MapMotionView.TURN_KEEP_RIGHT ? 4 : kind == MapMotionView.TURN_DEST ? 115 : 0;
    }

    static boolean score(Score sc, boolean was, float[] p, double ox, double oy, double x, double y, List<double[]> fine, int fi, double mpu) {
        sc.sec++;
        if (p == null || p.length < 4) { sc.none++; return false; }
        // Map2dView.buildRoutePaths 처럼 차에서 가장 가까운 점부터 앞쪽만
        int n = p.length / 2, near = 0;
        double best = Double.MAX_VALUE;
        for (int i = 0; i < n; i++) {
            double d = Map2dRoute.hyp(p[i * 2] + ox - x, p[i * 2 + 1] + oy - y);
            if (d < best) { best = d; near = i; }
        }
        List<double[]> ahead = new ArrayList<double[]>();
        if (near + 1 < n) {
            double ax = p[near * 2] + ox, ay = p[near * 2 + 1] + oy, dx = p[near * 2 + 2] + ox - ax, dy = p[near * 2 + 3] + oy - ay;
            double t = Math.max(0, Math.min(1, ((x - ax) * dx + (y - ay) * dy) / (dx * dx + dy * dy + 1e-9)));
            ahead.add(new double[] {ax + t * dx, ay + t * dy});
            near++;
        }
        for (int i = near; i < n; i++) ahead.add(new double[] {p[i * 2] + ox, p[i * 2 + 1] + oy});
        int bad = 0, badFar = 0, i = 0;
        for (double[] q : RouteSim.sample(ahead, 5 / mpu, 600 / mpu)) {
            boolean off = MatchSim.SnapLocal.dist(fine, 0, fine.size(), q[0], q[1]) * mpu > 15;
            if (off) { badFar++; if (i < 30) bad++; }
            i++;
        }
        if (badFar >= 6) sc.far++;
        boolean wrong = bad >= 4;
        if (wrong) { sc.wrong++; if (!was) sc.enter++; }
        return wrong;
    }
}
