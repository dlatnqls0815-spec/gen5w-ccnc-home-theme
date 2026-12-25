package io.github.k8home;

import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.database.Cursor;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.provider.MediaStore;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Extracts album art and ID3 metadata (title, artist, album) for the playing USB Music track.
 *
 * Resolution order (runs off the main thread on a dedicated HandlerThread):
 *   1. Stock USBMusic Binder (USBMUSIC_REMOTE_SERVICE, tx=114 getCurrentPlayInfo -> IPlayInfo/IFileInfo)
 *      giving exact filePath, albumId, audioId, title, artist, album, duration.
 *   2. MediaStore external_udisk albumart URI (content://media/external_udisk/audio/albumart/<albumId>).
 *   3. Direct MediaMetadataRetriever on filePath or content://media/external_udisk/audio/media/<audioId>
 *      (extracts embedded ID3 APIC picture + missing ID3 title/artist/album tags).
 *   4. MediaStore external_udisk / external lookup by (title, artist) when Binder lacked filePath.
 *   5. System-uid helper (KeyHelper "usbart <path>") fallback when POSIX read on USB mount is restricted.
 */
final class UsbCoverArt {
    interface MetaListener {
        void onUsbMeta(PlayInfo info);
    }

    static final class PlayInfo {
        final int audioId;
        final int albumId;
        final String fullPath;
        final String title;
        final String artist;
        final String album;
        final long position;
        final long duration;

        PlayInfo(int audioId, int albumId, String fullPath, String title, String artist, String album,
                long position, long duration) {
            this.audioId = audioId;
            this.albumId = albumId;
            this.fullPath = fullPath == null ? "" : fullPath;
            this.title = title == null ? "" : title;
            this.artist = artist == null ? "" : artist;
            this.album = album == null ? "" : album;
            this.position = position;
            this.duration = duration;
        }
    }

    private static final String TAG = "K8UsbArt";
    // HKMC_USBMusic.odex 분석: IMusicServiceListener.dl() -> getCurrentPlayInfo(), tx=96 getDuration(), tx=100 bL()
    private static final int USB_TX_GET_CURRENT_PLAY_INFO = 114;
    private static final int USB_TX_GET_DURATION = 96;
    private static final int USB_TX_GET_POSITION = 100;
    private static final long BIND_TIMEOUT_MS = 1000L;
    private static final long[] RETRY_DELAYS_MS = { 1500L, 3500L, 7000L };
    private static final int CACHE_MAX = 10;
    private static final int MAX_BYTES = 2 * 1024 * 1024;
    private static final Uri UDISK_ALBUMART = Uri.parse("content://media/external_udisk/audio/albumart");

    private static final Object CACHE_LOCK = new Object();
    private static final java.util.regex.Pattern MULTI_WS = java.util.regex.Pattern.compile("\\s+");
    private static final LinkedHashMap<String, String> coverCache =
        new LinkedHashMap<String, String>(16, 0.75f, true);

    static void trimMemory(int level) {
        int keep = level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW ? 1 : 4;
        synchronized (CACHE_LOCK) {
            java.util.Iterator<java.util.Map.Entry<String, String>> it = coverCache.entrySet().iterator();
            while (coverCache.size() > keep && it.hasNext()) { it.next(); it.remove(); }
        }
    }

    private final Context appContext;
    private final BluetoothCoverArt.Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Handler worker;

    private volatile MetaListener metaListener;
    private volatile boolean closed;
    private String trackKey = "";
    private String trackTitle = "";
    private String trackArtist = "";
    private volatile int generation;
    private boolean searching;
    private String lastImage = "";
    /** lastImage 가 확정된 곡 키(앞 곡 표지를 새 곡 키로 캐시에 넣지 않게, 검수 test124). */
    private String lastImageKey = "";

    UsbCoverArt(Context context, BluetoothCoverArt.Listener listener) {
        this.appContext = context.getApplicationContext();
        this.listener = listener;
        this.worker = new Handler(CoverWork.fetchLooper());
    }

    void setMetaListener(MetaListener listener) {
        this.metaListener = listener;
    }

    void setTrack(String key, String title, String artist) {
        if (closed) return;
        String nextKey = key == null ? "" : key;
        String nextTitle = title == null ? "" : title.trim();
        String nextArtist = artist == null ? "" : artist.trim();
        if (nextKey.isEmpty()) {
            boolean had = !trackKey.isEmpty() || !lastImage.isEmpty() || searching;
            generation++;
            trackKey = "";
            trackTitle = "";
            trackArtist = "";
            worker.removeCallbacksAndMessages(null);
            if (had) {
                emitSearching(false);
                emitImage("");
            }
            return;
        }
        if (nextKey.equals(trackKey)) return;
        final int gen = ++generation;
        trackKey = nextKey;
        trackTitle = nextTitle;
        trackArtist = nextArtist;
        worker.removeCallbacksAndMessages(null);

        String cached = peekCache(nextKey);
        if (!cached.isEmpty()) {
            emitSearching(false);
            emitImage(cached);
            lastImageKey = nextKey;
            // 캐시된 표지가 있어도 태그 보강이 필요하면 백그라운드로 1회만 확인한다.
            if (metaListener != null && (nextArtist.isEmpty() || "usb-pending".equals(nextKey)
                    || BroadcastCoverArt.isAudioFilePath(nextTitle))) {
                scheduleResolve(gen, nextKey, nextTitle, nextArtist, true, 0);
            }
            return;
        }
        emitSearching(true);
        // 다음 곡으로 넘어갈 때 기존 표지를 즉시 비우지 않아 깜빡임(들락날락)을 줄이고, 실패/다른 소스 전환 시에만 비운다.
        if ("usb-pending".equals(nextKey)) emitImage("");
        scheduleResolve(gen, nextKey, nextTitle, nextArtist, false, 0);
    }

    /** ID3 메타 보강으로 제목/키만 정제됐을 때 표지를 지우거나 재조회하지 않고 키만 동기화한다. */
    void updateTrackIdentity(String newKey, String newTitle, String newArtist) {
        if (closed || newKey == null || newKey.isEmpty()) return;
        if (!lastImage.isEmpty() && lastImageKey.equals(trackKey)) {
            putCache(newKey, lastImage);
            lastImageKey = newKey;
        }
        trackKey = newKey;
        if (newTitle != null && !newTitle.isEmpty()) trackTitle = newTitle.trim();
        if (newArtist != null && !newArtist.isEmpty()) trackArtist = newArtist.trim();
    }

    /** USB 전환 직후 브로드캐스트가 아직 도착하지 않았을 때도 순정 바인더로 즉시 1회 조회한다. */
    void probeNow() {
        if (closed) return;
        final int gen = ++generation;
        final String key = trackKey.isEmpty() ? "usb-pending" : trackKey;
        final String title = trackTitle;
        final String artist = trackArtist;
        worker.removeCallbacksAndMessages(null);
        scheduleResolve(gen, key, title, artist, false, 0);
    }

    void close() {
        closed = true;
        generation++;
        worker.removeCallbacksAndMessages(null);
    }

    private void scheduleResolve(final int gen, final String key, final String title,
            final String artist, final boolean metaOnly, final int retryIndex) {
        scheduleResolveDelayed(gen, key, title, artist, metaOnly, retryIndex, 0L);
    }

    private void scheduleResolveDelayed(final int gen, final String key, final String title,
            final String artist, final boolean metaOnly, final int retryIndex, long delayMs) {
        Runnable task = new Runnable() {
            @Override public void run() {
                if (closed || gen != generation) return;
                resolveOnWorker(gen, key, title, artist, metaOnly, retryIndex);
            }
        };
        if (delayMs > 0L) worker.postDelayed(task, delayMs);
        else worker.post(task);
    }

    private void resolveOnWorker(final int gen, final String key, String title, String artist, boolean metaOnly, int retryIndex) {
        PlayInfo info = queryCurrentPlayInfo(appContext);
        if (closed || gen != generation) return;

        String filePath = info != null ? info.fullPath : "";
        int albumId = info != null ? info.albumId : -1;
        int audioId = info != null ? info.audioId : -1;
        String metaTitle = info != null ? cleanTag(info.title) : "";
        String metaArtist = info != null ? cleanTag(info.artist) : "";
        String metaAlbum = info != null ? cleanTag(info.album) : "";
        long metaPos = info != null ? info.position : -1L;
        long metaDur = (info != null && StockMedia.isValidDuration(info.duration)) ? info.duration : -1L;

        // 1) 파일 경로가 없거나 duration 이 비면 MediaStore(external_udisk -> external)에서 보강한다.
        if ((filePath.isEmpty() && albumId <= 0) || metaDur <= 0) {
            String lookupTitle = !metaTitle.isEmpty() ? metaTitle : title;
            String lookupArtist = !metaArtist.isEmpty() ? metaArtist : artist;
            if (!lookupTitle.isEmpty() && !"usb-pending".equals(key)) {
                PlayInfo dbMatch = queryMediaStoreByTrack(lookupTitle, lookupArtist);
                if (dbMatch != null) {
                    if (filePath.isEmpty()) filePath = dbMatch.fullPath;
                    if (albumId <= 0) albumId = dbMatch.albumId;
                    if (audioId <= 0) audioId = dbMatch.audioId;
                    if (metaTitle.isEmpty()) metaTitle = cleanTag(dbMatch.title);
                    if (metaArtist.isEmpty()) metaArtist = cleanTag(dbMatch.artist);
                    if (metaAlbum.isEmpty()) metaAlbum = cleanTag(dbMatch.album);
                    if (metaDur <= 0 && StockMedia.isValidDuration(dbMatch.duration)) metaDur = dbMatch.duration;
                }
            }
        }

        // 2) ID3 내장 표지 + 부족한 ID3 태그를 한 번에 추출한다.
        byte[] artBytes = null;
        String artSource = "";
        boolean needId3Tags = metaTitle.isEmpty() || metaArtist.isEmpty()
            || BroadcastCoverArt.isAudioFilePath(metaTitle);

        if (!metaOnly && albumId > 0) {
            artBytes = readContentUriBytes(ContentUris.withAppendedId(UDISK_ALBUMART, albumId));
            if (artBytes != null) artSource = "udisk-albumart";
        }

        boolean fileWasReadable = false;
        if (!filePath.isEmpty() && ((!metaOnly && artBytes == null) || needId3Tags)) {
            MediaMetadataRetriever mmr = null;
            try {
                String readable = resolveReadablePath(filePath);
                if (!readable.isEmpty()) {
                    fileWasReadable = true;
                    mmr = new MediaMetadataRetriever();
                    mmr.setDataSource(readable);
                    if (!metaOnly && artBytes == null) {
                        byte[] pic = mmr.getEmbeddedPicture();
                        if (pic != null && pic.length >= 32 && pic.length <= MAX_BYTES) {
                            artBytes = pic;
                            artSource = "mmr-path";
                        }
                    }
                    if (needId3Tags || metaDur <= 0) {
                        String t = cleanTag(mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE));
                        String a = cleanTag(mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST));
                        String al = cleanTag(mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM));
                        if (!t.isEmpty()) metaTitle = t;
                        if (!a.isEmpty()) metaArtist = a;
                        if (!al.isEmpty() && metaAlbum.isEmpty()) metaAlbum = al;
                        if (metaDur <= 0) {
                            long d = parseDurStr(mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION));
                            if (StockMedia.isValidDuration(d)) metaDur = d;
                        }
                    }
                }
            } catch (Throwable ignored) {
            } finally {
                if (mmr != null) try { mmr.release(); } catch (Throwable ignored) { }
            }
        }

        if (audioId > 0 && ((!metaOnly && artBytes == null) || needId3Tags)) {
            MediaMetadataRetriever mmr = null;
            try {
                Uri contentUri = ContentUris.withAppendedId(
                    MediaStore.Audio.Media.getContentUri("external_udisk"), audioId);
                mmr = new MediaMetadataRetriever();
                mmr.setDataSource(appContext, contentUri);
                if (!metaOnly && artBytes == null) {
                    byte[] pic = mmr.getEmbeddedPicture();
                    if (pic != null && pic.length >= 32 && pic.length <= MAX_BYTES) {
                        artBytes = pic;
                        artSource = "mmr-udisk-uri";
                    }
                }
                if (needId3Tags) {
                    String t = cleanTag(mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE));
                    String a = cleanTag(mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST));
                    String al = cleanTag(mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM));
                    if (!t.isEmpty() && (metaTitle.isEmpty() || BroadcastCoverArt.isAudioFilePath(metaTitle))) {
                        metaTitle = t;
                    }
                    if (!a.isEmpty() && metaArtist.isEmpty()) metaArtist = a;
                    if (!al.isEmpty() && metaAlbum.isEmpty()) metaAlbum = al;
                }
            } catch (Throwable ignored) {
            } finally {
                if (mmr != null) try { mmr.release(); } catch (Throwable ignored) { }
            }
        }

        // 같은 폴더 cover.jpg / folder.jpg 확인
        if (!metaOnly && artBytes == null && !filePath.isEmpty()) {
            artBytes = readFolderCover(resolveReadablePath(filePath));
            if (artBytes != null) artSource = "folder-img";
        }

        // 앱 UID 가 USB 파일에 직접 접근하지 못할 때 system-uid 도우미(usbart) 폴백
        if (!metaOnly && artBytes == null && !filePath.isEmpty()) {
            artBytes = MediaKeys.queryUsbArtwork(filePath);
            if (artBytes != null) artSource = "helper-usbart";
        }

        if (closed || gen != generation) return;

        // 추출한 ID3 제목·아티스트·앨범·정확한 시간·식별자를 리스너에 전달(순정 갔다 오지 않아도 즉시 태그 표시)
        final MetaListener ml = metaListener;
        if (ml != null && (!metaTitle.isEmpty() || !metaArtist.isEmpty() || !metaAlbum.isEmpty()
                || metaDur > 0 || metaPos >= 0 || audioId > 0 || !filePath.isEmpty())) {
            final PlayInfo enriched = new PlayInfo(audioId, albumId, filePath, metaTitle, metaArtist,
                metaAlbum, metaPos, metaDur);
            main.post(new Runnable() {
                @Override public void run() {
                    if (!closed && gen == generation) ml.onUsbMeta(enriched);
                }
            });
        }

        if (metaOnly) return;

        String encoded = artBytes != null ? BroadcastCoverArt.decodeAndEncode(artBytes) : "";
        if (!encoded.isEmpty()) {
            putCache(key, encoded);
            if (audioId > 0) putCache("aid:" + audioId, encoded);
            if (!filePath.isEmpty()) putCache("path:" + filePath, encoded);
            Log.i(TAG, "usb cover ok via=" + artSource + " path=" + shortName(filePath));
        } else {
            // 바인더·USB 마운트가 아직 안 준비된 경우에만 재시도한다. 파일까지 정상 읽었는데 표지가 없는 MP3 는 즉시 쉬머 종료.
            int maxRetries = (info == null || filePath.isEmpty()) ? RETRY_DELAYS_MS.length
                : (fileWasReadable ? 0 : 1);
            if (retryIndex < maxRetries) {
                long delay = RETRY_DELAYS_MS[retryIndex];
                Log.i(TAG, "usb cover retry #" + (retryIndex + 1) + " in " + delay + "ms path=" + shortName(filePath));
                scheduleResolveDelayed(gen, key, !metaTitle.isEmpty() ? metaTitle : title,
                    !metaArtist.isEmpty() ? metaArtist : artist, false, retryIndex + 1, delay);
                return;
            }
            Log.i(TAG, "usb cover none path=" + shortName(filePath) + " albumId=" + albumId + " audioId=" + audioId);
        }

        final String finalImage = encoded;
        main.post(new Runnable() {
            @Override public void run() {
                if (!closed && gen == generation) {
                    emitSearching(false);
                    emitImage(finalImage);
                    lastImageKey = finalImage.isEmpty() ? "" : trackKey;
                }
            }
        });
    }

    /** 순정 USBMUSIC_REMOTE_SERVICE(tx=114 getCurrentPlayInfo + tx=96/100)에서 현재 재생 곡의 PlayInfo 를 읽는다. */
    static PlayInfo queryCurrentPlayInfo(Context context) {
        if (context == null) return null;
        IBinder shared = UsbMusicClient.peekBinder();
        if (shared != null) {
            PlayInfo fast = transactPlayInfo(shared);
            if (fast != null) return fast;
        }
        final Context app = context.getApplicationContext();
        final CountDownLatch latch = new CountDownLatch(1);
        final AtomicReference<IBinder> ref = new AtomicReference<IBinder>();
        ServiceConnection conn = new ServiceConnection() {
            @Override public void onServiceConnected(ComponentName name, IBinder service) {
                ref.set(service);
                latch.countDown();
            }
            @Override public void onServiceDisconnected(ComponentName name) {
                ref.set(null);
            }
        };
        boolean bound = false;
        try {
            Intent intent = new Intent(StockTransport.USB_DIRECT_ACTION)
                .setComponent(ComponentName.unflattenFromString(StockTransport.USB_DIRECT_COMPONENT));
            bound = app.bindService(intent, conn, Context.BIND_AUTO_CREATE);
            if (!bound) return null;
            if (!latch.await(BIND_TIMEOUT_MS, TimeUnit.MILLISECONDS)) return null;
            IBinder binder = ref.get();
            if (binder == null) return null;
            return transactPlayInfo(binder);
        } catch (Throwable ignored) {
            return null;
        } finally {
            // 1.0.142: bindService 가 false 여도 연결 객체가 등록돼 남으므로(Android 문서) 실패해도 해제한다(매번 새 연결이라 쌓였음).
            try { app.unbindService(conn); } catch (Throwable ignored) { }
        }
    }

    static PlayInfo transactPlayInfo(IBinder binder) {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(StockTransport.USB_DIRECT_DESCRIPTOR);
            if (!binder.transact(USB_TX_GET_CURRENT_PLAY_INFO, data, reply, 0)) return null;
            reply.readException();
            if (reply.dataAvail() < 4 || reply.readInt() == 0) return null;
            long realDur = transactInt(binder, USB_TX_GET_DURATION);
            long realPos = transactInt(binder, USB_TX_GET_POSITION);
            if (!StockMedia.isValidDuration(realDur)) realDur = -1L;
            if (realPos < 0 || (realDur > 0 && realPos > realDur + 2000L)) realPos = -1L;
            return parsePlayInfo(reply, realPos, realDur);
        } catch (Throwable failure) {
            Log.w(TAG, "getCurrentPlayInfo failed: " + failure.getClass().getSimpleName());
            return null;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    static int transactInt(IBinder binder, int txCode) {
        if (binder == null) return -1;
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(StockTransport.USB_DIRECT_DESCRIPTOR);
            if (!binder.transact(txCode, data, reply, 0)) return -1;
            reply.readException();
            return reply.dataAvail() >= 4 ? reply.readInt() : -1;
        } catch (Throwable ignored) {
            return -1;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    /** HKMC_USBMusic IPlayInfo(a/a/p) + IFileInfo(a/a/k) Parcel 직렬화 순서에 맞춰 방어적으로 읽는다. */
    private static PlayInfo parsePlayInfo(Parcel reply, long realPos, long realDur) {
        if (reply.dataAvail() < 8) return null;
        int audioId = reply.readInt();                     // foff=0x28 (gC)
        // writeParcelable(IFileInfo tE): className String (null이면 생략) + IFileInfo fields
        String fileInfoClass = reply.readString();
        String fullPath = "";
        if (fileInfoClass != null && !fileInfoClass.isEmpty()) {
            if (reply.dataAvail() < 4) return null;
            reply.readByte();                              // a/a/k foff=0x28 (dn)
            fullPath = safeStr(reply.readString(), 512);   // a/a/k foff=0x0c (do -> fullPath)
            reply.readString();                            // a/a/k foff=0x10 (dp -> dirName)
            reply.readString();                            // a/a/k foff=0x14 (dq -> dirPath)
            reply.readString();                            // a/a/k foff=0x08 (mName)
            if (reply.dataAvail() < 16) return null;
            reply.readLong();                              // a/a/k foff=0x18 (dr -> size)
            reply.readByte();                              // a/a/k foff=0x20 (ds)
            reply.readByte();                              // a/a/k foff=0x24 (dt)
        }
        String title = safeStr(reply.readString(), 160);   // foff=0x0c (mTitleName)
        String artist = safeStr(reply.readString(), 120);  // foff=0x10 (mArtistName)
        // HKMC_USBMusic.odex list/f.<clinit> 검증: gE(long)는 재생시간이 아니라 MediaStore date_added 타임스탬프!
        // Parcel 오프셋 유지를 위해 반드시 readLong()으로 읽고 버린다(Claude 검수 #1 반영).
        long rawDateAdded = reply.dataAvail() >= 8 ? reply.readLong() : -1L;
        String album = reply.dataAvail() >= 4 ? safeStr(reply.readString(), 120) : ""; // foff=0x14 (mAlbumName)
        int albumId = reply.dataAvail() >= 4 ? reply.readInt() : -1;     // foff=0x20 (dx)
        Log.i(TAG, "playInfo audioId=" + audioId + " albumId=" + albumId + " gE=" + rawDateAdded
            + " dur=" + realDur + " pos=" + realPos);
        return new PlayInfo(audioId, albumId, fullPath, title, artist, album, realPos, realDur);
    }

    private PlayInfo queryMediaStoreByTrack(String title, String artist) {
        Uri[] uris = {
            MediaStore.Audio.Media.getContentUri("external_udisk"),
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        };
        String normTitle = norm(title);
        String normArtist = norm(artist);
        ContentResolver cr = appContext.getContentResolver();
        String[] proj = {
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.ALBUM_ID,
            MediaStore.Audio.Media.DATA,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM,
            MediaStore.Audio.Media.DURATION
        };
        for (int u = 0; u < uris.length; u++) {
            Cursor c = null;
            try {
                String sel = u == 1
                    ? "(" + MediaStore.Audio.Media.DATA + " LIKE '/storage/usb%' OR "
                        + MediaStore.Audio.Media.DATA + " LIKE '/mnt/media_rw/usb%')"
                    : null;
                c = cr.query(uris[u], proj, sel, null, null);
                if (c == null) continue;
                int iId = c.getColumnIndex(MediaStore.Audio.Media._ID);
                int iAlbId = c.getColumnIndex(MediaStore.Audio.Media.ALBUM_ID);
                int iData = c.getColumnIndex(MediaStore.Audio.Media.DATA);
                int iTitle = c.getColumnIndex(MediaStore.Audio.Media.TITLE);
                int iArtist = c.getColumnIndex(MediaStore.Audio.Media.ARTIST);
                int iAlbum = c.getColumnIndex(MediaStore.Audio.Media.ALBUM);
                int iDur = c.getColumnIndex(MediaStore.Audio.Media.DURATION);
                PlayInfo fallback = null;
                int scanned = 0;
                while (c.moveToNext() && scanned++ < 2000) {
                    String p = iData >= 0 ? safeStr(c.getString(iData), 512) : "";
                    String t = iTitle >= 0 ? safeStr(c.getString(iTitle), 160) : "";
                    String a = iArtist >= 0 ? safeStr(c.getString(iArtist), 120) : "";
                    String base = fileBase(p);
                    if (!normTitle.equals(norm(t)) && !normTitle.equals(norm(base))) continue;
                    int id = (iId >= 0 && !c.isNull(iId)) ? c.getInt(iId) : -1;
                    int albId = (iAlbId >= 0 && !c.isNull(iAlbId)) ? c.getInt(iAlbId) : -1;
                    String al = iAlbum >= 0 ? safeStr(c.getString(iAlbum), 120) : "";
                    long dur = (iDur >= 0 && !c.isNull(iDur)) ? c.getLong(iDur) : -1L;
                    PlayInfo hit = new PlayInfo(id, albId, p, t, a, al, -1L, dur);
                    if (normArtist.isEmpty() || normArtist.equals(norm(a))) return hit;
                    if (fallback == null) fallback = hit;
                }
                if (fallback != null) return fallback;
            } catch (Throwable ignored) {
            } finally {
                if (c != null) try { c.close(); } catch (Throwable ignored) { }
            }
        }
        return null;
    }

    private byte[] readContentUriBytes(Uri uri) {
        InputStream in = null;
        try {
            in = appContext.getContentResolver().openInputStream(uri);
            if (in == null) return null;
            ByteArrayOutputStream out = new ByteArrayOutputStream(8192);
            byte[] buf = new byte[8192];
            int total = 0;
            int n;
            while ((n = in.read(buf)) != -1) {
                total += n;
                if (total > MAX_BYTES) return null;
                out.write(buf, 0, n);
            }
            return total >= 32 ? out.toByteArray() : null;
        } catch (Throwable ignored) {
            return null;
        } finally {
            if (in != null) try { in.close(); } catch (IOException ignored) { }
        }
    }

    private static byte[] readFolderCover(String audioPath) {
        if (audioPath == null || audioPath.isEmpty()) return null;
        File parent = new File(audioPath).getParentFile();
        if (parent == null || !parent.isDirectory()) return null;
        String[] names = { "cover.jpg", "folder.jpg", "albumart.jpg", "Cover.jpg", "Folder.jpg", "cover.png", "folder.png" };
        for (int i = 0; i < names.length; i++) {
            File img = new File(parent, names[i]);
            if (!img.isFile() || !img.canRead() || img.length() < 32 || img.length() > MAX_BYTES) continue;
            FileInputStream in = null;
            try {
                byte[] buf = new byte[(int) img.length()];
                in = new FileInputStream(img);
                int off = 0;
                while (off < buf.length) {
                    int n = in.read(buf, off, buf.length - off);
                    if (n <= 0) break;
                    off += n;
                }
                if (off == buf.length) return buf;
            } catch (Throwable ignored) {
            } finally {
                if (in != null) try { in.close(); } catch (IOException ignored) { }
            }
        }
        return null;
    }

    private static String resolveReadablePath(String path) {
        if (path == null || path.isEmpty()) return "";
        File f = new File(path);
        if (f.isFile() && f.canRead()) return f.getAbsolutePath();
        if (path.startsWith("/storage/usb")) {
            File alt = new File("/mnt/media_rw/" + path.substring("/storage/".length()));
            if (alt.isFile() && alt.canRead()) return alt.getAbsolutePath();
        } else if (path.startsWith("/mnt/media_rw/usb")) {
            File alt = new File("/storage/" + path.substring("/mnt/media_rw/".length()));
            if (alt.isFile() && alt.canRead()) return alt.getAbsolutePath();
        }
        return "";
    }

    private void emitImage(String image) {
        String next = image == null ? "" : image;
        if (next.equals(lastImage)) return;
        lastImage = next;
        listener.changed(next);
    }

    private void emitSearching(boolean on) {
        if (searching == on) return;
        searching = on;
        listener.searching(on);
    }

    private static String peekCache(String key) {
        synchronized (CACHE_LOCK) {
            String hit = coverCache.get(key);
            return hit != null ? hit : "";
        }
    }

    private static void putCache(String key, String image) {
        if (key == null || key.isEmpty() || image == null || image.isEmpty()) return;
        synchronized (CACHE_LOCK) {
            coverCache.put(key, image);
            Iterator<String> it = coverCache.keySet().iterator();
            while (coverCache.size() > CACHE_MAX && it.hasNext()) {
                it.next();
                it.remove();
            }
        }
    }

    private static String cleanTag(String s) {
        if (s == null) return "";
        String t = s.trim();
        if (t.isEmpty() || "<unknown>".equalsIgnoreCase(t) || "unknown".equalsIgnoreCase(t)) return "";
        return t.length() > 140 ? t.substring(0, 140) : t;
    }

    private static String safeStr(String s, int maxLen) {
        if (s == null) return "";
        String t = s.trim();
        return t.length() > maxLen ? t.substring(0, maxLen) : t;
    }

    private static String fileBase(String path) {
        if (path == null || path.isEmpty()) return "";
        int slash = path.lastIndexOf('/');
        String name = slash >= 0 ? path.substring(slash + 1) : path;
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot).trim() : name.trim();
    }

    private static String norm(String s) {
        if (s == null || s.isEmpty()) return "";
        String t = s.trim().toLowerCase(Locale.US);
        if (BroadcastCoverArt.isAudioFilePath(t)) {
            int dot = t.lastIndexOf('.');
            if (dot > 0) t = t.substring(0, dot).trim();
        }
        return MULTI_WS.matcher(t).replaceAll(" ");
    }

    /** 썸네일 서빙(UsbMusicClient) 공용: MediaStore external_udisk 앨범아트 → 임베디드 ID3 순서로 경량 추출. */
    static byte[] readAlbumArtFast(Context context, int albumId) {
        if (context == null || albumId <= 0) return null;
        InputStream in = null;
        try {
            in = context.getContentResolver().openInputStream(ContentUris.withAppendedId(UDISK_ALBUMART, albumId));
            if (in == null) return null;
            ByteArrayOutputStream out = new ByteArrayOutputStream(8192);
            byte[] buf = new byte[8192];
            int total = 0, n;
            while ((n = in.read(buf)) != -1) {
                total += n;
                if (total > MAX_BYTES) return null;
                out.write(buf, 0, n);
            }
            return total >= 32 ? out.toByteArray() : null;
        } catch (Throwable ignored) {
            return null;
        } finally {
            if (in != null) try { in.close(); } catch (IOException ignored) { }
        }
    }

    static byte[] readEmbeddedArt(Context context, int audioId, String fullPath) {
        if (context == null) return null;
        String readable = resolveReadablePath(fullPath);
        if (!readable.isEmpty()) {
            MediaMetadataRetriever mmr = null;
            try {
                mmr = new MediaMetadataRetriever();
                mmr.setDataSource(readable);
                byte[] pic = mmr.getEmbeddedPicture();
                if (pic != null && pic.length >= 32 && pic.length <= MAX_BYTES) return pic;
            } catch (Throwable ignored) {
            } finally {
                if (mmr != null) try { mmr.release(); } catch (Throwable ignored) { }
            }
            byte[] folder = readFolderCover(readable);
            if (folder != null) return folder;
        }
        if (audioId > 0) {
            MediaMetadataRetriever mmr = null;
            try {
                Uri contentUri = ContentUris.withAppendedId(
                    MediaStore.Audio.Media.getContentUri("external_udisk"), audioId);
                mmr = new MediaMetadataRetriever();
                mmr.setDataSource(context, contentUri);
                byte[] pic = mmr.getEmbeddedPicture();
                if (pic != null && pic.length >= 32 && pic.length <= MAX_BYTES) return pic;
            } catch (Throwable ignored) {
            } finally {
                if (mmr != null) try { mmr.release(); } catch (Throwable ignored) { }
            }
        }
        return null;
    }

    private static long parseDurStr(String raw) {
        if (raw == null || raw.isEmpty()) return -1L;
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException ignored) {
            return -1L;
        }
    }

    private static String shortName(String path) {
        if (path == null || path.isEmpty()) return "-";
        int slash = path.lastIndexOf('/');
        return slash >= 0 ? path.substring(slash + 1) : path;
    }
}
