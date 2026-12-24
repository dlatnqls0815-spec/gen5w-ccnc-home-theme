package io.github.k8home;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.Locale;

/**
 * 1.0.113 (Phase 2): 앱 전체가 공유하는 단일 정규화 불변 공조·시트 스냅샷 (Single Source of Truth).
 *
 * 정규화 단위 규약(모든 소비자 공통):
 * - unit   : 0 = ℃, 1 = ℉, -1 = 알 수 없음 (순정 DATC 1=℃/2=℉ 에서 변환)
 * - blower : 0 = 꺼짐, 1..8 = 1~8단, -1 = 알 수 없음 (순정 DATC 0/1=꺼짐, 2..9=1~8단 에서 변환)
 * - intake : 0 = 외기, 1 = 내기 순환, -1 = 알 수 없음 (순정 DATC 1=내기, 2/0=외기 에서 변환)
 * - airClean : 0 = 꺼짐, 1 = 켜짐, -1 = 알 수 없음 (순정 ArClnIND 2=켜짐, 1=꺼짐 에서 변환)
 *
 * 순수 Java 정규화·가드 메서드들은 안드로이드 프레임워크에 의존하지 않아 PC JVM 단위 테스트로 직접 검증한다.
 */
final class ClimateState {
    static final ClimateState EMPTY = new Builder().build();

    // 공조 상태 (정규화)
    final double driver;       // ℃ (NaN = 미수신)
    final double passenger;    // ℃ (NaN = 미수신)
    final double outside;      // ℃ (NaN = 미수신)
    final int unit;            // 0=℃, 1=℉, -1=unknown
    final int blower;          // 0=off, 1..8=level, -1=unknown
    final int mode;            // 1..14 (DatcModeDisp), -1=unknown
    final int intake;          // 0=외기, 1=내기, -1=unknown
    final int ac;              // 0/1/-1
    final int auto;            // 0/1/-1
    final int autoStep;        // -1=unknown
    final int autoText;        // 2..4 -> step 1..3, -1=unknown
    final int power;           // 0=off, 1=on, -1=unknown
    final int sync;            // 0/1/-1
    final int defog;           // 0/1/-1
    final int airClean;        // 0/1/-1
    final int airQuality;      // -1=unknown
    final int airColor;        // -1=unknown
    final int drRaw;           // -1=unknown
    final int psRaw;           // -1=unknown
    final String failure;      // "" = 정상

    // 시트·핸들·뒷유리·차량 사양
    final int drvOpt, drv;
    final int astOpt, ast;
    final int rlOpt, rl;
    final int rrOpt, rr;
    final int swOpt, swInf, wheelState, swStep1, swStep2;
    final int rearDefog, rearDefogOpt;
    final int frontControl, frontMtc, climateType, purifier;
    final String climateMode;  // "front", "vr", "none", ""
    final String liveJson;     // 진단용 live 사본 JSON 문자열 (없으면 "")

    private ClimateState(Builder b) {
        driver = b.driver;
        passenger = b.passenger;
        outside = b.outside;
        unit = b.unit;
        blower = b.blower;
        mode = b.mode;
        intake = b.intake;
        ac = b.ac;
        auto = b.auto;
        autoStep = b.autoStep;
        autoText = b.autoText;
        power = b.power;
        sync = b.sync;
        defog = b.defog;
        airClean = b.airClean;
        airQuality = b.airQuality;
        airColor = b.airColor;
        drRaw = b.drRaw;
        psRaw = b.psRaw;
        failure = b.failure == null ? "" : b.failure;

        drvOpt = b.drvOpt;
        drv = b.drv;
        astOpt = b.astOpt;
        ast = b.ast;
        rlOpt = b.rlOpt;
        rl = b.rl;
        rrOpt = b.rrOpt;
        rr = b.rr;
        swOpt = b.swOpt;
        swInf = b.swInf;
        wheelState = b.wheelState;
        swStep1 = b.swStep1;
        swStep2 = b.swStep2;
        rearDefog = b.rearDefog;
        rearDefogOpt = b.rearDefogOpt;
        frontControl = b.frontControl;
        frontMtc = b.frontMtc;
        climateType = b.climateType;
        purifier = b.purifier;
        climateMode = b.climateMode == null ? "" : b.climateMode;
        liveJson = b.liveJson == null ? "" : b.liveJson;
    }

    // ── 순수 Java 정규화 · 옵션/MTC 가드 (JVM 단위 테스트 대상) ──

    /** 순정 DATC TEMP_UNIT (1=℃, 2=℉) -> 정규화 (0=℃, 1=℉, -1=unknown). */
    static int normalizeUnit(int raw) {
        if (raw == 2) return 1;
        if (raw == 1) return 0;
        return -1;
    }

    /** 순정 DATC blower (0/1=off, 2..9=1..8단) -> 정규화 (0..8, -1=unknown). */
    static int normalizeBlower(int raw) {
        if (raw == 0 || raw == 1) return 0;
        if (raw >= 2 && raw <= 9) return raw - 1;
        return -1;
    }

    /** 순정 DATC intake (1=내기, 2=외기, 0=외기) -> 정규화 (0=외기, 1=내기, -1=unknown). */
    static int normalizeIntake(int raw) {
        if (raw == 1) return 1;
        if (raw == 2 || raw == 0) return 0;
        return -1;
    }

    /** 순정 ArClnIND (2=켜짐, 1=꺼짐) -> 정규화 (0/1, -1=unknown). */
    static int normalizeAirClean(int raw) {
        if (raw == 2) return 1;
        if (raw == 1) return 0;
        return -1;
    }

    static boolean validTemp(double value) {
        return !Double.isNaN(value) && value > -60.0 && value < 120.0 && value != 0.0;
    }

    static boolean validCabinTemp(double value) {
        return !Double.isNaN(value) && value > 0.0 && value < 60.0;
    }

    /**
     * 1.0.132(실차 로그 2026-12-20): 순정 공조는 설정 온도 HI 를 섭씨 141.0(화씨 310.0) 특수값으로 보낸다(LO 는 14.5 그대로).
     * 0~60 밖이라 버려져 "--" 로 보였다. HI 특수값은 32.5 로 바꿔 formatTemp·공조 시트가 "HI" 로 그리게 한다.
     */
    static double cabinTempFromStock(double value) {
        if (!Double.isNaN(value) && value >= 100.0 && value < 400.0) return 32.5;
        return value;
    }

    static int seatSteps(int option) {
        return option == 1 || option == 3 || option == 5 ? 2 : 3;
    }

    static boolean hasSeatHeat(int option) {
        return option == 1 || option == 2 || option == 5 || option == 6;
    }

    static boolean hasSeatVent(int option) {
        return option == 3 || option == 4 || option == 5 || option == 6;
    }

    static boolean hasSeatAny(int option) {
        return option >= 1 && option <= 6;
    }

    /** 앞유리 성에 제거 풍향 코드(DatcModeDisp 5..14). */
    static boolean isDefogMode(int md) {
        return md >= 5 && md <= 14;
    }

    /**
     * 1.0.157(이슈 #21, 베뉴): 공조가 버튼식이라 순정이 값을 못 받는 차는 켜짐/꺼짐(0·1) 자리가 모두 3(값 없음)으로 온다. 그걸 그대로 쓰면
     * 없는 온도(23°·HI)를 보이고 눌러도 아무 일이 없다. 셋이 함께 3일 때만 "값 없음"으로 본다. 값이 오면 바로 풀린다(기억하지 않음).
     */
    static boolean noClimateData(int ac, int auto, int sync) {
        return ac == 3 && auto == 3 && sync == 3;
    }

    /** 순정이 250·255 로 알리는 좌석 사양은 "없음"이다(1~6 만 실제 사양). */
    static int seatOptionOrNone(int raw) { return raw > 6 ? 0 : raw; }

    /**
     * 앞좌석 사양을 음성 서비스 값으로 볼지. USM·BCM 이 둘 다 "없음"이라고 확실히 답했고(-1=아직 모름 이면 기다린다)
     * 음성 서비스가 1~6(실제 사양)을 준 때만. 이미 되는 차(K8·아반떼 N)는 바뀌지 않는다.
     */
    static boolean seatsFromVr(int drv, int ast, int vrDrv, int vrAst) {
        return drv >= 0 && ast >= 0 && seatOptionOrNone(drv) == 0 && seatOptionOrNone(ast) == 0
            && (vrDrv >= 1 && vrDrv <= 6 || vrAst >= 1 && vrAst <= 6);
    }

    /** 물리 공조(MTC) 또는 화면/VR 제어 미지원("none") 차량 여부 가드. */
    boolean canControlClimate() {
        if (frontMtc == 1) return false;
        if ("none".equals(climateMode) || "nodata".equals(climateMode)) return false;
        if (climateMode.isEmpty() && frontControl == 0) return false;
        return true;
    }

    /** 좌석 열선/통풍 제어 가능 여부 가드 (옵션이 명시적 0 또는 해당 기능 미장착이면 차단, -1 미확인은 허용). */
    boolean canControlSeat(String which, boolean heat) {
        int opt = seatOption(which);
        if (opt < 0) return true;
        if (opt == 0) return false;
        return heat ? hasSeatHeat(opt) : hasSeatVent(opt);
    }

    /** 좌석 버튼 표시·활성 여부 (명시적 0 이면 미장착). */
    boolean isSeatEquipped(String which) {
        return seatOption(which) != 0;
    }

    /** WAM 열선/통풍 전환 버튼이 의미 있는지 (앞좌석 중 하나라도 열선+통풍 겸용이거나 사양 미확인일 때만 활성). */
    boolean isWamToggleUseful() {
        if (drvOpt < 0 || astOpt < 0) return true;
        return (hasSeatHeat(drvOpt) && hasSeatVent(drvOpt))
            || (hasSeatHeat(astOpt) && hasSeatVent(astOpt));
    }

    /** 핸들 열선 제어 가능 여부 (명시적 0 이면 차단). */
    boolean canControlWheel() {
        return swOpt != 0;
    }

    /** 뒷유리 열선 제어 가능 여부 (명시적 0 이면 차단). */
    boolean canControlRearDefog() {
        return rearDefogOpt != 0;
    }

    /** 공기청정 제어 가능 여부 (명시적 0 이면 차단). */
    boolean canControlAirClean() {
        return canControlClimate() && purifier != 0;
    }

    int seatOption(String which) {
        if ("drv".equals(which)) return drvOpt;
        if ("ast".equals(which)) return astOpt;
        if ("rl".equals(which)) return rlOpt;
        if ("rr".equals(which)) return rrOpt;
        return -1;
    }

    int effectiveWheelState() {
        if (swStep1 == 1 || swStep2 == 1) return 1;
        return wheelState;
    }

    int autoStepShown() {
        return autoText >= 2 && autoText <= 4 ? autoText - 1 : 0;
    }

    /** 행동별 통합 가드: 미지원 옵션·MTC 차량 명령은 컨트롤러 진입 단계에서 일괄 차단한다. */
    boolean isActionAllowed(String action) {
        if (action == null || action.isEmpty()) return false;
        if (action.startsWith("seat-")) {
            int dash = action.lastIndexOf('-');
            if (dash <= 5) return false;
            String which = action.substring(5, dash);
            boolean heat = action.endsWith("-heat");
            boolean vent = action.endsWith("-vent");
            if (!heat && !vent) return false;
            return canControlSeat(which, heat);
        }
        if ("wheel".equals(action)) return canControlWheel();
        if ("rdefog".equals(action)) return canControlRearDefog();
        if ("aircln".equals(action)) return canControlAirClean();
        if ("auto".equals(action) || "ac".equals(action) || "defog".equals(action)
            || "intake".equals(action) || "sync".equals(action) || "mode".equals(action)
            || "off".equals(action) || "fan".equals(action)
            || "temp-dr".equals(action) || "temp-ps".equals(action)) {
            return canControlClimate();
        }
        return false;
    }

    /** 공조바·시트 공통 온도 포맷(섭씨 0.5도 / 화씨 정수 / LO·HI). */
    static String formatTemp(double val, int unit) {
        if (Double.isNaN(val) || val <= 0.0 || val > 100.0) return "--°";
        if (unit == 1) {
            long f = val < 50.0 ? Math.round(val * 9.0 / 5.0 + 32.0) : Math.round(val);
            if (f <= 59) return "LO";
            if (f >= 90) return "HI";
            return f + "°";
        }
        if (val <= 15.0) return "LO";
        if (val >= 32.0) return "HI";
        return String.format(Locale.US, "%.1f°", val);
    }

    /**
     * 홈 설정·날씨 위젯·분할 날씨용 JSON (정규화 스키마 norm=1).
     * unit: 0=℃/1=℉, blower: 0..8, intake: 0=외기/1=내기.
     */
    JSONObject toClimateJson() {
        JSONObject info = new JSONObject();
        try {
            info.put("norm", 1);
            if (validTemp(driver)) info.put("driver", driver);
            if (validTemp(passenger)) info.put("passenger", passenger);
            if (validTemp(outside) || (outside == 0.0 && validTemp(driver))) info.put("outside", outside);
            if (unit >= 0) info.put("unit", unit);
            if (ac >= 0) info.put("ac", ac);
            if (auto >= 0) info.put("auto", auto);
            if (blower >= 0) info.put("blower", blower);
            if (mode >= 0) info.put("mode", mode);
            if (intake >= 0) info.put("intake", intake);
            if (power >= 0) info.put("power", power);
            if (!failure.isEmpty()) info.put("failure", failure);
        } catch (JSONException ignored) { }
        return info;
    }

    /**
     * 공조 시트(climate_sheet.html) 호환 전체 JSON.
     * 기존 climate_sheet.html 이 기대하는 키와 정규화 단위(unit 0/1, blower 0..8, intake 0/1)를 그대로 출력한다.
     */
    JSONObject toCabinJson() {
        JSONObject out = new JSONObject();
        try {
            out.put("drvOpt", drvOpt).put("drv", drv);
            out.put("astOpt", astOpt).put("ast", ast);
            out.put("rlOpt", rlOpt).put("rl", rl);
            out.put("rrOpt", rrOpt).put("rr", rr);
            out.put("swOpt", swOpt).put("swInf", swInf).put("wheelState", wheelState);
            out.put("swStep1", swStep1).put("swStep2", swStep2);
            out.put("rearDefog", rearDefog).put("rearDefogOpt", rearDefogOpt);
            out.put("frontControl", frontControl).put("frontMtc", frontMtc);
            if (!climateMode.isEmpty()) out.put("climateMode", climateMode);
            out.put("climateType", climateType);
            out.put("purifier", purifier);
            out.put("airQuality", airQuality).put("airColor", airColor);
            if (airClean >= 0) out.put("airClean", airClean);
            if (sync >= 0) out.put("sync", sync);
            if (defog >= 0) out.put("defog", defog);

            JSONObject c = new JSONObject();
            c.put("intake", intake >= 0 ? intake : 0);
            c.put("mode", mode);
            c.put("blower", blower);
            c.put("drRaw", drRaw).put("psRaw", psRaw);
            c.put("unit", unit >= 0 ? unit : 0);
            if (ac >= 0) c.put("ac", ac);
            if (auto >= 0) c.put("auto", auto);
            if (autoStep >= 0) c.put("autoStep", autoStep);
            if (autoText >= 0) c.put("autoText", autoText);
            if (power >= 0) c.put("power", power);
            if (validCabinTemp(driver)) c.put("driver", driver);
            if (validCabinTemp(passenger)) c.put("passenger", passenger);
            out.put("climate", c);

            if (!liveJson.isEmpty()) {
                try { out.put("live", new JSONObject(liveJson)); } catch (JSONException ignored) { }
            }
        } catch (JSONException ignored) { }
        return out;
    }

    /**
     * 1.0.133: HMG 분할화면 ClimateCard(12-int 규격) 변환.
     * 사양이 아직 하나도 읽히지 않은 초기 상태(모두 -1)면 null → 카드가 "연결 중" 유지.
     * 2단계 좌석(옵션 1·3·5)에서 일부 ECU 가 강단을 7(열선)/4(통풍)으로 보고해도 8/5로 정규화.
     */
    int[] toSplitBridgeState() {
        if (drvOpt < 0 && astOpt < 0 && rlOpt < 0 && rrOpt < 0 && swOpt < 0) return null;
        int[] s = new int[12];
        s[0] = drvOpt > 0 ? drvOpt : 0;
        s[1] = astOpt > 0 ? astOpt : 0;
        s[2] = normalizeSplitSeat(drv, s[0]);
        s[3] = normalizeSplitSeat(ast, s[1]);
        s[4] = swOpt > 0 ? 1 : 0;
        s[5] = effectiveWheelState() == 1 ? 1 : 0;
        s[6] = 0;
        boolean rear = rlOpt > 0 || rrOpt > 0;
        s[7] = rear ? 1 : 0;
        s[8] = rlOpt > 0 ? rlOpt : 0;
        s[9] = rrOpt > 0 ? rrOpt : 0;
        s[10] = normalizeSplitSeat(rl, s[8]);
        s[11] = normalizeSplitSeat(rr, s[9]);
        return s;
    }

    private static int normalizeSplitSeat(int raw, int option) {
        if (raw < 2 || raw > 8) return 2;
        if (seatSteps(option) == 2) {
            if (raw == 7) return 8;
            if (raw == 4) return 5;
        }
        return raw;
    }

    /** WEATHER_ONLY 스코프 변경 비교용 키(시트/옵션 변화로 불필요한 홈/날씨 WebView 갱신 방지). */
    String weatherSignature() {
        return Double.doubleToLongBits(driver) + "," + Double.doubleToLongBits(passenger) + ","
            + Double.doubleToLongBits(outside) + "," + unit + "," + ac + "," + auto + ","
            + blower + "," + mode + "," + intake + "," + power + "," + failure;
    }

    /** FULL 스코프 변경 비교용 키(실제 변화가 있을 때만 메인 스레드 푸시). */
    String fullSignature() {
        return weatherSignature() + "|" + autoStep + "," + autoText + "," + sync + "," + defog + ","
            + airClean + "," + airQuality + "," + airColor + "," + drRaw + "," + psRaw + "|"
            + drvOpt + "," + drv + "," + astOpt + "," + ast + "," + rlOpt + "," + rl + "," + rrOpt + "," + rr + "|"
            + swOpt + "," + swInf + "," + wheelState + "," + swStep1 + "," + swStep2 + "|"
            + rearDefog + "," + rearDefogOpt + "," + frontControl + "," + frontMtc + ","
            + climateType + "," + purifier + "," + climateMode;
    }

    Builder toBuilder() {
        Builder b = new Builder();
        b.driver = driver;
        b.passenger = passenger;
        b.outside = outside;
        b.unit = unit;
        b.blower = blower;
        b.mode = mode;
        b.intake = intake;
        b.ac = ac;
        b.auto = auto;
        b.autoStep = autoStep;
        b.autoText = autoText;
        b.power = power;
        b.sync = sync;
        b.defog = defog;
        b.airClean = airClean;
        b.airQuality = airQuality;
        b.airColor = airColor;
        b.drRaw = drRaw;
        b.psRaw = psRaw;
        b.failure = failure;
        b.drvOpt = drvOpt;
        b.drv = drv;
        b.astOpt = astOpt;
        b.ast = ast;
        b.rlOpt = rlOpt;
        b.rl = rl;
        b.rrOpt = rrOpt;
        b.rr = rr;
        b.swOpt = swOpt;
        b.swInf = swInf;
        b.wheelState = wheelState;
        b.swStep1 = swStep1;
        b.swStep2 = swStep2;
        b.rearDefog = rearDefog;
        b.rearDefogOpt = rearDefogOpt;
        b.frontControl = frontControl;
        b.frontMtc = frontMtc;
        b.climateType = climateType;
        b.purifier = purifier;
        b.climateMode = climateMode;
        b.liveJson = liveJson;
        return b;
    }

    static final class Builder {
        double driver = Double.NaN, passenger = Double.NaN, outside = Double.NaN;
        int unit = -1, blower = -1, mode = -1, intake = -1, ac = -1, auto = -1;
        int autoStep = -1, autoText = -1, power = -1, sync = -1, defog = -1;
        int airClean = -1, airQuality = -1, airColor = -1, drRaw = -1, psRaw = -1;
        String failure = "";
        int drvOpt = -1, drv = -1, astOpt = -1, ast = -1, rlOpt = -1, rl = -1, rrOpt = -1, rr = -1;
        int swOpt = -1, swInf = -1, wheelState = -1, swStep1 = -1, swStep2 = -1;
        int rearDefog = -1, rearDefogOpt = -1;
        int frontControl = -1, frontMtc = -1, climateType = -1, purifier = -1;
        String climateMode = "";
        String liveJson = "";

        ClimateState build() {
            return new ClimateState(this);
        }
    }
}
