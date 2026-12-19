package io.github.k8home;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/**
 * v1/v2 기존 지도팩 vs v3 확장 지도팩(진출입로 F_LINK · 회전 금지 · 차로 수) 1:1 종합 수치 비교 벤치마크.
 *
 * 측정 항목:
 *  1) 타일 로드·디코드 속도(full vs roadsOnly), 그래프 빌드 시간·메모리, trace/snap 시간
 *  2) 동일 합법 가상 경로(RouteSim, 전국 6개 도심) 1:1 비교 + 진출입로/회전금지 교차로 통과 집중 비교
 *  3) 동일 GPS 궤적 도로 자석(SnapSim, 쏠림 5m / 8m) 1:1 비교 + 본선·램프·다차로 평행 구간 집중 비교
 *  4) A* 도심 12개 경로(Map2dDestRoute) 1:1 비교: 회전 금지 위반 건수, 램프(F_LINK) 이탈, Cold/Warm 시간, 메모리
 *
 * 실행:
 *   python tools/map2d_route_sim/run.py --probe tools/map2d_route_sim/PackV3Bench.java --pack <old.pack> <new.pack>
 */
public final class PackV3Bench {
    static final int TILE = 1 << 16;

    static final String[][] PLACES = {
        {"서울 시청", "37.5665", "126.9780"},
        {"강남역",   "37.4979", "127.0276"},
        {"분당 정자", "37.3595", "127.1052"},
        {"포항 시내", "36.0190", "129.3435"},
        {"부산 서면", "35.1577", "129.0596"},
        {"대전 둔산", "36.3510", "127.3850"},
    };

    static final Object[][] ASTAR_ROUTES = {
        // 이름, 출발 lat, lon, hdg, 도착 lat, lon
        {"서울시청→강남역",     37.5665, 126.9780, 175f, 37.4979, 127.0276},
        {"서울시청→여의도",     37.5665, 126.9780, 240f, 37.5219, 126.9245},
        {"강남역→여의도",       37.4979, 127.0276, 300f, 37.5219, 126.9245},
        {"강남역→잠실역",       37.4979, 127.0276,  75f, 37.5133, 127.1001},
        {"강남역→분당정자",     37.4979, 127.0276, 170f, 37.3595, 127.1052},
        {"강남역→사당역",       37.4979, 127.0276, 250f, 37.4765, 126.9816},
        {"광화문→신촌역",       37.5714, 126.9768, 260f, 37.5551, 126.9368},
        {"광화문→동대문",       37.5714, 126.9768,  90f, 37.5712, 127.0095},
        {"홍대입구→서울역",     37.5572, 126.9245, 100f, 37.5547, 126.9707},
        {"용산→강남역",         37.5298, 126.9648, 130f, 37.4979, 127.0276},
        {"잠실→천호역",         37.5133, 127.1001,  50f, 37.5386, 127.1239},
        {"분당정자→야탑역",     37.3595, 127.1052,  10f, 37.4114, 127.1288},
        {"부산서면→해운대",     35.1577, 129.0596,  75f, 35.1631, 129.1635},
        {"부산서면→남포동",     35.1577, 129.0596, 200f, 35.0979, 129.0355},
        {"대전둔산→대전역",     36.3510, 127.3850, 110f, 36.3325, 127.4342},
        {"포항시내→영일대",     36.0190, 129.3435,  45f, 36.0564, 129.3782},
    };

    static final class LegalWalk {
        final RouteSim.Walk w = new RouteSim.Walk();
        boolean touchedLink;
        boolean touchedRest;
        boolean touchedLanes;
    }

    public static void main(String[] args) throws Exception {
        if (args.length < 2) {
            System.err.println("Usage: PackV3Bench <oldPack> <newPack>");
            System.exit(2);
        }
        File fOld = new File(args[0]);
        File fNew = new File(args[1]);
        applySet();

        long mem0 = usedMem();
        Map2dData dOld = Map2dData.open(fOld);
        long memAfterOld = usedMem();
        Map2dData dNew = Map2dData.open(fNew);
        long memAfterNew = usedMem();
        if (dOld == null || dNew == null) throw new IllegalStateException("pack unreadable");

        System.out.println("=========================================================================");
        System.out.printf(Locale.ROOT, "기준 팩(OLD): %s  (%.2f MB, %d타일, 인덱스 힙 ~%.2f MB)%n",
            fOld.getName(), fOld.length() / 1048576.0, dOld.tileCount(), Math.max(0, memAfterOld - mem0) / 1048576.0);
        System.out.printf(Locale.ROOT, "확장 팩(NEW): %s  (%.2f MB, %d타일, 인덱스 힙 ~%.2f MB, 용량차 %+.2f MB / %+.2f%%)%n",
            fNew.getName(), fNew.length() / 1048576.0, dNew.tileCount(), Math.max(0, memAfterNew - memAfterOld) / 1048576.0,
            (fNew.length() - fOld.length()) / 1048576.0, (fNew.length() / (double) fOld.length() - 1.0) * 100.0);
        System.out.println("=========================================================================");

        // 1) 6개 도심 타일 로드·디코드·그래프 빌드·메모리·통계
        List<Map2dRoute.Graph> gOldList = new ArrayList<Map2dRoute.Graph>();
        List<Map2dRoute.Graph> gNewList = new ArrayList<Map2dRoute.Graph>();
        long tFullOld = 0, tFullNew = 0, tRoadOld = 0, tRoadNew = 0, tBuildOld = 0, tBuildNew = 0;
        int tileCnt = 0, oldRoads = 0, newRoads = 0, newLinks = 0, newLanes = 0, newRests = 0, newRestOnly = 0;
        long memGraphOld = 0, memGraphNew = 0;

        for (String[] pl : PLACES) {
            double lat = Double.parseDouble(pl[1]), lon = Double.parseDouble(pl[2]);
            int cx = (int) (Map2dData.unitX(lon) / TILE), cy = (int) (Map2dData.unitY(lat) / TILE);
            List<Map2dData.Tile> tOld = new ArrayList<Map2dData.Tile>();
            List<Map2dData.Tile> tNew = new ArrayList<Map2dData.Tile>();
            long s0 = System.nanoTime();
            for (int x = cx - 2; x <= cx + 2; x++) for (int y = cy - 2; y <= cy + 2; y++) tOld.add(dOld.load(x, y));
            tFullOld += System.nanoTime() - s0;

            s0 = System.nanoTime();
            for (int x = cx - 2; x <= cx + 2; x++) for (int y = cy - 2; y <= cy + 2; y++) tNew.add(dNew.load(x, y));
            tFullNew += System.nanoTime() - s0;

            // roadsOnly 디코드(콜드)
            s0 = System.nanoTime();
            for (int x = cx - 2; x <= cx + 2; x++) for (int y = cy - 2; y <= cy + 2; y++) dOld.load(x, y, true);
            tRoadOld += System.nanoTime() - s0;

            s0 = System.nanoTime();
            for (int x = cx - 2; x <= cx + 2; x++) for (int y = cy - 2; y <= cy + 2; y++) dNew.load(x, y, true);
            tRoadNew += System.nanoTime() - s0;

            tileCnt += tNew.size();
            for (Map2dData.Tile t : tOld) oldRoads += t.roadId.length;
            for (Map2dData.Tile t : tNew) {
                newRoads += t.roadId.length;
                for (int i = 0; i < t.roadFlags.length; i++) {
                    int fl = t.roadFlags[i] & 0xFF;
                    if (Map2dData.isLink(fl)) newLinks++;
                    if (Map2dData.roadLanes(fl) > 0) newLanes++;
                }
                newRests += t.restFrom.length;
                for (int i = 0; i < t.restKind.length; i++) if ((t.restKind[i] & Map2dData.REST_ONLY) != 0) newRestOnly++;
            }

            long m0 = usedMem();
            s0 = System.nanoTime();
            Map2dRoute.Graph go = Map2dRoute.build(tOld);
            tBuildOld += System.nanoTime() - s0;
            memGraphOld += Math.max(0, usedMem() - m0);
            gOldList.add(go);

            m0 = usedMem();
            s0 = System.nanoTime();
            Map2dRoute.Graph gn = Map2dRoute.build(tNew);
            tBuildNew += System.nanoTime() - s0;
            memGraphNew += Math.max(0, usedMem() - m0);
            gNewList.add(gn);
        }

        System.out.println("\n[1] 타일 로드·디코드·그래프 빌드 성능 및 데이터 통계 (전국 6개 도심 150타일)");
        System.out.printf(Locale.ROOT, "  도로 조각: OLD %d / NEW %d | 진출입로(F_LINK) %d (%.1f%%) | 차로수(lanes) %d (%.1f%%) | 회전제한 %d건 (금지 %d / 유일허용 %d)%n",
            oldRoads, newRoads, newLinks, 100.0 * newLinks / Math.max(1, newRoads),
            newLanes, 100.0 * newLanes / Math.max(1, newRoads), newRests, newRests - newRestOnly, newRestOnly);
        System.out.printf(Locale.ROOT, "  load(full)      : OLD %.2f ms/타일  →  NEW %.2f ms/타일 (%+.1f%%)%n",
            tFullOld / 1e6 / tileCnt, tFullNew / 1e6 / tileCnt, (tFullNew / (double) tFullOld - 1.0) * 100.0);
        System.out.printf(Locale.ROOT, "  loadRoads(cold) : OLD %.2f ms/타일  →  NEW %.2f ms/타일 (%+.1f%%)%n",
            tRoadOld / 1e6 / tileCnt, tRoadNew / 1e6 / tileCnt, (tRoadNew / (double) tRoadOld - 1.0) * 100.0);
        System.out.printf(Locale.ROOT, "  Graph.build     : OLD %.2f ms/지역  →  NEW %.2f ms/지역 | 6지역 합계 힙 OLD %.2f MB → NEW %.2f MB%n",
            tBuildOld / 1e6 / PLACES.length, tBuildNew / 1e6 / PLACES.length, memGraphOld / 1048576.0, memGraphNew / 1048576.0);

        // 2) RouteSim 1:1 비교 (동일 합법 가상 경로를 양쪽 팩에 동일 입력)
        System.out.println("\n[2] RouteSim 1:1 비교 (동일 합법 경로, 전국 6개 도심 × 150회 = 900회, 노이즈 GPS ±6m/±6°·거리 ±10m·이름 30% 누락)");
        double[] allOld = new double[4], allNew = new double[4];
        double[] focusOld = new double[4], focusNew = new double[4]; // 진출입로/회전제한 교차로 통과 경로만
        int allN = 0, focusN = 0;
        long traceNsOld = 0, traceNsNew = 0;
        int restViolOld = 0, restViolNew = 0;

        for (int pi = 0; pi < PLACES.length; pi++) {
            String[] pl = PLACES[pi];
            double lat = Double.parseDouble(pl[1]), lon = Double.parseDouble(pl[2]);
            int cx = (int) (Map2dData.unitX(lon) / TILE), cy = (int) (Map2dData.unitY(lat) / TILE);
            double mpu = Map2dData.metersPerUnit(lat);
            Map2dRoute.Graph go = gOldList.get(pi);
            Map2dRoute.Graph gn = gNewList.get(pi);
            Random rnd = new Random(7L ^ pl[0].hashCode());
            double[] po = new double[4], pn = new double[4];
            int n = 0, guard = 0;
            while (n < 150 && guard++ < 7500) {
                LegalWalk lw = legalWalk(gn, rnd, mpu, cx, cy);
                if (lw == null || lw.w.turns.size() < 2) continue;
                RouteSim.Walk w = lw.w;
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
                long t0 = System.nanoTime();
                Map2dRoute.Result ro = Map2dRoute.trace(go, sx, sy, h, mpu, list);
                traceNsOld += System.nanoTime() - t0;
                t0 = System.nanoTime();
                Map2dRoute.Result rn = Map2dRoute.trace(gn, sx, sy, h, mpu, list);
                traceNsNew += System.nanoTime() - t0;

                double horizon = Math.min(1200, w.length);
                double[] so = RouteSim.score(w, ro == null ? null : ro.pts, sx, sy, mpu, horizon);
                double[] sn = RouteSim.score(w, rn == null ? null : rn.pts, sx, sy, mpu, horizon);
                for (int k = 0; k < 4; k++) { po[k] += so[k]; pn[k] += sn[k]; allOld[k] += so[k]; allNew[k] += sn[k]; }
                if (lw.touchedLink || lw.touchedRest) {
                    focusN++;
                    for (int k = 0; k < 4; k++) { focusOld[k] += so[k]; focusNew[k] += sn[k]; }
                }
                if (ro != null && ro.pts != null && countRouteRestViolations(gn, ro.pts, sx, sy) > 0) restViolOld++;
                if (rn != null && rn.pts != null && countRouteRestViolations(gn, rn.pts, sx, sy) > 0) restViolNew++;
                n++;
                allN++;
            }
            System.out.printf(Locale.ROOT, "  %-6s %3d회 | OLD: 맞음 %4.1f%% 틀림 %5.1fm (틀린판 %4.1f%%) | NEW: 맞음 %4.1f%% 틀림 %5.1fm (틀린판 %4.1f%%)%n",
                pl[0], n, 100 * po[0] / n, po[1] / n, 100 * po[2] / n,
                100 * pn[0] / n, pn[1] / n, 100 * pn[2] / n);
        }
        System.out.printf(Locale.ROOT, "  전체   %3d회 | OLD: 맞음 %4.1f%% 틀림 %5.1fm (틀린판 %4.1f%%) | NEW: 맞음 %4.1f%% 틀림 %5.1fm (틀린판 %4.1f%%)%n",
            allN, 100 * allOld[0] / allN, allOld[1] / allN, 100 * allOld[2] / allN,
            100 * allNew[0] / allN, allNew[1] / allN, 100 * allNew[2] / allN);
        if (focusN > 0) {
            System.out.printf(Locale.ROOT, "  램프/제한 통과 %3d회 | OLD: 맞음 %4.1f%% 틀림 %5.1fm (틀린판 %4.1f%%) | NEW: 맞음 %4.1f%% 틀림 %5.1fm (틀린판 %4.1f%%)%n",
                focusN, 100 * focusOld[0] / focusN, focusOld[1] / focusN, 100 * focusOld[2] / focusN,
                100 * focusNew[0] / focusN, focusNew[1] / focusN, 100 * focusNew[2] / focusN);
        }
        System.out.printf(Locale.ROOT, "  경로선 회전금지 위반 판: OLD %d판 → NEW %d판 | trace 평균: OLD %.3f ms → NEW %.3f ms%n",
            restViolOld, restViolNew, traceNsOld / 1e6 / allN, traceNsNew / 1e6 / allN);

        // 2-B) 간선·고속도로(cls 0..3) 및 IC/회전금지 교차로 출발 집중 시험 (전국 6개 도심 × 50회 = 300회)
        System.out.println("\n[2-B] 간선·고속도로·IC/회전금지 집중 RouteSim (cls 0..3 출발, 6개 도심 × 50회)");
        double[] artOld = new double[4], artNew = new double[4];
        int artN = 0, artViolOld = 0, artViolNew = 0;
        for (int pi = 0; pi < PLACES.length; pi++) {
            String[] pl = PLACES[pi];
            double lat = Double.parseDouble(pl[1]), lon = Double.parseDouble(pl[2]);
            int cx = (int) (Map2dData.unitX(lon) / TILE), cy = (int) (Map2dData.unitY(lat) / TILE);
            double mpu = Map2dData.metersPerUnit(lat);
            Map2dRoute.Graph go = gOldList.get(pi), gn = gNewList.get(pi);
            Random rnd = new Random(107L ^ pl[0].hashCode());
            int n = 0, guard = 0;
            while (n < 50 && guard++ < 8000) {
                LegalWalk lw = legalWalk(gn, rnd, mpu, cx, cy, 3);
                if (lw == null || lw.w.turns.size() < 2 || (!lw.touchedLink && !lw.touchedRest)) continue;
                RouteSim.Walk w = lw.w;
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
                Map2dRoute.Result ro = Map2dRoute.trace(go, sx, sy, h, mpu, list);
                Map2dRoute.Result rn = Map2dRoute.trace(gn, sx, sy, h, mpu, list);
                double horizon = Math.min(1200, w.length);
                double[] so = RouteSim.score(w, ro == null ? null : ro.pts, sx, sy, mpu, horizon);
                double[] sn = RouteSim.score(w, rn == null ? null : rn.pts, sx, sy, mpu, horizon);
                for (int k = 0; k < 4; k++) { artOld[k] += so[k]; artNew[k] += sn[k]; }
                if (ro != null && ro.pts != null && countRouteRestViolations(gn, ro.pts, sx, sy) > 0) artViolOld++;
                if (rn != null && rn.pts != null && countRouteRestViolations(gn, rn.pts, sx, sy) > 0) artViolNew++;
                n++; artN++;
            }
        }
        if (artN > 0) {
            System.out.printf(Locale.ROOT, "  간선/IC 집중 %3d회 | OLD: 맞음 %4.1f%% 틀림 %5.1fm (틀린판 %4.1f%%) | NEW: 맞음 %4.1f%% 틀림 %5.1fm (틀린판 %4.1f%%) | 회전금지위반 %d→%d판%n",
                artN, 100 * artOld[0] / artN, artOld[1] / artN, 100 * artOld[2] / artN,
                100 * artNew[0] / artN, artNew[1] / artN, 100 * artNew[2] / artN, artViolOld, artViolNew);
        }

        // 3) SnapSim 1:1 비교 (동일 GPS 궤적, 쏠림 5m 및 8m)
        System.out.println("\n[3] 도로 자석(SnapSim) 1:1 비교 (동일 GPS 궤적, 본선/램프/다차로 평행 구간 포함)");
        for (double bias : new double[] {5.0, 8.0}) {
            runSnapCompare(gOldList, gNewList, bias);
        }

        // 4) A* 도심 16개 경로 1:1 비교 (회전금지 위반 · 램프 이탈 · Cold/Warm 시간 · 메모리)
        System.out.println("\n[4] A* 도심 16개 경로 1:1 비교 (Map2dDestRoute)");
        // 캐시 초기화를 위해 새 Map2dData 인스턴스 사용
        dOld.close();
        dNew.close();
        runAstarCompare(fOld, fNew);
    }

    static void runSnapCompare(List<Map2dRoute.Graph> gOldList, List<Map2dRoute.Graph> gNewList, double bias) {
        long fixes = 0, rOld = 0, wOld = 0, eOld = 0, rNew = 0, wNew = 0, eNew = 0;
        long linkFixes = 0, lwOld = 0, lwNew = 0;
        double cOld = 0, cNew = 0;
        long nsOld = 0, nsNew = 0;
        double[] bOld = new double[4], bNew = new double[4];

        for (int pi = 0; pi < PLACES.length; pi++) {
            String[] pl = PLACES[pi];
            double lat = Double.parseDouble(pl[1]), lon = Double.parseDouble(pl[2]);
            int cx = (int) (Map2dData.unitX(lon) / TILE), cy = (int) (Map2dData.unitY(lat) / TILE);
            double mpu = Map2dData.metersPerUnit(lat);
            Map2dRoute.Graph go = gOldList.get(pi), gn = gNewList.get(pi);
            Random rnd = new Random(7L ^ pl[0].hashCode() ^ 0x5A5A);
            int n = 0, guard = 0;
            while (n < 60 && guard++ < 3000) {
                LegalWalk lw = legalWalk(gn, rnd, mpu, cx, cy);
                if (lw == null || lw.w.length < 400) continue;
                n++;
                List<double[]> fine = RouteSim.sample(lw.w.pts, 2 / mpu, 1e18);
                double v = 8 + rnd.nextDouble() * 12;
                double rho = 0.9, sd = bias * Math.sqrt(1 - rho * rho);
                double bx = rnd.nextGaussian() * bias, by = rnd.nextGaussian() * bias;
                int prevOld = -1, prevNew = -1;
                boolean wasWO = false, wasWN = false;
                for (double s = 0; s < lw.w.length - 5; s += v) {
                    bx = rho * bx + rnd.nextGaussian() * sd;
                    by = rho * by + rnd.nextGaussian() * sd;
                    int fi = Math.min(fine.size() - 1, (int) (s / 2));
                    double[] tp = fine.get(fi);
                    double[] tn = fine.get(Math.min(fine.size() - 1, fi + 3));
                    double[] tb = fine.get(Math.max(0, fi - 3));
                    float th = Map2dRoute.bearing(tb[0], tb[1], tn[0], tn[1]);
                    double rx = tp[0] + (bx + rnd.nextGaussian() * 1.5) / mpu;
                    double ry = tp[1] + (by + rnd.nextGaussian() * 1.5) / mpu;
                    float h = (float) (th + rnd.nextGaussian() * 4);

                    long t0 = System.nanoTime();
                    int co = Map2dRoute.snap(go, rx, ry, h, true, mpu, prevOld, -1, bOld);
                    nsOld += System.nanoTime() - t0;
                    t0 = System.nanoTime();
                    int cn = Map2dRoute.snap(gn, rx, ry, h, true, mpu, prevNew, -1, bNew);
                    nsNew += System.nanoTime() - t0;
                    prevOld = co;
                    prevNew = cn;

                    double wo = co >= 0 ? (bOld[3] <= 12 ? 1 : Math.max(0, (Map2dRoute.SNAP_M - bOld[3]) / (Map2dRoute.SNAP_M - 12))) : 0;
                    double wn = cn >= 0 ? (bNew[3] <= 12 ? 1 : Math.max(0, (Map2dRoute.SNAP_M - bNew[3]) / (Map2dRoute.SNAP_M - 12))) : 0;
                    double dxo = rx + (co >= 0 ? (bOld[0] - rx) * wo : 0), dyo = ry + (co >= 0 ? (bOld[1] - ry) * wo : 0);
                    double dxn = rx + (cn >= 0 ? (bNew[0] - rx) * wn : 0), dyn = ry + (cn >= 0 ? (bNew[1] - ry) * wn : 0);
                    double cro = localDist(fine, fi, dxo, dyo) * mpu;
                    double crn = localDist(fine, fi, dxn, dyn) * mpu;
                    fixes++;
                    cOld += cro; cNew += crn;
                    boolean isWO = wo > 0 && cro > 6, isWN = wn > 0 && crn > 6;
                    if (wo > 0 && cro <= 3) rOld++;
                    if (wn > 0 && crn <= 3) rNew++;
                    if (isWO) wOld++;
                    if (isWN) wNew++;
                    if (isWO && !wasWO) eOld++;
                    if (isWN && !wasWN) eNew++;
                    wasWO = isWO; wasWN = isWN;
                    if (lw.touchedLink || lw.touchedLanes) {
                        linkFixes++;
                        if (isWO) lwOld++;
                        if (isWN) lwNew++;
                    }
                }
            }
        }
        System.out.printf(Locale.ROOT, "  쏠림 %.0fm (%d픽스): 맞는도로 %.2f%%→%.2f%% | 틀린도로 %.2f%%→%.2f%% (튐 %d→%d회, %+.1f%%) | 횡오차 %.2f→%.2fm | snap %.4f→%.4f ms%n",
            bias, fixes, 100.0 * rOld / fixes, 100.0 * rNew / fixes,
            100.0 * wOld / fixes, 100.0 * wNew / fixes, eOld, eNew, (eNew / (double) Math.max(1, eOld) - 1.0) * 100.0,
            cOld / fixes, cNew / fixes, nsOld / 1e6 / fixes, nsNew / 1e6 / fixes);
        if (linkFixes > 0) {
            System.out.printf(Locale.ROOT, "    └ 램프/다차로 포함 구간 (%d픽스): 틀린도로 %.2f%% → %.2f%% (%+.1f%%)%n",
                linkFixes, 100.0 * lwOld / linkFixes, 100.0 * lwNew / linkFixes,
                (lwNew / (double) Math.max(1, lwOld) - 1.0) * 100.0);
        }
    }

    static void runAstarCompare(File fOld, File fNew) {
        Map2dData dOld = Map2dData.open(fOld);
        Map2dData dNew = Map2dData.open(fNew);
        int sumViolOld = 0, sumViolNew = 0, sumRampDetourOld = 0, sumRampDetourNew = 0;
        double sumColdOld = 0, sumColdNew = 0, sumWarmOld = 0, sumWarmNew = 0;
        int okOld = 0, okNew = 0;

        for (Object[] rt : ASTAR_ROUTES) {
            String name = (String) rt[0];
            double lat1 = (Double) rt[1], lon1 = (Double) rt[2];
            float hdg = (Float) rt[3];
            double lat2 = (Double) rt[4], lon2 = (Double) rt[5];
            double x1 = Map2dData.unitX(lon1), y1 = Map2dData.unitY(lat1);
            double x2 = Map2dData.unitX(lon2), y2 = Map2dData.unitY(lat2);
            double mpu = Map2dData.metersPerUnit((lat1 + lat2) * 0.5);

            // Cold (첫 호출: 타일 디코드 + A*)
            long s0 = System.nanoTime();
            Map2dDestRoute.CorridorGraph go = Map2dDestRoute.loadCorridor(dOld, x1, y1, x2, y2);
            Map2dDestRoute.Plan po = Map2dDestRoute.compute(dOld, x1, y1, hdg, true, mpu, x2, y2, 0, 0, null, -1, null, 0, 0, 1);
            double coldOld = (System.nanoTime() - s0) / 1e6;

            s0 = System.nanoTime();
            Map2dDestRoute.CorridorGraph gn = Map2dDestRoute.loadCorridor(dNew, x1, y1, x2, y2);
            Map2dDestRoute.Plan pn = Map2dDestRoute.compute(dNew, x1, y1, hdg, true, mpu, x2, y2, 0, 0, null, -1, null, 0, 0, 1);
            double coldNew = (System.nanoTime() - s0) / 1e6;

            // Warm (roadCache 적중, 3회 평균)
            double warmOld = 0, warmNew = 0;
            for (int r = 0; r < 3; r++) {
                s0 = System.nanoTime();
                Map2dDestRoute.compute(dOld, x1, y1, hdg, true, mpu, x2, y2, 0, 0, null, -1, null, 0, 0, 1);
                warmOld += (System.nanoTime() - s0) / 1e6;
                s0 = System.nanoTime();
                Map2dDestRoute.compute(dNew, x1, y1, hdg, true, mpu, x2, y2, 0, 0, null, -1, null, 0, 0, 1);
                warmNew += (System.nanoTime() - s0) / 1e6;
            }
            warmOld /= 3.0;
            warmNew /= 3.0;

            // 새 팩의 CorridorGraph(정답 회전제한·램프 정보 보유) 기준으로 양쪽 경로 검증!
            int vOld = countPlanRestViolations(gn, po);
            int vNew = countPlanRestViolations(gn, pn);
            int rOld = countRampDetours(gn, po);
            int rNew = countRampDetours(gn, pn);

            if (po != null) okOld++;
            if (pn != null) okNew++;
            sumViolOld += vOld; sumViolNew += vNew;
            sumRampDetourOld += rOld; sumRampDetourNew += rNew;
            sumColdOld += coldOld; sumColdNew += coldNew;
            sumWarmOld += warmOld; sumWarmNew += warmNew;

            System.out.printf(Locale.ROOT, "  %-11s | 거리 %5.0f→%5.0fm | 회전금지위반 %2d→%2d | 램프들락 %d→%d | Cold %5.1f→%5.1fms Warm %4.1f→%4.1fms (제한 %d건)%n",
                name, po == null ? 0 : po.totalMeters, pn == null ? 0 : pn.totalMeters,
                vOld, vNew, rOld, rNew, coldOld, coldNew, warmOld, warmNew, gn == null ? 0 : gn.restrictionCount());
        }
        int cnt = ASTAR_ROUTES.length;
        System.out.printf(Locale.ROOT, "  합계/평균 (%d/%d 성공) | 회전금지위반 총 %d건 → %d건 | 램프들락 총 %d건 → %d건 | Cold %.1f→%.1fms | Warm %.1f→%.1fms%n",
            okOld, okNew, sumViolOld, sumViolNew, sumRampDetourOld, sumRampDetourNew,
            sumColdOld / cnt, sumColdNew / cnt, sumWarmOld / cnt, sumWarmNew / cnt);
        dOld.close();
        dNew.close();
    }

    /** Plan 경로 점열을 gn(v3 CorridorGraph) 간선에 매핑해 회전 금지 위반 횟수 계산. */
    static int countPlanRestViolations(Map2dDestRoute.CorridorGraph gn, Map2dDestRoute.Plan p) {
        if (gn == null || p == null || p.pts == null || p.pts.length < 6) return 0;
        int n = p.pts.length / 2;
        int[] nodes = new int[n];
        for (int i = 0; i < n; i++) {
            int ux = (int) Math.round(p.originX + p.pts[i * 2]);
            int uy = (int) Math.round(p.originY + p.pts[i * 2 + 1]);
            nodes[i] = findExactNode(gn, ux, uy);
        }
        int viol = 0;
        int prevRoad = -1;
        for (int i = 0; i < n - 1; i++) {
            int u = nodes[i], v = nodes[i + 1];
            if (u < 0 || v < 0) { prevRoad = -1; continue; }
            int edge = findEdge(gn, u, v);
            if (edge < 0) { prevRoad = -1; continue; }
            int curRoad = gn.eRoadId[edge];
            if (prevRoad >= 0 && gn.isTurnRestricted(prevRoad, u, curRoad)) viol++;
            prevRoad = curRoad;
        }
        return viol;
    }

    /** 본선(!link) → 램프(link, 250m 이하 짧은 구간) → 본선(!link) 불필요 램프 이탈 횟수 계산. */
    static int countRampDetours(Map2dDestRoute.CorridorGraph gn, Map2dDestRoute.Plan p) {
        if (gn == null || p == null || p.pts == null || p.pts.length < 6) return 0;
        int n = p.pts.length / 2;
        int detours = 0;
        boolean inRamp = false, wasMain = false;
        int rampEdges = 0;
        for (int i = 0; i < n - 1; i++) {
            int ux = (int) Math.round(p.originX + p.pts[i * 2]);
            int uy = (int) Math.round(p.originY + p.pts[i * 2 + 1]);
            int vx = (int) Math.round(p.originX + p.pts[i * 2 + 2]);
            int vy = (int) Math.round(p.originY + p.pts[i * 2 + 3]);
            int u = findExactNode(gn, ux, uy), v = findExactNode(gn, vx, vy);
            int e = (u >= 0 && v >= 0) ? findEdge(gn, u, v) : -1;
            if (e < 0) { inRamp = false; wasMain = false; rampEdges = 0; continue; }
            boolean link = Map2dData.isLink(gn.eFlags[e] & 0xFF);
            if (!link) {
                if (inRamp && wasMain && rampEdges <= 6) detours++;
                inRamp = false;
                wasMain = true;
                rampEdges = 0;
            } else {
                if (wasMain) { inRamp = true; rampEdges++; }
            }
        }
        return detours;
    }

    static int countRouteRestViolations(Map2dRoute.Graph gn, float[] pts, double sx, double sy) {
        if (gn.restrictionCount() == 0 || pts.length < 6) return 0;
        int viol = 0, prevId = -1;
        int n = pts.length / 2;
        for (int i = 0; i < n - 1; i++) {
            int ax = (int) Math.round(sx + pts[i * 2]), ay = (int) Math.round(sy + pts[i * 2 + 1]);
            int bx = (int) Math.round(sx + pts[i * 2 + 2]), by = (int) Math.round(sy + pts[i * 2 + 3]);
            long ka = ((long) ax << 32) ^ (ay & 0xFFFFFFFFL);
            int[] refs = gn.refsAt(ka);
            int curId = -1;
            if (refs != null) {
                for (int r = 0; r < refs.length; r += 2) {
                    int oc = refs[r], oi = refs[r + 1];
                    int[] q = gn.P[oc];
                    if ((oi + 1 < q.length / 2 && q[(oi + 1) * 2] == bx && q[(oi + 1) * 2 + 1] == by)
                        || (oi - 1 >= 0 && q[(oi - 1) * 2] == bx && q[(oi - 1) * 2 + 1] == by)) {
                        curId = gn.ID[oc];
                        break;
                    }
                }
            }
            if (prevId >= 0 && curId >= 0 && gn.isTurnRestricted(prevId, ka, curId)) viol++;
            if (curId >= 0) prevId = curId;
        }
        return viol;
    }

    static int findExactNode(Map2dDestRoute.CorridorGraph g, int x, int y) {
        long k = ((long) x << 32) | (y & 0xFFFFFFFFL);
        int s = mix64(k) & g.tabMask;
        while (true) {
            int v = g.tabVal[s];
            if (v < 0) return -1;
            if (g.tabKey[s] == k) return v;
            s = (s + 1) & g.tabMask;
        }
    }

    static int findEdge(Map2dDestRoute.CorridorGraph g, int u, int v) {
        for (int e = g.head[u]; e >= 0; e = g.eNext[e]) if (g.eTo[e] == v) return e;
        return -1;
    }

    static int mix64(long z) {
        z = (z ^ (z >>> 33)) * 0xff51afd7ed558ccdL;
        z = (z ^ (z >>> 33)) * 0xc4ceb9fe1a85ec53L;
        return (int) (z ^ (z >>> 33));
    }

    /** 회전 금지 규칙을 준수하는 합법 가상 경로 생성 (RouteSim.walk 의 현실 주행 버전). */
    static LegalWalk legalWalk(Map2dRoute.Graph g, Random rnd, double mpu, int tcx, int tcy) {
        return legalWalk(g, rnd, mpu, tcx, tcy, 5);
    }

    static LegalWalk legalWalk(Map2dRoute.Graph g, Random rnd, double mpu, int tcx, int tcy, int maxStartCls) {
        if (g.P == null || g.P.length == 0) return null;
        int c = rnd.nextInt(g.P.length);
        if (g.CLS[c] > maxStartCls) return null;
        int[] p = g.P[c];
        int n = p.length / 2;
        if (n < 2) return null;
        double ox = (tcx + 0.5) * TILE, oy = (tcy + 0.5) * TILE;
        if (Math.abs(p[0] - ox) > TILE * 0.6 || Math.abs(p[1] - oy) > TILE * 0.6) return null;
        int dir = g.OW[c] || rnd.nextBoolean() ? 1 : -1;
        int i = dir > 0 ? 0 : n - 1;
        LegalWalk lw = new LegalWalk();
        RouteSim.Walk w = lw.w;
        w.pts.add(new double[] {p[i * 2], p[i * 2 + 1]});
        int ni = i + dir;
        double px = p[i * 2], py = p[i * 2 + 1];
        int steps = 0;
        while (steps++ < 2000) {
            int[] q = g.P[c];
            if (g.isLink(c)) lw.touchedLink = true;
            if (g.dirLanes(c) >= 3) lw.touchedLanes = true;
            double vx = q[ni * 2], vy = q[ni * 2 + 1];
            double seg = Math.hypot(vx - px, vy - py) * mpu;
            float inH = Map2dRoute.bearing(px, py, vx, vy);
            w.length += seg;
            w.pts.add(new double[] {vx, vy});
            px = vx; py = vy;
            if (w.length > 2600 || (w.turns.size() >= 5 && w.length > w.turnAt.get(w.turns.size() - 1) + 250)) break;
            long key = ((long) q[ni * 2] << 32) ^ (q[ni * 2 + 1] & 0xFFFFFFFFL);
            int[] refs = g.refsAt(key);
            List<int[]> opts = new ArrayList<int[]>();
            List<Float> angs = new ArrayList<Float>();
            int curId = g.ID[c];
            if (refs != null) {
                for (int r = 0; r < refs.length; r += 2) {
                    int oc = refs[r], oi = refs[r + 1];
                    if (g.CLS[oc] > 5) continue;
                    if (g.isLink(oc)) lw.touchedLink = true;
                    if (g.isTurnRestricted(curId, key, g.ID[oc])) {
                        lw.touchedRest = true;
                        continue;   // 실제 차는 회전 금지 갈래로 진입 불가
                    }
                    int[] o = g.P[oc];
                    for (int od = 1; od >= -1; od -= 2) {
                        int nj = oi + od;
                        if (nj < 0 || nj >= o.length / 2) continue;
                        if (od < 0 && g.OW[oc]) continue;
                        if (oc == c && nj == ni - dir) continue;
                        float outH = Map2dRoute.bearing(vx, vy, o[nj * 2], o[nj * 2 + 1]);
                        float a = Map2dRoute.angleDiff(outH, inH);
                        if (Math.abs(a) > 150) continue;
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
            int ends = 0;
            if (refs != null) for (int r = 0; r < refs.length; r += 2) {
                int[] o = g.P[refs[r]];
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
                int inAngle = Math.round(((inH % 360) + 360) % 360);
                w.turns.add(new Map2dRoute.Turn(kind, 0, g.NM[chosen[0]], inAngle));
                w.turnAt.add(w.length);
            } else if (pick != straight) {
                break;
            }
            int[] chosen = opts.get(pick);
            c = chosen[0]; ni = chosen[1]; dir = chosen[2];
        }
        return w.length > 150 ? lw : null;
    }

    static double localDist(List<double[]> fine, int fi, double x, double y) {
        double best = Double.MAX_VALUE;
        for (int i = Math.max(0, fi - 40); i < Math.min(fine.size(), fi + 40); i++) {
            double[] p = fine.get(i);
            double d = (p[0] - x) * (p[0] - x) + (p[1] - y) * (p[1] - y);
            if (d < best) best = d;
        }
        return Math.sqrt(best);
    }

    static long usedMem() {
        Runtime rt = Runtime.getRuntime();
        System.gc();
        try { Thread.sleep(20); } catch (InterruptedException ignored) {}
        return rt.totalMemory() - rt.freeMemory();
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
                System.out.println("SET " + p[0] + "=" + p[1]);
            } catch (Exception e) { System.out.println("SET 무시 " + kv + ": " + e); }
        }
    }
}
