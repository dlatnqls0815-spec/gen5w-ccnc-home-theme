package io.github.k8home;

import android.content.Context;
import android.os.Handler;
import android.os.HandlerThread;
import android.util.Log;

import java.lang.reflect.Method;

/**
 * 차량 속도(km/h, 계기판과 같은 차속). 순정 자동차 라이브러리를 반사로 읽는다(쓰기 없음).
 * 1순위 CAN 차속 com.hkmc.bcm.BCMManager.getSpeed_KMHUnit()(2026-12-05): 순정 내비가 0.25초마다 읽는 값.
 *   실차 12-03 주행 로그 783건: 값은 늘 계기판 표시 속도의 정확히 2배(0.5km/h 단위 원시값, 내비 ClusterSpeed = 값/2,
 *   VehicleSpeed = 반올림). 그래서 /2 후 반올림하면 계기판과 같다.
 * 2순위 com.hkmc.micom.VehicleInfoManager.getVehicleSpeed()(마이컴 SYS_SPEED_M): 같은 로그에서 계기판의 약 0.94배
 *   (늘 4~7km/h 낮음 — GPS 처럼 실제 속도 쪽)이고 바뀔 때만 와서 최대 4.8초 늦었다. 예전(test121~)엔 이것을 1순위로 썼다.
 * 3순위 com.hkmc.tmu.TMUManager.getCarSpeed()(주행 중에도 0 이 찍힌 적 있음).
 * 바인더 호출은 전용 작업 스레드에서만 한다. 실패하면 -1.
 */
final class VehicleSpeed {
    private static final String TAG = "K8VehicleSpeed";
    private static Handler worker;

    private final Context app;
    private Object bcm, micom, tmu;
    private Method bcmSpeed, micomSpeed, tmuSpeed;
    private boolean bcmFailed, micomFailed, tmuFailed, logged;
    /** CAN 원시값 → km/h 나눗수. 실차는 2. 다른 펌웨어가 km/h 그대로 줄 때를 대비해 주행 중 마이컴 값과 한 번 비교해 정한다(0 = 아직). */
    private int bcmScale;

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
        String source = "can";
        double raw = readCan();
        if (raw >= 0) {
            if (bcmScale == 0 && raw >= 60) calibrate(raw);   // 계기판 30km/h 이상에서 한 번
            v = valid(Math.round(raw / (bcmScale == 0 ? 2 : bcmScale)));
        }
        if (v < 0) source = "micom";
        if (v < 0 && !micomFailed) {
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

    /** BCMManager.getSpeed_KMHUnit() 원시값(0 이상), 못 읽으면 -1. */
    private double readCan() {
        if (bcmFailed) return -1;
        try {
            if (bcm == null) {
                Class<?> api = Class.forName("com.hkmc.bcm.BCMManager");
                java.lang.reflect.Constructor<?> ctor = api.getDeclaredConstructor(Context.class);
                ctor.setAccessible(true);
                bcm = ctor.newInstance(app);
                bcmSpeed = api.getMethod("getSpeed_KMHUnit");
            }
            Object value = bcmSpeed.invoke(bcm);
            if (!(value instanceof Number)) return -1;
            double raw = ((Number) value).doubleValue();
            return raw >= 0 && raw <= 640 ? raw : -1;
        } catch (Exception | LinkageError e) {
            bcmFailed = true;
            Log.w(TAG, "BCMManager speed unavailable: " + e);
            return -1;
        }
    }

    /** 주행 중 CAN 원시값과 마이컴 차속(계기판의 약 0.94배)을 한 번 비교해 나눗수를 정한다. 실차: 원시/마이컴 ≈ 2.1 → 2. */
    private void calibrate(double raw) {
        if (micomFailed) { bcmScale = 2; return; }
        int saved = -1;
        try {
            if (micom == null) {
                Class<?> api = Class.forName("com.hkmc.micom.VehicleInfoManager");
                java.lang.reflect.Constructor<?> ctor = api.getDeclaredConstructor(Context.class);
                ctor.setAccessible(true);
                micom = ctor.newInstance(app);
                micomSpeed = api.getMethod("getVehicleSpeed");
            }
            saved = valid(micomSpeed.invoke(micom));
        } catch (Exception | LinkageError e) {
            micomFailed = true;
        }
        if (micomFailed) { bcmScale = 2; return; }
        if (saved < 25) return;   // 마이컴이 아직 낮거나 0: 다음에 다시
        bcmScale = raw / saved > 1.5 ? 2 : 1;
        Log.i(TAG, "can speed scale " + bcmScale + " (raw " + raw + ", micom " + saved + ")");
    }

    private static int valid(Object value) {
        if (!(value instanceof Number)) return -1;
        int v = ((Number) value).intValue();
        return v >= 0 && v <= 300 ? v : -1;
    }
}
