package io.github.k8home;

import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.FileInputStream;

/** Optional integration. Only read the selected engine's public registry, never edit the owner's switches. */
final class SplitExtension extends BroadcastReceiver {
    private static final String HMG = "/data/hmgapi";
    private static final String NG = "/data/ngcore";
    private static final int EMBEDDED = 128;
    static boolean embedded() { return (mode & EMBEDDED) != 0; }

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

    // 1.0.151/1.0.181: bit 4 = HMG-API 훅 꺼짐/데몬 중지, bit 8 = 원작 분할 모듈, bit 16 = 미지원 화면, bit 32 = 분할 모듈 미설치, bit 64 = 모듈 꺼짐 또는 CustomSplit 앱 미설치.
    private static final int HOOKS_OFF = 4, OTHER_MODULE = 8, OTHER_SCREEN = 16, NO_MODULE = 32, APP_OR_MOD_OFF = 64;
    /** 설정 안내용: 0 이상 없음, 1 HMG-API 훅 꺼짐/중지, 2 원작 분할 모듈 설치됨, 3 미지원 화면 크기, 4 분할 위젯 미설치, 5 모듈 꺼짐 또는 CustomSplit 앱 미설치. */
    static int problem() {
        return (mode & HOOKS_OFF) != 0 ? 1
            : (mode & OTHER_MODULE) != 0 ? 2
            : (mode & OTHER_SCREEN) != 0 ? 3
            : (mode & NO_MODULE) != 0 ? 4
            : (mode & APP_OR_MOD_OFF) != 0 ? 5 : 0;
    }

    /**
     * HMG-API 훅이 이 프로세스에 실제로 들어왔는지: 1 들어옴, -1 안 들어옴, 0 모름(예전처럼 설치 정보만 믿는다).
     *
     * state.json 의 enabled 는 "켜 두었다"일 뿐이다. 펌웨어 훅 지도가 없거나(261103), "Check the map on this car"를
     * 안 했거나, 부팅 보호로 꺼지면 모듈은 전혀 돌지 않는데 홈은 자체 분할 칸까지 숨겨 아무 위젯도 안 나왔다.
     * 훅이 켜진 차에서는 HMG-API(hmgapi.hook.Live)가 모든 앱 프로세스에 STATE_CHANGED 수신기를 등록하므로 그것을 본다.
     * 훅은 zygote 에서만 켜지므로 프로세스마다 한 번이면 된다.
     */
    private static volatile int hooks;

    /** 분할 모듈이 직접 말을 걸어왔다(CallPopupHost) → 훅은 확실히 켜져 있다. */
    static void moduleSpoke(Context context) {
        if (hooks == 1 && hasPanel()) return;
        boolean needRefresh = hooks != 1 || !hasPanel();
        hooks = 1;
        if (needRefresh && context != null) refreshAsync(context);
    }

    /** 1.0.181: 부팅 직후 postAtFrontOfQueue 에서 hmgapi.hook.Live 가 아직 등록 전이라 hooks=-1 로 고정된 경우 재확인한다. */
    private static void reprobeHooksIfNeeded(final Context app) {
        if (hooks == 1) return;
        if (CallPopupHost.splitModuleLive() || CallPopupHost.hookSeen() || CallPopupHost.osdGuardMask() != 0) {
            hooks = 1;
            return;
        }
        if (app != null && Looper.myLooper() == Looper.getMainLooper()) {
            int seen = probeHooks(app);
            if (seen == 1) hooks = 1;
        }
    }

    private static int probeHooks(Context app) {
        try {
            java.lang.reflect.Field f = Class.forName("android.app.Application").getField("mLoadedApk");
            Object apk = f.get(app);
            f = apk.getClass().getDeclaredField("mReceivers");
            f.setAccessible(true);
            return judgeHooks((java.util.Map<?, ?>) f.get(apk));
        } catch (Exception | LinkageError unknown) {
            return 0;
        }
    }

    /** 우리 수신기도 못 찾으면 목록을 제대로 읽은 게 아니므로 0(모름). */
    static int judgeHooks(java.util.Map<?, ?> byContext) {
        if (byContext == null) return 0;
        boolean self = false;
        synchronized (byContext) {
            for (Object inner : byContext.values()) {
                if (!(inner instanceof java.util.Map)) continue;
                for (Object receiver : ((java.util.Map<?, ?>) inner).keySet()) {
                    String name = receiver == null ? "" : receiver.getClass().getName();
                    if (name.startsWith("hmgapi.")) return 1;
                    if (receiver instanceof SplitExtension) self = true;
                }
            }
        }
        return self ? -1 : 0;
    }
    static void listen(Runnable callback) { listener = callback; }
    static void forget(Runnable callback) { if (listener == callback) listener = null; }

    static void start(Context app) {
        SplitExtension receiver = new SplitExtension();
        // Both engines use hmgapi.hook.Live and the same broadcast, including ngcore 1.0.0.
        app.registerReceiver(receiver, new IntentFilter("hmgapi.intent.action.STATE_CHANGED"));
        IntentFilter packages = new IntentFilter();
        packages.addAction(Intent.ACTION_PACKAGE_ADDED);
        packages.addAction(Intent.ACTION_PACKAGE_REMOVED);
        packages.addAction(Intent.ACTION_PACKAGE_CHANGED);
        packages.addDataScheme("package");
        app.registerReceiver(receiver, packages);
        mode = detect(app);
        final Context home = app;
        // HMG-API 는 Application.onCreate 바로 뒤에 수신기를 등록한다 → 그 직후, 화면·서비스가 뜨기 전에 한 번 확인.
        MAIN.postAtFrontOfQueue(new Runnable() {
            @Override public void run() {
                if (hooks != 0) return;
                int seen = probeHooks(home);
                if (hooks == 0) hooks = seen;
                if (hooks != 0) apply(home, detect(home));
                android.util.Log.i("K8SplitExt", "hooks=" + hooks + " mode=" + mode + (hasPanel() ? " HMG widgets" : " own split panel")
                    + " problem=" + problem());
            }
        });
    }

    @Override public void onReceive(Context context, Intent intent) {
        if (intent == null) return;
        if (intent.getData() != null) {
            String name = intent.getData().getSchemeSpecificPart();
            if (!BAR.getPackageName().equals(name) && !PANEL.getPackageName().equals(name)) return;
            if (Intent.ACTION_PACKAGE_REMOVED.equals(intent.getAction())
                    && intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)) return;
        }
        refreshAsync(context);
    }

    static void refresh(Context context) {
        reprobeHooksIfNeeded(context);
        apply(context, detect(context));
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static Handler worker;

    private static synchronized Handler worker() {
        if (worker == null) {
            HandlerThread t = new HandlerThread("k8home-split-ext", android.os.Process.THREAD_PRIORITY_BACKGROUND);
            t.start();
            worker = new Handler(t.getLooper());
        }
        return worker;
    }

    /**
     * 1.0.142(렉 점검): 홈 복귀(onResume)·방송마다 UI 스레드에서 /data/hmgapi/public/state.json(최대 512KB) 읽기·JSON 해석,
     * 패키지 조회 바인더 2회, mod.json 읽기 2회를 했다(홈 복귀 애니메이션과 같은 프레임). 배경 스레드에서 살펴보고
     * 바뀐 경우에만 UI 스레드에서 반영한다(대부분은 바뀐 게 없어 UI 스레드 일이 없다).
     */
    static void refreshAsync(Context context) {
        final Context app = context.getApplicationContext();
        if (hooks != 1) {
            MAIN.post(new Runnable() {
                @Override public void run() {
                    int before = hooks;
                    reprobeHooksIfNeeded(app);
                    if (hooks == 1 && before != 1) {
                        worker().post(new Runnable() {
                            @Override public void run() {
                                final int next = detect(app);
                                if (next != mode) MAIN.post(new Runnable() { @Override public void run() { apply(app, next); } });
                            }
                        });
                    }
                }
            });
        }
        worker().post(new Runnable() {
            @Override public void run() {
                reprobeHooksIfNeeded(app);
                final int next = detect(app);
                if (next == mode) return;
                MAIN.post(new Runnable() {
                    @Override public void run() { apply(app, next); }
                });
            }
        });
    }

    private static void apply(Context context, int next) {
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

    /** 1.0.181: 우리 CustomSplit-k8.apk 는 versionName 이 "-k8" 로 끝난다(원작 Blackr 과 구분). */
    private static boolean isK8CustomSplitApp(Context context) {
        try {
            android.content.pm.PackageInfo pi = context.getPackageManager().getPackageInfo(PANEL.getPackageName(), 0);
            return pi != null && pi.versionName != null && pi.versionName.endsWith("-k8");
        } catch (PackageManager.NameNotFoundException | RuntimeException absent) {
            return false;
        }
    }

    private static boolean hasHmgApiInstalled() {
        return new java.io.File("/system/bin/hmgapid").exists();
    }

    private static boolean enabled(Context context, JSONObject mods, String id, JSONObject descriptor) {
        JSONObject mod = mods.optJSONObject(id);
        if (mod == null || !Boolean.TRUE.equals(mod.opt("enabled"))) return false;
        // The unmodified upstream packages share the IDs and settings activities.
        if (descriptor != null) {
            if (!id.equals(descriptor.optString("id")) || !descriptor.optString("name").startsWith("K8 ccNC ")) {
                return false;
            }
            if (mod.optString("version").equals(descriptor.optString("version"))) return true;
            // 1.0.181: 업데이트 직후 state.json 버전이 잠시 지연되어도 우리 CustomSplit-k8 앱과 모듈 하트비트가 살아 있으면 인정한다.
            return WIDGETS.equals(id) && (isK8CustomSplitApp(context) || CallPopupHost.splitModuleLive());
        }
        // 1.0.181: /data/hmgapi/mods 가 0700(권한 제한)으로 mod.json 을 못 읽는 환경에서는 CustomSplit-k8 앱/하트비트로 판별한다.
        return WIDGETS.equals(id) && (isK8CustomSplitApp(context) || CallPopupHost.splitModuleLive());
    }

    private static boolean isOn(JSONObject mods, String id) {
        JSONObject mod = mods.optJSONObject(id);
        return mod != null && Boolean.TRUE.equals(mod.opt("enabled"));
    }

    private static boolean isOther(JSONObject descriptor) {
        return descriptor != null && !descriptor.optString("name").startsWith("K8 ccNC ");
    }

    private static int detect(Context context) {
        boolean liveSpoke = CallPopupHost.splitModuleLive() || CallPopupHost.hookSeen() || CallPopupHost.osdGuardMask() != 0;
        if (liveSpoke && hooks != 1) hooks = 1;
        // Select one registry per read. A stale descriptor from the other engine must not win.
        boolean hmg = hasHmgApiInstalled();
        boolean ng = !hmg && new java.io.File(NG + "/lib/libdvm_ngcore.so").isFile();
        return (ng ? EMBEDDED : 0) | detectRegistry(context, ng ? NG : HMG, hmg || ng, liveSpoke);
    }

    private static int detectRegistry(Context context, String root, boolean installed, boolean liveSpoke) {
        JSONObject state = read(root + "/public/state.json");
        JSONObject mods = state == null ? null : state.optJSONObject("mods");
        if (mods == null) {
            // 1.0.181: state.json 이 아직 없어도 우리 분할 모듈이 직접 통신 중이고 CustomSplit-k8 이 살아 있으면 HMG 분할을 활성화한다.
            if (liveSpoke && available(context, PANEL) && isK8CustomSplitApp(context)) {
                return moduleScreen(context) ? 2 : OTHER_SCREEN;
            }
            // HMG-API 바이너리는 설치돼 있는데 state.json 이 없거나 데몬이 중지(stop)된 경우 원인을 설정에 알린다.
            if (installed && moduleScreen(context)) {
                return HOOKS_OFF;
            }
            return 0;
        }
        int found = 0;
        // 에뮬레이터에는 HMG-API 를 올릴 수 없다 → 시험용 state.json 의 emu_hooks 로 "켜진 차"를 흉내 낸다.
        boolean emuOn = state.optBoolean("emu_hooks") && NavBarService.isEmulator();
        if (available(context, BAR) && enabled(context, mods, THEME, read(root + "/mods/" + THEME + "/mod.json"))) found |= 1;
        boolean panelAvail = available(context, PANEL);
        JSONObject widget = mods.has(WIDGETS) ? read(root + "/mods/" + WIDGETS + "/mod.json") : null;
        boolean panelModOn = enabled(context, mods, WIDGETS, widget);
        if (panelAvail && panelModOn) found |= 2;
        else if (isOn(mods, WIDGETS) && isOther(widget)) found |= OTHER_MODULE;
        // 1.0.159: 위젯이 빠진 채 테마 분할만 나오는데 이유를 알 수 없었다. 훅이 켜진 차에서만 알린다(꺼진 차·HMG 를 안 쓰는 차는 해당 없음).
        else if ((hooks == 1 || emuOn) && !mods.has(WIDGETS) && moduleScreen(context)) found |= NO_MODULE;
        // 1.0.181: 모듈은 설치돼 있으나 꺼져 있거나 CustomSplit 앱이 미설치/비활성화되어 예전 테마 분할로 빠진 경우 원인을 알린다.
        else if ((hooks == 1 || emuOn) && mods.has(WIDGETS) && !isOther(widget) && moduleScreen(context)) found |= APP_OR_MOD_OFF;
        boolean off = hooks == -1 && !emuOn && !liveSpoke;
        if (off && (found & 3) != 0) found = (found & 2) != 0 ? HOOKS_OFF : 0;
        // 1.0.152: 분할 모듈은 1920x720·240dpi 에서만 위젯을 올린다(tools/k8_split/overlay.py 의 PanelHeightLease).
        // 8인치 차에서는 훅이 켜져 있어도 순정 분할만 나오므로 테마 분할을 쓴다.
        if ((found & 2) != 0 && !moduleScreen(context)) found = (found & ~2) | OTHER_SCREEN;
        return found;
    }

    /** 화면 크기를 못 읽으면 예전처럼 모듈을 믿는다. */
    private static boolean moduleScreen(Context context) {
        try {
            android.util.DisplayMetrics m = new android.util.DisplayMetrics();
            ((android.view.WindowManager) context.getSystemService(Context.WINDOW_SERVICE)).getDefaultDisplay().getRealMetrics(m);
            return m.widthPixels == 1920 && m.heightPixels == 720 && m.densityDpi == 240;
        } catch (RuntimeException unknown) {
            return true;
        }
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
