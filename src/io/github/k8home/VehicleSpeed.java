package io.github.k8home;

import android.content.Context;
import android.os.Handler;
import android.os.HandlerThread;
import android.util.Log;

import java.lang.reflect.Method;

/**
 * 차량 속도(km/h, 계기판과 같은 차속). 순정 자동차 라이브러리를 반사로 읽는다(쓰기 없음).
 * 1순위 com.hkmc.micom.VehicleInfoManager.getVehicleSpeed()(마이컴 차속, 순정 라디오 앱도 같은 값을 읽는다),
 * 안 되면 com.hkmc.tmu.TMUManager.getCarSpeed()(StockVehicle 이 실차에서 13~36 등 값을 받은 것).
 * 바인더 호출은 전용 작업 스레드에서만 한다. 실패하면 -1.
 */
final class VehicleSpeed {
    private static final String TAG = "K8VehicleSpeed";
    private static Handler worker;

    private final Context app;
    private Object micom, tmu;
    private Method micomSpeed, tmuSpeed;
    private boolean micomFailed, tmuFailed, logged;

    VehicleSpeed(Context context) {
        app = context.getApplicationContext();
    }

    static synchronized Handler worker() {
        if (worker == null) {
            HandlerThread thread = new HandlerThread("k8home-speed");
            thread.start();
            worker = new Handler(thread.getLooper());
        }
        return worker;
    }

    /** 작업 스레드에서만 부른다. km/h(0~300), 모르면 -1. */
    int read() {
        int v = -1;
        String source = "micom";
        if (!micomFailed) {
            try {
                if (micom == null) {
                    Class<?> api = Class.forName("com.hkmc.micom.VehicleInfoManager");
                    java.lang.reflect.Constructor<?> ctor = api.getDeclaredConstructor(Context.class);
                    ctor.setAccessible(true);
                    micom = ctor.newInstance(app);
                    micomSpeed = api.getMethod("getVehicleSpeed");
                }
                v = valid(micomSpeed.invoke(micom));
            } catch (Exception | LinkageError e) {
                micomFailed = true;
                Log.w(TAG, "VehicleInfoManager speed unavailable: " + e);
            }
        }
        if (v < 0 && !tmuFailed) {
            source = "tmu";
            try {
                if (tmu == null) {
                    Class<?> api = Class.forName("com.hkmc.tmu.TMUManager");
                    java.lang.reflect.Constructor<?> ctor = api.getDeclaredConstructor(Context.class);
                    ctor.setAccessible(true);
                    tmu = ctor.newInstance(app);
                    tmuSpeed = api.getMethod("getCarSpeed");
                }
                v = valid(tmuSpeed.invoke(tmu));
            } catch (Exception | LinkageError e) {
                tmuFailed = true;
                Log.w(TAG, "TMUManager speed unavailable: " + e);
            }
        }
        if (!logged && v >= 0) {
            logged = true;
            Log.i(TAG, "vehicle speed source " + source + " = " + v);
        }
        return v;
    }

    private static int valid(Object value) {
        if (!(value instanceof Number)) return -1;
        int v = ((Number) value).intValue();
        return v >= 0 && v <= 300 ? v : -1;
    }
}
