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
 *
 * 1.0.168(경량화): HomeActivity·NavBarService·WeatherWidget 이 각각 BroadcastReceiver 와 20분 요청 타이머를
 * 중복 등록하던 구조를 프로세스 공용 ref-counted Core 하나로 통합해 1회 수신·공유한다.
 */
final class StockWeather {
    private static final String TAG = "K8StockWeather";
    static final String REQUEST = "com.hkmc.intent.action.request_weather_from_navi";
    static final String RESPONSE = "com.hkmc.intent.action.response_weather_to_navi";
    private static final String EXTRA = "com.hkmc.extras.weather.navi_";
    static final String UNAVAILABLE = "com.hkmc.intent.action.weather_info_unavailable";
    static final String UPDATE_ERROR = "com.hkmc.intent.action.weather_update_error";
    private static final long REFRESH_MS = 20 * 60 * 1000;
    static final String DETAIL = "res_weather_info_from_cds_to_tmu";
    private static final String DETAIL_EXTRA = "ReadAndSaveWeatherParcelable";
    private static final String PREF_DETAIL = "stock-weather-detail";

    private static Core shared;

    private static synchronized Core core(Context context) {
        if (shared == null) shared = new Core(context.getApplicationContext());
        return shared;
    }

    static synchronized void trimMemory(int level) {
        if (shared != null && level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE) {
            shared.cachedMerged = null;
        }
    }

    /** 응답 시각(at)을 제외한 실제 날씨 값 비교 키: 동일 날씨 재방송 시 중복 갱신을 막는다. */
    static String responseContentKey(JSONObject o) {
        if (o == null) return "";
        return String.valueOf(o.opt("ok")) + "|" + String.valueOf(o.opt("temp")) + "|"
            + String.valueOf(o.opt("type")) + "|" + String.valueOf(o.opt("sunrise")) + "|"
            + String.valueOf(o.opt("sunset")) + "|" + String.valueOf(o.opt("rain"));
    }

    private final Core core;
    private final Runnable changed;
    private boolean started;

    StockWeather(Context context, Runnable changed) {
        this.core = core(context);
        this.changed = changed;
    }

    void start() {
        if (started) return;
        started = true;
        core.attach(changed);
    }

    void stop() {
        if (!started) return;
        started = false;
        core.detach(changed);
    }

    JSONObject snapshot() {
        return core.snapshot();
    }

    void requestNow() {
        core.requestNow();
    }

    long lastEventAt() {
        return core.lastEventAt;
    }

    String lastEvent() {
        return core.lastEvent;
    }

    private static final class Core {
        private final Context app;
        private final Handler handler = new Handler(Looper.getMainLooper());
        private final List<Runnable> listeners = new ArrayList<Runnable>(3);
        private volatile JSONObject latest = new JSONObject();
        private volatile long lastEventAt;
        private volatile String lastEvent = "";
        private volatile JSONObject detail;
        private volatile String lastDetailJson = "";
        private volatile String lastResponseKey = "";
        private volatile JSONObject cachedMerged;
        private boolean started;
        private long lastRequestAt;

        private final BroadcastReceiver receiver = new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent intent) {
                if (intent == null) return;
                if (DETAIL.equals(intent.getAction())) {
                    JSONObject next = readDetail(intent);
                    if (next == null) return;
                    String serialized = next.toString();
                    lastEvent = "detail";
                    lastEventAt = System.currentTimeMillis();
                    if (serialized.equals(lastDetailJson)) return;
                    lastDetailJson = serialized;
                    detail = next;
                    cachedMerged = null;
                    try {
                        ThemePrefs.of(app).edit().putString(PREF_DETAIL, serialized).apply();
                    } catch (RuntimeException ignored) { }
                    notifyListeners();
                    return;
                }
                if (UNAVAILABLE.equals(intent.getAction()) || UPDATE_ERROR.equals(intent.getAction())) {
                    String errVal = UNAVAILABLE.equals(intent.getAction()) ? "unavailable" : "update";
                    lastEvent = UNAVAILABLE.equals(intent.getAction()) ? "unavailable" : "update-error";
                    lastEventAt = System.currentTimeMillis();
                    if (errVal.equals(latest.optString("error", ""))) return;
                    JSONObject next;
                    try {
                        next = new JSONObject(latest.toString());
                        next.put("error", errVal);
                    } catch (JSONException ignored) {
                        return;
                    }
                    Log.i(TAG, "weather " + intent.getAction());
                    latest = next;
                    lastResponseKey = "";
                    cachedMerged = null;
                    notifyListeners();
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
                String key = responseContentKey(next);
                lastEvent = "response";
                lastEventAt = System.currentTimeMillis();
                if (key.equals(lastResponseKey) && latest.optString("error", "").isEmpty()) {
                    return;
                }
                Log.i(TAG, "weather " + next + " keys=" + data.keySet());
                lastResponseKey = key;
                latest = next;
                cachedMerged = null;
                notifyListeners();
            }
        };

        private final Runnable refresh = new Runnable() {
            @Override public void run() {
                if (!started) return;
                requestNow();
                handler.postDelayed(this, REFRESH_MS);
            }
        };

        Core(Context app) {
            this.app = app;
            try {
                String saved = ThemePrefs.of(app).getString(PREF_DETAIL, null);
                if (saved != null) {
                    detail = new JSONObject(saved);
                    lastDetailJson = saved;
                }
            } catch (JSONException | RuntimeException ignored) { }
        }

        private void notifyListeners() {
            List<Runnable> copy;
            synchronized (listeners) {
                copy = new ArrayList<Runnable>(listeners);
            }
            for (Runnable r : copy) {
                if (r != null) r.run();
            }
        }

        void attach(Runnable listener) {
            boolean needStart;
            synchronized (listeners) {
                if (listener != null && !listeners.contains(listener)) listeners.add(listener);
                needStart = !started;
                started = true;
            }
            if (!needStart) return;
            IntentFilter filter = new IntentFilter(RESPONSE);
            filter.addAction(UNAVAILABLE);
            filter.addAction(UPDATE_ERROR);
            filter.addAction(DETAIL);
            app.registerReceiver(receiver, filter);
            long now = android.os.SystemClock.elapsedRealtime();
            if (lastRequestAt == 0 || now - lastRequestAt >= 60_000L) {
                handler.post(refresh);
            } else {
                handler.postDelayed(refresh, Math.max(1000L, REFRESH_MS - (now - lastRequestAt)));
            }
        }

        void detach(Runnable listener) {
            boolean needStop;
            synchronized (listeners) {
                listeners.remove(listener);
                needStop = started && listeners.isEmpty();
                if (needStop) started = false;
            }
            if (!needStop) return;
            handler.removeCallbacks(refresh);
            try {
                app.unregisterReceiver(receiver);
            } catch (IllegalArgumentException ignored) { }
        }

        JSONObject snapshot() {
            JSONObject cached = cachedMerged;
            if (cached != null) return cached;
            JSONObject more = detail;
            if (more == null) return latest;
            try {
                JSONObject out = new JSONObject(latest.toString());
                out.put("detail", more);
                cachedMerged = out;
                return out;
            } catch (JSONException ignored) {
                return latest;
            }
        }

        void requestNow() {
            lastRequestAt = android.os.SystemClock.elapsedRealtime();
            try {
                app.sendBroadcast(new Intent(REQUEST));
            } catch (RuntimeException failure) {
                Log.w(TAG, "weather request refused", failure);
            }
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

    private static void put(JSONObject target, String key, Object value) throws JSONException {
        if (value instanceof Number || value instanceof Boolean) target.put(key, value);
        else if (value != null && !value.toString().trim().isEmpty()) target.put(key, value.toString().trim());
    }
}
