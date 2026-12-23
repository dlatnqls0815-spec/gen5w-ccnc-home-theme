package io.github.k8home;

import android.content.Context;
import android.os.Handler;
import android.os.HandlerThread;
import android.util.Log;

import java.lang.reflect.Method;

/**
 * 차량 속도(km/h, 계기판과 같은 차속). 순정 자동차 라이브러리를 반사로 읽는다(쓰기 없음).
 * 1순위 CAN 차속 com.hkmc.bcm.BCMManager.getSpeed_KMHUnit()(2026-12-05): 순정 내비가 0.25초마다 읽는 값.
 *   실차 12-03 주행 로그 783건: 값은 늘 계기판 표시 속도의 정확히 2배(0.5km/h 단위 원시값, 내비 ClusterSpeed = 값/2,
 *   VehicleSpeed = 반올림). 그래서 /2 후 반올림하면 계기판과 같다.
 * 2순위 com.hkmc.micom.VehicleInfoManager.getVehicleSpeed()(마이컴 SYS_SPEED_M): 같은 로그에서 계기판의 약 0.94배
 *   (늘 4~7km/h 낮음 — GPS 처럼 실제 속도 쪽)이고 바뀔 때만 와서 최대 4.8초 늦었다. 예전(test121~)엔 이것을 1순위로 썼다.
 * 3순위 com.hkmc.tmu.TMUManager.getCarSpeed()(주행 중에도 0 이 찍힌 적 있음).
 * 바인더 호출은 전용 작업 스레드에서만 한다. 실패하면 -1.
 * 1.0.9: 시동 직후엔 순정 차량 서비스가 아직 안 떠서(실차 2026-12-09 로그: 같은 순간 공조·하이브리드 "service unavailable")
 *   CAN 차속도 실패할 수 있다. 예전엔 한 번 실패하면 앱이 다시 만들어질 때까지 영영 건너뛰어 2순위(마이컴, 계기판보다
 *   4~7km/h 낮고 늦게 바뀜)를 계속 썼다 → "초반엔 계기판과 다르다"(추정). 이제 실패(예외·값 없음)는 10초 뒤 다시 만든다.
 *   쓰는 값(can/micom/tmu)이 바뀔 때와 주행 중 5초마다 로그(K8VehicleSpeed)를 남긴다.
 *   나눗수 보정(검수 반영): 예전엔 30km/h 넘는 첫 순간 한 번 비교해 정했는데, 마이컴이 최대 4.8초 늦어 급감속 순간이면
 *   비율이 틀려 2배로 굳을 수 있었다. 이제 CAN·마이컴 둘 다 3초 넘게 거의 같은 속도(등속)일 때만 한 표를 세고,
 *   같은 결과 3표가 모여야 바꾼다. 정한 값은 저장해 다음 시동에도 쓰고, 주행 중 계속 확인해 틀리면 바로잡는다.
 */
final class VehicleSpeed {
    private static final String TAG = "K8VehicleSpeed";
    private static Handler worker;

    private final Context app;
    private Object bcm, micom, tmu;
    private Method bcmSpeed, micomSpeed, tmuSpeed;
    private boolean bcmFailed, micomFailed, tmuFailed;
    private long bcmFailedAt, micomFailedAt, tmuFailedAt;
    private static final long RETRY_MS = 10000L;
    private String lastSource = "";
    /** CAN 원시값 → km/h 나눗수. 실차는 2(0 = 아직 모름, 그동안 2 로 셈). */
    private int bcmScale;
    private boolean scaleLoaded;
    private static final String PREFS = "vehicle_speed";
    /** 등속 판정·투표(보정용). 0.25초마다 읽으므로 12번 = 3초. */
    private static final int STEADY_READS = 12;
    private static final int VOTES_NEEDED = 3;
    private double steadyRaw = -1;
    private int steadyCount, candidate, votes, lastVoteMicom = -1;
    private long voteAt, canBadSince;
    /**
     * 1.0.143(이슈 #19 베뉴): 나눗수를 아직 모를 때(bcmScale 0) 쓰는 임시 값(저장 안 함, 0 = 아직 모름 → 2).
     * 베뉴처럼 CAN 원시값이 곧 km/h(나눗수 1)인 차는 투표 3표가 모일 때까지(예전 기준 원시 60 = 60km/h 등속 3번,
     * 실제로 약 10분) 계기판의 절반(40→20, 60→30)이 보였다. 1.5초 등속이고 마이컴 값도 그대로면 비율로 바로 고른다.
     */
    private int provScale;
    private double provRaw = -1;
    private int provMicom = -1, provCount;
    private static final int PROV_READS = 6;

    /** 1.0.9: 진단용 — 5초마다(움직이는 동안) 표시값·원시값·나눗수·마이컴 값을 한 줄. */
    private static final long DIAG_MS = 5000L;
    private long diagAt;
    private int diagLast = -1;

    VehicleSpeed(Context context) {
        app = context.getApplicationContext();
    }

    static synchronized Handler worker() {
        if (worker == null) {
            HandlerThread thread = new HandlerThread("k8home-speed");
            thread.start();
            worker = new Handler(thread.getLooper());
        }
        return worker;
    }

    /** 작업 스레드에서만 부른다. km/h(0~300), 모르면 -1. */
    int read() {
        long now = android.os.SystemClock.uptimeMillis();
        if (!scaleLoaded) {   // 저장된 나눗수(디스크 읽기는 작업 스레드에서)
            scaleLoaded = true;
            int saved = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt("canScale", 0);
            if (saved == 1 || saved == 2) bcmScale = saved;
        }
        if (bcmFailed && now - bcmFailedAt > RETRY_MS) { bcmFailed = false; bcm = null; }
        if (micomFailed && now - micomFailedAt > RETRY_MS) { micomFailed = false; micom = null; }
        if (tmuFailed && now - tmuFailedAt > RETRY_MS) { tmuFailed = false; tmu = null; }
        int v = -1;
        String source = "can";
        double raw = readCan();
        if (raw >= 0) {
            canBadSince = 0;
            checkScale(raw, now);
            if (bcmScale == 0) guessScale(raw);
            v = valid(Math.round(raw / scale()));
        } else if (!bcmFailed && bcm != null) {
            // 예외 없이 값만 못 주는 경우(서비스 준비 전 추정)도 10초 넘으면 다시 만든다.
            if (canBadSince == 0) canBadSince = now;
            else if (now - canBadSince > RETRY_MS) { bcm = null; canBadSince = 0; }
        }
        if (v < 0) {
            source = "micom";
            v = micomRead(true);
        }
        if (v < 0 && !tmuFailed) {
            source = "tmu";
            try {
                if (tmu == null) {
                    Class<?> api = Class.forName("com.hkmc.tmu.TMUManager");
                    java.lang.reflect.Constructor<?> ctor = api.getDeclaredConstructor(Context.class);
                    ctor.setAccessible(true);
                    tmu = ctor.newInstance(app);
                    tmuSpeed = api.getMethod("getCarSpeed");
                }
                v = valid(tmuSpeed.invoke(tmu));
            } catch (Exception | LinkageError e) {
                tmuFailed = true;
                tmuFailedAt = retryAt(e);
                Log.w(TAG, "TMUManager speed unavailable: " + e);
            }
        }
        if (v < 0) source = "none";
        if ((v > 0 || diagLast > 0) && now - diagAt >= DIAG_MS) {
            diagAt = now;
            diagLast = v;
            Log.i(TAG, "speed shown=" + v + " src=" + source + " canRaw=" + raw + " scale=" + bcmScale
                + (bcmScale == 0 ? " prov=" + provScale : "") + " micom=" + micomRead(false));
        }
        if (!source.equals(lastSource)) {
            Log.i(TAG, "vehicle speed source " + lastSource + " -> " + source + " = " + v + " (raw can " + raw + ")");
            lastSource = source;
        }
        return v;
    }

    /** 실패 시각. 라이브러리 자체가 없으면(에뮬레이터) 다시 시도하지 않는다. */
    private static long retryAt(Throwable e) {
        return e instanceof ClassNotFoundException ? Long.MAX_VALUE / 2 : android.os.SystemClock.uptimeMillis();
    }

    /** BCMManager.getSpeed_KMHUnit() 원시값(0 이상), 못 읽으면 -1. */
    private double readCan() {
        if (bcmFailed) return -1;
        try {
            if (bcm == null) {
                Class<?> api = Class.forName("com.hkmc.bcm.BCMManager");
                java.lang.reflect.Constructor<?> ctor = api.getDeclaredConstructor(Context.class);
                ctor.setAccessible(true);
                bcm = ctor.newInstance(app);
                bcmSpeed = api.getMethod("getSpeed_KMHUnit");
            }
            Object value = bcmSpeed.invoke(bcm);
            if (!(value instanceof Number)) return -1;
            double raw = ((Number) value).doubleValue();
            return raw >= 0 && raw <= 640 ? raw : -1;
        } catch (Exception | LinkageError e) {
            bcmFailed = true;
            bcmFailedAt = retryAt(e);
            Log.w(TAG, "BCMManager speed unavailable: " + e);
            return -1;
        }
    }

    /**
     * 나눗수 확인(검수 반영). CAN 이 3초 넘게 거의 같고(±1km/h), 3초 전 투표 때 마이컴 값과도 거의 같을 때(둘 다 등속)만
     * 원시/마이컴 비율로 한 표: ≥1.7 → 2, ≤1.25 → 1, 그 사이는 버림. 같은 표가 3번 모이면 정하고 저장한다.
     */
    /** 진단 로그용 한 줄(작업 스레드 값을 그냥 읽는다 — 진단이라 어긋나도 무방). */
    String diagnostics() {
        return "src=" + lastSource + " scale=" + bcmScale + " prov=" + provScale;
    }

    /** 지금 쓰는 나눗수: 정한 값 → 임시 값 → 2(K8 실측). */
    private int scale() {
        return bcmScale != 0 ? bcmScale : provScale != 0 ? provScale : 2;
    }

    /**
     * 1.0.143: 나눗수를 모를 때만 부른다. CAN 이 1.5초(6번) 동안 ±5%(최소 2) 안이고 마이컴 값도 ±1 안이면(등속이라
     * 마이컴의 늦음이 비율을 흔들지 않음) 원시/마이컴 비율로 임시 나눗수를 고른다(≥1.7 → 2, ≤1.25 → 1, 그 사이는 보류).
     * 정식 값은 그대로 checkScale 투표로 정해 저장한다. 마이컴 읽기는 나눗수를 모르는 동안에만 0.25초마다.
     */
    private void guessScale(double raw) {
        if (raw < 20) { provRaw = -1; provCount = 0; return; }
        int m = micomRead(false);
        if (m < 10 || provRaw < 0 || Math.abs(raw - provRaw) > Math.max(2.0, provRaw * 0.05)
                || Math.abs(m - provMicom) > 1) {
            provRaw = raw;
            provMicom = m;
            provCount = 0;
            return;
        }
        if (++provCount < PROV_READS) return;
        provCount = 0;
        provRaw = raw;
        provMicom = m;
        double ratio = raw / m;
        int guess = ratio >= 1.7 ? 2 : ratio <= 1.25 ? 1 : 0;
        if (guess == 0 || guess == provScale) return;
        Log.i(TAG, "can speed scale provisional " + provScale + " -> " + guess + " (raw " + raw + ", micom " + m + ")");
        provScale = guess;
    }

    private void checkScale(double raw, long now) {
        // 1.0.143: 원시 60 은 K8(2배)에선 30km/h 지만 베뉴(1배)에선 60km/h 라 시내에선 거의 못 모였다 → 30(마이컴 25 이상은 아래에서 확인)
        if (raw < 30 || Math.abs(raw - steadyRaw) > 2) {   // 느리거나 속도가 바뀌는 중
            steadyRaw = raw;
            steadyCount = 0;
            return;
        }
        if (++steadyCount < STEADY_READS || now - voteAt < 3000L) return;
        voteAt = now;
        int m = micomRead(false);
        boolean micomSteady = m >= 25 && lastVoteMicom >= 0 && Math.abs(m - lastVoteMicom) <= 2;
        lastVoteMicom = m;
        if (!micomSteady) return;
        double ratio = raw / m;
        int vote = ratio >= 1.7 ? 2 : ratio <= 1.25 ? 1 : 0;
        if (vote == 0) return;
        if (vote == candidate) votes++;
        else { candidate = vote; votes = 1; }
        if (votes < VOTES_NEEDED) return;
        votes = 0;
        if (candidate == bcmScale) return;
        Log.i(TAG, "can speed scale " + bcmScale + " -> " + candidate + " (raw " + raw + ", micom " + m + ")");
        bcmScale = candidate;
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt("canScale", bcmScale).apply();
    }

    /** 마이컴 차속(SYS_SPEED_M). 못 읽으면 -1. report=false 면 실패를 기록·로그하지 않는다(진단·보정용). */
    private int micomRead(boolean report) {
        if (micomFailed) return -1;
        try {
            if (micom == null) {
                Class<?> api = Class.forName("com.hkmc.micom.VehicleInfoManager");
                java.lang.reflect.Constructor<?> ctor = api.getDeclaredConstructor(Context.class);
                ctor.setAccessible(true);
                micom = ctor.newInstance(app);
                micomSpeed = api.getMethod("getVehicleSpeed");
            }
            return valid(micomSpeed.invoke(micom));
        } catch (Exception | LinkageError e) {
            if (report || e instanceof ClassNotFoundException) {
                micomFailed = true;
                micomFailedAt = retryAt(e);
                if (report) Log.w(TAG, "VehicleInfoManager speed unavailable: " + e);
            } else {
                micom = null;
            }
            return -1;
        }
    }

    private static int valid(Object value) {
        if (!(value instanceof Number)) return -1;
        int v = ((Number) value).intValue();
        return v >= 0 && v <= 300 ? v : -1;
    }
}
