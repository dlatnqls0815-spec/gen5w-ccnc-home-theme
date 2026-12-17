package io.github.k8home;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** run.py --probe tools/map2d_route_sim/RangeProbe.java --pack <전국 지도> */
public final class RangeProbe {
    static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    // 도심 실제 자료에서 그림에 필요한 칸만 쓸 때와 화면 밖 도로도 읽을 때를 비교한다.
    static void compareSeoul(Map2dData d) {
        double x = Map2dData.unitX(126.97588), y = Map2dData.unitY(37.56104);
        double mpu = Map2dData.metersPerUnit(37.56104);
        float heading = 17;
        float ppm = 1.4f;
        int tu = d.tileUnits;
        double half = 776 / (ppm * mpu), ay = y - 130 / (ppm * mpu);
        List<Map2dData.Tile> tiles = new ArrayList<Map2dData.Tile>();
        for (int i = (int) ((x - half) / tu); i <= (int) ((x + half) / tu); ++i)
            for (int j = (int) ((ay - half) / tu); j <= (int) ((ay + half) / tu); ++j)
                tiles.add(d.load(i, j));
        Map2dRoute.Turn[] turns = {
            new Map2dRoute.Turn(MapMotionView.TURN_RIGHT, 1029, "종로", 0),
            new Map2dRoute.Turn(MapMotionView.TURN_LEFT, 507, "우정국로", 90),
            new Map2dRoute.Turn(MapMotionView.TURN_DEST, 150, "", -1)
        };
        for (int pass = 0; pass < 2; ++pass) {
            if (pass == 1) Map2dRoute.extendTiles(d, tiles, null, x, y, mpu, heading, ppm, turns);
            Map2dRoute.Graph g = Map2dRoute.build(tiles);
            g.nodes.clear();
            int limit = pass == 0 ? 1400 : Map2dRoute.rangeMeters(ppm);
            Map2dRoute.Result line = null;
            long start = 0;
            for (int k = -300; k < 1000; ++k) {
                if (k == 0) start = System.nanoTime();
                line = Map2dRoute.trace(g, x, y, heading, mpu, turns, limit, -1, -1);
            }
            long us = (System.nanoTime() - start) / 1000000;
            check(line != null, "세종대로 경로 없음");
            double len = 0;
            for (int i = 2; i < line.pts.length; i += 2)
                len += Math.hypot(line.pts[i] - line.pts[i-2], line.pts[i+1] - line.pts[i-1]) * mpu;
            System.out.println("세종대로 " + tiles.size() + "칸, 도로 " + g.P.length + "개, 선 "
                + Math.round(len) + "m, " + line.stop + ", PC 반복 계산 평균 " + us + "us");
        }
    }

    public static void main(String[] args) {
        Map2dData d = Map2dData.open(new File(args[0]));
        check(d != null, "지도 열기");
        try {
            Map2dRoute.Graph g = new Map2dRoute.Graph();
            g.add(new int[] {0, 5000, 0, 0}, 2, false, "시험로");
            Map2dRoute.Turn[] ahead = { new Map2dRoute.Turn(MapMotionView.TURN_RIGHT, 4500, "", -1) };
            int expected = 0;
            for (float ppm : new float[] {2f, 1.4f, 0.95f}) {
                expected += 1000;
                int limit = Map2dRoute.rangeMeters(ppm);
                Map2dRoute.Result r = Map2dRoute.trace(g, 0, 4800, 0, 1, ahead, limit, -1, -1);
                check(r != null && -r.pts[r.pts.length - 1] == expected && limit == expected, "거리 상한");
            }
            // 상한 10m 밖 교차로가 탐색 여유 범위에 들어와도 선을 더 그리지 않는다.
            Map2dRoute.Graph near = new Map2dRoute.Graph();
            near.add(new int[] {0, 1200, 0, 90, 0, 0}, 2, false, "");
            near.add(new int[] {0, 90, 200, 90}, 2, false, "");
            Map2dRoute.Turn[] turn = {new Map2dRoute.Turn(MapMotionView.TURN_RIGHT, 999, "", -1)};
            Map2dRoute.Result limited = Map2dRoute.trace(near, 0, 1100, 0, 1, turn, 1000, -1, -1);
            check(limited != null && limited.turnPt < 0 && -limited.pts[limited.pts.length - 1] <= 1000, "경계 밖 회전");
            int tu = d.tileUnits;
            int tx = (int) (Map2dData.unitX(126.978) / tu), ty = (int) (Map2dData.unitY(37.566) / tu);
            double x = (tx + .5) * tu, y = (ty + .5) * tu, mpu = Map2dData.metersPerUnit(37.566);
            Map2dData.Tile center = d.load(tx, ty);
            List<Map2dData.Tile> tiles = new ArrayList<Map2dData.Tile>();
            tiles.add(center);
            Map2dRoute.extendTiles(d, tiles, null, x, y, mpu, 0, .95f, null);
            check(tiles.size() == 1, "길안내 꺼짐");
            Map2dRoute.extendTiles(d, tiles, null, x, y, mpu, 0, .95f, ahead);
            check(tiles.size() >= 4 && tiles.size() <= Map2dRoute.EXTRA_TILES + 1, "전방 3km");
            int roads = 0;
            for (Map2dData.Tile t : tiles) {
                if (t == center) continue;
                Map2dData.Tile full = d.load(t.x, t.y);
                check(Arrays.equals(t.roadId, full.roadId) && Arrays.deepEquals(t.roadPts, full.roadPts)
                    && Arrays.equals(t.roadClass, full.roadClass) && Arrays.equals(t.roadFlags, full.roadFlags), "도로 일치");
                for (int i = 0; i < full.roadId.length; ++i)
                    check(full.name(full.roadName[i]).equals(t.name(t.roadName[i])), "도로명");
                check(t.areaKind.length + t.labelName.length + t.buildingName.length == 0, "도로만 읽기");
                roads += t.roadId.length;
            }
            check(roads > 0, "빈 지도");
            List<Map2dData.Tile> replay = new ArrayList<Map2dData.Tile>();
            replay.add(center);
            Map2dRoute.extendTiles(d, replay, tiles, x, y, mpu, 0, .95f, ahead);
            check(replay.equals(tiles), "같은 칸 재사용");
            Map2dRoute.Turn[] bent = {turn[0], ahead[0]};
            replay.clear();
            replay.add(center);
            Map2dRoute.extendTiles(d, replay, tiles, x, y, mpu, 0, .95f, bent);
            boolean east = false;
            for (Map2dData.Tile t : replay) if (t.x > tx && t.y < ty) east = true;
            check(east, "우회전 후 미리 읽기");
            compareSeoul(d);
            System.out.println("통과: 1/2/3km, 경계, 우회전, 재사용, 도로 " + roads + "개 대조");
        } finally {
            d.close();
        }
    }
}
