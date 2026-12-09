package io.github.k8home.helper;

import java.io.BufferedReader;
import java.io.IOException;
import java.util.Calendar;

/**
 * 순정 내비 로그에서 두 가지를 읽는다(1.0.7, 읽기만).
 *
 * 1) 지도 주야간: ExFW "NimoExSLScreen::onDayNig … screen daynight Changed|Change skip, screenId(1) daynight(1|2), mapTheme(..)".
 *    daynight(1) = 주간 지도, (2) = 야간 지도(K8 실차 로그 12-01·12-03: 22시 2, 15시 1, 15:15:20 2 → 15:15:53 1).
 *    테마가 계기 조도(ILLUMINATE)만 따르면 해 뜬 직후처럼 둘이 다를 때 지도는 주간인데 하단바는 야간이 된다(EV6 제보).
 * 2) EV 도착 배터리: Navi "[NEngRG][P][TBT][Items] typ:0 N rd:<m> sd:.. rt:<분> ico:103 … soc:<%> …".
 *    ico:103 이 목적지 항목, soc 는 도착 때 남을 배터리(0~100). 전기차가 아니면 soc:255(K8 로그 전부).
 *
 * 답: "ok <주야간 0|1|-1> <soc 0~100|-1> <남은 분|-1> <남은 m|-1>" (MediaKeys 응답 버퍼 64바이트 안).
 * 테마가 물을 때만 logcat 을 띄우고, IDLE_STOP_MS 동안 안 물으면 끈다.
 */
final class NaviInfoWatch {
    static final long IDLE_STOP_MS = 90000L;
    /** 목적지 배터리 줄은 이 안에 찍힌 것만 쓴다(길안내가 끝난 뒤 옛 값을 보이지 않게). */
    static final long SOC_FRESH_MS = 10000L;

    private static final Object LOCK = new Object();
    private static boolean running;
    private static int gen;
    private static long lastQueryAt;
    private static Process proc;

    private static int mapNight = -1;
    private static int soc = -1, minutes = -1, meters = -1;
    private static long destAt;   // 목적지 줄이 찍힌 벽시계(ms)

    private NaviInfoWatch() {}

    static String query() {
        ensure();
        synchronized (LOCK) {
            boolean fresh = destAt > 0 && Math.abs(System.currentTimeMillis() - destAt) <= SOC_FRESH_MS;
            return "ok " + mapNight + " " + (fresh ? soc : -1) + " " + (fresh ? minutes : -1) + " " + (fresh ? meters : -1);
        }
    }

    // ---- 줄 해석(안드로이드 의존 없음, PC 시험용) ----

    /** ExFW 지도 주야간 줄이면 1(야간)/0(주간), 아니면 -1. */
    static int parseDayNight(String line) {
        if (line == null || line.indexOf("screen daynight Change") < 0) return -1;
        int i = line.indexOf(" daynight(");
        if (i < 0) return -1;
        int v = intAt(line, i + 10, ')');
        return v == 2 ? 1 : v == 1 ? 0 : -1;
    }

    /** TBT 목적지(ico:103, typ:0) 줄이면 {soc, 분, m}(없는 값 -1, soc 는 0~100 만), 아니면 null. */
    static int[] parseDestination(String line) {
        if (line == null) return null;
        int items = line.indexOf("[TBT][Items]");
        if (items < 0) return null;
        if (field(line, items, "typ:") != 0) return null;
        if (field(line, items, "ico:") != 103) return null;
        int s = field(line, items, "soc:");
        int rt = field(line, items, "rt:");
        int rd = field(line, items, "rd:");
        return new int[] { s >= 0 && s <= 100 ? s : -1, rt >= 0 && rt <= 10080 ? rt : -1, rd };
    }

    /** "MM-dd HH:mm:ss.SSS" 로 시작하는 logcat -v time 줄의 벽시계(ms). 못 읽으면 0. */
    static long lineWall(String line, long now) {
        if (line == null || line.length() < 18 || line.charAt(2) != '-' || line.charAt(5) != ' ') return 0;
        try {
            Calendar c = Calendar.getInstance();
            c.setTimeInMillis(now);
            int year = c.get(Calendar.YEAR);
            c.clear();
            c.set(year, Integer.parseInt(line.substring(0, 2)) - 1, Integer.parseInt(line.substring(3, 5)),
                Integer.parseInt(line.substring(6, 8)), Integer.parseInt(line.substring(9, 11)),
                Integer.parseInt(line.substring(12, 14)));
            long t = c.getTimeInMillis() + Integer.parseInt(line.substring(15, 18));
            if (t - now > 86400000L) {   // 12-31 줄을 1-1 에 읽음
                c.add(Calendar.YEAR, -1);
                t = c.getTimeInMillis() + Integer.parseInt(line.substring(15, 18));
            }
            return t;
        } catch (RuntimeException bad) {
            return 0;
        }
    }

    /** " key:<숫자>" 값(from 뒤에서 낱말 경계로 찾음). 없으면 -1. */
    private static int field(String line, int from, String key) {
        int i = from;
        while (true) {
            i = line.indexOf(key, i);
            if (i < 0) return -1;
            if (i == 0 || line.charAt(i - 1) == ' ') return intAt(line, i + key.length(), ' ');
            i += key.length();
        }
    }

    private static int intAt(String s, int start, char end) {
        long v = 0;
        int i = start;
        for (; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch < '0' || ch > '9') break;
            v = v * 10 + (ch - '0');
            if (v > Integer.MAX_VALUE) return -1;
        }
        if (i == start) return -1;
        if (i < s.length() && s.charAt(i) != end && end != ' ') return -1;
        return (int) v;
    }

    /** 읽은 줄 하나를 반영한다. */
    static void feed(String line, long now) {
        int dn = parseDayNight(line);
        if (dn >= 0) {
            synchronized (LOCK) {
                if (mapNight != dn) KeyHelper.log("navinfo map day/night -> " + (dn == 1 ? "night" : "day"));
                mapNight = dn;
            }
            return;
        }
        int[] d = parseDestination(line);
        if (d == null) return;
        long at = lineWall(line, now);
        synchronized (LOCK) {
            if (at > 0 && at < destAt) return;
            if ((soc < 0) != (d[0] < 0)) KeyHelper.log("navinfo dest soc " + d[0]);
            soc = d[0];
            minutes = d[1];
            meters = d[2];
            destAt = at > 0 ? at : now;
        }
    }

    /** 테스트용 초기화. */
    static void resetForTest() {
        synchronized (LOCK) {
            mapNight = soc = minutes = meters = -1;
            destAt = 0;
        }
    }

    // ---- logcat 감시 ----

    private static void ensure() {
        synchronized (LOCK) {
            lastQueryAt = System.currentTimeMillis();
            if (running) return;
            running = true;
            final int myGen = ++gen;
            Thread t = new Thread(new Runnable() {
                @Override public void run() { watch(myGen); }
            }, "k8home-navinfo");
            t.setDaemon(true);
            t.start();
        }
    }

    private static boolean alive(int myGen) {
        synchronized (LOCK) {
            if (!running || gen != myGen) return false;
            if (System.currentTimeMillis() - lastQueryAt < IDLE_STOP_MS) return true;
            running = false;
            if (proc != null) proc.destroy();
            return false;
        }
    }

    private static void watch(final int myGen) {
        KeyHelper.log("navinfo watcher start");
        // 꺼져 있던 동안 바뀌었을 수 있다: 이번에 (버퍼 포함) 본 값만 알린다
        synchronized (LOCK) { mapNight = -1; }
        // 줄이 없는 동안에도 유휴 정지가 되게 따로 본다(readLine 은 조용하면 무기한 기다린다).
        Thread reaper = new Thread(new Runnable() {
            @Override public void run() {
                while (true) {
                    try { Thread.sleep(15000); } catch (InterruptedException ignored) { return; }
                    if (!alive(myGen)) return;
                }
            }
        }, "k8home-navinfo-idle");
        reaper.setDaemon(true);
        reaper.start();
        while (alive(myGen)) {
            Process p = null;
            BufferedReader r = null;
            try {
                p = new ProcessBuilder("logcat", "-b", "main", "-v", "time", "-s", "ExFW:I", "Navi:I")
                    .redirectErrorStream(true).start();
                synchronized (LOCK) {
                    if (!running || gen != myGen) { p.destroy(); break; }
                    proc = p;
                }
                r = new BufferedReader(new java.io.InputStreamReader(p.getInputStream(), "UTF-8"));
                String line;
                int n = 0;
                while ((line = r.readLine()) != null) {
                    // 두 줄 모양만 본다(Navi 는 초당 수십 줄이라 나머지는 바로 버림)
                    if (line.indexOf("daynight") >= 0 || line.indexOf("ico:103") >= 0) {
                        feed(line, System.currentTimeMillis());
                    }
                    if ((++n & 255) == 0 && !alive(myGen)) break;
                }
            } catch (Exception e) {
                KeyHelper.log("navinfo watcher err: " + e);
            } finally {
                if (r != null) {
                    try { r.close(); } catch (IOException ignored) { }
                }
                if (p != null) {
                    KeyHelper.closeProcess(p);
                    synchronized (LOCK) { if (proc == p) proc = null; }
                }
            }
            if (!alive(myGen)) break;
            try { Thread.sleep(1000); } catch (InterruptedException ignored) { break; }
        }
        KeyHelper.log("navinfo watcher stop");
    }
}
