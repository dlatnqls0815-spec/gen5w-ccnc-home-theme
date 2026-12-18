package hmgapi.hook;

/** Emulator lab only: the module switch can be flipped by the lab. */
public class ModContext {
    public static volatile boolean ENABLED = true;
    public boolean enabled() { return ENABLED; }
    public void log(String s) { android.util.Log.i("K8LAB", "mod.log " + s); }
}
