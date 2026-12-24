package io.github.k8home.helper;

import android.content.Intent;
import android.content.IntentFilter;
import android.os.Binder;
import android.os.Handler;
import android.os.Looper;

/**
 * 1.0.157 이슈 #21 시험(에뮬레이터 전용): 순정 라디오 흉내. 홈 0쪽 방송(팝업 닫기)을 받으면 40ms 뒤 같은 채널 방송을 다시 보낸다(제보 로그와 같은 움직임).
 * 쓰기: RadioEcho <지켜볼 초> → 끝나면 "page0=<받은 수> widget=<보낸 수> last2s=<마지막 2초에 받은 수>"
 */
public final class RadioEcho {
    static int page, sent, late;

    public static void main(String[] a) throws Exception {
        final long life = Integer.parseInt(a[0]) * 1000L;
        Looper.prepareMainLooper();
        final Handler h = new Handler();
        final long end = android.os.SystemClock.uptimeMillis() + life;
        // app_process 는 앱이 아니라 registerReceiver 를 못 쓴다: am 명령처럼 활동 관리자에 직접 받는 쪽을 단다.
        final Object am = Class.forName("android.app.ActivityManagerNative").getMethod("getDefault").invoke(null);
        final Class<?> iface = Class.forName("android.content.IIntentReceiver");
        final Binder binder = new Binder() {
            @Override protected boolean onTransact(int code, android.os.Parcel data, android.os.Parcel reply, int flags) throws android.os.RemoteException {
                return true;
            }
        };
        // 앱이 아닌 프로세스에는 방송이 배달되지 않고 "Skipping deliver … PAGE_CHANGED" 기록만 남는다: 그 줄을 받은 것으로 친다.
        final Process p = new ProcessBuilder("logcat", "-v", "time", "-s", "BroadcastQueue:W").redirectErrorStream(true).start();
        Thread t = new Thread() {
            @Override public void run() {
                try {
                    java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(p.getInputStream()));
                    for (String l; (l = r.readLine()) != null; ) if (l.contains("PAGE_CHANGED") && l.contains("ReceiverList")) h.post(new Runnable() {
                        @Override public void run() {
                            if (android.os.SystemClock.uptimeMillis() < end - life + 400) return;   // 시작 전에 남아 있던 기록
                            page++;
                            if (end - android.os.SystemClock.uptimeMillis() < 2000) late++;
                            h.postDelayed(new Runnable() { @Override public void run() { sent++; send(am); } }, 40);
                        }
                    });
                } catch (java.io.IOException ignored) { }
            }
        };
        t.setDaemon(true);
        t.start();
        Object receiver = java.lang.reflect.Proxy.newProxyInstance(iface.getClassLoader(), new Class<?>[] {iface}, new java.lang.reflect.InvocationHandler() {
            @Override public Object invoke(Object o, java.lang.reflect.Method m, Object[] x) { return "asBinder".equals(m.getName()) ? binder : null; }
        });
        call(am, "registerReceiver", null, null, receiver, new IntentFilter("com.android.launcher3.PAGE_CHANGED"), null, 0);
        h.postDelayed(new Runnable() { @Override public void run() { send(am); } }, 500);
        h.postDelayed(new Runnable() {
            @Override public void run() { System.out.println("page0=" + page + " widget=" + sent + " last2s=" + late); p.destroy(); System.exit(0); }
        }, life);
        Looper.loop();
    }

    static void send(Object am) {
        call(am, "broadcastIntent", null, widget(95.3f, "MBC FM4U [대구]"), null, null, 0, null, null, null, -1, false, false, 0);
    }

    static void call(Object target, String name, Object... args) {
        try {
            for (java.lang.reflect.Method m : target.getClass().getMethods())
                if (m.getName().equals(name) && m.getParameterTypes().length == args.length) { m.invoke(target, args); return; }
            throw new IllegalStateException(name);
        } catch (Exception e) { e.printStackTrace(); System.exit(2); }
    }

    static Intent widget(float mhz, String name) {
        return new Intent("com.hkmc.radio.widgetupdate").putExtra("radio_mode", "FM").putExtra("frq_total", mhz)
            .putExtra("broad_name", name).putExtra("radio_sound_off", false);
    }
}
