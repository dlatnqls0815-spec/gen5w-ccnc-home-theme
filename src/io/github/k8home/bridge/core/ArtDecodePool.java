package io.github.k8home.bridge.core;

import android.content.ComponentCallbacks2;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.util.LruCache;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * Decode once per cover on a background-priority thread.
 * Views may still own evicted bitmaps, so never recycle them here.
 * Use {@link #shared()} inside k8home so Stage, SplitHost, and HMG widget share one 4 MiB cache.
 */
public final class ArtDecodePool {
    public interface Callback { void onDecoded(String hash, Bitmap bitmap); }

    private static final int SHARED_MAX_BYTES = 4 * 1024 * 1024;
    private static final int MAX_QUEUED_JOBS = 40;
    private static volatile ArtDecodePool sharedInstance;

    public static ArtDecodePool shared() {
        ArtDecodePool inst = sharedInstance;
        if (inst != null) return inst;
        synchronized (ArtDecodePool.class) {
            if (sharedInstance == null) {
                sharedInstance = new ArtDecodePool(SHARED_MAX_BYTES, true);
            }
            return sharedInstance;
        }
    }

    /** Called from K8App.onTrimMemory(). Clears cached bitmaps under memory pressure. */
    public static void trimShared(int level) {
        ArtDecodePool inst = sharedInstance;
        if (inst == null || level < ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE) return;
        inst.trim();
    }

    private final boolean shared;
    private final Handler main = new Handler(Looper.getMainLooper());
    // Keep the sampled palette and the bitmap in the same entry. Eviction/trim applies to both.
    private static final class Cover {
        final Bitmap bitmap;
        final int palette;
        Cover(Bitmap bitmap) {
            this.bitmap = bitmap;
            int sampled;
            try { sampled = VinylPalette.sample(bitmap); }
            catch (RuntimeException ignored) { sampled = VinylPalette.DEFAULT; }
            palette = sampled;
        }
    }
    private final LruCache<String, Cover> cache;
    private final Map<String, Set<Callback>> pending = new HashMap<String, Set<Callback>>();
    private final LinkedBlockingQueue<Runnable> queue = new LinkedBlockingQueue<Runnable>();
    private final ThreadPoolExecutor worker = new ThreadPoolExecutor(1, 1, 0L, TimeUnit.SECONDS,
            queue, new ThreadFactory() {
                public Thread newThread(final Runnable task) {
                    return new Thread(new Runnable() {
                        @Override public void run() {
                            try { Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND); }
                            catch (RuntimeException ignored) { }
                            task.run();
                        }
                    }, "art-decode");
                }
            });

    private static final class DecodeJob implements Runnable {
        final String hash;
        final Runnable action;
        DecodeJob(String hash, Runnable action) {
            this.hash = hash;
            this.action = action;
        }
        @Override public void run() { action.run(); }
    }

    public ArtDecodePool(int maxBytes) {
        this(maxBytes, false);
    }

    private ArtDecodePool(int maxBytes, boolean shared) {
        this.shared = shared;
        cache = new LruCache<String, Cover>(maxBytes) {
            @Override protected int sizeOf(String hash, Cover cover) {
                return cover.bitmap.getByteCount();
            }
        };
    }

    public Bitmap getCached(String hash) {
        Cover cover = hash == null ? null : cache.get(hash);
        return cover == null ? null : cover.bitmap;
    }

    public int paletteFor(String hash) {
        Cover cover = hash == null ? null : cache.get(hash);
        return cover == null ? VinylPalette.DEFAULT : cover.palette;
    }

    public synchronized void decodeAsync(final String hash, final byte[] jpeg, Callback callback) {
        if (worker.isShutdown() || hash == null || hash.isEmpty()) return;
        Set<Callback> existing = pending.get(hash);
        if (existing != null) {
            if (callback != null) existing.add(callback);
            return;
        }
        Bitmap hit = getCached(hash);
        if (hit == null && (jpeg == null || jpeg.length == 0)) return;
        final Set<Callback> targets = new LinkedHashSet<Callback>();
        if (callback != null) targets.add(callback);
        pending.put(hash, targets);
        if (hit != null) {
            deliver(hash, targets, hit);
            return;
        }
        // Keep queue bounded so visible covers never stall behind off-screen backlog.
        while (queue.size() >= MAX_QUEUED_JOBS) {
            Runnable dropped = queue.poll();
            if (dropped instanceof DecodeJob) {
                pending.remove(((DecodeJob) dropped).hash);
            }
        }
        worker.execute(new DecodeJob(hash, new Runnable() {
            public void run() {
                Bitmap bitmap = decode(jpeg);
                Cover cover = bitmap == null ? null : new Cover(bitmap);
                synchronized (ArtDecodePool.this) {
                    if (pending.get(hash) != targets) return;
                    if (bitmap == null) {
                        pending.remove(hash);
                        return;
                    }
                    cache.put(hash, cover);
                    deliver(hash, targets, bitmap);
                }
            }
        }));
    }

    /** Detaches a single view's callback without disturbing other views sharing this pool. */
    public synchronized void cancelCallback(Callback callback) {
        if (callback == null) return;
        Iterator<Map.Entry<String, Set<Callback>>> it = pending.entrySet().iterator();
        while (it.hasNext()) {
            Set<Callback> set = it.next().getValue();
            set.remove(callback);
        }
    }

    private void deliver(final String hash, final Set<Callback> targets, final Bitmap bitmap) {
        main.post(new Runnable() {
            public void run() {
                Set<Callback> snapshot;
                synchronized (ArtDecodePool.this) {
                    if (pending.get(hash) != targets) return;
                    pending.remove(hash);
                    snapshot = new LinkedHashSet<Callback>(targets);
                }
                for (Callback callback : snapshot) callback.onDecoded(hash, bitmap);
            }
        });
    }

    private static Bitmap decode(byte[] jpeg) {
        try {
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, options);
            if (options.outWidth <= 0 || options.outHeight <= 0) return null;
            int edge = Math.max(options.outWidth, options.outHeight);
            options.inSampleSize = 1;
            while (edge / options.inSampleSize > 256) options.inSampleSize *= 2;
            options.inJustDecodeBounds = false;
            options.inPreferredConfig = Bitmap.Config.RGB_565;
            return BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, options);
        } catch (RuntimeException | OutOfMemoryError ignored) {
            return null;
        }
    }

    /** Memory pressure: forget finished covers only. Running decodes still reach their views. */
    public void trim() { cache.evictAll(); }

    public synchronized void clear() {
        if (shared) {
            cache.evictAll();
            return;
        }
        pending.clear();
        queue.clear();
        main.removeCallbacksAndMessages(null);
        cache.evictAll();
    }

    public synchronized void shutdown() {
        if (shared) return;
        worker.shutdownNow();
        clear();
    }
}
