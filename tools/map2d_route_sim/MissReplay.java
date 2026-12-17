package io.github.k8home;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 1.0.67: 차에서 모은 경로선 실패 장면(/sdcard/K8Home/map2d/route-miss.log)을 PC 에서 그대로 다시 계산한다.
 * 줄 꼴: 시각 \t 끝난이유 \t 위도,경도 \t 방향 \t 속도 \t 첫회전m(-1=목록값) \t 종류:m:진입방위:층:이름|...
 * 쓰는 법: adb pull /sdcard/K8Home/map2d/route-miss.log private/vehicle/
 *          python tools/map2d_route_sim/run.py --probe tools/map2d_route_sim/MissReplay.java --pack <지도> private/vehicle/route-miss.log
 * RELAX·FALLBACK 같은 Map2dRoute 설정을 바꿔 가며 몇 장면이 이어지는지 본다.
 */
public final class MissReplay {
    public static void main(String[] args) throws Exception {
        Map2dData data = Map2dData.open(new File(args[0]));
        List<String> lines = Files.readAllLines(new File(args[1]).toPath(), StandardCharsets.UTF_8);
        int n = 0, fixed = 0;
        for (String line : lines) {
            String[] f = line.split("\t", -1);
            if (f.length < 7) continue;
            String[] ll = f[2].split(",");
            double lat = Double.parseDouble(ll[0]), lon = Double.parseDouble(ll[1]);
            float hd = Float.parseFloat(f[3]);
            int firstM = Integer.parseInt(f[5]);
            List<Map2dRoute.Turn> list = new ArrayList<Map2dRoute.Turn>();
            for (String t : f[6].split("\\|")) {
                String[] p = t.split(":", 5);
                if (p.length < 5) continue;
                list.add(new Map2dRoute.Turn(Integer.parseInt(p[0]), Integer.parseInt(p[1]), p[4],
                        Integer.parseInt(p[2]), Integer.parseInt(p[3])));
            }
            if (list.isEmpty()) continue;
            List<Map2dData.Tile> tiles = new ArrayList<Map2dData.Tile>();
            int cx = (int) (Map2dData.unitX(lon) / RouteSim.TILE), cy = (int) (Map2dData.unitY(lat) / RouteSim.TILE);
            for (int x = cx - 2; x <= cx + 2; x++) for (int y = cy - 2; y <= cy + 2; y++) tiles.add(data.load(x, y));
            Map2dRoute.Graph g = Map2dRoute.build(tiles);
            double mpu = Map2dData.metersPerUnit(lat);
            Map2dRoute.Result r = Map2dRoute.trace(g, Map2dData.unitX(lon), Map2dData.unitY(lat), hd, mpu,
                    list.toArray(new Map2dRoute.Turn[0]), 1000, -1, -1, firstM);
            String now = r == null ? "none" : r.stop;
            boolean ok = r != null && !"no-match".equals(r.stopWhy) && !"ambig".equals(r.stopWhy);
            n++;
            if (ok) fixed++;
            System.out.println(String.format(Locale.US, "%s  %-14s → %-14s  %.5f,%.5f hd=%s  %s", f[0], f[1], now, lat, lon, f[3], f[6]));
        }
        System.out.println(String.format(Locale.US, "장면 %d개 중 지금 설정으로 이어지는 것 %d개", n, fixed));
    }
}
