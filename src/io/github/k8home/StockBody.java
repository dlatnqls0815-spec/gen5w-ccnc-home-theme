package io.github.k8home;

import android.content.Context;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.util.Log;

import com.hkmc.bcm.BCMDoorListener;
import com.hkmc.bcm.BCMLampListener;
import com.hkmc.bcm.BCMManager;
import com.hkmc.bcm.BCMParkBrakeListener;
import com.hkmc.bcm.BCMWindowListener;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.lang.reflect.Method;

/**
 * 1.0.42: 차량 상태 분할 위젯용 차체 상태(읽기 전용). 순정 자동차 라이브러리 com.hkmc.bcm.BCMManager 의
 * 문·등화·주차 브레이크·창문 알림(add*Listener)과 값만 돌려주는 getter 만 쓴다. 설정·요청(void get*, request*)은 부르지 않는다.
 * 알림 인자(automotive.odex 디버그 이름): onDoorStateChanged(which, state) — which 1 운전석 2 조수석 3 뒤 왼쪽
 * 4 뒤 오른쪽 5 트렁크 6 후드(BCMConstants$DoorLocationType), state 0 닫힘 1 열림 -1 모름(DoorOpenedState).
 * onLampStateChanged(lampType, lampState) — type 0 차폭등 1 실내 미등 2 전조등 3 앞 안개 4 뒤 안개 5 비상등,
 * state 0 꺼짐 1 켜짐(전조등은 1 하향 2 상향). onParkBrakeStateChanged(state) 0 풀림 1 걸림(ParkBrakeState).
 * onWindowOpenStateChanged(운전석, 조수석, 뒤 왼쪽, 뒤 오른쪽) 0 닫힘 1 열림 2·3 무효 -1 모름(WindowOpenStatus).
 * add*Listener 는 지금 상태를 바로 한 번 알려 준다(펌웨어 BCMDoorStatus 등 캐시). 실차 값은 아직 미확인 →
 * 바뀔 때마다 로그(K8StockBody)를 남긴다. 연료·누적·이번 주행(TMU)은 실차 기록에서 늘 0 이라 0 보다 클 때만 쓴다.
 * 브레이크 페달 후보(getBrakeNotchStatus)는 뜻을 몰라 로그만 남긴다.
 */
final class StockBody {
    private static final String TAG = "K8StockBody";
    private static final long POLL_MS = 1000;
    private static final int SLOW_EVERY = 5;   // TMU·마이컴 값은 5초마다
    private static HandlerThread thread;

    private final Context app;
    private final Runnable changed;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Object lock = new Object();
    private Handler worker;
    private volatile boolean active;
    private volatile Binding binding;
    private boolean bindFailed;
    private long bindRetryAt;
    private int tick;
    private String lastLog = "";

    // 문 1..6(운전석·조수석·뒤 왼쪽·뒤 오른쪽·트렁크·후드), 등화 0..5, 창문 4개. -1 = 모름.
    private final int[] door = {-1, -1, -1, -1, -1, -1};
    private final int[] lamp = {-1, -1, -1, -1, -1, -1};
    private final int[] win = {-1, -1, -1, -1};
    private int park = -1, sunroof = -1, trunk = -1, epb = -1, notch = -1;
    private int tail = -1, fuel = -1;
    private double odo = -1, trip = -1, econ = -1;
    private long driveTime = -1;
    private String failure = "";

    private Object tmu, micom;
    private boolean tmuMissing, micomMissing;
    private Method tmuFuel, tmuOdo, tmuTrip, tmuEcon, micomTail;

    StockBody(Context context, Runnable changed) {
        this.app = context.getApplicationContext();
        this.changed = changed;
    }

    void start() {
        if (active) return;
        active = true;
        synchronized (StockBody.class) {
            if (thread == null) {
                thread = new HandlerThread("K8StockBody");
                thread.start();
            }
        }
        worker = new Handler(thread.getLooper());
        worker.removeCallbacks(poll);
        worker.post(poll);
    }

    void stop() {
        if (!active) return;
        active = false;
        final Handler w = worker;
        if (w == null) return;
        w.removeCallbacks(poll);
        w.post(new Runnable() {
            @Override public void run() {
                Binding b = binding;
                binding = null;
                if (b != null) b.close();
            }
        });
    }

    private final Runnable poll = new Runnable() {
        @Override public void run() {
            if (!active) return;
            long now = android.os.SystemClock.elapsedRealtime();
            if (binding == null && (!bindFailed || now >= bindRetryAt)) {
                try {
                    binding = new Binding(StockBody.this);
                    bindFailed = false;
                    synchronized (lock) { failure = ""; }
                } catch (Throwable error) {
                    binding = null;
                    bindFailed = true;
                    bindRetryAt = now + 10000;   // 시동 직후엔 서비스가 늦게 뜬다 → 10초 뒤 다시
                    synchronized (lock) { failure = error.getClass().getSimpleName(); }
                    Log.w(TAG, "body service unavailable: " + error);
                }
            }
            Binding b = binding;
            if (b != null) b.readValues();
            if (tick++ % SLOW_EVERY == 0) readSlow();
            notifyIfChanged();
            Handler w = worker;
            if (active && w != null) w.postDelayed(this, POLL_MS);
        }
    };

    private void notifyIfChanged() {
        String now = snapshot().toString();
        boolean diff;
        synchronized (lock) {
            diff = !now.equals(lastLog);
            if (diff) lastLog = now;
        }
        if (!diff) return;
        Log.i(TAG, "body " + now);
        main.post(changed);
    }

    JSONObject snapshot() {
        JSONObject o = new JSONObject();
        try {
            synchronized (lock) {
                o.put("conn", binding != null);
                if (!failure.isEmpty()) o.put("failure", failure);
                o.put("door", ints(door, 0, 4));
                o.put("trunk", door[4] >= 0 ? door[4] : trunk);
                o.put("hood", door[5]);
                o.put("win", ints(win, 0, 4));
                o.put("sunroof", sunroof);
                o.put("park", park);
                o.put("lamp", ints(lamp, 0, 6));
                o.put("tail", tail);
                o.put("epb", epb);
                o.put("notch", notch);
                if (fuel > 0 && fuel <= 100) o.put("fuel", fuel);
                if (odo > 0) o.put("odo", odo);
                if (trip > 0) o.put("trip", trip);
                if (econ > 0) o.put("econ", econ);
                if (driveTime > 0) o.put("driveTime", driveTime);
            }
        } catch (JSONException ignored) { }
        return o;
    }

    private static JSONArray ints(int[] values, int from, int count) {
        JSONArray a = new JSONArray();
        for (int i = from; i < from + count; i++) a.put(values[i]);
        return a;
    }

    void setDoor(int which, int state) {
        if (which < 1 || which > 6) return;
        int v = state == 0 || state == 1 ? state : -1;
        synchronized (lock) { door[which - 1] = v; }
        kick();
    }

    void setLamp(int type, int state) {
        if (type < 0 || type > 5) return;
        synchronized (lock) { lamp[type] = state >= 0 && state <= 2 ? state : -1; }
        kick();
    }

    void setPark(int state) {
        synchronized (lock) { park = state == 0 || state == 1 ? state : -1; }
        kick();
    }

    void setWindows(int drv, int ast, int rl, int rr) {
        synchronized (lock) {
            win[0] = winState(drv);
            win[1] = winState(ast);
            win[2] = winState(rl);
            win[3] = winState(rr);
        }
        kick();
    }

    private static int winState(int v) { return v == 0 || v == 1 ? v : -1; }

    /** 알림은 바인더 스레드에서 온다. 화면 갱신은 작업 스레드에서 한 번에. */
    private void kick() {
        Handler w = worker;
        if (w == null || !active) return;
        w.post(new Runnable() {
            @Override public void run() { if (active) notifyIfChanged(); }
        });
    }

    /** TMU(연료·누적·이번 주행·평균 연비)·마이컴(차폭등)·BCM 주행 시간. 반사로 읽어 없으면 그 값만 빠진다. */
    private void readSlow() {
        if (!tmuMissing) {
            try {
                if (tmu == null) {
                    Class<?> type = Class.forName("com.hkmc.tmu.TMUManager");
                    tmu = type.getDeclaredConstructor(Context.class).newInstance(app);
                    tmuFuel = type.getMethod("getFuelTankRatio");
                    tmuOdo = type.getMethod("getOdometer");
                    tmuTrip = type.getMethod("getTripDistance");
                    tmuEcon = type.getMethod("getEngineAverageFuelEconomy");
                }
                int f = ((Number) tmuFuel.invoke(tmu)).intValue() & 0xff;
                double o = ((Number) tmuOdo.invoke(tmu)).doubleValue();
                double t = ((Number) tmuTrip.invoke(tmu)).doubleValue();
                double e = ((Number) tmuEcon.invoke(tmu)).doubleValue();
                synchronized (lock) { fuel = f; odo = o; trip = t; econ = e; }
            } catch (Throwable error) {
                tmuMissing = true;
                Log.w(TAG, "tmu unavailable: " + error.getClass().getSimpleName());
            }
        }
        if (!micomMissing) {
            try {
                if (micom == null) {
                    Class<?> type = Class.forName("com.hkmc.micom.VehicleInfoManager");
                    micom = type.getDeclaredConstructor(Context.class).newInstance(app);
                    micomTail = type.getMethod("getAvTailStatus");
                }
                Object v = micomTail.invoke(micom);
                int t = v instanceof Boolean ? (((Boolean) v) ? 1 : 0) : v instanceof Number ? ((Number) v).intValue() : -1;
                synchronized (lock) { tail = t; }
            } catch (Throwable error) {
                micomMissing = true;
                Log.w(TAG, "micom unavailable: " + error.getClass().getSimpleName());
            }
        }
        Binding b = binding;
        if (b != null) {
            long d = b.driveTime();
            synchronized (lock) { driveTime = d; }
        }
    }

    private static final class Binding {
        final BCMManager manager;
        private final Door doorListener;
        private final Lamp lampListener;
        private final Park parkListener;
        private final Window windowListener;
        private final StockBody owner;

        Binding(StockBody owner) {
            this.owner = owner;
            manager = new BCMManager(owner.app);
            doorListener = add(new Door(owner));
            lampListener = add(new Lamp(owner));
            parkListener = add(new Park(owner));
            windowListener = add(new Window(owner));
            Log.i(TAG, "body listeners added door=" + (doorListener != null) + " lamp=" + (lampListener != null)
                    + " park=" + (parkListener != null) + " window=" + (windowListener != null));
        }

        private <T> T add(T listener) {
            try {
                if (listener instanceof Door) manager.addDoorListener((Door) listener);
                else if (listener instanceof Lamp) manager.addLampListener((Lamp) listener);
                else if (listener instanceof Park) manager.addParkBrakeListener((Park) listener);
                else if (listener instanceof Window) manager.addWindowListener((Window) listener);
                return listener;
            } catch (Throwable error) {
                Log.w(TAG, listener.getClass().getSimpleName() + " listener refused: " + error.getClass().getSimpleName());
                return null;
            }
        }

        /** 값만 돌려주는 getter(요청을 보내지 않음). 실패한 값은 건너뛴다. */
        void readValues() {
            int drv = get(0), ast = get(1), rl = get(2), rr = get(3);
            int roof = get(4), tr = get(5), ep = get(6), no = get(7);
            synchronized (owner.lock) {
                if (windowListener == null || owner.win[0] < 0) {
                    if (drv >= 0) owner.win[0] = winState(drv);
                    if (ast >= 0) owner.win[1] = winState(ast);
                    if (rl >= 0) owner.win[2] = winState(rl);
                    if (rr >= 0) owner.win[3] = winState(rr);
                }
                owner.sunroof = roof == 0 || roof == 1 ? roof : -1;
                owner.trunk = tr == 0 || tr == 1 ? tr : -1;
                owner.epb = ep;
                owner.notch = no;
            }
        }

        private int get(int which) {
            try {
                switch (which) {
                    case 0: return manager.getDrvWdwOpenState();
                    case 1: return manager.getAstWdwOpenState();
                    case 2: return manager.getRLWdwOpenState();
                    case 3: return manager.getRRWdwOpenState();
                    case 4: return manager.getSunRoofOpnSta();
                    case 5: return manager.getTrunkStatus();
                    case 6: return manager.getEpbStatus();
                    case 7: return manager.getBrakeNotchStatus();
                    default: return -1;
                }
            } catch (Throwable error) {
                return -1;
            }
        }

        private Method driveTimeGetter;
        private boolean driveTimeMissing;

        /** BCMManager.getDriveTime()J(단위 미확인, 실차 기록 늘 0). 반사로 읽고 못 읽으면 -1. */
        long driveTime() {
            if (driveTimeMissing) return -1;
            try {
                if (driveTimeGetter == null) driveTimeGetter = manager.getClass().getMethod("getDriveTime");
                return ((Number) driveTimeGetter.invoke(manager)).longValue();
            } catch (Throwable error) {
                driveTimeMissing = true;
                return -1;
            }
        }

        void close() {
            try { if (doorListener != null) manager.removeDoorListener(doorListener); } catch (Throwable ignored) { }
            try { if (lampListener != null) manager.removeLampListener(lampListener); } catch (Throwable ignored) { }
            try { if (parkListener != null) manager.removeParkBrakeListener(parkListener); } catch (Throwable ignored) { }
            try { if (windowListener != null) manager.removeWindowListener(windowListener); } catch (Throwable ignored) { }
        }
    }

    private static final class Door extends BCMDoorListener {
        private final StockBody owner;
        Door(StockBody owner) { this.owner = owner; }
        @Override public void onDoorStateChanged(int which, int state) { owner.setDoor(which, state); }
        @Override public void onDoorStateChanged(int which, boolean opened) { owner.setDoor(which, opened ? 1 : 0); }
        @Override public void onHoodStatusChanged(int state) { owner.setDoor(6, state); }
        @Override public void onHoodStatusChanged(boolean opened) { owner.setDoor(6, opened ? 1 : 0); }
    }

    private static final class Lamp extends BCMLampListener {
        private final StockBody owner;
        Lamp(StockBody owner) { this.owner = owner; }
        @Override public void onLampStateChanged(int lampType, int lampState) { owner.setLamp(lampType, lampState); }
    }

    private static final class Park extends BCMParkBrakeListener {
        private final StockBody owner;
        Park(StockBody owner) { this.owner = owner; }
        @Override public void onParkBrakeStateChanged(int state) { owner.setPark(state); }
    }

    private static final class Window extends BCMWindowListener {
        private final StockBody owner;
        Window(StockBody owner) { this.owner = owner; }
        @Override public void onWindowOpenStateChanged(int drv, int ast, int rl, int rr) { owner.setWindows(drv, ast, rl, rr); }
    }
}
