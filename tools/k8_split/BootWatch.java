package kr.blackr.split.hook;

import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import android.util.Log;
import java.io.BufferedReader;
import java.io.FileReader;
import java.io.IOException;

/**
 * 1.0.92: 켜진 뒤 25초 동안만, 순정 분할 화면의 화면 담당 스레드가 0.5초 넘게 답이 없으면 그때 하던 일을 기록한다.
 * 실차에서 부팅마다 1~6초 멈추는데(2026-12-30 기록, 13번 모두) 우리 코드인지 순정인지 기록이 없어 알 수 없었다. 동작은 바꾸지 않는다.
 *   cpu/wall 이 비슷하면 그 스레드가 일하는 중, cpu 가 훨씬 작으면 다른 것을 기다리거나 차가 바빠 차례가 안 오는 것(state 로 구분).
 */
final class BootWatch implements Runnable {
    static final long WATCH_MS = 25000L, STEP_MS = 250L, LATE_MS = 500L, AGAIN_MS = 1000L;
    static final int MAX_LOGS = 24, MAX_FRAMES = 9;
    private static boolean started;
    private volatile long answered;

    private BootWatch() {}

    static synchronized void start() {
        if (started) return;
        started = true;
        Thread t = new Thread(new BootWatch(), "k8-boot-watch");
        t.setDaemon(true);
        t.start();
    }

    @Override public void run() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND);
        final Thread main = Looper.getMainLooper().getThread();
        final Handler ui = new Handler(Looper.getMainLooper());
        final Runnable pong = new Runnable() { @Override public void run() { answered = SystemClock.uptimeMillis(); } };
        final long begin = SystemClock.uptimeMillis();
        int logs = 0;
        while (logs < MAX_LOGS && SystemClock.uptimeMillis() - begin < WATCH_MS) {
            long asked = SystemClock.uptimeMillis(), cpu = mainCpuMs(), next = LATE_MS;
            answered = 0L;
            ui.post(pong);
            boolean late = false;
            while (answered == 0L && logs < MAX_LOGS && SystemClock.uptimeMillis() - begin < WATCH_MS) {
                SystemClock.sleep(50L);
                long wait = SystemClock.uptimeMillis() - asked;
                if (answered == 0L && wait >= next) {
                    late = true;
                    next = wait + AGAIN_MS;
                    logs++;
                    Log.i("K8Split", "boot stuck at=" + (asked - begin) + " wall=" + wait + " cpu=" + (mainCpuMs() - cpu) + " "
                        + main.getState() + " load=" + load() + " " + frames(main.getStackTrace()));
                }
            }
            if (late && answered != 0L) Log.i("K8Split", "boot free at=" + (asked - begin) + " wall=" + (answered - asked) + " cpu=" + (mainCpuMs() - cpu));
            SystemClock.sleep(STEP_MS);
        }
        ui.removeCallbacks(pong);
    }

    static String frames(StackTraceElement[] stack) {
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < stack.length && i < MAX_FRAMES; i++) {
            String c = stack[i].getClassName();
            s.append(i == 0 ? "" : " < ").append(c.startsWith("android.") ? c.substring(c.lastIndexOf('.') + 1) : c).append('.').append(stack[i].getMethodName());
        }
        // 위쪽이 전부 안드로이드 함수면 누가 불렀는지 안 보인다 → 순정·우리 쪽 첫 함수를 덧붙인다.
        for (int i = MAX_FRAMES; i < stack.length; i++) {
            String c = stack[i].getClassName();
            if (c.startsWith("android.") || c.startsWith("java.") || c.startsWith("com.android.") || c.startsWith("dalvik.")) continue;
            return s.append(" << ").append(c).append('.').append(stack[i].getMethodName()).toString();
        }
        return s.toString();
    }

    /** /proc 의 utime+stime(1/100초). 메인 스레드 번호는 프로세스 번호와 같다. */
    private static long mainCpuMs() {
        String s = first("/proc/self/task/" + Process.myPid() + "/stat");
        try {
            String[] f = s.substring(s.lastIndexOf(')') + 2).split(" ");
            return (Long.parseLong(f[11]) + Long.parseLong(f[12])) * 10L;
        } catch (RuntimeException e) { return 0L; }
    }

    private static String load() {
        String s = first("/proc/loadavg");
        int i = s.indexOf(' ');
        return i < 0 ? "?" : s.substring(0, i);
    }

    private static String first(String path) {
        try {
            BufferedReader r = new BufferedReader(new FileReader(path), 256);
            try { String l = r.readLine(); return l == null ? "" : l; } finally { r.close(); }
        } catch (IOException e) { return ""; }
    }
}
