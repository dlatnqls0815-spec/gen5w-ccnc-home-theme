package io.github.k8home;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 진단 전송 대기열과 "지금 보내도 되나" 판단. 안드로이드 의존 없음(PC 시험 tools/drive_reports/test_queue.py).
 * 파일 이름에 순서·종류·오류 표시·횟수·시각·번호를 둔다. 순서는 차 시계가 아니라 번호로 정한다(시동 직후 차 시계는 1월 1일이다).
 */
final class ReportQueue {
    static final int MAX = 32, DAY_MAX = 30, DAY_MAX_CRASH = 20;
    static final long KEEP_MS = 7L * 86400000L, BOOT_QUIET_MS = 180000L, RECHECK_MS = 600000L;
    /** 이보다 이르면 차 시계가 아직 안 맞은 것이다(2026-12-01 UTC, 이 기능이 생기기 전). */
    static final long CLOCK_FLOOR = 1796083200000L;

    static final class Item {
        final File file;
        final long seq, wall;
        final boolean crash;
        final String sig, id;
        final int count;
        Item(File file, Matcher m) {
            this.file = file;
            seq = Long.parseLong(m.group(1));
            crash = "c".equals(m.group(2));
            sig = m.group(3);
            count = Integer.parseInt(m.group(4));
            wall = Long.parseLong(m.group(5));
            id = m.group(6);
        }
    }

    private static final Pattern NAME = Pattern.compile("([0-9]{10})-([cm])-([0-9a-f]{8})-([0-9]{1,4})-([0-9]{1,13})-([0-9a-f]{32})\\.json");
    private final File dir;

    ReportQueue(File dir) { this.dir = dir; }

    static boolean clockOk(long wall) { return wall >= CLOCK_FLOOR; }

    /** 0 = 지금 보낸다. 아니면 그만큼 뒤에 다시 본다. */
    static long gate(long sinceBoot, long wall, boolean online) {
        if (sinceBoot < BOOT_QUIET_MS) return BOOT_QUIET_MS - sinceBoot;
        return clockOk(wall) && online ? 0L : RECHECK_MS;
    }

    /** 보관 기한은 두 시각이 모두 믿을 만할 때만 따진다. */
    static boolean expired(Item i, long wall) {
        return clockOk(i.wall) && clockOk(wall) && wall - i.wall > KEEP_MS;
    }

    /** 오래된 것부터. */
    synchronized List<Item> list() {
        List<Item> out = new ArrayList<Item>();
        String[] names = dir.list();
        if (names == null) return out;
        java.util.Arrays.sort(names);
        for (String n : names) {
            Matcher m = NAME.matcher(n);
            if (m.matches()) out.add(new Item(new File(dir, n), m));
            else if (n.endsWith(".tmp")) new File(dir, n).delete();   // 쓰다가 꺼진 조각
        }
        return out;
    }

    /** 보낼 차례: 기한 안의 것 먼저. 기한 지난 것은 뒤로 미뤄, 서버 응답으로 시계가 확인된 다음에 지운다. */
    List<Item> sendOrder(long wall) {
        List<Item> fresh = new ArrayList<Item>(), old = new ArrayList<Item>();
        for (Item i : list()) (expired(i, wall) ? old : fresh).add(i);
        fresh.addAll(old);
        return fresh;
    }

    /**
     * 저장. 같은 오류가 이미 있으면 하나로 합쳐 횟수만 올린다. 이때 새 번호를 쓰므로, 앞 기록을 보내는 중이어도 횟수를 잃지 않는다.
     * 가득 차면 자동으로 남긴 오래된 오류부터, 없으면 오래된 버그 기록부터 지운다. 새 기록은 늘 남긴다.
     */
    synchronized void add(boolean crash, String signature, long wall, String id, byte[] body) throws IOException {
        List<Item> have = list();
        String sig = String.format(java.util.Locale.US, "%08x", signature.hashCode());
        long seq = have.isEmpty() ? 1 : have.get(have.size() - 1).seq + 1;
        List<Item> same = new ArrayList<Item>();
        int count = 1;
        if (crash) for (Item i : have) if (i.crash && i.sig.equals(sig)) { same.add(i); count += i.count; }
        String name = String.format(java.util.Locale.US, "%010d-%s-%s-%d-%d-%s.json",
            seq, crash ? "c" : "m", sig, Math.min(9999, count), Math.max(0L, wall), id);
        if (!NAME.matcher(name).matches()) throw new IOException("name");
        File tmp = new File(dir, id + ".tmp");
        try {
            FileOutputStream out = new FileOutputStream(tmp);
            try { out.write(body); out.getFD().sync(); } finally { out.close(); }
            if (!tmp.renameTo(new File(dir, name))) throw new IOException("rename");
        } finally { tmp.delete(); }
        for (Item i : same) i.file.delete();   // 새 기록이 다 써진 뒤에만 지운다
        have.removeAll(same);
        while (have.size() >= MAX) {
            Item victim = have.get(0);
            for (Item i : have) if (i.crash) { victim = i; break; }
            victim.file.delete();
            have.remove(victim);
        }
    }

    static byte[] read(Item i, int limit) throws IOException {
        FileInputStream in = new FileInputStream(i.file);
        try {
            byte[] b = new byte[limit + 1];
            int n = 0;
            for (int r; n < b.length && (r = in.read(b, n, b.length - n)) > 0; ) n += r;
            if (n > limit) throw new IOException("too large");
            return java.util.Arrays.copyOf(b, n);
        } finally { in.close(); }
    }

    // ── 하루 상한: 앱이 계속 꺼졌다 켜져도 끝없이 보내지 않게 ──

    synchronized boolean mayPost(Item i, long wall) { return posted(wall) < (i.crash ? DAY_MAX_CRASH : DAY_MAX); }

    private int posted(long wall) {
        String[] names = dir.list();
        String head = "day-" + wall / 86400000L + "-";
        int n = 0;
        if (names != null) for (String s : names) {
            if (!s.startsWith("day-")) continue;
            if (s.startsWith(head)) try { n = Math.max(n, Integer.parseInt(s.substring(head.length()))); } catch (NumberFormatException ignored) { }
        }
        return n;
    }

    /** 요청을 보내기 전에 센다(응답을 잃어도 센 것으로). */
    synchronized void notePost(long wall) throws IOException {
        int n = posted(wall) + 1;
        String[] names = dir.list();
        File now = new File(dir, "day-" + wall / 86400000L + "-" + n);
        if (!now.createNewFile() && !now.exists()) throw new IOException("day");
        if (names != null) for (String s : names) if (s.startsWith("day-") && !s.equals(now.getName())) new File(dir, s).delete();
    }
}
