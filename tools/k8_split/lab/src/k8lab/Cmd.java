package k8lab;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import hmgapi.hook.Bridge;
import hmgapi.hook.LoadedApp;
import hmgapi.hook.MethodHook;
import hmgapi.hook.ModContext;

/**
 * adb shell am broadcast -a io.github.k8lab.CMD --es c "<command> <args…>"
 * Runs the real K8 split module classes (VolumePanelHook, K8NoticeBridge/StockNoticeRelay/StockNoticeHost,
 * ConnectedOsdHook, AirCleaningNotice, VoiceSkin) against stand-ins of the stock apps. Result lines: tag K8LAB.
 */
public final class Cmd extends BroadcastReceiver {
    static final String T = "K8LAB";
    static LabContext ctx;
    static final ModContext MOD = new ModContext();
    static com.hkmc.micom.MicomVolumePanel volume;
    static com.mobis.splitscreen.right.k.w split;
    static AirOsd air;
    static OsdLab osd;
    static final Handler UI = new Handler(Looper.getMainLooper());
    static final String[] POSTERS = {"com.daudio.app.dipo", "com.hkmc.telematics.service.apps.climate", "com.android.vehiclesettings",
        "com.android.btsettings", "com.daudio.app.dvrs", "com.google.android.projection.sink", "com.mobis.voicehandler", "com.hkmc.bluetooth"};

    @Override public void onReceive(Context c, Intent i) {
        String line = i.getStringExtra("c");
        if (line == null) return;
        String[] a = line.trim().split(" ", 2);
        String rest = a.length > 1 ? a[1] : "";
        try { run(c, a[0], rest); } catch (Throwable t) { Log.e(T, "FAIL " + line + ": " + t, t); }
    }

    static void ensure(Context c) throws Exception {
        if (ctx != null) return;
        ctx = new LabContext(c.getApplicationContext());
        // Stock names the module looks up (K8 framework-res strings, Korean values from the car's framework-res).
        LabRes.string("volume_media", "미디어");
        LabRes.string("volume_navi", "내비게이션");
        LabRes.string("volume_naviguidance", "내비게이션 안내 음량");
        LabRes.string("volume_voiceguidance", "음성 안내");
        LabRes.string("volume_call", "통화");
        LabRes.string("volume_bluetooth_call", "블루투스 통화 음량");
        LabRes.string("volume_unknown_lab", "알 수 없음");
        // zygoteInit order of the K8 module: VoiceSkin, then the volume panel.
        Bridge.tag = "zygote";
        invoke("kr.blackr.split.hook.VoiceSkin", "install", new Class<?>[]{ModContext.class, LoadedApp.class}, MOD, null);
        Object hook = construct("kr.blackr.split.hook.VolumePanelHook", new Class<?>[]{ModContext.class}, MOD);
        invoke(hook, "install");
        // system_server loads automotive-service: the after hook installs the panel hooks.
        com.hkmc.internal.Loader loader = new com.hkmc.internal.Loader(c.getClassLoader());
        Bridge.after(null, com.hkmc.internal.Loader.class, "getAutomotiveServiceJar", loader, loader, ctx);
        volume = new com.hkmc.micom.MicomVolumePanel(ctx);
        // Posting apps: one StockNoticeRelay each (the real module has one per process).
        for (String p : POSTERS) {
            java.lang.reflect.Field f = Class.forName("kr.blackr.split.hook.StockNoticeRelay").getDeclaredField("installed");
            f.setAccessible(true); f.setBoolean(null, false);
            Bridge.tag = p;
            invoke("kr.blackr.split.hook.K8NoticeBridge", "relay", new Class<?>[]{ModContext.class, LoadedApp.class}, MOD, new LoadedApp(p, ctx));
        }
        // Split process: notice host + connected OSD hook + air-cleaning scan.
        Bridge.tag = "com.mobis.splitscreen.right";
        invoke("kr.blackr.split.hook.K8NoticeBridge", "split", new Class<?>[]{ModContext.class, LoadedApp.class}, MOD,
            new LoadedApp("com.mobis.splitscreen.right", ctx));
        split = new com.mobis.splitscreen.right.k.w(ctx);
        air = new AirOsd(ctx);
        Log.i(T, "READY hooks=" + Bridge.HOOKS.size()
            + " volNew=" + Bridge.count(null, com.hkmc.micom.MicomVolumePanel.class, "onShowVolumeChangedNew", 7)
            + " volOld=" + Bridge.count(null, com.hkmc.micom.MicomVolumePanel.class, "onShowVolumeChanged", 2)
            + " notify=" + Bridge.count(null, NotificationManager.class, "notify", 3)
            + " connected=" + Bridge.count(null, com.mobis.splitscreen.right.k.w.class, "showConnectedOSDType", 2)
            + " resume=" + Bridge.count(null, Activity.class, "onResume", 0));
    }

    static void run(final Context c, String cmd, String rest) throws Exception {
        ensure(c);
        String[] r = rest.length() == 0 ? new String[0] : rest.split(" ");
        if ("init".equals(cmd)) return;
        if ("mod".equals(cmd)) { ModContext.ENABLED = "on".equals(r[0]); Log.i(T, "mod " + ModContext.ENABLED); return; }
        if ("mode".equals(cmd)) { LabRes.nightMode = "night".equals(r[0]) ? 2 : "day".equals(r[0]) ? 1 : 0; Log.i(T, "mode " + r[0]); return; }
        if ("rail".equals(cmd)) {
            Intent i = new Intent("io.github.k8home.SIDE_CLIMATE_RAIL");
            i.putExtra("rail", Integer.parseInt(r[0])); i.putExtra("pid", android.os.Process.myPid());
            c.sendStickyBroadcast(i); Log.i(T, "rail " + r[0]); return;
        }
        if ("vol".equals(cmd)) {
            // vol <stringName> <value> <min> <max> <mute 0|2>
            int label = ctx.getResources().getIdentifier(r[0], "string", "android");
            int value = Integer.parseInt(r[1]), min = Integer.parseInt(r[2]), max = Integer.parseInt(r[3]), mute = Integer.parseInt(r[4]);
            MethodHook.Param p = Bridge.before(null, com.hkmc.micom.MicomVolumePanel.class, "onShowVolumeChangedNew", volume,
                value, 0, 0, label, min, max, mute);
            if (!p.returnEarly) volume.onShowVolumeChangedNew(value, 0, 0, label, min, max, mute);
            final String what = cmd + " " + rest;
            UI.postDelayed(new Runnable() { public void run() {
                Log.i(T, "RESULT " + what + " stockVisible=" + volume.box.shown() + " customPanel=" + windowShown("ccNC media volume"));
            } }, 500);
            return;
        }
        if ("volold".equals(cmd)) {
            int flags = Integer.parseInt(r[0]);
            MethodHook.Param p = Bridge.before(null, com.hkmc.micom.MicomVolumePanel.class, "onShowVolumeChanged", volume, 3, flags);
            if (!p.returnEarly) volume.onShowVolumeChanged(3, flags);
            UI.postDelayed(new Runnable() { public void run() {
                Log.i(T, "RESULT volold stockVisible=" + volume.box.shown() + " customPanel=" + windowShown("ccNC media volume"));
            } }, 500);
            return;
        }
        if ("volhide".equals(cmd)) { volume.box.hide(); return; }
        if ("notice".equals(cmd)) { notice(r); return; }
        if ("connected".equals(cmd)) {
            int type = Integer.parseInt(r[0]);
            String name = r.length > 1 ? r[1] : "iPhone";
            MethodHook.Param p = Bridge.before(null, com.mobis.splitscreen.right.k.w.class, "showConnectedOSDType", split, type, name);
            if (!p.returnEarly) split.showConnectedOSDType(type, name);
            Log.i(T, "RESULT connected " + type + " held=" + p.returnEarly);
            return;
        }
        if ("connectedcancel".equals(cmd)) {
            MethodHook.Param p = Bridge.before(null, com.mobis.splitscreen.right.k.w.class, "cancelConnectedOSDType", split, Integer.parseInt(r[0]));
            if (!p.returnEarly) split.cancelConnectedOSDType(Integer.parseInt(r[0]));
            return;
        }
        if ("airhw".equals(cmd)) { air.remove(); AirOsd.HW = "on".equals(r[0]); Log.i(T, "air hw " + AirOsd.HW); return; }
        if ("air".equals(cmd)) {
            if ("end".equals(r[0])) air.end(); else if ("remove".equals(r[0])) air.remove(); else air.show("on".equals(r[0]), r.length < 2 || !"notext".equals(r[1]));
            UI.postDelayed(new Runnable() { public void run() {
                Log.i(T, "RESULT air stockVisible=" + air.stockVisible() + " card=" + windowShown("CustomSplitAirNotice"));
            } }, 900);
            return;
        }
        if ("voice".equals(cmd)) {
            com.mobis.voicehandler.VoiceHandlerActivity v = com.mobis.voicehandler.VoiceHandlerActivity.current;
            if ("open".equals(r[0])) {
                Intent i = new Intent(c, com.mobis.voicehandler.VoiceHandlerActivity.class);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                c.startActivity(i);
            } else if ("close".equals(r[0])) {
                if (v != null) v.finish();
            } else if ("mic".equals(r[0])) {
                mic(Integer.parseInt(r[1]));
            } else if (v != null) v.scene(r[0]);
            UI.postDelayed(new Runnable() { public void run() {
                com.mobis.voicehandler.VoiceHandlerActivity cur = com.mobis.voicehandler.VoiceHandlerActivity.current;
                android.view.View root = cur == null ? null : cur.findViewById(LabRes.id("com.mobis.voicehandler", "id", "amoeba_full_frame_layout"));
                Log.i(T, "RESULT voice stockVisible=" + (root != null && root.isShown() && root.getAlpha() > 0f) + " skin=" + windowShown("CustomSplitVoice"));
            } }, 900);
            return;
        }
        if ("fault".equals(cmd)) { MappedWM.cardFault = Integer.parseInt(r[0]); return; }
        if ("nohook".equals(cmd)) { Bridge.broken = r.length == 0 ? "" : r[0]; return; }
        if ("prio".equals(cmd)) { c.sendBroadcast(new Intent("io.github.k8home.OVERLAY_PRIORITY").putExtra("safety_blocked", "on".equals(r[0]))); Log.i(T, "PRIO " + r[0]); return; }
        if ("rear".equals(cmd)) { c.sendBroadcast(new Intent("dev.blackr.ccnc.shortcuts.CAMERA_VISIBILITY").putExtra("visible", "on".equals(r[0]))); Log.i(T, "PRIO " + r[0]); return; }
        if ("slow".equals(cmd)) { MappedWM.slowMs = Integer.parseInt(r[0]); return; }
        if ("osdsw".equals(cmd)) { com.mobis.splitscreen.right.r.i.software = true; return; }
        if ("osd".equals(cmd)) {
            if (osd == null) osd = new OsdLab(ctx, UI);
            if (r.length > 1) osd.run(r[0], Integer.parseInt(r[1]), Integer.parseInt(r[2]), Integer.parseInt(r[3]));
            return;
        }
        if ("clear".equals(cmd)) {
            volume.box.hide(); split.cancelConnectedOSDType(1); air.remove();
            NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE); nm.cancelAll();
            return;
        }
        Log.w(T, "unknown " + cmd);
    }

    /** notice <KIND> [text…]: posts the stock notification the way that stock app does (package, tag, id, extras). */
    static void notice(String[] r) throws Exception {
        Class<?> kinds = Class.forName("kr.blackr.split.hook.StockNoticeKind");
        Object kind = null;
        for (Object k : kinds.getEnumConstants()) if (k.toString().equals(r[0])) kind = k;
        final String pkg = (String) field(kind, "packageName"), tag = (String) field(kind, "tag");
        int id = (Integer) field(kind, "id");
        if (id < 0) id = 4472;
        StringBuilder sb = new StringBuilder();
        for (int i = 1; i < r.length; i++) { if (i > 1) sb.append(' '); sb.append(r[i]); }
        String text = sb.toString().replace("\\n", "\n");
        Notification.Builder b = new Notification.Builder(ctx).setSmallIcon(android.R.drawable.stat_notify_more);
        if ("CARPLAY_CONNECTED".equals(r[0])) b.setContentTitle("Apple CarPlay").setContentText(text);
        else b.setContentTitle(text);
        Notification n = b.build();
        n.extras.putCharSequence(Notification.EXTRA_TITLE, "CARPLAY_CONNECTED".equals(r[0]) ? "Apple CarPlay" : text);
        if ("CARPLAY_CONNECTED".equals(r[0])) n.extras.putCharSequence(Notification.EXTRA_TEXT, text);
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        final MethodHook.Param p = Bridge.before(pkg, NotificationManager.class, "notify", nm, tag, id, n);
        if (!p.returnEarly) nm.notify(tag, id, n);
        final String what = r[0];
        Log.i(T, "POST " + what + " held=" + p.returnEarly);
        UI.postDelayed(new Runnable() { public void run() {
            Log.i(T, "RESULT notice " + what + " held=" + p.returnEarly + " card=" + (windowShown("CustomSplitStockNotice") || windowShown("CustomSplitBluetoothNotice")));
        } }, 1000);
    }

    static void mic(final int frames) {
        final short[] buf = new short[1024];
        UI.post(new Runnable() {
            int left = frames;
            public void run() {
                double amp = 1500 + 2500 * Math.abs(Math.sin(left / 3.0));
                for (int i = 0; i < buf.length; i++) buf[i] = (short) (amp * Math.sin(i / 5.0));
                Bridge.after(null, android.media.AudioRecord.class, "read", null, buf.length, buf, 0, buf.length);
                if (--left > 0) UI.postDelayed(this, 60);
            }
        });
    }

    /** One of this process' windows with that title is on screen. */
    static boolean windowShown(String title) {
        try {
            Class<?> cls = Class.forName("android.view.WindowManagerGlobal");
            Object g = cls.getMethod("getInstance").invoke(null);
            java.lang.reflect.Field f = cls.getDeclaredField("mViews"); f.setAccessible(true);
            Object views = f.get(g);
            int n = views instanceof java.util.List ? ((java.util.List<?>) views).size() : java.lang.reflect.Array.getLength(views);
            for (int i = 0; i < n; i++) {
                Object it = views instanceof java.util.List ? ((java.util.List<?>) views).get(i) : java.lang.reflect.Array.get(views, i);
                if (!(it instanceof android.view.View)) continue;
                android.view.View v = (android.view.View) it;
                if (v.getLayoutParams() instanceof android.view.WindowManager.LayoutParams
                    && title.contentEquals(((android.view.WindowManager.LayoutParams) v.getLayoutParams()).getTitle())
                    && v.isShown() && v.getAlpha() > 0f) return true;
            }
        } catch (Exception e) { Log.w(T, "windows " + e); }
        return false;
    }

    static Object field(Object o, String name) throws Exception {
        java.lang.reflect.Field f = o.getClass().getDeclaredField(name); f.setAccessible(true); return f.get(o);
    }
    static Object construct(String cls, Class<?>[] types, Object... args) throws Exception {
        java.lang.reflect.Constructor<?> k = Class.forName(cls).getDeclaredConstructor(types); k.setAccessible(true); return k.newInstance(args);
    }
    static Object invoke(String cls, String name, Class<?>[] types, Object... args) throws Exception {
        java.lang.reflect.Method m = Class.forName(cls).getDeclaredMethod(name, types); m.setAccessible(true); return m.invoke(null, args);
    }
    static Object invoke(Object self, String name) throws Exception {
        java.lang.reflect.Method m = self.getClass().getDeclaredMethod(name); m.setAccessible(true); return m.invoke(self);
    }
}
