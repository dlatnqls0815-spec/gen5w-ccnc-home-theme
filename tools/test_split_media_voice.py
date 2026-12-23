"""PC JVM unit tests & microbenchmarks for 1.0.146 / split 1.0.71 (Symptoms A, B, C)."""
from pathlib import Path
import subprocess
import sys
import tempfile

HERE = Path(__file__).resolve().parent
ROOT = HERE.parent
SPLIT_DIR = HERE / 'k8_split'
sys.path.insert(0, str(SPLIT_DIR))
import overlay  # noqa: E402

SDK = Path.home() / '.local/share/android-sdk/platforms/android-19/android.jar'

TEST_JAVA = r'''
import android.content.Intent;
import android.os.Bundle;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Pattern;
import splitmedia.MediaSnapshot;
import splitmedia.MediaState;
import splitmedia.StockMediaAdapter;

public class SplitMediaVoiceUnitTest {
    private static final Pattern OLD_DISTANCE =
        Pattern.compile("^\\s*[0-9]+([.,][0-9]+)?\\s*(km|m|KM|M|㎞)\\s*$");

    static Intent usbIntent(Map<String, Object> extras) {
        Intent i = new Intent("com.hkmc.audio.usb.widgetupdate");
        Bundle b = new Bundle();
        for (Map.Entry<String, Object> e : extras.entrySet()) {
            Object v = e.getValue();
            if (v instanceof String) b.putString(e.getKey(), (String) v);
            else if (v instanceof Boolean) b.putBoolean(e.getKey(), (Boolean) v);
            else if (v instanceof Integer) b.putInt(e.getKey(), (Integer) v);
            else if (v instanceof Long) b.putLong(e.getKey(), (Long) v);
        }
        i.putExtras(b);
        return i;
    }

    static Intent intentOf(String action, Map<String, Object> extras) {
        Intent i = new Intent(action);
        Bundle b = new Bundle();
        for (Map.Entry<String, Object> e : extras.entrySet()) {
            Object v = e.getValue();
            if (v instanceof String) b.putString(e.getKey(), (String) v);
            else if (v instanceof Boolean) b.putBoolean(e.getKey(), (Boolean) v);
            else if (v instanceof Integer) b.putInt(e.getKey(), (Integer) v);
            else if (v instanceof Long) b.putLong(e.getKey(), (Long) v);
        }
        i.putExtras(b);
        return i;
    }

    static boolean fastDistance(CharSequence t) {
        if (t == null) return false;
        int len = t.length(), s = 0, e = len;
        while (s < e && t.charAt(s) <= ' ') s++;
        while (e > s && t.charAt(e - 1) <= ' ') e--;
        if (e - s < 2 || e - s > 32) return false;
        char c0 = t.charAt(s);
        if (c0 < '0' || c0 > '9') return false;
        int unitStart = e - 1;
        char last = t.charAt(unitStart);
        if (last == '㎞') {
            // ok
        } else if (last == 'm' || last == 'M') {
            if (unitStart > s) {
                char prev = t.charAt(unitStart - 1);
                if ((last == 'm' && prev == 'k') || (last == 'M' && prev == 'K')) unitStart--;
            }
        } else return false;
        int numEnd = unitStart;
        while (numEnd > s && t.charAt(numEnd - 1) <= ' ') numEnd--;
        if (numEnd <= s) return false;
        boolean seenDot = false, seenDigitAfterDot = false;
        for (int i = s; i < numEnd; i++) {
            char ch = t.charAt(i);
            if (ch >= '0' && ch <= '9') { if (seenDot) seenDigitAfterDot = true; }
            else if ((ch == '.' || ch == ',') && !seenDot && i > s) { seenDot = true; }
            else return false;
        }
        return !seenDot || seenDigitAfterDot;
    }

    public static void main(String[] args) {
        // 1. Symptom B: USB Boolean playstate + -1 sentinel (no stuck ▶ / no #15 flicker)
        StockMediaAdapter adapter = new StockMediaAdapter();
        adapter.reset(49);

        Map<String, Object> m1 = new HashMap<String, Object>();
        m1.put("filename", "WHERE IS MY HUSBAND!");
        m1.put("artist_name", "RAYE");
        m1.put("playstate", Boolean.TRUE);
        m1.put("audio_current_time", 46000L);
        m1.put("audio_total_time", 197000L);
        MediaSnapshot s1 = adapter.readDisplayUpdate(49, usbIntent(m1));
        assert s1 != null && s1.playback == MediaSnapshot.Playback.PLAYING : "USB Boolean.TRUE failed: " + s1.playback;
        assert "WHERE IS MY HUSBAND!".equals(s1.title) : "title mismatch";

        // Next 1Hz update sends playstate=-1 (sentinel) and empty filename -> must NOT overwrite PLAYING or title!
        Map<String, Object> m2 = new HashMap<String, Object>();
        m2.put("filename", "");
        m2.put("playstate", -1);
        m2.put("audio_current_time", 47000L);
        m2.put("audio_total_time", 197000L);
        MediaSnapshot s2 = adapter.readDisplayUpdate(49, usbIntent(m2));
        assert s2 != null && s2.playback == MediaSnapshot.Playback.PLAYING : "Sentinel -1 clobbered PLAYING!";
        assert "WHERE IS MY HUSBAND!".equals(s2.title) : "Empty filename clobbered title!";

        // Explicit pause (Boolean.FALSE)
        Map<String, Object> m3 = new HashMap<String, Object>();
        m3.put("playstate", Boolean.FALSE);
        MediaSnapshot s3 = adapter.readDisplayUpdate(49, usbIntent(m3));
        assert s3 != null && s3.playback == MediaSnapshot.Playback.PAUSED : "USB Boolean.FALSE failed";

        // 2. Symptom B: USB mid-song open without playstate -> advancing time infers PLAYING
        adapter.reset(49);
        Map<String, Object> mid1 = new HashMap<String, Object>();
        mid1.put("filename", "WHERE IS MY HUSBAND!");
        mid1.put("artist_name", "RAYE");
        mid1.put("audio_current_time", 45000L);
        mid1.put("audio_total_time", 197000L);
        MediaSnapshot sm1 = adapter.readDisplayUpdate(49, usbIntent(mid1));
        assert sm1.playback == MediaSnapshot.Playback.UNKNOWN : "Initial unknown expected";

        Map<String, Object> mid2 = new HashMap<String, Object>();
        mid2.put("audio_current_time", 46000L);
        mid2.put("audio_total_time", 197000L);
        MediaSnapshot sm2 = adapter.readDisplayUpdate(49, usbIntent(mid2));
        assert sm2.playback == MediaSnapshot.Playback.PLAYING : "Advancing USB time must infer PLAYING, got " + sm2.playback;

        // 3. CarPlay DiPO (115): playstate=1 -> -1 (keep PLAYING) -> 2 (PAUSED)
        adapter.reset(115);
        Map<String, Object> cp1 = new HashMap<String, Object>();
        cp1.put("filename", "Track");
        cp1.put("playstate", 1);
        assert adapter.readDisplayUpdate(115, intentOf("com.hkmc.dipoaudio.widgetupdate", cp1)).playback == MediaSnapshot.Playback.PLAYING;
        Map<String, Object> cp2 = new HashMap<String, Object>();
        cp2.put("playstate", -1);
        assert adapter.readDisplayUpdate(115, intentOf("com.hkmc.dipoaudio.widgetupdate", cp2)).playback == MediaSnapshot.Playback.PLAYING;
        Map<String, Object> cp3 = new HashMap<String, Object>();
        cp3.put("playstate", 2);
        assert adapter.readDisplayUpdate(115, intentOf("com.hkmc.dipoaudio.widgetupdate", cp3)).playback == MediaSnapshot.Playback.PAUSED;

        // 4. Symptom C: fastDistance exact parity + microbenchmark vs Regex
        String[] samples = {
            "77.0 km", "350m", " 1.2 KM ", "500㎞", "0.5km", "12,5 m", "100 M",
            "WHERE IS MY HUSBAND!", "말씀해 주세요", "집으로 안내해 줘", "이 장소로 안내할까요?",
            "123", "km", "m", "12. km", ".5 km", "12.3.4 km", "999999999999999999999 km",
            "100km/h", "서울시 강남구 테헤란로 123", "", "   "
        };
        for (String s : samples) {
            boolean oldR = OLD_DISTANCE.matcher(s).matches();
            boolean newR = fastDistance(s);
            assert oldR == newR : "Distance parity mismatch for '" + s + "': old=" + oldR + " new=" + newR;
        }
        int loops = 20000;
        long t0 = System.nanoTime();
        int cOld = 0;
        for (int i = 0; i < loops; i++) {
            for (String s : samples) if (OLD_DISTANCE.matcher(s).matches()) cOld++;
        }
        long oldNs = System.nanoTime() - t0;
        long t1 = System.nanoTime();
        int cNew = 0;
        for (int i = 0; i < loops; i++) {
            for (String s : samples) if (fastDistance(s)) cNew++;
        }
        long newNs = System.nanoTime() - t1;
        assert cOld == cNew;
        System.out.printf("SPLIT_MEDIA_VOICE_UNIT_OK oldRegex=%.2fms newFast=%.2fms speedup=%.1fx%n",
            oldNs / 1e6, newNs / 1e6, (double) oldNs / Math.max(1L, newNs));
    }
}
'''

# Lightweight JVM stubs for android.content.Intent & android.os.Bundle
STUB_INTENT = r'''
package android.content;
import android.os.Bundle;
public class Intent {
    private final String action;
    private Bundle extras;
    public Intent(String action) { this.action = action; }
    public String getAction() { return action; }
    public Bundle getExtras() { return extras; }
    public Intent putExtras(Bundle b) { this.extras = b; return this; }
}
'''

STUB_BUNDLE = r'''
package android.os;
import java.util.HashMap;
public class Bundle {
    private final HashMap<String, Object> map = new HashMap<String, Object>();
    public boolean containsKey(String k) { return map.containsKey(k); }
    public Object get(String k) { return map.get(k); }
    public void putString(String k, String v) { map.put(k, v); }
    public void putBoolean(String k, boolean v) { map.put(k, Boolean.valueOf(v)); }
    public void putInt(String k, int v) { map.put(k, Integer.valueOf(v)); }
    public void putLong(String k, long v) { map.put(k, Long.valueOf(v)); }
}
'''


def main():
    with tempfile.TemporaryDirectory() as tmp:
        work = Path(tmp)
        src = work / 'src'
        (src / 'android/content').mkdir(parents=True)
        (src / 'android/os').mkdir(parents=True)
        (src / 'splitmedia').mkdir(parents=True)
        (src / 'android/content/Intent.java').write_text(STUB_INTENT, encoding='utf8')
        (src / 'android/os/Bundle.java').write_text(STUB_BUNDLE, encoding='utf8')
        snap = overlay.SPLIT / 'hook/src/splitmedia/MediaSnapshot.java'
        (src / 'splitmedia/MediaSnapshot.java').write_bytes(snap.read_bytes())
        overlay.media_adapter(src / 'splitmedia')
        overlay.media_state(src / 'splitmedia')
        (src / 'SplitMediaVoiceUnitTest.java').write_text(TEST_JAVA, encoding='utf8')
        classes = work / 'classes'
        classes.mkdir()
        files = sorted(src.rglob('*.java'))
        subprocess.run(['javac', '-encoding', 'UTF-8', '-d', str(classes), *[str(f) for f in files]], check=True)
        subprocess.run(['java', '-ea', '-cp', str(classes), 'SplitMediaVoiceUnitTest'], check=True)


if __name__ == '__main__':
    main()
