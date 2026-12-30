package io.github.k8home;

import android.content.*;
import android.content.pm.*;
import android.test.mock.MockContext;
import android.test.mock.MockPackageManager;
import java.io.FileOutputStream;
import java.lang.reflect.*;
import org.json.JSONObject;

/** Dalvik only. No module, external activity or service runs in this test. */
public final class ExtensionTest extends MockContext {
    boolean bar, widgets, saved = true;
    int stops, changes;
    BroadcastReceiver receiver;
    final MockPackageManager pm = new MockPackageManager() {
        @Override public ActivityInfo getActivityInfo(ComponentName n, int flags) throws NameNotFoundException {
            if (!(bar && n.flattenToString().equals("dev.neev.ccnc.settings/dev.neev.ccnc.settings.SettingsActivity"))
                    && !(widgets && n.flattenToString().equals("kr.blackr.customsplit/kr.blackr.split.SettingsActivity")))
                throw new NameNotFoundException();
            ActivityInfo a = new ActivityInfo();
            a.applicationInfo = new ApplicationInfo();
            a.exported = a.enabled = a.applicationInfo.enabled = true;
            return a;
        }
    };
    @Override public String getPackageName() { return "io.github.k8home"; }
    @Override public PackageManager getPackageManager() { return pm; }
    @Override public Intent registerReceiver(BroadcastReceiver r, IntentFilter f) {
        receiver = r;
        return null;
    }
    @Override public boolean stopService(Intent i) { ++stops; return true; }
    @Override public SharedPreferences getSharedPreferences(String name, int mode) {
        return (SharedPreferences)Proxy.newProxyInstance(getClass().getClassLoader(),
            new Class<?>[]{SharedPreferences.class}, new InvocationHandler() {
                public Object invoke(Object proxy, Method method, Object[] args) {
                    if (!method.getName().equals("getBoolean")) throw new AssertionError("preference write");
                    return saved;
                }
            });
    }
    void check(int expected) {
        if (receiver == null) throw new AssertionError("no receiver");
        SplitExtension.refresh(this);   // 1.0.142~: 방송은 배경 스레드에서 같은 detect 를 돈다
        boolean hasBar = (expected & 1) != 0, hasPanel = (expected & 2) != 0;
        if (SplitExtension.hasBar() != hasBar || SplitExtension.hasPanel() != hasPanel
                || ThemePrefs.navBar(this) != (saved && !hasBar)
                || (SplitExtension.settings(this,false) != null) != hasBar
                || (SplitExtension.settings(this,true) != null) != hasPanel)
            throw new AssertionError("unexpected mode, wanted " + expected);
    }
    static void write(String path, String value) throws Exception {
        try (FileOutputStream f = new FileOutputStream(path)) { f.write(value.getBytes("UTF-8")); }
    }
    void exercise(String file, String version) throws Exception {
        SplitExtension.start(this);
        if (SplitExtension.embedded() != file.contains("/ngcore/")) throw new AssertionError("engine selection");
        if (SplitExtension.problem() != 1) throw new AssertionError("missing state");
        SplitExtension.listen(new Runnable() { public void run() { ++changes; } });
        check(0);
        bar = widgets = true;
        check(0);
        write(file, "{"); check(0);
        JSONObject theme = new JSONObject().put("enabled",false).put("version",version);
        JSONObject panel = new JSONObject().put("enabled",true).put("version",version);
        JSONObject state = new JSONObject().put("mods",new JSONObject()
            .put("blackr-ccnc-theme-for-5w",theme).put("custom-split-main",panel));
        // K8 uses its own bar with the widget extension. Simulate replacing its APK.
        write(file,state.toString()); check(2);
        widgets = false; check(0);
        widgets = true; check(2);
        theme.put("enabled",true);
        write(file,state.toString()); check(3); check(3);
        widgets = false; check(1);
        widgets = true; panel.put("enabled", false);
        write(file,state.toString()); check(1);
        bar = false; check(0);
        bar = true; theme.put("version","1.0.4");
        write(file,state.toString()); check(0);
        saved = false; theme.put("version",version); panel.put("enabled",true);
        write(file,state.toString()); check(3);
        write(file,"{}"); check(0);
        if (changes != 8 || stops != 2 || CornerService.count != 4)
            throw new AssertionError("repeated transition");
        System.out.println("K8_EXTENSION_STATE_OK");
    }
    /** 1.0.151: 훅이 꺼진 차 판별 — 확실할 때만 -1, 목록을 못 믿으면 0. */
    static void hooks() {
        java.util.Map<Object,Object> inner = new java.util.HashMap<Object,Object>(), all = new java.util.HashMap<Object,Object>();
        all.put("ctx", inner);
        if (SplitExtension.judgeHooks(null) != 0 || SplitExtension.judgeHooks(all) != 0) throw new AssertionError("unknown list");
        inner.put(new SplitExtension(), "d");
        if (SplitExtension.judgeHooks(all) != -1) throw new AssertionError("hooks off");
        inner.put(new hmgapi.hook.Live$1(), "d");
        if (SplitExtension.judgeHooks(all) != 1) throw new AssertionError("hooks on");
        System.out.println("K8_EXTENSION_HOOKS_OK");
    }
    public static void main(String[] args) throws Exception {
        android.os.Looper.prepareMainLooper();   // MAIN 핸들러용(돌리지는 않음)
        hooks();
        new ExtensionTest().exercise(args[0], args[1]);
    }
}
final class NavBarService { static void dropPrewarmed() {} static boolean isEmulator() { return true; } }
final class CornerService { static int count; static void sync(Context c) { ++count; } }
final class CallPopupHost {
    static boolean splitModuleLive() { return false; }
    static boolean hookSeen() { return false; }
    static int osdGuardMask() { return 0; }
}
