package io.github.k8home;

import android.content.Context;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import java.util.ArrayList;
import java.util.List;

/**
 * 1.0.113 (Phase 2): 앱 전체 공조·시트 상태와 제어를 단일화하는 싱글톤 컨트롤러 (Single Source of Truth).
 *
 * 설계 원칙:
 * - 전용 단일 워커 스레드("k8-climate")에서 모든 DATC/BCM/VR/USM I/O 와 제어 명령을 직렬 수행한다.
 * - 구독 스코프별 참조 카운트(refCount):
 *     · SCOPE_WEATHER (홈·분할날씨·날씨위젯) : 읽기 전용 DATC 리스너 1개만 유지 (BCM/VR/USM 폴링 안 함)
 *     · SCOPE_FULL    (공조바·공조시트)       : 단일 StockCabin(DATC+BCM+VR+USM) 활성 + 800ms 유휴 폴링
 * - 명령 직후 2초간 150ms fast-poll 후 유휴 주기로 자동 복귀하며, Binder 단절 시 자동 재연결한다.
 * - 모든 제어 명령은 단일 dispatch() 진입점에서 옵션/MTC 가드를 거친 뒤 기존 검증된 StockCabin 규격 그대로 송신한다.
 * - 공조바와 공조시트가 같은 StockCabin 인스턴스를 공유하므로 frontDefog 1.5초 보정 취소 및 낙관적 풍향(pendingMode)이 동기화된다.
 */
final class ClimateController {
    private static final String TAG = "K8ClimateCtrl";

    static final int SCOPE_WEATHER = 1;
    static final int SCOPE_FULL = 2;

    private static final long IDLE_POLL_MS = 800L;
    private static final long FAST_POLL_MS = 150L;
    private static final long FAST_POLL_WINDOW_MS = 2000L;
    private static final long PENDING_MODE_MS = 4000L;

    interface Listener {
        void onClimateState(ClimateState state);
    }

    private static final class Entry {
        final Listener listener;
        final int scope;
        Entry(Listener listener, int scope) {
            this.listener = listener;
            this.scope = scope;
        }
    }

    private static ClimateController instance;

    static synchronized ClimateController get(Context context) {
        if (instance == null) {
            instance = new ClimateController(context.getApplicationContext());
        }
        return instance;
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private final HandlerThread workerThread;
    private final Handler worker;
    private final StockClimate stockClimate;
    private final StockCabin stockCabin;

    private final Object subLock = new Object();
    private final List<Entry> entries = new ArrayList<Entry>();
    private int weatherRefs;
    private int fullRefs;

    private boolean weatherActive;
    private boolean fullActive;
    private long fastPollUntil;
    private int pendingMode = -1;
    private long pendingModeUntil;

    private volatile ClimateState latest = ClimateState.EMPTY;
    private volatile ClimateState emulatorOverride;
    private String lastWeatherSig = "";
    private String lastFullSig = "";

    private ClimateController(Context app) {
        workerThread = new HandlerThread("k8-climate");
        workerThread.start();
        worker = new Handler(workerThread.getLooper());
        stockClimate = new StockClimate(app, onDriverPush, worker);
        stockCabin = new StockCabin(app);
        stockCabin.setPushCallback(new Runnable() {
            @Override public void run() {
                worker.removeCallbacks(onDriverPush);
                worker.post(onDriverPush);
            }
        });
    }

    ClimateState latest() {
        return latest;
    }

    void subscribe(int scope, final Listener listener) {
        if (listener == null) return;
        final int normalizedScope = scope == SCOPE_FULL ? SCOPE_FULL : SCOPE_WEATHER;
        boolean added = false;
        synchronized (subLock) {
            for (int i = 0; i < entries.size(); i++) {
                Entry e = entries.get(i);
                if (e.listener == listener) {
                    if (e.scope == normalizedScope) return;
                    if (e.scope == SCOPE_FULL) fullRefs--; else weatherRefs--;
                    entries.set(i, new Entry(listener, normalizedScope));
                    if (normalizedScope == SCOPE_FULL) fullRefs++; else weatherRefs++;
                    added = true;
                    break;
                }
            }
            if (!added) {
                entries.add(new Entry(listener, normalizedScope));
                if (normalizedScope == SCOPE_FULL) fullRefs++; else weatherRefs++;
            }
        }
        final ClimateState snap = latest;
        if (Looper.myLooper() == Looper.getMainLooper()) {
            listener.onClimateState(snap);
        } else {
            main.post(new Runnable() {
                @Override public void run() {
                    if (isSubscribed(listener)) listener.onClimateState(latest);
                }
            });
        }
        worker.post(reconcileTask);
    }

    void unsubscribe(Listener listener) {
        if (listener == null) return;
        synchronized (subLock) {
            for (int i = entries.size() - 1; i >= 0; i--) {
                Entry e = entries.get(i);
                if (e.listener == listener) {
                    entries.remove(i);
                    if (e.scope == SCOPE_FULL) fullRefs--; else weatherRefs--;
                }
            }
        }
        worker.post(reconcileTask);
    }

    private boolean isSubscribed(Listener listener) {
        synchronized (subLock) {
            for (int i = 0; i < entries.size(); i++) {
                if (entries.get(i).listener == listener) return true;
            }
            return false;
        }
    }

    /** 모든 공조·시트·핸들·성애 제거 제어의 단일 진입점. 옵션/MTC 가드 후 기존 검증된 송신 규격 호출. */
    void dispatch(final String action, final int value) {
        if (action == null || action.isEmpty()) return;
        worker.post(new Runnable() {
            @Override public void run() {
                ClimateState cur = latest;
                if (!cur.isActionAllowed(action)) {
                    Log.i(TAG, "BLOCKED action=" + action + " val=" + value
                        + " mode=" + cur.climateMode + " mtc=" + cur.frontMtc
                        + " drvOpt=" + cur.drvOpt + " astOpt=" + cur.astOpt + " swOpt=" + cur.swOpt);
                    return;
                }
                if ("mode".equals(action) && value >= 1 && value <= 4) {
                    pendingMode = value;
                    pendingModeUntil = SystemClock.uptimeMillis() + PENDING_MODE_MS;
                } else if ("off".equals(action) || "auto".equals(action) || "defog".equals(action)) {
                    pendingMode = -1;
                }
                boolean sent = sendVerifiedCommand(action, value);
                Log.i(TAG, "DISPATCH action=" + action + " val=" + value + " sent=" + sent);
                if (emulatorOverride == null) {
                    fastPollUntil = SystemClock.elapsedRealtime() + FAST_POLL_WINDOW_MS;
                    sampleAndPublish(false);
                    worker.removeCallbacks(pollTask);
                    if (fullActive) worker.postDelayed(pollTask, FAST_POLL_MS);
                } else if ("mode".equals(action) && value >= 1 && value <= 4) {
                    // 에뮬레이터 오버라이드 중에도 낙관적 풍향 반영 확인 가능
                    ClimateState.Builder eb = emulatorOverride.toBuilder();
                    eb.mode = value;
                    publishState(eb.build(), true);
                }
            }
        });
    }

    /** 기존 StockCabin 실차 검증 송신 규격을 한 줄도 변경하지 않고 그대로 호출한다. */
    private boolean sendVerifiedCommand(String action, int value) {
        if (action.startsWith("seat-")) {
            int dash = action.lastIndexOf('-');
            if (dash <= 5) return false;
            String which = action.substring(5, dash);
            boolean heat = action.endsWith("-heat");
            return stockCabin.seat(which, heat, value);
        }
        if ("wheel".equals(action)) return stockCabin.wheel();
        if ("auto".equals(action)) return stockCabin.climate(StockCabin.C_AUTO, 1);
        if ("ac".equals(action)) return stockCabin.climate(StockCabin.C_AC, value == 1 ? 0 : 1);
        if ("defog".equals(action)) return stockCabin.frontDefog(value != 1);
        if ("rdefog".equals(action)) return stockCabin.rearDefog();
        if ("intake".equals(action)) return stockCabin.climate(StockCabin.C_INTAKE, value == 1 ? 0 : 1);
        if ("sync".equals(action)) return stockCabin.climate(StockCabin.C_SYNC, value == 1 ? 1 : 2);
        if ("aircln".equals(action)) return stockCabin.climate(StockCabin.C_AIR_CLEANING, value == 1 ? 0 : 1);
        if ("mode".equals(action)) return value >= 1 && value <= 5 && stockCabin.climate(StockCabin.C_BLOWER_MODE, value);
        if ("off".equals(action)) return stockCabin.climate(StockCabin.C_OFF_REQ, 1);
        if ("fan".equals(action)) return value >= 1 && value <= 8 && stockCabin.climate(StockCabin.C_BLOWER_LEVEL, value + 1);
        if ("temp-dr".equals(action) || "temp-ps".equals(action)) {
            if (value != 1 && value != 2) return false;
            return stockCabin.climate("temp-dr".equals(action) ? StockCabin.C_TEMP_DR_UPDN : StockCabin.C_TEMP_PS_UPDN, value);
        }
        return false;
    }

    /**
     * 1.0.133: HMG 분할화면 ClimateCard 버튼(1..9) → 기존 검증된 좌석·핸들 제어 경로 그대로 전달.
     * 1/2 운전석 열선·통풍, 3/4 동승석 열선·통풍, 5/6 뒷좌석 왼쪽, 7/8 뒷좌석 오른쪽, 9 핸들 열선.
     */
    boolean dispatchSplitSeatAction(final int action) {
        if (action < 1 || action > 9) return false;
        worker.post(new Runnable() {
            @Override public void run() {
                ClimateState cur = latest;
                String key;
                int val;
                switch (action) {
                    case 1: key = "seat-drv-heat"; val = cur.drv; break;
                    case 2: key = "seat-drv-vent"; val = cur.drv; break;
                    case 3: key = "seat-ast-heat"; val = cur.ast; break;
                    case 4: key = "seat-ast-vent"; val = cur.ast; break;
                    case 5: key = "seat-rl-heat";  val = cur.rl;  break;
                    case 6: key = "seat-rl-vent";  val = cur.rl;  break;
                    case 7: key = "seat-rr-heat";  val = cur.rr;  break;
                    case 8: key = "seat-rr-vent";  val = cur.rr;  break;
                    case 9: key = "wheel";         val = 0;       break;
                    default: return;
                }
                if (!cur.isActionAllowed(key)) {
                    Log.i(TAG, "SPLIT BLOCKED action=" + action + " key=" + key);
                    return;
                }
                boolean sent = sendVerifiedCommand(key, val);
                Log.i(TAG, "SPLIT DISPATCH action=" + action + " key=" + key + " cur=" + val + " sent=" + sent);
                if (emulatorOverride == null) {
                    fastPollUntil = SystemClock.elapsedRealtime() + FAST_POLL_WINDOW_MS;
                    sampleAndPublish(false);
                    worker.removeCallbacks(pollTask);
                    if (fullActive) worker.postDelayed(pollTask, FAST_POLL_MS);
                } else {
                    applyEmulatorSplitStep(action);
                }
            }
        });
        return true;
    }

    /** 첫 분할화면 구독 직후 워커 스레드의 초기 샘플 완료를 짧게 기다린다(백그라운드/바인더 스레드 전용). */
    void awaitSample(long timeoutMs) {
        if (Looper.myLooper() == workerThread.getLooper() || Looper.myLooper() == Looper.getMainLooper()) return;
        final java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
        worker.post(new Runnable() {
            @Override public void run() {
                if (emulatorOverride == null && fullActive && latest.toSplitBridgeState() == null) {
                    sampleAndPublish(false);
                }
                latch.countDown();
            }
        });
        try { latch.await(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS); }
        catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
    }

    private void applyEmulatorSplitStep(int action) {
        ClimateState cur = emulatorOverride;
        if (cur == null) return;
        ClimateState.Builder eb = cur.toBuilder();
        switch (action) {
            case 1: eb.drv = nextSeatStep(cur.drvOpt, true, cur.drv); break;
            case 2: eb.drv = nextSeatStep(cur.drvOpt, false, cur.drv); break;
            case 3: eb.ast = nextSeatStep(cur.astOpt, true, cur.ast); break;
            case 4: eb.ast = nextSeatStep(cur.astOpt, false, cur.ast); break;
            case 5: eb.rl = nextSeatStep(cur.rlOpt, true, cur.rl); break;
            case 6: eb.rl = nextSeatStep(cur.rlOpt, false, cur.rl); break;
            case 7: eb.rr = nextSeatStep(cur.rrOpt, true, cur.rr); break;
            case 8: eb.rr = nextSeatStep(cur.rrOpt, false, cur.rr); break;
            case 9:
                eb.wheelState = cur.effectiveWheelState() == 1 ? 0 : 1;
                eb.swStep1 = 0;
                eb.swStep2 = 0;
                break;
            default: return;
        }
        ClimateState next = eb.build();
        emulatorOverride = next;
        publishState(next, true);
    }

    private static int nextSeatStep(int opt, boolean heat, int current) {
        boolean twoStep = ClimateState.seatSteps(opt) == 2;
        int[] cycle = heat
            ? (twoStep ? new int[] {8, 6, 2} : new int[] {8, 7, 6, 2})
            : (twoStep ? new int[] {5, 3, 2} : new int[] {5, 4, 3, 2});
        int cur = current;
        if (twoStep && heat && cur == 7) cur = 8;
        if (twoStep && !heat && cur == 4) cur = 5;
        int next = cycle[0];
        for (int i = 0; i < cycle.length - 1; i++) if (cycle[i] == cur) next = cycle[i + 1];
        if (cur == cycle[cycle.length - 2]) next = 2;
        return next;
    }

    /** 에뮬레이터 통합 E2E 전용 상태 주입(NavBarService.isEmulator() 가드 뒤에서만 호출). */
    void setEmulatorOverride(final ClimateState state) {
        worker.post(new Runnable() {
            @Override public void run() {
                emulatorOverride = state;
                pendingMode = -1;
                if (state != null) {
                    publishState(state, true);
                } else {
                    sampleAndPublish(true);
                }
            }
        });
    }

    private final Runnable reconcileTask = new Runnable() {
        @Override public void run() {
            boolean wantWeather;
            boolean wantFull;
            synchronized (subLock) {
                wantWeather = (weatherRefs + fullRefs) > 0;
                wantFull = fullRefs > 0;
            }
            if (wantWeather && !weatherActive) {
                weatherActive = true;
                stockClimate.startSync();
            } else if (!wantWeather && weatherActive) {
                weatherActive = false;
                stockClimate.stopSync();
            }
            if (wantFull && !fullActive) {
                fullActive = true;
                stockCabin.listen(true);
                stockCabin.listenVr(true);
                sampleAndPublish(false);
                worker.removeCallbacks(pollTask);
                worker.postDelayed(pollTask, IDLE_POLL_MS);
            } else if (!wantFull && fullActive) {
                fullActive = false;
                worker.removeCallbacks(pollTask);
                stockCabin.listen(false);
                stockCabin.listenVr(false);
            } else if (wantWeather && emulatorOverride == null) {
                sampleAndPublish(false);
            }
        }
    };

    private final Runnable onDriverPush = new Runnable() {
        @Override public void run() {
            if (emulatorOverride != null) return;
            sampleAndPublish(false);
        }
    };

    private final Runnable pollTask = new Runnable() {
        @Override public void run() {
            if (!fullActive) return;
            if (emulatorOverride == null) {
                stockClimate.checkAliveSync();
                stockCabin.checkBindersAndReconnect();
                sampleAndPublish(false);
            }
            long delay = SystemClock.elapsedRealtime() < fastPollUntil ? FAST_POLL_MS : IDLE_POLL_MS;
            worker.removeCallbacks(this);
            worker.postDelayed(this, delay);
        }
    };

    private void sampleAndPublish(boolean force) {
        if (emulatorOverride != null) return;
        ClimateState.Builder b = new ClimateState.Builder();
        if (weatherActive) stockClimate.fillBuilder(b);
        if (fullActive) stockCabin.fillState(b);
        if (pendingMode >= 1) {
            if (b.mode == pendingMode || SystemClock.uptimeMillis() >= pendingModeUntil) {
                pendingMode = -1;
            } else {
                b.mode = pendingMode;
            }
        }
        publishState(b.build(), force);
    }

    private void publishState(final ClimateState next, boolean force) {
        String wSig = next.weatherSignature();
        String fSig = next.fullSignature();
        final boolean weatherChanged = force || !wSig.equals(lastWeatherSig);
        final boolean fullChanged = force || !fSig.equals(lastFullSig);
        if (!weatherChanged && !fullChanged) return;
        lastWeatherSig = wSig;
        lastFullSig = fSig;
        latest = next;
        final List<Listener> targets = new ArrayList<Listener>();
        synchronized (subLock) {
            for (int i = 0; i < entries.size(); i++) {
                Entry e = entries.get(i);
                if (e.scope == SCOPE_FULL ? fullChanged : weatherChanged) {
                    targets.add(e.listener);
                }
            }
        }
        if (targets.isEmpty()) return;
        main.post(new Runnable() {
            @Override public void run() {
                for (int i = 0; i < targets.size(); i++) {
                    Listener l = targets.get(i);
                    if (isSubscribed(l)) l.onClimateState(next);
                }
            }
        });
    }
}
