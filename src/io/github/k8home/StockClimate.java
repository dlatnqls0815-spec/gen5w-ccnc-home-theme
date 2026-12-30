package io.github.k8home;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import com.hkmc.datc.DATCListener;
import com.hkmc.datc.DATCManager;
import com.hkmc.datc.DatcStatus;

import org.json.JSONObject;

import java.lang.reflect.Field;

/**
 * 순정 automotive 라이브러리(com.hkmc.datc) 읽기 전용 공조 피드.
 * 1.0.113 (Phase 2): ClimateController 싱글톤이 프로세스 당 1개만 생성·관리하며,
 * mService 바인더 생존 감시(isAlive)로 DATC 서비스 재시작 시 자동 재연결한다.
 * 제어 송신 코드는 포함하지 않으며, 선택 라이브러리가 없는 환경에서도 로드되도록 Binding 내부에 격리한다.
 */
final class StockClimate {
    private static final String TAG = "K8StockClimate";
    // DATCFlag ids (automotive.odex com/hkmc/datc/DATCFlag).
    private static final int FLAG_BLOWER_LEVEL = 0x5, FLAG_BLOWER_MODE = 0x6, FLAG_AUTO = 0x8, FLAG_AC = 0x9,
        FLAG_INTAKE = 0xb, FLAG_OP_STATE = 0xc;

    private final Context app;
    private final Runnable changed;
    private final Handler callbackHandler;
    private volatile Session binding;
    private final java.util.concurrent.atomic.AtomicInteger sessionSeq = new java.util.concurrent.atomic.AtomicInteger();
    private volatile float driver = Float.NaN, passenger = Float.NaN, outside = Float.NaN;
    private volatile int unit = -1, ac = -1, auto = -1, blower = -1, mode = -1, intake = -1, power = -1;
    private volatile String failure = "";

    StockClimate(Context context, Runnable changed) {
        this(context, changed, new Handler(Looper.getMainLooper()));
    }

    StockClimate(Context context, Runnable changed, Handler callbackHandler) {
        this.app = context.getApplicationContext();
        this.changed = changed;
        this.callbackHandler = callbackHandler != null ? callbackHandler : new Handler(Looper.getMainLooper());
    }

    void start() {
        final int seq = sessionSeq.incrementAndGet();
        MediaWork.HANDLER.post(new Runnable() {
            @Override public void run() {
                if (seq != sessionSeq.get() || binding != null) return;
                connectSync(seq);
            }
        });
    }

    /** ClimateController 전용 워커 스레드에서 동기 연결. */
    void startSync() {
        int seq = sessionSeq.incrementAndGet();
        if (binding != null && binding.isAlive()) return;
        closeSync();
        connectSync(seq);
    }

    /** DATC Binder 가 끊겼으면 정리 후 재연결한다(StockClimateFeed.managerAlive 패턴). */
    boolean checkAliveSync() {
        Session b = binding;
        if (b == null) return false;
        if (b.isAlive()) return true;
        Log.w(TAG, "DATC binder died; reconnecting");
        int seq = sessionSeq.get();
        closeSync();
        connectSync(seq);
        return binding != null;
    }

    private static volatile String loggedFailure = "";

    private void connectSync(int seq) {
        try {
            Session b;
            try {
                b = new Binding(StockClimate.this);
            } catch (Throwable primaryError) {
                // 1.0.241: EV6(CVEV) 등 일반 앱에서 DATCManager.ensureAddListener() 가 NPE 를 내는 차종은
                // StockCabin 과 동일한 읽기 전용 IDATCService 직접 바인더(registerDATCListener/getClimateInfo)로 폴백한다.
                b = new DirectBinding(StockClimate.this, primaryError.getClass().getSimpleName());
            }
            if (seq != sessionSeq.get()) {
                try { b.close(); } catch (Throwable ignored) { }
                return;
            }
            binding = b;
            failure = "";
            loggedFailure = "";
        } catch (Throwable error) {
            binding = null;
            String now = error.getClass().getSimpleName();
            // 이 서비스가 없는 차(베뉴)는 화면을 열 때마다 실패한다: 자세한 기록은 처음 한 번만(1.0.157)
            if (!now.equals(loggedFailure)) Log.w(TAG, "climate service unavailable", error);
            loggedFailure = now;
            failure = now;
        }
        notifyChanged();
    }

    void stop() {
        sessionSeq.incrementAndGet();
        MediaWork.HANDLER.post(new Runnable() {
            @Override public void run() {
                closeSync();
            }
        });
    }

    /** ClimateController 전용 워커 스레드에서 동기 해제. */
    void stopSync() {
        sessionSeq.incrementAndGet();
        closeSync();
    }

    private void closeSync() {
        Session b = binding;
        binding = null;
        if (b == null) return;
        try {
            b.close();
        } catch (Throwable error) {
            Log.w(TAG, "climate listener removal failed", error);
        }
    }

    private void notifyChanged() {
        if (changed == null) return;
        callbackHandler.post(changed);
    }

    /** 정규화된 ClimateState.Builder 에 읽기 전용 DATC 값을 채운다. */
    void fillBuilder(ClimateState.Builder b) {
        if (ClimateState.validTemp(driver)) b.driver = driver;
        if (ClimateState.validTemp(passenger)) b.passenger = passenger;
        if (ClimateState.validTemp(outside) || (outside == 0f && ClimateState.validTemp(driver))) b.outside = outside;
        int normUnit = ClimateState.normalizeUnit(unit);
        if (normUnit >= 0) b.unit = normUnit;
        if (ac >= 0) b.ac = ac;
        if (auto >= 0) b.auto = auto;
        int normBlower = ClimateState.normalizeBlower(blower);
        if (normBlower >= 0) b.blower = normBlower;
        if (mode >= 0) b.mode = mode;
        int normIntake = ClimateState.normalizeIntake(intake);
        if (normIntake >= 0) b.intake = normIntake;
        if (power >= 0) b.power = power;
        if (!failure.isEmpty()) b.failure = failure;
    }

    JSONObject snapshot() {
        ClimateState.Builder b = new ClimateState.Builder();
        fillBuilder(b);
        return b.build().toClimateJson();
    }

    private static boolean sameFloat(float a, float b) {
        return Float.compare(a, b) == 0;
    }

    private void applyStatus(final float dr, final float ps, final float amb, final int tempUnit,
            final int aircon, final int automatic, final int level, final int vent, final int air, final int state) {
        callbackHandler.post(new Runnable() {
            @Override public void run() {
                boolean diff = !sameFloat(driver, dr) || !sameFloat(passenger, ps) || !sameFloat(outside, amb);
                driver = dr;
                passenger = ps;
                outside = amb;
                if (tempUnit >= 0 && unit != tempUnit) { unit = tempUnit; diff = true; }
                if (aircon >= 0 && ac != aircon) { ac = aircon; diff = true; }
                if (automatic >= 0 && auto != automatic) { auto = automatic; diff = true; }
                if (level >= 0 && blower != level) { blower = level; diff = true; }
                if (vent >= 0 && mode != vent) { mode = vent; diff = true; }
                if (air >= 0 && intake != air) { intake = air; diff = true; }
                if (state >= 0 && power != state) { power = state; diff = true; }
                if (diff && changed != null) changed.run();
            }
        });
    }

    private void applyTemps(final float dr, final float ps, final float amb, final int tempUnit) {
        callbackHandler.post(new Runnable() {
            @Override public void run() {
                boolean diff = !sameFloat(driver, dr) || !sameFloat(passenger, ps) || !sameFloat(outside, amb);
                driver = dr;
                passenger = ps;
                outside = amb;
                if (tempUnit >= 0 && unit != tempUnit) { unit = tempUnit; diff = true; }
                if (diff && changed != null) changed.run();
            }
        });
    }

    private void applyDrPsTemps(final float dr, final float ps) {
        callbackHandler.post(new Runnable() {
            @Override public void run() {
                boolean diff = !sameFloat(driver, dr) || !sameFloat(passenger, ps);
                driver = dr;
                passenger = ps;
                if (diff && changed != null) changed.run();
            }
        });
    }

    private interface Session {
        boolean isAlive();
        void close();
    }

    private static final class Binding implements Session {
        private final DATCManager manager;
        private final Receiver receiver;
        private final Field serviceField;

        Binding(StockClimate owner) {
            manager = new DATCManager(owner.app);
            Field sf = null;
            try {
                sf = manager.getClass().getDeclaredField("mService");
                sf.setAccessible(true);
            } catch (Throwable ignored) { }
            serviceField = sf;
            readFlags(owner, manager);
            receiver = new Receiver(owner);
            manager.addDATCListener(receiver);
            Log.i(TAG, "climate listener added");
        }

        @Override public boolean isAlive() {
            if (serviceField == null) return true;
            try {
                Object svc = serviceField.get(manager);
                return svc instanceof android.os.IInterface
                    && ((android.os.IInterface) svc).asBinder() != null
                    && ((android.os.IInterface) svc).asBinder().isBinderAlive();
            } catch (Throwable ignored) {
                return false;
            }
        }

        @Override public void close() {
            manager.removeDATCListener(receiver);
        }

        private static void readFlags(StockClimate owner, DATCManager manager) {
            owner.ac = flag(manager, FLAG_AC, owner.ac);
            owner.auto = flag(manager, FLAG_AUTO, owner.auto);
            owner.blower = flag(manager, FLAG_BLOWER_LEVEL, owner.blower);
            owner.mode = flag(manager, FLAG_BLOWER_MODE, owner.mode);
            owner.intake = flag(manager, FLAG_INTAKE, owner.intake);
            owner.power = flag(manager, FLAG_OP_STATE, owner.power);
            try {
                int value = manager.getTemperatureUnit();
                if (value >= 0) owner.unit = value;
            } catch (RuntimeException ignored) { }
        }

        private static int flag(DATCManager manager, int flag, int fallback) {
            try {
                int value = manager.getClimateInfo(flag);
                return value >= 0 && value != 0xff ? value : fallback;
            } catch (RuntimeException ignored) {
                return fallback;
            }
        }
    }

    private static final class Receiver extends DATCListener {
        private final StockClimate owner;

        Receiver(StockClimate owner) {
            this.owner = owner;
        }

        @Override public void onDatcStatus(final DatcStatus status) {
            if (status == null) return;
            final float dr = status.getDrTempC(), ps = status.getPsTempC(), amb = status.getAmbientTempC();
            final int tempUnit = status.getTempUnit(), aircon = status.getAirconOnOff(), automatic = status.getAuto(),
                level = status.getMainBlowerLevel(), vent = status.getModeDrive(), air = status.getIntake(),
                state = status.getOperationStatus();
            Log.i(TAG, "status dr=" + dr + " ps=" + ps + " amb=" + amb + " unit=" + tempUnit + " ac=" + aircon
                + " auto=" + automatic + " blower=" + level + " mode=" + vent + " intake=" + air + " op=" + state);
            owner.applyStatus(dr, ps, amb, tempUnit, aircon, automatic, level, vent, air, state);
        }

        @Override public void onTemperatureInformation(float dr, float ps, float amb, int tempUnit) {
            temperatures(dr, ps, amb, tempUnit);
        }

        @Override public void onTemperatureInformation(float dr, int drState, float ps, int psState,
                float amb, int ambState, int tempUnit) {
            temperatures(dr, ps, amb, tempUnit);
        }

        private void temperatures(final float dr, final float ps, final float amb, final int tempUnit) {
            Log.i(TAG, "temperature dr=" + dr + " ps=" + ps + " amb=" + amb + " unit=" + tempUnit);
            owner.applyTemps(dr, ps, amb, tempUnit);
        }
    }

    /**
     * 1.0.241: EV6(CVEV) 등 일반 앱에서 DATCManager 가 NPE 를 내는 차종을 위한 읽기 전용 IDATCService 직접 바인더 폴백.
     * 제어 송신(set*)은 일절 포함하지 않으며 registerDATCListener / getClimateInfo / getTemperatureUnit 만 사용한다.
     */
    private static final class DirectBinding implements Session {
        private static final String DATC_SERVICE = "com.hkmc.micom.datc";
        private static final String DATC_DESCRIPTOR = "com.hkmc.datc.IDATCService";
        private static final String LISTENER_DESCRIPTOR = "com.hkmc.datc.IDATCListener";

        private final StockClimate owner;
        private final android.os.IBinder binder;
        private final int txReg, txUnreg, txTempUnit, txGetInfo, txOnTempInfo, txOnDatcStatus;
        private final android.os.Binder listener;

        DirectBinding(StockClimate owner, String primaryError) throws Exception {
            this.owner = owner;
            android.os.IBinder svc = (android.os.IBinder) Class.forName("android.os.ServiceManager")
                .getMethod("getService", String.class).invoke(null, DATC_SERVICE);
            if (svc == null || !svc.isBinderAlive()) {
                throw new IllegalStateException("DATC binder unavailable (primary=" + primaryError + ")");
            }
            this.binder = svc;
            String dStub = "com.hkmc.datc.IDATCService$Stub";
            String dlStub = "com.hkmc.datc.IDATCListener$Stub";
            this.txReg = resolveTx(dStub, "registerDATCListener", StockCabin.T_REGISTER_LISTENER);
            this.txUnreg = resolveTx(dStub, "unregisterDATCListener", StockCabin.T_UNREGISTER_LISTENER);
            this.txTempUnit = resolveTx(dStub, "getTemperatureUnit", StockCabin.T_TEMPERATURE_UNIT);
            this.txGetInfo = resolveTx(dStub, "getClimateInfo", StockCabin.T_GET_INFO);
            this.txOnTempInfo = resolveTx(dlStub, "onTemperatureInformation", 1);
            this.txOnDatcStatus = resolveTx(dlStub, "onDatcStatus", 3);

            this.listener = new android.os.Binder() {
                @Override protected boolean onTransact(int code, android.os.Parcel data, android.os.Parcel reply, int flags) {
                    if (code == INTERFACE_TRANSACTION) {
                        reply.writeString(LISTENER_DESCRIPTOR);
                        return true;
                    }
                    try {
                        data.enforceInterface(LISTENER_DESCRIPTOR);
                        if (code == txOnDatcStatus && data.readInt() != 0) readStatus(data);
                        else if (code == txOnTempInfo) readTemperatures(data);
                    } catch (Throwable failure) {
                        Log.w(TAG, "direct datc listener " + code + ": " + failure);
                    }
                    if (reply != null) reply.writeNoException();
                    return true;
                }
            };

            readInitialFlags();
            if (transactBinder(txReg, listener) == Integer.MIN_VALUE) {
                throw new IllegalStateException("registerDATCListener failed (primary=" + primaryError + ")");
            }
            Log.i(TAG, "climate direct binder listener added (fallback from " + primaryError + ")");
        }

        private static int resolveTx(String stubClass, String method, int fallback) {
            try {
                Field f = Class.forName(stubClass).getDeclaredField("TRANSACTION_" + method);
                f.setAccessible(true);
                return f.getInt(null);
            } catch (Throwable ignored) {
                return fallback;
            }
        }

        private void readInitialFlags() {
            owner.ac = readFlag(FLAG_AC, owner.ac);
            owner.auto = readFlag(FLAG_AUTO, owner.auto);
            owner.blower = readFlag(FLAG_BLOWER_LEVEL, owner.blower);
            owner.mode = readFlag(FLAG_BLOWER_MODE, owner.mode);
            owner.intake = readFlag(FLAG_INTAKE, owner.intake);
            owner.power = readFlag(FLAG_OP_STATE, owner.power);
            int u = transactInt(txTempUnit);
            if (u >= 0 && u != 0xff) owner.unit = u;
        }

        private int readFlag(int flag, int fallback) {
            int v = transactInt(txGetInfo, flag);
            return v >= 0 && v != 0xff ? v : fallback;
        }

        private int transactInt(int code, int... args) {
            android.os.Parcel data = android.os.Parcel.obtain(), reply = android.os.Parcel.obtain();
            try {
                data.writeInterfaceToken(DATC_DESCRIPTOR);
                for (int a : args) data.writeInt(a);
                binder.transact(code, data, reply, 0);
                reply.readException();
                return reply.dataAvail() >= 4 ? reply.readInt() : Integer.MIN_VALUE;
            } catch (Throwable ignored) {
                return Integer.MIN_VALUE;
            } finally {
                reply.recycle();
                data.recycle();
            }
        }

        private int transactBinder(int code, android.os.IBinder b) {
            android.os.Parcel data = android.os.Parcel.obtain(), reply = android.os.Parcel.obtain();
            try {
                data.writeInterfaceToken(DATC_DESCRIPTOR);
                data.writeStrongBinder(b);
                binder.transact(code, data, reply, 0);
                reply.readException();
                return reply.dataAvail() >= 4 ? reply.readInt() : 0;
            } catch (Throwable ignored) {
                return Integer.MIN_VALUE;
            } finally {
                reply.recycle();
                data.recycle();
            }
        }

        private void readStatus(android.os.Parcel data) throws Exception {
            Class<?> type = Class.forName("com.hkmc.datc.DatcStatus");
            Object creator = type.getField("CREATOR").get(null);
            Object status = creator.getClass().getMethod("createFromParcel", android.os.Parcel.class).invoke(creator, data);
            float dr = callFloat(type, status, "getDrTempC");
            float ps = callFloat(type, status, "getPsTempC");
            float amb = callFloat(type, status, "getAmbientTempC");
            int tempUnit = callInt(type, status, "getTempUnit");
            int aircon = callInt(type, status, "getAirconOnOff");
            int automatic = callInt(type, status, "getAuto");
            int level = callInt(type, status, "getMainBlowerLevel");
            int vent = callInt(type, status, "getModeDrive");
            int air = callInt(type, status, "getIntake");
            int state = callInt(type, status, "getOperationStatus");
            Log.i(TAG, "direct status dr=" + dr + " ps=" + ps + " amb=" + amb + " unit=" + tempUnit
                + " ac=" + aircon + " auto=" + automatic + " blower=" + level + " mode=" + vent + " intake=" + air + " op=" + state);
            owner.applyStatus(dr, ps, amb, tempUnit, aircon, automatic, level, vent, air, state);
        }

        private void readTemperatures(android.os.Parcel data) {
            float[] f = new float[8];
            for (int i = 0; i < 8; i++) {
                f[i] = data.readFloat();
                data.readInt();
            }
            owner.applyDrPsTemps(f[0], f[2]);
        }

        private static float callFloat(Class<?> type, Object obj, String method) {
            try { return ((Number) type.getMethod(method).invoke(obj)).floatValue(); }
            catch (Throwable ignored) { return Float.NaN; }
        }

        private static int callInt(Class<?> type, Object obj, String method) {
            try { return ((Number) type.getMethod(method).invoke(obj)).intValue(); }
            catch (Throwable ignored) { return -1; }
        }

        @Override public boolean isAlive() {
            return binder != null && binder.isBinderAlive();
        }

        @Override public void close() {
            transactBinder(txUnreg, listener);
        }
    }
}
