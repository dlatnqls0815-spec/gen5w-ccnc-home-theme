package io.github.k8home;

import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.FileInputStream;

/** Optional integration. Only read HMG's public registry, never edit the owner's switches. */
final class SplitExtension extends BroadcastReceiver {
    private static final String THEME = "blackr-ccnc-theme-for-5w";
    private static final String WIDGETS = "custom-split-main";
    private static final ComponentName BAR = new ComponentName(
            "dev.neev.ccnc.settings", "dev.neev.ccnc.settings.SettingsActivity");
    private static final ComponentName PANEL = new ComponentName(
            "kr.blackr.customsplit", "kr.blackr.split.SettingsActivity");
    // bit 1 = Blackr bar module, bit 2 = split widget module (independent since 1.0.34:
    // the widgets also run with the home's own bar).
    private static volatile int mode;
    private static Runnable listener;

    static boolean hasBar() { return (mode & 1) != 0; }
    static boolean hasPanel() { return (mode & 2) != 0; }
    static void listen(Runnable callback) { listener = callback; }
    static void forget(Runnable callback) { if (listener == callback) listener = null; }

    static void start(Context app) {
        SplitExtension receiver = new SplitExtension();
        app.registerReceiver(receiver, new IntentFilter("hmgapi.intent.action.STATE_CHANGED"));
        IntentFilter packages = new IntentFilter();
        packages.addAction(Intent.ACTION_PACKAGE_ADDED);
        packages.addAction(Intent.ACTION_PACKAGE_REMOVED);
        packages.addAction(Intent.ACTION_PACKAGE_CHANGED);
        packages.addDataScheme("package");
        app.registerReceiver(receiver, packages);
        mode = detect(app);
    }

    @Override public void onReceive(Context context, Intent intent) {
        if (intent.getData() != null) {
            String name = intent.getData().getSchemeSpecificPart();
            if (!BAR.getPackageName().equals(name) && !PANEL.getPackageName().equals(name)) return;
            if (Intent.ACTION_PACKAGE_REMOVED.equals(intent.getAction())
                    && intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)) return;
        }
        refresh(context);
    }

    static void refresh(Context context) {
        int next = detect(context);
        if (next == mode) return;
        boolean previousBar = hasBar();
        mode = next;
        if (previousBar != hasBar()) {
            if (hasBar()) {
                context.stopService(new Intent(context, NavBarService.class));
                NavBarService.dropPrewarmed();
            }
            CornerService.sync(context);
        }
        if (listener != null) listener.run();
    }

    static Intent settings(Context context, boolean panel) {
        refresh(context);
        if (panel ? !hasPanel() : !hasBar()) return null;
        return new Intent(Intent.ACTION_MAIN).setComponent(panel ? PANEL : BAR);
    }

    private static boolean available(Context context, ComponentName name) {
        try {
            ActivityInfo a = context.getPackageManager().getActivityInfo(name, 0);
            return a.exported && a.enabled && a.applicationInfo.enabled;
        } catch (PackageManager.NameNotFoundException | RuntimeException absent) {
            return false;
        }
    }

    private static boolean enabled(JSONObject mods, String id) {
        JSONObject mod = mods.optJSONObject(id);
        if (mod == null || !Boolean.TRUE.equals(mod.opt("enabled"))) return false;
        // The unmodified upstream packages share the IDs and settings activities.
        JSONObject descriptor = read("/data/hmgapi/mods/" + id + "/mod.json");
        return descriptor != null && id.equals(descriptor.optString("id"))
                && descriptor.optString("name").startsWith("K8 ccNC ")
                && mod.optString("version").equals(descriptor.optString("version"));
    }

    private static int detect(Context context) {
        JSONObject state = read("/data/hmgapi/public/state.json");
        JSONObject mods = state == null ? null : state.optJSONObject("mods");
        if (mods == null) return 0;
        int found = 0;
        if (available(context, BAR) && enabled(mods, THEME)) found |= 1;
        if (available(context, PANEL) && enabled(mods, WIDGETS)) found |= 2;
        return found;
    }

    private static JSONObject read(String path) {
        try (FileInputStream in = new FileInputStream(path)) {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            for (int n; (n = in.read(buf)) != -1; ) {
                if (bytes.size() + n > 524288) return null;
                bytes.write(buf, 0, n);
            }
            return new JSONObject(bytes.toString("UTF-8"));
        } catch (Exception unavailable) {
            return null;
        }
    }
}
