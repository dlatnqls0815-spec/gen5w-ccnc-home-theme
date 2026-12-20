package dev.neev.ccnc_media;

/** K8: replaces the upstream empty stub. Logs each key only when its value changes. */
final class Diagnostic {
    private static final java.util.Map<String,String> last = new java.util.HashMap<String,String>();
    private Diagnostic() {}
    static void set(String key, String value) {
        synchronized (last) {
            String v = String.valueOf(value);
            if (v.equals(last.get(key))) return;
            last.put(key, v);
        }
        android.util.Log.i("K8Bar", key + "=" + value);
    }
}
