package io.github.k8home;

import android.app.Service;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothHeadset;
import android.bluetooth.BluetoothProfile;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.List;

/**
 * Keeps the stock Bluetooth track popup closed whenever the track changes, not only while the theme is open.
 *
 * The stock BT app pops a track card over the right split screen on every track change (steering-wheel keys
 * included). The theme's own listeners live only while the home screen or the theme's map session is up, so
 * the popup came back on the plain stock navigation (car test 0.5.0-test19). Like K8 Now Playing's overlay
 * service, this small sticky service listens all the time and sends the stock cancel broadcast.
 * 처음 받은 제목도 닫는다: 재부팅 뒤 첫 곡 넘기기 때 팝업이 4초 동안 남았다(실차 2026-11-23, 앞 제목을 몰라 건너뜀).
 * 팝업이 없을 때의 취소는 순정이 그냥 버린다.
 */
public final class PopupGuardService extends Service {
    private static final String TAG = "K8HomePopup";
    /** 1.0.44: 통화 상태 변경을 홈·지도(NavBarService)에 즉시 전달하는 앱 내부 방송. */
    static final String ACTION_CALL_STATE_UPDATED = "io.github.k8home.action.CALL_STATE_UPDATED";
    /** 1.0.44: 순정 Bluetooth(HfDeviceService)가 패키지 지정 없이 전역 발송하는 블루투스 통화 방송 2종. */
    static final String BT_CALL_STATE_CHANGED = "com.broadcom.bt.hfdevice.profile.action.CALL_STATE_CHANGED";
    static final String BT_MOBIS_CALL_STATUS = "com.broadcom.bt.hfdevice.profile.action.MOBIS_BT_CALL_STATUS";
    private static final String BT_OEM_CONNECTION = "com.broadcom.bt.hfdevice.hfbtcm.action.BTCM_CONNECTION_STATE_CHANGED";
    private static final String BT_OEM_HEADSET = "com.broadcom.bt.hfdevice.BluetoothHfDevice";
    private static final String BT_OEM_EVENT_HANDLER = "com.broadcom.bt.hfdevice.IBluetoothHfDeviceEventHandler";
    private static final int MOBIS_STATUS_CALL_STATE = 0x13;
    private static final String VOICE_STOCK_SCENE = "kr.blackr.split.action.VOICE_STOCK_SCENE";
    private static final String[] VOICE_START_ACTIONS = {
        "com.mobis.intent.action.VR_START", "com.hkmc.intent.action.start_dialog_vr"
    };
    private static final String[] VOICE_END_ACTIONS = {
        "com.mobis.intent.action.VR_END", "com.hkmc.intent.action.stop_dialog_vr",
        "com.mobis.intent.action.VR_FINISH", "com.hkmc.intent.action.end_dialog_vr"
    };
    private static volatile PopupGuardService liveInstance;
    private VoiceOverlayView voiceOverlay;
    private android.view.WindowManager voiceWindows;
    private final Runnable voiceOverlayTimeout = new Runnable() {
        @Override public void run() { removeGuardVoiceOverlay(); }
    };
    private TrackBannerView trackBanner;
    private long lastProjReqAt;
    private final Runnable trackBannerTimeout = new Runnable() {
        @Override public void run() { removeTrackBanner(); }
    };

    private volatile StockMedia media = StockMedia.EMPTY;
    /** 1.0.142: 홈이 가려진 동안에도 여기서는 곡 방송을 계속 받는다. 홈이 돌아오면 이 곡으로 바로 맞춘다(REQUEST 답을 기다리지 않음). */
    private static volatile StockMedia latest = StockMedia.EMPTY;
    private static volatile long latestAt;

    /** 마지막으로 받은 곡(없거나 30분 넘게 오래됐으면 EMPTY). */
    static StockMedia latestMedia() {
        StockMedia m = latest;
        if (m == null || android.os.SystemClock.elapsedRealtime() - latestAt > 30L * 60L * 1000L) return StockMedia.EMPTY;
        return m;
    }
    static volatile boolean callActive;
    static volatile int callStateCode;
    static volatile String callStateLabel = "", callCaller = "", callSource = "";
    static volatile long callStartedAt;
    static volatile int callSessionSeq;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private StockPhoneBook phoneBook;
    private volatile BluetoothProfile oemHeadset;
    private static volatile BluetoothProfile oemHeadsetRef;
    private boolean destroyed;
    private int btLastSetupState = 6;
    private String btLastNumber = "", btLookupRequested = "", btResolvedNumber = "", btResolvedName = "";

    static boolean isActiveCallCode(int code) {
        return code == 1 || code == 2 || code == 4 || code == 5 || code == 6 || code == 9;
    }

    /**
     * 1.0.181 (Apple CarPlay 연결 시 '전화 통화' 오표시 수정):
     * 순정 HKMC_DiPO(com.daudio.app.dipo.g.b)는 CarPlay 연결·대기 시 com.hkmc.carplay.call.widgetupdate 에
     * phone_call_state=8 또는 -1 을 송신한다. 기존 코드는 c!=0 && c!=3 을 모두 활성 통화로 취급해
     * 비통화 상태에서도 상단에 '전화 통화' 배너를 띄웠다.
     * 활성 코드 화이트리스트(1,2,4,5,6,9)만 통화로 인정하고 나머지(0,3,8,-1 등)는 모두 0(비활성)으로 정규화한다.
     */
    static int normalizeWidgetCallCode(Object rawCode, Object rawState, boolean invisible) {
        if (invisible) return 0;
        if (rawCode instanceof Number) {
            int c = ((Number) rawCode).intValue();
            return isActiveCallCode(c) ? c : 0;
        }
        if (rawCode instanceof String) {
            String s = ((String) rawCode).trim();
            if (!s.isEmpty()) {
                try {
                    int c = Integer.parseInt(s);
                    return isActiveCallCode(c) ? c : 0;
                } catch (NumberFormatException ignored) { }
            }
        }
        if (rawState == null) return 0;
        String st = String.valueOf(rawState).trim();
        if (st.isEmpty() || "null".equalsIgnoreCase(st)) return 0;
        try {
            int c = Integer.parseInt(st);
            return isActiveCallCode(c) ? c : 0;
        } catch (NumberFormatException ignored) { }
        String up = st.toUpperCase(java.util.Locale.US);
        if ("DIALING".equals(up) || "OUTGOING".equals(up) || "ALERTING".equals(up)) return 1;
        if ("ACTIVE".equals(up) || "OFFHOOK".equals(up) || "IN_CALL".equals(up)) return 2;
        if ("HOLD".equals(up) || "HELD".equals(up)) return 5;
        if ("RINGING".equals(up) || "INCOMING".equals(up)) return 6;
        if ("WAITING".equals(up)) return 9;
        return 0;
    }

    static String callLabelFor(int code) {
        switch (code) {
            case 1: return "전화 거는 중";
            case 2: return "통화 진행 중";
            case 4: return "통화 전환 중";
            case 5: return "통화 보류";
            case 6: return "전화 수신 중";
            case 9: return "수신 통화 대기";
            default: return "";
        }
    }

    /** MobisBTCallInfo.GetRepresentCallStatus() / getMobisBTStatus(0x13) -> phone_call_state 코드. */
    private static int mobisCallStateToCode(int mobisState) {
        switch (mobisState) {
            case 0: return 0; // MOBIS_BT_CALL_STATE_NOCALL
            case 1: return 5; // MOBIS_BT_CALL_STATE_HELD
            case 2: return 2; // MOBIS_BT_CALL_STATE_ACTIVE
            case 3: return 1; // MOBIS_BT_CALL_STATE_OUTGOING (발신 중)
            case 4: return 6; // MOBIS_BT_CALL_STATE_INCOMING (수신 중)
            case 5: return 9; // MOBIS_BT_CALL_STATE_WAITING (수신 통화 대기)
            case 6: return 4; // MOBIS_BT_CALL_STATE_INCOMING_HOLD (통화 전환 중)
            default: return -1;
        }
    }

    private int queryMobisCallCode() {
        return queryMobisCallCode(oemHeadset);
    }

    private static int queryMobisCallCode(BluetoothProfile proxy) {
        if (proxy == null) return -1;
        try {
            Object raw = proxy.getClass().getMethod("getMobisBTStatus", int.class).invoke(proxy, MOBIS_STATUS_CALL_STATE);
            if (raw instanceof Number) return mobisCallStateToCode(((Number) raw).intValue());
        } catch (Exception | LinkageError ignored) { }
        return -1;
    }

    /** BluetoothHfDevice.getCallStateInfo(device) -> {numActive, callSetupState, numHeld} 또는 null. */
    private int[] queryHfpCallStateInfo() {
        BluetoothProfile proxy = oemHeadset;
        if (proxy == null) return null;
        try {
            List<BluetoothDevice> devs = proxy.getConnectedDevices();
            BluetoothDevice dev = (devs != null && !devs.isEmpty()) ? devs.get(0) : null;
            if (dev == null) return null;
            Object info = proxy.getClass().getMethod("getCallStateInfo", BluetoothDevice.class).invoke(proxy, dev);
            if (info == null) return null;
            Class<?> c = info.getClass();
            int active = ((Number) c.getMethod("getNumActiveCall").invoke(info)).intValue();
            int setup = ((Number) c.getMethod("getCallSetupState").invoke(info)).intValue();
            int held = ((Number) c.getMethod("getNumHeldCall").invoke(info)).intValue();
            return new int[] { active, setup, held };
        } catch (Exception | LinkageError ignored) {
            return null;
        }
    }

    private static boolean isAudioModeInCall(Context context) {
        if (context == null) return false;
        try {
            android.media.AudioManager am = (android.media.AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
            if (am != null) {
                int m = am.getMode();
                return m == android.media.AudioManager.MODE_IN_CALL
                    || m == android.media.AudioManager.MODE_IN_COMMUNICATION
                    || m == android.media.AudioManager.MODE_RINGTONE;
            }
        } catch (RuntimeException ignored) { }
        return false;
    }

    static boolean isRunning() { return liveInstance != null; }

    private void notifyCallStateUpdated() {
        if (callActive) dismissVoiceOverlay();
        OverlayCoordinator.onCallStateChanged(callActive);
        try {
            sendBroadcast(new Intent(ACTION_CALL_STATE_UPDATED).setPackage(getPackageName()));
        } catch (RuntimeException ignored) { }
    }

    private void scheduleContactLookup(final int sessionSeq, final String number) {
        if (number == null || number.isEmpty() || number.equals(btLookupRequested)) return;
        btLookupRequested = number;
        MediaWork.HANDLER.post(new Runnable() {
            @Override public void run() {
                StockPhoneBook pb = phoneBook;
                if (pb == null || destroyed) return;
                final String found = pb.lookupNameByNumber(number);
                if (found.isEmpty()) return;
                mainHandler.post(new Runnable() {
                    @Override public void run() {
                        if (destroyed || !callActive || callSessionSeq != sessionSeq) return;
                        if (!"블루투스".equals(callSource)) return;
                        btResolvedNumber = number;
                        btResolvedName = found;
                        if (!found.equals(callCaller)) {
                            CallTracker.Call c = calls.get("블루투스");
                            if (c != null) c.who = found;
                            callCaller = found;
                            notifyCallStateUpdated();
                        }
                    }
                });
            }
        });
    }

    private final CallTracker calls = new CallTracker();

    /** 순정 DiPO 의 통화 상태(0 끝남 · 1 울림/거는 중 · 2 통화). 위젯 방송과 달리 블루투스 상태와 상관없이 항상 나온다. */
    static final String CARPLAY_CALL_STATUS = "com.daudio.app.dipo.callstatus";

    private synchronized void applyCallState(String src, int codeVal, String rawName, String rawNumber) {
        long now = SystemClock.elapsedRealtime();
        if (codeVal == 0) {
            // 끝난 출처만 지운다. 다른 출처의 통화가 남아 있으면 그 통화를 계속 보여 준다.
            calls.end(src);
            if (CallTracker.BLUETOOTH.equals(src) || src.isEmpty()) {
                btLastSetupState = 6;
                btLastNumber = "";
                btLookupRequested = "";
                btResolvedNumber = "";
                btResolvedName = "";
            }
            publishCall("src=" + src);
            return;
        }
        if (CallTracker.CARPLAY.equals(src) && calls.lateCarplayTick(codeVal, now)) return;

        CallTracker.Call prev = calls.get(src);
        String name = StockMedia.text(rawName);
        String num = StockMedia.text(rawNumber);
        String who;
        if (!name.isEmpty()) {
            who = name;
        } else if (!num.isEmpty()) {
            if ("블루투스".equals(src)) {
                btLastNumber = num;
                if (num.equals(btResolvedNumber) && !btResolvedName.isEmpty()) {
                    who = btResolvedName;
                } else {
                    who = StockPhoneBook.formatPhoneNumber(num);
                }
            } else {
                who = StockPhoneBook.formatPhoneNumber(num);
            }
        } else if (prev != null && !prev.who.isEmpty()) {
            who = prev.who;
        } else if ("블루투스".equals(src) && !btLastNumber.isEmpty()) {
            who = btLastNumber.equals(btResolvedNumber) && !btResolvedName.isEmpty()
                ? btResolvedName : StockPhoneBook.formatPhoneNumber(btLastNumber);
        } else {
            who = "";
        }
        calls.update(src, codeVal, who, now);
        publishCall("src=" + src);
        if ("블루투스".equals(src) && name.isEmpty() && !num.isEmpty()) {
            scheduleContactLookup(callSessionSeq, num);
        }
    }

    /** calls 의 현재 통화를 화면들이 읽는 값으로 옮기고, 바뀌었을 때만 알린다. */
    private void publishCall(String why) {
        boolean was = callActive;
        CallTracker.Call c = calls.current();
        if (c == null) {
            mainHandler.removeCallbacks(callVerify);
            callStateCode = 0;
            callStateLabel = "";
            callCaller = "";
            callSource = "";
            callStartedAt = 0L;
            callActive = false;
            if (was) {
                Log.i(TAG, "call state ended " + why);
                notifyCallStateUpdated();
            }
            return;
        }
        boolean changed = !was || callStateCode != c.code || !callCaller.equals(c.who)
            || !callSource.equals(c.source) || callStartedAt != c.startedAt;
        if (!changed) return;
        String label = callLabelFor(c.code);
        callStateCode = c.code;
        callStateLabel = label.isEmpty() ? "통화 진행 중" : label;
        callCaller = c.who;
        callSource = c.source;
        callStartedAt = c.startedAt;
        if (!was) callSessionSeq++;
        callActive = true;
        if (!was) {
            MediaKeys.stopPopupCancel();
            mainHandler.removeCallbacks(callVerify);
            mainHandler.postDelayed(callVerify, CALL_VERIFY_MS);
        }
        Log.i(TAG, "call state src=" + callSource + " code=" + callStateCode + " seq=" + callSessionSeq);
        notifyCallStateUpdated();
    }

    private void onCarplayCallStatus(int status) {
        if (status == 1 || status == 2) {
            calls.carplayStarted();
            return;
        }
        if (status != 0) return;
        boolean ended;
        synchronized (this) {
            ended = calls.carplayFinished(SystemClock.elapsedRealtime());
            if (ended) publishCall("src=Apple CarPlay via callstatus");
        }
        if (ended && callActive) mainHandler.postDelayed(dropStaleBluetoothCall, 2000L);
    }

    /** 카플레이 통화가 끝났는데 블루투스 통화만 남으면, 정말 통화 중인지 순정에 묻고 아니면 지운다. */
    private final Runnable dropStaleBluetoothCall = new Runnable() {
        @Override public void run() {
            MediaWork.HANDLER.post(new Runnable() {
                @Override public void run() {
                    if (destroyed || queryMobisCallCode() > 0 || isAudioModeInCall(PopupGuardService.this)) return;
                    mainHandler.post(new Runnable() {
                        @Override public void run() {
                            if (!destroyed && "블루투스".equals(callSource)) applyCallState("블루투스", 0, "", "");
                        }
                    });
                }
            });
        }
    };

    private static final long CALL_VERIFY_MS = 2500L;
    /** 종료 방송을 놓쳐도 배너가 남지 않게 통화 중에만 확인한다(순정 조회는 작업 스레드에서). */
    private final Runnable callVerify = new Runnable() {
        @Override public void run() {
            if (destroyed || !callActive) return;
            MediaWork.HANDLER.post(new Runnable() {
                @Override public void run() {
                    final int bt = queryMobisCallCode();
                    mainHandler.post(new Runnable() {
                        @Override public void run() {
                            if (destroyed || !callActive) return;
                            synchronized (PopupGuardService.this) {
                                if (calls.expireSilentCarplay(SystemClock.elapsedRealtime())) {
                                    publishCall("src=Apple CarPlay via silence");
                                }
                                if (calls.bluetoothRead(bt)) publishCall("src=블루투스 via check");
                            }
                            if (callActive) mainHandler.postDelayed(callVerify, CALL_VERIFY_MS);
                        }
                    });
                }
            });
        }
    };

    private void handleHfpCallSetup(int setup, int numActive, int numHeld, String number, boolean activeHold) {
        if (setup >= 0) btLastSetupState = setup;
        int code;
        if (setup == 2 || setup == 3) {
            // DIALING / ALERTING: CLCC 응답 전이라도 즉시 발신 중(1)으로 전환한다.
            code = 1;
        } else if (setup == 4) {
            code = 6;
        } else if (setup == 5) {
            code = 9;
        } else if (setup == 0) {
            code = 2;
        } else if (setup == 6) {
            // IDLE(callSetup 종료): 통화 연결(numActive>0 / mobisCode>0)인지 종료(0)인지 판별한다.
            int mobisCode = queryMobisCallCode();
            if (mobisCode > 0) code = mobisCode;
            else if (activeHold || numHeld > 0) code = 5;
            else if (numActive > 0) code = 2;
            else if (mobisCode == 0 || (numActive == 0 && numHeld == 0)) code = 0;
            else if (isAudioModeInCall(this)) code = 2;
            else return;
        } else {
            code = queryMobisCallCode();
            if (code < 0) return;
        }
        applyCallState("블루투스", code, "", number);
    }

    private int oemHeadsetRetry;
    private static final int MAX_OEM_HEADSET_RETRIES = 3;
    private final Runnable rebindOemHeadsetTask = new Runnable() {
        @Override public void run() {
            if (destroyed || oemHeadset != null) return;
            Log.i(TAG, "BluetoothHfDevice rebind attempt=" + oemHeadsetRetry);
            bindOemHeadset();
        }
    };

    /** 블루투스 끊김·재연결 시 OEM 핸즈프리 프록시 재바인딩 대기 시간(ms). -1이면 재시도 안 함. */
    static long nextHeadsetRebindDelayMs(boolean hasProxy, int retryCount, boolean onStateOnOrConnected) {
        if (hasProxy) return -1L;
        if (onStateOnOrConnected) return 1500L;
        if (retryCount < 0 || retryCount >= MAX_OEM_HEADSET_RETRIES) return -1L;
        return retryCount == 0 ? 2000L : 5000L;
    }

    private void scheduleOemHeadsetRebind(boolean onStateOnOrConnected) {
        if (destroyed || oemHeadset != null) return;
        if (onStateOnOrConnected) oemHeadsetRetry = 0;
        long delay = nextHeadsetRebindDelayMs(false, oemHeadsetRetry, onStateOnOrConnected);
        if (delay < 0L) return;
        if (!onStateOnOrConnected) oemHeadsetRetry++;
        mainHandler.removeCallbacks(rebindOemHeadsetTask);
        mainHandler.postDelayed(rebindOemHeadsetTask, delay);
    }

    private void bindOemHeadset() {
        try {
            Class<?> api = Class.forName(BT_OEM_HEADSET);
            api.getMethod("getProxy", Context.class, BluetoothProfile.ServiceListener.class)
                .invoke(null, getApplicationContext(), new BluetoothProfile.ServiceListener() {
                    @Override public void onServiceConnected(int kind, final BluetoothProfile profile) {
                        mainHandler.post(new Runnable() {
                            @Override public void run() {
                                if (destroyed) {
                                    closeOemHeadset(profile);
                                    return;
                                }
                                mainHandler.removeCallbacks(rebindOemHeadsetTask);
                                oemHeadsetRetry = 0;
                                if (oemHeadset != profile) closeOemHeadset(oemHeadset);
                                oemHeadset = profile;
                                oemHeadsetRef = profile;
                                registerOemHeadsetCallback(profile);
                                int code = queryMobisCallCode();
                                if (code > 0) applyCallState("블루투스", code, "", "");
                            }
                        });
                    }

                    @Override public void onServiceDisconnected(int kind) {
                        mainHandler.post(new Runnable() {
                            @Override public void run() {
                                oemHeadset = null;
                                oemHeadsetRef = null;
                                if (!destroyed) scheduleOemHeadsetRebind(false);
                            }
                        });
                    }
                });
        } catch (Exception | LinkageError ignored) { }
    }

    private void registerOemHeadsetCallback(BluetoothProfile profile) {
        if (profile == null) return;
        try {
            Class<?> handlerType = Class.forName(BT_OEM_EVENT_HANDLER);
            Object proxy = Proxy.newProxyInstance(handlerType.getClassLoader(), new Class<?>[] { handlerType },
                new InvocationHandler() {
                    @Override public Object invoke(Object p, Method method, Object[] args) {
                        String name = method.getName();
                        if ("onMobisBTCallInfo".equals(name) && args != null && args.length >= 1 && args[0] != null) {
                            handleMobisCallInfo(args[0]);
                        } else if ("onCallStateChange".equals(name) && args != null && args.length >= 5) {
                            final int setup = args[1] instanceof Number ? ((Number) args[1]).intValue() : -1;
                            final int active = args[2] instanceof Number ? ((Number) args[2]).intValue() : -1;
                            final int held = args[3] instanceof Number ? ((Number) args[3]).intValue() : -1;
                            final String num = args[4] == null ? "" : String.valueOf(args[4]);
                            mainHandler.post(new Runnable() {
                                @Override public void run() {
                                    if (!destroyed) handleHfpCallSetup(setup, active, held, num, false);
                                }
                            });
                        } else if ("toString".equals(name)) {
                            return "K8HomeHfEventHandler";
                        } else if ("hashCode".equals(name)) {
                            return System.identityHashCode(p);
                        } else if ("equals".equals(name)) {
                            return p == (args != null && args.length > 0 ? args[0] : null);
                        }
                        Class<?> rt = method.getReturnType();
                        if (rt == boolean.class) return Boolean.FALSE;
                        if (rt.isPrimitive() && rt != void.class) return 0;
                        return null;
                    }
                });
            profile.getClass().getMethod("registerEventHandler", handlerType).invoke(profile, proxy);
            Log.i(TAG, "BluetoothHfDevice event handler registered");
        } catch (Exception | LinkageError failure) {
            Log.w(TAG, "BluetoothHfDevice event handler unavailable: " + failure);
        }
    }

    private void handleMobisCallInfo(Object info) {
        try {
            Class<?> c = info.getClass();
            int rep = ((Number) c.getMethod("GetRepresentCallStatus").invoke(info)).intValue();
            final int code = mobisCallStateToCode(rep);
            if (code < 0) return;
            String callerName = "";
            String callerNumber = "";
            if (code != 0) {
                try {
                    Object n = c.getMethod("GetCallerName", int.class).invoke(info, 0);
                    callerName = StockMedia.text(n);
                } catch (Exception ignored) { }
                try {
                    Object num = c.getMethod("GetCallerNumber", int.class).invoke(info, 0);
                    callerNumber = StockMedia.text(num);
                } catch (Exception ignored) { }
                if (callerNumber.isEmpty()) {
                    try {
                        Object inc = c.getMethod("GetIncomingNumber").invoke(info);
                        callerNumber = StockMedia.text(inc);
                    } catch (Exception ignored) { }
                }
                // 순정이 이름 칸에 전화번호를 그대로 넣거나 프라이버시 모드일 때는 번호로 취급한다.
                if (!callerName.isEmpty() && callerName.equals(callerNumber)) callerName = "";
                if (!callerName.isEmpty() && phoneBook != null && phoneBook.privacyMode()) callerName = "";
            }
            final String fName = callerName;
            final String fNum = callerNumber;
            mainHandler.post(new Runnable() {
                @Override public void run() {
                    if (!destroyed) applyCallState("블루투스", code, fName, fNum);
                }
            });
        } catch (Exception | LinkageError ignored) { }
    }

    private static void closeOemHeadset(BluetoothProfile profile) {
        if (profile == null) return;
        try {
            profile.getClass().getMethod("unregisterEventHandler").invoke(profile);
        } catch (Exception | LinkageError ignored) { }
        try {
            profile.getClass().getMethod("closeProxy").invoke(profile);
        } catch (Exception | LinkageError ignored) { }
    }

    /** 통화·발신·수신 중이면 true (순정 전화 팝업/화면을 광역 팝업 차단이 건드리지 않게 보호). */
    static boolean isCallActive(Context context) {
        if (callActive) return true;
        if (context == null) return false;
        try {
            android.media.AudioManager am = (android.media.AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
            if (am != null) {
                int m = am.getMode();
                lastAudioCall = isCallAudioMode(m);
                lastAudioModeAt = SystemClock.elapsedRealtime();
                if (lastAudioCall) return true;
            }
        } catch (RuntimeException ignored) { }
        return false;
    }

    private static boolean isCallAudioMode(int m) {
        return m == android.media.AudioManager.MODE_IN_CALL
            || m == android.media.AudioManager.MODE_IN_COMMUNICATION
            || m == android.media.AudioManager.MODE_RINGTONE;
    }

    private static volatile boolean lastAudioCall;
    private static volatile long lastAudioModeAt;

    /**
     * 1.0.142(렉 점검): UI 스레드용. AudioManager.getMode() 는 바인더(system_server)라 하단바 감시(0.4초)·재생 위치 방송(1초)
     * 마다 UI 스레드에서 부르면 차가 바쁠 때 끊김이 생긴다. 통화 방송 값(callActive)이 우선이고, 다른 스레드가 maxAgeMs 안에
     * 읽은 오디오 모드가 있으면 그 값을, 없으면 예전처럼 직접 읽는다.
     */
    static boolean isCallActiveRecent(Context context, long maxAgeMs) {
        if (callActive) return true;
        long at = lastAudioModeAt;
        if (at != 0 && SystemClock.elapsedRealtime() - at <= maxAgeMs) return lastAudioCall;
        return isCallActive(context);
    }

    /**
     * 백그라운드 OSD 워커용 실시간 통화 감지(1.0.82).
     * 수신/발신 방송과 AudioManager 모드 전환 직전의 짧은 틈에도 HFP 프록시 상태(getMobisBTStatus(0x13))를
     * 즉시 확인해, 미디어 팝업 차단이 순정 전화 사이드 팝업을 건드리지 않도록 막는다.
     */
    static boolean isCallActiveLive(Context context) {
        if (isCallActive(context)) return true;
        return queryMobisCallCode(oemHeadsetRef) > 0;
    }

    /**
     * 1.0.83: 사용자가 통화 배너/분할 통화 화면에서 '받기' 또는 '거절/끊기'를 직접 눌렀을 때만 호출.
     * 순정 BluetoothHfDevice OEM 메서드를 반사로 탐색 호출하고, 미지원 시 false(호출 측에서 순정 전화 화면 열기로 폴백).
     */
    static boolean answerCall() {
        return invokeHfCallAction(new String[] { "acceptIncomingCall", "answerCall", "answer" });
    }

    static boolean rejectOrHangupCall() {
        boolean incoming = callStateCode == 6 || callStateCode == 9;
        String[] candidates = incoming
            ? new String[] { "rejectIncomingCall", "rejectCall", "hangup", "terminateCall", "endCall" }
            : new String[] { "hangup", "terminateCall", "endCall", "rejectIncomingCall" };
        return invokeHfCallAction(candidates);
    }

    private static boolean invokeHfCallAction(String[] methodNames) {
        BluetoothProfile proxy = oemHeadsetRef;
        if (proxy == null) return false;
        BluetoothDevice dev = null;
        try {
            List<BluetoothDevice> devs = proxy.getConnectedDevices();
            if (devs != null && !devs.isEmpty()) dev = devs.get(0);
        } catch (RuntimeException ignored) { }
        Class<?> cls = proxy.getClass();
        for (String name : methodNames) {
            try {
                if (dev != null) {
                    try {
                        Object res = cls.getMethod(name, BluetoothDevice.class).invoke(proxy, dev);
                        if (!(res instanceof Boolean) || Boolean.TRUE.equals(res)) {
                            Log.i(TAG, "HFP call action ok: " + name + "(dev)");
                            return true;
                        }
                    } catch (NoSuchMethodException ignored) { }
                }
                try {
                    Object res = cls.getMethod(name).invoke(proxy);
                    if (!(res instanceof Boolean) || Boolean.TRUE.equals(res)) {
                        Log.i(TAG, "HFP call action ok: " + name + "()");
                        return true;
                    }
                } catch (NoSuchMethodException ignored) { }
            } catch (Exception | LinkageError failure) {
                Log.w(TAG, "HFP call action failed: " + name, failure);
            }
        }
        return false;
    }
    /** 블루투스 서비스의 재생 위치 방송(1초마다). 곡이 바뀌면 위치 -1 이거나 길이가 바뀌거나 위치가 처음으로 돌아간다. */
    static final String BT_POSITION = "com.broadcom.bt.avrcp.profile.action.CURRENT_PLAY_POSITION";
    private long lastPos = Long.MIN_VALUE, lastLen = Long.MIN_VALUE;
    static final String PROJECTION_STATUS = "com_phoneprojection_status_change";
    private Object splitOsdListener;
    private CustomKeyGuard customKeyGuard;

    private static boolean isMediaOsdType(int type) {
        return type == MediaKeys.OSD_TYPE_RADIO
            || type == MediaKeys.OSD_TYPE_MEDIA
            || type == MediaKeys.OSD_TYPE_NATURESOUND;
    }

    /** 1.0.145: CUSTOM_SHORTCUT 전용 고우선순위(999) 리시버 — 순정 ButtonSettings.HardKeyReceiver(0)보다 먼저 받아 abortBroadcast()로 차단한다. */
    private final BroadcastReceiver customShortcutReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (intent == null) return;
            if (CustomKeyGuard.ACTION_CUSTOM_SHORTCUT.equals(intent.getAction())) {
                CustomKeyGuard.handleCustomShortcutBroadcast(PopupGuardService.this, intent, this);
            }
        }
    };

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (intent == null) return;
            String action = intent.getAction();
            if (Intent.ACTION_SCREEN_OFF.equals(action) || StockNavigation.REARVIEW_ON.equals(action)
                    || VOICE_STOCK_SCENE.equals(action)) {
                removeGuardVoiceOverlay();
                return;
            }
            for (String a : VOICE_START_ACTIONS) {
                if (a.equals(action)) {
                    showGuardVoiceOverlay(VoiceOverlayView.extractScene(intent), VoiceOverlayView.extractText(intent));
                    return;
                }
            }
            for (String a : VOICE_END_ACTIONS) {
                if (a.equals(action)) {
                    removeGuardVoiceOverlay();
                    return;
                }
            }
            if (PROJECTION_STATUS.equals(action)) {
                // 순정 런처와 같은 방송: 연결된 폰 프로젝션 앱(Android Auto·CarPlay). 방송이 남지 않아(sticky 아님) 늘 떠 있는 여기서 기억한다.
                Bundle e = intent.getExtras();
                String pkg = e == null ? "" : String.valueOf(e.get("PhoneProjection_PackageName"));
                StringBuilder all = new StringBuilder();
                // 값은 패키지·종류·상태처럼 기기 정보가 아닌 것만 남긴다(주소·MAC 이 섞일 수 있음).
                if (e != null) for (String k : e.keySet()) {
                    all.append(k);
                    if (k.matches("(?i).*(package|class|status|type|mode|state).*")) all.append('=').append(e.get(k));
                    all.append(' ');
                }
                Log.i(TAG, "projection status " + all + "package=" + pkg);
                if ("null".equals(pkg)) pkg = "";
                ProjectionState.Snapshot snap = ProjectionState.recordStatusBroadcast(PopupGuardService.this, pkg);
                if (!snap.carplayConnected) {
                    applyCallState("Apple CarPlay", 0, "", "");
                }
                return;
            }
            if (ProjectionState.ACTION_CARPLAY_USB_ATTACHED.equals(action)
                    || ProjectionState.ACTION_CARPLAY_BT_ATTACHED.equals(action)
                    || ProjectionState.ACTION_DIPO_START.equals(action)) {
                Log.i(TAG, "carplay connected via " + action);
                ProjectionState.recordConnectionEvent(PopupGuardService.this, ProjectionState.KIND_CARPLAY, true);
                return;
            }
            if (ProjectionState.ACTION_CARPLAY_USB_DETACHED.equals(action)
                    || ProjectionState.ACTION_CARPLAY_BT_DETACHED.equals(action)
                    || ProjectionState.ACTION_DIPO_CLOSE.equals(action)) {
                Log.i(TAG, "carplay disconnected via " + action);
                ProjectionState.recordConnectionEvent(PopupGuardService.this, ProjectionState.KIND_CARPLAY, false);
                applyCallState("Apple CarPlay", 0, "", "");
                return;
            }
            if (CustomKeyGuard.ACTION_MEDIAGATE_SHORTCUT.equals(action)) {
                CustomKeyGuard.handleMediaGateBroadcast(PopupGuardService.this, intent);
                return;
            }
            if (CustomKeyGuard.ACTION_SETUP_SHORTCUT.equals(action)) {
                CustomKeyGuard.handleSetupShortcutBroadcast(PopupGuardService.this, intent);
                return;
            }
            if (CustomKeyGuard.ACTION_HOME_BLOCK.equals(action)) {
                CustomKeyGuard.handleHomeBlockBroadcast(PopupGuardService.this, intent);
                return;
            }
            if (CARPLAY_CALL_STATUS.equals(action)) {
                int status = intent.getIntExtra("status", -1);
                Log.i(TAG, "carplay callstatus=" + status);
                onCarplayCallStatus(status);
                return;
            }
            if (BT_CALL_STATE_CHANGED.equals(action)) {
                int setup = intent.getIntExtra("android.bluetooth.profile.extra.STATE", -1);
                boolean activeHold = intent.getBooleanExtra("ACTIVEHOLD", false);
                String num = StockMedia.text(intent.getStringExtra("number"));
                int[] info = queryHfpCallStateInfo();
                int numActive = info != null ? info[0] : -1;
                int numHeld = info != null ? info[2] : -1;
                handleHfpCallSetup(setup, numActive, numHeld, num, activeHold);
                return;
            }
            if (BT_MOBIS_CALL_STATUS.equals(action)) {
                int st = intent.getIntExtra("STATUS", -1);
                if (st == 0) {
                    applyCallState("블루투스", 0, "", "");
                } else if (st == 1) {
                    applyCallState("블루투스", 6, "", "");
                } else if (st == 2) {
                    int code = queryMobisCallCode();
                    if (code <= 0) {
                        boolean secondIncoming = intent.getBooleanExtra("com.android.bluetooth.second_incomming", false);
                        int hold = intent.getIntExtra("HOLD", 0);
                        if (secondIncoming) code = 9;
                        else if (hold == 1) code = 5;
                        else if (btLastSetupState == 2 || btLastSetupState == 3) code = 1;
                        else code = 2;
                    }
                    applyCallState("블루투스", code, "", "");
                }
                return;
            }
            if (BluetoothAdapter.ACTION_STATE_CHANGED.equals(action)) {
                int btState = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1);
                if (btState == BluetoothAdapter.STATE_OFF) {
                    applyCallState("블루투스", 0, "", "");
                    mainHandler.removeCallbacks(rebindOemHeadsetTask);
                    oemHeadsetRetry = 0;
                    if (oemHeadset != null) {
                        closeOemHeadset(oemHeadset);
                        oemHeadset = null;
                        oemHeadsetRef = null;
                    }
                } else if (btState == BluetoothAdapter.STATE_ON && oemHeadset == null) {
                    scheduleOemHeadsetRebind(true);
                }
                return;
            }
            if (BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED.equals(action)
                    || BT_OEM_CONNECTION.equals(action)) {
                int st = intent.getIntExtra(BluetoothProfile.EXTRA_STATE, -1);
                if (st == BluetoothProfile.STATE_DISCONNECTED) {
                    applyCallState("블루투스", 0, "", "");
                } else if (st == BluetoothProfile.STATE_CONNECTED && oemHeadset == null) {
                    scheduleOemHeadsetRebind(true);
                }
                return;
            }
            if ("com.hkmc.phone.widgetupdate".equals(action)
                    || "com.hkmc.carplay.call.widgetupdate".equals(action)
                    || "com.hkmc.bluelink.call.widgetupdate".equals(action)) {
                Bundle e = intent.getExtras();
                String src = "com.hkmc.phone.widgetupdate".equals(action) ? "블루투스"
                    : "com.hkmc.carplay.call.widgetupdate".equals(action) ? "Apple CarPlay"
                    : ("hyundai".equals(HeadUnitInfo.vehicleBrand(PopupGuardService.this)) ? "마이현대" : "Kia Connect");
                boolean inv = e != null && Boolean.TRUE.equals(e.get("invisible"));
                int codeVal = e == null ? 0 : normalizeWidgetCallCode(e.get("phone_call_state"), e.get("call_state"), inv);
                String name = StockMedia.text(e == null ? null : e.get("phone_call_name"));
                String num = StockMedia.text(e == null ? null : e.get("phone_call_number"));
                applyCallState(src, codeVal, name, num);
                return;
            }
            if (BT_POSITION.equals(action)) {
                long pos = number(intent, "POSITION"), len = number(intent, "LENGTH");
                boolean changed = pos < 0 || (lastLen > 0 && len > 0 && len != lastLen)
                    || (lastPos > 5000 && pos >= 0 && pos + 3000 < lastPos);
                if (changed && lastPos != Long.MIN_VALUE && !isCallActive(PopupGuardService.this)) {
                    MediaKeys.cancelStockPopup(PopupGuardService.this, "bt");
                    Log.i(TAG, "track position reset: stock popup cancel window");
                }
                if (pos >= 0) lastPos = pos;
                if (len > 0) lastLen = len;
                return;
            }
            if (StockMedia.MODE_CHANGED.equals(action)) {
                Bundle extras = intent.getExtras();
                Object raw = extras == null ? null : extras.get(StockMedia.MODE_TYPE);
                if (raw instanceof Number && !isCallActive(PopupGuardService.this)) {
                    String[] src = StockMedia.modeSource(((Number) raw).intValue());
                    if (src != null) {
                        MediaKeys.cancelStockPopup(PopupGuardService.this, src[0]);
                        Log.i(TAG, "mode changed to " + src[0] + ": stock popup cancel window");
                    }
                }
            }
            // 1.0.157(이슈 #21 로그): 예전엔 라디오 위젯 방송이 올 때마다 취소 창을 열었다. 그런데 순정 라디오는 취소(홈 0쪽)를 받아
            // 팝업을 닫을 때마다 같은 방송을 다시 보내, 취소 → 방송 → 취소가 끝없이 돌았다(초당 25번, 차 기록 초당 1000~2700줄).
            // 주파수·방송국이 실제로 바뀐 때는 아래 changed 에서, 같은 방송에서 팝업만 뜬 때는 OSD 리스너에서 닫는다.
            // 1.0.11: USB 다이얼 탐색(시간 흐림 + 다른 곡 이름)은 재생 곡이 그대로라 '들은 곡'(가사 미리 받기 기록)으로 치지 않는다
            final boolean tuneBrowse = StockMedia.usbTuneCandidate(action, intent.getExtras(), media) != null;
            StockMedia.noteUsbWidgetForDiag(action, intent.getExtras(), tuneBrowse);   // 1.0.12: 다이얼 탐색 판정 근거(진단 로그)
            StockMedia next = media.update(action, intent.getExtras());
            if (next == media) return;
            boolean radioSrc = "fm".equals(next.source) || "am".equals(next.source) || "radio".equals(next.source);
            boolean projSrc = StockMedia.isProjection(next.source);
            // 순정 멜론·지니·Android Auto·CarPlay도 곡이 바뀌면 오른쪽 곡 팝업을 띄운다
            // (2026-12-01 멜론·지니, 1.0.160 Android Auto·CarPlay 추가).
            boolean mediaSrc = "bt".equals(next.source) || radioSrc || "usb".equals(next.source) || "nature".equals(next.source)
                || "melon".equals(next.source) || "genie".equals(next.source) || projSrc;
            boolean trackChanged = mediaSrc && !next.title.isEmpty()
                    && (media.title.isEmpty() || (media.placeholderTitle && !next.placeholderTitle)
                        || !next.source.equals(media.source)
                        || !next.title.equals(media.title)
                        || ((radioSrc || projSrc) && !next.artist.equals(media.artist)));
            if (trackChanged && !isCallActive(PopupGuardService.this)) {
                MediaKeys.cancelStockPopup(PopupGuardService.this, next.source);
                Log.i(TAG, next.source + " changed: stock popup cancel sent");
                showTrackTopBannerIfEnabled(next);
            } else if (StockMedia.isProjectionTrackReset(media, next)) {
                // 1.0.179 (이슈 #11 CN7 CarPlay 핸들 키 넘김): 위치/길이가 초기화됐는데 제목이 그대로면 위젯 정보 재요청
                long nowReq = SystemClock.elapsedRealtime();
                if (nowReq - lastProjReqAt > 2000L) {
                    lastProjReqAt = nowReq;
                    try { sendBroadcast(new Intent(StockMedia.REQUEST)); } catch (RuntimeException ignored) { }
                    Log.i(TAG, "projection track reset detected: requested widget update");
                }
            }
            media = next;
            if (!tuneBrowse) {
                latest = next;
                latestAt = android.os.SystemClock.elapsedRealtime();
                captureEarlyBtCover(next);
            }
            SplitMediaBridge.updateMedia(media);
            Trace.media(tuneBrowse ? "순정 곡(탐색 중)" : "순정 곡", media);
            if (!tuneBrowse && !media.title.isEmpty() && !media.placeholderTitle) {
                LyricsPrefetch.get(PopupGuardService.this).notePlayed(
                    media.title, media.artist, media.duration, media.source);
            }
        }
    };

    private int earlyBtArtHash;
    private String earlyBtArtTrack = "";

    /**
     * 1.0.178 (3-AI 합동): 순정 BTAudio 는 곡당 1회만 artwork_raw_image 를 방송하고 /mnt/bt_cover_art 파일은
     * 약 5초 뒤 삭제한다. 홈이 아직 뜨기 전(부팅 지연 22초 등)이라도 상시 실행 중인 PopupGuardService 가
     * 진짜 BT 방송 표지를 받자마자 CoverStore(메모리+디스크)에 즉시 보관해 홈/하단바/분할 화면이 바로 복원하게 한다.
     */
    private void captureEarlyBtCover(StockMedia snap) {
        if (snap == null || !"bt".equals(snap.source) || snap.title.isEmpty() || snap.placeholderTitle) return;
        if (snap.artworkBytes == null || snap.artworkHash == 0) return;
        final String trackKey = snap.title + "\n" + snap.artist;
        if (snap.artworkHash == earlyBtArtHash && trackKey.equals(earlyBtArtTrack)) return;
        earlyBtArtHash = snap.artworkHash;
        earlyBtArtTrack = trackKey;
        final String title = snap.title;
        final String artist = snap.artist;
        final int hash = snap.artworkHash;
        final byte[] raw = snap.artworkBytes;
        BroadcastCoverArt.encodeRawAsync(raw, hash, new BroadcastCoverArt.Callback() {
            @Override public void done(final String image) {
                if (image == null || image.isEmpty()) return;
                mainHandler.post(new Runnable() {
                    @Override public void run() {
                        if (destroyed) return;
                        CoverStore.get(PopupGuardService.this).put("bt", title, artist, image, hash, true, null);
                        Log.i("K8HomeCover", "guard captured early bt cover hash=" + hash + " title=" + title);
                    }
                });
            }
        });
    }

    private void registerSplitOsdListener() {
        try {
            Object mgr = MediaKeys.splitScreenManager(this);
            if (mgr == null) return;
            Class<?> listenerType = Class.forName("com.hkmc.split.manager.SplitScreenManager$SplitOsdListener");
            Object proxy = Proxy.newProxyInstance(listenerType.getClassLoader(), new Class<?>[] { listenerType },
                new InvocationHandler() {
                    @Override public Object invoke(Object p, Method method, Object[] args) {
                        String name = method.getName();
                        if ("onOsdShow".equals(name)) {
                            // 1.0.82: onOsdShow 는 전화·공조·미디어 구분 없이 모든 OSD 에서 온다.
                            // 여기서 멜론·지니용 cancelStockPopup 을 무조건 쏘면 전화 사이드 팝업이 뜰 때도
                            // SplitScreen 에 PAGE_CHANGED(page=0)가 2.5초간 날아가므로,
                            // 비동기 워커에서 실시간 통화 여부와 실제 미디어 OSD 표시(isSSOsdShowing)를 확인한 뒤에만 닫는다.
                            String src = media.source.isEmpty() ? StockMedia.modeOwner() : media.source;
                            MediaKeys.cancelMediaOsdAsync(PopupGuardService.this, src);
                        } else if ("onOsdChanged".equals(name) && args != null && args.length >= 2
                                && args[0] instanceof Number && args[1] instanceof Number) {
                            int a = ((Number) args[0]).intValue();
                            int b = ((Number) args[1]).intValue();
                            Log.i(TAG, "onOsdChanged(" + a + ", " + b + ")");
                            if (isMediaOsdType(a) || isMediaOsdType(b)) {
                                // 뜬 OSD 종류로 필요한 취소만(라디오 6·자연의 소리 10·그 밖은 지금 음원)
                                String current = media.source.isEmpty() ? StockMedia.modeOwner() : media.source;
                                String osdSource = a == MediaKeys.OSD_TYPE_RADIO || b == MediaKeys.OSD_TYPE_RADIO ? "radio"
                                    : a == MediaKeys.OSD_TYPE_NATURESOUND || b == MediaKeys.OSD_TYPE_NATURESOUND ? "nature"
                                    : current;
                                MediaKeys.cancelMediaOsdAsync(PopupGuardService.this, osdSource);
                                if (!isCallActiveLive(PopupGuardService.this)) {
                                    MediaKeys.cancelStockPopup(PopupGuardService.this, osdSource);
                                }
                            }
                        } else if ("toString".equals(name)) {
                            return "K8HomeSplitOsdListener";
                        } else if ("hashCode".equals(name)) {
                            return System.identityHashCode(p);
                        } else if ("equals".equals(name)) {
                            return p == (args != null && args.length > 0 ? args[0] : null);
                        }
                        return null;
                    }
                });
            mgr.getClass().getMethod("addSplitOSDListener", listenerType).invoke(mgr, proxy);
            splitOsdListener = proxy;
            Log.i(TAG, "SplitOsdListener registered");
        } catch (Exception | LinkageError failure) {
            Log.w(TAG, "registerSplitOsdListener failed: " + failure);
        }
    }

    private void unregisterSplitOsdListener() {
        if (splitOsdListener == null) return;
        try {
            Object mgr = MediaKeys.splitScreenManager(this);
            if (mgr != null) {
                Class<?> listenerType = Class.forName("com.hkmc.split.manager.SplitScreenManager$SplitOsdListener");
                mgr.getClass().getMethod("removeSplitOSDListener", listenerType).invoke(mgr, splitOsdListener);
            }
        } catch (Exception | LinkageError ignored) {
        } finally {
            splitOsdListener = null;
        }
    }

    private static long number(Intent intent, String key) {
        Object v = intent.getExtras() == null ? null : intent.getExtras().get(key);
        return v instanceof Number ? ((Number) v).longValue() : Long.MIN_VALUE;
    }

    /** Starts the guard; safe to call often. */
    static void start(Context context) {
        try {
            context.startService(new Intent(context, PopupGuardService.class));
        } catch (RuntimeException failure) {
            Log.w(TAG, "could not start popup guard", failure);
        }
    }

    @Override public void onCreate() {
        super.onCreate();
        destroyed = false;
        phoneBook = new StockPhoneBook(this);
        StockMedia.syncModeOwnerFromMode(StockRadio.currentMode(this));
        IntentFilter filter = new IntentFilter();
        StockMedia.addActions(filter);
        filter.addAction(BT_POSITION);
        filter.addAction(BT_CALL_STATE_CHANGED);
        filter.addAction(BT_MOBIS_CALL_STATUS);
        filter.addAction(BT_OEM_CONNECTION);
        filter.addAction(BluetoothAdapter.ACTION_STATE_CHANGED);
        filter.addAction(BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED);
        filter.addAction(CustomKeyGuard.ACTION_MEDIAGATE_SHORTCUT);
        filter.addAction(CustomKeyGuard.ACTION_SETUP_SHORTCUT);
        filter.addAction(CustomKeyGuard.ACTION_HOME_BLOCK);
        filter.addAction("com.hkmc.phone.widgetupdate");
        filter.addAction("com.hkmc.carplay.call.widgetupdate");
        filter.addAction("com.hkmc.bluelink.call.widgetupdate");
        filter.addAction(CARPLAY_CALL_STATUS);
        filter.addAction(PROJECTION_STATUS);
        filter.addAction(ProjectionState.ACTION_CARPLAY_USB_ATTACHED);
        filter.addAction(ProjectionState.ACTION_CARPLAY_USB_DETACHED);
        filter.addAction(ProjectionState.ACTION_CARPLAY_BT_ATTACHED);
        filter.addAction(ProjectionState.ACTION_CARPLAY_BT_DETACHED);
        filter.addAction(ProjectionState.ACTION_DIPO_START);
        filter.addAction(ProjectionState.ACTION_DIPO_CLOSE);
        filter.addAction(Intent.ACTION_SCREEN_OFF);
        filter.addAction(StockNavigation.REARVIEW_ON);
        filter.addAction(VOICE_STOCK_SCENE);
        for (String a : VOICE_START_ACTIONS) filter.addAction(a);
        for (String a : VOICE_END_ACTIONS) filter.addAction(a);
        liveInstance = this;
        publishCall("service restart");   // 같은 프로세스에서 다시 켜졌으면 지난 통화 값을 비운다
        registerReceiver(receiver, filter);
        IntentFilter customFilter = new IntentFilter(CustomKeyGuard.ACTION_CUSTOM_SHORTCUT);
        customFilter.setPriority(IntentFilter.SYSTEM_HIGH_PRIORITY - 1);
        registerReceiver(customShortcutReceiver, customFilter);
        bindOemHeadset();
        MediaKeys.initRadioPopupGuard(this);
        MediaKeys.initStreamPopupGuard(this);
        MediaKeys.initUsbPopupGuard(this);
        registerSplitOsdListener();
        customKeyGuard = new CustomKeyGuard(this);
        customKeyGuard.start();
        // USB 가사(tools/lyrics_usb.cjs): 꽂힐 때 + 1분마다(차가 마운트 방송을 안 줄 때 대비)
        IntentFilter mount = new IntentFilter(android.content.Intent.ACTION_MEDIA_MOUNTED);
        mount.addDataScheme("file");
        registerReceiver(usbMountReceiver, mount);
        usbLyricsHandler.postDelayed(usbLyricsTick, 15000);
    }

    private final android.os.Handler usbLyricsHandler = new android.os.Handler();
    private final Runnable usbLyricsTick = new Runnable() {
        @Override public void run() {
            LyricsUsbImport.check(PopupGuardService.this);
            usbLyricsHandler.postDelayed(this, 60000);
        }
    };
    private final BroadcastReceiver usbMountReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            usbLyricsHandler.postDelayed(new Runnable() {
                @Override public void run() { LyricsUsbImport.check(PopupGuardService.this); }
            }, 3000);
        }
    };

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        return START_STICKY;
    }

    static void dismissVoiceOverlay() {
        final PopupGuardService svc = liveInstance;
        if (svc == null) return;
        svc.mainHandler.post(new Runnable() {
            @Override public void run() { svc.removeGuardVoiceOverlay(); }
        });
    }

    /** 1.0.174(#26/#27): NavBarService 가 꺼진 홈·미디어·설정 화면에서도 HMG VoiceSkin 미적용 시 ccNC 음성 팝업 표시. */
    private void showGuardVoiceOverlay(String scene, String text) {
        if (destroyed || NavBarService.isSessionAlive()) {
            removeGuardVoiceOverlay();
            return;
        }
        boolean allowed = ThemePrefs.voiceOverlay(this)
            && !CallPopupHost.hookSeen() && !CallPopupHost.splitModuleLive()
            && VoiceOverlayView.shouldShowForScene(scene)
            && !isCallActive(this) && !StockRadio.rearViewOn(this);
        if (!allowed) {
            removeGuardVoiceOverlay();
            return;
        }
        mainHandler.removeCallbacks(voiceOverlayTimeout);
        mainHandler.postDelayed(voiceOverlayTimeout, 20000L);
        boolean night = StockRoute.peekNight(this) == 1;
        if (voiceOverlay == null) {
            try {
                if (voiceWindows == null) {
                    voiceWindows = (android.view.WindowManager) getSystemService(WINDOW_SERVICE);
                }
                if (voiceWindows == null) return;
                android.graphics.Point size = new android.graphics.Point();
                voiceWindows.getDefaultDisplay().getRealSize(size);
                int dw = size.x > 0 ? size.x : 1920;
                float s = VoiceOverlayView.scaleForWidth(dw);
                VoiceOverlayView view = new VoiceOverlayView(this, dw, new android.view.View.OnClickListener() {
                    @Override public void onClick(android.view.View v) { removeGuardVoiceOverlay(); }
                });
                view.setNight(night);
                view.update(text, true);
                android.view.WindowManager.LayoutParams lp = new android.view.WindowManager.LayoutParams(
                    VoiceOverlayView.widthPx(dw), VoiceOverlayView.heightPx(dw),
                    android.view.WindowManager.LayoutParams.TYPE_SYSTEM_ERROR,
                    android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | android.view.WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | android.view.WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                    android.graphics.PixelFormat.TRANSLUCENT);
                lp.gravity = android.view.Gravity.TOP | android.view.Gravity.CENTER_HORIZONTAL;
                lp.y = Math.round(18f * s);
                lp.setTitle("K8HomeVoiceOverlay");
                voiceWindows.addView(view, lp);
                voiceOverlay = view;
                Log.i(TAG, "guard voice overlay attached (" + dw + "x" + size.y + ")");
            } catch (RuntimeException failure) {
                Log.w(TAG, "guard voice overlay attach failed", failure);
                voiceOverlay = null;
                return;
            }
        }
        voiceOverlay.setNight(night);
        voiceOverlay.update(text, true);
    }

    private void removeGuardVoiceOverlay() {
        mainHandler.removeCallbacks(voiceOverlayTimeout);
        VoiceOverlayView v = voiceOverlay;
        voiceOverlay = null;
        if (v == null || voiceWindows == null) return;
        try { voiceWindows.removeViewImmediate(v); } catch (RuntimeException ignored) { }
    }

    /** 1.0.179 (이슈 #30 개선 3): 순정 우측 미디어 팝업 차단 대신 ccNC 스타일 상단 배너로 표시(옵션 켜짐 시). */
    private void showTrackTopBannerIfEnabled(final StockMedia snap) {
        if (destroyed || snap == null || snap.title.isEmpty() || snap.placeholderTitle) return;
        if (!"top".equals(ThemePrefs.trackPopupMode(this))) {
            removeTrackBanner();
            return;
        }
        if (HomeActivity.isHomeResumed() || isCallActive(this) || StockRadio.rearViewOn(this) || voiceOverlay != null) return;
        mainHandler.removeCallbacks(trackBannerTimeout);
        mainHandler.postDelayed(trackBannerTimeout, 3500L);
        boolean night = StockRoute.peekNight(this) == 1;
        String cachedCover = CoverStore.get(this).find(snap.source, snap.title, snap.artist);
        if (trackBanner == null) {
            try {
                if (voiceWindows == null) {
                    voiceWindows = (android.view.WindowManager) getSystemService(WINDOW_SERVICE);
                }
                if (voiceWindows == null) return;
                android.graphics.Point size = new android.graphics.Point();
                voiceWindows.getDefaultDisplay().getRealSize(size);
                int dw = size.x > 0 ? size.x : 1920;
                float s = VoiceOverlayView.scaleForWidth(dw);
                TrackBannerView view = new TrackBannerView(this, dw);
                view.setNight(night);
                view.update(snap.source, snap.title, snap.artist, cachedCover);
                android.view.WindowManager.LayoutParams lp = new android.view.WindowManager.LayoutParams(
                    TrackBannerView.widthPx(dw), TrackBannerView.heightPx(dw),
                    // 1.0.194: TYPE_SYSTEM_OVERLAY(층 18)는 하단바·분할·공조 팝업(층 21) 밑에 깔렸다. 터치는 계속 통과한다.
                    android.view.WindowManager.LayoutParams.TYPE_SYSTEM_ERROR,
                    android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | android.view.WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | android.view.WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                    android.graphics.PixelFormat.TRANSLUCENT);
                lp.gravity = android.view.Gravity.TOP | android.view.Gravity.CENTER_HORIZONTAL;
                lp.y = Math.round(16f * s);
                lp.setTitle("K8HomeTrackBanner");
                voiceWindows.addView(view, lp);
                trackBanner = view;
            } catch (RuntimeException failure) {
                Log.w(TAG, "track top banner attach failed", failure);
                trackBanner = null;
                return;
            }
        }
        trackBanner.setNight(night);
        trackBanner.update(snap.source, snap.title, snap.artist, cachedCover);
    }

    /** 1.0.194: 같은 층에 다른 창이 새로 붙은 뒤, 떠 있는 곡 알림·음성 배너를 다시 맨 위로. 메인 스레드에서만 부른다. */
    static void bringBannersToFront() {
        PopupGuardService svc = liveInstance;
        if (svc == null || svc.voiceWindows == null) return;
        svc.reattach(svc.trackBanner);
        svc.reattach(svc.voiceOverlay);
    }

    private void reattach(android.view.View v) {
        if (v == null || !(v.getLayoutParams() instanceof android.view.WindowManager.LayoutParams)) return;
        android.view.WindowManager.LayoutParams lp = (android.view.WindowManager.LayoutParams) v.getLayoutParams();
        try {
            voiceWindows.removeViewImmediate(v);
            voiceWindows.addView(v, lp);
        } catch (RuntimeException failure) {
            Log.w(TAG, "banner re-raise failed", failure);
        }
    }

    /** 1.0.194: 후방카메라·화면 꺼짐·통화가 시작되면 배너를 바로 치운다(이제 카메라 화면보다 아래라고 장담할 수 없다). */
    static void dismissBanners() {
        PopupGuardService svc = liveInstance;
        if (svc == null) return;
        svc.removeTrackBanner();
        svc.removeGuardVoiceOverlay();
    }

    private void removeTrackBanner() {
        mainHandler.removeCallbacks(trackBannerTimeout);
        TrackBannerView v = trackBanner;
        trackBanner = null;
        if (v == null || voiceWindows == null) return;
        try { voiceWindows.removeViewImmediate(v); } catch (RuntimeException ignored) { }
    }

    @Override public void onDestroy() {
        destroyed = true;
        if (liveInstance == this) liveInstance = null;
        removeGuardVoiceOverlay();
        removeTrackBanner();
        closeOemHeadset(oemHeadset);
        oemHeadset = null;
        oemHeadsetRef = null;
        if (customKeyGuard != null) {
            customKeyGuard.stop();
            customKeyGuard = null;
        }
        unregisterSplitOsdListener();
        mainHandler.removeCallbacksAndMessages(null);
        usbLyricsHandler.removeCallbacksAndMessages(null);
        try { unregisterReceiver(usbMountReceiver); } catch (RuntimeException ignored) { }
        try { unregisterReceiver(customShortcutReceiver); } catch (RuntimeException ignored) { }
        try { unregisterReceiver(receiver); } catch (RuntimeException ignored) { }
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) {
        return null;
    }
}
