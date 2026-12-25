package io.github.k8home;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.util.SparseIntArray;

import com.hkmc.hev.HEVListener;
import com.hkmc.hev.HEVManager;

import org.json.JSONException;
import org.json.JSONObject;

/**
 * Read-only hybrid state from the firmware's automotive library (com.hkmc.hev.HEVManager).
 * Only cached getters and the status listener are used; no request or setter is sent.
 * Flag ids come from HEVManager$HEVFlag in automotive.odex. The system mode index is the one the
 * stock split screen draws as an energy flow (RightScreenHome z/a UD table, see docs).
 */
final class StockHybrid {
    private static final String TAG = "K8StockHybrid";
    private static final int[] FLAGS = {
        0x6,  // HEV_SYSTEM_MODE: energy flow state 0..11
        0x19, // DISPLAY_SOC: battery display level
        0x5,  // ELECTRIC_MOTOR_USAGE
        0x1,  // AVG_FCU: 평균 연비의 '단위'(0 km/L, 1 L/100km, 2 mpg, 3 mpg 영국)
        0x2,  // AVG_FCI: 평균 연비 값 x10, 1023 = 아직 없음(출발 직후)
        0x8,  // ECO_LEVEL
        0x1a, // HEV_RDY
        0xa,  // GAS_DTE
        0xb,  // TOTAL_DTE
    };
    private static final String[] KEYS = {
        "mode", "soc", "motorUse", "fuelUnit", "avgFuel", "eco", "ready", "gasRange", "totalRange"
    };

    private final Context app;
    private final Runnable changed;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final SparseIntArray values = new SparseIntArray();
    private volatile Binding binding;
    private final java.util.concurrent.atomic.AtomicInteger sessionSeq = new java.util.concurrent.atomic.AtomicInteger();
    /** Cached arrays the service already holds (no request sent): HEVManager$DrivingHistoryIndex
     *  (0 motor, 1 generator, 2 climate, 3 electrical load), $CO2RdcIndex (0 trip distance, 1 CO2
     *  reduction), $MyDrivingModeIndex (0 eco score, 1 economy state, 2..4 high/normal/low fuel). */
    private volatile int[] history, co2, myDrive;
    private volatile int power = -1;
    private volatile String failure = "";

    StockHybrid(Context context, Runnable changed) {
        this.app = context.getApplicationContext();
        this.changed = changed;
    }

    private static volatile String loggedFailure = "";

    void start() {
        final int seq = sessionSeq.incrementAndGet();
        MediaWork.HANDLER.post(new Runnable() {
            @Override public void run() {
                if (seq != sessionSeq.get() || binding != null) return;
                try {
                    Binding b = new Binding(StockHybrid.this);
                    if (seq != sessionSeq.get()) {
                        try { b.close(); } catch (Throwable ignored) { }
                        return;
                    }
                    binding = b;
                    failure = "";
                    refreshArrays();
                } catch (Throwable error) {
                    binding = null;
                    String now = error.getClass().getSimpleName();
                    if (!now.equals(loggedFailure)) Log.w(TAG, "hybrid service unavailable", error);   // 하이브리드가 아닌 차: 처음 한 번만
                    loggedFailure = now;
                    failure = now;
                }
                main.post(changed);
            }
        });
    }

    void stop() {
        sessionSeq.incrementAndGet();
        MediaWork.HANDLER.post(new Runnable() {
            @Override public void run() {
                Binding b = binding;
                binding = null;
                if (b == null) return;
                try {
                    b.close();
                } catch (Throwable error) {
                    Log.w(TAG, "hybrid listener removal failed", error);
                }
            }
        });
    }

    JSONObject snapshot() {
        JSONObject info = new JSONObject();
        try {
            synchronized (values) {
                for (int i = 0; i < FLAGS.length; i++) {
                    int value = values.get(FLAGS[i], -1);
                    if (value >= 0) info.put(KEYS[i], value);
                }
            }
            // 1.0.163: 예전엔 단위(늘 0)를 평균 연비로, 진짜 평균 연비를 '순간 연비'로 잘못 읽었다. 화면은 km/L x10 만 받는다.
            int fuel = info.optInt("avgFuel", -1);
            if (fuel >= 0) info.put("avgFuel", kmPerLiterX10(fuel, info.optInt("fuelUnit", 0)));
            String err = failure;
            if (!err.isEmpty()) info.put("failure", err);
            putArray(info, "history", history);
            putArray(info, "co2", co2);
            putArray(info, "myDrive", myDrive);
            if (power >= 0) info.put("power", power);
        } catch (JSONException ignored) { }
        return info;
    }

    /** 순정 원값(x10)과 단위 → km/L x10. 값이 없으면 0. */
    static int kmPerLiterX10(int raw, int unit) {
        if (raw <= 0 || raw >= 1023) return 0;
        switch (unit) {
            case 0: return raw;
            case 1: return (int) Math.round(10000.0 / raw);
            case 2: return (int) Math.round(raw / 2.352145);
            case 3: return (int) Math.round(raw / 2.824809);
            default: return 0;
        }
    }

    private static void putArray(JSONObject info, String key, int[] values) throws JSONException {
        if (values == null || values.length == 0) return;
        org.json.JSONArray list = new org.json.JSONArray();
        for (int i = 0; i < Math.min(values.length, 12); i++) list.put(values[i]);
        info.put(key, list);
    }

    private void refreshArrays() {
        Binding current = binding;
        if (current == null) return;
        try {
            history = current.manager.getDrivingHistory();
            co2 = current.manager.getCO2Rdc();
            myDrive = current.manager.getMyDrivingMode();
            power = current.manager.getPwrConsumption();
        } catch (Throwable error) {
            Log.w(TAG, "hybrid history unavailable: " + error.getClass().getSimpleName());
        }
    }

    private void set(final int flag, final int value) {
        if (value < 0) return;
        boolean diff;
        synchronized (values) {
            diff = values.get(flag, -1) != value;
            if (diff) values.put(flag, value);
        }
        if (!diff) return;
        if (flag == 0x6) {
            // 4개 동기 Binder IPC(getDrivingHistory 등)를 UI 스레드가 아닌 백그라운드에서 실행한다.
            MediaWork.HANDLER.post(new Runnable() {
                @Override public void run() {
                    refreshArrays();
                    main.post(changed);
                }
            });
        } else {
            main.post(changed);
        }
    }

    private static boolean known(int flag) {
        for (int each : FLAGS) if (each == flag) return true;
        return false;
    }

    private static final class Binding {
        private final HEVManager manager;
        private final Receiver receiver;

        Binding(StockHybrid owner) {
            manager = new HEVManager(owner.app);
            synchronized (owner.values) {
                for (int flag : FLAGS) {
                    try {
                        int value = manager.getHEVStatus(flag);
                        if (value >= 0) owner.values.put(flag, value);
                    } catch (RuntimeException ignored) { }
                }
            }
            receiver = new Receiver(owner);
            manager.addListener(receiver);
            Log.i(TAG, "hybrid listener added " + owner.snapshot());
        }

        void close() {
            manager.removeListener(receiver);
        }
    }

    private static final class Receiver extends HEVListener {
        private final StockHybrid owner;

        Receiver(StockHybrid owner) {
            this.owner = owner;
        }

        @Override public void onHEVStatusChanged(int flag, int value) {
            if (!known(flag)) return;
            Log.i(TAG, "status flag=0x" + Integer.toHexString(flag) + " value=" + value);
            owner.set(flag, value);
        }
    }
}
