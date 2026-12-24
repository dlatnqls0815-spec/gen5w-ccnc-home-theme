package io.github.k8home;

import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.ServiceConnection;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;

import org.json.JSONException;
import org.json.JSONObject;

import java.lang.reflect.Method;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * K8 Gen5W (Android 4.4.2 / API 19) 순정 퀵 컨트롤 7개 기능 네이티브 연동 모듈.
 *
 * - 빠른 제어(밝기·음량 슬라이더 코얼레싱·음소거·상태 조회)는 fastWorker 에서,
 *   대기가 필요한 작업(음성 메모 서비스 바인딩·후석 취침 1.5초 검증·화면 끄기 300ms 검증)은
 *   별도 asyncWorker 에서 실행해 슬라이더가 지연되지 않도록 격리한다.
 * - Settings.System 직접 쓰기는 수행하지 않고 순정 매니저 Binder/공식 서비스만 호출한다.
 * - ThemePrefs.quickWrite (오디오는 soundWrite 포함) 스위치와 폴백 3초 쿨다운을 지킨다.
 */
final class StockQuickControl {
    private static final String TAG = "K8QuickControl";

    private static final int STREAM_NAVI_VOICE = 3;
    private static final int GROUP_NAVI_VOICE = 6;
    private static final int STREAM_NAVI_EFFECT = 69;
    private static final int GROUP_NAVI_EFFECT = 64;
    private static final int MEMBER_MIN = 6;
    private static final int MEMBER_MAX = 7;

    private static final int BRIGHT_OPT_AUTO = 1;
    private static final int BRIGHT_OPT_MANUAL = 2;
    private static final int DIM_AUTO = 0;
    private static final int DIM_MANUAL = 3;

    private static final int PENDING_NONE = Integer.MIN_VALUE;
    private static final long FALLBACK_COOLDOWN_MS = 3000L;
    private static final long BRIGHT_ECHO_IGNORE_MS = 1200L;

    private static final String ACTION_NAVI_MUTE = "android.intent.action.VIT_NOTI_NAVI_MUTE_STATE";
    private static final String ACTION_VOICE_MEMO = "com.mobis.action.VOICE_MEMO";
    private static final String EXTRA_VOICE_MEMO_RECORDING = "com.mobis.extra.VOICE_MEMO_RECORDING";
    private static final String ACTION_QUIET_MODE = "mobis.intent.action.QUIET_MODE";
    private static final String EXTRA_QUIET_MODE_ON = "mobis.intent.extra.QUIET_MODE_ON";
    private static final String ACTION_RSM_CHANGED = "com.mobis.action.CHANGED_RSM_STATUS";
    private static final String ACTION_REAR_MODE_ONOFF = "com.hkmc.mobis.quiet.action.MODE_ONOFF";
    private static final String ACTION_MODIFIED_BLF = "com.hkmc.display.action.MODIFIED_BLF";
    private static final String ACTION_REMOTE_VOICEMEMO = "android.intent.action.REMOTE_VOICEMEMO_SERVICE";
    private static final String VOICEMEMO_PKG = "com.daudio.app.voicememo";
    private static final String VOICEMEMO_SVC = "com.daudio.app.voicememo.service.VoiceMemoService";
    private static final String VOICEMEMO_IFACE = "com.hkmc.remote.misc.IRemoteVoiceMemoService";
    private static final String REAR_CARE_PKG = "com.android.rear_care";

    interface Listener {
        void onStateChanged(JSONObject state);
        void onFallback(String feature, String reason);
    }

    private final Context app;
    private final Listener listener;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService fastWorker = Executors.newSingleThreadExecutor(new NamedDaemonFactory("K8QuickControl"));
    private final ExecutorService asyncWorker = Executors.newSingleThreadExecutor(new NamedDaemonFactory("K8QuickControlAsync"));

    private final ConcurrentHashMap<String, Long> fallbackCooldown = new ConcurrentHashMap<String, Long>();

    // 슬라이더 코얼레싱: 드래그 중 쌓인 중간값은 버리고 최신 1건만 순정 Binder 로 송신
    private final AtomicInteger pendingBright = new AtomicInteger(PENDING_NONE);
    private final AtomicBoolean pendingBrightCommit = new AtomicBoolean(false);
    private final AtomicBoolean brightDraining = new AtomicBoolean(false);

    private final AtomicInteger pendingNaviVoice = new AtomicInteger(PENDING_NONE);
    private final AtomicBoolean pendingNaviVoiceCommit = new AtomicBoolean(false);
    private final AtomicBoolean naviVoiceDraining = new AtomicBoolean(false);

    private final AtomicInteger pendingNaviEffect = new AtomicInteger(PENDING_NONE);
    private final AtomicBoolean pendingNaviEffectCommit = new AtomicBoolean(false);
    private final AtomicBoolean naviEffectDraining = new AtomicBoolean(false);

    private volatile boolean registered;
    private volatile boolean shutdown;
    private final AtomicBoolean voiceBusy = new AtomicBoolean(false);
    private final AtomicBoolean rearBusy = new AtomicBoolean(false);
    private final AtomicReference<CountDownLatch> rearWaitLatch = new AtomicReference<CountDownLatch>(null);

    // 캐시된 순정 매니저 (반복 생성 및 UserProfileManager 중복 Binder 호출 방지)
    private volatile Object cachedVideoMgr;
    private volatile Object cachedAudioMgr;
    private volatile Object cachedPowerMgr;
    private volatile Object cachedVoiceMgr;
    private volatile String cachedDriverSuffix = "_dr1";

    // 상태 캐시
    private volatile boolean brightAvailable;
    private volatile boolean brightAuto = true;
    private volatile int brightLevel = 50;
    private volatile int brightMin = 10;
    // 1 주간, 0 야간, -1 모름(test152: 읽기 전엔 보내지 않는다. 예전엔 기본 주간이라 밤에 켜면 주간 테마가 잠깐 보였다).
    private volatile int brightDay = -1;
    private volatile boolean brightLocalWritten;
    private volatile boolean brightSeeded;
    private volatile long lastBrightWriteAt;
    private volatile int lastLoggedBrightRaw = Integer.MIN_VALUE;
    private volatile int lastLoggedBrightMinRaw = Integer.MIN_VALUE;

    private volatile boolean audioAvailable;
    private volatile int naviVoice = 16;
    private volatile int naviVoiceMin = 0;
    private volatile int naviVoiceMax = 45;
    private volatile boolean naviVoiceVolMuted;
    private volatile boolean naviAppMuted;
    private volatile int lastNonZeroNaviVoice = 16;

    private volatile int naviEffect = 14;
    private volatile int naviEffectMin = 0;
    private volatile int naviEffectMax = 45;
    private volatile boolean naviEffectMuted;
    private volatile int lastNonZeroNaviEffect = 14;

    private volatile boolean voiceRecording;
    private volatile boolean rearSleep;
    private volatile boolean displayOff;
    private volatile boolean wifiAvailable = true;
    private volatile boolean wifiEnabled;
    private volatile boolean wifiBusy;
    private volatile boolean wifiConnected;
    private volatile int wifiLevel = -1;
    private final AtomicInteger wifiToggleSeq = new AtomicInteger();
    private volatile int lastLoggedVoiceStatus = Integer.MIN_VALUE;

    private static final class NamedDaemonFactory implements ThreadFactory {
        private final String name;
        NamedDaemonFactory(String name) { this.name = name; }
        @Override public Thread newThread(Runnable r) {
            Thread t = new Thread(r, name);
            t.setDaemon(true);
            return t;
        }
    }

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (shutdown || intent == null || intent.getAction() == null) return;
            String action = intent.getAction();
            if (ACTION_NAVI_MUTE.equals(action)) {
                int val = intent.getIntExtra("Value", -1);
                if (val >= 0) {
                    naviAppMuted = (val != 0);
                    notifyState();
                }
            } else if (ACTION_VOICE_MEMO.equals(action)) {
                if (intent.hasExtra(EXTRA_VOICE_MEMO_RECORDING)) {
                    voiceRecording = intent.getBooleanExtra(EXTRA_VOICE_MEMO_RECORDING, false);
                    notifyState();
                }
            } else if (ACTION_QUIET_MODE.equals(action)) {
                if (intent.hasExtra(EXTRA_QUIET_MODE_ON)) {
                    rearSleep = intent.getBooleanExtra(EXTRA_QUIET_MODE_ON, false);
                    CountDownLatch latch = rearWaitLatch.get();
                    if (latch != null) latch.countDown();
                    notifyState();
                }
            } else if (ACTION_RSM_CHANGED.equals(action)) {
                CountDownLatch latch = rearWaitLatch.get();
                if (latch != null) latch.countDown();
                refresh();
            } else if (ACTION_MODIFIED_BLF.equals(action)) {
                if (SystemClock.elapsedRealtime() - lastBrightWriteAt < BRIGHT_ECHO_IGNORE_MS) return;
                refresh();
            } else if (WifiManager.WIFI_STATE_CHANGED_ACTION.equals(action)) {
                int state = intent.getIntExtra(WifiManager.EXTRA_WIFI_STATE, WifiManager.WIFI_STATE_UNKNOWN);
                applyWifiState(state);
                if (state == WifiManager.WIFI_STATE_ENABLED) {
                    refreshWifiOnly();
                } else {
                    notifyState();
                }
            } else if (WifiManager.NETWORK_STATE_CHANGED_ACTION.equals(action)
                    || WifiManager.RSSI_CHANGED_ACTION.equals(action)
                    || ConnectivityManager.CONNECTIVITY_ACTION.equals(action)) {
                refreshWifiOnly();
            }
        }
    };

    StockQuickControl(Context context, Listener listener) {
        this.app = context.getApplicationContext();
        this.listener = listener;
    }

    void start() {
        if (shutdown || registered) return;
        IntentFilter filter = new IntentFilter();
        filter.addAction(ACTION_NAVI_MUTE);
        filter.addAction(ACTION_VOICE_MEMO);
        filter.addAction(ACTION_QUIET_MODE);
        filter.addAction(ACTION_RSM_CHANGED);
        filter.addAction(ACTION_MODIFIED_BLF);
        filter.addAction(WifiManager.WIFI_STATE_CHANGED_ACTION);
        filter.addAction(WifiManager.NETWORK_STATE_CHANGED_ACTION);
        filter.addAction(WifiManager.RSSI_CHANGED_ACTION);
        filter.addAction(ConnectivityManager.CONNECTIVITY_ACTION);
        try {
            app.registerReceiver(receiver, filter);
            registered = true;
        } catch (RuntimeException ignored) { }
    }

    void stop() {
        if (!registered) return;
        registered = false;
        try { app.unregisterReceiver(receiver); } catch (RuntimeException ignored) { }
    }

    void shutdown() {
        shutdown = true;
        stop();
        CountDownLatch latch = rearWaitLatch.getAndSet(null);
        if (latch != null) latch.countDown();
        fastWorker.shutdownNow();
        asyncWorker.shutdownNow();
        dropVoiceBinding();
    }

    JSONObject snapshot() {
        JSONObject out = new JSONObject();
        try {
            out.put("quickWrite", ThemePrefs.quickWrite(app));
            out.put("soundWrite", ThemePrefs.soundWrite(app));
            out.put("brightAvailable", brightAvailable);
            out.put("brightAuto", brightAuto);
            out.put("brightLevel", brightLevel);
            out.put("brightMin", brightMin);
            if (brightDay >= 0) out.put("brightDay", brightDay == 1);
            out.put("audioAvailable", audioAvailable);
            out.put("naviVoice", naviVoice);
            out.put("naviVoiceMin", naviVoiceMin);
            out.put("naviVoiceMax", naviVoiceMax);
            out.put("naviAppMuted", naviAppMuted);
            out.put("naviVoiceMuted", naviVoiceVolMuted || naviAppMuted || naviVoice == 0);
            out.put("naviEffect", naviEffect);
            out.put("naviEffectMin", naviEffectMin);
            out.put("naviEffectMax", naviEffectMax);
            out.put("naviEffectMuted", naviEffectMuted || naviEffect == 0);
            out.put("voiceRecording", voiceRecording);
            out.put("voiceBusy", voiceBusy.get());
            out.put("rearSleep", rearSleep);
            out.put("displayOff", displayOff);
            out.put("wifiAvailable", wifiAvailable);
            out.put("wifiEnabled", wifiEnabled);
            out.put("wifiBusy", wifiBusy);
            out.put("wifiConnected", wifiConnected);
            out.put("wifiLevel", wifiLevel);
        } catch (JSONException ignored) { }
        return out;
    }

    void refresh() {
        if (shutdown) return;
        submitFast(new Runnable() {
            @Override public void run() {
                readAllLocked();
                notifyState();
            }
        });
    }

    /** 1. 화면 끄기: MicomPowerManager.setScreenOn(false) → 300ms 후 isDisplayOffMode() 검증 → BlackScreenManager → 폴백 */
    void turnDisplayOff() {
        if (shutdown) return;
        if (!ThemePrefs.quickWrite(app)) {
            notifyFallback("displayOff", "퀵 컨트롤 직접 제어가 꺼져 있어 대기 화면으로 이동합니다.");
            return;
        }
        submitAsync(new Runnable() {
            @Override public void run() {
                boolean offConfirmed = false;
                Object pm = getPowerManager();
                if (pm != null) {
                    try {
                        Method setScreenOn = pm.getClass().getMethod("setScreenOn", boolean.class);
                        setScreenOn.invoke(pm, false);
                        sleepQuiet(300);
                        offConfirmed = invokeBool(pm, "isDisplayOffMode", false);
                    } catch (Exception | LinkageError e) {
                        Log.w(TAG, "MicomPowerManager.setScreenOn(false) failed: " + e.getMessage());
                    }
                }
                if (!offConfirmed) {
                    try {
                        Object bsm = newManager("com.hkmc.power.BlackScreenManager");
                        if (bsm != null) {
                            bsm.getClass().getMethod("showBlackScreen").invoke(bsm);
                            sleepQuiet(250);
                            offConfirmed = (pm != null) ? invokeBool(pm, "isDisplayOffMode", true) : true;
                        }
                    } catch (Exception | LinkageError e) {
                        Log.w(TAG, "BlackScreenManager.showBlackScreen failed: " + e.getMessage());
                    }
                }
                displayOff = offConfirmed;
                notifyState();
                if (!offConfirmed) {
                    notifyFallback("displayOff", "순정 화면 끄기 미지원");
                }
            }
        });
    }

    /** 2. 화면 밝기 Auto/수동 전환: VideoSetupManager 전용 (Settings.System 직접 쓰기 없음) */
    void setBrightnessAuto(final boolean auto) {
        if (shutdown) return;
        if (!ThemePrefs.quickWrite(app)) {
            notifyState();
            notifyFallback("display", "퀵 컨트롤 직접 제어가 꺼져 있습니다.");
            return;
        }
        submitFast(new Runnable() {
            @Override public void run() {
                Object vm = getVideoManager();
                if (vm == null) {
                    brightAvailable = false;
                    notifyState();
                    notifyFallback("display", "VideoSetupManager 없음");
                    return;
                }
                try {
                    boolean newSensor = invokeBool(vm, "isNewLightSensorOn", false);
                    lastBrightWriteAt = SystemClock.elapsedRealtime();
                    if (newSensor) {
                        Method setOpt = vm.getClass().getMethod("setNewBrightnessSettingOption", int.class);
                        setOpt.invoke(vm, auto ? BRIGHT_OPT_AUTO : BRIGHT_OPT_MANUAL);
                    } else {
                        Method setDim = vm.getClass().getMethod("setDim", int.class);
                        setDim.invoke(vm, auto ? DIM_AUTO : DIM_MANUAL);
                    }
                    brightAuto = auto;
                    brightAvailable = true;
                    notifyState();
                } catch (Exception | LinkageError e) {
                    Log.w(TAG, "setBrightnessAuto failed: " + e.getMessage());
                    brightAvailable = false;
                    notifyState();
                    notifyFallback("display", "자동 밝기 설정 실패");
                }
            }
        });
    }

    /** 1.0.151: 테마 설정의 −·+. 퀵 컨트롤 막대와 같은 순정 경로로 지금 값에서 한 단계 옮긴다(자동이면 수동으로 바뀐다). */
    void stepBrightness(int delta) {
        int base = pendingBright.get();
        if (base == PENDING_NONE) base = brightLevel;
        setBrightnessLevel(Math.max(1, Math.min(100, base + delta)), true);
    }

    /** 3. 화면 밝기 슬라이더(1~100, 주간 하한 10 / 야간 1): 최신값만 코얼레싱해 VideoSetupManager 로 송신 */
    void setBrightnessLevel(int level, boolean commit) {
        if (shutdown) return;
        if (!ThemePrefs.quickWrite(app)) {
            if (commit) {
                notifyState();
                notifyFallback("display", "퀵 컨트롤 직접 제어가 꺼져 있습니다.");
            }
            return;
        }
        pendingBright.set(level);
        if (commit) pendingBrightCommit.set(true);
        if (!brightDraining.compareAndSet(false, true)) return;
        if (!submitFast(new Runnable() {
            @Override public void run() {
                try {
                    while (!shutdown) {
                        int next = pendingBright.getAndSet(PENDING_NONE);
                        if (next == PENDING_NONE) break;
                        boolean isCommit = pendingBrightCommit.getAndSet(false);
                        writeBrightnessLocked(next, isCommit);
                    }
                } finally {
                    brightDraining.set(false);
                    if (!shutdown && pendingBright.get() != PENDING_NONE && brightDraining.compareAndSet(false, true)) {
                        if (!submitFast(this)) brightDraining.set(false);
                    }
                }
            }
        })) {
            brightDraining.set(false);
        }
    }

    private void writeBrightnessLocked(int level, boolean commit) {
        Object vm = getVideoManager();
        if (vm == null) {
            brightAvailable = false;
            notifyState();
            if (commit) notifyFallback("display", "VideoSetupManager 없음");
            return;
        }
        try {
            boolean newSensor = invokeBool(vm, "isNewLightSensorOn", false);
            int minFloor = readBrightFloorLocked(vm, newSensor);
            int clamped = Math.max(minFloor, Math.min(100, level));
            lastBrightWriteAt = SystemClock.elapsedRealtime();
            // 밝기 단위 수정(2026-12-11)(제보: 퀵 컨트롤 밝기를 어디로 해도 똑같이 어두움). 순정 화면 설정(DisplaySettings
            // bu.A setDataToMicom, private/oem/displaysettings 로 풀어 확인)은 밝기 1~100 을 범위 검사한 뒤 **×10** 해서
            // VideoSetupManager 로 넘기고(mul-int/lit8 …, 10), 최소값 getMinManualBrightLevel 은 ÷10 해서 쓴다. 서비스는 그 값을
            // 그대로 마이컴(0x81A, 16비트)에 보낸다. test149 는 ×10 을 빼 1~100 을 보내 실제로는 1000 중 1~100(0.1~10%)이 됐다.
            // (test149 의 진짜 해결은 아래 Auto→수동 전환이었다.) 막대를 움직이면 순정처럼 수동으로 바꾼다.
            if (brightAuto) {
                if (newSensor) vm.getClass().getMethod("setNewBrightnessSettingOption", int.class).invoke(vm, BRIGHT_OPT_MANUAL);
                else vm.getClass().getMethod("setDim", int.class).invoke(vm, DIM_MANUAL);
                brightAuto = false;
                Log.i(TAG, "brightness bar moved: auto -> manual");
            }
            int micomValue = clamped * 10;   // 순정과 같은 단위(10~1000)
            if (newSensor) {
                Method setUser = vm.getClass().getMethod("setUserBrightness", int.class);
                setUser.invoke(vm, micomValue);
            } else {
                Method setManual = vm.getClass().getMethod("setManualBrightness", int.class);
                setManual.invoke(vm, micomValue);
            }
            if (commit) Log.i(TAG, "brightness " + clamped + " -> " + micomValue + " (newSensor=" + newSensor + ", floor=" + minFloor + ")");
            brightMin = minFloor;
            brightLevel = clamped;
            brightLocalWritten = true;
            brightAvailable = true;
            notifyState();
        } catch (Exception | LinkageError e) {
            Log.w(TAG, "writeBrightnessLocked failed: " + e.getMessage());
            brightAvailable = false;
            notifyState();
            if (commit) notifyFallback("display", "화면 밝기 조절 실패");
        }
    }

    /** 4. 내비게이션 안내 음성 볼륨 (stream 3 / group 6, flags=0): 최신값만 코얼레싱 */
    void setNaviVoiceVolume(int volume, boolean commit) {
        if (shutdown) return;
        if (!ThemePrefs.quickWrite(app) || !ThemePrefs.soundWrite(app)) {
            if (commit) {
                notifyState();
                notifyFallback("sound", "사운드 직접 변경 스위치가 꺼져 있습니다.");
            }
            return;
        }
        pendingNaviVoice.set(volume);
        if (commit) pendingNaviVoiceCommit.set(true);
        if (!naviVoiceDraining.compareAndSet(false, true)) return;
        if (!submitFast(new Runnable() {
            @Override public void run() {
                try {
                    while (!shutdown) {
                        int next = pendingNaviVoice.getAndSet(PENDING_NONE);
                        if (next == PENDING_NONE) break;
                        boolean isCommit = pendingNaviVoiceCommit.getAndSet(false);
                        writeAudioStreamVolumeLocked(STREAM_NAVI_VOICE, GROUP_NAVI_VOICE, next, true, isCommit);
                    }
                } finally {
                    naviVoiceDraining.set(false);
                    if (!shutdown && pendingNaviVoice.get() != PENDING_NONE && naviVoiceDraining.compareAndSet(false, true)) {
                        if (!submitFast(this)) naviVoiceDraining.set(false);
                    }
                }
            }
        })) {
            naviVoiceDraining.set(false);
        }
    }

    /** 4-b. 내비게이션 안내 음성 음소거 토글 (내비 앱 자체 음소거 상태와 앰프 볼륨 0 분리 처리) */
    void toggleNaviVoiceMute() {
        if (shutdown) return;
        if (!ThemePrefs.quickWrite(app) || !ThemePrefs.soundWrite(app)) {
            notifyState();
            notifyFallback("sound", "사운드 직접 변경 스위치가 꺼져 있습니다.");
            return;
        }
        submitFast(new Runnable() {
            @Override public void run() {
                if (naviAppMuted) {
                    // 내비 앱 자체 음소거 상태에서는 앰프 setVolume 만으로 해제 불가 → 순정 화면 폴백
                    notifyState();
                    notifyFallback("naviMute", "내비 앱에서 음소거 중이라 순정 안내 음성 화면으로 이동합니다.");
                    return;
                }
                if (!naviVoiceVolMuted && naviVoice > 0) {
                    lastNonZeroNaviVoice = naviVoice;
                    writeAudioStreamVolumeLocked(STREAM_NAVI_VOICE, GROUP_NAVI_VOICE, 0, true, true);
                } else {
                    int restore = Math.max(1, Math.min(naviVoiceMax, lastNonZeroNaviVoice > 0 ? lastNonZeroNaviVoice : 16));
                    writeAudioStreamVolumeLocked(STREAM_NAVI_VOICE, GROUP_NAVI_VOICE, restore, true, true);
                }
            }
        });
    }

    /** 5. 내비게이션 안내 효과음 볼륨 (stream 69 / group 64, flags=0): 최신값만 코얼레싱 */
    void setNaviEffectVolume(int volume, boolean commit) {
        if (shutdown) return;
        if (!ThemePrefs.quickWrite(app) || !ThemePrefs.soundWrite(app)) {
            if (commit) {
                notifyState();
                notifyFallback("sound", "사운드 직접 변경 스위치가 꺼져 있습니다.");
            }
            return;
        }
        pendingNaviEffect.set(volume);
        if (commit) pendingNaviEffectCommit.set(true);
        if (!naviEffectDraining.compareAndSet(false, true)) return;
        if (!submitFast(new Runnable() {
            @Override public void run() {
                try {
                    while (!shutdown) {
                        int next = pendingNaviEffect.getAndSet(PENDING_NONE);
                        if (next == PENDING_NONE) break;
                        boolean isCommit = pendingNaviEffectCommit.getAndSet(false);
                        writeAudioStreamVolumeLocked(STREAM_NAVI_EFFECT, GROUP_NAVI_EFFECT, next, false, isCommit);
                    }
                } finally {
                    naviEffectDraining.set(false);
                    if (!shutdown && pendingNaviEffect.get() != PENDING_NONE && naviEffectDraining.compareAndSet(false, true)) {
                        if (!submitFast(this)) naviEffectDraining.set(false);
                    }
                }
            }
        })) {
            naviEffectDraining.set(false);
        }
    }

    /** 5-b. 내비게이션 안내 효과음 음소거 토글 */
    void toggleNaviEffectMute() {
        if (shutdown) return;
        if (!ThemePrefs.quickWrite(app) || !ThemePrefs.soundWrite(app)) {
            notifyState();
            notifyFallback("sound", "사운드 직접 변경 스위치가 꺼져 있습니다.");
            return;
        }
        submitFast(new Runnable() {
            @Override public void run() {
                if (!naviEffectMuted && naviEffect > 0) {
                    lastNonZeroNaviEffect = naviEffect;
                    writeAudioStreamVolumeLocked(STREAM_NAVI_EFFECT, GROUP_NAVI_EFFECT, 0, false, true);
                } else {
                    int restore = Math.max(1, Math.min(naviEffectMax, lastNonZeroNaviEffect > 0 ? lastNonZeroNaviEffect : 14));
                    writeAudioStreamVolumeLocked(STREAM_NAVI_EFFECT, GROUP_NAVI_EFFECT, restore, false, true);
                }
            }
        });
    }

    private void writeAudioStreamVolumeLocked(int streamType, int groupId, int requested, boolean isVoice, boolean commit) {
        Object am = getAudioManager();
        if (am == null) {
            audioAvailable = false;
            notifyState();
            if (commit) notifyFallback("sound", "MicomAudioManager 없음");
            return;
        }
        try {
            int min = invokeInt2(am, "getVolumeGroupInfoMember", groupId, MEMBER_MIN, 0);
            int max = invokeInt2(am, "getVolumeGroupInfoMember", groupId, MEMBER_MAX, 45);
            if (max <= min) { min = 0; max = 45; }
            int clamped = Math.max(min, Math.min(max, requested));
            Method setVol = am.getClass().getMethod("setVolume", int.class, int.class, int.class);
            Object res = setVol.invoke(am, streamType, clamped, 0);
            boolean ok = !(res instanceof Boolean) || (Boolean) res;
            if (!ok) {
                Log.w(TAG, "MicomAudioManager.setVolume(" + streamType + "," + clamped + ") returned false");
                audioAvailable = false;
                notifyState();
                if (commit) notifyFallback("sound", "안내 음량 설정 거부");
                return;
            }
            audioAvailable = true;
            if (isVoice) {
                naviVoiceMin = min;
                naviVoiceMax = max;
                naviVoice = clamped;
                if (clamped > 0) lastNonZeroNaviVoice = clamped;
                naviVoiceVolMuted = (clamped == 0);
            } else {
                naviEffectMin = min;
                naviEffectMax = max;
                naviEffect = clamped;
                if (clamped > 0) lastNonZeroNaviEffect = clamped;
                naviEffectMuted = (clamped == 0);
            }
            notifyState();
        } catch (Exception | LinkageError e) {
            Log.w(TAG, "writeAudioStreamVolumeLocked(" + streamType + ") failed: " + e.getMessage());
            audioAvailable = false;
            notifyState();
            if (commit) notifyFallback("sound", "안내 음량 제어 실패");
        }
    }

    /** 순정 음성 메모 위젯 명령(IRemoteVoiceMemoService.sendCommand): 1 = 녹음 시작/일시정지, 2 = 정지(저장). */
    private static final int VOICE_CMD_RECORD = 1, VOICE_CMD_STOP = 2;
    private volatile ServiceConnection voiceConn;
    private volatile IBinder voiceBinder;
    private volatile Object voiceProxy;

    /** asyncWorker 전용. 순정 런처처럼 한 번 붙으면 계속 붙여 둔다(shutdown 때 끊음). 못 붙으면 null. */
    private Object voiceProxyLocked() throws Exception {
        IBinder b = voiceBinder;
        if (voiceProxy != null && b != null && b.isBinderAlive()) return voiceProxy;
        dropVoiceBinding();
        final CountDownLatch latch = new CountDownLatch(1);
        final AtomicReference<IBinder> binderRef = new AtomicReference<IBinder>();
        ServiceConnection conn = new ServiceConnection() {
            @Override public void onServiceConnected(ComponentName name, IBinder service) {
                binderRef.set(service);
                voiceBinder = service;
                latch.countDown();
            }
            @Override public void onServiceDisconnected(ComponentName name) { voiceBinder = null; }
        };
        Intent intent = new Intent(ACTION_REMOTE_VOICEMEMO);
        intent.setComponent(new ComponentName(VOICEMEMO_PKG, VOICEMEMO_SVC));
        if (!app.bindService(intent, conn, Context.BIND_AUTO_CREATE)) {
            try { app.unbindService(conn); } catch (RuntimeException ignored) { }
            return null;
        }
        voiceConn = conn;
        if (!latch.await(2500, TimeUnit.MILLISECONDS) || binderRef.get() == null) {
            dropVoiceBinding();
            return null;
        }
        Method asInterface = Class.forName(VOICEMEMO_IFACE + "$Stub").getMethod("asInterface", IBinder.class);
        voiceProxy = asInterface.invoke(null, binderRef.get());
        if (voiceProxy == null) dropVoiceBinding();
        return voiceProxy;
    }

    private void dropVoiceBinding() {
        ServiceConnection conn = voiceConn;
        voiceConn = null;
        voiceProxy = null;
        voiceBinder = null;
        if (conn != null) {
            try { app.unbindService(conn); } catch (RuntimeException ignored) { }
        }
    }

    /** 6. 음성 메모 녹음 시작/중지: asyncWorker 에서 VoiceMemoService(계속 연결) → sendCommand */
    void toggleVoiceMemo() {
        if (shutdown) return;
        if (!ThemePrefs.quickWrite(app)) {
            notifyFallback("voiceMemo", "퀵 컨트롤 직접 제어가 꺼져 있습니다.");
            return;
        }
        if (!voiceBusy.compareAndSet(false, true)) return;
        notifyState(); // UI 에 '연결 중' 표시 즉시 전달
        boolean submitted = submitAsync(new Runnable() {
            @Override public void run() {
                try {
                    final boolean stopTarget = voiceRecording;
                    Object proxy = voiceProxyLocked();
                    if (proxy == null) {
                        notifyState();
                        notifyFallback("voiceMemo", "VoiceMemoService 바인딩 실패");
                        return;
                    }
                    // test149: 순정 런처 음성 메모 위젯과 같게 sendCommand 를 쓴다(Launcher_WP3 view.b.i.onClick:
                    // voice_idle/rec_play_pause → 1, voice_idle/rec_stop → 2). startRecord()/stopRecord() 는 실차에서 녹음이 안 됐다.
                    Class<?> ifaceCls = Class.forName(VOICEMEMO_IFACE);
                    int command = stopTarget ? VOICE_CMD_STOP : VOICE_CMD_RECORD;
                    try {
                        ifaceCls.getMethod("sendCommand", int.class, int.class).invoke(proxy, command, 0);
                        Log.i(TAG, "VoiceMemo sendCommand(" + command + ",0)");
                    } catch (Exception first) {
                        Log.w(TAG, "VoiceMemo sendCommand(" + command + ") failed, trying " + (stopTarget ? "stopRecord" : "startRecord") + ": " + first);
                        ifaceCls.getMethod(stopTarget ? "stopRecord" : "startRecord").invoke(proxy);
                    }
                    // RPC 성공 시 즉시 낙관적 반영 (확인되지 않은 getVoiceMemoAppStatus 상수로 되돌리지 않음)
                    voiceRecording = !stopTarget;
                    notifyState();
                    // 중지 후 상태 확인 및 실차 진단 로그용(0 이면 중지 확정, 음수는 무시)
                    sleepQuiet(350);
                    int st = readVoiceMemoStatusCode();
                    if (st != lastLoggedVoiceStatus) {
                        lastLoggedVoiceStatus = st;
                        Log.i(TAG, "VoiceMemoAppStatus after " + (stopTarget ? "stop" : "start") + " = " + st);
                    }
                    if (stopTarget && st == 0) {
                        voiceRecording = false;
                        notifyState();
                    }
                } catch (Exception | LinkageError e) {
                    Log.w(TAG, "toggleVoiceMemo failed: " + e);
                    dropVoiceBinding();   // 다음에 다시 연결
                    notifyState();
                    notifyFallback("voiceMemo", "음성 메모 원격 제어 실패");
                } finally {
                    // 연결은 끊지 않는다: 순정 런처처럼 붙어 있어야 녹음 서비스가 살아 있다(끊으면 서비스가 내려가 녹음이 멈출 수 있음).
                    voiceBusy.set(false);
                    notifyState();
                }
            }
        });
        if (!submitted) {
            voiceBusy.set(false);
            notifyState();
        }
    }

    /** 7. 후석 취침 모드 토글: 무화면 브로드캐스트 → CHANGED_RSM_STATUS/QUIET_MODE 수신 또는 최대 1.5초 폴링 검증 */
    void toggleRearSleep() {
        if (shutdown) return;
        if (!ThemePrefs.quickWrite(app)) {
            notifyState();
            notifyFallback("rearSleep", "퀵 컨트롤 직접 제어가 꺼져 있습니다.");
            return;
        }
        if (!rearBusy.compareAndSet(false, true)) return;
        boolean submitted = submitAsync(new Runnable() {
            @Override public void run() {
                CountDownLatch stepLatch = new CountDownLatch(1);
                rearWaitLatch.set(stepLatch);
                try {
                    Object am = getAudioManager();
                    int before = am != null ? invokeInt(am, "getRearSleepMode", rearSleep ? 1 : 0) : (rearSleep ? 1 : 0);
                    boolean targetOn = (before == 0);
                    Intent intent = new Intent(ACTION_REAR_MODE_ONOFF);
                    intent.setPackage(REAR_CARE_PKG);
                    intent.putExtra("MODE", targetOn ? 1 : 0);
                    app.sendBroadcast(intent);

                    boolean matched = false;
                    long deadline = SystemClock.elapsedRealtime() + 1500L;
                    while (!shutdown && SystemClock.elapsedRealtime() < deadline) {
                        long waitStart = SystemClock.elapsedRealtime();
                        try { stepLatch.await(250, TimeUnit.MILLISECONDS); } catch (InterruptedException ignored) { break; }
                        if (am != null) {
                            int now = invokeInt(am, "getRearSleepMode", -1);
                            if (now >= 0) {
                                rearSleep = (now != 0);
                                if (rearSleep == targetOn) { matched = true; break; }
                            }
                        } else if (rearSleep == targetOn) {
                            matched = true;
                            break;
                        }
                        // 방송으로 일찍 깨어났으나 앰프 반영이 아직이면 다음 바퀴 전에 최소 120ms 쉬고 새 래치로 교체
                        long elapsed = SystemClock.elapsedRealtime() - waitStart;
                        if (elapsed < 120L) sleepQuiet(120L - elapsed);
                        stepLatch = new CountDownLatch(1);
                        rearWaitLatch.set(stepLatch);
                    }
                    notifyState();
                    if (!matched) {
                        notifyFallback("rearSleep", "후석 취침 모드 미응답");
                    }
                } catch (Exception | LinkageError e) {
                    Log.w(TAG, "toggleRearSleep failed: " + e.getMessage());
                    notifyState();
                    notifyFallback("rearSleep", "후석 취침 모드 제어 실패");
                } finally {
                    rearWaitLatch.set(null);
                    rearBusy.set(false);
                }
            }
        });
        if (!submitted) {
            rearBusy.set(false);
            notifyState();
        }
    }

    // ==================== 상태 읽기 (fastWorker 전용) ====================

    private void readAllLocked() {
        cachedDriverSuffix = readDriverSuffixLocked();
        readBrightnessLocked();
        readAudioLocked();
        readVoiceMemoLocked();
        readDisplayOffLocked();
        readWifiLocked();
    }

    /** 8. Wi-Fi 켜기/끄기 토글: WifiManager.setWifiEnabled(!cur) → 실패 시 순정 Wi-Fi 설정 폴백 */
    void toggleWifi() {
        if (shutdown) return;
        submitAsync(new Runnable() {
            @Override public void run() {
                WifiManager wm = getWifiManager();
                if (wm == null) {
                    wifiAvailable = false;
                    wifiBusy = false;
                    notifyState();
                    notifyFallback("wifi", "Wi-Fi 기능을 찾을 수 없어 설정으로 이동합니다.");
                    return;
                }
                final int seq = wifiToggleSeq.incrementAndGet();
                try {
                    int curState = wm.getWifiState();
                    boolean curOn = (curState == WifiManager.WIFI_STATE_ENABLED
                        || curState == WifiManager.WIFI_STATE_ENABLING);
                    final boolean target = !curOn;
                    wifiEnabled = target;
                    wifiBusy = true;
                    wifiAvailable = true;
                    notifyState();
                    boolean ok = wm.setWifiEnabled(target);
                    Log.i(TAG, "setWifiEnabled(" + target + ") -> " + ok + " (prev=" + curState + ")");
                    if (!ok) {
                        applyWifiState(wm.getWifiState());
                        wifiBusy = false;
                        notifyState();
                        notifyFallback("wifi", "Wi-Fi 전환에 실패해 설정으로 이동합니다.");
                        return;
                    }
                    if (target) ui.post(new Runnable() {
                        @Override public void run() { android.widget.Toast.makeText(app, wifiOnNotice(), android.widget.Toast.LENGTH_LONG).show(); }
                    });
                    // 브로드캐스트가 지연되거나 이미 같은 상태여도 wifiBusy 가 영구 고정되지 않게 2.5초 뒤 실제 상태를 재조회한다.
                    ui.postDelayed(new Runnable() {
                        @Override public void run() {
                            if (shutdown || seq != wifiToggleSeq.get()) return;
                            refreshWifiOnly();
                        }
                    }, 2500L);
                } catch (RuntimeException e) {
                    Log.w(TAG, "toggleWifi failed: " + e.getMessage());
                    wifiBusy = false;
                    notifyState();
                    notifyFallback("wifi", "Wi-Fi 전환 권한이 없어 설정으로 이동합니다.");
                }
            }
        });
    }

    /** 1.0.159(이슈 #24): 차의 Wi-Fi 는 하나라, 다른 공유기에 붙어 있으면 무선 폰 연결용 핫스팟이 꺼진다(순정 동작). */
    private String wifiOnNotice() {
        String lang = ThemePrefs.language(app);
        return "en".equals(lang) ? "While Wi-Fi is on, wireless Android Auto / CarPlay may not connect."
            : "es".equals(lang) ? "Con el Wi-Fi activado, Android Auto / CarPlay inalámbrico puede no conectarse."
            : "Wi-Fi를 켜 두면 무선 안드로이드 오토·카플레이가 연결되지 않을 수 있습니다.";
    }

    private void refreshWifiOnly() {
        if (shutdown) return;
        submitFast(new Runnable() {
            @Override public void run() {
                readWifiLocked();
                // 1.0.11: 주행 중 RSSI_CHANGED 가 잦은데 표시 단계(0~3)·연결이 그대로면 홈에 상태 전체(JSON)를 다시 보내지 않는다
                if (wifiSig().equals(lastNotifiedWifiSig)) return;
                notifyState();
            }
        });
    }

    private volatile String lastNotifiedWifiSig = "";

    private String wifiSig() {
        return wifiAvailable + "|" + wifiEnabled + "|" + wifiBusy + "|" + wifiConnected + "|" + wifiLevel;
    }

    private void readWifiLocked() {
        WifiManager wm = getWifiManager();
        if (wm == null) {
            wifiAvailable = false;
            wifiBusy = false;
            wifiConnected = false;
            wifiLevel = -1;
            return;
        }
        try {
            applyWifiState(wm.getWifiState());
            wifiAvailable = true;
            boolean connected = false;
            int level = -1;
            if (wifiEnabled) {
                try {
                    ConnectivityManager cm = (ConnectivityManager) app.getSystemService(Context.CONNECTIVITY_SERVICE);
                    if (cm != null) {
                        NetworkInfo ni = cm.getNetworkInfo(ConnectivityManager.TYPE_WIFI);
                        if (ni != null && ni.isConnected()) connected = true;
                        if (!connected) {
                            NetworkInfo active = cm.getActiveNetworkInfo();
                            if (active != null && active.isConnected()
                                    && active.getType() == ConnectivityManager.TYPE_WIFI) {
                                connected = true;
                            }
                        }
                    }
                } catch (RuntimeException ignored) { }
                if (connected) {
                    try {
                        WifiInfo info = wm.getConnectionInfo();
                        if (info != null && info.getNetworkId() != -1) {
                            level = WifiManager.calculateSignalLevel(info.getRssi(), 4);
                        } else {
                            level = 3;
                        }
                    } catch (RuntimeException ignored) {
                        level = 3;
                    }
                }
            }
            wifiConnected = connected;
            wifiLevel = level;
        } catch (RuntimeException e) {
            Log.w(TAG, "readWifiLocked failed: " + e.getMessage());
            wifiAvailable = false;
            wifiBusy = false;
            wifiConnected = false;
            wifiLevel = -1;
        }
    }

    private void applyWifiState(int state) {
        if (state == WifiManager.WIFI_STATE_ENABLED) {
            wifiEnabled = true;
            wifiBusy = false;
        } else if (state == WifiManager.WIFI_STATE_ENABLING) {
            wifiEnabled = true;
            wifiBusy = true;
        } else if (state == WifiManager.WIFI_STATE_DISABLED) {
            wifiEnabled = false;
            wifiBusy = false;
            wifiConnected = false;
            wifiLevel = -1;
        } else if (state == WifiManager.WIFI_STATE_DISABLING) {
            wifiEnabled = false;
            wifiBusy = true;
            wifiConnected = false;
            wifiLevel = -1;
        }
    }

    private WifiManager getWifiManager() {
        try {
            return (WifiManager) app.getSystemService(Context.WIFI_SERVICE);
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private void readBrightnessLocked() {
        Object vm = getVideoManager();
        if (vm == null) {
            brightAvailable = false;
            return;
        }
        try {
            boolean newSensor = invokeBool(vm, "isNewLightSensorOn", false);
            int floor = readBrightFloorLocked(vm, newSensor);
            brightMin = floor;
            if (newSensor) {
                int opt = invokeInt(vm, "getNewBrightnessSettingOption", BRIGHT_OPT_AUTO);
                brightAuto = (opt != BRIGHT_OPT_MANUAL);
            } else {
                int dim = invokeInt(vm, "getDim", DIM_AUTO);
                brightAuto = (dim == DIM_AUTO);
            }
            int rawLast = invokeInt(vm, "getLastManualBrightLevel", -1);
            if (rawLast >= 0 && rawLast != lastLoggedBrightRaw) {
                lastLoggedBrightRaw = rawLast;
                Log.i(TAG, "VideoSetupManager.getLastManualBrightLevel raw=" + rawLast);
            }
            // 2026-12-11: 순정 단위는 ×10(10~1000) → ÷10. (test149~1.0.12 가 잘못 쓴 1~100 도 실제 밝기는 0.1~10% 라 ÷10 이 맞는 표시)
            if (rawLast >= 1 && rawLast <= 1000) {
                int normalized = Math.max(1, Math.round(rawLast / 10f));
                brightLevel = Math.max(floor, Math.min(100, normalized));
                brightSeeded = true;
            } else if (!brightLocalWritten && !brightSeeded) {
                brightSeeded = true;
                int seeded = getSystemInt(app.getContentResolver(), "manual_bright" + cachedDriverSuffix,
                    getSystemInt(app.getContentResolver(), "manual_bright", brightLevel));
                if (seeded >= 1 && seeded <= 100) {
                    brightLevel = Math.max(floor, Math.min(100, seeded));
                }
            }
            brightAvailable = true;
        } catch (Exception | LinkageError e) {
            Log.w(TAG, "readBrightnessLocked failed: " + e.getMessage());
            brightAvailable = false;
        }
    }

    private int readBrightFloorLocked(Object vm, boolean newSensor) {
        if (newSensor) {
            // 실차 12-03 로그: getIlluminateStatus true = 주간(2way 주야간 1), false = 야간. 예전엔 반대로 읽었다(2026-12-05).
            boolean night = !invokeBool(vm, "getIlluminateStatus", true);
            brightDay = night ? 0 : 1;
            return night ? 1 : 10;
        }
        int rawMin = invokeInt(vm, "getMinManualBrightLevel", -1);
        if (rawMin >= 0 && rawMin != lastLoggedBrightMinRaw) {
            lastLoggedBrightMinRaw = rawMin;
            Log.i(TAG, "VideoSetupManager.getMinManualBrightLevel raw=" + rawMin);
        }
        brightDay = -1;   // 옛 센서는 주야간을 모른다(내비 주야간 신호를 따른다)
        if (rawMin >= 10 && rawMin <= 500) {
            return Math.max(1, Math.min(50, Math.round(rawMin / 10f)));
        }
        return 10;
    }

    private void readAudioLocked() {
        Object am = getAudioManager();
        if (am == null) {
            audioAvailable = false;
            return;
        }
        try {
            int vMin = invokeInt2(am, "getVolumeGroupInfoMember", GROUP_NAVI_VOICE, MEMBER_MIN, 0);
            int vMax = invokeInt2(am, "getVolumeGroupInfoMember", GROUP_NAVI_VOICE, MEMBER_MAX, 45);
            if (vMax > vMin) { naviVoiceMin = vMin; naviVoiceMax = vMax; }
            int vCur = invokeInt1(am, "getVolume", STREAM_NAVI_VOICE, -1);
            if (vCur >= 0) {
                naviVoice = Math.max(naviVoiceMin, Math.min(naviVoiceMax, vCur));
                if (naviVoice > 0) lastNonZeroNaviVoice = naviVoice;
                naviVoiceVolMuted = (naviVoice == 0);
            }

            int eMin = invokeInt2(am, "getVolumeGroupInfoMember", GROUP_NAVI_EFFECT, MEMBER_MIN, 0);
            int eMax = invokeInt2(am, "getVolumeGroupInfoMember", GROUP_NAVI_EFFECT, MEMBER_MAX, 45);
            if (eMax > eMin) { naviEffectMin = eMin; naviEffectMax = eMax; }
            int eCur = invokeInt1(am, "getVolume", STREAM_NAVI_EFFECT, -1);
            if (eCur >= 0) {
                naviEffect = Math.max(naviEffectMin, Math.min(naviEffectMax, eCur));
                if (naviEffect > 0) lastNonZeroNaviEffect = naviEffect;
                naviEffectMuted = (naviEffect == 0);
            }

            int rsm = invokeInt(am, "getRearSleepMode", -1);
            if (rsm >= 0) rearSleep = (rsm != 0);
            audioAvailable = true;
        } catch (Exception | LinkageError e) {
            Log.w(TAG, "readAudioLocked failed: " + e.getMessage());
            audioAvailable = false;
        }
    }

    private int readVoiceMemoStatusCode() {
        try {
            Object vm = getVoiceMemoManager();
            if (vm != null) return invokeInt(vm, "getVoiceMemoAppStatus", -1);
        } catch (Exception | LinkageError ignored) { }
        return -1;
    }

    private void readVoiceMemoLocked() {
        int st = readVoiceMemoStatusCode();
        if (st < 0) return; // -2(ERROR) / -1(미지원) 시 기존 캐시 유지
        if (st == 0) {
            voiceRecording = false;
        } else if (st == 3) {
            voiceRecording = true;
        } else if (st != lastLoggedVoiceStatus) {
            lastLoggedVoiceStatus = st;
            Log.i(TAG, "Observed VoiceMemoAppStatus=" + st);
        }
    }

    private void readDisplayOffLocked() {
        Object pm = getPowerManager();
        if (pm != null) {
            displayOff = invokeBool(pm, "isDisplayOffMode", false);
        }
    }

    // ==================== 캐시된 매니저 & 리플렉션 헬퍼 ====================

    private Object getVideoManager() {
        Object mgr = cachedVideoMgr;
        if (mgr == null) {
            mgr = newManager("com.hkmc.setup.VideoSetupManager");
            if (mgr != null) cachedVideoMgr = mgr;
        }
        return mgr;
    }

    private Object getAudioManager() {
        Object mgr = cachedAudioMgr;
        if (mgr == null) {
            mgr = newManager("com.hkmc.media.MicomAudioManager");
            if (mgr != null) cachedAudioMgr = mgr;
        }
        return mgr;
    }

    private Object getPowerManager() {
        Object mgr = cachedPowerMgr;
        if (mgr == null) {
            mgr = newManager("com.hkmc.power.MicomPowerManager");
            if (mgr != null) cachedPowerMgr = mgr;
        }
        return mgr;
    }

    private Object getVoiceMemoManager() {
        Object mgr = cachedVoiceMgr;
        if (mgr == null) {
            try {
                mgr = app.getSystemService("voicememo");
                if (mgr != null) cachedVoiceMgr = mgr;
            } catch (RuntimeException ignored) { }
        }
        return mgr;
    }

    private String readDriverSuffixLocked() {
        try {
            Object upm = app.getSystemService("user_profile");
            if (upm != null) {
                boolean guest = invokeBool(upm, "isGuestMode", false);
                if (guest) return "";
                int userType = invokeInt(upm, "getCurrentUserType", 1);
                if (userType == 2) return "_dr2";
                if (userType == 1) return "_dr1";
            }
        } catch (Exception | LinkageError ignored) { }
        return "_dr1";
    }

    private static int getSystemInt(ContentResolver cr, String key, int def) {
        try { return Settings.System.getInt(cr, key, def); }
        catch (RuntimeException ignored) { return def; }
    }

    private Object newManager(String className) {
        try {
            Class<?> cls = Class.forName(className);
            try {
                return cls.getConstructor(Context.class).newInstance(app);
            } catch (NoSuchMethodException noCtx) {
                return cls.getConstructor().newInstance();
            }
        } catch (Exception | LinkageError ignored) {
            return null;
        }
    }

    private static boolean invokeBool(Object target, String method, boolean def) {
        try {
            Object v = target.getClass().getMethod(method).invoke(target);
            return v instanceof Boolean ? (Boolean) v : def;
        } catch (Exception | LinkageError ignored) { return def; }
    }

    private static int invokeInt(Object target, String method, int def) {
        try {
            Object v = target.getClass().getMethod(method).invoke(target);
            return v instanceof Number ? ((Number) v).intValue() : def;
        } catch (Exception | LinkageError ignored) { return def; }
    }

    private static int invokeInt1(Object target, String method, int a, int def) {
        try {
            Method m = target.getClass().getMethod(method, int.class);
            Object v = m.invoke(target, a);
            return v instanceof Number ? ((Number) v).intValue() : def;
        } catch (Exception | LinkageError ignored) { return def; }
    }

    private static int invokeInt2(Object target, String method, int a, int b, int def) {
        try {
            Method m = target.getClass().getMethod(method, int.class, int.class);
            Object v = m.invoke(target, a, b);
            return v instanceof Number ? ((Number) v).intValue() : def;
        } catch (Exception | LinkageError ignored) { return def; }
    }

    private static void sleepQuiet(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ignored) { }
    }

    private boolean submitFast(Runnable task) {
        if (shutdown) return false;
        try { fastWorker.execute(task); return true; }
        catch (RuntimeException ignored) { return false; }
    }

    private boolean submitAsync(Runnable task) {
        if (shutdown) return false;
        try { asyncWorker.execute(task); return true; }
        catch (RuntimeException ignored) { return false; }
    }

    private void notifyState() {
        if (shutdown) return;
        lastNotifiedWifiSig = wifiSig();
        final JSONObject snap = snapshot();
        ui.post(new Runnable() {
            @Override public void run() {
                if (!shutdown && listener != null) listener.onStateChanged(snap);
            }
        });
    }

    private void notifyFallback(final String feature, final String reason) {
        if (shutdown) return;
        // 슬라이더 연속 조작으로 인한 중복 폴백만 3초 쿨다운 적용(단발 탭 동작은 재시도 즉시 응답)
        if ("display".equals(feature) || "sound".equals(feature)) {
            long now = SystemClock.elapsedRealtime();
            Long prev = fallbackCooldown.get(feature);
            if (prev != null && now - prev < FALLBACK_COOLDOWN_MS) return;
            fallbackCooldown.put(feature, now);
        }
        ui.post(new Runnable() {
            @Override public void run() {
                if (!shutdown && listener != null) listener.onFallback(feature, reason);
            }
        });
    }
}
