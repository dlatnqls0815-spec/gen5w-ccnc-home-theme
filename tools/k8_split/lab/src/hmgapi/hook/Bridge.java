package hmgapi.hook;

import java.lang.reflect.Member;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** Emulator lab only: records hooks; the lab calls them where the real method would run. */
public class Bridge {
    public static final class Entry {
        public final Member member; public final MethodHook hook; public final String tag;
        Entry(Member m, MethodHook h, String t) { member = m; hook = h; tag = t; }
    }
    public static volatile String tag = "zygote";
    public static final List<Entry> HOOKS = new CopyOnWriteArrayList<Entry>();

    public static void hookMethod(Member m, MethodHook h) {
        HOOKS.add(new Entry(m, h, tag));
        android.util.Log.i("K8LAB", "hook [" + tag + "] " + m.getDeclaringClass().getName() + "." + m.getName());
    }

    /** Method names whose hooks do not fire (a hook that never lands in the car). */
    public static volatile String broken = "";

    private static boolean match(Entry e, String tagFilter, Class<?> cls, String name, int argc) {
        if (("," + broken + ",").contains("," + name + ",")) return false;
        if (tagFilter != null && !tagFilter.equals(e.tag)) return false;
        if (!e.member.getName().equals(name) || e.member.getDeclaringClass() != cls) return false;
        Class<?>[] p = e.member instanceof java.lang.reflect.Method ? ((java.lang.reflect.Method) e.member).getParameterTypes()
            : ((java.lang.reflect.Constructor<?>) e.member).getParameterTypes();
        return p.length == argc;
    }

    public static int count(String tagFilter, Class<?> cls, String name, int argc) {
        int n = 0;
        for (Entry e : HOOKS) if (match(e, tagFilter, cls, name, argc)) n++;
        return n;
    }

    /** Before hooks in order; stops at the first that sets a result (like the real framework). */
    public static MethodHook.Param before(String tagFilter, Class<?> cls, String name, Object self, Object... args) {
        MethodHook.Param p = new MethodHook.Param();
        p.thisObject = self; p.args = args;
        for (Entry e : HOOKS) {
            if (!match(e, tagFilter, cls, name, args.length)) continue;
            try { e.hook.beforeHookedMethod(p); } catch (Throwable t) { android.util.Log.w("K8LAB", "before hook threw " + t); }
            if (p.returnEarly) break;
        }
        return p;
    }

    public static MethodHook.Param after(String tagFilter, Class<?> cls, String name, Object self, Object result, Object... args) {
        MethodHook.Param p = new MethodHook.Param();
        p.thisObject = self; p.args = args; p.result = result;
        for (Entry e : HOOKS) {
            if (!match(e, tagFilter, cls, name, args.length)) continue;
            try { e.hook.afterHookedMethod(p); } catch (Throwable t) { android.util.Log.w("K8LAB", "after hook threw " + t); }
        }
        return p;
    }
}
