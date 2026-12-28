package io.github.k8home.helper;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

/**
 * 1.0.151: 블랙박스 파일(안드로이드 의존 없음, PC 시험 tools/test_blackbox.py). 크기가 정해진 조각 파일을 돌려 쓰고 오래된 것부터 지운다.
 * 줄은 메모리에 모았다가 FLUSH_MS 마다 한 번에 쓴다(플래시·CPU 부담 줄이기). 같은 줄은 한 번만, 한 태그가 쏟아지면 나머지는 줄 수만 남긴다.
 */
final class LogRing {
    static final long FLUSH_MS = 10000L;
    static final int FLUSH_BYTES = 32 * 1024;
    /** 한 태그가 10초 동안 남길 수 있는 줄 수. */
    static final int TAG_LIMIT = 60, CRASH_LIMIT = 400;
    private static final int SEEN = 4096;   // 다시 띄운 logcat 이 버퍼를 처음부터 다시 내보낼 때 겹친 줄을 거르는 기억

    private final File dir;
    private final int segmentBytes, segments;
    private final ByteArrayOutputStream pending = new ByteArrayOutputStream(FLUSH_BYTES + 4096);
    private long pendingSince = -1L;
    private int index;
    private long written, dropped;
    private boolean urgent;

    private final int[] seen = new int[SEEN];
    private final java.util.HashSet<Integer> seenSet = new java.util.HashSet<Integer>(SEEN * 2);
    private int seenAt;

    private String window = "";
    private final Map<String, int[]> counts = new HashMap<String, int[]>();

    LogRing(File dir, int segmentBytes, int segments) {
        this.dir = dir;
        this.segmentBytes = segmentBytes;
        this.segments = segments;
        File[] have = files();
        if (have.length > 0) index = number(have[have.length - 1]);
        for (int i = Math.max(0, have.length - 2); i < have.length; i++) remember(have[i]);
    }

    File current() { return new File(dir, String.format(java.util.Locale.US, "bb-%06d.log", index)); }

    private static int number(File f) {
        try { return Integer.parseInt(f.getName().substring(3, 9)); } catch (RuntimeException e) { return 0; }
    }

    /** 오래된 것부터. */
    synchronized File[] files() {
        File[] all = dir.listFiles();
        if (all == null) return new File[0];
        java.util.ArrayList<File> out = new java.util.ArrayList<File>();
        for (File f : all) if (f.getName().matches("bb-\\d{6}\\.log")) out.add(f);
        File[] a = out.toArray(new File[out.size()]);
        Arrays.sort(a);
        return a;
    }

    /** 도우미가 다시 뜨면(업데이트) 파일 끝부분으로 겹친 줄 기억을 되살린다. */
    private void remember(File f) {
        try {
            FileInputStream in = new FileInputStream(f);
            try {
                long skip = Math.max(0L, f.length() - 256 * 1024L);
                while (skip > 0) { long n = in.skip(skip); if (n <= 0) break; skip -= n; }
                BufferedReader r = new BufferedReader(new InputStreamReader(in, "UTF-8"), 16384);
                for (String line; (line = r.readLine()) != null; ) note(line);
            } finally { in.close(); }
        } catch (IOException ignored) { }
    }

    private boolean note(String line) {
        Integer h = line.hashCode();
        if (!seenSet.add(h)) return false;
        if (seenSet.size() > SEEN) seenSet.remove(seen[seenAt]);
        seen[seenAt] = h;
        seenAt = (seenAt + 1) % SEEN;
        return true;
    }

    private static boolean ourDump, frameDump;   // 읽는 스레드 하나에서만 쓴다

    /** 1.0.157(이슈 #21): 순정이 끝없이 되풀이하는 뜻 없는 줄. 블랙박스 4.2MB 중 절반 넘게 차지했다. */
    static boolean noise(String raw) {
        if (raw.startsWith("E/CarPlay_", 19)) return raw.contains("LAUNCHER_PAGE_CHANGED");
        // 1.0.159(이슈 #24): 무선 안드로이드 오토가 안 붙을 때 누가 Wi-Fi·핫스팟을 켜고 껐는지만 남긴다(모듈 버전 줄은 1초마다 온다)
        if (raw.startsWith("D/WifiService", 19)) return !raw.contains("setWifi") && !raw.contains("persistWifi");
        // 1.0.193: 네이티브 종료 기록의 레지스터·메모리 덤프(실차 블랙박스의 12~32%). 프로세스·신호·코드 위치는 남긴다
        if (raw.startsWith("I/DEBUG", 19)) {
            int at = raw.indexOf("): ") + 3;
            if (at < 3) return false;
            if (raw.startsWith("pid: ", at)) {
                int a = raw.indexOf(">>> ", at), b = raw.indexOf(" <<<", at);
                ourDump = a > 0 && b > a + 4 && !FaultWatch.source(raw.substring(a + 4, b)).isEmpty();
                frameDump = false;
            } else if (raw.startsWith("memory near ", at)) {
                frameDump = ourDump && raw.startsWith("r5", at + 12);
                return !frameDump;
            }
            // 테마·분할 프로세스는 r0~pc 와 r5(달빅 변수 칸) 둘레만 남긴다. 2026-12-26 분할 종료의 원인을 이 값으로 찾았다
            if (raw.startsWith("    ", at)) return !raw.contains("  pc ") && !frameDump && !(ourDump && raw.startsWith("    ", at)
                && (raw.startsWith("r0 ", at + 4) || raw.startsWith("r4 ", at + 4) || raw.startsWith("r8 ", at + 4) || raw.startsWith("ip ", at + 4)));
            return raw.startsWith("***", at);
        }
        return raw.startsWith("W/ActivityManager", 19) && raw.contains("REMOTE.SPLIT.SERVICE") && raw.endsWith("not found");
    }

    /** logcat 한 줄. 겹치거나 넘치면 버린다. */
    synchronized boolean add(String raw, long now) {
        if (raw.isEmpty() || raw.startsWith("--------- ")) return false;
        String tag = LogMask.tagOf(raw);
        String win = raw.length() >= 13 ? raw.substring(0, 13) : "";   // "12-08 15:02:1" = 10초 칸(차 시각 기준, 부팅 때 밀린 줄도 제 칸으로)
        if (!win.equals(window)) { summarize(now); window = win; }
        int[] c = counts.get(tag);
        if (c == null) { c = new int[2]; counts.put(tag, c); }
        boolean crash = "AndroidRuntime".equals(tag) || "DEBUG".equals(tag);
        if (c[0] >= (crash ? CRASH_LIMIT : TAG_LIMIT)) { c[1]++; dropped++; return false; }
        String line = LogMask.mask(raw);
        if (!note(line)) return false;
        c[0]++;
        write(line, now);
        if (crash) urgent = true;
        return true;
    }

    private void summarize(long now) {
        for (Map.Entry<String, int[]> e : counts.entrySet()) {
            if (e.getValue()[1] > 0) write(window + "x      (" + e.getKey() + " " + e.getValue()[1] + "줄 생략)", now);
        }
        counts.clear();
    }

    /** 표시·상태처럼 우리가 넣는 줄(거르지 않음). */
    synchronized void mark(String line, long now) {
        write(line, now);
        urgent = true;
    }

    private void write(String line, long now) {
        try {
            pending.write(line.getBytes("UTF-8"));
            pending.write('\n');
        } catch (IOException impossible) { }
        if (pendingSince < 0) pendingSince = now;
    }

    synchronized boolean due(long now) {
        return pending.size() > 0 && (urgent || pending.size() >= FLUSH_BYTES || now - pendingSince >= FLUSH_MS || now < pendingSince);
    }

    synchronized void flush(boolean sync) throws IOException {
        if (pending.size() == 0) return;
        byte[] data = pending.toByteArray();
        pending.reset();          // 저장이 실패해도 메모리가 계속 늘지 않게 먼저 비운다
        pendingSince = -1L;
        urgent = false;
        File f = current();
        if (f.length() + data.length > segmentBytes && f.length() > 0) {
            index++;
            f = current();
            File[] all = files();
            for (int i = 0; i <= all.length - segments; i++) all[i].delete();
        }
        FileOutputStream out = new FileOutputStream(f, true);
        try {
            out.write(data);
            if (sync) out.getFD().sync();
        } finally { out.close(); }
        written += data.length;
    }

    synchronized long written() { return written; }
    synchronized long dropped() { return dropped; }
}
