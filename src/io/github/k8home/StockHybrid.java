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

import java.util.ArrayList;
import java.util.List;

/**
 * Read-only hybrid state from the firmware's automotive library (com.hkmc.hev.HEVManager).
 * Only cached getters and the status listener are used; no request or setter is sent.
 * Flag ids come from HEVManager$HEVFlag in automotive.odex. The system mode index is the one the
 * stock split screen draws as an energy flow (RightScreenHome z/a UD table, see docs).
 *
 * 1.0.168(경량화): HomeActivity·NavBarService·HybridWidget·VehicleWidget 이 각각 HEVManager 와
 * HEVListener 를 따로 생성하던 중복을 프로세스 공용 ref-counted Core 하나로 통합해 바인더 호출과
 * 리스너·스냅샷 생성을 1회로 공유한다.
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

    private static Core shared;

    private static synchronized Core core(Context context) {
        if (shared == null) shared = new Core(context.getApplicationContext());
        return shared;
    }

    private final Core core;
    private final Runnable changed;
    private boolean started;

    StockHybrid(Context context, Runnable changed) {
        this.core = core(context);
        this.changed = changed;
    }

    void start() {
        synchronized (this) {
            if (started) return;
            started = true;
        }
        core.attach(changed);
    }

    void stop() {
        synchronized (this) {
            if (!started) return;
            started = false;
        }
        core.detach(changed);
    }

    JSONObject snapshot() {
        return core.snapshot();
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

    private static boolean known(int flag) {
        for (int each : FLAGS) if (each == flag) return true;
        return false;
    }

    private static final class Core {
        private final Context app;
        private final Handler main = new Handler(Looper.getMainLooper());
        private final SparseIntArray values = new SparseIntArray();
        private final List<Runnable> listeners = new ArrayList<Runnable>(4);
        private final java.util.concurrent.atomic.AtomicInteger sessionSeq = new java.util.concurrent.atomic.AtomicInteger();
        private volatile Binding binding;
        private volatile int[] history, co2, myDrive;
        private volatile int power = -1;
        private volatile String failure = "";
        private volatile String loggedFailure = "";
        private volatile JSONObject cachedSnap;
        private final Runnable notifyAllTask = new Runnable() {
            @Override public void run() {
                List<Runnable> copy;
                synchronized (listeners) {
                    if (listeners.isEmpty()) return;
                    copy = new ArrayList<Runnable>(listeners);
                }
                for (Runnable r : copy) {
                    if (r != null) r.run();
                }
            }
        };

        Core(Context app) {
            this.app = app;
        }

        void attach(final Runnable listener) {
            boolean first;
            synchronized (listeners) {
                first = listeners.isEmpty();
                if (listener != null && !listeners.contains(listener)) listeners.add(listener);
            }
            if (!first) {
                if (listener != null) main.post(listener);
                return;
            }
            final int seq = sessionSeq.incrementAndGet();
            MediaWork.HANDLER.post(new Runnable() {
                @Override public void run() {
                    if (seq != sessionSeq.get() || binding != null) return;
                    try {
                        Binding b = new Binding(Core.this);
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
                        if (!now.equals(loggedFailure)) Log.w(TAG, "hybrid service unavailable", error);
                        loggedFailure = now;
                        failure = now;
                    }
                    cachedSnap = null;
                    postNotify();
                }
            });
        }

        void detach(Runnable listener) {
            boolean empty;
            synchronized (listeners) {
                listeners.remove(listener);
                empty = listeners.isEmpty();
            }
            if (!empty) return;
            sessionSeq.incrementAndGet();
            MediaWork.HANDLER.post(new Runnable() {
                @Override public void run() {
                    synchronized (listeners) {
                        if (!listeners.isEmpty()) return;
                    }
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

        private void postNotify() {
            main.removeCallbacks(notifyAllTask);
            main.post(notifyAllTask);
        }

        JSONObject snapshot() {
            JSONObject cached = cachedSnap;
            if (cached != null) return cached;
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
            cachedSnap = info;
            return info;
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
            cachedSnap = null;
            if (flag == 0x6) {
                MediaWork.HANDLER.post(new Runnable() {
                    @Override public void run() {
                        refreshArrays();
                        cachedSnap = null;
                        postNotify();
                    }
                });
            } else {
                postNotify();
            }
        }
    }

    private static final class Binding {
        private final HEVManager manager;
        private final Receiver receiver;

        Binding(Core owner) {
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
        private final Core owner;

        Receiver(Core owner) {
            this.owner = owner;
        }

        @Override public void onHEVStatusChanged(int flag, int value) {
            if (!known(flag)) return;
            Log.i(TAG, "status flag=0x" + Integer.toHexString(flag) + " value=" + value);
            owner.set(flag, value);
        }
    }
}
