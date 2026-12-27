package kr.blackr.split.hook;

import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.Parcel;
import android.os.ResultReceiver;
import android.os.SystemClock;
import android.util.Log;
import hmgapi.hook.LoadedApp;
import hmgapi.hook.ModContext;
import java.util.EnumMap;

/**
 * K8 1.0.58: stock notices (CarPlay / Android Auto, smart ventilation, seat memory, Bluetooth,
 * built-in cam, voice guide, phone text) shown as the new-gen-theme-for-5w banner card instead.
 *
 * Upstream registers its StockNoticeHost with its own split app provider, which the K8 module does not
 * ship (the old split app is reused as is). Here the host is registered with the K8 home
 * (content://io.github.k8home.callhost notice_host_register) every second; the relays in the posting
 * apps ask the home for it (stock_notice_host). Everything else — relay, host, banner, CarPlay/AA
 * connected card — is the upstream code. When anything is missing the stock notice is posted as usual.
 */
final class K8NoticeBridge {
    private static final String TAG = "K8NoticeBridge";
    private static final Uri HOME = Uri.parse("content://io.github.k8home.callhost");
    private static final String RAIL_ACTION = "io.github.k8home.SIDE_CLIMATE_RAIL";
    private static final String PRIORITY_ACTION = "io.github.k8home.OVERLAY_PRIORITY";
    private static final String REARVIEW_ACTION = "com.hkmc.intent.action.SYSTEM_STATE_REARVIEW_ON";
    private static final String CAMERA_ACTION = "dev.blackr.ccnc.shortcuts.CAMERA_VISIBILITY";
    private static boolean installed;
    private static volatile StockNoticeHost host;
    private static volatile int rail;
    private static volatile long readyAt;
    /** 1.0.59: module on and no reverse camera (refreshed with the host registration). */
    private static volatile boolean airAllowed;
    /** 1.0.62: 홈 OverlayCoordinator / CallPopupHost 가 알려 주는 안전(후방·화면꺼짐)·통화 차단 상태. */
    private static volatile boolean safetyBlocked;
    private static volatile boolean callActive;
    /** 1.0.66: 홈 NavBarService 가 내비 위 통화 배너/분할 카드를 직접 담당 중인지. */
    private static volatile boolean naviCallUi;

    static boolean callActive() { return callActive; }
    static boolean naviCallUi() { return naviCallUi; }

    private K8NoticeBridge() {}

    /** Posting apps: hold back their notice while the host is alive (upstream StockNoticeRelay). */
    static void relay(ModContext mod, LoadedApp app) {
        try { StockNoticeRelay.install(mod, app); } catch (RuntimeException | LinkageError ignored) { }
    }

    /** com.mobis.splitscreen.right. Never throws. */
    static synchronized void split(final ModContext mod, final LoadedApp app) {
        if (installed || mod == null || app == null || app.context == null) return;
        installed = true;
        try {
            final Context context = app.context.getApplicationContext() != null ? app.context.getApplicationContext() : app.context;
            final Handler ui = new Handler(Looper.getMainLooper());
            HandlerThread thread = new HandlerThread("K8NoticeBridge");
            thread.start();
            final Handler worker = new Handler(thread.getLooper());
            EnumMap<StockNoticeKind, Integer> uids = new EnumMap<StockNoticeKind, Integer>(StockNoticeKind.class);
            for (StockNoticeKind kind : StockNoticeKind.values()) {
                if ("android".equals(kind.packageName)) {
                    uids.put(kind, android.os.Process.SYSTEM_UID);
                    continue;
                }
                try { uids.put(kind, context.getPackageManager().getApplicationInfo(kind.packageName, 0).uid); }
                catch (android.content.pm.PackageManager.NameNotFoundException missing) { }
            }
            watchRail(context);
            BluetoothConnectionNotice view = new BluetoothConnectionNotice(context, ui, new BluetoothNoticeWindow(context));
            final StockNoticeHost h = new StockNoticeHost(uids, ui, worker, new StockNoticeHost.Evidence() {
                @Override public BluetoothNoticeHost.State snapshot() { return evidence(mod, context); }
            }, view, new StockNoticeHost.Action() {
                @Override public void openCarPlay() { StockNoticeRelay.openCarPlay(context); }
            });
            try { h.setStore(context, context.getSharedPreferences("k8_split_notice", Context.MODE_PRIVATE)); }
            catch (RuntimeException ignored) { }
            host = h;
            final AirCleaningNotice air = new AirCleaningNotice();
            final ErgoSeatNotice ergo = new ErgoSeatNotice();
            final SeatPositionNotice seatPos = new SeatPositionNotice();
            watchPriority(context, ui, h, air, ergo, seatPos);
            installRightSideOsdHook(mod, app, ui, air, ergo, seatPos);
            installErgoHook(mod, app, ui, ergo);
            final ResultReceiver remote = remote(h);
            worker.post(new Runnable() {
                @Override public void run() {
                    try {
                        boolean on = mod.enabled();
                        Bundle b = new Bundle();
                        if (on) b.putParcelable("host", remote);
                        Bundle reply = context.getContentResolver().call(HOME, "notice_host_register", null, b);
                        if (reply != null) {
                            if (reply.containsKey("safety_blocked")) safetyBlocked = reply.getBoolean("safety_blocked", false);
                            if (reply.containsKey("call_active")) callActive = reply.getBoolean("call_active", false);
                            if (reply.containsKey("navi_call_ui")) naviCallUi = reply.getBoolean("navi_call_ui", false);
                            if (reply.containsKey("navi_night")) {
                                int hn = reply.getInt("navi_night", -1);
                                if (hn == 0 || hn == 1) BluetoothConnectionNotice.homeNaviNight = hn;
                            }
                        }
                        BluetoothConnectionNotice.overNavi = naviInFront(context);
                        BluetoothNoticeHost.State s = on ? evidence(mod, context) : null;
                        readyAt = s != null && s.permitted && s.layout != null && s.layout.valid() ? SystemClock.elapsedRealtime() : 0;
                        airAllowed = s != null && s.permitted;
                    } catch (RuntimeException | LinkageError ignored) { readyAt = 0; airAllowed = false; }
                    worker.postDelayed(this, 500L);
                }
            });
            ConnectedOsdHook.install(mod, app, ui, new ConnectedOsdHook.Target() {
                @Override public boolean wanted(int type) {
                    StockNoticeHost cur = host;
                    if ((type != ConnectedOsdHook.CARPLAY && type != ConnectedOsdHook.ANDROID_AUTO) || cur == null) return false;
                    long at = readyAt, now = SystemClock.elapsedRealtime();
                    return at > 0 && now >= at && now - at <= 1500;
                }
                @Override public void show(int type, String name, Runnable fallback) {
                    StockNoticeHost cur = host;
                    if (cur == null) { fallback.run(); return; }
                    cur.showLocal(type == ConnectedOsdHook.ANDROID_AUTO ? StockNoticeKind.ANDROID_AUTO_CONNECTED : StockNoticeKind.CARPLAY_CONNECTED,
                        StockNoticeKind.connectedText(name), false, fallback);
                }
                @Override public void cancel(int type) {
                    StockNoticeHost cur = host;
                    if ((type == ConnectedOsdHook.CARPLAY || type == ConnectedOsdHook.ANDROID_AUTO) && cur != null) cur.clearLocal();
                }
            });
            // 1.0.59: stock air-cleaning OSD + 1.0.80: Ergo-Motion Seat + 1.0.83: SeatPosition/Zero-Gravity OSD + reverse BT cover push.
            ui.post(new Runnable() {
                private int btPollTick;
                @Override public void run() {
                    try {
                        if (!airAllowed && BluetoothConnectionNotice.stacked() > 0) {
                            BluetoothConnectionNotice.validateAll(false, null);
                            h.clear();
                        }
                        int r = rail;
                        if (r != 76 && r != 94) r = 0;
                        android.view.View osdWin = airAllowed ? window("SS_OSD_Window", 2046) : null;
                        air.update(osdWin, r);
                        ergo.update(osdWin, r);
                        seatPos.update(osdWin, r);
                        if ((++btPollTick & 7) == 1) {
                            tryPushStockBtCover(context, app.classLoader, worker);
                        }
                    } catch (Exception | LinkageError failure) {
                        try { air.clear(); } catch (RuntimeException | LinkageError ignored) { }
                        try { ergo.clear(); } catch (RuntimeException | LinkageError ignored) { }
                        try { seatPos.clear(); } catch (RuntimeException | LinkageError ignored) { }
                    }
                    ui.postDelayed(this, 250L);
                }
            });
            Log.i(TAG, "stock notice host ready");
        } catch (Exception | LinkageError failure) {
            host = null;
            Log.w(TAG, "stock notice host unavailable: " + failure);
        }
    }

    /**
     * K8 1.0.83: Hook PUBLIC RightSideOsd.d(int,int,boolean), show(int,int), W(View) (plus handleShow fallback)
     * so stock air-cleaning OSD, Ergo-Motion Seat OSD, and Zero-Gravity / Seat Position OSD are ALL pre-hidden
     * synchronously BEFORE frame 1 renders (0ms peek), and unrelated stock OSDs immediately release any delayed hold.
     */
    private static void installRightSideOsdHook(final ModContext mod, final LoadedApp app, final Handler ui,
            final AirCleaningNotice air, final ErgoSeatNotice ergo, final SeatPositionNotice seatPos) {
        if (app == null || app.classLoader == null) return;
        try {
            ClassLoader loader = app.context != null && app.context.getClassLoader() != null
                ? app.context.getClassLoader() : app.classLoader;
            Class<?> cls = Class.forName("com.mobis.splitscreen.right.r.i", false, loader);
            java.lang.reflect.Field fNext = null, fCur = null;
            try { fNext = cls.getDeclaredField("mNextView"); fNext.setAccessible(true); } catch (NoSuchFieldException ignored) { }
            try { fCur = cls.getDeclaredField("mView"); fCur.setAccessible(true); } catch (NoSuchFieldException ignored) { }
            final java.lang.reflect.Field nextField = fNext;
            final java.lang.reflect.Field curField = fCur;
            hmgapi.hook.MethodHook osdHook = new hmgapi.hook.MethodHook() {
                private int classify(android.view.View candidate) {
                    if (candidate == null || candidate.getResources() == null) return 0;
                    int airId = candidate.getResources().getIdentifier("ui_climate_aircleaning_osd_system_ly", "id", "com.mobis.splitscreen.right");
                    if (airId != 0 && (candidate.getId() == airId || candidate.findViewById(airId) != null)) return 1;
                    int ergoId = candidate.getResources().getIdentifier("ergoseat_osd", "id", "com.mobis.splitscreen.right");
                    if (ergoId != 0 && (candidate.getId() == ergoId || candidate.findViewById(ergoId) != null)) return 2;
                    int ergoNaviId = candidate.getResources().getIdentifier("ergoseat_osd_navi", "id", "com.mobis.splitscreen.right");
                    if (ergoNaviId != 0 && (candidate.getId() == ergoNaviId || candidate.findViewById(ergoNaviId) != null)) return 2;
                    int spId = candidate.getResources().getIdentifier("seatposition_osd", "id", "com.mobis.splitscreen.right");
                    if (spId != 0 && (candidate.getId() == spId || candidate.findViewById(spId) != null)) return 3;
                    int spNaviId = candidate.getResources().getIdentifier("seatpositionosd_navi", "id", "com.mobis.splitscreen.right");
                    if (spNaviId != 0 && (candidate.getId() == spNaviId || candidate.findViewById(spNaviId) != null)) return 3;
                    return 0;
                }
                private android.view.View resolveCandidate(Param p) {
                    if (p.args != null && p.args.length > 0 && p.args[0] instanceof android.view.View) {
                        return (android.view.View) p.args[0];
                    }
                    try {
                        if (nextField != null && p.thisObject != null) {
                            Object v = nextField.get(p.thisObject);
                            if (v instanceof android.view.View) return (android.view.View) v;
                        }
                        if (curField != null && p.thisObject != null) {
                            Object v = curField.get(p.thisObject);
                            if (v instanceof android.view.View) return (android.view.View) v;
                        }
                    } catch (Throwable ignored) { }
                    return null;
                }
                @Override protected void beforeHookedMethod(Param p) {
                    try {
                        int kind = classify(resolveCandidate(p));
                        if (!airAllowed || !mod.enabled()) {
                            air.restoreStockNow();
                            ergo.restoreStockNow();
                            seatPos.restoreStockNow();
                            return;
                        }
                        android.view.View osdWin = window("SS_OSD_Window", 2046);
                        if (kind == 1) {
                            ergo.restoreStockNow();
                            seatPos.restoreStockNow();
                            if (osdWin != null) air.preHide(osdWin);
                        } else if (kind == 2) {
                            air.restoreStockNow();
                            seatPos.restoreStockNow();
                            if (osdWin != null) ergo.preHide(osdWin);
                        } else if (kind == 3) {
                            air.restoreStockNow();
                            ergo.restoreStockNow();
                            if (osdWin != null) seatPos.preHide(osdWin);
                        } else {
                            // Unrelated stock OSD: ensure SS_OSD_Window is never held transparent by a delayed exit restore.
                            air.restoreStockNow();
                            ergo.restoreStockNow();
                            seatPos.restoreStockNow();
                        }
                    } catch (Throwable ignored) { }
                }
                @Override protected void afterHookedMethod(Param p) {
                    try {
                        if (!airAllowed || !mod.enabled()) return;
                        final int kind = classify(resolveCandidate(p));
                        if (kind == 0) return;
                        int r = rail;
                        if (r != 76 && r != 94) r = 0;
                        android.view.View osdWin = window("SS_OSD_Window", 2046);
                        if (osdWin != null) {
                            if (kind == 1) air.update(osdWin, r);
                            else if (kind == 2) ergo.update(osdWin, r);
                            else if (kind == 3) seatPos.update(osdWin, r);
                        }
                        ui.post(new Runnable() {
                            @Override public void run() {
                                try {
                                    if (!airAllowed) return;
                                    int rr = rail;
                                    if (rr != 76 && rr != 94) rr = 0;
                                    android.view.View w = window("SS_OSD_Window", 2046);
                                    if (w != null) {
                                        if (kind == 1) air.update(w, rr);
                                        else if (kind == 2) ergo.update(w, rr);
                                        else if (kind == 3) seatPos.update(w, rr);
                                    }
                                } catch (Throwable ignored) { }
                            }
                        });
                    } catch (Throwable ignored) { }
                }
            };
            int hooked = 0;
            try {
                java.lang.reflect.Method show3 = cls.getDeclaredMethod("d", int.class, int.class, boolean.class);
                show3.setAccessible(true);
                hmgapi.hook.Bridge.hookMethod(show3, osdHook);
                hooked++;
            } catch (NoSuchMethodException ignored) { }
            try {
                java.lang.reflect.Method show2 = cls.getDeclaredMethod("show", int.class, int.class);
                show2.setAccessible(true);
                hmgapi.hook.Bridge.hookMethod(show2, osdHook);
                hooked++;
            } catch (NoSuchMethodException ignored) { }
            try {
                java.lang.reflect.Method changeOsd = cls.getDeclaredMethod("W", android.view.View.class);
                changeOsd.setAccessible(true);
                hmgapi.hook.Bridge.hookMethod(changeOsd, osdHook);
                hooked++;
            } catch (NoSuchMethodException ignored) { }
            try {
                java.lang.reflect.Method handleShow = cls.getDeclaredMethod("handleShow");
                handleShow.setAccessible(true);
                hmgapi.hook.Bridge.hookMethod(handleShow, osdHook);
                hooked++;
            } catch (NoSuchMethodException ignored) { }
            Log.i(TAG, "RightSideOsd zero-peek hook installed (air+ergo+seatpos, methods=" + hooked + ")");
        } catch (Throwable ignored) {
            Log.i(TAG, "RightSideOsd zero-peek hook fallback to poll");
        }
    }

    /**
     * K8 1.0.82: Hook SplitScreenViewErgoSeat.aa() (showOsdView) so SS_OSD_Window is pre-hidden BEFORE
     * RightSideOsd.handleShow() renders frame 1 (0ms peek) and mSeatPosition (1..4) is read directly.
     */
    private static void installErgoHook(final ModContext mod, final LoadedApp app, final Handler ui, final ErgoSeatNotice ergo) {
        if (app == null || app.classLoader == null) return;
        try {
            Class<?> cls = Class.forName("com.mobis.splitscreen.right.a.d", false, app.classLoader);
            java.lang.reflect.Method showMethod = cls.getDeclaredMethod("aa");
            showMethod.setAccessible(true);
            java.lang.reflect.Field posField = null;
            try {
                posField = cls.getDeclaredField("mSeatPosition");
                posField.setAccessible(true);
            } catch (NoSuchFieldException ignored) { }
            final java.lang.reflect.Field fSeatPos = posField;
            hmgapi.hook.Bridge.hookMethod(showMethod, new hmgapi.hook.MethodHook() {
                @Override protected void beforeHookedMethod(Param p) {
                    try {
                        if (!airAllowed || !mod.enabled()) return;
                        android.view.View osdWin = window("SS_OSD_Window", 2046);
                        if (osdWin != null) ergo.preHide(osdWin);
                    } catch (Throwable ignored) { }
                }
                @Override protected void afterHookedMethod(Param p) {
                    try {
                        if (!airAllowed || !mod.enabled()) return;
                        int seatPos = -1;
                        if (fSeatPos != null && p.thisObject != null) {
                            Object v = fSeatPos.get(p.thisObject);
                            if (v instanceof Integer) seatPos = ((Integer) v).intValue();
                        }
                        final int directPos = seatPos;
                        int r = rail;
                        if (r != 76 && r != 94) r = 0;
                        android.view.View osdWin = window("SS_OSD_Window", 2046);
                        if (osdWin != null) {
                            ergo.update(osdWin, r, directPos);
                        }
                        // Post once on next frame too in case RightSideOsd attaches the child view via Handler message.
                        ui.post(new Runnable() {
                            @Override public void run() {
                                try {
                                    if (!airAllowed) return;
                                    int rr = rail;
                                    if (rr != 76 && rr != 94) rr = 0;
                                    android.view.View w = window("SS_OSD_Window", 2046);
                                    if (w != null) ergo.update(w, rr, directPos);
                                } catch (Throwable ignored) { }
                            }
                        });
                    } catch (Throwable ignored) { }
                }
            });
            Log.i(TAG, "ergo zero-peek hook installed");
        } catch (Throwable ignored) {
            Log.i(TAG, "ergo zero-peek hook fallback to poll");
        }
    }

    /** K8 1.0.80: stock navigation OR CarPlay / Android Auto on top (no theme top bar -> pin banners to top y=12). */
    private static boolean naviInFront(Context context) {
        try {
            android.app.ActivityManager am = (android.app.ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
            java.util.List<android.app.ActivityManager.RunningTaskInfo> tasks = am == null ? null : am.getRunningTasks(1);
            if (tasks == null || tasks.isEmpty() || tasks.get(0).topActivity == null) return false;
            String pkg = tasks.get(0).topActivity.getPackageName();
            return "com.mnsoft.navi".equals(pkg)
                || "com.daudio.app.dipo".equals(pkg)
                || "com.google.android.projection.sink".equals(pkg);
        } catch (RuntimeException e) { return false; }
    }

    // ── K8 1.0.80 (Claude-2 + Gemini): Reverse BT cover push from SplitScreenHome(v.a.vV) -> Home CoverStore ──
    private static boolean btReflectTried;
    private static java.lang.reflect.Field fHome, fView, fTitle, fArtist, fArt;
    private static String lastPushedBtKey = "";

    private static void tryPushStockBtCover(final Context context, ClassLoader loader, Handler worker) {
        if (loader == null || worker == null) return;
        try {
            if (!btReflectTried) {
                btReflectTried = true;
                Class<?> hostCls = Class.forName("com.mobis.splitscreen.right.SplitScreenHome", false, loader);
                Class<?> panelCls = Class.forName("com.mobis.splitscreen.right.v.a", false, loader);
                fHome = hostCls.getDeclaredField("nG"); fHome.setAccessible(true);
                fView = hostCls.getDeclaredField("oI"); fView.setAccessible(true);
                fTitle = panelCls.getDeclaredField("mSongName"); fTitle.setAccessible(true);
                fArtist = panelCls.getDeclaredField("mArtist"); fArtist.setAccessible(true);
                fArt = panelCls.getDeclaredField("vV"); fArt.setAccessible(true);
            }
            if (fHome == null || fView == null || fTitle == null || fArt == null) return;
            Object hostObj = fHome.get(null);
            Object panelObj = hostObj == null ? null : fView.get(hostObj);
            if (panelObj == null) return;
            Object rawTitle = fTitle.get(panelObj);
            Object rawArtist = fArtist == null ? null : fArtist.get(panelObj);
            Object rawBmp = fArt.get(panelObj);
            if (!(rawTitle instanceof String) || !(rawBmp instanceof android.graphics.Bitmap)) return;
            final String title = ((String) rawTitle).trim();
            final String artist = rawArtist instanceof String ? ((String) rawArtist).trim() : "";
            final android.graphics.Bitmap bmp = (android.graphics.Bitmap) rawBmp;
            if (title.isEmpty() || bmp.isRecycled() || bmp.getWidth() <= 0 || bmp.getHeight() <= 0
                    || bmp.getWidth() > 2048 || bmp.getHeight() > 2048) return;
            final String pushKey = title + "\n" + artist + "#" + System.identityHashCode(bmp) + ":" + bmp.getWidth() + "x" + bmp.getHeight();
            if (pushKey.equals(lastPushedBtKey)) return;
            lastPushedBtKey = pushKey;
            final android.graphics.Bitmap copy = bmp.copy(bmp.getConfig() != null ? bmp.getConfig() : android.graphics.Bitmap.Config.ARGB_8888, false);
            if (copy == null) return;
            worker.post(new Runnable() {
                @Override public void run() {
                    android.graphics.Bitmap scaled = copy;
                    try {
                        int big = Math.max(copy.getWidth(), copy.getHeight());
                        if (big > 384) {
                            float k = 384f / big;
                            scaled = android.graphics.Bitmap.createScaledBitmap(copy,
                                Math.max(1, Math.round(copy.getWidth() * k)),
                                Math.max(1, Math.round(copy.getHeight() * k)), true);
                        }
                        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
                        if (!scaled.compress(android.graphics.Bitmap.CompressFormat.JPEG, 88, out) || out.size() < 32 || out.size() > 384 * 1024) return;
                        Bundle req = new Bundle();
                        req.putString("title", title);
                        req.putString("artist", artist);
                        req.putByteArray("cover_bytes", out.toByteArray());
                        context.getContentResolver().call(HOME, "k8_bt_cover_push", null, req);
                    } catch (Throwable ignored) {
                        lastPushedBtKey = "";
                    } finally {
                        if (scaled != copy && !scaled.isRecycled()) scaled.recycle();
                        if (!copy.isRecycled()) copy.recycle();
                    }
                }
            });
        } catch (Throwable ignored) { }
    }

    /** Banner allowed unless the module is off, reverse camera/screen-off is active, or a call is active. */
    private static BluetoothNoticeHost.State evidence(ModContext mod, Context context) {
        boolean on;
        try { on = mod.enabled(); } catch (RuntimeException | LinkageError e) { on = false; }
        boolean light = BluetoothConnectionNotice.isLightTheme(context);
        int r = rail;
        if (r != 0 && r != 76 && r != 94) r = 0;
        boolean rear = K8PopupGuard.rearView(context.getClassLoader());
        boolean permitted = on && !rear && !safetyBlocked && !callActive;
        return new BluetoothNoticeHost.State(permitted,
            new BluetoothConnectionNotice.Layout(r, 635, true, light));
    }

    /** K8 1.0.62: 후방카메라·화면꺼짐·통화 진입 방송을 직접 받아 500ms 폴링 지연 없이 즉시 알림·공기청정·에르고·무중력 배너를 정리한다. */
    private static void watchPriority(Context context, final Handler ui, final StockNoticeHost h,
            final AirCleaningNotice air, final ErgoSeatNotice ergo, final SeatPositionNotice seatPos) {
        try {
            IntentFilter f = new IntentFilter();
            f.addAction(REARVIEW_ACTION);
            f.addAction(Intent.ACTION_SCREEN_OFF);
            f.addAction(Intent.ACTION_SCREEN_ON);
            f.addAction(CAMERA_ACTION);
            f.addAction(PRIORITY_ACTION);
            context.registerReceiver(new android.content.BroadcastReceiver() {
                @Override public void onReceive(Context c, Intent i) {
                    if (i == null) return;
                    String a = i.getAction();
                    boolean cutoff = false;
                    if (REARVIEW_ACTION.equals(a) || Intent.ACTION_SCREEN_OFF.equals(a)) {
                        safetyBlocked = true;
                        cutoff = true;
                    } else if (Intent.ACTION_SCREEN_ON.equals(a)) {
                        safetyBlocked = false;
                    } else if (CAMERA_ACTION.equals(a)) {
                        boolean vis = i.getBooleanExtra("visible", false) || i.getBooleanExtra("camera_visible", false);
                        safetyBlocked = vis;
                        cutoff = vis;
                    } else if (PRIORITY_ACTION.equals(a)) {
                        safetyBlocked = i.getBooleanExtra("safety_blocked", safetyBlocked);
                        callActive = i.getBooleanExtra("call_active", callActive);
                        cutoff = safetyBlocked || callActive;
                    }
                    if (cutoff) {
                        airAllowed = false;
                        readyAt = 0;
                        ui.post(new Runnable() {
                            @Override public void run() {
                                try {
                                    BluetoothConnectionNotice.validateAll(false, null);
                                    h.clear();
                                    air.clear();
                                    ergo.clear();
                                    seatPos.clear();
                                } catch (RuntimeException | LinkageError ignored) { }
                            }
                        });
                    }
                }
            }, f);
        } catch (RuntimeException ignored) { }
    }

    /** Same lookup as StockPanelEntry.window: this process' own window by title. */
    private static android.view.View window(String title, int type) throws ReflectiveOperationException {
        Class<?> cls = Class.forName("android.view.WindowManagerGlobal");
        Object global = cls.getMethod("getInstance").invoke(null);
        java.lang.reflect.Field field = cls.getDeclaredField("mViews");
        field.setAccessible(true);
        Object views = field.get(global);
        int count = views instanceof java.util.List ? ((java.util.List<?>) views).size() : java.lang.reflect.Array.getLength(views);
        for (int i = 0; i < count; i++) {
            Object item = views instanceof java.util.List ? ((java.util.List<?>) views).get(i) : java.lang.reflect.Array.get(views, i);
            if (!(item instanceof android.view.View)) continue;
            android.view.View v = (android.view.View) item;
            android.view.ViewGroup.LayoutParams lp = v.getLayoutParams();
            if (lp instanceof android.view.WindowManager.LayoutParams) {
                android.view.WindowManager.LayoutParams w = (android.view.WindowManager.LayoutParams) lp;
                if (title.contentEquals(w.getTitle()) && w.type == type) return v;
            }
        }
        return null;
    }

    private static void watchRail(Context context) {
        try {
            Intent sticky = context.registerReceiver(new android.content.BroadcastReceiver() {
                @Override public void onReceive(Context c, Intent i) { rail = railOf(i); }
            }, new IntentFilter(RAIL_ACTION));
            rail = railOf(sticky);
        } catch (RuntimeException ignored) { }
    }

    private static int railOf(Intent i) {
        if (i == null) return 0;
        int r = i.getIntExtra("rail", 0);
        int pid = i.getIntExtra("pid", 0);
        if (r <= 0) return 0;
        if (pid > 0 && !new java.io.File("/proc/" + pid).isDirectory()) return 0;
        return r;
    }

    private static ResultReceiver remote(ResultReceiver receiver) {
        Parcel parcel = Parcel.obtain();
        try {
            receiver.writeToParcel(parcel, 0);
            parcel.setDataPosition(0);
            return ResultReceiver.CREATOR.createFromParcel(parcel);
        } finally {
            parcel.recycle();
        }
    }
}
