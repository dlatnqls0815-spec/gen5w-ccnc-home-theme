package kr.blackr.split.hook;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.content.IntentFilter;
import hmgapi.hook.Bridge;
import hmgapi.hook.MethodHook;
import hmgapi.hook.ModContext;
import java.lang.reflect.Method;

/**
 * Ported from upstream new-gen-theme VoiceSplitGate + K8 start_dialog_vr/end_dialog_vr support
 * (verified against K8 OEM SplitScreenHome IntentFilter in ss.dump.txt).
 *
 * The stock split screen hides itself on VR_START because the stock voice screen used the right
 * panel. With VoiceSkin showing the pill at the top, holding VR_START keeps the HMG split widget
 * visible, and only hands VR_START over late when VoiceSkin broadcasts VOICE_STOCK_SCENE
 * (e.g. route result list / confirmation screen). Split screen process, UI thread.
 */
final class VoiceSplitGate {
    static final String START = "com.mobis.intent.action.VR_START";
    static final String BEGIN = "com.mobis.intent.action.VR_ACTIVITY_BEGIN";
    static final String FINISH = "com.mobis.intent.action.VR_FINISH";
    static final String CMD = "com.mobis.intent.action.VR_CMD";
    static final String DIALOG_START = "com.hkmc.intent.action.start_dialog_vr";
    static final String DIALOG_END = "com.hkmc.intent.action.end_dialog_vr";

    /** Original receiver -> its gate, so stock unregisterReceiver(original) still finds it. */
    private static final java.util.Map<BroadcastReceiver, Gate> gates =
        java.util.Collections.synchronizedMap(new java.util.WeakHashMap<BroadcastReceiver, Gate>());
    private static boolean installed;
    private static volatile boolean holdEnabled = true;
    private static Gate gate;

    private VoiceSplitGate() {}

    static void install(final ModContext mod) {
        if (installed) return;
        try {
            MethodHook hook = new MethodHook() {
                @Override protected void beforeHookedMethod(Param p) {
                    try {
                        if (p.args == null || p.args.length < 2
                                || !(p.args[0] instanceof BroadcastReceiver)
                                || !(p.args[1] instanceof IntentFilter)) return;
                        IntentFilter f = (IntentFilter) p.args[1];
                        // Only SplitScreenHome's own VR receiver (START+CMD). Other stock views also listen
                        // for VR_START and unregister later; wrapping those caused "Receiver not registered".
                        if (!f.hasAction(START) || !f.hasAction(CMD) || p.args[0] instanceof Gate) return;
                        BroadcastReceiver original = (BroadcastReceiver) p.args[0];
                        Gate g = gates.get(original);
                        if (g == null) { g = new Gate(original); gates.put(original, g); }
                        p.args[0] = g;
                        gate = g;
                    } catch (RuntimeException | LinkageError ignored) { }
                }
            };
            Method two = ContextWrapper.class.getDeclaredMethod("registerReceiver", BroadcastReceiver.class, IntentFilter.class);
            Bridge.hookMethod(two, hook);
            try {
                Method four = ContextWrapper.class.getDeclaredMethod(
                    "registerReceiver", BroadcastReceiver.class, IntentFilter.class, String.class, android.os.Handler.class);
                Bridge.hookMethod(four, hook);
            } catch (NoSuchMethodException ignored) { }
            Method unregister = ContextWrapper.class.getDeclaredMethod("unregisterReceiver", BroadcastReceiver.class);
            Bridge.hookMethod(unregister, new MethodHook() {
                @Override protected void beforeHookedMethod(Param p) {
                    try {
                        if (p.args == null || p.args.length != 1
                                || !(p.args[0] instanceof BroadcastReceiver)
                                || p.args[0] instanceof Gate) return;
                        Gate g = gates.remove(p.args[0]);
                        if (g != null) {
                            p.args[0] = g;
                            if (gate == g) gate = null;
                        }
                    } catch (RuntimeException | LinkageError ignored) { }
                }
            });
            installed = true;
            android.util.Log.i("K8Split", "voice split gate installed");
        } catch (Exception | LinkageError failure) {
            try { if (mod != null) mod.log("voice split gate unavailable: " + failure); }
            catch (RuntimeException | LinkageError ignored) { }
        }
    }

    static void setHold(boolean hold) {
        holdEnabled = hold;
        if (!hold) release();
    }

    /** The stock voice screen is up (not the pill): let the stock split make room as before. */
    static void release() {
        Gate g = gate;
        if (g != null) g.release();
    }

    static boolean holding() {
        Gate g = gate;
        return g != null && g.held != null;
    }

    static boolean isStartAction(String action) {
        return START.equals(action) || BEGIN.equals(action) || DIALOG_START.equals(action);
    }

    static boolean isEndAction(String action) {
        return FINISH.equals(action) || DIALOG_END.equals(action);
    }

    static final class Gate extends BroadcastReceiver {
        final BroadcastReceiver original;
        Intent held;
        Context heldContext;
        boolean forwarded;

        Gate(BroadcastReceiver original) { this.original = original; }

        @Override public void onReceive(Context context, Intent intent) {
            String action = intent == null ? null : intent.getAction();
            if (isStartAction(action) && holdEnabled) {
                if (forwarded) { pass(context, intent); return; }
                if (held == null || START.equals(action)) { held = intent; heldContext = context; }
                return;
            }
            if (isEndAction(action)) {
                boolean wasForwarded = forwarded;
                held = null;
                heldContext = null;
                forwarded = false;
                if (wasForwarded || !holdEnabled) pass(context, intent);
                return;
            }
            if (isStartAction(action)) forwarded = true;
            pass(context, intent);
        }

        void release() {
            Intent i = held;
            Context c = heldContext;
            held = null;
            heldContext = null;
            if (i == null) return;
            forwarded = true;
            pass(c, i);
        }

        private void pass(Context c, Intent i) {
            try { original.onReceive(c, i); } catch (RuntimeException ignored) { }
        }
    }
}
