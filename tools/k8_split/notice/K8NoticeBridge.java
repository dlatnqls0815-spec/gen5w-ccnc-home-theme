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
    private static boolean installed;
    private static volatile StockNoticeHost host;
    private static volatile int rail;
    private static volatile long readyAt;
    /** 1.0.59: module on and no reverse camera (refreshed with the host registration). */
    private static volatile boolean airAllowed;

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
            final ResultReceiver remote = remote(h);
            worker.post(new Runnable() {
                @Override public void run() {
                    try {
                        boolean on = mod.enabled();
                        Bundle b = new Bundle();
                        if (on) b.putParcelable("host", remote);
                        context.getContentResolver().call(HOME, "notice_host_register", null, b);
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
            // 1.0.59: stock air-cleaning OSD restyled as the same banner card (upstream AirCleaningNotice, 250 ms scan).
            final AirCleaningNotice air = new AirCleaningNotice();
            ui.post(new Runnable() {
                @Override public void run() {
                    try {
                        if (!airAllowed && BluetoothConnectionNotice.stacked() > 0) {
                            BluetoothConnectionNotice.validateAll(false, null);
                            h.clear();
                        }
                        int r = rail;
                        if (r != 76 && r != 94) r = 0;
                        air.update(airAllowed ? window("SS_OSD_Window", 2046) : null, r);
                    } catch (Exception | LinkageError failure) { try { air.clear(); } catch (RuntimeException | LinkageError ignored) { } }
                    ui.postDelayed(this, 250L);
                }
            });
            Log.i(TAG, "stock notice host ready");
        } catch (Exception | LinkageError failure) {
            host = null;
            Log.w(TAG, "stock notice host unavailable: " + failure);
        }
    }

    /** Banner allowed unless the module is off or the reverse camera is up; geometry follows the K8 home rail. */
    private static BluetoothNoticeHost.State evidence(ModContext mod, Context context) {
        boolean on;
        try { on = mod.enabled(); } catch (RuntimeException | LinkageError e) { on = false; }
        boolean light = (context.getResources().getConfiguration().uiMode
            & android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_NO;
        int r = rail;
        if (r != 0 && r != 76 && r != 94) r = 0;
        return new BluetoothNoticeHost.State(on && !K8PopupGuard.rearView(context.getClassLoader()),
            new BluetoothConnectionNotice.Layout(r, 635, true, light));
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
