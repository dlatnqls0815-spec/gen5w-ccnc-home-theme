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
    // ccNC for Gen5W (HEVManager$HEVFlag) 전체 읽기 전용 플래그:
    // DISPLAY_SOC(0x19) 는 0.5% 단위(0..200) → 계기판과 동일하게 raw / 2 정수 버림.
    static final int FLAG_AVG_FCU = 0x1;
    static final int FLAG_AVG_FCI = 0x2;
    static final int FLAG_MOTOR_USE = 0x5;
    static final int FLAG_SYSTEM_MODE = 0x6;
    static final int FLAG_CHARGE_STATE = 0x7;
    static final int FLAG_ECO_LEVEL = 0x8;
    static final int FLAG_ELECTRIC_DTE = 0x9;
    static final int FLAG_GAS_DTE = 0xa;
    static final int FLAG_TOTAL_DTE = 0xb;
    static final int FLAG_TRIP_UNIT = 0xc;
    static final int FLAG_CHARGING_REM_TIME = 0x15;
    static final int FLAG_DISPLAY_SOC = 0x19;
    static final int FLAG_HEV_RDY = 0x1a;
    static final int FLAG_STD_CHA = 0x1c;
    static final int FLAG_TARGET_SOC_SLOW = 0x22;
    static final int FLAG_TARGET_SOC_QUICK = 0x23;
    static final int FLAG_FAST_CHARGING = 0x28;
    static final int FLAG_CAPACITY = 0x35;

    private static final int[] FLAGS = {
        FLAG_SYSTEM_MODE,      // 0x6  HEV_SYSTEM_MODE: energy flow state 0..11
        FLAG_DISPLAY_SOC,      // 0x19 DISPLAY_SOC: 0.5% 단위 (0..200)
        FLAG_MOTOR_USE,        // 0x5  ELECTRIC_MOTOR_USAGE
        FLAG_AVG_FCU,          // 0x1  AVG_FCU: 평균 연비 단위(0 km/L, 1 L/100km, 2 mpg, 3 mpg 영국)
        FLAG_AVG_FCI,          // 0x2  AVG_FCI: 평균 연비 값 x10, 1023 = 아직 없음
        FLAG_ECO_LEVEL,        // 0x8  ECO_LEVEL
        FLAG_HEV_RDY,          // 0x1a HEV_RDY
        FLAG_GAS_DTE,          // 0xa  GAS_DTE
        FLAG_TOTAL_DTE,        // 0xb  TOTAL_DTE
        FLAG_ELECTRIC_DTE,     // 0x9  ELECTRIC_DTE (EV/PHEV 전기 주행 가능 거리)
        FLAG_TRIP_UNIT,        // 0xc  TRIP_UNIT (2 = miles)
        FLAG_CHARGE_STATE,     // 0x7  CHARGE_STATE
        FLAG_CHARGING_REM_TIME,// 0x15 CHARGING_REM_TIME (1..6000분 유효)
        FLAG_TARGET_SOC_SLOW,  // 0x22 TARGET_SOC_SLOW (0.5% 단위)
        FLAG_TARGET_SOC_QUICK, // 0x23 TARGET_SOC_QUICK (0.5% 단위)
        FLAG_FAST_CHARGING,    // 0x28 FAST_CHARGING
        FLAG_STD_CHA,          // 0x1c STD_CHA (완속 충전)
        FLAG_CAPACITY,         // 0x35 CAPACITY (500..100000 -> cap * 2 Wh)
    };
    private static final String[] KEYS = {
        "mode", "soc", "motorUse", "fuelUnit", "avgFuel", "eco", "ready", "gasRange", "totalRange",
        "evRange", "tripUnit", "chargeState", "chargeRemMin", "targetSocSlow", "targetSocQuick",
        "fastCharging", "stdCharging", "batteryCapRaw"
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

    /** 순정 DISPLAY_SOC / TARGET_SOC 원값(0.5% 단위, 0..200) → 계기판과 동일한 정수 퍼센트(버림). 범위 밖이면 -1. */
    static int percent(int raw) {
        return (raw >= 0 && raw <= 200) ? (raw / 2) : -1;
    }

    /** 충전 남은 시간(분): 1..6000 유효, 범위 밖이면 -1. */
    static int validChargeRemMin(int raw) {
        return (raw >= 1 && raw <= 6000) ? raw : -1;
    }

    /** 목표 충전량(완속/급속): percent(raw)가 1..99 유효, 범위 밖이면 -1. */
    static int validTargetSoc(int raw) {
        int p = percent(raw);
        return (p >= 1 && p <= 99) ? p : -1;
    }

    /** 배터리 용량(Wh): 500..100000 범위일 때 cap * 2 Wh, 범위 밖이면 -1. */
    static int capacityWh(int raw) {
        return (raw >= 500 && raw <= 100000) ? (raw * 2) : -1;
    }

    // 순정 5W 하드웨어 피처(PackageManager.hasSystemFeature) 기반 파워트레인 판별 캐시:
    // EV(com.hkmc.hardware.ev), PHEV(com.hkmc.hardware.phev), HEV(com.hkmc.hardware.hev).
    static final int HW_UNKNOWN = 0;
    static final int HW_HEV = 1;
    static final int HW_PHEV = 2;
    static final int HW_EV = 3;
    private static volatile int cachedHwPowertrain = -1;

    static int hardwarePowertrain(Context context) {
        int cached = cachedHwPowertrain;
        if (cached >= 0) return cached;
        int detected = HW_UNKNOWN;
        if (context != null) {
            try {
                android.content.pm.PackageManager pm = context.getApplicationContext().getPackageManager();
                if (pm != null) {
                    boolean ev = pm.hasSystemFeature("com.hkmc.hardware.ev");
                    boolean phev = pm.hasSystemFeature("com.hkmc.hardware.phev");
                    boolean hev = pm.hasSystemFeature("com.hkmc.hardware.hev");
                    if (ev) detected = HW_EV;
                    else if (phev) detected = HW_PHEV;
                    else if (hev) detected = HW_HEV;
                }
            } catch (Throwable ignored) { }
        }
        cachedHwPowertrain = detected;
        return detected;
    }

    /** 유효한 전기 주행 가능 거리(km/mi): 1..1999 이고 9/10비트 무효 센티넬(511/1022/1023) 제외. */
    private static boolean validEvRange(int r) {
        return r > 0 && r < 2000 && r != 511 && r != 1022 && r != 1023;
    }

    /**
     * 1.0.184: EV/PHEV 전용 판별 가드(가솔린·일반 하이브리드 HEV 오판 원천 차단).
     * - 순정 K8 하이브리드(HEV)는 HEVManager에서 DISPLAY_SOC(0x19)와 TOTAL_DTE(0xb)가 오면서
     *   GAS_DTE(0xa)가 0/미수신(-1)이거나 CHARGE_STATE(0x7)가 비충전/센티넬(9, 255)을 반환한다.
     * - 따라서 gas<=0 && total>0 추론과 chargeState>0 광범위 허용을 제거하고,
     *   실제 EV/PHEV 전용 플러그인 신호(유효 ELECTRIC_DTE, 충전 남은시간, 목표 충전량, 대용량>=15kWh,
     *   실충전 상태 1/2 또는 급속/완속 충전 플래그==1)만 인정한다.
     */
    static boolean isEvVehicle(JSONObject info) {
        return isEvVehicle(info, HW_UNKNOWN);
    }

    static boolean isEvVehicle(JSONObject info, int hwPowertrain) {
        if (hwPowertrain == HW_HEV) return false;
        if (hwPowertrain == HW_EV || hwPowertrain == HW_PHEV) return true;
        if (info == null) return false;
        if (validEvRange(info.optInt("evRange", -1))) return true;
        if (info.optInt("chargeRemMin", -1) > 0) return true;
        if (info.optInt("targetSocSlow", -1) > 0 || info.optInt("targetSocQuick", -1) > 0) return true;
        if (info.optInt("batteryCapWh", -1) >= 15000) return true;
        int cs = info.optInt("chargeState", 0);
        if (cs == 1 || cs == 2) return true;
        if (info.optInt("fastCharging", 0) == 1 || info.optInt("stdCharging", 0) == 1) return true;
        return false;
    }

    /**
     * 1.0.185: 내비 하단바 등에서 배터리 잔량(SOC%) 표시를 허용할 차종인지 판별한다.
     * - EV · PHEV · 하이브리드(HEV, K8 하이브리드) 모두 배터리 잔량(%) 표시 허용.
     * - 가솔린/디젤(ICE: HEVManager 미지원 failure 존재, 피처 없음)은 배터리 표시 차단.
     */
    static boolean allowsBatteryDisplay(Context context, StockHybrid hybrid, int routeEvSoc) {
        int hw = hardwarePowertrain(context);
        if (hw == HW_EV || hw == HW_PHEV || hw == HW_HEV) return true;
        JSONObject snap = hybrid != null ? hybrid.snapshot() : null;
        if (snap != null) {
            if (snap.optBoolean("isEv", false) || snap.optInt("socPercent", -1) >= 0) return true;
            if (!snap.optString("failure", "").isEmpty() && !NavBarService.isEmulator()) return false;
        }
        return NavBarService.isEmulator() || (routeEvSoc > 0 && routeEvSoc <= 100);
    }

    /** 하위 호환: 순수 EV/PHEV 전용 판별(가솔린·HEV 제외). */
    static boolean allowsEvBattery(Context context, StockHybrid hybrid, int routeEvSoc) {
        int hw = hardwarePowertrain(context);
        if (hw == HW_EV || hw == HW_PHEV) return true;
        if (hw == HW_HEV) return false;
        JSONObject snap = hybrid != null ? hybrid.snapshot() : null;
        if (snap != null) {
            if (snap.optBoolean("isEv", false)) return true;
            if (!snap.optString("failure", "").isEmpty() && !NavBarService.isEmulator()) return false;
            int mode = snap.optInt("mode", -1);
            int ready = snap.optInt("ready", -1);
            if ((mode >= 0 && mode <= 11) || ready == 0 || ready == 1) return false;
            if (snap.optInt("avgFuel", 0) > 0) return false;
        }
        return NavBarService.isEmulator() || (routeEvSoc > 0 && routeEvSoc <= 100);
    }

    /** EV·PHEV·HEV(하이브리드 포함)의 현재 배터리 잔량(0..100 정수 %), 가솔린(ICE)/미수신이면 -1. */
    static int batteryDisplaySoc(JSONObject info) {
        if (info == null || !info.optString("failure", "").isEmpty()) return -1;
        int pct = info.optInt("socPercent", -1);
        return (pct >= 0 && pct <= 100) ? pct : -1;
    }

    /** EV/PHEV 전용 배터리 잔량(0..100 정수 %), 비EV/미수신이면 -1. */
    static int evDisplaySoc(JSONObject info) {
        if (info == null) return -1;
        boolean ev = info.has("isEv") ? info.optBoolean("isEv", false) : isEvVehicle(info);
        if (!ev) return -1;
        int pct = info.optInt("socPercent", -1);
        return (pct >= 0 && pct <= 100) ? pct : -1;
    }

    /**
     * 1.0.185: 충전 상태 플래그 정규화(HEV '급속 충전 중' 오표시 및 EV 비충전 대기/센티넬 오탐 차단).
     * - 일반 HEV·가솔린(isEv=false)에서는 플러그인 충전 관련 키(chargeState/fastCharging/stdCharging 등)를 모두 제거한다.
     * - 순수 EV/PHEV(isEv=true)에서도 실제 충전 코드(chargeState 1/2, fastCharging==1, stdCharging==1)만 남기고
     *   비충전 대기(9)나 미지원 센티넬(255 등)은 0으로 정리한다.
     */
    static void sanitizeChargeFields(JSONObject info, boolean isEv) throws JSONException {
        if (info == null) return;
        if (!isEv) {
            info.remove("chargeState");
            info.remove("chargeRemMin");
            info.remove("fastCharging");
            info.remove("stdCharging");
            info.remove("targetSocSlow");
            info.remove("targetSocQuick");
            return;
        }
        int cs = info.optInt("chargeState", 0);
        info.put("chargeState", (cs == 1 || cs == 2) ? cs : 0);
        info.put("fastCharging", info.optInt("fastCharging", 0) == 1 ? 1 : 0);
        info.put("stdCharging", info.optInt("stdCharging", 0) == 1 ? 1 : 0);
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
                // 1.0.179 (ccNC for Gen5W): DISPLAY_SOC(0x19) 0.5% 단위 정규화 및 충전/주행거리 유효성 필터링.
                int socRaw = info.optInt("soc", -1);
                int socPct = percent(socRaw);
                if (socPct >= 0) info.put("socPercent", socPct);
                int evRng = info.optInt("evRange", -1);
                if (evRng <= 0 || evRng >= 65535) info.remove("evRange");
                int remMin = validChargeRemMin(info.optInt("chargeRemMin", -1));
                if (remMin > 0) info.put("chargeRemMin", remMin); else info.remove("chargeRemMin");
                int tSlow = validTargetSoc(info.optInt("targetSocSlow", -1));
                if (tSlow > 0) info.put("targetSocSlow", tSlow); else info.remove("targetSocSlow");
                int tQuick = validTargetSoc(info.optInt("targetSocQuick", -1));
                if (tQuick > 0) info.put("targetSocQuick", tQuick); else info.remove("targetSocQuick");
                int capWh = capacityWh(info.optInt("batteryCapRaw", -1));
                info.remove("batteryCapRaw");
                if (capWh > 0) info.put("batteryCapWh", capWh);
                info.put("rangeUnit", info.optInt("tripUnit", 0) == 2 ? "mi" : "km");
                boolean evFlag = isEvVehicle(info, hardwarePowertrain(app));
                info.put("isEv", evFlag);
                sanitizeChargeFields(info, evFlag);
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
