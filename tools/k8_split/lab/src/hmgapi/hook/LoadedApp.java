package hmgapi.hook;

/** Emulator lab only. */
public final class LoadedApp {
    public String packageName;
    public ClassLoader classLoader;
    public android.content.Context context;
    public LoadedApp() {}
    public LoadedApp(String p, android.content.Context c) { packageName = p; context = c; classLoader = c.getClassLoader(); }
}
