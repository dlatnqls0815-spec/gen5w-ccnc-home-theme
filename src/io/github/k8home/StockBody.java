package io.github.k8home;

import android.content.Context;
import android.net.LocalSocket;
import android.net.LocalSocketAddress;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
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

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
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
 * getBrakeNotchStatus는 C_P_BrakeHighNotchSw라 제동등으로 쓰지 않는다.
 *
 * 1.0.150 타이어(TPMS): 순정 tm_hscan_service 의 getOneTimeServiceData()(저장값 읽기)에서 CAN 0x03A1 을 찾아
 * 바퀴별 psi·저압 경고를 읽는다(TirePressure). 그 묶음이 없으면 @hscan_mux 의 같은 메시지(HEV fn 0x00fc)로 대신한다.
 * 1.0.163: 순정이 아직 못 받은 레코드(전부 0)에 묶여 @hscan_mux 를 영영 안 쓰던 문제를 고치고, 베뉴 등 이전 세대(0x0593)와
 * 휘발유·PHEV·전기차의 mux 번호를 더했다. 하이브리드가 아닌 차는 평균 연비 신호가 없어 순간 연비(getCurrentFuelEconomy)를 쓴다.
 * getTpmsPress/Temp 는 펌웨어에서 빈 배열만 돌려주는 껍데기라 쓰지 않는다.
 * 원본 8바이트는 바뀔 때 로그(K8StockBody "tpms raw")로 남겨 실차에서 계기판 숫자와 맞춰 볼 수 있게 한다.
 */
final class StockBody {
    private static final String TAG = "K8StockBody";
    private static final long POLL_MS = 150;
    private static final int SLOW_EVERY = 20;  // TMU·마이컴·주행시간/거리 값은 약 3초마다
    private static HandlerThread thread;

    private final Context app;
    private final Runnable changed;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Object lock = new Object();
    private Handler worker;
    private volatile boolean active;
    private Thread brakeThread;
    private volatile Binding binding;
    private boolean bindFailed;
    private long bindRetryAt;
    private int tick;
    private String lastLog = "";
    private long lastFingerprint;
    private boolean hasFingerprint;

    // 문 1..6(운전석·조수석·뒤 왼쪽·뒤 오른쪽·트렁크·후드), 등화 0..5, 창문 4개. -1 = 모름.
    private final int[] door = {-1, -1, -1, -1, -1, -1};
    private final int[] lamp = {-1, -1, -1, -1, -1, -1};
    private final int[] win = {-1, -1, -1, -1};
    private final int[] winEvent = {-1, -1, -1, -1};
    private final int[] winDetail = {-1, -1, -1, -1};
    private final int[] winPoll = {-1, -1, -1, -1};
    private String lastWinDetailLog = "";
    private int headEvent = -1, headCache = -1;
    private boolean headSeenOn;
    private int hscanHead = -1, hscanTail = -1;
    private final TirePressure tire = new TirePressure();   // lock 안에서만
    private volatile boolean tireFromService;
    private Method serviceData, instantEconomy, economy10s, distanceEmpty;
    private volatile int muxTpms = -1;   // 차종을 확인하기 전에는 mux 공기압을 쓰지 않는다
    private volatile int muxTcs = -1;    // 1.0.207: CAN-FD ESC_03_20ms_2(0x0177) 확인 시 @hscan_mux fn 번호
    private String tireLogged = "";
    /** 1.0.195: 이 차에서 공기압을 실제로 받은 적이 있는지. 센서가 자는 시동 직후에도 분할화면 공기압 칸이 나왔다 사라지지 않게 저장한다. */
    private static final String CAPS_PREFS = "vehicle_caps";
    private volatile boolean tireSeen;
    private int tireUnitRaw = -1;
    private Object usm;
    private Method usmTireUnit;
    private boolean usmMissing;
    private volatile LocalSocket hscanSock;
    private Thread hscanThread;
    private int park = -1, sunroof = -1, trunk = -1, epb = -1, notch = -1;
    private volatile int gearP = -1;
    private int tail = -1, tmuRatio = -1, nodeFuel = -1, clusterFuel = -1;
    private IBinder hscanBinder;
    private volatile Object hscan;
    private Method fuelLevel, odometer, startOdometer, engineRunTime;
    private volatile Method cylinderPressure;
    private int pressureBrake = -1;
    private int hscanBrake = -1;
    private long hscanBrakeAt;
    private int tcsByte2 = -1;
    private float lastPressure = -1f;
    private int brake = -1;
    private boolean hscanWarned;
    private double odo = -1, trip = -1, hscanTrip = -1, econ = -1, econNow = -1, econ10s = -1, econTrip = -1;
    private int dte = -1;
    private int tmin = -1;
    private long driveTime = -1;
    private String failure = "";

    private Object tmu, micom;
    private boolean micomMissing;
    private Method tmuFuel, tmuOdo, tmuTrip, tmuEcon, micomTail, micomGearP;

    StockBody(Context context, Runnable changed) {
        this.app = context.getApplicationContext();
        this.changed = changed;
        this.tireSeen = app.getSharedPreferences(CAPS_PREFS, Context.MODE_PRIVATE).getBoolean("tire", false);
    }

    private void noteTireSeen() {
        if (tireSeen) return;
        synchronized (lock) { if (!tire.known()) return; }
        markTireSeen();
    }

    private void markTireSeen() {
        if (tireSeen) return;
        tireSeen = true;
        app.getSharedPreferences(CAPS_PREFS, Context.MODE_PRIVATE).edit().putBoolean("tire", true).apply();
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
        startBrakePoll();
        startHscanLamp();
    }

    void stop() {
        if (!active) return;
        active = false;
        main.removeCallbacks(changed);
        stopBrakePoll();
        stopHscanLamp();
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

    /** HSCAN 실린더 압력 바인더가 살아 있을 때만 30ms 즉시 응답, 미연결 시 500ms 휴면으로 33Hz 헛돌기 제거. */
    static long brakeSleepMs(boolean hscanReady) {
        return hscanReady ? 30L : 500L;
    }

    /**
     * 1.0.181 (주차 P단 시 브레이크등 간헐 점등 수정):
     * 순정 마스터 실린더 압력 센서(getCylPrsrVal, bar)는 P단/정차 중에도 열팽창·EPB 체결·오토홀드 잔압·영점 드리프트로
     * 0.1~2.5 bar 수준의 미세 양수 노이즈가 튈 수 있다. 기존 `pressure > 0` 조건은 0.1 bar 에도 브레이크등을 켰다.
     * - 비정상 센티널(<0, >300, NaN, Inf)은 무시(-1)
     * - 주행 중(!parked): 1.5 bar 이상 연속 2회(60ms) 시 ON, 0.5 bar 이하 시 OFF
     * - 주차 중(park==1 또는 gearP==1): 3.5 bar 이상 연속 3회(90ms) 시 ON, 1.5 bar 이하 시 OFF
     *   (실제 페달 밟음 10~35+ bar 는 즉시 반영하되 P단 잔압/센서 노이즈 오점등을 차단)
     */
    static final float BRAKE_ON_DRIVE_BAR = 1.5f;
    static final float BRAKE_OFF_DRIVE_BAR = 0.5f;
    static final int BRAKE_DEBOUNCE_DRIVE = 2;
    static final float BRAKE_ON_PARK_BAR = 3.5f;
    static final float BRAKE_OFF_PARK_BAR = 1.5f;
    static final int BRAKE_DEBOUNCE_PARK = 3;
    static final long HSCAN_BRAKE_STALE_MS = 1500L;

    /**
     * 1.0.207: CAN-FD 페달 스위치(ESC_03_20ms_2 DriverBraking)와 마스터 실린더 유압(filterBrakePressure)을 결합한다.
     * - HEV/EV 회생제동 구간: 유압이 0~1.4 bar 여도 페달 스위치(canSwitchState==1)로 즉시 점등
     * - 오토홀드(정차 중 발 뗌): 페달 스위치는 0 이지만 유압 유지(pressureState==1)로 계속 점등
     * - 주차 P단 노이즈: 페달 스위치는 0, 유압은 3.5 bar 미만 필터링 → 오점등 차단
     * - 구형 CAN 차종(canSwitchState==-1): 기존 유압 판정만 사용
     */
    static int combineBrakeState(int pressureState, int canSwitchState) {
        if (canSwitchState == 1 || pressureState == 1) return 1;
        if (canSwitchState == 0 || pressureState == 0) return 0;
        return -1;
    }

    static int filterBrakePressure(float pressure, boolean parked, int prevState, int[] onStreak) {
        if (Float.isNaN(pressure) || Float.isInfinite(pressure) || pressure < 0f || pressure > 300f) {
            if (onStreak != null && onStreak.length > 0) onStreak[0] = 0;
            return -1;
        }
        float onTh = parked ? BRAKE_ON_PARK_BAR : BRAKE_ON_DRIVE_BAR;
        float offTh = parked ? BRAKE_OFF_PARK_BAR : BRAKE_OFF_DRIVE_BAR;
        int need = parked ? BRAKE_DEBOUNCE_PARK : BRAKE_DEBOUNCE_DRIVE;
        if (prevState == 1) {
            if (pressure <= offTh) {
                if (onStreak != null && onStreak.length > 0) onStreak[0] = 0;
                return 0;
            }
            if (parked && pressure < onTh) {
                if (onStreak != null && onStreak.length > 0) onStreak[0] = 0;
                return 0;
            }
            return 1;
        }
        if (pressure >= onTh) {
            int nextStreak = (onStreak != null && onStreak.length > 0) ? (onStreak[0] + 1) : need;
            if (onStreak != null && onStreak.length > 0) onStreak[0] = nextStreak;
            return nextStreak >= need ? 1 : 0;
        }
        if (onStreak != null && onStreak.length > 0) onStreak[0] = 0;
        return 0;
    }

    // 1.0.50/1.0.181: 브레이크 압력은 readSlow()와 분리된 전용 경량 스레드에서 30ms 주기로 읽어 밀림 없이 즉시 반영한다.
    private void startBrakePoll() {
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                final int[] onStreak = new int[1];
                while (active) {
                    float pressure = -1;
                    Object h = hscan;
                    Method m = cylinderPressure;
                    boolean ready = (h != null && m != null);
                    if (ready) {
                        try { pressure = ((Number) m.invoke(h)).floatValue(); }
                        catch (Exception ignored) { }
                    }
                    long now = android.os.SystemClock.elapsedRealtime();
                    boolean diff;
                    String logLine = null;
                    synchronized (lock) {
                        boolean parked = park == 1 || gearP == 1;
                        pressureBrake = filterBrakePressure(pressure, parked, pressureBrake, onStreak);
                        lastPressure = pressure;
                        if (hscanBrake >= 0 && now - hscanBrakeAt > HSCAN_BRAKE_STALE_MS) {
                            hscanBrake = -1;
                        }
                        int state = combineBrakeState(pressureBrake, hscanBrake);
                        diff = brake != state;
                        if (diff) {
                            brake = state;
                            logLine = formatBrakeDiag(brake, pressureBrake, pressure, hscanBrake, tcsByte2, parked);
                        }
                    }
                    if (logLine != null) Log.i(TAG, logLine);
                    if (diff && active) notifyIfChanged();
                    if (!active) break;
                    try { Thread.sleep(brakeSleepMs(ready)); } catch (InterruptedException ignored) { break; }
                }
            }
        }, "K8BrakePoll");
        t.setDaemon(true);
        brakeThread = t;
        t.start();
    }

    private void stopBrakePoll() {
        Thread t = brakeThread;
        brakeThread = null;
        if (t != null) t.interrupt();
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

    /** lock 안에서 모든 원시 필드의 64비트 지문을 계산해 변화 없을 때 150ms마다 JSONObject/String 할당을 0으로 줄인다. */
    private long fingerprintLocked() {
        long h = 0xcbf29ce484222325L;
        h = (h ^ (binding != null ? 1L : 0L)) * 0x100000001b3L;
        h = (h ^ failure.hashCode()) * 0x100000001b3L;
        for (int v : door) h = (h ^ v) * 0x100000001b3L;
        for (int v : lamp) h = (h ^ v) * 0x100000001b3L;
        for (int v : win) h = (h ^ v) * 0x100000001b3L;
        for (int v : tire.warn) h = (h ^ v) * 0x100000001b3L;
        for (int v : tire.psi) h = (h ^ v) * 0x100000001b3L;
        h = (h ^ (tireSeen ? 1L : 0L)) * 0x100000001b3L;
        h = (h ^ (headSeenOn ? 1L : 0L)) * 0x100000001b3L;
        h = (h ^ headEvent) * 0x100000001b3L;
        h = (h ^ headCache) * 0x100000001b3L;
        h = (h ^ hscanHead) * 0x100000001b3L;
        h = (h ^ hscanTail) * 0x100000001b3L;
        h = (h ^ tireUnitRaw) * 0x100000001b3L;
        h = (h ^ park) * 0x100000001b3L;
        h = (h ^ sunroof) * 0x100000001b3L;
        h = (h ^ trunk) * 0x100000001b3L;
        h = (h ^ epb) * 0x100000001b3L;
        h = (h ^ notch) * 0x100000001b3L;
        h = (h ^ tail) * 0x100000001b3L;
        h = (h ^ brake) * 0x100000001b3L;
        h = (h ^ tmuRatio) * 0x100000001b3L;
        h = (h ^ nodeFuel) * 0x100000001b3L;
        h = (h ^ clusterFuel) * 0x100000001b3L;
        h = (h ^ tmin) * 0x100000001b3L;
        h = (h ^ driveTime) * 0x100000001b3L;
        h = (h ^ Double.doubleToRawLongBits(odo)) * 0x100000001b3L;
        h = (h ^ Double.doubleToRawLongBits(trip)) * 0x100000001b3L;
        h = (h ^ Double.doubleToRawLongBits(hscanTrip)) * 0x100000001b3L;
        h = (h ^ Double.doubleToRawLongBits(econ)) * 0x100000001b3L;
        h = (h ^ Double.doubleToRawLongBits(econNow)) * 0x100000001b3L;
        h = (h ^ Double.doubleToRawLongBits(econ10s)) * 0x100000001b3L;
        h = (h ^ Double.doubleToRawLongBits(econTrip)) * 0x100000001b3L;
        h = (h ^ dte) * 0x100000001b3L;
        return h;
    }

    private void notifyIfChanged() {
        synchronized (lock) {
            long fp = fingerprintLocked();
            if (hasFingerprint && fp == lastFingerprint) return;
            lastFingerprint = fp;
            hasFingerprint = true;
        }
        String now = snapshot().toString();
        boolean diff;
        synchronized (lock) {
            diff = !now.equals(lastLog);
            if (diff) lastLog = now;
        }
        if (!diff) return;
        Log.i(TAG, "body " + now);
        if (changed != null) main.post(changed);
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
                JSONArray lights = ints(lamp, 0, 6);
                if (hscanHead >= 0) {
                    // 1.0.47: 순정 @hscan_mux(BCM_07/ICU_07) 실측 점등 상태(0 꺼짐, 1 하향, 2 상향).
                    lights.put(2, hscanHead);
                } else {
                    // 이 차량은 수동 점등 중에도 순정 BCM이 초기값 0을 계속 반환한다.
                    // 한 번이라도 점등이 확인된 세션에서만 0을 '꺼짐'으로 인정한다.
                    if (!headSeenOn && lamp[2] == 0) lights.put(2, -1);
                }
                if (hscanTail >= 0) lights.put(0, hscanTail);
                o.put("lamp", lights);
                o.put("tail", hscanTail >= 0 ? hscanTail : tail);
                o.put("epb", epb);
                o.put("notch", notch);
                o.put("headEvent", headEvent);
                o.put("headCache", headCache);
                o.put("hscanHead", hscanHead);
                o.put("hscanTail", hscanTail);
                o.put("tpmsWarn", ints(tire.warn, 0, 4));
                o.put("tire", ints(tire.psi, 0, 4));   // 받은 psi 만, 못 받은 바퀴는 -1
                if (tire.known()) o.put("tireUnit", "psi");
                if (tireSeen) o.put("tireSeen", true);
                o.put("tireUnitRaw", tireUnitRaw);
                o.put("brake", brake); // 1.0.207: CAN-FD 페달 스위치(ESC_03 DriverBraking) + 유압 실린더(getCylPrsrVal) 결합.
                o.put("hscanBrake", hscanBrake);
                o.put("tmuRatio", tmuRatio);
                o.put("nodeFuel", nodeFuel);
                o.put("clusterFuel", clusterFuel);
                if (clusterFuel >= 0) o.put("fuel", clusterFuel);
                else if (nodeFuel >= 0) o.put("fuel", nodeFuel);
                else if (tmuRatio > 0 && tmuRatio <= 100) o.put("fuel", tmuRatio);
                if (odo > 0) o.put("odo", odo);
                if (hscanTrip >= 0) o.put("trip", hscanTrip);
                else if (trip > 0) o.put("trip", trip);
                if (tmin >= 0) o.put("tmin", tmin);
                if (econ > 0) o.put("econ", econ);
                if (econTrip > 0) o.put("econTrip", econTrip);
                if (econ10s > 0) o.put("econ10s", econ10s);
                if (econNow > 0) o.put("econNow", econNow);
                if (dte > 0) o.put("dte", dte);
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
        synchronized (lock) {
            lamp[type] = state >= 0 && state <= (type == 2 ? 2 : 1) ? state : -1;
            if (type == 2) {
                headEvent = lamp[type];
                if (headEvent > 0) headSeenOn = true;
            }
        }
        kick();
    }

    void setPark(int state) {
        synchronized (lock) { park = state == 0 || state == 1 ? state : -1; }
        kick();
    }

    void setWindows(int drv, int ast, int rl, int rr) {
        synchronized (lock) {
            winEvent[0] = winState(drv);
            winEvent[1] = winState(ast);
            winEvent[2] = winState(rl);
            winEvent[3] = winState(rr);
            combineWinLocked();
        }
        kick();
    }

    /** 1.0.241: EV6(CVEV) 등 CAN-FD 차종은 onWindowOpenStateChanged 대신 onWindowDetailOpenStateChanged 로 창문 개폐를 알린다. */
    void setWindowDetails(int drv, int ast, int rl, int rr) {
        String raw = drv + "," + ast + "," + rl + "," + rr;
        boolean logRaw = false;
        synchronized (lock) {
            if (!raw.equals(lastWinDetailLog)) {
                lastWinDetailLog = raw;
                logRaw = true;
            }
            winDetail[0] = winDetailState(drv);
            winDetail[1] = winDetailState(ast);
            winDetail[2] = winDetailState(rl);
            winDetail[3] = winDetailState(rr);
            combineWinLocked();
        }
        if (logRaw) Log.i(TAG, "win detail " + raw);
        kick();
    }

    private void combineWinLocked() {
        for (int i = 0; i < 4; i++) {
            win[i] = combineWindowState(winEvent[i], winDetail[i]);
        }
    }

    static int winState(int v) { return v == 0 || v == 1 ? v : -1; }

    /** Detail 창문 개폐 값: 0 닫힘, 1..100 열림(단계/퍼센트 공통), 음수·254/255 등 무효 센티넬은 -1. */
    static int winDetailState(int v) { return v == 0 ? 0 : (v >= 1 && v <= 100 ? 1 : -1); }

    static int combineWindowState(int basic, int detail) {
        if (basic == 1 || detail == 1) return 1;
        if (detail == 0 || basic == 0) return 0;
        return -1;
    }

    /** 1.0.50: 문·등화·주차·창문 알림이 readSlow() 뒤로 밀리지 않게 즉시 변경을 통지한다. */
    private void kick() {
        if (!active) return;
        notifyIfChanged();
    }

    void setHscanLamp(int head, int tailState) {
        boolean diff = false;
        synchronized (lock) {
            if (head >= 0 && head <= 2 && hscanHead != head) {
                hscanHead = head;
                diff = true;
            }
            if ((tailState == 0 || tailState == 1) && hscanTail != tailState) {
                hscanTail = tailState;
                diff = true;
            }
        }
        if (diff) kick();
    }

    private static String formatBrakeDiag(int combined, int pressState, float pressure, int tcsState, int b2, boolean parked) {
        String bar = (pressure >= 0f && pressure <= 300f && !Float.isNaN(pressure) && !Float.isInfinite(pressure))
                ? String.valueOf(Math.round(pressure * 10f) / 10f) : "-1";
        String b2Hex = b2 >= 0 ? ("(0x" + Integer.toHexString(b2) + ")") : "";
        return "brake=" + combined + " press=" + pressState + "(" + bar + "bar) tcs=" + tcsState + b2Hex
                + " parked=" + (parked ? 1 : 0);
    }

    void setHscanBrake(int state, int b2, long now) {
        boolean diff;
        String logLine = null;
        synchronized (lock) {
            boolean tcsChanged = hscanBrake != state;
            hscanBrake = state;
            hscanBrakeAt = now;
            tcsByte2 = b2;
            int next = combineBrakeState(pressureBrake, hscanBrake);
            diff = brake != next;
            if (diff || tcsChanged) {
                brake = next;
                boolean parked = park == 1 || gearP == 1;
                logLine = formatBrakeDiag(brake, pressureBrake, lastPressure, hscanBrake, tcsByte2, parked);
            }
        }
        if (logLine != null) Log.i(TAG, logLine);
        if (diff) kick();
    }

    private void clearHscanBrake() {
        boolean diff = false;
        String logLine = null;
        synchronized (lock) {
            if (hscanBrake != -1) {
                hscanBrake = -1;
                int next = combineBrakeState(pressureBrake, hscanBrake);
                diff = brake != next;
                if (diff) {
                    brake = next;
                    boolean parked = park == 1 || gearP == 1;
                    logLine = formatBrakeDiag(brake, pressureBrake, lastPressure, hscanBrake, tcsByte2, parked);
                }
            }
        }
        if (logLine != null) Log.i(TAG, logLine);
        if (diff) kick();
    }

    /** 데이터 8바이트(0x03A1). 순정 서비스 묶음에서 한 번이라도 받았으면 @hscan_mux 쪽은 쓰지 않는다. */
    private void setTire(byte[] data, int at, boolean service) {
        if (!service && tireFromService) return;
        boolean diff;
        synchronized (lock) {
            int[] psi = tire.psi.clone(), warn = tire.warn.clone();
            if (!tire.apply(data, at)) return;
            diff = !java.util.Arrays.equals(psi, tire.psi) || !java.util.Arrays.equals(warn, tire.warn);
        }
        if (service) tireFromService = true;
        boolean liveMarked = false;
        if (!tireSeen && TirePressure.isLive(data, at)) { markTireSeen(); liveMarked = true; }
        if (diff) { noteTireSeen(); kick(); }
        else if (liveMarked) kick();
    }

    /** 순정 서비스가 저장해 둔 CAN 묶음을 읽는다(요청·송신 없음). */
    private void readTire() {
        if (hscan == null || serviceData == null) { muxTpms = HscanLampParser.FN_TPMS_1; muxTcs = -1; return; }
        try {
            byte[] all = (byte[]) serviceData.invoke(hscan);
            int at = TirePressure.find(all);
            String raw = at < 0 ? "none size=" + (all == null ? -1 : all.length)
                + (all != null && all.length > 0 && all.length <= 256 ? " hex=" + CanDump.hexMasked(all) : "")
                : HscanLampParser.hex(all, at);
            if (at >= 0) {
                if (TirePressure.hasPressure(all, at)) {
                    setTire(all, at, true);
                } else if (!tireSeen && TirePressure.isLive(all, at)) {
                    // 정차 중 센서 잠듦(0xFF)이어도 살아 있는 0x03A1 TPMS ECU 가 확인되면 칸(–)을 유지한다.
                    // tireFromService 는 실제 psi 를 받을 때만 세워 @hscan_mux 대체 경로를 막지 않는다.
                    markTireSeen();
                    kick();
                }
            } else {
                at = TirePressure.findOld(all);
                if (at >= 0) {
                    raw = "0593 " + HscanLampParser.hex(all, at, 6);
                    boolean diff;
                    synchronized (lock) {
                        int[] psi = tire.psi.clone(), warn = tire.warn.clone();
                        diff = tire.applyOld(all, at)
                                && (!java.util.Arrays.equals(psi, tire.psi) || !java.util.Arrays.equals(warn, tire.warn));
                    }
                    if (diff) { noteTireSeen(); kick(); }
                }
            }
            muxTpms = TirePressure.muxCode(all);
            muxTcs = TirePressure.tcsMuxCode(all);
            if (!raw.equals(tireLogged)) { tireLogged = raw; Log.i(TAG, "tpms service " + raw); }
        } catch (Exception error) {
            if (!"error".equals(tireLogged)) Log.w(TAG, "tpms service unavailable: " + error.getClass().getSimpleName());
            tireLogged = "error";
            muxTpms = HscanLampParser.FN_TPMS_1;
            muxTcs = -1;
        }
    }

    /**
     * 1.0.47: 순정 hscand 추상 소켓(@hscan_mux) 읽기 전용 수신.
     * 송신(OutputStream)은 절대 열지 않는다. Gen3 CAN-FD 프레임(264바이트, 헤더 ff 0b 8e 01 8b c7)에서
     * ICU_07_200ms(0x00d0) 확인 후 BCM_07_200ms(0x0022)·ICU_07(0x00d0)·ICU_04(0x00ce)의 실제 점등 비트만 읽는다.
     */
    private void startHscanLamp() {
        Thread t = new Thread(new Runnable() {
            @Override public void run() { readHscanLoop(); }
        }, "K8HscanLamp");
        t.setDaemon(true);
        hscanThread = t;
        t.start();
    }

    private void stopHscanLamp() {
        LocalSocket s = hscanSock;
        hscanSock = null;
        if (s != null) {
            try { s.close(); } catch (IOException ignored) { }
        }
        Thread t = hscanThread;
        hscanThread = null;
        if (t != null) t.interrupt();
    }

    private void readHscanLoop() {
        HscanLampParser parser = new HscanLampParser();
        byte[] rbuf = new byte[4096];
        byte[] acc = new byte[8192];
        boolean warned = false;
        while (active) {
            LocalSocket s = null;
            try {
                s = new LocalSocket();
                s.connect(new LocalSocketAddress("hscan_mux", LocalSocketAddress.Namespace.ABSTRACT));
                s.setSoTimeout(2000);
                hscanSock = s;
                warned = false;
                InputStream in = s.getInputStream();
                int accLen = 0;
                while (active) {
                    int n;
                    try {
                        n = in.read(rbuf);
                    } catch (IOException timeoutOrErr) {
                        if (!active) break;
                        String msg = timeoutOrErr.getMessage();
                        if (msg != null && (msg.contains("Try again") || msg.contains("timed out") || msg.contains("EAGAIN"))) {
                            clearHscanBrake();
                            parser.tcsBrake = -1;
                            continue;
                        }
                        throw timeoutOrErr;
                    }
                    if (n <= 0) break;
                    if (accLen + n > acc.length) accLen = 0;
                    System.arraycopy(rbuf, 0, acc, accLen, n);
                    accLen += n;
                    parser.tpmsCode = muxTpms;
                    parser.tcsCode = muxTcs;
                    int consumed = parser.feed(acc, accLen);
                    if (consumed > 0) {
                        System.arraycopy(acc, consumed, acc, 0, accLen - consumed);
                        accLen -= consumed;
                    }
                    if (parser.dirty) {
                        parser.dirty = false;
                        setHscanLamp(parser.head, parser.tail);
                    }
                    if (parser.tcsSeen) {
                        parser.tcsSeen = false;
                        parser.brakeDirty = false;
                        setHscanBrake(parser.tcsBrake, parser.tcsByte2, android.os.SystemClock.elapsedRealtime());
                    }
                    if (parser.tpmsDirty) {
                        parser.tpmsDirty = false;
                        setTire(parser.tpms1, 0, false);
                    }
                    String raw = parser.takeTpmsLog(android.os.SystemClock.elapsedRealtime());
                    if (raw != null) Log.i(TAG, "tpms raw " + raw);
                }
            } catch (IOException error) {
                if (active && !warned) {
                    Log.w(TAG, "hscan_mux unavailable: " + error.getMessage());
                    warned = true;
                }
            } finally {
                hscanSock = null;
                clearHscanBrake();
                parser.tcsBrake = -1;
                if (s != null) {
                    try { s.close(); } catch (IOException ignored) { }
                }
            }
            if (!active) break;
            try { Thread.sleep(warned ? 10000L : 3000L); }
            catch (InterruptedException ignored) { break; }
        }
    }

    /** 순정 hscand 264바이트 프레임 파서(단위 시험 가능). */
    static final class HscanLampParser {
        private static final int FRAME_LEN = 264;
        private static final int HEADER_LEN = 11;
        private static final int REC_LEN = 11;
        private static final int MAX_RECS = 22;
        private static final int FN_BCM_07 = 0x0022;
        private static final int FN_ICU_04 = 0x00ce;
        private static final int FN_ICU_07 = 0x00d0;
        // 1.0.148: CanGEN3 메시지 순번 77·78 → hscan fn(펌웨어 변환표, BCM_07 20→0x22·ICU_04 124→0xce·ICU_07 126→0xd0·
        // MFSW_01 116→0xec 로 검증한 같은 표).
        static final int FN_TPMS_1 = 0x00fc;
        static final int FN_TPMS_2 = 0x00fd;
        private static final long TPMS_LOG_MS = 5000;

        int tpmsCode = FN_TPMS_1;   // 차종별 번호(TirePressure.muxCode), -1 = 모름
        int tcsCode = -1;           // 1.0.207: 차종별 ESC_03_20ms_2 번호(TirePressure.tcsMuxCode), -1 = 미사용
        boolean seenGen3;
        boolean seenBcm07;
        int head = -1;
        int tail = -1;
        int tcsBrake = -1;
        int tcsByte2 = -1;
        boolean dirty;
        boolean tcsSeen;
        boolean brakeDirty;
        boolean tpmsDirty;
        final byte[] tpms1 = new byte[8], tpms2 = new byte[8];
        boolean seenTpms1, seenTpms2, tpmsRawChanged;
        private long tpmsLoggedAt = -TPMS_LOG_MS;

        /** 원본 8바이트가 바뀌었으면 5초에 한 번만 로그 문자열을 돌려준다(실차에서 계기판 숫자와 대조용). */
        String takeTpmsLog(long now) {
            if (!tpmsRawChanged || now - tpmsLoggedAt < TPMS_LOG_MS) return null;
            tpmsRawChanged = false;
            tpmsLoggedAt = now;
            return "fc=" + (seenTpms1 ? hex(tpms1, 0) : "-") + " fd=" + (seenTpms2 ? hex(tpms2, 0) : "-");
        }

        static String hex(byte[] b, int at) { return hex(b, at, 8); }

        static String hex(byte[] b, int at, int count) {
            StringBuilder sb = new StringBuilder(24);
            for (int i = 0; i < count; i++) {
                if (i > 0) sb.append(' ');
                int v = b[at + i] & 0xff;
                sb.append(Character.forDigit(v >> 4, 16)).append(Character.forDigit(v & 15, 16));
            }
            return sb.toString();
        }

        private void copyRaw(byte[] dst, byte[] buf, int p) {
            for (int i = 0; i < 8; i++) {
                if (dst[i] != buf[p + i]) { dst[i] = buf[p + i]; if (i >= 3) tpmsRawChanged = true; }
            }
        }

        int feed(byte[] buf, int len) {
            int pos = 0;
            while (len - pos >= FRAME_LEN) {
                if ((buf[pos] & 0xff) != 0xff || (buf[pos + 1] & 0xff) != 0x0b
                        || (buf[pos + 2] & 0xff) != 0x8e || (buf[pos + 3] & 0xff) != 0x01
                        || (buf[pos + 4] & 0xff) != 0x8b || (buf[pos + 5] & 0xff) != 0xc7) {
                    pos++;
                    continue;
                }
                int count = buf[pos + 9] & 0xff;
                if (count > MAX_RECS) count = MAX_RECS;
                int off = pos + HEADER_LEN;
                for (int r = 0; r < count; r++) {
                    int fn = ((buf[off] & 0xff) << 8) | (buf[off + 1] & 0xff);
                    int dlc = buf[off + 2] & 0xff;
                    if (dlc == 8) parseRecord(fn, buf, off + 3);
                    off += REC_LEN;
                }
                pos += FRAME_LEN;
            }
            return pos;
        }

        void parseRecord(int fn, byte[] buf, int p) {
            if (fn == FN_ICU_07) {
                seenGen3 = true;
                int h = (buf[p + 4] & 0x40) != 0 ? 2 : (buf[p + 5] & 0x01) != 0 ? 1 : 0;
                if (!seenBcm07 && h != head) {
                    head = h;
                    dirty = true;
                }
            } else if (fn == FN_ICU_04) {
                seenGen3 = true;
                int t = (buf[p + 3] & 0x01) != 0 ? 1 : 0;
                if (!seenBcm07 && t != tail) {
                    tail = t;
                    dirty = true;
                }
            } else if (fn == tpmsCode && (seenGen3 || tpmsCode != FN_TPMS_1)) {
                if (!seenTpms1) { tpmsRawChanged = true; tpmsDirty = true; }
                seenTpms1 = true;
                for (int i = 3; i < 8; i++) if (tpms1[i] != buf[p + i]) tpmsDirty = true;   // 0~2 는 CRC·카운터라 늘 바뀐다
                copyRaw(tpms1, buf, p);
            } else if (tpmsCode == FN_TPMS_1 && fn == FN_TPMS_2 && seenGen3) {
                if (!seenTpms2) tpmsRawChanged = true;
                seenTpms2 = true;
                copyRaw(tpms2, buf, p);
            } else if (fn == FN_BCM_07 && seenGen3) {
                seenBcm07 = true;
                int t = (buf[p + 4] & 0x40) != 0 ? 1 : 0;
                int h = (buf[p + 5] & 0x04) != 0 ? 2 : (buf[p + 5] & 0x01) != 0 ? 1 : 0;
                if (h != head || t != tail) {
                    head = h;
                    tail = t;
                    dirty = true;
                }
            } else if (tcsCode > 0 && fn == tcsCode) {
                int b2 = buf[p + 2] & 0xff;
                int brk = (b2 & 0x02) != 0 ? 1 : 0;   // CAN-FD BO_ 373 TCS DriverBraking (bit 81)
                tcsByte2 = b2;
                tcsSeen = true;
                if (brk != tcsBrake) {
                    tcsBrake = brk;
                    brakeDirty = true;
                }
            }
        }
    }

    // 순정 원격 진단 서비스의 저장값만 읽는다. 차종별 메서드 번호를 하드코딩하지 않는다.
    private void connectCluster() {
        if (hscanBinder != null && hscanBinder.isBinderAlive()) return;
        hscan = null;
        try {
            IBinder binder = (IBinder) Class.forName("android.os.ServiceManager")
                    .getMethod("getService", String.class).invoke(null, "tm_hscan_service");
            if (binder == null) return;
            String name = "com.hkmc.telematics.hscan.tm_interface.ITM_HSCANService";
            Class<?> api = Class.forName(name);
            hscan = Class.forName(name + "$Stub").getMethod("asInterface", IBinder.class).invoke(null, binder);
            fuelLevel = getter(api, "getFuelLevel");
            cylinderPressure = getter(api, "getCylPrsrVal");
            engineRunTime = getter(api, "getCarInfoEnginRunTime");
            if (engineRunTime == null) engineRunTime = getter(api, "getEngineRunningTime");
            serviceData = getter(api, "getOneTimeServiceData");
            try { instantEconomy = api.getMethod("getCurrentFuelEconomy", byte.class); }
            catch (NoSuchMethodException ignored) { instantEconomy = null; }
            try { economy10s = api.getMethod("get10sFuelEconomy", byte.class); }
            catch (NoSuchMethodException ignored) { economy10s = null; }
            distanceEmpty = getter(api, "getDistanceEmptyInfo");
            try { odometer = api.getMethod("getOdometer", byte.class); }
            catch (NoSuchMethodException ignored) { odometer = null; }
            try { startOdometer = api.getMethod("getStartOdometer", byte.class); }
            catch (NoSuchMethodException ignored) { startOdometer = null; }
            hscanBinder = binder;
        } catch (Exception e) {
            if (!hscanWarned) Log.w(TAG, "cluster unavailable: " + e.getClass().getSimpleName());
            hscanWarned = true;
        }
    }

    /** TMU(연료·누적·이번 주행·평균 연비)·마이컴(차폭등)·BCM 주행 시간. 반사로 읽어 없으면 그 값만 빠진다. */
    /** 설정 화면용 한 번 읽기. 문·브레이크·등화 감시를 시작하지 않는다. */
    static JSONObject readTrip(Context context) {
        StockBody body = new StockBody(context, null);
        body.readSlow(true);
        JSONObject o = body.snapshot();
        try { o.put("tpmsRaw", body.tireLogged); }   // 진단 로그에서 공기압이 안 뜨는 이유를 바로 보게
        catch (JSONException ignored) { }
        return o;
    }

    /** 1.0.182: 타차종 진단 보고서(0-vehicle.txt)용 TPMS 메타 한 줄(살아있는 인스턴스 기준, 읽기 전용). */
    String diagTpmsMeta() {
        synchronized (lock) {
            return "fromSvc=" + tireFromService + " mux=0x" + Integer.toHexString(muxTpms & 0xffff)
                + " unitRaw=" + tireUnitRaw + " known=" + tire.known()
                + " raw=" + (tireLogged == null || tireLogged.isEmpty() ? "(none)" : tireLogged);
        }
    }

    /**
     * 1.0.180: 차량 상태 분할 위젯이 닫혀 있어도 홈 차량 카드(StockVehicle)가 가솔린 평균연비·DTE 를
     * tm_hscan_service 에서 바로 갱신할 수 있도록 가벼운 정적 폴링 헬퍼를 제공한다.
     */
    private static volatile Object quickHscan;
    private static volatile IBinder quickBinder;
    private static volatile Method quickOdo, quickStartOdo, quickNow, quick10s, quickDte;

    static void refreshIceFuelQuick() {
        try {
            if (quickBinder == null || !quickBinder.isBinderAlive() || quickHscan == null) {
                IBinder binder = (IBinder) Class.forName("android.os.ServiceManager")
                    .getMethod("getService", String.class).invoke(null, "tm_hscan_service");
                if (binder == null) return;
                String name = "com.hkmc.telematics.hscan.tm_interface.ITM_HSCANService";
                Class<?> api = Class.forName(name);
                quickHscan = Class.forName(name + "$Stub").getMethod("asInterface", IBinder.class).invoke(null, binder);
                try { quickOdo = api.getMethod("getOdometer", byte.class); } catch (NoSuchMethodException ignored) { quickOdo = null; }
                try { quickStartOdo = api.getMethod("getStartOdometer", byte.class); } catch (NoSuchMethodException ignored) { quickStartOdo = null; }
                try { quickNow = api.getMethod("getCurrentFuelEconomy", byte.class); } catch (NoSuchMethodException ignored) { quickNow = null; }
                try { quick10s = api.getMethod("get10sFuelEconomy", byte.class); } catch (NoSuchMethodException ignored) { quick10s = null; }
                quickDte = getter(api, "getDistanceEmptyInfo");
                quickBinder = binder;
            }
            Object svc = quickHscan;
            if (svc == null) return;
            double km = -1, startKm = -1, now = -1, e10 = -1;
            int dteVal = -1;
            if (quickOdo != null) try { km = ((Number) quickOdo.invoke(svc, (byte) 0)).doubleValue(); } catch (Exception ignored) { }
            if (quickStartOdo != null) try { startKm = ((Number) quickStartOdo.invoke(svc, (byte) 0)).doubleValue(); } catch (Exception ignored) { }
            if (quickNow != null) try { now = ((Number) quickNow.invoke(svc, (byte) 0)).doubleValue(); } catch (Exception ignored) { }
            if (quick10s != null) try { e10 = ((Number) quick10s.invoke(svc, (byte) 0)).doubleValue(); } catch (Exception ignored) { }
            if (quickDte != null) try { dteVal = ((Number) quickDte.invoke(svc)).intValue(); } catch (Exception ignored) { }
            IceFuelTracker.sample(startKm, km, e10, now, dteVal, android.os.SystemClock.elapsedRealtime());
        } catch (Throwable ignored) { }
    }

    private void readSlow() { readSlow(false); }

    private void readSlow(boolean tripOnly) {
        connectCluster();
        int percent = -1;
        double km = -1, startKm = -1;
        long runSec = -1;
        if (!tripOnly && hscan != null && fuelLevel != null) {
            try { percent = ((Number) fuelLevel.invoke(hscan)).intValue(); }
            catch (Exception ignored) { }
        }
        if (hscan != null && odometer != null) {
            try { km = ((Number) odometer.invoke(hscan, (byte) 0)).doubleValue(); }
            catch (Exception ignored) { }
        }
        if (hscan != null && startOdometer != null) {
            try { startKm = ((Number) startOdometer.invoke(hscan, (byte) 0)).doubleValue(); }
            catch (Exception ignored) { }
        }
        if (hscan != null && engineRunTime != null) {
            try { runSec = ((Number) engineRunTime.invoke(hscan)).longValue(); }
            catch (Exception ignored) { }
        }
        double now = -1, e10 = -1;
        int dteVal = -1;
        if (hscan != null && instantEconomy != null) {
            try { now = ((Number) instantEconomy.invoke(hscan, (byte) 0)).doubleValue(); }   // 0 = km/L
            catch (Exception ignored) { }
        }
        if (hscan != null && economy10s != null) {
            try { e10 = ((Number) economy10s.invoke(hscan, (byte) 0)).doubleValue(); }   // 0 = km/L (10초 FCO 평균)
            catch (Exception ignored) { }
        }
        if (hscan != null && distanceEmpty != null) {
            try { dteVal = ((Number) distanceEmpty.invoke(hscan)).intValue(); }
            catch (Exception ignored) { }
        }
        long sampleMs = android.os.SystemClock.elapsedRealtime();
        IceFuelTracker.sample(startKm, km, e10, now, dteVal, sampleMs);
        double tripAvg = IceFuelTracker.tripAvgKmL();
        double recent10s = IceFuelTracker.recent10sKmL(sampleMs);
        int validDte = IceFuelTracker.dteKm();
        double tripDelta = (km > 0 && startKm > 0 && km >= startKm && (km - startKm) < 100000)
                ? Math.round((km - startKm) * 10.0) / 10.0 : -1;
        int runMin = (runSec >= 0 && runSec < 360000) ? (int) (runSec / 60L) : -1;
        if (percent < 0 || percent > 100) percent = -1;
        int level = !tripOnly && percent < 0 ? MediaKeys.queryBodyFuel() : -1;
        if (tmu == null) {
            try {
                Class<?> type = Class.forName("com.hkmc.tmu.TMUManager");
                tmu = type.getDeclaredConstructor(Context.class).newInstance(app);
                tmuFuel = getter(type, "getFuelTankRatio");
                tmuOdo = getter(type, "getOdometer");
                tmuTrip = getter(type, "getTripDistance");
                tmuEcon = getter(type, "getEngineAverageFuelEconomy");
            } catch (Throwable error) {
                if (tick == 1) Log.w(TAG, "tmu unavailable: " + error.getClass().getSimpleName());
            }
        }
        int ratio = (int) readTmu(tmuFuel);
        double distance = readTmu(tmuOdo), tripKm = readTmu(tmuTrip), economy = readTmu(tmuEcon);
        synchronized (lock) {
            clusterFuel = percent;
            nodeFuel = level;
            tmuRatio = ratio;
            odo = km > 0 && km < 10000000 ? Math.floor(km) : distance;
            hscanTrip = tripDelta;
            trip = tripKm;
            tmin = runMin;
            econ = economy;
            econTrip = tripAvg;
            econ10s = recent10s;
            econNow = now > 0 && now < 100 ? Math.round(now * 10.0) / 10.0 : -1;
            dte = validDte;
        }
        readTire();
        if (tripOnly) return;
        if (!micomMissing) {
            try {
                if (micom == null) {
                    Class<?> type = Class.forName("com.hkmc.micom.VehicleInfoManager");
                    micom = type.getDeclaredConstructor(Context.class).newInstance(app);
                    micomTail = type.getMethod("getAvTailStatus");
                    micomGearP = getter(type, "getGearPStatus");
                }
                Object v = micomTail.invoke(micom);
                int t = v instanceof Boolean ? (((Boolean) v) ? 1 : 0) : v instanceof Number ? ((Number) v).intValue() : -1;
                int gp = -1;
                if (micomGearP != null) {
                    try {
                        Object g = micomGearP.invoke(micom);
                        gp = g instanceof Boolean ? (((Boolean) g) ? 1 : 0) : g instanceof Number ? (((Number) g).intValue() != 0 ? 1 : 0) : -1;
                    } catch (Exception ignored) { }
                }
                gearP = gp;
                synchronized (lock) { tail = t; }
            } catch (Throwable error) {
                micomMissing = true;
                Log.w(TAG, "micom unavailable: " + error.getClass().getSimpleName());
            }
        }
        // 순정 단위 설정(USMManager.getTireAirPressure, 값만 돌려주는 getter). 숫자와 psi·kPa·bar 의
        // 대응은 아직 실차 미확인이라 화면은 CAN 원래 단위인 psi 로 두고 기록만 한다.
        if (!usmMissing) {
            try {
                if (usm == null) {
                    Class<?> type = Class.forName("com.hkmc.usm.USMManager");
                    usm = type.getConstructor(Context.class).newInstance(app);
                    usmTireUnit = type.getMethod("getTireAirPressure");
                }
                int u = ((Number) usmTireUnit.invoke(usm)).intValue();
                synchronized (lock) { tireUnitRaw = u; }
            } catch (Throwable error) {
                usmMissing = true;
                Log.w(TAG, "usm tire unit unavailable: " + error.getClass().getSimpleName());
            }
        }
        Binding b = binding;
        if (b != null) {
            long d = b.driveTime();
            synchronized (lock) { driveTime = d; }
        }
    }

    private static Method getter(Class<?> type, String name) {
        try { return type.getMethod(name); }
        catch (Exception ignored) { return null; }
    }

    private double readTmu(Method method) {
        if (method == null) return -1;
        try { return ((Number) method.invoke(tmu)).doubleValue(); }
        catch (Exception ignored) { return -1; }
    }

    private static final class Binding {
        final BCMManager manager;
        private final Door doorListener;
        private final Lamp lampListener;
        private final Park parkListener;
        private final Window windowListener;
        private final StockBody owner;
        private Field lampStatus;
        private Method lampState;

        private final Method[] detailWinGetters = new Method[4];

        Binding(StockBody owner) {
            this.owner = owner;
            manager = new BCMManager(owner.app);
            // 1.0.241: 첫 add*Listener 가 BCMService.registerBCMListener() 를 부르며 onWindowDetailOpenStateChanged 초기값을
            // 곧바로 쏘므로(EV6 실차 로그 00:41:29.260) windowListener 를 가장 먼저 등록해 초기 이벤트를 놓치지 않는다.
            windowListener = add(new Window(owner));
            doorListener = add(new Door(owner));
            lampListener = add(new Lamp(owner));
            parkListener = add(new Park(owner));
            String[] dNames = {"getDrvWdwDetailOpenState", "getAstWdwDetailOpenState", "getRLWdwDetailOpenState", "getRRWdwDetailOpenState"};
            for (int i = 0; i < 4; i++) {
                try { detailWinGetters[i] = manager.getClass().getMethod(dNames[i]); }
                catch (Exception ignored) { detailWinGetters[i] = null; }
            }
            // BCMManager 인스턴스 내부 캐시만 읽는다. 요청형 getLampState(I)V는 사용하지 않는다.
            try {
                lampStatus = BCMManager.class.getDeclaredField("mLampStatus");
                lampStatus.setAccessible(true);
                lampState = lampStatus.getType().getDeclaredMethod("getState", int.class);
                lampState.setAccessible(true);
            } catch (Exception e) {
                lampState = null;
                Log.w(TAG, "lamp cache unavailable: " + e.getClass().getSimpleName());
            }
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

        private int cachedHead() {
            if (lampState == null) return -1;
            try {
                Object cache = lampStatus.get(manager);
                if (cache == null) return -1;
                int value = ((Number) lampState.invoke(cache, 2)).intValue();
                return value >= 0 && value <= 2 ? value : -1;
            } catch (Exception ignored) { return -1; }
        }

        /** 값만 돌려주는 getter(요청을 보내지 않음). 실패한 값은 건너뛴다. */
        void readValues() {
            int[] windows = {get(0), get(1), get(2), get(3)};
            int[] dWindows = {getDetailWin(0), getDetailWin(1), getDetailWin(2), getDetailWin(3)};
            int roof = get(4), tr = get(5), ep = get(6), no = get(7);
            synchronized (owner.lock) {
                for (int i = 0; i < windows.length; i++) {
                    int w = winState(windows[i]);
                    int prev = owner.winPoll[i];
                    owner.winPoll[i] = w;
                    if (w >= 0 && (windowListener == null || owner.winEvent[i] < 0 || (prev >= 0 && w != prev))) {
                        owner.winEvent[i] = w;
                    }
                    int dw = winDetailState(dWindows[i]);
                    if (dw >= 0 && owner.winDetail[i] < 0) {
                        owner.winDetail[i] = dw;
                    }
                }
                owner.combineWinLocked();
                int head = cachedHead();
                if (head > 0) owner.headSeenOn = true;
                if (owner.headEvent < 0 || (head != owner.headCache && (owner.headCache >= 0 || head > 0))) {
                    owner.lamp[2] = head >= 0 ? head : owner.headEvent;
                }
                owner.headCache = head;
                owner.sunroof = roof == 0 || roof == 1 ? roof : -1;
                owner.trunk = tr == 0 || tr == 1 ? tr : -1;
                owner.epb = ep;
                owner.notch = no;
            }
        }

        private int getDetailWin(int which) {
            Method m = detailWinGetters[which];
            if (m == null) return -1;
            try { return ((Number) m.invoke(manager)).intValue(); }
            catch (Throwable error) { return -1; }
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
        @Override public void onWindowDetailOpenStateChanged(int drv, int ast, int rl, int rr) { owner.setWindowDetails(drv, ast, rl, rr); }
    }
}
