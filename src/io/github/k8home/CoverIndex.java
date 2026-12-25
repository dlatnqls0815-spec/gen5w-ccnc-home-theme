package io.github.k8home;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 1.0.142: 앨범 표지 통합 관리의 "어느 곡 표지인가" 판단(안드로이드 의존 없음, PC 시험 tools/test_cover_store.py).
 *
 * 홈·하단바(분할 칸 포함)·모서리가 각자 최근 표지 6개를 따로 기억해, 내비에서 찾은 표지를 홈이 바로 못 쓰고, 같은 곡이라도
 * 제목과 가수가 따로 오면("제목\n" → "제목\n가수") 키가 달라 못 찾았다. 여기서는
 *  - 키를 음원·제목·가수로 정규화(공백·대소문자)하고,
 *  - 정확히 같은 곡이 없으면 같은 음원·같은 제목 중 "가수가 비어 있는 쪽"과만 짝을 짓되, 후보가 둘 이상(다른 가수의 같은 제목)이면
 *    다른 곡 표지가 나오지 않게 아무것도 고르지 않는다.
 *  - 곡 제목보다 먼저 온 표지(OrphanArt)는 짧은 시간 안에 처음 온 새 곡 하나에만 붙인다.
 */
final class CoverIndex {
    static final class Entry {
        final String source, title, artist, image;
        final int rawHash;   // 방송 표지(artwork_raw_image) 해시, 모르면 0
        long usedAt;

        Entry(String source, String title, String artist, String image, int rawHash, long usedAt) {
            this.source = source;
            this.title = title;
            this.artist = artist;
            this.image = image;
            this.rawHash = rawHash;
            this.usedAt = usedAt;
        }
    }

    private final int max;
    private final int maxChars;
    private int totalChars;
    private final LinkedHashMap<String, Entry> entries = new LinkedHashMap<String, Entry>(16, 0.75f, true);

    CoverIndex(int max) { this(max, 0); }

    CoverIndex(int max, int maxChars) {
        this.max = Math.max(1, max);
        this.maxChars = Math.max(0, maxChars);
    }

    static String norm(String s) {
        if (s == null) return "";
        String t = s.trim().replaceAll("\\s+", " ");
        return t.toLowerCase(Locale.ROOT);
    }

    static String key(String source, String title, String artist) {
        return norm(source) + "\n" + norm(title) + "\n" + norm(artist);
    }

    /** 확실히 맞춘 표지를 넣는다. 반환: 넣었으면 true(같은 그림이 이미 있으면 false). */
    boolean put(String source, String title, String artist, String image, int rawHash, long now) {
        if (image == null || image.isEmpty() || norm(title).isEmpty()) return false;
        String k = key(source, title, artist);
        Entry old = entries.get(k);
        if (old != null && old.image.equals(image)) {
            old.usedAt = now;
            return false;
        }
        // 가수가 채워진 키가 들어오면, 같은 곡의 "가수 없음" 임시 키는 지운다(두 키가 엇갈려 남지 않게).
        if (!norm(artist).isEmpty()) {
            Entry dropped = entries.remove(key(source, title, ""));
            if (dropped != null) totalChars -= dropped.image.length();
        }
        if (old != null) totalChars -= old.image.length();
        entries.put(k, new Entry(source, title, artist, image, rawHash, now));
        totalChars += image.length();
        trim();
        return true;
    }

    /** 정확히 같은 곡 → 없으면 제목·음원이 같고 한쪽 가수가 빈 유일한 후보. 못 찾으면 null. */
    Entry find(String source, String title, String artist, long now) {
        String t = norm(title);
        if (t.isEmpty()) return null;
        Entry exact = entries.get(key(source, title, artist));
        if (exact != null) {
            exact.usedAt = now;
            return exact;
        }
        String s = norm(source), a = norm(artist);
        Entry pick = null;
        String pickImage = null;
        for (Entry e : entries.values()) {
            if (!s.equals(norm(e.source)) || !t.equals(norm(e.title))) continue;
            String ea = norm(e.artist);
            boolean partial = a.isEmpty() || ea.isEmpty();
            if (!partial) continue;   // 둘 다 가수가 있는데 다르면 다른 곡
            if (pick != null && !pickImage.equals(e.image)) return null;   // 후보가 엇갈림: 고르지 않는다
            pick = e;
            pickImage = e.image;
        }
        if (pick != null) pick.usedAt = now;
        return pick;
    }

    /** 다른 곡이 같은 방송 표지를 가져갔으면(제목보다 먼저 온 표지였음) 앞 곡 기억에서 뺀다. */
    boolean dropIfHash(String source, String title, String artist, int rawHash) {
        if (rawHash == 0) return false;
        Entry e = entries.get(key(source, title, artist));
        if (e == null || e.rawHash != rawHash) return false;
        Entry removed = entries.remove(key(source, title, artist));
        if (removed != null) totalChars -= removed.image.length();
        return true;
    }

    int size() { return entries.size(); }

    List<Entry> snapshot() { return new ArrayList<Entry>(entries.values()); }

    void clear() { entries.clear(); totalChars = 0; }

    void trimTo(int maxKeep) {
        int limit = Math.max(0, maxKeep);
        Iterator<Map.Entry<String, Entry>> it = entries.entrySet().iterator();
        while (entries.size() > limit && it.hasNext()) {
            Entry e = it.next().getValue();
            if (e != null) totalChars -= e.image.length();
            it.remove();
        }
        if (entries.isEmpty()) totalChars = 0;
    }

    private void trim() {
        Iterator<Map.Entry<String, Entry>> it = entries.entrySet().iterator();
        while ((entries.size() > max || (maxChars > 0 && entries.size() > 1 && totalChars > maxChars)) && it.hasNext()) {
            Entry e = it.next().getValue();
            if (e != null) totalChars -= e.image.length();
            it.remove();
        }
    }

    /**
     * 곡 제목 없이 먼저 온 방송 표지(시동 직후 CarPlay·멜론 등). 홈·하단바·감시 서비스가 같은 방송을 각자 받아도 결과가 같도록
     * 해시 하나만 두고, 처음 짝지은 곡(adopter)만 다시 받을 수 있다.
     */
    static final class OrphanArt {
        static final long MAX_AGE_MS = 6000L;
        private String source = "";
        private byte[] bytes;
        private int hash;
        private long at = -1L;
        private String adopter = "";
        private String fromTrack = "";

        synchronized void stash(String source, byte[] bytes, int hash, String currentTrack, long now) {
            if (bytes == null || hash == 0) return;
            if (hash == this.hash && source.equals(this.source) && now - at < MAX_AGE_MS) return;   // 같은 방송을 여러 곳이 받음
            this.source = source == null ? "" : source;
            this.bytes = bytes;
            this.hash = hash;
            this.at = now;
            this.adopter = "";
            this.fromTrack = currentTrack == null ? "" : currentTrack;
        }

        /** 새 곡(track)이 제 표지 없이 왔다: 같은 음원, MAX_AGE_MS 안, 아직 다른 곡이 안 가져간 표지면 돌려준다. */
        synchronized byte[] adopt(String source, String track, long now) {
            if (bytes == null || at < 0 || now - at > MAX_AGE_MS || !this.source.equals(source)) return null;
            if (track == null || track.isEmpty() || track.equals(fromTrack)) return null;
            if (!adopter.isEmpty() && !adopter.equals(track)) return null;
            adopter = track;
            return bytes;
        }

        synchronized int hash() { return hash; }

        /** 가져간 곡이 생긴 뒤 표지가 먼저 붙어 있던 앞 곡(없으면 ""). */
        synchronized String fromTrack() { return adopter.isEmpty() ? "" : fromTrack; }

        synchronized void clear() {
            bytes = null;
            hash = 0;
            at = -1L;
            adopter = "";
            fromTrack = "";
            source = "";
        }
    }
}
