package io.github.k8home;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

/**
 * Unified album-art controller shared by HomeActivity, NavBarService, and CornerService.
 *
 * Priority per track:
 *   3 = Broadcast artwork_raw_image (CarPlay, Android Auto, real BT broadcast — default placeholder filtered in StockMedia)
 *   2 = Broadcast artwork_uri (USB Music content:// or file:// via BroadcastCoverArt)
 *   1 = Local cover source:
 *       - Bluetooth AVRCP BIP file (/mnt/bt_cover_art/ via BluetoothCoverArt)
 *       - Melon / Genie Glide disk cache via system-uid helper (StreamingCoverArt)
 *
 * All Listener callbacks run on the main thread and are guarded by track generation and sequence IDs.
 */
final class MediaCoverController {
    private static final int PRIO_NONE = 0;
    private static final int PRIO_LOCAL = 1;
    private static final int PRIO_URI = 2;
    private static final int PRIO_BROADCAST = 3;

    private static final long SEARCHING_CAP_MS = 25000L;

    private final Context appContext;
    private final BluetoothCoverArt.Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final BluetoothCoverArt btCover;
    private final StreamingCoverArt streamCover;
    private final UsbCoverArt usbCover;

    private String currentSource = "";
    private String currentTitle = "";
    private String currentArtist = "";
    private String currentTrackKey = "";
    private int currentUsbAudioId = -1;
    private String currentUsbPath = "";
    private String currentUsbRawFile = "";
    private int generation;
    private int rawSeq;
    private int uriSeq;
    private int shownPriority = PRIO_NONE;
    private String shownImage = "";
    private int confirmedRawHash;
    private int failedRawHash;   // 디코딩에 실패한 방송 표지: 같은 곡 동안 1초 방송마다 다시 풀지 않는다(검수 2026-12-01)
    private int pendingRawHash;
    private String confirmedUri = "";
    private String failedUri = "";
    private String pendingUri = "";
    private boolean searchingState;
    private boolean btSearching;
    private boolean streamSearching;
    private boolean usbSearching;
    private boolean closed;
    private static final long RAW_COALESCE_MS = 250L;
    private Runnable rawDebounceTask;

    /** 첫 방송 표지는 0ms 즉시 표시, 같은 곡에서 연달아 오는 재인코딩 버스트(AA 등)는 250ms 합쳐 마지막 프레임만 디코딩. */
    static long rawDecodeDelayMs(int currentShownPriority) {
        return currentShownPriority >= PRIO_BROADCAST ? RAW_COALESCE_MS : 0L;
    }

    private void cancelRawDebounce() {
        if (rawDebounceTask != null) {
            main.removeCallbacks(rawDebounceTask);
            rawDebounceTask = null;
        }
    }
    /**
     * 1.0.131: 내비·다른 화면에 갔다 홈으로 오면 순정이 "지금 곡"을 다시 보내는데, 그 사이 빈 제목·다른 음원 방송이 끼면
     * 표지를 지우고 같은 곡이 다시 와도 처음부터 찾았다. 최근 곡 표지를 기억해 두고 같은 곡이 다시 오면 바로 보여 준다.
     * 1.0.142: 화면마다 따로 두던 기억(6곡)을 앱 전체가 같이 쓰는 CoverStore(메모리 10곡 + 디스크 24곡)로 바꿨다.
     * 홈·하단바·분할 칸·모서리가 같은 표지를 공유하고, 시동 직후에도 저장해 둔 표지를 지금 곡과 대조해 복원한다.
     */
    private final CoverStore store;
    private final String owner;
    private final CoverStore.Listener storeListener = new CoverStore.Listener() {
        @Override public void coverAvailable(String source, String title, String artist, String image) {
            if (closed || image == null || image.isEmpty() || shownPriority > PRIO_NONE) return;
            if (!sameTrackLoosely(source, title, artist)) return;
            btSearching = false;
            streamSearching = false;
            usbSearching = false;
            showKept(image);
        }
    };
    private boolean keptShown;   // 지금 보이는 것이 기억해 둔 표지(찾기가 "없음"을 알려도 지우지 않음)

    private long searchingSince;   // 이번 쉬머를 켠 때(uptime). 할 일이 남아도 40초를 넘기면 끈다
    private final Runnable stopSearching = new Runnable() {
        @Override public void run() {
            boolean pending = pendingRawHash != 0 || !pendingUri.isEmpty();
            if (pending && android.os.SystemClock.uptimeMillis() - searchingSince < 40000L) {
                main.postDelayed(this, 2000);
                return;
            }
            btSearching = false;
            streamSearching = false;
            usbSearching = false;
            setSearching(false);
            if ("usb".equals(currentSource) && shownPriority == PRIO_NONE && !shownImage.isEmpty()) emit(PRIO_NONE, "");
        }
    };

    MediaCoverController(Context context, BluetoothCoverArt.Listener listener) {
        this.appContext = context.getApplicationContext();
        this.listener = listener;
        this.store = CoverStore.get(appContext);
        this.owner = context.getClass().getSimpleName();
        store.addListener(storeListener);
        this.btCover = new BluetoothCoverArt(appContext, new BluetoothCoverArt.Listener() {
            @Override public void changed(String image) {
                if (closed || !"bt".equals(currentSource)) return;
                if (image != null && !image.isEmpty()) {
                    if (shownPriority <= PRIO_LOCAL) {
                        btSearching = false;
                        emit(PRIO_LOCAL, image);
                        setSearching(false);
                    }
                } else if (shownPriority == PRIO_LOCAL && !keptShown) {
                    emit(PRIO_NONE, "");
                }
            }

            @Override public void searching(boolean on) {
                if (closed || !"bt".equals(currentSource)) return;
                btSearching = on;
                refreshSearching();
            }
        });
        this.streamCover = new StreamingCoverArt(appContext, new BluetoothCoverArt.Listener() {
            @Override public void changed(String image) {
                if (closed || !StockMedia.isStreaming(currentSource)) return;
                if (image != null && !image.isEmpty()) {
                    if (shownPriority <= PRIO_LOCAL) {
                        streamSearching = false;
                        emit(PRIO_LOCAL, image);
                        setSearching(false);
                    }
                } else if (shownPriority == PRIO_LOCAL && !keptShown) {
                    emit(PRIO_NONE, "");
                }
            }

            @Override public void searching(boolean on) {
                if (closed || !StockMedia.isStreaming(currentSource)) return;
                streamSearching = on;
                refreshSearching();
            }
        });
        this.usbCover = new UsbCoverArt(appContext, new BluetoothCoverArt.Listener() {
            @Override public void changed(String image) {
                if (closed || !"usb".equals(currentSource)) return;
                if (image != null && !image.isEmpty()) {
                    if (shownPriority <= PRIO_LOCAL) {
                        usbSearching = false;
                        emit(PRIO_LOCAL, image);
                        setSearching(false);
                    }
                } else if (!keptShown && (shownPriority == PRIO_LOCAL || (shownPriority == PRIO_NONE && !shownImage.isEmpty()))) {
                    // 같은 USB 다음 곡에서 깜빡임 방지로 남겨 둔 앞 곡 표지(PRIO_NONE)도 새 곡 표지가 없으면 비운다(검수 test124).
                    emit(PRIO_NONE, "");
                }
            }

            @Override public void searching(boolean on) {
                if (closed || !"usb".equals(currentSource)) return;
                usbSearching = on;
                refreshSearching();
            }
        });
    }

    void setUsbMetaListener(UsbCoverArt.MetaListener listener) {
        usbCover.setMetaListener(listener);
    }

    void probeUsbNow() {
        if (closed) return;
        usbCover.probeNow();
    }

    /** 멜론·지니 재생 목록 DB 에서 표지 URL 이 새로 채워졌을 때 현재 곡 표지가 비어 있으면 즉시 재시도한다. */
    void retryStreamCoverIfMissing(StockMedia media) {
        if (closed || media == null || !StockMedia.isStreaming(currentSource)) return;
        if (!shownImage.isEmpty()) return;
        if (!currentSource.equals(media.source)) return;
        streamCover.retrySeeded();
    }

    /**
     * USB 바인더/ID3 메타 보강으로 제목·가수·식별자만 갱신됐을 때 호출한다.
     * 기존 update() 를 다시 부르면 sameTitle=false 로 판단해 표지를 지우고(PRIO_NONE) 재조회하며 2~3회 깜빡인다(버그 3).
     * 표시 중인 표지를 그대로 유지하면서 키·식별자만 최신 값으로 맞춘다.
     */
    void notifyUsbMetaEnriched(StockMedia media) {
        if (closed || media == null || !"usb".equals(media.source) || !"usb".equals(currentSource)) return;
        String nextTitle = media.title == null ? "" : media.title;
        String nextArtist = media.artist == null ? "" : media.artist;
        String nextKey = "usb\n" + nextTitle + "\n" + nextArtist;
        currentTitle = nextTitle;
        currentArtist = nextArtist;
        currentTrackKey = nextKey;
        if (media.usbAudioId > 0) currentUsbAudioId = media.usbAudioId;
        if (!media.usbFullPath.isEmpty()) currentUsbPath = media.usbFullPath;
        if (!media.rawFilename.isEmpty()) currentUsbRawFile = media.rawFilename;
        usbCover.updateTrackIdentity(nextKey, nextTitle, nextArtist);
    }

    /** Clears cover state (e.g. when view is hidden or audio stopped). */
    void clear() {
        update(StockMedia.EMPTY, 0);
    }

    /** Updates cover art tracking for the latest StockMedia snapshot (must be called on main thread). */
    void update(StockMedia media, long notBefore) {
        if (closed) return;
        if (media == null) media = StockMedia.EMPTY;
        final String source = media.source == null ? "" : media.source;
        final String title = media.title == null ? "" : media.title;
        final String artist = media.artist == null ? "" : media.artist;
        final String artworkUri = media.artworkUri == null ? "" : media.artworkUri;

        final String station = StationArt.isStationSource(source) ? StationArt.nameOf(media) : "";
        final String stationKey = station.isEmpty() ? "" : StationArt.cacheKey(source, station);
        // 같은 방송이 되풀이해 와도(순정은 신호 세기만 바뀌어도 보낸다) 표지를 지웠다 다시 그리지 않는다.
        if (!stationKey.isEmpty() && stationKey.equals(currentStation)) { currentSource = source; return; }
        currentStation = stationKey;
        if (!supportsCover(source) || title.isEmpty() || media.placeholderTitle || isPlaceholder(title, artist)) {
            if (!currentTrackKey.isEmpty() || !shownImage.isEmpty() || searchingState) {
                generation++;
                rawSeq++;
                uriSeq++;
                currentSource = source;
                currentTitle = "";
                currentArtist = "";
                currentTrackKey = "";
                currentUsbAudioId = -1;
                currentUsbPath = "";
                currentUsbRawFile = "";
                confirmedRawHash = 0;
                failedRawHash = 0;
                pendingRawHash = 0;
                confirmedUri = "";
                failedUri = "";
                pendingUri = "";
                btSearching = false;
                streamSearching = false;
                usbSearching = false;
                cancelRawDebounce();
                main.removeCallbacks(stopSearching);
                btCover.setTrack("");
                streamCover.setTrack("", 0L);
                if ("usb".equals(source)) usbCover.setTrack("usb-pending", "", "");
                else usbCover.setTrack("", "", "");
                setSearching(false);
                emit(PRIO_NONE, "");
            } else {
                currentSource = source;
                btCover.setTrack("");
                streamCover.setTrack("", 0L);
                if ("usb".equals(source)) usbCover.setTrack("usb-pending", "", "");
                else usbCover.setTrack("", "", "");
            }
            if (!station.isEmpty()) showStation(source, station, stationKey);
            return;
        }

        final String nextTrackKey = source + "\n" + title + "\n" + artist;
        final boolean sameSource = source.equals(currentSource);
        final boolean sameTitle = sameSource && title.equals(currentTitle);
        final boolean artistFillIn = sameTitle && currentArtist.isEmpty() && !artist.isEmpty();
        final boolean isBt = "bt".equals(source);
        final boolean isStream = StockMedia.isStreaming(source);
        final boolean isUsb = "usb".equals(source);
        final boolean sameUsbIdentity = isUsb && sameSource && (
            (media.usbAudioId > 0 && media.usbAudioId == currentUsbAudioId)
            || (!media.usbFullPath.isEmpty() && media.usbFullPath.equals(currentUsbPath))
            || (!media.rawFilename.isEmpty() && (media.rawFilename.equals(currentUsbRawFile)
                || media.rawFilename.equals(currentTitle)))
            || (!currentUsbRawFile.isEmpty() && title.equals(currentUsbRawFile))
        );
        final boolean sameTrack = nextTrackKey.equals(currentTrackKey) || sameUsbIdentity;

        if (!sameTrack && !artistFillIn) {
            generation++;
            rawSeq++;
            uriSeq++;
            currentSource = source;
            currentTitle = title;
            currentArtist = artist;
            currentTrackKey = nextTrackKey;
            currentUsbAudioId = isUsb ? media.usbAudioId : -1;
            currentUsbPath = isUsb ? media.usbFullPath : "";
            currentUsbRawFile = isUsb ? media.rawFilename : "";
            shownPriority = PRIO_NONE;
            confirmedRawHash = 0;
            failedRawHash = 0;
            pendingRawHash = 0;
            confirmedUri = "";
            failedUri = "";
            pendingUri = "";
            btSearching = false;
            streamSearching = false;
            usbSearching = false;
            cancelRawDebounce();
            main.removeCallbacks(stopSearching);

            String immediateRaw = media.artworkHash != 0 ? BroadcastCoverArt.peekRaw(media.artworkHash) : "";
            if (!immediateRaw.isEmpty()) {
                confirmedRawHash = media.artworkHash;
                emit(PRIO_BROADCAST, immediateRaw);
                btCover.setTrack(isBt ? title + "\n" + artist : "", notBefore);
                streamCover.setTrack(isStream ? nextTrackKey : "", notBefore);
                usbCover.setTrack(isUsb ? nextTrackKey : "", title, artist);
                setSearching(false);
                return;
            }
            String immediateUri = !artworkUri.isEmpty() ? BroadcastCoverArt.peekUri(artworkUri) : "";
            if (!immediateUri.isEmpty() && media.artworkBytes == null) {
                confirmedUri = artworkUri;
                emit(PRIO_URI, immediateUri);
                btCover.setTrack(isBt ? title + "\n" + artist : "", notBefore);
                streamCover.setTrack(isStream ? nextTrackKey : "", notBefore);
                usbCover.setTrack(isUsb ? nextTrackKey : "", title, artist);
                setSearching(false);
                return;
            }
            // 1.0.142: 곡 제목보다 먼저 와 이 곡이 가져간 방송 표지가 앞 곡 기억에 남아 있으면 지운다(다른 곡 표지 방지).
            String orphanFrom = media.artworkHash != 0 ? StockMedia.orphanAdoptedFrom(media.artworkHash) : "";
            if (!orphanFrom.isEmpty()) {
                String[] p = orphanFrom.split("\n", -1);
                if (p.length == 3) store.dropIfHash(p[0], p[1], p[2], media.artworkHash);
            }
            final String keptImage = store.find(source, title, artist);
            if (isBt) {
                streamCover.setTrack("", 0L);
                usbCover.setTrack("", "", "");
                if (keptImage != null) showKept(keptImage);
                else {
                    setSearching(true);
                    emit(PRIO_NONE, "");
                }
                btCover.setTrack(title + "\n" + artist, notBefore);
                if (shownPriority == PRIO_NONE) {
                    main.postDelayed(stopSearching, SEARCHING_CAP_MS);
                }
            } else if (isStream) {
                btCover.setTrack("");
                usbCover.setTrack("", "", "");
                if (keptImage != null) showKept(keptImage);
                else {
                    setSearching(true);
                    emit(PRIO_NONE, "");
                }
                streamCover.setTrack(nextTrackKey, notBefore);
                if (shownPriority == PRIO_NONE) {
                    main.postDelayed(stopSearching, SEARCHING_CAP_MS);
                }
            } else if (isUsb) {
                btCover.setTrack("");
                streamCover.setTrack("", 0L);
                if (keptImage != null) showKept(keptImage);
                else {
                    setSearching(true);
                    // 같은 USB 소스 내 다음 곡 전환에서는 이전 표지를 즉시 지워 깜빡이지 않고 새 표지 디코딩 완료 시 교체한다.
                    if (!sameSource || sameTitle) emit(PRIO_NONE, "");
                }
                usbCover.setTrack(nextTrackKey, title, artist);
                if (shownPriority == PRIO_NONE) {
                    main.postDelayed(stopSearching, SEARCHING_CAP_MS);
                }
            } else {
                btCover.setTrack("");
                streamCover.setTrack("", 0L);
                usbCover.setTrack("", "", "");
                boolean willDecode = (media.artworkBytes != null && media.artworkHash != 0) || !artworkUri.isEmpty();
                if (keptImage != null) {
                    showKept(keptImage);   // 방송 표지를 다 풀면 그걸로 바뀐다
                } else if (willDecode) {
                    setSearching(true);
                    emit(PRIO_NONE, "");
                    main.postDelayed(stopSearching, SEARCHING_CAP_MS);
                } else {
                    emit(PRIO_NONE, "");
                    setSearching(false);
                }
            }
        } else {
            currentSource = source;
            currentTitle = title;
            currentArtist = artist;
            currentTrackKey = nextTrackKey;
            if (isUsb) {
                if (media.usbAudioId > 0) currentUsbAudioId = media.usbAudioId;
                if (!media.usbFullPath.isEmpty()) currentUsbPath = media.usbFullPath;
                if (!media.rawFilename.isEmpty()) currentUsbRawFile = media.rawFilename;
            }
            if (isBt) {
                btCover.setTrack(title + "\n" + artist, notBefore);
            } else if (isStream) {
                streamCover.setTrack(nextTrackKey, notBefore);
            } else if (isUsb) {
                usbCover.updateTrackIdentity(nextTrackKey, title, artist);
            }
            // 1.0.142: 가수가 나중에 왔다: 보이는 표지를 가수까지 채운 곡 키로 다시 기록(제목만 키는 CoverIndex 가 정리).
            // 1.0.178: BT 방송 표지(PRIO_BROADCAST)는 순정이 1회만 보내므로 가수 보강 시에도 디스크에 저장한다.
            if (artistFillIn && !shownImage.isEmpty() && shownPriority > PRIO_NONE && !keptShown) {
                store.put(source, title, artist, shownImage, confirmedRawHash, !isBt || shownPriority == PRIO_BROADCAST, storeListener);
            } else if (shownImage.isEmpty() && !searchingState) {
                String late = store.find(source, title, artist);
                if (late != null) showKept(late);
            }
        }

        final int reqGen = generation;

        // Priority 3: broadcast artwork_raw_image (confirmedRawHash only recorded after valid decode).
        if (media.artworkBytes != null && media.artworkHash != 0
                && media.artworkHash != confirmedRawHash && media.artworkHash != pendingRawHash
                && media.artworkHash != failedRawHash) {
            final byte[] rawBytes = media.artworkBytes;
            final int hash = media.artworkHash;
            pendingRawHash = hash;
            cancelRawDebounce();
            if (shownPriority == PRIO_NONE) {
                refreshSearching();
                main.removeCallbacks(stopSearching);
                main.postDelayed(stopSearching, SEARCHING_CAP_MS);
            }
            final int myRawSeq = ++rawSeq;
            long delayMs = rawDecodeDelayMs(shownPriority);
            if (delayMs <= 0L) {
                startRawDecode(rawBytes, hash, reqGen, myRawSeq);
            } else {
                rawDebounceTask = new Runnable() {
                    @Override public void run() {
                        rawDebounceTask = null;
                        if (closed || generation != reqGen || rawSeq != myRawSeq) return;
                        startRawDecode(rawBytes, hash, reqGen, myRawSeq);
                    }
                };
                main.postDelayed(rawDebounceTask, delayMs);
            }
        }

        // Priority 2: broadcast artwork_uri (USB Music content:// or file://).
        if (shownPriority < PRIO_BROADCAST && !artworkUri.isEmpty()
                && !artworkUri.equals(confirmedUri) && !artworkUri.equals(pendingUri)
                && !artworkUri.equals(failedUri)) {
            final String targetUri = artworkUri;
            pendingUri = targetUri;
            if (shownPriority == PRIO_NONE) {
                refreshSearching();
                main.removeCallbacks(stopSearching);
                main.postDelayed(stopSearching, SEARCHING_CAP_MS);
            }
            final int myUriSeq = ++uriSeq;
            BroadcastCoverArt.loadUriAsync(appContext, targetUri, new BroadcastCoverArt.Callback() {
                @Override public void done(final String image) {
                    main.post(new Runnable() {
                        @Override public void run() {
                            if (closed || generation != reqGen || uriSeq != myUriSeq) return;
                            if (pendingUri.equals(targetUri)) pendingUri = "";
                            if (image == null || image.isEmpty()) {
                                failedUri = targetUri;
                                refreshSearching();
                                return;
                            }
                            confirmedUri = targetUri;
                            if (shownPriority < PRIO_BROADCAST) {
                                btSearching = false;
                                streamSearching = false;
                                usbSearching = false;
                                emit(PRIO_URI, image);
                                setSearching(false);
                            } else {
                                refreshSearching();
                            }
                        }
                    });
                }
            });
        }
    }

    private void startRawDecode(byte[] rawBytes, final int hash, final int reqGen, final int myRawSeq) {
        BroadcastCoverArt.encodeRawAsync(rawBytes, hash, new BroadcastCoverArt.Callback() {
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
                        btSearching = false;
                        streamSearching = false;
                        usbSearching = false;
                        emit(PRIO_BROADCAST, image);
                        setSearching(false);
                    }
                });
            }
        });
    }

    void close() {
        closed = true;
        generation++;
        rawSeq++;
        uriSeq++;
        cancelRawDebounce();
        main.removeCallbacks(stopSearching);
        store.removeListener(storeListener);
        btCover.close();
        streamCover.close();
        usbCover.close();
    }

    private void refreshSearching() {
        if (shownPriority > PRIO_NONE) {
            setSearching(false);
            return;
        }
        boolean pending = pendingRawHash != 0 || !pendingUri.isEmpty();
        boolean active = "bt".equals(currentSource) ? (btSearching || pending)
            : StockMedia.isStreaming(currentSource) ? (streamSearching || pending)
            : "usb".equals(currentSource) ? (usbSearching || pending)
            : pending;
        setSearching(active);
    }

    private String currentStation = "";

    /** 1.0.157/1.0.183: 라디오·DMB는 순정 방송국 로고(없으면 이름 그림). 곡 표지가 아니므로 표지 저장소에는 넣지 않는다. */
    private void showStation(final String source, final String station, final String stationKey) {
        String ready = StationArt.peek(source, station);
        if (ready != null) { emit(PRIO_LOCAL, ready); return; }
        StationArt.load(appContext, source, station, new StationArt.Callback() {
            @Override public void done(final String image) {
                main.post(new Runnable() {
                    @Override public void run() {
                        if (!closed && stationKey.equals(currentStation)) emit(PRIO_LOCAL, image);
                    }
                });
            }
        });
    }

    /** 1.0.131: 기억해 둔 같은 곡 표지를 바로 보인다(찾기 결과가 오면 그걸로 바뀜). */
    private boolean emittingKept;

    private void showKept(String image) {
        emittingKept = true;
        emit(PRIO_LOCAL, image);
        emittingKept = false;
        keptShown = true;
        setSearching(false);
    }

    private void emit(int priority, String image) {
        String next = image == null ? "" : image;
        keptShown = false;
        if (!next.isEmpty() && !currentTrackKey.isEmpty() && priority > PRIO_NONE) {
            // 1.0.178 (3-AI 합동): 블루투스 PRIO_LOCAL 은 임시(같은 앨범 앞 곡) 표지가 있어 BluetoothCoverArt 가 확정 시 저장하지만,
            // PRIO_BROADCAST(순정 artwork_raw_image, 기본 음표 필터링 완료)는 곡당 1회만 방송되므로 CoverStore 디스크에도 즉시 저장한다.
            boolean persist = !"bt".equals(currentSource) || priority == PRIO_BROADCAST;
            store.put(currentSource, currentTitle, currentArtist, next,
                priority == PRIO_BROADCAST ? confirmedRawHash : 0, persist, storeListener);
        }
        shownPriority = next.isEmpty() ? PRIO_NONE : priority;
        if (next.equals(shownImage)) return;
        shownImage = next;
        android.util.Log.i("K8HomeCover", owner + " show prio=" + priority + (emittingKept ? " (store)" : "")
            + " len=" + next.length() + " track=" + currentSource + "/" + currentTitle + "/" + currentArtist);
        listener.changed(next);
    }

    /** 지금 곡과 같은 곡인가(가수가 한쪽에만 있으면 같은 곡으로 본다). */
    private boolean sameTrackLoosely(String source, String title, String artist) {
        if (currentTrackKey.isEmpty()) return false;
        if (!CoverIndex.norm(source).equals(CoverIndex.norm(currentSource))
                || !CoverIndex.norm(title).equals(CoverIndex.norm(currentTitle))) return false;
        String a = CoverIndex.norm(artist), b = CoverIndex.norm(currentArtist);
        return a.equals(b) || a.isEmpty() || b.isEmpty();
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
}
