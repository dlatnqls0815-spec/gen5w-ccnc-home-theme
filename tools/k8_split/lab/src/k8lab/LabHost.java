package k8lab;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.ResultReceiver;
import android.os.SystemClock;

/**
 * Lab copy of the two K8 home (CallPopupHost) methods the notice code uses, without the caller checks
 * (the lab is one app; the real checks are covered by the home's own build and the car).
 */
public final class LabHost extends ContentProvider {
    private static ResultReceiver host;
    private static long hostAt;
    @Override public boolean onCreate() { return true; }
    @Override public Bundle call(String method, String arg, Bundle extras) {
        if ("notice_host_register".equals(method)) {
            synchronized (LabHost.class) { host = extras == null ? null : (ResultReceiver) extras.getParcelable("host"); hostAt = SystemClock.elapsedRealtime(); }
            return new Bundle();
        }
        if ("stock_notice_host".equals(method)) {
            Bundle out = new Bundle();
            synchronized (LabHost.class) {
                long now = SystemClock.elapsedRealtime();
                if (host != null && now - hostAt <= 2500) out.putParcelable("host", host);
            }
            return out;
        }
        return null;
    }
    @Override public Cursor query(Uri u, String[] p, String s, String[] a, String o) { return null; }
    @Override public String getType(Uri u) { return null; }
    @Override public Uri insert(Uri u, ContentValues v) { return null; }
    @Override public int delete(Uri u, String s, String[] a) { return 0; }
    @Override public int update(Uri u, ContentValues v, String s, String[] a) { return 0; }
}
