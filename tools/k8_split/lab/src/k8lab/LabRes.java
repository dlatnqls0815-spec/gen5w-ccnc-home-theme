package k8lab;

import android.content.res.Configuration;
import android.content.res.Resources;
import java.util.HashMap;
import java.util.Map;

/** Resources that also know the stock names the module looks up (K8 framework / split / voice app ids). */
public final class LabRes extends Resources {
    public static volatile int nightMode = 0; // 0 follow, 1 day, 2 night
    private static final Map<String, Integer> IDS = new HashMap<String, Integer>();
    private static final Map<Integer, String> NAMES = new HashMap<Integer, String>();
    private static final Map<Integer, String> STRINGS = new HashMap<Integer, String>();
    private static int next = 0x7e000001;

    public static synchronized int id(String pkg, String type, String name) {
        String key = pkg + ":" + type + "/" + name;
        Integer v = IDS.get(key);
        if (v == null) { v = next++; IDS.put(key, v); NAMES.put(v, name); }
        return v;
    }
    public static synchronized int string(String name, String text) {
        int v = id("android", "string", name);
        STRINGS.put(v, text);
        return v;
    }

    public LabRes(Resources base) { super(base.getAssets(), base.getDisplayMetrics(), base.getConfiguration()); }

    @Override public int getIdentifier(String name, String type, String pkg) {
        synchronized (LabRes.class) {
            Integer v = IDS.get(pkg + ":" + type + "/" + name);
            if (v != null) return v;
        }
        return super.getIdentifier(name, type, pkg);
    }
    @Override public String getResourceEntryName(int id) {
        synchronized (LabRes.class) { String n = NAMES.get(id); if (n != null) return n; }
        return super.getResourceEntryName(id);
    }
    @Override public String getString(int id) {
        synchronized (LabRes.class) { String s = STRINGS.get(id); if (s != null) return s; }
        return super.getString(id);
    }
    @Override public CharSequence getText(int id) {
        synchronized (LabRes.class) { String s = STRINGS.get(id); if (s != null) return s; }
        return super.getText(id);
    }
    @Override public Configuration getConfiguration() {
        Configuration c = new Configuration(super.getConfiguration());
        if (nightMode != 0) c.uiMode = (c.uiMode & ~Configuration.UI_MODE_NIGHT_MASK)
            | (nightMode == 2 ? Configuration.UI_MODE_NIGHT_YES : Configuration.UI_MODE_NIGHT_NO);
        return c;
    }
}
