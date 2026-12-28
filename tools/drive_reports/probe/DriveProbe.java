package io.github.k8home;

import android.os.Bundle;
import android.os.Debug;
import android.os.SystemClock;
import java.net.URL;

/** 에뮬레이터 시험 전용(배포 APK 에 들어가지 않음). 앱 프로세스 안에서 전송 주소를 PC 가짜 서버로 바꾸고 기록을 만든다. */
public final class DriveProbe extends android.app.Instrumentation {
    private Bundle args;

    @Override public void onCreate(Bundle a) { super.onCreate(a); args = a; start(); }

    @Override public void onStart() {
        Bundle out = new Bundle();
        try {
            waitForIdleSync();
            final DriveReports r = DriveReports.current;
            if (r == null) throw new IllegalStateException("no profile");
            // live: 앱에 든 실제 구글 주소를 그대로 쓴다(emu_live.py, 가짜 기록만)
            if (!args.containsKey("live")) r.endpoint = new URL("http://10.0.2.2:" + args.getString("port") + "/exec");
            int marks = Integer.parseInt(args.getString("marks", "0"));
            for (int i = 0; i < marks; i++) DriveReports.marked("home", new Runnable() { @Override public void run() { } });
            // bug: 실제 "버그 기록" 버튼이 부르는 길 그대로
            if (args.containsKey("bug")) { BugMark.report(getTargetContext(), "home", null); SystemClock.sleep(5000); }
            if (args.containsKey("crash")) {
                final int kind = Integer.parseInt(args.getString("crash"));
                Thread t = new Thread(new Runnable() { @Override public void run() { boom(kind); } });
                t.start();
                SystemClock.sleep(5000);
            }
            if (args.containsKey("pull")) { r.puller.run(); SystemClock.sleep(4000); }   // 도우미가 알아본 이상 가져오기
            if (args.containsKey("kick")) r.kick(0);
            long cpu = Debug.threadCpuTimeNanos(), began = SystemClock.elapsedRealtime();
            long until = began + 1000L * Integer.parseInt(args.getString("secs", "3"));
            int most = 0;
            while (SystemClock.elapsedRealtime() < until) {
                int n = 0;
                for (Thread t : Thread.getAllStackTraces().keySet()) if (t.getName().startsWith("k8-reports")) n++;
                most = Math.max(most, n);
                if (args.containsKey("drain") && r.queue.list().isEmpty()) break;
                SystemClock.sleep(500);
            }
            int left = 0;
            for (Thread t : Thread.getAllStackTraces().keySet()) if (t.getName().startsWith("k8-reports")) left++;
            StringBuilder q = new StringBuilder();
            for (ReportQueue.Item i : r.queue.list()) q.append(i.crash ? "crash" : "mark").append('x').append(i.count).append(ReportQueue.clockOk(i.wall) ? "" : "?").append(' ');
            out.putString("queue", "[" + q.toString().trim() + "]");
            out.putString("threads", most + "/" + left);
            out.putString("took", String.valueOf(SystemClock.elapsedRealtime() - began));
        } catch (Throwable e) { out.putString("error", String.valueOf(e)); }
        finish(0, out);
    }

    private static void boom(int kind) {
        if (kind == 1) throw new IllegalStateException("DO_NOT_EXPORT_test_contact");
        throw new IllegalArgumentException("DO_NOT_EXPORT_test_contact");
    }
}
