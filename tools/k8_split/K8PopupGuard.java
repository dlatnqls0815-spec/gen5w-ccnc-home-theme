package kr.blackr.split.hook;

import android.app.Notification;
import android.app.NotificationManager;
import android.content.res.Resources;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.util.Log;
import hmgapi.hook.Bridge;
import hmgapi.hook.LoadedApp;
import hmgapi.hook.MethodHook;
import hmgapi.hook.ModContext;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

/**
 * K8 1.0.57: stock popups stopped at the source instead of being closed after they appear.
 *
 * Same hooks as neev-c5g/new-gen-theme-for-5w (src/dev/neev/ccnc_media/UniversalEntry, UsbNoticeFilter),
 * used with the author's permission. Every target was checked against the K8 split app dump
 * (private/oem/splitscreen/ss.dump.txt): p.j.w music streaming OSD, media.a.w USB music OSD,
 * v.a.eR BT audio OSD, i.A/i.D.aa radio OSD, connectivity.n.cr CarPlay/AA music OSD, q.w AV off.
 * Each popup is held back only while its own source is the current AV mode, as upstream.
 * Anything that cannot be matched leaves the stock popup alone.
 *
 * The split process tells the K8 home every 30 s that the guard is in place
 * (content://io.github.k8home.callhost osd_guard), so the home stops its own close bursts.
 */
final class K8PopupGuard {
    private static final String TAG = "K8PopupGuard";
    private static final Uri HOME = Uri.parse("content://io.github.k8home.callhost");
    static final int MASK_STREAM = 1, MASK_USB = 2, MASK_BT = 4, MASK_RADIO = 8, MASK_PROJECTION = 16, MASK_AV_OFF = 32;
    private static volatile int installedMask;
    private static boolean splitDone, dipoDone, systemUiDone;
    private static Handler reporter;

    private K8PopupGuard() {}

    /** com.mobis.splitscreen.right. Never throws. */
    static synchronized void split(final ModContext mod, final LoadedApp app) {
        if (splitDone || mod == null || app == null || app.classLoader == null) return;
        splitDone = true;
        int mask = 0;
        // Upstream suppressStartupAvOff + media suppress list.
        if (suppress(mod, app, "com.mobis.splitscreen.right.p.j", "w", new Class<?>[0], new int[]{131, 132})) mask |= MASK_STREAM;
        if (suppress(mod, app, "com.mobis.splitscreen.right.media.a", "w", new Class<?>[0], new int[]{49})) mask |= MASK_USB;
        if (suppress(mod, app, "com.mobis.splitscreen.right.v.a", "eR", new Class<?>[0], new int[]{54})) mask |= MASK_BT;
        boolean a = suppress(mod, app, "com.mobis.splitscreen.right.i.A", "aa", new Class<?>[]{Boolean.TYPE}, new int[]{2, 3, 4});
        boolean d = suppress(mod, app, "com.mobis.splitscreen.right.i.D", "aa", new Class<?>[]{Boolean.TYPE}, new int[]{2, 3, 4});
        if (a && d) mask |= MASK_RADIO;
        if (connectivity(mod, app)) mask |= MASK_PROJECTION;
        if (startupAvOff(mod, app)) mask |= MASK_AV_OFF;
        installedMask = mask;
        Log.i(TAG, "split popup hooks mask=" + mask);
        startReporting(app);
    }

    /** com.daudio.app.dipo: the CarPlay music notification (carplaymusic_osd 1002). */
    static synchronized void dipo(final ModContext mod, LoadedApp app) {
        if (dipoDone || mod == null || app == null) return;
        dipoDone = true;
        try {
            Method m = NotificationManager.class.getDeclaredMethod("notify", String.class, Integer.TYPE, Notification.class);
            Bridge.hookMethod(m, new MethodHook() {
                @Override protected void beforeHookedMethod(Param p) {
                    if (enabled(mod) && p.args != null && p.args.length == 3 && "carplaymusic_osd".equals(p.args[0])
                            && Integer.valueOf(1002).equals(p.args[1])) p.setResult(null);
                }
            });
            Log.i(TAG, "CarPlay music notification hook installed");
        } catch (Exception | LinkageError e) { Log.w(TAG, "CarPlay music notification hook unavailable: " + e); }
    }

    /** com.android.systemui: "USB reading" / "USB not supported" notices (upstream UsbNoticeFilter). */
    static synchronized void systemUi(final ModContext mod, LoadedApp app) {
        if (systemUiDone || mod == null || app == null || app.context == null) return;
        systemUiDone = true;
        try {
            final Resources res = app.context.getResources();
            final int reading = res.getIdentifier("usb_reading", "string", "com.android.systemui");
            final int unsupported = res.getIdentifier("usb_not_supported", "string", "com.android.systemui");
            if (reading == 0 && unsupported == 0) { Log.i(TAG, "USB notice strings unavailable"); return; }
            Method notify = NotificationManager.class.getDeclaredMethod("notify", String.class, int.class, Notification.class);
            Bridge.hookMethod(notify, new MethodHook() {
                @Override protected void beforeHookedMethod(Param call) {
                    Object[] args = call.args;
                    if (!enabled(mod) || args == null || args.length != 3 || !"StorageNotification".equals(args[0])
                            || !(args[1] instanceof Integer) || !(args[2] instanceof Notification)) return;
                    int id = (Integer) args[1];
                    int resource = id == 0 ? reading : id == 1 ? unsupported : 0;
                    if (resource == 0) return;
                    try {
                        if (!matchesText((Notification) args[2], res.getString(resource))
                                && !fromKnownSource(id, reading, unsupported)) return;
                        call.setResult(null);
                        Log.i(TAG, id == 0 ? "USB reading notice suppressed" : "Unsupported USB notice suppressed");
                    } catch (RuntimeException ignored) { }
                }
            });
            Log.i(TAG, "SystemUI USB notice filter installed");
        } catch (Exception | LinkageError e) { Log.w(TAG, "SystemUI USB notice filter unavailable: " + e); }
    }

    private static boolean enabled(ModContext mod) {
        try { return mod.enabled(); } catch (RuntimeException | LinkageError e) { return false; }
    }

    private static boolean in(int mode, int[] modes) { for (int v : modes) if (mode == v) return true; return false; }

    private static boolean suppress(final ModContext mod, final LoadedApp app, String name, String method, Class<?>[] args, final int[] modes) {
        try {
            Class<?> cls = Class.forName(name, false, app.classLoader);
            Method target = cls.getDeclaredMethod(method, args);
            if (Modifier.isStatic(target.getModifiers()) || target.getReturnType() != Void.TYPE) return false;
            target.setAccessible(true);
            Bridge.hookMethod(target, new MethodHook() {
                @Override protected void beforeHookedMethod(Param p) {
                    try { if (enabled(mod) && in(mode(app.classLoader), modes)) p.setResult(null); }
                    catch (RuntimeException | LinkageError ignored) { }
                }
            });
            return true;
        } catch (Exception | LinkageError e) {
            Log.w(TAG, "popup hook unavailable: " + name + "." + method + " " + e);
            return false;
        }
    }

    private static boolean connectivity(final ModContext mod, final LoadedApp app) {
        try {
            Class<?> cls = Class.forName("com.mobis.splitscreen.right.connectivity.n", false, app.classLoader);
            Method target = cls.getDeclaredMethod("cr", Integer.TYPE);
            if (Modifier.isStatic(target.getModifiers()) || target.getReturnType() != Void.TYPE) return false;
            target.setAccessible(true);
            final Method metadata = cls.getDeclaredMethod("lS");
            metadata.setAccessible(true);
            Class<?> meta = Class.forName("com.mobis.splitscreen.right.connectivity.e", false, app.classLoader);
            final java.lang.reflect.Field status = findCallStateHolderField(meta, "iU");
            status.setAccessible(true);
            Bridge.hookMethod(target, new MethodHook() {
                @Override protected void beforeHookedMethod(Param p) {
                    try {
                        if (!enabled(mod)) return;
                        int mode = mode(app.classLoader);
                        if (mode >= 0 && mode != 115 && mode != 116) return;
                        Object m = metadata.invoke(p.thisObject);
                        Object st = m == null ? null : status.get(m);
                        if (st != null) {
                            int call = ((Integer) st.getClass().getMethod("getCallState").invoke(st)).intValue();
                            if (call != 0) return;
                        }
                        p.setResult(null);
                    } catch (Exception | LinkageError ignored) { }
                }
            });
            return true;
        } catch (Exception | LinkageError e) {
            Log.w(TAG, "connectivity popup hook unavailable: " + e);
            return false;
        }
    }

    /** K8 1.0.94 (EV6/CVEV): 난독화 필드명(K8=iU)이 달라도 getCallState()를 가진 유일한 필드로 안전 폴백. */
    static java.lang.reflect.Field findCallStateHolderField(Class<?> meta, String preferred) throws NoSuchFieldException {
        try {
            return meta.getDeclaredField(preferred);
        } catch (NoSuchFieldException ignored) { }
        java.lang.reflect.Field found = null;
        for (java.lang.reflect.Field f : meta.getDeclaredFields()) {
            if (Modifier.isStatic(f.getModifiers())) continue;
            Class<?> t = f.getType();
            if (t.isPrimitive() || t == Object.class || t == String.class) continue;
            try {
                Method m = t.getMethod("getCallState");
                if (m.getReturnType() == Integer.TYPE) {
                    if (found != null) throw new NoSuchFieldException(preferred);
                    found = f;
                }
            } catch (NoSuchMethodException ignored) { }
        }
        if (found == null) throw new NoSuchFieldException(preferred);
        return found;
    }

    /** "AV off" popup only during the first 30 s after the split app starts (boot). */
    private static boolean startupAvOff(final ModContext mod, LoadedApp app) {
        try {
            Class<?> type = Class.forName("com.mobis.splitscreen.right.q", false, app.classLoader);
            Method show = type.getDeclaredMethod("w");
            if (Modifier.isStatic(show.getModifiers()) || show.getReturnType() != Void.TYPE) return false;
            show.setAccessible(true);
            final long until = android.os.SystemClock.elapsedRealtime() + 30000L;
            Bridge.hookMethod(show, new MethodHook() {
                @Override protected void beforeHookedMethod(Param p) {
                    if (enabled(mod) && android.os.SystemClock.elapsedRealtime() < until) {
                        Log.i(TAG, "AV off startup popup suppressed");
                        p.setResult(null);
                    }
                }
            });
            return true;
        } catch (Exception | LinkageError e) {
            Log.w(TAG, "startup AV off popup hook unavailable: " + e);
            return false;
        }
    }

    // ── current AV mode: com.hkmc.micom.mode → IModeManager.getCurrentMode() (upstream AndroidRealMode) ──
    private static Object modeManager;
    private static Method currentMode;

    static int mode(ClassLoader loader) {
        try {
            Object mgr = modeManager;
            Method get = currentMode;
            if (mgr == null || get == null) {
                Class<?> sm = Class.forName("android.os.ServiceManager");
                IBinder binder = (IBinder) sm.getMethod("checkService", String.class).invoke(null, "com.hkmc.micom.mode");
                if (binder == null || !binder.isBinderAlive()) return -1;
                Class<?> iface = Class.forName("com.hkmc.mode.IModeManager", false, loader);
                Class<?> stub = Class.forName("com.hkmc.mode.IModeManager$Stub", false, loader);
                mgr = stub.getMethod("asInterface", IBinder.class).invoke(null, binder);
                if (!iface.isInstance(mgr)) return -1;
                get = iface.getMethod("getCurrentMode");
                if (get.getReturnType() != Integer.TYPE) return -1;
                modeManager = mgr;
                currentMode = get;
            }
            return ((Integer) get.invoke(mgr)).intValue();
        } catch (Exception | LinkageError e) {
            modeManager = null;
            currentMode = null;
            return -1;
        }
    }

    /** 1.0.58: reverse camera up (IModeManager.isRearViewOn, same service as the AV mode). False when unknown. */
    static boolean rearView(ClassLoader loader) {
        try {
            if (mode(loader) < 0) return false;
            Object mgr = modeManager;
            if (mgr == null) return false;
            Method m = Class.forName("com.hkmc.mode.IModeManager", false, loader).getMethod("isRearViewOn");
            return Boolean.TRUE.equals(m.invoke(mgr));
        } catch (Exception | LinkageError e) {
            return false;
        }
    }

    // ── tell the K8 home the guard is in place ──
    private static void startReporting(final LoadedApp app) {
        if (reporter != null || app.context == null) return;
        HandlerThread thread = new HandlerThread("K8PopupGuardReport");
        thread.start();
        final Handler h = new Handler(thread.getLooper());
        reporter = h;
        h.post(new Runnable() {
            @Override public void run() {
                try {
                    Bundle b = new Bundle();
                    b.putInt("mask", installedMask);
                    app.context.getContentResolver().call(HOME, "osd_guard", null, b);
                } catch (RuntimeException ignored) { }
                h.postDelayed(this, 30000L);
            }
        });
    }

    private static boolean matchesText(Notification item, String expected) {
        if (expected.isEmpty()) return false;
        if (item.tickerText != null && expected.contentEquals(item.tickerText)) return true;
        Bundle extras = item.extras;
        if (extras == null) return false;
        for (String key : new String[]{Notification.EXTRA_TEXT, Notification.EXTRA_TITLE, "android.bigText"}) {
            CharSequence value = extras.getCharSequence(key);
            if (value != null && expected.contentEquals(value)) return true;
        }
        return false;
    }

    private static boolean fromKnownSource(int id, int reading, int unsupported) {
        if (reading != 0x7f0a00c8 || unsupported != 0x7f0a00c9) return false;
        String method = id == 0 ? "eJ" : "eK";
        for (StackTraceElement frame : Thread.currentThread().getStackTrace()) {
            if ("com.android.systemui.usb.l".equals(frame.getClassName()) && method.equals(frame.getMethodName())) return true;
        }
        return false;
    }
}
