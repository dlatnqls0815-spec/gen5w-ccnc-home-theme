package io.github.k8home;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.ParcelFileDescriptor;
import java.io.File;
import java.io.FileNotFoundException;

/** 1.0.34: split widget frames (616x531) are too large for one KitKat Messenger parcel.
 *  The widget writes a PNG and sends only its URI; this serves it read-only to the split hosts. */
public final class SplitFrames extends ContentProvider {
    static final String AUTHORITY = "io.github.k8home.splitframes";

    static File file(java.io.File cache, String page) { return new File(cache, "split-frame-" + page + ".png"); }
    static Uri uri(String page, long seq) { return uri(page, seq, false); }
    static Uri uri(String page, long seq, boolean jpeg) {
        return Uri.parse("content://" + AUTHORITY + "/" + page + "/" + seq + (jpeg ? ".jpg" : ".png"));
    }

    static boolean trusted(android.content.Context c, int uid) {
        if (uid == android.os.Process.myUid()) return true;
        String[] callers = c.getPackageManager().getPackagesForUid(uid);
        if (callers != null) for (String name : callers) {
            if ("com.mobis.splitscreen.right".equals(name) || "kr.blackr.customsplit".equals(name)
                    || (EmuStock.on() && "io.github.k8widgettest".equals(name))) return true;
        }
        return false;
    }

    @Override public boolean onCreate() { return true; }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (!"r".equals(mode) || !trusted(getContext(), Binder.getCallingUid())) throw new FileNotFoundException();
        java.util.List<String> parts = uri.getPathSegments();
        if (parts.size() != 2 || !parts.get(0).matches("[a-z]{1,16}")) throw new FileNotFoundException();
        return ParcelFileDescriptor.open(file(getContext().getCacheDir(), parts.get(0)), ParcelFileDescriptor.MODE_READ_ONLY);
    }
    @Override public String getType(Uri uri) {
        String last = uri == null ? null : uri.getLastPathSegment();
        return last != null && last.endsWith(".jpg") ? "image/jpeg" : "image/png";
    }
    @Override public Cursor query(Uri u, String[] p, String s, String[] a, String o) { return null; }
    @Override public Uri insert(Uri u, ContentValues v) { return null; }
    @Override public int delete(Uri u, String s, String[] a) { return 0; }
    @Override public int update(Uri u, ContentValues v, String s, String[] a) { return 0; }
}
