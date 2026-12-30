package io.github.k8home.helper;

import android.os.Process;
import android.os.SystemClock;
import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 1.0.151: 로그 블랙박스. 차 logcat 은 1~2분이면 밀려나(실차 로그 2건: 61초·125초, 우리 테마 줄은 0.7%·0.3%) 버그를 보고 설정까지
 * 들어가 저장하면 그 순간이 이미 없었다. 도우미가 필요한 태그만 늘 조금씩 받아 차 안(도우미 전용 폴더)에 돌려 쓴다.
 *
 * 렉이 없도록: 거르기는 네이티브 logcat 이 태그 목록으로 하고(여기로는 필요한 줄만 온다), 읽기·쓰기 스레드와 logcat 모두 배경
 * 우선순위다. 그냥 두면 logcat 은 순정이 한 줄 쓸 때마다(초당 330번) 깨어나므로, 평소에는 재워 두고(SIGSTOP) 15초마다 깨워
 * 밀린 줄을 한 번에 읽는다. 순정 버퍼에는 1분 이상 남아 있어 놓치지 않는다. 시동 뒤 3분은 줄이 많아 3초마다, 저장·표시 때는 바로 읽는다.
 * 다 읽었는지는 깨울 때 넣은 표시 줄이 되돌아오는 것으로 안다. 화면·미디어 키 스레드와는 무관하다.
 * 5분마다 자기 CPU 사용 시간을 함께 적어 실차에서 부담을 숫자로 확인할 수 있다.
 */
final class BlackBox {
    private BlackBox() {}

    static final String TAG = "K8BlackBox";
    static final File DIR = new File("/data/nemesis/logs/k8home.keys/blackbox");
    private static final File OFF = new File("/data/nemesis/logs/k8home.keys/blackbox.off");
    static final int SEGMENT = 1024 * 1024, SEGMENTS = 8;   // 최대 8MB
    private static final long MIN_FREE = 60L * 1024 * 1024; // 차 저장 공간이 이보다 적으면 쉰다
    private static final long GAP_MS = 15000L, BOOT_GAP_MS = 3000L, BOOT_MS = 180000L, ALIVE_MS = 5 * 60000L, STALL_MS = 20000L;
    private static final int SIGCONT = 18, SIGSTOP = 19;
    private static final String TICK = "tick#";
    private static final Object LOCK = new Object();
    private static long asked, served;   // 바로 읽어 달라는 요청 번호 / 끝난 번호
    private static final int SHOTS = 5;

    /** logcat 은 태그 앞부분만으로 고를 수 없어 모두 적는다. 빠진 것이 없는지 tools/test_blackbox.py 가 소스와 대조한다. */
    static final String[] TAGS = {
        // 테마·분할 모듈·도우미
        "K8BlackBox", "K8Trace", "K8SplitExt", "K8ExternalSplit", "K8BridgeSplitHost", "MediaBridge", "K8Diag", "K8Home", "K8HomeNavBar", "K8HomeCover", "K8HomePopup", "K8HomeMap", "K8HomeKeys", "K8HomeCorners",
        "K8HomeBoot", "K8KeyHelper", "K8Bar", "K8Beep", "K8Cabin", "K8ClimateCtrl", "K8ClimateSheet", "K8CustomKey", "K8Emu",
        "K8Favorite", "K8Lyrics", "K8LyricsPre", "K8LyricsUsb", "K8Map", "K8Map2d", "K8Media", "K8MyDrive", "K8NativeWidget", "K8Overlay",
        "K8PhoneBook", "K8Playlist", "K8PopupGuard", "K8QuickControl", "K8QuickSheet", "K8Radio", "K8RadioProg", "K8Settings",
        "K8SettingsBackup", "K8Sound", "K8Split", "K8SplitMedia", "K8SplitWidget", "K8StockApps", "K8StockBody", "K8StockClimate",
        "K8StockHybrid", "K8StockNavigation", "K8StockRoute", "K8StockVehicle", "K8StockWeather", "K8Transport", "K8UsbArt",
        "K8UsbClient", "K8UsbMounts", "K8VehicleSpeed", "K8AdasRoute", "K8CenterProbe", "K8ExtUfi", "K8RouteLearn", "K8Perf", "K8Boot", "CustomSplitVoice", "CustomSplitMedia", "CustomSplitNotice", "K8NoticeBridge", "ccNCVolumeType", "K8LAB",
        // 오류·끊김·화면 전환(순정)
        "AndroidRuntime:E", "DEBUG:I", "ActivityManager:I", "WindowManager:W", "Choreographer:I", "chromium:I", "SurfaceFlinger:W",
        "lowmemorykiller:I", "ModeManager:I", "RadioService:I", "CarPlay_:I", "AAProjection:I", "WifiService:D", "SplitScreenViewMedia:I",
        "AvrcpControllerService:I", "MobisAvrcpControllerService:I", "BluetoothAvrcpCT:I",
    };

    /** 앱 멈춤·분할 화면·도우미 오류 감지. 앱이 "faults <받은 번호>" 로 가져간다. */
    static final FaultWatch FAULTS = new FaultWatch(new File("/data/nemesis/logs/k8home.keys/faults.txt"), new File("/data/anr/traces.txt"));

    private static LogRing ring;
    private static volatile boolean on;
    private static Thread reader;
    private static volatile int logcatPid = -1;
    private static long lastMarkAt = -10000L;

    private static synchronized LogRing ring() {
        if (ring == null) {
            if (!DIR.isDirectory()) DIR.mkdirs();
            HelperFiles.chmod(DIR, 0700);   // 다른 앱이 못 읽게
            ring = new LogRing(DIR, SEGMENT, SEGMENTS);
        }
        return ring;
    }

    static synchronized void start() {
        if (reader != null || OFF.exists()) return;
        on = true;
        reader = new Thread(new Runnable() {
            @Override public void run() {
                try { Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND); } catch (RuntimeException ignored) { }
                loop();
            }
        }, "k8home-blackbox");
        reader.setDaemon(true);
        reader.start();
    }

    /** 설정 스위치. 꺼짐은 파일로 기억해 재부팅 뒤에도 유지한다. */
    static String set(boolean want) {
        if (want) {
            OFF.delete();
            start();
        } else {
            try { OFF.createNewFile(); } catch (IOException e) { KeyHelper.log("blackbox off: " + e); }
            synchronized (BlackBox.class) { on = false; reader = null; }
            synchronized (LOCK) { LOCK.notifyAll(); }
        }
        KeyHelper.log("blackbox " + (want ? "on" : "off"));
        return want ? "on" : "off";
    }

    static String state() { return OFF.exists() ? "off" : "on"; }

    private static void loop() {
        final Thread me = Thread.currentThread();
        LogRing box = ring();
        box.mark("===== 블랙박스 시작 " + stamp() + " 켜진 지 " + SystemClock.elapsedRealtime() / 1000 + "초 =====", SystemClock.elapsedRealtime());
        killStale();
        int failures = 0;
        while (on && reader == me) {
            java.lang.Process p = null;
            long began = SystemClock.elapsedRealtime();
            try {
                List<String> cmd = new ArrayList<String>(Arrays.asList("logcat", "-v", "time", "-b", "main", "-b", "system", "-s"));
                for (String t : TAGS) cmd.add(t.indexOf(':') > 0 ? t : t + ":I");
                p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
                p.getOutputStream().close();
                logcatPid = pidOf(p);
                read(p, box, me);
            } catch (Exception e) {
                Log.w(TAG, "reader: " + e);
            } finally {
                signal(SIGCONT);
                KeyHelper.closeProcess(p);
                logcatPid = -1;
            }
            failures = SystemClock.elapsedRealtime() - began > 60000L ? 0 : failures + 1;
            if (on && reader == me) sleep(Math.min(60000L, 2000L << Math.min(failures, 5)));
        }
        save(box, false);
    }

    private static void read(java.lang.Process p, LogRing box, Thread me) throws IOException {
        InputStream in = p.getInputStream();
        byte[] buf = new byte[16384];
        java.io.ByteArrayOutputStream line = new java.io.ByteArrayOutputStream(512);
        long aliveAt = SystemClock.elapsedRealtime() + 30000L, spaceAt = 0L, turn = 0L;
        boolean room = true;
        while (on && reader == me) {
            long now = SystemClock.elapsedRealtime();
            if (now >= spaceAt) { room = DIR.getUsableSpace() > MIN_FREE; spaceAt = now + 60000L; }
            long serving;
            synchronized (LOCK) { serving = asked; }
            if (now >= aliveAt) {
                aliveAt = now + ALIVE_MS;
                Log.i(TAG, "alive up=" + now / 1000 + "s saved=" + box.written() / 1024 + "KB dropped=" + box.dropped()
                    + " cpu(helper)=" + Process.getElapsedCpuTime() + "ms cpu(logcat)=" + cpuOf(logcatPid) + "ms");
            }
            String tick = TICK + now + "." + (++turn) + ";";
            Log.i(TAG, tick);
            signal(SIGCONT);
            boolean back = false;
            while (!back) {
                int have = in.available();
                if (have <= 0) {
                    if (ended(p)) return;
                    if (!on || reader != me) return;
                    if (SystemClock.elapsedRealtime() - now > STALL_MS) {   // 살아 있는데 줄이 안 오는 logcat(실차 2026-12-03 전례): 다시 띄운다
                        box.mark("(기록 멈춤: logcat 다시 시작)", now);
                        return;
                    }
                    sleep(60L);
                    continue;
                }
                int n = in.read(buf, 0, Math.min(buf.length, have));
                if (n < 0) return;
                for (int i = 0; i < n; i++) {
                    if (buf[i] == '\n') {
                        String s = trimEnd(line);
                        line.reset();
                        if (s.contains(TICK)) back |= s.contains(tick);
                        else if (!LogRing.noise(s)) {
                            String clean = redactMac(s);
                            if (room && box.add(clean, now)) FAULTS.see(clean, System.currentTimeMillis(), now / 1000);
                        }
                    } else if (line.size() < 2000) line.write(buf[i]);
                }
            }
            signal(SIGSTOP);
            FAULTS.endTurn();
            for (String note : FAULTS.takeNotes()) box.mark(note, now);
            if (box.due(SystemClock.elapsedRealtime())) save(box, false);
            synchronized (LOCK) {
                served = Math.max(served, serving);
                LOCK.notifyAll();
                long until = SystemClock.elapsedRealtime() + (SystemClock.elapsedRealtime() < BOOT_MS ? BOOT_GAP_MS : GAP_MS);
                for (long left; on && reader == me && asked <= serving && (left = until - SystemClock.elapsedRealtime()) > 0L; ) {
                    try { LOCK.wait(left); } catch (InterruptedException ignored) { }
                }
            }
        }
    }

    /** 밀린 줄을 지금 읽게 하고 끝날 때까지 잠깐(최대 3초) 기다린다. 저장·표시 직전에 부른다(배경 스레드). */
    private static void pump() {
        if (!on) return;
        long until = SystemClock.elapsedRealtime() + 3000L;
        synchronized (LOCK) {
            long mine = ++asked;
            LOCK.notifyAll();
            for (long left; on && served < mine && (left = until - SystemClock.elapsedRealtime()) > 0L; ) {
                try { LOCK.wait(left); } catch (InterruptedException ignored) { }
            }
        }
    }

    private static void signal(int sig) {
        int pid = logcatPid;
        if (pid > 0) Process.sendSignal(pid, sig);
    }

    /** 도우미가 갑자기 죽으면 재워 둔 logcat 이 남는다(깨어나지 못해 스스로 못 끝난다). 새로 뜰 때 치운다. */
    private static void killStale() {
        String[] names = new File("/proc").list();
        if (names == null) return;
        for (String n : names) {
            if (n.isEmpty() || !Character.isDigit(n.charAt(0))) continue;
            try {
                BufferedReader r = new BufferedReader(new FileReader("/proc/" + n + "/cmdline"), 512);
                String s;
                try { s = r.readLine(); } finally { r.close(); }
                if (s != null && s.startsWith("logcat") && s.contains(TAG + ":I")) Process.sendSignal(Integer.parseInt(n), Process.SIGNAL_KILL);
            } catch (Exception ignored) { }
        }
    }

    private static final java.util.regex.Pattern MAC_ADDR =
        java.util.regex.Pattern.compile("(?i)\\b[0-9a-f]{2}(?::[0-9a-f]{2}){5}\\b");

    static String redactMac(String s) {
        if (s == null || s.indexOf(':') < 0) return s;
        return MAC_ADDR.matcher(s).replaceAll("XX:XX:XX:XX:XX:XX");
    }

    private static String trimEnd(java.io.ByteArrayOutputStream line) throws IOException {
        String s = line.toString("UTF-8");
        return s.endsWith("\r") ? s.substring(0, s.length() - 1) : s;
    }

    private static void save(LogRing box, boolean sync) {
        try { box.flush(sync); } catch (IOException e) { Log.w(TAG, "write: " + e); }
    }

    private static boolean ended(java.lang.Process p) {
        try { p.exitValue(); return true; } catch (IllegalThreadStateException running) { return false; }
    }

    private static int pidOf(java.lang.Process p) {
        try {
            java.lang.reflect.Field f = p.getClass().getDeclaredField("pid");
            f.setAccessible(true);
            return f.getInt(p);
        } catch (Exception e) { return -1; }
    }

    /** /proc/<pid>/stat 의 utime+stime(1/100초 단위) → ms. */
    private static long cpuOf(int pid) {
        if (pid <= 0) return -1L;
        try {
            BufferedReader r = new BufferedReader(new FileReader("/proc/" + pid + "/stat"), 512);
            try {
                String s = r.readLine();
                String[] f = s.substring(s.lastIndexOf(')') + 2).split(" ");
                return (Long.parseLong(f[11]) + Long.parseLong(f[12])) * 10L;
            } finally { r.close(); }
        } catch (Exception e) { return -1L; }
    }

    private static void sleep(long ms) { try { Thread.sleep(ms); } catch (InterruptedException ignored) { } }

    private static String stamp() { return new SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(new Date()); }

    // ── "지금 이상해요" ─────────────────────────────────────────────

    /** 마지막 화면 저장 결과 "wait" / "ok" / "fail" / "none". 앱이 "markshot" 으로 묻는다. */
    private static volatile String shotState = "none";

    static String shotState() { return shotState; }

    /** 시각을 표시하고 화면을 찍는다. 답은 바로 하고 화면은 배경에서 저장한다. */
    static synchronized String mark(final String where) {
        long now = SystemClock.elapsedRealtime();
        if (now - lastMarkAt < 3000L) return "busy";
        lastMarkAt = now;
        shotState = "wait";
        String at = stamp();
        final String name = "screen-" + new SimpleDateFormat("MMdd-HHmmss", Locale.US).format(new Date()) + ".png";
        final LogRing box = ring();
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                try { Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND); } catch (RuntimeException ignored) { }
                File shot = new File(DIR, name);
                shoot(shot);
                shotState = shot.length() >= 100L ? "ok" : "fail";
                pump();   // 그 순간까지의 줄을 먼저 넣고 표시한다
                box.mark("★★★ 지금 이상해요 " + at + " (" + where + ") " + name, SystemClock.elapsedRealtime());
                save(box, true);
            }
        }, "k8home-mark");
        t.start();
        return "ok " + at.substring(6, 11);
    }

    private static void shoot(File f) {
        java.lang.Process p = null;
        long began = SystemClock.elapsedRealtime();
        try {
            p = new ProcessBuilder("screencap", "-p", f.getPath()).redirectErrorStream(true).start();
            p.getOutputStream().close();
            long until = began + 15000L;
            while (!ended(p) && SystemClock.elapsedRealtime() < until) sleep(100L);
            if (!ended(p) || f.length() < 100L) { f.delete(); Log.w(TAG, "screen shot failed"); }
            else Log.i(TAG, "screen shot " + f.getName() + " " + f.length() / 1024 + "KB " + (SystemClock.elapsedRealtime() - began) + "ms");
        } catch (IOException e) {
            f.delete();
            Log.w(TAG, "screen shot: " + e);
        } finally { KeyHelper.closeProcess(p); }
        File[] all = shots();
        for (int i = 0; i < all.length - SHOTS; i++) all[i].delete();
    }

    static File[] shots() {
        File[] all = DIR.listFiles();
        ArrayList<File> out = new ArrayList<File>();
        if (all != null) for (File f : all) if (f.getName().startsWith("screen-") && f.getName().endsWith(".png")) out.add(f);
        File[] a = out.toArray(new File[out.size()]);
        Arrays.sort(a);
        return a;
    }

    // ── USB 저장 ───────────────────────────────────────────────

    /** 블랙박스 전체를 쓰면서 요약에 넣을 줄을 고른다. */
    static LogSummary export(OutputStream out) throws IOException {
        LogRing box = ring();
        pump();
        save(box, false);
        LogSummary sum = new LogSummary();
        for (File f : box.files()) {
            if (!f.isFile()) continue;   // 쓰는 사이 돌려 지워진 조각
            BufferedReader r;
            try { r = new BufferedReader(new InputStreamReader(new FileInputStream(f), "UTF-8"), 32768); }
            catch (IOException gone) { continue; }
            try {
                for (String s; (s = r.readLine()) != null; ) {
                    sum.see(s);
                    out.write(s.getBytes("UTF-8"));
                    out.write('\n');
                }
            } finally { r.close(); }
        }
        return sum;
    }
}
