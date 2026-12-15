package io.github.k8home;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.net.LocalSocket;
import android.net.LocalSocketAddress;
import android.os.SystemClock;
import android.widget.RemoteViews;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * 1.0.40: K8 마이 드라이브 자동(k8ecs.damping 모듈)을 HMG 분할 위젯으로 보인다.
 * 마이 드라이브 앱 메인 화면과 같은 속도·횡G(최고)·엑셀 게이지와 항목 상태, 자동 전환 켬·끔 토글.
 *
 * 모듈과는 헤드유닛 설정 앱(io.github.k8ecs.hu)과 같은 한 줄 명령(GET·STATUS·SET)을
 * 로컬 소켓 "k8ecs.damping"(0.3.6 이전 모듈은 127.0.0.1:47231)으로 주고받는다.
 * 토글은 바로 화면에 반영하고, 마지막 터치 1초 뒤 바뀐 켬·끔만 SET 한 줄로 저장한다(모듈이 검사·적용).
 */
public final class MyDriveWidget extends SplitWidget {
    static final String TAP = "io.github.k8home.MYDRIVE_TAP";
    private static final String TAG = "K8MyDrive";
    /** 위젯에서 바꾸는 켬·끔. 모든 모듈 버전이 아는 키만 쓴다. */
    static final String[] KEYS = {"enabled", "suspOn", "steerOn", "engOn"};
    static final long SAVE_DELAY_MS = 1000;
    private static final long POLL_MS = 250, RETRY_MS = 1500, SAVED_SHOW_MS = 2500, FAILED_SHOW_MS = 5000,
            NOTE_SHOW_MS = 2500;
    /** 터치 영역 id(res/layout/k8_split_mydrive.xml). KEYS 와 같은 순서. */
    private static final String[] HITS = {"md_hit_enabled", "md_hit_susp", "md_hit_steer", "md_hit_eng"};

    /** 지금 열린 위젯(UI 스레드에서만 읽고 쓴다). 터치 방송이 이 인스턴스로 간다. */
    private static MyDriveWidget current;

    private Link link;
    private Map<String, String> cfg, st;
    private boolean conn;
    private final Map<String, Boolean> edits = new LinkedHashMap<String, Boolean>();
    private String save = "", note = "";
    private long saveAt, noteAt;
    private final int[] hitIds = new int[HITS.length];

    @Override String page() { return "mydrive"; }
    @Override String layoutName() { return "k8_split_mydrive"; }
    // 게이지가 0.25초마다 바뀐다. 그림이 같으면 보내지 않으므로 서 있을 때는 거의 보내지 않는다.
    @Override long pollIntervalMs() { return 300; }

    @Override void onOpen() {
        for (int i = 0; i < HITS.length; i++)
            hitIds[i] = getResources().getIdentifier(HITS[i], "id", getPackageName());
        current = this;
        reset();
        // 에뮬레이터 데모(위젯 시험 앱)는 startData 를 부르지 않는다. 가짜 모듈로 터치·1초 저장을 시험한다.
        if (isDemo()) begin(new EmuModule());
    }

    @Override void startData() { begin(new ModuleSocket()); }
    @Override void stopData() { end(); }
    @Override void onClose() {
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
        if (link != null) link.stop();
        link = null;
    }

    @Override void configure(RemoteViews views, int imageId) {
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

    /** 차에 저장된 값과 같아진 편집은 지운다(두 번 눌러 되돌리면 저장할 것이 없다). */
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
            // 서스펜션 자동과 핸들 자동은 둘 중 하나만 켜진다(모듈 Settings 규칙, 앱과 같음).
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
        requestDraw(0);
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
            if (edits.isEmpty()) { save = ""; push(); requestDraw(0); return; }
            StringBuilder line = new StringBuilder("SET");
            for (Map.Entry<String, Boolean> e : edits.entrySet())
                line.append(' ').append(e.getKey()).append('=').append(e.getValue() ? 1 : 0);
            save = "saving";
            saveAt = SystemClock.uptimeMillis();
            push();
            requestDraw(0);
            link.save(line.toString());
        }
    };

    private final Runnable refresh = new Runnable() {
        @Override public void run() { push(); requestDraw(0); }
    };

    private void saved(String line, String reply) {
        long now = SystemClock.uptimeMillis();
        if (reply != null && reply.startsWith("OK ")) {
            cfg = pairs(reply.substring(3));
            // 보낸 값과 같은 편집만 지운다. 저장 중에 다시 누른 값은 남아 다음 1초 저장으로 간다.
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
        requestDraw(0);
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
            // 1.0.42: 모듈 0.4.14 의 yaw(deg/s, +면 오른쪽으로 도는 중 — 내비 GPS 방위로 부호를 배운 자이로).
            // 키가 없으면(옛 모듈) "" → 위젯은 0부터 막대. '?'(정차·학습 전)이거나 거의 직진이면 "C"(가운데).
            o.put("dir", latDir(s.get("yaw")));
            String pedal = s.get("pedal");
            o.put("pedal", pedal == null || "?".equals(pedal) ? -1 : num(pedal, -1));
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
            // 게이지 기준: 서스펜션 자동이면 서스펜션 값, 핸들 자동이면 핸들 값(앱 메인 화면은 서스펜션 값만 씀).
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
            js("mydrive(" + quote(o.toString()) + ")");
        } catch (JSONException ignored) {
        }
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

    /** 모듈 STATUS 의 cfg 와 같은 지문(CarMain.cfgId). */
    static String cfgId(String encoded) { return Integer.toHexString(encoded.hashCode()); }

    // ---------- 모듈 연결 (작업 스레드) ----------

    interface Transport {
        String call(String line) throws IOException;
        void close();
    }

    /** 헤드유닛 설정 앱 HuActivity.TcpTransport 와 같은 순서: 로컬 소켓, 안 되면 옛 모듈용 TCP. */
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
        private String pendingSet;   // guarded by this
        private String knownCfg;     // worker thread only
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

    /** 터치 영역(PendingIntent)이 보내는 방송. 우리 앱 안에서만 받는다. */
    public static final class Tap extends BroadcastReceiver {
        @Override public void onReceive(Context context, Intent intent) {
            MyDriveWidget w = current;
            if (w != null) w.tap(intent.getStringExtra("key"));
        }
    }

    /** 에뮬레이터 위젯 데모 전용 가짜 모듈. 차에서는 쓰지 않는다(onOpen 의 isDemo). */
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
                int pedal = (int) Math.round(Math.max(0, 34 + 22 * Math.sin(s / 3.1)));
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
