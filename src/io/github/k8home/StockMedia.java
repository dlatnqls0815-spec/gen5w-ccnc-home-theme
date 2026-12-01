package io.github.k8home;

import android.content.IntentFilter;
import android.os.Bundle;

import java.util.Locale;

/** Payloads consumed by the stock Gen5W launcher's audio widgets. */
final class StockMedia {
    static final String REQUEST = "com.hkmc.request.widgetupdate";
    private static final String BT = "com.hkmc.audio.btaudio.widgetupdate";
    private static final String USB = "com.hkmc.audio.usb.widgetupdate";
    static final String RADIO = "com.hkmc.radio.widgetupdate";
    private static final String NATURE = "com.hkmc.nature_sound.widgetupdate";
    private static final String CARPLAY = "com.hkmc.dipoaudio.widgetupdate";
    // Android Auto 음악(순정 HKMC_GPM): 블루투스·USB 와 같은 항목(filename·artist_name·playstate·audio_*_time), 2026-11-27 K8 확인
    private static final String ANDROID_AUTO = "com.hkmc.gpmaudio.widgetupdate";
    // 순정 멜론·지니 스트리밍(Launcher_WP3.odex MelonMusicView/GenieMusicView 확인, ModeType 0x84/0x83)
    private static final String MELON = "com.hkmc.melon_music.widgetupdate";
    private static final String GENIE = "com.hkmc.genie_music.widgetupdate";
    private static final int MAX_ARTWORK_BYTES = 2 * 1024 * 1024;

    /** ModeManager.ACTION_MODE_CHANGED with ModeConstants$ModeType in EXTRA_MODE_TYPE (automotive.odex). */
    static final String MODE_CHANGED = "com.hkmc.intent.action.MODE_CHANGED";
    static final String MODE_TYPE = "com.hkmc.mode.EXTRA_MODE_TYPE";

    static final StockMedia EMPTY = new StockMedia("", "", "", "", null, -1, -1, -1, -1, null, 0, false);

    final String source, title, artist, settings;
    final Boolean playing;
    final long position, duration;
    private final int repeatMode, shuffleMode;
    /** 위젯 방송에 함께 온 artwork_raw_image(멜론·지니·CarPlay·AA·BT 등). 없으면 null. */
    final byte[] artworkBytes;
    final int artworkHash;
    /** MODE_CHANGED 초기 라벨로만 채워진 임시 제목인지(실제 곡 메타데이터 도착 전). */
    final boolean placeholderTitle;

    private StockMedia(String source, String title, String artist, String settings, Boolean playing,
            long position, long duration, int repeatMode, int shuffleMode, byte[] artworkBytes, int artworkHash,
            boolean placeholderTitle) {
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
        this.placeholderTitle = placeholderTitle;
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
            default: return null;
        }
    }

    StockMedia update(String action, Bundle data) {
        if (data == null) return this;
        String nextSource;
        if (MODE_CHANGED.equals(action)) {
            Object raw = data.get(MODE_TYPE);
            if (!(raw instanceof Number)) return this;
            String[] next = modeSource(((Number) raw).intValue());
            // Keep the current details when the source did not change; widget broadcasts fill the rest.
            if (next == null || next[0].equals(source)) return this;
            return new StockMedia(next[0], next[1], "", "", null, -1, -1, -1, -1, null, 0, true);
        }
        if (RADIO.equals(action)) return radio(data);
        if (BT.equals(action)) nextSource = "bt";
        else if (USB.equals(action)) nextSource = "usb";
        else if (NATURE.equals(action)) nextSource = "nature";
        else if (CARPLAY.equals(action)) nextSource = "carplay";
        else if (ANDROID_AUTO.equals(action)) nextSource = "aa";
        else if (MELON.equals(action)) nextSource = "melon";
        else if (GENIE.equals(action)) nextSource = "genie";
        else return this;

        if (Boolean.TRUE.equals(flag(data.get("invisible")))
                || Boolean.FALSE.equals(flag(data.get("valid_media")))) {
            return nextSource.equals(source) ? EMPTY : this;
        }
        boolean sameSource = nextSource.equals(source);
        String titleKey = "nature".equals(nextSource) ? "title" : "filename";
        boolean hasTitleKey = data.containsKey(titleKey);
        String nextTitle = hasTitleKey ? text(data.get(titleKey)) : sameSource ? title : "";
        if (nextTitle.isEmpty()) return sameSource && hasTitleKey ? EMPTY : this;
        boolean nextPlaceholder = hasTitleKey ? false : (sameSource && placeholderTitle);
        // 순정 멜론·지니는 통신이 안 되면 곡 이름 자리에 안내 문구("통신이 원활한 지역에서 다시 사용해 주세요")를 보낸다(실차
        // 2026-12-01). 곡 제목처럼 보이거나 온라인 표지·가사를 찾지 않게 음원 이름 자리표시로 바꾼다.
        if (("melon".equals(nextSource) || "genie".equals(nextSource)) && isStreamingNotice(nextTitle)) {
            nextTitle = "melon".equals(nextSource) ? "멜론" : "지니 뮤직";
            nextPlaceholder = true;
        }
        boolean sameTitle = sameSource && nextTitle.equals(title);
        String nextArtist = data.containsKey("artist_name") ? text(data.get("artist_name")) : sameTitle ? artist : "";
        if (sameTitle && !nextPlaceholder && nextArtist.isEmpty()) nextArtist = artist;
        boolean sameTrack = sameTitle && nextArtist.equals(artist);
        boolean artistFillIn = sameTitle && artist.isEmpty() && !nextArtist.isEmpty();
        // 자연의 소리는 playstate=1 바로 뒤에 -1(바뀜 없음)을 보낸다(2026-11-24 실차): 0/1 이 아니면 앞 값을 유지한다.
        Boolean sentPlaying = data.containsKey("playstate") ? flag(data.get("playstate")) : null;
        Boolean nextPlaying = sentPlaying != null ? sentPlaying : sameSource ? playing : null;
        long nextPosition = data.containsKey("audio_current_time") ? time(data.get("audio_current_time"))
            : (sameTrack || artistFillIn) ? position : -1;
        long nextDuration = data.containsKey("audio_total_time") ? time(data.get("audio_total_time"))
            : (sameTrack || artistFillIn) ? duration : -1;
        boolean usb = "usb".equals(nextSource);
        int nextRepeat = usb ? mode(data, "repeat", sameSource ? repeatMode : -1) : -1;
        int nextShuffle = usb ? mode(data, "shuffle", sameSource ? shuffleMode : -1) : -1;
        byte[] nextArtwork = null;
        int nextArtworkHash = 0;
        Object rawArt = data.get("artwork_raw_image");
        if (rawArt instanceof byte[]) {
            byte[] bytes = (byte[]) rawArt;
            if (isImageHeader(bytes) && bytes.length <= MAX_ARTWORK_BYTES) {
                nextArtwork = bytes;
                nextArtworkHash = artworkDigest(bytes);
            }
        }
        if (nextArtwork == null && (sameTrack || artistFillIn)) {
            nextArtwork = artworkBytes;
            nextArtworkHash = artworkHash;
        }
        return new StockMedia(nextSource, nextTitle, nextArtist, usbModes(nextRepeat, nextShuffle),
            nextPlaying, nextPosition, nextDuration, nextRepeat, nextShuffle, nextArtwork, nextArtworkHash, nextPlaceholder);
    }

    private StockMedia radio(Bundle data) {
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
        Boolean playing = off == null ? sameSource ? this.playing : null : !off;
        return new StockMedia(nextSource, label, label.equals(station) ? "" : station, presetLabel, playing, -1, -1, -1, -1, null, 0, false);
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

    /** 재생 시트 랜덤 칸: 1 켜짐, 0 꺼짐, -1 모름(USB 만 순정이 알려 줌: 7 끔, 9·10 켬). */
    int sheetShuffle() {
        if (shuffleMode == 7) return 0;
        return shuffleMode == 9 || shuffleMode == 10 ? 1 : -1;
    }

    /** 재생 시트 반복 칸: 0 끔, 1 전체(폴더) 반복, 2 한 곡 반복, -1 모름. */
    int sheetRepeat() {
        switch (repeatMode) {
            case 0: return 0;
            case 1: return 2;
            case 2: case 3: return 1;
            default: return -1;
        }
    }

    private static int mode(Bundle data, String key, int current) {
        Object value = data.get(key);
        return value instanceof Number ? ((Number) value).intValue() : current;
    }

    private static String usbModes(int repeatMode, int shuffleMode) {
        String repeat;
        switch (repeatMode) {
            case 0: repeat = "반복 끔"; break;
            case 1: repeat = "한 곡 반복"; break;
            case 2: repeat = "폴더 반복"; break;
            case 3: repeat = "반복 켜짐"; break;
            default: repeat = ""; break;
        }
        String shuffle = "";
        if (shuffleMode == 7) shuffle = "셔플 끔";
        else if (shuffleMode == 9 || shuffleMode == 10) shuffle = "셔플 켜짐";
        if (repeat.isEmpty()) return shuffle;
        return shuffle.isEmpty() ? repeat : repeat + " · " + shuffle;
    }

    private static boolean isStreamingNotice(String title) {
        return title.contains("다시 사용해 주세요") || title.contains("통신이 원활");   // 실제 곡 이름과 안 겹치는 문구만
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
