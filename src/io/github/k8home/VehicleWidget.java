package io.github.k8home;

import android.graphics.Canvas;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * 1.0.50: HMG 분할 위젯 '차량 상태'(네이티브 Canvas + 4분할 직송 RemoteViews).
 * WebView·JPEG·디스크 I/O 없이 변경 즉시 ~10ms 내 화면에 반영된다.
 */
public final class VehicleWidget extends NativeSplitWidget {
    private StockBody body;
    private StockHybrid hybrid;
    private final VehicleRenderer renderer = new VehicleRenderer();
    private volatile JSONObject latest;
    private String lastSig;

    @Override String page() { return "vehicle"; }

    private final Runnable changed = new Runnable() {
        @Override public void run() { update(); }
    };

    @Override void onOpen() {
        lastSig = null;
        if (isDemo()) {
            try {
                latest = new JSONObject("{\"conn\":true,\"door\":[0,0,0,0],\"trunk\":0,\"hood\":0,"
                        + "\"win\":[0,0,0,0],\"sunroof\":0,\"park\":1,"
                        + "\"lamp\":[1,0,1,0,0,0],\"tail\":1,\"brake\":1,\"tpmsWarn\":[0,0,0,0],\"tireSeen\":true,"
                        + "\"fuel\":62,\"trip\":28.4,\"odo\":12345,\"tmin\":42,"
                        + "\"hy\":{\"ready\":1,\"mode\":2,\"totalRange\":540,\"avgFuel\":158}}");
            } catch (JSONException ignored) { }
        }
    }

    @Override void startData() {
        lastSig = null;
        body = new StockBody(this, changed);
        hybrid = new StockHybrid(this, changed);
        body.start();
        hybrid.start();
        update();
    }

    private synchronized void update() {
        StockBody b = body;
        if (b == null) return;
        JSONObject o = b.snapshot();
        try {
            StockHybrid h = hybrid;
            JSONObject hy = h == null ? null : h.snapshot();
            if (hy != null) {
                JSONObject pick = new JSONObject();
                copy(hy, pick, "mode");
                copy(hy, pick, "ready");
                copy(hy, pick, "totalRange");
                copy(hy, pick, "avgFuel");
                copy(hy, pick, "socPercent");
                copy(hy, pick, "evRange");
                copy(hy, pick, "rangeUnit");
                copy(hy, pick, "isEv");
                copy(hy, pick, "chargeState");
                copy(hy, pick, "chargeRemMin");
                o.put("hy", pick);
            }
        } catch (JSONException ignored) { }
        String sig = o.toString();
        if (sig.equals(lastSig)) return;
        lastSig = sig;
        latest = o;
        invalidateFrame();
    }

    @Override void render(Canvas canvas, boolean dark, float extra) {
        renderer.draw(canvas, latest, dark, language(), extra);
    }

    private static void copy(JSONObject from, JSONObject to, String key) throws JSONException {
        if (from.has(key)) to.put(key, from.opt(key));
    }

    @Override void stopData() {
        if (body != null) body.stop();
        if (hybrid != null) hybrid.stop();
        body = null;
        hybrid = null;
        lastSig = null;
    }
}
