package io.github.k8home;

import android.content.Context;
import android.os.Handler;
import android.os.HandlerThread;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;

import javax.net.ssl.HttpsURLConnection;

/**
 * 1.0.10: 라디오 지금 프로그램(제목·시간·그림). 사용자 요청(V1.0.7 실차 보고 ⑤, 2026-12-10).
 *
 * 순정 라디오는 방송국 이름(broad_name)만 준다. 방송사 공개 편성표(인증 없음, 읽기만)를 Wi-Fi 일 때만 하루 한 번 받아
 * 파일로 두고, 지금 시각의 프로그램을 고른다. 가사와 같은 규칙: 내장 LTE 로는 받지 않는다(StockLyrics.isWifiConnected).
 *   KBS  static.api.kbs.co.kr/mediafactory/v1/schedule/weekly (channel_code 21 1R·22 2R·23 3R·24 1FM·25 2FM·26 한민족)
 *   MBC  miniapi.imbc.com/Schedule/schedulelist (Channel STFM·FM4U, 요일 LiveDays)
 *   SBS  static.cloud.sbs.co.kr/schedule/Y/M/D/{Power|Love}.json
 * 편성표는 서울(수도권) 기준이라 지역 방송국이 자체 편성하는 시간엔 다를 수 있다. 그 밖의 방송국은 표시 없음.
 */
final class RadioSchedule {
    private static final String TAG = "K8RadioProg";
    private static final TimeZone KST = TimeZone.getTimeZone("Asia/Seoul");
    private static final long RETRY_MS = 10 * 60 * 1000L;
    private static final int MAX_IMAGES = 24;

    interface Listener { void changed(String json); }

    static final class Program {
        final long start, end;
        final String title, image;
        Program(long start, long end, String title, String image) {
            this.start = start; this.end = end; this.title = title; this.image = image;
        }
    }

    private static RadioSchedule instance;

    static synchronized RadioSchedule get(Context context) {
        if (instance == null) instance = new RadioSchedule(context.getApplicationContext());
        return instance;
    }

    private final Context app;
    private final Handler worker;
    private final Map<String, List<Program>> days = new HashMap<String, List<Program>>();   // "<채널>|yyyyMMdd"
    private final Map<String, Long> failedAt = new HashMap<String, Long>();
    private final Map<String, String> images = new java.util.LinkedHashMap<String, String>(16, .75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, String> e) { return size() > MAX_IMAGES; }
    };
    private volatile String lastJson = "";
    private volatile String lastJsonStation = "";
    /** 그림 받기에 실패한 주소 → 때(RETRY_MS 동안 다시 받지 않는다). 작업 스레드에서만. */
    private final Map<String, Long> imageFailedAt = new HashMap<String, Long>();

    private RadioSchedule(Context app) {
        this.app = app;
        HandlerThread t = new HandlerThread("k8home-radioprog");
        t.start();
        worker = new Handler(t.getLooper());
    }

    /** 마지막으로 알린 값(화면을 새로 띄울 때 다시 보낸다). 다른 방송국 결과면 "{}". */
    String last(String station) {
        String json = lastJson;
        return json.isEmpty() || station == null || !station.trim().equals(lastJsonStation) ? "{}" : json;
    }

    /** 방송국이 바뀌었을 때: 다음 결과는 같은 값이어도 다시 알린다. */
    void forgetLast() {
        worker.post(new Runnable() {
            @Override public void run() { lastJson = ""; lastJsonStation = ""; }
        });
    }

    /** 순정 방송국 이름 → 편성표 채널("kbs:25", "mbc:FM4U", "sbs:Power"). 모르면 "". */
    static String channelFor(String station) {
        if (station == null) return "";
        String s = station.toLowerCase(Locale.ROOT).replaceAll("\\s+", "");
        if (s.startsWith("kbs")) {
            if (s.contains("한민족")) return "kbs:26";
            if (s.contains("2fm") || s.contains("cool") || s.contains("쿨")) return "kbs:25";
            if (s.contains("1fm") || s.contains("classic") || s.contains("클래식")) return "kbs:24";
            if (s.contains("3라디오") || s.contains("3radio") || s.contains("제3")) return "kbs:23";
            if (s.contains("2라디오") || s.contains("2radio") || s.contains("happy") || s.contains("해피") || s.contains("제2")) return "kbs:22";
            if (s.contains("1라디오") || s.contains("1radio") || s.contains("제1")) return "kbs:21";
            return "";
        }
        if (s.startsWith("mbc")) {
            if (s.contains("4u")) return "mbc:FM4U";
            if (s.contains("표준") || s.equals("mbcfm") || s.contains("standard")) return "mbc:STFM";
            return "";
        }
        if (s.startsWith("sbs")) {
            if (s.contains("파워") || s.contains("power")) return "sbs:Power";
            if (s.contains("러브") || s.contains("love")) return "sbs:Love";
        }
        return "";
    }

    /** 방송국 이름으로 지금 프로그램을 찾아 listener 에(UI 스레드 아님) 알린다. 바뀐 게 없으면 부르지 않는다. */
    void request(final String station, final Listener listener) {
        worker.post(new Runnable() {
            @Override public void run() {
                String name = station == null ? "" : station.trim();
                String json = compute(name);
                if (json.equals(lastJson) && name.equals(lastJsonStation)) return;
                lastJson = json;
                lastJsonStation = name;
                listener.changed(json);
            }
        });
    }

    private String lastStation = "";

    private String compute(String station) {
        String channel = channelFor(station);
        if (!station.equals(lastStation)) {
            lastStation = station;
            Log.i(TAG, "station '" + station + "' -> " + (channel.isEmpty() ? "no schedule" : channel)
                + " wifi=" + StockLyrics.isWifiConnected(app));
        }
        if (channel.isEmpty()) return "{}";
        long now = System.currentTimeMillis();
        List<Program> all = new ArrayList<Program>();
        // 새벽(편성 하루가 05시쯤 시작)에는 어제 표의 24시 넘는 프로그램이 지금일 수 있다
        all.addAll(day(channel, now - 24L * 3600 * 1000));
        all.addAll(day(channel, now));
        Program cur = null, next = null;
        for (Program p : all) {
            if (p.start <= now && now < p.end && (cur == null || p.start > cur.start)) cur = p;
        }
        for (Program p : all) {
            if (p.start > now && (next == null || p.start < next.start)) next = p;
        }
        if (cur == null) return "{}";
        try {
            JSONObject o = new JSONObject();
            o.put("station", station);
            o.put("title", cur.title);
            o.put("start", cur.start);
            o.put("end", cur.end);
            if (next != null) { o.put("next", next.title); o.put("nextStart", next.start); }
            String img = image(cur.image);
            o.put("img", img);
            return o.toString();
        } catch (Exception failure) {
            return "{}";
        }
    }

    // ---- 하루치 편성표 ----

    private List<Program> day(String channel, long at) {
        String ymd = ymd(at);
        String key = channel + "|" + ymd;
        List<Program> cached = days.get(key);
        if (cached != null) return cached;
        List<Program> list = readFile(key);
        if (list != null && list.isEmpty()) list = null;   // 예전 판이 저장한 빈 표는 다시 받는다
        if (list == null) {
            Long failed = failedAt.get(key);
            if (failed != null && System.currentTimeMillis() - failed < RETRY_MS) return new ArrayList<Program>();
            if (!StockLyrics.isWifiConnected(app)) return new ArrayList<Program>();   // 다음 요청 때 다시
            try {
                list = fetch(channel, at);
                if (list.isEmpty()) {   // 아직 안 올라온 표 등: 저장하지 않고 RETRY_MS 뒤 다시
                    failedAt.put(key, System.currentTimeMillis());
                    Log.w(TAG, "schedule " + key + " empty");
                    return list;
                }
                writeFile(key, list);
                Log.i(TAG, "schedule " + key + " programs=" + list.size());
            } catch (Exception failure) {
                failedAt.put(key, System.currentTimeMillis());
                Log.w(TAG, "schedule " + key + " failed: " + failure);
                return new ArrayList<Program>();
            }
        }
        days.put(key, list);
        if (days.size() > 12) days.clear();
        return list;
    }

    private static String ymd(long at) {
        Calendar c = Calendar.getInstance(KST, Locale.US);
        c.setTimeInMillis(at);
        return String.format(Locale.US, "%04d%02d%02d", c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH));
    }

    /** 그날 0시(KST) + 분. 24시가 넘는 값도 그대로 다음 날로 넘어간다. */
    private static long at(long dayAt, int minutes) {
        Calendar c = Calendar.getInstance(KST, Locale.US);
        c.setTimeInMillis(dayAt);
        c.set(Calendar.HOUR_OF_DAY, 0);
        c.set(Calendar.MINUTE, 0);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        return c.getTimeInMillis() + minutes * 60000L;
    }

    /** "HHmm…"·"HH:mm" → 분(24 넘는 시도 허용), 못 읽으면 -1. */
    static int minutes(String hhmm) {
        if (hhmm == null) return -1;
        String d = hhmm.replace(":", "").trim();
        if (d.length() < 4) return -1;
        try {
            int h = Integer.parseInt(d.substring(0, 2)), m = Integer.parseInt(d.substring(2, 4));
            if (h < 0 || h > 48 || m < 0 || m > 59) return -1;
            return h * 60 + m;
        } catch (NumberFormatException failure) {
            return -1;
        }
    }

    private static void add(List<Program> out, long dayAt, int startMin, int endMin, String title, String image) {
        if (startMin < 0 || title == null || title.trim().isEmpty()) return;
        if (endMin < 0) return;
        if (endMin <= startMin) endMin += 24 * 60;   // 자정을 넘는 프로그램
        out.add(new Program(at(dayAt, startMin), at(dayAt, endMin), title.trim(), image == null ? "" : image.trim()));
    }

    private List<Program> fetch(String channel, long dayAt) throws Exception {
        List<Program> out = new ArrayList<Program>();
        String ymd = ymd(dayAt);
        String code = channel.substring(channel.indexOf(':') + 1);
        if (channel.startsWith("kbs:")) {
            JSONArray arr = new JSONArray(getText("https://static.api.kbs.co.kr/mediafactory/v1/schedule/weekly?rtype=json"
                + "&local_station_code=00&channel_code=" + code
                + "&program_planned_date_from=" + ymd + "&program_planned_date_to=" + ymd));
            for (int i = 0; i < arr.length(); i++) {
                JSONArray list = arr.getJSONObject(i).optJSONArray("schedules");
                if (list == null) continue;
                for (int j = 0; j < list.length(); j++) {
                    JSONObject p = list.getJSONObject(j);
                    if (!ymd.equals(p.optString("service_date", ymd))) continue;
                    String title = p.optString("program_title", "");
                    if (title.isEmpty() || "null".equals(title)) title = p.optString("programming_table_title", "");
                    add(out, dayAt, minutes(p.optString("service_start_time")), minutes(p.optString("service_end_time")),
                        title, p.optString("image_w", ""));
                }
            }
        } else if (channel.startsWith("mbc:")) {
            String day = "일월화수목금토".substring(dayOfWeek(dayAt), dayOfWeek(dayAt) + 1);
            JSONArray list = new JSONArray(stripBom(getText("https://miniapi.imbc.com/Schedule/schedulelist")));
            for (int i = 0; i < list.length(); i++) {
                JSONObject p = list.getJSONObject(i);
                if (!code.equals(p.optString("Channel")) || !day.equals(p.optString("LiveDays"))) continue;
                String img = p.optString("HDPicture", "");
                if (img.isEmpty()) img = p.optString("Picture", "");
                add(out, dayAt, minutes(p.optString("StartTime")), minutes(p.optString("EndTime")), p.optString("ProgramTitle"), img);
            }
        } else if (channel.startsWith("sbs:")) {
            Calendar c = Calendar.getInstance(KST, Locale.US);
            c.setTimeInMillis(dayAt);
            JSONArray list = new JSONArray(getText("https://static.cloud.sbs.co.kr/schedule/" + c.get(Calendar.YEAR) + "/"
                + (c.get(Calendar.MONTH) + 1) + "/" + c.get(Calendar.DAY_OF_MONTH) + "/" + code + ".json"));
            for (int i = 0; i < list.length(); i++) {
                JSONObject p = list.getJSONObject(i);
                add(out, dayAt, minutes(p.optString("start_time")), minutes(p.optString("end_time")), p.optString("title"),
                    p.optString("program_image", ""));
            }
        }
        return out;
    }

    private static int dayOfWeek(long at) {
        Calendar c = Calendar.getInstance(KST, Locale.US);
        c.setTimeInMillis(at);
        return c.get(Calendar.DAY_OF_WEEK) - 1;   // 0 = 일
    }

    private static String stripBom(String s) {
        return s != null && s.length() > 0 && s.charAt(0) == '\uFEFF' ? s.substring(1) : s;
    }

    // ---- 그림 ----

    /** 프로그램 그림을 data URL(JPEG, 긴 쪽 384px)로. Wi-Fi 아니거나 실패하면 "". */
    private String image(String url) {
        if (url == null || url.isEmpty() || !(url.startsWith("http://") || url.startsWith("https://"))) return "";
        String hit = images.get(url);
        if (hit != null) return hit;
        File file = new File(dir(), "img-" + Integer.toHexString(url.hashCode()) + ".jpg");
        byte[] raw = null;
        if (file.isFile()) raw = readBytes(file);
        if (raw == null) {
            Long failed = imageFailedAt.get(url);
            if (failed != null && System.currentTimeMillis() - failed < RETRY_MS) return "";
        }
        if (raw == null && StockLyrics.isWifiConnected(app)) {
            try {
                raw = getBytes(url, 2 * 1024 * 1024);
                if (raw != null) writeBytes(file, raw);
            } catch (Exception failure) {
                Log.w(TAG, "image failed: " + failure);
            }
            if (raw == null) {
                imageFailedAt.put(url, System.currentTimeMillis());
                if (imageFailedAt.size() > 64) imageFailedAt.clear();
            }
        }
        String encoded = raw == null ? "" : BroadcastCoverArt.decodeAndEncode(raw);
        if (!encoded.isEmpty() || raw != null) images.put(url, encoded);
        trimImageFiles();
        return encoded;
    }

    private void trimImageFiles() {
        // 1.0.11: 그림(img-*.jpg)만 센다 — 전엔 같은 폴더의 편성표(.json)까지 오래된 순으로 지울 수 있었다
        File[] all = dir().listFiles();
        if (all == null) return;
        List<File> files = new ArrayList<File>();
        for (File f : all) if (f.getName().startsWith("img-") && f.getName().endsWith(".jpg")) files.add(f);
        if (files.size() <= 120) return;
        final Map<File, Long> mtime = new HashMap<File, Long>();
        for (File f : files) mtime.put(f, f.lastModified());
        java.util.Collections.sort(files, new java.util.Comparator<File>() {
            @Override public int compare(File a, File b) { return Long.compare(mtime.get(a), mtime.get(b)); }
        });
        for (int i = 0; i < files.size() - 100; i++) files.get(i).delete();
    }

    // ---- 파일 ----

    private File dir() {
        File d = new File(app.getCacheDir(), "radioprog");
        if (!d.isDirectory()) d.mkdirs();
        return d;
    }

    private File dayFile(String key) {
        return new File(dir(), key.replace(':', '_').replace('|', '-') + ".json");
    }

    private List<Program> readFile(String key) {
        File f = dayFile(key);
        if (!f.isFile()) return null;
        byte[] raw = readBytes(f);
        if (raw == null) return null;
        try {
            JSONArray a = new JSONArray(new String(raw, "UTF-8"));
            List<Program> out = new ArrayList<Program>();
            for (int i = 0; i < a.length(); i++) {
                JSONObject p = a.getJSONObject(i);
                out.add(new Program(p.getLong("s"), p.getLong("e"), p.getString("t"), p.optString("i", "")));
            }
            return out;
        } catch (Exception failure) {
            f.delete();
            return null;
        }
    }

    private void writeFile(String key, List<Program> list) {
        try {
            JSONArray a = new JSONArray();
            for (Program p : list) {
                JSONObject o = new JSONObject();
                o.put("s", p.start); o.put("e", p.end); o.put("t", p.title); o.put("i", p.image);
                a.put(o);
            }
            writeBytes(dayFile(key), a.toString().getBytes("UTF-8"));
        } catch (Exception failure) {
            Log.w(TAG, "save failed: " + failure);
        }
        // 지난 날 표는 이틀 지나면 지운다
        File[] files = dir().listFiles();
        if (files == null) return;
        String keep1 = ymd(System.currentTimeMillis()), keep0 = ymd(System.currentTimeMillis() - 24L * 3600 * 1000);
        for (File f : files) {
            String n = f.getName();
            if (n.endsWith(".json") && !n.contains(keep1) && !n.contains(keep0)) f.delete();
        }
    }

    private static byte[] readBytes(File f) {
        try (InputStream in = new FileInputStream(f)) {
            return readAll(in, 4 * 1024 * 1024);
        } catch (IOException failure) {
            return null;
        }
    }

    private static void writeBytes(File f, byte[] data) throws IOException {
        File tmp = new File(f.getPath() + ".tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) { out.write(data); }
        if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f); }
    }

    // ---- 네트워크(Wi-Fi 확인은 부르는 쪽) ----

    private static String getText(String url) throws IOException {
        byte[] raw = getBytes(url, 3 * 1024 * 1024);
        if (raw == null) throw new IOException("empty");
        return new String(raw, "UTF-8");
    }

    /**
     * 공개 편성표·프로그램 그림(읽기만, 개인 정보 없음)이라 HTTPS 인증서를 못 믿으면 같은 주소를 HTTP 로 한 번 더.
     * 안드로이드 4.4 는 DigiCert Global Root G2 등 새 루트가 없어 MBC(miniapi·img.imbc.com)가 실패한다(에뮬레이터 확인).
     */
    private static byte[] getBytes(String url, int max) throws IOException {
        try {
            return getBytesOnce(url, max);
        } catch (javax.net.ssl.SSLException failure) {
            if (!url.startsWith("https://")) throw failure;
            Log.i(TAG, "https not trusted, retry over http: " + new URL(url).getHost());
            return getBytesOnce("http://" + url.substring("https://".length()), max);
        }
    }

    private static byte[] getBytesOnce(String url, int max) throws IOException {
        HttpURLConnection http = (HttpURLConnection) new URL(url).openConnection();
        if (http instanceof HttpsURLConnection) ((HttpsURLConnection) http).setSSLSocketFactory(StockLyrics.tls12Factory());
        http.setConnectTimeout(8000);
        http.setReadTimeout(12000);
        http.setRequestProperty("User-Agent", "K8ccNCHome/1.0");
        try {
            int code = http.getResponseCode();
            if (code != 200) throw new IOException("HTTP " + code);
            return readAll(http.getInputStream(), max);
        } finally {
            http.disconnect();
        }
    }

    private static byte[] readAll(InputStream in, int max) throws IOException {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            for (int n; (n = in.read(buf)) > 0; ) {
                out.write(buf, 0, n);
                if (out.size() > max) throw new IOException("too large");
            }
            return out.toByteArray();
        } finally {
            in.close();
        }
    }
}
