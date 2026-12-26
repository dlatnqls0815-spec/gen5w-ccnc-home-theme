package io.github.k8home;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.util.Base64;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * Shared encoder for broadcast artwork_raw_image(byte[]) across HomeActivity, NavBarService,
 * and CornerService. Deduplicates per hash via inFlightRaw + shared LRU and resizes to <=384px JPEG.
 */
final class BroadcastCoverArt {
    interface Callback {
        /** Called on background thread; empty string when unavailable. */
        void done(String image);
    }

    private static final String TAG = "K8HomeCover";
    private static final String PREFIX = "data:image/jpeg;base64,";
    /**
     * 1.0.131: 표지를 보내는 크기·JPEG 품질(BT·멜론·지니·CarPlay·AA·USB 공통). 화면에서 가장 큰 표지 칸은 약 360px(8인치 음악 화면,
     * K8 음악 327·홈 카드 317)이라 384 를 유지하고, 품질만 85 → 92(재압축 뭉개짐 줄임).
     */
    static final int COVER_PX = 320, COVER_QUALITY = 90;
    private static final int MAX_DIM = COVER_PX;
    private static final int MAX_BYTES = 2 * 1024 * 1024;
    private static final int RAW_MAX = 6;
    private static final int URI_MAX = 6;

    private static final Object LOCK = new Object();
    private static final LinkedHashMap<Integer, String> rawCache = new LinkedHashMap<Integer, String>(12, 0.75f, true);
    private static final Map<Integer, List<Callback>> inFlightRaw = new HashMap<Integer, List<Callback>>();
    private static final LinkedHashMap<String, String> uriCache = new LinkedHashMap<String, String>(12, 0.75f, true);
    private static final Map<String, List<Callback>> inFlightUri = new HashMap<String, List<Callback>>();
    private static final ExecutorService rawPool = new ThreadPoolExecutor(
        1, 1, 0L, TimeUnit.MILLISECONDS, new LinkedBlockingQueue<Runnable>(8),
        new java.util.concurrent.ThreadFactory() {
            @Override public Thread newThread(final Runnable r) {
                return new Thread(new Runnable() {
                    @Override public void run() {
                        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
                        r.run();
                    }
                }, "k8-cover-raw");
            }
        },
        new ThreadPoolExecutor.AbortPolicy());

    private BroadcastCoverArt() {}

    static void trimMemory(int level) {
        int keep = level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW ? 0 : 2;
        synchronized (LOCK) {
            trimLru(rawCache, keep);
            trimLru(uriCache, keep);
        }
    }

    /** Fast non-blocking lookup of previously encoded broadcast raw artwork. */
    static String peekRaw(int hash) {
        if (hash == 0) return "";
        synchronized (LOCK) {
            String hit = rawCache.get(hash);
            return hit != null ? hit : "";
        }
    }

    /** Encodes broadcast artwork_raw_image bytes off the UI thread, deduplicating across all 3 screens. */
    static void encodeRawAsync(final byte[] bytes, final int hash, final Callback callback) {
        if (bytes == null || bytes.length == 0 || hash == 0) {
            callback.done("");
            return;
        }
        synchronized (LOCK) {
            String cached = rawCache.get(hash);
            if (cached != null && !cached.isEmpty()) {
                callback.done(cached);
                return;
            }
            List<Callback> waiters = inFlightRaw.get(hash);
            if (waiters != null) {
                waiters.add(callback);
                return;
            }
            waiters = new ArrayList<Callback>(3);
            waiters.add(callback);
            inFlightRaw.put(hash, waiters);
        }
        try {
            rawPool.execute(new Runnable() {
                @Override public void run() {
                    String encoded = "";
                    try {
                        encoded = decodeAndEncode(bytes);
                    } catch (Throwable failure) {
                        Log.w(TAG, "raw cover decode error: " + failure);
                    } finally {
                        List<Callback> waiters;
                        synchronized (LOCK) {
                            if (!encoded.isEmpty()) {
                                rawCache.put(hash, encoded);
                                trimLru(rawCache, RAW_MAX);
                            }
                            waiters = inFlightRaw.remove(hash);
                        }
                        notifyAllWaiters(waiters, encoded);
                    }
                }
            });
        } catch (RejectedExecutionException full) {
            List<Callback> waiters;
            synchronized (LOCK) {
                waiters = inFlightRaw.remove(hash);
            }
            notifyAllWaiters(waiters, "");
        }
    }

    /** Fast non-blocking lookup of previously encoded URI artwork (e.g. USB Music artwork_uri). */
    static String peekUri(String uri) {
        if (uri == null || uri.isEmpty()) return "";
        synchronized (LOCK) {
            String hit = uriCache.get(uri);
            return hit != null ? hit : "";
        }
    }

    /** Loads and encodes a content://, file://, or file path cover URI off the UI thread, deduplicating across screens. */
    static void loadUriAsync(final Context context, final String uri, final Callback callback) {
        if (callback == null) return;
        if (context == null || uri == null || uri.isEmpty()) {
            callback.done("");
            return;
        }
        String cached;
        synchronized (LOCK) {
            cached = uriCache.get(uri);
            if (cached == null || cached.isEmpty()) {
                List<Callback> waiters = inFlightUri.get(uri);
                if (waiters != null) {
                    waiters.add(callback);
                    return;
                }
                waiters = new ArrayList<Callback>(3);
                waiters.add(callback);
                inFlightUri.put(uri, waiters);
                cached = null;
            }
        }
        if (cached != null) {
            callback.done(cached);
            return;
        }
        final Context appContext = context.getApplicationContext() != null ? context.getApplicationContext() : context;
        try {
            rawPool.execute(new Runnable() {
                @Override public void run() {
                    String encoded = "";
                    try {
                        byte[] bytes = readUriBytes(appContext, uri);
                        if (bytes != null && bytes.length > 0) {
                            encoded = decodeAndEncode(bytes);
                        }
                    } catch (Throwable failure) {
                        Log.w(TAG, "uri cover load error (" + uri + "): " + failure);
                    } finally {
                        List<Callback> waiters;
                        synchronized (LOCK) {
                            if (!encoded.isEmpty()) {
                                uriCache.put(uri, encoded);
                                trimLru(uriCache, URI_MAX);
                            }
                            waiters = inFlightUri.remove(uri);
                        }
                        notifyAllWaiters(waiters, encoded);
                    }
                }
            });
        } catch (RejectedExecutionException full) {
            List<Callback> waiters;
            synchronized (LOCK) {
                waiters = inFlightUri.remove(uri);
            }
            notifyAllWaiters(waiters, "");
        }
    }

    static boolean isAudioFilePath(String path) {
        if (path == null || path.isEmpty()) return false;
        int q = path.indexOf('?');
        String clean = q >= 0 ? path.substring(0, q) : path;
        int dot = clean.lastIndexOf('.');
        if (dot < 0 || dot >= clean.length() - 1) return false;
        String ext = clean.substring(dot + 1).toLowerCase(Locale.US);
        return "mp3".equals(ext) || "flac".equals(ext) || "wav".equals(ext) || "m4a".equals(ext)
            || "aac".equals(ext) || "ogg".equals(ext) || "wma".equals(ext) || "opus".equals(ext)
            || "mp2".equals(ext) || "aif".equals(ext) || "aiff".equals(ext);
    }

    private static byte[] readUriBytes(Context appContext, String uri) throws IOException {
        InputStream in;
        if (uri.startsWith("content://")) {
            in = appContext.getContentResolver().openInputStream(Uri.parse(uri));
        } else if (uri.startsWith("file://")) {
            String path = Uri.parse(uri).getPath();
            if (path == null || path.isEmpty()) return null;
            if (isAudioFilePath(path)) return extractAudioEmbeddedPicture(path);
            in = new FileInputStream(path);
        } else if (uri.startsWith("/")) {
            // 순정 HKMC_USBMusic(isUseDBAlbumart=false)은 artwork_uri 에 MP3 파일 경로 자체를 보낼 수 있다.
            if (isAudioFilePath(uri)) return extractAudioEmbeddedPicture(uri);
            in = new FileInputStream(uri);
        } else {
            return null;
        }
        return readBounded(in, MAX_BYTES);
    }

    private static byte[] extractAudioEmbeddedPicture(String path) {
        if (path == null || path.isEmpty()) return null;
        File f = new File(path);
        if (f.isFile() && f.canRead()) {
            MediaMetadataRetriever mmr = null;
            try {
                mmr = new MediaMetadataRetriever();
                mmr.setDataSource(f.getAbsolutePath());
                byte[] pic = mmr.getEmbeddedPicture();
                if (pic != null && pic.length >= 32 && pic.length <= MAX_BYTES) return pic;
            } catch (Throwable ignored) {
            } finally {
                if (mmr != null) try { mmr.release(); } catch (Throwable ignored) { }
            }
        }
        return MediaKeys.queryUsbArtwork(path);
    }

    private static byte[] readBounded(InputStream in, int maxBytes) throws IOException {
        if (in == null) return null;
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream(8192);
            byte[] buf = new byte[8192];
            int total = 0;
            int n;
            while ((n = in.read(buf)) != -1) {
                total += n;
                if (total > maxBytes) return null;
                out.write(buf, 0, n);
            }
            return total > 0 ? out.toByteArray() : null;
        } finally {
            try {
                in.close();
            } catch (IOException ignored) { }
        }
    }

    private static void notifyAllWaiters(List<Callback> waiters, String image) {
        if (waiters == null) return;
        for (int i = 0; i < waiters.size(); i++) {
            try { waiters.get(i).done(image); } catch (RuntimeException ignored) { }
        }
    }

    static String decodeAndEncode(byte[] raw) {
        if (raw == null || raw.length < 32 || raw.length > MAX_BYTES) return "";
        Bitmap decoded = null;
        Bitmap scaled = null;
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(raw, 0, raw.length, bounds);
            int w = bounds.outWidth;
            int h = bounds.outHeight;
            if (w <= 0 || h <= 0 || w > 6000 || h > 6000) return "";

            BitmapFactory.Options opts = new BitmapFactory.Options();
            int sample = 1;
            int longest = Math.max(w, h);
            while (longest / (sample * 2) >= MAX_DIM) sample *= 2;
            opts.inSampleSize = sample;
            // 1.0.131: RGB_565(색 65,536개)로 풀면 하늘·그라데이션 표지에 가로 줄무늬(색 계단)가 생겼다 → 기본 ARGB_8888.
            // 최대 767x767 한 장(약 2.3MB, 작업 스레드에서 잠깐)이라 메모리 부담은 작다.
            decoded = BitmapFactory.decodeByteArray(raw, 0, raw.length, opts);
            if (decoded == null) return "";

            int dw = decoded.getWidth();
            int dh = decoded.getHeight();
            int side = Math.max(dw, dh);
            Bitmap src = decoded;
            if (side > MAX_DIM) {
                int tw = Math.max(1, Math.round((float) dw * MAX_DIM / side));
                int th = Math.max(1, Math.round((float) dh * MAX_DIM / side));
                scaled = Bitmap.createScaledBitmap(decoded, tw, th, true);
                src = scaled;
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            if (!src.compress(Bitmap.CompressFormat.JPEG, COVER_QUALITY, out)) return "";
            byte[] jpeg = out.toByteArray();
            if (jpeg.length == 0) return "";
            return PREFIX + Base64.encodeToString(jpeg, Base64.NO_WRAP);
        } catch (OutOfMemoryError | RuntimeException failure) {
            Log.w(TAG, "cover decode failed: " + failure);
            return "";
        } finally {
            if (scaled != null && scaled != decoded) scaled.recycle();
            if (decoded != null) decoded.recycle();
        }
    }

    private static <K, V> void trimLru(LinkedHashMap<K, V> map, int max) {
        Iterator<Map.Entry<K, V>> it = map.entrySet().iterator();
        while (map.size() > max && it.hasNext()) {
            it.next();
            it.remove();
        }
    }
}
