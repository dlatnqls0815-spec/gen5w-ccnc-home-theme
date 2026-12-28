package io.github.k8home;

import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.KeyEvent;

import com.hkmc.mode.ModeKeyListener;
import com.hkmc.mode.ModeManager;

/**
 * 차량 물리 버튼 처리기:
 * 1) 즐겨찾기(☆, KEYCODE_SHORTCUT_CUSTOM = 279, ThemePrefs.customKeyHome):
 *    - 짧게 (< 0.55초) -> ccNC 테마 홈 / 길게 (>= 0.55초) -> 순정 5W 홈
 * 2) 미디어(MEDIA, KEYCODE_SHORTCUT_MEDIA = 251, ThemePrefs.mediaKeyHub):
 *    - 짧게 (< 0.55초) -> ccNC 테마 미디어 허브(첫 화면) / 길게 (>= 0.55초) -> 순정 5W MediaGate 탈출구
 * 3) 설정(SETUP, KEYCODE_SHORTCUT_SETUP = 267, ThemePrefs.setupKeySettings):
 *    - 짧게 (< 0.55초) -> ccNC 설정 화면 / 길게 (>= 0.55초) -> 순정 5W 설정 탈출구
 *
 * 각 키는 독립된 상태 머신(KeySlot)과 쿨다운을 사용하며, 후방 카메라·통화 중에는 개입하지 않는다.
 */
final class CustomKeyGuard {
    private static final String TAG = "K8CustomKey";
    /** 차량 즐겨찾기(☆) 물리 버튼 키코드(실차 확인). */
    static final int KEYCODE_SHORTCUT_CUSTOM = 279;
    /** 차량 미디어(MEDIA) 물리 버튼 키코드(framework.odex 확인: KEYCODE_SHORTCUT_MEDIA). */
    static final int KEYCODE_SHORTCUT_MEDIA = 251;
    /** 차량 설정(SETUP) 물리 버튼 키코드(실차 logcat 확인: KEYCODE_SHORTCUT_SETUP, scanCode=21). */
    static final int KEYCODE_SHORTCUT_SETUP = 267;
    /** 순정 ModeManagerService 공식 브로드캐스트(백업 경로). */
    static final String ACTION_CUSTOM_SHORTCUT = "com.mobis.intent.action.CUSTOM_SHORTCUT";
    static final String ACTION_MEDIAGATE_SHORTCUT = "com.mobis.intent.action.MEDIAGATE_SHORTCUT";
    static final String ACTION_SETUP_SHORTCUT = "com.hkmc.intent.action.SETUP_SHORTCUT";
    /** 순정 앱 좌상단 홈(⌂) 버튼이 HomeKeyControlPriority>0일 때 보내는 브로드캐스트(AA/CarPlay 연결 시 priority=200). */
    static final String ACTION_HOME_BLOCK = "com.hkmc.mobis.action.HOME_BLOCK";
    static final int HOME_BLOCK_MAX_PRIORITY = 200;
    private static final long HOME_BLOCK_CHECK_DELAY_MS = 180L;
    private static final long HOME_BLOCK_PROJ_DELAY_MS = 260L;
    private static final long HOME_BLOCK_COOLDOWN_MS = 350L;
    /** ModeConstants$ModeType.ALLKEY (0x79, automotive.dex 확인). */
    private static final int MODE_ALLKEY = 121;
    private static final ComponentName STOCK_5W_HOME =
        new ComponentName("com.android.launcher3", "com.android.launcher3.view.Launcher");
    private static final ComponentName STOCK_MEDIAGATE =
        new ComponentName("com.hkmc.av.app.mediagate", "com.hkmc.av.app.mediagate.MediaGateActivity");
    private static final ComponentName STOCK_SETTINGS = StockApps.SETTINGS;
    private static final String PKG_BUTTON_SETTINGS = "com.android.buttonsettings";
    private static final String PKG_ANDROID_AUTO = "com.google.android.projection.sink";
    private static final String PKG_CARPLAY = "com.daudio.app.dipo";
    private static final long LONG_PRESS_MS = 550L;
    private static final long ACTION_COOLDOWN_MS = 450L;
    private static final long BROADCAST_BACKUP_COOLDOWN_MS = 1500L;

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final KeySlot CUSTOM_SLOT = new KeySlot(KEYCODE_SHORTCUT_CUSTOM, "custom");
    private static final KeySlot MEDIA_SLOT = new KeySlot(KEYCODE_SHORTCUT_MEDIA, "media");
    private static final KeySlot SETUP_SLOT = new KeySlot(KEYCODE_SHORTCUT_SETUP, "setup");
    private static final Object HOME_BLOCK_LOCK = new Object();
    private static Runnable pendingHomeBlock;
    private static long lastHomeBlockLaunchAt;
    // 1.0.182: 타차종 물리 버튼 진단용 링버퍼(차량 전용 키코드만 최근 20개, 문자·숫자·통화 입력 제외).
    private static final int KEY_RING_CAP = 20;
    private static final String[] KEY_RING = new String[KEY_RING_CAP];
    private static int keyRingPos;
    private static int keyRingCount;

    static boolean isVehicleDiagKey(int keyCode) {
        if (keyCode == KeyEvent.KEYCODE_CALL || keyCode == KeyEvent.KEYCODE_ENDCALL) return false;
        if (keyCode >= KeyEvent.KEYCODE_0 && keyCode <= KeyEvent.KEYCODE_9) return false;
        if (keyCode >= KeyEvent.KEYCODE_A && keyCode <= KeyEvent.KEYCODE_Z) return false;
        return keyCode >= 180
            || (keyCode >= KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE && keyCode <= KeyEvent.KEYCODE_MEDIA_REWIND)
            || keyCode == KeyEvent.KEYCODE_MEDIA_PLAY || keyCode == KeyEvent.KEYCODE_MEDIA_PAUSE
            || keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN
            || keyCode == KeyEvent.KEYCODE_VOLUME_MUTE;
    }

    static void recordVehicleKey(int keyCode, int scanCode, String source, boolean longPress) {
        if (!isVehicleDiagKey(keyCode)) return;
        String row = "key=" + keyCode + " scan=" + scanCode + " long=" + longPress + " src=" + source;
        synchronized (KEY_RING) {
            KEY_RING[keyRingPos] = row;
            keyRingPos = (keyRingPos + 1) % KEY_RING_CAP;
            if (keyRingCount < KEY_RING_CAP) keyRingCount++;
        }
    }

    static String recentKeysSummary() {
        synchronized (KEY_RING) {
            if (keyRingCount == 0) return "(최근 차량 버튼 입력 없음)";
            StringBuilder sb = new StringBuilder();
            int start = (keyRingPos - keyRingCount + KEY_RING_CAP) % KEY_RING_CAP;
            for (int i = 0; i < keyRingCount; i++) {
                if (i > 0) sb.append('\n');
                sb.append("  ").append(KEY_RING[(start + i) % KEY_RING_CAP]);
            }
            return sb.toString();
        }
    }

    private static final class KeySlot {
        final int keyCode;
        final String label;
        final Object lock = new Object();
        boolean keyDown;
        boolean longTriggered;
        long lastLaunchAt;
        int launchSeq;
        Runnable pendingLong;

        KeySlot(int keyCode, String label) {
            this.keyCode = keyCode;
            this.label = label;
        }

        void cancelPendingLongLocked() {
            if (pendingLong != null) {
                MAIN.removeCallbacks(pendingLong);
                pendingLong = null;
            }
        }
    }

    private final Context app;
    private Binding binding;

    CustomKeyGuard(Context context) {
        this.app = context.getApplicationContext();
    }

    void start() {
        if (binding != null) return;
        try {
            binding = new Binding(this);
        } catch (Throwable error) {
            binding = null;
            Log.w(TAG, "ModeKeyListener unavailable", error);
        }
    }

    void stop() {
        if (binding == null) return;
        try {
            binding.close();
        } catch (Throwable ignored) {
        }
        binding = null;
    }

    /** HomeActivity.dispatchKeyEvent 경로: 스위치가 켜져 있으면 279 / 251 키를 직접 소비해 순정 화면이 뜨지 않게 한다. */
    static boolean handleActivityKey(Context context, KeyEvent event) {
        if (event == null || context == null) return false;
        int code = event.getKeyCode();
        if ((event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0)
                || (event.getFlags() & KeyEvent.FLAG_LONG_PRESS) != 0) {
            if (!isUnsafeToInterrupt(context)) {
                recordVehicleKey(code, event.getScanCode(), "activity",
                    (event.getFlags() & KeyEvent.FLAG_LONG_PRESS) != 0);
            }
        }
        KeySlot slot = slotFor(code);
        if (slot == null) return false;
        if (!isEnabled(context, slot)) return false;
        if (isUnsafeToInterrupt(context)) return false;
        processKey(context.getApplicationContext(), slot, "activity",
            event.getAction(), event.getFlags(), event.getRepeatCount());
        return true;
    }

    private static KeySlot slotFor(int keyCode) {
        if (keyCode == KEYCODE_SHORTCUT_CUSTOM) return CUSTOM_SLOT;
        if (keyCode == KEYCODE_SHORTCUT_MEDIA) return MEDIA_SLOT;
        if (keyCode == KEYCODE_SHORTCUT_SETUP) return SETUP_SLOT;
        return null;
    }

    private static boolean isEnabled(Context context, KeySlot slot) {
        if (slot == MEDIA_SLOT) return ThemePrefs.mediaKeyHub(context);
        if (slot == SETUP_SLOT) return ThemePrefs.setupKeySettings(context);
        return ThemePrefs.customKeyHome(context);
    }

    /** 후방/어라운드뷰 카메라 활성 또는 통화/벨소리 중에는 물리 버튼 가로채기를 건너뛴다. */
    static boolean isUnsafeToInterrupt(Context context) {
        if (context == null) return false;
        if (StockRadio.rearViewOn(context)) return true;
        if (PopupGuardService.callActive) return true;
        try {
            AudioManager am = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
            if (am != null) {
                int mode = am.getMode();
                if (mode == AudioManager.MODE_RINGTONE
                        || mode == AudioManager.MODE_IN_CALL
                        || mode == AudioManager.MODE_IN_COMMUNICATION) {
                    return true;
                }
            }
        } catch (Throwable ignored) { }
        return false;
    }

    private static void processKey(final Context app, final KeySlot slot, String source,
            int action, int flags, int repeat) {
        if (!isEnabled(app, slot) || isUnsafeToInterrupt(app)) {
            if (action == KeyEvent.ACTION_UP) {
                synchronized (slot.lock) {
                    slot.cancelPendingLongLocked();
                    slot.keyDown = false;
                    slot.longTriggered = false;
                }
            }
            return;
        }
        boolean isLong = (flags & KeyEvent.FLAG_LONG_PRESS) != 0;
        long now = SystemClock.uptimeMillis();
        Log.i(TAG, slot.label + "(" + slot.keyCode + ") " + source + " action=" + action
            + " flags=0x" + Integer.toHexString(flags) + " repeat=" + repeat + " long=" + isLong);

        boolean triggerShort = false;
        boolean triggerLong = false;
        synchronized (slot.lock) {
            if (action == KeyEvent.ACTION_DOWN) {
                if (!slot.keyDown && repeat == 0) {
                    slot.keyDown = true;
                    slot.longTriggered = false;
                    slot.cancelPendingLongLocked();
                    slot.pendingLong = new Runnable() {
                        @Override public void run() {
                            boolean fire = false;
                            synchronized (slot.lock) {
                                slot.pendingLong = null;
                                if (slot.keyDown && !slot.longTriggered
                                        && isEnabled(app, slot) && !isUnsafeToInterrupt(app)) {
                                    slot.longTriggered = true;
                                    slot.lastLaunchAt = SystemClock.uptimeMillis();
                                    fire = true;
                                }
                            }
                            if (fire) launchTargetWithGuard(app, slot, true);
                        }
                    };
                    MAIN.postDelayed(slot.pendingLong, LONG_PRESS_MS);
                } else if (isLong && !slot.longTriggered) {
                    slot.longTriggered = true;
                    slot.cancelPendingLongLocked();
                    if (now - slot.lastLaunchAt >= ACTION_COOLDOWN_MS) {
                        slot.lastLaunchAt = now;
                        triggerLong = true;
                    }
                }
            } else if (action == KeyEvent.ACTION_UP) {
                slot.cancelPendingLongLocked();
                boolean canceled = (flags & KeyEvent.FLAG_CANCELED) != 0;
                boolean wasLong = slot.longTriggered || isLong;
                boolean wasDown = slot.keyDown;
                slot.keyDown = false;
                slot.longTriggered = false;
                if (wasDown && !canceled && !wasLong && now - slot.lastLaunchAt >= ACTION_COOLDOWN_MS) {
                    slot.lastLaunchAt = now;
                    triggerShort = true;
                }
            }
        }

        if (triggerLong) launchTargetWithGuard(app, slot, true);
        else if (triggerShort) launchTargetWithGuard(app, slot, false);
    }

    /** 백업 경로: onAllKeyForService가 1.5초 이내 처리하지 못한 CUSTOM_SHORTCUT 브로드캐스트. */
    static void handleCustomShortcutBroadcast(Context context, Intent intent) {
        handleCustomShortcutBroadcast(context, intent, null);
    }

    /**
     * 1.0.145: 순정 ModeManagerService가 보내는 CUSTOM_SHORTCUT은 Ordered Broadcast다.
     * 즐겨찾기 홈 전환이 켜져 있을 때 abortBroadcast()로 차단하지 않으면 뒤따르는
     * com.android.buttonsettings/.receivers.HardKeyReceiver가 버튼 설정(ButtonSettings -> CustomButtonSetting)을
     * 강제로 실행해 화면이 깜빡이거나, 안드로이드 오토 종료 지연·콜드 스타트(>850ms) 때 버튼 설정 화면에서 멈춘다.
     * 따라서 customKeyHome 활성 & 안전 상태면 keyDown/longTriggered/쿨다운 여부와 무관하게
     * 먼저 브로드캐스트 전달을 중단하고, 실제 백업 홈 실행만 기존 조건대로 판단한다.
     */
    static void handleCustomShortcutBroadcast(Context context, Intent intent, BroadcastReceiver receiver) {
        if (!ThemePrefs.customKeyHome(context) || isUnsafeToInterrupt(context)) return;
        boolean aborted = false;
        if (receiver != null) {
            try {
                if (receiver.isOrderedBroadcast()) {
                    receiver.abortBroadcast();
                    aborted = true;
                }
            } catch (RuntimeException failure) {
                Log.w(TAG, "abortBroadcast failed for CUSTOM_SHORTCUT", failure);
            }
        }
        final Context app = context.getApplicationContext();
        long now = SystemClock.uptimeMillis();
        synchronized (CUSTOM_SLOT.lock) {
            // 1.0.11: MEDIA 와 같이, 키를 누르고 있거나(길게 판단 중) 길게 누르기가 막 동작했으면 백업 방송으로 덮지 않는다
            // (☆ 길게 눌러 순정 5W 홈으로 가려는데 테마 홈이 덮었다)
            if (CUSTOM_SLOT.keyDown || CUSTOM_SLOT.longTriggered) {
                Log.i(TAG, "broadcast CUSTOM_SHORTCUT blocked(aborted=" + aborted
                    + ", keyDown=" + CUSTOM_SLOT.keyDown + ", long=" + CUSTOM_SLOT.longTriggered + ")");
                return;
            }
            if (now - CUSTOM_SLOT.lastLaunchAt < BROADCAST_BACKUP_COOLDOWN_MS) {
                Log.i(TAG, "broadcast CUSTOM_SHORTCUT blocked(aborted=" + aborted + ", cooldown)");
                return;
            }
            CUSTOM_SLOT.lastLaunchAt = now;
        }
        Log.i(TAG, "broadcast CUSTOM_SHORTCUT backup(aborted=" + aborted + ") -> open ccNC theme home");
        launchTargetWithGuard(app, CUSTOM_SLOT, false);
    }

    /**
     * 백업 경로: MEDIAGATE_SHORTCUT 브로드캐스트.
     * 길게 누르기로 의도적으로 순정 MediaGate 탈출구를 연 직후(1.5초)는 가로채지 않는다.
     */
    static void handleMediaGateBroadcast(Context context, Intent intent) {
        if (!ThemePrefs.mediaKeyHub(context) || isUnsafeToInterrupt(context)) return;
        final Context app = context.getApplicationContext();
        long now = SystemClock.uptimeMillis();
        synchronized (MEDIA_SLOT.lock) {
            // 키를 누르고 있거나(길게 누르기 판단 중) 길게 누르기가 막 동작했으면 백업 방송으로 덮지 않는다(검수 test124).
            if (MEDIA_SLOT.keyDown || MEDIA_SLOT.longTriggered) return;
            if (now - MEDIA_SLOT.lastLaunchAt < BROADCAST_BACKUP_COOLDOWN_MS) return;
            MEDIA_SLOT.lastLaunchAt = now;
        }
        Log.i(TAG, "broadcast MEDIAGATE_SHORTCUT backup -> open ccNC media hub");
        launchTargetWithGuard(app, MEDIA_SLOT, false);
    }

    /**
     * 백업 경로: SETUP_SHORTCUT 브로드캐스트.
     * 길게 누르기로 의도적으로 순정 5W 설정 탈출구를 연 직후(1.5초)는 가로채지 않는다.
     */
    static void handleSetupShortcutBroadcast(Context context, Intent intent) {
        if (!ThemePrefs.setupKeySettings(context) || isUnsafeToInterrupt(context)) return;
        final Context app = context.getApplicationContext();
        long now = SystemClock.uptimeMillis();
        synchronized (SETUP_SLOT.lock) {
            if (SETUP_SLOT.keyDown || SETUP_SLOT.longTriggered) return;
            if (now - SETUP_SLOT.lastLaunchAt < BROADCAST_BACKUP_COOLDOWN_MS) return;
            SETUP_SLOT.lastLaunchAt = now;
        }
        Log.i(TAG, "broadcast SETUP_SHORTCUT backup -> open ccNC settings");
        launchTargetWithGuard(app, SETUP_SLOT, false);
    }

    /**
     * 1.0.186: 순정 앱 좌상단 홈(⌂) 버튼의 HOME_BLOCK(priority<=200) 먹통 구제 여부 판별(단위 테스트 공용).
     * - priority > 200 (프로필 비밀번호 잠금, 안전/시스템 락) 또는 음수면 절대 개입하지 않는다.
     * - 후방카메라·통화 중(unsafe)이면 절대 개입하지 않는다.
     * - 이미 테마 홈이 앞이거나, 대기 시간 동안 순정(AA/CarPlay 등)이 다른 화면으로 전환했다면 개입하지 않는다.
     * - 대기 후에도 여전히 같은 순정 앱 화면에 멈춰 있으면(먹통) ccNC 테마 홈으로 복귀한다.
     */
    static boolean shouldRecoverHomeBlock(int priority, boolean unsafe, String beforePkg, String afterPkg, String myPkg) {
        if (priority < 0 || priority > HOME_BLOCK_MAX_PRIORITY) return false;
        if (unsafe) return false;
        String me = myPkg == null ? "" : myPkg;
        String before = beforePkg == null ? "" : beforePkg;
        String after = afterPkg == null ? "" : afterPkg;
        if (!me.isEmpty() && (me.equals(before) || me.equals(after))) return false;
        if (!before.isEmpty() && !after.isEmpty() && !before.equals(after)) return false;
        return !before.isEmpty() || !after.isEmpty();
    }

    /**
     * 1.0.186 (실차 로그 K8-ccNC-log-20261227-171638.zip):
     * Android Auto/CarPlay 연결 중 ModeManagerService.getHomeKeyControlPriority()==200 상태에서는
     * 순정 내비·설정·라디오 등 순정 앱의 좌상단 홈(⌂) 버튼이 CATEGORY_HOME 대신 HOME_BLOCK(PRIORITY=200)만 쏜다.
     * 기본 런처가 ccNC 테마일 때 GalReceiverService가 화면 전환 없이 이를 넘겨버리면 홈 버튼이 완전 먹통이 된다.
     * 순정 리시버의 정상 처리를 방해하지 않도록 180ms(프로젝션 260ms) 대기 후 여전히 같은 순정 앱에 멈춰 있을 때만
     * ccNC 테마 홈을 연다.
     */
    static void handleHomeBlockBroadcast(Context context, Intent intent) {
        if (context == null || intent == null) return;
        int priority = intent.getIntExtra("PRIORITY", 0);
        if (priority < 0 || priority > HOME_BLOCK_MAX_PRIORITY) return;
        final Context app = context.getApplicationContext();
        if (isUnsafeToInterrupt(app)) return;
        final String myPkg = app.getPackageName();
        ComponentName topBefore = StockNavigation.foregroundFresh(app);
        final String beforePkg = topBefore == null ? "" : topBefore.getPackageName();
        if (myPkg.equals(beforePkg)) return;
        long now = SystemClock.uptimeMillis();
        long delayMs = isProjectionPackage(beforePkg) ? HOME_BLOCK_PROJ_DELAY_MS : HOME_BLOCK_CHECK_DELAY_MS;
        synchronized (HOME_BLOCK_LOCK) {
            if (now - lastHomeBlockLaunchAt < HOME_BLOCK_COOLDOWN_MS) return;
            if (pendingHomeBlock != null) MAIN.removeCallbacks(pendingHomeBlock);
            final Runnable task = new Runnable() {
                @Override public void run() {
                    synchronized (HOME_BLOCK_LOCK) {
                        if (pendingHomeBlock != this) return;
                        pendingHomeBlock = null;
                    }
                    boolean unsafe = isUnsafeToInterrupt(app);
                    ComponentName topAfter = StockNavigation.foregroundFresh(app);
                    String afterPkg = topAfter == null ? "" : topAfter.getPackageName();
                    if (!shouldRecoverHomeBlock(priority, unsafe, beforePkg, afterPkg, myPkg)) return;
                    synchronized (HOME_BLOCK_LOCK) {
                        long t = SystemClock.uptimeMillis();
                        if (t - lastHomeBlockLaunchAt < HOME_BLOCK_COOLDOWN_MS) return;
                        lastHomeBlockLaunchAt = t;
                    }
                    Log.i(TAG, "HOME_BLOCK(priority=" + priority + ") unhandled on " + afterPkg + " -> open ccNC theme home");
                    openCcncHome(app);
                }
            };
            pendingHomeBlock = task;
            MAIN.postDelayed(task, delayMs);
        }
    }

    private static void cancelOtherGuards(KeySlot active) {
        KeySlot[] all = new KeySlot[] { CUSTOM_SLOT, MEDIA_SLOT, SETUP_SLOT };
        for (KeySlot other : all) {
            if (other == active) continue;
            synchronized (other.lock) {
                other.launchSeq++;
            }
        }
    }

    private static boolean isProjectionPackage(String pkg) {
        return PKG_ANDROID_AUTO.equals(pkg) || PKG_CARPLAY.equals(pkg);
    }

    /**
     * 목표 화면을 즉시 열고, 다른 앱 화면에서 눌렀을 때 순정 앱(ButtonSettings / MediaGate / 5W 플레이어)이
     * 뒤늦게 덮으려 하면 다시 목표 화면을 전면으로 올린다.
     * 1.0.145: foregroundFresh()로 120ms 캐시 오판을 없애고, 즐겨찾기(☆)는 안드로이드 오토 종료 지연이나
     * 버튼 설정 콜드 스타트(>850ms)까지 대비해 1200·1600ms에 버튼 설정 또는 아직 못 빠져나온 프로젝션만 추가 구제한다.
     */
    private static void launchTargetWithGuard(final Context app, final KeySlot slot, final boolean longEscape) {
        cancelOtherGuards(slot);
        final int seq;
        synchronized (slot.lock) {
            seq = ++slot.launchSeq;
        }
        final String wantPkg = longEscape
            ? (slot == MEDIA_SLOT ? STOCK_MEDIAGATE.getPackageName()
                : (slot == SETUP_SLOT ? STOCK_SETTINGS.getPackageName() : STOCK_5W_HOME.getPackageName()))
            : app.getPackageName();
        final boolean[] reachedWant = new boolean[] { false };
        launchOnce(app, slot, longEscape);
        Runnable fastGuard = new Runnable() {
            @Override public void run() {
                if (!isEnabled(app, slot) || isUnsafeToInterrupt(app)) return;
                synchronized (slot.lock) {
                    if (seq != slot.launchSeq) return;
                }
                ComponentName top = StockNavigation.foregroundFresh(app);
                String pkg = top == null ? "" : top.getPackageName();
                if (wantPkg.equals(pkg)) {
                    reachedWant[0] = true;
                } else {
                    Log.i(TAG, slot.label + " guard recover from " + pkg + " -> " + wantPkg);
                    launchOnce(app, slot, longEscape);
                }
            }
        };
        MAIN.postDelayed(fastGuard, 240L);
        MAIN.postDelayed(fastGuard, 520L);
        MAIN.postDelayed(fastGuard, 850L);
        if (slot == CUSTOM_SLOT) {
            Runnable lateGuard = new Runnable() {
                @Override public void run() {
                    if (!isEnabled(app, slot) || isUnsafeToInterrupt(app)) return;
                    synchronized (slot.lock) {
                        if (seq != slot.launchSeq) return;
                    }
                    ComponentName top = StockNavigation.foregroundFresh(app);
                    String pkg = top == null ? "" : top.getPackageName();
                    if (wantPkg.equals(pkg)) {
                        reachedWant[0] = true;
                        return;
                    }
                    if (PKG_BUTTON_SETTINGS.equals(pkg)
                            || (!reachedWant[0] && isProjectionPackage(pkg))) {
                        Log.i(TAG, "custom late guard recover from " + pkg + " -> " + wantPkg);
                        launchOnce(app, slot, longEscape);
                    }
                }
            };
            MAIN.postDelayed(lateGuard, 1200L);
            MAIN.postDelayed(lateGuard, 1600L);
        }
    }

    private static void launchOnce(Context app, KeySlot slot, boolean longEscape) {
        if (slot == MEDIA_SLOT) {
            if (longEscape) openStockMediaGate(app);
            else openCcncMediaHub(app);
        } else if (slot == SETUP_SLOT) {
            if (longEscape) openStockSettings(app);
            else openCcncSettings(app);
        } else {
            if (longEscape) openStock5wHome(app);
            else openCcncHome(app);
        }
    }

    static void openCcncHome(Context app) {
        try {
            Intent intent = new Intent(app, com.android.launcher3.view.Launcher.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                .putExtra(HomeActivity.EXTRA_OPEN_APPS, false);
            app.startActivity(intent, HomeActivity.homeTransitionOptions(app));
            Log.i(TAG, "open ccNC theme home");
        } catch (RuntimeException failure) {
            Log.w(TAG, "openCcncHome failed", failure);
        }
    }

    static void openCcncMediaHub(Context app) {
        try {
            Intent intent = new Intent(app, com.android.launcher3.view.Launcher.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                .putExtra(HomeActivity.EXTRA_OPEN_MEDIA_HUB, true);
            app.startActivity(intent, HomeActivity.directTransitionOptions(app, false));
            Log.i(TAG, "open ccNC media hub");
        } catch (RuntimeException failure) {
            Log.w(TAG, "openCcncMediaHub failed", failure);
        }
    }

    static void openStock5wHome(Context app) {
        try {
            Intent intent = new Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_HOME)
                .setComponent(STOCK_5W_HOME)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
            app.startActivity(intent);
            Log.i(TAG, "open stock 5W home");
        } catch (RuntimeException failure) {
            Log.w(TAG, "openStock5wHome failed", failure);
        }
    }

    static void openStockMediaGate(Context app) {
        try {
            Intent intent = new Intent(Intent.ACTION_MAIN)
                .setComponent(STOCK_MEDIAGATE)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
            app.startActivity(intent);
        Log.i(TAG, "open stock 5W MediaGate (long-press escape)");
        } catch (RuntimeException failure) {
            Log.w(TAG, "openStockMediaGate failed", failure);
        }
    }

    static void openCcncSettings(Context app) {
        try {
            Intent intent = new Intent(app, com.android.launcher3.view.Launcher.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                .putExtra(HomeActivity.EXTRA_OPEN_SETTINGS, true);
            app.startActivity(intent, HomeActivity.directTransitionOptions(app, true));
            Log.i(TAG, "open ccNC settings");
        } catch (RuntimeException failure) {
            Log.w(TAG, "openCcncSettings failed", failure);
        }
    }

    static void openStockSettings(Context app) {
        try {
            Intent intent = new Intent(Intent.ACTION_MAIN)
                .setComponent(STOCK_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
            app.startActivity(intent);
            Log.i(TAG, "open stock 5W Settings (long-press escape)");
        } catch (RuntimeException failure) {
            Log.w(TAG, "openStockSettings failed", failure);
        }
    }

    private static final class Binding {
        private final ModeManager manager;
        private final Receiver receiver;

        Binding(CustomKeyGuard owner) {
            manager = new ModeManager(owner.app);
            receiver = new Receiver(owner);
            manager.registerModeKeyListener(receiver, new int[] { MODE_ALLKEY });
            Log.i(TAG, "ModeKeyListener registered (ALLKEY=" + MODE_ALLKEY + ")");
        }

        void close() {
            manager.unregisterModeKeyListener(receiver);
        }
    }

    private static final class Receiver extends ModeKeyListener {
        private final CustomKeyGuard owner;

        Receiver(CustomKeyGuard owner) {
            this.owner = owner;
        }

        @Override public void onAllKeyForService(int action, int flags, int deviceId, int keyCode,
                int scanCode, int metaState, int repeatCount, boolean isViewHandled) {
            if ((action == KeyEvent.ACTION_DOWN && repeatCount == 0)
                    || (flags & KeyEvent.FLAG_LONG_PRESS) != 0) {
                if (!isUnsafeToInterrupt(owner.app)) {
                    recordVehicleKey(keyCode, scanCode, "mode", (flags & KeyEvent.FLAG_LONG_PRESS) != 0);
                }
            }
            KeySlot slot = slotFor(keyCode);
            if (slot == null) return;
            processKey(owner.app, slot, "onAllKeyForService", action, flags, repeatCount);
        }
    }
}
