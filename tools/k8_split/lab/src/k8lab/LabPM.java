package k8lab;

import android.content.pm.ApplicationInfo;

/** Every stock package "exists" and runs as this lab app's uid (the lab is one process). */
public final class LabPM extends android.test.mock.MockPackageManager {
    @Override public ApplicationInfo getApplicationInfo(String packageName, int flags) {
        ApplicationInfo a = new ApplicationInfo();
        a.packageName = packageName; a.uid = android.os.Process.myUid();
        return a;
    }
    @Override public android.content.Intent getLaunchIntentForPackage(String packageName) { return null; }
}
