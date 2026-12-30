package io.github.k8home.bridge.net;

import android.os.Looper;
import io.github.k8home.bridge.core.BridgeModels;
import io.github.k8home.bridge.core.BridgeModels.*;
import io.github.k8home.bridge.core.BridgeProtocol.Frame;
import static io.github.k8home.bridge.core.BridgeProtocol.*;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/**
 * 홈에 들어 있는 진짜 CarBridgeService 를 불러 블루투스↔와이파이를 N번 오가게 한다(가상 차에서 app_process 로 실행, 화면·블루투스 없이).
 * 블루투스는 PC 처럼 로컬 소켓으로 대신하고, 와이파이는 서비스가 여는 실제 TCP 길이다. 가짜 휴대폰은 어느 길로 오든 답한다.
 * 보는 것: 넘어가는 중에 청한 목록·가사가 꼭 한 번씩 오는가, 재생 명령이 두 번 가지 않는가, 어느 길인지 바르게 말하는가, 스레드가 쌓이지 않는가.
 */
public final class FlipTest {
    static final String HOST = "127.0.0.1", PKG = "com.apple.android.music";
    static final ExecutorService pool = Executors.newCachedThreadPool();
    static final ScheduledExecutorService later = Executors.newScheduledThreadPool(2);
    static final ConcurrentMap<String, AtomicInteger> played = new ConcurrentHashMap<String, AtomicInteger>();
    static final ConcurrentMap<String, AtomicInteger> pages = new ConcurrentHashMap<String, AtomicInteger>(), words = new ConcurrentHashMap<String, AtomicInteger>();
    static final AtomicInteger failed = new AtomicInteger();
    static final BlockingQueue<WifiOffer> offers = new LinkedBlockingQueue<WifiOffer>();
    static final Random rnd = new Random(7);
    static volatile String lastError = "";
    static boolean old;
    static final ConcurrentMap<String, Boolean> tickets = new ConcurrentHashMap<String, Boolean>();
    static final AtomicInteger again = new AtomicInteger();

    static void count(ConcurrentMap<String, AtomicInteger> m, String k) { m.putIfAbsent(k, new AtomicInteger()); m.get(k).incrementAndGet(); }

    /** 휴대폰 한쪽 길: 받은 요청에 0~120ms 뒤 답한다. */
    static void phone(final Socket s) {
        pool.execute(new Runnable() { public void run() {
            try {
                final OutputStream out = s.getOutputStream();
                Frame f;
                while ((f = readFrame(s.getInputStream())) != null) {
                    final Frame q = f;
                    if (f.type == TYPE_WIFI_OFFER) offers.add(WifiOffer.fromJson(f.payloadString()));
                    if (f.type == TYPE_PLAY_ITEM) {
                        PlayItem p = PlayItem.fromJson(f.payloadString());
                        // 0.9.18 부터의 휴대폰처럼 같은 번호표는 한 번만 튼다. old 면 예전 휴대폰(번호표 모름, 온 대로 다 튼다).
                        if (!old && !p.once.isEmpty() && tickets.putIfAbsent(p.once, true) != null) again.incrementAndGet();
                        else count(played, p.mediaId);
                    }
                    final Frame a;
                    if (f.type == TYPE_PING) a = new Frame(TYPE_PONG, f.reqId, null);
                    else if (f.type == TYPE_BROWSE_REQ) {
                        BrowseReq b = BrowseReq.fromJson(f.payloadString());
                        a = Frame.ofJson(TYPE_BROWSE_RESP, f.reqId, new BrowseResp(b.pkg, b.parentId, "", true, "", 0, b.offset, null).toJson());
                    } else if (f.type == TYPE_LYRICS_REQ) {
                        LyricsReq l = LyricsReq.fromJson(f.payloadString());
                        a = Frame.ofJson(TYPE_LYRICS_RESP, f.reqId, new LyricsResp(l.cacheKey(), l.title, l.artist, "", "가사", "test", true).toJson());
                    } else continue;
                    later.schedule(new Runnable() { public void run() {
                        synchronized (out) { try { writeFrame(out, a); } catch (IOException gone) { } }
                    } }, rnd.nextInt(120), TimeUnit.MILLISECONDS);
                }
            } catch (IOException gone) { }
        } });
    }

    static void until(String what, Callable<Boolean> ok) throws Exception {
        long end = System.nanoTime() + 6000000000L;
        while (!ok.call()) { if (System.nanoTime() > end) throw new IllegalStateException("시간 초과: " + what + " " + lastError); Thread.sleep(5); }
    }

    static int threads() { return Thread.getAllStackTraces().size(); }

    public static void main(String[] args) throws Exception {
        final int rounds = args.length > 0 ? Integer.parseInt(args[0]) : 40;
        old = args.length > 1 && args[1].equals("old");
        Looper.prepareMainLooper();
        CarBridgeService.wifiRetryMs = 150L;
        final CarBridgeService service = new CarBridgeService(new CarBridgeService.WifiListenerFactory() {
            public WifiTcpServer open(ScheduledExecutorService timer) throws IOException { return new WifiTcpServer(HOST, 0, timer); }
        });
        Object thread = Class.forName("android.app.ActivityThread").getMethod("systemMain").invoke(null);
        java.lang.reflect.Method attach = android.content.ContextWrapper.class.getDeclaredMethod("attachBaseContext", android.content.Context.class);
        attach.setAccessible(true);
        attach.invoke(service, thread.getClass().getMethod("getSystemContext").invoke(thread));
        final CarBridgeContract.Actions car = (CarBridgeContract.Actions) service.onBind(null);
        car.setListener((CarBridgeContract.Listener) java.lang.reflect.Proxy.newProxyInstance(FlipTest.class.getClassLoader(),
            new Class<?>[] { CarBridgeContract.Listener.class }, new java.lang.reflect.InvocationHandler() {
                public Object invoke(Object p, java.lang.reflect.Method m, Object[] a) {
                    if (m.getName().equals("onBrowseResult")) {
                        BrowseResp r = (BrowseResp) a[0];
                        if (r.ok) count(pages, r.parentId); else { failed.incrementAndGet(); lastError = r.parentId + ":" + r.error; }
                    } else if (m.getName().equals("onLyricsLoaded")) count(words, ((LyricsResp) a[0]).title);
                    return m.getName().equals("equals") ? (Object) (p == a[0]) : m.getName().equals("hashCode") ? (Object) 1 : null;
                }
            }));
        pool.execute(new Runnable() { public void run() {
            int code = 1;
            try { drive(service, car, rounds); code = 0; }
            catch (Throwable e) { System.out.println("FLIP_FAIL " + e); e.printStackTrace(System.out); }
            System.out.flush(); Runtime.getRuntime().halt(code);
        } });
        Looper.loop();
    }

    static Socket dial(final CarBridgeService service, ServerSocket radio) throws Exception {
        Socket phone = new Socket(HOST, radio.getLocalPort());
        final Socket car = radio.accept();
        pool.execute(new Runnable() { public void run() {
            try { service.serveBluetooth(car, car.getInputStream(), car.getOutputStream(), "AA"); car.close(); } catch (IOException gone) { }
        } });
        writeFrame(phone.getOutputStream(), Frame.ofJson(TYPE_HELLO, 0, new Hello("phone", "시험", VERSION,
            old ? CAP_BROWSE : CAP_BROWSE | CAP_PLAY_ONCE, "1").toJson()));
        phone(phone);
        return phone;
    }

    static Socket wifi(final CarBridgeContract.Actions car) throws Exception {
        for (int i = 0; i < 20; i++) {
            WifiOffer o = offers.poll(4, TimeUnit.SECONDS);
            if (o == null) throw new IllegalStateException("와이파이 제안이 안 옴");
            try {
                Socket w = new Socket(o.host, o.port);
                writeFrame(w.getOutputStream(), Frame.ofJson(TYPE_WIFI_AUTH, 0, new WifiAuth(o.tokenHex, "phone").toJson()));
                Frame ok = readFrame(w.getInputStream());
                if (ok != null && ok.type == TYPE_WIFI_AUTH_OK) { phone(w); return w; }
                w.close();
            } catch (IOException old) { }   // 지난 제안
        }
        throw new IllegalStateException("와이파이로 못 붙음");
    }

    static void drive(CarBridgeService service, final CarBridgeContract.Actions car, int rounds) throws Exception {
        ServerSocket radio = new ServerSocket(0, 5, InetAddress.getByName(HOST));
        Socket bt = dial(service, radio);
        until("첫 연결", new Callable<Boolean>() { public Boolean call() { return car.isConnected(); } });
        int asked = 0, base = 0, toWifi = 0, toBt = 0, spare = 0;
        for (int n = 0; n < rounds; n++) {
            // 와이파이로 갈아타는 동안과 직후에 청한다
            asked += ask(car, n, "a");
            Socket w = wifi(car); asked += ask(car, n, "b");
            until("와이파이로 바뀜 " + n, new Callable<Boolean>() { public Boolean call() { return "WIFI".equalsIgnoreCase(car.getTransport()); } }); toWifi++;
            if (n % 3 == 1) {   // 와이파이를 쓰는 중에 블루투스가 끊겼다 예비로 돌아옴
                bt.close(); Thread.sleep(rnd.nextInt(80) + 60); bt = dial(service, radio); Thread.sleep(80); spare++;
                if (!"WIFI".equalsIgnoreCase(car.getTransport())) throw new IllegalStateException("예비 길이 와이파이를 밀어냄 " + n);
            }
            asked += ask(car, n, "c");
            Thread.sleep(rnd.nextInt(60));
            w.close(); asked += ask(car, n, "d");
            until("블루투스로 돌아옴 " + n, new Callable<Boolean>() { public Boolean call() { return car.isConnected() && !"WIFI".equalsIgnoreCase(car.getTransport()); } }); toBt++;
            if (n == 9) base = threads();
        }
        final int want = asked;
        until("목록 " + want, new Callable<Boolean>() { public Boolean call() { return pages.size() + failed.get() >= want; } });
        Thread.sleep(500);
        int twice = 0, playTwice = 0;
        for (AtomicInteger v : pages.values()) if (v.get() != 1) twice++;
        for (AtomicInteger v : played.values()) if (v.get() != 1) playTwice++;
        System.out.println("전환 " + (toWifi + toBt) + "번(와이파이로 " + toWifi + ", 블루투스로 " + toBt + ", 예비로 복귀 " + spare + ")");
        System.out.println("목록 " + pages.size() + "/" + want + " 도착, 두 번 온 것 " + twice + ", 실패 안내 " + failed.get() + " " + lastError);
        System.out.println("가사 " + words.size() + "/" + want + ", 재생 명령 " + played.size() + "/" + want + "개 도착, 두 번 틀어진 것 " + playTwice + ", 다시 와서 무시한 것 " + again);
        System.out.println("스레드 10번째 " + base + " → 끝 " + threads());
        boolean ok = pages.size() == want && twice == 0 && failed.get() == 0 && playTwice == 0 && words.size() == want && threads() <= base + 6;
        System.out.println(ok ? "FLIP_OK" : "FLIP_FAIL");
    }

    static int ask(CarBridgeContract.Actions car, int n, String k) {
        String id = n + k;
        car.requestBrowse(PKG, id, 0, 40); car.requestLyrics("곡" + id, "가수", 200000L); car.playItem(PKG, id, -1);
        return 1;
    }
}
