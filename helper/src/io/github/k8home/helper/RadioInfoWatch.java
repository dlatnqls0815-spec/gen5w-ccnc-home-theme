package io.github.k8home.helper;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 1.0.149(이슈 #20): 순정 라디오(HKMC_RadioGE)의 지금 프로그램 이름·그림을 Wi-Fi 없이 읽는다(읽기만, 순정에 아무것도 안 보냄).
 *
 * 순정은 현대·기아 커넥티드 서버(ExternalTeleManager "EPG": /policy → /broadcast/channels → /schedules/region → cdnUrl)에서
 * 편성표를 받아 메모리에만 두고, 바인더·ContentProvider·위젯 방송(broad_name 까지만)으로는 내주지 않는다. 대신
 *  1) 편성표를 풀 때 프로그램마다 한 줄:
 *     "[EPGManager] : onCompleted() - scheduleDetails[3] programCode : P1 : title : 정오의 희망곡, imgUrl : https://…"
 *  2) 라디오가 켜져 있으면 순정 화면이 안 보여도 30초마다·방송을 바꿀 때마다(MSG_REQ_EPG_REFRESH → 분할 정보 갱신):
 *     "[EPGManager] : getStationLogo() - frequency : 91900, code : 5, stationCode : 1, KeyCode : 50001"
 *     "[EPGManager] : getStationLogo() - path : /data/data/com.hkmc.av.app.radioge/epg_logo/P1###a.jpg"   (그림 받아 둠)
 *     또는 path 가 비고 "… - requestImage, programCode : P1, url : …"                                      (그림 아직)
 *  3) 편성표를 다시 확인할 때(기본 60분) 방송국마다 "… freq : 91900, …, teleProgramTitle : 정오의 희망곡"
 * 를 로그로 남기고, 그림은 epg_logo 폴더에 WEBP 로 저장한다(system uid 앱이라 같은 uid 인 도우미가 읽을 수 있다).
 * 2)의 프로그램 코드를 1)·3)의 제목과 맞춰 답한다. AM 은 순정도 편성을 조회하지 않는다(주파수가 늘 108000 으로 바뀜).
 */
final class RadioInfoWatch {
    static final String TAG_PREFIX = "HKMC_RadioGE";
    static final String ART_DIR = "/data/data/com.hkmc.av.app.radioge/epg_logo";
    static final int ART_MAX_BYTES = 1024 * 1024;
    /** 순정은 30초마다 다시 찍는다: 세 번 넘게 못 보면 옛 프로그램으로 본다. */
    static final long FRESH_MS = 100000L;
    /** 감시를 막 시작했을 때는 순정의 다음 30초 갱신까지 기다린다. */
    static final long WAIT_MS = 45000L;
    /** 라디오를 켠 직후 편성표 받기(제목 줄 묶음)를 놓치지 않게 넉넉히 둔다. */
    static final long IDLE_STOP_MS = 180000L;
    /** 순정 라디오는 위젯 요청·방송 검색마다 줄을 남긴다. 이만큼 조용하면 logcat 이 굳었거나 태그가 바뀐 것. */
    static final long STALL_MS = 120000L;
    private static final long PAIR_MS = 2000L;
    private static final int MAX_TITLES = 3000;
    private static final int MAX_TITLE_CHARS = 100;

    private static final Object LOCK = new Object();
    private static boolean running;
    private static int gen;
    private static long lastQueryAt, watchStartAt;
    private static volatile long lastLineAt;
    private static Process proc;
    private static String tag = "";
    private static File store;
    private static boolean loaded, dirty;

    /** 프로그램 코드 → 제목. 코드는 날이 바뀌어도 같아, 저장해 두고 편성표 줄을 놓친 날에도 쓴다. */
    private static final LinkedHashMap<String, String> titles = new LinkedHashMap<String, String>(256, .75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, String> e) { return size() > MAX_TITLES; }
    };
    private static int curFreq;
    private static String curCode = "", curFile = "";
    private static long curAt;
    private static int openFreq;      // "frequency" 줄은 왔고 코드 줄을 기다리는 중
    private static long openAt;
    private static int hintFreq;      // 0 = 순정 라디오 화면이 정한 이름(지금 방송)
    private static String hintTitle = "";
    private static long hintAt;
    private static int ccs = -1;      // 순정 EPG 서비스 상태(0 = 쓸 수 있음), 모르면 -1

    private RadioInfoWatch() {}

    static void resetForTest() {
        synchronized (LOCK) {
            titles.clear();
            curFreq = openFreq = hintFreq = 0;
            curCode = curFile = hintTitle = "";
            curAt = openAt = hintAt = watchStartAt = 0;
            ccs = -1;
            store = null;
            loaded = false;
            dirty = false;
        }
    }

    // ---- 답 ----

    /**
     * "ok\t<그림 파일 이름 또는 ->\t<제목>" / "wait"(감시 시작 직후) / "none <진단>".
     * kHz 는 지금 FM 주파수(순정 줄의 주파수와 같을 때만 답한다).
     */
    static String query(int kHz, File dataDir) {
        synchronized (LOCK) {
            if (store == null) store = new File(dataDir, "radio-titles.tsv");
        }
        ensure();
        return answer(kHz, System.currentTimeMillis());
    }

    static String answer(int kHz, long now) {
        synchronized (LOCK) {
            long age = now - curAt;
            boolean fresh = kHz > 0 && kHz == curFreq && !curCode.isEmpty() && age >= -5000 && age <= FRESH_MS;
            String title = fresh ? titles.get(curCode) : null;
            if (title != null) return "ok\t" + (curFile.isEmpty() ? "-" : curFile) + "\t" + title;
            if (watchStartAt > 0 && now >= watchStartAt && now - watchStartAt < WAIT_MS && ccs <= 0) return "wait";
            return "none ccs=" + ccs + " tag=" + (tag.isEmpty() ? "-" : tag) + " titles=" + titles.size()
                + " freq=" + curFreq + " code=" + (curCode.isEmpty() ? "-" : "yes")
                + " age=" + (curAt == 0 ? -1 : age / 1000);
        }
    }

    /** 순정이 저장한 프로그램 그림 파일. 이름만 받아 그 폴더 안의 것만 연다. 아니면 null. */
    static File artFile(String name) {
        return safeName(name) ? new File(ART_DIR, name) : null;
    }

    static boolean safeName(String name) {
        return name != null && name.length() >= 5 && name.length() <= 255 && name.indexOf("###") > 0
            && name.indexOf('/') < 0 && name.indexOf('\\') < 0 && name.indexOf('\0') < 0 && name.indexOf('\t') < 0;
    }

    static boolean isImage(byte[] b) {
        if (b == null || b.length < 32) return false;
        if (b[0] == 'R' && b[1] == 'I' && b[2] == 'F' && b[3] == 'F' && b[8] == 'W' && b[9] == 'E' && b[10] == 'B' && b[11] == 'P') {
            // 순정이 아직 쓰는 중이면 머리에 적힌 길이보다 짧다
            long size = (b[4] & 0xffL) | (b[5] & 0xffL) << 8 | (b[6] & 0xffL) << 16 | (b[7] & 0xffL) << 24;
            return size + 8 <= b.length;
        }
        return ((b[0] & 0xff) == 0xff && (b[1] & 0xff) == 0xd8)
            || ((b[0] & 0xff) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G');
    }

    // ---- 줄 해석 ----

    static void feed(String line, long now) {
        if (line == null || line.indexOf(TAG_PREFIX) < 0) return;
        long at = NaviInfoWatch.lineWall(line, now);
        if (at <= 0) return;
        synchronized (LOCK) {
            int i;
            if ((i = line.indexOf("onCompleted() - scheduleDetails[")) >= 0) {
                int code = line.indexOf("] programCode : ", i);
                int title = code < 0 ? -1 : line.indexOf(" : title : ", code + 16);
                int end = title < 0 ? -1 : line.lastIndexOf(", imgUrl : ");
                if (end >= title + 11) learn(line.substring(code + 16, title).trim(), line.substring(title + 11, end));
                return;
            }
            if ((i = line.indexOf(", teleProgramTitle : ")) >= 0) {
                int f = number(line, "freq : ");
                if (f > 0) hint(f, line.substring(i + 21), at);
                return;
            }
            if ((i = line.indexOf("setProgrameName() - value : ")) >= 0) {
                hint(0, line.substring(i + 28), at);
                return;
            }
            if ((i = line.indexOf("isCCSActivated() - isCheckAvailableServiceState  : ")) >= 0) {
                String v = line.substring(i + 51).trim();
                try { ccs = Integer.parseInt(v); } catch (NumberFormatException ignored) { }
                return;
            }
            i = line.indexOf("getStationLogo() - ");
            if (i < 0) return;
            if (curAt > now + 5000) curAt = 0;            // 시계가 뒤로 감(부팅 직후 시각 맞춤)
            if (at < curAt || at < openAt && openAt <= now + 5000) return;   // logcat 을 다시 띄워 옛 줄이 또 온 것
            String rest = line.substring(i + 19);
            if (rest.startsWith("frequency : ")) {
                if (openFreq > 0) clearCurrent();         // 지난번엔 코드 줄이 없었다 = 지금 시각에 맞는 프로그램 없음
                openFreq = Math.max(0, number(rest, "frequency : "));
                openAt = at;
            } else if (openFreq > 0 && at - openAt <= PAIR_MS) {
                if (rest.startsWith("path : ")) {
                    String path = rest.substring(7).trim();
                    if (path.isEmpty()) return;           // 이어서 requestImage 줄이 온다
                    String name = path.substring(path.lastIndexOf('/') + 1);
                    int cut = name.indexOf("###");
                    if (cut > 0) resolve(name.substring(0, cut), path.startsWith(ART_DIR + "/") && safeName(name) ? name : "", at);
                } else if (rest.startsWith("requestImage, programCode : ")) {
                    int url = rest.lastIndexOf(", url : ");
                    if (url > 28) resolve(rest.substring(28, url).trim(), "", at);
                }
            }
        }
    }

    private static void clearCurrent() {
        curCode = curFile = "";
        curFreq = 0;
    }

    private static void resolve(String code, String file, long at) {
        curFreq = openFreq;
        curCode = code;
        curFile = file;
        curAt = at;
        openFreq = 0;
        pairHint();
    }

    private static void hint(int freq, String title, long at) {
        hintFreq = freq;
        hintTitle = title;
        hintAt = at;
        pairHint();
    }

    /** 제목만 온 줄(편성표 재확인·순정 라디오 화면)이 지금 코드 줄과 거의 같은 때면 그 코드의 제목으로 배운다. */
    private static void pairHint() {
        if (curCode.isEmpty() || hintTitle.isEmpty() || Math.abs(hintAt - curAt) > PAIR_MS) return;
        if (hintFreq != 0 && hintFreq != curFreq) return;
        // 순정 화면 이름(주파수 없음)은 바로 뒤에 온 코드 줄하고만 짝짓는다(방송을 막 바꾼 때 앞 방송과 섞이지 않게)
        // 이미 아는 제목은 덮지 않는다(빠르게 방송을 넘기면 앞 방송 이름이 0.3초 안에 겹칠 수 있다).
        if (hintFreq == 0 && (hintAt > curAt || curAt - hintAt > 300 || titles.containsKey(curCode))) return;
        learn(curCode, hintTitle);
    }

    private static void learn(String code, String rawTitle) {
        String title = rawTitle.replace('\t', ' ').replace('\r', ' ').replace('\n', ' ').trim();
        if (code.isEmpty() || code.length() > 64 || code.indexOf('\t') >= 0 || title.isEmpty() || "null".equals(title)) return;
        if (title.length() > MAX_TITLE_CHARS) title = title.substring(0, MAX_TITLE_CHARS);
        if (!title.equals(titles.put(code, title))) dirty = true;
    }

    private static int number(String s, String key) {
        int i = s.indexOf(key);
        if (i < 0) return -1;
        int v = 0, p = i + key.length(), start = p;
        for (; p < s.length() && p - start < 7; p++) {
            char c = s.charAt(p);
            if (c < '0' || c > '9') break;
            v = v * 10 + (c - '0');
        }
        return p == start ? -1 : v;
    }

    // ---- 제목 저장 ----

    static void load(File f) {
        synchronized (LOCK) {
            if (loaded) return;
            loaded = true;
        }
        if (!f.isFile() || f.length() > 1024 * 1024) return;
        BufferedReader r = null;
        try {
            r = new BufferedReader(new InputStreamReader(new FileInputStream(f), "UTF-8"));
            for (String line; (line = r.readLine()) != null; ) {
                int t = line.indexOf('\t');
                if (t <= 0) continue;
                synchronized (LOCK) {
                    String code = line.substring(0, t);
                    if (!titles.containsKey(code)) learn(code, line.substring(t + 1));
                }
            }
        } catch (IOException e) {
            KeyHelper.log("radio titles load: " + e);
        } finally {
            if (r != null) try { r.close(); } catch (IOException ignored) { }
        }
        synchronized (LOCK) { dirty = false; }
    }

    static void save(File f) {
        StringBuilder out = new StringBuilder();
        synchronized (LOCK) {
            if (!dirty) return;
            dirty = false;
            for (Map.Entry<String, String> e : titles.entrySet()) out.append(e.getKey()).append('\t').append(e.getValue()).append('\n');
        }
        File tmp = new File(f.getPath() + ".tmp");
        Writer w = null;
        try {
            w = new OutputStreamWriter(new FileOutputStream(tmp), "UTF-8");
            w.write(out.toString());
            w.close();
            w = null;
            if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f); }
        } catch (IOException e) {
            KeyHelper.log("radio titles save: " + e);
        } finally {
            if (w != null) try { w.close(); } catch (IOException ignored) { }
        }
    }

    // ---- logcat 감시(테마가 라디오 중 물을 때만) ----

    private static void ensure() {
        synchronized (LOCK) {
            lastQueryAt = android.os.SystemClock.elapsedRealtime();
            if (running) return;
            running = true;
            watchStartAt = System.currentTimeMillis();
            final int myGen = ++gen;
            Thread t = new Thread(new Runnable() {
                @Override public void run() { watch(myGen); }
            }, "k8home-radioinfo");
            t.setDaemon(true);
            t.start();
        }
    }

    private static boolean alive(int myGen) {
        synchronized (LOCK) {
            if (!running || gen != myGen) return false;
            if (android.os.SystemClock.elapsedRealtime() - lastQueryAt < IDLE_STOP_MS) return true;
            running = false;
            if (proc != null) proc.destroy();
            return false;
        }
    }

    private static void watch(final int myGen) {
        KeyHelper.log("radioinfo watcher start");
        final File file;
        synchronized (LOCK) { file = store; }
        load(file);
        Thread reaper = new Thread(new Runnable() {
            @Override public void run() {
                boolean on = true;
                while (on) {
                    try { Thread.sleep(15000); } catch (InterruptedException ignored) { return; }
                    on = alive(myGen);
                    save(file);
                    synchronized (LOCK) {
                        if (on && proc != null && android.os.SystemClock.elapsedRealtime() - lastLineAt > STALL_MS) {
                            tag = "";   // 태그부터 다시 찾는다
                            proc.destroy();
                        }
                    }
                }
            }
        }, "k8home-radioinfo-idle");
        reaper.setDaemon(true);
        reaper.start();
        while (alive(myGen)) {
            String name;
            synchronized (LOCK) { name = tag; }
            if (name.isEmpty()) {
                name = findTag();
                synchronized (LOCK) { tag = name; }
            }
            if (name.isEmpty()) {   // 순정 라디오가 아직 한 줄도 안 남김
                try { Thread.sleep(10000); } catch (InterruptedException ignored) { break; }
                continue;
            }
            Process p = null;
            BufferedReader r = null;
            try {
                p = new ProcessBuilder("logcat", "-b", "main", "-v", "time", "-s", name + ":D").redirectErrorStream(true).start();
                synchronized (LOCK) {
                    if (!running || gen != myGen) break;
                    proc = p;
                    lastLineAt = android.os.SystemClock.elapsedRealtime();
                }
                r = new BufferedReader(new InputStreamReader(p.getInputStream(), "UTF-8"));
                for (String line; (line = r.readLine()) != null; ) {
                    lastLineAt = android.os.SystemClock.elapsedRealtime();
                    if (line.indexOf("[EPGManager]") >= 0 || line.indexOf("teleProgramTitle") >= 0
                            || line.indexOf("setProgrameName") >= 0) feed(line, System.currentTimeMillis());
                }
            } catch (Exception e) {
                KeyHelper.log("radioinfo watcher err: " + e);
            } finally {
                KeyHelper.closeProcess(p);
                if (r != null) try { r.close(); } catch (IOException ignored) { }
                synchronized (LOCK) { if (proc == p) proc = null; }
            }
            if (!alive(myGen)) break;
            try { Thread.sleep(1000); } catch (InterruptedException ignored) { break; }
        }
        KeyHelper.log("radioinfo watcher stop");
    }

    /** 순정 라디오 로그 태그("HKMC_RadioGE_v250916")는 판마다 달라 버퍼에서 찾는다. 없으면 "". */
    private static String findTag() {
        Process p = null;
        BufferedReader r = null;
        String found = "";
        try {
            p = new ProcessBuilder("logcat", "-d", "-b", "main", "-v", "tag").redirectErrorStream(true).start();
            r = new BufferedReader(new InputStreamReader(p.getInputStream(), "ISO-8859-1"));
            for (String line; (line = r.readLine()) != null; ) {
                String t = tagOf(line);
                if (!t.isEmpty()) found = t;
            }
        } catch (Exception e) {
            KeyHelper.log("radioinfo tag: " + e);
        } finally {
            KeyHelper.closeProcess(p);
            if (r != null) try { r.close(); } catch (IOException ignored) { }
        }
        if (!found.isEmpty()) KeyHelper.log("radioinfo tag " + found);
        return found;
    }

    /** "D/HKMC_RadioGE_v250916: …" → "HKMC_RadioGE_v250916", 아니면 "". */
    static String tagOf(String line) {
        if (line == null || line.length() < 3 || line.charAt(1) != '/' || !line.startsWith(TAG_PREFIX, 2)) return "";
        int end = 2;
        while (end < line.length()) {
            char c = line.charAt(end);
            if (!(c >= 'A' && c <= 'Z' || c >= 'a' && c <= 'z' || c >= '0' && c <= '9' || c == '_' || c == '.' || c == '-')) break;
            end++;
        }
        return line.substring(2, end);
    }
}
