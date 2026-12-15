package io.github.k8home;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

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
    /**
     * 1.0.24: 기아 커넥트 상세 날씨. 텔레매틱스가 순정 날씨 앱(WeatherReceiver)에 보내는 방송을 같이 받는다
     * (ClimateService·FavoriteSongService·LightService 도 동적 수신기로 받음, 권한 없음 확인 2026-12-12).
     * extra "ReadAndSaveWeatherParcelable" = automotive.jar 의 ReadAndSaveWeatherInfoList 목록 → 반사로 읽는다.
     * 언제 올지 모르므로 마지막 값을 설정에 저장해 두고 분할 칸을 다시 열면 바로 보여 준다.
     */
    static final String DETAIL = "res_weather_info_from_cds_to_tmu";
    private static final String DETAIL_EXTRA = "ReadAndSaveWeatherParcelable";
    private static final String PREF_DETAIL = "stock-weather-detail";

    private final Context app;
    private final Runnable changed;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private volatile JSONObject latest = new JSONObject();
    /** 1.0.8: 마지막으로 순정 날씨 방송(응답·실패)을 받은 시각과 종류(진단 로그용). */
    private volatile long lastEventAt;
    private volatile String lastEvent = "";
    private volatile JSONObject detail;
    private boolean started;

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (DETAIL.equals(intent.getAction())) {
                JSONObject next = readDetail(intent);
                if (next == null) return;
                detail = next;
                try {
                    ThemePrefs.of(app).edit().putString(PREF_DETAIL, next.toString()).apply();
                } catch (RuntimeException ignored) { }
                lastEvent = "detail";
                lastEventAt = System.currentTimeMillis();
                changed.run();
                return;
            }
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
        try {
            String saved = ThemePrefs.of(app).getString(PREF_DETAIL, null);
            if (saved != null) detail = new JSONObject(saved);
        } catch (JSONException | RuntimeException ignored) { }
    }

    void start() {
        if (started) return;
        started = true;
        IntentFilter filter = new IntentFilter(RESPONSE);
        filter.addAction(UNAVAILABLE);
        filter.addAction(UPDATE_ERROR);
        filter.addAction(DETAIL);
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
        JSONObject more = detail;
        if (more == null) return latest;
        try {
            JSONObject out = new JSONObject(latest.toString());
            out.put("detail", more);
            return out;
        } catch (JSONException ignored) {
            return latest;
        }
    }

    /** 순정 상세 날씨 목록의 첫 항목(현재 위치)을 JSON 으로. 클래스가 없거나 모양이 다르면 null. */
    static JSONObject readDetail(Intent intent) {
        try {
            intent.setExtrasClassLoader(StockWeather.class.getClassLoader());
            ArrayList<android.os.Parcelable> list = intent.getParcelableArrayListExtra(DETAIL_EXTRA);
            if (list == null || list.isEmpty()) return null;
            Object info = first(call(list.get(0), "getmReadAndSaveWeatherInfoList"));
            if (info == null) return null;
            JSONObject d = new JSONObject();
            put(d, "loc", call(info, "getCurrentLocTitle"));
            put(d, "err", call(info, "getErrorCode"));
            Object presentList = call(info, "getmReadAndSavePresentWeatherInfoList");
            Object now = first(presentList);
            // 1.0.40: 순정 분할 날씨의 '3시간 후 · 6시간 후'. 현재 날씨 목록에 indexTime 0·3·6 항목이 같이 온다
            // (실차 RequestWeatherInfoMgr 응답 todayWeather 2026-12-01). 시각을 모르는 항목은 목록 순서(1번=3h, 2번=6h).
            if (presentList instanceof List) {
                List<?> items = (List<?>) presentList;
                JSONArray hr = new JSONArray();
                for (int i = 0; i < items.size() && i < 4; i++) {
                    Object p = items.get(i);
                    if (p == null) continue;
                    Object idx = call(p, "getIndexTime");
                    int h = idx instanceof Number ? ((Number) idx).intValue() : i * 3;
                    if (h <= 0 || h > 24) continue;
                    JSONObject o = new JSONObject();
                    o.put("h", h);
                    put(o, "icon", call(p, "getIcon"));
                    put(o, "temp", call(p, "getValue"));
                    put(o, "pop", call(p, "getRainfallProbability"));
                    put(o, "rain", call(p, "getRainfallAmount"));
                    put(o, "snow", call(p, "getSnowfallAmount"));
                    put(o, "dn", call(p, "getDayNight"));
                    hr.put(o);
                }
                if (hr.length() > 0) d.put("hr", hr);
            }
            if (now != null) {
                put(d, "icon", call(now, "getIcon"));
                put(d, "temp", call(now, "getValue"));
                put(d, "unit", call(now, "getUnit"));
                put(d, "hum", call(now, "getHumidity"));
                put(d, "dust", call(now, "getFindDust"));
                put(d, "ufp", call(now, "getUltrafineParticle"));
                put(d, "pop", call(now, "getRainfallProbability"));
                put(d, "wind", call(now, "getWindspeed"));
                put(d, "rise", call(now, "getSunriseTime"));
                put(d, "set", call(now, "getSunsetTime"));
                put(d, "dn", call(now, "getDayNight"));
                put(d, "time", call(now, "getWeatherTime"));
            }
            Object fcList = call(info, "getmReadAndSaveForecastWeatherInfoList");
            if (fcList instanceof List) {
                JSONArray fc = new JSONArray();
                List<?> items = (List<?>) fcList;
                for (int i = 0; i < items.size() && i < 3; i++) {
                    Object f = items.get(i);
                    if (f == null) continue;
                    JSONObject o = new JSONObject();
                    put(o, "icon", call(f, "getIcon"));
                    put(o, "hi", call(f, "getValueMaxTemp"));
                    put(o, "lo", call(f, "getValueMinTemp"));
                    put(o, "pop", call(f, "getRainfallproability"));
                    put(o, "time", call(f, "getWeatherTime"));
                    fc.put(o);
                }
                d.put("fc", fc);
            }
            d.put("at", System.currentTimeMillis());
            Log.i(TAG, "weather detail " + d);
            return d;
        } catch (Throwable failure) {
            Log.w(TAG, "weather detail unreadable", failure);
            return null;
        }
    }

    private static Object call(Object target, String name) {
        if (target == null) return null;
        try {
            Method method = target.getClass().getMethod(name);
            return method.invoke(target);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Object first(Object value) {
        return value instanceof List && !((List<?>) value).isEmpty() ? ((List<?>) value).get(0) : null;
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
