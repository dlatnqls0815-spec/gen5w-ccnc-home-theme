package io.github.k8home;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.MotionEvent;
import android.view.View;

/**
 * 1.0.84: 참고 사진(neev-c5g ClimateRail, 76×720) 1:1 매칭 세로 공조바. 1.0.87: 폭 94(하단바 높이와 같음, x=1826..1920).
 * - 1920×720 기준 x=1844..1920, y=0..720 전체 높이를 하단 끝까지 모두 사용한다.
 * - 야간 순수 검정(#000000) + 좌측 1px 경계선, 불필요한 회색 박스 없이
 *   운전석 온도(∧/22.0°/∨) · 시트 아이콘+2·3칸 막대 · 풍량(∧/팬+숫자/∨) · 바람 방향(착석 아이콘+화살표)
 *   · AUTO/A/C/WAM + 밑줄 인디케이터 · 조수석 시트 · 조수석 온도(∧/22.0°/∨)를 정밀 캔버스로 그린다.
 * - 운전자가 직접 탭할 때만 onAction 콜백을 호출해 기존 StockCabin 제어 경로를 탄다.
 */
final class ClimateRailView extends View {
    static final int REFERENCE_WIDTH = 1920;
    // 1.0.87: 폭 76 → 94(하단바 높이 94 와 같은 두께, 사용자 요청). 그림은 가운데(cx) 기준이라 크기는 그대로, 좌우 여유만 늘어남.
    static final int RAIL_WIDTH_REF = ThemePrefs.RAIL_OURS;
    private static final float REF_W = RAIL_WIDTH_REF;
    private static final float REF_H = 720f;

    interface Listener {
        void onAction(String action, int value);
    }

    // Y-band hit zones in 720px reference space (contiguous from 0 to 720)
    private static final int ZONE_NONE = -1;
    private static final int ZONE_DRV_UP = 0;
    private static final int ZONE_DRV_TEMP = 1;
    private static final int ZONE_DRV_DN = 2;
    private static final int ZONE_DRV_SEAT = 3;
    private static final int ZONE_FAN_UP = 4;
    private static final int ZONE_FAN_DN = 5;
    private static final int ZONE_MODE = 6;
    private static final int ZONE_AUTO = 7;
    private static final int ZONE_AC = 8;
    private static final int ZONE_WAM = 9;
    private static final int ZONE_PS_SEAT = 10;
    private static final int ZONE_PS_UP = 11;
    private static final int ZONE_PS_TEMP = 12;
    private static final int ZONE_PS_DN = 13;
    private static final int ZONE_WHEEL = 14;

    private static final float[][] ZONE_Y = {
        { 34f, 64f },    // 0: DRV_UP (∧ at 51)
        { 64f, 90f },    // 1: DRV_TEMP (22.0° at 76)
        { 90f, 118f },   // 2: DRV_DN (∨ at 101)
        { 118f, 178f },  // 3: DRV_SEAT (seat + 3 bars at 144..166)
        { 178f, 224f },  // 4: FAN_UP (∧ at 198)
        { 244f, 282f },  // 5: FAN_DN (∨ at 261)
        { 282f, 348f },  // 6: MODE (airflow icon at 314)
        { 348f, 406f },  // 7: AUTO (376 + underline 390)
        { 406f, 462f },  // 8: A/C (432 + underline 447)
        { 462f, 518f },  // 9: WAM (488 + underline 504)
        { 552f, 618f },  // 10: PS_SEAT (seat + 3 bars at 582..604)
        { 618f, 650f },  // 11: PS_UP (∧ at 636)
        { 650f, 675f },  // 12: PS_TEMP (22.0° at 662)
        { 675f, 720f },  // 13: PS_DN (∨ at 688)
    };

    // 지원 차량에서만 조수석 영역을 위로 옮기고 맨 아래에 핸들 열선을 둔다.
    private static final float PASSENGER_SHIFT = 44f;
    private static final float[][] WHEEL_ZONES = java.util.Arrays.copyOf(ZONE_Y, 15);
    static {
        WHEEL_ZONES[ZONE_AUTO] = new float[]{348f, 390f};
        WHEEL_ZONES[ZONE_AC] = new float[]{390f, 432f};
        WHEEL_ZONES[ZONE_WAM] = new float[]{432f, 474f};
        for (int i = ZONE_PS_SEAT; i <= ZONE_PS_DN; i++) {
            WHEEL_ZONES[i] = new float[]{ZONE_Y[i][0] - PASSENGER_SHIFT, ZONE_Y[i][1] - PASSENGER_SHIFT};
        }
        WHEEL_ZONES[ZONE_PS_DN][1] = 660f;
        WHEEL_ZONES[ZONE_WHEEL] = new float[]{660f, REF_H};
    }
    private float[][] zones = ZONE_Y;

    private static final Typeface SANS = Typeface.create("sans-serif", Typeface.NORMAL);
    private static final Typeface SANS_MED = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    private static final Typeface SANS_BOLD = Typeface.create("sans-serif", Typeface.BOLD);

    private final Listener listener;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF rf = new RectF();

    private String drvTempText = "--°";
    private String psTempText = "--°";
    private int curAuto = -1, curAc = -1, curBlower = -1, curMode = -1, curPower = -1;
    private int curAutoText = -1, sentMode = -1;
    private long sentModeAt;
    private int shownMode() {
        if (sentMode >= 1 && android.os.SystemClock.uptimeMillis() - sentModeAt < 4000L) return sentMode;
        return curMode;
    }
    /** 1.0.91: 바람 AUTO 단계. 순정 MltAutoBlrTxt 가 AUTO 누를 때마다 2→4→3 → 단계 = 값−1(1~3), 모르면 0. */
    private int autoStepShown() {
        return curAutoText >= 2 && curAutoText <= 4 ? curAutoText - 1 : 0;
    }
    private int curDrvSeat = -1, curPsSeat = -1, curWheel = -1;
    private int optDrvSeat = -1, optPsSeat = -1, optWheel = -1;   // 좌석·핸들 옵션(0 없음, 1·2 열선, 3·4 통풍, 5·6 둘 다)
    private boolean climateEnabled = true;
    private boolean drvSeatEnabled = true;
    private boolean psSeatEnabled = true;
    private boolean wamEnabled = true;
    /** 1.0.89: WAM = 좌석 버튼 열선/통풍 선택(켜짐 열선, 꺼짐 통풍). 시동을 다시 켜도 기억(ThemePrefs). */
    private boolean seatWarm;
    private final Context appContext;
    private boolean night = true;
    private String language = "ko";
    private int pressedZone = ZONE_NONE;

    ClimateRailView(Context context, int displayWidth, Listener listener) {
        super(context);
        this.listener = listener;
        this.appContext = context.getApplicationContext();
        this.seatWarm = ThemePrefs.seatWarm(appContext);
        fill.setStyle(Paint.Style.FILL);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        stroke.setStrokeJoin(Paint.Join.ROUND);
        text.setStyle(Paint.Style.FILL);
        text.setTextAlign(Paint.Align.CENTER);
        setClickable(true);
    }

    /** 1.0.130: 공조바 폭 94px(화면 오른쪽 끝)에서 96px 는 닫기 불가 → 닫기 42px · 열기 56px + 수평 비율 1.6배. */
    private static final float SWIPE_CLOSE_REF = 42f;
    private static final float SWIPE_OPEN_REF = 56f;
    private float downX, downY;
    private boolean swiped;

    static int widthPx(int displayWidth) {
        return Math.round(RAIL_WIDTH_REF * (displayWidth / (float) REFERENCE_WIDTH));
    }

    void setNight(boolean dark) {
        if (night == dark) return;
        night = dark;
        invalidate();
    }

    void setLanguage(String lang) {
        String next = (lang == null || lang.isEmpty()) ? "ko" : lang;
        if (next.equals(language)) return;
        language = next;
        invalidate();
    }

    /** 1.0.113 (Phase 2): 정규화된 단일 ClimateState 스냅샷 반영(단위 오인 폴백 제거·옵션/MTC 가드 동기화). */
    void applyState(ClimateState st) {
        ClimateState s = st != null ? st : ClimateState.EMPTY;
        int unit = s.unit >= 0 ? s.unit : 0;
        drvTempText = ClimateState.formatTemp(s.driver, unit);
        psTempText = ClimateState.formatTemp(s.passenger, unit);
        curBlower = s.blower;
        curPower = s.power;
        curAuto = s.auto;
        curAc = s.ac;
        curMode = s.mode;
        curAutoText = s.autoText;
        if (curMode == sentMode) sentMode = -1;   // 차가 바뀐 방향을 알려 왔으면 임시 값은 버린다

        curDrvSeat = s.drv;
        curPsSeat = s.ast;
        optDrvSeat = s.drvOpt;
        optPsSeat = s.astOpt;
        optWheel = s.swOpt;
        curWheel = s.effectiveWheelState();

        climateEnabled = s.canControlClimate();
        drvSeatEnabled = s.isSeatEquipped("drv");
        psSeatEnabled = s.isSeatEquipped("ast");
        wamEnabled = s.isWamToggleUseful();

        float[][] layout = s.swOpt > 0 ? WHEEL_ZONES : ZONE_Y;
        if (zones != layout) pressedZone = ZONE_NONE;
        zones = layout;
        if (pressedZone != ZONE_NONE && !isZoneEnabled(pressedZone)) pressedZone = ZONE_NONE;
        invalidate();
    }

    private boolean isZoneEnabled(int z) {
        if (z == ZONE_DRV_TEMP || z == ZONE_PS_TEMP || z == ZONE_NONE) return false;
        if (z == ZONE_DRV_SEAT) return drvSeatEnabled;
        if (z == ZONE_PS_SEAT) return psSeatEnabled;
        if (z == ZONE_WAM) return wamEnabled;
        if (z == ZONE_WHEEL) return zones == WHEEL_ZONES && optWheel != 0;
        return climateEnabled;
    }

    private void fire(String action, int value) {
        if (listener != null) listener.onAction(action, value);
    }

    /** 열선만 있는 좌석(옵션 1·2)은 열선, 통풍만 있는 좌석(3·4)은 통풍, 둘 다 있거나 모르면 WAM(켜짐 열선·꺼짐 통풍)을 따른다. 미장착(0)은 null. */
    private String seatAction(String which, int opt) {
        if (opt == 0) return null;
        boolean vent = (opt == 3 || opt == 4) || (!(opt == 1 || opt == 2) && !seatWarm);
        return "seat-" + which + (vent ? "-vent" : "-heat");
    }

    private int hitZone(float yRef) {
        for (int i = 0; i < zones.length; i++) {
            if (yRef >= zones[i][0] && yRef < zones[i][1]) return isZoneEnabled(i) ? i : ZONE_NONE;
        }
        return ZONE_NONE;
    }

    private void dispatchZone(int z) {
        if (!isZoneEnabled(z)) return;
        if (z == ZONE_DRV_UP) fire("temp-dr", 1);
        else if (z == ZONE_DRV_DN) fire("temp-dr", 2);
        else if (z == ZONE_DRV_SEAT) {
            String act = seatAction("drv", optDrvSeat);
            if (act != null) fire(act, curDrvSeat);   // 1.0.x: 열선 칸은 팝업 없이 바로 한 단계씩(강→중→약→끔)
        } else if (z == ZONE_PS_SEAT) {
            String act = seatAction("ast", optPsSeat);
            if (act != null) fire(act, curPsSeat);
        } else if (z == ZONE_WAM) {
            // 1.0.89: WAM 글자는 열선/통풍 선택만 바꾼다(사용자 2026-12-18).
            seatWarm = !seatWarm;
            ThemePrefs.setSeatWarm(appContext, seatWarm);
            invalidate();
        } else if (z == ZONE_WHEEL && zones == WHEEL_ZONES) {
            fire("wheel", 0);
        } else if (z == ZONE_FAN_UP) {
            int next = curBlower < 1 ? 1 : Math.min(8, curBlower + 1);
            fire("fan", next);
        } else if (z == ZONE_FAN_DN) {
            if (curBlower <= 1) fire("off", 1);
            else fire("fan", Math.max(1, curBlower - 1));
        } else if (z == ZONE_MODE) {
            // 1.0.91: 정면 → 정면+발 → 발 → 발+앞유리 → 정면(공조 시트·순정과 같은 4단, 앞유리만은 따로).
            // 차가 바뀐 방향을 늦게(또는 저장값으로) 알려 주면 같은 값만 다시 보내 "발+앞유리"로 못 넘어갔다 → 보낸 값을 4초간 기준으로 쓴다.
            int base = shownMode();
            int next = (base >= 1 && base < 4) ? base + 1 : 1;
            sentMode = next;
            sentModeAt = android.os.SystemClock.uptimeMillis();
            invalidate();
            fire("mode", next);
        } else if (z == ZONE_AUTO) {
            fire("auto", curAuto == 1 ? 1 : 0);
        } else if (z == ZONE_AC) {
            fire("ac", curAc == 1 ? 1 : 0);
        } else if (z == ZONE_PS_UP) {
            fire("temp-ps", 1);
        } else if (z == ZONE_PS_DN) {
            fire("temp-ps", 2);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        int h = getHeight();
        if (h <= 0) return false;
        float yRef = e.getY() * (REF_H / (float) h);
        int action = e.getActionMasked();
        float xRef = e.getRawX() * (REFERENCE_WIDTH / (float) Math.max(1, getResources().getDisplayMetrics().widthPixels));
        if (action == MotionEvent.ACTION_DOWN) {
            downX = xRef;
            downY = yRef;
            swiped = false;
            pressedZone = hitZone(yRef);
            invalidate();
            return true;
        } else if (action == MotionEvent.ACTION_MOVE) {
            if (swiped) return true;
            // 1.0.88: 공조바를 옆으로 밀면 분할 화면 열기(왼쪽)·닫기(오른쪽). 누르기와 안 헷갈리게 가로로 확실히 밀 때만.
            float dx = xRef - downX, dy = yRef - downY;
            float minDx = dx > 0f ? SWIPE_CLOSE_REF : SWIPE_OPEN_REF;
            if (Math.abs(dx) >= minDx && Math.abs(dx) > Math.abs(dy) * 1.6f) {
                swiped = true;
                pressedZone = ZONE_NONE;
                invalidate();
                if (listener != null) listener.onAction(dx < 0 ? "split-open" : "split-close", 0);
                return true;
            }
            int z = hitZone(yRef);
            if (z != pressedZone) {
                pressedZone = z;
                invalidate();
            }
            return true;
        } else if (action == MotionEvent.ACTION_UP) {
            if (swiped) { swiped = false; return true; }
            int z = hitZone(yRef);
            int target = (z == pressedZone) ? z : ZONE_NONE;
            pressedZone = ZONE_NONE;
            invalidate();
            if (target != ZONE_NONE) dispatchZone(target);
            return true;
        } else if (action == MotionEvent.ACTION_CANCEL) {
            pressedZone = ZONE_NONE;
            invalidate();
            return true;
        }
        return super.onTouchEvent(e);
    }

    @Override
    protected void onDraw(Canvas c) {
        int vw = getWidth();
        int vh = getHeight();
        if (vw <= 0 || vh <= 0) return;

        c.save();
        c.scale(vw / REF_W, vh / REF_H);

        // Background & left hairline (주간은 하단바 navbar.html 주간색 #686765 와 통일)
        int bgCol = night ? 0xff000000 : 0xff686765;
        int hairlineCol = night ? 0xff2a2d32 : 0x3dffffff;
        int fgMain = night ? 0xfff2f4f7 : 0xfff4f2ef;
        int fgMuted = night ? 0xff9aa0a6 : 0xffd6d4d0;
        int chevronCol = night ? 0xff7b8088 : 0xffcccac6;
        int barOffCol = night ? 0xff3a3d42 : 0xff4c4b49;
        int dimFg = night ? 0x529aa0a6 : 0x52f4f2ef;
        int dimBar = night ? 0x443a3d42 : 0x444c4b49;
        int climFg = climateEnabled ? fgMain : dimFg;
        int climChev = climateEnabled ? chevronCol : dimFg;
        int accentAuto = 0xff2fae9c;
        int accentAc = 0xff59b8ff;
        int accentHeat = 0xfff27c38;
        int accentCool = 0xff59b8ff;
        int pressCol = 0x24ffffff;

        c.drawColor(bgCol);
        fill.setColor(hairlineCol);
        c.drawRect(0f, 0f, 1.5f, REF_H, fill);

        if (pressedZone != ZONE_NONE) {
            fill.setColor(pressCol);
            rf.set(5f, zones[pressedZone][0] + 2f, REF_W - 4f, zones[pressedZone][1] - 2f);
            c.drawRoundRect(rf, 10f, 10f, fill);
        }

        float cx = REF_W / 2f + 0.5f;

        // 1. 운전석 라벨 + ∧ / 22.0° / ∨
        String drvLbl = "en".equals(language) ? "DRV" : "es".equals(language) ? "COND" : "운전석";
        String psLbl = "en".equals(language) ? "PAS" : "es".equals(language) ? "ACOM" : "조수석";
        zoom(c, cx, 22f);
        drawCenteredText(c, drvLbl, cx, 22f, 13.5f, fgMuted, SANS);
        c.restore();
        zoom(c, cx, 51f);
        drawChevron(c, cx, 51f, true, climChev);
        c.restore();
        zoom(c, cx, 76f);
        drawCenteredText(c, drvTempText, cx + 1f, 76f, 21.5f, climFg, SANS_MED);
        c.restore();
        zoom(c, cx, 101f);
        drawChevron(c, cx, 101f, false, climChev);
        c.restore();

        // 2. 운전석 시트 아이콘 + 2·3칸 막대 (미장착 opt==0 이면 흐리게 표시하고 탭 차단)
        zoom(c, cx, 144f);
        drawSeatIcon(c, cx, 144f, drvSeatEnabled ? fgMain : dimFg);
        c.restore();
        zoom(c, cx, 165f);
        drawSeatBars(c, cx, 165f, drvSeatEnabled ? curDrvSeat : 2, optDrvSeat, accentHeat, accentCool,
            drvSeatEnabled ? barOffCol : dimBar);
        c.restore();

        // 3. 풍량: ∧ / 팬 아이콘 + 숫자 / ∨
        zoom(c, cx, 198f);
        drawChevron(c, cx, 198f, true, climChev);
        c.restore();
        zoom(c, cx, 228f);
        drawFanRow(c, cx, 228f, climFg, climateEnabled ? fgMuted : dimFg);
        c.restore();
        zoom(c, cx, 260f);
        drawChevron(c, cx, 260f, false, climChev);
        c.restore();

        // 4. 바람 방향 (착석 운전자 + 화살표)
        zoom(c, cx, 314f);
        drawAirflowIcon(c, cx, 314f, shownMode(), climFg);
        c.restore();

        // 5. AUTO / A/C / WAM + 밑줄 바
        boolean autoOn = climateEnabled && curAuto == 1;
        boolean acOn = climateEnabled && curAc == 1;
        // 1.0.89: WAM 밑줄 = 좌석 버튼 모드(켜짐 열선 주황, 꺼짐 끔 색). 좌석 상태 2 끔, 3·4·5 통풍, 6·7·8 열선.
        int wamBarCol = !wamEnabled ? dimBar : (seatWarm ? accentHeat : barOffCol);

        int offTxtCol = night ? 0xffd2d6dc : 0xffe4e2df;
        boolean wheel = zones == WHEEL_ZONES;
        float autoY = wheel ? 363f : 376f;
        float acY = wheel ? 405f : 431f;
        float wamY = wheel ? 447f : 487f;
        zoom(c, cx, (autoY + (autoY + 15f)) / 2f);
        drawAutoRow(c, cx, autoY, (autoY + 15f), !climateEnabled ? dimFg : (autoOn ? fgMain : offTxtCol),
            autoOn, autoStepShown(), accentAuto, climateEnabled ? barOffCol : dimBar);
        c.restore();
        zoom(c, cx, (acY + (acY + 15f)) / 2f);
        drawToggleRow(c, cx, acY, (acY + 15f), "A/C", 15.5f, !climateEnabled ? dimFg : (acOn ? fgMain : offTxtCol),
            !climateEnabled ? dimBar : (acOn ? accentAc : barOffCol));
        c.restore();
        zoom(c, cx, (wamY + (wamY + 15f)) / 2f);
        drawToggleRow(c, cx, wamY, (wamY + 15f), "WAM", 15f, !wamEnabled ? dimFg : (seatWarm ? fgMain : offTxtCol),
            wamBarCol);
        c.restore();

        c.save();
        if (wheel) c.translate(0f, -PASSENGER_SHIFT);
        // 6. 조수석 라벨 + 시트 아이콘 + 2·3칸 막대
        zoom(c, cx, 538f);
        drawCenteredText(c, psLbl, cx, 538f, 13.5f, fgMuted, SANS);
        c.restore();
        zoom(c, cx, 581f);
        drawSeatIcon(c, cx, 581f, psSeatEnabled ? fgMain : dimFg);
        c.restore();
        zoom(c, cx, 603f);
        drawSeatBars(c, cx, 603f, psSeatEnabled ? curPsSeat : 2, optPsSeat, accentHeat, accentCool,
            psSeatEnabled ? barOffCol : dimBar);
        c.restore();

        // 7. 조수석 온도: ∧ / 22.0° / ∨
        zoom(c, cx, 636f);
        drawChevron(c, cx, 636f, true, climChev);
        c.restore();
        zoom(c, cx, 661f);
        drawCenteredText(c, psTempText, cx + 1f, 661f, 21.5f, climFg, SANS_MED);
        c.restore();
        zoom(c, cx, 687f);
        drawChevron(c, cx, 687f, false, climChev);
        c.restore();
        c.restore();

        if (wheel) drawWheel(c, cx, 687f, curWheel == 1 ? accentHeat : fgMain,
                curWheel == 1 ? accentHeat : barOffCol);

        c.restore();
    }

    /** 1.0.87: 공조바가 76→94 로 넓어진 만큼 글자·아이콘을 제자리(가운데) 기준으로 키운다. 세로 위치는 그대로라 서로 안 겹친다. */
    private static final float ICON_K = 1.2f;
    private static void zoom(Canvas c, float cx, float cy) {
        c.save();
        c.scale(ICON_K, ICON_K, cx, cy);
    }

    private void drawCenteredText(Canvas c, String s, float cx, float cy, float px, int col, Typeface tf) {
        text.setTypeface(tf);
        text.setTextSize(px);
        text.setColor(col);
        text.setTextAlign(Paint.Align.CENTER);
        Paint.FontMetrics fm = text.getFontMetrics();
        float baseY = cy - (fm.ascent + fm.descent) * 0.5f;
        c.drawText(s, cx, baseY, text);
    }

    private void drawChevron(Canvas c, float cx, float cy, boolean up, int col) {
        stroke.setColor(col);
        stroke.setStrokeWidth(1.9f);
        path.reset();
        float hw = 5.5f;
        float hh = 2.8f;
        if (up) {
            path.moveTo(cx - hw, cy + hh);
            path.lineTo(cx, cy - hh);
            path.lineTo(cx + hw, cy + hh);
        } else {
            path.moveTo(cx - hw, cy - hh);
            path.lineTo(cx, cy + hh);
            path.lineTo(cx + hw, cy - hh);
        }
        c.drawPath(path, stroke);
    }

    /** 참고 사진과 동일한 우측 등받이 차량 시트 실루엣. */
    private void drawSeatIcon(Canvas c, float cx, float cy, int col) {
        fill.setColor(col);
        path.reset();
        // Left-to-right cushion + reclined right backrest + headrest
        float x0 = cx - 12f;
        float y0 = cy - 11f;
        // Cushion base
        path.moveTo(x0 + 1f, y0 + 17f);
        path.lineTo(x0 + 17.5f, y0 + 17f);
        path.lineTo(x0 + 22f, y0 + 4f);
        path.lineTo(x0 + 25.5f, y0 + 5.2f);
        path.lineTo(x0 + 20.5f, y0 + 20.5f);
        path.cubicTo(x0 + 20f, y0 + 22f, x0 + 18.8f, y0 + 22.5f, x0 + 17f, y0 + 22.5f);
        path.lineTo(x0 + 2.5f, y0 + 22.5f);
        path.cubicTo(x0 + 0.5f, y0 + 22.5f, x0, y0 + 21f, x0, y0 + 19.5f);
        path.cubicTo(x0, y0 + 18f, x0 + 0.4f, y0 + 17f, x0 + 1f, y0 + 17f);
        path.close();
        c.drawPath(path, fill);

        // Headrest pill tilted slightly back
        c.save();
        c.translate(x0 + 24.5f, y0 + 1.5f);
        c.rotate(18f);
        rf.set(-2.2f, -3.5f, 2.2f, 2.8f);
        c.drawRoundRect(rf, 1.8f, 1.8f, fill);
        c.restore();
    }

    private void drawWheel(Canvas c, float x, float y, int color, int indicator) {
        stroke.setColor(color);
        stroke.setStrokeWidth(2.4f);
        c.drawCircle(x, y, 13f, stroke);
        c.drawLine(x - 12f, y - 2f, x + 12f, y - 2f, stroke);
        c.drawLine(x, y, x, y + 12f, stroke);
        fill.setColor(color);
        c.drawCircle(x, y, 4.5f, fill);
        for (int side = -1; side <= 1; side += 2) {
            float sx = x + side * 20f;
            path.reset();
            path.moveTo(sx, y + 7f);
            path.cubicTo(sx + 6f, y + 1f, sx - 6f, y - 1f, sx, y - 7f);
            c.drawPath(path, stroke);
        }
        fill.setColor(indicator);
        rf.set(x - 16f, y + 17f, x + 16f, y + 20f);
        c.drawRoundRect(rf, 1.5f, 1.5f, fill);
    }

    private void drawSeatBars(Canvas c, float cx, float cy, int seatState, int option, int heatCol, int coolCol, int offCol) {
        int level = 0;
        int activeCol = offCol;
        // StockCabin: 2 끔, 3/4/5 통풍 1/2/3단, 6/7/8 열선 1/2/3단(1.0.89 전엔 열선·통풍과 단수가 거꾸로 그려졌다)
        if (seatState >= 6 && seatState <= 8) {
            level = seatState - 5; // 6->1단, 7->2단, 8->3단
            activeCol = heatCol;
        } else if (seatState >= 3 && seatState <= 5) {
            level = seatState - 2; // 3->1단, 4->2단, 5->3단
            activeCol = coolCol;
        }
        int steps = ClimateState.seatSteps(option);
        float gap = 3.5f;
        float totalW = 44.5f;
        float segW = (totalW - gap * (steps - 1)) / steps;
        float x0 = cx - totalW * 0.5f;
        for (int i = 0; i < steps; i++) {
            fill.setColor(i < level ? activeCol : offCol);
            float sx = x0 + i * (segW + gap);
            rf.set(sx, cy - 1.6f, sx + segW, cy + 1.6f);
            c.drawRoundRect(rf, 1.2f, 1.2f, fill);
        }
    }

    /** 4엽 팬 아이콘 + 오른쪽 풍량 숫자(예: [팬] 2). */
    private void drawFanRow(Canvas c, float cx, float cy, int fgMain, int fgMuted) {
        boolean off = curPower == 0 || curBlower == 0;
        String val = off ? "-" : (curBlower > 0 ? String.valueOf(curBlower) : "-");
        float fanX = cx - 11.5f;
        drawFanIcon(c, fanX, cy, off ? fgMuted : fgMain);
        text.setTypeface(SANS_MED);
        text.setTextSize(21f);
        text.setColor(off ? fgMuted : fgMain);
        text.setTextAlign(Paint.Align.LEFT);
        Paint.FontMetrics fm = text.getFontMetrics();
        float baseY = cy - (fm.ascent + fm.descent) * 0.5f;
        c.drawText(val, cx + 4.5f, baseY, text);
    }

    private void drawFanIcon(Canvas c, float cx, float cy, int col) {
        fill.setColor(col);
        for (int i = 0; i < 4; i++) {
            c.save();
            c.translate(cx, cy);
            c.rotate(i * 90f + 15f);
            path.reset();
            path.moveTo(0f, -1.5f);
            path.cubicTo(-4.8f, -3.5f, -5.2f, -9.8f, -0.5f, -10.0f);
            path.cubicTo(3.2f, -10.0f, 3.6f, -5.2f, 1.0f, -1.5f);
            path.close();
            c.drawPath(path, fill);
            c.restore();
        }
        // Center hub dot cutout
        fill.setColor(night ? 0xff000000 : 0xff686765);
        c.drawCircle(cx, cy, 2.2f, fill);
    }

    /** 착석 운전자 + 바람 방향 화살표 아이콘 (참고 사진 1:1). */
    private void drawAirflowIcon(Canvas c, float cx, float cy, int mode, int col) {
        fill.setColor(col);
        stroke.setColor(col);

        // Seated person on right side of icon
        float px = cx + 8f;
        float py = cy;
        // Head
        c.drawCircle(px + 2.5f, py - 8.2f, 3.1f, fill);
        // Torso + thigh + lower leg
        stroke.setStrokeWidth(2.6f);
        path.reset();
        path.moveTo(px + 1.5f, py - 3.2f);
        path.lineTo(px - 2.0f, py + 4.5f);
        path.lineTo(px - 9.2f, py + 4.5f);
        path.lineTo(px - 11.8f, py + 10.5f);
        c.drawPath(path, stroke);

        // Mode flags: 1=face, 2=face+floor, 3=floor, 4=defrost+floor, 5=defrost; unknown->face+floor
        int m = (mode >= 1 && mode <= 4) ? mode : mode >= 5 && mode <= 14 ? 5 : 2;   // 5..14 = 앞유리(K8 10)
        boolean face = (m == 1 || m == 2);
        boolean floor = (m == 2 || m == 3 || m == 4);
        boolean defrost = (m == 4 || m == 5);

        stroke.setStrokeWidth(1.8f);
        if (face) {
            // Arrow pointing right toward face
            float ax0 = cx - 14.5f, ax1 = cx - 4.0f, ay = py - 5.2f;
            c.drawLine(ax0, ay, ax1, ay, stroke);
            path.reset();
            path.moveTo(ax1 - 3.2f, ay - 2.5f);
            path.lineTo(ax1, ay);
            path.lineTo(ax1 - 3.2f, ay + 2.5f);
            c.drawPath(path, stroke);
        }
        if (floor) {
            // Arrow pointing down-right toward feet
            float ax0 = cx - 14.0f, ay0 = py + 0.5f;
            float ax1 = cx - 7.5f, ay1 = py + 8.0f;
            c.drawLine(ax0, ay0, ax1, ay1, stroke);
            path.reset();
            path.moveTo(ax1 - 3.4f, ay1 - 0.6f);
            path.lineTo(ax1, ay1);
            path.lineTo(ax1 - 0.4f, ay1 - 3.6f);
            c.drawPath(path, stroke);
        }
        if (defrost) {
            // Up-right curved arrow toward windshield
            float ax0 = cx - 14.0f, ay0 = py - 6.0f;
            float ax1 = cx - 8.5f, ay1 = py - 12.2f;
            c.drawLine(ax0, ay0, ax1, ay1, stroke);
            path.reset();
            path.moveTo(ax1 - 3.3f, ay1 + 0.4f);
            path.lineTo(ax1, ay1);
            path.lineTo(ax1 - 0.2f, ay1 + 3.4f);
            c.drawPath(path, stroke);
        }
    }

    private void drawToggleRow(Canvas c, float cx, float textY, float barY, String label,
                               float px, int textCol, int barCol) {
        drawCenteredText(c, label, cx, textY, px, textCol, SANS_MED);
        fill.setColor(barCol);
        float bw = 34f;
        rf.set(cx - bw * 0.5f, barY - 1.3f, cx + bw * 0.5f, barY + 1.3f);
        c.drawRoundRect(rf, 1.2f, 1.2f, fill);
    }

    /** 1.0.91: 순정처럼 AUTO 밑 막대를 3칸으로 나눠 단계만큼 켠다(켜짐인데 단계를 모르면 3칸 다). */
    private void drawAutoRow(Canvas c, float cx, float textY, float barY, int textCol, boolean on, int step,
                             int onCol, int offCol) {
        drawCenteredText(c, "AUTO", cx, textY, 14.5f, textCol, SANS_MED);
        int lit = !on ? 0 : step > 0 ? step : 3;
        float seg = 10f, gap = 2f, start = cx - (3 * seg + 2 * gap) * 0.5f;
        for (int i = 0; i < 3; i++) {
            fill.setColor(i < lit ? onCol : offCol);
            float l = start + i * (seg + gap);
            rf.set(l, barY - 1.3f, l + seg, barY + 1.3f);
            c.drawRoundRect(rf, 1.2f, 1.2f, fill);
        }
    }
}
