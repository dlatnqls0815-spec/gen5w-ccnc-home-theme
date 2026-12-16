package io.github.k8home;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import org.json.JSONObject;

/** Test the production renderers with deterministic, read-only input on KitKat. */
public final class RenderCheck {
    private static final VehicleRenderer vehicle = new VehicleRenderer();
    private static final MyDriveRenderer drive = new MyDriveRenderer();
    private static final Bitmap frame = Bitmap.createBitmap(616, 602, Bitmap.Config.RGB_565);
    private static final Canvas canvas = new Canvas(frame);

    private static void draw(boolean car, JSONObject data, boolean night, String lang) {
        frame.eraseColor(night ? 0xff1b1a1b : 0xff686765);
        canvas.save();
        canvas.scale(616f / 783f, 602f / 765f);
        if (car) vehicle.draw(canvas, data, night, lang);
        else drive.draw(canvas, data, night, lang);
        canvas.restore();
    }

    public static void main(String[] args) throws Exception {
        String base = "{conn:true,loaded:true,door:[0,0,0,0],win:[0,0,0,0],lamp:[0,0,0],brake:0,trip:0,tmin:0,pedal:0,kmh:40}";
        String[] changes = {"{door:[1,0,0,0]}","{win:[0,1,0,0]}","{lamp:[0,0,1]}","{lamp:[0,0,2]}","{brake:1}","{pedal:31}"};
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
        System.out.println("PASS " + checks);
    }
}
