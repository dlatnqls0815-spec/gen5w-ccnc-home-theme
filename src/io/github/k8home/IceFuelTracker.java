package io.github.k8home;

/**
 * 1.0.180 (가솔린/내연기관 평균연비 수정):
 * 순정 펌웨어(automotive-service.odex / com.infobank.odex) 분석 결과:
 * - HEVManager(AVG_FCI)는 HEV/PHEV/EV 전용이며 가솔린(ICE) 차량에서는 서비스 인스턴스가 없어 실패한다.
 * - TMUManager.getEngineAverageFuelEconomy()는 상용차 QZCan 전용이라 승용 가솔린에서 늘 0.0 이다.
 * - 승용 가솔린(ICE) 차량은 tm_hscan_service(ITM_HSCANService)의:
 *     1) get10sFuelEconomy((byte)0) — CAN FCO 연료소모량 + 주행거리 기반 10초 평균 연비(km/L)
 *     2) getCurrentFuelEconomy((byte)0) — 계기판 CLU InstantFCI 기반 현재 연비(km/L)
 *     3) getOdometer((byte)0) / getStartOdometer((byte)0) — 누적·시동 시 주행거리(km)
 *     4) getDistanceEmptyInfo() — 계기판 주행 가능 거리(DTE, km)
 *   로 주행 평균연비를 산출한다(순정 DrivingInfoMgr.averageFuelEfficiency = driveDis / fuelLiters 와 동일).
 *
 * 시동 세션(startOdoKm) 단위로 거리 가중 연료소모량(Σ Δd / eff)을 누적해 가솔린 평균연비를 계산하고,
 * 신호 대기(연비 0)나 퓨얼컷(>=100) 순간에도 최근 유효 평균연비를 유지해 화면이 '–'로 비지 않게 한다.
 */
final class IceFuelTracker {
    private static final double MIN_VALID_KML = 0.5;
    private static final double MAX_VALID_KML = 99.9;
    private static final double MIN_TRIP_ACCUM_KM = 0.1;
    private static final double MAX_STEP_KM = 20.0;
    private static final long HOLD_10S_MS = 10L * 60L * 1000L;

    private static double lastStartOdo = -1;
    private static double lastOdo = -1;
    private static double tripDistKm = 0;
    private static double tripFuelLiters = 0;
    private static double lastValid10s = -1;
    private static long lastValid10sAt = 0;
    private static int lastValidDte = -1;

    private IceFuelTracker() {}

    static synchronized void reset() {
        lastStartOdo = -1;
        lastOdo = -1;
        tripDistKm = 0;
        tripFuelLiters = 0;
        lastValid10s = -1;
        lastValid10sAt = 0;
        lastValidDte = -1;
    }

    static boolean isValidKmL(double v) {
        return !Double.isNaN(v) && !Double.isInfinite(v) && v >= MIN_VALID_KML && v <= MAX_VALID_KML;
    }

    private static double round1(double v) {
        return Math.round(v * 10.0) / 10.0;
    }

    static synchronized void sample(double startOdoKm, double odoKm, double econ10sKmL, double econNowKmL,
            int dteKm, long nowMs) {
        if (dteKm > 0 && dteKm < 2500) lastValidDte = dteKm;

        boolean hasStart = startOdoKm > 0 && startOdoKm < 10_000_000;
        boolean hasOdo = odoKm > 0 && odoKm < 10_000_000;
        // 새 시동(startOdo 변경) 또는 계기판 리셋 시 누적 평균 초기화
        if (hasStart && lastStartOdo > 0 && Math.abs(startOdoKm - lastStartOdo) >= 0.5) {
            tripDistKm = 0;
            tripFuelLiters = 0;
            lastOdo = odoKm;
            lastValid10s = -1;
            lastValid10sAt = 0;
        }
        if (hasStart) lastStartOdo = startOdoKm;

        if (isValidKmL(econ10sKmL)) {
            lastValid10s = round1(econ10sKmL);
            lastValid10sAt = nowMs;
        }

        if (hasOdo) {
            if (lastOdo > 0 && odoKm < lastOdo - 0.1) {
                tripDistKm = 0;
                tripFuelLiters = 0;
            } else if (lastOdo > 0) {
                double delta = odoKm - lastOdo;
                if (delta > 0.0001 && delta <= MAX_STEP_KM) {
                    double eff = isValidKmL(econ10sKmL) ? econ10sKmL
                        : isValidKmL(econNowKmL) ? econNowKmL
                        : (lastValid10s > 0 && nowMs - lastValid10sAt <= HOLD_10S_MS ? lastValid10s : -1);
                    if (isValidKmL(eff)) {
                        tripDistKm += delta;
                        tripFuelLiters += delta / eff;
                    }
                }
            }
            lastOdo = odoKm;
        }
    }

    /** 시동 후 0.1km 이상 주행하며 거리 가중 누적된 평균연비(km/L), 미달이면 -1. */
    static synchronized double tripAvgKmL() {
        if (tripDistKm < MIN_TRIP_ACCUM_KM || tripFuelLiters <= 0.0) return -1;
        double avg = tripDistKm / tripFuelLiters;
        if (avg < 0.1 || avg > MAX_VALID_KML) return -1;
        return round1(avg);
    }

    /** tm_hscan_service 10초 평균연비(최근 10분 이내 유효값 유지), 없으면 -1. */
    static synchronized double recent10sKmL(long nowMs) {
        if (lastValid10s > 0 && nowMs - lastValid10sAt <= HOLD_10S_MS) return lastValid10s;
        return -1;
    }

    /** 가솔린(ICE) 평균연비 최선값: 누적 주행 평균 우선, 없으면 10초 FCO 평균. */
    static synchronized double bestAverageKmL(long nowMs) {
        double t = tripAvgKmL();
        if (t > 0) return t;
        return recent10sKmL(nowMs);
    }

    /** 계기판 주행 가능 거리(DTE, km), 없으면 -1. */
    static synchronized int dteKm() {
        return lastValidDte;
    }
}
