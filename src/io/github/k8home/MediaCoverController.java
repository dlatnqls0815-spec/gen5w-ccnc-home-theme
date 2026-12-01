package io.github.k8home;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

/**
 * Unified album-art controller shared by HomeActivity, NavBarService, and CornerService.
 *
 * Priority per track:
 *   3 = Broadcast artwork_raw_image (CarPlay, Android Auto, BT; 멜론·지니 순정 송신기는 이 값을 채우지 않는다)
 *   2 = Bluetooth AVRCP BIP file (/mnt/bt_cover_art/ via BluetoothCoverArt)
 *   1 = Online cover fallback (OnlineCoverArt: iTunes -> NetEase)
 *
 * All Listener callbacks run on the main thread and are guarded by track generation, raw sequence,
 * and online request id.
 */
final class MediaCoverController {
    private static final int PRIO_NONE = 0;
    private static final int PRIO_ONLINE = 1;
    private static final int PRIO_BIP = 2;
    private static final int PRIO_BROADCAST = 3;

    private static final long DELAY_BT_ONLINE_MS = 2500L;
    private static final long DELAY_STREAM_ONLINE_MS = 1000L;
    private static final long DELAY_USB_ONLINE_MS = 300L;
    private static final long SEARCHING_CAP_MS = 12000L;

    private final Context appContext;
    private final BluetoothCoverArt.Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final BluetoothCoverArt btCover;

    private String currentSource = "";
    private String currentTitle = "";
    private String currentArtist = "";
    private String currentTrackKey = "";
    private int generation;
    private int rawSeq;
    private int onlineReqId;
    private int shownPriority = PRIO_NONE;
    private String shownImage = "";
    private int confirmedRawHash;
    private int failedRawHash;   // 디코딩에 실패한 방송 표지: 같은 곡 동안 1초 방송마다 다시 풀지 않는다(검수 2026-12-01)
    private int pendingRawHash;
    private boolean searchingState;
    private boolean btSearching;
    private String onlineAttemptedKey = "";
    private boolean onlineInProgress;
    private boolean closed;

    private Runnable pendingOnline;
    private long searchingSince;   // 이번 쉬머를 켠 때(uptime). 할 일이 남아도 40초를 넘기면 끈다
    private final Runnable stopSearching = new Runnable() {
        @Override public void run() {
            // 방송 표지 디코딩·온라인 검색이 아직 돌면 쉬머를 끄지 않는다: 전엔 12초에 꺼져 표지가 오기 전에 효과만 사라졌다(실차 2026-12-01)
            boolean pending = pendingRawHash != 0 || onlineInProgress || pendingOnline != null;
            if (pending && android.os.SystemClock.uptimeMillis() - searchingSince < 40000L) {
                main.postDelayed(this, 2000);
                return;
            }
            btSearching = false;
            setSearching(false);
        }
    };

    MediaCoverController(Context context, BluetoothCoverArt.Listener listener) {
        this.appContext = context.getApplicationContext();
        this.listener = listener;
        OnlineCoverArt.init(appContext);
        this.btCover = new BluetoothCoverArt(appContext, new BluetoothCoverArt.Listener() {
            @Override public void changed(String image) {
                if (closed || !"bt".equals(currentSource)) return;
                if (image != null && !image.isEmpty()) {
                    if (shownPriority <= PRIO_BIP) {
                        cancelPendingOnline();
                        btSearching = false;
                        emit(PRIO_BIP, image);
                        setSearching(false);
                    }
                } else if (shownPriority == PRIO_BIP) {
                    emit(PRIO_NONE, "");
                }
            }

            @Override public void searching(boolean on) {
                if (closed || !"bt".equals(currentSource)) return;
                btSearching = on;
                refreshSearching();
            }
        });
    }

    /** Clears cover state (e.g. when view is hidden or audio stopped). */
    void clear() {
        update(StockMedia.EMPTY, 0);
    }

    /** Updates cover art tracking for the latest StockMedia snapshot (must be called on main thread). */
    void update(StockMedia media, long btNotBefore) {
        if (closed) return;
        if (media == null) media = StockMedia.EMPTY;
        final String source = media.source == null ? "" : media.source;
        final String title = media.title == null ? "" : media.title;
        final String artist = media.artist == null ? "" : media.artist;

        if (!supportsCover(source) || title.isEmpty() || media.placeholderTitle || isPlaceholder(title, artist)) {
            if (!currentTrackKey.isEmpty() || !shownImage.isEmpty() || searchingState) {
                generation++;
                rawSeq++;
                onlineReqId++;
                currentSource = source;
                currentTitle = "";
                currentArtist = "";
                currentTrackKey = "";
                confirmedRawHash = 0;
                failedRawHash = 0;
                pendingRawHash = 0;
                btSearching = false;
                onlineAttemptedKey = "";
                cancelPendingOnline();
                main.removeCallbacks(stopSearching);
                btCover.setTrack("");
                setSearching(false);
                emit(PRIO_NONE, "");
            } else {
                currentSource = source;
                btCover.setTrack("");
            }
            return;
        }

        final String nextTrackKey = source + "\n" + title + "\n" + artist;
        final boolean sameSource = source.equals(currentSource);
        final boolean sameTitle = sameSource && title.equals(currentTitle);
        final boolean artistFillIn = sameTitle && currentArtist.isEmpty() && !artist.isEmpty();
        final boolean sameTrack = nextTrackKey.equals(currentTrackKey);
        final String oKey = onlineKey(title, artist);
        OnlineCoverArt.setLatestTrackKey(oKey);

        if (!sameTrack && !artistFillIn) {
            generation++;
            rawSeq++;
            onlineReqId++;
            currentSource = source;
            currentTitle = title;
            currentArtist = artist;
            currentTrackKey = nextTrackKey;
            shownPriority = PRIO_NONE;
            confirmedRawHash = 0;
            failedRawHash = 0;
            pendingRawHash = 0;
            btSearching = false;
            onlineAttemptedKey = "";
            cancelPendingOnline();
            main.removeCallbacks(stopSearching);

            String immediateRaw = media.artworkHash != 0 ? OnlineCoverArt.peekRaw(media.artworkHash) : "";
            if (!immediateRaw.isEmpty()) {
                confirmedRawHash = media.artworkHash;
                emit(PRIO_BROADCAST, immediateRaw);
                btCover.setTrack("bt".equals(source) ? title + "\n" + artist : "", btNotBefore);
                setSearching(false);
                return;
            }
            if (!"bt".equals(source)) {
                btCover.setTrack("");
                String onlineMem = OnlineCoverArt.peekMemory(oKey);
                if (!onlineMem.isEmpty() && media.artworkBytes == null) {
                    onlineAttemptedKey = oKey;
                    emit(PRIO_ONLINE, onlineMem);
                    setSearching(false);
                } else {
                    setSearching(true);
                    emit(PRIO_NONE, "");
                    main.postDelayed(stopSearching, SEARCHING_CAP_MS);
                }
            } else {
                setSearching(true);
                emit(PRIO_NONE, "");
                btCover.setTrack(title + "\n" + artist, btNotBefore);
                if (shownPriority == PRIO_NONE) {
                    main.postDelayed(stopSearching, SEARCHING_CAP_MS);
                }
            }
        } else {
            currentSource = source;
            currentTitle = title;
            currentArtist = artist;
            currentTrackKey = nextTrackKey;
            if (artistFillIn && shownPriority < PRIO_BIP) {
                onlineReqId++;
                onlineAttemptedKey = "";
                cancelPendingOnline();
            }
            if ("bt".equals(source)) {
                btCover.setTrack(title + "\n" + artist, btNotBefore);
            }
        }

        final int reqGen = generation;

        // Priority 3: broadcast artwork_raw_image (confirmedRawHash only recorded after valid decode).
        if (media.artworkBytes != null && media.artworkHash != 0
                && media.artworkHash != confirmedRawHash && media.artworkHash != pendingRawHash
                && media.artworkHash != failedRawHash) {
            final int hash = media.artworkHash;
            pendingRawHash = hash;
            final int myRawSeq = ++rawSeq;
            OnlineCoverArt.encodeRawAsync(media.artworkBytes, hash, new OnlineCoverArt.Callback() {
                @Override public void done(final String image) {
                    main.post(new Runnable() {
                        @Override public void run() {
                            if (closed || generation != reqGen || rawSeq != myRawSeq) return;
                            if (pendingRawHash == hash) pendingRawHash = 0;
                            if (image == null || image.isEmpty()) {   // 깨진 배열은 기존 유효 표지를 지우지 않는다
                                failedRawHash = hash;
                                refreshSearching();
                                return;
                            }
                            confirmedRawHash = hash;
                            cancelPendingOnline();
                            btSearching = false;
                            emit(PRIO_BROADCAST, image);
                            setSearching(false);
                        }
                    });
                }
            });
        }

        // Priority 1: one-shot delayed online fallback (at most once per (generation, onlineKey)).
        if (shownPriority == PRIO_NONE && !oKey.equals(onlineAttemptedKey)) {
            onlineAttemptedKey = oKey;
            onlineInProgress = true;
            final int myOnlineId = ++onlineReqId;
            long delay = "bt".equals(source) ? DELAY_BT_ONLINE_MS
                : "usb".equals(source) ? DELAY_USB_ONLINE_MS : DELAY_STREAM_ONLINE_MS;
            final String lookupTitle = title;
            final String lookupArtist = artist;
            final long lookupDur = media.duration;
            pendingOnline = new Runnable() {
                @Override public void run() {
                    pendingOnline = null;
                    if (closed || generation != reqGen || onlineReqId != myOnlineId || shownPriority >= PRIO_BIP) {
                        if (onlineReqId == myOnlineId) {
                            onlineInProgress = false;
                            refreshSearching();
                        }
                        return;
                    }
                    OnlineCoverArt.request(appContext, oKey, lookupTitle, lookupArtist, lookupDur, new OnlineCoverArt.Callback() {
                        @Override public void done(final String image) {
                            main.post(new Runnable() {
                                @Override public void run() {
                                    if (closed || generation != reqGen || onlineReqId != myOnlineId) return;
                                    onlineInProgress = false;
                                    if (image != null && !image.isEmpty() && shownPriority < PRIO_BIP) {
                                        btSearching = false;
                                        emit(PRIO_ONLINE, image);
                                        setSearching(false);
                                    } else {
                                        refreshSearching();
                                    }
                                }
                            });
                        }
                    });
                }
            };
            if (!OnlineCoverArt.peekMemory(oKey).isEmpty()) delay = 0;
            main.postDelayed(pendingOnline, delay);
        }
    }

    /**
     * 표지가 아직 없을 때 온라인 검색을 한 번 더(재생 시트·분할 칸을 열 때). 멜론·지니는 순정 위젯 방송에 표지 바이트가 없다
     * (WidgetSender 에 표지 값을 넣는 곳이 없음, 2026-12-02 덤프) → 온라인 검색뿐인데, 곡이 바뀌던 때 다른 곡 요청에 밀려 빈 값으로
     * 끝나면(latestOnlineKey) 같은 곡 동안 다시 찾지 않아 시트에 표지가 안 나왔다.
     */
    void retryIfMissing(StockMedia media) {
        if (closed || media == null || shownPriority != PRIO_NONE || onlineInProgress || pendingOnline != null
                || pendingRawHash != 0) return;
        String key = media.source + "\n" + media.title + "\n" + media.artist;
        if (currentTrackKey.isEmpty() || !key.equals(currentTrackKey)) return;
        onlineAttemptedKey = "";
        update(media, 0);
        if (onlineInProgress || pendingOnline != null) {
            setSearching(true);
            main.removeCallbacks(stopSearching);
            main.postDelayed(stopSearching, SEARCHING_CAP_MS);
        }
    }

    void close() {
        closed = true;
        generation++;
        rawSeq++;
        onlineReqId++;
        cancelPendingOnline();
        main.removeCallbacks(stopSearching);
        btCover.close();
    }

    private void cancelPendingOnline() {
        if (pendingOnline != null) {
            main.removeCallbacks(pendingOnline);
            pendingOnline = null;
        }
        onlineInProgress = false;
    }

    private void refreshSearching() {
        if (shownPriority > PRIO_NONE) {
            setSearching(false);
            return;
        }
        boolean pending = onlineInProgress || pendingRawHash != 0 || pendingOnline != null;   // 아직 올 표지가 있으면 계속
        boolean active = "bt".equals(currentSource) ? (btSearching || pending) : pending;
        setSearching(active);
    }

    private void emit(int priority, String image) {
        String next = image == null ? "" : image;
        shownPriority = next.isEmpty() ? PRIO_NONE : priority;
        if (next.equals(shownImage)) return;
        shownImage = next;
        listener.changed(next);
    }

    private void setSearching(boolean on) {
        if (!on) main.removeCallbacks(stopSearching);
        if (on && !searchingState) searchingSince = android.os.SystemClock.uptimeMillis();
        if (searchingState == on) return;
        searchingState = on;
        listener.searching(on);
    }

    private static boolean supportsCover(String source) {
        return "bt".equals(source) || "usb".equals(source) || "melon".equals(source)
            || "genie".equals(source) || "carplay".equals(source) || "aa".equals(source);
    }

    private static boolean isPlaceholder(String title, String artist) {
        if (!artist.isEmpty()) return false;
        return "블루투스 오디오".equals(title) || "USB 음악".equals(title) || "멜론".equals(title)
            || "지니 뮤직".equals(title) || "CarPlay".equals(title) || "Android Auto".equals(title)
            || "미디어 정보 대기".equals(title);
    }

    private static String onlineKey(String title, String artist) {
        return title.trim() + "\n" + artist.trim();
    }
}
