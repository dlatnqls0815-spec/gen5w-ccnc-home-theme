package io.github.k8home;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.json.JSONException;
import org.json.JSONObject;

/**
 * Stock weather (Kia Connect) through the same request the navigation uses: the navi broadcasts
 * request_weather_from_navi (NativeCall VIT_REQ_WEATHER_INFO) and the weather side answers with
 * response_weather_to_navi (NaviETCReceiver): navi_result (boolean), navi_temp (double),
 * navi_weathertype, navi_sunrise / navi_sunset (text), navi_precipitation (int).
 */
final class StockWeather {
    private static final String TAG = "K8StockWeather";
    static final String REQUEST = "com.hkmc.intent.action.request_weather_from_navi";
    static final String RESPONSE = "com.hkmc.intent.action.response_weather_to_navi";
    private static final String EXTRA = "com.hkmc.extras.weather.navi_";
    // Stock split screen also listens to these when the Kia Connect weather cannot be fetched.
    static final String UNAVAILABLE = "com.hkmc.intent.action.weather_info_unavailable";
    static final String UPDATE_ERROR = "com.hkmc.intent.action.weather_update_error";
    private static final long REFRESH_MS = 20 * 60 * 1000;

    private final Context app;
    private final Runnable changed;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private volatile JSONObject latest = new JSONObject();
    /** 1.0.8: 마지막으로 순정 날씨 방송(응답·실패)을 받은 시각과 종류(진단 로그용). */
    private volatile long lastEventAt;
    private volatile String lastEvent = "";
    private boolean started;

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (UNAVAILABLE.equals(intent.getAction()) || UPDATE_ERROR.equals(intent.getAction())) {
                // Keep the last good values; only mark that the latest update failed.
                JSONObject next;
                try {
                    next = new JSONObject(latest.toString());
                    next.put("error", UNAVAILABLE.equals(intent.getAction()) ? "unavailable" : "update");
                } catch (JSONException ignored) {
                    return;
                }
                Log.i(TAG, "weather " + intent.getAction());
                latest = next;
                lastEvent = UNAVAILABLE.equals(intent.getAction()) ? "unavailable" : "update-error";
                lastEventAt = System.currentTimeMillis();
                changed.run();
                return;
            }
            Bundle data = intent.getExtras();
            if (data == null) return;
            JSONObject next = new JSONObject();
            try {
                Object result = data.get(EXTRA + "result");
                next.put("ok", result instanceof Boolean ? (Boolean) result : !"0".equals(String.valueOf(result)));
                put(next, "temp", data.get(EXTRA + "temp"));
                put(next, "type", data.get(EXTRA + "weathertype"));
                put(next, "sunrise", data.get(EXTRA + "sunrise"));
                put(next, "sunset", data.get(EXTRA + "sunset"));
                put(next, "rain", data.get(EXTRA + "precipitation"));
                next.put("at", System.currentTimeMillis());
            } catch (JSONException ignored) { }
            Log.i(TAG, "weather " + next + " keys=" + data.keySet());
            latest = next;
            lastEvent = "response";
            lastEventAt = System.currentTimeMillis();
            changed.run();
        }
    };

    private final Runnable refresh = new Runnable() {
        @Override public void run() {
            if (!started) return;
            try {
                app.sendBroadcast(new Intent(REQUEST));
            } catch (RuntimeException failure) {
                Log.w(TAG, "weather request refused", failure);
            }
            handler.postDelayed(this, REFRESH_MS);
        }
    };

    StockWeather(Context context, Runnable changed) {
        this.app = context.getApplicationContext();
        this.changed = changed;
    }

    void start() {
        if (started) return;
        started = true;
        IntentFilter filter = new IntentFilter(RESPONSE);
        filter.addAction(UNAVAILABLE);
        filter.addAction(UPDATE_ERROR);
        app.registerReceiver(receiver, filter);
        handler.post(refresh);
    }

    void stop() {
        if (!started) return;
        started = false;
        handler.removeCallbacks(refresh);
        try {
            app.unregisterReceiver(receiver);
        } catch (IllegalArgumentException ignored) { }
    }

    JSONObject snapshot() {
        return latest;
    }

    /** 1.0.8: 진단 로그 저장 직전에 지금 날씨를 한 번 더 묻는다(평소엔 20분마다라 로그 버퍼 1~3분에 거의 안 남음). */
    void requestNow() {
        try {
            app.sendBroadcast(new Intent(REQUEST));
        } catch (RuntimeException failure) {
            Log.w(TAG, "weather request refused", failure);
        }
    }

    long lastEventAt() {
        return lastEventAt;
    }

    String lastEvent() {
        return lastEvent;
    }

    private static void put(JSONObject target, String key, Object value) throws JSONException {
        if (value instanceof Number || value instanceof Boolean) target.put(key, value);
        else if (value != null && !value.toString().trim().isEmpty()) target.put(key, value.toString().trim());
    }
}
