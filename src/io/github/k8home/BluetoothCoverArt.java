package io.github.k8home;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.FileObserver;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Base64;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Reads completed AVRCP covers using the same cache as K8 Now Playing.
 *
 * 순정 블루투스는 곡마다 폰에서 표지를 BIP 로 받아 /mnt/bt_cover_art/N/<이미지 핸들>.jpg 에 쓴다(약 1초에 걸쳐 조금씩 쓰고,
 * 같은 핸들을 몇 초 뒤 다시 받기도 하며, 삭제 타이머로 지우기도 한다 — 실차 로그 2026-11-23).
 * 표지가 가끔 안 나오던 원인과 대책(2026-11-30, GPT-6.2 Sol 검수 반영):
 *  1. 받는 중인 파일을 읽어 잘린 그림·실패가 났고, 한 번 받으면 더 찾지 않았다
 *     → 두 번 연달아 본 크기·시각이 같은 파일만 읽고, 읽은 뒤에도 그대로인지 본다. 10초 동안은 다시 쓰인 파일·새 파일도 받는다.
 *  2. 테마가 새로 뜨면(부팅·업데이트·멈춤 복구) 지금 곡 표지는 몇 분 전 파일이라 "4초 안" 조건에 걸려 다음 곡까지 안 나왔고,
 *     순정이 원본을 지우면 아예 없었다 → 곡과 확실히 맞춘 표지(줄인 JPEG)를 앱 캐시에 저장해 두고 다시 쓴다.
 *  3. 곡 정보가 나눠 오면(가수가 나중에 옴) 방금 찾은 파일을 "지난 곡 표지"로 여겨 버렸다 → 가수만 채워지면 같은 곡으로 본다.
 *  4. 같은 앨범이 이어지면 폰이 같은 핸들을 줘 새 파일이 안 생길 수 있다 → 3초 안에 새 파일이 없고 가수가 같으면
 *     앞 곡 표지를 임시로 보여 준다(저장하지 않고, 진짜 표지가 오면 바꾼다).
 *  5. A→B→A 처럼 돌아가면 표지를 다시 안 받을 수 있다 → 최근 곡 8개 표지를 메모리에 둔다(보여 준 뒤에도 새 파일은 계속 본다).
 *  6. 폰이 늦게 보내면(10초 넘게) 25초 뒤 한 번만 다시 봤다 → 확실한 표지가 없으면 60초까지 3초마다 본다.
 *  7. 읽지 못한 파일(깨진 JPEG)만 계속 다시 시도했다 → 실패한 파일 버전은 건너뛴다.
 * 폰이 표지 전송에 실패하면(0바이트, -rw------- 파일) 순정도 표지가 없다: 고칠 수 없다.
 */
final class BluetoothCoverArt {
    interface Listener {
        void changed(String image);
        /** 곡은 있는데 표지를 아직 찾는 중이면 true. 화면이 로딩 표시를 띄운다. 메인 스레드에서 부른다. */
        void searching(boolean on);
    }

    private static final String TAG = "K8HomeCover";
    private static final File[] DIRECTORIES = {
        new File("/mnt/bt_cover_art/0"), new File("/mnt/bt_cover_art/1")
    };
    private static final long POLL_MS = 120, STABLE_MS = 80, WATCH_MS = 10000, SLOW_MS = 3000, GIVE_UP_MS = 60000;
    private static final long BOOT_GIVE_UP_MS = 120000, BOOT_WINDOW_MS = 180000, RETRY_COOLDOWN_MS = 3000;
    private static final long INITIAL_WINDOW_MS = 600000, SAME_ALBUM_ACCEPT_MS = 3500;
    private static final int MEMORY = 8, SAVED = 24;
    private static final int OBSERVER_MASK =
        FileObserver.CLOSE_WRITE | FileObserver.ATTRIB | FileObserver.MOVED_TO;
    /** 로딩 표시는 이만큼만. 표지를 안 보내는 폰·앱도 있어 60초 내내 띄우지 않는다(찾기는 60초까지 계속). */
    private static final long SEARCHING_MS = 25000;   // 12초면 블루투스 표지 파일(최대 60초 탐색) 도착 전에 쉬머가 꺼졌다
    private boolean searching;
    private static final String PREFIX = "data:image/jpeg;base64,";
    /** 곡 → {파일 키, 그림}. 확실히 맞춘 표지만. 세 화면(홈·하단바·모서리)이 같이 쓰고 메인 스레드에서만 만진다. */
    private static final LinkedHashMap<String, String[]> recent = new LinkedHashMap<String, String[]>(16, 0.75f, true);
    private static final Object INIT = new Object(), IO = new Object();   // 초기화와 디스크 I/O 잠금을 나눈다(메인이 I/O 를 기다리지 않게)
    private static final Object ACTIVE_LOCK = new Object();
    private static final Set<BluetoothCoverArt> activeInstances = new HashSet<BluetoothCoverArt>();
    private static final FileObserver[] observers = new FileObserver[DIRECTORIES.length];
    private static volatile long lastObserverCheckAt;
    private static volatile boolean everHadBtTrack;
    private static Context app;
    private static File savedDir;   // 일꾼·저장 스레드에서만 정한다(getCacheDir 는 디스크를 만짐)
    private static Handler saver;   // 저장은 한 줄로(먼저 맡긴 것이 먼저)
    /** 파일 버전(경로:크기:시각) → 인코딩한 그림. 세 화면이 같은 파일을 따로 인코딩하지 않게(랙 검토 2026-11-30). */
    private static final LinkedHashMap<String, String> encoded = new LinkedHashMap<String, String>(8, 0.75f, true);
    /** 확정된 표지 파일 경로 → 가수: 빠른 연속 넘김(A→B→C→D) 때 다른 가수 곡의 직전 핸들 파일을 훔치지 않게(실차 2026-11-30). */
    private static final LinkedHashMap<String, String> pathArtist = new LinkedHashMap<String, String>(24, 0.75f, true);
    /** 곡 → 저장한 그림의 해시: 같은 곡·같은 그림은 다시 쓰지 않는다. IO 잠금 안에서만. */
    private static final Map<String, Integer> savedHash = new java.util.HashMap<String, Integer>();

    static void trimMemory(int level) {
        final int keep = level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW ? 1 : 3;
        synchronized (encoded) {
            java.util.Iterator<Map.Entry<String, String>> it = encoded.entrySet().iterator();
            while (encoded.size() > keep && it.hasNext()) { it.next(); it.remove(); }
        }
        new Handler(Looper.getMainLooper()).post(new Runnable() {
            @Override public void run() {
                java.util.Iterator<Map.Entry<String, String[]>> it = recent.entrySet().iterator();
                while (recent.size() > keep && it.hasNext()) { it.next(); it.remove(); }
            }
        });
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Handler worker;
    private final Listener listener;
    private String track = "";
    private String shownKey = "";   // 메인 스레드에서만
    private String shownImage = "";
    private boolean hadBtTrack;
    private boolean currentTrackColdBoot;
    private long currentTrackEarliest;
    private long lastRetryAt;
    private volatile int generation;
    private volatile String pendingPath = "";
    private Runnable activeScan;    // ACTIVE_LOCK 안에서만
    private int activeRequest;      // ACTIVE_LOCK 안에서만
    private boolean poked;          // ACTIVE_LOCK 안에서만
    private String confirmedKey = "", confirmedImage = "";   // 마지막으로 곡과 확실히 맞춘 표지(빨리 넘겨 화면이 비어도 남음)
    /** 최근 건너뛴 곡들의 파일 키(최대 4개): 빠른 연속 넘김에서 2~3곡 전 파일이 다시 잡히는 것을 막는다. */
    private final java.util.ArrayDeque<String> recentSkipKeys = new java.util.ArrayDeque<String>();
    private final Runnable stopSearching = new Runnable() {
        @Override public void run() { setSearching(false); }
    };

    BluetoothCoverArt(Context context, Listener listener) {
        this.listener = listener;
        synchronized (INIT) {
            if (app == null) {
                app = context.getApplicationContext();
                saver = new Handler(CoverWork.saveLooper());
                startObserversLocked();
            }
        }
        worker = new Handler(CoverWork.fetchLooper());
    }

    void setTrack(String nextTrack) {
        setTrack(nextTrack, 0);
    }

    /** notBefore: optional lower bound for the first track after becoming visible. */
    void setTrack(final String nextTrack, long notBefore) {
        boolean retryWithNotBefore = false;
        if (track.equals(nextTrack)) {
            // 다른 화면(하단바↔홈)이 같은 곡의 표지를 방금 찾아 recent 에 넣었으면 즉시 반영한다(2026-11-30).
            if (!nextTrack.isEmpty() && shownImage.isEmpty()) {
                String[] hit = recent.get(nextTrack);
                if (hit != null) {
                    ++generation;
                    pendingPath = "";
                    clearActiveScan();
                    worker.removeCallbacksAndMessages(null);
                    confirmedKey = hit[0];
                    confirmedImage = hit[1];
                    show(hit[0], hit[1]);
                    return;
                }
                long nowMono = SystemClock.elapsedRealtime();
                if (!searching && (notBefore > 0 || nowMono - lastRetryAt >= RETRY_COOLDOWN_MS)) {
                    lastRetryAt = nowMono;
                    retryWithNotBefore = true;
                } else {
                    return;
                }
            } else {
                return;
            }
        }
        final String previousTrack = track;
        track = nextTrack;
        final int request = ++generation;
        final String interruptedPath = pendingPath;
        pendingPath = "";
        clearActiveScan();
        worker.removeCallbacksAndMessages(null);
        main.removeCallbacks(stopSearching);
        // 소스만 블루투스로 바뀐 순간의 임시 제목(StockMedia.modeSource, 가수 없음)은 곡이 아니다: 폴링·캐시 저장하지 않고 바로 끝낸다.
        final boolean placeholder = !nextTrack.isEmpty() && artist(nextTrack).isEmpty() && "블루투스 오디오".equals(title(nextTrack));
        if (nextTrack.isEmpty() || placeholder) {
            currentTrackColdBoot = false;
            currentTrackEarliest = 0L;
            setSearching(false);
            show("", "");
            return;
        }
        final boolean sameTitleFill = !retryWithNotBefore && title(previousTrack).equals(title(nextTrack)) && artist(previousTrack).isEmpty();
        // 1.0.176: 다른 화면(CornerService/NavBarService)이 static everHadBtTrack 을 먼저 소모하거나
        // 부팅 직후 제목→제목+가수 분할 방송(sameTitleFill)으로 coldFirstTrack·earliest 가 날아가던 문제 수정.
        final boolean bootPhase = SystemClock.elapsedRealtime() < BOOT_WINDOW_MS;
        final boolean coldFirstTrack = (!hadBtTrack && previousTrack.isEmpty())
            || (sameTitleFill && currentTrackColdBoot)
            || (retryWithNotBefore && (currentTrackColdBoot || bootPhase))
            || (bootPhase && previousTrack.isEmpty());
        hadBtTrack = true;
        everHadBtTrack = true;
        currentTrackColdBoot = coldFirstTrack;
        ensureObserversAsync();
        final String previousKey = shownKey.isEmpty() || shownKey.startsWith("saved:") ? confirmedKey : shownKey;
        final boolean filledIn = !shownImage.isEmpty() && shownImage.equals(confirmedImage) && sameTitleFill;   // 3. 가수만 나중에 옴: 같은 곡
        final String[] hit = recent.get(nextTrack);
        boolean confirmedNow = false;
        if (filledIn) {
            remember(nextTrack, shownKey, shownImage);
            save(nextTrack, shownImage);   // 가수까지 채워진 완전한 키도 디스크 캐시에 저장
            confirmedKey = shownKey;
            confirmedImage = shownImage;
            confirmedNow = true;
            setSearching(false);
        } else if (hit != null) {
            confirmedKey = hit[0];
            confirmedImage = hit[1];
            show(hit[0], hit[1]);   // 5. 보여 주고 아래에서 새 파일은 계속 본다
            confirmedNow = true;
        } else {
            // 로딩 표시를 먼저 켜고 표지를 지워야 기본 아이콘이 1프레임 깜빡이지 않는다(2026-11-30).
            setSearching(true);
            show("", "");
            main.postDelayed(stopSearching, SEARCHING_MS);
        }
        if (confirmedNow) return;
        // 앞 곡 파일은 이 곡 표지로 잡지 않는다(3 의 경우는 앞 곡 파일이 곧 이 곡 파일이라 예외). 최근 4곡 키를 기억.
        if (!filledIn && !sameTitleFill && !retryWithNotBefore) {
            addSkipKey(previousKey);
            addSkipKey(confirmedKey);
        }
        final Set<String> skipKeys = filledIn || sameTitleFill
            ? java.util.Collections.<String>emptySet()
            : new HashSet<String>(recentSkipKeys);
        final String trackArtist = artist(nextTrack);
        final long now = System.currentTimeMillis();
        // The head unit reports file modification times at one-second resolution.
        // 첫 BT 트랙·타 소스(멜론·라디오 등)에서 BT 전환·부팅 재시도 시에도 이미 내려온 표지(10분 안)를 놓치지 않는다.
        // sameTitleFill(제목만 먼저 → 가수 뒤늦게 도착)에서는 앞선 넓은 탐색 창(currentTrackEarliest)을 유지한다(1.0.176).
        final long prevEarliest = currentTrackEarliest;
        final long earliest = notBefore > 0
            ? Math.min(notBefore, now - 4000)
            : (previousTrack.isEmpty() || retryWithNotBefore || coldFirstTrack)
                ? now - INITIAL_WINDOW_MS
                : sameTitleFill
                    ? (prevEarliest > 0 ? Math.min(prevEarliest, now - 4000) : now - 4000)
                    : now / 1000 * 1000 - 2000;   // 표지가 곡 정보보다 조금 먼저 오는 폰도 받는다(앞 곡 파일은 skipKeys 로 뺀다)
        currentTrackEarliest = earliest;
        final long giveUpMs = (coldFirstTrack || bootPhase) ? BOOT_GIVE_UP_MS : GIVE_UP_MS;
        final String skipPath = sameTitleFill || retryWithNotBefore ? "" : interruptedPath;
        final long startedAt = SystemClock.elapsedRealtime();
        final Runnable scan = new Runnable() {
            private boolean triedSaved;
            private boolean done;
            private String pendingKey = "";
            private int pendingStableCount;
            private final Set<String> bad = new HashSet<String>();

            @Override public void run() {
                if (done || generation != request) return;   // 이미 다른 곡: 지난 반복은 여기서 끝난다
                synchronized (ACTIVE_LOCK) {
                    if (activeScan != this || activeRequest != request) return;
                    poked = false;
                }
                final long elapsed = SystemClock.elapsedRealtime() - startedAt;
                if (elapsed >= giveUpMs) {
                    done = true;
                    finishActiveScan(request);
                    Log.i(TAG, "no cover after " + (giveUpMs / 1000) + "s (boot="
                        + (SystemClock.elapsedRealtime() / 1000) + "s cold=" + coldFirstTrack
                        + "): " + coverDirSummary());
                    return;
                }
                if (elapsed >= 3000L && observersMissing()) ensureObservers();
                String image = "", key = "";
                boolean allowSameArtistReuse = elapsed >= SAME_ALBUM_ACCEPT_MS && !trackArtist.isEmpty();
                // 콜드 부팅 직후 첫 BT 곡 또는 미동기화 RTC(<2020년)일 때만 mtime 제한 완화; 소스 전환 시 이전 주행 파일 오매칭 차단
                final boolean relaxedFallback = (coldFirstTrack || now < 1577836800000L) && elapsed >= 1500L;
                long effectiveEarliest = relaxedFallback ? 0L : earliest;
                boolean[] reusedFlag = new boolean[1];
                File cover = newestCover(effectiveEarliest, now, trackArtist, skipPath, skipKeys, bad, allowSameArtistReuse, reusedFlag);
                boolean usedSameArtistFallback = reusedFlag[0];
                long coverMtime = cover != null ? cover.lastModified() : 0L;
                if (generation != request) return;
                if (cover == null) {
                    pendingKey = "";
                    pendingStableCount = 0;
                } else {
                    String seen = key(cover);
                    pendingPath = cover.getPath();
                    if (seen.equals(pendingKey)) {
                        pendingStableCount++;
                    } else {
                        pendingStableCount = 0;
                    }
                    boolean complete = cover.canRead() && cover.length() > 0 && hasCompleteImage(cover);
                    boolean stableFallback = !complete && cover.canRead() && cover.length() > 0 && pendingStableCount >= 2;
                    if (complete || stableFallback) {
                        // 완료 마커(JPEG EOI / PNG IEND / WebP)가 있으면 즉시, 없으면 2회 연속 안정화 뒤 디코딩 폴백.
                        image = encodeShared(cover, seen);
                        String afterKey = key(cover);
                        if (image.isEmpty() || !afterKey.equals(seen)) {
                            // 읽는 사이 바뀌었으면 다음에 다시, 그대로인데 못 읽었으면 깨진 파일
                            if (elapsed >= WATCH_MS && afterKey.equals(seen)) {
                                bad.add(seen);
                                Log.w(TAG, "bad cover " + seen);
                            }
                            pendingKey = afterKey.equals(seen) ? "" : seen;
                            pendingStableCount = 0;
                            image = "";
                        } else {
                            if (generation != request) return;
                            pendingPath = "";
                            pendingKey = "";
                            pendingStableCount = 0;
                            key = seen;
                            rememberPathArtist(cover.getPath(), trackArtist);
                        }
                    } else {
                        // 부분 쓰기(완료 마커 없음) 또는 전송 중: STABLE_MS 뒤 재확인
                        pendingKey = seen;
                    }
                }
                if (image.isEmpty() && !triedSaved) {
                    triedSaved = true;
                    image = loadSaved(nextTrack);
                    if (!image.isEmpty()) key = "saved:" + nextTrack.hashCode();
                }
                if (!image.isEmpty()) {
                    done = true;
                    finishActiveScan(request);
                    final String showImage = image, showKey = key;
                    // 1.0.178 (GPT+Claude+Gemini 합동): 기존 !relaxedFallback 조건이 부팅 첫 곡 표지 저장까지 막았음.
                    // 임시 같은-가수 재사용(usedSameArtistFallback)과 이미 저장된 캐시(saved:)만 제외하고,
                    // 콜드 부팅 중 찾은 신선한 BIP 파일(10분 이내 또는 미동기화 RTC)은 디스크에 저장해 다음 재부팅 즉시 복원한다.
                    final boolean freshForPersist = !relaxedFallback
                        || now < 1577836800000L
                        || (coverMtime > 0L && Math.abs(now - coverMtime) <= INITIAL_WINDOW_MS);
                    final boolean persistToDisk = !showKey.startsWith("saved:") && !usedSameArtistFallback && freshForPersist;
                    main.post(new Runnable() {
                        @Override public void run() {
                            if (generation != request) return;
                            Log.i(TAG, "cover " + showKey + " after " + elapsed + "ms persist=" + persistToDisk);
                            confirmedKey = showKey;
                            confirmedImage = showImage;
                            remember(nextTrack, showKey, showImage);
                            show(showKey, showImage);
                            if (persistToDisk) save(nextTrack, showImage);
                        }
                    });
                    return;
                }
                long delay = !pendingKey.isEmpty() ? STABLE_MS : elapsed < WATCH_MS ? POLL_MS : SLOW_MS;
                synchronized (ACTIVE_LOCK) {
                    if (activeScan != this || activeRequest != request || generation != request) return;
                    worker.removeCallbacks(this);
                    if (poked) {
                        poked = false;
                        worker.post(this);
                    } else {
                        worker.postDelayed(this, delay);
                    }
                }
            }
        };
        startActiveScan(scan, request);
        worker.post(scan);
    }

    void close() {
        main.removeCallbacks(stopSearching);
        setTrack("");
        clearActiveScan();
        worker.removeCallbacksAndMessages(null);
    }

    private static boolean observersMissing() {
        synchronized (INIT) {
            for (int i = 0; i < DIRECTORIES.length; i++) if (observers[i] == null) return true;
            return false;
        }
    }

    private void ensureObserversAsync() {
        long now = SystemClock.elapsedRealtime();
        long minInterval = observersMissing() ? 3000L : 30000L;
        if (now - lastObserverCheckAt < minInterval) return;
        lastObserverCheckAt = now;
        worker.post(new Runnable() {
            @Override public void run() { ensureObservers(); }
        });
    }

    private static void ensureObservers() {
        synchronized (INIT) {
            for (int i = 0; i < DIRECTORIES.length; i++) {
                if (observers[i] == null) {
                    startObserversLocked();
                    return;
                }
            }
        }
    }

    private static void startObserversLocked() {
        for (int i = 0; i < DIRECTORIES.length; i++) {
            if (observers[i] != null) continue;
            final File dir = DIRECTORIES[i];
            try {
                if (!dir.isDirectory()) continue;
                FileObserver observer = new FileObserver(dir.getPath(), OBSERVER_MASK) {
                    @Override public void onEvent(int event, String path) {
                        if (path == null || (event & OBSERVER_MASK) == 0) return;
                        if (!path.toLowerCase(Locale.ROOT).endsWith(".jpg")) return;
                        pokeActiveInstances();
                    }
                };
                observer.startWatching();
                observers[i] = observer;
            } catch (RuntimeException e) {
                Log.w(TAG, "cover observer failed: " + dir, e);
            }
        }
    }

    private static void pokeActiveInstances() {
        final BluetoothCoverArt[] targets;
        synchronized (ACTIVE_LOCK) {
            if (activeInstances.isEmpty()) return;
            targets = activeInstances.toArray(new BluetoothCoverArt[activeInstances.size()]);
        }
        for (BluetoothCoverArt instance : targets) {
            instance.poke();
        }
    }

    private void startActiveScan(Runnable scan, int request) {
        synchronized (ACTIVE_LOCK) {
            activeScan = scan;
            activeRequest = request;
            poked = false;
            activeInstances.add(this);
        }
    }

    private void clearActiveScan() {
        synchronized (ACTIVE_LOCK) {
            activeScan = null;
            activeRequest = 0;
            poked = false;
            activeInstances.remove(this);
        }
    }

    private void finishActiveScan(int request) {
        synchronized (ACTIVE_LOCK) {
            if (activeRequest != request) return;
            Runnable scan = activeScan;
            activeScan = null;
            activeRequest = 0;
            poked = false;
            activeInstances.remove(this);
            if (scan != null) worker.removeCallbacks(scan);
        }
    }

    private void poke() {
        synchronized (ACTIVE_LOCK) {
            if (activeScan == null || activeRequest != generation) return;
            poked = true;
            worker.removeCallbacks(activeScan);
            worker.post(activeScan);
        }
    }

    private void addSkipKey(String k) {
        if (k == null || k.isEmpty() || k.startsWith("saved:")) return;
        recentSkipKeys.remove(k);
        recentSkipKeys.addLast(k);
        while (recentSkipKeys.size() > 4) recentSkipKeys.removeFirst();
    }

    private static void rememberPathArtist(String path, String artist) {
        if (path == null || path.isEmpty() || artist == null || artist.isEmpty()) return;
        synchronized (pathArtist) {
            pathArtist.put(path, artist);
            Iterator<Map.Entry<String, String>> it = pathArtist.entrySet().iterator();
            while (pathArtist.size() > 16 && it.hasNext()) { it.next(); it.remove(); }
        }
    }

    private static String artistForPath(String path) {
        synchronized (pathArtist) {
            String a = pathArtist.get(path);
            return a == null ? "" : a;
        }
    }

    /** JPEG EOI(마지막 256바이트), PNG IEND(마지막 32바이트), WebP RIFF/WEBP 완료 여부를 확인. */
    private static boolean hasCompleteImage(File file) {
        long len = file.length();
        if (len < 12) return false;
        java.io.RandomAccessFile raf = null;
        try {
            raf = new java.io.RandomAccessFile(file, "r");
            byte[] head = new byte[12];
            int hRead = raf.read(head);
            if (hRead < 4) return false;
            int b0 = head[0] & 0xff, b1 = head[1] & 0xff, b2 = head[2] & 0xff, b3 = head[3] & 0xff;
            if (b0 == 0x89 && b1 == 0x50 && b2 == 0x4e && b3 == 0x47) {
                int tail = (int) Math.min(32, len);
                raf.seek(len - tail);
                byte[] buf = new byte[tail];
                int read = raf.read(buf);
                for (int i = read - 4; i >= 0; i--) {
                    if (buf[i] == 0x49 && buf[i + 1] == 0x45 && buf[i + 2] == 0x4e && buf[i + 3] == 0x44) return true;
                }
                return false;
            }
            if (hRead >= 12 && b0 == 0x52 && b1 == 0x49 && b2 == 0x46 && b3 == 0x46
                    && (head[8] & 0xff) == 0x57 && (head[9] & 0xff) == 0x45
                    && (head[10] & 0xff) == 0x42 && (head[11] & 0xff) == 0x50) {
                return true;
            }
            int tail = (int) Math.min(256, len);
            raf.seek(len - tail);
            byte[] buf = new byte[tail];
            int read = raf.read(buf);
            for (int i = read - 2; i >= 0; i--) {
                if ((buf[i] & 0xff) == 0xff && (buf[i + 1] & 0xff) == 0xd9) return true;
            }
            return false;
        } catch (Exception ignored) {
            return false;
        } finally {
            try { if (raf != null) raf.close(); } catch (Exception ignored) { }
        }
    }

    private void setSearching(boolean on) {
        if (searching == on) return;
        searching = on;
        listener.searching(on);
    }

    private void show(String key, String image) {
        shownKey = key;
        if (!image.equals(shownImage)) {
            shownImage = image;
            listener.changed(image);
        }
        // 새 표지를 먼저 넘긴 뒤 searching 을 꺼야 기본 아이콘이 중간에 깜빡이지 않는다(2026-11-30).
        if (!image.isEmpty()) {
            main.removeCallbacks(stopSearching);
            setSearching(false);
        }
    }

    private static String title(String track) {
        int cut = track.indexOf('\n');
        return cut < 0 ? track : track.substring(0, cut);
    }

    private static String artist(String track) {
        int cut = track.indexOf('\n');
        return cut < 0 ? "" : track.substring(cut + 1);
    }

    /** 표지가 끝내 없을 때 원인을 보려고: 폴더마다 최신 파일 이름·크기·읽기 가능·몇 초 전. */
    private static String coverDirSummary() {
        StringBuilder out = new StringBuilder();
        long now = System.currentTimeMillis();
        int totalFiles = 0, zeroOrUnreadable = 0;
        for (File directory : DIRECTORIES) {
            File[] files = directory.listFiles();
            out.append(directory.getName()).append('=');
            if (files == null) { out.append("unreadable "); continue; }
            File newest = null;
            for (File f : files) {
                totalFiles++;
                if (f.length() <= 0 || !f.canRead()) zeroOrUnreadable++;
                if (newest == null || f.lastModified() > newest.lastModified()) newest = f;
            }
            out.append(files.length).append(" files");
            if (newest != null) out.append(" newest ").append(newest.getName()).append(' ').append(newest.length()).append('B')
                .append(newest.canRead() ? " r " : " noread ").append((now - newest.lastModified()) / 1000).append("s ago");
            out.append("; ");
        }
        if (totalFiles > 0 && zeroOrUnreadable == totalFiles) out.append("[phone_0B_noread]");
        else if (totalFiles == 0) out.append("[dir_empty_or_deleted]");
        return out.toString();
    }

    private static String key(File file) {
        return file.getPath() + ":" + file.length() + ":" + file.lastModified();
    }

    private static void remember(String track, String key, String image) {
        if (key.isEmpty() || image.isEmpty()) return;
        recent.put(track, new String[] {key, image});
        Iterator<Map.Entry<String, String[]>> it = recent.entrySet().iterator();
        while (recent.size() > MEMORY && it.hasNext()) { it.next(); it.remove(); }
    }

    /** 일꾼·저장 스레드에서. 1.0.178: 재부팅·캐시 정리에도 유지되도록 getFilesDir() 사용(구 getCacheDir 폴백 읽기). */
    private static File savedDir() {
        synchronized (INIT) {
            if (savedDir == null) {
                savedDir = new File(app.getFilesDir(), "bt-cover-v2");
                CoverWork.dropOldDir(new File(app.getCacheDir(), "bt-cover"));
            }
            return savedDir;
        }
    }

    private static File legacySavedFile(String track) {
        File primary = savedFile(track);
        return new File(new File(app.getCacheDir(), "bt-cover-v2"), primary.getName());
    }

    /** 같은 파일 버전은 한 번만 인코딩해 세 화면이 나눠 쓴다. */
    private static String encodeShared(File file, String version) {
        synchronized (encoded) {
            String done = encoded.get(version);
            if (done != null) return done;
        }
        String image = encodeCover(file);
        if (image.isEmpty() || !version.equals(key(file))) return "";
        synchronized (encoded) {
            encoded.put(version, image);
            Iterator<Map.Entry<String, String>> it = encoded.entrySet().iterator();
            while (encoded.size() > 6 && it.hasNext()) { it.next(); it.remove(); }
        }
        return image;
    }

    private static File savedFile(String track) {
        String name;
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(track.getBytes("UTF-8"));
            StringBuilder hex = new StringBuilder();
            for (int i = 0; i < 16; i++) hex.append(String.format(Locale.ROOT, "%02x", hash[i] & 0xff));
            name = hex.toString();
        } catch (Exception unavailable) {
            name = Integer.toHexString(track.hashCode()) + "-" + track.length();
        }
        return new File(savedDir(), name + ".jpg");
    }

    /** 일꾼 스레드에서. 저장된 줄인 JPEG → data URI, 없으면 "". */
    static String loadSaved(String track) {
        synchronized (IO) { return loadSavedLocked(track); }
    }

    private static String loadSavedLocked(String track) {
        File file = savedFile(track);
        if (!file.isFile() || file.length() <= 0) {
            File legacy = legacySavedFile(track);
            if (legacy.isFile() && legacy.length() > 0) file = legacy;
        }
        if (!file.isFile() || file.length() <= 0 || file.length() > 512 * 1024) return "";
        FileInputStream in = null;
        try {
            in = new FileInputStream(file);
            byte[] data = new byte[(int) file.length()];
            int at = 0;
            while (at < data.length) {
                int n = in.read(data, at, data.length - at);
                if (n < 0) return "";
                at += n;
            }
            file.setLastModified(System.currentTimeMillis());
            return PREFIX + Base64.encodeToString(data, Base64.NO_WRAP);
        } catch (Exception failed) {
            return "";
        } finally {
            try { if (in != null) in.close(); } catch (Exception ignored) { }
        }
    }

    /** 확실히 맞춘 표지를 앱 캐시에 쓴다(쓰기는 별도 스레드, 최근 SAVED 곡만 남김). */
    static void save(final String track, final String image) {
        saver.post(new Runnable() {
            @Override public void run() {
                synchronized (IO) {
                    try {
                        File savedDir = savedDir();
                        if (!savedDir.isDirectory() && !savedDir.mkdirs()) return;
                        File file = savedFile(track), temp = new File(savedDir, file.getName() + ".tmp");
                        Integer before = savedHash.get(track);
                        if (before != null && before == image.hashCode() && file.isFile()) return;   // 같은 곡·같은 그림이 디스크에 이미 있음
                        FileOutputStream out = new FileOutputStream(temp);
                        try {
                            out.write(Base64.decode(image.substring(PREFIX.length()), Base64.NO_WRAP));
                        } finally {
                            out.close();
                        }
                        boolean existed = file.exists();
                        if (existed) file.delete();
                        if (!temp.renameTo(file)) { temp.delete(); return; }
                        if (savedHash.size() > 64) savedHash.clear();
                        savedHash.put(track, image.hashCode());
                        // 1.0.142: 앨범 표지 통합 관리 목록에 이 파일을 올린다(시동 직후 제목·가수가 따로 와도 대조해 복원).
                        CoverStore.noteBluetoothSaved(track, file);
                        File[] all = existed ? null : savedDir.listFiles();   // 새 곡일 때만 오래된 것 정리
                        if (all != null && all.length > SAVED) {
                            Arrays.sort(all, new Comparator<File>() {
                                @Override public int compare(File a, File b) {
                                    long x = a.lastModified(), y = b.lastModified();
                                    return x < y ? 1 : x > y ? -1 : 0;
                                }
                            });
                            for (int i = SAVED; i < all.length; i++) all[i].delete();
                        }
                    } catch (Exception failed) {
                        Log.w(TAG, "cover cache write failed", failed);
                    }
                }
            }
        });
    }

    private static File newestCover(long earliest, long trackSetWall, String trackArtist, String skipPath,
            Set<String> skipKeys, Set<String> bad, boolean allowSameArtistReuse, boolean[] usedSameArtist) {
        File newest = null;
        File sameArtistFallback = null;
        for (File directory : DIRECTORIES) {
            File[] files = directory.listFiles();
            if (files == null) continue;
            for (File file : files) {
                long modified = file.lastModified();
                if (!file.getName().toLowerCase(Locale.ROOT).endsWith(".jpg") || file.length() <= 0
                        || !file.canRead()) {
                    continue;
                }
                String k = key(file);
                if (bad.contains(k)) continue;
                String owner = artistForPath(file.getPath());
                if (allowSameArtistReuse && !owner.isEmpty() && owner.equals(trackArtist)
                        && modified >= trackSetWall - INITIAL_WINDOW_MS
                        && (sameArtistFallback == null || modified > sameArtistFallback.lastModified())) {
                    sameArtistFallback = file;
                }
                if (modified < earliest || (newest != null && modified <= newest.lastModified())) continue;
                if (file.getPath().equals(skipPath) || skipKeys.contains(k)) continue;
                // 직전 다른 가수 곡이 확정했던 핸들 파일이 새 곡 도착 이전 시각이면 빠른 연타 중 훔치지 않는다(실차 2026-11-30).
                if (trackArtist != null && !trackArtist.isEmpty() && modified < trackSetWall - 1000) {
                    if (!owner.isEmpty() && !owner.equals(trackArtist)) continue;
                }
                newest = file;
            }
        }
        if (usedSameArtist != null && usedSameArtist.length > 0) {
            usedSameArtist[0] = (newest == null && sameArtistFallback != null);
        }
        return newest != null ? newest : sameArtistFallback;
    }

    private static String encodeCover(File file) {
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getPath(), options);
        int side = Math.max(options.outWidth, options.outHeight);
        if (options.outWidth <= 0 || options.outHeight <= 0) return "";
        options.inJustDecodeBounds = false;
        options.inSampleSize = 1;
        // 1.0.131: 예전엔 "512 넘으면 절반"이라 600px 표지가 300px 로 줄어 화면(317~360px)에서 다시 늘려 흐렸다.
        // 줄인 뒤에도 COVER_PX 이상 남을 때만 절반으로 푼다(BroadcastCoverArt 와 같은 규칙).
        while (side / (options.inSampleSize * 2) >= BroadcastCoverArt.COVER_PX) options.inSampleSize *= 2;
        // 화면에 그리는 크기(최대 약 384px)로 줄여 보낸다: 차 WebView 가 처음 그릴 때 그림을 푸는 데 96ms 걸렸다(2026-11-27).
        Bitmap decoded = BitmapFactory.decodeFile(file.getPath(), options);
        if (decoded == null) return "";
        Bitmap bitmap = decoded;
        try {
            int big = Math.max(decoded.getWidth(), decoded.getHeight());
            if (big > BroadcastCoverArt.COVER_PX) {
                float k = BroadcastCoverArt.COVER_PX / (float) big;
                bitmap = Bitmap.createScaledBitmap(decoded, Math.max(1, Math.round(decoded.getWidth() * k)),
                    Math.max(1, Math.round(decoded.getHeight() * k)), true);
                if (bitmap != decoded) { decoded.recycle(); decoded = null; }
            }
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            if (!bitmap.compress(Bitmap.CompressFormat.JPEG, BroadcastCoverArt.COVER_QUALITY, output)) return "";
            return PREFIX + Base64.encodeToString(output.toByteArray(), Base64.NO_WRAP);
        } finally {
            if (bitmap != null && !bitmap.isRecycled()) bitmap.recycle();
            if (decoded != null && !decoded.isRecycled()) decoded.recycle();
        }
    }
}
