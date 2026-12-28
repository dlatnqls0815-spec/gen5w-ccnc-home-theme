package io.github.k8home;

import android.content.IntentFilter;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;
import android.view.KeyEvent;

import java.util.Arrays;
import java.util.Locale;

/** Payloads consumed by the stock Gen5W launcher's audio widgets. */
final class StockMedia {
    static final String REQUEST = "com.hkmc.request.widgetupdate";
    private static final String BT = "com.hkmc.audio.btaudio.widgetupdate";
    static final String USB = "com.hkmc.audio.usb.widgetupdate";
    static final String RADIO = "com.hkmc.radio.widgetupdate";
    private static final String NATURE = "com.hkmc.nature_sound.widgetupdate";
    private static final String CARPLAY = "com.hkmc.dipoaudio.widgetupdate";
    // Android Auto 음악(순정 HKMC_GPM): 블루투스·USB 와 같은 항목(filename·artist_name·playstate·audio_*_time), 2026-11-27 K8 확인
    private static final String ANDROID_AUTO = "com.hkmc.gpmaudio.widgetupdate";
    // 순정 멜론·지니 스트리밍(Launcher_WP3.odex MelonMusicView/GenieMusicView 확인, ModeType 0x84/0x83)
    private static final String MELON = "com.hkmc.melon_music.widgetupdate";
    private static final String GENIE = "com.hkmc.genie_music.widgetupdate";
    private static final String DMB = "com.hkmc.video.dmb.widgetupdate";
    private static final int MAX_ARTWORK_BYTES = 2 * 1024 * 1024;

    /** ModeManager.ACTION_MODE_CHANGED with ModeConstants$ModeType in EXTRA_MODE_TYPE (automotive.odex). */
    static final String MODE_CHANGED = "com.hkmc.intent.action.MODE_CHANGED";
    static final String MODE_TYPE = "com.hkmc.mode.EXTRA_MODE_TYPE";

    /**
     * 1.0.142: 곡 제목 없이 먼저 온 방송 표지(시동 직후 CarPlay·AA·멜론 등은 표지 방송이 제목보다 먼저 오기도 한다).
     * 전엔 제목이 비면 방송을 통째로 버려 그 곡 표지가 끝까지 안 나왔다. 잠깐 맡아 두었다가 곧 오는 새 곡 하나에만 붙인다.
     */
    static final CoverIndex.OrphanArt ORPHANS = new CoverIndex.OrphanArt();

    /** 이 방송 표지(hash)를 새 곡이 가져갔으면, 표지가 먼저 붙어 있던 앞 곡 키("음원\n제목\n가수"), 아니면 "". */
    static String orphanAdoptedFrom(int hash) {
        return hash != 0 && ORPHANS.hash() == hash ? ORPHANS.fromTrack() : "";
    }

    static final StockMedia EMPTY = new StockMedia("", "", "", "", null, -1, -1, -1, -1, null, 0, "", false, "", "", -1, -1, "");

    /*
     * 멜론·지니 재생 상태(순정 HKMC_MusicStreaming WidgetSender 확인, 2026-12-02): playstate 는 정수(1 재생, 0 일시정지, 순정 런처
     * MelonMusicView 는 2·3 이면 표시만 지움)이고 깃발 0x2000 이 선 방송에만 들어간다. 재생 중 1초마다 오는 시간 방송에는 없어서,
     * 누른 뒤 순정이 바로 다시 알려 주지 않으면 화면이 시간 방송마다 옛 상태로 되돌아갔다(실차 보고: 아이콘이 안 바뀜).
     * 그래서 누른 순간의 예상 상태(hint)를 프로세스 안 모든 화면이 같이 쓰고, 순정이 playstate 를 보내면 그 값으로 맞춘다.
     * 예상 1.5초 뒤에도 재생 시간이 앞으로 가면 실제로 재생 중인 것으로 본다(누름이 안 먹은 때).
     */
    private static final Object HINT_LOCK = new Object();
    private static String hintSource = "";
    private static boolean hintPlaying;
    private static long hintAt;
    private static String lastStreamSource = "";
    private static Boolean lastStreamPlaying;
    private static String lastStreamLog = "";
    private static String lastUsbLog = "";
    private static final long HINT_TRUST_MS = 1500;
    // 예상 상태 최대 유지: 키가 안 먹어 순정이 playstate 를 끝내 안 보내도 이만큼 뒤엔 예상을 버린다(검수 test98)
    private static final long HINT_MAX_MS = 4000;
    static final long MAX_VALID_DURATION_MS = 24L * 60L * 60L * 1000L;

    /**
     * 순정 오디오 모드(MODE_CHANGED)가 알려 준 지금 음원. USB·멜론·지니로 모드를 바꾼 뒤 그 앱이 로딩하느라 곡 방송을
     * 아직 안 보내는 동안에도 순정 BTAudio 는 위젯 방송을 계속 보내, 마지막 방송 출처로 음원을 정하면 화면이 블루투스로
     * 되돌아갔다(실차 test111). 모드를 아는 동안은 그 모드와 다른 음원의 위젯 방송을 버린다. 프로세스 안 모든 화면이 같이 쓴다.
     */
    private static volatile String modeOwner = "";
    private static String lastDropLog = "";

    static void setModeOwner(String owner) {
        modeOwner = owner == null ? "" : owner;
    }

    static void syncModeOwnerFromMode(int mode) {
        String[] mapped = modeSource(mode);
        if (mapped != null) modeOwner = mapped[0];
    }

    static String modeOwner() {
        return modeOwner;
    }

    static boolean isStreaming(String source) {
        return "melon".equals(source) || "genie".equals(source);
    }

    static boolean isProjection(String source) {
        return "carplay".equals(source) || "aa".equals(source);
    }

    /** 1.0.194: 하단바 미디어 칸을 누르면 재생 팝업(media_sheet.html)이 올라오는 음원. 라디오·자연의 소리·DMB 는 전용 화면으로 간다. */
    static boolean hasPlayerSheet(String source) {
        return "bt".equals(source) || "usb".equals(source) || isStreaming(source) || isProjection(source);
    }

    /** 1.0.110: 스트리밍(멜론·지니)뿐 아니라 CarPlay/AA 도 곡 넘김·위치 리셋 뒤 위젯 재요청 대상(이슈 #11). */
    static boolean needsWidgetRefresh(String source) {
        return isStreaming(source) || isProjection(source);
    }

    /** 멜론·지니 재생/일시정지 키를 보낸 순간 부른다(어느 스레드든). 다음 방송부터 예상 상태를 쓴다. */
    static void notePlayPress(String source, int keyCode) {
        if (!isStreaming(source)) return;
        if (keyCode != KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE && keyCode != KeyEvent.KEYCODE_MEDIA_PLAY
                && keyCode != KeyEvent.KEYCODE_MEDIA_PAUSE) return;
        synchronized (HINT_LOCK) {
            boolean current = source.equals(hintSource) ? hintPlaying
                : source.equals(lastStreamSource) && Boolean.TRUE.equals(lastStreamPlaying);
            hintPlaying = keyCode == KeyEvent.KEYCODE_MEDIA_PLAY || (keyCode != KeyEvent.KEYCODE_MEDIA_PAUSE && !current);
            hintSource = source;
            hintAt = SystemClock.elapsedRealtime();
        }
    }

    /** 누른 직후 화면에 바로 보일 상태(예상이 있으면 그것). 바뀐 것이 없으면 this. */
    StockMedia withPlayHint() {
        Boolean hint;
        synchronized (HINT_LOCK) {
            hint = source.equals(hintSource) && isStreaming(source) ? Boolean.valueOf(hintPlaying) : null;
        }
        if (hint == null || hint.equals(playing)) return this;
        return new StockMedia(source, title, artist, settings, hint, position, duration, repeatMode, shuffleMode,
            artworkBytes, artworkHash, artworkUri, placeholderTitle, rawFilename, usbAlbum, usbAudioId, usbAlbumId, usbFullPath);
    }

    /** USB 바인더(getCurrentPlayInfo + tx=96/100) 또는 ID3 태그로 제목·아티스트·앨범·정확한 재생시간·식별자를 보강한다. */
    StockMedia withUsbMetadata(String metaTitle, String metaArtist, String metaAlbum, long metaPosition, long metaDuration,
            int audioId, int albumId, String fullPath) {
        if (!"usb".equals(source)) return this;
        String cleanT = metaTitle == null ? "" : metaTitle.trim();
        String cleanA = metaArtist == null ? "" : metaArtist.trim();
        String cleanAl = metaAlbum == null ? "" : metaAlbum.trim();
        String cleanPath = fullPath == null ? "" : fullPath.trim();
        boolean useTitle = !cleanT.isEmpty() && (placeholderTitle || title.isEmpty()
            || BroadcastCoverArt.isAudioFilePath(title));
        boolean useArtist = !cleanA.isEmpty() && (placeholderTitle || artist.isEmpty());
        boolean useAlbum = !cleanAl.isEmpty() && !cleanAl.equals(usbAlbum);
        long validDur = isValidDuration(metaDuration) ? metaDuration : -1L;
        boolean useDur = validDur > 0 && (!isValidDuration(duration) || duration <= 0);
        long nextD = useDur ? validDur : (isValidDuration(duration) ? duration : -1L);
        long validPos = (metaPosition >= 0 && (nextD <= 0 || metaPosition <= nextD + 2000L)) ? metaPosition : -1L;
        boolean usePos = validPos >= 0 && (position < 0 || Math.abs(validPos - position) >= 1500L);
        int nextAudioId = audioId > 0 ? audioId : usbAudioId;
        int nextAlbumId = albumId > 0 ? albumId : usbAlbumId;
        String nextPath = !cleanPath.isEmpty() ? cleanPath : usbFullPath;
        boolean idChanged = nextAudioId != usbAudioId || nextAlbumId != usbAlbumId || !nextPath.equals(usbFullPath);
        if (!useTitle && !useArtist && !useAlbum && !useDur && !usePos && !idChanged) return this;
        String nextT = useTitle ? cleanT : title;
        String nextA = useArtist ? cleanA : artist;
        String nextAl = useAlbum ? cleanAl : usbAlbum;
        long nextP = usePos ? validPos : position;
        String nextRaw = rawFilename.isEmpty() && BroadcastCoverArt.isAudioFilePath(title) ? title : rawFilename;
        boolean nextPh = placeholderTitle && !useTitle && !useArtist;
        return new StockMedia(source, nextT, nextA, settings, playing, nextP, nextD, repeatMode, shuffleMode,
            artworkBytes, artworkHash, artworkUri, nextPh, nextRaw, nextAl, nextAudioId, nextAlbumId, nextPath);
    }

    /** 하위 호환 오버로드. */
    StockMedia withUsbMetadata(String metaTitle, String metaArtist, long metaDuration) {
        return withUsbMetadata(metaTitle, metaArtist, "", -1L, metaDuration, -1, -1, "");
    }

    /** 공용 UsbMusicClient(tx=96/100)가 1초 폴링으로 얻은 정확한 USB 재생 위치·총 길이를 반영한다. */
    StockMedia withUsbTiming(long posMs, long durMs) {
        if (!"usb".equals(source)) return this;
        long nextD = isValidDuration(durMs) ? durMs : (isValidDuration(duration) ? duration : -1L);
        long nextP = (posMs >= 0 && (nextD <= 0 || posMs <= nextD + 2000L)) ? posMs : position;
        if (nextP == position && nextD == duration) return this;
        return new StockMedia(source, title, artist, settings, playing, nextP, nextD, repeatMode, shuffleMode,
            artworkBytes, artworkHash, artworkUri, placeholderTitle, rawFilename, usbAlbum, usbAudioId, usbAlbumId, usbFullPath);
    }

    static boolean isValidDuration(long ms) {
        return ms >= 1000L && ms <= MAX_VALID_DURATION_MS;
    }

    /** 멜론·지니 playstate: 1 재생, 0 일시정지, 그 밖(2·3 등 표시 지움)·없음은 null(앞 상태 유지). */
    private static Boolean streamPlayState(Object value) {
        if (value instanceof Boolean) return (Boolean) value;
        if (value instanceof Number) {
            int state = ((Number) value).intValue();
            return state == 1 ? Boolean.TRUE : state == 0 ? Boolean.FALSE : null;
        }
        return flag(value);
    }

    /** 차에서 순정이 실제로 무엇을 보내는지 보이게: 항목 조합·playstate 값이 바뀔 때만 한 줄(시간 방송은 한 번만 찍힘). */
    private static void logStreamBroadcast(String source, Bundle data) {
        Object[] keys = data.keySet().toArray();
        Arrays.sort(keys);
        String line = source + " keys=" + Arrays.toString(keys) + " playstate=" + data.get("playstate")
            + (data.containsKey("update_key") ? " uk=" + data.get("update_key") : "")
            + (data.containsKey("invisible") ? " inv=" + data.get("invisible") : "");
        synchronized (HINT_LOCK) {
            if (line.equals(lastStreamLog)) return;
            lastStreamLog = line;
        }
        Log.i("K8Media", line);
    }

    final String source, title, artist, settings;
    final Boolean playing;
    final long position, duration;
    private final int repeatMode, shuffleMode;
    /** 위젯 방송에 함께 온 artwork_raw_image(멜론·지니·CarPlay·AA·BT 등). 없으면 null. */
    final byte[] artworkBytes;
    final int artworkHash;
    /** 위젯 방송에 함께 온 artwork_uri(USB 음악 등 content://, file://, / 경로). 없으면 "". */
    final String artworkUri;
    /** MODE_CHANGED 초기 라벨로만 채워진 임시 제목인지(실제 곡 메타데이터 도착 전). */
    final boolean placeholderTitle;
    /** USB 위젯 방송이 보낸 원본 파일명(ID3 보강 뒤에도 다음 시간 방송과 동일 곡 판별에 사용). */
    final String rawFilename;
    /** USB 바인더/ID3 로 보강한 앨범명·식별자(표지 키 및 앨범 이동용). */
    final String usbAlbum;
    final int usbAudioId;
    final int usbAlbumId;
    final String usbFullPath;

    private StockMedia(String source, String title, String artist, String settings, Boolean playing,
            long position, long duration, int repeatMode, int shuffleMode, byte[] artworkBytes, int artworkHash,
            String artworkUri, boolean placeholderTitle, String rawFilename, String usbAlbum,
            int usbAudioId, int usbAlbumId, String usbFullPath) {
        this.source = source;
        this.title = title;
        this.artist = artist;
        this.settings = settings;
        this.playing = playing;
        this.position = position;
        this.duration = duration;
        this.repeatMode = repeatMode;
        this.shuffleMode = shuffleMode;
        this.artworkBytes = artworkBytes;
        this.artworkHash = artworkHash;
        this.artworkUri = artworkUri == null ? "" : artworkUri;
        this.placeholderTitle = placeholderTitle;
        this.rawFilename = rawFilename == null ? "" : rawFilename;
        this.usbAlbum = usbAlbum == null ? "" : usbAlbum;
        this.usbAudioId = usbAudioId;
        this.usbAlbumId = usbAlbumId;
        this.usbFullPath = usbFullPath == null ? "" : usbFullPath;
    }

    static void addActions(IntentFilter filter) {
        filter.addAction(BT);
        filter.addAction(USB);
        filter.addAction(RADIO);
        filter.addAction(NATURE);
        filter.addAction(CARPLAY);
        filter.addAction(ANDROID_AUTO);
        filter.addAction(MELON);
        filter.addAction(GENIE);
        filter.addAction(DMB);
        filter.addAction(MODE_CHANGED);
    }

    /** Stock audio mode number to the theme's source id and an initial label, or null when not audio. */
    static String[] modeSource(int mode) {
        switch (mode) {
            case 0x2: case 0x3: return new String[] {"fm", "FM"};
            case 0x4: return new String[] {"am", "AM"};
            case 0x36: return new String[] {"bt", "블루투스 오디오"};
            case 0x21: case 0x31: return new String[] {"usb", "USB 음악"};
            case 0x81: return new String[] {"nature", "자연의 소리"};
            case 0x83: return new String[] {"genie", "지니 뮤직"};
            case 0x84: return new String[] {"melon", "멜론"};
            case 0x73: return new String[] {"carplay", "CarPlay"};
            case 0x74: return new String[] {"aa", "Android Auto"};   // ModeType.GPM
            case 0x16: case 0x17: return new String[] {"dmb", "DMB"};
            case 0x32: return new String[] {"usbvideo", "USB 비디오"};
            default: return null;
        }
    }

    /*
     * 1.0.12: 순정 USB(HKMC_USBMusic j/a.ba)는 위젯 방송을 바뀐 항목만 골라 만든다(update_key 비트: 1 표지, 4 파일 이름,
     * 32 색, 64 시간 흐림, 512 가수, 8/16 시간, 8192 재생 상태). 그래서 흐림(invisible)과 탐색 곡 이름(filename)이
     * 따로따로 올 수 있는데, 1.0.10 은 한 방송에 같이 와야만 탐색 후보로 봐서 실차에서 지금 곡 색·EQ 가 탐색 곡으로
     * 옮겨 갔다(1.0.10 실차 보고 2026-12-11). 마지막 흐림 값을 기억해 두고, 이름만 온 방송도 흐림 중이면 후보로 본다.
     * 홈·하단바·팝업 감시가 같은 방송을 각각 넘겨도 같은 값을 쓰므로 괜찮다.
     */
    private static volatile boolean usbDim;
    private static volatile long usbDimAt;
    /** 흐림을 켠 채 끄는 방송을 놓쳤을 때를 대비한 상한(순정 탐색 모드는 몇 초 뒤 clearTuneMode 로 끝난다). */
    private static final long USB_DIM_MAX_MS = 15000;

    // 1.0.12: 다이얼 탐색이 실차에서 왜 안 잡히는지 다음 진단 로그 한 번으로 알 수 있게, 최근 USB 위젯 방송(어떤 항목이 같이 왔나)과
    // 판정을 40건 기억해 저장 직전에 K8Diag 로 찍는다(차 logcat 버퍼는 15초 분량뿐).
    private static final java.util.ArrayDeque<String> USB_EVENTS = new java.util.ArrayDeque<String>();
    private static final java.text.SimpleDateFormat USB_EVENT_TIME = new java.text.SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US);

    static void noteUsbEvent(String line) {
        synchronized (USB_EVENTS) {
            USB_EVENTS.addLast(USB_EVENT_TIME.format(new java.util.Date()) + " " + line);
            while (USB_EVENTS.size() > 40) USB_EVENTS.removeFirst();
        }
    }

    /** USB 위젯 방송 중 곡 이름·흐림이 든 것만(시간만 오는 1초 방송은 뺀다). PopupGuardService 한 곳에서만 부른다. */
    static void noteUsbWidgetForDiag(String action, Bundle data, boolean candidate) {
        if (!USB.equals(action) || data == null) return;
        if (!data.containsKey("filename") && !data.containsKey("invisible")) return;
        java.util.List<String> keys = new java.util.ArrayList<String>(data.keySet());
        java.util.Collections.sort(keys);
        noteUsbEvent("usb widget keys=" + keys + " inv=" + (data.containsKey("invisible") ? String.valueOf(data.get("invisible")) : "-")
            + " dim=" + usbDim + " cand=" + candidate + (data.containsKey("filename") ? " name=" + text(data.get("filename")) : ""));
    }

    static void logUsbEventsForDiagnostics() {
        synchronized (USB_EVENTS) {
            Log.i("K8Diag", "usb events (" + USB_EVENTS.size() + "):");
            for (String line : USB_EVENTS) Log.i("K8Diag", "usb " + line);
        }
    }

    private static void noteUsbDim(Bundle data) {
        if (!data.containsKey("invisible")) return;
        usbDim = Boolean.TRUE.equals(flag(data.get("invisible")));
        usbDimAt = android.os.SystemClock.elapsedRealtime();
    }

    private static boolean usbDimNow(Bundle data) {
        if (data.containsKey("invisible")) return Boolean.TRUE.equals(flag(data.get("invisible")));
        return usbDim && android.os.SystemClock.elapsedRealtime() - usbDimAt < USB_DIM_MAX_MS;
    }

    /**
     * 1.0.10: USB 다이얼(TUNE) 곡 탐색 후보. 순정 USB 는 다이얼을 돌리면 재생은 그대로 둔 채 위젯 방송에
     * 시간 흐림(invisible=true, "send Time Dim is true")과 탐색 중인 곡 이름(filename)을 보낸다(HKMC_USBMusic
     * onPlayerSearched/clearTuneMode). 이걸 곡 변경으로 받으면 재생 목록의 지금 곡 색·EQ 가 탐색 곡으로 옮겨 갔다
     * (실차 1.0.7 테스터 2026-12-10). 곡이 실제로 바뀔 때도 흐림이 올 수 있어 여기선 후보만 고르고, 바인더로 지금
     * 재생 곡을 물어 정한다(HomeActivity). 후보가 아니면 null.
     */
    static String usbTuneCandidate(String action, Bundle data, StockMedia current) {
        if (!USB.equals(action) || data == null || current == null || !"usb".equals(current.source)) return null;
        noteUsbDim(data);
        if (!data.containsKey("filename")) return null;
        if (!usbDimNow(data)) return null;
        String name = text(data.get("filename"));
        if (name.isEmpty() || name.equals(current.title) || name.equals(current.rawFilename)) return null;
        if (current.title.isEmpty() || current.placeholderTitle) return null;
        return name;
    }

    StockMedia update(String action, Bundle data) {
        if (data == null) return this;
        String nextSource;
        if (MODE_CHANGED.equals(action)) {
            Object raw = data.get(MODE_TYPE);
            if (!(raw instanceof Number)) return this;
            String[] next = modeSource(((Number) raw).intValue());
            if (next != null) { modeOwner = next[0]; lastDropLog = ""; }
            // Keep the current details when the source did not change; widget broadcasts fill the rest.
            if (next == null || next[0].equals(source)) return this;
            return new StockMedia(next[0], next[1], "", "", null, -1, -1, -1, -1, null, 0, "", true, "", "", -1, -1, "");
        }
        if (RADIO.equals(action)) return radio(data);
        if (DMB.equals(action)) return dmb(data);
        if (BT.equals(action)) nextSource = "bt";
        else if (USB.equals(action)) nextSource = "usb";
        else if (NATURE.equals(action)) nextSource = "nature";
        else if (CARPLAY.equals(action)) nextSource = "carplay";
        else if (ANDROID_AUTO.equals(action)) nextSource = "aa";
        else if (MELON.equals(action)) nextSource = "melon";
        else if (GENIE.equals(action)) nextSource = "genie";
        else return this;

        String owner = modeOwner;
        if (!owner.isEmpty() && !owner.equals(nextSource)) {
            String drop = owner + "<" + nextSource;
            synchronized (HINT_LOCK) {
                if (!drop.equals(lastDropLog)) {
                    lastDropLog = drop;
                    Log.i("K8Media", "ignore " + nextSource + " widget broadcast: stock mode is " + owner);
                }
            }
            return this;
        }

        boolean usb = "usb".equals(nextSource);
        boolean streaming = isStreaming(nextSource);
        boolean projection = isProjection(nextSource);
        boolean sameSource = nextSource.equals(source);
        // 1.0.110(이슈 #11): 순정 Launcher_WP3 CarPlayMusicView 는 update_key 비트마스크로 바뀐 항목만 읽고,
        // invisible 은 재생 종료가 아니라 TimeInVisible(시간 흐림) 플래그다. 기존엔 carplay 가 else 분기로 빠져
        // 곡 전환 중 invisible=true / valid_media=false / 빈 filename 방송에서 새 곡 정보를 버렸다.
        int updateKey = data.containsKey("update_key") ? intExtra(data, "update_key") : 0;
        boolean hasUpdateMask = projection && updateKey > 0 && (updateKey & 0x23DF) != 0;
        boolean invisibleFlag = (!hasUpdateMask || (updateKey & 0x0040) != 0)
            && Boolean.TRUE.equals(flag(data.get("invisible")));
        boolean invalidMedia = Boolean.FALSE.equals(flag(data.get("valid_media")));
        // HKMC_USBMusic(j/a.send)·HKMC_MusicStreaming(c/b.send)·CarPlayMusicView: "invisible"=true 는
        // "TimeInVisible / send Time Dim is true"(곡 전환·버퍼링 중 시간 표시 흐림)이지 재생 종료가 아니다.
        // 이를 EMPTY 로 바꾸면 곡 전환 뒤 뒤이어 오는 시간 방송(filename 없음)이 모두 버려지거나 화면 정보가 멈춘다.
        if (usb || streaming || projection) {
            if (invalidMedia && !nextSource.equals(owner)) {
                return nextSource.equals(source) ? EMPTY : this;
            }
            if (invisibleFlag && !data.containsKey("filename") && !data.containsKey("artist_name")
                    && !data.containsKey("audio_current_time") && !data.containsKey("audio_total_time")
                    && !data.containsKey("playstate") && !data.containsKey("repeat")
                    && !data.containsKey("artwork_uri") && !data.containsKey("artwork_raw_image")) {
                return this;
            }
        } else if (invisibleFlag || invalidMedia) {
            return nextSource.equals(source) ? EMPTY : this;
        }
        if (streaming || projection) logStreamBroadcast(nextSource, data);
        String titleKey = "nature".equals(nextSource) ? "title" : "filename";
        // 1.0.179 (이슈 #11 CN7 CarPlay 핸들 키 넘김 시 곡 정보 고정):
        // 일부 차종(CN7 등)의 CarPlay 는 핸들 키로 곡을 넘길 때 filename/artist_name 에 새 곡을 담아 보내면서
        // update_key 에는 시간 비트만 포함해(0x0004/0x0200 누락) 새 곡 제목·가수가 버려지고 재생 바만 흘렀다.
        // 비어 있지 않고 현재 값과 실제로 달라진 제목·가수는 update_key 비트마스크와 무관하게 허용한다.
        String peekRawTitle = data.containsKey(titleKey) ? text(data.get(titleKey)) : "";
        String peekRawArtist = data.containsKey("artist_name") ? text(data.get("artist_name")) : "";
        boolean projTitleChanged = projection && !peekRawTitle.isEmpty() && !peekRawTitle.equals(title);
        boolean projArtistChanged = projection && !peekRawArtist.isEmpty() && !peekRawArtist.equals(artist);
        boolean titleAllowed = !hasUpdateMask || (updateKey & 0x0004) != 0 || projTitleChanged
            || !sameSource || title.isEmpty() || placeholderTitle;
        boolean artistAllowed = !hasUpdateMask || (updateKey & 0x0200) != 0 || projTitleChanged || projArtistChanged
            || !sameSource || artist.isEmpty();
        boolean playAllowed = !hasUpdateMask || (updateKey & 0x2000) != 0 || projTitleChanged
            || !sameSource || playing == null;
        boolean artAllowed = !hasUpdateMask || (updateKey & 0x0001) != 0 || projTitleChanged
            || !sameSource || artworkBytes == null;
        // 1.0.142: 표지는 곡 이름 검사보다 먼저 읽는다(제목 없는 표지 방송을 버리지 않게).
        byte[] incomingArt = null;
        int incomingArtHash = 0;
        boolean ignoreBtPlaceholder = "bt".equals(nextSource)
            && ((data.containsKey("artwork_index") && intExtra(data, "artwork_index") >= 0)
                || (data.containsKey("albumart_type") && intExtra(data, "albumart_type") == 0));
        Object rawArt = (ignoreBtPlaceholder || !artAllowed) ? null : data.get("artwork_raw_image");
        if (rawArt instanceof byte[]) {
            byte[] bytes = (byte[]) rawArt;
            if (isImageHeader(bytes) && bytes.length <= MAX_ARTWORK_BYTES) {
                incomingArt = bytes;
                incomingArtHash = artworkDigest(bytes);
            }
        }
        long nowArt = SystemClock.elapsedRealtime();
        // 멜론·지니·USB·CarPlay/AA 가 곡 이름 없이(빈 filename) 보낸 표지/시간 방송은 지금 곡을 지우지 않는다.
        String incomingRawTitle = titleAllowed && data.containsKey(titleKey) ? text(data.get(titleKey)) : "";
        boolean hasTitleKey = titleAllowed && data.containsKey(titleKey)
            && !((streaming || usb || projection) && sameSource && incomingRawTitle.isEmpty());
        // USB: ID3 제목으로 보강된 상태에서 순정이 원본 파일명(rawFilename)을 다시 보내면 동일 곡으로 보고 ID3 제목을 유지한다.
        boolean usbMatchesRaw = usb && sameSource && hasTitleKey && !rawFilename.isEmpty()
            && incomingRawTitle.equals(rawFilename);
        String nextTitle = usbMatchesRaw ? title
            : hasTitleKey ? incomingRawTitle : sameSource ? title : "";
        if (nextTitle.isEmpty()) {
            if (incomingArt != null) ORPHANS.stash(nextSource, incomingArt, incomingArtHash, "", nowArt);
            return sameSource && hasTitleKey && !usb && !streaming && !projection ? EMPTY : this;
        }
        String nextRawFilename = usb
            ? (usbMatchesRaw ? rawFilename
                : (hasTitleKey && BroadcastCoverArt.isAudioFilePath(incomingRawTitle) ? incomingRawTitle
                    : (sameSource && !hasTitleKey ? rawFilename : "")))
            : "";
        boolean nextPlaceholder = hasTitleKey ? false : (sameSource && placeholderTitle);
        // 순정 멜론·지니는 통신이 안 되면 곡 이름 자리에 안내 문구("통신이 원활한 지역에서 다시 사용해 주세요")를 보낸다(실차
        // 2026-12-01). 곡 제목처럼 보이거나 온라인 표지·가사를 찾지 않게 음원 이름 자리표시로 바꾼다.
        if (("melon".equals(nextSource) || "genie".equals(nextSource)) && isStreamingNotice(nextTitle)) {
            nextTitle = "melon".equals(nextSource) ? "멜론" : "지니 뮤직";
            nextPlaceholder = true;
        }
        boolean sameTitle = sameSource && (nextTitle.equals(title) || usbMatchesRaw);
        String nextArtist = artistAllowed && data.containsKey("artist_name")
            ? text(data.get("artist_name")) : sameTitle ? artist : "";
        if (sameTitle && !nextPlaceholder && nextArtist.isEmpty()) nextArtist = artist;
        boolean sameTrack = sameTitle && nextArtist.equals(artist);
        boolean artistFillIn = sameTitle && artist.isEmpty() && !nextArtist.isEmpty();
        // 자연의 소리는 playstate=1 바로 뒤에 -1(바뀜 없음)을 보낸다(2026-11-24 실차): 0/1 이 아니면 앞 값을 유지한다.
        Boolean sentPlaying = (!playAllowed || !data.containsKey("playstate")) ? null
            : (streaming || projection) ? streamPlayState(data.get("playstate")) : flag(data.get("playstate"));
        Boolean nextPlaying = sentPlaying != null ? sentPlaying : sameSource ? playing : null;
        long rawDur = data.containsKey("audio_total_time") ? time(data.get("audio_total_time")) : -1L;
        long nextDuration = data.containsKey("audio_total_time")
            ? (isValidDuration(rawDur) ? rawDur : (sameTrack || artistFillIn) ? duration : -1L)
            : (sameTrack || artistFillIn) ? duration : -1L;
        long rawPos = data.containsKey("audio_current_time") ? time(data.get("audio_current_time")) : -1L;
        long nextPosition = data.containsKey("audio_current_time")
            ? ((rawPos >= 0 && (nextDuration <= 0 || rawPos <= nextDuration + 2000L)) ? rawPos : position)
            : (sameTrack || artistFillIn) ? position : -1L;
        if (streaming) nextPlaying = reconcileStreamPlaying(nextSource, sentPlaying, nextPlaying, sameTrack || artistFillIn,
            data.containsKey("audio_current_time") ? nextPosition : -1, position);
        int nextRepeat = usb ? mode(data, "repeat", sameSource ? repeatMode : -1) : -1;
        int nextShuffle = usb ? mode(data, "shuffle", sameSource ? shuffleMode : -1) : -1;
        // 순정 BTAudio 기본 음표 자리표시(artwork_index>=0 또는 albumart_type==0)는 실제 BIP 표지를 가리지 않도록 무시한다(위에서 읽음).
        byte[] nextArtwork = incomingArt;
        int nextArtworkHash = incomingArtHash;
        boolean titledArt = hasTitleKey && !incomingRawTitle.isEmpty();
        if (incomingArt != null && (nextPlaceholder || (!titledArt && (sameTrack || artistFillIn)))) {
            // 1.0.142: 곡 이름 없이 온 표지 — 지금 곡의 늦은 표지일 수도, 다음 곡의 이른 표지일 수도 있다. 맡겨 두고
            // 곧 새 곡이 제 표지 없이 오면 그 곡에 준다. 지금 곡에 이미 다른 표지가 있으면 바꾸지 않는다(다른 곡 표지 방지).
            ORPHANS.stash(nextSource, incomingArt, incomingArtHash,
                nextPlaceholder ? "" : nextSource + "\n" + nextTitle + "\n" + nextArtist, nowArt);
            if (!nextPlaceholder && artworkHash != 0 && artworkHash != incomingArtHash) {
                nextArtwork = artworkBytes;
                nextArtworkHash = artworkHash;
            }
        }
        if (nextArtwork == null && (sameTrack || artistFillIn)) {
            nextArtwork = artworkBytes;
            nextArtworkHash = artworkHash;
        }
        if (nextArtwork == null && !sameTrack && !artistFillIn && !nextPlaceholder) {
            byte[] adopted = ORPHANS.adopt(nextSource, nextSource + "\n" + nextTitle + "\n" + nextArtist, nowArt);
            if (adopted != null) {
                nextArtwork = adopted;
                nextArtworkHash = ORPHANS.hash();
                Log.i("K8Media", "cover arrived before title: given to " + nextSource + " '" + nextTitle + "'");
            }
        }
        String nextArtworkUri = "";
        if (data.containsKey("artwork_uri")) {
            nextArtworkUri = parseArtworkUri(data.get("artwork_uri"));
        } else if (sameTrack || artistFillIn) {
            nextArtworkUri = artworkUri;
        }
        String nextUsbAlbum = usb && (sameTrack || artistFillIn) ? usbAlbum : "";
        int nextUsbAudioId = usb && (sameTrack || artistFillIn) ? usbAudioId : -1;
        int nextUsbAlbumId = usb && (sameTrack || artistFillIn) ? usbAlbumId : -1;
        String nextUsbFullPath = usb && (sameTrack || artistFillIn) ? usbFullPath : "";
        if (usb) {
            String uLog = nextTitle + "|" + nextArtist + "|" + nextArtworkUri + "|r=" + nextRepeat;
            synchronized (HINT_LOCK) {
                if (!uLog.equals(lastUsbLog)) {
                    lastUsbLog = uLog;
                    Log.i("K8Media", "usb title=" + nextTitle + " artist=" + nextArtist
                        + " artUri=" + nextArtworkUri + " repeat=" + nextRepeat + " inv=" + invisibleFlag);
                }
            }
        }
        return new StockMedia(nextSource, nextTitle, nextArtist, usbModes(nextRepeat, nextShuffle),
            nextPlaying, nextPosition, nextDuration, nextRepeat, nextShuffle, nextArtwork, nextArtworkHash,
            nextArtworkUri, nextPlaceholder, nextRawFilename, nextUsbAlbum, nextUsbAudioId, nextUsbAlbumId, nextUsbFullPath);
    }

    /** 멜론·지니: 순정 값 → 그대로(예상 지움), 없으면 누른 뒤 예상 → 시간이 앞으로 가면 재생 중. */
    private static Boolean reconcileStreamPlaying(String source, Boolean sent, Boolean next, boolean sameTrack,
            long sentPosition, long oldPosition) {
        boolean advanced = sameTrack && sentPosition >= 0 && oldPosition >= 0
            && sentPosition - oldPosition >= 400 && sentPosition - oldPosition < 5000;
        Boolean result = next;
        synchronized (HINT_LOCK) {
            boolean hinted = source.equals(hintSource);
            if (sent != null) {
                if (hinted) hintSource = "";
            } else if (hinted && !sameTrack) {
                hintSource = "";   // 곡이 바뀌면 순정이 새 곡 상태를 보낸다
            } else if (hinted && SystemClock.elapsedRealtime() - hintAt > HINT_MAX_MS) {
                hintSource = "";   // 오래된 예상: 시간이 흐르면 재생, 아니면 누르기 전 값
                result = advanced ? Boolean.TRUE : next;
            } else if (hinted) {
                if (advanced && !hintPlaying && SystemClock.elapsedRealtime() - hintAt > HINT_TRUST_MS) {
                    hintSource = "";   // 멈춤을 눌렀는데 계속 흘러간다: 실제는 재생 중
                    result = Boolean.TRUE;
                } else {
                    result = Boolean.valueOf(hintPlaying);
                }
            } else if (advanced) {
                result = Boolean.TRUE;
            }
            lastStreamSource = source;
            lastStreamPlaying = result;
        }
        return result;
    }

    private StockMedia radio(Bundle data) {
        String owner = modeOwner;
        if (!owner.isEmpty() && !"fm".equals(owner) && !"am".equals(owner) && !"radio".equals(owner)) {
            return this;
        }
        String band = text(data.get("radio_mode")).toUpperCase(Locale.ROOT);
        String nextSource = band.equals("AM") ? "am" : band.startsWith("FM") ? "fm"
            : (source.equals("am") || source.equals("fm") || source.equals("radio")) ? source : "radio";
        boolean sameSource = nextSource.equals(source);
        String nextFrequency = data.containsKey("frq_total") ? frequency(nextSource, data.get("frq_total"))
            : sameSource ? title : "";
        String station = data.containsKey("broad_name") ? text(data.get("broad_name")) : sameSource ? artist : "";
        Object preset = data.get("preset_num");
        String presetLabel = preset instanceof Number && ((Number) preset).intValue() > 0
            ? "프리셋 " + ((Number) preset).intValue() : data.containsKey("preset_num") ? "" : sameSource ? settings : "";
        Boolean off = flag(data.get("radio_sound_off"));
        if (nextFrequency.isEmpty() && station.isEmpty() && off == null) return this;
        String label = nextFrequency.isEmpty() ? (Boolean.TRUE.equals(off) ? "라디오 꺼짐" : station) : nextFrequency;
        // 1.0.10: 예전 식(off == null ? (Boolean) : !off)은 자동 언박싱으로 radio_sound_off 가 없는 방송에서 NPE(에뮬레이터 확인)
        Boolean playing = off != null ? Boolean.valueOf(!off) : sameSource ? this.playing : null;
        String nextArtist = label.equals(station) ? "" : station;
        // 1.0.13: "라디오 아직 버벅거려"(2026-12-11 실차 adb) — 순정 라디오는 같은 위젯 방송(420바이트)을 초당 약 10번 보낸다.
        // 예전엔 값이 같아도 새 객체라 홈·하단바·분할 칸이 매번 표지·편성표 요청·화면 갱신을 다시 했다(테마 mediaChanged 10초 88번).
        if (sameSource && label.equals(title) && nextArtist.equals(artist) && presetLabel.equals(settings)
                && (playing == null ? this.playing == null : playing.equals(this.playing))
                && position == -1 && duration == -1 && !placeholderTitle) {
            return this;
        }
        return new StockMedia(nextSource, label, nextArtist, presetLabel, playing, -1, -1, -1, -1, null, 0, "", false, "", "", -1, -1, "");
    }

    private StockMedia dmb(Bundle data) {
        String owner = modeOwner;
        // 1.0.9: 순정 모드가 DMB 일 때만 받는다. 테마가 위젯 정보를 다시 달라고(request.widgetupdate) 하면 꺼져 있는
        // DMB 도 답을 보내, 지금 음원을 모를 때(음악 정보 없음·모드 미확인) 화면이 "DMB" 로 고정됐다(실차 2026-12-09).
        if (!"dmb".equals(owner)) return this;
        boolean sameSource = "dmb".equals(source);
        String chName = data.containsKey("mb_channel_name") ? text(data.get("mb_channel_name")) : "";
        Object preset = data.get("mb_channel_preset_number");
        String presetLabel = "";
        if (preset instanceof Number && ((Number) preset).intValue() > 0) {
            presetLabel = "CH " + ((Number) preset).intValue();
        } else if (preset instanceof CharSequence) {
            String s = preset.toString().trim();
            if (!s.isEmpty() && !"0".equals(s) && !"-1".equals(s)) {
                presetLabel = s.startsWith("CH") ? s : ("CH " + s);
            }
        }
        String nextTitle = !chName.isEmpty() ? chName : (sameSource && !title.isEmpty() ? title : "DMB");
        String nextArtist = !presetLabel.isEmpty() ? presetLabel : (sameSource ? artist : "");
        boolean nextPlaceholder = chName.isEmpty() && (!sameSource || placeholderTitle);
        return new StockMedia("dmb", nextTitle, nextArtist, "", Boolean.TRUE, -1, -1, -1, -1,
            null, 0, "", nextPlaceholder, "", "", -1, -1, "");
    }

    /** 1.0.179 (이슈 #11): CarPlay/AA 에서 제목은 그대로인데 재생 위치가 처음으로 되감겨 곡 넘김이 의심되는 경우. */
    static boolean isProjectionTrackReset(StockMedia prev, StockMedia next) {
        if (prev == null || next == null) return false;
        if (!isProjection(next.source) || !next.source.equals(prev.source)) return false;
        if (!next.title.equals(prev.title) || next.title.isEmpty() || next.placeholderTitle) return false;
        boolean durChanged = prev.duration > 0 && next.duration > 0 && Math.abs(next.duration - prev.duration) >= 2000L;
        boolean posRewound = prev.position > 5000L && next.position >= 0 && next.position + 3000L < prev.position;
        return durChanged || posRewound;
    }

    private static boolean isImageHeader(byte[] b) {
        if (b == null || b.length < 32) return false;
        int b0 = b[0] & 0xff, b1 = b[1] & 0xff, b2 = b[2] & 0xff, b3 = b[3] & 0xff;
        // JPEG (FF D8), PNG (89 50 4E 47), WebP/RIFF (52 49 46 46), BMP (42 4D)
        return (b0 == 0xFF && b1 == 0xD8)
            || (b0 == 0x89 && b1 == 0x50 && b2 == 0x4E && b3 == 0x47)
            || (b0 == 0x52 && b1 == 0x49 && b2 == 0x46 && b3 == 0x46)
            || (b0 == 0x42 && b1 == 0x4D);
    }

    /** O(1) 64바이트 샘플링 해시: 메인 스레드 BroadcastReceiver(3개 화면)에서 최대 2MB 전체 CRC32 계산 부하를 없앤다. */
    private static int artworkDigest(byte[] bytes) {
        int len = bytes.length;
        int h = 0x811c9dc5 ^ len;
        int head = Math.min(24, len);
        for (int i = 0; i < head; i++) {
            h = (h ^ (bytes[i] & 0xff)) * 0x01000193;
        }
        if (len > 44) {
            int midStart = (len / 2) - 10;
            for (int i = 0; i < 20; i++) {
                h = (h ^ (bytes[midStart + i] & 0xff)) * 0x01000193;
            }
        }
        int tailStart = Math.max(head, len - 20);
        for (int i = tailStart; i < len; i++) {
            h = (h ^ (bytes[i] & 0xff)) * 0x01000193;
        }
        return h == 0 ? 1 : h;
    }

    static String frequency(String band, Object value) {
        if (!(value instanceof Number)) return "";
        double frequency = ((Number) value).doubleValue();
        if ("am".equals(band) && frequency >= 500 && frequency <= 1800 && frequency == Math.rint(frequency)) {
            return ((Number) value).intValue() + " kHz";
        }
        if ("fm".equals(band) && frequency >= 76 && frequency <= 108) {
            return String.format(Locale.US, "%.1f MHz", frequency);
        }
        return "";
    }

    /**
     * 재생 시트 랜덤 칸: 1 켜짐, 0 꺼짐, -1 모름.
     * HKMC_USBMusic(j/a.g + j/b.gy) 검증: USB 는 "repeat" 단일 정수에 반복+셔플을 함께 담아 보낸다.
     *   0,4: 전체반복(셔플끔) / 1: 한곡(셔플끔) / 2,3,5,6: 폴더·카테고리(셔플끔)
     *   7: 전체+셔플 / 9,10: 폴더·카테고리+셔플 / 12,14: 한곡+셔플
     */
    int sheetShuffle() {
        if (repeatMode >= 0) {
            switch (repeatMode) {
                case 7: case 9: case 10: case 12: case 14: return 1;
                case 0: case 1: case 2: case 3: case 4: case 5: case 6: return 0;
                default: break;
            }
        }
        if (shuffleMode == 7 || shuffleMode == 9 || shuffleMode == 10 || shuffleMode == 1) return 1;
        if (shuffleMode == 0) return 0;
        return -1;
    }

    /**
     * 재생 시트 반복 칸: 0 전체 반복(REPEAT_ALL), 1 폴더/카테고리 반복(REPEAT_FOLDER/CATEGORY),
     * 2 한 곡 반복(REPEAT_ONE), -1 모름.
     */
    int sheetRepeat() {
        switch (repeatMode) {
            case 0: case 4: case 7: return 0;
            case 2: case 3: case 5: case 6: case 9: case 10: return 1;
            case 1: case 12: case 14: return 2;
            default: return -1;
        }
    }

    private static int mode(Bundle data, String key, int current) {
        Object value = data.get(key);
        return value instanceof Number ? ((Number) value).intValue() : current;
    }

    private static String usbModes(int repeatMode, int shuffleMode) {
        String repeat = "";
        int sh = -1;
        switch (repeatMode) {
            case 0: case 4: repeat = "전체 반복"; sh = 0; break;
            case 1: repeat = "한 곡 반복"; sh = 0; break;
            case 2: case 6: repeat = "폴더 반복"; sh = 0; break;
            case 3: case 5: repeat = "카테고리 반복"; sh = 0; break;
            case 7: repeat = "전체 반복"; sh = 1; break;
            case 9: case 10: repeat = "폴더 반복"; sh = 1; break;
            case 12: case 14: repeat = "한 곡 반복"; sh = 1; break;
            default: break;
        }
        if (sh < 0) {
            if (shuffleMode == 7 || shuffleMode == 9 || shuffleMode == 10 || shuffleMode == 1) sh = 1;
            else if (shuffleMode == 0) sh = 0;
        }
        String shuffle = sh == 1 ? "셔플 켜짐" : "";
        if (repeat.isEmpty()) return shuffle;
        return shuffle.isEmpty() ? repeat : repeat + " · " + shuffle;
    }

    private static boolean isStreamingNotice(String title) {
        return title.contains("다시 사용해 주세요") || title.contains("통신이 원활");   // 실제 곡 이름과 안 겹치는 문구만
    }

    private static String parseArtworkUri(Object value) {
        String raw;
        if (value instanceof CharSequence) {
            raw = value.toString().trim();
        } else if (value instanceof Uri) {
            raw = value.toString().trim();
        } else {
            return "";
        }
        if (raw.length() > 512) return "";
        if (raw.startsWith("content://") || raw.startsWith("file://") || raw.startsWith("/")) {
            return raw;
        }
        return "";
    }

    private static int intExtra(Bundle data, String key) {
        Object value = data.get(key);
        if (value instanceof Number) return ((Number) value).intValue();
        if (value instanceof CharSequence) {
            try {
                return Integer.parseInt(value.toString().trim());
            } catch (NumberFormatException ignored) { }
        }
        return -1;
    }

    static String text(Object value) {
        if (!(value instanceof CharSequence)) return "";
        String text = value.toString().trim();
        return text.substring(0, Math.min(160, text.length()));
    }

    private static Boolean flag(Object value) {
        if (value instanceof Boolean) return (Boolean) value;
        String flag = String.valueOf(value);
        if ("1".equals(flag) || "true".equalsIgnoreCase(flag)) return true;
        if ("0".equals(flag) || "false".equalsIgnoreCase(flag)) return false;
        return null;
    }

    private static long time(Object value) {
        if (value == null) return -1;
        try {
            long result = value instanceof Number ? ((Number) value).longValue() : Long.parseLong(value.toString());
            return Math.max(-1, result);
        } catch (NumberFormatException failure) {
            return -1;
        }
    }
}
