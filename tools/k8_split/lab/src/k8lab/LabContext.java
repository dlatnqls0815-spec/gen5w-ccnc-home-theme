package k8lab;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.pm.PackageManager;
import android.content.res.Resources;

/** Context the module code runs with in the lab: vehicle window types, stock ids, stock packages. */
public final class LabContext extends ContextWrapper {
    private final MappedWM wm;
    private final LabRes res;
    private final LabPM pm = new LabPM();
    public LabContext(Context base) {
        super(base);
        wm = new MappedWM((android.view.WindowManager) base.getSystemService(WINDOW_SERVICE));
        res = new LabRes(base.getResources());
    }
    @Override public Object getSystemService(String name) { return WINDOW_SERVICE.equals(name) ? wm : super.getSystemService(name); }
    @Override public Context getApplicationContext() { return this; }
    @Override public Resources getResources() { return res; }
    @Override public PackageManager getPackageManager() { return pm; }
}
