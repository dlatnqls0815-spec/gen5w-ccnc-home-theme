package io.github.k8home;

import android.content.ComponentCallbacks2;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.Process;
import android.util.Base64;
import android.webkit.WebResourceResponse;

import java.io.ByteArrayInputStream;
import java.util.Iterator;
import java.util.LinkedHashMap;

/**
 * 1.0.116 (Phase 5): 커버아트 3종(BluetoothCoverArt·StreamingCoverArt·UsbCoverArt) 공용 워커 스레드 풀.
 * 기존 5개 상시 HandlerThread(k8-album-art, k8-cover-save, k8-stream-cover, k8-stream-cover-save, k8home-usb-art)를
 * 2개(조회용 k8-cover-fetch + 디스크 저장용 k8-cover-save)로 통합해 KitKat 메모리·컨텍스트 스위칭을 절감한다.
 * 1.0.176: fetchThread 도 THREAD_PRIORITY_BACKGROUND 로 낮춰 스와이프 중 디코딩이 WebView UI/렌더러를 선점하지 않게 하고,
 * 30~50KB Base64 data: URL 을 evaluateJavascript 로 넘기는 대신 file:///android_asset/k8cover/ 바이너리 스트림으로 서빙한다.
 */
final class CoverWork {
    static final String COVER_URL = "file:///android_asset/k8cover/";

    interface UrlCallback {
        /** Called on main/UI thread with empty string or COVER_URL + "c-<seq>.(jpg|png)". */
        void ready(String url);
    }

    private static final class CoverEntry {
        final String url;
        final String dataUrl;
        final String mime;
        final byte[] bytes;

        CoverEntry(String url, String dataUrl, String mime, byte[] bytes) {
            this.url = url;
            this.dataUrl = dataUrl;
            this.mime = mime;
            this.bytes = bytes;
        }
    }

    private static final int COVER_CACHE_MAX = 4;
    private static final Object COVER_LOCK = new Object();
    private static final LinkedHashMap<String, CoverEntry> coverByUrl =
        new LinkedHashMap<String, CoverEntry>(8, 0.75f, true);
    private static int coverSeq;

    private static HandlerThread fetchThread;
    private static HandlerThread saveThread;
    private static Handler saveHandler;
    private static final Handler mainHandler = new Handler(Looper.getMainLooper());

    private CoverWork() { }

    static synchronized Looper fetchLooper() {
        if (fetchThread == null) {
            fetchThread = new HandlerThread("k8-cover-fetch", Process.THREAD_PRIORITY_BACKGROUND);
            fetchThread.start();
        }
        return fetchThread.getLooper();
    }

    /**
     * 1.0.131: 표지 저장 폴더를 새 이름(-v2)으로 바꾸면서(예전 85% 품질·BT 반토막 크기 그림을 다시 안 쓰게) 남은 예전 폴더를
     * 저장 스레드에서 지운다. 폴더 안은 표지 jpg 뿐이라 하위 폴더는 없고, 없으면 바로 끝난다.
     */
    static void dropOldDir(final java.io.File dir) {
        if (dir == null) return;
        new Handler(saveLooper()).post(new Runnable() {
            @Override public void run() {
                if (!dir.isDirectory()) return;
                java.io.File[] files = dir.listFiles();
                if (files != null) for (java.io.File f : files) if (f.isFile()) f.delete();
                dir.delete();
            }
        });
    }

    static synchronized Looper saveLooper() {
        if (saveThread == null) {
            saveThread = new HandlerThread("k8-cover-save", Process.THREAD_PRIORITY_BACKGROUND);
            saveThread.start();
        }
        return saveThread.getLooper();
    }

    private static synchronized Handler saveWorker() {
        if (saveHandler == null) saveHandler = new Handler(saveLooper());
        return saveHandler;
    }

    /**
     * data:image/(jpeg|png);base64,... 를 백그라운드에서 바이트로 풀어 짧은 k8cover URL 로 돌려준다.
     * 이미 캐시에 있으면 즉시(O(1), UI 스레드 0ms) 콜백을 호출한다.
     */
    static void resolveCoverUrlAsync(final String dataUrl, final UrlCallback callback) {
        if (callback == null) return;
        if (dataUrl == null || dataUrl.isEmpty()) {
            callback.ready("");
            return;
        }
        if (dataUrl.startsWith(COVER_URL)) {
            callback.ready(dataUrl);
            return;
        }
        final int comma = dataUrl.indexOf(',');
        if (comma < 0 || !dataUrl.startsWith("data:image/")) {
            callback.ready("");
            return;
        }
        synchronized (COVER_LOCK) {
            for (CoverEntry e : coverByUrl.values()) {
                if (dataUrl.equals(e.dataUrl)) {
                    // LRU 접근 순서 갱신
                    coverByUrl.get(e.url);
                    callback.ready(e.url);
                    return;
                }
            }
        }
        saveWorker().post(new Runnable() {
            @Override public void run() {
                String resolved = "";
                try {
                    byte[] bytes = Base64.decode(dataUrl.substring(comma + 1), Base64.DEFAULT);
                    if (bytes != null && bytes.length > 0) {
                        boolean png = dataUrl.startsWith("data:image/png;");
                        String mime = png ? "image/png" : "image/jpeg";
                        String ext = png ? ".png" : ".jpg";
                        synchronized (COVER_LOCK) {
                            for (CoverEntry e : coverByUrl.values()) {
                                if (dataUrl.equals(e.dataUrl)) {
                                    coverByUrl.get(e.url);
                                    resolved = e.url;
                                    break;
                                }
                            }
                            if (resolved.isEmpty()) {
                                resolved = COVER_URL + "c-" + (++coverSeq) + ext;
                                coverByUrl.put(resolved, new CoverEntry(resolved, dataUrl, mime, bytes));
                                trimLocked(COVER_CACHE_MAX);
                            }
                        }
                    }
                } catch (IllegalArgumentException ignored) {
                    resolved = "";
                }
                final String finalUrl = resolved;
                mainHandler.post(new Runnable() {
                    @Override public void run() { callback.ready(finalUrl); }
                });
            }
        });
    }

    /** 1.0.249: 메모리 상의 JPEG/PNG 바이트(예: Wi-Fi 오디오 브리지 앨범아트)를 base64 없이 k8cover URL 로 등록한다. */
    static String registerCoverBytes(String cacheKey, byte[] bytes) {
        if (cacheKey == null || cacheKey.isEmpty() || bytes == null || bytes.length == 0) return "";
        boolean png = bytes.length > 3 && (bytes[0] & 0xff) == 0x89 && bytes[1] == 0x50;
        String mime = png ? "image/png" : "image/jpeg";
        String ext = png ? ".png" : ".jpg";
        synchronized (COVER_LOCK) {
            for (CoverEntry e : coverByUrl.values()) {
                if (cacheKey.equals(e.dataUrl) && e.bytes != null && e.bytes.length == bytes.length) {
                    coverByUrl.get(e.url);
                    return e.url;
                }
            }
            String url = COVER_URL + "c-" + (++coverSeq) + ext;
            coverByUrl.put(url, new CoverEntry(url, cacheKey, mime, bytes));
            trimLocked(COVER_CACHE_MAX);
            return url;
        }
    }

    /** WebView shouldInterceptRequest 워커 스레드에서 k8cover URL 을 바이너리 스트림으로 응답한다. */
    static WebResourceResponse serveCover(String url) {
        if (url == null || !url.startsWith(COVER_URL)) return null;
        int q = url.indexOf('?');
        String key = q >= 0 ? url.substring(0, q) : url;
        CoverEntry entry;
        synchronized (COVER_LOCK) {
            entry = coverByUrl.get(key);
        }
        if (entry == null || entry.bytes == null || entry.bytes.length == 0) return null;
        return new WebResourceResponse(entry.mime, null, new ByteArrayInputStream(entry.bytes));
    }

    static void trimCoverCache(int level, boolean visible) {
        int keep = level >= ComponentCallbacks2.TRIM_MEMORY_COMPLETE && !visible ? 0
            : level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW ? 1 : 2;
        synchronized (COVER_LOCK) {
            trimLocked(keep);
        }
    }

    private static void trimLocked(int keep) {
        if (keep <= 0) {
            coverByUrl.clear();
            return;
        }
        Iterator<String> it = coverByUrl.keySet().iterator();
        while (coverByUrl.size() > keep && it.hasNext()) {
            it.next();
            it.remove();
        }
    }
}
