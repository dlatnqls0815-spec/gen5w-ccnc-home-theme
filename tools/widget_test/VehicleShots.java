package io.github.k8home;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import org.json.JSONObject;

/**
 * 1.0.148: 차량 상태 카드를 실제 KitKat Canvas 로 상태별로 그려 PNG 로 남긴다(에뮬레이터 전용, 앱 설치 없음).
 * 사용: python tools/widget_test/vehicle_shots.py [출력 폴더]
 */
public final class VehicleShots {
    private static final String BASE = "{conn:true,door:[0,0,0,0],trunk:0,hood:0,win:[0,0,0,0],sunroof:0,park:0,"
            + "lamp:[0,0,0],tail:0,brake:0,fuel:100,tmin:11,trip:2.1,odo:98194,econ:6.9,hy:{totalRange:818}}";

    public static void main(String[] args) throws Exception {
        String[][] cases = {
            {"off", "{}"},
            {"head-brake", "{lamp:[1,0,1],tail:1,brake:1}"},
            {"high", "{lamp:[1,0,2],tail:1}"},
            {"door-open", "{door:[1,0,0,1],trunk:1,win:[0,1,0,0],lamp:[1,0,1],tail:1}"},
            {"tire-warn", "{tpmsWarn:[0,1,0,0],lamp:[1,0,1],tail:1}"},
            {"tire-none", "{tpmsWarn:[-1,-1,-1,-1]}"},
            {"tire-test-values", "{tire:[36,36,35,35],tireUnit:'psi',tpmsWarn:[0,0,0,0],lamp:[1,0,1],tail:1,brake:1}"},
            {"econ-avg", "{econ:-1,tire:[36,36,35,35],tireUnit:'psi',tpmsWarn:[0,0,0,0],hy:{ready:1,mode:1,totalRange:717,avgFuel:158}}"},
            {"econ-gasoline", "{econ:-1,econNow:12.4,tire:[33,34,33,33],tireUnit:'psi',tpmsWarn:[0,0,0,0],hy:{failure:'IllegalArgumentException'}}"},
            {"econ-none", "{econ:-1,econNow:12.4,hy:{ready:1,mode:1,totalRange:717,avgFuel:0}}"},
            {"tire-test-kpa-warn", "{tire:[250,248,180,246],tireUnit:'kPa',tpmsWarn:[0,0,1,0]}"},
            {"missing", "{door:[-1,-1,-1,-1],win:[-1,-1,-1,-1],trunk:-1,hood:-1,sunroof:-1,lamp:[-1,-1,-1],brake:-1}"},
            {"park", "{park:1,lamp:[1,0,1],tail:1}"},
            // 1.0.167: 공기압 칸 확대 — 단위·저압·언어·전부 열림
            {"tire-psi", "{tire:[36,36,35,35],tireUnit:'psi',tpmsWarn:[0,0,0,0]}"},
            {"tire-kpa", "{tire:[240,248,242,246],tireUnit:'kPa',tpmsWarn:[0,0,0,0]}"},
            {"tire-bar", "{tire:[2.4,2.5,2.4,2.4],tireUnit:'bar',tpmsWarn:[0,0,0,0]}"},
            {"tire-psi-warn", "{tire:[36,36,28,35],tireUnit:'psi',tpmsWarn:[0,0,1,0]}"},
            {"tire-low-only", "{tpmsWarn:[1,0,0,1]}"},
            // 1.0.195: 베뉴 로그 값(공기압 없는 가솔린) / 공기압 받은 적 있는 차의 센서 대기
            {"venue-gasoline", "{econ:-1,econTrip:7.8,econNow:7.7,dte:227,fuel:44,hy:{failure:'IllegalArgumentException'}}"},
            {"tire-asleep-seen", "{tireSeen:true}"},
            {"tire-part", "{tire:[36,-1,35,-1],tireUnit:'psi',tpmsWarn:[0,1,0,-1]}"},
            {"worst-psi", "{door:[1,1,1,1],win:[1,1,1,1],trunk:1,hood:1,sunroof:1,park:1,lamp:[1,0,2],tail:1,brake:1,tire:[36,28,28,35],tireUnit:'psi',tpmsWarn:[0,1,1,0]}"},
            {"worst-kpa", "{door:[1,1,1,1],win:[1,1,1,1],trunk:1,hood:1,sunroof:1,park:1,lamp:[1,0,2],tail:1,brake:1,tire:[240,248,180,246],tireUnit:'kPa',tpmsWarn:[0,0,1,0]}"},
            {"worst-kpa", "{door:[1,1,1,1],win:[1,1,1,1],trunk:1,hood:1,sunroof:1,park:1,lamp:[1,0,2],tail:1,brake:1,tire:[240,248,180,246],tireUnit:'kPa',tpmsWarn:[0,0,1,0]}", "en"},
            {"worst-kpa", "{door:[1,1,1,1],win:[1,1,1,1],trunk:1,hood:1,sunroof:1,park:1,lamp:[1,0,2],tail:1,brake:1,tire:[240,248,180,246],tireUnit:'kPa',tpmsWarn:[0,0,1,0]}", "es"},
            {"worst-low-only", "{door:[1,1,1,1],win:[1,1,1,1],trunk:1,hood:1,sunroof:1,park:1,lamp:[1,0,2],tail:1,brake:1,tpmsWarn:[1,1,1,1]}", "es"},
            {"worst-low-only", "{door:[1,1,1,1],win:[1,1,1,1],trunk:1,hood:1,sunroof:1,park:1,lamp:[1,0,2],tail:1,brake:1,tpmsWarn:[1,1,1,1]}", "en"},
        };
        String dir = args.length > 0 ? args[0] : "/data/local/tmp/k8-vshots";
        new java.io.File(dir).mkdirs();
        // 앱 자산이 없는 시험이라 글꼴을 파일에서 넣는다(에뮬레이터 기본 글꼴에는 한글이 없다).
        for (String[] f : new String[][]{{"cachedRegular", "K8Ui-Regular.ttf"}, {"cachedMedium", "K8Ui-Medium.ttf"}}) {
            java.lang.reflect.Field field = UiFonts.class.getDeclaredField(f[0]);
            field.setAccessible(true);
            field.set(null, android.graphics.Typeface.createFromFile("/data/local/tmp/" + f[1]));
        }
        VehicleRenderer r = new VehicleRenderer();
        for (int width : new int[]{616, 540, 522}) {
            Bitmap frame = Bitmap.createBitmap(width, 602, Bitmap.Config.RGB_565);
            Canvas canvas = new Canvas(frame);
            for (boolean night : new boolean[]{true, false}) {
                for (String[] c : cases) {
                    JSONObject d = new JSONObject(BASE);
                    JSONObject delta = new JSONObject(c[1]);
                    java.util.Iterator<?> it = delta.keys();
                    while (it.hasNext()) { String k = it.next().toString(); d.put(k, delta.get(k)); }
                    frame.eraseColor(night ? 0xff1b1a1b : 0xff686765);
                    canvas.save();
                    float scale = width / 783f;
                    boolean wide = width == 616;
                    float extra = wide ? 0f : 602f / scale - 765f;
                    canvas.scale(scale, wide ? 602f / 765f : scale);
                    String lang = c.length > 2 ? c[2] : "ko";
                    r.draw(canvas, d, night, lang, extra);
                    canvas.restore();
                    String file = dir + "/" + c[0] + (c.length > 2 ? "-" + lang : "") + "-" + (night ? "night" : "day") + "-" + width + ".png";
                    try (java.io.FileOutputStream out = new java.io.FileOutputStream(file)) {
                        frame.compress(Bitmap.CompressFormat.PNG, 100, out);
                    }
                }
            }
            frame.recycle();
        }
        System.out.println("SHOTS_OK " + dir);
    }
}
