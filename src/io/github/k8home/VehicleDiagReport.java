package io.github.k8home;

import android.content.ComponentName;
import android.content.Context;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.os.Build;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.Display;
import android.view.WindowManager;

import org.json.JSONObject;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 1.0.182: 타차종 호환성 진단 보고서(0-vehicle.txt 의 앱 측 본문) 생성기.
 *
 * 설계 원칙(3-AI 합의):
 * 1) 읽기 전용 & 차량 안전: 제어 메서드·void get*(차량 CAN 요청)·K8 대체 바인더 번호 호출 절대 금지.
 * 2) 개인정보(PII) 0%: VIN·BT 기기명·전화번호·GPS·목적지·곡명·프로필 이름·Wi-Fi SSID/IP 완전 제외.
 * 3) 5상태 표준 표기: OK=<값> / NO_CLASS / NO_METHOD / DENIED / NO_DATA(-1).
 * 4) 1초 이내, 40KB 이내로 완료되도록 메모리 내 기존 상태를 우선 사용한다.
 */
final class VehicleDiagReport {
    private static final String TAG = "K8Diag";

    private VehicleDiagReport() {}

    /** 호환성 판정 결과 문자열 포맷(PC JVM 테스트 가능). */
    static String statusOf(Object val) {
        if (val == null) return "NO_DATA(null)";
        if (val instanceof Number) {
            double d = ((Number) val).doubleValue();
            if (Double.isNaN(d) || Double.isInfinite(d)) return "NO_DATA(NaN)";
            if (d == -1.0) return "NO_DATA(-1)";
        }
        String s = String.valueOf(val).trim();
        return s.isEmpty() ? "NO_DATA(empty)" : "OK=" + s;
    }

    /** K8(1920x720, GL3 HEV, 듀얼/앞좌석 공조, 3단 열선/통풍) 대비 다른 점을 자동 요약한다(PC JVM 테스트 가능). */
    static List<String> diffFromK8(boolean isK8, String brand, int realW, int realH,
            String powertrain, String climateMode, int frontMtc, boolean tpmsKnown, int missingApps, int missingTx) {
        List<String> diffs = new ArrayList<String>();
        if (!isK8) diffs.add("타차종(brand=" + brand + ")");
        if (realW > 0 && realH > 0 && (realW != 1920 || realH != 720)) {
            diffs.add("비표준해상도(" + realW + "x" + realH + ")");
        }
        if (!"HEV".equals(powertrain)) diffs.add("동력=" + powertrain);
        if (frontMtc == 1) diffs.add("수동공조(MTC)");
        if ("none".equals(climateMode) || climateMode.isEmpty()) diffs.add("공조제어=" + (climateMode.isEmpty() ? "미수신" : climateMode));
        if (!tpmsKnown) diffs.add("TPMS미수신");
        if (missingApps > 0) diffs.add("순정앱미설치=" + missingApps + "개");
        if (missingTx > 0) diffs.add("바인더함수누락=" + missingTx + "개(K8대체위험)");
        return diffs;
    }

    /** 앱 측 타차종 호환성 진단 보고서 텍스트를 생성한다(백그라운드 스레드 호출 권장). */
    static String collect(Context context, StockBody liveBody, StockHybrid liveHybrid,
            StockVehicle liveVehicle, ClimateController climateCtrl, VehicleSpeed speed,
            int webW, int webH) {
        long t0 = android.os.SystemClock.elapsedRealtime();
        Context app = context.getApplicationContext();
        StringBuilder body = new StringBuilder(16384);

        // 1. 기본 차종·화면 정보 수집
        String brand = safeStr(HeadUnitInfo.vehicleBrand(app));
        boolean isK8 = HeadUnitInfo.isK8Vehicle(app);
        int realW = 0, realH = 0, dispW = 0, dispH = 0, densityDpi = 0;
        float density = 0f, scaledDensity = 0f, xdpi = 0f, ydpi = 0f, fontScale = 0f;
        try {
            DisplayMetrics dm = app.getResources().getDisplayMetrics();
            dispW = dm.widthPixels;
            dispH = dm.heightPixels;
            density = dm.density;
            densityDpi = dm.densityDpi;
            scaledDensity = dm.scaledDensity;
            xdpi = dm.xdpi;
            ydpi = dm.ydpi;
            Configuration cfg = app.getResources().getConfiguration();
            fontScale = cfg != null ? cfg.fontScale : 0f;
            WindowManager wm = (WindowManager) app.getSystemService(Context.WINDOW_SERVICE);
            if (wm != null) {
                Display d = wm.getDefaultDisplay();
                if (d != null) {
                    DisplayMetrics rm = new DisplayMetrics();
                    d.getRealMetrics(rm);
                    realW = rm.widthPixels;
                    realH = rm.heightPixels;
                }
            }
        } catch (Throwable ignored) { }

        // 2. 공조·시트 스냅샷 (기존 ClimateController 메모리 상태)
        ClimateState cs = climateCtrl != null ? climateCtrl.latest() : ClimateState.EMPTY;
        if (cs == null) cs = ClimateState.EMPTY;

        // 3. 차체·TPMS·동력 스냅샷 (살아있는 인스턴스 우선 — 기존 readTrip()의 전부 -1 문제 해결!)
        JSONObject bodySnap = liveBody != null ? liveBody.snapshot() : null;
        String tpmsMeta = liveBody != null ? liveBody.diagTpmsMeta() : "(liveBody=null)";
        boolean liveBodyConnected = bodySnap != null && bodySnap.optBoolean("conn", false);
        if (bodySnap == null) {
            try { bodySnap = StockBody.readTrip(app); } catch (Throwable ignored) { }
        }
        JSONObject hySnap = liveHybrid != null ? liveHybrid.snapshot() : null;
        JSONObject vehSnap = liveVehicle != null ? liveVehicle.snapshot() : null;

        // 4. 동력원 추론
        String fuelTypeStr = callSafeGetter("com.hkmc.micom.VehicleInfoManager", app, "getFuelType");
        String powertrain = classifyPowertrain(fuelTypeStr, hySnap);

        // 5. 바인더 TRANSACTION_* 지원표 검사 (차량 automotive.jar 에서 직접 확인, 호출 안 함!)
        StringBuilder txBuf = new StringBuilder(2048);
        int missingTx = appendBinderSupport(txBuf);

        // 6. 순정 앱(StockApps) 전체 설치·실행 가능 여부 점검
        StringBuilder appsBuf = new StringBuilder(4096);
        int missingApps = appendStockAppsAudit(app, appsBuf);

        boolean tpmsKnown = bodySnap != null && "psi".equals(bodySnap.optString("tireUnit", ""));
        List<String> diffs = diffFromK8(isK8, brand, realW, realH, powertrain,
            cs.climateMode, cs.frontMtc, tpmsKnown, missingApps, missingTx);

        // ── 맨 위 10줄 핵심 요약 ──
        body.append("[핵심 요약]\n");
        body.append("  theme=").append(appVersion(app)).append(" sdk=").append(Build.VERSION.SDK_INT)
            .append(" release=").append(safeStr(Build.VERSION.RELEASE)).append('\n');
        body.append("  brand=").append(brand).append(" isK8=").append(isK8)
            .append(" locale=").append(Locale.getDefault()).append(" fuelType=").append(fuelTypeStr).append('\n');
        body.append("  screen=").append(realW).append('x').append(realH)
            .append(" usable=").append(dispW).append('x').append(dispH)
            .append(" web=").append(webW).append('x').append(webH)
            .append(" dpi=").append(densityDpi).append(" density=").append(density).append('\n');
        body.append("  powertrain=").append(powertrain)
            .append(" hevSnapKeys=").append(hySnap == null ? 0 : hySnap.length()).append('\n');
        body.append("  climate: mode=").append(cs.climateMode.isEmpty() ? "NO_DATA" : cs.climateMode)
            .append(" type=").append(cs.climateType).append(" frontCtrl=").append(cs.frontControl)
            .append(" frontMtc=").append(cs.frontMtc).append(" unit=").append(cs.unit)
            .append(" failure=").append(cs.failure.isEmpty() ? "none" : cs.failure).append('\n');
        body.append("  seats: drvOpt=").append(cs.drvOpt).append(" astOpt=").append(cs.astOpt)
            .append(" rlOpt=").append(cs.rlOpt).append(" rrOpt=").append(cs.rrOpt)
            .append(" swOpt=").append(cs.swOpt).append(" rearDefogOpt=").append(cs.rearDefogOpt).append('\n');
        body.append("  tpms: ").append(tpmsMeta).append('\n');
        body.append("  split: hasBar=").append(SplitExtension.hasBar())
            .append(" problem=").append(SplitExtension.problem()).append('\n');
        body.append("  diffFromK8: ").append(diffs.isEmpty() ? "(없음)" : join(diffs, ", ")).append('\n');

        // ── ① 화면 · 하단바 · 분할 ──
        body.append("\n[1. 화면 · 하단바 · 분할]\n");
        float ratio = realH > 0 ? (realW / (float) realH) : 0f;
        boolean wide8to3 = ratio >= 2.1f;
        body.append("  real=").append(realW).append('x').append(realH)
            .append(" ratio=").append(String.format(Locale.US, "%.2f", ratio))
            .append(" isWide8to3=").append(wide8to3)
            .append(" usable=").append(dispW).append('x').append(dispH)
            .append(" web=").append(webW).append('x').append(webH).append('\n');
        body.append("  dpi=").append(densityDpi).append(" density=").append(density)
            .append(" scaled=").append(scaledDensity).append(" xdpi=").append(String.format(Locale.US, "%.1f", xdpi))
            .append(" ydpi=").append(String.format(Locale.US, "%.1f", ydpi))
            .append(" fontScale=").append(fontScale).append('\n');
        body.append("  navBarPref=").append(ThemePrefs.navBar(app))
            .append(" navBarAlways=").append(ThemePrefs.navBarAlways(app))
            .append(" wideAttachRule=").append(wide8to3 ? "OK(8:3)" : "SKIP(non-8:3)")
            .append(" sideClimate=").append(ThemePrefs.sideClimateMode(app))
            .append(" railRef=").append(ThemePrefs.sideClimateRailRef(app)).append('\n');
        body.append("  split.hasBar=").append(SplitExtension.hasBar())
            .append(" split.problem=").append(SplitExtension.problem()).append('\n');

        // ── ② 차량 기본 (VehicleInfoManager / USMManager 읽기 전용 getter) ──
        body.append("\n[2. 차량 기본 · 단위 (읽기 전용)]\n");
        body.append("  VehicleInfo.getFuelType=").append(fuelTypeStr).append('\n');
        body.append("  VehicleInfo.getVehicleTrimInfo=").append(callSafeGetter("com.hkmc.micom.VehicleInfoManager", app, "getVehicleTrimInfo")).append('\n');
        body.append("  VehicleInfo.getClassStatus=").append(callSafeGetter("com.hkmc.micom.VehicleInfoManager", app, "getClassStatus")).append('\n');
        body.append("  VehicleInfo.getTcuType=").append(callSafeGetter("com.hkmc.micom.VehicleInfoManager", app, "getTcuType")).append('\n');
        body.append("  VehicleInfo.getCANDBGeneration=").append(callSafeGetter("com.hkmc.micom.VehicleInfoManager", app, "getCANDBGeneration")).append('\n');
        body.append("  VehicleInfo.getGearPStatus=").append(callSafeGetter("com.hkmc.micom.VehicleInfoManager", app, "getGearPStatus")).append('\n');
        body.append("  USM.getDistanceSpeedUnit=").append(callSafeGetter("com.hkmc.usm.USMManager", app, "getDistanceSpeedUnit")).append('\n');
        body.append("  USM.getFuelEfficiencyUnitKm=").append(callSafeGetter("com.hkmc.usm.USMManager", app, "getFuelEfficiencyUnitKm")).append('\n');

        // ── ③ 공조 사양 · 현재값 · 미사용 메서드 지원 여부 ──
        body.append("\n[3. 공조 (DATC)]\n");
        body.append("  state: dr=").append(fmtDouble(cs.driver)).append(" ps=").append(fmtDouble(cs.passenger))
            .append(" out=").append(fmtDouble(cs.outside)).append(" unit=").append(cs.unit)
            .append(" blower=").append(cs.blower).append(" mode=").append(cs.mode)
            .append(" intake=").append(cs.intake).append(" ac=").append(cs.ac)
            .append(" auto=").append(cs.auto).append(" autoText=").append(cs.autoText)
            .append(" power=").append(cs.power).append(" sync=").append(cs.sync)
            .append(" defog=").append(cs.defog).append(" airClean=").append(cs.airClean)
            .append(" airQ=").append(cs.airQuality).append(" airColor=").append(cs.airColor)
            .append(" drRaw=").append(cs.drRaw).append(" psRaw=").append(cs.psRaw).append('\n');
        body.append("  spec: climateType=").append(cs.climateType).append(" frontCtrl=").append(cs.frontControl)
            .append(" frontMtc=").append(cs.frontMtc).append(" purifier=").append(cs.purifier)
            .append(" climateMode=").append(cs.climateMode).append('\n');
        body.append("  DATCManager.getClimateType=").append(callSafeGetter("com.hkmc.datc.DATCManager", app, "getClimateType")).append('\n');
        body.append("  DATCManager.isFrontMTCType=").append(callSafeGetter("com.hkmc.datc.DATCManager", app, "isFrontMTCType")).append('\n');
        body.append("  DATCManager.isRearMTCType=").append(callSafeGetter("com.hkmc.datc.DATCManager", app, "isRearMTCType")).append('\n');
        body.append("  DATCManager.supportFrontClimateControl=").append(callSafeGetter("com.hkmc.datc.DATCManager", app, "supportFrontClimateControl")).append('\n');
        body.append("  DATCManager.isNewTempRange=").append(callSafeGetter("com.hkmc.datc.DATCManager", app, "isNewTempRange")).append('\n');
        body.append("  DATCManager.isTempNoneHeaterRange=").append(callSafeGetter("com.hkmc.datc.DATCManager", app, "isTempNoneHeaterRange")).append('\n');
        body.append("  DATCManager.isAirPurifier=").append(callSafeGetter("com.hkmc.datc.DATCManager", app, "isAirPurifier")).append('\n');
        body.append("  DATCManager.getTemperatureUnit=").append(callSafeGetter("com.hkmc.datc.DATCManager", app, "getTemperatureUnit")).append('\n');
        body.append("  DatcStatus methods: ").append(checkMethodsExist("com.hkmc.datc.DatcStatus",
            new String[] {"getZoneType", "getDatcType", "getHeatOnOff", "getDual", "getRearTemp", "getRearBlowerLevel", "getDriverOnly", "isHeatOn"})).append('\n');

        // ── ④ 시트 · 핸들 열선/통풍 + 3열 메서드 존재 여부 ──
        body.append("\n[4. 시트 · 핸들 열선/통풍]\n");
        body.append("  front: drv(opt=").append(cs.drvOpt).append(",val=").append(cs.drv)
            .append(") ast(opt=").append(cs.astOpt).append(",val=").append(cs.ast).append(")\n");
        body.append("  rear: rl(opt=").append(cs.rlOpt).append(",val=").append(cs.rl)
            .append(") rr(opt=").append(cs.rrOpt).append(",val=").append(cs.rr).append(")\n");
        body.append("  wheel: swOpt=").append(cs.swOpt).append(" swInf=").append(cs.swInf)
            .append(" state=").append(cs.wheelState).append(" step1=").append(cs.swStep1)
            .append(" step2=").append(cs.swStep2).append(" rearDefog=").append(cs.rearDefog)
            .append("(opt=").append(cs.rearDefogOpt).append(")\n");
        body.append("  BCM 3rd-row/center methods: ").append(findMatchingMethods("com.hkmc.bcm.BCMManager",
            new String[] {"3rd", "Third", "Rear2", "Center", "SeatHeat", "SeatVent", "StrgWhl"})).append('\n');
        body.append("  USM seat/wheel methods: ").append(findMatchingMethods("com.hkmc.usm.USMManager",
            new String[] {"Seat", "Wheel", "3rd", "Third", "Rear"})).append('\n');

        // ── ⑤ 차체 · TPMS · 속도 ──
        body.append("\n[5. 차체 · TPMS · 속도]\n");
        body.append("  liveBodyConnected=").append(liveBodyConnected).append('\n');
        if (bodySnap != null) {
            body.append("  door=").append(bodySnap.opt("door")).append(" trunk=").append(bodySnap.optInt("trunk", -1))
                .append(" hood=").append(bodySnap.optInt("hood", -1)).append(" sunroof=").append(bodySnap.optInt("sunroof", -1))
                .append(" win=").append(bodySnap.opt("win")).append('\n');
            body.append("  lamp=").append(bodySnap.opt("lamp")).append(" tail=").append(bodySnap.optInt("tail", -1))
                .append(" hscanHead=").append(bodySnap.optInt("hscanHead", -1)).append(" hscanTail=").append(bodySnap.optInt("hscanTail", -1))
                .append(" park=").append(bodySnap.optInt("park", -1)).append(" epb=").append(bodySnap.optInt("epb", -1))
                .append(" brake=").append(bodySnap.optInt("brake", -1)).append('\n');
            body.append("  tire=").append(bodySnap.opt("tire")).append(" warn=").append(bodySnap.opt("tpmsWarn"))
                .append(" unit=").append(bodySnap.optString("tireUnit", "none"))
                .append(" unitRaw=").append(bodySnap.optInt("tireUnitRaw", -1)).append('\n');
            body.append("  tpmsMeta=").append(tpmsMeta).append('\n');
            body.append("  fuel: val=").append(bodySnap.optInt("fuel", -1))
                .append(" cluster=").append(bodySnap.optInt("clusterFuel", -1))
                .append(" node=").append(bodySnap.optInt("nodeFuel", -1))
                .append(" tmu=").append(bodySnap.optInt("tmuRatio", -1))
                .append(" econ=").append(bodySnap.optDouble("econ", -1))
                .append(" econTrip=").append(bodySnap.optDouble("econTrip", -1))
                .append(" econ10s=").append(bodySnap.optDouble("econ10s", -1))
                .append(" econNow=").append(bodySnap.optDouble("econNow", -1))
                .append(" dte=").append(bodySnap.optInt("dte", -1)).append('\n');
        } else {
            body.append("  bodySnap=NO_DATA(null)\n");
        }
        body.append("  speed=").append(speed != null ? safeStr(speed.diagnostics()) : "NO_DATA(null)").append('\n');
        if (vehSnap != null) {
            // 누적 주행거리(odo)·프로필 이름 제외, 호환 판별용 상태 키만 선별
            body.append("  vehicleSnap: gearP=").append(vehSnap.opt("gearP"))
                .append(" engine=").append(vehSnap.opt("engine")).append(" ign=").append(vehSnap.opt("ignition"))
                .append(" audioMode=").append(vehSnap.opt("audioMode")).append(" rearView=").append(vehSnap.opt("rearView"))
                .append(" rheostat=").append(vehSnap.opt("rheostat")).append("/").append(vehSnap.opt("rheostatMax"))
                .append(" wpc=").append(vehSnap.opt("wpc")).append(" driveMode=").append(vehSnap.opt("driveMode"))
                .append(" distUnit=").append(vehSnap.opt("distanceUnit")).append(" econUnit=").append(vehSnap.opt("economyUnit")).append('\n');
        }

        // ── ⑥ 동력 (HEV / EV / ICE) ──
        body.append("\n[6. 동력 (HEV · EV · ICE)]\n");
        body.append("  powertrain=").append(powertrain).append('\n');
        body.append("  HEVManager=").append(checkClassExist("com.hkmc.hev.HEVManager"))
            .append(" EVManager=").append(checkClassExist("com.hkmc.ev.EVManager"))
            .append(" EvManager=").append(checkClassExist("com.hkmc.ev.EvManager"))
            .append(" TPMSManager=").append(checkClassExist("com.hkmc.tpms.TPMSManager")).append('\n');
        body.append("  hybridSnap=").append(hySnap != null ? hySnap.toString() : "NO_DATA(null)").append('\n');

        // ── ⑦ 바인더 서비스 함수 지원표 (K8 대체 위험 검출) ──
        body.append("\n[7. 바인더 함수 지원표 (차량 automotive.jar 실조회, 호출 안 함)]\n");
        body.append(txBuf);

        // ── ⑧ 순정 앱 45개 설치 · 실행 가능 여부 ──
        body.append("\n[8. 순정 앱(StockApps) 설치 · 실행 점검]\n");
        body.append(appsBuf);

        // ── ⑨ 물리 버튼 최근 입력 (차량 전용 키만, 문자·통화 제외) ──
        body.append("\n[9. 최근 차량 물리 버튼 입력 (최대 20개)]\n");
        body.append(CustomKeyGuard.recentKeysSummary()).append('\n');

        // ── ⑩ 테마 설정 스위치 (화이트리스트 — theme.xml 권한 거부 해결, 개인정보 0%) ──
        body.append("\n[10. 테마 설정 스위치 (화이트리스트)]\n");
        body.append("  lang=").append(ThemePrefs.language(app)).append("(").append(ThemePrefs.languageSetting(app)).append(")")
            .append(" autoStart=").append(ThemePrefs.autoStart(app))
            .append(" navBar=").append(ThemePrefs.navBar(app))
            .append(" navBarAlways=").append(ThemePrefs.navBarAlways(app))
            .append(" corners=").append(ThemePrefs.corners(app))
            .append(" map2d=").append(ThemePrefs.map2d(app)).append("(").append(ThemePrefs.map2dScale(app)).append(")")
            .append(" naviSkin=").append(ThemePrefs.naviSkin(app))
            .append(" lyrics=").append(ThemePrefs.lyrics(app))
            .append(" seatWarm=").append(ThemePrefs.seatWarm(app))
            .append(" climateSwipe=").append(ThemePrefs.climateSwipe(app)).append('\n');
        body.append("  customKey=").append(ThemePrefs.customKeyHome(app))
            .append(" mediaKey=").append(ThemePrefs.mediaKeyHub(app))
            .append(" setupKey=").append(ThemePrefs.setupKeySettings(app))
            .append(" callPopup=").append(ThemePrefs.callPopupMode(app))
            .append(" voiceOv=").append(ThemePrefs.voiceOverlay(app))
            .append(" trackPopup=").append(ThemePrefs.trackPopupMode(app))
            .append(" navAaSplit=").append(ThemePrefs.navAaSplitMode(app))
            .append(" blackBox=").append(ThemePrefs.blackBox(app))
            .append(" driveLog=").append(ThemePrefs.driveLog(app)).append('\n');

        long elapsed = android.os.SystemClock.elapsedRealtime() - t0;
        body.append("\n[수집 완료] elapsed=").append(elapsed).append("ms\n");
        Log.i(TAG, "vehicle report built len=" + body.length() + " elapsed=" + elapsed + "ms diffs=" + diffs.size());
        return body.toString();
    }

    private static String classifyPowertrain(String fuelTypeStr, JSONObject hySnap) {
        if (hySnap != null) {
            if (hySnap.optBoolean("isEv", false) || hySnap.optInt("evDisplaySoc", -1) >= 0) return "EV";
            if (hySnap.optInt("evRange", -1) > 0 && hySnap.optInt("totalRange", -1) > hySnap.optInt("evRange", -1)) return "PHEV";
            if (hySnap.optInt("soc", -1) >= 0 || hySnap.optDouble("avgFuel", -1) > 0) return "HEV";
        }
        if (fuelTypeStr != null && fuelTypeStr.startsWith("OK=")) {
            return "FUEL(" + fuelTypeStr.substring(3) + ")";
        }
        return "ICE_OR_UNKNOWN";
    }

    /** 위험한 개인정보/쓰기 메서드가 아닌 화이트리스트 읽기 전용 무인자 getter 만 안전하게 호출한다. */
    private static String callSafeGetter(String className, Context context, String methodName) {
        try {
            Class<?> cls = Class.forName(className);
            Method m;
            try {
                m = cls.getMethod(methodName);
            } catch (NoSuchMethodException e) {
                return "NO_METHOD";
            }
            if (m.getReturnType() == Void.TYPE) return "SKIP_VOID";
            Object inst = null;
            if (!Modifier.isStatic(m.getModifiers())) {
                try {
                    Constructor<?> c = cls.getConstructor(Context.class);
                    inst = c.newInstance(context);
                } catch (NoSuchMethodException e) {
                    try {
                        inst = cls.getConstructor().newInstance();
                    } catch (NoSuchMethodException e2) {
                        return "NO_CTOR";
                    }
                }
            }
            Object v = m.invoke(inst);
            return statusOf(v);
        } catch (ClassNotFoundException e) {
            return "NO_CLASS";
        } catch (SecurityException e) {
            return "DENIED";
        } catch (Throwable t) {
            Throwable cause = t.getCause() != null ? t.getCause() : t;
            if (cause instanceof SecurityException) return "DENIED";
            return "ERR(" + cause.getClass().getSimpleName() + ")";
        }
    }

    private static String checkClassExist(String className) {
        try {
            Class.forName(className);
            return "OK";
        } catch (ClassNotFoundException e) {
            return "NO_CLASS";
        } catch (Throwable t) {
            return "ERR(" + t.getClass().getSimpleName() + ")";
        }
    }

    private static String checkMethodsExist(String className, String[] names) {
        try {
            Class<?> cls = Class.forName(className);
            StringBuilder sb = new StringBuilder();
            for (String n : names) {
                if (sb.length() > 0) sb.append(' ');
                boolean found = false;
                for (Method m : cls.getMethods()) {
                    if (m.getName().equals(n)) { found = true; break; }
                }
                sb.append(n).append('=').append(found ? "OK" : "NO_METHOD");
            }
            return sb.toString();
        } catch (ClassNotFoundException e) {
            return "NO_CLASS";
        } catch (Throwable t) {
            return "ERR(" + t.getClass().getSimpleName() + ")";
        }
    }

    /** 호출하지 않고 메서드 시그니처 이름만 수집(3열 시트 등 타차종 신규 메서드 발견용). */
    private static String findMatchingMethods(String className, String[] keywords) {
        try {
            Class<?> cls = Class.forName(className);
            List<String> hits = new ArrayList<String>();
            for (Method m : cls.getMethods()) {
                String mn = m.getName();
                if (mn.contains("IMEI") || mn.contains("Msisdn") || mn.contains("DigitalKey") || mn.contains("PCID")) continue;
                for (String kw : keywords) {
                    if (mn.contains(kw)) {
                        String sig = mn + "(" + m.getParameterTypes().length + "):" + m.getReturnType().getSimpleName();
                        if (!hits.contains(sig)) hits.add(sig);
                        break;
                    }
                }
                if (hits.size() >= 30) break;
            }
            return hits.isEmpty() ? "(없음)" : join(hits, ", ");
        } catch (ClassNotFoundException e) {
            return "NO_CLASS";
        } catch (Throwable t) {
            return "ERR(" + t.getClass().getSimpleName() + ")";
        }
    }

    /** StockCabin/StockBody 가 쓰는 바인더 TRANSACTION_* 번호가 이 차의 Stub 에 실제 존재하는지 검사. */
    private static int appendBinderSupport(StringBuilder sb) {
        String[][] checks = {
            {"com.hkmc.datc.IDATCService$Stub", "getTemperatureUnit", "getClimateType", "isFrontMTCType",
                "getClimateInfo", "supportFrontClimateControl", "setFrontClimateControl", "setVRClimateStatus",
                "setVRClimateFloatVal", "isAirPurifier", "getAirCleaningStepColor"},
            {"com.hkmc.bcm.IBCMService$Stub", "getDrvSeatHeatOption", "getDrvSeatHeatState",
                "getAstSeatHeatOption", "getAstSeatHeatState", "getRLSeatHeatOption", "getRLSeatHeatState",
                "getRRSeatHeatOption", "getRRSeatHeatState", "getStrgWhlHeatingOpt"},
            {"com.hkmc.vr.IVRService$Stub", "set_StrgWhlHeated_Cmd_AVN", "All_StrgWhlHeated_Req",
                "set_FLSeatHeatVRcmd_Cmd_AVN", "set_FRSeatHeatVRcmd_Cmd_AVN", "set_RearDefoggerVRcmd_Cmd_AVN"},
            {"com.hkmc.hev.IHEVService$Stub", "getHEVStatus", "registerHEVListener"},
            {"com.hkmc.telematics.hscan.tm_interface.ITM_HSCANService$Stub", "getOneTimeServiceData",
                "get10sFuelEconomy", "getCurrentFuelEconomy", "getDistanceEmptyInfo", "getOdometer"}
        };
        int missing = 0;
        for (String[] row : checks) {
            String stub = row[0];
            String shortName = stub.substring(stub.lastIndexOf('.') + 1);
            sb.append("  ").append(shortName).append(": ");
            Class<?> cls;
            try {
                cls = Class.forName(stub);
            } catch (ClassNotFoundException e) {
                sb.append("NO_CLASS\n");
                continue;
            } catch (Throwable t) {
                sb.append("ERR(").append(t.getClass().getSimpleName()).append(")\n");
                continue;
            }
            for (int i = 1; i < row.length; i++) {
                if (i > 1) sb.append(' ');
                String m = row[i];
                try {
                    Field f = cls.getDeclaredField("TRANSACTION_" + m);
                    f.setAccessible(true);
                    sb.append(m).append('=').append(f.getInt(null));
                } catch (NoSuchFieldException e) {
                    sb.append(m).append("=MISSING");
                    missing++;
                } catch (Throwable t) {
                    sb.append(m).append("=ERR");
                }
            }
            sb.append('\n');
        }
        return missing;
    }

    /** StockApps 에 정의된 모든 순정 앱 컴포넌트의 설치·exported·권한·버전을 일괄 점검. */
    private static int appendStockAppsAudit(Context app, StringBuilder sb) {
        PackageManager pm = app.getPackageManager();
        if (pm == null) {
            sb.append("  NO_PM\n");
            return 0;
        }
        int total = 0, ok = 0, missing = 0, blocked = 0;
        StringBuilder bad = new StringBuilder();
        try {
            for (Field f : StockApps.class.getDeclaredFields()) {
                if (!Modifier.isStatic(f.getModifiers()) || f.getType() != ComponentName.class) continue;
                f.setAccessible(true);
                ComponentName cn = (ComponentName) f.get(null);
                if (cn == null) continue;
                total++;
                try {
                    ActivityInfo ai = pm.getActivityInfo(cn, 0);
                    String ver = "";
                    try {
                        PackageInfo pi = pm.getPackageInfo(cn.getPackageName(), 0);
                        ver = pi != null && pi.versionName != null ? pi.versionName : "";
                    } catch (Throwable ignored) { }
                    if (!ai.exported || (ai.permission != null && !ai.permission.isEmpty())) {
                        blocked++;
                        bad.append("  ").append(f.getName()).append("=BLOCKED(exp=").append(ai.exported)
                            .append(",perm=").append(ai.permission == null ? "none" : ai.permission)
                            .append(",ver=").append(ver).append(") ").append(cn.flattenToShortString()).append('\n');
                    } else {
                        ok++;
                    }
                } catch (PackageManager.NameNotFoundException e) {
                    missing++;
                    bad.append("  ").append(f.getName()).append("=MISSING ").append(cn.flattenToShortString()).append('\n');
                } catch (Throwable t) {
                    blocked++;
                    bad.append("  ").append(f.getName()).append("=ERR(").append(t.getClass().getSimpleName()).append(")\n");
                }
            }
        } catch (Throwable t) {
            sb.append("  audit_err=").append(t.getClass().getSimpleName()).append('\n');
        }
        sb.append("  summary: total=").append(total).append(" ok=").append(ok)
            .append(" missing=").append(missing).append(" blocked=").append(blocked).append('\n');
        if (bad.length() > 0) sb.append(bad);
        return missing;
    }

    private static String appVersion(Context app) {
        try {
            PackageInfo pi = app.getPackageManager().getPackageInfo(app.getPackageName(), 0);
            return pi.versionName + "(" + pi.versionCode + ")";
        } catch (Throwable ignored) {
            return "?";
        }
    }

    private static String fmtDouble(double v) {
        return Double.isNaN(v) || Double.isInfinite(v) ? "NO_DATA" : String.format(Locale.US, "%.1f", v);
    }

    private static String safeStr(String s) {
        return s == null ? "" : s.trim();
    }

    private static String join(List<String> list, String sep) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) sb.append(sep);
            sb.append(list.get(i));
        }
        return sb.toString();
    }
}
