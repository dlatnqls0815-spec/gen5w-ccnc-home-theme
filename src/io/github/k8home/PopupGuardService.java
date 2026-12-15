package io.github.k8home;

import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.IBinder;
import android.util.Log;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;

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
    private volatile StockMedia media = StockMedia.EMPTY;
    static volatile boolean callActive;
    static volatile int callStateCode;
    static volatile String callStateLabel = "", callCaller = "", callSource = "";
    static volatile long callStartedAt;
    static volatile int callSessionSeq;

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

    /** 통화·발신·수신 중이면 true (순정 전화 팝업/화면을 광역 팝업 차단이 건드리지 않게 보호). */
    static boolean isCallActive(Context context) {
        if (callActive) return true;
        if (context == null) return false;
        try {
            android.media.AudioManager am = (android.media.AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
            if (am != null) {
                int m = am.getMode();
                if (m == android.media.AudioManager.MODE_IN_CALL
                        || m == android.media.AudioManager.MODE_IN_COMMUNICATION
                        || m == android.media.AudioManager.MODE_RINGTONE) {
                    return true;
                }
            }
        } catch (RuntimeException ignored) { }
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

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            String action = intent.getAction();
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
                SharedPreferences prefs = getSharedPreferences("projection", MODE_PRIVATE);
                String last = pkg.isEmpty() ? prefs.getString("last", "") : pkg;
                if (last.isEmpty()) last = prefs.getString("package", "");   // test69 이하에서 연결된 채 업데이트한 경우
                // 연결이 끊겨도 Android Auto 타일은 마지막으로 연결했던 쪽(AA·CarPlay)을 보여 준다.
                SharedPreferences.Editor edit = prefs.edit().putString("package", pkg).putString("last", last);
                edit.apply();
                return;
            }
            if (CustomKeyGuard.ACTION_CUSTOM_SHORTCUT.equals(action)) {
                CustomKeyGuard.handleCustomShortcutBroadcast(PopupGuardService.this, intent);
                return;
            }
            if (CustomKeyGuard.ACTION_MEDIAGATE_SHORTCUT.equals(action)) {
                CustomKeyGuard.handleMediaGateBroadcast(PopupGuardService.this, intent);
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
                boolean active = false;
                int codeVal = 0;
                String label = "";
                if (!inv && e != null) {
                    Object code = e.get("phone_call_state");
                    if (code instanceof Number) {
                        int c = ((Number) code).intValue();
                        // StockPhone 기준: 0/3 = 종료·대기, 1/2/4/5/6/9 = 발신·통화·전환·보류·수신
                        active = c != 0 && c != 3;
                        if (active) {
                            codeVal = c;
                            label = callLabelFor(c);
                        }
                    } else {
                        String st = String.valueOf(e.get("call_state"));
                        active = !st.isEmpty() && !"null".equals(st) && !"0".equals(st)
                            && !"3".equals(st) && !"IDLE".equalsIgnoreCase(st);
                        if (active) {
                            codeVal = 2;
                            label = "통화 진행 중";
                        }
                    }
                }
                boolean was = callActive;
                if (active) {
                    boolean connected = codeVal != 1 && codeVal != 6 && codeVal != 9;
                    String who = StockMedia.text(e == null ? null : e.get("phone_call_name"));
                    if (who.isEmpty()) who = StockMedia.text(e == null ? null : e.get("phone_call_number"));
                    callStateCode = codeVal;
                    callStateLabel = label.isEmpty() ? "통화 진행 중" : label;
                    callCaller = who;
                    callSource = src;
                    if (!was) {
                        callSessionSeq++;
                        callStartedAt = connected ? android.os.SystemClock.elapsedRealtime() : 0L;
                    } else if (!connected) {
                        callStartedAt = 0L;
                    } else if (callStartedAt == 0L) {
                        callStartedAt = android.os.SystemClock.elapsedRealtime();
                    }
                    callActive = true;
                    if (!was) MediaKeys.stopPopupCancel();
                } else {
                    // 다른 출처(CarPlay/Kia Connect 등)의 대기·숨김 방송은 현재 진행 중인 통화를 끄지 않는다.
                    if (was && !callSource.isEmpty() && !callSource.equals(src)) return;
                    callStateCode = 0;
                    callStateLabel = "";
                    callCaller = "";
                    callSource = "";
                    callStartedAt = 0L;
                    callActive = false;
                }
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
            } else if (StockMedia.RADIO.equals(action) && !isCallActive(PopupGuardService.this)) {
                // 라디오 위젯 방송은 대역/주파수/방송국/프리셋 변경 직후 오므로 즉시 라디오 OSD 취소 창을 연다.
                MediaKeys.cancelStockPopup(PopupGuardService.this, "radio");
            }
            // 1.0.11: USB 다이얼 탐색(시간 흐림 + 다른 곡 이름)은 재생 곡이 그대로라 '들은 곡'(가사 미리 받기 기록)으로 치지 않는다
            final boolean tuneBrowse = StockMedia.usbTuneCandidate(action, intent.getExtras(), media) != null;
            StockMedia.noteUsbWidgetForDiag(action, intent.getExtras(), tuneBrowse);   // 1.0.12: 다이얼 탐색 판정 근거(진단 로그)
            StockMedia next = media.update(action, intent.getExtras());
            if (next == media) return;
            boolean radioSrc = "fm".equals(next.source) || "am".equals(next.source) || "radio".equals(next.source);
            // 순정 멜론·지니도 곡이 바뀌면 오른쪽 곡 팝업을 띄운다(사용자 요청 2026-12-01: 멜론·지니 팝업 차단)
            boolean mediaSrc = "bt".equals(next.source) || radioSrc || "usb".equals(next.source) || "nature".equals(next.source)
                || "melon".equals(next.source) || "genie".equals(next.source);
            if (mediaSrc && !next.title.isEmpty() && !isCallActive(PopupGuardService.this)
                    && (media.title.isEmpty() || !next.source.equals(media.source)
                        || !next.title.equals(media.title)
                        || (radioSrc && !next.artist.equals(media.artist)))) {
                MediaKeys.cancelStockPopup(PopupGuardService.this, next.source);
                Log.i(TAG, next.source + " changed: stock popup cancel sent");
            }
            media = next;
            if (!tuneBrowse && !media.title.isEmpty() && !media.placeholderTitle) {
                LyricsPrefetch.get(PopupGuardService.this).notePlayed(
                    media.title, media.artist, media.duration, media.source);
            }
        }
    };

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
                            // 어떤 OSD든 뜰 때 비동기 스레드에서 미디어 전용 OSD만 확인해 닫는다(통화 중엔 광역 방송 금지).
                            String src = media.source;
                            MediaKeys.cancelMediaOsdAsync(PopupGuardService.this, src);
                            if (StockMedia.isStreaming(src) && !isCallActive(PopupGuardService.this)) {
                                MediaKeys.cancelStockPopup(PopupGuardService.this, src);
                            }
                        } else if ("onOsdChanged".equals(name) && args != null && args.length >= 2
                                && args[0] instanceof Number && args[1] instanceof Number) {
                            int a = ((Number) args[0]).intValue();
                            int b = ((Number) args[1]).intValue();
                            Log.i(TAG, "onOsdChanged(" + a + ", " + b + ")");
                            if (isMediaOsdType(a) || isMediaOsdType(b)) {
                                // 뜬 OSD 종류로 필요한 취소만(라디오 6·자연의 소리 10·그 밖은 지금 음원)
                                String osdSource = a == MediaKeys.OSD_TYPE_RADIO || b == MediaKeys.OSD_TYPE_RADIO ? "radio"
                                    : a == MediaKeys.OSD_TYPE_NATURESOUND || b == MediaKeys.OSD_TYPE_NATURESOUND ? "nature"
                                    : media.source;
                                MediaKeys.cancelMediaOsdAsync(PopupGuardService.this, osdSource);
                                if (!isCallActive(PopupGuardService.this)) {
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
        StockMedia.syncModeOwnerFromMode(StockRadio.currentMode(this));
        IntentFilter filter = new IntentFilter();
        StockMedia.addActions(filter);
        filter.addAction(BT_POSITION);
        filter.addAction(CustomKeyGuard.ACTION_CUSTOM_SHORTCUT);
        filter.addAction(CustomKeyGuard.ACTION_MEDIAGATE_SHORTCUT);
        filter.addAction("com.hkmc.phone.widgetupdate");
        filter.addAction("com.hkmc.carplay.call.widgetupdate");
        filter.addAction("com.hkmc.bluelink.call.widgetupdate");
        filter.addAction(PROJECTION_STATUS);
        registerReceiver(receiver, filter);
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

    @Override public void onDestroy() {
        if (customKeyGuard != null) {
            customKeyGuard.stop();
            customKeyGuard = null;
        }
        unregisterSplitOsdListener();
        usbLyricsHandler.removeCallbacksAndMessages(null);
        try { unregisterReceiver(usbMountReceiver); } catch (RuntimeException ignored) { }
        unregisterReceiver(receiver);
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) {
        return null;
    }
}
