package io.github.k8home;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.graphics.Canvas;
import android.net.LocalSocket;
import android.net.LocalSocketAddress;
import android.os.IBinder;
import android.os.SystemClock;
import android.widget.RemoteViews;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.lang.reflect.Method;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * 1.0.50: K8 마이 드라이브 자동(k8ecs.damping 모듈) 네이티브 Canvas + 4분할 직송 RemoteViews 위젯.
 * - WebView·JPEG·디스크 I/O 없이 바뀐 가로 띠만 직송해 ~10ms 내 화면 반영.
 * - 엑셀 %는 위젯이 tm_hscan_service.getAccelPdlVal()을 30ms 주기로 직접 읽어(읽기 전용, 미지원 시 모듈 값 폴백)
 *   페달 급이탈 시 0%까지 즉시 떨어진다.
 */
public final class MyDriveWidget extends NativeSplitWidget {
    static final String TAP = "io.github.k8home.MYDRIVE_TAP";
    private static final String TAG = "K8MyDrive";
    static final String[] KEYS = {"enabled", "suspOn", "steerOn", "engOn"};
    static final long SAVE_DELAY_MS = 1000;
    private static final long POLL_MS = 35, RETRY_MS = 1500, SAVED_SHOW_MS = 2500, FAILED_SHOW_MS = 5000,
            NOTE_SHOW_MS = 2500, DIRECT_PEDAL_MS = 30, DIRECT_PEDAL_TTL_MS = 1000;
    private static final String[] HITS = {"md_hit_enabled", "md_hit_susp", "md_hit_steer", "md_hit_eng"};

    private static MyDriveWidget current;

    private Link link;
    private Thread pedalThread;
    private volatile boolean pedalRunning;
    private volatile int directPedal = -1;
    private volatile long directPedalAt;

    private Map<String, String> cfg, st;
    private boolean conn;
    private final Map<String, Boolean> edits = new LinkedHashMap<String, Boolean>();
    private String save = "", note = "";
    private String lastPushed;
    private long saveAt, noteAt;
    private final int[] hitIds = new int[HITS.length];

    private final MyDriveRenderer renderer = new MyDriveRenderer();
    private volatile JSONObject latest;

    @Override String page() { return "mydrive"; }
    @Override String layoutName() { return "k8_split_mydrive_tiled"; }
    @Override String hmgLayoutName() { return "k8_split_mydrive_tiled_540"; }
    @Override String narrowLayoutName() { return "k8_split_mydrive_tiled_narrow"; }

    @Override void onOpen() {
        for (int i = 0; i < HITS.length; i++)
            hitIds[i] = getResources().getIdentifier(HITS[i], "id", getPackageName());
        current = this;
        reset();
        if (isDemo()) begin(new EmuModule());
    }

    @Override void startData() {
        begin(new ModuleSocket());
        startDirectPedal();
    }

    @Override void stopData() {
        stopDirectPedal();
        end();
    }

    @Override void onClose() {
        stopDirectPedal();
        end();
        if (current == this) current = null;
    }

    private void reset() {
        cfg = null;
        st = null;
        conn = false;
        edits.clear();
        save = "";
        note = "";
        lastPushed = null;
        directPedal = -1;
        directPedalAt = 0;
    }

    private void begin(Transport t) {
        end();
        reset();
        link = new Link(t);
        Thread th = new Thread(link, "k8-mydrive");
        th.setDaemon(true);
        th.start();
    }

    private void end() {
        ui.removeCallbacks(saveNow);
        ui.removeCallbacks(refresh);
        ui.removeCallbacks(pedalKick);
        if (link != null) link.stop();
        link = null;
    }

    // ---------- 1.0.50: 30ms 직접 엑셀 페달 읽기 (읽기 전용 tm_hscan_service.getAccelPdlVal) ----------

    private final Runnable pedalKick = new Runnable() {
        @Override public void run() { push(); }
    };

    private void startDirectPedal() {
        stopDirectPedal();
        pedalRunning = true;
        Thread t = new Thread(new Runnable() {
            @Override public void run() { readDirectPedalLoop(); }
        }, "K8DirectPedal");
        t.setDaemon(true);
        pedalThread = t;
        t.start();
    }

    private void stopDirectPedal() {
        pedalRunning = false;
        Thread t = pedalThread;
        pedalThread = null;
        if (t != null) t.interrupt();
        directPedal = -1;
        directPedalAt = 0;
    }

    private void readDirectPedalLoop() {
        IBinder binder = null;
        Object svc = null;
        Method getter = null;
        int lastVal = -2;
        long nextBindAt = 0;
        while (pedalRunning) {
            long now = SystemClock.uptimeMillis();
            if ((binder == null || !binder.isBinderAlive() || svc == null || getter == null) && now >= nextBindAt) {
                nextBindAt = now + 5000L;
                svc = null;
                getter = null;
                try {
                    binder = (IBinder) Class.forName("android.os.ServiceManager")
                            .getMethod("getService", String.class).invoke(null, "tm_hscan_service");
                    if (binder != null) {
                        String cls = "com.hkmc.telematics.hscan.tm_interface.ITM_HSCANService";
                        Class<?> api = Class.forName(cls);
                        svc = Class.forName(cls + "$Stub").getMethod("asInterface", IBinder.class).invoke(null, binder);
                        getter = api.getMethod("getAccelPdlVal");
                    }
                } catch (Exception ignored) {
                    binder = null;
                    svc = null;
                    getter = null;
                }
            }
            if (svc != null && getter != null) {
                try {
                    float v = ((Number) getter.invoke(svc)).floatValue();
                    if (!Float.isNaN(v) && !Float.isInfinite(v) && v >= 0f && v <= 100.01f) {
                        int pct = Math.min(100, Math.round(v));
                        directPedal = pct;
                        directPedalAt = now;
                        if (pct != lastVal) {
                            lastVal = pct;
                            ui.removeCallbacks(pedalKick);
                            ui.post(pedalKick);
                        }
                    }
                } catch (Exception e) {
                    binder = null;
                    svc = null;
                    getter = null;
                }
            }
            if (!pedalRunning) break;
            try { Thread.sleep(svc != null ? DIRECT_PEDAL_MS : 1000L); }
            catch (InterruptedException ignored) { break; }
        }
    }

    @Override void configure(RemoteViews views) {
        for (int i = 0; i < HITS.length; i++) {
            if (hitIds[i] == 0) continue;
            Intent tap = new Intent(this, Tap.class).setAction(TAP).putExtra("key", KEYS[i]);
            views.setOnClickPendingIntent(hitIds[i],
                    PendingIntent.getBroadcast(this, 40 + i, tap, PendingIntent.FLAG_UPDATE_CURRENT));
        }
    }

    // ---------- 토글 · 1초 뒤 저장 (UI 스레드) ----------

    private boolean value(String key) {
        Boolean e = edits.get(key);
        return e != null ? e : cfg != null && "1".equals(cfg.get(key));
    }

    private void prune() {
        if (cfg == null) { edits.clear(); return; }
        java.util.Iterator<Map.Entry<String, Boolean>> it = edits.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<String, Boolean> e = it.next();
            if (e.getValue() == "1".equals(cfg.get(e.getKey()))) it.remove();
        }
    }

    void tap(String key) {
        if (link == null || key == null) return;
        boolean known = false;
        for (String k : KEYS) known |= k.equals(key);
        if (!known) return;
        android.util.Log.i(TAG, "mydrive tap " + key + (cfg == null ? " (no config)" : ""));
        if (cfg == null) {
            showNote("noconn");
        } else {
            boolean next = !value(key);
            edits.put(key, next);
            if (next && "suspOn".equals(key) && value("steerOn")) { edits.put("steerOn", false); showNote("excl"); }
            if (next && "steerOn".equals(key) && value("suspOn")) { edits.put("suspOn", false); showNote("excl"); }
            prune();
            ui.removeCallbacks(saveNow);
            if (edits.isEmpty()) {
                save = "";
            } else {
                save = "pending";
                saveAt = SystemClock.uptimeMillis();
                ui.postDelayed(saveNow, SAVE_DELAY_MS);
            }
        }
        push();
    }

    private void showNote(String n) {
        note = n;
        noteAt = SystemClock.uptimeMillis();
        ui.removeCallbacks(refresh);
        ui.postDelayed(refresh, NOTE_SHOW_MS + 50);
    }

    private final Runnable saveNow = new Runnable() {
        @Override public void run() {
            if (link == null) return;
            prune();
            if (edits.isEmpty()) { save = ""; push(); return; }
            StringBuilder line = new StringBuilder("SET");
            for (Map.Entry<String, Boolean> e : edits.entrySet())
                line.append(' ').append(e.getKey()).append('=').append(e.getValue() ? 1 : 0);
            save = "saving";
            saveAt = SystemClock.uptimeMillis();
            push();
            link.save(line.toString());
        }
    };

    private final Runnable refresh = new Runnable() {
        @Override public void run() { push(); }
    };

    private void saved(String line, String reply) {
        long now = SystemClock.uptimeMillis();
        if (reply != null && reply.startsWith("OK ")) {
            cfg = pairs(reply.substring(3));
            Map<String, String> sent = pairs(line.substring(4));
            for (Map.Entry<String, String> e : sent.entrySet()) {
                Boolean mine = edits.get(e.getKey());
                if (mine != null && mine == "1".equals(e.getValue())) edits.remove(e.getKey());
            }
            prune();
            save = edits.isEmpty() ? "saved" : "pending";
            android.util.Log.i(TAG, "mydrive saved " + line.substring(4) + " -> " + (edits.isEmpty() ? "ok" : "more " + edits));
        } else {
            edits.clear();
            ui.removeCallbacks(saveNow);
            save = "failed";
            android.util.Log.i(TAG, "mydrive save failed " + line.substring(4) + " -> " + reply);
        }
        saveAt = now;
        ui.removeCallbacks(refresh);
        if (!"pending".equals(save)) ui.postDelayed(refresh, ("failed".equals(save) ? FAILED_SHOW_MS : SAVED_SHOW_MS) + 50);
        push();
    }

    private void status(boolean ok, Map<String, String> status, Map<String, String> config) {
        conn = ok;
        if (ok) st = status;
        if (config != null) {
            cfg = config;
            prune();
            if (edits.isEmpty() && "pending".equals(save)) { ui.removeCallbacks(saveNow); save = ""; }
        }
        push();
    }

    // ---------- 화면에 보낼 값 ----------

    static String latDir(String yaw) {
        if (yaw == null) return "";
        double v;
        try { v = Double.parseDouble(yaw); } catch (NumberFormatException e) { return "C"; }
        if (Double.isNaN(v) || Math.abs(v) < 1.5) return "C";
        return v > 0 ? "R" : "L";
    }

    private void push() {
        try {
            JSONObject o = new JSONObject();
            long now = SystemClock.uptimeMillis();
            o.put("conn", conn);
            o.put("loaded", cfg != null);
            Map<String, String> s = st != null ? st : new HashMap<String, String>();
            o.put("ver", str(s.get("ver")));
            o.put("kmh", num(s.get("kmh"), -1));
            o.put("lat", Math.abs(num(s.get("lat"), 0)));
            o.put("peak", Math.abs(num(s.get("peak"), 0)));
            o.put("dir", latDir(s.get("yaw")));
            int dp = directPedal;
            boolean useDirect = !isDemo() && dp >= 0 && (now - directPedalAt) <= DIRECT_PEDAL_TTL_MS;
            if (useDirect) {
                o.put("pedal", dp);
            } else {
                String pedal = s.get("pedal");
                o.put("pedal", pedal == null || "?".equals(pedal) ? -1 : num(pedal, -1));
            }
            o.put("mode", str(s.get("mode")));
            o.put("custom", "1".equals(s.get("custom")));
            o.put("step", str(s.get("step")));
            o.put("steer", str(s.get("steer")));
            o.put("eng", str(s.get("eng")));
            o.put("corner", "1".equals(s.get("corner")));
            String halted = str(s.get("haltedItems")).replace("-", "");
            o.put("halted", halted);
            JSONObject on = new JSONObject(), pend = new JSONObject();
            for (String k : KEYS) {
                on.put(k, value(k));
                pend.put(k, edits.containsKey(k));
            }
            o.put("on", on);
            o.put("pend", pend);
            int speed = 0, lat = 0, ped = 0;
            if (cfg != null) {
                if (value("suspOn")) { speed = num(cfg.get("speedUp"), 0); lat = num(cfg.get("cornerOn"), 0); }
                else if (value("steerOn")) { speed = num(cfg.get("steerSpeedUp"), 0); lat = num(cfg.get("steerCornerOn"), 0); }
                if (value("engOn")) ped = num(cfg.get("engPedal"), 0);
            }
            JSONObject thr = new JSONObject();
            thr.put("speed", speed);
            thr.put("lat", lat);
            thr.put("pedal", ped);
            o.put("thr", thr);
            String sv = save;
            if (("saved".equals(sv) && now - saveAt > SAVED_SHOW_MS) || ("failed".equals(sv) && now - saveAt > FAILED_SHOW_MS)) sv = save = "";
            o.put("save", sv);
            if (note.length() > 0 && now - noteAt > NOTE_SHOW_MS) note = "";
            o.put("note", note);
            String json = o.toString();
            if (json.equals(lastPushed)) return;
            lastPushed = json;
            latest = o;
            invalidateFrame();
        } catch (JSONException ignored) {
        }
    }

    @Override void render(Canvas canvas, boolean dark, float extra) {
        renderer.draw(canvas, latest, dark, language(), extra);
    }

    private static String str(String v) { return v == null ? "" : v; }

    private static int num(String v, int fallback) {
        if (v == null) return fallback;
        try { return Integer.parseInt(v.trim()); } catch (NumberFormatException e) { return fallback; }
    }

    static Map<String, String> pairs(String text) {
        Map<String, String> m = new LinkedHashMap<String, String>();
        for (String tok : text.trim().split("\\s+")) {
            int eq = tok.indexOf('=');
            if (eq > 0) m.put(tok.substring(0, eq), tok.substring(eq + 1));
        }
        return m;
    }

    static String cfgId(String encoded) { return Integer.toHexString(encoded.hashCode()); }

    // ---------- 모듈 연결 (작업 스레드) ----------

    interface Transport {
        String call(String line) throws IOException;
        void close();
    }

    static final class ModuleSocket implements Transport {
        private Closeable socket;
        private BufferedReader in;
        private OutputStream out;

        private void open() throws IOException {
            LocalSocket l = new LocalSocket();
            try {
                l.connect(new LocalSocketAddress("k8ecs.damping"));
                l.setSoTimeout(3000);
                socket = l;
                in = new BufferedReader(new InputStreamReader(l.getInputStream(), "UTF-8"));
                out = l.getOutputStream();
                return;
            } catch (IOException e) {
                try { l.close(); } catch (IOException ignored) { }
            }
            Socket s = new Socket();
            try {
                s.connect(new InetSocketAddress("127.0.0.1", 47231), 1000);
                s.setSoTimeout(3000);
            } catch (IOException e) {
                try { s.close(); } catch (IOException ignored) { }
                throw e;
            }
            socket = s;
            in = new BufferedReader(new InputStreamReader(s.getInputStream(), "UTF-8"));
            out = s.getOutputStream();
        }

        @Override public String call(String line) throws IOException {
            if (socket == null) open();
            out.write((line + "\n").getBytes("UTF-8"));
            out.flush();
            String reply = in.readLine();
            if (reply == null) throw new IOException("closed");
            return reply;
        }

        @Override public void close() {
            if (socket != null) try { socket.close(); } catch (IOException ignored) { }
            socket = null;
            in = null;
            out = null;
        }
    }

    private final class Link implements Runnable {
        private final Transport t;
        private volatile boolean running = true;
        private String pendingSet;
        private String knownCfg;
        private boolean wasOk = true;

        Link(Transport t) { this.t = t; }

        synchronized void save(String line) {
            pendingSet = line;
            notifyAll();
        }

        void stop() {
            running = false;
            synchronized (this) { notifyAll(); }
        }

        @Override public void run() {
            try {
                while (running) {
                    String set;
                    synchronized (this) { set = pendingSet; pendingSet = null; }
                    boolean ok = true;
                    if (set != null) {
                        String reply;
                        try { reply = t.call(set); } catch (IOException e) { reply = null; t.close(); ok = false; }
                        if (reply != null && reply.startsWith("OK ")) knownCfg = cfgId(reply.substring(3));
                        final String line = set, r = reply;
                        post(new Runnable() { @Override public void run() { saved(line, r); } });
                    } else {
                        Map<String, String> status = null, config = null;
                        try {
                            String s = t.call("STATUS");
                            if (!s.startsWith("ST ")) throw new IOException(s);
                            status = pairs(s.substring(3));
                            String id = status.get("cfg");
                            if (knownCfg == null || !knownCfg.equals(id)) {
                                String c = t.call("GET");
                                if (!c.startsWith("CFG ")) throw new IOException(c);
                                config = pairs(c.substring(4));
                                knownCfg = cfgId(c.substring(4));
                            }
                        } catch (IOException e) {
                            t.close();
                            ok = false;
                            knownCfg = null;
                        }
                        if (ok != wasOk) android.util.Log.i(TAG, "mydrive module " + (ok ? "connected" : "not reachable"));
                        wasOk = ok;
                        final boolean fOk = ok;
                        final Map<String, String> fs = status, fc = config;
                        post(new Runnable() { @Override public void run() { status(fOk, fs, fc); } });
                    }
                    synchronized (this) {
                        if (running && pendingSet == null) {
                            try { wait(ok ? POLL_MS : RETRY_MS); } catch (InterruptedException e) { return; }
                        }
                    }
                }
            } finally {
                t.close();
            }
        }

        private void post(final Runnable r) {
            ui.post(new Runnable() {
                @Override public void run() { if (link == Link.this && running) r.run(); }
            });
        }
    }

    public static final class Tap extends BroadcastReceiver {
        @Override public void onReceive(Context context, Intent intent) {
            MyDriveWidget w = current;
            if (w != null) w.tap(intent.getStringExtra("key"));
        }
    }

    /** 에뮬레이터 위젯 데모 전용 가짜 모듈(갑작스러운 페달 0% 이탈 포함). */
    static final class EmuModule implements Transport {
        private final Map<String, String> cfg = new LinkedHashMap<String, String>();
        private final long t0 = SystemClock.uptimeMillis();
        private int peak;

        EmuModule() {
            for (String kv : ("enabled=1 suspOn=1 speedUp=100 hyst=10 cornerOn=350 cornerOff=250 dwell=3000 maxPerMin=6"
                    + " gyroScale=0 steerOn=0 steerSpeedUp=120 steerHyst=10 steerCornerOn=400 steerCornerOff=300 steerDwell=3000"
                    + " engOn=1 engPedal=30 engHold=5000 engNormal=0 engLinkSusp=0 engLinkSteer=0 suspLinkEng=0 suspLinkSteer=0"
                    + " clusterOn=0 clusterTheme=2 ambOn=0 sportReleaseSec=0").split(" ")) {
                int eq = kv.indexOf('=');
                cfg.put(kv.substring(0, eq), kv.substring(eq + 1));
            }
        }

        private String encode() {
            StringBuilder b = new StringBuilder();
            for (Map.Entry<String, String> e : cfg.entrySet()) {
                if (b.length() > 0) b.append(' ');
                b.append(e.getKey()).append('=').append(e.getValue());
            }
            return b.toString();
        }

        @Override public synchronized String call(String line) {
            if ("GET".equals(line)) return "CFG " + encode();
            if (line.startsWith("SET ")) {
                Map<String, String> next = new LinkedHashMap<String, String>(cfg);
                for (Map.Entry<String, String> e : pairs(line.substring(4)).entrySet()) {
                    if (!next.containsKey(e.getKey())) return "ERR unknown key: " + e.getKey();
                    next.put(e.getKey(), e.getValue());
                }
                if ("1".equals(next.get("suspOn"))) next.put("steerOn", "0");
                cfg.clear();
                cfg.putAll(next);
                android.util.Log.i("K8MyDriveEmu", "SET " + line.substring(4) + " at=" + SystemClock.uptimeMillis());
                return "OK " + encode();
            }
            if ("STATUS".equals(line)) {
                double s = (SystemClock.uptimeMillis() - t0) / 1000.0;
                int kmh = (int) Math.round(86 + 24 * Math.sin(s / 6));
                int lat = (int) Math.round(260 * Math.sin(s / 2.3));
                peak = Math.max(peak, Math.abs(lat));
                // 3초 주기: 앞 1.5초 48%, 뒤 1.5초 갑자기 0% (급이탈 테스트용)
                int pedal = ((int) (s * 10) % 30) < 15 ? 48 : 0;
                boolean on = "1".equals(cfg.get("enabled"));
                boolean firm = on && "1".equals(cfg.get("suspOn")) && kmh >= num(cfg.get("speedUp"), 0);
                boolean sport = on && "1".equals(cfg.get("engOn")) && pedal >= num(cfg.get("engPedal"), 0);
                boolean steerSport = on && "1".equals(cfg.get("steerOn")) && kmh >= num(cfg.get("steerSpeedUp"), 0);
                return String.format(Locale.US, "ST enabled=%s kmh=%d lat=%d peak=%d yaw=%.1f pedal=%d mode=6 custom=1 slot=0"
                                + " step=%s corner=0 steer=%s eng=%s suspOn=%s steerOn=%s engOn=%s sent=0 last=- halted=0"
                                + " haltedItems=- cfg=%s ver=emu",
                        cfg.get("enabled"), kmh, lat, peak, lat / 25.0, pedal, firm ? "firm" : "soft",
                        steerSport ? "sport" : "normal", sport ? "sport" : "eco",
                        cfg.get("suspOn"), cfg.get("steerOn"), cfg.get("engOn"), cfgId(encode()));
            }
            return "ERR unknown command";
        }

        @Override public void close() { }
    }
}
