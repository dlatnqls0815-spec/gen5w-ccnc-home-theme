"""1.0.142 앨범 표지 통합 관리 PC 시험. 실제 CoverIndex·StockMedia 를 컴파일해 순정 방송 순서를 흉내 낸다.

  ① 시동 직후 곡 제목보다 표지 방송이 먼저 옴 → 곧 온 곡이 그 표지를 받음(전엔 버림)
  ② 제목·가수가 따로 옴 → 저장된 표지를 찾음(가수 없는 키 ↔ 가수 있는 키)
  ③ 다른 곡 표지 방지: 같은 제목 다른 가수가 둘이면 고르지 않음, 맡긴 표지는 처음 온 새 곡 하나에만, 6초 지나면 안 줌,
     지금 곡에 이미 표지가 있으면 제목 없는 다른 표지로 바꾸지 않음
  ④ 홈·하단바·감시 서비스가 같은 방송을 각자 받아도 같은 결과
사용: python tools/test_cover_store.py [--sdk <Android SDK>]
"""
import fake_r
import argparse
import os
import subprocess
import sys
import tempfile
from pathlib import Path

HERE = Path(__file__).resolve().parent
ROOT = HERE.parent
JAVA = Path(os.environ.get('JAVA_HOME', r'C:\Program Files\Eclipse Adoptium\jdk-17.0.21.10002-hotspot')) / 'bin'
DEFAULT_SDK = Path(os.environ.get('ANDROID_SDK_ROOT', Path.home() / '.local/share/android-sdk'))

# 실행할 때만 쓰는 가벼운 안드로이드 대역(컴파일은 진짜 android.jar 로 한다).
STUBS = {
    'android/os/Bundle.java': r'''package android.os;
import java.util.*;
public class Bundle {
    private final HashMap<String, Object> m = new HashMap<String, Object>();
    public Bundle() { }
    public boolean containsKey(String k) { return m.containsKey(k); }
    public Object get(String k) { return m.get(k); }
    public Set<String> keySet() { return m.keySet(); }
    public boolean isEmpty() { return m.isEmpty(); }
    public int size() { return m.size(); }
    public void putString(String k, String v) { m.put(k, v); }
    public void putInt(String k, int v) { m.put(k, v); }
    public void putLong(String k, long v) { m.put(k, v); }
    public void putBoolean(String k, boolean v) { m.put(k, v); }
    public void putByteArray(String k, byte[] v) { m.put(k, v); }
    public String getString(String k) { Object o = m.get(k); return o instanceof String ? (String) o : null; }
    public String getString(String k, String d) { String s = getString(k); return s == null ? d : s; }
    public int getInt(String k) { return getInt(k, 0); }
    public int getInt(String k, int d) { Object o = m.get(k); return o instanceof Integer ? (Integer) o : d; }
    public long getLong(String k) { return getLong(k, 0L); }
    public long getLong(String k, long d) { Object o = m.get(k); return o instanceof Number ? ((Number) o).longValue() : d; }
    public boolean getBoolean(String k) { return getBoolean(k, false); }
    public boolean getBoolean(String k, boolean d) { Object o = m.get(k); return o instanceof Boolean ? (Boolean) o : d; }
    public byte[] getByteArray(String k) { Object o = m.get(k); return o instanceof byte[] ? (byte[]) o : null; }
}''',
    'android/os/SystemClock.java': r'''package android.os;
public final class SystemClock {
    public static long now = 100000L;
    public static long elapsedRealtime() { return now; }
    public static long uptimeMillis() { return now; }
}''',
    'android/util/Log.java': r'''package android.util;
public final class Log {
    public static int i(String t, String m) { return 0; }
    public static int w(String t, String m) { return 0; }
    public static int w(String t, String m, Throwable e) { return 0; }
    public static int d(String t, String m) { return 0; }
    public static int e(String t, String m) { return 0; }
    public static int e(String t, String m, Throwable e) { return 0; }
}''',
}

PROBE = r'''
package io.github.k8home;

import android.os.Bundle;
import android.os.SystemClock;
import java.util.*;

public class CoverProbe {
    static final String MELON = "com.hkmc.melon_music.widgetupdate";
    static final String CARPLAY = "com.hkmc.dipoaudio.widgetupdate";

    static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
        System.out.println("  ok  " + what);
    }
    // 실행 때는 대역 SystemClock(now 칸)이 실린다(컴파일은 android.jar 라 반사로 만진다).
    static void set(long v) { try { Class.forName("android.os.SystemClock").getField("now").setLong(null, v); } catch (Exception e) { throw new RuntimeException(e); } }
    static void adv(long d) { set(SystemClock.elapsedRealtime() + d); }
    static byte[] jpeg(int seed) {
        byte[] b = new byte[64];
        b[0] = (byte) 0xff; b[1] = (byte) 0xd8; b[2] = (byte) 0xff; b[3] = (byte) 0xe0;
        for (int i = 4; i < b.length; i++) b[i] = (byte) (seed * 31 + i);
        return b;
    }
    static Bundle art(byte[] a) { Bundle b = new Bundle(); b.putByteArray("artwork_raw_image", a); b.putString("filename", ""); return b; }
    static Bundle song(String t, String a) { Bundle b = new Bundle(); b.putString("filename", t); if (a != null) b.putString("artist_name", a); return b; }
    static Bundle songArt(String t, String a, byte[] x) { Bundle b = song(t, a); b.putByteArray("artwork_raw_image", x); return b; }

    public static void main(String[] args) {
        System.out.println("[CoverIndex]");
        CoverIndex idx = new CoverIndex(10);
        idx.put("bt", "Ditto", "", "IMG-D", 0, 1);
        check("IMG-D".equals(idx.find("bt", "Ditto", "NewJeans", 2).image), "제목 먼저 저장 → 가수 채워진 곡으로 찾음");
        idx.put("bt", "Ditto", "NewJeans", "IMG-D", 0, 3);
        check(idx.size() == 1, "가수까지 채운 키로 바뀌며 가수 없는 임시 키 정리");
        check("IMG-D".equals(idx.find("bt", "  ditto ", "", 4).image), "가수 아직 안 옴 + 공백·대소문자 달라도 찾음");
        check(idx.find("melon", "Ditto", "NewJeans", 5) == null, "음원이 다르면 다른 곡");
        idx.put("bt", "Home", "Artist A", "IMG-A", 0, 6);
        idx.put("bt", "Home", "Artist B", "IMG-B", 0, 7);
        check(idx.find("bt", "Home", "", 8) == null, "같은 제목 다른 가수 둘: 가수 모르면 고르지 않음(다른 곡 표지 방지)");
        check("IMG-B".equals(idx.find("bt", "Home", "Artist B", 9).image), "가수까지 같으면 정확히 찾음");
        check(idx.find("bt", "Home", "Artist C", 10) == null, "가수가 다르면 찾지 않음");
        idx.put("carplay", "Hype", "X", "IMG-H", 777, 11);
        check(!idx.dropIfHash("carplay", "Hype", "X", 778) && idx.dropIfHash("carplay", "Hype", "X", 777)
            && idx.find("carplay", "Hype", "X", 12) == null, "다른 곡이 가져간 방송 표지는 앞 곡 기억에서 뺌(해시 같을 때만)");
        CoverIndex small = new CoverIndex(3);
        for (int i = 0; i < 5; i++) small.put("bt", "T" + i, "A", "I" + i, 0, i);
        check(small.size() == 3 && small.find("bt", "T0", "A", 9) == null && small.find("bt", "T4", "A", 9) != null, "오래된 표지부터 정리(LRU)");

        System.out.println("[StockMedia: 제목보다 먼저 온 표지]");
        byte[] A = jpeg(1), B = jpeg(2), C = jpeg(3);
        set(1000000L);
        // ① 시동 직후: 곡 제목 없이 표지 → 1.2초 뒤 제목·가수
        StockMedia home = StockMedia.EMPTY, bar = StockMedia.EMPTY, guard = StockMedia.EMPTY;
        StockMedia[] chains = {home, bar, guard};
        for (int i = 0; i < 3; i++) chains[i] = chains[i].update(MELON, art(A));
        check(chains[0].title.isEmpty(), "제목 없는 표지 방송은 곡을 만들지 않음");
        adv(1200);
        for (int i = 0; i < 3; i++) chains[i] = chains[i].update(MELON, song("Supernova", "aespa"));
        int hashA = chains[0].artworkHash;
        check(hashA != 0 && chains[0].artworkBytes == A, "곧 온 곡이 먼저 온 표지를 받음(전엔 버림)");
        check(chains[1].artworkHash == hashA && chains[2].artworkHash == hashA, "홈·하단바·감시 서비스 모두 같은 결과");
        // 같은 표지를 다른 새 곡이 또 가져가지 않음
        adv(1000);
        StockMedia other = StockMedia.EMPTY.update(MELON, song("Armageddon", "aespa"));
        check(other.artworkHash == 0, "맡긴 표지는 처음 온 새 곡 하나에만");
        // ① 늦게 온 제목: 6초 넘으면 안 줌
        adv(20000);
        StockMedia late = StockMedia.EMPTY.update(CARPLAY, art(B));
        adv(6500);
        late = late.update(CARPLAY, song("Late", "Who"));
        check(late.artworkHash == 0, "6초 넘게 지난 표지는 붙이지 않음");

        System.out.println("[StockMedia: 곡이 바뀔 때 다른 곡 표지 방지]");
        adv(30000);
        StockMedia m = StockMedia.EMPTY.update(CARPLAY, songArt("Song1", "Art1", A));
        int h1 = m.artworkHash;
        adv(100);
        m = m.update(CARPLAY, art(C));   // 다음 곡 표지가 제목보다 먼저(제목 없는 방송)
        check(m.title.equals("Song1") && m.artworkHash == h1, "지금 곡에 이미 표지가 있으면 제목 없는 다른 표지로 안 바꿈");
        adv(300);
        m = m.update(CARPLAY, song("Song2", "Art2"));
        check(m.title.equals("Song2") && m.artworkBytes == C, "다음 곡이 오면 먼저 온 표지를 받음");
        check(StockMedia.orphanAdoptedFrom(m.artworkHash).equals("carplay\nSong1\nArt1"), "표지가 먼저 머물던 앞 곡을 알려 줌(기억에서 뺌)");
        // 제목 뒤 표지(흔한 순서): 지금 곡이 표지가 없으면 붙임
        adv(30000);
        StockMedia n = StockMedia.EMPTY.update(CARPLAY, song("Song3", "Art3"));
        adv(400);
        n = n.update(CARPLAY, art(B));
        check(n.title.equals("Song3") && n.artworkBytes == B, "제목 뒤에 온 표지는 지금 곡에 바로 붙음(기존과 같음)");
        // 가수가 나중에 와도 표지 유지
        adv(30000);
        StockMedia p = StockMedia.EMPTY.update(MELON, songArt("Drama", null, A));
        p = p.update(MELON, song("Drama", "aespa"));
        check(p.artist.equals("aespa") && p.artworkBytes == A, "가수만 나중에 와도 같은 곡·같은 표지");
        System.out.println("COVER_STORE_OK");
    }
}
'''


def run(cmd, cwd):
    r = subprocess.run(cmd, cwd=cwd, capture_output=True, text=True, encoding='utf-8', errors='replace')
    sys.stdout.write(r.stdout)
    if r.returncode:
        sys.stdout.write(r.stderr[-6000:])
        raise SystemExit(r.returncode)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--sdk', type=Path, default=DEFAULT_SDK)
    args = ap.parse_args()
    android_jar = args.sdk / 'platforms/android-19/android.jar'
    with tempfile.TemporaryDirectory() as tmp:
        t = Path(tmp)
        stub_src = t / 'stubs'
        for rel, body in STUBS.items():
            f = stub_src / rel
            f.parent.mkdir(parents=True, exist_ok=True)
            f.write_text(body, encoding='utf-8')
        run([str(JAVA / 'javac'), '-encoding', 'UTF-8', '-d', str(t / 'stub-out')] + [str(p) for p in stub_src.rglob('*.java')], t)
        probe = t / 'io/github/k8home/CoverProbe.java'
        probe.parent.mkdir(parents=True)
        probe.write_text(PROBE, encoding='utf-8')
        run([str(JAVA / 'javac'), '-encoding', 'UTF-8', '-nowarn', '-source', '8', '-target', '8', '-Xlint:-options',
             '-cp', str(android_jar), '-sourcepath', os.pathsep.join([str(ROOT / 'src'), str(ROOT / 'stubs'), str(fake_r.write(ROOT, t / 'gen').parents[3])]), '-d', str(t / 'out'),
             str(ROOT / 'src/io/github/k8home/CoverIndex.java'), str(ROOT / 'src/io/github/k8home/StockMedia.java'), str(probe)], t)
        cp = os.pathsep.join([str(t / 'stub-out'), str(t / 'out'), str(android_jar)])
        run([str(JAVA / 'java'), '-Dsun.stdout.encoding=UTF-8', '-Dfile.encoding=UTF-8', '-cp', cp, 'io.github.k8home.CoverProbe'], t)
    print('TEST_COVER_STORE_OK')


if __name__ == '__main__':
    main()
