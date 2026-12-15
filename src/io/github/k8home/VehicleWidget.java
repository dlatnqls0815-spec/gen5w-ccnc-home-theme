package io.github.k8home;

import org.json.JSONException;
import org.json.JSONObject;

/**
 * 1.0.42: HMG 분할 위젯 '차량 상태'(문·창문·선루프·트렁크·주차 브레이크·등화·주행 가능 거리·이번 주행).
 * 차체 값은 StockBody(BCM 알림·getter, 읽기 전용), 주행 가능 거리·연비는 StockHybrid. 터치 칸은 없다.
 * 값 해석(열림 개수·문구·모름 '–')은 split_panel.html 의 renderVehicle 이 한다. 바뀐 값이 있을 때만 화면에 보낸다.
 */
public final class VehicleWidget extends SplitWidget {
    private StockBody body;
    private StockHybrid hybrid;
    private String sent;

    @Override String page() { return "vehicle"; }
    // 값이 바뀔 때 requestDraw 로 바로 그린다. 평소 확인 간격은 1초면 충분.
    @Override long pollIntervalMs() { return 1000; }

    private final Runnable changed = new Runnable() {
        @Override public void run() {
            ui.post(new Runnable() {
                @Override public void run() { update(); }
            });
        }
    };

    @Override void startData() {
        sent = null;
        body = new StockBody(this, changed);
        hybrid = new StockHybrid(this, changed);
        body.start();
        hybrid.start();
        update();
    }

    private void update() {
        if (body == null) return;
        JSONObject o = body.snapshot();
        try {
            JSONObject hy = hybrid == null ? null : hybrid.snapshot();
            if (hy != null) {
                JSONObject pick = new JSONObject();
                copy(hy, pick, "totalRange");
                copy(hy, pick, "avgFuel");
                copy(hy, pick, "instFuel");
                o.put("hy", pick);
            }
        } catch (JSONException ignored) { }
        String json = o.toString();
        if (json.equals(sent)) return;
        sent = json;
        js("vehicle(" + quote(json) + ")");
        requestDraw(60);
    }

    private static void copy(JSONObject from, JSONObject to, String key) throws JSONException {
        if (from.has(key)) to.put(key, from.opt(key));
    }

    @Override void stopData() {
        if (body != null) body.stop();
        if (hybrid != null) hybrid.stop();
        body = null;
        hybrid = null;
        sent = null;
    }
}
