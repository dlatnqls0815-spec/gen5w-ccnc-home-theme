package io.github.k8home;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.util.Log;
import android.view.KeyEvent;
import android.widget.Toast;

import java.lang.reflect.Method;
import java.util.ArrayDeque;

/** Sends only the media commands used by the stock widgets. */
final class StockTransport {
    private static final String TAG = "K8Transport";
    private static final String ACTION = "android.intent.action.REMOTE_";
    private static final String API = "com.hkmc.remote.media.IRemote";
    private static final String NATURE_DIRECT_ACTION = "android.intent.action.NATURE_SOUND_REMOTE_SERVICE";
    private static final String NATURE_DIRECT_COMPONENT = "com.hkmc.av.app.naturesound/.service.NatureSoundService";
    private static final String NATURE_DIRECT_DESCRIPTOR =
        "com.hkmc.av.app.naturesound.remoteservice.aidl.INatureSoundServiceListener";
    // HKMC_NatureSound.odex 분석: INatureSoundServiceListener.u(int index) -> FilePlayerManager.playByIndex(index)
    private static final int NATURE_TX_PLAY_BY_INDEX = 19;
    static final String USB_DIRECT_ACTION = "android.intent.action.USBMUSIC_REMOTE_SERVICE";
    static final String USB_DIRECT_COMPONENT = "com.daudio.av.app.usbmusic/.service.MusicService";
    static final String USB_DIRECT_DESCRIPTOR =
        "com.daudio.av.app.usbmusic.remoteservice.aidl.IMusicServiceListener";
    // HKMC_USBMusic.odex 분석: IMusicServiceListener.a(playListType, listKey, itemKey, isUpdateMainListInfo)
    // -> MusicService.updatePlayListAndPlayByKey(PlayListType.valueOf(playListType), listKey, itemKey, false)
    private static final int USB_TX_PLAY_BY_KEY = 46;
    private static final long CONNECT_TIMEOUT_MS = 1500;

    private final Context context;
    private final MediaWork commands = new MediaWork();
    // close()(세션 끝·음원 바뀜) 때 바로 올린다: 그 전에 밀려 있던 명령은 실행 직전에 버린다(검수 test97)
    private final java.util.concurrent.atomic.AtomicInteger generation = new java.util.concurrent.atomic.AtomicInteger();
    private final Handler ui = new Handler(Looper.getMainLooper());

    private static boolean isSwitchableMusicSource(String source) {
        return "bt".equals(source) || "usb".equals(source) || "melon".equals(source)
            || "genie".equals(source) || "nature".equals(source) || "fm".equals(source)
            || "am".equals(source) || "carplay".equals(source) || "aa".equals(source);
    }

    void play(final String source, final int key) {
        final int gen = generation.get();
        StockMedia.notePlayPress(source, key);   // 멜론·지니: 누른 직후 예상 재생 상태(순정이 playstate 를 늦게·드물게 보냄)
        commands.submit("key:" + key, new Runnable() {
            @Override public void run() {
                if (gen != generation.get()) return;
                if (isSwitchableMusicSource(source)) {
                    int sw = StockRadio.ensureSourceActiveSync(context, source);
                    if (gen != generation.get()) return;
                    if (sw == StockRadio.MODE_SWITCHED) {
                        // DMB 등에서 방금 음악 모드로 전환되면 순정 서비스가 자동 재생을 시작한다.
                        // PLAY_PAUSE 토글은 막 시작된 곡을 일시정지시킬 수 있으므로 건너뛰고, 다음/이전 키는 안정화 뒤 보낸다.
                        if (key == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE || key == KeyEvent.KEYCODE_MEDIA_PLAY) {
                            MediaKeys.cancelStockPopup(context, source);
                            StockRadio.requestMediaRefresh(context);
                            return;
                        }
                        try { Thread.sleep(120); } catch (InterruptedException ignored) { }
                        if (gen != generation.get()) return;
                    } else if (sw == StockRadio.MODE_SWITCH_FAILED
                            && StockRadio.isVideoMode(StockRadio.currentMode(context))) {
                        Log.w(TAG, "skip media key " + key + ": still in video/DMB mode for " + source);
                        return;
                    }
                }
                if (send(source, key)) {
                    MediaKeys.cancelStockPopup(context, source);
                    if ("nature".equals(source)) StockRadio.requestMediaRefresh(context);
                } else if (!MediaKeys.dispatch(context, key, source)) {
                    reportUnavailable();
                }
            }
        });
    }

    void playNature(final int index) {
        final int gen = generation.get();
        commands.submit("nature-track", new Runnable() {
            @Override public void run() {
                if (gen != generation.get()) return;
                int sw = StockRadio.ensureSourceActiveSync(context, "nature");
                if (gen != generation.get()) return;
                if (sw == StockRadio.MODE_SWITCHED) {
                    try { Thread.sleep(120); } catch (InterruptedException ignored) { }
                    if (gen != generation.get()) return;
                }
                if (selectNature(index)) {
                    MediaKeys.cancelStockPopup(context, "nature");
                    StockRadio.requestMediaRefresh(context);
                }
            }
        });
    }

    /** USB 음악 특정 곡을 순정 USBMUSIC_REMOTE_SERVICE 로 즉시 재생한다(1곡씩 넘기지 않음). */
    void playUsbTrack(final String playListType, final String listKey, final String itemKey) {
        playUsbTrack(playListType, listKey, itemKey, false);
    }

    void playUsbTrack(final String playListType, final String listKey, final String itemKey,
            final boolean updateMainListInfo) {
        if (playListType == null || listKey == null || itemKey == null
                || playListType.isEmpty() || listKey.isEmpty() || itemKey.isEmpty()) return;
        final int gen = generation.get();
        commands.submit("usb-track", new Runnable() {
            @Override public void run() {
                if (gen != generation.get()) return;
                int sw = StockRadio.ensureSourceActiveSync(context, "usb");
                if (gen != generation.get()) return;
                if (sw == StockRadio.MODE_SWITCHED) {
                    try { Thread.sleep(120); } catch (InterruptedException ignored) { }
                    if (gen != generation.get()) return;
                }
                // 팝업은 재생 요청 중에 뜬다 → 요청 전에 취소 창을 먼저 연다(test152: 곡 고른 뒤 팝업이 잠깐 남음).
                MediaKeys.cancelStockPopup(context, "usb");
                if (selectUsb(playListType, listKey, itemKey, updateMainListInfo)) {
                    MediaKeys.cancelStockPopup(context, "usb");
                    StockRadio.requestMediaRefresh(context);
                }
            }
        });
    }
    private final Handler handler = MediaWork.HANDLER;
    private final ArrayDeque<Integer> pending = new ArrayDeque<>();
    private Remote remote;
    private NatureDirect natureDirect;
    private int pendingNatureIndex = -1;
    private UsbDirect usbDirect;
    private String pendingUsbType;
    private String pendingUsbListKey;
    private String pendingUsbItemKey;
    private boolean pendingUsbUpdateMain;

    StockTransport(Context context) {
        this.context = context.getApplicationContext();
    }

    /** 자연의 소리 특정 트랙(0~9)을 하나씩 넘기지 않고 순정 원격 서비스로 즉시 재생한다. */
    private boolean selectNature(int index) {
        if (index < 0 || index > 20) return false;
        pendingNatureIndex = index;
        if (natureDirect != null) {
            if (natureDirect.binder != null) return natureDirect.flush();
            return true;
        }
        try {
            NatureDirect conn = new NatureDirect();
            Intent intent = new Intent(NATURE_DIRECT_ACTION)
                .setComponent(ComponentName.unflattenFromString(NATURE_DIRECT_COMPONENT));
            if (!context.bindService(intent, conn, Context.BIND_AUTO_CREATE)) {
                // 1.0.142: bindService 가 false 여도 연결 객체가 등록돼 남으므로(Android 문서) 실패해도 해제한다(매번 새 연결이라 쌓였음).
                try { context.unbindService(conn); } catch (RuntimeException ignored) { }
                pendingNatureIndex = -1;
                return false;
            }
            natureDirect = conn;
            handler.postDelayed(conn.timeout, CONNECT_TIMEOUT_MS);
            return true;
        } catch (RuntimeException failure) {
            Log.w(TAG, "selectNature bind failed", failure);
            pendingNatureIndex = -1;
            return false;
        }
    }

    private void closeNatureDirect() {
        pendingNatureIndex = -1;
        if (natureDirect == null) return;
        NatureDirect conn = natureDirect;
        natureDirect = null;
        handler.removeCallbacks(conn.timeout);
        try {
            context.unbindService(conn);
        } catch (IllegalArgumentException ignored) { }
    }

    /** USB 음악 재생 목록의 특정 곡을 순정 원격 서비스(tx=46 updatePlayListAndPlayByKey)로 즉시 재생한다. */
    private boolean selectUsb(String playListType, String listKey, String itemKey, boolean updateMain) {
        pendingUsbType = playListType;
        pendingUsbListKey = listKey;
        pendingUsbItemKey = itemKey;
        pendingUsbUpdateMain = updateMain;
        if (usbDirect != null) {
            if (usbDirect.binder != null) return usbDirect.flush();
            return true;
        }
        try {
            UsbDirect conn = new UsbDirect();
            Intent intent = new Intent(USB_DIRECT_ACTION)
                .setComponent(ComponentName.unflattenFromString(USB_DIRECT_COMPONENT));
            if (!context.bindService(intent, conn, Context.BIND_AUTO_CREATE)) {
                try { context.unbindService(conn); } catch (RuntimeException ignored) { }   // 1.0.142: 실패해도 등록 해제
                clearPendingUsb();
                return false;
            }
            usbDirect = conn;
            handler.postDelayed(conn.timeout, CONNECT_TIMEOUT_MS);
            return true;
        } catch (RuntimeException failure) {
            Log.w(TAG, "selectUsb bind failed", failure);
            clearPendingUsb();
            return false;
        }
    }

    private void clearPendingUsb() {
        pendingUsbType = null;
        pendingUsbListKey = null;
        pendingUsbItemKey = null;
        pendingUsbUpdateMain = false;
    }

    private void closeUsbDirect() {
        clearPendingUsb();
        if (usbDirect == null) return;
        UsbDirect conn = usbDirect;
        usbDirect = null;
        handler.removeCallbacks(conn.timeout);
        try {
            context.unbindService(conn);
        } catch (IllegalArgumentException ignored) { }
    }

    private boolean send(String source, int key) {
        boolean radio = "am".equals(source) || "fm".equals(source) || "radio".equals(source);
        String mode;
        String action;
        String component;
        int code;
        if (radio) {
            if (key == KeyEvent.KEYCODE_MEDIA_NEXT) code = 5;
            else if (key == KeyEvent.KEYCODE_MEDIA_PREVIOUS) code = 6;
            else return false;
            mode = "Radio";
            action = ACTION + "RADIO_SERVICE";
            component = "com.hkmc.av.app.radioge/.services.RadioAppService";
        } else if ("usb".equals(source) || "nature".equals(source)) {
            if (key == KeyEvent.KEYCODE_MEDIA_NEXT) code = 1;
            else if (key == KeyEvent.KEYCODE_MEDIA_PREVIOUS) code = 2;
            else if (key == KeyEvent.KEYCODE_MEDIA_PLAY || key == KeyEvent.KEYCODE_MEDIA_PAUSE
                    || key == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) code = 3;
            else return false;
            boolean usb = "usb".equals(source);
            mode = usb ? "Music" : "NatureSound";
            action = ACTION + (usb ? "MUSIC_SERVICE" : "NATURE_SOUND_SERVICE");
            component = usb ? "com.daudio.av.app.usbmusic/.service.MusicService"
                : "com.hkmc.av.app.naturesound/.service.NatureSoundService";
        } else {
            return false;
        }

        if (remote != null && remote.mode.equals(mode)) {
            if (!pending.contains(code)) pending.addLast(code);
            remote.flush();
            return true;
        }
        closeOnWorker();
        try {
            Class<?> api = Class.forName(API + mode + "Service");
            Class<?> stub = Class.forName(api.getName() + "$Stub");
            Remote connection = new Remote(mode, stub.getMethod("asInterface", IBinder.class),
                api.getMethod("sendCommand", int.class, int.class));
            Intent intent = new Intent(action).setComponent(ComponentName.unflattenFromString(component));
            if (!context.bindService(intent, connection, Context.BIND_AUTO_CREATE)) {
                try { context.unbindService(connection); } catch (RuntimeException ignored) { }   // 1.0.142: 실패해도 등록 해제
                return false;
            }
            remote = connection;
            pending.addLast(code);
            handler.postDelayed(connection.timeout, CONNECT_TIMEOUT_MS);
            return true;
        } catch (Exception | LinkageError failure) {
            return false;
        }
    }

    void close() {
        generation.incrementAndGet();
        handler.post(new Runnable() {
            @Override public void run() { closeOnWorker(); }
        });
    }

    private void closeOnWorker() {
        closeNatureDirect();
        closeUsbDirect();
        pending.clear();
        if (remote == null) return;
        Remote connection = remote;
        remote = null;
        handler.removeCallbacks(connection.timeout);
        try {
            context.unbindService(connection);
        } catch (IllegalArgumentException ignored) { }
    }

    private final class NatureDirect implements ServiceConnection {
        IBinder binder;
        final Runnable timeout = new Runnable() {
            @Override public void run() {
                if (natureDirect == NatureDirect.this) {
                    Log.w(TAG, "selectNature bind timeout");
                    closeNatureDirect();
                }
            }
        };

        @Override public void onServiceConnected(ComponentName name, final IBinder service) {
            handler.post(new Runnable() {
                @Override public void run() { connected(service); }
            });
        }

        private void connected(IBinder service) {
            if (natureDirect != this) return;
            handler.removeCallbacks(timeout);
            binder = service;
            // 1.0.11: 연결 전에 고른 첫 곡은 여기서 실제로 재생된다 — USB 와 같이 그 뒤 팝업 닫기·화면 갱신
            // (전엔 연결 전 요청 시점에만 해서 제목이 이전 트랙에 머물거나 순정 팝업이 남았다)
            if (flush()) {
                MediaKeys.cancelStockPopup(context, "nature");
                StockRadio.requestMediaRefresh(context);
            }
        }

        @Override public void onServiceDisconnected(ComponentName name) {
            handler.post(new Runnable() {
                @Override public void run() {
                    if (natureDirect == NatureDirect.this) closeNatureDirect();
                }
            });
        }

        boolean flush() {
            if (binder == null || pendingNatureIndex < 0) return false;
            int idx = pendingNatureIndex;
            pendingNatureIndex = -1;
            Parcel data = Parcel.obtain();
            Parcel reply = Parcel.obtain();
            try {
                data.writeInterfaceToken(NATURE_DIRECT_DESCRIPTOR);
                data.writeInt(idx);
                boolean ok = binder.transact(NATURE_TX_PLAY_BY_INDEX, data, reply, 0);
                reply.readException();
                Log.i(TAG, "selectNature direct index=" + idx + " ok=" + ok);
                return ok;
            } catch (Exception failure) {
                Log.w(TAG, "selectNature transact failed", failure);
                closeNatureDirect();
                return false;
            } finally {
                data.recycle();
                reply.recycle();
            }
        }
    }

    private final class UsbDirect implements ServiceConnection {
        IBinder binder;
        final Runnable timeout = new Runnable() {
            @Override public void run() {
                if (usbDirect == UsbDirect.this) {
                    Log.w(TAG, "selectUsb bind timeout");
                    closeUsbDirect();
                }
            }
        };

        @Override public void onServiceConnected(ComponentName name, final IBinder service) {
            handler.post(new Runnable() {
                @Override public void run() { connected(service); }
            });
        }

        private void connected(IBinder service) {
            if (usbDirect != this) return;
            handler.removeCallbacks(timeout);
            binder = service;
            if (flush()) {
                MediaKeys.cancelStockPopup(context, "usb");
                StockRadio.requestMediaRefresh(context);
            }
        }

        @Override public void onServiceDisconnected(ComponentName name) {
            handler.post(new Runnable() {
                @Override public void run() {
                    if (usbDirect == UsbDirect.this) closeUsbDirect();
                }
            });
        }

        boolean flush() {
            if (binder == null || pendingUsbType == null || pendingUsbListKey == null
                    || pendingUsbItemKey == null) return false;
            String pt = pendingUsbType;
            String lk = pendingUsbListKey;
            String ik = pendingUsbItemKey;
            boolean upd = pendingUsbUpdateMain;
            clearPendingUsb();
            Parcel data = Parcel.obtain();
            Parcel reply = Parcel.obtain();
            try {
                data.writeInterfaceToken(USB_DIRECT_DESCRIPTOR);
                data.writeString(pt);
                data.writeString(lk);
                data.writeString(ik);
                data.writeInt(upd ? 1 : 0); // 재생 목록 탭 내부=false(기존 큐 유지), 카테고리 드릴다운=true(새 메인 목록 반영)
                boolean ok = binder.transact(USB_TX_PLAY_BY_KEY, data, reply, 0);
                reply.readException();
                Log.i(TAG, "selectUsb direct type=" + pt + " upd=" + upd + " ok=" + ok);
                return ok;
            } catch (Exception failure) {
                Log.w(TAG, "selectUsb transact failed", failure);
                closeUsbDirect();
                return false;
            } finally {
                data.recycle();
                reply.recycle();
            }
        }
    }

    private final class Remote implements ServiceConnection {
        final String mode;
        final Method asInterface, sendCommand;
        Object service;
        final Runnable timeout = new Runnable() {
            @Override public void run() {
                if (remote == Remote.this) unavailable();
            }
        };

        Remote(String mode, Method asInterface, Method sendCommand) {
            this.mode = mode;
            this.asInterface = asInterface;
            this.sendCommand = sendCommand;
        }

        @Override public void onServiceConnected(ComponentName name, final IBinder binder) {
            handler.post(new Runnable() {
                @Override public void run() { connected(binder); }
            });
        }

        private void connected(IBinder binder) {
            if (remote != this) return;
            handler.removeCallbacks(timeout);
            try {
                service = asInterface.invoke(null, binder);
                if (service == null) unavailable();
                else flush();
            } catch (Exception | LinkageError failure) {
                unavailable();
            }
        }

        @Override public void onServiceDisconnected(ComponentName name) {
            handler.post(new Runnable() {
                @Override public void run() {
                    if (remote == Remote.this) closeOnWorker();
                }
            });
        }

        void flush() {
            if (service == null) return;
            try {
                while (!pending.isEmpty()) sendCommand.invoke(service, pending.removeFirst(), 0);
            } catch (Exception | LinkageError failure) {
                unavailable();
            }
        }
    }

    private void unavailable() {
        closeOnWorker();
        reportUnavailable();
    }

    private void reportUnavailable() {
        ui.post(new Runnable() {
            @Override public void run() {
                Toast.makeText(context, UiText.t(context, "순정 미디어 제어를 사용할 수 없습니다."), Toast.LENGTH_SHORT).show();
            }
        });
    }
}
