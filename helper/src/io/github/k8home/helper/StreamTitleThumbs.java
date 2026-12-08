package io.github.k8home.helper;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * 멜론·지니 표지 주소 ↔ 곡 이름 짝(2026-12-08).
 *
 * 순정 HKMC_MusicStreaming 은 곡이 바뀔 때 먼저 "AsyncTaskGetAlbumImg ::getThumbImage url: …" 를, 약 0.4초 뒤
 * "[sendSongInfoCluster] … songName == 제목 / isUserInput …" 를 남긴다(실차 로그 20261208-150312).
 * 예전에는 "가장 최근 표지 주소"만 기억해, 다이얼로 곡을 빨리 넘기면 새 제목이 새 주소보다 먼저 와서
 * 이전 곡 표지를 새 곡 표지로 돌려주었다. 이 클래스는 주소를 곡 이름에 묶어 두고 제목으로만 꺼낸다.
 *
 * 안드로이드 의존 없음(PC 단위 시험용). 잠금은 호출자(KeyHelper.streamLock)가 맡는다.
 */
final class StreamTitleThumbs {
    /** 표지 주소가 곡 이름보다 이만큼 앞서 와도 같은 곡으로 본다. */
    static final long PENDING_MAX_MS = 6000L;
    /** 곡 이름이 먼저 오고 표지 주소가 뒤따를 때 허용하는 간격. */
    static final long AFTER_SONG_MS = 1500L;
    private static final int MAX = 40;

    /** 정규화한 제목 → 표지 주소(최근 사용 순). */
    private final LinkedHashMap<String, String> map = new LinkedHashMap<String, String>(48, 0.75f, true);
    private String pendingUrl = "";
    private long pendingWall;
    private String lastSong = "";
    private long lastSongWall;
    private boolean lastSongBound;

    void onThumb(String url, long wall) {
        if (url == null || url.isEmpty()) return;
        // 지금 곡 표지를 다시 받는 것(순정 화면을 열 때 등)은 다음 곡 몫으로 남기지 않는다.
        if (!lastSong.isEmpty() && url.equals(map.get(lastSong))) return;
        if (!lastSong.isEmpty() && !lastSongBound && wall >= lastSongWall && wall - lastSongWall <= AFTER_SONG_MS) {
            put(lastSong, url);
            lastSongBound = true;
            pendingUrl = "";
            return;
        }
        pendingUrl = url;
        pendingWall = wall;
    }

    void onSong(String title, long wall) {
        String key = norm(title);
        if (key.isEmpty()) return;
        // 같은 곡 이름이 다시 찍히면(일시정지·재개 등) 대기 중인 다음 곡 주소를 빼앗지 않는다.
        if (key.equals(lastSong) && map.containsKey(key)) {
            lastSongWall = wall;
            return;
        }
        if (!pendingUrl.isEmpty() && wall >= pendingWall && wall - pendingWall <= PENDING_MAX_MS) {
            put(key, pendingUrl);
            lastSongBound = true;
        } else {
            lastSongBound = map.containsKey(key);
        }
        pendingUrl = "";
        lastSong = key;
        lastSongWall = wall;
    }

    /** 짝을 하나라도 본 적이 있는지(없으면 예전 방식으로 동작). */
    boolean seen() {
        return !map.isEmpty();
    }

    /**
     * 제목으로 표지 주소를 찾는다. 정확히 같으면 그것, 아니면 한쪽이 다른 쪽으로 시작하는(뒤에 "(Feat. …)" 등이
     * 붙은) 가장 최근 것(짧은 쪽 4글자 이상). 없으면 "".
     */
    String lookup(String title) {
        String key = norm(title);
        if (key.isEmpty()) return "";
        String exact = map.get(key);
        if (exact != null) return exact;
        String found = "";
        for (Map.Entry<String, String> e : map.entrySet()) {
            String k = e.getKey();
            if (Math.min(k.length(), key.length()) < 4) continue;
            if (k.startsWith(key) || key.startsWith(k)) found = e.getValue();   // 뒤로 갈수록 최근
        }
        return found;
    }

    private void put(String key, String url) {
        map.put(key, url);
        while (map.size() > MAX) {
            String eldest = map.keySet().iterator().next();
            map.remove(eldest);
        }
    }

    static String norm(String s) {
        if (s == null) return "";
        String lower = s.toLowerCase(Locale.ROOT);
        StringBuilder b = new StringBuilder(lower.length());
        for (int i = 0; i < lower.length(); i++) {
            char c = lower.charAt(i);
            if (Character.isLetterOrDigit(c)) b.append(c);
        }
        return b.toString();
    }
}
