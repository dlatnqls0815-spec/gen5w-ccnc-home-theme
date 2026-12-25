package io.github.k8home;

import android.content.Context;
import android.util.Log;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.zip.CRC32;

/**
 * 2층 안전망: 상용 지도 DB 없이 차주 본인의 주행 기록만으로
 * "순정 영구 도로 번호(Permanent Link ID) → (위도, 경도, 진행 방위)" 대응표를 자동 학습한다.
 *
 * - 배포본에 상용 지도/색인 데이터를 단 1바이트도 포함하지 않는다(저작권 안전).
 * - 저장 포맷: 16바이트/링크, 최대 32,768개(<= 512KB), 공용 /sdcard/K8Home/map2d/learned_links.dat 우선.
 * - 안드로이드 의존성을 최소화해 PC JVM 단위·통합 테스트에서도 그대로 검증 가능하다.
 */
final class RouteLinkLearner {
    private static final String TAG = "K8RouteLearn";
    private static final String FILE_NAME = "learned_links.dat";
    private static final int MAGIC = 0x4B38524C; // "K8RL"
    private static final int VERSION = 1;
    static final int MAX_ENTRIES = 32768;
    private static final int MAX_TRACK_PTS = 2400;
    private static final double MIN_STEP_M = 15.0;
    private static final double MIN_LEARN_DRIVEN_M = 400.0;
    private static final double MERGE_RADIUS_M = 120.0;
    private static final double RESET_RADIUS_M = 350.0;
    private static final double ANCHOR_SPACING_M = 250.0;
    private static final int MAX_ANCHORS = 10;
    /** count 최상위 비트: 순정 [RG][MM] P_id 직결 실측(S등급). 시간비율 추정(C등급)이 덮어쓰지 못하게 보호한다. */
    static final int FLAG_DIRECT = 0x80;
    private static final int DIRECT_SAVE_BATCH = 12;
    private static final long DIRECT_SAVE_INTERVAL_MS = 60_000L;

    static final class Entry {
        int linkId;
        int lon360k;
        int lat360k;
        short heading;   // 0..359
        byte count;      // 하위 7비트: 관측 횟수(1..127), 최상위 비트(0x80): P_id 직결 실측 여부
        byte dayStamp;   // (epochDays & 0xff)

        double lat() { return lat360k / 360000.0; }
        double lon() { return lon360k / 360000.0; }
        boolean isDirect() { return (count & FLAG_DIRECT) != 0; }
        int hitCount() { return count & 0x7f; }
    }

    /** 메모리 절약 오픈-어드레싱 해시테이블 (Dalvik GC 최소화). */
    private int[] keys;
    private int[] lon360k;
    private int[] lat360k;
    private short[] headings;
    private byte[] counts;
    private byte[] days;
    private int size;
    private int mask;
    private boolean dirty;

    private final File primaryFile;
    private final File fallbackFile;

    // 현재 주행 세션 궤적 (단일 활성 커넥티드 경로 기준)
    private int sessionSeq;
    private StockCenterRoute.Candidate sessionCand;
    private double[] trkLat = new double[128];
    private double[] trkLon = new double[128];
    private float[] trkHdg = new float[128];
    private double[] trkDist = new double[128];
    private int trkN;
    private int lastRemainM = -1;
    private double lastCommittedDistM;
    private int lastCommittedLinkIdx;

    // P_id 직결 실측 상태 (정차 중복 방지 + 배치 저장)
    private int lastDirectLinkId;
    private double lastDirectLat, lastDirectLon;
    private int directUnsaved;
    private long lastDirectSaveMs;

    private static volatile RouteLinkLearner shared;

    static synchronized RouteLinkLearner of(Context context) {
        if (shared == null) {
            File sharedFile = new File("/sdcard/K8Home/map2d", FILE_NAME);
            File appFile = context != null ? new File(new File(context.getFilesDir(), "map2d"), FILE_NAME) : null;
            shared = new RouteLinkLearner(sharedFile, appFile);
            shared.load();
        }
        return shared;
    }

    /** PC 테스트·독립 인스턴스용 생성자. */
    RouteLinkLearner(File primaryFile, File fallbackFile) {
        this.primaryFile = primaryFile;
        this.fallbackFile = fallbackFile;
        initTable(1024);
    }

    private void initTable(int cap) {
        int c = 1;
        while (c < cap) c <<= 1;
        keys = new int[c];
        lon360k = new int[c];
        lat360k = new int[c];
        headings = new short[c];
        counts = new byte[c];
        days = new byte[c];
        mask = c - 1;
        size = 0;
    }

    synchronized int size() { return size; }

    synchronized Entry get(int linkId) {
        if (linkId <= 0) return null;
        int s = mix(linkId) & mask;
        while (true) {
            int k = keys[s];
            if (k == 0) return null;
            if (k == linkId) {
                Entry e = new Entry();
                e.linkId = k;
                e.lon360k = lon360k[s];
                e.lat360k = lat360k[s];
                e.heading = headings[s];
                e.count = counts[s];
                e.dayStamp = days[s];
                return e;
            }
            s = (s + 1) & mask;
        }
    }

    synchronized void putObservation(int linkId, double lat, double lon, float headingDeg, int epochDay) {
        putObservation(linkId, lat, lon, headingDeg, epochDay, false);
    }

    synchronized void putObservation(int linkId, double lat, double lon, float headingDeg, int epochDay, boolean direct) {
        if (linkId <= 0 || !(lat > 31.0 && lat < 40.0 && lon > 123.0 && lon < 133.0)) return;
        int h = (((Math.round(headingDeg) % 360) + 360) % 360);
        int lo = (int) Math.round(lon * 360000.0);
        int la = (int) Math.round(lat * 360000.0);
        byte day = (byte) (epochDay & 0xff);
        int dirBit = direct ? FLAG_DIRECT : 0;

        if ((size + 1) * 10 >= keys.length * 7) {
            if (keys.length >= MAX_ENTRIES * 2) {
                evictOldEntries(epochDay);
            } else {
                rehash(keys.length * 2);
            }
        }
        int s = mix(linkId) & mask;
        while (true) {
            int k = keys[s];
            if (k == 0) {
                keys[s] = linkId;
                lon360k[s] = lo;
                lat360k[s] = la;
                headings[s] = (short) h;
                counts[s] = (byte) (dirBit | 1);
                days[s] = day;
                size++;
                dirty = true;
                return;
            }
            if (k == linkId) {
                boolean wasDirect = (counts[s] & FLAG_DIRECT) != 0;
                // S등급(P_id 직결 실측)은 C등급(시간비율 추정)이 절대 덮어쓰지 못하게 보호
                if (wasDirect && !direct) return;
                // C등급 추정만 있던 링크에 S등급 실측이 들어오면 즉시 정확한 실측 좌표로 교체
                if (!wasDirect && direct) {
                    lon360k[s] = lo;
                    lat360k[s] = la;
                    headings[s] = (short) h;
                    counts[s] = (byte) (FLAG_DIRECT | 1);
                    days[s] = day;
                    dirty = true;
                    return;
                }
                double oldLat = lat360k[s] / 360000.0;
                double oldLon = lon360k[s] / 360000.0;
                double distM = StockCenterRoute.haversineMeters(oldLat, oldLon, lat, lon);
                if (distM <= MERGE_RADIUS_M) {
                    int c = counts[s] & 0x7f;
                    int nextC = Math.min(127, c + 1);
                    // 가중 평균으로 좌표를 점진 보정(최대 가중 8로 최근 관측 반영 유지)
                    double w = 1.0 / Math.min(8, nextC);
                    lon360k[s] = (int) Math.round(lon360k[s] * (1.0 - w) + lo * w);
                    lat360k[s] = (int) Math.round(lat360k[s] * (1.0 - w) + la * w);
                    headings[s] = (short) blendHeading(headings[s], h, w);
                    counts[s] = (byte) (dirBit | nextC);
                    days[s] = day;
                    dirty = true;
                } else if (distM >= RESET_RADIUS_M) {
                    // 분기별 지도 업데이트로 같은 ID가 다른 도로로 바뀐 경우 깔끔히 갱신
                    lon360k[s] = lo;
                    lat360k[s] = la;
                    headings[s] = (short) h;
                    counts[s] = (byte) (dirBit | 1);
                    days[s] = day;
                    dirty = true;
                }
                return;
            }
            s = (s + 1) & mask;
        }
    }

    /**
     * S등급 직결 학습: 순정 내비 [RG][MM] P_id[<linkId>] 와 현재 GPS 를 1:1 로 즉시 기록한다.
     * 길안내 중·자유주행 모두 동작하며, 정차 중 같은 링크 반복 출력은 30m 미만 이동 시 중복 카운트하지 않는다.
     */
    synchronized boolean recordDirectLink(int linkId, int dir, double lat, double lon, float headingDeg) {
        if (linkId <= 0 || !(lat > 31.0 && lat < 40.0 && lon > 123.0 && lon < 133.0)) return false;
        if (linkId == lastDirectLinkId) {
            double moved = StockCenterRoute.haversineMeters(lastDirectLat, lastDirectLon, lat, lon);
            if (moved < 30.0) return false;
        }
        int epochDay = (int) (System.currentTimeMillis() / 86_400_000L);
        putObservation(linkId, lat, lon, headingDeg, epochDay, true);
        boolean isNewLink = (linkId != lastDirectLinkId);
        lastDirectLinkId = linkId;
        lastDirectLat = lat;
        lastDirectLon = lon;
        if (isNewLink) directUnsaved++;
        long now = System.currentTimeMillis();
        if (dirty && (directUnsaved >= DIRECT_SAVE_BATCH
                || (directUnsaved > 0 && now - lastDirectSaveMs >= DIRECT_SAVE_INTERVAL_MS))) {
            saveQuietly();
            directUnsaved = 0;
            lastDirectSaveMs = now;
        }
        return true;
    }

    private void rehash(int newCap) {
        int[] ok = keys, olo = lon360k, ola = lat360k;
        short[] oh = headings;
        byte[] oc = counts, od = days;
        initTable(newCap);
        for (int i = 0; i < ok.length; i++) {
            int k = ok[i];
            if (k == 0) continue;
            int s = mix(k) & mask;
            while (keys[s] != 0) s = (s + 1) & mask;
            keys[s] = k;
            lon360k[s] = olo[i];
            lat360k[s] = ola[i];
            headings[s] = oh[i];
            counts[s] = oc[i];
            days[s] = od[i];
            size++;
        }
    }

    /** 상한(MAX_ENTRIES) 도달 시 오래되고 관측 횟수가 적은 항목 절반 정리. */
    private void evictOldEntries(int nowDay) {
        int[] ok = keys, olo = lon360k, ola = lat360k;
        short[] oh = headings;
        byte[] oc = counts, od = days;
        initTable(keys.length);
        int today = nowDay & 0xff;
        for (int i = 0; i < ok.length; i++) {
            int k = ok[i];
            if (k == 0) continue;
            int age = (today - (od[i] & 0xff)) & 0xff;
            if ((oc[i] & 0x7f) <= 1 && age > 30) continue;
            if (size >= (MAX_ENTRIES * 3) / 4 && age > 90) continue;
            int s = mix(k) & mask;
            while (keys[s] != 0) s = (s + 1) & mask;
            keys[s] = k;
            lon360k[s] = olo[i];
            lat360k[s] = ola[i];
            headings[s] = oh[i];
            counts[s] = oc[i];
            days[s] = od[i];
            size++;
        }
        dirty = true;
    }

    /** 주행 중 GPS 갱신 시 호출(가볍게 궤적만 기록, 필요 시 커밋). */
    synchronized int recordGps(StockCenterRoute.ActiveRoute active, double lat, double lon, float headingDeg, int remainMeters) {
        if (active == null || active.candidate == null || active.candidate.ids == null || active.candidate.ids.length < 2) {
            return finishSessionIfNeeded();
        }
        if (active.seq != sessionSeq) {
            int learnedPrev = finishSessionIfNeeded();
            startSession(active);
            appendPoint(lat, lon, headingDeg, remainMeters);
            return learnedPrev;
        }
        appendPoint(lat, lon, headingDeg, remainMeters);
        // 목적지 180m 이내 도착 또는 직전 커밋 이후 800m 이상 진행 시 점진 학습
        double driven = trkN > 0 ? trkDist[trkN - 1] : 0.0;
        double distToGoal = StockCenterRoute.haversineMeters(lat, lon, sessionCand.toLat, sessionCand.toLon);
        if (distToGoal <= 180.0 && driven >= MIN_LEARN_DRIVEN_M) {
            return commitCurrentSession(true);
        }
        if (driven - lastCommittedDistM >= 800.0 && remainMeters > 0) {
            return commitCurrentSession(false);
        }
        return 0;
    }

    synchronized int onGuidanceEnded() {
        int learned = finishSessionIfNeeded();
        if (dirty) {
            saveQuietly();
            directUnsaved = 0;
            lastDirectSaveMs = System.currentTimeMillis();
        }
        return learned;
    }

    private void startSession(StockCenterRoute.ActiveRoute active) {
        sessionSeq = active.seq;
        sessionCand = active.candidate;
        trkN = 0;
        lastRemainM = -1;
        lastCommittedDistM = 0.0;
        lastCommittedLinkIdx = 0;
    }

    private void appendPoint(double lat, double lon, float headingDeg, int remainMeters) {
        if (!(lat > 31.0 && lat < 40.0 && lon > 123.0 && lon < 133.0)) return;
        if (remainMeters > 0) lastRemainM = remainMeters;
        if (trkN >= MAX_TRACK_PTS) return;
        double cum = 0.0;
        if (trkN > 0) {
            double step = StockCenterRoute.haversineMeters(trkLat[trkN - 1], trkLon[trkN - 1], lat, lon);
            if (step < MIN_STEP_M || step > 500.0) return; // 정차 노이즈·GPS 튐 제외
            cum = trkDist[trkN - 1] + step;
        }
        if (trkN == trkLat.length) {
            int nc = Math.min(MAX_TRACK_PTS, trkLat.length * 2);
            trkLat = Arrays.copyOf(trkLat, nc);
            trkLon = Arrays.copyOf(trkLon, nc);
            trkHdg = Arrays.copyOf(trkHdg, nc);
            trkDist = Arrays.copyOf(trkDist, nc);
        }
        trkLat[trkN] = lat;
        trkLon[trkN] = lon;
        trkHdg[trkN] = headingDeg;
        trkDist[trkN] = cum;
        trkN++;
    }

    private int finishSessionIfNeeded() {
        int learned = 0;
        if (sessionCand != null && trkN >= 3) {
            double distToGoal = StockCenterRoute.haversineMeters(
                trkLat[trkN - 1], trkLon[trkN - 1], sessionCand.toLat, sessionCand.toLon);
            learned = commitCurrentSession(distToGoal <= 200.0);
        }
        sessionSeq = 0;
        sessionCand = null;
        trkN = 0;
        lastRemainM = -1;
        lastCommittedDistM = 0.0;
        lastCommittedLinkIdx = 0;
        return learned;
    }

    /**
     * 수집된 GPS 궤적을 커넥티드 후보의 링크 시간 비율에 정렬해 학습한다.
     * - 출발지가 후보 from 과 150m 넘게 다르면 오학습 방지를 위해 학습하지 않는다.
     * - 완주 시: 실제 주행거리 / 후보 총거리가 0.75~1.25 범위일 때 전체 링크 학습.
     * - 부분 주행 시: 순정 남은 거리 감소분과 실제 주행거리가 20% 이내 일치할 때만 앞부분 구간 학습.
     */
    private int commitCurrentSession(boolean arrived) {
        if (sessionCand == null || trkN < 3) return 0;
        double driven = trkDist[trkN - 1];
        if (driven < MIN_LEARN_DRIVEN_M || sessionCand.metres <= 0) return 0;
        double startGap = StockCenterRoute.haversineMeters(
            trkLat[0], trkLon[0], sessionCand.fromLat, sessionCand.fromLon);
        if (startGap > 150.0) return 0;

        double maxFraction;
        if (arrived) {
            double ratio = driven / sessionCand.metres;
            if (ratio < 0.75 || ratio > 1.25) return 0;
            maxFraction = 1.0;
        } else {
            if (lastRemainM <= 0 || lastRemainM >= sessionCand.metres) return 0;
            double stockProg = sessionCand.metres - lastRemainM;
            if (stockProg < MIN_LEARN_DRIVEN_M) return 0;
            double diffRatio = Math.abs(driven - stockProg) / Math.max(driven, stockProg);
            if (diffRatio > 0.20) return 0;
            maxFraction = Math.min(0.95, stockProg / sessionCand.metres);
        }

        int[] ids = sessionCand.ids;
        int[] times = sessionCand.timeSec;
        int n = ids.length;
        double totalWeight = 0.0;
        for (int i = 0; i < n; i++) totalWeight += Math.max(1, times != null && i < times.length ? times[i] : 1);
        if (totalWeight <= 0.0) return 0;

        int epochDay = (int) (System.currentTimeMillis() / 86_400_000L);
        double acc = 0.0;
        int learned = 0;
        for (int i = 0; i < n; i++) {
            double w = Math.max(1, times != null && i < times.length ? times[i] : 1);
            double midFrac = (acc + w * 0.5) / totalWeight;
            acc += w;
            if (midFrac > maxFraction) break;
            if (i < lastCommittedLinkIdx) continue; // 이미 커밋한 앞구간 중복 카운트 방지
            double targetDist = (midFrac / maxFraction) * driven;
            int ptIdx = findTrackIndexAtDist(targetDist);
            if (ptIdx >= 0) {
                putObservation(ids[i], trkLat[ptIdx], trkLon[ptIdx], trkHdg[ptIdx], epochDay, false);
                lastCommittedLinkIdx = i + 1;
                learned++;
            }
        }
        lastCommittedDistM = driven;
        if (learned > 0 && dirty) saveQuietly();
        return learned;
    }

    private int findTrackIndexAtDist(double targetM) {
        int lo = 0, hi = trkN - 1;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (trkDist[mid] < targetM) lo = mid + 1;
            else hi = mid;
        }
        return lo;
    }

    /**
     * 커넥티드 후보의 영구 링크 ID 목록 중 이미 학습된 링크들을 순서대로 뽑아
     * Map2dDestRoute 용 경유 앵커 배열 [worldX0, worldY0, hdg0, ...] 으로 반환한다.
     */
    synchronized double[] extractHintAnchors(int[] linkIds, double curX, double curY, double destX, double destY, double mpu) {
        if (linkIds == null || linkIds.length < 2 || size == 0 || mpu <= 0) return null;
        double curLat = Map2dData.latOf(curY);
        double curLon = curX / Map2dData.WORLD * 360.0 - 180.0;
        double destLat = Map2dData.latOf(destY);
        double destLon = destX / Map2dData.WORLD * 360.0 - 180.0;

        // 1) 현재 차 위치와 가장 가까운 학습 링크(이미 지난 앞쪽 링크를 건너뛰기 위해) 찾기
        int startLink = 0;
        double bestCarD = 300.0;
        for (int i = 0; i < linkIds.length; i++) {
            Entry e = get(linkIds[i]);
            if (e == null) continue;
            double d = StockCenterRoute.haversineMeters(curLat, curLon, e.lat(), e.lon());
            if (d < bestCarD) {
                bestCarD = d;
                startLink = i;
            }
        }

        // 2) startLink 이후에서 250m 이상 간격으로 최대 MAX_ANCHORS 개 선택
        double[] buf = new double[MAX_ANCHORS * 3];
        int count = 0;
        double lastLat = curLat, lastLon = curLon;
        for (int i = startLink; i < linkIds.length && count < MAX_ANCHORS; i++) {
            Entry e = get(linkIds[i]);
            if (e == null) continue;
            double elat = e.lat(), elon = e.lon();
            if (StockCenterRoute.haversineMeters(curLat, curLon, elat, elon) < 120.0) continue;
            if (StockCenterRoute.haversineMeters(destLat, destLon, elat, elon) < 120.0) continue;
            if (StockCenterRoute.haversineMeters(lastLat, lastLon, elat, elon) < ANCHOR_SPACING_M) continue;
            buf[count * 3] = Map2dData.unitX(elon);
            buf[count * 3 + 1] = Map2dData.unitY(elat);
            buf[count * 3 + 2] = e.heading;
            lastLat = elat;
            lastLon = elon;
            count++;
        }
        return count == 0 ? null : Arrays.copyOf(buf, count * 3);
    }

    // ---- 디스크 저장 / 로드 (원자적 교체 + CRC32) ----

    synchronized boolean load() {
        if (loadFile(primaryFile)) return true;
        if (fallbackFile != null && loadFile(fallbackFile)) return true;
        return false;
    }

    private boolean loadFile(File file) {
        if (file == null || !file.isFile() || file.length() < 16) return false;
        DataInputStream in = null;
        try {
            in = new DataInputStream(new BufferedInputStream(new FileInputStream(file)));
            int magic = in.readInt();
            int ver = in.readInt();
            int count = in.readInt();
            int expectedCrc = in.readInt();
            if (magic != MAGIC || ver != VERSION || count < 0 || count > MAX_ENTRIES) return false;
            byte[] payload = new byte[count * 16];
            in.readFully(payload);
            CRC32 crc = new CRC32();
            crc.update(payload);
            if ((int) crc.getValue() != expectedCrc) return false;

            initTable(Math.max(1024, count * 2));
            for (int i = 0; i < count; i++) {
                int o = i * 16;
                int id = readIntBE(payload, o);
                int lo = readIntBE(payload, o + 4);
                int la = readIntBE(payload, o + 8);
                short hd = (short) (((payload[o + 12] & 0xff) << 8) | (payload[o + 13] & 0xff));
                byte ct = payload[o + 14];
                byte dy = payload[o + 15];
                if (id <= 0) continue;
                int s = mix(id) & mask;
                while (keys[s] != 0) s = (s + 1) & mask;
                keys[s] = id;
                lon360k[s] = lo;
                lat360k[s] = la;
                headings[s] = hd;
                counts[s] = ct;
                days[s] = dy;
                size++;
            }
            dirty = false;
            return true;
        } catch (IOException | RuntimeException e) {
            return false;
        } finally {
            if (in != null) try { in.close(); } catch (IOException ignored) {}
        }
    }

    synchronized boolean save() {
        if (writeFile(primaryFile)) { dirty = false; return true; }
        if (fallbackFile != null && writeFile(fallbackFile)) { dirty = false; return true; }
        return false;
    }

    private void saveQuietly() {
        try {
            if (save()) Log.i(TAG, "saved learned links=" + size);
        } catch (Throwable ignored) {}
    }

    private boolean writeFile(File dst) {
        if (dst == null) return false;
        File dir = dst.getParentFile();
        if (dir == null) return false;
        if (!dir.isDirectory() && !dir.mkdirs()) return false;
        File tmp = new File(dir, dst.getName() + ".tmp");
        byte[] payload = new byte[size * 16];
        int p = 0;
        for (int i = 0; i < keys.length; i++) {
            int id = keys[i];
            if (id == 0) continue;
            writeIntBE(payload, p, id);
            writeIntBE(payload, p + 4, lon360k[i]);
            writeIntBE(payload, p + 8, lat360k[i]);
            payload[p + 12] = (byte) ((headings[i] >>> 8) & 0xff);
            payload[p + 13] = (byte) (headings[i] & 0xff);
            payload[p + 14] = counts[i];
            payload[p + 15] = days[i];
            p += 16;
        }
        CRC32 crc = new CRC32();
        crc.update(payload, 0, p);
        int crcVal = (int) crc.getValue();
        DataOutputStream out = null;
        try {
            out = new DataOutputStream(new BufferedOutputStream(new FileOutputStream(tmp)));
            out.writeInt(MAGIC);
            out.writeInt(VERSION);
            out.writeInt(p / 16);
            out.writeInt(crcVal);
            out.write(payload, 0, p);
            out.flush();
            out.close();
            out = null;
            if (dst.exists() && !dst.delete()) {
                // renameTo 가 덮어쓰기 지원하는 플랫폼 대비 계속 시도
            }
            if (!tmp.renameTo(dst)) return false;
            return true;
        } catch (IOException | RuntimeException e) {
            return false;
        } finally {
            if (out != null) try { out.close(); } catch (IOException ignored) {}
            if (tmp.exists()) tmp.delete();
        }
    }

    private static int mix(int x) {
        x ^= (x >>> 16);
        x *= 0x7feb352d;
        x ^= (x >>> 15);
        x *= 0x846ca68b;
        x ^= (x >>> 16);
        return x;
    }

    private static int blendHeading(int oldH, int newH, double w) {
        double diff = ((newH - oldH + 540) % 360) - 180;
        int res = (int) Math.round(oldH + diff * w);
        return ((res % 360) + 360) % 360;
    }

    private static int readIntBE(byte[] b, int o) {
        return ((b[o] & 0xff) << 24) | ((b[o + 1] & 0xff) << 16) | ((b[o + 2] & 0xff) << 8) | (b[o + 3] & 0xff);
    }

    private static void writeIntBE(byte[] b, int o, int v) {
        b[o] = (byte) (v >>> 24);
        b[o + 1] = (byte) (v >>> 16);
        b[o + 2] = (byte) (v >>> 8);
        b[o + 3] = (byte) v;
    }
}
