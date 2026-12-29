package io.github.k8home.bridge.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Lightweight LRC & Enhanced-LRC (karaoke word/syllable timing) parser for Android 4.4 (API 19).
 *
 * Supports:
 * - Standard LRC:  [01:54.12] You're under arrest
 * - Enhanced LRC:  [01:54.12]<01:54.12>You're <01:54.58>under <01:55.02>arrest<01:55.80>
 * - Multi-stamp:   [00:12.30][01:02.30]Chorus line
 */
public final class LrcParser {
    private static final Pattern LINE_TAG = Pattern.compile("\\[(\\d{1,3}):(\\d{2})(?:[.:](\\d{1,3}))?\\]");
    private static final Pattern WORD_TAG = Pattern.compile("<(\\d{1,3}):(\\d{2})(?:[.:](\\d{1,3}))?>");
    private static final int PARSE_CACHE_SIZE = 12;
    private static final Map<String, List<Line>> PARSE_CACHE =
        new LinkedHashMap<String, List<Line>>(PARSE_CACHE_SIZE + 2, 0.75f, true) {
            @Override protected boolean removeEldestEntry(Map.Entry<String, List<Line>> eldest) {
                return size() > PARSE_CACHE_SIZE;
            }
        };

    public static final class Word {
        public final long startMs;
        public final long endMs;
        public final int charStart;
        public final int charEnd;

        public Word(long startMs, long endMs, int charStart, int charEnd) {
            this.startMs = startMs;
            this.endMs = endMs;
            this.charStart = charStart;
            this.charEnd = charEnd;
        }
    }

    public static final class Line {
        public final long timeMs;
        public final long endMs;
        public final String text;
        public final List<Word> words;

        public Line(long timeMs, long endMs, String text, List<Word> words) {
            this.timeMs = timeMs;
            this.endMs = endMs;
            this.text = text;
            this.words = words == null ? Collections.<Word>emptyList() : words;
        }
    }

    private LrcParser() {}

    public static boolean hasWordTimings(String lrc) {
        return lrc != null && lrc.indexOf('<') >= 0 && WORD_TAG.matcher(lrc).find();
    }

    /** Parses LRC once and shares the immutable line list across Stage, SplitHost, and HMG widget. */
    public static List<Line> parseCached(String lrc) {
        if (lrc == null || lrc.trim().isEmpty()) return Collections.emptyList();
        synchronized (PARSE_CACHE) {
            List<Line> hit = PARSE_CACHE.get(lrc);
            if (hit != null) return hit;
        }
        List<Line> parsed = Collections.unmodifiableList(parse(lrc));
        synchronized (PARSE_CACHE) {
            PARSE_CACHE.put(lrc, parsed);
        }
        return parsed;
    }

    public static void clearCache() {
        synchronized (PARSE_CACHE) {
            PARSE_CACHE.clear();
        }
    }

    public static List<Line> parse(String lrc) {
        if (lrc == null || lrc.trim().isEmpty()) return Collections.emptyList();
        List<Line> out = new ArrayList<Line>();
        String[] rawLines = lrc.split("\\r?\\n");
        for (String raw : rawLines) {
            if (raw == null || raw.isEmpty()) continue;
            Matcher m = LINE_TAG.matcher(raw);
            List<Long> times = new ArrayList<Long>(2);
            int lastEnd = 0;
            while (m.find()) {
                times.add(parseStamp(m.group(1), m.group(2), m.group(3)));
                lastEnd = m.end();
            }
            if (times.isEmpty()) continue;
            String body = raw.substring(lastEnd).trim();
            if (body.isEmpty()) continue;

            for (Long t : times) {
                long lineStart = t.longValue();
                if (body.indexOf('<') >= 0 && WORD_TAG.matcher(body).find()) {
                    Line parsed = parseEnhancedLine(lineStart, body);
                    if (parsed != null) out.add(parsed);
                } else {
                    out.add(new Line(lineStart, 0L, body, Collections.<Word>emptyList()));
                }
            }
        }
        Collections.sort(out, new Comparator<Line>() {
            @Override public int compare(Line a, Line b) {
                return a.timeMs < b.timeMs ? -1 : (a.timeMs > b.timeMs ? 1 : 0);
            }
        });
        return out;
    }

    private static Line parseEnhancedLine(long lineStart, String body) {
        Matcher wm = WORD_TAG.matcher(body);
        StringBuilder clean = new StringBuilder(body.length());
        List<Long> segStarts = new ArrayList<Long>();
        List<Long> segEnds = new ArrayList<Long>();
        List<Integer> segCharStarts = new ArrayList<Integer>();
        List<Integer> segCharEnds = new ArrayList<Integer>();

        int cursor = 0;
        long currentStart = lineStart;
        long lastClose = 0L;

        while (wm.find()) {
            String chunk = body.substring(cursor, wm.start());
            long stamp = parseStamp(wm.group(1), wm.group(2), wm.group(3));
            if (!chunk.isEmpty()) {
                int cStart = clean.length();
                clean.append(chunk);
                int cEnd = clean.length();
                if (!chunk.trim().isEmpty()) {
                    // Explicit end stamp immediately follows this word/syllable
                    segStarts.add(currentStart);
                    segEnds.add(stamp > currentStart ? stamp : 0L);
                    segCharStarts.add(cStart);
                    segCharEnds.add(cEnd);
                }
                if (stamp > lastClose) lastClose = stamp;
            } else {
                if (stamp > lastClose) lastClose = stamp;
            }
            currentStart = stamp;
            cursor = wm.end();
        }
        if (cursor < body.length()) {
            String tail = body.substring(cursor);
            if (!tail.isEmpty()) {
                int cStart = clean.length();
                clean.append(tail);
                int cEnd = clean.length();
                if (!tail.trim().isEmpty()) {
                    segStarts.add(currentStart);
                    segEnds.add(0L);
                    segCharStarts.add(cStart);
                    segCharEnds.add(cEnd);
                }
            }
        }

        String text = clean.toString().trim();
        if (text.isEmpty()) return null;

        int leadTrim = 0;
        while (leadTrim < clean.length() && clean.charAt(leadTrim) <= ' ') leadTrim++;
        int maxLen = text.length();

        List<Word> words = new ArrayList<Word>(segStarts.size());
        for (int i = 0; i < segStarts.size(); i++) {
            long ws = segStarts.get(i).longValue();
            long explicitEnd = segEnds.get(i).longValue();
            long we;
            if (explicitEnd > ws) {
                we = explicitEnd;
            } else if (i + 1 < segStarts.size() && segStarts.get(i + 1).longValue() > ws) {
                we = segStarts.get(i + 1).longValue();
            } else {
                we = ws + 360L;
            }
            int cs = Math.max(0, Math.min(maxLen, segCharStarts.get(i).intValue() - leadTrim));
            int ce = Math.max(cs, Math.min(maxLen, segCharEnds.get(i).intValue() - leadTrim));
            if (ce > cs) words.add(new Word(ws, we, cs, ce));
        }
        long endMs = words.isEmpty() ? lastClose : Math.max(lastClose, words.get(words.size() - 1).endMs);
        return new Line(lineStart, endMs, text, words);
    }

    /** Binary-search active line index for the given playback position (-1 if before first line). */
    public static int activeIndex(List<Line> lines, long posMs) {
        if (lines == null || lines.isEmpty()) return -1;
        int lo = 0, hi = lines.size() - 1, ans = -1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            if (lines.get(mid).timeMs <= posMs) {
                ans = mid;
                lo = mid + 1;
            } else {
                hi = mid - 1;
            }
        }
        return ans;
    }

    /**
     * Exact floating-point character offset [0..line.text.length()] sung at posMs.
     * Pauses cleanly between words when exact end timestamps exist.
     */
    public static float charProgress(List<Line> lines, int index, long posMs) {
        if (lines == null || index < 0 || index >= lines.size()) return 0f;
        Line line = lines.get(index);
        int len = line.text.length();
        if (len == 0 || posMs <= line.timeMs) return 0f;

        if (!line.words.isEmpty()) {
            float charPos = 0f;
            for (int i = 0; i < line.words.size(); i++) {
                Word w = line.words.get(i);
                if (posMs >= w.endMs) {
                    charPos = w.charEnd;
                } else if (posMs >= w.startMs) {
                    float f = (float) (posMs - w.startMs) / (float) Math.max(1L, w.endMs - w.startMs);
                    charPos = w.charStart + (w.charEnd - w.charStart) * clamp01(f);
                    break;
                } else {
                    break;
                }
            }
            return Math.max(0f, Math.min((float) len, charPos));
        }

        long end = line.endMs;
        if (end <= line.timeMs) {
            if (index + 1 < lines.size()) {
                long nextStart = lines.get(index + 1).timeMs;
                long span = nextStart - line.timeMs;
                end = line.timeMs + Math.min(span, Math.max(2400L, len * 210L));
            } else {
                end = line.timeMs + Math.max(3000L, len * 200L);
            }
        }
        if (end <= line.timeMs) return (float) len;
        return clamp01((float) (posMs - line.timeMs) / (float) (end - line.timeMs)) * (float) len;
    }

    /** Returns the currently sung word index, or -1 if in a pause / before / after words. */
    public static int activeWordIndex(Line line, long posMs) {
        if (line == null || line.words.isEmpty()) return -1;
        for (int i = 0; i < line.words.size(); i++) {
            Word w = line.words.get(i);
            if (posMs >= w.startMs && posMs < w.endMs) return i;
        }
        return -1;
    }

    /**
     * Returns 0.0f..1.0f karaoke fill ratio across line.text at posMs.
     * Uses exact syllable/word timestamps when available, otherwise smooth line-duration sweep.
     */
    public static float lineProgress(List<Line> lines, int index, long posMs) {
        if (lines == null || index < 0 || index >= lines.size()) return 0f;
        int len = lines.get(index).text.length();
        if (len == 0) return 0f;
        return clamp01(charProgress(lines, index, posMs) / (float) len);
    }

    /** Returns character highlight cutoff [0..line.text.length()] for Spannable karaoke rendering. */
    public static int highlightCharCount(List<Line> lines, int index, long posMs) {
        if (lines == null || index < 0 || index >= lines.size()) return 0;
        int len = lines.get(index).text.length();
        return Math.max(0, Math.min(len, Math.round(charProgress(lines, index, posMs))));
    }

    private static float clamp01(float v) {
        return v < 0f ? 0f : (v > 1f ? 1f : v);
    }

    private static long parseStamp(String minS, String secS, String fracS) {
        long min = parseLong(minS);
        long sec = parseLong(secS);
        long ms = 0L;
        if (fracS != null && !fracS.isEmpty()) {
            if (fracS.length() == 1) ms = parseLong(fracS) * 100L;
            else if (fracS.length() == 2) ms = parseLong(fracS) * 10L;
            else ms = parseLong(fracS.substring(0, 3));
        }
        return min * 60_000L + sec * 1000L + ms;
    }

    private static long parseLong(String s) {
        try { return Long.parseLong(s); } catch (NumberFormatException e) { return 0L; }
    }
}
