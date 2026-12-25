package io.github.k8home;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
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
 * 순정 라디오는 방송국 이름(broad_name)만 준다. 방송사 공개 편성표(인증 없음, 읽기만)를 하루 한 번 받아
 * 파일로 두고, 지금 시각의 프로그램을 고른다. 1.0.150: Wi-Fi 가 아니어도 차 데이터(내장 모뎀) 등 연결된 인터넷이면 받는다(online).
 * 가사는 예전처럼 Wi-Fi 일 때만 받는다(StockLyrics.isWifiConnected).
 *   KBS  static.api.kbs.co.kr/mediafactory/v1/schedule/weekly (channel_code 21 1R·22 2R·23 3R·24 1FM·25 2FM·26 한민족)
 *   MBC  miniapi.imbc.com/Schedule/schedulelist (Channel STFM·FM4U, 요일 LiveDays)
 *   SBS  static.cloud.sbs.co.kr/schedule/Y/M/D/{Power|Love}.json
 * 1.0.149(이슈 #20): 순정 라디오가 커넥티드 서비스로 받아 둔 지금 프로그램(제목·그림)을 도우미로 읽어 먼저 쓴다
 * (앱이 따로 받지 않음, FM 만, 순정이 표시하는 모든 방송국). 시간·다음 프로그램은 순정이 밖으로 내주지 않아, 받아 둔 공개
 * 편성표의 제목이 같을 때만 붙인다. 순정 정보가 없으면(미가입·예전 도우미) 예전과 똑같이 공개 편성표만 쓴다.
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

    /** 메모리 압박 시 편성표·방송 이미지 메모리 캐시를 단계적으로 비운다(디스크 캐시는 유지). */
    static void trimMemory(final int level) {
        final RadioSchedule s;
        synchronized (RadioSchedule.class) { s = instance; }
        if (s == null) return;
        s.worker.post(new Runnable() {
            @Override public void run() {
                if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
                    s.images.clear();
                    s.imageFailedAt.clear();
                    s.lastMemo = "";
                    s.lastMemoJson = "";
                } else if (s.images.size() > 8) {
                    java.util.Iterator<Map.Entry<String, String>> it = s.images.entrySet().iterator();
                    while (s.images.size() > 8 && it.hasNext()) { it.next(); it.remove(); }
                }
                if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
                    s.days.clear();
                }
            }
        });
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
            String ch = kbsChannel(s);
            if (ch.isEmpty()) return "";
            String local = kbsLocal(s);
            return local.equals("00") ? ch : ch + "@" + local;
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

    private static String kbsChannel(String s) {
        if (s.contains("한민족")) return "kbs:26";
        if (s.contains("2fm") || s.contains("cool") || s.contains("쿨")) return "kbs:25";
        if (s.contains("1fm") || s.contains("classic") || s.contains("클래식")) return "kbs:24";
        if (s.contains("3라디오") || s.contains("3radio") || s.contains("제3")) return "kbs:23";
        if (s.contains("2라디오") || s.contains("2radio") || s.contains("happy") || s.contains("해피") || s.contains("제2")) return "kbs:22";
        if (s.contains("1라디오") || s.contains("1radio") || s.contains("제1")) return "kbs:21";
        return "";
    }

    /**
     * 1.0.143(이슈 #19): 순정 방송국 이름 끝의 지역("KBS 제2라디오 (Happy FM) [대구]") → KBS local_station_code.
     * 예전엔 늘 00(서울)이라 지역국이 자체 편성하는 시간엔 서울 프로그램이 떴다(대구 2R 18시: 서울 '이슬기의 해피타임',
     * 실제 '사랑하기 좋은 날 이금희입니다'). 코드는 2026-12-22 편성표 API 로 지역 프로그램이 나오는 것을 확인한 것만.
     * 지역 프로그램은 program_title 이 비고 programming_table_title 만 있어 fetch 가 그쪽을 쓴다. 모르는 지역은 00.
     */
    static String kbsLocal(String s) {
        String[][] map = {
            {"부산", "10"}, {"울산", "11"}, {"창원", "20"}, {"진주", "21"}, {"대구", "30"}, {"포항", "32"},
            {"광주", "40"}, {"목포", "41"}, {"순천", "43"}, {"전주", "50"}, {"대전", "60"}, {"청주", "70"},
            {"충주", "71"}, {"춘천", "80"}, {"강릉", "81"}, {"원주", "82"}, {"제주", "90"},
        };
        for (String[] m : map) if (s.contains(m[0])) return m[1];
        return "00";
    }

    /** 방송국 이름으로 지금 프로그램을 찾아 listener 에(UI 스레드 아님) 알린다. 바뀐 게 없으면 부르지 않는다. */
    void request(final String station, final int kHz, final Listener listener) {
        final int seq = ++requestSeq;
        worker.post(new Runnable() {
            int tries;
            @Override public void run() {
                if (tries > 0 && seq != requestSeq) return;   // 다시 묻기는 그사이 새 요청이 없을 때만
                String name = station == null ? "" : station.trim();
                String json = compute(name, kHz);
                // 방송을 막 바꿨거나 도우미가 막 읽기 시작함: 순정 줄이 올 때까지 잠깐씩 다시 묻는다
                if (stockPending && ++tries <= 14) worker.postDelayed(this, tries <= 6 ? 1500 : 5000);
                if (json.equals(lastJson) && name.equals(lastJsonStation)) return;
                lastJson = json;
                lastJsonStation = name;
                listener.changed(json);
            }
        });
    }

    // ---- 순정 라디오의 지금 프로그램(도우미) ----

    private volatile int requestSeq;
    private boolean stockPending;            // 작업 스레드에서만: 곧 올 수 있음
    private int stockKHz;
    private long stockKHzAt, stockRestUntil;
    private volatile String diagStock = "";

    /** 화면의 "91.9 MHz", "FM 91.9 MHz", "FM1 107.7", "91.9" → 91900, FM 이 아니면 0(AM·kHz 는 0). */
    static int fmKHz(String label) {
        if (label == null) return 0;
        String s = label.trim();
        if (s.isEmpty()) return 0;
        String lower = s.toLowerCase(Locale.ROOT);
        if (lower.contains("khz") || lower.matches(".*\\bam\\b.*")) return 0;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d{2,3}(?:\\.\\d{1,2})?)").matcher(s);
        while (m.find()) {
            try {
                double mhz = Double.parseDouble(m.group(1));
                int kHz = (int) Math.round(mhz * 10.0) * 100;
                if (kHz >= 76000 && kHz <= 108000) return kHz;
            } catch (NumberFormatException ignored) { }
        }
        return 0;
    }

    /** StockMedia 의 제목·설정·가수 순으로 FM 주파수(kHz)를 찾는다. AM 음원은 0. */
    static int fmKHz(StockMedia media) {
        if (media == null || "am".equals(media.source)) return 0;
        int k = fmKHz(media.title);
        if (k != 0) return k;
        k = fmKHz(media.settings);
        if (k != 0) return k;
        return fmKHz(media.artist);
    }

    /** 방송국 이름이 artist 또는 title 어느 쪽에 있든 주파수만 있는 칸을 피해 방송국 이름을 고른다. */
    static String stationNameOf(StockMedia media) {
        if (media == null) return "";
        String a = media.artist == null ? "" : media.artist.trim();
        String t = media.title == null ? "" : media.title.trim();
        if (isStationName(a)) return a;
        if (isStationName(t)) return t;
        return a.isEmpty() ? t : a;
    }

    /** {제목, 그림 파일 이름 또는 ""}, 없으면 null. */
    private String[] stockProgram(int kHz) {
        stockPending = false;
        long now = android.os.SystemClock.elapsedRealtime();
        if (kHz != stockKHz) { stockKHz = kHz; stockKHzAt = now; }
        if (kHz == 0) { diagStock = "not fm"; return null; }
        if (now < stockRestUntil) return null;
        String reply = MediaKeys.queryStockRadioProgram(kHz);
        String[] got = parseStock(reply);
        diagStock = got != null ? "ok '" + got[0] + "' art=" + (got[1].isEmpty() ? "no" : "yes") : reply.isEmpty() ? "no helper" : reply;
        if (got != null) return got;
        if ("bad".equals(reply)) stockRestUntil = now + RETRY_MS;       // 1.0.149 전 도우미
        else if (reply.isEmpty()) stockRestUntil = now + 60000;
        // 방송을 막 바꿈: 순정이 새 방송 줄을 곧 찍는다(커넥티드 서비스가 꺼진 게 확실하면 안 기다림)
        else stockPending = "wait".equals(reply)
            || (reply.startsWith("none ccs=0") || reply.startsWith("none ccs=-1")) && now - stockKHzAt < 12000;
        return null;
    }

    static String[] parseStock(String reply) {
        if (reply == null || !reply.startsWith("ok\t")) return null;
        String[] f = reply.split("\t", 3);
        if (f.length < 3 || f[2].trim().isEmpty()) return null;
        return new String[] { f[2].trim(), "-".equals(f[1]) ? "" : f[1] };
    }

    /** 순정 제목과 공개 편성표 제목이 같은 프로그램인지(띄어쓰기·기호 무시, 한쪽이 다른 쪽을 품어도 같음). */
    static boolean sameTitle(String a, String b) {
        String x = plainTitle(a), y = plainTitle(b);
        if (x.length() < 2 || y.length() < 2) return x.equals(y) && !x.isEmpty();
        return x.contains(y) || y.contains(x);
    }

    private static String plainTitle(String s) {
        return s == null ? "" : s.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", "");
    }

    private String stockImage(String file) {
        String key = "stock:" + file;
        String hit = images.get(key);
        if (hit != null) return hit;
        byte[] raw = MediaKeys.queryStockRadioArt(file);
        String encoded = raw == null ? "" : BroadcastCoverArt.decodeAndEncode(raw);
        if (!encoded.isEmpty()) images.put(key, encoded);
        return encoded;
    }

    private String lastStation = "";
    private String lastMemo = "", lastMemoJson = "";   // 작업 스레드에서만
    // 1.0.12: 1.0.10 실차에서 홈·재생 화면 모두 프로그램이 안 나왔다(2026-12-11 보고, 에뮬레이터에선 나옴) → 진단 로그에 마지막 판정을 남긴다.
    private volatile String diagStation = "(none)", diagSchedule = "", diagResult = "", diagImage = "";
    private volatile long diagAt;

    /** 진단 로그 한 줄(방송국 이름·채널·네트워크·편성표 받기 결과·지금 프로그램·그림). */
    String diagnostics() {
        long ago = diagAt == 0 ? -1 : (System.currentTimeMillis() - diagAt) / 1000;
        return "station=" + diagStation + " stock=[" + diagStock + "] netNow=" + network(app) + " schedule=[" + diagSchedule + "]"
            + " result=" + diagResult + " image=" + diagImage + " asked=" + (ago < 0 ? "never" : ago + "s ago");
    }

    private String compute(String station, int kHz) {
        String channel = channelFor(station);
        if (!station.equals(lastStation)) {
            lastStation = station;
            Log.i(TAG, "station '" + station + "' -> " + (channel.isEmpty() ? "no schedule" : channel)
                + " net=" + network(app));
        }
        diagAt = System.currentTimeMillis();
        diagStation = "'" + station + "' -> " + (channel.isEmpty() ? "no schedule" : channel);
        // 1.0.12: 못 띄운 이유를 재생 화면에 짧게 알린다(why). 제목이 없으니 홈 타일 등은 예전처럼 아무것도 안 그린다.
        String[] stock = stockProgram(kHz);
        if (channel.isEmpty() && stock == null) { diagResult = "unsupported station"; if (stockPending) return "{}"; return isStationName(station) ? "{\"why\":\"station\"}" : "{}"; }
        long now = System.currentTimeMillis();
        List<Program> all = new ArrayList<Program>();
        // 새벽(편성 하루가 05시쯤 시작)에는 어제 표의 24시 넘는 프로그램이 지금일 수 있다
        if (!channel.isEmpty()) {
            all.addAll(day(channel, now - 24L * 3600 * 1000));
            all.addAll(day(channel, now));
        }
        Program cur = null, next = null;
        for (Program p : all) {
            if (p.start <= now && now < p.end && (cur == null || p.start > cur.start)) cur = p;
        }
        for (Program p : all) {
            if (p.start > now && (next == null || p.start < next.start)) next = p;
        }
        String title, imageUrl, stockArt = stock == null ? "" : stock[1];
        if (stock != null) {
            if (cur != null && !sameTitle(stock[0], cur.title)) cur = null;   // 지역·특집 편성: 순정 쪽이 맞다
            if (cur == null) next = null;
            title = stock[0];
            imageUrl = cur == null ? "" : cur.image;
        } else if (cur == null) {
            diagResult = "no current program (programs=" + all.size() + ")";
            if (stockPending) return "{}";
            return all.isEmpty() && !online(app) ? "{\"why\":\"net\"}" : "{}";
        } else {
            title = cur.title;
            imageUrl = cur.image;
        }
        diagResult = "now '" + title + "'" + (stock != null ? " (stock)" : "") + (imageUrl.isEmpty() && stockArt.isEmpty() ? " (no image url)" : "");
        // 1.0.12: 라디오 방송 정보가 올 때마다 불린다 — 같은 프로그램이면 그림(수십 KB)을 넣은 JSON 을 다시 만들지 않는다
        String memo = station + "|" + (cur == null ? 0 : cur.start) + "|" + title + "|" + stockArt + "|" + imageUrl + "|" + (next == null ? "" : next.start + next.title);
        if (memo.equals(lastMemo) && !lastMemoJson.isEmpty()) return lastMemoJson;
        try {
            JSONObject o = new JSONObject();
            o.put("station", station);
            o.put("title", title);
            if (cur != null) { o.put("start", cur.start); o.put("end", cur.end); }
            if (next != null) { o.put("next", next.title); o.put("nextStart", next.start); }
            String img = stockArt.isEmpty() ? "" : stockImage(stockArt);
            if (img.isEmpty()) img = image(imageUrl);
            o.put("img", img);
            String json = o.toString();
            if (!img.isEmpty() || imageUrl.isEmpty() && stockArt.isEmpty()) { lastMemo = memo; lastMemoJson = json; }   // 그림 못 받았으면 다음에 다시
            return json;
        } catch (Exception failure) {
            return "{}";
        }
    }

    /** 방송국 이름(RDS)인지: 이름 없이 주파수 표시("FM", "93.1 MHz")만 오면 '지원 안 함' 안내를 띄우지 않는다. */
    static boolean isStationName(String station) {
        return station != null && !station.replaceAll("(?i)fm|am|mhz|khz|[0-9.\\s]", "").isEmpty();
    }

    // ---- 하루치 편성표 ----

    private List<Program> day(String channel, long at) {
        String ymd = ymd(at);
        String key = channel + "|" + ymd;
        List<Program> cached = days.get(key);
        if (cached != null) { noteSchedule(key, "cached " + cached.size()); return cached; }
        List<Program> list = readFile(key);
        if (list != null && list.isEmpty()) list = null;   // 예전 판이 저장한 빈 표는 다시 받는다
        if (list == null) {
            Long failed = failedAt.get(key);
            if (failed != null && System.currentTimeMillis() - failed < RETRY_MS) { noteSchedule(key, "retry wait"); return new ArrayList<Program>(); }
            if (!online(app)) { noteSchedule(key, "no network"); return new ArrayList<Program>(); }   // 다음 요청 때 다시
            try {
                list = fetch(channel, at);
                if (list.isEmpty()) {   // 아직 안 올라온 표 등: 저장하지 않고 RETRY_MS 뒤 다시
                    failedAt.put(key, System.currentTimeMillis());
                    Log.w(TAG, "schedule " + key + " empty");
                    noteSchedule(key, "empty");
                    return list;
                }
                writeFile(key, list);
                Log.i(TAG, "schedule " + key + " programs=" + list.size());
                noteSchedule(key, "fetched " + list.size());
            } catch (Exception failure) {
                failedAt.put(key, System.currentTimeMillis());
                Log.w(TAG, "schedule " + key + " failed: " + failure);
                noteSchedule(key, "failed " + failure);
                return new ArrayList<Program>();
            }
        }
        days.put(key, list);
        if (days.size() > 12) days.clear();
        return list;
    }

    private void noteSchedule(String key, String what) {
        String part = key.substring(key.indexOf('|') + 1) + " " + what;
        String prev = diagSchedule;
        // 어제·오늘 두 날만 남긴다(같은 날은 새 값으로)
        String day = key.substring(key.indexOf('|') + 1);
        String keep = "";
        for (String p : prev.split("; ")) if (!p.isEmpty() && !p.startsWith(day) && keep.isEmpty()) keep = p;
        diagSchedule = keep.isEmpty() ? part : keep + "; " + part;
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
        String local = "00";
        int at = code.indexOf('@');
        if (at > 0) { local = code.substring(at + 1); code = code.substring(0, at); }
        if (channel.startsWith("kbs:")) {
            JSONArray arr = new JSONArray(getText("https://static.api.kbs.co.kr/mediafactory/v1/schedule/weekly?rtype=json"
                + "&local_station_code=" + local + "&channel_code=" + code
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

    /** 프로그램 그림을 data URL(JPEG, 긴 쪽 384px)로. 인터넷이 없거나 실패하면 "". */
    private String image(String url) {
        if (url == null || url.isEmpty() || !(url.startsWith("http://") || url.startsWith("https://"))) { diagImage = "no url"; return ""; }
        String hit = images.get(url);
        if (hit != null) { diagImage = hit.isEmpty() ? "cached empty" : "cached"; return hit; }
        File file = new File(dir(), "img-" + Integer.toHexString(url.hashCode()) + ".jpg");
        byte[] raw = null;
        if (file.isFile()) raw = readBytes(file);
        if (raw == null) {
            Long failed = imageFailedAt.get(url);
            if (failed != null && System.currentTimeMillis() - failed < RETRY_MS) { diagImage = "retry wait"; return ""; }
        }
        if (raw == null && online(app)) {
            try {
                raw = getBytes(url, 2 * 1024 * 1024);
                if (raw != null) writeBytes(file, raw);
            } catch (Exception failure) {
                Log.w(TAG, "image failed: " + failure);
                diagImage = "failed " + failure;
            }
            if (raw == null) {
                imageFailedAt.put(url, System.currentTimeMillis());
                if (imageFailedAt.size() > 64) imageFailedAt.clear();
            }
        }
        String encoded = raw == null ? "" : BroadcastCoverArt.decodeAndEncode(raw);
        if (raw != null) diagImage = encoded.isEmpty() ? "decode failed" : "ok";
        else if (!online(app)) diagImage = "no network";   // 받다 실패한 경우는 catch 에서 적었다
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

    // ---- 네트워크(연결 확인은 부르는 쪽) ----

    /**
     * 1.0.150: Wi-Fi 든 차 데이터(내장 모뎀)든 인터넷 길이 있으면 true. 편성표는 하루치 한 번(방송사별 약 8~450KB)이고
     * 실패하면 RETRY_MS 뒤에만 다시 하므로, 차 데이터가 순정 서비스 전용이라 막혀 있어도 요청이 되풀이되지 않는다.
     */
    static boolean online(Context context) { return !"none".equals(network(context)); }

    /** 진단용: wifi·mobile 등 지금 쓰는 연결 이름, 없으면 none(주소·MAC 은 남기지 않음). */
    static String network(Context context) {
        if (StockLyrics.isWifiConnected(context)) return "wifi";
        try {
            ConnectivityManager cm = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
            NetworkInfo active = cm == null ? null : cm.getActiveNetworkInfo();
            if (active != null && active.isConnected()) return String.valueOf(active.getTypeName()).toLowerCase(Locale.ROOT);
        } catch (RuntimeException failure) {
            Log.w(TAG, "network state check failed: " + failure);
        }
        return "none";
    }

    private static String getText(String url) throws IOException {
        byte[] raw = getBytes(url, 3 * 1024 * 1024);
        if (raw == null) throw new IOException("empty");
        return new String(raw, "UTF-8");
    }

    /**
     * 공개 편성표·프로그램 그림(읽기만, 개인 정보 없음)이라 HTTPS 인증서를 못 믿으면 같은 주소를 HTTP 로 한 번 더.
     * 안드로이드 4.4 는 DigiCert Global Root G2 등 새 루트가 없어 MBC(miniapi·img.imbc.com)가 실패한다(에뮬레이터 확인).
     */
    /**
     * 1.0.12: 한 번 받기 전체 상한. 주소가 여러 개(SBS 는 CloudFront: IPv6 8개 + IPv4 4개)인 서버는 IPv6 가 실제로 안 통하는
     * 네트워크에서 주소마다 연결 8초씩 시도해 약 3분 걸렸고(에뮬레이터 실측), 그동안 편성표 작업 스레드가 막혀
     * 다른 방송국·다음 요청도 전혀 안 나왔다. 따로 된 스레드에서 받고 12초 넘거나 연결이 안 되면 그 서버의 IPv4 주소로
     * 한 번 더(HTTP + Host 머리글, 공개 편성표라 아래 HTTPS 실패 때의 HTTP 재시도와 같은 규칙), 그래도 안 되면 실패로 보고 10분 뒤 다시.
     */
    private static final long FETCH_DEADLINE_MS = 12000;
    private static final java.util.concurrent.ExecutorService NET = java.util.concurrent.Executors.newCachedThreadPool(
        new java.util.concurrent.ThreadFactory() {
            @Override public Thread newThread(Runnable r) {
                Thread t = new Thread(r, "k8home-radioprog-net");
                t.setDaemon(true);
                return t;
            }
        });

    /** IPv4 로 다시 받아 성공한 서버(이 네트워크에선 IPv6 가 안 통함): 앱이 떠 있는 동안 처음부터 IPv4 로. */
    private static final java.util.Set<String> IPV4_FIRST = java.util.Collections.synchronizedSet(new java.util.HashSet<String>());

    private static byte[] getBytes(final String url, final int max) throws IOException {
        final String host = new URL(url).getHost();
        if (IPV4_FIRST.contains(host)) {
            try {
                return viaIpv4(url, max);
            } catch (IOException failure) {
                IPV4_FIRST.remove(host);   // 네트워크가 바뀌었을 수 있다: 보통 길로
            }
        }
        try {
            return withDeadline(new java.util.concurrent.Callable<byte[]>() {
                @Override public byte[] call() throws Exception { return getBytesRetryHttp(url, max); }
            }, url);
        } catch (IOException failure) {
            if (failure instanceof javax.net.ssl.SSLException || String.valueOf(failure.getMessage()).startsWith("HTTP ")) throw failure;
            Log.i(TAG, "retry over ipv4 " + host + " after: " + failure);
            byte[] raw = viaIpv4(url, max);
            IPV4_FIRST.add(host);
            return raw;
        }
    }

    private static byte[] viaIpv4(String url, final int max) throws IOException {
        final URL u = new URL(url);
        return withDeadline(new java.util.concurrent.Callable<byte[]>() {
            @Override public byte[] call() throws Exception {
                java.net.InetAddress v4 = ipv4Of(u.getHost());
                if (v4 == null) throw new IOException("no ipv4 address for " + u.getHost());
                String file = u.getFile().isEmpty() ? "/" : u.getFile();
                return getBytesOnce("http://" + v4.getHostAddress() + file, max, u.getHost());
            }
        }, url);
    }

    private static java.net.InetAddress ipv4Of(String host) {
        int v6 = 0;
        try {
            for (java.net.InetAddress a : java.net.InetAddress.getAllByName(host)) {
                if (a instanceof java.net.Inet4Address) return a;
                v6++;
            }
        } catch (IOException failure) {
            Log.w(TAG, "resolve " + host + " failed: " + failure);
        }
        Log.i(TAG, "no ipv4 address for " + host + " (ipv6=" + v6 + ")");
        return null;
    }

    private static byte[] withDeadline(java.util.concurrent.Callable<byte[]> job, String url) throws IOException {
        java.util.concurrent.Future<byte[]> f = NET.submit(job);
        try {
            return f.get(FETCH_DEADLINE_MS, java.util.concurrent.TimeUnit.MILLISECONDS);
        } catch (java.util.concurrent.TimeoutException failure) {
            f.cancel(true);
            throw new IOException("no answer in " + FETCH_DEADLINE_MS / 1000 + "s from " + new URL(url).getHost());
        } catch (java.util.concurrent.ExecutionException failure) {
            Throwable cause = failure.getCause();
            if (cause instanceof IOException) throw (IOException) cause;
            throw new IOException(String.valueOf(cause));
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted");
        }
    }

    private static byte[] getBytesRetryHttp(String url, int max) throws IOException {
        try {
            return getBytesOnce(url, max, null);
        } catch (javax.net.ssl.SSLException failure) {
            if (!url.startsWith("https://")) throw failure;
            Log.i(TAG, "https not trusted, retry over http: " + new URL(url).getHost());
            return getBytesOnce("http://" + url.substring("https://".length()), max, null);
        }
    }

    private static byte[] getBytesOnce(String url, int max, String hostHeader) throws IOException {
        HttpURLConnection http = (HttpURLConnection) new URL(url).openConnection();
        if (http instanceof HttpsURLConnection) ((HttpsURLConnection) http).setSSLSocketFactory(StockLyrics.tls12Factory());
        http.setConnectTimeout(5000);
        http.setReadTimeout(10000);
        http.setRequestProperty("User-Agent", "K8ccNCHome/1.0");
        if (hostHeader != null) http.setRequestProperty("Host", hostHeader);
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
