package io.github.k8home;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import org.json.JSONObject;

/** Test the production renderers with deterministic, read-only input on KitKat. */
public final class RenderCheck {
    private static final VehicleRenderer vehicle = new VehicleRenderer();
    private static final MyDriveRenderer drive = new MyDriveRenderer();
    private static Bitmap frame;
    private static Canvas canvas;

    private static void draw(boolean car, JSONObject data, boolean night, String lang) {
        frame.eraseColor(night ? 0xff1b1a1b : 0xff686765);
        canvas.save();
        float scale = frame.getWidth() / 783f;
        boolean wide = frame.getWidth() == 616;
        float extra = wide ? 0f : 602f / scale - 765f;
        canvas.scale(scale, wide ? 602f / 765f : scale);
        if (car) vehicle.draw(canvas, data, night, lang, extra);
        else drive.draw(canvas, data, night, lang, extra);
        canvas.restore();
    }

    public static void main(String[] args) throws Exception {
        for (int width : new int[]{616, 540, 522}) {
            frame = Bitmap.createBitmap(width, 602, Bitmap.Config.RGB_565);
            canvas = new Canvas(frame);
            test();
            frame.recycle();
        }
    }

    private static void test() throws Exception {
        String base = "{conn:true,loaded:true,door:[0,0,0,0],win:[0,0,0,0],lamp:[0,0,0],brake:0,trip:0,tmin:0,pedal:0,kmh:40}";
        String[] changes = {"{door:[1,0,0,0]}","{win:[0,1,0,0]}","{lamp:[0,0,1]}","{lamp:[0,0,2]}","{brake:1}","{tpmsWarn:[0,0,1,0]}","{pedal:31}"};
        int checks = 0;
        for (String lang : new String[]{"ko","en","es"}) for (boolean night : new boolean[]{true,false}) {
            for (String change : changes) {
                boolean car = !change.contains("pedal");
                JSONObject data = new JSONObject(base);
                draw(car, data, night, lang);
                Bitmap before = frame.copy(Bitmap.Config.RGB_565, false);
                JSONObject delta = new JSONObject(change);
                String key = delta.keys().next().toString();
                data.put(key, delta.get(key));
                draw(car, data, night, lang);
                if (frame.sameAs(before)) throw new AssertionError("no change " + change);
                draw(car, new JSONObject(base), night, lang);
                if (!frame.sameAs(before)) throw new AssertionError("stale pixels " + change);
                before.recycle();
                checks++;
            }
        }
        for (boolean car : new boolean[]{true,false}) {
            draw(car, new JSONObject(base), true, "ko");
            String file = "/data/local/tmp/k8-render-" + (car ? "vehicle" : "drive") + frame.getWidth() + ".png";
            try (java.io.FileOutputStream out = new java.io.FileOutputStream(file)) {
                frame.compress(Bitmap.CompressFormat.PNG, 100, out);
            }
        }
        System.out.println("PASS " + checks + " width=" + frame.getWidth());
    }
}
