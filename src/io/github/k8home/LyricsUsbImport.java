package io.github.k8home;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.widget.Toast;
import org.json.JSONObject;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileReader;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * PC 의 tools/lyrics_usb.cjs 가 USB 에 써 둔 가사(K8Home/lyrics, K8Home/lyrics-usb.json)를 차 안으로 들여온다.
 * USB 가 꽂히면(MEDIA_MOUNTED)·서비스 시작 때·1분마다 살펴보고, lyrics-usb.json 의 id 가 지난번과 다를 때만 가져온다.
 */
final class LyricsUsbImport {
    private static final String TAG = "K8LyricsUsb";
    private static final ExecutorService worker = Executors.newSingleThreadExecutor();
    private static final String[] ROOTS = {
        "/storage/usb0", "/storage/usb1", "/storage/usb2",
        "/mnt/media_rw/usb0", "/mnt/media_rw/usb1", "/mnt/media_rw/usb2",
    };
    private static volatile boolean busy;

    private LyricsUsbImport() { }

    /** 바로 반환하고 뒤에서 살펴본다. 여러 번 불러도 한 번에 하나만 돈다. */
    static void check(Context context) {
        if (busy) return;
        final Context app = context.getApplicationContext();
        worker.execute(new Runnable() {
            @Override public void run() {
                if (busy) return;
                busy = true;
                try {
                    scan(app);
                } catch (Throwable t) {
                    Log.w(TAG, "usb lyrics scan failed", t);
                } finally {
                    busy = false;
                }
            }
        });
    }

    private static Set<String> roots() {
        Set<String> out = new LinkedHashSet<String>();
        try {
            BufferedReader in = new BufferedReader(new FileReader("/proc/mounts"));
            try {
                for (String line; (line = in.readLine()) != null; ) {
                    String[] f = line.split(" ");
                    if (f.length > 1 && f[1].toLowerCase(java.util.Locale.ROOT).contains("usb")) out.add(f[1]);
                }
            } finally {
                in.close();
            }
        } catch (Exception ignored) { }
        for (String r : ROOTS) out.add(r);
        return out;
    }

    private static void scan(Context app) {
        SharedPreferences prefs = app.getSharedPreferences("lyrics_usb", Context.MODE_PRIVATE);
        for (String root : roots()) {
            File manifest = new File(root, "K8Home/lyrics-usb.json");
            if (!manifest.isFile()) continue;
            String id;
            try {
                FileInputStream in = new FileInputStream(manifest);
                byte[] buf = new byte[4096];
                int n;
                try { n = in.read(buf); } finally { in.close(); }
                id = String.valueOf(new JSONObject(new String(buf, 0, Math.max(n, 0), "UTF-8")).optLong("id"));
            } catch (Exception failure) {
                Log.w(TAG, "manifest unreadable at " + root + ": " + failure);
                continue;
            }
            if (id.equals(prefs.getString("id", ""))) continue;   // 이미 가져온 USB(1.0.11: 다른 포트의 새 USB 는 계속 본다)
            File dir = new File(root, "K8Home/lyrics");
            Log.i(TAG, "importing lyrics from " + dir + " id=" + id);
            final int added = LyricsPrefetch.get(app).importUsb(dir);
            if (added < 0) {
                Log.w(TAG, "lyrics folder unreadable: " + dir);
                continue;   // 같은 USB 의 다른 경로(/mnt/media_rw)로 다시
            }
            prefs.edit().putString("id", id).putLong("at", System.currentTimeMillis()).putInt("added", added).apply();
            Log.i(TAG, "imported " + added + " songs from " + root);
            final Context ctx = app;
            new Handler(Looper.getMainLooper()).post(new Runnable() {
                @Override public void run() {
                    Toast.makeText(ctx, added > 0 ? "USB 가사 " + added + "곡을 가져왔어요" : "USB 가사: 새로 넣을 곡이 없어요",
                        Toast.LENGTH_LONG).show();
                }
            });
            return;
        }
    }
}
