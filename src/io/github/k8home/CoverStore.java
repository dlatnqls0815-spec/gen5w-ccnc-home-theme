package io.github.k8home;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 1.0.142: 앨범 표지 통합 관리. 홈(HomeActivity)·하단바와 분할 칸(NavBarService)·모서리(CornerService)의 MediaCoverController 가
 * 이 하나를 같이 쓴다(메인 스레드에서만 부른다).
 *  - 메모리: 최근 확정 표지 10곡(전엔 화면마다 6곡씩 따로). 한 화면이 표지를 찾으면 같은 곡을 보는 다른 화면에 바로 알린다
 *    (내비에서 찾은 표지가 홈으로 돌아오자마자 보임).
 *  - 디스크: 최근 24곡(앱 캐시 cover-store-v1). 시동 직후 첫 곡을 이 목록과 대조해(정확히 같은 곡 → 가수만 빈 유일한 후보)
 *    바로 복원한다. 블루투스는 기존 블루투스 표지 저장(bt-cover-v2) 파일을 그대로 가리킨다(두 번 저장하지 않음).
 *  - 어느 곡 표지인지 판단은 CoverIndex(PC 시험)가 한다.
 */
final class CoverStore {
    interface Listener {
        /** 다른 화면이 이 곡의 표지를 확정했거나 디스크에서 복원됐다. */
        void coverAvailable(String source, String title, String artist, String image);
    }

    private static final String TAG = "K8HomeCover";
    private static final String PREFIX = "data:image/jpeg;base64,";
    private static final int MEMORY = 8, MEMORY_MAX_CHARS = 1024 * 1024, DISK = 24;
    private static final long MAX_FILE = 512 * 1024;
    private static CoverStore instance;

    static synchronized CoverStore get(Context context) {
        if (instance == null) instance = new CoverStore(context.getApplicationContext());
        return instance;
    }

    private final Context app;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Handler disk;
    private final CoverIndex memory = new CoverIndex(MEMORY, MEMORY_MAX_CHARS);
    /** 디스크 목록: image 칸에 파일 경로를 둔다. diskLock 안에서만. */
    private final CoverIndex diskIndex = new CoverIndex(DISK);
    private final Object diskLock = new Object();
    private volatile boolean diskLoaded;
    private final List<Listener> listeners = new ArrayList<Listener>();
    private final java.util.Set<String> loading = new java.util.HashSet<String>();

    private CoverStore(Context app) {
        this.app = app;
        this.disk = new Handler(CoverWork.saveLooper());
        disk.post(new Runnable() {
            @Override public void run() { loadIndex(); }
        });
    }

    void addListener(Listener l) { if (l != null && !listeners.contains(l)) listeners.add(l); }
    void removeListener(Listener l) { listeners.remove(l); }

    static void trimMemory(final int level) {
        final CoverStore store;
        synchronized (CoverStore.class) { store = instance; }
        if (store == null) return;
        final int keep = level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL ? 1
            : level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW ? 2 : 4;
        store.main.post(new Runnable() {
            @Override public void run() { store.memory.trimTo(keep); }
        });
    }

    /**
     * 메모리에서 바로 찾는다. 없고 디스크에 있으면 읽어서 coverAvailable 로 알린다(그동안 null).
     */
    String find(String source, String title, String artist) {
        long now = android.os.SystemClock.uptimeMillis();
        CoverIndex.Entry hit = memory.find(source, title, artist, now);
        if (hit != null) return hit.image;
        if (!diskLoaded) {
            // 첫 실행 직후: 목록을 다 읽은 뒤 한 번 더 찾는다.
            final String s = source, t = title, a = artist;
            disk.post(new Runnable() {
                @Override public void run() { loadFromDisk(s, t, a); }
            });
            return null;
        }
        final String s = source, t = title, a = artist;
        String path;
        synchronized (diskLock) {
            CoverIndex.Entry e = diskIndex.find(s, t, a, now);
            path = e == null ? null : e.image;
        }
        if (path != null) {
            disk.post(new Runnable() {
                @Override public void run() { loadFromDisk(s, t, a); }
            });
        }
        return null;
    }

    /**
     * 확정 표지를 기록하고 같은 곡을 보는 다른 화면에 알린다. persist: 디스크에도 남김(블루투스는 noteBluetoothSaved 로 따로).
     */
    void put(String source, String title, String artist, String image, int rawHash, boolean persist, Listener from) {
        if (image == null || image.isEmpty()) return;
        long now = android.os.SystemClock.uptimeMillis();
        boolean added = memory.put(source, title, artist, image, rawHash, now);
        if (!added) return;
        for (Listener l : new ArrayList<Listener>(listeners)) {
            if (l != from) l.coverAvailable(source, title, artist, image);
        }
        if (persist && image.startsWith(PREFIX)) save(source, title, artist, image, rawHash, null);
    }

    /** 다른 곡이 같은 방송 표지를 가져갔다: 앞 곡 기억(메모리·디스크)에서 뺀다. */
    void dropIfHash(final String source, final String title, final String artist, final int rawHash) {
        if (rawHash == 0) return;
        if (memory.dropIfHash(source, title, artist, rawHash)) Log.i(TAG, "store: orphan art moved off " + title);
        disk.post(new Runnable() {
            @Override public void run() {
                synchronized (diskLock) {
                    if (diskIndex.dropIfHash(source, title, artist, rawHash)) writeIndexLocked();
                }
            }
        });
    }

    /** BluetoothCoverArt 가 곡과 확실히 맞춘 표지를 자기 캐시에 저장했다(저장 스레드에서 부름): 그 파일을 목록에 올린다. */
    static void noteBluetoothSaved(String track, File file) {
        CoverStore store;
        synchronized (CoverStore.class) { store = instance; }
        if (store == null || track == null || file == null) return;
        int nl = track.indexOf('\n');
        String title = nl < 0 ? track : track.substring(0, nl);
        String artist = nl < 0 ? "" : track.substring(nl + 1);
        store.save("bt", title, artist, null, 0, file);
    }

    // ── 디스크(저장 스레드) ──

    private File dir() { return new File(app.getFilesDir(), "cover-store-v1"); }
    private File legacyCacheDir() { return new File(app.getCacheDir(), "cover-store-v1"); }

    private void loadIndex() {
        synchronized (diskLock) {
            try {
                File f = new File(dir(), "index.json");
                boolean migrated = false;
                if (!f.isFile()) {
                    File old = new File(legacyCacheDir(), "index.json");
                    if (old.isFile()) { f = old; migrated = true; }
                }
                if (f.isFile() && f.length() < 256 * 1024) {
                    JSONArray arr = new JSONArray(new String(readAll(f), "UTF-8"));
                    // 오래된 것부터 넣어 최근 것이 LRU 뒤쪽(오래 남음)에 오게 한다.
                    for (int i = arr.length() - 1; i >= 0; i--) {
                        JSONObject o = arr.optJSONObject(i);
                        if (o == null) continue;
                        String path = o.optString("f", "");
                        if (path.isEmpty() || !new File(path).isFile()) continue;
                        diskIndex.put(o.optString("s"), o.optString("t"), o.optString("a"), path, o.optInt("h", 0), o.optLong("u", 0));
                    }
                    if (migrated && diskIndex.size() > 0) {
                        File d = dir();
                        if (d.isDirectory() || d.mkdirs()) writeIndexLocked();
                    }
                }
            } catch (Exception broken) {
                Log.w(TAG, "cover index unreadable: " + broken);
            }
            diskLoaded = true;
            Log.i(TAG, "cover store: " + diskIndex.size() + " saved covers");
        }
    }

    private void loadFromDisk(final String source, final String title, final String artist) {
        String path;
        final String loadKey = CoverIndex.key(source, title, artist);
        synchronized (diskLock) {
            CoverIndex.Entry e = diskIndex.find(source, title, artist, System.currentTimeMillis());
            path = e == null ? null : e.image;
            if (path == null || !loading.add(loadKey)) return;
        }
        String image = "";
        try {
            File f = new File(path);
            if (f.isFile() && f.length() > 0 && f.length() <= MAX_FILE) {
                image = PREFIX + Base64.encodeToString(readAll(f), Base64.NO_WRAP);
            }
        } catch (Exception failed) {
            image = "";
        }
        synchronized (diskLock) { loading.remove(loadKey); }
        if (image.isEmpty()) return;
        final String found = image;
        main.post(new Runnable() {
            @Override public void run() {
                long now = android.os.SystemClock.uptimeMillis();
                if (memory.find(source, title, artist, now) == null) memory.put(source, title, artist, found, 0, now);
                Log.i(TAG, "cover store: restored " + source + " '" + title + "'");
                for (Listener l : new ArrayList<Listener>(listeners)) l.coverAvailable(source, title, artist, found);
            }
        });
    }

    private void save(final String source, final String title, final String artist, final String image,
            final int rawHash, final File existing) {
        disk.post(new Runnable() {
            @Override public void run() {
                synchronized (diskLock) {
                    try {
                        File d = dir();
                        if (!d.isDirectory() && !d.mkdirs()) return;
                        String path;
                        if (existing != null) {
                            path = existing.getAbsolutePath();
                        } else {
                            File file = new File(d, name(CoverIndex.key(source, title, artist)) + ".jpg");
                            File temp = new File(d, file.getName() + ".tmp");
                            FileOutputStream out = new FileOutputStream(temp);
                            try {
                                out.write(Base64.decode(image.substring(PREFIX.length()), Base64.NO_WRAP));
                            } finally {
                                out.close();
                            }
                            if (file.exists()) file.delete();
                            if (!temp.renameTo(file)) { temp.delete(); return; }
                            path = file.getAbsolutePath();
                        }
                        diskIndex.put(source, title, artist, path, rawHash, System.currentTimeMillis());
                        prune(d);
                        writeIndexLocked();
                    } catch (Exception failed) {
                        Log.w(TAG, "cover store write failed", failed);
                    }
                }
            }
        });
    }

    /** 목록에서 빠진 우리 파일은 지운다(블루투스 파일은 블루투스 캐시가 관리). */
    private void prune(File d) {
        java.util.Set<String> keep = new java.util.HashSet<String>();
        for (CoverIndex.Entry e : diskIndex.snapshot()) keep.add(e.image);
        File[] files = d.listFiles();
        if (files == null) return;
        for (File f : files) {
            if (f.getName().endsWith(".jpg") && !keep.contains(f.getAbsolutePath())) f.delete();
        }
    }

    private void writeIndexLocked() {
        try {
            JSONArray arr = new JSONArray();
            List<CoverIndex.Entry> all = diskIndex.snapshot();
            for (int i = all.size() - 1; i >= 0; i--) {   // 최근 것 먼저
                CoverIndex.Entry e = all.get(i);
                JSONObject o = new JSONObject();
                o.put("s", e.source);
                o.put("t", e.title);
                o.put("a", e.artist);
                o.put("f", e.image);
                o.put("h", e.rawHash);
                o.put("u", e.usedAt);
                arr.put(o);
            }
            File d = dir();
            File f = new File(d, "index.json"), temp = new File(d, "index.json.tmp");
            FileOutputStream out = new FileOutputStream(temp);
            try {
                out.write(arr.toString().getBytes("UTF-8"));
            } finally {
                out.close();
            }
            if (f.exists()) f.delete();
            if (!temp.renameTo(f)) temp.delete();
        } catch (Exception failed) {
            Log.w(TAG, "cover index write failed", failed);
        }
    }

    private static String name(String key) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(key.getBytes("UTF-8"));
            StringBuilder hex = new StringBuilder();
            for (int i = 0; i < 16; i++) hex.append(String.format(Locale.ROOT, "%02x", hash[i] & 0xff));
            return hex.toString();
        } catch (Exception unavailable) {
            return Integer.toHexString(key.hashCode()) + "-" + key.length();
        }
    }

    private static byte[] readAll(File f) throws java.io.IOException {
        FileInputStream in = new FileInputStream(f);
        try {
            byte[] data = new byte[(int) f.length()];
            int at = 0;
            while (at < data.length) {
                int n = in.read(data, at, data.length - at);
                if (n < 0) break;
                at += n;
            }
            return data;
        } finally {
            in.close();
        }
    }
}
