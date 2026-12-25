package io.github.k8home;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 1.0.174: HMG 없는 기본 분할 화면(split_panel.html)용 마이 드라이브(k8ecs.damping) 클라이언트.
 * MyDriveWidget 과 동일한 소켓·토글·1초 지연 저장 프로토콜을 재사용하며, 분할 화면이 열려 있는 동안만 동작한다.
 */
final class MyDriveSplitClient {
    interface Listener {
        void onMyDriveJson(String json);
    }

    private static final long POLL_MS = 250L;
    private static final long RETRY_MS = 3000L;
    private static final long SAVED_SHOW_MS = 2500L;
    private static final long FAILED_SHOW_MS = 5000L;
    private static final long NOTE_SHOW_MS = 2500L;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Listener listener;
    private final boolean demo;

    private Link link;
    private Map<String, String> cfg, st;
    private boolean conn;
    private final Map<String, Boolean> edits = new LinkedHashMap<String, Boolean>();
    private String save = "", note = "";
    private String lastPushed = "";
    private long saveAt, noteAt;

    MyDriveSplitClient(boolean demo, Listener listener) {
        this.demo = demo;
        this.listener = listener;
    }

    void start() {
        if (link != null) {
            if (!lastPushed.isEmpty()) listener.onMyDriveJson(lastPushed);
            return;
        }
        reset();
        MyDriveWidget.Transport t = demo ? new MyDriveWidget.EmuModule() : new MyDriveWidget.ModuleSocket();
        link = new Link(t);
        Thread th = new Thread(link, "k8-split-mydrive");
        th.setDaemon(true);
        th.start();
        push();
    }

    void stop() {
        ui.removeCallbacks(saveNow);
        ui.removeCallbacks(refresh);
        if (link != null) link.stop();
        link = null;
        lastPushed = "";
    }

    private void reset() {
        cfg = null;
        st = null;
        conn = false;
        edits.clear();
        save = "";
        note = "";
        lastPushed = "";
    }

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
        for (String k : MyDriveWidget.KEYS) known |= k.equals(key);
        if (!known) return;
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
                ui.postDelayed(saveNow, MyDriveWidget.SAVE_DELAY_MS);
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
            for (Map.Entry<String, Boolean> e : edits.entrySet()) {
                line.append(' ').append(e.getKey()).append('=').append(e.getValue() ? 1 : 0);
            }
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
            cfg = MyDriveWidget.pairs(reply.substring(3));
            Map<String, String> sent = MyDriveWidget.pairs(line.substring(4));
            for (Map.Entry<String, String> e : sent.entrySet()) {
                Boolean mine = edits.get(e.getKey());
                if (mine != null && mine == "1".equals(e.getValue())) edits.remove(e.getKey());
            }
            prune();
            save = edits.isEmpty() ? "saved" : "pending";
        } else {
            edits.clear();
            ui.removeCallbacks(saveNow);
            save = "failed";
        }
        saveAt = now;
        ui.removeCallbacks(refresh);
        if (!"pending".equals(save)) {
            ui.postDelayed(refresh, ("failed".equals(save) ? FAILED_SHOW_MS : SAVED_SHOW_MS) + 50);
        }
        push();
    }

    private void status(boolean ok, Map<String, String> status, Map<String, String> config) {
        conn = ok;
        if (ok) st = status;
        if (config != null) {
            cfg = config;
            prune();
            if (edits.isEmpty() && "pending".equals(save)) {
                ui.removeCallbacks(saveNow);
                save = "";
            }
        }
        push();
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
            o.put("dir", MyDriveWidget.latDir(s.get("yaw")));
            String pedal = s.get("pedal");
            o.put("pedal", pedal == null || "?".equals(pedal) ? -1 : num(pedal, -1));
            o.put("mode", str(s.get("mode")));
            o.put("custom", "1".equals(s.get("custom")));
            o.put("step", str(s.get("step")));
            o.put("steer", str(s.get("steer")));
            o.put("eng", str(s.get("eng")));
            o.put("corner", "1".equals(s.get("corner")));
            o.put("halted", str(s.get("haltedItems")).replace("-", ""));
            JSONObject on = new JSONObject(), pend = new JSONObject();
            for (String k : MyDriveWidget.KEYS) {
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
            if (("saved".equals(sv) && now - saveAt > SAVED_SHOW_MS)
                    || ("failed".equals(sv) && now - saveAt > FAILED_SHOW_MS)) {
                sv = save = "";
            }
            o.put("save", sv);
            if (note.length() > 0 && now - noteAt > NOTE_SHOW_MS) note = "";
            o.put("note", note);
            String json = o.toString();
            if (json.equals(lastPushed)) return;
            lastPushed = json;
            listener.onMyDriveJson(json);
        } catch (JSONException ignored) { }
    }

    private static String str(String v) { return v == null ? "" : v; }

    private static int num(String v, int fallback) {
        if (v == null) return fallback;
        try { return Integer.parseInt(v.trim()); } catch (NumberFormatException e) { return fallback; }
    }

    private final class Link implements Runnable {
        private final MyDriveWidget.Transport t;
        private volatile boolean running = true;
        private String pendingSet;
        private String knownCfg;

        Link(MyDriveWidget.Transport t) { this.t = t; }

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
                        if (reply != null && reply.startsWith("OK ")) knownCfg = MyDriveWidget.cfgId(reply.substring(3));
                        final String line = set, r = reply;
                        post(new Runnable() { @Override public void run() { saved(line, r); } });
                    } else {
                        Map<String, String> status = null, config = null;
                        try {
                            String s = t.call("STATUS");
                            if (!s.startsWith("ST ")) throw new IOException(s);
                            status = MyDriveWidget.pairs(s.substring(3));
                            String id = status.get("cfg");
                            if (knownCfg == null || !knownCfg.equals(id)) {
                                String c = t.call("GET");
                                if (!c.startsWith("CFG ")) throw new IOException(c);
                                config = MyDriveWidget.pairs(c.substring(4));
                                knownCfg = MyDriveWidget.cfgId(c.substring(4));
                            }
                        } catch (IOException e) {
                            t.close();
                            ok = false;
                            knownCfg = null;
                        }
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
}
