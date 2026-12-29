package io.github.k8home.bridge.core;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** Decode once per cover. Views may still own evicted bitmaps, so never recycle them here. */
public final class ArtDecodePool {
    public interface Callback { void onDecoded(String hash, Bitmap bitmap); }

    private final Handler main = new Handler(Looper.getMainLooper());
    private final LruCache<String, Bitmap> cache;
    private final Map<String, Set<Callback>> pending = new HashMap<>();
    private final ThreadPoolExecutor worker = new ThreadPoolExecutor(1, 1, 0L, TimeUnit.SECONDS,
            new LinkedBlockingQueue<Runnable>(), new ThreadFactory() {
                public Thread newThread(Runnable task) { return new Thread(task, "art-decode"); }
            });

    public ArtDecodePool(int maxBytes) {
        cache = new LruCache<String, Bitmap>(maxBytes) {
            @Override protected int sizeOf(String hash, Bitmap bitmap) {
                return bitmap.getByteCount();
            }
        };
    }

    public Bitmap getCached(String hash) {
        return hash == null ? null : cache.get(hash);
    }

    public synchronized void decodeAsync(final String hash, final byte[] jpeg, Callback callback) {
        if (worker.isShutdown() || hash == null || hash.isEmpty()) return;
        Set<Callback> existing = pending.get(hash);
        if (existing != null) {
            if (callback != null) existing.add(callback);
            return;
        }
        final Set<Callback> targets = new LinkedHashSet<>();
        if (callback != null) targets.add(callback);
        Bitmap hit = cache.get(hash);
        if (hit == null && (jpeg == null || jpeg.length == 0)) return;
        pending.put(hash, targets);
        if (hit != null) {
            deliver(hash, targets, hit);
            return;
        }
        worker.execute(new Runnable() {
            public void run() {
                Bitmap bitmap = decode(jpeg);
                synchronized (ArtDecodePool.this) {
                    // clear() may have been followed by a fresh request for the same hash.
                    if (pending.get(hash) != targets) return;
                    if (bitmap == null) {
                        pending.remove(hash);
                        return;
                    }
                    cache.put(hash, bitmap);
                    deliver(hash, targets, bitmap);
                }
            }
        });
    }

    private void deliver(final String hash, final Set<Callback> targets, final Bitmap bitmap) {
        main.post(new Runnable() {
            public void run() {
                synchronized (ArtDecodePool.this) {
                    if (pending.get(hash) != targets) return;
                    pending.remove(hash);
                }
                for (Callback callback : targets) callback.onDecoded(hash, bitmap);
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
        pending.clear();
        worker.getQueue().clear();
        main.removeCallbacksAndMessages(null);
        cache.evictAll();
    }

    public synchronized void shutdown() {
        worker.shutdownNow();
        clear();
    }
}
