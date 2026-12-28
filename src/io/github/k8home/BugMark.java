package io.github.k8home;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

/**
 * 1.0.151: 상단 "버그 기록". 퀵 컨트롤을 닫은 뒤 도우미에 시각 표시·화면 저장을 부탁하고 지금 상태를 기록한다.
 * USB 가 없어도 되고, 나중에 "진단 로그 USB에 저장"을 누르면 함께 담긴다. 모두 배경 스레드에서 한다.
 */
final class BugMark {
    private BugMark() {}

    /** 퀵 컨트롤이 사라진 화면을 찍기 위해 기다리는 시간(닫힘 애니메이션 200~260ms). */
    private static final long CLOSE_MS = 650L;

    static void report(final Context context, final String where, final Runnable diagnostics) {
        final Context app = context.getApplicationContext();
        new Thread(new Runnable() {
            @Override public void run() {
                try { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND); } catch (RuntimeException ignored) { }
                try { Thread.sleep(CLOSE_MS); } catch (InterruptedException ignored) { }
                final String reply = MediaKeys.markBug(where);
                Trace.dump();
                NavBarService.logBarEventsForDiagnostics();
                if (diagnostics != null) {
                    try { diagnostics.run(); } catch (RuntimeException ignored) { }
                }
                try { Thread.sleep(700L); } catch (InterruptedException ignored) { }   // 안내 글이 사진에 찍히지 않게
                boolean marked = reply.startsWith("ok ");
                Runnable usual = new Runnable() {
                    @Override public void run() { say(app, message(app, reply)); }
                };
                // 도우미가 표시하지 못했으면 전송 여부와 상관없이 알린다
                if (!DriveReports.marked(where, usual) || !(marked || "busy".equals(reply))) new Handler(Looper.getMainLooper()).post(usual);
                if (marked && shotFailed()) say(app, shotMessage(app));
            }
        }, "k8-bug-mark").start();
    }

    private static void say(final Context app, final String text) {
        new Handler(Looper.getMainLooper()).post(new Runnable() {
            @Override public void run() { Toast.makeText(app, text, Toast.LENGTH_LONG).show(); }
        });
    }

    /** 도우미는 최대 15초까지 화면을 찍는다. 분명히 실패했을 때만 true(예전 도우미는 모르는 말이라 false). */
    private static boolean shotFailed() {
        for (int i = 0; i < 18; i++) {
            String state = MediaKeys.markShot();
            if ("fail".equals(state)) return true;
            if (!"wait".equals(state)) return false;
            try { Thread.sleep(1000L); } catch (InterruptedException ignored) { return false; }
        }
        return false;
    }

    private static String shotMessage(Context app) {
        String lang = ThemePrefs.language(app);
        return "en".equals(lang) ? "The moment is marked, but the screen picture could not be saved."
            : "es".equals(lang) ? "El momento está marcado, pero no se pudo guardar la captura."
            : "시각은 표시했지만 화면 사진은 저장하지 못했습니다.";
    }

    private static String message(Context app, String reply) {
        String lang = ThemePrefs.language(app);
        boolean en = "en".equals(lang), es = "es".equals(lang);
        if (reply.startsWith("ok ")) {
            String at = reply.substring(3).trim();
            return en ? "Marked " + at + ". Save it to USB later." : es ? "Marcado " + at + ". Guárdalo luego en USB."
                : at + " 순간을 표시했습니다. 나중에 USB에 저장하면 됩니다.";
        }
        if ("busy".equals(reply)) return en ? "Already marked." : es ? "Ya está marcado." : "방금 표시했습니다.";
        return en ? "Could not mark. Install the NEMESIS package." : es ? "No se pudo marcar. Instala el paquete NEMESIS."
            : "도우미가 응답하지 않아 표시하지 못했습니다. NEMESIS 묶음으로 설치해 주세요.";
    }
}
