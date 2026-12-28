package io.github.k8home.helper;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 앱 스스로 남길 수 없는 이상(테마 멈춤·네이티브 종료, 분할 화면·도우미 오류)을 블랙박스가 이미 읽는 줄에서 알아본다.
 * 따로 logcat 을 띄우거나 주기적으로 검사하지 않는다. 평소에는 태그만 비교하고, 이상이 있을 때만 파일을 한 번 쓴다.
 *
 * 남기는 것은 종류 이름과 코드 위치(클래스.메서드:줄)뿐이다. 오류 원문·주소·경로는 처음부터 담지 않는다.
 * 테마 앱의 자바 오류는 앱이 직접 남기므로(DriveReports) 여기서는 뺀다. 안드로이드 의존 없음(PC 시험 tools/test_faults.py).
 */
final class FaultWatch {
    static final int KEEP = 8, FRAMES = 10, TOP = 3;
    private static final int TRACE_LIMIT = 512 * 1024;
    private static final Pattern PROCESS = Pattern.compile("Process: ([\\w.:]+), PID: \\d+");
    private static final Pattern NATIVE = Pattern.compile("pid: (\\d+), tid: \\d+, name: .*>>> ([\\w.:]+) <<<");
    private static final Pattern SIGNAL = Pattern.compile("signal \\d+ \\((SIG[A-Z]{2,8})\\)");
    private static final Pattern PC = Pattern.compile("#\\d\\d +pc ([0-9a-f]{8}) +(\\S+)");
    private static final Pattern THROWN = Pattern.compile("(?:Caused by: )?((?:[a-z]\\w*\\.)+[A-Z][\\w$]*)(?::.*)?");
    private static final Pattern AT = Pattern.compile("at ([\\w$.]+)\\.([\\w$<>]+)\\(([^)]*)\\)");

    private static final class Fault {
        final String source;
        final int born;
        final long wall, uptime;
        String proc = "", type = "", pid = "";
        boolean ours, java;
        final List<String> top = new ArrayList<String>(), mine = new ArrayList<String>();
        Fault(String source, int born, long wall, long uptime) { this.source = source; this.born = born; this.wall = wall; this.uptime = uptime; }
        void frame(String f, boolean own) {
            if (own) { if (mine.size() < FRAMES && !mine.contains(f)) mine.add(f); }
            else if (top.size() < TOP) top.add(f);
        }
    }

    private final File store, traces;
    private final Map<String, Fault> open = new LinkedHashMap<String, Fault>();
    private final List<String> fresh = new ArrayList<String>();
    private int turn;

    FaultWatch(File store, File traces) { this.store = store; this.traces = traces; }

    /** 우리 것이면 이름표, 아니면 "". */
    static String source(String proc) {
        if (proc.equals("io.github.k8home") || proc.startsWith("io.github.k8home:")) return "Theme";
        if (proc.startsWith("kr.blackr.customsplit")) return "Split";
        if (proc.startsWith("com.mobis.splitscreen")) return "SplitHost";   // 순정 분할 프로세스. 우리 분할 모듈이 이 안에서 돈다
        return "";
    }

    /** 블랙박스에 새로 담긴 줄만 준다(다시 뜬 logcat 이 되풀이한 줄은 이미 걸러짐). */
    void see(String s, long wall, long uptime) {
        if (s.length() < 24) return;
        char c = s.charAt(21);
        if (c != 'A' && c != 'D') return;   // 거의 모든 줄은 여기서 끝
        String tag = LogMask.tagOf(s);
        boolean runtime = tag.equals("AndroidRuntime"), debug = tag.equals("DEBUG");
        if (!runtime && !debug && !tag.equals("ActivityManager")) return;
        int at = LogMask.bodyAt(s);
        String body = s.substring(at).trim(), key = tag + s.substring(s.indexOf('('), at);
        Fault f = open.get(key);
        if (runtime) java(key, f, body, wall, uptime);
        else if (debug) nativeCrash(key, f, body, wall, uptime);
        else anr(key, f, body, wall, uptime);
    }

    private Fault begin(String key, String source, long wall, long uptime) {
        close(key);
        Fault f = new Fault(source, turn, wall, uptime);
        open.put(key, f);
        return f;
    }

    private void anr(String key, Fault f, String body, long wall, long uptime) {
        if (body.startsWith("ANR in ")) {
            String proc = body.substring(7).split("[ (]", 2)[0], src = source(proc);
            if (src.isEmpty()) { close(key); return; }
            f = begin(key, src, wall, uptime);
            f.proc = proc;
            f.ours = true;
            f.type = "AnrOther";
        } else if (f != null && body.matches("PID: \\d{1,9}")) {
            f.pid = body.substring(5);
        } else if (f != null && body.startsWith("Reason: ")) {
            f.type = body.contains("nput dispatching") || body.contains("keyDispatching") ? "AnrInput" : body.contains("Broadcast of") ? "AnrBroadcast"
                : body.contains("xecuting service") ? "AnrService" : body.contains("ContentProvider") ? "AnrProvider" : "AnrOther";
        }
    }

    private void java(String key, Fault f, String body, long wall, long uptime) {
        if (body.contains("FATAL EXCEPTION")) {
            f = begin(key, "", wall, uptime);
            f.java = true;
            return;
        }
        if (f == null) return;
        Matcher m = PROCESS.matcher(body);
        if (m.matches()) { f.proc = m.group(1); return; }
        m = AT.matcher(body);
        if (m.matches()) { javaFrame(f, m); return; }
        m = THROWN.matcher(body);
        if (m.matches()) {   // 마지막 Caused by 가 진짜 원인이다. 뒤의 설명은 버린다
            String t = m.group(1);
            f.type = t.substring(t.lastIndexOf('.') + 1);
            f.top.clear();
        }
    }

    private static void javaFrame(Fault f, Matcher m) {
        String cls = m.group(1), where = m.group(3);
        boolean helper = cls.startsWith("io.github.k8home.helper."), own = helper || cls.startsWith("io.github.k8home.") || cls.startsWith("kr.blackr.split.");
        if (own && f.java) { f.ours = true; if (helper && f.proc.isEmpty()) f.proc = "helper"; }
        int colon = where.lastIndexOf(':');
        String line = where.startsWith("Native Method") ? "-2" : colon > 0 && where.substring(colon + 1).matches("\\d{1,6}") ? where.substring(colon + 1) : "-1";
        frame(f, cls.substring(cls.lastIndexOf('.') + 1), m.group(2), line, own);
    }

    private static void frame(Fault f, String cls, String method, String line, boolean own) {
        String s = cls + "." + method + ":" + line;
        if (s.matches("[A-Za-z_$][A-Za-z0-9_$]{0,79}\\.[A-Za-z_$<>][A-Za-z0-9_$<>]{0,79}:-?\\d{1,6}")) f.frame(s, own);
    }

    private void nativeCrash(String key, Fault f, String body, long wall, long uptime) {
        Matcher m = NATIVE.matcher(body);
        if (m.matches()) {
            String src = source(m.group(2));
            if (src.isEmpty()) { close(key); return; }
            f = begin(key, src, wall, uptime);
            f.proc = m.group(2);
            f.ours = true;
            f.type = "Native";
            return;
        }
        if (f == null) return;
        m = SIGNAL.matcher(body);
        if (m.lookingAt()) { f.type = "Native" + m.group(1); return; }
        m = PC.matcher(body);
        if (m.lookingAt()) {   // 라이브러리 이름과 그 안의 위치만. 폴더 경로는 버린다
            String lib = m.group(2).substring(m.group(2).lastIndexOf('/') + 1).replaceAll("[^A-Za-z0-9_]", "_");
            if (!lib.isEmpty() && Character.isDigit(lib.charAt(0))) lib = "_" + lib;
            frame(f, lib.length() > 60 ? lib.substring(0, 60) : lib, "pc" + m.group(1), "0", true);
        }
    }

    /** 한 번 읽기가 끝날 때마다. 여러 줄짜리 기록이 나뉘어 올 수 있어 다음 번 읽기까지 기다렸다 닫는다. */
    void endTurn() {
        if (!open.isEmpty()) for (String k : new ArrayList<String>(open.keySet())) if (open.get(k).born < turn) close(k);
        turn++;
    }

    private void close(String key) {
        Fault f = open.remove(key);
        if (f == null || f.type.isEmpty()) return;
        String src = f.source;
        if (f.java) {
            src = f.proc.equals("helper") ? "Helper" : source(f.proc);
            if (src.equals("Theme")) return;                    // 앱이 직접 남긴다
            if (src.isEmpty()) { if (!f.ours) return; src = "Host"; }   // 우리 코드가 다른 순정 프로세스 안에서 낸 오류
        }
        if (f.type.startsWith("Anr")) readTraces(f);
        String error = src + f.type;
        if (!error.matches("[A-Za-z]{1,60}(Error|Exception)")) error = error.matches("[A-Za-z]{1,55}") ? error + "Error" : src + "OtherError";
        StringBuilder b = new StringBuilder();
        int n = 0;
        for (List<String> part : java.util.Arrays.asList(f.top, f.mine)) for (String s : part) if (n < FRAMES) b.append(n++ == 0 ? "" : ",").append(s);
        try { put(f.wall, f.uptime, error, b.toString()); } catch (IOException ignored) { }
        synchronized (this) { fresh.add("◆ 자동 감지 " + error + (n > 0 ? " @ " + b : "")); }
    }

    /** 멈춘 순간 메인 스레드가 있던 곳. 순정이 ANR 때 남기는 파일을 읽기만 한다. 없으면 종류만 보낸다. */
    private void readTraces(Fault f) {
        if (f.wall - traces.lastModified() > 120000L) return;   // 예전 멈춤의 기록
        try {
            BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(traces), "UTF-8"), 8192);
            try {
                // 순정은 여러 프로세스에 0.2초 간격으로 적게 해서, 바쁘면 겹쳐 써 머리말이 깨진다(에뮬레이터에서 확인).
                // 그래서 이름뿐 아니라 끝줄의 번호로도 찾고, 메인 스레드는 "main" 대신 ActivityThread.main 으로도 알아본다.
                boolean named = false;
                int size = 0;
                List<String> stack = new ArrayList<String>(), main = new ArrayList<String>();
                for (String s; size < TRACE_LIMIT && (s = r.readLine()) != null; ) {
                    size += s.length() + 1;
                    String x = s.trim();
                    if (x.startsWith("at ")) {
                        if (stack.size() < 80) stack.add(x);
                        if (main.isEmpty() && x.startsWith("at android.app.ActivityThread.main(")) main.addAll(stack);
                    } else if (x.isEmpty() || x.startsWith("\"")) {
                        stack.clear();
                    } else if (x.startsWith("Cmd line: ")) {
                        named = x.substring(10).equals(f.proc);
                        main.clear();
                    } else if (x.startsWith("----- end ")) {
                        if (named || x.equals("----- end " + f.pid + " -----")) break;
                        main.clear();
                    }
                }
                for (String x : main) {
                    Matcher m = AT.matcher(x);
                    if (m.matches()) javaFrame(f, m);
                }
            } finally { r.close(); }
        } catch (IOException ignored) { }
    }

    /** 블랙박스에 함께 적을 한 줄 요약. USB 로그 요약에도 나온다. */
    synchronized List<String> takeNotes() {
        if (fresh.isEmpty()) return java.util.Collections.<String>emptyList();
        List<String> out = new ArrayList<String>(fresh);
        fresh.clear();
        return out;
    }

    // ── 앱이 가져갈 때까지 보관(최근 8건) ─────────────────────────────

    private List<String> load() {
        List<String> out = new ArrayList<String>();
        if (!store.isFile() || store.length() > 65536L) return out;
        try {
            BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(store), "US-ASCII"), 2048);
            try { for (String s; (s = r.readLine()) != null; ) if (s.matches("\\d{1,18}\\|\\d{1,18}\\|\\d{1,12}\\|[A-Za-z]+\\|\\S*")) out.add(s); } finally { r.close(); }
        } catch (IOException ignored) { }
        return out;
    }

    private void save(List<String> rows) throws IOException {
        File tmp = new File(store.getPath() + ".tmp");
        FileOutputStream out = new FileOutputStream(tmp);
        try {
            for (String s : rows) out.write((s + "\n").getBytes("US-ASCII"));
            out.getFD().sync();
        } finally { out.close(); }
        if (!tmp.renameTo(store)) { store.delete(); if (!tmp.renameTo(store)) throw new IOException("rename"); }
    }

    private static long seq(String row) { return Long.parseLong(row.substring(0, row.indexOf('|'))); }

    private synchronized void put(long wall, long uptime, String error, String frames) throws IOException {
        List<String> rows = load();
        long next = rows.isEmpty() ? Math.max(1L, wall) : Math.max(wall, seq(rows.get(rows.size() - 1)) + 1);   // 다 비운 뒤에도 번호가 겹치지 않게
        while (rows.size() >= KEEP) rows.remove(0);
        rows.add(next + "|" + Math.max(0L, wall) + "|" + uptime + "|" + error + "|" + frames);
        save(rows);
    }

    /** done 번을 받았다고 알리고 남은 것 중 가장 오래된 한 줄을 받는다. 없으면 "none". */
    synchronized String next(long done) {
        if (!store.isFile()) return "none";
        List<String> rows = load();
        boolean changed = false;
        for (int i = rows.size() - 1; i >= 0; i--) if (done > 0L && seq(rows.get(i)) == done) { rows.remove(i); changed = true; }
        if (rows.isEmpty()) { store.delete(); return "none"; }
        if (changed) try { save(rows); } catch (IOException e) { return "none"; }
        return rows.get(0);
    }
}
