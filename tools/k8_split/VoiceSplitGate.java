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
 *
 * K8 1.0.70 (car report 2026-12-21: "음성명령 장소 선택 시 분할화면이 안 사라짐"): the stock SplitScreenHome only logs
 * VR_START ("Received ACTION_VR_START original", v.cz) and switches its view on VR_ACTIVITY_BEGIN (SplitHandler /
 * RestoreViewId / mSlidingView, ss.dump.txt 0x0679b6..). The gate kept only the first held start intent (VR_START) and
 * dropped the VR_ACTIVITY_BEGIN that followed, so release() handed over VR_START alone and the split stayed over the
 * stock place list. Now every held start action is kept once, in arrival order, and all are handed over. A release that
 * comes before any start (VOICE_STOCK_SCENE racing VR_START) arms the gate so the next starts pass straight through.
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
        Intent held;   // first held start (holding() test)
        Context heldContext;
        final java.util.ArrayList<Intent> heldAll = new java.util.ArrayList<Intent>();
        final java.util.ArrayList<Context> heldContexts = new java.util.ArrayList<Context>();
        boolean forwarded;

        Gate(BroadcastReceiver original) { this.original = original; }

        @Override public void onReceive(Context context, Intent intent) {
            String action = intent == null ? null : intent.getAction();
            if (isStartAction(action) && holdEnabled) {
                if (forwarded) { pass(context, intent); return; }
                hold(context, intent, action);
                return;
            }
            if (isEndAction(action)) {
                boolean wasForwarded = forwarded;
                clearHeld();
                forwarded = false;
                if (wasForwarded || !holdEnabled) pass(context, intent);
                return;
            }
            if (isStartAction(action)) forwarded = true;
            pass(context, intent);
        }

        /** One per action (a repeated action replaces its earlier copy in place), arrival order kept. */
        private void hold(Context context, Intent intent, String action) {
            for (int k = 0; k < heldAll.size(); k++) {
                Intent h = heldAll.get(k);
                if (h != null && action != null && action.equals(h.getAction())) {
                    heldAll.set(k, intent);
                    heldContexts.set(k, context);
                    if (k == 0) { held = intent; heldContext = context; }
                    return;
                }
            }
            heldAll.add(intent);
            heldContexts.add(context);
            if (held == null) { held = intent; heldContext = context; }
        }

        private void clearHeld() {
            held = null;
            heldContext = null;
            heldAll.clear();
            heldContexts.clear();
        }

        void release() {
            java.util.ArrayList<Intent> intents = new java.util.ArrayList<Intent>(heldAll);
            java.util.ArrayList<Context> contexts = new java.util.ArrayList<Context>(heldContexts);
            clearHeld();
            // Nothing held yet (stock scene before VR_START): later starts of this session pass straight through.
            forwarded = true;
            for (int k = 0; k < intents.size(); k++) pass(contexts.get(k), intents.get(k));
        }

        private void pass(Context c, Intent i) {
            try { original.onReceive(c, i); } catch (RuntimeException ignored) { }
        }
    }
}
