package io.github.k8home;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Bundle;
import android.os.Handler;
import android.os.SystemClock;
import android.util.Base64;
import android.util.Log;
import android.view.KeyEvent;

import java.io.ByteArrayOutputStream;

/**
 * 1.0.146: K8 홈 ↔ HMG 분할 미디어 위젯(MediaCard) 경량 브리지.
 * - 홈/하단바(MediaCoverController)가 이미 해석한 앨범 표지·재생 상태·ID3 제목/가수를
 *   분할 모듈(com.mobis.splitscreen.right)이 CallPopupHost("k8_media_state")로 읽기 전용 공유한다.
 * - 분할 위젯의 재생/일시정지·이전/다음 명령("k8_media_command")은 기존 실차 검증 경로인
 *   StockTransport / MediaKeys 를 그대로 재사용해 전달한다(신규 제어 경로 없음).
 */
final class SplitMediaBridge {
    private static final String TAG = "K8SplitMedia";
    private static final int MAX_COVER_PX = 320;
    private static final int MAX_COVER_BYTES = 240 * 1024;
    private static final long SNAPSHOT_FRESH_MS = 120_000L;

    private static final Object LOCK = new Object();
    private static String curSource = "";
    private static String curTitle = "";
    private static String curRawFilename = "";
    private static String curArtist = "";
    private static Boolean curPlaying;
    private static long curPosition = -1L;
    private static long curDuration = -1L;
    private static long updatedAt;

    private static String coverDataUrl = "";
    private static String coverSource = "";
    private static String coverTitle = "";
    private static String coverRawFilename = "";
    private static byte[] coverBytes;
    private static long coverVersion;
    private static long coverDecodeSeq;

    private static volatile StockTransport sharedTransport;

    private SplitMediaBridge() {}

    static void updateMedia(StockMedia media) {
        if (media == null) return;
        String src = media.source == null ? "" : media.source;
        String title = media.title == null ? "" : media.title;
        String raw = media.rawFilename == null ? "" : media.rawFilename;
        String artist = media.artist == null ? "" : media.artist;
        synchronized (LOCK) {
            boolean trackChanged = !src.equals(curSource)
                || (!title.isEmpty() && !title.equals(curTitle) && !title.equals(curRawFilename)
                    && (raw.isEmpty() || !raw.equals(curRawFilename)));
            curSource = src;
            curTitle = title;
            curRawFilename = raw;
            curArtist = artist;
            curPlaying = media.playing;
            curPosition = media.position;
            curDuration = media.duration;
            updatedAt = SystemClock.elapsedRealtime();
            if (trackChanged && !src.equals(coverSource)) {
                coverDataUrl = "";
                coverBytes = null;
                coverSource = src;
                coverTitle = title;
                coverRawFilename = raw;
                coverVersion++;
            }
        }
    }

    static void updateCover(StockMedia media, final String dataUrl) {
        final String src = media == null || media.source == null ? "" : media.source;
        final String title = media == null || media.title == null ? "" : media.title;
        final String raw = media == null || media.rawFilename == null ? "" : media.rawFilename;
        final String nextUrl = dataUrl == null ? "" : dataUrl;
        final long seq;
        synchronized (LOCK) {
            if (nextUrl.isEmpty()) {
                if (coverBytes != null || !coverDataUrl.isEmpty()) {
                    coverDataUrl = "";
                    coverBytes = null;
                    coverSource = src;
                    coverTitle = title;
                    coverRawFilename = raw;
                    coverDecodeSeq++;
                    coverVersion++;
                }
                return;
            }
            if (nextUrl.equals(coverDataUrl) && src.equals(coverSource) && coverBytes != null) {
                if (!title.isEmpty()) coverTitle = title;
                if (!raw.isEmpty()) coverRawFilename = raw;
                return;
            }
            coverDataUrl = nextUrl;
            seq = ++coverDecodeSeq;
        }
        new Handler(CoverWork.fetchLooper()).post(new Runnable() {
            @Override public void run() {
                byte[] bytes = decodeDataUrl(nextUrl);
                synchronized (LOCK) {
                    if (seq != coverDecodeSeq) return;
                    if (bytes == null || bytes.length == 0) return;
                    coverSource = src;
                    coverTitle = title;
                    coverRawFilename = raw;
                    coverBytes = bytes;
                    coverVersion++;
                }
            }
        });
    }

    /** Direct raw-byte injection for unit tests / emulator verification. */
    static void setDirectStateForTest(String source, String title, String rawFilename, String artist,
            Boolean playing, long position, long duration, byte[] jpegBytes) {
        synchronized (LOCK) {
            curSource = source == null ? "" : source;
            curTitle = title == null ? "" : title;
            curRawFilename = rawFilename == null ? "" : rawFilename;
            curArtist = artist == null ? "" : artist;
            curPlaying = playing;
            curPosition = position;
            curDuration = duration;
            updatedAt = SystemClock.elapsedRealtime();
            coverSource = curSource;
            coverTitle = curTitle;
            coverRawFilename = curRawFilename;
            coverBytes = jpegBytes;
            coverDataUrl = jpegBytes != null ? "direct" : "";
            coverVersion++;
        }
    }

    static Bundle snapshot(int requestedMode, long knownCoverVersion) {
        Bundle out = new Bundle();
        String expectedSource = sourceForMode(requestedMode);
        long now = SystemClock.elapsedRealtime();
        synchronized (LOCK) {
            if (updatedAt <= 0L || now - updatedAt > SNAPSHOT_FRESH_MS) return out;
            if (!expectedSource.isEmpty() && !expectedSource.equals(curSource)) return out;
            out.putString("source", curSource);
            out.putString("title", curTitle);
            out.putString("raw_filename", curRawFilename);
            out.putString("artist", curArtist);
            out.putInt("playing", curPlaying == null ? -1 : (curPlaying.booleanValue() ? 1 : 0));
            out.putLong("position", curPosition);
            out.putLong("duration", curDuration);
            out.putLong("cover_version", coverVersion);
            if (coverBytes != null && coverVersion != knownCoverVersion
                    && (expectedSource.isEmpty() || expectedSource.equals(coverSource))) {
                out.putByteArray("cover_bytes", coverBytes);
                out.putString("cover_title", coverTitle);
                out.putString("cover_raw_filename", coverRawFilename);
            }
        }
        return out;
    }

    static boolean dispatchCommand(Context context, int mode, int keyCode) {
        if (context == null) return false;
        String source = sourceForMode(mode);
        if (source.isEmpty()) {
            synchronized (LOCK) { source = curSource; }
        }
        if (source.isEmpty()) return false;
        if (keyCode != KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
                && keyCode != KeyEvent.KEYCODE_MEDIA_PLAY
                && keyCode != KeyEvent.KEYCODE_MEDIA_PAUSE
                && keyCode != KeyEvent.KEYCODE_MEDIA_NEXT
                && keyCode != KeyEvent.KEYCODE_MEDIA_PREVIOUS) {
            return false;
        }
        // 에뮬레이터 시험용: 재생 상태를 즉시 토글해 MediaCard 반영을 검증할 수 있게 한다.
        if (NavBarService.isEmulator() && (keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
                || keyCode == KeyEvent.KEYCODE_MEDIA_PLAY || keyCode == KeyEvent.KEYCODE_MEDIA_PAUSE)) {
            synchronized (LOCK) {
                boolean next = keyCode == KeyEvent.KEYCODE_MEDIA_PLAY
                    || (keyCode != KeyEvent.KEYCODE_MEDIA_PAUSE && !Boolean.TRUE.equals(curPlaying));
                curPlaying = Boolean.valueOf(next);
                updatedAt = SystemClock.elapsedRealtime();
            }
        }
        StockTransport transport = sharedTransport;
        if (transport == null) {
            synchronized (SplitMediaBridge.class) {
                transport = sharedTransport;
                if (transport == null) {
                    transport = new StockTransport(context.getApplicationContext());
                    sharedTransport = transport;
                }
            }
        }
        Log.i(TAG, "split media command mode=" + mode + " src=" + source + " key=" + keyCode);
        transport.play(source, keyCode);
        return true;
    }

    static String sourceForMode(int mode) {
        switch (mode) {
            case 2: case 3: return "fm";
            case 4: return "am";
            case 22: case 23: return "dmb";
            case 33: case 49: return "usb";
            case 54: return "bt";
            case 115: return "carplay";
            case 116: return "aa";
            case 129: return "nature";
            case 131: return "genie";
            case 132: return "melon";
            default: return "";
        }
    }

    private static byte[] decodeDataUrl(String dataUrl) {
        if (dataUrl == null || dataUrl.isEmpty()) return null;
        int comma = dataUrl.indexOf(',');
        String b64 = comma >= 0 ? dataUrl.substring(comma + 1) : dataUrl;
        if (b64.isEmpty()) return null;
        byte[] raw;
        try {
            raw = Base64.decode(b64, Base64.DEFAULT);
        } catch (IllegalArgumentException e) {
            return null;
        }
        if (raw == null || raw.length < 32) return null;
        if (raw.length <= MAX_COVER_BYTES) return raw;
        Bitmap bmp = null;
        try {
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(raw, 0, raw.length, opts);
            if (opts.outWidth <= 0 || opts.outHeight <= 0) return null;
            int side = Math.max(opts.outWidth, opts.outHeight);
            opts.inJustDecodeBounds = false;
            opts.inSampleSize = 1;
            while (side / (opts.inSampleSize * 2) >= MAX_COVER_PX) opts.inSampleSize *= 2;
            bmp = BitmapFactory.decodeByteArray(raw, 0, raw.length, opts);
            if (bmp == null) return null;
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            if (bmp.compress(Bitmap.CompressFormat.JPEG, 88, out) && out.size() <= MAX_COVER_BYTES) {
                return out.toByteArray();
            }
            out.reset();
            if (bmp.compress(Bitmap.CompressFormat.JPEG, 76, out) && out.size() <= MAX_COVER_BYTES) {
                return out.toByteArray();
            }
            return null;
        } catch (RuntimeException | OutOfMemoryError e) {
            return null;
        } finally {
            if (bmp != null) bmp.recycle();
        }
    }
}
