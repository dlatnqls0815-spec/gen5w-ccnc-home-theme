package io.github.k8home;

import android.content.Context;
import android.util.Log;

import org.json.JSONException;
import org.json.JSONObject;

import java.lang.reflect.Method;

/**
 * 시트 열선·통풍, 핸들 열선(순정 USMManager)과 앞좌석 공조 조작(순정 DATCManager), test66.
 * 차의 automotive 라이브러리 함수를 이름으로 부른다(K8 automotive.dex 에서 확인한 이름: setFrontSeatHeatDrvStep 등).
 * 펌웨어마다 다른 바인더 번호는 쓰지 않는다. 값의 뜻은 JacobPantuso/ccnc-gen5w(MIT) 의 정리를 따랐고,
 * 공조 값(켜기 1/끄기 0, 온도 올림 1/내림 2, 바람 2~9)은 그쪽도 "가정"이라 K8 실차 확인 전이다.
 *
 * 좌석 상태 값(SEAT_STATES): 2 끔, 3/4/5 통풍 1/2/3단, 6/7/8 열선 1/2/3단. 옵션: 0 없음, 1·2 열선, 3·4 통풍, 5·6 둘 다.
 */
final class StockCabin {
    private static final String TAG = "K8Cabin";
    // DATCFlag 번호(K8 automotive.odex 와 같은 값을 StockClimate 가 이미 읽고 있다).
    static final int C_TEMP = 0x2, C_TEMP_UP_DN = 0x3, C_BLOWER_LEVEL = 0x5, C_BLOWER_MODE = 0x6,
        C_AIR_CLEANING = 0x7, C_AUTO = 0x8, C_AC = 0x9, C_FRONT_DEFOG = 0xa, C_INTAKE = 0xb,
        C_OP_STATE = 0xc, C_SYNC = 0x16, C_TEMP_PS_UPDN = 0x31, C_TEMP_DR_UPDN = 0x32, C_OFF_REQ = 0x33;

    private final Context app;
    private Object usm;
    private android.os.IBinder bcmBinder, vrBinder;
    private int staticOptAttempts;
    private static final int MAX_STATIC_OPT_ATTEMPTS = 15;
    private boolean hadDatcBinder, hadBcmBinder, hadVrBinder;
    private int cachedFrontCtrl = -1, cachedFrontMtc = -1, cachedClimateType = -1, cachedPurifier = -1;
    private int cachedSwOpt = -1;
    private long lastWheel;
    private volatile boolean climateViaVr;
    private volatile int optDrv = -1, optAst = -1, optRl = -1, optRr = -1;
    private volatile Runnable pushCallback;
    private final java.util.concurrent.atomic.AtomicInteger frontDefogSeq = new java.util.concurrent.atomic.AtomicInteger();
    private final java.util.concurrent.atomic.AtomicInteger rearDefogSeq = new java.util.concurrent.atomic.AtomicInteger();
    private boolean txInited;
    // 차종·펌웨어 연식별로 달라질 수 있는 바인더 거래 번호는 차량 자체 automotive.jar Stub 에서 동적 조회(미발견 시 K8 기준값 폴백).
    private int txDatcReg = T_REGISTER_LISTENER, txDatcUnreg = T_UNREGISTER_LISTENER,
        txOnTempInfo = 1, txOnDatcStatus = 3,
        txTempUnit = T_TEMPERATURE_UNIT, txClimateType = T_CLIMATE_TYPE, txIsFrontMtc = T_IS_FRONT_MTC,
        txGetInfo = T_GET_INFO, txSetVrStatus = T_SET_VR_STATUS, txAirColor = T_AIR_CLEANING_STEP_COLOR,
        txSupportFront = T_SUPPORT_FRONT, txSetFrontCtrl = T_SET_FRONT_CONTROL,
        txSetVrFloat = T_SET_VR_FLOAT, txIsPurifier = T_IS_AIR_PURIFIER;
    private int txBcmReg = 1, txBcmUnreg = 2,
        txBcmDrvOpt = B_DRV_OPT, txBcmDrvState = B_DRV_STATE,
        txBcmAstOpt = B_AST_OPT, txBcmAstState = B_AST_STATE,
        txBcmRlOpt = B_RL_OPT, txBcmRlState = B_RL_STATE,
        txBcmRrOpt = B_RR_OPT, txBcmRrState = B_RR_STATE,
        txBcmWheelOpt = B_WHEEL_OPT, txBcmRemoteHeat = 20;
    private int txVrReg = 1, txVrUnreg = 2,
        txVrWheel = V_WHEEL, txVrWheelReq = 23, txVrFlSeat = V_FL_SEAT, txVrFrSeat = V_FR_SEAT,
        txVrRearDefog = V_REAR_DEFOG, txVrExistRearDefog = VR_EXIST_REAR_DEFOG;

    StockCabin(Context context) {
        app = context.getApplicationContext();
    }

    void setPushCallback(Runnable cb) {
        pushCallback = cb;
    }

    private void notifyPush() {
        Runnable cb = pushCallback;
        if (cb != null) cb.run();
    }

    private static int resolveTx(String stubClass, String method, int fallback) {
        try {
            java.lang.reflect.Field f = Class.forName(stubClass).getDeclaredField("TRANSACTION_" + method);
            f.setAccessible(true);
            return f.getInt(null);
        } catch (Throwable ignored) {
            return fallback;
        }
    }

    private void ensureTx() {
        if (txInited) return;
        txInited = true;
        String dStub = "com.hkmc.datc.IDATCService$Stub";
        txDatcReg = resolveTx(dStub, "registerDATCListener", T_REGISTER_LISTENER);
        txDatcUnreg = resolveTx(dStub, "unregisterDATCListener", T_UNREGISTER_LISTENER);
        String dlStub = "com.hkmc.datc.IDATCListener$Stub";
        txOnTempInfo = resolveTx(dlStub, "onTemperatureInformation", 1);
        txOnDatcStatus = resolveTx(dlStub, "onDatcStatus", 3);
        txTempUnit = resolveTx(dStub, "getTemperatureUnit", T_TEMPERATURE_UNIT);
        txClimateType = resolveTx(dStub, "getClimateType", T_CLIMATE_TYPE);
        txIsFrontMtc = resolveTx(dStub, "isFrontMTCType", T_IS_FRONT_MTC);
        txGetInfo = resolveTx(dStub, "getClimateInfo", T_GET_INFO);
        txSetVrStatus = resolveTx(dStub, "setVRClimateStatus", T_SET_VR_STATUS);
        txAirColor = resolveTx(dStub, "getAirCleaningStepColor", T_AIR_CLEANING_STEP_COLOR);
        txSupportFront = resolveTx(dStub, "supportFrontClimateControl", T_SUPPORT_FRONT);
        txSetFrontCtrl = resolveTx(dStub, "setFrontClimateControl", T_SET_FRONT_CONTROL);
        txSetVrFloat = resolveTx(dStub, "setVRClimateFloatVal", T_SET_VR_FLOAT);
        txIsPurifier = resolveTx(dStub, "isAirPurifier", T_IS_AIR_PURIFIER);

        String bStub = "com.hkmc.bcm.IBCMService$Stub";
        txBcmReg = resolveTx(bStub, "registerBCMListener", 1);
        txBcmUnreg = resolveTx(bStub, "unregisterBCMListener", 2);
        txBcmDrvOpt = resolveTx(bStub, "getDrvSeatHeatOption", B_DRV_OPT);
        txBcmDrvState = resolveTx(bStub, "getDrvSeatHeatState", B_DRV_STATE);
        txBcmAstOpt = resolveTx(bStub, "getAstSeatHeatOption", B_AST_OPT);
        txBcmAstState = resolveTx(bStub, "getAstSeatHeatState", B_AST_STATE);
        txBcmRlOpt = resolveTx(bStub, "getRLSeatHeatOption", B_RL_OPT);
        txBcmRlState = resolveTx(bStub, "getRLSeatHeatState", B_RL_STATE);
        txBcmRrOpt = resolveTx(bStub, "getRRSeatHeatOption", B_RR_OPT);
        txBcmRrState = resolveTx(bStub, "getRRSeatHeatState", B_RR_STATE);
        txBcmWheelOpt = resolveTx(bStub, "getStrgWhlHeatingOpt", B_WHEEL_OPT);
        txBcmRemoteHeat = resolveTx("com.hkmc.bcm.IBCMListener$Stub", "onRemoteTeleHeatingStatusChanged", 20);

        String vStub = "com.hkmc.vr.IVRService$Stub";
        txVrReg = resolveTx(vStub, "addListener", 1);
        txVrUnreg = resolveTx(vStub, "removeListener", 2);
        txVrWheel = resolveTx(vStub, "set_StrgWhlHeated_Cmd_AVN", V_WHEEL);
        txVrWheelReq = resolveTx(vStub, "All_StrgWhlHeated_Req", 23);
        txVrFlSeat = resolveTx(vStub, "set_FLSeatHeatVRcmd_Cmd_AVN", V_FL_SEAT);
        txVrFrSeat = resolveTx(vStub, "set_FRSeatHeatVRcmd_Cmd_AVN", V_FR_SEAT);
        txVrRearDefog = resolveTx(vStub, "set_RrDefogger_Cmd_AVN", V_REAR_DEFOG);
        txVrExistRearDefog = resolveTx("com.hkmc.vr.IVRListener$Stub", "onExist_C_RrDefoggerCmdAVN", VR_EXIST_REAR_DEFOG);

        Log.i(TAG, "tx datc(sup=" + txSupportFront + ",set=" + txSetFrontCtrl + ",vrS=" + txSetVrStatus
            + ",vrF=" + txSetVrFloat + ",mtc=" + txIsFrontMtc + ") bcm(drv=" + txBcmDrvOpt + ",rl=" + txBcmRlOpt
            + ") vr(fl=" + txVrFlSeat + ",wh=" + txVrWheel + ",rdef=" + txVrRearDefog + ")");
    }

    private Object usm() {
        if (usm == null) {
            try {
                usm = Class.forName("com.hkmc.usm.USMManager").getConstructor(Context.class).newInstance(app);
            } catch (Throwable failure) {
                Log.w(TAG, "USMManager unavailable", failure);
            }
        }
        return usm;
    }

    /** 활성 Binder 생존 확인 후 죽은 바인더는 리스너 재등록 및 미해결 정적 옵션 재조회 예산을 초기화한다. */
    void checkBindersAndReconnect() {
        boolean reconnected = false;
        if (hadDatcBinder && (datcBinder == null || !datcBinder.isBinderAlive())) {
            Log.w(TAG, "DATC binder died; re-registering listener");
            datcBinder = null;
            listen(true);
            reconnected = true;
        }
        if ((hadBcmBinder && (bcmBinder == null || !bcmBinder.isBinderAlive()))
            || (hadVrBinder && (vrBinder == null || !vrBinder.isBinderAlive()))) {
            Log.w(TAG, "BCM/VR binder died; re-registering listeners");
            if (bcmBinder != null && !bcmBinder.isBinderAlive()) bcmBinder = null;
            if (vrBinder != null && !vrBinder.isBinderAlive()) vrBinder = null;
            listenVr(true);
            reconnected = true;
        }
        if (reconnected) staticOptAttempts = 0;
    }

    private void refreshStaticOpts(Object u) {
        boolean allKnown = optDrv >= 0 && optAst >= 0 && optRl >= 0 && optRr >= 0 && cachedSwOpt >= 0
            && cachedFrontCtrl >= 0 && cachedFrontMtc >= 0 && cachedClimateType >= 0 && cachedPurifier >= 0;
        if (allKnown || staticOptAttempts >= MAX_STATIC_OPT_ATTEMPTS) return;
        staticOptAttempts++;
        // 각 정적 차량 사양을 개별 캐시해 부팅 직후 늦게 준비되는 서비스(뒷좌석·공기청정·DATC)가 -1 로 고착되지 않게 한다.
        if (optDrv < 0 || optAst < 0) {
            int dOpt = getInt(u, "getFrontSeatHeat_DrvOption"), aOpt = getInt(u, "getFrontSeatHeat_AstOption");
            boolean viaBcm = dOpt <= 0 && aOpt <= 0;
            if (viaBcm) {
                int bD = bcmInt(txBcmDrvOpt);
                int bA = bcmInt(txBcmAstOpt);
                if (bD >= 0 || bA >= 0) {
                    frontViaBcm = true;
                    dOpt = bD;
                    aOpt = bA;
                }
            } else {
                frontViaBcm = false;
            }
            if (dOpt >= 0) optDrv = dOpt;
            if (aOpt >= 0) optAst = aOpt;
        }
        if (optRl < 0 || optRr < 0) {
            int rLOpt = getInt(u, "getRearSeatHeat_LeftOption");
            int rROpt = getInt(u, "getRearSeatHeat_RightOption");
            if (rLOpt <= 0 && rROpt <= 0) {
                int bRl = bcmInt(txBcmRlOpt), bRr = bcmInt(txBcmRrOpt);
                if (bRl > 0 || bRr > 0) { rLOpt = bRl; rROpt = bRr; }
                else {
                    if (rLOpt < 0 && bRl >= 0) rLOpt = bRl;
                    if (rROpt < 0 && bRr >= 0) rROpt = bRr;
                }
            }
            if (rLOpt >= 0) optRl = rLOpt;
            if (rROpt >= 0) optRr = rROpt;
        }
        if (cachedSwOpt < 0) {
            int sOpt = getInt(u, "getSWRC_SteeringwheelHeatingOpt");
            if (sOpt <= 0) {
                int bSw = bcmInt(txBcmWheelOpt);
                if (bSw == 1) { sOpt = 1; wheelViaVr = true; }
                else if (sOpt < 0 && bSw >= 0) sOpt = bSw;
            }
            if (sOpt >= 0) cachedSwOpt = sOpt;
        }
        if (cachedFrontCtrl < 0) cachedFrontCtrl = datcCall(txSupportFront);
        if (cachedFrontMtc < 0) cachedFrontMtc = datcCall(txIsFrontMtc);
        if (cachedClimateType < 0) cachedClimateType = datcCall(txClimateType);
        if (cachedPurifier < 0) cachedPurifier = datcCall(txIsPurifier);
    }

    private static int getInt(Object target, String name) {
        if (target == null) return -1;
        try {
            Object value = target.getClass().getMethod(name).invoke(target);
            return value instanceof Integer ? (Integer) value : value instanceof Boolean ? ((Boolean) value ? 1 : 0) : -1;
        } catch (Throwable failure) {
            return -1;
        }
    }

    private static int getInt(Object target, String name, int arg) {
        if (target == null) return -1;
        try {
            Object value = target.getClass().getMethod(name, int.class).invoke(target, arg);
            return value instanceof Integer ? (Integer) value : -1;
        } catch (Throwable failure) {
            return -1;
        }
    }

    private static boolean call(Object target, String name, Class<?>[] types, Object... args) {
        if (target == null) return false;
        try {
            Method method = target.getClass().getMethod(name, types);
            method.invoke(target, args);
            StringBuilder text = new StringBuilder();
            for (Object arg : args) text.append(text.length() == 0 ? "" : ",").append(arg);
            Log.i(TAG, "SENT " + name + "(" + text + ")");
            return true;
        } catch (Throwable failure) {
            Log.w(TAG, name + " refused", failure);
            return false;
        }
    }

    /** 정규화된 ClimateState.Builder 에 시트·공조 전체 상태를 채운다. */
    void fillState(ClimateState.Builder b) {
        ensureTx();
        Object u = usm();
        refreshStaticOpts(u);
        b.drvOpt = frontOption(true);
        b.astOpt = frontOption(false);
        if (frontSeatsFromVr()) {
            b.drv = vrDrvState;
            b.ast = vrAstState;
        } else if (frontViaBcm) {
            b.drv = bcmInt(txBcmDrvState);
            b.ast = bcmInt(txBcmAstState);
        } else {
            b.drv = getInt(u, "getFrontSeatHeat_DrvState");
            b.ast = getInt(u, "getFrontSeatHeat_AstState");
        }
        int rlState = getInt(u, "getRearSeatHeat_LeftState");
        int rrState = getInt(u, "getRearSeatHeat_RightState");
        if (rlState < 0 && optRl > 0) rlState = bcmInt(txBcmRlState);
        if (rrState < 0 && optRr > 0) rrState = bcmInt(txBcmRrState);
        b.rlOpt = ClimateState.seatOptionOrNone(optRl); b.rl = rlState;
        b.rrOpt = ClimateState.seatOptionOrNone(optRr); b.rr = rrState;
        b.swOpt = cachedSwOpt;
        b.swInf = getInt(u, "getSWRC_SteeringwheelHeatingSWInf");
        b.wheelState = wheelState;
        b.swStep1 = getInt(u, "getSWRC_SteeringwheelHeatIndStep1");
        b.swStep2 = getInt(u, "getSWRC_SteeringwheelHeatIndStep2");
        b.rearDefog = rearDefogState;
        b.rearDefogOpt = rearDefogExist;

        int frontCtrl = cachedFrontCtrl;
        int frontMtc = cachedFrontMtc;
        boolean hasDatc = frontCtrl >= 0 || liveKnown || (datcBinder != null && datcBinder.isBinderAlive());
        climateViaVr = frontCtrl != 1 && frontMtc != 1 && txSetVrStatus > 0 && hasDatc;
        b.frontControl = frontCtrl;
        b.frontMtc = frontMtc;
        b.climateMode = frontCtrl == 1 ? "front" : (climateViaVr ? "vr" : "none");
        b.climateType = cachedClimateType;
        b.purifier = cachedPurifier;
        b.airQuality = datcInfo(0x22);
        b.airColor = datcCall(txAirColor);

        int infoMode = datcInfo(C_BLOWER_MODE);
        int rawIntake = datcInfo(C_INTAKE);
        int normIntake = ClimateState.normalizeIntake(rawIntake);
        if (normIntake >= 0) b.intake = normIntake;
        if (infoMode >= 0) b.mode = infoMode;
        int normBlower = ClimateState.normalizeBlower(datcInfo(C_BLOWER_LEVEL));
        if (normBlower >= 0) b.blower = normBlower;
        b.drRaw = datcInfo(0x1c);
        b.psRaw = datcInfo(0x1d);
        int normUnit = ClimateState.normalizeUnit(datcCall(txTempUnit));
        if (normUnit >= 0) b.unit = normUnit;

        int effMode = infoMode;
        int power = -1;
        if (liveKnown) {
            synchronized (live) {
                int ac = live.optInt("ac", -1);
                if (ac >= 0) b.ac = ac;
                int auto = live.optInt("auto", -1);
                if (auto >= 0) b.auto = auto;
                int autoStep = live.optInt("autoStep", -1);
                if (autoStep >= 0) b.autoStep = autoStep;
                int autoText = live.optInt("autoText", -1);
                if (autoText >= 0) b.autoText = autoText;
                int lv = live.optInt("blowerLevel", -1);
                if (lv >= 0) {
                    int nlv = ClimateState.normalizeBlower(lv);
                    if (nlv >= 0) b.blower = nlv;
                }
                int op = live.optInt("op", -1);
                if (op >= 0) { power = (op == 1 ? 1 : 0); b.power = power; }
                double dr = ClimateState.cabinTempFromStock(live.optDouble("drTemp", Double.NaN));
                double ps = ClimateState.cabinTempFromStock(live.optDouble("psTemp", Double.NaN));
                if (ClimateState.validCabinTemp(dr)) b.driver = dr;
                if (ClimateState.validCabinTemp(ps)) b.passenger = ps;
                double amb = live.optDouble("outTemp", Double.NaN);
                if (ClimateState.validTemp(amb) && !ClimateState.validTemp(b.outside)) b.outside = amb;
                int md = live.optInt("modeDrive", -1);
                if (md >= 1) { effMode = md; b.mode = md; }
                int ar = live.optInt("airCleanInd", -1);
                int normAir = ClimateState.normalizeAirClean(ar);
                if (normAir >= 0) b.airClean = normAir;
                int in = live.optInt("intakeRaw", -1);
                int normLiveIntake = ClimateState.normalizeIntake(in);
                if (normLiveIntake >= 0) b.intake = normLiveIntake;
                if (live.has("sync")) b.sync = live.optInt("sync", -1);
                JSONObject liveCopy = new JSONObject();
                java.util.Iterator<?> it = live.keys();
                while (it.hasNext()) {
                    String k = String.valueOf(it.next());
                    try { liveCopy.put(k, live.opt(k)); } catch (JSONException ignored) { }
                }
                b.liveJson = liveCopy.toString();
                if (ClimateState.noClimateData(live.optInt("ac", -1), live.optInt("auto", -1), live.optInt("sync", -1))) {
                    b.climateMode = "nodata";
                    b.driver = b.passenger = Double.NaN;
                    b.ac = b.auto = b.sync = b.blower = b.mode = b.intake = b.power = -1;
                    b.drRaw = b.psRaw = -1;
                    b.defog = -1;
                    return;
                }
            }
        }
        b.defog = resolveFrontDefog(effMode >= 0 ? effMode : b.mode, power >= 0 ? power : b.power);
    }

    /** 화면에 보낼 상태. 읽을 수 없는 값은 -1. */
    JSONObject snapshot() {
        ClimateState.Builder b = new ClimateState.Builder();
        fillState(b);
        return b.build().toCabinJson();
    }

    static int seatSteps(int option) {
        return option == 1 || option == 3 || option == 5 ? 2 : 3;
    }

    /** 좌석 버튼: 3단계(열선 8→7→6→2, 통풍 5→4→3→2) / 2단계(opt 1·5 열선 8→6→2, opt 3·5 통풍 5→3→2) 차량 사양에 맞춰 순환. */
    boolean seat(String which, boolean heat, int current) {
        ensureTx();
        int opt = "drv".equals(which) ? frontOption(true) : "ast".equals(which) ? frontOption(false)
            : "rl".equals(which) ? optRl : "rr".equals(which) ? optRr : -1;
        boolean twoStep = seatSteps(opt) == 2;
        int[] cycle = heat
            ? (twoStep ? new int[] {8, 6, 2} : new int[] {8, 7, 6, 2})
            : (twoStep ? new int[] {5, 3, 2} : new int[] {5, 4, 3, 2});
        int cur = current;
        if (twoStep && heat && cur == 7) cur = 8;   // 2단계 좌석에서 일부 ECU 가 강단을 7 로 보고해도 약단(6)으로 넘어가게
        if (twoStep && !heat && cur == 4) cur = 5;
        int next = cycle[0];
        for (int i = 0; i < cycle.length - 1; i++) if (cycle[i] == cur) next = cycle[i + 1];
        if (cur == cycle[cycle.length - 2]) next = 2;
        if ((frontViaBcm || frontSeatsFromVr()) && ("drv".equals(which) || "ast".equals(which))) return vrSend("drv".equals(which) ? txVrFlSeat : txVrFrSeat, next);
        String method = "drv".equals(which) ? "setFrontSeatHeatDrvStep" : "ast".equals(which) ? "setFrontSeatHeatAstStep"
            : "rl".equals(which) ? "setRearSeatHeatLeftStep" : "rr".equals(which) ? "setRearSeatHeatRightStep" : null;
        return method != null && call(usm(), method, new Class<?>[] {int.class}, next);
    }

    // 1.0.11: 핸들 열선 뗌(0) 예약 전용 스레드. 전엔 시트 창 작업 스레드에 예약해 0.15초 안에 시트를 닫으면
    // quitSafely() 가 미래 메시지를 버려 누름(1)만 가고 뗌(0)이 빠졌다. 다른 작업에 밀리지 않게 따로 둔다(보내는 값·횟수는 그대로).
    private static android.os.Handler releaseHandler;

    private static synchronized android.os.Handler releaseHandler() {
        if (releaseHandler == null) {
            android.os.HandlerThread t = new android.os.HandlerThread("k8home-cabin-release");
            t.start();
            releaseHandler = new android.os.Handler(t.getLooper());
        }
        return releaseHandler;
    }

    /** 핸들 열선은 누름(1)·뗌(0) 버튼이다. 0.15초 뒤 뗀다(시트를 닫아도 빠지지 않게 전용 스레드에서). */
    boolean wheel() {
        ensureTx();
        if (wheelViaVr) {   // 순정 음성 경로: 켜기 1, 끄기 0(실차 확인)
            final int want = wheelState == 1 ? 0 : 1;
            wheelHeard = false;
            boolean sent = vrSend(txVrWheel, want);
            // 상태는 바뀔 때만 알려 준다: 처음 상태를 모를 때 "켜기"를 보냈는데 1초 안에 알림이 없으면 이미 켜져 있던 것이다.
            // (화면 상태만 고친다. 시트를 바로 닫아도 남게 뒷유리 열선처럼 공용 스레드에서)
            MediaWork.HANDLER.postDelayed(new Runnable() {
                @Override public void run() { if (!wheelHeard) wheelState = want; }
            }, 1000);
            return sent;
        }
        final Object u = usm();
        long now = System.currentTimeMillis();
        if (u == null || now - lastWheel < 800) return false;
        lastWheel = now;
        boolean sent = call(u, "setSWRC_SteeringwheelWarmerSet", new Class<?>[] {int.class}, 1);
        releaseHandler().postDelayed(new Runnable() {
            @Override public void run() { call(u, "setSWRC_SteeringwheelWarmerSet", new Class<?>[] {int.class}, 0); }
        }, 150);
        return sent;
    }

    /** 앞좌석 공조 한 번 보내기(화면 지원 차=setFrontClimateControl, 미지원 DATC 차=순정 VR 공조 경로 setVRClimateStatus/FloatVal). */
    boolean climate(int control, int value) {
        ensureTx();
        if (control == C_OFF_REQ || control == C_AUTO || (control == C_BLOWER_MODE && value >= 1 && value <= 4)) {
            frontDefogIntent = -1;
            // 1.0.11(사용자 승인 2026-12-11): 앞유리 서리 제거 1.5초 보정이 기다리는 중이면 취소한다
            // (전엔 그 사이 끈 공조·바꾼 바람 방향 위에 1.5초 뒤 앞유리 바람을 다시 보냈다)
            frontDefogSeq.incrementAndGet();
        }
        if (!climateViaVr) {
            boolean ok = datcTransact(txSetFrontCtrl, control, value) != Integer.MIN_VALUE;
            Log.i(TAG, (ok ? "SENT" : "FAILED") + " setFrontClimateControl(" + control + "," + value + ")");
            return ok;
        }
        if (control == C_TEMP_DR_UPDN || control == C_TEMP_PS_UPDN) {
            boolean isDrv = control == C_TEMP_DR_UPDN;
            int seatPos = isDrv ? 1 : 2;
            double cur = Double.NaN;
            synchronized (live) { cur = live.optDouble(isDrv ? "drTemp" : "psTemp", Double.NaN); }
            if (cur > 10.0 && cur < 40.0) {
                float target = (float) (Math.round((cur + (value == 1 ? 0.5 : -0.5)) * 2.0) / 2.0);
                if (target < 14.5f) target = 14.5f;
                if (target > 32.5f) target = 32.5f;
                boolean ok = datcTransactFloat(txSetVrFloat, C_TEMP, target, seatPos) != Integer.MIN_VALUE;
                Log.i(TAG, (ok ? "SENT" : "FAILED") + " setVRClimateFloatVal(" + C_TEMP + "," + target + "," + seatPos + ")");
                return ok;
            }
            boolean ok = datcTransact(txSetVrStatus, C_TEMP_UP_DN, value, seatPos) != Integer.MIN_VALUE;
            Log.i(TAG, (ok ? "SENT" : "FAILED") + " setVRClimateStatus(TEMP_UP_DN," + value + "," + seatPos + ")");
            return ok;
        }
        int vrFlag = control == C_OFF_REQ ? C_OP_STATE : control;
        int vrVal = control == C_OFF_REQ ? 0 : value;
        boolean ok = datcTransact(txSetVrStatus, vrFlag, vrVal, -1) != Integer.MIN_VALUE;
        Log.i(TAG, (ok ? "SENT" : "FAILED") + " setVRClimateStatus(" + vrFlag + "," + vrVal + ",-1)");
        return ok;
    }

    // IDATCService$Stub 기본 거래 번호(K8 automotive.dex 기준 폴백 — 실행 시 ensureTx()가 차량 Stub 에서 동적 조회)
    static final int T_TEMPERATURE_UNIT = 3, T_CLIMATE_TYPE = 31, T_IS_FRONT_MTC = 36, T_GET_INFO = 38,
        T_SET_VR_STATUS = 40, T_AIR_CLEANING_STEP_COLOR = 61, T_SUPPORT_FRONT = 64, T_SET_FRONT_CONTROL = 65,
        T_SET_VR_FLOAT = 67, T_IS_AIR_PURIFIER = 71;
    private static final String DATC_SERVICE = "com.hkmc.micom.datc", DATC_DESCRIPTOR = "com.hkmc.datc.IDATCService";
    private android.os.IBinder datcBinder;

    private int datcInfo(int flag) {
        int v = datcTransact(txGetInfo, flag);
        return v == Integer.MIN_VALUE ? -1 : v;
    }

    private int datcCall(int code) {
        int v = datcTransact(code);
        return v == Integer.MIN_VALUE ? -1 : v;
    }

    // 실시간 공조 값: 순정 공조 화면(HKMC_Climate)처럼 IDATCListener 를 서비스에 직접 붙인다(DATCManager 는 일반 앱에서 NPE).
    // onDatcStatus(3) 로 DatcStatus 가 온다(A/C·AUTO·AUTO 단계·온도·바람·풍향·내외기·켜짐·공기질).
    private static final String LISTENER_DESCRIPTOR = "com.hkmc.datc.IDATCListener";
    static final int T_REGISTER_LISTENER = 1, T_UNREGISTER_LISTENER = 2;
    private final JSONObject live = new JSONObject();
    private volatile boolean liveKnown;
    private final android.os.Binder listener = new android.os.Binder() {
        @Override protected boolean onTransact(int code, android.os.Parcel data, android.os.Parcel reply, int flags) {
            if (code == INTERFACE_TRANSACTION) { reply.writeString(LISTENER_DESCRIPTOR); return true; }
            try {
                data.enforceInterface(LISTENER_DESCRIPTOR);
                if (code == txOnDatcStatus && data.readInt() != 0) readStatus(data);
                else if (code == txOnTempInfo) readTemperatures(data);
            } catch (Throwable failure) {
                Log.w(TAG, "datc listener " + code + ": " + failure);
            }
            if (reply != null) reply.writeNoException();
            return true;
        }
    };
    private static final String[][] STATUS = {
        {"ac", "getAirconOnOff"}, {"auto", "getAuto"}, {"autoStep", "getAutoStep"}, {"autoText", "getMltAutoBlrTxt"},
        {"blowerAuto", "getFrontBlwAutoDisp"}, {"modeAuto", "getModeAutoDisp"}, {"blowerLevel", "getMainBlowerLevel"},
        {"modeDrive", "getModeDrive"}, {"intakeRaw", "getIntake"}, {"op", "getOperationStatus"}, {"aqi", "getAQIvalue"},
        {"sync", "getDual"}, {"driverOnly", "getDriverOnly"}, {"heat", "getHeatOnOff"}, {"ionClean", "getIonClean"},
        {"drTemp", "getDrTempC"}, {"psTemp", "getPsTempC"}, {"outTemp", "getAmbientTempC"}, {"syncDisp", "getSyncDisp"}, {"airCleanInd", "getArClnIND"}, {"aqs", "getAQS"},
        {"adsDisp", "getADSDisp"}, {"adsStatus", "getADSOnOffStatus"}, {"autoDefogBlink", "getAutoDefogBlink"}};

    private void readStatus(android.os.Parcel data) throws Exception {
        Class<?> type = Class.forName("com.hkmc.datc.DatcStatus");
        Object creator = type.getField("CREATOR").get(null);
        Object status = creator.getClass().getMethod("createFromParcel", android.os.Parcel.class).invoke(creator, data);
        synchronized (live) {
            for (String[] f : STATUS) {
                try { live.put(f[0], type.getMethod(f[1]).invoke(status)); } catch (Throwable ignored) { }
            }
        }
        liveKnown = true;
        Log.i(TAG, "datc status " + live);
        notifyPush();
    }

    /** onTemperatureInformation(float,int ×8): 온도 ▲▼ 는 DatcStatus 가 아니라 이것으로 온다(2026-11-27 차). */
    private void readTemperatures(android.os.Parcel data) {
        StringBuilder raw = new StringBuilder();
        float[] f = new float[8];
        int[] n = new int[8];
        for (int i = 0; i < 8; i++) { f[i] = data.readFloat(); n[i] = data.readInt(); raw.append(f[i]).append('/').append(n[i]).append(' '); }
        Log.i(TAG, "datc temps " + raw);
        synchronized (live) {
            try { live.put("drTemp", f[0]).put("psTemp", f[2]); } catch (JSONException ignored) { }
        }
        liveKnown = true;
        notifyPush();
    }

    /** 공조 리스너 붙이기(창이 뜰 때) / 떼기(닫을 때). */
    void listen(boolean on) {
        ensureTx();
        int r = datcTransactBinder(on ? txDatcReg : txDatcUnreg, listener);
        if (on && datcBinder != null && datcBinder.isBinderAlive()) hadDatcBinder = true;
        else if (!on) hadDatcBinder = false;
        Log.i(TAG, (on ? "register" : "unregister") + " datc listener -> " + r);
    }

    private int datcTransactBinder(int code, android.os.IBinder binder) {
        try {
            if (datcBinder == null || !datcBinder.isBinderAlive()) {
                datcBinder = (android.os.IBinder) Class.forName("android.os.ServiceManager")
                    .getMethod("getService", String.class).invoke(null, DATC_SERVICE);
            }
            if (datcBinder == null) return Integer.MIN_VALUE;
            android.os.Parcel data = android.os.Parcel.obtain(), reply = android.os.Parcel.obtain();
            try {
                data.writeInterfaceToken(DATC_DESCRIPTOR);
                data.writeStrongBinder(binder);
                datcBinder.transact(code, data, reply, 0);
                reply.readException();
                return reply.dataAvail() >= 4 ? reply.readInt() : 0;
            } finally {
                data.recycle();
                reply.recycle();
            }
        } catch (Throwable failure) {
            Log.w(TAG, "datc listener transact " + code + " failed: " + failure);
            return Integer.MIN_VALUE;
        }
    }

    private android.os.IBinder cachedBinder(String service) throws Exception {
        if (BCM.equals(service)) {
            if (bcmBinder == null || !bcmBinder.isBinderAlive()) {
                bcmBinder = (android.os.IBinder) Class.forName("android.os.ServiceManager")
                    .getMethod("getService", String.class).invoke(null, BCM);
            }
            return bcmBinder;
        }
        if (VR.equals(service)) {
            if (vrBinder == null || !vrBinder.isBinderAlive()) {
                vrBinder = (android.os.IBinder) Class.forName("android.os.ServiceManager")
                    .getMethod("getService", String.class).invoke(null, VR);
            }
            return vrBinder;
        }
        return (android.os.IBinder) Class.forName("android.os.ServiceManager")
            .getMethod("getService", String.class).invoke(null, service);
    }

    /** 순정 서비스 바인더 직접 거래(읽기 전용 getter 용). 결과 int, 실패면 Integer.MIN_VALUE. */
    private int serviceInt(String service, String descriptor, int code, int... args) {
        try {
            android.os.IBinder b = cachedBinder(service);
            if (b == null) return Integer.MIN_VALUE;
            android.os.Parcel data = android.os.Parcel.obtain(), reply = android.os.Parcel.obtain();
            try {
                data.writeInterfaceToken(descriptor);
                for (int a : args) data.writeInt(a);
                b.transact(code, data, reply, 0);
                reply.readException();
                return reply.dataAvail() >= 4 ? reply.readInt() : 0;
            } finally {
                data.recycle();
                reply.recycle();
            }
        } catch (Throwable failure) {
            Log.w(TAG, service + " " + code + " failed: " + failure);
            return Integer.MIN_VALUE;
        }
    }

    // 앞좌석·뒷좌석·핸들 BCM 기본 거래 번호(실행 시 ensureTx()가 동적 조회)
    static final String BCM = "com.hkmc.micom.bcm", BCM_DESCRIPTOR = "com.hkmc.bcm.IBCMService";
    static final int B_DRV_OPT = 20, B_DRV_STATE = 21, B_AST_OPT = 22, B_AST_STATE = 23,
        B_RL_OPT = 24, B_RL_STATE = 25, B_RR_OPT = 26, B_RR_STATE = 27, B_WHEEL_OPT = 62;

    private volatile boolean frontViaBcm, wheelViaVr;

    // 1.0.158(이슈 #21, 베뉴): 앞좌석 사양을 USM·BCM 둘 다 "없음"이라 해도 순정 음성 서비스가 따로 알려 준다
    // (IVRListener 26·27 = 사양, 28·29 = 상태, 42·44 = 열선 명령 신호 있음). 그때는 아반떼 N 과 같은 음성 경로로 보낸다.
    private volatile int vrDrvOpt = -1, vrAstOpt = -1, vrDrvState = -1, vrAstState = -1, vrDrvCmd = -1, vrAstCmd = -1;

    private boolean frontSeatsFromVr() {
        return ClimateState.seatsFromVr(optDrv, optAst, vrDrvOpt, vrAstOpt);
    }

    private int frontOption(boolean driver) {
        return ClimateState.seatOptionOrNone(frontSeatsFromVr() ? (driver ? vrDrvOpt : vrAstOpt) : (driver ? optDrv : optAst));
    }

    /** 음성 서비스가 알린 앞좌석 값. 로그는 한 번에 쏟아져 줄이 잘리므로(#21) 모아서 한 줄로 따로 남긴다. */
    private void vrSeatEvent(int code, int v) {
        if (code == 26) vrDrvOpt = v;
        else if (code == 27) vrAstOpt = v;
        else if (code == 28) vrDrvState = v;
        else if (code == 29) vrAstState = v;
        else if (code == 42) vrDrvCmd = v;
        else if (code == 44) vrAstCmd = v;
        else return;
        if (capsPosted.compareAndSet(false, true)) {
            MediaWork.HANDLER.postDelayed(new Runnable() {
                @Override public void run() {
                    capsPosted.set(false);
                    Log.i("K8ClimateCtrl", "seats usm/bcm=" + optDrv + "/" + optAst + " vrOpt=" + vrDrvOpt + "/" + vrAstOpt
                        + " vrState=" + vrDrvState + "/" + vrAstState + " vrCmd=" + vrDrvCmd + "/" + vrAstCmd
                        + " useVr=" + frontSeatsFromVr());
                }
            }, 1200);
        }
        if (code <= 29) notifyPush();
    }

    private final java.util.concurrent.atomic.AtomicBoolean capsPosted = new java.util.concurrent.atomic.AtomicBoolean();

    private int bcmInt(int code) {
        int v = serviceInt(BCM, BCM_DESCRIPTOR, code);
        return v == Integer.MIN_VALUE ? -1 : v;
    }

    // 앞좌석 열선·통풍 보내기: 순정 음성 명령 경로(IVRService set_FLSeatHeatVRcmd_Cmd_AVN 30 / FR 31, 값 = 좌석 상태 2~8).
    static final String VR = "com.hkmc.vr", VR_DESCRIPTOR = "com.hkmc.vr.IVRService";
    static final int V_FL_SEAT = 30, V_FR_SEAT = 31, V_WHEEL = 16, V_REAR_DEFOG = 15;
    static final int VR_EXIST_REAR_DEFOG = 36;   // IVRListener.onExist_C_RrDefoggerCmdAVN

    // 핸들 열선 상태: 음성 서비스 리스너(IVRListener)로 온다. All_StrgWhlHeated_Req(23) 로 물으면 답이 온다.
    private static final String VR_LISTENER = "com.hkmc.vr.IVRListener";
    private volatile int wheelState = -1;
    private volatile boolean wheelHeard;
    private final android.os.Binder vrListener = new android.os.Binder() {
        @Override protected boolean onTransact(int code, android.os.Parcel data, android.os.Parcel reply, int flags) {
            if (code == INTERFACE_TRANSACTION) { reply.writeString(VR_LISTENER); return true; }
            try {
                data.enforceInterface(VR_LISTENER);
                int v = data.dataAvail() >= 4 ? data.readInt() : Integer.MIN_VALUE;
                Log.i(TAG, "vr event " + code + " = " + v);
                if (code == txVrExistRearDefog && (v == 0 || v == 1)) {
                    rearDefogExist = v;
                    notifyPush();
                }
                if (v != Integer.MIN_VALUE) vrSeatEvent(code, v);
                // 37(onExist_C_StrgWhlHeatedCmdAVN)은 "지원함" 표시라 상태가 아니다(2026-11-27 차: 1 이 와서 끄기만 보냈다).
            } catch (Throwable failure) {
                Log.w(TAG, "vr listener " + code + ": " + failure);
            }
            if (reply != null) reply.writeNoException();
            return true;
        }
    };

    // BCM 알림: onRemoteTeleHeatingStatusChanged(종류, 값)(20) 로 핸들 열선 상태가 오는지 본다(텔레매틱스 TAS_BODY 가 이것으로 읽는 듯).
    private static final String BCM_LISTENER = "com.hkmc.bcm.IBCMListener";
    private final android.os.Binder bcmListener = new android.os.Binder() {
        @Override protected boolean onTransact(int code, android.os.Parcel data, android.os.Parcel reply, int flags) {
            if (code == INTERFACE_TRANSACTION) { reply.writeString(BCM_LISTENER); return true; }
            try {
                data.enforceInterface(BCM_LISTENER);
                StringBuilder v = new StringBuilder();
                int[] n = { -1, -1, -1, -1 };
                for (int i = 0; i < 4 && data.dataAvail() >= 4; i++) { n[i] = data.readInt(); v.append(n[i]).append(' '); }
                Log.i(TAG, "bcm event " + code + " = " + v);
                if (code == txBcmRemoteHeat) wheelEvent(n[0], n[1]);
            } catch (Throwable failure) {
                Log.w(TAG, "bcm listener " + code + ": " + failure);
            }
            if (reply != null) reply.writeNoException();
            return true;
        }
    };

    /** BCM 20 의 첫 값이 핸들 열선: 1 켜짐, 0 꺼짐(2026-11-27 차: 켜기 → "1 0", 끄기 → "0 0"). 바뀔 때만 온다. */
    private void wheelEvent(int state, int defogger) {
        if (state == 0 || state == 1) wheelState = state;
        wheelHeard = true;
        // 두 번째 값은 뒷유리 열선 릴레이(C_DefoggerRly, 순정 음성앱 FeatureVehicle 로그 "Side_Back Heating Status"): 1 켜짐, 0 꺼짐.
        if (defogger == 0 || defogger == 1) {
            if (defogger != rearDefogState) Log.i(TAG, "rear defogger -> " + defogger);
            rearDefogState = defogger;
            rearDefogAt = android.os.SystemClock.elapsedRealtime();
            rearDefogHeard = true;
        }
        notifyPush();
    }

    // 뒷유리 열선: 차가 켜져 있는 동안 기억(시트 창을 닫았다 열어도 유지). 바뀔 때만 알림이 온다.
    private static volatile int rearDefogState = -1, rearDefogExist = -1;
    private static volatile boolean rearDefogHeard;
    private static volatile long rearDefogAt;

    /** 뒷유리 열선 켜기/끄기: 순정 음성 명령 경로 IVRService.set_RrDefogger_Cmd_AVN(1 켜기, 0 끄기) — "성에 제거 켜줘" 와 같은 호출. */
    boolean rearDefog() {
        ensureTx();
        final int want = rearDefogState == 1 ? 0 : 1;
        rearDefogHeard = false;
        boolean sent = vrSend(txVrRearDefog, want);
        if (!sent) return false;
        final int seq = rearDefogSeq.incrementAndGet();
        // 시트를 바로 닫아도 취소되지 않도록 프로세스 공용 핸들러에서 확인하고, 연타 시 이전 예약은 seq 로 무효화한다.
        MediaWork.HANDLER.postDelayed(new Runnable() {
            @Override public void run() {
                if (seq != rearDefogSeq.get()) return;
                if (!rearDefogHeard) { rearDefogState = want; rearDefogAt = android.os.SystemClock.elapsedRealtime(); }
            }
        }, 1000);
        return true;
    }

    // 앞유리 성에 제거 폴백 상태:
    // 일부 차종(물리 공조 패널 VR 경로 등)은 FRONT 가 실제로 켜져도 DatcStatus.modeDrive 가 5..14 로 바뀌지 않을 수 있다.
    // 전송 의도를 기억하되, 실시간 modeDrive 가 defog 를 보고하면 실시간 값을 우선하고
    // 공조 전원 OFF·다른 일반 풍향 전환·15분 경과 시 기억값을 지운다.
    private static volatile int frontDefogIntent = -1;
    private static volatile int frontDefogBaseMode = -1;
    private static volatile boolean frontDefogConfirmedByLive;
    private static volatile long frontDefogAt;
    private static final long FRONT_DEFOG_GRACE_MS = 1500L;
    private static final long FRONT_DEFOG_EXPIRE_MS = 15 * 60 * 1000L;

    /**
     * 풍향 값이 앞유리 성에 제거인지(DATCConstants$DatcModeDisp 기준):
     * 5=DEF, 6=AUTODEFLOG, 7=DEFVENT, 8=DEFFL, 9=DEFVENTFLOOR, 10=DEF_7MODE,
     * 11=DEF_VENT_ARROW, 12=DEF_FLOOR_ARROW, 13=DEF_VENT_FLOOR_ARROW, 14=DEF_ARROW.
     */
    static boolean isDefogMode(int md) {
        return md >= 5 && md <= 14;
    }

    private int resolveFrontDefog(int effMode, int power) {
        boolean liveDefog = isDefogMode(effMode);
        int intent = frontDefogIntent;
        if (intent >= 0) {
            long age = android.os.SystemClock.elapsedRealtime() - frontDefogAt;
            if (age > FRONT_DEFOG_EXPIRE_MS) {
                frontDefogIntent = -1;
                intent = -1;
            } else if (power == 0 && age > FRONT_DEFOG_GRACE_MS) {
                frontDefogIntent = -1;
                intent = -1;
            } else if (liveDefog == (intent == 1)) {
                frontDefogConfirmedByLive = true;
            } else if (frontDefogConfirmedByLive && age > FRONT_DEFOG_GRACE_MS) {
                // 차가 실시간으로 FRONT 상태를 보고하던 중 물리 버튼 등으로 해제/전환된 경우 실시간 값을 따른다.
                frontDefogIntent = -1;
                intent = -1;
            } else if (!frontDefogConfirmedByLive && age > FRONT_DEFOG_GRACE_MS
                    && effMode >= 1 && effMode <= 4 && frontDefogBaseMode >= 1 && effMode != frontDefogBaseMode) {
                // 전송 전과 다른 일반 풍향으로 바뀌었으면 사용자가 물리 MODE 버튼 등을 누른 것으로 보고 기억값을 지운다.
                frontDefogIntent = -1;
                intent = -1;
            }
        }
        if (intent == 1) return 1;
        if (intent == 0 && (android.os.SystemClock.elapsedRealtime() - frontDefogAt) <= FRONT_DEFOG_GRACE_MS) return 0;
        return liveDefog ? 1 : 0;
    }

    private int liveModeDrive() {
        synchronized (live) { return live.optInt("modeDrive", -1); }
    }

    /**
     * 앞유리 성에 제거(test158/test163). 화면 공조 차(K8)는 그대로 setFrontClimateControl(10, 1/0).
     * 음성 경로 차(아반떼 N 등)는 순정 음성앱과 같은 setVRClimateStatus(10, 1/0, -1) 를 보내고, 1.5초 뒤에도 풍향이 안 바뀌면
     * 순정 풍향 명령(setVRClimateStatus(6, 5=앞유리 / 이전 풍향, -1))으로 한 번 더 보낸다.
     */
    boolean frontDefog(final boolean on) {
        ensureTx();
        final int seq = frontDefogSeq.incrementAndGet();
        final int liveMd = liveModeDrive();
        final int before = liveMd >= 1 ? liveMd : datcInfo(C_BLOWER_MODE);
        if (!isDefogMode(before) && before >= 1 && before <= 4) lastNormalMode = before;
        boolean sent = climate(C_FRONT_DEFOG, on ? 1 : 0);
        if (sent) {
            frontDefogBaseMode = before;
            frontDefogConfirmedByLive = false;
            frontDefogAt = android.os.SystemClock.elapsedRealtime();
            frontDefogIntent = on ? 1 : 0;
        }
        Log.i(TAG, "front defog " + (on ? "on" : "off") + " (modeDrive=" + liveMd + ", infoMode=" + before + ", vr=" + climateViaVr + ", sent=" + sent + ")");
        if (!climateViaVr) return sent;
        if (!sent) return false;   // 1.0.11: 첫 송신이 실패했으면 1.5초 보정도 보내지 않는다
        // 시트를 탭 직후 닫아도 아반떼 N 1.5초 폴백이 유실되지 않게 프로세스 공용 핸들러에서 실행하고 연타 시 이전 예약을 무시한다.
        MediaWork.HANDLER.postDelayed(new Runnable() {
            @Override public void run() {
                if (seq != frontDefogSeq.get()) return;
                int now = liveModeDrive();
                if (now <= 0) now = datcInfo(C_BLOWER_MODE);
                if (on == isDefogMode(now)) return;
                int mode = on ? 5 : (lastNormalMode >= 1 && lastNormalMode <= 4 ? lastNormalMode : 1);
                boolean ok = datcTransact(txSetVrStatus, C_BLOWER_MODE, mode, -1) != Integer.MIN_VALUE;
                Log.i(TAG, "front defog fallback: modeDrive " + now + " -> setVRClimateStatus(BLOWER_MODE," + mode + ",-1) " + (ok ? "SENT" : "FAILED"));
            }
        }, 1500);
        return sent;
    }

    private volatile int lastNormalMode = -1;

    private static void register(String service, String descriptor, int code, android.os.IBinder listener) throws Exception {
        android.os.IBinder b = (android.os.IBinder) Class.forName("android.os.ServiceManager")
            .getMethod("getService", String.class).invoke(null, service);
        if (b == null) return;
        android.os.Parcel data = android.os.Parcel.obtain(), reply = android.os.Parcel.obtain();
        try {
            data.writeInterfaceToken(descriptor);
            data.writeStrongBinder(listener);
            b.transact(code, data, reply, 0);
            reply.readException();
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    void listenVr(boolean on) {
        ensureTx();
        // 창이 닫혀 있는 동안은 알림을 못 듣는다. 뒷유리 열선은 15분쯤 뒤 차가 스스로 끄므로 오래된 값은 버린다(모름 → 켜기부터).
        if (on && rearDefogState == 1 && android.os.SystemClock.elapsedRealtime() - rearDefogAt > 10 * 60 * 1000L) rearDefogState = -1;
        try {
            register(BCM, BCM_DESCRIPTOR, on ? txBcmReg : txBcmUnreg, bcmListener);
            if (on) {
                android.os.IBinder b = cachedBinder(BCM);
                if (b != null && b.isBinderAlive()) hadBcmBinder = true;
            } else {
                hadBcmBinder = false;
            }
            Log.i(TAG, (on ? "add" : "remove") + " bcm listener");
        }
        catch (Throwable failure) { Log.w(TAG, "bcm listener failed: " + failure); }
        try {
            android.os.IBinder b = cachedBinder(VR);
            if (b == null) {
                if (!on) hadVrBinder = false;
                return;
            }
            android.os.Parcel data = android.os.Parcel.obtain(), reply = android.os.Parcel.obtain();
            try {
                data.writeInterfaceToken(VR_DESCRIPTOR);
                data.writeStrongBinder(vrListener);
                b.transact(on ? txVrReg : txVrUnreg, data, reply, 0);
                reply.readException();
            } finally {
                data.recycle();
                reply.recycle();
            }
            hadVrBinder = on && b.isBinderAlive();
            Log.i(TAG, (on ? "add" : "remove") + " vr listener");
            if (on) vrSend(txVrWheelReq, 1);   // All_StrgWhlHeated_Req: 핸들 열선 상태 물어보기
        } catch (Throwable failure) {
            Log.w(TAG, "vr listener " + on + " failed: " + failure);
        }
    }

    private boolean vrSend(int code, int value) {
        boolean ok = serviceInt(VR, VR_DESCRIPTOR, code, value) != Integer.MIN_VALUE;
        Log.i(TAG, (ok ? "SENT" : "FAILED") + " vr " + code + "(" + value + ")");
        return ok;
    }

    /** setVRClimateFloatVal(int flag, float value, int pos) 호출용 바인더 거래. */
    private int datcTransactFloat(int code, int flag, float value, int pos) {
        try {
            if (datcBinder == null || !datcBinder.isBinderAlive()) {
                datcBinder = (android.os.IBinder) Class.forName("android.os.ServiceManager")
                    .getMethod("getService", String.class).invoke(null, DATC_SERVICE);
            }
            if (datcBinder == null) return Integer.MIN_VALUE;
            android.os.Parcel data = android.os.Parcel.obtain(), reply = android.os.Parcel.obtain();
            try {
                data.writeInterfaceToken(DATC_DESCRIPTOR);
                data.writeInt(flag);
                data.writeFloat(value);
                data.writeInt(pos);
                datcBinder.transact(code, data, reply, 0);
                reply.readException();
                return reply.dataAvail() >= 4 ? reply.readInt() : 0;
            } finally {
                data.recycle();
                reply.recycle();
            }
        } catch (Throwable failure) {
            Log.w(TAG, "datc float " + code + " failed: " + failure);
            datcBinder = null;
            return Integer.MIN_VALUE;
        }
    }

    /** 결과 int, 실패면 Integer.MIN_VALUE. */
    private int datcTransact(int code, int... args) {
        try {
            if (datcBinder == null || !datcBinder.isBinderAlive()) {
                datcBinder = (android.os.IBinder) Class.forName("android.os.ServiceManager")
                    .getMethod("getService", String.class).invoke(null, DATC_SERVICE);
            }
            if (datcBinder == null) return Integer.MIN_VALUE;
            android.os.Parcel data = android.os.Parcel.obtain(), reply = android.os.Parcel.obtain();
            try {
                data.writeInterfaceToken(DATC_DESCRIPTOR);
                for (int a : args) data.writeInt(a);
                datcBinder.transact(code, data, reply, 0);
                reply.readException();
                return reply.dataAvail() >= 4 ? reply.readInt() : 0;
            } finally {
                data.recycle();
                reply.recycle();
            }
        } catch (Throwable failure) {
            Log.w(TAG, "datc " + code + " failed: " + failure);
            datcBinder = null;
            return Integer.MIN_VALUE;
        }
    }
}
