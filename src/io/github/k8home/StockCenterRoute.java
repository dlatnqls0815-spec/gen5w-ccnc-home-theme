package io.github.k8home;

import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * K8/Gen5W 기아 커넥트·블루링크 경로 응답(com.hkmc.telematics.gis.action.RESPONSE) 읽기 전용 수신·파서.
 *
 * - 순정 내비가 커넥티드 경로를 받을 때 전달되는 _res 파일을 백그라운드에서 읽기 전용으로 파싱한다.
 * - MGR07 v12 규격(경유지 0개, 후보 1~4개)의 영구 도로 링크 ID 배열·구간 시간·출발/도착 좌표를 추출한다.
 * - K8CenterProbe 태그로 민감 정보(좌표·주소·원문) 없는 1줄 호환 요약 로그를 남긴다.
 * - 차량 제어·브로드캐스트 송신·파일 쓰기 없음. 파싱 직후 raw 바이트는 0으로 덮어써 메모리에서 비운다.
 */
final class StockCenterRoute {
    static final String TAG = "K8CenterProbe";
    static final String ACTION_RESPONSE = "com.hkmc.telematics.gis.action.RESPONSE";
    private static final String EXTRA_PREFIX = "com.hkmc.telematics.gis.extra.";
    private static final String TELEMATICS_PKG = "com.hkmc.telematics.service";
    private static final int MIN_BYTES = 64;
    private static final int MAX_BYTES = 1024 * 1024;
    private static final long DEBOUNCE_MS = 500L;
    private static final long CANDIDATE_TTL_MS = 180_000L;

    interface Listener {
        void onCenterRouteChanged();
    }

    /** MGR07 후보 경로 1개. */
    static final class Candidate {
        final int[] ids;
        final int[] timeSec;
        final int metres, seconds, pointOffset, totalTimeSum;
        final double fromLon, fromLat, toLon, toLat;

        Candidate(int[] ids, int[] timeSec, int metres, int seconds, int pointOffset,
                int totalTimeSum, double fromLon, double fromLat, double toLon, double toLat) {
            this.ids = ids;
            this.timeSec = timeSec;
            this.metres = metres;
            this.seconds = seconds;
            this.pointOffset = pointOffset;
            this.totalTimeSum = totalTimeSum;
            this.fromLon = fromLon;
            this.fromLat = fromLat;
            this.toLon = toLon;
            this.toLat = toLat;
        }
    }

    /** 현재 목적지와 매칭된 활성 커넥티드 경로. */
    static final class ActiveRoute {
        final int seq;
        final int index, count;
        final boolean uncertain;
        final Candidate candidate;

        ActiveRoute(int seq, int index, int count, boolean uncertain, Candidate candidate) {
            this.seq = seq;
            this.index = index;
            this.count = count;
            this.uncertain = uncertain;
            this.candidate = candidate;
        }
    }

    static final class ParseResult {
        final boolean ok;
        final String summary;
        final Candidate[] candidates;
        final int totalLinks;

        ParseResult(boolean ok, String summary, Candidate[] candidates, int totalLinks) {
            this.ok = ok;
            this.summary = summary;
            this.candidates = candidates;
            this.totalLinks = totalLinks;
        }
    }

    private static final Object LOCK = new Object();
    private static final AtomicBoolean BUSY = new AtomicBoolean(false);
    private static volatile Handler mainHandler;
    private static final Set<Listener> LISTENERS = new LinkedHashSet<>();

    private static volatile long lastAt;
    private static volatile String lastReport = "idle";
    private static ExecutorService worker;

    private static int seqGen;
    private static Candidate[] waiting;
    private static long waitingAt;
    private static ActiveRoute active;
    private static int activeSeq;

    private StockCenterRoute() {}

    static String lastReport() { return lastReport; }

    static void addListener(Listener l) {
        if (l == null) return;
        synchronized (LISTENERS) { LISTENERS.add(l); }
    }

    static void removeListener(Listener l) {
        if (l == null) return;
        synchronized (LISTENERS) { LISTENERS.remove(l); }
    }

    private static void notifyListeners() {
        Handler h = mainHandler;
        if (h == null) {
            Looper looper = Looper.getMainLooper();
            if (looper == null) return;
            h = new Handler(looper);
            mainHandler = h;
        }
        h.post(new Runnable() {
            @Override public void run() {
                Listener[] copy;
                synchronized (LISTENERS) {
                    copy = LISTENERS.toArray(new Listener[LISTENERS.size()]);
                }
                for (Listener l : copy) {
                    try { l.onCenterRouteChanged(); } catch (Throwable ignored) {}
                }
            }
        });
    }

    private static synchronized ExecutorService worker() {
        if (worker == null) {
            worker = Executors.newSingleThreadExecutor(new ThreadFactory() {
                @Override public Thread newThread(Runnable r) {
                    Thread t = new Thread(r, "k8-center-route");
                    t.setDaemon(true);
                    return t;
                }
            });
        }
        return worker;
    }

    static boolean isRouteUri(String uri) {
        if (uri == null) return false;
        return "/firstroute".equals(uri) || "/firstroute/long".equals(uri)
            || "/escaperoute".equals(uri) || "/escaperoute/long".equals(uri)
            || "/userroute".equals(uri) || "/userroute/long".equals(uri)
            || "/periodicroute".equals(uri) || "/periodicroute/long".equals(uri);
    }

    /** BroadcastReceiver.onReceive 에서 호출(메인 스레드, 즉시 반환). */
    static void onResponse(Context context, Intent intent) {
        if (context == null || intent == null) return;
        final String uri;
        final int errorCode;
        final String filePath;
        try {
            uri = intent.getStringExtra(EXTRA_PREFIX + "SERVICE_URI");
            errorCode = intent.getIntExtra(EXTRA_PREFIX + "ERROR_CODE", -1);
            filePath = intent.getStringExtra(EXTRA_PREFIX + "FILE_PATH_URI");
        } catch (RuntimeException bad) {
            return;
        }
        if (!isRouteUri(uri)) return;
        if (errorCode != 200) {
            String msg = "skip uri=" + uri + " code=" + errorCode;
            lastReport = msg;
            Log.i(TAG, msg);
            return;
        }
        if (filePath == null || filePath.isEmpty()) {
            String msg = "skip uri=" + uri + " no_path";
            lastReport = msg;
            Log.i(TAG, msg);
            return;
        }
        long now = SystemClock.elapsedRealtime();
        if (lastAt != 0 && now - lastAt < DEBOUNCE_MS) return;
        if (!BUSY.compareAndSet(false, true)) return;
        lastAt = now;

        final Context app = context.getApplicationContext();
        worker().execute(new Runnable() {
            @Override public void run() {
                try {
                    String report = readAndAccept(app, uri, filePath);
                    lastReport = report;
                    Log.i(TAG, report);
                } catch (Throwable t) {
                    String msg = "err uri=" + uri + " ex=" + t.getClass().getSimpleName();
                    lastReport = msg;
                    Log.w(TAG, msg);
                } finally {
                    BUSY.set(false);
                }
            }
        });
    }

    /** 테스트·에뮬레이터 주입용: 파싱된 바이트를 직접 등록한다. */
    static ParseResult injectBytesForTest(String uri, byte[] raw) {
        ParseResult pr = parse(uri, raw);
        lastReport = pr.summary;
        if (pr.ok && pr.candidates != null && pr.candidates.length > 0) {
            storeCandidates(pr.candidates, SystemClock.elapsedRealtime());
        }
        return pr;
    }

    static void onGuidanceEnded() {
        boolean changed;
        synchronized (LOCK) {
            changed = (waiting != null || active != null);
            waiting = null;
            waitingAt = 0;
            active = null;
            activeSeq = 0;
        }
        if (changed) notifyListeners();
    }

    private static void storeCandidates(Candidate[] list, long nowMs) {
        synchronized (LOCK) {
            waiting = list;
            waitingAt = nowMs;
            active = null;
            activeSeq = ++seqGen;
        }
        notifyListeners();
    }

    /**
     * 현재 순정 목적지(위도·경도·남은 거리 m·남은 분)와 가장 잘 맞는 커넥티드 후보를 반환한다.
     * 이미 매칭된 활성 후보가 있고 같은 목적지(500m 이내)면 그대로 재사용한다.
     */
    static ActiveRoute resolveForDestination(double destLat, double destLon, int stockTotalMeters, int stockRemainMin) {
        return resolveForDestination(destLat, destLon, stockTotalMeters, stockRemainMin, SystemClock.elapsedRealtime());
    }

    static ActiveRoute resolveForDestination(double destLat, double destLon, int stockTotalMeters, int stockRemainMin, long nowMs) {
        if (Double.isNaN(destLat) || Double.isNaN(destLon)) return null;
        synchronized (LOCK) {
            if (waiting != null && waitingAt > 0 && nowMs - waitingAt > CANDIDATE_TTL_MS) {
                waiting = null;
                waitingAt = 0;
            }
            if (active != null) {
                double d = haversineMeters(active.candidate.toLat, active.candidate.toLon, destLat, destLon);
                if (d <= 500.0) return active;
                active = null;
            }
            if (waiting == null || waiting.length == 0) return null;
            int best = matchCandidate(waiting, destLon, destLat, stockTotalMeters, stockRemainMin);
            if (best < 0) return null;
            Candidate chosen = waiting[best];
            boolean uncertain = isUncertain(waiting, best, stockTotalMeters);
            active = new ActiveRoute(activeSeq, best, waiting.length, uncertain, chosen);
            waiting = null;
            waitingAt = 0;
            return active;
        }
    }

    static ActiveRoute peekActive() {
        synchronized (LOCK) { return active; }
    }

    /** 목적지 500m 이내 후보 중 거리·시간 오차가 가장 작은 인덱스(없으면 -1). */
    static int matchCandidate(Candidate[] list, double destLon, double destLat, int metres, int minutes) {
        if (list == null || list.length == 0) return -1;
        int selected = -1;
        double best = Double.POSITIVE_INFINITY;
        for (int k = 0; k < list.length; k++) {
            Candidate c = list[k];
            if (c == null) continue;
            if (haversineMeters(c.toLat, c.toLon, destLat, destLon) > 500.0) continue;
            double diff = (metres <= 0 || c.metres <= 0) ? 0.0 : Math.abs((double) c.metres - metres);
            if (minutes > 0 && c.seconds > 0) {
                diff += Math.min(200.0, Math.abs(c.seconds / 60.0 - minutes) * 10.0);
            }
            if (diff < best) {
                best = diff;
                selected = k;
            }
        }
        return selected;
    }

    private static boolean isUncertain(Candidate[] list, int bestIdx, int metres) {
        if (list.length <= 1) return false;
        Candidate chosen = list[bestIdx];
        boolean u = metres < 1
            || Math.abs((long) chosen.metres - metres) > Math.max(150.0, metres * 0.015);
        for (int i = 0; i < list.length; i++) {
            if (i == bestIdx || list[i] == null) continue;
            if (Math.abs((long) list[i].metres - metres) <= Math.abs((long) chosen.metres - metres) + 5) {
                u = true;
            }
        }
        return u;
    }

    static double haversineMeters(double lat1, double lon1, double lat2, double lon2) {
        double r = 6371000.0;
        double dLat = Math.toRadians(lat2 - lat1);
        double dLon = Math.toRadians(lon2 - lon1);
        double a = Math.sin(dLat * 0.5) * Math.sin(dLat * 0.5)
            + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
            * Math.sin(dLon * 0.5) * Math.sin(dLon * 0.5);
        return 2.0 * r * Math.atan2(Math.sqrt(a), Math.sqrt(Math.max(0.0, 1.0 - a)));
    }

    private static String readAndAccept(Context app, String uri, String rawPath) {
        String path = rawPath;
        if (path.startsWith("file://")) {
            path = android.net.Uri.parse(path).getPath();
        }
        if (path == null || path.length() > 512 || !path.startsWith("/") || path.contains("..")) {
            return "file_reject uri=" + uri + " why=bad_path";
        }
        File supplied = new File(path);
        File file;
        File root;
        try {
            file = supplied.getCanonicalFile();
            root = new File(app.getPackageManager().getApplicationInfo(TELEMATICS_PKG, 0).dataDir).getCanonicalFile();
        } catch (Exception e) {
            return "file_reject uri=" + uri + " why=pkg_or_canon";
        }
        if (!file.getPath().startsWith(root.getPath() + "/")
                || !file.getName().equals(supplied.getName())
                || !file.getName().toLowerCase(Locale.US).contains("_res")) {
            return "file_reject uri=" + uri + " why=outside_or_name";
        }
        if (!file.isFile()) return "file_reject uri=" + uri + " why=not_file";
        if (!file.canRead()) return "file_reject uri=" + uri + " why=permission";
        long len = file.length();
        if (len < MIN_BYTES || len > MAX_BYTES) {
            return "file_reject uri=" + uri + " why=size bytes=" + len;
        }
        byte[] bytes = new byte[(int) len];
        DataInputStream in = null;
        try {
            in = new DataInputStream(new FileInputStream(file));
            in.readFully(bytes);
            if (in.read() != -1) {
                return "file_reject uri=" + uri + " why=grew";
            }
        } catch (IOException e) {
            Arrays.fill(bytes, (byte) 0);
            return "file_reject uri=" + uri + " why=io";
        } finally {
            if (in != null) {
                try { in.close(); } catch (IOException ignored) {}
            }
        }
        ParseResult pr = parse(uri, bytes);
        if (pr.ok && pr.candidates != null && pr.candidates.length > 0) {
            storeCandidates(pr.candidates, SystemClock.elapsedRealtime());
        }
        return pr.summary;
    }

    // ---- 순수 MGR07 v12 바이트 파서 (안드로이드 의존 없음, PC JVM 단위 테스트 가능) ----

    static ParseResult parse(String uri, byte[] raw) {
        String tagUri = uri == null ? "?" : uri;
        if (raw == null || raw.length < MIN_BYTES || raw.length > MAX_BYTES) {
            int n = raw == null ? -1 : raw.length;
            return new ParseResult(false, "diff uri=" + tagUri + " bytes=" + n + " why=size", null, 0);
        }
        byte[] body = null;
        try {
            int len = raw.length;
            int frameLen = word(raw, 0);
            boolean frameOk = (frameLen == len - 4);
            int ver = raw[4] & 0xff;
            int status = raw[5] & 0xff;
            int mgrAt = -1;
            int limit = Math.min(2048, len - 5);
            for (int i = 6; i <= limit; i++) {
                if (raw[i] == 'M' && raw[i + 1] == 'G' && raw[i + 2] == 'R'
                        && raw[i + 3] == '0' && raw[i + 4] == '7') {
                    if (mgrAt >= 0) {
                        return new ParseResult(false,
                            "diff uri=" + tagUri + " bytes=" + len + " ver=" + ver + " st=" + status + " why=ambiguous_mgr07",
                            null, 0);
                    }
                    mgrAt = i;
                }
            }
            if (!frameOk || ver != 12 || status != 0 || mgrAt < 0) {
                String why = !frameOk ? "frame_size" : (ver != 12 || status != 0) ? "ver_or_status" : "missing_mgr07";
                return new ParseResult(false,
                    "diff uri=" + tagUri + " bytes=" + len + " frameOk=" + frameOk
                        + " ver=" + ver + " st=" + status + " mgrAt=" + mgrAt + " why=" + why,
                    null, 0);
            }
            body = Arrays.copyOfRange(raw, mgrAt, len);
            if (body.length < 60) {
                return new ParseResult(false,
                    "diff uri=" + tagUri + " bytes=" + len + " ver=12 st=0 mgrAt=" + mgrAt + " why=short_body",
                    null, 0);
            }
            int count = body[16] & 0xff;
            if (count < 1 || count > 4) {
                return new ParseResult(false,
                    "diff uri=" + tagUri + " bytes=" + len + " ver=12 st=0 cand=" + count + " why=route_count",
                    null, 0);
            }
            int p = sized(body, 51, body.length, 0);
            Candidate[] out = new Candidate[count];
            StringBuilder sb = new StringBuilder();
            sb.append("ok uri=").append(tagUri)
              .append(" bytes=").append(len)
              .append(" ver=12 st=0 cand=").append(count).append(" [");
            int totalLinks = 0;
            for (int c = 0; c < count; c++) {
                int end = sized(body, p, body.length, 106);
                Candidate cand = parseCandidate(body, p + 4, end);
                out[c] = cand;
                if (c > 0) sb.append("; ");
                sb.append("c").append(c)
                  .append(":m=").append(cand.metres)
                  .append(",s=").append(cand.seconds)
                  .append(",off=").append(cand.pointOffset)
                  .append(",links=").append(cand.ids.length);
                totalLinks += cand.ids.length;
                p = end;
            }
            if (p != body.length) {
                throw new IOException("trailing_body");
            }
            sb.append("]");
            return new ParseResult(true, sb.toString(), out, totalLinks);
        } catch (IOException fail) {
            return new ParseResult(false,
                "diff uri=" + tagUri + " bytes=" + raw.length + " why=" + fail.getMessage(),
                null, 0);
        } finally {
            Arrays.fill(raw, (byte) 0);
            if (body != null) Arrays.fill(body, (byte) 0);
        }
    }

    private static Candidate parseCandidate(byte[] b, int offset, int end) throws IOException {
        int start = offset + 21;
        int via = sized(b, start, end, 15);
        int stops = word(b, via);
        if (stops != 0) throw new IOException("stops_" + stops);
        int destination = via + 4;
        int after = sized(b, destination, end, 14);
        int pointOffset = -1;
        if (after >= 8) {
            int dyn = 37 + (b[after - 8] & 0xff);
            if (dyn >= 37 && dyn <= 292 && after <= end - dyn - 52 && word(b, after + dyn) == 2) {
                pointOffset = dyn;
            }
        }
        if (pointOffset < 0) {
            boolean base = after <= end - 51 - 52 && word(b, after + 51) == 2;
            boolean extended = after <= end - 57 - 52 && word(b, after + 57) == 2;
            if (base == extended) throw new IOException("point_count");
            pointOffset = extended ? 57 : 51;
        }
        int points = after + pointOffset;
        double[] from = readKoreaPoint(b, points + 4);
        double[] to = readKoreaPoint(b, points + 24);
        int metres = word(b, points - 24);
        int seconds = word(b, points - 20);
        int p = points + 48;
        int n = word(b, p);
        p += 4;
        if (n <= 0 || n > 12000 || n > (end - p) / 22) throw new IOException("link_count");
        if (word(b, points + 36) != n - 1) throw new IOException("last_pos");
        int[] ids = new int[n];
        int[] time = new int[n];
        int sum = 0;
        for (int i = 0; i < n; i++) {
            if (p > end - 22) throw new IOException("short_link");
            if (word(b, p) != 0) throw new IOException("ns64");
            int id = word(b, p + 4);
            if (id <= 0 || b[p + 8] != 0) throw new IOException("directed_id");
            ids[i] = id;
            int t = ((b[p + 9] & 0xff) << 8) | (b[p + 10] & 0xff);
            time[i] = t;
            sum += t;
            int colorsHere = b[p + 12] & 0xff;
            p += 13 + colorsHere;
            if (p >= end) throw new IOException("color_spans");
            int speedCount = b[p++] & 0xff;
            p += speedCount * 11 + 8;
            if (p > end) throw new IOException("speed_spans");
        }
        int trailer = end - p;
        if (trailer < 0 || trailer > 8192) throw new IOException("trailer");
        return new Candidate(ids, time, metres, seconds, pointOffset, sum, from[0], from[1], to[0], to[1]);
    }

    private static double[] readKoreaPoint(byte[] b, int p) throws IOException {
        double lon = word(b, p) / 360000.0;
        double lat = word(b, p + 4) / 360000.0;
        if (!(lon > 123.0 && lon < 133.0 && lat > 31.0 && lat < 40.0)) {
            throw new IOException("projection");
        }
        return new double[] { lon, lat };
    }

    private static int word(byte[] b, int p) throws IOException {
        if (p < 0 || p > b.length - 4) throw new IOException("short_field");
        return (b[p] << 24) | ((b[p + 1] & 0xff) << 16) | ((b[p + 2] & 0xff) << 8) | (b[p + 3] & 0xff);
    }

    private static int sized(byte[] b, int p, int end, int min) throws IOException {
        if (p < 0 || p > end - 4) throw new IOException("boundary");
        int n = word(b, p);
        if (n < min || n > end - p - 4) throw new IOException("section_size");
        return p + 4 + n;
    }
}
